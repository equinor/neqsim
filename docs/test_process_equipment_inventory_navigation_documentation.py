"""Source-backed contracts for process-equipment inventory navigation."""

import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent
LANDING = ROOT / "docs/process/equipment/README.md"
CATALOG = ROOT / "docs/process/equipment/equipment_catalog.md"
GENERATOR = ROOT / "devtools/generate_equipment_documentation_catalog.py"
INVENTORY = re.compile(
    r"\*\*Current source inventory:\*\* (\d+) concrete equipment classes "
    r"in (\d+) packages\."
)
DUPLICATED_TOTAL = re.compile(
    r"\b\d+\s+concrete(?: equipment)? classes\b"
    r"|\b\d+\s+source packages\b"
)


def test_landing_routes_to_the_generated_inventory_without_copying_totals() -> None:
    """Keep one generated source of truth for changing equipment totals."""
    landing = LANDING.read_text(encoding="utf-8")
    catalog = CATALOG.read_text(encoding="utf-8")
    generator = GENERATOR.read_text(encoding="utf-8")

    inventory = INVENTORY.search(catalog)
    assert inventory is not None
    assert int(inventory.group(1)) > 0
    assert int(inventory.group(2)) > 0

    assert "[complete source-backed equipment catalog](equipment_catalog)" in landing
    assert "single source of inventory totals" in landing
    assert DUPLICATED_TOTAL.search(landing) is None

    assert "def expected_catalog()" in generator
    assert '"--check", action="store_true"' in generator
    assert "generate_equipment_documentation_catalog.py" in catalog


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
                test_landing_routes_to_the_generated_inventory_without_copying_totals
            )
        ]
    )


if __name__ == "__main__":
    unittest.main()
