---
title: "LNG Cryogenic Multi-Stream Heat Exchanger (LNGHeatExchanger)"
description: "Comprehensive guide to the LNGHeatExchanger class for modeling brazed aluminium heat exchangers (BAHX) in LNG service. Covers rigorous H-T curves, pressure drop, exergy analysis, core sizing, freeze-out detection, thermal stress, mercury risk, mechanical design, cost estimation, and vendor matching."
---


## Overview

The `LNGHeatExchanger` class provides a production-grade model for **brazed aluminium heat exchangers (BAHX)** used in LNG liquefaction and natural gas processing. It extends NeqSim's `MultiStreamHeatExchanger2` with ten advanced capabilities (P1–P10) covering thermodynamic analysis, mechanical integrity, and project economics.

**Package:** `neqsim.process.equipment.heatexchanger`

**Extends:** `MultiStreamHeatExchanger2`

### When to Use

- LNG main cryogenic heat exchanger (MCHE) design and rating
- Mixed refrigerant (MR) process simulation (C3MR, DMR, SMR)
- Cryogenic gas processing (NGL recovery, nitrogen rejection)
- Any multi-stream plate-fin heat exchanger application

### Key Capabilities

| Feature | ID | Description |
|---------|-----|-------------|
| Rigorous H-T curves | P1 | TP-flash along every stream and at its phase boundaries; hot and cold side are compared at equal heat |
| Per-stream pressure drop | P2 | Linear ΔP interpolation shifts saturation temperatures |
| Exergy analysis | P3 | Zone-by-zone entropy generation and second-law efficiency |
| Adaptive zone refinement | P4 | Adds zones and flashes where the enthalpy of a stream changes fast |
| Manglik-Bergles correlations | P5 | Offset-strip fin j-factor and f-factor |
| Two-phase pressure drop | P6 | Lockhart-Martinelli separated flow model |
| Dynamic cool-down transient | P7 | Lumped thermal mass, limited by the flow of the cooling gas |
| Core sizing | P8 | BAHX L × W × H from duty and fin geometry |
| Freeze-out detection | P9 | Solid CO₂ at the composition, temperature and pressure of each stream |
| Flow maldistribution | P10 | MITA correction factor for non-uniform distribution |
| Thermal stress assessment | — | Gradient-based fatigue warning per API 662 Part II |
| Mercury risk assessment | — | LME risk check for aluminium BAHX |
| Mechanical design | — | ASME VIII Div.1 wall thickness, fatigue life (BAHXMechanicalDesign) |
| Cost estimation | — | Weight-based CAPEX with installation factor (BAHXCostEstimator) |
| Design feasibility report | — | Verdict + supplier matching + issues + JSON report |

---

## Architecture

```
LNGHeatExchanger (process equipment)
├── extends MultiStreamHeatExchanger2
│   └── NR solver for outlet temperatures
├── computeRigorousZoneData()
│   ├── P1: TP-flash along each stream, composite curves at equal heat
│   ├── P2: Per-stream pressure interpolation
│   ├── P3: Exergy destruction per zone
│   ├── P4: Adaptive zone refinement
│   ├── P5: Manglik-Bergles j/f correlations
│   ├── P6: Lockhart-Martinelli two-phase ΔP
│   ├── P9: Freeze-out detection
│   └── P10: Maldistribution correction
├── sizeCore()                    → P8: Core L × W × H
├── runCooldownTransient()        → P7: Dynamic transient
├── assessMercuryRisk()           → Mercury LME check
└── generateFeasibilityReport()   → Combined report
    ├── BAHXMechanicalDesign      → ASME VIII wall thickness + fatigue
    ├── BAHXCostEstimator         → CAPEX / OPEX / lifecycle
    └── HeatExchangerDesignFeasibilityReport
        ├── Supplier matching     → HeatExchangerSuppliers.csv
        ├── Feasibility checks    → BLOCKER / WARNING / INFO
        └── Verdict               → FEASIBLE / WITH_WARNINGS / NOT_FEASIBLE
```

---

## Quick Start

### Java

