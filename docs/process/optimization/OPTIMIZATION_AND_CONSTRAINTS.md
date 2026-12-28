---
title: Optimization and Constraints in NeqSim
description: This document provides an integrated view of NeqSim's optimization and constraint framework, covering the mathematical foundations, equipment capacity constraints, optimization algorithms, and practic...
---

# Optimization and Constraints in NeqSim

> **Comprehensive guide to process optimization, equipment constraints, and bottleneck analysis in NeqSim**

This document provides an integrated view of NeqSim's optimization and constraint framework, covering the mathematical foundations, equipment capacity constraints, optimization algorithms, and practical usage patterns.

---

## Table of Contents

- [Overview](#overview)
- [Constraint Framework Architecture](#constraint-framework-architecture)
  - [Core Constraint Classes](#core-constraint-classes)
  - [Process-Boundary Constraint Evidence](#process-boundary-constraint-evidence)
  - [Equipment Capacity Strategies](#equipment-capacity-strategies)
  - [Constraint Types and Severity](#constraint-types-and-severity)
- [Optimization Framework](#optimization-framework)
  - [ProcessOptimizationEngine](#processoptimizationengine)
  - [ProductionOptimizer](#productionoptimizer)
  - [Search Algorithms](#search-algorithms)
  - [Multi-Objective Optimization](#multi-objective-optimization)
- [Constraint-Based Optimization](#constraint-based-optimization)
  - [Defining Equipment Constraints](#defining-equipment-constraints)
  - [Constraint Enablement](#constraint-enablement)
  - [Utilization Limits](#utilization-limits)
- [Practical Examples](#practical-examples)
  - [Maximum Throughput](#maximum-throughput)
  - [Bottleneck Analysis](#bottleneck-analysis)
  - [Multi-Variable Optimization](#multi-variable-optimization)
  - [Pareto Optimization](#pareto-optimization)
- [Integration with External Optimizers](#integration-with-external-optimizers)
- [References](#references)

---

## Overview

NeqSim provides a comprehensive optimization and constraint framework with three main layers:

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                    LEVEL 3: Application-Specific                             │
│  ┌──────────────────┐ ┌──────────────────┐ ┌──────────────────┐             │
│  │ ProductionOpt.   │ │ BatchParameter   │ │ EclipseVFP       │             │
│  │ (max throughput) │ │ (model calibr.)  │ │ (lift curves)    │             │
│  └────────┬─────────┘ └────────┬─────────┘ └────────┬─────────┘             │
└───────────┼──────────────────────────────────────────┼───────────────────────┘
            │                    │                     │
┌───────────┼──────────────────────────────────────────┼───────────────────────┐
│           ▼        LEVEL 2: Unified Engine           ▼                       │
│  ┌─────────────────────────────────────────────────────────────────────────┐│
│  │                   ProcessOptimizationEngine                              ││
│  │  • findMaximumThroughput()   • evaluateAllConstraints()                  ││
│  │  • analyzeSensitivity()      • generateLiftCurve()                       ││
│  │  • Search algorithms: Binary, Golden-Section, BFGS                       ││
│  └──────────────────────────────────┬──────────────────────────────────────┘│
└─────────────────────────────────────┼────────────────────────────────────────┘
                                      │
┌─────────────────────────────────────┼────────────────────────────────────────┐
│                                     ▼                                        │
│                   LEVEL 1: Equipment Constraint Layer                        │
│  ┌─────────────────────────────────────────────────────────────────────────┐│
│  │            EquipmentCapacityStrategyRegistry (Plugin System)             ││
│  │  ┌────────────┐ ┌────────────┐ ┌────────────┐ ┌────────────┐            ││
│  │  │Compressor  │ │ Separator  │ │   Pump     │ │  Expander  │ + custom   ││
│  │  │ Strategy   │ │  Strategy  │ │ Strategy   │ │  Strategy  │            ││
│  │  └────────────┘ └────────────┘ └────────────┘ └────────────┘            ││
│  └─────────────────────────────────────────────────────────────────────────┘│
│                                     │                                        │
│  ┌─────────────────────────────────────────────────────────────────────────┐│
│  │                    CapacityConstraint                                    ││
│  │  (utilization ratio, design vs operating values, severity levels)       ││
│  └─────────────────────────────────────────────────────────────────────────┘│
└──────────────────────────────────────────────────────────────────────────────┘
```

### Key Capabilities

| Capability | Description |
|------------|-------------|
| **Multi-Constraint Support** | Multiple constraints per equipment (speed, power, surge, etc.) |
| **Constraint Types** | HARD (trip/damage), SOFT (efficiency loss), DESIGN (normal envelope) |
| **Bottleneck Detection** | Automatic identification of limiting equipment and constraint |
| **Search Algorithms** | Binary, Golden-Section, Nelder-Mead, Particle Swarm, Gradient Descent |
| **Multi-Objective** | Pareto optimization via weighted-sum scalarization |
| **External Integration** | Python/SciPy via `ProcessSimulationEvaluator` |

---

## Constraint Framework Architecture

### Core Constraint Classes

The constraint framework is built on these key classes in `neqsim.process.equipment.capacity`:

| Class | Purpose |
|-------|---------|
| `CapacityConstraint` | Single constraint with design/max values and live value supplier |
| `CapacityConstrainedEquipment` | Interface for equipment with capacity limits |
| `ProcessEquipmentBaseClass` | **Universal constraint storage** — all 144+ equipment types inherit constraint methods |
| `StandardConstraintType` | Predefined constraint types (speed, power, K-factor, etc.) |
| `BottleneckResult` | Result of bottleneck analysis with equipment and constraint info |
| `EquipmentCapacityStrategy` | Strategy interface for equipment-specific constraint evaluation |
| `EquipmentCapacityStrategyRegistry` | Plugin registry for equipment strategies (18 built-in strategies) |

> **Universal Constraint Support:** Every equipment class that extends `ProcessEquipmentBaseClass`
> (all 144+ classes) now inherits capacity constraint methods — `addCapacityConstraint()`,
> `getBottleneckConstraint()`, `isCapacityExceeded()`, `getMaxUtilization()`, etc.
> You no longer need to check if equipment implements `CapacityConstrainedEquipment`.
> The `ProcessSystem` methods (`findBottleneck()`, `isAnyEquipmentOverloaded()`,
> `getCapacityUtilizationSummary()`, `getEquipmentNearCapacityLimit()`) now iterate
> over ALL equipment in the process.

#### CapacityConstraint

The fundamental building block representing a single capacity limit:

```java
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType;

// Create a constraint with fluent builder pattern
CapacityConstraint speedConstraint = new CapacityConstraint("speed", "RPM", ConstraintType.HARD)
    .setDesignValue(10000.0)           // Design operating point
    .setMaxValue(11000.0)              // Absolute maximum (trip point)
    .setMinValue(5000.0)               // Minimum stable operation
    .setWarningThreshold(0.9)          // 90% triggers warning
    .setValueSupplier(() -> compressor.getSpeed());  // Live value getter
```

#### Key Constraint Methods

| Method | Returns | Description |
|--------|---------|-------------|
| `getCurrentValue()` | `double` | Current value from the valueSupplier |
| `getUtilization()` | `double` | Current/design for maximum limits; minimum/current for minimum limits (1.0 = 100%) |
| `getUtilizationPercent()` | `double` | Utilization as percentage |
| `isViolated()` | `boolean` | True if utilization > 1.0 |
| `isHardLimitExceeded()` | `boolean` | True if HARD constraint exceeds max value |
| `isNearLimit()` | `boolean` | True if above warning threshold (default 90%) |
| `getMargin()` | `double` | Remaining headroom (1.0 - utilization) |
| `isEnabled()` | `boolean` | True if constraint participates in capacity analysis |

### Process-Boundary Constraint Evidence

`ProcessModelSimulationEvaluator` can register injection, receiving-capacity, export-capacity,
product-quality, and nomination limits as qualified process-boundary constraints. Each completed
operating point returns immutable `ProcessBoundaryConstraintEvidence` containing:

- stable area/point/constraint identity and boundary kind;
- flow direction and an explicit mass, molar, standard-volume, actual-volume, or energy basis;
- physical unit, fixed bounds or target/tolerance, sampled value, and signed physical margin;
- non-negative physical violation plus a separately scaled dimensionless violation;
- provenance, confidence, effective-period labels, applicability, calculation status, and diagnostics.

Missing, non-finite, not-calculable, or explicitly out-of-validity evidence fails a hard boundary
constraint closed. A boundary callback is sampled exactly once after the `ProcessModel` run, and
the resulting evidence is propagated to single-action and coupled action-set evaluations. The
`NetworkNomination` and `NetworkQualityResult` adapters retain their existing rate-basis, quality
method, reference-condition, margin, and provenance metadata without changing the underlying
network or thermodynamic calculation.

```java
evaluator.addNominationConstraint(
    "sales nomination", "export", nomination, periodIndex,
    ProcessBoundaryConstraintEvidence.FlowDirection.OUT_OF_PROCESS,
    model -> model.getVariableValue("export::sales gas.flowRate", "kg/hr"),
    true, 1000.0, 1000.0, "shipper nomination");
```

The residual scale is expressed in the same physical unit as the constraint. It is used only to
form the dimensionless optimization penalty; it never changes the reported engineering value,
limit, or margin. These APIs qualify optimization-facing evidence and do not implement nominations,
market settlement, gas-quality physics, injection physics, or equipment solvers.

### Equipment Capacity Strategies

Each equipment type has a capacity strategy that knows how to:
1. Evaluate equipment-specific constraints
2. Calculate utilization ratios
3. Determine the bottleneck constraint

**Available Strategies:**

| Strategy | Equipment | Typical Constraints |
|----------|-----------|---------------------|
| `SeparatorCapacityStrategy` | Separator, ThreePhaseSeparator | gasLoadFactor, liquidResidenceTime, dropletCutSize |
| `CompressorCapacityStrategy` | Compressor | speed, power, surgeMargin, stonewallMargin |
| `PumpCapacityStrategy` | Pump | npshMargin, power, flowRate |
| `ValveCapacityStrategy` | ThrottlingValve | valveOpening, cvUtilization |
| `PipeCapacityStrategy` | Pipeline, AdiabaticPipe | velocity, pressureDrop, FIV_LOF, FIV_FRMS |
| `HeatExchangerCapacityStrategy` | Heater, Cooler | duty, outletTemperature |
| `ExpanderCapacityStrategy` | Expander | speed, power |
| `TankCapacityStrategy` | Tank | fillLevel, fillRate |
| `MixerCapacityStrategy` | Mixer | flowRate, pressureDiff |
| `SplitterCapacityStrategy` | Splitter | flowRate |
| `EjectorCapacityStrategy` | Ejector | compressionRatio, motiveFlow |
| `DistillationColumnCapacityStrategy` | DistillationColumn | floodingFactor, reboilerDuty |
| `ReactorCapacityStrategy` | GibbsReactor, PlugFlowReactor, StirredTankReactor | throughput, residenceTime, conversionRate |
| `PowerGenerationCapacityStrategy` | GasTurbine, SteamTurbine, HRSG, CombinedCycleSystem | power, fuelFlow, exhaustTemp |
| `SubseaEquipmentCapacityStrategy` | SubseaWell, SubseaTree | flowRate, wellheadPressure, chokeOpening |
| `FilterAdsorberCapacityStrategy` | Filter, SulfurFilter, CharCoalFilter, SimpleAdsorber | pressureDrop, throughput |
| `ElectrolyzerCapacityStrategy` | Electrolyzer, CO2Electrolyzer | power, currentDensity, efficiency |
| `WellFlowCapacityStrategy` | WellFlow | flowRate, wellheadPressure, drawdown |

### Constraint Types and Severity

#### Constraint Types

| Type | Description | Examples |
|------|-------------|----------|
| `HARD` | Absolute limit - equipment trip or damage if exceeded | Compressor max speed, surge limit |
| `SOFT` | Operational limit - reduced efficiency or accelerated wear | High discharge temperature |
| `DESIGN` | Normal operating limit - design basis | Separator gas load factor |

#### Constraint Severity Levels

| Severity | Impact | Optimizer Behavior |
|----------|--------|-------------------|
| `CRITICAL` | Critical evidence severity | Treatment depends on the evaluator; inspect its feasibility result |
| `HARD` | Exceeds design limits | Marks solution as infeasible |
| `SOFT` | Exceeds recommended limits | Custom optimizer constraints apply penalties; enabled capacity utilization still enters the equipment ceiling |
| `ADVISORY` | Information only | No impact on optimization |

---

## Optimization Framework

### ProcessOptimizationEngine

**Purpose:** Find maximum throughput for given inlet/outlet pressure conditions while respecting equipment constraints.

**Best for:**
- Maximum throughput calculations
- Pressure-constrained optimization
- Lift curve generation (Eclipse VFP tables)
- Equipment bottleneck analysis

```java
import neqsim.process.util.optimizer.ProcessOptimizationEngine;


// Create engine with process system
ProcessOptimizationEngine engine = new ProcessOptimizationEngine(process)
    .setFeedStreamName(feed.getName())
    .setOutletStreamName("outlet");

// Find max throughput at given pressures
ProcessOptimizationEngine.OptimizationResult result = engine.findMaximumThroughput(
    50.0,      // inlet pressure (bara)
    10.0,      // outlet pressure (bara)
    1000.0,    // min flow rate (kg/hr)
    100000.0   // max flow rate (kg/hr)
);

logger.info("{}", "Max flow: " + result.getOptimalValue() + " kg/hr");
logger.info("{}", "Bottleneck: " + result.getBottleneck());
```

### ProductionOptimizer

**Purpose:** General-purpose optimization with arbitrary objective functions, multiple decision variables, and user-defined constraints.

**Best for:**
- Custom objective functions (not just throughput)
- Multi-variable optimization
- Multi-objective Pareto optimization
- User-defined constraints

```java
import neqsim.process.util.optimizer.ProductionOptimizer;
import neqsim.process.util.optimizer.ProductionOptimizer.*;

// Create optimizer and config
ProductionOptimizer optimizer = new ProductionOptimizer();
OptimizationConfig config = new OptimizationConfig(50000.0, 200000.0)  // flow range
    .rateUnit("kg/hr")
    .rateUnit("kg/hr")
    .tolerance(100.0)
    .maxIterations(30)
    .searchMode(SearchMode.BINARY_FEASIBILITY)
    .defaultUtilizationLimit(0.95)
    .stagnationIterations(5);  // Early termination if no improvement

// Run optimization
OptimizationResult result = optimizer.optimize(process, feed, config, null, null);

logger.info("{}", "Optimal rate: " + result.getOptimalRate() + " " + result.getRateUnit());
logger.info("{}", "Bottleneck: " + (result.getBottleneck() == null ? "None" : result.getBottleneck().getName()));
logger.info("{}", "Feasible: " + result.isFeasible());
```

### Search Algorithms

| Algorithm | Code | Best For |
|-----------|------|----------|
| **Binary Feasibility** | `SearchMode.BINARY_FEASIBILITY` | Single-variable, monotonic problems |
| **Golden Section** | `SearchMode.GOLDEN_SECTION_SCORE` | Single-variable, unimodal score |
| **Nelder-Mead** | `SearchMode.NELDER_MEAD_SCORE` | Multi-variable (2-10 vars), no gradients |
| **Particle Swarm** | `SearchMode.PARTICLE_SWARM_SCORE` | Global search, non-convex problems |
| **Gradient Descent** | `SearchMode.GRADIENT_DESCENT_SCORE` | Smooth problems with an optimum inside the bounds |

#### Algorithm Selection Guide

| Scenario | Recommended Algorithm |
|----------|----------------------|
| "What's the max flow at P_in=50, P_out=10?" | BINARY_FEASIBILITY or GOLDEN_SECTION_SCORE |
| "Optimize flow rate only" | GOLDEN_SECTION_SCORE |
| "Optimize pressure AND flow rate" | NELDER_MEAD_SCORE |
| "Find global optimum with many local optima" | PARTICLE_SWARM_SCORE |
| "Smooth multi-variable optimization, no active hard limit" | GRADIENT_DESCENT_SCORE |
| "Several variables against a hard limit, such as driver power" | NELDER_MEAD_SCORE |
| "Trade off throughput vs power" | `optimizePareto()` with any algorithm |

### Multi-Objective Optimization

Pareto optimization finds non-dominated solutions when objectives conflict:

```java
// Define multiple objectives
List<OptimizationObjective> objectives = Arrays.asList(
    new OptimizationObjective("throughput",
        proc -> ((StreamInterface) proc.getUnit("outlet")).getFlowRate("kg/hr"),
        1.0, ObjectiveType.MAXIMIZE),
    new OptimizationObjective("powerConsumption",
        proc -> ((Compressor) proc.getUnit("compressor")).getPower("kW"),
        1.0, ObjectiveType.MINIMIZE)
);

// Run Pareto optimization
ParetoResult pareto = new ProductionOptimizer().optimizePareto(
    process, feed, config, objectives, null);

// Analyze Pareto front
for (ParetoPoint point : pareto.getParetoFront()) {
    logger.info("{}", String.format("Throughput: %.0f kg/hr, Power: %.1f kW%n",
        point.getObjectiveValues().get("throughput"),
        point.getObjectiveValues().get("powerConsumption")));
}
```

---

## Constraint-Based Optimization

### Defining Equipment Constraints

Constraints can be defined at three levels:

#### 1. Auto-Sizing (Recommended)

```java
// Separator - creates gasLoadFactor constraint from K-factor sizing
Separator sep = new Separator("HP-Sep", feed);
sep.autoSize(1.2);  // 20% safety factor

// Compressor - creates speed, power, surge constraints + generates curves
Compressor comp = new Compressor("Export", gasStream);
comp.setOutletPressure(100.0);
comp.autoSize(1.2);  // Creates constraints AND compressor curves

// Pipeline - creates velocity, pressureDrop, FIV constraints
PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("Export", comp.getOutletStream());
pipe.setLength(30000.0);
pipe.setDiameter(0.3);
pipe.autoSize(1.2);
```

#### 2. Manual Constraint Definition

```java
// Create custom constraint
CapacityConstraint customPower = new CapacityConstraint("powerLimit", "kW", ConstraintType.HARD)
    .setDesignValue(5000.0)
    .setMaxValue(5500.0)
    .setWarningThreshold(0.85)
    .setValueSupplier(() -> compressor.getPower("kW"));

compressor.addCapacityConstraint(customPower);
```

#### 3. Equipment Setters

```java
// Set constraint limits directly
compressor.setMaximumSpeed(11000.0);   // Creates/updates speed constraint
compressor.initMechanicalDesign();
compressor.getMechanicalDesign().setMaxDesignPower(500.0);  // Power constraint (kW)

separator.setDesignGasLoadFactor(0.15); // Sets K-factor for constraint
```

### Constraint Enablement

> **⚠️ Important:** Constraints are disabled by default for backward compatibility.

#### Enabling Constraints

```java
// Method 1: Use pre-configured constraint sets
separator.useEquinorConstraints();  // K-value, droplet, momentum, retention
separator.useAPIConstraints();      // K-value, retention per API 12J
separator.useAllConstraints();      // All constraint types

// Method 2: Enable all constraints
separator.enableAllConstraints();

// Method 3: Enable specific constraint
separator.getCapacityConstraints().get("kValue").setEnabled(true);
```

#### Constraint Enablement by Equipment Type

| Equipment | Default State | Enablement Method |
|-----------|---------------|-------------------|
| **Separator** | All disabled | `useEquinorConstraints()`, `useAPIConstraints()`, `enableAllConstraints()` |
| **Compressor** | Power/rated power enabled; map constraints require an active chart | Configure power and an active performance chart |
| **ThrottlingValve** | All disabled | `enableAllConstraints()` |
| **Pipeline** | All disabled | `enableAllConstraints()` |
| **Pump** | All disabled | `enableAllConstraints()` |

### Utilization Limits

Configure how much of design capacity the optimizer can use:

```java
OptimizationConfig config = new OptimizationConfig(minRate, maxRate)
    // Global default
    .defaultUtilizationLimit(0.95)  // 95% max for all equipment

    // Equipment-type specific
    .utilizationLimitForType(Compressor.class, 0.90)  // 90% for compressors
    .utilizationLimitForType(Separator.class, 0.98)   // 98% for separators

    // Equipment-specific
    .utilizationLimitForName("HP Compressor", 0.85);  // 85% for this specific unit
```

---

## Practical Examples

### Maximum Throughput

Find the maximum production rate respecting all equipment constraints:

```java
// Create and solve the design point before sizing.
ProcessSystem process = new ProcessSystem();

SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
fluid.addComponent("methane", 0.85);
fluid.addComponent("ethane", 0.10);
fluid.addComponent("propane", 0.05);
fluid.setMixingRule("classic");

Stream feed = new Stream("Well Feed", fluid);
feed.setFlowRate(10000.0, "kg/hr");
process.add(feed);
feed.run();

Separator separator = new Separator("HP Separator", feed);
separator.run();
separator.autoSize(1.2);
separator.enableConstraints("gasLoadFactor");
process.add(separator);

Compressor compressor = new Compressor("Export Compressor", separator.getGasOutStream());
compressor.setOutletPressure(100.0, "bara");
compressor.run();
// Establish an explicit power budget 20% above the solved design duty.
compressor.getMechanicalDesign().setMaxDesignPower(1.2 * compressor.getPower("kW"));
process.add(compressor);

process.run();

// Optimize
OptimizationConfig config = new OptimizationConfig(1000.0, 50000.0)
    .rateUnit("kg/hr")
    .tolerance(10.0)
    .maxIterations(25)
    .searchMode(SearchMode.BINARY_FEASIBILITY);

OptimizationResult result = new ProductionOptimizer().optimize(process, feed, config, null, null);
if (!result.isFeasible()) {
    throw new IllegalStateException(result.getInfeasibilityDiagnosis());
}
feed.setFlowRate(result.getOptimalRate(), result.getRateUnit());
process.run();

logger.info("{}", String.format("Maximum throughput: %.0f %s%n",
    result.getOptimalRate(), result.getRateUnit()));
logger.info("{}", "Bottleneck: " + (result.getBottleneck() == null ? "None" : result.getBottleneck().getName()));
logger.info("{}", String.format("Utilization: %.1f%%%n", result.getBottleneckUtilization() * 100));
```

### Bottleneck Analysis

Analyze which equipment is limiting production and why:

```java
import neqsim.process.equipment.capacity.BottleneckResult;
import neqsim.process.equipment.capacity.CapacityConstraint;

// After running process
BottleneckResult bottleneck = process.findBottleneck();

if (bottleneck.hasBottleneck()) {
    logger.info("{}", "=== BOTTLENECK ANALYSIS ===");
    logger.info("{}", "Equipment: " + bottleneck.getEquipmentName());
    logger.info("{}", "Constraint: " + bottleneck.getConstraintName());
    logger.info("{}", String.format("Utilization: %.1f%%%n", bottleneck.getUtilizationPercent()));

    // Get constraint details
    CapacityConstraint constraint = bottleneck.getConstraint();
    logger.info("{}", String.format("Current value: %.2f %s%n",
        constraint.getCurrentValue(), constraint.getUnit()));
    logger.info("{}", String.format("Design limit: %.2f %s%n",
        constraint.getDisplayDesignValue(), constraint.getUnit()));
    logger.info("{}", String.format("Type: %s%n", constraint.getType()));
}

// List all equipment near capacity
logger.info("{}", "\n=== EQUIPMENT ABOVE ITS CONFIGURED WARNING THRESHOLD ===");
for (String equipName : process.getEquipmentNearCapacityLimit()) {
    ProcessEquipmentInterface unit = process.getUnit(equipName);
    logger.info("{}", String.format("%s: %.1f%% (constraint: %s)%n",
        unit.getName(),
        unit.getMaxUtilizationPercent(),
        unit.getBottleneckConstraint().getName()));
}
```

### Multi-Variable Optimization

Optimize multiple decision variables simultaneously:

```java
// Define manipulated variables
List<ManipulatedVariable> variables = Arrays.asList(
    new ManipulatedVariable("flowRate", 50000, 200000, "kg/hr",
        (proc, val) -> {
            StreamInterface feed = (StreamInterface) proc.getUnit("feed");
            feed.setFlowRate(val, "kg/hr");
        }),
    new ManipulatedVariable("outletPressure", 80, 150, "bara",
        (proc, val) -> {
            Compressor comp = (Compressor) proc.getUnit("compressor");
            comp.setOutletPressure(val, "bara");
        })
);

// Define objective
List<OptimizationObjective> objectives = Arrays.asList(
    new OptimizationObjective("profit",
        proc -> {
            double revenue = ((StreamInterface) proc.getUnit("outlet")).getFlowRate("kg/hr") * 0.5;  // $/kg
            double powerCost = ((Compressor)proc.getUnit("compressor")).getPower("kW") * 0.10;  // $/kWh
            return revenue - powerCost;
        },
        1.0, ObjectiveType.MAXIMIZE)
);

// Configure for multi-variable
OptimizationConfig config = new OptimizationConfig(0, 1)  // bounds ignored for multi-var
    .searchMode(SearchMode.NELDER_MEAD_SCORE)
    .maxIterations(50)
    .tolerance(0.01);

// Run optimization
OptimizationResult result = new ProductionOptimizer().optimize(process, variables, config, objectives, null);

logger.info("{}", "Optimal decision variables:");
for (Map.Entry<String, Double> entry : result.getDecisionVariables().entrySet()) {
    logger.info("{}", String.format("  %s: %.2f%n", entry.getKey(), entry.getValue()));
}
logger.info("{}", String.format("Optimal profit: $%.2f/hr%n", result.getObjectiveValues().get("profit")));
```

### Pareto Optimization

Trade off competing objectives:

```java
// Define conflicting objectives
List<OptimizationObjective> objectives = Arrays.asList(
    new OptimizationObjective("throughput",
        proc -> ((StreamInterface) proc.getUnit("outlet")).getFlowRate("kg/hr"),
        1.0, ObjectiveType.MAXIMIZE),
    new OptimizationObjective("specificPower",
        proc -> {
            double power = ((Compressor)proc.getUnit("comp")).getPower("kW");
            double flow = ((StreamInterface) proc.getUnit("outlet")).getFlowRate("kg/hr");
            return power / flow * 1000;  // kWh/tonne
        },
        1.0, ObjectiveType.MINIMIZE)
);

// Run Pareto optimization
ParetoResult pareto = new ProductionOptimizer().optimizePareto(
    process, feed, config, objectives, null);

// Output Pareto front
logger.info("{}", "=== PARETO FRONT ===");
logger.info("{}", "Throughput (kg/hr) | Specific Power (kWh/t)");
logger.info("{}", "-------------------|-----------------------");
for (ParetoPoint point : pareto.getParetoFront()) {
    Map<String, Double> vals = point.getObjectiveValues();
    logger.info("{}", String.format("%18.0f | %22.1f%n",
        vals.get("throughput"), vals.get("specificPower")));
}
```

---

## Integration with External Optimizers

NeqSim can be used with external optimizers via `ProcessSimulationEvaluator`:

### Python/SciPy Example

```python
from neqsim import jneqsim
import jpype
import numpy as np
from scipy.optimize import minimize

# Reuse the Well Feed / Export Compressor process from Maximum Throughput.
Evaluator = jneqsim.process.util.optimizer.ProcessSimulationEvaluator
evaluator = Evaluator(process)
evaluator.addParameter("Well Feed", "flowRate", 8000.0, 11000.0, "kg/hr")
evaluator.addParameter("Export Compressor", "outletPressure", 95.0, 105.0, "bara")

# Tutorial prices: 0.5 currency/kg and 0.10 currency/kWh.
profit = jpype.JProxy("java.util.function.ToDoubleFunction", dict(
    applyAsDouble=lambda ps: (
        ps.getUnit("Well Feed").getFlowRate("kg/hr") * 0.5
        - ps.getUnit("Export Compressor").getPower("kW") * 0.10
    )
))
utilization = jpype.JProxy("java.util.function.ToDoubleFunction", dict(
    applyAsDouble=lambda ps: ps.getBottleneckUtilization()
))
evaluator.addObjective("profit", profit, Evaluator.ObjectiveDefinition.Direction.MAXIMIZE)
evaluator.addConstraintUpperBound("capacity", utilization, 0.95)

def evaluate(x):
    trial = evaluator.evaluate(jpype.JArray(jpype.JDouble)(x.tolist()))
    if not trial.isSimulationConverged() or trial.getErrorMessage() is not None:
        raise RuntimeError(str(trial.getErrorMessage()))
    return trial

def objective(x):
    return float(evaluate(x).getObjective())  # Already negated for MAXIMIZE.

def capacity_margin(x):
    return float(evaluate(x).getConstraintMargins()[0])

result = minimize(
    objective,
    x0=np.array([9000.0, 100.0]),
    bounds=[(8000.0, 11000.0), (95.0, 105.0)],
    constraints={"type": "ineq", "fun": capacity_margin},
    method="SLSQP",
    options={"maxiter": 30, "ftol": 1.0e-6},
)
candidate = evaluate(result.x)
if not result.success or not candidate.isFeasible():
    raise RuntimeError(f"Optimization did not return a feasible solution: {result.message}")
print(f"Optimal flow: {result.x[0]:.0f} kg/hr")
print(f"Optimal pressure: {result.x[1]:.1f} bara")
print(f"Profit: {-candidate.getObjective():.2f} currency/hr")
```

### YAML Configuration

Load optimization configuration from YAML files:

```yaml
# Save as optimization_config.yaml
scenarios:
  - name: production
    process: plant
    feedStream: feed
    lowerBound: 1000.0
    upperBound: 20000.0
    rateUnit: kg/hr
    searchMode: BINARY_FEASIBILITY
    tolerance: 10.0
    maxIterations: 30
    objectives:
      - name: throughput
        metric: feedRate
        weight: 1.0
        type: MAXIMIZE
    constraints:
      - name: max_power
        metric: totalPower
        limit: 5000.0
        direction: LESS_THAN
        severity: HARD
```

```java
// Save the YAML above first. This block throws IOException if it cannot be read.
Map<String, ProcessSystem> processes = Collections.singletonMap("plant", process);
Map<String, StreamInterface> feeds = Collections.singletonMap("feed", feed);
Map<String, java.util.function.ToDoubleFunction<ProcessSystem>> metrics = new HashMap<>();
metrics.put("feedRate", ps -> ((StreamInterface) ps.getUnit(feed.getName())).getFlowRate("kg/hr"));
metrics.put("totalPower", ps -> ps.getPower("kW"));
List<ScenarioRequest> scenarios = ProductionOptimizationSpecLoader.load(
    java.nio.file.Paths.get("optimization_config.yaml"), processes, feeds, metrics);
List<ScenarioResult> results = new ProductionOptimizer().optimizeScenarios(scenarios);
```

---

## Key Configuration Options

### OptimizationConfig Builder Methods

| Method | Description | Default |
|--------|-------------|---------|
| `tolerance(double)` | Convergence tolerance in decision-variable units | 1.0e-3 |
| `maxIterations(int)` | Maximum iterations | 30 |
| `rateUnit(String)` | Flow rate unit | "kg/hr" |
| `searchMode(SearchMode)` | Algorithm selection | BINARY_FEASIBILITY |
| `defaultUtilizationLimit(double)` | Max equipment utilization | 0.95 |
| `utilizationLimitForType(Class, double)` | Type-specific limits | - |
| `stagnationIterations(int)` | Early termination threshold | 5 |
| `initialGuess(double[])` | Warm start values | - |
| `maxCacheSize(int)` | LRU cache limit | 1000 |
| `validate()` | Validate configuration | - |

### OptimizationResult Properties

| Method | Description |
|--------|-------------|
| `getOptimalRate()` | Optimal production rate |
| `getRateUnit()` | Unit of the rate |
| `isFeasible()` | Whether solution satisfies all constraints |
| `getBottleneck()` | Limiting equipment |
| `getBottleneckUtilization()` | Utilization of bottleneck |
| `getObjectiveValues()` | Map of all objective values |
| `getDecisionVariables()` | Map of optimized variable values |
| `getIterations()` | Number of iterations used |
| `getSearchTermination()` | Why the native search stopped, for example `CONVERGED`, `ITERATION_LIMIT`, `STAGNATED` or `HARD_LIMIT` |
| `getFinalSearchWidths()` | Terminal interval or simplex coordinate spans, keyed by variable name in its configured unit; empty if unavailable. Not a global optimality bound. |
| `isStartValueReturned()` | True when that search found nothing better than the start value |
| `getInfeasibilityDiagnosis()` | Detailed constraint violation report |


---

## Paired Installed-Capacity Alternatives

Use `ProcessModelDebottleneckStudy` when an installed direct `CapacityConstraint` has
one documented replacement or expansion basis and both the existing and proposed cases must be
searched with the same deterministic policy. The study:

1. resolves the exact `area::equipment/constraint` identity;
2. freezes the installed limit, direction, unit, severity, provenance, confidence, validity range,
   and shadow-price field;
3. searches and independently verifies the baseline;
4. applies the proposed limit and its evidence metadata, then searches and verifies the alternative;
5. samples registered production, power, energy, emissions, or screening-economic metrics once at
   each selected operating point; and
6. restores the installed constraint and pre-study parameter vector and reconverges the model.

Only direct equipment constraints are eligible. Strategy-generated defaults are deliberately
excluded because they are not a stable installed asset transaction.

```java
List<double[]> candidates = Arrays.asList(
    new double[] {800.0},
    new double[] {999.0},
    new double[] {1199.0});

ProcessModelDebottleneckStudy.CandidateListSearch search =
    new ProcessModelDebottleneckStudy.CandidateListSearch(
        "throughput-grid",
        "Ordered throughput grid",
        "screening candidate set rev A",
        candidates,
        0,
        0.0);

ProcessModelDebottleneckStudy.CapacityAlternative alternative =
    new ProcessModelDebottleneckStudy.CapacityAlternative(
        "separator-gas-1200",
        "Raise separator gas capacity",
        "brownfield screening case rev A",
        "separation",
        "separator",
        "installed gas rate",
        1200.0,
        "kg/hr",
        ProcessModelDebottleneckStudy.LimitDirection.MAXIMUM,
        "vendor budget curve rev A",
        0.8,
        900.0,
        1300.0);

ProcessModelDebottleneckStudy study = new ProcessModelDebottleneckStudy(
    "separator-study",
    "Paired separator capacity study",
    "2026 screening basis",
    evaluator,
    alternative,
    search,
    0);

study.addMetric(new ProcessModelDebottleneckStudy.MetricDefinition(
    "production",
    "Feed production",
    ProcessModelDebottleneckStudy.MetricKind.PRODUCTION,
    "kg/hr",
    "wet feed mass rate",
    "NeqSim stream result",
    "single steady state",
    1.0,
    true,
    model -> model.getVariableValue("wells::feed.flowRate", "kg/hr")));

ProcessModelDebottleneckStudy.StudyResult result = study.evaluate();
```

The 999 and 1199 kg/hr candidates deliberately retain 1 kg/hr below the documented
1000 and 1200 kg/hr installed limits. Keep a declared engineering/numerical feasibility margin
instead of depending on floating-point reconstruction of stream flow to equal a hard limit exactly.

A `COMPLETED` outcome requires two converged, feasible verification runs, all required metrics,
and successful state recovery. Inspect `getOriginalCapacityState()`,
`getAppliedCapacityState()`, both scenario evidence objects, `getMetricComparisons()`, and
`getDiagnostics()`. Scenario evidence retains objective values, physical constraint margins,
installed-equipment evidence, and boundary evidence. Arrays and lists returned by the result are
defensive copies or unmodifiable views, and the result is Java-serializable for Python/JPype and
restartable study records.

Metric deltas are always `alternative - baseline`. Units, physical or commercial basis,
provenance, effective period, confidence, and required/optional status are explicit. Economic
metrics are screening indicators only; no price, discount rate, emissions factor, or cost is
implied by NeqSim.

The paired result is sampled simulator evidence over the declared candidates. It is not proof of
causality, a global optimum, a KKT shadow price, certified emissions, mechanical design adequacy,
or investment approval.

---

## Evaluating Joint Installed-Capacity Alternatives

Use the list-based `ProcessModelDebottleneckStudy` constructor when two or more direct installed
constraints must be changed as one indivisible screening case. Alternatives are applied in declared
order, evaluated by one common transactional search, and restored in reverse order. Alternative IDs
and target constraint identities must be unique. A completed result exposes every original and
applied state through `getOriginalCapacityStates()` and `getAppliedCapacityStates()`; the legacy
singular getters continue to return the first state for one-alternative callers.

After independently qualifying the same alternatives with
`ProcessModelOperatingEnvelopeStudy.qualifyReliefPortfolio(...)`, qualify the joint result with
`qualifyReliefCombination(...)`. The receipt binds exact portfolio membership, accepted action
vector, objective policy, baseline objective and installed-capacity states. It reports:

- the jointly observed objective delta;
- the arithmetic sum of the independently observed deltas;
- their signed interaction difference (`joint - independent sum`); and
- the exact most-utilized installed constraint at the baseline and joint operating points.

The joint delta is always taken from the simulator run. The independent sum is a comparison field,
never a substitute prediction. Qualification fails closed on missing portfolio members, duplicate
targets, foreign studies/results, non-finite evidence, incomplete restoration, or any baseline/action
binding mismatch. A bottleneck identity change is sampled migration evidence, not causal proof,
mechanical design qualification, permission to alter limits, investment approval, or operating
approval.

---

## Ranking Independent Debottleneck Alternatives

Use `ProcessModelDebottleneckRanking` after two or more independent
`ProcessModelDebottleneckStudy` runs have completed. It ranks one explicitly declared metric at a
time and rejects evidence that is not directly comparable. It does not normalize, weight, or add
production, power, energy, emissions, and screening economics.

```java
ProcessModelDebottleneckRanking.RankingPolicy productionPolicy =
    new ProcessModelDebottleneckRanking.RankingPolicy(
        "production-delta",
        "Production delta ranking",
        "screening portfolio rev A",
        "production",
        "Feed production",
        ProcessModelDebottleneckStudy.MetricKind.PRODUCTION,
        "kg/hr",
        "wet feed mass rate",
        "NeqSim stream result",
        "single steady state",
        ProcessModelDebottleneckRanking.RankingDirection.MAXIMIZE,
        1.0e-8,
        1.0e-8,
        0.5,
        0.9);

ProcessModelDebottleneckRanking ranking =
    new ProcessModelDebottleneckRanking(
        "separator-portfolio",
        "Separator alternatives portfolio",
        "brownfield screening alternatives rev A",
        productionPolicy);

ProcessModelDebottleneckRanking.RankingResult ranked =
    ranking.rank(Arrays.asList(study1100, study1150, study1200));

ProcessModelDebottleneckRanking.CandidateEvidence best = ranked.getBestCandidate();
List<ProcessModelDebottleneckRanking.CandidateEvidence> rejected =
    ranked.getRejectedCandidates();
```

The policy above requires exact metric id, name, kind, unit, basis, provenance, and effective
period. The first tolerance is in `kg/hr` for ranking ties. The second is dimensionless and applies
only to repeated finite simulator values from an otherwise identical baseline; metadata and selected
parameter values still match exactly. The two confidence floors apply separately to the documented
capacity alternative and the baseline/alternative metric evidence; use `Double.NaN` only when a
confidence floor is deliberately unset. A submitted study is rankable only when it:

- completed both scenarios and independently verified convergence and feasibility;
- restored the complete installed-capacity state and reconverged the pre-study process state;
- supplies a finite `alternative - baseline` delta for the declared metric; and
- reproduces the reference baseline's search identity/provenance, selected parameter vector and
  evidence schema exactly, with finite metric/objective/constraint values inside the declared
  dimensionless relative tolerance.

The first otherwise-qualified submission establishes the baseline reference. This deliberately
strict comparison prevents alternatives based on a changed candidate set, process configuration,
constraint registration, objective definition, data period, emission factor, or price basis from
being silently mixed into one list. Rejected rows remain available through
`getRejectedCandidates()` and `getCandidatesInInputOrder()` with a `CandidateStatus` and explicit
diagnostics.

Ranking values are always the declared metric's paired delta in its stated unit. Candidates are
ordered by the policy direction. The tie tolerance is in that same unit; ties receive competition
ranks and retain deterministic input order. Run separate rankings for production, power, emissions,
or screening value. A screening-economic ranking is only comparable when currency/time basis,
factor provenance, effective period, and confidence match exactly; it is not an NPV calculation or
investment decision.

For weighted field-concept decisions across economics, risk, emissions, strategic fit, and other
normalized criteria, use the field-development `DevelopmentOptionRanker`. That is a separate MCDA
layer with accountable weights. `ProcessModelDebottleneckRanking` deliberately stays at the
simulator-evidence layer and never invents those weights.

`RankingPolicy`, `CandidateEvidence`, and `RankingResult` are immutable and Java-serializable. The
result retains each complete immutable `StudyResult`, so JPype callers can inspect the original and
applied capacity states, selected operating points, physical constraint margins, boundary evidence,
all registered metrics, restoration flags, and diagnostics after ranking.

---

## References

### Related Documentation

| Document | Path | Description |
|----------|------|-------------|
| Optimization Overview | [OPTIMIZATION_OVERVIEW.md](OPTIMIZATION_OVERVIEW) | When to use which optimizer |
| Capacity Constraint Framework | [../CAPACITY_CONSTRAINT_FRAMEWORK.md](../CAPACITY_CONSTRAINT_FRAMEWORK) | Detailed constraint architecture |
| Production Optimization Guide | [../../examples/PRODUCTION_OPTIMIZATION_GUIDE.md](../../examples/PRODUCTION_OPTIMIZATION_GUIDE) | Complete Java/Python examples |
| External Integration | [../../integration/EXTERNAL_OPTIMIZER_INTEGRATION.md](../../integration/EXTERNAL_OPTIMIZER_INTEGRATION) | SciPy/NLopt integration |
| Batch Studies | [batch-studies.md](batch-studies) | Parameter sensitivity analysis |
| Multi-Objective | [multi-objective-optimization.md](multi-objective-optimization) | Pareto optimization details |

### Source Code References

| Class | Package | Purpose |
|-------|---------|---------|
| `ProductionOptimizer` | `neqsim.process.util.optimizer` | Main optimization class |
| `ProcessOptimizationEngine` | `neqsim.process.util.optimizer` | Throughput-focused engine |
| `CapacityConstraint` | `neqsim.process.equipment.capacity` | Constraint definition |
| `CapacityConstrainedEquipment` | `neqsim.process.equipment.capacity` | Equipment interface |
| `EquipmentCapacityStrategyRegistry` | `neqsim.process.equipment.capacity` | Strategy plugin system |
| `ProcessConstraintEvaluator` | `neqsim.process.util.optimizer` | Constraint evaluation |

---

*Last updated: January 2026*
