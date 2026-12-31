---
title: "CO2 Injection Well Analysis Module"
description: "Classes for CO2 injection well safety analysis: wellbore flow simulation with formation temperature gradients, impurity monitoring, shutdown transient simulation, CO2-specific flow corrections, and integrated safety assessment."
keywords: "CO2, CCS, carbon capture, injection well, wellbore, impurity, hydrogen, transient, shutdown, safety, dense phase, supercritical"
---

# CO2 Injection Well Analysis Module

Five new classes provide an integrated analysis workflow for CO2 injection wells
where impurity enrichment (hydrogen, nitrogen, methane) in the gas phase during
two-phase conditions is a safety concern.

## Class Overview

| Class | Package | Purpose |
|-------|---------|---------|
| `CO2InjectionWellAnalyzer` | `process.equipment.pipeline` | High-level orchestrator — runs all analyses and returns safety verdict |
| `ImpurityMonitor` | `process.measurementdevice` | Phase-partitioned composition tracking with alarm thresholds |
| `TransientWellbore` | `process.equipment.pipeline` | Shutdown simulation: exponential temperature change to the geothermal profile, with a static column at the local density |
| `CO2FlowCorrections` | `process.equipment.pipeline` | Static utility — CO2-specific holdup and friction correction factors |
| `PipeBeggsAndBrills` | `process.equipment.pipeline` | Enhanced with formation temperature gradient support (NIP-1) |

## Architecture

```
CO2InjectionWellAnalyzer (orchestrator)
├── PipeBeggsAndBrills (steady-state wellbore flow)
│   ├── Formation Temperature Gradient (NIP-1)
│   └── CO2FlowCorrections (NIP-4)
├── ImpurityMonitor (NIP-2)
│   └── Phase-partitioned K-value tracking
├── TransientWellbore (NIP-3)
│   └── Shutdown cooling + phase evolution
└── ThrottlingValve (choke JT analysis)
```

---

## CO2InjectionWellAnalyzer

**Package:** `neqsim.process.equipment.pipeline`

Combines steady-state wellbore simulation, phase boundary scanning,
impurity enrichment mapping, shutdown assessment, and choke JT analysis
into a single analysis tool.

### API

```java
CO2InjectionWellAnalyzer analyzer = new CO2InjectionWellAnalyzer("InjectionWell-1");

// Configure
analyzer.setFluid(co2Fluid);
analyzer.setWellGeometry(1300.0, 0.1571, 4.5e-5);        // depth, ID, roughness [m]
analyzer.setOperatingConditions(90.0, 25.0, 150000.0);    // WHP [bara], WHT [C], flow [kg/hr]
analyzer.setFormationTemperature(4.0, 43.0);               // top C, bottom C
analyzer.setOverallHeatTransferCoefficient(20.0);          // tubing to rock [W/m2K], default 20
analyzer.addTrackedComponent("hydrogen", 0.04);            // name, alarm mol frac

// Run
analyzer.runFullAnalysis();

// Results
boolean safe = analyzer.isSafeToOperate();
Map<String, Object> results = analyzer.getResults();
Map<String, Object> designCase = (Map<String, Object>) results.get("design_case");
Map<String, Object> alarms = (Map<String, Object>) designCase.get("alarm_results");
```

`isSafeToOperate()` is a **screening result for the design case**. It requires one phase in the whole well, wellhead
included, no exceeded registered gas-phase impurity alarm, and an evaluable reading for every registered component. It
returns `false` before analysis, after a configuration change until analysis is rerun, or when a registered component is
missing or its reading is unavailable. A positive result does not establish well integrity, including casing and cement
condition, or shutdown safety. The separate `safe_operating_envelope` and `shutdown_assessment` do not determine this
verdict. Thresholds are mole fractions, with `0` disabling an alarm as in `ImpurityMonitor`; an absent gas phase has no
applicable gas alarm.

### Heat from the rock

Cold CO2 passes the well in a few minutes and arrives cold and dense. The bottom-hole pressure is then higher than for
CO2 at rock temperature, 18 to 30 bar in three examples with a 2000 m well. `setOverallHeatTransferCoefficient` gives the heat transfer for
tubing, annulus, cement and rock together. The default is 20 W/m2K, and 15 to 30 is a typical range. The value is
constant; the slow cooling of the rock during injection is not calculated.

`design_case` also has the two limits: no heat transfer, and the tubing wall at rock temperature. Use the **highest**
pressure against the fracture pressure, and the **lowest** against the reservoir pressure. The low temperature at the
bottom also matters for thermal fracturing and hydrate in the reservoir.

