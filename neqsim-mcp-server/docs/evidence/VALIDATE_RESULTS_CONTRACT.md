# `validateResults` software-contract qualification

## Engineering question and maturity

Can the MCP surface deterministically apply NeqSim's existing engineering-result rules, preserve structured findings and
fail closed on malformed result JSON without presenting the validator as new scientific evidence?

Phase 0 inventory 1.42 retains this bounded behavior as **`CONTRACT_TESTED`** after merged PR #3406 established the
prerequisite Java and packaged-MCP qualification and merged PRs #3416/#3421 restored the capability-response transport
contract. The classification changes no production validator behavior or schema.

## Authoritative behavior

`NeqSimTools.validateResults` delegates to `EngineeringValidator.validate(resultsJson, context)` and then applies the
standard MCP response envelope and response-size guard. No MCP-only calculation or validation model is introduced.

The input is a JSON object containing a result package plus a context string. The reply of a NeqSim tool can be sent
unchanged. The validator applies deterministic rules for:

- temperature and pressure bounds;
- compressor pressures, efficiency, ratio, discharge temperature and power (see below);
- valve pressures;
- separator residence time and gas velocity;
- heat-exchanger approach, and the sign of the duty of heaters and coolers;
- pipeline velocity and pressure-drop ratio;
- water-dew-point indication;
- supplied mass- and energy-balance error fields; and
- the state that the result itself reports: `status`, `qualityGate` and any `converged: false`.

The rules for compressors, valves, heat exchangers, heaters, coolers and pipes run once per unit of that declared
`type`, and each finding names the unit. Results without equipment types are read as one unit, of the type that the
context names. A plain `power` field is read as compressor power only for such a unit, or, in JSON without
equipment types, when the context or an enclosing section name says compressor. Pumps report a plain `power` in W and are
never checked by these rules.

The output reports `validationContext`, finding counts, `passed`, `verdict`, and findings with stable code, severity,
message and remediation fields. `checks` lists the rules that found a value to check, and `checksRun` is their number.
Parse failure, a failed calculation, a failed quality gate and a part that did not converge are blocking. Warnings and
information remain non-blocking.

When no rule found a value, the verdict starts with `NOT_CHECKED` and `passed` is false. The same report is added to
calculation replies as `autoValidation`, so a result that no rule covers is not presented as approved. `warningCount`
holds the number of warnings, because the response envelope replaces `warnings` with its own list.

## Units, assumptions and validity range

Temperatures and pressures are read with the names that the tools write (`outletTemperature`, `dischargeTemperature`,
`outlet temperature`), with a unit in the field name (`pressureDrop_bara`) or as `{value, unit}`, and converted to
degrees Celsius and bara. `power_kW` and `power` objects with a unit of W, kW or MW are converted to kW. Bare numeric
fields use the rule's documented basis:
temperature in degrees Celsius, pressure in bara, velocity in m/s, power in kW, residence time in seconds, and mass- or
energy-balance errors as fractions. Missing
fields are skipped; validation is therefore not proof that a result package is complete. Compare `checks` with what the
decision needs.

A mass-balance error above 0.1 % is blocking, the same limit as in the process mass-balance check.

The mass- and energy-balance checks assess only supplied aggregate error values. They do not independently recompute
component, total-mass, enthalpy or facility-wide closure from a canonical `ProcessSystem`.

## Acceptance evidence

- `EngineeringValidatorTest` covers clean, warning-only, blocking, nested and malformed inputs, and per-unit compressor
  checks on a solved flowsheet with a pump.
- Its nested class `ResultValidation` sends the replies of `runProcess`, `runFlash` and `runPipeline` unchanged to the validator, one
  case for each rule, and covers input that must not be approved.
- `tests/protocol/test_validate_results_protocol.py` repeats those boundaries through the real packaged STDIO server and proves that
  inventory 1.42 records 20 explicit + 42 contract-tested + 9 confirmed gaps.
- `tests/protocol/test_mcp_server.py` retains the broad real-protocol `validateResults` call.
- `ai-mcp-protocol-qualification.yml` runs the focused Java and packaged-MCP contracts before the comprehensive suite.

The contract requires deterministic findings, fail-closed malformed JSON, standard envelope fields, no mutation, and
successful focused plus comprehensive protocol checks. The one production compatibility change is intentional:
malformed/non-object JSON changes from warning-pass to error-fail while retaining the existing `PARSE_ERROR` code,
message and remediation.

## Explicit limitations and stop boundary

This evidence does **not** establish simulation execution, thermodynamic or equipment-model fidelity, convergence,
component or facility-wide conservation, numerical robustness of an upstream calculation, standards currency, causal
diagnosis, safe operating limits, plant or control authority, design certification, or accountable engineering
approval. The supplied result's units, provenance, assumptions, convergence evidence, limitations and independent
benchmarks remain authoritative.

Java and JSON/MCP views are applicable and qualified by this increment. A separate Python calculation and notebook are
not applicable because the capability is a Java-backed transport/software contract. No schema, tool-name, agent/skill,
deployment-profile, companion-repository or live-system integration change is included.
