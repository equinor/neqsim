# Pressure-relief sizing screening contract evidence

## Scope

`runRelief` is a bounded engineering-screening interface over NeqSim's existing
`ReliefValveSizing` calculations. Merged PR #3787 established the bounded qualification without changing
the canonical equations. Inventory 1.42 atomically promotes the tool to
`CONTRACT_TESTED`; this records software-contract evidence and does not add an
engineering-accuracy, standards-conformance, or certification claim.

Maximum request size is 16,384 UTF-8 bytes. Unknown cases, malformed JSON,
missing required inputs, non-finite values, non-positive physical quantities,
overpressure fractions outside `(0, 1]`, gas mass fractions outside `[0, 1]`,
and backpressure at or above calculated relieving pressure fail closed.

## Qualified routes and SI inputs

| Case | Required inputs | Qualified calculation |
| --- | --- | --- |
| `gas` | `massFlowRate_kg_s`, `setPressure_bara`, `temperature_K`, `molecularWeight_kg_mol` | API 520/API 521-oriented vapour sizing |
| `liquid` | `volumeFlowRate_m3_s`, `liquidDensity_kg_m3`, `setPressure_bara` | liquid relief sizing |
| `twoPhase` | mass flow, set pressure, temperature, gas mass fraction, gas/liquid densities, latent heat, liquid heat capacity | Leung omega-method screening |
| `fireHeatInput` | `wettedArea_m2` | API 521-oriented wetted-area heat-input screening |

Optional correction inputs retain their existing defaults. Successful responses
expose the case-specific result plus `screeningOnly=true`,
`standardConformanceClaimed=false`, and an explicit advisory boundary.

For `gas`, `liquid` and `twoPhase`, the `sizing` block gives the orifice as follows:

| Field | Meaning |
| --- | --- |
| `recommendedOrifice`, `selectedArea_in2`, `selectedArea_mm2`, `massFlowCapacity_kg_s` | one valve |
| `numberOfValves`, `valveArrangement` | equal valves in parallel, for example 3 and `3 x T` |
| `totalSelectedArea_in2`, `totalMassFlowCapacity_kg_s` | all valves together |
| `requiredMassFlow_kg_s` | required flow from the input |
| `singleOrificeAdequate` | false when the required area is above the largest standard orifice (T, 26 in²) |

A finding, such as a demand that one orifice cannot cover or a high back pressure, is given in `warnings`, and the
quality gate verdict is then `warning`. `runProcess` copies the warnings of its `reliefCases` to its own `warnings`.
Its quality gate still describes the process simulation only. A demand that needs more than 1000 valves is refused,
because it points to a wrong unit.

## Evidence

Focused Java contract tests cover all four valid routes, finite positive results,
selected-versus-required gas area, the number of valves and the capacity for
demands above the largest orifice, boundary metadata, malformed and oversized
requests, negative flow, invalid gas fraction, invalid backpressure, and unknown
cases. The packaged comprehensive MCP protocol harness invokes the real
`runRelief` tool, verifies the standard response envelope and boundary, checks a
finite conservative gas result, and confirms invalid input fails closed.

## Promotion accounting

The machine-readable record, Java promotion assertions, comprehensive packaged
protocol accounting, and current-state documentation move together from
`20/41/10` to `20/42/9`. No promotion candidate remains queued, and
`scientificValidationComplete=false`.

## Advisory boundary

The calculation does not establish relief-scenario completeness, applicable
standard edition, relieving-rate or property validity, allowable accumulation,
coefficient applicability, inlet/outlet piping acceptability, disposal-system
capacity, reaction loads, or installation suitability. It is not certification
or plant authorization. A qualified pressure-relief/process-safety review is
required before design or operational use.
