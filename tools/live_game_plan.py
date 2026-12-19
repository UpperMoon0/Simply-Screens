"""Resolve native game commands before occupying a PID-limited Jenkins worker."""
from dataclasses import dataclass
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time


TOOLS = Path(__file__).resolve().parent


@dataclass
class Launch:
    argv: list[str]
    cwd: Path
    env: dict[str, str]



def windows_java_args(argv, directory):
    """Keep long native Minecraft classpaths out of the Windows command line (Java 9+)."""
    path = directory / ".jvm-tmp" / "minecraft.args"
    path.parent.mkdir(parents=True, exist_ok=True)
    if any("\r" in arg or "\n" in arg for arg in argv):
        raise RuntimeError("Unexpected newline in native launch plan")
    quoted = ['"' + arg.replace("\\", "\\\\").replace('"', '\\"') + '"' for arg in argv[1:]]
    path.write_text("\n".join(quoted) + "\n", encoding="utf-8")
    return [argv[0], "@" + str(path.resolve())]


def read_plan(path, expected, env):
    # No shell interpretation. JVM arguments, including empty arguments and
    # paths containing spaces, are delimited by the one byte argv cannot use.
    fields = path.read_bytes().decode("utf-8").split("\0")
    if len(fields) < 7 or fields[-1] != "" or Path(fields[0]) != expected.resolve():
        raise RuntimeError(f"Invalid native launch plan for {expected}")
    argv = fields[2:-1]
    java = Path(argv[0])
    if not java.is_absolute() or not os.access(java, os.X_OK) or "-cp" not in argv:
        raise RuntimeError("Missing native Java launcher or classpath")
    cp = argv.index("-cp")
    if len(argv) <= cp + 2 or not argv[cp + 1] or argv[cp + 2] in ("", "LiveGamePlan"):
        raise RuntimeError("Missing game classpath or main class")
    if any(arg.startswith("-Xbootclasspath/a:" + str(path.parent)) for arg in argv):
        raise RuntimeError("Preflight bootstrap escaped into a game command")
    # The Linux workers mount /tmp noexec. Gradle has already exited and
    # its plan directory is ephemeral. Keep native files with each game.
    scratch = expected.resolve() / ".jvm-tmp"
    natives = scratch / "lwjgl"
    natives.mkdir(mode=0o700, parents=True, exist_ok=True)
    options = ("-Djava.io.tmpdir=", "-Dorg.lwjgl.system.SharedLibraryExtractPath=")
    argv[1:cp] = [arg for arg in argv[1:cp] if not arg.startswith(options)] + [
        options[0] + str(scratch), options[1] + str(natives)]
    if sys.platform == "win32":
        if env.get("CI_GRAPHICS_AGENT") == "1":
            # JVM ergonomics see host RAM rather than the shared Windows Job limit.
            # Reserve room for native buffers, driver allocations and Jenkins.
            budget = env.get("CI_GRAPHICS_BUDGET_MIB") or "4096"
            # The 6 GiB envelope adds native headroom without larger Java heaps.
            heaps = {"4096": {"server": 768, "client": 1280},
                     "5632": {"server": 1024, "client": 1536},
                     "6144": {"server": 1024, "client": 1536}}
            if budget not in heaps:
                raise RuntimeError("Unreviewed graphics Job Object budget")
            heap = heaps[budget][expected.name]
            sizes = ("-Xms", "-Xmx", "-XX:ActiveProcessorCount=", "-XX:InitialHeapSize=",
                     "-XX:MaxHeapSize=", "-XX:ReservedCodeCacheSize=")
            argv[1:cp] = [a for a in argv[1:cp] if not a.startswith(sizes)] + [
                "-Xms96m", f"-Xmx{heap}m", "-XX:ActiveProcessorCount=2", "-XX:ReservedCodeCacheSize=128m"]
        argv = windows_java_args(argv, expected)
    return Launch(argv, expected, env | ({"MOD_CLASSES": fields[1]} if fields[1] else {}))


# A failed download must not become a successful launch plan. Only a concrete
# transient transport failure of the loader asset task is eligible for one
# recovery attempt; the original per-command deadline still applies.
_ASSET_TASK = re.compile(r"Execution failed for task '(:[^'\r\n]+:downloadAssets)'\.", re.I)
_TRANSIENT_ASSET_TRANSPORT = re.compile(
    r"SocketTimeoutException|Connection reset|Connection timed out|"
    r"Read timed out|HTTP(?: response)? (?:status |code[: ]+)(?:429|50[0234])\b|"
    r"received status code (?:429|50[0234])\b", re.I)
_FATAL_ASSET_FAILURE = re.compile(
    r"checksum|hash mismatch|digest mismatch|integrity check failed|access denied|"
    r"AccessDeniedException|No space left|disk full|OutOfMemoryError|"
    r"compilation failed|PKIX path building failed|SSLHandshakeException|"
    r"(?:status |code[: ]+)(?:401|403|404)\b|sha-?1 mismatch", re.I)


