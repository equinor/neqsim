---
title: Distillation Equipment
description: Documentation for distillation column equipment in NeqSim process simulation. Covers staged columns, solvers, formal specifications, specification homotopy, side draws, pumparounds, condenser and reboiler modes, hydraulics, shortcut initialization, tray efficiency, dynamic screening, and rate-based packed columns.
keywords: "distillation, column, tray, absorber, stripper, deethanizer, debutanizer, reboiler, condenser, reflux, side draw, pumparound, hydraulics, Murphree efficiency, shortcut distillation, rate-based packed column, NGL, inside-out solver, AUTO solver, automatic solver, specification homotopy, matrix inside-out, Naphtali-Sandholm, MESH residual, convergence diagnostics"
---

NeqSim's distillation package provides equilibrium-stage columns, shortcut design,
hydraulic rating, internal recycles, side products, and a separate rate-based packed
column model for absorption and stripping. The main implementation lives in
`neqsim.process.equipment.distillation`.

## Capability Map

| Area | Main APIs | Notes |
|------|-----------|-------|
| Rigorous staged columns | `DistillationColumn`, `SimpleTray`, `Condenser`, `Reboiler` | Equilibrium-stage MESH-style model with tray-by-tray flash calculations. |
| Solvers | `SolverType` | Direct, damped, inside-out, adaptive matrix inside-out, Wegstein, sum-rates, Newton temperature correction, Naphtali-Sandholm, MESH residual, and `AUTO` with candidate tracing. |
| Formal specifications | `ColumnSpecification`, convenience setters | Product purity, component recovery, reflux ratio, product flow rate, duty specifications, and staged specification homotopy for difficult product targets. |
| Side products | `setGasSideDrawFraction`, `setLiquidSideDrawFraction`, `addSideDrawFlowSpecification` | Side draws are external product streams and are included in outlet stream and mass-balance reporting. |
| Pumparounds | `addLiquidPumparound` | Internal liquid draw/return circuits solved as column tear variables. |
| Hardware modes | `CondenserMode`, `ReboilerMode` | Partial or total condenser, fixed liquid reflux split, equilibrium reboiler, and vapor boilup ratio mode. |
| Hydraulics and sizing | `calcColumnInternals`, `enableHydraulicPressureDropCoupling` | Rates tray or packing hydraulics and can couple total pressure drop back into the pressure profile. |
| Efficiency | `setMurphreeEfficiency`, `setMurphreeEfficiencies` | Column-wide and per-stage Murphree vapor efficiency correction. |
| Shortcut design | `ShortcutDistillationColumn`, `initializeFromShortcut` | Fenske-Underwood-Gilliland estimates and rigorous-column initialization. |
| Tray optimization | `findOptimalNumberOfTrays`, `findEconomicOptimalTrayConfiguration` | Searches tray count and feed tray, optionally with economic ranking. |
| Dynamics | `runTransient`, `DynamicColumnModel.EXPERIMENTAL_EULER` | Explicit-Euler holdup screening model. It is not a rigorous DAE dynamic column model. |
| Rate-based packed columns | `RateBasedPackedColumn` | Segment-based packed absorption/stripping with film mass transfer, heat transfer, packing hydraulics, and JSON diagnostics. |

## Tray Numbering

The `DistillationColumn` constructor is:

```java
DistillationColumn column = new DistillationColumn(name, simpleTrayCount, hasReboiler,
    hasCondenser);
```

The `simpleTrayCount` argument excludes the optional reboiler and condenser. Tray indices used by
`addFeedStream`, side draws, pumparounds, and per-stage efficiency are internal bottom-up stage
indices:

| Hardware | Internal index convention |
|----------|---------------------------|
| Reboiler present | Index `0` is the reboiler. |
| Simple trays | Above the reboiler, increasing upward. |
| Condenser present | Last internal index is the condenser. |

For example, `new DistillationColumn("T-100", 10, true, true)` creates 12 internal stages:
reboiler, 10 simple trays, and condenser.

## Basic Usage

```java
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.stream.StreamInterface;

DistillationColumn column = new DistillationColumn("Deethanizer", 10, true, true);
column.addFeedStream(feedStream, 5);
column.setTopPressure(25.0);
column.setBottomPressure(26.0);
column.setCondenserTemperature(273.15 - 10.0);
column.setReboilerTemperature(273.15 + 105.0);
column.setSolverType(DistillationColumn.SolverType.INSIDE_OUT);
column.run();

StreamInterface overhead = column.getGasOutStream();
StreamInterface bottoms = column.getLiquidOutStream();
```

Use `getInletStreams()` and `getOutletStreams()` for process-topology introspection. Outlet streams
include the terminal products plus any configured non-zero side-draw product streams.

## Builder Pattern

The fluent builder covers the common rigorous-column setup path. Use the constructor when only one
end of the column has hardware, because the builder currently exposes `withCondenserAndReboiler()`
as the hardware shortcut.

```java
import neqsim.process.equipment.distillation.ColumnSpecification;
import neqsim.process.equipment.distillation.DistillationColumn;

DistillationColumn column = DistillationColumn.builder("Deethanizer")
    .numberOfTrays(15)
    .withCondenserAndReboiler()
    .topPressure(25.0, "bara")
    .bottomPressure(26.0, "bara")
    .temperatureTolerance(1.0e-3)
    .massBalanceTolerance(1.0e-2)
    .maxIterations(100)
    .insideOut()
    .internalDiameter(2.5)
    .addFeedStream(feedStream, 8)
    .topProductPurity("ethane", 0.95)
    .bottomSpecification(new ColumnSpecification(
        ColumnSpecification.SpecificationType.PRODUCT_PURITY,
        ColumnSpecification.ProductLocation.BOTTOM, 0.98, "propane"))
    .build();
```

| Builder method | Description |
|----------------|-------------|
| `numberOfTrays(int)` | Number of simple trays, excluding condenser and reboiler. |
| `withCondenserAndReboiler()` | Adds both terminal hardware items. |
| `topPressure(double, String)`, `bottomPressure(double, String)`, `pressure(double, String)` | Sets endpoint pressures. |
| `temperatureTolerance(double)`, `massBalanceTolerance(double)`, `tolerance(double)` | Sets convergence tolerances. |
| `maxIterations(int)` | Sets requested solver iterations. |
| `dampedSubstitution()`, `insideOut()`, `autoSolver()` | Selects common solver strategies. |
| `relaxationFactor(double)` | Starting damping factor for damped substitution. |
| `internalDiameter(double)` | Internal diameter in metres. |
| `addFeedStream(StreamInterface, int)` | Adds a feed to an internal tray index. |
| `topProductPurity(String, double)` | Adds a top product purity specification. |
| `bottomSpecification(ColumnSpecification)` | Adds any bottom-end specification object. |
| `build()` | Creates the configured column. |

## Operating Specifications

Direct operating specifications are applied before the inner column solver runs.

```java
column.setTopPressure(25.0);
column.setBottomPressure(26.0);
column.setCondenserTemperature(263.15);
column.setReboilerTemperature(378.15);
column.setCondenserRefluxRatio(3.0);
column.getCondenser().setHeatInput(-5.0e6);
column.getReboiler().setHeatInput(6.0e6);
column.setReboilerBoilupRatio(2.5);
```

Product-quality and recovery targets use `ColumnSpecification`. Purity and recovery targets are
dimensionless fractions from `0` to `1`. Product-flow-rate targets and their absolute residuals use
the unit supplied to `setTopProductFlowRate` or `setBottomProductFlowRate`; common molar and mass
units such as `mol/hr` and `kg/hr` are supported by the product stream. Constructors that do not
supply a unit remain backward compatible and default product flow to `mol/hr`.

```java
column.setTopProductPurity("ethane", 0.95);
column.setBottomProductPurity("propane", 0.98);
column.setTopComponentRecovery("ethane", 0.99);
column.setBottomComponentRecovery("propane", 0.99);
column.setBottomProductFlowRate(1000.0, "kg/hr");

ColumnSpecification topFlow = new ColumnSpecification(
    ColumnSpecification.SpecificationType.PRODUCT_FLOW_RATE,
    ColumnSpecification.ProductLocation.TOP, 500.0, null, "kg/hr");
topFlow.setTolerance(1.0e-3); // kg/hr, matching the target
topFlow.setMaxIterations(30);
column.setTopSpecification(topFlow);
```

The selected unit is retained through specification homotopy, diagnostics, warm-state identity,
copying, and serialization. Feasibility screening compares each flow target with external feed flow
in the same unit. When both terminal flow targets use the same unit, their sum is screened as well.
Mixed-unit terminal targets on a column with an external side draw are evaluated during the solve
because their product compositions may differ. `getLastTopSpecificationResidual()` and
`getLastBottomSpecificationResidual()` report flow residuals in the corresponding target unit.

Without an external side draw, top and bottom product-flow targets are not two independent
specifications: steady-state total material balance fixes one terminal flow after the feed and the
other terminal flow are known. The run preflight and `validateSpecifications()` therefore reject
the pair even when its targets sum exactly to feed. Use one product-flow target and an independent
purity, component-recovery, duty, or reflux specification. For the same reason, top and bottom
recovery targets for the same component are dependent without an external side draw and are
rejected before iteration. Different-component recovery targets remain independent. When an
external side draw is active, paired terminal controls can be structurally independent; paired
recoveries for one component are still screened so their sum cannot exceed the feed-component
inventory. These checks intentionally prevent rank-deficient outer solves and leave any previously
accepted tray and product state untouched.

