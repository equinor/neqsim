---
name: neqsim-production-system-modeling
description: "Build NeqSim models from natural language in Python or Java: reservoir, production/injection wells, SURF templates/manifolds/PLEMs, multiphase flowlines and risers, facilities, utilities and downstream processing. USE WHEN: building reservoir-to-products models, coupled deliverability/capacity and equivalent language implementations. Compose core/community specialists and optional enterprise overlays."
last_verified: "2026-12-19"
---

# Natural-language production-system modeling

Translate the requested system into one explicit topology, physics basis and
executable model in the user's chosen language. Reuse NeqSim Java models through
the Python bridge or directly from Java; do not create a second Python physics
implementation. Load [references/chain-contract.md](references/chain-contract.md)
for stage-specific inputs, APIs, specialist routes and evidence.

## 1. Translate the request into a model contract

Record the objective, requested Python/Java deliverable, steady/transient/time
horizon, production and injection paths, topology and fidelity at each stage.
Extract fluids, well count, routes, geometry, elevations, thermal environment,
facility/utility capacities, export/product requirements and controls. Distinguish
user data, measured/calibrated values, synthetic assumptions and unresolved gaps.
Ask only for missing decision-critical inputs; use labeled synthetic assumptions
when the request permits a demonstration. Do not invent plant or reservoir facts.

Represent every requested stage and interface in the plan. Keep the reservoir,
wells, SURF, flowlines, risers, process, utilities and downstream sections visible,
including stages deliberately outside the requested boundary. A stream chain with
fixed rates does not establish a reservoir-constrained production solution.

## 2. Discover before building

Use `capability_search.py` in a source checkout and runtime MCP search/inspection
for the deployed artifact. Use `agent_search.py` and `skill_search.py` to discover
installed specialists across core, community, enterprise and plugins. Verify
exact constructors, public methods, setup order, units and test assertions.
Follow the core discovery guide `docs/development/AGENT_CAPABILITY_DISCOVERY.md`.

For an oil producer on a tank, `SimpleReservoir.addOilProducer(name)` takes the reservoir oil
phase only. For water cut and gas breakthrough use `addOilProducer(name, CoreyFractionalFlow)`,
set the rate again each step, and match the curves and contacted fractions to data. The
defaults are placeholders.

Choose model fidelity per stage. `SimpleReservoir`, tank/material-balance drives
and decline curves are explicit simplifications. Use the installed reservoir
specialist and an external reservoir engine such as OPM Flow when spatial
reservoir simulation is needed; keep its deck, PVT/VFP interface and provenance.
Do not substitute a tank for a requested 3D model without making that gap explicit.
For gas injection into an undersaturated `SimpleReservoir`, use
`addGasInjector(name, injectionGas)`, or `composition` on the MCP `gasInjector` entry.
`addGasInjector(name)` takes the reservoir gas, and starts with oil when there is none.
Use Beggs & Brill for an applicable steady correlation model, and assess the
current `TwoFluidPipe` qualification for transient/slugging requirements. Neither
an agent name nor source presence qualifies all requested regimes.

## 3. Compose reusable NeqSim objects

- Use one `ProcessSystem` per meaningful process area and combine areas with
  `ProcessModel.add(name, processSystem)`. Preserve named live inlet/outlet
  streams and the canonical model objects for later scenarios and optimization.
- Keep an explicit connection table for reservoir/well, well/manifold,
  manifold/flowline, flowline/riser, riser/host, host/utilities and host/downstream.
  Include direction, fluid identity, composition basis, rate basis, absolute
  pressure, temperature, enthalpy/energy basis and ownership of each boundary.
- Match pseudo-component definitions and reference/standard conditions before
  transferring fluids. Map and verify external PVT/VFP tables explicitly.
- Define which variable is specified and which is solved at each hydraulic
  boundary. Solve deliverability/backpressure consistently; do not independently
  prescribe incompatible rate and pressure at both ends of a well or pipeline.
