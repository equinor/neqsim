---
title: "Early-phase process and equipment design"
description: "Size process equipment from a design-case heat and mass balance with NeqSim (no datasheets): SIZED equipment list, TR1965 / NORSOK P-002 scrubber heights, horizontal separator liquid level, design flow factor, NORSOK design pressure, and how a UniSim H&MB is passed to NeqSim."
---

# Early-phase process and equipment design

In concept, DG1-DG2 and FEED-screening work there are no datasheets. Equipment is sized from the heat and mass
balance (H&MB) of the design case. NeqSim does this with the mechanical design of each unit and the
[`EquipmentList`](equipment_list_cost_estimation.md) in `SIZED` mode, which lists sizes, design data, weights and cost.

This page describes the recommended set-up, the rules behind the sizes and the accuracy found when the method was
checked against built plants.

## Quick start

```java
ProcessSystem process = ...; // design-case flowsheet, solved
EquipmentList list = new EquipmentList(process)
    .setVesselSizeBasis(EquipmentList.VesselSizeBasis.SIZED)          // no datasheet geometry
    .setDesignPressureRule(EquipmentList.DesignPressureRule.NORSOK_P002) // NCS projects
    .setDesignFlowFactor(1.10);                                       // design margin on the H&MB flows
list.export(Paths.get("equipment_list.xlsx"));
```

Python (`jneqsim`) uses the same calls. The example is compiled and run in
`DocExamplesCompilationTest.testEarlyPhaseEquipmentDesignDocumentationExample`.

## Three workflows

| Workflow | Use when | What you get |
| --- | --- | --- |
| UniSim only | The project H&MB lives in UniSim and sizing is done in spreadsheets or by vendors | H&MB, duties and power. The design-phase UniSim files that were checked carry **no** vessel or exchanger sizing utilities; exchanger areas are the default "as entered" values |
| NeqSim only | Concept screening, a public or synthetic basis, many alternatives | H&MB, sizes, design data, weights, cost and MEL from one model |
| UniSim H&MB to NeqSim | The project H&MB is in UniSim, and NeqSim supplies the mechanical design, MEL and cost | Every equipment item is rebuilt in NeqSim from its UniSim feed stream (composition, T, P, flow) and outlet conditions, and then sized |

For the third workflow, read the case with `devtools/unisim_reader.py`. This gives the streams, and power and duty
taken from the RealVariables or the energy stream, or else from the stream enthalpy balance. Then build one independent NeqSim unit per
equipment item ("H&MB bridge"), run `EquipmentList` in `SIZED` mode, and compare NeqSim power and duty with UniSim as
a consistency check. A full flowsheet conversion (`UniSimToNeqSim`) is not needed for sizing. Old design files often do
not solve again when they are reopened in a newer UniSim, so read the solved streams as they were stored and record the
stream completeness.

## Sizing rules used in SIZED mode

| Item | Rule | Reference |
| --- | --- | --- |
| Vessel diameter | Souders-Brown K (database midpoint 0.137 m/s); gas area fraction Fg for horizontal vessels | API 12J, NORSOK P-002 9.3.3, TR1965 SR-49309 |
| Horizontal separator length | Liquid volume = liquid flow x retention (oil 2-3 min, water 3-5 min, midpoints) x foam allowance x design flow factor. The normal liquid level is raised to at most half the cross-section before the diameter grows (a user-set Fg is kept). L/D from 2 to 5 | API 12J; Arnold and Stewart |
| Vertical scrubber height | Built up from: 150 mm to the bottom tangent; four level intervals, each the larger of 150 mm and 30 s of liquid rise; the larger of 500 mm and the nozzle diameter from LAHH to the inlet nozzle; the inlet nozzle (momentum 8000 Pa); then the inlet-to-demister distances. Mesh only (K up to 0.11 m/s): the larger of 900 mm and 0.45D. Mesh plus axial-flow cyclones: the larger of 750 mm and 0.3D, twice, plus a 0.6 m deck. Then 0.3 m to the top tangent. Liquid residence 60 s when the liquid is below 1 % of the gas flow | TR1965 SR-49319 and SR-49360; NORSOK P-002 9.3.5.1 |
| Design flow factor | Vessel gas and liquid flows, driver rating basis and exchanger duty/area x factor | NORSOK P-002 9.3.5.1 (at least 10 % on scrubbers); TR1965 Table 2-1 (10-25 % gas, 20 % liquid) |
| Design pressure | `NORSOK_P002` Table 1, or a generic rule (+10 %, at least +2 bar) | NORSOK P-002 5.2.1 |
| Drivers | Compressors 110 %, pumps 110-125 % of shaft power x design flow factor, rounded up to an IEC motor size | API 617, API 610 |

## Accuracy found against built plants

The method was checked on the design-phase UniSim cases of two built installations, a design case of a project that
is not built, and a public synthetic concept platform (2026-12, task "early-phase process and equipment design"). The
ratio is NeqSim divided by the datasheet value, as median (P10-P90 of single items).

| Quantity | Before the fixes on this page | After |
| --- | --- | --- |
| Vertical scrubber T/T (12 scrubbers in scrubber service) | 0.72 (range 0.14-1.01); 2D length, far too short for small scrubbers | 0.93 (range 0.77-1.01) |
| Vessel T/T, all vessels | 0.80 (0.17-2.03) | 1.01 (0.61-1.47) |
| Vessel ID, all vessels | 0.78 (0.44-1.51) | 0.81 (0.41-1.18) |
| Compressor/pump power vs UniSim, same H&MB | 1.08 (0.89-1.20) | same |
| Exchanger duty vs UniSim, same H&MB | 1.00 (0.53-1.07) | same |

Vessels sized from one design case come out smaller than built vessels. Datasheet diameters carry the full design
envelope, TR1965 gas margins and low-surface-tension derating at high pressure. Apply the design flow factor and size
on the governing case of each item (the "design case for each main equipment" table of the simulation report).
Exchanger areas are low (median 0.43) because the utility side is not simulated: give `UtilityStreamSpecification`
(supply and return temperatures, U) on the heaters and coolers. Without it, `getThermalWarnings()` contains
`UTILITY_NOT_SPECIFIED` and the area is a placeholder. Design pressures from the case operating pressure are
below the datasheet values (median 0.71), because datasheets use the system design pressure (settle-out, upstream
source, PSV philosophy), which must come from the pressure-protection philosophy.

## Pitfalls

- Orientation is a concept input. The NeqSim default for the bridge is vertical for scrubbers and horizontal for
  separators. Inlet separators of gas fields are often vertical.
- Dense-phase scrubber feeds (for example the third stage of a high-pressure injection compressor) are sized as
  liquid hold-up. Check them by hand.
- Vessel cost is on a US Gulf Coast basis (location factor 1). Calibrate with `setCostBasis(...)` /
  `setCalibrationFactor(...)` before comparing with Norwegian purchase orders.
- The weight allowance for internals, nozzles and supports is 10 % of the shell and heads. Small low-pressure
  vessels weigh 1.5 to 3.5 times their shell and heads, so add an allowance for them.

## Related

- [Equipment list for cost estimation](equipment_list_cost_estimation.md)
- [Mechanical design](mechanical_design.md)
- `.github/skills/neqsim-equipment-cost-estimation/SKILL.md` (Pattern 9d) and `.github/skills/neqsim-unisim-reader`