For iterative specifications, NeqSim wraps the selected inner solver in an outer adjustment loop and
uses condenser or reboiler temperature as the manipulated variable where possible. Product purity,
component recovery, and product-flow specifications can be staged with
`setSpecificationHomotopySteps(steps)`. Values above one ramp the effective target from the current
product value to the final user target, leaving the stored `ColumnSpecification` unchanged. When
`AUTO` is selected and an adjustable product specification is active, NeqSim uses three homotopy
stages by default unless the user has configured another stage count.

## Condenser and Reboiler Modes

```java
column.setCondenserMode(DistillationColumn.CondenserMode.PARTIAL);

column.setCondenserMode(DistillationColumn.CondenserMode.TOTAL);
column.setCondenserRefluxRatio(1.5); // required split equation for total condensation

column.setCondenserLiquidReflux(500.0, "kg/hr");
DistillationColumn.CondenserMode condenserMode = column.getCondenserMode();
column.clearCondenserRefluxRatio();

column.setReboilerMode(DistillationColumn.ReboilerMode.EQUILIBRIUM);
column.setReboilerVaporBoilupRatio(1.8);
DistillationColumn.ReboilerMode reboilerMode = column.getReboilerMode();
```

A total condenser requires an explicit reflux ratio so that the fully condensed liquid is divided
between reflux and distillate. Mode selection preserves an already configured ratio, so the ratio
and total-mode calls can be made in either order. An incomplete total-condenser declaration is an
error in `validateSpecifications()` and fails the run preflight before feed assignment or accepted
tray/product state can change. A failed total-condenser bubble-point calculation is also reported as
an exception instead of continuing with a stale thermodynamic state.

Ratio control and an adjustable endpoint product specification cannot be active at the same column
end. The ratio flash does not use the endpoint temperature that the purity, recovery, or product-flow
outer loop manipulates, so accepting both would create an ineffective control equation. Call
`clearCondenserRefluxRatio()` before using an adjustable top specification, or select
`ReboilerMode.EQUILIBRIUM` before using an adjustable bottom specification. Clearing a ratio
preserves unrelated product specifications. Specifications on a column end without the matching
condenser or reboiler are validation errors and fail during preflight.

`getConvergenceDiagnostics()` reports the configured condenser and reboiler modes plus whether
condenser ratio control is active. This makes retained/restarted models auditable before nearby-point
warm solves.

Direct terminal specification residuals are evaluated from the published streams: condenser
liquid reflux divided by distillate flow (L/D), or reboiler vapor return divided by bottoms
flow (V/B), minus the target. Duty residuals are the published duty minus the target in W.
An unavailable ratio reports `NaN` and prevents acceptance. Direct controls participate in
specification acceptance even though they do not need the outer temperature-specification loop.
Product reconciliation can change a terminal ratio; the MESH solver first attempts an isolated
simultaneous correction. If Newton is rejected and the ratio remains unsatisfied, a fresh isolated
candidate uses sequential tray sweeps from the retained state. These sweeps update terminal ratio
flashes and connected material flows together. Copied candidates preserve the current phase outlet
inventories and initialization identity. Recovery checks connected tray component balances before
publication, tries an isolated simultaneous correction from that state, and can further refine the
component closure if product reconciliation still changes the ratio. An initial checkpoint after
at most twenty sequential sweeps allows an earlier simultaneous correction; this intermediate
state is only a seed and cannot be adopted without passing the same physical gates. When a
simultaneous correction replaces the tray solution, its convergence report uses its own balance
and MESH residuals. The preceding sequential sweep's inventory-growth reading belongs to the
discarded state. If the correction fails, recovery continues with the full sequential convergence target. A provisional refinement
checks physical qualification before attempting the tightest component target. Pumparound returns
and draws are included on the inner control-volume basis while the outer tear is open; their
inventories cancel when the tear converges. Ratio-constrained Newton
recovery permits up to twenty fugacity sweeps per tray, stopping at the existing inner tolerance.
For pumparound-only MESH tears, subsequent iterations retain the tray state and connect newly created
returns to the receiving tray while preserving both its mixed fluid and cached phase outlets.
Newton recovery reconstructs phase flows before withdrawals rather
than rescaling the post-withdrawal outlets as a new feed. After the accepted return update, public
products, terminal duties and residuals are reconciled on the closed external-feed basis.
Sequential recovery must satisfy all physical convergence gates. A candidate that restores every
active gate can be accepted even if its trace-component MESH infinity norm increases within its
configured limit; otherwise the existing residual-improvement guard applies. Rejected candidates
leave the original column unchanged. Recovery retains the user's convergence settings and each
candidate's iteration limit. It does not guarantee
convergence of every crude-fractionation or sensitivity case; an unsolved column remains invalid
for product evaluation.

The simultaneous solver enforces partial-condenser `L - R D = 0` and reboiler
`V - B L = 0` instead of a fixed terminal duty equation. A terminal temperature supplied with an
active ratio is an initialization seed; the solved duty follows from the material-stream enthalpy
balance. Both full residual evaluation and finite-difference Jacobian evaluation use the same
boundary equations.

Standalone condenser and reboiler runs also calculate duty as the sum of published material
outlet enthalpy rates minus the material inlet enthalpy rates. This includes reflux, distillate,
bottoms and any separate liquid product or side draw. Duties are in W, positive for heat added
to the fluid and negative for heat removed. Flowing products receive caloric initialization
before the balance is evaluated; zero-flow phase templates contribute zero energy. This avoids
using stale residual enthalpy from the internal mixed fluid when a ratio reaches zero.
At zero reflux, the total condenser sends the entire condensed flow to distillate. The reflux
outlet retains a reference composition and carries exactly zero flow, enthalpy rate and entropy rate.

Naphtali-Sandholm solves each tray's implicit vapor-composition K-value equation for up to
30 forced-root fugacity sweeps, retaining the maximum log-K residual tolerance of $10^{-8}$.
The update uses vapor fugacity composition derivatives and a bounded Newton correction;
singular, nonfinite or oversized corrections retain the fixed-point direction. Nearby states
reuse the prior local derivatives as a predictor. The outer finite-difference Jacobian freezes
those derivative states together with its residual base, so perturbed columns cannot advance
one another's K-value estimate. Every prediction still receives a new EOS evaluation and the
same convergence check. Cold, retained and terminal-recovery evaluations use the same bound.

Sum-Rates checkpoints retain the K-values, phase flows, enthalpies and evaluated vapor-derivative
states with their temperatures and component inventories. Rejecting an initialization trial or
returning to the best Sum-Rates state restores that complete seed before recalculating its
thermodynamic properties. This prevents a rejected trial from changing the thermodynamic branch
used by the subsequent Newton solve, including on Java 17. Existing convergence gates remain active.

Liquid fugacity-only evaluations use `init(1)`. Vapor evaluations that supply composition and
temperature derivatives use `init(3)`, and separate enthalpy evaluations retain `init(2)`.
Exhausted inner iterations remain visible in the existing K-value telemetry. Published phase
outlets retain the solver's forced EOS root across later caloric initialization. Columns without
side draws retain the independent total vapor flow and its normalized composition, matching the
vapor enthalpy basis; side-draw inventories retain the solver's component-flow arrays. The convergence repair retains all material, energy and equilibrium acceptance
gates; it does not guarantee convergence of every column.

Accelerated
full-tray sweeps transfer liquid across every interface from condenser to reboiler,
including the rectifying section above a middle feed, and vapor across every interface
from reboiler to condenser.

Explicit standalone Naphtali-Sandholm retains its established initialization sequence. The isolated
sequential ratio correction preserves the current tray state instead of replacing it with a
bubble-point seed. Both paths retain the terminal specifications and physical acceptance gates.

Water-bearing tray flashes use the shared TP-flash stability, reciprocal-candidate and
phase-initialization paths. Distillation does not bypass those thermodynamic checks.
Inactive phase-search templates defer transport-property initialization until first access, so
water-rich recovery does not calculate unused viscosity and conductivity on every tray PH trial.
The finalized column still initializes physical properties for its active outlet phases.

Product normal-boiling-point distributions retain strictly increasing, representable cumulative
mole fractions. A positive trace too small to advance the cumulative fraction does not create a
duplicate support point; it still contributes to the mole-weighted mean. This handles highly
separated products without inventing a probability increment or rejecting a valid column result.

Terminal ratio flashes use the bracketed vapor-fraction temperature search. A vapor-only
condenser inlet can therefore cool into the two-phase region, and a liquid-only reboiler
inlet can heat into it. Terminal outlet caches are invalidated on every run so changes in
feed inventory are reflected in both returned phase streams.

