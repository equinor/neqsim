---
title: Process-Wide Materials Review
description: Process-wide materials selection, corrosion, degradation, integrity, and remaining-life review using NeqSim. Covers STID and technical database JSON input, CO2 corrosion, sour service, chloride SCC, oxygen corrosion, dense CO2, hydrogen, ammonia, CUI, MIC, erosion, fatigue, and MCP integration.
---

The `neqsim.process.materials` package provides a process-wide review layer for material selection, corrosion and degradation screening, integrity checks, and lifetime considerations. It orchestrates the existing point calculators in `neqsim.process.corrosion` and mechanical-design utilities into one auditable report per equipment or line-list item.

The main use case is to support and challenge projects or producing assets using normalized data from STID, piping classes, equipment registers, inspection databases, material certificates, and process simulations. The examples below are synthetic and must not be replaced with real asset names, document IDs, or internal database rows in public documentation.

## What It Does

| Capability | Implementation |
|------------|----------------|
| CO2 corrosion rate | NORSOK M-506 Rev. 2 through `NorsokM506CorrosionRate.assessRev2()` |
| Material selection and corrosion allowance | `NorsokM001MaterialSelection` |
| Sour service, from 0.3 kPa (0.003 bar, 0.05 psi) H2S with free water | `SourServiceAssessment` |
| Chloride SCC | `ChlorideSCCAssessment` |
| Dissolved oxygen corrosion and pitting | `OxygenCorrosionAssessment` |
| Dense phase CO2 impurity and free-water risk | `DensePhaseCO2Corrosion` |
| Hydrogen embrittlement and HTHA | `HydrogenMaterialAssessment`, `NelsonCurveAssessment` |
| Ammonia service compatibility | `AmmoniaCompatibility` |
| Corrosion under insulation | `CUIRiskAssessment` |
| Erosion-corrosion, MIC, galvanic corrosion, fatigue/FIV | Screening rules in `MaterialsReviewEngine` |
| Remaining life | Wall-thickness and corrosion-rate screening in `IntegrityLifeAssessment` |

### CO2 corrosion rate

The review uses the unmitigated rate of water-wet carbon steel from NORSOK M-506 Rev. 2 (`NorsokM506Rev2`). The factors for `inhibitor_efficiency` and `glycol_weight_fraction` are applied afterwards and are listed in the finding, together with the pH, its origin and the model name (`rateModel`). The two factors are NeqSim screening factors and not part of the correlation.

| Input | What happens |
|-------|--------------|
| pH not given, CO2 present | The pH is estimated from the CO2, the bicarbonate and the ionic strength, and a warning gives the value. H2S and organic acids are not included |
| pH not given, no CO2 | pH 6.5 is assumed. A warning is given when the service has H2S |
| Outside 5 to 150 °C, pH 3.5 to 6.5, 1 to 1000 bara or 1 to 150 Pa wall shear | The rate is evaluated at the nearest limit, with a warning |
| Outside 0.1 to 10 bar CO2 fugacity | The rate at the limit is scaled with the fugacity exponent of the correlation, with a warning |
| Temperature or pressure not given, wet CO2 service | 25 °C and atmospheric pressure are used, with a warning |
| `pressure_barg` | Converted to bara by adding 1.01325 |
| Stainless steel, nickel alloy, titanium or copper-nickel, also as cladding or lining | The carbon steel rate is given as information. It does not decide the verdict or the remaining life |
| `free_water` is false | The wet rate is not used for the corrosion allowance or the remaining life |
| Value that is not a number or not possible, for example -300 °C, -5 bara, pH 20 or an inhibitor efficiency of 95 | The review is refused. The message names the item and each value |

When an input is outside the range, the finding is not labelled NORSOK M-506, and a low rate gives `WARNING` instead of `PASS`. All warnings are repeated in the `warnings` list of the report. The MCP tool then sets the quality gate to `warning`.

### Hydrogen service

