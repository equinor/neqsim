"""Contracts for laboratory PVT mass-audit navigation and page titles."""

import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
LANDING = ROOT / "docs/pvtsimulation/README.md"
REFERENCE_INDEX = ROOT / "docs/REFERENCE_MANUAL_INDEX.md"
DLE_GUIDE = ROOT / "docs/pvtsimulation/dle_mass_audit.md"
SEPARATOR_GUIDE = ROOT / "docs/pvtsimulation/separator_mass_audit.md"
DLE_SOURCE = ROOT / "devtools/pvt_dle_mass.py"
SEPARATOR_SOURCE = ROOT / "devtools/pvt_separator_mass.py"
DLE_TEST = ROOT / "devtools/tests/pvt/test_pvt_dle_mass.py"
SEPARATOR_TEST = ROOT / "devtools/tests/pvt/test_pvt_separator_mass.py"


def test_pvt_mass_audits_are_indexed_without_duplicate_titles() -> None:
    """Protect the two routes, rendered headings, and executable anchors."""
    landing = LANDING.read_text(encoding="utf-8")
    reference_index = REFERENCE_INDEX.read_text(encoding="utf-8")
    dle_guide = DLE_GUIDE.read_text(encoding="utf-8")
    separator_guide = SEPARATOR_GUIDE.read_text(encoding="utf-8")
    dle_source = DLE_SOURCE.read_text(encoding="utf-8")
    separator_source = SEPARATOR_SOURCE.read_text(encoding="utf-8")
    dle_test = DLE_TEST.read_text(encoding="utf-8")
    separator_test = SEPARATOR_TEST.read_text(encoding="utf-8")

    assert landing.count(
        "[Laboratory differential liberation mass audit](dle_mass_audit)"
    ) == 1
    assert landing.count(
        "[Laboratory separator-train mass audit](separator_mass_audit)"
    ) == 1
    assert reference_index.count(
        "[Differential liberation mass audit]"
        "(pvtsimulation/dle_mass_audit.md)"
    ) == 1
    assert reference_index.count(
        "[Separator-train mass audit]"
        "(pvtsimulation/separator_mass_audit.md)"
    ) == 1

    pages = (
        (
            dle_guide,
            'title: "Differential liberation laboratory mass audit"',
            "audit_dle_mass",
        ),
        (
            separator_guide,
            'title: "Laboratory separator-train mass audit"',
            "audit_separator_mass",
        ),
    )
    for page, title, function_name in pages:
        assert page.startswith("---\n")
        assert title in page
        assert all(
            not line.startswith("# ") for line in page.splitlines()
        )
        assert page.count("~~~") == 0
        assert page.count("```python") == 1
        assert page.count("```") == 2
        assert function_name in page

    assert "def audit_dle_mass(" in dle_source
    assert "def audit_separator_mass(" in separator_source
    assert "def test_documented_example(" in dle_test
    assert "def test_documented_code_runs(" in separator_test


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str,
) -> unittest.TestSuite:
    """Expose the function-style contract to unittest discovery."""
    del loader, tests, pattern
    return unittest.TestSuite(
        [
            unittest.FunctionTestCase(
                test_pvt_mass_audits_are_indexed_without_duplicate_titles
            )
        ]
    )


if __name__ == "__main__":
    unittest.main()
