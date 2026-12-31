#!/usr/bin/env python3
"""Retain allowlisted electrolyte campaign outputs without changing their contents.

This is an evidence-packaging check, not a physical-accuracy qualification. It
records missing, skipped and failed producers explicitly, including on failed
Maven runs. No directory-wide collection or numerical tolerance is introduced.
"""

import argparse
import csv
import hashlib
import io
import json
import os
import platform
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "neqsim.thermodynamicoperations.flashops.saturationops."
SOURCE_DIR = "neqsim-process/src/test/java/neqsim/thermodynamicoperations/flashops/saturationops/"
FIXTURE_DIR = "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
SUREFIRE_DIR = "neqsim-process/target/surefire-reports"
KAMPS_SENSITIVITY_CSV = "co2-kcl-kamps2007-furst-loading-sensitivity-assessment.csv"
NEUTRAL_GAS_PRODUCER = "NeutralGasBrineQualificationAssessmentTest"
METHANE_CANDIDATE_PRODUCER = "MethaneNaClCandidateAssessmentTest"
METHANE_WATER_TEMPERATURE_PRODUCER = "MethaneWaterCpaTemperatureAssessmentTest"
REFERENCE_CORRELATIONS_BY_OUTPUT = {
    "neutral-gas-pure-water-iapws-henry.csv": (
        "neqsim-process/src/main/java/neqsim/thermo/component/IapwsHenryLaw.java"
    ),
    "neutral-gas-pure-water-iapws-henry-summary.csv": (
        "neqsim-process/src/main/java/neqsim/thermo/component/IapwsHenryLaw.java"
    ),
    "methane-water-cpa-temperature-calibration.csv": (
        "neqsim-process/src/main/java/neqsim/thermo/component/IapwsHenryLaw.java"
    ),
    "methane-water-cpa-temperature-calibration-summary.csv": (
        "neqsim-process/src/main/java/neqsim/thermo/component/IapwsHenryLaw.java"
    ),
}
ASSESSMENTS = (
    (
        "CO2KClHydrateAccuracyAssessmentTest",
        "co2-kcl-hydrate-dholabhai1993-assessment.csv",
        28,
        "co2_kcl_hydrate_dholabhai1993.csv",
    ),
    (
        "KClWaterActivityReferenceAssessmentTest",
        "kcl-water-activity-archer-assessment.csv",
        10,
        None,
    ),
    (
        "KClCO2SolubilityReferenceAssessmentTest",
        "kcl-co2-solubility-he-morse1993-assessment.csv",
        26,
        "co2_kcl_solubility_he_morse1993.csv",
    ),
    (
        "CO2BrineSolubilityBurgassTohidi1995AssessmentTest",
        "co2-brine-solubility-burgass-tohidi1995-assessment.csv",
        20,
        "co2_brine_solubility_burgass_tohidi1995.csv",
    ),
    (
        "KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest",
        "co2-kcl-solubility-mousavi-chapoy-burgass2024-assessment.csv",
        26,
        "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
    ),
    (
        "KClCO2MousaviLoadingKernelAssessmentTest",
        "co2-kcl-mousavi-loading-kernel-assessment.csv",
        29,
        "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
    ),
    (
        "ElectrolyteCPAMMMousaviLoadingKernelAssessmentTest",
        "electrolyte-cpa-mm-mousavi-loading-kernel-assessment.csv",
        29,
        "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
    ),
    (
        "KClCO2MousaviFurstLoadingCouplingAssessmentTest",
        "co2-kcl-mousavi-furst-loading-coupling-assessment.csv",
        28,
        "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
    ),
    (
        "CO2ElectrolyteFurstScaleIdentifiabilityAssessmentTest",
        "co2-electrolyte-furst-scale-identifiability-assessment.csv",
        78,
        None,
    ),
    (
        "CO2KClInteractionLayerIsolationAssessmentTest",
        "co2-kcl-interaction-layer-isolation-assessment.csv",
        36,
        "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
    ),
    (
        "KClCO2SourceMatchedSaltEffectAssessmentTest",
        "co2-kcl-source-matched-salt-effect-assessment.csv",
        16,
        (
            "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
            "co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv",
        ),
    ),
    (
        "KClCO2SmoothSaltPairLawAssessmentTest",
        "co2-kcl-smooth-salt-pair-law-assessment.csv",
        44,
        (
            "co2_kcl_solubility_he_morse1993.csv",
            "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
            "co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv",
        ),
    ),
    (
        "KClCO2Kamps2007IndependentTransferAssessmentTest",
        "co2-kcl-kamps2007-independent-transfer-assessment.csv",
        18,
        "co2_kcl_solubility_kamps2007_thermoml.csv",
    ),
    (
        "KClCO2Kamps2007LoadingTrendAssessmentTest",
        "co2-kcl-kamps2007-loading-trend-assessment.csv",
        124,
        "co2_kcl_solubility_kamps2007_thermoml.csv",
    ),
    (
        "KClCO2Kamps2007FurstLoadingSensitivityAssessmentTest",
        KAMPS_SENSITIVITY_CSV,
        146,
        "co2_kcl_solubility_kamps2007_thermoml.csv",
    ),
    (
        "KClCO2MarkhamKobeFurstScaleAssessmentTest",
        "co2-kcl-markham-kobe1941-furst-scale-assessment.csv",
        52,
        "co2_kcl_solubility_markham_kobe1941.csv",
    ),
    (
        "KClCO2Mackenzie1877BunsenAssessmentTest",
        "co2-kcl-solubility-mackenzie1877-bunsen-assessment.csv",
        13,
        "co2_kcl_solubility_mackenzie1877_nist.csv",
    ),
    (
        "KClCO2MackenzieWaterNormalizedAssessmentTest",
        "co2-kcl-mackenzie-water-normalized-assessment.csv",
        16,
        (
            "co2_kcl_solubility_mackenzie1877_nist.csv",
            "co2_water_bunsen_reference_nist.csv",
        ),
    ),
    (
        "ElectrolyteCPAMMCO2BrineHoldoutAssessmentTest",
        "electrolyte-cpa-mm-co2-brine-holdout-assessment.csv",
        45,
        (
            "co2_kcl_solubility_kamps2007_thermoml.csv",
            "co2_mixed_brine_solubility_mousavi_chapoy_burgass2024_table_a24.csv",
            "co2_kcl_hydrate_dholabhai1993.csv",
        ),
    ),
    (
        "ElectrolyteCPAMMKampsLoadingShapeAssessmentTest",
        "electrolyte-cpa-mm-kamps-loading-shape-assessment.csv",
        105,
        "co2_kcl_solubility_kamps2007_thermoml.csv",
    ),
    (
        "ElectrolyteCPAMMPureWaterReferenceAssessmentTest",
        "electrolyte-cpa-mm-pure-water-reference-assessment.csv",
        24,
        (
            "co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv",
            "co2_water_nacl_solubility_liu2021.csv",
            "co2_brine_hydrate_dholabhai1993_full.csv",
        ),
    ),
    (
        "KClCO2CPAMMDielectricRuleAssessmentTest",
        "co2-kcl-cpa-mm-dielectric-rule-assessment.csv",
        77,
        "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
    ),
    (
        "MixedBrineCO2SolubilityMousaviChapoyBurgass2024AssessmentTest",
        "co2-mixed-brine-solubility-mousavi-chapoy-burgass2024-table-a24-assessment.csv",
        18,
        "co2_mixed_brine_solubility_mousavi_chapoy_burgass2024_table_a24.csv",
    ),
    (
        "WaterNaClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest",
        "co2-water-nacl-solubility-mousavi-chapoy-burgass2024-assessment.csv",
        34,
        "co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv",
    ),
    (
        "LowSalinityNaClCO2SolubilityLiu2021AssessmentTest",
        "co2-water-nacl-solubility-liu2021-assessment.csv",
        48,
        "co2_water_nacl_solubility_liu2021.csv",
    ),
    (
        "LowSalinityDivalentBrineCO2SolubilityLiu2021AssessmentTest",
        "co2-water-cacl2-mgcl2-solubility-liu2021-assessment.csv",
        84,
        "co2_water_cacl2_mgcl2_solubility_liu2021.csv",
    ),
    (
        "KClCO2OstwaldReferenceAssessmentTest",
        "kcl-co2-ostwald-yasunishi-yoshida1979-assessment.csv",
        7,
        "co2_kcl_ostwald_yasunishi_yoshida1979.csv",
    ),
    (
        "CO2ChlorideSaltPairCurvatureAssessmentTest",
        "co2-chloride-salt-pair-curvature-assessment.csv",
        7,
        (
            "co2_kcl_solubility_he_morse1993.csv",
            "co2_kcl_ostwald_yasunishi_yoshida1979.csv",
            "co2_water_nacl_solubility_liu2021.csv",
        ),
    ),
    (
        "CO2HeMorseStandardStateAuditTest",
        "co2-he-morse-standard-state-audit.csv",
        6,
        "co2_kcl_solubility_he_morse1993.csv",
    ),
    (
        "CO2BrineHydrateReferenceAssessmentTest",
        "co2-brine-hydrate-reference-assessment.csv",
        12,
        "co2_brine_hydrate_phase_state_burgass2023.csv",
    ),
    (
        "CO2WaterBaselineReferenceAssessmentTest",
        "co2-water-baseline-carroll1991-assessment.csv",
        57,
        "co2_water_carroll1991_evaluation.csv",
    ),
    (
        "CO2SaltPairHelmholtzCompositionAssessmentTest",
        "co2-salt-pair-helmholtz-composition-assessment.csv",
        7,
        None,
    ),
    (
        "CO2SaltPairTemperatureLawAssessmentTest",
        "co2-salt-pair-temperature-law-assessment.csv",
        10,
        (
            "co2_kcl_solubility_he_morse1993.csv",
            "co2_kcl_ostwald_yasunishi_yoshida1979.csv",
        ),
    ),
    (
        "KClCO2SaltPairTransferAssessmentTest",
        "co2-kcl-salt-pair-transfer-assessment.csv",
        13,
        "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
    ),
    (
        "CO2BrineHydrateFullFamilyAssessmentTest",
        "co2-brine-hydrate-dholabhai1993-full-assessment.csv",
        110,
        "co2_brine_hydrate_dholabhai1993_full.csv",
    ),
    (
        "CO2BrineHydrateMeasuredStateAssessmentTest",
        "co2-brine-hydrate-measured-state-assessment.csv",
        110,
        "co2_brine_hydrate_dholabhai1993_full.csv",
    ),
    (
        "PitzerPureWaterFourPhaseReferenceAssessmentTest",
        "pitzer-pure-water-four-phase-reference-assessment.csv",
        7,
        "co2_water_four_phase_q1_melnikov2023.csv",
    ),
    (
        "PitzerPureWaterHydrateCurveAssessmentTest",
        "pitzer-pure-water-hydrate-curve-assessment.csv",
        10,
        "co2_water_hydrate_semenov2022.csv",
    ),
    (
        "PitzerKClHydrateDomainAssessmentTest",
        "pitzer-kcl-hydrate-domain-assessment.csv",
        8,
        "co2_kcl_hydrate_dholabhai1993.csv",
    ),
    (
        "PitzerKClLatrach2025TransferAssessmentTest",
        "pitzer-kcl-latrach2025-transfer-assessment.csv",
        105,
        (
            "co2_kcl_solubility_kamps2007_thermoml.csv",
            "co2_kcl_solubility_mousavi_chapoy_burgass2024.csv",
            "co2_mixed_brine_solubility_mousavi_chapoy_burgass2024_table_a24.csv",
            "co2_kcl_hydrate_dholabhai1993.csv",
            "co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv",
            "co2_water_cacl2_mgcl2_solubility_liu2021.csv",
        ),
    ),
    (
        "PitzerCo2PureWaterPressureAssessmentTest",
        "pitzer-co2-guo2014-pure-water-pressure-holdout.csv",
        8,
        "co2_water_solubility_guo2014.csv",
    ),
    (
        "PitzerCo2PureWaterPressureAssessmentTest",
        "pitzer-co2-guo2014-pure-water-pressure-holdout-summary.csv",
        1,
        "co2_water_solubility_guo2014.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-h2-elegancy2019.csv",
        9,
        "h2_nacl_solubility_elegancy2019.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-h2-elegancy2019-summary.csv",
        1,
        "h2_nacl_solubility_elegancy2019.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "h2-wolff2026-pure-water-pressure-scenario.csv",
        28,
        "h2_water_nacl_wolff2026.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "h2-wolff2026-pure-water-pressure-scenario-summary.csv",
        2,
        "h2_water_nacl_wolff2026.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "pitzer-h2-wolff2026-pure-water-pressure-scenario.csv",
        12,
        "h2_water_nacl_wolff2026.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "pitzer-h2-wolff2026-pure-water-pressure-scenario-summary.csv",
        1,
        "h2_water_nacl_wolff2026.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-nacl-morrison-billett1952.csv",
        7,
        "h2_ch4_nacl_salt_effect_morrison_billett1952.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-nacl-morrison-billett1952-summary.csv",
        2,
        "h2_ch4_nacl_salt_effect_morrison_billett1952.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-ch4-eucken-hertzberg1950.csv",
        7,
        "ch4_nacl_ostwald_eucken_hertzberg1950.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-ch4-eucken-hertzberg1950-summary.csv",
        1,
        "ch4_nacl_ostwald_eucken_hertzberg1950.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-pure-water-iapws-henry.csv",
        28,
        None,
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-pure-water-iapws-henry-summary.csv",
        4,
        None,
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-pressure-controls.csv",
        92,
        (
            "gas_water_pressure_controls.csv",
            "h2_nacl_solubility_elegancy2019.csv",
        ),
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "neutral-gas-pressure-controls-summary.csv",
        9,
        (
            "gas_water_pressure_controls.csv",
            "h2_nacl_solubility_elegancy2019.csv",
        ),
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "pitzer-gas-pressure-controls.csv",
        40,
        (
            "gas_water_pressure_controls.csv",
            "h2_nacl_solubility_elegancy2019.csv",
        ),
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "pitzer-gas-pressure-controls-summary.csv",
        4,
        (
            "gas_water_pressure_controls.csv",
            "h2_nacl_solubility_elegancy2019.csv",
        ),
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "methane-nacl-mcgee1981-holdout.csv",
        60,
        "ch4_nacl_solubility_mcgee1981.csv",
    ),
    (
        NEUTRAL_GAS_PRODUCER,
        "methane-nacl-mcgee1981-holdout-summary.csv",
        4,
        "ch4_nacl_solubility_mcgee1981.csv",
    ),
    (
        METHANE_WATER_TEMPERATURE_PRODUCER,
        "methane-water-cpa-temperature-calibration.csv",
        14,
        None,
    ),
    (
        METHANE_WATER_TEMPERATURE_PRODUCER,
        "methane-water-cpa-temperature-calibration-summary.csv",
        2,
        None,
    ),
    (
        METHANE_WATER_TEMPERATURE_PRODUCER,
        "methane-water-cpa-temperature-mcgee1981-holdout.csv",
        60,
        "ch4_nacl_solubility_mcgee1981.csv",
    ),
    (
        METHANE_WATER_TEMPERATURE_PRODUCER,
        "methane-water-cpa-temperature-mcgee1981-holdout-summary.csv",
        4,
        "ch4_nacl_solubility_mcgee1981.csv",
    ),
    (
        METHANE_WATER_TEMPERATURE_PRODUCER,
        "methane-water-cpa-temperature-ou2015-holdout.csv",
        478,
        "ch4_water_solubility_ou2015.csv",
    ),
    (
        METHANE_WATER_TEMPERATURE_PRODUCER,
        "methane-water-cpa-temperature-ou2015-holdout-summary.csv",
        2,
        "ch4_water_solubility_ou2015.csv",
    ),
    (
        METHANE_CANDIDATE_PRODUCER,
        "methane-nacl-candidate-morrison-billett1952.csv",
        4,
        "h2_ch4_nacl_salt_effect_morrison_billett1952.csv",
    ),
    (
        METHANE_CANDIDATE_PRODUCER,
        "methane-nacl-candidate-morrison-billett1952-summary.csv",
        1,
        "h2_ch4_nacl_salt_effect_morrison_billett1952.csv",
    ),
    (
        METHANE_CANDIDATE_PRODUCER,
        "methane-nacl-candidate-eucken-hertzberg1950.csv",
        7,
        "ch4_nacl_ostwald_eucken_hertzberg1950.csv",
    ),
    (
        METHANE_CANDIDATE_PRODUCER,
        "methane-nacl-candidate-eucken-hertzberg1950-summary.csv",
        1,
        "ch4_nacl_ostwald_eucken_hertzberg1950.csv",
    ),
)
PROVENANCE = "docs/thermo/co2_kcl_interaction_provenance.md"
PROVENANCE_BY_PRODUCER = {
    NEUTRAL_GAS_PRODUCER: (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "neutral_gas_brine_qualification.md"
    ),
    METHANE_CANDIDATE_PRODUCER: (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "neutral_gas_brine_qualification.md"
    ),
    METHANE_WATER_TEMPERATURE_PRODUCER: (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "neutral_gas_brine_qualification.md"
    ),
    "PitzerPureWaterFourPhaseReferenceAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "co2_water_four_phase_q1_melnikov2023.md"
    ),
    "PitzerPureWaterHydrateCurveAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "co2_water_hydrate_semenov2022.md"
    ),
    "PitzerKClHydrateDomainAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "co2_kcl_hydrate_dholabhai1993.md"
    ),
    "PitzerKClLatrach2025TransferAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "pitzer_kcl_latrach2025_transfer_matrix.md"
    ),
    "PitzerCo2PureWaterPressureAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "co2_water_guo2014_pressure_holdout.md"
    ),
    "ElectrolyteCPAMMMousaviLoadingKernelAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "electrolyte_cpa_mm_mousavi_loading_kernel_matrix.md"
    ),
    "KClCO2MackenzieWaterNormalizedAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "co2_water_bunsen_reference_nist.md"
    ),
    "ElectrolyteCPAMMCO2BrineHoldoutAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "electrolyte_cpa_mm_co2_brine_holdout_matrix.md"
    ),
    "ElectrolyteCPAMMKampsLoadingShapeAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "electrolyte_cpa_mm_kamps_loading_shape_matrix.md"
    ),
    "ElectrolyteCPAMMPureWaterReferenceAssessmentTest": (
        "neqsim-process/src/test/resources/data/chemistry_benchmarks/"
        "electrolyte_cpa_mm_pure_water_reference_matrix.md"
    ),
}


