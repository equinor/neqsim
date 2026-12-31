---
title: "Fixed-pH scale speciation against PHREEQC"
description: "Compare electrolyte CPA and Pitzer free-ion activities, carbonate speciation and calcite, gypsum and anhydrite precipitation in dilute and concentrated brines."
---

# Fixed-pH scale speciation against PHREEQC

The independent calculation starts with analytical sodium, calcium, magnesium, chloride, total sulfate and total inorganic carbon. The initial solution is speciated at fixed hydrogen-ion activity. Calcite, gypsum and anhydrite can then precipitate from zero initial solid inventory. The benchmark compares initial and final free species, mineral saturation indices and solid moles separately. Aqueous species are reported in mol/kg of remaining solvent water. Solid amounts refer to an initial kg of solvent water, equivalent to one litre of feed for the explicitly assumed 1.000 kg solvent/L conversion used here.

## Independent reference

Run [the PHREEQC input](../../neqsim-process/src/test/resources/neqsim/pvtsimulation/flowassurance/reactive_scale_pitzer_reference.pqi) using IPhreeqc 3.7.3 with the USGS 3.9.0-17591 `pitzer.dat` source (Git blob `324f852784be84650b77bd7f07f8316aafd8188b`). The reference used the [existing compatibility conversion](../../neqsim-process/src/test/resources/neqsim/thermo/phase/reactive-carbonate/generate_reference.py). This removes comments, non-ASCII source annotations and the unused gas and mean-gamma sections, retaining the source aqueous, mineral and Pitzer definitions. The converted database SHA-256 is `39ff6edf3f25416df4bbabbfd31661d7a6ae8a5988d95cf924da5d01a8dfd82c`. [USGS source](https://github.com/phreeqc-dev/phreeqc3/blob/b0b3be767158ccc3322d2c816625cf470045e67e/database/pitzer.dat)

Each input uses an unscaled hydrogen activity convention (`-macinnes false`), solution pressure in atm and concentrations in mol/kg water. Measured analytical ions are preserved. The initial specified pH can leave a charge residual. During precipitation the reference holds pH by explicitly titrating NaOH with `Fix_H+`. NeqSim holds pH with a proton reservoir while conserving analytical spectator ions. These are slightly different buffering experiments. The reference can add as much as 3.63 mmol NaOH/kg initial solvent in the saline case. No measured reservoir or titrant dose is implied. The models also retain their native mineral constants, allowing this comparison to expose phase-boundary differences.

| Reference case | T (°C) | Na (mol/kg water) | pH | Feed SI calcite / gypsum / anhydrite | Calcite / gypsum / anhydrite precipitated (mmol/initial kg water) |
|---|---:|---:|---:|---|---|
| Dilute control | 25 | 0.001 | 7.0 | −2.787 / −3.584 / −3.934 | 0 / 0 / 0 |
| Saline control | 25 | 0.500 | 7.6 | +1.297 / +0.629 / +0.297 | 3.572 / 53.754 / 0 |
| Concentrated control | 60 | 3.000 | 7.0 | +0.961 / +0.380 / +0.523 | 1.604 / 0 / 46.052 |
| Zhetybai formation | 60 | 2.305 | 7.0 | +0.708 / −2.503 / −2.366 | 0.263 / 0 / 0 |
| Zhetybai injection | 60 | 0.157 | 7.0 | +0.148 / −0.433 / −0.397 | 0.786 / 0 / 0 |
| Zhetybai 50:50 by volume | 60 | 1.231 | 7.0 | +1.033 / −0.164 / −0.083 | 1.782 / 0 / 0 |

The [frozen reference values](../../neqsim-process/src/test/resources/neqsim/pvtsimulation/flowassurance/reactive_scale_pitzer_reference.csv) include both stages and the individual magnesium carbonate, magnesium hydroxide, carbonic, carbonate and bisulfate species. All six cases use the same database and equilibrium phase list. There are no fitted parameters. For example, dissolving totals of 95 mmol Ca, 90 mmol sulfate and 4 mmol inorganic carbon in the saline control leaves 37.745, 36.314 and 0.429 mmol/kg remaining water at equilibrium. Independent saturation and precipitate amounts from a simulator are inter-model checks.

## How closely the two activity models reproduce the reference

| Run | Pitzer calcite / gypsum / anhydrite (mmol/initial L) | Electrolyte CPA-MM calcite / gypsum / anhydrite (mmol/initial L) |
|---|---|---|
| Dilute | 0 / 0 / 0 | 0 / 0 / 0 |
| Saline | 3.619 / 52.506 / 0 | 3.462 / 53.571 / 0 |
| Concentrated | 1.547 / 0 / 51.986 | 1.506 / 0 / 58.312 |
| Zhetybai formation | 0.257 / 0 / 0 | 0.249 / 0 / 0 |
| Zhetybai injection | 0.575 / 0 / 0 | 0.443 / 0 / 0 |
| Zhetybai 50:50 | 1.762 / 0 / 0 | 1.692 / 0 / 2.990 |

Pitzer reproduces the initial molalities of nine species (Ca²⁺, Mg²⁺, SO₄²⁻, HSO₄⁻, HCO₃⁻, CO₃²⁻, CO₂, MgCO₃⁰ and MgOH⁺) within 1.4% across the three synthetic feeds. The maximum discrepancy reaches 5.3% for the field analyses at 50 bara. The aqueous reaction constants in NeqSim use their one-atmosphere temperature expressions. After solids redistribute the inventories, the largest individual Pitzer species discrepancy in this matrix is about 16.3%. The native sulfate solid correlations differ between models. In the 3 mol/kg NaCl case, Pitzer overpredicts anhydrite by 5.93 mmol/L (12.9%). Both models reach anhydrite saturation, at which the calculated gypsum SI is −0.273 in NeqSim and −0.141 in PHREEQC. Pitzer reproduces the PHREEQC solid assemblage in all six cases, although the smaller injection-water calcite amount differs by 26.9%.

Electrolyte CPA-MM reproduces the dilute reference's seven represented free species within 2.7%. The EOS omits the explicit MgCO₃⁰ and MgOH⁺ species and has larger errors in concentrated brines. In the 3 mol/kg NaCl control the initial anhydrite SI difference is +0.30 and the resulting anhydrite overprediction is 27%. In the Zhetybai 50:50 mixture the EOS predicts a small anhydrite precipitation while both Pitzer calculations leave the brine undersaturated. These differences limit use of this EOS route for concentrated-brine sulfate-treatment decisions. Agreement in elemental balance alone measures numerical conservation.

The [checks against PHREEQC](../../neqsim-process/src/test/java/neqsim/pvtsimulation/flowassurance/ReactiveScaleReferenceTest.java) reconstruct Ca, Mg, S, C and gypsum water from public outputs. They enforce separate limits on the initial free species, saturation indices, final dissolved species and solid amounts. The [gypsum brine-mixing experiment](gypsum_brine_mixing_experiment.md) compares dissolved calcium measurements and X-ray identification of the precipitate.

## Held-out water pair

Trukhin et al. report the following Zhetybai analyses in Table 1. The precipitation calculations above use 60 °C, 50 bara and pH 7 as sensitivity assumptions. For each endmember Na+K is represented as sodium, and the bicarbonate value is converted to moles of inorganic carbon. These analytical choices and the assumed solvent-per-litre conversion affect activities.

Raw analyses with all carbonate represented as bicarbonate have charge residuals of −5.92 and −1.62 milliequivalents/L. The fixture retains the reported concentrations rather than balancing by modifying a measured analyte. [Trukhin et al. (2025), Table 1](https://doi.org/10.31857/S0869769825030146)

| mg/L unless stated | Formation | Injection |
|---|---:|---:|
| TDS (g/L) | 184 | 14 |
| Na + K | 53,000 | 3,600 |
| Ca | 11,500 | 350 |
| Mg | 4,500 | 750 |
| Cl | 115,400 | 6,000 |
| Sulfate | 5 | 3,100 |
| Bicarbonate | 20 | 220 |

The endmembers are held-out field compositions, and the equal-volume blend is a calculation. The paper reports neither coincident free-ion concentrations nor saturation indices or precipitated amounts for those samples at the assumed state. Agreement with this exercise does not qualify a field treatment, reservoir pH, or deposit mass.
