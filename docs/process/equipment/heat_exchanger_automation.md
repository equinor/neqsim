---
title: Heat exchanger automation with native P&ID and DEXPI
description: Automatic actual instrumentation, conservative fluid and wall dynamics, and source-bound PID tuning for a two-circuit exchanger.
---

# Heat exchanger automation with native P&ID and DEXPI

`HeatExchangerAutomationWorkflow` connects the existing native instrumentation,
controller, canonical P&ID, DEXPI 2.0.1 and drawing exporters. The same live TT,
PID and utility valve objects drive the simulation and the engineering package.
The native four-port exchanger drawing keeps the process and utility circuits
separate, including actual upstream valves and stream-mounted measurements.

The complete executable natural-gas/reference-water example is
[`HeatExchangerAutomationWorkflowTest`](../../../neqsim-process/src/test/java/neqsim/process/engineering/HeatExchangerAutomationWorkflowTest.java).
Its tests build, instrument, export, reload, tune and revise the public example;
the test data are illustrative study inputs.

## Automatic workflow

1. Build the two feeds and an actual `ThrottlingValve` on the utility inlet.
   Give every material stream and equipment item a unique tag. Put the feeds,
   valve and exchanger in that execution order in a `ProcessSystem`.
2. Use `HeatExchanger` for the two-circuit thermal model. Supply wall
   mass and heat capacity, nominal fluid volumes, area and both film coefficients.
   Enable `setDynamicModelEnabled(true)` before instrumentation and the initial run.
   Use reference water or seawater for the utility as described in
   [reference cooling water](reference_cooling_water).
3. Call `HeatExchangerAutomationWorkflow.instrument` with the actual exchanger
   tag, utility valve tag, project identity and `Settings`. It initializes the
   thermal state and creates nine actual devices: TT and PT at all four ports,
   plus an FT at the utility inlet. A native outlet-temperature TIC manipulates
   the existing utility valve. Settings allocate two adjacent numbers per circuit.
4. Build the current canonical graph with `PidNativeControlSystem.fromProcess`
   and explicit bindings with `PidNativeControlSystem.bind`.
5. Call `HeatExchangerControllerTuning.tune` with a `Definition` containing the
   controller tag, temperature target, timestep, duration, final hold window,
   temperature tolerance, maximum thermal residual and an array of Kp/Ti/Td
   candidates. Each candidate runs the actual native loop on an independent
   process copy. Read the candidate failures, traces, saturation and response metrics.
6. Apply an accepted recommendation through `applyRecommendation` with an
   explicit new revision. Reimport the graph and bindings after revision.
7. Call `HeatExchangerAutomationWorkflow.export` with explicit DEXPI provenance,
   a new output directory and the optional executed tuning result.

The initial automated loop uses Celsius, engineering-unit PID gains and a
5–100% valve range. It assumes increasing cooling-water flow reduces the
controlled outlet temperature. Verify this physical sign and valve authority for
the actual case. A heating service, cascade loop, split range, bypass or another
actuator needs its own explicit design rather than this cooling-loop helper.

## Thermal model and units

With thermal dynamics enabled, `HeatExchanger` defaults to one cell containing
two completely mixed, single-phase fluid inventories and a metal wall.
`setThermalCellCount` selects up to 32 equal-area cells in counterflow for both
`run` and `runTransient`. Stream 0 flows from the first cell to the last and
stream 1 in the opposite direction. For each fluid $i$ in a cell,

$$
M_i\frac{h_i^{n+1}-h_i^n}{\Delta t}
=\dot m_i(h_{i,\mathrm{in}}-h_i^{n+1})
-K_i(T_i^{n+1}-T_w^{n+1}),
$$

where the inlet enthalpy is taken from the adjacent upstream cell, or from the
connected inlet stream at the boundary. For each wall cell,

$$
M_w C_w\frac{T_w^{n+1}-T_w^n}{\Delta t}
=\sum_i K_i(T_i^{n+1}-T_w^{n+1}),\qquad K_i=\alpha_i A.
$$

Each cell receives an equal fraction of the configured fluid volumes, wall mass
and heat-transfer area; the film coefficients are the configured constant values.
The nonlinear backward-Euler solve evaluates actual NeqSim enthalpy and Cp,
using a bounded Newton iteration and EJML. The reported thermal ledger includes
both fluid enthalpy inventories and the wall. The default is a constant-pressure thermal
model, with mass flow in kg/s, enthalpy in J/kg, wall Cp in J/(kg K), area in m²,
film coefficients in W/(m² K), nominal volumes in m³ and time in seconds.

