"""Verify the shared block textures and the controller's directional model."""
import json
import unittest
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'common/src/main/resources/assets/simply_screens'
MODULES = ('common-1.20.1', 'common-1.21.1', 'neoforge-26.1.2')


class ControllerTexturesTest(unittest.TestCase):
    def test_block_textures_are_opaque_16px(self):
        for name in ('screen_side', 'screen_side_anchor', 'screen_controller_front', 'screen_front'):
            with self.subTest(name=name):
                with Image.open(ASSETS / 'textures/block' / (name + '.png')) as image:
                    self.assertEqual(image.size, (16, 16))
                    self.assertEqual(image.convert('RGBA').getchannel('A').getextrema(), (255, 255))
                    if name == 'screen_front':
                        self.assertEqual(image.convert('RGB').getextrema(), ((0, 0), (0, 0), (0, 0)))

    def test_controller_front_and_casing_are_directional(self):
        for module in MODULES:
            with self.subTest(module=module):
                assets = ROOT / module / 'src/main/resources/assets/simply_screens'
                model = json.loads((assets / 'models/block/screen_controller.json').read_text())
                self.assertEqual(model['parent'], 'minecraft:block/orientable')
                self.assertEqual(model['textures'], {
                    'front': 'simply_screens:block/screen_controller_front',
                    'side': 'simply_screens:block/screen_side',
                    'top': '#side',
                    'bottom': '#side',
                })
                variants = json.loads((assets / 'blockstates/screen_controller.json').read_text())['variants']
                self.assertEqual({k: v.get('y', 0) for k, v in variants.items()},
                                 {'facing=north': 0, 'facing=east': 90, 'facing=south': 180, 'facing=west': 270})
                self.assertTrue(all(v['model'] == 'simply_screens:block/screen_controller' for v in variants.values()))


if __name__ == '__main__':
    unittest.main()
