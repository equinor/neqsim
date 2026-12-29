---
title: Separator Equipment
description: "Documentation for separator equipment in NeqSim process simulation including two-phase separators, three-phase separators, gas scrubbers, entrainment specification, and design constraints."
keywords: "separator, two-phase, three-phase, gas-oil-water, test separator, scrubber, knockout drum, flash drum, liquid level, entrainment"
---

Documentation for separator equipment in NeqSim process simulation.

Plate allowables used by `MaterialPlateDesignStandard` are selected by material name,
specification and grade, then converted from the bundled table's psi to MPa. The
SA-516 grade 55 division-1 row supplies 95.14765 MPa; it must not be replaced by an
unloaded field default. Unknown grades, invalid divisions and failed database loads
stop sizing. A failed reload invalidates the previous allowable until a valid row
or an explicit positive allowable is supplied. These bundled values are screening
inputs; they do not replace edition- and temperature-specific code verification.

Mechanical sizing automatically loads the layered process requirements described in
[Mechanical design database](../mechanical_design_database). Project parameter setters retain
ownership across reloads. Foam allowance and flow margin multiply the required liquid inventory:

$$V_{req}=Q_L t_R f_{foam} f_{flow}$$

Here $Q_L$ is actual total liquid flow in m³/s, $t_R$ is retention time in seconds, and the two
$f$ factors are dimensionless. The cylindrical tangent section must supply this inventory in its
available liquid cross section. The screening length is $L=V_{req}/A_L$, without a square root.
If the required tangent length exceeds $5D$, sizing increases the diameter; it never truncates
the required liquid inventory to force the length/diameter envelope. The minimum tangent length
is $2D$. Both `calcDesign()` and `performSizingCalculations()` apply this check after the gas
and settling diameter requirements. The gas-velocity limit also caps the Souders–Brown value.
Both exported design-flow capacities are recomputed from the final diameter in m³/hr, so an
inventory-driven increase in diameter is reflected in capacity utilization. Comprehensive
validation converts actual gas flow to m³/s and uses the orientation-specific gas area.
Without an explicit retention-time setter, sizing enforces the loaded oil retention minimum,
and the water minimum when an aqueous phase is present. These are preliminary cylindrical-volume
checks; detailed level geometry and separation performance still require their dedicated methods.

### Check gas capacity on the sizing basis

For a standard horizontal separator, `calcDesign()` immediately applies new dimensions,
the normal gas load factor and the final design gas area fraction. It logs replacement
of the dimensions. Use the specified-geometry method below for an installed vessel.
The sizing reports identify the last geometry calculation and distinguish two checks.

* `gasLoadFactor` uses the design gas area unless an operating liquid height was supplied
  with `setLiquidLevel()`. A vertical vessel uses the full cross section.
* `kValue` uses the circular gas segment above the high liquid level (HLL) in a
  horizontal vessel. A height of 70% of diameter leaves about 25% of the area for gas.
  Enable this constraint **before** sizing to require the horizontal multiphase
  diameter to satisfy the HLL limit as well.

```java
separator.enableConstraints("gasLoadFactor", "kValue");
separator.getMechanicalDesign().calcDesign();
System.out.println(separator.getSizingReportJson());
```

The two checks are disabled by default. When `capacityConstraintsEnabled` is false,
`getMaxUtilization()` returns zero because it aggregates only enabled constraints.
Read `kFactorUtilization` for the normal design K comparison and `hllKUtilization`
for the independent HLL check. An inactive HLL screen can still be exceeded.
Verify operating overrides, inlet momentum, separation performance and residence time
separately. These calculations are preliminary sizing checks.

### Calculate a wall and weight at specified separator dimensions

For a standard two- or three-phase separator, `calcDesign()` selects new dimensions.
For a single calculation at supplied dimensions, set the diameter and tangent length
on the separator and call `calcDesignForSpecifiedGeometry()`. Both objects share the
same dimensions, so set them again if a sizing pass has already replaced them.

```java
separator.setInternalDiameter(2.8); // m
separator.setSeparatorLength(11.2); // m
separator.run();
SeparatorMechanicalDesign design = separator.getMechanicalDesign();
design.setMaxOperationPressure(60.0, "bara");
design.setMaxOperationTemperature(70.0, "C");
design.calcDesignForSpecifiedGeometry();
```

Supply the project operating envelope explicitly. The example values are illustrative.
Check `wallThicknessBasis` in `design.toJson()` for the pressure, material stress, joint
efficiency and allowance used by the standard calculation. The method recalculates the
wall even if one was imported. It uses the horizontal design liquid area fraction for
gas capacity and the full cross-section for vertical gas capacity. It skips liquid
retention sizing, so verify retention, operating levels and separation separately.

The option applies to this call only. Running `calcDesign()`, automatic sizing or a
system design and cost pass afterwards can replace the dimensions. Specialised equipment
such as gas scrubbers uses its own design routines.

## Table of Contents

