---
title: Recycles
description: Documentation for recycle handling in NeqSim process simulation.
---

Documentation for recycle handling in NeqSim process simulation.

## Table of Contents
- [Overview](#overview)
- [Recycle Class](#recycle-class)
- [Steady-to-Dynamic Handoff](#steady-to-dynamic-handoff)
- [Convergence](#convergence)
- [Acceleration Methods](#acceleration-methods)
- [Usage Examples](#usage-examples)

---

## Overview

**Location:** `neqsim.process.equipment.util`

**Classes:**
| Class | Description |
|-------|-------------|
| `Recycle` | Main recycle handler |
| `RecycleController` | Advanced recycle control |
| `AccelerationMethod` | Convergence acceleration |
| `BroydenAccelerator` | Broyden's method acceleration |

Recycles handle iterative loops in process flowsheets where a downstream stream feeds back into an upstream unit. Common examples:
- Solvent recycle in absorption
- Reactor recycle for conversion
- Distillation reflux
- Heat integration loops

---

## Recycle Class

### Basic Usage

```java
import neqsim.process.equipment.util.Recycle;

// Create recycle
Recycle recycle = new Recycle("Solvent Recycle");

// Add the stream coming from downstream
recycle.addStream(returnStream);

// Set where the recycle feeds into
recycle.setOutletStream(feedMixer);

// Add to process
process.add(recycle);
process.run();
```

### How Recycles Work

1. **Initial Estimate**: Process runs with assumed recycle composition
2. **Calculate Downstream**: Equipment processes the estimate
3. **Update Recycle**: New recycle stream values are calculated
4. **Iterate**: Repeat until convergence

---

### Repeated hybrid solves with shared feeds

When several loops share an upstream manifold or a downstream export mixer,
the links between them can be one-way. Hybrid execution uses the directed
process graph to find strongly connected components (SCCs). In an SCC, each
unit can affect every other unit through a sequence of directed connections.

Every new solve still evaluates the first physical pass. For previously
converged loops, the scheduler can then omit a single-recycle SCC for the
rest of that solve if its inputs have settled and the recycle is active and
at an accepted fixed point. That means the recycle is solved, each of its
flow, composition, temperature and pressure residuals is at most `1e-12`
(one absolute limit for all four), and every selected component and
aqueous tracer residual is at most one millionth of its tolerance. A
downstream mixer stays in the iteration while any supplying loop can still
change. A local change in one branch therefore need not restart iteration
in its neighbors. A change in the common feed can affect every branch.

The shortcut is used only when all of these hold:

- post-recycle deferral is on (`setDeferPostRecycleUnits`, or the
  `neqsim.process.deferPostRecycleUnits` property), and loop-compressor
  deferral, coordinated acceleration and recycle product tolerances are off
- the iterative section has at least two recycles, all plain `Recycle`
  units with direct substitution, no adaptive or flow acceleration, and
  the same priority
- every unit in the process is a plain stream-connected class without an
  energy stream, and every graph edge is a material or recycle edge
- no stream that wraps another stream has a specification other than `TP`,
  because such a stream writes its flashed state back to the wrapped stream
- no controller device is registered on the process, because controllers
  are not process units and the equipment check cannot see what they change

Otherwise every loop is iterated as before. Backward material dependencies
and multiple recycles in one SCC also keep a loop in the iteration.
Measurement devices only read stream values and do not affect the shortcut.
The normal convergence criteria stay in place. The execution profile
reports the actual equipment runs.

## Steady-to-Dynamic Handoff

External mass balance can close while an internal loop is still drifting:
the return cancels at the flowsheet boundary. For each tear, retain the inlet
guess **before** the iteration updates it and compare it with the calculated
return at the same boundary. Check component rates, temperature and pressure
against the specified tolerances. Two references to the same updated stream
cannot establish closure.

When a heater or pressure sweep produces a sharp rise in recycle relative to
fresh feed, replay the point from an independent initial state and check
equipment capacity. High circulation alone does not prove divergence. Do not
initialize a transient from a point with unresolved residuals, even if the
process quality gate passed.

Use the same `Recycle` object for the converged steady state and the following
transient. In steady state, `ProcessSystem` iterates the tear stream with the
configured direct-substitution, Wegstein, or Broyden method. In transient mode,
the previously accepted recycle outlet is consumed upstream before the current
recycle inlet is published for the next flowsheet evaluation. This ordered
dependency break avoids introducing a separate transient recycle class.

```java
process.run();

if (!recycle.solved()) {
    throw new IllegalStateException("Initial recycle did not converge");
}

recycle.setCalculateSteadyState(false);
process.runTransient(0.25, UUID.randomUUID());
```

The transient update temporarily uses direct substitution and restores the
configured steady-state acceleration method afterward. It does not iterate the
recycle loop to steady convergence inside each physical timestep and does not
add independent material inventory. Equipment such as separators, piping, and
volumes owns the differential state.

`ProcessSystem` detects `Recycle` and `RecycleFlowCoordinator` units and falls
back to insertion-order sequential transient execution when required, even if
parallel transient execution is enabled. A pressure-driven anti-surge topology
can use `RecycleFlowCoordinator` to reconcile a valve-requested recycle flow
with its discharge splitter while preserving mass balance.

---

## Configuration

### Tolerance

```java
// Set convergence tolerance
recycle.setTolerance(1e-6);

// Separate tolerances for flow and composition
recycle.setFlowTolerance(1e-4);
recycle.setCompositionTolerance(1e-6);
recycle.setTemperatureTolerance(0.1);  // percent
recycle.setPressureTolerance(0.01);    // percent
```

`setFlowTolerance()` retains its legacy units: **kg/s below 1 kg/s** loop
flow and **percent at or above 1 kg/s**. For example, the default 0.01 permits
0.01 kg/s change on a 0.02 kg/s loop, which is 50% of that loop flow. Choose a
smaller flow tolerance for small loops.

`getAbsoluteFlowChange()` always reports kg/hr. `setAbsoluteFlowTolerance()`
adds an **OR** acceptance criterion: it can relax the legacy criterion, but it
cannot make a loose legacy tolerance stricter. Tighten `setFlowTolerance()`
first when an absolute limit should govern convergence.

### Tolerance on a product

A small return stream may need many passes to meet its own tolerance although the products no longer change. Set the
tolerance on the product instead:

```java
process.setRecycleProductTolerance(exportOil, 1.0e-4); // export oil mass flow within 0.01 %
process.run();
```

The change from one pass to the next is not the error: a loop that returns most of its own flow moves in small steps
although it is far from the solution. NeqSim estimates the remaining error from how fast the steps shrink. If the last
two changes have the ratio `r`, the estimate is `change / (1 - r)`. It must be below the tolerance in two successive
passes, and the open mass balance over all recycles must be below the same amount.

The product tolerances replace the flow, composition and temperature tolerances of every `Recycle` in the process.
Tolerances on pressure, selected components and aqueous tracers still apply. Only mass flow is controlled, so add a
tolerance for each product that matters and check quality targets such as vapour pressure separately.
`clearRecycleProductTolerances()` returns to the tolerances of each `Recycle`.

### Maximum Iterations

```java
// Limit iterations
recycle.setMaxIterations(50);
```

### Damping

Damping helps prevent oscillation:

```java
// Set damping factor (0-1, lower = more damping)
recycle.setDampingFactor(0.5);  // 50% of new value, 50% of old
```

---

## Acceleration Methods

For faster convergence, acceleration methods can be used:

### Wegstein Acceleration

```java
import neqsim.process.equipment.util.AccelerationMethod;

recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN);
```

### Broyden Acceleration

```java
import neqsim.process.equipment.util.AccelerationMethod;

recycle.setAccelerationMethod(AccelerationMethod.BROYDEN);
```

The accelerator solves the fixed-point residual `g(x) - x` with a damped
inverse-Jacobian step. It uses direct substitution for its first two calls;
the first Broyden step is taken on the third call. Monitor convergence on a
representative process before using this option for a difficult recycle.

A `Recycle` requires a configured tear outlet before `run()`; wire an existing
stream using `setOutletStream(stream)`. If missing, `run()` reports the recycle
name and the required configuration. Before wiring, `getOutletStream()` returns
`null` so process modules can inspect the connection without running the recycle.

### Flow acceleration

```java
recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN);
recycle.setFlowAcceleration(true);
```

By default only the composition is accelerated. A loop that returns most of its own
flow, such as scrubber condensate that flashes off again in a hot separator, is slow in
the flow itself. `setFlowAcceleration(true)` accelerates component molar flows, which
covers composition and total flow. See the
[acceleration guide](../../../simulation/recycle_acceleration_guide.md#flow-acceleration)
for an example with pass counts.

### Compressors inside a loop

```java
process.setDeferLoopCompressors(true);
process.run();
```

A compressor with a specified outlet pressure, followed by a cooler with a specified outlet temperature, does not
change the return streams. With this option NeqSim calculates such a compressor in the first pass and again when the
loops have converged. In between, its outlet is estimated at the specified pressure and the first discharge
temperature, which takes one TP flash. The gas may pass through mixers before the cooler.

The last pass always runs every unit, so powers, duties and streams are converged to the same tolerances as without the
option. It costs one extra pass and therefore pays off for loops with many passes. In a test flowsheet with two
compressors and about 23 passes per solve, the solution time fell by 36 to 42 %.

The option is off by default. It has no effect on compressors that calculate their outlet pressure from speed, power
or compression ratio, or when the loops contain units such as adjusters and calculators, which can read a compressor
outside the stream connections.

### Composition acceleration and diagnostics

Per-recycle Wegstein and Broyden acceleration operates by default on overall component mole
fractions. Temperature, pressure and total molar flow use the current return
stream values. The accelerated composition updates component inventories and
is TP-flashed before publication; the gas and liquid phases retain distinct
equilibrium compositions. Negative proposals are clipped and normalized; an
invalid proposal or failed flash falls back to the unaccelerated return.

The composition convergence residual compares overall mole fractions **before**
acceleration. This prevents a damped or clipped step from reporting a false
converged state. A changed component list resets the acceleration history.

Temperature and pressure residuals sum the relative changes for phases active
in both iterations, matched by phase type rather than array position. When a
phase appears or disappears, an active recycle needs another iteration even
if those residuals are within tolerance.

`getCompositionWegsteinQFactors()` returns one factor per component.
`getWegsteinQFactors()` preserves the `3 + n` layout, with three reserved zeros
for the unaccelerated T/P/flow entries followed by the composition factors.
Factors describe the proposal before clipping and normalization. The per-recycle
Broyden matrix contains only the `n` composition coordinates. See the
[acceleration guide](../../../simulation/recycle_acceleration_guide.md#per-recycle-acceleration-coordinates)
for coordinate definitions and compatibility guidance.

### Direct Substitution

Simple successive substitution (default):

```java
recycle.setAccelerationMethod("direct");
```

---

## Usage Examples

### Simple Solvent Recycle

```java
ProcessSystem process = new ProcessSystem();

// Feed stream
Stream feed = new Stream("Feed", feedFluid);
process.add(feed);

// Mixer for feed and recycle
Mixer mixer = new Mixer("Feed Mixer");
mixer.addStream(feed);
process.add(mixer);

// Process unit (e.g., absorber)
Absorber absorber = new Absorber("TEG Contactor", mixer.getOutletStream());
process.add(absorber);

// Regeneration
Heater regenerator = new Heater("TEG Regenerator", absorber.getLiquidOutStream());
regenerator.setOutTemperature(200.0, "C");
process.add(regenerator);

// Cooler
Cooler cooler = new Cooler("TEG Cooler", regenerator.getOutletStream());
cooler.setOutTemperature(40.0, "C");
process.add(cooler);

// Recycle lean solvent back to mixer
Recycle solventRecycle = new Recycle("TEG Recycle");
solventRecycle.addStream(cooler.getOutletStream());
solventRecycle.setOutletStream(mixer);
solventRecycle.setTolerance(1e-5);
process.add(solventRecycle);

// Connect mixer to absorber with recycle
mixer.addStream(solventRecycle.getOutletStream());

// Run
process.run();

// Check convergence
if (solventRecycle.solved()) {
    System.out.println("Recycle converged in " + 
        solventRecycle.getIterations() + " iterations");
}
```

### Reactor Recycle

```java
// Fresh feed
Stream freshFeed = new Stream("Fresh Feed", freshFeedFluid);
process.add(freshFeed);

// Mix fresh feed with recycle
Mixer reactorFeed = new Mixer("Reactor Feed");
reactorFeed.addStream(freshFeed);
process.add(reactorFeed);

// Reactor
GibbsReactor reactor = new GibbsReactor("Synthesis Reactor");
reactor.setInletStream(reactorFeed.getOutletStream());
process.add(reactor);

// Separator
Separator productSep = new Separator("Product Separator", reactor.getOutletStream());
process.add(productSep);

// Recycle unreacted gas
Recycle gasRecycle = new Recycle("Unreacted Gas Recycle");
gasRecycle.addStream(productSep.getGasOutStream());
gasRecycle.setOutletStream(reactorFeed);
gasRecycle.setTolerance(1e-5);
gasRecycle.setDampingFactor(0.7);
process.add(gasRecycle);

reactorFeed.addStream(gasRecycle.getOutletStream());

process.run();
```

### Nested Recycles

For processes with multiple recycle loops:

```java
// Outer recycle (converges first)
Recycle outerRecycle = new Recycle("Outer Recycle");
outerRecycle.addStream(outerStream);
outerRecycle.setOutletStream(outerMixer);
outerRecycle.setPriority(1);  // Lower priority converges first
process.add(outerRecycle);

// Inner recycle (converges second)
Recycle innerRecycle = new Recycle("Inner Recycle");
innerRecycle.addStream(innerStream);
innerRecycle.setOutletStream(innerMixer);
innerRecycle.setPriority(2);  // Higher priority
process.add(innerRecycle);
```

---

## Convergence Monitoring

### Trace components

A trace component can double while the sum of absolute changes in mole
fraction remains below the bulk tolerance. To check a specific species,
configure its exact fluid name before solving. For example, after wiring
the recycle and adding the units to the process, use the following calls.

```java
recycle.setComponentTolerance("methanol", 1e-4);
process.run();
boolean converged = recycle.solved();
double methanolChange = recycle.getComponentFlowResidual("methanol");
```

The residual compares the previous tear rate and the newly calculated return
before Wegstein or Broyden acceleration. It uses total component molar flow
across all phases. Divide the absolute difference by the larger absolute rate.
Two zero rates give zero. A change from zero to a positive rate gives one.
The example requires a change below 0.01 percent. Near zero this can be
very strict, so check the actual rates and the process iteration limit.

Every configured component must pass in addition to the bulk checks on an
active loop. `setTolerance` changes the four bulk tolerances independently.
Call `clearComponentTolerances()` to remove all component checks.

The getter returns the last comparison. A repeated evaluation can legitimately
give zero. A missing comparison, an unconfigured name or a low-flow bypass
returns `NaN`. A configured name missing from the active return raises an
error. A newly introduced species requires another pass before comparison.

Use `getIterations()`, `getErrorComposition()`, `getErrorFlow()`,
`getErrorTemperature()` and `getErrorPressure()` for the bulk diagnostics.
Check external component balances separately, including each product phase.

---

## Troubleshooting

### Slow Convergence

1. Reduce damping factor
2. Use acceleration method
3. Check for conflicting specifications
4. Improve initial estimate

```java
// Try Wegstein acceleration
recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN);
recycle.setDampingFactor(0.8);
```

### Oscillation

1. Increase damping
2. Reduce step size
3. Check for multiple solutions

```java
// Heavy damping for oscillating systems
recycle.setDampingFactor(0.3);
recycle.setMaxIterations(100);
```

### Non-Convergence

1. Check physical feasibility
2. Verify mass balance closure
3. Start with simpler configuration
4. Check stream specifications

```java
// Debug mode
recycle.setVerbose(true);
process.run();
```

---

## Best Practices

1. **Tear Stream Selection**: Choose streams with least impact on downstream
2. **Good Initial Estimate**: Provide reasonable starting values
3. **Appropriate Tolerance**: Balance accuracy vs. computation time
4. **Monitor Convergence**: Check iteration count and error trends
5. **Sequential Solution**: For nested loops, converge inner loops first

---

## Related Documentation

- [Adjusters](adjusters) - Variable adjustment
- [Calculators](calculators) - Custom calculations
- [Process System](../../processmodel/) - Process execution
