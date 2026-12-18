import tempfile
import unittest
import subprocess
import re
from unittest.mock import patch
from pathlib import Path

import build_openui


class BuildOpenUiTest(unittest.TestCase):
    def test_cold_dependency_checkout_preserves_source_cleanliness(self):
        root = Path(__file__).resolve().parents[1]
        relative = "build/ci-dependencies/OpenUI-MC"
        # Exercise the same git status query used by the playlist receipt, not
        # just a textual ignore-pattern assertion. Keep real source edits visible.
        with tempfile.TemporaryDirectory() as directory:
            project = Path(directory)
            (project / ".gitignore").write_bytes((root / ".gitignore").read_bytes())
            (project / "source.java").write_text("original\n")
            def git(*args):
                return subprocess.check_output(["git", *args], cwd=project, text=True).strip()
            git("init", "--quiet")
            git("add", ".gitignore", "source.java")
            git("-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--quiet", "-m", "fixture")
            dependency = project / relative
            dependency.mkdir(parents=True)
            subprocess.run(["git", "init", "--quiet", str(dependency)], check=True)
            (dependency / "gradlew").write_text("cold dependency wrapper\n")
            self.assertEqual("", git("status", "--porcelain"))
            # The old unignored path reproduces the exact cold-runner failure.
            old = project / "OpenUI-MC"
            old.mkdir()
            (old / "gradlew").write_text("old cold dependency wrapper\n")
            self.assertIn("?? OpenUI-MC/", git("status", "--porcelain"))
            (project / "source.java").write_text("modified\n")
            self.assertIn("M source.java", git("status", "--porcelain"))

    def test_property_value_accepts_spaced_gradle_property(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "gradle.properties"
            path.write_text("openui_version = 0.0.8\n", encoding="utf-8")
            self.assertEqual("0.0.8", build_openui.property_value(path, "openui_version"))

    def test_transient_repository_failures_are_retryable(self):
        for status in (429, 500, 502, 503, 504):
            self.assertTrue(build_openui.transient_failure(
                f"Could not GET artifact. Received status code {status} from server"
            ))
        self.assertFalse(build_openui.transient_failure("Compilation failed with 12 errors"))

    def test_verify_only_with_missing_corrupt_and_unreviewed_binaries(self):
        import hashlib
        target = "fabric-1.20.1"
        with tempfile.TemporaryDirectory() as directory, patch.object(build_openui.subprocess, "Popen") as gradle:
            root = Path(directory)
            version = "0.0.20"
            path, = build_openui.artifact_paths(version, root, (target,))
            with self.assertRaisesRegex(RuntimeError, "Missing or corrupt"):
                build_openui.verify_artifacts(version, root, (target,))
            path.parent.mkdir(parents=True)
            path.write_bytes(b"jar")
            with self.assertRaisesRegex(RuntimeError, "Missing or corrupt"):
                build_openui.verify_artifacts(version, root, (target,))
            with patch.dict(build_openui.PUBLIC_SHA256, {target: hashlib.sha256(b"jar").hexdigest()}):
                build_openui.verify_artifacts(version, root, (target,))
            with self.assertRaisesRegex(RuntimeError, "Unreviewed"):
                build_openui.verify_artifacts("0.0.19", root, (target,))
            gradle.assert_not_called()

    def test_published_artifacts_cover_every_target(self):
        self.assertEqual(set(build_openui.TARGETS), set(build_openui.PUBLIC_SHA256))
        for digest in build_openui.PUBLIC_SHA256.values():
            self.assertRegex(digest, r"^[0-9a-f]{64}$")

    def test_compile_error_is_not_transient_after_repository_recovery(self):
        self.assertFalse(build_openui.transient_failure("connection reset; retry succeeded\\nCompilation failed"))

    def test_target_scope_retains_shared_fabric_compile_dependencies(self):
        self.assertEqual(("fabric-1.20.1", "forge-1.20.1"), build_openui.required_targets("forge-1.20.1"))
        self.assertEqual(("fabric-1.21.1", "neoforge-1.21.1"), build_openui.required_targets("neoforge-1.21.1"))
        self.assertEqual(("neoforge-26.1.2",), build_openui.required_targets("neoforge-26.1.2"))
        self.assertEqual(build_openui.TARGETS, build_openui.required_targets(None))

    def test_expected_artifacts_cover_every_supported_target(self):
        paths = build_openui.artifact_paths("0.0.8", Path("/m2"))
        self.assertEqual(len(build_openui.TARGETS), len(paths))
        for target, path in zip(build_openui.TARGETS, paths):
            self.assertEqual(f"openui-mc-{target}-0.0.8.jar", path.name)
            self.assertIn(f"openui-mc-{target}", path.parts)


if __name__ == "__main__":
    unittest.main()
