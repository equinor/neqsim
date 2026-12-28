---
title: Subsea Equipment
description: Documentation for subsea production equipment in NeqSim.
---

Documentation for subsea production equipment in NeqSim.

## Table of Contents
- [Overview](#overview)
- [SubseaWell](#subseawell)
- [SimpleFlowLine](#simpleflowline)
- [Subsea Production Systems](#subsea-production-systems)
- [FloatingSubstructure](#floatingsubstructure)
- [MooringSystem](#mooringsystem)
- [Usage Examples](#usage-examples)

---

## Overview

**Package:** `neqsim.process.equipment.subsea`

Subsea production systems require specialized modeling due to:
- Cold temperatures (near seabed ambient)
- High pressures
- Long tiebacks
- Flow assurance challenges (hydrates, wax, asphaltenes)

### Key Classes

| Class | Description |
|-------|-------------|
| `SubseaWell` | Subsea well with integrated pipeline |
| `SimpleFlowLine` | Basic subsea flowline |
| `FloatingSubstructure` | Floating hull screening and hydrostatic stability |
| `MooringSystem` | Anchor lines of a floating platform: tension, safety factor, offset and weight |

---

## SubseaWell

### Overview

`SubseaWell` models the tubing of a subsea well from the bottom to the wellhead. The inlet stream is at bottomhole
conditions. Reservoir inflow is not included. The pressure is calculated in segments with Beggs and Brill, with gravity
and friction. The temperature is that of the inlet.

`setHeight` gives the rise from inlet to outlet. Without it, the elevations of `getPipeline()` are used, then the true
vertical depth. When nothing is given, the well is vertical and the rise is the length. The rise is negative for an
injector. The unit stops with an error when the pressure runs out.

### Basic Usage

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.subsea.SubseaWell;

// Create reservoir fluid
SystemSrkEos reservoirFluid = new SystemSrkEos(373.15, 250.0);
reservoirFluid.addComponent("nitrogen", 0.5);
reservoirFluid.addComponent("CO2", 1.5);
reservoirFluid.addComponent("methane", 70.0);
reservoirFluid.addComponent("ethane", 8.0);
reservoirFluid.addComponent("propane", 5.0);
reservoirFluid.addComponent("n-butane", 3.0);
reservoirFluid.addComponent("n-pentane", 2.0);
reservoirFluid.addComponent("n-hexane", 1.5);
reservoirFluid.addComponent("n-heptane", 2.0);
reservoirFluid.addComponent("n-octane", 6.5);
reservoirFluid.setMixingRule("classic");

// Create bottomhole stream
Stream wellheadStream = new Stream("Wellhead", reservoirFluid);
wellheadStream.setFlowRate(10000.0, "kg/hr");
wellheadStream.setTemperature(80.0, "C");
wellheadStream.setPressure(150.0, "bara");
wellheadStream.run();

// Create subsea well
SubseaWell well = new SubseaWell("A-1H", wellheadStream);
well.setHeight(1000.0);    // Rise from the bottom to the wellhead (m)
well.setLength(1200.0);    // Tubing length (m)
well.setDiameter(0.15);    // Tubing inside diameter (m)
well.run();

// Get outlet conditions at surface
Stream surfaceStream = (Stream) well.getOutletStream();
System.out.println("Arrival T: " + (surfaceStream.getTemperature() - 273.15) + " °C");
System.out.println("Arrival P: " + surfaceStream.getPressure() + " bara");
```

### Configuration

```java
// Set rise and tubing length
well.setHeight(500.0);
well.setLength(800.0);

// Configure internal pipeline
AdiabaticTwoPhasePipe pipeline = well.getPipeline();
pipeline.setDiameter(0.15);  // 6 inch
pipeline.setInnerSurfaceRoughness(1.5e-5);
```

---

## SimpleFlowLine

### Overview

`SimpleFlowLine` models a basic subsea flowline connecting subsea equipment (wellhead, manifold, PLET) to a downstream location.

### Basic Usage

```java
import neqsim.process.equipment.subsea.SimpleFlowLine;
import neqsim.process.equipment.stream.Stream;

// Create flowline
SimpleFlowLine flowline = new SimpleFlowLine("Flowline", wellheadStream);
flowline.setLength(5000.0);  // 5 km flowline
flowline.setDiameter(0.2);   // Inside diameter (m)
flowline.setHeight(100.0);   // Rise from inlet to outlet (m), 0 when left out
flowline.setOutletTemperature(313.15);  // Target arrival temp

// Run
flowline.run();

// Get outlet conditions
Stream outlet = (Stream) flowline.getOutletStream();
System.out.println("Arrival temp: " + (outlet.getTemperature() - 273.15) + " °C");
System.out.println("Arrival pressure: " + outlet.getPressure() + " bara");
```

### Internal Pipeline Access

```java
// Access underlying pipeline model
AdiabaticTwoPhasePipe pipe = flowline.getPipeline();

// Configure pipeline properties
pipe.setLength(5000.0);
pipe.setDiameter(0.254);  // 10 inch
pipe.setInnerSurfaceRoughness(2.5e-5);
pipe.setOuterTemperature(277.15);  // Seabed temp (4°C)
```

---

## Subsea Production Systems

### Typical Subsea Architecture

```
Reservoir
    │
    ▼
┌─────────┐
│ Subsea  │
│  Well   │
└────┬────┘
     │
     ▼
┌─────────┐
│Manifold │  (multiple wells)
└────┬────┘
     │
     ▼
┌─────────┐
│Flowline │  (long tieback)
└────┬────┘
     │
     ▼
┌─────────┐
│ Riser   │
└────┬────┘
     │
     ▼
  Platform
```

### Complete Subsea Tieback Example

```java
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.equipment.subsea.*;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.valve.ThrottlingValve;

// Create process system
ProcessSystem subsea = new ProcessSystem();

// Create multiple wells
Stream well1Stream = createWellStream(wellFluid, 8000.0);
Stream well2Stream = createWellStream(wellFluid, 6000.0);
Stream well3Stream = createWellStream(wellFluid, 7000.0);

SubseaWell well1 = new SubseaWell("Well-1", well1Stream);
well1.height = 350.0;
subsea.add(well1Stream);
subsea.add(well1);

SubseaWell well2 = new SubseaWell("Well-2", well2Stream);
well2.height = 350.0;
subsea.add(well2Stream);
subsea.add(well2);

SubseaWell well3 = new SubseaWell("Well-3", well3Stream);
well3.height = 350.0;
subsea.add(well3Stream);
subsea.add(well3);

// Manifold (mix well streams)
Mixer manifold = new Mixer("Subsea Manifold");
manifold.addStream(well1.getOutletStream());
manifold.addStream(well2.getOutletStream());
manifold.addStream(well3.getOutletStream());
subsea.add(manifold);

// Main flowline to platform
SimpleFlowLine mainFlowline = new SimpleFlowLine("Export Flowline", 
    manifold.getOutletStream());
mainFlowline.length = 15000.0;  // 15 km tieback
mainFlowline.setHeight(350.0);  // Rise to platform
subsea.add(mainFlowline);

// Topside choke
ThrottlingValve topsideChoke = new ThrottlingValve("Topside Choke",
    mainFlowline.getOutletStream());
topsideChoke.setOutletPressure(30.0);  // First stage separator pressure
subsea.add(topsideChoke);

// Run simulation
subsea.run();

// Results
System.out.println("=== Subsea System Results ===");
System.out.println("Total production: " + 
    manifold.getOutletStream().getFlowRate("kg/hr") + " kg/hr");
System.out.println("Manifold pressure: " + 
    manifold.getOutletStream().getPressure() + " bara");
System.out.println("Arrival temperature: " + 
    (mainFlowline.getOutletStream().getTemperature() - 273.15) + " °C");
System.out.println("Arrival pressure: " + 
    mainFlowline.getOutletStream().getPressure() + " bara");
```

---

## FloatingSubstructure

The semi-submersible screening geometry uses fully submerged rectangular pontoons
and vertical cylindrical columns extending above the pontoon tops. `getDraft()`
is the keel-to-waterline distance in metres. `setColumnHeight()` specifies the
column height above the pontoon top in this geometry. The submerged volume
equals the total mass divided by seawater density (with mass converted from
tonnes to kg); subtracting the pontoon volume and dividing by the total
column area gives the submerged column height. Draft is the pontoon depth
plus that height, while freeboard is the remaining column height.
The buoyancy centroid uses the same submerged volumes measured from the keel.

Automatic ballast continues to target 65% column submergence. At explicit
ballast or lightship loads that would expose the pontoons or submerge the
column tops, the column-only waterplane approximation does not apply;
`run()` now throws an exception instead of returning a clipped draft that
cannot support the specified mass. This is a simplified intact hydrostatic
screen, not an approved floating structure design. The shared TLP geometry
uses the same draft datum; the existing simplified tendon-pretension model
is not newly qualified by this correction.

## MooringSystem

`MooringSystem` checks the anchor lines of a floating platform. It is a simple calculation of lines at rest. Waves,
vessel motion, current on the line, stretch and seabed friction are not included, so use it for concept screening and
not in place of a mooring analysis.

### Chain and Wire Rope

The line hangs as a catenary. The weight of the hanging line is a large part of the pull in deep water. With a part of
the line on the seabed the pull at the fairlead is

$$T = H + w h$$

where $H$ is the horizontal force (kN), $w$ is the weight in water (kN/m) and $h$ is the height from the seabed to the
fairlead (m).

```java
MooringSystem mooring = new MooringSystem("mooring");
mooring.setLineType(MooringSystem.LineType.CHAIN);
mooring.setNumberOfLines(3);
mooring.setWaterDepth(265.0);                  // m
mooring.setFairleadDepth(15.0);                // m below the waterline
mooring.setChainDiameter(0.127);               // m
mooring.setAnchorRadius(1500.0);               // m, fairlead to anchor at design load
mooring.setDesignHorizontalForce(2500.0);      // kN in the most loaded line
mooring.setPretensionHorizontalForce(1000.0);  // kN in each line before the load
mooring.run();

double tension = mooring.getFairleadTension();                  // 3254 kN
double safetyFactor = mooring.getBreakingStrengthSafetyFactor(); // 4.60
double offset = mooring.getMaxOffset();                          // 30.6 m
double outerForce = mooring.getDesignExternalForce();            // 1837 kN on the platform
double stiffness = mooring.getRestoringStiffness();              // 96.3 kN/m, all lines together
```

The same chain and horizontal force in deeper water:

| Water depth, m | Anchor radius, m | Tension, kN | Safety factor |
|---|---|---|---|
| 265 | 1500 | 3254 | 4.60 |
| 500 | 2500 | 3962 | 3.77 |
| 1000 | 3500 | 5469 | 2.73 |

- **Vertical force:** it is calculated. `setDesignVerticalForce` is not used for chain and wire rope.
- **Offset:** without `setPretensionHorizontalForce` the lines are taken as slack before the load. The offset is then an
  upper limit (188 m in the example).
- **Stiffness and outer force:** the lines are spread evenly, and the platform moves straight away from one anchor.
  `getLineStiffness` gives the most loaded line alone.
- **Short lines:** when no part of the line rests on the seabed, it also lifts the anchor. See
  `getAnchorVerticalForce`. A normal drag anchor can not take uplift.
- **Drawing:** `getCatenaryProfile` goes from the fairlead to the anchor.
- `run` stops with an `IllegalArgumentException` when the input can not describe a mooring, for example when the water
  is not deeper than the fairlead.

### Polyester and Chain-Polyester-Chain

Here the vertical force at the fairlead is an input, `setDesignVerticalForce`. If it is too low to carry the line, the
tension is too low and the safety factor too high. Check `isVerticalForceSufficient` after `run`. Stiffness, outer force
and offset depend on the stretch of the rope, which is not modelled, and are `NaN`.

---

## Flow Assurance Considerations

### Hydrate Risk Assessment

```java
// Check hydrate formation temperature along flowline
ThermodynamicOperations ops = new ThermodynamicOperations(
    mainFlowline.getOutletStream().getFluid()
);

// Calculate hydrate equilibrium
ops.hydrateFormationTemperature();
double hydrateTemp = ops.getThermoSystem().getTemperature() - 273.15;
double arrivalTemp = mainFlowline.getOutletStream().getTemperature() - 273.15;

System.out.println("Hydrate formation temp: " + hydrateTemp + " °C");
System.out.println("Arrival temp: " + arrivalTemp + " °C");

if (arrivalTemp < hydrateTemp + 5.0) {
    System.out.println("WARNING: Operating close to hydrate curve!");
    System.out.println("Consider: MEG injection, insulation, or heating");
}
```

### Cool-Down Analysis

```java
// Estimate time to reach hydrate temperature after shutdown
double fluidHeatCapacity = 2500.0;  // J/kg-K (typical)
double fluidMass = 50000.0;  // kg (in flowline)
double seabedTemp = 4.0;  // °C
double initialTemp = arrivalTemp;
double targetTemp = hydrateTemp;

double uValue = 5.0;  // W/m²-K (insulated flowline)
double area = Math.PI * 0.254 * mainFlowline.length;  // Surface area

// Time constant
double tau = fluidMass * fluidHeatCapacity / (uValue * area);

// Time to reach hydrate temperature
double coolDownTime = -tau * Math.log((targetTemp - seabedTemp) / 
                                       (initialTemp - seabedTemp));

System.out.println("Cool-down time to hydrate temp: " + 
    (coolDownTime / 3600.0) + " hours");
```

### Wax Deposition Check

```java
// Check if operating below WAT
WaxCharacterise waxChar = new WaxCharacterise(fluid);
waxChar.getModel().addTBPWax();

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.calcWAT();
double wat = ops.getThermoSystem().getTemperature() - 273.15;

if (arrivalTemp < wat) {
    System.out.println("WARNING: Operating below WAT!");
    System.out.println("WAT: " + wat + " °C");
    System.out.println("Arrival temp: " + arrivalTemp + " °C");
    System.out.println("Wax deposition likely - consider wax management");
}
```

---

## Design Applications

### Tieback Distance Analysis

```java
// Evaluate maximum tieback distance for given constraints
double minArrivalTemp = hydrateTemp + 5.0;  // 5°C margin above hydrate
double maxFlowlineLength = 0.0;

for (double length = 1000; length <= 50000; length += 1000) {
    SimpleFlowLine testFlowline = new SimpleFlowLine("Test", wellheadStream);
    testFlowline.length = length;
    testFlowline.run();
    
    double arrTemp = testFlowline.getOutletStream().getTemperature() - 273.15;
    
    if (arrTemp >= minArrivalTemp) {
        maxFlowlineLength = length;
    } else {
        break;
    }
}

System.out.println("Maximum tieback without heating: " + 
    (maxFlowlineLength / 1000.0) + " km");
```

### Back Pressure Calculation

```java
// Calculate required wellhead pressure for target arrival pressure
double targetArrivalPressure = 30.0;  // bara
double flowlinePressureDrop = 
    wellheadStream.getPressure() - mainFlowline.getOutletStream().getPressure();

double requiredWHP = targetArrivalPressure + flowlinePressureDrop;
System.out.println("Required wellhead pressure: " + requiredWHP + " bara");

// Check against reservoir deliverability
double reservoirPressure = 250.0;  // bara
double PI = 15.0;  // m³/d/bar
double maxRate = PI * (reservoirPressure - requiredWHP);
System.out.println("Maximum rate at this back pressure: " + maxRate + " m³/d");
```

---

## See Also

- [Pipelines](pipelines) - General pipeline modeling
- [Wells](wells) - Well modeling
- [Flow Assurance](../../pvtsimulation/flow_assurance_overview) - Hydrate and wax management
- [Networks](networks) - Network modeling