def digest(path):
    """Hash one regular, non-symlink file without interpreting its data."""
    if path.is_symlink() or not path.is_file():
        raise ValueError(f"Not a regular evidence file: {path}")
    return hashlib.sha256(path.read_bytes()).hexdigest()


def csv_shape(path):
    """Read structural metadata only; preserve NaN/not-applicable fields."""
    rows = list(csv.reader(io.StringIO(path.read_bytes().decode("utf-8-sig"))))
    if not rows or not rows[0] or any(not name for name in rows[0]):
        raise ValueError("CSV header is missing or empty")
    if len(set(rows[0])) != len(rows[0]):
        raise ValueError("CSV has duplicate column names")
    if any(len(row) != len(rows[0]) for row in rows[1:]):
        raise ValueError("CSV row width differs from its header")
    return {"columns": rows[0], "data_rows": len(rows) - 1}


def check_kamps_reciprocal_fits(path):
    """Require one fit in each calibration direction in the retained Kamps CSV."""
    with path.open(encoding="utf-8-sig", newline="") as stream:
        fits = sorted(
            (row["calibration_family"], row["holdout_family"])
            for row in csv.DictReader(stream)
            if row["record_type"] == "LOADING_COUPLING_FIT"
        )
    if fits != [("HIGH", "LOW"), ("LOW", "HIGH")]:
        raise ValueError(
            "Expected one Kamps reciprocal fit per direction (LOW to HIGH and HIGH to LOW)"
        )


