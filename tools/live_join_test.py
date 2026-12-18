#!/usr/bin/env python3
"""Launch a real dedicated server and auto-joining client for the join-race smoke test."""

from __future__ import annotations

import argparse
import os
import queue
import shutil
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

from assert_production_jar import production_jars
from live_game_plan import prepare_pair
from packetweave_runtime import native_version, check_dependency_rejections
from build_openui import TRANSIENT_MARKERS


PASS_MARKER = "SIMPLYSCREENS_LIVE_JOIN_TEST_PASS"
SERVER_READY_MARKERS = ("Done (", "For help, type \"help\"")
DEFAULT_TIMEOUT = 360
CLIENT_START_ATTEMPTS = 3
CLIENT_RETRY_DELAY = 5
TARGETS = {
    "fabric-1.20.1": "fabric-1.20.1",
    "forge-1.20.1": "forge-1.20.1",
    "fabric-1.21.1": "fabric-1.21.1",
    "neoforge-1.21.1": "neoforge-1.21.1",
    "neoforge-26.1.2": "neoforge-26.1.2",
}


class OutputPump:
    def __init__(self, process: subprocess.Popen[str], prefix: str) -> None:
        self.process = process
        self.prefix = prefix
        self.lines: queue.Queue[str] = queue.Queue()
        self.history: list[str] = []
        self.thread = threading.Thread(target=self._read, daemon=True)
        self.thread.start()

    def _read(self) -> None:
        assert self.process.stdout is not None
        with self.process.stdout:
            for line in self.process.stdout:
                print(f"[{self.prefix}] {line}", end="", flush=True)
                self.history.append(line)
                self.lines.put(line)

    def wait_for(self, markers: tuple[str, ...], timeout: int, line_check=None) -> str | None:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if self.process.poll() is not None and self.lines.empty():
                return None
            try:
                line = self.lines.get(timeout=min(1.0, deadline - time.monotonic()))
            except queue.Empty:
                continue
            if line_check is not None:
                line_check(self.prefix, line)
            if any(marker in line for marker in markers):
                return line
        return None


def command(root: Path, task: str, *, dependency_probe: bool = False) -> list[str]:
    wrapper = root / ("gradlew.bat" if os.name == "nt" else "gradlew")
    # Compilation and game-plan preparation run alone. Only the direct
    # dependency probe keeps its Gradle JVM alive alongside Minecraft.
    if dependency_probe and not task.endswith(":runLiveJoinTestServer"):
        raise ValueError("Dependency probes require a dedicated test server")
    return [
        str(wrapper),
        task,
        "--no-daemon",
        "--console=plain",
        "--max-workers=2" if dependency_probe else "--max-workers=4",
        "-Dorg.gradle.jvmargs=-Xmx1024m" if dependency_probe else "-Dorg.gradle.jvmargs=-Xmx2048m",
        *(["-PscreensDependencyProbe=true"] if dependency_probe else []),
    ]


def popen(cmd: list[str], root: Path, *, env=None) -> subprocess.Popen[str]:
    kwargs: dict[str, object] = {
        "cwd": root,
        "env": env,
        "stdin": subprocess.PIPE,
        "stdout": subprocess.PIPE,
        "stderr": subprocess.STDOUT,
        "text": True,
        "bufsize": 1,
    }
    if os.name == "nt":
        kwargs["creationflags"] = subprocess.CREATE_NEW_PROCESS_GROUP
    else:
        kwargs["start_new_session"] = True
    return subprocess.Popen(cmd, **kwargs)  # type: ignore[arg-type]


