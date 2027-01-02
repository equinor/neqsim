---
title: "Well and SURF Network Integration"
description: "Current functionality, integration decisions, hydraulic fidelity and qualification gaps for production and injection networks."
---

This is the implementation and capability audit for [campaign #4228](https://github.com/equinor/neqsim/issues/4228).
The baseline for the shared-reservoir acceptance extension is `932604c3240549ccad1f9ce5ffbe6f20528f631e`.
Source implementation, regression evidence and field qualification are different maturity levels.
Merged increments supply edge-local hydraulic fidelity, typed field/equipment identity, live well
pressure-rate coupling, same-topology hydraulic comparison and a guarded steady-to-transient handoff.
Merged design increments bind explicit DNV-ST-F101 limit-state and DNV-RP-F109 on-bottom-stability
inputs to those same route identities and independently check the steady thermal resistance and
arrival-temperature equations. The specialist screening kernels remain the calculation owners;
none of this completes field, vendor, independent-verification or AFC qualification.

## Current functionality and reuse decisions

| Existing functionality | Current scope and evidence | Integration decision / remaining gap |
|---|---|---|
| `WellFlow`, `WellSystem`, `TubingPerformance` | Production/injection IPR, layered completions and fracture constraints in `WellFlow`; production nodal IPR/VLP with simplified and full correlation modes in `WellSystem`. `FieldWellNetworkCoupler` now binds both APIs to canonical free-pressure field nodes. | Reuse the well physics and their convergence diagnostics. Continue qualification of coupled well/network inner convergence; the existing network IPR edge remains a separate screening API. |
| `LoopedPipeNetwork` | Named graph, NR pressure/flow equilibrium, branch/loop topology, IPR/choke/tubing/pump/compressor edges, signed flow, route profiles, local fluids, conservative component/enthalpy mixing, JSON definitions, host coupling, optimization and reservoir attachments. See network operating-point, pump, optimizer and composition tests. | Extend this detailed steady network and its identities. Use its existing solver, thermodynamic coupling and optimizer; do not create a competing field graph or optimizer. |
| `WellFlowlineNetwork` | `WellFlow` + Beggs-Brill branches, manifold mixing and host endpoint pressure iteration. One downstream manifold connection per node. | Retain its convenient gathering API; do not treat it as a general split/loop/injection graph. A compatibility builder can later target the detailed graph. |
| `PipeFlowNetwork` | Compositional `OnePhasePipeLine` TDMA tree network with mixer nodes. | Keep its single-phase distributed use cases. It does not become multiphase just by changing the topology labels. |
| `NetworkSolver` (fielddevelopment/network) | Star gathering model using `WellSystem`; its flowline loss is an approximate rate/diameter estimate despite a Beggs-Brill description. Capacity and choke allocation are screening calculations. | Keep compatibility and classify as screening. Do not reuse that pressure-drop estimate as the detailed SURF hydraulic kernel. |
| `NetworkNewtonSolver`, `WellBranch`, `FlowlineBranch`, `IntegratedProductionModel` | Separate fast lifecycle/optimization graph in surface volumetric units; reduced deliverability curves and fitted quadratic flowline resistance. | Preserve the fast reduced-order workflow. Supply validated surrogates from detailed results later; do not confuse Sm3/day with the detailed graph's kg/s or treat one-point fits as full hydraulics. |
| `SubseaProductionSystem`, `TiebackRouteNetwork` | Direct/cluster/daisy-chain/template builders and cost/geometry metadata; forward equipment execution with configured rates/choke pressures. Route network is explicitly screening metadata. | Reuse architecture/design equipment and route provenance. Add a mapping to detailed network identities rather than assuming architecture labels already provide coupled pressure/flow solution. |
| `SubseaTree`, `SubseaManifold`, `SubseaJumper`, `PLET`, `PLEM`, risers, mechanical-design classes and SURF cost estimators | Existing process/design objects and design/cost screening workflows. | Keep real equipment as owners of geometry, mechanical design and cost. Template/manifold/PLEM labels alone add no junction physics; junction conservation belongs to the network. |
| `TwoFluidPipe`, `TwoFluidPipeNetwork` | Mechanistic pipe steady/transient states; a storage-node transient network with phase mass balance and opt-in named-component/total-energy inventory. Conservative nodes route exact signed branch transfers from one frozen state. One or more algebraic zero-volume junctions solve common pressure and equilibrium donors from detached branch candidates, with a global multi-junction Newton residual, explicit interphase transfer and exact named-component/energy receipts. Branches may select positive integer subcycle factors while retaining frozen outer-interval boundaries and one aggregate conservative transaction. Branches and nodes are published only after every junction and whole-network closure passes. Fixed-pressure reverse-flow boundaries require an explicit thermodynamic fluid owner. | Use `TwoFluidPipe` for steady resistance evaluation here. Reuse the existing transient network in #2911; do not build a second transient engine or claim asynchronous multirate or general mixed-fidelity dynamics. |
| `SandScreenRetention`, `SandTransportStudy` | Completion evidence or supplied size bins map to downstream rates; one study per grain class and pipe advances over solved hydraulic states; mobile, bed, outlet and completed-pass receiver mass remain explicit. Sand is not added to the thermodynamic fluid. | Keep completion retention evidence, pipe-state advancement and the receiver ledger distinct. Record a pass only after an externally confirmed completed traversal and include `getPigReceiverMassKg()` in mass closure. This does not qualify screen plugging or failure, resolved pig mechanics, erosion qualification, or an operating limit. |
| `TransientGasNetwork`, `TransientCompositionalPipeNetwork` | Dedicated gas linepack and bounded prescribed-flow species transport. | Retain their documented applicability. Neither qualifies general oil/gas/water dynamic SURF networks. |
| `FieldLifecycleModel`, `FieldLifecycleSimulator` | Existing SURF + facility `ProcessSystem`/`ProcessModel` composition, reservoir and injection streams, lifecycle economics and constraints. | Connect solved network outlets to these existing streams and areas. Preserve existing detailed user-built equipment instead of regenerating it. |
| Agent/MCP inventory | Pipe tools, API discovery and capability evidence distinguish source presence from executable operations. | Register discovery and regression evidence without claiming the instance-based network builder is already an MCP invocation contract; coordinate exposure with #3153. |

## First implementation: topology-independent pipe fidelity

`LoopedPipeNetwork.NetworkPipe.setHydraulicModelType(...)` overrides an individual
`PIPE` or `MULTIPHASE_PIPE` edge with `DARCY_WEISBACH`, `BEGGS_BRILL` or `TWO_FLUID`.
Null removes the override. Node names, edge names, direction, fluid assignments,
geometry and host connections remain the same when fidelity changes.

Use `NEWTON_RAPHSON` for explicit edge overrides. Unsupported solver combinations
fail before solving. Non-pipe elements retain their own physics: the `TUBING`
network element remains its existing simplified VLP, and `WellSystem` full VLP
selection remains separate. Setting a pipe override does not upgrade either one.

Legacy definitions without overrides retain their defaults. Explicit multiphase
edges retain Beggs-Brill even when the ordinary pipe default is Darcy-Weisbach.
Overrides survive `toJson()` / `fromJson()`; the reconstructed graph still needs
its fluid template/source assignments. JSON replay preserves a definition, not
accepted transient inventory or all external equipment objects.

The two-fluid resistance calculation receives physical upstream composition,
pressure, temperature, trial mass rate and route geometry. It solves for outlet
pressure; imposing the network's downstream trial pressure would mask the pressure
residual. Reverse flow reverses the geometry/thermal profile traversal and the
head-loss sign. Route elevations are sampled onto `multiphaseSegments` finite
volumes; refine the mesh to resolve terrain. Temperature and U profiles are sampled
at cell midpoints when thermal coupling is enabled.

The existing global composition/thermal coupling must be enabled when different
well fluids or thermally coupled junction states are important. No additional
mixing algorithm is introduced by hydraulic model selection.

Passive generic edges use an explicit specific-enthalpy flash and conserve
$h + gz$ between their physical inlet and outlet before the existing lumped
heat-transfer step. Reverse flow reverses both the route traversal and the
elevation-work sign. The lumped model does not include kinetic-energy change;
Beggs-Brill and two-fluid edges continue to own their dedicated energy equations.

`getEffectiveHydraulicModelType(...)` and `getHydraulicModelStatus()` expose the
selection and evaluation evidence. A failed, unconverged, pressure-floor-limited
or wall-clock-limited two-fluid calculation throws and cannot silently substitute
Darcy-Weisbach. `getTwoFluidModel()` provides the last steady pipe and convergence/
holdup/phase-velocity profiles. `createInitializedTwoFluidPipe()` only succeeds for
`TWO_FLUID_CONVERGED` evidence and returns an independent deep copy retaining the
accepted steady fields. `createConservativeEnergyInitializedTwoFluidPipe()` additionally
initializes component inventories from that accepted state and selects the supported
conservative-energy transient configuration without another steady solve. Where the
accepted steady reference is a single component with gas and oil and no independent
aqueous feed, the existing mass in each cell phase becomes the inventory of that
component. A TP flash cannot determine the vapour fraction of a pure fluid at
saturation, so there is no second TP-based phase discovery for this case. This
preserves a steady state supplied by the hydraulic solver; it does not add a PH
boundary to the graph, validate the steady phase split, or qualify a transient step.
Zero-flow evaluation uses the existing static
Darcy/hydrostatic screening calculation and reports `ZERO_FLOW_STATIC`.
Legacy Beggs-Brill fallback remains available and reports `BEGGS_BRILL_FALLBACK_DARCY`.
Inspect this status before accepting an engineering result.

For a converged, thermally or compositionally coupled network with a flowing host
sink, a mixed pure-fluid gas/liquid state is delivered at its accepted specific
enthalpy and the solved sink pressure. The outlet stream uses the PH specification
so rerunning it does not discard latent heat by flashing only pressure and
temperature. Publication checks specific enthalpy rather than requiring an
identical phase count: a vanishing phase can disappear without losing energy.
Phase inventory and enthalpy delivery into a connected `ProcessSystem` stream are
verified with synthetic SRK CO₂ from a cold liquid feeder and a physically
reversed hot-gas feeder. Other outlet
states retain TP publication. This does not add enthalpy-specified inlet
boundaries or qualify the hydraulic correlations at saturation.

For a thermal solve using a Darcy-Weisbach pipe downstream of a mixed junction,
the pure gas/liquid donor is taken from the physical upstream node and transferred
at the trial inlet pressure using its specific enthalpy. Mixed node restarts and
direction-matched Darcy outlets retain their phase energy during mixing. The solver
checks specific-enthalpy changes as well as composition and temperature so it
cannot accept a different vapour fraction just because both states are at the
same saturation temperature. The inner and inlet consistency checks use 0.1 J/kg
as a numerical tolerance (0.4 W at 4 kg/s in the synthetic regression).
The regression checks an adiabatic elevation change and reversed declarations on
the same physical route. It does not qualify the lumped Darcy pressure-drop model
for multiphase service.

For thermal Beggs-Brill routes, an accepted pure gas/liquid junction donor also
supplies the inlet stream by enthalpy. A uniform route and each segment of a
profiled route retain the equilibrium state rather than flashing at the
saturation temperature. With an owned PH inlet, each increment must close its
existing energy balance rather than accept an analytical-temperature fallback.
The adiabatic CO₂ regression checks both route declarations, the first gas
superficial velocity, and enthalpy plus gravitational potential at the host.
This tests the handoff and balance, not the accuracy of pressure drop, holdup
or phase velocity.

The thermal two-fluid route also transfers an owned pure gas/liquid junction
state to its inlet stream by enthalpy. At the first steady section, if pressure
and temperature match that prepared inlet to roundoff, the property refresh
retains the specified split instead of reflashing at the saturation temperature.
With no phase transfer and no separate specified pressure boundary, phase rates
are fixed by the inlet face even when the first cell centre is offset. The
two-fluid closure still computes in-situ holdup and slip. The CO₂ regressions
check static enthalpy flux when the first section coincides with the inlet, and
switch the same export edge from Beggs-Brill to two-fluid in both declarations
to check the inlet enthalpy and first-section phase rates.

With equilibrium mass transfer and the steady thermal model enabled, an
adiabatic route with an owned pure gas/liquid PH inlet uses PH at each cell
centre and at the physical outlet face. The target is the inlet-face static
enthalpy minus the change in gravitational potential; kinetic-energy changes
are not included. The pressure and slip still come from the existing
two-fluid solver. The synthetic rising CO₂ spool checks the phase-flux
enthalpy at every cell centre over two meshes and three inlet pressures, and
checks the face stream separately. The same canonical export edge also checks
the equilibrium mode in both declarations. This is not an energy closure for
frozen phase rates, diabatic routes or multicomponent inlets, and it does not
qualify transient initialization or cross-model profile accuracy.

### Tested Java example

This synthetic four-source template example is exercised by
`NetworkHydraulicFidelityTest.fourWellTemplateUsesMixedFidelity`. The sources are
pressure boundaries, not solved IPR/VLP wells. Geometry is in metres, pressure in
bara, source/sink helper rates in kg/hr, and edge rates in kg/s.

```java
LoopedPipeNetwork network = new LoopedPipeNetwork("four well template");
SystemInterface gas = new SystemSrkEos(298.15, 100.0);
gas.addComponent("methane", 0.95);
gas.addComponent("ethane", 0.05);
gas.setMixingRule("classic");
network.setFluidTemplate(gas);
network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
network.setTolerance(0.001);
network.setMaxIterations(80);
network.addJunctionNode("template");
network.addSinkNode("host", 14400.0);
for (int index = 0; index < 4; index++) {
  String well = "well " + index;
  network.addSourceNode(well, 100.0, 3600.0);
  network.getNode(well).setTemperature(298.15);
  LoopedPipeNetwork.NetworkPipe branch =
      network.addPipe(well, "template", "branch " + index, 50.0, 0.3);
  branch.setMultiphaseSegments(4);
  branch.setHydraulicModelType(LoopedPipeNetwork.PipeModelType.BEGGS_BRILL);
}
LoopedPipeNetwork.NetworkPipe trunk =
    network.addPipe("template", "host", "trunk", 100.0, 0.5);
trunk.setMultiphaseSegments(4);
trunk.setHydraulicModelType(LoopedPipeNetwork.PipeModelType.TWO_FLUID);
network.run();
```

The tests check branch symmetry, a 4 kg/s trunk rate, manifold/whole-network mass
balance, pressure ordering, JSON replay, reverse traversal, standalone pipe
agreement, stale Beggs-Brill geometry and failure propagation. Standalone agreement
is integration evidence, not an independent physical benchmark.

## Same-topology hydraulic comparison and steady initialization

`NetworkHydraulicModelComparison` accepts a `FieldNetworkTopology` and selected
canonical edge IDs. It creates two detached definition copies, restores the fluid
template and only the explicitly assigned node fluids, and changes the selected edges
to Beggs-Brill or two-fluid hydraulics. All unselected edges retain their configured
models, so a mixed-fidelity field can be qualified without reconstructing its graph.
The caller's topology is neither run nor mutated.

Both complete network solves and every requested edge must converge with the requested
model. Beggs-Brill fallback and stale or failed two-fluid evidence are rejected. The
result records each model's edge rate and pressure drop, cell-centre distance and represented
cell length (m), pressure (Pa), temperature (K), liquid-holdup and superficial gas/liquid
velocity (m/s) profiles, plus network mass-balance residuals. Distance is measured from the
physical inlet for forward and reverse flow. A route-profiled Beggs-Brill edge is solved as
sequential local-slope segments; their accepted boundary results are aggregated onto one
monotonic cell-centre route profile. Reported mean holdup and phase velocities are weighted by
represented cell length rather than sample count. The requested Beggs-Brill increments are
distributed across route legs with at least one increment per leg, including non-divisible meshes.

`compareMeshSensitivity(...)` replays the same topology at two or more requested segment counts.
It applies the count only to selected edges on detached definitions, executes the normal
fail-closed comparison at every mesh and returns each full result by count. Unselected edge
fidelity and mesh settings remain unchanged, and the caller topology is not run or mutated.
For three increasing meshes with one constant ratio,
`MeshSensitivityResult.getSpatialConvergenceReport(...)` applies the same symmetric
common-position discrepancy and fail-closed status contract used by
`TwoFluidPipeNetworkRefinementStudy`. It reports `MONOTONIC`, `NON_MONOTONIC` or
`ROUND_OFF_LIMITED` separately for either Beggs-Brill or two-fluid pressure, temperature,
liquid-holdup and superficial phase-velocity profiles. Observed order and a safety-factored
fine-grid convergence index are finite only for a resolved monotonic sequence; unresolved
sequences retain `NaN` instead of manufacturing an error estimate. Every receipt also
retains the native-unit normalization scale, the signed coarse-minus-medium and
medium-minus-fine discrepancy, and the physical route position of each maximum. These
diagnostics localize and bound non-monotonic behavior without changing its fail-closed
classification.

For a declared engineering screening envelope,
`MeshSensitivityResult.assessObservedFineGridBounds(...)` applies quantity-specific relative
and native-unit absolute tolerances to all five mandatory profiles together. The observed
medium-to-fine discrepancy must satisfy
`abs(delta) <= absoluteTolerance + relativeTolerance * normalizationScale`. The aggregate
receipt lists every quantity outside its bound and independently lists every
`NON_MONOTONIC` quantity. A non-monotonic sequence can therefore be inside a deliberately
declared observed-discrepancy bound, but it remains non-monotonic: the receipt is not a GCI,
an accuracy statement, or independent qualification. Omitting pressure, temperature, holdup
or either phase velocity fails closed.

```java
NetworkHydraulicModelComparison comparison =
    new NetworkHydraulicModelComparison(fieldTopology);
NetworkHydraulicModelComparison.Result result = comparison.compare(
    Arrays.asList("flowline", "riser"), UUID.randomUUID());
NetworkHydraulicModelComparison.EdgeComparison flowline =
    result.getEdgeComparison("flowline");

double pressureDifference = flowline.getRelativePressureDropDifference();
double temperatureDifferenceK = flowline.getOutletTemperatureDifferenceK();
double holdupDifference = flowline.getAverageLiquidHoldupDifference();

TwoFluidPipe initialized = result.createInitializedTwoFluidPipe("flowline");
initialized.setTransactionalTransientEnabled(true);
initialized.runTransient(0.001, UUID.randomUUID());

TwoFluidPipe conservative =
    result.createConservativeEnergyInitializedTwoFluidPipe("flowline");
conservative.runTransient(0.000001, UUID.randomUUID());

NetworkHydraulicModelComparison.MeshSensitivityResult mesh =
    comparison.compareMeshSensitivity(
        Arrays.asList("flowline"), Arrays.asList(4, 6, 9), UUID.randomUUID());
NetworkHydraulicModelComparison.EdgeComparison fine =
    mesh.getResult(9).getEdgeComparison("flowline");
NetworkHydraulicModelComparison.HydraulicSpatialConvergenceReport pressureReceipt =
    mesh.getSpatialConvergenceReport(
        4, 6, 9, "flowline", PipeModelType.TWO_FLUID, ProfileQuantity.PRESSURE);
double finePressureMismatchPositionM =
    pressureReceipt.getMediumFineMaximumDifferencePositionM();
double finePressureMismatchPa =
    pressureReceipt.getMediumFineSignedDifference();

Map<ProfileQuantity, NetworkHydraulicModelComparison.HydraulicMeshTolerance> tolerances =
    new EnumMap<>(ProfileQuantity.class);
for (ProfileQuantity quantity : ProfileQuantity.values()) {
  tolerances.put(quantity,
      new NetworkHydraulicModelComparison.HydraulicMeshTolerance(0.01, 0.0));
}
tolerances.put(ProfileQuantity.PRESSURE,
    new NetworkHydraulicModelComparison.HydraulicMeshTolerance(0.01, 5000.0));
NetworkHydraulicModelComparison.HydraulicMeshBoundAssessment pressureToVelocityBounds =
    mesh.assessObservedFineGridBounds(
        4, 6, 9, "flowline", PipeModelType.TWO_FLUID, tolerances);
if (!pressureToVelocityBounds.isAllWithinObservedBounds()
    || !pressureToVelocityBounds.getNonMonotonicQuantities().isEmpty()) {
  // Retain both out-of-bound and non-monotonic quantities for review/refinement.
}

NetworkHydraulicModelComparison.TransientTimeStepSensitivityResult rateStep =
    result.compareTransientRateStep(
        "flowline", 1.01, 0.000004,
        Arrays.asList(0.000001, 0.000002), UUID.randomUUID());
NetworkHydraulicModelComparison.TransientTimeStepResult fineTransient =
    rateStep.getResult(0.000001);
double acceptedMassResidualKg = fineTransient.getMassResidualKg();
double methaneResidualKg = fineTransient.getComponentResidualKg("methane");
double acceptedEnergyResidualJ = fineTransient.getEnergyResidualJ();
```

`NetworkHydraulicModelComparisonTest` exercises two different SRK well fluids through
a conservative template, an undulating 20 km flowline and a 500 m riser at 2.0 kg/s.
It also repeats the complete 4/6/9 receipt at 1.5 kg/s through a 0.25 m line and
2.5 kg/s through a 0.35 m line. It checks both network mass balances, physical and
distance-aligned profile bounds, cross-model engineering bounds for all five quantities,
4/6/9-segment sensitivity, explicit three-grid status, signed discrepancy reconstruction
and physical localization, preservation of the original topology/model selection,
clone independence and one accepted transactional transient step. This is evidence-ladder
level 3/4 (conservation and engineering bounds), not an independent correlation benchmark.
The test also checks that the conservative-energy handoff preserves every accepted steady
pressure, temperature, holdup, phase-velocity and section-energy value exactly, then exercises
the component and total-energy ledgers for one accepted transient interval.

The equally refined 4/6/9 production-flowline receipt deliberately retains the unresolved
quantities found by the acceptance run:

| Model and quantity | 4/6 normalized | 4/6 signed maximum at position | 6/9 normalized | 6/9 signed maximum at position | Status |
| --- | ---: | ---: | ---: | ---: | --- |
| Beggs-Brill pressure | 0.00502318 | +60827 Pa at 7,750 m | 0.00533278 | -64576 Pa at 15,500 m | `NON_MONOTONIC` |
| Beggs-Brill temperature | 0.00682041 | +2.0494 K at 3,000 m | 0.00304674 | -0.91549 K at 667 m | `MONOTONIC` |
| Beggs-Brill liquid holdup | 0.053516 | -0.032466 at 5,250 m | 0.0673195 | +0.04084 at 10,250 m | `NON_MONOTONIC` |
| Beggs-Brill gas velocity | 0.0183395 | +0.0029243 m/s at 3,000 m | 0.00736898 | -0.001175 m/s at 667 m | `MONOTONIC` |
| Beggs-Brill liquid velocity | 0.00373315 | -8.374e-05 m/s at 3,000 m | 0.00149796 | -3.3602e-05 m/s at 15,500 m | `MONOTONIC` |
| Two-fluid pressure | 0.00630329 | +75818 Pa at 18,333 m | 0.0073273 | +88135 Pa at 10,000 m | `NON_MONOTONIC` |
| Two-fluid temperature | 0.0104228 | +3.0033 K at 5,000 m | 0.00674013 | +1.9422 K at 3,333 m | `MONOTONIC` |
| Two-fluid liquid holdup | 0.499249 | -0.44974 at 15,000 m | 0.477138 | +0.42983 at 10,000 m | `MONOTONIC` |
| Two-fluid gas velocity | 0.0174241 | +0.0025426 m/s at 5,000 m | 0.0153684 | +0.0022426 m/s at 3,333 m | `MONOTONIC` |
| Two-fluid liquid velocity | 0.00181697 | +4.0688e-05 m/s at 5,000 m | 0.00154811 | +3.4667e-05 m/s at 10,000 m | `MONOTONIC` |

The typed injection route executes the same ten model/quantity receipt paths. These are
topology-specific synthetic numerical diagnostics, not a mesh recommendation, a physical
accuracy band or independent B&B/two-fluid qualification. In particular, the large monotonic
two-fluid holdup discrepancy is retained rather than accepted as practically mesh independent.
The additional rate/diameter cases are operating-envelope software evidence only; they do
not turn the three synthetic points into a qualified hydraulic envelope.
Across the 1.5 kg/s–0.25 m, 2.0 kg/s–0.30 m and 2.5 kg/s–0.35 m cases, Beggs-Brill pressure
remains non-monotonic. The maximum pressure differences occur at 7,750 m and 15,500 m,
with normalized discrepancies of 0.00491–0.00513 and 0.00523–0.00544. The corresponding
two-fluid maxima occur at 18,333 m and 10,000 m, with discrepancies of 0.00628–0.00631 and
0.00711–0.00752. The calculations use the mixed upstream temperature at each coupled junction.

The 8/12/18 continuation replays the unchanged 2.0 kg/s, 0.30 m production route and
the unchanged 1.0 kg/s injection route from detached copies. It changes only the selected
edge's segment count and again proves that both network mass-balance residuals close below
1e-6 kg/s while the caller topology, mesh and hydraulic-model choice remain untouched.
The production receipt is:

| Model and quantity | 8/12 normalized maximum at position | 12/18 normalized maximum at position | Status |
| --- | ---: | ---: | --- |
| Beggs-Brill pressure | 0.00180471 at 15,000 m | 0.00134776 at 8,500 m | `MONOTONIC` |
| Beggs-Brill temperature | 0.00303751 at 667 m | 0.00302993 at 400 m | `MONOTONIC` |
| Beggs-Brill liquid holdup | 0.0349529 at 15,000 m | 0.038836 at 8,500 m | `NON_MONOTONIC` |
| Beggs-Brill gas velocity | 0.00731693 at 667 m | 0.00706392 at 400 m | `MONOTONIC` |
| Beggs-Brill liquid velocity | 0.00147143 at 667 m | 0.0014176 at 400 m | `MONOTONIC` |
| Two-fluid pressure | 0.00705909 at 19,167 m | 0.00569011 at 19,444 m | `MONOTONIC` |
| Two-fluid temperature | 0.00521448 at 2,500 m | 0.00349987 at 1,667 m | `MONOTONIC` |
| Two-fluid liquid holdup | 0.766841 at 4,167 m | 0.75673 at 3,889 m | `MONOTONIC` |
| Two-fluid gas velocity | 0.00963073 at 2,500 m | 0.00695779 at 19,444 m | `MONOTONIC` |
| Two-fluid liquid velocity | 0.00142767 at 19,167 m | 0.00114109 at 19,444 m | `MONOTONIC` |

All ten injection receipts are monotonic on 8/12/18 cells. Their normalized
12/18 discrepancies range from 0.00017975 for two-fluid pressure to
0.0671949 for two-fluid liquid holdup. That injection holdup maximum remains near
2,111 m; the production two-fluid holdup discrepancy remains about 0.757 of the
profile scale near 3,889 m, and Beggs-Brill production holdup remains non-monotonic.
The finer sequence therefore narrows the unresolved set but does not establish practical
mesh independence. Broader fluid and operating-envelope cases, then independent field or
commercial-simulator comparisons, remain required before either correlation is qualified.

The next 8/12/18-cell continuation holds topology, route geometry, boundary rates and
per-edge model selection fixed. The CO2-rich gas-only case uses 288.15 K flowline ambient
temperature so the entire profile stays above the SRK diagnostic label change. Every mesh
again closes both network mass-balance residuals below 1e-6 kg/s, localizes every maximum
profile discrepancy and leaves the caller edge mesh and `NOT_RUN` model status unchanged:

| Composition case | Beggs-Brill three-grid result | Two-fluid three-grid result | Retained blocker |
| --- | --- | --- | --- |
| Lean production: template 0.97 methane; wells 0.98/0.95 methane | Pressure, temperature and gas velocity monotonic. Holdup and liquid velocity non-monotonic (12/18 differences 0.04499 and 0.005253) | All five quantities monotonic | Two-fluid holdup 12/18 difference 0.7944 |
| Liquid-rich production: template 0.70 methane; wells 0.75/0.65 methane | Pressure and both velocities monotonic. Temperature and holdup non-monotonic (12/18 differences 0.003278 and 0.002165) | All five quantities monotonic | Two-fluid holdup 12/18 difference 0.7180 |
| 0.85 CO2 / 0.15 methane injection | Pressure, temperature and gas velocity monotonic; zero holdup and liquid velocity are round-off limited | Same classification | The selected SRK state remains single gas phase, so this is not dense-phase or two-phase CO2 qualification |

This composition sweep is deterministic software evidence, not an independently qualified
fluid envelope. In particular, it preserves rather than tunes away the large production
two-fluid holdup discrepancies, and the CO2-rich case does not exercise liquid appearance.
Independent field or commercial-simulator comparisons and additional phase-boundary operating
conditions remain required.

`HydraulicMeshToleranceBasis` now binds each complete five-quantity tolerance map to a stable
case ID and a non-empty rationale. `HydraulicMeshEnvelopeAssessment` accepts exactly one
Beggs-Brill and one two-fluid receipt for every named case, rejects duplicates or incomplete
model pairs, and reports cases outside bounds separately from cases retaining non-monotonic
quantities. Its conservative `isReadyForQualificationReview()` disposition requires every
quantity to be inside its declared screen and no retained non-monotonic sequence. A named basis
is provenance only; it does not represent approval or physical qualification.

The maintained lean-production, liquid-rich-production and single-gas-phase CO2-injection
fixtures now exercise that aggregate contract on the 8/12/18 meshes. Their fixed synthetic
relative screens are 10% for pressure, temperature and phase velocities. Case/model-specific
holdup screens are 5% / 80% for lean Beggs-Brill / two-fluid, 0.5% / 73% for liquid-rich
Beggs-Brill / two-fluid, and an absolute 1e-12 bound for the zero-liquid CO2 case. All observed
quantities lie inside those deliberately broad software screens, but the envelope remains
blocked: lean Beggs-Brill retains non-monotonic holdup and liquid velocity, and liquid-rich
Beggs-Brill retains non-monotonic temperature and holdup. The lean two-fluid 79.44% normalized
holdup discrepancy is therefore bounded but not disguised. These values describe retained
synthetic regression cases; they are not allowable project error bands.

### Single-phase cooling and the SRK label

At 160 bara and 303.15 K, the 0.85 CO2 / 0.15 methane injection stream also runs on the
18-cell flowline with 277.15 K ambient temperature. Fresh SRK flashes at the local pressure and
temperature of every cell in both models return one phase. The diagnostic label changes from
gas to oil as the stream cools through roughly 290 K with classic SRK. Beggs-Brill assigns the local volume to
that labelled phase, whereas the two-fluid model with phase transfer disabled retains the inlet
inventory. A change in plotted holdup on this path does not establish vapour–liquid coexistence.

### CO2-rich injection phase-boundary acceptance

Phase transfer is a separate physical choice from hydraulic-model selection. A canonical
`NetworkPipe` therefore defaults to a source-free two-fluid phase split and exposes
`setTwoFluidEquilibriumMassTransferEnabled(true)` only for an explicitly selected edge. The
setting survives field-topology JSON replay and is applied when that edge is evaluated with
`TWO_FLUID`; it does not change nodes, route geometry, equipment identity or the selected
hydraulic model. The accepted detached two-fluid state also retains this mode and its exact
pressure, temperature and liquid-holdup profiles for controlled initialization.

The maintained phase-boundary case uses the same typed host-injection to PLET to injection-well
topology and compares the same 4 km flowline at 18 cells. The SRK feed is 0.85 CO2 / 0.15 methane
at 293.15 K and 70 bara; the flow is 1.0 kg/s, seawater is 273.15 K and the route U-value is
15 W/(m2 K). The source flash is single phase while an independent 283.15 K, 70 bara check is
two phase. Both detailed models then report liquid appearance on the distributed route, preserve
the caller's `DARCY_WEISBACH` selection and `NOT_RUN` status, and close network mass balance below
1e-6 kg/s. The deterministic comparison result is:

| Quantity | Beggs-Brill | Two-fluid with equilibrium phase transfer | Difference |
| --- | ---: | ---: | ---: |
| Absolute flowline pressure change | 2.90049 bar | 4.50368 bar | +55.27% relative to Beggs-Brill |
| Distance-weighted mean liquid holdup | 0.31613 | 0.00913 | -0.30700 |
| Maximum liquid holdup | 0.60383 | 0.04654 | model-specific phase path |
| Outlet temperature | reference | 15.85 K lower | -15.85 K |
| Mean superficial gas velocity | reference | 57.21% lower | -57.21% |
| Mean superficial liquid velocity | reference | 16.16% higher | +16.16% |

This is a deliberately discriminating software acceptance case, not agreement or independent
qualification. Beggs-Brill predicts continuing liquid accumulation after appearance; the
two-fluid equilibrium path predicts a smaller liquid interval followed by disappearance because
its coupled pressure/temperature trajectory differs. Do not tune either model to the other from
this synthetic case. Next compare the same phase envelope and route against independently
traceable field data or a qualified commercial simulator, then expand pressure, temperature,
composition, heat-transfer and mesh coverage before using it for CO2 injection design.

`Result.compareTransientRateStep(...)` extends that handoff without rebuilding the
field. Every requested positive outer time step starts from an independent copy of the
same accepted two-fluid steady state, switches only the inlet to a controlled constant
mass flow, retains the solved pressure outlet and advances to one common physical time.
The result records final pressure, temperature, holdup and superficial phase-velocity
profiles plus the signed accumulated mass and energy residuals and worst interval-level
mass, named-component, energy, occupied-volume and thermodynamic-recovery residuals.
Invalid time-step sets and missing or unconverged conservation reports fail closed.
The acceptance test exercises both the production tieback above and a typed host-to-PLET-to-
injection-well route while proving the caller topology and its configured hydraulic models
remain untouched. The tested microsecond horizon is a deterministic initialization and
time-step regression, not qualification of field-scale transient duration, moving slugs,
closures, fluids or operating envelopes; moving-slug work remains in the #3298 lane.

For multi-edge continuation, `TwoFluidConservativeEnergyReport` retains the integration-weighted
accepted inlet and outlet total-energy transfers separately, including pressure-correction mass
transport, while preserving the existing net-advection and first-law residual API. These signed
boundary terms are the routing contract consumed by `TwoFluidPipeNetwork` storage nodes.
Both the component and conservative-energy reports also retain those accepted boundary transfers
by hydrodynamic phase. `getOutletBoundaryMassKg(Phase)` returns the named-component vector for gas,
oil or water, while `getOutletAdvectedEnergyJ(Phase)` returns that phase's total-enthalpy and kinetic
energy transfer. The three phase rows reproduce the existing aggregate report values. Opposite row
signs therefore expose gas/liquid countercurrent transport that a scalar mixture transfer would
hide; no outlet state or equilibrium flash is used to reconstruct these ledgers.

```java
TwoFluidComponentConservationReport components =
    branch.getLastComponentConservationReport();
TwoFluidConservativeEnergyReport energy =
    branch.getLastConservativeEnergyReport();

double[] gasComponents = components.getOutletBoundaryMassKg(
    TwoFluidComponentConservationReport.Phase.GAS);
double[] oilComponents = components.getOutletBoundaryMassKg(
    TwoFluidComponentConservationReport.Phase.OIL);
double gasEnergy = energy.getOutletAdvectedEnergyJ(
    TwoFluidConservativeEnergyReport.Phase.GAS);
double oilEnergy = energy.getOutletAdvectedEnergyJ(
    TwoFluidConservativeEnergyReport.Phase.OIL);
```

These accepted finite-volume diagnostics are also the boundary contract for the bounded
phase-coupled algebraic junction solve. They are implementation evidence, not independent
qualification of the two-fluid closures.
`addConservativeCompressibleNode(...)` keeps `UpstreamCompressibleVolume` as the hydraulic
pressure and phase-mass owner while adding named-component and internal-energy inventory to the
same node. A pressure/internal-energy flash recovers its mixed temperature at the accepted
hydraulic pressure. All outgoing pipes read the same start-of-step state, all branches advance,
and only then are component and energy transfers applied to every node. The resulting
`ThermodynamicBalanceReport` exposes whole-network component and first-law residuals.

The conservative route prepares each branch from its converged steady state with the existing
controlled handoff. Its pressure inlet is represented as an external thermodynamic face: node
composition, enthalpy and pressure enter the conservative flux without replacing the physical
inlet-cell inventory. The tested merge uses compositionally different sources, a storage
manifold and an outgoing branch; reversing branch insertion order reproduces node component
inventory and temperature. Serialization and a second accepted interval are also exercised.
This is implementation and synthetic conservation evidence, not independent qualification.

The route fails before accepting an interval when a compressible node lacks thermodynamic
inventory, component slates differ, branch reports are missing/unconverged, signed outlet fallback
lacks an explicit downstream thermodynamic owner, or a node source term lacks an explicit source fluid and enthalpy. A conservative
node source now binds the existing phase-resolved `UpstreamCompressibleVolume` source rates to one
defensively copied composition and explicit specific enthalpy. The same accepted mass is added to
the hydraulic, named-component and open-system energy ledgers, and the whole-network report exposes
source component masses and source enthalpy separately. Missing provenance, mismatched component
slates and non-finite enthalpy fail before time advances. `setBranchOutletPhaseBackflowAllowed(...)`
publishes a frozen downstream conservative-node state, or the explicit fluid supplied by the
fixed-pressure-node overload, before enabling the existing `TwoFluidPipe` signed-outlet contract.
Signed component, phase-mass and enthalpy transfers then use the same simultaneous node update as
forward flow. A synthetic pressure-reversal regression exercises actual negative outlet component
transport with compositionally different storage and reservoir fluids and closes the network mass,
component and first-law reports. This is implementation/conservation evidence only; refill,
terrain pooling, restart and predictive reversal rates remain unqualified.

`TwoFluidPipe.prepareTransientCandidate(...)` now exposes the pipe's existing detached complete-interval
evaluation as an owner-bound, single-use token. Reports and candidate time can be inspected before
`acceptTransientCandidate(...)`. Foreign, stale and reused tokens fail closed. The storage network
prepares every branch, hydraulic volume and thermodynamic inventory from the same accepted state,
checks phase/component/first-law closure, validates every candidate, and only then commits. If a
later branch outlet publication fails, earlier branch commits are compensated in reverse order;
connected streams and storage volumes retain their object identities. The tests cover successful
pipe parity, non-mutating preparation, stale/foreign/reused tokens, compensating rollback and a
second-branch publication failure with unchanged pipe sections, node pressure, reports and clocks.
This is software atomicity and synthetic conservation evidence, not physical network qualification.

The overload `prepareTransientCandidate(dt, id, inletPressurePa, outletPressurePa,
inletBoundaryFluid, outletBoundaryFluid)` supplies the missing nonlinear-coordinator primitive:
each pressure-boundary trial starts from the same accepted pipe, while optional inlet and signed-
outlet thermodynamic donors are deep-copied onto that candidate only. Preparing several trials does
not change the live pipe, connected inlet stream or its fluid. Accepting one trial publishes its
pipe-owned pressure-boundary configuration; every other trial from the former state becomes stale.
The trial inlet donor overrides any earlier isolated inlet reservoir and is retained after acceptance
for continuation with a null donor. Rollback restores the former reservoir without replacing the
connected feed or its fluid. The conservative pressure route caches one reservoir flash per trial
pressure across internal solver stages.
The transactional regression exercises two distinct pressure vectors, donor isolation, acceptance,
stale-token rejection and compensating rollback. With conservative energy recovery enabled, the
pressure face resolves signed phase velocity from acoustic impedance and reports the matching
mass/component/energy transfer: a reservoir above the accepted inlet pressure admits material and
a lower-pressure reservoir releases the pipe-cell donor. This is still solver infrastructure, not
physical qualification of a field junction.

`addAlgebraicJunction(name, initialPressurePa, initialFluid)` adds a zero-volume equilibrium
junction to the existing `TwoFluidPipeNetwork`. A single junction retains the safeguarded scalar
pressure solve. Multiple junctions, including daisy-chain branches between them, use one global
finite-difference Newton pressure residual with a safeguarded line search. Every global trial
prepares each incident branch exactly once from the same accepted state. Each junction independently
iterates its mixed donor composition and specific enthalpy until total mass, every named component
and advected energy close. No candidate is published before every junction and the final network
checks pass.
The accepted `AlgebraicJunctionReport` records pressure and iteration counts, component and energy
residuals, and the equilibrium gas/oil/water conversion required by the mixer. That conversion is
also an explicit internal term in `BalanceReport`; it sums to zero in total mass and is not presented
as an external source.

`TwoFluidPipeNetworkTest.algebraicJunctionSolvesCommonPressureAndMixedDonorConservatively` exercises
a two-inlet/one-outlet merge with different branch compositions and verifies pressure bracketing,
total/component/energy closure and non-zero but total-zero equilibrium phase conversion. The
branch-order/restart regression verifies deterministic insertion-order behavior, serialization and
a second accepted interval. The coupled daisy-chain regression adds two zero-volume nodes connected
by one two-fluid branch, checks both pressure roots, per-junction component/energy closure, report
identity, branch-order reversal and serialized continuation. This is synthetic software conservation
evidence only.

`TwoFluidPipeNetworkRefinementStudy` now snapshots one unadvanced canonical network and replays named
outer-step/subcycle/spatial-mesh configurations from that exact serialized state to one common physical time. It
retains measured runtime, worst accepted conservation/junction diagnostics, every final node pressure,
and complete position/cell-length, pressure, temperature, liquid-holdup and phase-velocity branch profiles.
Per-branch section-count overrides preserve length, interpolate explicit cell-face terrain onto the requested
uniform mesh and leave omitted branches unchanged. Flat legacy terrain is converted without changing its physical
route; non-flat legacy section-indexed terrain fails closed and must first be expressed as physical cell faces.
The symmetric profile-difference API interpolates both results onto the other mesh and normalizes the largest
absolute discrepancy by the largest magnitude present in either case.
For an equally refined three-grid sequence, `getSpatialConvergenceReport` additionally requires identical outer
steps and branch-subcycle maps, unchanged physical length, increasing cell counts and one constant grid ratio.
It reports the two normalized adjacent-grid discrepancies and classifies the result as `MONOTONIC`,
`NON_MONOTONIC` or `ROUND_OFF_LIMITED`. A positive observed order and safety-factored fine-grid convergence index
are published only for `MONOTONIC`; the other statuses retain `NaN` for the index rather than manufacturing an
error estimate. Unequal grid ratios or time-integration changes fail closed as confounded studies.

```java
Map<String, Integer> eightCells = new LinkedHashMap<String, Integer>();
Map<String, Integer> twelveCells = new LinkedHashMap<String, Integer>();
Map<String, Integer> eighteenCells = new LinkedHashMap<String, Integer>();
for (String branch : network.getBranchNames()) {
  eightCells.put(branch, Integer.valueOf(8));
  twelveCells.put(branch, Integer.valueOf(12));
  eighteenCells.put(branch, Integer.valueOf(18));
}
TwoFluidPipeNetworkRefinementStudy.Result spatial =
    new TwoFluidPipeNetworkRefinementStudy(network)
        .addConfiguration("eight cells", 0.0005, null, eightCells)
        .addConfiguration("twelve cells", 0.0005, null, twelveCells)
        .addConfiguration("eighteen cells", 0.0005, null, eighteenCells)
        .run(0.001);
double pressureDifference = spatial.getMaximumNormalizedBranchProfileDifference(
    "eight cells", "twelve cells", "export riser",
    TwoFluidPipeNetworkRefinementStudy.ProfileQuantity.PRESSURE);
TwoFluidPipeNetworkRefinementStudy.SpatialConvergenceReport convergence =
    spatial.getSpatialConvergenceReport(
        "eight cells", "twelve cells", "eighteen cells", "export riser",
        TwoFluidPipeNetworkRefinementStudy.ProfileQuantity.PRESSURE);
if (!convergence.isMonotonicallyConvergent()) {
  throw new IllegalStateException("No defensible three-grid pressure error estimate");
}
```

The slow acceptance test covers a direct tieback, a two-junction daisy chain, two finite conservative
template inventories feeding an algebraic PLEM and export riser, and a source-to-PLET-to-well injection route.
The source network remains
unadvanced; 1 ms/factor-1, 1 ms/factor-2 and 0.5 ms/factor-2 cases retain finite profiles and nearby
final pressures at the common 1 ms endpoint. The branched fixture additionally compares 8- and 12-cell
meshes at the same time step and checks pressure, temperature, liquid holdup and both phase velocities.
It uses the same three-incident
algebraic PLEM contract as the network solver. Its scalar composition/enthalpy fixed point applies a
50% donor-state update; the coupled-junction path retains its established full update. A retained
finite-template regression requires donor convergence, exact component/energy closure and
branch-order-independent pressure, temperature and composition without relaxing any conservation
tolerance. These four-cell synthetic fixtures qualify the replay and numerical conservation contract
only. Their 25% nearby-pressure screen is not a convergence rate, field error band or time-step
recommendation. The 8/12-cell screen demonstrates the spatial-replay and common-position comparison contract;
its broad 50% profile guard is not a field error band or mesh recommendation.

The follow-on 8/12/18-cell test uses a constant 1.5 grid ratio on separate 5 km production and injection routes
with explicit terrain. It deliberately records both resolved and unresolved quantities:

| Route and quantity | 8/12 normalized difference | 12/18 normalized difference | Status |
| --- | ---: | ---: | --- |
| Production pressure | 0.208659 | 0.208704 | `NON_MONOTONIC` |
| Production temperature | 9.4369e-5 | 6.2906e-5 | `MONOTONIC` |
| Production liquid holdup | 0.023700 | 0.020177 | `MONOTONIC` |
| Production gas velocity | 8.0016e-4 | 5.8019e-4 | `MONOTONIC` |
| Production liquid velocity | 0.023721 | 0.018833 | `MONOTONIC` |
| Injection pressure | 0.162180 | 0.161855 | `MONOTONIC` |
| Injection temperature | 2.8565e-4 | 1.9274e-4 | `MONOTONIC` |
| Injection liquid holdup | 0.005012 | 0.010971 | `NON_MONOTONIC` |
| Injection gas velocity | 0.002415 | 0.004702 | `NON_MONOTONIC` |
| Injection liquid velocity | 0.005562 | 0.011426 | `NON_MONOTONIC` |

These results are topology-specific numerical diagnostics at a 1 ms endpoint, not field-duration mesh independence,
a universal discretization order or a physical error band. The non-monotonic pressure/holdup/velocity results are
retained as blockers, not tuned away. Broader closure, fluid and operating-envelope studies plus independent
field/commercial comparisons remain open.

## Typed field and equipment identity

`FieldNetworkTopology` is a semantic view over the same `LoopedPipeNetwork`; it is
not another solver or connectivity graph. A field node or edge ID is exactly the
wrapped hydraulic node or edge name. The view adds:

- typed production, injection and shared services;
- well, tree, template, manifold, PLEM, PLET, host and brownfield node roles;
- wellbore, choke, jumper, flowline, trunkline, pipeline, riser, header, pump,
  compressor and tie-in edge roles;
- stable equipment tags, endpoint port names and declared forward/bidirectional
  operation for DEXPI/P&ID and agent-facing identity;
- optional runtime binding to existing NeqSim process equipment, so subsea equipment
  and mechanical design remain the owners of geometry, design and cost;
- pre-execution diagnostics for missing classification, duplicate port use, service
  mismatch, isolated/disconnected topology, edge-role/solver incompatibility and
  cycles unsupported by the selected solver, plus undeclared reverse flow after a
  converged solve;
- JSON replay and definition copying of hydraulic topology plus semantic identity.

The builder requires hydraulic fidelity explicitly for every new pipe-like edge and
delegates it to `NetworkPipe.setHydraulicModelType`. Production, injection, direct
tieback, daisy-chain, clustered and multi-template layouts are therefore composed
with the same node/edge builder instead of architecture-specific physics. Existing
graphs can be registered without reconstruction; unclassified existing nodes or
edges fail validation. Runtime equipment objects and external fluids are deliberately
not duplicated by JSON replay and must be rebound after loading.

`FieldNetworkTopologyTest` exercises multi-template production plus injection
definitions, PLEM/manifold bindings, direct production and injection execution,
conservative mass flow, identity/port/service errors, loop diagnostics and replay.
These tests qualify the identity/integration contract; they do not independently
qualify B&B or two-fluid correlations or field design.

### Canonical engineering-diagram and agent identity projection

`FieldNetworkDiagramGraphAdapter.fromFieldNetworkTopology(...)` projects the typed
field identities into the existing exchange-independent `EngineeringGraph` used by
the process-diagram and DEXPI campaigns. It does not create or solve another field
graph. The wrapped `LoopedPipeNetwork` remains the only connectivity and hydraulic
owner, and the adapter is read-only.

The projection retains every exact field node and edge ID as `fieldIdentity`, stable
equipment tags, typed production/injection service, field roles, named ports, declared
direction, hydraulic element type, line geometry and explicit per-edge hydraulic model.
Wells, host and injection-source boundaries map to engineering boundaries; subsea
equipment maps to equipment nodes; non-physical junctions map to process taps; and
field edges map to canonical pipe-segment connection nodes with explicit source and
target nozzles. Existing `EngineeringGraph` JSON and fingerprint contracts then provide
a deterministic, defensive snapshot for reviewed Java/Python, diagram, DEXPI and
agent/MCP consumers.

```java
FieldNetworkDiagramGraphAdapter.Result identity =
    FieldNetworkDiagramGraphAdapter.fromFieldNetworkTopology(
        topology, "FIELD-A", "REV-A");
if (!identity.isComplete()) {
  // Review identity.getDiagnostics(); execution-blocking topology findings are retained.
}
String canonicalGraphJson = identity.getGraphJson();
```

`FieldNetworkDiagramGraphAdapterTest` covers one mixed production/injection field whose
production flowline, production riser and injection line retain Beggs-Brill, two-fluid
and Darcy-Weisbach selection, respectively. It verifies deterministic replay, exact
stable-ID/tag/service/role projection, unchanged caller JSON and fail-closed propagation
of unclassified hydraulic objects. This is software qualification of the identity bridge.
It does not claim DEXPI schema export, rendered P&ID/PFD quality, MCP transport exposure,
hydraulic accuracy or accountable engineering approval. Those consumers must use this
canonical graph rather than reconstructing topology from labels.

### Assessed field-network block-flow projection

`FieldNetworkBlockFlowProjection.fromFieldNetworkTopology(...)` consumes that same
canonical identity graph through the existing `EngineeringBlockFlowProjection`. Reviewed
section assignments use exact field-node IDs; omitted nodes remain separate blocks. An
edge between nodes assigned to one section becomes an internal connection, while every
other edge remains an explicit directed block flow. Labels never create connectivity.

```java
Map<String, String> sections = new LinkedHashMap<String, String>();
sections.put("template-a", "Production gathering");
sections.put("host", "Host reception");
FieldNetworkBlockFlowProjection.Result bfd =
    FieldNetworkBlockFlowProjection.fromFieldNetworkTopology(
        topology, "FIELD-A", "REV-A", sections);
if (!bfd.isComplete()) {
  // Resolve bfd.getDiagnostics() before document publication.
}
```

The immutable result traces every canonical field edge to exactly one projected block or
block-flow connection. Its assessment also retains equipment tag, edge role, production or
injection service, direction and explicit hydraulic-model identity for document-boundary
review. Deterministic mixed-fidelity acceptance covers an internal Beggs-Brill production
flowline, a two-fluid riser and a separate Darcy-Weisbach injection line without modifying
the caller topology.

This is assessed identity and semantic-loss evidence for a PFD/BFD source projection. Route
geometry, detailed equipment layout and solved pressure, temperature, holdup, phase velocity
and transient state are deliberately omitted and reported as warnings. DEXPI XML exchange,
controlled drawing sheets, rendering/layout quality and accountable engineering approval are
not qualified by this projection and require their existing separate assessment gates.

`EngineeringDiagramDelivery.deliver(...)` now provides that separate fail-closed gate for a
complete `FieldNetworkBlockFlowProjection.Result`. It requires the BFD content profile and
caller-controlled DEXPI 2.0.1 provenance, then routes the unchanged projected graph through the
existing controlled document set, native SVG/PDF renderer and DEXPI Process topology assessment.
The delivery manifest keeps the source field-graph fingerprint, exact field-edge-to-projection
locations and the equipment tag, service, role, direction and hydraulic-model properties for each
edge. It explicitly records that hydraulic runtime state is absent and independent qualification
is pending.

```java
Dexpi20PlantExportMetadata metadata = Dexpi20PlantExportMetadata
    .builder("2026-12-08T20:00:00+01:00", "NeqSim", "Equinor", "reviewed-version")
    .plantProperty(
        Dexpi20PlantExportMetadata.PlantProperty.PROCESS_PLANT_IDENTIFICATION_CODE,
        "FIELD-A")
    .build();
EngineeringDiagramDelivery.Request delivery = EngineeringDiagramDelivery.Request
    .builder("FIELD-A", "REV-A", "BFD-FIELD-A-001", "SURF block flow",
        EngineeringDiagramDocumentSet.ContentProfile.BFD)
    .build();
EngineeringDiagramDelivery.Report report = EngineeringDiagramDelivery.deliver(
    bfd, outputDirectory, delivery, metadata);
```

The native DEXPI exchange classifies only explicit block-flow incidence: boundary blocks become
sources or sinks and intermediate blocks become generic fluid-transport steps. It does not infer
physical equipment methods from section labels, and it exchanges no solved pressure, temperature,
holdup, phase velocity or transient state. Successful schema/profile and material-topology checks,
deterministic native rendering and software layout checks are implementation evidence only; an
accountable drawing review and independent DEXPI toolchain qualification remain separate.

Native SVG sheets expose each rendered block through a `data-tag` group and each material route
through a `data-stream` group while retaining canonical `data-semantic-id` values on the actual
vector primitives. The sheet-level SVG `title` is also consumed by `neqsim pfd-check`. The
deterministic layout gate can therefore assess BFD boxes, routes, arrowheads, labels and drawing
furniture instead of returning `NO_STRUCTURE` or a false `MISSING_TITLE` warning. This improves
drawing-review evidence only; it does not change field topology, hydraulic selection, DEXPI
semantics or accountable approval status.

For unpinned native BFD/PFD sheets, the renderer orders blocks from the directed material topology,
places all disconnected production/injection feeds in a common left topology layer and their
successors in deterministic layers to the right, centres each layer inside the drawable area, fits
long material-block labels without changing their canonical identity and terminates the flow arrow
at the receiving block. The layout checker treats multiple disconnected material trains that each
span the process extent as intentional parallel lanes instead of an accidental whitespace pocket.
Reviewed pinned positions and protected routes remain authoritative and are not moved by this
policy. A software layout-check pass and visual inspection establish deterministic presentation
evidence; they do not replace discipline approval or independent DEXPI-tool qualification.

The executable `devtools/field_network_dexpi_acceptance.py` now regenerates the same mixed
production/injection topology from compiled source, preserving Beggs-Brill on the production
flowline, two-fluid hydraulics on the riser and Darcy-Weisbach on the injection line. It routes
the immutable assessed projection through `EngineeringDiagramDelivery`, then applies the existing
DEXPI conformance checker to the exact emitted `dexpi-process.xml`. The dedicated hosted workflow
requires DEXPI 2.0.1 Process identity, a conformant NeqSim schema/profile assessment, a complete
pyDEXPI 2.1 load with no mandatory rule violations, and strict native BFD layout review. It retains
the topology JSON, delivery, independent-consumer report and layout receipts as exact-revision
artifacts. A missing pyDEXPI executable produces `PASS_NEQSIM_ONLY` at the conformance layer and
fails this acceptance rather than being promoted to an independent pass.

This is open-source independent-consumer software qualification. It is not a named commercial CAE
import/export round trip, DEXPI EV certification, accountable drawing review, hydraulic-accuracy
qualification or construction/operating approval. Those gates remain separate and pending.

### Powered injection and field-scale acceptance

`FieldNetworkTopology` now creates typed choke, fixed-outlet-pressure pump,
fixed-differential-pressure pump and compressor edges directly through the existing
`LoopedPipeNetwork` equations. The stable field edge and canonical hydraulic element
are created atomically, with validated opening/efficiency/pressure inputs and explicit
service, direction and endpoint ports. Callers no longer need to create an untyped raw
edge and then register it. JSON replay preserves the element type and its serializable
operating definition; externally configured pump/compressor maps and runtime equipment
still follow the documented rebind contract.

`FieldNetworkScaleAcceptanceTest` adds three synthetic integration cases:

- twelve wells on three daisy-chained templates plus a brownfield satellite tie-in,
  PLEM, PLET and host riser. Differing but component-compatible source fluids mix at
  conservative junctions; selected routes use Darcy-Weisbach, Beggs-Brill and two-fluid
  hydraulics on the same topology. The solve and replay close field mass balance and
  reproduce the host operating point;
- a 6 kg/s water-injection pump feeding three 2 kg/s injectors through a 160 bara shared
  header, plus a CO2-rich 3 kg/s compressor-discharge boundary feeding two 1.5 kg/s gas
  injectors. The water case checks pump power and the expected hydrostatic pressure gain
  to deeper wells; the gas case checks conservative shared-header allocation;
- fifty wells on five templates, retaining a deliberately broad 60 s CI guard. The
  reference local run completed the solve in about 3.0 s.

These cases qualify canonical composition, conservation, replay and a synthetic runtime
envelope. They do not qualify the simplified compressor equation or pump/compressor
maps, CO2 phase behavior across a compression train, injection-well injectivity, field
data, or independent B&B/two-fluid accuracy. The CO2 case therefore starts at an
explicit compressor-discharge boundary rather than presenting an unqualified compressor
train as validated.

### Canonical topology to SURF design and cost

`SubseaProductionSystem.createSurfDesignBasis(topology)` derives an immutable
`FieldNetworkSurfDesignBasis` from the same typed nodes and exact `LoopedPipeNetwork`
edge geometry used by hydraulics. It counts production and injection wells, trees,
templates/manifolds, PLETs, PLEMs, jumpers and production/injection risers, and aggregates
the physical jumper, infield-flowline, tie-in, trunkline, pipeline and riser lengths and
diameters. It is a read-only design view, not another graph or solver.

`SubseaProductionSystem.estimateSurfCosts(topology)` routes that basis into the existing
`SURFCostEstimator`. Direct tiebacks now carry zero manifold cost, while multi-template
and multi-manifold layouts price the actual number of distribution units instead of an
implicit single manifold. The detailed `CostEstimateResult` retains the Class 4 estimate
basis, material take-off and a quality flag explaining aggregation. Every canonical
physical edge is now priced separately under its stable equipment tag, exact route length
and hydraulic diameter; the length-weighted getters remain available only as summary
metrics. The hydraulic diameter is a nominal Class 4 cost diameter, not a completed
outside-diameter or wall-thickness design. Different manifold designs, route-specific
installation methods, umbilical routing, material selection, supplier quotations and AFC
cost therefore still require detailed design.

### Route-specific mechanical and installation basis

`SURFCostEstimator.LineDesign` supplements one canonical physical line edge with an
immutable cost/design basis: outer diameter, explicit or screening-calculated wall
thickness, API 5L material grade, design pressure and legacy screening code, installation
method, rigid/flexible construction and insulation type/thickness. Register it by canonical
edge ID with `SubseaProductionSystem.setLineDesign(...)`. The system rejects missing or
non-SURF identities and checks that a rigid OD/wall combination agrees with the hydraulic
inside diameter before costing. Flexible-pipe layer geometry remains supplier-specific and
is therefore not subjected to the rigid steel consistency check.

Rigid routes reuse `PipeMechanicalDesignCalculator` for screening wall thickness and steel
weight instead of duplicating the material-strength table. The resulting existing
`CostEstimateResult`/material-take-off contract records route-specific steel grade, coating,
insulation volume, field welds and installation. Unconfigured routes retain the previous
nominal hydraulic-diameter Class 4 basis, so adoption can be incremental.

```java
SURFCostEstimator.LineDesign flowlineDesign =
    SURFCostEstimator.LineDesign.builder(8.625)
        .wallThicknessMm(8.0)
        .materialGrade("X52")
        .designPressureBar(140.0)
        .installationMethod("J-lay")
        .insulation(RadialThermalLayer.MaterialType.PU_FOAM, 30.0)
        .thermalBoundary(4.0, 300.0, 100.0)
        .minimumOutletTemperatureC(20.0)
        .build();

subsea.setLineDesign("production-flowline", flowlineDesign);
subsea.applyLineThermalDesigns(topology);
for (NetworkConstraint constraint :
    subsea.createMinimumOutletTemperatureConstraints(topology, true)) {
  optimizer.addConstraint(constraint);
}
CostEstimateResult estimate = subsea.estimateSurfCosts(topology);
```

The typed insulation overload is the physical thermal input. The legacy string overload remains
cost metadata and is never mapped to conductivity by name. For a rigid line,
`resolveOverallHeatTransferCoefficientWm2K()` reuses `MultilayerThermalCalculator` with the resolved
inside diameter, wall, typed insulation and configured inner/outer film coefficients. Its result is
on the pipe-bore area basis used by `LoopedPipeNetwork`. A flexible line must provide an explicit
qualified U-value with `overallHeatTransferCoefficientWm2K(...)`; the rigid steel radial stack is not
applied to flexible construction.

`applyLineThermalDesigns(topology)` validates stable edge identity and rigid ID consistency, writes
wall, U-value and ambient temperature to the exact existing `NetworkPipe`, enables the existing
thermal-hydraulic coupling, and leaves per-edge hydraulic fidelity unchanged. Route-varying
conditions use the same immutable line-design identity and the existing `NetworkPipe` profile
implementation:

```java
double[] stationM = {0.0, 2500.0, 5000.0};
LineDesign profiledFlowline = LineDesign.builder(8.625)
    .wallThicknessMm(8.0)
    .heatTransferProfile(stationM, new double[] {2.0, 1.5, 1.0})
    .ambientTemperatureProfile(stationM, new double[] {2.0, 6.0, 10.0})
    .minimumOutletTemperatureC(20.0)
    .build();
subsea.setLineDesign("production-flowline", profiledFlowline);
subsea.applyLineThermalDesigns(topology);
```

Stations are measured from the edge from-node, must start at zero and must end at the exact edge
length. Both station and value arrays are defensively copied, and values are validated before the hydraulic edge is mutated,
and a uniform U-value cannot be combined with a U-value profile. Applying a line design still fails
rather than overwriting a profile already owned directly by the `NetworkPipe`.

The existing discrete `createLineDesignDecisionVariable(...)` path can switch between uniform and
route-profiled alternatives without rebuilding the topology. Candidate registration validates every
profile against the exact edge length. Each optimizer trial clears only candidate-owned thermal
profiles, applies the selected immutable design, and restores the previous uniform/profile state
atomically when the trial is rejected. Profiles already installed directly on the `NetworkPipe`
remain externally owned and fail closed at decision-variable registration. This extends the existing
#4188/#3154/#2941 enumeration path; it does not introduce a second optimizer.

The corresponding solved-design acceptance composes that selector with the existing convergence,
mass-balance, minimum-outlet-temperature and Class 4 CAPEX contracts. On its synthetic 1 kg/s,
5 km single-phase route, the cheaper uninsulated profile arrives at 4.0 degrees Celsius and fails a
25 degrees Celsius constraint; the optimizer selects the more expensive 100 mm PU-foam alternative,
which arrives at 34.998 degrees Celsius. The selected steady outlet independently closes the
plug-flow energy equation to 1e-8 K. This proves transaction/constraint/objective integration, not
project thermal, insulation-vendor, multiphase or cost qualification.

`NetworkConstraints.edgeMinimumOutletTemperature(...)` and the `SubseaProductionSystem` constraint
list evaluate the solved physical outlet in kelvin. They fail closed for an unconverged network,
disabled thermal coupling, stagnant edge or non-finite temperature. `SubseaLineThermalDesignTest`
checks canonical identity, unchanged Darcy fidelity, heat loss to a 4 degrees Celsius ambient and
controlled pass/fail thresholds and an independent plug-flow energy equation at the solved pressure
and mass rate. `SURFCostEstimatorTest` checks both the insulation-thickness trend and the U-value
against an independently assembled cylindrical resistance network.

`PublishedBuriedPipelineArrivalTemperatureAcceptanceTest` adds an open-access cross-model
comparison against Yuan et al. (2023), [doi:10.1002/ese3.1446](https://doi.org/10.1002/ese3.1446).
One effective U-value is identified from the paper's 100 km, 600 mm buried-pipeline case. With that
value held fixed, the unchanged canonical route solver predicts the published 50 km and 150 km
cross-dimensional outlet temperatures within 0.21 K and 0.53 K, respectively. See the
[published arrival-temperature acceptance](PUBLISHED_ARRIVAL_TEMPERATURE_ACCEPTANCE.md) for the
inputs, results and exact boundary. This qualifies steady length scaling with an externally supplied
uniform U-value and buried-depth ambient temperature. It does not qualify soil or fluid-property
prediction, multiphase thermal behavior, cooldown/startup, field arrival temperature or a commercial
simulator.

For a rigid line, `LineDesign.dnvStF101Input(...)` attaches a complete
`DnvStF101PipelineDesignInput`; `LineDesign.onBottomStabilityInput(...)` attaches a complete
`DnvRpF109OnBottomStabilityInput`. `SubseaProductionSystem.assessDnvStF101LineDesigns(...)` and
`assessOnBottomStabilityLineDesigns(...)` validate the canonical edge and OD/wall/ID consistency,
then invoke the existing fail-closed engineering kernels and return immutable typed calculation
results keyed by edge ID. Each result retains readiness findings, standard/input provenance,
review-required status and the assessment when calculation is permitted.
Environmental loads and soil data remain outside the hydraulic topology.

The DNV-ST-F101 input now separates the pressure-containment characteristic wall from explicit
collapse and propagation-buckling walls through `limitStateWallThicknesses(...)`. This prevents a
corroded/tolerance-reduced containment wall from being silently reused for every structural limit
state. An official public DNV 2017 spreadsheet example independently checks the collapse and
propagation equation routes at 257.7 barg characteristic collapse pressure and 0.51/1.76
utilization. That historical equation-level comparison does not qualify the 2021 edition, other
limit states, a project load case or DNV conformity. Unmigrated callers retain the original shared
thickness with an explicit review warning.

No structural value is inferred from hydraulic pressure, depth, material labels or route geometry.
The DNV-ST-F101 route requires an explicit wall thickness and an exact matching OD/wall input;
flexible lines cannot use that steel limit-state contract. DNV-RP-F109 input must carry the exact
hydrodynamic OD plus explicit environmental, hydrodynamic, soil, safety-factor and response-model
evidence. Incomplete input throws before calculation; a valid but overloaded case returns a failed
screening assessment rather than being clipped or approved. Every assessment retains its explicit
engineering-approval-required boundary.

A zero wall thickness still asks the legacy calculator only for a rounded-up Class 4 cost basis. It
cannot be promoted into DNV input. The typed calculations are option-screening implementations, not
clause-complete conformity, installation analysis, flexible-pipe qualification, independent
verification or AFC design.

`SubseaProductionSystem.createLineDesignDecisionVariable(...)` exposes a deterministic list of
complete rigid `LineDesign` alternatives as zero-based categorical indices to the existing
all-discrete optimizer. One transactional selection updates the same canonical edge's hydraulic ID,
explicit wall, optional uniform thermal basis, material/installation/cost basis and attached
DNV-ST-F101/F109 inputs. It does not alter the edge's Darcy-Weisbach, Beggs-Brill or two-fluid model.
Every candidate must carry an explicit wall and the same presence of thermal and screening
contracts; minimum outlet temperature is a design requirement and cannot vary between alternatives.
Flexible-pipe alternatives remain supplier-specific and are rejected by this contract.

Add the returned `createLineDesignScreeningConstraints(...)` constraints to fail closed when a
selected ST-F101 or F109 calculation is blocked, non-finite or above utilization one. The normal
minimum outlet-temperature, hydraulic, conservation and cost constraints/objectives remain
composable. A passing screening candidate still requires engineering review and does not establish
DNV conformity, vendor qualification or AFC approval. Candidate lists are validated before the
initial design is applied, and the selector restores the complete initial route state after
individual candidate evaluation or an all-infeasible enumeration.

### Discrete hydraulic and SURF design

`NetworkDecisionVariable.pipeDiameter(...)` registers increasing physical diameter
candidates on an existing canonical edge. When every registered design variable is
discrete, the existing `NetworkOptimizer` evaluates the complete Cartesian product in
deterministic order, runs the configured edge-local hydraulics, checks normal network
constraints and retains the best feasible candidate. It refuses to start if the complete
design space exceeds `maxEvaluations`, and it rejects mixed continuous-operation and
discrete-design variables so a partial or relaxed search cannot be reported as a discrete
optimum. Use staged design and operating optimization when both are required.

`SubseaProductionSystem.createSurfCapitalCostObjective(topology, weight)` contributes
negative route-specific SURF CAPEX to the same composable objective contract used by
`NetworkOptimizer`. The optimizer therefore changes the diameter on the hydraulic edge,
solves that exact topology, verifies pressure/flow/conservation constraints, and prices
the resulting geometry without rebuilding the field. The synthetic two-route acceptance
case enumerates four designs and selects the least-cost combination that meets delivery:
the long segment is upsized while the short segment remains small. This is deterministic
hydraulic and Class 4 screening evidence, not independent cost or hydraulic qualification.

For a coupled route-design enumeration, register complete candidates instead of an independent
diameter variable:

```java
NetworkDecisionVariable routeDesign = subsea.createLineDesignDecisionVariable(
    topology, "production-flowline", Arrays.asList(smallDesign, largeDesign), 0);
optimizer.addDecisionVariable(routeDesign);
optimizer.addObjective(subsea.createSurfCapitalCostObjective(topology, 1.0e-6));
for (NetworkConstraint constraint :
    subsea.createLineDesignScreeningConstraints(topology, true)) {
  optimizer.addConstraint(constraint);
}
```

`NetworkDecisionVariable.customDiscrete(...)` is the generic adapter used underneath. It preserves
the existing optimizer's complete Cartesian enumeration, evaluation budget and restoration rules;
domain state remains owned by the transaction supplied by the caller. Do not register both a
complete line-design selector and a separate diameter variable for the same edge.

## Live well pressure-rate coupling

`FieldWellNetworkCoupler` binds normal `WellSystem` and `WellFlow` equipment to
free-pressure production/injection well nodes created by
`FieldNetworkTopology.addLiveWellNode`. It does not add a graph, well correlation or
hydraulic solver. In each outer iteration the live well is evaluated at the current
well-node pressure, its rate is applied as a conservative node supply (production) or
demand (injection), and the existing `LoopedPipeNetwork` Newton-Raphson solver updates
the field pressures and flows.

Production `WellSystem` bindings retain their full IPR/VLP calculation and expose the
inner convergence flag, pressure residual and iteration count in the coupled result.
Linear productivity may be supplied on either a standard-volume basis
(`Sm3/day/bar`) or a mass basis (`kg/hr/bar`); the latter is converted with the bound
reservoir fluid composition. The full `BEGGS_BRILL` and `HAGEDORN_BROWN` modes close
the tubing calculation to the pressure imposed by the canonical live-well node. A
minimal coupled setup is therefore:

```java
well.setProductionIndex(500.0, "Sm3/day/bar");
well.setVLPSolverMode(WellSystem.VLPSolverMode.BEGGS_BRILL);
coupler.bindProductionWell("producer", well);
FieldWellNetworkCoupler.CouplingResult result = coupler.run();
```

`FieldWellNetworkCouplerTest` replays the same vertical production case with physically
equivalent standard-volume and mass productivity indices for both full correlations. It
requires identical coupled pressure/rate operating points, an inner wellhead-pressure
residual below 0.1 bar, the configured outer pressure/rate tolerances and conservative
network mass balance. This qualifies unit preservation and numerical hand-off between
the existing well and network solvers for the synthetic fixture; it is not an independent
correlation, fluid-PVT or field well-performance qualification.
The mixed-VLP production regression puts one Hagedorn-Brown and one Beggs-Brill
`WellSystem` behind unequal typed flowline branches, a canonical manifold and one
shared riser. It solves 45 and 65 bara host boundaries from separated low/high
well-node pressure guesses. Acceptance requires both cold starts to reach the same
per-well pressure/rate operating point, every inner well solve to close, the two
branch rates to equal the shared-riser rate, conservative network mass closure and
lower production from each well at higher host backpressure. This is synthetic
implementation regression evidence; it does not independently qualify either VLP
correlation, the fluid PVT, branch hydraulics or a field design.

Production `WellFlow` bindings reuse the selected IPR model in pressure-to-rate mode.
Liquid `InflowPerformance` bindings additionally require
`WellFlow.setProducedMassPerStockTankVolume(kgPerSm3)`: their solved stock-tank liquid
rate does not by itself define the complete wellstream mass supplied to the network.
The factor must come from the selected PVT/separator/recombination basis. Missing evidence
fails the coupled result with `EVALUATION_FAILED` instead of carrying the inlet stream's
seed rate into the network. Gas-standard legacy IPR branches retain their existing basis.
Injection `WellFlow` bindings reuse multi-zone injectivity, zone allocation and
fracture-pressure checks. Configured production drawdown/minimum-BHP constraints and
injection fracture limits fail the coupled acceptance result instead of silently
clipping rate. A well below the configured rate threshold is reported as shut in;
an otherwise pressure-indeterminate zero-flow branch does not claim coupled
convergence.

Simulator-derived Eclipse/OPM Flow state tables join this same path through
`ReservoirStateWellBinding`. The binding updates an existing production `WellSystem`
with proxy pressure, linear oil productivity index and optional WCT/GOR or compositional
fluid data while retaining its inlet stream identity. It owns no graph, hydraulics or
time loop: apply it before `FieldWellNetworkCoupler.run()`, and advance cumulative
production, injection and elapsed time explicitly on the `ReservoirStateModel`.
`GatheringNetwork` remains a reduced-order tree compatibility model and must not replace
this canonical topology for SURF design, mixed-fidelity hydraulics or injection coupling.

Injection coupling fails closed when the well inlet and network fluid do not use the
same thermodynamic model, mixing rule and component identity set. Production source
fluids are registered on their canonical nodes so existing conservative component
mixing remains the owner of commingling. Runtime well objects and fluids remain outside
JSON replay and must be rebound after loading a field definition.

The immutable coupling report includes outer iteration count, maximum rate and
well-node pressure residuals, the hydraulic residual, network mass-balance residual,
and per-well status. `FieldWellNetworkCouplerTest` covers live `WellSystem`, production
and multi-zone injection `WellFlow`, repeated execution with a monotonic host
backpressure response, conservation, shut-in, BHP/drawdown and fracture limits,
incompatible injection fluids, and semantic binding errors. This is integration and
conservation evidence, not independent IPR/VLP, injectivity or field qualification.

`FieldWellNetworkReferenceQualificationTest` adds a narrower independent reference layer:
it reproduces the normalized Vogel curve from J. V. Vogel, *JPT* 20 (1), 83-92,
[SPE-1476-PA](https://doi.org/10.2118/1476-PA), then verifies two unequal live liquid wells
against the equation at their solved canonical-node pressures, including explicit
stock-tank-to-mass conversion and junction closure. `RadialDarcyWaterInjectivityTest` also
checks the embedded IF97 specific volume at 300 K and 3 MPa against Table 5 of
[IAPWS R7-97(2012)](https://iapws.org/technical-guidance/release/IF97-Rev) and bounds the
NeqSim pressure-based viscosity fit against the 298.15 K, 998 kg/m3 point from
[IAPWS R12-08](https://iapws.org/technical-guidance/release/viscosity) within the fit's
declared 0.5% RMS envelope. These are published-correlation/property implementation checks,
not calibrated field injectivity, OEM pump-map/NPSH, fracture, reservoir-history or transient
qualification. Those independent data dependencies remain open.

The report now also retains one immutable `CouplingIteration` for every completed
outer iteration. Each record contains its one-based iteration number, hydraulic
convergence flag, maximum applied/target rate and well-node pressure residuals,
network residual, mass-balance residual and the complete per-well inner-convergence
evidence evaluated at that published network state. The final record must reproduce
the aggregate result exactly; a rejected iteration limit therefore remains auditable
instead of exposing only the last generic message. This is diagnostic history over
the existing fixed-point calculation, not another solver or an adaptive-relaxation
claim.

On base `db7547cd31e5567944fb184578c619c726601bce` with Temurin 17.0.21+9, the
synthetic live `WellSystem` case converged from initial well-node pressures of 55 and
150 bara to 47.418506 bara and 0.03099256 kg/s. The low/high starts required 9/10
outer iterations; their first pressure changes were 7.5815/102.5815 bar, while their
final pressure residuals were below 9e-9 bar and their final rates were identical at
the shown precision. Every accepted record retained an inner-converged well and
network mass closure below 1e-8 kg/s. A separately bounded one-iteration run retains
one rejected record and does not claim convergence. These are deterministic
multi-start and fail-closed numerical checks for this synthetic gas case, not a proof
of global convergence, a tuning recommendation or independent well/field validation.

`FieldWellNetworkConvergenceEnvelopeTest` extends that evidence to shared multiwell
networks without changing the coupler or topology. Three unequal live production
`WellSystem` wells share a manifold/riser/host route, and two unequal live water
injection `WellFlow` wells share one source/header. Each case is solved from separated
low/high initial well-node pressures at outer relaxation factors 0.4, 0.6 and 0.8.
The acceptance contract requires every completed hydraulic iteration and every inner
well calculation to converge, network mass closure below 1e-8 kg/s, low/high-start
agreement at each relaxation factor, and one common operating point across the three
relaxation factors.

On base `1fc0527068d0d6c7b0407f9ecc986dbb362b7422` with Temurin 17.0.21+9,
the production low/high starts converged in 16/17, 9/10 and 6/6 outer iterations for
relaxation 0.4, 0.6 and 0.8. Their converged total applied rates were 0.0635348,
0.0635355 and 0.0635485 kg/s. The injection starts converged in 30/29, 17/17 and 10/10
iterations, with total allocations 0.000310823, 0.000310823 and 0.000310823 kg/s.
The enforced cross-envelope tolerances are 5e-4 bar and 2e-5 kg/s for production,
and 2e-4 bar and 1e-8 kg/s for injection. These are deterministic synthetic numerical
checks of initialization and relaxation robustness. They do not establish global
convergence, recommend a relaxation factor, or independently qualify IPR/VLP,
injectivity, hydraulics or a field design.

### Process-system and optimization integration

`FieldWellNetworkProcessUnit` is the process-equipment adapter for the same coupled
topology. Add it to a `ProcessSystem` before downstream separators, scrubbers,
splitters and compressors. Its fixed-pressure sink streams are stable process stream
identities, so the downstream facility remains connected across repeated optimizer
runs. The unit is solved only when the complete outer coupling result is converged,
all aggregate and per-well values are finite, and every live well reports accepted
inner convergence. Iteration limits, physical well limits or incomplete evidence
therefore leave the unit unsolved instead of exposing a partially accepted candidate.

The adapter exposes the canonical `LoopedPipeNetwork` to `ProcessAutomation` rather
than adding another network-control model. Existing addresses for choke opening,
edge availability, regulator pressure, compressor speed and pump work remain
available under the process-unit name. A copied unit rebuilds the topology definition,
copies the bound `WellSystem`/`WellFlow` objects and rebinds them before execution;
accepted runtime state is not shared with the source unit.

Layered `WellFlow` definitions now survive the serialization-based well copy used by
this adapter: ordered zones, streams, pressure/index inputs, target/fracture/barrier
metadata and stored zone rates belong to the independent copied well. A live-injector
copy regression re-solves the same canonical hydraulic definition, changes only the
copy's reservoir boundary, restores its rate and checks fracture-limit rejection and
mass conservation. Whole-process serialization also preserves internal stream aliases;
independently copied wells do not imply one shared copied reservoir owner. Rebind
external mapped equipment after definition-only JSON copying as before.

Old serialized layered wells omitted their zones entirely. They now fail on reading
with an explicit rebuild-from-inputs diagnostic; non-layered legacy wells retain an
empty extensible list. This repair does not qualify a liquid injectivity law: the
legacy multi-zone path still applies squared-pressure differences to every fluid
and sets the total in gas-standard MSm3/day, despite its older liquid-law descriptions.
An explicit law/rate-basis migration remains necessary before water-injectivity
qualification; do not silently reinterpret existing coefficients or layer-rate getters.

### Explicit liquid injection on the same field topology

`WellFlow.addLiquidInjectionZone` now supplies an opt-in linear **mass** contract:
zone rate is Jm times positive BHP-minus-reservoir-pressure, with Jm in kg/(s bar),
pressures in bara and rates in kg/s. It leaves the legacy squared-pressure/standard-gas
path unchanged. See the [well guide](../process/equipment/wells.md#explicit-liquid-mass-injectivity)
for unit conversion, the executable example and compatibility boundaries. The existing
coupler consumes the outlet mass rate directly; no network solver, topology, pipe-model
selector, reservoir scheduler or optimizer is replaced.

`FieldLiquidInjectionAcceptanceTest` binds two live two-zone wells behind one canonical
fixed-pressure pump and common header. Pure-water SRK/classic is at 298.15 K; supply
pressure is 10 bara and pump discharge is 180 bara with efficiency 0.8. Horizontal
1000/2000 m branches have 0.10 m diameter. Each well has reservoir boundaries at
100/110 bara, explicit coefficients 0.01/0.005 kg/(s bar), and fracture limits
200/195 bara. The tests check the analytical mass law at each solved well pressure,
mass closure below 1e-8 kg/s, allocation, shared `ProcessModel` power, independent
copy/re-solve, fracture rejection/recovery and rate restoration after a 20 bar
reservoir-pressure change. Changing one branch from Darcy to Beggs-Brill and back
retains the graph, well and edge objects and closes the same mass balance. The existing
B&B/two-fluid comparison suite remains the multiphase-fidelity acceptance owner.

The new well path rejects non-liquid/multiphase states and mixed legacy/mass-rate
zone definitions. The inlet owns injected composition, and every repeated solve
revalidates mutable pressure/index/limit inputs. Quasi-steady evaluation is supported;
the dynamic well path is explicitly rejected rather than falling back to legacy physics.
Copying preserves the mass-basis selection. Zone rates are unavailable after a rejected solve.

`RadialDarcyWaterInjectivity` now closes the next software dependency between the separate
injection screen and this live boundary. `InjectionWellModel` and `WellFlow` consume the same
radial-Darcy unit conversion and immutable PVT evidence. The live builder is restricted to
ordinary pure water: it evaluates IF97 volume and the existing IAPWS-fitted viscosity at each
zone's current reservoir pressure, converts Sm3/day to kg/s with the reported IF97 standard
density, and regenerates evidence on every inner-coupling evaluation. The shared-header
acceptance checks branch demand against that evidence, pump-flow conservation below 1e-8 kg/s,
and the expected lower demand after a controlled reservoir-pressure increase. No topology,
hydraulic-model selection, reservoir owner, scheduler or optimizer is duplicated.

These are synthetic analytical and integration checks, not calibrated water-injectivity,
pump-map, fracture, temperature/energy, field or transient qualification. The inherited
shared-reservoir fixture still uses the legacy gas-standard law and extrapolated pump
map; its published numbers are intentionally unchanged. Replacing that fixture requires
an independently justified injectivity range and map operating region, not coefficient
retuning to preserve the old trajectory. Consume #4188/#3154's existing endpoint and
lifecycle evidence when those engineering inputs are qualified; do not introduce a
second evidence store or optimizer.

For a well that can be routed to mutually exclusive separator pressure levels, register
the existing alternative network edges with
`FieldWellNetworkProcessUnit.registerExclusiveRouteSelector(...)`. Automation then
exposes `route.<selector>.selection` as a zero-based discrete input. One verified write
atomically makes the selected edge fully available and every alternative unavailable;
invalid fractional selections are rejected without changing the line-up. A zero edge
availability is an exact closed route in the Newton network solve, while fractional
availability remains a hydraulic derating. The selected HP or LP fixed-pressure sink
therefore feeds back through the same live well/network coupling instead of acting as a
downstream flow split. Copies preserve selector definitions but keep independent edge
state.

The same canonical network exposes a fixed sink's delivery pressure through
`sink.<node>.pressure` as a writable `ProcessAutomation` input in absolute-pressure
units. This is intentionally narrower than the solved `node.<node>.pressure` output:
only a node declared as both `SINK` and fixed-pressure can be changed. Junctions and
free-pressure sinks are rejected, so a separator-pressure action cannot silently turn a
calculated hydraulic state into a boundary condition. Candidate evaluation still has to
rerun the coupled well/network/host model and restore the original pressure before it is
accepted.

For a line-up that changes several edges together, construct named
`FieldWellNetworkProcessUnit.RouteConfiguration` objects and register them with
`registerRouteConfigurationSelector(...)`. Automation exposes
`configuration.<selector>.selection`. Each option lists the controlled edges that are
fully available; every other edge appearing in any option is exactly closed. This
supports direct versus brownfield routes and an option with both paths open as one
redundant loop without rebuilding the topology. Registration rejects missing edges,
duplicate line-ups, selector overlap and a current state that does not match exactly one
declared option. A selection snapshots every controlled availability, applies and reads
back the complete line-up, and restores the snapshot after any failure. Edge geometry,
equipment identity and Darcy-Weisbach/Beggs-Brill/two-fluid selection are never changed.
The focused live-well acceptance case checks direct, higher-resistance brownfield and
dual-path configurations, exact restoration, positive flow in both redundant paths and
network mass conservation. This is synthetic integration evidence, not an outage or
brownfield field qualification.

The same line-up contract is exercised for a live two-zone water injector. Primary,
brownfield and dual-path injection configurations feed one canonical live injection-well
node and preserve the existing `WellFlow` zone allocation contract.
The injection source now includes a typed `FieldNetworkTopology.addPumpWithCurve(...)`
edge backed by the existing `Pump` and `PumpChart` model. The corresponding
`addCompressorWithChart(...)` builder registers an existing mapped `Compressor` on the
same canonical topology. Both builders require an enabled chart before mutating the graph,
preserve the configured model object, stable equipment tag and edge identity, and leave
route-local hydraulic selection unchanged. Fixed-pressure and fixed-differential-pressure
pump builders remain available for screening cases.
The direct `LoopedPipeNetwork` mapped-equipment builders apply the same enabled-chart
precondition before graph mutation. If a configured compressor chart fails during the
network solve, the edge reports non-finite power and an infeasible chart status; it does
not silently continue with the simplified polytropic compressor equations.
Each subsequent evaluation also requires the chart to remain enabled, the compressor's
existing `solved()` contract to pass, and finite non-negative power with positive finite
outlet pressure and temperature. A pressure-target speed search that returns a finite
forward state but misses its target therefore remains infeasible. Rejected results clear
the edge's previous thermal state so later network and shared-power checks cannot reuse it.

Curve-backed pumps apply the same acceptance boundary on every positive-flow evaluation:
the registered `Pump` and enabled chart must still be present. A missing model (including
an unbound replayed curve definition) cannot create a replacement fixed-pressure pump.
All forward pump modes require an active pump, `solved()`, finite non-negative shaft power and positive
finite outlet pressure and temperature. Invalid results and exceptions report `INFEASIBLE`
and `Pump-INFEASIBLE`, invalidate power, head, NPSH and operating-limit residuals, and clear
the previously accepted inlet/outlet thermal state. Configured limits and map identity are
retained so a corrected input can recover through the normal network solve. The explicit
reverse-flow/check-valve and stopped-edge policies remain unchanged.

`MappedPumpAcceptanceTest` exercises accepted, rejected and recovered solves on the same
graph for disabled charts, missing models, unsolved finite results, invalid power/outlet
values and thrown calculations. Recovered demand is 1 kg/s with 1 kW from a controlled
test double; these values test the acceptance contract, not a physical pump benchmark.
`NetworkPumpTest` supplies adjacent real-model curve and fixed-pressure regressions.
This guard does not prohibit chart extrapolation or establish OEM operating regions,
NPSH qualification, injectivity validity or a complete pump constraint envelope.

Keep two different minimum-flow settings separate. The canonical edge's
`setPumpMinimumFlowKgS` records a minimum stable operating flow in **kg/s** and its
violation residual; it does not shut down the pump or create a recirculation path.
The backing `Pump.setMinimumFlow` instead configures a numerical low-flow bypass in
**kg/hr**. The network preserves that configured bypass threshold rather than copying
or converting the stable operating limit into it. A positive-flow evaluation that
bypasses the backing pump is rejected as `INFEASIBLE`, with unavailable power and
thermal evidence, because a zero-work bypass is not a valid pressure-rise calculation.
Lowering the bypass threshold permits a fresh solve on the same graph.

For the default reduced-curve `PumpChart`, speed-changing studies must evaluate the
positive-head-slope diagnostic, high-flow boundary and BEP comparison at the requested
speed. `PumpOperatingStatusTest` verifies their reduced-flow similarity, and
`NetworkPumpOperatingStatusTest` checks speed/demand migration, status propagation and
restoration using one canonical edge and its existing pump. It also checks mass closure,
head/power affinity scaling and canonical host-power aggregation. This is synthetic
integration evidence, not an independently qualified operating envelope; the inherited
shared-reservoir fixture's below-map limitation remains unchanged. The alternative
spline-map implementation and optimization boundary refinement (#4188/#3154) remain
separate workstreams.

Convergence is not operating-envelope acceptance: inspect the stable-flow residual
even when the curve's operating-status label is normal. For an optimization study,
register the existing `NetworkConstraints.edgeFlow` with the stable lower limit and
the separately supplied upper limit, both converted to **kg/hr**, alongside convergence
and other required constraints. `NetworkPumpMinimumFlowTest` exercises below-limit
fixed-pressure and differential-pressure calculations against standalone pumps,
mapped-pump limit changes without changing hydraulics, and explicit bypass rejection
and recovery through shared host-power accounting. The mapped case also checks shaft work
against mass flow times pressure rise divided by physical density and efficiency; the
default fixed-pressure mode instead uses the EOS isentropic enthalpy change. These are
synthetic software and same-model consistency checks, not minimum-continuous-stable-flow, OEM-map, recirculation,
injectivity or NPSH qualification. No new optimizer or automatic acceptance policy is added.

`LoopedPipeNetwork.getPower(...)` aggregates the solved shaft power of its compressor and
pump edges. `FieldWellNetworkProcessUnit` exposes that same demand, and normal
`ProcessSystem` / `ProcessModel` power aggregation includes both standalone canonical
networks and wrapped live well networks. Shared host-power evidence can therefore include
mapped injection pumps and mapped production compressors without copying them into a
parallel facility model. Non-finite rotating-equipment power propagates as non-finite total
demand, and an unsolved network containing rotating equipment likewise reports non-finite
power, so a shared-resource constraint fails closed.

`WellFlow.ReservoirLayer.setReservoirPressure(...)` updates the layer boundary and its
owning reservoir stream together for controlled repeated lifecycle solves. It does not
change injectivity, fracture pressure, composition, topology or hydraulic fidelity. The
synthetic acceptance checks the live pump curve and finite pump power, `ProcessModel`
shared-power visibility, selected-path flow, dual-path flow, zone allocation, fracture limits,
exact route restoration, mass conservation and the expected lower injectivity at higher
reservoir pressure. The curve is synthetic integration input; this is not vendor-map,
injectivity, fracture, outage or brownfield qualification.

The separate field-development `InjectionWellModel` multi-zone water screen uses the same
dimensional radial-Darcy conversion as its single-zone path: m3/s/Pa is multiplied by
`86400 s/day * 100000 Pa/bar`. Analytical tests check the coefficient directly and reconstruct
unequal-zone allocation and total-rate conservation. This deliberately corrects prior multi-zone
values by a factor of `1e10`; persisted results from the old calculation are not compatible and
must be recalculated. The shared immutable law now also drives opt-in live ordinary-water
`WellFlow` pressure-rate coupling; it does not alter topology, hydraulics or optimization. The
multi-zone screen also accepts explicit formation-water viscosity
and volume factor, records both inputs in its result and divides the reservoir-volume coefficient
by the configured reservoir-m3/Sm3 factor. The default factor remains `1.0`, preserving the
established screening result. An opt-in pure-water basis now evaluates each reservoir boundary with
the canonical IF97 specific-volume implementation and NeqSim's IAPWS-fitted viscosity correlation.
It records per-zone pressure, viscosity and reservoir/standard volume factor; rejects temperatures,
pressures and phase states outside its declared 275.15--573.15 K, 1--700 bara Region-1 scope; and
retains the constant-input path as the serialization-compatible default. Official IF97 specific-volume
and IAPWS R12-08 viscosity samples provide independent reference checks. This qualifies the property
calculation only for ordinary pure water within that scope. Saline formation water, field/laboratory
injectivity, relative permeability and fracture review are still required before design or operating use.
Its common-BHP allocation now solves the active accepting-zone set: zones at or above the solved BHP
remain shut in and are removed before pressure is recomputed. Analytical regressions cover an inactive
higher-pressure zone, zero target, and a max-BHP-limited rate shortfall. Results retain requested and
achieved rates together with unconstrained required BHP, applied pressure limit and the limiting flag.
This is conservative steady screening and does not introduce inter-zone crossflow or independent
injectivity/fracture qualification.

The synthetic `FieldToFacilityOptimizationAcceptanceTest` connects two live wells and
well chokes through exclusive per-well routes to distinct 45 bara HP and 30 bara LP
fixed-pressure sinks. Those stable sink streams feed separators, compressor-suction
scrubbers and mapped compressors on a common shaft before a pressure-controlled 100 bara
gas-export boundary. The workflow exercises configured
well/per-route-line/separator/scrubber operating limits, compressor surge/stonewall
evidence, driver and gearbox power, a shared plant-power budget, transactional discrete
route actions, qualified export-pressure evidence, exact action restoration and an
operating-envelope slice. A second deterministic acceptance case instantiates ten live
well chokes, twenty HP/LP route actions, and one reversible HP separator-pressure
action. It verifies complete well, line, vessel,
shaft, shared-power and export-boundary evidence without changing the two-well physical
model or introducing a separate optimizer. The lower
pressure route must reduce well backpressure and increase deliverability. A route
rejected by compressor or other hard evidence remains rejected; the test does not relax
physical limits to obtain a feasible optimizer result.

The common-shaft driver-limited slice also enables fail-closed continuous-boundary
refinement between 70% and 95% choke opening. Every bisection midpoint reuses the same
live wells, routes, separators, scrubbers, mapped compressors, common shaft, driver and
shared-power evaluator. Only converged, finite, fully restored feasible points or explicit
hard/validity rejections tighten the final bracket. The receipt is an advisory bracket,
not an interpolated choke target, compressor-map qualification or operating approval;
discrete HP/LP routing is never bisected.

The accepted multi-slice export also aggregates exact sampled and final refined-endpoint
constraints into a deterministic cross-slice report. Rejecting constraints precede feasible
near-active constraints; feasible screening uses only a dimensionless normalized-margin threshold
with explicit provenance. Source, name, applicable limit, unit, limit role, and limit provenance are
part of the grouping identity, so separator, compressor, shaft, driver, and shared-power evidence is
not blended across incompatible engineering bases. The summary does not add or replace any SURF,
compressor-map, or host-constraint physics.

The ten-well lifecycle acceptance also repeats the exact accepted choke/routing slices, including a coupled choke ×
HP/LP pressure-level route grid and a separate exact HP/LP route × HP separator-pressure grid. The latter contains
six independently evaluated points and exact four-corner cell classifications; it is not a generalized 3D surface or
an interpolation across route selection. The workflow retains the qualified HP-separator
and LP-scrubber alternatives active together. It preserves the same field/network/host evaluator, axes, grids, anchors,
common-shaft, driver and shared-power constraints, then restores both installed-capacity states in reverse order. The
schema-v16 receipt reports sampled constraint-identity handoffs, exact four-corner cell classifications and sampled
perimeter boundary families, and, where both scenarios contain one comparable
continuous boundary, the signed movement of the terminal feasible and infeasible bracket endpoints. The synthetic
early-life case exercises an actual refined bracket comparison; the current-life case retains the tighter shared-power
bottleneck and exercises an installed-capacity-to-host constraint identity handoff. These are advisory sampled/refined
diagnostics, not new compressor/network physics, additive relief predictions, interpolated routes, or permission to
change an operating limit.

### Repeated production periods and moving host limits

`FieldToFacilityOptimizationAcceptanceTest.replaysLifecyclePeriodsWithMovingHostLimits`
reuses the ten-well fixture, one `ProcessModelSimulationEvaluator` and one
`ProcessModelOperatingActionSetEvaluator`. It changes each production well's existing
reservoir inlet stream by -1, -2 and -3 bara relative to its initial pressure; these
are prescribed quasi-steady boundaries, not calculated reservoir depletion or elapsed
time. The lean gas is SRK/classic, 90/7/3 mole percent methane/ethane/propane, initially
330.15 K. All chokes remain at 70%, with alternating HP/LP routes. The graph, edge
hydraulics, map objects, driver ratings and evidence tolerances are not rebuilt or retuned.

| Period | Additional temporary host restriction | Required behavior |
|---|---|---|
| 1 | HP separator gas-handling limit set to 95% of its current inlet mass rate | Fresh vessel evidence rejects the unchanged action vector |
| 2 | LP suction-scrubber gas-handling limit set to 95% of its current inlet mass rate | Fresh scrubber evidence rejects the unchanged action vector |
| 3 | Shared host shaft-power budget set to 95% of current demand | Fresh shared-resource evidence rejects the unchanged action vector |

Before each restriction, the test requires a converged, feasible operating point and
export reduction exceeding 0.1% from the preceding pressure boundary. Every evaluation
must reconverge after restoring its actions and close the field mass balance to
1e-6 kg/s. Power evidence must match the current `ProcessModel` total, including both
production compressors and the mapped injection utility pump. Each period restores
the original host limits and requires a new feasible evaluation. Finally it restores
the reservoir boundaries and checks export recovery within 1e-5 relative tolerance.
Earlier immutable evidence remains historical evidence; it must not be reused as
acceptance of the changed period. New power samples carry new calculation identifiers.
This is a lower-level repeated-solve regression, not reuse of an accepted search across
periods. `ProcessModelOperatingEnvelopeLifecycleStudy` still requires independently
configured period evaluators and fresh optimize/replay/slice evidence as described in
the [optimization guide](../process/optimization/OPTIMIZATION_OVERVIEW.md).

Run the fixture with `./mvnw -Dtest=FieldToFacilityOptimizationAcceptanceTest test`.
Enable the test class's Log4j logger at INFO to retain per-period export in kg/hr and
shared power in kW (the default test logging configuration is silent). Its maps, limits and
depletion steps are synthetic integration inputs. The injection utility here is a
fixed-pressure liquid pumping network, **not** a live reservoir injection well; the
separate `FieldWellNetworkProcessUnitTest` covers controlled live multi-zone injection.
Its `replaysLiveInjectionPeriodsWithMovingHostPowerBudget` case holds the primary route
and synthetic pump curve fixed while raising both zone pressures by 5, 10 and 15 bara.
It updates each layer through `setReservoirPressure`, checks the owning stream is
synchronized, requires injection reduction beyond 0.1% per step, 1e-8 kg/s network mass
closure, normalized two-zone allocation and no flagged fracture risk. Each period's
fresh pump-power evidence rejects a temporary budget at 95% of demand and becomes
feasible again when the budget is restored. Finally the original pressures recover
rate and power within 1e-4 relative tolerance. Run it with
`./mvnw -Dtest=FieldWellNetworkProcessUnitTest test`.

`FieldToFacilityOptimizationAcceptanceTest.createTenWellLifecycleEvidenceJson(cycleId)` is a public test-scope
bridge for the cross-language acceptance workflow. It executes the same independent early/current fixtures and
returns the exact schema-v8 exporter output; Python does not assemble or repair its nested evidence. The executable
`devtools.tests.test_field_to_facility_living_workflow` regression binds that output to a generated living-task cycle and
requires the existing production guard, ledger, promotion, living report and canonical report to accept the same
immutable block. The production-optimization documentation workflow compiles `target/test-classes` and runs this
regression against current source.

These checks establish repeated-solve conservation and expected trends, not vendor-map
qualification, a production forecast, coupled reservoir material balance, optimal
lifecycle economics or transient validation. Durable candidate storage and fresh replay
remain owned by the #4188/#3154 optimization workflow (including merged #4312); this
fixture adds no competing persistence or optimization layer.

Local Linux OpenJDK 17.0.20 execution on 2026-10-15, integrating these tests with
#4342 head `2273331300be18472dc684f6ddadd898b409eb20`, produced the following rounded
values. They are reproducibility observations, not calibrated reference data or new
hard-coded test targets; the acceptance criteria above remain the gates.

| Production pressure decrement (bara) | Export (kg/hr) | Total host power (kW) | Temporary restriction feasible? |
|---|---|---|---|
| 1 | 772.171922 | 49.446343 | No — HP separator |
| 2 | 763.585471 | 49.298065 | No — LP suction scrubber |
| 3 | 755.035017 | 49.149784 | No — shared power |

### Shared-reservoir production and injection acceptance

`FieldWellNetworkProcessUnitTest.conservesSharedReservoirAcrossProductionInjectionPeriods`
connects the existing production and live two-zone injection fixtures to one `SimpleReservoir`.
The reservoir owns all component inventory and its constant-volume, constant-temperature
material balance; the two canonical field networks own pressure/rate equilibrium. A normal
`ProcessModel` combines the production/host and injection `ProcessSystem` areas. The host
compressor and injection pump both use synthetic charts and contribute to one current
shared shaft-power sample. No new reservoir model, scheduler, optimizer or evidence store
is introduced.

The initial reservoir uses SRK/classic at 330.15 K and 150 bara, with 1,000 m3 gas and
100 m3 aqueous phase volumes. The base gas proportions are 90/7/3 methane/ethane/propane;
water is added before resetting the mixing rule and flashing the inventory. Injection
is pure water at 298.15 K, retaining the reservoir's complete ordered component slate
with zero hydrocarbon fractions. Both completion zones receive the same reservoir
pressure; they represent parallel injectivity allocations, not independent geological
reservoirs. The initial injection-node pressure guess is above reservoir pressure so
the initial live well is not shut in. The existing Darcy pipe choices, geometry, route
selectors, injectivity parameters, fracture limits and charts remain unchanged during
the periods.

Each period first runs the normal steady evaluator. A temporary power budget at 95%
of current compressor-plus-pump demand must reject the candidate; restoring the budget
must recover feasibility and produce fresh evidence. Those steady trials must leave
reservoir time and every component inventory exactly unchanged. Only after recovery
does the test transfer the converged production and injection mass rates to the existing
reservoir streams and call `SimpleReservoir.runTransient` once. In particular, the
production `WellFlow` inlet stream's placeholder rate is not the solved production rate.
The explicit component check is

$$n_{i,k+1}=n_{i,k}+\Delta t_k(\dot n_{i,\mathrm{inj}}-\dot n_{i,\mathrm{prod}}).$$

Here $n_i$ is component inventory in mol, $\dot n_i$ is molar flow in mol/s, and
$\Delta t$ is seconds. The 60, 120 and 240 s committed steps close each component to
`max(1e-8 mol, 1e-10 * abs(expected inventory))`; both network mass residuals must be
below 1e-8 kg/s. Following each step, the reservoir-owned producer stream and both
injection-layer pressures feed the next converged solve. Production deliverability
must change in the same direction as reservoir pressure, and injection acceptance in
the opposite direction. Zone allocation, fracture flags, route selection and chart
identity are also checked.

The initial Linux/OpenJDK 17 run produced the following post-step observations. These
small changes are expected for this short, low-rate synthetic case; the conservation
and trend assertions above, not these rounded observations, are the regression gates.

| Elapsed time (s) | Reservoir pressure (bara) | Production (kg/s) | Injection (kg/s) | Shared shaft power (kW) |
| --- | --- | --- | --- | --- |
| 60 | 149.998762 | 0.017727467 | 0.014271266 | 3.004354 |
| 180 | 149.996287 | 0.017726814 | 0.014271868 | 3.004328 |
| 420 | 149.991337 | 0.017725513 | 0.014273199 | 3.004280 |

This is a runnable synthetic coupling example and conservation/trend regression, not
a calibrated reservoir forecast, qualified liquid injectivity law, OEM-map qualification,
energy-balance qualification or timestep-refinement study. Holding accepted rates during
each inventory step is an explicit quasi-steady approximation, not an implicit coupled
transient solve. Reservoir advancement must remain outside steady candidate evaluation;
production/injection physics must not also be advanced through a second network forecast.
Persistent period acceptance and changed-input revalidation remain owned by #4188/#3154
and their existing ledger, including #4359.

### Shared-reservoir accepted-step refinement

`FieldWellNetworkProcessUnitTest.refinesSharedReservoirAcceptedStepsAtCommonTimes`
reuses that same fixture and accepted-step sequence over one day. Four independently
initialized runs use 4, 8, 16 and 32 equal steps (21,600, 10,800, 5,400 and 2,700 s).
Only the time partition changes: reservoir volumes, thermodynamics, topology, route
selection, well laws, synthetic maps, physical limits and solver tolerances are identical.
Every step retains the earlier convergence, shared-power rejection/recovery, unchanged
trial inventory, per-component balance and pressure-response assertions. A second balance
check accumulates component inflow minus outflow from the initial inventory, avoiding
reliance solely on a succession of locally closed steps.

The four common checkpoints are 6, 12, 18 and 24 hours. Actual accepted states are compared
without interpolation or Richardson extrapolation. The dimensionless discrepancy is the
maximum relative difference between adjacent resolutions over pressure, both well rates,
shared shaft power, cumulative production/injection mass and every component inventory,
at every checkpoint. The finer value is the denominator; all quantities are positive in
this fixture. Each halving must reduce this maximum discrepancy by at least 25%, and the
finest pair must differ by less than 0.1%. Differences must remain above 1e-10 so a
roundoff-level comparison cannot be presented as resolved refinement evidence.

On baseline `f5487f2cb13295fb20d30024b8d63697df927997`, Linux OpenJDK 17.0.20 with
The historical `pomJava8.xml` build produced these observations (not replacement
hard-coded targets); Java 8 build support has since been retired:

| Compared step counts | Maximum common-time relative difference | As percent |
| --- | --- | --- |
| 4 / 8 | 0.002058959 | 0.205896% |
| 8 / 16 | 0.001023590 | 0.102359% |
| 16 / 32 | 0.000510329 | 0.051033% |

At 24 hours, reservoir pressures were 148.240896, 148.244626, 148.246482 and
148.247408 bara respectively. The finest run ended at 0.017270646 kg/s production,
0.014731784 kg/s injection and 2.987162 kW shared shaft power. The roughly twofold
discrepancy reduction is consistent with the explicit first-order coupling in this
case; it is not a proof of order or an error bound against an exact physical solution.

This checks the explicit reservoir/network coupling for this smooth synthetic trajectory,
not universal step-size suitability, adaptive local-error control, reservoir forecast
accuracy, two-fluid pipe transients, or transient energy closure. The fixture tests its
declared shared-power constraint; it does not qualify the complete operating envelope of
the synthetic compressor/pump maps or a liquid injectivity law. In particular, the inherited
pump fixture emits below-minimum-tabulated-flow warnings: its curve is extrapolated and
strategy capacity constraints are disabled. Passing refinement does not establish a feasible
pump operating region. Preserve this limitation when reusing the numerical evidence.
Keep #2911's adaptive
state/physical-step-identity policy and #3298's failed transient qualification gate separate.
Lifecycle period-change reporting remains in the #4188/#3154 lane, including #4370.

### Published CR 120-2 pump-map and NPSH acceptance

`PublishedPumpMapInjectionAcceptanceTest` replaces the preceding extrapolated synthetic-map
limitation for one bounded water-injection operating point. It configures the existing `Pump` /
`PumpChart` and typed `FieldNetworkTopology.addPumpWithCurve(...)` edge from graph-digitized
Grundfos CR 120-2 product-curve data (product 95922152, 50 Hz, 2950 rpm, ISO 9906:2012 grade
3B). The six retained points span 20--120 m3/h and include head, pump efficiency and NPSH
required. The public [product-curve artwork](https://www.lenntech.com/uploads/grundfos/95922152/cr-120-2-a-f-a-e-hqqe_curve.png)
provides the model-specific graph; the official [Grundfos CR/CRI/CRN data booklet](https://api.grundfos.com/literature/Grundfosliterature-776429.pdf#page=68)
independently identifies the CR/CRN 120 family, 50 Hz/ISO 9906 curve basis and the head,
efficiency, power and NPSH quantities. The test records graph-reading tolerances of 1.3 m head,
4.5 efficiency percentage points and 0.75 m NPSH rather than treating plotted pixels as an exact
digital data table.

The acceptance fixture uses `SystemWaterIF97` water at 293.15 K, one typed injection source,
the published-map pump, one manifold, two unequal live mass-injectivity `WellFlow` wells and two
Darcy-Weisbach branches. It therefore exercises the same canonical pump, topology, hydraulic
solver and live-well coupler used by the field model. The exact local Temurin 17.0.21+9 run on
2 December 2026 converged at 64.3404 m3/h, inside the digitized map, with 38.9997 m head,
9.72643 kW shaft power, 20.1905 m NPSH available and 1.82030 m fitted NPSH required. Pump status
was `NORMAL` and whole-network mass residual was 0.0 kg/s at displayed precision.

The test independently reconstructs the accepted head from the density-corrected curve and the
shaft demand from

$$P_{shaft}=\frac{\rho g Q H}{\eta}.$$

It separately evaluates the fitted NPSH-required curve at the solved volume rate, requires
$NPSH_a > 1.3 NPSH_r$, closes pump flow against both well branches to 1e-8 kg/s and requires the
coupler's mass residual below 1e-8 kg/s. A second acceptance path checks every digitized point and
the expected decreasing-head, efficiency-rise-to-BEP and high-flow NPSH-rise trends. Run both with
`./mvnw -Dtest=PublishedPumpMapInjectionAcceptanceTest test`.

This is independently traceable **published-curve implementation qualification** and conservative
same-topology integration evidence. It is not an OEM-certified digital curve, witnessed factory
test, vendor selection, minimum-continuous-stable-flow or motor/driver-envelope approval, NPSH3
margin approval, calibrated field injectivity, fracture qualification or transient pump/network
qualification. The linear well coefficients remain synthetic. Before design or optimization use,
replace the digitization with project/vendor data, establish the applicable tolerance and driver
limits, and independently justify the field injectivity range. Feed those accepted bounds into the
existing #4188/#3154/#2941 operating-envelope and optimization contracts; do not add another pump
or optimizer abstraction.

### Published injectivity envelope and fracture-threshold acceptance

`PublishedInjectionWellEnvelopeAcceptanceTest` qualifies two independent public observations
through the existing `WellFlow` / `FieldWellNetworkCoupler` / typed `FieldNetworkTopology`
path. It does not add an injection-well, network or hydraulic abstraction. The first source is the
2020 University of Iceland
[Hverahlid HE-36 step test](https://www.grocentre.is/static/files/GTP/Publications/01mesay.pdf#page=40):
a 40 L/s rate change produced 10 bar on the increasing step and 8 bar on the decreasing step,
corresponding to measured indices of 4 and 5 L/(s bar). With a declared 1000 kg/m3 reference
density, the test maps the 4.5 L/(s bar) midpoint to 4.5 kg/(s bar) and reproduces an
8.88889 bar pressure response within the published envelope. A live single-well canonical
fixture then checks the same explicit pressure-to-mass law, well/branch rate identity and
whole-network mass closure.

The second source is the 2018 Kentucky Geological Survey
[No. 1 Hanson Aggregates Maryville--Basal test](https://kgs.uky.edu/kgsweb/olops/pub/kgs/IC01_13.pdf#page=31).
That separate well had 2020 psi static bottom-hole pressure and fractured at 2689 psi during
2.0 bbl/min fresh-water injection. Exact conversions yield 139.274097 bara static,
185.400024 bara fracture pressure, 5.299576 kg/s and a 0.114894 kg/(s bar) endpoint secant.
The canonical fixture accepts a pressure just below the observed boundary and reports
`FRACTURE_LIMIT_EXCEEDED` just above it rather than silently clipping the calculated rate.
The endpoint secant is a transparent acceptance-fixture mapping, not a claim that the complete
pre-fracture response is linear.

These datasets remain separate; they are not combined into one field or used to transfer
geology between sites. The result is independently traceable public-data mapping and
same-topology integration evidence. It does not qualify geothermal heat transfer or transients,
oilfield reservoir history, salinity/relative-permeability/damage effects, fracture propagation,
project pressure margins or a predictive operating envelope. Replace the declared reference
density, coefficient and fracture threshold with project-specific well-test evidence before
design or optimization. The qualified bounds can then enter the existing #4188/#3154/#2941
constraint and lifecycle contracts without rebuilding the topology; transient qualification
continues separately under #2911/#3298.

## Dependency-ordered continuation

The alternative spline-map pump's BEP/status prerequisite is checked separately from the
default reduced-curve implementation: its efficiency interpolation is at absolute flow,
not constant Q/N. Speed-aware BEP/status now sample that existing efficiency surface and
refresh after map changes. The reference-speed method still uses the first supplied curve,
and the existing 51-point/global-flow scan and extrapolation limitations remain explicit.
Same-network tests cover reference/intermediate speed migration and restoration, physical
work, mass balance and host power with synthetic maps. This diagnostic consistency does
not qualify the inherited shared-reservoir fixture's extrapolated operating region.
Consume the sampled-region transitions merged in #4447 and lifecycle work owned by #4188/#3154
when map and injectivity constraints have an explicit engineering basis; do not create a
second transition detector or interpret a heuristic `OPTIMAL` status as operating approval.

1. Extend the field-scale cases to live `WellSystem`/`WellFlow` production and injection
   boundaries, qualified pump/compressor maps, shared host power/capacity constraints and
   controlled reservoir-pressure updates without duplicating reservoir ownership.
   The canonical multi-edge line-up contract now supports branch/loop outage and brownfield
   actions through #4188/#3154 optimization and is exercised on live production and
   multi-zone injection wells with controlled reservoir-pressure updates. Typed configured
   pump/compressor maps and shared `ProcessModel` power accounting are now supported.
   Ten-well production and separate live two-zone injection periods now have synthetic
   moving separator, scrubber and shared-power acceptance coverage. A shared-reservoir
   production/live-injection case now checks component inventory and accepted-step ownership.
   The one-day shared-reservoir test additionally checks common-time timestep refinement
   for its smooth synthetic trajectory. Its exact accepted pressure, production/injection,
   shared-power and cumulative-throughput samples now map into lifecycle state metrics with
   stable IDs, units and provenance; the persistent guard reconstructs every adjacent-period
   delta. Schema-v8 diagnostics also retain exact added/removed operating-region events and complete
   continuous-boundary receipts across periods without interpolating discrete topology. Each refined
   feasible/infeasible endpoint now carries the exact governing constraint and signed physical
   headroom. Adjacent periods now also expose exact retained, removed, and added rejecting/near-active
   identities without comparing unlike physical units. The ordinary-water radial-Darcy software
   law is now shared by the screen and live `WellFlow` boundary with explicit standard-density
   conversion and conservative network acceptance. The executable ten-well living-task handoff now also binds the
   exact Java selected-objective name, direction, unit, initial value, and accepted value to the task-local reviewed
   baseline before guarded publication; it no longer uses a workflow-only success marker. The same executable case
   now revises its task-local shared-power operating limit, invalidates and supersedes the earlier receipt, reruns only
   the explicitly affected optimization/guard/publication stages, retains unrelated validated work, and links the
   fresh cycle-bound receipt to the invalidated proposal. This exercises #4187 resume/change semantics without adding
   another task-state system or reusing stale simulator evidence. The public HE-36 envelope and
   separate KGS fracture threshold now qualify the explicit liquid mass-injectivity mapping and
   fail-closed canonical coupling over their stated bounds. Linear production PI units and full
   Beggs-Brill/Hagedorn-Brown tubing pressure closure now also retain the same canonical
   well/network operating point across equivalent standard-volume and mass bases. Next replace
   those public acceptance fixtures with project-specific injectivity/fracture evidence and feed accepted
   map-region/driver-limit migrations into these diagnostics
   without creating a second scheduler or optimizer.
2. Qualify steady arrival temperature, DNV-ST-F101 and DNV-RP-F109 route cases against independent
   field, laboratory or commercial-simulator evidence. A public buried-pipeline cross-model length
   sweep now checks the canonical steady route energy equation with one externally supplied uniform
   U-value; it does not qualify soil/fluid-property prediction, multiphase heat transfer or field
   arrival temperature. A public DNV 2017 worked example now
   independently checks the collapse and propagation equation routes and forced their wall-thickness
   bases to be separated; it does not qualify the supported 2021 edition or remaining limit states.
   The F109 static-flotation equation now has an independent comparator against DNV's public
   StableLines v1.7 example (284 N/m minimum submerged weight after rounding), while hydrodynamic
   uplift remains a separate limit state. A fail-closed external-required-weight route also imports
   that example's KP 0 empty and operating requirements (3748 and 5229 N/m) into the same typed
   assessment and checks required against actual submerged weight. This qualifies evidence receipt
   and decision arithmetic, not NeqSim's static model. This public 2017-era comparison does not qualify the
   supported 2021-05 edition plus 2025-09 amendment, generalized tables, soils, environmental
   transformations, or dynamic response. The software contract for staged
   OD/ID/wall/material/installation/insulation/stability alternatives now exists with synthetic
   fail-closed acceptance evidence; independent qualification is still required before design use.
   Then couple qualified alternatives to multi-period lifecycle economics and reduced-order
   surrogates.
3. Coordinate the conservative transient route with #2911 and independently qualify it. Explicit
   source-fluid/enthalpy terms, signed boundary donors and the shared branch/node transaction now
   close storage-node intervals before publication. The algebraic coordinator solves one or more
   coupled common pressures plus per-junction component/enthalpy donors and reports equilibrium
   interphase transfer. Positive integer branch-local subcycles now aggregate mass, component and
   energy ledgers inside the unchanged frozen whole-network transaction. A common-start/common-time
   harness now records direct-tieback, daisy-chain, injection and branched multi-template runtime, accepted
   conservation and complete position-aware profiles while varying outer step, subcycles and explicit branch meshes.
   Its multi-template
   case uses a three-incident algebraic PLEM, with a retained donor-convergence regression and no
   relaxed conservation tolerance. Longer production/injection trajectories now retain topology- and
   quantity-specific three-grid statuses without claiming unresolved sequences converged. The same-topology
   steady B&B/two-fluid comparison now also emits fail-closed three-grid statuses for production and injection
   routes. Its quantity-complete observed-bound receipt can screen declared relative/native-unit tolerances while
   retaining unresolved B&B profiles and two-fluid pressure as non-monotonic blockers. Named tolerance bases now
   aggregate both models over the maintained lean, liquid-rich and CO2-rich composition cases and fail the envelope
   disposition on retained non-monotonic sequences. Next replace the deliberately broad synthetic screens with
   reviewed project/commercial case bases, broaden closure and phase-boundary operating coverage, refine or physically
   explain the retained non-monotonic sequences, and add independent field/commercial comparisons; only then
   consider asynchronous multirate boundary coupling. Enable dynamics only within the quantitatively
   tested scope.
4. Consume the merged canonical field-to-`EngineeringGraph` identity projection in reviewed
   Java/Python builders, agent/MCP routes (#3153) and DEXPI/P&ID/PFD export (#2899/#1332).
   The assessed field BFD projection now retains exact edge coverage and explicit loss
   diagnostics without rebuilding connectivity. The existing engineering-diagram delivery now
   accepts that immutable result and publishes assessed DEXPI 2.0.1 Process XML plus deterministic
   SVG/PDF BFD artifacts while retaining exact hydraulic identity in its evidence manifest. The
   exact-source acceptance runner and hosted workflow now exercise the independent pyDEXPI 2.1
   consumer and strict layout gates on that representative mixed production/injection field. Next
   run a named commercial CAE round trip and accountable drawing review, and route the same
   immutable result through the governed MCP module after #5520 settles. Use synthetic/public
   acceptance cases and retain reproducible results.

Related guides: [production networks](../process/equipment/production_well_networks.md),
[gas network coupling](../process/gas_network_operations.md),
[integrated production](INTEGRATED_PRODUCTION_MODELLING.md), and
[field lifecycle](FIELD_LIFECYCLE_SIMULATION.md).
