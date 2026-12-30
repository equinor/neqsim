---
title: "Exergy Analysis for Process Systems and Plant Models"
description: "Plant-wide exergy destruction analysis for NeqSim — identify thermodynamic inefficiency hotspots across ProcessSystem and multi-area ProcessModel flowsheets using the ExergyAnalysisReport API."
---

# Exergy Analysis

Exergy analysis quantifies the **thermodynamic inefficiency** (lost work) of each unit operation. Unlike energy balance alone, exergy destruction pinpoints *where* in the plant useful work is being wasted — the prime leverage points for efficiency improvement.

NeqSim provides a unified exergy API at three levels:

| Level | Class | Use When |
|-------|-------|----------|
| Single unit | `ProcessEquipmentInterface` | Check one piece of equipment |
| Flowsheet | `ProcessSystem` | One process area / single flowsheet |
| Multi-area plant | `ProcessModel` | Full plants composed of multiple `ProcessSystem` areas |

Results are returned as an [`ExergyAnalysisReport`](../../neqsim-process/src/main/java/neqsim/process/util/exergy/ExergyAnalysisReport.java) — a structured, JSON-exportable object designed for large plants with hundreds of units.

---

## Theory (one equation)

For any control volume operating with surroundings at dead-state temperature $T_0$ (K):

$$
\dot{E}_{\text{destroyed}} \;=\; T_0 \cdot \dot{S}_{\text{gen}} \;\geq\; 0
$$

where $\dot{S}_{\text{gen}}$ is the entropy production rate of the unit. This is the Gouy–Stodola theorem and is **universal** for adiabatic equipment (compressors, expanders, valves, mixers, separators).

Exergy destruction is always non-negative; NeqSim clamps small negative numerical noise to zero.

### Heaters and coolers

A heater or cooler has only the process stream. The loss also depends on the temperature $T_m$ of the medium that gives or takes the heat:

$$
\dot{E}_{\text{destroyed}} \;=\; T_0 \left( \Delta \dot{S} - \frac{\Delta \dot{H}}{T_m} \right)
$$

$\Delta \dot{H}$ and $\Delta \dot{S}$ are outlet minus inlet of the process stream.

| Case | Medium temperature used |
|------|-------------------------|
| Utility supply (and return) temperature is given | The supply temperature, or the logarithmic mean of the two |
| Cooler, nothing given | $T_0$: the heat goes to the surroundings, and all exergy it carries is lost |
| Cooler to below $T_0$, nothing given | The outlet temperature of the stream, which gives the lowest loss that is possible |
| Heater, nothing given | Electric heat |

```java
heater.setUtilitySupplyTemperature(150.0, "C");
heater.setUtilityReturnTemperature(110.0, "C");
double loss = heater.getExergyDestruction("kW", 288.15);
```

If the given medium can not heat or cool the stream, the result is NaN and a warning is logged. Losses inside a fired heater or in a refrigeration cycle are not included.

### What is not included

- **Units that lose heat to the surroundings, such as pipes.** Their entropy balance does not have the heat, and the loss is too low or zero. The report writes a note when the entropy falls for this reason.
- **Units without an entropy balance**, such as distillation columns, splitters and tanks. Their destruction is 0. Use the exergy change together with the work and heat of the unit.
- **Reactions.** Exergy here is physical exergy. The exergy change of a unit is NaN when a reaction changes more than 0.1 % of the feed mass to other components, and the total of the process is then NaN too.

---

## Quick start — single flowsheet

```java
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.exergy.ExergyAnalysisReport;

ProcessSystem process = new ProcessSystem();
// ... build flowsheet, process.run() ...

process.setSurroundingTemperature(288.15); // dead-state T0 (K)

double exergyChange_kW      = process.getExergyChange("kW");
double exergyDestruction_kW = process.getExergyDestruction("kW");

ExergyAnalysisReport report = process.getExergyAnalysis();
System.out.println(report.toString("kW"));
```

The ranked table lists every unit in the flowsheet, sorted by destruction. This example is 100 t/h rich gas that is throttled from 20 to 15 bara, separated, compressed to 60 bara and cooled to 30 °C. The liquid is heated with electricity, pumped and mixed with the gas:

```text
Exergy analysis (T0 = 288.15 K, unit = kW)
Unit                           Type                 Area                    dE (kW)      Destr (kW)
----------------------------------------------------------------------------------------------------
cooler                         Cooler                                     -1466.390        1466.390
compressor                     Compressor                                  5037.468        1092.177
valve                          ThrottlingValve                             -797.777         797.777
heater                         Heater                                        33.891         256.194
mixer                          Mixer                                        -35.925          35.925
feed                           Stream                                         0.000           0.000
separator                      Separator                                      0.000           0.000
pump                           Pump                                          18.986           0.000
----------------------------------------------------------------------------------------------------
TOTAL                                                                      2790.253        3648.463
```

`dE` is the exergy of the outlet streams minus the inlet streams. It is positive for a compressor, which adds exergy, and negative for a cooler.

