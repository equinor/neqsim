---
title: Source-term platform implementation status
description: Delivered capabilities, evidence boundaries and remaining acceptance criteria for the supplier-neutral live source-term platform tracked in issue 3860.
---

# Source-term platform implementation status

Tracking issue: [#3860](https://github.com/equinor/neqsim/issues/3860).
Implementation scope and consumer validation as of 2026-12-14; this does not confer qualification or replace domain review.

## Delivered foundations

Architecture proposal [#3861](https://github.com/equinor/neqsim/pull/3861) is merged.
Physics [#3867](https://github.com/equinor/neqsim/pull/3867), exchange contract
[#3868](https://github.com/equinor/neqsim/pull/3868), and live integration
[#3870](https://github.com/equinor/neqsim/pull/3870) reached `master` through merge commit
`b08d8bb59a95cf52e0565fab5c368c5548a9f27f`. The latter two merged into the physics branch first.

The current implementation includes:

- Opt-in homogeneous-equilibrium short-opening physics, immutable inputs/results,
  explicit thermodynamic stations and required closure checks.
- A separate prescribed-slip short-opening model retains the HEM thermodynamic station while
  partitioning kinetic energy between exactly one gas and one liquid phase using a caller-declared
  velocity ratio. It exposes phase densities/velocities and enforces phase-area and kinetic-energy
  closure. It does not infer slip, entrainment or finite-rate phase transfer and remains unqualified.
- A bounded vertical-upward drift-flux short-opening model predicts gas/liquid slip from the
  Zuber-Findlay relation and Harmathy bubble drift velocity while retaining HEM thermodynamics.
  It requires one gas and one liquid phase, explicit positive interfacial tension in N/m, gas area
  fraction at most 0.80, and simultaneous drift-flux, phase-area and kinetic-energy closure. It
  remains unqualified and does not model entrainment, finite-rate phase transfer, annular jets or
  solids.
- A separate finite-rate phase-split sensitivity model applies an exact first-order relaxation
  from the upstream gas mass fraction toward the equilibrium station value before using the same
  bounded drift-flux closure. It requires explicit relaxation time, residence time, interfacial
  tension and parameter provenance; retains overall component fractions and stagnation-energy
  closure; emits timestep-independent analytical and refinement evidence; and fails closed outside
  one-gas/one-liquid bubbly/dispersed scope. It is not component-selective kinetic prediction or
  experimental qualification.
- A component-selective finite-rate sensitivity model applies caller-declared first-order time
  constants to each component's gas-held mass, reconstructs explicit gas/liquid compositions with
  exact overall component conservation, and retains the same bounded drift-flux and stagnation-
  energy closures. Equal component times recover the uniform phase-split model. The parameters are
  not predicted transfer coefficients, and the model excludes interfacial heat transfer,
  entrainment, droplet area, annular flow, solids and experimental qualification.
- An explicit Ranz-Marshall spherical-dispersion correlation now predicts component external-film
  coefficients and relaxation times from caller-declared SI diameter, continuous-phase density and
  viscosity, relative velocity and component diffusivities. It enforces `Re < 200` and `Sc < 250`
  without defaults or clamping, recovers the stagnant-sphere analytical limit, and couples
  gas-bubble cases to the component-conservative vertical drift-flux release model. The correlation
  exposes liquid-droplet coefficients. The gas-bubble adapter still rejects droplet morphology;
  a separate prescribed-droplet adapter now accepts explicit diameter, gas properties, gas-to-droplet
  relative speed and residence time, closes component inventories, phase area, kinetic energy and
  stagnation energy, and fails closed above liquid area fraction 0.20, Eotvos 4, Weber 12, Reynolds
  200 or Schmidt 250. It does not predict droplet hydrodynamics, breakup/coalescence, entrainment,
  annular flow, interfacial heat/latent kinetics or experimental qualification.
- A predictive vertical bubble transfer-zone adapter now derives a conservative bounded spherical-
  bubble $d_{32}$ proxy, resolved gas/liquid relative speed and gas residence time from explicit SI
  transfer-zone geometry and the existing drift-flux phase velocities. It iterates Ranz-Marshall
  component transfer and the component/energy-conservative release path to a checked fixed point,
  fails closed on correlation range or convergence violations, and retains schema-valid frames from
  both process containers. It remains an `UNQUALIFIED` screening closure without a population
  balance, entrainment, heat transfer, solids or experimental qualification.
- Versioned deterministic JSON, NDJSON and reduced CSV, bundled JSON Schema,
  source identity, provenance and machine-readable failure/lifecycle states.
- Steady runs, external capture and native dynamic stepping for `ProcessSystem` and
  `ProcessModel`, including real separator dynamics in tests.
- [Weighted uncertainty ensembles](source-term-uncertainty), retaining failures and refusing
  unconditional statistics for incomplete ensembles, with schema-compatible case frames.
- Explicit ideal-gas and legacy-screening adapters. The ideal-gas path has no silent property
  defaults; the compatibility path reports `SCREENING_ONLY` and unresolved station semantics.
- [Coupled inventory depletion](coupled-release-inventory) through native process dynamics,
  with component/energy/volume closure, atomic unit updates, receiving-pressure event location,
  timestep-refinement evidence and schema-validated frames from both process containers. The
  compatibility API remains single-gas; an explicit phase-selected API supports equilibrium
  gas, oil, generic-liquid and aqueous withdrawal without inferring entrainment or phase fallback.
- Opt-in cylindrical inventory geometry now derives live liquid level and gas/liquid interface area
  from phase volumes, confirms that the declared withdrawal phase occupies the opening, and fails
  closed inside a caller-declared unresolved interface/entrainment band. It supports vertical and
  horizontal cylinders with one gas and at most one material liquid phase. It is an assessment
  gate, not a predictive entrainment, wave, slip or finite-rate transfer model.
- A separate opt-in retained-phase inventory keeps gas and liquid component masses independent,
  applies provenance-required two-way fugacity-film transfer over the live cylindrical interface,
  limits every donor component, withdraws the selected phase composition/enthalpy, and solves common
  pressure from rigid volume without reflashing the committed partition. The compatibility path solves
  one common temperature from total energy; an explicit sensitivity path solves separate gas/liquid
  temperatures from independently conserved phase energies and equal-and-opposite prescribed interfacial
  heat transfer. It retains phase-energy, latent-energy and component-transfer diagnostics, atomic
  rollback, receiving-pressure events, both process-container paths and timestep-refinement evidence.
  The coefficients remain prescribed inputs; the model fails closed on phase disappearance and is not
  predictive heat/mass transfer, entrainment or experimental qualification.
- CPA inventory consumer regressions add gas/aqueous withdrawal, caller/export isolation,
  rejected-substep rollback and replay, nearby-temperature timestep refinement, and both native
  process-container paths. A prescribed test flux isolates bookkeeping; it does not qualify
  discharge rates or phase disappearance/reappearance. The physical-slot lifecycle in
  [#4310](https://github.com/equinor/neqsim/issues/4310) remains an explicit dependency.
- Analytical gas limits, dense-fluid conservation and flashing, multicomponent, lifecycle
  and contract regressions in focused CI.
- Guarded same-EOS continuation for the previously unresolved propane/butane entropy root,
  with nine nearby mixture cases, a separate saturation-path comparison, inventory scaling,
  back-pressure sensitivity and retained schema/benchmark evidence. Model version `1.2.6`
  preserves the acoustic warning and `UNQUALIFIED` evidence boundary.
- Mixture-specific, fail-closed equilibrium-solid and hydrate applicability assessment at the
  resolved upstream, throat and ambient-expanded stations. Detected risk is `UNSUPPORTED`;
  an unresolved required assessment is `INVALID`. A separate opt-in pure-CO2 model now resolves
  a bounded equilibrium gas/dry-ice ambient station below the triple pressure after proving its
  solid-free restriction rate is choked. It reports explicit phase/component fractions and closes
  entropy and stagnation energy, but does not add mixture solids, restriction solids or particle
  transport physics.
- A separate selected-solid mixture adapter now accepts a caller-declared pure-solid component and
  solid-free restriction pressure for a water-free, choked short opening. It solves the ambient
  selected-solid TP equilibrium against upstream entropy, exports EOS phase/component fractions,
  closes stagnation energy and independently refuses another stable solid. Analytical evidence
  spans 40--90 mol% CO2 methane/CO2 feeds. Discontinuous entropy roots, for example in ethane/CO2,
  are empty `INVALID` results. It does not support water, solid at the restriction or particle physics
  and remains `UNQUALIFIED`.
- A separate ideal-gas Fanno model for quasi-steady, one-sided full-bore release through a
  constant-area pipe with explicit length and specified Darcy friction. The same immutable
  geometry reaches steady/live process frames and coupled inventory depletion; short-opening
  models reject it rather than ignoring it.
- An EOS-backed real-gas Fanno model covers the same bounded quasi-steady, one-sided,
  constant-area geometry while retaining EOS density, caloric properties and acoustic speed at
  every numerical state. It conserves mass flux and stagnation energy, matches an unchoked
  receiver, and fails closed on phase appearance. It explicitly excludes transient waves, line
  packing and non-equilibrium multiphase physics.
- A separate one-dimensional perfect-gas finite-volume process unit now resolves finite-speed
  decompression and line packing for a closed-end pipe discharging to a constant-pressure receiver.
  It conserves pipe-plus-discharge mass and total energy, uses CFL-limited substeps, exports the
  exact committed boundary flux through both process containers, and retains grid-refinement
  evidence. It is a calorically perfect-gas model, not a real-gas or multiphase qualification.
- An EOS-backed single-gas finite-volume process unit applies the same conservative transient
  boundary while recovering cell pressure, temperature, phase state and acoustic speed through
  NeqSim volume/internal-energy flashes. It retains exact pipe-plus-discharge mass and total-energy
  accounting, both process-container paths, dilute-limit and grid-refinement evidence, and fails
  closed on phase appearance or detected/unresolved solid risk. An additive boundary couples a
  finite rigid, adiabatic, perfectly mixed upstream gas vessel to the first pipe cell with the same
  conservative interface flux. Vessel plus pipe plus discharge mass and total energy close, and
  provenance, nearby-volume and CFL-refinement evidence are retained. It remains unqualified and
  includes an optional distributed constant-$U$ heat boundary to a fixed external temperature and
  a typed finite-capacitance wall with separate prescribed gas-side and environment-side
  coefficients. Gas, wall, vessel plus discharge energy closes against accumulated environment
  heat; internal gas--wall heat, wall storage, thermal direction, compatibility, provenance and
  CFL refinement are tested in both process containers. A cylindrical adapter derives outer-area
  conversion and wall capacity from explicit geometry, density and specific heat, and rejects the
  lumped model at $Bi\geq0.1$ while retaining all inputs in provenance. A separate two-node
  cylindrical boundary divides the annulus into equal-volume control volumes, derives the exact
  cylindrical resistance between node centroids, retains separate inner/outer temperatures and
  conserves gas, both wall nodes, vessel, environment heat and discharge energy. A separate bounded
  2--20-node steel-wall factory extends the same equal-volume finite-volume construction, exposes
  defensive radial geometry/capacity/conductance/temperature arrays and retains deterministic
  provenance. Its 2/4/8/16-node receipt closes total energy and demonstrates monotone radial
  refinement with decreasing error against the finest mesh; this is numerical evidence, not independent material or wall-temperature
  qualification. The two-node wall additionally offers an opt-in local smooth-tube internal gas-film calculation
  from EOS transport properties, with bounded laminar/transition/Gnielinski validity and
  refinement evidence. A separate opt-in boundary derives the outer film from fixed caller-supplied
  ambient properties and normal velocity using the bounded Churchill--Bernstein circular-cylinder
  forced-crossflow correlation, retaining its property temperature, dimensionless groups and
  coefficient in provenance while closing the same conservative wall ledger. A mutually exclusive
  still-ambient factory uses the Churchill--Chu horizontal-cylinder correlation with explicit fixed
  properties and recomputes Rayleigh number, Nusselt number and coefficient from each live outer-wall
  temperature. A third factory combines the forced and natural contributions with the positive
  Churchill--Usagi cube rule for assisting/transverse mixed convection while retaining both constituent
  envelopes and live receipts. All paths fail closed outside declared envelopes. The
  conservative two-node wall also supports opt-in diffuse-gray exchange to large isothermal surroundings
  with explicit emissivity, a caller-declared scalar view factor, an independent isothermal surroundings
  temperature, exact Stefan--Boltzmann flux, live coefficient/flux provenance and conservative
  refinement evidence. For a prescribed outer film, the same wall supports an opt-in massless
  constant-property cylindrical insulation resistance, one finite-capacitance annular control volume or a
  bounded 2--20-node equal-volume radial insulation mesh. All solve the insulation-surface temperature with exact
  area conversion; the capacitive paths derive equal-volume placement, exact cylindrical logarithmic resistances
  and stored energy from explicit SI properties. Every insulation path accepts an optional explicit area-specific
  steel-to-insulation contact resistance in series with the cylindrical layer, retains it in provenance and closes
  the conservative energy ledger. It is a caller-supplied sensitivity, not a predictive contact-pressure or
  roughness model. The 2/4/8-node receipt demonstrates numerical
  discretization convergence only; it is not an independent material or heat-transfer qualification.
  Fixed-property forced, natural and assisting/transverse mixed ambient correlations are rebuilt with the insulation
  outer diameter and use that solved surface temperature. Independent algebra checks, live provenance, conservative
  energy closure, CFL refinement and 2/4/8-node radial-refinement evidence cover these paths. These paths exclude
  opposing-flow or orientation-general mixed convection,
  participating-media or spectral radiation,
  geometry-derived/directional view-factor fields, shielding, solar load, insulation
  contact-pressure/roughness/gap prediction, moisture, aging, jacketing, property variation,
  axial wind, fire, soil and seawater; wall
  material properties remain caller-supplied sensitivities. Post-step heat reporting preserves the
  legacy adiabatic and massless fixed-boundary paths without allocating or reading capacitive wall
  state. The steel-wall adapter still excludes property variation, contact resistance, elasticity,
  vessel internal waves/phase separation and non-equilibrium multiphase physics. A separate
  two-sided full-bore topology now partitions an interior rupture into two independently
  conservative EOS-backed pipe inventories, keeps the opposing axial jets as distinct schema-valid
  frames in both process containers, and retains total mass/energy, nearby-position and bounded
  caller-timestep refinement evidence. The default remains instantaneous, while an opt-in delayed
  linear effective-area ramp is evaluated inside conservative CFL substeps with exact opening-event
  splits, profile provenance and caller-step refinement evidence. This is prescribed sensitivity
  input, not predictive crack/fracture dynamics; pipe elasticity and pressure coupling across the
  open break remain excluded.
- The prescribed steel-to-insulation contact-resistance coupling advances the deterministic model evidence identity to
  `real-gas-pipe-decompression:1.11.0`; the preceding radial steel-wall and insulation capabilities remain included.
  Its focused series-resistance receipt covers massless, one-node and four-node insulation paths with exact algebra,
  energy closure, immutable-copy and negative-input evidence. The ambient focused
  13 mm outer-diameter ambient receipt independently reconstructs
  $Re_D=4144.3662$, $Pr=0.70681445$ and $h_f=67.3351$ W/(m2 K), then checks live Churchill--Chu and
  Churchill--Usagi values without promoting the `UNQUALIFIED` evidence boundary.
- Immutable per-model evidence manifests now retain stable applicability and limitation codes,
  typed analytical/conservation/numerical/experimental references, and an explicit independent-
  evidence flag in schema-validated frames. Current built-in manifests truthfully remain
  `UNQUALIFIED`; no successful calculation promotes its own evidence level.
- A separate immutable qualification-decision artifact now records the evidence-manifest identity,
  reviewed applicability, retained limitations, evidence identifiers, separate accountable-owner
  and independent-reviewer attestations, durable decision reference and UTC review time. It is
  deterministic and fingerprint-protected, fails closed to `UNQUALIFIED`, and refuses scoped
  qualification without reviewed independent evidence. It validates the audit structure only;
  current built-in models still have no accountable qualification decisions.
  The [decision verifier](release-flow-models.md#accountable-qualification-decisions) can
  cross-check an imported scope and its selected evidence against a trusted model manifest.
  Writer and reader use the same UTC years (0001–9999). Synthetic boundary and leap-day
  fixtures exercise Java/Python interoperability, not independent review.
- The ideal-gas Fanno model retains an independently published NASA GFSSP nitrogen benchmark
  (NTRS 20070036728) with exact SI inputs, a 1% mass-flux error bound, choked-exit assertion and a
  machine-readable comparison receipt. This is analytical evidence for one ideal-gas case, not
  experimental or real-gas/transient qualification.
- The HEM manifest now retains the independently published STEP propane flashing-jet case from
  Witlox et al. (2007), with exact SI inputs, declared liquid withdrawal and deterministic receipts.
  The ordinary overall-state request still fails closed because SRK resolves a gas-only state. A
  separate explicit selected-phase adapter defensively preserves the declared liquid source root,
  records that preparation in schema-valid provenance, and yields 0.137014 kg/s versus 0.2 kg/s
  measured (-31.49%). A separate SRK bubble-pressure calculation is 1.06% above the published
  pressure. Unreported measurement uncertainty, the EOS boundary deviation, the adverse rate error
  and `UNQUALIFIED` evidence remain explicit; none is calibrated away.
- The HEM manifest also retains six Hammer et al. (2022) dense single-fluid CO2 restriction cases
  with reported measurement uncertainty and published HEM references. Ambient expansion detects
  dry ice and fails closed as `UNSUPPORTED`/`SOLID_RISK`; no failed source payload or rate is
  recovered. A separate choked restriction-plane sensitivity is rate-invariant across a 600--800 kPa
  non-solid receiver-pressure band, uses an explicit single-material-phase applicability rule and
  reports MAPE 19.39%, signed bias +9.86%,
  relative RMSE 21.19%, maximum absolute error 34.26%, and only 1/6 cases inside reported
  uncertainty. The ordinary HEM evidence remains `UNQUALIFIED` and cannot be used as an ambient
  source term. The opt-in pure-CO2 equilibrium-solid model now resolves 40.96--41.59% modeled dry
  ice at the reported 101325 Pa ambient boundary with schema-valid gas/solid stations, zero entropy
  residual to numerical precision and stagnation-energy closure. The published experiment did not
  measure solid fraction, and the model retains the same adverse restriction-rate statistics.
- The HEM manifest retains the complete 27-case, 10 mm well-mixed natural-gas/commercial-propane
  series from Richardson et al. (2006), with measured flow rates and 1% reported measurement
  accuracy. Twenty-six cases have matching upstream phase classes; one gas/two-phase boundary case
  fails closed as `MIXED_UPSTREAM`. Across comparable cases, the mean and maximum absolute
  differences between NeqSim-implied and published HEM discharge coefficients are 0.03536 and
  0.09556. Zero reconstructed rates fall inside the 1% measurement band. Average feed composition,
  normal-paraffin carbon-number proxies and model-derived published phase fractions remain explicit
  limitations; frames remain `UNQUALIFIED`.
- The executed NeqSim-Colab safety source-term demonstration is merged through
  [EvenSol/NeqSim-Colab #176](https://github.com/EvenSol/NeqSim-Colab/pull/176), with retained
  outputs, rendered-equation/figure inspection, catalog entry and repository validation.

Legacy `LeakModel` behavior is preserved. The new interface now has homogeneous-equilibrium,
analytical ideal-gas and explicit legacy-screening implementations. Model selection remains
caller-owned; no phase-count rule silently changes the requested physics.

## Remaining work before the whole issue can close

| Work item | Current boundary | Completion evidence required |
|---|---|---|
| Broader transient inventory regimes | Rigid equilibrium inventory supports explicit phase-selected withdrawal, ordered phase-exhaustion transitions, conservative receiving-pressure events, external heat boundaries and balance/refinement tests. The opt-in retained-phase inventory adds two-way component film transfer, donor limits, thermodynamic latent-energy accounting, live interface area and inventory feedback without reflashing the committed partition. Its explicit separate-energy path conserves gas/liquid energies and solves independent temperatures with prescribed equal-and-opposite interfacial heat transfer. Both paths retain one gas/one liquid, prescribed coefficients and fail-closed phase disappearance. | Predictive and independently validated mass/heat-transfer coefficients; predictive entrainment beyond the fail-closed interface band; qualified fire/wall boundary models rather than caller-imposed duties. |
| Full-bore/long-pipe and non-equilibrium regimes | Bounded ideal-gas and EOS-backed real-gas Fanno models cover quasi-steady one-sided constant-area single-gas pipe flow. Conservative perfect-gas and EOS-backed single-gas finite-volume units cover transient waves and line packing. The EOS-backed unit optionally includes a conservative rigid, adiabatic, well-mixed upstream gas vessel or prescribed wall heat boundaries with exact total-energy accounting and refinement evidence. Its cylindrical adapters cover fail-closed lumped capacity, conservative two-node radial resistance and a bounded 2--20-node equal-volume steel-wall mesh with exact cylindrical conductances, stored energy and 2/4/8/16-node radial-refinement evidence. The two-node boundary supports bounded predictive smooth-tube internal gas convection and fixed-property ambient forced crossflow, natural convection or assisting/transverse mixed convection over the active outer cylinder, with live-wall coupling, correlation provenance and conservative refinement evidence. It can add diffuse-gray exchange to large isothermal surroundings using explicit emissivity, a bounded scalar view factor, an independent surroundings temperature, exact Stefan--Boltzmann flux and the same conservative ledger. The same bounded ambient correlations can act on a massless constant-property cylindrical insulation resistance, one finite-capacitance annular insulation control volume or a 2--20-node equal-volume radial insulation mesh; their diameter-based groups and live temperature use the solved insulation outer surface, with exact area conversion, stored energy, conservation and 2/4/8-node radial-refinement evidence. All insulation paths accept a prescribed nonnegative steel-to-insulation contact resistance on the steel outer-area basis and preserve its series algebra, provenance and energy closure. An interior full-bore topology partitions the line into two adiabatic EOS-backed branches and exports opposing jets separately with total conservation and refinement evidence. It accepts an immutable delayed linear effective-area ramp, evaluated inside conservative CFL substeps with provenance, conservation and external caller-step refinement evidence. Short-opening prescribed-slip, bounded vertical drift-flux and finite-rate phase-partition models cover one gas and one liquid within explicit screening limits. A predictive spherical-bubble transfer-zone adapter supplies bounded bubble size, phase-relative speed and residence time to Ranz-Marshall. A separate prescribed liquid-droplet adapter closes component/area/energy balances inside dilute spherical Eotvos/Weber/Reynolds/Schmidt limits. | Independent qualification of the bounded internal gas-film, ambient forced-crossflow, natural-convection, mixed-convection, diffuse-gray radiation, steel-wall, insulation and prescribed-contact models; predictive/qualified material-property sources, opposing-flow/orientation-general mixed convection, participating-media/spectral radiation, geometry-derived/directional radiation view factors, predictive contact pressure/roughness/gap behavior, moisture/aging/jacketing, fire, soil or seawater thermal correlations; predictive fracture/opening dynamics, pipe elasticity and cross-break fluid-structure coupling; vessel nozzle loss, internal waves and phase separation; measured or predictive droplet size/slip/residence, population-balance, breakup/coalescence and entrainment models; annular/high-Weber and solid-bearing transport; independent dense-gas and multiphase validation data. |
| Independent qualification and dense-fluid accuracy | Machine-readable evidence records distinguish applicability, limitations, evidence type and independence. A separate deterministic qualification-decision artifact now preserves scoped reviewer/owner attestations and refuses self-promotion without reviewed independent evidence; no built-in model currently has such an accountable decision. The Fanno manifest retains one external analytical case with explicit error bounds. The HEM manifest retains the public STEP propane liquid-withdrawal case, six Hammer dense single-fluid CO2 restrictions and 27 Richardson natural-gas/propane multiphase restrictions. STEP is physically comparable through an explicit selected-liquid snapshot and reports -31.49% rate error plus a 1.06% SRK saturation-pressure deviation; measurement uncertainty is not reported. The opt-in pure-CO2 model makes the Hammer ambient path numerically usable with explicit equilibrium dry ice, while retaining MAPE 19.39% and only 1/6 rates inside uncertainty; the solid fraction itself was not measured. The Richardson series supplies measured multiphase rates with explicit phase-applicability exclusion and quantifies the current composition/model error (zero of 26 comparable cases inside the 1% measurement band). Frames remain `UNQUALIFIED`. | Independently review the STEP and pure-CO2 reconstructions; justify or reduce the STEP, dense-CO2 and Richardson errors over explicit ranges; retain run-specific mixture analyses where available; obtain measured solid-fraction/particle evidence and accountable domain review. |
| Solid-formation applicability | Mixture-specific solid/hydrate station assessment fails closed and retains machine-readable diagnostics. Its selected-component TP-solid flash preserves every non-solid component when a warm initialized source clone collapses to one fluid carrier phase. Gas and liquid cubic roots are bracketed independently and pinned during each fugacity trial; the previously discontinuous methane/CO2 case at 180 K and 2 bara and nearby cases retain phase/component and solid-fugacity closure when a continuous carrier root exists. The pure-CO2 adapter resolves a bounded equilibrium gas/dry-ice ambient split. The selected-solid mixture adapter adds explicit caller-owned component/restriction configuration, 40--90 mol% CO2 closure evidence, complete EOS phase/component output and fail-closed entropy/carrier-root discontinuities. | Independent pure-CO2 and mixture solid-fraction/particle validation; accountable domain review; broader externally measured mixtures; solid at the restriction; particle size, slip, nucleation, deposition and transport evidence. |
| Multicomponent flashing qualification | The documented 80/20 propane/butane entropy root and nearby cases close with guarded continuation; a separate same-EOS saturation path checks the maximum. The retained 27-case Richardson natural-gas/propane series adds independent measured multiphase rates, fail-closed phase applicability and deterministic error receipts. Acoustic warnings and substantial coefficient/phase-fraction differences remain explicit. | Accountable domain review, run-specific compositions and additional independently measured mixtures/geometries; the current bounded series does not confer qualification. |
| Colab demonstration | Executed, output-retaining demonstration merged in NeqSim-Colab #176 with rendering, catalog and validation-ledger checks. | No remaining implementation item; broader physical qualification remains governed by the rows above. |

Do not close #3860 merely because initial PRs merged or focused CI passes.
The [NRC](../../rfcs/3860-source-term-platform) retains design intent; current guidance is in
[physics](release-flow-models), [contract](source-term-contract),
[live sessions](live-source-term-sessions) and [uncertainty](source-term-uncertainty).
