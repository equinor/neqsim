---
title: "MCP Chemistry Tool Reference"
description: "JSON schema reference for the runChemistry MCP tool exposed by the NeqSim MCP server. Covers Pitzer qualification, activity-consistent electrolyte scale equilibrium, screening-scale prediction, corrosion, inhibitor dosing, H2S scavenger breakthrough, and CO2 equilibrium over amine solvents."
---

# `runChemistry` MCP Tool Reference

The NeqSim MCP server exposes the chemistry stack through a single tool,
`runChemistry`, that accepts a JSON specification with an `analysis` field and
analysis-specific parameters.

All responses follow the standard NeqSim MCP envelope:

```json
{
  "status": "success",
  "analysis": "<name>",
  "data": { ... },
  "provenance": {
    "calculationType": "chemistry: <name>",
    "converged": true,
    "computationTimeMs": 12
  }
}
```

On failure: `{"status":"error","errors":[{"code","message","remediation"}]}`.

## Analyses

### `pitzerQualification`

Fail-closed setup/publication view over the authoritative Java
`SystemPitzer`/`PhasePitzer` coverage and qualification APIs. It performs no
flash and changes no parameter. Amounts are system moles; the aqueous model
derives molality from the water mass.

| Field | Unit | Required / values |
|-------|------|-------------------|
| `temperature_K` or `temperature_C` | K or °C | one is required |
| `pressure_bara` | bara | required, finite and positive |
| `components` | mol | required object; positive `water` and non-negative finite amounts |
| `dataset` | – | `auto` (default), `legacy`, `phreeqc-na-k-cl`, `phreeqc-co2-na2so4`, or `phreeqc-catalog` |
| `validationTarget` | – | optional enum: `AQUEOUS_ACTIVITY_COEFFICIENTS`, `WATER_ACTIVITY_AND_OSMOTIC_COEFFICIENT`, `GAS_AQUEOUS_VLE`, `REACTIVE_SPECIATION`, or `MINERAL_SATURATION_AND_PRECIPITATION` |

The response separates interaction coverage, dataset-level qualification,
observable qualification, and the exact state-range helper. `publicationReady`
is true only when those gates and the normalized/non-negative aqueous state
pass. Missing `validationTarget`, incomplete
ionic or neutral topology, an unqualified observable, or an out-of-envelope
state returns `decision: "REJECTED"`; no missing interaction is interpreted as
zero. A non-electroneutral ionic input is rejected before dataset selection.
The current PHREEQC interaction functions have no pressure argument, so
`stateRange.pressureChecked` is explicitly false rather than implying a
pressure qualification.

```json
{
  "analysis": "pitzerQualification",
  "temperature_K": 298.15,
  "pressure_bara": 1.01325,
  "dataset": "phreeqc-na-k-cl",
  "validationTarget": "AQUEOUS_ACTIVITY_COEFFICIENTS",
  "components": {
    "water": 55.508,
    "Na+": 0.5,
    "K+": 0.5,
    "Cl-": 1.0
  }
}
```

Python uses the same Java behavior through JPype; it does not reproduce the
qualification logic:

```python
from neqsim import jneqsim

payload = '{"analysis":"pitzerQualification","temperature_K":298.15,' \
    '"pressure_bara":1.01325,"dataset":"phreeqc-na-k-cl",' \
    '"validationTarget":"AQUEOUS_ACTIVITY_COEFFICIENTS",' \
    '"components":{"water":55.508,"Na+":0.5,"K+":0.5,"Cl-":1.0}}'
result_json = jneqsim.mcp.runners.ChemistryRunner.run(payload)
```

The declared evidence envelopes and source/license matrix are recorded in
[Pitzer parameter provenance](../thermo/pitzer_parameter_provenance.md). In
particular, the PHREEQC `H2Sg`/`(H2Sg)2` source topology is not aliased to
NeqSim `H2S`; it remains visibly incomplete.


<a id="one-water-analysis"></a>
### One water analysis for the four scale analyses

