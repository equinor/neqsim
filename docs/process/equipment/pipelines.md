---
title: Pipelines and Pipes
description: Documentation for pipeline equipment in NeqSim.
keywords: "pipeline, pipe, pipe flow, pressure drop, Beggs and Brill, multiphase flow, elevation, heat transfer, pipe sizing, subsea pipeline, export pipeline, gas pipeline"
---

Documentation for pipeline equipment in NeqSim.

> **📘 Comprehensive Documentation Available**
>
> For detailed documentation on all pipeline types, the `PipeLineInterface`, flow regime detection, heat transfer, profile methods, and complete examples, see:
> - [Pipeline Simulation Guide](pipeline_simulation) - Complete simulation documentation
> - [Route-Level Piping Hydraulic Builder](../piping_route_builder) - STID/E3D line-list route hydraulics with `PipingRouteBuilder`
> - [Pipeline Mechanical Design](../pipeline_mechanical_design) - Wall thickness, stress analysis, cost estimation
> - [Topside Piping Design](../topside_piping_design) - **Platform piping with velocity, support spacing, vibration (AIV/FIV)**
> - [Riser Mechanical Design](../riser_mechanical_design) - Riser design with catenary, VIV, fatigue
> - [Pipeline Mechanical Design Math](../pipeline_mechanical_design_math) - Mathematical formulas reference