`setReboilerVaporBoilupRatio(ratio)` configures the direct reboiler mode.
`setReboilerBoilupRatio(ratio)` also records the target as the bottom `REFLUX_RATIO`
specification. Terminal ratios supplied through either the column API or the condenser/reboiler
objects must be finite and non-negative. Invalid values fail before the active ratio, stored
specification, initialization flag, or accepted warm products are changed; invalid ratio state
retained by an older serialized model also fails before a terminal flash. A valid legacy boilup
setter call marks the column for reinitialization so the next nearby-point solve cannot reuse an
incompatible terminal state. After either route,
`setReboilerMode(DistillationColumn.ReboilerMode.EQUILIBRIUM)` clears the active reboiler ratio and
any stored bottom reflux-ratio specification, so a later run cannot silently restore the old
ratio. Bottom purity, recovery, product-flow, and duty specifications are preserved.

`setCondenserLiquidReflux(value, unit)` configures the `LIQUID_REFLUX_SPLIT` mode. Use it instead
of calling `setCondenserMode(LIQUID_REFLUX_SPLIT)` directly because the fixed reflux flow is
required. The split never creates condensate to satisfy an oversized request: it returns at most the
available liquid, preserves material and energy, and leaves the column unsolved when the normalized
fixed-reflux shortfall exceeds its acceptance tolerance. The requested, available, delivered, and residual values appear
in
`getConvergenceDiagnostics()`.

If the column rejects the tray state and installs guarded full-feed fallback products, the
condenser's separate liquid product from that rejected state is cleared. The fallback gas and
bottom streams already contain the complete feed inventory, so exposing the old liquid product
would double-count material. Fixed-reflux delivery diagnostics are invalidated in this state;
callers must check for `SolveStatus.FALLBACK_PRODUCTS` and must not treat it as a rigorous
fixed-reflux solution.

A fixed liquid-reflux flow and a top `REFLUX_RATIO` specification are mutually exclusive because
both control the condenser reflux split. Configuration rejects either setter order, and
`validateSpecifications()` plus the run preflight detect contradictory state retained by an older
serialized model or introduced through direct `Condenser` mutation. To recover, call
`setCondenserMode(DistillationColumn.CondenserMode.PARTIAL)` or
`setCondenserMode(DistillationColumn.CondenserMode.TOTAL)` to clear fixed-flow mode, or remove the
top reflux-ratio specification.

## Solver Options

| Solver type | Strategy | Typical use |
|-------------|----------|-------------|
| `DIRECT_SUBSTITUTION` | Classic tray-by-tray substitution, with Anderson mixing of the tray outlet states on cold solves. | Default for simple, well-posed columns; fastest choice for short reboiled columns. |
| `DAMPED_SUBSTITUTION` | Sequential substitution with an initial fixed relaxation factor. | Stiffer cases where direct substitution overshoots. |
| `INSIDE_OUT` | Inside-out style flow correction with K-value tracking and polishing. | General deethanizer/depropanizer and multi-feed work. |
| `MATRIX_INSIDE_OUT` | Adaptive matrix warm start plus rigorous inside-out polishing. | Larger hydrocarbon fractionators where matrix setup cost is justified. |
| `WEGSTEIN` | Accelerated successive substitution after warm-up. | Well-conditioned fixed-point problems. |
| `SUM_RATES` | Flow-corrected tearing method. Native for columns without a condenser; condenser configurations remain guarded to damped substitution. | Absorbers, reboiler-only strippers, and flow-sensitive columns. |
| `NEWTON` | Tray-temperature Newton accelerator. | Difficult temperature convergence. It is not full simultaneous MESH Newton. |
| `NAPHTALI_SANDHOLM` | Simultaneous Newton correction of all MESH equations with an analytic Jacobian, a scaled step and a line search. Returns to the coordinated sequential fallback when it stops making progress. | Columns with a condenser, a reboiler and a reflux or boilup ratio, where it is the fastest solver when it converges. |
| `MESH_RESIDUAL` | Inside-out initialization plus full residual auditing. | Material, equilibrium, summation, energy, product-draw, and spec residual checks. |
| `AUTO` | Runs a feasibility pre-screen and copy-based candidate probes. Fixed-specification reboiler-only strippers try native `SUM_RATES` first. Ideal-stage columns with condenser and reboiler try `NAPHTALI_SANDHOLM` and then `MESH_RESIDUAL`, and accept only a rigorously converged result. Everything else, and every rejected probe, goes to the relaxed damped base and guarded fallback ladder. | Columns with a condenser, a reboiler and a reflux ratio (see "Choosing a solver"), and uncertain cases where automatic selection and diagnostics are useful. |

### Choosing a solver

Measured on seven SRK light-hydrocarbon columns (deethanizers with 5, 10 and 20 trays, a
depropanizer and a debutanizer with condenser and reflux specification, a 7-tray demethanizer and a
15-tray condensate stabiliser). Every solver ran the nominal case and 21 cases with perturbed feed
temperature, pressure, reboiler temperature and composition. Times are single-threaded on a shared
2-core machine and are only comparable with each other.

| Solver | Nominal cases converged (of 7) | Failures in 21 perturbed runs | Time for the 21 runs |
|--------|--------------------------------|-------------------------------|----------------------|
| `NEWTON` | 7 | 0 | 59 s |
| `MATRIX_INSIDE_OUT` | 7 | 0 | 66 s |
| `INSIDE_OUT` | 7 | 0 | 134 s |
| `MESH_RESIDUAL` | 7 | 2 | 121 s |
| `NAPHTALI_SANDHOLM` | 6 | 1 | not comparable (the run was not timed alone) |
| `DIRECT_SUBSTITUTION` | 6 | 2 | 43 s |
| `DAMPED_SUBSTITUTION` | 6 | 2 | 42 s |
| `WEGSTEIN` | 6 | 2 | 48 s |
| `SUM_RATES` | 6 | 2 | 25 s |
| `AUTO` | 6 | 2 | 49 s |

Recommended set-up for scripted and agent-driven work on columns without a condenser, and on
columns specified by two terminal temperatures:

```java
column.setSolverType(DistillationColumn.SolverType.NEWTON);
column.run();
if (!column.solved()) {
  column.setSolverType(DistillationColumn.SolverType.MESH_RESIDUAL);
  column.run();
}
if (!column.solved()) {
  throw new IllegalStateException(column.getConvergenceDiagnostics());
}
DistillationColumn.SolveStatus status = column.getLastSolveStatus();
DistillationColumn.SolverType used = column.getLastSolverTypeUsed();
```

- `NEWTON` is the fastest solver that converged every nominal and perturbed case.
  `MATRIX_INSIDE_OUT` is equivalent within the noise of the measurement.
- `NEWTON`, like the other sequential-family solvers, can finish as `RECONCILED_PRODUCTS`. On the
  5-tray deethanizer its products then closed the feed to 0.014 %. Rerun with `MESH_RESIDUAL` when
  the status is not `RIGOROUS_CONVERGED` and the result feeds a material balance.
- `MESH_RESIDUAL` never returned a non-rigorous status: it either passes its residual gates or
  fails. That makes it the verification solver.
- The sequential solvers are the fastest choice for reboiled columns of ten trays or fewer
  (0.2 s and 0.7 s on the 5- and 10-tray deethanizers), and two to three times slower than
  `NEWTON` on the 20-tray column. None of them converged the nominal stabiliser.
- `NAPHTALI_SANDHOLM` was two to three times slower than `NEWTON` on reboiler-only columns of ten
  trays or more, where it ends in its sequential fallback. This still holds after the changes of
  2026-11-25 (20-tray deethanizer: 7.4 s against 3.1 s).
- `AUTO` failed the nominal stabiliser after 14 s, where `NEWTON` converged in 2.4 s.
- Product rates from different solver families agree to about 0.1-0.3 % at default tolerances,
  not better. Sequential substitution stops on the size of the sweep step, which is smaller than
  the distance to the solution by the factor $\lambda / (1 - \lambda)$ for a sweep contraction
  ratio $\lambda$ (about 0.99 on the deethanizers).

The measurements do not cover CPA or other associating fluids, absorbers without a reboiler, side
draws or pumparounds.

#### Columns with condenser, reboiler and reflux ratio

Use `AUTO` for an ideal-stage column with a condenser, a reboiler and a reflux or boilup ratio:

```java
column.setSolverType(DistillationColumn.SolverType.AUTO);
column.run();
if (!column.solved()) {
  throw new IllegalStateException(column.getConvergenceDiagnostics());
}
DistillationColumn.SolveStatus status = column.getLastSolveStatus();
DistillationColumn.SolverType used = column.getLastSolverTypeUsed();
String tried = column.getLastAutoSolverSummary();
```

Measured on 2026-11-25 on 108 SRK columns: three feeds (C3/nC4/nC5 at 10 bara, nC4/nC5/nC6 at
6 bara, an eight-component C1-C6 mixture at 25 bara), 6, 12, 20 and 30 trays, condenser reflux
ratio 0.8, 1.8 and 4.0, and the reboiler temperature at its base value and 8 K either side. Each
column was solved cold, once, single-threaded on a shared 2-core machine. "Before" is the code
without the analytic Jacobian, the new step control and the new `AUTO` route.

| Solver | Converged before | Converged now | Total time before | Total time now |
|--------|------------------|---------------|-------------------|----------------|
| `AUTO` | 103 | 108 | 1414 s | 115 s |
| `MESH_RESIDUAL` | 105 | 108 | 361 s | 285 s |
| `NAPHTALI_SANDHOLM` | 42 | 63 | 527 s | 375 s |

