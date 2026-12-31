"""Contracts for dry-gas-seal navigation and rendered page titles."""

import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
LANDING = ROOT / "docs/process/equipment/README.md"
REFERENCE_INDEX = ROOT / "docs/REFERENCE_MANUAL_INDEX.md"
MONITOR_GUIDE = (
    ROOT / "docs/process/equipment/dry_gas_seal_monitoring.md"
)
CONDITIONING_GUIDE = (
    ROOT / "docs/process/equipment/dry_gas_seal_conditioning.md"
)
COMPRESSOR_SOURCE = (
    ROOT / "neqsim-process/src/main/java/neqsim/process/equipment/compressor"
)
COMPRESSOR_TESTS = (
    ROOT / "neqsim-process/src/test/java/neqsim/process/equipment/compressor"
)


def test_dry_gas_seal_guides_render_one_title() -> None:
    """Protect owning routes, page titles, and implementation anchors."""
    landing = LANDING.read_text(encoding="utf-8")
    reference_index = REFERENCE_INDEX.read_text(encoding="utf-8")
    monitor_guide = MONITOR_GUIDE.read_text(encoding="utf-8")
    conditioning_guide = CONDITIONING_GUIDE.read_text(encoding="utf-8")
    monitor_source = (
        COMPRESSOR_SOURCE / "DryGasSealMonitor.java"
    ).read_text(encoding="utf-8")
    analyzer_source = (
        COMPRESSOR_SOURCE / "DryGasSealAnalyzer.java"
    ).read_text(encoding="utf-8")
    monitor_test = (
        COMPRESSOR_TESTS / "DryGasSealMonitorTest.java"
    ).read_text(encoding="utf-8")
    evidence_test = (
        COMPRESSOR_TESTS / "DryGasSealEvidenceTest.java"
    ).read_text(encoding="utf-8")

    assert landing.count(
        "[dry_gas_seal_monitoring.md](dry_gas_seal_monitoring)"
    ) == 1
    assert landing.count(
        "[dry_gas_seal_conditioning.md](dry_gas_seal_conditioning)"
    ) == 1
    assert reference_index.count(
        "[docs/process/equipment/dry_gas_seal_monitoring.md]"
        "(process/equipment/dry_gas_seal_monitoring.md)"
    ) == 1
    assert reference_index.count(
        "[docs/process/equipment/dry_gas_seal_conditioning.md]"
        "(process/equipment/dry_gas_seal_conditioning.md)"
    ) == 1

    pages = (
        (
            monitor_guide,
            "title: Dry Gas Seal Support-System Monitoring",
        ),
        (
            conditioning_guide,
            "title: Dry Gas Seal Condensation and Conditioning Screening",
        ),
    )
    for page, title in pages:
        assert page.startswith("---\n")
        assert title in page
        assert all(
            not line.startswith("# ") for line in page.splitlines()
        )

    assert monitor_guide.count("```java") == 1
    assert monitor_guide.count("```") == 2
    assert "```" not in conditioning_guide
    assert "DryGasSealMonitor" in monitor_guide
    assert "DryGasSealMonitorTest" in monitor_guide
    assert "DryGasSealAnalyzer" in conditioning_guide
    assert "DryGasSealEvidenceTest" in conditioning_guide

    assert "class DryGasSealMonitor" in monitor_source
    assert "class DryGasSealAnalyzer" in analyzer_source
    assert "class DryGasSealMonitorTest" in monitor_test
    assert "class DryGasSealEvidenceTest" in evidence_test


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
                test_dry_gas_seal_guides_render_one_title
            )
        ]
    )


if __name__ == "__main__":
    unittest.main()
