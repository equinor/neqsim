"""Contracts for the solved-process mineral-scale troubleshooting guide."""

import json
from pathlib import Path
import re
import unittest
from urllib.parse import unquote


DOCS_DIR = Path(__file__).resolve().parent
ROOT = DOCS_DIR.parent
GUIDE = DOCS_DIR / "pvtsimulation/process_scale_troubleshooting.md"
PVT_INDEX = DOCS_DIR / "pvtsimulation/README.md"
REFERENCE_INDEX = DOCS_DIR / "REFERENCE_MANUAL_INDEX.md"
SKILL = ROOT / ".github/skills/neqsim-process-scale/SKILL.md"
HELPER = ROOT / ".github/skills/neqsim-process-scale/scripts/screen_station.py"
AGENT = ROOT / ".github/agents/process-scale.agent.md"
HELPER_TEST = ROOT / "devtools/test_process_scale_skill.py"


def test_guide_front_matter_structure_and_boundaries() -> None:
    """Require routed, searchable guidance with explicit engineering limits."""
    text = GUIDE.read_text(encoding="utf-8")
    assert text.startswith("---\ntitle: Troubleshoot mineral scale through a solved process\n")
    assert "description: Locate and qualify mineral-scale risk" in text
    assert "\n# " not in text
    for heading in (
        "## Define the case and wet routes",
        "## Qualify each station before calculating scale",
        "## Screen once per valid station",
        "## Locate onset and test causes",
        "## Quantify only credible hotspots",
        "## Result record",
        "## Current limitations",
        "## Related documentation",
    ):
        assert heading in text

    for statement in (
        "A positive saturation result is not by itself proof of precipitation",
        "never replace unavailable evidence with zero",
        "A batch amount cannot become kg/h without measured throughput",
        "Wall deposition, adhesion, fouling rate, and time to plug require",
        "substitutes water for aqueous MEG",
        "not a public Java API or a packaged Python entry point",
        "No saturation calculation certifies inhibitor performance",
    ):
        assert statement in text

    assert not re.search(r"\`\`\`(?:python|java)\b", text)


def test_result_example_is_machine_readable_and_complete() -> None:
    """Parse the documented result receipt and lock its evidence fields."""
    text = GUIDE.read_text(encoding="utf-8")
    match = re.search(
        r"<!-- process-scale-result-example -->\s*\`\`\`json\s*(.*?)\s*\`\`\`",
        text,
        re.DOTALL,
    )
    assert match is not None
    records = json.loads(match.group(1))
    assert isinstance(records, list) and len(records) == 1
    record = records[0]
    required = {
        "case",
        "route",
        "station",
        "mineral",
        "temperature_C",
        "pressure_bara",
        "aqueous_water_kg_h",
        "SR",
        "SI",
        "status",
        "equilibrium_solid_kg_h",
        "reason",
        "evidence",
    }
    assert set(record) == required
    assert record["SR"] > 1.0
    assert record["SI"] > 0.0
    assert record["status"] == "supersaturated"
    assert record["equilibrium_solid_kg_h"] is None
    assert record["reason"] is None


def test_local_links_and_navigation_resolve() -> None:
    """Keep the guide discoverable and every local Markdown target explicit."""
    text = GUIDE.read_text(encoding="utf-8")
    links = re.findall(r"\[[^\]]+\]\((?!https?://|#)([^)]+)\)", text)
    assert len(links) == 4
    for link in links:
        destination = unquote(link.split("#", 1)[0])
        target = (GUIDE.parent / destination).resolve()
        assert target.suffix == ".md", link
        assert target.is_file(), link

    pvt_index = PVT_INDEX.read_text(encoding="utf-8")
    reference_index = REFERENCE_INDEX.read_text(encoding="utf-8")
    assert (
        "[Process-scale troubleshooting](process_scale_troubleshooting.md)"
        in pvt_index
    )
    assert (
        "[docs/pvtsimulation/process_scale_troubleshooting.md]"
        "(pvtsimulation/process_scale_troubleshooting.md)"
        in reference_index
    )


def test_guide_matches_merged_agent_skill_and_helper_contracts() -> None:
    """Anchor the public workflow to the merged #5454 source surface."""
    guide = GUIDE.read_text(encoding="utf-8")
    skill = SKILL.read_text(encoding="utf-8")
    helper = HELPER.read_text(encoding="utf-8")
    agent = AGENT.read_text(encoding="utf-8")
    helper_test = HELPER_TEST.read_text(encoding="utf-8")

    assert (
        "def screen_station(tag, fluid, minerals, operations, *, qualification_gaps):"
        in helper
    )
    assert (
        "screen_station(tag, stream.getFluid(), mineral_ids, "
        "ThermodynamicOperations, qualification_gaps=gaps)"
        in skill
    )
    assert "- neqsim-process-scale" in agent
    assert "test_table_is_shared_by_minerals_and_live_state_is_preserved" in helper_test
    assert "test_qualification_dry_and_meg_skip_the_solver" in helper_test

    for token in (
        "screen_station(tag, fluid, minerals, ThermodynamicOperations, "
        "qualification_gaps=gaps)",
        "ProcessSystem.buildGraph()",
        "ProcessModel",
        "at_or_below_saturation",
        "supersaturated",
        "no_aqueous_phase",
        "unqualified",
        "precipitateScale",
        "precipitateScales",
    ):
        assert token in guide


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str,
) -> unittest.TestSuite:
    """Expose function-style checks to unittest discovery."""
    del loader, tests, pattern
    suite = unittest.TestSuite()
    for function in (
        test_guide_front_matter_structure_and_boundaries,
        test_result_example_is_machine_readable_and_complete,
        test_local_links_and_navigation_resolve,
        test_guide_matches_merged_agent_skill_and_helper_contracts,
    ):
        suite.addTest(unittest.FunctionTestCase(function))
    return suite


if __name__ == "__main__":
    unittest.main()
