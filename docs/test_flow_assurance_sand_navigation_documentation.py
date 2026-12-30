"""Contract for sand-erosion navigation from the flow-assurance overview."""

import unittest
from pathlib import Path

DOCS = Path(__file__).resolve().parent
REPOSITORY = DOCS.parent

OVERVIEW = DOCS / "pvtsimulation/flow_assurance_overview.md"
SIMPLIFIED_GUIDE = DOCS / "pvtsimulation/flowassurance/erosion_prediction.md"
DNV_GUIDE = DOCS / "process/sand_management.md"
SIMPLIFIED_SOURCE = (
    REPOSITORY
    / "neqsim-process/src/main/java/neqsim/pvtsimulation/flowassurance/"
    "ErosionPredictionCalculator.java"
)
DNV_SOURCE = (
    REPOSITORY
    / "neqsim-process/src/main/java/neqsim/process/sandmanagement/DnvO501ErosionModel.java"
)


class FlowAssuranceSandNavigationDocumentationTest(unittest.TestCase):
    """Keep the integrated overview connected to both erosion workflows."""

    def test_overview_routes_to_both_erosion_workflows(self):
        overview = OVERVIEW.read_text(encoding="utf-8")

        self.assertIn(
            "[Simplified erosion-prediction screening]"
            "(flowassurance/erosion_prediction.md)",
            overview,
        )
        self.assertIn(
            "[DNV-RP-O501 sand management](../process/sand_management.md)",
            overview,
        )

    def test_overview_preserves_the_model_and_evidence_boundary(self):
        overview = OVERVIEW.read_text(encoding="utf-8")

        markers = (
            "| Sand erosion management |",
            "API RP 14E velocity screening",
            "simplified sand-erosion estimate",
            "DNV-RP-O501 component models",
            "Measured sand load and particle distribution",
            "transport and detection evidence",
            "project qualification",
        )
        for marker in markers:
            with self.subTest(marker=marker):
                self.assertIn(marker, overview)

    def test_linked_guides_and_implementations_exist(self):
        for path in (
            SIMPLIFIED_GUIDE,
            DNV_GUIDE,
            SIMPLIFIED_SOURCE,
            DNV_SOURCE,
        ):
            with self.subTest(path=path):
                self.assertTrue(path.is_file())

        self.assertIn(
            "class ErosionPredictionCalculator",
            SIMPLIFIED_SOURCE.read_text(encoding="utf-8"),
        )
        self.assertIn(
            "class DnvO501ErosionModel",
            DNV_SOURCE.read_text(encoding="utf-8"),
        )


if __name__ == "__main__":
    unittest.main()