State hydrogen exposure in the nested service object using either `hydrogen_partial_pressure_bara` (absolute bar)
or a gas mole fraction with `h2_mole_fraction` / `hydrogen_mole_fraction`. The legacy names `H2`, `hydrogen` and
`h2MoleFraction` also work. As in prior releases, values greater than 1 through 100 in a fraction field are read as
mole percent. Give absolute total pressure (`pressure_bara`) or gauge pressure (`pressure_barg`, converted by adding
1.01325 bar) and the operating temperature (`temperature_C`). The explicit partial pressure requires total pressure;
it must be finite and between zero and that absolute total pressure. When both pressure and fraction are supplied,
they must agree to within 1e-8 in mole fraction. Conflicting fraction aliases or invalid values produce `INPUT_ERROR`
before review. The explicit partial pressure is used directly by both hydrogen checks and its ratio to total pressure
is used for the other composition-based checks. With a positive fraction and missing temperature or pressure, the
legacy defaults are disclosed as warnings, not a qualified envelope.

For hydrogen partial pressure above 0.1 bara, `Material selection` is a warning: the NORSOK corrosion candidate is
reported as `corrosionScreeningMaterial`, but `recommendedMaterial` is `NOT_ASSESSED`. The corrosion allowance is
still the corrosion-only result and is not a hydrogen allowance. Do not read that candidate, or a PASS of one
mechanism, as a hydrogen-compatible material selection. Check the separate hydrogen and Nelson findings and qualify
the material, welds, operating and design envelopes. Neither the underlying screening curves nor the composite risk
criteria change here.


The yield strength for the hydrogen and sour service checks is the given `smysMPa` (or `yield_strength_MPa`), else the
strength of the material grade. Only when neither is known, 450 MPa is assumed. The details of the finding give
`yieldStrength_MPa` and `yieldStrengthSource`.

The hydrogen derating factor (`HydrogenPerformanceFactor`) depends on the yield strength and the pressure:

| Yield strength up to | Up to 139 bara (2000 psig) | 153 bara (2200 psig) | 208 bara (3000 psig) |
|---|---|---|---|
| 52 ksi (X42, X46, X52) | 1.0 | 0.954 | 0.780 |
| 60 ksi (X56, X60) | 0.874 | 0.834 | 0.682 |
| 70 ksi (X65, X70) | 0.776 | 0.742 | 0.606 |
| 80 ksi (X80) | 0.694 | 0.662 | 0.542 |

The values are from public copies of ASME B31.12 Table IX-5A. Check them against the standard before use in design. A
blend has the same factor as pure hydrogen. Below 10 mol% hydrogen no factor is used; this limit is a choice in NeqSim,
and a warning says so. `HydrogenPipelineDesign` uses the same factor for the wall thickness, together with the
temperature derating factor above 121 °C.

The strength limit of `HydrogenPipelineDesign.isMaterialCompatible()` (480 MPa) applies from 0.1 bar hydrogen partial
pressure. Without hydrogen every grade is compatible.

### Austenitic stainless steel in hydrogen near ambient temperature

`HydrogenMaterialAssessment` does not use the carbon steel rules for austenitic stainless steel. The derating factor is
1.0 and PWHT is not asked for. The embrittlement risk depends on the grade, the hydrogen partial pressure and the
temperature:

| Steel | Below 1 bar | 1 to 50 bar | From 50 bar |
|---|---|---|---|
| `316`, `316L`, `1.4404` | Low | Low | Low |
| `304`, `321`, `347`, `904L`, `6Mo` and other names | Low | Medium | High |

- Below 0 °C the risk is one level higher, because the loss of ductility is largest near 200 K (-73 °C).
- Cyclic service above 1 bar raises "Low" and "Medium" by one level.
- Hardness above 22 HRC or a yield strength above 480 MPa is rejected, as for carbon steel.
- Type 316 is resistant, but not immune. The rating is for annealed material without sensitization.
- `Carbon steel clad with 316L` is rated as carbon steel, because hydrogen goes through the cladding.
- For duplex steel, 13Cr, nickel alloys and unknown names the carbon steel rules are used with a warning.

