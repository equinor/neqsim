"""Hermetic regression tests for lossless, exact-head electrolyte evidence."""

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import collect_electrolyte_evidence as evidence


class ElectrolyteEvidenceTest(unittest.TestCase):
    """Check output identity, incomplete runs and explicit publication failures."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.output = self.root / "target/electrolyte-evidence"
        self.sha = "a" * 40
        self.context = {"GITHUB_SHA": "b" * 40, "shard": "6"}
        self.spec = evidence.ASSESSMENTS[0]
        self.producer, self.filename, self.rows, self.fixture = self.spec
        self.selected = {evidence.PACKAGE + self.producer}
        for producer, filename, rows, fixture in evidence.ASSESSMENTS:
            self.write(
                evidence.SOURCE_DIR + producer + ".java", "// reference producer\n"
            )
            fixtures = fixture if isinstance(fixture, tuple) else (fixture,)
            for fixture_name in fixtures:
                if fixture_name:
                    self.write(
                        evidence.FIXTURE_DIR + fixture_name, "reference,value\na,1\n"
                    )
        self.write(
            evidence.PROVENANCE, "Existing source and qualification boundaries.\n"
        )
        for provenance in set(evidence.PROVENANCE_BY_PRODUCER.values()):
            self.write(provenance, "Frozen source roles and qualification boundary.\n")
        for correlation in set(evidence.REFERENCE_CORRELATIONS_BY_OUTPUT.values()):
            self.write(correlation, "// Frozen primary-source reference correlation.\n")

    def test_source_roots_match_the_thermo_split_layout(self):
        checkout_root = Path(evidence.__file__).resolve().parents[1]
        self.assertTrue(
            (
                checkout_root
                / evidence.SOURCE_DIR
                / "MethaneWaterCpaTemperatureAssessmentTest.java"
            ).is_file()
        )
        self.assertTrue(
            (
                checkout_root
                / evidence.FIXTURE_DIR
                / "neutral_gas_brine_qualification.md"
            ).is_file()
        )
        self.assertTrue(
            (
                checkout_root
                / evidence.REFERENCE_CORRELATIONS_BY_OUTPUT[
                    "methane-water-cpa-temperature-calibration.csv"
                ]
            ).is_file()
        )

    def write(self, path, text):
        path = self.root / path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8", newline="")
        return path

    def report(self, producer=None, tests=1, failures=0, errors=0, skipped=0):
        producer = producer or self.producer
        class_name = evidence.PACKAGE + producer
        return self.write(
            evidence.SUREFIRE_DIR + "/TEST-" + class_name + ".xml",
            f'<testsuite name="{class_name}" tests="{tests}" failures="{failures}" '
            f'errors="{errors}" skipped="{skipped}"/>',
        )

    def csv(self, filename=None, rows=None):
        if filename == evidence.KAMPS_SENSITIVITY_CSV:
            return self.write(
                "target/" + filename,
                "record_type,calibration_family,holdout_family\r\n"
                + "SOURCE_CONTROL,,\r\n" * 4
                + "SENSITIVITY_STATE,,\r\n" * 126
                + "BLOCK_SUMMARY,,\r\n" * 14
                + "LOADING_COUPLING_FIT,LOW,HIGH\r\n"
                + "LOADING_COUPLING_FIT,HIGH,LOW\r\n",
            )
        count = self.rows if rows is None else rows
        # NaN is deliberately preserved for non-measured control endpoints.
        return self.write(
            "target/" + (filename or self.filename),
            "recipe,value\r\n" + "control,NaN\r\n" * count,
        )

    def collect(self, selected=None):
        return evidence.collect(
            self.root,
            self.output,
            self.selected if selected is None else selected,
            self.context,
            self.sha,
        )

    def collect_assessment(self, producer, *, failures=0):
        registered = {spec[0]: spec for spec in evidence.ASSESSMENTS}
        _, filename, rows, _ = registered[producer]
        self.report(producer=producer, failures=failures)
        source = self.csv(filename=filename, rows=rows)
        class_name = evidence.PACKAGE + producer
        manifest, errors = self.collect({class_name})
        self.assertEqual(errors, [])
        self.assertEqual(manifest["qualification"], "not_assessed")
        self.assertEqual(manifest["selected_evidence_complete"], failures == 0)
        selected = [item for item in manifest["assessments"] if item["selected"]]
        self.assertEqual([item["producer"] for item in selected], [class_name])
        return selected[0], source

    def fixture_digest(self, filename):
        path = evidence.FIXTURE_DIR + filename
        return {"path": path, "sha256": evidence.digest(self.root / path)}

    def test_lossless_bytes_hashes_and_actual_checkout(self):
        self.report()
        source = self.csv()
        original = source.read_bytes()
        manifest, errors = self.collect()
        self.assertEqual(errors, [])
        self.assertEqual((self.output / self.filename).read_bytes(), original)
        self.assertEqual(source.read_bytes(), original)
        item = manifest["assessments"][0]
        self.assertEqual(item["sha256"], hashlib.sha256(original).hexdigest())
        self.assertEqual(item["data_rows"], 28)
        self.assertEqual(manifest["checkout_sha"], self.sha)
        self.assertNotEqual(manifest["checkout_sha"], manifest["context"]["GITHUB_SHA"])
        self.assertEqual(manifest["qualification"], "not_assessed")
        self.assertTrue(manifest["selected_evidence_complete"])
        saved = json.loads((self.output / "manifest.json").read_text())
        self.assertEqual(saved, manifest)

    def test_every_assessment_is_collected_with_its_distinct_row_count(self):
        selected = set()
        for producer, filename, rows, fixture in evidence.ASSESSMENTS:
            selected.add(evidence.PACKAGE + producer)
            self.report(producer=producer)
            self.csv(filename=filename, rows=rows)
        manifest, errors = self.collect(selected)
        self.assertEqual(errors, [])
        self.assertTrue(manifest["selected_evidence_complete"])
        self.assertEqual(manifest["selected_assessment_count"], 70)
        self.assertEqual(
            [item["data_rows"] for item in manifest["assessments"]],
            [
                28,
                10,
                26,
                20,
                26,
                29,
                29,
                28,
                78,
                36,
                16,
                44,
                18,
                124,
                146,
                52,
                13,
                16,
                45,
                105,
                24,
                77,
                18,
                34,
                48,
                84,
                7,
                7,
                6,
                12,
                57,
                7,
                10,
                13,
                110,
                110,
                7,
                10,
                8,
                105,
                8,
                1,
                9,
                1,
                28,
                2,
                12,
                1,
                7,
                2,
                7,
                1,
                28,
                4,
                92,
                9,
                40,
                4,
                60,
                4,
                14,
                2,
                60,
                4,
                478,
                2,
                4,
                1,
                7,
                1,
            ],
        )
        self.assertEqual(
            sum(item["data_rows"] for item in manifest["assessments"]), 2536
        )
        assessments = {item["producer"]: item for item in manifest["assessments"]}
        archer = assessments[
            evidence.PACKAGE + "KClWaterActivityReferenceAssessmentTest"
        ]
        self.assertEqual(archer["fixture"]["basis"], "inline reference values")

    def test_neutral_gas_outputs_preserve_every_source_and_summary(self):
        producer = evidence.NEUTRAL_GAS_PRODUCER
        expected = {
            "neutral-gas-h2-elegancy2019.csv": (
                9,
                "h2_nacl_solubility_elegancy2019.csv",
            ),
            "neutral-gas-h2-elegancy2019-summary.csv": (
                1,
                "h2_nacl_solubility_elegancy2019.csv",
            ),
            "h2-wolff2026-pure-water-pressure-scenario.csv": (
                28,
                "h2_water_nacl_wolff2026.csv",
            ),
            "h2-wolff2026-pure-water-pressure-scenario-summary.csv": (
                2,
                "h2_water_nacl_wolff2026.csv",
            ),
            "pitzer-h2-wolff2026-pure-water-pressure-scenario.csv": (
                12,
                "h2_water_nacl_wolff2026.csv",
            ),
            "pitzer-h2-wolff2026-pure-water-pressure-scenario-summary.csv": (
                1,
                "h2_water_nacl_wolff2026.csv",
            ),
            "neutral-gas-nacl-morrison-billett1952.csv": (
                7,
                "h2_ch4_nacl_salt_effect_morrison_billett1952.csv",
            ),
            "neutral-gas-nacl-morrison-billett1952-summary.csv": (
                2,
                "h2_ch4_nacl_salt_effect_morrison_billett1952.csv",
            ),
            "neutral-gas-ch4-eucken-hertzberg1950.csv": (
                7,
                "ch4_nacl_ostwald_eucken_hertzberg1950.csv",
            ),
            "neutral-gas-ch4-eucken-hertzberg1950-summary.csv": (
                1,
                "ch4_nacl_ostwald_eucken_hertzberg1950.csv",
            ),
            "neutral-gas-pure-water-iapws-henry.csv": (28, None),
            "neutral-gas-pure-water-iapws-henry-summary.csv": (4, None),
            "neutral-gas-pressure-controls.csv": (
                92,
                (
                    "gas_water_pressure_controls.csv",
                    "h2_nacl_solubility_elegancy2019.csv",
                ),
            ),
            "neutral-gas-pressure-controls-summary.csv": (
                9,
                (
                    "gas_water_pressure_controls.csv",
                    "h2_nacl_solubility_elegancy2019.csv",
                ),
            ),
            "pitzer-gas-pressure-controls.csv": (
                40,
                (
                    "gas_water_pressure_controls.csv",
                    "h2_nacl_solubility_elegancy2019.csv",
                ),
            ),
            "pitzer-gas-pressure-controls-summary.csv": (
                4,
                (
                    "gas_water_pressure_controls.csv",
                    "h2_nacl_solubility_elegancy2019.csv",
                ),
            ),
            "methane-nacl-mcgee1981-holdout.csv": (
                60,
                "ch4_nacl_solubility_mcgee1981.csv",
            ),
            "methane-nacl-mcgee1981-holdout-summary.csv": (
                4,
                "ch4_nacl_solubility_mcgee1981.csv",
            ),
        }
        self.report(producer=producer, tests=9)
        originals = {}
        for filename, (count, _) in expected.items():
            originals[filename] = self.csv(filename=filename, rows=count).read_bytes()
        manifest, errors = self.collect({evidence.PACKAGE + producer})
        self.assertEqual(errors, [])
        self.assertTrue(manifest["selected_evidence_complete"])
        self.assertEqual(manifest["qualification"], "not_assessed")
        selected = {
            item["output"]: item for item in manifest["assessments"] if item["selected"]
        }
        self.assertEqual(set(selected), set(expected))
        provenance = evidence.PROVENANCE_BY_PRODUCER[producer]
        for filename, item in selected.items():
            with self.subTest(filename=filename):
                count, fixture = expected[filename]
                self.assertEqual(item["data_rows"], count)
                self.assertEqual(
                    item["sha256"], hashlib.sha256(originals[filename]).hexdigest()
                )
                self.assertEqual(
                    (self.output / filename).read_bytes(), originals[filename]
                )
                self.assertEqual(
                    item["provenance"],
                    {
                        "path": provenance,
                        "sha256": evidence.digest(self.root / provenance),
                    },
                )
                if isinstance(fixture, tuple):
                    self.assertEqual(
                        item["fixtures"],
                        [self.fixture_digest(name) for name in fixture],
                    )
                elif fixture:
                    self.assertEqual(item["fixture"], self.fixture_digest(fixture))
                else:
                    correlation = evidence.REFERENCE_CORRELATIONS_BY_OUTPUT[filename]
                    self.assertEqual(
                        item["fixture"],
                        {
                            "path": correlation,
                            "basis": "production reference correlation",
                            "sha256": evidence.digest(self.root / correlation),
                        },
                    )

    def test_henry_outputs_require_the_actual_reference_correlation_source(self):
        producers = {
            evidence.NEUTRAL_GAS_PRODUCER: 8,
            evidence.METHANE_WATER_TEMPERATURE_PRODUCER: 3,
        }
        for producer, tests in producers.items():
            self.report(producer=producer, tests=tests)
        for owner, filename, rows, _ in evidence.ASSESSMENTS:
            if owner in producers:
                self.csv(filename=filename, rows=rows)
        correlation = next(iter(evidence.REFERENCE_CORRELATIONS_BY_OUTPUT.values()))
        (self.root / correlation).unlink()
        selected_producers = {evidence.PACKAGE + producer for producer in producers}
        manifest, errors = self.collect(selected_producers)
        self.assertEqual(len(errors), 4)
        self.assertTrue(all("Not a regular evidence file" in error for error in errors))
        self.assertFalse(manifest["selected_evidence_complete"])
        affected = {
            item["output"]
            for item in manifest["assessments"]
            if "packaging_error" in item
        }
        self.assertEqual(affected, set(evidence.REFERENCE_CORRELATIONS_BY_OUTPUT))

    def test_neutral_gas_failed_producer_retains_completed_outputs_only(self):
        producer = evidence.NEUTRAL_GAS_PRODUCER
        self.report(producer=producer, tests=5, failures=1)
        filename = "neutral-gas-h2-elegancy2019.csv"
        original = self.csv(filename=filename, rows=9).read_bytes()
        manifest, errors = self.collect({evidence.PACKAGE + producer})
        self.assertEqual(errors, [])
        self.assertFalse(manifest["selected_evidence_complete"])
        selected = [item for item in manifest["assessments"] if item["selected"]]
        self.assertEqual(len(selected), 18)
        self.assertEqual(sum(item["output_present"] for item in selected), 1)
        self.assertTrue(
            all(item["producer_result"]["status"] == "failed" for item in selected)
        )
        self.assertEqual((self.output / filename).read_bytes(), original)

    def test_neutral_gas_passed_producer_requires_every_summary(self):
        producer = evidence.NEUTRAL_GAS_PRODUCER
        self.report(producer=producer, tests=8)
        missing = "neutral-gas-nacl-morrison-billett1952-summary.csv"
        for owner, filename, rows, _ in evidence.ASSESSMENTS:
            if owner == producer and filename != missing:
                self.csv(filename=filename, rows=rows)
        manifest, errors = self.collect({evidence.PACKAGE + producer})
        self.assertEqual(len(errors), 1)
        self.assertIn("did not produce", errors[0])
        self.assertFalse(manifest["selected_evidence_complete"])
        absent = next(
            item for item in manifest["assessments"] if item["output"] == missing
        )
        self.assertFalse(absent["output_present"])

    def test_methane_water_temperature_outputs_keep_calibration_and_holdout_separate(
        self,
    ):
        producer = evidence.METHANE_WATER_TEMPERATURE_PRODUCER
        expected = {
            "methane-water-cpa-temperature-calibration.csv": (14, None),
            "methane-water-cpa-temperature-calibration-summary.csv": (2, None),
            "methane-water-cpa-temperature-mcgee1981-holdout.csv": (
                60,
                "ch4_nacl_solubility_mcgee1981.csv",
            ),
            "methane-water-cpa-temperature-mcgee1981-holdout-summary.csv": (
                4,
                "ch4_nacl_solubility_mcgee1981.csv",
            ),
            "methane-water-cpa-temperature-ou2015-holdout.csv": (
                478,
                "ch4_water_solubility_ou2015.csv",
            ),
            "methane-water-cpa-temperature-ou2015-holdout-summary.csv": (
                2,
                "ch4_water_solubility_ou2015.csv",
            ),
        }
        self.report(producer=producer, tests=4)
        originals = {}
        for filename, (count, _) in expected.items():
            originals[filename] = self.csv(filename=filename, rows=count).read_bytes()
        manifest, errors = self.collect({evidence.PACKAGE + producer})
        self.assertEqual(errors, [])
        self.assertTrue(manifest["selected_evidence_complete"])
        selected = {
            item["output"]: item for item in manifest["assessments"] if item["selected"]
        }
        self.assertEqual(set(selected), set(expected))
        provenance = evidence.PROVENANCE_BY_PRODUCER[producer]
        for filename, item in selected.items():
            with self.subTest(filename=filename):
                count, fixture = expected[filename]
                self.assertEqual(item["data_rows"], count)
                self.assertEqual(
                    item["sha256"], hashlib.sha256(originals[filename]).hexdigest()
                )
                self.assertEqual(
                    item["provenance"],
                    {
                        "path": provenance,
                        "sha256": evidence.digest(self.root / provenance),
                    },
                )
                if fixture:
                    self.assertEqual(item["fixture"], self.fixture_digest(fixture))
                else:
                    correlation = evidence.REFERENCE_CORRELATIONS_BY_OUTPUT[filename]
                    self.assertEqual(
                        item["fixture"],
                        {
                            "path": correlation,
                            "basis": "production reference correlation",
                            "sha256": evidence.digest(self.root / correlation),
                        },
                    )

    def test_methane_candidate_preserves_source_roles_and_experimental_status(self):
        producer = evidence.METHANE_CANDIDATE_PRODUCER
        expected = {
            "methane-nacl-candidate-morrison-billett1952.csv": (
                4,
                "h2_ch4_nacl_salt_effect_morrison_billett1952.csv",
                "FIT_CONTROL",
            ),
            "methane-nacl-candidate-morrison-billett1952-summary.csv": (
                1,
                "h2_ch4_nacl_salt_effect_morrison_billett1952.csv",
                "FIT_CONTROL",
            ),
            "methane-nacl-candidate-eucken-hertzberg1950.csv": (
                7,
                "ch4_nacl_ostwald_eucken_hertzberg1950.csv",
                "EVALUATION_NOT_USED_FOR_FIT",
            ),
            "methane-nacl-candidate-eucken-hertzberg1950-summary.csv": (
                1,
                "ch4_nacl_ostwald_eucken_hertzberg1950.csv",
                "EVALUATION_NOT_USED_FOR_FIT",
            ),
        }
        self.report(producer=producer, tests=3)
        originals = {}
        for filename, (count, _, role) in expected.items():
            if filename.endswith("-summary.csv"):
                data = (
                    "point_count,qualification_status\r\n1,EXPERIMENTAL_CANDIDATE\r\n"
                )
            else:
                source_role = "qualification_reference" if role == "FIT_CONTROL" else ""
                data = "source_role,candidate_role,qualification_status\r\n"
                data += f"{source_role},{role},EXPERIMENTAL_CANDIDATE\r\n" * count
            originals[filename] = self.write(
                "target/" + filename, data
            ).read_bytes()
        manifest, errors = self.collect({evidence.PACKAGE + producer})
        self.assertEqual(errors, [])
        self.assertTrue(manifest["selected_evidence_complete"])
        self.assertEqual(manifest["qualification"], "not_assessed")
        selected = {
            item["output"]: item for item in manifest["assessments"] if item["selected"]
        }
        self.assertEqual(set(selected), set(expected))
        provenance = evidence.PROVENANCE_BY_PRODUCER[producer]
        for filename, item in selected.items():
            with self.subTest(filename=filename):
                count, fixture, _ = expected[filename]
                self.assertEqual(item["data_rows"], count)
                self.assertEqual(item["fixture"], self.fixture_digest(fixture))
                self.assertEqual(
                    item["sha256"], hashlib.sha256(originals[filename]).hexdigest()
                )
                self.assertEqual(
                    (self.output / filename).read_bytes(), originals[filename]
                )
                self.assertEqual(
                    item["provenance"],
                    {
                        "path": provenance,
                        "sha256": evidence.digest(self.root / provenance),
                    },
                )

    def test_methane_candidate_requires_the_untouched_source_summary(self):
        producer = evidence.METHANE_CANDIDATE_PRODUCER
        self.report(producer=producer, tests=3)
        missing = "methane-nacl-candidate-eucken-hertzberg1950-summary.csv"
        for owner, filename, rows, _ in evidence.ASSESSMENTS:
            if owner == producer and filename != missing:
                self.csv(filename=filename, rows=rows)
        manifest, errors = self.collect({evidence.PACKAGE + producer})
        self.assertEqual(len(errors), 1)
        self.assertIn("did not produce", errors[0])
        self.assertFalse(manifest["selected_evidence_complete"])
        self.assertEqual(manifest["qualification"], "not_assessed")

    def test_pure_water_q1_holdout_retains_source_and_provenance(self):
        item, _ = self.collect_assessment(
            "PitzerPureWaterFourPhaseReferenceAssessmentTest"
        )
        self.assertEqual(item["data_rows"], 7)
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_water_four_phase_q1_melnikov2023.csv"),
        )
        provenance = evidence.PROVENANCE_BY_PRODUCER[
            "PitzerPureWaterFourPhaseReferenceAssessmentTest"
        ]
        self.assertEqual(
            item["provenance"],
            {"path": provenance, "sha256": evidence.digest(self.root / provenance)},
        )

    def test_pure_water_hydrate_curve_retains_source_and_provenance(self):
        item, _ = self.collect_assessment("PitzerPureWaterHydrateCurveAssessmentTest")
        self.assertEqual(item["data_rows"], 10)
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_water_hydrate_semenov2022.csv"),
        )
        provenance = evidence.PROVENANCE_BY_PRODUCER[
            "PitzerPureWaterHydrateCurveAssessmentTest"
        ]
        self.assertEqual(
            item["provenance"],
            {"path": provenance, "sha256": evidence.digest(self.root / provenance)},
        )

    def test_multi_fixture_assessment_hashes_every_source(self):
        item, _ = self.collect_assessment("CO2ChlorideSaltPairCurvatureAssessmentTest")
        self.assertEqual(item["data_rows"], 7)
        self.assertEqual(
            item["fixtures"],
            [
                self.fixture_digest("co2_kcl_solubility_he_morse1993.csv"),
                self.fixture_digest("co2_kcl_ostwald_yasunishi_yoshida1979.csv"),
                self.fixture_digest("co2_water_nacl_solubility_liu2021.csv"),
            ],
        )

    def test_standard_state_audit_hashes_existing_he_morse_source(self):
        item, _ = self.collect_assessment("CO2HeMorseStandardStateAuditTest")
        self.assertEqual(item["data_rows"], 6)
        self.assertEqual(
            item["fixture"], self.fixture_digest("co2_kcl_solubility_he_morse1993.csv")
        )

    def test_temperature_law_hashes_both_independent_source_fixtures(self):
        item, _ = self.collect_assessment("CO2SaltPairTemperatureLawAssessmentTest")
        self.assertEqual(item["data_rows"], 10)
        self.assertEqual(
            item["fixtures"],
            [
                self.fixture_digest("co2_kcl_solubility_he_morse1993.csv"),
                self.fixture_digest("co2_kcl_ostwald_yasunishi_yoshida1979.csv"),
            ],
        )

    def test_transfer_assessment_hashes_independent_dense_kcl_fixture(self):
        item, _ = self.collect_assessment("KClCO2SaltPairTransferAssessmentTest")
        self.assertEqual(item["data_rows"], 13)
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_mousavi_chapoy_burgass2024.csv"),
        )

    def test_mousavi_loading_kernel_retains_frozen_concentration_split(self):
        item, source = self.collect_assessment(
            "KClCO2MousaviLoadingKernelAssessmentTest"
        )
        self.assertEqual(
            item["output"], "co2-kcl-mousavi-loading-kernel-assessment.csv"
        )
        self.assertEqual(item["data_rows"], 29)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_mousavi_chapoy_burgass2024.csv"),
        )

    def test_cpamm_mousavi_loading_kernel_retains_frozen_concentration_split(self):
        item, source = self.collect_assessment(
            "ElectrolyteCPAMMMousaviLoadingKernelAssessmentTest"
        )
        self.assertEqual(
            item["output"],
            "electrolyte-cpa-mm-mousavi-loading-kernel-assessment.csv",
        )
        self.assertEqual(item["data_rows"], 29)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_mousavi_chapoy_burgass2024.csv"),
        )
        self.assertEqual(
            item["provenance"]["path"],
            "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
            "electrolyte_cpa_mm_mousavi_loading_kernel_matrix.md",
        )

    def test_furst_loading_coupling_retains_frozen_concentration_split(self):
        item, source = self.collect_assessment(
            "KClCO2MousaviFurstLoadingCouplingAssessmentTest"
        )
        self.assertEqual(
            item["output"], "co2-kcl-mousavi-furst-loading-coupling-assessment.csv"
        )
        self.assertEqual(item["data_rows"], 28)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_mousavi_chapoy_burgass2024.csv"),
        )

    def test_source_matched_salt_effect_retains_rows_and_hashes_both_fixtures(self):
        item, source = self.collect_assessment(
            "KClCO2SourceMatchedSaltEffectAssessmentTest"
        )
        self.assertEqual(
            item["output"], "co2-kcl-source-matched-salt-effect-assessment.csv"
        )
        self.assertEqual(item["data_rows"], 16)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixtures"],
            [
                self.fixture_digest(
                    "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv"
                ),
                self.fixture_digest(
                    "co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv"
                ),
            ],
        )

    def test_smooth_salt_pair_law_retains_calibration_and_holdout_sources(self):
        item, source = self.collect_assessment("KClCO2SmoothSaltPairLawAssessmentTest")
        self.assertEqual(item["output"], "co2-kcl-smooth-salt-pair-law-assessment.csv")
        self.assertEqual(item["data_rows"], 44)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixtures"],
            [
                self.fixture_digest("co2_kcl_solubility_he_morse1993.csv"),
                self.fixture_digest(
                    "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv"
                ),
                self.fixture_digest(
                    "co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv"
                ),
            ],
        )

    def test_kamps_transfer_retains_independent_thermoml_source(self):
        item, source = self.collect_assessment(
            "KClCO2Kamps2007IndependentTransferAssessmentTest"
        )
        self.assertEqual(
            item["output"], "co2-kcl-kamps2007-independent-transfer-assessment.csv"
        )
        self.assertEqual(item["data_rows"], 18)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_kamps2007_thermoml.csv"),
        )

    def test_kamps_loading_trend_retains_complete_thermoml_source(self):
        item, source = self.collect_assessment(
            "KClCO2Kamps2007LoadingTrendAssessmentTest"
        )
        self.assertEqual(
            item["output"], "co2-kcl-kamps2007-loading-trend-assessment.csv"
        )
        self.assertEqual(item["data_rows"], 124)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_kamps2007_thermoml.csv"),
        )

    def test_kamps_furst_loading_sensitivity_retains_thermoml_source(self):
        item, source = self.collect_assessment(
            "KClCO2Kamps2007FurstLoadingSensitivityAssessmentTest"
        )
        self.assertEqual(
            item["output"], "co2-kcl-kamps2007-furst-loading-sensitivity-assessment.csv"
        )
        self.assertEqual(item["data_rows"], 146)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_kamps2007_thermoml.csv"),
        )

    def test_kamps_furst_rejects_incomplete_or_extra_fit_evidence(self):
        producer = "KClCO2Kamps2007FurstLoadingSensitivityAssessmentTest"
        self.report(producer=producer)
        source = self.csv(evidence.KAMPS_SENSITIVITY_CSV)
        original = source.read_bytes()
        high_to_low = b"LOADING_COUPLING_FIT,HIGH,LOW\r\n"
        low_to_high = b"LOADING_COUPLING_FIT,LOW,HIGH\r\n"
        for case, replacement, message in (
            ("missing", b"", "Expected 146 data rows, found 145"),
            ("extra", high_to_low * 2, "Expected 146 data rows, found 147"),
            ("duplicate", low_to_high, "reciprocal fit"),
            ("wrong_type", b"BLOCK_SUMMARY,,\r\n", "reciprocal fit"),
        ):
            with self.subTest(case=case):
                source.write_bytes(original.replace(high_to_low, replacement))
                output = self.output / case
                manifest, errors = evidence.collect(
                    self.root,
                    output,
                    {evidence.PACKAGE + producer},
                    self.context,
                    self.sha,
                )
                self.assertEqual(len(errors), 1)
                self.assertIn(message, errors[0])
                self.assertFalse(manifest["selected_evidence_complete"])
                self.assertEqual(
                    (output / source.name).read_bytes(), source.read_bytes()
                )

    def test_markham_kobe_furst_scale_retains_independent_source(self):
        item, source = self.collect_assessment(
            "KClCO2MarkhamKobeFurstScaleAssessmentTest"
        )
        self.assertEqual(
            item["output"],
            "co2-kcl-markham-kobe1941-furst-scale-assessment.csv",
        )
        self.assertEqual(item["data_rows"], 52)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_markham_kobe1941.csv"),
        )

    def test_mackenzie_bunsen_retains_independent_absolute_source(self):
        item, source = self.collect_assessment(
            "KClCO2Mackenzie1877BunsenAssessmentTest"
        )
        self.assertEqual(
            item["output"],
            "co2-kcl-solubility-mackenzie1877-bunsen-assessment.csv",
        )
        self.assertEqual(item["data_rows"], 13)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_mackenzie1877_nist.csv"),
        )

    def test_mackenzie_water_normalization_retains_both_independent_sources(self):
        item, source = self.collect_assessment(
            "KClCO2MackenzieWaterNormalizedAssessmentTest"
        )
        self.assertEqual(
            item["output"],
            "co2-kcl-mackenzie-water-normalized-assessment.csv",
        )
        self.assertEqual(item["data_rows"], 16)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixtures"],
            [
                self.fixture_digest("co2_kcl_solubility_mackenzie1877_nist.csv"),
                self.fixture_digest("co2_water_bunsen_reference_nist.csv"),
            ],
        )
        provenance = evidence.PROVENANCE_BY_PRODUCER[
            "KClCO2MackenzieWaterNormalizedAssessmentTest"
        ]
        self.assertEqual(
            item["provenance"],
            {"path": provenance, "sha256": evidence.digest(self.root / provenance)},
        )

    def test_cpa_mm_holdout_matrix_retains_sources_and_frozen_role_note(self):
        item, source = self.collect_assessment(
            "ElectrolyteCPAMMCO2BrineHoldoutAssessmentTest"
        )
        self.assertEqual(
            item["output"], "electrolyte-cpa-mm-co2-brine-holdout-assessment.csv"
        )
        self.assertEqual(item["data_rows"], 45)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixtures"],
            [
                self.fixture_digest("co2_kcl_solubility_kamps2007_thermoml.csv"),
                self.fixture_digest(
                    "co2_mixed_brine_solubility_mousavi_chapoy_burgass2024_table_a24.csv"
                ),
                self.fixture_digest("co2_kcl_hydrate_dholabhai1993.csv"),
            ],
        )
        provenance = evidence.PROVENANCE_BY_PRODUCER[
            "ElectrolyteCPAMMCO2BrineHoldoutAssessmentTest"
        ]
        self.assertEqual(
            item["provenance"],
            {"path": provenance, "sha256": evidence.digest(self.root / provenance)},
        )

    def test_cpa_mm_pure_water_reference_retains_all_sources(self):
        item, source = self.collect_assessment(
            "ElectrolyteCPAMMPureWaterReferenceAssessmentTest"
        )
        self.assertEqual(
            item["output"],
            "electrolyte-cpa-mm-pure-water-reference-assessment.csv",
        )
        self.assertEqual(item["data_rows"], 24)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixtures"],
            [
                self.fixture_digest(
                    "co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv"
                ),
                self.fixture_digest("co2_water_nacl_solubility_liu2021.csv"),
                self.fixture_digest("co2_brine_hydrate_dholabhai1993_full.csv"),
            ],
        )
        provenance = evidence.PROVENANCE_BY_PRODUCER[
            "ElectrolyteCPAMMPureWaterReferenceAssessmentTest"
        ]
        self.assertEqual(
            item["provenance"],
            {"path": provenance, "sha256": evidence.digest(self.root / provenance)},
        )

    def test_cpa_mm_kamps_loading_shape_retains_split_and_provenance(self):
        item, source = self.collect_assessment(
            "ElectrolyteCPAMMKampsLoadingShapeAssessmentTest"
        )
        self.assertEqual(
            item["output"],
            "electrolyte-cpa-mm-kamps-loading-shape-assessment.csv",
        )
        self.assertEqual(item["data_rows"], 105)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_kamps2007_thermoml.csv"),
        )
        provenance = evidence.PROVENANCE_BY_PRODUCER[
            "ElectrolyteCPAMMKampsLoadingShapeAssessmentTest"
        ]
        self.assertEqual(
            item["provenance"],
            {"path": provenance, "sha256": evidence.digest(self.root / provenance)},
        )

    def test_cpa_mm_dielectric_rule_assessment_retains_source_and_provenance(self):
        item, source = self.collect_assessment(
            "KClCO2CPAMMDielectricRuleAssessmentTest"
        )
        self.assertEqual(
            item["output"], "co2-kcl-cpa-mm-dielectric-rule-assessment.csv"
        )
        self.assertEqual(item["data_rows"], 77)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_kcl_solubility_mousavi_chapoy_burgass2024.csv"),
        )
        self.assertEqual(
            item["provenance"],
            {
                "path": evidence.PROVENANCE,
                "sha256": evidence.digest(self.root / evidence.PROVENANCE),
            },
        )

    def test_full_family_numerical_failure_retains_all_110_rows(self):
        item, source = self.collect_assessment(
            "CO2BrineHydrateFullFamilyAssessmentTest", failures=1
        )
        self.assertEqual(item["producer_result"]["status"], "failed")
        self.assertEqual(item["data_rows"], 110)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_brine_hydrate_dholabhai1993_full.csv"),
        )

    def test_measured_state_failure_retains_every_pair_without_qualification(self):
        item, source = self.collect_assessment(
            "CO2BrineHydrateMeasuredStateAssessmentTest", failures=1
        )
        self.assertEqual(item["producer_result"]["status"], "failed")
        self.assertEqual(item["data_rows"], 110)
        self.assertEqual(
            (self.output / item["output"]).read_bytes(), source.read_bytes()
        )
        self.assertEqual(
            item["fixture"],
            self.fixture_digest("co2_brine_hydrate_dholabhai1993_full.csv"),
        )

    def test_unselected_leftovers_and_unrelated_files_are_not_uploaded(self):
        self.csv()
        self.report()
        self.write("target/private.csv", "must,not,collect\n")
        manifest, errors = self.collect(set())
        self.assertEqual(errors, [])
        self.assertEqual(list(self.output.iterdir()), [self.output / "manifest.json"])
        self.assertEqual(manifest["selected_assessment_count"], 0)
        self.assertTrue(
            all(
                item["producer_result"]["status"] == "not_selected"
                for item in manifest["assessments"]
            )
        )

    def test_missing_selection_is_not_complete(self):
        self.csv()
        manifest, errors = evidence.collect(self.root, self.output, None, {}, self.sha)
        self.assertEqual(errors, [])
        self.assertFalse(manifest["selection_available"])
        self.assertFalse(manifest["selected_evidence_complete"])
        self.assertFalse((self.output / self.filename).exists())

    def test_passed_test_without_csv_is_packaging_error(self):
        self.report()
        manifest, errors = self.collect()
        self.assertIn("did not produce", errors[0])
        self.assertFalse(manifest["selected_evidence_complete"])

    def test_absent_surefire_is_not_success_even_with_csv(self):
        self.csv()
        manifest, errors = self.collect()
        self.assertEqual(errors, [])
        self.assertEqual(
            manifest["assessments"][0]["producer_result"]["status"], "not_completed"
        )
        self.assertFalse(manifest["selected_evidence_complete"])

    def test_failed_test_retains_output_without_claiming_completion(self):
        self.report(failures=1)
        self.csv()
        manifest, errors = self.collect()
        self.assertEqual(errors, [])
        self.assertTrue((self.output / self.filename).is_file())
        self.assertEqual(
            manifest["assessments"][0]["producer_result"]["status"], "failed"
        )
        self.assertFalse(manifest["selected_evidence_complete"])

    def test_failed_test_without_output_is_explicit_not_a_packaging_failure(self):
        self.report(errors=1)
        manifest, errors = self.collect()
        self.assertEqual(errors, [])
        self.assertFalse(manifest["assessments"][0]["output_present"])
        self.assertFalse(manifest["selected_evidence_complete"])

    def test_skipped_or_zero_tests_are_not_passed(self):
        for counts in ({"skipped": 1}, {"tests": 0}):
            with self.subTest(counts=counts):
                path = self.report(**counts)
                result = evidence.producer_result(
                    path, evidence.PACKAGE + self.producer
                )
                self.assertEqual(result["status"], "not_fully_executed")

    def test_wrong_suite_is_rejected(self):
        path = self.report()
        path.write_text(path.read_text().replace(self.producer, "OtherTest"))
        _, errors = self.collect()
        self.assertIn("identity", errors[0])

    def test_invalid_surefire_counts_are_rejected(self):
        path = self.report(tests=-1)
        with self.assertRaisesRegex(ValueError, "non-negative"):
            evidence.producer_result(path, evidence.PACKAGE + self.producer)

    def test_jvm_properties_are_whitelisted(self):
        path = self.report()
        path.write_text(
            path.read_text().replace(
                "/>",
                "><properties>"
                '<property name="java.version" value="21.0.12"/>'
                '<property name="private.setting" value="not-for-manifest"/>'
                "</properties></testsuite>",
            )
        )
        result = evidence.producer_result(path, evidence.PACKAGE + self.producer)
        self.assertEqual(result["runtime"], {"java.version": "21.0.12"})

    def test_corrupt_xml_is_recorded_and_manifest_survives(self):
        self.write(
            f"{evidence.SUREFIRE_DIR}/TEST-{evidence.PACKAGE}{self.producer}.xml",
            "<not-closed",
        )
        manifest, errors = self.collect()
        self.assertEqual(len(errors), 1)
        self.assertFalse(manifest["selected_evidence_complete"])
        self.assertTrue((self.output / "manifest.json").is_file())

    def test_truncated_csv_is_copied_but_rejected(self):
        self.report()
        self.csv(rows=1)
        _, errors = self.collect()
        self.assertIn("Expected 28 data rows, found 1", errors[0])
        self.assertTrue((self.output / self.filename).is_file())

    def test_invalid_csv_shapes_and_encoding_are_rejected(self):
        for data in (b"", b"a,a\n1,2\n", b"a,b\n1\n", b"a,b\n\xff\n"):
            with self.subTest(data=data):
                path = self.csv()
                path.write_bytes(data)
                with self.assertRaises((ValueError, UnicodeError)):
                    evidence.csv_shape(path)

    def test_symlink_output_is_rejected_without_copying_target(self):
        self.report()
        secret = self.write("not-an-assessment.txt", "private\n")
        link = self.root / "target" / self.filename
        link.parent.mkdir(parents=True, exist_ok=True)
        link.symlink_to(secret)
        _, errors = self.collect()
        self.assertIn("symlink", errors[0])
        self.assertFalse((self.output / self.filename).exists())

    def test_missing_reference_source_is_not_silently_ignored(self):
        self.report()
        self.csv()
        (self.root / evidence.FIXTURE_DIR / self.fixture).unlink()
        _, errors = self.collect()
        self.assertIn("Not a regular evidence file", errors[0])

    def test_existing_bundle_is_never_reused(self):
        self.output.mkdir(parents=True)
        marker = self.output / "prior-evidence.csv"
        marker.write_text("keep this\n")
        with self.assertRaises(FileExistsError):
            self.collect()
        self.assertEqual(marker.read_text(), "keep this\n")

    def test_full_commit_sha_is_required(self):
        with self.assertRaisesRegex(ValueError, "full Git commit"):
            evidence.collect(self.root, self.output, set(), {}, "main")
        self.assertFalse(self.output.exists())

    def test_manifest_never_claims_experimental_accuracy(self):
        self.report()
        self.csv()
        manifest, _ = self.collect()
        self.assertEqual(manifest["qualification"], "not_assessed")
        self.assertNotIn("tolerance", json.dumps(manifest))

    def test_cli_uses_actual_checkout_not_event_sha(self):
        self.report()
        self.csv()
        script = self.root / "devtools/collect_electrolyte_evidence.py"
        script.parent.mkdir()
        shutil.copyfile(Path(evidence.__file__), script)
        selection = self.write("selected.txt", "\n".join(self.selected) + "\n")
        subprocess.run(["git", "init", "-q", str(self.root)], check=True)
        subprocess.run(
            [
                "git",
                "-C",
                str(self.root),
                "-c",
                "user.name=Evidence Test",
                "-c",
                "user.email=evidence@example.invalid",
                "commit",
                "-q",
                "--allow-empty",
                "-m",
                "test checkout",
            ],
            check=True,
        )
        actual = subprocess.check_output(
            ["git", "-C", str(self.root), "rev-parse", "HEAD"], text=True
        ).strip()
        result = subprocess.run(
            [
                sys.executable,
                str(script),
                "--selected-tests",
                str(selection),
                "--shard",
                "6",
            ],
            capture_output=True,
            text=True,
            env=dict(os.environ, GITHUB_SHA="b" * 40),
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        manifest = json.loads((self.output / "manifest.json").read_text())
        self.assertEqual(manifest["checkout_sha"], actual)
        self.assertEqual(manifest["context"]["GITHUB_SHA"], "b" * 40)
        self.assertTrue(manifest["selected_evidence_complete"])


class EvidenceWorkflowContractTest(unittest.TestCase):
    """Keep collection additive, failure-visible and covered by hosted tests."""

    @classmethod
    def setUpClass(cls):
        cls.root = Path(__file__).resolve().parents[2]
        cls.workflow = yaml.safe_load(
            (
                cls.root / ".github/workflows/" "core-run-build-test-and-javadoc.yml"
            ).read_text()
        )

    def test_collector_runs_after_tests_even_on_failure(self):
        steps = self.workflow["jobs"]["test_java_slow"]["steps"]
        by_name = {step.get("name"): step for step in steps}
        run = by_name["Run slow-test shard without JaCoCo"]["run"]
        maven_test = re.search(r"\bmvn(?:\s+-\S+)*\s+test\b", run)
        self.assertIsNotNone(maven_test, "The slow shard must execute Maven tests")
        self.assertLess(run.index("slow-selected-tests.txt"), maven_test.start())
        collector = by_name["Collect electrolyte assessment evidence"]
        self.assertEqual(collector["if"], "always()")
        self.assertIn(
            '--selected-tests "$RUNNER_TEMP/slow-selected-tests.txt"', collector["run"]
        )
        upload = by_name["Retain electrolyte assessment evidence"]
        self.assertEqual(upload["if"], "always()")
        self.assertEqual(upload["with"]["path"], "target/electrolyte-evidence/")
        self.assertEqual(upload["with"]["if-no-files-found"], "error")
        self.assertNotIn("continue-on-error", collector)
        self.assertCountEqual(
            by_name["Retain slow-test reports"]["with"]["path"].splitlines(),
            [
                "neqsim-thermo/target/surefire-reports/",
                "neqsim-process/target/surefire-reports/",
                "neqsim-mcp-server/target/surefire-reports/",
            ],
        )

    @unittest.skipUnless(shutil.which("bash"), "Bash is required for workflow tests")
    def test_slow_shards_discover_tests_from_each_module(self):
        steps = self.workflow["jobs"]["test_java_slow"]["steps"]
        run = next(
            step["run"]
            for step in steps
            if step.get("name") == "Run slow-test shard without JaCoCo"
        )
        discovery = run[: run.index("test_pattern=")].replace(
            "mapfile -t slow_files < <(",
            'slow_files=()\nwhile IFS= read -r file; do slow_files+=("$file"); done < <(',
        )
        expected = set()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for module in ("neqsim-thermo", "neqsim-process", "neqsim-mcp-server"):
                name = module.replace("-", "_") + "Test"
                path = root / module / "src/test/java/neqsim" / (name + ".java")
                path.parent.mkdir(parents=True)
                path.write_text('@Tag("slow")\n')
                expected.add("neqsim." + name)

            selected = []
            for shard in range(2):
                subprocess.run(
                    ["bash", "-c", discovery],
                    cwd=root,
                    env=dict(
                        os.environ,
                        SHARD_INDEX=str(shard),
                        SHARD_COUNT="2",
                        RUNNER_TEMP=tmp,
                    ),
                    check=True,
                    capture_output=True,
                    text=True,
                )
                selected.extend(
                    (root / "slow-selected-tests.txt").read_text().splitlines()
                )
            self.assertCountEqual(selected, expected)

    def test_changes_trigger_full_existing_matrix_and_keep_required_gate(self):
        steps = self.workflow["jobs"]["changes"]["steps"]
        filter_step = next(step for step in steps if step.get("id") == "filter")
        filters = yaml.safe_load(filter_step["with"]["filters"])
        self.assertIn(
            "devtools/collect_electrolyte_evidence.py", filters["other_test_inputs"]
        )
        self.assertIn(
            "devtools/tests/test_collect_electrolyte_evidence.py",
            filters["other_test_inputs"],
        )
        gate = self.workflow["jobs"]["test_java_slow_required"]["steps"][0]
        self.assertEqual(gate["run"], 'test "$SLOW_TEST_RESULT" = success')

    def test_unit_tests_are_in_hosted_devtools_matrix(self):
        workflow = (
            self.root / ".github/workflows/ai-devtools-python-tests.yml"
        ).read_text()
        self.assertIn("devtools/tests/test_collect_electrolyte_evidence.py", workflow)


if __name__ == "__main__":
    unittest.main()