`run` initializes each fixed fluid mass from its local solved density and nominal
volume. Changing the cell count after initialization requires a new `run`.
`getWallTemperature` reports the equal-mass wall-average temperature.
The volumes are initialization inputs; constant geometric volume,
thermal expansion and pressure evolution are not solved. Zero nominal fluid
volume gives an algebraic fluid node. Zero flow requires positive holdup on that side.
By default pressure is fixed. Composition, salinity and supported thermodynamic model parameters
remain fixed during transient execution. Reinitialize deliberately with `run`
after changing the inventory basis. The audited fluid classes are `SystemSrkEos`,
`SystemPrEos`, `SystemWaterIF97` and `SystemSeawater`, with classical cubic-EOS
mixing for the EOS fluids. Other classes and mixing rules fail closed.
Composition comparison accepts mole-fraction roundoff below 1e-9, which arises
when the flow of a connected stream is reset every interval.

### Imposed pump or header pressure

Call `process.validateSetup()` before stepping. For direct stream connections
from a dynamic pump to a fixed-pressure thermal exchanger, the warning names
both units and the zero-based side. For other headers check the boundary
manually. A pump operating at constant pressure remains compatible.

For a single-phase circuit with an externally imposed pressure, configure
the exchanger before initializing its inventory.

```java
hx.setDynamicModelEnabled(true);
hx.setThermalVariablePressureEnabled(true);
hx.run(); // Initialize at the original pressure before changing the pump target.
UUID id = UUID.randomUUID();
pump.runTransient(0.5, id);
hx.runTransient(0.5, id);
double pressureWorkJ = hx.getLastThermalBalance().getPressureWorkJ();
```

Each side follows its own inlet pressure uniformly. Equal inlet and outlet
mass flows keep cell masses fixed. The effective cell volume follows density,
so this model assumes a compliant inventory. For each cell the solver adds
`(mass / startDensity) * (endPressurePa - startPressurePa)` to the enthalpy
balance. This first-order approximation to the integral of V dP is positive
for compression. The residual is the change in fluid enthalpy plus wall energy
minus net advected enthalpy and minus this pressure term. Pump shaft work
already enters through the inlet state.

Refine the timestep for rapid changes. The model excludes pressure loss,
rigid-volume mass redistribution and phase changes. Equilibrium cells are
incompatible. Switching pressure mode requires reinitialization. The pump
regression uses synthetic n-heptane data and checks numerical closure only.

### Second-order cells

The default cell drives film heat transfer with the cell (outlet) temperature.
It is monotone but first-order accurate in the number of cells.
`setThermalSecondOrderCellsEnabled(true)` replaces $T_i$ in the film term with

$$
\theta_i T_{i,\mathrm{up}}+(1-\theta_i)T_i,\qquad
\theta_i=\min\left(0.5,\;0.5\,\frac{\dot m_i c_{p,i}}{K_i}\right),
$$

where $T_{i,\mathrm{up}}$ is the temperature of the upstream cell (or the inlet
stream), $c_{p,i}$ the inlet heat capacity and $K_i$ the film conductance of one
cell. Well-resolved cells use the arithmetic mean and are second-order accurate.
The weight falls to zero at low flow, so a stagnant cell relaxes to its wall
temperature and an outlet cannot overshoot the wall. Storage terms, the wall
balance and the first-law receipt are unchanged.

### Condensing and evaporating streams

By default every cell must stay in the single phase of its inlet; a phase change
is rejected. `setThermalPhaseEquilibriumEnabled(true)` selects homogeneous
equilibrium cells: each cell keeps the overall inlet composition and pressure and
is flashed at its temperature, so its specific enthalpy includes latent heat.
All phases leave a cell together. Slip, liquid accumulation, drainage and
pressure drop are not modelled, and cell masses stay at their initialized
values. The Newton iteration then uses a central difference of flashed enthalpy
($\pm 0.02$ K) and stops at an energy residual of $10^{-8}$ of the largest
possible duty, because an iterative flash returns enthalpy with finite accuracy.
Changing either option after initialization requires a new `run`.

Measured on a wet-gas cooler (12-component Peng-Robinson gas at 113.5 bara cooled
from 161 to about 50 °C by a water/glycol stream, water condensing near the cold
end; 2026-12-11): the default scheme gave gas outlet temperatures 59.8, 55.6 and
53.3 °C with 8, 16 and 32 cells; the second-order scheme gave 50.96, 50.97 and
50.98 °C. The receipt residual stayed below $10^{-6}$ of the enthalpy passed
through the exchanger per interval. Use the second-order scheme for counterflow
exchangers unless the first-order result has been refined to convergence.

The configured steady NTU/UA specification is retained but inactive in thermal mode;
the two film coefficients and area govern thermal transfer. One cell is a mixed
model and is not a counterflow approximation at high NTU. More cells introduce
spatial discretization error: demonstrate cell and timestep refinement for each
application. The model excludes pressure drop and hydraulic hammer; phase change
is included only with the equilibrium option above. It does not automatically
vary film coefficients with flow; set them before each interval when the flow
dependence matters. Disable thermal
dynamics to use the default steady specification. Plant-specific volumes, wall
mass, valve travel and controller settings must be sourced or clearly identified
as assumptions; numerical refinement does not establish field validation.
`HeatExchangerEquilibriumCellsTest` exercises both options.