The levels are screening choices in NeqSim, not values from ASME B31.12. They follow observations in the
[Sandia Technical Reference for Hydrogen Compatibility of Materials](https://www.osti.gov/servlets/purl/1055634). No
data was used for 904L and 6Mo.

### Steel names for high-temperature hydrogen attack

With more than 0.1 bar hydrogen, the review compares the steel with its API 941 Nelson curve from 200 °C, and at a lower
temperature when the steel is less than 50 °C below its curve. The finding names the `curve` that was used. `NelsonCurveAssessment` and `HydrogenMaterialAssessment` use the same list of names:

| Curve | Examples of understood names | Limit at 48 bar hydrogen |
|---|---|---|
| Carbon steel | `Carbon steel`, `X65`, `SA-516-70`, `A106`, `P265GH` | 199 °C |
| Carbon steel, with a warning | `C-0.5Mo`, `SA-335 P1`, `16Mo3` | 199 °C |
| 1Cr-0.5Mo | `1Cr-0.5Mo`, `P12`, `13CrMo4-5` | 366 °C |
| 1.25Cr-0.5Mo | `1.25Cr-0.5Mo`, `1 1/4Cr-1/2Mo`, `P11`, `Grade 11` | 399 °C |
| 2.25Cr-1Mo | `2.25Cr-1Mo`, `P22`, `F22`, `Grade 22`, `10CrMo9-10` | 477 °C |
| Austenitic stainless steel | `304`, `316L`, `TP321`, `347H`, `1.4404` | 588 °C |

- A material without a curve, such as `9Cr-1Mo` or `Inconel 625`, gives `WARNING` with the text "was not checked". It is
  not read as carbon steel. `stainless steel` alone is not enough, because it does not tell the type.
- A name with several steels, such as `Carbon steel clad with 316L`, gets the curve of the weakest steel.
- API removed the curve for C-0.5Mo after damage in service. The carbon steel limit is used, and C-0.5Mo is never
  recommended as a better steel.

There is no safe temperature floor at 200 °C: the limit of carbon steel in NeqSim is 188 °C at 100 bar hydrogen and
166 °C at 690 bar. The risk level depends only on the distance to the curve: `Low` more than 50 °C below it, `Medium`
from 50 to 20 °C below, `High` from 20 °C below up to the curve, and `Very High` above it.

The curve points are NeqSim screening values. Check them against the current edition of API 941 before use in design.

### Reusing a hydrogen material assessment

`HydrogenMaterialAssessment.setFluid(...)` replaces the extracted pressure, temperature,
hydrogen composition and H2/H2S pressure inputs with the current flashed fluid. Missing H2
or H2S components clear the previous exposure. When the gas phase disappears, H2 keeps the
legacy bulk-mole-fraction times absolute-pressure fallback; H2S gas partial pressure becomes
zero. Neither quantity is a component fugacity or a dissolved-hydrogen activity calculation.
The exported `h2MoleFractionGas` field retains its legacy name even when it contains the
bulk fallback for a fluid without a gas phase.

Material grade, strength, hardness, wall thickness, PWHT, free-water and chloride inputs,
maximum operating temperature, cyclic-service and design-life settings remain under caller
control. In particular, free water is not inferred from the replacement fluid. Fluid replacement
invalidates the previous evaluation; call `evaluate()` before reading risk getters. Map and
JSON export evaluate invalidated inputs automatically so reported risks match the current
fluid. This remains categorical material screening, with no crack-growth or toughness model.

## Core Classes

| Class | Purpose |
|-------|---------|
| `MaterialsReviewEngine` | Runs the review from normalized input or a `ProcessSystem` plus material register |
| `MaterialsReviewInput` | Holds project metadata, design life, and review items |
| `MaterialReviewItem` | One tag, line, vessel, exchanger, or other asset to assess |
| `MaterialServiceEnvelope` | Flexible service-condition map for process and integrity data |
| `StidMaterialsDataSource` | Normalized STID/technical database JSON bridge |
| `MaterialReviewResult` | Item-level findings, mechanisms, recommendation, and life result |
| `MaterialsReviewReport` | Process-wide JSON report |

## STID and Technical Database Workflow

NeqSim does not connect directly to STID from the Java core. Retrieval, OCR, and document parsing remain in `devtools` and skills. The Java engine consumes normalized JSON, which keeps the core deterministic and testable.

Typical workflow:

1. Extract or retrieve STID, line-list, material-class, inspection, and certificate data.
2. Normalize rows into `materialsRegister`, `lineList`, `equipment`, `inspectionData`, or `materialCertificates` arrays.
3. Include source references such as document names, row IDs, tag IDs, or database keys.
4. Optionally provide `processJson` so NeqSim can calculate pressure, temperature, and composition before the review.
5. Run `MaterialsReviewEngine` directly or the MCP tool `runMaterialsReview`.

Records with the same tag are merged, so material data and inspection data can come from different extracts.

Before committing review inputs or outputs to an open repository, strip or pseudonymize source document names, tag numbers, database IDs, asset names, and sensitive inspection comments. The engine echoes item tags, source references, metadata, and service values in its JSON report for traceability.

## JSON Input Shape

```json
{
  "projectName": "Synthetic materials review",
  "designLifeYears": 25,
  "materialsRegister": [
    {
      "tag": "DEMO-LINE-001",
      "equipmentType": "Pipeline",
      "existingMaterial": "Carbon Steel API 5L X65",
      "sourceReferences": ["synthetic STID line-list row 1"],
      "service": {
        "temperature_C": 85.0,
        "pressure_bara": 95.0,
        "co2_mole_fraction": 0.04,
        "h2s_mole_fraction": 0.0008,
        "free_water": true,
        "chloride_mg_per_l": 55000.0,
        "pH": 5.2,
        "flow_velocity_m_per_s": 7.5,
        "nominal_wall_thickness_mm": 18.0,
        "current_wall_thickness_mm": 15.2,
        "minimum_required_thickness_mm": 11.0
      }
    }
  ]
}
```

### Recognized service inputs

The names below are case-sensitive aliases. Some inputs only activate a finding when its service conditions apply.
Unknown names are retained in the echoed service record but reported in a `Service input coverage` warning, with
`unknownServiceKeys`. They cannot produce an unqualified PASS. Keep arbitrary source data in item metadata.
`water_mole_fraction` is retained as trace information when extracted from a process; `free_water` controls wet
corrosion. Source fields such as design pressure and existing corrosion allowance are not used by this screening and
are reported as unread if placed in the service object.

| Service group | Supported names (aliases separated by commas) |
|---|---|
| Temperature | `temperature_C`, `operatingTemperatureC`, `tempC`; `design_temperature_C`, `designTemperatureC`, `maxDesignTemperatureC`, `max_design_temperature_C` |
| Pressure | `pressure_bara`, `operatingPressureBara`, `pressureBar`; `pressure_barg`, `operatingPressureBarg` |
| Lifetime and material | `design_life_years`, `designLifeYears`, `materialType`, `smysMPa`, `yield_strength_MPa`, `SMYS_MPa`, `hardness_HRC`, `hardnessHRC`, `pwht`, `pwhtApplied` |
| Gas composition | `co2_mole_fraction`, `CO2`, `co2`, `co2MoleFraction`; `h2s_mole_fraction`, `H2S`, `h2s`, `h2sMoleFraction`; hydrogen names above; `n2_mole_fraction`, `N2`, `ar_mole_fraction`, `Ar` |
| Aqueous service | `free_water`, `freeWater`, `pH`, `ph`, `aqueous_pH`, `aqueousPH`; `chloride_mg_per_l`, `chloride_mg_L`, `chloride_mg_l`, `chloride_mg_per_L`, `chlorideMgL`, `chlorideConcentrationMgL`; `bicarbonate_mg_per_l`, `bicarbonateMgL`, `ionic_strength_mol_per_l`, `ionicStrengthMolL` |
| Flow and corrosion | `flow_velocity_m_per_s`, `flowVelocityMS`, `velocityMS`, `pipe_diameter_m`, `pipeDiameterM`, `liquid_density_kg_per_m3`, `liquidDensityKgM3`, `liquid_viscosity_pa_s`, `liquidViscosityPas`, `inhibitor_efficiency`, `inhibitorEfficiency`, `glycol_weight_fraction`, `glycolWeightFraction` |
| Oxygen and sour service | `elemental_sulfur`, `stress_ratio`, `stressRatio`, `dissolved_o2_ppb`, `dissolvedO2Ppb`, `oxygenPpb`, `oxygen_present`, `oxygen_scavenger`, `deaeration`, `system_type` |
| Dense CO2 | `water_ppmv`, `waterContentPpmv`, `o2_ppmv`, `o2ContentPpmv`, `so2_ppmv`, `so2ContentPpmv`, `nox_ppmv`, `noxContentPpmv` |
| Ammonia | `nh3_wt_percent`, `nh3ConcentrationWtPct`, `ammonia_wt_percent`, `anhydrous`, `water_wt_percent`, `waterContentWtPct`, `dissolved_o2_ppm`, `dissolvedO2Ppm`, `o2_inhibitor_wt_percent`, `o2InhibitorWtPct` |
| Insulation and screening | `insulated`, `insulation_type`, `insulationType`, `coating_age_years`, `coatingAgeYears`, `marine_environment`, `marineEnvironment`, `sand_mg_per_l`, `sandMgL`, `stagnant`, `dissimilar_metals`, `coupled_material`, `cyclic_service`, `vibration` |
| Wall and inspection | `nominal_wall_thickness_mm`, `wallThicknessMm`, `originalThicknessMm`, `nominalWallThicknessMm`, `current_wall_thickness_mm`, `currentThicknessMm`, `minimum_required_thickness_mm`, `minimumRequiredThicknessMm`, `corrosion_rate_mm_per_year`, `measuredCorrosionRateMmYr` |

## Java Usage

```java
MaterialsReviewInput input = new MaterialsReviewInput();
MaterialServiceEnvelope service = new MaterialServiceEnvelope()
    .set("temperature_C", 85.0)
    .set("pressure_bara", 95.0)
    .set("co2_mole_fraction", 0.04)
    .set("h2s_mole_fraction", 0.0008)
    .set("free_water", Boolean.TRUE)
    .set("chloride_mg_per_l", 55000.0);

input.addItem(new MaterialReviewItem()
    .setTag("DEMO-LINE-001")
    .setEquipmentType("Pipeline")
    .setExistingMaterial("Carbon Steel API 5L X65")
    .setServiceEnvelope(service));

MaterialsReviewReport report = new MaterialsReviewEngine().evaluate(input);
System.out.println(report.toJson());
```

This pattern is covered by `MaterialsReviewEngineTest`.

## Process Simulation Overlay

When a `ProcessSystem` is supplied, the engine extracts each unit operation's temperature, pressure, and selected component mole fractions. The material register is then merged by tag.

```java
MaterialsReviewReport report = new MaterialsReviewEngine().evaluate(processSystem, materialRegister);
```

Use this when the process model is the source of operating conditions and STID is the source of material, wall-thickness, coating, insulation, and inspection data.

## MCP Tool

The MCP server exposes the same workflow as `runMaterialsReview`.

```json
{
  "materialsReviewJson": "{\"projectName\":\"Synthetic materials review\",\"materialsRegister\":[...]}"
}
```

The MCP output includes:

- `overallVerdict`: `PASS`, `PASS_WITH_WARNINGS`, or `FAIL`
- `items`: item-level verdicts, mechanisms, details, recommendation, and remaining-life screening
- `warnings`: assumed or unrecognized service input, selection scope and rates outside the range of the model, with the item tag
- `standardsApplied`: standards and recommended practices referenced by the mechanisms
- `limitations`: screening assumptions and review boundaries
- `provenance`: MCP calculation provenance

## Output Interpretation

The report is intended for screening, challenge, and decision-support workflows. A `FAIL` means at least one mechanism or integrity-life check needs engineering attention. A `PASS_WITH_WARNINGS` means the material may be acceptable, but the review found inspection, operating-envelope, data-quality, or mitigation actions to close.

Final material selection, corrosion management strategy, and integrity decisions still require discipline engineer review, project technical requirements, and verified STID/source data.

## Related Documentation

- [Corrosion Module Overview](index.md)
- [NORSOK M-506 Corrosion Rate](norsok_m506_corrosion_rate.md)
- [NORSOK M-001 Material Selection](norsok_m001_material_selection.md)
- [Sour Service Assessment](sour_service_assessment.md)
- [Pipeline Corrosion Integration](pipeline_corrosion_integration.md)
- [Pipeline Mechanical Design](../pipeline_mechanical_design.md)
