"""Verify the shared Git-hook launcher without invoking the installed uv."""

import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

import yaml


ROOT = Path(__file__).resolve().parents[1]
LAUNCHER = ROOT / ".github/hooks/run_uv.sh"


@unittest.skipUnless(shutil.which("bash"), "The Git hooks require Bash")
class UvHookLauncherTest(unittest.TestCase):
    """Cover PATH precedence, standard install locations, and explicit failures."""

    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="uv hook ")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.bash = shutil.which("bash")

    def fake_uv(self, relative):
        executable = self.root / relative
        executable.parent.mkdir(parents=True, exist_ok=True)
        executable.write_text(
            "#!{}\nprintf '%s\\n' \"$@\"\nexit 23\n".format(self.bash),
            encoding="utf-8",
        )
        executable.chmod(0o755)
        return executable

    def run_launcher(self, path=""):
        return subprocess.run(
            [self.bash, str(LAUNCHER), "run", "argument with spaces"],
            env=dict(os.environ, HOME=str(self.root), PATH=path),
            capture_output=True,
            text=True,
            check=False,
        )

    def test_path_precedes_standard_locations_and_preserves_arguments_and_exit(self):
        executable = self.fake_uv("bin/uv")
        local = self.fake_uv(".local/bin/uv")
        local.write_text("#!{}\nexit 99\n".format(self.bash), encoding="utf-8")
        result = self.run_launcher(str(executable.parent))
        self.assertEqual(result.returncode, 23, result.stderr)
        self.assertEqual(result.stdout, "run\nargument with spaces\n")

    def test_standard_user_install_locations(self):
        for relative in (
            ".local/bin/uv",
            ".local/bin/uv.exe",
            ".cargo/bin/uv",
            ".cargo/bin/uv.exe",
        ):
            with self.subTest(relative=relative):
                executable = self.fake_uv(relative)
                result = self.run_launcher()
                self.assertEqual(result.returncode, 23, result.stderr)
                self.assertEqual(result.stdout, "run\nargument with spaces\n")
                executable.unlink()

    def test_missing_uv_reports_error(self):
        script = "OSTYPE=linux-gnu\n" + LAUNCHER.read_text(encoding="utf-8")
        result = subprocess.run(
            [self.bash, "-c", script],
            env=dict(os.environ, HOME=str(self.root), PATH=""),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 127)
        self.assertIn("uv was not found", result.stderr)
        self.assertEqual(result.stdout, "")

    def test_all_uv_hooks_use_shared_launcher(self):
        config = yaml.safe_load((ROOT / ".pre-commit-config.yaml").read_text())
        hooks = [
            hook
            for repo in config["repos"]
            for hook in repo["hooks"]
            if hook["id"]
            in (
                "engineering-capability-coverage",
                "windows-path-length-check",
                "documentation-search-check",
            )
        ]
        self.assertEqual(len(hooks), 3)
        for hook in hooks:
            self.assertTrue(
                hook["entry"].startswith("bash .github/hooks/run_uv.sh run "),
                hook["entry"],
            )
