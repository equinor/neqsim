"""Contracts for WellSystem productivity units and full VLP closure documentation."""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WELLS_GUIDE = ROOT / "docs/process/equipment/wells.md"
SIMULATION_GUIDE = ROOT / "docs/simulation/well_simulation_guide.md"
WELL_SYSTEM = (
    ROOT / "neqsim-process/src/main/java/neqsim/process/equipment/reservoir/WellSystem.java"
)
TUBING = (
    ROOT / "neqsim-process/src/main/java/neqsim/process/equipment/reservoir/TubingPerformance.java"
)
REGRESSION = (
    ROOT / "neqsim-process/src/test/java/neqsim/process/equipment/reservoir/WellSystemTest.java"
)


class RecentWellSystemDocumentationContractTest(unittest.TestCase):
    """Tie well guidance to source switches and executable closure regressions."""

    @classmethod
    def setUpClass(cls):
        cls.wells = WELLS_GUIDE.read_text(encoding="utf-8")
        cls.simulation = SIMULATION_GUIDE.read_text(encoding="utf-8")
        cls.well_system = WELL_SYSTEM.read_text(encoding="utf-8")
        cls.tubing = TUBING.read_text(encoding="utf-8")
        cls.regression = REGRESSION.read_text(encoding="utf-8")
        cls.wells_text = " ".join(cls.wells.split())
        cls.simulation_text = " ".join(cls.simulation.split())
        cls.source_text = " ".join(cls.well_system.split())
        cls.tubing_text = " ".join(cls.tubing.split())
        cls.regression_text = " ".join(cls.regression.split())

    def test_productivity_unit_laws_match_source(self):
        for guide in (self.wells_text, self.simulation_text):
            for token in (
                "`Sm3/day/bar2` or `Sm3/day/bar²`",
                "`bbl/day/psi2`",
                "`Sm3/day/bar`",
                "`kg/hr/bar`",
                "Quadratic standard-volume law",
                "Linear standard-volume law",
                "Linear mass law",
                "`IllegalArgumentException`",
            ):
                self.assertIn(token, guide)

        for token in (
            'case "bbl/day/psi2":',
            'case "sm3/day/bar2":',
            'case "sm3/day/bar²":',
            'case "sm3/day/bar":',
            'case "kg/hr/bar":',
            'throw new IllegalArgumentException(',
            'linearProductivityIndex = massProductivityIndex',
        ):
            self.assertIn(token, self.source_text)

    def test_wellflow_scale_and_public_method_names_are_current(self):
        self.assertIn("For a quadratic gas production index", self.simulation_text)
        self.assertIn("// MSm³/day/bar²", self.simulation_text)
        self.assertNotIn(
            "For single-phase or undersaturated liquid flow",
            self.simulation_text,
        )
        for token in (
            "`setProductionIndex(pi, unit)`",
            "`setIPRModel(model)`",
            "`setVLPSolverMode(mode)`",
            "`getBottomHolePressure(unit)`",
        ):
            self.assertIn(token, self.simulation_text)
        for stale in (
            "`setProductivityIndex(pi)`",
            "`setIprModel(model)`",
            "`setVlpCorrelation(corr)`",
            "`getOperatingBHP(unit)`",
        ):
            self.assertNotIn(stale, self.simulation_text)

    def test_full_correlation_closure_matches_source(self):
        for guide in (self.wells_text, self.simulation_text):
            for token in (
                "`HAGEDORN_BROWN`",
                "`BEGGS_BRILL`",
                "`TubingPerformance`",
                "`isOperatingPointConverged()`",
                "`getOperatingPointResidual",
                "degrees from horizontal",
                "wellhead pressure",
            ):
                self.assertIn(token, guide)

        for token in (
            "tubingPressure(Math.max(rate, 1e-6), bhp)",
            "- targetWellheadPressure",
            "Math.abs(error) < pressureTolerance()",
        ):
            self.assertIn(token, self.source_text)
        self.assertIn("setInclination(85.0)", self.tubing_text)
        self.assertIn("85 degrees from horizontal", self.tubing_text)

    def test_executable_regressions_cover_mass_and_tubing_closure(self):
        for token in (
            "massProductivityUsesLinearDrawdown",
            "richGasTubingClosesWellheadPressure",
            "fullTubingClosesWellheadPressure",
            'setProductionIndex(20.0, "kg/hr/bar")',
            'setProductionIndex(500.0, "Sm3/day/bar")',
            "WellSystem.VLPSolverMode.HAGEDORN_BROWN",
            "WellSystem.VLPSolverMode.BEGGS_BRILL",
            "assertTrue(bhp > horizontal + 25.0",
            'assertEquals(120.0, tubing.getWellheadPressure("bara"), 0.1)',
        ):
            self.assertIn(token, self.regression_text)


if __name__ == "__main__":
    unittest.main()
