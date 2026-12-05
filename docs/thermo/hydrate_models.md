---
title: "Hydrate Models in NeqSim"
description: "This document describes the gas hydrate thermodynamic models implemented in NeqSim for predicting hydrate formation, stability, and phase equilibrium."
keywords: "hydrate, gas hydrate, hydrate formation, hydrate curve, hydrate inhibitor, MEG, methanol, flow assurance, van der Waals, Platteeuw, hydrate equilibrium"
---

This document describes the gas hydrate thermodynamic models implemented in NeqSim for predicting hydrate formation, stability, and phase equilibrium.

For electrolyte water activities, see [Pitzer hydrate equilibrium for brines](pitzer_hydrate_equilibrium.md).
`SystemPitzer` uses `ComponentHydratePitzer` for a consistent aqueous water reference and supports
onset temperature, pressure and curves. Its hydrate amount, ice and subzero calculations are not supported.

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

Structure H experimental data and preliminary system-correlation fits are
available for [parameter qualification](./structure_h_parameter_qualification.md).
They do not enable sH equilibrium or supply qualified sH component parameters.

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

The default hydrate component model compares the water fugacity of sI and sII at the current fluid guest fugacities.
`TPHydrateFlash` updates this selection as guests are withdrawn and the fluid is reflashed. It retains one hydrate
structure; this is not a global Gibbs minimization over simultaneous sI, sII, sH, ice and other solids. The selected
hydrate composition includes both cavity populations and their empty-site fractions. The hydrate phase uses the
host-water lattice for its volume regardless of component order. For a guest loading of $g_i$ moles of
species $i$ per mole of host water, the occupied hydrate has molar volume $V_w/(1+\sum_i g_i)$ and
mass density $(M_w+\sum_i g_i M_i)/V_w$. Here $V_w$ is the lattice volume per mole of host water and
$M_i$ is the molar mass in kg/mol. `getMolarVolume("m3/mol")` and `getDensity("kg/m3")` return SI values.
The unqualified `getMolarVolume()` uses NeqSim's internal volume scale, $10^5$ times m³/mol.
In an incipient flash these describe the prospective crystal. A finite deposit volume requires a hydrate amount. See
[Hydrate flash operations](../thermodynamicoperations/hydrate_flash_operations.md) for equations, diagnostics and limits.

For mixed gases, the structure depends on composition:

```java
// Get the stable hydrate structure (1 = sI, 2 = sII)
int structure = ((PhaseHydrate) fluid.getPhase(PhaseType.HYDRATE)).getStableHydrateStructure();
```

At fixed pressure, the warmer of the two independently converged dissociation temperatures is the
first stable hydrate on cooling for the cases below. The integer temperature overload fixes the
lattice for one call. The next no-argument call compares both lattices again.

| SRK-CPA, 55 bara, one mole of water per mole of feed gas | Fixed sI (K) | Fixed sII (K) | Automatic |
|---|---:|---:|---|
| Methane | 280.476 | 269.363 | sI |
| 94 mol% methane, 6 mol% propane in the gas charge | 279.783 | 291.057 | sII |

### Methane hydrate dissociation with methanol and MEG

The unfitted `SystemSrkCPAstatoil` model with mixing rule 10 was assessed against every distilled-water,
methanol and MEG complete-dissociation point in Semenov et al., Table 1. All 59 points
converged with gas, aqueous liquid and incipient sI. For each of the 59 measured points, independent fixed-sI and fixed-sII solves confirmed that automatic selection returned the warmer dissociation root. At these conditions the calculated temperature was
systematically below the measurement, so the model understates the equilibrium temperature for this dataset.

| Aqueous charge | Points | Signed bias (K) | MAE (K) | Largest absolute error (K) |
|---|---:|---:|---:|---:|
| Distilled water | 5 | −0.174 | 0.174 | 0.201 |
| Methanol, five series from 10 to 50 mass% | 29 | −0.672 | 0.672 | 1.492 |
| MEG, five series from 10 to 50 mass% | 25 | −0.938 | 0.938 | 1.352 |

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

### Ice + hydrate + vapour below the freezing point

`HydrateFormationTemperatureFlash` solves $f_w^H(T,P) = f_w^{\mathrm{ref}}(T,P)$, where the water reference is the
water-rich fluid phase or ice, whichever has the lower water fugacity:

