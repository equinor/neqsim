---
title: Dynamic Simulation Guide
description: Comprehensive guide to transient and dynamic simulation in NeqSim.
---

# Dynamic Simulation Guide

Comprehensive guide to transient and dynamic simulation in NeqSim.

## Table of Contents
- [Overview](#overview)
- [Steady-State vs Transient Mode](#steady-state-vs-transient-mode)
- [Basic Transient Setup](#basic-transient-setup)
- [Time Stepping](#time-stepping)
- [Equipment with Transient Support](#equipment-with-transient-support)
- [Control Systems](#control-systems)
- [Pipeline Dynamics](#pipeline-dynamics)
- [Vessel Depressurization](#vessel-depressurization)
- [Calculation Identifiers](#calculation-identifiers)
- [Best Practices](#best-practices)
- [Separator and fixed-discharge compression reference train](#separator-and-fixed-discharge-compression-reference-train)
- [Well-to-export control and shutdown](#well-to-export-control-and-shutdown)
- [Examples](#examples)
- [Related Documentation](#related-documentation)

---

## Overview

NeqSim supports both **steady-state** and **transient (dynamic)** simulation modes. Dynamic simulation enables modeling of:

- **Process Dynamics**: Startup, shutdown, upset conditions
- **Control Systems**: PID controllers responding to disturbances
- **Flow Transients**: Slug flow, pressure waves, liquid accumulation
- **Depressurization**: Blowdown, emergency relief scenarios
- **Reservoir Depletion**: Time-dependent production

### When to Use Dynamic Simulation

| Scenario | Mode |
|----------|------|
| Design calculations | Steady-state |
| Equipment sizing | Steady-state |
| Controller tuning | Transient |
| Startup/shutdown analysis | Transient |
| Safety studies (blowdown) | Transient |
| Slug catcher sizing | Transient |
| Training simulators | Transient |

---

## Steady-State vs Transient Mode

### Steady-State Mode (Default)

In steady-state mode, each `run()` call calculates the equilibrium solution assuming constant boundary conditions:

```java
ProcessSystem process = new ProcessSystem();
process.add(stream);
process.add(separator);
process.add(compressor);

// Steady-state - each run() finds equilibrium
process.run();
```

### Transient Mode

In transient mode, equipment remembers state between time steps. Enable by setting `setCalculateSteadyState(false)`:

```java
// Enable transient mode on equipment
separator.setCalculateSteadyState(false);
pipeline.setCalculateSteadyState(false);

// Time step through simulation
for (int step = 0; step < 100; step++) {
    process.runTransient(1.0, UUID.randomUUID());  // 1 second time step
}
```

### Key Differences

| Aspect | Steady-State | Transient |
|--------|--------------|-----------|
| State memory | None | Equipment retains state |
| Method | `run()` | `runTransient(dt, id)` |
| Holdup | Ignored | Tracked (level, pressure) |
| Controllers | Converged | Time-stepping response |
| Initialization | Automatic | Requires steady-state first |

---

## Basic Transient Setup

### Step-by-Step Setup

```java
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;
import java.util.UUID;

// 1. Create thermodynamic system
SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
fluid.addComponent("methane", 0.9);
fluid.addComponent("ethane", 0.1);
fluid.setMixingRule("classic");

// 2. Build process flowsheet
Stream feed = new Stream("Feed", fluid);
feed.setFlowRate(1000.0, "kg/hr");

Separator separator = new Separator("V-100", feed);
separator.setInternalDiameter(2.0);
separator.setSeparatorLength(5.0);

ThrottlingValve gasValve = new ThrottlingValve("Gas Valve", separator.getGasOutStream());
gasValve.setOutletPressure(20.0, "bara");

ThrottlingValve liquidValve = new ThrottlingValve("Liq Valve", separator.getLiquidOutStream());
liquidValve.setOutletPressure(20.0, "bara");

// 3. Create process system
ProcessSystem process = new ProcessSystem();
process.add(feed);
process.add(separator);
process.add(gasValve);
process.add(liquidValve);

// 4. Initialize with steady-state
process.run();
System.out.println("Initial level: " + separator.getLiquidLevel());

// 5. Switch to transient mode
separator.setCalculateSteadyState(false);

// 6. Run transient simulation
UUID calcId = UUID.randomUUID();
double dt = 1.0;  // 1 second time step

for (int step = 0; step < 60; step++) {
    process.runTransient(dt, calcId);

    if (step % 10 == 0) {
        System.out.printf("t=%d s, Level=%.3f m, P=%.2f bara%n",
            step, separator.getLiquidLevel(), separator.getPressure());
    }
}
```

---

### Stepping with a Python unit operation

By default the first transient step takes a deep copy for `reset()`. A Python `unitop` registered through
JPype cannot be serialized by Java. If the caller can rebuild the process and its Python state for a restart,
disable **automatic initial-state capture** before the first step. The ordinary process loop still advances
the clock and dispatches the registered units with a shared calculation identifier per step.

```python
# ps contains the feed, Python unit and downstream valve in execution order.
ps.run()
ps.setAutomaticInitialStateSnapshotEnabled(False)
ps.setTimeStep(5.0)
ps.runTransient()
```

Without a stored snapshot, `reset()` raises an exception. The setting preserves existing snapshots. If capture
is re-enabled and no snapshot exists, the next step captures its starting state. Explicit `storeInitialState()`
and `copy()` still require a serializable graph. Transactional stepping and adaptive rollback have separate
checkpoint requirements. This option does not make Python state rollback-capable.

On older releases without this setter, step the units explicitly in process order using the same calculation
identifier for each unit in a step. The caller then manages timing and events.

## Time Stepping

### Choosing Time Step Size

The time step should be small enough to capture dynamics but large enough for efficiency:

| Application | Typical Time Step |
|-------------|-------------------|
| Fast control loops | 0.1 - 1.0 s |
| Separator level control | 1.0 - 10.0 s |
| Pipeline transients | 0.5 - 5.0 s |
| Reservoir depletion | 3600 s (1 hour) to 86400 s (1 day) |
| Blowdown studies | 0.1 - 1.0 s |

### CFL Condition for Pipelines

For pipeline transients, the time step should satisfy the CFL (Courant-Friedrichs-Lewy) condition:

$$\Delta t \leq \frac{\Delta x}{v + c}$$

Where:
- Δx = segment length
- v = flow velocity
- c = speed of sound

### Variable Time Stepping

```java
double t = 0;
double tEnd = 3600;  // 1 hour
double dt = 1.0;

while (t < tEnd) {
    process.runTransient(dt, calcId);

    // Adjust time step based on rate of change
    double rateOfChange = Math.abs(separator.getLiquidLevel() - previousLevel) / dt;
    if (rateOfChange > 0.1) {
        dt = Math.max(0.1, dt / 2);  // Decrease time step
    } else if (rateOfChange < 0.01) {
        dt = Math.min(10.0, dt * 1.5);  // Increase time step
    }

    t += dt;
    previousLevel = separator.getLiquidLevel();
}
```

---

## Equipment with Transient Support

### Separators

```java
Separator separator = new Separator("V-100", feed);
separator.setInternalDiameter(2.0);
separator.setSeparatorLength(5.0);
separator.setLiquidLevel(0.5);  // Initial level (m)
separator.setCalculateSteadyState(false);

// During transient, level changes based on in/out flow imbalance
separator.runTransient(dt, id);
double newLevel = separator.getLiquidLevel();
```

#### Empty and full vessel

A `Separator` or `ThreePhaseSeparator` keeps the mass balance when it runs empty or full:

- **Empty (gas blow-by):** when the liquid outlet takes more than the liquid in the vessel, gas fills the rest of
  the flow. The valve after the vessel then gets two-phase flow or gas, and the pressure in the vessel falls. In a
  three-phase separator, oil follows the water through the water outlet, and gas follows the oil.
- **Full (carry-over):** when the liquid fills more than 95 % of the volume, the liquid above that leaves
  with the gas, spread over 10 s. The reported level stops at this point.

An outlet stream that was dry from the start stays dry.

`getTransientMassBalanceError()` gives the mass in the vessel minus the start mass and all flow in and out, in kg.
`getTransientMassBalanceErrorFraction()` gives it as part of the mass in the vessel. A warning is logged above
0.1 %. The MCP tool `runDynamic` has the values in `separatorMassBalance`.

#### Entrainment in Transient Mode

When enhanced entrainment calculation is enabled, the separator recalculates entrainment
fractions at every timestep using the live post-flash vessel state. Outlet stream
compositions are modified via a cloned system, preserving the vessel mass balance:

```java
Separator separator = new Separator("V-100", feed);
separator.setInternalDiameter(2.0);
separator.setSeparatorLength(5.0);
separator.setLiquidLevel(0.5);
separator.setEnhancedEntrainmentCalculation(true);  // Enable physics-based entrainment
separator.setCalculateSteadyState(false);
separator.run();

UUID id = UUID.randomUUID();
for (int step = 0; step < 3600; step++) {
    separator.runTransient(1.0, id);
    // Outlet gas now contains entrained liquid computed from DSD + vessel geometry
    double oilInGas = separator.getPerformanceCalculator().getOilInGasFraction();
}
```

The same applies to `ThreePhaseSeparator`, which tracks all six entrainment paths
(oil-in-gas, water-in-gas, gas-in-oil, gas-in-water, oil-in-water, water-in-oil).

For the complete calculation chain, calibration options, and internals database, see the
[Enhanced Separator Entrainment Modeling](../process/equipment/separator-entrainment-modeling.md#dynamic-simulation-integration)
guide.

### Pipelines (PipeBeggsAndBrills)

```java
PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("Pipeline", feed);
pipe.setLength(10000);  // 10 km
pipe.setDiameter(0.3);  // 0.3 m
pipe.setNumberOfIncrements(50);
pipe.setCalculateSteadyState(false);

// Transient tracks pressure waves and liquid holdup
pipe.runTransient(dt, id);
```

### Tanks

```java
Tank tank = new Tank("T-100", feed);
tank.setVolume(100.0);  // m³
tank.setCalculateSteadyState(false);

// Tank pressure/composition evolves based on in/out flows
tank.runTransient(dt, id);
```

This tank is a closed vessel. For an atmospheric storage tank, where the level is
the result, call `setVentPressure` and `setInitialLiquidLevel` before the first
`run()`. See [Storage tanks](../process/equipment/tanks).

### Compressors

```java
Compressor comp = new Compressor("K-100", feed);
comp.setOutletPressure(100.0, "bara");

// Enable dynamic features (state machine, events)
comp.setDynamicSimulationEnabled(true);
comp.setRotorInertia(100.0);  // kg·m²

// Compressor responds to speed changes, surge, etc.
comp.runTransient(dt, id);
```

### Reservoirs

```java
SimpleReservoir reservoir = new SimpleReservoir("Field");

// Initial phase volumes are in-situ m³: gas, oil, and water.
reservoir.setReservoirFluid(fluid, 20.0e6, 0.0, 0.0);

StreamInterface producer = reservoir.addGasProducer("GP-1");
producer.setFlowRate(5.0, "MSm3/day");

UUID id = UUID.randomUUID();

// Use the same calculation identifier for initialization and the transient step.
reservoir.run(id);
reservoir.runTransient(86400.0, id);
double remainingGas = reservoir.getGasInPlace("Sm3");
```

---

## Control Systems

### Adding Controllers for Dynamic Simulation

Controllers require transmitters to measure process variables:

```java
// Level transmitter
LevelTransmitter levelTransmitter = new LevelTransmitter("LT-100", separator);
levelTransmitter.setMinimumValue(0.0);
levelTransmitter.setMaximumValue(2.0);

// Level controller
ControllerDeviceBaseClass levelController = new ControllerDeviceBaseClass("LC-100");
levelController.setTransmitter(levelTransmitter);
levelController.setControllerSetPoint(0.5);  // 0.5 m target level
levelController.setControllerParameters(0.5, 100.0, 0.0);  // Kp, Ti, Td
levelController.setReverseActing(true);  // Open valve to lower level

// Connect controller to valve
liquidValve.setController(levelController);
```

### Pressure Controller

```java
// Pressure transmitter
PressureTransmitter pressureTransmitter = new PressureTransmitter("PT-100", separator);
pressureTransmitter.setMinimumValue(0.0);
pressureTransmitter.setMaximumValue(100.0);

// Pressure controller
ControllerDeviceBaseClass pressureController = new ControllerDeviceBaseClass("PC-100");
pressureController.setTransmitter(pressureTransmitter);
pressureController.setControllerSetPoint(50.0);  // 50 bara target
pressureController.setControllerParameters(1.0, 50.0, 0.0);

gasValve.setController(pressureController);
```

### Flow Controller

```java
// Volume flow transmitter
VolumeFlowTransmitter flowTransmitter = new VolumeFlowTransmitter("FT-100", feed);
flowTransmitter.setMeasuredPhase("gas");
flowTransmitter.setMinimumValue(0.0);
flowTransmitter.setMaximumValue(10000.0);

ControllerDeviceBaseClass flowController = new ControllerDeviceBaseClass("FC-100");
flowController.setTransmitter(flowTransmitter);
flowController.setControllerSetPoint(5000.0);  // Target flow
flowController.setControllerParameters(0.1, 200.0, 0.0);

inletValve.setController(flowController);
```

### Controller Tuning

```java
// PID parameters
double Kp = 1.0;    // Proportional gain
double Ti = 100.0;  // Integral time (seconds)
double Td = 0.0;    // Derivative time (seconds)

controller.setControllerParameters(Kp, Ti, Td);

// Action direction
controller.setReverseActing(true);   // Increase output to decrease PV
controller.setReverseActing(false);  // Increase output to increase PV
```

With an explicit engineering unit (for example, `setControllerSetPoint(50.0, "bara")`),
the controller uses velocity-form PID: each step adds the proportional change,
the integral increment, and the change in the derivative contribution to the
previous output. Once an error stops changing, derivative action disappears;
with a derivative filter it decays gradually. Switching `setReverseActing`
between `true` and `false` takes effect on the next automatic control step.

### System-Level Controller Registration

In addition to attaching controllers to individual equipment, controllers can be registered directly on the `ProcessSystem`. During each `runTransient()` call, the system automatically scans and executes all registered controllers **after** all equipment has been stepped and **before** measurements are collected:

```java
// Register controllers at system level
process.add(levelController);
process.add(pressureController);

// During runTransient(), execution order is:
// 1. Equipment runTransient() (in insertion/graph order)
// 2. System-level controller runTransient() (automatic scan)
// 3. Measurement devices
```

This is useful when a controller is shared across multiple equipment or when you want a clear separation between the process model and the control layer. Controllers embedded on individual equipment (via `setController()`) continue to work as before — the system-level scan is additive.

### Named Controller Map on Equipment

Equipment supports multiple named controllers via a tag-based map:

```java
// Attach multiple controllers to one piece of equipment
valve.addController("LC-100", levelController);
valve.addController("PC-200", pressureController);

// Retrieve by tag
ControllerDeviceInterface lc = valve.getController("LC-100");

// List all controllers on this equipment
Collection<ControllerDeviceInterface> all = valve.getControllers();
```

See [Controllers](../process/controllers#named-controller-map) for full details.

---

## Pipeline Dynamics

### Transient Multiphase Flow

The `TransientPipe` class provides drift-flux based transient simulation:

```java
import neqsim.fluidmechanics.flowsystem.twophaseflowsystem.twophasepipeflowsystem.TwoPhasePipeFlowSystem;

// Create transient pipeline
TransientPipe pipeline = new TransientPipe("FL-100", feed);
pipeline.setLength(5000.0);  // 5 km
pipeline.setDiameter(0.25);
pipeline.setNumberOfNodes(50);
pipeline.setElevationProfile(elevations);  // Terrain effects

// Configure flow regime detection
pipeline.setFlowRegimeDetectionMethod("mechanistic");

// Run transient
pipeline.setCalculateSteadyState(false);
for (int step = 0; step < 600; step++) {
    pipeline.runTransient(1.0, id);

    // Track slugs
    SlugTracker slugs = pipeline.getSlugTracker();
    System.out.println("Active slugs: " + slugs.getSlugCount());
}
```

### Slug Tracking

```java
// Get slug statistics
SlugTracker tracker = pipeline.getSlugTracker();

int slugCount = tracker.getSlugCount();
double avgSlugLength = tracker.getAverageSlugLength();
double maxSlugVolume = tracker.getMaxSlugVolume();
double slugFrequency = tracker.getSlugFrequency();

System.out.printf("Slugs: %d, Avg length: %.1f m, Frequency: %.2f /min%n",
    slugCount, avgSlugLength, slugFrequency * 60);
```

---

## Vessel Depressurization

### Blowdown Simulation

```java
// Create vessel with initial conditions
SystemInterface vesselFluid = new SystemSrkEos(350.0, 100.0);
vesselFluid.addComponent("methane", 0.8);
vesselFluid.addComponent("ethane", 0.15);
vesselFluid.addComponent("propane", 0.05);
vesselFluid.setMixingRule("classic");

Tank vessel = new Tank("V-100", vesselFluid);
vessel.setVolume(50.0);  // 50 m³

// Blowdown valve to atmosphere
ThrottlingValve blowdownValve = new ThrottlingValve("BDV", vessel.getOutletStream());
blowdownValve.setOutletPressure(1.5, "bara");
blowdownValve.setCv(50.0);

ProcessSystem blowdown = new ProcessSystem();
blowdown.add(vessel);
blowdown.add(blowdownValve);

// Initialize
blowdown.run();
vessel.setCalculateSteadyState(false);

// Run blowdown for 15 minutes
UUID id = UUID.randomUUID();
double dt = 0.5;  // 0.5 second steps

ArrayList<double[]> results = new ArrayList<>();
for (double t = 0; t <= 900; t += dt) {
    blowdown.runTransient(dt, id);

    results.add(new double[] {
        t,
        vessel.getPressure(),
        vessel.getTemperature() - 273.15,  // °C
        blowdownValve.getFlowRate("kg/hr")
    });
}

// Report minimum temperature (for MDMT assessment)
double minTemp = results.stream()
    .mapToDouble(r -> r[2])
    .min()
    .orElse(Double.NaN);

System.out.println("Minimum temperature: " + minTemp + " °C");
```

### Fire Case Depressurization

Two fire models are available:

**Constant Flux** — legacy model that adds heat directly to the gas energy balance:

```java
vessel.setFireCase(true);
vessel.setFireHeatFlux(75.0, "kW/m2");    // API 521 pool fire
vessel.setWettedSurfaceFraction(0.5);
```

**Stefan-Boltzmann** — physically correct model applying fire heat to the outer wall
surface with radiation and convection:

```java
vessel.setFireType(FireType.SCANDPOWER_JET);  // 100 kW/m2 jet fire preset
vessel.setWettedSurfaceFraction(1.0);
```

See [Vessel Depressurization - Fire Case Modeling](../process/equipment/vessel_depressurization.md#fire-case-modeling) for full details, presets, and custom parameters.

```java
for (double t = 0; t <= 900; t += dt) {
    vessel.runTransient(dt, id);

    // Check for two-phase relief (wetted surface)
    double liquidFraction = vessel.getLiquidVolumeFraction();
    if (liquidFraction > 0) {
        System.out.println("Two-phase relief at t=" + t);
    }
}
```

---

## Calculation Identifiers

### Why IDs Matter

The calculation identifier (UUID) ensures all equipment in a process system is synchronized during transient runs:

```java
UUID calcId = UUID.randomUUID();

// All equipment should have same ID after runTransient
process.runTransient(dt, calcId);

// Verify synchronization
for (ProcessEquipmentInterface eq : process.getUnitOperations()) {
    if (!eq.getCalculationIdentifier().equals(calcId)) {
        System.err.println("Equipment out of sync: " + eq.getName());
    }
}
```

### Detecting Stale States

```java
// After transient step, check all equipment updated
UUID expectedId = process.getCalculationIdentifier();

boolean allSynced = true;
for (ProcessEquipmentInterface eq : process.getUnitOperations()) {
    if (!eq.getCalculationIdentifier().equals(expectedId)) {
        allSynced = false;
        System.err.println("Stale: " + eq.getName());
    }
}

if (!allSynced) {
    // Reinitialize process
    process.run();
}
```

---

## Best Practices

### 1. Always Initialize with Steady-State

```java
// CORRECT: Initialize first
process.run();  // Steady-state initialization
separator.setCalculateSteadyState(false);
process.runTransient(dt, id);

// WRONG: Skip initialization
separator.setCalculateSteadyState(false);
process.runTransient(dt, id);  // May fail or give wrong results
```

### 2. Set Transient Mode on Dynamic Equipment Only

```java
// Equipment that needs transient mode:
separator.setCalculateSteadyState(false);  // Has holdup
tank.setCalculateSteadyState(false);       // Has volume
pipeline.setCalculateSteadyState(false);   // Has segments

// Equipment that typically stays steady-state:
// - Streams (boundary conditions)
// - Heat exchangers (fast thermal equilibrium)
// - Compressors (unless modeling inertia)
```

### 3. Match Controller Time Constants to Time Step

```java
double dt = 1.0;  // 1 second time step

// Controller integral time should be >> dt
double Ti = 100.0;  // 100 seconds >> 1 second

// Avoid Ti close to dt (causes oscillation)
// Ti = 1.0 would be problematic with dt = 1.0
```

### 4. Log Key Variables for Debugging

```java
try (PrintWriter log = new PrintWriter("transient.csv")) {
    log.println("time,pressure,temperature,level,flow");

    for (double t = 0; t < tEnd; t += dt) {
        process.runTransient(dt, id);

        log.printf("%.1f,%.2f,%.2f,%.3f,%.1f%n",
            t,
            separator.getPressure(),
            separator.getTemperature("C"),
            separator.getLiquidLevel(),
            gasValve.getFlowRate("kg/hr"));
    }
}
```

### 5. Use try-finally for Clean Shutdown

```java
try {
    process.run();
    separator.setCalculateSteadyState(false);

    for (int step = 0; step < 100; step++) {
        process.runTransient(dt, id);
    }
} finally {
    // Reset to steady-state for future runs
    separator.setCalculateSteadyState(true);
}
```

---

## Separator and fixed-discharge compression reference train

The public synthetic fixture `SeparatorCompressionReferenceTrainTest` connects
a dynamic wet-gas separator to a pressure control valve and a pressure-specified
compressor. It uses the SRK classic mixing rule and the composition from
`SeparatorPressureControlChainTest`. The base feed is 20 kg/s at 288.15 K and
55 bara. V-101 is a 2.2 m diameter by 7 m long cylinder, initially half full by
liquid height. LV-101 and PCV-101 discharge into 40 and 45 bara boundaries.
K-101 operates at 70 bara with an assumed isentropic efficiency of 0.75.
PT-101 supplies a held pressure sample to PIC-101, with gain 6, integral time
30 s, zero derivative time and a 5–95% controller output range. PCV-101 has a 4 s
travel time constant. These are declared fixture inputs.

| Case | Event at 5 s | Tags used to evaluate the response |
| --- | --- | --- |
| Healthy loop | Feed increases from 20 to 24 kg/s | FEED-101, V-101, PT-101, PIC-101, PCV-101, K-101 |
| Frozen transmitter | Same feed step, with PT-101 held at its 55 bara setpoint | FEED-101, V-101, PT-101, PCV-101, K-101 |
| Blocked gas path | Hard isolation at PCV-101 with the feed held at 20 kg/s | V-101, PCV-101, K-101 |

Run the fixture from a source checkout:

```sh
./mvnw -pl :neqsim-process -am -Dtest=SeparatorCompressionReferenceTrainTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

The fixture compares 0.5 and 0.25 s fixed grids over 30 s. It integrates the
**actual** separator pressure error in bar·s using the trapezoidal rule, so a
frozen transmitter does not hide pressure error. The two grids must agree
within 0.5 bar for peak pressure and 5 bar·s for integrated error. The healthy
loop must reduce the peak pressure and integrated error versus the frozen
transmitter under the same feed step. The blocked gas path must produce zero
compressor flow and shaft work. The first zero-flow result is expected at the
end of the first physical step following isolation, which is also the first
possible sample on each grid.

The discrete conservation check independently sums the start-of-step inlet and
outlet component rates and enthalpy rates for V-101, then compares the result
with the accepted inventory. It uses the existing separator pressure-chain
bounds of 1e-8 mol per component, 5e-6 relative internal energy and 1e-6 relative
fixed volume. At K-101, inlet and outlet component rates must agree and shaft
work must equal the adiabatic enthalpy-rise rate to 0.1 W under the declared
fixed-efficiency calculation. The rejection test compares live pressure,
level, held measurement, valve travel, compressor flow and shaft work after
rollback/replay and Java serialization.

Representative 0.25 s results for the declared fixture:

| Case | Peak V-101 pressure (bara) | Actual pressure IAE (bar·s) | Final gas export (kg/s) | Final compressor work (kW) |
| --- | ---: | ---: | ---: | ---: |
| Healthy loop | 55.8357 | 14.8636 | 11.0570 | 763.196 |
| Frozen transmitter | 56.5858 | 21.8845 | 9.9336 | 684.878 |
| Blocked gas path | 64.2286 | 115.2412 | 0 | 0 |

The largest pressure-peak difference between grids was 0.0874 bar in the
blocked case. First zero export was observed at 5.25 s on the 0.25 s grid and
5.50 s on the 0.5 s grid.

The blocked response is an unmitigated plant-model result. No relief, automatic
isolation, disposal system, independent protection channel or site limit is
modeled. The suction pressure is imposed by the valve outlet and the compressor
responds algebraically. This fixture leaves pressure feedback from a dynamic
suction volume, compressor-map/rotor trips, utility losses, valve failure and
relief/blowdown/flare interaction for separately qualified cases. The 30 s window
does not establish controller settling time. The component and energy checks
are local discrete and algebraic balances for the declared model.

## Well-to-export control and shutdown

`neqsim.process.util.scenario.WellToExportDynamics` builds a synthetic field with a separate Vogel well,
short Beggs-Brill gathering line and pressure-reducing choke per producer. All producers feed a finite
host separator. Oil flows through a level valve and cooler to a 50 bara export pump. Each parallel
gas train has its own suction and discharge inventories, compressor map, aftercooler, non-return
valve, anti-surge recycle and export isolation. Equipment tags within a compressor package are
local to its train.

Construct `WellToExportDynamics(12, 2)` for twelve wells and two duty trains, or use the no-argument
constructor for one well and one train. Both configurations share the same total nominal well rate
of 0.55 MSm³/day. Call `plant.runTransient(0.1)` for each 0.10 s interval. Use `getGathering()`,
`getHost()`, `getOilExport()` and `getGasTrains()` to read the live equipment and change boundaries.
Advance the assembled plant as a whole so each parallel withdrawal is calculated from the same
starting pressure and is counted once in the host inventory.

| Function | Measured input and simulated response |
|---|---|
| Production control | Host pressure regulates the train inlet valves. Host liquid level regulates the oil export valve. The oil cooler supplies a 285 K pump suction. |
| Compressor control | Discharge pressure controls shaft speed. Aftercooler temperature controls cooling, and scrubber levels control liquid drains. Measured map margin commands the recycle valve. |
| Compressor package trip | Local high discharge pressure, high cooled-gas temperature, high suction/discharge level, or the package push button trips the driver, closes its inlet and export valves, and opens its recycle. Other trains keep their own protection state. |
| Plant shutdown | Independent host sensors trip at 36 bara or 0.80 level fraction. Either trip or the plant push button commands well shut-in, oil valve closure, oil pump and compressor trips, and host blowdown. |
| Mechanical pressure relief | A separate host PSV starts lifting at 38 bara and reaches full opening at 40 bara. Both relief and blowdown withdraw actual gas to a specified 3 bara disposal boundary. |

The single-train regression reduces well deliverability, raises gas-export backpressure and then
trips the plant. It compares every component entering and leaving against the summed change in
vessel holdup at each step, using both 0.10 s and 0.05 s. A second case trips just one train while
twelve wells continue producing. Run `./mvnw -Dtest=WellToExportDynamicsTest test` to reproduce them.

In dynamic mode, `WellFlow` re-evaluates a selected Vogel, Fetkovich, backpressure, tabulated or
multilayer production model at each step. With an explicit production index and prescribed outlet
pressure it also reads the current pressure specification. Repeated algebraic evaluations with one
physical step identifier advance the well clock once.

In a 30 s replay with twelve wells and two trains, each train exported 2.32 kg/s before a local
trip at 3 s. At 15 s the tripped train exported zero, the operating train exported 2.34 kg/s and
the host separator had risen from 32.00 to 34.02 bara. A plant ESD at 15 s stopped oil and gas
export; at 30 s the separator was at 33.12 bara and its blowdown valve discharged 0.607 kg/s.

The synthetic SRK fluid contains methane, ethane, propane and n-heptane. The calculations cover
short-duration oil and gas handling. Reservoir pressure is prescribed, and shut-in removes well
drawdown immediately. The gathering lines use steady hydraulics at each step. Export and disposal
pressures are boundary conditions. Long-line inventory, water handling, oil stabilization to a sales
specification, flare-network backpressure and site-specific protection performance require separate models.
The fixed-step assembly does not support plant-wide adaptive retries or transactional rollback.

## Examples

### Example 1: Feed Rate Step Change

```java
// Initialize at 1000 kg/hr
feed.setFlowRate(1000.0, "kg/hr");
process.run();
separator.setCalculateSteadyState(false);

// Step change to 1500 kg/hr
feed.setFlowRate(1500.0, "kg/hr");

// Observe response
for (int step = 0; step < 300; step++) {
    process.runTransient(1.0, id);
    System.out.printf("t=%d s, Level=%.3f m%n", step, separator.getLiquidLevel());
}
```

### Example 2: Slug Arrival at Separator

See [transient_slug_separator_control_example.md](../examples/transient_slug_separator_control_example)

### Example 3: Compressor Startup

```java
Compressor comp = new Compressor("K-100", feed);
comp.setDynamicSimulationEnabled(true);
comp.setRotorInertia(150.0);

// Start from standby
comp.setState(CompressorState.STANDBY);
process.run();

// Initiate startup
comp.startStartupSequence();

for (int step = 0; step < 600; step++) {
    process.runTransient(0.5, id);

    System.out.printf("t=%.1f s, Speed=%.0f RPM, State=%s%n",
        step * 0.5,
        comp.getSpeed(),
        comp.getState());

    if (comp.getState() == CompressorState.RUNNING) {
        System.out.println("Startup complete at t=" + step * 0.5 + " s");
        break;
    }
}
```

---

## Related Documentation

### Core Transient Documentation
- [Process Transient Simulation Guide](../wiki/process_transient_simulation_guide) - Control loop patterns
- [Pipeline Transient Simulation](../wiki/pipeline_transient_simulation) - PipeBeggsAndBrills details
- [Transient Multiphase Pipe](../wiki/transient_multiphase_pipe) - Drift-flux model

### Equipment-Specific
- [Compressor Dynamic Features](../process/equipment/compressor_curves#dynamic-simulation-features) - State machines, events
- [Controllers](../process/controllers) - PID control for dynamics
- [Separators](../process/equipment/separators) - Level tracking
- [Separator Entrainment Modeling](../process/equipment/separator-entrainment-modeling#dynamic-simulation-integration) - Physics-based entrainment in transient mode

### Interactive Notebooks (Google Colab)

These Colab notebooks provide hands-on dynamic simulation examples:

| Notebook | Description |
|----------|-------------|
| [Dynamic Simulation Basics](https://colab.research.google.com/github/EvenSol/NeqSim-Colab/blob/master/notebooks/process/dynamicsimul.ipynb) | Introduction to transient simulation |
| [Dynamic Compressor](https://colab.research.google.com/github/EvenSol/NeqSim-Colab/blob/master/notebooks/process/dynamiccompressor.ipynb) | Compressor dynamics and control |
| [Single Component Dynamics](https://colab.research.google.com/github/EvenSol/NeqSim-Colab/blob/master/notebooks/process/singlecomponent.ipynb) | Single component transient behavior |
| [Dynamic Separator](https://colab.research.google.com/github/EvenSol/NeqSim-Colab/blob/master/notebooks/process/dynsep.ipynb) | Separator level dynamics and control |

### Local Examples
- [Transient Slug Separator Control](../examples/transient_slug_separator_control_example)
- [ESP Pump Tutorial](https://github.com/equinor/neqsim/blob/master/docs/examples/ESP_Pump_Tutorial.ipynb)
- [Dynamic Separator Entrainment](https://github.com/equinor/neqsim/blob/master/examples/notebooks/separator_dynamic_entrainment.ipynb) - Transient entrainment with physics-based model

### Process Logic
- [Process Logic Framework](process_logic_framework) - runTransient integration
- [Integrated Workflow Guide](INTEGRATED_WORKFLOW_GUIDE) - Transient scenario analysis
