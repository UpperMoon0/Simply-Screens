"""PID-bounded launches must still use the native loader and side-specific options."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import live_game_plan as plan


class GamePlanTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="game launch ")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.module = self.root / "fabric-1.20.1"
        self.env = {"JAVA_HOME_17": "/jdk", "CI_SUITE": "modern-fabric-1.20.1",
                    "SS_VISUAL_DIR": "visual evidence"}
        self.server = ["gradlew", ":fabric-1.20.1:runLiveJoinTestServer", "--no-daemon"]
        self.client = ["gradlew", ":fabric-1.20.1:runLiveJoinTestClient", "--no-daemon"]

    def write_plan(self, folder, role):
        directory = self.module / "run/live-join" / role
        task = "runLiveJoinTest" + role.title()
        fields = [str(directory.resolve()), "mod classes " + role, sys.executable, "-Drole=" + role,
                  "-Djava.io.tmpdir=/tmp", "-Dorg.lwjgl.system.SharedLibraryExtractPath=/tmp/lwjgl",
                  "-cp", "native classpath", "dev.architectury.TransformerRuntime", "arg with spaces",
                  "", "literal;argument", ""]
        path = folder / task
        path.write_bytes("\0".join(fields).encode())
        return path

    def resolve(self, command, **kwargs):
        self.assertTrue(kwargs["check"])
        if "--init-script" not in command:
            return
        self.assertIn("--no-parallel", command)
        folder = Path(command[-1].split("=", 1)[1])
        for role in ["server", "client"]:
            if any(task.endswith("runLiveJoinTest" + role.title()) for task in command):
                self.write_plan(folder, role)

    def test_resolves_both_roles_before_direct_launch_and_preserves_args(self):
        with patch.object(plan.sys, "platform", "linux"), patch.object(subprocess, "run", side_effect=self.resolve) as run:
            pair = plan.prepare_pair(self.root, self.module, self.server, self.client, env=self.env)
        self.assertEqual(2, run.call_count)
        self.assertEqual([self.server[1], self.client[1]], run.call_args.args[0][1:3])
        self.assertFalse(Path(run.call_args.args[0][-1].split("=", 1)[1]).exists())
        for role, game in zip(["server", "client"], pair):
            self.assertEqual(self.module / "run/live-join" / role, game.cwd)
            self.assertEqual(self.env | {"MOD_CLASSES": "mod classes " + role}, game.env)
            scratch = game.cwd.resolve() / ".jvm-tmp"
            self.assertTrue((scratch / "lwjgl").is_dir())
            self.assertEqual([sys.executable, "-Drole=" + role,
                              "-Djava.io.tmpdir=" + str(scratch),
                              "-Dorg.lwjgl.system.SharedLibraryExtractPath=" + str(scratch / "lwjgl"),
                              "-cp", "native classpath",
                              "dev.architectury.TransformerRuntime", "arg with spaces", "", "literal;argument"],
                             game.argv)

    def test_client_properties_are_never_applied_to_the_server(self):
        for flag in ("-PscreensShaderStack=/cache", "-PnativeServiceFixture=http://127.0.0.1:1234"):
            with patch.object(plan.sys, "platform", "linux"), patch.object(subprocess, "run", side_effect=self.resolve) as run:
                plan.prepare_pair(self.root, self.module, self.server, self.client + [flag], env=self.env)
            self.assertEqual(3, run.call_count)
            self.assertNotIn(flag, run.call_args_list[1].args[0])
            self.assertIn(flag, run.call_args_list[2].args[0])

    def test_wrong_directory_bootstrap_or_incomplete_plan_cannot_launch(self):
        path = self.write_plan(self.root, "client")
        valid = path.read_bytes()
        with self.assertRaisesRegex(RuntimeError, "Invalid native"):
            plan.read_plan(path, self.module / "run/live-join/server", self.env)
        for altered in (valid[:-1], valid.replace(b"dev.architectury.TransformerRuntime", b"LiveGamePlan"),
                        valid.replace(b"native classpath", b""), valid.replace(b"-cp", b"-other")):
            path.write_bytes(altered)
            with self.assertRaises(RuntimeError):
                plan.read_plan(path, self.module / "run/live-join/client", self.env)

    def test_failed_preflight_cannot_fall_back_to_a_game_launch(self):
        with patch.object(plan.sys, "platform", "linux"), patch.object(
                subprocess, "run", side_effect=subprocess.CalledProcessError(1, ["javac"])):
            with self.assertRaises(subprocess.CalledProcessError):
                plan.prepare_pair(self.root, self.module, self.server, self.client, env=self.env)

    def test_gpu_heaps_only_override_vm_options(self):
        for role, limit in (("server", 768), ("client", 1280)):
            path = self.write_plan(self.root, role)
            path.write_bytes(path.read_bytes().replace(b"-cp\0", b"-Xmx8G\0-Xms500m\0-cp\0")
                             .replace(b"literal;argument", b"-Xmx8G"))
            directory = self.module / "run/live-join" / role
            with patch.object(plan.sys, "platform", "win32"):
                game = plan.read_plan(path, directory, {"CI_GRAPHICS_AGENT": "1"})
            args = Path(game.argv[1][1:]).read_text().splitlines()
            self.assertEqual(['"-Xms96m"', f'"-Xmx{limit}m"', '"-Xmx8G"'],
                             [a for a in args if a.startswith('"-Xm')])

    def test_reviewed_larger_budgets_keep_bounded_game_heaps(self):
        for role, limit in (("server", 1024), ("client", 1536)):
            path = self.write_plan(self.root, role)
            directory = self.module / "run/live-join" / role
            with patch.object(plan.sys, "platform", "win32"):
                for budget in ("5632", "6144"):
                    with self.subTest(role=role, budget=budget):
                        game = plan.read_plan(path, directory, {
                            "CI_GRAPHICS_AGENT": "1", "CI_GRAPHICS_BUDGET_MIB": budget})
                        args = Path(game.argv[1][1:]).read_text().splitlines()
                        self.assertEqual(['"-Xms96m"', f'"-Xmx{limit}m"'],
                                         [a for a in args if a.startswith('"-Xm')])
                for budget in ("6143", "6145", "8192", "invalid"):
                    with self.subTest(role=role, budget=budget), self.assertRaisesRegex(RuntimeError, "Unreviewed"):
                        plan.read_plan(path, directory, {
                            "CI_GRAPHICS_AGENT": "1", "CI_GRAPHICS_BUDGET_MIB": budget})

    def test_legacy_java8_keeps_wrapper_with_small_supervisor(self):
        env = {"CI_GRAPHICS_AGENT": "1", "CI_SUITE": "legacy-forge-1.12.2",
               "JAVA_TOOL_OPTIONS": "-Duser.home=work"}
        cmd = ["gradlew.bat", "-Dorg.gradle.jvmargs=-Xmx1024m"]
        with patch.object(plan.sys, "platform", "win32"):
            pair = plan.prepare_pair(self.root, self.module, cmd, cmd, env=env)
        for game in pair:
            self.assertEqual(["gradlew.bat", "-Dorg.gradle.jvmargs=-Xmx384m"], game.argv)
            self.assertIn("-Duser.home=work -Xms64m -Xmx768m", game.env["JAVA_TOOL_OPTIONS"])

    def test_local_development_keeps_wrapper_commands(self):
        with patch.object(subprocess, "run") as run:
            pair = plan.prepare_pair(self.root, self.module, self.server, self.client, env={})
        run.assert_not_called()
        self.assertEqual([self.server, self.client], [game.argv for game in pair])
        self.assertEqual([self.root, self.root], [game.cwd for game in pair])
