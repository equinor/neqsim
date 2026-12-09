"""Contracts for accessible PFD line-style documentation."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PROCESS_REPORT = ROOT / "docs/development/PROCESS_STUDY_REPORT.md"
PROCESS_OVERVIEW = ROOT / "docs/development/PROCESS_OVERVIEW.md"
REFERENCE_INDEX = ROOT / "docs/REFERENCE_MANUAL_INDEX.md"
SOURCE = ROOT / "devtools/pfd_diagram.py"
REGRESSION = ROOT / "devtools/tests/diagrams/test_pfd_diagram_language.py"


def test_canonical_guides_remain_publishable_and_indexed() -> None:
    """Keep both canonical process-diagram routes searchable."""
    report = PROCESS_REPORT.read_text(encoding="utf-8")
    overview = PROCESS_OVERVIEW.read_text(encoding="utf-8")
    index = REFERENCE_INDEX.read_text(encoding="utf-8")

    for guide in (report, overview):
        assert guide.startswith("---\ntitle:")
        assert "description:" in guide.split("---", 2)[1]

    assert "docs/development/PROCESS_STUDY_REPORT.md" in index
    assert "docs/development/PROCESS_OVERVIEW.md" in index


def test_process_report_exposes_the_renderer_contract() -> None:
    """Tie the user-facing line-style behavior to the merged renderer."""
    report = PROCESS_REPORT.read_text(encoding="utf-8")
    source = SOURCE.read_text(encoding="utf-8")

    for token in (
        "dash=None",
        '"dash": dash',
        'linestyle=e["dash"] or "-"',
        'ls=self.fluid_dash(f) or "-"',
    ):
        assert token in source

    for claim in (
        "## Accessible PFD line styles",
        "every routed leg and the final arrow segment",
        "the legend sample repeats that pattern",
        "the legend deliberately remains solid",
    ):
        assert claim in report


def test_process_overview_distinguishes_overview_and_detail_renderers() -> None:
    """Prevent the one-sheet monochrome rule from overclaiming detail-sheet behavior."""
    overview = PROCESS_OVERVIEW.read_text(encoding="utf-8")

    for claim in (
        "The one-sheet overview and the detail-sheet PFDs use separate renderers",
        "`PfdDiagram`",
        "including the arrow segment",
        "the legend stays solid",
    ):
        assert claim in overview


def test_mixed_style_fallback_matches_the_merged_regression() -> None:
    """Anchor uniform, solid, and mixed per-fluid legend behavior."""
    source = SOURCE.read_text(encoding="utf-8")
    regression = REGRESSION.read_text(encoding="utf-8")

    assert "def fluid_dash(self, fluid):" in source
    assert (
        'styles = set(e["dash"] or None for e in self.edges if e["fluid"] == fluid)'
        in source
    )
    assert "return styles.pop() if len(styles) == 1 else None" in source
    assert "test_legend_line_style_follows_the_streams" in regression
    assert 'assert d.fluid_dash("glycol") == "--"' in regression
    assert 'assert d.fluid_dash("gas") is None' in regression
    assert 'assert d.fluid_dash("water") is None' in regression


def test_accessibility_sections_keep_the_evidence_boundary() -> None:
    """Require review gates and prohibit an unexecuted fenced example."""
    report = PROCESS_REPORT.read_text(encoding="utf-8")
    overview = PROCESS_OVERVIEW.read_text(encoding="utf-8")
    report_section = report.split("## Accessible PFD line styles", 1)[1].split(
        "## 8.", 1
    )[0]
    overview_section = overview.split(
        "The one-sheet overview and the detail-sheet PFDs", 1
    )[1].split("## Validation record", 1)[0]

    assert "`neqsim pfd-check`" in report_section
    assert "visual sign-off" in report_section
    assert "does not change process topology" in report_section
    assert "```" not in report_section
    assert "```" not in overview_section
    assert not re.search(
        r"\b(pass|validated) result\b", overview_section, re.IGNORECASE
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
        test_canonical_guides_remain_publishable_and_indexed,
        test_process_report_exposes_the_renderer_contract,
        test_process_overview_distinguishes_overview_and_detail_renderers,
        test_mixed_style_fallback_matches_the_merged_regression,
        test_accessibility_sections_keep_the_evidence_boundary,
    ):
        suite.addTest(unittest.FunctionTestCase(function))
    return suite


if __name__ == "__main__":
    unittest.main()
