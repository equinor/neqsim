---
layout: default
title: Bow-Tie Analysis
parent: Risk Framework
description: "Bow-tie risk analysis for process plants using NeqSim. Model threats, barriers, consequences, and top events with the BowTieModel class."
---


## Overview

A bow-tie diagram shows how a hazardous event can happen and what it can lead to. Threats are on the left, the top event
is in the middle and consequences are on the right. Prevention barriers stop a threat before the top event. Mitigation
barriers limit the damage after it.

```
THREATS            PREVENTION       TOP EVENT        MITIGATION        CONSEQUENCES
                   BARRIERS                          BARRIERS

[Blocked outlet] ─▶ [HIPPS] ──────┐                ┌─▶ [ESD] ────────▶ [Fire]
[External fire] ──▶ [Fire prot.] ─┼─▶ [Overpressure]
[Corrosion leak] ─────────────────┘                └─▶ [Bund] ───────▶ [Pollution]
```

| Class | Purpose |
|-------|---------|
| `BowTieModel` | One bow-tie: threats, barriers, consequences, links and the frequency calculation |
| `BowTieAnalyzer` | Several bow-ties, with a small library of threats for overpressure and loss of containment |
| `BowTieSvgExporter` | Drawing as SVG or HTML |
| `MahBowTieBuilder` | Ready-made bow-ties for major accident hazards, see [MAH bow-tie screening](../safety/mah_bowtie_fiv_screening) |

The classes are in `neqsim.process.safety.risk.bowtie`, and `MahBowTieBuilder` is in `neqsim.process.safety.hazid`.

## Example

The case is invented. HIPPS acts on the blocked outlet and passive fire protection on the external fire. Nothing stops
the corrosion leak. The program checks its own results.

```java
import neqsim.process.safety.risk.bowtie.BowTieModel;
import neqsim.process.safety.risk.bowtie.BowTieModel.Barrier;
import neqsim.process.safety.risk.bowtie.BowTieModel.BarrierType;
import neqsim.process.safety.risk.bowtie.BowTieModel.Consequence;
import neqsim.process.safety.risk.bowtie.BowTieModel.Threat;
import neqsim.process.safety.risk.bowtie.BowTieSvgExporter;
import neqsim.process.safety.risk.sis.SafetyInstrumentedFunction;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class BowTieExample {
  private static final Logger logger = LogManager.getLogger(BowTieExample.class);

  public static void main(String[] args) {
    BowTieModel model = new BowTieModel("H1", "Overpressure in separator");

    // Threats: ID, name and frequency per year
    model.addThreat(new Threat("T1", "Blocked outlet", 0.1));
    model.addThreat(new Threat("T2", "External fire", 0.01));
    model.addThreat(new Threat("T3", "Corrosion leak", 0.02));

    // Consequences: ID, name and severity class. The probability is 1 if it is not set.
    model.addConsequence(new Consequence("C1", "Fire", 5));
    Consequence pollution = new Consequence("C2", "Pollution", 3);
    pollution.setProbability(0.5);
    model.addConsequence(pollution);

    // Barriers: ID, name and probability of failure on demand (PFD). The type is PREVENTION if it is not set.
    Barrier hipps = new Barrier("B1", "HIPPS", 0.01);
    hipps.setSif(SafetyInstrumentedFunction.builder().id("SIF-001").name("HIPPS")
        .category(SafetyInstrumentedFunction.SIFCategory.HIPPS).sil(2).pfd(0.001).build());
    model.addBarrier(hipps); // the PFD is now 0.001, from the safety function
    model.addBarrier(new Barrier("B2", "Passive fire protection", 0.1));
    Barrier shutdown = new Barrier("B3", "Gas detection and shutdown", 0.05);
    shutdown.setBarrierType(BarrierType.MITIGATION);
    model.addBarrier(shutdown);
    Barrier bund = new Barrier("B4", "Bund", 0.2);
    bund.setBarrierType(BarrierType.MITIGATION);
    model.addBarrier(bund);

    // Links: a barrier reduces only what it is linked to
    model.linkBarrierToThreat("T1", "B1");
    model.linkBarrierToThreat("T2", "B2");
    model.linkBarrierToConsequence("C1", "B3");
    model.linkBarrierToConsequence("C2", "B4");

    model.calculateRisk();
    assert Math.abs(model.getUnmitigatedFrequency() - 0.13) < 1.0e-12;
    assert Math.abs(model.getMitigatedFrequency() - 0.0211) < 1.0e-12;
    assert Math.abs(model.getTotalRRF() - 6.16) < 0.01;
    assert model.getCalculationNotes().isEmpty();

    for (Threat threat : model.getThreats()) {
      logger.info("{}: {} per year", threat.getDescription(), model.getMitigatedFrequencyForThreat(threat.getId()));
    }
    for (Consequence consequence : model.getConsequences()) {
      logger.info("{}: {} per year", consequence.getDescription(),
          model.getFrequencyForConsequence(consequence.getId()));
    }
    assert Math.abs(model.getMitigatedFrequencyForThreat("T3") - 0.02) < 1.0e-12;
    assert Math.abs(model.getFrequencyForConsequence("C1") - 0.0211 * 0.05) < 1.0e-12;
    assert Math.abs(model.getFrequencyForConsequence("C2") - 0.0211 * 0.2 * 0.5) < 1.0e-12;

    // What if the HIPPS is out of service?
    hipps.setFunctional(false);
    model.calculateRisk();
    assert Math.abs(model.getMitigatedFrequency() - 0.121) < 1.0e-12;
    hipps.setFunctional(true);

    // Reports. The exporter runs the calculation itself.
    String svg = new BowTieSvgExporter(model).export();
    assert svg.contains("Risk Reduction: 6.2x");
    logger.info(model.toVisualization());
    logger.info(model.toJson());
  }
}
```

