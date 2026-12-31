# Reporting and task-workflow handoff qualification

## Engineering question and maturity

Can the paired MCP reporting surfaces preserve structured, machine-readable simulation handoff data, generate transient
Markdown and plotting inputs, and reject invalid requests without claiming that they produced an approved engineering
deliverable?

Merged #3440 qualifies the existing `generateReport` and `bridgeTaskWorkflow` software contracts. Inventory version
**1.25** atomically promotes both surfaces to `CONTRACT_TESTED`, moving Phase 0 accounting from **20/22/29** to
**20 explicit + 24 contract-tested + 27 confirmed gaps** without changing production behavior or schemas.

## Authoritative behavior

`NeqSimTools.generateReport` delegates to `ReportRunner.run(reportJson)` and applies the standard MCP response envelope
and response-size guard. A successful response preserves the requested title, author and report type, and returns:

- transient Markdown with basis, results, checks and warnings, and conclusions. The results of a whole tool reply, or
  of an object with names and values, are written as tables. No conclusion is written unless the caller gives it;
- the warnings and the quality gate of the source, when it has any;
- a structured summary table of recursively discovered numeric fields, capped at 100 rows;
- optional chart-ready records for numeric arrays, capped at 20 records;
- optional embedded advisory `EngineeringValidator` output (separate from the always-present standard MCP envelope
  validation); and
- shallow top-level numeric, object, array and total-field counts.

`NeqSimTools.bridgeTaskWorkflow` delegates to `TaskWorkflowBridge.run(bridgeJson)` and applies the same transport guard.
`getSchema` exposes the task-solve `results.json` fields. `toResultsJson` maps supported source-runner fields into
`key_results`, and PVT curves into `tables`, carries the supplied validation, preserves approach and conclusions, writes
`taskTitle` to `task_title`, creates the standard empty reporting placeholders, and records MCP source metadata. When
`sourceRunner` is absent, the `tool` field of the output is used. Unsupported source runners receive only a generic
status handoff. Neither route invokes a simulation or persists a file.

`runProcess` results are named `unit.quantity_unit`, with the area first in a plant. Both the full `report` and the
compact `operatingReport` are read, and so are the nodes and elements of a network. Inlet conditions are left out,
because they are the outlet of the unit upstream. A number whose unit is not known is left out too.

The bridge takes its verdict from the source. Its `qualityGate` is `failed` for a failed or refused calculation and for
a failed or blocked source gate, and `warning` for any other source gate that is not passed, a validation that is not
valid, a calculation that has not converged, a status other than success, or an output that states none of these. It is
also `warning` when the source passed but no number was found in its output. Then `warnings` and the default conclusion
say so, and `acceptance_criteria_met` still describes the source.
`validation.acceptance_criteria_met` is always present and is true only for the verdict `passed`; otherwise
`acceptance_note` has the reason. A conclusion that the caller does not give says the same. The `status` stays
`success`, because it describes the conversion. Source warnings are copied to `warnings`.

Malformed/non-object report JSON returns `status: error` with `REPORT_ERROR`. A source with a failed status returns
`SOURCE_FAILED`, and data without any result returns `NO_RESULTS`. The bridge returns `status: error` for
malformed/non-object input, unknown actions, or a missing/non-object `toolOutput`. These errors remain structured through
the packaged STDIO MCP transport.

`toolOutput` and the `data` of a report are an object or the JSON text of one, with the same result. Text that is cut off
or that holds something else is refused. The `qualityGate` and `validation` of a refused request name the argument and
say that no calculation was judged. Only `SOURCE_FAILED` has the gate summary `Calculation failed`.

## Units, assumptions and determinism

The unit column of `tables` and of the Markdown results is never guessed. The unit comes from the first of these:

1. the `units` object of the request, by field name or by path such as `well.pressure`. A name that is not in the
   results gives a warning, and a unit that is not non-blank text is refused. An explicit caller unit also replaces the
   label of a numeric `{value, unit}` pair without changing the numeric value;
2. the `unit` beside a `value`, or the `units` object of the group in the data. The plain temperature and pressure of a
   process definition's fluid are in `K` and `bara`;
3. the end of the field name: `temperature_K`, `pressure_kPa`, `flow_kg_s`, `massFlowKgPerHr`,
   `water_content_lb_per_MMscf`, `heatCapacity_J_kg_K`. `FieldUnits` has the list. A name that can be read in two ways,
   such as `_kg_m_s` or `_N_m`, gives an empty unit. Case-sensitive SI prefixes (for example `mW` and `MW`, or
   `mPa` and `MPa`) must be written exactly; ambiguous lower-case labels such as `_mw` do not select a magnitude.

A temperature, pressure, flow, power, duty, density, viscosity, velocity, length or diameter without a unit, and an
efficiency above 1, is written as `not stated`. The report then has a warning with the field names, and its quality gate
is `warning`. This is presentation of stated units, not unit conversion or dimensional validation. Callers remain
responsible for the values. Lists of numbers in `chartData` and in Markdown columns carry no unit check.

The bridge converts K to C, W to kW and the rate of return from a fraction to per cent, and renames selected existing
fields. The other values are copied. The bridge does not independently recompute or validate them.

Array order, table traversal, schema content and bridge output are deterministic for a fixed request. `generatedAt` and
the Markdown date use the host clock and are intentionally nondeterministic metadata; qualification checks their shape,
not an exact value. JSON object insertion order controls table row order.

## Acceptance evidence

- `ReportRunnerTest` covers structured report metadata, units (names that state one, names that do not or can be read in
  two ways, missing units and units of the caller), chart extraction, request flags, summary counts, report failures,
  bridge extraction, schema shape, provenance and bridge failures.
- `TaskWorkflowBridgeTest` sends real replies of all six supported tools through the bridge, so that a changed reply that
  would empty the key results is found.
- `tests/protocol/test_reporting_protocol.py` repeats those boundaries through the real packaged STDIO server and proves inventory 1.42
  retains both promoted tools with complete evidence records and zero pending candidates.
- `tests/protocol/test_mcp_server.py` retains the broad real-protocol calls and the 71-tool registration/accounting checks.
- `ai-mcp-protocol-qualification.yml` runs the focused Java and packaged-MCP reporting contracts before the comprehensive
  protocol regression.

Java and JSON/MCP views are applicable. A separate Python calculation, notebook, rendered document and whole-sheet
visual gate are not applicable because this increment qualifies a Java-backed transient transport/software contract.

## Promoted classification boundary

`generateReport` is classified as `NOT_APPLICABLE_NON_NUMERICAL_REPORT_GENERATION`;
`bridgeTaskWorkflow` is classified as `NOT_APPLICABLE_NON_NUMERICAL_TASK_WORKFLOW_HANDOFF`. These are bounded
software-contract classifications, not scientific benchmark or report-approval claims. The underlying
`BenchmarkTrust` registry remains unchanged.

## Explicit limitations and stop boundary

This evidence does **not** establish simulation execution, thermodynamic or equipment-model fidelity, convergence,
component or facility-wide conservation, numerical robustness, uncertainty coverage, standards currency, causal
diagnosis, safe operating limits, report completeness, or independent benchmark agreement. It does not create, save,
render or approve Word, HTML, PDF or other external artifacts. It grants no plant, control, design, certification,
regulatory or accountable engineering authority.

The underlying simulation result, canonical model, units, assumptions, provenance, convergence evidence, limitations and
independent benchmarks remain authoritative. No production runner, tool schema, inventory classification, numerical
model, deployment profile, companion repository, persisted state or live-system integration changes in this increment.
