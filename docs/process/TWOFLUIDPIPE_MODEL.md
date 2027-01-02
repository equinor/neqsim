---
title: TwoFluidPipe Model Documentation
description: The NeqSim `TwoFluidPipe` model implements a transient multiphase-flow solver with phase-resolved gas, hydrocarbon-liquid, and aqueous-liquid conservation equations.
---

# TwoFluidPipe Model Documentation

> **Well-to-topside replay.** The public `#5036` choke/riser/separator replay is
> documented in
> [`../benchmarks/well_to_topside_slug_control.md`](../benchmarks/well_to_topside_slug_control.md).
> It uses the fixed pressure outlet qualified on both 60- and 120-cell meshes;
> live separator-pressure feedback to `setOutletPressure` remains outside that
> qualification boundary.

For well-screen inputs and dilute sand in process piping, see [Sand transport](pipeline-sand-transport.md).


## Release scope and current validation

The canonical status vocabulary, row-by-row evidence, executable example, and
supported-use boundary are maintained in the
[TwoFluidPipe Evidence Matrix and Supported Envelope](twofluidpipe-evidence-matrix).
Use that matrix before selecting a configuration; implementation, numerical
verification, and public experimental qualification are different claims.

The evidence chain in merged PRs #3514, #3541, #3543, and #3547 covers
steady/transient consistency, public benchmark reporting, three-phase steady
convergence, and coupled component/phase/thermal ledgers. It does not establish
general experimental accuracy for multiphase transients.

| Configuration | Current evidence | Release interpretation |
|---|---|---|
| Existing defaults | Selected steady-state, stratified-transient and phase-consistency regressions pass | No blanket severe-slugging or long-run inventory qualification |
| Shared slug force balance with interfacial pressure and coupled pressure/momentum enabled | 1800 s inventory drift: 1.323207% at 40 cells and 1.357668% at 80 cells | Meets the unchanged 2% target for these fixtures; requires explicit opt-in |
| Conservative Lagrangian tracking with implicit slug/film friction | 600 s completes, but amplitude, cycle and pressure-limiter gates remain open; substantial time-step sensitivity | Experimental; disabled by default |

The under-2% result requires all three settings before initialization:
`setSharedSlugForceBalanceEnabled(true)`,
`setEnableInterfacialPressure(true)`, and
`setEnableCoupledPressureMomentum(true)`.
Leaving shared slug forces disabled does not repair the earlier default-mode
5.757% inventory-drift result. The steady slug-unit closure and steady-consistent
transient initialization are now enabled by default; those changes do not qualify
the severe-slugging benchmark or replace its required opt-in settings.

The separate `setConservativeSlugForceIntegrationEnabled(true)` option remains
experimental and off by default. When it is paired with explicit
`CONSERVATIVE_LAGRANGIAN` tracking, the unsplit route now keeps ordinary cell friction on
untracked cells and applies reconstructed body/film friction once to accepted tracked cells.
A first geometric overlap owns that implicit source even before an admissible body/film contrast
can be reconstructed; that threshold cell uses its unchanged mean-cell friction closure. This keeps
the friction owner independent of Newton's trial state while a marker enters a new cell.
The friction impulse for a covered cell starts from the transported momentum divided by
the phase mass, including when only a trace of gas or liquid is present.
Proportional mixture wall resistance in tracked subcells uses the existing coupled
frozen-resistance solve, not independent phase-velocity brackets: a stationary phase can
receive a wall impulse from a moving mixture. Slug and churn closures, which split one
mixture stress by phase volume fraction, select it; when a regime blend adds
phase-specific resistance to such a closure, the same frozen solve advances both parts.
A wall law without a proportional mixture part keeps its phase-velocity brackets: bubble
flow, which assigns the whole mixture stress to the liquid, and the liquid-wetted slug body
of the shared slug force balance. Gas-liquid drag retains its momentum-conserving slip solve.
The change requires the unchanged sustained qualification before promotion.
The nonlinear momentum residual retains probes at exactly zero phase mass. The physical face
and source states keep that phase absent, preserving the tracked reconstruction of the other
phases. Accepted endpoints require zero momentum for every absent phase. If the tracked cell-only solve exhausts line search at a closure
transition, it can restart Newton once from its first admissible trial. The restart uses
the existing iteration budget, and the endpoint must still pass the original nonlinear
and independent conservation checks.
Rejected attempts cannot advance marker state or publish a source impulse. Keep
`setUnsplitPressureInterpolationEnabled(false)` when using reconstructed slug faces. The 0.1 s
Tengesdal startup probe uses this configuration at 16 cells with 0.1 and 0.05 s steps and at
24 cells with a 0.05 s step. It checks numerical conservation across these discretizations.
An opt-in tracking-enabled five-second gate now repeats the same 16/0.1, 16/0.05 and
24/0.05 mesh/time-step matrix with the accepted marker and subcell-force owner. It must
complete conservatively before any tracking-enabled 180/600 s publication or experimental-cycle
claim; an enforced sign or a short startup alone is not qualification.

The earlier 65.163 kPa inlet-pressure amplitude is below
the unchanged 68.6 kPa lower bound; the unchanged liquid-trough detector finds no
completed cycle intervals, and pressure limits still activate. Do not use these
results as qualification of slug loads or extreme pressure transients.

The public Mohmmed slug-kinematics sweep remains experimentally unqualified:
its baseline passes 3/9 fixed gates and its mesh/time-step refinement is
non-monotone. The compact uphill gas/oil/water case is numerically verified on
30 and 60 cells, but the historical 73.8 km free-water input is unavailable and
is not covered. The coupled component/phase/thermal case is a closed, seeded
marker conservation test; it does not qualify spontaneous or sustained slugging.

Later sections preserve earlier measurements to explain the repair history.
Read those results with their stated configuration and revision; they are not
additional claims about the current defaults or released experimental accuracy.

### Opt-in static local geometry reference

A cell-average holdup-derived level is not necessarily its maximum local depth.
`TwoFluidSection.getHydrostaticCellGeometry()` reconstructs a horizontal plane
inside one straight finite-volume cell while preserving its existing total liquid
volume. The immutable result reports end/min/max normal depths, interface and
liquid-wall areas, minimum gas cross-section and volume residual in SI units.
The implementation is in the existing `GeometryCalculator`; no extra solver,
state owner, runtime switch or default closure update is introduced.