$$
f_w^{\mathrm{ref}} = \min\left(f_w^{\mathrm{aq}},\; f_w^{\mathrm{ice}}\right), \qquad
f_w^{\mathrm{ice}} = f_w^{\mathrm{L,pure}}(T,P)\,\exp\!\left[-\frac{\Delta h_{\mathrm{fus}}}{RT}\left(1-\frac{T}{T_t}\right)
+ \frac{\Delta c_p}{RT}(T_t - T) - \frac{\Delta c_p}{R}\ln\frac{T_t}{T} + \frac{\Delta v_{\mathrm{fus}}(P-P_t)}{RT}\right]
$$

$f_w^{\mathrm{L,pure}}$ is pure liquid water in the fluid model (CPA for `SystemSrkCPAstatoil`), $T_t$ = 273.16 K and
$P_t$ = 611.657 Pa, $\Delta h_{\mathrm{fus}}$ is the database heat of fusion (6010 J/mol), $\Delta c_p$ = 37.12 J/(mol K)
and $\Delta v_{\mathrm{fus}}$ follows from the IAPWS R14-08(2011) melting-curve slope at the triple point.
`ComponentSolid.waterIceToLiquidFugacityRatio(T, P, Δh_fus)` returns the exponential factor and is shared with the
freezing-point flash, so ice and ice-hydrate boundaries use one ice description. Below the freezing point of the
aqueous phase, liquid water is metastable with respect to ice; the hydrate equilibrium is then ice + hydrate + vapour
(I-H-V). An inhibitor or salt lowers the aqueous water fugacity, so ice takes over only below the depressed freezing
point. Ice is evaluated only below 273.2 K, with pure liquid water taken on the liquid root of a one-component
phase of the fluid model, so it also applies when the water reference is the gas: a gas between its frost point
and its liquid-water dew point is supersaturated with respect to ice.

Before this reference was added (December 2026), the calculation followed the metastable liquid-water branch below
0 °C: 263.5 K instead of the measured 244.2 K at 0.971 MPa. Measured on 5 December 2026 against the 19 methane I-H-V
points of the [methane hydrate benchmark](../benchmarks/methane_hydrate_benchmark.md) (Yasuda and Ohmura 2008,
doi:10.1021/je800396v; Hachikubo et al. 2002), with `SystemSrkCPAstatoil`, mixing rule 10:

| Water reference | Points | AADT (K) | Bias (K) | Largest error (K) |
|---|---:|---:|---:|---:|
| Supercooled liquid (before) | 19 | 6.44 | +6.44 | 19.3 |
| Ice when stable (now) | 19 | 0.55 | +0.54 | 1.85 |

On the same data sets Zhu et al. (2023) report 0.73 K for MultiFlash 7.0 and 0.53 K for CSMGem. The two
highest-temperature points (272.80 and 272.90 K) remain liquid-water equilibria, consistent with the measured
quadruple point (272.9 ± 0.2 K, 2.53 MPa). Results above the ice point, and with MEG, are unchanged.
`HydrateFormationTemperatureFlash.isIceReference()` and `HydrateEquilibriumDiagnostics.isIceReference()` report
whether ice set the reference:

<!-- hydrate-models-example: java-ice-hydrate -->
```java
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.saturationops.HydrateFormationTemperatureFlash;
import neqsim.util.exception.IsNaNException;

/**
 * Calculates an ice + hydrate + vapour equilibrium for methane and water at 9.71 bara.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class IceHydrateEquilibriumExample {
  /** Prevents instantiation of this example utility. */
  private IceHydrateEquilibriumExample() {}

  /**
   * Runs the hydrate calculation and checks that ice set the water reference.
   *
   * @param args command-line arguments (unused)
   * @throws IsNaNException if the hydrate calculation cannot return a result
   */
  public static void main(String[] args) throws IsNaNException {
    SystemInterface fluid = new SystemSrkCPAstatoil(244.2, 9.71);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", 1.0 / 0.01801528);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.hydrateFormationTemperature();
    HydrateFormationTemperatureFlash flash = (HydrateFormationTemperatureFlash) operations.getOperation();

    double hydrateTemperatureK = fluid.getTemperature();
    if (!flash.isIceReference() || Math.abs(hydrateTemperatureK - 245.48) > 0.05) {
      throw new IllegalStateException("Expected an ice-hydrate equilibrium near 245.48 K, got " + hydrateTemperatureK);
    }
  }
}
```

`HydrateModelsGuideDocumentationTest` compiles and runs this example; `HydrateIceEquilibriumTest` covers the ice/liquid
fugacity ratio and four measured points.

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