Supported units: `J`, `kJ`, `MJ`, `W`, `kW`, `MW`. Other units give an error.

A number that can not be calculated is `NaN` (`null` in JSON), and the row has a note that says why (`entry.getNote()`). The total is then also `NaN`, so that it is not mistaken for a full sum.

---

## Plant-wide analysis — multi-area `ProcessModel`

Large plants are usually split into multiple `ProcessSystem` areas (separation, compression, utilities, export) and composed in a `ProcessModel`. The exergy report aggregates automatically, labelling each entry with its area name.

```java
import neqsim.process.processmodel.ProcessModel;

ProcessModel plant = new ProcessModel();
plant.add("Separation", separationArea);
plant.add("Compression", compressionArea);
plant.add("Export", exportArea);
plant.run();

ExergyAnalysisReport report = plant.getExergyAnalysis();

// Top-10 hotspots across the entire plant:
for (ExergyAnalysisReport.Entry e : report.getTopDestructionHotspots(10)) {
    System.out.printf("%-20s [%s]  %.2f kW%n",
        e.getName(), e.getArea(), e.getExergyDestructionJ() / 1000.0);
}

// Aggregate destruction by area:
Map<String, Double> byArea = report.getDestructionByArea("kW");

// Aggregate by equipment type:
Map<String, Double> byType = report.getDestructionByType("kW");

// Serialise for dashboards / reports:
String json = report.toJson();
```

`getTopDestructionHotspots(0)` or any `n ≤ 0` returns the full sorted list.

---

## API reference

### ProcessSystem

| Method | Purpose |
|--------|---------|
| `getExergyChange(String unit)` | Net exergy change using the system's surrounding temperature |
| `getExergyChange(String unit, double T0)` | Net exergy change at specified $T_0$ (K) |
| `getExergyDestruction(String unit)` | Total destruction across all units (= $T_0 \sum \dot{S}_{\text{gen}}$) |
| `getExergyDestruction(String unit, double T0)` | Same, at specified $T_0$ |
| `getExergyAnalysis()` | Build structured `ExergyAnalysisReport` |
| `getExergyAnalysis(double T0)` | Same, at specified $T_0$ |

### ProcessModel

| Method | Purpose |
|--------|---------|
| `getExergyChange(String unit)` | Plant-wide sum across all areas |
| `getExergyDestruction(String unit)` | Plant-wide destruction |
| `getExergyAnalysis()` | Combined report with `area` tag on every entry |

### ExergyAnalysisReport

| Method | Returns |
|--------|---------|
| `getEntries()` | All entries (unit, type, area, change, destruction, note) |
| `getTopDestructionHotspots(int n)` | Top-n entries sorted descending by destruction (`n ≤ 0` returns all) |
| `getTotalExergyDestruction(String unit)` | Sum of destruction, converted |
| `getTotalExergyChange(String unit)` | Sum of change, converted |
| `getDestructionByArea(String unit)` | Destruction grouped by area |
| `getDestructionByType(String unit)` | Destruction grouped by equipment type |
| `toString(String unit)` | Ranked human-readable table |
| `toJson()` | JSON string for dashboards / results.json |

### ProcessEquipmentInterface

Every equipment class now supports:

```java
double d_J  = unit.getExergyDestruction("J");
double d_kW = unit.getExergyDestruction("kW");
double d_T0 = unit.getExergyDestruction("kW", 293.15);
```

The default implementation uses $T_0 \cdot \dot{S}_{\text{gen}}$ from the equipment's entropy production, clamped at zero. Heaters and coolers include the heating or cooling medium, see [above](#heaters-and-coolers).

---

## Python example

```python
from neqsim import jneqsim

plant = jneqsim.process.processmodel.ProcessModel()
plant.add("Compression", compression)
plant.add("Export", export)
plant.run()

report = plant.getExergyAnalysis()
print(report.toString("kW"))

hotspots = list(report.getTopDestructionHotspots(5))
for e in hotspots:
    print(f"{e.getName():<20}  {e.getArea():<12}  {e.getExergyDestructionJ()/1000:.2f} kW")

# Export structured JSON (e.g. for results.json in the task-solving workflow)
with open("exergy.json", "w") as f:
    f.write(str(report.toJson()))
```

---

## Using exergy results in task reports

The JSON from `report.toJson()` is well-suited for embedding in task `results.json`:

```python
import json
results["exergy"] = {
    "T0_K": 288.15,
    "total_destruction_kW": plant.getExergyDestruction("kW"),
    "by_area_kW": dict(report.getDestructionByArea("kW")),
    "by_type_kW": dict(report.getDestructionByType("kW")),
    "hotspots": json.loads(str(report.toJson()))["entries"][:10],
}
```

Downstream the task report generator can render these as tables and tornado charts.

---

## Related documentation

- [Process Simulation Package](README.md)
- [ProcessModel for Multi-Area Plants](processmodel/)
- [Controllers and Logic](controllers.md)
- [Thermodynamic Operations](../thermodynamicoperations/index.md)
