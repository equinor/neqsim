---
title: "TwoFluidPipe Reporting and Validation"
description: "How to report long multiphase flowline results from TwoFluidPipe and compare them with traceable external data."
---

# TwoFluidPipe Reporting and Validation

This page describes how to extract engineering results from
`neqsim.process.equipment.pipeline.TwoFluidPipe` for long multiphase flowlines and how to compare
those results with external simulator or field data.

## Current reporting status

For pressure-wave calculations, the homogeneous acoustic closure uses frozen phase
composition and volume-additive compressibility:
$1/(\rho_m c_m^2)=\sum_i\alpha_i/(\rho_i c_i^2)$.
For homogeneous waves, the oil and water volumes determine the effective liquid
compliance. In a three-phase `TwoFluidPipe` cell, `getOilSoundSpeed()` and
`getWaterSoundSpeed()` give the frozen phase speeds in m/s when the EOS supplies both.
The phase momentum fluxes, explicit timestep and coupled pressure correction use these
individual speeds. `getLiquidSoundSpeed()` gives the bulk value at the cell's current
water cut. `ThermodynamicCoupling.updateSectionProperties()` refreshes both intrinsic
speeds and densities while preserving the section's transported water cut. This works
with a direct flash or a newly built flash table. Older serialized tables retain their
bulk liquid speed until rebuilt. A section configured with a single liquid speed uses that value for both phases.
The pure-phase limit recovers the remaining fluid's sound speed. This closure
does not by itself account for pipe-wall elasticity, cavitation, or slip-wave propagation.

Qualify different transients against different observables:

| Case | Comparison |
| --- | --- |
| Liquid-only rapid valve closure | Check probe arrival against distance divided by wave speed, and the initial pressure rise against $\rho c\lvert\Delta u\rvert$, before reflected waves arrive. Use an unchanged valve as a negative control. |
| Gas-liquid severe riser slugging | At constant feed and backpressure, compare measured inlet-pressure period and amplitude **and** outlet liquid production over repeated blockage, blowout and fallback cycles. A regime flag or one pressure spike is not validation. |
| Gas-oil-water surge | Compare integrated oil and water delivery separately, peak rates, receiver total level and interface level at several water cuts. Peak combined flow alone cannot size a receiver. |

For each comparison, report timestep and mesh sensitivity and mass-balance error.
Passing an acoustic-property or trapped-gas inventory test does not establish agreement
with a measured pressure trace or a measured slug cycle.

`TwoFluidPipe` exposes detailed profile and summary APIs. The convenience class
`neqsim.process.equipment.pipeline.twophasepipe.reporting.TwoFluidPipeReport` builds standard CSV,
text, JSON, event, and benchmark comparison outputs from those APIs.

The recommended production workflow is:

1. Build and run the `TwoFluidPipe` model.
2. Extract spatial profiles from the pipe, or call `TwoFluidPipeReport` helper methods.
3. Add summary metrics and flow-assurance indicators.
4. Export to CSV/JSON for plotting, review, or comparison.
5. If available, compare against traceable experimental, field, or external-simulator data using
   the benchmark harness. Keep model-to-model checks distinct from experimental validation.

## Static subcell depth and area diagnostic

`TwoFluidSection.getStratifiedLiquidLevel()` describes the circular segment inferred
from **cell-average** total liquid holdup. On inclined terrain that value need not
resolve the deepest part of a cell or its smallest gas cross-section.

For an explicitly assumed horizontal surface inside a straight cell, use
`section.getHydrostaticCellGeometry()` or
`new GeometryCalculator().calculateHydrostaticCell(holdup, diameter, length, inclination)`.
The immutable result exposes start/end and min/max normal depth (m), integrated
liquid volume (m3), horizontal interface and liquid-wall areas (m2), minimum gas
cross-section (m2), and relative volume residual. Length is pipe arclength;
inclination is in radians. The result integrates partial dry/full cross-sections,
rather than interpreting midpoint depth as a cell volume.

This query preserves the supplied total liquid volume and changes no solver state
or ordinary flow-closure geometry. Exactly empty/full cells have zero interfacial
area. Invalid inputs, near-vertical cells (cosine below 1e-8), overflow and
unresolvable trace volumes throw `IllegalArgumentException`; no inventory is repaired. The inclined
solver retains the positive leading-edge depth directly, avoiding cancellation between a long
cell's centre depth and slope range. The regression matrix resolves a `1e-30` holdup in a 416.67 m
cell while retaining the existing 3,060 public geometry references.

The horizontal-plane assumption is a **static geometric reference**. It is not a
reconstruction of an arbitrary moving, annular or dispersed interface, a gas-flow
capacity calculation, an oil/water-layer model, or an evaporation closure. Local
horizontal planes in neighboring cells need not have the same global elevation.
Do not use these areas for predictive transfer rates without qualifying that
physical assumption and the separate heat/mass-transfer model. Curved-pipe volume
Jacobian corrections, capillarity and wall roughness are excluded.

