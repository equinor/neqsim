---
layout: default
title: Monte Carlo Simulation
parent: Risk Framework
description: "Monte Carlo reliability simulation for process systems. Run stochastic failure/repair simulations to estimate availability, production loss, and maintenance costs."
---


Monte Carlo simulation provides probabilistic production forecasts by randomly sampling equipment failure events over a time horizon.

---

## Overview

Traditional deterministic analysis uses single-point estimates:
- "Production will be 100,000 tonnes"

Monte Carlo provides probability distributions:
- "P50 production is 95,000 tonnes"
- "P90 production (90% confidence) is 88,000 tonnes"
- "Expected availability is 96.5%"

---

## Mathematical Foundation

### Stochastic Failure Model

Equipment failures are modeled as a Poisson process with exponential inter-arrival times.

**Time to next failure:**

$$T_f \sim \text{Exponential}(\lambda)$$

$$f(t) = \lambda e^{-\lambda t}, \quad t \geq 0$$

Where $\lambda$ is the failure rate (failures per hour).

**Mean time to failure:**

$$E[T_f] = \frac{1}{\lambda} = \text{MTTF}$$

**Sampling algorithm:**

$$T_f = -\frac{1}{\lambda} \ln(U), \quad U \sim \text{Uniform}(0,1)$$

### Repair time and production accounting

`OperationalRiskSimulator` samples exponential interarrival times for each equipment item and
uses its configured MTTR as a fixed repair duration. The event generator can produce another
failure during a repair. Availability counts the union of repair intervals inside the observation
window. Failure counts include each sampled start.

The simulator integrates the saleable rate between successive failure and repair events. The
baseline is the upper limit. While several repairs overlap, the lowest active single-failure rate
limits production. This is an approximation for units in series and in separate systems. Compressors and
pumps in parallel trains at the same splitter are handled together: each combination of failed trains that
occurs is simulated once, so two of two trains down give zero production.

For two equal trains with 12 failures per year each and 72 hours of repair, the simulated production is 90.6% of
full production. Each train is available 90.6% of the time, because a new failure can start during a repair. If each
train can take the full flow, set `setTrainCapacityFactor(2.0)`; production then stops only when both are down.

### Delivery pressure

For a 120 bara export stream that falls to 55 bara on a compressor trip, a 100 bara delivery
contract means zero saleable gas during repair, even if the simulated mass flow is unchanged.
For a 55 bara minimum, that same flow meets the pressure requirement. Only pressure is checked.
Other conditions such as temperature and composition require separate evaluation.

Configure both calculations on the same solved process and streams.

```java
OperationalRiskSimulator risk = new OperationalRiskSimulator(processSystem);
risk.setFeedStreamName("Well Feed").setProductStreamName("Export Gas");
risk.setMinimumProductPressure(100.0, "bara");
risk.addEquipmentMtbf("Export Compressor", 25000.0, 72.0);
OperationalRiskResult year = risk.setRandomSeed(42).runSimulation(1000, 365);

DegradedOperationOptimizer optimizer =
    new DegradedOperationOptimizer(processSystem, "Well Feed", "Export Gas");
optimizer.setMinimumProductPressure(100.0, "bara");
DegradedOperationResult trip = optimizer.optimizeWithEquipmentDown("Export Compressor");
```

The baseline must meet the minimum. Review `year.getUnresolvedEquipment()` before using the
forecast. An unresolved consequence receives zero production credit as a conservative assumption.
For example, unchanged nominal flow after a complete trip without a product specification does
not establish that the product can be sold. In this case the optimizer retains the nominal rate
for diagnosis and reports `trip.isConverged() == false`. Check this flag before using capacity.

---

## Using OperationalRiskSimulator

### Basic Usage

