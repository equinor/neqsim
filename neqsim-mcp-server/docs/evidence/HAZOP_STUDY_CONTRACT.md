# HAZOP study preparation software contract qualification

Inventory 1.51 promotes `runHAZOP` from `CONFIRMED_GAP` to
`CONTRACT_TESTED`. This note records a bounded software contract for
first-pass HAZOP preparation. It is not a completed HAZOP, a standards
conformance statement, a safe-operating-limit determination, or an engineering
approval.

## Qualified behavior

The MCP facade retains normal access enforcement and delegates the caller's
JSON to the existing `HAZOPStudyRunner`. The runner builds and executes the
canonical NeqSim `ProcessSystem`, derives or accepts HAZOP nodes, uses the
existing failure-mode and worksheet machinery, and optionally runs generated
scenarios against copied process models. It does not introduce an MCP-only
process, safety, consequence, or risk model.

The focused contract qualifies:

- discovery text that makes the preparation and approval boundary explicit;
- canonical process construction and baseline execution from caller JSON;
- deterministic node, failure-mode, worksheet-row, quality-gate, and report
  generation when optional scenario execution is disabled;
- caller-supplied node, safeguard, and evidence-reference preservation;
- explicit human-review and chaired-workshop gates;
- fail-closed empty, malformed, and missing-process inputs;
- normal MCP access enforcement, validation, quality-gate, and response
  envelopes;
- atomic inventory classification through both the focused and comprehensive
  packaged-STDIO harnesses.

## Evidence

The machine-readable coverage record contains six sources:

1. `HAZOPStudyRunner.java`
2. `HAZOPStudyRunnerTest.java`
3. the `NeqSimTools` MCP facade
4. `tests/protocol/test_hazop_study_protocol.py`
5. `tests/protocol/test_mcp_server.py`
6. this evidence note

The focused harness contributes five packaged-STDIO scenarios: discovery,
canonical worksheet generation, deterministic replay, fail-closed input, and
atomic inventory promotion. The existing Java runner tests independently cover
the catalog example with simulation evidence, compact top-level process input,
invalid input, and schema/example discovery.

## Security, advisory, and engineering boundary

All process definitions, nodes, safeguards, evidence references, failure modes,
and barrier-register content are caller supplied. The runner neither opens
STID, P&ID, historian, C&E, SRS, instrument, safety-system, or control-system
connectivity nor writes plant tags, sessions, setpoints, or control commands.

This classification does not establish:

- source-document, tag, evidence, model, or barrier-register completeness,
  currency, authenticity, or fidelity;
- hazard-identification, node, deviation, cause, consequence, safeguard,
  action, or scenario completeness;
- process-model, thermodynamic, numerical, consequence, frequency, risk, LOPA,
  SIL, QRA, or uncertainty accuracy;
- safeguard independence, effectiveness, survivability, availability, or
  common-cause treatment;
- IEC 61882, IEC 61511, NORSOK Z-013, company-standard, legal, or regulatory
  applicability or conformance;
- safe operating limits, risk acceptance, plant or control authority,
  certification, workshop completion, or replacement of accountable HAZOP,
  process-safety, functional-safety, or engineering approval.

Per-result assumptions, warnings, limitations, quality gates, evidence,
provenance, and validation remain authoritative. Exact-head CI is execution
evidence; file presence alone is not.