- `AUTO` now tries `NAPHTALI_SANDHOLM` and then `MESH_RESIDUAL` on copies. Both probes require
  `RIGOROUS_CONVERGED`. If both fail, the usual AUTO ladder runs with its own acceptance criteria.
  In this benchmark AUTO selected `NAPHTALI_SANDHOLM` in 57 cases and `MESH_RESIDUAL` in
  51; the slowest case took 10 s. Two of the five "before" failures were runs that ended
  without reporting a solver type, which is fixed.
- `NAPHTALI_SANDHOLM` selected directly takes 0.02 to 1.0 s when it converges (63 cases, 5.6 s in
  total, against 175 s for `MESH_RESIDUAL` on the same cases). When it does not converge it runs
  its sequential fallback, about 8 s per case, and the fallback did not recover any of the 45
  cases. Select it directly only when a failure is acceptable; otherwise use `AUTO`, which
  abandons the attempt after about 0.3 s.
- Top product rates from `NAPHTALI_SANDHOLM` and `MESH_RESIDUAL` agreed within 0.12 % on every
  case both converged.
- `AUTO` uses this route only when a reflux or boilup ratio is active and the column has no side
  draw, pumparound, reaction, product-purity specification or Murphree efficiency below one. With
  two terminal temperatures and no ratio the two solver families settled on different condenser
  states in one of 36 further cases (top product 99.5 against 89.1 kg/hr on a 6-tray column), so
  those columns keep the previous `AUTO` ladder.

#### Repeated AUTO solves

On an eligible ideal-stage reflux column, AUTO retains the last rigorous preferred solver.
For an unchanged column, an exact cache hit can return without iterations. A change to the
feed, specifications or active convergence gates requires a new solution. Preferred probes
run on copies so a rejected attempt does not contaminate the ordinary fallback ladder.
Benchmark unchanged, changed-feed and changed-specification calls separately: changes of
specification can be slower than a fresh solve.

For accuracy-sensitive uses check the actual solver, status, each external component balance,
signed enthalpy balance including duties, and measured recovery or purity against its target.
Do not count an unaccepted or reconciled answer as a successful speedup.

For TEG regeneration, compare a changed-feed solve with a newly initialized column at
the **same** rich-glycol composition and stripping-gas flow. Check water in the lean
glycol, overhead water removal, external component balances, and both terminal duties.
`TegFeedPerturbationTest` exercises the two feed changes independently. A request for
`WEGSTEIN` can finish with direct substitution on the CPA column; report the actual
solver, not just the requested solver, in a timing comparison.

### Simultaneous correction: analytic Jacobian and step control

For an ordinary tray with a specified heat input, use `column.getTray(i).setHeatInput(...)`
in watts (positive for heating). A connected `EnergyStream` removes its signed duty
from this input. For example, 100 kW of direct heating and a connected stream with
a duty of +25 kW add 75 kW to the material. The column energy diagnostic uses this
net heat for each ordinary tray and the published duty for each reboiler and condenser.
Use the same convention when comparing feed and product enthalpy rates.

`NAPHTALI_SANDHOLM` solves the material, equilibrium-summation and energy (or terminal
specification) equations of all stages together. The stage variables are the liquid component
flows, the temperature and the total vapor flow.

The Jacobian is built from analytic thermodynamic derivatives. The stage K-values are defined by
$\ln K_i = \ln \phi^L_i(T, x) - \ln \phi^V_i(T, y)$ with $y_i = K_i x_i / \sum_k K_k x_k$.
Differentiating this fixed point gives one linear system per stage,

$$
\left(I + A^V \operatorname{diag}(y)\right) d\ln K
  = \left(B^L - B^V\right) dT
  + \left(A^L - A^V \operatorname{diag}(K / s)\right) \frac{dl}{L},
$$

where $A = \partial \ln \phi_i / \partial n_k$ and $B = \partial \ln \phi_i / \partial T$ come
from the equation of state, $l$ are the liquid component flows, $L = \sum l$ and $s = \sum K x$.
Enthalpy derivatives use the heat capacity and the partial molar enthalpies
$\bar h_i = h_i^{ig} - R T^2 \, \partial \ln \phi_i / \partial T$. A Jacobian costs two phase
evaluations per stage instead of the $C + 2$ perturbed stage evaluations of the former
finite-difference build, and it is the exact derivative of the residual that the line search
measures, including the state-dependent scale of the energy equation.

The solver builds the whole Jacobian by finite differences if any stage has a Murphree efficiency
below one, the fluid model does not supply composition or temperature derivatives of fugacity,
or a stage fails the consistency checks (composition derivatives homogeneous
of degree zero, partial molar enthalpies summing to the phase enthalpy).

```java
column.setSolverType(DistillationColumn.SolverType.NAPHTALI_SANDHOLM);
column.run();
int analyticColumns = column.getLastNaphtaliAnalyticJacobianColumns();
int finiteDifferenceColumns = column.getLastNaphtaliFiniteDifferenceJacobianColumns();
double jacobianSeconds = column.getLastNaphtaliJacobianBuildTimeSeconds();
```

Each Newton step is scaled as a whole, so the direction and the closure of the linear material
balances are kept. The limits per stage are 10 K on temperature, half the vapor flow plus 5 % of the
flow scale, and for each liquid component flow half that flow plus 5 % of the stage liquid flow.
The last limit was previously 0.1 % of the flow scale, which let one trace component throttle the
whole step. A component flow that a step would still make negative is damped exponentially for that
variable only, as proposed by Naphtali and Sandholm (1971).

On a 20-tray depropanizer with a reflux ratio of 1.8 the direct solve went from a failure after
4.9 s to convergence in 0.07 s (2026-11-25, same machine and method as in "Choosing a solver").
Reboiler-only strippers are not improved: Newton steps there are still rejected near the pinch
zone and the solver ends in its sequential fallback.

The Sum-Rates initialization phase is skipped when a condenser reflux ratio or reboiler boilup
ratio is active. Its sweeps use terminal energy equations and diverged on those columns, after
which the bubble-point state was restored. It still runs for columns specified by terminal
temperatures.

### Anderson mixing in the sequential solvers

`DIRECT_SUBSTITUTION`, `DAMPED_SUBSTITUTION` and the `WEGSTEIN` fallback mix the tray outlet states
of the latest sweeps (Anderson acceleration, depth 5). A mixing phase starts once the damped sweeps
contract and the sweep temperature step is within 20 times the temperature tolerance. Inside a
phase the sweeps are undamped and start from a state in which every inter-tray inlet equals the
neighbouring outlet. A phase whose residual grows threefold or stops improving is rejected: the best
state is restored, damped substitution resumes, and the rejected sweeps are not charged to the
iteration limit. A rollback restores tray inlets and outlets only, so convergence is never accepted
on the sweep that triggered it; the next sweep evaluates the restored state first.

Mixing cut the 5-tray deethanizer from 122 to 31 sweeps and the 10-tray one from 212 to 60. It does
not help the 20-tray column, whose sweeps spend most of the solve moving the composition front one
tray at a time.

It runs only on cold solves and is skipped for warm restarts, columns with side-draw, pumparound or
hydraulic outer loops, adjusted specifications, Murphree efficiency below one, and a user-set
iteration cap.

```java
column.setAndersonAccelerationEnabled(false); // plain damped substitution
int mixedSteps = column.getLastAndersonAccelerationCount();
int rejectedPhases = column.getLastAndersonRejectionCount();
```

A nonzero `getLastAndersonRejectionCount()` means mixing cost sweeps without helping that solve.
Report it together with the solver and status when a column result is unexpectedly slow.

### Tray enthalpy flash

Each equilibrium tray is a PH flash. On narrow-boiling tray mixtures almost all of $dH/dT$ is
latent heat, so a temperature Newton step based on the fixed-composition heat capacity overshoots.
`SimpleTray` opts in to a bracketed PH flash. It switches to an Illinois regula-falsi step when
the Newton step leaves the bracket, and checks the enthalpy residual before accepting a solution.
When the reactive flash delegates to ordinary vapor-liquid equilibrium in a system with no
independent reactions, it uses the same tray flash settings.
Columns with nonideal Murphree stages use the standard PH iteration for the connected tray
sweeps, including when a stage-level efficiency overrides the column default.
Before this safeguard, a 6-tray C4/C5/C6 debutanizer took
20-110 s and failed with four solver types; it now converges in 0.1-0.5 s with all of them.

The `NEWTON` backtracking search evaluates bounded step lengths down to 0.125. It retains the
trial with the lowest finite temperature residual, even if no trial is a descent step, and then
keeps the applied state, step diagnostic, and residual diagnostic aligned. Use
`getLastNewtonLineSearchStepLength()`, `getLastNewtonLineSearchResidual()`, and
`getLastNewtonLineSearchTrialCount()` to audit that decision. A `NEWTON` result still requires the
ordinary column material, energy, specification, physical-state, and optional MESH gates; these
line-search diagnostics are evidence about globalization, not an independent convergence claim.