```java
// Create simulator
OperationalRiskSimulator simulator = new OperationalRiskSimulator(processSystem);

// Configure streams for production measurement
simulator.setFeedStreamName("Well Feed");
simulator.setProductStreamName("Export Gas");

// Add equipment reliability data
// Parameters: name, failure rate (per year), MTTR (hours)
simulator.addEquipmentReliability("HP Compressor", 0.5, 24);
simulator.addEquipmentReliability("LP Compressor", 0.5, 24);
simulator.addEquipmentReliability("Export Pump", 0.2, 8);
simulator.addEquipmentReliability("Separator", 0.1, 4);

// Set random seed for reproducibility
simulator.setRandomSeed(42);

// Run simulation: 10,000 iterations, 365 days
OperationalRiskResult result = simulator.runSimulation(10000, 365);
```

### Interpreting Results

```java
// Production statistics
System.out.println("Expected production: " + result.getMeanProduction() + " kg");
System.out.println("P10 production: " + result.getP10Production() + " kg");
System.out.println("P50 production: " + result.getP50Production() + " kg");
System.out.println("P90 production: " + result.getP90Production() + " kg");

// Availability
System.out.println("Expected availability: " + result.getMeanAvailability() + "%");

// Downtime events
System.out.println("Expected downtime events: " + result.getMeanFailureCount());
System.out.println("Expected total downtime: " + result.getMeanDowntimeHours() + " hours");

System.out.println("Trips requiring review: " + result.getUnresolvedEquipment());
```

---

## Percentile Interpretation

| Percentile | Meaning | Use Case |
|------------|---------|----------|
| **P10** | 10% chance of exceeding | Optimistic scenario |
| **P50** | 50% chance of exceeding | Most likely scenario |
| **P90** | 90% chance of exceeding | Conservative planning |
| **Mean** | Expected (average) value | Financial budgeting |

### Visual Example

```
Production Distribution (10,000 iterations)
───────────────────────────────────────────

        ▲ Frequency
        │
        │        ████
        │       ██████
        │      ████████
        │     ██████████
        │    ████████████
        │   ██████████████
        │  ████████████████
        │ ██████████████████
        ├──┬──┬──┬──┬──┬──┬──┬──► Production
           P10  P50 Mean P90

P10 = 88,000 tonnes (optimistic)
P50 = 95,000 tonnes (median)
Mean = 94,500 tonnes (expected)
P90 = 99,000 tonnes (conservative)
```

---

## Advanced Configuration

### Equipment-Specific Failure Modes

```java
// Create custom failure mode
EquipmentFailureMode degradedMode = EquipmentFailureMode.builder()
    .name("Partial fouling")
    .type(FailureType.DEGRADED)
    .capacityFactor(0.7)  // 70% capacity when degraded
    .build();

// Add with custom failure mode
simulator.addEquipmentReliability("Heat Exchanger", 1.0, 48, degradedMode);
```

### Correlated Failures

For common-cause failures (e.g., power outage affecting multiple equipment):

```java
// Define correlation group
simulator.addCorrelatedFailureGroup(
    "Power System",
    Arrays.asList("Compressor A", "Compressor B", "Pump A"),
    0.05,  // 5% of failures are correlated
    4.0    // 4 hour common repair time
);
```

### Seasonal Variation

```java
// Vary production rate by season (e.g., gas demand)
Map<Integer, Double> seasonalFactors = new HashMap<>();
seasonalFactors.put(1, 1.2);   // January: 120%
seasonalFactors.put(7, 0.8);   // July: 80%
// ... other months

simulator.setSeasonalProductionFactors(seasonalFactors);
```

---

## Convergence Analysis

### Determining Iteration Count

The number of iterations $N$ affects result accuracy:

**Standard error of mean:**

$$SE = \frac{\sigma}{\sqrt{N}}$$

**Required iterations for precision $\epsilon$:**

$$N = \left(\frac{z \cdot \sigma}{\epsilon}\right)^2$$

Where $z = 1.96$ for 95% confidence.

### Convergence Check

```java
// Run with increasing iterations
int[] iterations = {100, 500, 1000, 5000, 10000};

for (int n : iterations) {
    OperationalRiskResult result = simulator.runSimulation(n, 365);
    System.out.printf("N=%d: P50=%.0f, StdErr=%.1f%n",
        n, result.getP50Production(), result.getStandardError());
}
```

