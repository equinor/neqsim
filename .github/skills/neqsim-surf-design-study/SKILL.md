---
name: neqsim-surf-design-study
version: "1.0.0"
description: "End-to-end SURF (subsea umbilicals, risers, flowlines) design study: request plus structured inputs become a generated, solved NeqSim field network, concept comparison with feasibility before cost, checks with explicit maturity, drawings, MTO/cost and a validated report via `neqsim surf-study`. USE WHEN: a subsea tieback, template cluster, daisy chain, injection distribution or SURF design report is requested."
last_verified: "2026-12-24"
requires:
  python_packages: [python-docx, matplotlib, pymupdf, pyyaml, jpype1]
---

# SURF design study

Orchestration skill for a complete, reviewable SURF study. It owns the **workflow, gates and maturity language**; the
calculations stay with their owners (`LoopedPipeNetwork`/`FieldNetworkTopology`, `WellFlow`, `SubseaProductionSystem`,
`SURFCostEstimator`, the DNV-ST-F101 kernel). Focused companions: `neqsim-surf-model-generation` (specification to
NeqSim objects) and `neqsim-surf-report-drawings` (drawings, datasheets, report). Existing specialists are reused by hand-off:
`neqsim-field-development`, `neqsim-flow-assurance`, `neqsim-subsea-and-wells`, `neqsim-pipeline-and-terminal-networks`,
`neqsim-integrated-production-and-lifecycle`, `neqsim-pipeline-survey-processing`, mechanical design, `neqsim-standards-lookup`,
`neqsim-professional-reporting`, `process-study-report` and `neqsim-flow-assurance-study-report`.

SURF = subsea umbilicals, risers and flowlines, coordinated with trees, jumpers, manifolds/templates, PLETs/PLEMs, controls, chemical
distribution and host interfaces. **A report assembled around disconnected equipment counts, decorative sketches or typed-in
simulation results is not this workflow**: NeqSim must generate and solve the network.

## Workflow

scope/evidence -> alternatives and design basis -> generated SURF model -> case execution -> design assessment ->
quantities/cost/interfaces -> drawings/report -> independent checks and issue readiness.

| Step | Output | Failure behaviour |
|------|--------|-------------------|
| 1 Scope and evidence | task folder, sources, standards register, data classes | missing evidence is a declared assumption, a requested input or a hand-off - never a silent value |
| 2 Alternatives and basis | `study.yaml` (`surf_study.v1`): fluids, nodes, edges, cases, concepts, criteria | >= 2 concepts; a missing/conflicting input stops with exit 2 |
| 3 Model generation | operation plans, builders, topology JSON, mapping manifest | disconnected ports, conflicting OD/wall/ID, unknown IDs are rejected before any solve |
| 4 Case execution | one solve per concept/case, cached on the plan | non-convergence or a Darcy fallback makes the case unusable (criteria FAIL), never PASS |
| 5 Assessment | criteria, hydrate, erosion, cooldown, umbilical delivery, F101 kernel, hand checks | unassessed stays `NOT ASSESSED`; concepts are ranked on cost only if feasible in every case |
| 6 Quantities and cost | line/equipment/service registers, MTO, `SURFCostEstimator` | counts and lengths must reconcile with the design basis |
| 7 Drawings and report | 15 A3 sheets (SVG/PNG/PDF), 20-chapter DOCX/PDF, validation report | strict mode exits 1 on a FAIL; the label is at most SCREENING |
| 8 Independent checks | `@review`, specialist hand-offs `handoff/HO-*.json` | the toolkit never assigns REVIEWED |

## Quick start

```powershell
neqsim surf-study --init study_inputs                              # template + standards register; nothing is calculated
neqsim surf-study study.yaml --out surf_report --strict            # model -> solve -> report (about 10 minutes for the demo)
neqsim surf-study --demo --out demo                                # synthetic four-well, two-template example
neqsim surf-study study.yaml --out surf_report --stage report      # re-render from the retained dataset (refuses a stale one)
```

Without the `neqsim` command: `<python> -m neqsim_cli surf-study ...`. Stages: `build-model`, `run`, `report`, `all`.
Exit codes: 0 ok, 1 strict validation failure, 2 input or usage error (nothing is written).

## Rules that keep the study honest

