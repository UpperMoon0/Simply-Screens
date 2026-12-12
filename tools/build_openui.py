#!/usr/bin/env python3
"""Verify the OpenUI runtime artifacts staged by the central Maven consumer."""
from __future__ import annotations

import argparse
import hashlib
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
TARGETS = (
    "fabric-1.20.1",
    "forge-1.20.1",
    "fabric-1.21.1",
    "neoforge-1.21.1",
    "neoforge-26.1.2",
)
PUBLIC_SHA256 = {
    "fabric-1.20.1": "9061742dcca3044b7b1e0267455a39637a6172255362a36bf1868ff37870eb7a",
    "fabric-1.21.1": "b55294aa184e03fde308fae61c411abd52d222b47c44a2aa36a1e79d098e8648",
    "forge-1.20.1": "148ade3594af82ecac3f927297efed7937e33e52260e5a6e4c97b613bbb93dfa",
    "neoforge-1.21.1": "53a9d9b7d500ffee867f97aaac993e442506c18436d86a5381220800be26ca7c",
    "neoforge-26.1.2": "ffa01742cacedeb83571b5a8b9f626af9557e6e86eea31172f6bb136ffe157e4"
}
FATAL_MARKERS = (
    "compilation failed",
    "compilation error",
    "nosuchfileexception",
)
TRANSIENT_MARKERS = (
    "received status code 429",
    "received status code 500",
    "received status code 502",
    "received status code 503",
    "received status code 504",
    "connection reset",
    "connection timed out",
    "read timed out",
    "remote host terminated the handshake",
    "temporary failure in name resolution",
)


def property_value(path: Path, key: str) -> str:
    prefix = key + "="
    for raw in path.read_text(encoding="utf-8").splitlines():
        compact = raw.replace(" ", "")
        if compact.startswith(prefix):
            value = compact[len(prefix):].strip()
            if value:
                return value
    raise RuntimeError(f"missing {key} in {path}")


def required_version() -> str:
    return property_value(ROOT / "gradle.properties", "openui_version")


def required_targets(target: str | None) -> tuple[str, ...]:
    if target is None:
        return TARGETS
    if target == "forge-1.20.1":
        return ("fabric-1.20.1", target)
    if target == "neoforge-1.21.1":
        return ("fabric-1.21.1", target)
    if target not in TARGETS:
        raise ValueError(f"Unsupported OpenUI target: {target}")
    return (target,)


def artifact_paths(version: str, maven_root: Path, targets: tuple[str, ...] = TARGETS) -> tuple[Path, ...]:
    return tuple(
        maven_root / "com" / "nstut" / f"openui-mc-{target}" / version
        / f"openui-mc-{target}-{version}.jar"
        for target in targets
    )


def verify_artifacts(version: str, maven_root: Path, targets: tuple[str, ...] = TARGETS) -> None:
    for target, path in zip(targets, artifact_paths(version, maven_root, targets)):
        if version != "0.0.20" or target not in PUBLIC_SHA256:
            raise RuntimeError("Unreviewed OpenUI target or version")
        if (not path.is_file() or path.is_symlink()
                or hashlib.sha256(path.read_bytes()).hexdigest() != PUBLIC_SHA256[target]):
            raise RuntimeError(f"Missing or corrupt OpenUI binary: {path}. See docs/requested-generations.md.")


def run_attempt(command: list[str], project: Path) -> tuple[int, str]:
    process = subprocess.Popen(
        command,
        cwd=project,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    )
    assert process.stdout is not None
    lines: list[str] = []
    for line in process.stdout:
        print(line, end="", flush=True)
        lines.append(line)
    return process.wait(), "".join(lines)


def transient_failure(output: str) -> bool:
    lowered = output.lower()
    # An earlier recovered repository error must not mask a later fatal build error.
    if any(marker in lowered for marker in FATAL_MARKERS):
        return False
    return any(marker in lowered for marker in TRANSIENT_MARKERS)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--maven-root", type=Path, default=Path.home() / ".m2" / "repository")
    parser.add_argument("--verify-only", action="store_true", help="Accepted for compatibility. Always verify.")
    parser.add_argument("--target", choices=TARGETS, help="Verify only this loader and any shared compile dependency")
    args = parser.parse_args()
    version = required_version()
    targets = required_targets(args.target)
    verify_artifacts(version, args.maven_root.expanduser().resolve(), targets)
    print(f"Verified {len(targets)} OpenUI {version} Maven-local artifacts.")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (OSError, RuntimeError, subprocess.CalledProcessError) as exc:
        print(f"OpenUI dependency setup failed: {exc}", file=sys.stderr)
        raise SystemExit(1)