def retryable_asset_failure(output, target):
    # Scope transport evidence to the terminal Gradle failure, not earlier
    # recoverable repository errors. The stacktrace can repeat the task name.
    sections = re.split(r"\* What went wrong:", output, flags=re.I)
    if len(sections) != 2:
        return False
    detail = sections[1]
    tasks = set(re.findall(r"Execution failed for task '([^'\r\n]+)'\.", detail, re.I))
    return (tasks == {f":{target}:downloadAssets"} and bool(_ASSET_TASK.search(detail))
            and bool(_TRANSIENT_ASSET_TRANSPORT.search(detail))
            and not _FATAL_ASSET_FAILURE.search(detail))


def run_game_preflight(command, cwd, env, target, timeout, plans=None):
    # Preserve the real Gradle task graph, including asset hash verification.
    # Stack traces distinguish transport failures from corrupt assets, disk or
    # build defects; do not retry an unclassified DownloadException.
    command = [*command, "--stacktrace"]
    deadline = time.monotonic() + timeout
    for attempt in range(2):
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise subprocess.TimeoutExpired(command, timeout)
        # A partially written plan from a failed attempt must never survive a
        # retry; preserve the other side if it was prepared separately.
        if plans is not None:
            for role in ("Server", "Client"):
                if any(arg.endswith("runLiveJoinTest" + role) for arg in command):
                    (plans / ("runLiveJoinTest" + role)).unlink(missing_ok=True)
        try:
            result = subprocess.run(command, cwd=cwd, env=env, check=True, timeout=remaining,
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    text=True, encoding="utf-8", errors="replace")
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as failure:
            output = failure.stdout or ""
            if isinstance(output, bytes):
                output = output.decode("utf-8", errors="replace")
            print(output, end="" if output.endswith("\n") else "\n", flush=True)
            if (not isinstance(failure, subprocess.CalledProcessError) or attempt
                    or not retryable_asset_failure(output, target)
                    or deadline - time.monotonic() <= 3):
                raise
            print(f"{target}: retrying confirmed transient asset transport failure once", flush=True)
            time.sleep(3)
        else:
            if result.stdout:
                print(result.stdout, end="" if result.stdout.endswith("\n") else "\n", flush=True)
            return


def prepare_pair(cwd, module, server, client, *, env=None, timeout=600):
    """Keep the actual loader task graphs but release Gradle before the games overlap."""
    env = dict(os.environ if env is None else env)
    graphics = sys.platform == "win32" and env.get("CI_GRAPHICS_AGENT") == "1"
    suite = env.get("CI_SUITE", "")
    hardware = graphics and (suite.startswith("modern-") or
                             suite in ("legacy-fabric-26.2", "legacy-neoforge-26.2"))
    if graphics and suite.startswith("legacy-") and not hardware:
        # Java 8 games cannot expand @files. Keep their Gradle supervisors
        # small and give both the wrapper and game a low initial heap.
        env["JAVA_TOOL_OPTIONS"] = (env.get("JAVA_TOOL_OPTIONS", "") +
                                    " -Xms64m -Xmx768m -XX:ActiveProcessorCount=2").strip()
        def bounded(cmd):
            return ["-Dorg.gradle.jvmargs=-Xmx384m" if arg.startswith("-Dorg.gradle.jvmargs=")
                    else arg for arg in cmd]
        return Launch(bounded(server), cwd, env), Launch(bounded(client), cwd, env)
    if (sys.platform != "linux" and not hardware) or not env.get("CI_SUITE", "").startswith(("modern-", "legacy-")):
        return Launch(server, cwd, env), Launch(client, cwd, env)
    # All Jenkins lanes have this compiler, including ForgeGradle 3 on JDK 8.
    javac = Path(env["JAVA_HOME_17"]) / ("bin/javac.exe" if hardware else "bin/javac")
    with tempfile.TemporaryDirectory(prefix="screens-games-") as tmp:
        subprocess.run([str(javac), "--release", "8", "-d", tmp, str(TOOLS / "LiveGamePlan.java")],
                       cwd=cwd, env=env, check=True, timeout=timeout)
        extra = ["--no-parallel", "--init-script", str(TOOLS / "prepare_live_games.gradle"),
                 "-PscreensGamePlans=" + tmp]
        # Keep shader and native service fixture properties client-only.
        commands = [server, client]
        if server[0] == client[0] and server[2:] == client[2:]:
            commands = [[server[0], server[1], client[1], *server[2:]]]
        for cmd in commands:
            run_game_preflight([*cmd, *extra], cwd, env, module.name, timeout, Path(tmp))
        runtime = module / "run/live-join"
        return (read_plan(Path(tmp) / "runLiveJoinTestServer", runtime / "server", env),
                read_plan(Path(tmp) / "runLiveJoinTestClient", runtime / "client", env))
