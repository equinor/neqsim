"""Contracts for the completion-to-facility sand documentation handoff."""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FIELD_INDEX = ROOT / "docs/fielddevelopment/README.md"
SURF_GUIDE = ROOT / "docs/fielddevelopment/SURF_NETWORK_INTEGRATION.md"
REFERENCE_INDEX = ROOT / "docs/REFERENCE_MANUAL_INDEX.md"
SAND_GUIDE = ROOT / "docs/process/pipeline-sand-transport.md"
SCREEN_SOURCE = (
    ROOT / "neqsim-process/src/main/java/neqsim/process/equipment/reservoir/SandScreenRetention.java"
)
STUDY_SOURCE = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/process/equipment/pipeline/twophasepipe/SandTransportStudy.java"
)
REGRESSION = (
    ROOT / "neqsim-process/src/test/java/neqsim/process/equipment/pipeline/SandTransportStudyTest.java"
)


def test_field_development_landing_routes_the_canonical_sand_guide() -> None:
    """Require a direct completion-to-facility route and its evidence class."""
    landing = FIELD_INDEX.read_text(encoding="utf-8")

    assert (
        "[Sand from well screens to plant piping]"
        "(../process/pipeline-sand-transport)" in landing
    )
    assert "measured screen retention into size-binned downstream mass rates" in landing
    assert "separate sensitivity and ledger workflow" in landing
    assert "not a screen-design or resolved-pigging qualification" in landing


def test_surf_audit_classifies_the_merged_api_ownership() -> None:
    """Keep the completion, pipe-study, and receiver responsibilities explicit."""
    surf = SURF_GUIDE.read_text(encoding="utf-8")

    for claim in (
        "\x60SandScreenRetention\x60, \x60SandTransportStudy\x60",
        "one study per grain class and pipe",
        "Sand is not added to the thermodynamic fluid",
        "externally confirmed completed traversal",
        "\x60getPigReceiverMassKg()\x60",
    ):
        assert claim in surf


def test_reference_manual_indexes_the_maintained_guide() -> None:
    """Keep the guide discoverable from the pipeline reference table."""
    index = REFERENCE_INDEX.read_text(encoding="utf-8")
    guide = SAND_GUIDE.read_text(encoding="utf-8")

    assert (
        "[docs/process/pipeline-sand-transport.md]"
        "(process/pipeline-sand-transport.md)" in index
    )
    assert guide.startswith("---\ntitle: Sand from well screens to plant piping")
    assert "## Plant piping and completions" in guide
    assert "## Pig receiver sand" in guide


def test_sand_guide_uses_front_matter_title_once() -> None:
    """Let Jekyll render the title without a duplicate Markdown H1."""
    guide = SAND_GUIDE.read_text(encoding="utf-8")
    assert guide.startswith("---\n")
    front_matter, body = guide[4:].split("---\n", 1)

    assert "title: Sand from well screens to plant piping" in front_matter
    assert (
        "description: Route a size-resolved sand feed through connected two-fluid "
        "pipe segments and compare deposition and pickup scenarios." in front_matter
    )
    assert not any(line.startswith("# ") for line in body.splitlines())
    for heading in (
        "## Plant piping and completions",
        "## Pig receiver sand",
        "## Transport calculation",
        "## Executed examples and evidence",
    ):
        assert body.count(heading) == 1


def test_navigation_claims_match_sources_and_regression() -> None:
    """Anchor passing rates, study ownership, and the receiver ledger to code."""
    screen = SCREEN_SOURCE.read_text(encoding="utf-8")
    study = STUDY_SOURCE.read_text(encoding="utf-8")
    regression = REGRESSION.read_text(encoding="utf-8")

    assert "public static double[] passingRates(" in screen
    assert "One instance represents one grain class." in study
    assert "No solid is added to the" in study
    assert "thermodynamic fluid." in study
    assert "public double recordCompletedPigPass(double recoveredFraction)" in study
    assert "public double getPigReceiverMassKg()" in study
    assert "SandScreenRetention.passingRates(" in regression
    assert "second.getPigReceiverMassKg()" in regression


def test_handoff_keeps_the_qualification_boundary() -> None:
    """Reject promotion of the ledger to screen, pig, erosion, or limit evidence."""
    landing = FIELD_INDEX.read_text(encoding="utf-8")
    surf = SURF_GUIDE.read_text(encoding="utf-8")
    section = landing.split("Completion-to-facility sand screening", 1)[1].split(
        "## Overview Documents", 1
    )[0]

    for boundary in (
        "screen plugging or failure",
        "resolved pig mechanics",
        "erosion qualification",
        "operating limit",
    ):
        assert boundary in surf
    assert "\x60\x60\x60" not in section
    assert (
        "\x60\x60\x60"
        not in surf.split(
            "| \x60SandScreenRetention\x60, \x60SandTransportStudy\x60", 1
        )[1].split("| \x60TransientGasNetwork\x60", 1)[0]
    )


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str,
) -> unittest.TestSuite:
    """Expose function-style checks to unittest discovery."""
    del loader, tests, pattern
    suite = unittest.TestSuite()
    for function in (
        test_field_development_landing_routes_the_canonical_sand_guide,
        test_surf_audit_classifies_the_merged_api_ownership,
        test_reference_manual_indexes_the_maintained_guide,
        test_sand_guide_uses_front_matter_title_once,
        test_navigation_claims_match_sources_and_regression,
        test_handoff_keeps_the_qualification_boundary,
    ):
        suite.addTest(unittest.FunctionTestCase(function))
    return suite


if __name__ == "__main__":
    unittest.main()