`electrolyteScale`, `multiMineralScale`, `electrolyteScaleEquilibrium` and `electrolyteMultiScaleEquilibrium` take the
same input. Change only `analysis`. `electrolyteScaleEquilibrium` also needs `mineral`, for example `"BaSO4"`.

```json
{
  "analysis": "electrolyteMultiScaleEquilibrium",
  "temperature_C": 80,
  "pressure_bara": 50,
  "pH": 6.5,
  "ca_mgL": 2000,
  "ba_mgL": 100,
  "so4_mgL": 100,
  "hco3_mgL": 500,
  "na_mgL": 20000,
  "cl_mgL": 34000
}
```

- **Temperature.** Every analysis takes `temperature_C` or `temperature_K`. Two different temperatures give an error.
- **Names of the ions.** The names of `scalePrediction` in `runFlowAssurance`, such as `calcium_mgL`, `sulphate_mgL`,
  `TDS_mgL` and `CO2PartialPressure_bara`, also work here, and the names here work there. Two names for one ion with
  different values give an error.
- **From mg/L to mol.** The equilibrium analyses calculate with one litre of brine. The water in it is the density of
  Batzle and Wang (1992) at 20 °C minus the dissolved salt, or `solventKgPerL` when you give it. `waterAnalysis` in the
  reply has the amounts, and `precipitatedMass_g` is then g per litre.
- **Electrical balance.** The equilibrium analyses change chloride until the charge is zero, or the ion in
  `chargeBalanceIon`. `waterChanges` has the change, and an error above 5 % gives a warning.
- **pH and CO2.** The equilibrium analyses do not use `pH` and `pCO2_bar`, and give a warning when they are in the input.
  Dissolved CO2 can be given as `co2_mgL`. Add it until `initialPH` is the measured pH. Without it calcite is too high.
- **Missing fields.** An equilibrium analysis names everything that is missing in one error, with an input that works.

Barite in an invented water with Na 28,000, Cl 46,000, Ca 1,800, Ba 120, SO4 180 and HCO3 320 mg/L at 80 °C and
100 bara:

| Analysis | log10 of the saturation ratio | Barite, mg/L |
|---|---|---|
| `electrolyteScale` | 1.549 | not calculated |
| `multiMineralScale` | 1.549 | 193.6 |
| `electrolyteScaleEquilibrium` | 1.554 | 193.8 |
| `electrolyteMultiScaleEquilibrium` | 1.554 | 193.8 |

### `electrolyteScaleEquilibrium`

Thin JSON/MCP adapter over the authoritative Java
`ThermodynamicOperations.precipitateScale(String)` operation. It uses the
selected Pitzer GE or electrolyte-CPA aqueous activity model, retains their
distinct parameter semantics, and returns the pure-solid material ledger rather
than inserting a NeqSim solid phase.

