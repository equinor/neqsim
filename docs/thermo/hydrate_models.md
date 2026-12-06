---
title: "Hydrate Models in NeqSim"
description: "This document describes the gas hydrate thermodynamic models implemented in NeqSim for predicting hydrate formation, stability, and phase equilibrium."
keywords: "hydrate, gas hydrate, hydrate formation, hydrate curve, hydrate inhibitor, MEG, methanol, flow assurance, van der Waals, Platteeuw, hydrate equilibrium"
---

This document describes the gas hydrate thermodynamic models implemented in NeqSim for predicting hydrate formation, stability, and phase equilibrium.

For electrolyte water activities, see [Pitzer hydrate equilibrium for brines](pitzer_hydrate_equilibrium.md).
`SystemPitzer` uses `ComponentHydratePitzer` for a consistent aqueous water reference and supports
onset temperature, pressure and curves. Its hydrate amount, ice and subzero calculations are not supported.

For the GF and PVTsim hydrate models, call `hydrateFormationTemperature()` or
`hydrateFormationPressure()` to select the stable water reference and hydrate structure.
The water reference can be aqueous water, water vapor in gas, water in another fluid phase, or ice Ih.
Read it and the selected lattice (sI, sII or sH) from `ops.getHydrateEquilibriumDiagnostics()`.
The [automatic hydrate boundary guide](../benchmarks/automatic_hydrate_boundary.md) gives
a runnable example, model limits and measured errors for methane, mixed gas, MEG and brine.
For the finite amount of hydrate in a gas when ice is absent, use `gasHydrateTPflash()`.

For binary methane and water **known to coexist with ice Ih**, the explicit
[ice–hydrate–vapor queries](../benchmarks/methane_ice_hydrate.md) assume coexistence over
240–272.85 K. They return a temperature in kelvin or an absolute pressure in bar and leave the feed unchanged.

## Table of Contents

