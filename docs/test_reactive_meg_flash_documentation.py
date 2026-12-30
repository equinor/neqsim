"""Contracts for the reactive MEG flash failure boundary documentation."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GUIDE = ROOT / "docs/thermo/reactive_flash.md"
REFERENCE_INDEX = ROOT / "docs/REFERENCE_MANUAL_INDEX.md"
ELECTROLYTE_GUIDE = ROOT / "docs/thermo/ElectrolyteCPAModel.md"
PITZER_GUIDE = ROOT / "docs/thermo/pitzer_parameter_provenance.md"
SOURCE = ROOT / "neqsim-process/src/main/java/neqsim/thermo/system/ReactiveMegFlash.java"
ACCEPTANCE_SOURCE = ROOT / "neqsim-process/src/main/java/neqsim/thermo/system/ReactiveFlashAcceptance.java"
REGRESSION = ROOT / "neqsim-process/src/test/java/neqsim/thermo/system/ReactiveMegFlashTest.java"


def test_reactive_flash_guide_remains_publishable_and_indexed() -> None:
    """Require searchable front matter, one page title, and the existing index route."""
    guide = GUIDE.read_text(encoding="utf-8")
    reference = REFERENCE_INDEX.read_text(encoding="utf-8")

    assert guide.startswith("---\ntitle:")
    assert "description:" in guide.split("---", 2)[1]
    prose = re.sub(r"```.*?```", "", guide, flags=re.DOTALL)
    assert not re.search(r"^# ", prose, re.MULTILINE)
    assert "[docs/thermo/reactive_flash.md](thermo/reactive_flash.md)" in reference


def test_documented_applicability_matches_the_merged_source() -> None:
    """Anchor the model and component boundary to ReactiveMegFlash.appliesTo."""
    guide = GUIDE.read_text(encoding="utf-8")
    source = SOURCE.read_text(encoding="utf-8")

    for source_token in (
        "instanceof SystemElectrolyteCPAstatoil",
        "system.isChemicalSystem()",
        "system.doMultiPhaseCheck()",
        'feed.hasComponent("MEG")',
        'feed.hasComponent("water")',
        'feed.hasComponent("CO2")',
        'feed.hasComponent("Cl-")',
        "component.isHydrocarbon()",
    ):
        assert source_token in source

    for claim in (
        "the fluid is a `SystemElectrolyteCPAstatoil`",
        "chemical reactions and multiphase checking are enabled",
        "positive hydrocarbon, CO₂, water, MEG, and chloride inventories",
        "`ThermodynamicOperations.TPflash()` and `reactiveTPflash()`",
    ):
        assert claim in guide


def test_documented_acceptance_checks_match_source_and_regressions() -> None:
    """Keep the published closure limits tied to source and focused tests."""
    guide = GUIDE.read_text(encoding="utf-8")
    source = SOURCE.read_text(encoding="utf-8")
    acceptance = ACCEPTANCE_SOURCE.read_text(encoding="utf-8")
    regression = REGRESSION.read_text(encoding="utf-8")

    assert (
        'ReactiveFlashAcceptance.validate(feed, candidate, "Reactive electrolyte-CPA MEG flash")'
        in source
    )
    assert "validate(feed, candidate, label, 0.0, false, true)" in acceptance
    for source_token in (
        "checkPhaseAmounts(candidate, label)",
        'requireBalance(label, "mass (kg)"',
        "new FormulaMatrix(feed)",
        "1.0e-8 * Math.abs(expected) + 1.0e-12 * scale",
        "getNormalizedReactivePhaseChargeResidual() <= 1.0e-8",
        "getMaximumAbsoluteReactionLogResidual() <= 2.0e-6",
        "Math.abs(residual) <= 1.0e-5",
    ):
        assert source_token in acceptance

    for claim in (
        "Total mass, elemental inventories, and non-reacting spectator species close",
        "`2.0e-6`",
        "`1.0e-5`",
        "Ions remain in the aqueous phase",
    ):
        assert claim in guide

    assert "acceptsAndReflashesAConservativeAqueousEndpoint" in regression
    assert "alternateSolversCannotAcceptInvalidState" in regression


def test_failed_candidate_is_not_published_as_an_outlet() -> None:
    """Require the preserved-input and downstream-withholding boundary."""
    guide = GUIDE.read_text(encoding="utf-8")
    source = SOURCE.read_text(encoding="utf-8")
    acceptance = ACCEPTANCE_SOURCE.read_text(encoding="utf-8")
    regression = REGRESSION.read_text(encoding="utf-8")

    clone_position = source.index(
        "SystemElectrolyteCPAstatoil candidate = feed.clone()"
    )
    solve_position = source.index("solver.accept(candidate)")
    validate_position = source.index("validate(feed, candidate)")
    commit_position = source.index("ReactiveFlashAcceptance.commit(feed, candidate)")
    assert clone_position < solve_position < validate_position < commit_position
    assert "feed.phaseArray =" not in source

    commit_body = acceptance.split(
        "static void commit(SystemThermo feed, SystemThermo candidate)", 1
    )[1].split("\n  }", 1)[0]
    for transfer in (
        "feed.phaseArray = candidate.phaseArray",
        "feed.phaseIndex = candidate.phaseIndex",
        "feed.phaseType = candidate.phaseType",
        "feed.beta = candidate.beta",
        "feed.numberOfPhases = candidate.numberOfPhases",
        "feed.maxNumberOfPhases = candidate.maxNumberOfPhases",
        "feed.setTotalNumberOfMolesRaw(candidate.getTotalNumberOfMoles())",
        "feed.isInitialized = candidate.isInitialized",
        "feed.chemicalReactionOperations = candidate.chemicalReactionOperations",
        "feed.chemicalReactionOperations.setSystem(feed)",
    ):
        assert transfer in commit_body
    assert "cpaPreservesFeedOnFailedFlash" in regression
    assert "assertSame(original, fluid.getPhase(0))" in regression
    assert "assertSame(chemistry, fluid.getChemicalReactionOperations())" in regression

    for claim in (
        "original phase objects, chemical-reaction state, total moles",
        "withhold dependent outlet rates,",
        "pH, and scale results",
        "A rejected flash is not a dry-station result",
    ):
        assert claim in guide


def test_pitzer_boundary_and_local_routes_are_explicit() -> None:
    """Separate missing Pitzer interactions from the electrolyte-CPA endpoint gate."""
    guide = GUIDE.read_text(encoding="utf-8")
    electrolyte = ELECTROLYTE_GUIDE.read_text(encoding="utf-8")
    pitzer = PITZER_GUIDE.read_text(encoding="utf-8")
    regression = REGRESSION.read_text(encoding="utf-8")

    assert "`SystemPitzer` has a separate boundary" in guide
    assert "complete neutral-solute interaction audit" in guide
    assert "[Electrolyte CPA Model](ElectrolyteCPAModel)" in guide
    assert "[Pitzer Parameter Provenance](pitzer_parameter_provenance)" in guide
    assert ELECTROLYTE_GUIDE.is_file()
    assert PITZER_GUIDE.is_file()
    assert "Reactive gas, oil and chloride brine with MEG" in electrolyte
    assert "Reactive chloride brine with MEG" in pitzer
    assert "No coefficients from either fit are installed" in pitzer
    assert "pitzerDistinguishesCarrierSaltsFromReactiveMeg" in regression
    assert 'error.contains("missingZeta")' in regression

    section = guide.split("## Mixed-solvent electrolyte-CPA acceptance boundary", 1)[
        1
    ].split("## Quick Start", 1)[0]
    assert "```" not in section


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str,
) -> unittest.TestSuite:
    """Expose function-style checks to unittest discovery."""
    del loader, tests, pattern
    suite = unittest.TestSuite()
    for function in (
        test_reactive_flash_guide_remains_publishable_and_indexed,
        test_documented_applicability_matches_the_merged_source,
        test_documented_acceptance_checks_match_source_and_regressions,
        test_failed_candidate_is_not_published_as_an_outlet,
        test_pitzer_boundary_and_local_routes_are_explicit,
    ):
        suite.addTest(unittest.FunctionTestCase(function))
    return suite


if __name__ == "__main__":
    unittest.main()