Typical output:
```
N=100: P50=94500, StdErr=2500
N=500: P50=94800, StdErr=1100
N=1000: P50=95100, StdErr=780
N=5000: P50=94950, StdErr=350
N=10000: P50=95000, StdErr=245
```

**Rule of thumb:** Use N ≥ 10,000 for financial decisions.

---

## System Availability Calculation

### Series System

For equipment in series (all must operate):

$$A_{\text{series}} = \prod_{i=1}^{n} A_i$$

### Parallel System (Redundancy)

For k-out-of-n redundancy:

$$A_{\text{parallel}} = \sum_{i=k}^{n} \binom{n}{i} A^i (1-A)^{n-i}$$

For 1-out-of-2 (simple redundancy):

$$A_{\text{1oo2}} = 1 - (1-A_1)(1-A_2)$$

### Example: Compressor System

```java
// Two parallel compressors, each 99% available
double A_single = 0.99;
double A_parallel = 1 - Math.pow(1 - A_single, 2);  // 99.99%

// Three compressors, need 2 operating
int n = 3, k = 2;
double A_2oo3 = 0;
for (int i = k; i <= n; i++) {
    A_2oo3 += binomial(n, i) * Math.pow(A_single, i) * Math.pow(1-A_single, n-i);
}
// A_2oo3 ≈ 99.97%
```

---

## Output Formats

### Summary Statistics

```java
String summary = result.getSummary();
```

Output:
```
═══════════════════════════════════════════════════════════
            MONTE CARLO SIMULATION RESULTS
═══════════════════════════════════════════════════════════
Iterations: 10,000
Horizon: 365 days
Random Seed: 42

PRODUCTION STATISTICS:
─────────────────────────────────────────────────────────
  Design Production:      100,000,000 kg
  Expected Production:     95,200,000 kg (95.2%)
  P10 Production:          98,500,000 kg
  P50 Production:          95,400,000 kg
  P90 Production:          91,200,000 kg
  Standard Deviation:       2,450,000 kg
  95% Confidence Interval: [94,900,000 - 95,500,000]

AVAILABILITY:
─────────────────────────────────────────────────────────
  Expected Availability:   96.2%
  Expected Downtime:       333 hours/year
  Expected Events:         3.2 failures/year

EQUIPMENT CONTRIBUTION TO DOWNTIME:
─────────────────────────────────────────────────────────
  HP Compressor:    145 hours (43.5%)
  LP Compressor:    142 hours (42.6%)
  Export Pump:       32 hours (9.6%)
  Separator:         14 hours (4.2%)
═══════════════════════════════════════════════════════════
```

### JSON Export

```java
String json = result.toJson();
```

---

## Integration with Risk Matrix

Monte Carlo results can populate risk matrix probability categories:

```java
// Get failure frequency from simulation
double compressorFailures = result.getEquipmentFailureCount("HP Compressor") / years;
ProbabilityCategory prob = ProbabilityCategory.fromFrequency(compressorFailures);

// Get consequence from production impact
double productionLoss = result.getProductionLossFromEquipment("HP Compressor");
ConsequenceCategory cons = ConsequenceCategory.fromProductionLoss(productionLoss);

// Add to risk matrix
riskMatrix.addRiskItem("HP Compressor", prob, cons, estimatedCost);
```

---

## Best Practices

1. **Use sufficient iterations** (≥10,000 for decisions)
2. **Set random seed** for reproducibility
3. **Validate with historical data** when available
4. **Include all significant failures** (not just trips)
5. **Consider correlations** between equipment
6. **Report confidence intervals**, not just point estimates
7. **Sensitivity analysis** on uncertain parameters

---

## See Also

- [Equipment Failure Modeling](equipment-failure)
- [Risk Matrix](risk-matrix)
- [Mathematical Reference](mathematical-reference)
- [API Reference](api-reference#operationalrisksimulator)