The new `HydrostaticCellGeometryTest` checks independent axial quadrature,
horizontal and signed-slope limits, partition consistency, positive trace volume,
exact absence/fullness, serialization and unchanged conservative/closure state.
Rich-gas geometry qualification is tracked in [#3298](https://github.com/equinor/neqsim/issues/3298),
with boundary/retention work in [#4674](https://github.com/equinor/neqsim/issues/4674)
and physical hydrocarbon rates in [#4675](https://github.com/equinor/neqsim/issues/4675).
These tests do not establish stable transient pools or predictive depletion times.
The [public static qualification inputs and independent generator](../../neqsim-process/src/test/resources/neqsim/process/pipeline/hydrostatic-cell/README.md)
retain 3060 cell references, fixed tolerances, provenance and mesh tables.

### Signed pressure moments at a stratified interface

For pressure-traction diagnostics, use the immutable result from
`GeometryCalculator.calculateStratifiedPressureMoments(depth, diameter)`. Its liquid/gas
moments are in m3 and signed about the interface; multiplying by phase density, gravity
and cosine of inclination gives the hydrostatic part of axial traction in N. The interface
pressure times phase area is separate. The returned areas are also the depth derivatives
of the corresponding moments. There is no transient solver call site or state mutation.
See the [model definition and qualification limits](../process/TWOFLUIDPIPE_MODEL#stratified-hydrostatic-pressure-moments)
and [executed integral/force record](../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/hydrostatic-pressure-moments/README.md).
These static identities do not establish liquid retention, pool levels or depletion times.

## Steady-state profile reporting

After `pipe.run()`, the following methods provide one value per pipe section:

| API | Unit | Description |
|-----|------|-------------|
| `getPositionProfile()` | m | Section midpoint positions |
| `getPressureProfile()` | Pa | Pressure profile |
| `getTemperatureProfile()` | K | Fluid temperature profile |
| `getTemperatureProfile("C")` | degC | Fluid temperature profile in Celsius |
| `getLiquidHoldupProfile()` | fraction | Total liquid holdup |
| `getWaterCutProfile()` | fraction | Water fraction of liquid |
| `getOilHoldupProfile()` | fraction | Oil holdup |
| `getWaterHoldupProfile()` | fraction | Water holdup |
| `getGasVelocityProfile()` | m/s | Gas velocity |
| `getGasDensityProfile()` | kg/m3 | In-situ gas density |
| `getLiquidVelocityProfile()` | m/s | Liquid velocity |
| `getOilVelocityProfile()` | m/s | Oil velocity when oil-water slip is active |
| `getWaterVelocityProfile()` | m/s | Water velocity when oil-water slip is active |
| `getOilWaterSlipProfile()` | m/s | Oil velocity minus water velocity |
| `getFlowRegimeProfile()` | enum | Gas-liquid flow regime by section |
| `getOilWaterFlowRegimeProfile()` | enum | Oil-water flow configuration by section |
| `getWaterWettingProfile()` | boolean | Water-wetting indicator for corrosion screening |
| `getWaterDropoutRiskProfile()` | boolean | Water dropout / accumulation risk |
| `getEntrainmentFractionProfile()` | fraction | Estimated liquid entrainment in annular/mist flow |
| `getEntrainedDropletDiameterProfile()` | m | Characteristic entrained droplet diameter |
| `getInclinedSectionGasCarryoverNumberProfile()` | dimensionless | Local uphill liquid-carryover screen; not a system stability criterion |
| `getInclinedSectionLiquidFallbackPotentialProfile()` | boolean | Local fallback flag from the carryover screen |
| `getSevereSluggingNumberProfile()` | dimensionless | Deprecated alias for the local carryover screen |
| `getSevereSlugPotentialProfile()` | boolean | Result flag from the most recent explicit flowline-riser evaluation |
| `getHeatTransferProfile()` | W/(m2 K) | Heat-transfer coefficient profile, when configured |
| `getSurfaceTemperatureProfile()` | K | Ambient/surface temperature profile, when configured |

With explicit cell-face elevations, `getOutletPressure()` returns the published outlet
face pressure in bara, as does `getOutletPressure("bara")`. The final element of
`getPressureProfile()` reports the last cell midpoint pressure in Pa. Use the outlet
pressure for the downstream connection and the profile for comparisons at cell locations.

Example Java extraction:

```java
org.apache.logging.log4j.Logger logger =
    org.apache.logging.log4j.LogManager.getLogger("TwoFluidPipeReporting");
pipe.run();

double[] x = pipe.getPositionProfile();
double[] pressurePa = pipe.getPressureProfile();
double[] temperatureC = pipe.getTemperatureProfile("C");
double[] liquidHoldup = pipe.getLiquidHoldupProfile();
double[] waterCut = pipe.getWaterCutProfile();
double[] gasVelocity = pipe.getGasVelocityProfile();
double[] liquidVelocity = pipe.getLiquidVelocityProfile();
PipeSection.FlowRegime[] regimes = pipe.getFlowRegimeProfile();
double[] entrainment = pipe.getEntrainmentFractionProfile();
double[] gasCarryoverNumber = pipe.getInclinedSectionGasCarryoverNumberProfile();
boolean[] localFallback = pipe.getInclinedSectionLiquidFallbackPotentialProfile();
boolean[] waterWetting = pipe.getWaterWettingProfile();

for (int i = 0; i < x.length; i++) {
  double pBara = pressurePa[i] * 1.0e-5;
  logger.info("{},{},{},{},{},{},{},{}",
      x[i], pBara, temperatureC[i], liquidHoldup[i], waterCut[i],
      gasVelocity[i], liquidVelocity[i], regimes[i]);
}
```

The same steady-state results can be exported directly:

```java
String profileCsv = TwoFluidPipeReport.toSteadyStateProfileCsv(pipe);
String summaryText = TwoFluidPipeReport.toSummaryText(pipe);
String summaryJson = TwoFluidPipeReport.toSummaryJson(pipe);
String eventsCsv = TwoFluidPipeReport.toSlugAndFlowAssuranceCsv(pipe);
```

The hydrate and wax results need `setHydrateFormationTemperature` and `setWaxAppearanceTemperature`. Without
them the summary text says `not assessed`, the event rows have no value, and the JSON has
`hydrateRiskAssessed` and `waxRiskAssessed` as `false` without a risk result.

## Transient reporting

A successful `runTransient(dt, id)` completes the requested interval to floating-point
precision. `getTime()`, `getSimulationTime()`, and the mass report's elapsed time count only
accepted substeps. `setMaximumTransientSubsteps(...)` limits attempted substeps; exhausting it
throws instead of increasing the CFL step or reporting an incomplete interval as successful. The
message then says `attempt limit reached`. After `configureSevereSlugging()` the default limit
follows the requested duration; see [resolved severe slugging](../process/TWOFLUIDPIPE_MODEL.md#resolved-severe-slugging-with-twofluidpipe).
An exception can leave an accepted partial interval: inspect the report and clock before
resuming. Rejected hydrodynamic trials restore cell pressure, density, conservative state,
configured oil-water closures and their last accepted diagnostics. Stiff source splitting must
preserve an invalid raw trial for rejection before primitive recovery can repair phase masses.
Raw negative phase mass or nonfinite state is rejected even when adaptive retry is disabled;
in that mode the call fails at the last accepted state. A stable step below clock resolution
reports that limitation separately from exhausting the attempt budget. The public integrator
CFL helpers also retain the stable upper bound when it is below the preferred minimum step.
This is substep recovery, not transactional rollback of an entire connected process.
`setCflNumber(...)` honors finite values strictly between zero and one, including values below
0.1 used for refinement studies. Invalid values throw rather than silently selecting another CFL.

For transient cases, call `runTransient(dt, id)` repeatedly and store a snapshot at the reporting
interval required by the study. Do not store every internal sub-step for long pipelines unless
high-frequency pressure waves or slug arrivals are being investigated.

```java
double dt = 1.0;
int reportEvery = 10;

for (int step = 0; step < 3600; step++) {
  pipe.runTransient(dt, UUID.randomUUID());

  if (step % reportEvery == 0) {
    double time = pipe.getSimulationTime();
    double[] x = pipe.getPositionProfile();
    double[] p = pipe.getPressureProfile();
    double[] hL = pipe.getLiquidHoldupProfile();
    // Write one row per position with this time stamp.
  }
}
```

### Peak pressure between reporting samples

A local pressure excursion can rise and decay inside one `runTransient(dt, id)` call. In a
shut-in riser, falling liquid can trap and compress a gas pocket at the riser base. One cell then
rings by several bar for less than a second. `getPressureProfile()` returns only the end state
of the call, so a peak taken from those samples records or misses the excursion depending on the
reporting interval. For pressure-protection, rating and allowable checks, use the interval envelope.
It holds the highest cell-centre pressure and inlet-face mechanical pressure over every
accepted internal substep of the latest call, starting from the state at its beginning. Rejected
trial substeps are excluded. A new steady `run()` clears the envelope.

```java
double[] rated = new double[pipe.getPressureProfile().length];
java.util.Arrays.fill(rated, Double.NEGATIVE_INFINITY);
for (int step = 0; step < 360; step++) {
  pipe.runTransient(0.25, UUID.randomUUID());
  if (!pipe.isLastIntervalPressureEnvelopeSubstepResolved()) {
    throw new IllegalStateException("Envelope omits internal substeps");
  }
  double[] peak = pipe.getLastIntervalPeakPressureProfile("bara");
  double[] when = pipe.getLastIntervalPeakPressureTimeProfile(); // simulation time, s
  for (int i = 0; i < peak.length; i++) {
    rated[i] = Math.max(rated[i], peak[i]);
  }
  double inletFace = pipe.getLastIntervalPeakInletFacePressure("bara");
}
```

The legacy and transactional routes are substep-resolved. The experimental unsplit route
exposes only its start and end states, and `isLastIntervalPressureEnvelopeSubstepResolved()`
returns false. Regression: `TwoFluidPipeIntervalPressureEnvelopeTest`.

The envelope removes the sampling dependence. It does not make an under-resolved excursion
converged. On the synthetic 5.4 km tie-back of
[the pressure-protection study](../../examples/production-decision/tieback-protection.md),
measured 2026-11-20 on master `b7269252`, the riser-base envelope after a blocked outlet with
HIPPS isolation varied as follows:

| Internal CFL | Outer step and mesh | LC2/riser envelope peak |
| --- | --- | --- |
| 0.5 (default) | 0.25 s, 60 cells | 78.92 bara |
| 0.5 (default) | 0.125 s, 60 cells | 72.91 bara |
| 0.5 (default) | 0.5 s, 60 cells | 71.03 bara |
| 0.5 (default) | 0.25 s, 120 cells | 78.89 bara |
| 0.25 | 0.25 s, 60 cells | 80.03 bara |
| 0.25 | 0.125 s, 60 cells | 80.04 bara |
| 0.25 | 0.25 s, 120 cells | 80.39 bara |
| 0.25 | 0.25 s, 240 cells | 80.99 bara |
| 0.125 | 0.25 s, 60 cells | 80.36 bara |

The outer step changes the internal substep because each call takes at least two substeps of
equal length. On that source revision, the CFL 0.5 envelope moved by up to 7.9 bar across outer
steps. At CFL 0.25 the 60-cell temporal refinements agreed within 0.33 bar and the last mesh
refinement changed the peak by 0.60 bar. A new source replay in
[#5249](https://github.com/equinor/neqsim/pull/5249) found both temporal and both spatial
comparisons above their pressure or timing limits. Use CFL 0.25 as the study starting point and
repeat the outer-step, CFL and two mesh refinements on the source revision under assessment.
At the fixed 5,000 m riser-base station, compare the pressure history and first pressure-rise time
across meshes. Retain the location and time of the separate zone-wide substep peak.

Recommended transient CSV columns:

```text
time_s,position_m,pressure_bara,temperature_C,liquid_holdup,water_cut,
gas_velocity_m_s,liquid_velocity_m_s,oil_velocity_m_s,water_velocity_m_s,
flow_regime,oil_water_flow_regime,water_wetting,water_dropout_risk,
entrainment_fraction,entrained_droplet_diameter_m,
inclined_section_gas_carryover_number,inclined_section_liquid_fallback_potential,
severe_slugging_number,severe_slug_potential
```

### Terrain low-point pool time series

`TwoFluidPipeReport.captureLowPointPools(pipe)` groups physical cells by strict internal terrain
minima. An exactly flat-bottom minimum uses its midpoint cell. Adjacent minima are divided at the
highest intervening ridge (the first cell wins an exact ridge tie), and the end basins extend to the
pipe boundaries. A horizontal or monotonic profile returns zero pools; the reporter does not impose
a pool location.

```java
List<TwoFluidPipeReport.LowPointPoolSnapshot> pools =
    TwoFluidPipeReport.newLowPointPoolSnapshotList();

pipe.runTransient(dt, UUID.randomUUID());
pools.add(TwoFluidPipeReport.captureLowPointPools(pipe));
TwoFluidPipeReport.writeLowPointPoolCsv(pools, Paths.get("low-point-pools.csv"));
```

Each row records the one-based pool identifier, zero-based low-point and inclusive basin cell
indices, terrain position/elevation, oil mass and volume, total liquid volume, static depth at the
low-point cell, maximum static depth in the basin, maximum absolute gas/oil speeds, and the latest
accepted hydrocarbon-transfer diagnostics.
The signed oil interphase rate is positive for condensation into oil and negative for evaporation.
Interface area, rate, heat scale and trace-fallback fields are `NaN`/`false` until an accepted
`HydrocarbonPoolTransfer` result exists. The depth is the opt-in volume-preserving horizontal-surface
diagnostic; inadmissible cell geometry fails explicitly rather than substituting an invented level.

Record the selected transfer-area assumption alongside these diagnostics. `forHydrostaticPool(...)`
uses a stationary horizontal surface in each cell; `forStratifiedFlow(...)` uses the flowing state's
local circular-stratified chord. The exported static depth remains a static diagnostic in both
cases. Its implied interface is therefore not the flowing transfer area. Subdivision of a uniform
state preserves the flowing closure's total area and integrated component rates; independent
stationary puddles are different physical states when cell length changes. Keep their numerical
receipts separate and do not infer static-pool convergence from a flowing-model result.

Capture is read-only and allocates defensive section/diagnostic snapshots only when called. Basin
membership is geometric, while inventory may be zero. Consequently this export can demonstrate
where computed inventory resides and distinguish drainage from interphase transfer, but it does not
by itself prove gravity retention, spatial convergence, physical interface area, or a predictive
evaporation/depletion time. Those claims still require full-cycle balances, mesh/time refinement,
nearby conditions and independent heat/area/transport qualification.

### Restart pressure-trace metrics

Use `TwoFluidPipeReport.analyzePressureTrace(timesSeconds, pressuresPa,
minimumReversalExcursionPa)` on a declared shutdown, valve-opening or refill event window. The
immutable result reports sampled pressure extrema and their times, peak-to-peak pressure, maximum
adjacent-sample pressure rate, total variation, excess variation above the absolute end-to-end
change, a dimensionless ringing ratio, and signed-increment reversal count. The caller supplies the
reversal gate in Pa so sensor resolution or numerical-noise policy is explicit.

```java
TwoFluidPipeReport.PressureTraceMetrics restart =
    TwoFluidPipeReport.analyzePressureTrace(sampleTimesSeconds, inletPressuresPa, 100.0);
System.out.printf(Locale.ROOT, "restart p2p=%.1f Pa, ringing=%.4f, reversals=%d%n",
    restart.getPeakToPeakPressurePa(), restart.getRingingRatio(),
    restart.getDirectionReversals());
```

The helper does not filter, interpolate, detrend or fit a dominant period. Report the sample
interval and event window with every result. A monotonic ramp has zero excess variation and zero
reversals; positive values identify a non-monotonic trace but do not by themselves establish a
physical restart surge band. That claim still requires conservation, mesh/time refinement, nearby
operating points and independent evidence.

When a closed inlet becomes a pressure-driven restart boundary, start the external ramp from
`pipe.getInletFacePressure("Pa")`. This is the accepted mechanical face traction, including any
hydrostatic half-cell head, rather than the adjacent cell-centre sample. Configure a distinct
restart reservoir with `setInletBoundaryFluid(...)` when its composition or temperature differs
from the connected inlet stream. Continue to record the cell-pressure trace unfiltered: matching
the face traction removes an artificial boundary-force step but does not guarantee a monotonic
interior response.

### Steady-to-transient handoff and empirical holdup tuning

With an explicit cell-face elevation profile, steady and legacy transient pressure marching
use the same two half-cell gradients between neighboring midpoints, including nonuniform
lengths and changing inclinations. In the coupled split solver with phase transfer
disabled, prescribed pressure acts on the external outlet face and the acoustic
correction recovers the last cell-centre pressure from its volume equation. With
outlet backflow disabled, explicit advection owns the nonnegative accepted outlet
phase transfers. With phase transfer enabled, the coupled split solver retains the
existing last-cell acoustic pressure constraint. This is the route exercised by the
rich-gas depressurization regression through first condensate appearance.

An explicit inlet face carries the prescribed stream or constant mass flow in
both the coupled split and legacy time integrators. Each Runge–Kutta stage then
sees the specified rate while the first physical cell retains its conservative
inventory.

Steady momentum calibration uses that same pressure traction. Calibrating against an
extrapolated pressure and then stepping against a prescribed pressure would introduce
an outlet acceleration with unchanged boundaries. When transient phase transfer is disabled,
the steady solve also retains the equilibrium inlet gas, oil and water mass rates along the
line. Local flashes update density and transport properties without silently repartitioning
the transported phase mass. Enabling phase transfer retains the equilibrium repartitioning
route and requires its conservative transient sources.

For explicitly enabled reversed outlet flow, the external thermodynamic donor supplies
advected phase mass, composition and enthalpy. Pressure traction uses the pipe-side phase
fractions, consistently with the phase-pressure source. Substituting a different donor's
fractions into that force creates an artificial momentum impulse at flow reversal,
especially when a phase in the pipe is absent or present only as a trace.

`setLiquidHoldupMultiplier(...)` changes the **steady** closure. It does not multiply the
holdup recovered from transient conserved phase masses. With unchanged startup boundaries, `setSteadyConsistentTransient(true)` balances
the initial momentum residual on the legacy route and on a converged coupled split
route with prescribed inlet flow, explicit outlet-face pressure, and the phase-transfer
and energy equations disabled. This momentum correction does not balance the complete
phase-mass or thermal operator.

Dispersed oil-water flow uses the detected continuous phase and the existing Hinze maximum
stable droplet diameter. Its interfacial area per pipe length is
`6 * pipeArea * dispersedHoldup / dropletDiameter`; stratified states retain the line-scale
interface. Using a pipe-scale interface for dispersed droplets underestimates exchange and
allows unphysical water reversal in a rising outlet.

The source-free synthetic 5.4 km gas-oil-water flowline/riser replay was run for 60 s with
unchanged 20 kg/s inlet flow and 56.40099362 bara outlet-face pressure. The table is numerical
verification, not experimental validation. Rates are the final accepted interval in kg/s;
inventory drift is the largest absolute gas/oil/water inventory change divided by that phase's
initial inventory.

| Cells | Reporting step (s) | Total outlet | Gas / oil / water outlet | Inlet face (bara) | Max phase inventory drift |
| ---: | ---: | ---: | --- | ---: | ---: |
| 60 | 0.25 | 20.491 | 4.081 / 13.165 / 3.246 | 69.521 | 0.068% |
| 60 | 0.125 | 20.490 | 4.080 / 13.164 / 3.246 | 69.521 | 0.068% |
| 120 | 0.25 | 20.381 | 4.050 / 12.961 / 3.369 | 69.528 | 0.049% |

All accepted outlet phase transfers remain nonnegative and each interval's phase ledger closes
to `1e-8 kg`. This qualifies the fixed-boundary, source-free handoff and the bounded choke-opening
regression on this synthetic fixture. It does not validate slug frequency, separator response,
phase-transfer kinetics, or field/commercial parity. The table was rerun on 2026-11-15 after the
gas-agitated oil-water mixing change below; the riser no longer starts with a stratified oil-water
slip, so the steady water inventory and inlet-face pressure are lower than in the earlier table.

### Production-choke step on the riser fixture

A pressure-coupled `ThrottlingValve` (80 bara upstream, calibrated to 20 kg/s at 65% opening) feeds
the same pipe, and every outer step returns the riser inlet-face pressure to the valve. The
opening is held or stepped at 10 s; outlet phase backflow stays disabled and no interphase
source is active. "Zero" means interval-averaged water outflow at or below `1e-8 kg/s`
(equinor/neqsim#5046).

| Case | Before: first / cumulative zero water outflow by 150 s | After: water outflow at 150 s (kg/s) | After: riser leg liquid change (kg) |
| --- | --- | ---: | ---: |
| 65% held, 60 cells, 0.25 s | none | 3.570 | -209 |
| 65% to 61%, 60 cells, 0.25 s | none | 2.044 | +168 |
| 65% to 58%, 60 cells, 0.25 s | 13.000 s / 15.250 s | 1.007 | +414 |
| 65% to 58%, 60 cells, 0.125 s | 12.750 s / 15.375 s | 1.006 | +414 |
| 65% to 58%, 120 cells, 0.25 s | 13.250 s / 28.000 s | 0.846 | +523 |

Two coupled defects caused the interruption; neither was physical liquid redistribution or the
outlet boundary:

1. The oil-water regime detector judged mixing by the bulk liquid velocity even in an annular
   riser. The choke step slowed the liquid below the Brauner dispersion velocity, the riser was
   reclassified from dispersed to stratified oil-water, and the oil-water interfacial area
   collapsed from droplet scale to a line interface.
2. The steady-consistency momentum correction (`setSteadyConsistentTransient(true)`, the default)
   stores a fixed per-phase force that holds the steady state. The steady split carried an oil-water
   slip ratio near 2.8 in the riser that the transient drag could not sustain, so the stored force
   pushed oil up by about 5.7 m/s2 and water by about 1.0 m/s2 per unit mass. Once the drag that
   balanced the difference collapsed, the stored force drove water back down at about -3 m/s against
   oil rising at +3.5 m/s.

Annular, churn, bubbly and mist cells now judge oil-water mixing by the total volumetric flux in both
the detector and the steady slip split (`TwoFluidSection.calcOilWaterMixingVelocity()`). Stratified
and slug cells keep the liquid velocity, so the horizontal three-phase in-situ water benchmark is
unchanged. The detector is re-run after the gas-liquid regime is classified when a cell changes
between gas-agitated and other regimes, so one evaluation does not mix two oil-water states. The
stored correction keeps only the combined liquid force once a cell's oil-water regime differs from
calibration. The mixing change is the fix: alone it removes every zero interval (58% step, 60
cells: 1.070 kg/s water at 150 s). The correction gate alone does not (first zero at 13.25 s,
78.75 s cumulative); it is a consistency guard. After the fix, all phases leave the riser through
150 s in every case. The stepped cases hold more liquid in the riser and the uphill mid-line legs as gas slows.
That is the physical holdup response; it lowers the liquid outflow transiently without stopping
it. `TwoFluidPipeThreePhaseChokeStepTest` and `OilWaterGasAgitatedMixingTest` cover the invariant.

For external-simulator comparisons, distinguish phase-fraction or PVT tuning from hydraulic
holdup tuning. Matching pressure with a holdup multiplier does not establish matching free-gas
and liquid mass flows, superficial velocities or slip. Audit the phase-flow split at common
pressure and temperature before attributing a transient discrepancy to the numerical solver.

Before interpreting a choke or reservoir-inflow response, run an unchanged-boundary interval
and check pressure, temperature, individual phase flows, inventory and the outlet-backflow
diagnostic. Exact finite-volume mass balance and completion of the requested simulation
time alone do not establish a physical steady-to-transient fixed point. A calibrated case
that still drifts or develops trapped outlet phases must remain unqualified; do not hide
that failure by repeatedly calling the steady solver or retuning to the resulting drift.

### Thermal-energy validation

The steady and transient property flashes initialize both caloric and transport properties
before publishing enthalpy or sound speed. Separate oil and aqueous enthalpies follow the
local flash rather than a stale bulk-liquid value. This matters when transferring a
nonuniform steady state to conservative total-energy recovery.

On the conservative-energy route, phase change relaxes each named component toward its
gas/oil/aqueous equilibrium partition. The source preserves each species total and has a
nonnegative source-only Euler endpoint for intervals no longer than the relaxation time.
Liquid-to-liquid dissolved-component exchange carries momentum directly from its actual
donor; an absent gas phase is not a momentum intermediary. This is an approximate relaxation
law, not qualified interfacial kinetics, and does not by itself qualify simultaneous
advection, pressure correction or a long-horizon liquid-rich transient.

The source-only `RichGasEquilibriumSourceQualificationTest` uses the public six-component
rich gas and a separately declared water extension at two nonunit cell lengths. Imposed
hot single-gas targets remove every liquid species over one relaxation interval, retaining
component mass and donor momentum without a total-energy source. A cyclic species exchange
checks nonzero donor momentum and kinetic dissipation even when each phase has zero net
mass source. These local algebraic limits do not exercise axial transport, EOS recovery,
stationary-pool heat supply or a physical evaporation timescale. They do not supersede
long-horizon rich-gas or reverse-boundary regressions.

For a closed-boundary thermal `runTransient(...)`, call
`getLastThermalEnergyBalanceReport()` to validate the same post-step sensible-energy model that
changed the fluid and wall temperatures. Its discrete balance is

$$\Delta E_f+\Delta E_w=E_{adv}+E_{JT}-E_{amb}$$

where positive $E_{adv}$ and $E_{JT}$ add energy and positive $E_{amb}$ removes energy. CLOSED
external faces contribute zero sensible advection, but internal face transport remains active. In
the multilayer model, the fluid and first wall layer use the same instantaneous heat rate; the
reported ambient loss is the last-layer flux from the same explicit update.

```java
pipe.setHeatTransferCoefficient(25.0); // W/(m2 K); the report is null when heat transfer is disabled
pipe.runTransient(0.001, UUID.randomUUID());
TwoFluidThermalEnergyBalanceReport thermal = pipe.getLastThermalEnergyBalanceReport();
boolean closes = thermal.isWithinTolerance(1.0e-5, 1.0e-10);
```

The report is `null` when heat transfer is disabled. It covers fluid sensible energy and simple-wall
or radial-layer storage. Strict domain-level closure applies only when both external mass boundaries
are CLOSED and phase transfer does not change material inventory. Open boundaries require explicit
boundary-enthalpy terms; phase-changing cases additionally require compositional and latent-energy
terms. In those cases this report is an internal post-step temperature-model diagnostic, not a full
domain energy audit. For a closed cooldown, also verify zero boundary mass/enthalpy transport,
monotonic all-cell cooling without ambient undershoot, repeatability, serialization/copy behavior,
both explicit and IMEX paths, and mesh/time-step refinement.

### Phase-transfer validation

When `setIncludeMassTransfer(true)` is enabled, validate gas, oil, and water separately rather than
checking total mass alone. Condensation is assigned from the equilibrium oil/aqueous mass split,
whereas evaporation is withdrawn from the actual donor inventories. The transfer-only requirements
are:

$$\Gamma_G+\Gamma_O+\Gamma_W=0$$

and, using donor velocity for transferred momentum,

$$S_{p,G}+S_{p,O}+S_{p,W}=0$$

Use `TwoFluidMassBalanceReport` to check `GAS`, `OIL`, `WATER`, `LIQUID`, and `TOTAL`. A useful
phase-transition test starts from a cell with no liquid seed, crosses the SRK/CPA dew point in both
directions, and sweeps at least three nearby temperatures on each side. Report the EOS, mixing rule,
composition, absolute pressure, temperature, relaxation time, time step, mesh, and phase inventories.
Repeat the run to verify deterministic behavior and compare a refined time step and mesh. Serialize a
condensed-state copy and require the original and copy to follow the same reheating trajectory. As a
negative control, repeat the cooldown with `setIncludeMassTransfer(false)` and require every phase
source and inventory change to remain zero even though the temperature crosses the dew point.

For an aqueous-first transition, the first condensation source must be water even though the
gas-only hydrodynamic water cut defaults to zero. For an oil-first transition, the water source must
remain zero. In a gas + oil + aqueous flash, the reported equilibrium liquid mass fractions must both
be included and sum to one. `FlashTable` and rigorous-flash runs should give the same phase identity;
use sufficiently fine tables near phase boundaries.

The default phase-resolved closure tracks bulk phase inventories. Optional component transport,
enabled with `setComponentTransportEnabled(true)` before initialization, also carries named
component inventories by phase and cell and exposes component-conservation reports. Its boundary
and phase-transfer limitations must be checked separately. Neither total-mass closure nor component
closure establishes commercial-simulator equivalence or experimental transient accuracy.

The `severe_slugging_number` header is retained as a deprecated duplicate for CSV compatibility.
It contains the local inclined-section gas-carryover number, not the explicit system stability
result. New consumers should use `inclined_section_gas_carryover_number`. Call
`evaluateSevereSluggingSystem(...)` before exporting if `severe_slug_potential` should contain
a system-level classification.

## Summary metrics

Use these methods for an executive summary or design report:

| API | Description |
|-----|-------------|
| `getInletPressure()` | Inlet pressure in bara |
| `getOutletPressure()` | Outlet pressure in bara |
| `getAverageLiquidHoldup()` | Volume-weighted average liquid holdup |
| `getDominantFlowRegime()` | Most frequent flow regime |
| `getAverageSuperficialGasVelocity()` | Average superficial gas velocity |
| `getAverageSuperficialLiquidVelocity()` | Average superficial liquid velocity |
| `getAverageMixtureDensity()` | Volume-weighted mixture density |
| `getMaxMixtureVelocity()` | Maximum mixture velocity |
| `getErosionalVelocity()` | API 14E erosional velocity |
| `getErosionalVelocityMargin(double)` | Maximum velocity divided by erosional velocity |
| `getFlowAnalysisSummary()` | Mid-pipe dimensionless flow summary |
| `getThermalSummary()` | Thermal model summary |
| `getSlugStatisticsSummary()` | Slug-tracking summary |
| `getHydrateRiskSections()` | Sections below configured hydrate temperature |
| `getWaxRiskSections()` | Sections below configured wax appearance temperature |

## Closure diagnostics

The two-fluid closure pass updates additional diagnostics that are useful for model review and
validation. Each value is available both on `TwoFluidSection` and as a top-level
`TwoFluidPipe` profile:

| Section API | Pipe profile API | Description |
|-------------|------------------|-------------|
| `getOilWaterFlowRegime()` | `getOilWaterFlowRegimeProfile()` | Oil-water flow configuration |
| `isWaterWetting()` | `getWaterWettingProfile()` | Water-wetting indicator for corrosion screening |
| `isWaterDropoutRisk()` | `getWaterDropoutRiskProfile()` | Water dropout / accumulation risk |
| `getEntrainmentFraction()` | `getEntrainmentFractionProfile()` | Estimated liquid entrainment fraction |
| `getEntrainedDropletDiameter()` | `getEntrainedDropletDiameterProfile()` | Entrained droplet diameter |
| `getInclinedSectionGasCarryoverNumber()` | `getInclinedSectionGasCarryoverNumberProfile()` | Local uphill liquid-carryover screen |
| `isInclinedSectionLiquidFallbackPotential()` | `getInclinedSectionLiquidFallbackPotentialProfile()` | Local fallback flag |
| `getSevereSluggingNumber()` | `getSevereSluggingNumberProfile()` | Deprecated aliases for the same local screen |
| `isSevereSlugPotential()` | `getSevereSlugPotentialProfile()` | Last explicit flowline-riser system result |

The steady-state and transient profile CSV exporters include these diagnostics. Boolean values are
written as `true` or `false`; a missing oil-water regime is written as an empty field.
The system-result profile is meaningful only after `evaluateSevereSluggingSystem(...)` and is
cleared when the next transient step changes the solved state.

## Benchmark comparison format

The validation harness reads external simulator or field data in this CSV format:

```csv
case,time_s,position_m,variable,value,abs_tolerance,rel_tolerance,source
```

Supported captured variables include:

```text
pressure_pa
pressure_bara
temperature_k
liquid_holdup
water_cut
oil_holdup
water_holdup
gas_velocity_m_s
liquid_velocity_m_s
oil_velocity_m_s
water_velocity_m_s
entrainment_fraction
entrained_droplet_diameter_m
inclined_section_gas_carryover_number
inclined_section_liquid_fallback_flag
severe_slugging_number
water_wetting_flag
water_dropout_risk_flag
severe_slug_potential_flag
```

`severe_slugging_number` is the deprecated benchmark key for
`inclined_section_gas_carryover_number`; it is retained only for existing comparison files.

Example use:

```java
Path reference = java.nio.file.Paths.get("reference_export.csv");
List<TwoFluidBenchmarkHarness.BenchmarkPoint> points =
    TwoFluidBenchmarkHarness.readCsv(reference);

TwoFluidBenchmarkHarness.Snapshot snapshot = TwoFluidBenchmarkHarness.capture(pipe);
TwoFluidBenchmarkHarness.Comparison comparison =
    TwoFluidBenchmarkHarness.compare(snapshot, points);

if (!comparison.isPassed()) {
  throw new AssertionError(comparison.failureSummary());
}
```

For transient comparisons, capture and pass a list of snapshots. The harness uses linear
interpolation in time and position for continuous profiles. Variables ending in `_flag` use
nearest-neighbour sampling so boolean diagnostics remain `0.0` or `1.0`. Intervals containing a
non-finite diagnostic sentinel also use the nearest endpoint instead of producing `NaN`.
Comparison results can be exported as CSV:

```java
String comparisonCsv = TwoFluidPipeReport.toComparisonCsv(comparison);
```

## Reporting recommendations for long flowlines

For long oil and gas flowlines, report at least:

- Geometry and discretization: length, diameter, roughness, elevation profile, number of sections,
  mesh refinement strategy.
- Boundary conditions: inlet stream, flow rate, outlet pressure, transient changes.
- Thermodynamics: fluid model, flash interval, mass-transfer relaxation time, heat-transfer setup.
- Pressure and temperature profiles.
- Liquid holdup, water cut, phase velocity, flow-regime, entrainment, wetting, and severe-slugging
  profiles.
- Slug statistics and terrain low-point liquid accumulation.
- Hydrate/wax/thermal risk sections if thresholds are configured.
- Erosional velocity margin and maximum mixture velocity.
- Benchmark comparison table with source, assumptions, uncertainty, mesh/timestep study, and failed
  as well as passed metrics when external data are available.

## Public severe-slugging evidence

`SevereSluggingBenchmarkHarness` reads the digitized public Tengesdal (2002) -3-degree velocity
map and reports a confusion matrix without forcing transition observations into a binary class.
Across 26 severe and 15 stable observations, the current Taitel system screen has 22 true
positives, 4 false negatives, 8 false positives, and 7 true negatives (70.7% accuracy). The 14
transition observations are reported separately as 6 predicted severe and 8 predicted stable.

`SevereSluggingExperimentalBenchmarkTest` contains active 180-second supporting trajectories
for the large-facility Test 3 geometry. Run the independent 600-second qualification with
`./mvnw -DexcludedTestGroups= -Dneqsim.tengesdal.sustained=true -Dtest=SevereSluggingSustainedQualificationTest test`.
It checks the full pressure range, typical completed-cycle swing, inlet-pressure period,
repeated liquid production, steady holdup, limiter flags and phase mass closure together.
The [model guide](../process/TWOFLUIDPIPE_MODEL.md) records the experimental comparison and its failed gates.

The liquid-production cycle detector uses the same feed-relative gates as the active test:
fallback at or below 75% of liquid feed, followed by recovery at or above 125%. It measures
intervals between recovered troughs and retains the ten-second secondary-minimum merge rule.
A single extreme signed outlet-flow sample therefore cannot move the detection threshold and
hide later cycles. Unrecovered fallback, isolated excursions, flat signals and low-flow ripples
without blowout do not establish a repeated cycle. The extrema, pressure, conservation and
solver-diagnostic checks remain separate; cycle detection does not excuse a reverse-flow spike
or a pressure-correction limit. Six fast synthetic detector controls cover the event measurement
without running the pipe. Sensitivity to tiny perturbations alone does not establish physical
chaos; numerical instability must first be excluded through mesh and timestep studies. The
active flow-map screen above does not time-march the pipe.

The opt-in coupled-pressure progress and long-horizon tests check numerical progress, residuals
and boundedness. They do not establish measured severe-slugging period, amplitude or outlet slug
distributions. Liquid-rich fixed-point and pressure-runaway acceptance tests also remain disabled.
The 600-second liquid-outlet/inventory acceptance case has been re-enabled after phase-force
corrections. This is a narrower result than steady-to-transient consistency: the separate
1800-second fixed-point test still exceeds its original 5% inventory-drift limit.

The coupled solver applies donor-bounded phase transfers and a common damping factor for pressure
corrections. The accepted correction fluxes also transport phase momentum using implicit upwind
velocities. This conservative mixing update remains bounded when a donor is almost emptied or
incoming mass supplies simultaneous through-flow. The pressure impulse uses the corrected phase
inventory, so an exhausted phase cannot retain finite momentum. These corrections are covered
by nonuniform-cell mass/momentum conservation and trace-phase velocity regressions.
Consistent phase-pressure assembly keeps advective momentum separate from pressure traction
and applies the surviving cell pressure gradient directly. This avoids cancelling large
face-pressure terms after adding a trace phase's much smaller momentum flux. The trace-phase
regression checks finite acceleration across a jump in holdup without an inventory floor.
Its positive numerical pressure bound is configurable in Pa and defaults to 1 Pa;
an atmospheric outlet is not an interior lower bound. The standalone solver retains the affine
sound-speed-based density response for compatibility. The coupled pipe defaults to a local
polytropic gas response, anchored in the supplied pressure, density and sound speed. It also
enables implicit face momentum interpolation to remove alternating cell-pressure modes.
An inadmissible correction returns nonconvergence; the same applied pressure increment must drive
density, mass flux and momentum. Convergence requires both cell-volume closure and the fixed
outlet-pressure residual to meet the configured relative tolerance. Reset and failed full steps
clear previous correction results and phase-transfer ledgers. Coarse and refined Tengesdal progress cases now complete their
five-second intervals under the original 24-iteration, 1e-7 volume and 1e-9 mass-residual gates.
Their assertions remain active and unchanged. This does not qualify measured severe-slugging
period or amplitude. General phase-transition dynamics require a qualified thermodynamic pressure
closure; the local polytropic approximation is not a full real-fluid energy/EOS solve.

The coupled IMEX predictor uses centered pressure flux to avoid retaining AUSM's explicit acoustic
velocity-diffusion timestep restriction. Standalone AUSM and the legacy pipe path keep their
original split. Analytical pressure-mode damping and a constant-gradient interpolation check do
not establish general nonuniform-grid gravity well-balancing or shock-capturing accuracy.

The experimental source is [Tengesdal's 2002 BSEE report](https://www.bsee.gov/sites/bsee.gov/files/tap-technical-assessment-program/397aa.pdf).

### Dynamic qualification scope

Numerical regression coverage includes phase-identity preservation at water-cut endpoints,
separate phase momenta, a stationary closed three-phase pressure check, accepted-time accounting,
slug merge inventory, and tracker geometry at cell midpoints. These checks address specific code
defects; they do not qualify a general operating envelope.

The legacy `SIMPLIFIED` and `LAGRANGIAN` modes remain empirical overlays. Their diagnostic inventory
accounting is separate from the Eulerian phase balance: removing a tracked slug does not inject
liquid into cells from which it was never withdrawn.

`setSlugTrackingMode(TwoFluidPipe.SlugTrackingMode.CONSERVATIVE_LAGRANGIAN)` selects predictive
liquid-continuity interface motion and conservative subcell slug/film reconstruction. It also
enables coupled pressure, interfacial pressure and adaptive stepping. For each partly occupied
cell, `SlugFilmCoupling` constructs body and film states whose weighted average equals all seven
stored conservative variables. Only the existing shared phase face flux moves physical inventory.
The tracker reads the accepted film state; geometry feeds the next face reconstruction. Oil and
water use independent donors when slip is enabled. Available phase mass, momentum and sensible
energy bound reconstruction; a marker cannot manufacture a high-holdup liquid body. Closed
boundaries constrain the external flux explicitly, and rejected steps cannot advance markers.
The timestep resolves both reconstructed velocities and phase-inventory draining: a body face
can have much greater liquid holdup than the cell average. Pressure-correction phase transfers
also enter accepted component and sensible-temperature face ledgers.

In this mode the Taylor-bubble closure supplies tail velocity and liquid continuity determines
front velocity and pickup/shedding. Empirical initiation and bubble-velocity closures remain.
Tracked phase mass/momentum/energy fields describe a partition of existing Eulerian inventory;
do not add them to pipe inventory. Legacy geometric outlet volumes remain marker diagnostics;
actual delivery is the accepted phase outlet-flux integral in `TwoFluidMassBalanceReport`.
The jump closure uses total liquid continuity; independently predictive selective oil/water
pickup still requires separate qualified closures.

Conservative interface velocities are evaluated for all markers before any marker moves, so
they use a common accepted geometry. Complete reverse exits at an open inlet remove markers
and are counted separately by `getTotalSlugsExitedAtInlet()` and `getTotalMassExitedAtInlet()`.
These are overlay diagnostics; they do not add or remove Eulerian phase inventory and do not
change downstream outlet-arrival statistics.

Register a fixed-position observation after initialization with
`SlugProbe probe = pipe.getLagrangianSlugTracker().addProbe(positionMetres)`.
`probe.drainEvents()` returns accepted front/tail passages with crossing time, direction, speed
and connected liquid-union length. Crossings are collected before merge/exit handling; endpoints
inside overlapping bodies are suppressed. Instantaneous birth and merge geometry do not invent
passages. The history is bounded, so inspect `getDroppedEventCount()` before treating it as
complete. This measures tracked marker geometry, not an independent Eulerian holdup detector.

`MohmmedSlugFlowBenchmark` reads all 75 tabulated observations from the CC BY 4.0
[Mohmmed et al. experimental dataset](https://doi.org/10.1016/j.dib.2017.11.026): 15 translation
speeds, 30 lengths and 30 frequencies. The fixture records original spreadsheet cells, missing
pointwise uncertainty, the conflicting upstream 54D/58D labels, and unspecified speed stations.
Comparison targets are fixed engineering tolerances, not measurement uncertainties. The separate
benchmark-tagged marker experiment advances geometry in prescribed flow and tests the
tail/translation closure under an explicit source-definition assumption. It does not validate
pipe pressure, film thickness, slug generation or independently measured three-phase dynamics.

`MohmmedTwoFluidPipeExperimentalBenchmarkTest` runs all 15 velocity operating points through the
actual coupled pipe and compares 42 observations: 15 speeds, 13 lengths and 14 frequencies.
The downstream probe is at 81D; upstream 54D/58D observations and three unmatched downstream
operating points are explicitly outside the simulated grid. The default 40-cell calculation uses
a five-second warm-up and ten-second observation window. `-Dneqsim.mohmmed.cells` and
`-Dneqsim.mohmmed.outerStep` are independent so a study can hold one axis fixed.
`-Dneqsim.mohmmed.pointIds` accepts exact comma-separated translation-velocity source-cell IDs for
a declared subset; every matching downstream 81D length/frequency observation is then retained
automatically. The result reports signed error, absolute error, mean absolute relative error, RMS
relative error, maximum error, missing predictions, conservation and boundary diagnostics. The
source has no pointwise uncertainty, so none of these errors is an uncertainty-normalized score.
Keep physical inputs, duration, random seed and targets fixed. Run deliberately with
`-DexcludedTestGroups= -Dtest=MohmmedTwoFluidPipeExperimentalBenchmarkTest`.
The log retains every failed/missing prediction, probe event and boundary limitation. A
numerically complete calculation is not necessarily a boundary-qualified experimental match.

An independent-axis screen on 2026-09-07 selected three low/middle/high public points
(`mmc2_sheet1_F5`, `mmc2_sheet1_F21`, and `mmc2_sheet1_F37`), giving nine exact measured
comparisons per run. The source-cell IDs correspond to $(j_G,j_L)$ = (1.047, 0.7),
(2.094, 0.86), and (2.792, 1.0) m/s. All runs used the same 15 s duration, 5 s warm-up,
seed 20260905 and fixed gates:

| Cells | Outer step (s) | Change from baseline | Passed | MARE | RMSRE | Maximum absolute relative error |
|---:|---:|---|---:|---:|---:|---:|
| 40 | 0.050 | baseline | 3/9 | 1.0402 | 1.5291 | 3.2147 |
| 80 | 0.050 | spatial only | 2/9 | 0.9970 | 1.3648 | 2.8869 |
| 40 | 0.025 | outer-step only | 1/9 | 1.6195 | 2.3100 | 5.3748 |
| 80 | 0.025 | combined interaction | 2/9 | 2.4082 | 3.8349 | 9.0574 |

All nine predictions were finite at each level. At baseline, all three cases completed with a
maximum accepted-step phase-mass residual of $1.65\times10^{-14}$ kg, but all three steady
initializations were unconverged and pressure-floor limited, and all three transient cases used
outlet-backflow clamping. Neither the error aggregates nor individual predictions approach a
stable refined limit. This is explicit failed experimental and numerical qualification, not a
model validation claim; it also supplies a bounded public reproducer for the separate
gas-oil-water/convergence stage.

The earlier 2026-09-05 joint refinement study met 11/42, 3/42 and 1/42 fixed targets at
40, 80 and 160 cells respectively; 15/15, 14/15 and 13/15 cases completed the
15-second interval. All cases reported pressure-floor-limited steady initialization
and outlet phase-backflow clamping. No length target passed at any level. The
study therefore failed experimental qualification and did not establish convergence.
The prescribed-flow marker experiment met 14/15 speed targets, but that narrower
result does not qualify the coupled pipe. These outcomes use one seed and joint
spatial/outer-step refinement; they do not isolate spatial or temporal error.
After the subsequent final code review, the unchanged 40-cell screen completed all
15 cases and met 5/42 targets (2/15 speeds, 0/13 lengths, 3/14 frequencies), with
the same reported boundary limitations. The controlled marker result remained
14/15. The review fixes therefore do not demonstrate improved measured accuracy;
the 80- and 160-cell levels have not been repeated on that revision.

The seven-equation explicit total-energy flux includes kinetic enthalpy, signed gravitational
work and wall heat. However, the coupled pressure corrector changes mass/momenta without a fully
coupled local enthalpy/pressure-work redistribution, and the separate sensible-temperature update
is not an inversion of conservative total energy. Exact reconstructed or closed global energy
budgets therefore do not establish general nonisothermal acoustic qualification.

Simplified outlet statistics count the first front crossing at the physical pipe end, with the
timestamp rounded to the accepted substep end. Lagrangian outlet statistics record completed tail
exits; their reported maximum length and arrival time refer only to those exit events. These are
different event definitions and should not be mixed in slug-frequency or arrival comparisons.

Before claiming dynamic qualification, require independent pressure, holdup, phase-flow and slug
data for single-phase transients, stratified flow, hydrodynamic and terrain slugging, shutdown and
restart, and three-phase water-cut changes. Report measured uncertainty and at least three mesh
and timestep levels, together with every failed or disabled acceptance gate. An `OLGA` API name
or a synthetic benchmark fixture is not evidence of parity with a commercial simulator.

## Gaps and planned improvements

The current API is adequate for engineering studies and benchmark development. A polished
industrial report workflow should still add:

- Plot templates for pressure, temperature, holdup, water cut, flow regime, and slug events.
- Direct import of additional third-party export formats where licensing allows it.


## Closed-wall pressure compatibility

An explicitly closed external face has zero advective mass and enthalpy flux.
Its pressure traction remains part of the momentum balance. The wall pressure
uses a local half-cell hydrostatic reconstruction from the sum of conservative
phase masses per length, divided by area. The inlet adds this signed head; the
outlet subtracts it. This is the same inertia used by the gravity source.
A horizontal wall retains exactly its adjacent cell pressure, including for a
nonuniform acoustic pressure profile; extrapolating the interior pressure slope
would change that zero-normal-gradient reflection condition.

A nonfinite or nonpositive reconstructed pressure is rejected rather than
floored. This mechanical rejection must propagate through the existing complete
interval rollback; it supplies no external donor or receiver through a closed
face. With different phase densities the wall condition balances total mixture
body force, not a fictitious static equilibrium of every phase.

`ClosedWallPressureCompatibilityTest` retains affine pure-gas/oil/water controls
on 1/12/24/48 cells with both slope signs, a horizontal acoustic cosine, exact
closed mass/energy flux and explicit inadmissible-head rejection. The fixed
hydrostatic acceleration tolerance is 1e-10 m/s2. The earlier asymmetric
cell-centre outlet traction fails the affine condition; linear extrapolation at
both closed faces instead changes the horizontal acoustic boundary response.

The interior operator separately reconstructs a common face pressure from both
adjacent conservative mixture inertias and signed half-cell heads. Its correction
is carried consistently by momentum traction, phase-pressure diagnostics and
signed `Q * deltaP` energy work. The 90-case analytical matrix spans flat,
affine and curved terrain, three density patterns, 12--192 cells and pure gas/oil;
all cases remain below `1e-10 m/s2` with exactly zero local mass and energy rates.
A separate 45-case pure-water extension passes the same gates.
Horizontal pressure flux and transactional rollback remain exact.

This is a numerical common-mixture-pressure qualification. Moving interfaces,
stationary multiphase pools with different phase densities, enriched phase
boundaries and physical evaporation remain separate gates under #3298, #4674 and
#4675. No seeded liquid or fitted force correction is applied to make a pool
stationary. See the [public analytical record](../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/hydrostatic-interior-pressure/README.md).

The [closed-wall reproduction record](../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/closed-wall-pressure/README.md) includes exact source provenance, analytical acceptance, all 12–192-cell operator data, and measured RHS cost with shared-runner limitations.
