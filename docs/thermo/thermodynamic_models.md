---
title: "Thermodynamic Models in NeqSim"
description: "Source-anchored guide to NeqSim thermodynamic model families, selection boundaries, mixing rules, and representative APIs."
keywords: "thermodynamic model, SRK, Peng-Robinson, CPA, UMR-CPA, SystemUMRCPAEoS, TEG dehydration, GERG-2008, EOS-CG, UMR-PRU, electrolyte, cubic EOS, activity coefficient, NRTL, UNIFAC"
---

This document provides a comprehensive overview of the thermodynamic models available in NeqSim, their theoretical foundations, and practical guidance on when and how to use each model. Models are classified into categories based on their mathematical formulation and application domain.

## Table of Contents

1. [Introduction](#1-introduction)
2. [Model Categories Overview](#2-model-categories-overview)
3. [Cubic Equations of State](#3-cubic-equations-of-state)
4. [CPA (Cubic Plus Association) Models](#4-cpa-cubic-plus-association-models)
5. [Reference Equations (Helmholtz-Based)](#5-reference-equations-helmholtz-based)
6. [Activity Coefficient (GE) Models](#6-activity-coefficient-ge-models)
7. [Electrolyte Models](#7-electrolyte-models)
8. [Mixing Rules](#8-mixing-rules)
9. [Auto-Select Model Feature](#9-auto-select-model-feature)
10. [Model Selection Guidelines](#10-model-selection-guidelines)
11. [Complete Reference Tables](#11-complete-reference-tables)

---

## 1. Introduction

NeqSim (Non-Equilibrium Simulator) provides thermodynamic models for phase equilibria, physical properties, and process operations. Model choice must follow the components, phases, property targets, operating envelope, and available parameter validation; the tables below are starting points, not accuracy guarantees.

### General Workflow

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;

// 1. Choose and instantiate the thermodynamic model
SystemInterface fluid = new SystemSrkEos(298.15, 10.0);  // T [K], P [bara]

// 2. Add components
fluid.addComponent("methane", 0.90);
fluid.addComponent("ethane", 0.10);

// 3. Set an appropriate mixing rule
fluid.setMixingRule("classic");

// 4. Initialize and perform calculations
fluid.init(0);
```

---

## 2. Model Categories Overview

| Category | Mathematical Basis | Key Use Cases | Examples |
|----------|-------------------|---------------|----------|
| **Cubic EoS** | $P = \frac{RT}{v-b} - \frac{a(T)}{(v+\epsilon b)(v+\sigma b)}$ | General hydrocarbons, gas processing | SRK, PR |
| **CPA** | Cubic EoS + Association term | Polar/associating fluids (water, glycols, alcohols) | SRK-CPA, PR-CPA |
| **Reference EoS** | Helmholtz free energy explicit | High-accuracy metering, CCS | GERG-2008, EOS-CG |
| **Activity Coefficient** | Excess Gibbs energy ($G^E$) | Non-ideal liquid mixtures | UNIFAC, NRTL |
| **Electrolyte** | CPA + Electrostatic contributions | Aqueous salt solutions | Electrolyte-CPA, Pitzer |
| **Specialized** | Modified equations | Specific applications | Søreide-Whitson |

---

## 3. Cubic Equations of State

### 3.1 Theoretical Foundation

Cubic equations of state express pressure as a function of temperature and molar volume in a cubic polynomial form:

$$P = \frac{RT}{v - b} - \frac{a(T)}{(v + \epsilon b)(v + \sigma b)}$$

Where:
- $P$ = pressure
- $T$ = temperature
- $v$ = molar volume
- $R$ = gas constant
- $a(T)$ = temperature-dependent energy parameter (attraction)
- $b$ = co-volume parameter (repulsion)
- $\epsilon, \sigma$ = EoS-specific constants

The energy parameter typically uses an alpha function:

$$a(T) = a_c \cdot \alpha(T_r, \omega)$$

Where $T_r = T/T_c$ is the reduced temperature and $\omega$ is the acentric factor.

### 3.2 Soave-Redlich-Kwong (SRK) Family

For SRK: $\epsilon = 0$, $\sigma = 1$

$$P = \frac{RT}{v - b} - \frac{a(T)}{v(v + b)}$$

| Class | Description | Best For |
|-------|-------------|----------|
| `SystemSrkEos` | Standard SRK | General gas/light hydrocarbon |
| `SystemSrkPenelouxEos` | SRK with Peneloux volume correction | Improved liquid density |
| `SystemSrkMathiasCopeman` | SRK with Mathias-Copeman alpha function | Better vapor pressure |
| `SystemSrkTwuCoonEos` | SRK with Twu-Coon alpha function | Polar components |
| `SystemSrkSchwartzentruberEos` | SRK-Schwartzentruber | Polar/associated fluids |

**Example: Standard SRK**

```java
SystemInterface fluid = new SystemSrkEos(300.0, 50.0);
fluid.addComponent("methane", 0.85);
fluid.addComponent("CO2", 0.10);
fluid.addComponent("nitrogen", 0.05);
fluid.setMixingRule("classic");
```

### 3.3 Peng-Robinson (PR) Family

For PR: $\epsilon = 1 - \sqrt{2}$, $\sigma = 1 + \sqrt{2}$

$$P = \frac{RT}{v - b} - \frac{a(T)}{v(v + b) + b(v - b)}$$

| Class | Description | Best For |
|-------|-------------|----------|
| `SystemPrEos` | Standard PR | General oil & gas |
| `SystemPrEos1978` | Original 1978 formulation | Classic applications |
| `SystemPrMathiasCopeman` | PR with Mathias-Copeman alpha | Polar components |
| `SystemPrDanesh` | Modified PR | Heavy oil systems |
| `SystemPrEosvolcor` | PR with volume correction | Liquid density |
| `SystemPrEosDelft1998` | Delft 1998 modification | Gas condensates |

**Example: Peng-Robinson**

```java
SystemInterface fluid = new SystemPrEos(350.0, 150.0);
fluid.addComponent("methane", 0.70);
fluid.addComponent("n-heptane", 0.20);
fluid.addComponent("n-decane", 0.10);
fluid.setMixingRule("classic");
```

### 3.4 Other Cubic EoS

| Class | Description |
|-------|-------------|
| `SystemRKEos` | Original Redlich-Kwong (historical) |
| `SystemTSTEos` | Twu-Sim-Tassone equation |
| `SystemBWRSEos` | Benedict-Webb-Rubin-Starling (extended virial) |

---

## 4. CPA (Cubic Plus Association) Models

### 4.1 Theoretical Foundation

CPA (Cubic Plus Association) extends cubic EoS to handle hydrogen bonding in polar molecules like water, alcohols, and glycols. The pressure is expressed as:

$$P = P_{\text{cubic}} + P_{\text{association}}$$

The association term accounts for hydrogen bonding:

$$P_{\text{association}} = -\frac{1}{2} RT \rho \sum_i x_i \sum_{A_i} \left( 1 - X_{A_i} \right) \frac{\partial \ln g}{\partial v}$$

Where:
- $X_{A_i}$ = fraction of site A on molecule $i$ not bonded to other active sites
- $g$ = radial distribution function
- Sites can be of type 4C (water, glycols), 2B (alcohols), or other schemes

The non-bonded site fraction $X_{A_i}$ is determined by solving:

$$X_{A_i} = \frac{1}{1 + \rho \sum_j x_j \sum_{B_j} X_{B_j} \Delta^{A_i B_j}}$$

Where $\Delta^{A_i B_j}$ is the association strength between site A on molecule $i$ and site B on molecule $j$.

### 4.2 Available CPA Models

| Class | Description | Mixing Rule |
|-------|-------------|-------------|
| `SystemSrkCPAstatoil` | **Recommended** Equinor SRK-CPA implementation | 10 |
| `SystemSrkCPA` | Standard SRK-CPA | 7 |
| `SystemSrkCPAs` | Alternative SRK-CPA | 7 |
| `SystemPrCPA` | Peng-Robinson with generic PR-CPA parameters | 7, 9, 10 |
| `SystemUMRCPAEoS` | UMR-CPA with UNIFAC | - |

`SystemPrCPA` shares the PR-based CPA mass-action solver and analytic association
derivatives with `SystemUMRCPAEoS`. Its components use the generic `aCPA_PR`,
`bCPA_PR`, `mCPA_PR` and `associationboundingvolume_PR` database columns, the
ordinary PR alpha with the fitted CPA coefficient when available, and
`cpakij_PR` interactions. It does not use the dedicated UMR-CPA parameter or
Mathias-Copeman families. Non-associating components without fitted CPA physical
parameters retain their ordinary PR behavior. No new parameter regression is
implied by the implementation repair.

The repaired implementation replaces the legacy incomplete association path,
which used SRK component objects inside a PR phase and could not initialize the
water/TEG caloric reproducer. Its Java class names, constructors and PR phase
inheritance are retained; `ComponentPrCPA` is now a concrete implementation.
Old Java-serialized `PhasePrCPA` states are deliberately incompatible and must
be recreated with `SystemPrCPA`; the phase serialization UID has changed.
New-format serialization and cloned states are covered by regression tests.
See [CPA caloric consistency](mixing_rules_guide.md#65-caloric-consistency) for
the numerical checks and their limits.

**Liquid-water heat capacity:** the default `SystemSrkCPAstatoil` can be 8–17% low
at 5–60 °C. An opt-in, caloric-data-fitted water alpha is available through
`setUseCaloricWaterAlpha(true)`; see the [calibration, benchmarks and limits](cpa_water_caloric.md).

### 4.3 Association Schemes

| Scheme | Sites | Examples |
|--------|-------|----------|
| 4C | 2 donors + 2 acceptors | Water, glycols |
| 2B | 1 donor + 1 acceptor | Alcohols |
| CR-1 | Cross-association | Water-MEG, Water-methanol |

**Pure methanol and the liquid branch.** In simplified SRK-CPA, the generic
cubic volume-to-covolume threshold can be crossed while methanol is still
a compressed liquid. For pure methanol below its critical temperature, a
root below the component critical volume keeps the polar liquid label
(`aqueous`). The label selects liquid transport correlations. It does not
imply that the feed contains water. At 50 bara the CPA bubble temperature
is about 486.2 K, so the 190–200 °C interval is on the liquid side.

**Choosing methanol–water interaction parameters.** For this binary,
`SystemSrkCPAstatoil` with mixing rule 10 uses the CPA interaction value
$k_{ij}=-0.153$ from `INTER.csv` (row ID 7225). The zero cross-association
type selects the geometric mean of the two self-association strengths
(Elliott combining rule, ECR) in `CPAMixingRuleHandler`. This differs
from the CR-1 option in the table. The numerical value and combining rule
match the binary freezing-curve fit in [Folas (2007), Chapter 2, pp. 29–31 and
Fig. 2.8](https://backend.orbit.dtu.dk/ws/portalfiles/portal/123926886/CDocuments_and_SettingsalbDesktopPh.D._Georgios_K._Folas.pdf.pdf#page=50).
The row does not record its original regression dataset. A fit to solid–liquid
equilibrium need not predict atmospheric distillation accurately. For a VLE
study, check both bubble temperatures and vapor compositions against
independent measurements and keep any refit local to that study.

**Trace associating components and the volume root.** A component keeps its
association sites in a phase where it is depleted, so one phase can hold water in
bulk and CO2 or a glycol at a mole fraction of $10^{-30}$. Each row of the
association Hessian scales with the moles of the component owning the site.
Partial pivoting on such a matrix eliminates with a bulk row from a trace pivot:
the site-fraction derivatives of the trace sites become rounding noise, and the
third volume derivative used by the molar-volume iteration is wrong by more
than ten orders of magnitude. At converged site fractions the Hessian is
symmetric and negative definite, so `PhaseSrkCPA` factorizes it without
pivoting. That factorization is insensitive to the row scale and needs half the
operations of an LU factorization. An indefinite or singular Hessian falls back
to LU with partial pivoting after every row has been scaled by a power of two.
Measured on 2026-11-29 against the partial-pivoting build (JDK 25, Apple
silicon, best of nine repetitions): 3000 TP flashes of a
methane/CO2/ethane/propane/water/MEG fluid took 1.40 s instead of 1.50 s, 1200
multiphase flashes of a TEG fluid 2.21 s instead of 2.39 s, and 60 000 `init(3)`
calls 3.36 s instead of 3.53 s. The fallback was never taken in the 60 million
factorizations of that benchmark, and in 0.4 % of the 24 million factorizations
of the thermodynamic test suite.

Association-site iteration follows a separate staged route. `PhaseSrkCPA.solveX()`
first performs at most eight Gauss-Seidel successive-substitution sweeps. Each
sweep immediately reuses updated site fractions and accepts the fixed-point stage
only when the sum of relative site-fraction changes is below `1e-12`. If that
stage has not converged, the solver automatically factorizes the association
Hessian and applies Newton stationarity corrections until their Euclidean norm is
at most `1e-12`, or until 100 Newton iterations have run. A negative trial site
fraction is set to `1e-10` and the Newton iteration continues. The eight-sweep
handoff is an internal deterministic performance policy, not a user-selectable
model or parameter; it does not change model selection, association parameters,
or convergence tolerances.

The SRK-CPA molar-volume iteration also checks that the volume it returns
satisfies the pressure equation. If the Newton iterations stop away from a root,
the volume is recomputed by bracketing: from the dense end for a liquid, from
the dilute end for a gas, so the unstable middle root is never returned.
Measured on the thermodynamic test suite on 2026-11-29, bracketing replaced the
Newton result in one of 1.8 million SRK-CPA volume calculations (a liquid phase
of an asphaltene fluid whose Newton result had a compressibility factor of 3).

The electrolyte model built on this solver is described in
[Electrolyte CPA-MM](electrolyte_cpa_mm.md).

### 4.4 Example: Water-Hydrocarbon System

```java
import neqsim.thermo.system.SystemSrkCPAstatoil;

SystemInterface fluid = new SystemSrkCPAstatoil(323.15, 50.0);
fluid.addComponent("methane", 0.70);
fluid.addComponent("ethane", 0.10);
fluid.addComponent("propane", 0.05);
fluid.addComponent("water", 0.10);
fluid.addComponent("MEG", 0.05);  // Mono-ethylene glycol

// Use mixing rule 10 (recommended for CPA)
fluid.setMixingRule(10);  // CLASSIC_TX_CPA

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
```

### 4.5 UMR-CPA (`SystemUMRCPAEoS`)

To switch an existing fluid, use the returned system from `fluid.setModel("UMR-CPA")`.
The alias `UMR-CPA-EoS` also works, and both names are case-insensitive. The new system
selects Huron–Vidal with `UNIFAC_UMRPRU` and retains the source multiphase and enhanced
multiphase search settings. TBP and plus fractions keep their amounts, measured or fitted
critical properties, normal boiling points, and fraction identities. Reflash the returned
fluid at the specified temperature and pressure to obtain the UMR-CPA equilibrium.

`SystemUMRCPAEoS` is a **fused UMR-CPA** model that combines three building blocks
in a single equation of state:

1. A **Peng-Robinson physical term** with a **3-parameter Mathias-Copeman** alpha
   function (attractive term 13, `_umrcpa` group-interaction tables).
2. The **Universal Mixing Rule (UMR)** of Voutsas/Magoulas/Tassios, driven by
   **UNIFAC group-contribution** activity coefficients (the same residual term as
   `UMR-PRU`). The co-volume combining rule `bmixType = 1`,
   $b_{ij} = \left(\tfrac{\sqrt{b_i}+\sqrt{b_j}}{2}\right)^2$, supplies the
   combinatorial contribution so the Flory-Huggins r-term is deliberately omitted
   from the gᴱ expression (it would otherwise be double-counted).
3. The **CPA association term** for hydrogen-bonding compounds (water, glycols,
   alcohols, alkanolamines), added to the reduced Helmholtz energy in
   `PhaseUMRCPA.getF()`.

CPA-fitted physical parameters are used only when both the energy parameter and
co-volume are finite and positive. Components with association-site metadata but no
fitted physical parameters, such as CO₂, retain their Peng–Robinson physical
parameters and the selected Mathias–Copeman alpha instead of receiving zero values.

The pressure is the sum of a physical and an association contribution:

$$P = P_{\text{PR}}(\text{UMR mixing, MC alpha}) + P_{\text{association}}(\text{CPA})$$

A key design principle is the **division of labour** between the terms:
hydrogen bonding is captured by the **CPA association** term (not by dedicated
UNIFAC super-groups), pure-component vapour pressure by the **Mathias-Copeman**
alpha, and the residual physical non-ideality by **standard UNIFAC groups**. This
follows the natural-gas dehydration model of Tasios, Louli, Skouras, Solbraa &
Voutsas, *Fluid Phase Equilibria* **2025** (DOI 10.1016/j.fluid.2024.114241).

**Selecting the model and mixing rule:**

```java
import neqsim.thermo.system.SystemUMRCPAEoS;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

SystemInterface fluid = new SystemUMRCPAEoS(298.15, 70.0);  // T [K], P [bara]
fluid.addComponent("methane", 0.98);
fluid.addComponent("water", 0.02);
// UMR-CPA requires the Huron-Vidal / UNIFAC_UMRPRU mixing rule (NOT a numeric rule):
fluid.setMixingRule("HV", "UNIFAC_UMRPRU");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
fluid.initProperties();  // initialise transport properties before reading them
```

**Associating components with UNIFAC group assignments**

The associating compounds below are described with **standard** UNIFAC secondary
groups (CH₃, CH₂, OH, CH₂O, H₂O) plus a CPA association scheme — no dedicated
glycol/alcohol super-group is introduced:

| Component | UNIFAC groups (standard) | CPA scheme |
|-----------|--------------------------|------------|
| water     | 1 × H₂O                  | 4C |
| methanol  | 1 × CH₃OH                | 2B |
| ethanol   | 1 × CH₃ + 1 × CH₂ + 1 × OH | 2B |
| MEG       | 2 × CH₂ + 2 × OH         | 4C |
| DEG       | 3 × CH₂ + 1 × CH₂O + 2 × OH | 4C |
| TEG       | 4 × CH₂ + 2 × CH₂O + 2 × OH | 4C |
| MDEA      | 4 × CH₂ + 2 × OH + 1 × CH₃N | 4C |

Non-associating gases (methane, ethane, propane, CO₂, N₂, …) use the paper's
**5-parameter** Mathias-Copeman alpha (attractive term 22,
`AttractiveTermMatCop5PRUMR`). Pure-component CPA and Mathias-Copeman parameters
are read from the component database (`COMP.csv`), and the group-interaction
parameters from the `UNIFAC*_UMRCPA` resource tables. These are separate from the
`UNIFAC*_UMRMC` tables of UMR-PRU-MC, whose water and mercury group parameters are
fitted without an association term.

**Volume correction (liquid density)**

UMR-CPA enables a **density-only Peneloux volume translation** (it does not enter
the VLE/fugacity calculation). The correction is applied per component according
to molecular type:

- **Non-associating components** (hydrocarbons, N₂, CO₂) use the same standard
  Peng-Robinson Peneloux shift as `SystemPrEos`,
  $c = 0.50033\,(0.25969 - Z_{RA})\,RT_c/P_c$, with the Rackett compressibility
  $Z_{RA} = 0.29056 - 0.08775\,\omega$ when no tabulated value exists. This brings
  pure-hydrocarbon saturated-liquid densities to within ~1–2 % of experiment
  (untranslated PR otherwise under-predicts by ~8–11 %).
- **Associating components** (water, glycols, alcohols) use a Rackett $Z$ regressed
  specifically for the UMR-CPA parameter set (`UMRCPA_racketZ` / `UMRCPA_volcorr_T`
  columns in `COMP.csv`); those without a regressed value keep zero translation
  because their fitted CPA co-volume $b$ already reproduces the liquid density.

`SystemUMRCPAvolcor` is the separate EOS-level translation variant. It includes
the translation in the Helmholtz energy and fugacity derivatives, and disables
the additional density-only correction. Its mixture translation and derivative
caches must reflect the current component amounts before solving the volume or
evaluating fugacity. Repeated initialization is not a substitute for that ordering.
`PhaseUMRCPAvolcorStateLifecycleTest` checks first-initialization EOS pressure,
partial molar volumes and fugacity derivatives after changes in phase amount and
composition, plus conserved methane/water gas/aqueous equilibria on fresh,
reused and cloned fluids over 280–320 K and 10–80 bara. These are numerical
consistency regressions, not an experimental-accuracy qualification.

**Typical applications**

- Natural-gas dehydration with TEG (water dew-point, glycol losses).
- Water/hydrate-inhibitor (MEG, methanol) phase behaviour in wet-gas systems.
- Water content of hydrocarbon gas as a function of temperature and pressure.

> **Note on `init(3)`.** For some associating multicomponent mixtures the
> single-phase gᴱ composition-derivative path (`dln γ/dn`) is not populated and
> `init(3)` can throw. Use `init(2)` (phase compositions) or
> `initProperties()` (transport properties) after `TPflash()` for those cases;
> two-phase flash results and densities are unaffected.

---

## 5. Reference Equations (Helmholtz-Based)

### 5.1 Theoretical Foundation

Reference equations of state are explicit in the dimensionless Helmholtz free energy $\alpha$:

$$\alpha(\delta, \tau, \bar{x}) = \frac{a(\rho, T, \bar{x})}{RT} = \alpha^0(\delta, \tau, \bar{x}) + \alpha^r(\delta, \tau, \bar{x})$$

Where:
- $\delta = \rho / \rho_r$ = reduced density
- $\tau = T_r / T$ = inverse reduced temperature
- $\alpha^0$ = ideal gas contribution
- $\alpha^r$ = residual contribution

The residual contribution is fitted to high-accuracy experimental data:

$$\alpha^r(\delta, \tau, \bar{x}) = \sum_{i=1}^{N} x_i \alpha_{0i}^r(\delta, \tau) + \sum_{i=1}^{N-1} \sum_{j=i+1}^{N} x_i x_j F_{ij} \alpha_{ij}^r(\delta, \tau)$$

These models provide superior accuracy for density, speed of sound, and heat capacity compared to cubic EoS.

### 5.2 GERG-2008

**Standard:** ISO 20765-2
**Application:** Natural gas custody transfer, fiscal metering
**Accuracy:** ±0.1% in density for typical natural gas

**Supported Components (21):**
Methane, Nitrogen, CO2, Ethane, Propane, n-Butane, i-Butane, n-Pentane, i-Pentane, n-Hexane, n-Heptane, n-Octane, n-Nonane, n-Decane, Hydrogen, Oxygen, CO, Water, Helium, Argon

```java
import neqsim.thermo.system.SystemGERG2008Eos;

SystemInterface fluid = new SystemGERG2008Eos(288.15, 50.0);
fluid.addComponent("methane", 0.92);
fluid.addComponent("ethane", 0.04);
fluid.addComponent("propane", 0.02);
fluid.addComponent("nitrogen", 0.01);
fluid.addComponent("CO2", 0.01);
fluid.createDatabase(true);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

// Access GERG-specific high-accuracy density
double gergDensity = fluid.getPhase(0).getDensity_GERG2008();
```

#### Density of dense CO2

Use GERG-2008 when the density of dense CO2 matters: pipelines, injection wells, static columns and stored mass. SRK, PR
and CPA are several percent too low there, and the error is largest near the critical point. Difference from the
Span-Wagner reference equation (CoolProp 8) for pure CO2, in percent:

| State | Span-Wagner, kg/m3 | SRK | PR | CPA | GERG-2008 |
|-------|--------------------|-----|----|-----|-----------|
| 10 °C, 100 bara | 920.5 | -5.6 | -4.2 | -11.5 | +0.03 |
| 25 °C, 100 bara | 817.6 | -9.5 | -7.6 | -14.3 | -0.01 |
| 25 °C, 150 bara | 876.5 | -5.7 | -4.5 | -11.3 | +0.02 |
| 40 °C, 200 bara | 839.8 | -5.4 | -4.5 | -10.8 | +0.01 |

`DenseCo2DensityCheck` compares the density of a flashed fluid with GERG-2008. The result is empty when no dense,
CO2-rich phase differs by 2 % or more:

```java
import neqsim.thermo.util.DenseCo2DensityCheck;

SystemInterface co2 = new SystemSrkEos(298.15, 100.0);
co2.addComponent("CO2", 1.0);
co2.setMixingRule("classic");
new ThermodynamicOperations(co2).TPflash();
co2.initProperties();
DenseCo2DensityCheck.findSignificant(co2).ifPresent(found -> {
  double fraction = found.getDeviation();            // -0.095
  double reference = found.getReferenceDensity();    // 817.6 kg/m3
});
```

With water in the CO2, use CPA for the water content and the phases, and GERG-2008 for the density. A single phase of
pure CO2 above the critical pressure can have the name `gas` or `oil` in the results. The name does not say that the CO2
has boiled or that it is an oil.

`DensePhaseClassifier` tells whether a phase is dense like a liquid, whatever its name is. It compares the density of the
phase with the estimated critical density of its composition, and it works for all fluids:

```java
import neqsim.thermo.util.DensePhaseClassifier;

SystemInterface co2 = new SystemGERG2008Eos(313.15, 100.0);
co2.addComponent("CO2", 1.0);
new ThermodynamicOperations(co2).TPflash();
String name = co2.getPhase(0).getPhaseTypeName();                              // gas
boolean dense = DensePhaseClassifier.isDense(co2.getPhase(0));                 // true, 629 kg/m3
double reduced = DensePhaseClassifier.getReducedDensity(co2.getPhase(0));      // 1.33
```

A reduced density of 1 is the limit. For a mixture the critical density is an estimate from the mole fractions, so
treat values near 1 as uncertain. Dense natural gas at pipeline pressure can also be above the limit.

### 5.3 GERG-2008-H2 (Hydrogen Enhanced)

Extension for hydrogen-rich blends with improved H2 binary parameters:

```java
SystemGERG2008Eos fluid = new SystemGERG2008Eos(300.0, 50.0);
fluid.addComponent("methane", 0.7);
fluid.addComponent("hydrogen", 0.3);

// Enable hydrogen-enhanced model
fluid.useHydrogenEnhancedModel();

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
```

### 5.4 EOS-CG

**Application:** Carbon Capture and Storage (CCS), combustion gases
**Extension:** EOS-CG-2021 CCS component set, including CO2, H2O, N2, O2, Ar, CO, H2, CH4, H2S, SO2, MEA, DEA, HCl, Cl2, NH3, and MDEA

```java
import neqsim.thermo.system.SystemEOSCGEos;

SystemInterface fluid = new SystemEOSCGEos(300.0, 100.0);
fluid.addComponent("CO2", 0.95);
fluid.addComponent("nitrogen", 0.03);
fluid.addComponent("SO2", 0.02);
fluid.createDatabase(true);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

double density = fluid.getPhase(0).getDensity_EOSCG();
```

### 5.5 Other Reference Equations

| Class | Description | Application |
|-------|-------------|-------------|
| `SystemSpanWagnerEos` | Span-Wagner equation | Pure CO2 |
| `SystemLeachmanEos` | Leachman equation | Pure hydrogen |
| `SystemArgonSolidHelmholtzEos` | Maltby-Hammer-Wilhelmsen solid Helmholtz EOS | Pure solid argon; experimental and opt-in |
| `SystemSolidHelmholtzEos` | Extensible pure-solid Helmholtz system | Custom single-component solid equations |
| `SystemVegaEos` | Vega equation | Specialized applications |
| `SystemAmmoniaEos` | Gao 2020 Helmholtz reference equation | Pure ammonia |

**Fixed-temperature/volume initialization:** Span-Wagner, Leachman, Vega, Ammonia and EOS-CG currently
evaluate phase properties through a pressure-based density solve. Calling
`setUseTVasIndependentVariables(true)` (or enabling constant phase volume directly) for these models
throws `UnsupportedOperationException` rather than silently replacing the specified volume.
This restriction is on direct phase initialization, not on iterative flash operations that evaluate
pressure-based states. Direct reference-EOS evaluation at specified density remains to be qualified.
GERG-2008 behavior is unchanged; in particular, fresh-state initialization and multiple-root selection
at specified volume are not qualified by this guard.

For subcritical liquid hydrogen with the Leachman EOS, NeqSim checks the
dense-root interval above the isomer's critical density using Chebyshev
refinement. The exact Leachman pressure and pressure slope qualify the root.
A finer scan and bisection handle cases where the faster search cannot close
the pressure equation. For normal hydrogen, the pure-fluid bubble-point flash
publishes equilibrium fugacity coefficients at the returned temperature.
The phase Joule–Thomson getter returns K/bar, converting the Leachman kernel's
K/kPa result by a factor of 100. The [cryogenic EOS regression cases](cryogenic_eos_validation.md)
give the tested pressures and derivative comparisons.

`PhaseSpanWagnerEos` caches its pure-CO2 reference-EOS state. Repeating initialization at
unchanged temperature, pressure and effective phase selection republishes the same coherent
density, molar volume, Z, fugacity, caloric state and pressure derivatives. Changing any of
those state inputs recalculates the reference properties; callers do not need to invalidate
the cache manually during ordinary system initialization.

Below the critical temperature, the existing saturation-pressure rule selects the stable
gas or liquid branch, regardless of the requested phase label. At and above the critical
temperature, the requested phase type selects the density solver's initial guess and is
part of the cache key. The published phase label follows the calculated density. The model
supports pure CO2 only; changing its mole count scales extensive properties without a new
density solve.

Volume is synchronized on the first initialization and after every state change, not only
after a repeated call. `getdPdTVn()` and `getdPdVTn()` use analytic Span-Wagner derivatives
in bar/K and bar per internal volume unit (1e-5 m3), respectively. The inherited density
derivatives `getdrhodP()` and `getdrhodT()` therefore return (kg/m3)/bar and (kg/m3)/K.
The utility `NeqSimSpanWagner.getPressureDerivatives(T, rho)` accepts Kelvin and mol/m3
and returns `[dP/dT, dP/drho]` in Pa/K and Pa/(mol/m3), without another density solve.

For pure ammonia, `PhaseAmmoniaEos.getViscosity()` returns Pa·s. It evaluates the
[Monogenidou, Assael and Huber (2018) correlation](https://doi.org/10.1063/1.5036724)
using the molar density of the selected Gao EOS branch. The correlation includes a
dilute-gas term, an initial-density correction and a residual term. Its published
range extends from the triple point to 725 K at pressures up to 50 MPa. Outside
this range the result is an extrapolation. For example, at 30 bara the viscosity
is about 25.14 µPa·s at 700 K. The value at 773.15 K (27.54 µPa·s) lies outside
the published temperature range. These values concern pure ammonia only.

For pure ammonia, `PhaseAmmoniaEos.getGibbsEnergy()` returns extensive Gibbs energy
in J. Divide by the phase mole count for J/mol. With enthalpy in J/mol and entropy
in J/(mol K), its Helmholtz relation is $g = h - Ts$ at the same temperature in K.
Selected forced gas and liquid states from 280 to 400 K are checked against
CoolProp 7.2.0's Gao ammonia implementation; this does not validate mixtures or every
state of the equation.

`SystemAmmoniaEos` solves density on a bracketed stable branch of the isotherm. Below the
critical temperature (405.56 K) a gas-labelled phase takes the vapour root and a liquid-labelled
phase the liquid root; when the requested branch has no root at the specified pressure the phase
returns the root of the other branch and `PhaseAmmoniaEos.init` sets the phase type to the root
it holds, also when phase types are forced. The relabelling is done in the ammonia phase class;
`TPflash` has no ammonia-specific step. Above the critical temperature the isotherm has one
root and the label is not changed. TP flashes on 15 isobars from 0.1 to 1000 bara at 196 to 700 K (7575 states,
2026-12-12) agree with CoolProp 8.1.0 within 3e-5 in density and 0.3 J/(kg K) in entropy,
with liquid and gas labels matching below the critical temperature. Saturation, two-phase
flashes and transport properties were not part of that comparison.

### Simplified SRK-CPA for ammonia

The stock ammonia row duplicates methanol's 2B parameter set. For that exact
set, `ComponentSrkCPAs` uses the ammonia fit of
[Aasen et al. (2024)](https://doi.org/10.1016/j.fluid.2024.114125) with the
simplified radial distribution function. The values correspond to
[Thermopack's ammonia CPA-5 entry](https://github.com/thermotools/thermopack/blob/ae68b6d9beb598f8bbfa1da3b04374454741c6c8/fluids/Ammonia.json#L206-L220).

| Quantity | Value |
| --- | --- |
| Attraction parameter at the critical temperature | 0.21956 Pa m⁶/mol² |
| Co-volume | 20.137 cm³/mol |
| Alpha parameter | 1.0899 |
| Association energy | 5823 J/mol |
| Dimensionless association volume | 0.71921 |

At −5 °C and 2.9 bara, `SystemSrkCPAstatoil` gives a gas density of
2.308 kg/m³. The pure ammonia reference EOS gives 2.330 kg/m³. The regression
checks saturation and phase selection from −20 to 80 °C. The fit also applies
to ammonia in mixtures using this component class. Binary interaction
parameters are unchanged and require separate mixture validation.
Other CPA component classes and custom parameter sets retain their own data.

### Ammonia refrigeration flash specifications

`SystemAmmoniaEos` starts with one mole of ammonia. Calling
`addComponent("ammonia", 1.0)` brings the inventory to two moles. The one-argument
`PSflash` and `PHflash` methods expect total entropy (J/K) and enthalpy (J).
For molar targets, pass the unit with the value. This keeps the following
calculation independent of feed amount.

```python
from neqsim import jneqsim

fluid = jneqsim.thermo.system.SystemAmmoniaEos(268.15, 2.9064)
ops = jneqsim.thermodynamicoperations.ThermodynamicOperations(fluid)
ops.TPflash()
fluid.initProperties()
entropy = fluid.getEntropy("J/molK")
fluid.setPressure(13.5)
ops.PSflash(entropy, "J/molK")  # isentropic discharge near 107.38 °C
fluid.setTemperature(303.15)
ops.TPflash()
fluid.initProperties()
enthalpy = fluid.getEnthalpy("J/mol")
fluid.setPressure(2.9064)
ops.PHflash(enthalpy, "J/mol")
fluid.initProperties()
assert fluid.getNumberOfPhases() == 2
assert abs(fluid.getTemperature("C") + 10.0) < 0.01
```

The expansion has a vapor mole fraction near 0.1447. The saturation calculation
uses the current liquid and vapor fugacity coefficients to find the two endpoints.
These checks apply to the pure ammonia reference model only.

---

## 6. Activity Coefficient (GE) Models

### 6.1 Theoretical Foundation

Activity coefficient models describe non-ideal liquid behavior through the excess Gibbs energy:

$$G^E = RT \sum_i x_i \ln \gamma_i$$

Where $\gamma_i$ is the activity coefficient of component $i$.

### 6.2 UNIFAC (Universal Functional Activity Coefficient)

Group contribution method that predicts activity coefficients from molecular group interactions:

$$\ln \gamma_i = \ln \gamma_i^C + \ln \gamma_i^R$$

Where the combinatorial ($C$) and residual ($R$) contributions are calculated from group properties.

```java
import neqsim.thermo.system.SystemUNIFAC;

SystemInterface fluid = new SystemUNIFAC(300.0, 1.0);
fluid.addComponent("methanol", 0.3);
fluid.addComponent("water", 0.7);
fluid.setMixingRule("classic");
fluid.init(0);
```

UNIFAC group lists and indexed arrays are synchronized automatically during component
construction and group alignment. Repeated initialization requires no manual group
copying. `SystemUNIFACpsrk` uses the same group assignments with its temperature-dependent
interaction parameters; UMR-PRU retains its separate group table.

### 6.3 NRTL (Non-Random Two-Liquid)

Local composition model with binary interaction parameters:

$$\ln \gamma_i = \frac{\sum_j x_j \tau_{ji} G_{ji}}{\sum_k x_k G_{ki}} + \sum_j \frac{x_j G_{ij}}{\sum_k x_k G_{kj}} \left( \tau_{ij} - \frac{\sum_m x_m \tau_{mj} G_{mj}}{\sum_k x_k G_{kj}} \right)$$

```java
import neqsim.thermo.system.SystemNRTL;

SystemInterface fluid = new SystemNRTL(300.0, 1.0);
fluid.addComponent("ethanol", 0.4);
fluid.addComponent("water", 0.6);
```

After an NRTL activity-coefficient evaluation, `ComponentGEInterface.getGamma()` and
`getLnGamma()` return the coefficient and its natural logarithm for the same evaluated state.
Both values refresh on every evaluation, including after temperature, composition, or interaction
parameter changes. The getters read stored results; changing an input requires reevaluation.
This repairs stale logarithmic state without changing the NRTL equation, excess Gibbs energy,
or fugacity calculation. Regression coverage uses prescribed binary parameters to check the
analytical equation; it does not establish experimental accuracy for a fitted mixture.

`getLnGammadt()` also publishes the analytical NRTL temperature derivative for
that evaluated state. The aqueous Henry reference uses the same interaction
parameters at infinite dilution and subtracts its temperature derivative when
forming `d(ln(phi))/dT`. See [integrated EOS/GE reference conventions](henry_water_database.md#integrated-eos-gasoil-and-ge-liquid-references)
for pure-fluid behavior and the distinct reactive-model conventions.

### 6.4 Other GE Models

| Class | Description |
|-------|-------------|
| `SystemGEWilson` | Wilson equation |
| `SystemUNIFACpsrk` | UNIFAC with PSRK parameters |
| `SystemUMRPRUEos` | Peng-Robinson with UNIFAC mixing |
| `SystemUMRPRUMCEos` | UMR-PRU with Mathias-Copeman |

Wilson activity-coefficient evaluation stores both the coefficient and its logarithm on each
component, including coefficients calculated for infinite-dilution reference states. These
values supply the solvent vapor-pressure and solute Henry-law fugacity calculations. This
repairs coefficient publication; it does not change or extend the Wilson interaction-energy
correlation or qualify additional temperature/composition ranges.

Standalone `PhaseGEUniquac`, `ComponentGEUniquac`, and `PhaseGEUniquacmodifiedHV` are
**unsupported** and throw `UnsupportedOperationException` on direct construction. Their
activity-coefficient implementation and parameter data are incomplete. Selecting `"UNIQUAC"`
or the legacy spelling `"UNIQUAQ"` for a Huron–Vidal mixing rule also throws; it no longer
silently substitutes NRTL. Select a supported model such as NRTL or a suitable UNIFAC variant
explicitly. UNIFAC subclasses retain their own activity-coefficient implementations; this
restriction does not apply to them or to the separate Coutinho UNIQUAC wax model.

---

## 7. Electrolyte Models

### 7.1 Theoretical Foundation

Electrolyte models extend CPA with electrostatic contributions for aqueous salt solutions:

$$A^{res} = A^{CPA} + A^{elec}$$

The electrostatic contribution typically includes:

$$A^{elec} = A^{MSA} + A^{Born} + A^{SR}$$

Where:
- $A^{MSA}$ = Mean Spherical Approximation (ion-ion screening)
- $A^{Born}$ = Born solvation term (ion-solvent)
- $A^{SR}$ = Short-range interactions (specific ion effects)

**Born Solvation Term:**

$$\frac{A^{Born}}{RT} = -\frac{e^2 N_A}{8\pi\varepsilon_0 k_B T} \sum_i n_i \frac{z_i^2}{\sigma_i} \left(1 - \frac{1}{\varepsilon_r}\right)$$

### 7.2 Electrolyte-CPA (Equinor)

**Recommended for:** Aqueous electrolyte solutions with associating solvents

```java
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;

SystemInterface system = new SystemElectrolyteCPAstatoil(298.15, 1.01325);
system.addComponent("water", 55.5);
system.addComponent("Na+", 1.0);
system.addComponent("Cl-", 1.0);
system.chemicalReactionInit();  // Enable pH and speciation
system.createDatabase(true);
system.setMixingRule(10);  // Required for electrolyte CPA

ThermodynamicOperations ops = new ThermodynamicOperations(system);
ops.TPflash();
```

`PhaseInterface` does not expose a general `getMeanIonicActivityCoefficient(...)` method. Activity and osmotic-coefficient access is model-specific; use the APIs and parameter-coverage checks documented in [Electrolyte CPA Model](ElectrolyteCPAModel.md) and [Pitzer Parameter Provenance and Coverage](pitzer_parameter_provenance.md).

For NaCl or KCl brine heat-capacity calculations, `SystemElectrolyteCPAstatoil`
has an opt-in water alpha. See the [brine benchmarks and setup](cpa_water_caloric.md#electrolyte-cpa-and-dissolved-salts)
for tested temperatures and salt concentrations.

### 7.3 Søreide-Whitson Model

**Application:** Gas solubility in brine, produced water systems, sour gas with formation water

The Søreide-Whitson model is a modified Peng-Robinson equation of state specifically designed for predicting gas solubility in aqueous systems containing dissolved salts. **This model is used in NeqSimLive for real-time emission calculations from produced water degassing on offshore platforms.**

The key innovation is a modified alpha function for water that incorporates salinity:

$$\alpha = A^2$$

where:

$$A(T_r, c_s) = 1.0 + 0.453 \left[ 1.0 - T_r \left( 1.0 - 0.0103 \cdot c_s^{1.1} \right) \right] + 0.0034 \left( T_r^{-3} - 1.0 \right)$$

- $T_r = T / T_c$ is the reduced temperature
- $c_s$ is the salinity expressed as equivalent NaCl molality (mol/kg H₂O)

See the [Søreide–Whitson brine example](SoreideWhitsonModel.md#java-example-basic-usage) for fluid setup and the equilibrium calculation.

> **📖 Detailed Documentation:** For complete mathematical formulation, salt type coefficients, validation data, and literature references, see [Søreide-Whitson Model Documentation](SoreideWhitsonModel.md).
>
> **Reference:** Søreide, I. & Whitson, C.H. (1992). "Peng-Robinson predictions for hydrocarbons, CO₂, N₂, and H₂S with pure water and NaCl brine". *Fluid Phase Equilibria*, 77, 217-240.

### 7.4 Other Electrolyte Models

| Class | Description | Use Case |
|-------|-------------|----------|
| `SystemPitzer` | Pitzer aqueous GE + SRK gas/oil | Concentrated brines and reactive VLLE |
| `SystemDesmukhMather` | Desmukh-Mather aqueous GE + SRK gas/oil | Reactive amine VLLE; parameter-limited scale screening |
| `SystemKentEisenberg` | Kent-Eisenberg aqueous GE + SRK gas/oil | Reactive CO2/H2S amine VLLE screening |
| `SystemDuanSun` | Historical CO2-only wrapper; conversion rejected | Not a usable gas-in-brine system. `setModel("Duan-Sun")` fails explicitly; direct `PhaseDuanSun` correlation evaluation remains available. |
| `SystemFurstElectrolyteEos` | Fürst electrolyte EoS | General electrolytes |

Mixed-ion `SystemPitzer` states fail before activity or osmotic-coefficient evaluation when a required binary,
same-sign `theta`, or ternary `psi` interaction is absent. See [Pitzer Parameter Provenance and
Coverage](pitzer_parameter_provenance.md) for dataset identity, diagnostics, and the parameter-adoption gate.

All subclasses of `SystemEosGE` can call `enableHybridEosGeFlash()` to use the fixed EOS-gas / EOS-oil / GE-aqueous
topology. This does not add missing ionic species, reactions or activity parameters to the selected GE model.


### 7.5 Electrolyte CPA-MM

`SystemElectrolyteCPAMM` is SRK-CPA with Debye-Hückel and Born terms and an ion-water
interaction: brine with gas, oil, MEG and gas hydrate, 3 to 12 times faster than
`SystemElectrolyteCPAstatoil`. Checked parameters exist for chloride brines of Na+, K+, Ca2+ and
Mg2+, and with lower accuracy for Sr2+, Ba2+ and sulfate. It reproduces 43 of 57 measured CO2 hydrate temperatures in brine within 1 K (NeqSim,
2026-11-29). See [Electrolyte CPA-MM](electrolyte_cpa_mm.md) for equations, parameters, accuracy
and limits.

```java
SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 50.0);
fluid.addComponent("methane", 5.0);
fluid.addComponent("water", 55.508);
fluid.addComponent("Na+", 1.0);
fluid.addComponent("Cl-", 1.0);
fluid.setMixingRule(10);
fluid.setMultiPhaseCheck(true);
new ThermodynamicOperations(fluid).TPflash();
```

---

## 8. Mixing Rules

### 8.1 Overview

Mixing rules determine how pure-component parameters are combined for mixtures. The choice of mixing rule is as important as the choice of equation of state.

### 8.2 Classic Mixing Rules

**van der Waals One-Fluid Mixing Rule:**

$$a_{mix} = \sum_i \sum_j x_i x_j a_{ij}$$

$$b_{mix} = \sum_i x_i b_i$$

With combining rule:

$$a_{ij} = \sqrt{a_i a_j}(1 - k_{ij})$$

| Type | Name | Description |
|------|------|-------------|
| 1 | `NO` | All $k_{ij} = 0$ (no interactions) |
| 2 | `CLASSIC` | Classic with database $k_{ij}$ |
| 8 | `CLASSIC_T` | Normalized T-dependency: $k_{ij}(T) = k_{ij,0} + k_{ij,T} \left(\frac{T}{273.15\ \mathrm{K}} - 1\right)$ |
| 12 | `CLASSIC_T2` | Inverse T-dependency: $k_{ij}(T) = k_{ij,0} + \frac{k_{ij,T}}{T}$ |

### 8.3 Huron-Vidal Mixing Rules

Combines cubic EoS with activity coefficient models at infinite pressure:

$$a_{mix} = b_{mix} \left( \sum_i x_i \frac{a_i}{b_i} - \frac{G^E}{\Lambda} \right)$$

Where $\Lambda \approx 0.693$ for SRK.

| Type | Name | Description |
|------|------|-------------|
| 3 | `CLASSIC_HV` | Huron-Vidal with database NRTL parameters |
| 4 | `HV` | HV with temperature-dependent parameters |

**Usage with GE model:**

```java
fluid.setMixingRule("HV", "UNIFAC_UMRPRU");
fluid.setMixingRule("HV", "NRTL");
```

On a UMR-PRU fluid (`SystemUMRPRUEos`, `SystemUMRPRUMCEos`, `SystemUMRPRUMCEosNew`) `setMixingRule("HV")`
selects `UNIFAC_UMRPRU` unless another GE model has been chosen. The JSON process builder and the MCP runners
use this for the model name `UMRPRU`.

### 8.4 Wong-Sandler Mixing Rule

Matches both second virial coefficient and excess Gibbs energy:

$$b_{mix} = \frac{\sum_i \sum_j x_i x_j \left( b - \frac{a}{RT} \right)_{ij}}{1 - \frac{A_\infty^E}{CRT} - \sum_i x_i \frac{a_i}{RTb_i}}$$

| Type | Name | Description |
|------|------|-------------|
| 5 | `WS` | Wong-Sandler (NRTL-based) |

```java
fluid.setMixingRule("WS", "NRTL");
```

### 8.5 CPA Mixing Rules

| Type | Name | Description |
|------|------|-------------|
| 7 | `CPA_MIX` | Classic for CPA systems |
| 9 | `CLASSIC_T_CPA` | Temperature-dependent CPA |
| 10 | `CLASSIC_TX_CPA` | **Recommended** T and x dependent for CPA |

**Mixing Rule 10 Auto-Selection:**

Mixing rule 10 automatically selects the appropriate sub-type:

| Condition | Sub-Type | Description |
|-----------|----------|-------------|
| Symmetric $k_{ij}$, no T-dependency | `classic-CPA` | Simple symmetric |
| Symmetric $k_{ij}$, with T-dependency | `classic-CPA_T` | Temperature-dependent |
| Asymmetric $k_{ij}$ ($k_{ij} \neq k_{ji}$), or two limits with different temperature coefficients | `classic-CPA_Tx` | Full asymmetric, up to four parameters per pair |

Each of the two limits of a `classic-CPA_Tx` pair can have its own temperature coefficient. See
[composition-dependent pairs](mixing_rules_guide.md#composition-dependent-pairs-four-parameters).

### 8.6 Søreide-Whitson Mixing Rule

| Type | Name | Description |
|------|------|-------------|
| 11 | `SOREIDE_WHITSON` | Salinity-dependent for sour gas/brine |

### 8.7 Setting Mixing Rules

```java
// By integer value
fluid.setMixingRule(2);

// By name
fluid.setMixingRule("classic");
fluid.setMixingRule("HV");
fluid.setMixingRule("WS");

// By enum
fluid.setMixingRule(EosMixingRuleType.CLASSIC);

// With GE model (for HV/WS)
fluid.setMixingRule("HV", "UNIFAC_UMRPRU");
fluid.setMixingRule("WS", "NRTL");
```

### 8.8 Setting Custom kij Values

```java
EosMixingRulesInterface mixRule = fluid.getPhase(0).getMixingRule();

// Set symmetric kij
mixRule.setBinaryInteractionParameter(0, 1, 0.12);

// Set asymmetric kij (for CPA)
mixRule.setBinaryInteractionParameterij(0, 1, 0.08);  // kij
mixRule.setBinaryInteractionParameterji(0, 1, 0.12);  // kji
// Optional: a temperature coefficient for each of the two limits (rule 10)
mixRule.setBinaryInteractionParameterijT1(0, 1, 2.0e-4);
mixRule.setBinaryInteractionParameterjiT1(0, 1, -1.0e-4);

// Obtain the rule again after selecting CLASSIC_T
fluid.setMixingRule(EosMixingRuleType.CLASSIC_T);
EosMixingRulesInterface temperatureDependentRule =
    fluid.getPhase(0).getMixingRule();
temperatureDependentRule.setBinaryInteractionParameter(0, 1, 0.10);
temperatureDependentRule.setBinaryInteractionParameterT1(0, 1, 0.001);
```

For `CLASSIC_T`, `kij0` is the interaction parameter at 273.15 K and `kijT` is a
dimensionless coefficient for the normalized temperature shift. For `CLASSIC_T2`, `kijT`
has units of kelvin because the implementation divides it by absolute temperature in kelvin.

---

## 9. Auto-Select Model Feature

### 9.1 Overview

NeqSim provides an `autoSelectModel()` method that automatically chooses an appropriate thermodynamic model based on the components in your fluid. This is useful for quick setups or when you're unsure which model to use.

### 9.2 Current Source Behavior

The heuristic is implemented by `SystemThermo.autoSelectModel()`. It returns a model-converted
`SystemInterface`, so callers must retain the returned object. The current decision order is:

| First matching condition | Returned model |
|--------------------------|----------------|
| MDEA + water + CO₂ | `Electrolyte-ScRK-EOS` |
| Any of water, methanol, MEG, TEG, ethanol, or DEG, plus a recognized ion | `Electrolyte-CPA-EOS-statoil` |
| Any of water, methanol, MEG, TEG, ethanol, or DEG, without a recognized ion | `CPAs-SRK-EOS-statoil` |
| Mercury, with none of the earlier associating components | `SRK-TwuCoon-Statoil-EOS` |
| Otherwise | `SRK-EOS` |

The source contains a later pure-water `ScRK-EOS` branch, but it is unreachable because water
already matches the preceding associating-component condition. Consequently, current pure-water
auto-selection returns `CPAs-SRK-EOS-statoil`, not `ScRK-EOS`.

This is a convenience heuristic, not a validation or model-ranking service. It does not inspect
property targets, operating range, binary-parameter coverage, or uncertainty. For engineering
work, make the model choice explicit and validate it against relevant data.

### 9.4 Usage

```java
import neqsim.thermo.Fluid;

// Method 1: Using Fluid builder with autoSelectModel
Fluid fluidBuilder = new Fluid();
fluidBuilder.setAutoSelectModel(true);
SystemInterface fluid = fluidBuilder.create("black oil with water");

// Method 2: Calling autoSelectModel() on existing fluid
SystemInterface gas = new SystemSrkEos(300.0, 50.0);
gas.addComponent("methane", 0.80);
gas.addComponent("water", 0.15);
gas.addComponent("MEG", 0.05);
gas.createDatabase(true);

// Retain the returned model-converted system.
SystemInterface optimizedFluid = gas.autoSelectModel();
optimizedFluid.autoSelectMixingRule();
```

### 9.5 Auto-Select Mixing Rule

There is also an `autoSelectMixingRule()` method. It mutates the selected system and uses model-name/component checks; it does not validate parameter coverage:

```java
fluid.autoSelectMixingRule();  // Automatically sets appropriate mixing rule
```

---

## 10. Model Selection Guidelines

### 10.1 Quick Reference Table

| System Type | Recommended Model | Mixing Rule | Notes |
|-------------|-------------------|-------------|-------|
| Dry natural gas | `SystemSrkEos` | `classic` (2) | Simple, fast |
| Wet gas / condensate | `SystemPrEos` | `classic` (2) | Better for C7+ |
| Black oil with TBP | `SystemPrEos` | `classic` (2) | With characterization |
| Water-hydrocarbon | `SystemSrkCPAstatoil` | `CLASSIC_TX_CPA` (10) | Handles association |
| Glycol dehydration | `SystemSrkCPAstatoil` | `CPA_MIX` (7) or (10) | MEG, TEG, DEG |
| Sour gas with brine | `SystemSoreideWhitson` | `SOREIDE_WHITSON` (11) | Salinity-dependent |
| Amine gas treating | `SystemSrkEos` | `HV` (4) | With NRTL |
| Fiscal metering | `SystemGERG2008Eos` | N/A | ISO 20765-2 |
| CCS / CO2 transport | `SystemEOSCGEos` | N/A | Flue gas components |
| Electrolyte solutions | `SystemElectrolyteCPAstatoil` | (10) | With chemicalReactionInit |
| Polar organics | `SystemUNIFAC` | N/A | Group contribution |
| High-pressure polar | `SystemPrEos` | `WS` (5) | Wong-Sandler |

### 10.2 Decision Flow

```
1. Is high accuracy required for custody transfer?
   └─ YES → Use GERG-2008 or EOS-CG

2. Does the system contain electrolytes (Na+, Cl-, etc.)?
   └─ YES → Use Electrolyte-CPA

3. Does the system contain water, glycols, or alcohols?
   └─ YES → Use CPA models (SystemSrkCPAstatoil)

4. Is it a sour gas system with brine?
   └─ YES → Use Søreide-Whitson

5. Is it a non-ideal organic mixture?
   └─ YES → Use UNIFAC or NRTL with HV/WS mixing

6. Is it a standard hydrocarbon system?
   └─ YES → Use SRK or PR with classic mixing
```

### 10.3 Performance vs. Accuracy Trade-offs

| Model Type | Speed | Accuracy | Memory |
|------------|-------|----------|--------|
| Cubic (SRK/PR) | ⚡⚡⚡ Fast | ★★★ Good | Low |
| CPA | ⚡⚡ Medium | ★★★★ Very Good | Medium |
| GERG-2008 | ⚡ Slow | ★★★★★ Excellent | High |
| UNIFAC | ⚡⚡ Medium | ★★★ Good | Medium |
| Electrolyte-CPA | ⚡ Slow | ★★★★ Very Good | High |

---

## 11. Complete Reference Tables

### 11.1 All System Classes

| Class | Category | Description |
|-------|----------|-------------|
| `SystemSrkEos` | Cubic | Standard SRK |
| `SystemSrkPenelouxEos` | Cubic | SRK with volume correction |
| `SystemSrkMathiasCopeman` | Cubic | SRK with MC alpha function |
| `SystemSrkTwuCoonEos` | Cubic | SRK with Twu-Coon alpha |
| `SystemSrkTwuCoonParamEos` | Cubic | SRK Twu-Coon parameterized |
| `SystemSrkTwuCoonStatoilEos` | Cubic | SRK Twu-Coon Equinor version |
| `SystemSrkSchwartzentruberEos` | Cubic | SRK-Schwartzentruber |
| `SystemSrkEosvolcor` | Cubic | SRK with volume correction |
| `SystemPrEos` | Cubic | Standard PR |
| `SystemPrEos1978` | Cubic | Original 1978 PR |
| `SystemPrMathiasCopeman` | Cubic | PR with MC alpha |
| `SystemPrDanesh` | Cubic | Modified PR |
| `SystemPrEosvolcor` | Cubic | PR with volume correction |
| `SystemPrEosDelft1998` | Cubic | Delft 1998 PR |
| `SystemPrGassemEos` | Cubic | Gassem PR |
| `SystemRKEos` | Cubic | Original RK |
| `SystemTSTEos` | Cubic | Twu-Sim-Tassone |
| `SystemBWRSEos` | Cubic | Benedict-Webb-Rubin-Starling |
| `SystemCSPsrkEos` | Corresponding states | SRK mixture volume and methane MBWR reference |
| `SystemPsrkEos` | Cubic | PSRK |
| `SystemSrkCPA` | CPA | Standard SRK-CPA |
| `SystemSrkCPAs` | CPA | Alternative SRK-CPA |
| `SystemSrkCPAstatoil` | CPA | **Recommended** Equinor SRK-CPA |
| `SystemPrCPA` | CPA | PR-CPA |
| `SystemUMRCPAEoS` | CPA | UMR-CPA |
| `SystemPCSAFT` | SAFT | PC-SAFT |
| `SystemPCSAFTa` | SAFT | PC-SAFT with self- and cross-association. For components with site schemes and SAFT association parameters, site balances are solved at each trial volume for residual Helmholtz energy, pressure and fugacity coefficients. |
| `SystemGERG2008Eos` | Reference | GERG-2008 (ISO 20765-2) |
| `SystemGERG2004Eos` | Reference | GERG-2004 (older version) |
| `SystemGERGwaterEos` | Reference | GERG with water |
| `SystemEOSCGEos` | Reference | EOS-CG for CCS |
| `SystemSpanWagnerEos` | Reference | Span-Wagner for CO2 |
| `SystemLeachmanEos` | Reference | Leachman for H2 |
| `SystemArgonSolidHelmholtzEos` | Solid reference | Experimental pure solid argon |
| `SystemSolidHelmholtzEos` | Solid reference | Extensible pure single-component solid Helmholtz system |
| `SystemVegaEos` | Reference | Vega equation |
| `SystemAmmoniaEos` | Reference | Ammonia-specific |
| `SystemBnsEos` | Reference | Volume-corrected BNS gas properties with fitted LBC viscosity and optional helium. See [fluid creation](fluid_creation_guide.md#53-other-reference-equations). |
| `SystemUNIFAC` | GE | UNIFAC |
| `SystemUNIFACpsrk` | GE | UNIFAC-PSRK |
| `SystemNRTL` | GE | NRTL |
| `SystemGEWilson` | GE | Wilson |
| `SystemUMRPRUEos` | GE-EoS | UMR-PRU |
| `SystemUMRPRUMCEos` | GE-EoS | UMR-PRU-MC |
| `SystemElectrolyteCPA` | Electrolyte | Electrolyte CPA |
| `SystemElectrolyteCPAstatoil` | Electrolyte | **Recommended** Equinor Electrolyte CPA |
| `SystemElectrolyteCPAMM` | Electrolyte | Electrolyte CPA-MM |
| `SystemFurstElectrolyteEos` | Electrolyte | Fürst electrolyte |
| `SystemFurstElectrolyteEosMod2004` | Electrolyte | Modified Fürst (2004) |
| `SystemSoreideWhitson` | Electrolyte | Søreide-Whitson for sour gas |
| `SystemPitzer` | Electrolyte | Pitzer model |
| `SystemDesmukhMather` | Electrolyte | Desmukh-Mather |
| `SystemKentEisenberg` | Electrolyte | Kent-Eisenberg |
| `SystemDuanSun` | Electrolyte | Duan-Sun |
| `SystemIdealGas` | Ideal | Ideal gas law |
| `SystemWaterIF97` | Water | IF-97 for steam |

For CSP-SRK, the methane reference temperature depends on the initialized SRK mixture
attraction and covolume. NeqSim solves that mapping at the mixture volume before
evaluating fugacity and residual caloric properties. Temperature derivatives follow the
implicit reference temperature at fixed volume and composition. The BWRS exponential
terms use the same density integral for each temperature-dependent coefficient and its
derivatives. A nonpositive or nonfinite mapped
state or a reference temperature that fails to converge raises an exception naming the
variable. The forced-gas regression covers 240 K at 50 bara and 158 K at 5.662 bara.
The tests preserve the SRK volume at those states, check Helmholtz derivatives against
finite differences and recover the molar enthalpy, entropy and heat capacity of the
reference phase in the pure-methane limit.

### 11.2 All Mixing Rules

| Type | Name | String Key | Best For |
|------|------|------------|----------|
| 1 | NO | `"NO"` | Ideal mixtures |
| 2 | CLASSIC | `"classic"` | General hydrocarbons |
| 3 | CLASSIC_HV | `"CLASSIC_HV"` | Polar mixtures |
| 4 | HV | `"HV"` | Alcohol-water-HC |
| 5 | WS | `"WS"` | High-pressure polar |
| 7 | CPA_MIX | `"CPA_MIX"` | CPA systems |
| 8 | CLASSIC_T | `"CLASSIC_T"` | T-dependent kij |
| 9 | CLASSIC_T_CPA | `"CLASSIC_T_CPA"` | CPA with T-dependency |
| 10 | CLASSIC_TX_CPA | `"CLASSIC_TX_CPA"` | **Recommended for CPA** |
| 11 | SOREIDE_WHITSON | `"SOREIDE_WHITSON"` | Sour gas, brine |
| 12 | CLASSIC_T2 | `"CLASSIC_T2"` | Inverse T-dependency |

---

## See Also

- [Fluid Creation Guide](fluid_creation_guide.md) - Complete guide to creating fluids
- [Mixing Rules Guide](mixing_rules_guide.md) - Detailed mixing rule documentation
- [GERG-2008 and EOS-CG](gerg2008_eoscg.md) - Reference equation details
- [Experimental Solid Helmholtz Models](solid_helmholtz_models.md) - Pure solid-state and para-hydrogen freezing-point workflows
- [Empirical Solid Fugacity References](empirical_solid_fugacity.md) - Liquid and opt-in sublimation references, density units, and solid-selection behavior
- [Electrolyte CPA Model](ElectrolyteCPAModel.md) - Electrolyte model documentation
- [Søreide-Whitson Model](SoreideWhitsonModel.md) - Gas solubility in brine, produced water emissions
- [Flash Calculations Guide](flash_calculations_guide.md) - Thermodynamic operations
- [Mathematical Models](mathematical_models.md) - Equation derivations
- [Offshore Emission Reporting](../emissions/OFFSHORE_EMISSION_REPORTING.md) - Emission calculations using Søreide-Whitson

---