**Flow-diagram gate:** SURF process/network schematics, arrangement sheets and any PFD/BFD figure pass `neqsim pfd-check`
(skill `neqsim-pfd-layout-review`, agent `pfd-layout-review`) before drawings or the report are issued.

- **Maturity states are separate**: numerical screening, supplier confirmation, specialist analysis, independent verification and approval. A polished report or a passing test promotes none of them.
- **Optional umbilical**: omit the block and margin criterion only when out of scope. Distribution remains unassessed, DWG-10 is omitted and the package is excluded from cost. `umbilical.spare` is optional text.
- **Reuse, do not rebuild**: no new pressure-flow solver, optimizer, mechanical kernel, cost estimator or report framework. Hydraulics = `LoopedPipeNetwork` with per-edge `PipeModelType`; wells = live `WellFlow` through `FieldWellNetworkCoupler`; cost = `SubseaProductionSystem.estimateSurfCosts`.
- **Wells**: producers are solved (productivity-index inflow, VLP not modelled); injectors use the explicit liquid mass-injectivity contract. Do not use the legacy gas-standard-volume injection law for liquid injectivity.
- **Reservoir pressure per well**: the case pressure applies to all producers or injectors. Wells with another pressure need `well_reservoir_pressure_bara: {P1: 150.0}` in each case; `WELL-PRESSURE-CONFLICT` stops the run when the `well` block and the case disagree.
- **Closed-in pressure**: `CR-DP` covers flowing pressure only. Resolve `CLOSED-IN-PRESSURE` / `V-CLOSED-IN` with a higher design pressure or a pressure protection system, or keep it as an open point in the report.
- **Geometry**: hydraulic ID = OD - 2 x nominal wall; corrosion allowance is reported separately; installed length = route length x (1 + stated allowance) used once; elevations in metres above MSL.
- **Pressure/flow conventions**: absolute pressure (bara); edge rate positive from the from-node to the to-node; kg/s mass rates; standard and actual volumes are never mixed.
- **Hydrate/FA**: equilibrium onset is not plugging time; aqueous inhibitor mass fraction is not an overall mole fraction; cooldown is time to a temperature. `cooldown_time_h` uses the first active production trunkline per concept. Resolve `COOLDOWN-NO-TRUNK` against the actual topology or retain `NOT ASSESSED` and exclude that concept from cost ranking.
- **Structural**: DNV-ST-F101, on-bottom stability, free span, global buckling and pipe-soil are distinct checks with their own evidence. A U-value is not a soil resistance model. Riser shapes are `CONCEPT SCHEMATIC - GEOMETRY NOT ANALYZED` unless an external solver result is imported.
- **Standards**: public metadata only; cite a clause only after reading licensed text; project/company rules precede public standards; company templates, licensed tables and project data live in the enterprise/task layer.
- **Protection scope**: trenching, burial and rock dump (route and crossing rock, free-span supports, trench days) come from `neqsim-seabed-protection-screening` driven by map layers; the quantities feed `SURFCostEstimator` inputs and the schedule, and the burial state per section feeds the cooldown and hydrate cases (protected and unprotected). Trawl interference, upheaval buckling and span adequacy stay specialist hand-offs.
- **Qualification gaps stay visible**: severe slugging, pigging dynamics, dynamic riser response, fatigue, seabed structural response, manufacturer umbilical and flexible-pipe construction are hand-offs, never numbers.

## Interview (ask only what cannot be found)

Read the task folder, existing models (`@field-development`), P&IDs/STID evidence and prior studies first. **Resolve the country and the operator first** (`neqsim-jurisdiction-regulatory-basis`, `activity_basis(country, ("surf",))`): flowline, riser, flexible and umbilical rules, approvals and verification steps differ by regime (goal-setting in Norway, UK and Brazil; prescriptive elements in the US; contract-based in Angola), and on a partner-operated asset the operator's design basis governs. Enterprise users add the company layer from `enterprise-tr-gl-requirements-register` (`well_surf_requirements(country, ("surf",))`). Then ask once for: decision and maturity,
host constraints, well/fluid basis, route and bathymetry (CRS, datums), line sizes and thermal layers, umbilical services, criteria and their sources,
adopted standards and editions, cost basis, and the document number and author.

## Pitfalls

