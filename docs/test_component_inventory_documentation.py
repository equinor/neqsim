"""Source-backed contracts for component inventory documentation."""

import csv
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent
COMPONENT_DATA = ROOT / "neqsim-process/src/main/resources/data/COMP.csv"
UMR_GROUP_DATA = ROOT / "neqsim-process/src/main/resources/data/UNIFACcompUMRPRU.csv"
COMPONENT_LIST = ROOT / "docs/thermo/component_list.md"
DATABASE_GUIDE = ROOT / "docs/thermo/component_database_guide.md"
REFERENCE_INDEX = ROOT / "docs/REFERENCE_MANUAL_INDEX.md"


def _names(path: Path) -> list[str]:
    """Return every nonempty source name while preserving source rows."""
    with path.open(encoding="utf-8", newline="") as source:
        return [
            row["NAME" if path == COMPONENT_DATA else "Name"]
            for row in csv.DictReader(source)
        ]


def test_standard_component_count_matches_all_user_facing_docs() -> None:
    """Derive the standard count from COMP.csv and require one documented value."""
    names = _names(COMPONENT_DATA)
    component_list = COMPONENT_LIST.read_text(encoding="utf-8")
    database_guide = DATABASE_GUIDE.read_text(encoding="utf-8")
    reference_index = REFERENCE_INDEX.read_text(encoding="utf-8")

    assert len(names) == len(set(names))
    assert f"| **Standard** | {len(names)} |" in component_list
    assert f"- **{len(names)} unique component records**" in database_guide
    assert f"all {len(names)} standard component records" in reference_index
    assert "Record coverage is not model qualification" in database_guide
    assert "~260 components" not in database_guide
    assert "all ~150+ components" not in reference_index


def test_umr_group_join_counts_and_unmatched_names_are_documented() -> None:
    """Bind exact-name join guidance to the two current CSV name sets."""
    component_names = set(_names(COMPONENT_DATA))
    group_names = set(_names(UMR_GROUP_DATA))
    exact_matches = component_names & group_names
    unmatched_group_names = group_names - component_names
    component_list = COMPONENT_LIST.read_text(encoding="utf-8")

    assert (
        f"{len(exact_matches)} of the {len(component_names)} standard component "
        "names have exact matches"
    ) in component_list
    assert "those rows are not joined to a current `COMP.csv` name" in component_list
    for name in unmatched_group_names:
        assert f"`{name}`" in component_list
    assert "277 of the 389 standard components" not in component_list


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str,
) -> unittest.TestSuite:
    """Expose function-style checks to unittest discovery."""
    del loader, tests, pattern
    suite = unittest.TestSuite()
    for function in (
        test_standard_component_count_matches_all_user_facing_docs,
        test_umr_group_join_counts_and_unmatched_names_are_documented,
    ):
        suite.addTest(unittest.FunctionTestCase(function))
    return suite


if __name__ == "__main__":
    unittest.main()
