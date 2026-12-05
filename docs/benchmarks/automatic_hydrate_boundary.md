---
title: "Automatic water and structure selection at hydrate onset"
description: "Calculation and validation of the stable incipient hydrate boundary for methane, mixed gas, MEG and brine."
---

## Calculate and read the result

Call `hydrateFormationTemperature()` with the pressure set, or `hydrateFormationPressure()` with the temperature set. NeqSim updates the other coordinate. For example, start with a configured `fluid` and run

```java
ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.hydrateFormationTemperature();
HydrateEquilibriumDiagnostics result = ops.getHydrateEquilibriumDiagnostics();
double temperatureK = result.getTemperature();
double pressureBar = result.getPressure();
HydrateEquilibriumDiagnostics.WaterReference water = result.getWaterReference();
int structure = result.getHydrateStructure(); // 1 = sI, 2 = sII
```

Import `HydrateEquilibriumDiagnostics` from `neqsim.thermodynamicoperations.flashops.saturationops`. The same getters work after `hydrateFormationPressure()`. `ICE_IH` identifies equilibrium with ice. `AQUEOUS_WATER` identifies water in an aqueous phase, which may contain inhibitors. `FLUID_WATER` also covers water dissolved in gas or oil when an aqueous phase is absent. Inspect `isConverged()` and `getHydrateResidual()` for numerical evidence. A failed diagnostic can identify the water reference as `UNRESOLVED` and structure as 0. The getter throws when the current operation has no hydrate boundary result. A saved result remains unchanged when the fluid or the next operation changes.

### Examples of returned results

For the mixed natural gas examples, the dry gas is 90/7/3 mol% methane/ethane/propane. Mass fractions refer to the gas-free solution; e-CPA uses explicit charge-balanced ions. These are computed examples.

| Feed | Pressure (bara) | Temperature (K) | Water reference | Structure |
| --- | ---: | ---: | --- | --- |
| Methane + water (SRK-CPA) | 9.71 | 244.41 | Ice Ih | sI |
| Natural gas + water (SRK-CPA) | 6.00 | 269.46 | Ice Ih | sII |
| Natural gas + 20 wt% MEG (SRK-CPA) | 6.00 | 266.53 | Aqueous water | sII |
| Natural gas + 3.5 wt% NaCl (e-CPA) | 6.00 | 269.46 | Ice Ih | sII |
| Natural gas + 20 wt% MEG + 3.5 wt% NaCl (e-CPA) | 6.00 | 263.74 | Aqueous water | sII |
| Same inhibited feed (e-CPA) | 2.50 | 251.91 | Ice Ih | sII |

### What the solver compares

Each trial flashes the fluid, uses guest fugacities to fill cages, and selects the sI or sII lattice with the lower host-water fugacity. It then solves $f_{w,H}=\min(f_{w,\mathrm{fluid}},f_{w,I})$. The fluid term is the actual water fugacity in the flashed solution or, in its absence, in the fluid reference phase. MEG and salts affect this term through the EOS. A subzero temperature and the mere presence of inhibitors are each insufficient to determine the branch. At the converged point an independent feed flash must reproduce the residual and the water reference (within numerical tolerance at a tie). Pressure uses the same residual in a Brent search bracketed from the starting pressure between 0.01 and 5000 bara.

For the CPA/GF hydrate family, pure ice fugacity is obtained from the sI empty-lattice fugacity divided by the exponential of the dimensionless empty-lattice/ice chemical potential difference in the [methane ice model](methane_ice_hydrate.md). This **one pure-ice reference** is shared by both structures and all gas compositions. Calibration with methane does not substitute dry methane for the actual guests. For the conventional SRK/PVTsim family, integrate fusion relative to the model's pure liquid fugacity. With $x=273.15/T$, the log ice/liquid fugacity ratio is $-6010(1/T-1/273.15)/R+37.29(x-1-\ln x)/R+\Delta v(P-P_0)/(RT)$, with $\Delta v=1.63\times10^{-6}$ m³/mol, $P_0=1$ bar, and pressure in Pa for the volume term.

An ice root below 240 K or above 2000 bar is rejected. The upper pressure bound excludes higher-pressure ice polymorphs and is not a validation range. The code avoids the ice calculation above 278.15 K; that numerical shortcut is above the model crossover. The actual crossover follows the fugacities. Near melting the independent CPA lattice, ice and fluid models can disagree with the physical phase assignment. One rich-gas point measured at 271.00 K and 7.11 bar is predicted at **273.26 K** on the GF ice branch, slightly above the normal melting point. Use measured boundaries near the crossover when phase identity is critical.

The returned boundary describes incipient hydrate with fluid guest fugacities. There is no bulk ice inventory or freeze-concentration mass balance, and the returned fluid split is the reference TP flash. Salt crystallization, ice polymorphs other than Ih, structure H, kinetics and all-solid Gibbs minimization are outside scope. The Pitzer implementation retains its existing above-freezing Henry-reference limits and liquid-water selection. Its results are available through the same getter. For a deliberately metastable fluid branch use `setFluidReferenceOnly(true)` on the underlying temperature or pressure flash before `run()`. The legacy integer temperature argument 0 remains the freezing-point operation.

## Measured-data validation

The following are point-weighted mean absolute temperature errors at the experimental pressures. The mixed-gas paper supplies final gas compositions point by point. The regression feed uses ten moles of dry gas with one kilogram of water, so the flashed gas is an approximation to those compositions. No guest parameters were fitted to these data.

| Reference dataset | Points | Model | Temperature error (K) | Other evidence |
| --- | ---: | --- | ---: | --- |
| Methane I-H-V from [#5606](https://github.com/equinor/neqsim/pull/5606) | 19 | SRK-CPA/GF | 0.345 | All returned ice. Fluid-only error 6.437 K. |
| Methane Lw-H-V from #5606 | 430 | SRK-CPA/GF | 0.210 | 428 fluid, 2 ice close to the quadruple point. |
| Methane + MEG from #5606 | 61 | SRK-CPA/GF | 0.719 | All returned fluid water; unchanged temperature predictions. |
| [Yasuda, Ogawa & Ohmura (2010)](https://doi.org/10.1021/je900363n), Table 2, approximately 90/7/3 gas | 10 | SRK/PVTsim / SRK-CPA/GF | 0.903 / 2.759 | Mean absolute pressure error at measured temperatures 3.96% / 13.00%. |
| Same paper, Table 3, approximately 99.48/0.5/0.02 gas | 10 | SRK/PVTsim / SRK-CPA/GF | 1.516 / 0.941 | Pressure errors 5.85% / 4.55%. |
| [Methane + 5 wt% NaCl, Table 5](https://pmc.ncbi.nlm.nih.gov/articles/PMC7655815/) | 5 | electrolyte CPA/GF | 0.575 | All liquid, 6.78% mean absolute pressure error. |

All 20 mixed-gas measurements returned the ice reference in both families. The GF rich-gas predictions are systematically warm, with a maximum deviation of 3.49 K. The two methane measurements labelled liquid for which the automatic result selected ice are at 24.82 and 25.30 bar; the phase label is not an input to the solver. Round trips on the complete 510-point set recover input pressures within 0.001%. Round trips establish inversion consistency, separately from accuracy against measured pressures.

Tests additionally cover mixed gas with MEG/NaCl and added KCl or CaCl₂, on both sides of the transition. These combined-inhibitor cases check branch selection, material and charge balance, and round trips; they do not provide experimental accuracy bounds for those brines. The offline numerical and public-result regressions are in `HydrateAutomaticWaterReferenceTest`.