- [Overview](#overview)
- [Hydrate Structures](#hydrate-structures)
- [Thermodynamic Framework](#thermodynamic-framework)
- [Available Hydrate Models](#available-hydrate-models)
  - [van der Waals-Platteeuw Model](#van-der-waals-platteeuw-model)
  - [CPA Hydrate Model (Statoil/Equinor)](#cpa-hydrate-model-statoilequinor)
  - [PVTsim Hydrate Model](#pvtsim-hydrate-model)
  - [Ballard Model](#ballard-model)
  - [Kluda Model](#kluda-model)
- [Component Parameters](#component-parameters)
- [Hydrate Inhibitors](#hydrate-inhibitors)
- [Usage Examples](#usage-examples)
- [References](#references)

---

## Overview

Gas hydrates (clathrate hydrates) are ice-like crystalline compounds formed when water molecules create cage structures that encapsulate gas molecules (guest molecules) under high pressure and low temperature conditions. NeqSim provides comprehensive models for:

- Hydrate phase equilibrium calculations
- Hydrate formation temperature and pressure prediction
- Multi-phase flash with hydrate phase
- Hydrate inhibitor dosing calculations
- Cavity occupancy calculations

---

## Hydrate Structures

NeqSim supports two common hydrate crystal structures:

Methane and water with methylcyclohexane, neohexane or isopentane can also form sH. See the [parameter fit, worked example and independent pressure errors](./structure_h_parameter_qualification.md).

### Structure I (sI)

| Property | Small Cavity (5¹²) | Large Cavity (5¹²6²) |
|----------|-------------------|---------------------|
| Coordination Number | 20 | 24 |
| Cavity Radius (Å) | 3.95 | 4.33 |
| Number per Unit Cell | 2 | 6 |
| Water per Cavity | 1/23 | 3/23 |

**Typical Guest Molecules:** Methane, ethane, CO₂, H₂S

**Unit Cell Formula:** 46 H₂O · 8 guest molecules (2 small + 6 large cavities)

### Structure II (sII)

| Property | Small Cavity (5¹²) | Large Cavity (5¹²6⁴) |
|----------|-------------------|---------------------|
| Coordination Number | 20 | 28 |
| Cavity Radius (Å) | 3.91 | 4.73 |
| Number per Unit Cell | 16 | 8 |
| Water per Cavity | 2/17 | 1/17 |

**Typical Guest Molecules:** Propane, isobutane, natural gas mixtures

**Unit Cell Formula:** 136 H₂O · 24 guest molecules (16 small + 8 large cavities)

### Structure Selection

The default model compares sI and sII at the current guest fugacities and includes sH for supported methane–promoter ternaries.
`TPHydrateFlash` updates this selection as guests are withdrawn and the fluid is reflashed. It retains one hydrate
structure; this is not a global Gibbs minimization over simultaneous sI, sII, sH, ice and other solids. The selected
hydrate composition includes all cavity populations and their empty-site fractions. The hydrate phase uses the
host-water lattice for its volume regardless of component order. For a guest loading of $g_i$ moles of
species $i$ per mole of host water, the occupied hydrate has molar volume $V_w/(1+\sum_i g_i)$ and
mass density $(M_w+\sum_i g_i M_i)/V_w$. Here $V_w$ is the lattice volume per mole of host water and
$M_i$ is the molar mass in kg/mol. `getMolarVolume("m3/mol")` and `getDensity("kg/m3")` return SI values.
The unqualified `getMolarVolume()` uses NeqSim's internal volume scale, $10^5$ times m³/mol.
In an incipient flash these describe the prospective crystal. A finite deposit volume requires a hydrate amount. See
[Hydrate flash operations](../thermodynamicoperations/hydrate_flash_operations.md) for equations, diagnostics and limits.

For mixed gases, the structure depends on composition:

```java
HydrateEquilibriumDiagnostics onset = ops.hydrateFormationTemperatureWithDiagnostics();
int structure = onset.getHydrateStructure(); // 1 = sI, 2 = sII, 3 = sH
HydrateEquilibriumDiagnostics.WaterReference water = onset.getWaterReference();
```

At fixed pressure, the warmer of the two independently converged dissociation temperatures is the
first stable hydrate on cooling for the cases below. The integer temperature overload fixes the
lattice for one call. The next no-argument call compares all eligible lattices again.

| SRK-CPA, 55 bara, one mole of water per mole of feed gas | Fixed sI (K) | Fixed sII (K) | Automatic |
|---|---:|---:|---|
| Methane | 280.476 | 269.363 | sI |
| 94 mol% methane, 6 mol% propane in the gas charge | 279.783 | 291.057 | sII |

### Methane hydrate dissociation with methanol and MEG

The unfitted `SystemSrkCPAstatoil` model with mixing rule 10 was assessed against every distilled-water,
methanol and MEG complete-dissociation point in Semenov et al., Table 1. All 59 points
converged with gas, aqueous liquid and incipient sI. For each of the 59 measured points, independent fixed-sI and fixed-sII solves confirmed that automatic selection returned the warmer dissociation root. At these conditions the calculated temperature was
systematically below the measurement, so the model understates the equilibrium temperature for this dataset.
The MEG row uses the water–MEG pair fitted to binary data
([below](#srk-cpa-watermeg-pair-fitted-to-binary-water--meg-data)); the previous pair gave −0.938 K bias,
0.938 K MAE and 1.352 K largest error.

| Aqueous charge | Points | Signed bias (K) | MAE (K) | Largest absolute error (K) |
|---|---:|---:|---:|---:|
| Distilled water | 5 | −0.174 | 0.174 | 0.201 |
| Methanol, five series from 10 to 50 mass% | 29 | −0.672 | 0.672 | 1.492 |
| MEG, five series from 10 to 50 mass% | 25 | −0.460 | 0.492 | 0.908 |

The tested equilibrium endpoints span 248.34–285.01 K and 4.77–8.84 MPa absolute. The authors
report expanded uncertainties of 0.1 K and 0.02 MPa (coverage factor 2). Errors above 0.1 K matter
even when the water fugacity residual is small. The three-point regression tolerance of 0.01 K
detects numerical changes relative to this baseline. It is independent of experimental accuracy.

The model uses the weighed water and inhibitor charges from the authors' equilibrium workbooks.
Total methane is reconstructed by matching the 600 mL cell volume at the measured endpoint with a
hydrate-free TP flash. The subsequent hydrate solve starts from the public API's own temperature guess.
Changing total methane by ±20% at fixed solution charge and pressure moved the calculated temperature by
at most 0.00016 K. The assessment retains the faster 0.5 K/h Me50 run, phase diagnostics and the fraction
of inhibitor in the vapor. Its bounds apply to these methane–water–alcohol systems.

[Pointwise calculations and sensitivity runs](data/semenov_2023_srk_cpa.csv) ·
[Source data, units and reproduction instructions](../../src/test/resources/data/hydrate/README.md) ·
[Semenov et al., Data in Brief](https://doi.org/10.1016/j.dib.2023.108892)

### Peng-Robinson Huron-Vidal calibration for methane hydrate with MEG

For methane–water–MEG hydrate dissociation, the PR-specific water–MEG pair in
`INTER.csv` is loaded by `SystemPrEos` with mixing rule 4. It reduces mean absolute temperature error from
1.22 to 0.53 K on the 61 measurements in [issue #5608](https://github.com/equinor/neqsim/issues/5608).
At 30 mass% MEG and 78.6 bara it gives 273.84 K, compared with 273.02 K for
the previous shared pair and 274.36 K measured. Concentrations use the gas-free
solution mass. All 61 calculations selected aqueous water and structure I.

| Water–MEG interaction, in NeqSim component order | Previous shared pair | PR database pair |
|---|---:|---:|
| Water → MEG, HVGIJ (K) | 1506.30 | 841.24 |
| Water → MEG, HVGIJT (dimensionless) | 4.11000 | 7.13137 |
| MEG → water, HVGJI (K) | −863.30 | −863.30 |
| MEG → water, HVGJIT (dimensionless) | −0.603 | −0.603 |
| HVALPHA (dimensionless) | −0.0145 | −0.0145 |

In rule 4 the directed term is `tau_ij = HVGIJ / T_K + HVGIJT`.
The fit minimizes the sum of the two group mean squared temperature errors.
One group contains 16 Haghighi et al. methane hydrate points at 10–50 mass% MEG.
The second contains six atmospheric water-ice points at 10–60 mass% MEG from
[ASHRAE Handbook 2017, chapter 31, Table 4](https://handbook.ashrae.org/handbooks/F17/SI/f17_ch31/f17_ch31_si.aspx).
The regression uses equal weight per point within each group. Reported
uncertainties are incomplete. The other 45 measurements in the issue had
already been used to compare models and were excluded from the regression.

| Temperature comparison | Points | Previous MAE (K) | PR database MAE (K) |
|---|---:|---:|---:|
| Haghighi hydrate data used in the fit | 16 | 1.731 | 0.584 |
| Other four papers in #5608 | 45 | 1.042 | 0.514 |
| All five papers, 6.9–65 mass% MEG and 21.36–374.48 bara | 61 | 1.222 | 0.533 |
| Semenov et al. (2023), independent MEG hydrate measurements | 25 | 1.324 | 0.520 |
| ASHRAE ice temperatures used in the fit | 6 | 0.752 | 0.463 |

The largest absolute error on the 61 points drops from 3.18 to 1.78 K. At
65 mass% MEG the three-point mean bias shifts from −1.89 to +1.62 K. The five
Semenov pure-water controls give identical temperatures with both models.
The Semenov comparison uses the weighed charges and nominal methane inventories
documented above. The 12 Robinson–Ng measurements carry the source dataset's
quality-C transcription flag.

**Use the calibration for hydrate-temperature studies.** Two phase-equilibrium
checks explain its scope. On 36 Fujita aqueous-MEG measurements the mean
absolute relative total-pressure error falls from 16.94% to 15.01%. On six
Folas ternary states it increases from 188.6% to 271.0% for vapor MEG and
from 36.3% to 49.8% for dissolved methane. The Kruger vapor-MEG error also
increases, from 171.2% to 174.0% across ten measurements. Every PR-HV flash
using this pair sees the change, including vapor–liquid partition calculations.

Create a `SystemPrEos` fluid, add the components and call `setMixingRule(4)`.
For hydrate temperature, enable multiphase and hydrate checking and call
`hydrateFormationTemperatureWithDiagnostics()`. The coefficients load during
fluid setup. The measured accuracy above applies to methane with aqueous MEG.
The study covers neither additional guests or salts nor hydrate pressure at
fixed temperature.

To reproduce the fit, download the
[pinned issue CSV](https://github.com/HaidarAlg/neqsim-parameterfitting/blob/4298b2fd41ef9e3bb8fc201ae984969444f0748d/data/thermodynamics/hydrate/methane-water-MEG.csv)
and run the following from the repository root on Linux or macOS. The script
checks the input digest and compares a fresh database fluid with the previous
shared pair. Omitting `--refit` skips the parameter optimization.

```bash
./mvnw -q -DskipTests compile dependency:build-classpath -Dmdep.outputFile=target/meg-classpath.txt
uv run --project devtools --locked --group optimization-docs python devtools/assess_pr_hv_meg_hydrates.py \
  --classpath "target/classes:$(cat target/meg-classpath.txt)" \
  --issue-data methane-water-MEG.csv --output target/pr_hv_meg_assessment.csv --refit
```

[Pointwise predictions](data/pr_hv_meg_hydrate_assessment.csv) ·
[Partition measurements and feed reconstruction](../../src/test/resources/neqsim/thermo/mixingrule/hv-meg-qualification/README.md) ·
[Aqueous pressure measurements](../../src/test/resources/neqsim/thermo/mixingrule/hv-meg-aqueous/README.md)

### SRK-CPA water–MEG pair fitted to binary water + MEG data

With the previous symmetric SRK-CPA pair (`kij = −0.115`) the water + MEG freezing point was
0.4–2.4 K too low. Ice is pure water, so this error comes from the water activity of the
liquid alone. It has the same pattern as the cold bias on methane hydrates with MEG in
[issue #5608](https://github.com/equinor/neqsim/issues/5608). Row 7227 of `INTER.csv` now
gives a composition-dependent pair. `SystemSrkCPAstatoil` with mixing rule 10 then selects
`classic-CPA_Tx` and mixes the two limits by the water and MEG mole fractions:

| Water–MEG SRK-CPA pair | Previous | Database |
|---|---:|---:|
| Water-rich limit, `cpakijx_SRK` | −0.115 | −0.1101 |
| MEG-rich limit, `cpakjix_SRK` | −0.115 | −0.1386 |
| Symmetric entry `cpakij_SRK` (read only by rules that ignore the limits) | −0.115 | −0.115 |

The two limits are fitted to binary water + MEG data only. Each group has equal weight, and
its residuals are scaled by the nominal uncertainty in brackets:

- six ASHRAE/Dow freezing points at 10–60 mass% MEG (0.3 K); the
  [2025 ASHRAE Handbook](https://handbook.ashrae.org/Handbooks/F25/SI/F25_Ch31/F25_Ch31_si.aspx)
  identifies the table as inhibited ethylene glycol, not an uninhibited binary reference;
- 36 total pressures of Fujita and Kikuchi (1989) at 20–51 mass% MEG and −10 to 60 °C (1.5 %).
  These are converted to water-activity errors by removing the SRK-CPA pure-water vapour-pressure
  error (+4.6 % at −10 °C to −1.0 % at 60 °C, against IAPWS and Murphy and Koop);
- 19 bubble temperatures at 101.3 kPa from Kamihama et al. (2012), 376–463 K (1 K).

No hydrate measurement enters the fit. A temperature-dependent symmetric pair
(`kij = a + b·T`) was also fitted. Fitted to the freezing and Fujita data alone, it raised
the 101.3 kPa boiling error from 0.89 to 2.23 K. With the boiling data included, it fitted the
binary data less well than the composition-dependent pair (cost 2.13 against 1.31). Measured
5 December 2026 on SRK-CPA, mixing rule 10:

| Comparison | Points | Previous MAE | Database MAE | Database bias |
|---|---:|---:|---:|---:|
| Freezing point, fitted (K) | 6 | 1.131 | 0.327 | −0.110 |
| Water activity from Fujita total pressure, fitted (% in ln a<sub>w</sub>) | 36 | 1.60 | 1.18 | −0.73 |
| Bubble temperature at 101.3 kPa, fitted (K) | 19 | 0.885 | 0.350 | +0.170 |
| Methane hydrate, five papers of #5608, 6.9–65 mass% (K) | 61 | 0.719 | 0.442 | −0.206 |
| Methane hydrate, Semenov et al. (2023), 10–50 mass% (K) | 25 | 0.938 | 0.492 | −0.460 |

By MEG concentration, the mean hydrate bias on the 61 points moves from −0.36 to −0.31 K at
10 mass%, −0.84 to −0.63 K at 20 %, −1.12 to −0.65 K at 30 %, −1.22 to −0.54 K at 40 % and
−1.01 to −0.03 K at 50 %. The three 65 mass% points of Mohammadi and Richon (2011) move the
other way, from +0.43 to +1.49 K. No binary measurement covers 65 mass% at their 247–251 K.
At 30 mass% and 78.6 bara the hydrate temperature is 273.74 K, compared with 273.31 K for
the previous pair and 274.36 K measured. The hydrate and Semenov comparisons were made for
every candidate form, so they are a diagnostic rather than an untouched holdout.

Agreement with the fitted freezing data does not imply an improved uninhibited ice line.
Against five independent pure water–MEG freezing points from
[Cordray et al. (1996), Table 1](https://doi.org/10.1016/0378-3812%2895%2902947-8)
at 10–50 mass% MEG, the SRK-CPA MAE increases from 0.54 to 1.25 K. At 50 mass%,
the measured freezing point is −36.80 °C; the database change moves the prediction
from −34.86 to −33.15 °C. Do not take the inhibited-fluid fit as a qualification of
the pure-binary freezing line or apply it to the higher-concentration solid-compound branch.

#### Refit to pure water + MEG data

The pair was refitted with the Cordray et al. ice line in place of the ASHRAE table: 13 points at 10–58.7 mass%,
both laboratories, 0.5 K. The Fujita and Kamihama groups were kept unchanged, and no hydrate data were used. Two
fits were made. The first gives each limit its own temperature coefficient (`cpakijxT_SRK`, `cpakjixT_SRK`). The
second adds the six bubble pressures of Lancia et al. (1996) at 98–122 °C and fits two constant limits, because the
temperature coefficients are not identifiable once those points are included. Measured 6 December 2026 (mean
absolute error / mean bias):

| Comparison | Previous −0.115 | Shipped (ASHRAE) | Pure-binary fit | Pure-binary fit + Lancia |
|---|---:|---:|---:|---:|
| Freezing, Cordray, 13 points (K) | 0.769 / +0.33 | 1.466 / +1.35 | 0.657 / −0.08 | 0.675 / −0.08 |
| Freezing, ASHRAE inhibited, 6 points (K) | 1.131 / −1.13 | 0.327 / −0.11 | 1.641 / −1.64 | 1.641 / −1.64 |
| Water activity, Fujita, 36 points (% ln a<sub>w</sub>) | 1.60 / −1.36 | 1.18 / −0.74 | 1.03 / −0.68 | 1.73 / −1.50 |
| Bubble T at 101.3 kPa, Kamihama, 19 points (K) | 0.885 / −0.29 | 0.350 / +0.17 | 0.479 / −0.04 | 0.981 / +0.98 |
| Bubble P at 98–122 °C, Lancia, 6 points (%) | 10.0 / +7.7 | 9.6 / +7.8 | 11.6 / +10.5 | 8.0 / +5.4 |
| Methane hydrate, 61 points of #5608 (K) | 0.719 / −0.61 | 0.442 / −0.21 | 0.586 / −0.48 | 0.836 / −0.77 |
| Methane hydrate, Semenov et al., 25 points (K) | 0.938 / −0.94 | 0.492 / −0.46 | 0.809 / −0.81 | 1.045 / −1.05 |
| Methane hydrate bias at 65 mass%, 3 points (K) | +0.43 | +1.49 | +0.35 | −1.18 |

The pure-binary fit (`cpakijx_SRK` −0.15863, `cpakjix_SRK` −0.041543, `cpakijxT_SRK` 1.7367e-4,
`cpakjixT_SRK` −2.7145e-4) describes the Cordray and Fujita data better than both other pairs. On the Kamihama
boiling points it is better at or below 400 K (0.306 against 0.611 K for the shipped pair, 8 points) and worse above
400 K (0.605 against 0.161 K, 11 points), so over all 19 points the shipped pair is better. It recovers about half
of the shipped pair's hydrate gain. It also exceeds the 20 % bubble-pressure envelope of
`MegWaterVacuumVleAssessmentTest` at 122 °C (+20.8 %). The pure-binary fit with Lancia (−0.12272, −0.15485)
describes the four binary groups best together, and its hydrate temperatures are colder than with the previous pair.
The Lancia bubble pressures lie about 10 % below what the Kamihama boiling points imply at 122 °C. The binary data
therefore disagree at high temperature, and which set is trusted decides the outcome. Neither of the two fits
supports the shipped pair; its hydrate improvement relies on the inhibited-coolant freezing table. For these fits,
data groups and weights, the water–MEG term accounts for at most about half of the methane hydrate cold bias with
MEG. Row 7227 is unchanged.

The pair also changes phase partition. Against Kruger et al. (2018), the mean absolute
relative error moves from 11.2 to 9.8 % for dissolved methane, from 8.0 to 7.8 % for vapour
MEG and from 9.5 to 10.3 % for vapour water. Against Folas et al. (2007) it moves from
31.1 to 31.5 %, from 19.9 to 20.8 % and from 9.8 to 11.2 %. The fit leaves part of the
cold bias at 20–40 mass% MEG. That part is therefore not explained by the binary
water–MEG term.

`SystemElectrolyteCPAstatoil` reads the new composition limits for water–MEG only.
`SystemElectrolyteCPAMM` already reads the database composition limits. The other Statoil e-CPA
pairs, including TEG–water and TEG–methane, keep their prior symmetric values even when water–MEG
selects the composition-dependent rule. No TEG coefficients have been refitted in this change.
In the ion-free lean-TEG checks of [Trancoso et al., Table 5](https://doi.org/10.1021/acs.jced.2c00597)
(runs 4 and 9, below 0.5 mass% water in the liquid feed), the retained Statoil e-CPA predicts dissolved
methane within 1.2% relative of the measurements, but underpredicts gas water by over 50%. These
checks do not qualify the model for gas-water predictions or salt-containing TEG.

To reproduce both pure-binary fits and the comparison of all four pairs, download the pinned issue CSV linked in
the PR-HV section above and run from the repository root on Linux or macOS. With `--refit` the script stops unless
each fit reproduces the stored coefficients (limits within 5e-5, temperature coefficients within 5e-8), and the
comparison then uses the fitted values:

```bash
./mvnw -q -DskipTests compile dependency:build-classpath -Dmdep.outputFile=target/meg-classpath.txt
uv run --project devtools --locked --group optimization-docs python devtools/assess_srk_cpa_meg.py \
  --classpath "target/classes:$(cat target/meg-classpath.txt)" \
  --issue-data methane-water-MEG.csv --output target/srk_cpa_meg_assessment.csv --refit
```

[Pointwise comparison](data/srk_cpa_meg_assessment.csv) ·
[Binary water + MEG measurements](../../src/test/resources/neqsim/thermo/mixingrule/cpa-meg-water/README.md) ·
[Regression test](../../src/test/java/neqsim/thermo/mixingrule/CpaWaterMegInteractionTest.java)

---

## Thermodynamic Framework

### van der Waals-Platteeuw Theory

NeqSim implements the classical van der Waals-Platteeuw (vdWP) statistical thermodynamic model as the foundation for hydrate calculations.

The chemical potential difference between water in hydrate and empty hydrate lattice:

$$\Delta\mu_w^H = -RT \sum_{i=1}^{N_{cav}} \nu_i \ln\left(1 - \sum_{j=1}^{N_g} Y_{ij}\right)$$

where:
- $\nu_i$ = number of type $i$ cavities per water molecule
- $Y_{ij}$ = fractional occupancy of guest $j$ in cavity type $i$

### Cavity Occupancy (Langmuir Adsorption)

The cavity occupancy follows the Langmuir isotherm:

$$Y_{ij} = \frac{C_{ij} f_j}{1 + \sum_{k=1}^{N_g} C_{ik} f_k}$$

where:
- $C_{ij}$ = Langmuir constant for guest $j$ in cavity $i$
- $f_j$ = fugacity of guest component $j$

### Langmuir Constants

The Langmuir constants are calculated from the cell potential:

$$C_{ij}(T) = \frac{4\pi}{k_B T} \int_0^{R_{cell}} \exp\left(-\frac{w(r)}{k_B T}\right) r^2 dr$$

where $w(r)$ is the spherically averaged Kihara cell potential.

---

## Available Hydrate Models

### Which model a fluid system uses

`setHydrateCheck(true)` creates the hydrate phase with `new PhaseHydrate(system)`, which selects the cavity model
from the **class family** of the fluid system (`PhaseHydrate.hydrateModelFor`). `PhaseHydrate.getHydrateModel()`
reports the choice.

| Fluid system | Hydrate model | Component class |
|---|---|---|
| `SystemSrkCPA` and all subclasses: `SystemSrkCPAs`, `SystemSrkCPAstatoil`, `...FullyImplicit`, `...Reduced`, `...FullyImplicitReduced`, `...BroydenImplicit`, `...AndersonMixing`, `...AndersonReduced`, `SystemElectrolyteCPAMM` | CPA | `ComponentHydrateGF` |
| `SystemElectrolyteCPAstatoil`, `SystemElectrolyteCPA`, `SystemElectrolyteCPAAdvanced` | CPA | `ComponentHydrateGF` |
| `SystemPitzer` | Pitzer | `ComponentHydratePitzer` |
| `SystemPrCPA`, `SystemUMRCPAEoS`, SRK, PR and all other systems | PVTsim | `ComponentHydratePVTsim` |

The CPA cavity parameters were regressed with SRK-CPA, so PR-CPA and UMR-CPA keep the PVTsim parameters.

For brines, `SystemElectrolyteCPAMM` reproduces 43 of 57 measured CO2 hydrate temperatures in NaCl and mixed
chloride brines within 1 K and `SystemElectrolyteCPAstatoil` 18 (NeqSim, 2026-11-29); see
[Electrolyte CPA-MM](electrolyte_cpa_mm.md#gas-hydrate).

Before November 2026 the choice used an exact model-name match, so the CPA solver variants and
`SystemElectrolyteCPAAdvanced` fell back to the PVTsim parameters. Measured on 21 Nov 2026 at 100 bara: methane +
water gave 12.76 °C with `SystemSrkCPAstatoil` but 12.99 °C with `SystemSrkCPAstatoilFullyImplicit`/`Reduced`;
gas + oil + 5 wt% NaCl gave 17.12 °C (e-CPA) versus 17.56 °C (e-CPA-Advanced). All variants now give the
`SystemSrkCPAstatoil` result, so changing the CPA association solver for speed no longer changes the hydrate
temperature. `PhaseHydrateModelSelectionTest` guards this.

The hydrate temperature and pressure operations add the hydrate phase themselves when `setHydrateCheck(true)` has
not been called; calling it explicitly remains the documented pattern.

### CPA Hydrate Model (Statoil/Equinor)

**Class:** `ComponentHydrateGF`, `ComponentHydrateStatoil`

The CPA (Cubic Plus Association) hydrate model is the recommended model for systems containing polar components like water, MEG, and methanol. It uses the CPA equation of state for fugacity calculations.

**Key Features:**
- Accurate for inhibitor systems (MEG, methanol, ethanol)
- Consistent with CPA mixing rules
- Validated for North Sea gas compositions
- Supports explicit electrolyte inventories in gas-aqueous and gas-oil-aqueous phase splits

**Usage:**
```java
SystemInterface fluid = new SystemSrkCPAstatoil(273.15, 100.0);
fluid.addComponent("methane", 0.9);
fluid.addComponent("water", 0.1);
fluid.setMixingRule(10);  // CPA mixing rule
fluid.setHydrateCheck(true);
```

#### Electrolyte CPA hydrate equilibrium

Use `SystemElectrolyteCPAstatoil` when the aqueous phase contains explicit ions. Hydrate formation-temperature
calculations support these material phase configurations:

- gas + aqueous water + salt ions
- gas + oil + aqueous water + salt ions
- gas + aqueous water + thermodynamic inhibitor (for example MEG or methanol) + salt ions
- the same material phase configurations with aqueous reactions, including CO₂-water speciation

The multiphase flash solves the molecular gas-oil-aqueous split on a normalized ion-free basis and then restores the
conserved ion inventory to the aqueous phase. This keeps ions out of gas and oil while satisfying the component balance
$z_i = \sum_p \beta_p x_{i,p}$. Salt and organic inhibitor effects enter the hydrate calculation through the water
fugacity of the converged aqueous phase.

CPA initialization excludes association sites only for components whose overall mole fraction
is at or below the numerical trace cutoff of $10^{-20}$. It uses the current component and total
mole counts before resetting phase compositions. A component depleted in a previous phase split
must retain its sites when its overall concentration is material; otherwise solvent reference
fugacities, activities, and the resulting salt inhibition can be corrupted.

For a reactive fluid, call `chemicalReactionInit()` before creating the database and selecting the mixing rule. Phase
and chemical equilibrium are then iterated together. Reactions may change the species inventory—for example, dissolved
CO₂ can form bicarbonate and carbonate—so the coupled flash propagates reaction-adjusted species amounts while
conserving elements and aqueous charge. Fixed salt ions remain confined to the aqueous phase.

If a component is added, removed, or renamed after reaction initialization, repeat
`chemicalReactionInit()`, `createDatabase(true)`, and `setMixingRule(...)`. NeqSim rejects the stale
reaction topology instead of silently applying the earlier reaction set.

```java
SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 + 10.0, 100.0);
fluid.addComponent("methane", 0.75);
fluid.addComponent("ethane", 0.05);
fluid.addComponent("propane", 0.03);
fluid.addComponent("water", 0.12);
fluid.addComponent("MEG", 0.03);
fluid.addComponent("Na+", 0.01);
fluid.addComponent("Cl-", 0.01);
fluid.setMixingRule(10);
fluid.setHydrateCheck(true);

ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
operations.hydrateFormationTemperature();
double hydrateTemperatureC = fluid.getTemperature("C");
```

Add C5+ components to the same fluid when a separate oil or condensate phase must be included. The hydrate calculation
uses guest fugacities from the gas phase and water fugacity from the water-rich aqueous phase.

For reactive CO₂-water brine:

```java
SystemInterface reactiveFluid = new SystemElectrolyteCPAstatoil(273.15 + 10.0, 100.0);
reactiveFluid.addComponent("methane", 0.70);
reactiveFluid.addComponent("CO2", 0.05);
reactiveFluid.addComponent("water", 0.23);
reactiveFluid.addComponent("Na+", 0.01);
reactiveFluid.addComponent("Cl-", 0.01);
reactiveFluid.chemicalReactionInit();
reactiveFluid.createDatabase(true);
reactiveFluid.setMixingRule(10);
reactiveFluid.setMultiPhaseCheck(true);
reactiveFluid.setHydrateCheck(true);

ThermodynamicOperations reactiveOperations = new ThermodynamicOperations(reactiveFluid);
reactiveOperations.hydrateFormationTemperature();
```

### PVTsim Hydrate Model

**Class:** `ComponentHydratePVTsim`

The default hydrate model based on the PVTsim approach, suitable for hydrocarbon-water systems.

**Key Features:**
- Fast convergence
- Good accuracy for typical natural gas compositions
- Extensive validation against experimental data

**Usage:**
```java
SystemInterface fluid = new SystemSrkEos(273.15, 100.0);
fluid.addComponent("methane", 0.9);
fluid.addComponent("water", 0.1);
fluid.setMixingRule("classic");
fluid.setHydrateCheck(true);
```

### Ballard Model

**Class:** `ComponentHydrateBallard`

Based on the work of Ballard (2002), this model uses an improved approach for Langmuir constant calculation.

### Kluda Model

**Class:** `ComponentHydrateKluda`

Alternative hydrate model with different parameterization for specific applications.

---

## Component Parameters

Hydrate-specific parameters are stored in the component database:

| Parameter | Description | Unit |
|-----------|-------------|------|
| `LJdiameterHYDRATE` | Lennard-Jones diameter for hydrate cavity | Å |
| `LJepsHYDRATE` | Lennard-Jones energy parameter | K |
| `sphericalCoreRadius` | Kihara spherical core radius | Å |

### Hydrate Formers

Components that can occupy hydrate cavities (hydrate formers):

| Component | Structure | Small Cavity | Large Cavity |
|-----------|-----------|--------------|--------------|
| Methane | sI, sII | ✓ | ✓ |
| Ethane | sI | - | ✓ |
| Propane | sII | - | ✓ |
| i-Butane | sII | - | ✓ |
| CO₂ | sI | ✓ | ✓ |
| H₂S | sI, sII | ✓ | ✓ |
| Nitrogen | sII | ✓ | ✓ |

Check if a component is a hydrate former:
```java
boolean isFormer = fluid.getPhase(0).getComponent("methane").isHydrateFormer();
```

---

## Hydrate Inhibitors

NeqSim supports thermodynamic hydrate inhibitors that shift the hydrate equilibrium curve:

### Supported Inhibitors

| Inhibitor | Common Name | Effect |
|-----------|-------------|--------|
| MEG | Monoethylene glycol | Lowers hydrate temperature |
| TEG | Triethylene glycol | Lowers hydrate temperature |
| methanol | Methanol | Strong temperature depression |
| ethanol | Ethanol | Moderate temperature depression |
| NaCl | Salt | Salinity effect |

### Hu-Lee-Sum Universal Correlation

NeqSim implements the Hu-Lee-Sum universal correlation for hydrate suppression temperature (AIChE Journal 2017, 2018). This correlation relates hydrate temperature depression to water activity:

$$\frac{\Delta T}{T_0 T} = -\beta_{gas} \ln(a_w)$$

Where:
- $\Delta T = T_0 - T$ (temperature suppression in K)
- $T_0$ = hydrate equilibrium temperature without inhibitor (K)
- $T$ = hydrate equilibrium temperature with inhibitor (K)
- $\beta_{gas}$ = gas-specific constant (depends on hydrate structure)
- $a_w$ = water activity in the aqueous phase

### Additive Water Activity Effects

For combined salt + organic inhibitor systems, the water activity effects are **additive**:

$$\ln(a_w^{combined}) = \ln(a_w^{salt}) + \ln(a_w^{OI})$$

Where:
- $a_w^{salt}$ = water activity due to salt
- $a_w^{OI}$ = water activity due to organic inhibitor

This means that combining MEG/methanol with salt gives **more** hydrate inhibition than either alone.

### Electrolyte CPA Model for Combined Inhibitors

The `SystemElectrolyteCPAstatoil` class correctly predicts the additive behavior through fitted organic inhibitor-ion (OI-ion) interaction parameters. These ensure:

| System | Expected Behavior | Model Validation |
|--------|-------------------|------------------|
| MEG + NaCl | Lower hydrate T than MEG alone | ✅ ~16°C additional depression |
| Methanol + NaCl | Lower hydrate T than methanol alone | ✅ ~0.8°C additional depression |
| Ethanol + NaCl | Lower hydrate T than ethanol alone | ✅ Additive effects |

**Example - Combined MEG + Salt Inhibition:**
```java
SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 + 10.0, 100.0);
fluid.addComponent("methane", 0.80);
fluid.addComponent("ethane", 0.05);
fluid.addComponent("water", 0.12);
fluid.addComponent("MEG", 0.03);        // Organic inhibitor
fluid.addComponent("Na+", 0.01);        // Salt (NaCl)
fluid.addComponent("Cl-", 0.01);
fluid.setMixingRule(10);
fluid.setHydrateCheck(true);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.hydrateFormationTemperature();

// Combined effect: MEG + salt gives more depression than either alone
System.out.println("Hydrate T with MEG+salt: " + fluid.getTemperature("C") + " °C");
```

### Inhibitor Calculations

```java
// Calculate required MEG concentration for target temperature
SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 5.0, 80.0);
fluid.addComponent("methane", 0.85);
fluid.addComponent("ethane", 0.05);
fluid.addComponent("water", 0.08);
fluid.addComponent("MEG", 0.02);
fluid.setMixingRule(10);
fluid.setHydrateCheck(true);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);

// Calculate inhibitor concentration needed to prevent hydrate at 5°C
ops.hydrateInhibitorConcentration("MEG", 273.15 + 5.0);
double requiredMEGwt = fluid.getPhase("aqueous").getComponent("MEG").getwtfrac();
```

---

## Usage Examples

### Basic Hydrate Check

The program below is complete Java 8 source. It calculates the hydrate formation temperature at
100 bara and fails closed if the operation returns a non-finite or physically implausible result.
The `main` method propagates `IsNaNException` if the hydrate calculation cannot return a result.

<!-- hydrate-models-example: java-quickstart -->
```java
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Calculates the hydrate formation temperature for a wet gas at 100 bara.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class HydrateFormationQuickStart {
  /** Prevents instantiation of this example utility. */
  private HydrateFormationQuickStart() {}

  /**
   * Runs the hydrate calculation and rejects an invalid result.
   *
   * @param args command-line arguments (unused)
   * @throws IsNaNException if the hydrate calculation cannot return a result
   */
  public static void main(String[] args) throws IsNaNException {
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 5.0, 100.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.04);
    fluid.addComponent("water", 0.03);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.hydrateFormationTemperature();

    double hydrateTemperatureC = fluid.getTemperature("C");
    if (!Double.isFinite(hydrateTemperatureC)
        || hydrateTemperatureC <= -30.0
        || hydrateTemperatureC >= 25.0) {
      throw new IllegalStateException(
          "Unexpected hydrate formation temperature: " + hydrateTemperatureC + " C");
    }
  }
}
```

### Hydrate Equilibrium Curve

```java
// Generate hydrate PT curve
double[] pressures = {10, 20, 50, 100, 150, 200}; // bar
System.out.println("P (bar)\tT_hydrate (°C)");

for (double P : pressures) {
    fluid.setPressure(P);
    fluid.setTemperature(280.0);  // Initial guess
    ops.hydrateFormationTemperature();
    System.out.println(P + "\t" + fluid.getTemperature("C"));
}
```

### Cavity Occupancy

```java
// Get cavity occupancy for each guest molecule
PhaseInterface hydratePhase = fluid.getPhase(PhaseType.HYDRATE);

for (int i = 0; i < hydratePhase.getNumberOfComponents(); i++) {
    if (hydratePhase.getComponent(i).isHydrateFormer()) {
        ComponentHydrate comp = (ComponentHydrate) hydratePhase.getComponent(i);
        double smallCavity = comp.calcYKI(0, 0, hydratePhase);  // Structure I, small cavity
        double largeCavity = comp.calcYKI(0, 1, hydratePhase);  // Structure I, large cavity
        System.out.println(comp.getName() +
            " - Small: " + smallCavity + ", Large: " + largeCavity);
    }
}
```

---

## Electrolyte CPA Hydrate Model Validation

The electrolyte CPA model has been extensively validated for hydrate equilibrium calculations with various inhibitor combinations.

### Test Matrix and Results (December 2024)

| Test Case | Description | Result | Notes |
|-----------|-------------|--------|-------|
| Pure hydrocarbon + water | Basic hydrate formation | ✅ ~20°C at 100 bar | Baseline |
| With NaCl salt | Salt inhibition | ✅ ~4°C depression | Correct salting-out |
| With MEG | Glycol inhibition | ✅ ~22°C depression | Strong inhibition |
| With methanol | Alcohol inhibition | ✅ ~17°C depression | Strong inhibition |
| MEG + NaCl combined | Additive effects | ✅ ~16°C additional | Per Hu-Lee-Sum |
| Methanol + NaCl combined | Additive effects | ✅ ~0.8°C additional | Per Hu-Lee-Sum |
| Natural gas with N₂ | Inert gas | ✅ Correct hydrate T | N₂ partitioning |
| Gas-condensate with oil | Heavy fractions | ✅ ~19°C at 100 bar | C4+ handling |
| Offshore scenario | Full complexity | ✅ Complete solution | All components |

### Water Activity Validation (Hu-Lee-Sum Correlation)

The model correctly predicts additive water activity behavior:

| System | Water Activity (a_w) | ln(a_w) |
|--------|---------------------|---------|
| Pure water reference | 0.997 | -0.003 |
| With NaCl only | 0.662 | -0.413 |
| With MEG only | 0.649 | -0.432 |
| Combined MEG + NaCl | 0.413 | -0.884 |
| **Expected additive** | - | **-0.843** |

The actual combined ln(a_w) of -0.884 is slightly more negative than the expected -0.843, indicating the model predicts **slightly stronger than additive** inhibition, which is physically reasonable.

### Gas-Ion Interaction Parameters

Electrolyte CPA contains legacy gas-ion short-range coefficients whose generic
source basis has not been independently reconstructed. They must not be read as
measured Setschenow coefficients or as blanket hydrate qualification.

The `SystemElectrolyteCPAstatoil` CO2/K+ default has a narrower, reproducible
source basis: the Onda et al. (1970) KCl correlation at 298.15 K. Dholabhai K10
and K15 hydrate points remain independent diagnostics, and no
hydrate-temperature offset is applied. See
[CO2–KCl interaction provenance](./co2_kcl_interaction_provenance.md) for the
coefficient allocation, holdouts, and limitations.

### Organic Inhibitor-Ion Parameters

For combined salt + organic inhibitor systems, explicit OI-ion interaction parameters ensure additive hydrate inhibition:

| Inhibitor | W_cation | W_anion | Notes |
|-----------|----------|---------|-------|
| Methanol | 1.5e-4 | 1.5e-4 | Fitted for additive behavior |
| MEG | 0.0 | 0.0 | Default calculation works |
| Ethanol | 1.3e-4 | 1.3e-4 | Interpolated |

---

## References

1. van der Waals, J.H., Platteeuw, J.C. (1959). "Clathrate Solutions." *Advances in Chemical Physics*, 2, 1-57.

2. Sloan, E.D., Koh, C.A. (2008). *Clathrate Hydrates of Natural Gases*, 3rd ed. CRC Press.

3. Ballard, A.L., Sloan, E.D. (2002). "The next generation of hydrate prediction: I. Hydrate standard states and incorporation of spectroscopy." *Fluid Phase Equilibria*, 194-197, 371-383.

4. Kontogeorgis, G.M., et al. (2006). "Ten Years with the CPA (Cubic-Plus-Association) Equation of State." *Industrial & Engineering Chemistry Research*, 45, 4855-4868.

5. Munck, J., Skjold-Jørgensen, S., Rasmussen, P. (1988). "Computations of the formation of gas hydrates." *Chemical Engineering Science*, 43, 2661-2672.

6. Hu, Y., Lee, B.R., Sum, A.K. (2017). "Universal correlation for gas hydrates suppression temperature of inhibited systems: I. Single salts." *AIChE Journal*, 63(11), 5111-5124. DOI: 10.1002/aic.15868

7. Hu, Y., Lee, B.R., Sum, A.K. (2018). "Universal correlation for gas hydrates suppression temperature of inhibited systems: II. Mixed salts and structure type." *AIChE Journal*, 64(6), 2240-2250. DOI: 10.1002/aic.16generalized

---

## Related Documentation

- [Hydrate Flash Operations](../thermodynamicoperations/hydrate_flash_operations) - Detailed flash calculations
- [Flash Calculations Guide](flash_calculations_guide) - General flash operations
- [CPA Equation of State](ElectrolyteCPAModel) - CPA model details
- [Component Database Guide](component_database_guide) - Component parameters

---

*Last updated: February 2026*
