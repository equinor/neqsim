"""Regression contracts for contributor-facing Java package guidance."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CONTRIBUTING = ROOT / "CONTRIBUTING.md"
REPOSITORY_README = ROOT / "README.md"
DEVELOPER_SETUP = ROOT / "docs/development/DEVELOPER_SETUP.md"
QUICK_REFERENCE = ROOT / "docs/development/contributing-structure.md"
GETTING_STARTED = ROOT / "docs/development/GETTING_STARTED_DEVELOPER.md"
VSCODE_SETTINGS = ROOT / ".vscode/settings.json"
POM = ROOT / "neqsim-process/pom.xml"
CURRENT_PACKAGES = (
    "neqsim.thermo",
    "neqsim.physicalproperties",
    "neqsim.process",
    "neqsim.chemicalreactions",
    "neqsim.statistics.parameterfitting",
    "neqsim.util",
)


class ContributorPackageGuidanceDocumentationTest(unittest.TestCase):
    def test_both_guides_name_current_java_package_boundaries(self):
        for path in (CONTRIBUTING, QUICK_REFERENCE):
            text = path.read_text(encoding="utf-8")
            with self.subTest(path=path.relative_to(ROOT).as_posix()):
                for package in CURRENT_PACKAGES:
                    self.assertIn(package, text)
                self.assertNotIn("com.equinor.neqsim", text)
                self.assertNotIn("processsimulation", text)
                self.assertNotIn("neqsim.parameterfitting", text)

    def test_contributing_links_the_canonical_quick_reference(self):
        text = CONTRIBUTING.read_text(encoding="utf-8")
        relative = Path("docs/development/contributing-structure.md")
        link = f"[{relative.as_posix()}]({relative.as_posix()})"

        self.assertEqual(1, text.count(link))
        self.assertTrue((ROOT / relative).is_file())
        self.assertNotIn(
            "[docs/contributing-structure.md](docs/contributing-structure.md)",
            text,
        )

    def test_repository_readme_links_canonical_contributor_guides(self):
        text = REPOSITORY_README.read_text(encoding="utf-8")
        expected = (
            ("Developer setup guide", DEVELOPER_SETUP),
            ("Contributing structure", QUICK_REFERENCE),
        )

        for label, target in expected:
            relative = target.relative_to(ROOT)
            link = f"[{label}]({relative.as_posix()})"
            with self.subTest(link=link):
                self.assertEqual(1, text.count(link))
                self.assertTrue(target.is_file())
                target_text = target.read_text(encoding="utf-8")
                self.assertTrue(target_text.startswith("---\n"))
                self.assertIn("description:", target_text.split("---", 2)[1])

        self.assertNotIn("](docs/DEVELOPER_SETUP.md)", text)
        self.assertNotIn("](docs/contributing-structure.md)", text)


    def test_contributor_tooling_matches_the_pinned_formatter(self):
        contributing = CONTRIBUTING.read_text(encoding="utf-8")
        getting_started = GETTING_STARTED.read_text(encoding="utf-8")
        settings = VSCODE_SETTINGS.read_text(encoding="utf-8")
        pom = POM.read_text(encoding="utf-8")

        pom_version = re.search(
            r"<checkstyle.version>([^<]+)</checkstyle.version>", pom
        )
        settings_version = re.search(
            r'"java\.checkstyle\.version":\s*"([^"]+)"', settings
        )
        contributing_version = re.search(
            r'"java\.checkstyle\.version":\s*"([^"]+)"', contributing
        )
        self.assertIsNotNone(pom_version)
        self.assertIsNotNone(settings_version)
        self.assertIsNotNone(contributing_version)
        self.assertEqual(pom_version.group(1), settings_version.group(1))
        self.assertEqual(pom_version.group(1), contributing_version.group(1))

        for text in (settings, contributing):
            with self.subTest(document="workspace or contributing guide"):
                self.assertIn(
                    '"java.format.settings.url": '
                    '"${workspaceFolder}/.config/neqsim_formatter.xml"',
                    text,
                )
                self.assertIn(
                    '"java.format.settings.profile": "neqsim_formatter"', text
                )
                self.assertIn('"editor.formatOnSave": false', text)
                self.assertNotIn('"editor.formatOnSave": true', text)
                self.assertNotIn("eclipse-java-google-style.xml", text)

        for guide in (contributing, getting_started):
            with self.subTest(guide="contributor formatting guide"):
                self.assertIn("spotless:apply", guide)
                self.assertIn("spotless:check", guide)

        self.assertNotIn("practicesofmastery.com", contributing)
        self.assertNotIn("code formats automatically on save", getting_started)


if __name__ == "__main__":
    unittest.main()
