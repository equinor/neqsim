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

## Solved thermal and CAPEX acceptance

`SubseaLineDesignOptimizationTest.selectsLeastCostThermallyFeasibleProfile` composes the same
selector with the existing convergence, mass-balance, solved outlet-temperature and Class 4 SURF
CAPEX contracts. The synthetic case fixes a 1 kg/s methane/ethane stream at 60 degrees Celsius
through one 5 km, 0.203075 m-ID Darcy-Weisbach flowline. Both alternatives retain the same edge,
wall, material and installation basis:

- candidate 0 is the cheaper uninsulated route profile with 30 W/(m2 K), a 2/4/6 degrees Celsius
  ambient profile and no costed insulation;
- candidate 1 uses 100 mm typed PU-foam insulation, a 4 degrees Celsius ambient and a calculated
  bore-area U-value of 0.530151 W/(m2 K).

The shared arrival constraint is 25 degrees Celsius. The exact local ECJ 3.41.0 Java-17-language
compile and Java 21.0.13.1 Surefire run produced:

| Candidate | Outlet temperature | Class 4 total SURF CAPEX | Feasible |
| --- | ---: | ---: | --- |
| Uninsulated profile | 4.000000 degrees Celsius | 53.484505 MUSD | No |
| 100 mm PU foam | 34.998110 degrees Celsius | 53.579232 MUSD | Yes |

Complete discrete enumeration rejects the cheaper candidate and selects the insulated candidate.
The selected outlet also matches an independently assembled steady plug-flow energy equation to
1e-8 K, the hydraulic model identity is unchanged, and whole-network mass residual remains below
1e-8 kg/s.

This is a deterministic synthetic optimizer/thermal/CAPEX integration check. The Darcy edge uses
its documented lumped thermal representation; it is not distributed multiphase heat-transfer,
project route-temperature, insulation-vendor, field-arrival-temperature or cost qualification.
Replace the synthetic profiles, thermal properties, installation basis and constraint with
project evidence before design use. Beggs-Brill/two-fluid comparison and transient qualification
remain separate from this optimization acceptance.
