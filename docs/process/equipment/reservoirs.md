---
title: Reservoir Modeling
description: Documentation for reservoir modeling equipment in NeqSim, enabling coupled reservoir-process simulations.
---

Documentation for reservoir modeling equipment in NeqSim, enabling coupled reservoir-process simulations.

## Table of Contents
- [Overview](#overview)
- [SimpleReservoir](#simplereservoir)
- [Well Classes](#well-classes)
- [Usage Examples](#usage-examples)
- [Material Balance](#material-balance)
- [Integration with Process Systems](#integration-with-process-systems)
- [Related Documentation](#related-documentation)

---

## Overview

**Location:** `neqsim.process.equipment.reservoir`

The reservoir package provides classes for simplified reservoir modeling that can be integrated with process simulations. This enables:

- Material balance reservoir simulation
- Well management (producers and injectors)
- Oil/gas/water volume tracking
- Depletion studies
- Coupled reservoir-surface network modeling

| Class | Description |
|-------|-------------|
| `SimpleReservoir` | Material balance reservoir model |
| `Well` | Well connection to reservoir |
| `WellFlow` | Well flow calculations |
| `WellSystem` | System of connected wells |
| `ReservoirCVDsim` | Constant volume depletion simulation |

---

## SimpleReservoir

The `SimpleReservoir` class provides a material balance approach to reservoir modeling with support for multiple producers and injectors.

### Class Hierarchy

```
ProcessEquipmentBaseClass
└── SimpleReservoir
    ├── contains: Well[] gasProducers
    ├── contains: Well[] oilProducers
    ├── contains: Well[] waterProducers
    ├── contains: Well[] gasInjectors
    └── contains: Well[] waterInjectors
```

### Key Features

- **Multi-Phase Reservoir**: Track oil, gas, and water volumes
- **Producer/Injector Wells**: Multiple wells of each type
- **Material Balance**: Mass conservation during production/injection
- **OOIP/OGIP Tracking**: Original oil/gas in place monitoring
- **Pressure Depletion**: Reservoir pressure as function of production

### Constructor

```java
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.process.equipment.stream.StreamInterface;

// Volatile oil with a gas cap and water at 90 °C and 180 bara
SystemInterface reservoirFluid = new SystemPrEos(363.15, 180.0);
String[] components = {"water", "nitrogen", "CO2", "methane", "ethane", "propane", "i-butane",
    "n-butane", "i-pentane", "n-pentane", "n-hexane", "n-heptane", "n-nonane", "nC10"};
double[] amounts = {3, 0.5, 1, 60, 8, 5, 2, 2, 1, 1, 2, 5, 5, 4.5};
for (int i = 0; i < components.length; i++) {
    reservoirFluid.addComponent(components[i], amounts[i]);
}
reservoirFluid.setMixingRule(2);
reservoirFluid.setMultiPhaseCheck(true);
new neqsim.thermodynamicoperations.ThermodynamicOperations(reservoirFluid).TPflash();

// Create reservoir
SimpleReservoir reservoir = new SimpleReservoir("North Sea Field");
reservoir.setReservoirFluid(reservoirFluid, 2.0e6, 20.0e6, 5.0e6);
```

### Tank volume and voidage replacement

Pass **gas, oil and water volumes in uncorrected EOS m³ at reservoir temperature and pressure**, in that
order. The tank scales each phase present after the initial flash to its requested volume and holds the
total EOS volume fixed during depletion. Use `getPhase("aqueous").getVolume("m3")` on the reservoir
fluid to check the initial water volume. Standard volumes (Sm³) refer to a different temperature and pressure.

Each volume is for a phase that the fluid has at the start. Oil above its bubble point has no gas, and a dry gas has no
oil. A volume for such a missing phase is not a part of the tank: it gives a warning in the log and is in
`getUnusedInitialVolumes()`. The volumes that are used are in `getInitialPhaseVolumes()`. If no volume fits a phase, the
tank would be empty and `setReservoirFluid` stops with an error. In NeqSim 3.32.0 and older the volume of a missing
phase made the tank larger without fluid in it, and the pressure fell at the first time step. Give 0 for missing phases
with these versions.

With volume translation enabled, mass divided by density and stream rates in m³/day use the corrected
volume. The correction differs by phase. For example, the Peng–Robinson case in
[LiquidWellRateTest](../../../neqsim-process/src/test/java/neqsim/process/equipment/reservoir/LiquidWellRateTest.java)
has 5.00 million EOS m³ of water but about 4.34 million m³ from mass and density at 90 °C and 180 bara.
Matching corrected production and injection rates can therefore raise the tank pressure.

To replace the withdrawn EOS volume, evaluate all flowing fluids at tank conditions. For a stream
on a mol/s basis, `getFluid().getVolume("m3")` gives the EOS volume flowing per second. Scale a positive
injector mass rate by the ratio of outgoing to incoming EOS volumes at each step. This example assumes
one oil and one gas producer, an aqueous injector and no other wells.

```java
StreamInterface oil = reservoir.addOilProducer("OP");
StreamInterface gas = reservoir.addGasProducer("GP");
StreamInterface water = reservoir.addWaterInjector("WI");
oil.setFlowRate(600.0, "m3/day");
gas.setFlowRate(0.1, "MSm3/day");
water.setFlowRate(1.0, "m3/day");
reservoir.run();
for (int month = 0; month < 36; month++) {
    double voidage = oil.getFluid().getVolume("m3") + gas.getFluid().getVolume("m3");
    double ratio = voidage / water.getFluid().getVolume("m3");
    water.setFlowRate(water.getFlowRate("kg/sec") * ratio, "kg/sec");
    reservoir.runTransient(30.4375 * 86400.0);
}
```

This keeps the pressure at 180 bara in the isothermal regression case. Other mixtures can change
pressure on mixing or phase redistribution even when the incoming and outgoing volumes match.

### Corrected volume basis, rock and aquifer support

The Java tank starts with all three options off. The MCP tool `runReservoir` enables corrected volumes
by default. It uses mass divided by density for the tank balance. Set `volumeBasis` to `eos` to reproduce
the uncorrected volume calculation. Put injection wells in `producers` alongside the production wells.

Give the size of the reservoir with one field for each phase that the fluid has at the start:

| Field | Meaning |
|-------|---------|
| `gasInPlace_GSm3`, `oilInPlace_MSm3` | Volume in place at 15 °C and 1.01325 bara, of the gas phase and of the oil phase in the reservoir |
| `gasVolume_m3`, `oilVolume_m3`, `waterVolume_m3` | Volume of the phase at reservoir conditions |
| `gasVolume_Sm3`, `oilVolume_Sm3`, `waterVolume_Sm3` | Old names of the row above. They are m³ in the reservoir, not standard m³. Gas and oil give a warning with the volume in place |

The reply counts all gas and all oil at standard conditions. With both gas and oil in the reservoir, its
`gasInPlace_GSm3` is therefore higher than the input, because it also has the gas that is dissolved in the oil.

This five-year example uses an oil producer and a water injector.

```json
{
  "components": {"methane": 0.40, "ethane": 0.06, "propane": 0.05, "n-butane": 0.04,
    "n-hexane": 0.05, "n-heptane": 0.08, "nC10": 0.14, "nC16": 0.13, "water": 0.05},
  "reservoirPressure_bara": 280, "reservoirTemperature_C": 85,
  "volumeBasis": "corrected", "oilVolume_m3": 9e7, "waterVolume_m3": 5e7,
  "simulationYears": 5, "timeStepDays": 30,
  "producers": [
    {"name": "P", "type": "oil", "flowRate": {"value": 6000, "unit": "Sm3/day"}},
    {"name": "W", "type": "waterInjector", "flowRate": {"value": 6800, "unit": "Sm3/day"}}
  ]
}
```

In Java, enable the corrected basis before loading the initial fluid.

```java
SimpleReservoir reservoir = new SimpleReservoir("Oil Field");
reservoir.setUseCorrectedVolume(true);      // before setReservoirFluid
reservoir.setReservoirFluid(fluid, 0.0, 1.0e6, 2.0e5);
reservoir.setRockCompressibility(5.0e-5);   // 1/bar
reservoir.setPotAquifer(5.0e6, 1.0e-4);     // m3 and 1/bar
```

- With `setUseCorrectedVolume(true)` the tank uses mass divided by density, as stream volume rates do. Injecting the
  reservoir volume that is produced then holds the pressure. On the default basis the same balance over-pressurizes an
  SRK tank, because the EOS volume of water is about 30 % too large.
- The rock changes the pore volume linearly with pressure from the initial pressure.
- The pot aquifer is always at reservoir pressure. Its water takes up pore volume but is not mixed into the reservoir
  fluid and cannot be produced. There is no time-dependent (Fetkovich) inflow.
- `advanceComponentAmounts(...)` supports only the default rigid tank and rejects these options.

### Key Methods

| Method | Description |
|--------|-------------|
| `setReservoirFluid(SystemInterface, double, double, double)` | Set fluid and gas, oil, water volumes in reservoir EOS m³ |
| `getInitialPhaseVolumes()` / `getUnusedInitialVolumes()` | Initial volumes in the tank, and given volumes without a phase, in m³ |
| `setUseCorrectedVolume(boolean)` | Use volume-corrected m³ for the tank; call before `setReservoirFluid` |
| `setRockCompressibility(double)` | Pore volume compressibility in 1/bar |
| `setPotAquifer(double, double)` | Aquifer pore volume in m³ and total compressibility in 1/bar |
| `getFluidPoreVolume()` / `getAquiferInflux()` | Volume available to the fluid and net water influx, in reservoir m³ |
| `addGasProducer(String)` | Add gas production well |
| `addOilProducer(String)` | Add oil production well that takes the reservoir oil phase |
| `addWaterProducer(String)` | Add water production well |
| `addGasInjector(String)` | Add gas injection well with the reservoir gas composition |
| `addGasInjector(String, SystemInterface)` | Add gas injection well with a given composition |
| `addWaterInjector(String)` | Add water injection well |
| `getGasInPlace(String)` | Get remaining gas in place |
| `getOilInPlace(String)` | Get remaining oil in place |
| `getReservoirFluid().getPressure("bara")` | Get current reservoir pressure |
| `addOilProducer(String, CoreyFractionalFlow)` | Add oil production well with water cut and gas breakthrough |
| `run()` | Update well streams |
| `runTransient(double)` | Advance the material balance by the specified seconds |

### Adding Wells

```java
// Add production wells
StreamInterface gasStream = reservoir.addGasProducer("Well-G1");
StreamInterface oilStream = reservoir.addOilProducer("Well-O1");
StreamInterface waterStream = reservoir.addWaterProducer("Well-W1");

// Add injection wells
StreamInterface gasInjStream = reservoir.addGasInjector("Well-GI1");
StreamInterface waterInjStream = reservoir.addWaterInjector("Well-WI1");

// Set production rates
reservoir.getGasProducer(0).getStream().setFlowRate(1.0, "MSm3/day");
reservoir.getOilProducer(0).getStream().setFlowRate(1000, "m3/day");
```

### Gas Injection Without a Reservoir Gas Phase

An undersaturated oil reservoir has no gas phase, and `addGasInjector("GI-1")` then starts
with the composition of another phase, normally the oil, and logs a warning. Give the
injection gas instead:

```java
SystemInterface leanGas = new SystemSrkEos(288.15, 10.0);
leanGas.addComponent("methane", 95.0);
leanGas.addComponent("ethane", 5.0);
StreamInterface injection = reservoir.addGasInjector("GI-1", leanGas);
injection.setFlowRate(1.0, "MSm3/day");
```

Components are matched by name. Each one must be in the reservoir fluid before
`setReservoirFluid`, if necessary in a small amount. In the MCP tool `runReservoir`, give the
`gasInjector` entry a `composition` map.

### Retrieving Wells

```java
// By index
Well gasWell = reservoir.getGasProducer(0);
Well oilWell = reservoir.getOilProducer(0);

// By name
Well namedWell = reservoir.getOilProducer("Well-O1");

// Access well stream
StreamInterface wellStream = gasWell.getStream();
```

### Water Cut and Gas Breakthrough

`addOilProducer("OP-1")` takes the reservoir oil phase only, so its water cut and gas-oil ratio do not follow
waterflooding or gas coming out of solution. Give the well a `CoreyFractionalFlow` model to draw all mobile phases:

```java
CoreyFractionalFlow flow = new CoreyFractionalFlow();
flow.setEndPointSaturations(0.20, 0.25, 0.20, 0.05); // Swc, Sorw, Sorg, Sgc
flow.setEndPointPermeabilities(0.35, 1.0, 0.8);      // krw, kro, krg
flow.setExponents(2.5, 2.0, 2.0);                    // water, oil, gas
flow.setContactedFraction(0.6, 1.0);                 // pore volume reached by water and by gas

StreamInterface oil = reservoir.addOilProducer("OP-1", flow);
StreamInterface water = reservoir.addWaterInjector("WI-1");
reservoir.run();
for (int month = 0; month < 24; month++) {
    oil.setFlowRate(3000.0, "Sm3/day");   // stock-tank oil. Set it again because the mixture changes.
    water.setFlowRate(5000.0, "Sm3/day");
    reservoir.runTransient(30.4375 * 86400.0);
}
double waterCut = reservoir.getOilProducer(0).getWaterCut();
double gor = reservoir.getOilProducer(0).getGOR();
```

The Corey model uses the tank's volume basis for phase saturations. By default it uses untranslated EOS volumes.
With `setUseCorrectedVolume(true)` before `setReservoirFluid`, 6 million m³ of oil and 4 million m³ of water
give a water saturation of 0.40 on the corrected basis. The flowing volume fractions are each phase's
`kr/mu` divided by the sum across mobile phases, using NeqSim phase viscosities. Gravity, capillary pressure and coning are not included. The residual oil saturation with three phases is the
average of `Sorw` and `Sorg`, weighted by mobile water and gas. The stream keeps its molar rate between steps when the
rate is not set again.

A tank has one average saturation. `setContactedFraction` concentrates the mobile water or the gas in part of the pore
volume, which gives earlier breakthrough. Match it, together with the relative permeabilities, to production history or
to a reservoir simulation. The defaults are placeholders and not data for a specific rock.

---

## Well Classes

### Well

Represents a well connection to the reservoir.

```java
import neqsim.process.equipment.reservoir.Well;

Well well = new Well("Production Well 1");
well.setStream(productionStream);
```

### WellFlow

Provides well inflow performance relationship (IPR) calculations.

```java
import neqsim.process.equipment.reservoir.WellFlow;

WellFlow wellFlow = new WellFlow("Well Inflow");
wellFlow.setReservoirPressure(250.0, "bara");
wellFlow.setWellheadPressure(80.0, "bara");
wellFlow.setProductivityIndex(10.0);  // m³/day/bar
```

### Radial Darcy productivity index

`InflowPerformance.radialProductivityIndex` retains the pseudo-steady-state circular drainage-area
formula with denominator `ln(re/rw) - 0.75 + skin`. Use the **average reservoir pressure** as the
reference for drawdown to flowing bottomhole pressure in a closed drainage area.

`InflowPerformance.steadyStateRadialProductivityIndex` uses `ln(re/rw) + skin` for a constant-pressure
outer boundary. Its drawdown reference is the **pressure at the drainage radius**, not the average
reservoir pressure. Both return Sm³/(day·bar) for k in mD, thickness and radii in metres, viscosity
in cP and formation volume factor in rm³/Sm³. The two boundary conditions are not interchangeable.

For surveys passed to `TubingPerformance.setSurvey`, the absolute change in TVD over each interval
must not exceed its measured-depth advance (apart from roundoff). Vertical, horizontal and upward
intervals remain valid; physically impossible geometry is rejected before changing the survey.

---

## Usage Examples

### Basic Depletion Study

```java
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.thermo.system.SystemSrkEos;

// Create reservoir
SystemInterface fluid = new SystemSrkEos(373.0, 250.0);
fluid.addComponent("methane", 70.0);
fluid.addComponent("n-heptane", 30.0);
fluid.setMixingRule("classic");

SimpleReservoir reservoir = new SimpleReservoir("Test Reservoir");
reservoir.setReservoirFluid(fluid, 50.0e6, 20.0e6, 0.0);

// Add producer
StreamInterface gasOut = reservoir.addGasProducer("GP-1");
reservoir.getGasProducer(0).getStream().setFlowRate(5.0, "MSm3/day");

// Simulate 10 years of production
reservoir.run();
double dt = 86400.0;  // seconds per day
for (int day = 0; day < 3650; day++) {
    reservoir.runTransient(dt);
    
    // Log every month
    if (day % 30 == 0) {
        double year = day / 365.0;
        double gasInPlace = reservoir.getGasInPlace("GSm3");
        double pressure = reservoir.getReservoirFluid().getPressure("bara");
        
        System.out.printf("Year %.1f: GIP=%.2f GSm³, P=%.1f bara%n", 
                          year, gasInPlace, pressure);
    }
}
```

### Oil Field with Water Injection

```java
// Create oil reservoir
SimpleReservoir oilField = new SimpleReservoir("Oil Field");
oilField.setReservoirFluid(oilFluid, 20.0e6, 200.0e6, 100.0e6);
oilField.setLowPressureLimit(100.0, "bara");  // Minimum reservoir pressure

// Production wells
StreamInterface oil1 = oilField.addOilProducer("OP-1");
StreamInterface oil2 = oilField.addOilProducer("OP-2");
StreamInterface gas1 = oilField.addGasProducer("GP-1");

// Injection well for pressure maintenance
StreamInterface waterInj = oilField.addWaterInjector("WI-1");

// Set rates
oilField.getOilProducer(0).getStream().setFlowRate(5000, "bbl/day");
oilField.getOilProducer(1).getStream().setFlowRate(4000, "bbl/day");
oilField.getGasProducer(0).getStream().setFlowRate(1.0, "MSm3/day");

// Fixed water injection rate, independent of the EOS voidage
oilField.getWaterInjector(0).getStream().setFlowRate(6000, "bbl/day");

// Run simulation
oilField.run();
```

All wells, also injectors, stop when the reservoir pressure is below the limit. The default is 50 bara. The
well streams keep their last rate, so check `isLowPressureLimitReached()` before you use them downstream. The
MCP tool `runReservoir` has the input `lowPressureLimit_bara`. When the limit is reached, the reply has a
warning, `productionStopped_years`, and a rate of zero in `gasRate_Sm3_day` and `producers`.

### Integrated Reservoir-Process System

```java
import neqsim.process.processmodel.ProcessSystem;

// Create reservoir
SimpleReservoir reservoir = new SimpleReservoir("Field A");
reservoir.setReservoirFluid(reservoirFluid, 2.0e6, 100.0e6, 5.0e6);
double initialOOIP = reservoir.getOilInPlace("Sm3");

// Add producer
StreamInterface wellStream = reservoir.addOilProducer("OP-1");

// Create process system
ProcessSystem facility = new ProcessSystem("FPSO");

// Reservoir production
reservoir.getOilProducer(0).getStream().setFlowRate(10000, "bbl/day");
facility.add(reservoir);

// Production separator
ThreePhaseSeparator separator = new ThreePhaseSeparator("HP Separator");
separator.setInletStream(wellStream);
facility.add(separator);

// Gas processing
Stream gasStream = separator.getGasOutStream();
Compressor compressor = new Compressor("Export Compressor", gasStream);
compressor.setOutletPressure(200.0, "bara");
facility.add(compressor);

// Run integrated simulation
facility.run();

// Check OOIP recovery
double remainingOil = reservoir.getOilInPlace("MSm3") * 1e6;
double recovery = (initialOOIP - remainingOil) / initialOOIP * 100;
System.out.println("Oil recovery: " + recovery + " %");
```

---

## Material Balance

The reservoir uses a simplified material balance approach:

### Gas Reservoir
```
G_p = G_i × (1 - P/P_i × Z_i/Z)
```

Where:
- G_p = cumulative gas production
- G_i = initial gas in place
- P, P_i = current and initial pressure
- Z, Z_i = current and initial compressibility factors

### Oil Reservoir with Gas Cap
Includes gas cap expansion, oil zone compressibility, and water influx terms.

### Volume Tracking
```java
// Get original volumes
double OOIP = reservoir.getOOIP();  // Original oil in place
double OGIP = reservoir.getOGIP();  // Original gas in place

// Get current in-place volumes
double currentGIP = reservoir.getGasInPlace("GSm3");
double currentOIP = reservoir.getOilInPlace("MSm3");

// Get cumulative production
double cumGas = reservoir.getGasProductionTotal();
double cumOil = reservoir.getOilProductionTotal();
```

---

## Integration with Process Systems

`SimpleReservoir.getInletStreams()` reports gas and water injectors, and
`getOutletStreams()` reports gas, oil and water producers. Both return new lists
containing the existing stream objects. The process graph uses these connections
to run injectors before the reservoir and separately registered producers after
it. This prevents the reservoir and its producer from flashing the same fluid
concurrently during parallel execution.

The reservoir can be integrated with surface facilities:

```
┌─────────────────┐
│   RESERVOIR     │
│                 │
│  ┌───────────┐  │
│  │  Gas Cap  │  │
│  └─────┬─────┘  │
│        │        │
│  ┌─────┴─────┐  │      ┌─────────────┐      ┌──────────┐
│  │ Oil Zone  │──┼──────│  Separator  │──────│ Pipeline │
│  └─────┬─────┘  │      └─────────────┘      └──────────┘
│        │        │
│  ┌─────┴─────┐  │
│  │   Water   │◄─┼───── Water Injection
│  └───────────┘  │
│                 │
└─────────────────┘
```

---

## Related Documentation

- [Wells](wells) - Well modeling
- [Separators](separators) - Production separators
- [Pipelines](pipelines) - Export pipelines
- [Compressors](compressors) - Gas compression
- [Subsea Systems](subsea_systems) - Subsea production
