---
layout: default
title: Degraded Operation
parent: Risk Framework
description: "Degraded operation analysis for process plants. Model partial equipment failures, reduced capacity scenarios, and production impact using NeqSim simulations."
---


When equipment fails, plants often continue operating at reduced capacity. The `DegradedOperationOptimizer` finds the best operating strategy during equipment outages.

---

## Overview

Instead of a complete shutdown, degraded operation may allow:

- **Partial production** at reduced rate
- **Continued operation** of the remaining parallel trains
- **Operating mode changes** to maximize output
- **Graceful degradation** until repairs complete

---

## Optimization Objectives

The optimizer can target different objectives:

| Objective | Description |
|-----------|-------------|
| **MAXIMIZE_PRODUCTION** | Get maximum output (default) |
| **MAXIMIZE_REVENUE** | Consider product prices |
| **MINIMIZE_ENERGY** | Reduce energy consumption |
| **MINIMIZE_FLARING** | Reduce environmental impact |
| **MAINTAIN_QUALITY** | Keep product on-spec |

---

## Using DegradedOperationOptimizer

### Basic Usage

```java
DegradedOperationOptimizer optimizer = new DegradedOperationOptimizer(processSystem, "feed", "export")
    .setMinimumProductPressure(90.0, "bara");
DegradedOperationResult result = optimizer.optimizeWithEquipmentDown("Compressor A");
if (result.isConverged()) {
    System.out.println("Feed (kg/h) " + result.getOptimalFlowRate());
    System.out.println("Product (kg/h) " + result.getOptimalProduction());
} else {
    System.out.println(result.getNotes());
}
```

### With Objective Selection

```java
// Optimize for revenue (considers product prices)
optimizer.setObjective(OptimizationObjective.MAXIMIZE_REVENUE);

Map<String, Double> productPrices = new HashMap<>();
productPrices.put("gas", 500.0);
productPrices.put("oil", 600.0);
productPrices.put("condensate", 400.0);
optimizer.setProductPrices(productPrices);

DegradedOperationResult result = optimizer.optimizeWithEquipmentDown(failure);
```

---

## DegradedOperationResult

The result contains the optimized operating strategy:

```java
public class DegradedOperationResult {
    // Production metrics
    double getNormalProduction();     // Before failure
    double getOptimalProduction();    // Optimized degraded
    double getProductionRecovery();   // % of normal achieved

    // Operating adjustments
    List<OperatingAdjustment> getAdjustments();

    // Recovery plan
    RecoveryPlan getRecoveryPlan();

    // Constraints
    List<OperatingConstraint> getActiveConstraints();
    List<OperatingConstraint> getViolatedConstraints();
}
```

### OperatingAdjustment

```java
public class OperatingAdjustment {
    String getEquipment();           // Equipment to adjust
    String getParameter();           // What to change
    double getCurrentValue();        // Current setting
    double getRecommendedValue();    // New setting
    String getAction();              // Human-readable action
    double getProductionGain();      // Expected improvement
}
```

---

## Optimization Strategies

### 1. Parallel train trips

When a compressor or pump trips in one of several parallel trains, the optimizer closes that train at the
splitter and keeps the others running. A train is a branch between a splitter and the mixer or separator where
the branches meet again. It can hold more units, such as a scrubber, a second stage and an anti-surge recycle.

The remaining trains take no more than their **normal flow**, and the feed is reduced until that fits. In a plant
with 100,000 kg/h feed, 21,770 kg/h export gas and two equal trains, a trip of one gives 10,885 kg/h at 50,000 kg/h
feed. If the trains have spare capacity, state it relative to the normal flow:

```java
// Two trains that can each take the full flow
DegradedOperationResult spare = new DegradedOperationOptimizer(processSystem, "feed", "export")
    .setMinimumProductPressure(90.0, "bara")
    .setTrainCapacityFactor(2.0)
    .optimizeWithEquipmentDown("Compressor A");
```

`getNotes()` names the splitter and the capacity that was used. The whole feed is reduced, so other products,
such as oil, go down as well. The result is unresolved, with `isConverged() == false`, when

- the remaining train has no flow in the normal case (a standby machine), since its capacity is not known,
- the unit takes its flow from a splitter whose other outlets never meet the same stream again,
- the machine is bypassed instead of stopped, or gas from elsewhere still enters the closed train.

