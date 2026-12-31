---
title: "ISO 6976 - Calorific Values, Density, Relative Density and Wobbe Indices from Composition"
description: "Comprehensive guide to ISO 6976 in NeqSim: calculating calorific values (GCV/LCV), density, relative density, Wobbe indices and compressibility factor from natural gas composition. Covers both the 1995 and 2016 editions, mathematical derivations, and usage from fluids, streams, and Python."
---

ISO 6976 provides standardised methods for calculating calorific values, density,
relative density and Wobbe indices of natural gas mixtures from their molar
composition, without direct calorimetric measurement. It is the primary standard
used worldwide for fiscal metering and gas-quality specification of pipeline-quality
natural gas.

## Table of Contents

- [Overview](#overview)
- [Editions Supported](#editions-supported)
- [Mathematical Background](#mathematical-background)
  - [Step 1 - Ideal Molar Calorific Values](#step-1---ideal-molar-calorific-values)
  - [Step 2 - Mixture Compressibility Factor](#step-2---mixture-compressibility-factor)
  - [Step 3 - Converting to Volumetric Basis](#step-3---converting-to-volumetric-basis)
  - [Step 4 - Mass-Based Calorific Value](#step-4---mass-based-calorific-value)
  - [Step 5 - Relative Density](#step-5---relative-density)
  - [Step 6 - Wobbe Index](#step-6---wobbe-index)
  - [Step 7 - Gas Density](#step-7---gas-density)
- [Reference Conditions](#reference-conditions)
- [NeqSim Implementation](#neqsim-implementation)
  - [Classes](#classes)
  - [Constructors](#constructors)
  - [Key Methods](#key-methods)
  - [Return Parameters](#return-parameters)
- [Usage from a Fluid (Java)](#usage-from-a-fluid-java)
- [Usage from a Stream (Java)](#usage-from-a-stream-java)
- [Usage from Python (neqsim-python)](#usage-from-python-neqsim-python)
- [Choosing the Standard Version](#choosing-the-standard-version)
- [Component Data](#component-data)
- [Handling Unknown Components](#handling-unknown-components)
- [Worked Numerical Example](#worked-numerical-example)
- [Validation Data](#validation-data)
- [References](#references)

---

## Overview

**Full title:** ISO 6976 - Natural gas - Calculation of calorific values, density,
relative density and Wobbe indices from composition

**Purpose:** Compute gas-quality properties from a molar composition analysis
(gas chromatography) rather than from direct measurement. The standard tabulates
thermochemical data for each pure component at several reference temperatures and
provides a mixing rule based on a truncated virial equation of state for the
summation factor (square-root of the second virial coefficient).

**Calculated properties:**

| Property | Symbol | Typical unit |
|----------|--------|-------------|
| Superior (Gross) Calorific Value | $H_s$ (GCV) | kJ/m$^3$, kJ/kg, kJ/mol |
| Inferior (Net) Calorific Value | $H_i$ (LCV / NCV) | kJ/m$^3$, kJ/kg, kJ/mol |
| Superior Wobbe Index | $W_s$ | kJ/m$^3$ |
| Inferior Wobbe Index | $W_i$ | kJ/m$^3$ |
| Relative Density | $d$ | dimensionless |
| Compressibility Factor | $Z_{\text{mix}}$ | dimensionless |
| Molar Mass | $M_{\text{mix}}$ | g/mol |
| Gas Density (ideal and real) | $\rho$ | kg/m$^3$ |

---

## Editions Supported

NeqSim ships two implementations corresponding to the two most widely used
editions of the standard:

| Edition | NeqSim Class | Database Table | Gas Constant $R$ |
|---------|-------------|----------------|------------------|
| ISO 6976:1995 | `Standard_ISO6976` | `ISO6976constants` | 8.314510 J/(mol K) |
| ISO 6976:2016 | `Standard_ISO6976_2016` | `iso6976constants2016` | 8.3144621 J/(mol K) |

Key differences in the 2016 edition:

- Updated thermochemical data for most components
- Revised compressibility (summation) factors
- Explicit 60 &deg;F (15.55 &deg;C) reference temperature data column
- Updated air compressibility values
- Slightly different gas constant value

---

## Mathematical Background

The calculations follow a well-defined sequence. Each step is described below
with the equations as implemented in NeqSim.

### Step 1 - Ideal Molar Calorific Values

The ideal molar superior (gross) calorific value of the mixture at reference
temperature $t_1$ (the combustion reference temperature) is:

$$
H_s^{\text{id,molar}}(t_1) = \sum_{i=1}^{N} x_i \, H_{s,i}^{\circ}(t_1)
$$

and the inferior (net) calorific value:

$$
H_i^{\text{id,molar}}(t_1) = \sum_{i=1}^{N} x_i \, H_{i,i}^{\circ}(t_1)
$$

where:

- $x_i$ is the mole fraction of component $i$
- $H_{s,i}^{\circ}(t_1)$ is the standard molar superior calorific value of pure component $i$ at temperature $t_1$, tabulated in the standard
- $H_{i,i}^{\circ}(t_1)$ is the corresponding inferior value
- $N$ is the number of components

The difference between superior and inferior calorific values is the latent heat
of condensation of the water produced during combustion. For components that
produce no water upon combustion (e.g. N$_2$, CO$_2$), both values are zero.

The tabulated reference temperatures available in NeqSim are $t_1 \in \{0, 15, 20, 25, 15.55\}$ &deg;C.

For both editions, `calculate()`, `getValue(...)` and `checkReferenceCondition()`
throw `IllegalArgumentException` for unsupported or non-finite references. Both
references are validated before either is changed or calculation accumulators are
reset. A failed request therefore cannot publish a value at substituted defaults;
set supported references explicitly and calculate again to recover.

Only floating-point roundoff within 1e-9 &deg;C of an existing table key is
canonicalized. This is not interpolation. The legacy `15.55` key is an approximate
60 &deg;F convention; the exact converted value 15.555555... &deg;C is outside that
roundoff tolerance and is rejected. The existing 25 &deg;C volume-reference
acceptance remains for compatibility, but a 25 &deg;C volume-correction table is
not implemented. Use 0, 15, 15.55 or 20 &deg;C for volume-dependent corrections.

### Step 2 - Mixture Compressibility Factor

The compressibility factor of the gas mixture at the volume reference
temperature $t_2$ and at standard pressure $p_0 = 101.325$ kPa is calculated
using a simplified virial mixing rule:

$$
Z_{\text{mix}}(t_2) = 1 - \left( \sum_{i=1}^{N} x_i \sqrt{b_i(t_2)} \right)^2
$$

where $\sqrt{b_i(t_2)}$ is the **summation factor** (square root of the
normalised second virial coefficient) for pure component $i$ at temperature
$t_2$, tabulated in the standard.

The 1995 implementation has three volume-temperature tables: 0, 15 and
20 &deg;C; its 15.55 &deg;C route reuses the 15 &deg;C correction.
The 2016 implementation has four volume-temperature tables: 0, 15, 15.55 and
20 &deg;C. Neither implements a 25 &deg;C volume-correction table; supported
combustion-temperature keys are a separate matter. The simplification arises from expressing the second
virial cross-coefficient $B_{ij}$ as a geometric mean:

$$
B_{ij} \approx \sqrt{B_{ii} \, B_{jj}}
$$

which allows the double sum $\sum_i \sum_j x_i x_j B_{ij}$ to be rewritten as
the square of a single sum.

### Step 3 - Converting to Volumetric Basis

To convert from molar to volumetric basis (kJ/m$^3$), the standard uses the
ideal gas law corrected for real-gas behaviour:

$$
H_s^{\text{vol}}(t_1, t_2) = H_s^{\text{id,molar}}(t_1) \cdot \frac{p_0}{R \, T_2 \, Z_{\text{mix}}(t_2)}
$$

where:

- $p_0 = 101\,325$ Pa (standard pressure)
- $R$ = gas constant (8.314510 J/(mol K) for 1995 edition; 8.3144621 for 2016)
- $T_2 = t_2 + 273.15$ (volume reference temperature in Kelvin)
- $Z_{\text{mix}}(t_2)$ = mixture compressibility at volume reference conditions

The factor $\frac{p_0}{R \, T_2 \, Z_{\text{mix}}}$ gives the number of moles
per cubic metre of real gas at the reference conditions.

For **ideal gas** reference state ($Z = 1$):

$$
H_s^{\text{vol,ideal}}(t_1, t_2) = H_s^{\text{id,molar}}(t_1) \cdot \frac{p_0}{R \, T_2}
$$

### Step 4 - Mass-Based Calorific Value

To convert to a mass basis (kJ/kg):

$$
H_s^{\text{mass}}(t_1) = \frac{H_s^{\text{id,molar}}(t_1)}{M_{\text{mix}} / 1000}
$$

where the mixture molar mass is:

$$
M_{\text{mix}} = \sum_{i=1}^{N} x_i \, M_i \quad [\text{g/mol}]
$$

Division by 1000 converts g/mol to kg/mol.

### Step 5 - Relative Density

The relative density (specific gravity) relates the gas density to air density
at the same conditions.

**Ideal gas relative density:**

$$
d^{\text{ideal}} = \frac{M_{\text{mix}}}{M_{\text{air}}}
$$

where the NeqSim implementation uses $M_{\text{air}} = 28.96546$ g/mol
from `ThermodynamicConstantsInterface.molarMassAir`.

**Real gas relative density** at volume reference temperature $t_2$:

$$
d^{\text{real}}(t_2) = \frac{M_{\text{mix}}}{M_{\text{air}}} \cdot \frac{Z_{\text{air}}(t_2)}{Z_{\text{mix}}(t_2)}
$$

The air compressibility factors used are:

| $t_2$ | $Z_{\text{air}}$ (1995) | $Z_{\text{air}}$ (2016) |
|-------|------------------------|------------------------|
| 0 &deg;C | 0.99941 | 0.999419 |
| 15 &deg;C | 0.99958 | 0.999595 |
| 20 &deg;C | 0.99963 | 0.999645 |
| 60 &deg;F (15.55 &deg;C) | 0.99958* | 0.999601 |

\* The 1995 edition uses the 15 &deg;C value as approximation for 60 &deg;F.

The 2016 values above are specified in **ISO 6976:2016, clause 10.5**, with
the dry-air constants discussed in Annex A.3, Table A.4. The
[ISO standard preview](https://www.theiteh.com/catalog/standards/iso/9821b7d9-88f2-4c8c-a3d2-20f7baa61351/iso-6976-2016)
explicitly gives **0.999601 at 15.55 &deg;C and 101.325 kPa**. This is also
corroborated by the ISO 6976-2016 calculation settings in
[Agilent's PROstation for 990 Micro GC user manual](https://www.agilent.com/cs/library/usermanuals/public/PROstation_for_990_Micro_GC_User_Manual.pdf).

**Correction of issue [#4458](https://github.com/equinor/neqsim/issues/4458):**
`Standard_ISO6976_2016` previously assigned `Zair60F = 999601`; the correct
value is `0.999601`. At the **15.55 &deg;C volume reference**, this reduces
real relative density by 10^6 and increases both superior and inferior Wobbe
indices by 1000. Calorific values and mixture compression factors are unchanged.
Using 15.55 &deg;C only as the combustion reference, ideal-state calculations,
neighboring volume references and the 1995 edition are unaffected.

For the normalized four-component amounts from the worked example, at real
15.55/15.55 &deg;C (volume/combustion) and 101.325 kPa, the corrected 2016
calculation gives relative density **0.586922167**, superior Wobbe index
**48898.787628 kJ/m³**, and inferior Wobbe index **44061.641560 kJ/m³**.
`ISO6976AirFactorTest` checks both Wobbe indices and relative density against
independent arithmetic using explicit component-table constants across all four
implemented volume tables, all five combustion keys, both reference states and
both editions. These regressions qualify this correction; they do not certify
every ISO 6976 calculation route. The accepted temperature keys remain unchanged,
including rejection of the exact 60 &deg;F conversion in place of the legacy
15.55 &deg;C key.

The numerical worked example below uses the 1995 implementation at 15/15.

### Step 6 - Wobbe Index

The Wobbe index measures the interchangeability of fuel gases. A burner with a
fixed orifice delivers approximately the same thermal output for gases with the
same Wobbe index.

**Superior Wobbe index:**

$$
W_s = \frac{H_s}{\sqrt{d}}
$$

**Inferior Wobbe index:**

$$
W_i = \frac{H_i}{\sqrt{d}}
$$

where $H_s$ and $H_i$ are on a volumetric basis and $d$ is the relative density
(both at the same reference conditions).

### Step 7 - Gas Density

**Ideal gas density:**

$$
\rho^{\text{ideal}} = \frac{p_0}{R \, T_2} \cdot \frac{M_{\text{mix}}}{1000}
$$

**Real gas density:**

$$
\rho^{\text{real}} = \frac{p_0}{R \, T_2 \, Z_{\text{mix}}(t_2)} \cdot \frac{M_{\text{mix}}}{1000}
$$

---

## Reference Conditions

For MCP `calculateStandard`, select `ISO6976` (1995) or `ISO6976_2016`.
Set `volumeReferenceTemperature_C`, `energyReferenceTemperature_C` and
`calculationType` at the top level of `standardJson` or inside `standardConfig`.
Defaults are 15 C, 15 C and `volume`, respectively. Conflicting duplicate
values and unknown nested options produce errors.

Read `edition`, `energyUnit` and both applied temperatures from `data`.
The default `superiorCalorificValue_kJ_Sm3` key is unchanged. For other bases,
replace the old `Sm3` suffix on calorific values and Wobbe indices with `Nm3`
at 0 C, `m3` at other nonstandard volume temperatures, `kg` for `mass` or
`mol` for `molar`. The unsuffixed Wobbe fields use `energyUnit`.

ISO 6976 uses **two independent reference temperatures**:

1. **Combustion reference temperature** ($t_1$) - the temperature at which the
   enthalpy of combustion is defined
2. **Volume (metering) reference temperature** ($t_2$) - the temperature used to
   define the reference volume of gas

These can be set independently. Common regional conventions:

| Region / Market | $t_1$ (Combustion) | $t_2$ (Volume) | Typical notation |
|----------------|-------------------|----------------|------------------|
| ISO metric | 25 &deg;C | 15 &deg;C | 25/15 |
| European (continental) | 25 &deg;C | 0 &deg;C | 25/0 |
| UK / North Sea | 15 &deg;C | 15 &deg;C | 15/15 |
| USA / Imperial | 15.55 &deg;C (60 &deg;F) | 15.55 &deg;C (60 &deg;F) | 60F/60F |
| Norwegian fiscal | 25 &deg;C | 15 &deg;C | 25/15 |

### Reference State

- **`"real"`** - Real gas: applies the compressibility factor $Z_{\text{mix}}$ (this is the standard approach for fiscal metering)
- **`"ideal"`** - Ideal gas: assumes $Z = 1$ (useful for comparison or when working with molar quantities)

### Reference Type (Calculation Basis)

| Type | Constructor string | Output units | Conversion |
|------|--------------------|--------------|------------|
| Volumetric | `"volume"` | kJ/m$^3$ | Multiply molar value by $p_0 / (R \cdot T_2 \cdot Z)$ |
| Mass | `"mass"` | kJ/kg | Divide molar value by $M_{\text{mix}}$ (in kg/mol) |
| Molar | `"molar"` | kJ/mol | Direct summation (no conversion) |

---

## NeqSim Implementation

### Classes

| Class | Package | Description |
|-------|---------|-------------|
| `Standard_ISO6976` | `neqsim.standards.gasquality` | ISO 6976:1995 edition |
| `Standard_ISO6976_2016` | `neqsim.standards.gasquality` | ISO 6976:2016 edition (extends `Standard_ISO6976`) |

### Constructors

```java
// Basic - uses default reference conditions (volRefT=0, energyRefT=25, type="volume")
Standard_ISO6976 standard = new Standard_ISO6976(thermoSystem);

// Full - specify all reference conditions
Standard_ISO6976 standard = new Standard_ISO6976(
    thermoSystem,                    // SystemInterface (the gas composition)
    volumeRefT,                      // Volume reference temperature [deg C]
    energyRefT,                      // Combustion reference temperature [deg C]
    calculationType                  // "volume", "mass", or "molar"
);

// 2016 edition - same constructor signature
Standard_ISO6976_2016 standard2016 = new Standard_ISO6976_2016(thermoSystem);
Standard_ISO6976_2016 standard2016 = new Standard_ISO6976_2016(
    thermoSystem, volumeRefT, energyRefT, calculationType
);
```

### Key Methods

| Method | Description |
|--------|-------------|
| `calculate()` | Perform all ISO 6976 calculations |
| `getValue(String param)` | Get a calculated value by name |
| `getValue(String param, String unit)` | Get value with unit conversion (e.g. `"kWh"`) |
| `setReferenceState(String state)` | Set `"real"` or `"ideal"` gas reference |
| `setReferenceType(String type)` | Set `"volume"`, `"mass"`, or `"molar"` |
| `setVolRefT(double T)` | Set volume reference temperature [deg C] |
| `setEnergyRefT(double T)` | Set combustion reference temperature [deg C] |
| `getVolRefT()` | Get volume reference temperature [deg C] |
| `getEnergyRefT()` | Get combustion reference temperature [deg C] |
| `getAverageCarbonNumber()` | Average carbon number of the mixture |
| `getComponentsNotDefinedByStandard()` | Components outside the standard, estimated or inert |
| `getComponentsWithoutHeatingValue()` | Components that may burn but count with zero heating value |
| `createTable(String name)` | Create a formatted results table |

### Return Parameters

| Parameter String | Alias | Description |
|-----------------|-------|-------------|
| `"SuperiorCalorificValue"` | `"GCV"` | Gross calorific value |
| `"InferiorCalorificValue"` | `"LCV"` | Net calorific value |
| `"SuperiorWobbeIndex"` | `"WI"` | Superior Wobbe index |
| `"InferiorWobbeIndex"` | - | Inferior Wobbe index |
| `"RelativeDensity"` | - | Relative density (air = 1) |
| `"CompressionFactor"` | - | Compressibility factor $Z_{\text{mix}}$ |
| `"MolarMass"` | - | Average molar mass [g/mol] |
| `"DensityIdeal"` | - | Ideal gas density [kg/m$^3$] |
| `"DensityReal"` | - | Real gas density [kg/m$^3$] |

**Unit options:** Pass `"kWh"` as the second argument to `getValue()` to convert
from kJ to kWh (divides by 3600).

---

## Usage from a Fluid (Java)

The most flexible way is to create a `Standard_ISO6976` (or `Standard_ISO6976_2016`)
object directly from a thermodynamic system:

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.standards.gasquality.Standard_ISO6976_2016;

// 1. Define the gas composition
SystemInterface gas = new SystemSrkEos(273.15 + 15.0, 1.01325);
gas.addComponent("methane",   0.9248);
gas.addComponent("ethane",    0.0350);
gas.addComponent("propane",   0.0098);
gas.addComponent("n-butane",  0.0022);
gas.addComponent("i-butane",  0.0034);
gas.addComponent("n-pentane", 0.0006);
gas.addComponent("nitrogen",  0.0175);
gas.addComponent("CO2",       0.0068);
gas.setMixingRule("classic");
gas.init(0);

// 2. Create ISO 6976 standard object (1995 edition)
//    Volume ref = 15 deg C, Combustion ref = 15 deg C, volumetric basis
Standard_ISO6976 iso = new Standard_ISO6976(gas, 15, 15, "volume");
iso.setReferenceState("real");   // use real-gas compressibility

// 3. Calculate
iso.calculate();

// 4. Read results
double gcv       = iso.getValue("GCV");                       // kJ/m3
double lcv       = iso.getValue("LCV");                       // kJ/m3
double wobbeS    = iso.getValue("SuperiorWobbeIndex");         // kJ/m3
double wobbeI    = iso.getValue("InferiorWobbeIndex");         // kJ/m3
double relDens   = iso.getValue("RelativeDensity");            // [-]
double Z         = iso.getValue("CompressionFactor");          // [-]
double molarMass = iso.getValue("MolarMass");                  // g/mol
double density   = iso.getValue("DensityReal");                // kg/m3

System.out.printf("GCV            = %.2f kJ/m3%n", gcv);
System.out.printf("LCV            = %.2f kJ/m3%n", lcv);
System.out.printf("Wobbe (sup)    = %.2f kJ/m3%n", wobbeS);
System.out.printf("Rel. Density   = %.6f%n", relDens);
System.out.printf("Z              = %.6f%n", Z);
System.out.printf("Molar Mass     = %.4f g/mol%n", molarMass);
System.out.printf("Density (real) = %.4f kg/m3%n", density);
```

### Using the 2016 Edition from a Fluid

```java
Standard_ISO6976_2016 iso2016 = new Standard_ISO6976_2016(gas, 15, 15, "volume");
iso2016.setReferenceState("real");
iso2016.calculate();
double gcv2016 = iso2016.getValue("GCV");  // slightly different from 1995 edition
```

### Comparing Editions

```java
Standard_ISO6976 iso1995 = new Standard_ISO6976(gas, 15, 15, "volume");
iso1995.setReferenceState("real");
iso1995.calculate();

Standard_ISO6976_2016 iso2016 = new Standard_ISO6976_2016(gas, 15, 15, "volume");
iso2016.setReferenceState("real");
iso2016.calculate();

System.out.printf("GCV (1995) = %.4f kJ/m3%n", iso1995.getValue("GCV"));
System.out.printf("GCV (2016) = %.4f kJ/m3%n", iso2016.getValue("GCV"));
System.out.printf("Difference = %.4f kJ/m3%n",
    iso1995.getValue("GCV") - iso2016.getValue("GCV"));
```

### Different Reference Conditions

```java
// European: combustion at 25 deg C, volume at 0 deg C (Nm3)
Standard_ISO6976 euStd = new Standard_ISO6976(gas, 0, 25, "volume");
euStd.setReferenceState("real");
euStd.calculate();
System.out.printf("GCV (25/0) = %.2f kJ/Nm3%n", euStd.getValue("GCV"));

// Legacy 15.55 deg C reference, still per cubic metre
Standard_ISO6976 usStd = new Standard_ISO6976(gas, 15.55, 15.55, "volume");
usStd.setReferenceState("real");
usStd.calculate();
System.out.printf("GCV (15.55/15.55) = %.2f kJ/m3%n", usStd.getValue("GCV"));

// Mass-based
Standard_ISO6976 massStd = new Standard_ISO6976(gas, 15, 25, "mass");
massStd.setReferenceState("real");
massStd.calculate();
System.out.printf("GCV (mass) = %.2f kJ/kg%n", massStd.getValue("GCV"));

// Molar-based
Standard_ISO6976 molStd = new Standard_ISO6976(gas, 15, 25, "molar");
molStd.setReferenceState("real");
molStd.calculate();
System.out.printf("GCV (molar) = %.4f kJ/mol%n", molStd.getValue("GCV"));

// Wobbe index in kWh/m3
double wobbeKWh = iso.getValue("SuperiorWobbeIndex", "kWh");
System.out.printf("Wobbe (kWh) = %.4f kWh/m3%n", wobbeKWh);
```

### Using setStandard() on Fluid

You can also access ISO 6976 via the `setStandard()` / `getStandard()` methods
on `SystemInterface`:

```java
gas.setStandard("ISO1992");  // creates a Standard_ISO6976 internally
gas.getStandard().calculate();
double gcv = gas.getStandard().getValue("GCV");
```

Note: this uses default reference conditions (volume ref = 0 &deg;C, combustion ref = 25 &deg;C).

---

## Usage from a Stream (Java)

The `Stream` class provides convenience methods that internally create a
`Standard_ISO6976` object from the stream's fluid:

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.process.equipment.stream.Stream;

// Define gas composition
SystemInterface gas = new SystemSrkEos(273.15 + 15.0, 1.01325);
gas.addComponent("methane",   0.9247);
gas.addComponent("ethane",    0.0350);
gas.addComponent("propane",   0.0098);
gas.addComponent("n-butane",  0.0022);
gas.addComponent("i-butane",  0.0034);
gas.addComponent("n-pentane", 0.0006);
gas.addComponent("nitrogen",  0.0175);
gas.addComponent("CO2",       0.0068);
gas.setMixingRule("classic");

// Create and run stream
Stream gasStream = new Stream("export gas", gas);
gasStream.setFlowRate(100000.0, "kg/hr");
gasStream.run();

// --- Convenience methods on Stream ---
// GCV() and LCV() use defaults: volRef=0, combRef=15.55, volume basis
double gcvDefault = gasStream.GCV();    // returns J/m3 (note: multiplied by 1e3 internally)
double lcvDefault = gasStream.LCV();    // returns J/m3

// getGCV with explicit reference conditions (returns J/m3)
double gcv_15_15 = gasStream.getGCV("volume", 15, 15);   // J/m3
double gcv_MJ    = gcv_15_15 / 1.0e6;                    // Convert to MJ/m3

// getWI: Superior Wobbe Index (returns J/m3)
double wi_15_15 = gasStream.getWI("volume", 15, 15);     // J/m3
double wi_MJ    = wi_15_15 / 1.0e6;                      // MJ/m3

System.out.printf("GCV (15/15)  = %.3f MJ/m3%n", gcv_MJ);
System.out.printf("Wobbe (15/15) = %.3f MJ/m3%n", wi_MJ);

// --- Full access to ISO6976 object from Stream ---
Standard_ISO6976 isoFromStream = gasStream.getISO6976("volume", 15, 25);
isoFromStream.calculate();
double relDens = isoFromStream.getValue("RelativeDensity");
double Z       = isoFromStream.getValue("CompressionFactor");
```

### Stream Convenience Method Summary

| Method | Reference Conditions | Returns |
|--------|---------------------|---------|
| `GCV()` | volRef=0, combRef=15.55, volume, real | Superior calorific value [J/m$^3$] |
| `LCV()` | volRef=0, combRef=15.55, volume, real | Inferior calorific value [J/m$^3$] |
| `getGCV(unit, volRefT, combRefT)` | User-specified | Superior calorific value in the requested unit |
| `getWI(unit, volRefT, combRefT)` | User-specified | Superior Wobbe index in the requested unit |
| `getISO6976(type, volRefT, combRefT)` | User-specified | Full `Standard_ISO6976` object |

**Stream units and migration.** The two temperatures are the metering and combustion
references in °C, in that order. Passing a pressure such as 1.01325 as the third
argument raises an unsupported-temperature error. Use 15 and 15 for a 15/15 °C contract.

For `getGCV` and `getWI`, the legacy names `volume`, `mass` and `molar` return J/m³,
J/kg and J/mol. Explicit units combine `J`, `kJ`, `MJ` or `kWh` with `/m3`, `/Sm3`,
`/Nm3`, `/kg` or `/mol`. The cubic metre also accepts the superscript ³.
`Sm3` requires a 15 °C volume reference and `Nm3` requires 0 °C. Use `m3` for
other supported metering temperatures. Unsupported units and mismatched references
raise an error. Compare Wobbe indices on the same volume and combustion bases.

Older builds could treat an explicit unit as a volume request and return J/m³.
When requesting `MJ/Sm3` on a corrected build, remove any manual division by a million.
The `volume` examples above remain compatible with both versions.

For both ISO editions, `getUnit` describes the default `getValue` result. It reports
kJ per selected basis for energy properties and `-` for relative density and
compression factor. A separate `getValue` call requesting kWh does not change the default.

---

## Usage from Python (neqsim-python)

### Basic Example

```python
from neqsim import jneqsim

# Access Java classes via jneqsim gateway
SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
Standard_ISO6976 = jneqsim.standards.gasquality.Standard_ISO6976
Standard_ISO6976_2016 = jneqsim.standards.gasquality.Standard_ISO6976_2016

# Define gas composition
gas = SystemSrkEos(273.15 + 15.0, 1.01325)
gas.addComponent("methane",   0.9248)
gas.addComponent("ethane",    0.0350)
gas.addComponent("propane",   0.0098)
gas.addComponent("n-butane",  0.0022)
gas.addComponent("i-butane",  0.0034)
gas.addComponent("n-pentane", 0.0006)
gas.addComponent("nitrogen",  0.0175)
gas.addComponent("CO2",       0.0068)
gas.setMixingRule("classic")
gas.init(0)

# === Using 1995 edition ===
iso = Standard_ISO6976(gas, 15.0, 15.0, "volume")
iso.setReferenceState("real")
iso.calculate()

gcv = iso.getValue("GCV")
lcv = iso.getValue("LCV")
wobbe = iso.getValue("SuperiorWobbeIndex")
rel_dens = iso.getValue("RelativeDensity")
Z = iso.getValue("CompressionFactor")

print(f"=== ISO 6976:1995 (15/15, real gas, volume) ===")
print(f"GCV              = {gcv:.2f} kJ/m3  ({gcv/1000:.3f} MJ/m3)")
print(f"LCV              = {lcv:.2f} kJ/m3  ({lcv/1000:.3f} MJ/m3)")
print(f"Wobbe Index (sup) = {wobbe:.2f} kJ/m3  ({wobbe/1000:.3f} MJ/m3)")
print(f"Relative Density = {rel_dens:.6f}")
print(f"Compressibility  = {Z:.6f}")
```

### Using 2016 Edition in Python

```python
iso2016 = Standard_ISO6976_2016(gas, 15.0, 15.0, "volume")
iso2016.setReferenceState("real")
iso2016.calculate()

gcv_2016 = iso2016.getValue("GCV")
print(f"\n=== ISO 6976:2016 ===")
print(f"GCV = {gcv_2016:.2f} kJ/m3")
print(f"Edition difference = {gcv - gcv_2016:.2f} kJ/m3")
```

### Using Stream Convenience Methods in Python

```python
Stream = jneqsim.process.equipment.stream.Stream

stream = Stream("export gas", gas)
stream.setFlowRate(100000.0, "kg/hr")
stream.run()

# Convenience methods (return J/m3)
gcv_stream = stream.getGCV("volume", 15.0, 15.0) / 1e3   # kJ/m3
wi_stream  = stream.getWI("volume", 15.0, 15.0) / 1e3    # kJ/m3

print(f"\n=== Stream methods ===")
print(f"GCV   = {gcv_stream:.2f} kJ/m3  ({gcv_stream/1000:.3f} MJ/m3)")
print(f"Wobbe = {wi_stream:.2f} kJ/m3  ({wi_stream/1000:.3f} MJ/m3)")
```

### Comparing Reference Conditions in Python

```python
conditions = [
    ("European 25/0",  0.0,   25.0),
    ("ISO 25/15",      15.0,  25.0),
    ("UK 15/15",       15.0,  15.0),
    ("US 60F/60F",     15.55, 15.55),
]

print(f"\n{'Condition':<20} {'GCV [kJ/m3]':>14} {'Wobbe [kJ/m3]':>14} {'Rel.Dens':>10}")
print("-" * 60)
for name, vol_t, comb_t in conditions:
    std = Standard_ISO6976(gas, vol_t, comb_t, "volume")
    std.setReferenceState("real")
    std.calculate()
    gcv_val   = std.getValue("GCV")
    wobbe_val = std.getValue("SuperiorWobbeIndex")
    rd_val    = std.getValue("RelativeDensity")
    print(f"{name:<20} {gcv_val:>14.2f} {wobbe_val:>14.2f} {rd_val:>10.6f}")
```

---

## Choosing the Standard Version

| Consideration | Use 1995 (`Standard_ISO6976`) | Use 2016 (`Standard_ISO6976_2016`) |
|---------------|------|------|
| Contractual requirement | For legacy contracts referencing ISO 6976:1995 | For contracts referencing ISO 6976:2016 |
| New projects | | Preferred for new work |
| Regulatory | Check local requirements | OIML and many regulators now reference 2016 |
| Numerical differences | Baseline | Typically within 0.01% of 1995 for simple compositions |

The differences are small (typically a few kJ/m$^3$ for GCV) but can be
commercially significant for high-volume gas sales.

---

## Component Data

### Supported Components (ISO 6976 Tables)

The standard provides thermochemical data for the following components:

**Alkanes:** methane, ethane, propane, n-butane, i-butane, n-pentane, i-pentane,
neopentane (2,2-dimethylpropane), n-hexane, 2-methylpentane, 3-methylpentane,
2,2-dimethylbutane, 2,3-dimethylbutane, n-heptane, n-octane, n-nonane, n-decane

**Alkenes:** ethylene, propylene (`propene`), 1-butene, cis-2-butene (`cis-butene`),
trans-2-butene (`trans-butene`), 2-methylpropene (`iso-butene`), 1-pentene

**Dienes:** propadiene (`allene`), 1,2-butadiene, 1,3-butadiene

**Alkynes:** acetylene

**Cycloalkanes:** cyclopentane, methylcyclopentane, ethylcyclopentane,
cyclohexane, methylcyclohexane, ethylcyclohexane

**Aromatics:** benzene, toluene, ethylbenzene, o-xylene

**Inerts:** nitrogen, oxygen, CO$_2$, argon, helium, neon, sulfur dioxide

**Others:** hydrogen, carbon monoxide, water, hydrogen sulfide, ammonia,
methanol, methanethiol, hydrogen cyanide (`HCN`), carbonyl sulfide (`COS`),
carbon disulfide (`CS2`)

The names in the two tables are the NeqSim component names, so `CO`, `COS`, `SO2`,
`ethylene` and `ammonia` use the values of the standard. In NeqSim 3.32.0 and older
they were not found.

### Data Stored Per Component

For each component the database stores:

- Molar mass $M_i$ [g/mol]
- Compressibility factors $Z_i$ at 0, 15, 20 &deg;C
- Summation factors $\sqrt{b_i}$ at 0, 15, 20 &deg;C
- Superior molar calorific values $H_{s,i}^{\circ}$ at 0, 15, 20, 25, 15.55 &deg;C [kJ/mol]
- Inferior molar calorific values $H_{i,i}^{\circ}$ at 0, 15, 20, 25, 15.55 &deg;C [kJ/mol]
- Carbon number

---

## Handling Unknown Components

A component that is not in the ISO 6976 table is handled on its own. It never changes
the values of the other components, and its place in the component list has no effect.
It always counts with its own molar mass.

| Component | Heating value | Typical error |
|-----------|---------------|---------------|
| Fuel with a known formula, such as nC11, MEG or TEG | Estimated from the oxygen its atoms need | Below 1 % for saturated hydrocarbons, up to 3 % for aromatics, alcohols and glycols |
| Fuel with a sourced formation enthalpy, such as acetic acid | Calculated from the formation enthalpy | As good as the enthalpy |
| TBP or plus fraction | As an alkane with the molar mass of the fraction | Too high for aromatic fractions |
| Component that can not burn, such as mercury or N2O | Zero | None |
| Component that may burn, but has no usable formula or contains other elements, such as R134a | Zero, with a warning | Result is too low |

The estimate uses that fuels made of carbon, hydrogen and oxygen release almost the
same heat per mole of O2. With $n_C$, $n_H$, $n_O$ and $n_S$ atoms in the molecule:

$$H_i = h_{O_2} \left(n_C + \frac{n_H}{4} - \frac{n_O}{2}\right) + 62\,n_O + 296.8\,n_S \quad \text{[kJ/mol]}$$

$h_{O_2}$ is the inferior heating value per mole of O2 for the listed n-alkane with the
closest molar mass, about 409 kJ/mol. The term with 62 kJ/mol comes from methanol in the
table. The superior value adds the condensation heat of $n_H/2$ moles of water. The
summation factor is that of the same n-alkane. The estimate is less good for small
unsaturated molecules (19 % too low for acetylene), but the common ones are in the table.

Check for components outside the standard:

```java
ArrayList<String> estimated = standard.getComponentsNotDefinedByStandard();
List<String> missing = standard.getComponentsWithoutHeatingValue();
if (!missing.isEmpty()) {
    System.out.println("No heating value, counted as zero: " + missing);
}
```

---

## Worked Numerical Example

Use the **1995 implementation**, real-gas volume basis, **15/15 &deg;C**
(combustion/volume) and **1.01325 bara**. The four inputs below are relative
molar amounts, **not already normalized mole fractions**. Their sum is
0.983163; no missing component is inferred or silently filled with methane.

$$n_{\mathrm{tot}} = 0.931819 + 0.025618 + 0.010335 + 0.015391 = 0.983163$$

$$x_i = n_i / n_{\mathrm{tot}}, \qquad \sum_i x_i = 1$$

The component constants are from the repository's
[ISO6976constants.csv](../../neqsim-process/src/main/resources/data/ISO6976constants.csv)
columns MolarMass, Hsupmolar15 and srtb15. Fractions are displayed rounded;
use the original amounts divided by their total for calculation.

| Component | Relative amount $n_i$ | Normalized $x_i$ | $M_i$ [g/mol] | $H_{s,i}^{\circ}(15)$ [kJ/mol] | $\sqrt{b_i}(15)$ |
| --- | --- | --- | --- | --- | --- |
| methane | 0.931819 | 0.947776717 | 16.043 | 891.56 | 0.0447 |
| ethane | 0.025618 | 0.026056717 | 30.070 | 1562.14 | 0.0922 |
| nitrogen | 0.010335 | 0.010511990 | 28.0135 | 0.0 | 0.0173 |
| CO2 | 0.015391 | 0.015654576 | 44.010 | 0.0 | 0.0748 |

Apply the earlier equations in order, without mixing fixtures or reference
temperatures. With $R = 8.314510$ J/(mol K), $T_2 = 288.15$ K,
$M_{\mathrm{air}} = 28.96546$ g/mol (the implementation's shared air-mass
constant) and $Z_{\mathrm{air}}(15) = 0.99958$:

$$M_{\mathrm{mix}} = \sum_i x_i M_i,\qquad H_s^{\mathrm{id}} = \sum_i x_i H_{s,i}^{\circ}(15)$$

$$B = \sum_i x_i \sqrt{b_i}(15),\qquad Z = 1-B^2,\qquad c = \frac{101325}{R T_2 Z}$$

$$H_s^{\mathrm{vol}} = H_s^{\mathrm{id}}c,\qquad d = \frac{M_{\mathrm{mix}}}{M_{\mathrm{air}}}\frac{Z_{\mathrm{air}}}{Z}$$

$$W_s = \frac{H_s^{\mathrm{vol}}}{\sqrt{d}},\qquad \rho = \frac{M_{\mathrm{mix}}}{1000}c$$

Here $B$ is the dimensionless mixture summation factor, $c$ is real molar density
in mol/m³, $d$ is relative density and $\rho$ is mass density in kg/m³.
The extra digits below support arithmetic reproduction, not measurement accuracy.

| Quantity | Value | Unit |
| --- | ---: | --- |
| Molar mass | 16.972143 | g/mol |
| Ideal molar GCV | 885.704049 | kJ/mol |
| Summation factor | 0.046120868 | dimensionless |
| Compression factor | 0.997872866 | dimensionless |
| Real molar density | 42.382456 | mol/m³ |
| Real volumetric GCV | 37538.312497 | kJ/m³ |
| Real relative density | 0.586946604 | dimensionless |
| Superior Wobbe index | 48997.672257 | kJ/m³ |
| Real gas density | 0.719321091 | kg/m³ |

Thus this fixture gives approximately **37.54 MJ/m³ GCV** and
**49.00 MJ/m³ superior Wobbe index**, both on the stated real 15/15 basis.
The executable regression
[Iso6976NumericalDocumentationTest](../../neqsim-process/src/test/java/neqsim/standards/gasquality/Iso6976NumericalDocumentationTest.java)
compares the Java calculator with this formula chain and checks that multiplying
every input amount by the same positive factor leaves the quality unchanged.
The Python documentation contract recalculates the published table from the CSV.

This is implementation/arithmetic consistency, **not independent laboratory validation**
or fiscal certification. The **eight-component** fixture in Validation Data below
is a different gas: its results must not be substituted into this four-component
calculation. Likewise, the standards landing-page quick start uses these four
amounts at **0/15.55 &deg;C** (volume/combustion), not this example's 15/15 basis.

---

## Validation Data

### Reference Air Properties

| Temperature | $Z_{\text{air}}$ (1995) | $Z_{\text{air}}$ (2016) |
|------------|------------------------|------------------------|
| 0 &deg;C | 0.99941 | 0.999419 |
| 15 &deg;C | 0.99958 | 0.999595 |
| 20 &deg;C | 0.99963 | 0.999645 |
| 60 &deg;F (15.55 &deg;C) | ~0.99958 | 0.999601 |

### Test Case Results (from NeqSim test suite)

**Gas composition:** CH$_4$ 92.47%, C$_2$H$_6$ 3.50%, C$_3$H$_8$ 0.98%,
n-C$_4$ 0.22%, i-C$_4$ 0.34%, n-C$_5$ 0.06%, N$_2$ 1.75%, CO$_2$ 0.68%

Reference conditions: 15 &deg;C / 15 &deg;C, real gas, volume basis.

| Property | 1995 Edition | 2016 Edition | Unit |
|----------|-------------|-------------|------|
| GCV | 38959.47 | 38956.95 | kJ/m$^3$ |
| LCV | 35144.88 | 35144.88 | kJ/m$^3$ |
| Superior Wobbe | 50107.50 | 50105.18 | kJ/m$^3$ |
| Inferior Wobbe | 45201.38 | 45201.56 | kJ/m$^3$ |
| Relative density | 0.60453 | 0.60451 | - |
| Compression factor | 0.99771 | 0.99773 | - |
| Molar mass | 17.4778 | 17.4773 | g/mol |

### Typical Ranges for Dry Natural Gas

| Property | Lean gas | Rich gas | Unit |
|----------|----------|----------|------|
| GCV (15/15) | 36,000 - 38,000 | 40,000 - 46,000 | kJ/m$^3$ |
| Wobbe Index | 47,000 - 50,000 | 50,000 - 55,000 | kJ/m$^3$ |
| Relative Density | 0.56 - 0.60 | 0.62 - 0.80 | - |

---

## References

1. ISO 6976:2016 - Natural gas - Calculation of calorific values, density,
   relative density and Wobbe indices from composition
2. ISO 6976:1995 - Natural gas - Calculation of calorific values, density and
   Wobbe index from composition
3. GPA 2172 - Calculation of Gross Heating Value, Relative Density and
   Compressibility Factor for Natural Gas Mixtures from Compositional Analysis
4. ASTM D3588 - Standard Practice for Calculating Heat Value, Compressibility
   Factor, and Relative Density of Gaseous Fuels
