"""Build a data-only FFmpeg companion for one platform from the pinned upstream wheel."""
import argparse
import hashlib
import json
from pathlib import Path
import re
from urllib.request import urlopen
from zipfile import ZipFile, ZIP_STORED


def packages():
    source = Path(__file__).resolve().parents[1] / 'common/src/main/java/com/nstut/simplyscreens/helpers/VideoTools.java'
    for fields in re.findall(r'new Bundle\((.*?)\),', source.read_text(encoding='utf-8'), re.S):
        platform, path, size, sha, entry, length, digest = json.loads('[' + fields + ']')
        yield platform, (path, size, sha, entry, length, digest)


def main():
    pins = dict(packages())
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('platform', choices=sorted(pins))
    parser.add_argument('--out', type=Path, default=Path('build/companions'))
    parser.add_argument('--wheel', type=Path, help='Use an existing imageio-ffmpeg wheel offline')
    options = parser.parse_args()
    path, size, sha, entry, length, digest = pins[options.platform]
    url = 'https://files.pythonhosted.org/packages/' + path
    options.out.mkdir(parents=True, exist_ok=True)
    wheel = options.wheel or options.out / Path(path).name
    if not wheel.exists() and not options.wheel:
        with urlopen(url, timeout=60) as reader:
            data = reader.read(size + 1)
        if len(data) != size or hashlib.sha256(data).hexdigest() != sha:
            raise ValueError('Unexpected download')
        wheel.write_bytes(data)
    if wheel.stat().st_size != size or hashlib.sha256(wheel.read_bytes()).hexdigest() != sha:
        raise ValueError('Unexpected wheel')
    with ZipFile(wheel) as archive:
        executable = archive.read(entry)
        if len(executable) != length or hashlib.sha256(executable).hexdigest() != digest:
            raise ValueError('Invalid executable')

    # Preserve the upstream files and notices, adding only client mod metadata.
    name = 'simply-screens-ffmpeg-' + options.platform + '-0.8.2.jar'
    target = options.out / name
    target.write_bytes(wheel.read_bytes())
    with ZipFile(target, 'a', ZIP_STORED) as jar:
        jar.writestr('fabric.mod.json', json.dumps({
            'schemaVersion': 1, 'id': 'simply_screens_ffmpeg', 'version': '0.8.2',
            'name': 'Simply Screens FFmpeg', 'environment': 'client',
            'description': 'Offline MP4 import support for ' + options.platform,
        }))
        metadata = ('modLoader="lowcodefml"\nloaderVersion="[1,)"\nlicense="See UPSTREAM.txt"\n'
                    '[[mods]]\nmodId="simply_screens_ffmpeg"\nversion="0.8.2"\n'
                    'displayName="Simply Screens FFmpeg"\ndisplayTest="IGNORE_ALL_VERSION"\n')
        for folder in ['META-INF/mods.toml', 'META-INF/neoforge.mods.toml']:
            jar.writestr(folder, metadata)
        jar.writestr('UPSTREAM.txt', 'Contains imageio-ffmpeg 0.8.2 from ' + url +
                     '\nFFmpeg and its dependencies have separate licenses. See https://ffmpeg.org/legal.html'
                     '\nBuild provenance: https://github.com/imageio/imageio-ffmpeg/tree/v0.8.2\n')
    print(target)


if __name__ == '__main__':
    main()
