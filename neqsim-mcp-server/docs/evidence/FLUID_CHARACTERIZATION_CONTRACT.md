# Bounded fluid-characterization MCP evidence

Inventory 1.53 classifies `characterizeFluid` as `CONTRACT_TESTED` for a
deliberately narrow software and numerical-evidence boundary. The tool continues
to use `FluidCharacterizationRunner`, NeqSim's PR/SRK systems, Pedersen
characterization and Eclipse E300 writer. This promotion adds no parallel fluid,
EOS, heavy-end, persistence or engineering-handover model.

## Qualified surface

| Surface | Qualified behavior |
| --- | --- |
| Admission and split | Accepts one finite PR or SRK laboratory-bottle definition, 1–40 Pedersen groups, non-negative named light components, positive TBP/plus cuts and a total of 100 mol% within 0.05. The plus fraction gets exactly the requested number of groups. Unknown fields, and cut densities with a Watson factor outside 8.5 to 14.5, are refused. A factor outside 11 to 13 gives a warning. Invalid totals, bounds, cuts, EOS choices and calibration requests fail closed. |
| Bounded fit | Optionally fits only effective plus-fraction molar mass and methane-to-lumped-plus interaction coefficient to bubble pressure and stock-tank GOR. Both parameters remain inside caller-supplied bounds and convergence requires absolute residuals below 0.01 bara and 0.01 standard m³/m³. |
| Public numerical case | Replays public Volve PROLAB 93.104 bottle TS-29-06 at 106 °C. The fit targets are 273.8 bara bubble pressure and 159.1 standard m³/m³ GOR. Same-bottle Bo, bubble density, stock-oil density and gas gravity remain holdouts, not fit targets. |
| Traceable outputs | Returns the complete input, before/after values and percentage residuals, effective fit parameters, characterized component properties, phase-composition residuals, warnings, stock conditions and an in-memory E300 deck. |
| Replay and transport | Reimports the exported E300 deck and reproduces bubble pressure and GOR within 0.01. The packaged MCP test verifies discovery boundaries, the public case, deterministic replay, fail-closed input and inventory accounting through the standard response envelope. |

The checked fitted parameters are approximately 317.08 g/mol effective C10+
mass and 0.02851 methane-to-plus `kij`. The two fitted targets agree within the
fit tolerances. The same-bottle holdouts agree within 0.03 for Bo, 15 kg/m³ for
bubble density, 9 kg/m³ for stock-oil density and 0.01 for gas gravity. These are
regression tolerances around one public example, not general model-accuracy
claims or source-measurement uncertainty bounds.

## Evidence

- `neqsim-mcp-server/src/main/java/neqsim/mcp/runners/FluidCharacterizationRunner.java`
  contains the bounded split, fit, residual and E300-export route.
- `neqsim-mcp-server/src/test/java/neqsim/mcp/runners/FlowsheetStudyTest.java`
  checks deterministic public-case execution, fitted targets, independent
  same-bottle holdouts, phase-composition residuals, invalid-total rejection and
  E300 reimport/reflash. On an invented oil it checks group counts, unknown and
  missing fields, cut densities and the messages of refused inputs.
- `neqsim-mcp-server/examples/volve-single-flash.json` records the source,
  complete input, explicit assumed C6–C9 densities, fit bounds and measured
  versus assumed heavy-end information.
- `neqsim-mcp-server/tests/protocol/test_fluid_characterization_protocol.py`
  checks both phase totals and all 28 calculated-minus-measured residuals
  through the packaged MCP server, recombining the eight plus groups for C10+.
  This verifies residual reporting without asserting a phase-composition accuracy limit.
- `docs/pvtsimulation/pedersen_method_qualification.md` defines implemented,
  numerically verified and experimentally validated evidence levels and lists
  the broader heavy-fraction and PVT qualification dependencies.

## Ownership and nonclaims

The exported E300 text is replay evidence for this existing runner. Portable
canonical JSON/XML, reusable E300-fluid identity and persistence remain owned by
#5843. Engineering mappings, overlays, asset identity, interoperability fixtures,
readiness and handover remain owned by #6122. This increment changes neither
campaign's model or interfaces and reuses the same NeqSim fluid objects.

This evidence does not establish:

- accuracy of the assumed C6–C9 densities or uncertainty of the source report;
- validity for another sample, fluid type, composition, temperature, pressure,
  EOS, alpha function, mixing rule, binary interaction set, number of groups or
  lumping strategy;
- an independent hold-out bottle, broad experimental validation, parameter
  identifiability, uncertainty propagation, sensitivity or extrapolation;
- dew-point, near-critical, viscosity, caloric, transport, wax, asphaltene,
  hydrate, aqueous or solid-phase performance;
- CCE, CVD, differential-liberation, swelling, separator-train or other PVT
  experiment accuracy beyond the exact single-flash quantities checked here;
- portable-storage completeness, E300 keyword completeness or equivalence to
  the #5843 canonical JSON/XML and reusable-fluid contract;
- facility applicability, safe operating or design limits, plant or control
  authority, standards or regulatory conformance, certification, or accountable
  engineering approval.

Engineers must review sample provenance and quality, composition/recombination
basis, assumed versus measured cuts, complete EOS definition, fit targets and
bounds, residuals, warnings, parameter plausibility and independent validation
before using a characterized fluid outside this bounded evidence.