## Table of Contents
- [Overview](#overview)
- [Pipe Segment](#pipe-segment)
- [Pipeline](#pipeline)
- [Topside Piping](#topside-piping)
- [Risers](#risers)
- [Pressure Drop](#pressure-drop)
- [Heat Transfer](#heat-transfer)
- [Examples](#examples)

---

## Overview

**Location:** `neqsim.process.equipment.pipeline`

**Classes:**
| Class                | Description                                                      | FIV | AutoSize |
| -------------------- | ---------------------------------------------------------------- | --- | -------- |
| `VfpPipeline` | Approved VFPPROD table hydraulics ([guide](vfp_pipeline)) | - | - |
| `PipeBeggsAndBrills` | Beggs-Brill correlation                                          | ✅   | ✅        |
| `AdiabaticPipe`      | Adiabatic pipe segment                                           | ✅   | ✅        |
| `OnePhasePipe`       | Single-phase pipe                                                | -   | -        |
| `TwoPhasePipeLine`   | Two-phase pipeline                                               | -   | -        |
| `TopsidePiping`      | Topside/platform piping with service types and mechanical design | ✅   | ✅        |
| `Riser`              | Subsea risers (SCR, TTR, Flexible, Lazy-Wave)                    | -   | -        |

`PipingRouteBuilder` in `neqsim.process.equipment.pipeline.routing` is not a
pipe unit itself. It is a high-level builder that converts STID/E3D line-list
rows into a serial `ProcessSystem` of `PipeBeggsAndBrills` units. Use
`build(feedStream)` for route-only studies, or `addToProcessSystem(process,
inletStream)` to insert the generated route into a larger process simulation
and feed the returned outlet stream into downstream equipment. Use it before
manual pipe assembly when the source data is a route table with from/to nodes,
lengths, sizes, fittings, valves, and elevations.

For detailed pipe flow modeling, see also [Fluid Mechanics](../../fluidmechanics/).

---

## Pipe Segment

### Basic Usage

```java
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;

PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("Pipe", inletStream);
pipe.setLength(1000.0, "m");
pipe.setDiameter(0.3, "m");
pipe.setAngle(0.0);  // Horizontal
pipe.run();

double pressureDrop = pipe.getPressureDrop("bara");
Stream outlet = pipe.getOutletStream();
```

### Geometry

```java
// Length
pipe.setLength(5000.0, "m");

// Inner diameter
pipe.setDiameter(0.254, "m");  // 10 inch
pipe.setInnerDiameter(0.254, "m");

// Wall roughness
pipe.setRoughness(0.0001, "m");

// Elevation change
pipe.setElevationChange(100.0, "m");  // 100m rise
pipe.setAngle(5.7);  // degrees from horizontal
```

---

## Pipeline

For longer pipelines with multiple segments.

### Basic Usage

```java
import neqsim.process.equipment.pipeline.TwoPhasePipeLine;

TwoPhasePipeLine pipeline = new TwoPhasePipeLine("Export Pipeline", inletStream);
pipeline.setLength(50000.0, "m");
pipeline.setDiameter(0.4, "m");
pipeline.setNumberOfNodes(100);
pipeline.run();

// Get profile
double[] pressure = pipeline.getPressureProfile();
double[] temperature = pipeline.getTemperatureProfile();
double[] holdup = pipeline.getLiquidHoldupProfile();
```

---

## Topside Piping

The `TopsidePiping` class provides specialized modeling for offshore platform and onshore facility piping with service type configuration and comprehensive mechanical design.

> **📘 Complete Documentation:** [Topside Piping Design](../topside_piping_design)

### Service Types

| Type                 | Description                | Velocity Factor |
| -------------------- | -------------------------- | --------------- |
| `PROCESS_GAS`        | Hydrocarbon gas service    | 0.72            |
| `PROCESS_LIQUID`     | Hydrocarbon liquid service | 0.72            |
| `MULTIPHASE`         | Two-phase gas/liquid       | 0.67            |
| `PRODUCED_WATER`     | Produced water             | 0.72            |
| `STEAM`              | Steam service              | 0.80            |
| `UTILITY_AIR`        | Instrument and utility air | 0.72            |
| `FLARE`              | Flare system               | 0.67            |
| `FUEL_GAS`           | Fuel gas system            | 0.72            |
| `COOLING_MEDIUM`     | Cooling medium             | 0.72            |
| `CHEMICAL_INJECTION` | Chemical injection         | 0.67            |
| `VENT_DRAIN`         | Vent and drain             | 0.50            |
| `RELIEF`             | Relief valve outlet        | 0.67            |

### Factory Methods

```java
import neqsim.process.equipment.pipeline.TopsidePiping;

// Gas process header
TopsidePiping gasHeader = TopsidePiping.createProcessGas("Gas Header", feed);
gasHeader.setLength(50.0);
gasHeader.setDiameter(0.2032);  // 8 inch

// Flare header
TopsidePiping flareHeader = TopsidePiping.createFlareHeader("HP Flare", feed);

// Steam line
TopsidePiping steamLine = TopsidePiping.createSteam("HP Steam", feed);

// Cooling medium (service types without a factory method use the constructor)
TopsidePiping coolingLine = new TopsidePiping(TopsidePiping.ServiceType.COOLING_MEDIUM, "CM Supply", feed);
```

### Configuration

```java
TopsidePiping pipe = new TopsidePiping("Process Gas Header", feed);
pipe.setServiceType(TopsidePiping.ServiceType.PROCESS_GAS);
pipe.setPipeSchedule(TopsidePiping.PipeSchedule.SCH_40);
pipe.setLength(50.0);
pipe.setDiameter(0.2032);              // 8 inch ID
pipe.setElevation(0.0);

// Set operating envelope
pipe.setOperatingEnvelope(5.0, 80.0,   // Min/max pressure (bara)
                          -10.0, 60.0); // Min/max temperature (°C)

// Set fittings
pipe.setFittings(4, 2, 1, 2);  // 4 elbows of 90°, 2 of 45°, 1 tee, 2 valves

// Set insulation
pipe.setInsulation(TopsidePiping.InsulationType.MINERAL_WOOL, 0.05);  // 50mm
pipe.setAmbientTemperature(5.0);       // °C in this class (K in PipeBeggsAndBrills)
pipe.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.DETAILED_U); // counts the insulation
pipe.setOuterHeatTransferCoefficient(20.0); // W/(m²·K)

// Set flange rating
pipe.setFlangeRating(300);  // ASME B16.5 Class 300

pipe.run();
```

### Mechanical Design

```java
// Get mechanical design
TopsidePipingMechanicalDesign design = pipe.getTopsideMechanicalDesign();
design.setMaxOperationPressure(80.0);
design.setMaterialGrade("A106-B");
design.setDesignStandardCode("ASME-B31.3");
design.setCompanySpecificDesignStandards("Equinor");

// Run design calculations
design.readDesignSpecifications();
design.calcDesign();

// Get results
TopsidePipingMechanicalDesignCalculator calc = design.getTopsideCalculator();
System.out.println("Support spacing: " + calc.getSupportSpacing() + " m");
System.out.println("Velocity OK: " + calc.isVelocityCheckPassed());
System.out.println("Vibration OK: " + calc.isVibrationCheckPassed());
System.out.println("Stress OK: " + calc.isStressCheckPassed());

// Export JSON report
String json = design.toJson();
```

---

## Risers

The `Riser` class provides specialized modeling for subsea risers with support for various riser configurations and dedicated mechanical design calculations.

### Riser Types

| Type                         | Description                     | Key Features                               |
| ---------------------------- | ------------------------------- | ------------------------------------------ |
| `STEEL_CATENARY_RISER` (SCR) | Free-hanging catenary from FPSO | Touchdown point stress, catenary mechanics |
| `TOP_TENSIONED_RISER` (TTR)  | Tensioned from platform         | Stroke requirements, tension variation     |
| `FLEXIBLE_RISER`             | Unbonded flexible pipe          | Bend radius limits, fatigue                |
| `LAZY_WAVE`                  | SCR with buoyancy modules       | Reduces touchdown stress                   |
| `STEEP_WAVE`                 | Steep wave configuration        | Compact footprint                          |
| `HYBRID_RISER`               | Jumper + tower riser            | Deep water applications                    |
| `FREE_STANDING`              | Tower riser                     | Ultra-deep water                           |
| `VERTICAL`                   | Vertical tensioned              | TLP applications                           |
| `LAZY_S`, `STEEP_S`          | Flexible pipe over a mid-water arch | `RiserConfiguration` only, see [Riser shape and S-risers](#riser-shape-and-s-risers) |

### Factory Methods

```java
import neqsim.process.equipment.pipeline.Riser;

// Steel Catenary Riser
Riser scr = Riser.createSCR("Production SCR", inletStream, 800.0);  // 800m water depth

// Top Tensioned Riser
Riser ttr = Riser.createTTR("Export TTR", inletStream, 500.0);

// Lazy-Wave Riser
Riser lazyWave = Riser.createLazyWave("Gas Export", inletStream, 1200.0, 400.0);  // buoyancy at 400m

// Flexible Riser
Riser flexible = Riser.createFlexible("Water Injection", inletStream, 300.0);

// Hybrid Riser
Riser hybrid = Riser.createHybrid("Deepwater Export", inletStream, 2000.0);
```

### Riser Configuration

```java
Riser riser = new Riser("Production Riser", inletStream);
riser.setRiserType(Riser.RiserType.STEEL_CATENARY_RISER);
riser.setWaterDepth(800.0);            // Water depth in meters
riser.setTopAngle(12.0);               // Angle from vertical at top (degrees)
riser.setDepartureAngle(18.0);         // Angle from horizontal at seabed
riser.setDiameter(0.254);              // Inner diameter in meters (10 inch)

// Environmental conditions
riser.setCurrentVelocity(0.8);         // Mid-depth current (m/s)
riser.setSeabedCurrentVelocity(0.3);   // Seabed current (m/s)
riser.setSignificantWaveHeight(4.0);   // Hs in meters
riser.setPeakWavePeriod(12.0);         // Tp in seconds
riser.setPlatformHeaveAmplitude(3.0);  // Heave motion (m)

// TTR specific
riser.setAppliedTopTension(2000.0);    // Top tension in kN

// Lazy-wave specific
riser.setBuoyancyModuleDepth(400.0);   // Depth of buoyancy section
riser.setBuoyancyModuleLength(150.0);  // Length of buoyancy section

riser.run();
```

### Length and Height of a Riser

The height of a `Riser` is the water depth, 500 m if nothing is given. The riser type gives the length of pipe for that
depth, for example 1.3 m per metre depth for a flexible riser. The geometry methods of the other pipe classes work too,
in any order:

```java
Riser riser = new Riser("Production Riser", inletStream);
riser.setDiameter(0.2);
riser.setElevation(100.0);  // height (m), the same as setWaterDepth(100.0)
riser.setLength(130.0);     // length of pipe (m), instead of the length from the riser type
riser.run();
```

| Call | Meaning |
|------|---------|
| `setWaterDepth(h)` | Height of the riser. |
| `setElevation(h)` | The same. A negative value is a riser with flow down to the seabed. |
| `setLength(L)` | Length of pipe. It stays when the depth or the type is changed. `useLengthFromType()` removes it. |
| `setAngle(a)` | Average angle from horizontal. Gives the length, or the height if only the length is known. |

- A run stops with an error when the values contradict each other, for example a length of 100 m in 200 m water.
- A run without a given height uses 500 m and logs a warning.
- The seawater temperature is 4 °C. `setSeawaterTemperature(...)` or `setConstantSurfaceTemperature(...)` changes it, and
  `setHeatTransferMode(...)` can turn the heat loss off. An ordinary `PipeBeggsAndBrills` is isothermal by default, so
  its outlet pressure is a little different for the same geometry.

### Riser shape and S-risers

`Riser` and `RiserConfiguration.create(...)` give a `PipeBeggsAndBrills` with the right length and height, but one
average inclination. Such a pipe has no crest and no low point. `RiserConfiguration.getCentreline()` gives the shape,
and `createTwoFluidPipe(...)` puts a flowline and the riser in one `TwoFluidPipe` mesh, for example for severe
slugging. `RiserConfiguration` also has the types `LAZY_S` and `STEEP_S`, where the riser lies over a mid-water arch:

```java
RiserConfiguration config = new RiserConfiguration(RiserConfiguration.RiserType.LAZY_S);
config.setWaterDepth(12.6);      // height from the lower end to the hang-off (m)
config.setArchDepth(6.2);        // crest of the arch below the hang-off (m)
config.setArchRadius(0.5);       // radius of the pipe centreline over the arch (m)
config.setSagDepth(7.9);         // low point between arch and hang-off, below the hang-off (m)
config.setTopAngle(10.0);        // from vertical (degrees)
config.setDepartureAngle(15.0);  // from horizontal at the lower end (degrees)
config.setInnerDiameter(0.0762);

// Flowline of 19.81 m that descends 3 degrees, with cells of at most 1 m in flowline and riser
TwoFluidPipe pipe = config.createTwoFluidPipe("Flowline and S-riser", feed, 19.81, -3.0, 1.0, 1.0);

// The same geometry for a structural or 3D model
RiserCentreline line = config.getCentreline().withFlowline(19.81, -3.0);
RiserCentreline.Mesh mesh = line.mesh(1.0);
double[] x = mesh.getFaceHorizontalPositions();
double[] z = mesh.getFaceElevations();
double[] arcLength = mesh.getFaceArcLengths();
```

- **Shape:** a pipe hanging in still water without bending stiffness or current. Catenary and flexible risers are one
  catenary. S and wave risers are a catenary up to the arch, a circular arch, and a catenary through the low point to
  the hang-off, without a kink. Both catenaries have the same horizontal tension.
- **Wave risers:** the buoyancy module depth is the depth of the crest, and the buoyancy module length is the length
  of the arch.
- **Mesh:** there is a cell face at the riser base, at both ends and the crest of the arch, and at the low point. A
  short arch gives short cells, which set the time step of a transient run.
- **Defaults:** arch at half the water depth, sag 10 % of the water depth lower, and arch radius 2 % of the water
  depth. The steep types leave the base at 80 degrees when no departure angle is set. Use them as a first shape only.
- **Own shape:** `RiserCentreline.fromPoints(x, z)` takes points from a drawing or a structural analysis. Hybrid and
  free-standing risers need this, because they have no dimensions for buoy and jumpers.
- **Existing `Riser`:** `RiserConfiguration.fromRiser(riser).getCentreline()`. The `Riser` class has no S types,
  because its mechanical design has no method for a riser that is carried by an arch. The centreline follows from
  type, depth and angles. It does not use a length from `setLength(...)`, and logs a warning.

The centreline length can differ from `calculateRiserLength()`, which is a rough factor on water depth for the types
other than S. For the default lazy wave in 500 m water the two are 788 m and 900 m.

### Riser Mechanical Design

The `RiserMechanicalDesign` class provides riser-specific mechanical design calculations per DNV-OS-F201, DNV-RP-F204, and API RP 2RD.

```java
Riser riser = Riser.createSCR("Export Riser", inletStream, 1000.0);
riser.setDiameter(0.3048);  // 12 inch
riser.setCurrentVelocity(0.6);
riser.setSignificantWaveHeight(3.5);
riser.run();

// Get mechanical design
RiserMechanicalDesign design = riser.getRiserMechanicalDesign();
design.setMaxOperationPressure(150.0);
design.setMaterialGrade("X65");
design.setDesignStandardCode("DNV-OS-F201");
design.setCompanySpecificDesignStandards("Equinor");

design.readDesignSpecifications();
design.calcDesign();

// Get riser-specific results
RiserMechanicalDesignCalculator calc = design.getRiserCalculator();

// Top tension (catenary/TTR)
double topTension = calc.getTopTension();         // kN
double minTension = calc.getMinTopTension();      // kN
double maxTension = calc.getMaxTopTension();      // kN

// Touchdown point analysis
double tdpStress = calc.getTouchdownPointStress();     // MPa
double tdpRadius = calc.getTouchdownCurvatureRadius(); // m
double tdpLength = calc.getTouchdownZoneLength();      // m

// VIV response
double vivFreq = calc.getVortexSheddingFrequency();   // Hz
double natFreq = calc.getNaturalFrequency();          // Hz
double vivAmp = calc.getVIVAmplitude();               // A/D ratio
boolean lockIn = calc.isVIVLockIn();

// Dynamic response
double waveStress = calc.getWaveInducedStress();      // MPa
double heaveStress = calc.getHeaveInducedStress();    // MPa
double strokeReq = calc.getStrokeRequirement();       // m (TTR)

// Fatigue analysis
double fatigueLife = calc.getRiserFatigueLife();      // years
double vivDamage = calc.getVIVFatigueDamage();        // per year

// Check design
boolean acceptable = design.isDesignAcceptable();
```

### Riser Design Standards

Parameters are loaded from the NeqSim design database:

| Standard        | Parameters                                               |
| --------------- | -------------------------------------------------------- |
| **DNV-OS-F201** | Usage factor, safety class factors, DAF, max utilization |
| **DNV-RP-F204** | Fatigue design factor, S-N curve parameters, SCF         |
| **DNV-RP-C203** | S-N curve parameters (seawater, air)                     |
| **DNV-RP-C205** | Strouhal number, drag/lift/added mass coefficients       |
| **API RP 2RD**  | Design factor, dynamic load factor                       |
| **API RP 17B**  | Min bend radius, max axial strain (flexible)             |

### JSON Export

```java
// Full design report
String json = design.toJson();

// Calculator results
String calcJson = calc.toJson();
```

---

## Pressure Drop

### Friction Factor Correlations

| Method      | Application            |
| ----------- | ---------------------- |
| Beggs-Brill | Two-phase flow         |
| Moody       | Single-phase turbulent |
| Colebrook   | Single-phase implicit  |

### Beggs-Brill Correlation

Use a finite positive pipe length and a positive number of calculation increments.
When the length is inferred from elevation and inclination, those inputs must imply a
finite positive length. A downhill line uses a positive length and negative elevation
change. Its outlet can exceed its inlet when static head recovery exceeds friction.
Diameter is a positive bore in metres unless an explicit unit is supplied. Check the
diameter units separately before interpreting a very small calculated pressure drop.

```java
PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("Pipe", stream);
pipe.setLength(1000.0, "m");
pipe.setDiameter(0.3, "m");
pipe.run();

// Flow regime
String regime = pipe.getFlowRegime();  // Segregated, Intermittent, Distributed

// Liquid holdup
double holdup = pipe.getLiquidHoldup();
```

### Pressure Drop Components

$$\Delta P_{total} = \Delta P_{friction} + \Delta P_{elevation} + \Delta P_{acceleration}$$

---

## Heat Transfer

### Adiabatic Pipe

```java
import neqsim.process.equipment.pipeline.AdiabaticPipe;

AdiabaticPipe pipe = new AdiabaticPipe("Adiabatic Pipe", stream);
pipe.setLength(500.0, "m");
pipe.setDiameter(0.2, "m");
pipe.run();

// Temperature remains constant (no heat loss)
double Tin = pipe.getInletStream().getTemperature("C");
double Tout = pipe.getOutletStream().getTemperature("C");
```

### Pipe with Heat Transfer

```java
PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("Pipe", stream);
pipe.setLength(1000.0, "m");
pipe.setDiameter(0.3, "m");

// Heat transfer coefficient
pipe.setOverallHeatTransferCoefficient(25.0, "W/m2K");

// Ambient temperature
pipe.setAmbientTemperature(5.0, "C");

pipe.run();

double heatLoss = pipe.getHeatLoss("kW");
```

---

## Examples

### Example 1: Simple Pipe Segment

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;

// Natural gas
SystemSrkEos gas = new SystemSrkEos(303.15, 80.0);
gas.addComponent("methane", 0.90);
gas.addComponent("ethane", 0.07);
gas.addComponent("propane", 0.03);
gas.setMixingRule("classic");

Stream inlet = new Stream("Inlet", gas);
inlet.setFlowRate(1000000.0, "Sm3/day");
inlet.run();

// Pipe
PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("Pipe", inlet);
pipe.setLength(5000.0, "m");
pipe.setDiameter(0.254, "m");  // 10 inch
pipe.setRoughness(0.00005, "m");
pipe.run();

System.out.println("Inlet P: " + inlet.getPressure("bara") + " bara");
System.out.println("Outlet P: " + pipe.getOutletStream().getPressure("bara") + " bara");
System.out.println("ΔP: " + pipe.getPressureDrop("bara") + " bara");
System.out.println("Velocity: " + pipe.getVelocity("m/s") + " m/s");
```

### Example 2: Two-Phase Pipeline

```java
// Wellstream (gas + condensate)
SystemSrkEos wellstream = new SystemSrkEos(350.0, 100.0);
wellstream.addComponent("methane", 0.70);
wellstream.addComponent("ethane", 0.10);
wellstream.addComponent("propane", 0.08);
wellstream.addComponent("n-pentane", 0.05);
wellstream.addComponent("n-heptane", 0.05);
wellstream.addComponent("n-decane", 0.02);
wellstream.setMixingRule("classic");

Stream inlet = new Stream("Wellstream", wellstream);
inlet.setFlowRate(50000.0, "kg/hr");
inlet.run();

// Two-phase pipeline
TwoPhasePipeLine pipeline = new TwoPhasePipeLine("Flowline", inlet);
pipeline.setLength(10000.0, "m");
pipeline.setDiameter(0.2, "m");
pipeline.setNumberOfNodes(50);
pipeline.run();

System.out.println("Inlet: " + inlet.getPressure("bara") + " bara, " +
                   inlet.getTemperature("C") + " °C");
System.out.println("Outlet: " + pipeline.getOutletStream().getPressure("bara") + " bara, " +
                   pipeline.getOutletStream().getTemperature("C") + " °C");
```

### Example 3: Subsea Pipeline with Heat Loss

```java
// Subsea conditions
SystemSrkEos gas = new SystemSrkEos(350.0, 150.0);
gas.addComponent("methane", 0.92);
gas.addComponent("ethane", 0.05);
gas.addComponent("CO2", 0.02);
gas.addComponent("water", 0.01);
gas.setMixingRule("classic");

Stream inlet = new Stream("Wellhead", gas);
inlet.setFlowRate(5000000.0, "Sm3/day");
inlet.run();

// Subsea pipeline
PipeBeggsAndBrills pipeline = new PipeBeggsAndBrills("Subsea", inlet);
pipeline.setLength(50000.0, "m");
pipeline.setDiameter(0.4, "m");
pipeline.setOverallHeatTransferCoefficient(15.0, "W/m2K");
pipeline.setAmbientTemperature(4.0, "C");  // Seabed temperature
pipeline.run();

System.out.println("Outlet temperature: " + pipeline.getOutletStream().getTemperature("C") + " °C");
System.out.println("Heat loss: " + pipeline.getHeatLoss("MW") + " MW");

// Check hydrate temperature
double hdtTemp = pipeline.getOutletStream().getFluid().getHydrateTemperature();
System.out.println("Hydrate temperature: " + (hdtTemp - 273.15) + " °C");
```

### Example 4: Steel Catenary Riser

```java
import neqsim.process.equipment.pipeline.Riser;
import neqsim.process.mechanicaldesign.pipeline.RiserMechanicalDesign;

// Production stream
Stream production = new Stream("Production", wellFluid);
production.setFlowRate(10000.0, "kg/hr");
production.run();

// Steel Catenary Riser (800m water depth)
Riser riser = Riser.createSCR("Production Riser", production, 800.0);
riser.setDiameter(0.254);              // 10 inch
riser.setTopAngle(12.0);               // 12 degrees from vertical
riser.setCurrentVelocity(0.6);         // 0.6 m/s current
riser.setSignificantWaveHeight(3.5);   // Hs = 3.5m
riser.run();

System.out.println("Bottom P: " + production.getPressure("bara") + " bara");
System.out.println("Top P: " + riser.getOutletStream().getPressure("bara") + " bara");
System.out.println("Flow regime: " + riser.getFlowRegime());
System.out.println("Riser length: " + riser.getLength() + " m");

// Mechanical design
RiserMechanicalDesign design = riser.getRiserMechanicalDesign();
design.setMaxOperationPressure(100.0);
design.setMaterialGrade("X65");
design.readDesignSpecifications();
design.calcDesign();

System.out.println("Top tension: " + design.getRiserCalculator().getTopTension() + " kN");
System.out.println("Fatigue life: " + design.getRiserCalculator().getRiserFatigueLife() + " years");
System.out.println("VIV lock-in: " + design.getRiserCalculator().isVIVLockIn());
```

### Example 5: Top Tensioned Riser

```java
// TTR for TLP
Riser ttr = Riser.createTTR("Export TTR", production, 500.0);
ttr.setDiameter(0.3048);  // 12 inch
ttr.setAppliedTopTension(2500.0);  // 2500 kN applied tension
ttr.setTensionVariationFactor(0.15);  // 15% variation from heave
ttr.setPlatformHeaveAmplitude(2.5);
ttr.run();

RiserMechanicalDesign ttrDesign = ttr.getRiserMechanicalDesign();
ttrDesign.setMaxOperationPressure(200.0);
ttrDesign.setMaterialGrade("X65");
ttrDesign.calcDesign();

System.out.println("TTR tension: " + ttrDesign.getRiserCalculator().getTopTension() + " kN");
System.out.println("Stroke requirement: " + ttrDesign.getRiserCalculator().getStrokeRequirement() + " m");
```

---

## Flow-Induced Vibration (FIV) Analysis

Pipeline equipment (`PipeBeggsAndBrills`, `AdiabaticPipe`, `Pipeline`) includes built-in FIV analysis with capacity constraints.

### FIV Methods

All pipeline types provide these FIV methods:

```java
// LOF - Likelihood of Failure (dimensionless)
double lof = pipe.calculateLOF();

// FRMS - RMS force per meter (N/m)
double frms = pipe.calculateFRMS();

// Erosional velocity per API RP 14E
double erosionalVel = pipe.getErosionalVelocity();

// Actual mixture velocity
double velocity = pipe.getMixtureVelocity();

// Full FIV analysis
Map<String, Object> fivAnalysis = pipe.getFIVAnalysis();
String fivJson = pipe.getFIVAnalysisJson();
```

### Support Arrangement

Configure pipe support stiffness:

```java
pipe.setSupportArrangement("Stiff");        // Coefficient 1.0
pipe.setSupportArrangement("Medium stiff"); // Coefficient 1.5
pipe.setSupportArrangement("Medium");       // Coefficient 2.0
pipe.setSupportArrangement("Flexible");     // Coefficient 3.0
```

### Capacity Constraints

Pipeline types implement `CapacityConstrainedEquipment`:

```java
// Get all constraints
Map<String, CapacityConstraint> constraints = pipe.getCapacityConstraints();

// Available constraints:
// - velocity: actual vs erosional velocity
// - LOF: Likelihood of Failure
// - FRMS: RMS force per meter
// - pressureDrop: (AdiabaticPipe only)

// Check if any limit exceeded
if (pipe.isCapacityExceeded()) {
    CapacityConstraint bottleneck = pipe.getBottleneckConstraint();
    System.out.println("Limit exceeded: " + bottleneck.getName());
}
```

### AutoSizing

`PipeBeggsAndBrills` and `AdiabaticPipe` support auto-sizing:

```java
// Auto-size with 20% safety factor
pipe.autoSize(1.2);

// Auto-size per company standard
pipe.autoSize("Equinor", "TR1414");

// Check sizing report
System.out.println(pipe.getSizingReport());
System.out.println(pipe.getSizingReportJson());
```

For detailed FIV documentation, see [Capacity Constraint Framework](../CAPACITY_CONSTRAINT_FRAMEWORK#flow-induced-vibration-fiv-analysis).

---

## Related Documentation

- [Equipment Index](index.md) - All equipment
- [Fluid Mechanics](../../fluidmechanics/) - Detailed pipe flow
- [Pipeline Mechanical Design](../pipeline_mechanical_design) - Wall thickness, stress, costs
- [Riser Mechanical Design](../riser_mechanical_design) - Riser-specific design
- [Valves](valves) - Flow control

## Safety Shutdown translating check-valve boundary

`WaterHammerPipe.setLiftCheckValve` optionally configures an experimental ideal
translating/inelastic downstream valve with signed flow and reciprocal swept
volume. It reuses the existing acoustic cells, clock and volume/momentum ledgers.
The [physical contract and complete public example](../../wiki/water_hammer_implementation.md#safety-shutdown-ideal-translating-check-valve)
state initialization, SI inputs, JSON output, energy losses and refinement gates.
Legacy `CheckValve` remains a separate simple mode. Full pump trips, vendor slam,
cavitation, network junctions and integrated Safety Shutdown are not qualified.
