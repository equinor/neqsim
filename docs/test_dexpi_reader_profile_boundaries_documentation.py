"""Source-backed contracts for documented DEXPI profile boundaries."""

import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent
GUIDE = ROOT / "docs/integration/dexpi-reader.md"
BUILDER = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/process/processmodel/dexpi"
    / "DexpiSimulationBuilder.java"
)
BINDING_READER = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/process/engineering/dexpi"
    / "Dexpi201DynamicBindingReader.java"
)
PROTEUS_WRITER = (
    ROOT
    / "neqsim-process/src/main/java/neqsim/process/processmodel/dexpi"
    / "DexpiXmlWriter.java"
)


def test_dexpi_guide_keeps_exchange_profiles_separate() -> None:
    """Bind the guide's capability map to current fail-closed source boundaries."""
    guide = GUIDE.read_text(encoding="utf-8")
    builder = BUILDER.read_text(encoding="utf-8")
    binding_reader = BINDING_READER.read_text(encoding="utf-8")
    proteus_writer = PROTEUS_WRITER.read_text(encoding="utf-8")

    assert "complete [DEXPI]" not in guide
    assert "Proteus-compatible import and simulation scaffold" in guide
    assert "builder rejects native\n  DEXPI 2.x `Model` documents" in guide
    assert "not a general native DEXPI-to-`ProcessSystem` importer" in guide
    assert "Dedicated native writers" not in guide
    assert "**Native DEXPI export**" in guide
    assert "**Controlled native 2.0.1 binding intake**" in guide

    assert "Native DEXPI 2.x Model files cannot yet be built" in builder
    assert "requires the exact DEXPI 2.0.1 Plant profile" in binding_reader
    assert "not native DEXPI" in proteus_writer
    assert "Use {@link Dexpi20XmlWriter}" in proteus_writer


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
                test_dexpi_guide_keeps_exchange_profiles_separate
            )
        ]
    )


if __name__ == "__main__":
    unittest.main()
