"""Validate the source identity used by retained Mousavi electrolyte evidence."""

import unittest
from pathlib import Path


REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
BENCHMARK_DIRECTORY = (
    REPOSITORY_ROOT / "neqsim-process/src/test/resources/data/chemistry_benchmarks"
)
CANONICAL_SOURCE_NOTE = (
    BENCHMARK_DIRECTORY / "co2_kcl_solubility_mousavi_chapoy_burgass2024.md"
)
LOADING_KERNEL_NOTE = (
    BENCHMARK_DIRECTORY / "electrolyte_cpa_mm_mousavi_loading_kernel_matrix.md"
)
INTERACTION_PROVENANCE_GUIDE = (
    REPOSITORY_ROOT / "docs/thermo/co2_kcl_interaction_provenance.md"
)
CANONICAL_DOI = "10.1002/ghg.2298"
UNRELATED_DOI = "10.1016/j.fluid.2024.114158"


class MousaviProvenanceConsistencyTest(unittest.TestCase):
    """Keep the assessment notes bound to their canonical source fixture."""

    def test_assessment_notes_use_canonical_source_identity(self):
        canonical_note = CANONICAL_SOURCE_NOTE.read_text(encoding="utf-8")
        loading_kernel_note = LOADING_KERNEL_NOTE.read_text(encoding="utf-8")
        interaction_guide = INTERACTION_PROVENANCE_GUIDE.read_text(encoding="utf-8")

        self.assertIn(CANONICAL_DOI, canonical_note)
        self.assertIn(CANONICAL_DOI, loading_kernel_note)
        self.assertIn(CANONICAL_DOI, interaction_guide)
        self.assertNotIn(UNRELATED_DOI, loading_kernel_note)
        self.assertNotIn(UNRELATED_DOI, interaction_guide)
        self.assertIn("Greenhouse Gases: Science and Technology", loading_kernel_note)
        self.assertRegex(
            interaction_guide,
            r"Greenhouse Gases:\s+Science\s+and Technology",
        )
        self.assertIn("Tables A11--A13", loading_kernel_note)


if __name__ == "__main__":
    unittest.main()
