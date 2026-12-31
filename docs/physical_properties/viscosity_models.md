---
title: Viscosity Models
description: This guide documents the viscosity calculation methods available in NeqSim for gas, liquid, and multiphase systems.
---

This guide documents the viscosity calculation methods available in NeqSim for gas, liquid, and multiphase systems.

## Table of Contents

- [Overview](#overview)
- [Available Models](#available-models)
  - [LBC (Lohrenz-Bray-Clark)](#lbc-lohrenz-bray-clark)
  - [BNS gas viscosity](#bns-gas-viscosity)
  - [Friction Theory](#friction-theory)
  - [PFCT (Pedersen)](#pfct-pedersen)
  - [Polynomial Correlation](#polynomial-correlation)
  - [Reference Fluid Methods](#reference-fluid-methods)
- [Model Selection Guide](#model-selection-guide)
- [Tuning Parameters](#tuning-parameters)
  - [CSP PFCT Parameter Tuning](#csp-pfct-parameter-tuning)
- [Usage Examples](#usage-examples)

---

## Overview

Viscosity describes a fluid's resistance to flow. NeqSim provides several viscosity models suitable for different applications:

**Units:**

- Default output: **Pa·s** (Pascal-seconds)
- Alternative: **cP** (centipoise), where 1 cP = 0.001 Pa·s

**Setting a viscosity model:**
```java
fluid.initPhysicalProperties();
fluid.getPhase("gas").getPhysicalProperties().setViscosityModel("friction theory");
fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("LBC");
fluid.getPhase("gas").initPhysicalProperties();
fluid.getPhase("oil").initPhysicalProperties();
```

Select the model after the flash and initial property calculation, then reinitialize each changed
phase as shown. Model keys are case-sensitive. Unlike conductivity selection, an unsupported
viscosity key leaves the current model unchanged; verify the selected key in tests rather than
assuming a fallback.

---

## Available Models

### Letsou-Stiel saturated-liquid estimator

`Letsou-Stiel` is an opt-in pure-liquid estimator when fitted viscosity data are unavailable.
It uses critical temperature, critical pressure, molar mass and acentric factor. It implements
the polynomial representation of the Letsou-Stiel tables in the [ChemSep book](https://www.chemsep.org/downloads/docs/book2.pdf),
equations 10.158–10.161, also documented by [COCO/TEA](https://www.cocosimulator.org/index_help.php?page=TEA%2Fviscosity.htm).
This is an estimation alternative, not a replacement for a fluid-specific reference correlation.

The supported reduced-temperature interval is $0.76 \leq T/T_c \leq 0.98$.
The result estimates **saturated-liquid** viscosity; selecting it on a compressed-liquid phase
does not add a pressure correction. The implementation refuses mixtures, gas/solid phases,
nonfinite or nonpositive required inputs, and temperatures outside that interval. Selection
validates the current state before replacing the previous model. Establish the liquid phase
with a flash before selecting it. Later out-of-range state changes are rejected by the model;
the existing physical-property initialization handler may log such an exception, so callers
must keep subsequent states inside the supported interval.

**Class:** `LetsouStielViscosity`. Its static `calculateViscosity` API takes temperature and
critical temperature in K, molar mass in kg/mol, critical pressure in **bara**, and returns Pa s.
The inherited liquid-model `getPureComponentViscosity(0)` interface retains mPa s.
No database coefficients or fitted binary interactions are required. No mixture mixing rule
or automatic fallback is claimed.

```java
SystemInterface fluid = new SystemSrkEos(500.0, 40.0);
fluid.addComponent("benzene", 1.0);
fluid.setMixingRule("classic");
new ThermodynamicOperations(fluid).TPflash();
fluid.initProperties();
fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("Letsou-Stiel");
fluid.getPhase("oil").initPhysicalProperties();
double saturatedLiquidEstimatePas = fluid.getPhase("oil").getViscosity("kg/msec");
```

`LetsouStielViscosityTest` executes this example and the independent ethanol example
(400 K, 46.07 g/mol, 516.25 K, 6.383 MPa, acentric factor 0.6371), which gives
0.0002036150875308 Pa s. That is a correlation implementation check, not an experimental
accuracy claim for ethanol or associating liquids. See the [method audit](method_alignment_audit).

The `Viscosity` liquid mixture method uses tabulated `gijvisc` interactions from
the `inter` component-pair table in its Grunberg-Nissan mixing expression.
Pairs without tabulated data use zero interaction. Ions and TBP fractions are
excluded from this pair lookup; their presence does not suppress later valid
component pairs. These parameters affect the liquid mixture method, not the
separate `LBCViscosityMethod` implementation described below.

### LBC (Lohrenz-Bray-Clark)

The Lohrenz-Bray-Clark (1964) method is widely used in reservoir simulation. It combines a dilute gas correlation with a dense fluid polynomial correction.

**Class:** `LBCViscosityMethod`

**Equation:**
$$\eta = \eta^* + \frac{(\eta_r - 0.0001)^4}{\xi}$$

where:

- $\eta^*$ is the dilute gas viscosity
- $\eta_r$ is a function of reduced density
- $\xi$ is the inverse viscosity parameter

The mixture viscosity-reducing parameter uses pseudo-critical (Kay) mixing, as in
Lohrenz, Bray and Clark (JPT, 1964) and Eclipse E300:

$$\xi_m = \frac{T_{pc}^{1/6}}{M^{1/2} P_{pc}^{2/3}}, \quad T_{pc} = \sum_i x_i T_{c,i}, \quad P_{pc} = \sum_i x_i P_{c,i}, \quad M = \sum_i x_i M_i$$

with $T$ in K, $P$ in atm and $M$ in g/mol. The reduced density uses $V_{pc} = \sum_i x_i V_{c,i}$.

The dense fluid contribution uses a polynomial:
$$\eta_r = a_0 + a_1\rho_r + a_2\rho_r^2 + a_3\rho_r^3 + a_4\rho_r^4$$

**Default parameters:** `{0.10230, 0.023364, 0.058533, -0.040758, 0.0093324}`

**Applicable phases:** Gas, Oil

**Best for:**

- Reservoir simulation
- Light to medium oils
- Systems where tuning to lab data is available

**Usage:**
```java
fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("LBC");
fluid.getPhase("oil").initPhysicalProperties();
```

---

### BNS gas viscosity

`SystemBnsEos` selects the BNS calibration of LBC for its gas and dense fluid phases.
It combines Stiel–Thodos dilute-gas viscosity and Herning–Zipperer mixing with the
SPE-229932-MS dense-fluid polynomial. The BNS critical volumes for viscosity include
a molar-mass-dependent hydrocarbon volume and the fitted 2026 helium value. The reduced
density comes from the BNS EOS with its current volume-correction setting. See
[BNS fluid creation](../thermo/fluid_creation_guide.md#53-other-reference-equations)
for setting the composition and initializing physical properties.

---

### Friction Theory

The Quiñones-Cisneros and Firoozabadi (2000) friction theory relates viscosity to the repulsive and attractive pressure contributions from the equation of state.

**Class:** `FrictionTheoryViscosityMethod`

**Equation:**
$$\eta = \eta_0 + \kappa_a P_a + \kappa_{aa} P_a^2 + \kappa_r P_r + \kappa_{rr} P_r^2$$

where:

- $\eta_0$ is the dilute gas viscosity (Chung low-density term + Wilke mixture rule)
- $P_a$ is the attractive pressure from EoS
- $P_r$ is the repulsive pressure from EoS
- $\kappa$ are friction coefficients (EoS-dependent)

**Applicable phases:** Gas, Oil (any EoS-based phase)

**Best for:**

- Wide pressure/temperature ranges
- Near-critical conditions
- When using SRK or PR EoS

**Automatic EoS detection:** The method automatically selects SRK or PR constants based on the phase type.

**Implementation notes in NeqSim (2026 update):**

- SRK and PR friction constants are selected automatically.
- The dilute-gas baseline now uses **Wilke mixing**, which is the standard state-of-practice for mixture dilute viscosities.
- The Chung correction factor $F_c$ includes acentric factor, dipole moment, and component viscosity correction term to better handle polar species.
- The constants were fitted to n-alkanes. **Do not use the method for gas with more than about 5 mol% hydrogen or
  helium.** Pure hydrogen at 25 °C comes out 20% too high at 200 bara and 156% too high at 700 bara, and helium at 25 °C
  and 200 bara is 2.2 times too high. NeqSim logs a warning when the method is selected for such a phase, and
  `FrictionTheoryViscosityMethod.getApplicabilityWarning()` returns the text when logging is disabled.
- If friction theory is called for a non-EoS phase, NeqSim falls back to total pressure as repulsive contribution and zero attractive contribution, with a warning in logs.

**Usage:**
```java
fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("friction theory");
fluid.getPhase("oil").initPhysicalProperties();
```

**Custom constants (advanced use):**
```java
FrictionTheoryViscosityMethod viscModel =
    (FrictionTheoryViscosityMethod) fluid.getPhase("oil")
        .getPhysicalProperties().getViscosityModel();

// Values must come from an independently validated parameter set.
viscModel.setFrictionTheoryConstants(kapac, kaprc, kaprrc, kapa, kapr, kaprr);
```

Here `kapac`, `kaprc`, `kaprrc`, and `kaprr` are scalar `double` values; `kapa` and
`kapr` are `double[][]` matrices. This API replaces the model's complete parameter set and is not
a general fitting shortcut.

---

### PFCT (Pedersen)

The Pedersen Friction Corresponding States Theory uses methane as a reference fluid with shape factors for mixture calculations.

The model can be selected with either `"PFCT"` or `"CSP"`. The `"CSP"` alias is intended for PVT workflows and external reports that label the Pedersen/PFCT viscosity model as CSP viscosity.

**Classes:**

- `PFCTViscosityMethodMod86` - Standard Pedersen method (1987)
- `PFCTViscosityMethodHeavyOil` - Extended for heavy oils

**Equation:**
$$\eta_{mix} = \eta_{ref} \cdot \frac{f_\eta \cdot \alpha_{mix}}{\alpha_0}$$

where:

- $\eta_{ref}$ is the reference fluid (methane) viscosity
- $f_\eta$ is the shape factor ratio
- $\alpha$ are molecular weight correction factors

**Applicable phases:** Gas, Oil

**Best for:**

- Petroleum mixtures with characterized fractions
- Heavy oil systems (use `"PFCT-Heavy-Oil"`)
- Wide-range predictions
- PVT viscosity matching with four CSP correction factors

**Usage:**
```java
// Standard Pedersen
fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("PFCT");
fluid.getPhase("oil").initPhysicalProperties();
```

Use `"CSP"` as an equivalent alias for `"PFCT"`, or select `"PFCT-Heavy-Oil"` for
characterized heavy fractions. Reinitialize the phase after any selection.

#### PFCT-Heavy-Oil: default for liquids, and how pressure is included

`PFCT-Heavy-Oil` is the default viscosity model for oil and other non-aqueous liquids. It maps the
fluid to methane at a reference temperature $T_0$, and $T_0$ decides the equation:

| $T_0$ | Equation |
|-------|----------|
| 75 K and above | Corresponding states with methane, as PFCT |
| 65 to 75 K | Linear blend of the two |
| Below 65 K | Heavy oil equation |

Most stabilized oils, and n-decane at room temperature, use the heavy oil equation. It gives the
viscosity $\eta_0$ at atmospheric pressure. The Kouzel equation (API Technical Data Book) then gives
the viscosity at the actual pressure:

$$\log_{10}\frac{\eta}{\eta_0} = \frac{p}{1000}\left(0.0239 + 0.01638\,\eta_0^{0.278}\right)$$

Here $p$ is the gauge pressure in psi and $\eta_0$ is in cP. Thick oils get a larger pressure effect
than thin ones. NeqSim uses at most 1000 cP for $\eta_0$ in the bracket, which gives a factor of 3.9
at 300 bara. For thicker oils a warning is written to the log (the log is off in the default
configuration), and the viscosity at high pressure should be measured.

Pure liquids at 20 °C with SRK, in cP. The reference is CoolProp 8.1.0:

| Liquid | Model | 5 bara | 150 bara | 300 bara | 300 bara / 5 bara |
|--------|-------|--------|----------|----------|-------------------|
| n-Decane | PFCT-Heavy-Oil | 1.220 | 1.538 | 1.911 | 1.57 |
| n-Decane | PFCT | 1.047 | 1.313 | 1.548 | 1.48 |
| n-Decane | friction theory | 0.896 | 1.071 | 1.256 | 1.40 |
| n-Decane | CoolProp | 0.918 | 1.084 | 1.267 | 1.38 |
| n-Dodecane | PFCT-Heavy-Oil | 2.456 | 3.052 | 3.822 | 1.56 |
| n-Dodecane | PFCT | 1.593 | 2.033 | 2.421 | 1.52 |
| n-Dodecane | friction theory | 1.453 | 1.761 | 2.096 | 1.44 |
| n-Dodecane | CoolProp | 1.496 | 1.784 | 2.109 | 1.41 |

The default is still 33 to 81 % too high for these light liquids, because the heavy oil equation
overestimates $\eta_0$. Friction theory is within 3 %.

The Mod86 and HeavyOil variants take the methane reference root on the same side
as the solved phase, for every equation of state and for mixtures. The phase
counts as a liquid when its molar volume is below the mole-weighted sum of the SRK
critical volumes. This keeps viscosity on the same branch as
[PFCT conductivity](thermal_conductivity_models#pfct-pedersen) near boiling.

**Light and very hot gases.** Corresponding states scale helium at 20 °C to methane at more
than 10,000 K, and hydrogen at 150 °C to 2,430 K. The methane polynomial falls above about
1,500 K and becomes negative. From 1,500 K to 2,000 K for methane, both variants therefore
change gradually to the dilute viscosity of the gas itself (`DiluteGasViscosity`), and keep
the effect of pressure from the methane equation. Pure gases use the Chung equation, helium
uses the KTA correlation, and mixtures use the rule of Wilke. Natural gas does not reach the limit.

Difference from CoolProp with the default method:

| Gas | Pressure | Temperature | Difference |
|---|---|---|---|
| Helium | 20 bara | -73 to 427 °C | up to 2 % |
| Helium | 20 bara | -193 °C | -9 % |
| Helium | 1,000 bara | 20 °C | -5 % |
| Hydrogen, `PFCT-Heavy-Oil` selected | 20 bara | 20 °C | -8 % |
| Hydrogen, `PFCT-Heavy-Oil` selected | 20 bara | 150 to 427 °C | -4 to -6 % |

Pure hydrogen and pure CO₂ do not use corresponding states by default. They use their reference
correlations, see [hydrogen](#hydrogen) and the CO₂ section above it.

A warning is logged if a method gives a negative viscosity. The value is then replaced with 1e-5 Pa·s.

PFCT, PFCT-Mod86 and PFCT-Heavy-Oil clones keep independent mutable methane
reference fluids. This includes the default gas/oil transport models on cloned
process streams, so parallel branches can evaluate viscosity at different
temperatures and pressures without overwriting a sibling reference state.
Model parameters and correction factors are retained. Configure fluids and
mixing parameters before launching parallel calculations; do not mutate a
stream that another calculation is using.

Saved PFCT models that predate CSP tuning recover four unity correction factors
when loaded through native Java serialization or the legacy `.neqsim` loader.
Existing tuned factors are preserved. Loaded models can be cloned and evaluated
with the same independent parameter and methane-reference ownership.

---

### Polynomial Correlation

Uses component-specific polynomial coefficients from the database.

**Class:** `Viscosity` (liquid), `GasViscosity` (gas)

**Equation:**
$$\ln(\eta_0) = A + \frac{B}{T} + CT + DT^2$$

For liquid model 3, $T$ is in K and $\eta_0$ is the numerical viscosity in
mPa·s before the pressure correction. The four parameters are read from COMP.
See the [pure-liquid viscosity fits](../thermo/component_database_guide.md#pure-liquid-viscosity-fits)
for the n-heptane fit at 250–360 K and separate pressure checks.

**Database columns:** `LIQVISC1`, `LIQVISC2`, `LIQVISC3`, `LIQVISC4`

**Applicable phases:** Primarily liquid

**Best for:**

- Pure components with available parameters
- Simple mixtures with mixing rules

**Usage:**
```java
fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("polynom");
fluid.getPhase("oil").initPhysicalProperties();
```

---

### Reference Fluid Methods

Specialized high-accuracy methods for specific fluids:

#### Pure methanol vapour

For a single methanol component in the gas phase, the default uses the Stockmayer
collision integral and the second and third viscosity virial coefficients of
[Xiang, Laesecke and Huber (2006)](https://doi.org/10.1063/1.2360605), Eqs. (3)–(14).
The EOS supplies molar volume. This implementation uses the vapour expansion
and retains PFCT for dense states. It does not implement the Enskog liquid model.
Select `PFCT-Heavy-Oil` to recover the previous gas default. Non-unit CSP viscosity
factors also select the calibrated PFCT model.

The viscosity and [conductivity](thermal_conductivity_models#pure-methanol-vapour)
methods share a numerical transition. The full vapour weight applies at 300–600 K
and densities up to 5% of 275.563 kg/m³. The weight decreases smoothly to zero at
240 K, 1200 K or the critical density. The broad transition avoids a sudden drop
to the methane-based estimate as pressure or temperature increases. These bands
are implementation choices. Treat intermediate values as estimates, especially
above 600 K or near the critical point.

Tests compare SRK and SRK-CPA with CoolProp 8.1.0 HEOS at 375, 400, 450 and
500 K at 1.01325 bara, plus SRK at 450 K and 10 bara. These checks concern
transport only. They do not validate the EOS heat capacity.

#### Methane (Reference)

**Class:** `MethaneViscosityMethod`

- Uses Setzmann & Wagner reference equation
- High accuracy for pure methane
- Used as reference in PFCT calculations

#### CO₂

**Classes:** `CO2ViscosityMethod`, `CO2DefaultViscosityMethod`

- Laesecke–Muzny (2017) **background viscosity**: dilute, initial-density Rainwater–Friend and residual terms.
- The 2026 [NIST IR 8608, section 11](https://doi.org/10.6028/NIST.IR.8608) retains this reference formulation.
- **Default for a fluid with CO₂ as its only component**, in gas, liquid and dense states, with every equation of state
  except BNS. No model selection is needed. CO₂ mixtures keep the corresponding-states default, also with traces of
  other components.
- Tuning the corresponding-states factors of the default, or selecting `PFCT-Heavy-Oil`, gives corresponding states. The
  default also uses corresponding states below 100 K and above 2000 K.
- Pure CO₂ only. Wrong species and mixtures raise an argument exception, and `getViscosityModelWarning()` reports them.
- The correlation needs a reference density, because a density error of 6% at 10 °C and 100 bara becomes a viscosity
  error of about 25%. Span–Wagner, GERG and EOS-CG phases use their own density. For every other equation of state
  (SRK, PR, CPA and so on) the density is solved from Span–Wagner at the temperature and pressure of the phase. The
  density that the phase reports is not changed.
- `calculateViscosity(temperature, density)` accepts K and kg/m³ and returns **Pa s**. It supports 100–2000 K
  mathematically; callers must establish a physical gas, liquid or supercritical state inside the paper's range.
  Input checks do not enforce the melting curve or qualify every accepted temperature/density pair.
- `calculateDiluteGasViscosity(temperature)` supports 100–10000 K. Temperatures above 2000 K are the paper's
  explicitly documented **zero-density extrapolation**, and are refused by the finite-density API.
- **Critical enhancement is excluded.** The paper identifies a region approximately bounded by 300–310 K and
  300–600 kg/m³ where this contribution can exceed 1%. These boundaries are guidance, not a sharp cutoff.
  This implementation does not establish near-critical viscosity accuracy.

The earlier implementation omitted the linear-in-density contribution and failed all six finite-density
check values in [Laesecke and Muzny (2017), Table 6](https://doi.org/10.1063/1.4977429), with an error up to 6.8%.
`CO2ViscosityReferenceValuesTest` now checks all nine Table 6 values to their printed rounding precision.
`CO2ViscosityMethodTest` also checks seven Table 8 pressure-temperature recommendations through the existing
Span–Wagner phase/property path with a 0.1% tolerance. This is a bounded implementation and EOS integration
check, not a universal experimental-accuracy statement.

Both stateless APIs use the existing MCP `runCapability` invocation route. The ordinary `CO2Model` key and
the pure-CO₂ defaults use the corrected background model. PFCT mixtures are unaffected.
See the [method audit](method_alignment_audit) for parameter provenance, remaining critical-enhancement work,
and computation-cost evidence.

#### Hydrogen

**Classes:** `MuznyViscosityMethod`, `MuznyModViscosityMethod`, `HydrogenDefaultViscosityMethod`

- Muzny, Huber and Kazakov (2013): dilute gas, a term linear in density (Rainwater–Friend) and a residual term. The
  correlation covers the triple point to 1000 K and up to 2000 bar.
- **Default for a fluid with hydrogen as its only component**, in gas and liquid, with every equation of state except
  BNS. No model selection is needed. Mixtures, `para-hydrogen` and `ortho-hydrogen` keep the corresponding-states
  default.
- The density is solved from the Leachman reference equation at the temperature and pressure of the phase. The density
  that the phase reports is not changed. Below the critical temperature the density of the phase selects the gas or the
  liquid root.
- `Muzny` and `Muzny_mod` give the same result, and refuse a mixture with an error.
- `MuznyViscosityMethod.calculateViscosity(temperature, density)` takes K and kg/m³ and returns Pa·s, without a flash.
- Tuning the corresponding-states factors of the default, or selecting `PFCT-Heavy-Oil`, gives corresponding states.

Deviation from CoolProp 8.2.0 for pure hydrogen with SRK:

| Temperature | Pressure | Reference | Default | `PFCT-Heavy-Oil` |
|---|---|---|---|---|
| 25 °C | 1 bara | 8.900 µPa·s | below 0.01% | -8% |
| 25 °C | 350 bara | 9.713 µPa·s | below 0.01% | -6% |
| 25 °C | 900 bara | 11.873 µPa·s | below 0.01% | -10% |
| 77 K | 350 bara | 9.858 µPa·s | below 0.01% | -21% |
| 20.3 K | 13 bara | 14.82 µPa·s | below 0.01% | +3% |

Until December 2026 the `Muzny` implementation lacked the conversion $N_A/M$ in the term that is linear in density. It
was 6% too high at 25 °C and 900 bara, and up to 40% too high at 60 K. `Muzny_mod` compensated for this near room
temperature with extra terms, but became negative for cold compressed hydrogen. Results from those versions differ.

The implemented case-sensitive keys and their constraints are:

| Key | Intended fluid |
|---|---|
| `MethaneModel` | Pure methane |
| `CO2Model` | Pure CO₂ |
| `Muzny`, `Muzny_mod` | Pure hydrogen |
| `KTA`, `KTA_mod` | Pure helium |
| `Salt Water` | Aqueous water/brine phase |

For example, select and recalculate a pure-hydrogen gas phase with:

```java
fluid.getPhase("gas").getPhysicalProperties().setViscosityModel("Muzny");
fluid.getPhase("gas").initPhysicalProperties();
```

---

## Model Selection Guide

| Application | Recommended Model | Notes |
|-------------|-------------------|-------|
| Reservoir simulation | LBC | Tunable, industry standard |
| Wide P-T range | Friction Theory | Good near critical; not for gas with hydrogen or helium |
| Heavy oils | PFCT-Heavy-Oil | Extended for high MW |
| Characterized crudes | PFCT | Works with pseudo-components |
| General gas processing | Friction theory or PFCT | Validate against representative data |
| Pure CO₂ | Default, or CO2Model | Reference background correlation, selected automatically; critical enhancement excluded |
| Pure H₂ | Default, or Muzny | Reference correlation, selected automatically |
| Pure helium | KTA | Reference-fluid correlation |
| Aqueous systems | Salt Water | Water/brine correlation |

---

### Model and equation of state

A density-based or pressure-based viscosity model depends on the equation of state of the phase. The table gives the
deviation from CoolProp (Laesecke–Muzny) for pure CO₂ at 10 °C and 80 to 200 bara.

| Model key | Made for | SRK phase | GERG-2008 phase |
|---|---|---|---|
| Default, or `CO2Model` | Pure CO₂, any equation of state | below 0.1% | 0.1% |
| `PFCT-Heavy-Oil` (default for mixtures) | Mixtures, any equation of state | 7 to 14% low | 7 to 14% low |
| `friction theory` | Cubic equations of state only | 3 to 4% high | 43 to 59% low |

`friction theory` uses the repulsive and attractive pressure of a cubic equation. Do not use it with GERG, EOS-CG,
Span–Wagner or another multiparameter equation. For dense-phase pure CO₂, GERG-2008 gives both the density and the
viscosity with reference quality. The selection of `CO2Model` below is optional, because it is the default:

```java
SystemInterface fluid = new SystemGERG2008Eos(283.15, 100.0);
fluid.addComponent("CO2", 1.0);
new ThermodynamicOperations(fluid).TPflash();
fluid.initPhysicalProperties();
fluid.getPhase(0).getPhysicalProperties().setViscosityModel("CO2Model");
fluid.getPhase(0).initPhysicalProperties();
double viscosityCp = fluid.getPhase(0).getViscosity("cP"); // 0.0982 cP
```

### Check the selected model

Model names are case-sensitive. An unknown name keeps the current model. Read the warning after the selection and the
flash; it also works when logging is disabled:

```java
String warning = fluid.getPhase(0).getPhysicalProperties().getViscosityModelWarning();
```

The text names an unknown model, friction theory on a multiparameter equation of state, or `CO2Model` on a phase that is
not pure CO₂. An empty text does not prove that the result is accurate.

---

## Tuning Parameters

### LBC viscosity-only critical volumes

`LBCViscosityMethod.getCriticalVolumes()` returns the effective per-component
volumes used by the correlation, in **cm³/mol** and phase component order.
`setCriticalVolumes(double[])` accepts a positive finite value for every
component. It configures the viscosity correlation independently of each
component's thermodynamic critical volume. Passing null clears the override and
restores the legacy estimation route, including the existing Whitson-based TBP
estimate. The input and output arrays are defensive copies, and overrides remain
independent after model cloning or compatible-version native serialization.
Changing the component slate requires a new array; stale counts fail explicitly.

This optional contract supports [`VCRITVIS` E300 delivery](../pvtsimulation/eclipse_e300_fluid_import.md#viscosity-only-critical-volumes-vcritvis)
and JSON `viscosityModel.criticalVolumesCm3PerMol` reload without silently
re-estimating the transport parameter. Configure the same effective volumes and
LBC coefficients on every phase that may become active. The guarded PVT delivery
rejects phase-specific settings that one E300 component block cannot represent.
The enabled [LbcFluidRoundTripTest](../../neqsim-process/src/test/java/neqsim/thermo/util/readwrite/LbcFluidRoundTripTest.java)
checks these APIs and actual petroleum-oil viscosity over pressure states.

### LBC Parameter Tuning

The LBC method is commonly tuned to match laboratory viscosity data:

```java
fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("LBC");

// Set all 5 parameters
double[] params = {0.1023, 0.023364, 0.058533, -0.040758, 0.0093324};
fluid.getPhase("oil").getPhysicalProperties().setLbcParameters(params);

// Or tune individual parameters
fluid.getPhase("oil").getPhysicalProperties().setLbcParameter(0, 0.105);
fluid.getPhase("oil").initPhysicalProperties();
```

**Tuning procedure:**

1. Measure viscosity at multiple P-T conditions
2. Run flash and calculate properties
3. Adjust parameters to minimize error
4. Validate at other conditions

### CSP PFCT Parameter Tuning

The PFCT/CSP viscosity model exposes four dimensionless CSP correction factors. All factors default to `1.0`, preserving the historical NeqSim calculation unless a user supplies tuned values. External PVT tools may report fitted vectors such as `0.6232`, `1.1507`, `1.0000`, `1.0000`; these can be supplied directly as the four-value CSP viscosity parameter vector.

| Index | Regression parameter | Corrected PFCT term |
|-------|----------------------|---------------------|
| 0 | `VISCOSITY_CSP_1` | Critical-temperature scaling exponent |
| 1 | `VISCOSITY_CSP_2` | Critical-pressure scaling exponent |
| 2 | `VISCOSITY_CSP_3` | Molar-mass scaling exponent |
| 3 | `VISCOSITY_CSP_4` | Alpha/molecular-weight correction exponent |

Use `PhysicalProperties.setCspViscosityParameters(double[])` to set all four parameters, `setCspViscosityParameter(int, double)` to tune one parameter, and `getCspViscosityParameters()` to read the active values. The longer `setCspViscosityCorrectionFactors` and `getCspViscosityCorrectionFactors` names are equivalent aliases.

For automated fitting, add viscosity measurements to `PVTRegression` with `addViscosityData(...)`, then register `RegressionParameter.VISCOSITY_CSP_1` through `VISCOSITY_CSP_4` individually or call `addCspViscosityRegressionParameters()` to fit all four together. Viscosity observations are expected in Pa s and can target gas, oil, liquid, aqueous, or water phases.

---

## Usage Examples

### Basic Viscosity Calculation

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

// Create and flash fluid
SystemInterface fluid = new SystemSrkEos(298.15, 4.0);
fluid.addComponent("n-heptane", 0.5);
fluid.addComponent("nC10", 0.5);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

// Initialize physical properties
fluid.initPhysicalProperties();
fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("LBC");
fluid.getPhase("oil").initPhysicalProperties();

// Get viscosity
double oilVisc = fluid.getPhase("oil").getViscosity("cP");
if (!(oilVisc > 0.0) || !Double.isFinite(oilVisc)) {
    throw new IllegalStateException("Expected positive finite oil viscosity");
}
```

### Comparing Viscosity Models

```java
String[] models = {"LBC", "friction theory", "PFCT"};
double[] viscositiesCp = new double[models.length];

for (int i = 0; i < models.length; i++) {
    SystemInterface fluid = new SystemSrkEos(298.15, 4.0);
    fluid.addComponent("n-heptane", 0.5);
    fluid.addComponent("nC10", 0.5);
    fluid.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initPhysicalProperties();

    fluid.getPhase("oil").getPhysicalProperties().setViscosityModel(models[i]);
    fluid.getPhase("oil").initPhysicalProperties();
    viscositiesCp[i] = fluid.getPhase("oil").getViscosity("cP");
}
```

### Viscosity vs Temperature

```java
SystemInterface baseFluid = new SystemSrkEos(300.0, 20.0);
baseFluid.addComponent("nC10", 1.0);
baseFluid.setMixingRule("classic");

double[] temps = {300, 320, 340, 360, 380, 400};  // K
double[] viscositiesCp = new double[temps.length];

for (int i = 0; i < temps.length; i++) {
    SystemInterface fluid = baseFluid.clone();
    fluid.setTemperature(temps[i], "K");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initPhysicalProperties();
    fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("LBC");
    fluid.getPhase("oil").initPhysicalProperties();
    viscositiesCp[i] = fluid.getPhase("oil").getViscosity("cP");
}
```

---

## Mathematical Details

### Dilute Gas Viscosity (Chapman-Enskog)

For dilute gases, viscosity is calculated from kinetic theory:

$$\eta_0 = \frac{5}{16} \frac{\sqrt{\pi m k_B T}}{\pi \sigma^2 \Omega^{(2,2)*}}$$

where:

- $m$ is molecular mass
- $\sigma$ is Lennard-Jones diameter
- $\Omega^{(2,2)*}$ is the collision integral

### Mixing Rules

Mixing behavior is model-specific. Common forms include logarithmic molar weighting:

$$\eta_{mix} = \exp\left(\sum_i x_i \ln \eta_i\right)$$

or the more rigorous:

$$\eta_{mix} = \frac{\sum_i x_i \sqrt{M_i} \eta_i}{\sum_i x_i \sqrt{M_i}}$$

---

## References

1. Lohrenz, J., Bray, B.G., Clark, C.R. (1964). Calculating Viscosities of Reservoir Fluids from Their Compositions. JPT.
2. Quiñones-Cisneros, S.E., Firoozabadi, A. (2000). One Parameter Friction Theory. AIChE J.
3. Pedersen, K.S., et al. (1987). Viscosity of Crude Oils. Chem. Eng. Sci.
4. Chung, T.H., et al. (1988). Generalized Multiparameter Correlation for Nonpolar and Polar Fluid Transport Properties. I&EC Res.
5. Muzny, C.D., Huber, M.L., Kazakov, A.F. (2013). Correlation for the Viscosity of Normal Hydrogen Obtained from Symbolic Regression. J. Chem. Eng. Data 58, 969–979. [doi:10.1021/je301273j](https://doi.org/10.1021/je301273j)
