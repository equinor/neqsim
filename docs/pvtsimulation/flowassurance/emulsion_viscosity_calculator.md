---
title: "Emulsion Viscosity Calculator"
description: "Oil-water emulsion viscosity prediction with Einstein, Taylor, Brinkman, Pal-Rhodes, Woelflin, and Richardson models plus phase inversion detection."
---

The `EmulsionViscosityCalculator` predicts the effective viscosity of oil-water emulsions using six established correlations and includes automatic phase inversion detection.

**Class:** `neqsim.pvtsimulation.flowassurance.EmulsionViscosityCalculator`

## Why Emulsion Viscosity Matters

In multiphase oil-water production:
- Emulsion viscosity can be 10-100x higher than either phase alone
- Phase inversion (W/O to O/W) causes abrupt viscosity changes
- Pipeline pressure drop, pump sizing, and separator design all depend on emulsion rheology
- Demulsifier dosage optimization requires viscosity prediction

---

## Available Models

| Model | Formula | Best For |
|-------|---------|----------|
| **Einstein** | $\mu_r = 1 + 2.5\phi$ | Dilute systems ($\phi < 0.05$) |
| **Taylor** | Includes dispersed phase viscosity ratio | Low-moderate concentration |
| **Brinkman** | $\mu_r = (1 - \phi)^{-2.5}$ | Moderate concentration |
| **Pal-Rhodes** | Accounts for packing fraction | General purpose (default) |
| **Woelflin** | Empirical with tightness factor | Field emulsions |
| **Richardson** | Exponential model | Heavy oils |

Where $\mu_r$ is relative viscosity and $\phi$ is dispersed phase volume fraction.

---

## Phase Inversion

The calculator finds the phase inversion point with the correlation of Arirachakaran et al. (1989), with the
oil viscosity in mPa.s:

$$WC_{inv} = 0.5 - 0.1108 \log_{10}(\mu_o)$$

| Oil viscosity, cP | 3 | 10 | 30 | 100 |
|---|---|---|---|---|
| Inversion water cut | 0.45 | 0.39 | 0.34 | 0.28 |

- Below inversion point: **W/O** (water-in-oil) emulsion - oil is continuous phase
- Above inversion point: **O/W** (oil-in-water) emulsion - water is continuous phase

The viscosity is highest just below the inversion point, so a too low inversion point hides the highest pressure
drop. Crude oils with natural emulsifiers often invert at a higher water cut than the correlation gives. Use a
measured value when there is one:

```java
calc.setMeasuredInversionWaterCut(0.60);
```

`getInversionSource()` tells what was used:

| Value | Meaning |
|---|---|
| `measured` | The value given with `setMeasuredInversionWaterCut` |
| `Arirachakaran et al. (1989)` | The correlation, moved by up to 0.05 by the tightness factor (a rule of thumb) |
| `packing limit` | The correlation gives a so low value that the oil drops could not move. The lowest possible value is used |

### Packing Limit

In the Pal-Rhodes model the drops can not fill more than the maximum packing fraction (0.74). Above it there is no
viscosity: `getEffectiveViscosity()` is NaN and `getInvalidReason()` tells why. This can happen with a measured
inversion point above 0.74. The other models have no packing limit, but they are not made for so many drops.

---

## Usage

### Basic Calculation

```java
import neqsim.pvtsimulation.flowassurance.EmulsionViscosityCalculator;

EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
calc.setOilViscosity(20.0);      // mPa.s (cP)
calc.setWaterViscosity(0.8);     // mPa.s (cP)
calc.setWaterCut(0.30);          // 30% water cut
calc.setModel("pal_rhodes");     // Default model
calc.calculate();

double effectiveVisc = calc.getEffectiveViscosity(); // mPa.s
double relativeVisc = calc.getRelativeViscosity();   // dimensionless
String emulsionType = calc.getEmulsionType();        // "W/O" or "O/W"
double inversionPt = calc.getInversionWaterCut();    // volume fraction

System.out.printf("Effective viscosity: %.2f cP%n", effectiveVisc);
System.out.printf("Relative viscosity: %.2f%n", relativeVisc);
System.out.printf("Emulsion type: %s%n", emulsionType);
System.out.printf("Inversion point: %.1f%% WC%n", inversionPt * 100);
```

### Comparing Models

```java
String[] models = {"einstein", "taylor", "brinkman", "pal_rhodes", "woelflin", "richardson"};

EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
calc.setOilViscosity(15.0);
calc.setWaterViscosity(1.0);
calc.setWaterCut(0.25);

for (String model : models) {
    calc.setModel(model);
    calc.calculate();
    System.out.printf("%-12s  mu=%.2f cP  mu_r=%.3f%n",
        model, calc.getEffectiveViscosity(), calc.getRelativeViscosity());
}
```

### Viscosity vs Water Cut Curve

Generate data for plotting viscosity as a function of water cut:

```java
EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
calc.setOilViscosity(20.0);
calc.setWaterViscosity(1.0);
calc.setModel("pal_rhodes");

// Generate curve from 0% to 80% water cut, 50 points
double[][] curve = calc.calculateViscosityCurve(0.0, 0.80, 50);

System.out.println("WaterCut  Viscosity_cP");
for (double[] point : curve) {
    System.out.printf("%.3f     %.2f%n", point[0], point[1]);
}
```

The curve typically shows:
1. Gradual increase in viscosity as water cut rises (W/O region)
2. Peak near the phase inversion point
3. Drop to lower values in the O/W region

