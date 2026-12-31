"""Contracts for recent multiphase-flash cleanup documentation."""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FLASH_GUIDE = ROOT / "docs/thermo/flash_calculations_guide.md"
ALGORITHM_GUIDE = ROOT / "docs/thermodynamicoperations/TPflash_algorithm.md"
WAX_GUIDE = ROOT / "docs/thermo/characterization/wax_characterization.md"
MULTIFLASH = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/thermodynamicoperations/flashops/TPmultiflash.java"
)
WAX_FLASH = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/thermodynamicoperations/flashops/TPmultiflashWAX.java"
)
REGRESSION = (
    ROOT
    / "neqsim-process/src/test/java/neqsim/thermodynamicoperations/flashops/"
    / "TPmultiflashTrivialSplitTest.java"
)


class RecentMultiphaseFlashDocumentationContractTest(unittest.TestCase):
    """Keep the cleanup guidance tied to its executable regression anchors."""

    @classmethod
    def setUpClass(cls):
        cls.flash_guide = FLASH_GUIDE.read_text(encoding="utf-8")
        cls.algorithm_guide = ALGORITHM_GUIDE.read_text(encoding="utf-8")
        cls.wax_guide = WAX_GUIDE.read_text(encoding="utf-8")
        cls.multiflash = MULTIFLASH.read_text(encoding="utf-8")
        cls.wax_flash = WAX_FLASH.read_text(encoding="utf-8")
        cls.regression = REGRESSION.read_text(encoding="utf-8")
        cls.flash_text = " ".join(cls.flash_guide.split())
        cls.algorithm_text = " ".join(cls.algorithm_guide.split())
        cls.wax_text = " ".join(cls.wax_guide.split())
        cls.multiflash_text = " ".join(cls.multiflash.split())
        cls.wax_flash_text = " ".join(cls.wax_flash.split())

    def test_public_and_direct_flash_boundaries_are_explicit(self):
        for token in (
            "ThermodynamicOperations.TPflash()",
            "setMultiPhaseCheck(true)",
            "new TPmultiflash(system).run()",
            "expects initialized active phases",
            "Stability analysis alone does not finalize that phase map",
        ):
            self.assertIn(token, self.flash_text)

        for token in (
            "For general TP equilibrium use",
            "ThermodynamicOperations#TPflash()",
            "accepts initialized phases",
            "refines the supplied",
            "Stability analysis alone",
            "does not finalize the phase map",
        ):
            self.assertIn(token, self.multiflash_text)

    def test_neutral_duplicate_collapse_guards_match_source_and_regression(self):
        for token in (
            "two OIL, GAS, or AQUEOUS slots of the same type",
            "relative `1e-12`",
            "Chemical, ionic, solid-check, and wax-check systems are excluded",
            "beta = 1.0",
            "A genuine GAS/OIL split",
        ):
            self.assertIn(token, self.flash_text)

        for token in (
            "Fresh-feed duplicate cleanup",
            "match the other slot exactly",
            "match its overall feed fraction within `1e-12 * x`",
            "Because a physical GAS/OIL split has different phase types",
        ):
            self.assertIn(token, self.algorithm_text)

        for token in (
            "collapseDuplicateFeedPhases()",
            "system.getNumberOfPhases() == 2",
            "x != second.getComponent(i).getx()",
            "system.setBeta(0, 1.0)",
            "system.init(1, 0)",
        ):
            self.assertIn(token, self.multiflash_text)

        for token in (
            "freshSrkReturnsSingleOil",
            "enhancedSrkReturnsSingleOil",
            "retainsRealGasOilSplit",
        ):
            self.assertIn(token, self.regression)

    def test_wax_screening_and_inventory_restoration_match_source(self):
        for token in (
            "screened before their cloned trial systems are materialized",
            "lightest and heaviest hydrocarbons",
            "beta = 1.0",
            "overall feed fraction `z`",
            "precipitation at 280 K",
            "dissolution at 350 K",
            "full oil-inventory recovery",
        ):
            self.assertIn(token, self.wax_text)

        for token in (
            "Only materialize trials that pass screening",
            "getIonicCharge() != 0",
            "j != hydrocarbonTestCompNumb && j != lightTestCompNumb",
            "system.setBeta(0, 1.0)",
            "setx(system.getPhase(0).getComponent(component).getz())",
        ):
            self.assertIn(token, self.wax_flash_text)

        for token in (
            "waxCleanupRestoresTheFullOilInventory",
            "screenedWaxTrialsPreservePrecipitationAndDissolution",
        ):
            self.assertIn(token, self.regression)


if __name__ == "__main__":
    unittest.main()
