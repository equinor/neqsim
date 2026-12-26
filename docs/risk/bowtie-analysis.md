---
layout: default
title: Bow-Tie Analysis
parent: Risk Framework
description: "Bow-tie risk analysis for process plants using NeqSim. Model threats, barriers, consequences, and top events with BowTieModel class."
---


## Overview

The Bow-Tie package provides tools for creating and analyzing bow-tie diagrams: a visual representation of risk scenarios with threats, prevention barriers, top event, mitigation barriers and consequences.

```
THREATS          PREVENTION         TOP EVENT        MITIGATION        CONSEQUENCES
                  BARRIERS                            BARRIERS

[Corrosion] ──▶ [Inspection] ─┐                  ┌─▶ [Detection] ──▶ [Fire]
                              │                  │
[Erosion] ───▶ [Monitoring] ──┼──▶ [Loss of] ────┼─▶ [ESD] ─────────▶ [Injury]
                              │    Containment   │
[Overpressure]▶ [PSV] ────────┘                  └─▶ [Containment] ─▶ [Pollution]
```

## Build and calculate a model

A bow-tie shows which barriers act on which threats and consequences. The result follows these links.

```java
import neqsim.process.safety.risk.bowtie.BowTieModel;

BowTieModel model = new BowTieModel("SEP-OVP", "Overpressure in separator");
model.addThreat(new BowTieModel.Threat("T1", "Blocked outlet", 0.1));
model.addThreat(new BowTieModel.Threat("T2", "External fire", 0.01));
model.addThreat(new BowTieModel.Threat("T3", "Corrosion leak", 0.02));
model.addConsequence(new BowTieModel.Consequence("C1", "Jet fire", 5));
model.addConsequence(new BowTieModel.Consequence("C2", "Oil spill", 3));

model.addBarrier(new BowTieModel.Barrier("B1", "HIPPS", 0.001));
model.addBarrier(new BowTieModel.Barrier("B2", "Passive fire protection", 0.1));
BowTieModel.Barrier detection = new BowTieModel.Barrier("B3", "Gas detection and shutdown", 0.05);
detection.setBarrierType(BowTieModel.BarrierType.MITIGATION);
model.addBarrier(detection);

model.linkBarrierToThreat("T1", "B1");
model.linkBarrierToThreat("T2", "B2");
model.linkBarrierToConsequence("C1", "B3");
model.calculateRisk();

double topEvent = model.getMitigatedFrequency();             // 0.0211 per year
double riskReduction = model.getTotalRRF();                  // 6.2
double fromFire = model.getMitigatedFrequencyForThreat("T2"); // 0.001 per year
double jetFire = model.getFrequencyForConsequence("C1");     // 0.0211 x 0.05 per year
double spill = model.getFrequencyForConsequence("C2");       // 0.0211 per year, no barrier
```

The corrosion leak has no barrier, so it gets no credit and dominates the result.

- A barrier is a prevention barrier until `setBarrierType` says `MITIGATION` or `BOTH`.
- A barrier without any link is taken to act on **all** threats or consequences. That is optimistic when it is not so.
  `getUnlinkedBarriers()` lists them, and so does `unlinkedBarriers` in `toMap()` and `toJson()`.
- A barrier that does not work (`setFunctional(false)`) gives no credit. A threat that is not active is not counted.
- A PFD or probability outside 0 to 1, a negative frequency, and a link to something that does not exist are refused.
- `Barrier.setSif` takes the PFD from a `SafetyInstrumentedFunction`.
- `Consequence.setProbability` gives the probability that the top event leads to this consequence.

## Ready-made bow-ties

`MahBowTieBuilder.build(MahType)` in `neqsim.process.safety.hazid` makes a bow-tie for a major accident hazard. Its
frequencies and PFD values are placeholders, and the barriers have no links. Until every threat has a value from
`setFrequency` and every barrier one from `setPfd`, `getMitigatedFrequency()` is NaN, and the drawing and the JSON say
that the values are placeholders. Check the barrier types and set the links before use.

`BowTieAnalyzer` makes bow-ties for the equipment in a `ProcessSystem` from a library of threats and consequences, and
adds the safety instrumented functions that are registered with `addAvailableSIF`.

## Output

- `toVisualization()` gives a text diagram.
- `toJson()` gives all threats, consequences and barriers with their results.
- `BowTieSvgExporter` makes a drawing.

## Calculation

Frequency of the top event, summed over the active threats:

$$f_{top} = \sum_i f_{threat,i} \prod_j PFD_{prevention,ij}$$

where $j$ runs over the functional prevention barriers that act on threat $i$.

Frequency of a consequence:

$$f_{consequence} = f_{top} \cdot P_{consequence} \prod_k PFD_{mitigation,k}$$

where $k$ runs over the functional mitigation barriers that act on that consequence. The barriers are taken as
independent.

## Best Practices

1. **Complete Barrier Identification**: Ensure all relevant barriers are identified through HAZOP or similar studies

2. **Realistic PFD Values**: Use documented PFD values from standards (IEC 61511) or reliability databases

3. **Independence**: Verify that barriers are truly independent (no common cause failures)

4. **Regular Review**: Update bow-tie models when equipment or procedures change

5. **Barrier Ownership**: Assign clear ownership for each barrier's maintenance and testing

## Standards References

- ISO 31000: Risk management — Guidelines
- Energy Institute: Guidance on bow-tie methodology
- CCPS: Layer of Protection Analysis
- UK HSE: Reducing Risks, Protecting People (R2P2)