| Result | Per year |
|--------|---------:|
| Sum of the threats | 0.13 |
| Blocked outlet, after HIPPS | 0.0001 |
| External fire, after passive fire protection | 0.001 |
| Corrosion leak, no barrier | 0.02 |
| **Top event** | **0.0211** |
| Fire, after gas detection and shutdown | 0.001055 |
| Pollution, after the bund and probability 0.5 | 0.00211 |
| Top event with the HIPPS out of service | 0.121 |

## Calculation

Top event frequency:

$$f_{top} = \sum_i f_i \prod_{j \in P_i} PFD_j$$

Frequency of consequence $c$:

$$f_c = p_c \sum_i f_i \prod_{j \in P_i \cup M_c} PFD_j$$

$f_i$ is the frequency of active threat $i$, $P_i$ the working prevention barriers that act on it, $M_c$ the working
mitigation barriers that act on the consequence, and $p_c$ the probability of the consequence. When no barrier is on both
sides, this is $f_c = p_c \, f_{top} \prod_{j \in M_c} PFD_j$.

| Case | What the calculation does |
|------|---------------------------|
| Barrier with a link | Acts only where it is linked |
| Barrier without any link | Acts on every threat or consequence of its side. `getCalculationNotes()` lists it, because this is often too optimistic |
| Barrier of type `BOTH` | Counts once on a path. If it failed before the top event, it gets no credit after it |
| Prevention barrier linked only to a consequence, or mitigation barrier linked only to a threat | No credit. `getCalculationNotes()` lists it |
| `setFunctional(false)` | No credit |
| `setActive(false)` on a threat | The threat is not counted |
| Placeholder value | The results that need it are NaN, and are left out of the JSON |
| PFD or probability outside 0 to 1, negative frequency, unknown ID in a link, ID used twice | Stops with an error |

The calculation multiplies the PFD values, so it holds only for barriers that fail independently of each other. Two
functions that share a sensor, a valve or a power supply are not independent. Severity is not used in the frequencies.

## Ready-made bow-ties

`MahBowTieBuilder.build(MahType)` gives a starting point for a workshop. Its frequencies, PFD values and severities are
placeholders, and `calculateRisk()` gives NaN until they are replaced with `setFrequency` and `setPfd`. The barriers have
no links. Add the links before you use the result.

## Good practice

1. Find the barriers in a HAZOP or a similar study.
2. Take PFD values from the safety requirement specification or a reliability database, and note the source.
3. Check that the barriers are independent.
4. Link every barrier, so that `getCalculationNotes()` is empty.
5. Update the bow-tie when equipment or procedures change.

## Standards

- ISO 31000: Risk management
- ISO 17776: Major accident hazard management
- IEC 61511: Safety instrumented systems for the process industry