The complete Java 17 example below is exercised by `LNGHeatExchangerQuickStartTest`. Its MITA and
second-law-efficiency values are simulation diagnostics, not vendor design guarantees.

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.heatexchanger.LNGHeatExchanger;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public final class LNGHeatExchangerQuickStart {
  private static final Logger logger = LogManager.getLogger(LNGHeatExchangerQuickStart.class);

  private LNGHeatExchangerQuickStart() {}

  public static void main(String[] args) {
    SystemInterface hotFluid = new SystemSrkEos(273.15 + 30.0, 50.0);
    hotFluid.addComponent("methane", 0.90);
    hotFluid.addComponent("ethane", 0.05);
    hotFluid.addComponent("propane", 0.03);
    hotFluid.addComponent("nitrogen", 0.02);
    hotFluid.setMixingRule("classic");

    SystemInterface coldFluid = new SystemSrkEos(273.15 - 33.0, 3.0);
    coldFluid.addComponent("methane", 0.40);
    coldFluid.addComponent("ethane", 0.30);
    coldFluid.addComponent("propane", 0.30);
    coldFluid.setMixingRule("classic");

    Stream hotStream = new Stream("NG Feed", hotFluid);
    hotStream.setFlowRate(100000.0, "kg/hr");

    Stream coldStream = new Stream("MR Return", coldFluid);
    coldStream.setFlowRate(150000.0, "kg/hr");

    LNGHeatExchanger mche = new LNGHeatExchanger("MCHE");
    mche.addInStream(hotStream);
    mche.addInStream(coldStream);
    mche.setNumberOfZones(15);
    mche.setStreamPressureDrop(0, 1.5);
    mche.setStreamPressureDrop(1, 0.3);

    ProcessSystem process = new ProcessSystem();
    process.add(hotStream);
    process.add(coldStream);
    process.add(mche);
    process.run();

    logger.info("MITA: {} degC", mche.getMITA());
    logger.info("Second-law efficiency: {} %", mche.getSecondLawEfficiency() * 100.0);
  }
}
```

### Python (Jupyter)

```python
from neqsim import jneqsim

SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
Stream = jneqsim.process.equipment.stream.Stream
LNGHeatExchanger = jneqsim.process.equipment.heatexchanger.LNGHeatExchanger
ProcessSystem = jneqsim.process.processmodel.ProcessSystem

