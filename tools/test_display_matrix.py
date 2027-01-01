import json
import tempfile
import unittest
from pathlib import Path
from display_matrix import audit, plan


class DisplayMatrixTest(unittest.TestCase):
    def test_coverage_and_unsupported_combinations(self):
        self.assertEqual(168, len(plan("forge-1.20.1", "shader")["cases"]))
        self.assertEqual(420, len(plan("fabric-1.21.1", "combined")["cases"]))
        with self.assertRaises(ValueError):
            plan("forge-1.20.1", "sable")

    def test_empty_plan_cannot_pass(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "capture.json"
            path.write_text(json.dumps(plan("fabric-1.21.1", "combined")))
            with self.assertRaisesRegex(ValueError, "Missing version"):
                audit(path)
