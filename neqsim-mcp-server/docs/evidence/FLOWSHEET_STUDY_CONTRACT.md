# Bounded flowsheet-study MCP contract

Inventory 1.52 classifies `checkProductSpecs` and `runOptimization` as
`CONTRACT_TESTED` for a deliberately narrow software-contract boundary. Both
tools delegate to the existing `FlowsheetStudy` evaluator and the canonical
`JsonProcessBuilder`/`ProcessSystem` model. This promotion adds no parallel
process, thermodynamic, product-quality, optimization, persistence, or
engineering-handover model.

## Qualified surface

| Surface | Qualified behavior |
| --- | --- |
| `checkProductSpecs` | Executes one canonical single-area model, evaluates caller-supplied constraints, and returns readings, limits, slacks, active constraints, feasibility, and the standard response evidence. A limit whose property can not be calculated is marked `not calculated` and does not hide the others. `onSpec` is then false if another limit is broken, and left out otherwise. |
| `runOptimization` | Executes a deterministic Cartesian grid of no more than 256 independent model copies and returns every sampled setting, objective contribution, feasibility decision, active constraint, selected point, and bound warning. |
| Request check | Refuses, before the first trial, unknown fields in the study, variables, constraints and objective terms, constraints without a numeric `min` or `max` (unless `readOnly` is true), `min` above `max`, unknown methods, and units that can not be converted to the unit of the method. Limits in another pressure, temperature or power unit are compared in that unit. Each reading shows its unit. `constraintSummary` explains a study without a feasible point. |
| Shared execution | Rejects non-grid algorithms, missing models, duplicate or invalid variable paths, missing objectives or product checks, invalid utilities, and grids above 256 trials. Each accepted trial must build and complete through the canonical process builder, report no simulation errors or warnings, be solved and complete, and pass the result checks of `runProcess`: no throttling valve that raises the pressure, no failed unit mass balance and no estimated column products. A rejected trial has `feasible: false` with the message in `error`, and is counted in `invalidTrialCount`. |
| MCP boundary | Uses normal tool-access enforcement, JSON argument guardrails, standard response envelopes, validation evidence, and packaged STDIO transport. |

For `checkProductSpecs`, `TVP37_8Bara` and `VPCR4_37_8Bara` read the whole source
stream composition (not automatically a separated liquid sample). Each reading records
the source phase count, gas presence and sample basis. With source gas, the finite value
is retained as **screening only**; a requested liquid-product limit is not fully checked
and cannot make the product on specification. Other independent limits still evaluate.
A multiphase liquid without gas carries a sample-basis warning. VPCR4 is not the
ASTM D6377 correlation; use the intended liquid-sample method and water basis.

The synthetic fixture is a methane/CO2 feed and compressor. Product screening
checks a CO2 constraint with no manipulated variable. Optimization samples two
compressor outlet pressures with a shaft-power objective and selects the lower
sampled duty. Repeating the same request must return the same response.

## Evidence

- `neqsim-mcp-server/src/main/java/neqsim/mcp/runners/FlowsheetStudy.java`
  contains the shared bounded evaluator, and `FlowsheetStudyRequest.java` in the
  same package checks the request.
- `neqsim-mcp-server/src/test/java/neqsim/mcp/runners/FlowsheetStudyTest.java`
  covers grid selection, infeasible points, the 256-trial ceiling, utility
  terminals, objective routing, field names, limits and units of a request, and
  canonical process execution.
- `neqsim-mcp-server/tests/protocol/test_flowsheet_study_protocol.py` covers
  discovery boundaries, deterministic product screening, bounded grid
  optimization, fail-closed inputs, and atomic inventory promotion through the
  packaged STDIO server.
- `neqsim-mcp-server/tests/protocol/test_mcp_server.py` retains comprehensive
  surface, access, response, and inventory accounting.
- `McpEvidenceInventoryFoundationTest` retains the version 1.52 promotion
  evidence and checks inventory 1.53 accounting (20/54/0), evidence sources
  and the limits of each claim.

## Canonical-model and ownership boundary

The request embeds the established simple process JSON consumed by
`JsonProcessBuilder`; results come from normal `ProcessSystem` units and
streams. The tools do not define portable JSON/XML persistence, E300 fluid
serialization, engineering mappings, case overlays, identity, fixtures, or
handover artifacts. Those shared requirements remain with campaigns #5843 and
#6122. This increment changes no persistence, engineering-handover, identity,
or case-overlay interface.

## Security and advisory boundary

The contract proves bounded request handling and packaged execution. It does
not authorize host-file access, arbitrary code, operational-system writes,
plant-control commands, unbounded search, or durable model storage. Inputs are
caller-supplied synthetic or reviewed process definitions; tool availability
does not make them trusted plant data.

`CONTRACT_TESTED` is not a scientific accuracy classification. This evidence
does **not** establish:

- process-model, thermodynamic, transport, property, equipment, or facility
  fidelity;
- product-specification completeness, correct governing limits, contractual
  compliance, custody-transfer suitability, or product acceptance;
- arbitrary-input convergence, conservation beyond the executed case,
  extrapolation validity, sensitivity, robustness, or uncertainty;
- a local or global optimum, feasible-space completeness, economic truth, or
  the suitability of prices, weights, bounds, constraints, or objectives;
- safe operating or design limits, safeguards, operability, reliability,
  standards or regulatory conformance, certification, or plant authority; or
- accountable process, operations, safety, optimization, commercial, or other
  engineering approval.

Engineers must review the canonical input, assumptions, units, constraints,
objective, utility basis, convergence and mass-balance evidence, sampled
bounds, warnings, and all executed-case limitations before using the result.
`characterizeFluid` is separately `CONTRACT_TESTED` in inventory 1.53 using
public-bottle scientific/numerical evidence. That qualification is recorded in
`FLUID_CHARACTERIZATION_CONTRACT.md`; it is not inferred from this bounded
flowsheet software-contract evidence.
