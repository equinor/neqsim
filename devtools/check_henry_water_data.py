#!/usr/bin/env python3
"""Audit Henry data provenance and conversion; optionally verify Sander's source ZIP.

Usage: python3 devtools/check_henry_water_data.py [henry_5.0.0_f90.zip]
The optional archive is obtained from https://www.henrys-law.org/henry/download.html.
No network access or third-party Python package is required by this checker.
"""

import csv
import json
import math
import re
import sys
import zipfile
from pathlib import Path


def inherited(row, defaults, key):
    """Return a row-specific provenance field or its manifest default."""
    return row.get(key, defaults.get(key))


def main():
    """Check all compiled rows and every selected source value."""
    root = Path(__file__).resolve().parents[1]
    data = root / "neqsim-process/src/main/resources/data"
    rows = list(csv.DictReader((data / "COMP.csv").open(encoding="utf-8")))
    manifest = json.loads((data / "HenryWaterSource.json").read_text())
    selected = {row["name"]: row for row in manifest["rows"]}
    assert len(selected) == len(manifest["rows"]), "Duplicate selected component"
    reference_manifest = json.loads(
        (data / "HenryWaterReferencePoints.json").read_text()
    )
    reference_points = {row["name"]: row for row in reference_manifest["rows"]}
    assert len(reference_points) == len(
        reference_manifest["rows"]
    ), "Duplicate reference-point component"
    assert len({row["cas"] for row in reference_points.values()}) == len(
        reference_points
    ), "Duplicate reference-point CAS"
    coverage = {
        row["name"]: row
        for row in csv.DictReader(
            (data / "HenryWaterCoverage.csv").open(encoding="utf-8")
        )
    }
    disposition_manifest = json.loads(
        (data / "HenryWaterCandidateDispositions.json").read_text()
    )
    dispositions = {row["name"]: row for row in disposition_manifest["rows"]}
    assert len(dispositions) == len(
        disposition_manifest["rows"]
    ), "Duplicate candidate disposition component"
    estimate_manifest = json.loads(
        (data / "HenryWaterEstimateDispositions.json").read_text()
    )
    estimate_dispositions = {row["name"]: row for row in estimate_manifest["rows"]}
    assert len(estimate_dispositions) == len(
        estimate_manifest["rows"]
    ), "Duplicate estimate/other disposition component"
    unmatched_manifest = json.loads(
        (data / "HenryWaterUnmatchedDispositions.json").read_text()
    )
    unmatched_dispositions = {row["name"]: row for row in unmatched_manifest["rows"]}
    assert len(unmatched_dispositions) == len(
        unmatched_manifest["rows"]
    ), "Duplicate unmatched-identity disposition component"
    source_lines = None
    if len(sys.argv) > 1:
        with zipfile.ZipFile(sys.argv[1]) as archive:
            source_lines = archive.read("Hsbp.f90").decode().splitlines()
    found = set()
    for row in rows:
        name = row["NAME"]
        parameters = [float(row[f"HenryCoef{i}"]) for i in range(1, 5)]
        if name not in selected:
            assert parameters == [0.0] * 4, f"Unattributed Henry row: {name}"
            continue
        found.add(name)
        provenance = selected[name]
        assert float(row["IONICCHARGE"]) == 0.0, f"Neutral data on ion: {name}"
        assert row["CASnumber"] == provenance["cas"], name
        kh = provenance["Hsbp_mol_kg_atm"]
        slope = provenance["B_K"]
        assert kh > 0.0 and math.isfinite(kh) and math.isfinite(slope), name
        expected = [math.log(1.01325 / kh / 1.802) + slope / 298.15, -slope, 0.0, 0.0]
        assert all(
            math.isclose(a, b, rel_tol=1e-12, abs_tol=1e-12)
            for a, b in zip(parameters, expected)
        ), name
        if source_lines is not None:
            cas = provenance["cas"].replace("-", "_")
            pattern = re.compile(
                r"Hsbp_+" + cas + r"\s*=\s*([\d.E+\-]+)"
                r" \* EXP\(\s*([\d.\-]+).*type: L, ref: (\S+)"
            )
            matches = [pattern.match(line) for line in source_lines]
            assert any(
                match
                and float(match[1]) == kh
                and float(match[2]) == slope
                and match[3] == provenance["reference"]
                for match in matches
            ), name
    assert found == set(selected), "Manifest contains absent database components"
    component_rows = {row["NAME"]: row for row in rows}
    assert set(coverage) == set(component_rows), "Coverage component inventory mismatch"
    for name, component in component_rows.items():
        assert (
            coverage[name]["CAS"] == component["CASnumber"]
        ), f"Coverage identity mismatch: {name}"
    expected_disposition_groups = {
        "held_reactive_amine_joint_model_requalification": {
            "MDEA",
            "DEA",
            "MEA",
            "Piperazine",
        },
        "held_acid_base_intrinsic_definition_review": {
            "acetic acid",
            "formic acid",
            "ammonia",
            "HNO2",
            "HCN",
        },
        "held_reactive_hydrolysis_speciation_review": {
            "chlorine",
            "SO2",
            "NO2",
            "N2O3",
            "N2O4",
        },
        "held_reactive_uptake_definition_review": {
            "CH2O",
            "C2H4O",
            "H2O2",
        },
        "held_solvent_role_mixed_solvent_validation": {
            "MEG",
            "MEGPVTsim18",
            "MEGPVTsim19",
            "PG",
        },
        "held_spin_isomer_specific_identity_data": {
            "para-hydrogen",
            "ortho-hydrogen",
        },
    }
    expected_dispositions = set().union(*expected_disposition_groups.values())
    assert (
        set(dispositions) == expected_dispositions
    ), "Candidate disposition inventory mismatch"
    assert disposition_manifest["status"] == ("fail_closed_research_disposition")
    assert disposition_manifest["solvent"] == "water"
    assert disposition_manifest["compilation_license"] == "CC BY 4.0"
    assert disposition_manifest["admission_rule"].strip()
    assert disposition_manifest["uncertainty_and_range_rule"].strip()
    for status, names in expected_disposition_groups.items():
        for name in names:
            disposition = dispositions[name]
            component = component_rows[name]
            assert (
                name not in selected
            ), f"Candidate unexpectedly dispatched as correlation: {name}"
            assert (
                name not in reference_points
            ), f"Candidate unexpectedly dispatched as reference point: {name}"
            assert coverage[name]["status"] == status, name
            assert disposition["coverage_status"] == status, name
            assert disposition["cas"] == component["CASnumber"], name
            assert disposition["source_record_url"] == (
                "https://www.henrys-law.org/henry/casrn/" + disposition["cas"]
            ), name
            assert disposition["source_types"] == (
                coverage[name]["Sander_source_types"]
            ), name
            if source_lines is not None:
                cas = disposition["cas"].replace("-", "_")
                pattern = re.compile(r"Hsbp_+" + cas + r"\s*=.*type: (\S+),")
                source_types = {
                    match[1]
                    for line in source_lines
                    for match in [pattern.match(line)]
                    if match
                }
                assert (
                    " ".join(sorted(source_types)) == disposition["source_types"]
                ), name
            for field in (
                "boundary",
                "identity_basis",
                "definition_assessment",
                "required_evidence",
            ):
                assert disposition[field].strip(), f"Missing candidate {field}: {name}"
    for alias_name in ("MEGPVTsim18", "MEGPVTsim19"):
        assert dispositions[alias_name]["alias_of"] == "MEG", alias_name
        assert component_rows[alias_name]["CASnumber"] == (
            component_rows["MEG"]["CASnumber"]
        ), alias_name
    estimate_names = {
        name
        for name, row in coverage.items()
        if row["status"] == "estimate_or_other_source_requires_review"
    }
    assert len(estimate_names) == 140, "Estimate/other coverage count changed"
    assert (
        set(estimate_dispositions) == estimate_names
    ), "Estimate/other disposition inventory mismatch"
    assert estimate_manifest["status"] == (
        "fail_closed_estimate_or_other_source_disposition"
    )
    assert estimate_manifest["solvent"] == "water"
    assert estimate_manifest["compilation_license"] == "CC BY 4.0"
    for field in (
        "original_reference_rights",
        "source_type_notice",
        "identity_rule",
        "admission_rule",
        "uncertainty_and_range_rule",
    ):
        assert estimate_manifest[
            field
        ].strip(), f"Missing estimate/other manifest {field}"

    expected_estimate_groups = {
        # glycerol carries its own identity (CAS 56-81-5) since issue #4069.
        "solvent_role_polyol_nonempirical": {"TEG", "DEG", "glycerol"},
        "reactive_inorganic_or_acid_speciation": {
            "hydrochloric acid",
            "sulfuric acid",
            "nitric acid",
            "N2O5",
            "NHÃ¢â€šâ€šOH",
            "NÃ¢â€šâ€šHÃ¢â€šâ€ž",
            "S",
            "SO3",
            "NH2OH",
            "N2H4",
            "HNO3",
            "H2SO4",
        },
    }
    classified_estimates = set().union(*expected_estimate_groups.values())
    expected_estimate_groups["unqualified_hydrocarbon_source_inventory"] = (
        estimate_names - classified_estimates
    )
    assert {group: len(names) for group, names in expected_estimate_groups.items()} == {
        "solvent_role_polyol_nonempirical": 3,
        "reactive_inorganic_or_acid_speciation": 12,
        "unqualified_hydrocarbon_source_inventory": 125,
    }
    boundary_definitions = estimate_manifest["boundary_definitions"]
    assert set(boundary_definitions) == set(
        expected_estimate_groups
    ), "Estimate/other boundary definition mismatch"
    for boundary, definition in boundary_definitions.items():
        for field in ("definition_assessment", "required_evidence"):
            assert definition[field].strip(), f"Missing {boundary} boundary {field}"

    forbidden_estimate_fields = {
        "Hsbp_mol_kg_atm",
        "B_K",
        "reference_value",
        "temperature_K",
        "pressure_Pa",
        "valid_temperature_range",
    }
    for boundary, names in expected_estimate_groups.items():
        for name in names:
            disposition = estimate_dispositions[name]
            component = component_rows[name]
            assert (
                name not in selected
            ), f"Estimate unexpectedly dispatched as correlation: {name}"
            assert (
                name not in reference_points
            ), f"Estimate unexpectedly dispatched as reference point: {name}"
            assert (
                name not in dispositions
            ), f"Estimate duplicated in candidate dispositions: {name}"
            assert float(component["IONICCHARGE"]) == 0.0, name
            assert disposition["coverage_status"] == (
                "estimate_or_other_source_requires_review"
            ), name
            assert disposition["boundary"] == boundary, name
            assert disposition["cas"] == component["CASnumber"], name
            assert disposition["formula"] == component["FORMULA"], name
            assert disposition["inchikey"] == component["InChIKey"], name
            assert disposition["source_record_url"] == (
                "https://www.henrys-law.org/henry/casrn/" + disposition["cas"]
            ), name
            assert disposition["source_types"] == (
                coverage[name]["Sander_source_types"]
            ), name
            if source_lines is not None:
                cas = disposition["cas"].replace("-", "_")
                pattern = re.compile(r"Hsbp_+" + cas + r"\s*=.*type: (\S+),")
                source_types = {
                    match[1]
                    for line in source_lines
                    for match in [pattern.match(line)]
                    if match
                }
                assert (
                    " ".join(sorted(source_types)) == disposition["source_types"]
                ), name
            assert not forbidden_estimate_fields.intersection(
                disposition
            ), f"Numerical estimate field admitted: {name}"

    expected_estimate_aliases = {
        "H2SO4": "sulfuric acid",
        "HNO3": "nitric acid",
        "NHÃ¢â€šâ€šOH": "NH2OH",
        "NÃ¢â€šâ€šHÃ¢â€šâ€ž": "N2H4",
    }
    actual_estimate_aliases = {
        name: row["alias_of"]
        for name, row in estimate_dispositions.items()
        if "alias_of" in row
    }
    assert actual_estimate_aliases == expected_estimate_aliases
    for alias_name, canonical_name in expected_estimate_aliases.items():
        alias_row = component_rows[alias_name]
        canonical_row = component_rows[canonical_name]
        for field in ("CASnumber", "FORMULA", "InChIKey"):
            assert (
                alias_row[field] == canonical_row[field]
            ), f"Estimate alias identity mismatch: {alias_name}"
    assert component_rows["glycerol"]["CASnumber"] == "56-81-5"
    assert component_rows["glycerol"]["CASnumber"] != component_rows["TEG"]["CASnumber"]
    for name in expected_estimate_groups["reactive_inorganic_or_acid_speciation"]:
        assert estimate_dispositions[name]["species_risk"].strip(), name

    unmatched_names = {
        name
        for name, row in coverage.items()
        if row["status"] == "no_exact_CAS_match_in_source_archive"
    }
    assert len(unmatched_names) == 48, "Unmatched-identity coverage count changed"
    assert (
        set(unmatched_dispositions) == unmatched_names
    ), "Unmatched-identity disposition inventory mismatch"
    assert unmatched_manifest["status"] == (
        "fail_closed_unmatched_identity_disposition"
    )
    assert unmatched_manifest["solvent"] == "water"
    assert unmatched_manifest["compilation_license"] == "CC BY 4.0"
    for field in (
        "original_reference_rights",
        "archive_match_rule",
        "admission_rule",
        "uncertainty_and_range_rule",
    ):
        assert unmatched_manifest[
            field
        ].strip(), f"Missing unmatched-identity manifest {field}"

    expected_unmatched_groups = {
        "water_phase_or_mixture_not_solute": {"ice", "seawater"},
        "placeholder_or_undefined_pseudocomponent": {
            "default",
            "1.3-dDM-cyC5",
            "nC17-cy-C5",
            "asphaltene",
        },
        "reactive_amine_or_model_species": {"H+PZCOO-"},
        "salt_or_reactive_inorganic_not_neutral_molecular_solute": {
            "CaCO3",
            "NaCl",
            "CaCl2",
            "NH4NO3",
            "NH4HSO4",
            "NH2SO3H",
            "NaHSO4",
        },
        "sulfur_allotrope_condensed_species": {"S8", "sulfur(S8)"},
    }
    classified_unmatched = set().union(*expected_unmatched_groups.values())
    expected_unmatched_groups["identified_hydrocarbon_no_archive_record"] = (
        unmatched_names - classified_unmatched
    )
    assert {
        group: len(names) for group, names in expected_unmatched_groups.items()
    } == {
        "identified_hydrocarbon_no_archive_record": 32,
        "water_phase_or_mixture_not_solute": 2,
        "placeholder_or_undefined_pseudocomponent": 4,
        "reactive_amine_or_model_species": 1,
        "salt_or_reactive_inorganic_not_neutral_molecular_solute": 7,
        "sulfur_allotrope_condensed_species": 2,
    }
    boundary_definitions = unmatched_manifest["boundary_definitions"]
    assert set(boundary_definitions) == set(
        expected_unmatched_groups
    ), "Unmatched-identity boundary definition mismatch"
    for boundary, definition in boundary_definitions.items():
        for field in ("definition_assessment", "required_evidence"):
            assert definition[field].strip(), f"Missing {boundary} boundary {field}"

    forbidden_unmatched_fields = {
        "Hsbp_mol_kg_atm",
        "B_K",
        "reference_value",
        "temperature_K",
        "pressure_Pa",
        "valid_temperature_range",
    }
    for boundary, names in expected_unmatched_groups.items():
        for name in names:
            disposition = unmatched_dispositions[name]
            component = component_rows[name]
            assert (
                name not in selected
            ), f"Unmatched identity unexpectedly dispatched: {name}"
            assert (
                name not in reference_points
            ), f"Unmatched identity admitted as reference point: {name}"
            assert (
                name not in dispositions
            ), f"Unmatched identity duplicated in candidate dispositions: {name}"
            assert (
                name not in estimate_dispositions
            ), f"Unmatched identity duplicated in estimate dispositions: {name}"
            assert disposition["coverage_status"] == (
                "no_exact_CAS_match_in_source_archive"
            ), name
            assert disposition["archive_lookup"] == (
                "no_exact_CAS_match_in_source_archive"
            ), name
            if source_lines is not None:
                cas = disposition["cas"].replace("-", "_")
                pattern = re.compile(r"Hsbp_+" + re.escape(cas) + r"\s*=")
                assert not any(
                    pattern.match(line) for line in source_lines
                ), f"Exact-CAS source record incorrectly classified as unmatched: {name}"
            assert disposition["boundary"] == boundary, name
            assert disposition["cas"] == component["CASnumber"], name
            assert disposition["formula"] == component["FORMULA"], name
            assert disposition["inchikey"] == component["InChIKey"], name
            assert disposition["component_type"] == component["COMPTYPE"], name
            assert float(disposition["ionic_charge"]) == float(
                component["IONICCHARGE"]
            ), name
            assert (
                disposition["source_types"]
                == (coverage[name]["Sander_source_types"])
                == ""
            ), name
            assert disposition["identity_assessment"].strip(), name
            assert not forbidden_unmatched_fields.intersection(
                disposition
            ), f"Numerical unmatched field admitted: {name}"

    for name in expected_unmatched_groups["identified_hydrocarbon_no_archive_record"]:
        component = component_rows[name]
        assert component["COMPTYPE"] in {"HC", "GEN"}, name
        assert component["CASnumber"] != "0-0-0-0", name
        assert component["FORMULA"].startswith("C"), name
    for name in expected_unmatched_groups["water_phase_or_mixture_not_solute"]:
        assert component_rows[name]["CASnumber"] == "7732-18-5", name
    for name in ("default", "1.3-dDM-cyC5", "nC17-cy-C5"):
        assert component_rows[name]["CASnumber"] == "0-0-0-0", name
    assert unmatched_dispositions["asphaltene"]["identity_assessment"].strip()
    assert unmatched_dispositions["H+PZCOO-"]["identity_assessment"].strip()
    assert unmatched_dispositions["NH2SO3H"]["identity_assessment"].strip()
    assert component_rows["sulfur(S8)"]["CASnumber"] == (
        component_rows["S8"]["CASnumber"]
    )
    assert component_rows["sulfur(S8)"]["InChIKey"] == (
        component_rows["S8"]["InChIKey"]
    )
    assert unmatched_dispositions["sulfur(S8)"]["identity_relation"].strip()

    reviewed_correlations = {"n-pentane", "i-pentane", "mercury"}
    for name in reviewed_correlations:
        provenance = selected[name]
        component = component_rows[name]
        assert float(component["IONICCHARGE"]) == 0.0, name
        assert component["CASnumber"] == provenance["cas"], name
        assert component["InChIKey"] == provenance["source_inchikey"], name
        assert provenance["solvent"] == "water", name
        assert provenance["henry_definition"] == (
            "neutral molecular Hsbp = molality / partial pressure"
        ), name
        for field in (
            "identity_match_basis",
            "original_reference",
            "original_reference_access",
            "original_reference_rights",
            "uncertainty",
            "selection_rationale",
            "temperature_scope",
        ):
            assert provenance[field].strip(), f"Missing {field}: {name}"
        assert coverage[name]["status"] == (
            "imported_local_temperature_expression"
        ), name
        if source_lines is not None:
            cas_marker = f"! casrn:    {provenance['cas']}"
            source_index = source_lines.index(cas_marker)
            identity_block = source_lines[source_index : source_index + 3]
            assert any(
                provenance["source_inchikey"] in line for line in identity_block
            ), name
    aliases = {
        name: provenance["alias_of"]
        for name, provenance in selected.items()
        if "alias_of" in provenance
    }
    for name, canonical_name in aliases.items():
        assert canonical_name in selected, f"Unknown canonical component: {name}"
        assert "alias_of" not in selected[canonical_name], f"Alias chain: {name}"
        alias_row = component_rows[name]
        canonical_row = component_rows[canonical_name]
        for field in ("CASnumber", "FORMULA", "InChIKey"):
            assert (
                alias_row[field] == canonical_row[field]
            ), f"Alias identity mismatch for {name}: {field}"
        assert selected[name]["cas"] == selected[canonical_name]["cas"], name
        assert selected[name]["solvent"] == "water", name
        assert selected[name]["henry_definition"] == (
            "neutral molecular Hsbp = molality / partial pressure"
        ), name
        assert (
            selected[name]["reference"] == selected[canonical_name]["reference"]
        ), name
        assert selected[name]["Hsbp_mol_kg_atm"] == (
            selected[canonical_name]["Hsbp_mol_kg_atm"]
        ), name
        assert selected[name]["B_K"] == selected[canonical_name]["B_K"], name
        alias_parameters = [float(alias_row[f"HenryCoef{i}"]) for i in range(1, 5)]
        canonical_parameters = [
            float(canonical_row[f"HenryCoef{i}"]) for i in range(1, 5)
        ]
        assert (
            alias_parameters == canonical_parameters
        ), f"Alias correlation mismatch: {name}"
        assert coverage[name]["status"] == "imported_exact_identity_alias", name
    dispatched = sum(
        row["status"]
        in {
            "imported_local_temperature_expression",
            "imported_exact_identity_alias",
        }
        for row in coverage.values()
    )
    assert dispatched == len(selected), "Coverage/source manifest mismatch"
    brockbank_names = {
        "4-methylheptane",
        "cis-2-pentene",
        "cis-2-heptene",
        "nC7-Benzene",
        "nC8-Benzene",
        "nC9-Benzene",
    }
    mackay_shiu_names = {"4-ethyltoluene"}
    reference_counts = {"3673": 0, "3518": 0, "479": 0}
    for name, provenance in reference_points.items():
        assert (
            name not in selected
        ), f"Reference point also dispatched as correlation: {name}"
        assert (
            name in component_rows
        ), f"Reference point component absent from database: {name}"
        component = component_rows[name]
        assert float(component["IONICCHARGE"]) == 0.0, f"Reference point on ion: {name}"
        assert component["CASnumber"] == provenance["cas"], name
        assert coverage[name]["status"] == "qualified_reference_point_only", name
        reference = provenance["reference"]
        assert reference in reference_counts, f"Unexpected reference family: {name}"
        reference_counts[reference] += 1
        for field in (
            "status",
            "solvent",
            "convention",
            "source",
            "compilation_license",
            "original_reference",
            "original_reference_url",
            "original_reference_rights",
            "identity_basis",
            "uncertainty",
            "temperature_scope",
        ):
            assert inherited(
                provenance, reference_manifest, field
            ).strip(), f"Missing {field}: {name}"
        assert inherited(provenance, reference_manifest, "status") == (
            "reference_point_only"
        ), name
        assert inherited(provenance, reference_manifest, "solvent") == "water", name
        assert (
            inherited(provenance, reference_manifest, "reference_temperature_K")
            == 298.15
        ), name
        reference_pressure = inherited(
            provenance, reference_manifest, "reference_pressure_MPa"
        )
        if name in mackay_shiu_names:
            assert reference_pressure is None, name
        else:
            assert reference_pressure == 0.1, name
        kh = provenance["Hsbp_mol_kg_atm"]
        assert kh > 0.0 and math.isfinite(kh), name
        if name in brockbank_names:
            source_inchikey = provenance["source_inchikey"]
            assert (
                source_inchikey[:14] == component["InChIKey"][:14]
            ), f"Connectivity identity mismatch: {name}"
            assert reference == "3518", name
            assert provenance["original_reference_doi"] == "", name
            assert inherited(
                provenance, reference_manifest, "original_reference_url"
            ) == ("https://scholarsarchive.byu.edu/etd/3691/"), name
        elif name in mackay_shiu_names:
            assert provenance["source_inchikey"] == component["InChIKey"], name
            assert reference == "479", name
            assert provenance["original_reference_doi"] == "10.1063/1.555654", name
            assert inherited(
                provenance, reference_manifest, "original_reference_url"
            ) == ("https://doi.org/10.1063/1.555654"), name
        else:
            assert reference == "3673", name
            assert inherited(
                provenance, reference_manifest, "original_reference_doi"
            ) == ("10.1016/S0016-7037(99)00330-0"), name
        if source_lines is not None:
            cas_marker = f"! casrn:    {provenance['cas']}"
            source_index = source_lines.index(cas_marker)
            identity_block = source_lines[source_index : source_index + 3]
            if name in brockbank_names or name in mackay_shiu_names:
                assert any(
                    provenance["source_inchikey"] in line for line in identity_block
                ), name
            cas = provenance["cas"].replace("-", "_")
            pattern = re.compile(
                r"Hsbp_+" + cas + r"\s*=\s*([\d.E+\-]+)" r"\s+!.*type: L, ref: (\S+)"
            )
            matches = [
                pattern.match(line) for line in source_lines if "EXP(" not in line
            ]
            assert any(
                match and float(match[1]) == kh and match[2] == reference
                for match in matches
            ), name
    assert reference_counts == {"3673": 28, "3518": 6, "479": 1}
    qualified = sum(
        row["status"] == "qualified_reference_point_only" for row in coverage.values()
    )
    assert qualified == len(reference_points), "Coverage/reference manifest mismatch"
    print(
        f"PASS: {len(rows)} rows; {len(found)} sourced correlations; "
        f"{len(reference_points)} qualified reference points; "
        f"{len(dispositions)} fail-closed candidate dispositions; "
        f"{len(estimate_dispositions)} fail-closed estimate/other dispositions; "
        f"{len(unmatched_dispositions)} fail-closed unmatched dispositions; "
        f"{len(rows) - len(found)} rows without dispatched correlations; "
        "no nonzero unattributed rows."
    )


if __name__ == "__main__":
    main()