def stop_tree(process: subprocess.Popen[str], graceful_server: bool = False) -> None:
    """Retire the owned group created by popen, even after its leader exits."""
    try:
        if os.name == "nt":
            # Windows CREATE_NEW_PROCESS_GROUP is not a POSIX session. Do not
            # target an already-exited (and potentially reused) PID with taskkill.
            if process.poll() is not None:
                return
            if graceful_server and process.stdin is not None:
                try:
                    process.stdin.write("stop\n")
                    process.stdin.flush()
                    process.wait(timeout=15)
                    return
                except (BrokenPipeError, subprocess.TimeoutExpired):
                    pass
            subprocess.run(
                ["taskkill", "/PID", str(process.pid), "/T", "/F"],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                check=False, timeout=10,
            )
            process.wait(timeout=10)
            return

        def signal_group(value: int) -> None:
            try:
                os.killpg(process.pid, value)
            except ProcessLookupError:
                pass

        try:
            if process.poll() is None and graceful_server and process.stdin is not None:
                try:
                    process.stdin.write("stop\n")
                    process.stdin.flush()
                    process.wait(timeout=15)
                except (BrokenPipeError, subprocess.TimeoutExpired):
                    pass
            # A completed graceful shutdown or failed supervisor says nothing
            # about its surviving Gradle/tool/game descendants.
            signal_group(signal.SIGTERM)
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                pass
        finally:
            # Reap resistant descendants even if TERM killed only the parent.
            # This is our dedicated group, never the harness's process group.
            signal_group(signal.SIGKILL)
            process.wait(timeout=10)
    finally:
        if process.stdin is not None:
            try:
                process.stdin.close()
            except BrokenPipeError:
                pass


