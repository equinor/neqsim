import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LEARNING_PATH = ROOT / "docs" / "tutorials" / "learning-paths.md"
EXAMPLES_INDEX = ROOT / "docs" / "examples" / "index.md"


class LearningPathsDocumentationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.page = LEARNING_PATH.read_text(encoding="utf-8")
        cls.catalog = EXAMPLES_INDEX.read_text(encoding="utf-8")

    def test_front_matter_title_is_not_duplicated_as_h1(self):
        body = self.page.split("---", 2)[2]
        self.assertNotRegex(body, r"(?m)^# ")

    def test_role_links_match_stable_heading_anchors(self):
        expected = {
            "pvt-engineer-path": "## PVT engineer path",
            "process-engineer-path": "## Process engineer path",
            "developer-path": "## Developer path",
        }
        for anchor, heading in expected.items():
            self.assertIn("](#" + anchor + ")", self.page)
            self.assertIn(heading, self.page)

    def test_internal_links_are_source_safe_and_resolve(self):
        targets = re.findall(r"\]\((\.\./[^)]+)\)", self.page)
        self.assertGreaterEqual(len(targets), 47)
        for target in targets:
            path_text = target.split("#", 1)[0]
            self.assertTrue(path_text.endswith(".md"), target)
            resolved = (LEARNING_PATH.parent / path_text).resolve()
            self.assertTrue(resolved.is_file(), target)

    def test_referenced_notebooks_are_in_examples_catalog_with_rerun_guidance(self):
        expected = (
            "ReadingFluidProperties.ipynb",
            "PVT_Simulation_and_Tuning.ipynb",
            "NetworkSolverTutorial.ipynb",
            "ProductionOptimizer_Tutorial.ipynb",
        )
        for notebook in expected:
            with self.subTest(notebook=notebook):
                catalog_rows = [
                    line for line in self.catalog.splitlines() if notebook in line
                ]
                page_lines = [
                    line for line in self.page.splitlines() if notebook in line
                ]
                self.assertEqual(1, len(catalog_rows))
                self.assertEqual(1, len(page_lines))
                self.assertIn("rerun all cells", page_lines[0])

        self.assertIn(
            "Rerun every notebook against the current `master` branch", self.page
        )
        self.assertNotIn("**Run**: [PVT Simulation", self.page)
        self.assertNotIn("**Run**: [Network Solver", self.page)
        self.assertNotIn("**Run**: [Production Optimizer", self.page)

    def test_model_selection_keeps_specialized_models_bounded(self):
        self.assertIn("consider `SystemPrDanesh`", self.page)
        self.assertIn("it is not a general multiphase-VLE default", self.page)
        self.assertNotIn("| Heavy oil | PR, CPA |", self.page)
        self.assertNotIn("| CO₂ systems | SRK-CPA, GERG-2008 |", self.page)


if __name__ == "__main__":
    unittest.main()