def producer_result(path, class_name):
    """Read the exact Surefire suite, never infer success from a CSV alone."""
    if path.is_symlink():
        raise ValueError("Surefire report is a symlink")
    if not path.is_file():
        return {"status": "not_completed"}
    suite = ET.parse(path).getroot()
    if suite.tag != "testsuite" or suite.get("name") != class_name:
        raise ValueError("Surefire suite identity does not match producer")
    counts = {
        key: int(suite.attrib[key])
        for key in ("tests", "failures", "errors", "skipped")
    }
    if any(value < 0 for value in counts.values()):
        raise ValueError("Surefire counts must be non-negative")
    if counts["failures"] or counts["errors"]:
        status = "failed"
    elif counts["tests"] == 0 or counts["skipped"]:
        status = "not_fully_executed"
    else:
        status = "passed"
    runtime = {
        item.get("name"): item.get("value")
        for item in suite.findall("./properties/property")
        if item.get("name")
        in ("java.version", "java.vendor", "java.vm.name", "os.name")
    }
    return dict(counts, status=status, runtime=runtime)


def collect(root, output, selected, context, checkout_sha):
    """Create one new shard bundle and return its manifest and packaging errors."""
    if not re.fullmatch(r"[0-9a-f]{40}", checkout_sha):
        raise ValueError("Actual checkout SHA must be a full Git commit SHA")
    # Never reuse a previous bundle: stale evidence must not survive a rerun.
    output.mkdir(parents=True, exist_ok=False)
    errors = []
    manifest = {
        "schema_version": 1,
        "checkout_sha": checkout_sha,
        "context": context,
        "collector_python": platform.python_version(),
        "selection_available": selected is not None,
        "selected_test_classes": sorted(selected) if selected is not None else None,
        "qualification": "not_assessed",
        "assessments": [],
    }
    for producer, filename, expected_rows, fixture in ASSESSMENTS:
        class_name = PACKAGE + producer
        entry = {
            "producer": class_name,
            "output": filename,
            "expected_data_rows": expected_rows,
            "selected": None if selected is None else class_name in selected,
            "output_present": False,
        }
        manifest["assessments"].append(entry)
        if selected is None or class_name not in selected:
            entry["producer_result"] = {
                "status": "selection_unknown" if selected is None else "not_selected"
            }
            # Ignore leftover outputs and reports from tests not in this shard.
            continue
        try:
            xml_path = root / SUREFIRE_DIR / ("TEST-" + class_name + ".xml")
            entry["producer_result"] = producer_result(xml_path, class_name)
            if xml_path.is_file():
                entry["surefire_sha256"] = digest(xml_path)
            source = SOURCE_DIR + producer + ".java"
            entry["producer_source"] = {"path": source, "sha256": digest(root / source)}
            provenance = PROVENANCE_BY_PRODUCER.get(producer, PROVENANCE)
            entry["provenance"] = {
                "path": provenance,
                "sha256": digest(root / provenance),
            }
            if isinstance(fixture, tuple):
                entry["fixtures"] = [
                    {
                        "path": FIXTURE_DIR + name,
                        "sha256": digest(root / FIXTURE_DIR / name),
                    }
                    for name in fixture
                ]
            elif fixture:
                fixture_path = FIXTURE_DIR + fixture
                entry["fixture"] = {
                    "path": fixture_path,
                    "sha256": digest(root / fixture_path),
                }
            elif filename in REFERENCE_CORRELATIONS_BY_OUTPUT:
                correlation = REFERENCE_CORRELATIONS_BY_OUTPUT[filename]
                entry["fixture"] = {
                    "path": correlation,
                    "basis": "production reference correlation",
                    "sha256": digest(root / correlation),
                }
            else:
                entry["fixture"] = {"path": source, "basis": "inline reference values"}
            report = root / "target" / filename
            if report.is_symlink():
                raise ValueError("Assessment output is a symlink")
            if report.is_file():
                # Copy before structural validation to retain malformed/partial
                # output on failed runs too. Never rewrite its values or header.
                shutil.copyfile(report, output / filename)
                entry.update(
                    output_present=True,
                    sha256=digest(report),
                    size_bytes=report.stat().st_size,
                )
                entry.update(csv_shape(report))
                if entry["data_rows"] != expected_rows:
                    raise ValueError(
                        "Expected {} data rows, found {}".format(
                            expected_rows, entry["data_rows"]
                        )
                    )
                if filename == KAMPS_SENSITIVITY_CSV:
                    check_kamps_reciprocal_fits(report)
            elif entry["producer_result"]["status"] == "passed":
                raise ValueError("Passed assessment did not produce its CSV")
        except (
            ValueError,
            OSError,
            UnicodeError,
            csv.Error,
            ET.ParseError,
            KeyError,
        ) as exc:
            entry["packaging_error"] = str(exc)
            errors.append(f"{producer}: {exc}")

    selected_entries = [entry for entry in manifest["assessments"] if entry["selected"]]
    manifest["selected_evidence_complete"] = selected is not None and all(
        entry.get("producer_result", {}).get("status") == "passed"
        and entry["output_present"]
        and "packaging_error" not in entry
        for entry in selected_entries
    )
    manifest["selected_assessment_count"] = len(selected_entries)
    manifest["packaging_errors"] = errors
    (output / "manifest.json").write_text(
        json.dumps(manifest, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )
    return manifest, errors


def main():
    """Collect only fixed campaign outputs from the current checked-out repository."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--selected-tests", type=Path, required=True)
    parser.add_argument("--shard", required=True)
    args = parser.parse_args()
    root = Path(__file__).resolve().parent.parent
    checkout_sha = subprocess.check_output(
        ["git", "rev-parse", "HEAD"], cwd=root, text=True
    ).strip()
    selected = (
        set(args.selected_tests.read_text(encoding="utf-8").splitlines())
        if args.selected_tests.is_file()
        else None
    )
    context = {
        key: os.environ.get(key)
        for key in (
            "GITHUB_REPOSITORY",
            "GITHUB_SHA",
            "GITHUB_EVENT_NAME",
            "GITHUB_REF",
            "GITHUB_RUN_ID",
            "GITHUB_RUN_ATTEMPT",
            "GITHUB_JOB",
            "JAVA_HOME",
            "NEQSIM_PR_HEAD_SHA",
        )
    }
    context["shard"] = args.shard
    try:
        _, errors = collect(
            root, root / "target/electrolyte-evidence", selected, context, checkout_sha
        )
    except (ValueError, OSError) as exc:
        print(f"Evidence collection failed: {exc}", file=sys.stderr)
        return 1
    for error in errors:
        print(error, file=sys.stderr)
    return 1 if errors else 0


if __name__ == "__main__":
    raise SystemExit(main())
