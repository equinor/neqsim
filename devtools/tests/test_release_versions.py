"""CI-safe tests for the core and MCP release version contract."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[2] / ".github/scripts/release_versions.py"


class ReleaseVersionsTest(unittest.TestCase):
    """Test the actual validator entry point using isolated Maven descriptors."""

    def run_validator(self, core, dependency, server, *, combined):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "neqsim-mcp-server").mkdir()
            header = '<project xmlns="http://maven.apache.org/POM/4.0.0">'
            (root / "pom.xml").write_text(
                f"{header}<properties><revision>{core}</revision></properties></project>",
                encoding="utf-8",
            )
            (root / "neqsim-mcp-server/pom.xml").write_text(
                f"{header}<version>{server}</version>"
                f"<properties><revision>{dependency}</revision></properties></project>",
                encoding="utf-8",
            )
            args = [sys.executable, str(SCRIPT), "--root", str(root)]
            if combined:
                args.append("--combined")
            return subprocess.run(args, capture_output=True, text=True, check=False)

    def test_equal_alpha_versions_pass_combined_and_independent(self):
        for combined in (True, False):
            with self.subTest(combined=combined):
                result = self.run_validator(
                    "4.0.0-alpha.1", "4.0.0-alpha.1", "4.0.0-alpha.1",
                    combined=combined,
                )
                self.assertEqual(result.returncode, 0, result.stderr)

    def test_higher_patch_only_allowed_for_independent_server(self):
        for combined, expected in ((False, 0), (True, 1)):
            with self.subTest(combined=combined):
                result = self.run_validator(
                    "4.0.0-alpha.1", "4.0.0-alpha.1", "4.0.3-alpha.1",
                    combined=combined,
                )
                self.assertEqual(result.returncode, expected, result.stderr)

    def test_mismatch_and_invalid_versions_fail_closed(self):
        for core, dependency, server in (
            ("4.0.1", "4.0.1", "4.0.0"),
            ("4.0.0", "4.0.0", "4.1.1"),
            ("4.0.0", "4.0.1", "4.0.0"),
            ("4.0.0-alpha.1", "4.0.0-alpha.1", "4.0.0-alpha.2"),
            ("4.0.0-alpha.01", "4.0.0-alpha.01", "4.0.0-alpha.01"),
            ("${revision}", "${revision}", "${revision}"),
            ("", "", ""),
        ):
            with self.subTest(core=core, dependency=dependency, server=server):
                result = self.run_validator(core, dependency, server, combined=False)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Release version validation failed", result.stderr)


if __name__ == "__main__":
    unittest.main()