The `NEWTON` finite-difference sweeps and final `WEGSTEIN` synchronization always use unit
relaxation. They therefore install one owned clone of each already-flashed internal outlet directly
as the target tray inlet, without previous-stream arrays or a second cache clone. The owned
snapshot still follows the established relaxation and reflash path, preserving downstream
tear-state thermodynamic semantics. For a ratio-controlled total condenser, reconciled distillate and reflux use the same liquid
composition, and reflux flow remains the specified ratio times distillate flow. Tray material and
energy residuals are evaluated after this split is synchronized. In MESH material diagnostics, inactive side draws and
pumparound draws contribute zero without constructing phase streams. This also permits diagnostic
tray implementations that expose outlet streams without a mixed stream. Active draws remain part
of the component balance. Audit the work with
`getLastAcceleratedFullTraySweepCount()` and
`getLastAcceleratedInternalStreamTransferCount()`. The counters describe attempted accelerator
work, survive accepted `AUTO` candidate adoption, and can remain nonzero if a coordinated fallback
later completes the route; they are performance diagnostics rather than convergence gates.

```java
column.setSolverType(DistillationColumn.SolverType.AUTO);
column.run();
DistillationColumn.SolverType selected = column.getLastSolverTypeUsed();
```

`AUTO` keeps the requested solver type as `AUTO`, while `getLastSolverTypeUsed()` reports the
concrete solver that completed the run. Inspect `getLastAutoSolverSummary()` or
`getConvergenceDiagnostics()` to see the feasibility pre-screen, candidate list, residuals,
iteration counts, solve times, and fallback notes. For product-specification cases, also inspect
`getLastSpecificationHomotopyStepCount()` to confirm whether staged continuation was used.

When the relaxed base already satisfies every active convergence gate, `AUTO`
accepts that qualified result for any column size and specification context.
The trace explicitly identifies subsequent candidate probes as skipped. An
unqualified or fallback-only base retains the full candidate ladder. Product
specification homotopy still completes its configured stages and checks the
final target; this work reduction changes no physical acceptance tolerance.

Exact unchanged-input reuse is conditional on both an identical problem fingerprint and the same
active convergence-gate configuration that was recorded after the accepted public solve. Changing
an enforced mass, energy, MESH, product-draw, specification, or other tolerance disqualifies the
zero-iteration cache hit. Tolerances for disabled energy and MESH gates, and outer tear tolerances
when no tear variable is configured, do not participate in the cache key. The next invocation
executes the solver path after an active-gate change and either meets the new contract or reports
non-convergence explicitly.
Changes to tray heat input or a connected energy-stream duty also invalidate exact reuse.
A compatible previous tray state remains available to initialize the updated solve.
For MESH recovery, the reuse fingerprint is recorded after the final qualified correction so
the next unchanged call retains the adopted products and tray network.

## Side Draws

Side draws withdraw a fraction of tray vapor or liquid traffic. They are true external product
streams: `getOutletStreams()` includes them, and `getMassBalance(unit)` subtracts them from the
feed-product balance. The sequential tray solvers and `NAPHTALI_SANDHOLM` both remove the withdrawn
phase from inter-tray material and energy traffic; the Naphtali-Sandholm solver also fingerprints the
configured split so a changed draw cannot reuse an incompatible warm state. The inside-out stage used
by `MESH_RESIDUAL` similarly retains an accepted tray and product state for exact unchanged-input
reuse when no outer column tear variables are active; changed feed, configuration, tray, or product
state invalidates that fingerprint. Pumparounds, hydraulic pressure coupling, and adjustable side-draw
flow specifications keep their coordinated outer initialization path. An exact liquid
side-draw fraction of `1.0` leaves zero internal downflow across that stage, so NeqSim routes an
explicit or reused `NAPHTALI_SANDHOLM` selection to `MESH_RESIDUAL`. Fractions below `1.0`
retain positive internal traffic and remain eligible for the simultaneous solver.

Multiple external feeds may use different component subsets or component ordering, provided their
thermodynamic models can be mixed by NeqSim. Column product reconciliation accumulates feed and
side-draw inventories by component name on the combined column basis; it does not assume that every
feed shares the first feed's component-array indices. This keeps total-condenser material closure
deterministic for, for example, a main C3-C5 feed plus a C3-C4 side feed on another tray. Repeated
and nearby-point solves retain the same named component basis.

The named basis also applies when a partial condenser, vapor-boilup control, external side draw, and
pumparound are active together. The side draw remains an external product, while the pumparound
draw and return remain one internal circulation with the configured utility duty. Pumparounds use
the coordinated outer tear around the residual-monitored `MESH_RESIDUAL` inner solver; direct
substitution is not a robust choice for this fully coupled configuration. The methods
`isLastColumnTearConverged()` and
`getLastColumnTearResidual()` report that convergence, and exact sequential-state reuse stays
disabled while the nonlocal return is active. A changed external feed therefore re-solves both the
terminal products and pumparound state on the same component basis. Simultaneous MESH polishing
maps heterogeneous and reordered feed components by name and combines phase enthalpy rates before
forming the mean feed enthalpy. Each inner solve freezes the current pumparound return and includes
its withdrawal separately from external side products; the outer tear still converges the recycle.
Candidate copying preserves the frozen return and does not count copied recycle streams as new
external feeds.

```java
column.setGasSideDrawFraction(6, 0.05);
column.setLiquidSideDrawFraction(4, 0.10);

StreamInterface gasSideDraw = column.getSideDrawStream(6,
    DistillationColumn.SideDrawPhase.GAS);
List<StreamInterface> allSideDraws = column.getSideDrawStreams();
```

For target side-product flow rates, use side-draw flow specifications. The column adjusts the
corresponding tray split fraction as an outer tear variable.

```java
DistillationColumn.ColumnSideDrawSpecification spec = column.addSideDrawFlowSpecification(6,
    DistillationColumn.SideDrawPhase.GAS, 100.0, "kg/hr");
spec.setTolerance(1.0e-4);
spec.setMaxIterations(15);
column.setMaxColumnTearIterations(20);
column.setColumnTearTolerance(1.0e-4);
column.run();

double actualDraw = spec.getLastActualFlowRate();
double drawResidual = spec.getLastRelativeResidual();
boolean tearConverged = column.isLastColumnTearConverged();
```

Each tray-phase pair has one manipulated split fraction and therefore accepts at most one flow
specification. Adding a second target for the same tray and phase fails immediately with an
`IllegalArgumentException`; opposite phases on the same tray and the same phase on different trays
remain independent specifications. This degrees-of-freedom check prevents contradictory targets
from alternately overwriting one tear variable. Older serialized columns retaining duplicates also
fail before solver iteration and report the affected tray and phase.

If the requested side-draw flow is physically impossible, the split is bounded by available tray
traffic and the latest tear-variable diagnostics report non-convergence.

For one independent side-draw flow specification, every proposed fraction is solved on a cold
copied column state. Only rigorous or reconciled inner-column results can update the controller or
become the public result; fallback-product and failed candidates are rejected, and the last
accepted state is retained. The safeguarded search interpolates or explores from accepted flow
observations only, avoiding feedback from invalid inner states.

Use `getLastColumnTearRejectedCandidateCount()`, `getLastColumnTearRollbackCount()`,
`getLastColumnTearInnerIterationCount()`, and `getLastColumnTearCandidateHistory()` to audit that
search. The history includes the proposed fraction, observed flow, inner status, and acceptance
decision for each trial. These diagnostics are transient and reset when the column is copied or
deserialized.

## Pumparounds

Liquid pumparounds are internal draw/return circuits. They are neither external feeds nor external
products, so their return and draw streams do not appear in `getInletStreams()` or
`getOutletStreams()`.

```java
DistillationColumn.ColumnPumparound pumparound = column.addLiquidPumparound("PA-1", 4, 6,
    0.15, 10.0);
column.setMaxPumparoundIterations(12);
column.setPumparoundTolerance(1.0e-4);
column.run();

StreamInterface returnStream = pumparound.getReturnStream();
double dutyKw = pumparound.getDuty("kW");
double latestChange = column.getLastPumparoundRelativeChange();
```

Each draw tray exposes one liquid pumparound fraction and one draw stream, so it can feed at most
one pumparound circuit. A zero-fraction standby circuit still owns that draw tray. Registering
another circuit for the same draw tray throws `IllegalArgumentException` without replacing the
first circuit; different draw trays remain independent. Legacy serialized columns containing
duplicate draw ownership fail before solver iteration, and `validateSetup()` reports
`pumparound.degreesOfFreedom`.

The `temperatureDrop` argument is in Kelvin. Positive values cool the returned liquid; negative
values heat it. A non-finite or below-zero-K return temperature fails explicitly. The column uses
a thermodynamic snapshot while seeding tray profiles, so initialization cannot change the public
return temperature. After a converged solve, the draw-to-return temperature difference therefore
equals the configured drop; the return flow and composition remain coupled through the outer tear
iteration.

`ColumnPumparound.getDuty()` reports return-stream enthalpy minus draw-stream enthalpy in watts;
`getDuty(String)` converts that value to another supported power unit. Cooling therefore has negative duty
and heating positive duty. Before the first return update the duty is `Double.NaN`. The public column energy
diagnostic includes the liquid draw as a tray outlet while the return remains a tray inlet, so their
enthalpy difference is retained as pumparound utility duty without treating the internal circulation
as an external feed or product.

## Hydraulics and Pressure-Drop Coupling