SRK, PR and CPA give a density of dense CO2 that is several percent too low, and then a bottom-hole pressure that is too
low. That makes the margin to the fracture pressure look larger than it is. The analyzer compares the density along the
well with GERG-2008. When it differs by 2 % or more, `design_case` also gives `density_note`,
`max_density_deviation_percent` and `BHP_with_GERG2008_bara`. The last one is the same well calculated with GERG-2008:

| Well with pure CO2, 150 t/h | SRK | PR | CPA | GERG-2008 |
|-----------------------------|-----|----|-----|-----------|
| 1300 m, 90 bara and 25 °C at the top, rock 4 to 43 °C | 181.6 bara | 183.4 | 175.9 | 192.2 |
| 2000 m, 80 bara and 10 °C at the top, rock 10 to 70 °C | 245.7 bara | 247.6 | 234.0 | 255.9 |

Use `SystemGERG2008Eos` as injection fluid to have all results with that density, also the two limits for heat transfer
and the shut-in pressures. The comparison is left out when the fluid has more than 1 mol% of components that GERG-2008
does not have, such as SO2.

### Gas in the well

Pure CO2 boils at one pressure, so a flash never shows two phases. The analyzer therefore also finds gas in a single
phase: the pressure is below the critical pressure, and the molar volume is above the critical one.

- `min_safe_WHP_cold_bara` is the pressure where the first gas comes at the rock temperature at the top, without margin.
  It is `null` when no such pressure is found, and `min_safe_WHP_reason` then says why.
- In `shutdown_assessment`, `safe` is true when the well has no gas, or when the gas is within the limit of each
  registered component. With gas and no registered limit, `safe` is false. `reason` explains the answer.

### Results Map Keys

| Key | Type | Description |
|-----|------|-------------|
| `design_case` | Map | Bottom-hole pressure and temperature with limits, gas in the well, and registered alarms |
| `phase_boundary_scan` | Map | Two-phase counts and pressure/temperature bounds in the scan |
| `enrichment_map` | Map | Impurity scan by temperature |
| `shutdown_assessment` | Map | Approximate shutdown results at sampled pressures |
| `safe_operating_envelope` | Map | Separate cold-pressure phase and impurity screen |

The `design_case` contains:

| Key | Description |
|-----|-------------|
| `BHP_bara`, `BHT_C` | Pressure and temperature at the bottom with the given heat transfer |
| `overall_heat_transfer_coefficient_W_m2K` | Heat transfer coefficient that was used |
| `BHP_no_heat_transfer_bara`, `BHT_no_heat_transfer_C` | The same without heat from the rock |
| `BHP_wall_at_formation_temperature_bara`, `BHT_wall_at_formation_temperature_C` | The same with the tubing wall at rock temperature |
| `n_phases`, `flow_regime` | At the bottom of the well |
| `density_note`, `max_density_deviation_percent`, `BHP_with_GERG2008_bara` | Only when the density differs from GERG-2008 by 2 % or more. The pressure is null when that calculation fails |
| `single_phase_along_well`, `gas_at_wellhead` | For the whole well |
| `max_gas_mole_fraction`, `max_gas_depth_m` | Most gas in the well, and the largest depth with gas |
| `any_alarm_exceeded`, `alarms_evaluable`, `alarm_results` | Registered limits |

For each registered component, `alarm_results` contains `threshold_mol_frac`, `gas_mol_frac` (the highest in the well,
null without gas), `alarm_exceeded`, and `status` (`within_limit`, `exceeded`, `no_gas_phase`, `disabled`,
`component_missing`, or `unavailable`). A missing component or unavailable reading makes `alarms_evaluable` false and the
screening verdict false. Call `analyzer.isSafeToOperate()` for the verdict; the map does not have a top-level
`safe_to_operate` key.

---

## ImpurityMonitor

**Package:** `neqsim.process.measurementdevice`

A measurement device that reads from a connected stream and tracks the
phase-partitioned composition of selected impurity components. Reports
enrichment factors (K-values) and triggers alarms when gas-phase
concentrations exceed configurable thresholds.

### API

```java
ImpurityMonitor monitor = new ImpurityMonitor("WH-H2-Monitor", stream);
monitor.addTrackedComponent("hydrogen", 0.04);   // alarm at 4 mol%
monitor.addTrackedComponent("nitrogen", 0.10);   // alarm at 10 mol%
monitor.setPrimaryComponent("hydrogen");          // for getMeasuredValue()

// After process.run():
double h2InGas   = monitor.getGasPhaseMoleFraction("hydrogen");    // y_H2
double h2InLiq   = monitor.getLiquidPhaseMoleFraction("hydrogen");  // x_H2
double h2Bulk    = monitor.getBulkMoleFraction("hydrogen");         // z_H2
double enrichment = monitor.getEnrichmentFactor("hydrogen");       // y/z
boolean alarm     = monitor.isAlarmExceeded("hydrogen");           // y > 0.04?
int nPhases       = monitor.getNumberOfPhases();
double gasFrac    = monitor.getGasPhaseFraction();                 // gas beta

Map<String, Map<String, Double>> report = monitor.getFullReport();
```