### 2. Feed rate reduction

The optimizer searches ten descending feed rates from 100% to 10% of the first trial. For a trip, it
starts at the normal **feed** mass rate. In a separator plant, for example, a 100,000 kg/h feed may
produce only 21,770 kg/h of export gas. A cooler bypass that preserves the configured delivery pressure
can retain both normal rates.

```java
DegradedOperationResult reduced = optimizer.optimizeWithEquipmentDown(
    "Compressor A", EquipmentFailureMode.degraded(50.0));
```

For a partial capacity, the percentage applies to the normal inlet mass rate of the two-port unit.
The first trial scales the feed by the same fraction. In a parallel train, only that train is reduced: with
two equal trains and one at 50%, the first trial is 75% of the normal feed. Each candidate must meet the unit inlet
limit after simulation. This screening assumes no spare capacity and can miss better operating
points in nonlinear networks. Check `isConverged()` and review `getNotes()` before using any rates.

### 3. Operating Point Shift

Adjust operating conditions (pressure, temperature) to maximize throughput:

```java
// Find pressure adjustments
for (OperatingAdjustment adj : result.getAdjustments()) {
    if (adj.getParameter().contains("pressure")) {
        System.out.printf("%s: Adjust %s from %.1f to %.1f bar%n",
            adj.getEquipment(),
            adj.getParameter(),
            adj.getCurrentValue(),
            adj.getRecommendedValue());
    }
}
```

### 4. Product Slate Optimization

When multiple products are possible, optimize the product mix:

```java
optimizer.setObjective(OptimizationObjective.MAXIMIZE_REVENUE);

// Different products have different values
Map<String, Double> productPrices = new HashMap<>();
productPrices.put("export_gas", 500.0);    // USD/tonne
productPrices.put("lpg", 450.0);
productPrices.put("condensate", 400.0);
productPrices.put("fuel_gas", 100.0);       // Low value
optimizer.setProductPrices(productPrices);

// Optimizer may recommend maximizing high-value products
DegradedOperationResult result = optimizer.optimizeWithEquipmentDown(failure);
```

---

## Operating Modes

The optimizer evaluates different operating modes:

```java
// Get available operating modes during outage
List<OperatingMode> modes = optimizer.evaluateOperatingModes(failure);

for (OperatingMode mode : modes) {
    System.out.printf("Mode: %s%n", mode.getName());
    System.out.printf("  Production: %.1f%% of normal%n", mode.getProductionPercent());
    System.out.printf("  Feasible: %s%n", mode.isFeasible());
    if (!mode.isFeasible()) {
        System.out.printf("  Constraint: %s%n", mode.getViolatedConstraint());
    }
}
```

Output:
```
Mode: Full parallel operation
  Production: 95.0% of normal
  Feasible: true

Mode: Reduced throughput
  Production: 70.0% of normal
  Feasible: true

Mode: Bypass mode
  Production: 60.0% of normal
  Feasible: false
  Constraint: Minimum separator pressure not met
```

---

## Recovery Planning

### Recovery Plan Generation

```java
// Generate step-by-step recovery plan
RecoveryPlan plan = optimizer.createRecoveryPlan(failure);

System.out.println("Recovery Plan:");
for (RecoveryStep step : plan.getSteps()) {
    System.out.printf("%d. [%s] %s%n",
        step.getSequence(),
        step.getTiming(),
        step.getAction());
}
```

Output:
```
Recovery Plan:
1. [Immediate] Reduce feed rate to 15,000 kg/hr
2. [Immediate] Increase Compressor B speed to 95%
3. [Immediate] Open bypass valve VLV-102 to 30%
4. [+15 min] Stabilize separator level at 55%
5. [+30 min] Optimize export pressure to 95 bar
6. [On repair] Restart Compressor A following procedure
7. [+1 hour after restart] Gradually redistribute load to 50/50
```

### RecoveryStep Details

```java
public class RecoveryStep {
    int getSequence();            // Step number
    String getTiming();           // When to execute
    String getAction();           // What to do
    String getEquipment();        // Which equipment
    String getParameter();        // What parameter
    double getTargetValue();      // Target setting
    String getSafetyNote();       // Safety considerations
    boolean requiresOperator();   // Manual action needed?
}
```

---

## Constraints Handling

### Defining Constraints