# Create fluid, stream, and exchanger as above
# (see the example notebook for full Python walkthrough)
```

---

## Inner Classes

### FinGeometry

Describes the offset-strip fin geometry for Manglik-Bergles correlations and core sizing.

| Parameter | Default | Unit | Description |
|-----------|---------|------|-------------|
| `finHeight` | 0.006 | m | Fin height (passage height) |
| `finThickness` | 0.0003 | m | Fin metal thickness |
| `finPitch` | 0.0016 | m | Centre-to-centre fin spacing |
| `stripLength` | 0.003 | m | Offset strip length |
| `plateThickness` | 0.0016 | m | Parting sheet thickness |
| `finConductivity` | 170.0 | W/(m·K) | Fin thermal conductivity (aluminium) |

**Derived properties:**
- `getHydraulicDiameter()` — hydraulic diameter (m)
- `getSigma()` — free-flow area ratio (dimensionless)
- `getBeta()` — surface area density (m²/m³)

### CoreGeometry

Holds the core dimensions from sizing or manual input.

| Parameter | Unit | Description |
|-----------|------|-------------|
| `length` | m | Flow direction |
| `width` | m | Header direction |
| `height` | m | Stack-up direction |
| `numberOfLayers` | — | Layers per stream |
| `weight` | kg | Core metal weight |

**Derived:** `getVolume()` returns L × W × H in m³.

### TransientPoint

Immutable snapshot from cool-down transient analysis. Duty is instantaneous at the reported time. With a cooling gas stream, the outlet temperature and the duty follow from its flow. Without a stream, the outlet temperature is set equal to the metal temperature.

| Field | Unit | Description |
|-------|------|-------------|
| `timeHours` | hr | Elapsed time |
| `metalTempC` | °C | Average metal temperature |
| `fluidOutTempC` | °C | Fluid outlet temperature |
| `dutyKW` | kW | Instantaneous duty |

---

## Configuration Reference

### Zone and Type Settings

| Method | Default | Description |
|--------|---------|-------------|
| `setNumberOfZones(int)` | 20 | Number of zones with equal heat, and of temperature steps per stream |
| `setExchangerType(String)` | `"BAHX"` | Type: `"BAHX"`, `"PCHE"`, `"CWHE"` |

### Pressure Drop (P2)

| Method | Description |
|--------|-------------|
| `setStreamPressureDrop(int idx, double bar)` | Set total ΔP for stream `idx` |
| `getStreamPressureDrop(int idx)` | Get ΔP in bar |

Pressure is linearly interpolated from inlet to outlet during the zone analysis. This shifts saturation temperatures and affects pinch location, typically by 1–3 °C for LNG exchangers.

### Exergy Settings (P3)

| Method | Default | Description |
|--------|---------|-------------|
| `setReferenceTemperature(double °C)` | 15.0 | Dead-state temperature for exergy |

### Adaptive Refinement (P4)

| Method | Default | Description |
|--------|---------|-------------|
| `setAdaptiveRefinement(boolean)` | false | Enable auto-refinement |
| `setMaxAdaptiveZones(int)` | 100 | Maximum zones after refinement |
| `setAdaptiveThresholdFactor(double)` | 2.0 | Gradient multiplier for refinement trigger |

When enabled, temperature steps where the enthalpy change exceeds `thresholdFactor × average` are halved, and the number of zones grows by the same number. The dew point and bubble point of every stream are located with or without this option, so the default is sufficient for most cases.

### Fin Geometry (P5)

| Method | Description |
|--------|-------------|
| `setStreamFinGeometry(int idx, FinGeometry)` | Set fin geometry for stream |
| `getStreamFinGeometry(int idx)` | Get fin geometry (null if not set) |

When fin geometry is set, Manglik-Bergles (1995) correlations compute:
- **j-factor** (Colburn analogy heat transfer coefficient)
- **f-factor** (Fanning friction factor)
- **Detailed ΔP** (friction of liquid and gas flowing alone, combined with Lockhart-Martinelli-Chisholm)

The pressure drop uses the calculated density and viscosity of each phase and the mass fraction of gas. The heat of a stream is spread evenly over the core length. The Chisholm constant is 20, the value for turbulent flow of both phases. Passages with laminar flow have a lower value, so the result is then on the high side. Acceleration, gravity, headers and distributors are not included.

### Maldistribution (P10)

| Method | Default | Description |
|--------|---------|-------------|
| `setFlowMaldistributionFactor(double)` | 1.0 | Penalty factor (0.85–0.95 typical) |

Reduces effective UA and MITA. A factor of 0.90 means 10% performance loss due to flow maldistribution.

### Core Geometry (P8)

| Method | Description |
|--------|-------------|
| `setCoreGeometry(CoreGeometry)` | Set core dimensions manually |
| `getCoreGeometry()` | Get core geometry (populated by `sizeCore()`) |
| `sizeCore()` | Auto-size from UA requirement and fin geometry |

### Transient (P7)

| Method | Description |
|--------|-------------|
| `setCoreThermalMass(double kJ/K)` | Set metal thermal mass |
| `runCooldownTransient(coolingGas, targetC, ambientC, steps, hours)` | Cool the core with a stream of limited flow |
| `runCooldownTransient(targetC, ambientC, steps, hours)` | Unlimited cooling flow; the time is a lower bound and a warning is logged |

The gas enters at the temperature of its stream, warms up along the core and leaves at most as warm as the metal. Its heat capacity is taken from flashes between the inlet and the ambient temperature. The calculation stops when the metal reaches the target.

```java
exchanger.run();
exchanger.sizeCore(); // or setCoreThermalMass(...)
exchanger.runCooldownTransient(coolingNitrogen, -140.0, 20.0, 100, 24.0);
double hours = exchanger.getCooldownTimeHours(); // NaN when the target is not reached
```

Example: a core of 4,500 kJ/K with a UA of 109 kW/K is cooled from 20 to -140 °C with nitrogen of -150 °C and 12 bara.

| Cooling gas | Time |
|-------------|------|
| 500 kg/h | 21.4 h |
| 1,000 kg/h | 10.7 h |
| 5,000 kg/h | 2.1 h |
| 20,000 kg/h | 32 min |
| 300,000 kg/h (design flow) | 3.2 min |
| Unlimited flow | 1.9 min |

The metal has one temperature, the UA is that of the solved exchanger, and the thermal mass is constant. Heat leakage, the other passages and the largest allowed cooling rate of the core are not included. A cool-down procedure from the vendor normally limits the rate, so the real time can be longer.

### Thermal Stress

| Method | Default | Description |
|--------|---------|-------------|
| `setMaxAllowableThermalGradient(double °C/m)` | 5.0 | API 662 Part II limit |

---

## Result Getters

### Temperature Approach

| Method | Returns | Unit |
|--------|---------|------|
| `getMITA()` | Minimum internal temperature approach; negative for a temperature cross | °C |
| `hasTemperatureCross()` | True when the hot side is colder than the cold side somewhere | — |
| `getMITAZoneIndex()` | Zone index where MITA occurs | — |
| `getMITAPerZone()` | Per-zone approaches | °C[] |

### Composite Curves

| Method | Returns | Description |
|--------|---------|-------------|
| `getHotCompositeCurve()` | `double[nPoints][2]` | Col 0: cumulative duty (kW), Col 1: temperature (°C) |
| `getColdCompositeCurve()` | `double[nPoints][2]` | Same format. The same row has the same heat on both curves |

The rows are the zone boundaries. The curves can come closer between two rows, and `getMITA()` includes that. Use more zones to show the pinch in a plot.

### Exergy

| Method | Returns | Unit |
|--------|---------|------|
| `getExergyDestructionPerZone()` | Per-zone exergy destruction | kW[] |
| `getTotalExergyDestruction()` | Total destruction | kW |
| `getSecondLawEfficiency()` | η_II | dimensionless (0–1) |

### UA

| Method | Returns | Unit |
|--------|---------|------|
| `getUAPerZone()` | Per-zone UA values; NaN in a zone with a temperature cross | W/K[] |

`sizeCore()` throws an `IllegalStateException` when there is a temperature cross, because no finite core can transfer the heat.

### Pressure Drop Correlations

| Method | Returns | Unit |
|--------|---------|------|
| `getComputedStreamDP()` | Computed ΔP per stream | bar[] |
| `getStreamJFactor()` | Average j-factor per stream | —[] |
| `getStreamFFactor()` | Average f-factor per stream | —[] |

### Freeze-Out (P9)

The check compares the fugacity of CO₂ in each stream with that of solid CO₂ at the same temperature and pressure. Solid forms where the ratio is 1 or more. A stream with 50 ppm CO₂ can therefore reach -155 °C without a warning, and one with 2 % at 50 bara gets a warning below about -113 °C. CO₂ can also freeze from the gas and dissolve again in liquid that condenses at a lower temperature, so every zone is searched and not only the cold end.

The flag has no margin. Use the ratio to add one: at 0.5 the stream could hold about twice as much CO₂. When the fluid model has no solid CO₂, zones below the triple point (-56.6 °C) are flagged and a warning is logged. Heavy hydrocarbons, water and hydrate are not checked.

| Method | Returns | Description |
|--------|---------|-------------|
| `getFreezeOutRiskPerZone()` | `boolean[]` | True if solid CO₂ is stable somewhere in the zone |
| `getCO2SaturationRatioPerZone()` | `double[]` | Largest ratio in the zone; 0 when no stream with CO₂ is below the triple point, NaN when unknown |
| `getCO2FreezeOutTemperatureC(streamIndex)` | `double` | Warmest temperature with solid CO₂ in °C, or NaN |
| `hasFreezeOutRisk()` | `boolean` | True if any zone has risk |

### Temperature Profiles

| Method | Returns | Unit |
|--------|---------|------|
| `getZoneTempProfileHotC()` | Hot-side temperatures | °C[] |
| `getZoneTempProfileColdC()` | Cold-side temperatures | °C[] |

### Thermal Stress

| Method | Returns | Description |
|--------|---------|-------------|
| `getThermalGradientPerZone()` | `double[]` | Gradient in °C/m, with equal length for all zones |
| `hasThermalStressWarning()` | `boolean` | True if any zone exceeds limit |

### Mercury Risk

| Method | Returns | Description |
|--------|---------|-------------|
| `isMercuryRiskPresent()` | `boolean` | True if Hg exceeds 10 ppb |
| `getMercuryRiskMessage()` | `String` | Detailed warning message |

### Cool-Down Transient

| Method | Returns | Description |
|--------|---------|-------------|
| `getTransientResults()` | `List<TransientPoint>` | Time-series data |
| `getCooldownTimeHours()` | `double` | Time to the target with a cooling gas stream, or NaN |

---

## Mechanical Design (BAHXMechanicalDesign)

**Package:** `neqsim.process.mechanicaldesign.heatexchanger`

BAHX-specific mechanical design calculations per ASME VIII Div.1 and ALPEMA standards.

### Materials

| Component | Alloy | Allowable Stress (MPa) | Density (kg/m³) |
|-----------|-------|----------------------|----------------|
| Core (fins, plates) | Al 3003-H14 | 62 | 2730 |
| Headers, nozzles | Al 5083 | 117 | 2730 |

Brazed joint efficiency: **0.80** per ASME VIII.

### Wall Thickness Calculations

**Parting sheet** (ASME UG-27 cylindrical shell formula):

$$t = \frac{P \cdot R}{S \cdot E - 0.6 \cdot P}$$

Where $P$ = design pressure (MPa), $R$ = half fin height (mm), $S$ = allowable stress (MPa), $E$ = joint efficiency.

**Header plate** (flat plate formula):

$$t = d \sqrt{\frac{C \cdot P}{S}}$$

Where $d$ = header port width, $C$ = 0.33 (simply supported).

**Nozzle** (cylindrical shell, same as parting sheet with nozzle radius).

### Thermal Fatigue Assessment

Per API 662 Part II guidelines:
- Computes thermal stress: $\sigma = E \cdot \alpha \cdot \Delta T$
- Uses Al S-N curve (endurance limit 35 MPa at 10⁷ cycles, slope m=4)
- Reports fatigue utilisation ratio: design cycles / allowable cycles

### Usage

```java
BAHXMechanicalDesign mech = new BAHXMechanicalDesign(lngHX);
mech.setMaxOperationPressure(50.0);  // bara
mech.setMaxOperationTemperature(273.15 + 30.0);  // K
mech.calcDesign();