def prepare_server(module_dir: Path) -> None:
    server_dir = module_dir / "run" / "live-join" / "server"
    server_dir.mkdir(parents=True, exist_ok=True)
    (server_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (server_dir / "server.properties").write_text(
        "online-mode=false\n"
        "server-port=25575\n"
        "level-name=live-join-world\n"
        "motd=Simply Screens live join test\n"
        "spawn-protection=0\n",
        encoding="utf-8",
    )


def prepare_client(module_dir: Path) -> None:
    client_dir = module_dir / "run" / "live-join" / "client"
    client_dir.mkdir(parents=True, exist_ok=True)
    if module_dir.name == "forge-1.20.1":
        # Forge's optional splash window probes GL versions before Minecraft starts.
        # That separate window can time out on Xvfb/llvmpipe and leave an error
        # dialog open. Let Minecraft create the real test window directly instead.
        config_dir = client_dir / "config"
        config_dir.mkdir(parents=True, exist_ok=True)
        (config_dir / "fml.toml").write_text("earlyWindowControl=false\n", encoding="utf-8")
    # A fresh Minecraft directory otherwise opens the accessibility/narrator
    # onboarding screen, which blocks quick-play and makes the test interactive.
    (client_dir / "options.txt").write_text(
        "narrator:0\n"
        "narratorHotkey:false\n"
        "onboardAccessibility:false\n"
        "skipMultiplayerWarning:true\n"
        # An unfocused test window must not open the pause menu and block capture.
        "pauseOnLostFocus:false\n",
        encoding="utf-8",
    )


def packetweave_jar(root: Path, target: str) -> Path:
    from packetweave_binary import packetweave_binary
    return packetweave_binary(target)


def install_packetweave(module_dir: Path, target: str, jar: Path) -> None:
    version = native_version(jar, target)
    if not version.replace(".", "").isdigit() or tuple(map(int, version.split("."))) < (0, 1, 7):
        raise RuntimeError(f"Standalone PacketWeave >=0.1.7 required, found {version}")
    for side in ("server", "client"):
        mods = module_dir / "run" / "live-join" / side / "mods"
        mods.mkdir(parents=True, exist_ok=True)
        other_versions = [path for path in mods.glob("packetweave-*.jar") if path.name != jar.name]
        if other_versions:
            raise RuntimeError(f"Remove stale standalone PacketWeave test jars before launching: {other_versions}")
        shutil.copy2(jar, mods / jar.name)


def retryable_client_startup(output: str) -> bool:
    lowered = output.lower()
    if any(marker in lowered for marker in ("modlauncher running", "starting net.fabricmc", "simplyscreens_live_join_test", "backend library:")):
        return False
    return (any(marker in lowered for marker in ("downloadassets", "could not resolve all files"))
            and any(marker in lowered for marker in TRANSIENT_MARKERS))


def run_target(root: Path, target: str, timeout: int, check_dependencies: bool = False) -> None:
    module = TARGETS[target]
    print(f"Preparing {target} live join test", flush=True)
    prepare_server(root / module)
    prepare_client(root / module)

    # Build the production artifact first so PR CI verifies the exact jar shape
    # that users receive, then assert the removed empty mixin metadata cannot
    # regress before starting the live client/server smoke test.
    build_cmd = command(root, f":{module}:build")
    subprocess.run(build_cmd, cwd=root, check=True)
    subprocess.run(
        [sys.executable, str(root / "tools" / "assert_production_jar.py"), "--module", module],
        cwd=root,
        check=True,
    )

    standalone = packetweave_jar(root, target)
    if check_dependencies:
        check_dependency_rejections(root, target, standalone, timeout)
    install_packetweave(root / module, target, standalone)
    # Check the actual shipped jars and standalone API linkage before launch.
    subprocess.run([
        sys.executable, str(root / "tools" / "verify_packetweave_coinstallation.py"),
        "--screens-jar", str(production_jars(root / module)[0]),
        "--packetweave-jar", str(standalone),
    ], cwd=root, check=True)

    server_run, client_run = prepare_pair(
        root, root / module, command(root, f":{module}:runLiveJoinTestServer"),
        command(root, f":{module}:runLiveJoinTestClient"))
    server = popen(server_run.argv, server_run.cwd, env=server_run.env)
    server_output = OutputPump(server, f"{target}/server")
    client: subprocess.Popen[str] | None = None
    try:
        if server_output.wait_for(SERVER_READY_MARKERS, timeout) is None:
            raise RuntimeError(f"{target}: server did not become ready")

        client_cmd = client_run.argv
        if os.name != "nt" and not os.environ.get("DISPLAY"):
            xvfb = shutil.which("xvfb-run")
            if xvfb is None:
                raise RuntimeError("DISPLAY is unset and xvfb-run is not installed")
            client_cmd = [xvfb, "-a", *client_cmd]

        for attempt in range(1, CLIENT_START_ATTEMPTS + 1):
            client = popen(client_cmd, client_run.cwd, env=client_run.env)
            client_output = OutputPump(client, f"{target}/client")
            if client_output.wait_for((PASS_MARKER,), timeout) is not None:
                try:
                    exit_code = client.wait(timeout=60)
                except subprocess.TimeoutExpired as exc:
                    raise RuntimeError(f"{target}: client passed but did not exit") from exc
                if exit_code != 0:
                    raise RuntimeError(f"{target}: client exited with code {exit_code} after passing")
                print(f"{target}: PASS", flush=True)
                break

            # A still-running client used the whole join timeout, which is a real
            # live-join failure. Only retry clients that exited early, such as a
            # transient Loom downloadAssets/network failure during startup.
            exit_code = client.poll()
            if exit_code is None:
                raise RuntimeError(f"{target}: client did not report a successful live join")
            client_output.thread.join(timeout=5)
            if not retryable_client_startup("".join(client_output.history)):
                raise RuntimeError(f"{target}: client exited before successful live join (code {exit_code}); not a transient pre-launch dependency failure")
            if attempt == CLIENT_START_ATTEMPTS:
                raise RuntimeError(
                    f"{target}: client exited before successful live join "
                    f"after {CLIENT_START_ATTEMPTS} attempts (last exit code {exit_code})"
                )

            print(
                f"{target}: client exited before join (code {exit_code}); "
                f"retrying {attempt + 1}/{CLIENT_START_ATTEMPTS}",
                flush=True,
            )
            stop_tree(client)
            client = None
            time.sleep(CLIENT_RETRY_DELAY)
    finally:
        if client is not None:
            stop_tree(client)
        stop_tree(server, graceful_server=True)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--target", choices=TARGETS, action="append")
    parser.add_argument("--timeout", type=int, default=DEFAULT_TIMEOUT)
    parser.add_argument("--with-packetweave", action="store_true",
                        help=argparse.SUPPRESS)
    parser.add_argument("--check-packetweave-dependency", action="store_true",
                        help="Require real loader rejection with missing and incompatible PacketWeave before the positive join")
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[1]
    targets = args.target or list(TARGETS)
    for target in targets:
        run_target(root, target, args.timeout, args.check_packetweave_dependency)
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (RuntimeError, subprocess.CalledProcessError) as error:
        print(f"LIVE JOIN TEST FAILED: {error}", file=sys.stderr)
        raise SystemExit(1)
