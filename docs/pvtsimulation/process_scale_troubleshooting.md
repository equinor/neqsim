---
title: Troubleshoot mineral scale through a solved process
description: Locate and qualify mineral-scale risk along wet process routes without confusing equilibrium potential, transported solids, and wall deposition.
---

Use this workflow after a NeqSim `ProcessSystem` or multi-area `ProcessModel` has converged for a defined operating case. It applies the merged [process-scale agent](https://github.com/equinor/neqsim/blob/master/.github/agents/process-scale.agent.md), [process-scale skill](https://github.com/equinor/neqsim/blob/master/.github/skills/neqsim-process-scale/SKILL.md), and its read-only [station helper](https://github.com/equinor/neqsim/blob/master/.github/skills/neqsim-process-scale/scripts/screen_station.py).

The objective is to identify the first observed supersaturated station on each wet route, test credible causes, and preserve the evidence needed to decide whether a prediction is actionable. A positive saturation result is not by itself proof of precipitation, transport, deposition, fouling rate, or time to plug.

## Define the case and wet routes

Freeze the converged case before screening. Record the NeqSim commit or release, thermodynamic model, mixing rule, reaction setup, convergence state, and any recycle tolerances.

Trace the actual process connections rather than an equipment list:

1. Use `ProcessSystem.buildGraph()` and stream connections to order stations within one area.
2. For a `ProcessModel`, include boundary streams between areas and verify that every recycle is converged.
3. Sample both sides of pressure letdowns and heat exchangers, separator water outlets, mixed-water nodes, chemical-injection points, wet gas or oil carryover, and recycles.
4. Preserve stream and equipment tags. Reuse an identical shared upstream station once per case.
5. Mark inaccessible internal profiles explicitly. A positive outlet after a negative inlet brackets onset only between those two valid samples.

Do not infer a dry station merely from the equipment type. Check the resolved phase state and the expected carryover route.

## Qualify each station before calculating scale

For every station, retain the sample or assay identity and its units. At minimum, record:

| Evidence | Required basis |
| --- | --- |
| Process state | Temperature in °C, pressure in bara, converged stream identity |
| Water throughput | Solvent-water mass flow in kg/h on the sampled stream basis |
| Water chemistry | Density, calcium/carbonate for calcite, barium/sulfate for barite, and relevant competing ions |
| Carbonate boundary | Alkalinity or dissolved inorganic carbon, pH scale, sampling temperature, and gas/CO₂ boundary |
| Additives | NaOH, MEG, inhibitor, and injected-water amounts on their stated mass, molar, or molality basis |
| Model evidence | Parameter coverage, mineral equilibrium constants, phase identity, and model validity range |
| Numerical evidence | Mass, charge, and elemental closure plus applicable flash, reaction, and CO₂-fugacity residuals |

Distinguish a measured zero from a value below detection and from a missing measurement. Run lower and upper bounds for censored ions. Leave only the affected station or mineral unqualified; continue healthy routes.

A cubic hydrocarbon model with plain water does not create a qualified brine assay. Pair the process temperature, pressure, phase split, and water flow with measured chemistry or a separately qualified electrolyte/geochemical station model.

## Screen once per valid station

The station helper calls `screen_station(tag, fluid, minerals, ThermodynamicOperations, qualification_gaps=gaps)`. It clones the solved fluid, reads one native COMPSALT saturation table, and returns one row per requested mineral. It does not reflash the process.

Use the same mineral set and qualification basis when comparing stations. Store saturation ratio `SR = IAP/Ksp` and `SI = log10(SR)`. Treat values near `SR = 1` as a numerical and data-uncertainty band rather than a sharp field boundary.

Interpret helper status values as follows:

| Status | Meaning |
| --- | --- |
| `at_or_below_saturation` | A finite native saturation ratio is not above one |
| `supersaturated` | A finite native saturation ratio is above one; further evidence is required |
| `no_aqueous_phase` | The solved station has no resolved aqueous phase |
| `unqualified` | Required evidence, phase throughput, model support, or a valid saturation result is missing |

Index results by operating case, route, station, and mineral. Keep null values and the reason supplied by the helper; never replace unavailable evidence with zero.

## Locate onset and test causes

For each route and mineral:

1. Order only valid station samples in the physical flow direction.
2. Report the last valid nonpositive station and first valid positive station.
3. Preserve any unqualified or inaccessible interval between them; do not claim a more precise onset.
4. Compare the first crossing with pressure, temperature, pH, CO₂ fugacity, water blend, carryover, and chemical-dose changes.
5. Rerun one matched hypothesis at a time on an independent process copy. Keep all other independent inputs fixed and reconverge the affected route.
6. Rank hypotheses against deposit mineralogy, time-aligned differential pressure, inspection evidence, and paired upstream/downstream water samples.

Examples include a baseline versus changed NaOH rate, separator pressure, source-water blend, water carryover, or available exchanger-wall temperature. A matched sensitivity supports a mechanism; it does not prove that mechanism caused an observed deposit.

## Quantify only credible hotspots

Use `precipitateScale` on a fresh state for one supported mineral or `precipitateScales` when minerals compete. Check convergence, nonnegative solid amounts, elemental closure, and final saturation.

Report equilibrium solid mass only on the declared water or time basis. A batch amount cannot become kg/h without measured throughput. For a plant total, route depleted dissolved inventory and transported solids through the real splits, removals, mixers, and converged recycles. Count exported or retained solids once across a named control volume.

If solids routing is unknown, report independent local equilibrium potentials and omit the plant total. Wall deposition, adhesion, fouling rate, and time to plug require mineral-specific kinetics, wall conditions, hydrodynamics, and field calibration.

## Result record

The following JSON is an example record, not a calculated or qualified field result.

<!-- process-scale-result-example -->
```json
[
  {
    "case": "baseline",
    "route": "produced-water",
    "station": "LP-separator-water",
    "mineral": "CaCO3",
    "temperature_C": 38.0,
    "pressure_bara": 5.2,
    "aqueous_water_kg_h": 1240.0,
    "SR": 1.61,
    "SI": 0.2068,
    "status": "supersaturated",
    "equilibrium_solid_kg_h": null,
    "reason": null,
    "evidence": "screened"
  }
]
```

Return one record per case, route, station, and mineral. Include model/version, assay identity, qualification gaps, residuals, matched-case changes, and the interval that bounds the first crossing. Record distinct stations screened, saturation-table calls, hotspot solves, and elapsed time when reporting performance.

## Current limitations

- The native COMPSALT path currently substitutes water for aqueous MEG during screening. The helper returns `unqualified` when it detects aqueous MEG. Treat a water-only replacement as a separately labelled sensitivity, not the base result.
- `StreamScaleAnalyzer.fromStream` builds a separate aqueous predictor from an assay. Record its activity model, estimated pH inputs, and CO₂ assumption; missing ions or unknown throughput can produce a zero that is not evidence of no risk.
- Pitzer and electrolyte-CPA calculations require their own parameter, speciation, balance, and evidence gates. Compare like-for-like physical states and pH conventions.
- The helper is agent-workflow source, not a public Java API or a packaged Python entry point.
- No saturation calculation certifies inhibitor performance, deposition rate, equipment integrity, or design acceptability.

## Related documentation

- [Scale prediction API](scale_prediction_api.md)
- [Mineral scale formation](mineral_scale_formation.md)
- [Flow-assurance overview](flow_assurance_overview.md)
- [Chemical compatibility and production chemistry](../chemistry/chemical_compatibility_guide.md)
