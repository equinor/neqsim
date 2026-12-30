---
title: "Recycle Convergence Acceleration Guide"
description: "This guide explains the recycle system in NeqSim, the available convergence acceleration methods, and best practices for optimizing process simulations."
---

# Recycle Convergence Acceleration Guide

This guide explains the recycle system in NeqSim, the available convergence acceleration methods, and best practices for optimizing process simulations.

## Table of Contents

1. [Overview](#overview)
2. [Understanding Recycles](#understanding-recycles)
3. [Acceleration Methods](#acceleration-methods)
4. [Usage Examples](#usage-examples)
5. [RecycleController for Multiple Recycles](#recyclecontroller-for-multiple-recycles)
6. [Performance Benchmarks](#performance-benchmarks)
7. [Troubleshooting](#troubleshooting)
8. [Best Practices](#best-practices)

---

## Overview

Process simulations often contain **recycle loops** where output streams from downstream equipment feed back into upstream units. These loops require iterative solving because the downstream conditions depend on upstream calculations, which in turn depend on the recycle stream values.

NeqSim provides three convergence acceleration methods to speed up recycle convergence:

| Method | Best For | Complexity |
|--------|----------|------------|
| **Direct Substitution** | Simple, well-behaved recycles | O(1) |
| **Wegstein** | Oscillating or slow-converging recycles | O(1) |
| **Broyden** | Tightly coupled multi-variable systems | O(n²) |

A loop with no `Recycle` unit at all converges only through the surrounding sweep, with none of the
above available to it. `ProcessSystem.makeRecycles()` and `ProcessModel.makeRecycles()` find those
implicit loops and close them with tuned recycles - see
[Automatic recycle insertion](../process/controllers.md#automatic-recycle-insertion).

### Unit order and convergence

Add units in calculation order: each unit after the units that feed it, and the `Recycle` last. Each pass then uses the
current tear stream everywhere, and the loop converges in the fewest passes.

`ProcessSystem` also handles units that were added too early, for example a `Mixer` added before the valves that feed
it. Such a unit reads the previous pass, so the recycle can compare two old states and look converged while the mass
balance is open. The solver counts the delayed connections on the worst path and requires that many extra converged
passes before it accepts the solution. Units downstream of the loops are repeated in the same way. The result is the
same as in calculation order, but a loop with one delayed connection can need about twice as many passes.

---

## Understanding Recycles

### What is a Recycle?

A `Recycle` unit in NeqSim connects an output stream to an input stream, creating a feedback loop. The recycle iterates until the difference between input and output falls below specified tolerances.

```
┌─────────────────────────────────────────────────────┐
│                                                     │
│  ┌─────────┐    ┌─────────┐    ┌─────────┐         │
│  │  Feed   │───▶│  Unit A │───▶│  Unit B │───┐     │
│  └─────────┘    └─────────┘    └─────────┘   │     │
│       ▲                                       │     │
│       │         ┌─────────┐                   │     │
│       └─────────│ Recycle │◀──────────────────┘     │
│                 └─────────┘                         │
│                                                     │
└─────────────────────────────────────────────────────┘
```

### Convergence Criteria

The recycle checks convergence on four properties:

1. **Temperature** - Default tolerance: 1.0 K
2. **Pressure** - Default tolerance: 0.01 bar
3. **Flow rate** - Default tolerance: 1.0 kg/hr
4. **Composition** - Default tolerance: 1e-3 (mole fraction)

### Basic Recycle Setup

```java
// Create inlet and outlet streams
Stream recycleInlet = new Stream("recycle inlet", fluid);
recycleInlet.setFlowRate(100.0, "kg/hr");

// ... add process equipment ...

// Create recycle connecting outlet back to inlet
Recycle recycle = new Recycle("main recycle");
recycle.addStream(downstreamOutput);  // Output from process
recycle.setOutletStream(recycleInlet); // Connects to inlet
recycle.setTolerance(1e-2);            // Overall tolerance

// Add to process system
process.add(recycle);
```

---

## Acceleration Methods

### 1. Direct Substitution (Default)

**Algorithm**: Simply uses the output values as the next input.

$$x_{n+1} = g(x_n)$$

**Characteristics**:
- Simplest method
- Always stable for contractive mappings
- May be slow for difficult problems
- No additional memory or computation

**When to Use**:
- Default choice for most problems
- When recycles converge quickly (< 10 iterations)
- When stability is more important than speed

```java
recycle.setAccelerationMethod(AccelerationMethod.DIRECT_SUBSTITUTION);
```

### Per-recycle acceleration coordinates

By default a `Recycle` accelerates the **overall mole fractions** in component order. Its
Broyden matrix is therefore `n` by `n` for `n` components. Temperature, pressure
and total molar flow retain the current mixed/flashed return-stream values;
there are no unused thermal or flow coordinates in the accelerator.

The proposed composition is clipped at zero and normalized, then applied to a
cloned fluid's component inventories and TP-flashed at the return temperature
and pressure. Each phase receives its own equilibrium composition and phase
fraction. Invalid proposals or failed flashes retain the unaccelerated return.
A changed component list resets the acceleration history. An accelerated tear
is an iteration estimate: component and energy balances across the loop must
be checked after convergence. Convergence uses the unaccelerated return versus
the previous tear estimate, so damping or clipping cannot hide a residual.

This scope applies to acceleration inside each `Recycle`. The separate
`RecycleController` simultaneous-acceleration interface has its own coordinates.

#### Flow acceleration

`setFlowAcceleration(true)` replaces the mole fractions with the `n` component molar
flows, so the total return flow is extrapolated too. Use it for loops that return most
of their own flow. JSON processes take `"flowAcceleration": true` in the `Recycle`
properties. The setting has no effect with direct substitution.

- One step changes the total flow by at most a factor of three from the calculated return.
- A component proposed at zero or below keeps its calculated flow.
- Convergence is still tested on the unaccelerated return.

Passes for three successive solves (feed 100, 110 and 80 t/h) of a separator at 2 bara
whose recompressed and cooled gas returns its condensate, tolerance 1e-3
(`RecycleFlowAccelerationTest`):

| Separator temperature | Direct | Wegstein, composition | Wegstein, flow | Broyden, composition | Broyden, flow |
| --- | --- | --- | --- | --- | --- |
| 70 °C | 23 + 17 + 21 | 17 + 13 + 16 | 18 + 13 + 13 | 15 + 16 + 18 | 16 + 12 + 15 |
| 85 °C | 31 + 22 + 26 | 23 + 17 + 20 | 17 + 12 + 13 | 17 + 23 + 25 | 21 + 15 + 19 |
| 100 °C | 38 + 26 + 32 | 26 + 20 + 23 | 15 + 12 + 15 | 30 + 27 + 22 | 28 + 25 + 27 |

The gain grows with the share of the flow that returns. Prefer Wegstein for this
pattern; Broyden gained little or nothing here.

#### Diagnostic compatibility

| API | Coordinate layout |
| --- | --- |
| `getCompositionWegsteinQFactors()` | `n` factors for overall mole fractions, or component flows with flow acceleration, in component order |
| `getWegsteinQFactors()` | Existing `3 + n` layout; T, P and flow entries are reserved zeros, followed by composition factors |
| `getBroydenAccelerator().getInverseJacobian()` | `n` by `n` composition matrix for this recycle |

Both Wegstein getters return defensive copies, or `null` before factors exist.
The factors describe the proposal **before** clipping and normalization. Previously
reported nonzero T/P/flow factors had no effect; consumers should no longer
interpret them as acceleration of those properties. Composition entries now refer
to overall composition, rather than the first phase. Reset acceleration state
before reusing persisted solver history from an older version.

### 2. Wegstein Acceleration

**Algorithm**: Extrapolates based on the slope between consecutive iterations.

$$x_{n+1} = q \cdot x_n + (1-q) \cdot g(x_n)$$

where the q-factor is calculated from the slope:

$$q = \frac{s}{s-1}, \quad s = \frac{g(x_n) - g(x_{n-1})}{x_n - x_{n-1}}$$

**Bounded q-factor**: NeqSim bounds q ∈ [-5, 0] to prevent divergence:
- q = 0: Pure direct substitution
- q < 0: Extrapolation beyond the direct-substitution output
- q = -5: Strongest extrapolation within these bounds
- 0 < q < 1: Damping when a positive maximum is explicitly enabled

For the affine map $g(x)=0.5x+1$, the measured slope gives $q=-1$.
Starting from $x=1$ and $g(x)=1.5$, the update is $-1+2(1.5)=2$, the exact
fixed point. At $q=0$, the update is $g(x)$ (direct substitution).

**Characteristics**:
- Low overhead (O(1) per variable)
- Excellent for single-variable problems
- Bounded extrapolation limits the acceleration step
- Each variable accelerated independently

**When to Use**:
- Recycles that oscillate with direct substitution
- Single dominant variable controlling convergence
- When you need more stability than direct substitution

```java
recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN);

// Optional: Tune the q-factor bounds
recycle.setWegsteinQMin(-5.0);  // Allow stronger extrapolation
recycle.setWegsteinQMax(0.0);   // Maximum q (direct substitution)
```

### 3. Broyden's Method

**Algorithm**: Quasi-Newton method that builds up an approximation of the inverse Jacobian.

$$x_{n+1} = x_n - B_n^{-1} \cdot F(x_n)$$

where $F(x) = g(x) - x$ is the residual function and $B_n^{-1}$ is updated using the Sherman-Morrison formula:

$$B_{n+1}^{-1} = B_n^{-1} + \frac{(\Delta x - B_n^{-1} \Delta F) \Delta x^T B_n^{-1}}{\Delta x^T B_n^{-1} \Delta F}$$

**Characteristics**:
- Higher overhead (O(n²) for n variables)
- Excellent for coupled multi-variable systems
- Superlinear convergence near solution
- Requires storing previous iteration data

**When to Use**:
- Multiple tightly coupled recycles
- When Wegstein doesn't improve convergence
- Complex processes with many interacting variables

```java
recycle.setAccelerationMethod(AccelerationMethod.BROYDEN);
```

---

## Usage Examples

### Example 1: Simple Compression Loop

A gas compression system with intercooling and recycle:

```java
SystemInterface gas = new SystemSrkEos(298.15, 10.0);
gas.addComponent("methane", 0.9);
gas.addComponent("ethane", 0.1);
gas.setMixingRule("classic");

// Feed stream
Stream feed = new Stream("feed", gas);
feed.setFlowRate(1000.0, "kg/hr");

// Recycle inlet (estimate)
Stream recycleInlet = feed.clone("recycle inlet");
recycleInlet.setFlowRate(50.0, "kg/hr");

// Mix feed with recycle
Mixer mixer = new Mixer("inlet mixer");
mixer.addStream(feed);
mixer.addStream(recycleInlet);

// Compressor
Compressor comp = new Compressor("compressor", mixer.getOutletStream());
comp.setOutletPressure(50.0, "bara");

// Cooler
Cooler cooler = new Cooler("intercooler", comp.getOutletStream());
cooler.setOutTemperature(30.0, "C");

// Separator
Separator sep = new Separator("separator", cooler.getOutletStream());

// Recycle liquid back to inlet
Recycle recycle = new Recycle("liquid recycle");
recycle.addStream(sep.getLiquidOutStream());
recycle.setOutletStream(recycleInlet);
recycle.setTolerance(1e-3);
recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN);  // Use Wegstein

// Build process
ProcessSystem process = new ProcessSystem();
process.add(feed);
process.add(recycleInlet);
process.add(mixer);
process.add(comp);
process.add(cooler);
process.add(sep);
process.add(recycle);

process.run();

System.out.println("Converged in " + recycle.getIterations() + " iterations");
```

### Example 2: Multi-Stage Separation with Multiple Recycles

```java
// Create process with multiple recycles
ProcessSystem process = new ProcessSystem();

// ... set up 3-stage separation train ...

// HP recycle with Broyden (coupled with MP recycle)
Recycle hpRecycle = new Recycle("HP recycle");
hpRecycle.addStream(hpSeparator.getLiquidOutStream());
hpRecycle.setOutletStream(hpRecycleInlet);
hpRecycle.setTolerance(1e-2);
hpRecycle.setAccelerationMethod(AccelerationMethod.BROYDEN);
hpRecycle.setPriority(100);  // Run first
process.add(hpRecycle);

// MP recycle with Broyden
Recycle mpRecycle = new Recycle("MP recycle");
mpRecycle.addStream(mpSeparator.getLiquidOutStream());
mpRecycle.setOutletStream(mpRecycleInlet);
mpRecycle.setTolerance(1e-2);
mpRecycle.setAccelerationMethod(AccelerationMethod.BROYDEN);
mpRecycle.setPriority(200);  // Run second
process.add(mpRecycle);

process.run();
```

### Example 3: Using RecycleController

For coupled recycles at the same priority, use the hybrid process solver with
`setUseCoordinatedRecycleAcceleration(true)`. Keep the individual recycles on
`DIRECT_SUBSTITUTION` to avoid applying two accelerators to the same observation.

---

## RecycleController for Multiple Recycles

The `RecycleController` class provides coordinated management of multiple recycle loops.

### Features

- **Priority-based sequencing**: Converge recycles in order of importance
- **Unified acceleration**: Apply the same method to all recycles
- **Global convergence tracking**: Monitor overall system convergence
- **Nested loop handling**: Properly handle recycles within recycles
- **Simultaneous modular solving**: Accelerate multiple recycles together using shared Broyden updates
- **Coordinated acceleration**: Treat tear streams at the same priority level as a coupled system

### Simultaneous Modular Solving

Coordinated acceleration is opt-in. The hybrid solver runs the equipment and checks
the raw residuals first. The controller combines **overall mole fractions** across
same-priority tears. Temperature, pressure, total molar flow and passive tracer
amounts follow the physical returns. A loop limited by slow flow convergence may
therefore still require many passes.

Each call to `doSolveRecycle(recycle)` records the input before the recycle replaces
its outlet fluid. After the pass, `runSimultaneousAcceleration()` consumes these
observations once. Missing observations, changed component order, inactive tears
or individual acceleration prevent a coordinated step. A proposed estimate must
flash on a copy and reproduce each component by summing phase fraction times
phase composition. If a candidate fails, the group keeps its physical returns.
The next physical pass must still meet the configured convergence tests.

See [CoordinatedRecycleMaterialTest](https://github.com/equinor/neqsim/blob/master/neqsim-process/src/test/java/neqsim/process/equipment/util/CoordinatedRecycleMaterialTest.java)
for the two-return methane/heptane example and an infeasible secant step.

### Convergence Diagnostics

The controller provides detailed diagnostics for troubleshooting:

```java
// Get formatted diagnostic report
System.out.println(controller.getConvergenceDiagnostics());

// Output:
// RecycleController Diagnostics:
//   Total recycles: 2
//   Current priority level: 100
//   Using coordinated acceleration: true
//   Recycles at current priority: 2
//     - Recycle1 [iterations=4, solved=true, errComp=1.2e-05, errFlow=3.5e-06]
//     - Recycle2 [iterations=9, solved=true, errComp=0.0e+00, errFlow=4.1e-06]

// Query aggregate metrics
int totalIters = controller.getTotalIterations();
double maxError = controller.getMaxResidualError();
```

### Controller lifecycle

Set priorities on each recycle before calling `addRecycle(recycle)`. Enable the
controller with `setUseCoordinatedAcceleration(true)` and call `init()` before
the first pass. For a complete flowsheet, let `ProcessSystem.runHybrid` drive the
equipment order, convergence tests and priority changes. A standalone controller
does not execute the units upstream of a tear. Use `resetAll()` to clear solver
history for a fresh cycle.

---

## Performance Benchmarks

Benchmarks on a 3-stage separation train with 2 liquid recycles (~20 process units):

| Method | Average Time | Iterations | Speedup |
|--------|-------------|------------|---------|
| Direct Substitution | 147 ms | 6 | 1.00x (baseline) |
| Wegstein | 125 ms | 6 | **1.18x** |
| Broyden | 112 ms | 6 | **1.31x** |

### Observations

1. **All methods converge in the same iterations** for well-conditioned problems
2. **Acceleration methods reduce error faster per iteration**
3. **Broyden performs best** for coupled multi-variable systems
4. **Wegstein is simpler** with lower overhead

### When Acceleration Helps Most

- Processes requiring many iterations (>10)
- Oscillating or slow-converging recycles
- Tightly coupled multi-recycle systems
- Large-scale simulations where time matters

---

## Troubleshooting

### Problem: Recycle doesn't converge

**Symptoms**: Maximum iterations reached, large residual errors

**Solutions**:
1. Increase `maxIterations`
2. Loosen tolerance with `setTolerance()`
3. Try `WEGSTEIN` acceleration; enable positive q-factors if damping is needed
4. Check initial estimates are reasonable
5. Verify process is physically feasible

```java
recycle.setMaxIterations(200);
recycle.setTolerance(1e-2);
recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN);
```

### Problem: Recycle oscillates

**Symptoms**: Error bounces between values, never settles

**Solutions**:
1. Use `WEGSTEIN` with positive q-factors enabled for damping
2. Limit negative q-factors to avoid extrapolating an oscillatory return
3. Check for competing recycles

```java
recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN);
recycle.setWegsteinQMin(0.0);   // Disable extrapolation
recycle.setWegsteinQMax(0.5);   // Allow damping of oscillatory returns
```

### Problem: Broyden diverges

**Symptoms**: Error grows exponentially with Broyden

**Solutions**:
1. Fall back to `WEGSTEIN` or `DIRECT_SUBSTITUTION`
2. Improve initial estimates
3. The problem may be ill-conditioned

### Problem: Slow convergence

**Symptoms**: Many iterations required

**Solutions**:
1. Try `BROYDEN` for coupled systems
2. Improve initial stream estimates
3. Consider process restructuring

---

## Best Practices

### 1. Start Simple

Begin with `DIRECT_SUBSTITUTION` (the default). Only switch to acceleration methods if:
- Convergence is too slow
- Recycle oscillates
- You have coupled multi-recycle systems

### 2. Set Appropriate Tolerances

```java
// Tight tolerance for final design
recycle.setTolerance(1e-4);
recycle.setFlowTolerance(0.01, "kg/hr");
recycle.setTemperatureTolerance(0.1);  // K

// Loose tolerance for initial exploration
recycle.setTolerance(1e-2);
```

### 3. Use Priorities for Multiple Recycles

```java
// Outer recycle converges first (lower number = higher priority)
outerRecycle.setPriority(100);

// Inner recycle converges second
innerRecycle.setPriority(200);
```

### 4. Provide Good Initial Estimates

The closer your initial recycle stream is to the solution, the faster convergence:

```java
// Estimate based on expected recycle ratio
Stream recycleEstimate = feed.clone("recycle estimate");
recycleEstimate.setFlowRate(feed.getFlowRate("kg/hr") * 0.1, "kg/hr");  // ~10% recycle
```

### 5. Monitor Convergence

```java
process.run();

for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
    if (unit instanceof Recycle) {
        Recycle r = (Recycle) unit;
        System.out.println(r.getName() + ": " + r.getIterations() + " iterations, " +
                          "converged=" + r.solved());
    }
}
```

### 6. Method Selection Guide

```
START
  │
  ▼
┌─────────────────────────────┐
│ Does direct substitution    │
│ converge in < 10 iterations?│
└─────────────────────────────┘
        │
   YES  │  NO
        │   │
        ▼   ▼
     DONE  ┌─────────────────────────────┐
           │ Is the recycle oscillating? │
           └─────────────────────────────┘
                   │
              YES  │  NO
                   │   │
                   ▼   ▼
            WEGSTEIN  ┌─────────────────────────────┐
                      │ Are there multiple coupled  │
                      │ recycles?                   │
                      └─────────────────────────────┘
                              │
                         YES  │  NO
                              │   │
                              ▼   ▼
                         BROYDEN  WEGSTEIN
```

---

## Interpreting coordinated secant history

For the residual $f(z) = g(z) - z$, the inverse Jacobian stored by Broyden
approximates the inverse of $dg/dz - I$. When coordinated composition history
exists, `getTearStreamVariableNames()` gives its order, for example
`loop1.z.methane`. The corresponding negative inverse approximates the response
to an additive perturbation of the fixed-point map. These estimates depend on
the directions sampled during iteration. Mole fractions must sum to one within
each stream. Use independent perturbations for engineering sensitivity studies.

### General Sensitivity Analysis

For sensitivities beyond tear stream variables, use the `ProcessSensitivityAnalyzer`:

```java
ProcessSensitivityAnalyzer analyzer = new ProcessSensitivityAnalyzer(process);

SensitivityMatrix result = analyzer
    .withInput("feed", "temperature")
    .withInput("feed", "flowRate", "kg/hr")
    .withOutput("product", "temperature")
    .compute();  // Uses Broyden Jacobian when possible, else FD

String report = analyzer.generateReport(result);
```

See [Graph-Based Process Simulation - Process Sensitivity Analysis](graph_based_process_simulation#process-sensitivity-analysis) for full documentation.

---

## API Reference


### Recycle Class

```java
// Acceleration method
void setAccelerationMethod(AccelerationMethod method)
AccelerationMethod getAccelerationMethod()

// Wegstein parameters
void setWegsteinQMin(double qMin)  // Default: -5.0
void setWegsteinQMax(double qMax)  // Default: 0.0
double getWegsteinQMin()
double getWegsteinQMax()

// Variables of Wegstein and Broyden
void setFlowAcceleration(boolean flow)  // Default: false, composition only
boolean isFlowAcceleration()

// Tolerances
void setTolerance(double tolerance)
void setFlowTolerance(double tol, String unit)
void setTemperatureTolerance(double tol)
void setCompositionTolerance(double tol)

// Iteration control
void setMaxIterations(int max)
int getIterations()
boolean solved()

// Priority for multi-recycle coordination
void setPriority(int priority)
int getPriority()
```

### AccelerationMethod Enum

```java
public enum AccelerationMethod {
    DIRECT_SUBSTITUTION,  // Simple successive substitution
    WEGSTEIN,             // Wegstein acceleration with bounded q
    BROYDEN               // Broyden's quasi-Newton method
}
```

### RecycleController Class

```java
// Setup
void addRecycle(Recycle recycle)
void setUseCoordinatedAcceleration(boolean use)
void init()

// Running
boolean doSolveRecycle(Recycle recycle)
boolean runSimultaneousAcceleration()

// Diagnostics
int getRecycleCount()
List<Recycle> getRecyclesAtCurrentPriority()
String getConvergenceDiagnostics()

// Sensitivity analysis (FREE from Broyden convergence)
boolean hasSensitivityData()
SensitivityMatrix getTearStreamSensitivityMatrix()
double[][] getConvergenceJacobian()
List<String> getTearStreamVariableNames()
```

---

## References

1. Wegstein, J.H. (1958). "Accelerating convergence of iterative processes". *Communications of the ACM*, 1(6), 9-13.

2. Broyden, C.G. (1965). "A class of methods for solving nonlinear simultaneous equations". *Mathematics of Computation*, 19(92), 577-593.

3. Seader, J.D., Henley, E.J., & Roper, D.K. (2011). *Separation Process Principles*. Wiley. Chapter on sequential modular simulation.

---

## See Also

- [Automatic recycle insertion](../process/controllers.md#automatic-recycle-insertion) - closing loops that have no `Recycle` at all
- [Graph-Based Process Simulation](graph_based_process_simulation) - Detailed guide on graph algorithms and sensitivity analysis
- 📓 [GraphBasedProcessSimulation.ipynb](https://github.com/equinor/neqsim/blob/master/docs/examples/GraphBasedProcessSimulation.ipynb) - Interactive Jupyter notebook example

---

*Last updated: December 2025*