- Passing `od_mm` without `wall_mm` or giving an `id_mm` that disagrees with OD - 2 x wall (rejected).
- A concept that is cheaper but fails a criterion must not be recommended; show it as infeasible.
- Mesh sensitivity: Beggs and Brill temperatures can move about 2 K between 8 and 16 increments on a 10 km line; keep the gate.
- SRK pure water has about 14 % higher heat capacity than water; use CPA/IAPWS for qualified thermal injection studies.
- Do not edit generic report generators; extend `surf_*` modules or the report sections JSON.
- **Surf-study fluids and wells**: a fluid is either library components (SRK/PR/CPA), library components plus `pseudo_components` (name, `mole_fraction`, `molar_mass_g_mol` 30-1500, `density_g_cm3` 0.4-1.5, added as TBP fractions), or an `e300_file` (EOS, BIPs and volume shifts come from the file; omit `eos` or use `E300`, never call `setMixingRule` after the read; water is added on read). Hydrate curves of an E300 or pseudo fluid need `hydrate_components`. A producer with `well.tubing` (`length_m`, `id_mm`, `bottomhole_temperature_c`, `vlp_mode`, `inclination_deg`, `roughness_mm`) is a `WellSystem` with a squared-pressure PI (gas type) and tubing VLP; without it the well is PI-only. Oil wells with a linear PI are not supported on this path: use `neqsim-vfp-lift-curves`.
- **Reservoir profile against the line capacity**: a reservoir deck with a loose host gas limit can ask for more gas than the flowline can carry (OPM best case 3 MSm3/d against 1.7 MSm3/d for a 12 in line
  at v/ve = 1, C = 122 SI). Compute the line gas capacity first, rerun the deck with the host gas limit set to it, and design on that profile; in the Grimsnes case the limited profile gave a higher
  recovery factor (gas-cap preservation), so the limit was a benefit, not a loss.
- **Umbilical is a design, not a placeholder**: build the line list from the services (hydraulic HP/LP, chemical, electrical quads, fibre), then run the functional checks (valve opening time, service-line pressure drop and displacement, voltage drop, optical budget, control-fluid fill) and the mechanical checks (weight ratio, pull-in tension, bend radius) with `neqsim-umbilical-design` / `UmbilicalFunctionalDesign`. Look for reuse before a new direct umbilical: series extension from an existing template termination or a spare tube. Check that the host can supply the utilities (HPU reach and tank, chemicals per day, water-injection pump pressure, electrical bus): the limiting utility is often a low-rate chemical. Carry the library cost per km as a range until a vendor budget exists.
- **Cost estimator**: the aggregate setters (`setInfieldFlowlineLengthKm` and so on) do scale with length, but the aggregate path adds a **default 80 km, 24 in export pipeline** and a default 10 km, 14 in infield line unless you set them (a 338 against 49 MUSD difference came from this). Set the export length to 0 or use `addLineSegment(id, LineCategory, length_m, diameter_in)`. The library tree rate is about 34 MUSD installed: override with `setTreeUnitCostUSD`. Read `getBasisWarnings()` (also `basisWarnings` in `getCostBreakdown()`); the total is a class-5 screening value whatever the class label says.
- **Erosional ratio**: `PipeBeggsAndBrills.getErosionalVelocity(c)` now uses the no-slip mixture density and `getMaxErosionalVelocityRatio(c)` gives the maximum v/ve along the pipe. C is on an SI basis (API 14E C = 100 in US units is about 122 here); `AdiabaticPipe` and `Manifold` keep their own convention.

## Hand-offs

`@flow-assurance` (threats), `@mechanical-design` (F101 and structural inputs), `@field-development` (host and economics), `@standards-review`,
community `seabed-protection-agent` (trenching, burial, rock dump from map layers), community `olga-simulation-agent` (transients), `enterprise-stid-agent`/`enterprise-subsea-infrastructure-agent` (enterprise overlays).
**P&IDs and design considerations**: the surf-study schematic does not draw chemical injection, pigging, isolation valves or instruments. For those use community `neqsim-tie-in-pid-sketch` 1.1 (`PidSheet`: subsea sheets with isolation counts and a `neqsim pfd-check` layout spec; `considerations_register`: 48 tie-in considerations with status and owner), compare the static shut-in tubing head pressure (gas-filled and liquid-filled column, highest reservoir pressure) with the line design pressure and the host slot rating, and carry the open considerations into the decision list. In the Grimsnes tie-back this found 27 of 48 items open and a host slot seal rating (196 barg) below the static riser-top pressure (about 255 bara).
Independent review: `@review`.