### Supported Units for `getMeasuredValue(String unit)`

| Unit | Description |
|------|-------------|
| `"mol%"` | Mole percent (default) |
| `"ppm"` | Parts per million |
| `"mole fraction"` | Raw mole fraction |

---

## TransientWellbore

**Package:** `neqsim.process.equipment.pipeline`

Simulates a wellbore after injection stops. The temperature at each depth approaches the
formation temperature exponentially. At each time step the pressure is integrated from the
wellhead and down, with the density at the local pressure and temperature. When the wellhead is
depressurized and the CO2 becomes gas, the weight of the liquid column therefore disappears.
The flashes also show two-phase conditions and impurity enrichment.

The integration step is shortened where the density changes quickly, so the pressure hardly
depends on the number of segments.

**What the model does not include:**

- **No mass balance.** The wellhead pressure is prescribed. The flow that is needed to reach it, and
  the pressure in the reservoir, are not part of the model.
- **No cooling from expansion and boiling.** Do not use it for the lowest metal temperature during
  depressurization.
- **No separation of gas and liquid** after shut-in. Every depth has the overall composition.
- No friction, also not in the starting state.

### API

```java
TransientWellbore well = new TransientWellbore("InjWell", feedStream);
well.setWellDepth(1300.0);                              // vertical depth, meters
well.setFormationTemperature(277.15, 316.15);           // top K, bottom K
// Temperatures when injection stops, for example from PipeBeggsAndBrills: depths m, temperatures K
well.setInitialTemperatureProfile(new double[] {0.0, 1300.0}, new double[] {278.35, 288.15});
well.setShutdownCoolingRate(5.0);                       // time constant [hours]
well.setNumberOfSegments(20);
well.setDepressurizationRate(5.0);                      // bar/hr down to 1 bara (0 = constant P)

// Run
well.runShutdownSimulation(24.0, 1.0);  // 24 hours, 1-hour steps

// Results
List<TransientSnapshot> snapshots = well.getSnapshots();
TransientSnapshot last = snapshots.get(snapshots.size() - 1);
double bottomHolePressure = last.pressures[last.pressures.length - 1];
double maxH2 = well.getMaxGasPhaseConcentration("hydrogen");
boolean incomplete = well.hasFailedFlashes();           // true: some depths have no result
```

Without `setInitialTemperatureProfile`, the well starts at the inlet temperature at the top and
rises by half of the formation temperature rise. That is a rough guess, and often too warm at a high
injection rate. `setTubingDiameter` and `setRadialHeatTransferCoefficient` do not change the result.

### TransientSnapshot Fields

| Field | Type | Description |
|-------|------|-------------|
| `timeHours` | double | Simulation time |
| `depths[]` | double[] | Depth at each segment [m] |
| `temperatures[]` | double[] | Temperature at each segment [K] |
| `pressures[]` | double[] | Pressure at each segment [bara], NaN below a failed flash |
| `densities[]` | double[] | Density of all phases together [kg/m³], NaN where the flash failed |
| `flashFailed[]` | boolean[] | True where there is no result, because a flash failed there or further up |
| `numberOfPhases[]` | int[] | Phase count at each segment, 0 where the flash failed. Pure CO2 never shows two phases; use the density |
| `gasFraction[]` | double[] | Gas mole fraction at each segment, NaN where the flash failed |
| `gasCompositions` | Map | Component gas-phase compositions at each segment |

---

## CO2FlowCorrections

**Package:** `neqsim.process.equipment.pipeline`

Static utility class providing CO2-specific correction factors for the
Beggs and Brill (1973) multiphase flow correlation. The standard correlation
was developed for oil-gas-water systems and may not accurately represent
CO2-dominated streams where the liquid phase is dense-phase CO2.

### API

```java
// Check applicability
boolean isCO2 = CO2FlowCorrections.isCO2DominatedFluid(system);   // >50 mol% CO2
double xCO2   = CO2FlowCorrections.getCO2MoleFraction(system);

// Correction factors
double holdupFactor  = CO2FlowCorrections.getLiquidHoldupCorrectionFactor(system);   // 0.70-0.85
double frictionFactor = CO2FlowCorrections.getFrictionCorrectionFactor(system);      // 0.85-0.95

// Phase state
boolean aboveCritical = CO2FlowCorrections.isDensePhase(system);   // T>Tc AND P>Pc, the density is not checked
double Tr     = CO2FlowCorrections.getReducedTemperature(system);  // T/Tc
double Pr     = CO2FlowCorrections.getReducedPressure(system);     // P/Pc

// Surface tension
double sigma  = CO2FlowCorrections.estimateCO2SurfaceTension(system);  // N/m
```

