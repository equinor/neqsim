---
title: Thermal Conductivity Models
description: This guide documents the thermal conductivity calculation methods available in NeqSim for gas, liquid, and multiphase systems.
---

This guide documents the thermal conductivity calculation methods available in NeqSim for gas, liquid, and multiphase systems.

## Table of Contents

- [Overview](#overview)
- [Available Models](#available-models)
  - [Pure methanol vapour](#pure-methanol-vapour)
  - [PFCT (Pedersen)](#pfct-pedersen)
  - [Chung Method](#chung-method)
  - [Chung Dense Method](#chung-dense-method)
  - [Polynomial Correlation](#polynomial-correlation)
  - [CO₂ Reference](#co2-reference)
  - [Filippov Liquid Mixing and Pressure Factor](#filippov-liquid-mixing-and-pressure-factor)
- [Model Selection Guide](#model-selection-guide)
- [Usage Examples](#usage-examples)

---

## Overview

Thermal conductivity ($\lambda$ or $k$) describes a material's ability to conduct heat. It is essential for:
- Heat exchanger design
- Pipeline heat loss calculations
- Thermal simulation of process equipment

**Units:**
- Default output: **W/(m·K)** (Watts per meter-Kelvin)

**Setting a conductivity model:**
```java
fluid.getPhase("gas").getPhysicalProperties().setConductivityModel("Chung");
fluid.getPhase("oil").getPhysicalProperties().setConductivityModel("PFCT");
fluid.getPhase("gas").initPhysicalProperties();
fluid.getPhase("oil").initPhysicalProperties();
```

Select the model after the flash and initial property calculation, then reinitialize each changed
phase as shown. Model keys are case-sensitive. Unsupported keys currently fall back to `PFCT`, so
use one of the documented keys and cover model selection in tests.

---

## Available Models

### Pure methanol vapour

The default gas method for pure methanol uses the dilute term and residual
polynomial of [Sykioti et al. (2013)](https://doi.org/10.1063/1.4829449),
Eqs. (8) and (9). It omits the critical enhancement. Use a reference model
for near-critical work. The [vapour viscosity guide](viscosity_models#pure-methanol-vapour)
describes the common temperature and density transition to PFCT. During that
transition the residual polynomial uses at most 660 K, the upper limit of the
published correlation. Select `PFCT` explicitly to recover the previous gas
method. Liquid and mixture model selection is unchanged.

### PFCT (Pedersen)

The Pedersen Corresponding States method uses methane as a reference fluid with molecular weight corrections.

**Class:** `PFCTConductivityMethodMod86`

The scaled methane state can cross saturation before the target fluid boils.
PFCT therefore takes the methane root on the same side as the solved phase, for
every equation of state and for mixtures. The phase counts as a liquid when its
molar volume is below the mole-weighted sum of the SRK critical volumes. For
example, at 20 bara propane retains liquid conductivity and viscosity at 53 °C,
even if its phase label reads `gas`. The root selection does not change the flash
or the phase label.

**Principle:**
Uses corresponding states with methane as reference:

$$\lambda_{mix} = \lambda_{ref}(T_0, P_0) \cdot \frac{\alpha_{mix}}{\alpha_0}$$

where:
- $\lambda_{ref}$ is methane thermal conductivity at corresponding conditions
- $T_0, P_0$ are the corresponding temperature and pressure
- $\alpha$ are molecular weight correction factors

**Corresponding state mapping:**
$$T_0 = T \cdot \frac{T_{c,ref}}{T_{c,mix}} \cdot \frac{\alpha_0}{\alpha_{mix}}$$

$$P_0 = P \cdot \frac{P_{c,ref}}{P_{c,mix}} \cdot \frac{\alpha_0}{\alpha_{mix}}$$

**Range of the methane equations.** Light gases are scaled to methane at a high temperature: nitrogen at
400 °C to about 1,000 K. The equations for methane do not hold there. NeqSim therefore takes the
dilute-gas part from the [Chung method](#chung-method) when $T_0$ is above 500 K, or when the gas has 10 mol% hydrogen
or more. The change is gradual from 400 K and from zero hydrogen. The effect of pressure still comes
from the methane equations. Hydrogen dissolved in a liquid is not affected.

Difference from CoolProp at 1 bara. For mixtures, the pure-gas values are combined with the Wassiljewa
equation, which adds an uncertainty of a few percent.

| Gas | Temperature | Difference |
|---|---|---|
| Nitrogen, 1 to 200 bara | 25 to 400 °C | up to 4 % |
| Air | 25 to 600 °C | up to 4 % |
| Methane, 1 to 100 bara | 25 to 500 °C | -5 to +4 % |
| Natural gas with 85 % methane | 25 to 300 °C | up to 3 % |
| Flue gas with 8 % water and 4 % CO₂ | 200 to 600 °C | up to 5 % |
| 5 to 50 % hydrogen in methane | 25 to 150 °C | up to 4 % |
| 90 to 95 % hydrogen in methane | 25 to 150 °C | -7 to -10 % |
| 75 % hydrogen in nitrogen | 25 to 400 °C | -7 to -10 % |
| Ethane | 25 °C | +16 % |
| Helium, 1 to 100 bara | 20 °C | up to 3 % |
| Helium, 20 bara | -73 to 427 °C | up to 2 % |
| Para-hydrogen, 20 bara | -73 to 427 °C | -11 to -17 % |

A warning is logged if a method gives a negative conductivity. The value is then replaced with 1e-5 W/(m·K).

**Applicable phases:** Gas, Oil

**Best for:**
- Petroleum mixtures
- Hot gas, and gas with hydrogen
- Systems with characterized fractions

**Usage:**
```java
fluid.getPhase("oil").getPhysicalProperties().setConductivityModel("PFCT");
```

---

### Chung Method

The Chung method (1988) is a corresponding states correlation based on kinetic theory.

**Class:** `ChungConductivityMethod`

**Equation (dilute gas):**
$$\lambda_0 = \frac{7.452 \eta_0 \Psi}{M}$$

where:
- $\eta_0$ is the dilute gas viscosity from `DiluteGasViscosity`: the Chung equation, and the KTA correlation for helium
- $\Psi$ is a correction factor
- $M$ is molar mass

The correction factor accounts for:
- Polyatomic structure
- Polar effects
- Association

**Dense fluid correction:**
$$\lambda = \lambda_0 \cdot G_2(T^*, \rho^*) + B_1 q B_2$$

where $G_2$ and $B$ terms account for density effects.

**Applicable phases:** Primarily gas phase

**Best for:**
- Gas-phase calculations
- Polar gases
- As baseline correlation

**Usage:**
```java
fluid.getPhase("gas").getPhysicalProperties().setConductivityModel("Chung");
fluid.getPhase("gas").initPhysicalProperties();
```

---

### Chung Dense Method

`Chung-dense` implements the full Chung et al. correlation, including dilute-gas and
density-dependent contributions. Use it when pressure or liquid-like density makes the dilute
`Chung` model insufficient.

The implementation uses Chung's conformal mixture rules with unity binary combining factors,
including the effective transport molar mass, critical volume, critical temperature, acentric
factor, dipole and association terms. The actual mixture molar mass converts EOS mass density
to molar density. Ideal-gas molar heat capacity is independent of the total phase amount.
The association input is the component's **viscosity correction factor**, not its CPA association volume.

The dense equation is evaluated consistently in SI:

$$\lambda = \frac{31.2\eta_0\Psi}{M}\left(H_2^{-1}+B_6 y\right)+q B_7 y^2\sqrt{T_r}H_2$$

Here $M$ is in kg/mol, $\eta_0$ in Pa s, $y=\rho_{mol}V_c/6$ with matched volume units,
$T_r=T/T_c$, and $q=3.586\times10^{-3}\sqrt{T_c/M}/V_c^{2/3}$ for $V_c$ in cm³/mol.
The collision integral uses $T^*=1.2593T_r$. Coefficients follow the original Chung table
reproduced in [Bouraba et al. (2017), Table A.2](https://doi.org/10.1016/j.ijrefrig.2017.05.008),
including the negative association coefficient in $B_6$ and the original $B_7$ row.
They differ from some reproductions of the fifth-edition table. This choice is explicit;
it is not a claim that every later handbook coefficient table has been independently inspected.

Zero density uses the analytic limit; `expm1` prevents cancellation at very low density.
Nonfinite inputs, nonpositive required constants, unnormalized compositions, negative density,
$y\geq1$, and $T^*$ outside 0.3–100 are rejected. There is **no critical enhancement**;
these bounds are mathematical/domain guards, not a guarantee of accuracy for every fluid
within them. Use a qualified reference-fluid model for near-critical design calculations.

This corrects the earlier amount-dependent heat capacity, reduced temperature, mixture rules,
transport-association input, mixed CGS/SI conversion and missing $B_7$ dense term.
Only explicitly selected `Chung-dense` calculations change. PFCT defaults are unchanged.
Frozen equation checks, amount invariance and lifecycle regressions are described in the
[method audit](method_alignment_audit).

**Class:** `ChungDenseConductivityMethod`

**Applicable phases:** Gas and liquid

**Usage:**

```java
fluid.getPhase("gas").getPhysicalProperties().setConductivityModel("Chung-dense");
fluid.getPhase("gas").initPhysicalProperties();
```

---

### Polynomial Correlation

Uses component-specific polynomial coefficients from the database.

**Class:** `Conductivity` (in liquid package)

**Equation:**
$$\lambda = A + BT + CT^2$$

where A, B, C are component-specific parameters.

**Database columns:** `LIQUIDCONDUCTIVITY1`, `LIQUIDCONDUCTIVITY2`, `LIQUIDCONDUCTIVITY3`

**Mixing rule:**
$$\lambda_{mix} = \sum_i x_i \lambda_i$$

**Applicable phases:** Liquid

**Best for:**
- Pure components with available parameters
- Simple liquid mixtures

**Usage:**
```java
fluid.getPhase("oil").getPhysicalProperties().setConductivityModel("polynom");
fluid.getPhase("oil").initPhysicalProperties();
```

---

### CO2 Reference

Pure-CO₂ thermal conductivity model implemented as a polynomial fit to reference data generated
with CoolProp. The implementation is checked against NIST values in
`CO2ConductivityMethodTest`. A Span-Wagner, GERG or EOS-CG phase uses its own density. For all other
equations of state the density is solved from Span-Wagner at the temperature and pressure of the phase.

**Class:** `CO2ConductivityMethod`

**Constraint:** The phase must contain pure CO₂. The implementation rejects mixtures; do not use
`CO2Model` for CO₂-rich multicomponent streams.

**Range:** Compared with CoolProp (Huber et al., 2016), the polynomial is within 3% from 220 to 290 K up to
400 bara, and within 7% at 320 K outside the critical region. Close to the critical point (for example 19% low at
310 K and 80 bara) the critical enhancement is missing. Above 350 K it must not be used: it is 17% low at 400 K and
200 bara, and 41% high at 500 K and 1 bara. `getConductivityModelWarning()` reports temperatures above 320 K. Use
`PFCT` for hot CO₂.

**Best for:**
- Pure CO₂ systems
- CCS applications
- Reference calculations

**Usage:**
```java
fluid.getPhase("gas").getPhysicalProperties().setConductivityModel("CO2Model");
fluid.getPhase("gas").initPhysicalProperties();
```

---

## Filippov Liquid Mixing and Pressure Factor

The `Filippov` key combines database liquid polynomials using mass fractions. It is also
the built-in aqueous conductivity model in the explicitly selected `GLYCOL`, `AMINE` and
`CO2WATER` model sets:

$$k_0=\sum_i w_i k_i-0.72\sum_{i<j}w_iw_j|k_i-k_j|$$

Its enabled-by-default pressure option now evaluates the complete Missenard-derived
Danner/Daubert expression published in the
[AFT CHEMPAK manual, section 8.6.5](https://docs.aft.com/fathom/ChempakTechnicalInformationDetailedDiscussion.html):

$$F=0.98+0.0079P_rT_r^{1.4}+0.63T_r^{1.2}\frac{P_r}{30+P_r}$$

Here $T_r=T/\sum_i x_iT_{c,i}$ and $P_r=P/\sum_i x_iP_{c,i}$; T is K,
and P and Pc use the same pressure unit (internally bara). The output is $k=k_0\max(1,F)$
in W/(m K). The previously implemented square-root factor omitted the rational term.

The unity floor and bypass at $T_r\geq0.95$ or $P_r<0.01$ are retained implementation
choices, not accuracy bounds supplied by CHEMPAK. Pseudo-critical data below 1e-10
(K or bara) bypasses the correction; this does not qualify the uncorrected polynomials.
Nonfinite pseudo-critical data returns NaN; nonfinite state values can also yield NaN.
The cutoff at 0.95 is discontinuous.
No saturation pressure is calculated or subtracted.

This qualifies implementation of that analytic derived expression, not the original
Missenard tabulated-Q variant or sixth-edition conformance. The mixture pseudo-critical
extension and database polynomial fits need independent physical validation. Do not infer
an uncertainty or a design validity envelope from the numerical tests. Default PFCT
selection is unchanged. The specialized sets above receive this correction automatically
for their aqueous phases; their physical accuracy is not established by the route tests.
For positive Tr below 0.95 and Pr at most 0.5, the full factor is below 0.994, so the unity
floor can return one without evaluating a fractional power. Higher-pressure calculations
use one fifth root to supply both temperature powers.

The following example, including the disable switch, executes in
`FilippovConductivityMethodTest.guideExampleAndPressureUnits`:

```java
SystemInterface fluid = new SystemSrkEos(350, 100);
fluid.addComponent("n-hexane", 1);
fluid.setMixingRule("classic");
new ThermodynamicOperations(fluid).TPflash();
fluid.initProperties();
fluid.getPhase(0).getPhysicalProperties().setConductivityModel("Filippov");
fluid.getPhase(0).initPhysicalProperties();
double corrected = fluid.getPhase(0).getThermalConductivity("W/mK");
FilippovConductivityMethod model = (FilippovConductivityMethod)
    fluid.getPhase(0).getPhysicalProperties().getConductivityModel();
model.setUsePressureCorrection(false);
fluid.getPhase(0).initPhysicalProperties();
double uncorrected = fluid.getPhase(0).getThermalConductivity("W/mK");
```

Use the existing Java phase/property interfaces (or the same objects through the Python
bridge). No detached conductivity implementation or new invocation protocol is introduced.
See the [method audit](method_alignment_audit) for frozen equation values and exclusions.

---

## Model Selection Guide

| Application | Recommended Model | Notes |
|-------------|-------------------|-------|
| Petroleum mixtures | PFCT | Corresponding states with MW correction |
| Low-density gas | Chung | Dilute-gas contribution |
| Dense gas | Chung-dense | Includes density-dependent contribution |
| Liquid hydrocarbons | PFCT | Check against liquid data for the fluid and state |
| Simple liquid mixtures | polynom | Uses database parameters |
| Pure CO₂ | CO2Model | Rejects mixtures; use below 320 K and outside the critical region |
| Hot gas, gas with hydrogen | PFCT | Dilute part from Chung, see the range above |
| Polar systems | Chung | Includes polar corrections |

Additional implemented keys are `friction theory`, `WaterModel`, and `H2Model`.

**Liquid hydrocarbon warning.** Check `Chung-dense` and `friction theory` against
independent liquid data before using them for heat-transfer calculations. For
liquid n-heptane at 300 K and 10 bara with SRK, the two conductivity models give
0.0392 and 0.7382 W/(m·K), respectively. PFCT gives 0.1121 W/(m·K), compared
with the 0.1232 W/(m·K) saturated-liquid benchmark used by the conductivity tests.
This benchmark is an approximate comparison at 10 bara. These differences
concern conductivity only. They motivate a warning for NeqSim's implementations.
The comparison does not establish a universal temperature or pressure cutoff.

Selecting either method on an oil or liquid phase with positive hydrocarbon mole
fraction emits a Log4j warning if WARN is enabled. After a flash, read
`phase.getPhysicalProperties().getConductivityModelWarning()` to check the
current selection even with logging disabled. The check uses the phase label and
composition. It does not infer phase from density, change the requested method,
or repeat the log message during property initialization. An empty string
means no specific warning applies. It does not certify the result.

---

## Usage Examples

### Basic Conductivity Calculation

This complete Java 17 program is compiled and executed directly from this page by the
documentation regression suite.

<!-- thermal-conductivity-example: basic -->

```java
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class ThermalConductivityQuickStart {
  public static void main(String[] args) {
    SystemInterface fluid = new SystemSrkEos(350.0, 50.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.05);
    fluid.setMixingRule("classic");

    new ThermodynamicOperations(fluid).TPflash();
    fluid.initPhysicalProperties();

    double gasConductivityWPerMeterK =
        fluid.getPhase("gas").getThermalConductivity("W/mK");
    if (!Double.isFinite(gasConductivityWPerMeterK)
        || gasConductivityWPerMeterK <= 0.0) {
      throw new IllegalStateException("Expected finite positive gas thermal conductivity");
    }
  }
}
```

### Comparing Conductivity Models

```java
String[] models = {"PFCT", "Chung-dense"};
double[] conductivities = new double[models.length];

for (int i = 0; i < models.length; i++) {
    SystemInterface fluid = new SystemSrkEos(350.0, 50.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.05);
    fluid.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();
    
    fluid.getPhase("gas").getPhysicalProperties().setConductivityModel(models[i]);
    fluid.getPhase("gas").initPhysicalProperties();
    conductivities[i] = fluid.getPhase("gas").getThermalConductivity("W/mK");
}
```

### Conductivity vs Pressure

```java
SystemInterface baseFluid = new SystemSrkEos(350.0, 10.0);
baseFluid.addComponent("methane", 1.0);
baseFluid.setMixingRule("classic");

double[] pressuresBara = {10, 50, 100, 150, 200};
double[] conductivities = new double[pressuresBara.length];

for (int i = 0; i < pressuresBara.length; i++) {
    SystemInterface fluid = baseFluid.clone();
    fluid.setPressure(pressuresBara[i], "bara");
    
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initPhysicalProperties();
    
    conductivities[i] = fluid.getPhase(0).getThermalConductivity("W/mK");
}
```

### Two-Phase System

```java
SystemInterface fluid = new SystemSrkEos(280.0, 30.0);
fluid.addComponent("methane", 0.5);
fluid.addComponent("n-pentane", 0.5);
fluid.setMixingRule("classic");
fluid.setMultiPhaseCheck(true);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
fluid.initPhysicalProperties();

double gasConductivity = fluid.hasPhaseType("gas")
    ? fluid.getPhase("gas").getThermalConductivity("W/mK") : Double.NaN;
double oilConductivity = fluid.hasPhaseType("oil")
    ? fluid.getPhase("oil").getThermalConductivity("W/mK") : Double.NaN;
```

---

## Physical Background

### Kinetic Theory (Dilute Gas)

For dilute gases, thermal conductivity is related to viscosity through:

$$\lambda = \frac{f \cdot \eta \cdot C_v}{M}$$

where:
- $f$ is the Eucken factor (typically 1.32 for monoatomic, 1.77 for polyatomic)
- $\eta$ is dynamic viscosity
- $C_v$ is heat capacity at constant volume
- $M$ is molar mass

### Mixing Rules

For mixtures, thermal conductivity is typically calculated using:

**Mass fraction weighting:**
$$\lambda_{mix} = \sum_i w_i \lambda_i$$

**Molar weighting with interaction:**
$$\lambda_{mix} = \sum_i \sum_j \frac{x_i x_j \lambda_{ij}}{\sum_k x_k \phi_{ik}}$$

where $\lambda_{ij}$ is a combining rule and $\phi_{ik}$ is an interaction factor.

### Pressure Effects

Thermal conductivity increases with pressure, particularly in dense fluids:

- At low pressures: $\lambda \approx \lambda_0(T)$
- At high pressures: $\lambda = \lambda_0 + \Delta\lambda(\rho)$

The PFCT method accounts for this through corresponding states mapping to reference fluid behavior.

---

## Temperature and Pressure Dependence

### Gases
- Conductivity increases with temperature (~$T^{0.8}$)
- Weak pressure dependence at low-moderate pressures
- Significant increase at high pressures (dense gas)

### Liquids
- Conductivity typically decreases with temperature
- Slight increase with pressure
- Water is an exception (increases with T up to ~130°C)

---

## References

1. Pedersen, K.S., et al. (1989). Thermal Conductivity of Crude Oils. Chem. Eng. Sci.
2. Chung, T.H., et al. (1988). Generalized Multiparameter Correlation. I&EC Res.
3. Huber, M.L., et al. (2016). New International Formulation for the Thermal Conductivity of CO₂. J. Phys. Chem. Ref. Data.
4. Scalabrin, G., et al. (2006). A Reference Multiparameter Thermal Conductivity Equation for Carbon Dioxide. J. Phys. Chem. Ref. Data.
5. Poling, B.E., et al. (2001). The Properties of Gases and Liquids, 5th Ed.
