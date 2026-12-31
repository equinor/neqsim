"""Contracts for discovering three-phase interface-level transmitters."""

import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
LANDING = ROOT / "docs/process/equipment/README.md"
GUIDE = ROOT / "docs/process/equipment/measurement_devices.md"
REFERENCE_INDEX = ROOT / "docs/REFERENCE_MANUAL_INDEX.md"
OIL_SOURCE = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/process/measurementdevice/OilLevelTransmitter.java"
)
WATER_SOURCE = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/process/measurementdevice/WaterLevelTransmitter.java"
)
JAVA_TEST = (
    ROOT
    / "neqsim-process/src/test/java/neqsim/process/measurementdevice/"
    "ThreePhaseInterfaceLevelTransmitterPhysicalScanTest.java"
)


def test_interface_level_transmitters_are_discoverable_from_navigation() -> None:
    """Keep the public level pair discoverable from authoritative indexes."""
    landing = LANDING.read_text(encoding="utf-8")
    guide = GUIDE.read_text(encoding="utf-8")
    reference_index = REFERENCE_INDEX.read_text(encoding="utf-8")
    oil_source = OIL_SOURCE.read_text(encoding="utf-8")
    water_source = WATER_SOURCE.read_text(encoding="utf-8")
    java_test = JAVA_TEST.read_text(encoding="utf-8")

    assert landing.count(
        "[measurement_devices.md](measurement_devices)"
    ) == 1
    assert "three-phase interface-level measurements" in landing

    assert reference_index.count(
        "[docs/process/equipment/measurement_devices.md]"
        "(process/equipment/measurement_devices.md)"
    ) == 1
    assert "Three-phase interface level" in reference_index

    assert "### Three-phase interface level transmitters" in guide
    assert "total liquid height (the oil/gas interface)" in guide
    assert "water/oil interface" in guide

    for symbol, source in (
        ("OilLevelTransmitter", oil_source),
        ("WaterLevelTransmitter", water_source),
    ):
        assert f"`{symbol}`" in guide
        assert f"`{symbol}`" in reference_index
        assert f"class {symbol}" in source

    assert "ThreePhaseInterfaceLevelTransmitterPhysicalScanTest" in java_test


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
                test_interface_level_transmitters_are_discoverable_from_navigation
            )
        ]
    )


if __name__ == "__main__":
    unittest.main()