### Correction Factor Behaviour

| Condition | Holdup Factor | Friction Factor |
|-----------|:------------:|:---------------:|
| Near-critical ($T_r > 0.95$) | 0.70 | 0.85 |
| Intermediate ($0.85 < T_r < 0.95$) | 0.70 - 0.85 (linear) | 0.95 |
| Subcritical ($T_r < 0.85$) | 0.85 | 0.95 |

**Constants:** $T_c = 304.13$ K, $P_c = 73.77$ bara, CO2 threshold = 50 mol%.

**Reference:** Peletiri, S.P., Rahmanian, N. and Mujtaba, I.M. (2018). CO2 Pipeline Design: A Review. *Energies*, 11(9), 2184.

---

## PipeBeggsAndBrills — Formation Temperature Gradient (NIP-1)

**Package:** `neqsim.process.equipment.pipeline`

The existing `PipeBeggsAndBrills` class was enhanced with a formation
temperature gradient model. Previously, only a constant surface temperature
could be specified. Now the heat transfer calculation uses a depth-dependent
formation temperature profile for realistic geothermal gradient modelling.

### New Methods

```java
PipeBeggsAndBrills pipe = new PipeBeggsAndBrills(inletStream);

// Set formation temperature gradient
// For a well with 4 C at wellhead and 30 C/km geothermal gradient:
pipe.setFormationTemperatureGradient(4.0, -0.03, "C");
//                                  ^inlet ^gradient ^unit
// Sign convention: negative gradient = temperature INCREASES with depth
//                  (negative elevation change in injection wells)

double grad = pipe.getFormationTemperatureGradient();   // returns K/m
```

### Impact on Results (Example)

| Parameter | Without Gradient | With Gradient | Difference |
|-----------|:----------------:|:-------------:|:----------:|
| BHT | 4.1 °C | 42.8 °C | +38.7 °C |
| BHP | 200.5 bara | 183.7 bara | -16.8 bar |

The formation temperature gradient significantly affects the fluid density
along the wellbore, which changes the hydrostatic pressure contribution.
Warmer fluid is less dense, resulting in lower bottom-hole pressure.

---

## Integration Workflow

These classes are designed to work together for CO2 injection well safety
analysis. The typical workflow is:

1. **Create fluid** — Define CO2-rich injection composition
2. **Steady-state** — Run `PipeBeggsAndBrills` with formation gradient
3. **Phase scan** — Map the two-phase region with TP flash
4. **Enrichment** — Use `ImpurityMonitor` to track H2/N2 in gas phase
5. **Shutdown** — Run `TransientWellbore` for thermal transient
6. **Safety** — Use `CO2InjectionWellAnalyzer` for integrated assessment

### Python / Jupyter Example

```python
from neqsim import jneqsim
import jpype

# Load classes
SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
Stream = jneqsim.process.equipment.stream.Stream
CO2InjectionWellAnalyzer = jpype.JClass(
    "neqsim.process.equipment.pipeline.CO2InjectionWellAnalyzer")

# Create fluid
fluid = SystemSrkEos(273.15 + 25.0, 90.0)
fluid.addComponent("CO2", 0.96225)
fluid.addComponent("nitrogen", 0.01975)
fluid.addComponent("methane", 0.008)
fluid.addComponent("hydrogen", 0.0075)
fluid.addComponent("argon", 0.00175)
fluid.addComponent("CO", 0.00075)
fluid.setMixingRule("classic")

# Run integrated analysis
analyzer = CO2InjectionWellAnalyzer("InjectionWell-1")
analyzer.setFluid(fluid)
analyzer.setWellGeometry(1300.0, 0.1571, 4.5e-5)
analyzer.setOperatingConditions(90.0, 25.0, 150000.0)
analyzer.setFormationTemperature(4.0, 43.0)
analyzer.addTrackedComponent("hydrogen", 0.04)
analyzer.runFullAnalysis()

print("Safe:", analyzer.isSafeToOperate())
envelope = analyzer.getResults().get("safe_operating_envelope")
print("Min safe WHP:", envelope.get("min_safe_WHP_cold_bara"), "bara")
```

---

## Related Documentation

- [Beggs & Brill Pipe Flow](PipeBeggsAndBrills.md) — Base multiphase flow correlation
- [Pipeline Equipment](equipment/pipelines.md) — Pipeline and riser models
- [Well Mechanical Design](well_mechanical_design.md) — Casing/tubing design per NORSOK D-010
- [Process Design Guide](process_design_guide.md) — Complete process design workflow