double partingSheet = mech.getRequiredPartingSheetThicknessMm();
double coreWeight = mech.getCoreWeightKg();
String json = mech.toJson();
```

---

## Cost Estimation (BAHXCostEstimator)

**Package:** `neqsim.process.costestimation.heatexchanger`

Weight-based and area-based cost model for BAHX.

### Cost Model

| Component | Rate | Basis |
|-----------|------|-------|
| Core material (Al) | $8/kg | Raw aluminium |
| Manufacturing | $25/kg | Forming, assembly |
| Header/nozzle surcharge | $15/kg | Additional to material |
| Brazing | $120/m² | Vacuum brazing |
| Testing & inspection | 12% | Of material + manufacturing |
| Engineering overhead | 1.15× | Applied to PEC |
| LNG installation factor | 3.5× | Installed cost |
| Contingency | 1.10× | Applied to installed cost |
| Annual maintenance | 2% | Of equipment cost |

### Usage

```java
BAHXCostEstimator cost = new BAHXCostEstimator(mechDesign);
double equipment = cost.getEquipmentCostUSD();
double installed = cost.getInstalledCostUSD();
double specific = cost.getSpecificCostPerM2();
Map<String, Object> breakdown = cost.getCostBreakdown();
```

---

## Design Feasibility Report

**Package:** `neqsim.process.mechanicaldesign.heatexchanger`

Combines mechanical design, cost estimation, supplier matching, and feasibility checks into a single report.

### Verdict Categories

| Verdict | Meaning |
|---------|---------|
| `FEASIBLE` | All checks pass, no blockers or warnings |
| `FEASIBLE_WITH_WARNINGS` | No blockers, but warnings present |
| `NOT_FEASIBLE` | At least one BLOCKER issue |

### Feasibility Checks

**General checks:**
- Temperature range (operating vs. supplier capability)
- Pressure range
- Heat transfer area range
- Cost reasonableness (< $50M equipment cost)
- Supplier availability

**BAHX-specific checks:**
- Mercury risk (aluminium LME)
- Freeze-out risk (CO₂ solidification)
- Thermal stress (gradient limit)
- MITA adequacy: a temperature cross (≤ 0 °C) is a blocker, below 1.0 °C gives a warning
- Thermal fatigue utilisation (< 1.0)
- Exergy efficiency (> 50%)

### Supplier Database

The report matches against `HeatExchangerSuppliers.csv` containing 18 vendors. Key BAHX suppliers:
- **Chart Industries** — plate-fin BAHX, -269 °C to +65 °C, 100–300,000 kW, 5–30,000 m²
- Other vendors matched on type, duty, area, pressure, and temperature ranges

### Usage

```java
// Direct construction
HeatExchangerDesignFeasibilityReport report =
    new HeatExchangerDesignFeasibilityReport(lngHX);