After solving a column, `DistillationColumnMechanicalDesign.calcDesign()` initializes the
bottom-tray outlet fluid properties before reading densities for preliminary tray sizing.
Column-product fallback streams are initialized in the same way. Callers do not need to
initialize these outlet properties manually or run the design twice. This also applies to
`AbsorptionColumn` and `StrippingColumn`, which share the mechanical-design class.
The preliminary `getWeirLoading()` is in m³/h per metre of weir, and
`getTrayPressureDrop()` is in mbar per tray, including the liquid-head contribution.
These remain screening correlations; initializing properties does not establish column convergence.

`calcColumnInternals()` evaluates tray or packing hydraulics for the latest column state.

```java
import neqsim.process.equipment.distillation.internals.ColumnInternalsDesigner;

column.setInternalDiameter(2.5);
ColumnInternalsDesigner designer = column.calcColumnInternals("sieve");
double totalPressureDropPa = designer.getTotalPressureDrop();
```

Hydraulic coupling is opt-in. When enabled, the column rates internals, converts total hydraulic
pressure drop to a linear pressure profile between top and bottom, and re-solves until the hydraulic
tear variable is within tolerance.

```java
column.enableHydraulicPressureDropCoupling("sieve");
column.run();
double coupledPressureDropPa = column.getLastHydraulicPressureDropPa();
double hydraulicResidual = column.getLastHydraulicPressureDropResidual();
```

Supported internals names include common tray types such as `"sieve"`, `"valve"`,
`"bubble-cap"`, and packed-column mode `"packed"`, depending on available internals data.

## Efficiency and Internals

Murphree vapor efficiency can be set globally or per stage.

```java
column.setMurphreeEfficiency(0.70);
column.setMurphreeEfficiency(3, 0.65);
double stageEfficiency = column.getMurphreeEfficiency(3);
column.clearPerStageMurphreeEfficiency();
```

Check `solved()` after a run with a Murphree efficiency below one. The sequential solvers correct the vapour of a tray
and not its liquid. For a stripper without a condenser the products then do not close the energy balance: for 50 t/h of
light hydrocarbons, 14 trays and efficiency 0.8, 27 % of the reboiler duty is missing. Such a column ends with status
`FAILED`. Use ideal stages, with fewer trays, in that case.

Use mechanical-design classes and `calcColumnInternals()` for actual-tray counts, HETP-style
height estimates, flooding, weeping, entrainment, downcomer backup, and pressure-drop checks. The
`findEconomicOptimalTrayConfiguration` methods also use tray efficiency to convert theoretical
stages to actual trays for cost ranking.

## Shortcut Initialization and Tray Optimization

`ShortcutDistillationColumn` provides Fenske-Underwood-Gilliland estimates. A rigorous column can
use those estimates directly as a starting design.

### Shortcut feed equilibrium basis

The shortcut uses vapor/liquid relative volatilities from the feed equation of state at
the feed pressure, not Wilson estimates for single-phase feeds. The reported
`getVolatilityBasis()` (also `volatilityBasis` in the JSON results) identifies:

- `FEED_VLE`: the vapor and liquid produced by the feed TP flash.
- `FEED_BUBBLE_POINT`: incipient vapor in equilibrium with a single liquid feed's overall composition.
- `FEED_DEW_POINT`: incipient liquid in equilibrium with a single vapor feed's overall composition.

For the two single-phase cases the saturation reference is calculated on a clone; the actual
feed temperature, enthalpy, and composition are retained for material and heat balances.
`getFeedQuality()` (JSON `feedQuality_Underwood`) is the liquid mole fraction for two-phase
feeds. Outside the two-phase region it uses the approximate enthalpy definition
$q=(h_V-h_F)/(h_V-h_L)$ with molar enthalpies (J/mol) of the actual feed and the two
equilibrium phases at the corresponding saturation reference. This energy interpolation
makes $q>1$ possible for subcooled liquid and $q<0$ for superheated vapor. The local mixture
phase-enthalpy difference is an approximation to the vaporization heat; near criticality,
or if the required saturation reference is unavailable, do not interpret the result as a
qualified separation. A failed saturation is reported rather than silently substituting
Wilson values.

For example, a 17 bara SRK depropanizer with 3% ethane, 42% propane, 13% i-butane,
27% n-butane, 7% i-pentane and 8% n-pentane (mole basis; 98% light and heavy key recoveries,
1.3 reflux multiplier) crosses its 73.1218 °C bubble point. At 73.0718 and 73.1718 °C,
the expected reflux ratios are approximately 2.016 and 2.020 instead of the previous
1.057 and 2.020. A warmer two-phase feed at 75 °C retains its original 2.139 reflux ratio.
These are feed-equilibrium FUG screening numbers, not a rigorous tray-by-tray design
or an iterative geometric mean at the condenser and reboiler.

### Shortcut products and heat duties

The shortcut assumes a **partial condenser** with a saturated vapor distillate at
the condenser pressure and a saturated liquid bottoms product at the reboiler
pressure. The two pressures default to the feed pressure. Component recoveries
and the feed-based relative volatilities still determine the product split.

For a distillate flow $D$ and operating reflux ratio $R$, the returned liquid
flow is $L=RD$. A dew-point flash of the distillate gives the equilibrium
reflux composition $x_i$. The incoming vapor is assumed saturated at the same
pressure, with component rates $V_i=D_i+Lx_i$. Its dew temperature can differ
from that of the distillate. With enthalpy rates in W and molar reflux enthalpy
$h_L$ in J/mol, the balances are

$
Q_C = H_D + L h_L - H_V, \qquad
Q_R = H_D + H_B - H_F - Q_C.
$

Here $H_F$ and $H_B$ are the feed and bottoms enthalpy rates. Negative duty
means heat removal. For the 10 t/h SRK deethanizer in the shortcut regression,
at 24 and 25 bara and 1.3 times minimum reflux, this gives about −0.371 MW
of condenser duty and 0.867 MW of reboiler duty. Only the reflux condenses.
Applying a latent heat to the entire overhead flow would also condense the
vapor product.

These screening estimates exclude heat loss, pressure loss across the condenser,
product subcooling and product superheat. Each saturation calculation requires distinct roots and
a sum of absolute component fugacity differences divided by pressure no larger
than 1e-5. If a required state cannot be obtained, the shortcut reports failure
and clears its products and duties. Check the
pressure range and suitability of the two-phase model before using a shortcut
to initialize a rigorous column.

Use a finite reflux multiplier greater than one. The shortcut rejects invalid input with
`IllegalArgumentException` and rejects non-representable Gilliland stages or feed-tray numbering
with `IllegalStateException`. This includes operating reflux at or below its calculated minimum
and values so close to minimum that the correlation rounds to its infinite-stage limit or
exceeds the integer tray range. A failed run clears `isSolved()` and its product/duty/stage
outputs, including after a previous successful run. Increase reflux and rerun before using the
design; a shortcut estimate does not establish rigorous-column or hydraulic feasibility.
`DistillationColumn.initializeFromShortcut(...)` catches these failures and returns an
infeasible initialization result without changing the rigorous column's trays or feeds.

```java
DistillationColumn.ShortcutInitializationResult init = column.initializeFromShortcut(feedStream,
    "ethane", "propane", 0.98, 0.98, 1.3);
if (init.isInitialized()) {
  column.setSolverType(DistillationColumn.SolverType.INSIDE_OUT);
  column.run();
}
```

Search utilities are available for tray count, feed tray, and economic ranking.

```java
column.setMaxTrayOptimizationCandidates(200);
column.setMaxTrayOptimizationTimeSeconds(20.0);
int trays = column.findOptimalNumberOfTrays(0.95, "ethane", true, 30);
DistillationColumn.EconomicTrayOptimizationResult economic =
    column.findEconomicOptimalTrayConfiguration(0.95, "ethane", true, 30);
```

Optimization mutates the column to the selected feasible candidate. Capture or copy the model first
if the current tray count must be preserved.

## Dynamic Screening Model

The current distillation dynamics are explicitly experimental:
`getDynamicColumnModel()` returns `DynamicColumnModel.EXPERIMENTAL_EULER`, and
`isDynamicColumnModelExperimental()` returns `true`.

```java
column.setDynamicColumnEnabled(true);
column.setDynamicEnergyEnabled(true);
column.setTrayWeirHeight(0.05);
column.setTrayWeirLength(1.0);
column.setTrayDryPressureDrop(200.0);
```

The transient model uses explicit-Euler tray holdup updates, Francis-weir liquid overflow, optional
per-tray energy tracking, and a simplified vapor hydraulic relation. Treat it as a screening tool
for qualitative inventory response, not as a replacement for commercial DAE dynamic simulators in
control-system design or safety-critical trip studies.

## Rate-Based Packed Column

Use `RateBasedPackedColumn` for counter-current packed absorption and stripping when equilibrium
stages are not the right model.

```java
import neqsim.process.equipment.distillation.RateBasedPackedColumn;

RateBasedPackedColumn absorber = new RateBasedPackedColumn("CO2 absorber", gasIn, liquidIn);
absorber.setColumnDiameter(1.2);
absorber.setPackedHeight(6.0);
absorber.setNumberOfSegments(12);
absorber.setPackingType("Pall-Ring-50");
absorber.setTransferComponents("CO2");
absorber.run();

StreamInterface treatedGas = absorber.getGasOutStream();
String report = absorber.toJson();
```

