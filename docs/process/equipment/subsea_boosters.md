---
title: Subsea Boosters
description: Documentation for subsea booster pump and compressor equipment in NeqSim.
---

Documentation for subsea booster pump and compressor equipment in NeqSim.

## Table of Contents
- [Overview](#overview)
- [SubseaBooster Class](#subseabooster-class)
- [Booster Types](#booster-types)
- [Pump Types](#pump-types)
- [Performance Modeling](#performance-modeling)
- [Usage Examples](#usage-examples)
- [Design Standards](#design-standards)
- [Related Documentation](#related-documentation)

---

## Overview

**Location:** `neqsim.process.equipment.subsea`

A subsea booster is a pump or compressor installed on the seabed to enhance production from subsea wells. The `SubseaBooster` class models:

- Multiphase pumping (gas-liquid mixtures)
- Single-phase liquid pumping
- Wet gas compression
- Dry gas compression (after subsea separation)
- Long-distance tieback enabling

| Class | Description |
|-------|-------------|
| `SubseaBooster` | Subsea pump/compressor unit |
| `SubseaBoosterMechanicalDesign` | Mechanical design calculations |

---

## SubseaBooster Class

### Class Hierarchy

```
TwoPortEquipment
└── SubseaBooster
    ├── enum: BoosterType
    ├── enum: PumpType
    └── contains: Compressor or Pump
```

### Key Features

- **Multiple Booster Types**: Multiphase pump, liquid pump, wet/dry gas compressor
- **Rigorous Calculation**: Runs a NeqSim `Compressor` or `Pump` for outlet state and power
- **Pressure Settings**: Outlet pressure, pressure ratio or differential pressure
- **Mechanical Design**: Motor size, pressure containment, weight and cost

Performance curves, slug tolerance and speed control are not part of `SubseaBooster`. Use a `Compressor` or
`Pump` with a chart when they are needed. Pump type, compressor type, stages and speed are information for the
mechanical design. They do not change outlet state or shaft power.

### Constructor

```java
import neqsim.process.equipment.subsea.SubseaBooster;

// Create subsea booster
SubseaBooster booster = new SubseaBooster("Subsea Booster", wellStream);
booster.setBoosterType(SubseaBooster.BoosterType.MULTIPHASE_PUMP);
booster.setPumpType(SubseaBooster.PumpType.HELICO_AXIAL);
booster.setWaterDepth(450.0);
booster.setOutletPressure(150.0);
```

---

## Booster Types

### BoosterType Enumeration

| Type | Description | Application |
|------|-------------|-------------|
| `MULTIPHASE_PUMP` | Handles gas-liquid mixture | Standard production |
| `LIQUID_PUMP` | Single-phase liquid only | After separation |
| `WET_GAS_COMPRESSOR` | Compressor with liquid tolerance | High GVF streams |
| `DRY_GAS_COMPRESSOR` | Compressor after separation | Subsea separation |
| `SEPARATOR_BOOSTER` | Combined separator + booster | Complex systems |

### Selecting Booster Type

```java
// Multiphase pump for well stream
booster.setBoosterType(SubseaBooster.BoosterType.MULTIPHASE_PUMP);

// Liquid pump after subsea separator
booster.setBoosterType(SubseaBooster.BoosterType.LIQUID_PUMP);

// Wet gas compressor for high GVF
booster.setBoosterType(SubseaBooster.BoosterType.WET_GAS_COMPRESSOR);
```

### Booster Type Selection Guide

| Stream GVF | Water Cut | Recommended Type |
|------------|-----------|------------------|
| 0-50% | Any | MULTIPHASE_PUMP |
| 50-90% | <30% | MULTIPHASE_PUMP |
| 50-90% | >30% | WET_GAS_COMPRESSOR |
| >90% | <5% | WET_GAS_COMPRESSOR |
| 100% gas | 0% | DRY_GAS_COMPRESSOR |
| 0% gas | Any | LIQUID_PUMP |

---

## Pump Types

### PumpType Enumeration

| Type | Description | Max GVF | ΔP Range |
|------|-------------|---------|----------|
| `HELICO_AXIAL` | Helico-axial multiphase | 95% | 50-150 bar |
| `TWIN_SCREW` | Twin-screw positive displacement | 100% | 20-80 bar |
| `COUNTER_ROTATING_AXIAL` | Counter-rotating design | 95% | 80-200 bar |
| `ESP` | Electrical submersible pump | 20% | 100-300 bar |
| `CENTRIFUGAL_SINGLE` | Single-stage centrifugal | 10% | 10-30 bar |
| `CENTRIFUGAL_MULTI` | Multi-stage centrifugal | 10% | 50-200 bar |

### Selecting Pump Type

```java
// Helico-axial for moderate GVF
booster.setPumpType(SubseaBooster.PumpType.HELICO_AXIAL);

// Twin-screw for high GVF or slugging
booster.setPumpType(SubseaBooster.PumpType.TWIN_SCREW);

// ESP for low GVF, high head
booster.setPumpType(SubseaBooster.PumpType.ESP);
```

---

## Performance Modeling

### Setting Operating Point

Give one of three pressure settings. If you give more than one, the last one decides.

```java
booster.setOutletPressure(180.0);        // bara
booster.setOutletPressure(179.0, "barg"); // or with a unit
booster.setPressureRatio(2.0);           // outlet pressure / inlet pressure
booster.setDifferentialPressure(80.0);   // bar, added to the inlet pressure
```

The ratio and the differential pressure refer to the pressure of the inlet stream, so the outlet pressure follows
when the inlet pressure changes. `getOutletPressure()`, `getPressureRatio()` and `getDifferentialPressure()` always
agree with each other. Without any setting the outlet pressure is 150 bara. In process JSON, the last property in the
list decides.

### How Outlet State and Power Are Calculated

| Booster type | Calculation | `setEfficiency` is |
|--------------|-------------|--------------------|
| `WET_GAS_COMPRESSOR`, `DRY_GAS_COMPRESSOR` | `Compressor`, polytropic | polytropic efficiency |
| `MULTIPHASE_PUMP`, `LIQUID_PUMP`, `SEPARATOR_BOOSTER` | `Pump`, isentropic, also with gas at the inlet | isentropic efficiency |

Outlet temperature and power come from the same energy balance: the shaft power equals the increase in enthalpy flow.
Motor and drive losses are not included.

```java
booster.setEfficiency(0.75);  // fraction, 0.75 for 75 %
booster.run();

double shaftPower = booster.getPower("MW");
```

`getPower` gives the result of the last run. `calculateRequiredPower()` gives the power in MW for the present settings,
and runs the machine first if the settings have changed. `ProcessSystem.getPower` includes boosters.

### Invalid Input

`run()` stops with an `IllegalArgumentException` when the outlet pressure is below the inlet pressure of a flowing
booster, or when the efficiency is not above 0 and at most 1.

---

## Usage Examples

### Example 1: Multiphase Pump for Production Boosting

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.subsea.SubseaBooster;

// Create well fluid
SystemSrkEos fluid = new SystemSrkEos(333.15, 80.0);
fluid.addComponent("methane", 60.0);
fluid.addComponent("ethane", 8.0);
fluid.addComponent("propane", 5.0);
fluid.addComponent("n-heptane", 25.0);
fluid.addComponent("water", 2.0);
fluid.setMixingRule("classic");

// Create manifold outlet stream
Stream manifoldStream = new Stream("Manifold Outlet", fluid);
manifoldStream.setFlowRate(80000.0, "kg/hr");
manifoldStream.setTemperature(60.0, "C");
manifoldStream.setPressure(80.0, "bara");
manifoldStream.run();

// Create multiphase booster
SubseaBooster booster = new SubseaBooster("Subsea Booster", manifoldStream);
booster.setBoosterType(SubseaBooster.BoosterType.MULTIPHASE_PUMP);
booster.setPumpType(SubseaBooster.PumpType.HELICO_AXIAL);
booster.setWaterDepth(500.0);
booster.setOutletPressure(150.0);  // Boost to 150 bara
booster.setEfficiency(0.72);

// Run booster
booster.run();

// Results
double outletPressure = booster.getOutletStream().getPressure("bara");
double outletTemperature = booster.getOutletStream().getTemperature("C");
double power = booster.getPower("MW");
double pressureIncrease = booster.getDifferentialPressure();  // 70 bar
```

### Example 2: Long-Distance Tieback with Boosting

```java
import neqsim.process.equipment.pipeline.AdiabaticPipe;

// Well stream at remote location
Stream wellStream = new Stream("Remote Well", fluid.clone());
wellStream.setFlowRate(30000.0, "kg/hr");
wellStream.setPressure(120.0, "bara");
wellStream.run();

// First pipeline segment (25 km to booster)
AdiabaticPipe pipe1 = new AdiabaticPipe("Flowline 1", wellStream);
pipe1.setLength(25000.0);
pipe1.setDiameter(0.254);  // 10"
pipe1.run();

// Subsea booster station
SubseaBooster midLineBooster = new SubseaBooster("Mid-Line Booster", pipe1.getOutletStream());
midLineBooster.setBoosterType(SubseaBooster.BoosterType.MULTIPHASE_PUMP);
midLineBooster.setOutletPressure(150.0);
midLineBooster.run();

// Second pipeline segment (35 km to platform)
AdiabaticPipe pipe2 = new AdiabaticPipe("Flowline 2", midLineBooster.getOutletStream());
pipe2.setLength(35000.0);
pipe2.setDiameter(0.254);
pipe2.run();

double arrivalPressure = pipe2.getOutletStream().getPressure("bara");
```

### Example 3: Wet Gas Compressor

```java
// High GVF stream from gas well
SystemSrkEos gasFluid = new SystemSrkEos(323.15, 60.0);
gasFluid.addComponent("methane", 88.0);
gasFluid.addComponent("ethane", 5.0);
gasFluid.addComponent("propane", 2.0);
gasFluid.addComponent("n-pentane", 1.0);
gasFluid.addComponent("water", 4.0);
gasFluid.setMixingRule("classic");

Stream gasStream = new Stream("Gas Well", gasFluid);
gasStream.setFlowRate(100000.0, "kg/hr");
gasStream.run();

// Wet gas compressor, 60 to 120 bara
SubseaBooster compressor = SubseaBooster.createWetGasCompressor("Subsea Compressor", gasStream, 2.0);
compressor.setWaterDepth(800.0);
compressor.setEfficiency(0.80);  // polytropic
compressor.run();

double dischargeTemperature = compressor.getOutletStream().getTemperature("C");
double compressorPower = compressor.getPower("MW");
```

### Example 4: Booster with Mechanical Design

```java
import neqsim.process.mechanicaldesign.subsea.SubseaBoosterMechanicalDesign;

SubseaBooster exportBooster = SubseaBooster.createMultiphasePump("Export Booster", manifoldStream, 150.0);
exportBooster.setWaterDepth(600.0);
exportBooster.setNumberOfStages(8);
exportBooster.run();

SubseaBoosterMechanicalDesign design = exportBooster.getMechanicalDesign();
design.calcDesign();
design.calculateCostEstimate();

double motorPower = design.getRequiredMotorPower();  // MW, next standard size above shaft power + 20 %
double wallThickness = design.getHousingWallThickness();  // mm
double dryWeight = exportBooster.getModuleDryWeight();  // tonnes
double cost = design.getTotalCostUSD();
String report = design.toJson();
```

---

## Design Standards

### Applicable Standards

| Standard | Title |
|----------|-------|
| API RP 17Q | Subsea Equipment Qualification |
| API RP 17V | Subsea Boosting Systems |
| DNV-ST-E101 | Drilling Plants |
| ISO 13628-6 | Subsea Production Control Systems |

### Design Considerations

| Parameter | Typical Range | Unit |
|-----------|--------------|------|
| Water Depth | 200-3000 | m |
| Design Pressure | 150-400 | bar |
| Design Temperature | -10 to 150 | °C |
| Power Rating | 1-15 | MW |
| Design Life | 20-30 | years |
| Availability | >95% | - |

### Power Supply Options

| Option | Typical Range | Application |
|--------|--------------|-------------|
| Long step-out AC | 50-150 km | Moderate distance |
| DC transmission | 100-300+ km | Long tieback |
| All-electric | Any | Modern systems |
| Hydraulic | <30 km | Legacy systems |

---

## Related Documentation

- [Subsea Trees](subsea_trees) - Christmas tree modeling
- [Subsea Manifolds](subsea_manifolds) - Manifold modeling
- [Umbilicals](umbilicals) - Power and control supply
- [Compressors](compressors) - Topside compressor modeling
- [Pumps](pumps) - Topside pump modeling

---

## API Reference

### SubseaBooster

```java
// Constructors
SubseaBooster(String name)
SubseaBooster(String name, StreamInterface inletStream)

// Booster configuration
void setBoosterType(BoosterType type)
BoosterType getBoosterType()
void setPumpType(PumpType type)
PumpType getPumpType()
void setCompressorType(CompressorType type)
void setDriveType(DriveType type)

// Design parameters
void setWaterDepth(double depth)
void setDesignInletPressure(double pressure)
void setDesignTemperature(double temperature)
void setPowerRatingMW(double power)
void setNumberOfStages(int stages)

// Operating point: the last pressure setting decides
void setOutletPressure(double pressure)
void setOutletPressure(double pressure, String unit)
void setPressureRatio(double ratio)
void setDifferentialPressure(double dp)
void setEfficiency(double efficiency)

// Mechanical design
SubseaBoosterMechanicalDesign getMechanicalDesign()

// Run simulation
void run()
void run(UUID id)

// Results
StreamInterface getOutletStream()
double getOutletPressure()
double getPressureRatio()
double getDifferentialPressure()
double getPower()
double getPower(String unit)
double calculateRequiredPower()
```

### BoosterType Enum

```java
enum BoosterType {
    MULTIPHASE_PUMP,
    LIQUID_PUMP,
    WET_GAS_COMPRESSOR,
    DRY_GAS_COMPRESSOR,
    SEPARATOR_BOOSTER
}
```

### PumpType Enum

```java
enum PumpType {
    HELICO_AXIAL,
    TWIN_SCREW,
    COUNTER_ROTATING_AXIAL,
    ESP,
    CENTRIFUGAL_SINGLE,
    CENTRIFUGAL_MULTI
}
```
