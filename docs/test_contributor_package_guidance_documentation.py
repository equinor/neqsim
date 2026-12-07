"""Regression contracts for contributor-facing Java package guidance."""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CONTRIBUTING = ROOT / "CONTRIBUTING.md"
REPOSITORY_README = ROOT / "README.md"
DEVELOPER_SETUP = ROOT / "docs/development/DEVELOPER_SETUP.md"
QUICK_REFERENCE = ROOT / "docs/development/contributing-structure.md"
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
                self.assertTrue(target_text.startswith("---\\n"))
                self.assertIn("description:", target_text.split("---", 2)[1])

        self.assertNotIn("](docs/DEVELOPER_SETUP.md)", text)
        self.assertNotIn("](docs/contributing-structure.md)", text)


if __name__ == "__main__":
    unittest.main()
