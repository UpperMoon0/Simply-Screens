"""Compile a local development fixture with a Fabric 1.21.1 client launch plan."""
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile

tools = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(tools))
from live_game_plan import windows_java_args

if __name__ == "__main__":
    fields = Path(sys.argv[1]).read_bytes().decode().split(chr(0))
    javac = Path(fields[2]).with_name("javac.exe" if sys.platform == "win32" else "javac")
    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp)
        args = [str(javac), "-proc:none", "-cp", fields[fields.index("-cp") + 1],
                "-d", tmp, str(tools / "video/NativeVideo.java")]
        subprocess.run(windows_java_args(args, out) if sys.platform == "win32" else args, check=True)
        with zipfile.ZipFile(sys.argv[2], "x") as jar:
            jar.writestr("fabric.mod.json", '{"schemaVersion":1,"id":"ss_video_probe","version":"1.0.0",'
                         '"environment":"client","entrypoints":{"client":["probe.NativeVideo"]}}')
            for f in out.rglob("*.class"):
                jar.write(f, f.relative_to(out))
