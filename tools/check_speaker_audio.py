"""Compare the standalone Screens audio subset with a local Simply Speakers checkout."""
import argparse
from pathlib import Path


def verify(speakers):
    screens = Path(__file__).resolve().parents[1]
    for kind, names in [('main', ['AudioGain', 'BoundaryFade']), ('test', ['AudioGainTest', 'BoundaryFadeTest'])]:
        directory = Path('common/src') / kind / 'java/com/nstut'
        for name in names:
            expected = (speakers / directory / 'simplyspeakers/audio' / (name + '.java')).read_text(encoding='utf8')
            actual = (screens / directory / 'simplyscreens/audio' / (name + '.java')).read_text(encoding='utf8')
            if actual != expected.replace('simplyspeakers.audio', 'simplyscreens.audio'):
                raise SystemExit('Speaker audio drift in ' + name)
    directory = Path('common/src/main/java/com/nstut')
    spatial = (speakers / directory / 'simplyspeakers/audio/SpatialAudioCalculator.java').read_text(encoding='utf8')
    start = spatial.index('    public static float calculateDistanceGain(')
    end = spatial.index('\n    }', start) + 6
    if spatial[start:end] not in (screens / directory / 'simplyscreens/audio/ScreenGain.java').read_text(encoding='utf8'):
        raise SystemExit('Speaker distance curve changed')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('speakers', type=Path)
    verify(parser.parse_args().speakers)
