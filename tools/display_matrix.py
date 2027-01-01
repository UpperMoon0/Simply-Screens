"""Plan captures and audit recorded evidence for moving formatted displays."""
import argparse
import hashlib
import itertools
import json
from pathlib import Path
from PIL import Image
from visual_cases import FACES, TARGETS

MEDIA = ("static", "caption", "layer", "alpha", "gif", "apng", "mp4")
MOVING = {"fabric-1.21.1", "neoforge-1.21.1"}
MODES = ("vanilla", "shader", "sable", "combined")
CHECKS = ("clipping", "flicker", "duplicates", "stale")


def plan(target, mode):
    moving = mode in ("sable", "combined")
    if moving and target not in MOVING:
        raise ValueError("No Sable integration on this target")
    phases = ("before", "assembled", "moving", "disassembled", "reload") if moving else ("before", "reload")
    versions = ["minecraft", "loader", "screens", "openui", "packetweave"]
    if moving:
        versions.extend(["sable", "companion"])
    if mode in ("shader", "combined"):
        versions.extend(["shader_loader", "shader_pack", "renderer"])
    cases = {}
    for face, size, media, phase in itertools.product(FACES, (2, 8), MEDIA, phases):
        key = f"{face}-{size}-{media}-{phase}"
        cases[key] = dict(pose=None, frames=[], **dict.fromkeys(CHECKS))
    return dict(target=target, mode=mode, versions=dict.fromkeys(versions), cases=cases)


def audit(path):
    actual = json.loads(path.read_text(encoding="utf8"))
    if actual["mode"] not in MODES or actual["target"] not in TARGETS:
        raise ValueError("Unknown target or mode")
    required = plan(actual["target"], actual["mode"])
    for component in required["versions"]:
        version = actual["versions"].get(component)
        if not isinstance(version, str) or not version.strip():
            raise ValueError("Missing version for " + component)
    seen = set()
    for key in required["cases"]:
        case = actual["cases"][key]
        if not case["pose"] or len(case["frames"]) < 3:
            raise ValueError("Missing camera pose or sequence for " + key)
        if any(case.get(check) is not False for check in CHECKS):
            raise ValueError("Failed or unreviewed " + key)
        digests = set()
        for filename in case["frames"]:
            frame = (path.parent / filename).resolve()
            if not frame.is_relative_to(path.parent.resolve()) or frame in seen:
                raise ValueError("Capture reused or outside evidence directory")
            seen.add(frame)
            with Image.open(frame) as image:
                image.load()
                if image.size != (960, 720):
                    raise ValueError("Unexpected viewport " + key)
                digests.add(hashlib.sha256(image.tobytes()).digest())
        if len(digests) == 1 and ("-moving" in key or key.split("-")[2] in {"gif", "apng", "mp4"}):
            raise ValueError("Identical sequence " + key)
    print(len(required["cases"]), "reviewed cases with complete evidence")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("path", type=Path)
    parser.add_argument("--target", choices=TARGETS)
    parser.add_argument("--mode", choices=MODES)
    args = parser.parse_args()
    if args.target and args.mode:
        with args.path.open("x", encoding="utf8") as file:
            json.dump(plan(args.target, args.mode), file, indent=2)
    else:
        audit(args.path)