```java
// Add operating constraints
optimizer.addConstraint(new OperatingConstraint(
    "separator_pressure",
    ConstraintType.MINIMUM,
    30.0,  // bara
    "Separator pressure must stay above 30 bara for liquid recovery"
));

optimizer.addConstraint(new OperatingConstraint(
    "compressor_speed",
    ConstraintType.MAXIMUM,
    105.0,  // % of design
    "Compressor speed limited to 105% for mechanical integrity"
));
```

### Constraint Violations

```java
DegradedOperationResult result = optimizer.optimizeWithEquipmentDown(failure);

if (result.hasViolatedConstraints()) {
    System.out.println("Warning: Some constraints cannot be satisfied:");
    for (OperatingConstraint constraint : result.getViolatedConstraints()) {
        System.out.printf("  %s: %s%n",
            constraint.getParameter(),
            constraint.getDescription());
    }
}
```

---

## Multi-Failure Scenarios

### Multiple Equipment Down

The combined scenario accepts a list of names and treats each failure as a complete trip.

```java
DegradedOperationResult combined = optimizer.optimizeWithMultipleFailures(
    java.util.Arrays.asList("Compressor A", "Compressor C"));
if (!combined.isConverged()) {
    System.out.println(combined.getNotes());
}
```

### Cascading Failures

```java
// Primary failure triggers secondary issues
EquipmentFailureMode primary = EquipmentFailureMode.trip("HP Separator");

// Check for cascade effects
DependencyAnalyzer deps = new DependencyAnalyzer(process, topology);
DependencyResult cascade = deps.analyzeFailure("HP Separator");

// Include cascade in optimization
List<String> affectedEquipment = new ArrayList<>();
affectedEquipment.add("HP Separator");
affectedEquipment.addAll(cascade.getDirectlyAffected());

DegradedOperationResult result = optimizer.optimizeWithEquipmentUnavailable(affectedEquipment);
```

---

## Example: Compressor Outage Optimization

```java
// Complete example
ProcessSystem process = createGasProcessingPlant();

// Create optimizer
DegradedOperationOptimizer optimizer = new DegradedOperationOptimizer(process);
optimizer.setObjective(OptimizationObjective.MAXIMIZE_PRODUCTION);

// Add constraints
optimizer.addConstraint(new OperatingConstraint("export_pressure", MINIMUM, 80.0, "bara"));
optimizer.addConstraint(new OperatingConstraint("compressor_surge_margin", MINIMUM, 10.0, "%"));

// Simulate compressor trip
EquipmentFailureMode trip = EquipmentFailureMode.trip("Export Compressor A");

// Optimize
DegradedOperationResult result = optimizer.optimizeWithEquipmentDown(trip);

// Report
System.out.println("=== DEGRADED OPERATION OPTIMIZATION ===");
System.out.printf("Normal production: %.0f kg/hr%n", result.getNormalProduction());
System.out.printf("Optimal degraded:  %.0f kg/hr%n", result.getOptimalProduction());
System.out.printf("Recovery rate:     %.1f%%%n", result.getProductionRecovery());
System.out.println();
System.out.println("Recommended adjustments:");
for (OperatingAdjustment adj : result.getAdjustments()) {
    System.out.printf("  • %s: %s → %s%n",
        adj.getEquipment(),
        adj.getAction(),
        adj.getRecommendedValue() + " " + adj.getUnit());
}
```

Output:
```
=== DEGRADED OPERATION OPTIMIZATION ===
Normal production: 50000 kg/hr
Optimal degraded:  42500 kg/hr
Recovery rate:     85.0%

Recommended adjustments:
  • Export Compressor B: Increase speed → 98%
  • Well Feed: Reduce flow rate → 42500 kg/hr
  • LP Separator: Increase pressure → 25 bara
  • Recycle Valve: Open → 15%
```

---

## Best Practices

1. **Define all constraints** - Safety limits, equipment ratings
2. **Consider equipment limits** - Don't exceed design margins
3. **Test recovery plans** - Simulate before real events
4. **Include operator actions** - Not everything is automated
5. **Document procedures** - Create operating procedures from results
6. **Regular updates** - Re-optimize as equipment degrades

---

## See Also

- [Production Impact Analysis](production-impact)
- [Dependency Analysis](dependency-analysis)
- [API Reference](api-reference#degradedoperationoptimizer)
