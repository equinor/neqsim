---
layout: default
title: Production Impact Analysis
parent: Risk Framework
description: "Production impact analysis from equipment failures. Calculate deferred production, revenue loss, and optimal spare parts strategies using process simulation."
---

Production Impact Analysis quantifies how equipment failures affect plant output, enabling prioritization of maintenance and investment decisions.

---

## Overview

When equipment fails, production is affected in several ways:

1. **Direct loss** - Equipment output stops or reduces
2. **Cascade effects** - Downstream equipment starved
3. **Bottleneck shifts** - Different equipment becomes limiting
4. **Quality changes** - Product specifications may change

The `ProductionImpactAnalyzer` uses NeqSim simulation to calculate these effects. A rate-only
simulation cannot by itself prove that flow through an inactive or bypassed unit remains saleable.
For complete trips, unchanged nominal product flow is therefore reported as unresolved unless a
configured product specification or a topology-aware model resolves the consequence.

---

## Key Metrics

### Production Loss Percentage

$$\text{Loss}_\% = \frac{P_{\text{normal}} - P_{\text{degraded}}}{P_{\text{normal}}} \times 100\%$$

### Revenue Impact

$$\text{Revenue Loss} = P_{\text{loss}} \times \text{Price} \times \text{Duration}$$

### Criticality Index

$$CI = \frac{\text{Production Loss}_\%}{\text{max(Production Loss across all equipment)}}$$

Equipment with $CI > 0.8$ is considered "critical".

---

## Using ProductionImpactAnalyzer

### Basic Analysis

```java
// Create analyzer
ProductionImpactAnalyzer analyzer = new ProductionImpactAnalyzer(processSystem);

// Configure streams
analyzer.setFeedStreamName("Well Feed");
analyzer.setProductStreamName("Export Gas");
analyzer.setProductPricePerKg(0.50);

// Optional: only count product delivered at or above the contractual pressure.
analyzer.setMinimumProductPressure(90.0, "bara");

// Analyze a specific failure
EquipmentFailureMode compressorTrip = EquipmentFailureMode.trip("HP Compressor");
ProductionImpactResult result = analyzer.analyzeFailureImpact("HP Compressor", compressorTrip);

// Get results
double productionLossPercent = result.getPercentLoss();
double economicLossPerHour = result.getEconomicLossPerHour();
List<String> affectedEquipment = result.getAffectedEquipment();
boolean consequenceResolved = result.isConverged();
```

When the failed product pressure is below the configured minimum, the analyzer reports zero
saleable production even if nominal mass flow remains unchanged. Without a product specification,
a complete trip that leaves nominal product flow unchanged returns `converged=false`,
`RecommendedAction.MANUAL_REVIEW`, and an explanatory `analysisNotes` value. This fail-closed state
prevents a rate-only result from being ranked as a confirmed 0% production loss.

### Analyzing All Equipment

```java
// Rank all equipment by criticality
Map<String, Double> criticality = analyzer.rankEquipmentByCriticality();

System.out.println("Equipment Criticality Ranking:");
for (Map.Entry<String, Double> entry : criticality.entrySet()) {
    String status = entry.getValue() > 80 ? "⚠️ CRITICAL" : "";
    System.out.printf("  %s: %.1f%% %s%n",
        entry.getKey(), entry.getValue(), status);
}
```

### Comparing Scenarios

```java
// Compare failure to complete plant stop
ProductionImpactResult failure = analyzer.analyzeFailureImpact(compressorTrip);
ProductionImpactResult plantStop = analyzer.comparePlantStop();

double severityRatio = failure.getPercentLoss() / plantStop.getPercentLoss();
System.out.println("Severity vs plant stop: " + (severityRatio * 100) + "%");
```

---

## ProductionImpactResult

The result object contains comprehensive impact data:

```java
public class ProductionImpactResult {
    // Production metrics
    double getBaselineProductionRate(); // kg/hr before failure
    double getProductionWithFailure();  // saleable kg/hr after failure
    double getAbsoluteLoss();           // kg/hr lost
    double getPercentLoss();            // 0-100%

    // Economic metrics
    double getEconomicLossPerHour();    // $/hr
    double getEconomicLossPerDay();     // $/day

    // Affected equipment
    List<String> getAffectedEquipment();

    // Bottleneck analysis
    String getNewBottleneck();
    double getNewBottleneckUtilization();

    // Resolution diagnostics
    boolean isConverged();
    String getAnalysisNotes();
    RecommendedAction getRecommendedAction();
}
```

---

## Impact Categories

### Direct Impact

Equipment's direct contribution to production:

```java
// For a compressor
double throughput = compressor.getInletStream().getFlowRate("kg/hr");
double directImpact = throughput;  // If compressor trips
```

### Cascade Impact

Downstream equipment affected by upstream failure:

```
HP Separator trips
    └─► HP Compressor starved (no gas feed)
        └─► Export Cooler no flow
            └─► Export Pipeline empty
```

```java
// Cascade analysis
List<String> cascade = result.getCascadeEffects();
// Returns: [HP Compressor, Export Cooler, Export Pipeline]
```

### Parallel Train Impact

A compressor or pump that trips in one of several parallel trains is isolated at the splitter that feeds the
trains. The remaining trains keep their normal flow, and the feed is reduced to match. With two equal trains the
loss is therefore 50%, and with all trains down it is 100%. `getParallelTrainHeader()` names the splitter, and is
null for a unit in series. State spare capacity with `setTrainCapacityFactor`, for example `2.0` when each of two
trains can take the full flow.

Cases that the model cannot answer, such as a standby machine without normal flow, are unresolved. Check
`isConverged()` before interpreting loss or revenue. See [Degraded Operation](degraded-operation.md) for the rules.

