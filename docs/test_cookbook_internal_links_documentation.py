"""Contracts for relative links in the pipeline and thermodynamics cookbooks."""

from pathlib import Path
import re
from typing import Iterator
import unittest


ROOT = Path(__file__).resolve().parents[1]
PAGES = (
    ROOT / "docs" / "cookbook" / "pipeline-recipes.md",
    ROOT / "docs" / "cookbook" / "thermodynamics-recipes.md",
)
LINK_PATTERN = re.compile(r"\]\(([^)]+)\)")


def local_links(page: Path) -> Iterator[tuple[str, Path]]:
    """Yield each local link and its repository path, without a fragment."""
    for match in LINK_PATTERN.finditer(page.read_text(encoding="utf-8")):
        link = match.group(1).strip()
        if link.startswith(("http://", "https://", "mailto:", "#")):
            continue
        destination = link.split("#", 1)[0]
        yield link, (page.parent / destination).resolve()


def test_all_relative_targets_are_explicit_and_exist() -> None:
    """Require explicit file extensions and existing targets for local links."""
    for page in PAGES:
        assert page.is_file()
        for link, target in local_links(page):
            assert target.suffix, f"{page}: extensionless local link {link}"
            assert target.is_file(), f"{page}: missing local target {link}"


def test_pipeline_anchor_fragments_are_preserved() -> None:
    """Retain the two-fluid limitation and force-balance section links."""
    text = PAGES[0].read_text(encoding="utf-8")
    for link in (
        "../wiki/two_fluid_model.md#known-limitations",
        "../process/TWOFLUIDPIPE_MODEL.md#opt-in-shared-slug-force-balance",
        "../process/TWOFLUIDPIPE_MODEL.md#conservative-terrain-accumulation-observation",
    ):
        assert f"]({link})" in text


def test_canonical_markdown_destinations_are_used() -> None:
    """Prevent the repaired cookbook URLs from losing their .md suffix."""
    combined = "\n".join(page.read_text(encoding="utf-8") for page in PAGES)
    expected = (
        "../wiki/multiphase_transient_model.md",
        "../wiki/two_fluid_model.md",
        "../examples/TwoFluidPipe_Tutorial.md",
        "../process/equipment/pipelines.md",
        "../wiki/beggs_and_brill_correlation.md",
        "../examples/LoopedPipelineNetworkExample.md",
        "../simulation/dynamic_simulation_guide.md",
        "../process/TWOFLUIDPIPE_MODEL.md",
        "../thermo/reading_fluid_properties.md",
        "../thermo/thermodynamic_models.md",
        "../pvtsimulation/phase_envelope_guide.md",
    )
    for destination in expected:
        assert destination in combined


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str,
) -> unittest.TestSuite:
    """Expose function-style checks to unittest discovery."""
    del loader, tests, pattern
    suite = unittest.TestSuite()
    for function in (
        test_all_relative_targets_are_explicit_and_exist,
        test_pipeline_anchor_fragments_are_preserved,
        test_canonical_markdown_destinations_are_used,
    ):
        suite.addTest(unittest.FunctionTestCase(function))
    return suite


if __name__ == "__main__":
    unittest.main()