- [Overview](#overview)
- [Separator Types](#separator-types)
- [Three-Phase Separator in Detail](#three-phase-separator-in-detail)
- [Entrainment](#entrainment)
- [Horizontal Separator Design Parameters](#horizontal-separator-design-parameters)
- [Three-Phase Separator Design Parameters](#three-phase-separator-design-parameters)
- [Gas Scrubber Design Parameters](#gas-scrubber-design-parameters)
- [Performance Constraints](#performance-constraints)
- [Constraint Selection Methods](#constraint-selection-methods)
- [Usage Examples](#usage-examples)
- [Design Calculations](#design-calculations)

> **Enhanced Entrainment Modeling:** For physics-based separator performance
> calculations using droplet size distributions, flow regime prediction,
> inlet device modeling, grade efficiency curves, and internals databases,
> see the [Enhanced Separator Entrainment Modeling](separator-entrainment-modeling.md) guide.

---

## Overview

**Location:** `neqsim.process.equipment.separator`

**Classes:**
- `Separator` - Two-phase gas-liquid separator (horizontal or vertical)
- `ThreePhaseSeparator` - Three-phase gas-oil-water separator with interface levels
- `GasScrubber` - Vertical gas scrubbing separator (K-value constrained)
- `GasScrubberSimple` - Simplified gas scrubber model

---

## Separator Types

### Two-Phase Separator

`Separator` has one gas outlet and one combined liquid outlet. A flash can
produce two distinct liquids with the same phase type, for example a
hydrocarbon-rich liquid and a CO₂-rich liquid both labelled `oil`. Both
contribute to the liquid outlet, even with multiphase checking disabled.
If no gas forms, the liquid outlet carries the entire feed. Use the outlet's
total flow for the liquid balance. Looking up a phase by name returns only
the first matching phase.

```java
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;

Separator separator = new Separator("V-100", inletStream);
separator.run();

// Get outlet streams
StreamInterface gasOut = separator.getGasOutStream();
StreamInterface liquidOut = separator.getLiquidOutStream();

// Properties
double gasRate = gasOut.getFlowRate("kg/hr");
double liquidRate = liquidOut.getFlowRate("kg/hr");
double liquidLevel = separator.getLiquidLevel();
```

### Three-Phase Separator

```java
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.StreamInterface;

ThreePhaseSeparator separator = new ThreePhaseSeparator("V-200", inletStream);
separator.run();

// Get outlet streams
StreamInterface gasOut = separator.getGasOutStream();
StreamInterface oilOut = separator.getOilOutStream();
StreamInterface waterOut = separator.getWaterOutStream();

// Produced-liquid water mass fraction (explicit basis)
double waterMassFlow = waterOut.getFlowRate("kg/hr");
double oilMassFlow = oilOut.getFlowRate("kg/hr");
double producedLiquidMassFlow = oilMassFlow + waterMassFlow;
double producedLiquidWaterMassFraction =
    producedLiquidMassFlow > 0.0 ? waterMassFlow / producedLiquidMassFlow : 0.0;
```

### Gas Scrubber

The gas product from `GasScrubberSimple` and `NeqGasScrubber` contains the gas phase.
Their single liquid product collects both oil and aqueous phases. Product stream references
remain connected when the feed flow changes. For a `GasScrubberSimple` with separator sections,
the fraction of liquid carried into gas is the product of the section penetration fractions
(one minus each efficiency). Gas carryunder is applied to the inlet gas before the two products
are summed. Both transfers conserve each component.

```java
import neqsim.process.equipment.separator.GasScrubber;
import neqsim.process.equipment.stream.StreamInterface;

GasScrubber scrubber = new GasScrubber("Inlet Scrubber", gasStream);
scrubber.run();

// Dry gas output
StreamInterface dryGas = scrubber.getGasOutStream();

// Condensate removal
StreamInterface condensate = scrubber.getLiquidOutStream();
```

> **Note:** Gas scrubbers automatically use K-value only constraints (`useGasScrubberConstraints()`).
> This is appropriate since scrubbers focus on gas-phase separation efficiency rather than liquid retention time.

---

## Three-Phase Separator in Detail

The `ThreePhaseSeparator` extends `Separator` and separates a multiphase feed into three outlet streams: gas, oil, and water (aqueous). During `run()`, it temporarily enables the thermodynamic multiphase check for its internal flash and restores the cloned fluid setting afterward. Calling `setMultiPhaseCheck(true)` on the feed is therefore not a separator prerequisite; use it when the upstream feed itself must be initialized or inspected as multiphase. Distinct oil and aqueous phases still depend on the selected thermodynamic model, composition, temperature, and pressure.

A dry feed can separate into two liquids that both have phase type `OIL`, for example
a hydrocarbon-rich liquid and a CO₂-rich liquid. The steady-state oil product retains
both phases, with their individual compositions and amounts. Use the flow of
`getOilOutStream()` for the total oil rate. For a phase breakdown, iterate over
the active phases by index. A lookup by the name `oil` returns only the first match.
Free aqueous liquid goes to the water outlet.

The steady three-phase separator initializes the separated oil outlet directly when it receives neither gas nor aqueous entrainment. For a hybrid EOS–GE fluid, the extracted oil retains its EOS oil role during initialization. It reflashes the oil outlet when either phase enters it, so any entrained inventory can equilibrate at the outlet conditions. Changing an entrainment specification forces the next run to update the products even at unchanged inlet conditions.

With entrainment, an outlet's name identifies its destination rather than a guaranteed single thermodynamic phase. For example, water entrained into the oil outlet can form a separate aqueous phase when that outlet is flashed. Retaining this split conserves the entrained component inventory and determines the outlet enthalpy used by downstream valves and other equipment.

Absent product phases use a negligible-inventory fluid template. Its component
amounts are scaled from the conserved feed inventory, including inactive physical
phase slots; reinitialization must never restore the original feed into an absent
gas, oil, or water outlet. This matters after phase disappearance and repeated
calculations on water-rich placeholder streams such as a 1 kg/hr feed. Check total
mass and each component's molar flow across all outlets when diagnosing such cases.

The public PR78 regression `WaterRichSmallFeedTest` checks the mixer/heater/separator
sequence at 12.53 barg and 20.75 °C against a fresh TP flash at several feed sizes.
`SystemThermoEmptySystemCloneTest` checks the non-identity phase mapping left by
gas removal. These are numerical regression fluids; they do not establish a PVT
match for a proprietary E300 reservoir fluid. Issue
[#4427](https://github.com/equinor/neqsim/issues/4427) was reported with version
3.18.0, so reproduce against the current version before attributing a remaining
heater phase-selection difference to the same defect.

During transient simulation, each populated draw retains its configured withdrawal rate and is refreshed from
the corresponding vessel phase. The extracted stream keeps that phase's identity and intensive properties as its
amount is scaled to the withdrawal rate. A downstream pressure-driven gas valve can therefore use the draw's
compressibility and actual volume consistently across the steady-to-transient handoff.

### Creating a Three-Phase Separator

```java
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkCPAstatoil;

// Create a fluid with gas, oil, and water components
SystemSrkCPAstatoil fluid = new SystemSrkCPAstatoil(273.15 + 42.0, 10.0);
fluid.addComponent("methane", 72.0);
fluid.addComponent("n-heptane", 14.0);
fluid.addComponent("water", 40.0);
fluid.setMixingRule(10);
fluid.setMultiPhaseCheck(true);  // Optional here; useful for inspecting the feed phases

Stream feed = new Stream("Feed", fluid);
feed.setTemperature(72.0, "C");
feed.setPressure(10.7, "bara");
feed.setFlowRate(720.0, "kg/hr");
feed.run();

// Create three-phase separator
ThreePhaseSeparator separator = new ThreePhaseSeparator("1st Stage Sep", feed);
separator.run();
```

### Outlet Streams

```java
// Gas outlet
StreamInterface gasOut = separator.getGasOutStream();
double gasRate = gasOut.getFlowRate("kg/hr");

// Oil outlet
StreamInterface oilOut = separator.getOilOutStream();
double oilRate = oilOut.getFlowRate("kg/hr");

// Water outlet
StreamInterface waterOut = separator.getWaterOutStream();
double waterRate = waterOut.getFlowRate("kg/hr");
```

### Connecting to Downstream Equipment

```java
ProcessSystem process = new ProcessSystem();
process.add(feed);

ThreePhaseSeparator separator = new ThreePhaseSeparator("HP Sep", feed);
process.add(separator);

// Gas to compressor
Compressor compressor = new Compressor("Gas Compressor", separator.getGasOutStream());
process.add(compressor);

// Oil to heater and next stage
Heater oilHeater = new Heater("Oil Heater", separator.getOilOutStream());
oilHeater.setOutTemperature(85.0, "C");
process.add(oilHeater);

// Water to treatment
ThrottlingValve waterValve = new ThrottlingValve("Water Valve", separator.getWaterOutStream());
waterValve.setOutletPressure(1.01325, "bara");
process.add(waterValve);

process.run();
```

### Adding Multiple Inlet Streams

```java
ThreePhaseSeparator separator = new ThreePhaseSeparator("HP Sep", primaryFeed);
separator.addStream(recycleFeed);  // Additional inlet stream
separator.run();
```

### Vessel Dimensions and Dynamic Simulation

```java
// Set physical dimensions
separator.setInternalDiameter(2.5);  // meters
separator.setSeparatorLength(10.0);  // meters

// Water and oil levels (for dynamic mode)
separator.setWaterLevel(0.3);  // meters from bottom
separator.setOilLevel(0.6);    // meters from bottom (includes water below)
double oilThickness = separator.getOilThickness();  // oil layer thickness

// Outlet valve fractions for dynamic control (0.0 = closed, 1.0 = open)
separator.setGasOutletFlowFraction(1.0);
separator.setOilOutletFlowFraction(0.8);
separator.setWaterOutletFlowFraction(0.9);
```

---

## Entrainment

Entrainment models imperfect separation by transferring a fraction of one phase into another outlet stream. Both `Separator` and `ThreePhaseSeparator` support entrainment specification through the `setEntrainment()` method.

### Method Signature

```java
void setEntrainment(double val, String specType, String specifiedStream,
                    String phaseFrom, String phaseTo)
```

| Parameter         | Description                                   | Values                                    |
| ----------------- | --------------------------------------------- | ----------------------------------------- |
| `val`             | Fraction of the source phase to entrain       | 0.0 to 1.0 (e.g., 0.05 = 5%)              |
| `specType`        | Basis for the fraction                        | `"mole"`, `"mass"`, or `"volume"`         |
| `specifiedStream` | Reference stream for the fraction             | `"feed"` or `"product"`                   |
| `phaseFrom`       | Phase being entrained (source)                | `"gas"`, `"oil"`, `"aqueous"`             |
| `phaseTo`         | Phase receiving the entrainment (destination) | `"gas"`, `"oil"`, `"aqueous"`, `"liquid"` |

### Specification Type (`specType`)

- **`"mole"`** - Fraction is on a molar basis (moles of source phase transferred / total moles of reference)
- **`"mass"`** - Fraction is on a mass basis (kg transferred / total kg of reference)
- **`"volume"`** - Fraction is on a volumetric basis (m3 transferred / total m3 of reference)

### Specified Stream (`specifiedStream`)

- **`"feed"`** - The fraction is taken from the source phase present at transfer, not from the total mixed feed.
- **`"product"`** - The fraction is relative to the outlet product stream composition

For one product transfer with fraction $f$ between zero and one, the requested amount is
$f/(1-f)$ times the receiving phase inventory on the selected basis. A 1 vol% specification
therefore needs 1 m³ of free water per 99 m³ of oil. The calculation uses phase mass divided
by density and transfers at most the available free water. Dissolved water is already part
of the oil phase. Reflashing the outlet can redistribute the transferred components.

> **Note:** When `specifiedStream` is `"product"`, `val` is clamped to the physical range: a value of `0` or less transfers nothing, and a value of `1` or more transfers the entire source phase. Use `"product"` when you want the entrainment expressed as a fraction of the receiving outlet stream (e.g., 0.5 mass% water-in-oil in the oil product).

### Carry-over into produced water

For a `ThreePhaseSeparator`, `setEntrainment(0.01, "mole", "feed", "oil", "aqueous")`
transfers 1% of the oil-phase moles with their phase composition. Reverse the
last two arguments for water in oil. Both phases must exist. All transfers on
one vessel share `specifiedStream`; do not mix feed and product references.
On the default three-phase path `setEfficiency`, `setLiquidCarryoverFraction`
and `setGasCarryunderFraction` do not specify this split. Each stores its value
and logs a warning on first use per three-phase separator.

In process JSON use an array of objects under the separator's `properties`:

```json
{"entrainment":[{"value":0.01,"specType":"mole","specifiedStream":"feed",
                 "phaseFrom":"oil","phaseTo":"aqueous"}]}
```

This models mechanical carry-over, not an increase in equilibrium solubility.
The outlet does not retain a droplet tracer. Track the transferred oil separately
from dissolved hydrocarbons; neither total aqueous hydrocarbons nor a feed
fraction is a measured discharge concentration. For hydrocyclone and flotation
feeds report dispersed oil in mg/L, the water flow, and the measurement source
or the assumed transfer and its basis. Check treated and reject flows separately.

### Two-Phase Separator Entrainment

The `Separator` class supports three entrainment paths:

| From Phase  | To Phase   | Description                                      |
| ----------- | ---------- | ------------------------------------------------ |
| `"oil"`     | `"gas"`    | Oil droplets carried over into the gas outlet    |
| `"aqueous"` | `"gas"`    | Water droplets carried over into the gas outlet  |
| `"gas"`     | `"liquid"` | Gas bubbles carried under into the liquid outlet |

```java
Separator separator = new Separator("HP Sep", feed);

// 10% of feed oil moles entrained into gas
separator.setEntrainment(0.10, "mole", "feed", "oil", "gas");

// 5% of feed water moles entrained into gas
separator.setEntrainment(0.05, "mole", "feed", "aqueous", "gas");

// 8% of feed gas moles entrained into liquid
separator.setEntrainment(0.08, "mole", "feed", "gas", "liquid");

separator.run();
```

> **Note:** When using `"gas"` to `"liquid"` entrainment in a system with both oil and aqueous phases (but no combined "liquid" phase), the entrained gas is split proportionally between the oil and aqueous phases based on their molar content.

### Three-Phase Separator Entrainment

The `ThreePhaseSeparator` supports six entrainment paths covering all phase-to-phase combinations:

| From Phase  | To Phase    | Description                                 |
| ----------- | ----------- | ------------------------------------------- |
| `"oil"`     | `"gas"`     | Oil droplets in gas outlet                  |
| `"aqueous"` | `"gas"`     | Water droplets in gas outlet                |
| `"gas"`     | `"oil"`     | Gas bubbles in oil outlet                   |
| `"gas"`     | `"aqueous"` | Gas bubbles in water outlet                 |
| `"oil"`     | `"aqueous"` | Oil droplets in water outlet                |
| `"aqueous"` | `"oil"`     | Water droplets in oil outlet (water-in-oil) |

```java
ThreePhaseSeparator separator = new ThreePhaseSeparator("1st Stage Sep", feed);

// Water-in-oil: 0.5% by mass in the product oil stream
separator.setEntrainment(0.005, "mass", "product", "aqueous", "oil");

// Oil-in-water: 500 ppm by mole in the product water stream
separator.setEntrainment(500e-6, "mole", "product", "oil", "aqueous");

separator.run();

// Verify water content in oil
double waterInOilVolPct = separator.getOilOutStream().getFluid()
    .getPhase("aqueous").getFlowRate("m3/hr")
    / (separator.getOilOutStream().getFluid().getPhase("oil").getFlowRate("m3/hr")
       + separator.getOilOutStream().getFluid().getPhase("aqueous").getFlowRate("m3/hr"))
    * 100.0;
```

### Example: Full Entrainment Specification

```java
ThreePhaseSeparator separator = new ThreePhaseSeparator("Production Sep", feed);

// Liquid carryover into gas
separator.setEntrainment(0.001, "mole", "feed", "oil", "gas");
separator.setEntrainment(0.001, "mole", "feed", "aqueous", "gas");

// Gas carry-under into liquids
separator.setEntrainment(0.002, "mole", "feed", "gas", "oil");
separator.setEntrainment(0.001, "mole", "feed", "gas", "aqueous");

// Oil-water cross-contamination
separator.setEntrainment(0.05, "volume", "product", "aqueous", "oil");  // 5 vol% water-in-oil
separator.setEntrainment(0.01, "volume", "product", "oil", "aqueous");  // 1 vol% oil-in-water

separator.run();
```

### Example: Offshore Three-Stage Separation with Entrainment

```java
// Create fluid
SystemInterface fluid = new neqsim.thermo.Fluid().create("black oil with water");

Stream wellStream = new Stream("Well Stream", fluid);
wellStream.setFlowRate(14.23, "MSm3/day");
wellStream.setTemperature(41.0, "C");
wellStream.setPressure(120.0, "bara");

// Inlet choke
ThrottlingValve chokeValve = new ThrottlingValve("Inlet Choke", wellStream);
chokeValve.setOutletPressure(35.0, "bara");

// 1st stage separator with entrainment
ThreePhaseSeparator hpSep = new ThreePhaseSeparator("HP Separator", chokeValve.getOutletStream());
hpSep.setEntrainment(0.005, "mass", "product", "aqueous", "oil");   // 0.5% water in oil
hpSep.setEntrainment(500e-6, "mole", "product", "oil", "aqueous");  // 500 ppm oil in water

// 2nd stage: heat oil and reduce pressure
Heater oilHeater = new Heater("Oil Heater", hpSep.getOilOutStream());
oilHeater.setOutTemperature(85.0, "C");

ThrottlingValve mpValve = new ThrottlingValve("MP Valve", oilHeater.getOutletStream());
mpValve.setOutletPressure(7.0, "bara");

// 2nd stage separator
ThreePhaseSeparator mpSep = new ThreePhaseSeparator("MP Separator", mpValve.getOutletStream());
mpSep.setEntrainment(0.003, "mass", "product", "aqueous", "oil");

// Water treatment
ThrottlingValve waterValve = new ThrottlingValve("Water DP Valve", hpSep.getWaterOutStream());
waterValve.setOutletPressure(1.01325, "bara");
Separator waterDegasser = new Separator("Water Degasser", waterValve.getOutletStream());

// Build and run process
ProcessSystem process = new ProcessSystem();
process.add(wellStream);
process.add(chokeValve);
process.add(hpSep);
process.add(oilHeater);
process.add(mpValve);
process.add(mpSep);
process.add(waterValve);
process.add(waterDegasser);
process.run();
```

### Zero Entrainment (Perfect Separation)

Setting entrainment to 0.0 or not calling `setEntrainment()` at all both result in ideal (perfect) separation where each phase goes entirely to its designated outlet:

```java
// These are equivalent:
Separator idealSep = new Separator("Ideal Sep", feed);
idealSep.run();

Separator explicitZero = new Separator("Zero Entrainment Sep", feed);
explicitZero.setEntrainment(0.0, "mole", "feed", "oil", "gas");
explicitZero.setEntrainment(0.0, "mole", "feed", "aqueous", "gas");
explicitZero.setEntrainment(0.0, "mole", "feed", "gas", "liquid");
explicitZero.run();
// Both produce identical outlet compositions
```

### Entrainment with Python (neqsim-python)

```python
from neqsim import jneqsim

SystemSrkCPAstatoil = jneqsim.thermo.system.SystemSrkCPAstatoil
ThreePhaseSeparator = jneqsim.process.equipment.separator.ThreePhaseSeparator
Stream = jneqsim.process.equipment.stream.Stream
ProcessSystem = jneqsim.process.processmodel.ProcessSystem

# Create fluid
fluid = SystemSrkCPAstatoil(273.15 + 42.0, 10.0)
fluid.addComponent("methane", 72.0)
fluid.addComponent("n-heptane", 14.0)
fluid.addComponent("water", 40.0)
fluid.setMixingRule(10)
fluid.setMultiPhaseCheck(True)

feed = Stream("Feed", fluid)
feed.setTemperature(72.0, "C")
feed.setPressure(10.7, "bara")
feed.setFlowRate(720.0, "kg/hr")

# Create separator with entrainment
separator = ThreePhaseSeparator("HP Sep", feed)
separator.setEntrainment(0.005, "mass", "product", "aqueous", "oil")
separator.setEntrainment(500e-6, "mole", "product", "oil", "aqueous")

process = ProcessSystem()
process.add(feed)
process.add(separator)
process.run()

# Read results
oil_rate = separator.getOilOutStream().getFlowRate("kg/hr")
water_rate = separator.getWaterOutStream().getFlowRate("kg/hr")
gas_rate = separator.getGasOutStream().getFlowRate("kg/hr")
print(f"Oil: {oil_rate:.1f} kg/hr, Water: {water_rate:.1f} kg/hr, Gas: {gas_rate:.1f} kg/hr")
```

---

## Horizontal Separator Design Parameters

Horizontal separators have specific geometry parameters for sizing and level calculations.

### Vessel Geometry

| Parameter         | Method                                         | Description                                   | Unit |
| ----------------- | ---------------------------------------------- | --------------------------------------------- | ---- |
| Internal Diameter | `setInternalDiameter(value)`                   | Vessel ID                                     | m    |
| Length            | `setSeparatorLength(value)`                    | Tan-to-tan length                             | m    |
| L/D Ratio         | `getSeparatorLength() / getInternalDiameter()` | Derived length-to-diameter ratio              | -    |

```java
separator.setInternalDiameter(2.5);
separator.setSeparatorLength(10.0);
double lengthDiameterRatio =
    separator.getSeparatorLength() / separator.getInternalDiameter();
```

### Liquid Levels (Horizontal Separators)

Liquid levels are defined as percentages of internal diameter (ID). The mechanical design calculates absolute heights.

| Level | Method      | Description                             | Default % of ID |
| ----- | ----------- | --------------------------------------- | --------------- |
| HHLL  | `getHHLL()` | High-High Liquid Level (alarm/shutdown) | 80%             |
| HLL   | `getHLL()`  | High Liquid Level (K-value reference)   | 70%             |
| NLL   | `getNLL()`  | Normal Liquid Level (design point)      | 50%             |
| LLL   | `getLLL()`  | Low Liquid Level (control warning)      | 30%             |
| LLLL  | `getLLLL()` | Low-Low Liquid Level (alarm/shutdown)   | 15%             |

```java
// Configure liquid levels (percentage of internal diameter)
SeparatorMechanicalDesign design = (SeparatorMechanicalDesign) separator.getMechanicalDesign();
design.setHHLLFraction(0.80);  // 80% of ID
design.setHLLFraction(0.70);   // 70% of ID
design.setNLLFraction(0.50);   // 50% of ID
design.setLLLFraction(0.30);   // 30% of ID
design.setLLLLFraction(0.15);  // 15% of ID

// Retrieve absolute levels; the getters return meters.
double hhllAbsolute = design.getHHLL();
double hllAbsolute = design.getHLL();
```

### Effective Lengths

For horizontal separators, effective lengths define zones for gas-liquid separation.

| Parameter               | Method                       | Description                                        |
| ----------------------- | ---------------------------- | -------------------------------------------------- |
| Gas Effective Length    | `getEffectiveLengthGas()`    | Length for gas separation (inlet to outlet nozzle) |
| Liquid Effective Length | `getEffectiveLengthLiquid()` | Length for liquid settling                         |

```java
// Get effective lengths for capacity calculations
SeparatorMechanicalDesign design = separator.getMechanicalDesign();
double effectiveGasLength = design.getEffectiveLengthGas();
double effectiveLiquidLength = design.getEffectiveLengthLiquid();
```

### Outlet Nozzle Sizing

After running the separator, `calcDesign()` calculates outlet nozzle IDs. The
individual `calcGasOutletNozzleID()` and `calcOilOutletNozzleID()` methods also
recalculate and store their results. Sizing uses actual phase flow in **m3/s**
at operating conditions: minimum area is flow divided by the velocity limit,
and minimum ID is the square root of four times that area divided by pi.

| Method | Flow basis | Velocity limit | Upward ID rounding | Absent phase / zero flow |
| --- | --- | --- | --- | --- |
| `calcGasOutletNozzleID()` | Named gas phase | 20 m/s | 50 mm increments | 0 m |
| `calcOilOutletNozzleID()` on `Separator` | Oil + aqueous phases in the common liquid outlet | 1.5 m/s | 25 mm increments, minimum 50 mm | 0.05 m |
| `calcOilOutletNozzleID()` on `ThreePhaseSeparator` | Named oil phase only | 1.5 m/s | 25 mm increments, minimum 50 mm | 0.05 m |

Phase selection does not depend on phase indices. No additional division by
3,600 is applied to flow already expressed per second. For example, a gas flow
of 3,580.35 actual m3/h requires approximately 0.2516 m ID at 20 m/s, rounded
up to 0.30 m. These are preliminary velocity-based dimensions with simple
rounding increments, not a pipe schedule or a certified nozzle design.

The calculation return values and `getGasOutletNozzleID()` /
`getOilOutletNozzleID()` use **metres**. The corresponding `toJson()` fields
`gasOutletNozzleDiameter` and `liquidOutletNozzleDiameter` use **millimetres**.
Recalculation at zero flow resets the stored values and subsequent JSON exports.
Water outlet sizing for `ThreePhaseSeparator` is separate from these methods.

### Pre-Designed Separator Setup

Pre-designed geometry is configured on `SeparatorMechanicalDesign`. Set the process-equipment geometry as well when runtime or dynamic vessel holdup uses the imported dimensions. All values below are in meters.

```java
SeparatorMechanicalDesign design = separator.getMechanicalDesign();

// Runtime/dynamic vessel geometry
separator.setInternalDiameter(2.5);
separator.setSeparatorLength(10.0);

// Complete existing design: ID, tan-to-tan length, wall thickness,
// liquid/gas effective lengths, then inlet/gas/oil/water nozzle IDs.
design.setFromExistingDesign(
    2.5, 10.0, 0.025, 8.0, 9.0, 0.50, 0.45, 0.35, 0.30);

// Alternative design specification: ID, length, effective lengths, inlet nozzle,
// HHLL, HLL, NLL, LLL, weir, HIL, NIL, and LIL absolute heights.
design.setFromDesignSpec(
    2.5, 10.0, 8.0, 9.0, 0.50,
    2.00, 1.75, 1.25, 0.75, 0.625, 0.60, 0.50, 0.35);
```

---

## Three-Phase Separator Design Parameters

Three-phase separators have additional interface level parameters for oil-water separation.

Fresh mechanical-design objects use the interface defaults below. Calling `calculateDefaultLevelFractions()` explicitly changes HIL, NIL, and LIL to 24%, 21%, and 14% of ID, respectively.

### Interface Levels

| Level | Method     | Description                           | Default % of ID |
| ----- | ---------- | ------------------------------------- | --------------- |
| HIL   | `getHIL()` | High Interface Level                  | 25%             |
| NIL   | `getNIL()` | Normal Interface Level (design point) | 20%             |
| LIL   | `getLIL()` | Low Interface Level                   | 15%             |

```java
// Configure interface levels
SeparatorMechanicalDesign design = (SeparatorMechanicalDesign) separator.getMechanicalDesign();
design.setHILFraction(0.25);  // 25% of ID
design.setNILFraction(0.20);  // 20% of ID
design.setLILFraction(0.15);  // 15% of ID

// Get the absolute interface level in meters.
double nilAbsolute = design.getNIL();
```

### Weir Configuration

Three-phase separators typically use a weir to maintain the oil-water interface.

```java
// Set an absolute weir height for design and dynamic overflow control.
design.setWeirHeightAbsolute(design.getNIL() * 1.05);  // 5% above NIL
```

### Three-Phase Specific Calculations

```java
ThreePhaseSeparator separator = new ThreePhaseSeparator("V-200", inletStream);
separator.setInternalDiameter(2.5);  // meters
separator.setSeparatorLength(12.0);  // meters
separator.run();

// Oil retention time for the layer between NIL (interface) and NLL (oil surface)
double oilRetention = separator.calcOilRetentionTime();  // minutes

// Water retention time for the layer below NIL
double waterRetention = separator.calcWaterRetentionTime();  // minutes

// Screening time for a fixed 150 µm water droplet settling through the oil layer
// with the Stokes-law expression implemented by the current model
double settlingTime = separator.calcInterfaceSettlingTime();  // minutes
```

---

## Gas Scrubber Design Parameters

Gas scrubbers (vertical separators) focus on gas phase quality with minimal liquid holdup.

### Key Parameters

| Parameter         | Method                       | Description                |
| ----------------- | ---------------------------- | -------------------------- |
| Internal Diameter | `setInternalDiameter(value)` | Vessel ID                  |
| Height            | `setSeparatorLength(value)`  | Tan-to-tan height (meters) |
| K-value           | `calcKValueAtHLL()`          | Souders-Brown coefficient  |

### Automatic Constraint Configuration

Gas scrubbers automatically configure for K-value only constraints:

```java
// GasScrubber constructor automatically calls useGasScrubberConstraints()
GasScrubber scrubber = new GasScrubber("Inlet Scrubber", gasStream);

// Only K-value constraint is active
// Droplet cut size, inlet momentum, and retention times are disabled
```

To verify or manually configure:

```java
// Check active constraints
scrubber.getConstraints().forEach((type, constraint) -> {
    System.out.println(type + ": enabled=" + constraint.isEnabled());
});

// Manual configuration if needed
scrubber.useGasScrubberConstraints();  // Only K-value
```

---

## Performance Constraints

NeqSim separators include a constraint system for performance monitoring and capacity analysis. Constraints are based on industry standards including **Equinor TR3500** and **API 12J**.

> **⚠️ Important:** All separator constraints are **disabled by default** for backward compatibility with the optimizer. Use the constraint selection methods (`useEquinorConstraints()`, `useAPIConstraints()`, `useAllConstraints()`, or `enableConstraints()`) to enable constraints for capacity analysis. The optimizer automatically falls back to traditional capacity methods when no enabled constraints exist.
>
> For detailed information on how the optimizer handles constraints, see [Capacity Constraint Framework - Constraints Disabled by Default](../CAPACITY_CONSTRAINT_FRAMEWORK#important-constraints-disabled-by-default).

### Available Constraints

| Constraint Type         | Parameter               | Limit       | Standard Reference      |
| ----------------------- | ----------------------- | ----------- | ----------------------- |
| K-value (Souders-Brown) | Gas load factor at HLL  | < 0.15 m/s  | Equinor TR3500, API 12J |
| Droplet Cut Size        | Minimum removed droplet | < 150 µm    | Industry practice       |
| Inlet Momentum Flux     | ρv² at inlet nozzle     | < 16,000 Pa | Equinor revamp criteria |
| Oil Retention Time      | Oil phase residence     | ≥ 3 min     | API 12J                 |
| Water Retention Time    | Water phase residence   | ≥ 3 min     | API 12J                 |

### Performance Calculation Methods

```java
// After running separator
separator.run();

// Calculate performance parameters
double kValue = separator.calcKValueAtHLL();           // m/s
double dropletSize = separator.calcDropletCutSizeAtHLL(); // µm
double momentum = separator.calcInletMomentumFlux();   // Pa
double oilRetention = separator.calcOilRetentionTime();    // min
double waterRetention = separator.calcWaterRetentionTime(); // min

// Check against limits
boolean kOk = separator.isKValueWithinLimit();
boolean dropletOk = separator.isDropletCutSizeWithinLimit();
boolean momentumOk = separator.isInletMomentumWithinLimit();
boolean oilTimeOk = separator.isOilRetentionTimeAboveMinimum();
boolean waterTimeOk = separator.isWaterRetentionTimeAboveMinimum();

// Check all active constraints
boolean allOk = separator.isWithinAllLimits();
```

### Performance Summary

Get a comprehensive performance summary with all metrics:

```java
Map<String, Object> summary = separator.getPerformanceSummary();

// Summary includes:
// - kValue, kValueLimit, kValueWithinLimit
// - dropletCutSize, dropletCutSizeLimit, dropletCutSizeWithinLimit
// - inletMomentum, inletMomentumLimit, inletMomentumWithinLimit
// - oilRetentionTime, minOilRetentionTime, oilRetentionTimeOk
// - waterRetentionTime, minWaterRetentionTime, waterRetentionTimeOk
// - allConstraintsMet
```

### Constraint Customization

Adjust constraint limits for specific project requirements:

```java
// Set custom K-value limit (e.g., for high-pressure service)
separator.setKValueLimit(0.12);  // more conservative than default 0.15

// Set custom droplet cut size (e.g., for mist eliminator specification)
separator.setDropletCutSizeLimit(100.0);  // µm, stricter than 150 µm

// Set custom inlet momentum (e.g., for retrofit assessment)
separator.setInletMomentumLimit(12000.0);  // Pa, more conservative

// Set custom retention times (e.g., for emulsion handling)
separator.setMinOilRetentionTime(5.0);  // 5 minutes
separator.setMinWaterRetentionTime(5.0);  // 5 minutes
```

---

## Constraint Selection Methods

Different separator types and applications require different constraint sets. NeqSim provides methods to select appropriate constraints.

### Pre-Configured Constraint Sets

| Method                           | Constraints Enabled                          | Use Case                        |
| -------------------------------- | -------------------------------------------- | ------------------------------- |
| `useAllConstraints()`            | All 5 constraints                            | Full process separator analysis |
| `useEquinorConstraints()`        | K-value, Droplet, Momentum, Oil RT, Water RT | Equinor TR3500 compliance       |
| `useAPIConstraints()`            | K-value, Oil RT, Water RT                    | API 12J compliance              |
| `useGasScrubberConstraints()`    | K-value only                                 | Gas scrubbers, inlet separators |
| `useGasCapacityConstraints()`    | K-value, Droplet, Momentum                   | Gas-focused analysis            |
| `useLiquidCapacityConstraints()` | Oil RT, Water RT                             | Liquid-focused analysis         |

### Usage Examples

```java
// Scenario 1: Full process separator per Equinor standards
Separator hpSeparator = new Separator("HP Separator", feed);
hpSeparator.useEquinorConstraints();  // All 5 constraints per TR3500
hpSeparator.run();
boolean compliant = hpSeparator.isWithinAllLimits();

// Scenario 2: API 12J compliance check
ThreePhaseSeparator prodSep = new ThreePhaseSeparator("Production Sep", feed);
prodSep.useAPIConstraints();  // K-value + retention times per API 12J
prodSep.run();

// Scenario 3: Gas scrubber (automatic)
GasScrubber scrubber = new GasScrubber("Inlet Scrubber", gasStream);
// K-value only is already configured by constructor
scrubber.run();
double kValue = scrubber.calcKValueAtHLL();

// Scenario 4: Custom constraint selection
Separator testSep = new Separator("Test Sep", feed);
testSep.useConstraints(
    StandardConstraintType.SEPARATOR_K_VALUE,
    StandardConstraintType.SEPARATOR_INLET_MOMENTUM
);
// Only K-value and inlet momentum are checked
```

### Manual Constraint Control

For fine-grained control over individual constraints:

```java
// Disable specific constraints
separator.useAllConstraints();  // Start with all
CapacityConstraint momentumConstraint =
    separator.getConstraints().get(StandardConstraintType.SEPARATOR_INLET_MOMENTUM);
momentumConstraint.setEnabled(false);  // Disable momentum check

// Enable/disable via Map iteration
separator.getConstraints().forEach((type, constraint) -> {
    if (type.toString().contains("RETENTION")) {
        constraint.setEnabled(false);  // Disable all retention time constraints
    }
});
```

---

## Separator Sizing

### Vertical Separator

```java
// Set dimensions
separator.setInternalDiameter(2.0);  // meters
separator.setSeparatorLength(5.0);  // meters
```

### Horizontal Separator

```java
separator.setOrientation("horizontal");
separator.setSeparatorLength(10.0);  // meters
separator.setInternalDiameter(2.5);  // meters
```

---

## Dynamic Simulation

```java
// Enable dynamic mode
separator.setCalculateSteadyState(false);

// Set initial conditions
separator.setLiquidLevel(0.5);  // 50% level

// Run transient
for (int i = 0; i < 100; i++) {
    separator.runTransient();

    double level = separator.getLiquidLevel();
    double pressure = separator.getPressure();
}
```

### Starting a gas-only separator

The standard `Separator` uses the solved phases to initialize transient inventory.
When gas is the only phase, the gas fills the entire vessel at the solved pressure
and temperature. This also applies to a gas containing traces of heavier components
that remain in the gas phase. No liquid is created from a level setting.

A positive `setLiquidLevel(...)` on a dry vessel remains visible before initialization.
At initialization the separator logs a warning, uses the full gas volume and reports
zero liquid level. For a level transmitter that samples **before** initialization,
call `prepareDryGasStartup()` after the steady solve to clear an unspecified default
level. That helper preserves explicit settings and previously initialized inventories.
The inventory calculation itself needs no preparation call.

This rule does not change sizing levels, wet separator initialization or the separate
oil and water pad model in `ThreePhaseSeparator`.

### Time step and stability

The separator integrates its inventory explicitly and solves a VU flash for pressure and temperature
each step. A step longer than the gas-cap inventory time constant (gas mass divided by the largest
boundary mass flow) overshoots the pressure, and the next VU flash is rejected with
`IllegalStateException: Separator '...' rejected transient VU state`. `getMaxStableTransientTimeStep()`
returns at least `0.1` times that time constant, and `ProcessSystem.runTransient` sub-steps automatically to stay
below it (see [ProcessSystem: Automatic transient sub-stepping](../processmodel/process_system.md#automatic-transient-sub-stepping)).
When calling `separator.runTransient(dt, id)` directly, keep `dt` below that value yourself.

A liquid takes much less room than the same mass of gas. When a vessel is filled or drained with liquid, the
limit is therefore the shortest of these times, if that is longer than the time above:

- `0.01 * gasMass / gasFlow`, where the gas flow includes gas that the feed gives off at vessel pressure
- `0.1 * gasVolume / liquidVolumeFlow`
- `0.0025 * liquidMass / liquidMassFlow`

Example: 50 t/h of water at 15 °C into a half full 200 m3 vessel with a closed liquid outlet. With only water
vapour above the liquid, 60 s in steps of 5 s takes 12 sub-steps instead of 5900. With nitrogen at 1 bara, 600 s
in steps of 5 s takes 120 instead of 361. A valve that closes acts on the vessel from the next sub-step, so choose
a short time step around such an event when its exact time matters.

If the ordinary VU Newton solve misses the volume/energy specification, it
returns its best iterate and two fallbacks run, cheapest first. A detached
equilibrium recovery searches from the incoming pressure and temperature
(`OptimizedVUflash.wasEquilibriumRecoveryUsed()`,
`getEquilibriumRecoveryFlashCount()`). Then an equilibrium polish solves the
volume for pressure along a constant-volume path
(`OptimizedVUflash.wasEquilibriumPolishUsed()`). The polish is what closes
states near the bubble point, such as a small gas cap in an almost
liquid-filled vessel. Either way the accepted state must close both
specifications.

When conservative transient-energy integration is enabled with a positive
relative tolerance, the separator keeps the physical volume/internal-energy
target fixed for two VU attempts (reported by
`getConservativeTransientVuMaximumAttempts()`). The first attempt retains the
model's normal acceptance and initialization policy. If its closure is outside
the explicit equipment limit, a second solve retries the same physical target
from an independent clone of the same pre-flash inventory seed. That retry
must close to one-tenth of the equipment limit (reported by
`getConservativeTransientVuSolverMargin()`). The rejected candidate therefore
cannot bias the retry or select a reconstructed target. Each solver result is
checked against the original physical target; neither that target nor the
equipment tolerance changes. Exhausting the two-attempt bound rejects and
rolls back the complete physical step.

In a healthy gas–oil–water run both fallbacks stay at zero. A nonzero count on
a slow vessel step points at the inner TP flash; see the
[flash guide](../../thermo/flash_calculations_guide) for the stage order and
the measurement behind it.

The reported level stops at the minimum headspace (5 % of the vessel volume, a level of about 0.90 for
a horizontal vessel and 0.95 for a vertical one). A vessel that keeps receiving more liquid than it
discharges becomes liquid-full; liquid overfill and carry-over into the gas outlet are not modelled,
and the separator then rejects the step with a message saying the vessel is liquid-full. Make sure the
level control can make the liquid outflow exceed the inflow: setpoint below the maximum level, an inlet
valve minimum opening that passes less than the liquid outlet capacity.

### Oil and free water in a two-phase separator

`Separator` has one liquid outlet. When the feed holds both oil and free water:

- The level set with `setLiquidLevel` is the level of all liquid together. At the dynamic start, oil and
  water share that volume in the same ratio as in the feed.
- The liquid outlet takes oil and water in proportion to the moles of each in the vessel, as in the steady
  state calculation. The vessel does not model a water layer that drains first. Use `ThreePhaseSeparator`
  for separate oil and water outlets, an interface level or a separate start volume for each liquid.

### Which volume the level is based on

The dynamic level of `Separator` and `ThreePhaseSeparator` uses the phase volumes of the equation of state,
`getPhase(i).getVolume("m3")`. The VU flash fills the vessel with the same volumes, so gas and liquid always add
up to the vessel volume. The reported density, `getPhase(i).getPhysicalProperties().getDensity()`, has a volume
correction for liquids and gives a smaller liquid volume.

Example with SRK at 60 bara and 30 °C, n-heptane-rich oil in a vertical vessel of 2 m by 4 m at level 0.2:

| Basis | Oil density, kg/m3 | Oil volume, m3 | Level |
| --- | ---: | ---: | ---: |
| Equation of state (reported level) | 545 | 2.51 | 0.200 |
| Volume-corrected density | 616 | 2.22 | 0.177 |

The mass balance is not affected. To compare the level with a measured level, calculate the liquid volume as
phase mass divided by the reported density, and pass it to `levelFromVolume`, which gives the height in m.

### Independent initial oil and aqueous inventories

By default, `ThreePhaseSeparator.initializeTransientCalculation()` divides the
selected total liquid volume between oil and water in proportion to their steady
equilibrium phase volume rates. Both liquid phases therefore start with the same
hydraulic residence time. A mechanical-design interface height alone does not
replace those dynamic component inventories.

For a known initial oil/water pad, select both volumes before transient
initialization:

```java
separator.setInternalDiameter(3.6);       // m
separator.setSeparatorLength(14.0);       // m
separator.run();                         // solve the steady throughput first
separator.setCalculateSteadyState(false);
separator.setInitialLiquidPhaseVolumes(45.0, 33.0); // oil, aqueous; m3
separator.initializeTransientCalculation();
```

The gas volume is the remaining cylindrical vessel volume. The initial inventory
uses the equilibrium phase compositions and EOS phase volumes at the solved
pressure and temperature. For component $i$, it forms

$$n_{i,0}=\sum_{p\in\{gas,oil,aqueous\}}
\frac{V_{p,0}}{\dot V_{p,feed}}\dot n_{i,p,feed}.$$

Here the feed terms are the solved throughput system's phase quantities. Use
those same phase volumes to calculate $\tau_p=V_{p,0}/\dot V_{p,feed}$;
independently flashed outlet-stream volumetric rates use a different basis.
The common pressure/temperature flash then establishes the initial equilibrium
inventory. All subsequent steps retain the existing component and internal-energy
balances and global equilibrium VU flash. The selected pad volumes are initial
conditions; they do not hold the liquid levels fixed during the trajectory.

Both inputs must be finite and nonnegative. A zero pad is allowed. Their sum must
leave the existing minimum gas space, and a positive pad requires that phase in
the solved feed. Only horizontal and vertical cylindrical vessels with one phase
of each present gas/oil/aqueous type are covered. Invalid explicit initialization
restores the previous vessel, outlets and initialization state and throws an
actionable exception. After correcting the configuration, initialization may be
retried. `clearInitialLiquidPhaseVolumes()` restores the original allocation
before initialization; selecting or clearing pad volumes after initialization is
rejected to prevent an implicit inventory replacement.

`getInitialOilVolumeM3()` and `getInitialAqueousVolumeM3()` return the selected
values, or `null` for the default. The selection participates in serialization
and transient snapshots. Existing serialized objects without these fields retain
the default allocation.

### Component-aware adaptive error state

`SeparatorTransientErrorStateProvider` supplies read-only numerical state for an
initialized concrete `Separator` or `ThreePhaseSeparator`. It includes every
component's total and gas/oil/aqueous inventory, phase volumes, internal energy,
pressure, temperature, geometry volumes, outlet component/phase molar rates,
outlet enthalpy rates and three-phase outlet flow fractions. Expected absent
phases/components remain in the vector at zero; unexpected component identities
or phase families are rejected.

The caller supplies a positive absolute tolerance for each of eight units and
one nonnegative relative tolerance. This example uses the explicit scales from
the MEG refinement regression; each engineering study must select and validate
its own scales:

```java
java.util.Map<String, Double> scales = new java.util.LinkedHashMap<>();
scales.put("mol", 0.05);
scales.put("mol/s", 1.0e-5);
scales.put("m3", 1.0e-4);
scales.put("J", 1000.0);
scales.put("W", 100.0);
scales.put("Pa", 10.0);
scales.put("K", 1.0e-3);
scales.put("1", 1.0e-5);
SeparatorTransientErrorStateProvider provider =
    new SeparatorTransientErrorStateProvider(separator, scales, 1.0e-4);
TransientErrorStateBinding separatorBinding = provider.asBinding();
```

Add that binding to the existing three-argument
`process.runTransientAdaptive(requestedDt, parentId, options)` policy. Every
other participant, including feed streams, valves and attached controllers,
still needs its own complete numerical provider. The provider changes no flash,
timestep or automatic subdivision setting. The coordinator may accept less than
the requested interval; advance scenario bookkeeping using its accepted duration.
See the [numerical acceptance contract](../dynamic-capability-contract.md#opt-in-numerical-adaptive-acceptance)
for rejection, rollback, event timing and cost.

Pressure and level agreement alone cannot qualify composition transport.
`ThreePhaseSeparatorMegAdaptiveTest` uses the six-unit CPA feed/valve/vessel case
from [Colab issue 581](https://github.com/EvenSol/NeqSim-Colab/issues/581), with
45 m3 oil and 33 m3 aqueous initial volumes. It compares a 1-to-500 kg/h MEG step
at constant total mass flow, both with and without an upstream pressure step,
against independently advanced 0.25 and 0.125 s references. Outlet breakthrough
and recovery use common 0/20/40/60 s sampling, so integration-grid differences do
not masquerade as a transport improvement. The regression records accepted and
rejected steps and measured runtime; adaptive speedup is not assumed.

The bounded local run completed all composition-only comparisons. Its 0.25 and
0.125 s outlet MEG results differed by 0.00760%. Against the 0.125 s reference,
the 20 s coarse result was 1.22863% high; numerical adaptive stepping was
0.11166% high in outlet flow and 0.10294% high in common-grid recovery. The latter
accepted 16 intervals and rejected two trials. The original automatic
subdivision gave a 0.04309% outlet-flow difference with 72 internal substeps.
These are accuracy/cost observations for this fixture and these explicit scales.

The pressure-step fixed references also completed: 43.304111 kg/h at 0.25 s and
43.300581 kg/h at 0.125 s, compared with 43.940203 kg/h for the 20 s coarse run.
The local adaptive pressure trajectory remained incomplete at its bounded run
limit; its accuracy and runtime are **not qualified by these results**. The full
slow regression remains enabled for CI, and
[qualification issue 6175](https://github.com/equinor/neqsim/issues/6175) stays
open for the outstanding pressure-adaptive and physical-domain evidence.

The inventory tests independently check component and energy balances, empty and
tiny initial pads, vertical geometry, serialization, and rejected-step rollback.
These cases cover an equilibrium CPA MEG transport model. Finite-rate interphase
mass transfer, non-equilibrium phase compartments, severe drainage, reversed
flow, other thermodynamic models and whole-plant adaptive coverage require their
own physical and refinement evidence.

---

## Separation Efficiency

For basic efficiency controls:

```java
// Set droplet removal efficiency
separator.setGasCarryUnderFraction(0.001);  // 0.1% liquid in gas
separator.setLiquidCarryOverFraction(0.0001); // 0.01% gas in liquid
```

For detailed phase-to-phase entrainment specification, see the [Entrainment](#entrainment) section above.

---

## Free mercury accumulation

A separator can hold back mercury that its gas, oil and aqueous phases cannot dissolve:

```java
separator.setFreeMercuryAccumulation(true);
process.run();
double gramPerDay = separator.getFreeMercuryAccumulationRate("g/day");
String state = separator.getFreeMercuryState(); // "none", "liquid" or "solid"
```

The outlets then leave saturated with mercury, and the held back amount is included in
`getMassBalance(unit)`. The option is off by default; a separator then does no mercury calculation and its
results and speed are unchanged. It applies to steady-state calculations of `Separator`, `GasScrubber`,
`TwoPhaseSeparator`, `ThreePhaseSeparator` and `ThreePhaseGasScrubber`. See
[Mercury distribution studies](../mercury-distribution-study.md).

---

## Example: HP/LP Separation Train

```java
// HP Separator at 50 bar
Separator hpSep = new Separator("HP Sep", feedStream);
process.add(hpSep);

// Letdown valve
ThrottlingValve lpValve = new ThrottlingValve("LP Valve", hpSep.getLiquidOutStream());
lpValve.setOutletPressure(5.0, "bara");
process.add(lpValve);

// LP Separator at 5 bar
Separator lpSep = new Separator("LP Sep", lpValve.getOutletStream());
process.add(lpSep);

// Run process
process.run();

// Total gas production
double hpGas = hpSep.getGasOutStream().getFlowRate("MSm3/day");
double lpGas = lpSep.getGasOutStream().getFlowRate("MSm3/day");
double totalGas = hpGas + lpGas;
```

---

## Gas Load Factor (K-Factor)

The gas load factor (Souders-Brown coefficient) is used for separator sizing and capacity analysis:

```java
// Get current gas load factor
double kFactor = separator.getGasLoadFactor();

// Set design K-factor for sizing
separator.setDesignGasLoadFactor(0.10);  // Typical for horizontal separator
separator.setDesignGasLoadFactor(0.07);  // Typical for vertical scrubber
```

### Operating height and design area

On a horizontal vessel, `setLiquidLevel(0.7)` places the liquid surface at 70% of the
diameter. Gas flows through the circular segment above it (about 25.2% of the section).
The gas load, allowable flow, capacity assessment and superficial velocity use that area.
Without an explicit height, the design **area fraction** still sets the available gas
area. A vertical vessel uses its full cross-section. Sizing inputs remain unchanged.

For a horizontal three-phase vessel the operating height replaces NLL in oil retention.
The normal interface (NIL) stays fixed unless the liquid surface drops below it. Water
then occupies all remaining liquid, with zero oil holdup. Both calculations use the
effective liquid length. With only one liquid present it occupies the entire liquid
segment. These are steady rating calculations, not a dynamic interface prediction.

`calcKValueAtHLL()` continues to evaluate the separate high-level design case. The
`gasLoadFactor` and `kValue` constraints can still have different limits. Compare
the actual K values at the same height before comparing utilisation percentages.

### Dry Gas Handling

For dry gas or single-phase systems (e.g., gas scrubbers with no liquid), the gas load factor calculation uses a default liquid density of **1000 kg/m³**. This allows capacity calculations to work correctly even when no liquid phase is present:

```java
// Dry gas scrubber - liquid density defaults to 1000 kg/m3
GasScrubber scrubber = new GasScrubber("Inlet Scrubber", dryGasStream);
scrubber.run();
double kFactor = scrubber.getGasLoadFactor();  // Uses 1000 kg/m3 for liquid reference
```

---

## Auto-Sizing

Separators implement the `AutoSizeable` interface for automatic sizing based on flow conditions:

```java
// Auto-size with 20% safety factor (default)
separator.autoSize();

// Auto-size with custom safety factor
separator.autoSize(1.3);  // 30% margin

// Auto-size per company standards
separator.autoSize("Equinor", "TR2000");

// Get sizing report
System.out.println(separator.getSizingReport());
System.out.println(separator.getSizingReportJson());
```

---

## Constraint Utilization and Bottleneck Analysis

Constraints integrate with NeqSim's bottleneck analysis framework for capacity assessment.

### Utilization Calculation

Each constraint calculates utilization as a percentage of its limit:

```java
separator.run();

// Get constraint utilizations
Map<StandardConstraintType, CapacityConstraint> constraints = separator.getConstraints();

for (Map.Entry<StandardConstraintType, CapacityConstraint> entry : constraints.entrySet()) {
    CapacityConstraint c = entry.getValue();
    if (c.isEnabled()) {
        System.out.printf("%s: %.1f%% utilization%n",
            entry.getKey(), c.getUtilizationPercentage());
    }
}

// Example output:
// SEPARATOR_K_VALUE: 78.5% utilization
// SEPARATOR_DROPLET_CUTSIZE: 92.3% utilization
// SEPARATOR_INLET_MOMENTUM: 45.2% utilization
// SEPARATOR_OIL_RETENTION_TIME: 110.5% utilization (over limit!)
// SEPARATOR_WATER_RETENTION_TIME: 85.0% utilization
```

### Identifying Bottlenecks

```java
// Find limiting constraint
StandardConstraintType bottleneck = null;
double maxUtilization = 0;

for (Map.Entry<StandardConstraintType, CapacityConstraint> entry :
        separator.getConstraints().entrySet()) {
    CapacityConstraint c = entry.getValue();
    if (c.isEnabled() && c.getUtilizationPercentage() > maxUtilization) {
        maxUtilization = c.getUtilizationPercentage();
        bottleneck = entry.getKey();
    }
}

System.out.println("Bottleneck: " + bottleneck + " at " + maxUtilization + "%");
```

---

## JSON Output with Performance Metrics

The `SeparatorResponse` class provides comprehensive JSON output including performance metrics:

```java
// Get JSON report
String json = separator.toJson();
```

Example JSON output:

```json
{
  "name": "HP Separator",
  "type": "Separator",
  "internalDiameter_m": 2.5,
  "length_m": 10.0,
  "pressure_bara": 50.0,
  "temperature_C": 45.0,
  "gasFlowRate_Sm3_hr": 150000.0,
  "liquidFlowRate_m3_hr": 25.0,
  "performanceMetrics": {
    "kValue_m_s": 0.098,
    "kValueLimit_m_s": 0.15,
    "kValueWithinLimit": true,
    "dropletCutSize_um": 125.3,
    "dropletCutSizeLimit_um": 150.0,
    "dropletCutSizeWithinLimit": true,
    "inletMomentum_Pa": 8500.0,
    "inletMomentumLimit_Pa": 16000.0,
    "inletMomentumWithinLimit": true,
    "oilRetentionTime_min": 4.2,
    "minOilRetentionTime_min": 3.0,
    "oilRetentionTimeOk": true,
    "waterRetentionTime_min": 3.8,
    "minWaterRetentionTime_min": 3.0,
    "waterRetentionTimeOk": true,
    "allConstraintsMet": true
  }
}
```

---

## Design Standards Reference

### Equinor TR3500 Requirements

| Parameter        | Requirement | Description              |
| ---------------- | ----------- | ------------------------ |
| K-value          | ≤ 0.15 m/s  | Souders-Brown at HLL     |
| Droplet cut size | ≤ 150 µm    | At HLL conditions        |
| Inlet momentum   | ≤ 16,000 Pa | For revamp assessment    |
| Retention time   | ≥ 3 min     | For oil and water phases |

### API 12J Guidelines

| Parameter        | Requirement | Description                        |
| ---------------- | ----------- | ---------------------------------- |
| K-value          | ≤ 0.107 m/s | More conservative for oilfield use |
| Liquid retention | ≥ 3 min     | Oil and water phases               |
| L/D ratio        | 3:1 to 5:1  | Horizontal separator design        |

### Application by Equipment Type

| Equipment             | Primary Constraints       | Secondary Constraints |
| --------------------- | ------------------------- | --------------------- |
| Two-Phase Separator   | K-value, Oil RT           | Droplet, Momentum     |
| Three-Phase Separator | K-value, Oil RT, Water RT | Droplet, Momentum     |
| Gas Scrubber          | K-value only              | -                     |
| Inlet Separator       | K-value, Momentum         | -                     |
| Test Separator        | Oil RT, Water RT          | K-value               |

---

## Complete Example: Separator Design and Constraint Check

```java
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign;
import neqsim.thermo.system.SystemSrkEos;

// Create feed
SystemSrkEos fluid = new SystemSrkEos(273.15 + 45, 50.0);
fluid.addComponent("methane", 100.0);
fluid.addComponent("n-heptane", 30.0);
fluid.addComponent("water", 10.0);
fluid.setMixingRule("classic");
fluid.setMultiPhaseCheck(true);

Stream feed = new Stream("Feed", fluid);
feed.setFlowRate(100000, "kg/hr");
feed.run();

// Create separator with pre-designed dimensions
ThreePhaseSeparator separator = new ThreePhaseSeparator("Production Sep", feed);
separator.setInternalDiameter(2.5);
separator.setSeparatorLength(10.0);
SeparatorMechanicalDesign design = separator.getMechanicalDesign();
design.setFromExistingDesign(
    2.5, 10.0, 0.025, 8.0, 9.0, 0.50, 0.45, 0.35, 0.30);

// Apply Equinor TR3500 constraints
separator.useEquinorConstraints();

// Customize retention time for heavy crude
separator.setMinOilRetentionTime(5.0);  // 5 min for emulsion
separator.setMinWaterRetentionTime(5.0);

// Run simulation
separator.run();

// Check performance
System.out.println("=== Separator Performance ===");
System.out.printf("K-value: %.3f m/s (limit: %.3f) - %s%n",
    separator.calcKValueAtHLL(),
    separator.getKValueLimit(),
    separator.isKValueWithinLimit() ? "OK" : "EXCEEDED");

System.out.printf("Droplet cut size: %.1f µm (limit: %.1f) - %s%n",
    separator.calcDropletCutSizeAtHLL(),
    separator.getDropletCutSizeLimit(),
    separator.isDropletCutSizeWithinLimit() ? "OK" : "EXCEEDED");

System.out.printf("Inlet momentum: %.0f Pa (limit: %.0f) - %s%n",
    separator.calcInletMomentumFlux(),
    separator.getInletMomentumLimit(),
    separator.isInletMomentumWithinLimit() ? "OK" : "EXCEEDED");

System.out.printf("Oil retention: %.1f min (min: %.1f) - %s%n",
    separator.calcOilRetentionTime(),
    separator.getMinOilRetentionTime(),
    separator.isOilRetentionTimeAboveMinimum() ? "OK" : "INSUFFICIENT");

System.out.printf("Water retention: %.1f min (min: %.1f) - %s%n",
    separator.calcWaterRetentionTime(),
    separator.getMinWaterRetentionTime(),
    separator.isWaterRetentionTimeAboveMinimum() ? "OK" : "INSUFFICIENT");

System.out.println("\nAll constraints met: " + separator.isWithinAllLimits());

// Get full JSON report
System.out.println("\n" + separator.toJson());
```

---

## Entrainment Performance in Mechanical Design

When [detailed entrainment calculation](separator-entrainment-modeling.md) is enabled,
the mechanical design output (`calcDesign()` / `toJson()`) automatically includes
entrainment performance data alongside the vessel sizing results:

```java
separator.setDetailedEntrainmentCalculation(true);
separator.run();

SeparatorMechanicalDesign design =
    (SeparatorMechanicalDesign) separator.getMechanicalDesign();
design.calcDesign();

// Entrainment data is now part of the JSON report
double efficiency = design.getOverallGasLiquidEfficiency();
double oilCarryover = design.getOilInGasFraction();
boolean flooded = design.isMistEliminatorFlooded();
String json = design.toJson();  // includes vessel sizing + entrainment
```

The JSON output will include entrainment fractions (oil-in-gas, gas-in-oil, etc.),
separation efficiency, K-factor utilization, mist eliminator flooding status,
and calibration factors if calibration has been applied. See the
[Mechanical Design Integration](separator-entrainment-modeling.md#mechanical-design-integration)
section for full details.

---

## Separation Efficiency Report (K-Factor Operating Windows)

`SeparatorMechanicalDesign.calculateSeparationEfficiency()` produces a
`SeparatorEfficiencyReport` that assesses the **complete** separator or scrubber
based on how its internals are configured. It combines the physics-based
entrainment and carry-under fractions (from the
[enhanced entrainment model](separator-entrainment-modeling.md)) with a
per-internal Souders-Brown **K-factor operating-window** check. It works for both
two-phase (gas-liquid) and three-phase (gas-oil-water) separators, and
`GasScrubberMechanicalDesign` inherits it.

Each demisting internal (mist mat, vane pack, cyclone deck) has a recommended
operating band expressed as a K-factor window $[K_{min}, K_{max}]$ where

$$
K = v_{gas}\sqrt{\frac{\rho_G}{\rho_L - \rho_G}}
$$

The limits are sourced from the internals database
(`resources/designdata/SeparatorInternals.csv`, columns `MinKFactor_m_s` /
`MaxKFactor_m_s`, based on open literature: Brunazzi & Paglianti 1998, Phillips &
Listak 1996, Hoffmann & Stein 2008, GPSA Engineering Data Book).

| Region | Status | Physical meaning |
| ------ | ------ | ---------------- |
| $K < K_{min}$ | `BELOW_MIN_TURNDOWN` | Below the effective turndown limit — too little inertial capture / poor film drainage, small droplets slip through |
| $K_{min} \le K \le K_{max}$ | `IN_RANGE` | Good performance band — internal operates at its rated grade efficiency |
| $K > K_{max}$ | `ABOVE_MAX_FLOODING` | Above capacity — flooding and re-entrainment off the element face |

### Read-only assessment and the run-time toggle

The report is **read-only**: it never changes what `run()` does. Whether the
physics entrainment / carry-under model is *applied* during `run()` is a separate,
opt-in switch. The default behaviour is unchanged — no entrainment, or the
fractions you set manually via `setEntrainment(...)`.

| Method | Effect |
| ------ | ------ |
| `calculateSeparationEfficiency()` | Read-only report; does not alter `run()` |
| `setEfficiencyModelEnabled(true)` | Apply physics entrainment/carry-under during `run()` (delegates to `setDetailedEntrainmentCalculation(true)`) |
| `setEfficiencyModelEnabled(false)` | Back to no-entrainment / manual `setEntrainment(...)` (default) |
| `setDemisterType(String)` | `"wire_mesh"`, `"vane_pack"`, `"cyclone"` |
| `setDemisterSubType(String)` | Database sub-type, e.g. `"High Efficiency"` |

### Example — two-phase separator

```java
Separator sep = new Separator("scrubber", feed);
sep.run();

SeparatorMechanicalDesign design =
    (SeparatorMechanicalDesign) sep.getMechanicalDesign();
design.calcDesign();
design.setDesign();                            // push sized diameter to the separator

design.setDemisterType("wire_mesh");
design.setDemisterSubType("High Efficiency");

SeparatorEfficiencyReport report = design.calculateSeparationEfficiency();
System.out.println("Operating K:       " + report.getOperatingKFactor() + " m/s");
System.out.println("Gas-liquid eff.:   " + report.getOverallGasLiquidEfficiency());
System.out.println("Verdict:           " + report.getVerdict());

for (InternalOperatingWindow w : report.getWindows()) {
  System.out.printf("  %-16s %s  (K %.3f in [%.3f, %.3f], util %.2f)%n",
      w.getName(), w.getStatus(), w.getOperatingKFactor(),
      w.getMinKFactor(), w.getMaxKFactor(), w.getUtilization());
}

System.out.println(report.toJson());
```

### Example — three-phase separator with the model applied at run time

```java
ThreePhaseSeparator sep = new ThreePhaseSeparator("1st stage", feed);
sep.run();

SeparatorMechanicalDesign design =
    (SeparatorMechanicalDesign) sep.getMechanicalDesign();
design.calcDesign();
design.setDesign();

// Turn ON the physics entrainment/carry-under model so run() applies it
design.setEfficiencyModelEnabled(true);
sep.run();   // gas/oil/water outlets now reflect the computed carry-over

SeparatorEfficiencyReport report = design.calculateSeparationEfficiency();
// Three-phase report also carries liquid-liquid fractions:
double waterInOil = report.getWaterInOilFraction();  // BS&W in oil
double oilInWater = report.getOilInWaterFraction();  // oil in produced water
```

### Report contents

The `SeparatorEfficiencyReport` (and its `toJson()`) exposes:

- `operatingKFactor` and `designKFactor` [m/s]
- `overallGasLiquidEfficiency` [0-1]
- entrainment / carry-under fractions: oil-in-gas, water-in-gas, gas-in-oil,
  gas-in-water, and (three-phase) oil-in-water, water-in-oil
- `mistEliminatorFlooded` flag
- a per-internal `InternalOperatingWindow` list (min/max/operating K,
  utilization, turndown ratio, status, rated efficiency, literature reference)
- `verdict`: `GOOD_PERFORMANCE`, `BELOW_TURNDOWN`, `FLOODING_RISK`,
  `MARGINAL_EFFICIENCY`, or `UNKNOWN`

> **Note:** Run and size the separator (`calcDesign()` / `setDesign()`) before
> calling `calculateSeparationEfficiency()` so a representative operating K-factor
> is available; otherwise the operating K is reported as zero with an explanatory
> note.

See the worked notebook
[SeparatorEfficiency_GasScrubber_ThreePhase.ipynb](https://github.com/equinor/neqsim/blob/master/docs/examples/SeparatorEfficiency_GasScrubber_ThreePhase.ipynb)
for a full two-phase gas-scrubber and three-phase separator walkthrough with
figures.

---

## Gas Scrubber Mechanical Design and Conformity Checking

A `GasScrubber` has a dedicated `GasScrubberMechanicalDesign` that exposes the
physical internals (inlet device, primary mesh pad, demisting cyclones,
vane pack, drain pipe, level alarms). After running the process, a
**TR3500 conformity check** can be run to evaluate the equipment against
the Equinor TR3500 rule set — this is the recommended workflow for checking
an installed scrubber against the vendor design basis.

### The TR3500 rule set

`TR3500RuleSet` evaluates five checks with **fixed** limits — do not modify
these unless you are defining a new rule set:

| Check                 | Limit           | Units | Description                                |
| --------------------- | --------------- | ----- | ------------------------------------------ |
| `k-factor`            | 0.15            | m/s   | Vessel gas-load factor (Souders–Brown)     |
| `inlet-momentum`      | 15 000          | Pa    | Inlet nozzle ρv²                           |
| `mesh-k-value`        | 0.27            | m/s   | K-value at the demister mesh cross-section |
| `drainage-head`       | vessel-specific | mm    | Required vs available drainage height      |
| `cyclone-dp-to-drain` | 50              | mbar  | Cyclone ΔP from inlet to drain chamber     |

Each check returns a `ConformityResult` with status `PASS`, `WARNING` (≥ 90 %
of limit), or `FAIL` (over limit).

### Workflow

```java
// 1. Create the scrubber and attach the feed stream
GasScrubber scrubber = new GasScrubber("25-VA301", feed);
scrubber.setInternalDiameter(2.900);          // from GA drawing
scrubber.setSeparatorLength(4.230);
scrubber.setOrientation("vertical");

// 2. Initialise the mechanical design (configure internals on the design, NOT on the scrubber)
scrubber.initMechanicalDesign();
GasScrubberMechanicalDesign d =
    (GasScrubberMechanicalDesign) scrubber.getMechanicalDesign();

// 3. Physical geometry
d.setMaxOperationPressure(100.0);
d.setInletNozzleID((762.0 - 2 * 62.75) / 1000.0);   // 30" OD, 62.75 mm wall → ID
d.setInletDevice("schoepentoeter");
d.setMeshPad(Math.PI / 4.0 * 2.9 * 2.9, 250.0);     // area [m²], thickness [mm]
d.setDemistingCyclones(256, 0.110, 3.287, 0.943);    // n, ID [m], deck elev [m], length [m]
d.setDrainPipeDiameterM(8 * 25.4 / 1000.0);
d.setLaHHElevationM(0.930);
d.setLaHElevationM(0.830);

// 4. Choose a rule set and run the conformity check after the process is solved
d.setConformityRules("TR3500");
process.run();
ConformityReport rep = d.checkConformity();

System.out.println(rep.toTextReport());
for (ConformityResult r : rep.getResults()) {
    System.out.printf("%s: %.4g  limit=%.4g  %s%n",
        r.getCheckName(), r.getActualValue(), r.getLimitValue(), r.getStatus());
}
```

### Python equivalent

```python
from neqsim import jneqsim as js

scrubber = js.process.equipment.separator.GasScrubber("25-VA301", feed)
scrubber.setInternalDiameter(2.900)
scrubber.setSeparatorLength(4.230)
scrubber.initMechanicalDesign()
d = scrubber.getMechanicalDesign()
d.setInletNozzleID(0.6365)
d.setMeshPad(6.605, 250.0)
d.setDemistingCyclones(256, 0.110, 3.287, 0.943)
d.setConformityRules("TR3500")
process.run()
report = d.checkConformity()
for r in report.getResults():
    print(r.getCheckName(), float(r.getActualValue()),
          float(r.getLimitValue()), r.getStatus())
```

### Running conformity at multiple operating points

The mechanical design is **fixed per vessel** — only the feed state changes
between cases. This makes multi-case screening efficient (build the design
once, loop over T / P / flow):

```java
d.setConformityRules("TR3500");
for (OperatingCase c : cases) {
    feed.setTemperature(c.tCelsius, "C");
    feed.setPressure(c.pBara, "bara");
    feed.setFlowRate(c.massKgHr, "kg/hr");
    process.run();
    ConformityReport r = d.checkConformity();
    // record r.getResults() — each ConformityResult exposes
    // getCheckName(), getActualValue(), getLimitValue(), getStatus()
}
```

See the Kollsnes reference task under `task_solve/` for an end-to-end
example that runs 33 (scrubber × operating case) combinations through this
workflow and emits a 9-table performance report — one table per scrubber
per train — matching the format of the standard Sulzer
`Scrubber calculations Rev02_SNA` spreadsheet.

### Important constraints when using the scrubber API

- **Always** initialise the mechanical design via `scrubber.initMechanicalDesign()`
  before configuring internals. Calling setters before init will not persist.
- **Do not** try to set internals directly on the `GasScrubber` — they live on
  `GasScrubberMechanicalDesign`. Geometry (`ID`, `TTL`, orientation) is on the
  scrubber itself because it's shared with the flow solver.
- **Never modify the TR3500 limits** (K = 0.15, ρv² = 15 000 Pa, mesh-K = 0.27).
  Define a new `ConformityRuleSet` subclass if you need a different basis
  (e.g. a vendor-swirldeck-relaxed rule set).
- Re-run `process.run()` between each `feed.set…` call; `checkConformity()`
  reads values from the current fluid state, not from cached inputs.

---

## Constraint provenance: where a limit comes from

Every `CapacityConstraint` carries two independent descriptors, and it is worth
keeping them apart when reading a capacity report:

| Descriptor | Question it answers | Type |
|------------|---------------------|------|
| `ConstraintSeverity` | How is a violation handled? | `CRITICAL`, `HARD`, `SOFT`, `ADVISORY` |
| `ConstraintSource`   | What authority backs the number? | `CONFORMITY_STANDARD`, `VENDOR_DATASHEET`, `PROCESS_EMPIRICAL`, `USER_RULE`, `AUTO_SIZE`, `DEFAULT` |

A vendor surge limit and a company K-factor may both be `HARD`, but they are not
renegotiable on the same terms — the first is a machine limit, the second is a
policy choice. Recording the source lets a report say *why* a limit binds.

```java
constraint.setSource(CapacityConstraint.ConstraintSource.CONFORMITY_STANDARD, "API 12J");
constraint.getSource();           // CONFORMITY_STANDARD
constraint.getSourceReference();  // "API 12J"
```

`ConstraintSource` is distinct from the free-text `dataSource`. The data source
records *which part of the model* supplied the number (`"equipment"`,
`"mechanicalDesign"`, `"installed_capacity_table"`); the constraint source
classifies the underlying authority. Both are emitted per constraint in the
`getUtilizationSnapshot()` JSON.

### Hard, binding constraints from empirical observations

The constraint that actually limits production on many field cases is not a
standard's K-factor; it is an empirical relationship between an operating
variable (gas rate, suction pressure) and a downstream consequence — typically
liquid carry-over from the last scrubber accumulating in the suction drum of a
compressor or expander downstream.

`EmpiricalCarryOverConstraint` packages this pattern as a piecewise-linear
correlation calibrated against measured points, for example suction-drum level
instrumentation:

```java
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.EmpiricalCarryOverConstraint;

double[] gasRate   = {2.0, 3.0, 4.5, 5.5};   // Am3/s at the scrubber gas outlet
double[] carryOver = {0.0, 0.5, 3.0, 12.0};  // kg/h observed downstream
double maxCarry = 5.0;                       // kg/h, the binding limit

EmpiricalCarryOverConstraint co = EmpiricalCarryOverConstraint.fromObservations(
    "carryOver", "kg/h",
    () -> scrubber.getThermoSystem().getPhase(0).getFlowRate("m3/sec"),
    gasRate, carryOver, maxCarry);
co.setSourceReference("Suction drum level instrument, May-Aug 2025");
scrubber.addCapacityConstraint(co);
```

The `xPoints` and `yPoints` arrays carry no implied units. The driver supplier
must return the operating variable in the unit of `xPoints`, and `yPoints` and
`maxAllowable` must share the unit passed as the constraint unit.

Behaviour:

- Created as a `HARD` constraint with severity `HARD` and source
  `PROCESS_EMPIRICAL`, so exceeding the allowable carry-over shows up both in
  `isViolated()` and in `isHardLimitExceeded()`, and therefore in the plant-wide
  `anyHardLimitExceeded` feasibility gate.
- Below the lowest calibration point the value clamps to the first observation.
  Above the highest, the slope of the last segment is extrapolated, which keeps
  the correlation conservative outside the calibrated envelope.
- It is an ordinary `CapacityConstraint`, so it participates in bottleneck
  detection, the utilization snapshot, and the production optimiser.

Because it extrapolates, a value far above the calibration range is an
engineering judgement, not a measurement. Keep the calibration envelope in
`getSourceReference()` so a reader can see where the data ends.

### Choosing what is binding

A reasonable default for a gas-export train:

| Layer | Source | Severity | Effect on optimiser |
|-------|--------|----------|---------------------|
| Standard K-factor  | `CONFORMITY_STANDARD` | `SOFT`     | Reported, does not block |
| Standard inlet ρv² | `CONFORMITY_STANDARD` | `SOFT`     | Reported, does not block |
| Drainage head %    | `CONFORMITY_STANDARD` | `SOFT`     | Reported, does not block |
| Carry-over kg/h    | `PROCESS_EMPIRICAL`   | `HARD`     | **Binds capacity** |
| Compressor surge   | `VENDOR_DATASHEET`    | `CRITICAL` | Stops optimisation immediately |

This separation lets you produce a single capacity report that shows both *what
limits production today* — the empirical and vendor constraints — and *what
would limit production if conformity were enforced* — the standards-driven
constraints.

---

## Related Documentation

- [Process Package](../) - Package overview
- [Streams](streams) - Stream handling
- [Enhanced Entrainment Modeling](separator-entrainment-modeling.md) - Physics-based performance calculation
- [Design Framework](../DESIGN_FRAMEWORK) - Auto-sizing and design specifications
- [Bottleneck Analysis](../../wiki/bottleneck_analysis) - Capacity utilization

## Raw constraint values and design basis

The `CapacityConstraint` objects returned by `getCapacityConstraints()` expose the
operating value and the limit separately from utilization. For `gasLoadFactor`
and `kValue`, both quantities are in m/s; `inletMomentum` is in Pa. Retention
requirements are in minutes and use minimum/current utilization, so shorter
retention increases utilization.

| API | Meaning |
| --- | --- |
| `getRawValue()` | Current operating value, alias of `getCurrentValue()` |
| `getDesignLimit()` | Value used to normalize utilization, including minimum requirements |
| `getUnit()` | Unit shared by the operating value and limit |
| `getBasis()` | `default`, `custom`, `datasheet`, `autoSize`, `standard`, or `empirical` |
| `getSourceReference()` | Explicit source document or other reference, when supplied |

Built-in separator limits carry a `default` basis, not vessel datasheet evidence.
Calling a separator limit setter marks the affected constraint `custom`.
An actual datasheet limit must be assigned together with
`setSource(ConstraintSource.VENDOR_DATASHEET, reference)`; the enum is nested in
`CapacityConstraint`. Assigning a number alone never implies a datasheet basis.
The gas-load constraint derived by `autoSize()` carries `autoSize` provenance.
Serialization retains assigned limits, enabled flags and source metadata while
rebinding built-in value suppliers to the restored vessel.

The existing constraint enablement defaults are unchanged. The raw values remain
available for ranking while disabled; a capacity check requires appropriate geometry,
phase-property validity and a qualified design basis. `SeparatorConstraintBasisTest`
verifies the default values, custom minimum direction and datasheet serialization.