---

## Analysis Methods

```java
ProductionImpactAnalyzer analyzer = new ProductionImpactAnalyzer(processSystem, "feed", "export")
    .setMinimumProductPressure(90.0, "bara");

ProductionImpactResult reduced = analyzer.analyzeFailureImpact(
    "Compressor A", EquipmentFailureMode.degraded(50.0));
if (reduced.isConverged()) {
    System.out.println("Product (kg/h) " + reduced.getProductionWithFailure());
} else {
    System.out.println(reduced.getAnalysisNotes());
}

ProductionImpactResult trips = analyzer.analyzeMultipleFailures(
    java.util.Arrays.asList("Compressor A", "Pump B"));
if (!trips.isConverged()) {
    System.out.println(trips.getAnalysisNotes());
}
```

`degraded(50.0)` means 50% remaining capacity. For a partial failure, the analyzer uses the
normal inlet mass rate of a two-port unit as its capacity basis. It scales the configured
feed on a copy and checks the actual unit inlet after simulation. In a parallel train, only that train is reduced. Other feeds or recycles may
keep the inlet above the limit. An unresolved result requires further modeling.
The multiple-failure API takes equipment names and models complete trips.

---

## Economic Analysis

### Revenue Impact Calculation

```java
// Set economic parameters
analyzer.setProductPrice(500.0, "USD/tonne");  // Gas price
analyzer.setDowntimeCostPerHour(10000.0);       // Fixed costs

ProductionImpactResult result = analyzer.analyzeFailureImpact(failure);

// Get economic impact
double productionLoss = result.getProductionLoss();      // kg/hr
double revenueRate = productionLoss * 0.5 / 1000;        // USD/hr (at $500/tonne)
double fixedCosts = analyzer.getDowntimeCostPerHour();   // USD/hr
double totalHourlyCost = revenueRate + fixedCosts;       // Total USD/hr
```

### Annual Impact Projection

$$\text{Annual Cost} = \lambda \times \text{MTTR} \times \text{Hourly Cost}$$

```java
double failureRate = 0.5;    // per year
double mttr = 24.0;          // hours
double hourlyCost = 50000.0; // USD/hr

double annualImpact = failureRate * mttr * hourlyCost;  // $600,000/year
```

---

## Visualization

### Impact Summary Table

```java
// Generate summary for all equipment
String table = analyzer.generateImpactSummary();
```

Output:
```
╔════════════════════════╦═══════════╦═══════════════╦═══════════════╗
║ Equipment              ║ Loss (%)  ║ Revenue/hr    ║ Criticality   ║
╠════════════════════════╬═══════════╬═══════════════╬═══════════════╣
║ HP Compressor          ║   85.2%   ║   $42,600     ║ ⚠️ CRITICAL   ║
║ LP Compressor          ║   65.4%   ║   $32,700     ║ ⚠️ CRITICAL   ║
║ HP Separator           ║  100.0%   ║   $50,000     ║ ⚠️ CRITICAL   ║
║ Export Pump            ║   45.0%   ║   $22,500     ║ HIGH          ║
║ Condensate Pump        ║   12.5%   ║    $6,250     ║ MEDIUM        ║
║ Inlet Cooler           ║   18.3%   ║    $9,150     ║ MEDIUM        ║
╚════════════════════════╩═══════════╩═══════════════╩═══════════════╝
```

### JSON Export

```java
String json = result.toJson();
```

```json
{
  "equipment": "HP Compressor",
  "failureMode": "TRIP",
  "normalProduction": {
    "value": 50000,
    "unit": "kg/hr"
  },
  "degradedProduction": {
    "value": 7400,
    "unit": "kg/hr"
  },
  "productionLoss": {
    "value": 42600,
    "unit": "kg/hr",
    "percent": 85.2
  },
  "revenueImpact": {
    "hourly": 42600,
    "daily": 1022400,
    "currency": "USD"
  },
  "affectedEquipment": [
    "Export Cooler",
    "Export Pipeline"
  ],
  "cascadeEffects": [
    {
      "equipment": "Export Cooler",
      "effect": "No flow",
      "delay": "Immediate"
    }
  ]
}
```

---

## Integration with Other Tools

### With Risk Matrix

```java
// Populate risk matrix with impact data
RiskMatrix matrix = new RiskMatrix(process);

for (String equipment : analyzer.getAllEquipment()) {
    EquipmentFailureMode failure = EquipmentFailureMode.trip(equipment);
    ProductionImpactResult impact = analyzer.analyzeFailureImpact(failure);

    ConsequenceCategory consequence =
        ConsequenceCategory.fromProductionLoss(impact.getPercentLoss());

    // Add to risk matrix
    matrix.addRiskItem(equipment, probability, consequence, impact.getRevenueImpact());
}
```

### With Topology Analysis

```java
// Consider topology for cascade effects
ProcessTopologyAnalyzer topology = new ProcessTopologyAnalyzer(process);
topology.buildTopology();

// Find all downstream equipment
List<String> downstream = topology.getDownstreamEquipment("HP Separator");
// All downstream equipment will be affected by separator failure
```

---

## Best Practices

1. **Validate baseline** - Ensure normal production matches design
2. **Include all products** - Gas, oil, condensate may have different values
3. **Consider quality** - Off-spec product may have reduced value
4. **Account for startup** - Production ramp-up after repair
5. **Include cascade effects** - Use topology analysis
6. **Update prices** - Use current market prices
7. **Document assumptions** - Record all economic parameters

---

## See Also

- [Degraded Operation Optimization](degraded-operation)
- [Risk Matrix](risk-matrix)
- [Topology Analysis](topology)
- [API Reference](api-reference#productionimpactanalyzer)
