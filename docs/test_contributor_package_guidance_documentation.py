"""Regression contracts for contributor-facing Java package guidance."""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CONTRIBUTING = ROOT / "CONTRIBUTING.md"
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


if __name__ == "__main__":
    unittest.main()
