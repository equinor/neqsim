"""Validate the source identity used by retained Mousavi electrolyte evidence."""

import unittest
from pathlib import Path


REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
BENCHMARK_DIRECTORY = (
    REPOSITORY_ROOT / "src/test/resources/data/chemistry_benchmarks"
)
CANONICAL_SOURCE_NOTE = (
    BENCHMARK_DIRECTORY / "co2_kcl_solubility_mousavi_chapoy_burgass2024.md"
)
LOADING_KERNEL_NOTE = (
    BENCHMARK_DIRECTORY / "electrolyte_cpa_mm_mousavi_loading_kernel_matrix.md"
)
CANONICAL_DOI = "10.1002/ghg.2298"
UNRELATED_DOI = "10.1016/j.fluid.2024.114158"


class MousaviProvenanceConsistencyTest(unittest.TestCase):
    """Keep the assessment matrix bound to its canonical source fixture."""

    def test_loading_kernel_note_uses_canonical_source_identity(self):
        canonical_note = CANONICAL_SOURCE_NOTE.read_text(encoding="utf-8")
        loading_kernel_note = LOADING_KERNEL_NOTE.read_text(encoding="utf-8")

        self.assertIn(CANONICAL_DOI, canonical_note)
        self.assertIn(CANONICAL_DOI, loading_kernel_note)
        self.assertNotIn(UNRELATED_DOI, loading_kernel_note)
        self.assertIn("Greenhouse Gases: Science and Technology", loading_kernel_note)
        self.assertIn("Tables A11--A13", loading_kernel_note)


if __name__ == "__main__":
    unittest.main()
