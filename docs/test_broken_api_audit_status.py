"""Contracts for the historical broken-API audit snapshot."""

import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
AUDIT_PATH = ROOT / "docs/BROKEN_API_AUDIT_REPORT.md"
DOC_PATH = re.compile(r"`(docs/[^`\n]+\.(?:md|ipynb))`")


def test_broken_api_audit_is_historical_and_self_consistent() -> None:
    """Protect status semantics, rendered title, and retained doc paths."""
    audit = AUDIT_PATH.read_text(encoding="utf-8")
    parts = audit.split("---", 2)

    assert len(parts) == 3
    assert "title: Historical Broken API Audit Snapshot" in parts[1]
    assert "description: Historical documentation API findings" in parts[1]
    assert "**Historical snapshot — not a live defect list.**" in parts[2]
    assert "**Current source of truth:**" in parts[2]
    assert "exact-head GitHub Actions results" in parts[2]
    assert (
        "Do not reopen or duplicate work from this snapshot "
        "without current evidence."
    ) in parts[2]
    assert all(
        not line.startswith("# ") for line in parts[2].splitlines()
    )

    retained_paths = sorted(set(DOC_PATH.findall(parts[2])))
    assert retained_paths
    missing = [path for path in retained_paths if not (ROOT / path).is_file()]
    assert missing == []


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
                test_broken_api_audit_is_historical_and_self_consistent
            )
        ]
    )


if __name__ == "__main__":
    unittest.main()