Explicit packing names must resolve in `PackingSpecificationLibrary`; unknown names raise
`IllegalArgumentException` instead of selecting an unrelated default. Built-in packing aliases
are preserved, CSV additions include the material, and unqualified placeholder rows are excluded.
See [packing data and migration guidance](absorbers.md#packing-data).


The rate-based model exposes segment profiles, component-transfer totals, pressure-drop and flood
fraction diagnostics, film/heat-transfer model choices, and equation-oriented residual diagnostics.

The fixed-point solver rejects a positive-height profile with `IllegalStateException` when the iteration limit is reached without a finite outlet component-flow residual at or below `getConvergenceTolerance()`. Inspect `getLastConvergenceResidual()` (mol/s) and `getLastIterationCount()` after failure. `solved()` is false; previously accepted outlets and segment results are retained but are stale. A zero-height no-transfer column remains a supported bypass. An intermediate fixed-point profile may still seed the equation-oriented solver without being published; its final result must pass the separate column residual tolerance.

An invalid thermodynamic trial also aborts with `IllegalStateException`, retaining
the original cause, the actual failed iteration, and an infinite convergence
residual. It does not publish trial outlets or replace the last accepted segment
profile. Early thermodynamic failure is distinct from reaching the iteration cap;
neither result establishes a converged simultaneous segment model.

`ColumnSolver.EQUATION_ORIENTED` throws `IllegalStateException` when the final full-transfer
residual is non-finite or exceeds `getColumnResidualTolerance()`. The failed run clears the solved
flag and retains residual diagnostics, but does not replace the outlet streams. Any outlets from a
previous successful run are stale after this exception and must not be consumed as current results.
The optional equation-oriented solver is not yet qualified for the CO2/water and TEG benchmark
cases tracked in issues #4093 and #4094. The separate simultaneous segment solver's enthalpy
conservation regression remains unresolved in #4094.

## Diagnostics and Results

| Getter | Description |
|--------|-------------|
| `solved()` | Current convergence flag, including active side-draw, pumparound, and hydraulic outer tears. |
| `getLastSolverTypeUsed()` | Concrete solver that completed the latest run, especially useful when requested solver is `AUTO`. |
| `getLastSolveStatus()` | Strict solve status: rigorous convergence, reconciled products, fallback products, failure, or not run. |
| `getLastSolveStatusReason()` | Concise explanation for fallback or rejected candidate states. |
| `getLastAutoSolverSummary()` | Candidate trace from `AUTO`, including the feasibility pre-screen and per-candidate residual metrics. |
| `getLastIterationCount()` | Inner solver iteration count. |
| `getLastSolveTimeSeconds()` | Latest solve wall time. |
| `getLastTemperatureResidual()` | Average tray-temperature residual in Kelvin. |
| `getLastMassResidual()` | Relative mass-balance residual. |
| `getLastEnergyResidual()` | Relative enthalpy-balance residual. |
| `getEnergyBalanceError()` | Maximum tray/column enthalpy imbalance, including external side draws, pumparound draw/return duty, and excluding zero-flow phase templates. |
| `getExternalEnergyBalanceError()`, `getExternalEnergyImbalance()` | Products minus feeds and duties for the whole column, relative to the duties and in W. `NaN` before a run, with reactions, and with a separate condenser liquid product. |
| `getLastTopSpecificationResidual()`, `getLastBottomSpecificationResidual()` | Endpoint spec errors. |
| `getLastSpecificationResidual()` | Maximum absolute endpoint spec error. |
| `getSpecificationHomotopySteps()` | Configured number of staged continuation targets for adjustable product specifications. |
| `getLastSpecificationHomotopyStepCount()` | Number of specification continuation stages completed by the latest solve. |
| `getLastColumnTearIterationCount()` | Outer side-draw, pumparound, and hydraulic tear iterations. |
| `getLastColumnTearResidual()` | Maximum outer tear residual. |
| `isLastColumnTearConverged()` | Whether active side-draw, pumparound, and hydraulic tear variables met tolerance. |
| `getLastColumnTearCandidateHistory()` | Accepted/rejected single-side-draw attempts, including a guarded continuation retry when a cold solve fails after an accepted state exists. |
| `ColumnPumparound.getDuty()`, `getDuty(String)` | Latest pumparound cooler/heater duty, negative for cooling and positive for heating. |
| `getLastPumparoundRelativeChange()` | Maximum latest pumparound return-flow change. |
| `getLastHydraulicPressureDropPa()` | Latest coupled hydraulic pressure drop in Pa. |
| `getLastHydraulicPressureDropResidual()` | Relative pressure-profile change from hydraulic coupling. |
| `getLastMeshResidualNorm()` | Full scaled MESH residual infinity norm. |
| `getLastMeshMaterialResidualNorm()` | Component material residual norm. |
| `getLastMeshEquilibriumResidualNorm()` | Phase-equilibrium residual norm. |
| `getLastMeshSummationResidualNorm()` | Mole-fraction summation residual norm. |
| `getLastMeshEnergyResidualNorm()` | Tray energy residual norm. |
| `getLastMeshProductDrawResidualNorm()` | Terminal product-draw residual norm. |
| `getLastMeshSpecificationResidualNorm()` | Active endpoint specification residual norm. |
| `getLastMeshResidualVector()` | Copy of the complete scaled residual vector. |

An accepted inner tray solution is not sufficient when an outer tear variable is active. If the
side-draw, pumparound, or hydraulic tear stops or exhausts its iteration budget above tolerance,
`solved()` returns `false`, `getLastSolveStatus()` returns `FAILED`, and
`getLastSolveStatusReason()` reports the outer residual, tolerance, and iteration count. Product
streams remain available for diagnostics but must not be treated as a converged process result.

The streams that leave the column must also fit with what enters it. `solved()` is `false`, with status `FAILED` and the
numbers in `getLastSolveStatusReason()`, in these two cases:

- Products, feeds and duties miss the energy balance by more than 2 % of the sum of the absolute duties. The tray check
  in `getEnergyBalanceError()` cannot show this, because the duty of a condenser or reboiler is calculated from its own
  tray. With little or no duty, the scale is the heat that changes the feeds by 100 K.
- The condenser reflux ratio is more than 2 % from the specified one.

A looser value in `setEnthalpyBalanceTolerance` or `setMassBalanceTolerance` also applies to these two checks.

The MESH residual gate is diagnostic-only for legacy sequential solvers by default. It is effective
by default for `NAPHTALI_SANDHOLM` and `MESH_RESIDUAL`; call
`setEnforceMeshResidualTolerance(true)` to make it part of the convergence contract for other
solvers.

### Internal-flow stationarity and columns without a steady state

The sequential solvers accept a tray solution only when the tray outlet flows have stopped
changing from one sweep to the next, not only the tray temperatures
([#4962](https://github.com/equinor/neqsim/pull/4962)). The measure is the summed absolute change
of all tray liquid and vapour outlet flows over one sweep, divided by the total external feed.

| Method | Description |
|--------|-------------|
| `getLastInternalFlowChange()` | Change of the tray outlet flows over the last sweep, relative to the feed. |
| `getLastInternalFlowGrowth()` | Net growth of total internal traffic per sweep, relative to the feed. Positive when reflux and boil-up were still rising. |
| `isInternalInventoryAccumulating()` | `true` when the solve ended with internal traffic growing by an amount that was not shrinking. |
| `getInternalFlowStationarityTolerance()`, `setInternalFlowStationarityTolerance(double)` | Largest accepted flow change per sweep. Default `max(1e-3, massBalanceTolerance / 16)`. `Double.POSITIVE_INFINITY` switches the check, and the early stop below, off. |

Some specifications admit no steady state. The usual case is a column with both terminal
temperatures fixed, such as a TEG or MEG regeneration still: the reboiler temperature fixes the
water left in the bottoms and the condenser temperature fixes the water the overhead vapour can
carry. When more water enters than those two outlets take, the surplus circulates and reflux grows
on every sweep without limit. Such a column reports `FAILED`, `solved()` is `false`,
`isInternalInventoryAccumulating()` is `true`, and `getLastSolveStatusReason()` says that inventory
is accumulating between reboiler and condenser.

```java
column.run();
if (column.isInternalInventoryAccumulating()) {
  // More iterations cannot help. Change a specification instead: raise the condenser
  // temperature, or replace one fixed temperature with a duty or a reflux ratio.
  String reason = column.getLastSolveStatusReason();
}
```

The solver stops such a column before the iteration limit
([#5515](https://github.com/equinor/neqsim/issues/5515)). It stops when all of the following hold
over the last `2w` plain sweeps, where `w` is the number of stages rounded up to an even number,
at least 4 and at most 20:

- total internal traffic grew on every sweep, by more than twice the stationarity tolerance per
  sweep on average, and the growth is not shrinking;
- the temperature residual is within 20 times the temperature tolerance;
- bottom and overhead products together carry less than the feed by more than the stationarity
  tolerance;
- at the rate the two product flows are still moving, closing that gap would take more than four
  times the sweeps that are left.

The last two conditions separate a column without a steady state from one that is slowly building
up reflux towards one: the products of the first have settled although the overall balance is
open, the products of the second are still moving. Sweeps of an Anderson mixing phase, MESH
recovery seeds, and columns with side draws, pumparounds or hydraulic coupling are not judged this
way; they run to the iteration limit as before. The verdict and the status reason are the same as
at the iteration limit, and the product streams hold the state of the last sweep, which is not a
converged result.

Measured on 4 December 2026 with the TEG regeneration flowsheet of issue 5515 (rich TEG 5500 kg/h,
SRK-CPA, still with fixed 204 °C reboiler, stripping gas recycled to the reboiler). Sweeps are
summed over all column solves that the recycle loop makes.

| Case | Column sweeps before | Column sweeps now | Flowsheet time before | Flowsheet time now |
|------|---------------------:|------------------:|----------------------:|-------------------:|
| Condenser 95 °C, 4 wt% water | 177 | 100 | 4.8 s | 3.2 s |
| Condenser 85 °C, 4 wt% water | 546 | 106 | 24.9 s | 3.8 s |
| Condenser 70 °C, 4 wt% water | 718 | 124 | 36.5 s | 4.6 s |
| Condenser 95 °C, 7 wt% water | 374 | 88 | 14.7 s | 3.5 s |
| Condenser 95 °C, 12 wt% water | 374 | 88 | 19.8 s | 3.9 s |
| Condenser 110 °C, 4 wt% water (has a steady state) | 6 | 6 | 0.6 s | 0.6 s |

A repeated solve of an accumulating column now takes 9 sweeps instead of 86. Two parts stay slow.
The first, cold solve still takes about 60 sweeps, because the products need that long to settle.
A column close to the feasibility limit, such as the second solve of the 95 °C case, still runs to
the iteration limit: its overall balance is open by less than the stationarity tolerance, which a
few sweeps cannot tell from slow convergence. An accumulating column is in every case a
specification error, and the fix is a feasible specification, not a faster failure.
[`DistillationColumnInternalFlowStationarityTest`](../../../neqsim-process/src/test/java/neqsim/process/equipment/distillation/DistillationColumnInternalFlowStationarityTest.java)
covers the infeasible still, the repeated solve and the well-posed still.

## Common Workflows

### NGL Fractionation

1. Build the feed with an EOS suitable for the hydrocarbon range, set mixing rule, and run the feed
   stream.
2. Initialize with `ShortcutDistillationColumn` or `initializeFromShortcut` when light and heavy
   keys are known.
3. Use `AUTO` for columns with condenser, reboiler and reflux ratio; otherwise run `NEWTON` first
   and fall back to `MESH_RESIDUAL` (see "Choosing a solver"). Use `MESH_RESIDUAL` for residual
   audit.
4. Add product purity or component recovery specs.
5. Rate internals and enable hydraulic pressure-drop coupling only after a stable base case exists.

### Vacuum MEG regeneration

A salt-free SRK–CPA regression uses 6,000 kg/h of 75 wt% MEG and water at 80 °C and 0.8 bara.
The partial condenser controls the molar reflux ratio at 0.45. The reboiler controls duty.
Use `setSeedTemperature` for initial tray temperatures so they do not become terminal
specifications. Specifying both terminal temperatures can make the overhead unable to remove
the water entering the column.

[`MegVacuumRegenerationTest`](../../../neqsim-process/src/test/java/neqsim/process/equipment/distillation/MegVacuumRegenerationTest.java)
checks a feed tray between a reboiler and partial condenser at 1.30 MW, a nearby 1.32 MW
point from both retained and cold states, and a three-tray case with 0.46 kg/h residual
methane at 1.25 MW. The direct solver must report `RIGOROUS_CONVERGED`, satisfy the active
material, energy, MESH and specification gates, and reach internal-flow stationarity.
Audit energy across each adiabatic tray as well as the whole column. In this case the
bracketed tray PH flash ([#4981](https://github.com/equinor/neqsim/pull/4981)) resolves the
interior tray energy residual observed on 3.29.0.

#### Water–MEG equilibrium and vapor carryover

At fixed measured temperature and liquid composition,
[`MegWaterVacuumVleAssessmentTest`](../../../neqsim-process/src/test/java/neqsim/thermodynamicoperations/flashops/saturationops/MegWaterVacuumVleAssessmentTest.java)
evaluates the default SRK–CPA model with mixing rule 10 against selected binary data from
[Lancia, Musmarra and Pepe (1996), tables 1, 4 and 7](https://doi.org/10.1252/jcej.29.449).
The source reports water mole fractions in both phases. MEG vapor concentration is the
complement of the measured vapor water mole fraction. Pressure and composition errors
are evaluated separately at the computed bubble point.

| Temperature (°C) | Measured bubble pressure (kPa) | CPA bubble pressure (kPa) | Measured vapor MEG (mol%) | CPA vapor MEG (mol%) |
| ---: | ---: | ---: | ---: | ---: |
| 98 | 65.92 | 64.64 | 0.8 | 0.92 |
| 98 | 81.07 | 77.12 | 0.3 | 0.41 |
| 110 | 71.44 | 78.76 | 2.2 | 2.11 |
| 110 | 79.71 | 85.50 | 1.1 | 1.73 |
| 122 | 70.43 | 83.01 | 5.9 | 4.89 |
| 122 | 83.72 | 98.61 | 4.1 | 3.62 |

The largest pressure deviation is 17.9%. At 110 °C and 79.71 kPa measured pressure, the
calculated vapor MEG is about 57% higher on a relative basis. The test envelopes preserve
a reproducible comparison for model development. Use measured vapor composition and
holdout pressures when qualifying a parameter change. The staged solver cases are
synthetic, and the literature comparison covers salt-free binary equilibrium.

### Absorber or Stripper

Use `DistillationColumn` without condenser/reboiler for simple equilibrium-stage absorber or
stripper studies, or `RateBasedPackedColumn` for packed mass-transfer studies.

```java
DistillationColumn absorber = new DistillationColumn("Absorber", 10, false, false);
absorber.addFeedStream(gasStream, 0);
absorber.addFeedStream(leanSolvent, 9);
absorber.setSolverType(DistillationColumn.SolverType.SUM_RATES);
absorber.run();
```

For a stripper with a reboiler and no condenser, use `new DistillationColumn("Stripper", 8, true,
false)`. Explicit `SUM_RATES` and `AUTO` use the native sum-rates path for a fixed-specification
reboiler-only stripper. Condenser-only and full condenser/reboiler columns remain guarded to damped
substitution because reflux and overhead-energy coupling are not represented directly by the
sum-rates accelerator.

On a reboiler-only stripper, balancing the terminal products against the feeds can shift the
saturated liquid across its bubble point. If the resulting vapor flow is no larger than the sum
of the absolute component corrections in the bottoms, the column can retry the balance with the
original reboiler liquid draw. The overhead receives the remaining inventory after side draws.
The retry requires nonnegative component flows, small corrections to both products and separate
TP flashes confirming a liquid bottom and a vapor overhead at the respective outlet conditions.

Separated terminal products use a canonical trace-phase rule: if the intended gas or liquid phase
contains all but `1e-8` of the product mole inventory, the smaller phase is merged into that intended
outlet while preserving every component mole. This prevents a parts-per-billion phase from changing
the reported product phase count solely because two converged sequential solvers approached a dew-
or bubble-point boundary from opposite sides. Material phase fractions above `1e-8` are retained.

## Troubleshooting

| Symptom | Recommended checks |
|---------|--------------------|
| No convergence | Verify tray numbering, feed condition, endpoint temperatures, pressure profile, and component list. Start with `NEWTON`, then `MESH_RESIDUAL` (see "Choosing a solver"), then inspect `getConvergenceDiagnostics()`. |
| `FAILED` with "accumulating" in the status reason | The specifications admit no steady state, typically two fixed terminal temperatures. Do not raise the iteration limit. Raise the condenser temperature or replace one fixed temperature with a duty or reflux ratio. See "Internal-flow stationarity and columns without a steady state". |
| Oscillation | Reduce aggressive condenser/reboiler specs, set a lower relaxation factor, or use `DAMPED_SUBSTITUTION`. |
| Specification does not close | Check `getLastTopSpecificationResidual()`, `getLastBottomSpecificationResidual()`, feasible product split, and whether the required condenser/reboiler exists. For sharp purity, recovery, or product-flow targets, use `setSpecificationHomotopySteps(steps)` or `AUTO`. |
| Side-draw spec reports non-converged | The target may exceed available tray traffic or feed component inventory. Inspect `getSideDrawStream(...)`, side-draw fraction, and `getLastColumnTearResidual()`. |
| Pumparound fails | Check draw fraction, tray numbers, and return temperature. A return below 0 K is rejected. |
| Hydraulic coupling fails | Run without coupling first, set a positive internal diameter, and verify `calcColumnInternals(...)` succeeds for the selected internals type. |
| Unexpected dynamic result | Confirm the model is acceptable for screening. The current formulation is `EXPERIMENTAL_EULER`, not a rigorous industrial DAE. |

## Related Documentation

- [Distillation column algorithm](../../wiki/distillation_column.md)
- [Reactive distillation](../reactive_distillation.md)
- [Absorbers](absorbers.md)
- [Heat exchangers](heat_exchangers.md)
