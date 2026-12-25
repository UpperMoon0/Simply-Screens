"""Protect the NeoForge JUnit-only native provider build and runtime isolation."""
from pathlib import Path
import tomllib
import unittest

ROOT = Path(__file__).resolve().parents[1]


class PacketWeaveTestProviderContractTests(unittest.TestCase):
    def test_unit_runtime_has_native_provider_instead_of_compile_only_api(self):
        build = (ROOT / "neoforge-26.1.2/build.gradle").read_text()
        self.assertIn("apply from: file('../gradle/packetweave.gradle')", build)
        self.assertIn("testRuntimeOnly files(packetweaveNative(project.name))", build)
        self.assertNotIn("packetweaveTestRuntimeJar", build)
        self.assertNotIn("packetweave-api", build)

    def test_provider_uses_real_pinned_entrypoint_metadata_and_assets(self):
        from packetweave_binary import packetweave_binary
        import zipfile
        with zipfile.ZipFile(packetweave_binary("neoforge-26.1.2")) as archive:
            parsed = tomllib.loads(archive.read("META-INF/neoforge.mods.toml").decode())
            self.assertEqual("packetweave", parsed["mods"][0]["modId"])
            self.assertEqual("0.1.7", parsed["mods"][0]["version"])
            self.assertIn("com/nstut/packetweave/api/TransferRegistry.class", archive.namelist())
            self.assertIn("com/nstut/packetweave/neoforge/PacketWeaveNeoForge.class", archive.namelist())
            self.assertIn("assets/packetweave/icon.png", archive.namelist())
            self.assertTrue(any("LICENSE" in name for name in archive.namelist()))

    def test_live_launches_have_no_implicit_unit_test_provider(self):
        runtime = (ROOT / "packetweave-runtime.gradle").read_text()
        self.assertNotIn("packetWeaveTestProvider", runtime)
        self.assertNotIn("packetWeaveTestRuntimeJar", runtime)
        build = (ROOT / "neoforge-26.1.2/build.gradle").read_text()
        self.assertNotRegex(build, r"sourceSet\(packetWeaveTestProvider\)")
        self.assertNotRegex(build, r"(?s)jar\s*\{[^}]*packetWeaveTestProvider")


if __name__ == "__main__":
    unittest.main()