| Field | Unit | Required / values |
|-------|------|-------------------|
| `temperature_C` or `temperature_K` | °C or K | one is required |
| `pressure_bara` | bara | required, finite and positive |
| `na_mgL`, `cl_mgL`, `ca_mgL` and the other ions | mg/L | the water, see [one water analysis](#one-water-analysis) |
| `components` | mol | the water in mol instead of mg/L: electroneutral, with a positive `water` amount |
| `model` | – | `pitzer` (default) or `electrolyte-cpa` |
| `dataset` | – | for Pitzer: `phreeqc-catalog`, `phreeqc-ca-mg-cl-so4` or `phreeqc-scale-sulfate`. The default is `phreeqc-scale-sulfate` for a water with Ba or Sr, otherwise `phreeqc-catalog`. Not applicable to electrolyte CPA |
| `mineral` | – | required pure COMPSALT name, for example `CaSO4_A` |
| `ignoreIons` | – | optional array of component names to leave out, for example `Fe++` |
| `chargeBalanceIon` | – | optional ion whose amount is changed until the charge is zero. The default is `Cl-` for a water in mg/L |

The response reports precipitated mol and g, initial/final saturation ratio,
pure-phase complementarity violation, maximum ion-ledger residual, aqueous
charge/normalization evidence, dataset identity and qualification boundary.
A successful response requires complementarity at most `1e-6`, ion-ledger
residual at most `1e-10 mol`, charge residual at most
`1e-10 mol/kg water`, and a finite, non-negative normalized aqueous phase.
Inputs that mix a Pitzer dataset selector into electrolyte CPA fail closed.

```json
{
  "analysis": "electrolyteScaleEquilibrium",
  "model": "pitzer",
  "dataset": "phreeqc-ca-mg-cl-so4",
  "temperature_K": 298.15,
  "pressure_bara": 1.01325,
  "mineral": "CaSO4_A",
  "components": {
    "water": 55.508,
    "Na+": 1.0,
    "Ca++": 0.2,
    "Mg++": 0.0,
    "Cl-": 1.0,
    "SO4--": 0.2
  }
}
```

The adapter is **design-support**, not a new parameter qualification. It sets
`publicationReady: false` until an exact mixed-brine mineral evidence envelope
is registered for the requested state. Pitzer coefficients are never reused as
reaction constants, mineral log K values, SIT/eNRTL terms, or electrolyte-EOS
parameters. Multi-mineral competition, solid solutions, kinetics, deposition
and inhibitor physics remain outside this operation.

Which model for which mineral:

| Mineral | Model | Compared with PHREEQC |
|---------|-------|-----------------------|
| Gypsum and anhydrite (`CaSO4_G`, `CaSO4_A`) | `pitzer` | saturation ratio within 26 % up to 1 mol/kg NaCl |
| Halite (`NaCl`) | `pitzer` | 0.99 against 0.98 at 25 °C, 0.72 against 0.77 at 90 °C |
| Barite and strontium sulfate (`BaSO4`, `SrSO4`) | `pitzer` for a water with only Na, K, Ca, Mg, Ba, Sr, Cl, SO4 and HCO3, otherwise `electrolyte-cpa` | see the table for a produced water |
| Calcite (`CaCO3`) | `pitzer` | see the table below |

Electrolyte CPA gives a warning above an ionic strength of 4 mol/kg, since it can show salt that does not form.

**Water with carbonate.** When the water has `HCO3-`, `CO3--` or `CO2`, calcite, gypsum and anhydrite are calculated with
`ClosedScaleEquilibrium`. The pH is from the charge balance, and no CO2 leaves the water. The reply has `initialPH` and
`finalPH`. Saturation ratio and calcite at 1.013 bara, where PHREEQC is shown with `phreeqc.dat` and `pitzer.dat`:

| Water, mol/kg | Temperature, °C | PHREEQC, ratio | `pitzer` | `electrolyte-cpa` | PHREEQC, mmol/kg | `pitzer` | `electrolyte-cpa` |
|---|---|---|---|---|---|---|---|
| Ca 0.002, HCO3 0.002, Na 0.05 | 25 | 2.0 to 3.0 | 2.8 | 2.5 | 0.05 to 0.07 | 0.061 | 0.045 |
| Ca 0.01, HCO3 0.01, Na 1.0 | 25 | 6.7 to 11.8 | 11.1 | 12.9 | 1.0 to 1.2 | 1.15 | 0.89 |
| Ca 0.01, HCO3 0.01, Na 1.0 | 60 | 6.5 to 24 | 19.3 | 21.5 | 1.5 to 1.8 | 1.64 | 1.42 |
| Ca 0.05, HCO3 0.02, Na 2.0 | 90 | 48 to 306 | 258 | 507 | 7.3 to 7.6 | 7.46 | 7.58 |

<a id="produced-water"></a>
**A complete produced water.** No single calculation takes sulfate scale and calcite in the same water. Use two calls:

| Analysis | Unit | Ions | Minerals | pH |
|---|---|---|---|---|
| `electrolyteMultiScaleEquilibrium`, sulfate | mg/L or mol | Na, K, Ca, Mg, Ba, Sr, Cl, SO4, HCO3 | `BaSO4`, `SrSO4`, `CaSO4_A`, `CaSO4_G`, `NaCl` | not calculated. HCO3 has a fixed amount |
| `electrolyteMultiScaleEquilibrium`, carbonate | mg/L or mol | Na, K, Ca, Mg, Cl, SO4, HCO3, CO3, CO2 | `CaCO3`, `CaSO4_A`, `CaSO4_G` | from the charge balance |
| `multiMineralScale` | mg/L, balances chloride itself | Na, Ca, Mg, Ba, Sr, Fe, SO4, HCO3 | barite, celestite, calcium sulfate, calcite and siderite together | given, or from the CO2 pressure |

For calcite in a water with barium and strontium, set `"ignoreIons": ["Ba++", "Sr++"]`. The reply names each ion that
is left out, with its share of the charge, and the quality gate is `warning`. An ion that is part of a mineral you ask
for cannot be left out.

A laboratory analysis is seldom electroneutral. Set `"chargeBalanceIon": "Cl-"` to change chloride until the charge is
zero. With `ignoreIons` this is the default. `waterChanges` in the reply has the amount before and after. A water with
more than 5 % error in the balance gives a warning.

Barite in a water with Na 1.0657, K 0.0123, Ca 0.0524, Mg 0.0156, Ba 0.00045, Sr 0.00354, Cl 1.1897, SO4 0.00099 and
HCO3 0.0303 mol per 55.508 mol water, against IPhreeqc 3.7.3 with the same `pitzer.dat` rows at pH 7:

| Temperature, pressure | Saturation ratio, NeqSim | PHREEQC | Barite, mmol, NeqSim | PHREEQC |
|---|---|---|---|---|
| 25 °C, 1.013 bara | 38.4 | 31.6 | 0.429 | 0.425 |
| 80 °C, 150 bara | 8.32 | 8.06 | 0.365 | 0.362 |
| 120 °C, 150 bara | 5.81 | 4.73 | 0.334 | 0.312 |

The activity coefficients of Ba, Sr and SO4 agree within 3 %. The rest of the difference is the solubility product, and
is the same without K, Mg and HCO3.

`electrolyte-cpa` refuses calcite in a water with Ba or Sr and carbonate. It gave a saturation ratio of 0.5 for the water
above, where the carbonate calculation gives 250. For other carbonate minerals, such as `SrCO3`, it gives a warning.

### `electrolyteMultiScaleEquilibrium`

Thin JSON/MCP adapter over the authoritative Java
`ThermodynamicOperations.precipitateScales(String...)` operation. Unlike
`multiMineralScale`, this operation solves shared-ion competition using the
selected Pitzer GE or electrolyte-CPA aqueous activities. Mineral names are
sorted internally, so caller order does not change the coupled result.

| Field | Unit | Required / values |
|-------|------|-------------------|
| `temperature_C` or `temperature_K` | °C or K | one is required |
| `pressure_bara` | bara | required, finite and positive |
| `na_mgL`, `cl_mgL`, `ca_mgL` and the other ions | mg/L | the water, see [one water analysis](#one-water-analysis) |
| `components` | mol | the water in mol instead of mg/L: electroneutral, with a positive `water` amount |
| `model` | – | `pitzer` (default) or `electrolyte-cpa` |
| `dataset` | – | as for `electrolyteScaleEquilibrium` |
| `minerals` | – | array of unique pure COMPSALT names. Required with `components`. The default for a water in mg/L is every mineral of `BaSO4`, `SrSO4`, `CaSO4_A`, `CaSO4_G` and `CaCO3` that its ions can form in one calculation |
| `ignoreIons` | – | optional array of component names to leave out, for example `Fe++` |
| `chargeBalanceIon` | – | optional ion whose amount is changed until the charge is zero. The default is `Cl-` for a water in mg/L |

```json
{
  "analysis": "electrolyteMultiScaleEquilibrium",
  "model": "pitzer",
  "dataset": "phreeqc-catalog",
  "temperature_K": 298.15,
  "pressure_bara": 1.01325,
  "minerals": ["CaSO4_A", "CaSO4_G"],
  "components": {
    "water": 55.508,
    "Na+": 1.0,
    "Ca++": 0.2,
    "Mg++": 0.15,
    "Cl-": 1.3,
    "SO4--": 0.2
  }
}
```

The response contains a deterministic per-mineral solid ledger, active-set
update count, total COMPSALT ion-formula mass, maximum complementarity and
component-ledger residuals, aqueous electroneutrality and phase-state evidence,
and the model/dataset qualification boundary. Passing numerical gates require
maximum complementarity at most `1e-6 log10(SR)`, component-ledger residual at
most `1e-10 mol`, aqueous charge at most `1e-10 mol/kg water`, and a finite,
non-negative normalized aqueous phase.

The result is **design-support** and reports `publicationReady: false` until an
independent competitive mixed-brine/mineral validation envelope is registered.
When both `CaSO4_A` and `CaSO4_G` are requested, the response also contains
`calciumSulfatePhaseBoundaryQualification`. This nested view reuses
`ThermodynamicOperations.qualifyCalciumSulfatePhaseBoundary()` and reports the
CC BY 4.0 Voigt–Freyer pure-water and NaCl/water-activity envelopes, exact
COMPSALT predictions, source and primary-lineage DOIs, pressure scope,
limitations, and a deterministic fail-closed publication decision. It does not
fit or replace any mineral or aqueous-model parameter.

COMPSALT masses represent ion formula units. Encoded crystallization water is
included: gypsum `CaSO4_G` carries two waters per formula unit in saturation,
material balance, dissolution, and hydrated mass. Solid solutions,
precipitation kinetics, deposition and inhibitor physics are not included.

### `electrolyteScale`

Davies activity-coefficient saturation indices for CaCO3, BaSO4, CaSO4, SrSO4.
Standards: NACE TM0374, NORSOK M-001.

| Field | Unit | Default |
|-------|------|---------|
| `temperature_C` or `temperature_K` | °C or K | 60 °C |
| `pressure_bara` | bara | 50 |
| `pH` | – | 6.5 |
| `pCO2_bar` | bar | 1.0 |
| `ca_mgL`, `ba_mgL`, `sr_mgL`, `mg_mgL`, `na_mgL`, `k_mgL`, `fe_mgL` | mg/L | 0 |
| `cl_mgL`, `so4_mgL`, `hco3_mgL`, `co3_mgL` | mg/L | 0 |

### `mechanisticCorrosion`

NORSOK M-506 Rev. 2 bare-steel rate, in series with a CO2 diffusion limit
(Sherwood correlation), reduced by a Langmuir inhibitor isotherm. Standards: NORSOK
M-506, NACE SP0775.

The reply names the correlation in `data.rateModel`. An input outside the NORSOK
M-506 Rev. 2 range is evaluated at the nearest range limit; the reply then has
`warnings` and the quality gate `warning`. A negative `pH` means unknown and
selects the legacy screening rate, also with a warning. See the
[model reference](mechanistic_corrosion.md).

| Field | Unit | Default |
|-------|------|---------|
| `temperature_C` | °C | 60 |
| `pressure_bara` | bara | 80 |
| `co2_mol`, `h2s_mol` | mol fraction | 0.05 / 0 |
| `pH` | – | 5.5 |
| `bicarb_mgL` | mg/L | 100 (used only when the pH is unknown) |
| `ionicStrength_molL` | mol/L | 0.5 (used only when the pH is unknown) |
| `velocity_ms` | m/s | 2.0 |
| `diameter_m` | m | 0.15 |
| `density_kgm3` | kg/m³ | 1000 |
| `viscosity_pas` | Pa·s | 1e-3 |
| `dose_mgL` | mg/L | 0 |
| `kAdsRef`, `dHads_kJmol`, `thetaMax`, `molarMass_gmol` | – | optional override of inhibitor isotherm |

### `langmuirInhibitor`

Adsorption isotherm and dose-for-efficiency lookup. Standards: NACE SP0775.

| Field | Unit | Default |
|-------|------|---------|
| `temperature_C` | °C | 60 |
| `dose_mgL` | mg/L | 50 |
| `targetEfficiency` | – | optional, returns `doseForTargetEfficiency_mgL` |
| `kAdsRef`, `dHads_kJmol`, `thetaMax`, `molarMass_gmol` | – | optional |

### `packedBedScavenger`

Breakthrough of a solid H2S scavenger bed, from the exact 1D plug-flow solution. Standards: NACE TM0169.

| Field | Unit | Default |
|-------|------|---------|
| `diameter_m`, `height_m` | m | 0.5 / 2.0 |
| `voidage` | – | 0.4 |
| `loading_mol_kg` | mol active sites / kg media | 5.0 |
| `bulkDensity_kgm3` | kg/m³ of packed bed, voids included | 1100 |
| `stoichiometricRatio` | mol H2S / mol active site (1 if the loading is already mol H2S/kg) | 1.0 |
| `k_per_s` | 1/s, per second of gas residence time in the voids | 5.0 |
| `cInlet_molm3` | mol/m³ | 1.0 |
| `flow_m3s` | m³/s | 0.005 |
| `nCells`, `nTimeSteps` | – | accepted, but do not change the reply |
| `simTime_s` | s | 30 days |
| `breakthroughFraction` | – | 0.05 |

Use `breakthroughTimeS`, `h2sRemovedAtBreakthroughKg` and `bedUtilisationAtBreakthrough` for bed sizing.
`totalH2sRemovedKg` and `finalBedUtilisation` are values at the end of `simTime_s`, which can be long after
breakthrough. When `breakthroughReached` is `false`, breakthrough comes later than `simTime_s`: the two values at
breakthrough are `null` and `breakthroughTimeS` is the text `Infinity`.

Zero, negative or non-finite input, and a voidage or breakthrough fraction outside 0 to 1, gives an error. A bed that
is too short to hold the limit from the start gives a warning.

### `amineCO2Solubility`

CO2 equilibrium over an aqueous MEA, DEA or MDEA solvent. Give the loading to get the CO2 pressure, or the CO2 pressure
to get the loading.

| Field | Unit | Required / values |
|-------|------|-------------------|
| `amine` | – | required: `MEA`, `DEA` or `MDEA` |
| `amine_wtPct` | wt% | required, on a CO2-free basis, from 10 |
| `temperature_C` or `temperature_K` | °C or K | one is required, from 20 °C |
| `pressure_bara` | bara | required, total pressure |
| `co2Loading_molPerMol` or `pCO2_bar` | mol/mol or bar | exactly one is required. The other one is calculated |
| `amineModel` | – | `pitzer` (default for MEA and MDEA) or `kent-eisenberg` (the only model for DEA) |

| Model | Highest concentration | Highest temperature | Highest loading | `pCO2_bar` is |
|---|---|---|---|---|
| `pitzer` | MEA 35, MDEA 50 wt% | 120 °C | MEA 0.80, MDEA 1.20 | the CO2 fugacity |
| `kent-eisenberg` | MEA 44, DEA and MDEA 50 wt% | 170 °C | MEA 1.3, DEA and MDEA 1.0 | the CO2 partial pressure |

```json
{
  "analysis": "amineCO2Solubility",
  "amine": "MEA",
  "amine_wtPct": 30,
  "temperature_C": 120,
  "pressure_bara": 1.992,
  "pCO2_bar": 0.232
}
```

The reply has a loading of 0.261 mol/mol, where 0.272 is measured. With the Pitzer model, `liquid` gives the pH, the water
activity and the species. A state outside the range of the model is refused, and the model is never changed without a
request. The gate is `warning` where the model is not compared with data, and above 10 bara, where the fugacity
coefficient of CO2 in the gas matters. The [solubility guide](../thermo/amine_co2_solubility.md) has the comparisons.

This analysis has no gas flow, so it gives no CO2 removal and no reboiler duty. For these, run a flowsheet with
`SimpleAmineAbsorber` and `SimpleAmineRegenerator` in `runProcess`, with `includeOperatingReport: true`. See
[CO2 removal and reboiler duty in MCP](../thermo/amine_co2_solubility.md#co2-removal-and-reboiler-duty-in-mcp).

## See also

- [Chemistry overview](index.md)
- [MCP server contract](../../neqsim-mcp-server/MCP_CONTRACT.md)
