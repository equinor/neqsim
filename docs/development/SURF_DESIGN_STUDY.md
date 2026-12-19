---
title: "SURF design study workflow"
description: "Generate, solve, assess and document a subsea SURF system with `neqsim surf-study`: specification, generated NeqSim network, concept comparison, drawings and a validated report."
---

# SURF design study workflow

`neqsim surf-study` turns a structured study specification (`surf_study.v1`) into a generated and solved NeqSim field
network, a concept comparison, up to 15 A3 drawings, quantities and cost, and a 20-chapter report with a fail-closed validation
report. The toolkit reuses `FieldNetworkTopology` over `LoopedPipeNetwork`, `FieldWellNetworkCoupler`,
`FieldWellNetworkProcessUnit`, `SubseaProductionSystem` and `SURFCostEstimator` (see
[SURF network integration](../fielddevelopment/SURF_NETWORK_INTEGRATION.md)) and the shared report kit of the
[flow-assurance study report](FLOW_ASSURANCE_STUDY_REPORT.md). It adds no solver.

The result is a **screening-level** deliverable. The software never assigns the REVIEWED label and never approves a design.

For generic single-phase Darcy edges, the canonical network uses the steady passive-edge balance
$h_{out} + g z_{out} = h_{in} + g z_{in}$ before applying the configured lumped heat transfer. This keeps elevation work
direction-aware for risers and descending injection lines. The workflow checks the resulting arrival temperature
against an independent plug-flow calculation; Beggs-Brill and two-fluid edges retain their dedicated energy models.

## Commands

<!-- parse -->
```powershell
neqsim surf-study --init study_inputs
neqsim surf-study study.yaml --out surf_report --strict
neqsim surf-study --demo --out demo --no-word
neqsim surf-study study.yaml --out surf_report --stage report --task my_task
```

Stages: `build-model` (validate, generate plans, builders and the mapping manifest), `run` (solve every concept and case, cached on
the generated plan), `report` (dataset, drawings, document, validation) and `all`. Exit codes: 0 ok, 1 strict validation failure,
2 input or usage error.

## Specification

<!-- run -->
```python
import sys
sys.path.insert(0, "devtools")
import surf_spec
spec, findings, model = surf_spec.load_spec("devtools/examples/surf_examples/four_well_tieback/study.yaml")
assert not [f for f in findings if f["level"] == "error"]
assert len(spec["concepts"]) >= 2
```

Units are in key suffixes (`_barg` is rejected; use absolute `_bara`). Missing, `unavailable` or non-finite values stop the run
before anything is solved. Supply at least two concepts, a design case, supplier U-values for flexible lines and
acceptance criteria with sources. The example also includes turndown and late-life cases.

The `cooldown_time_h` criterion uses the first active production trunkline in each
concept. `COOLDOWN-NO-TRUNK` warns before simulation if a concept has none after
overrides. Cooldown remains `NOT ASSESSED` and that concept cannot enter the cost
ranking. Check the topology; do not relabel a flowline just to obtain a ranking.

### Service and layout limits

When the umbilical is outside scope, omit `umbilical` and the associated margin criterion.
The input warning remains visible. Chemical distribution is not assessed, the estimate excludes
the umbilical package (including terminations), and the register skips DWG-10. A retained margin
criterion has no result and cannot pass. For a specified umbilical, `spare` is optional descriptive
text and defaults to “not specified”.

DWG-02 and the functional sheets order branches by their upstream connections and use separate
lanes across intermediate columns. Inspect parallel runs and ring closures visually as well as
checking layout QA: crowded bands can still require review.

Production-only studies can omit injection nodes, edges, water, pump and reservoir settings and the fracture
criterion. The drawing register omits DWG-04 and DWG-06 in that case. For satellite wells without a template,
use `structures: []` and omit the node structure references. The plan then uses well positions for its detail
view and skips DWG-08. A mixed layout includes both template and satellite wells.
When a structure serves only one well, DWG-01 marks the structure on the overview and labels the well and
structure together on the detail map (`well ID / structure ID`). The footprint stays at the detail map scale.
Review the drawing QA for long identifiers and closely spaced wells.
Without risers or jumpers,
the register omits DWG-07 or DWG-09 respectively. The remaining drawings keep their original numbers.

Route profiles follow the longest directed path without repeating a node. Parallel lines remain distinct.
When the specified edge directions prevent an end-to-end profile, the drawing and report identify the longest
individual line instead. Arrows show the positive flow convention. Negative rates indicate reverse flow.

The injection model requires liquid water. Enter numeric mole fractions between zero and one.
Preflight rejects explicit dry compositions. Model generation checks the actual amount of water in an
imported E300 deck before solving, since the reader can add a water component with zero moles. Rebuild
the plan after editing a deck. A content change invalidates the cached fluid and domain solve even if the
filename stays the same. Check the downhole phase independently. Gas injection and gas lift remain outside
this workflow.

The hydraulic hand check uses the line's specified roughness, including concept overrides. The hydraulic
and thermal checks require forward flow and a positive density. Missing source or well rates fail the mass
check. An unconverged reference case gives a diagnostic report marked `NOT_READY` and a nonzero exit with
`--strict`. Missing pump duty appears as `N/A`. The report matches criteria by quantity and power and signal
services by kind, so project-specific criterion IDs and service order are supported.

A sparse checkout with only the root POM and devtools can use the installed NeqSim package. The study records
the loaded JAR name when available. A checkout with Java sources still uses the workspace build by default.

## Output layout

`study_inputs/`, `model/` (builders, topology JSON, `mapping_manifest.json`), `cache/`, `dataset/`, `drawings/`, `figures/`,
`handoff/` (HO-01 to HO-08), `layout_spec.json`, the DOCX/PDF report and `validation_report.md`.

## Maturity

Numerical screening, supplier confirmation, specialist analysis, independent verification and approval are separate states.
Severe slugging, pigging dynamics, dynamic riser response, fatigue, seabed structural response and manufacturer umbilical or
flexible-pipe construction are hand-offs, not results. The riser sheet is a concept schematic, geometry not analysed.

## Related

[Agent skill map](AGENT_SKILL_MAP.md), the `surf-design-study` agent and the skills `neqsim-surf-design-study`,
`neqsim-surf-model-generation` and `neqsim-surf-report-drawings`.
