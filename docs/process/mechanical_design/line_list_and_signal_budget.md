---
title: "Line list with line sizing and SAS signal budget"
description: "Generate a class C line list with NORSOK P-002 screening line sizing (LineList) and a SAS I/O signal budget with spare capacity (InstrumentScheduleGenerator.getSignalBudget) from a solved NeqSim process."
---

# Line list with line sizing and SAS signal budget

Two facilities-study deliverables can be produced directly from a solved `ProcessSystem`:

- a **line list** with screening line sizing, `neqsim.process.mechanicaldesign.pipeline.LineList`;
- a **SAS signal budget** (I/O count per signal type, with optional spare),
  `InstrumentScheduleGenerator.getSignalBudget()`.

Both are screening-level (class C) results. They do not replace detailed hydraulic, relief or
control-system design.

## Line list

`LineList.generate()` walks every stream that connects unit operations (in a `ProcessSystem`, or in
every area of a `ProcessModel`) and creates one `LineListItem` per line. Stream wrappers
(`new Stream(name, otherStream)`) and `Recycle` units are merged into the line they carry, and
zero-flow streams are skipped with a warning. Stream fluids are cloned before properties are
initialised, so the process is not modified.

Each line holds:

| Field | Getter | Basis |
|---|---|---|
| Line number | `getLineNumber()` | pattern `<area>-<service>-<seq>`, tokens `<area>`, `<service>` (G, L, MP), `<seq>`, `<nps>`, `<schedule>` |
| From / to equipment | `getFromEquipment()`, `getToEquipment()` | `Battery limit` at feeds and products |
| Service | `getService()` | `gas`, `liquid` or `multiphase` from the phases present |
| Operating conditions | `getOperatingPressureBara()`, `getOperatingTemperatureC()` | stream state |
| Flow and density | `getMassFlowKgPerHr()`, `getActualVolumeFlowM3PerHr()`, `getMixtureDensityKgPerM3()` | sum of phase volumes, homogeneous density |
| Size | `getNominalPipeSizeInch()`, `getSchedule()`, `getInsideDiameterMm()` | `NorsokP002LineSizingValidator.recommendNominalPipeSize`, stepped up while the pressure gradient exceeds the limit |
| Hydraulics | `getVelocityMPerS()`, `getPressureGradientPaPerM()`, `getPressureGradientBarPerKm()`, `getErosionalVelocityRatio()` | homogeneous flow, Haaland friction factor, $v_e = C/\sqrt{\rho}$ |
| Design conditions | `getDesignPressureBarg()`, `getDesignPressureBara()`, `getDesignTemperatureC()` | NORSOK P-002 clause 5.2.1 (default) or margin rule; operating temperature + 30 C, rounded up to 5 C |
| Verdict | `isAcceptable()`, `getWarnings()` | velocity, erosional and pressure-gradient limits |

Default screening limits: gas velocity 35 m/s, liquid velocity 0.7 to 5 m/s (the minimum gives a
warning only), pressure gradient 500 Pa/m, erosional constant $C = 122$ (SI) with 80 % allowed,
schedule 40, roughness 0.0457 mm. Change them with `setVelocityLimits`, `setMaximumPressureGradient`,
`setErosionalVelocity`, `setSchedule` and `setPipeRoughness`. `setDesignPressureMargin(fraction,
minimumMarginBar)` replaces the NORSOK design-pressure rule with
$P_d = \max(P_{op}(1+f),\, P_{op} + \Delta P_{min})$; `useNorsokDesignPressure()` restores it.

Compressor discharge and pump discharge lines use the operating pressure only; settle-out and
shut-in pressures must be checked separately.

## SAS signal budget

`InstrumentScheduleGenerator.getSignalBudget()` counts the generated instruments per I/O type (AI,
AO, DI, DO; all four always present). The counts sum to `getInstrumentCount()`.
`getSignalBudget(spareFraction)` adds $\lceil n \cdot f \rceil$ spare signals per type. `toJson()`
contains the budget as `signalBudget` next to the existing fields.

## Example

```java
ProcessSystem process = ...; // solved process

LineList lineList = new LineList(process);
lineList.setSchedule("40").setLineNumberPrefix("20");
lineList.generate();
for (LineListItem item : lineList.getItems()) {
  String row = item.getLineNumber() + " " + item.getService() + " NPS " + item.getNominalPipeSizeInch() + " "
      + item.getVelocityMPerS() + " m/s";
}
String csv = lineList.toCsv();
String json = lineList.toJson();

InstrumentScheduleGenerator instruments = new InstrumentScheduleGenerator(process);
instruments.generate();
Map<String, Integer> installed = instruments.getSignalBudget();
Map<String, Integer> withSpare = instruments.getSignalBudget(0.20);
```

The snippet is covered by `LineListTest#documentationExample`.

For a separator (30 bara, 50 t/h gas-condensate) with export compressor (90 bara), aftercooler and
liquid let-down valve, the separator gas line is sized NPS 6 (13.7 m/s), the liquid line NPS 3
(2.4 m/s, upsized from NPS 2.5 for pressure gradient) and the compressor discharge NPS 5 with
design pressure 97 barg (NORSOK P-002).

## Related

- [Mechanical design overview](../mechanical_design.md)
- [Screening calculators](../screening_calculators.md)