### Demulsifier Effect

```java
calc.setWaterCut(0.35);
calc.calculate();
double withoutDemulsifier = calc.getEffectiveViscosity();

calc.setDemulsifierPresent(true);
calc.setDemulsifierEfficiency(0.6); // 0-1 scale
calc.calculate();
double withDemulsifier = calc.getEffectiveViscosity();

System.out.printf("Without demulsifier: %.2f cP%n", withoutDemulsifier);
System.out.printf("With demulsifier:    %.2f cP%n", withDemulsifier);
System.out.printf("Reduction: %.0f%%%n",
    (1.0 - withDemulsifier / withoutDemulsifier) * 100);
```

### Emulsion Tightness

The tightness factor models how strongly the emulsion resists coalescence:

```java
calc.setTightnessFactor(0.2);  // Loose emulsion (easy to break)
calc.calculate();
double loose = calc.getEffectiveViscosity();

calc.setTightnessFactor(0.8);  // Tight emulsion (hard to break)
calc.calculate();
double tight = calc.getEffectiveViscosity();
```

Tight emulsions (high surfactant, asphaltene, or fine solid content) have higher effective viscosity and shift the inversion point to higher water cuts.

---

## Input Parameters

| Parameter | Method | Unit | Default |
|-----------|--------|------|---------|
| Oil viscosity | `setOilViscosity()` | mPa.s (cP) | 10.0 |
| Water viscosity | `setWaterViscosity()` | mPa.s (cP) | 0.5 |
| Water cut | `setWaterCut()` | fraction (0-1) | 0.30 |
| Model | `setModel()` | string | `"pal_rhodes"` |
| Measured inversion water cut | `setMeasuredInversionWaterCut()` | fraction (0-1) | calculated |
| Max packing fraction | `setMaxPackingFraction()` | fraction | 0.74 |
| Tightness factor | `setTightnessFactor()` | 0-1 | 0.5 |
| Demulsifier present | `setDemulsifierPresent()` | boolean | false |
| Demulsifier efficiency | `setDemulsifierEfficiency()` | 0-1 | 0.0 |

A water cut outside 0 to 1, a viscosity that is not positive and an unknown model name give an
`IllegalArgumentException`.

The models take no temperature, pressure, density, interfacial tension or shear rate. Give the viscosities at the
operating temperature and pressure. The setters `setTemperatureC()`, `setPressureBara()`, `setOilDensity()`,
`setWaterDensity()`, `setInterfacialTension()` and `setShearRate()` exist, but they do not change the result. Their
values are only repeated in `unusedInputs` of the JSON output.

## Output Values

| Result | Method | Unit |
|--------|--------|------|
| Effective viscosity | `getEffectiveViscosity()` | mPa.s (cP) |
| Relative viscosity | `getRelativeViscosity()` | dimensionless |
| Viscosity ratio | `getViscosityRatio()` | dimensionless |
| Emulsion type | `getEmulsionType()` | "W/O" or "O/W" |
| Phase inverted? | `isInverted()` | boolean |
| Inversion water cut | `getInversionWaterCut()` | fraction |
| Source of the inversion water cut | `getInversionSource()` | text |
| Reason why there is no viscosity | `getInvalidReason()` | text, empty when valid |

---

## JSON Output

```java
calc.calculate();
String json = calc.toJson();
```

Returns a JSON object with:
- `inputs` - the values that the result depends on. A measured inversion water cut and a demulsifier are there when they are given
- `unusedInputs` - values that were set, but have no effect, such as the pressure. Left out when there are none
- `results` - effective viscosity, relative viscosity, emulsion type, inversion point

In the MCP tool `runFlowAssurance` with `analysis` = `emulsionViscosity`, `inputs` has the field names of the request:
`oilViscosity_cP`, `waterViscosity_cP`, `waterCut`, `emulsionModel` and, when it is given, `inversionWaterCut`.
`modelSettings` has the tightness factor and the packing limit, which a request can not change. `unusedInputs` repeats
`temperature_C`, `pressure_bara` and the fluid, when they are given.

---

## Python Usage

```python
from neqsim import jneqsim

EmulsionViscosityCalculator = jneqsim.pvtsimulation.flowassurance.EmulsionViscosityCalculator

calc = EmulsionViscosityCalculator()
calc.setOilViscosity(20.0)
calc.setWaterViscosity(1.0)
calc.setWaterCut(0.30)
calc.setModel("pal_rhodes")
calc.calculate()

print(f"Effective viscosity: {calc.getEffectiveViscosity():.2f} cP")
print(f"Emulsion type: {calc.getEmulsionType()}")
print(f"Inversion point: {calc.getInversionWaterCut()*100:.1f}% WC")

# Generate viscosity curve
curve = calc.calculateViscosityCurve(0.0, 0.8, 50)
for i in range(len(curve)):
    print(f"WC={curve[i][0]:.2f}  mu={curve[i][1]:.2f} cP")
```

---

## Model Selection Guide

| Scenario | Recommended Model |
|----------|-------------------|
| Quick screening | `brinkman` |
| General production | `pal_rhodes` (default) |
| Heavy oil, high water cut | `woelflin` with tightness factor |
| Dilute emulsions (< 5% WC) | `einstein` |
| Detailed study | Compare all models |

---

## Related Documentation

- [Erosion Prediction Calculator](erosion_prediction)
- [Flow Assurance Screening Tools](flow_assurance_screening_tools)
- [Flow Assurance Overview](../flow_assurance_overview)
