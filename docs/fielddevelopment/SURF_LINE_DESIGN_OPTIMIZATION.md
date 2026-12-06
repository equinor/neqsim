---
title: "Route-profiled SURF line-design optimization"
description: "Switch uniform and route-profiled thermal alternatives on one canonical network edge."
---

This example extends the canonical `SubseaProductionSystem` line-design decision variable. It does
not create a second topology or optimizer. The selected `LineDesign` updates the existing
`LoopedPipeNetwork.NetworkPipe`; the edge's Beggs-Brill, two-fluid or single-phase hydraulic
model selection remains unchanged.

```java
double[] stationsM = {0.0, 2500.0, 5000.0};

LineDesign profiled =
    LineDesign.builder(8.625)
        .wallThicknessMm(8.0)
        .materialGrade("X52")
        .installationMethod("S-lay")
        .heatTransferProfile(stationsM, new double[] {2.0, 1.5, 1.0})
        .ambientTemperatureProfile(stationsM, new double[] {2.0, 4.0, 6.0})
        .dnvStF101Input(profiledPressureCase)
        .onBottomStabilityInput(profiledStabilityCase)
        .build();

LineDesign uniform =
    LineDesign.builder(10.75)
        .wallThicknessMm(12.0)
        .materialGrade("X65")
        .installationMethod("J-lay")
        .insulationThermalConductivityWmK(0.20)
        .insulationThicknessM(0.05)
        .ambientTemperatureC(4.0)
        .dnvStF101Input(uniformPressureCase)
        .onBottomStabilityInput(uniformStabilityCase)
        .build();

SubseaProductionSystem subsea = new SubseaProductionSystem("profile alternatives");
NetworkDecisionVariable selection =
    subsea.createLineDesignDecisionVariable(
        topology, "production-flowline", Arrays.asList(profiled, uniform), 0);

NetworkOptimizer optimizer = new NetworkOptimizer(topology.getHydraulicNetwork());
optimizer.addDecisionVariable(selection);
NetworkCandidateEvaluation trial = optimizer.evaluateCandidate(new double[] {1.0});
```

Profile stations are measured from the canonical edge's from-node. Every profile must start at
zero and end at the exact edge length. Candidate registration validates all alternatives before
any mutation. Each trial snapshots and restores diameter, wall thickness, uniform thermal
fallbacks, route profiles, thermal enablement and the selected design.

A profile already installed directly on the `NetworkPipe` is treated as externally owned, so
candidate registration fails rather than overwriting it. The optimizer may switch only profiles
owned by its registered alternatives.

The executable regression is
`SubseaLineDesignOptimizationTest.switchesAndRestoresRouteThermalProfileCandidates`. It checks
profiled-to-uniform-to-profiled switching, rejected-trial restoration and unchanged hydraulic
model identity. This is implementation and internal transaction evidence. Project route
temperatures, U-values, DNV-ST-F101 inputs, DNV-RP-F109 inputs and optimized selections still
require independent qualification before design use.
