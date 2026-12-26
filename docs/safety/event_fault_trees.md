---
title: "Event and Fault Trees (IEC 61025 / IEC 62502)"
description: "Quantitative event-tree and fault-tree analysis with EventTreeAnalyzer and FaultTreeAnalyzer — outcome frequencies, minimal cut sets, voting (k/N) gates, and IEC 61508 β-factor common-cause modelling for all gates."
---

# Event and Fault Trees

NeqSim provides two complementary risk-quantification engines under
`neqsim.process.safety.risk`:

| Class | Purpose | Standard |
|-------|---------|----------|
| `EventTreeAnalyzer` | Forward propagation of an initiating event through binary branches | IEC 62502 (2010) |
| `FaultTreeAnalyzer` | Top-down decomposition of a top event via AND / OR / k-of-N gates | IEC 61025 (2006) |

## Event tree

```java
EventTreeAnalyzer eta = new EventTreeAnalyzer("Gas leak", 1.0e-4);
eta.addBranch("Immediate ignition",   0.10);
eta.addBranch("Delayed ignition",     0.20);
eta.addBranch("Unfavourable wind",    0.50);

// All 2^3 outcomes, with probability and frequency per year
for (EventTreeAnalyzer.Outcome outcome : eta.evaluate()) {
  if (outcome.path.equals("Immediate ignition=N; Delayed ignition=Y; Unfavourable wind=Y")) {
    double explosionFrequency = outcome.frequencyPerYear; // 9.0e-6 per year
  }
}
String table = eta.report();
```

## Fault tree

```java
FaultTreeNode power = FaultTreeNode.basic("Power supply", 1.0e-3);

// 2 of 3 transmitters must fail, with a β-factor of 10 %
FaultTreeNode sensors = FaultTreeNode.voting("2oo3 PT", 2,
    FaultTreeNode.basic("PT-1", 1.0e-2),
    FaultTreeNode.basic("PT-2", 1.0e-2),
    FaultTreeNode.basic("PT-3", 1.0e-2)).withCCF(0.10);

// Two valves in series, both must fail
FaultTreeNode valves = FaultTreeNode.and("Valves stay open",
    FaultTreeNode.basic("ESV-1", 5.0e-3),
    FaultTreeNode.basic("ESV-2", 5.0e-3)).withCCF(0.10);

// The same power supply is used by the transmitters and the valves
FaultTreeNode top = FaultTreeNode.or("ESD fails",
    FaultTreeNode.or("No signal", sensors, power),
    FaultTreeNode.or("No closing", valves, power));

FaultTreeAnalyzer fta = new FaultTreeAnalyzer();
double probability = fta.topEventProbability(top);          // 2.788e-3
Set<List<String>> cutSets = fta.minimalCutSets(top, 3);     // 5 sets, [Power supply] first
```

In Python, `and` and `or` are reserved words. Use `getattr(FaultTreeNode, "and_")` and
`getattr(FaultTreeNode, "or_")`.

### Parts with the same name are the same part

A basic event is identified by its name. If "Power supply" is used in two branches, it is one power
supply, and it takes out both branches when it fails. Give different parts different names, for
example "PT-1" and "PT-2". The same name with two different probabilities gives an error.

The probability is calculated with each shared part failed and working, and the two answers are
weighted. Without a β-factor this is exact, but the time doubles for each shared part. If a gate depends on more than 20
shared parts, you get an error. A gate that is reused as one object, and whose parts are not used
elsewhere, counts as one shared part.

### Trees that give an error

- a gate without inputs, or a gate that is an input to itself
- a voting gate that needs less than one or more than all of its inputs
- a basic event without a name, or one name with two probabilities
- too many cut sets (use a lower `maxCardinality`)

## β-factor common-cause semantics

Per IEC 61508 Part 6, a β-factor models the fraction of failures that are
common-cause. NeqSim uses a convex combination:

$$
P_{\text{gate, CCF}} \;=\; (1-\beta)\,P_{\text{indep}} \;+\; \beta\,\max_i P_{\text{input}_i}
$$

The directional effect differs between gate types:

| Gate | Independent only | With β > 0 | Reason |
|------|------------------|------------|--------|
| **AND** | $\prod_i P_i$ — small | larger | Common cause defeats redundancy → failures coincide |
| **k-of-N voting** (k > 1) | probability of at least k failures — small | normally larger | As for AND |
| **OR**  | $1 - \prod_i (1-P_i)$ — slightly above $\max P_i$ | smaller | Replaces independent disjunction with single correlated event |

For **redundant safety systems** (AND and voting gates) β-factor *increases* the top-event
probability — this is the dominant CCF mechanism. For **series systems** (OR
gates) the convex combination simply caps probability at `max P_i`.

Example with a failure probability of 0.01 for each part and β = 10 %:

| Gate | Independent | With common cause |
|------|-------------|-------------------|
| Two valves in series (AND) | 0.000100 | 0.001090 |
| 2 of 3 transmitters (voting) | 0.000298 | 0.001268 |

Limits of the model:

- The common cause is not a basic event, so it is not shown in the cut sets. A redundant pair with a
  β-factor is still listed as a pair.
- If the inputs of a gate with a β-factor do not share the same parts, or its parts are also used
  elsewhere in the tree, the result can be higher than the formula for the gate alone. Reuse the same
  gate object to avoid this, or model the common cause as its own basic event.

## See also

- [HAZOP Worksheet](HAZOP.md)
- [FMEA Worksheet](FMEA.md)
- [Dispersion and Consequence Analysis](dispersion_and_consequence.md)