- Attach utility supply/demand and capacity to the process. Include fuel gas,
  power, steam, cooling/heating and refrigeration when requested. Re-evaluate
  utility limits during operating-point changes instead of applying a final
  aggregate correction to an otherwise infeasible process.
- Preserve export, water-handling, treating, dehydration, NGL/LNG or refinery
  requirements as explicit downstream units/constraints, not prose placeholders.

## 4. Use the requested language with the same physics

| Concern | Python | Java |
| --- | --- | --- |
| Engine | Current NeqSim Java classes through JPype | The same public Java classes |
| Workspace bootstrap | Selected interpreter; `neqsim_init(project_root=...)`, then `ns.*` / `ns.JClass` | Current project dependencies; Java 17 core target |
| Installed runtime | Inspect the installed bridge/JAR version; resolve classes from that artifact | Pin/report the Maven/JAR version used |
| Composition | Same component names, pseudo-components, EOS, mixing rule and phase options | Same definition and initialization sequence |
| Results | Explicit numeric conversion and arrays/units; preserve JVM model objects | Explicit typed results and units; preserve model objects |
| State | Clone before independent scenarios; never share mutable fluid state accidentally | Same cloning and calculation-identity discipline |

Do not assume a Python convenience wrapper covers every Java feature. Resolve
missing wrappers through the bridge's Java class access, inspect the signature,
and test it. Report an unavailable class/runtime instead of silently changing the
model. Do not restart a running JVM to swap JARs inside a study.

When both languages are requested, run the same case specification against the
same engine build, model settings and tolerances. Compare phase split, boundary
streams, rates/pressures, duties/power and limiting constraints. Matching output
formats alone is not language parity. When only one language is requested,
deliver that language and retain a language-neutral case/connection specification.

## 5. Solve and validate the connected system

Establish and validate a base case before optimization. Check component and total
mass conservation at every mixing/splitting/interface boundary, energy balances,
pressure/temperature profiles, phase states, constraints and product specifications.
Check host backpressure against well/network deliverability, shared utility
capacity, and changes in water cut, GOR and reservoir pressure over time.

For transient coupling, state timestep/time basis, event order, inventory and
boundary ownership, synchronization with external engines and failure/rollback
behavior. Check inventory conservation and timestep sensitivity; steady equipment
must not be described as dynamic merely because it is called in a time loop.
For scenarios, reject stale outputs after a failed/nonconverged run.
For live `FieldWellNetworkCoupler` calculations, retain
`CouplingResult.getIterationHistory()` with the accepted or rejected case. Each
`CouplingIteration` binds outer pressure/rate residuals and network mass closure to
the per-well inner convergence evidence at the same published network state. Compare
cold starts and preserve iteration-limit records before changing relaxation or
tolerances; the history diagnoses the existing fixed-point solve and is not an
independent well-model qualification.

For a production `WellFlow` actively using the stock-tank-liquid `InflowPerformance` route
(`usesLiquidInflowPerformance()`),
configure `setProducedMassPerStockTankVolume(kgPerSm3)` before live network coupling.
The factor is the complete produced-stream mass represented by one Sm3 of the selected
stock-tank liquid basis and must come from the case's PVT/separator/recombination work.
The coupler fails closed without it; do not reuse a seed stream rate or infer the factor
from reservoir composition without an explicit surface-separation basis.

For a shared production or injection network, qualify more than one unequal live
well in the same canonical topology. Compare separated low/high well-node pressure
starts at multiple outer relaxation factors, require every published hydraulic and
inner-well state to converge, retain conservative mass closure, and compare the
final per-node pressure/rate operating point both across starts and across relaxation
choices. This is an initialization and numerical-robustness envelope, not permission
to tune around a physical-model error or claim independent field qualification.

Use independent benchmarks and justified tolerances for the intended fidelity.
Measure representative whole-chain runtime and solver work before performance
changes. Preserve robustness, constraints and physical accuracy while optimizing.
Cache immutable case data only; reinitialize/recompute properties when state or
model selection changes.

