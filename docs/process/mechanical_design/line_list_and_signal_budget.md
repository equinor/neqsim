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

`LineList.generate()` reads the inlet and outlet streams exposed by units in a solved
`ProcessSystem`. It follows nested stream wrappers and treats a single-inlet `Recycle` as a
connection. A recycle with several inlets appears as a mixing point with separate lines.
A `ProcessModel` is processed one area at a time. A shared line crossing an area boundary
can appear in both lists with a battery limit at each boundary. Check those rows before
aggregating quantities.

The line list and the pipe sizing validator classify the phases carrying material. Oil, aqueous
and generic liquid phases use the liquid velocity limits. Gas together with any of those phases
gives multiphase service. A phase with zero moles does not determine the service. If a flowing
phase is outside these categories (for example, a solid), the line remains in the list with
unknown service, a warning and no recommended size. The homogeneous screen does not cover solids transport.

The default tag uses a sequence per exported area code. Area names that map to the same
code after sanitising and truncation share that sequence. For example, the first gas
lines in `Compression 1` and `Compression 2` become `COMPRESSIO-G-001` and
`COMPRESSIO-G-002`. A distinct code still starts at 001. Retain both `<area>` and
`<seq>` in custom patterns when tags must be unique across the model.

The calculation initialises properties on cloned fluids. It skips flows from zero through
$10^{-10}$ kg/h and records each omission in `getWarnings()`. Missing fluids, failed property
calculations and unsized lines remain in the list with `isAcceptable() == false` and a warning.
Unavailable numbers are `NaN` in Java, `null` in JSON and empty fields in CSV. The JSON basis
describes the last generated list. Call `generate()` after changing settings or solving a new case.

| Field | Getter | Basis |
|---|---|---|
| Line number | `getLineNumber()` | pattern `<area>-<service>-<seq>`, tokens `<area>`, `<service>` (G, L, MP), `<seq>`, `<nps>`, `<schedule>` |
| From / to equipment | `getFromEquipment()`, `getToEquipment()` | `Battery limit` at feeds and products |
| Service | `getService()` | `gas`, `liquid`, `multiphase` or `unknown` |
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

All numeric settings must be finite. Upper velocity limits, the pressure gradient limit,
the erosional constant and its fraction must be positive. Roughness, design margins and
the minimum liquid velocity may be zero. The minimum liquid velocity cannot exceed the
maximum. Invalid settings raise `IllegalArgumentException`.

Compressor and pump discharge lines use the operating pressure of the solved case. Check
settle-out and shut-in pressures separately.

## SAS signal budget

`InstrumentScheduleGenerator.getSignalBudget()` counts the generated instruments per I/O type (AI,
AO, DI, DO). All four keys are present and the counts sum to `getInstrumentCount()`.
The current schedule generates pressure, temperature, level and flow transmitters, all
classified as AI. AO, DI and DO are therefore zero. Account separately for actuators,
status contacts and any other I/O outside this transmitter schedule.

`getSignalBudget(spareFraction)` adds $\lceil n \cdot f \rceil$ spare signals per type. `toJson()`
contains the installed budget as `signalBudget` next to the existing fields. The spare allowance
uses the decimal representation of the supplied fraction. Every positive allowance adds at
least one spare to each populated type. Unused types stay at zero. Negative or nonfinite
fractions and totals exceeding `Integer.MAX_VALUE` raise `IllegalArgumentException`.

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

For pure CO₂ at 280 K, 50 bara and 10 t/h, the Span–Wagner model reports a liquid density of
893.9 kg/m³. With Schedule 40 and the default limits, the pressure gradient sets the size at
NPS 2 (1.44 m/s). Lowering the liquid velocity ceiling to 1 m/s gives NPS 3 (0.65 m/s).
See `LineListTest#sizesSpanWagnerLiquidCarbonDioxide`.

## Related

- [Mechanical design overview](../mechanical_design.md)
- [Screening calculators](../screening_calculators.md)
