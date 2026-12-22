import json
import tempfile
import unittest
from pathlib import Path

import shader_test as shader


class ShaderLoginTraceFixtureTests(unittest.TestCase):
    def test_only_fabric_1201_shader_snapshot_gets_both_peer_traces(self):
        with tempfile.TemporaryDirectory() as d:
            stage = Path(d)
            shader.visual.snapshot(shader.ROOT, stage)
            shader.instrument(stage)
            module = stage / 'common-1.20.1'
            base = module / shader.visual.PACKAGE
            config = module / 'src/main/resources/simplyscreens-color.mixins.json'
            before = config.read_bytes()
            mixin = base / 'client/mixin/ShaderLoginTrace.java'
            handler = base / 'testing/visual/ShaderLoginTraceHandler.java'
            for target in shader.TARGETS:
                if target != 'fabric-1.20.1':
                    shader.instrument_login_trace(stage, target)
                    self.assertEqual(before, config.read_bytes())
                    self.assertFalse(mixin.exists())
                    self.assertFalse(handler.exists())
            shader.instrument_login_trace(stage, 'fabric-1.20.1')
            old = json.loads(before)
            new = json.loads(config.read_bytes())
            old['mixins'].append('ShaderLoginTrace')
            self.assertEqual(old, new)
            self.assertEqual(mixin.read_bytes(),
                             (stage / 'tools/shader/ShaderLoginTrace.java').read_bytes())
            self.assertEqual(handler.read_bytes(),
                             (stage / 'tools/shader/ShaderLoginTraceHandler.java').read_bytes())
            self.assertFalse((shader.ROOT / 'common-1.20.1' / shader.visual.PACKAGE /
                              'client/mixin/ShaderLoginTrace.java').exists())