### Deepwater loops, riser status and correlation calibration

- **Time one coupled solve before planning a study.** A `LoopedPipeNetwork` Newton-Raphson
  over profiled multiphase edges re-runs every Beggs and Brill edge for each residual and
  derivative evaluation. A 100 Pa tolerance with an 80-iteration cap can make one coupled
  solve take tens of minutes and still not converge on 2 000 m risers. Set a tolerance
  inside the measurement noise (about 0.05–0.2 bar), report `getIterationCount()`,
  `isConverged()` and `getMaxResidual()`, and fall back to a marching solve with bracketed
  inlet-pressure inversion when the solve does not converge. Record that fallback as a
  limitation.
- **Riser-to-riser production loops.** With both risers of a loop open, the only unknown for
  imposed well rates is the flow leaving through one riser. Find it with a bracketed secant
  so that the other riser-top pressure matches. A closed riser fixes it. Treat a failed march
  (pressure through zero) as "inlet too low" in the bracket instead of aborting.
- **Infer riser status and line-end pairing from data, not tag names.** Use topside riser
  pressure, temperature and choke position together with the well start-up sequence. Test the
  alternative pairing against measured choke-outlet pressures; the right pairing typically cuts
  the error by a factor of two to five. Cross-check against the operator's network model
  topology (for example a catalogued GAP model).
- **Calibrate in two stages on a split sample:** first the well U-value from wellhead
  temperature, then `PipeBeggsAndBrills.setHoldupMultiplier` / `setFrictionMultiplier`
  (optionally `setHoldupCorrection(PAYNE)`) from choke-outlet or riser-base pressure. Report
  the uncalibrated error, the calibrated error and the validation-day error.
- A profiled Beggs and Brill pipe may carry the `TUBING` edge role in `FieldNetworkTopology`.

### Tuning a GAP-style well and flowline network to plant data

For wells commingling in a shared flowline with measured choke drops, use `FlowlineWellGroup` with `WellstreamRecombiner`
(see `docs/process/equipment/networks.md`). Step order that worked on Njord A 2026 data: mask wells that are shut in
(`Well.setActive(false)`), recombine each well at its measured GOR, water cut and lift gas, apply measured choke drops,
reset the reservoir pressure with `InflowPerformance.calibrateReservoirPressure(pwf, rate)`, then tune tubing and flowline
friction multipliers to the measured pressures and use `Well.setReferenceRate` for wells on a non-monotonic lift curve.
Calibration parameters fitted to single data points are exactly determined, so check them on a hold-out window.

For an existing composition use `WellstreamRecombiner.Wellstream.fromFluid` (stock-tank oil required).
Use formation GOR only with `Well.setFixedLiftGas(rateSm3PerDay, gas, measuredDepthM)` after setting tubing.
For `InflowPerformance.backPressure` use a liquid-basis C in this group: divide gas C by formation GOR times
the oil fraction of liquid. Check `Result.getStatus()`; never calibrate against `NO_OPERATING_POINT`,
`ALL_DEAD` or `NOT_CONVERGED`, and review `MARGINAL` separately.
Verified 2026-12-08: the Java class reproduced a Python reference model to 0.0 % in rate for 14 wells on 11 flowlines;
that is a port check, not a validation against GAP.

## 6. Deliver and improve

Deliver the runnable script/classes or executed notebook, case inputs, connection
table, canonical model object, results with units, validation evidence, version,
assumptions, gaps and limitations. Use the existing task/report workflow for
formal studies. Track verified implementation/documentation gaps upstream under
existing user authorization; search first to avoid duplicate issues.

Keep generic workflows and public/synthetic examples in core/community. Keep
company data connectors, governed assets, policy overlays and plugin distribution
configuration in their private owning repositories. Enterprise extensions may
supply verified inputs or specialist methods; they must preserve the public
model/interface contract and remain optional for a public synthetic case.
Read only the enterprise materials authorized and available in the session.
