"""Contracts for CFIHOS handover navigation and rendered heading structure."""

import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
LANDING = ROOT / "docs/integration/README.md"
GUIDE = ROOT / "docs/integration/cfihos-20-engineering-handover.md"
REFERENCE_INDEX = ROOT / "docs/REFERENCE_MANUAL_INDEX.md"
EXPORTER_SOURCE = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/process/engineering/handover/"
    "Cfihos20HandoverExporter.java"
)
MAPPING_SOURCE = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/process/engineering/handover/"
    "Cfihos20ReferenceDataMapping.java"
)
JAVA_TEST = (
    ROOT
    / "neqsim-process/src/test/java/neqsim/process/engineering/handover/"
    "Cfihos20HandoverExporterTest.java"
)


def test_cfihos_handover_is_discoverable_without_a_duplicate_title() -> None:
    """Protect the owning route, page rendering, and implementation anchors."""
    landing = LANDING.read_text(encoding="utf-8")
    guide = GUIDE.read_text(encoding="utf-8")
    reference_index = REFERENCE_INDEX.read_text(encoding="utf-8")
    exporter_source = EXPORTER_SOURCE.read_text(encoding="utf-8")
    mapping_source = MAPPING_SOURCE.read_text(encoding="utf-8")
    java_test = JAVA_TEST.read_text(encoding="utf-8")

    assert landing.count(
        "[cfihos-20-engineering-handover.md]"
        "(cfihos-20-engineering-handover)"
    ) == 1
    for phrase in (
        "verified project RDL mappings",
        "deterministic CSV/JSON packages",
        "gap registers",
        "Principal-transformation readiness",
    ):
        assert phrase in landing

    assert guide.startswith("---\n")
    assert "title: Controlled CFIHOS 2.0 engineering handover" in guide
    assert "\n# Controlled CFIHOS 2.0 engineering handover\n" not in guide
    assert guide.count("\n# ") == 0
    assert guide.count("~~~java") == 1
    assert guide.count("~~~") == 2

    assert reference_index.count(
        "[docs/integration/cfihos-20-engineering-handover.md]"
        "(integration/cfihos-20-engineering-handover.md)"
    ) == 1

    for symbol, source in (
        ("Cfihos20HandoverExporter", exporter_source),
        ("Cfihos20ReferenceDataMapping", mapping_source),
    ):
        assert symbol in guide
        assert f"class {symbol}" in source

    assert "Cfihos20HandoverExporterTest" in java_test
    assert "cfihosConformanceClaim=false" in guide
    assert "principalAcceptanceRequired=true" in guide
    assert "targetSystemTransformationRequired=true" in guide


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
                test_cfihos_handover_is_discoverable_without_a_duplicate_title
            )
        ]
    )


if __name__ == "__main__":
    unittest.main()
