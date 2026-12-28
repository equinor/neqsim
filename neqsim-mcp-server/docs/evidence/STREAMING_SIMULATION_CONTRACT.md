# Bounded streaming-simulation contract evidence

## Scope

The `streamSimulation` MCP tool starts bounded in-process parametric,
transient, and Monte Carlo operations using existing NeqSim runners. A caller
receives an opaque operation identifier, polls paginated results, may request
cooperative cancellation, and can list only that caller's operations.

Merged qualification PR #3589 established the direct Java and packaged-MCP
evidence recorded here. Inventory `1.34 / 20+34+17` atomically promotes
`streamSimulation` from `CONFIRMED_GAP` to `CONTRACT_TESTED` without
changing production code, public schema, canonical NeqSim models, policy, or
numerical behavior.

## Contract-tested implementation boundary

`NeqSimTools.streamSimulation` applies normal Tier 3 access enforcement and
the standard MCP response envelope before delegating to
`StreamingRunner`. The runner accepts only documented actions and applies
fixed bounds before registering background work:

- 1–1000 parametric sweep points;
- 1–10,000 dynamic time steps;
- 1–1000 Monte Carlo iterations;
- a dynamic process definition no larger than 256 KiB; and
- at most 100 result records per poll.

Sweeps require a non-empty, finite, non-negative component map with a positive
total, a temperature or pressure variable (default temperature), documented units, finite
conditions, temperature above absolute zero, and positive absolute pressure.
Monte Carlo requests apply the same composition rules and require finite
distribution parameters with non-negative standard deviations. Dynamic
requests require a nested process object or non-blank JSON string plus finite
positive timing and a bounded derived step count. Poll cursors are
non-negative; continuation uses `nextPollIndex` and `hasMoreResults`.
Transport responses keep the standard top-level `status` contract
(`success` or `error`) and expose asynchronous lifecycle state separately
as `operationStatus`.

Retained terminal results do not count against the 20-operation global
active-work allowance. Per-principal concurrency is still enforced by
`McpExecutionPolicy`. Every terminal path releases its acquired slot exactly once, including a
dynamic process-build failure. A timeout outcome cannot be overwritten by a
later worker exit, and cancellation cannot overwrite an existing terminal
outcome. Timeouts and caller cancellation remain cooperative.

Operation identifiers use 144 bits of secure randomness. Poll, cancel, and
list resolve only operations owned by the current principal. Unknown and
out-of-scope identifiers return the same non-disclosing response.

## Sweep request basis and fail-closed fields

The sweep, dynamic and Monte Carlo start actions (including aliases) reject
unknown top-level fields with `UNKNOWN_FIELD`, the offending key and the
allowed fields before allocating background work. Nested process and component
objects retain their existing validation. For a temperature sweep at 60 bara:

```json
{
  "action": "startSweep",
  "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05},
  "sweepVariable": "temperature",
  "from": 260,
  "to": 340,
  "points": 5,
  "unit": "K",
  "fixedPressure": 60,
  "fixedPressureUnit": "bara"
}
```

Defaults remain SRK, model-dependent mixing rule, temperature sweep, range
0–100, 20 points, unit C, fixed pressure 1 bara and fixed temperature 25 C.
A pressure sweep requires a pressure unit. `fixedTemperature` and
`fixedTemperatureUnit` apply to pressure sweeps; `fixedPressure` and
`fixedPressureUnit` apply to temperature sweeps. The start reply reports the
sweep variable, unit, range and active fixed condition in K or bara.
The defaults are not inferred from other tools' field names.

## Direct evidence

The focused Java contract in
`neqsim-mcp/src/test/java/neqsim/mcp/runners/StreamingRunnerTest.java` covers fixed-limit
discovery, malformed and unknown actions, missing or invalid compositions,
non-positive and oversized work, invalid variables, units, physical ranges,
distributions and timing, negative cursors, unknown cancellation, and a real
two-point SRK sweep lifecycle. The field-validation regression also checks
both sweep aliases, rejected state aliases and misspellings, the dynamic and
Monte Carlo start actions, startup basis and a five-point SRK sweep against
independent direct flashes. Existing
`McpPrincipalScopingTest` independently verifies that one principal cannot
poll, cancel, or list another principal's operation.

The packaged `neqsim-mcp-server/tests/protocol/test_streaming_protocol.py` harness starts
the shaded server over STDIO and includes nine transport-level scenarios. It
checks discovery language, standard response evidence, fixed limit reporting,
fail-closed requests, a canonical two-point NeqSim sweep, pagination metadata,
non-disclosing cancellation, rejected unknown fields and visible startup
basis. The comprehensive MCP regression remains the
authoritative 71-tool surface check.

## Evidence and advisory boundary

The contract proves bounded request admission, in-process lifecycle
accounting, principal-scoped lookup, canonical runner delegation, structured
errors, standard MCP envelopes, and packaged transport. It does not establish
EOS or process-model numerical accuracy, convergence for arbitrary inputs,
statistical or uncertainty validity, completeness of sampled distributions,
real-time deadlines, durability, recovery after restart, multi-instance
coordination, distributed execution, external queues, hard process isolation,
cooperative interruption of every numerical kernel, external IAM or transport
security, tenant isolation beyond the request context, plant control or
write-back, standards compliance, certification, or accountable engineering
approval. Each result retains the applicability and validation boundary of the
underlying NeqSim model and must be independently reviewed.

## Inventory continuity

Current Phase 0 inventory version `1.42` records `20` explicit-trust tools,
`41` contract-tested tools, `10` confirmed gaps, and zero queued promotion
candidates. The evidence sources resolve to the canonical streaming runner,
focused Java and principal-scoping tests, the packaged streaming harness, the
comprehensive MCP harness, and this document. Phase 0 remains incomplete and
`scientificValidationComplete=false`.
