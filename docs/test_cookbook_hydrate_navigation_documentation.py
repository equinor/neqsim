"""Contract for hydrate-boundary navigation from the cookbook."""

import unittest
from pathlib import Path

DOCS = Path(__file__).resolve().parent
REPOSITORY = DOCS.parent

COOKBOOK = DOCS / "cookbook/index.md"
HYDRATE_GUIDE = DOCS / "benchmarks/automatic_hydrate_boundary.md"
OPERATIONS_SOURCE = (
    REPOSITORY
    / "neqsim-process/src/main/java/neqsim/thermodynamicoperations/ThermodynamicOperations.java"
)
DIAGNOSTICS_SOURCE = (
    REPOSITORY
    / "neqsim-process/src/main/java/neqsim/thermodynamicoperations/flashops/saturationops/"
    "HydrateEquilibriumDiagnostics.java"
)
REGRESSION = (
    REPOSITORY
    / "neqsim-process/src/test/java/neqsim/thermodynamicoperations/flashops/saturationops/"
    "HydrateAutomaticWaterReferenceTest.java"
)


class CookbookHydrateNavigationDocumentationTest(unittest.TestCase):
    """Keep the cookbook connected to the qualified hydrate-boundary example."""

    def test_cookbook_routes_to_the_anchored_hydrate_example(self):
        cookbook = COOKBOOK.read_text(encoding="utf-8")
        guide = HYDRATE_GUIDE.read_text(encoding="utf-8")

        self.assertIn(
            "[automatic hydrate-boundary example]"
            "(../benchmarks/automatic_hydrate_boundary.md"
            "#calculate-and-read-the-result)",
            cookbook,
        )
        self.assertIn("## Calculate and read the result", guide)

    def test_linked_example_exposes_result_and_diagnostics(self):
        guide = HYDRATE_GUIDE.read_text(encoding="utf-8")

        markers = (
            "public class HydrateBoundaryExample",
            "hydrateFormationTemperatureWithDiagnostics()",
            "hydrateFormationPressureWithDiagnostics()",
            "getWaterReference()",
            "getHydrateStructure()",
            "isConverged()",
            "getHydrateResidual()",
            "244.41 K",
            "9.71 bara",
        )
        for marker in markers:
            with self.subTest(marker=marker):
                self.assertIn(marker, guide)

    def test_example_apis_and_regression_owner_exist(self):
        for path in (
            OPERATIONS_SOURCE,
            DIAGNOSTICS_SOURCE,
            REGRESSION,
        ):
            with self.subTest(path=path):
                self.assertTrue(path.is_file())

        operations = OPERATIONS_SOURCE.read_text(encoding="utf-8")
        diagnostics = DIAGNOSTICS_SOURCE.read_text(encoding="utf-8")
        regression = REGRESSION.read_text(encoding="utf-8")

        self.assertIn(
            "hydrateFormationTemperatureWithDiagnostics()",
            operations,
        )
        self.assertIn(
            "hydrateFormationPressureWithDiagnostics()",
            operations,
        )
        for getter in (
            "getWaterReference()",
            "getHydrateStructure()",
            "isConverged()",
            "getHydrateResidual()",
        ):
            with self.subTest(getter=getter):
                self.assertIn(getter, diagnostics)

        self.assertIn(
            "class HydrateAutomaticWaterReferenceTest",
            regression,
        )
        self.assertIn(
            "hydrateFormationTemperatureWithDiagnostics()",
            regression,
        )


if __name__ == "__main__":
    unittest.main()