This read-only query is a static geometric reference, not a prediction of an
arbitrary moving interface, stable pool, oil/water layering, gas-flow capacity or
finite-rate evaporation. It does not alter holdup, conservative inventories,
friction or transfer area used by the transient solver. Neighboring cell planes
need not share one global level. The straight-cell arclength abstraction excludes
capillarity and curved-pipe volume corrections. Invalid/near-vertical or
unresolvable cases fail explicitly. Long inclined trace pools are solved from their small positive
leading-edge depth, rather than reconstructing that depth by subtracting nearly equal centre and
slope-range values. This preserves representable wedge volume and area without an inventory floor;
traces below floating-point resolution still fail explicitly. See the
[reporting guide](../wiki/two_fluid_reporting_and_validation#static-subcell-depth-and-area-diagnostic)
for units, supported limits and executable regression evidence.

### Optional two-donor Rusanov phase-flux contract

The default pipeline operator remains AUSM+. `AUSMPlusFluxCalculator.calcRusanovFlux` is also
available as a local query, and `TwoFluidPipe.setRusanovInternalFluxEnabled(true)` selects it on
internal independently resolved gas/oil/water faces. Phase inputs carry total specific
enthalpy including kinetic energy. Rusanov dissipates `alpha * (rho * H - p)`, while the physical
energy flux remains `alpha * rho * u * H`. It returns consistent pressure/area metadata and a
Rusanov holdup flux. Exactly absent phase properties are unused; positive traces use the same
equations. Invalid occupied states, unrepresentable interface holdup and nonfinite outputs reject explicitly.
The [executed local-flux record](../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/rusanov-total-energy/README.md)
includes independent ideal-gas controls, dry/trace limits, default-AUSM equivalence and 324 SRK
gas/oil local queries. SRK controls explicitly convert EOS internal energy to the existing
physical-density mechanical-energy convention; they do not validate translated-EOS thermodynamics
or elapsed pooling.
Explicit updates require an appropriate Courant bound and admissible thermodynamics; there is
no unconditional stability guarantee. The operator retains nonnegative left-to-right and
right-to-left mass streams separately, carries both through Runge-Kutta stage weights, pressure
work and transactional named-component transport, and verifies that their difference equals the
net hydrodynamic flux. Pressure-only numerical energy diffusion remains a separate energy term.

Enable water/oil slip before selecting the operator:

```java
pipe.setEnableWaterOilSlip(true);
pipe.setRusanovInternalFluxEnabled(true);
pipe.setComponentTransportEnabled(true); // when evolving composition is required
```

The combined-liquid one-upwind split, AUSM pressure interpolation, reconstructed slug faces and
the current one-direction unsplit complementarity block reject this option explicitly. These are
algorithmic ownership boundaries, not automatic fallbacks. This does not repair the remaining
dry/wet pressure-moment front or qualify pools, inlet refill, physical evaporation, shutdown/restart
or hydraulic pigging.

The separate experimental `IdealGasPiggingModel` is not a `TwoFluidPipe`
closure. It couples a rigid pig to two well-mixed calorically perfect gas
control volumes with conservative moving-volume work and ideal-gas orifice
bypass. Its launcher/receiver boundary search reuses the reversal-safe
`PigMotion.advanceToPosition` API and its analytical work ledger. Its analytical,
conservation and refinement evidence cannot qualify
distributed pressure waves, multiphase moving boundaries, swept liquid,
receiver liquid capacity, residual film, shutdown/restart or severe slugging.
See [pig motion and reduced-order gas coupling](pig-motion.md).

### Stratified hydrostatic pressure moments

The immutable pressure-moment result also exposes signed phase first area moments about the pipe
centre and `getGravityPotentialEnergyPerLength(gasDensity, liquidDensity, normalGravity)` in J/m.
Normal gravity is `g*cos(inclination)`. These explicit, read-only cross-sectional energy budgets
have independent analytical/80-digit reference qualification; they add no serialized fields and
do not enter the transient solver or thermodynamic recovery. Centreline-elevation, internal,
kinetic and wall energy remain separate. See the
[executed gravity-energy record](../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/hydrostatic-pressure-moments/gravity-energy/README.md).

The opt-in geometry query `GeometryCalculator.calculateStratifiedPressureMoments(depth, diameter)`
returns immutable signed first moments `getLiquidMoment()` and `getGasMoment()` in m3, plus
`getLiquidArea()` and `getGasArea()` in m2. Depth is normal to the circular pipe cross-section.
For interface depth $h$, height $y$ above the invert and chord width
$w(y)=2\sqrt{y(D-y)}$, the definitions are

$$J_l=\int_0^h(h-y)w(y)\,dy,\qquad J_g=\int_h^D(h-y)w(y)\,dy.$$

Thus $J_l\geq0$, $J_g\leq0$, and $dJ_k/dh=A_k$. The hydrostatic contribution to
phase pressure traction is $\rho_k g\cos(\theta)J_k$ in N; the separate interface-pressure
contribution is $p_I A_k$. These are signed pressure moments about the interface,
including the gas region above it, rather than moments about the pipe invert.
The method integrates the smaller segment with positive 16-point quadrature and recovers
its complement from the exact full-section moment. Empty phases have exactly zero moment;
unrepresentable geometry fails explicitly without changing the supplied depth.

`StratifiedPressureMomentsTest` verifies independent angular quadrature, analytical half/full
sections, trace limits, complement symmetry, area derivatives, serialization and signed
finite-volume gravity/traction identities. The [executed numerical record](../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/hydrostatic-pressure-moments/README.md)
retains every case, refinement and measured opt-in query cost. The geometry query remains
side-effect free.

The paired-fraction query `calculateStratifiedPressureMomentsFromHoldups(gas, liquid, diameter)`
inverts the minority area with a relative tolerance and algebraic reflection. The pressure operator
uses this query so a positive gas or liquid trace retains its own area even when the complementary
fraction rounds to one. Recovered occupied-volume weights are checked against the existing
1e-10 closure bound and converted to geometric fractions only; conserved variables are unchanged. The historical `calculateFromHoldup` depth floor and absolute area tolerance
are unsuitable for this pressure-work adapter and are not used by it. An independent 162-section,
80-digit series inversion covers both phase limits and positive fractions down to `1e-30`; see the
[coupling record](../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/hydrostatic-pressure-moments/coupling/README.md).

**Transient qualification blocker:** with the switch enabled, the historical 12/24-cell rich-gas
ramp currently rejects the requested 0.5/0.375 s intervals after 0.25 s accepted time on both meshes.
The next face-volume sum exceeds the unchanged 1e-10 closure bound; primary-state rollback passes.
See the coupling record and executable `qualify_ramp.py`. This option has instantaneous analytical
operator evidence and must not be treated as a qualified blowdown or pooling model.

`TwoFluidPipe.setStratifiedHydrostaticPressureMomentsEnabled(true)` now couples those moments to
the finite-volume phase momentum and total-energy operators. The solved thermodynamic pressure is
the interface pressure; each face receives $F_k=\rho_k g\cos(\theta)J_k$, and its energy flux receives
$Q_kF_k/A_k$ with the same signed mass donor used by phase advection. Internal forces telescope,
closed walls retain traction without mass or energy leakage, and exact all-gas/all-liquid endpoints
need no seeded phase. `getLastStratifiedHydrostaticPressureForces()` reports inlet, internal and
outlet forces in N. The option is off by default, branches before geometry evaluation when disabled,
and restores its diagnostic during transactional trials.

The qualified circular geometry owns one gas/liquid interface and one constant diameter per face.
Simultaneous positive oil and water or a diameter step therefore fail explicitly. This coupling is
analytical/numerical operator evidence, not elapsed pool retention, terrain drainage, cooldown,
restart, severe-slugging or pigging qualification. Capillarity, waves, entrainment, separate
oil/water interfaces and predictive hydrocarbon evaporation remain outside this API. See the
[coupling record](../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/hydrostatic-pressure-moments/coupling/README.md).


## Overview

The NeqSim `TwoFluidPipe` model implements a transient two-fluid multiphase flow solver for pipeline and riser simulations. It solves phase-resolved gas, hydrocarbon-liquid, and aqueous-liquid conservation equations, enabling prediction of:

- Liquid holdup and accumulation
- Pressure drop along the pipeline
- Flow regime transitions
- Terrain-induced effects (slugging, liquid fallback)
- Heat transfer and temperature profiles

This document provides comprehensive documentation of the model's capabilities, governing equations, and usage.

The selectable closure sets are literature-inspired NeqSim implementations. Historical API names containing `OLGA` are retained for compatibility and do not claim numerical equivalence with OLGA, LedaFlow, or another commercial simulator.

## Conservation Equations

### Mass Conservation
Separate mass conservation equations are solved for gas, hydrocarbon liquid, and aqueous liquid:

| Equation | Mathematical Form | Description |
|----------|-------------------|-------------|
| Gas mass | ∂(A αG ρG)/∂t + ∂(A αG ρG vG)/∂x = ΓG | Gas phase continuity with mass transfer |
| Oil mass | ∂(A αO ρO)/∂t + ∂(A αO ρO vO)/∂x = ΓO | Hydrocarbon-liquid continuity |
| Water mass | ∂(A αW ρW)/∂t + ∂(A αW ρW vW)/∂x = ΓW | Aqueous-liquid continuity |
| Phase transfer | ΓG + ΓO + ΓW = 0 | Flash-based transfer with inventory limits |

Where:
- αG, αO, αW = gas, oil, and water volume fractions (holdup)
- A = pipe cross-sectional area [m²]
- ρG, ρO, ρW = phase densities [kg/m³]
- vG, vO, vW = phase velocities [m/s]
- ΓG, ΓO, ΓW = phase mass sources [kg/(m·s)] in the finite-volume implementation

#### Flash-driven phase identity

`ThermodynamicCoupling` identifies phases by `PhaseType`; it does not assume gas, oil, or aqueous
phases occupy fixed array positions. A gas + oil + aqueous PT flash aggregates both liquid phases
in the equilibrium-liquid target. For condensation, the new liquid is split using equilibrium oil
and aqueous **mass** contributions. The current hydrodynamic water cut is intentionally not used at
phase appearance because a gas-only cell contains no information about the identity of its first
liquid.

For evaporation, oil and water withdrawals are distributed from the actual conservative phase
inventories. Each withdrawal is bounded by `phase mass / relaxation time`, so an absent phase cannot
evaporate and no phase can be removed faster than the relaxation step permits. The immutable
`PhaseMassTransfer` result reports gas, oil, and water sources in kg/(m s), together with flash
convergence and applicability metadata.

Transferred momentum uses donor velocity: condensing gas gives each receiving liquid gas momentum,
while evaporating oil and water give the gas their respective liquid momenta. Transfer-only gas,
oil, and water momentum sources therefore sum to zero. This closure preserves phase and total mass
and mixture momentum. Full named-component transport is available through the opt-in conservative
component mode described below.

`FlashTable` stores the same aggregate liquid fraction, oil/aqueous liquid mass split, and gas/liquid
molar masses as the rigorous flash path. Interpolated liquid identity fractions are clamped and
renormalized; an identity that is absent at all surrounding grid points remains exactly zero.

### Conservative named-component transport

Call `setComponentTransportEnabled(true)` before `run()` to initialize independent component
inventories in every physical cell and each gas, oil, and aqueous phase. The default remains `false`
for backward compatibility.

For cell $i$, phase $k$, and named component $c$, the conserved inventory is
$M_{i,k,c}$ [kg]. For an accepted hydrodynamic substep, the component face flux is

$$
F_{f,k,c} = \dot m_{f,k}Y_{upwind(f,k),k,c},
$$

where $\dot m_{f,k}$ is the integration-weighted phase mass flux already used by the phase
continuity equation. The upwind state follows the sign of every face flux. The inlet stream supplies
positive-flow inlet composition and enthalpy. At the low-level prescribed-state inlet, each positive
phase velocity also retains the supplied face area for mass, advective momentum and energy transport;
each negative phase velocity uses the first physical cell's area and donor properties. Pressure
traction always uses the interior cell area and phase holdups, independently of donor geometry.
A negative prescribed inlet rate is physical outflow:
the first finite-volume cell supplies phase holdup, density, composition and enthalpy. A common signed
face velocity preserves that cell phase split and reproduces the requested total mass rate exactly;
the external feed is not reflashed to manufacture an outflow mixture. Inlet pressure traction remains
owned by the interior phase fractions and the independently evaluated face pressure. For a pressure
outlet that physically permits fallback,
`setOutletBoundaryFluid(fluid)` supplies an independent flashed external donor and
`setAllowOutletPhaseBackflow(true)` enables signed phase transport. Reversed phases use that donor's
phase composition, density, and enthalpy while retaining the signed face speed and independent outlet
pressure traction. Integrated boundary component masses use the same Euler, Runge-Kutta, or IMEX
stage weights as the accepted phase update.

For a conservative transient `CONSTANT_PRESSURE` inlet, pressure traction and advective transport now
have separate explicit owners. The flashed external reservoir supplies composition, density,
enthalpy and acoustic impedance for inflow; the first pipe cell supplies those properties for
outflow. Each phase uses the signed one-sided compatibility relation

$$
u_k^*=\frac{Z_{k,e}u_{k,e}+Z_{k,1}u_{k,1}+p_e-p_1}{Z_{k,e}+Z_{k,1}},
\qquad Z_k=\rho_k c_k,
$$

with a stationary external reservoir and a subsonic acoustic cap. This is a pressure-reservoir
boundary, not an orifice model. `setInletBoundaryFluid(...)` optionally supplies a defensive
reservoir copy. That isolated copy is flashed once per new prescribed pressure and reused across
the internal solver stages; `getPressureInletFlashCount()` exposes the cumulative count. A live
connected inlet stream remains uncached and is reflashed at every boundary application so an
external stream mutation cannot leave stale thermodynamics.
`getInletFacePressure(unit)` exposes the accepted mechanical face pressure, including closed-wall
hydrostatic half-cell head, so a restart ramp can begin without an artificial traction step. No
physical cell inventory is replaced. The same flashed donor is used by phase, named-component and
energy ledgers.

`TwoFluidConservationEquations.getLastBoundaryPhaseMomentumFluxes()` reports total phase momentum
flow at inlet and outlet, while `getLastBoundaryPhasePressureForces()` isolates pressure traction
from donor advection. Both use gas/oil/water columns and the inlet-to-outlet finite-volume sign
convention. The diagnostics include optional stratified pressure moments when enabled; they are
boundary-flux evidence, not a complete external-force momentum residual.

For a top-side blowdown connection that physically discharges gas while retaining liquid, call
`setGasOnlyOutletTakeoff(true)` with a constant-pressure outlet. Gas keeps the ordinary signed
mass/component/enthalpy boundary contract. Oil and water retain their pressure and hydrostatic
traction, but their external mass, component and advected-energy fluxes are exactly zero; internal
liquid drainage between cells remains active. In the coupled pressure correction, only gas is
rescaled to close the outlet-cell volume, so the pressure boundary cannot remove or create retained
liquid. This is a phase-selective takeoff contract, not a separator, level controller, valve-area
model or evaporation closure. Any pressure-projection gas inflow, including repressurization, requires an explicit
external donor through `setOutletBoundaryFluid(...)`; the step fails instead of assigning pipe-side composition or
enthalpy to an unspecified reservoir.

With component transport and mass transfer enabled, each RHS evaluation flashes the conserved
local component composition. Its equilibrium gas **mass fraction** sets the transfer target,
`(totalCellMass * equilibriumGasMassFraction - currentGasMass) / relaxationTime`. Hydraulic slip
can change phase residence inventories without creating an equilibrium driving force. The legacy
source without component transport still uses the reference-fluid no-slip volume fraction; it is
an approximation and is unsuitable for preserving equilibrium in a slipping mixture.

In the conservative-energy Euler route, a dry gas/oil grid instead relaxes each conserved
phase/component inventory toward the local flashed target. For component $c$ in cell $i$,
$$S_{i,o,c}=(M^{eq}_{i,o,c}-M_{i,o,c})/(L_i\tau),\qquad S_{i,g,c}=-S_{i,o,c}.$$
Here $S$ is in kg/(m s), $M$ is in kg, $L_i$ is cell length in m, and $\tau$ is the
existing relaxation time in s. The equilibrium phase masses are scaled to the cell's conserved
total mass. A source-only Euler step with $\Delta t\leq\tau$ is a convex component-inventory
update; combined transport still requires its ordinary CFL, admissibility and balance checks.
No component inventory is clipped. Each signed component transfer carries its actual donor
velocity, including counter-transfer at zero net phase mass. Total energy retains its existing
single owner; latent/compositional heat is diagnostic and is not added again to conservative energy.

This corrects a limitation of assigning every kilogram of new liquid its final equilibrium
composition: an already heavy-enriched liquid may need very little additional heavy material
even while considerable light material condenses. The new component targets are still an
approximate relaxation closure, not a predictive hydrocarbon evaporation rate.

The source-only disappearance control in `HydrocarbonComponentRelaxationTest` uses a
50 bara gas target at 480, 500 and 520 K. Starting from retained oil, one Euler step
of exactly the prescribed relaxation time transfers every oil component to gas with
no liquid residue, preserves named-component totals and total momentum, and dissipates
kinetic energy through donor mixing without adding internal transfer energy. These
hot, frozen-target controls qualify the algebraic endpoint, not seabed heat supply or
an elapsed physical evaporation time. A 330 K trial remained two-phase under the EOS
and is not a liquid-free target.

Other routes retain their mapped flash-driven phase transfer: evaporation withdraws the donor
oil or water composition and condensation uses the receiving equilibrium phase composition.
The dry component-target path declines the whole grid when either conserved aqueous inventory
or an equilibrium aqueous phase has positive mass, including trace mass. The distinct aqueous
finite-rate closure is unchanged. No additional user switch is required.

The public `TwoFluidRichGasDragQualificationTest` now executes the original 5 km, ID 1.0148 m,
six-component SRK/classic terrain fixture through its entire 120 s prescribed outlet-pressure
ramp (150 to 10 bara), with a closed inlet, adiabatic walls and the approximate 30 s relaxation.
The corrected-source replay from base `7197827e8e9fd88a47f26305db8963c9c4e7328e` gives:

| Mesh / outer interval | Accepted time (s) | Oil inventory (t) | Oil carried out (t) | Mean cell pressure (bara) |
|---|---:|---:|---:|---:|
| Original 12 cells / 0.25 s | 120 | 50.121744 | 5.598652 | 34.997047 |
| Original 12 cells / 0.125 s | 120 | 50.099465 | 5.581601 | 35.028743 |
| Original 24 cells / 0.125 s | 120 | 49.466914 | 6.153514 | 35.436410 |

The outlet **boundary** reaches 10 bara, while distributed inventory remains above it. Completing
this interval therefore does not establish a settled 10 bara pipeline. The historical level-outlet
12-cell/0.125 s case still rejects an inadmissible liquid velocity at 35.625 s with full rollback.
Its 0.25 s counterpart reaches 120 s with 49.909212 t calculated oil. No retained-pool, same-gas
inlet-refill, realistic seabed heating or predictive depletion-time qualification follows from these
adiabatic numerical regressions. This source correction resolves the material heavy-component
target deficit; it does not close the separate refinement and full-cycle gates.

An initially empty phase may advect within the substep that creates it when stage-frozen
component sources provide its composition. All outgoing faces together must fit within that
cell's old plus same-stage-created phase mass; incoming face mass cannot fund another departure
in the same step. Existing phases retain their old upwind composition. No phase inventory is
seeded, and the source is counted exactly once. Missing, nonfinite, inconsistent, or insufficient
sources reject the complete component candidate without changing its inventory or ledgers.
Frozen component sources must reproduce each hydrodynamic phase source and sum to zero across
phases for every named component in each cell. Equal total phase transfers alone cannot authorize
conversion of one chemical component into another. Source-funded outlet transfers enter the same
component boundary ledger as existing-phase transport.
The conservation report records signed net outlet component transfer. Downstream stream publication
contains only positive outbound component transfer; external donor material entering the pipe is not
published as negative product flow. Missing donor composition, a changed component slate, or an
unsupported donor phase rejects the complete component candidate. This transport contract does not
qualify a full blowdown, terrain pooling, restart, or predictive hydrocarbon transfer rate.

The interphase source balance is

$$
\sum_{k\in\{G,O,W\}} \Delta M_{i,k,c}^{transfer}=0
$$

for every component. After transport, the component sums must match the accepted hydrodynamic phase
inventories within `componentConservationTolerance`; the implementation only removes floating-point
round-off and throws if a material mismatch would require a projection. The absolute synchronization
error allowance of `1e-10 kg` is not a phase-disappearance cutoff: positive trace inventories receive
the same bounded phase-mass synchronization as larger inventories instead of being discarded.
An empty component phase remains empty when hydrodynamic round-off is within that allowance;
the synchronization never invents components. A phase/component mismatch beyond the unchanged
allowance rejects the component substep without changing its accepted ledgers. Cell PT flashes are then
built from total conservative named-component inventories. These flashes update density, viscosity,
sound speed, phase identity, and phase enthalpy but never overwrite the conserved inventories.

The interphase energy closure evaluates phase-specific partial component enthalpies at the cell
pressure and temperature. For one accepted transfer,

$$
Q_{latent,i}=-\sum_k\sum_c \Delta M_{i,k,c}^{transfer}\bar h_{i,k,c}.
$$

Positive $Q_{latent}$ is heat released into the fluid sensible-energy equation; negative values
consume sensible energy. This term is exposed in both
`TwoFluidComponentConservationReport.getInterphaseLatentHeatEnergyJ()` and
`TwoFluidThermalEnergyBalanceReport.getLatentHeatEnergyJ()`. It is included exactly once in the
thermal residual.

```java
pipe.setComponentTransportEnabled(true);
pipe.setComponentConservationTolerance(1.0e-8);
pipe.setStoreComponentConservationHistory(true);
pipe.run();

pipe.runTransient(0.1, UUID.randomUUID());
TwoFluidComponentConservationReport components =
    pipe.getLastComponentConservationReport();
double[] co2Gas = pipe.getComponentMassFractionProfile(
    TwoFluidComponentConservationReport.Phase.GAS, "CO2");
double outletCo2 = pipe.getOutletComponentMassFraction(
    TwoFluidComponentConservationReport.Phase.GAS, "CO2");
String json = components.toJson();
```

`TwoFluidComponentConservationHistory` retains time-aligned immutable reports when history storage
is enabled. All array getters return defensive copies. The same APIs are directly accessible from
Python through JPype; `devtools/neqsim_dev_setup.py` imports the pipe, reports, history, and phase
enum into the standard notebook namespace. The public report constructor rejects missing or
duplicate component names, inconsistent phase/component/cell dimensions, and non-finite diagnostic
values before an invalid report can cross the Java or JPype boundary.

The downstream stream now receives the **accepted interval-average component flows**, not the
current inlet composition. For component `c`, its exported mass flow is
`getOutletBoundaryMassKg()[c] / getElapsedTimeSeconds()`. The publisher checks that the component
and phase ledgers cover the same interval and carry the same total mass before replacing the
outlet fluid. Component names determine the composition mapping even if the inlet template is
reordered. A TP flash at the final outlet pressure and temperature preserves these total component
flows; the equilibrium phase split can differ from the hydrodynamic phase transports recorded in
the phase report. A closed outlet publishes zero flow.

`TwoFluidComponentTransport.createOutletFluid` exposes this construction for callers of the
component transport API. It returns an independent fluid, rejects a changed molar-mass basis, and
does not mutate the accepted transport or its template. Tests check a delayed inlet composition
front, reordered components, unequal gas/oil/water outlet flows, downstream reflashing,
serialization, closed outlets and invalid inputs.

Each component substep also stages inventory and all boundary/source/latent-heat diagnostics
privately. Only a completely verified substep replaces the accepted component state; failed
boundary, flash, source, synchronization or finite-value checks discard the candidate. This fixes
ledger contamination when a later face or endpoint rejects after an inlet transfer was evaluated.
The component substep alone does **not** make the default complete `TwoFluidPipe.runTransient`
call transactional. The separately selected
[complete pipe transaction](#complete-transient-transactions-and-experimental-unsplit-execution)
provides outer-call rollback within its documented snapshot contract.

#### Validated scope and fail-loud boundaries

- At least two named components and an unchanged component slate are required after `run()`.
  Component order may differ because identity is canonicalized by name.
- Gas, hydrocarbon liquid, and aqueous phases are supported. A non-negligible unsupported flash
  phase or a phase transfer whose receiving equilibrium phase is absent throws.
- Positive inlet flow, negative inlet outflow, positive outlet outflow, closed boundaries, and signed
  internal-face reversals are supported. Each signed inlet component and phase transfer is recorded in
  the inlet ledger. Reverse inflow through the outlet is rejected unless an explicit validated
  outlet-boundary donor has been supplied.
- Direct oil-water component transfer is not inferred. Oil/water transfer must be represented
  through the validated gas-mediated flash closure.
- First-order upwind component advection is bounded under the hydrodynamic CFL step. Any negative
  component inventory, phase/component synchronization error, or non-closing component ledger
  above tolerance throws instead of being hidden by renormalization.
- The energy report covers the implemented sensible, Joule-Thomson, ambient, and
  composition-dependent interphase latent terms. Pressure-work and kinetic-energy storage remain
  outside that post-step thermal diagnostic.

The one-phase gas limit is regression-tested against the validated `PipeFlowSystem` conservative
species pulse. On a compact 2 m case, coarse and jointly refined grids/timesteps must keep the outlet
nitrogen mass fraction within 0.08 absolute mass fraction of the reference; refinement may not move
away by more than 0.01. This stated margin accounts for different hydraulic grids and explicit
versus implicit first-order transport. A closed SRK-CPA water-dew-point transition separately checks
every component, cell-wise equal/opposite phase transfer, phase mass, boundedness, deterministic
history, and the latent-inclusive thermal residual. Engineering applications should repeat mesh and
time-step refinement at their own length, velocity, phase split, and event duration.

#### Coupled slug/component/phase/thermal contract

The conservative Lagrangian slug/film flux can be combined with named-component transport,
flash-driven phase transfer, and the thermal equation. Component source compositions and their
partial-enthalpy latent source are frozen at the same Runge-Kutta stage as the hydrodynamic phase
source. This matters when a moving slug/film interface advects composition between the source
evaluation and the accepted update: a second post-advection flash may no longer contain a phase
whose appearance or disappearance has already been accepted. For a disappearing phase, its donor
composition is evaluated as a forced single-phase thermodynamic state at the same cell pressure and
temperature; receiving-phase composition still comes only from the equilibrium source-stage flash.

`TwoFluidPipeCoupledCapabilityTest` seeds a deterministic in-domain marker in a closed four-cell
wet-gas pipe just above its calculated water dew point, selects conservative film coupling, and
cools the wall. Over 0.05 s, three outer-step partitions close phase/total mass, every named-component
ledger, cellwise interphase transfer, and the wall/latent thermal residual. With trace inventories
preserved and closed boundaries imposed at external faces, the regression checks
outer steps of 0.05, 0.025, and 0.0125 s. Coarse-to-middle sensitivity must
stay below 10% for aqueous-water transfer, latent heat, temperature response,
and marker displacement. Middle-to-fine sensitivity must stay below 12% for
water transfer and latent heat and below 10% for temperature and displacement;
coarse-to-fine marker displacement must agree within 15%. The current fine-pair
water and latent-heat sensitivities are 10.87% and 10.15% respectively. This
short near-dew-point case checks coupling and balance, not a converged phase-
appearance rate for an engineering application.
Outer reporting boundaries truncate the adaptive internal CFL steps, so adjacent
differences need not decrease monotonically. The tracked
slug ages by exactly 0.05 s and retains its length on every partition. Transactional and ordinary
execution retain identical results on the same partition. This is a
coupling and conservation regression around a seeded marker, not evidence for spontaneous slug
initiation, sustained severe-slug cycles, or experimental slug-load accuracy.

This four-way coupling is currently validated only with the single-stage Euler integrator.
Conservative slug/film transport plus named-component phase transfer rejects multi-stage methods
before state mutation because a phase that appears within an intermediate stage requires a
stage-local component inventory. Other named-component advection cases retain their documented
Euler, Runge-Kutta, and IMEX stage-weighted paths.

Signed outlet backflow with named-component transport requires an independently supplied external
state through `setOutletBoundaryFluid(...)`, configured before signed flow is enabled. The outlet must
be a pressure boundary. The implementation never infers external composition or enthalpy from the
last interior cell. Without the donor, either setter order fails before steady or transient state can
change. The synthetic rich-gas qualification depressurizes for 40 s and then ramps the external
pressure to exercise actual same-gas fallback while mass, named-component, and full-energy ledgers
close. It is boundary-contract evidence, not complete blowdown/refill or evaporation-rate validation.

### Momentum Conservation
Separate momentum equations for each phase:

| Component | Implementation |
|-----------|----------------|
| Gas momentum | Full 1D momentum with wall shear, interfacial shear, pressure gradient |
| Liquid momentum | Full 1D momentum with wall shear, interfacial shear, pressure gradient |
| Wall friction | Pipe roughness-based (Colebrook/Blasius correlations) |
| Interfacial friction | Flow-regime dependent correlations |

#### Optional stiff dispersed-bubble drag

`setEnableStiffBubbleDrag(true)` opts into the dimensionally correct Schiller-Naumann
dispersed-bubble force and a conservative local implicit source solve. For a spherical bubble
population,

$$
F_i=\frac{3}{4} C_D \rho_L \alpha_G \frac{A}{d_b}
(v_G-v_L)|v_G-v_L|,
\qquad a_i=\frac{6\alpha_G}{d_b},
\qquad f_i=\frac{C_D}{4}.
$$

Bubble and dispersed-bubble regimes use the explicit algebraic diameter closure

`d_b = min(2 sqrt(0.725 sigma_b / (g |rho_L-rho_G|)), f_D D)`.

The defaults $\sigma_b=0.02$ N/m and $f_D=0.20$ preserve the historical calculation. Change the
fixed values, or explicitly use each section's thermodynamic phase-property surface tension, through
the public pipe API:

```java
pipe.setBubbleSurfaceTension(0.025);
pipe.setMaximumBubbleDiameterFraction(0.15);
pipe.setUseLocalBubbleSurfaceTension(true);
```

Local mode uses the surface tension already stored for each section by the thermodynamic coupling;
the default remains fixed for compatibility. This single algebraic scale does not model a
bubble-size distribution, deformation, coalescence, breakup, or turbulent-dissipation dependence.

The source operator solves the active gas and combined-liquid momenta by backward Euler and applies
one half-step on each side of the transport update. It conserves total active-phase momentum to
roundoff, decreases slip and kinetic energy, removes exactly absent phases instead of applying a
mass floor, and partitions the liquid impulse by active oil/water mass so existing oil-water slip is
preserved. The source evaluation is local and retains no stage history.

This mode is opt-in for migration compatibility. The legacy force scaling remains the default
because the corrected closure, although numerically stable, is not yet quantitatively validated by
the public Tengesdal severe-slugging benchmark. That comparison was made when the benchmark still
asserted a riser-head-scaled pressure swing, which has since been shown to come from a saturated
minimum-slip bound rather than the momentum balance, so the recorded pass counts predate the
rebased acceptance bounds and the comparison has to be repeated before it means anything. These
results indicate a remaining closure or regime-transition limitation rather than a stiff-source
instability.

##### Deformation and interface mobility

For dilute bubbles in a heavier, continuous liquid, the corrected source can use the
[Tomiyama et al. (1998) correlations](https://doi.org/10.1299/jsmeb.41.472). Select the
interface condition explicitly. NeqSim does not infer contamination from composition.

```java
import neqsim.process.equipment.pipeline.twophasepipe.closure.InterfacialFriction.BubbleDragModel;

// On a configured TwoFluidPipe, use a measured 4 mm equivalent diameter.
pipe.setEnableStiffBubbleDrag(true);
pipe.setBubbleDragModel(BubbleDragModel.TOMIYAMA_CONTAMINATED);
pipe.getBubbleSizeClosure().setPrescribedDiameter(0.004);
pipe.setUseLocalBubbleSurfaceTension(true);
```

The model setting affects only corrected bubble and dispersed-bubble forces. Schiller–Naumann
remains the default. A prescribed diameter affects both force scalings and the interfacial area,
and is capped at the configured fraction of pipe diameter. Set it to zero to restore the
algebraic estimate. This distinction matters because the uncapped algebraic estimate implies
a constant Eötvös number of 2.9. Use measured sizes to vary deformation independently.

For slip $w=u_G-u_L$, use the liquid dynamic viscosity $\mu_L$ in Pa s, equivalent diameter
$d_b$ in m, and the same fixed or local surface tension $\sigma$ in N/m as the size closure.

$$
Re_b=\rho_L |w| d_b / \mu_L,\qquad Eo=g(\rho_L-\rho_G)d_b^2/\sigma,
$$

$$
C_D Re_b=\max\left[\min\left(K(1+0.15 Re_b^{0.687}), B\right),
\frac{8}{3}\frac{Eo}{Eo+4} Re_b\right].
$$

| Model | K | B |
|---|---:|---:|
| `TOMIYAMA_PURE` | 16 | 48 |
| `TOMIYAMA_SLIGHTLY_CONTAMINATED` | 24 | 72 |
| `TOMIYAMA_CONTAMINATED` | 24 | No cap |

Evaluating shear as $\mu_L (C_D Re_b)w/(8d_b)$ gives a linear viscous limit and exactly
zero force at rest. The implicit step brackets the new slip magnitude between zero and its
initial value. The resistance is nonnegative and nondecreasing in slip magnitude, so the
backward Euler residual is strictly increasing. Bisection stops when the midpoint rounds to
an endpoint or after 100 iterations. The momentum exchange is internal to the cell.

**Evidence and limits.** The [single air-bubble seawater experiments](https://www.witpress.com/Secure/elibrary/papers/MT03/MT03014FU.pdf#page=12)
in *Marine Technology V* (2003), p. 156, series SC-1 through SC-21, report rounded
$Re_b$, $Eo$ and $C_D$. At those 21 points, mean absolute drag-coefficient error is 0.560
for Schiller–Naumann and 0.271 for the contaminated model. Both underestimate the mean
drag. The comparison uses the reported dimensionless inputs without fitting. It tests
the drag law only. It does not validate predicted bubble sizes, dense swarms, hydrocarbon
pipeline pressure losses or severe slugging. The implementation uses gravity magnitude
and omits effective acceleration corrections, breakup and coalescence.


#### Optional virtual-mass coupling

`setEnableVirtualMassForce(true)` enables a local added-inertia coupling between gas and combined
liquid momentum. After the complete uncoupled finite-volume right-hand side is assembled, the model
computes

$$
K=C_{vm}\alpha_G\rho_L A,
\qquad
F_{vm,G}=\frac{-K(a_{G,0}-a_{L,0})}
{1+K(1/m_G+1/m_L)},
\qquad F_{vm,L}=-F_{vm,G}.
$$

Here $a_{k,0}=(d(m_kv_k)/dt-v_kdm_k/dt)/m_k$ is obtained from the current integration-stage
state and its complete uncoupled rate. The operator retains no velocity history, so repeated RHS
evaluations and rejected integrator stages cannot change a later evaluation. For gas-oil-water
flow, the combined liquid correction is partitioned between oil and water by conservative liquid
mass, preserving mixture momentum without creating oil-water transfer. Coupling tends continuously
to zero when either phase inventory is absent.

The default $C_{vm}=0.5$ is the spherical-bubble value. It is not a universal calibration for slug,
churn, or annular flow, and enabling it does not establish accuracy parity with a commercial
multiphase simulator. Validate the coefficient and transient response against applicable public or
project data before engineering use.

### Energy Conservation

| Feature | Description |
|---------|-------------|
| Mixture stored energy | Phase internal plus kinetic energy; gravity is a work source |
| Joule-Thomson effect | Legacy thermal correction; conservative recovery uses the EOS response |
| Multi-layer heat transfer | RadialThermalLayer and MultilayerThermalCalculator classes |

The conventional steady temperature solve estimates equilibrium heat capacity and
Joule-Thomson response by finite differences of flashed specific enthalpy,
including latent heat through phase changes, and accounts for elevation work.
For an explicit cell-face mesh with a prepared pure gas/liquid PH inlet, no
separate pressure specification, no wall heat or electrical heating, and
energy, Joule-Thomson and equilibrium mass transfer enabled, use the static
energy balance instead. At each centre and the outlet face, recover the phase
split and temperature from the local solved pressure and
$h = h_{\mathrm{in}} - g(z-z_{\mathrm{in}})$, with specific enthalpy in J/kg
and elevation in m relative to the physical inlet face. This omits kinetic
energy changes and does not apply to frozen phases. The transient thermal
handoff uses the steady reference fluid. By default, the transient momentum
operator calibrates a correction at an unchanged steady boundary to hold the
initial state; `setSteadyConsistentTransient(false)` disables it. A cell drops
the whole correction when its gas-liquid regime changes, and drops the relative
oil-water part (keeping the combined liquid force, split by mass) when only its
oil-water regime changes, because that part balanced an oil-water drag that no
longer applies (equinor/neqsim#5046). A liquid-full
line selects the coupled pressure-momentum solve unless
`setEnableCoupledPressureMomentum(...)` was explicitly set. Recheck phase and
energy balances when either option is changed for a specific application.

Set spatial ambient temperatures with `setSurfaceTemperatureProfile(profile, "C")`
or `setSurfaceTemperatureProfile(profile, "K")`. The single-argument setter and
profile getter use absolute Kelvin. A 5–8 °C seawater boundary is 278.15–281.15 K;
passing 5–8 to the legacy setter represents a cryogenic boundary and warns below
100 K. See [profile units and the wet-gas riser regression](../wiki/two_fluid_model.md#surface-temperature-profile-units).

#### Opt-in conservative transient thermodynamic recovery

Issue [#4595](https://github.com/equinor/neqsim/issues/4595) identifies a gap in the legacy
post-step sensible-temperature route: a uniform-temperature adiabatic blowdown can transport
enthalpy out while leaving published temperature unchanged. A clean mass ledger or the legacy
thermal report does not detect the resulting disagreement between stored total energy and the
published pressure, temperature and phase inventories.

Select `setUseConservativeEnergyRecovery(true)` before `run()` to use the experimental
conservative route. This option initializes named-component inventories, including a
single-component fluid, and stages each requested transient interval on a private pipe copy.
Recovery failure or an incomplete interval rejects the entire interval without publishing its
cells, inventories, clocks or reports. The default remains the legacy route.

An accepted, converged steady state that has not advanced transient time can instead call
`prepareConservativeEnergyTransientFromSteadyState()`. This controlled handoff does not rerun
the steady solve or alter its pressure, temperature, holdup, phase-velocity or conservative
section-energy fields. It initializes named-component inventories from the accepted phase
inventories, selects coupled Euler with the energy equation, and disables the default transient
slug tracker. Film transfer, multilayer heat transfer, upstream compressible storage, the
experimental unsplit solver, split slug force and stiff bubble-drag modes remain incompatible
and fail before the handoff changes state. Directly changing the energy owner with
`setUseConservativeEnergyRecovery(...)` after initialization remains rejected.

For each accepted cell, common pressure $p$ and temperature $T$ are recovered from fixed cell
volume $V$ and total energy $E$, retaining each gas, oil and aqueous component inventory and
phase momentum:

$$\sum_k\frac{m_k}{\rho_k(p,T,Y_k)}=V$$

$$\sum_k m_k e_k(p,T,Y_k)=E-\sum_k\frac{q_k^2}{2m_k}$$

Here $m_k$ is phase mass in kg, $Y_k$ its transported component mass fractions, $\rho_k$ phase
density in kg/m³, $e_k$ phase specific internal energy in J/kg, and $q_k$ phase momentum in
kg·m/s. Exactly absent phases contribute zero and cannot carry momentum. Phase properties use
the supported forced-phase EOS at that phase's own composition. A bulk equilibrium VU flash
must not restore hidden phases or redistribute finite-rate phase inventories.
The conservative slot explicitly reapplies its requested gas/liquid root at every nonlinear trial.
The diagnostic label can change along a continuous dense root. For example, dry SRK can retain
the oil label beyond the generic $V/B=1.75$ cutoff, then label the same branch gas on a
supercritical isotherm. The solver therefore uses the transported phase slot to choose the branch.
Positive isothermal compressibility, a nonsingular volume/energy Jacobian, finite properties and a decreasing
Newton residual remain mandatory.

The energy equation owns total-enthalpy and phase kinetic-energy face transport, including the
accepted pressure-correction mass transfers, and gravitational work. Heat exchanged with the
wall or deposited electrically is added once to that conservative energy. The recovered state
does not receive another sensible-advection, Joule–Thomson, latent-heat or gravity temperature
correction. Mass transfer remains the existing empirical closure; conservative recovery does
not make its relaxation time a measured evaporation rate. Simple-wall exchange uses the
existing backward-Euler two-node model with a local phase-mass-weighted $C_v$ capacity;
the heat increment enters total energy before a fresh nonlinear EOS recovery. This is a
linearized thermal coupling requiring time-step refinement for strongly varying properties.
The prescribed outlet pressure acts at the external momentum face; it does not project
the last physical cell onto a reservoir pressure or remove mass without its enthalpy.

##### Opt-in finite-rate hydrocarbon-pool transfer

`HydrocarbonPoolTransfer` replaces the arbitrary gas/oil relaxation time with an explicit,
parameterized rate law while retaining the same component, momentum and total-energy owners.
For configured component $i$,

$$\Gamma_{i,o}=\frac{k_i w_i}{A}\left(m_{i,o}^{eq}-m_{i,o}\right),\qquad
\Gamma_{i,g}=-\Gamma_{i,o}$$

where $k_i$ is the supplied overall coefficient in m/s, $w_i$ is the configured interface area
per pipe length, $A=\pi D^2/4$ is volume per pipe length, and the parenthesized
inventory difference is in kg/m. The local flash supplies the target but not the rate. Each
component is limited by its actual donor inventory over the accepted Euler interval; exactly
opposite gas/oil sources preserve component mass and donor momentum.

The constructor also requires a nonnegative evaporation enthalpy for each configured component
and a maximum heat supply in W/m. The signed model heat is
$\dot q/L=\sum_i \Gamma_{i,o}\Delta h_{vap,i}$; net endothermic transfer is scaled when its
demand exceeds the supplied limit. This is a kinetic limit only. The conservative total-energy
equation still owns stored energy and temperature recovery, so no second latent source is added.
Use positive infinity only for an explicitly isothermal/unlimited-heat sensitivity.

```java
String[] species = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-heptane"};
double[] k = {2e-4, 2e-4, 1e-4, 8e-5, 5e-5, 2e-5}; // m/s
double[] dhVap = {5.1e5, 4.9e5, 4.3e5, 3.8e5, 3.5e5, 3.2e5}; // J/kg
pipe.setUseConservativeEnergyRecovery(true);
pipe.setIncludeMassTransfer(true);
pipe.setHydrocarbonPoolTransfer(
    new HydrocarbonPoolTransfer(species, k, dhVap, 0.5, 100.0)); // 100 W/m available heat

// Stationary/slowly draining terrain-pool screening:
pipe.setHydrocarbonPoolTransfer(
    HydrocarbonPoolTransfer.forHydrostaticPool(species, k, dhVap, 100.0));

// Flowing stratified shutdown/refill screening:
pipe.setHydrocarbonPoolTransfer(
    HydrocarbonPoolTransfer.forStratifiedFlow(species, k, dhVap, 100.0));
```

Configure the closure before the first transient interval. It requires dry gas/oil component
inventories, conservative-energy Euler, mass transfer, and disabled slug tracking; aqueous-film
transfer remains a separate owner. `getLastHydrocarbonPoolTransferResult()` exposes cell-wise rate
constants, interface areas, pre-limit heat, heat scales and donor-limit activation. The hydrostatic
option uses the existing volume-preserving horizontal-surface reconstruction for each inclined cell.
A zero-area gas cell with a positive equilibrium oil target uses that target geometry only for the
appearance step. The reconstruction retains the leading-edge depth of representable inclined trace
wedges, including the qualified `1e-30` holdup case in a 416.67 m cell. If a still smaller accepted
trace is below floating-point relative-volume resolution, the result reports
`getUnresolvedTraceAreaFallback()` and uses the local stratified chord area; it does not delete, seed
or clip component inventory. This last-resort subgrid regularization is not evidence for an annular
film, slug front or moving-pig interface.

For a flowing stratified state, `forStratifiedFlow(...)` uses the circular cross-sectional chord
at the accepted cell-average holdup, extended along the cell arclength. It preserves integrated
area and paired component rates when a uniform physical state is subdivided, including nonuniform
cell lengths and active heat limits. The equilibrium oil target supplies the chord for first
appearance without seed inventory; full liquid has zero gas/oil interface. This is a different,
explicit area assumption from `forHydrostaticPool(...)`. Reconstructing an independent horizontal
puddle in every flowing cell makes numerical cell length a physical kinetic parameter: a 400 m,
unit-diameter section at 0.01 holdup and 0.03 rad has 13.990 m2 static area as one cell, but
34.626 m2 as eight equal cells. Neither value is a flowing-interface prediction. Keep the static
factory for stationary reconstructions and validate its cell volumes against a common physical
free surface before comparing subdivisions.
Horizontal reconstruction scales its search bracket with circular-segment trace depth rather
than imposing a liquid floor. Independent controls retain positive volume and chord area down
to `1e-300` holdup under the unchanged relative-volume tolerance.

The analytical gates cover zero drive/area, independent species conductance, donor and heat limits,
unseeded oil appearance, exponential time-step refinement, component conservation and conservative
pipeline integration. Coefficients and evaporation enthalpies are user inputs. Until they are
calibrated and then validated against independent public multicomponent rate data, this capability
is a conservative parameterized screening model—not a predictive pool-depletion, physical restart,
severe-slugging or hydraulic-pigging qualification.

#### Film-model interphase transfer

`FilmInterphaseTransfer` replaces the relaxation time with non-equilibrium transfer rates from the
multicomponent film model of the fluid-mechanics package. The model, its settings, verification, measured
effects and limits are described in
[Non-equilibrium two-phase pipe flow](non-equilibrium-two-phase-pipe-flow.md).

```java
pipe.run();
pipe.prepareConservativeEnergyTransientFromSteadyState();
FilmInterphaseTransfer film = new FilmInterphaseTransfer();
film.setUpdateInterval(300.0);          // s; hold the film coefficients of a cell this long
pipe.setFilmInterphaseTransfer(film);   // replaces the relaxation-time source
pipe.runTransient(60.0, id);
```

It requires conservative-energy Euler with component transport and mass transfer, no slug tracking and no
other finite-rate closure, and dry gas/oil of hydrocarbons and inert gases.

The wall state can be initialized before `run()` with
`setInitialWallTemperatureProfile(profile, "K")` (or `"C"`). The profile must match the physical
cell count, is defensively copied, and is retained through accepted event intervals, serialization
and transactional rollback. `getWallTemperatureProfile()` now returns a defensive copy. A new
steady `run()` deliberately reapplies the configured initial wall state; clearing the configuration
restores the steady-conduction default. When the multilayer model is active, the single configured
temperature for each cell initializes every radial layer in that cell uniformly. The radial layers
then evolve independently, and a new steady `run()` clears the prior evolved layer inventory.

The declared finite-heat rich-gas cycle completes 780 s on 12 and 24 cells with 100 W/m available
evaporation heat: 120 s gas-only blowdown, 120 s closed settling, a 420 s same-composition
pressure-reservoir ramp to 150 bara with the outlet closed, then 120 s closed hold. The current run explicitly uses
`forStratifiedFlow(...)`, a 26 mm steel wall (7850 kg/m3, 500 J/(kg K)), 4 W/(m2 K) wall/seabed exchange and a
277.15 K environment. Both meshes sample the same terrain, with the final 1250 m level at
-333.5 m elevation. The earlier "last three cells" outlet definition changed its physical length
and elevation with mesh size; its 22.82%/24.29% peak/final inventory differences cannot isolate
spatial error. The corrected comparison retains the predeclared 10% inventory gates, all
conservation tolerances and unfiltered pressure diagnostics. The area receipt records the maximum
**single-cell** interface area, which is an extensive quantity and need not be mesh invariant.
The retained common-polyline stationary-puddle rerun fails at 11.21% peak and 10.86% final oil.
The distinct flowing-area model with pressure-driven refill passes those unchanged gates at 0.791%
peak and 0.791% final oil: 19,300.471/19,454.363 kg peak and 18,907.735/19,058.493 kg final on
12/24 cells. Halving the 12-cell interval changes peak/final oil by 0.0912%/0.0949%, restart
pressure amplitude by 0.0985% and maximum sampled pressure rate by 0.122%. These are different
area assumptions and predict different inventories; the flowing result does not qualify the
historical stationary-puddle trajectory. Independent source partition controls and trace-volume
limits accompany the explicit area-model change.
The cycle crosses the dense-root $V/B=1.75$
diagnostic-label transition with the configured liquid root, positive compressibility and recovery
Jacobian retained; no phase relabeling, mass clipping or guard weakening is used. See the
[qualification receipt](../../neqsim-process/src/test/resources/neqsim/process/pipeline/hydrocarbon-pool-transfer/README.md).

These changes advance a wall-inventory shutdown/cooldown/restart screening path, but they do not
complete physical restart qualification. The 0.25 s trace retains one sub-2 kPa opening reversal.
Independent public rate/thermal and restart/surge data, repeated-cycle evidence and the unchanged
five-second riser matrix remain open. Moving-pig volume/flux/work coupling requires a separate
moving-boundary conservation algorithm and qualified inlet states.

`getLastConservativeEnergyReport()` exposes the fluid first-law ledger and separate maximum
relative occupied-volume and published-state energy residuals. Its signed residual is final
minus initial fluid internal-plus-kinetic energy, minus net advected energy, gravitational work
and heat added to the fluid. Heat includes direct electrical heating; wall storage and ambient
exchange are outside this fluid control volume. Check all three residuals. The legacy
`getLastThermalEnergyBalanceReport()` is `null` for this route because it describes a different
post-step sensible-temperature model.

The initial supported configuration requires Euler integration, coupled pressure/momentum and
the energy equation, with slug tracking, the multilayer wall model, the finite-rate film route,
the experimental unsplit solver and upstream compressible storage disabled. Unsupported
combinations fail before advancing time. Complete-interval copying and iterative EOS recovery
add work; this opt-in path has no blanket process-simulation speedup claim.

The conservative-energy Euler route integrates stiff wall and interfacial friction through
one local, first-order source step after the transport/pressure predictor. The configured
native wall and interface laws supply the resistance coefficients, evaluated at the phase
velocities the step ends with, so that a balance between pressure gradient and friction does
not depend on the step; no new empirical correlation or required user switch is introduced. Gas and bulk-liquid momentum are solved
together. Gas-liquid forcing gives oil and water the same acceleration, while the existing
oil-water law separately relaxes their relative motion. Regime-blended wall matrices retain
each closure's driving velocity rather than replacing mixture friction with independent
phase wall laws.

Phase inventories and conservative total energy remain unchanged during this source step.
Interfacial exchange conserves total momentum; wall resistance transfers momentum to the
stationary pipe. Dissipated kinetic energy is recovered as internal energy by the subsequent
EOS solve, without adding a second frictional heat source. Exactly absent phases cannot carry
material momentum; only floating-point roundoff is redistributed to present inertia while
preserving total momentum. Nonfinite, nonpassive or inconsistent source states fail the whole
transaction. The treatment is first order in time (see "Internal step of the
conservative-energy transient" for the measured step dependence) and does not qualify
hydrocarbon transfer rates, low-point pooling or a complete restart.

Named-component presence now follows the same exact absence contract. Every representable
nonzero phase source and signed face transfer carries component identity; the absolute mass
tolerances remain balance scales and no longer classify a positive phase as empty. When the
coupled pressure correction relays mass through one or more initially empty cells, component
transport resolves the one-dimensional donor graph from the specified inlet, source-stage or
upstream composition and applies one shared source/incoming donor budget. Existing phases keep
their old upwind composition. Missing composition or an overdrawn donor rejects the complete
interval instead of seeding, deleting or silently clipping a phase.

In the public 5 km rich-gas level-outlet replay this removes the empty-component failure at
35.5 s: the 0.25 s outer partition advances from 35.25 s to 94.25 s. It then rejects a material
gas-component deficit at the outlet cell (−0.310 kg n-heptane versus a 0.000235 kg numerical
tolerance) while condensation and gas withdrawal act together. A 0.125 s outer partition instead
rejects a trace-liquid velocity at 35.625 s. These are visible physical/numerical prerequisites,
not accepted refinement evidence. Complete blowdown, settling, low-point pooling, same-gas refill
and hydrocarbon depletion therefore remain unqualified.

`TwoFluidPipeConservativeEnergyTest` checks the issue's ideal-nitrogen blowdown,
rigid-vessel filling, closed invariance/heating, nearby conditions, serialization and an exact
field-preserving handoff from a converged steady state.
`TwoFluidPipeConservativeQualificationTest` checks the integrated filling limit on
2/4/8 cells with refined time steps, exact electrical heat input and a synthetic
six-component gas/oil/water composition front with independently rebuilt phase EOS states.
`TwoFluidPipeConservativeTransitionTest` checks closed methane/n-butane cooling and
reheating on 2/4 cells with refined time steps. Oil appears under cooling and evaporates
under reheating; all inventories and energy remain conserved, including positive trace
relaxation tails. The adiabatic control stays gas-only. These aggressive numerical heat
transfer/heating values shorten the test and are not equipment design values.

Qualification must distinguish conservative numerical closure from physical accuracy. The
well-mixed calorically perfect limits are $T/T_0=(m/m_0)^{\gamma-1}$ for adiabatic blowdown and
$T=(m_0 T_0+\gamma T_{in}(m-m_0))/m$ for adiabatic filling. They are uniform control-volume
limits, not pointwise targets for an arbitrary short, spatially nonuniform pipe transient.
Flowing rich-hydrocarbon phase appearance/disappearance, additional mesh/time and thermal-path
qualification, and public benchmark gates remain necessary before using this route for
asset-specific evaporation-time or restart design predictions. The Åsgard example remains
unqualified for evaporation-time prediction without those gates and verified asset inputs.

## Flow Regime Detection

### Gas-Liquid Flow Regimes

The gas-liquid flow regime detector uses Taitel-Dukler transitions:

| Regime | Detection Criteria | Status |
|--------|-------------------|--------|
| STRATIFIED_SMOOTH | Low gas velocity, stable interface | ✅ |
| STRATIFIED_WAVY | Kelvin-Helmholtz instability criterion | ✅ |
| SLUG | Liquid bridging criterion | ✅ |
| ANNULAR | Weber number > 30 | ✅ |
| CHURN | Transition between slug and annular | ✅ |
| BUBBLE | High liquid fraction, low gas velocity | ✅ |

In a rising section (inclination above 10°) bubble flow also needs a continuous liquid. The
inferred void fraction $U_{SG}/(U_{SG}+U_{SL}+U_b)$ is below the 0.25 coalescence limit whenever
the gas is nearly stagnant, whatever the cell holds, so the cell's own void fraction must also be
below 0.52, the packing limit of Taitel et al. (1980). Before this, the top cells of a riser packing
against a closed outlet (0.3 % liquid, gas velocity passing through zero) took the bubble closure
and the film velocity jumped from -0.7 to +14 m/s (`FlowRegimeNearDryRiserTest`).

Still open: a near-dry rising cell falls through to `SLUG` or, when gas and film both move down,
to the downward stratified branch, and it changes branch each time its gas velocity changes sign.
With the default AUSM+ flux the gas velocity of a closed riser top keeps an odd-even pattern that
drives such changes. `setMaterialWaveRusanovEnabled(true)` removes the pattern on a 1.6 km
flowline-riser for 720 s, but on the 15.6 km line it gave riser-top steps of up to 83 bar after
2000 s, so the default flux is the better choice there. Classifying
countercurrent liquid below the 0.24 bridging holdup as stratified was tried and rejected: the
stratified closure let the film run to the velocity limit and failed
`TwoFluidPipeShutInRobustnessTest`.

### Transient Regime-Transition Continuation

During transient source evaluation, `FlowRegimeDetector.classify(...)` supplies the same
dimensionless, normalized regime weights used by the steady hold-up calculation. Within a
transition band, `TwoFluidConservationEquations` applies those weights as a convex combination
of the existing wall-friction, interfacial-force, interfacial-area, and entrainment results.
Interfacial force is blended as the weighted sum of each regime's shear times its area.
The stored effective shear is that force divided by the blended area; multiplying separately
averaged shear and area would introduce cross terms.
A non-zero stratified share also retains stratified segment geometry, so geometry and momentum
sources do not switch on different sides of the same transition.

This continuation changes neither a dimensioned transition criterion nor any closure formula.
At a pure-regime endpoint the original closure is recovered exactly, and separated friction
remains limited to the regimes for which its existing implementation applies. The continuation
is an experimental numerical-robustness capability until the public Tengesdal transient,
liquid-rich 1,800 s inventory, nearby-point, conservation, and refinement gates pass.

### Oil-Water Flow Regime Detection

For three-phase (gas-oil-water) simulations the `OilWaterFlowRegimeDetector` classifies the
liquid-phase configuration at every pipe section. This is critical for corrosion prediction
(water wetting), effective viscosity calculation, and water dropout risk assessment.

Based on Trallero (1995), Brauner (2003), and Angeli & Hewitt (2000):

| Regime | Condition | Description |
|--------|-----------|-------------|
| `STRATIFIED` | $v_m < 0.1\,v_{crit}$ | Separate oil and water layers |
| `STRATIFIED_WITH_MIXING` | $0.1\,v_{crit} < v_m < 0.5\,v_{crit}$ | Stratified with interfacial mixing zone |
| `DISPERSED_OIL_IN_WATER` | $v_m > v_{crit}$ and $w_c > w_{inv}$ | Oil droplets in continuous water |
| `DISPERSED_WATER_IN_OIL` | $v_m > v_{crit}$ and $w_c < w_{inv}$ | Water droplets in continuous oil |
| `DUAL_DISPERSION` | $v_m \approx v_{crit}$ and $w_c \approx w_{inv}$ | Both O/W and W/O regions coexist |
| `ANNULAR` | High velocity, large density difference | Oil core with water annulus or vice versa |
| `SINGLE_PHASE` | $w_c < 0.005$ or $w_c > 0.995$ | Only oil or only water present |

Key calculations:

- **Phase inversion** (Decarre & Fabre, 1997): water fraction at which continuous phase switches
- **Critical dispersion velocity** (Brauner, 2003): minimum velocity for full turbulent dispersion
- **Mixing velocity** $v_m$: the bulk liquid velocity in stratified and slug flow; in annular, churn,
  bubbly and mist flow the larger of that and the total volumetric flux
  $j=\alpha_g u_g+\alpha_l u_l$, because gas shear rather than the liquid's own motion mixes the
  liquids there (`TwoFluidSection.calcOilWaterMixingVelocity()`). The steady oil-water slip split
  uses the same velocity in its Froude number, so a steady state handed to the transient does not
  carry a stratified slip in a cell the detector reports as dispersed.
- **Maximum droplet diameter** (Hinze, 1955): $d_{max} = \text{We}_{crit}^{3/5} \sigma^{3/5} / (\rho_c^{3/5} \epsilon^{2/5})$
- **Dispersed interfacial area**: $a_{ow}=6A\alpha_d/d_{max}$ per pipe length for spherical droplets; stratified states retain a line-scale interface
- **Effective emulsion viscosity**: Brinkman correlation for the dispersed/continuous mixture
- **Water dropout risk**: flags sections where water may separate and accumulate

#### Per-Section Access

Each `TwoFluidSection` exposes the oil-water results:

| Method | Returns | Description |
|--------|---------|-------------|
| `getOilWaterFlowRegime()` | `OilWaterFlowRegime` | Detected regime for this section |
| `getOilWaterResult()` | `OilWaterResult` | Full result (regime, viscosity, inversion, droplet size, etc.) |
| `isWaterWetting()` | `boolean` | True if water wets the pipe wall (corrosion risk) |
| `isWaterDropoutRisk()` | `boolean` | True if water may separate and accumulate |
| `calcOilWaterInterfacialAreaPerLength()` | `double` | Regime-consistent oil-water area in m2/m |
| `getOilWaterInterfacialTension()` | `double` | Oil-water IFT (N/m) |
| `setOilWaterInterfacialTension(double)` | — | Override IFT (default: 0.03 N/m) |
| `getOilWaterDetector()` | `OilWaterFlowRegimeDetector` | Access the detector for tuning |
| `setOilWaterDetector(...)` | — | Set custom detector instance |

#### Tuning the Detector

```java
OilWaterFlowRegimeDetector detector = section.getOilWaterDetector();
detector.setCriticalWeber(1.17);   // Hinze criterion (default 1.17)
detector.setInversionConstant(0.5); // Decarre-Fabre constant (default 0.5)
```

## Holdup Correlations

### Minimum Holdup Configuration

The default **adaptive minimum** is a closure relation that scales with no-slip holdup and tends continuously to zero as liquid input vanishes. It is not a phase-presence threshold. Exact phase presence comes from the conservative gas, oil, and water masses: an absent phase has zero mass, holdup, and velocity.

#### Configuration Methods

| Method | Default | Description |
|--------|---------|-------------|
| `setUseAdaptiveMinimumOnly(boolean)` | `true` | Use correlation-based minimum only |
| `setMinimumLiquidHoldup(double)` | 0.001 | Optional absolute floor in fixed-floor mode; zero disables it |
| `setMinimumSlipFactor(double)` | 2.0 | Multiplier for no-slip holdup |
| `setEnforceMinimumSlip(boolean)` | `true` | Enable/disable minimum constraint |

> **Where the minimum applies.** The bound `alphaL >= lambdaL * minimumSlipFactor` states that the gas outruns the
> liquid by at least that factor, which is a property of gas-driven transport. It is applied only on level and uphill
> sections. On a downhill section gravity moves the liquid, the slip ratio legitimately falls, and the bound has no
> basis; applying it there overwrote the momentum balance with a constant. On a 5 km, 200 mm fixture undulating by
> +/-30 m it was binding on 39 of 42 downhill sections and on none of the uphill or level ones.

### Horizontal Annular Criterion

| Method | Default | Description |
|--------|---------|-------------|
| `setUseEquilibriumLevelAnnularTransition(boolean)` | `true` | Branch on the equilibrium liquid level instead of the droplet-entrainment criterion |

The horizontal branch of the flow map decides annular flow from the equilibrium liquid level, following Taitel and
Dukler (1976). Disabling it restores the earlier path, which used the *vertical* droplet-entrainment criterion
`U_SG > 3.1 * (sigma * g * drho / rhoG^2)^0.25` ahead of the stratified/slug transition. That threshold is around
0.75 m/s for a 14-inch high-pressure export line, so it classified a horizontal gas pipeline as annular on gas velocity
alone and solved a shallow stratified layer with a thin-film closure.

The two paths differ only where the gas velocity clears the droplet threshold while the Kelvin-Helmholtz margin is
still below one. On a 73.8 km export line they are identical at 10 MSm3/d; at 4 MSm3/d the equilibrium-level branch
reclassifies 272 of 320 sections as stratified-wavy and moves the maximum holdup error from -25.5 to -2.4 per cent.

### Friction Model

| Method | Default | Description |
|--------|---------|-------------|
| `setSeparatedFrictionModel(boolean)` | `true` | Charge each phase its own wall shear where the phases are separated |
| `setAnnularFlowingDensityFriction(boolean)` | `false` | Charge the annular share of the wall friction at the flowing (no-slip) mixture density |

The friction gradient uses per-phase wall shear, `-dP/dx = (tau_wG*S_G + tau_wL*S_L)/A`, in stratified flow, the
optional flowing-density mixture form in annular flow, and otherwise the holdup-weighted mixture correlation. The holdup-weighted
form charges the whole perimeter with a holdup-weighted density; on a
stratified line that over-predicts the pressure drop by a factor of about 2.3 at 41 per cent holdup, and because it
scales as `G^2 / rho_mix` it also makes extra liquid *reduce* the gradient, which inverts the terrain response.

The separated form is scoped to stratified flow because its wetted perimeters come from a circular-segment layer at the
bottom of the bore. Annular flow, whose film wets the whole perimeter, is not described by that geometry: including it
moved the export-line error from +1.4 to +14.7 per cent at 10 MSm3/d and pushed 12 MSm3/d into the pressure floor.

**Annular friction.** In annular flow the liquid travels as a wall film and as droplets in the gas core. The
holdup-weighted density $\rho_m = \alpha_G\rho_G + \alpha_L\rho_L$ charges every kilogram of liquid in the bore at the
mixture velocity, although the film moves several times slower. With `setAnnularFlowingDensityFriction(true)`, the annular share of a section is charged at
the flowing density $\rho_f = G/j$, the total mass flux $G$ (kg/m²s) divided by the total volumetric flux $j$ (m/s):
$-dP/dx|_f = f(\mathrm{Re}_f)\,\rho_f\,j^2/(2D)$. Without slip $\rho_f = \rho_m$ and nothing changes. The gravity term
keeps $\rho_m$, and the holdup closure is unchanged. `setAnnularFlowingDensityFriction(false)` restores the
holdup-weighted density.

On a lean high-pressure line $\rho_m/\rho_f$ is 1.05 to 1.07 and the choice hardly shows. On a low-pressure line with a
large liquid mass fraction it is 1.3 to 2.5, and so was the friction gradient. Measured 2026-11-25 against OLGA 2025.1.0
on the same fluid, geometry and boundary conditions, with 78 sections here and 164 to 308 in OLGA. Rich gas: 15.5 km,
285.7 mm, 121 m riser, 13 bara at the outlet, 38 per cent liquid by mass. Lean gas-condensate: 30 km, 355 mm, level,
80 bara at the outlet, 69.4 kg/s.

| Case | OLGA inlet pressure (bara) | Holdup-weighted density (bara) | Flowing density (bara) |
|------|---------------------------:|-------------------------------:|-----------------------:|
| Rich gas, 18 kg/s | 26.49 | 30.95 | 26.05 |
| Rich gas, 37 kg/s | 49.71 | 59.27 | 47.22 |
| Rich gas, 55 kg/s | 71.88 | 83.97 | 67.86 |
| Lean gas-condensate | 113.85 | 114.04 | 112.44 |

On pressure drop the flowing-density form is 3.3, 6.8 and 6.8 per cent below OLGA on the rich line, where the
holdup-weighted form is 33, 26 and 21 per cent above. On the lean line it moves from 0.6 per cent above to 4.2 per cent
below. On 312 sections the 37 kg/s case gives 47.62 bara. In OLGA the local friction gradient is 1.03 to 1.10 times the
flowing-density value in all four cases. OLGA classifies these lines as stratified with 6 to 88 per cent of the liquid
entrained; this model classifies them as annular. The comparison is against another simulator, not against measurements,
and the low side is the non-conservative side for a pressure-drop design: add a margin.

The annular holdup is not improved by this change. Its mean is 38 per cent below, 12 per cent above and 48 per cent
above OLGA on the three rich cases and within 1 per cent on the lean case. The annular closure floors the holdup at a
slip ratio that rises from 1.5 to 4 with gas velocity, while the slip of the total liquid in OLGA falls as more liquid
is entrained. Do not quote the annular holdup of a rich low-pressure line as a design number.

**Riser mesh and pressure location.** In the 78-cell rich-gas comparison above, the uniform cell length
(201 m) exceeds the entire 150 m riser. Repeating the public cases with the same 78 cells, 72 equal
flowline cells and six 25 m riser cells puts a face at the bend. Configure these lengths with
`setSectionLengths`, supply the 79 physical face elevations with `setCellFaceElevationProfile`,
and compare the upstream boundary using `getInletFacePressure("bara")`. All three cases converged.

| Rich feed (kg/s) | Uniform, first cell (bara) | Bend-aligned, first cell (bara) | Bend-aligned, inlet face (bara) | Face-to-outlet pressure-drop error vs OLGA | Length-weighted liquid holdup, uniform / aligned |
|---:|---:|---:|---:|---:|---:|
| 18 | 26.05 | 26.33 | 26.40 | −0.7% | 0.0339 / 0.0341 |
| 37 | 47.22 | 47.62 | 47.78 | −5.3% | 0.0679 / 0.0686 |
| 55 | 67.86 | 68.46 | 68.69 | −5.4% | 0.1001 / 0.1012 |

Both geometry and pressure sampling contribute to the change. All cells on both meshes were classified
annular. The length-weighted holdup moves by less than 0.0012 absolute. The mesh resolves the riser
geometry and leaves a material high-rate pressure deficit. The low-gas slug/stratified discrepancy
in issue #5266 concerns a separate fluid for which a public composition is unavailable. In a public
surrogate sweep with 33 flowline cells and six riser cells, the solver classified 33, 33, 27 and zero
of the 39 cells as stratified-wavy at 6, 9, 12 and 15 kg/s respectively. The other cells were annular.

As a diagnostic for the remaining pressure deficit, the change in axial momentum flux between the
first and last cells, $\Delta\sum_k \alpha_k \rho_k u_k^2$, was 0.017, 0.105 and 0.251 bar in the
three rich cases and 0.019 bar on the lean line (39 uniform cells). These endpoint values are small
compared with the respective pressure deficits. They do not include any feedback from a new steady solve.

A physical closure to investigate is the roughness of the liquid film deposited on the wall exposed
to the gas. Kjølaas and Holm measured a pressure-drop dependence on liquid properties and water cut
in an inclined 8-inch loop at approximately 60 bara. Figures 8 and 9 provide measurement series against
which to test a film model independently of OLGA. The effect on the present fluids still needs to be
measured or validated against representative data. [Kjølaas and Holm, 2019](https://www.sintef.no/en/publications/publication/0198cc67b483-67700e8b-ff61-4793-b83a-4ac39e38adb0/).

**Transient reporting interval.** On the 39-cell public lines with flowing-density friction, energy
enabled and fixed boundaries, select `TimeIntegrator.Method.IMEX_PRESSURE_CORRECTION`, enable
interfacial pressure and enable coupled pressure–momentum. This integration method bounds its
internal time step using the explicit drag relaxation time. The legacy RK4 pressure reconstruction
admitted a first-cell pressure of 484.25 bara after one 1 s call on the lean line, even with a
small integrated mass residual.

| Case | Steady first cell (bara) | After 1 s, IMEX with 1 / 0.1 s calls (bara) | After 60 s, IMEX with 1 / 0.1 s calls (bara) |
|---|---:|---:|---:|
| Lean, 69.44 kg/s | 112.040 | 112.016 / 112.012 | 110.055 / 110.056 |
| Rich, 37 kg/s | 46.784 | 46.846 / 46.851 | 49.061 / 49.061 |

The maximum first-second difference anywhere on either pressure profile was 0.005 bar. Over 60 s the
maximum per-phase mass residual was below 2e−10 kg per reporting interval, with zero coupled
substep rejections or pressure-correction limits. A 2 bar drift from the steady solution persists
at both reporting intervals. These fixed-boundary replays establish numerical time-step agreement
over the reported duration. They do not validate the transient against a measured pressure trace.

New pipes and models saved before this option use holdup-weighted friction by default. The historical
73.8 km comparison used the earlier closure. Its full input is unavailable for replay.

On the public 37 kg/s rich-gas line (39 cells, 0.25 s steps), a 60 s fixed-boundary replay with coupled
pressure–momentum, interfacial pressure and the energy equation moved the inlet from 58.72 to 59.15 bara
with holdup weighting and from 46.78 to 49.06 bara with flowing density. Maximum absolute pressure changes
across all cells and times were 1.50 and 2.27 bar respectively. Both runs closed each phase to within
4e-11 kg per step without a pressure limiter or coupled-solver failure. This configuration skips momentum
calibration and uses its own transient wall friction. Its pressure profile drifts even with fixed boundaries.

The steady stratified residual uses the calibrated depth-squared wave enhancement
$f_i/f_G = 1 + 80(h_L/D)^2\min(U_{SG}/U_{SG,t}-1,4)$ above
$U_{SG,t}=5\sqrt{1.3/\rho_G}$ m/s, and one below it, and brackets the thinnest film root.
Here $h_L$ is liquid depth (m), $D$ is diameter (m), $U_{SG}$ is superficial gas velocity (m/s),
and $\rho_G$ is gas density (kg/m³). This empirical steady calibration was compared with thirteen
reference sections at 30–100 bara on flat and 0.6–4.7 degree inclined gas/liquid lines. The transient
wavy-stratified momentum closure retains the bounded Andritsos-Hanratty enhancement because applying
the steady calibration there suppressed the severe-slugging benchmark cycle.
Intermittent sections use a slug-unit balance for film and
slug-body holdup and wall friction by default; `setSlugUnitClosureEnabled(false)` selects the
earlier correlation. An annular film approaches intermittent holdup continuously over film
holdups 0.16–0.24, using the existing 0.08 bridging band. At and above the 0.24 blockage limit,
only intermittent holdup is used. This removes a point switch that could cycle the oil/water
split and viscosity after a corrected interfacial tension changed the film solution.
Thin films retain the annular closure. These local closure changes require validation for the specific fluid,
inclination, and rate range; they do not qualify transient severe-slug loads.

The friction of an intermittent section depends on the mixture Froude number
$Fr = U_M/\sqrt{gD}$, where $U_M$ is mixture velocity (m/s). On lines of less than about 2 degrees
the mixture friction correlation applies below $Fr = 2.3$, the slug unit from $Fr = 3.0$, and a
linear mix between them. On steeper lines the slug unit applies at all rates where it has slugs.
For a light oil and gas at 80 bara in flat pipes of 0.10 to 0.40 m, the pressure gradient is 4 to
10 % below Beggs and Brill up to $Fr = 2.3$ and 22 to 27 % below it at higher rates.
Use the higher of the two for line sizing.

New slug-unit models reduce slip at high mixture Froude number (transition 2.5–4.5), weighted
by the squared cosine of inclination, and include an automatic share of front-mixing loss only
near horizontal. `setSlugHighFroudeSlipReductionEnabled(false)` restores the original velocity
coefficients. `setSlugFrontMixingLossIncluded(boolean)` forces the full loss or zero;
`setSlugFrontMixingLossWeight(double)` selects a fraction in [0, 1], with NaN restoring automatic
weighting. These are empirical steady closures, requiring fluid- and geometry-specific validation.
Serialized models predating these controls retain their original slip coefficients and explicit
front-mixing on/off setting when loaded; newly constructed models use the calibrated defaults.

#### Lean Gas Systems

For lean wet gas (< 1% liquid loading), use adaptive-only mode:

```java
pipe.setUseAdaptiveMinimumOnly(true);  // Default
pipe.setMinimumSlipFactor(2.0);
// Minimum holdup = lambdaL × 2.0 = 0.6% for 0.3% liquid loading
```

#### Rich Condensate Systems

For rich gas condensate (> 5% liquid loading), either mode works:

```java
// Option 1: Adaptive (recommended)
pipe.setUseAdaptiveMinimumOnly(true);

// Option 2: Explicit calibrated wetting-film floor
pipe.setUseAdaptiveMinimumOnly(false);
pipe.setMinimumLiquidHoldup(0.01);  // 1% floor
```

Fixed-floor mode is opt-in and should be used only when a nonzero wetting film is supported by the fluid, wall-wetting, and flow-regime data. Even in this mode, an exactly absent phase remains exactly absent. `setMinimumLiquidHoldup(0.0)` therefore produces no absolute floor.

#### Minimum Holdup Correlations

The adaptive minimum uses Beggs-Brill type correlations:

| Flow Regime | Correlation | Exponents |
|-------------|-------------|-----------|
| Stratified | αL = 0.98 × λL^0.4846 / Fr^0.0868 | Segregated flow |
| Slug/Churn | αL = 0.845 × λL^0.5351 / Fr^0.0173 | Intermittent flow |
| Annular | Film model + 1.065 × λL^0.5824 / Fr^0.0609 | Distributed flow |

Where λL = no-slip liquid holdup, Fr = Froude number = v²/(g×D)

### Phase Disappearance and Numerical Regularization

`TwoFluidPipe` keeps closure regularization separate from conserved state:

- `1e-14` protects closure denominators only; it is never written as holdup or mass.
- The stratified closure uses a continuous trace-liquid asymptote for λL at or below `1e-6` to avoid singular circular-segment geometry.
- The drift-flux correction is smoothly withdrawn with weight `λL / (λL + 1e-3)` near pure gas, so its two-phase distribution parameters cannot leave a finite liquid intercept.
- Adaptive-minimum and disabled-minimum modes impose no absolute holdup floor. Oil and water split fractions are allowed to reach exact endpoints of zero and one.

These values regularize local constitutive equations; they do not declare that a phase is present. The implementation is literature-inspired and does not claim numerical equivalence with OLGA, LedaFlow, or another commercial simulator.

**Completed disappearance in the conservative-energy transient.** Equilibrium relaxation removes a phase whose
equilibrium target is zero geometrically: each step takes the fraction `dt / relaxationTime` of what is left, so the
inventory approaches zero without reaching it. In the conservative-energy route a phase that holds less than one
molecule in a cell (sum of component mass over molar mass, times the Avogadro constant, below one) is therefore merged
into the phase holding the most moles in that cell after every accepted substep. Component masses, phase mass and phase
momentum move together and the phase is left at exactly zero; cell mass, momentum and total energy are unchanged, and
the transfer is entered in the interphase ledgers. Positive traces of one molecule or more are transported as before.
Before this step existed (found 2026-11-28) a revaporised liquid decayed to a subnormal mass about 740 relaxation times
after it had physically gone, its volume fraction underflowed to zero and the run stopped with "Endpoint primitive
values must be finite": 5.7 h into the restart of a 707 km rich-gas line at the default 30 s relaxation time.

**Annular wall friction with a vanishing film.** The annular closure keeps the gas core off the wall and sends its
friction through the film. Two limits now apply:

- A film thinner than the wall roughness leaves the roughness elements in the gas core. The gas carries the
  single-phase wall shear on the exposed fraction `1 - delta / roughness`. The linear exposure is a modelling
  assumption, not a fitted correlation.
- A film thinner than `1e-10` m (about one molecular diameter) is not a film. The wall is dry and the gas carries the
  full single-phase wall shear.

Before these limits a trace film (holdup below about `4e-10` in a 1 m bore) left both phases with zero wall force. In a
60 s pressure refill of a 5 km, 1.01 m line the inlet-cell gas then reached 196 m/s; with the limits it peaks at 48 m/s
and the cell pressure no longer jumps by 10 bar when the trace phase disappears. On the 707 km depressurisation and
restart the trace-liquid cells were stratified or slug, never annular, so that case was not affected.

### Stratified Flow Holdup
The `calculateStratifiedHoldupMomentumBalance()` method calculates liquid holdup from momentum balance:

```
Holdup = f(τwG, τwL, τi, ∂P/∂x, geometry)
```

Implementation features:
- Taitel-Dukler geometric relationships for gas-liquid interface
- Wall shear stress from friction factors (Colebrook/Blasius)
- Interfacial shear from gas-liquid velocity difference
- Iterative solution for equilibrium liquid level

### Velocity-Dependent Slip Model
The model captures liquid accumulation at low velocities using Froude number correlation:

```java
// Slip ratio as function of mixture Froude number
double baseSlip = 3.0;
double maxSlip = 25.0;
double exponent = 0.85;
double slip = baseSlip + (maxSlip - baseSlip) * Math.exp(-exponent * Frm);
```

| Parameter | Value | Physical Meaning |
|-----------|-------|------------------|
| baseSlip | 3.0 | Minimum slip at high velocity |
| maxSlip | 25.0 | Maximum slip at near-zero velocity |
| exponent | 0.85 | Velocity sensitivity factor |

## Terrain Tracking

### Terrain Effects Model
The `applyTerrainAccumulation()` method implements terrain-induced multiphase flow effects:

#### 1. Low Point Liquid Accumulation
Uses Froude number criterion (Fr < 0.5 indicates accumulation):
```java
double Fr_liquid = vL / Math.sqrt(g * diameter * (rhoL - rhoG) / rhoL);
if (Fr_liquid < 0.5) {
    // Calculate accumulated volume based on velocity deficit
}
```

#### 2. Flowline–Riser Severe-Slugging Stability

Severe slugging is a system instability, not a local pipe-section threshold. After solving a
flowline–riser case, call the explicit diagnostic with the index of the first continuously
rising section:

```java
SevereSluggingSystemDiagnostic.Result stability =
    pipe.evaluateSevereSluggingSystem(riserBaseSection);

boolean severeSluggingPossible =
    stability.isApplicable() && stability.isSevereSluggingPossible();
double pressureMarginPa = stability.getPressureMarginPa();
```

The implementation uses the quasi-steady Taitel (1986) condition:

$$
P_{top,crit} = \phi\,\rho_L\,g\left(\frac{V_G}{A_r\,\alpha'} - H\right)
$$

where $P_{top}$ is **absolute** riser-outlet pressure [Pa], $\phi$ is average riser liquid
holdup [-], $\rho_L$ is average riser liquid density [kg/m³], $V_G$ is upstream compressible
gas volume [m³], $A_r$ is riser area [m²], $H$ is vertical riser height [m], and $\alpha'$ is
the gas-cap void fraction [-]. The system is classified stable when
$P_{top} + \Delta P_{choke} \ge P_{top,crit}$. A static choke pressure drop can be provided
to represent one operating point; dynamic choke response is not modelled.

The diagnostic is applicable only to a two-phase, low-rate, stratified flowline followed by
a continuously rising, constant-area riser. A riser with several rising limbs gets metrics but no
verdict (see below). It assumes isothermal ideal-gas compression and
neglects wall and interfacial shear during incipient gas penetration. It deliberately returns
a not-applicable status for invalid topology, non-stratified feeders, single-phase states, and
unvalidated oil–water–gas cases. It predicts a stability boundary, not slug frequency, slug
length, or transient cycle amplitude.

A gas–oil–water system returns `NOT_VALIDATED_THREE_PHASE` by default. The condition depends on
the liquid only through the hydrostatic head of the riser column, $\phi\,\rho_L\,g$, so the
caller can choose to evaluate it with oil and water as one liquid:

```java
SevereSluggingSystemDiagnostic.Result screen =
    pipe.evaluateSevereSluggingSystem(riserBaseSection, 0.89, 0.0, true);

if (screen.isApplicable() && screen.isLiquidMixtureBasis()) {
  // Oil-water mixture basis: report it as a screen without three-phase validation.
}
```

$\rho_L$ is then the holdup-weighted oil–water density of the liquid held in the riser sections,
not the density of the flowing stream. `isLiquidMixtureBasis()` is true only for a three-phase
system evaluated this way. The Taitel comparison is for one liquid, so this result has no
three-phase validation, and it does not describe water that separates and collects at the riser
base, where the column is heavier than the mixture. The other applicability checks (topology,
stratified feeder, both phases present) still apply.

**Three-phase bounds.** Without the mixture basis, an oil–water–gas system keeps the
`NOT_VALIDATED_THREE_PHASE` status and `isApplicable()` stays false. When oil and water are both
present in the riser, that default result also
carries a bracket of the two-phase criterion: the critical pressure for an all-oil and for an
all-water riser liquid. The critical pressure is linear in liquid density, so any oil–water
mixture lies between the two values.

```java
SevereSluggingSystemDiagnostic.Result r = pipe.evaluateSevereSluggingSystem(riserBaseSection);
if (r.getStatus() == SevereSluggingSystemDiagnostic.Status.NOT_VALIDATED_THREE_PHASE) {
  double lowerPa = r.getCriticalTopPressureLowerBoundPa(); // lighter liquid
  double upperPa = r.getCriticalTopPressureUpperBoundPa(); // heavier liquid
  SevereSluggingSystemDiagnostic.ThreePhaseBound bound = r.getThreePhaseBound();
  // STABLE_FOR_BOTH_BOUNDS, UNSTABLE_FOR_BOTH_BOUNDS, INCONCLUSIVE or NOT_AVAILABLE
}
```

The bounds are `NOT_AVAILABLE` (NaN pressures) when the densities are missing or another validity
gate fails (gas and liquid present, stratified feeder). They assume the same holdup and gas volume
for both liquids and do not model oil–water slip, emulsions or water accumulation at the riser
base. For a manually built descriptor, supply `oilDensityKgPerM3(...)` and
`waterDensityKgPerM3(...)` on the `Input` builder. The mixture-basis critical pressure always lies
inside this bracket, so use the bracket to see how sensitive a mixture-basis verdict is to the
liquid composition in the riser.

**Risers with more than one rising limb.** An S-riser, lazy-S or lazy-wave riser returns
`NOT_VALIDATED_MULTI_LIMB_RISER`. The metrics are calculated, but there is no stable or unstable
verdict, because the published comparison is for one continuous rise. The riser base is the first
rising section after the flowline. It must be the lowest point of the riser, and the riser must end
with a rising limb or with topside piping after it; otherwise the status is
`NOT_APPLICABLE_INVALID_TOPOLOGY`.

| Getter on the result | Meaning |
|---|---|
| `getRisingLimbCount()` | Number of rising limbs; 1 for a continuous riser |
| `getNetRiserHeightM()` | Riser-top elevation above the riser base; this is the $H$ in the criterion and in the build-up ratio |
| `getFirstLimbHeightM()` | First crest above the riser base |
| `getTotalRiseM()` | Sum of all rises: the head with liquid in the rising limbs and gas in the downward limbs |
| `getPressureBuildUpRatio()` | Average over the whole riser, with the net height and full volume |
| `getFirstLimbPressureBuildUpRatio()` | The same ratio while only the first limb fills |
| `getTopsideSectionCount()` | Number of sections after the riser top that were left out; they are the last ones of the line |
| `getTopsideLengthM()` | Pipe length after the riser top that was left out, in m |

**Topside piping.** The run from the riser top to the choke is often level. Sections after the last
rising limb with an inclination from -5° to +1° are topside piping. They hold no liquid column over
the riser base, so they are left out of the riser height, volume, holdup and density, and they may
have another bore. This applies to a riser with one limb as well, which then keeps its stable or
unstable verdict. The riser-top pressure is taken as the outlet pressure, so friction in the topside
piping is not included. An outlet leg that descends more than 5°, or an outlet at or below the riser
base, still gives `NOT_APPLICABLE_INVALID_TOPOLOGY`. The 5° limit is a choice made for this screen
and has not been compared with measurements.

With all limbs full of liquid, the downward limbs give back part of the head, so the base pressure
follows the net height. Gas trapped in a downward limb raises the head towards the total rise and
lowers the critical pressure. The net height therefore gives the higher critical pressure of the two.

Read the first-limb ratio together with the whole-riser values. In a synthetic S-riser (3 inch,
19.81 m flowline at -3°, legs of 6.5 m at 80°, 3.0 m at -35° and 8.0 m at 82°, 0.0784 m³ upstream
gas, 37 cells) the screen and the transient gave:

| Superficial liquid / gas at standard conditions | Pressure margin | Build-up ratio, whole riser | Build-up ratio, first limb | Transient swing |
|---|---:|---:|---:|---:|
| 0.30 / 0.50 m/s | -17.4 kPa | 0.80 | 0.63 | 89 kPa |
| 0.50 / 1.00 m/s | +7.4 kPa | 1.06 | 0.83 | 89 kPa |

At the higher rate the whole-riser values look stable although the pipe cycles. Near this limit the
transient also depends on the mesh, so repeat it with several cell counts. Use the metrics to
decide where to run the transient, not to rule out severe slugging. These numbers are model results
and have not been compared with measurements.

For a fast lumped dynamic screen that also estimates the pressure swing, see the
[severe-slug analyser](severe-slug-analyser).

The flowline and riser may have different diameters, and each flowline section contributes its
own solved gas volume. Only the riser must have constant area. The public
`SevereSluggingSystemDiagnostic.fromSections(...)` factory exposes the extracted descriptor for
unit checking, audit, and reuse outside `TwoFluidPipe`.

The old `getSevereSluggingNumberProfile()` method is retained as a deprecated serialization/API
alias. Its values are the local inclined-section gas-carryover screen now exposed accurately as
`getInclinedSectionGasCarryoverNumberProfile()`; they must not be used as a flowline–riser
stability criterion.
The associated local flag is available from
`getInclinedSectionLiquidFallbackPotentialProfile()`. `getSevereSlugPotentialProfile()` is
reserved for the explicit system result and is cleared by the next transient step.

Reference: Taitel, Y. (1986), *Stability of Severe Slugging*, International Journal of
Multiphase Flow 12(2), 203–217, [doi:10.1016/0301-9322(86)90026-1](https://doi.org/10.1016/0301-9322(86)90026-1).

#### Resolved severe slugging with TwoFluidPipe

Use the same stream, geometry, steady solution and transient loop for a rate-fed flowline
discharging into a fixed-pressure gas space. Put a cell face at the low point. For a line
that already has lengths, elevations and feed defined, the following runs one fixed-boundary
experiment. The 0.0784 m³ value belongs to the laboratory example below.

```java
pipe.setOutletPressure(1.01325, "bara");
pipe.configureSevereSlugging(0.0784);
pipe.run();
var screen = pipe.evaluateSevereSluggingSystem();
double pressureRateRatio = screen.getPressureBuildUpRatio();
pipe.runTransient(600.0, java.util.UUID.randomUUID());
var cycles = pipe.analyzeSevereSlugging(20.0);
double periodSeconds = cycles.inletPressure().getPeriodSeconds();
double swingPa = cycles.inletPressure().getMedianCyclePeakToPeak();
int unloadingEvents = cycles.liquidBlowouts();
double peakExcessKg = cycles.peakLiquidSurgeKg();
double peakOver10sKgPerS = pipe.getSevereSluggingPeakLiquidRate(20.0, 10.0); // warm-up, averaging time
```

The same calculation runs from JSON with `severeSlugging` in the MCP tool `runPipeline`, see the
[API reference](../../neqsim-mcp-server/docs/API_REFERENCE.md#severe-slugging-with-twofluid).

For a catenary, wave or S-shaped riser, `RiserConfiguration.createTwoFluidPipe(...)` builds the flowline
and riser mesh with a face at the riser base, the arch crest and the sag low point, see
[Riser shape and S-risers](equipment/pipelines.md#riser-shape-and-s-risers).

**Steady screening.** Call `evaluateSevereSluggingSystem()` after an ordinary steady
run to screen a line without enabling the transient option. It finds a riser
of constant area, with rises above 1°, after a level or descending feeder. Level or slightly descending topside
piping after the riser top is left out, as described above. A riser with more
than one rising limb gives metrics without a verdict, as described above. The indexed overload
is still available. The comparison uses the outlet boundary pressure when prescribed at
the face and includes connected upstream gas storage once.

For applicable states with forward flow, the independent pressure build-up ratio compares
blocked gas compression with the growth of hydrostatic head during riser filling,

$$
\Pi = \frac{p_{in} Q_G / V_G}{\rho_L g H Q_L / V_r}.
$$

Here $Q_G$ and $Q_L$ are actual inlet volume rates and $V_r$ is the riser volume.
A ratio below one indicates that the liquid head can grow faster than upstream gas
pressure. `getRiserFillingTimeSeconds()` gives $V_r/Q_L$, the time to supply one empty
riser volume. Neither value sets the transient period. Missing forward rates or an
inapplicable screen give NaN. See [Malekzadeh (2012), Eq. 10.2 and §10.5](https://repository.tudelft.nl/record/uuid:b034c1e8-4226-4355-8fce-6f5ae642a5c0).
The Taitel status and the rate ratio are independent. Neither switches on oscillations.

**Transient calculation.** `configureSevereSlugging()` assumes zero extra gas space.
Its overload takes the actual gas volume outside the mesh at first-cell pressure.
Do not count gas already present in the flowline or combine this with a separate
`UpstreamCompressibleVolume` boundary. The preset uses the stream phase split, enables
adaptive stepping and gas return, and disables mass transfer and empirical slug tracking.
Call `run()` after configuration, geometry or feed composition changes to initialize the face state and clear
interval history. Selecting a standard time integration method exits this mode. Review the
other preset switches when changing methods.

The internal step requires a constant bore and stores velocity at faces. It eliminates the two phase momenta to obtain
one tridiagonal pressure solve per donor iteration, transports each phase with a shared
signed face flux and recovers pressure from the transported masses. The time step is
limited by material motion and reduced on inadmissible trials. Gas density scales with
absolute pressure at fixed temperature and compressibility factor. The liquid has a
linear bulk response. Oil and water have separate mass balances and share a velocity.
This is an isothermal, frozen-composition calculation without interphase transfer,
heat input or liquid return from the separator.

**Long studies.** Without a configured limit, the number of attempted substeps allowed in one
call follows its duration: 20 attempts for each substep of the largest duration, at least 50,000
and at most 10 million. `getMaximumTransientSubsteps(seconds)` returns the limit, and
`setMaximumTransientSubsteps(int)` replaces it. A call that uses all attempts throws with
`attempt limit reached` and the numbers of accepted and rejected attempts.

By default the analysis covers only the last complete call, with warm-up relative to its start.
To sample profiles between short calls and still get cycle statistics, let the calls share one
history:

```java
pipe.setAccumulateSevereSluggingHistory(true);
for (int call = 0; call < 60; call++) {
  pipe.runTransient(10.0, java.util.UUID.randomUUID());
}
var accumulatedCycles = pipe.analyzeSevereSlugging(20.0);
```

The warm-up is then relative to the start of the history. `run()` clears the history. The statistics
compare the outlet with one liquid feed rate, so `analyzeSevereSlugging` throws when the feed
rate or outlet pressure has changed within the history. Call `clearSevereSluggingHistory()`
after such a change. On Test 3 below with 24 cells, calls of 10, 1 and 0.25 s gave the same 13
cycles and 13 blowouts as one call of 600 s, with a period of 42.56 to 42.67 s against 42.61 s
(checked 2026-12-31).

**Loads for a structural model.** After a transient call, `getFlowInducedLoads()` gives the loads of the
fluid on the pipe, and `setFlowLoadHistoryEnabled(true)` stores them at every accepted time step:

```java
pipe.setFlowLoadHistoryEnabled(true);
pipe.runTransient(300.0, java.util.UUID.randomUUID());

TwoFluidPipeLoadHistory history = pipe.getFlowLoadHistory();
double[] seconds = history.getTimeSeconds();
double[][][] newton = history.resultantForces(101325.0); // [time][cell][x, y, z]

TwoFluidPipeLoads endState = pipe.getFlowInducedLoads();
double[] kgPerMetre = endState.getFluidMassPerLength();
double[] facePressurePa = endState.getFacePressure();
```

The force on a cell of length $L$ and area $A$ is what the momentum balance of the fluid leaves for the pipe:

$$
\mathbf{F} = [J_1 + (p_1-p_{ext})A]\,\mathbf{t}_1 - [J_2 + (p_2-p_{ext})A]\,\mathbf{t}_2
- \frac{dM}{dt}L\,\mathbf{t} - m g L\,\mathbf{e}_z
$$

Here $J$ is the momentum flux of gas and liquid through a face, $M$ the momentum per length, $m$ the fluid mass
per length and $\mathbf{t}$ a unit tangent. Friction, fluid weight and bend forces are included. The sum over
all cells fulfils the momentum balance of the whole pipe.

- **Axes:** x is horizontal towards the outlet and z is upwards, with the inclinations of the hydraulic model. For a
  route that also bends in the horizontal plane, pass the position of each cell face:
  `resultantForces(facePositions, 101325.0)`. Positions that do not fit the cell lengths and rises are refused.
- **External pressure:** one absolute pressure for the whole pipe. The pressure part follows the internal bore. With
  water outside, give the head of the water and the buoyancy to the structural model.
- **Not included:** steel weight, added mass and the effect of pipe motion on the flow.
- **Time axis:** simulation time since `run()`, with uneven steps. The stored calls are the same as for the cycle
  statistics, and `clearSevereSluggingHistory()` clears both. Discard the start, where the flow leaves the steady
  solution.
- **Size:** 56 bytes for each cell and time step. `setFlowLoadHistoryInterval(seconds)` stores fewer steps, but a
  force peak between two samples is then lost. Storage stops at 400 MB with a warning, and `isComplete()` is false.
- **Mesh:** local forces follow the angle between the cells, so repeat with shorter cells at bends.

These loads exist only for the staggered step. `SlugImpactForce.bendForce` is the hand calculation for one slug in
one bend, without pressure, weight and inertia. In the synthetic lazy-S riser of
[Riser shape and S-risers](equipment/pipelines.md#riser-shape-and-s-risers), with 0.3 m/s liquid and 0.5 m/s standard
gas, the largest momentum part over 2 m at the arch was 62 N with 0.25 m cells. `bendForce` with the values of the
cell at the crest gave up to 80 N. The whole force there, with pressure and weight, varied between 104 and 533 N
(checked 2027-01-01). None of this has been compared with measured loads.

**Reading results.** For changing boundaries, use successive `runTransient` calls.
The analysis resamples first-cell pressure from accepted steps for the existing cycle analysis.
Small residual oscillations can cross the mean. Check pressure swing together with
repeated liquid unloading from at most 75% to at least 125% of the inlet liquid rate.
Peak surge is the maximum mass in an initially empty receiver draining at that feed
rate whenever liquid is available. It depends on the selected observation window.

**Peak liquid rate for sizing.** `maximumLiquidRateKgPerS()` is the rate of one solver step. It grows with a finer
mesh, because the liquid front gets steeper, and it also changes with the time step. Do not size a separator or a valve
from it. `getSevereSluggingPeakLiquidRate(warmUpSeconds, windowSeconds)` gives the highest rate averaged over a time
that you choose, for example the response time of the level control. The table is for a synthetic lazy-S riser
(76.2 mm, 19.81 m flowline at -3°, 12.6 m water depth, crest at 6.2 m and sag at 7.9 m depth, 0.0784 m³ upstream gas,
600 s with 100 s warm-up, master `dfb06230`, 2027-01-01). All rates are in t/h.

| Superficial liquid / gas | Largest cell, m | One step | 1 s | 5 s | 10 s | 20 s | Surge, kg |
|---|---:|---:|---:|---:|---:|---:|---:|
| 0.30 / 0.50 m/s | 2 | 26.3 | 26.2 | 24.4 | 22.0 | 14.7 | 60.6 |
| | 1 | 29.9 | 29.4 | 27.4 | 22.9 | 15.3 | 62.6 |
| | 0.5 | 43.0 | 38.5 | 32.7 | 24.1 | 15.4 | 64.7 |
| | 0.25 | 56.1 | 37.3 | 32.6 | 23.8 | 15.5 | 63.7 |
| | 0.125 | 52.4 | 42.3 | 33.7 | 22.7 | 14.7 | 59.2 |
| 0.50 / 1.00 m/s | 2 | 22.7 | 21.4 | 17.1 | 13.4 | 11.1 | 23.8 |
| | 1 | 27.2 | 25.5 | 17.3 | 13.0 | 11.1 | 26.2 |
| | 0.5 | 34.2 | 28.0 | 19.1 | 13.9 | 11.6 | 30.3 |
| | 0.25 | 47.8 | 34.5 | 18.7 | 12.5 | 11.1 | 26.6 |
| | 0.125 | 52.4 | 36.5 | 18.0 | 11.8 | 10.7 | 21.5 |

From 1 m to 0.25 m cells the rate of one step grows by 88 % and 76 %, and the 10 s average changes by 4 % in both cases.
The step size matters too: with 0.25 m cells and four times as many steps, the rate of one step at 0.30 / 0.50 m/s is
39.7 and not 56.1 t/h, and the 10 s average is 23.4 t/h. At 0.50 / 1.00 m/s the cycles are short and irregular. There
the 10 s average of all mesh and step combinations that were run is between 11.8 and 17.3 t/h, and the surge between 21.5
and 31.4 kg, so treat these as a range. Averaging does not replace a comparison of at least two meshes, and no value in
the table has been compared with a measurement.

`getLastMassBalanceReport()` gives signed transfers across the pipe faces. For a
feed-to-outlet balance, add the change in external gas mass to the pipe inventory change.
The outlet stream represents the net interval rate, with composition from forward phase
transfers and a flash at outlet pressure. Use the report for signed phase amounts when
gas returns from the pressure boundary.

#### Riser with a receiving separator

In a severe-slugging cycle, gas can flow from the separator back into the riser while liquid
builds up. A process stream has no negative flow. Without a connection, that gas enters the riser
but never leaves the separator, so the plant gains mass. `connectReceivingSeparator` closes the
balance:

```java
Separator separator = new Separator("receiver", pipe.getOutletStream());
separator.run();
separator.setCalculateSteadyState(false);
pipe.connectReceivingSeparator(separator);
for (int step = 0; step < 200; step++) {
  java.util.UUID id = java.util.UUID.randomUUID();
  pipe.runTransient(0.5, id);
  separator.runTransient(0.5, id);
}
double returnedGasKg = separator.getReturnGasLedger().getMassKg();
```

Call `configureSevereSlugging` and `run()` on the pipe first, and use the pipe outlet stream directly as
a separator inlet. The units can also be in a `ProcessSystem`, with the pipe before the separator.
In each step:

1. The pipe uses the pressure that the separator had at the start of the step.
2. The outlet stream has the phases that flowed out. Gas that came back is not subtracted from it.
3. The separator takes `pipe.getReturnGasRate()` from its gas phase, with the composition and
   enthalpy of that gas. `Separator` and `ThreePhaseSeparator` both support this.

The invented S-riser of `TwoFluidPipeReceivingSeparatorTest` has a 0.5 m x 3 m separator with pressure and
level control. Mass error is the mass in both units plus the export, minus the start mass and the feed
(352 kg in 300 s):

| Coupling | Step, s | Gas returned, kg | Mass error, kg |
|---|---:|---:|---:|
| Outlet stream only | 0.5 | 0.0835 | 0.0834 |
| `connectReceivingSeparator` | 0.5 | 0.0827 | below 1e-12 |
| `connectReceivingSeparator` | 0.25 | 0.0773 | below 1e-12 |

Limits:

- The pipe keeps the gas composition of its feed. The total mass is exact, but a component balance over both
  units is wrong by `getReturnGasLedger().getCompositionDifferenceKg()`, here 1.2e-6 kg of nitrogen in
  300 s. The difference grows when the separator has another feed with a different gas.
- The pipe is isothermal and has no energy balance. Only the separator side of the returned enthalpy is counted.
- The pressure is exchanged once per step. Repeat with half the step to check the result.
- `analyzeSevereSlugging` covers only the last call here. An accumulated history is refused, because the separator
  pressure changes. Store the pressure and flow of each step instead.
- The transactional step of `ProcessSystem` does not include `TwoFluidPipe`.

#### Riser with a topside choke and a receiving separator

A dynamic `ThrottlingValve` calculates its own flow and writes it to its inlet stream. After a severe-slugging
pipe this is wrong, because the pipe has already moved another amount: in the case below, a third of the feed
disappears, and the riser does not feel the opening. NeqSim logs a warning when this happens. Connect the three units
instead:

```java
ThrottlingValve choke = new ThrottlingValve("topside choke", pipe.getOutletStream());
choke.setOutletPressure(1.2, "bara");
choke.setKv(23.9);
choke.setPercentValveOpening(50.0);
choke.run();
Separator separator = new Separator("receiver", choke.getOutletStream());
separator.run();
choke.setCalculateSteadyState(false);
separator.setCalculateSteadyState(false);
pipe.connectReceivingSeparator(choke, separator);
for (int step = 0; step < 200; step++) {
  if (step == 100) {
    choke.setPercentValveOpening(35.0);
  }
  java.util.UUID id = java.util.UUID.randomUUID();
  pipe.runTransient(0.5, id);
  choke.runTransient(0.5, id);
  separator.runTransient(0.5, id);
}
double pressureBeforeChokeBara = pipe.getOutletPressure("bara");
```

The units can also be in a `ProcessSystem`, in the order pipe, choke, separator. In each step:

1. The pipe reads the choke opening and the separator pressure.
2. Each internal step of the pipe (here about 0.05 s) solves the pressure before the choke together with the cell
   pressures, so that the flow out of the last cell is the flow that the choke passes. With mass rate $m$, volume rates
   $q$, and the conductance $K = 0.01\,(K_v/3600)^2$ at the present opening, the pressure drop follows from
   $m\,(q_{gas}/Y^2 + q_{liquid}) = K\,\Delta p$. This is the default valve equation of NeqSim for liquid alone and for
   gas alone, where $Y$ is the expansion factor of IEC 60534-2-1. `setAllowChoked(true)` on the valve limits the gas part
   at the critical pressure ratio.
3. The choke moves its actuator and passes the flow of the pipe on, with an isenthalpic pressure drop.
4. Gas that returned through the choke is taken from the separator, as without a choke. Gas and liquid cannot pass
   each other in the choke. If they would, the smaller volume flow is stopped.

Results for the invented S-riser of `TwoFluidPipeReceivingChokeTest` (43 cells, feed 1.174 kg/s, 300 s, opening 50 %,
35 % from 100 s, 50 % from 200 s):

| Coupling | Step, s | Out of pipe, kg | Through choke, kg | Largest mass error, kg |
|---|---:|---:|---:|---:|
| Streams only | 0.5 | 348.19 | 228.50 | 120 |
| `connectReceivingSeparator(choke, separator)` | 0.5 | 344.05 | 344.05 | below 1e-11 |
| `connectReceivingSeparator(choke, separator)` | 0.25 | 344.06 | 344.06 | below 1e-11 |

The range of the inlet pressure shows whether the cycles continue. It is taken from 400 to 600 s with a fixed opening:

| Largest cell, m | 100 % open, bara | 50 % open, bara | 35 % open, bara |
|---:|---:|---:|---:|
| 1 | 2.14 to 2.25 | 2.56 to 2.56 | 2.94 to 2.94 |
| 0.5 | 2.15 to 2.27 | 2.59 to 2.59 | 2.97 to 2.97 |
| 0.25 | 2.14 to 2.30 | 2.14 to 2.48 | 2.38 to 2.69 |

**Do not conclude from one mesh that an opening stops the slugging.** With 1 m and 0.5 m cells the flow becomes steady at
50 % and 35 % opening. With 0.25 m cells it still cycles. None of these values has been compared with a measurement.

Limits:

- Only `ThrottlingValve` and `ControlValve` with the default sizing method are accepted. Liquid is not choked, no liquid
  flashes inside the valve, and the phases have the same velocity in it.
- A new opening acts on the pipe from the next step, and the separator pressure is exchanged once per step. Repeat with
  half the step.
- A closed choke is allowed while the riser fills. If it stays closed until liquid reaches the gas space at the pipe
  inlet, the step stops with an error, because the model has no liquid in that space.
- `getOutletPressure` is the average pressure before the choke in the last call. A value set with `setOutletPressure` is
  only used by the next steady `run()`.
- The limits of the connection without a choke, above, also apply here.

The same native receiving-choke connection can be constructed from a bounded
single-feed `runDynamic` process JSON, with explicit mesh, choke sizing and
receiver control philosophy. See the
[coupled riser input and mass-balance contract](../../neqsim-mcp-server/docs/API_REFERENCE.md#coupled-severe-slugging-riser-choke-and-receiver-in-rundynamic).
This does not extend the physical qualification or the whole-plant component
and energy accounting of the native model.

#### Riser with an inlet choke

A dynamic `ThrottlingValve` before a severe-slugging pipe calculates its flow from the pressure of its outlet stream. The
pipe takes that flow as given and does not change that pressure. The feed then stays constant while the pressure in the
pipe goes up and down, and the pressure after the choke can differ much from the pressure in the pipe. Connect the
choke to let the feed follow the pipe pressure:

```java
choke.setCalculateSteadyState(false);
pipe.connectInletChoke(choke);
for (int step = 0; step < 200; step++) {
  if (step == 100) {
    choke.setPercentValveOpening(35.0);
  }
  java.util.UUID id = java.util.UUID.randomUUID();
  choke.runTransient(0.5, id);
  pipe.runTransient(0.5, id);
}
double feedRate = choke.getInletStream().getFlowRate("kg/sec");
double pressureAfterChokeBara = choke.getOutletStream().getPressure("bara");
```

The outlet stream of `choke` is the inlet stream of `pipe`, and `configureSevereSlugging(...)` and `run()` come first.
In a `ProcessSystem`, use the order source, choke, pipe. `connectReceivingSeparator(...)` can be used at the same time,
with or without a topside choke. In each step:

1. The choke moves its actuator. The pipe reads the opening and the pressure, temperature and phases before the choke.
2. Each internal step of the pipe (here about 0.05 s) solves the flow through the choke together with the cell pressures.
   With the gas and liquid volumes $v$ of one kilogram of fluid before the choke, the flow is
   $m = \sqrt{K\,\Delta p / (v_{gas}/Y^2 + v_{liquid})}$, where $K$ and $Y$ are those of the topside choke above, and
   $\Delta p$ is the pressure before the choke minus the pressure of the first cell. An upstream gas space has the same
   pressure as that cell.
3. The streams before and after the choke get the average flow of the step. The outlet stream of the choke gets the
   pressure of the first cell at the end of the step (`getInletPressure()`) and the enthalpy before the choke.

Results for the invented S-riser of `TwoFluidPipeInletChokeTest` (43 cells, source at 3.5 bara, Kv 9.81, 0.5 s steps,
300 s, opening 50 %, 35 % from 100 s, 50 % from 200 s):

| Coupling | Feed at 50 %, kg/s | Feed at 35 %, kg/s | Largest pressure difference choke to pipe, bar | Largest mass error, kg |
|---|---:|---:|---:|---:|
| Streams only | 1.174 | 0.822 | 0.54 | below 1e-11 |
| `connectInletChoke(choke)` | 1.06 to 1.21 | 0.72 to 0.85 | 0 | below 1e-11 |

With 0.25 s steps the feed over 300 s is 304.3 kg, against 304.5 kg with 0.5 s. The average feed at a fixed 50 % opening
is 1.13 kg/s with cells of 1, 0.5 and 0.25 m. Nothing has been compared with a measurement.

Limits:

- For a mixture, the connected choke also counts the expansion of the gas. The valve alone uses the mixture density
  before the valve. The same Kv can therefore give less flow after the connection. The flow is proportional to the Kv.
- The choke does not pass flow back. The feed is zero while the pipe has the higher pressure.
- The pipe keeps the phases of the feed it was initialized with, and the flow enters with those phase fractions. The
  component balance is then exact, but a step stops with an error when the composition before the choke changes. Call
  `run()` again in that case. The pipe has no energy balance, so the temperature change over the choke does not reach it.
- Only `ThrottlingValve` and `ControlValve` with the default sizing method are accepted.
- The pressure before the choke is read once per step. Repeat with half the step.
- `analyzeSevereSlugging` needs one feed rate. It stops with an error when the feed has changed, which is normal here.
- The transactional step of `ProcessSystem` does not include `TwoFluidPipe`.

#### Staggered-step benchmark and limits

`TwoFluidPipeSevereSluggingTest` uses the 19.81 m flowline and 14.94 m riser with
76.2 mm bore, nitrogen and a 220 g/mol oil surrogate at 25 °C. Additional gas space
of 78.4 L was fitted to Test 3 in [PR #6320](https://github.com/equinor/neqsim/pull/6320)
and held fixed for Tests 2 and 4. Reference values are the digitized traces from
[Tengesdal (2002)](https://www.bsee.gov/sites/bsee.gov/files/tap-technical-assessment-program/397aa.pdf),
Figures 5-5 to 5-7, recorded in `tengesdal_2002_cycles.csv` in that PR at `8049717`.
The table compares the first-cell pressure after discarding 20 s of a 600 s run on 24 cells.

| Test | Slope | Liquid / standard gas (m/s) | Measured / simulated period (s) | Measured / simulated swing (kPa) | Simulated pressure cycles |
|---|---:|---:|---:|---:|---:|
| 2 | −1° | 0.20 / 0.68 | 63.9 / 66.3 | 95.1 / 92.3 | 8 |
| 3 | −3° | 0.50 / 1.00 | 37.4 / 42.6 | 94.8 / 109.7 | 13 |
| 4 | −5° | 0.51 / 1.01 | 38.4 / 44.9 | 97.9 / 111.6 | 12 |

For Test 3, Taitel gives a stable margin of 5.45 kPa while the pressure-rate ratio
is 0.724. Both screens miss Test 2. With no extra volume, the 16-cell Test 3 control
settles without repeated unloading. The fitted result is sensitive to the connected
volume. The 24-cell initial flowline holdup of 0.3371 still falls below the original
0.33858 lower limit in #3298. The original qualification below remains open.

| Test 3 cells | Period (s) | Swing (kPa) | Peak excess (kg) | Peak liquid rate (kg/s) | Accepted steps | Rejected |
|---:|---:|---:|---:|---:|---:|---:|
| 16 | 43.64 | 108.1 | 55.62 | 14.69 | 12,017 | 0 |
| 24 | 42.61 | 109.7 | 55.80 | 17.26 | 12,132 | 0 |
| 32 | 42.44 | 111.0 | 56.07 | 19.44 | 12,424 | 0 |

The largest relative phase mass residual across these three meshes was below
$4\times10^{-14}$. The instantaneous peak liquid rate is still mesh sensitive.
The additional water test checks conservation only. These measurements cover
a low-pressure laboratory rig and do not qualify field-scale or three-phase predictions.

### Public severe-slugging benchmark

The diagnostic and transient solver are checked against Tengesdal's public 2002 air–mineral-oil
experiments in a 3-inch, -3-degree flowline and 14.94 m riser. The source data and the assumptions
needed to reproduce them are recorded with the tests instead of being treated as an undocumented
commercial-simulator comparison.

The diagnostic benchmark uses all 55 operating points in Figure 4-8 and the superficial
velocities and uncertainties in Table A-3. Figure symbols were digitized as 26 severe-slug,
14 transition, and 15 stable observations. Transition points are reported separately and are not
scored as either binary class. With homogeneous inlet holdup, the published effective upstream
volume, 856 kg/m³ liquid density, atmospheric separator pressure, and a 0.89 gas-cap void
fraction, the current Taitel screen gives:

| Experimental class | Predicted severe | Predicted stable |
|--------------------|------------------|------------------|
| Severe slug | 22 | 4 |
| Stable | 8 | 7 |
| Transition (not scored) | 6 | 8 |

This is 70.7% binary accuracy, 84.6% severe-slug recall, and 46.7% stable recall. It is useful as
a conservative screen but is not a high-specificity classifier and must not be described as
quantitative dynamic validation.

The slow dynamic benchmark exercises large-facility Test 3 ($v_{SL}=0.50$ m/s and standard
$v_{SG}=1.00$ m/s). The fixture selects `setUseStreamPhaseSplit(true)` so pressure
oscillations in the first cell preserve the phase proportions of the supplied air–oil surrogate.
At 2.3 bara the surrogate stream supplies 4.749 g/s of free gas. An equilibrium flash at the
24-cell steady inlet pressure of 1.697 bara would supply 4.944 g/s. The stream split includes
nitrogen dissolved in the oil surrogate at the feed conditions. The five 180 s trajectories characterize coupled numerical progress,
conservation, repeatability, mesh sensitivity, and outer-step sensitivity. The exact 600 s
qualification is opt-in under #3298. It checks upstream pressure amplitude and period, repeated
liquid production, initial holdup, solver limiters, rejected steps and phase mass closure.
On 6 September 2026, the candidate with the wall-force and slip corrections completed all five
100 s characterization trajectories and passed all seven active checks with their original
fixtures and assertions. The resolved reference produced a 29.768 kPa pressure amplitude and a
30.55 s liquid-production period. Across the reference, perturbed, refined-mesh and coarser-step
trajectories, amplitudes were 23.640–29.768 kPa and periods were 11.30–30.55 s. Every trajectory
completed its requested time without rejected substeps or outlet-backflow clamping. These
supporting checks do not establish sustained experimental agreement.

The same candidate exercised the exact disabled 600 s method without changing its annotations
or acceptance targets. It completed the requested physical time but failed these requirements:

| Qualification metric | Observed | Unchanged acceptance requirement |
|----------------------|----------|----------------------------------|
| Pressure amplitude | 36.301 kPa | 68.6–127.4 kPa |
| Liquid-production cycle period | Not resolved | 26.6–49.4 s |
| Completed settled liquid-production cycles | 0 | At least 2 |
| Initial steady flowline holdup | 0.330546 | 0.33858–0.34542 |
| Sticky pressure-correction limit | Activated | Must remain inactive |

The 600 s trajectory had no rejected substeps or outlet-backflow clamp. Captured phase and total
mass-closure diagnostics were below $1.6\times10^{-15}$, but the phase-conservation assertions
follow the failing assertion group and were not reached. The mean settled flowline holdup was
0.95, while the high-frequency pressure signal had a 0.531 s period; that signal is not the
required liquid-production cycle. The earlier pressure/EOS-only candidate gave a 40.909 kPa
amplitude and a 56.167 s liquid-production period, so the new closure corrections do not establish
an improvement in experimental severe-slugging accuracy. The temporary explicit source-CFL
stall is resolved by retaining the acoustic step for explicit integrators; the physical
qualification remains open.

The pressure series used by this Test 3 implementation is `getPressureProfile()[0]`, the first
flowline cell at the upstream inlet, not the cell next to the flowline–riser bend. Earlier
riser-base labels for these metrics were incorrect. The digitized experimental target is also
an inlet-pressure trace. The existing inlet sample, 600 s fixture, and amplitude/period gates
remain unchanged; pressure at the physical bend requires a separately identified probe and
has not been qualified by this inlet comparison.

The active tests must not weaken or replace the sustained qualification contract merely to make
a trajectory pass. The fixed 0.342 holdup target is a historical numerical regression value,
not a measured holdup from the pressure trace.

The qualification's ±30% amplitude and period tolerances are relative to the experimental
targets: 68.6–127.4 kPa around 98 kPa, and 26.6–49.4 s around 38 s. They do not use the
symmetric relative difference used for mesh comparisons, which would admit overprediction
beyond 30%. A separate fast regression test exercises these acceptance boundaries and rejects
non-finite predictions even without running the long qualification trajectory.

This benchmark previously reported a riser-head-scaled swing of 0.40–0.54 heads and a tracked slug
of about 2 m. Those results did not come from the momentum balance. The minimum-slip hold-up bound
was written as $\alpha_L \ge \lambda_L \cdot S$, which is a slip statement only in the lean-gas
limit: its exact slip ratio is $S\,v_{SG} / (v_{SG} + v_{SL}(1-S))$, which diverges at
$v_{SL} = v_{SG}/(S-1)$, and as a hold-up it exceeds one for $\lambda_L > 1/S$. At this facility's
no-slip fraction of 0.33 with $S=2$ it evaluated to 0.67, fed back through the reduced gas area,
and saturated at its 0.9 clamp in **every** section of both the flowline and the riser. The line
was held liquid-full by a constant and the reported cycle was that constraint oscillating. The
bound is now inverted properly, $\alpha_L \ge X/(1+X)$ with $X = S\,v_{SL}/v_{SG}$, which is below
one at every liquid loading; the flowline then solves to a hold-up of 0.334 with the liquid running
downhill at 1.51 m/s against a gas velocity of 0.60 m/s.

In the earlier closure, the Taylor-bubble film in the riser hit its 0.2 thickness clamp
and returned a film hold-up of 0.64, pinning the riser slug unit at the 0.9 clamp.
Withdrawing that saturated film then gave 1.59 riser heads at 16 sections but 3.50
heads at 24 sections, so that historical candidate was not mesh converged.
The current closure rejects an annular film once it reaches the bridging holdup
and uses a separate slug-unit film balance. The historical swings are not validation
results for this closure; severe-slug amplitude and mesh convergence remain open.

Individual pressure extremes vary with the grid, outer timestep and inlet perturbation. The
sustained test therefore checks the median swing of completed pressure cycles as well as the
full settled-window range. Each must lie within the experimental amplitude band.

Earlier closure-development runs evaluated a four-member ensemble — 16 sections at 0.1 s, the same
case with a $10^{-12}$ inlet perturbation, 24 sections at 0.1 s, and 16 sections at 0.2 s — to
separate trajectory-robust from trajectory-sensitive quantities. Those runs activated the outlet
backflow clamp and therefore remain diagnostic development evidence only:

| Quantity | Observed across the ensemble | How it is asserted |
|----------|------------------------------|--------------------|
| Phase-resolved and total mass closure | below $10^{-15}$ | below $10^{-10}$ |
| Time-averaged inlet pressure | 176.5–178.3 kPa, spread below 1% | mesh, outer-step and perturbation agreement within 8% |
| Outlet-liquid blowout and fallback | present in every realization | above 1.25 and below 0.75 of the liquid feed rate |
| Peak-to-peak inlet pressure | 7.5–10.4 kPa, or 0.060–0.083 riser heads | inside 0.02–0.20 riser heads, recorded as a known limitation |
| Apparent cycle period | 13.2–14.4 s | each realization above the riser filling time, and the ensemble mean below the experimental 38 ± 2 s |
| Maximum tracked outlet slug | 0 m in every realization | asserted to be zero, so a non-zero length forces re-measurement |

The green experimental `SS` trace in Tengesdal Figure 5-6 (printed page 91, physical PDF page 111)
gives approximately 98 ± 5 kPa inlet-pressure amplitude and 38 ± 2 s cycle period by direct figure
digitization. These are not printed tabular values, and the black `Model` trace is excluded. The
values are independent benchmark targets only; they are not Troll C plant values. No clamped or
non-progressing NeqSim trajectory may be compared with them as a valid prediction.

The dynamic reproduction uses the physical 19.81 m flowline plus riser, 0.0762 m diameter,
atmospheric outlet, nitrogen as an air surrogate, and a single non-volatile TBP fraction fitted to
the reported Crystex density. The source does not give a case-specific temperature or a full oil
assay, so 25 °C and the TBP molecular weight are explicit modelling assumptions. No additional
variable-volume tank is configured because the report does not identify one as part of Test 3;
compressibility in the documented 19.81 m flowline remains in the coupled pipe model. On coarse grids, the representation of the bend and
the position of the pressure boundary affect both the transient pressure and the liquid cycles. The steady-state initialization runs with the
wall-clock guard disabled and each realization asserts that the guard did not fire, so the reported
results do not depend on the speed or load of the executing machine. The stochastic slug tracker
uses a fixed benchmark seed; ordinary simulations retain its non-deterministic default. Only the
explicit RK4 path is covered; no IMEX severe-slugging validation is claimed.

The oil surrogate also has an independently identified property mismatch. Table 4-1 of the source
reports Crystex kinematic viscosity of **18.9 cSt at 40 °C**. Flashing the current surrogate at
40 °C and 1.01325 bara gives **5.60685 cSt**, 70.3% lower; at the fixture's assumed 25 °C it gives
8.02907 cSt. Matching the reported density does not establish viscosity agreement. A measured
viscosity at the Test 3 operating temperature would help constrain this input. A separate
Tulsa study measured an oil/water viscosity ratio of 29.6 and density ratio of 0.85 at
25.6 °C. A later review identifies that oil as Crystex AF-M.
[Trallero et al. (1997)](https://doi.org/10.2118/36609-PA),
[oil identification in Table 2](https://eprints.gla.ac.uk/218303/7/218303.pdf).

The benchmark uses the original oil surrogate and gas volume for both grids. Its pressure
and period targets were fixed before these runs.

Two 600 s runs on 6 December 2026 used the same feed, closure settings, 16 cells, 0.1 s outer
step and 20 s warm-up. The historical profile sampled elevations on a uniform grid. The explicit
face profile divided the pipe into nine flowline cells and seven riser cells, placed the bend
on their shared face and imposed the prescribed pressure at the physical outlet face.

| Settled result or diagnostic | Historical profile | Explicit face profile | Acceptance |
| --- | ---: | ---: | --- |
| Inlet-pressure range, kPa | 106.02 | 32.53 | 68.6–127.4 |
| Median completed pressure-cycle swing, kPa | 34.18 | 0.009 | 68.6–127.4 |
| Inlet-pressure period, s | 4.32 | 1.10 | 26.6–49.4 |
| Completed outlet-liquid cycles | 37 | 0 | At least 2 |
| Initial flowline holdup | 0.32854 | 0.33720 | 0.33858–0.34542 (numerical regression) |
| Pressure correction reached its limit | Yes | No | No |
| Largest relative phase or total mass residual | $1.55\times10^{-15}$ or less | $1.16\times10^{-15}$ or less | Below $10^{-9}$ |

Both runs reached 600 s without rejected substeps or outlet backflow clamping. The explicit
face run had a 10th-to-90th percentile pressure range of only 0.0094 kPa. Its detected
pressure extrema do not establish a production cycle. The study changes both terrain
representation and outlet pressure placement. It does not isolate their individual effects.
Sustained severe-slug prediction remains unqualified for this experiment.

Run the public checks with:

```bash
./mvnw -Dtest=SevereSluggingBenchmarkHarnessTest test
./mvnw -DexcludedTestGroups= -Dtest=SevereSluggingExperimentalBenchmarkTest test
./mvnw -DexcludedTestGroups= -Dneqsim.tengesdal.sustained=true -Dtest=SevereSluggingSustainedQualificationTest test
```

Source: J. Ø. Tengesdal, *Investigation of Self-Lifting Concept for Severe Slugging Elimination in
Deep-Water Pipeline/Riser Systems* (2002),
[BSEE Technical Assessment Program report](https://www.bsee.gov/sites/bsee.gov/files/tap-technical-assessment-program/397aa.pdf).

#### 3. Uphill Liquid Fallback
Uses Turner droplet model for critical gas velocity:
```java
double vG_critical = 3.0 * Math.pow(sigma * g * (rhoL - rhoG) / (rhoG * rhoG), 0.25);
if (vG < vG_critical) {
    // Liquid fallback occurs
}
```

#### 4. Downhill Drainage
```java
double drainageRate = Math.sqrt(2 * g * dz * holdup);
```

## Simple Transient Wall Thermal Model

Selecting `setIncludeEnergyEquation(true)` enables sensible-temperature transport even when the
overall heat-transfer coefficient is zero. An adiabatic boundary removes ambient heat exchange;
it does not remove advection or the selected pressure/elevation work. The default energy-disabled
configuration retains its isothermal transient behavior.

The external feed temperature enters through the boundary heat transport. During a thermal
transient, applying stream, flow, pressure or characteristic inlet conditions preserves the
first physical cell's finite thermal inventory instead of resetting that cell to the feed temperature.

Without radial layers, the transient thermal model places the configured wall heat capacity
between a fluid film and a wall-to-ambient path. The configured heat-transfer coefficient is
the overall bore-referenced $U$, including any added soil resistance. With inner diameter $D$,
outer wall diameter $D_o$, fluid-film coefficient $h_f$, and outer coefficient $h_o$, their
series resistance satisfies $1/U = 1/h_f + D/(D_o h_o)$.

`setPhysicalWallFilmSplit(true)` is the default. It estimates the film from the cell's local
phase state using a laminar constant-Nusselt or turbulent Dittus–Boelter correlation, and places
the remaining resistance outside the wall. Gas, oil, and water contribute their absolute local
mass throughputs separately, so oil/water counterflow cannot cancel into an apparently stagnant
liquid. This remains an approximate mixture film model using representative thermal conductivity
and heat capacity; it does not resolve phase-specific wetting or natural convection. The
configured stagnant inner coefficient is the lowest value of the film, also in laminar flow.

After a shut-in the insulation is the same as before, and the steel wall holds most of the heat of a gas line.
At rest, all of the resistance $1/U$ is therefore placed outside the wall: $h_o = U D/D_o$, with the film inside it. Up to a mean velocity
of 0.1 m/s the split changes gradually to the one above. This is for insulated lines, where the film is at least 2.5
times $U$. Between 2.0 and 2.5 times the change is also gradual, and below that the split is always as for flow. A shut-in line with much insulation then cools as one
body, with the time constant $C/(U \pi D)$, where $C$ is the heat capacity of the steel and the fluid per metre.

The film is never set below twice the overall $U$. When the estimate is lower, or when
`setPhysicalWallFilmSplit(false)` is selected, the two bore-referenced resistances of a flowing line are equal:
$h_f = 2U$ and $h_o = 2U D/D_o$. Both splits preserve the same steady overall heat loss, but
predict different wall temperatures and transient time scales. Choose the split and stagnant
coefficient against the fluid, insulation, and shutdown conditions being studied. This option
does not alter the multi-layer thermal model.

The local fluid/wall exchange and wall-to-ambient loss are solved together by backward Euler,
using the same heat exchange in the fluid and wall energy ledgers. This avoids an explicit
thermal stability restriction when the fluid inventory is small or the film conductance is
large. Advective and other thermal sources retain their existing time treatment; timestep and
mesh refinement are still required to assess transient accuracy. Changing the film-split option,
including repeating its current setting, preserves an already evolved wall-temperature profile
and therefore does not reset stored wall energy. A wall profile that has not yet been initialized
starts at the steady conduction temperature for the selected split.

## Multi-Layer Thermal Model

### New Classes
1. **RadialThermalLayer** - Represents a single thermal layer with material properties
2. **MultilayerThermalCalculator** - Calculates U-value and transient heat transfer

### Supported Layer Materials

| Material | k [W/(m·K)] | ρ [kg/m³] | Cp [J/(kg·K)] |
|----------|-------------|-----------|---------------|
| Carbon Steel | 50.0 | 7850 | 480 |
| FBE Coating | 0.3 | 1400 | 1000 |
| PU Foam | 0.035 | 80 | 1500 |
| Syntactic Foam | 0.15 | 650 | 1100 |
| Aerogel | 0.015 | 150 | 1000 |
| Concrete | 1.4 | 2400 | 880 |

### Usage Example
```java
TwoFluidPipe pipe = new TwoFluidPipe("subsea-export", inletStream);
pipe.setLength(20000.0); // 20 km
pipe.setDiameter(0.254); // 10 inch
pipe.setWallThickness(0.015); // before the layers, which read it once
pipe.setSurfaceTemperature(4.0, "C"); // Cold seabed

// Configure with 50mm PU foam + 40mm concrete
pipe.configureSubseaThermalModel(0.050, 0.040,
    RadialThermalLayer.MaterialType.PU_FOAM);

// Explicit shutdown assumption; the documented default is also 50 W/(m2 K)
pipe.setStagnantInnerHeatTransferCoefficient(50.0);

// Set hydrate formation temperature
pipe.setHydrateFormationTemperature(20.0, "C");

// Calculate cooldown time (30 hours for a gas at 60 °C and 100 bara)
double cooldownHours = pipe.calculateHydrateCooldownTime();
System.out.printf("Cooldown to hydrate: %.1f hours%n", cooldownHours);

// Run simulation
pipe.run();

// Get thermal summary
System.out.println(pipe.getThermalSummary());
```

### Thermal Calculations
- **Overall U-value**: Based on series thermal resistance through all layers
- **Coefficient ownership**: `setHeatTransferCoefficient(...)` is the simple-model or configuration-level overall
  U-value. In the multi-layer transient model it enables heat transfer but is not reused as a fluid-side film
  coefficient, so calling it before or after radial-layer configuration does not change closed-flow heat flux.
- **Closed-flow inner HTC**: `setStagnantInnerHeatTransferCoefficient(...)` controls the zero-throughput fluid-to-wall
  film coefficient independently. The default is 50 W/(m²·K), a pragmatic gas-rich shutdown assumption; set a
  case-specific value for the fluid inventory and natural-convection regime being studied.
- **Flowing inner HTC**: Cells with local face throughput use the model's turbulent Dittus-Boelter correlation, or in
  laminar flow the larger of the constant-Nusselt correlation and the stagnant value.
- **Transient response**: Backward-Euler radial conduction with thermal mass in each layer. The pipe includes
  fluid thermal inertia in the same tridiagonal solve, so a thin coating or small fluid inventory does not impose
  an explicit fluid/wall stability restriction. Advective and other non-wall sources retain their existing treatment.
- **Radial geometry**: Layer nodes use geometric midradii. Each fluid/ambient link includes its film resistance and
  the adjacent half-layer cylindrical resistance; interior links include both neighboring half resistances.
  For positive coefficients and conductivities, the long-time heat flux therefore matches the configured total
  cylindrical series resistance. Zero conductivity or a zero convective coefficient insulates the corresponding
  transient link; this does not change the legacy steady zero-coefficient API conventions.
- **Elevation work**: The simple and multi-layer routes include the same gravitational potential-energy source.
  Choosing a radial wall model must not remove uphill cooling or downhill heating from transported mass.
- **Cooldown time**: The simple model has one time constant: the heat capacity of the fluid and the steel wall, divided
  by the overall U-value. The multi-layer model divides every layer into thin rings, starts with the steady temperature
  profile, and solves the heat balance of the fluid and all rings until the fluid reaches the target. It counts the
  heat in the fluid, steel, coating, insulation and concrete or soil, and the resistance of the inner film, all layers
  and the outer film. The fluid has the density and heat capacity of the inlet stream. Heat of condensation and heat
  flow along the pipe are not included. For a gas line with 0.254 m inside diameter, 15 mm steel, PU foam and 40 mm
  concrete, the time from 60 to 20 °C with sea at 4 °C is:

  | PU foam | Multi-layer model | Simple model with the same U-value |
  |---------|-------------------|------------------------------------|
  | none    | 1.2 h             | 1.1 h                              |
  | 10 mm   | 7.3 h             | 7.7 h                              |
  | 25 mm   | 16.3 h            | 16.7 h                             |
  | 50 mm   | 30.0 h            | 30.2 h                             |
  | 100 mm  | 54.1 h            | 52.5 h                             |

  `calculateCooldownTime(...)` and `calculateHydrateCooldownTime()` start from the inlet stream temperature. After a run, use
  `calculateColdestSectionCooldownTime(...)` and `calculateColdestSectionHydrateCooldownTime()`, which start from the
  coldest temperature in the current profile (typically the riser base of an insulated tie-back). In a 15 km tie-back
  case the inlet-based value overstated the no-touch time because the inlet was about 20 °C warmer than the riser base.
- **Transient advection**: Uses the gas, oil, and water mass flow retained from each conservative AUSM+ integration
  stage, combined with the time integrator's own stage weights. Temperature transport therefore uses the same face
  fluxes that advanced the accepted hydrodynamic state without a second flux sweep. A CLOSED inlet or outlet has
  exactly zero advective sensible-energy transport, while internal convection can continue. Every cell reads from
  one pre-update temperature snapshot, so explicit advection is independent of the cell loop order. The external outlet
  face is outflow-only; reverse-flow upwinding applies only at internal faces.
- **Closed cooldown**: Radial wall/ambient heat exchange is evaluated for every physical cell, including section zero.
  The local conservative phase inventory supplies fluid thermal inertia, so a disconnected inlet stream's stored
  nominal rate cannot change a closed-domain temperature history. Each cell also owns an independent radial-layer
  temperature history, preventing repeated advancement or cross-cell mixing of stateful multilayer wall calculations.
- **Legacy energy ownership**: The post-step fluid/wall temperature model owns ambient heat exchange. The duplicate wall source
  in `TwoFluidConservationEquations` is disabled when this model is configured, avoiding two applications of the same
  heat loss.
- **Multilayer flux consistency**: The fluid and first radial layer use the same instantaneous pre-update
  fluid-to-wall heat rate. The outer-layer-to-ambient rate is retained from that same explicit step, so transient
  fluid-plus-layer energy closes against ambient heat loss rather than mixing transient wall storage with a steady
  overall-U estimate.
- **Thermal balance reporting**: After a thermal `runTransient(...)`,
  `getLastThermalEnergyBalanceReport()` returns fluid and wall energy changes, sensible advection, Joule-Thomson energy,
  composition-dependent interphase latent heat, ambient loss, and a signed residual in joules. With component transport
  enabled, the thermal step also runs for an adiabatic pipe so conservative sensible advection and latent effects remain
  coupled even when the external heat-transfer coefficient is zero. The report is `null` only when neither external
  heat transfer nor component transport is active, or when conservative thermodynamic recovery is selected. Pressure
  work and kinetic-energy storage are outside this legacy post-step thermal diagnostic; use the separate conservative
  report for the opt-in recovery route.

For validation, start from `run()`, close both boundaries, disable Joule–Thomson effects for an adiabatic invariant, and
check that a uniform state remains uniform. For cooldown, report absolute pressure, composition and mixing rule,
temperatures, heat-transfer coefficients, wall properties, mesh, time step, and units; verify that every cell approaches
ambient monotonically without undershoot. For deterministic compact regressions, require the thermal report to meet an
absolute residual of 1e-5 J or a relative residual of 1e-10, then demonstrate mesh and time-step refinement at nearby
conditions. This implementation does not claim OLGA or LedaFlow equivalence.

## Model Capabilities Summary

| Category | Feature | Method/Correlation |
|----------|---------|--------------------|
| **Conservation Equations** |
| Gas mass | Full continuity equation | Phase-resolved flash transfer |
| Oil mass | Full continuity equation | Equilibrium mass split / donor inventory |
| Water mass | Full continuity equation | Equilibrium mass split / donor inventory |
| Gas momentum | 1D momentum balance | Wall and interfacial shear |
| Liquid momentum | 1D momentum balance | Wall and interfacial shear |
| Mixture energy | Full energy balance | Optional J-T effect |
| **Closure Models** |
| Stratified holdup | Momentum balance | Taitel-Dukler geometry |
| Annular holdup | Film model | Ishii-Mishima entrainment |
| Slug holdup | Empirical correlation | Dukler correlation |
| Interfacial friction | Flow-regime specific | Multiple correlations |
| **Oil-Water Models** |
| Oil-water flow regime | OilWaterFlowRegimeDetector | Trallero/Brauner/Angeli classification |
| Phase inversion | Decarre-Fabre (1997) | Viscosity/density-ratio model |
| Emulsion viscosity | Brinkman correlation | Continuous/dispersed mixture |
| Water wetting | Per-section detection | Corrosion risk indicator |
| Water dropout | Velocity/holdup criterion | Accumulation risk flag |
| **Terrain Effects** |
| Low point accumulation | Froude criterion | Fr < 0.5 triggers accumulation |
| Riser-base liquid fallback | Local gas-carryover screen | Indicates possible local fallback only |
| Flowline-riser stability | Taitel (1986) quasi-steady criterion | Explicit topology-aware system diagnostic |
| Uphill fallback | Turner model | Critical gas velocity check |
| **Thermal Model** |
| Multi-layer heat transfer | Series resistance | RadialThermalLayer class |
| Cooldown calculation | Transient radial conduction with fluid heat capacity | MultilayerThermalCalculator |
| Hydrate/wax risk | Temperature tracking | Section-by-section monitoring |
| **Numerical Methods** |
| Time stepping | CFL-based | RK4 (default), IMEX, adaptive dt |
| Spatial discretization | Finite volume | AUSM+ flux splitting, MUSCL reconstruction |
| Mesh | Uniform or non-uniform | `generateRefinedMesh()` or `setSectionLengths()` |

## Steady-State and Dynamic Simulation Workflow

`TwoFluidPipe` supports both steady-state initialization and transient simulation. In normal use,
call `run()` first to build a physically consistent pressure, holdup, temperature, and flow-regime
profile. Then change a boundary condition and advance time with `runTransient(dt, id)` until the
profiles stop changing or match a new steady-state reference.

### Steady-State Simulation

For a fixed inlet stream and a calculated outlet pressure, configure the pipe geometry and call
`run()`:

```java
SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(293.15, 70.0);
fluid.addComponent("methane", 0.90);
fluid.addComponent("ethane", 0.06);
fluid.addComponent("propane", 0.04);
fluid.setMixingRule("classic");

Stream inlet = new Stream("inlet", fluid);
inlet.setFlowRate(4.0, "kg/sec");
inlet.setTemperature(20.0, "C");
inlet.setPressure(70.0, "bara");
inlet.run();

TwoFluidPipe pipe = new TwoFluidPipe("export line", inlet);
pipe.setLength(1000.0);
pipe.setDiameter(0.20);
pipe.setRoughness(1.0e-5);
pipe.setNumberOfSections(20);
pipe.run();
```

If the downstream pressure is known, set a constant outlet pressure before `run()`. The specified
pressure participates in the iterative momentum and thermodynamic solve: each property update uses
the boundary-aligned local pressure and temperature. The solver must settle both the hydraulic
profile and its flashed properties before reporting convergence. An explicit inlet pressure is
handled within the same iteration when it supplies the pressure boundary.

This replaces the earlier final-only pressure shift, which could leave phase densities evaluated
at a different pressure from the reported profile. The inlet stream remains unchanged. With fixed
mass flow and outlet pressure, the pipe inlet pressure is a calculated result; changing the feed
pressure as an initial guess must not determine a different converged single-phase solution.
Existing friction, holdup, slip and terrain closure defaults are retained. Correcting inconsistent
thermodynamic states can change an explicitly pressure-constrained result, so previous benchmark
values for those cases require re-evaluation on the tested revision.

Periodic steady flashes update properties while preserving the hydraulic in-situ split already
obtained from the slip closure. With phase transfer disabled, equilibrium inlet gas, oil and water
mass rates remain invariant along the steady line; density changes update transported phase volume
fractions without inventing a phase source before the transient starts. With phase transfer
enabled, local equilibrium repartitioning is retained and the transient carries matching
conservative sources. A newly appearing second liquid is seeded from the flash; subsequent momentum
sweeps determine its in-situ fraction. If one liquid disappears, the remaining liquid retains the
total hydraulic holdup for the next closure update. The slip calculation recovers the prescribed
liquid mass flux before splitting the transported volume flow between oil and water. It then
synchronizes bulk liquid velocity and momentum with the phase momenta, preventing slip from changing
the prescribed total liquid mass flow.

```java
pipe.setOutletPressure(55.0, "bara");
pipe.run();
double outletPressure = pipe.getPressureProfile()[pipe.getPressureProfile().length - 1] / 1.0e5;
```

### Dynamic Simulation After a Boundary Change

Dynamic simulations should start from a steady state. After changing a boundary condition, run the
transient solver long enough for the new stationary solution to be reached:

```java
pipe.run();
pipe.setOutletPressure(52.0, "bara");

UUID id = UUID.randomUUID();
double elapsedTime = 0.0;
while (elapsedTime < 60.0) {
  pipe.runTransient(2.0, id);
  elapsedTime += 2.0;
}
```

For regression tests, compare the transient profile after the boundary change with a second
`TwoFluidPipe` solved directly at the new boundary condition. A practical pressure-profile metric is
root-mean-square pressure difference across all sections; for compact tests a limit of 1-2 bar is a
useful sanity check. Treat acoustic pressure settling and material-inventory settling as separate
checks. Pressure waves can settle quickly, while liquid, oil, and water holdup profiles may require
one or more residence times to approach a stationary distribution. Do not impose the pressure-test
horizon on holdup convergence or force agreement by reconstructing conservative phase masses from
the stationary closure.

Transient holdup is reconstructed from the phase masses advanced by the finite-volume equations.
There is no separate post-step projection toward the steady-state holdup correlation. Such a
projection changes phase inventory without a boundary flux or mass-transfer source and makes the
error scale with pipe length. The earlier unreferenced 4 s relaxation time has therefore been
removed; steady-state closures remain part of initialization and the local closure/source terms.
Auxiliary terrain and slug trackers may maintain primitive diagnostics, but they do not rebuild the
finite-volume phase masses. Conservative source or flux coupling for those trackers remains future
model-development work.

At the steady-to-transient handoff, `run()` converts the final pressure, phase-holdup, density, and
velocity profiles into conservative phase mass, momentum, and energy exactly once. This conversion
defines the initial condition and advances no simulation time. For three-phase flow, the oil and
water momenta retain the independent phase velocities from the steady slip closure rather than being
collapsed to the bulk-liquid velocity. After the transient solve starts, the conservative phase
masses own cell inventory. A stream-connected inlet may update boundary composition and velocity for
its inlet flux, but it must not replace the first finite-volume cell's density or phase mass. The
coupled solver applies prescribed feed conditions on an external face. The uncoupled solver retains
its inlet momentum treatment while preserving the cell densities at the solved pressure, instead
of resetting them from the feed-pressure EOS. This prevents an unchanged, near-zero-time handoff from producing an inventory or holdup jump that scales with pipe
volume.

For dispersed oil-water states, the transient momentum exchange uses the detected dispersed phase
and Hinze droplet size rather than a pipe-scale line interface. The explicit source, its timestep
bound and the conservative friction split use the same area owner. This closes the mechanical
handoff on the synthetic fixed-boundary flowline/riser fixture; it is numerical verification and
does not replace independent experimental qualification of oil-water slip or slugging.

At an exact oil-only or water-only liquid endpoint, the active phase velocity is synchronized with
the final bulk-liquid velocity before the conservative state is built. Inspect the phase-resolved
steady fluxes when qualifying a new transient case:

```java
double[] gasFlow = pipe.getGasMassFlowProfile();
double[] oilFlow = pipe.getOilMassFlowProfile();
double[] waterFlow = pipe.getWaterMassFlowProfile();
int outlet = gasFlow.length - 1;
double steadyOutletFlow = gasFlow[outlet] + oilFlow[outlet] + waterFlow[outlet];
```

For a no-transfer steady case, `steadyOutletFlow` should reproduce the inlet mass flow within the
chosen numerical tolerance. This is a kinematic handoff check only. It does not prove that the
phase-momentum sources and fixed-pressure outlet form a transient fixed point, and it does not
qualify the current liquid-rich or severe-slugging trajectories.

For each phase $k$ and for the total domain, validate the discrete balance

$$
M_k(t + \Delta t) - M_k(t) =
\int_t^{t+\Delta t} \left(\dot m_{k,in} - \dot m_{k,out} + S_k\right)\,dt,
\qquad
M = \sum_i \left(m'_{g,i} + m'_{o,i} + m'_{w,i}\right)\Delta x_i .
$$

Use `getTotalMassInventory()` to read $M$ in kg directly from the conservative gas, oil, and water
masses. After each `runTransient(...)`, `getLastMassBalanceReport()` provides initial and final
inventory, integrated inlet and outlet fluxes, integrated sources, signed residual in kg, and
relative residual for `GAS`, `OIL`, `WATER`, `LIQUID`, and `TOTAL`:

```java
pipe.runTransient(0.1, UUID.randomUUID());
TwoFluidMassBalanceReport balance = pipe.getLastMassBalanceReport();
double totalResidualKg = balance.getResidualKg(TwoFluidMassBalanceReport.Phase.TOTAL);
double totalRelativeResidual = balance.getRelativeResidual(TwoFluidMassBalanceReport.Phase.TOTAL);
boolean closes = balance.isWithinTolerance(TwoFluidMassBalanceReport.Phase.TOTAL, 1.0e-7, 1.0e-10);
```

A `ProcessSystem` can divide its timestep and call the pipe once for each sub-step. `getLastMassBalanceReport()` then
covers only the last sub-step. `getProcessStepMassBalanceReport()` has the same quantities summed over the whole process
step, see [Equipment clocks and balances over a divided step](processmodel/process_system.md#equipment-clocks-and-balances-over-a-divided-step).

After `runTransient(...)`, `getOutletStream()` publishes the accepted
interval-average total outlet mass flux:

```java
double outletMassFlow = balance.getOutletMassKg(TwoFluidMassBalanceReport.Phase.TOTAL)
    / balance.getElapsedTimeSeconds();
```

This preserves finite transport delay and inventory release when the pipe is
coupled directly to downstream process equipment. Steady-state `run()` retains
the inlet-balanced outlet-flow convention. Use the report itself for signed,
phase-resolved flux integrals and conservation evidence.

The boundary and source integrals use the accepted internal substeps and the same Euler,
Runge-Kutta, or IMEX stage weights as the conservative update. For deterministic regression cases,
an absolute tolerance of $10^{-7}$ kg or a relative tolerance of $10^{-10}$ is appropriate; choose a
larger engineering tolerance for long simulations after demonstrating time-step and mesh
sensitivity. Positivity limiting or any future non-conservative correction appears explicitly as a
non-zero residual rather than being hidden.

Flash-driven phase transfer is added to gas, oil, and water with
$\Gamma_G+\Gamma_O+\Gamma_W=0$, so it cancels from the total source without losing liquid identity.
Oil-water segregation is represented by separate phase momentum and face fluxes; it does not use a
local oil-to-water mass relaxation. The IMEX pressure correction likewise changes phase momenta,
not phase masses. Closed boundaries therefore have zero integrated boundary flux, while open
boundaries close against the actual phase-resolved inlet and outlet fluxes.

A steady-state solution remains a useful long-time comparison, but agreement must result from the
transient balances and closure forces rather than overwriting the conserved state.

### Boundary Conditions

For coupled pressure-momentum transients, a closed boundary imposes zero transport at the external
face. The adjacent physical cell retains its momentum and responds to the finite pressure and
friction impulses; applying the boundary must not repeatedly reset that cell's velocity to zero.
`TwoFluidClosedBoundaryMomentumTest` checks this short-time limit with Euler and RK4 while both
integrated boundary mass fluxes remain zero. Legacy uncoupled boundary handling is unchanged.

**Line packing and shut-in pressure need the coupled option.** With the default (uncoupled) pressure split, each
transient step rebuilds the pressure profile from steady friction and gravity anchored at the open boundary. Mass
then accumulates behind a closed outlet while the pressure stays flat. In a 400 m, 12-inch line fed 300 t/h of
wet gas/oil/water, the inventory grew 8 % in 10 s with no pressure rise; with
`setEnableCoupledPressureMomentum(true)` and `setEnableInterfacialPressure(true)` the same case rose by about
20 bar (`TwoFluidPipeLinePackingTest`, measured 2026-11-21). `runTransient` logs a one-time warning when a
boundary is `CLOSED` and the coupled option is off. Use the coupled option for HIPPS, ESD and blocked-outlet
studies.

**A flash without a gas-oil split does not reset the phase properties of a cell.** Every
`setThermodynamicUpdateInterval(...)` steps the transient flashes the feed at each cell's pressure and
temperature and resets the cell's phase densities. The gas and oil mass of a cell are advanced separately, so a
flash that returns one merged hydrocarbon phase fits neither phase of the cell. That happens above the saturation
pressure of the feed. Until 2026-11-21 it also happened at rare isolated conditions inside the two-phase region,
where an oversized Newton step made the flash miss the split (issue 5199, fixed in
`SysNewtonRhapsonTPflash`): 172.13 bara and 339.28 K for a methane/ethane/n-heptane/n-decane/water feed. The reset
used to leave the cell less than half full, and its pressure
collapsed within a few steps. A 15.6 km, 12-inch line packed at 300 t/h against a closed outlet (80 cells) stopped
converging at 1,540 s and 175 bar with one cell at 7 bar. A cell in which gas and oil each fill more than 1 % now
keeps its previous phase properties for that update, and the same case runs to 2,400 s and 255 bar with no rejected
substep (`TwoFluidPipeLinePackingTest`, measured 2026-11-21). Runs with component transport are unchanged.
With the flash corrected, the cell guard did not act below the saturation pressure in that 80-cell case started
from 100 bara (0 activations in 1,725 s, same pressures with and without it). It is still needed above it: without
it the 10-cell test case stops converging 125 s after the outlet closes.

Two limits remain for closed-end pack-up with the coupled option (same case, measured 2026-11-21):

- **Above the saturation pressure of the feed** (about 265 bara here) the phase masses stay frozen while
  equilibrium says the gas dissolves. The 80-cell case shows cell-to-cell pressure differences of tens of bar again
  above that pressure. Use component transport with mass transfer for that range.
- **A steep riser with a closed top.** With the last two cells rising 350 m, neighbouring cells differ by about
  10 m/s in phase velocity within 5 s of closing the outlet, and after about 30 min the top cells show pressures
  far from the rest of the line (77 bar at the top against 211 bar at the inlet in one sample). Do not report
  closed-riser-top pressures from this model.

Use `setInletBoundaryCondition(...)` and `setOutletBoundaryCondition(...)` for explicit boundary
types. Convenience methods such as `closeOutlet()` and `openOutlet(...)` update the type and value
together.

| Boundary condition | Typical side | Required value | How to set it | Use case |
|--------------------|--------------|----------------|---------------|----------|
| `STREAM_CONNECTED` | Inlet | Inlet stream flow, temperature, pressure, and composition | Default inlet; `pipe.openInlet()` | Pipe connected to upstream process equipment |
| `CONSTANT_FLOW` | Inlet | Mass flow | `pipe.setInletBoundaryCondition(BoundaryCondition.CONSTANT_FLOW); pipe.setInletMassFlow(4.0, "kg/sec");` | Production-rate step or controlled inlet flow |
| `CONSTANT_PRESSURE` | Inlet or outlet | Pressure | `pipe.setInletPressure(70.0, "bara")` or `pipe.setOutletPressure(55.0, "bara")` | Known upstream pressure or downstream back-pressure |
| `CLOSED` | Inlet or outlet | None | `pipe.closeInlet()` or `pipe.closeOutlet()` | Shut-in, valve closure, blocked-in pipe |
| `CHARACTERISTIC` | Inlet or outlet | External pressure/flow state | `pipe.setOutletBoundaryCondition(BoundaryCondition.CHARACTERISTIC)` | Reduced wave reflection in fast transients |

Example with explicit boundary settings:

```java
pipe.setInletBoundaryCondition(TwoFluidPipe.BoundaryCondition.CONSTANT_FLOW);
pipe.setInletMassFlow(4.0, "kg/sec");
pipe.setOutletBoundaryCondition(TwoFluidPipe.BoundaryCondition.CONSTANT_PRESSURE);
pipe.setOutletPressure(55.0, "bara");
pipe.run();

pipe.openOutlet(52.0, "bara");
pipe.runTransient(2.0, UUID.randomUUID());
```

Avoid over-specifying the same side. For example, a `STREAM_CONNECTED` inlet already gets flow,
temperature, pressure, and composition from the inlet stream; switch to `CONSTANT_FLOW` only when
the flow should be independent of the stream flow rate.

**Feed split with a prescribed outlet pressure.** When the outlet pressure is prescribed, the inlet
pressure is a result of the steady solve and the pressure of the inlet stream is only a starting
value. Without phase-transfer sources (`setIncludeMassTransfer(false)`, the default) the gas, oil and
aqueous mass rates of the feed are carried unchanged down the line. They are flashed at the inlet
temperature and the *solved* inlet pressure, and re-evaluated as the solve moves that pressure, so
the result does not depend on the pressure the inlet stream happens to carry. Before 2026-11-25 the
split was flashed once at the stream pressure: on a 30 km, 355 mm lean gas-condensate line with
80 bara at the outlet the mean holdup was 0.021, 0.020, 0.017 and 0.009 for stream pressures of 90,
100, 114 and 140 bara, and on a rich low-pressure line the solved inlet pressure moved by 1.6 bar
between stream pressures of 30 and 90 bara. Both are now the same to four digits. A transient
continued from that steady solution flashes the connected feed at its temperature and current inlet-cell
pressure. A rate change scales the admitted phase rates immediately. The split is cached until the cell
pressure changes by more than one part per million or the feed temperature or composition changes beyond
round-off tolerance. Replacing the feed object also refreshes the split.

For separately metered gas and liquid, select `setUseStreamPhaseSplit(true)` before the steady
run. The source-free pipe then takes the gas, oil and aqueous mass fractions from the connected
stream in both steady and transient operation. Changes to the stream split or prescribed total
mass rate change the admitted phase rates. The caller must supply a stream with the intended
phase proportions at its own conditions.

### Compressible upstream-volume boundary

A real well, flowline, or laboratory loop normally has compressible inventory upstream of the
modeled pipe. A fixed stream rate removes that storage and can shorten a severe-slug cycle.
`UpstreamCompressibleVolume` supplies a phase-resolved dynamic inlet pressure without adding
pipeline closures to the boundary model.

Initialize the pipe to steady state, create the volume from its inlet section, and specify the
external phase source rates:

```java
pipe.run();
UpstreamCompressibleVolume sourceVolume =
    pipe.initializeUpstreamCompressibleVolume(25.0);
sourceVolume.setSourceMassFlowRates(gasSourceKgS, oilSourceKgS, waterSourceKgS);

pipe.runTransient(0.1, UUID.randomUUID());
double sourcePressurePa = sourceVolume.getPressurePa();
double volumeClosure = sourceVolume.getMaximumRelativeVolumeResidual();
```

After every accepted internal substep, the pipe passes its integration-weighted gas, oil, and water
inlet masses to the volume. The volume applies

```text
M_k(new) = M_k(old) + source_k dt - pipe_inlet_k
sum_k M_k / rho_k(p) = fixed volume,  with d rho_k / d p = 1 / c_k^2.
```

Signed pipe transfer is supported, so a phase returning from the pipe adds upstream inventory.
Phase depletion and non-converged pressure closure throw rather than clamping mass. Connecting the
volume selects a constant-pressure inlet whose value is updated from the volume. When a volume is
attached, `pipe.getInletPressure()` reports that current boundary pressure after the accepted
inventory transfer; the axial pressure profile remains the accepted internal pipe state. The ordinary
stream remains the source of thermodynamic composition for the pipe boundary. Component mixing,
heat transfer, and a momentum-resolved vessel/nozzle model are outside this lumped boundary's
current scope.

### Multi-branch pressure-node network

`TwoFluidPipeNetwork` connects named `TwoFluidPipe` branches through fixed-pressure reservoirs
and phase-resolved compressible storage nodes. It supports directed splits, merges, manifolds, and
injection branches:

```java
TwoFluidPipeNetwork network = new TwoFluidPipeNetwork("subsea network");
network.addFixedPressureNode("well", 120.0e5);
network.addCompressibleNode("manifold", manifoldVolume);
network.addFixedPressureNode("separator", 55.0e5);
network.addPipe("flowline A", "well", "manifold", flowlineA);
network.addPipe("riser", "manifold", "separator", riser);
network.setBranchSubcycles("flowline A", 4);
network.setBranchSubcycles("riser", 2);

network.runTransient(0.1, UUID.randomUUID());
double nodePressure = network.getNodePressurePa("manifold");
double closure = network.getLastBalanceReport()
    .getRelativeResidual(TwoFluidMassBalanceReport.Phase.TOTAL);
```

Every branch sees the node pressures at the beginning of the network step. All branches first
advance on detached candidates; their gas, oil, and water boundary transfers then advance private
hydraulic and thermodynamic node candidates. Phase, named-component and first-law closure plus every
candidate configuration are validated before publication. Only then are all pipes and storage nodes
accepted. A later pipe-publication failure compensates earlier pipe commits in reverse order, while
node state, network reports and clocks remain unchanged. Branch iteration order therefore does not
become an implicit pressure solve or partial-commit order.

`setBranchSubcycles(branchName, count)` refines selected branches through equal detached intervals
without changing the graph or outer reporting step. Each subcycle uses the node pressure and
thermodynamic donor frozen for the current outer trial. The pipe aggregates phase mass, named
components, thermal energy and conservative energy across the subcycles; the network then consumes
one outer-interval ledger and publishes all branches and nodes once. Different branches may use
different positive integer counts, and a count of one follows the original candidate path exactly.
This is synchronous branch-local numerical refinement. It is not asynchronous multirate boundary
coupling, and it does not qualify the selected time step or hydraulic closures.

`TwoFluidPipeNetworkRefinementStudy` provides a reproducible common-start/common-time harness for
this numerical work. Construct it from an unadvanced network, register named outer-step and
branch-subcycle configurations, and call `run(durationSeconds)`. Every configuration is restored
from the same serialized canonical network and may change only those numerical controls. The result
retains measured runtime, worst accepted mass/component/energy/junction diagnostics, final node
pressures, and final pressure, temperature, holdup and gas/liquid velocity profiles for every
branch. `getRelativeNodePressureDifference` and
`getRelativeBranchOutletPressureDifference` compare two named cases without rebuilding topology.
The duration must be an integer multiple of every outer step. Mesh refinement still requires an
independently constructed network with the same physical definition because the harness deliberately
does not mutate branch meshes, boundaries, physics or tolerances.

The slow regression replays a direct tieback, a two-algebraic-junction daisy chain, and two finite
conservative template inventories feeding a conservative-storage PLEM/export riser. It checks
unchanged source definitions, conservative acceptance, finite complete profiles and nearby final
pressures for 1 ms/factor-1, 1 ms/factor-2 and 0.5 ms/factor-2 cases at a common 1 ms endpoint.
These short four-cell fixtures validate the harness and expose runtime; their 25% nearby-pressure
screen is not a convergence rate, error band, field validation or time-step recommendation. A
three-incident algebraic PLEM trial did not converge its donor state during development and was not
made to pass by relaxing conservation tolerances; representative branched algebraic qualification
therefore remains open.

The whole-network report includes pipe and node inventories, fixed-boundary transfers, phase
sources, and gas/oil/water/liquid/total residuals. Conservative storage nodes additionally retain
named-component and internal-energy inventories. When an `UpstreamCompressibleVolume` has positive
phase source rates, call `setConservativeNodeSourceThermodynamics` with the source composition and
specific enthalpy in J/kg. The network then applies the same accepted source mass to the hydraulic,
component and open-system energy ledgers. Missing source thermodynamics, a mismatched component
slate or non-finite enthalpy fails before the interval advances.

The network accepts energy closure with the existing absolute-or-relative limits of 1e-4 J or
1e-7. Inspect the signed joule residual alongside the relative residual: in a closed, adiabatic
network, both net boundary transfer and physical storage change are zero, so storage-summation
roundoff alone can produce a relative residual of one. The two-storage reverse-flow regression
checks every interval against four floating-point ulps of the stored-energy sum, as well as
component and total-mass closure; it does not rescale the residual by the caloric reference or
relax the solver's acceptance limits.

Signed fallback from a branch outlet keeps the same directed topology and signed conservation
ledger. Create a fixed-pressure downstream node with the overload accepting a `SystemInterface`,
or use a conservative storage node whose frozen inventory owns the downstream thermodynamic state.
Then call `setBranchOutletPhaseBackflowAllowed(branchName, true)`. The network flashes and publishes
that donor before enabling the pipe-level signed-outlet contract and refreshes conservative-node
donors at each reporting interval. A pressure-only fixed node fails before the option is enabled.
Negative outlet component and enthalpy transfers enter the branch from the downstream node and are
applied with the existing simultaneous node update; the last interior pipe cell is never inferred to
be an external reservoir.

For zero-volume merges, add algebraic junctions in place of storage volumes:

```java
TwoFluidPipeNetwork network = new TwoFluidPipeNetwork("algebraic merge");
network.addFixedPressureNode("well A", 120.0e5, wellAFluid);
network.addFixedPressureNode("well B", 110.0e5, wellBFluid);
network.addAlgebraicJunction("manifold", 90.0e5, initialManifoldFluid);
network.addFixedPressureNode("host", 55.0e5, hostFluid);
network.addPipe("branch A", "well A", "manifold", branchA);
network.addPipe("branch B", "well B", "manifold", branchB);
network.addPipe("riser", "manifold", "host", riser);
network.runTransient(0.005, UUID.randomUUID());

TwoFluidPipeNetwork.AlgebraicJunctionReport junction =
    network.getLastAlgebraicJunctionReport();
double commonPressurePa = junction.getPressurePa();
double phaseConversionKg = junction.getInterphaseTransferKg(
    TwoFluidMassBalanceReport.Phase.GAS);
```

The coordinator evaluates every incident pipe through detached pressure/donor candidates, solves
one common pressure, and iterates the equilibrium donor composition and enthalpy. It requires total
mass, every named component and advected energy to close before publishing any branch. Equilibrium
phase conversion is reported explicitly by gas/oil/water and as an internal `BalanceReport` term;
its total is zero. `TwoFluidPipeNetworkTest` exercises the same three-branch shape, different inlet
compositions, branch-order independence, serialization and a second interval. Multiple algebraic
junctions may be linked by ordinary `TwoFluidPipe` branches. Their common pressures are solved as
one finite-difference Newton residual vector with a safeguarded line search, while each junction's
equilibrium composition and enthalpy donor is iterated from the exact incoming ledger. Use
`getLastAlgebraicJunctionNames()` and `getLastAlgebraicJunctionReport(nodeName)` to inspect every
accepted junction in deterministic registration order. Every inter-junction pipe candidate is
prepared exactly once for each global trial and no branch or junction state is published before all
junction and whole-network closure checks pass.

The multi-junction contract supports the same frozen-boundary branch subcycling, but it does not yet
provide asynchronous multirate coupling or an independently qualified predictive restart/refill
model. Conservative storage and algebraic fixtures provide synthetic closure, reversal-order,
subcycle-aggregation and serialization evidence only. Use the refinement-study harness for common-
time outer-step/subcycle replay, independently rebuild every branch mesh for spatial refinement, and
retain external
physical/commercial comparison evidence before design use.

### Choosing Time Step, Sections, and Pipeline Length

`runTransient(dt, id)` takes a macro time step in seconds. Internally, the solver sub-steps to
satisfy the CFL condition, so `dt` is the requested reporting/control interval, not necessarily the
single numerical step.

Guidelines:

| Choice | Practical guidance |
|--------|--------------------|
| Number of sections | Start with 10-20 sections for simple horizontal pipes, 30-100 for long pipelines, and refine around risers, low points, or sharp elevation changes. |
| Section length | Keep `dx = length / sections` small enough to resolve terrain and holdup changes. A low point or riser should span several sections, not one cell. |
| Time step | Start with 0.5-2 s for compact regression models and 5-60 s for long slow-flow pipelines when adaptive time stepping is enabled. Reduce it for valve closures, slug fronts, or fast pressure waves. |
| Adaptive stepping | `setEnableAdaptiveTimestepping(true)` is recommended for difficult multiphase transients. It recomputes the stable internal step as velocities and holdups change. |
| CFL number | `setCflNumber(0.3-0.8)` is typical for stability. In the conservative-energy transient the results no longer depend on it beyond the first-order time error measured below; in the other transient routes a step check at half the CFL number is still needed. |
| Settling time | Run until pressure and holdup profiles stop changing or match a new stationary reference. The required physical time scales with pipeline length, flow velocity, compressibility, and liquid inventory. |

**Internal step of the conservative-energy transient (cause found and corrected 2026-11-30).** Until
2026-11-29 the flows and liquid amounts of a long line-pack transient changed by 5 to 12 % each time the CFL
number was halved and did not converge. Two parts of the step were proportional to the step itself:

1. **Friction taken at the frictionless predictor (the larger part on long cells).** The friction source
   step solved `m_new = m* / (1 + dt K / M)` with the resistance `K` evaluated at the predictor momentum `m*`,
   which holds a full step of pressure-gradient acceleration and no friction. In turbulent flow `K` grows with
   speed, so the resistance was too large by about the factor `1 + dt K / M` and a flow in balance between
   pressure gradient and friction moved too slowly by half of that. With `K / M = f |u| / (2 D)` about 0.03 1/s
   at 8 m/s in a 1 m line and a step of 12 s, that is up to 18 %. The step now solves the backward-Euler equation
   with the resistance of the velocity it ends with (`TwoFluidConservationEquations.applyConservativeFriction`),
   so the balance is the same for every step. One gas cell of 120 kg/m under a constant 30 N/m settled at 6.955,
   6.894, 6.360 and 3.108 m/s for steps of 0.01, 0.5, 5 and 50 s before, and at 6.956 m/s for all four after
   (`ConservativeFrictionStepIndependenceTest`).

   The iteration for that velocity assumes a resistance that grows at most in proportion to the speed. Counted on
   2026-11-30, it had not converged after 50 resistance evaluations in 10 of 10,800 solves in the two runs of
   `TwoFluidPipeInternalStepConvergenceTest` and in 17 of 4,142 solves in 30 s of the 16-cell, 0.1 s
   tracked-force Tengesdal case, and the step then used the last iterate:

   - *Steep resistance.* The wall resistance of a thin oil film is constant while the film is laminar and then
     rises about as the fourth power of its speed. In the worst blowdown solve it was evaluated at 1.83 m/s and
     produced 1.29 m/s.
   - *Jump.* The smooth-stratified interfacial friction factor steps from `16 / Re` to the Blasius value at a gas
     Reynolds number of 2300 on the slip, a factor of 1.64. No gas velocity then reproduces itself: the laminar
     resistance produces a velocity above the jump and the turbulent one a velocity below it. The Tengesdal solves
     evaluated the resistance 1.6 to 2.0 m/s above the 7.1 to 8.6 m/s it produced.

   Such a solve is now closed by bisection of the phase with the larger difference
   (`TwoFluidConservationEquations.bisectImplicitBulkFriction`). A continuous resistance ends at the velocity
   that reproduces itself. A jump ends at the jump, with the momenta the two resistances produce weighted so that
   the phase has that velocity; for one phase this is the backward-Euler step with a resistance between the two
   values. The other phase is re-evaluated at the velocity this gives it and the bisection repeated until that
   velocity reproduces itself. All 27 solves above close: the 17 at the jump, with a weight of 0.02 to 0.35 on the
   laminar resistance, and the 10 on a continuous resistance. They take 4 to 448 further linear solves each, 120
   on average in the Tengesdal case and 82 in the blowdown. A solve that converged before is unchanged bit
   for bit, because the bisection runs only after the 50 evaluations. A solve that the last iterate does not
   bracket, or whose other phase does not settle, keeps its latest state and is logged at debug level; none
   occurred in the two cases. `ConservativeFrictionStepIndependenceTest` holds one state of each kind; both fail
   without the bisection.

   Effect on the measurements below (same runs repeated with and without the bisection, 2026-11-30): on the
   500 km line the largest change is 5e-7 of the total mass out, and the accepted steps at CFL 0.15 and 0.075
   become 8,490 and 16,560 (8,468 and 16,558 before); on the 50 km line the largest change is 4e-5 of the liquid
   through the outlet at CFL 0.3. No other printed digit of the two tables changes. In
   `TwoFluidPipeInternalStepConvergenceTest` the liquid in the line changes by 3e-6 and the 30 s Tengesdal
   endpoint (2.176492 g of gas, 134.081201 kg of liquid) by less than its printed digits.
2. **Momentum interpolation proportional to the step (the part that did not converge).** Pressure and momentum
   are stored in the same cells, so the mean of two cell momenta does not feel the pressure difference across
   their common face. The coupled pressure correction therefore adds the face mass flow
   `-dt * alpha * A * (face pressure gradient - mean of the two cell gradients)`. Added afresh in every step, it
   vanishes with the step: the coupling between neighbouring cells weakened as the CFL number was reduced, and
   the cell next to a closed end lost its velocity altogether (0.25 m/s at CFL 0.3 and -0.04 m/s at CFL 0.0375,
   600 s into the 50 km blowdown below with methane alone). The conservative-energy route now carries this face flow from step to step,
   `D_new = R * (D_old - dt * alpha * A * defect)`, with `R` the linear friction step of the cell the flow
   leaves. It approaches `-(M / K) * alpha * A * defect` whatever the step, which makes the face flow follow the
   compact face pressure gradient (`CoupledPressureMomentumSolver`, `TimeIntegrator.setCoupledRetainedMomentumInterpolation`).

Measured on a 500 km, 1.01 m line of the six-component rich gas of `TwoFluidPipeInternalStepConvergenceTest`
(10 cells of 50 km, closed inlet, outlet pressure lowered from 130 to 80 bara in 16 h, 30 s equilibrium
relaxation, 60 s reporting interval):

| Quantity | CFL 0.3 | CFL 0.15 | CFL 0.075 | CFL 0.0375 |
|----------|---------|----------|-----------|------------|
| Before: accepted internal steps | 4,474 | 8,614 | 17,057 | 33,185 |
| Before: liquid in the line at the end (t) | 694.1 | 741.1 | 763.6 | 774.1 |
| Before: liquid through the outlet (t) | 65.44 | 68.53 | 68.71 | 68.01 |
| Before: total mass through the outlet (t) | 15,465 | 15,986 | 16,238 | 16,356 |
| After: accepted internal steps | 4,423 | 8,490 | 16,560 | 32,162 |
| After: liquid in the line at the end (t) | 789.57 | 789.51 | 789.49 | 789.47 |
| After: liquid through the outlet (t) | 71.504 | 71.512 | 71.515 | 71.516 |
| After: total mass through the outlet (t) | 16,551.5 | 16,549.8 | 16,549.1 | 16,548.8 |

and on a 50 km line of the same gas (10 cells of 5 km, 130 to 80 bara in 30 min, 10 s reporting interval),
where the step is short against the friction time and the first cause is small:

| Quantity | CFL 0.3 | CFL 0.15 | CFL 0.075 | CFL 0.0375 |
|----------|---------|----------|-----------|------------|
| Before: liquid in the line at the end (t) | 120.63 | 121.02 | 120.16 | 120.67 |
| Before: liquid through the outlet (t) | 3.296 | 3.179 | 3.032 | 2.936 |
| Before: total mass through the outlet (t) | 1,612.3 | 1,616.7 | 1,609.3 | 1,574.9 |
| After: liquid in the line at the end (t) | 121.57 | 121.58 | 121.57 | 121.57 |
| After: liquid through the outlet (t) | 3.183 | 3.180 | 3.178 | 3.174 |
| After: total mass through the outlet (t) | 1,627.9 | 1,627.8 | 1,627.6 | 1,627.6 |

- After the correction each halving of the step changes the three quantities by 0.01 % or less on the long
  line and the changes halve with the step, as a first-order time integration should. On the short line the
  liquid through the outlet still changes by about 0.1 % per halving (before: 3.5, 4.6 and 3.2 %).
- The short line was also held shut for 10 min and refilled from the inlet to 200 bara in 1 h at CFL 0.3, 0.15
  and 0.075. Before: 3,300.0, 3,295.2 and 3,291.7 t of gas supplied and a liquid-free line after 1,320, 1,320
  and 1,300 s. After: 3,330.5, 3,329.7 and 3,329.3 t and 1,390 s at all three.
- With only the friction step corrected, the long line was within 0.1 % per halving in mass out and liquid in
  the line (before: 3.4 and 6.8 % at the first halving), but the liquid through the outlet still drifted 1.0, 1.4
  and 1.6 % per halving: the second cause.
- `TwoFluidPipeInternalStepConvergenceTest` runs a 300 km, 6-cell blowdown at CFL 0.3 and 0.15 and requires
  less than 1 % change in the liquid amounts and 0.1 % in the mass out (before: 63 %, 67 % and 6.8 %; after:
  0.13 %, 0.55 % and 0.007 %).
- The 707 km, 25-cell case that showed the defect (liquid at the end of blowdown 1,660, 1,855 and 1,994 t and
  gas out 37,460, 39,011 and 39,590 t at CFL 0.3, 0.15 and 0.075; line-pack model 2,152 t and 39,466 t) has
  not been repeated with the corrected step. Its numbers quoted elsewhere in this page are from before.
- The corrected results are not the old ones at a small step: with the face flow carried in time the cells are
  coupled as on a staggered mesh. On the 50 km line with methane alone at CFL 0.15 the mass out is 1,307.1,
  1,307.4 and 1,305.3 t for 10, 20 and 40 cells, where the old step gave 1,290.9, 1,299.7 and 1,301.6 t.
- Only the conservative-energy route carries the face flow in time. The other coupled routes keep friction in
  the explicit right-hand side and the interpolation proportional to the step; their step dependence has not
  been measured.
- The internal step itself is `CFL * dx / (fastest wave)`. The liquid wave speed of a cell is a 1,200 m/s
  placeholder until the cell has held liquid and keeps the last liquid value (about 750 m/s here) after the
  liquid is gone: the 50 km line took 8 steps per 10 s while dry, 6 once wet and still 6 after it was liquid-free
  again. The adaptive factor stayed at 1 in every run. Two runs can therefore use different steps; with the
  corrected step that changes the cost, not the result beyond the first-order error above.
- With the film closure in non-equilibrium mode (`FilmInterphaseTransfer`, update interval 60 s) the 50 km line
  gave 121.3, 121.5 and 121.5 t of liquid in the line and 3.187, 3.184 and 3.221 t through the outlet at CFL 0.3,
  0.15 and 0.075 (before: 120.3, 120.8, 120.0 t and 3.299, 3.169, 3.061 t). The 1 % step in the outlet liquid
  comes with the closure and has not been traced. In equilibrium mode the closure gave 3.176, 3.177 and 3.176 t.
- The oil-water slip of a three-phase cell is still relaxed with the resistance of the slip before the step.

For a pressure-boundary step, a compact 300 m regression pipe may settle in a few seconds. A real
long subsea line can require minutes to hours of simulated time, especially when liquid inventory,
terrain accumulation, or thermal transients dominate. Always distinguish wall-clock runtime from
physical simulated time.

## Spatial Discretization

### Uniform Mesh (default)

`setNumberOfSections(N)` creates N equal-length cells: $dx = L / N$.

### Non-Uniform Mesh

Two approaches for variable cell sizes along the pipe:

**Automatic refinement** — `generateRefinedMesh(baseSections, refinementFactor)` analyses
the elevation profile and creates shorter cells where the elevation gradient is steepest
(risers, S-bends) and longer cells where the pipe is flat (flowlines):

$$
\text{density}_i = 1 + (\text{factor} - 1) \cdot \frac{|\nabla z|_i}{\max |\nabla z|}
$$

Section lengths are inversely proportional to density, then normalized to sum to $L$.
The `refinementFactor` (clamped to 1.5–10) controls the coarsest/finest cell ratio.

**Manual** — `setSectionLengths(double[])` sets explicit per-section lengths (must sum to
total pipe length, minimum 2 sections).

All finite-volume calculations use per-section lengths:

| Component | Non-uniform treatment |
|-----------|-----------------------|
| AUSM+ flux assembly | $-\frac{1}{dx_i}(F_{i+1/2} - F_{i-1/2})$ |
| Pressure gradient | Non-uniform central difference: $dx_c = \frac{1}{2} dx_{i-1} + dx_i + \frac{1}{2} dx_{i+1}$ |
| CFL timestep | $\Delta t = \min_i \left( \text{CFL} \cdot dx_i / c_i \right)$ |
| Temperature updates | Per-section exponential decay and advection |
| Pressure reconstruction | Forward/backward march with per-section $dx$ |

## Time Integration

### Methods

Select the time integration method via `setTimeIntegrationMethod(TimeIntegrator.Method)`:

| Method | CFL constraint | Description |
|--------|---------------|-------------|
| `RK4` (default) | Acoustic/void-wave | Classical 4th-order Runge-Kutta; explicit drag stiffness is not bounded by wave propagation. |
| `SSP_RK3` | Acoustic/void-wave | Strong Stability Preserving RK3 |
| `RK2` | Acoustic/void-wave | Heun's method (2nd order) |
| `EULER` | Acoustic/void-wave | Forward Euler (1st order) |
| `IMEX_PRESSURE_CORRECTION` | Convective and explicit drag relaxation | Semi-implicit momentum pressure correction with conservative explicit phase-mass transport. The usable timestep depends on the remaining explicit sources. Not recommended for vertical risers. |

```java
pipe.setTimeIntegrationMethod(TimeIntegrator.Method.RK4);       // default
pipe.setTimeIntegrationMethod(TimeIntegrator.Method.IMEX_PRESSURE_CORRECTION); // semi-implicit
TimeIntegrator.Method current = pipe.getTimeIntegrationMethod(); // query
```

### Checking transient cell volumes after a rate change

A small mass-balance residual verifies the accounting of boundary flows. It cannot show whether
the phase inventories at the published densities still fill each cell. Primitive recovery normalizes
the holdups, which can hide both underfilling and overfilling. For gas, oil and water, compute
the occupied area from each phase mass per unit length divided by its density. The diagnostic
`getMaximumRelativeCellVolumeResidual()` returns the largest absolute difference between
the occupied fraction and one. It examines the current cells on demand, without advancing the
solution. Check it after each output interval to catch errors that later subside.

After a transient interval, `isSimulationValid()` flags a mismatch above 10% in any cell
and `getSimulationValidationErrors()` reports the maximum error. This is a coarse warning
threshold. Smaller errors can still matter. The check leaves the solver, its convergence
tolerances and the boundary fluxes unchanged. A fresh steady run clears the transient screen.

If a transient interval stops with an exception, `isSimulationValid()` is false and the errors give
the time of the last accepted substep. The profiles are then for that time, and not for the end of
the interval. The next complete interval or a new steady run clears this. With
`setTransactionalTransientEnabled(true)`, a failed interval leaves the pipe at the last complete one,
so its validity does not change.

A small volume error can still accompany clipped phase velocities. For legacy primitive
recovery the same validity check also flags a phase at its velocity bound when it carries at
least 5% of the cell mass. The bounds are 100 m/s for gas and 50 m/s for oil and water in
either direction. The message identifies the position, phase and speed before clipping, so
it can differ from the bounded profile. Conservative energy recovery uses a different
velocity reconstruction and is exempt from this limiter check.

Inspect each output interval. These checks describe the current endpoint only. A rejected
adaptive trial that recovered on retry does not invalidate a later clean endpoint. If the
check fails, review the time step, pressure profile and inventories before interpreting a
shutdown time or a peak rate.

In [Colab issue 426, case 1](https://github.com/EvenSol/NeqSim-Colab/issues/426), the default
pressure march on a 600 m horizontal line gave a maximum mismatch of 10.75% at 70 s, before the
rate returned from 2.5 to 1.5 kg/s. By 100 s the mismatch was 39.46%. For this one-way outlet,
`TwoFluidPipeCellVolumeTest` checks an alternative with the same boundary conditions.
Set these options before the initial steady run.

```java
pipe.setEnableInterfacialPressure(true);
pipe.setImplicitInterfacialPressureCoupling(true);
pipe.setEnableCoupledPressureMomentum(true);
```

On this 24-cell case the outlet returned to 1.51 kg/s at 150 s. This numerical replay does
not qualify the peak flow, other meshes, risers or terrain-driven transients against measurements.

### Coupled pressure-momentum transient correction

The historical transient path advances conservative phase mass and momentum and then reconstructs
pressure from the steady friction-and-gravity gradient. That sequential reconstruction cannot
provide compressibility feedback to a momentum instability. It is retained as the default for
compatibility.

The opt-in coupled correction solves a finite-volume pressure equation from the cell-volume
constraint and phase compressibilities. The pressure correction changes phase mass fluxes
conservatively and corrects gas, oil, and water momenta with the same face pressure gradients.
It therefore advances pressure and momentum in one accepted substep and does not call the
steady pressure reconstruction afterward.

```java
pipe.setEnableInterfacialPressure(true);
pipe.setImplicitInterfacialPressureCoupling(true);
pipe.setEnableCoupledPressureMomentum(true);
pipe.setAllowOutletPhaseBackflow(true);
pipe.setCoupledPressureMomentumMaximumIterations(24); // default
pipe.setCoupledPressureMomentumRelativeVolumeTolerance(1.0e-7); // default
```

Use the four settings together for liquid-rich transients whose pressure outlet permits phase
fallback. The interfacial-pressure term makes the phase-momentum system hyperbolic, its implicit
treatment removes the small void-wave CFL limit, the coupled correction supplies compressibility
feedback, and the signed outlet prevents a reversed liquid phase from being silently pinned at
zero. Signed fallback extrapolates the interior phase state and remains opt-in because a one-way
export boundary may instead require a check valve or a supplied external inflow composition. The mode reports
`isCoupledPressureMomentumConverged()`,
`getCoupledPressureMomentumVolumeResidual()`, and
`getCoupledPressureMomentumIterations()`. The nonlinear gate is available through
`get/setCoupledPressureMomentumMaximumIterations()` and
`get/setCoupledPressureMomentumRelativeVolumeTolerance()`. The default iteration budget is 24;
the former budget of 12 stopped the Tengesdal progress case at about $6\times10^{-7}$ relative
cell-volume residual, above the $10^{-7}$ default gate.

For isothermal coupled transport without phase or component transfer, a cell carrying a single
liquid keeps its acoustic properties if the property flash would introduce a second phase. The
pressure correction still updates the transported liquid density with its acoustic compressibility.
Equilibrium properties for a different phase composition would otherwise change the calculated cell
volume at every refresh even though the transported phase inventory has no transfer source.

#### Property updates at frozen composition

The same applies to a cell that holds gas and oil. Every `thermodynamicUpdateInterval` substeps the
transient flashes the feed at each cell's pressure and temperature. With no mass transfer, component
transport or non-equilibrium film transfer, the gas and oil masses in the cell are fixed, but the
flash returns the equilibrium phases of the feed at the new pressure. Their densities are not the
densities of the fluid in the cell:

- The equilibrium oil holds more dissolved gas at higher pressure and is lighter. Resetting the cell
  to that density swells the oil without the gas that would swell it.
- The equilibrium gas takes up heavier components at higher pressure, so its density rises faster
  than that of a gas of fixed composition.

The coupled pressure solve advances each phase density with its sound speed,
$\Delta\rho = \Delta P / c^2$. A property update that then moves a density by $\Delta\rho$ moves the
cell pressure by about $-c^2\Delta\rho$ in the next solve. Setting the density to a target
$\rho_t(P)$ therefore multiplies a pressure offset from the consistent state by $1-r$, with
$r = c^2\,\mathrm{d}\rho_t/\mathrm{d}P$. The update is stable for $0 < r < 2$. Values for a
gas–volatile-oil–water feed at 80 °C (SRK):

| Pressure (bara) | Gas, equilibrium flash | Gas, frozen composition | Oil, equilibrium flash | Oil, frozen composition |
|---|---|---|---|---|
| 100 | 1.52 | 1.51 | -4.47 | 1.24 |
| 140 | 1.74 | 1.61 | -3.79 | 1.25 |
| 180 | 2.00 | 1.67 | -3.41 | 1.27 |
| 220 | 2.29 | 1.68 | -3.23 | 1.28 |
| 260 | 2.62 | 1.66 | -3.24 | 1.29 |

With equilibrium densities a liquid-rich cell diverges at any pressure, and above about 180 bara
the pressure of a gas-bearing cell alternates between updates with growing amplitude. On a 15.6 km,
12-inch tie-back packing against a closed riser top (80 cells, 300 t/h falling with back-pressure,
3000 s), this and the riser-top regime switching described under Flow Regime Detection gave
90–130 bar steps in riser-top pressure from about 1500 s and a reported maximum of 288 barg. With
both changes the riser-top pressure still steps, 23 times by more than 1 bar after the first 300 s
and by 13 bar at most, and the maximum is the inlet pressure, 232 barg at 3000 s.

By default the update now advances gas and oil density at frozen composition from the state stored
at the cell's previous update,

$$
\rho_t = \rho_{ref}\,\exp\left(\bar\kappa_T\,(P - P_{ref}) - \bar\beta\,(T - T_{ref})\right)
$$

where $\bar\kappa_T$ [1/Pa] and $\bar\beta$ [1/K] are the phase's isothermal compressibility and
thermal expansivity averaged over the interval. The step applied to the cell is
$(\rho_t - \rho)/r$ when $r = \rho c^2 \kappa_T$ exceeds one, which lands the next solve on the
pressure that the frozen composition gives for the cell's mass and volume. A cell without a stored
state, or one that held none of the phase, starts from the equilibrium density. Water density is
unchanged: its equilibrium density is already that of the water in the cell.

```java
pipe.setFrozenCompositionDensityUpdate(true);  // default
pipe.setFrozenCompositionDensityUpdate(false); // previous equilibrium reset
```

The option acts only with `setEnableCoupledPressureMomentum(true)` and when
`setIncludeMassTransfer`, component transport and non-equilibrium film transfer are all off; those
routes keep the equilibrium densities because they move the mass that goes with them.

Check, measured 2026-11-22 (`TwoFluidPipeFrozenCompositionDensityTest`): a 400 m, 0.3 m line of gas
and volatile oil at 170 bara and 80 °C, outlet closed, fed 50 kg/s for 20 s. The pressure at which
the final gas and oil masses, each kept at its initial composition, fill the pipe volume is
229.1 bara. The frozen-composition update ends at 233.6 bara; the equilibrium reset ends at
334.0 bara, a pressure rise 2.8 times too large.

Limits: the update describes phases that exchange no mass. Gas that dissolves into oil during a slow
pack-up lowers the pressure rise further, and that needs `setIncludeMassTransfer(true)` or
component transport. Between updates the pressure solve responds isentropically and the update
returns the cell to the isothermal state, so a packing line shows a sawtooth of about 0.1 bar on a
1.3 bar rise per update interval; it does not grow.

After a transient window, also read the sticky diagnostics
`isTransientCoupledPressureMomentumFailureDetected()`,
`isTransientCoupledPressureMomentumCorrectionLimited()`, and
`getTransientCoupledPressureMomentumRejectedSubsteps()`. They are cleared by the next steady
`run()`. `isCoupledPressureMomentumPressureCorrectionLimited()` reports only the latest correction.
Adaptive execution retries a non-converged correction at a smaller internal step. If the requested
interval is still incomplete at the minimum factor, `runTransient` throws with accepted and
requested elapsed time, residual, tolerance, iteration count/cap, and limiter state. It never
returns a zero- or partial-progress coupled interval silently. A limiter event is diagnostic rather
than an automatic rejection because the nonlinear residual can converge while a bounded correction
is active; it must still be reported in qualification evidence.

The option remains off by default while long-horizon severe-slugging, mesh, timestep, and
independent OLGA/public benchmark qualification is completed. Do not use short startup peaks as
limit-cycle evidence; report period, the P10-P90 band, and completed cycle count over a settled
window.

### Experimental common-time-level kernel

`UnsplitTransientSolver` is the first numerical foundation for replacing the sequential
predictor/pressure-projection path. It solves gas, oil and water mass; the three phase momenta; and
cell pressure in one isothermal common-time-level system. Implicit midpoint remains the default;
`setTimeIntegrationMethod(TimeIntegrationMethod.BACKWARD_EULER)` selects first-order endpoint
evaluation with damping of stiff decaying modes. Pressure-dependent volume closure remains
an equation in every cell, including the final cell. A prescribed outlet pressure is passed to the
model callback as a boundary-face condition and must enter the boundary phase fluxes; it is not a
replacement for the final cell's volume equation.

The kernel uses scaled residuals and unknowns, a colored finite-difference Jacobian for a declared
cell stencil, partial-pivoting linear solves, an Armijo line search, and fraction-to-boundary limits
for phase mass and pressure. A model can freeze donor, flow-regime, and complementarity choices for
one Jacobian and refresh them between Newton iterations. Every reported active-set change triggers
a fresh residual before another refresh, even above the convergence tolerance. Refreshes are bounded
per iterate by `setMaximumActiveSetUpdates` (default 20); a final unchanged refresh is required.
Both the solve and diagnostic Jacobian evaluate their base and perturbed columns with the same
frozen choices. Cleanup runs even after partially failed freeze initialization, preserving an original
exception if cleanup also fails. Every model evaluation must be
transactional: trial calls must start from the same accepted state and must not accumulate accepted
mass, component, thermal, limiter, or rejection ledgers.

`TwoFluidUnsplitModelAdapter` now supplies the transactional finite-volume bridge. It clones
accepted section templates for every residual probe, evaluates pressure-dependent phase densities
at the selected time level and closure pressures, restores evaluator-owned diagnostics after every trial, and
applies a prescribed pressure only to the external outlet momentum traction. Advective phase mass
and energy fluxes keep the existing signed or one-way outlet policy, and the final cell retains its
own volume-closure equation. An explicit `ActiveSetController` now delegates the freeze, release,
and refresh lifecycle using defensive state and pressure copies, so an attempt-local finite-volume
active-set implementation cannot mutate the accepted pipe state.

`Result` retains the temporal weight used by its solve, independently of subsequent solver settings.
Preparation uses that captured weight for the operator, density coefficient time and exact flux
ledger. `PreparedStep.getEvaluation()` is the method-neutral accessor; the compatibility accessor
`getMidpointEvaluation()` returns the same evaluation, which is at the endpoint for backward Euler.
Old serialized solvers, results and prepared steps retain midpoint behavior.

`UnsplitBackwardEulerTest` checks the analytic decay factors
`1/(1+lambda*dt)` and `(1-lambda*dt/2)/(1+lambda*dt/2)`, first- versus second-order
refinement, active-set/evaluation-time consistency, serialization and independent three-phase ledgers.
This verifies the time scheme; damping alone does not qualify the riser physics.

`Result` is serializable and reports an explicit `TerminationReason`: convergence, nonlinear
iteration limit, active-set update limit, singular Jacobian, no admissible step, or failed line search.
The evaluation count measures actual solver callback invocations, including the frozen base,
active-set refreshes, and rejected line-search probes; it excludes work internal to callbacks.

#### Transactional candidate preparation

`TwoFluidConservationEquations.evaluateTransactional` returns an immutable evaluation containing
the exact RHS, phase face mass flows, local phase mass sources, domain mass-balance rates,
optional six-column gas/liquid mechanical-force diagnostics, and a trial-only outlet-clamp flag.
It restores the preceding published diagnostics even when evaluation throws. Reading the old
diagnostic getters after a transactional probe still returns the preceding published evaluation,
not the probe's ledger. Caller-supplied sections are trial objects and may be updated by closures;
accepted sections must be cloned first. Concurrent configuration must use the same equations lock.

The transactional evaluation also carries an immutable directional ledger for every internal face
and gas/oil/water phase. Each entry separates nonnegative forward and reverse mass transport,
advective momentum, and pressure traction, while retaining the left and right donor mass and
momentum used by the accepted free-flux evaluation. `UnsplitTransientSolver` can now opt into a
compressed mixed system through `setDirectionalComplementarityEnabled(true)`. The system adds
mass magnitude, advective momentum and a donor-presence multiplier for each one-sided donor stream,
uses a normalized donor relation for present phases, and pins advective momentum exactly to zero for
an absent donor. The physical AUSM stream and the pressure-interpolation correction retain their own
donors instead of switching the complete face flux when their signed sum crosses zero; zero
correction remains bit-for-bit compatible. Its 71-color finite-difference schedule covers the
existing five-cell stencil plus two adjacent eighteen-variable face blocks. Solved internal fluxes replace the free flux
equal-and-oppositely in adjacent cells and are independently rechecked by
`TwoFluidUnsplitModelAdapter.prepareStep`; no cell mass is clipped and pressure traction remains in
the cell operator exactly once.

This remains an experimental opt-in numerical path. All six unchanged 0.1 s historical and
pressure-interpolated Tengesdal lanes pass at 16/24 cells, and exact-bound regressions now cover an
initially absent donor, disappearance after transporting only the available mass, simultaneous
opposing donor streams, and a multi-cell phase-free region. A conflict-free anchor selection keeps
at most one exact phase-presence row per donor cell and per face; other constrained outgoing
streams use exact zero-flow rows, and conservation closes the remaining cell in a connected
phase-free region. This avoids a singular duplicate constraint without an inventory threshold.
Nonnegative phase masses and face variables may land exactly on zero; an
outward Newton component at an already active zero bound is projected onto the feasible tangent
cone before a trial is formed. Between Jacobians, each exact donor row can activate or release
independently. Line-search trials use reversible copies of those choices, so a rejected trial cannot mutate the
accepted active set. None of these operations clips
accepted mass or introduces an inventory tolerance.

In the unchanged five-second 16/24-cell matrix, all three no-pressure-interpolation lanes complete
both with and without the augmented face system. The three baseline pressure-interpolated lanes
still stop at 1.401953125/1.83203125/1.075 s; the two-stream augmented lanes stop at
1.35078125/1.8427734375/1.74375 s. The 24-cell evidence improves materially, but none of the three
pressure-interpolated lanes completes 5 s, and the augmented run is substantially more expensive.
Therefore the full unchanged matrix remains failed. This increment establishes exact phase
disappearance and two-donor transport mechanics only; it does not qualify reappearance in the public
riser, severe slugging, restart or hydraulic pigging, and no 180 s or 600 s run is justified.

`TwoFluidUnsplitModelAdapter.prepareStep` independently re-evaluates a converged, active-set-stable
candidate against its accepted templates, requested time step, boundary, and current operator. It
checks all six selected-time conservation equations and the endpoint occupied volume. A `PreparedStep`
contains defensive endpoint clones, the exact selected-time evaluation, initial/final phase inventories
integrated with each cell's own length, and phase mass residuals in kg. Preparation does **not**
advance a pipe clock, publish a report, update a stream, or commit any accepted state.

The endpoint path `TwoFluidSection.setConservativeEndpoint` performs no mass, momentum, energy,
holdup normalization or velocity capping. Every positive trace phase uses its own momentum/mass;
exactly absent phases require zero momentum. Bulk liquid velocity is mass-weighted, while superficial
liquid velocity sums the separate oil and water volume fluxes. Invalid states are rejected before
mutation. Conserved and algebraic primitive fields are endpoint-valid; friction, regime, oil-water
correlations and thermodynamic/thermal diagnostics still need an endpoint closure refresh.
The original public primitive-recovery path retains its existing guards and normalization.

Candidate preparation currently rejects thermal/energy and phase-transfer modes, the separately
split Bestion term (`setImplicitInterfacialPressure(true)`), stiff bubble drag and subcell slug-force
integration. These options omit terms from the RHS or require an unimplemented additional update.
The explicit RHS interfacial-pressure option itself is permitted. Density callbacks use the common
selected coefficient time at both rate-evaluation and endpoint pressures. The residual still uses
legacy trial primitive recovery away from volume closure; strict endpoint recovery alone does not
qualify that spatial extension or supply concrete donor/regime active sets.

Runnable examples and rejection/serialization tests are in `TwoFluidUnsplitModelAdapterTest`,
`TwoFluidTransactionalEvaluationTest`, and `TwoFluidConservativeEndpointTest`. A closed, quiescent
three-phase state remains unchanged over five prepared one-second steps. A nonuniform three-cell
flowing step verifies independent cell pressure and the exact phase transport ledger.

#### Pipe preparation with frozen-phase EOS densities

`TwoFluidPipe.prepareUnsplitTransient` now exposes the initialized pipe state to the unsplit
integrator without committing the candidate. `getSectionSnapshots()` returns independent accepted
cells. Preparation deeply copies both the finite-volume operator and inlet fluid, so successful
steps, failed Newton probes and lazy physical-property initialization cannot alter accepted cells,
profiles, streams, reports, identifiers, trackers or any of the three existing clocks.

`createUnsplitDensityModel()` flashes independent reference-fluid copies once at each accepted
cell's pressure and temperature. `AnchoredIsothermalDensityModel` then freezes each phase's local
composition, temperature and root selection. It supports concrete SRK and PR phases and initializes
independent phase clones during pressure probes, without a new flash or phase-mass repartition.
Its mass-specific volume is

\[
v_k(p)=v_{k,\mathrm{EOS}}(p)+\frac{1}{\rho_{k,\mathrm{accepted}}}
      -v_{k,\mathrm{EOS}}(p_{\mathrm{accepted}}), \qquad \rho_k(p)=1/v_k(p).
\]

The constant offset matches the accepted density exactly while retaining the EOS volume derivative
at fixed composition and temperature. This is an anchored density response, not a general translated
EOS or transient equilibrium calculation. Nonpositive density, volume or isothermal compressibility
is rejected. CPA and other specialized phase classes, critical/spinodal root continuation, thermal
evolution and composition mixing are outside this closure. The reported reference compressibility
is in **1/Pa**, while the underlying phase EOS pressure is in bar.

Every present phase must match the accepted density within `1e-8`, and the initial occupied area
must match the geometric area within `1e-8`. This prevents an inconsistent handoff from being
hidden by a pressure correction at arbitrarily small time steps. An exactly absent phase with a
legacy zero density receives a constant **1 kg/m3 algebraic extension on a copy only**. A reference
flash cannot promote that extension into physical availability. Accepted appearance or incoming
face transport without a supported local phase composition is rejected.

The supported boundaries are a prescribed nonnegative phase-flow or closed inlet and an external
fixed-pressure or closed outlet. The copied operator explicitly selects isothermal conservation and
the complete Bestion contribution at the common time level. Existing RK/IMEX, coupled-pressure and
implicit-pressure settings on the pipe are preserved. Energy, heat, phase/component transfer,
upstream storage, tracked slugs and separately integrated stiff/subcell sources are rejected.
Cell temperatures, viscosities and sound speeds remain frozen; different initial cell compositions
do not imply subsequent conservative component mixing.

The overload accepting both total duration and maximum nominal step divides the requested interval
into equal nominal steps and can bisect nonlinear failures further. The pipe honors
`setMaximumTransientSubsteps`; the standalone integrator retains its default 256-substep limit.
All accepted substeps and the complete interval must pass the original independent `1e-8`
conservation/volume gates, with a caller-configured nonlinear tolerance no greater than `1e-8`.
The nominal step bound controls neither truncation error nor experimental accuracy.

For an initialized SRK/PR case configured for this bounded isothermal contract:

```java
pipe.setEnableSlugTracking(false);
pipe.setIncludeEnergyEquation(false);
pipe.setIncludeMassTransfer(false);
pipe.run();
UnsplitTransientSolver unsplit = new UnsplitTransientSolver();
unsplit.setRelativeTolerance(1.0e-9);
AnchoredIsothermalDensityModel density = pipe.createUnsplitDensityModel();
TwoFluidUnsplitIntegrator.PreparedInterval candidate =
    pipe.prepareUnsplitTransient(1.0e-5, 1.0e-5, unsplit, density);
TwoFluidSection[] candidateCells = candidate.getEndpointSections();
double[][] acceptedFaceMassKg = candidate.getPhaseMassFaceTransferKg();
// The candidate is separate from the accepted pipe; no clock or outlet stream has advanced.
```

`AnchoredIsothermalDensityModelTest` checks SRK/PR reference matching, independent EOS pressure
derivatives, the dilute-gas limit, phase identities, absent phases, mutation isolation and
serialization. `TwoFluidPipeUnsplitPreparationTest` exercises real methane and methane/decane/water
steady handoffs, exact unchanged state on success/failure, existing transient reports, inlet cache
isolation and incompatible configurations. The `1e-5 s` real-fluid handoff is a numerical integration
check; it is not a long-horizon steady fixed-point or severe-slugging qualification.

```bash
./mvnw -q '-Dtest=AnchoredIsothermalDensityModelTest,TwoFluidPipeUnsplitPreparationTest,TwoFluidUnsplitIntegratorTest' test
```

The existing named-component route publishes conservative component-weighted outlet composition.
The preparation interface returns an independent candidate. The separately selected unsplit
execution route now provides accepted-state/report/stream publication for spatially uniform
frozen phase compositions. It cannot reuse total inlet composition to represent unequal phase
transfers. General evolving composition still needs component transport and EOS coupling.

#### Flow direction and conservative pressure interpolation

The co-current regime correlations now use the direction of flow. If both superficial phase
velocities are nonpositive and at least one is negative, a private classification view reverses
velocities and inclination together. Detection, minimum-slip selection and horizontal blend weights
therefore satisfy `C(jG,jL,theta) = C(-jG,-jL,-theta)`. Actual transport velocities, independent
oil/water slip, inventories and geometry are unchanged. A stagnant phase follows the moving phase;
complete stagnation keeps its existing convention. Countercurrent correlations remain unqualified.
`FlowRegimeOrientationTest` exercises these properties and the captured riser fallback state.

This corrects an observed failure mechanism, not an empirical parameter: at the previously rejected
16-cell state, gas and oil both flowed backward at approximately -2.06043 and -3.99753 m/s, but the
upward geometric branch switched between slug and bubble flow. The resulting interfacial force
jumped from 0.05035 to 27.64 N/m. Repeated residuals and full/colored Jacobians were identical;
the branch-contaminated Newton direction could not meet sufficient decrease even with a much
longer line search. The direction correction alone still does not pass the five-second riser gate.

The slug-body interfacial drag uses the magnitude of the phase-density contrast to estimate
its bubble diameter. At equal densities, the existing confinement limit of one tenth of the
pipe diameter determines the size. This keeps the drag finite as a trace phase enters a cell
and the densities cross. Its direction continues to oppose slip.

## Drag at positive trace gas inventories

The bubble and dispersed-bubble contributions to the finite-volume friction operator
use the independently represented gas holdup. They retain drag for every positive
represented gas fraction, including when liquid holdup rounds to one. The former
`1e-10` gas-holdup cutoff incorrectly removed drag from a positive gas inventory;
in the conservative-energy well replay, that allowed trace gas velocities above
300 m/s. Exactly absent gas still has zero interfacial force. Regime blending and
the selected compatibility/corrected drag coefficient are retained.

The conservative source regression checks both pure and blended bubble closures
with gas mass from `1e-8` to `1e-200` kg/m: slip contracts, masses and total energy
stay fixed, and the internal exchange preserves total momentum. This repairs a
trace-force defect; it does not establish a stationary multiphase handoff or
quantitatively validate well holdup. See issue #5066 for sustained replays.


The unresolved bulk gas/liquid drag now distributes its liquid reaction by conservative oil and
water mass, consistently with the mass-weighted bulk liquid velocity. With liquid force `FL`, the
phase forces are `FL*mO/(mO+mW)` and `FL*mW/(mO+mW)`. For consistent recovered velocities their mechanical power is
`FL*(uL-uG)`, which is nonpositive for a drag opposing the gas/liquid slip. Each phase's force
vanishes with its inventory and its gas-drag acceleration remains bounded. The smaller force is
computed directly and the larger as the remainder, retaining positive trace contributions.
The explicit source-step estimate uses the same total-liquid mass. This replaces fixed
oil/water-regime force fractions; it adds no fitted coefficient. It treats the unresolved drag as
acting on the liquid mixture, not as separately resolved gas/oil and gas/water contact forces.
`TwoFluidMixtureDragPartitionTest` isolates drag to verify trace limits, total reaction, reversal
and mechanical power with independent oil/water velocities.

The dense Newton solve also preserves exactly homogeneous, algebraically closed subsystems before
pivoting against driven equations. Both matrix blocks are independently factored, including the
original singularity check; no mass, momentum or endpoint value is projected. This prevents roundoff
from seeding an absent phase and activating an inappropriate trace-phase closure. Tests include a
manufactured coupled matrix, forced dependencies, singular blocks and repeated gas/oil steps with
exactly zero water. The strict endpoint mass/momentum rules and nonlinear tolerances remain intact.

The original stationary AUSM+ flux cannot detect an alternating cell-pressure mode: internal face
pressures average to the same value while phase advection is zero. The legacy pressure corrector
is not called by the unsplit kernel. An explicit unsplit option now addresses this spatial
gap inside the common conservative operator:

```java
pipe.setUnsplitPressureInterpolationEnabled(true);
unsplit.setTimeIntegrationMethod(UnsplitTransientSolver.TimeIntegrationMethod.BACKWARD_EULER);
```

For each internal face and phase, the added advective velocity is

\[
\delta u_{k,f}=-\frac{\vartheta\Delta t}{\rho_{k,f}}
\left[(\nabla p)_{f,\mathrm{compact}}-\overline{(\nabla p)}_f\right].
\]

Here `vartheta` is 1/2 for midpoint or 1 for backward Euler. The defect uses actual cell lengths
and vanishes for constant or linear pressure on nonuniform meshes. Present-phase face density is
symmetric; a missing phase's algebraic density cannot set the mobility. The corrected total face
velocity selects the single donor used for mass, advective momentum and enthalpy. Pressure traction
and external boundary fluxes retain their existing contracts. The complete corrected flux enters
both neighboring residuals and the accepted face-transfer ledger.

`TwoFluidUnsplitIntegrator.setPressureInterpolationEnabled` provides the same option outside a pipe.
Each retry uses its own `vartheta*dt`; the adapter restores the equation time scale after evaluation
or failure. Preparation rejects an inconsistent positive time scale and records the verified scale
in `PreparedStep.getPressureInterpolationTimeScale()`. Both options default to false. Slug-face
reconstruction and combined-liquid advection are rejected when interpolation is enabled.

`TwoFluidPressureInterpolationTest` checks analytical closed-domain damping rates, exact phase
conservation, signed donors, trace phases, linear-pressure preservation, boundaries and rollback.
`UnsplitPressureInterpolationTest` checks implicit pressure-mode damping, the complete Jacobian
stencil, interval time scales and independent endpoint/transport verification. This transient
interpolation has no retained face-velocity history and is not a general well-balanced treatment
of nonlinear hydrostatic pressure or an experimental slug-flow qualification.

#### Actual Tengesdal handoff evidence

`TwoFluidUnsplitTengesdalPreparationTest` reuses the physical geometry and feed of the public
2002 large-facility Test 3: a 19.81 m flowline inclined -3 degrees, a 14.94 m riser, 0.0762 m
diameter, nitrogen/Crystex feed and a 1.01325 bara outlet. It uses the current steady initializer,
anchored SRK densities, whole-operator Bestion stabilization, signed outlet transport and disabled
tracked slugs. The existing shared-slug-force option remains off. At the preceding published
preparation baseline (`f70cb60`), all three **0.1 s** preparation
cases (16 cells / 0.1 s, 16 / 0.05 s, 24 / 0.05 s maximum nominal step) complete with independent
conservation/volume checks and exact preservation of accepted pipe state.

The 16-cell short cases require 65 accepted substeps and 63/64 rejections; the 24-cell case requires
83 accepted substeps and 81 rejections. The minimum accepted step is 0.00078125 s. Maximum phase
speeds are 16.438/17.976 m/s and departures from the initial pressure profile are 13.376/12.840 kPa
on 16/24 cells, respectively. Maximum cumulative scaled conservation residuals are below
`3.73e-10`. The substantial early evolution and retry counts are retained as evidence; completion
of this short interval is not evidence that the initialized flowing state is an unsplit fixed point.

The baseline **5 s** cases did not pass. With the existing nonlinear budget of 20 iterations, eight halvings,
`1e-9` solve tolerance, `1e-8` independent gates and the pipe's configured substep budget, the
12 September 2026 run measured:

| Cells | Maximum nominal step (s) | Last locally prepared time (s) | Prepared substeps | Rejected attempts | Failing step (s) | Termination |
| --- | --- | --- | --- | --- | --- | --- |
| 16 | 0.1 | 0.691015625 | 371 | 369 | 0.000390625 | Line search failed |
| 16 | 0.05 | 0.691015625 | 371 | 363 | 0.0001953125 | Line search failed |
| 24 | 0.05 | 0.5234375 | 344 | 339 | 0.0001953125 | Line search failed |

Those local prefixes are discarded, and no candidate or pipe-clock advancement is published.
A preceding 256-substep probe exhausted that budget at 0.353125 s on 16 cells and 0.26875 s on
24 cells. Honoring the larger pipe budget therefore exposed a subsequent nonlinear failure; it did
not close the physical five-second gate. These results do not identify a unique failed closure,
prove a steady fixed point, or qualify spontaneous slug formation. No closure coefficient or
experimental acceptance bound was changed, and the 180/600 s sequence remains blocked.

The active short tests and explicit opt-in failing qualification gate are reproducible separately:

```bash
./mvnw -q -Dtest=TwoFluidUnsplitTengesdalPreparationTest test
# Expected to fail until the five-second numerical gap is corrected:
./mvnw -q -Dtest=TwoFluidUnsplitTengesdalPreparationTest -DexcludedTestGroups= -Dneqsim.unsplit.tengesdal.qualification=true test
```

The five-second method is opt-in because it records an unclosed qualification gate; it is not
counted among passing regressions or substituted for the established experimental benchmark.

After the direction, exact-block and mixture-drag corrections, the six active short cases all pass.
The backward-Euler/interpolation option completes **0.1 s without retries**:

| Cells | Maximum nominal step (s) | Prepared steps | RHS evaluations | Maximum phase speed (m/s) | Maximum initial-pressure departure (kPa) | Scaled residual |
| --- | --- | --- | --- | --- | --- | --- |
| 16 | 0.1 | 1 | 224 | 15.0292 | 10.1726 | 6.97e-10 |
| 16 | 0.05 | 2 | 373 | 15.3855 | 8.9760 | 7.07e-10 |
| 24 | 0.05 | 2 | 373 | 16.0361 | 9.3171 | 4.04e-10 |

At `62aabb7`, the midpoint/no-interpolation short cases require 1, 8 and 2 accepted steps with 0, 6 and
0 rejections, respectively. Their maximum phase speeds are 26.85–28.49 m/s. Both methods satisfy
the same independent conservation/volume bounds, but this marked temporal-method dependence and
the finite startup motion do not establish a steady fixed point or temporal accuracy.

The `62aabb7` six-case **5 s** replay fails at the unchanged `1e-9` nonlinear and `1e-8`
independent tolerances, 20 iterations and eight halvings. All failures are `LINE_SEARCH_FAILED`;
the entire prepared prefix is discarded:

| Method / pressure interpolation | Cells | Maximum nominal step (s) | Last locally prepared time (s) | Prepared steps | Rejections |
| --- | --- | --- | --- | --- | --- |
| Midpoint / off | 16 | 0.1 | 0.7250000000 | 14 | 15 |
| Midpoint / off | 16 | 0.05 | 0.6951171875 | 26 | 16 |
| Midpoint / off | 24 | 0.05 | 0.5359375000 | 18 | 13 |
| Backward Euler / on | 16 | 0.1 | 0.6000000000 | 7 | 10 |
| Backward Euler / on | 16 | 0.05 | 0.6257812500 | 14 | 9 |
| Backward Euler / on | 24 | 0.05 | 0.4253906250 | 10 | 9 |

Before the exact-block correction, two backward-Euler/interpolation probes rejected microscopic
numerically seeded water with incompatible momentum. The algebraic correction removes that
mechanism without relaxing the endpoint rules. Direction correction or backward Euler alone also
failed the five-second gate. An additional probe of the existing shared-slug-force option did not
pass; no empirical coefficient or acceptance band was fitted to these runs.

The improvement is substantially cheaper conservative startup and corrected equation limits, not
sustained riser qualification. The 180/600 s sequence remains blocked by the five-second gate.
The fixture also retains its historical node-elevation versus cell-length convention; exact terrain
source integration under mesh refinement and a common steady/transient force fixed point remain
qualification requirements. These changes do not establish experimental amplitude, period or cycles.

Both methods' explicit negative gate is reproduced by the command above. The new method can also
be selected separately with
`-Dtest=TwoFluidUnsplitTengesdalPreparationTest#fiveSecondPressureInterpolatedRiserQualificationMustCompleteTheWholeInterval`.
The `62aabb7` passing affected regression set contains **327 tests across 45 classes**, including the 30/60-cell
three-phase steady convergence case and existing steady pressure/viscosity/conservation checks.
The six opt-in failures are separate evidence and are not included in that passing count.

#### Countercurrent bubble criterion and the remaining transition obstruction

The next replay isolates an invalid constitutive-domain branch. In the historical 16-cell
backward-Euler/interpolation case at 0.6 s, the upward bubble estimate
`alpha = Usg / (Usg + Usl + Ub)` crosses a denominator pole during an ordinary 0.14954 Pa pressure
Jacobian probe. Its inferred void fraction changes from approximately +2.115 million to -1.935
million. The previous `alpha < 0.25` check accepted the negative value as bubbly flow and changed
interfacial force from about 0.620 to 305.31 N/m. Full/colored Jacobians and repeated residuals
agree exactly; no velocity guard or absent-phase contamination is active in that capture.

The criterion now requires nonnegative gas superficial velocity and positive bubble transport
before evaluating the unchanged ratio and 0.25 coalescence threshold. Admissible co-current and
countercurrent bubble states retain the original arithmetic. No empirical band or coefficient is
fitted. `FlowRegimeBubbleDomainTest` checks the captured pressure perturbation, both sides of the
pole, negative gas transport, legitimate bubble fractions and the existing coalescence threshold.
This corrects an impossible inferred state; it does not qualify general countercurrent physics.

At revision `477964b5`, that correction made the historical **5 s** matrix reach these local times before
`LINE_SEARCH_FAILED`, still with 20 Newton iterations, eight halvings, `1e-9` nonlinear and `1e-8`
independent tolerances. Each failed prefix is discarded:

| Method / interpolation | Cells / maximum step (s) | Last local time (s) | Prepared steps | Rejections |
| --- | --- | --- | --- | --- |
| Midpoint / off | 16 / 0.1 | 0.806640625 | 16 | 15 |
| Midpoint / off | 16 / 0.05 | 0.80625 | 23 | 15 |
| Midpoint / off | 24 / 0.05 | 0.9 | 26 | 17 |
| Backward Euler / on | 16 / 0.1 | 0.668359375 | 15 | 12 |
| Backward Euler / on | 16 / 0.05 | 0.68828125 | 17 | 10 |
| Backward Euler / on | 24 / 0.05 | 0.65625 | 22 | 17 |

The first remaining backward-Euler rejection is an annular/slug transition in cell 10. A diagnostic
that fixes only this cell's regime, leaving all other cells, donors and EOS evaluations live,
converges the whole coupled equations in three iterations on either branch:

| Forced cell-10 branch | Scaled residual | Gas superficial velocity (m/s) | Annular threshold (m/s) | Regime required by the solved state |
| --- | --- | --- | --- | --- |
| Annular | 8.97e-11 | 9.446216 | 9.475358 | Slug |
| Slug | 8.97e-11 | 9.590079 | 9.475402 | Annular |

These two nearby roots violate their own regime criteria. Restoring classification gives residuals
of approximately 0.00146 and 0.00149, respectively. This identifies a local constitutive transition
gap; it does not prove that every distant nonlinear root is absent. Extending line search or
loosening acceptance would not qualify this transition. A physically justified transition law and
its independent validation remain necessary; no forced branch is used in accepted simulation.

#### Explicit cell-face terrain

`setCellFaceElevationProfile(double[])` selects a separate finite-volume geometry convention.
After setting the total arc length and the uniform or nonuniform mesh, supply N+1 elevations,
from the inlet face through the outlet face. Cell elevation is the mean of its two faces and
`sin(inclination) = (zRight - zLeft) / cellLength`. Each cell therefore integrates its specified
gravity rise exactly once. For constant phase density and area, the domain gravity force
telescopes to `-alpha * rho * A * g * (zOutlet - zInlet)`, independent of mesh subdivision.

Steady pressures in this mode lie at cell midpoints. Marching uses the adjacent half-cell
gradients, and prescribed pressures lie at the external faces. The downstream stream also uses
the face boundary pressure. The legacy `setElevationProfile` convention remains available and
clears this option; selecting explicit faces clears the legacy profile. Getters return copies.
Invalid lengths, non-finite elevations, inconsistent total length or rises exceeding arc length
are rejected before initialization changes accepted state. Automatic remeshing rejects this mode:
the caller must supply elevations resampled on the chosen mesh.

`TwoFluidCellFaceTerrainTest` checks signed gravity and energy work under nonuniform refinement,
both end cells, constant-density midpoint/boundary hydrostatics, defensive copying, invalid
configuration isolation and legacy behavior. The separate interior pressure reconstruction now
uses adjacent conservative mixture inertia and each signed half-cell gravity head. It applies the
same face correction to momentum traction, phase-pressure diagnostics and signed total-energy
pressure work. `HydrostaticPressureReconstructionTest` passes the 90-case flat/affine/curved,
constant/smooth/alternating-density, 12--192-cell pure-gas/oil matrix below `1e-10 m/s2`, with
exactly zero local mass and energy rates. A separate 45-case pure-water extension passes the same
gates without changing the predeclared 90-case basis. Horizontal correction and transactional
rollback are exact, and -2/+2 m/s controls preserve `Q * deltaP` with the mass donor.

This establishes an analytical common-mixture-pressure fixed point. It does not establish a
stationary gas/liquid pool with different phase densities, a moving-interface closure, or physical
slugging/restart behavior. The original riser fixture and its historical measurements above retain
their original sampling convention. Reproduction details and the unchanged gates are in the
[interior hydrostatic record](../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/hydrostatic-interior-pressure/README.md).

The unequal-density extension checks the instantaneous inviscid phase force
`alpha[k] * A * (-dp/ds - rho[k] * g * sin(theta))`. Under a common mixture-hydrostatic
pressure gradient, the present-phase acceleration is
`(rhoMix / rho[k] - 1) * g * sin(theta)`. Opposing phase accelerations can therefore
coexist with zero total mixture force. The 720-control matrix includes exact
absent phases and 1e-12 gas holdup, signed terrain and 12–192 cells; 48 additional
controls verify signed gas/oil/water pressure work with independent donors.
These tests qualify the force and flux operators at the initial instant. A
closed or low-flow pool-retention trajectory with resolved liquid levels still
requires separate evidence. All cases and RHS-only cost observations are retained
in the same public record.


The separately named `TwoFluidCellFaceTengesdalPreparationTest` uses the same fluid, lengths and
flow rates with explicit faces. Its represented elevation rise is **13.9032247068273 m** on both
16 and 24 cells, rather than the historical mesh-dependent rise. All three 0.1 s backward-Euler /
pressure-interpolation preparations pass independent phase conservation and preserve the accepted
pipe exactly. Cells crossing the riser base use their average signed slope; the bend is not resolved.

The separate corrected-face **5 s** gate at `477964b5` remained unqualified:

| Cells / maximum step (s) | Last local time (s) | Prepared steps | Rejections | Termination |
| --- | --- | --- | --- | --- |
| 16 / 0.1 | 0.8875 | 19 | 17 | Line search failed |
| 16 / 0.05 | 0.8013671875 | 23 | 13 | Line search failed |
| 24 / 0.05 | 0.580078125 | 15 | 9 | Maximum iterations |

These failures retain the same nonlinear and independent tolerances and discard all local
progress. Fixing the terrain integral does not qualify the transient transition dynamics. The
180/600 s sequence and experimental slug statistics remain blocked.

Interior hydrostatic reconstruction alone does not qualify the five-second flowing riser.
Qualification of that transient is separate from the steady convergence checks and requires
completion of the full interval at the stated nonlinear and conservation tolerances.

```bash
./mvnw -q -Dtest=TwoFluidCellFaceTerrainTest,TwoFluidCellFaceTengesdalPreparationTest test
# Explicit corrected-face five-second qualification; currently fails:
./mvnw -q '-Dtest=TwoFluidCellFaceTengesdalPreparationTest#fiveSecondFaceTerrainRiserQualificationMustCompleteTheWholeInterval' -DexcludedTestGroups= -Dneqsim.unsplit.tengesdal.face-terrain.qualification=true test
```

#### Five-second flowing gate: boundary correction and bounded retries

The synthetic qualification gate uses a horizontal 40 m, 0.10 m line at 5 MPa absolute and 300 K;
initial gas/oil/water holdups are 0.6/0.2/0.2, phase velocities are 3/0.55/0.45 m/s, and densities
are `rhoG = 40 * p / 5e6`, 700 and 1000 kg/m3. This is a fixed-temperature density closure, **not**
an EOS-flashed fluid. The outlet face is held at 5 MPa with signed phase transport. The smooth
compatibility controller and existing constitutive coefficients are retained.

The initial 12 September 2026 probe prescribed both phase inflow and a fixed inlet-pressure
traction through `setInletBoundaryState`. With fixed time steps and no retries it found:

| Cells | Step (s) | Interfacial pressure off | Interfacial pressure on |
| --- | --- | --- | --- |
| 4 | 0.05 | Rejected at 0.550 s | Completed 5 s |
| 4 | 0.025 | Rejected at 2.175 s | Rejected at 4.100 s |
| 8 | 0.05 | Rejected at 0.550 s | Rejected at 2.150 s |
| 8 | 0.025 | Rejected at 0.475 s | Rejected at 2.150 s |

Times are accepted start times of the first rejected step. All rejections reported
`LINE_SEARCH_FAILED`. This historical negative matrix is retained; those original fixed-boundary
trajectories have not been reclassified as qualified.

The follow-up isolated a boundary pressure-work defect. A phase-flow inlet must let pressure
traction follow the current first-cell pressure rather than impose an independent pressure along
with all three phase inflows. `setInletPhaseFlowBoundaryState` now makes that choice explicit and
uses the same trial pressure in both traction and the phase-holdup pressure source. It preserves
the prescribed phase advection and defensively copies the feed state. The legacy full-state
setter retains its behavior. An eight-cell, zero-flow alternating-pressure regression demonstrates
that the old boundary can leave a nonuniform pressure field exactly stationary; the new flow
boundary produces the required inlet acceleration. Closed faces still carry no advected mass.

Separately, `setConsistentPhasePressureEnabled(true)` retains the phase pressure-balance term
when Bestion stabilization is disabled. It cancels the extra `p A d(alpha_k)/dx` from the phase
pressure flux, leaving each cell phase's share of the common pressure gradient. Stationary
phase contacts, variable areas, and reconstructed fixed-pressure outlets have explicit force-balance
tests. The legacy defaults remain unchanged. Pressure consistency alone does not regularize the
classical two-fluid equations or establish mesh convergence.

With both corrections, **six of eight raw fixed-step cases complete five seconds**. For either
Bestion setting, 4 cells / 0.025 s and both 8-cell steps complete; 4 cells / 0.05 s still rejects
at 1.400 s. Its midpoint water cut approaches the existing inversion threshold 0.5214285714285715.
The physical closure remains discontinuous, and the full and colored Jacobians remain identical.
No inversion coefficient, viscosity jump, hysteresis width or line-search budget was changed.

`TwoFluidUnsplitIntegrator.prepareInterval` now supplies bounded nonlinear subdivision. It first
tries the requested interval; a rejected solve bisects it, creates a fresh adapter from the last
locally verified endpoint, and retries. Each accepted substep independently passes `prepareStep`.
Only accepted midpoint fluxes enter the integrated face transfers (kg) and cell source transfers
(kg, including actual cell length). Before returning it also verifies cumulative cell mass/momentum
and domain phase-mass residuals against the interval tolerance. Failure to prepare the complete
interval discards the locally prepared prefix without publishing state, time or diagnostics. Invalid configurations and failed
independent endpoint verification fail immediately rather than being retried as nonlinear failures.
The default limits are eight halvings and 256 accepted substeps per requested interval.

All eight five-second **maximum-step** cases now complete with this interval preparer, retaining
the original `1e-10` nonlinear tolerance and `1e-8` endpoint and domain phase-mass gates. Additional
bounds require every accepted phase speed below 10 m/s and pressure within 5% of 5 MPa. The test
reports actual accepted substeps, rejected attempts, minimum accepted step, maximum speed,
pressure departure and conservation residuals. These are bounded synthetic numerical checks;
subdivision controls nonlinear convergence, not temporal error or experimental accuracy. The two
remaining coarse raw fixed-step failures are not claimed to pass.

The measured maximum-step results below give the larger magnitude of the paired Bestion-off/on
results in each row; their substep/rejection counts agree. Pressure departure is from 5 MPa.

| Cells | Maximum step (s) | Accepted substeps | Rejected attempts | Minimum step (s) | Maximum speed (m/s) | Maximum pressure departure (kPa) | Relative phase-mass residual |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 4 | 0.05 | 104 | 4 | 0.003125 | 2.935 | 44.428 | 2.945e-16 |
| 4 | 0.025 | 200 | 0 | 0.025 | 2.915 | 43.499 | 5.251e-16 |
| 8 | 0.05 | 100 | 0 | 0.05 | 2.944 | 42.393 | 5.449e-16 |
| 8 | 0.025 | 200 | 0 | 0.025 | 2.948 | 42.023 | 3.252e-16 |

The maximum accepted-step scaled conservation residual is below 8.86e-11. The affected 28-class
regression run passes all 213 tests, including rejection after a locally accepted prefix, unchanged
caller state/diagnostics on exhaustion, nonuniform interval accounting and serialization. These
checks do not establish temporal-error convergence or experimental slug statistics.

An isolated replay of the 8-cell / 0.025 s / interfacial-pressure-on rejection at 2.15 s found a
specific immediate mechanism. Repeated residuals and the colored versus full-stencil Jacobians
were bitwise identical. A backtracking trial at `alpha = 2^-13` moved cell 1's midpoint water cut
to 0.5214285028964517, below its inversion threshold 0.5214285714285715, switching dispersed
oil-in-water to dispersed water-in-oil. The scaled residual jumped to 0.114715011. At `2^-14`,
the original branch remained selected and the norm decreased from 0.02551565261134096 to
0.025514095316063398. The default 12-probe line search does not reach that step length. This
identifies a closure-branch discontinuity interacting with globalization for this rejection, not a
coloring defect or nondeterministic ledger. Increasing the backtracking budget alone does not
resolve the inversion law or qualify the evolving flow. The new boundary treatment removes the
demonstrated pressure amplification, while bounded subdivision can advance this fixture through
the remaining coarse-step rejection. Concrete oil-water inversion/active-set treatment and
spatial/temporal accuracy checks remain required.

```bash
./mvnw -q '-Dtest=TwoFluidUnsplitModelAdapterTest#fiveSecondIsothermalThreePhaseIntervalsConserveTheAcceptedTransportLedger,TwoFluidUnsplitIntegratorTest,TwoFluidInletPressureBoundaryTest,TwoFluidVariableAreaPressureRegressionTest,TwoFluidConservativeSlugCouplingTest' test
```

The preparation methods remain non-mutating. A separately selected experimental `runTransient`
route now publishes complete intervals within the restricted contract below. Its historical-grid
five-second matrix and supporting 180/600 s atomic-publication gates pass under the bounded
isothermal contract described below. These are numerical continuation and conservation gates,
not the separate experimental Tengesdal amplitude/period/cycle qualification. Concrete
finite-volume active-set/transition physics, energy, changing component composition and phase
change remain outside the initial isothermal route.

#### Complete transient transactions and experimental unsplit execution

`setTransactionalTransientEnabled(true)` stages the existing transient algorithm on an isolated
pipe graph. A failed interval, component/thermal check or outlet publication preserves accepted
cells, inventories, reports, histories, trackers, identifiers and all three clocks. The default
remains false. On an incomplete interval, the default route publishes the interval-average
outlet flux of any accepted substeps. If none are accepted, the outlet retains its previously
published fluid and the balance report records zero accepted time. Successful publication
preserves connected stream, upstream-volume, multilayer-calculator and thermal-layer identities.
Other owned submodels are new accepted snapshots: reacquire them through their getters after a
successful call. Section cloning preserves configured transient oil/water detectors. Adaptive
step history is copied explicitly because Java serialization omits it.

The same mechanism is available explicitly through
`prepareTransientCandidate(dt, id)`, `validateTransientCandidate(candidate)` and
`acceptTransientCandidate(candidate)`. Preparation does not mutate the live pipe. The owner-bound
token exposes the candidate balance reports and simulation time but not a mutable pipe graph.
Acceptance is exactly once and rejects foreign or stale tokens. `rollbackTransientCandidate(...)`
is the compensating operation for a coordinator that has already accepted one pipe before a later
publication fails; it refuses rollback if the accepted pipe changed in the meantime. These methods
preserve the existing connected-stream and external-storage identities rather than replacing the
equipment graph.

Network and nonlinear coordinators may instead call
`prepareTransientCandidate(dt, id, inletPressurePa, outletPressurePa, inletBoundaryFluid,
outletBoundaryFluid)`. The pressure boundary types, pressures and optional thermodynamic donors are
installed on the detached candidate after the accepted owner has been serialized. Donors are deep-
copied before pressure flashing, so a thermodynamic system clone with shared internal helpers cannot
mutate the live connected inlet. Multiple trial tokens may be inspected from one accepted state;
accepting one makes the rest stale under the existing owner-state check. A null donor retains the
configured candidate fluid. A non-null inlet donor overrides any previously isolated inlet reservoir
and becomes the pipe-owned reservoir on acceptance, so a subsequent interval with a null donor
continues from that accepted composition. The live connected feed retains its identity and fluid;
compensating rollback restores the former isolated reservoir. Conservative pressure trials flash
the isolated donor once per trial pressure and reuse it across internal stages.
This overload deliberately supplies no Newton iteration or junction
mixing rule: the coordinator still owns residual construction, convergence and conservative
phase/component/energy closure.

This transaction currently supports concrete `TwoFluidPipe` instances with SRK, PR, SRK-CPA or
SRK-CPAs fluid phases. Other EOS helper caches and pipe-subclass commit hooks are not audited;
they reject before evaluation. Complete copying adds memory and runtime cost. Concurrent access
through unsynchronized getters and arbitrary side effects in custom stream callbacks are not
an atomicity guarantee. The default legacy route remains available.

`setUnsplitTransientSolver(solver, maximumTimeStep)` selects experimental isothermal execution
through `runTransient`; passing null restores the legacy algorithm. Unsplit execution always
stages the entire interval, independently of the legacy transaction flag. The solver is copied
defensively. The seven-unknown endpoint, exact integrated phase-face/source transfers and full
interval conservation checks must all pass before publication. Outlet pressure uses the external
fixed-pressure face, and outlet mass flow is the accepted transfer divided by accepted elapsed
time. Endpoint regime labels are refreshed without applying legacy primitive recovery. Friction,
oil/water closure caches and legacy pressure-correction diagnostics are not a new endpoint force
evaluation; use the accepted state and mass report for this bounded route.

The anchored SRK/PR density model and original phase-composition reference conditions persist
across accepted calls and solver selection changes. `run()` reinitialization resets them.
Reflashing at each new outer time would silently change component inventories under phase slip,
so every cell uses the initialized reference phase mass fractions while retaining its own
accepted density anchor, pressure and temperature. Each present phase must match the prescribed
inlet within `1e-10`. `TwoFluidUnsplitPublication` verifies this compatibility and builds the
downstream stream from positive accepted phase transfers. A negative outlet phase transfer
requires `setOutletBoundaryFluid(...)`; it remains signed in the conservation ledger and uses
that external phase as donor, while the downstream stream never cancels the inflow against
another phase's positive export. When outlet backflow is enabled, unsplit preparation reads the
currently configured donor at the start of each interval, including the first interval after
steady initialization. Preparation also computes the inlet phase split on a detached feed and leaves
the live inlet flash cache unchanged. A reversing phase draws its density and holdup from that donor. For
example, a gas-only reservoir supplies zero oil and water during reversal. The downstream TP flash preserves exported component totals and may change
the downstream equilibrium phase split. General component advection and composition-dependent
EOS updates are still required for evolving multicomponent multiphase transport.

Tests exercise repeat execution, defensive/serialized selection, a closed uniform three-phase
fixed point, inlet-composition rejection, complete failure rollback, outlet-setter failure and
connected storage/thermal identity. Local nonlinear defects accumulate over a long outer
interval; satisfying each local solve does not by itself guarantee the unchanged `1e-8`
cumulative conservation gate. The interval controller therefore assigns 25% of that global
residual budget across attempted steps in proportion to their duration, including retries, and
uses the stricter of this local budget and the caller's configured solver tolerance. The solver
configuration is not mutated. Long signed face, source, cell and momentum ledgers use compensated
summation; failed full-interval checks still reject the complete candidate instead of publishing
a converged prefix.

The bounded unsplit route also accepts explicitly selected
`SlugTrackingMode.CONSERVATIVE_LAGRANGIAN` geometry. Each nonlinear attempt sees the last accepted
marker reconstruction. Only a substep that passes the nonlinear and independent phase-conservation
checks advances the cloned tracker, and the complete interval publishes that tracker atomically;
retries and failed intervals cannot age or move the live marker. A closed, seeded three-phase case
checks exact gas/oil/water inventory closure, rollback, four/eight-cell refinement and 0.01/0.005 s
nominal steps over 0.01 s. Adjacent time grids agree within 0.02 m and the four/eight-cell endpoints
within 0.04 m (less than one percent of the smallest 5 m cell). This is a short seeded-marker
geometry/face-flux regression. The route still rejects conservative subcell slug-force integration,
energy, phase change and changing composition; it does not qualify spontaneous slug initiation,
settled severe-slugging cycles, restart or pigging.

The public nitrogen/Crystex historical-grid execution now publishes the complete
backward-Euler/pressure-interpolated interval with signed donor transport enabled:

| Gate | Cells | Maximum nominal step (s) | Accepted nominal steps | Result |
| --- | ---: | ---: | ---: | --- |
| Five-second refinement matrix | 16 / 16 / 24 | 0.1 / 0.05 / 0.05 | 50 / 100 / 100 | Pass |
| Supporting duration | 16 | 0.1 | 1,800 | Pass |
| Sustained duration | 16 | 0.1 | 6,000 | Pass |

All runs retain the `1e-9` configured nonlinear tolerance and `1e-8` complete-interval
conservation gate; the controller may solve individual steps more tightly to honor the latter.
They verify atomic clocks/identifier, nonnegative phase inventories, finite pressure and holdup,
the accepted phase ledger and a forward outlet stream. They do not meet or replace the separate
public-experiment pressure-amplitude, production-period and settled-cycle gates, and they do not
qualify energy, phase change, restart or pigging.

```bash
./mvnw -q '-Dtest=TwoFluidUnsplitTengesdalPreparationTest#fiveSecondPressureInterpolatedRiserQualificationMustPublishAtomically' -DexcludedTestGroups= -Dneqsim.unsplit.tengesdal.publication-qualification=true test
./mvnw -q '-Dtest=TwoFluidUnsplitTengesdalPreparationTest#supportingPressureInterpolatedRiserQualificationMustPublishAtomically' -DexcludedTestGroups= -Dneqsim.unsplit.tengesdal.long-publication-qualification=true test
./mvnw -q '-Dtest=TwoFluidUnsplitTengesdalPreparationTest#sustainedPressureInterpolatedRiserQualificationMustPublishAtomically' -DexcludedTestGroups= -Dneqsim.unsplit.tengesdal.sustained-publication-qualification=true test
./mvnw -q '-Dtest=TwoFluidUnsplitTengesdalPreparationTest#sustainedPublishedTrajectoryMatchesPublicLimitCycle' -DexcludedTestGroups= -Dneqsim.unsplit.tengesdal.experimental-qualification=true test
```

The final slow test advances the published unsplit route in one-second observation intervals for
600 s while retaining a 0.1 s maximum internal step. It samples inlet pressure, signed liquid
outlet transfer and flowline liquid hold-up after 20 s. The unchanged #3298 gates require a
98 kPa pressure swing and 38 s liquid-production period within 30%, steady flowline hold-up
0.342 within 1%, at least two recovered liquid cycles, blowout/fallback around the accepted mean
liquid feed, non-negative phase inventories, relative phase/total closure below `1e-9`, and zero
rejected nonlinear attempts. `TwoFluidMassBalanceReport.getRejectedAttempts()` and
`getModelEvaluations()` publish those unsplit diagnostics; they return -1 for a transient route
that does not expose them. Completing the numerical 600 s publication gate alone is not
experimental qualification.

On exact head `e62eb59ead12aaf3c807be79fd8934a9de7fc519`, the complete experimental gate
ran to 600 s with zero rejected nonlinear attempts and conservative, non-negative phase inventories,
but the published trajectory was a near-exact fixed point:

| Qualification metric | Observed | Unchanged acceptance requirement |
| --- | ---: | ---: |
| Inlet-pressure amplitude | `1.945482e-4 Pa` | `68.6-127.4 kPa` |
| Liquid-production period | Not resolved | `26.6-49.4 s` |
| Completed liquid-production cycles | 0 | At least 2 |
| Initial flowline liquid hold-up | `0.3285387` | `0.33858-0.34542` |
| Blowout / fallback | Neither present | Both present around mean liquid feed |

Disabling the legacy steady-consistency correction after initialization on head
`a4fe09de6929a6acd78b0f654f212eb53fbf03f2` reproduced every value above exactly, so that
correction is not the owner of the flat unsplit response. The unsplit adapter now accepts the bounded
transactional conservative marker-geometry contract above, but deliberately rejects conservative
subcell slug-force integration. The public gate also still disables tracking, so this increment does
not alter its flat result. Enabling and qualifying the full marker/force combination is the
demonstrated next physical dependency. The executable gate remains opt-in while it is known to fail.
No threshold, nonlinear tolerance, inventory floor or accepted transport is changed to hide this
negative evidence.

#### Settled-cycle and refinement contract (24 November 2026)

The opt-in 600 s experimental gate now evaluates only the final 300 s and cannot pass on a startup
extremum. It reports the median peak-to-peak amplitude and period of complete inlet-pressure cycles,
requires at least two complete pressure and liquid-production cycles, limits complete-cycle amplitude
and period range to 20% of their medians for both signals, requires their median periods to agree
within 10%, and requires a one-to-one, repeatable pressure/liquid median-upcrossing phase relation.
The published 38 s target is compared with the inlet-pressure period documented by
the source, not with a separately measured liquid-production interval.

The same invocation executes the complete `16 cells / 0.1 s`, `16 / 0.05 s` and `24 / 0.05 s`
matrix before evaluating any assertion. Pressure amplitude and period must agree with the reference
within 15%, initial flowline hold-up within 2%, and mean liquid feed is matched exactly. A non-finite
metric is an explicit failed gate rather than an analysis exception.

On current master base `15b5ab9f226c585aeeaa97e315685b21b74e43a2`, all three trajectories reached
600 s and retained finite, non-negative phase inventories with relative phase/total closure below
`1e-9`, but the settled window contained no complete pressure cycle and no complete liquid-production
cycle on any discretization. Both 16-cell realizations remained at the same flat outlet rate around
`1.95257848 kg/s` and initial flowline hold-up `0.328538684`; the 24-cell realization remained flat
around the same matched mean production with hold-up `0.331462090` and recorded two rejected
nonlinear attempts. Experimental amplitude, pressure period, phase lock and amplitude/period
refinement are therefore unresolved.

The gate is deliberately negative evidence. Conservative moving slug/film coupling remains the next
physical dependency and is independently high risk; it is not bundled into this measurement repair.

The gas execution fixture uses methane/ethane `0.8/0.2` mole fractions, SRK/classic mixing,
300 K, a 60 bara inlet, `0.1 kg/s`, and a horizontal 40 m by 0.20 m line. Four cells with
`0.1 s` nominal steps and eight/sixteen cells with `0.05 s` nominal steps now complete two
consecutive 2.5 s calls using backward Euler, pressure interpolation and the unchanged `1e-10`
nonlinear tolerance. Every configuration passes the unchanged `1e-8` interval and five-second
mass gates. A closed, uniform-pressure three-phase fixture separately verifies a fixed point.
These are conservation and continuation checks across the three selected grids, not a spatial
accuracy study or general multiphase qualification.

| Cells | Maximum step (s) | Accepted steps over 5 s | Total mass residual (kg) | Maximum relative interval mass residual |
| ---: | ---: | ---: | ---: | ---: |
| 4 | 0.1 | 50 | 5.039e-10 | 6.290e-12 |
| 8 | 0.05 | 100 | 6.380e-9 | 7.027e-11 |
| 16 | 0.05 | 100 | -7.615e-9 | 7.706e-11 |

These measurements use NeqSim 3.20.0 on OpenJDK 17.0.20 with the outlet repair applied to
PR head `01b5f3d`. The run needs no timestep subdivision on these three configurations.

The coarse case previously failed cumulative conservation at `2.108527e-7` versus `1e-8`.
The outlet was independently clipping `mass/(density*area)` while the internal flux and
pressure source used recovered phase fractions. At a single-phase volume-closed state,
separate positive mass and pressure Jacobian probes therefore sampled incompatible sides
of that clipping boundary. The assembled derivative had the wrong sign even along a
volume-preserving direction. Outlet mass, momentum and energy fluxes now use the same
independently recovered gas/oil/water fractions as the other face and pressure terms;
positive trace liquids are never obtained by subtracting gas holdup from one.
Volume-closed physical states retain their original fluxes. Directional tests cover both
midpoint and backward Euler. The coarse five-second case now runs in ordinary CI:

```bash
./mvnw -q '-Dtest=TwoFluidPipeUnsplitRunTest,UnsplitPressureInterpolationTest' test
```

#### Inclined film eligibility and trace-phase derivatives

`setUseInclinedFilmBridgingCriterion(true)` adds an opt-in eligibility constraint to the inclined
annular branch: the current liquid holdup must be below `0.24` as well as meeting the existing
gas-lift criterion. This uses the bridging threshold already represented in the horizontal map.
[Barnea (1987)](https://doi.org/10.1016/0301-9322(87)90002-4) describes inclination-dependent
transition mechanisms; [Paolinelli's primary horizontal oil/water/gas experiments](https://www.ohio.edu/engineering/sites/ohio.edu.engineering/files/sites/engineering/l.d.%20paolineli.pdf)
report agreement with the `0.24` intermittent-flow threshold. Applying current transient total
liquid inventory as film holdup is an explicit modeling inference: the detector has no separate
transported droplet inventory and does not solve Barnea's complete steady film/reversal model.
It is not experimental qualification of this inclined transient substitution.

The captured annular/slug obstruction had approximately `0.594` liquid holdup. With the added
constraint, all classifiers remain live and that same saved step converges in three Newton
iterations to `9.48e-11`, with phase mass residuals about `9e-18`, `-1e-14` and zero kg. This
closes that specific inconsistent branch; other transitions remain unresolved.

The Jacobian now perturbs a present phase relative to its own common-time-level inventory:
mass columns use `1e-6 * min(previous variable scale, phase mass)`, while momentum uses
the smaller of its previous scale and `max(phase mass * 1 m/s, abs(phase momentum))`.
Exactly absent phases retain their previous probe scale. Derivatives use the actual represented
increment; positive next-representable values handle additions that otherwise round away.
Unknown/residual scales, phase presence, iteration/backtracking/retry budgets and acceptance
tolerances are unchanged. The stable difference
`delta(m/rho) = delta(m)/rho1 + (m0/rho1) * (rho0-rho1)/rho0`
retains small phase-volume derivatives without subtracting two bulk-liquid sums. Density may
depend on pressure, other phases and neighboring cells. Analytic drag/volume and full-versus-colored
tests cover both time methods, nonuniform areas and trace inventories down to `1e-100`;
subnormal probes establish finite arithmetic, not unlimited derivative accuracy.

Detached unsplit trial recovery now obtains positive trace-phase velocities from the trial
momentum and mass rather than retaining the accepted template velocity below the legacy recovery
threshold (`TwoFluidSection.LEGACY_TRACE_MASS_PER_LENGTH`, 1e-12 kg/m). The existing trial
velocity bounds and uncapped conservative endpoint recovery are
unchanged. The untruncated overfilled-trial holdup candidate was rejected on 30 November 2026: hosted
run 46410870023 stalled the coarse five-second and 600-second realizations at 3.1015625 s,
while the 180-second inventory disagreement persisted. Retain the previous trial extension
until a replacement passes the unchanged qualification gates.

Rejected tracked-force attempts log the actual attempted step, time, residual row,
nonlinear termination reason and worst-cell state; completed tracked intervals log the
accepted step range even when no rejection occurs. Both records are written at `DEBUG` on
the `neqsim.process.equipment.pipeline.twophasepipe.numerics.TwoFluidUnsplitIntegrator`
logger, so an operational run stays quiet; the rejection count remains available from
`TwoFluidMassBalanceReport.getRejectedAttempts()`. A Euclidean residual merit fallback was evaluated on
30 November 2026 and removed after hosted runs 46336074336 failed both sustained matrices.
At 180 s the rejection counts changed from 9/7/7 to 10/7/7; at 600 s they remained 12/7/11.
The 600 s final gas inventories remained 2.220534, 2.719920 and 3.114816 g. The original
maximum-residual, active-set, conservation, iteration and subdivision gates still apply.

A local replay of the two 16-cell realizations on 30 November 2026 (head `20da1b8e`, 180 s,
reproducing the hosted 2.220534 and 2.719920 g) shows what that gas-inventory comparison
measures. No tracked slug remains at the endpoint and the pipe is liquid-filled: gas holdup
is 0.5–0.9% with the 0.1 s step and 0.6–1.2% with the 0.05 s step. Riser cells 10–15 at
0.1 s, and the outlet cell at 0.05 s, each hold 4.9524e-5 kg/m of gas. That equals, to five
digits, the admitted gas flow of 4.9524 g/s divided by the 100 m/s legacy gas-velocity guard
of trial primitive recovery (`TwoFluidSection.LEGACY_MAXIMUM_GAS_VELOCITY`). The stored
gas-liquid slip in those riser cells is 2.3 m/s at 0.1 s and 4.4 m/s at 0.05 s, a ratio of
1.9 for a halved step. With friction split from the transport operator, the transport stage
carries trace gas through a liquid-filled riser without drag until the guard limits it, and
the following frozen friction step leaves a step-dependent stored velocity. The endpoint gas
inventory is therefore set by the guard and by how many cells reach it, not by a drag
balance. This is consistent with the Newton globalization, line-search and trial-holdup
candidates leaving it unchanged; closing the 15% comparison needs a change to how friction
is owned for trace gas, qualified on the unchanged matrices.

Three local variants on 30 November 2026 bound that change. They used head `0dcff51b` merged
with `master` at `4e47de5e` and one-second published intervals, so their local nonlinear
tolerance differs from the single-interval gate. The hosted 180 s log of `0dcff51b` first
confirms the link to the rejections: in 18 of its 23 rejected attempts the magnitude of the
candidate gas velocity is at least 90 m/s.

| Friction owner | Fixture | Gas inventory (g), 16 / 0.1 s, 16 / 0.05 s, 24 / 0.05 s | Rejections |
| --- | --- | --- | --- |
| Split from transport (committed) | Tracked, 180 s hosted | 2.2205, 2.7199, 3.1148 | 9, 7, 7 |
| Newton residual, pressure-interpolated route | Untracked, 180 s | 6.2178, 6.2454, 6.8970 | 1, 2, 0 |
| Newton residual for uncovered cells only | Tracked, 120 s | 6.2655, 13.7448, 18.5772 | 9, 0, 7 |
| Newton residual for all cells | Tracked, 60 s | 6.2655, stalled at 1.50 s, stalled at 2.10 s | 11, –, – |

The existing pressure-interpolated route without tracking keeps friction inside the Newton
residual. Its inventories differ by 0.4% for the halved step and 10.9% for the refined mesh,
which supports the split owner as the cause of the step dependence. The same ownership does
not transfer to the tracked fixture without pressure interpolation. With only uncovered-cell
friction in the residual, the coarse-step endpoint keeps slug flow in the riser while both
0.05 s endpoints switch to bubble flow, so regime selection sets the inventory. Adding the
tracked body and film forces to the residual stalls both 0.05 s realizations in riser slug
cells with falling liquid. In every variant, including the committed operator, liquid enters
through the pressure outlet during the first 6–8 s, because the fixture's outlet reservoir is
the two-phase feed. In the committed 16-cell / 0.1 s case that inflow reaches 11.8 kg in one
second against 1.95 kg/s fed. The endpoint is a liquid-filled pipe at steady flow, not a
severe-slugging cycle. None of these variants is on the branch.

With both changes enabled and the consistent outlet flux above, all six explicit five-second
riser preparations still reject their complete local prefixes:

| Geometry | Cells / maximum step (s) | Last local time (s) | Prepared steps | Rejections |
| --- | --- | ---: | ---: | ---: |
| Historical | 16 / 0.1 | 1.2 | 24 | 21 |
| Historical | 16 / 0.05 | 1.4533203125 | 33 | 11 |
| Historical | 24 / 0.05 | 0.95 | 22 | 12 |
| Explicit faces | 16 / 0.1 | 1.303125 | 23 | 18 |
| Explicit faces | 16 / 0.05 | 1.88125 | 61 | 31 |
| Explicit faces | 24 / 0.05 | 1.7359375 | 59 | 30 |

The historical 16/0.1 and 24/0.05 cases and explicit-face 16/0.05 case reach the Newton
iteration limit; the others fail line search.
Horizontal annular/dispersed-bubble and flow-reversal closure changes now obstruct continuation.
Legacy trial velocity guards also remain. The original nine historical/correct-face gates are
retained separately; no 180/600 s continuation or severe-slugging qualification is claimed.

With the current Jacobian and the film constraint disabled, the original nine gates also fail.
Their last local times are below; the current derivative treatment changes some subdivision
paths relative to the explicitly dated `477964b5` measurements above.

| Geometry | Method / pressure interpolation | 16 cells / 0.1 s | 16 cells / 0.05 s | 24 cells / 0.05 s |
| --- | --- | ---: | ---: | ---: |
| Historical | Midpoint / off | 0.806640625 | 0.80625 | 0.634375 |
| Historical | Backward Euler / on | 0.66328125 | 0.68828125 | 0.8 |
| Explicit faces | Backward Euler / on | 1.1 | 1.2 | 0.580078125 |

A replay of the historical 16-cell backward-Euler case isolates a countercurrent
annular/slug closure discontinuity at local `0.66328125 s`. In zero-based cell 9, gas
superficial velocity changes from `8.998487` to `8.998310 m/s` while liquid superficial
velocity remains near `-2.46937 m/s`. The regime changes from annular to slug and the
interfacial force changes from approximately `27.02` to `10.81 N/m`. At the final rejected
`0.000390625 s` step, the scaled residual is `0.00167423`, compared with the unchanged
`1e-9` nonlinear gate. Smaller Jacobian probes agree with local directional derivatives;
the Newton direction crosses the discontinuous closure. The outlet repair does not resolve
this separate operator limitation. A consistent countercurrent transition closure and its
numerical/physical validation are required before promoting these fifteen five-second gates
or advancing the unsplit 180/600 s qualification sequence. No phase velocities in this replay
reach the legacy velocity caps; removing those caps would not address this particular failure.

`setBlendInclinedAnnularSlugTransitions(true)` is the opt-in continuation of that finding. It
retains the gas-lift criterion and, when selected separately, the `0.24` film-bridging criterion
as transition centres. Linear dimensionless bands blend the existing annular and slug integrated
wall, interface and entrainment closures; outside both bands the original pure closure is recovered.
The default inclined map is unchanged. This is a numerical regularisation of the existing criteria,
not a new countercurrent correlation or physical qualification.

On the historical backward-Euler/pressure-interpolated five-second gate, the blend moves the
16-cell/0.1 s and 16-cell/0.05 s stopping times from `0.66328125` and `0.68828125 s` to
`1.451171875` and `1.6712890625 s`. The 24-cell/0.05 s case moves from `0.8` to `0.95 s`.
All three still fail line search at the unchanged `1e-9` nonlinear tolerance, so no five-second,
180-second or 600-second qualification is claimed. The six film-constrained historical/face-terrain
cases are unchanged, which proves that their earlier blockers occur before this particular thin-film
gas-lift transition. The next diagnostic must isolate the later active closure or constitutive-domain
crossing instead of widening the band or weakening the solver gate.

```bash
./mvnw -q -Dtest=TwoFluidPipeTransactionalTest,TwoFluidPipeUnsplitRunTest,TwoFluidUnsplitPublicationTest,FlowRegimeInclinedFilmBridgingTest,UnsplitTraceJacobianTest,TwoFluidInclinedFilmTengesdalPreparationTest test
# Explicit additional film-bridging five-second gates; currently fail:
./mvnw -q -Dtest=TwoFluidInclinedFilmTengesdalPreparationTest -DexcludedTestGroups= -Dneqsim.unsplit.tengesdal.film-bridging.qualification=true test
```

At revision `1f65f683`, CI exposed a legacy coupled-pressure instability after the corrected bubble-domain
check. The unchanged five-second shared-closure tests passed with the pre-domain-guard detector
and fail with the corrected detector against otherwise identical hydrodynamics. Failed states
show alternating riser pressure and velocities at legacy caps; the old negative inferred bubble
void fraction had selected strong bubble drag there. Restoring that invalid branch or weakening
the tests would conceal the problem.

The coupled-predictor repair uses centered face pressure for **every** method with coupled
pressure/momentum enabled, including Euler and all Runge-Kutta methods. Previously only the
IMEX method selected this existing pressure split. The other methods also added the
gas-velocity-dependent AUSM pressure term to the common phase-pressure force. In the reproduced
countercurrent riser this produced growing alternating pressures before reaching a pressure
bound. The coupled correction already supplies the acoustic pressure response and collocated
pressure coupling. Mass and energy advection retain their existing AUSM fluxes.

`AUSMImplicitPressureSplitTest` checks constant-pressure traction with alternating phase
velocities through all five pipe integration methods and checks restoration when coupled
correction is disabled. Before the repair, the four non-IMEX methods returned 206248.842689 Pa
for a uniform 200000 Pa field; all five now return the specified pressure. All five
`CoupledPressureMomentumTengesdalProgressTest` methods pass, including the unchanged
five-second shared-closure and implicit-subcell-force tests with zero rejected substeps.
The pressure/volume tolerances, iteration budgets, bubble-domain guard and experimental
acceptance criteria remain unchanged. This repair does not alter the unsplit preparation operator
or turn its separate failing qualification cases into accepted trajectories.

The complete-transaction, unsplit-execution, film-eligibility and Jacobian update at `1f65f683` passed
**422 focused tests across 62 classes**: 418 fast tests and four separately selected slow
component/phase/thermal/reference tests. This includes the existing seeded SRK-CPA four-way
coupling with and without complete-pipe transactions and the 30/60-cell steady three-phase
gate. At that revision, fifteen riser and one coarse-gas five-second qualification cases failed
separately and were not part of the passing total. The later outlet-consistency repair passes
the coarse-gas case and promotes it to ordinary CI; the fifteen riser gates still fail as
reported above. The subsequent coupled-predictor repair is separate evidence; focused
regression success is not a full-suite or general-flow qualification claim.

#### Conservative passive-friction ownership in unsplit preparation

The transactional unsplit integrator now removes wall, gas/liquid and oil/water
friction from the nonlinear transport residual and advances the existing
implicit conservative friction source exactly once after a transport candidate
converges. The source step preserves every phase mass and total energy, cannot
increase phase kinetic energy, and returns its exact gas/oil/water momentum
impulse per pipe length through
`PreparedStep.getConservativeFrictionImpulsePerLength()`. `PreparedInterval`
sums the same accepted impulses without including rejected trials. The impulse
is also converted to an equivalent conservative rate in the independently
verified step and interval ledgers; shared equation configuration and published
diagnostics are restored after every trial.

This first-order source ownership is automatic for unsplit preparation when
transient pressure interpolation is off. The pressure-interpolated route retains
its existing unsplit friction ownership: combining the two changes moved or
worsened its exact trace-phase/donor event, so that combination is deliberately
split until a conservative pressure-face phase-presence formulation is
qualified. No phase mass is clipped, no donor is smeared, and no nonlinear or
conservation tolerance is changed.

On current master `baf00059f4453eb82a84ead56fa00aacf9783996`, the unchanged
five-second Tengesdal matrix was first reproduced. With this source ownership,
all three midpoint/no-interpolation lanes (16 cells / 0.1 s, 16 / 0.05 s and
24 / 0.05 s maximum step) complete the full five seconds. All six ordinary
0.1 s handoffs also pass. The three backward-Euler/pressure-interpolated lanes
remain negative evidence at the unchanged gates: 16 / 0.1 s stops at 1.4000 s
by line-search failure, 16 / 0.05 s at 1.8125 s by the iteration limit, and
24 / 0.05 s at 0.9750 s by line-search failure. Their attempted terminal steps
are 0.000390625, 0.0001953125 and 0.0001953125 s. Thus the matrix improves from
zero to three of six five-second lanes, but it does not pass as a whole and does
not authorize the 180/600 s sequence, physical restart, severe slugging or
hydraulic pigging.

In tracked backward-Euler preparation without pressure interpolation, the accepted
marker geometry determines which cell owns each friction impulse. Covered cells
retain the body/film update. In uncovered cells with at most one mobile liquid,
the transport solve applies the frozen wall and interfacial friction matrix to
the momentum predictor. Uncovered cells containing both oil and water retain
the native oil/water slip update. The accepted ledger records each impulse once.

The reconstruction limits body and film velocity contrast while preserving mean
momentum. If primitive recovery has clipped a phase velocity, the reconstruction
retains the mean cell when that primitive cannot represent the transported
momentum. Detached trials that recover the full velocity can still reconstruct
the subcells. The energy limit uses the available sensible heat and verifies both
recovered temperatures. Near a stalled backward-Euler root, the solver checks
neighboring floating-point values in the stencil of the largest residual.
It evaluates those candidates against the same nonlinear and conservation
criteria as the ordinary Newton iterations.

#### Conservative signed-donor AUSM transport at flow reversal

The remaining pressure-interpolated failure was reproduced on unmodified master
at 1.4015625 s in the coarse lane. The limiting cell was downward-inclined and
stratified: gas was countercurrent while the oil velocity approached zero, and
Newton stopped in the oil-momentum equation as the face donor changed sign.

The opt-in `setSignedDonorTransportEnabled(true)` path retains the two smooth
AUSM Mach contributions as independent conservative streams:

\[
\dot m_f^+ = a_f M^+(M_L)\alpha_L\rho_L A_f,\qquad
\dot m_f^- = -a_f M^-(M_R)\alpha_R\rho_R A_f,
\]

with signed transport `m+ - m-`. Advective momentum and enthalpy use the same
left and right donors. Pressure traction remains separate, and the existing
pressure-interpolation velocity is added as its own signed donor stream. This
removes the discrete donor replacement without clipping mass, adding a phase
floor, smearing a donor, changing a closure coefficient, or relaxing the
`1e-9` nonlinear and `1e-8` independent conservation gates. Legacy AUSM
transport remains the default.

Analytical tests verify both donor contributions, mass/momentum/enthalpy
identities, exact absent-phase zero transport, and continuity across zero net
Mach. With the option enabled only in the backward-Euler/pressure-interpolated
fixture, the unchanged three-lane 5 s matrix passes at 16 cells / 0.1 s,
16 / 0.05 s and 24 / 0.05 s. The unchanged midpoint/no-interpolation matrix also
passes. This closes the prerequisite five-second numerical gate; it is not
180/600 s Tengesdal experimental qualification and does not establish physical
restart, slug-load accuracy, or hydraulic pigging.

### Standing benchmark acceptance metrics

Use `TwoFluidBenchmarkMetrics` to compare a rate sweep, a section profile, mesh realizations, and
a settled transient with the same definitions in every benchmark:

```java
double exponent = TwoFluidBenchmarkMetrics.fitRateExponent(rates, pressureDrops);
double terrainLocalization =
    TwoFluidBenchmarkMetrics.maximumToMedianRatio(liquidHoldupProfile);
double meshSpread =
    TwoFluidBenchmarkMetrics.relativeMeshSpread(coarseResult, refinedResult);
TwoFluidBenchmarkMetrics.LimitCycleMetrics cycle =
    TwoFluidBenchmarkMetrics.analyzeLimitCycle(times, pressure, settledWindowStart);
```

The limit-cycle result reports period, P10, median, P90, P10-P90 band, sample window, and completed
median-upcrossing cycle count. A large startup peak followed by a flat trace reports zero completed
cycles, so it cannot pass as a sustained oscillation.

The active short Tengesdal characterization runs for 180 s and requires one complete liquid-rate
cycle interval in its 160 s window after the 20 s warm-up. The previous 80 s window could miss two
consecutive troughs of the previously recorded approximately 67 s model cycle, depending on trajectory phase.
The longer window covers more than two such periods without changing the cycle detector or any
acceptance tolerance. The disabled 600 s qualification requires at least two completed cycles and retains the
published experimental source plus the phase-mass, nonlinear-quality, steady-hold-up, amplitude,
period, and inventory gates.

The 180 s Java 17 regression run reported 27.7–36.8 kPa pressure swings and 1–10 completed
liquid-cycle intervals across the mesh/outer-step/perturbation ensemble; detected periods were
15.1–28.4 s and the nonlinear correction limiter remained active. All seven active diagnostic
checks passed, but these trajectories do not meet the separate experimental qualification.

A fresh OLGA 2025.1 execution for the same geometry reached normal stop and reported a 34.9234 kPa
pressure amplitude and 21.7100 s liquid-trough period (21.7364 s from pressure), compared with the
approximately 98 ± 5 kPa and 38 ± 2 s Figure 5-6 digitizations. That one-point run is 64.36% low in
amplitude and 42.87% short in period, so it is a parseable comparator but not a qualified benchmark
reproduction. These values are comparison evidence, not embedded commercial correlations. A
NeqSim/OLGA comparison must record exported time series and evaluate both with the same settled
window and metrics; it must not compare one startup peak or tune a closure to one trajectory.

### Adaptive Timestepping

Adaptive timestepping provides robustness for challenging geometries. Enable via
`setEnableAdaptiveTimestepping(true)`.

Algorithm per macro-step:
1. **CFL recompute** from current velocities (not fixed at initialization)
2. **Pre-check**: reject if NaN or negative mass detected; rollback state, halve `dtFactor`
3. **Post-check**: reject if pressure exceeds its ceiling or a recovered velocity exceeds 300 m/s
4. **Velocity-limiter check**: on the legacy primitive-recovery path, reject if the candidate would clip a phase that holds at
   least 5 % of its cell mass (gas at 100 m/s, oil or water at 50 m/s); see below
5. **Recovery**: after each stable step, `dtFactor` grows by x1.05 back toward 1.0
6. **Floor**: `dtFactor` cannot go below 0.01 to prevent stalling

#### Clipped velocities and well shut-in

`TwoFluidSection` bounds recovered velocities to 100 m/s for gas and 50 m/s for oil and water. Those bounds lie below the
post-check limit, so before the velocity-limiter check an unstable substep was clipped and accepted. In a shut-in
5.4 km flowline and riser with a fixed 56.4 bara outlet, a draining film in the top riser cell reached the oil bound,
the gas then reached the gas bound, and the top cells blew down from 56 to 6 bara through the outlet while the well
was closed. The run completed and reported those values.

The check now rejects such a substep and retries it with a smaller step. Phases holding less than 5 % of the cell
mass keep the historical clipping, which trace phases rely on. When no step is stable the call stops with an
`IllegalStateException` whose last rejection names the cell, phase and velocity. Cases that never clip are unchanged
bit for bit. `getTransientVelocityLimiterRejectionCount()` reports the retries since the last `run()`.

Conservative energy recovery reconstructs the endpoint velocity of each occupied phase from its
momentum divided by its mass. The legacy velocity bounds apply only to the intermediate primitive
state on this path. In the rich-gas pressure ramp from 150 to 10 bara, the accepted outlet gas
velocity can exceed 100 m/s while the component and energy balances close.

At zero prescribed inlet rate, the boundary face takes its phase properties from the adjacent
pipe cell and sets every phase velocity to zero. A closed choke can therefore deliver an empty
stream without supplying a composition or mass-specific enthalpy. Liquid and gas already in the
line can still leave through an open outlet.

#### Coupled hydraulic transport for shut-in and restart

For a flowline where a disappearing film or a liquid column reverses direction, the following
settings select the material-wave Rusanov predictor and implicit acoustic face traction on the
existing `TwoFluidPipe`. Configure the pipe geometry, inlet and outlet pressure before calling
`run()`. A finite-volume cell can carry gas, oil, water or any subset of these phases.

```java
pipe.setEnableCoupledPressureMomentum(true);
pipe.setEnableWaterOilSlip(true);
pipe.setEnableInterfacialPressure(true);
pipe.setEnableAdaptiveTimestepping(true);
pipe.setTimeIntegrationMethod(TimeIntegrator.Method.EULER);
pipe.setMaterialWaveRusanovEnabled(true);
pipe.run();
pipe.runTransient(0.5, UUID.randomUUID());
```

At each internal face, the transport speed for phase $k$ is the larger of the two occupied
donors' absolute phase velocities. Opposing flows carry their own phase mass, momentum and
enthalpy. A stationary density or holdup jump transports zero mass. The pressure correction
handles compression. The velocity-jump part of the acoustic traction uses the two phase line
impedances $Z=m'_k c_k$ (kg/s), with $m'_k$ the phase mass per unit length. Its face coefficient is
$Z_L Z_R/(Z_L+Z_R)$ where both cells contain the phase, and zero otherwise. A backward Euler
tridiagonal solve exchanges equal and opposite impulses between adjacent cells. The associated
face work conserves integrated total energy. This first-order numerical dissipation depends on
cell size and can attenuate sharp transients.

The acoustic Rusanov operator remains available through `setRusanovInternalFluxEnabled(true)`.
Either selector switches the active flux. Setting either to `false` restores AUSM+. The two-donor
routes require independent oil and water faces. Reconstructed slug faces and the unsplit
complementarity solver have separate transport contracts.

The shut-in regression uses a 5.4 km line with a 305 m final rise and a 56.401 bara outlet.
Feed drops from 20 kg/s to zero at 20 s and returns to 20 kg/s at 190 s. The test runs through
300 s on 60 and 120 nonuniform cells, checking gas, oil and water balances at each requested
step. The short horizontal-line regression checks all seven nonempty combinations of gas, oil
and water. These are numerical robustness checks. Experimental slug frequency and amplitude,
thermal phase change and high-Mach shocks require separate qualification. The default AUSM+
route can still reach its velocity limiter after a long shut-in.

### Run time and where it goes

A `TwoFluidPipe` run spends its time in two places: the nonlinear closure solves of every cell
(equilibrium stratified level, stratified holdup, slug-unit film balance) and the equilibrium
flashes that refresh phase properties. The closure solves are organised so that no cell solves
the same balance twice from the same state:

- **Pressure march.** With explicit cell-face terrain the march integrates between cell centres
  with the gradients of both neighbours. The gradient reads holdups, velocities, properties and
  regime weights but never the cell pressure, and the march writes pressures only, so each
  cell's gradient is evaluated once per march and held for its second use. The same holds for
  the steady pressure-momentum residual.
- **Repeated closure requests.** Flow-regime classification and its transition weights need the
  same equilibrium level, and the holdup closure needs the same slug-unit solution for the slug
  and annular shares of a blended cell. `FlowRegimeDetector` and `SlugUnitModel` keep their last
  solution and return it when every argument has the same bit pattern as before
  (`ExactArgumentMemo`). The stratified holdup, which the slug, stratified and annular shares
  all need, is solved once per cell inside the holdup closure. There is no tolerance: a reused
  value is the value the solver would have returned.
- **Slug-film balance.** The Haaland roughness power, the inclination sine and the
  stratified-to-annular geometry weight are evaluated once per unit instead of once per trial
  film holdup.
- **Circular-segment inversion.** `SlugUnitModel.centralAngle` starts from the reverted series of
  $\beta - \sin\beta = 2\pi\alpha$ and takes Halley steps inside a bracket. Below one radian
  the residual uses the Taylor series of $\beta - \sin\beta$; the direct difference loses up to
  two digits there, which left the previous Newton search unable to reach its stop (9 evaluations
  on average, 60 in the worst case, up to 54 units in the last place from the root). The
  iteration now needs at most 3 evaluations and returns the root within 4 units in the last
  place. The circular-segment geometry and the steady convergence tolerances are unchanged.

Measured 2026-11-22 on revision a2399c6 against the same revision with these four changes,
OpenJDK 21, one thread, median of repeated runs on new pipes after warm-up. All profile sums of
pressure, liquid holdup, temperature and phase velocities agree to the 13 digits printed in
every case, and the steady iteration counts are the same.

| Case | Before (s) | After (s) | Change |
|------|-----------:|----------:|-------:|
| Three-phase flowline and riser, 5.4 km, 8 in, 60 cells, steady `run()` | 1.60 | 1.23 | -23% |
| Same line, 120 cells, steady `run()` | 5.60 | 4.14 | -26% |
| Same line, 60 cells, `run()` then 60 x `runTransient(1.0, id)` | 24.2 | 13.6 | -44% |
| Gas-condensate line, 20 km, 16 in, 100 cells, undulating, steady `run()` | 4.00 | 3.73 | -7% |
| Same line, `run()` then 60 x `runTransient(2.0, id)` | 11.7 | 8.9 | -24% |

The transient intervals alone went from 22.5 to 11.9 s on the three-phase line and from 7.9 to
5.8 s on the gas-condensate line.

What remains is mostly thermodynamics. `TPflash` alone is now 48% of the three-phase transient
case, 57% of the three-phase steady solve and 69% of the gas-condensate steady solve, where the
equilibrium heat capacity and Joule-Thomson coefficient take three flashes per cell on the flash
cadence; cloning the reference fluid and initialising its properties for each flash add 10 to 15
points. That cost is set by the fluid model, the number of cells and how often properties are
refreshed: `setSteadyStateFlashInterval(int)` for `run()` (default 3 iterations) and
`setThermodynamicUpdateInterval(int)` for `runTransient` (default 10 substeps). On the
three-phase transient above, an interval of 20 took the 60 intervals from 12.6 to 9.2 s and moved
the inlet pressure after 60 s from 69.28 to 69.14 bara and the mean liquid holdup from 0.3801 to
0.3798; an interval of 40 took 7.9 s and gave 68.95 bara. A longer interval changes the result,
so compare it with the default on the case at hand before using it. `PipeBeggsAndBrills` is in
the same position: 88% of a run on the three-phase feed is its one flash per increment.

When changing closure code, keep these properties: a pressure march may hold gradients only
while nothing but pressures is written, and a remembered closure result must depend on its
arguments alone (or carry every model switch it reads in its arguments, as `SlugUnitModel`
does). `TwoFluidPipe` itself holds no reuse state in fields: the held gradients are local to one
march and the stratified holdup is local to one cell, which keeps the pipe's synchronised
transient path free of extra shared state.

Two test-classpath entry points reproduce the measurements. Launch each in a separate JVM with
its logger at INFO and check that the reported results do not move when only run time is being
worked on.

- `neqsim.process.equipment.pipeline.TwoFluidPipeThreePhaseFlowlineBenchmark` runs two warm-up
  and five timed fresh-pipe steady solves at 60 and 120 cells with the same flashed feed, and
  reports arrival pressure, phase holdups, phase flows and steady residuals.
- `neqsim.process.equipment.pipeline.TwoFluidPipeTransientFlowlineBenchmark` solves the 60-cell
  line and times 60 one-second transient intervals, one warm-up and three timed samples, and
  reports the pressure, liquid-holdup and gas-velocity profile sums.

### Steady-State Solver Tuning

The initial steady-state solve iterates between the hydraulic pressure/holdup sweep and thermodynamic flashes
until convergence. Four parameters control this:

| Parameter | Setter | Default | Description |
|-----------|--------|---------|-------------|
| Under-relaxation | `setSteadyStateUnderRelaxation(double)` | 0.5 | Update damping factor (0–1); lower = more damping, more stable |
| Flash interval | `setSteadyStateFlashInterval(int)` | 3 | Re-flash thermodynamics every N iterations; higher = faster but less accurate |
| Max iterations | `setSteadyStateMaxIterations(int)` | 0 = mesh-scaled | 0 uses `max(100, 20 x sections)`; the sweep moves information about one section per iteration, so a fixed budget silently truncates long, finely-discretised lines |
| Max wall-clock time | `setSteadyStateMaxWallClockTime(double)` | 300 s | Timeout for the SS solver; prevents runaway iterations |

```java
pipe.setSteadyStateUnderRelaxation(0.3);   // More conservative damping
pipe.setSteadyStateFlashInterval(5);       // Flash every 5th iteration
pipe.setSteadyStateMaxWallClockTime(60.0); // Allow 60 seconds
```

### Always check the steady-state outcome

`run()` does not throw when the steady state fails to settle, so the outcome has to be read back.
The legacy flags remain available, while `getSteadyStateConvergenceReport()` gives the termination
reason and the residual that controlled the solve. A profile is only trustworthy when the report
is converged:

| Query | Meaning when true |
|-------|-------------------|
| `isSteadyStateConverged()` | The sweep met the tolerance and the profile is a solution |
| `isSteadyStateWallClockLimited()` | The wall-clock guard stopped the sweep early |
| `isSteadyStatePressureFloorLimited()` | One or more sections rest on the internal 1 bara pressure floor |
| `getPressureFloorPosition()`, `getPressureFloorMessage()` | Where the line has no pressure left, and a text with flow, pressure and position |

The immutable report distinguishes `CONVERGED`, `ITERATION_LIMIT`, `WALL_CLOCK_LIMIT`, and
`PRESSURE_FLOOR_LIMIT` (or `NOT_RUN` before initialization). Its dimensionless residuals cover the
accumulated discrete pressure-momentum mismatch, maximum relative pressure update, absolute
total-liquid-holdup and water-holdup updates, maximum thermodynamic-property update, and relative
total-pressure-drop update. Every applicable value must be below `getTolerance()` for convergence.
The mandatory final flash and unrelaxed holdup/oil-water resweep are included in that decision; a
post-flash state that moves beyond tolerance is refined again instead of being returned under a
stale convergence flag.

Total source-free phase mass transport is an additional convergence condition.
`getMassFluxResidual()` reports the largest absolute difference between the section sum of gas,
oil and water mass flows and the inlet flow, normalized by `max(abs(inletMassFlow), 1e-12 kg/s)`.
It must be below `getMassFluxTolerance()` (1e-8), both during the final consistency sweep and after
the conservative-state rebuild. Nonfinite fluxes report an infinite residual. Legacy reports
constructed without mass diagnostics return `NaN` from these getters.

Steady velocities are calculated from phase continuity without clipping at 100 m/s for gas or
50 m/s for liquid. Clipping at those numerical limits caused the #3686 high-rate well to report
convergence with a 2.09% total mass-flux deficit. The transient boundary guards retain their
existing limits. This correction preserves mass; it does not provide critical-flow qualification.

```java
pipe.run();
SteadyStateConvergenceReport steady = pipe.getSteadyStateConvergenceReport();
if (!steady.isConverged()) {
  throw new IllegalStateException("Steady state stopped at "
      + steady.getTerminationReason() + "; liquid-split residual="
      + steady.getLiquidSplitResidual());
}
```

**Why the pressure floor matters.** The marching solver clamps every section at 1 bara so it stays
numerically alive when a line has no deliverability. A profile resting on that clamp is a fixed
point of the *clamp*, not of the momentum balance: the per-section change falls below tolerance and
the sweep would otherwise report success on a line that cannot physically deliver the requested
rate. `isSteadyStatePressureFloorLimited()` makes that case visible, and `isSteadyStateConverged()`
is withheld. `PipeBeggsAndBrills` throws `Outlet pressure is negative` on the same condition, so
both codes agree that such a case has no solution.

### Always check the transient outcome too

`runTransient(dt, id)` exposes invalid outcomes that can still satisfy a discrete balance. Coupled
non-convergence now throws if the requested interval cannot be completed; sticky diagnostics must
still be read after successful calls.

| Query | Meaning when true |
|-------|-------------------|
| `isTransientOutletBackflowClamped()` | A phase reversed at the outlet and its outflow is pinned at zero |
| `isTransientCoupledPressureMomentumFailureDetected()` | At least one coupled nonlinear correction was rejected |
| `isTransientCoupledPressureMomentumCorrectionLimited()` | At least one nonlinear pressure correction reached its limiter |
| `getTransientCoupledPressureMomentumRejectedSubsteps() > 0` | Coupled substeps were retried at a smaller adaptive factor |
| `getTransientVelocityLimiterRejectionCount() > 0` | Substeps were retried because a resolved phase reached its recovered-velocity bound |

```java
pipe.runTransient(dt, null);
if (pipe.isTransientOutletBackflowClamped()) {
  throw new IllegalStateException("Transient liquid inventory is running away");
}
if (pipe.isTransientCoupledPressureMomentumFailureDetected()
    || pipe.isTransientCoupledPressureMomentumCorrectionLimited()) {
  throw new IllegalStateException("Coupled transient requires diagnostic review");
}
```

Any trajectory with one of these diagnostic flags is invalid for engineering comparison or model
qualification until the event has been explained and accepted, even if its mass-balance residual,
pressure amplitude, period, or other headline metric appears acceptable. The diagnostics are sticky
for the transient run and must be checked after the full evaluated window.

**Why outlet backflow matters.** The outlet is transmissive: it can carry mass out but not in, so a
reversed phase velocity is clamped to zero. That is correct as a boundary condition and is also a
one-way trap. The phase momentum equations of the classical two-fluid system are ill-posed at high
liquid fraction and can develop sustained backflow, after which the outflow of that phase pins at
exactly 0 kg/s while the inlet keeps feeding the line and the inventory grows without bound. The
finite-volume balance still closes to machine precision throughout, so the balance alone cannot
detect the defect. Gas-dominated lines do not show it. Interfacial pressure alone is not a qualified
remedy. The combined implicit-interfacial, coupled-pressure/momentum, and signed-outlet route now
advances the short Tengesdal progress probe, but its sticky limiter and outlet-rate mismatch still
disqualify the trajectory.

### Direct electrical heating (DEH)

A uniform electrical heat input can be added to the energy equation, in steady state and in
transient runs, and it works with wall heat transfer switched off:

```java
pipe.setLength(73845.0);
pipe.setDirectElectricalHeatingPower(10.0e6);        // W, spread over the pipe length
// or, equivalently:
pipe.setDirectElectricalHeatingPowerPerMeter(135.4); // W/m
```

The power set here is what reaches the fluid, so cable and coating losses must already be deducted.
The same convention is used by `PipeBeggsAndBrills.setDirectElectricalHeatingPower(double)`, so the
two models can be compared like for like.

In steady state the segment solution decays toward the wall-loss/DEH **balance temperature**

$$T_\infty = T_{surf} + \frac{q}{U \pi D}$$

rather than toward the surface temperature. This is exact for a uniform source, so the profile
cannot overshoot the balance temperature — unlike explicit per-increment stepping, which does.



## Validation Status

### One-, two-, and three-phase regression contract

`TwoFluidPipeSteadyBoundaryThermodynamicsTest` requires independently flashed gas, oil and aqueous
densities to agree with each section's reported pressure and temperature. It also checks explicit
inlet/outlet pressures, unchanged feed state, a fixed-outlet gas profile reached from different
feed-pressure guesses, and a short unchanged-boundary gas transient with thermodynamic refresh.

`TwoFluidPipeDynamicPhaseEnvelopeRegressionTest` requires the following seven phase combinations
under both RK2 and IMEX pressure correction. Each fixture must first produce its stated physical
phases and converge without a pressure floor or wall-clock termination.

| Phase count | Present phases | Tests require |
|-------------|----------------|---------------|
| One | Gas | Oil and water remain exactly absent |
| One | Oil | No gas void or aqueous inventory is created |
| One | Water | No gas void or hydrocarbon-liquid inventory is created |
| Two | Gas + oil | Gas and oil inventories remain positive; water stays absent |
| Two | Gas + water | Gas and aqueous inventories remain positive; oil stays absent |
| Two | Oil + water | Both liquid inventories remain positive without creating a gas void |
| Three | Gas + oil + water | All three inventories remain positive and close their own balances |

For every row, the tests require continuous pressure and holdup across an infinitesimal
steady-to-transient handoff, followed separately by conservative response to a short 10% inlet-flow
increase. They check the accepted phase inlet masses, elapsed time, bounded holdups and phase mass
residuals. The stationary reference must also reproduce local equilibrium phase mass fluxes from
an independent flash and retain the final mass-weighted liquid specific enthalpy after oil/water
slip is applied. The compact mechanical cases disable phase transfer and thermal evolution and defer
transient thermodynamic refresh; they do not qualify residence-time settling, phase-change dynamics
or experimental accuracy. Test execution evidence must state the tested revision and results.

Combined oil/water specific enthalpy is mass weighted because its unit is J/kg:

$$h_L=\frac{m_Oh_O+m_Wh_W}{m_O+m_W}.$$

Here $m_O$ and $m_W$ are the oil and aqueous masses used to form the liquid thermodynamic state;
$h_O$ and $h_W$ are their specific enthalpies in J/kg. At initialization the corresponding phase
mass-flow weights give the same mixture property. Oil-only and water-only limits reduce to the
active phase enthalpy. Volume weighting would not conserve the combined liquid enthalpy.

These are consistency and conservation requirements. The long-horizon liquid-rich, severe-slugging
and free-water steady-state limitations elsewhere in this guide remain separate acceptance gates.

The corrective regression run covers a one-second 10% feed-rate step for every phase combination.
The separate, already disabled 1800 s liquid-rich fixed-point test was also executed explicitly:
inventory drift was **5.7570%**, above its unchanged **5%** limit. It remains unqualified; neither
the short phase matrix nor the corrected pressure-boundary initialization overrides that result.
Controlled metastable trace-phase tests freeze thermodynamic properties to isolate hydraulic
continuity. Separate public `run()` tests require equilibrium flashes to remove a dissolved trace
phase from every cell, including the inlet, without changing the feed object.

The annular slip closure now consistently uses $S=v_G/v_L$ and
$\alpha_L=S\lambda_L/[1+(S-1)\lambda_L]$, where $\lambda_L$ is the superficial liquid
volume fraction. Both the simple annular closure and the film-model slip lower bound use this
relation. The former inverse relation made the liquid faster when the specified gas slip exceeded
one; default minimum-slip enforcement could mask that error. `TwoFluidPipeAnnularSlipTest` checks
the recovered phase-velocity ratio with that independent bound disabled.

### Sustained thermodynamic and mechanical checks

`TwoFluidPipeSustainedThermodynamicRegressionTest` exercises 120 s with EOS refresh every substep,
heat transport and phase transfer enabled in the explicit component-transport mode. Gas, gas/oil
and gas/oil/water cases retain inventory within 0.1%, pressure within 0.01%, and temperature within
0.001 K under unchanged boundaries. Separate heating and cooling checks require evaporation and
condensation, and phase/component ledgers must close. The fixture uses positive-flow boundaries
and an unchanged component slate; it does not qualify reverse-boundary component transport.

Transient wall shear is integrated over each regime's own wall geometry before force blending.
Slug/churn shear already includes phase-volume weights, so a second perimeter partition must not
reduce the total force. Annular films and dispersed-liquid continuums wet the full pipe wall.
`TwoFluidWallForceConsistencyTest` checks the homogeneous limit, film perimeter and transition
force balance. This correction does not change the steady pressure-drop correlations.

`TwoFluidIllPosednessGrowthTest` seeds an alternating interior holdup perturbation in the conserved
phase masses, momenta and energy, preserving pressure, temperature and phase velocities. Its modal
amplitude is measured relative to an otherwise identical evolving control: a smooth startup
gradient also has a nonzero alternating sum and must not be mistaken for growth of a short wave.
The original 20/80-cell fixtures, duration and refinement inequalities are retained; both meshes
must also damp the seeded mode. This is a numerical regression for that flow regime.

The legacy IMEX pressure correction regularizes phase momenta but still transports phase mass explicitly.
It is not an unconditional multiphase acoustic solve. Wall and interphase drag remain explicit,
except for dispersed-bubble drag when its existing implicit source option is enabled, and wall/gas-liquid
friction in cells with an active conservative slug reconstruction and implicit subcell split. These
implicitly advanced forces are excluded from the explicit source estimate; oil-water shear remains included.
Timestep selection refreshes tracked-marker membership before evaluating source ownership, including
creation or removal of the final marker.
The IMEX timestep respects a local drag-relaxation Jacobian estimate, including separate oil/water
momentum response. This constrains the remaining explicit friction sources; it does not make a
mismatched steady and transient closure a fixed point. The estimate holds regime weights and
thermophysical properties fixed and does not guarantee nonlinear stability.

Euler and Runge-Kutta retain their acoustic/void-wave CFL selection, which does not bound every
explicit drag timescale. A stationary 1 mm bore containing 1 Pa s oil at 800 kg/m3 permits
0.003333 s acoustically over a 10 m cell, while the local wall-relaxation estimate with the same
CFL factor is 0.0000125 s. Applying the source bound globally in a review experiment caused three
of the five coupled Tengesdal progress cases to fail: the implicit-subcell case exhausted 50,000
attempts after advancing only 0.041457 s of a requested 0.1 s interval. The source estimate therefore
does not limit the step.

On the coupled pressure-momentum route it selects the friction treatment instead. When a substep is
longer than two relaxation times in any cell, explicit friction is unstable there. Wall, gas-liquid and
oil-water friction of that substep are then advanced by the implicit source step of the
conservative-energy route, with the same closures. Other substeps keep the explicit source and give the
same result as before. The implicit step refuses a wall closure that adds energy, for example in
counter-current slug flow; that substep is repeated with explicit friction. The choice is made once per substep, also for the Runge-Kutta methods, where the
implicit step is first order in time. Stiff bubble drag, subcell slug forces and conservative Lagrangian
slug tracking keep their own treatment, and so does the default route without pressure coupling.

`TwoFluidPipeStiffFrictionTest` covers low-rate lines with constant boundaries
([Colab issue 1052](https://github.com/EvenSol/NeqSim-Colab/issues/1052)). In a 3 km hilly line with
30 t/h of gas and condensate, a film that had almost drained away reached 435 m/s after 1096 s and
stopped the run. It now completes 1500 s. This is numerical stability only: the slugging in such a line
is not compared with measurements.

A vanishing laminar liquid film can
have an arbitrarily short drag-relaxation time, including at zero velocity. An implicit drag
treatment is needed to resolve this stiffness without an artificial phase-inventory or timestep
floor. The IMEX source limit may also become impractically small in such states; it is not a
general qualification of one-to-two or two-to-three-phase transitions.

The 5000 m liquid-rich default trajectory completes 1800 s with 5.7570% inventory drift;
the unchanged 5% fixed-point gate therefore remains disabled. Its sampled phase speeds remain
below 5.09 m/s and sampled total-mass residuals below $6\times10^{-11}$ kg. The coupled IMEX
variant completes 120 s with 5 s requested steps and 3.1510% inventory loss, without the previous
velocity runaway. Neither result qualifies the correlation-based steady state as a dynamic fixed point.

The remaining slug closure mismatch is mechanical: for the horizontal liquid-rich fixture, steady
initialization enforces $v_G/v_L=2$, while the current transient mixture-wall allocation gives both
phases the same wall pressure gradient per occupied area. With passive interphase drag, that local
stationary balance requires zero slip. At the middle steady cell, the gas and liquid balances demand
pressure gradients of approximately +389 and -436 Pa/m at the same state. Resolving this requires a
shared slug-unit force closure or a separately qualified mechanical steady solve. Replacing the
existing steady holdup by the transient no-slip root would substantially change its predictions.

### Evidence levels

Passing software tests establish numerical regressions, API behavior, and conservation. They do
not by themselves establish agreement with experiment. Current external evidence is:

- the public Tengesdal flow-map confusion matrix for the Taitel diagnostic;
- the public Tengesdal Test 3 pressure, production-cycle, period, and slug-length comparison;
- Beggs–Brill steady-profile comparisons, which are model-to-model checks rather than experiment.

Commercial transient multiphase simulators are **not** used as a reference. Their licence terms
generally prohibit publishing benchmark comparisons and prohibit using the software to develop the
science, technology or product content of similar software, so no NeqSim closure is tuned to such a
tool and no measured deviation against one is recorded here.

The public severe-slugging benchmark deliberately retains failed/limited metrics in its assertions
and documentation. In particular, the inlet-pressure amplitude, the cycle period and the
slug-length result all prevent a claim of fully quantitative severe-slugging validation.

### Steady-state behaviour on a long gas-condensate export line

Measured on a 73.8 km subsea gas-condensate export line (ID 0.355 m, U = 3 W/m2K, seabed 4 C,
200 bara inlet) as an internal consistency check on the solver. The rate exponent in
$\Delta P \sim \dot m^{\,n}$ rises from about 2.1 at low rate to about 3.1 at high rate, so the
density feedback along the line is reproduced rather than merely the level at one rate. Adding
10 MW of direct electrical heating raises the arrival temperature 17.4 K and the pressure drop
15.0 per cent. `PipeBeggsAndBrills` sits far above `TwoFluidPipe` on the same cases because its
two-phase friction multiplier is an extrapolation at this liquid loading. Results are
grid-converged, at default settings.

Remaining limitations:

- **Terrain response now comes from the momentum balance.** The annular film closure accepted an
  inclination argument but never used it - the film balance was `tau_i = tau_wL` with no gravity
  term - so in annular flow the holdup had no terrain dependence at all, and the terrain response
  was supplied instead by an empirical multiplier applied on top of the solved holdup. That
  multiplier compounded three proxies for one effect to a factor of order 100 and produced
  low-point holdup roughly five to nine times the solved value. The film balance now carries
  `tau_i = tau_wL + rhoL * g * sin(theta) * delta`, and the multiplier is gone. At 4 MSm3/d the
  maximum holdup moved from 0.222 to 0.022. The response
  scales with `sin(theta)` as it should: the same closure gives an 11-fold valley-to-crest holdup
  variation on a 5 km line undulating at 8.6 degrees.
- **The historical three-phase free-water case remains unqualified.** With 15 m3/hr of free water
  on the same line, the earlier solve was wall-clock limited after 4078 iterations at a 1200 s
  budget. Its pressure drop agreed with the 300 s run to 0.01 bar while the three-phase liquid
  split did not converge; `isSteadyStateConverged()` was correctly false. That 73.8 km case has
  not been rerun for the pressure-boundary and oil/water-split corrections described here. Compact
  regression coverage does not resolve this historical case or qualify its reported pressure drop.
- The reproducible 3 km, 10-degree uphill gas/oil/water fixture is annular with dispersed oil and
  water in every section, so it converges without oil-water slip and with closed phase volumes and
  mass flow on both 30 and 60 cells. Arrival pressure changes from 15.840032 bar to 15.694024 bar
  (0.922% relative), while mean liquid holdup changes from 0.228349 to 0.228033 (0.138%). Rerun
  2026-11-15 after the gas-agitated mixing change; the earlier slipping split held more water. This replay uses the calculated gas-oil tension of
  13.5265 mN/m, independently bound cloned fluids and the continuous film-bridging closure,
  replacing the earlier initialization-error fallback of 20 mN/m. These are numerical-refinement results for a synthetic
  regression fixture, not experimental qualification or evidence for the unavailable 73.8 km case.
- All observations are model-internal on one line.

### Implemented regression tests

#### Integration Tests (TwoFluidPipeIntegrationTest)
- `testVelocityDependentLiquidAccumulation` - Verifies holdup increases at low velocity
- `testMultilayerThermalModel` - U-value calculation and layer configuration
- `testCooldownTimeCalculation` - Hydrate cooldown time estimation (reference times: `MultilayerCooldownTimeTest`)
- `testBareVsInsulatedPipeThermal` - Comparison of thermal configurations

#### Validation Tests (TwoFluidPipeValidationTest)

**Beggs-Brill Correlation Comparison:**
- `testHorizontalPipeHoldupVsBeggsBrill` - Compares TwoFluidPipe with PipeBeggsAndBrills holdup
- `testUphillPipeHoldup` - Validates increased holdup due to gravity in uphill flow
- `testPressureDropComparison` - Compares pressure drop predictions between models

**Pipeline Scenario Validation:**
- `testHorizontalGasCondensateScenario` - 2km horizontal pipe, gas-condensate, 6-inch
- `testUphillRiserAccumulationScenario` - 500m vertical riser, riser-base accumulation
- `testTerrainTrackingLowPointAccumulation` - V-shaped terrain with 30m dip
- `testVelocityEffectOnHoldup` - High vs low velocity holdup comparison

**Terrain-Induced Slugging Patterns:**
- `testSevereSlugConditions` - Flowline-riser topology extraction smoke test; not a published dynamic validation case
- `testHillyTerrainMultipleLowPoints` - Sinusoidal terrain ±20m, 3 low points
- `testDownhillDrainage` - 50m downhill slope, liquid drainage validation

The exact suite size changes as the model evolves. Use the Maven/JUnit result for the tested commit
rather than a hard-coded historical count.

## References

1. Bendiksen, K.H., Maines, D., Moe, R., & Nuland, S. (1991). "The Dynamic Two-Fluid Model OLGA: Theory and Application." SPE Production Engineering, 6(02), 171-180.

2. Taitel, Y., & Dukler, A.E. (1976). "A model for predicting flow regime transitions in horizontal and near horizontal gas-liquid flow." AIChE Journal, 22(1), 47-55.

3. Pots, B.F.M., Bromilow, I.G., & Konijn, M.J.W.F. (1987). "Severe Slug Flow in Offshore Flowline/Riser Systems." SPE Production Engineering, 2(04), 319-324.

4. Turner, R.G., Hubbard, M.G., & Dukler, A.E. (1969). "Analysis and Prediction of Minimum Flow Rate for the Continuous Removal of Liquids from Gas Wells." Journal of Petroleum Technology, 21(11), 1475-1482.

5. Bai, Y., & Bai, Q. (2010). "Subsea Pipelines and Risers." Elsevier. Chapter on Thermal Design.

6. Beggs, H.D. & Brill, J.P. (1973). "A Study of Two-Phase Flow in Inclined Pipes." Journal of Petroleum Technology, SPE-4007-PA.


## Opt-in shared slug force balance

`TwoFluidPipe.setSharedSlugForceBalanceEnabled(true)` selects a reduced mechanical slug
closure shared by steady holdup, steady pressure loss and transient wall forces. The legacy
correlation model remains the default. Configure the physical pressure treatment explicitly
before the steady solve:

```java
pipe.setSharedSlugForceBalanceEnabled(true);
pipe.setEnableInterfacialPressure(true);
pipe.setEnableCoupledPressureMomentum(true);
pipe.run();
```

These calls are exercised by `TwoFluidPipeSharedSlugForceBalanceTest`. Transient execution
rejects the shared closure with either pressure option disabled, before advancing time.
The legacy pressure march and its uncancelled phase-area pressure term do not supply the
same mechanical problem as this closure.

`SlugForceBalance` assigns slug wall resistance to the wall-wetting liquid. It evaluates the
existing mixture friction law at the liquid velocity, so wall work remains dissipative during
liquid fallback. The existing passive interphase drag is retained. The steady solver finds
holdup by equating the gas and liquid required pressure gradients, while preserving both
superficial phase fluxes. The total pressure gradient comes from the sum of those same
balances. No-slip projection, stored residual subtraction, drag-offset forcing or pressure
amplitude fitting is used. Minimum-slip and empirical terrain holdup overrides are bypassed
where the shared slug force balance supplies the equilibrium; an unbracketed root fails
explicitly. Existing non-slug closures are used in force-weighted transitions, and pure churn
retains its original closure.

This is a **reduced liquid-wetted closure**, not a resolved slug body/film unit-cell model.
The dispersed-bubble interphase approximation is still evaluated on bulk velocities. The
mode changes the equilibrium holdup and pressure drop in slug sections, so it is opt-in and
must not be described as preserving legacy slug steady predictions. Three-phase separated
liquid slip and experimental severe slugging are not qualified by the horizontal gas/oil null.

On the 5 km, 0.30 m, 50 kg/s, 40-cell liquid-rich null fixture, the shared closure with physical
coupled pressure completed 1800 s with **1.323207% total mass inventory drift**, below the
new 2% target. The maximum relative total mass residual was **7.37e-16**. This compares
inventory with the mode's own steady state. It is separate from the default legacy result
of 5.757%, and does not imply that pressure coupling alone accounts for the improvement.
The original disabled 5% legacy null test and experimental severe-slugging targets remain
unchanged. Detailed refinement and regression evidence is recorded with the PR continuation.


Additional qualification on the same implementation:

| Configuration | 1800 s mass inventory drift | Maximum relative total mass residual |
|---|---:|---:|
| Shared closure, 40 cells, 5 s outer step, CFL 0.5 | 1.323207% | 7.37e-16 |
| Shared closure, 80 cells, 2.5 s outer step, CFL 0.25 | 1.357668% | 1.11e-15 |
| Legacy closure control, 40 cells, identical physical pressure options | 33.954991% | 7.70e-16 |

Both shared runs completed without outlet-backflow clamping, pressure-correction limiting or
rejected coupled substeps. Their initial total inventories were approximately 72,426 kg,
versus 90,248 kg for the legacy-closure control. Their midpoint steady holdups were 0.26946
versus 0.35370. Thus the mode's null improvement does **not** preserve the old steady slug
inventory; the original empirical steady model remains available unchanged by default.

The refined run exposed a roundoff-only completion failure after 65 s: repeated subtraction
left a roughly 6e-15 s tail that could not advance the simulation clock. Accepted elapsed
time is now accumulated with compensated summation, and the remaining interval is derived
from that same value. Completion tolerances, CFL limits and genuine clock-stall checks are
unchanged. A 70 s refined regression protects this fix.

A temporary explicit invocation of the existing 600 s Tengesdal qualification, selecting the
shared mode without changing its fixture or acceptance assertions, produced **53.202 kPa**
pressure amplitude and **seven** settled liquid-production cycles with a **65.614 s** period.
It still failed the 68.6–127.4 kPa amplitude band, 26.6–49.4 s period band, historical steady
holdup regression (0.332841 versus 0.342 ±1%), and inactive-pressure-limiter requirement.
There were no rejected substeps; the largest captured phase mass residual was 1.54e-15,
but the conservation assertions following the failed assertion group were not reached.
The mean settled flowline holdup remained 0.95. These are diagnostic improvements over the
previous reported trajectory, not experimental validation. No benchmark threshold or
fixture property was adjusted. The pre-existing default uphill-holdup regression also
remains open (0.0217 uphill versus 0.0326 horizontal).


### Conservative terrain-accumulation observation

During transient slug tracking, `TwoFluidPipe` now always calls
`LiquidAccumulationTracker.observeConservativeAccumulation(TwoFluidSection[], double)`.
This applies to every enabled tracking mode and does not require the shared slug-force option.
The finite-volume cells own liquid inventory and momentum; terrain tracking observes that
accepted state and identifies possible slug markers.

For each accumulation zone, the observed liquid volume is

$$V_{L,\mathrm{zone}}=\sum_{i\in\mathrm{zone}}\Delta x_i\left(\frac{m'_{O,i}}{\rho_{O,i}}+\frac{m'_{W,i}}{\rho_{W,i}}\right)$$

where $m'_O$ and $m'_W$ are the conserved oil and water mass per unit length (kg/m),
$\rho_O$ and $\rho_W$ are phase densities (kg/m³), and $\Delta x$ is cell length (m).
Absent phases contribute zero. These are occupied phase volumes from conserved inventory,
not normalized primitive holdups or a second empirical pool of liquid.

The observer writes no flow state: it neither raises holdup nor damps velocity, and it does
not rebuild conserved mass from modified primitives. Repeating an observation of unchanged
cells cannot grow inventory; real Eulerian drainage decreases the observed volume. Emitting
a terrain-slug marker leaves the measured zone volume unchanged. Marker geometry and
statistics do not constitute an additional transported inventory; conservative Lagrangian
coupling continues to act through the finite-volume fluxes.

The legacy `updateAccumulation(PipeSection[], double)` empirical path remains available to
`TransientPipe`. Its behavior is separate from the conservative `TwoFluidPipe` observer.
This repair removes a source of disagreement between reported holdup and transported mass;
it does not by itself qualify severe-slug pressure amplitude, period, blowout/fallback cycles,
or pressure-limiter behavior. The unchanged 600 s inlet-pressure qualification remains open.


#### Observation repair validation

The unchanged 600 s, 16-cell, 0.1 s shared-slug Test 3 fixture was rerun after replacing
post-step accumulation overlays with conservative observation. The initial profiles match
the preceding `ce7852183` run exactly; case inputs and experimental acceptance thresholds
are unchanged.

| Quantity | Before observation repair | After observation repair | Interpretation |
|---|---:|---:|---|
| Maximum primitive/mass-derived liquid-holdup mismatch | 0.641481 | 9.83e-8 | Remaining difference matches the solver's occupied-volume tolerance |
| Mean reported flowline-probe holdup | 0.950000 | 0.338075 | Now agrees with conserved phase inventory |
| Inlet-probe pressure amplitude | 53.202 kPa | 51.315 kPa | Still below 68.6–127.4 kPa |
| Mean liquid-production trough interval | 65.614 s | 34.727 s | Scalar period gate now passes 26.6–49.4 s |
| Completed trough intervals | 7 | 15 | Intervals remain irregular: 11.6–85.7 s after repair |
| First cumulative pressure-limiter flag | 1.0 s | 0.8 s | No-limiter gate still fails |
| Mean conservative riser holdup | 0.982738 | 0.982796 | Riser drainage remains unqualified |

The new trajectory completes 600 s without outlet backflow clamps or rejected substeps.
Maximum gas/liquid/total relative mass residuals are 1.56e-15/8.38e-16/8.76e-16.
The unchanged initial-holdup, pressure-amplitude and no-limiter gates still fail; the
mean-period pass does not establish a regular experimental limit cycle. The tracker bug
is fixed, while severe-slugging qualification remains open.

Conservative observation uses the same unset-phase-density fallbacks as section primitive
recovery. Read live zone diagnostics through `getAccumulationZones()`; the legacy per-section
`getAccumulatedLiquidVolume()` overlay field is not refreshed by this observer. Zone volumes
can overlap and must not be summed as unique pipe inventory; use the phase mass-balance
report for that purpose.


The 1800 s liquid-rich null checks remain unchanged at 1.323207% inventory drift on
40 cells and 1.357668% on 80 cells, both within the 2% target and without pressure limiting,
outlet backflow clamping or rejected substeps. Selected tracker, conservative-transport,
boundary, thermodynamic, terrain and steady-state regressions give 157 passes and the
previously recorded uphill-holdup failure; no acceptance tolerance was relaxed.

### Experimental implicit slug/film friction and diagnostics

Conservative slug/film face reconstruction can now be paired with an optional local
implicit friction step. Previously its fluxes used separate body/film velocities but
its friction sources used only the mean cell state. The option evaluates the shared
slug wall/drag closure in the body and the annular wall/drag closure in the film,
then averages updated momenta with the reconstructed length fractions. Phase masses
and total energy remain unchanged by this friction step. Gravitational and pressure
terms remain in their existing conservative transport/source treatment.

```java
pipe.setSharedSlugForceBalanceEnabled(true);
pipe.setEnableInterfacialPressure(true);
pipe.setEnableCoupledPressureMomentum(true);
pipe.setSlugTrackingMode(TwoFluidPipe.SlugTrackingMode.CONSERVATIVE_LAGRANGIAN);
pipe.setConservativeSlugForceIntegrationEnabled(true);
pipe.setMomentumForceDiagnosticsEnabled(true);
```

The option defaults to false and requires conservative tracking and shared slug forces;
it cannot be combined with the separate stiff-bubble-drag split. Wall velocity and
interphase slip are advanced through bounded scalar backward-Euler solves, so a
falling film has its own signed wall resistance without an explicit friction time-step
collapse. The explicit RHS omits these same friction forces in active reconstructed
cells to avoid applying them twice. The local wall/interface splitting is first-order;
calling it on both sides of transport does not by itself establish second-order accuracy.
The existing cell-mean steady initialization is retained. This is an experimental
extension, not a qualified steady body/film equilibrium or a complete churn/annular
transition model. Independent oil/water subcell dynamics still require qualification.

`getTransientPressureLimitCount()` counts every bounded nonlinear iteration, including
rejected attempted substeps, since `run()`. `getFirstTransientPressureLimitTime()` gives
the first attempted-substep start time, and `getMinimumTransientPressureDamping()` gives
the smallest actual Newton damping. With no events they return 0, NaN and 1 respectively.
The dedicated Log4j logger `neqsim.process.equipment.pipeline.TwoFluidPipe.pressureLimits`
at DEBUG records attempted time step, iteration, limiting cell, active bound, and proposed
and damped pressure correction. The solver's immutable `PressureLimitEvent` list covers
the latest nonlinear solve; cumulative counters preserve events between outer samples.

`getLastMomentumSourceForcesPerLength()` returns a defensive snapshot indexed by cell,
then gas wall, liquid wall, gas interface, liquid interface, gas gravity and liquid gravity,
in signed N/m. It samples the latest RHS state, which may precede the final accepted
pressure correction. It excludes pressure/advection fluxes, mass-transfer momentum and
separate oil-water exchange. When subcell friction is implicit it reports the mechanical
forces before their removal from the explicit RHS; it is not the time-integrated implicit
impulse. Sampling defaults to off and does not modify the trajectory.

The progress fixture checks convergence, conservation and consistency between limiter
counts and the sticky flag. Whether that fixture encounters a limit varies across
runtimes; neither mandatory presence nor mandatory absence is a portable progress
contract. The full experimental benchmark retains its separate no-limiter requirement.
A dedicated limited fixture verifies event recording and persistence after recovery.

The unchanged 600 s public-case diagnostic gives the following comparison. Only the
optional reconstruction/source configuration changes; experimental thresholds and
pressure sampling remain unchanged.

| Quantity | Shared mean-cell closure | Implicit body/film friction |
|---|---:|---:|
| Inlet peak-to-peak pressure | 51.315 kPa | 65.163 kPa |
| Inlet p10–p90 pressure width | 26.911 kPa | 25.314 kPa |
| Minimum mass-based riser liquid holdup | 0.935768 | 0.862846 |
| Mean mass-based riser liquid holdup | 0.982796 | 0.980280 |
| Completed liquid-trough intervals | 15, irregular | 0 under the unchanged algorithm |
| Maximum phase mass residual | 1.57e-15 | 1.27e-15 |
| Rejected coupled substeps | 0 | 0 |

The larger peak-to-peak excursion is not a demonstrated improvement in sustained
severe-slugging accuracy: the central pressure width decreases, a valid liquid-cycle
period is absent, and pressure limits still occur. Amplitude remains below the 68.6 kPa
lower acceptance bound. Initial holdup, experimental amplitude/period and limiter-free
operation remain unqualified. No experimental gate is enabled or relaxed by this option.
The diagnostic-only baseline reproduces all 6,000 prior TRACE samples exactly and
records 387 bounded nonlinear iterations, all limited by correction size; 269 are in
cell 7 before the bend. The prior outer-step latest flag exposed only five samples.

For ordinary three-phase calculations, flash updates now reuse
`TwoFluidSection.updateThreePhaseProperties()` for the in-situ mixture density and
viscosity, as the hydraulic split already does. A separate Brinkman calculation at
each flash previously forced a three-sweep viscosity/holdup cycle in the uphill
water/oil regression. Steady convergence now also checks liquid viscosity and
surface tension changes after a flash, in addition to phase densities and composition.

A supporting 100 s run with the outer reporting/advance interval reduced from 0.1 s to
0.05 s completes without rejected substeps, but changes peak-to-peak pressure from
43.369 to 58.071 kPa. This sensitivity is further evidence that the optional model is
not yet numerically or experimentally qualified for severe-slug predictions.


The [vertical-well qualification](twofluid_vertical_well_qualification.md) provides the complete
synthetic input, executable replay, conservation evidence and limits of this transient case.
