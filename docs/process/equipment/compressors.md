---
title: Compressor Equipment
description: Documentation for compression equipment in NeqSim process simulation.
keywords: "compressor, compression, polytropic, isentropic, compressor curve, anti-surge, surge, centrifugal, reciprocating, power, head, efficiency, fouling, washing"
---

NeqSim compressor equipment models thermodynamic performance, operating limits, drivers,
performance maps, and capacity constraints for steady-state and dynamic process simulation.

## Table of Contents
- [Overview](#overview)
- [Compressor Types](#compressor-types)
- [Calculation Methods](#calculation-methods)
- [Performance Curves](#performance-curves)
- [Surge and Stone Wall](#surge-and-stone-wall)
- [Capacity-aware operating-point result](#capacity-aware-operating-point-result)
- [Compressor Fouling and Washing](#compressor-fouling-and-washing)
- [Compressor Driver](#compressor-driver) ⭐ NEW
- [Mechanical Losses and Seal Gas](#mechanical-losses-and-seal-gas)
- [Usage Examples](#usage-examples)

> **📖 Detailed Curve Documentation:** For comprehensive information on compressor curves,
> including multi-speed vs single-speed handling, surge curves, and stone wall curves,
> see [Compressor Curves and Performance Maps](compressor_curves.md).

> **📖 Dynamic Anti-Surge and Coordinated Control:** For pressure-speed-recycle control
> philosophy, predictive anti-surge supervision, and the dynamic compressor map notebook,
> see [Compressor Anti-Surge and Coordinated Control](compressor_antisurge_control.md).

---

## Overview

**Location:** `neqsim.process.equipment.compressor`

**Classes:**
- `Compressor` - General compressor
- `CompressorInterface` - Compressor interface
- `CompressorChartInterface` - Performance map interface
- `CompressorOperatingPointResult` - Immutable capacity-aware result snapshot
- `CompressorWashing` - Fouling, washing, and performance recovery model

---

## Basic Usage

```java
import neqsim.process.equipment.compressor.Compressor;

Compressor compressor = new Compressor("K-100", inletStream);
compressor.setOutletPressure(80.0, "bara");
compressor.setIsentropicEfficiency(0.75);
compressor.run();

// Results
double power = compressor.getPower("kW");
double outletT = compressor.getOutletStream().getTemperature("C");
double polytropicHead = compressor.getPolytropicHead("kJ/kg");

System.out.println("Power: " + power + " kW");
System.out.println("Outlet temperature: " + outletT + " °C");
```

---

## Calculation Methods

`setIsentropicEfficiency` and `setPolytropicEfficiency` take a fraction above 0
and at most 1. Any other value, such as `75` for 75 %, throws an
`IllegalArgumentException` and the old value is kept. Efficiencies that the
compressor calculates or reads from its map are still limited to this range with
a warning in the log.

For compression duty the outlet pressure must be above the inlet pressure. Equal
pressures are permitted as a zero-work operating point. A compressor set to a lower
pressure still runs and reports negative power. Check the solved process with
`ProcessValidator`, which gives the error `COMPRESSOR_PRESSURE_DROP`. The run also
logs a warning, but NeqSim logging is off by default. Use an `Expander` or a valve
to lower the pressure.

For single-phase inlets, `setUseGERG2008(true)`, `setUseLeachman(true)` or
`setUseVega(true)` selects the matching PS solver for the model's entropy
reference. Isentropic, polytropic and specified-outlet-temperature calculations
use that solver directly. Entropy from one property model must not be passed to
the standard EOS PS solver: the reference values can differ substantially.
Standard EOS PS flashes enforce the
[entropy convergence contract](../../thermodynamicoperations/README.md#ps-flash-convergence)
and report non-convergence instead of silently returning an unconverged state.

### Isentropic Compression

```java
compressor.setIsentropicEfficiency(0.75);  // 75%
compressor.setUsePolytropicCalc(false);
compressor.run();

double isentropicHead = compressor.getIsentropicHead("kJ/kg");
double isentropicPower = compressor.getPower("kW");
```

### Polytropic Compression

More accurate for real gas behavior.

`setPolytropicMethod(...)` selects the head basis for both pressure-specified and
chart-based polytropic calculations. The default is `schultz`. For a single-phase
gas, select the head basis used in the performance test.

| Method name | Head calculation |
|---|---|
| `sandberg_colby` | Sandberg–Colby endpoint method |
| `huntington` | Huntington method with an intermediate state |
| `sandberg_colby_multistep` | Sandberg–Colby integration with equal pressure ratios and step refinement |
| `schultz` | Schultz real-gas correction |
| `detailed` | NeqSim integration with fixed, equal pressure increments and an isentropic step efficiency |
| `ideal_inlet_properties` | Constant inlet compressibility and heat-capacity ratio |
| `default` | Historical explicit exponent-based option |

For the three PTC 10-2022 methods, pressure, temperature, and composition
specify the measured endpoints. `PolytropicPerformance.evaluate(inlet, outlet, method)`
returns efficiency as a fraction, specific head in J/kg, and the endpoint volume
exponent. An overload selects EOS, GERG-2008, Leachman, or Vega properties and
accepts integration settings. Both fluids must have the same molar composition.
The evaluator uses the suction model for both endpoints and each intermediate
state. A suction flash may contain a combined oil and aqueous trace of up to
`1e-6` mole fraction (one part per million of the inlet moles). The calculation
uses the suction gas composition and molar mass for the entire test. It checks
each evaluated path state for excess liquid and reads properties from its gas
phase. A rejected state reports its pressure, temperature, liquid mole fraction
and configured limit. The performance result exposes the original suction
fraction and limit through `getSuctionLiquidMoleFraction()` and
`getLiquidMoleFractionLimit()`. The full overload accepts the limit as its last
argument. The compressor setting is `setPolytropicLiquidMoleFractionLimit(...)`.
Zero requires dry gas. This tolerance is intended for traces from dew-point
flashes. The process outlet retains the overall feed composition and flow.

For advisory field performance comparison, `CompressorFieldPerformance` combines
the measured-endpoint result with a standard `CompressorChart` at measured
total actual suction flow (including machine recycle) and speed. Use a map
already on the measured gas, head-method and flow basis. The result retains
signed measured-minus-map head (J/kg) and efficiency differences (percentage
points) and combined independent standard uncertainties. Supply pressure,
temperature, actual-volume flow, speed and independent chart uncertainty
explicitly; zero means treated as exact. One-standard-uncertainty symmetric
perturbations are combined in quadrature. Nominal and perturbed points outside
either digitized head or efficiency range are rejected, not extrapolated.
This is a local independent-input sensitivity screen, not correlated uncertainty
analysis, a confidence interval or a vendor test acceptance decision. Apparent
efficiency above unity is flagged instead of clipped. Gas-property/Reynolds
correction, flow-meter correlation, instrument bias and heat loss must be
assessed separately. It does not identify a unique fault or issue plant commands.

The multistep defaults are ten initial equal-pressure-ratio intervals and a
relative efficiency tolerance of `1e-5`. Each refinement doubles the grid
up to 1000 intervals. The reported exponent is the endpoint pressure–volume exponent.

The regression suite compares GERG-2008 calculations with published cases
AW (pure methane, 100 to 300 psia) and AU (pure CO₂, 1000 to 9222.4 psia).
Case AW gives efficiencies of 0.81593 (Sandberg–Colby), 0.81663 (Huntington)
and 0.81663 (multistep). Case AU gives 0.82342, 0.82035 and 0.82068 in the
same order. These tests exercise the change in method ordering with gas and
operating point. See [Sandberg and Colby (2013), Appendix C](https://oaktrust.library.tamu.edu/items/fbd501a3-facf-45ff-9d37-8237552f4995)
and [Huntington (2020), cases SC AW and SC AU](https://doi.org/10.13140/RG.2.2.26600.90887/1).

`setPolytropicInitialSteps(...)` sets the initial count for
`sandberg_colby_multistep` (default 10). Models that previously set
`setNumberOfCompressorCalcSteps(...)` for multistep should move that value to
the new setting. The fixed count (default 40) applies only to `detailed`.
Changing it alone leaves the default `schultz` power unchanged. For a step
sensitivity study, enable polytropic calculation, select
`setPolytropicMethod("detailed")` and vary `setNumberOfCompressorCalcSteps(...)`
at fixed inlet state, outlet pressure and efficiency.

`setPolytropicIntegrationTolerance(...)` sets the refinement tolerance
(default `1e-5`). Unknown method names raise `IllegalArgumentException`.

In chart mode, NeqSim solves the outlet
pressure at which the selected method reproduces the chart head and efficiency.
The pressure solve uses bracketed interpolation with periodic bisection, retaining
the same head-residual criterion while reducing repeated thermodynamic flashes.
During Schultz speed solving, the target-pressure isentropic state is evaluated
once and reused as efficiency changes. Other chart-free reference methods cache
exact target-pressure heads by efficiency for the duration of the speed solve.
The PTC speed solver can reuse the slope between successive speed trials.
During replay, NeqSim uses the requested pressure directly when the selected
speed's chart head matches the exact reference head within the inversion tolerance. The replay still
flashes the outlet at the chart duty. If the head check fails, NeqSim solves for
the actual fixed-speed discharge pressure and reports the pressure residual.
Finite pressure rises below one microbar
remain part of the polytropic forward calculation, allowing small nonzero shaft
duties to be inverted without a zero-head interval. For
$0 < \Delta P/P_\mathrm{in} \leq 10^{-7}\eta_p$, the differential limit
$H_p=\Delta P/\rho_\mathrm{in}$, with $\Delta P$ in Pa and selected-model inlet density in kg/m³,
avoids subtracting nearly equal isentropic enthalpies. A local volume-derivative
estimate must also place its first-order
head error below $10^{-9}$ kJ/kg. The differential temperature is only an initial
guess for the selected model's PH flash, which retains the outlet energy and
phase-equilibrium calculation. On the EOS route, a differential step additionally
resolves the enthalpy increment to a duty-relative tolerance with a floating-point
roundoff floor. This prevents the much larger total-enthalpy reference from hiding
a sub-watt energy-balance error. Equilibrated temperature corrections include
phase redistribution; they do not replace the calculated duty with its setpoint.
Failure to resolve that energy balance raises an exception. Ordinary compression
steps and the GERG/Leachman/Vega single-phase PH routes retain their existing criteria.
An exactly unchanged pressure returns zero duty
and clears the stored head, exponent and compression-ratio values.
The final power satisfies $W=\dot{m}H_p/\eta_p$, where $W$ is power in W,
$\dot{m}$ is mass flow in kg/s, $H_p$ is head in J/kg and $\eta_p$ is efficiency.

**Compatibility:** chart-based polytropic results now use the selected method.
Existing models can consequently change outlet pressure, solved speed, discharge
temperature and power. Select `ideal_inlet_properties` to retain the historical
chart relation with constant inlet $Z$ and heat-capacity ratio. This explicit
method also works without a chart; its caloric outlet still uses the selected
fluid property model. Recheck tuned chart factors against the vendor's head basis.

```java
compressor.setPolytropicEfficiency(0.80);  // 80%
compressor.setUsePolytropicCalc(true);
compressor.run();

double polytropicHead = compressor.getPolytropicHead("kJ/kg");
double polytropicExponent = compressor.getPolytropicExponent();
```

### Efficiency from Measured Discharge Temperature

`solveEfficiency(targetTemperatureK)` fits the efficiency selected by
`setUsePolytropicCalc(...)` while keeping the inlet and outlet pressure fixed.
To fit an efficiency after a chart calculation, disable the chart with
`getCompressorChart().setUseCompressorChart(false)` and disable speed solving with
`setSolveSpeed(false)`. The same compressor then uses the selected efficiency at
its outlet pressure; its previously calculated chart duty does not fix the power
of later chart-free runs. An explicit `setPower(...)` or connected shaft-power
specification still takes precedence over efficiency in a chart-free run.

<!-- compressor-guide-example: chart-to-efficiency -->
{% raw %}
```java
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Demonstrates a chart run followed by a chart-free efficiency fit. */
public final class CompressorChartEfficiencyExample {
  private static final Logger logger =
      LogManager.getLogger(CompressorChartEfficiencyExample.class);

  private CompressorChartEfficiencyExample() {}

  /**
   * Runs the complete compressor chart-to-efficiency workflow.
   *
   * @param args command-line arguments; not used
   */
  public static void main(String[] args) {
    SystemSrkEos fluid = new SystemSrkEos(313.15, 40.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.06);
    fluid.addComponent("propane", 0.03);
    fluid.addComponent("nitrogen", 0.01);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("compressor feed", fluid);
    feed.setFlowRate(2.0e6, "Sm3/day");
    feed.run();

    Compressor compressor = new Compressor("chart compressor", feed);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicMethod("schultz");
    compressor.setCompressorChartType("interpolate and extrapolate");
    compressor.getCompressorChart().setCurves(
        new double[0],
        new double[] {8000.0, 10000.0},
        new double[][] {{1500.0, 2000.0, 2500.0}, {1875.0, 2500.0, 3125.0}},
        new double[][] {{110.0, 100.0, 85.0}, {171.9, 156.3, 132.8}},
        new double[][] {{78.0, 80.0, 77.0}, {78.0, 80.0, 77.0}});
    compressor.getCompressorChart().setHeadUnit("kJ/kg");
    compressor.setSpeed(9000.0);
    compressor.setOutletPressure(100.0, "bara");
    compressor.setSolveSpeed(true);
    compressor.run();

    double chartEfficiency = compressor.getPolytropicEfficiency();
    double targetTemperatureK = compressor.getOutletStream().getTemperature() + 3.0;

    compressor.getCompressorChart().setUseCompressorChart(false);
    compressor.setSolveSpeed(false);
    double fittedEfficiency = compressor.solveEfficiency(targetTemperatureK);

    if (!Double.isFinite(fittedEfficiency)
        || fittedEfficiency <= 0.0
        || fittedEfficiency >= chartEfficiency) {
      throw new IllegalStateException("Expected a lower finite fitted efficiency");
    }
    if (Math.abs(compressor.getOutletStream().getTemperature() - targetTemperatureK)
        > 0.01) {
      throw new IllegalStateException("Efficiency solve missed the temperature target");
    }

    compressor.run();
    if (Math.abs(compressor.getOutletStream().getTemperature() - targetTemperatureK)
        > 0.01) {
      throw new IllegalStateException("Chart-free rerun did not preserve the fit");
    }

    logger.info(
        "Fitted polytropic efficiency {} at outlet temperature {} K",
        fittedEfficiency,
        compressor.getOutletStream().getTemperature());
  }
}
```
{% endraw %}

For the three PTC 10-2022 methods, NeqSim evaluates the measured states directly. If the endpoint or its attached thermal network fails, `solveEfficiency` preserves the previous outlet, power, efficiency, thermal temperatures and calculation identifier. A pressure- or chart-specified compressor recalculates at its configured operating point on its next conditional run.
The chart-free forward calculation solves for the discharge temperature at which
the selected method gives the specified efficiency. The legacy methods use a
safeguarded secant step and bisect when a trial leaves the feasible
efficiency interval. If that sign bracket stalls on a phase-boundary temperature
jump, the solve continues with a short local secant around the closest sample and,
if needed, repeats the bracketed secant from an interior efficiency. A successful
solve matches the discharge temperature within
`setEfficiencySolveTolerance(...)` (default 0.01 K), including targets far from the
initial efficiency. A target already within tolerance is accepted immediately.

The fitted efficiency and calculated outlet remain available for later `run()`
calls. The method preserves whether temperature-specified mode was enabled;
on success it records the supplied target for that mode. Invalid temperatures or
tolerances raise `IllegalArgumentException`. A non-finite calculation or failure
to reach the target raises `IllegalStateException` instead of returning an
unconverged efficiency. In particular, a discharge temperature below that
attainable at unity efficiency cannot be fitted at fixed pressure.

For polytropic calculations without a chart, `setOutTemperature(...)` uses this
same inverse calculation and selected method. It no longer estimates efficiency
from a separate pressure-density logarithmic fit. A temperature specification
combined with an active chart retains its existing separate behavior.

Treat a fitted value as an effective efficiency when composition uncertainty or
anti-surge recycle heating is included in the measurement. Check the resulting
power against an independent measurement before using it for calibration.

### Power Specified

With polytropic calculation and outlet-pressure solving enabled, the specified
power is converted to head and inverted using the selected polytropic method.
This also changes historical outlet pressures that used the inlet-property
formula; `ideal_inlet_properties` retains that formula.

```java
compressor.setPower(5000.0, "kW");  // Specify power
compressor.setIsentropicEfficiency(0.75);
compressor.run();

double outletP = compressor.getOutletStream().getPressure("bara");
```

---

## Efficiency Relationships

### Isentropic Efficiency

For adiabatic compression, the overall isentropic efficiency is
$\eta_{is}=(h_{2s}-h_1)/(h_2-h_1)$, where the reference discharge is at the
outlet pressure and inlet entropy. A ratio of temperature rises is equivalent
only for a calorically perfect gas.

### Polytropic Efficiency

For a single-phase gas with a specified discharge pressure, normal EOS properties
and no chart or imposed power, call the efficiency getters after `run()`.
The specified efficiency remains the input for its calculation mode.
Without a chart, `getPolytropicHead()` returns the same kJ/kg value as
`getPolytropicHead("kJ/kg")`, including with a property override. When using
a chart, the no-argument getter follows the chart head unit. Request
`"kJ/kg"` explicitly for comparisons across different chart units.

- In isentropic mode, the reported polytropic head is a Schultz endpoint estimate.
  For $r=p_2 v_2/(p_1 v_1)$ and $r_s=p_2 v_{2s}/(p_1 v_1)$, use
  $L(r)=(r-1)/\ln(r)$ with $L(1)=1$. The head is
  $(h_{2s}-h_1)L(r)/L(r_s)$ and the polytropic efficiency is this head
  divided by the actual enthalpy rise. This estimate can differ from fitting
  the discharge temperature with a finite number of pressure steps.
- In polytropic mode, `schultz` reuses the isentropic endpoint. The
  `detailed` path uses one additional pressure-entropy flash on a copy of
  the inlet for the overall efficiency. An unavailable detailed reference
  returns NaN.
- With liquid at the inlet, the polytropic mode calculates the isentropic
  efficiency from the same definition, with one extra pressure-entropy flash.
  Versions up to 3.32.0 return 1.0 there.

Calculated efficiencies above unity by at most 1e-7 are rounded to one.
Larger violations return NaN. Read the result before changing the mode or efficiencies. The calculated
efficiency does not replace the setting used when switching modes.
For charts, property overrides, multiphase feeds and other methods, use the
selected mode's efficiency. The other getter can reflect a configuration value.

---

## Performance Curves

NeqSim supports detailed compressor performance maps with multiple speed curves. For comprehensive documentation, see [Compressor Curves and Performance Maps](compressor_curves.md).

### Setting Compressor Map

```java
// Define speed curves
double[] speeds = {8000, 9000, 10000, 11000};  // RPM

// For each speed: arrays of flow, head, efficiency
double[][] flows = { {flow1_curve1, flow2_curve1}, {flow1_curve2, flow2_curve2}, ... };
double[][] heads = { {head1_curve1, head2_curve1}, {head1_curve2, head2_curve2}, ... };
double[][] efficiencies = { {eff1_curve1, eff2_curve1}, {eff1_curve2, eff2_curve2}, ... };

CompressorChartInterface chart = compressor.getCompressorChart();
chart.setCurves(chartConditions, speeds, flows, heads, flows, efficiencies);
chart.setHeadUnit("kJ/kg");
compressor.setSpeed(10000);  // Operating speed
```

### Operating Point

With a map and a fixed speed, flow and speed give the head, and the map sets the outlet pressure. A pressure from
`setOutletPressure(...)` is then not used. After the run, `getOutletPressure()` returns the calculated pressure and
`getRequestedOutletPressure("bara")` the one that was set. `isOutletPressureSetByMap()` tells whether this applies.
`ProcessValidator` reports a difference above 0.5 % as `COMPRESSOR_PRESSURE_NOT_MET`. To meet a pressure, call
`setSolveSpeed(true)`. If the compressor has already run at a fixed speed, call `setOutletPressure(...)` again first,
because the solve uses the current `getOutletPressure()`.

For fixed-speed map calculations, `run()` rejects nonfinite or negative head and
nonfinite efficiencies outside `(0, 100]` percent before computing discharge
pressure or requesting a PH flash. The exception includes the compressor name,
actual inlet flow, speed, head, and efficiency. Check the selected map and its
flow/speed range when this occurs. A polynomial extrapolation can produce such
invalid values even when all tabulated points are physical. The public efficiency
setters retain their configuration-clamping behavior; they do not make an invalid
map operating point valid. The failure type is
`Compressor.ChartOperatingPointException`, a subtype of `IllegalArgumentException`.
`ProductionOptimizer` records this specific failure as the hard
`compressorChartOperatingPoint` constraint and skips downstream objectives for
that trial. Unrelated calculation exceptions still propagate. The speed solver already excludes these map values
when searching for a feasible operating point.
For `CompressorShaft.solveSpeed(...)`, choose trial bounds at which every body
has physical map values; invalid bound evaluations propagate this diagnostic.

```java
compressor.setSpeed(10000);  // RPM
compressor.run();

double actualFlow = compressor.getActualFlow("m3/hr");
double head = compressor.getPolytropicHead("kJ/kg");
double efficiency = compressor.getPolytropicEfficiency();
```

### Changing Settings After a Run

`process.run()` skips a compressor when its inlet and settings are the same as in the last run.
Besides speed, pressure and efficiency, it compares the guide-vane opening and model, the
anti-surge control (`setActive`, `setSurgeControlFactor`), the maximum outlet pressure, the
deposit model, and the data of the active chart and its surge curve. This also works for objects
that are changed in place, so a separate `compressor.run()` is not needed:

```java
compressor.setInletGuideVaneOpening(0.6);
compressor.getInletGuideVaneModel().setHeadDrop(0.1);
compressor.getAntiSurge().setActive(true);
process.run();  // uses all three changes
```

The separate maps inside a `CompressorChartMWInterpolation` are not compared. After editing one of
them, call `compressor.setCompressorChart(chart)` again to force a new calculation.

---

## Surge and Stone Wall

### Multi-Speed vs Single-Speed Compressors

| Compressor Type | Surge/Stone Wall | Setting Method |
|-----------------|------------------|----------------|
| Multi-speed (≥2 speeds) | Curves (interpolated) | Multiple flow/head points |
| Single-speed (1 speed) | Single points (constant) | Single flow/head point |

### Checking Operating Limits

```java
// Distance to surge (positive = above surge, safe)
double distanceToSurge = compressor.getDistanceToSurge();

// Distance to stone wall (positive = below choke, safe)
double distanceToStoneWall = compressor.getDistanceToStoneWall();

// Check if in surge
boolean isSurge = compressor.getCompressorChart().getSurgeCurve().isSurge(head, flow);

// Get surge flow rate
double surgeFlow = compressor.getSurgeFlowRate();
```

### Single-Speed Compressor Example

```java
// For single-speed compressors, surge is a single point
double[] surgeFlow = {5607.45};  // Single value
double[] surgeHead = {150.0};   // Single value
compressor.getCompressorChart().getSurgeCurve().setCurve(chartConditions, surgeFlow, surgeHead);

// Stone wall is also a single point
double[] stoneWallFlow = {9758.49};
double[] stoneWallHead = {112.65};
compressor.getCompressorChart().getStoneWallCurve().setCurve(chartConditions, stoneWallFlow, stoneWallHead);
```

> **📖 See Also:** [Compressor Curves and Performance Maps](compressor_curves.md) for detailed
> documentation on curve setup, interpolation methods, and Python examples.

### Structured Operating Point

Instead of calling individual getters one at a time, `getOperatingPoint()` returns the full
operating state of the compressor as a single map, and `getOperatingPointJson()` returns the
same data as a schema-versioned JSON string. This is convenient for logging, reporting, and
agentic workflows.

```java
Map<String, Object> point = compressor.getOperatingPoint();
double power = (Double) point.get("power_MW");
boolean withinChart = (Boolean) point.get("withinChart");
String limiting = (String) point.get("limitingConstraint");

String json = compressor.getOperatingPointJson();
```

The map / JSON contains the following fields:

| Field | Unit | Description |
|-------|------|-------------|
| `schemaVersion` | — | JSON schema version (`"1.1"`) |
| `name` | — | Compressor name |
| `flow_m3hr` | m³/hr | Inlet actual volumetric flow rate |
| `head_kJkg` | kJ/kg | Polytropic fluid head |
| `speed_rpm` | rpm | Shaft speed |
| `polytropicEfficiency` | — | Polytropic efficiency (fraction) |
| `power_MW` / `power_kW` | MW / kW | Shaft power |
| `outletPressure_bara` | bara | Discharge pressure |
| `outletTemperature_C` | °C | Discharge temperature |
| `chartActive` | — | Whether a performance chart is active |
| `distanceToSurge` | — | Distance to surge (positive = safe) |
| `distanceToStoneWall` | — | Distance to stone wall (positive = safe) |
| `surgeFlowRate_m3hr` | m³/hr | Surge flow rate at current head |
| `surgeFlowRateMargin_m3hr` | m³/hr | Margin between current flow and surge flow |
| `withinChart` | — | True if the point is inside the operating envelope |
| `limitingConstraint` | — | `none`, `surge`, `stonewall`, or `no_chart` |

When no chart is active, `withinChart` is `true` and `limitingConstraint` is `no_chart`.
Values that cannot be computed are returned as `NaN`.

### Capacity-aware operating-point result

Use the immutable typed result for optimization, bottleneck analysis, field-life studies, or
exchange with tools such as eCalc. Obtain it only after the compressor has been configured and
solved, either directly with `compressor.run()` or as part of a solved `ProcessSystem` with
`process.run()`. The imports below provide a standalone compilation context; create and solve
the `compressor` variable as shown in [Basic Usage](#basic-usage).

```java
import java.util.List;
import neqsim.process.equipment.compressor.CompressorOperatingPointResult;

CompressorOperatingPointResult result =
    compressor.getOperatingPointResult(0.02);
boolean feasible = result.isFeasible();
String limitingConstraint = result.getLimitingConstraint();
double recycleLossKW = result.getRecyclePowerLossKW();
List<CompressorOperatingPointResult.ConstraintSnapshot> constraints =
    result.getConstraints();
String resultJson = result.toJson();
```

The argument `0.02` is a finite, non-negative fraction of requested discharge pressure: here,
the calculated pressure is on target within 2%. The no-argument overload uses the same 2%
default. Invalid negative, infinite, or `NaN` tolerances throw `IllegalArgumentException`.

The typed result has schema version `"1.0"`; this is distinct from the legacy
`getOperatingPointJson()` map schema `"1.1"`. Important unit conventions are:

| Result | Unit or scale |
|---|---|
| Flow | Actual inlet m³/hr |
| Head | kJ/kg |
| Power and recycle losses | kW; recovered expander power is negative |
| Pressure | bara |
| Temperature | °C |
| `distanceToSurge`, `distanceToStonewall`, recycle | Fractions |
| Surge/stonewall constraint snapshot values | Percent |
| Capacity utilization and margin | Fractions; utilization above 1.0 is a violation |

The snapshot also records calculated-versus-requested discharge pressure, pressure-target
status, anti-surge recycle and cooler losses, maximum capacity utilization, the limiting
constraint, and detached immutable copies of the compressor constraints.

`ProcessSystem.findBottleneck()` and the typed result evaluate the compressor's universal
`CapacityConstraint` definitions. `PressureBoundaryOptimizer` reuses enabled constraints
except `DESIGN` constraints and constraints with `ADVISORY` severity; those remain
reporting-only. Surge, stonewall, speed, driver power, discharge temperature, and eligible
custom vendor constraints therefore retain the same limit direction and utilization semantics.
Explicit optimizer power and speed settings are additional overrides.

---

## Compressor Staging

### Multi-Stage with Intercooling

```java
ProcessSystem process = new ProcessSystem();

// Stage 1: 20 -> 50 bar
Compressor stage1 = new Compressor("K-100A", inletStream);
stage1.setOutletPressure(50.0, "bara");
stage1.setPolytropicEfficiency(0.78);
process.add(stage1);

// Intercooler
Cooler intercooler = new Cooler("E-100", stage1.getOutletStream());
intercooler.setOutTemperature(40.0, "C");
process.add(intercooler);

// Stage 2: 50 -> 120 bar
Compressor stage2 = new Compressor("K-100B", intercooler.getOutletStream());
stage2.setOutletPressure(120.0, "bara");
stage2.setPolytropicEfficiency(0.78);
process.add(stage2);

// Aftercooler
Cooler aftercooler = new Cooler("E-101", stage2.getOutletStream());
aftercooler.setOutTemperature(40.0, "C");
process.add(aftercooler);

process.run();

// Total power
double totalPower = stage1.getPower("kW") + stage2.getPower("kW");
System.out.println("Total compression power: " + totalPower + " kW");
```

### Optimal Pressure Ratio

For minimum work with equal stage ratios:

$$r_{stage} = \left(\frac{P_{out}}{P_{in}}\right)^{1/n}$$

```java
double overallRatio = 120.0 / 20.0;  // 6:1
int numStages = 2;
double stageRatio = Math.pow(overallRatio, 1.0 / numStages);  // √6 ≈ 2.45
```

---

## Antisurge Control

```java
// Recycle valve for antisurge
Splitter recycle = new Splitter("Antisurge Recycle", stage2.getOutletStream());
recycle.setSplitFactors(new double[]{0.9, 0.1});  // 10% recycle

// Mix with inlet
Mixer mixer = new Mixer("Inlet Mixer");
mixer.addStream(inletStream);
mixer.addStream(recycle.getSplitStream(1));
```

---

## Power Calculation Details

### Real Gas Effects

```java
// Account for compressibility
double Z1 = compressor.getInletStream().getZ();
double Z2 = compressor.getOutletStream().getZ();
double Zavg = (Z1 + Z2) / 2;
```

### Mechanical Efficiency

```java
// Include mechanical losses
compressor.setMechanicalEfficiency(0.98);
double shaftPower = compressor.getShaftPower("kW");
double gasHorsepower = compressor.getGasHorsepower("hp");
```

---

## Example: Export Gas Compression

```java
// Export gas at 100 MSm³/day
SystemInterface gas = new SystemSrkEos(288.15, 30.0);
gas.addComponent("methane", 0.92);
gas.addComponent("ethane", 0.04);
gas.addComponent("propane", 0.02);
gas.addComponent("CO2", 0.01);
gas.addComponent("nitrogen", 0.01);
gas.setMixingRule("classic");

Stream inlet = new Stream("Inlet Gas", gas);
inlet.setFlowRate(100.0, "MSm3/day");
inlet.setTemperature(30.0, "C");
inlet.setPressure(30.0, "bara");

ProcessSystem process = new ProcessSystem();
process.add(inlet);

// 3-stage compression to 200 bar
double[] stagePressures = {55, 105, 200};

Stream currentStream = inlet;
for (int i = 0; i < 3; i++) {
    Compressor comp = new Compressor("K-10" + (i+1), currentStream);
    comp.setOutletPressure(stagePressures[i], "bara");
    comp.setPolytropicEfficiency(0.78);
    comp.setUsePolytropicCalc(true);
    process.add(comp);

    Cooler cooler = new Cooler("E-10" + (i+1), comp.getOutletStream());
    cooler.setOutTemperature(40.0, "C");
    process.add(cooler);

    currentStream = cooler.getOutletStream();
}

process.run();

// Report
System.out.println("\n=== Compression Summary ===");
double totalPower = 0;
for (int i = 1; i <= 3; i++) {
    Compressor c = (Compressor) process.getUnit("K-10" + i);
    totalPower += c.getPower("MW");
    System.out.printf("Stage %d: %.2f bar -> %.2f bar, %.2f MW%n",
        i, c.getInletStream().getPressure("bara"),
        c.getOutletStream().getPressure("bara"),
        c.getPower("MW"));
}
System.out.println("Total power: " + totalPower + " MW");
```

---

## Automatic Curve Generation

When manufacturer performance data is not available, NeqSim can automatically generate realistic compressor curves using predefined templates.

### Quick Start

```java
// 1. Create and run compressor to establish design point
Compressor comp = new Compressor("K-100", inletStream);
comp.setOutletPressure(100.0, "bara");
comp.setPolytropicEfficiency(0.78);
comp.setSpeed(10000);
comp.run();

// 2. Generate curves from template
CompressorChartGenerator generator = new CompressorChartGenerator(comp);
CompressorChartInterface chart = generator.generateFromTemplate("PIPELINE", 5);

// 3. Apply and use
comp.setCompressorChart(chart);
comp.run();
```

### Available Templates

| Category | Templates |
|----------|-----------|
| **Basic** | `CENTRIFUGAL_STANDARD`, `CENTRIFUGAL_HIGH_FLOW`, `CENTRIFUGAL_HIGH_HEAD` |
| **Application** | `PIPELINE`, `EXPORT`, `INJECTION`, `GAS_LIFT`, `REFRIGERATION`, `BOOSTER` |
| **Type** | `SINGLE_STAGE`, `MULTISTAGE_INLINE`, `INTEGRALLY_GEARED`, `OVERHUNG` |

### Template Selection

| Use Case | Recommended Template |
|----------|---------------------|
| Gas transmission | `PIPELINE` |
| Offshore export | `EXPORT` |
| Gas injection/EOR | `INJECTION` |
| Artificial lift | `GAS_LIFT` |
| LNG/refrigeration | `REFRIGERATION` |
| General purpose | `CENTRIFUGAL_STANDARD` |

> **📖 Detailed Documentation:** See [Compressor Curves - Automatic Generation](compressor_curves.md#automatic-curve-generation)
> for complete API reference, advanced corrections, and examples.

---

## Compressor Fouling and Washing

NeqSim includes `CompressorWashing` for tracking compressor fouling, estimating performance loss, and recording online or offline washing events. The model is in `neqsim.process.equipment.compressor` and is covered by `CompressorWashingTest`.

The class tracks accumulated `currentFoulingFactor` on a 0 to 1 scale, `hoursSinceLastWash`, `totalOperatingHours`, and a wash-event history. The default `maxAllowableFouling` is 0.15; washing is recommended above half of that threshold and critical above the full threshold. The model also accounts for `environmentalSeverity` and `inletFilterEfficiency` when `updateFouling(double operatingHours)` is called.

Supported fouling mechanisms are represented by `CompressorWashing.FoulingType`:

| Fouling Type | Relative Behavior |
|--------------|-------------------|
| `SALT` | Highest built-in fouling rate; high washability |
| `HYDROCARBON` | Oil mist and heavy hydrocarbon deposits |
| `PARTICULATE` | Dust and airborne solids |
| `CORROSION` | Lower fouling rate but lower washability |
| `BIOLOGICAL` | Low-rate growth under wet conditions |

Supported washing methods are represented by `CompressorWashing.WashingMethod`:

| Method | Recovery Effectiveness | Downtime | Online |
|--------|------------------------|----------|--------|
| `ONLINE_WET` | 40% of washable fouling | 0 h | Yes |
| `OFFLINE_SOAK` | 85% of washable fouling | 4 h | No |
| `CRANK_WASH` | 95% of washable fouling | 12 h | No |
| `CHEMICAL_CLEAN` | 98% of washable fouling | 24 h | No |
| `DRY_ICE_BLAST` | 92% of washable fouling | 8 h | No |

Performance impact is exposed through deterministic correction methods:

| Method | Meaning |
|--------|---------|
| `getHeadLossFactor()` | Returns `currentFoulingFactor^2 * 0.20`, capped by the 0 to 1 fouling state |
| `getEfficiencyDegradation()` | Returns `currentFoulingFactor * 0.10` |
| `getCorrectedHead(cleanHead)` | Applies the head-loss factor to clean polytropic head |
| `getCorrectedEfficiency(cleanEfficiency)` | Applies the efficiency degradation factor |
| `estimateWashInterval(maxHeadLoss)` | Estimates operating hours to a target head-loss limit |
| `estimateWaterConsumption(method)` | Estimates wash-water demand by washing method |
| `estimateAnnualProductionLoss(rate, fouling, hours)` | Estimates production impact from average fouling |

`Compressor` itself also has `setFoulingFactor(double)` and `getFoulingFactor()` for applying a direct head reduction in compressor calculations. Use `CompressorWashing` when the task needs fouling growth, wash-event tracking, recovery effectiveness, wash intervals, or washing consumables; use the compressor fouling factor when the task only needs a direct performance derate.

---

## Compressor Driver

NeqSim supports detailed modeling of compressor drivers including electric motors, gas turbines, and variable frequency drives (VFDs). The driver model includes power limits, efficiency curves, and **speed-dependent maximum power**.

### Overview

**Location:** `neqsim.process.equipment.compressor.CompressorDriver`

**Driver Types:**
- `ELECTRIC_MOTOR` - Fixed speed electric motor
- `VFD_MOTOR` - Variable frequency drive motor
- `GAS_TURBINE` - Gas turbine (with temperature derating)
- `STEAM_TURBINE` - Steam turbine driver
- `RECIPROCATING_ENGINE` - Reciprocating gas/diesel engine

### Basic Usage

```java
import neqsim.process.equipment.compressor.CompressorDriver;
import neqsim.process.equipment.compressor.DriverType;

// Create driver with type and rated power
CompressorDriver driver = new CompressorDriver(DriverType.VFD_MOTOR, 5000.0);
driver.setRatedSpeed(5000.0);  // RPM
driver.setMaxSpeed(6000.0);    // RPM
driver.setMinSpeed(1000.0);    // RPM

// Attach to compressor
compressor.setDriver(driver);
```

### Speed-Dependent Maximum Power

A key feature is the ability to specify max power as a function of compressor speed. This is essential for accurate modeling of:

- **VFD motors** where torque is constant and power varies linearly with speed
- **Gas turbines** where power output depends on shaft speed
- **Reciprocating engines** with speed-dependent power limits

#### Power Curve Formula

The max power at a given speed is calculated as:

$$P_{max}(N) = P_{max,rated} \times \left( a + b \cdot \frac{N}{N_{rated}} + c \cdot \left(\frac{N}{N_{rated}}\right)^2 \right)$$

Where:
- $P_{max,rated}$ = Maximum power at rated conditions (kW)
- $N$ = Current speed (RPM)
- $N_{rated}$ = Rated speed (RPM)
- $a, b, c$ = Polynomial coefficients

#### Setting the Power Curve

```java
// Set max power curve coefficients: a, b, c
driver.setMaxPowerCurveCoefficients(a, b, c);

// Get max power at a specific speed
double maxPowerAtSpeed = driver.getMaxAvailablePowerAtSpeed(3000.0);

// Check if power can be delivered at speed
boolean canDeliver = driver.canDeliverPowerAtSpeed(4000.0, 3500.0);

// Get power margin at speed
double margin = driver.getPowerMarginAtSpeed(currentPower, speed);
```

#### Common Curve Coefficients

| Curve Type | a | b | c | Description |
|------------|---|---|---|-------------|
| Constant | 1.0 | 0.0 | 0.0 | Max power same at all speeds (default) |
| Linear (VFD motor) | 0.0 | 1.0 | 0.0 | Power proportional to speed |
| With base offset | 0.5 | 0.5 | 0.0 | 50% at zero speed, 100% at rated |
| Torque limited | 0.2 | 0.6 | 0.2 | Typical motor torque curve |

#### Example: VFD Motor with Linear Power Curve

```java
// VFD motor: constant torque, so power is proportional to speed
CompressorDriver vfdDriver = new CompressorDriver(DriverType.VFD_MOTOR, 5000.0);
vfdDriver.setRatedSpeed(5000.0);
vfdDriver.setMaxPower(5500.0);  // 110% overload capacity

// Linear power curve: P_max = maxPower × (N / N_rated)
vfdDriver.setMaxPowerCurveCoefficients(0.0, 1.0, 0.0);

// At rated speed (5000 RPM): max power = 5500 kW
double maxAtRated = vfdDriver.getMaxAvailablePowerAtSpeed(5000.0);  // 5500 kW

// At half speed (2500 RPM): max power = 2750 kW
double maxAtHalf = vfdDriver.getMaxAvailablePowerAtSpeed(2500.0);   // 2750 kW

// At 120% speed (6000 RPM): max power = 6600 kW
double maxAt120Pct = vfdDriver.getMaxAvailablePowerAtSpeed(6000.0); // 6600 kW
```

#### Example: Gas Turbine with Temperature Derating

```java
// Gas turbine with power curve AND temperature derating
CompressorDriver gtDriver = new CompressorDriver(DriverType.GAS_TURBINE, 10000.0);
gtDriver.setRatedSpeed(10000.0);
gtDriver.setMaxPower(11000.0);

// Set power curve (slight speed dependency)
gtDriver.setMaxPowerCurveCoefficients(0.1, 0.9, 0.0);

// Temperature derating: 0.5% power loss per K above ISO (15°C)
gtDriver.setTemperatureDerateFactor(0.005);

// Hot day at 30°C
gtDriver.setAmbientTemperature(303.15);  // K

// Combined effect: power curve × temperature derating
double maxPower = gtDriver.getMaxAvailablePowerAtSpeed(10000.0);
// = 11000 × 1.0 × (1 - 15×0.005) = 11000 × 0.925 = 10175 kW
```

#### Managing the Power Curve

```java
// Check if curve is enabled
boolean enabled = driver.isMaxPowerCurveEnabled();

// Temporarily disable curve (use constant max power)
driver.disableMaxPowerCurve();
double constantMax = driver.getMaxAvailablePowerAtSpeed(3000.0);  // Same as rated

// Re-enable curve
driver.enableMaxPowerCurve();

// Get current coefficients
double[] coeffs = driver.getMaxPowerCurveCoefficients();  // [a, b, c]
```

### Driver Power Checks During Operation

```java
// Check power limits during compressor operation
compressor.setDriver(driver);
compressor.run();

double requiredPower = compressor.getPower("kW");
double currentSpeed = compressor.getSpeed();

// Check if driver can deliver required power at current speed
if (driver.canDeliverPowerAtSpeed(requiredPower, currentSpeed)) {
    System.out.println("Operating within driver limits");
} else {
    double margin = driver.getPowerMarginAtSpeed(requiredPower, currentSpeed);
    System.out.println("Driver overloaded by " + (-margin) + " kW");
}
```

### VFD Efficiency Curve

For VFD motors, efficiency also varies with speed:

```java
// Set VFD efficiency curve: η = a + b×(N/N_rated) + c×(N/N_rated)²
driver.setVfdEfficiencyCoefficients(0.90, 0.05, -0.02);

// Get efficiency at current speed
double efficiency = driver.getEfficiencyAtSpeed(4000.0);
```

### Complete Example: Power-Limited Compressor

```java
// Create gas and inlet stream
SystemInterface gas = new SystemSrkEos(288.0, 30.0);
gas.addComponent("methane", 0.95);
gas.addComponent("ethane", 0.05);
gas.setMixingRule("classic");

Stream inlet = new Stream("inlet", gas);
inlet.setFlowRate(50000.0, "kg/hr");
inlet.run();

// Create compressor
Compressor comp = new Compressor("Export Compressor", inlet);
comp.setOutletPressure(100.0, "bara");
comp.setPolytropicEfficiency(0.78);
comp.setSpeed(8000);

// Create VFD driver with speed-dependent power limit
CompressorDriver driver = new CompressorDriver(DriverType.VFD_MOTOR, 8000.0);
driver.setRatedSpeed(10000.0);
driver.setMaxPower(8800.0);  // 110% overload
driver.setMinSpeed(3000.0);
driver.setMaxSpeed(11000.0);

// Linear power curve (constant torque)
driver.setMaxPowerCurveCoefficients(0.0, 1.0, 0.0);

comp.setDriver(driver);
comp.run();

// Report
System.out.println("=== Compressor Operation ===");
System.out.println("Speed: " + comp.getSpeed() + " RPM");
System.out.println("Power required: " + comp.getPower("kW") + " kW");
System.out.println();
System.out.println("=== Driver Limits ===");
double maxPowerAtSpeed = driver.getMaxAvailablePowerAtSpeed(comp.getSpeed());
System.out.println("Max power at speed: " + maxPowerAtSpeed + " kW");
System.out.println("Power margin: " + driver.getPowerMarginAtSpeed(comp.getPower("kW"), comp.getSpeed()) + " kW");
System.out.println("Can deliver: " + driver.canDeliverPowerAtSpeed(comp.getPower("kW"), comp.getSpeed()));
```

### Python Example

```python
from neqsim.process.equipment.compressor import CompressorDriver, DriverType

# Create VFD driver
driver = CompressorDriver(DriverType.VFD_MOTOR, 5000.0)  # 5000 kW rated
driver.setRatedSpeed(5000.0)
driver.setMaxPower(5500.0)

# Set linear power curve
driver.setMaxPowerCurveCoefficients(0.0, 1.0, 0.0)

# Check power at different speeds
for speed in [2500, 3750, 5000, 6000]:
    max_power = driver.getMaxAvailablePowerAtSpeed(speed)
    print(f"Speed {speed} RPM: Max power = {max_power:.0f} kW")
```

---

## Mechanical Losses and Seal Gas

For a balance piston or a process-side restriction, use the
[labyrinth seal leakage calculation](labyrinth_seal_leakage) with the actual
gas, operating radial clearance and cavity pressures. The mechanical-loss
estimate in `CompressorMechanicalLosses` does not solve tooth geometry.
A separate seal calculation leaves compressor mass flow and power unchanged.
Route an internal return explicitly when closing a process balance. Keep
primary face leakage, secondary vent gas and external seal supply separate.

`CompressorMechanicalLosses` gives screening estimates of bearing losses, lube oil demand and seal gas consumption. The formulas are not taken from API 617, API 692 or API 614. Use supplier data for design.

### Overview

The `CompressorMechanicalLosses` class models:

| Component | Basis | Description |
|-----------|-------|-------------|
| **Dry gas seals** | Power law through two published leakage values | Primary/secondary leakage, buffer gas, separation gas |
| **Bearings** | Petroff's formula for a laminar oil film | Radial and thrust bearing friction losses |
| **Lube oil system** | Heat balance | Oil flow requirement and cooler duty |

### Quick Start

```java
// Create and run compressor
Compressor compressor = new Compressor("K-100", inletStream);
compressor.setOutletPressure(100.0, "bara");
compressor.setSpeed(10000);
compressor.run();

// Initialize mechanical losses with shaft diameter (mm)
compressor.initMechanicalLosses(120.0);

// Get results
double sealGas = compressor.getSealGasConsumption();  // Nm³/hr total
double bearingLoss = compressor.getBearingLoss();     // kW
double mechEfficiency = compressor.getMechanicalEfficiency();  // 0-1

System.out.println("Seal gas consumption: " + sealGas + " Nm³/hr");
System.out.println("Bearing power loss: " + bearingLoss + " kW");
System.out.println("Mechanical efficiency: " + (mechEfficiency * 100) + "%");
```

### Seal Types

```java
CompressorMechanicalLosses losses = compressor.getMechanicalLosses();

// Available seal types
losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_TANDEM);  // Most common
losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_DOUBLE);  // Lower leakage
losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_SINGLE);  // Higher leakage
losses.setSealType(CompressorMechanicalLosses.SealType.LABYRINTH);       // Non-contacting
losses.setSealType(CompressorMechanicalLosses.SealType.OIL_FILM);        // Legacy
```

### Seal Gas Flows

The primary leakage is driven by the pressure at the seal minus the vent pressure. Both ends of a compressor are normally connected to suction pressure, so suction pressure is the default. The discharge pressure has no direct effect.

$$
Q = 2.4 \cdot \frac{D}{101.6} \left(\frac{\Delta p}{41.4}\right)^{1.2} \frac{0.0185}{\mu} \cdot \frac{294}{T} \cdot \frac{1}{Z} \cdot f
$$

$Q$ is in Nm³/hr per seal, $D$ is the shaft diameter in mm, $\Delta p$ is in bar, $\mu$ is the gas viscosity in cP, and $T$ is in K. The factor $f$ is 1 for a tandem, 1.5 for a single, 0.75 for a double and 10 for a labyrinth seal; these ratios are rough. The level and the exponent come from two values for air in [Pennink, 1985](https://oaktrust.library.tamu.edu/bitstreams/0dc7f8ed-74db-4cb4-9a94-dfed377a3a3e/download): 1.5 scfm for a 4 inch shaft and 600 psi, and 0.2 scfm for a 2 inch shaft and 200 psi. The exponent assumes that leakage is proportional to shaft diameter. A result above 100 bar is a long extrapolation and gives a warning.

| Flow Type | Description | Typical Range |
|-----------|-------------|---------------|
| **Primary Leakage** | Gas escaping past primary seal | 0.1-15 Nm³/hr per seal, rising with suction pressure |
| **Secondary Leakage** | Gas past secondary seal (tandem) | 10-30% of primary |
| **Buffer Gas** | Clean gas between seals | 2-10 Nm³/hr per seal |
| **Separation Gas** | N₂ to prevent oil mist ingress | 1-5 Nm³/hr per seal |

```java
// Individual seal gas flows
double primaryLeak = losses.calculatePrimarySealLeakage();    // Nm³/hr
double secondaryLeak = losses.calculateSecondarySealLeakage(); // Nm³/hr
double bufferGas = losses.calculateBufferGasFlow();           // Nm³/hr
double separationGas = losses.calculateSeparationGasFlow();   // Nm³/hr

// Total consumption
double total = losses.getTotalSealGasConsumption();  // Nm³/hr
```

### Bearing Types

```java
// Available bearing types
losses.setBearingType(CompressorMechanicalLosses.BearingType.TILTING_PAD);    // Standard
losses.setBearingType(CompressorMechanicalLosses.BearingType.PLAIN_SLEEVE);   // Higher loss
losses.setBearingType(CompressorMechanicalLosses.BearingType.MAGNETIC_ACTIVE); // Very low loss
losses.setBearingType(CompressorMechanicalLosses.BearingType.GAS_FOIL);       // Oil-free
```

### Bearing and Lube Oil Calculations

The loss of one radial bearing is the drag in the oil film between shaft and pads:

$$
P = k \cdot \mu \cdot U^2 \cdot \frac{\pi D L}{c}
$$

| Symbol | Meaning | Default |
|--------|---------|---------|
| $k$ | Part of the circumference covered by pads | 0.75 tilting pad, 1.0 plain sleeve |
| $\mu$ | Oil viscosity in the film | 18 cP (about ISO VG 32 at 50 °C), `setLubeOilViscosity` |
| $U$ | Surface speed of the shaft | from shaft diameter and speed |
| $L$ | Bearing length | half the shaft diameter, `setBearingLength` |
| $c$ | Clearance on the radius | 0.075 % of the shaft diameter, `setBearingRadialClearance` |

One thrust bearing is taken as 1.75 times one radial bearing. Magnetic and gas foil bearings use 1/8 and 1/4 of the tilting pad loss, which are rough ratios, and need no lube oil.

Total loss of two radial tilting pad bearings and one thrust bearing with default values:

| Shaft | Speed | Bearing loss | Efficiency at shaft power | Oil flow, 15 °C rise |
|-------|-------|--------------|---------------------------|----------------------|
| 60 mm | 15,000 rpm | 14.1 kW | 99.2 % at 1.7 MW | 33 L/min |
| 100 mm | 11,000 rpm | 35.2 kW | 99.5 % at 7.5 MW | 82 L/min |
| 150 mm | 9,000 rpm | 79.5 kW | 99.5 % at 17 MW | 185 L/min |
| 200 mm | 8,000 rpm | 148.9 kW | 99.6 % at 40 MW | 346 L/min |

With the real geometry and 15 cP the formula gives 13.9 kW for a [Miba catalogue example](https://www.miba.com/fileadmin/user_upload/Miba_Tilting_Pad_Journal_Bearings_Catalog.pdf) (12.3 kW, 60 mm, 28,650 rpm) and 12.9 kW for a bearing calculated by [Brockwell et al.](https://www.kingsbury.com/wp-content/uploads/pdf/39-Performance-Evaluation-of-LEG.pdf) (13.2 kW, 98 mm, 16,500 rpm). Expect an uncertainty of a factor of two with default geometry.

Results are not limited to a typical range. `getWarnings()` lists inputs outside the reasonable range: surface speed above 100 m/s, an oil film that is no longer laminar, a seal pressure difference above 100 bar, or a seal gas supply below the pressure at the seal.

```java
// Bearing losses
double radialLoss = losses.calculateRadialBearingLoss();  // kW
double thrustLoss = losses.calculateThrustBearingLoss();  // kW
double totalBearingLoss = losses.getTotalBearingLoss();   // kW

// Lube oil system
losses.setLubeOilInletTemp(40.0);   // °C
losses.setLubeOilOutletTemp(55.0);  // °C

double oilFlow = losses.calculateLubeOilFlowRate();       // L/min
double coolerDuty = losses.calculateLubeOilCoolerDuty();  // kW
```

### Configuration Options

```java
CompressorMechanicalLosses losses = compressor.initMechanicalLosses(100.0);

// Seal configuration
losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_TANDEM);
losses.setNumberOfSeals(2);  // Typically 2 for single-shaft
losses.setSealCavityPressure(52.0);      // bara, default is suction pressure
losses.setPrimaryVentPressure(1.5);      // bara, default is atmospheric pressure
losses.setSealGasSupplyPressure(55.0);   // bara, only used to check that it is above the pressure at the seal
losses.setSealGasViscosity(0.012);       // cP
losses.setSealGasSupplyTemperature(40.0);  // °C

// Bearing configuration
losses.setBearingType(CompressorMechanicalLosses.BearingType.TILTING_PAD);
losses.setNumberOfRadialBearings(2);
losses.setLubeOilViscosity(18.0);         // cP in the oil film
losses.setBearingLength(50.0);            // mm
losses.setBearingRadialClearance(0.075);  // mm on the radius

// Compressor updates operating conditions automatically
compressor.updateMechanicalLosses();
```

### Complete Example

```java
// Natural gas compressor with mechanical losses
SystemInterface gas = new SystemSrkEos(298.0, 50.0);
gas.addComponent("methane", 0.9);
gas.addComponent("ethane", 0.1);
gas.setMixingRule("classic");

Stream inlet = new Stream("inlet", gas);
inlet.setFlowRate(100000.0, "kg/hr");
inlet.run();

// Create and configure compressor
Compressor comp = new Compressor("HP Compressor", inlet);
comp.setOutletPressure(150.0, "bara");
comp.setPolytropicEfficiency(0.78);
comp.setSpeed(12000);
comp.run();

// Configure mechanical losses
CompressorMechanicalLosses losses = comp.initMechanicalLosses(120.0);
losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_TANDEM);
losses.setBearingType(CompressorMechanicalLosses.BearingType.TILTING_PAD);

// Print summary
System.out.println("=== Compressor Results ===");
System.out.println("Power: " + comp.getPower("kW") + " kW");
System.out.println("Polytropic head: " + comp.getPolytropicHead("kJ/kg") + " kJ/kg");
System.out.println();
System.out.println("=== Mechanical Losses ===");
System.out.println("Seal gas consumption: " + comp.getSealGasConsumption() + " Nm³/hr");
System.out.println("  - Primary leakage: " + losses.calculatePrimarySealLeakage() + " Nm³/hr");
System.out.println("  - Buffer gas: " + losses.calculateBufferGasFlow() + " Nm³/hr");
System.out.println("Bearing loss: " + comp.getBearingLoss() + " kW");
System.out.println("Mechanical efficiency: " + (comp.getMechanicalEfficiency() * 100) + "%");
System.out.println();
System.out.println("=== Lube Oil System ===");
System.out.println("Oil flow: " + losses.calculateLubeOilFlowRate() + " L/min");
System.out.println("Cooler duty: " + losses.calculateLubeOilCoolerDuty() + " kW");
```

Result: 4,557 kW gas power, 72.3 kW bearing loss, 98.4 % mechanical efficiency and 22.2 Nm³/hr seal gas, of which 8.8 Nm³/hr is buffer gas.

### Python Example

```python
from jpype import JImplements, JOverride
from neqsim.thermo import fluid
from neqsim.process import compressor, stream

# Create gas and stream
gas = fluid('srk')
gas.addComponent('methane', 0.9)
gas.addComponent('ethane', 0.1)
gas.setMixingRule('classic')

inlet = stream(gas)
inlet.setFlowRate(100000.0, 'kg/hr')
inlet.setTemperature(25.0, 'C')
inlet.setPressure(50.0, 'bara')
inlet.run()

# Create compressor
comp = compressor(inlet)
comp.setOutletPressure(150.0)
comp.setPolytropicEfficiency(0.78)
comp.setSpeed(12000)
comp.run()

# Initialize mechanical losses (120mm shaft)
losses = comp.initMechanicalLosses(120.0)
losses.setSealType(losses.SealType.DRY_GAS_TANDEM)

# Get results
print(f"Seal gas consumption: {comp.getSealGasConsumption():.2f} Nm³/hr")
print(f"Bearing power loss: {comp.getBearingLoss():.2f} kW")
print(f"Mechanical efficiency: {comp.getMechanicalEfficiency()*100:.1f}%")
```

---

## Related Documentation

- [Compressor Curves](compressor_curves.md) - Detailed curve documentation, templates, and MW correction
- [Compressor Anti-Surge and Coordinated Control](compressor_antisurge_control.md) - Surge protection and coordinated control
- [CompressorShaft (multiple bodies on one shaft)](compressor_shaft.md) - Common-speed multi-body strings on a single driver
- [Process Package](../) - Package overview
- [Expanders](expanders.md) - Expansion equipment
- [Pumps](pumps.md) - Liquid compression

## Algebraic minimum-flow spill

`MinimumFlowSpill` is a steady-state assembly for a prescribed minimum compressor
suction flow. It avoids a numerical `Recycle` loop when the return is assumed to
have the feed composition and is cooled back to feed suction temperature and pressure.
The gross suction is the larger of the minimum flow and net feed; the external
forward discharge keeps the net feed flow. Internal spill is not an external outlet.

Configure the internal compressor through `getCompressor()`. Add the assembly to
the process once; adding its internal compressor separately would execute it twice.
Capacity constraints delegate to that compressor and therefore use gross suction.
ProcessSystem power includes the gross compression work and cooler duty includes
the ideal spill heat rejection with the usual negative cooling sign.

```java
SystemSrkEos fluid = new SystemSrkEos(303.15, 10.0);
fluid.addComponent("methane", 0.9);
fluid.addComponent("ethane", 0.1);
fluid.setMixingRule("classic");
Stream feed = new Stream("feed", fluid);
feed.setFlowRate(0.2, "kg/sec");
feed.run();
MinimumFlowSpill spill = new MinimumFlowSpill("LP compressor", feed);
spill.setMinimumInletFlow(10.0, "kg/sec");
spill.getCompressor().setOutletPressure(30.0);
spill.getCompressor().setIsentropicEfficiency(0.75);
ProcessSystem process = new ProcessSystem("compression");
process.add(feed);
process.add(spill);
boolean converged = process.runUntilConverged(3);
```

Imports are `neqsim.thermo.system.SystemSrkEos`,
`neqsim.process.equipment.stream.Stream`,
`neqsim.process.equipment.compressor.MinimumFlowSpill`, and
`neqsim.process.processmodel.ProcessSystem`. This example is executed by
`MinimumFlowSpillTest.spillClosesMassAndEnergyWithoutRecycle`.
It produces 10 kg/s gross suction, 9.8 kg/s internal spill and 0.2 kg/s forward flow.

| API | Basis |
| --- | --- |
| `setMinimumInletFlow(value, unit)` | Imposed gross suction minimum; finite and non-negative |
| `getNetFlow(unit)` | Net feed at suction conditions |
| `getSpillFlow(unit)` | Circulation at suction conditions, including actual-volume units |
| `getOutletStream()` | Net discharge at compressor outlet conditions |
| `getSpillStream()` | Internal spill at discharge conditions, for inspection |
| `getPower(unit)` | Gross compressor power |
| `getSpillCoolingDuty(unit)` | Heat rejected to restore spill to suction state; W, kW or MW |

This fixed minimum is not a surge curve or a dynamic protection system. The
internal compressor's `AntiSurge` flow modification must be disabled. Use an
explicit recycle valve and cooler when condensation, separation, mixing
temperature, valve capacity or dynamic response must be solved. No asset data
or vendor qualification is implied by the synthetic example.