## Evidence, repeatability and restart

`getLastThermalBalance` exposes interval accumulation, boundary energy, pressure work and
residual in joules. Reusing a physical UUID recomputes from that interval's
retained start state and advances the clock once; use a new UUID for each next
interval. Changing the duration for an existing UUID is rejected. Native
snapshots restore the existing outlet objects and retained physical interval.

For dynamic continuation, save the process with `saveToNeqsim` and reload with
`NeqSimXtream.openNeqsim`, casting the returned object to `ProcessSystem`.
`ProcessSystem.loadFromNeqsim` intentionally calls `run` and reinitializes steady
state, so it is not a dynamic-restart operation.

Tuning freezes the complete serialized source process after normalizing only
the selected controller's gains and setpoint on an isolated copy. This includes
thermodynamic parameters, controller history, sensor sample holds, valve state
and all process clocks. Changed source state or non-tunable policy invalidates
the evidence. The hash is a same-build state guard, not a durable cross-version
interchange identifier. Candidates share one frozen initial state and differ
only in the declared gains and target.

Acceptance requires the declared final hold window and thermal residual limit.
The lowest integral absolute error among passing candidates is recommended.
No passing candidate gives `NO_ACCEPTABLE_CANDIDATE`. A recommendation covers
the declared case and timestep; establish refinement and disturbance/saturation
performance for a plant-specific tuning study.

## Coordinated package

The exporter prepares a private package and moves it to a new directory, using
an atomic move where supported. It includes native PFD/P&ID PDFs,
SVG and layout companions, DEXPI XML, canonical P&ID, explicit object bindings,
automation registers, saved native simulation model, thermal configuration,
manifest and optional tuning trace/readback. The tuning receipt states whether
the exported actual gains match the tested candidate.

DEXPI carries typed plant and signal identities. The full executable control
policy and transient settings remain in the coordinated canonical sidecar and
native model; XML alone is not PLC parameter transfer. Import/export and
simulation validation do not establish receiving-tool or hardware qualification.

Missing line design, relief sizing, valve fail action and safety functions remain
explicit HOLD items. Automatic basic instrumentation does not infer those design
requirements or construction approval. See the existing
[heat exchanger models](heat_exchangers) for other thermal formulations.


## One exchanger in both execution modes

Use the existing `HeatExchanger` with `setDynamicModelEnabled(true)`; the default remains the
existing steady specification, including NTU/UA, rating, approach-temperature and specified-outlet
paths. Enabling thermal dynamics selects the two mixed fluid inventories and metal wall on the
same object. `run()` then establishes that model's steady equilibrium, and `runTransient(dt, id)`
advances its coupled backward-Euler enthalpy balances. Film coefficients and area govern this
thermal model. The configured steady UA is retained for returning to the default mode and is
reported separately as `steadyOnlyUaWPerK` in its thermal configuration.

Changing mode clears thermal inventory, repeated-interval history and steady caches. It preserves
stream objects, instrumentation references, the internal calculated `heatDuty` port and all tags.
The first transient interval initializes inventory from the currently published outlet temperatures
on the live inlet pressure/composition basis. To start instead from the thermal model's equilibrium,
call `run()` after enabling. Disabling returns to the established steady calculation; a subsequent
enable starts a new inventory. Thermal mode requires positive wall capacity, film coefficients and
area, nonnegative nominal fluid volumes, nonnegative flows and fixed composition.
The default uses fixed pressure and a single phase on each side. External or specified heat boundaries are rejected before changing the mode.

Snapshots cover the concrete enabled exchanger, both outlets, inherited heater specifications,
utility specification and internal port result. Unsupported subclasses, mutable rating calculators,
runtime capacity constraints and external energy connections fail closed. A deep `copy()` creates
an independent participant identity; saved process state retains its identity for continuation.
Legacy Java-serialized exchangers acquire a unique identity when first accessed.

Dynamic monitoring reports `thermalModel`, `configuredSteadyUAvalue` and the accepted
`thermalBalance` receipt. Steady-only effectiveness, duty ratio and active UA are omitted while
thermal mode is enabled. This avoids stale NTU values and keeps the JSON valid. Nonlinear solves
target a maximum equation residual of 1e-5 W, relaxed at sub-second steps only to retain a 1e-5 J
per-equation energy budget when temperature updates reach floating-point resolution.


Initialize the selected mode before observing the ML state vector or capturing its feature names.
Thermal mode reports `wall_temperature` in K instead of the steady UA/effectiveness features; its
feature order stays stable across subsequent timesteps. A mode change requires `run()` (or the
first thermal `runTransient`) before observation, so arrays never expose stale undefined effectiveness.


Steady observation vectors omit an undefined effectiveness for specified-outlet or approach-temperature calculations.
