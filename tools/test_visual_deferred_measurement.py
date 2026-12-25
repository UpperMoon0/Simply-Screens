"""A shader capture must never need the pixel oracle while its JVMs are alive."""
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

import visual_test as visual


class DeferredMeasurementTests(unittest.TestCase):
    def run_capture(self, *, deferred=True, client_exit=0, missing=False, bad=False):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp)
            stage=root/'stage'
            stage.mkdir()
            evidence=root/'evidence'
            target='forge-1.20.1'
            cases=[dict(id='first'),dict(id='second')]
            stopped=[]
            measured=[]
            published=[]
            server=Mock()
            client=Mock()
            client.returncode=client_exit
            plan=SimpleNamespace(argv=['java'],cwd=stage,env={})

            def launch(command, cwd, log, env):
                if log.name.endswith('server-process.log'):
                    log.write('Done (0.1s)!\n')
                    log.flush()
                    return server
                return client

            def capture(predicate, directory, *args):
                request=directory/f'request-{len(published)+1}.json'
                case=json.loads(request.read_text())
                published.append((request,case))
                for previous, expected in published:
                    self.assertEqual(expected,json.loads(previous.read_text()))
                for i in range(visual.sample_count(case)):
                    stem=f'{case["id"]}-{i:02d}'
                    visual.atomic_json(directory/(stem+'.json'),dict(
                        **case,sample=i,submissions=1,clouds='OFF',
                        graphicsVendor='vendor',graphicsRenderer='gpu',graphicsVersion='1'))
                    if not missing or i!=0:
                        (directory/(stem+'.png')).touch()
                self.assertTrue(predicate())

            def measure(path, frame):
                self.assertEqual([client,server] if deferred else [],stopped)
                if deferred:
                    self.assertTrue((evidence/'finish.txt').is_file())
                    client.wait.assert_called_once()
                measured.append((frame['id'],frame['sample']))
                failed=bad and frame['id']=='second' and frame['sample']==0
                return dict(status='pixel-failure' if failed else 'pass',
                            image_errors=1.0 if failed else 0.0,occlusion_errors=0.0)

            with (
                patch.object(visual,'launch',side_effect=launch),
                patch.object(visual,'wait_until',side_effect=capture),
                patch.object(visual,'remove_runtime_when_quiet'),
                patch.object(visual,'capture_failure_threads'),
                patch.object(visual.live,'command',return_value=['java']),
                patch.object(visual.live,'prepare_pair',return_value=(plan,plan)),
                patch.object(visual.live,'install_packetweave'),
                patch.object(visual.live,'stop_tree',side_effect=lambda process,**kw: stopped.append(process)),
            ):
                args=(stage,target,'fixed',evidence,None)
                kwargs=dict(scenario_list=cases,pixel_measure=measure,validate_outcome=False,
                            defer_pixel_measure=deferred)
                if client_exit or missing:
                    with self.assertRaisesRegex(RuntimeError,'client nonzero exit|missing captured framebuffer'):
                        visual.run_variant(*args,**kwargs)
                    self.assertEqual([],measured)
                    self.assertEqual([client,server],stopped)
                    return
                results=visual.run_variant(*args,**kwargs)
            self.assertEqual([client,server],stopped)
            self.assertEqual([(c['id'],i) for c in cases for i in range(visual.sample_count(c))],measured)
            self.assertEqual(results,json.loads((evidence/'measurements.json').read_text()))
            self.assertEqual(cases,[case for _,case in published])
            self.assertFalse((evidence/'request.json').exists())
            self.assertEqual('pass',results['first']['status'])
            self.assertEqual('pixel-failure' if bad else 'pass',results['second']['status'])
            return results

    def test_deferred_capture_preserves_every_result(self):
        self.assertEqual(self.run_capture(deferred=False,bad=True),self.run_capture(bad=True))

    def test_runtime_failure_overrides_captured_frames(self):
        self.run_capture(client_exit=1)

    def test_missing_frame_fails_before_analysis(self):
        self.run_capture(missing=True)


if __name__=='__main__':
    unittest.main()