report.setDesignStandard("ALPEMA / ASME VIII Div.1");
report.setAnnualOperatingHours(8400);
report.generateReport();

String verdict = report.getVerdict();
double pec = report.getPurchasedEquipmentCostUSD();
String json = report.toJson();

// Or use the convenience method
HeatExchangerDesignFeasibilityReport report = lngHX.generateFeasibilityReport();
```

### JSON Report Structure

```json
{
  "verdict": "FEASIBLE_WITH_WARNINGS",
  "operatingPoint": {
    "dutyKW": 45000.0,
    "hotInletTempC": 30.0,
    "coldInletTempC": -33.0,
    "maxPressureBara": 50.0,
    "estimatedAreaM2": 8500.0
  },
  "mechanicalDesign": {
    "partingSheetMm": 1.2,
    "headerThicknessMm": 15.4,
    "coreWeightKg": 4200,
    "totalWeightKg": 5100
  },
  "costEstimation": {
    "purchasedEquipmentCostUSD": 295000,
    "installedCostUSD": 1135000,
    "specificCostPerM2USD": 34.7,
    "annualMaintenanceCostUSD": 5900
  },
  "matchingSuppliers": [...],
  "bahxDiagnostics": {
    "mita_C": 3.2,
    "secondLawEfficiency": 0.91,
    "hasFreezeOutRisk": false,
    "hasThermalStressWarning": false,
    "mercuryRiskPresent": false
  },
  "issues": [
    {"severity": "WARNING", "category": "thermal_stress", "message": "..."}
  ]
}
```

---

## Physical Background

### Composite Curves and MITA

In a multi-stream heat exchanger, composite curves represent the aggregated temperature-duty relationship of all hot streams (being cooled) and all cold streams (being heated). The minimum internal temperature approach (MITA) is the closest point between these curves and represents the thermodynamic bottleneck.

The two curves must be read at the same heat. At one place in the exchanger the hot streams have given off as much heat, counted from the cold end, as the cold streams have taken up. Equal steps in temperature do not have that property when a stream condenses or boils. The calculation has these steps:

1. Each stream is flashed at equal temperature steps. Where the phases differ between two steps, the interval is halved until the dew point or bubble point is known within 0.05 °C.
2. The heat of all hot streams is added at each temperature, and the same is done for the cold streams.
3. The temperature difference is read at every kink of both curves. The smallest value is the MITA.
4. UA is the sum of heat divided by logarithmic mean difference over all parts between the kinks.

Example with SRK: 100 t/h ethane with 1 mol% propane at 20 bara is cooled from 40 to -15 °C by methane at 40 bara and -45 °C.

| Methane flow | MITA | UA | Meaning |
|---|---|---|---|
| 360 t/h | 1.4 °C | 1,160 kW/K | Pinch at the dew point of ethane, inside the exchanger. The smallest end difference is 30 °C |
| 290 t/h | -8.0 °C | NaN | Temperature cross. The exchanger cannot work |

The number of zones has little effect. With 5 to 100 zones the MITA of these cases changes by less than 0.05 °C.

A specified approach (`setTemperatureApproach`) or UA is solved by the parent class with straight lines between inlet and outlet temperatures. Compare it with `getMITA()` after the run when a stream condenses or boils.

For LNG exchangers, the MITA typically occurs at:
- MR evaporation onset (where the cold curve flattens due to latent heat)
- Methane condensation (where the hot curve flattens)

Typical MITA values: 1.5–3.0 °C for large MCHE, 3.0–5.0 °C for smaller exchangers.

### Exergy Analysis

Exergy destruction quantifies thermodynamic irreversibility:

$$\dot{E}_{dest,zone} = T_0 \cdot \dot{S}_{gen,zone}$$

Where $T_0$ is the dead-state temperature and $\dot{S}_{gen}$ is the entropy generation rate. The second-law efficiency is:

$$\eta_{II} = \frac{\dot{E}_{gained,cold}}{\dot{E}_{released,hot}}$$

Typical η_II for LNG MCHE: 85–95%.

### Manglik-Bergles Correlations

For offset-strip fins (OSF), valid for $120 < Re < 10{,}000$:

$$j = 0.6522 \cdot Re^{-0.5403} \cdot \alpha^{-0.1541} \cdot \delta^{0.1499} \cdot \gamma^{-0.0678} \cdot F_j$$

$$f = 9.6243 \cdot Re^{-0.7422} \cdot \alpha^{-0.1856} \cdot \delta^{0.3053} \cdot \gamma^{-0.2659} \cdot F_f$$

Where $\alpha = s/h$, $\delta = t/l_s$, $\gamma = t/s$ are dimensionless fin geometry ratios.

### Mercury Risk in BAHX

Mercury attacks aluminium through liquid metal embrittlement (LME), forming an Hg-Al amalgam that destroys brazed joints. Industry specification for feed gas to aluminium BAHX: < 10 ppb Hg (some operators specify < 0.01 µg/Nm³). Mitigation: activated carbon or metal sulfide bed upstream.

---

## Applicable Standards

| Standard | Application |
|----------|-------------|
| ASME VIII Div.1, UG-27 | Pressure vessel wall thickness |
| ALPEMA | BAHX design and manufacturing |
| API 662 Part II | Plate-type heat exchanger thermal fatigue |
| ISO 14692 | GRP piping systems (if applicable) |

---

## Related Classes

| Class | Package | Description |
|-------|---------|-------------|
| `MultiStreamHeatExchanger2` | `process.equipment.heatexchanger` | Parent class with NR solver |
| `BAHXMechanicalDesign` | `process.mechanicaldesign.heatexchanger` | ASME VIII wall thickness + fatigue |
| `BAHXCostEstimator` | `process.costestimation.heatexchanger` | BAHX CAPEX/OPEX model |
| `HeatExchangerDesignFeasibilityReport` | `process.mechanicaldesign.heatexchanger` | Combined feasibility report |
| `HeatExchangerType.PLATE_FIN` | `process.mechanicaldesign.heatexchanger` | BAHX geometry model enum |

---

## References

1. Manglik, R.M. and Bergles, A.E. (1995). "Heat transfer and pressure drop correlations for the rectangular offset-strip fin compact heat exchanger." *Experimental Thermal and Fluid Science*, 10(2), pp.171-180.
2. Lockhart, R.W. and Martinelli, R.C. (1949). "Proposed correlation of data for isothermal two-phase, two-component flow in pipes." *Chemical Engineering Progress*, 45(1), pp.39-48.
3. ALPEMA Standards (2010). *The Standards of the Brazed Aluminium Plate-Fin Heat Exchanger Manufacturers' Association*, 3rd Edition.
4. ASME Boiler & Pressure Vessel Code, Section VIII Division 1 (2021).
5. API Standard 662, Part II (2016). *Plate Heat Exchangers for General Refinery Services*.
