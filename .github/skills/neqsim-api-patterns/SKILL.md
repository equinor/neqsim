---
name: neqsim-api-patterns
description: "NeqSim Java/Python API patterns for fluids, flashes, process equipment and units. USE WHEN: selecting EOS/mixing-rule selection and property retrieval, including viscosity, thermal conductivity, binary/effective diffusion, gas-oil-water interfacial tension and black-oil PVT table conversion. Follow linked references for exact model selection, initialization and tested examples."
last_verified: "2027-01-01"
---

# NeqSim API Patterns

Copy-paste reference for common NeqSim operations. Java code targets Java 17 in core and Java 21 in the MCP server.

For shared physical constants outside thermo, use `neqsim.util.constants.PhysicalConstants`;
the legacy `ThermodynamicConstantsInterface` retains declared compile-time aliases.
To convert Sm3 (15 °C) or Nm3 (0 °C) of pure CO2 or methane to mass, use `PureGasDensity` in the same package.
Do not claim unit conversions are fully independent yet: `BaseUnit` keeps the legacy
thermo interface for type/serialization compatibility. See
[utilities modularization](../../../docs/util/README.md#shared-constants-and-modularization).

For declarative flowsheets, `ProcessSystem.fromYamlFile(path)` and `fromYaml(text)` accept the same named equipment, inlets and units as `fromJson`. See the [canonical process schema](../../../docs/process/json_process_models_and_systems.md).

Use progressive disclosure: search headings and read only the task-relevant section.
For property-model selection, diffusion or gas-oil-water interfacial tension, read
[references/physical-properties.md](references/physical-properties.md) and its tested guides.
For liquid hydrocarbon conductivity, inspect `getConductivityModelWarning()` on
the phase physical properties after flashing and report any limitation.
For black-oil tables, conversion and reservoir export, use `docs/blackoil/README.md` and
the `pvt-simulation` agent. For APIs absent from this recipe list, follow
[source/runtime discovery](../../../docs/development/AGENT_CAPABILITY_DISCOVERY.md).

## MCP server vs. Python/Java API — which to use

For TV/PV flashes pass explicit total volume (`m3`, `L`, `cm3`) or molar
volume (`m3/mol`). On 3.32.0 use total `m3` only. The one-argument overload
expects internal volume, not SI. Reject a pressure-limit failure.
`TVflash` uses `getVolume`, without volume correction. For a measured volume or a
volume from a reported density use `TVflashCorrectedVolume`; for liquids the pressure
differs by up to 100 bar or more. MCP `runFlash` `TV` uses the corrected volume.
NeqSim 3.32.0 can return a TV state with a wrong volume for boiling pure fluids, LPG
and LNG: compare `getVolume("m3")` with the target. Later versions throw instead.
For pure CO2 tanks using Span–Wagner, source versions containing the direct-saturation TV/VU
fix use the vapor-pressure ancillary to retain both roots and solve phase fraction. Verify volume
and internal energy after each step; do not infer this support in an older released runtime.

**Default policy: prefer MCP** for a bounded calculation when its capabilities
and version fit the request. Reproducible Python or Java is also appropriate
when better suited, particularly to test checkout behavior against a different
MCP server version. Identify the source and version used. Concretely:

1. **Curated tool exists** (`runFlash`, `runProcess`, `runPVT`, `getPhaseEnvelope`,
   `sizeEquipment`, `calculateStandard`, `runFlowAssurance`, `runBatch`, ...) →
   prefer it. Confirm field names with `getSchema`/`validateInput` first.
   Pass structured arguments (`components`, `processJson`, `...Json`) as JSON
   objects. Pass batch cases, optimization trials and readbacks as arrays. Encoded JSON strings also work.
2. **No curated tool, but it might still be reachable** → consider `runCapability`
   (`search` → `inspectApi` → invoke).
3. **`runCapability` reports `inspect-only`, or the task needs loops/plotting/
   state/notebooks/reports** → use the Python API or Java in a checkout.
4. **NeqSim itself lacks the capability** (not a packaging gap, an engine gap)
   → implement it in Java with tests (`spotless:apply`) rather than working
   around it with ad-hoc Python; see `neqsim-troubleshooting` and the
   continuous-improvement rule in `AGENTS.md`.

Both the MCP tools and the Python/Java API call NeqSim, but their deployed
versions can differ and must not be assumed equivalent. MCP additionally gives a stable
JSON contract, schema validation, and provenance/quality-gate info (EOS,
convergence, benchmark trust, standards) for free.

| Use the **MCP server** (`mcp_neqsim_*` tools) when... | Use the **Python/Java API** (`import neqsim`, or Java in a checkout) when... |
|---|---|
| No dev environment is available (chat-only client, no terminal/Python/JVM) | Building a task notebook, multi-unit flowsheet, or anything with loops, custom logic, plotting, or state you inspect between steps |
| The need is one bounded calculation a curated tool already covers (`runFlash`, `runProcess`, `getPhaseEnvelope`, `sizeEquipment`, `calculateStandard`, ...) | The calculation is not covered by a curated tool and `runCapability` routes it `inspect-only` (no safe generic invocation exists) |
| You want the built-in provenance/quality-gate envelope (EOS, convergence, benchmark trust, standards) with no extra code | The run is long or iterative (Monte Carlo, sweeps, optimizer loops) — `runCapability`'s cooperative timeout is for short calls; a script has none |
| A different agent/tool needs the result over a stable JSON contract (`composeWorkflow`, `composeMultiServerWorkflow`, cross-client interoperability) | You are inside the `/solve-task` workflow — task folders, validators, report generation, and the NeqSim Runner are Python-only, not exposed over MCP |
| Doing bounded discovery of a capability before writing code (`runCapability` search, `inspectApi`) | You need direct object access (intermediate phase properties, custom equipment subclassing, mechanical design classes) beyond what any tool exposes |

In a session with both available (e.g. this workspace), default to a curated MCP
tool for a single quick calculation or lookup when its version is suitable.
Use code when it better fits the request or the task needs custom logic or a
deliverable (notebook, report, task folder). See `neqsim-task-workflow` skill §0.6 for the matrix by
*environment* (workspace checkout / pip toolkit / chat-only) rather than by task.

## MCP Runtime Capability Routing

For ISO 6976 on `calculateStandard`, specify `volumeReferenceTemperature_C`,
`energyReferenceTemperature_C` and `calculationType` together in `standardConfig`.
Check `edition` and `energyUnit` before selecting a result key. Older 3.32.0
servers ignore the 2016 reference options; use the four-argument Java constructor there.

The other standards of `calculateStandard` give named values with the unit in the name.
AGA3 needs `orificeDiameter_mm`, `pipeDiameter_mm` and `differentialPressure_mbar`, AGA7 needs
`pipeDiameter_mm` and `velocity_m_s`, and ISO15112 needs `volumeFlowRate_Sm3_h`. Read
`specificationLimits` to see which limit failed. A standard without limits says so in
`specificationCheck`; do not report that as on specification. Servers up to 3.32.0 give no values
for these standards; use the Java classes there.

When a calculation is not exposed by a curated MCP domain tool, use the generic runtime index
before proposing a new tool:

1. Search with `runCapability({"action":"search","query":"<domain method>"})`.
2. Inspect the selected class with `inspectApi` to pin the deployed signature.
3. Follow the returned route:
     - `static-json`: invoke through `runCapability` with exact `className`, `methodName`,
         `parameterTypes`, and ordered JSON `arguments`.
     - `process-json`: build the stateful equipment through `runProcess`.
     - `inspect-only`: use a curated tool or add an explicit, reviewed adapter.

Discovery is broader than execution by design. `runCapability` only invokes public static methods
in approved domain packages with scalar, enum, or bounded-array JSON types; MCP runners, raw generic
containers, oversized payloads, arbitrary objects, and instance methods are excluded. Its timeout
uses cooperative Java interruption, so route long-running calculations through a curated runner or
`runProcess`. Treat runtime presence as capability evidence, then check tests, benchmark trust, and
standards before using the result for engineering decisions.

### MCP tool inputs: schema first, validate, then run

Use each calculation tool's input schema (`run*`, `sizeEquipment`, `designUtilities`, `calculateStandard`)
for documented field names and units. Schema coverage varies by tool and calculation route.
Do not guess field names such as `flowRate_kg_hr` or `setPressure_barg`:

1. `getSchema("run_relief", "input")` — snake_case or camelCase (`runRelief`) both resolve.
   `required` / `allOf` (mode-dependent, e.g. `case: gas`) / `oneOf` tell you what to send.
2. `validateInput({"tool": "runRelief", "input": {...}})` — any tool; returns
   `SCHEMA_VIOLATION` issues naming the missing or mistyped field, and `UNKNOWN_FIELD` warnings
   on the covered request routes (see the server guide). Fix those too: the warning alone does not
   invalidate the request, but a schema violation (including a field forbidden by `additionalProperties: false`)
   does. Do not infer a pressure or temperature basis from an ambiguous hint. A skipped-field caveat
   means the check was not performed for this request. In a process definition, `UNKNOWN_PROCESS_FIELD`
   also names a known field at the wrong level, such as `autoSizing` inside an area. Flash and process JSON may also be passed bare
   (auto-detected).
3. Run, then read `status`, `qualityGate`, `provenance.converged` and `warnings`.

Process JSON pre-flight is strict: `UNRESOLVED_INLET` (an `inlet` naming no unit — feeds are
units of `"type": "Stream"`), `MISPLACED_UNIT_PARAMETERS` (keys beside `properties`, e.g.
`outletPressure_bara`; they are otherwise ignored and the unit runs on defaults) and
`UNRECOGNIZED_INPUT_SHAPE` (no `process`/`areas`/`components`) are errors, and `runProcess`
refuses to report success for a disconnected flowsheet. `runFlowAssurance` `hydrateRiskMap`
requires `water` in the composition; an unavailable hydrate temperature is returned as
`RESULT_NOT_AVAILABLE`, never as `LOW` risk (`RiskLevel.UNKNOWN` in Java).

On a failed forward `PipeBeggsAndBrills` run, check the `PROCESS_EXECUTION_FAILED` entry for
`partialResults`. Report `failedIncrement` and `lastValidPressureBara` as diagnostics only.
Keep the failed quality gate. See the [pressure trace fields](../../../docs/integration/mcp_server_guide.md#diagnosing-a-failed-pipe-pressure-calculation).

## EOS Selection Guide

| Fluid Type | Java Class | Mixing Rule |
|-----------|-----------|-------------|
| Dry/lean gas, simple HC | `SystemSrkEos` | `"classic"` |
| General hydrocarbons, oil | `SystemPrEos` | `"classic"` |
| **Matched to commercial simulator PR-LK** | **`SystemPrLeeKeslerEos`** | `"classic"` |
| Water, MEG, methanol, polar | `SystemSrkCPAstatoil` | `10` (numeric) |
| Custody transfer, fiscal metering | `SystemGERG2008Eos` | (none needed) |
| Electrolyte systems, **hydrate with salt brine** | `SystemElectrolyteCPAstatoil` | `10` |
| Volume-corrected SRK | `SystemSrkEosvolcor` | `"classic"` |
| Predictive group contribution (UMR-PRU) | `SystemUMRPRUMCEos` | `setMixingRule("HV", "UNIFAC_UMRPRU")` |

**UMR-PRU mixing rule:** the two-argument form is required. `setMixingRule(EosMixingRuleType.HV)` (or copying
`otherFluid.getMixingRule()`) selects NRTL-modified Huron-Vidal, not the UMR-PRU UNIFAC model, and silently changes
dew points (about 2 C in a lean-gas check).

**Mercury and water with UMR-PRU:** `SystemUMRPRUMCEos` uses the mercury and water group parameters of the mercury
calculator (libhg 2.0.3), so it forms an aqueous phase and distributes mercury between gas, oil and water like that
calculator. Checked 2026-11-19 on 13 cases (-30 to 60 C, 21 to 70 bara): mercury mole fractions within 1 % for
fluids up to nC20 and within 5 % with n-alkanes up to nC39. It is not valid for mercury with MEG or TEG (gas
mercury 130 to 2400 times too low). UMR-CPA keeps its own water parameters in the `UNIFAC*_UMRCPA` tables. For a
fluid that may hold more mercury than it dissolves, run `new MercuryPhaseEquilibrium(fluid).run()`
(`neqsim.thermo.util.mercury`) and read `getFreeMercuryState()`, `getFreeMercuryFraction()` and
`getMercuryConcentration(phase, "ug/Sm3")`; an ordinary `TPflash` instead forms a mercury-rich liquid. Details:
[Mercury thermodynamics](../../../docs/thermo/mercury_thermodynamics.md).

**Mercury through a process:** convert the study fluid with
`MercuryFluidConverter.toUmrPruMc(fluid, content, unit)` (keeps E300 pseudo-components; content of the whole
fluid in `ug/Sm3`, `ug/kg`, `ppb` or `mole fraction`), build the process with it, call
`MercuryProcessAnalyzer.setFreeMercuryAccumulation(process, true)` so separators hold back free mercury, run, and
read `MercuryProcessAnalyzer.analyze(process)` (`neqsim.process.util.mercury`): per stream
`getMercuryFlowRate("g/day")`, `getSaturationRatio()`, `getFreeMercuryState()` and
`getMercuryConcentration("gas", "ug/Sm3")`. With `setMixingRule("HV")` a UMR-PRU fluid uses `UNIFAC_UMRPRU`; never
use the classic mixing rule with it. Workflow: `neqsim-mercury-distribution-study` skill and
[Mercury distribution studies](../../../docs/process/mercury-distribution-study.md).

**PR-LK vs PR78**: `SystemPrLeeKeslerEos` uses PR76 alpha for ALL ω:
`m = 0.37464 + 1.54226ω − 0.26992ω²`. Standard `SystemPrEos1978` uses a modified
cubic for ω > 0.49. Use PR-LK when matching commercial simulator models that use
this EOS label.

**Liquid diffusion** — For Wilke-Chang, verify the pure solvent viscosity in cP
and the fitted range before interpreting a binary diffusivity.

**Aqueous salt viscosity:** default `WaterPhysicalProperties` automatically
selects the Laliberté correlation only for NaCl, including a balanced 1:1
`Na+`/`Cl-` pair. Other active solutes use the general liquid-mixture
calculation. Explicit `SaltWaterPhysicalProperties` retains the legacy
recognized-salt options. With up to 2 mass % dissolved hydrocarbons in an
otherwise water and salt phase, explicit brine viscosity uses the normalized
water and salt mass. This screening approximation ignores the direct
hydrocarbon contribution. This does not
qualify isolated ions or other dissociated electrolyte mixtures; do not treat
the component database's repeated `LIQVISC` tuple as measured transport data.
See [viscosity model scope](../../../docs/wiki/viscosity_models.md#13-salt-water-laliberté).

## Fluid Creation (Required Sequence)

```java
// 1. Create: temperature in KELVIN, pressure in bara
SystemInterface fluid = new SystemSrkEos(273.15 + 25.0, 60.0);

// 2. Add components (name, mole fraction)
fluid.addComponent("methane", 0.85);
fluid.addComponent("ethane", 0.10);
fluid.addComponent("propane", 0.05);

// 3. MANDATORY: set mixing rule — NEVER skip
fluid.setMixingRule("classic");
// A component added later: releases up to 3.32.0 need setMixingRule again (this resets fitted kij).
// Newer source reads only the new pairs at the next flash; electrolyte models still need setMixingRule.

// 4. Optional: multi-phase check for water/heavy systems
fluid.setMultiPhaseCheck(true);
```

## Oil Characterization (C7+ Fractions)

```java
fluid.addTBPfraction("C7", 0.05, 92.0 / 1000, 0.727);   // name, moleFrac, MW_kg/mol, density
fluid.addTBPfraction("C8", 0.04, 104.0 / 1000, 0.749);
fluid.addPlusFraction("C20", 0.02, 350.0 / 1000, 0.88); // no "+" in the name -- breaks parsing
fluid.getCharacterization().configureLumping().model("standard").totalPseudoComponents(6).build();
fluid.getCharacterization().characterisePlusFraction();
fluid.setMixingRule("classic"); // MUST come AFTER characterisePlusFraction() -- see below
```

**Do not call `fluid.getCharacterization().getLumpingModel().setNumberOfLumpedComponents(n)`
directly on the default ("standard") lumping model** -- confirmed
(2026-10-12, PR review) that `StandardLumpingModel.generateLumpedComposition()`
overwrites `numberOfLumpedComponents` with `numberOfPseudocomponents` (both
default to 7) at generation time, so `setNumberOfLumpedComponents(6)` alone
silently produces 7 pseudo-components, not 6. Use
`configureLumping().model("standard").totalPseudoComponents(n).build()`,
which sets `numberOfPseudocomponents` directly and is the value the
generator actually reads.

## Loading Fluids from E300 Files

NeqSim can read Eclipse E300-format fluid files with full component properties
and binary interaction parameters:

```java
// Load fluid from E300 file (returns SystemInterface with PR-EOS)
SystemInterface fluid = EclipseFluidReadWrite.read("path/to/fluid.e300");
// Returns a PR-EOS fluid with all components, properties, and BIPs set
```

For portable process definitions that already hold authorized E300 bytes, use
`EclipseFluidReadWrite.readForProcess(deckBytes)`. It parses UTF-8 directly
without a temporary file or host-path access, applies the same strict mole-fraction
rules as `readForProcess(path)`, and rejects inputs above 2 MiB or 256
components. Keep the exact source bytes and checksum in the enclosing artifact.
This API preserves E300 parameters; it does not translate EOS models or activate
the separate PR `OMEGAB` opt-in.

When a loaded fluid is embedded in `ProcessSystem.toJson()` or `ProcessModel.toJson()`, binary
interaction entries stay compact: `comp1`, `comp2`, and `kij` cover an ordinary symmetric pair.
The optional `kijT1` field carries its shared temperature coefficient. Composition-dependent
`CLASSIC_TX_CPA` pairs add `kji` and/or `kjiT1` only when the `comp2`-rich limit differs; `kij` and
`kijT1` then denote the `comp1`-rich limit. The selected mixing rule defines the temperature law
and coefficient units. Do not change the rule during transfer. Import rejects non-finite values
and rule/field combinations that would otherwise ignore or symmetrize a coefficient. See the
[process JSON and E300 guide](../../../docs/process/process_json_export_and_e300_fluids.md).

**Required E300 sections**: `CNAMES`, `TCRIT`, `PCRIT`, `ACF`, `MW`, `TBOIL`,
`VCRIT`, `PARACHOR`, `BIC`, `ZI`.

**Optional E300 sections** (NeqSim parses and applies these):
- `OMEGAA` / `OMEGAB` — per-component OmegaA/B overrides (applied after `init(0)`)
- `BICS` — surface-condition BICs (parsed, same lower-triangular format as `BIC`)
- `SSHIFT` / `SSHIFTS` — optional reservoir and surface volume shifts. An explicit zero means zero translation. If both arrays are present, the surface shifts take precedence.
- `PEDERSEN` — activates Pedersen viscosity model

**Units**: `METRIC` and `FIELD` decks are both converted to K, bara and m3/kmol. A deck without a unit keyword is read as
`METRIC`. `LAB` and `PVT-M` decks are refused, and so is a deck where the critical point of a known component does not fit
the unit keyword. Correct the deck then; do not work around the error.

**EOS keyword determines fluid class:**
- `EOS\nSRK /` → `SystemSrkEos`
- `EOS\nPR /\nPRCORR` → `SystemPrEos1978`
- `EOS\nPR /\nPRLKCORR` → `SystemPrLeeKeslerEos` ← use for PR-LK matching
- `EOS\nPR /` → `SystemPrEos`

**CRITICAL**: The `BIC` section must ALWAYS be present. If omitted, NeqSim
defaults to zero BIPs (no crash, but results may differ significantly from the
source simulator). The `PARACHOR` section is also required — estimate unknown
values with `4.0 * MW^0.77`.

**Component name mapping**: `C1`→methane, `C2`→ethane, `C3`→propane,
`iC4`→i-butane, `C4`→n-butane, `iC5`→i-pentane, `C5`→n-pentane,
`C6`→n-hexane, `N2`→nitrogen, `CO2`→CO2, `H2O`→water. All other names are
treated as TBP pseudo-fractions via `addTBPfraction()` — including aromatics
(Benzene, Toluene, etc.).

```python
# Python usage — auto-detects EOS from file
from neqsim import jneqsim
EclipseFluidReadWrite = jneqsim.thermo.util.readwrite.EclipseFluidReadWrite
fluid = EclipseFluidReadWrite.read("path/to/fluid.e300")

# Force a specific EOS regardless of what's in the file
SystemPrLeeKeslerEos = jneqsim.thermo.system.SystemPrLeeKeslerEos
target_fluid = SystemPrLeeKeslerEos(288.15, 1.01325)
fluid = EclipseFluidReadWrite.read("path/to/fluid.e300", target_fluid)
```

**JSON process builder also supports PR-LK** via `"model": "PR_LK"`:
```json
{ "fluid": { "model": "PR_LK", "temperature": 288.15, "pressure": 50.0, ... } }
```

## Flash Calculations and Property Retrieval

Check `tools/list` for the optional `runFlash` targets `enthalpy` (PH, J/mol),
`entropy` (PS, J/molK) and `volume` (TV, m3/mol). Pass the matching number or
`{value, unit}` object at the top level. On older transports without these
arguments use a single `runBatch` case with an explicit unit (total `m3` for TV).

For model-specific TP flashes, see the [flash method reference](../../../docs/thermodynamicoperations/README.md#common-flash-specifications).

```java
ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

// CRITICAL: call initProperties() AFTER flash, BEFORE reading properties
// init(3) alone does NOT initialize transport properties — they return ZERO
fluid.initProperties();

// Bulk properties
double density = fluid.getDensity("kg/m3");
double molarMass = fluid.getMolarMass("kg/mol");
double Z = fluid.getZ();

// Phase properties
double gasDensity = fluid.getPhase("gas").getDensity("kg/m3");
double gasViscosity = fluid.getPhase("gas").getViscosity("kg/msec");
double gasThermalCond = fluid.getPhase("gas").getThermalConductivity("W/mK");
double gasCp = fluid.getPhase("gas").getCp("J/kgK");

// Phase checks
int numPhases = fluid.getNumberOfPhases();
boolean hasGas = fluid.hasPhaseType("gas");
```

For [component reference properties](../../../docs/thermo/reading_fluid_properties.md#pure-component-properties),
`getNormalLiquidDensity()` returns g/cm³ and `getPC()` returns bara. Request
`"kg/m3"` and `"Pa"` explicitly for SI calculations.

### Other Flash Types

```java
ops.PHflash(enthalpy);                  // Pressure-Enthalpy
ops.PSflash(entropy);                   // Pressure-Entropy
ops.dewPointTemperatureFlash();          // Dew point temperature
ops.bubblePointPressureFlash();          // Bubble point pressure
ops.hydrateFormationTemperature();       // Hydrate T at given P
ops.calcPTphaseEnvelope();              // Phase envelope
```

> **Saturation flashes can fail without throwing.** A failed continuation in
> `dewPointPressureFlash()` / `bubblePointPressureFlash()` can leave a
> non-physical pressure on the system and return normally. In a single run someone
> notices; inside a Monte Carlo loop it silently poisons a percentile. Validate the
> result on physical grounds instead of trusting the absence of an exception:
> ```python
> ops.dewPointPressureFlash()
> p_dew = fluid.getPressure()
> if not (10.0 < p_dew < 3.0 * p_reservoir):
>     p_dew = float("nan")     # reject, do not propagate
> ```
>
> **A plausible value can still be a false root — the start pressure matters.**
> For a CO2-rich volatile oil (GOR 383 Sm3/Sm3, 43 % CO2 in gas, 80 C) the same
> fluid gave Psat = 474 bara when the flash started at 300 or 450 bara, but
> 584 bara when it started at the 641 bara reservoir pressure — and a TP flash
> at 480-640 bara is single-phase. Start below the expected saturation pressure
> and confirm the root with a stability check either side:
> ```python
> b = fluid.clone(); b.setPressure(0.5 * p_reservoir)
> ThermodynamicOperations(b).bubblePointPressureFlash(False); psat = b.getPressure()
> phases = []
> for dp in (-5.0, 5.0):
>     c = fluid.clone(); c.setPressure(psat + dp)
>     ThermodynamicOperations(c).TPflash(); phases.append(c.getNumberOfPhases())
> assert phases == [2, 1], "bubble point not bracketed by a phase change"
> ```
>
> **Close to the critical temperature** the bubble pressure call searches with TP flashes when
> the fast solver fails (mixtures without water, ions and reactions). An `IsNaNException` then
> means no bubble point, or a temperature within about 1 K of the critical one. NeqSim 3.32.0
> also throws from about 5 % below the pseudo-critical temperature, depending on the start
> pressure (98 % CO2 with 2 % N2 at 22 °C fails from 1 to 300 bara). With that release, use
> `calcPTphaseEnvelope()` or a scan of TP flashes.
>
> **No dew point and no convergence are different failures.** After 3.32.0, the dew point calls throw
> `NoDewPointException` (a subclass of `IsNaNException`) above the cricondentherm or cricondenbar. Do
> not retry with another start value. Older versions give "Could not find solution" for both cases;
> compare with `calcEnvelopeExtrema()` or an envelope there.
>
> **Pure components are different.** `bubblePointPressureFlash()` and
> `dewPointPressureFlash()` return a vapor pressure only for two separate density roots
> with equal fugacity, whatever the start pressure, and throw otherwise. NeqSim 3.32.0 and
> older could return the starting guess for CPA, PC-SAFT and other models that are not plain
> SRK or PR (CPA propane at 340 K: 38.0 bara instead of 23.9). With those releases, use SRK
> or PR for the vapor pressure of a pure hydrocarbon.

### Re-flashing a characterised fluid many times (CRITICAL for loops)

To take a phase's composition and flash it somewhere else — produced gas at each
depletion step, a recycle stream, a Monte Carlo realization — **clone the already
characterised fluid and overwrite its composition**. Do NOT rebuild it with
`addTBPfraction`: that re-runs the TBP characterisation on every call.

```python
probe = fluid.clone()
probe.setTemperature(T_res + 273.15)
probe.setPressure(p)
ns.ThermodynamicOperations(probe).TPflash()
probe.initProperties()

gas_phase = probe.getPhase("gas")
produced = fluid.clone()                        # keeps the characterisation
produced.setMolarComposition(
    [gas_phase.getComponent(i).getx()
     for i in range(probe.getNumberOfComponents())])
produced.setTemperature(288.15)
produced.setPressure(1.01325)
ns.ThermodynamicOperations(produced).TPflash()  # -> CGR, gas gravity, etc.
```

Measured on a 26-component P/A gas condensate with nine pressure nodes: the
`addTBPfraction` rebuild cost **4.96 s** per realization against **0.97 s** for
the clone-and-overwrite route, for bit-identical results. Over a 4000-member
ensemble that is the difference between three hours and four minutes — i.e.
between propagating uncertainty through the model and deciding not to.


## Unit Conventions

Use the unit utilities directly for conversions; their pressure, temperature,
length and time converters accept documented case aliases and reject unsupported
units. Use difference conversions for pressure drops and temperature changes.
Pressure and temperature conversions are rounded once (no round trip through Pa or K),
so do not keep local conversion arithmetic to protect specification limits.
See [Unit Conversion Guide](../../../docs/util/unit_conversion.md).

| Quantity | Constructor default | Setter pattern |
|----------|-------------------|----------------|
| Temperature | **Kelvin** | `setTemperature(25.0, "C")` |
| Pressure | **bara** | `setPressure(50.0, "bara")` |
| Flow rate | — | `setFlowRate(50000.0, "kg/hr")` |
| Getting temp | Returns **Kelvin** | `getTemperature() - 273.15` for °C |

### Non-obvious return units

| Call | Returns | Trap |
|------|---------|------|
| `stream.getGCV("volume", 15, 15)` and `getWI` | **J/Sm³** | The last argument is combustion °C. For cross-version use, divide this legacy volume result by 1e6 for MJ/Sm³. Explicit MJ results on corrected builds need no further scaling. |
| `Standard_ISO6976(sys, 15, 15, "volume").getValue("GCV")` | **kJ/Sm³** (~40 000) | Dividing by 1e6 gives a nonsense 0.04 MJ/Sm³ — divide by **1e3** |
| `Standard_ISO6976(...).getValue("WI")` | **kJ/Sm³** | Same |
| `Standard_ISO6976(...).getValue("GCV")` on a fluid never initialised | **0.0** (WI `NaN`) | Call `fluid.init(0)` after `setMixingRule`, before `calculate()`; `init(0)` alone is enough (tested 2026-11-26, 90 % CH4 / 10 % C2H6: 40 641 kJ/Sm³ GCV at 15/15) |
| `SURFCostEstimator.setContingencyPct(x)` | — | Takes a **fraction** (0.35), not a percent, despite the name. Same for `WellCostEstimator` |
| `Cooler.getDuty()` | **W** | Divide by 1e3 for kW |

### Dense-phase CO₂ needs GERG-2008, not a cubic

Benchmarked against CoolProp (Span-Wagner) — density deviation at 40 °C / 100 bara and
100 °C / 200 bara:

| System class | Deviation |
|---|---|
| `SystemSrkEos` | −14.1 % / −7.3 % |
| `SystemPrEos`, `SystemPrEos1978`, `SystemUMRPRUMCEos` | −12.4 % / −6.1 % |
| `SystemSrkCPAstatoil` | −17.5 % / −10.3 % |
| **`SystemGERG2008Eos`** | **+0.01 % / +0.02 %** |

These two pure-CO₂ density comparisons do not qualify every mixture, caloric property,
phase boundary or equipment duty. Select the model for the actual composition and required
properties; verify component support and validate the relevant pressure-temperature range.
Use a reference EOS benchmark where applicable. For water, inhibitors, electrolytes or
multiphase CO₂ mixtures, assess the appropriate mixture/association model separately rather
than extrapolating this density table into a universal GERG recommendation.

### CPA liquid-water caloric accuracy

Default `SystemSrkCPAstatoil` water Cp can be 8–17% low at 5–60 °C even when
density is accurate. For qualified pure-water duty calculations, explicitly
select `setUseCaloricWaterAlpha(true)`, then TP flash and initialize properties.
The calibration changes the EOS alpha and its derivatives consistently; never
patch Cp alone or fit water ideal-gas Cp to compensate for a liquid error.
Caloric checks cover 5–150 °C and 1–100 bara (stable liquid); density qualification
is 5–60 °C. For NaCl or KCl brines on `SystemElectrolyteCPAstatoil`, the same
opt-in reduced Cp error in the 25–50 °C test cases. Use the reported composition
bounds and distinguish the aqueous `getWaterDensity("kg/m3")` correlation from EOS
density. For reactive brine initialize reactions before the database and mixing
rule. Consult the documented limits for pH, hydrates and other mixtures. See
[CPA water caloric guidance](../../../docs/thermo/cpa_water_caloric.md)
for results, provenance and limitations. Legacy behavior remains the default.

## Process Equipment Patterns

### Standard outlet-stream contract

Equipment that produces phase-separated gas and liquid products must expose the
conventional `getGasOutStream()` and `getLiquidOutStream()` methods. A
three-phase unit should also expose its conventional water outlet. Domain names
such as `getOverheadGasStream()`, `getLeanLiquidStream()`, or
`getBottomsStream()` are useful aliases, but they supplement rather than replace
the conventional accessors and must return the same stream objects.

Every equipment class must also report all connected streams through
`getInletStreams()` and `getOutletStreams()`. These topology lists must contain
the live public stream objects, not clones or solver-internal tray streams. Once
an outlet has been handed to downstream equipment, preserve its object identity
across `run(...)` calls by updating its thermodynamic system in place or using
the established identity-preserving adoption helper.

When publishing an equilibrium outlet, apply `SystemInterface.setTotalFlowRate(...)`
before the final TP flash: the rate setter calls `init(0)` and resets the phase state.
Initialize thermodynamic and transport properties with `initProperties()` after the
flash, then publish without further rate mutations. Check raw outlet Cp, phase identity
and component closure before any caller-side reflash; a sequential heat-transfer test
can expose stale properties that a mass-balance test misses. See
`TwoFluidPipeOutletThermodynamicsTest` and issue #3685. Handle zero inventory separately
because its intensive properties are undefined.

For phase-separated equipment, add a focused contract test after a successful
solve that verifies:

- `assertSame` between conventional accessors, domain aliases, and the matching
    entries in `getOutletStreams()`;
- the gas product contains a `gas` phase and the liquid product contains an
    `oil`, `liquid`, or `aqueous` phase;
- expected product flows are positive and total/per-component balances close;
- outlet identity remains unchanged after a warm rerun or changed feed.

Do not add a new equipment-wide interface solely for gas/liquid naming. The
generic topology contract belongs to `ProcessEquipmentInterface`; conventional
phase-product methods belong on the phase-separating equipment abstraction.

### Stream

```java
Stream feed = new Stream("feed", fluid);
feed.setFlowRate(100.0, "kg/hr");
feed.setPressure(50.0, "bara");
feed.setTemperature(30.0, "C");
```

### Separator

```java
Separator sep = new Separator("HP Sep", feedStream);
Stream gasOut = sep.getGasOutStream();
Stream liqOut = sep.getLiquidOutStream();
```

**Separator class ↔ orientation (affects gas-capacity results):**

| Class | Default orientation | Use for |
|-------|--------------------|---------|
| `Separator`, `ThreePhaseSeparator` | **horizontal** | horizontal separators (VA-tag) |
| `GasScrubber`, `GasScrubberSimple`, `NeqGasScrubber` (2-phase) | **vertical** | vertical scrubbers (VG-tag) |
| `ThreePhaseGasScrubber` (3-phase) | **vertical** | vertical 3-phase scrubbers |

A horizontal vessel derates the gas area by the design liquid level (default 80% →
gas area `(1−0.8)=0.2×`), so using a horizontal `Separator`/`ThreePhaseSeparator`
for a physically **vertical** scrubber over-reads `getGasLoadFactor()` /
`getGasSuperficialVelocity()` by ~5×. Prefer the `*GasScrubber` classes for vertical
scrubbers, or override with `sep.setOrientation("vertical")`. `setInternalDiameter()`
propagates correctly through `run()` — the trap is orientation, not diameter.

### Separator Mechanical Design (Physical Configuration)

Physical dimensions, internals, and design parameters are configured through
`SeparatorMechanicalDesign` — NOT directly on `Separator`. The `Separator`
class handles process simulation (flash, entrainment); `SeparatorMechanicalDesign`
owns the physical vessel design.

Set the operating envelope before sizing. `calcDesign()` can resize the vessel.
Read `wallThicknessBasis` in `design.toJson()` for the pressure and plate inputs used
at the final diameter. A null value means the calculation basis is unavailable.
See [Auditing separator wall thickness](../../../docs/process/mechanical_design.md#auditing-separator-wall-thickness).

```java
// After process.run():
sep.initMechanicalDesign();
SeparatorMechanicalDesign design =
    (SeparatorMechanicalDesign) sep.getMechanicalDesign();

// Design envelope
design.setMaxOperationPressure(85.0);           // bara
design.setMaxOperationTemperature(273.15 + 80); // K

// Vessel sizing parameters (configured via MechanicalDesign)
design.setGasLoadFactor(0.107);       // K-factor [m/s]
design.setRetentionTime(120.0);       // Liquid retention [s]
design.setFg(0.5);                    // Gas area fraction

// Nozzle diameters (set via MechanicalDesign, NOT on Separator)
design.setInletNozzleID(0.254);       // 10-inch inlet nozzle [m]
design.setGasOutletNozzleID(0.20);    // Gas outlet [m]
design.setOilOutletNozzleID(0.15);    // Oil outlet [m]

// Demister/mist eliminator parameters
design.setDemisterType("wire_mesh");  // "wire_mesh", "vane_pack", "cyclone"
design.setDemisterPressureDrop(1.5);  // [mbar]
design.setDemisterThickness(150.0);   // [mm]
design.setFoamAllowanceFactor(1.0);   // 1.0 = no foam

// Bridge methods — entrainment internals (delegate to Separator)
design.setInletPipeDiameter(0.254);   // Inlet pipe ID for DSD generation [m]
design.setInletDeviceType(InletDeviceModel.InletDeviceType.INLET_VANE);
design.setGasLiquidSurfaceTension(0.020); // Interfacial tension [N/m]
design.addSeparatorSection("Demister", "meshpad");

// Bridge methods — dynamic internals (delegate to Separator)
design.setWeirHeightAbsolute(0.30);   // Weir height [m] (syncs weirFraction)
design.setWeirLength(1.5);            // Weir crest length [m]
design.setBootVolume(2.0);            // Boot/sump volume [m3]
design.setMistEliminatorDpCoeff(150.0);  // Euler number for dP calc
design.setMistEliminatorThickness(0.15); // Demister pad thickness [m]

// Run design calculation
design.readDesignSpecifications();
design.calcDesign();
String report = design.toJson();

// Results: design.getInnerDiameter(), design.getTantanLength(),
//          design.getWallThickness(), design.getInletNozzleID(), etc.
```

### Separator Entrainment (Carry-Over)

Imperfect separation is modelled with `setEntrainment()` on the `Separator` /
`ThreePhaseSeparator` itself (not the mechanical design). It transfers a fraction
of one phase into another outlet stream.

```java
// setEntrainment(double val, String specType, String specifiedStream,
//                String phaseFrom, String phaseTo)
//   specType        : "mole" | "mass" | "volume"
//   specifiedStream : "feed" (fraction of feed) | "product" (fraction of receiving outlet)
//   phaseFrom/To    : "gas" | "oil" | "aqueous"  (base Separator also accepts "liquid")

ThreePhaseSeparator sep = new ThreePhaseSeparator("1st Stage", feed);

// Liquid carry-over into gas (feed basis)
sep.setEntrainment(0.001, "mole", "feed", "oil", "gas");      // oil-in-gas
sep.setEntrainment(0.001, "mole", "feed", "aqueous", "gas");  // water-in-gas

// Cross-contamination expressed on the receiving product stream
sep.setEntrainment(0.005, "mass",   "product", "aqueous", "oil"); // 0.5 mass% BS&W in oil
sep.setEntrainment(500e-6, "mass",   "product", "oil", "aqueous"); // 500 ppm oil-in-water
sep.run();
```

- **Base `Separator`** supports 3 paths: `oil→gas`, `aqueous→gas`, `gas→liquid`.
- **`ThreePhaseSeparator`** supports all 6 paths: `oil→gas`, `aqueous→gas`,
  `gas→oil`, `gas→aqueous`, `oil→aqueous`, `aqueous→oil`.
- With `specifiedStream="product"`, `val` is clamped: `≤0` transfers nothing,
  `≥1` transfers the entire source phase.
  For a product target, check the available free phase before interpreting the result.
  A 1 vol% water target requires 1 volume of free water per 99 volumes of oil.

**Typical screening values** (indicative only — always defer to the project
separation spec / datasheet; for rigorous physics use the enhanced entrainment
model and `SeparatorMechanicalDesign`):

| Carry-over path | Typical range | Basis | Notes |
| --------------- | ------------- | ----- | ----- |
| Liquid-in-gas (oil or water → gas) | 0.01 – 0.5 % | mole/mass, feed | Well-designed mist extractor; tighter (<0.01%) with high-efficiency internals |
| Gas carry-under (gas → liquid) | 0.1 – 2 % | mole, feed | Higher with foaming / short retention |
| Water-in-oil (BS&W, aqueous → oil) | 0.5 – 5 vol% | volume, product | Export crude spec often ≤ 0.5 vol%; inter-stage higher |
| Oil-in-water (oil → aqueous) | 100 – 1000 ppm | mass, product | Produced-water inlet; overboard discharge typically ≤ 30 ppm (OSPAR) |

### Separation Efficiency Report (K-Factor Operating Windows)

`SeparatorMechanicalDesign.calculateSeparationEfficiency()` returns a
`SeparatorEfficiencyReport` that combines the physics-based entrainment /
carry-under fractions with a per-internal Souders-Brown **K-factor operating
window** check (from the internals database `MinKFactor`/`MaxKFactor`). It answers
"is this mist mat / vane pack / cyclone inside its good performance band, below
turndown, or into flooding?" and works for two-phase AND three-phase separators
and gas scrubbers (`GasScrubberMechanicalDesign` inherits it).

It is **read-only** — it does not change what `run()` does. Whether the physics
entrainment model is *applied* at run time is a separate opt-in toggle
(`setEfficiencyModelEnabled`). Default behaviour (no entrainment, or manual
`setEntrainment(...)`) is unchanged.

```java
sep.run();                                    // flash
SeparatorMechanicalDesign design =
    (SeparatorMechanicalDesign) sep.getMechanicalDesign();
design.calcDesign();
design.setDesign();                           // push sized diameter to the separator

// Optional: pick a specific database sub-type for the mist mat
design.setDemisterType("wire_mesh");          // "wire_mesh" | "vane_pack" | "cyclone"
design.setDemisterSubType("High Efficiency"); // sub-type from SeparatorInternals.csv

// Read-only assessment (2-phase or 3-phase, auto-detected)
SeparatorEfficiencyReport report = design.calculateSeparationEfficiency();
double opK      = report.getOperatingKFactor();           // m/s
double effGL    = report.getOverallGasLiquidEfficiency(); // 0-1
String verdict  = report.getVerdict();  // GOOD_PERFORMANCE | BELOW_TURNDOWN | FLOODING_RISK | MARGINAL_EFFICIENCY
for (InternalOperatingWindow w : report.getWindows()) {
  // w.getStatus(): BELOW_MIN_TURNDOWN | IN_RANGE | ABOVE_MAX_FLOODING
  // w.getMinKFactor(), w.getMaxKFactor(), w.getUtilization(), w.getTurndownRatio()
}
String json = report.toJson();  // full report incl. per-internal windows

// Apply the physics entrainment/carry-under model during run() (opt-in):
design.setEfficiencyModelEnabled(true);   // delegates to setDetailedEntrainmentCalculation(true)
sep.run();                                // gas/liquid outlets now reflect computed carry-over
design.setEfficiencyModelEnabled(false);  // back to no-entrainment / manual setEntrainment
```

**K-factor window meaning** (limits from `SeparatorInternals.csv`):
`K < Kmin` → below turndown (poor coalescence, droplets slip through);
`Kmin ≤ K ≤ Kmax` → good performance band; `K > Kmax` → flooding / re-entrainment.

### Compressor

The [polytropic method](../../../docs/process/equipment/compressors.md) defaults to
`schultz`. Select `detailed` before studying the effect of `setNumberOfCompressorCalcSteps`.
The step count alone leaves Schultz power unchanged.

```java
Compressor comp = new Compressor("Comp", gasStream);
comp.setOutletPressure(120.0);
// comp.setIsentropicEfficiency(0.75);  // fraction above 0 and at most 1; 75 throws
Stream out = comp.getOutletStream();
// After run: comp.getPower("kW")
```

### Compressor chart library (multiple named/selectable charts)

A `Compressor` can hold several performance maps at once via a
`CompressorChartLibrary` and switch the active chart by name — the professional
way to keep vendor-expected, as-tested and field-fitted curves for the same
machine side by side (revamp studies, digital twins, design-vs-tested checks).
See the [Compressor Chart Library](../../../docs/process/equipment/compressor_curves.md#compressor-chart-library-multiple-named-charts) doc.

```java
comp.addChart("BCL405B-design", expectedChart);
comp.addChart("BCL405B-tested", asTestedChart,
    new CompressorChartMetadata("BCL 405/B", "gas export", "27-KA01",
        "8300199-CA-001", CompressorChartMetadata.CurveType.AS_TESTED));
comp.selectChart("BCL405B-tested");   // sets + enables the chart, turns on polytropic calc
comp.run();

List<String> charts = comp.getAvailableCharts();      // ["BCL405B-design", "BCL405B-tested"]
String active = comp.getSelectedChartName();          // "BCL405B-tested"

// Persist / reload a shared vendor-curve database (all curves + metadata):
comp.getChartLibrary().saveToFile("BCL405B_charts.json");
comp.setChartLibrary(CompressorChartLibrary.loadFromFile("BCL405B_charts.json"));
```

### Compressor deposit / fouling degradation and washing

Model deposit (fouling) mass from process thermodynamics, its effect on
performance, where it lands per impeller, the degraded chart after N hours, and
online washing. Package `neqsim.process.equipment.compressor`. See the
[Compressor Deposit and Performance Degradation](../../../docs/process/compressor_deposit_degradation.md)
doc.

```java
// 1) Deposit mass -> performance effect (combine several mechanisms)
CompressorDeposit dep = CompressorDeposit.fromCompressor(comp); // sizes foulable geometry
dep.addDeposit(DepositMechanism.SULFUR_S8, 1.2);   // kg (S8 study)
dep.addDeposit(DepositMechanism.SALT_NACL, 0.4);   // kg (salt study)
comp.setDepositModel(dep);                          // run() now degrades efficiency/power
comp.run();
double effLoss = 1.0 - dep.getEfficiencyMultiplier();

// 2) Deposit mass FROM the process (precipitation bridge)
SolidFlashDepositSource s8 =
    new SolidFlashDepositSource(feed, "S8", DepositMechanism.SULFUR_S8, 0.3); // TPSolidflash
EntrainedSaltDepositSource salt =
    new EntrainedSaltDepositSource(10.0, 0.05);     // 10 kg/hr entrained water, 5 wt% salt
dep.accumulate(s8, 500.0);                          // deposit after 500 operating hours
dep.accumulate(salt, 500.0);

// 3) Degraded performance chart after N hours (chart-based machines)
CompressorChart chart500 = comp.buildDegradedChart();

// 4) Where deposits form (per impeller). Rigorous = real per-step flashed states:
comp.setPolytropicMethod("detailed");
comp.getPropertyProfile().setActive(true);
comp.run();
List<CompressorDepositProfile.StageDeposit> profile =
    CompressorDepositProfile.computeFromPropertyProfile(comp, 5, "S8");
int worst = CompressorDepositProfile.worstStage(profile); // 1 = cold first impeller

// 5) Online washing: recommend fluid, plan rate, simulate removal
WashFluid fluid = CompressorDepositWash.recommend(dep);   // salt->WATER, S8->XYLENE
CompressorDepositWash washer = new CompressorDepositWash();
washer.setContactEfficiency(0.7);
double rateKgHr = washer.requiredFluidRateKgHr(dep, fluid, 2.0, 3.0); // remove 2 kg in 3 h
CompressorDepositWash.WashResult r = comp.washOnline(fluid, rateKgHr, 3.0);
comp.run();                                               // performance recovers
```

Wash-fluid → deposit matching (screening solubilities): water dissolves salt/scale;
xylene/toluene dissolve S8 and wax; condensate dissolves wax; methanol moderate salt.
`recommend()` returns the fluid that removes the most mass — for mixed salt+S8 fouling,
wash in sequence (water, then xylene).

### Cooler / Heater

```java
Cooler cooler = new Cooler("Cooler", hotStream);
cooler.setOutTemperature(273.15 + 30.0);
Stream out = cooler.getOutletStream();
// After run: cooler.getDuty() — Watts
```

### HeatExchanger (Two-Sided)

`HeatExchanger` has two feed/outlet sides indexed 0 and 1. Use
`setFeedStream(int, StreamInterface)` to connect both sides and
`getOutStream(int)` to retrieve the outlet for each side.

**IMPORTANT:** Do NOT use `getOutletStream()` when you need a specific
side — it only returns side 0. Always use `getOutStream(int)`.

With `setUAvalue`, a condensing or evaporating stream is calculated in zones, so the streams cannot
cross inside. `setDeltaT(kelvin)` keeps the smallest temperature difference at the given approach, also inside.
With a specified outlet temperature or effectiveness the streams can cross: check that `getInfeasibilityReason()` is
empty and that `getMinimumInternalTemperatureDifference()` is positive. `getUAvalue()` gives the UA of a specified
approach or outlet, or NaN when the streams cross. `getTemperatureProfile()` gives the heat curve.

```java
HeatExchanger hx = new HeatExchanger("E-100");
hx.setFeedStream(0, shellSideFeed);   // side 0 = shell
hx.setFeedStream(1, tubeSideFeed);    // side 1 = tube
// Optional: hx.setUAvalue(35000.0);  // W/K

// After run: retrieve each side's outlet
Stream shellOut = (Stream) hx.getOutStream(0);
Stream tubeOut  = (Stream) hx.getOutStream(1);
double duty = hx.getDuty();  // Watts
```

```python
# Python
hx = HeatExchanger("E-100")
hx.setFeedStream(0, shell_feed)
hx.setFeedStream(1, tube_feed)
# Downstream connections:
cooler = Cooler("C-100", hx.getOutStream(int(0)))   # shell side out
valve  = ThrottlingValve("VLV-100", hx.getOutStream(int(1)))  # tube side out
```

### Valve (JT / Isenthalpic Expansion)

```java
ThrottlingValve valve = new ThrottlingValve("JT Valve", stream);
valve.setOutletPressure(20.0);
Stream out = valve.getOutletStream();
```

**CRITICAL:** Always use `ThrottlingValve` inside a `ProcessSystem` for Joule-Thomson
cooling calculations. Manual `PHflash()` on a cloned fluid gives wrong JT temperatures
(tested: 14.9°C error vs 1.7°C with ThrottlingValve). The valve handles the isenthalpic
enthalpy bookkeeping internally.

```python
# Python — Correct JT expansion pattern
proc = ProcessSystem()
feed = Stream('SG', fluid.clone())
feed.setFlowRate(flow, 'kg/hr')
feed.setTemperature(T_in, 'C')
feed.setPressure(P_in, 'bara')
proc.add(feed)
valve = ThrottlingValve('JT', feed)
valve.setOutletPressure(P_out)
proc.add(valve)
proc.run()
T_jt = float(valve.getOutletStream().getTemperature('C'))
```

### Mixer

```java
Mixer mixer = new Mixer("Mix");
mixer.addStream(stream1);
mixer.addStream(stream2);
Stream out = mixer.getOutletStream();
```

### ComponentSplitter (TEG / Glycol Contactor — Water Removal)

Used to model TEG dehydration contactors as simple water-removal units.
Splits a stream per-component: `splitFactor[k] = 1.0` keeps the component in
stream 0 (dry gas), `0.0` removes it to stream 1 (water).

**TEG dehydration pattern**: water is always the last component added,
so use `[1.0] * (N-1) + [0.0]` to remove only water.

```java
// Java
ComponentSplitter dehydrator = new ComponentSplitter("TEG contactor", wetGasStream);
int nComp = wetGasStream.getFluid().getNumberOfComponents();
double[] sf = new double[nComp];
Arrays.fill(sf, 1.0);
sf[nComp - 1] = 0.0;  // last component = water
dehydrator.setSplitFactors(sf);
// After run:
Stream dryGas = dehydrator.getSplitStream(0);   // all components except water
Stream water  = dehydrator.getSplitStream(1);   // removed water
```

```python
# Python
water_dehydration = neqsim.process.equipment.splitter.ComponentSplitter(
    "dehyd", wet_gas_stream)
complen = wet_gas_stream.getFluid().getNumberOfComponents()
water_dehydration.setSplitFactors([1.0] * (complen - 1) + [0.0])
water_dehydration.run()
dry_gas = water_dehydration.getSplitStream(0)
```

> **When to use**: Any absorber with a glycol-related name ("glyc", "teg",
> "dehydrat") should be modeled as a ComponentSplitter rather than a
> DistillationColumn. This avoids solver convergence issues and is the
> standard pattern for production platform models.

### Pump

```java
Pump pump = new Pump("P-100", liquidStream);
pump.setOutletPressure(20.0);           // bara
pump.setIsentropicEfficiency(0.75);     // fraction above 0 and at most 1; 75 stops the run
Stream out = pump.getOutletStream();
// After run: pump.getPower("kW")
```

**Three operating modes:**
1. **Isentropic (default):** PS flash → isentropic work with the corrected volume → divide by efficiency → PH flash.
   Power follows the reported density, so check `getDensity("kg/m3")` first (SRK methanol is 22 % too dense)
2. **Fixed outlet temperature:** `pump.setOutletTemperature(40.0, "C")` → back-calculates power
3. **Pump chart:** `pump.getPumpChart()` → head, efficiency, NPSH curves

### Pipeline

```java
AdiabaticPipe pipe = new AdiabaticPipe("Pipeline", stream);
pipe.setLength(50000.0);   // meters
pipe.setDiameter(0.508);   // meters (20 inch)
Stream out = pipe.getOutletStream();
```

### Route-Level Piping From STID/E3D Line Lists

For route pressure-drop tasks based on STID P&IDs, E3D exports, stress
isometrics, or line-list tables, prefer `PipingRouteBuilder` over manually
creating many pipe units. It creates a serial `ProcessSystem` with one
`PipeBeggsAndBrills` unit per segment and stores explicit material connection
metadata.

```java
PipingRouteBuilder route = new PipingRouteBuilder()
    .setDefaultPipeWallRoughness(45.0, "micrometer")
    .setMinorLossFrictionFactor(0.02)
    .addSegment("S1", "Manifold", "Valve Station", 100.0, "m", 0.2, "m")
    .setSegmentWallThickness("S1", 8.0, "mm")
    .addMinorLoss("S1", "manual valve", 1.0)
    .addSegment("S2", "Valve Station", "Compressor Scrubber", 25.0, "m", 8.0, "inch")
    .addMinorLoss("Valve Station->Compressor Scrubber", "long-radius bend", 0.3);

ProcessSystem routeProcess = route.build(feedStream);
routeProcess.run();
String routeJson = route.toJson();
```

To embed the extracted route in a larger flowsheet, add it to the existing
`ProcessSystem` and use the returned outlet stream as the inlet to downstream
equipment:

```java
ProcessSystem process = new ProcessSystem("Full plant process");
process.add(feedStream);
StreamInterface routeOutlet = route.addToProcessSystem(process, feedStream);
Cooler downstreamCooler = new Cooler("Downstream cooler", routeOutlet);
process.add(downstreamCooler);
process.run();
```

If the route starts from an upstream equipment outlet, use the overload with
source-equipment metadata: `route.addToProcessSystem(process, sep.getGasOutStream(),
"HP Sep", "gasOut")`.

Always preserve source document/page/row references in the task notes and export
`route.toJson()` in the task results so later STID work can reuse the route.

### Recycle (Detailed)

Recycles enable iterative convergence of process loops. The `ProcessSystem`
automatically detects and iterates recycles up to 100 times.

```java
// 1. Create placeholder stream with estimated conditions
Stream placeholder = new Stream("recycle estimate", fluidGuess.clone());
placeholder.setFlowRate(estimatedFlow, "kg/hr");
placeholder.setTemperature(estimatedT, "C");
placeholder.setPressure(estimatedP, "bara");
process.add(placeholder);

// 2. Build downstream equipment using the placeholder as input
Mixer mixer = new Mixer("recycle mixer");
mixer.addStream(mainFeed);
mixer.addStream(placeholder);       // ← placeholder used here
process.add(mixer);
// ... more equipment in the loop ...

// 3. Create Recycle that connects actual outlet back to placeholder
Recycle recycle = new Recycle("RCY-1");
recycle.addStream(actualOutletStream);    // downstream end of loop
recycle.setOutletStream(placeholder);      // connects back to start
recycle.setTolerance(1e-3);               // tighter than default 1e-2
process.add(recycle);
```

**Convergence tuning:**
```java
recycle.setFlowTolerance(1e-3);          // flow convergence (default 1e-2)
recycle.setTemperatureTolerance(1e-3);   // temperature convergence
recycle.setCompositionTolerance(1e-3);   // composition convergence
recycle.setPriority(50);                 // lower = solved first (default 100)
recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN); // or DIRECT_SUBSTITUTION, BROYDEN
recycle.setFlowAcceleration(true);       // also extrapolate the return flow, for loops that return most of their flow
```

**Priority-based nesting:** Set lower priority numbers on inner recycle loops.
The `RecycleController` solves lower-priority recycles first, then higher.
ProcessSystem hard cap: 100 iterations (not user-configurable).

### Adjuster

```java
Adjuster adjuster = new Adjuster("Adj");
adjuster.setAdjustedVariable(equipment, "methodName");
adjuster.setTargetVariable(stream, "methodName", targetValue);
```

## ProcessSystem Assembly

```java
ProcessSystem process = new ProcessSystem();
process.add(feed);
process.add(separator);
process.add(compressor);
process.add(cooler);
process.run();  // Run ONCE after adding all equipment
```

For multi-area plants, use `ProcessModel` to combine multiple `ProcessSystem` instances (see below).

## ProcessModel — Combining Multiple Process Areas (MANDATORY for Large Plants)

For large process plants (platforms, refineries, gas plants), split the model into
separate `ProcessSystem` objects per process area, then combine them into a single
`ProcessModel`. **NEVER try to add a ProcessModule or ProcessSystem to another
ProcessSystem** — use `ProcessModel` as the top-level container.

### Architecture Pattern (from reference platform models)

```
ProcessModel ("Gas Platform")                ← TOP-LEVEL CONTAINER
  ├── ProcessSystem ("well process")          ← Well feed & manifold
  ├── ProcessSystem ("separation train A")    ← HP/LP separation
  ├── ProcessSystem ("separation train B")    ← HP/LP separation
  ├── ProcessSystem ("TEX process A")         ← Turbo-expander
  ├── ProcessSystem ("TEX process B")         ← Turbo-expander
  ├── ProcessSystem ("export compressor A")   ← Gas compression
  ├── ProcessSystem ("export gas")            ← Gas export pipeline
  └── ProcessSystem ("export oil")            ← Oil export
```

### Java Example

```java
// Each area is its own ProcessSystem
ProcessSystem wellProcess = new ProcessSystem();
wellProcess.add(wellFeed);
wellProcess.add(manifold);
wellProcess.add(splitter);

ProcessSystem separationA = new ProcessSystem();
separationA.add(new Heater("HP heater", splitter.getSplitStream(0)));
separationA.add(new ThreePhaseSeparator("1st stage", ...));
// ... more equipment

ProcessSystem compressionA = new ProcessSystem();
compressionA.add(new Compressor("export comp",
    separationA.getUnit("gas mixer").getOutletStream()));  // cross-ref

// Combine into ProcessModel
ProcessModel plant = new ProcessModel();
plant.add("well process", wellProcess);
plant.add("separation train A", separationA);
plant.add("export compressor A", compressionA);
plant.run();  // Iterates until all converge

// Access equipment by process area
plant.get("separation train A").getUnit("1st stage separator");

// Convergence info
System.out.println(plant.getConvergenceSummary());
System.out.println(plant.getMassBalanceReport());
```

### Python Example (Recommended Pattern)

The reference model uses **functions** that return ProcessSystem objects:

```python
def create_well_feed_model(inp):
    well_process = neqsim.process.processmodel.ProcessSystem()
    feed = Stream("feed", fluid)
    feed.setFlowRate(inp.flow_rate, "kg/hr")
    well_process.add(feed)
    splitter = Splitter("manifold", feed)
    splitter.setSplitFactors([0.5, 0.5])
    well_process.add(splitter)
    return well_process

def create_separation_process(inp, feed_stream):
    sep_process = neqsim.process.processmodel.ProcessSystem()
    separator = ThreePhaseSeparator("1st stage", feed_stream)  # cross-ref!
    sep_process.add(separator)
    # ... more equipment
    return sep_process

# Build and run each area
well_model = create_well_feed_model(params)
well_model.run()

sep_train_A = create_separation_process(params,
    well_model.getUnit("manifold").getSplitStream(0))  # cross-system stream
sep_train_A.run()

# Combine into ProcessModel
ProcessModel = jneqsim.process.processmodel.ProcessModel
plant = ProcessModel()
plant.add("well process", well_model)
plant.add("separation train A", sep_train_A)
plant.run()  # Iterates until convergence

print(plant.getConvergenceSummary())
print(plant.getMassBalanceReport())
```

### ProcessModel Key Features

| Feature | Method |
|---------|--------|
| Add named sub-process | `add("name", processSystem)` |
| Get sub-process | `get("name")` |
| Remove sub-process | `remove("name")` |
| Run all (iterates to convergence) | `run()` |
| Run single step | `runStep()` |
| Run in background thread | `runAsTask()` returns `Future` |
| Check convergence | `isModelConverged()`, `getConvergenceSummary()` |
| Mass balance report | `getMassBalanceReport()`, `getFailedMassBalanceReport()` |
| Validation | `validateSetup()`, `validateAll()`, `getValidationReport()` |
| Execution analysis | `getExecutionPartitionInfo()` |
| Set convergence tolerance | `setTolerance(1e-4)` or individual `setFlowTolerance()` etc. |
| Trusted native archive | `saveToNeqsim("file.neqsim")`, `loadFromNeqsim("file.neqsim")`. Never deserialize an untrusted archive. |
| Reopen an MCP definition | When enabled, use `manageModel` with `saveProject` (modelId, baseRevision), then `openProject` (projectId, projectRevision) and solve the new handle. Transfer E300 decks through the portable case workflow. |
| JSON report | `getReport_json()` |
| Automation facade | `getAutomation()` returns `ProcessAutomation` (string-addressable variables) |
| Lifecycle state | `ProcessModelState.fromProcessModel(plant)`, `.saveToFile()`, `.compare(v1, v2)` |

### Cross-System Stream Sharing

Streams cross sub-system boundaries by **direct object reference**:
- Equipment in System B takes an outlet stream from System A as a constructor argument
- `ProcessModel.run()` executes systems in insertion order
- System A populates its outlet streams BEFORE System B reads from them
- **Order of `add()` calls matters** — add upstream systems first

### ProcessModel vs ProcessModule vs ProcessSystem

| Class | Purpose | Use When |
|-------|---------|----------|
| `ProcessSystem` | Single process area with equipment | Always — the basic building block |
| `ProcessModel` | **Named** collection of ProcessSystems with convergence tracking | Multi-area plants (platforms, gas plants) |
| `ProcessModule` | Legacy container for ProcessSystems | Backward compatibility only — prefer ProcessModel |

**NEVER** add a `ProcessModule` or `ProcessModel` to a `ProcessSystem` — it will throw `TypeError`.

## Key Rules

- **Clone fluids** before branching: `fluid.clone()` to avoid shared-state bugs
- Equipment constructors take `(String name, StreamInterface inlet)`
- Connect equipment via outlet streams — don't create separate streams
- Add equipment to `ProcessSystem` in topological order
- Call `process.run()` only ONCE after building the entire flowsheet
- **For multi-area plants**: use `ProcessModel` to combine `ProcessSystem` objects — never nest them

## Automation API (String-Addressable Variables)

Use `ProcessAutomation` for agent-friendly variable access — no Java class navigation needed.

### Setup and Discovery

```java
ProcessAutomation auto = process.getAutomation();   // or plant.getAutomation()
List<String> units = auto.getUnitList();             // ["Feed Gas", "HP Sep", ...]
List<SimulationVariable> vars = auto.getVariableList("HP Sep");
// Each variable: address, name, type (INPUT/OUTPUT), defaultUnit, description
String eqType = auto.getEquipmentType("HP Sep");     // "Separator"
```

### Read / Write Variables

```java
// Read with unit conversion (dot-notation addressing)
double temp = auto.getVariableValue("HP Sep.gasOutStream.temperature", "C");
double flow = auto.getVariableValue("HP Sep.gasOutStream.flowRate", "kg/hr");

// A unit of another quantity, for example a power in "bara", throws UnsupportedUnitException.
// getAllowedUnits(address) lists the units; getUnitWhenNoneGiven(address) names the unit of a read with null.

// Write INPUT variables, then re-run
auto.setVariableValue("Compressor.outletPressure", 150.0, "bara");
process.run();
```

### Multi-Area Addressing

```java
ProcessAutomation plantAuto = plant.getAutomation();
List<String> areas = plantAuto.getAreaList();
// Area-qualified: "Area::Unit.property"
double t = plantAuto.getVariableValue("Separation::HP Sep.gasOutStream.temperature", "C");
```

## Full-Object Archives (`.neqsim`) Across NeqSim Versions

`ProcessSystem.loadFromNeqsim(path)` / `NeqSimXtream.openNeqsim(path)` read files from older NeqSim versions:
unknown fields and classes are skipped, `tagName` maps to `tagNumber`, and files without a `neqsim-meta.properties`
entry load in legacy mode with new fields restored to their declared defaults. Always inspect the report:

```java
Object loaded = NeqSimXtream.openNeqsim("old_model.neqsim");
NeqSimXtream.LoadReport report = NeqSimXtream.getLastLoadReport();
// report.isLegacyFormat(), getIgnoredElements() (dropped fields, e.g. separator geometry),
// getRestoredFields(), getFieldsWithoutTemplate()
```

Re-enter removed data (separator geometry now lives in `SeparatorMechanicalDesign`) and re-save with the current
version so the file carries a version stamp. Check one known result (a dew point or a separator liquid rate) against
a model rebuilt from the same specification before trusting a legacy archive.

## Lifecycle State (Save / Restore / Compare)

JSON snapshots for reproducibility and version tracking.

```java
// Save
ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
state.setName("Gas Processing"); state.setVersion("1.0.0");
state.saveToFile("model_v1.json");

// Load and validate
ProcessSystemState loaded = ProcessSystemState.loadFromFile("model_v1.json");
assert loaded.validate().isValid();

// Multi-area
ProcessModelState ms = ProcessModelState.fromProcessModel(plant);
ms.saveToFile("plant_v1.json");

// Version diff
ProcessModelState.ModelDiff diff = ProcessModelState.compare(v1, v2);
// diff.getChanges() (unit, property, old and new value), diff.getAddedEquipment(), diff.getRemovedEquipment()

// Compressed bytes for API transfer
byte[] bytes = ms.toCompressedBytes();
ProcessModelState restored = ProcessModelState.fromCompressedBytes(bytes);
```

## Design Feasibility Reports

After running equipment in a process simulation, generate a feasibility report to answer:
"Is this machine realistic to build? What will it cost? Who can supply it?"

### Compressor Feasibility

```java
// After process.run():
CompressorDesignFeasibilityReport report =
    new CompressorDesignFeasibilityReport(compressor);
report.setDriverType("gas-turbine");
report.setCompressorType("centrifugal");
report.setAnnualOperatingHours(8000);
report.generateReport();

String verdict = report.getVerdict();  // FEASIBLE / FEASIBLE_WITH_WARNINGS / NOT_FEASIBLE
String json = report.toJson();         // Full JSON with mech design, cost, suppliers, curves
List<SupplierMatch> suppliers = report.getMatchingSuppliers();

// Apply generated performance curves back to compressor
report.applyChartToCompressor();
```

### Heat Exchanger / Cooler / Heater Feasibility

```java
// After process.run():
HeatExchangerDesignFeasibilityReport hxReport =
    new HeatExchangerDesignFeasibilityReport(heatExchanger);
hxReport.setExchangerType("shell-and-tube");
hxReport.setDesignStandard("TEMA-R");
hxReport.setAnnualOperatingHours(8000);
hxReport.generateReport();

String verdict = hxReport.getVerdict();
String json = hxReport.toJson();
List<HXSupplierMatch> suppliers = hxReport.getMatchingSuppliers();
```

**Key points:**
- Equipment must have been `run()` before generating the report
- Verdicts: `FEASIBLE`, `FEASIBLE_WITH_WARNINGS`, `NOT_FEASIBLE`
- Issues have severity: `BLOCKER` (not feasible), `WARNING` (review), `INFO` (note)
- Supplier matching uses built-in OEM databases (`CompressorSuppliers.csv`, `HeatExchangerSuppliers.csv`)
- Reports include: operating point, mechanical design, cost estimation, supplier list, issues
- For compressors: also generates performance curves from templates

**When to run feasibility checks:**
- Any task involving equipment sizing or selection
- Process design tasks where cost or buildability matters
- Field development or FEED-level studies
- When the user asks "is this realistic?", "can this be built?", "what will it cost?"

## Heat Exchanger Thermal-Hydraulic Design

TEMA-level shell-and-tube thermal design with tube/shell-side HTCs, pressure drops,
LMTD correction, vibration screening, and full mechanical design.

### Standalone Thermal Calculation

```java
ThermalDesignCalculator calc = new ThermalDesignCalculator();
calc.setTubeODm(0.01905);    // 3/4" OD
calc.setTubeIDm(0.01483);
calc.setTubeLengthm(6.0);
calc.setTubeCount(200);
calc.setTubePasses(2);
calc.setTubePitchm(0.0254);
calc.setTriangularPitch(true);
calc.setShellIDm(0.489);
calc.setBaffleSpacingm(0.15);
calc.setBaffleCount(30);
calc.setBaffleCut(0.25);

// Tube-side fluid (density, viscosity, cp, conductivity, massFlow, isHeating)
calc.setTubeSideFluid(995.0, 0.0008, 4180.0, 0.62, 5.0, true);
// Shell-side fluid
calc.setShellSideFluid(820.0, 0.003, 2200.0, 0.13, 8.0);

calc.setShellSideMethod(ThermalDesignCalculator.ShellSideMethod.BELL_DELAWARE);
calc.calculate();
String json = calc.toJson();  // Full results: U, dP, HTCs, zone analysis
```

### LMTD Correction Factor

```java
double ft = LMTDcorrectionFactor.calcFt(tHotIn, tHotOut, tColdIn, tColdOut, 1);  // 1 shell pass
int minShells = LMTDcorrectionFactor.requiredShellPasses(tHotIn, tHotOut, tColdIn, tColdOut);
// MIN_ACCEPTABLE_FT = 0.75
```

### Vibration Screening

```java
VibrationAnalysis.VibrationResult vib = VibrationAnalysis.performScreening(
    tubeOD, tubeID, unsupportedSpan, tubeMaterialE, tubeDensity,
    fluidDensityTube, fluidDensityShell, "fixed-fixed",
    crossflowVelocity, tubePitch, true, shellID, sonicVelocity);
if (!vib.passed) {
    // Check vib.vortexSheddingCritical, vib.fluidElasticCritical, vib.acousticCritical
}
```

### Full Shell-and-Tube Mechanical + Thermal Design

```java
ShellAndTubeDesignCalculator stCalc = new ShellAndTubeDesignCalculator();
stCalc.setTemaDesignation("AES");
stCalc.setTemaClass(TEMAClass.R);
stCalc.setRequiredArea(50.0);           // m²
stCalc.setShellSidePressure(30.0);      // bara
stCalc.setTubeSidePressure(10.0);       // bara
stCalc.setDesignTemperature(200.0);     // °C
stCalc.setShellMaterialGrade("SA-516-70");
stCalc.setTubeMaterialGrade("SA-179");
stCalc.setSourServiceAssessment(true);
stCalc.setH2sPartialPressure(0.01);     // bar

// Provide fluid properties for thermal + vibration analysis
stCalc.setTubeSideFluidProperties(995.0, 0.0008, 4180.0, 0.62, 5.0, true);
stCalc.setShellSideFluidProperties(820.0, 0.003, 2200.0, 0.13, 8.0);
stCalc.setShellSideMethod(ThermalDesignCalculator.ShellSideMethod.BELL_DELAWARE);

stCalc.calculate();  // Runs mechanical + thermal + vibration
String json = stCalc.toJson();  // MAWP, wall thickness, U, dP, vibration, cost, BOM
```

Report `pressureDesign.tubesheetThickness_mm` as a preliminary plate screen only.
The calculator does not implement UHX-13. Weight and cost use the separate
`weights.tubesheetThickness_mm` estimate.

**Standards:** TEMA R/C/B, ASME VIII Div.1 (UG-27, UG-37, UG-99),
NACE MR0175/ISO 15156, Bell-Delaware, Gnielinski, Von Karman, Connors criterion.

## CO2 Injection Well Analysis

Full-stack safety analysis for CO2 injection wells covering steady-state flow,
phase boundary mapping, impurity enrichment, shutdown transients, and flow corrections.

### CO2InjectionWellAnalyzer (High-Level Orchestrator)

```java
CO2InjectionWellAnalyzer analyzer = new CO2InjectionWellAnalyzer("InjectionWell-1");
analyzer.setFluid(co2Fluid);
analyzer.setWellGeometry(1300.0, 0.1571, 5e-5);      // depth_m, tubingID_m, roughness_m
analyzer.setOperatingConditions(90.0, 25.0, 150000.0); // WHP_bara, WHT_C, flow_kg/hr
analyzer.setFormationTemperature(4.0, 43.0);            // top_C, bottom_C
analyzer.addTrackedComponent("hydrogen", 0.10);         // name, alarm mol fraction
analyzer.addTrackedComponent("nitrogen", 0.05);
analyzer.runFullAnalysis();

boolean safe = analyzer.isSafeToOperate();
Map<String, Object> results = analyzer.getResults();
```

### ImpurityMonitor (Measurement Device)

```java
ImpurityMonitor monitor = new ImpurityMonitor("H2-Monitor", stream);
monitor.addTrackedComponent("hydrogen", 0.10);   // alarm at 10 mol%
monitor.setPrimaryComponent("hydrogen");

// After process.run():
double gasH2 = monitor.getGasPhaseMoleFraction("hydrogen");
double enrichment = monitor.getEnrichmentFactor("hydrogen"); // y_gas / z_feed
boolean alarm = monitor.isAlarmExceeded("hydrogen");
Map<String, Map<String, Double>> report = monitor.getFullReport();
```

### TransientWellbore (Shutdown Cooling)

```java
TransientWellbore wellbore = new TransientWellbore("Shutdown", stream);
wellbore.setWellDepth(1300.0);          // vertical depth, m
wellbore.setFormationTemperature(273.15 + 4.0, 273.15 + 43.0);
// Flowing temperatures at shut-in (depths m, temperatures K); the default is only a rough guess
wellbore.setInitialTemperatureProfile(new double[] {0.0, 1300.0}, new double[] {278.15, 288.15});
wellbore.setShutdownCoolingRate(6.0);   // tau = 6 hours
wellbore.setDepressurizationRate(5.0);  // bar/h at the wellhead, 0 = constant
wellbore.setNumberOfSegments(10);

wellbore.runShutdownSimulation(48.0, 1.0);  // 48 hours, 1-hour steps
List<TransientSnapshot> snaps = wellbore.getSnapshots();
double maxH2 = wellbore.getMaxGasPhaseConcentration("hydrogen");
boolean incomplete = wellbore.hasFailedFlashes(); // true: depths marked flashFailed have no result
```

The pressure is a static column with the local density. The model has no mass balance, and no cooling
from expansion or boiling, so do not use it for the lowest metal temperature.

### PipeBeggsAndBrills (Formation Temperature Gradient)

```java
PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("Wellbore", feed);
pipe.setLength(1300.0);
pipe.setElevation(-1300.0);    // downward
pipe.setDiameter(0.1571);
pipe.setFormationTemperatureGradient(4.0, -0.03, "C"); // 4°C top, -30°C/km (increases with depth)
pipe.run();
```

#### CRITICAL: set the overall heat-transfer coefficient explicitly

Without `setUseOverallHeatTransferCoefficient(true)` the pipe behaves as if `U` were
infinite: the outlet equilibrates to the ambient / formation temperature regardless of
length, rate or insulation. On a 1040 m gas tubing string this puts the **wellhead at
seabed temperature** (5 °C instead of ~51 °C), which silently destroys any hydrate,
cooldown or arrival-temperature screening built on top of it.

```java
pipe.setUseOverallHeatTransferCoefficient(true);
pipe.setHeatTransferCoefficient(15.0);   // W/m2K
```

Screening values: cased and cemented well in formation ~15 W/m²K; uninsulated subsea
carbon-steel flowline ~20 W/m²K; wet-insulated flowline ~5 W/m²K. Measured effect on a
10 km, 0.30 m line with a 40 °C inlet and 6 °C seabed at 4 MSm³/d: default 5.7 °C outlet,
`U = 20` gives 7.6 °C, `U = 5` gives 21.7 °C.

`setAdiabatic(true)` is **not** a substitute — it currently has no effect on the outlet
temperature.

### CO2FlowCorrections (Static Utility)

```java
boolean co2Dominant = CO2FlowCorrections.isCO2DominatedFluid(system);      // > 50 mol% CO2
double holdupCorr = CO2FlowCorrections.getLiquidHoldupCorrectionFactor(system);  // 0.70–0.85
double frictionCorr = CO2FlowCorrections.getFrictionCorrectionFactor(system);    // 0.85–0.95
boolean dense = CO2FlowCorrections.isDensePhase(system);
double Tr = CO2FlowCorrections.getReducedTemperature(system);
```

## Engineering Deliverables

Generate study-class-appropriate engineering documents from a converged ProcessSystem.

### StudyClass and Package

```java
// Standalone — generates all deliverables for the selected study class
EngineeringDeliverablesPackage pkg =
    new EngineeringDeliverablesPackage(process, StudyClass.CLASS_A);
pkg.generate();
String json = pkg.toJson();

// Through orchestrator
orchestrator.setStudyClass(StudyClass.CLASS_A);
orchestrator.runCompleteDesignWorkflow();
EngineeringDeliverablesPackage pkg = orchestrator.getEngineeringDeliverables();
```

| Study Class | Deliverables |
|-------------|-------------|
| **CLASS_A** (FEED/Detail) | PFD, Thermal Utilities, Alarm/Trip, Spare Parts, Fire Scenarios, Noise, Instrument Schedule |
| **CLASS_B** (Concept/Pre-FEED) | PFD, Thermal Utilities, Fire Scenarios, Instrument Schedule |
| **CLASS_C** (Screening) | PFD only |

`StudyClass` letters are NeqSim deliverable tiers. The letters are reversed relative to
company estimate classes (Equinor GL0430 / WR1244: A at DG0, B feasibility, C concept study,
D FEED). For a company class study, use the energy-project-agents skill
`enterprise-facilities-study-class`.

### Instrument Schedule Generator (with Live Device Bridge)

Creates ISA-5.1 tagged instruments and optionally registers real `MeasurementDeviceInterface`
objects on the ProcessSystem for dynamic simulation:

```java
InstrumentScheduleGenerator instrGen = new InstrumentScheduleGenerator(process);
instrGen.setRegisterOnProcess(true);  // bridge: creates live MeasurementDevice objects
instrGen.generate();

// Query instruments
List<InstrumentScheduleGenerator.InstrumentEntry> all = instrGen.getEntries();
List<InstrumentScheduleGenerator.InstrumentEntry> pts =
    instrGen.getEntriesByType(InstrumentScheduleGenerator.MeasuredVariable.PRESSURE);

// Each entry has: tag, equipmentName, service, measuredVariable, rangeMin/Max, unit,
//                 alarmHH/H/L/LL, silRating, liveDevice (if registerOnProcess=true)
for (InstrumentScheduleGenerator.InstrumentEntry e : all) {
    System.out.println(e.getTag() + " " + e.getEquipmentName()
        + " SIL=" + e.getSilRating());
    if (e.getLiveDevice() != null) {
        // Real MeasurementDevice registered on ProcessSystem
        System.out.println("  Live: " + e.getLiveDevice().getMeasuredValue());
    }
}

String instrJson = instrGen.toJson();
```

Tag numbering convention: PT-100+, TT-200+, LT-300+, FT-400+ (ISA-5.1).

SAS signal budget (class C I/O count): `instrGen.getSignalBudget()` returns a
`Map<String,Integer>` per I/O type (AI, AO, DI, DO; sums to `getInstrumentCount()`);
`instrGen.getSignalBudget(0.20)` returns installed + ceil(20 %) spare per type. `toJson()` carries it
as `signalBudget`.

### Line list with line sizing

```java
LineList lineList = new LineList(process);           // or new LineList(processModel)
lineList.setSchedule("40").setLineNumberPrefix("20"); // optional; setDesignPressureMargin(0.10, 2.0)
lineList.generate();                                  // skips zero-flow streams with a warning
for (LineListItem item : lineList.getItems()) {
  item.getLineNumber();          // "20-G-002" (<area>-<service>-<seq>)
  item.getFromEquipment();       // "Battery limit" at feeds/products
  item.getService();             // gas | liquid | multiphase
  item.getNominalPipeSizeInch(); // NorsokP002LineSizingValidator size, upsized for 500 Pa/m
  item.getVelocityMPerS();
  item.getDesignPressureBarg();  // NORSOK P-002 5.2.1 by default
}
String csv = lineList.toCsv();
String json = lineList.toJson();
```

Generic liquid phases use the liquid velocity limit. Check `isAcceptable()` and the warnings before
using a size. Unsupported flowing phases, including solids, cannot be sized by this screen.

Classes: `neqsim.process.mechanicaldesign.pipeline.LineList` / `LineListItem`. Guide:
`docs/process/mechanical_design/line_list_and_signal_budget.md`.

## Phase Envelope Calculation and Interpretation

For phase-envelope generation, plotting, physical branch classification, zero/trace-component
handling, or Michelsen solver changes, load `neqsim-phase-envelope`. This section is the compact
API reference; the dedicated skill owns the end-to-end workflow and regression rules.

### Calculating a PT Phase Envelope

```java
SystemInterface fluid = new SystemSrkEos(273.15 + 25.0, 50.0);
fluid.addComponent("methane", 0.85);
fluid.addComponent("ethane", 0.10);
fluid.addComponent("propane", 0.05);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.calcPTphaseEnvelope(true, 1.0);  // bubblePointFirst=true, lowPres=1.0 bara

// Access envelope data via the operation object
PTPhaseEnvelopeMichelsen envelope = (PTPhaseEnvelopeMichelsen) ops.getOperation();
double[] cricondenBar = envelope.getCricondenBar();    // [T_K, P_bara, 0]
double[] cricondenTherm = envelope.getCricondenTherm(); // [T_K, P_bara, 0]
double critT = envelope.getCriticalTemperature();       // Kelvin
double critP = envelope.getCriticalPressure();          // bara
```

### CRITICAL: `dewPointPressureFlash()` finds the wrong branch for a gas condensate

For a lean gas condensate `ops.dewPointPressureFlash()` converges on the **lower**
(normal) dew point — often a fraction of a bar — not the retrograde upper dew point that
matters for reservoir and flowline work. To get the retrograde branch, walk the pressure
down from above the cricondenbar until a second phase appears, then bisect:

```java
// pseudo: n_phases(p) = TPflash at (t, p) then getNumberOfPhases()
double pHi = 900.0, pLo = Double.NaN;
for (double p = 900.0; p > 50.0; p -= 10.0) {
  if (nPhases(fluid, tC, p) > 1) { pLo = p; break; }
  pHi = p;
}
while (pHi - pLo > 0.05) {                      // bisect
  double mid = 0.5 * (pHi + pLo);
  if (nPhases(fluid, tC, mid) > 1) { pLo = mid; } else { pHi = mid; }
}
double retrogradeDewPointBara = 0.5 * (pHi + pLo);
```

### CRITICAL: Branch Classification Bug with bubblePointFirst=true

**When using `calcPTphaseEnvelope(true, 1.0)` (bubblePointFirst=true), the NeqSim
Michelsen algorithm stores the envelope branches with SWAPPED labels:**

- `getBubblePointTemperatures()` / `getBubblePointPressures()` → actually the **DEW** curve (right side, higher T, includes cricondentherm)
- `getDewPointTemperatures()` / `getDewPointPressures()` → actually the **BUBBLE** curve (left side, lower T)

**Root cause:** The algorithm initializes `isDewPhase=true` regardless of the
`bubblePointFirst` flag. When starting from the bubble side, initial points go
into the dew list. At the critical point, `isDewPhase` flips, sending post-CP
points (the actual dew side) into the bubble list.

**Always determine which branch is which using physical reasoning:**

```python
branch_A_T = np.array(envelope.getBubblePointTemperatures())
branch_A_P = np.array(envelope.getBubblePointPressures())
branch_B_T = np.array(envelope.getDewPointTemperatures())
branch_B_P = np.array(envelope.getDewPointPressures())

# The DEW curve always contains the cricondentherm (maximum temperature)
if branch_A_T.max() > branch_B_T.max():
    dew_T, dew_P = branch_A_T, branch_A_P
    bub_T, bub_P = branch_B_T, branch_B_P
else:
    dew_T, dew_P = branch_B_T, branch_B_P
    bub_T, bub_P = branch_A_T, branch_A_P
```

### Phase Envelope Physical Interpretation

**Bubble point curve** (left side of envelope):
- Boundary between subcooled liquid and two-phase region
- At the bubble point, the first infinitesimal bubble of vapor forms
- Crossing from left to right: liquid → two-phase

**Dew point curve** (right side of envelope):
- Boundary between superheated vapor and two-phase region
- At the dew point, the first infinitesimal drop of liquid forms
- Crossing from right to left: vapor → two-phase

**Key points on the envelope:**
- **Critical point**: Where bubble and dew curves meet; liquid and vapor become indistinguishable
- **Cricondenbar**: Maximum pressure on the envelope (above this, no two-phase region exists at any T)
- **Cricondentherm**: Maximum temperature on the envelope (above this, no liquid forms at any P); always on the DEW curve side
- For **lean gas** (mostly methane): cricondenbar and cricondentherm are both on the dew curve side, close to the critical point
- For **rich gas/condensate**: the envelope is wider; cricondentherm extends to significantly higher temperatures

**Retrograde condensation region** (between cricondenbar and cricondentherm on the dew curve):
- Reducing pressure at constant T causes MORE liquid to form (counter-intuitive)
- This is critical for gas condensate reservoirs and pipeline design

## Documentation Code Verification

When writing code examples for documentation (markdown guides, cookbook recipes, tutorials):

1. **Read the source class first** — verify every method signature, constructor, inner class
2. **Write a JUnit test** that calls every documented API method (append to `DocExamplesCompilationTest.java`)
3. **Run the test** and confirm it passes before publishing the doc
4. **Common pitfalls**:
   - Plus fraction names: use `"C20"` not `"C20+"` (the `+` character breaks parsing)
   - Set mixing rule AFTER calling `characterisePlusFraction()`, not before.
     `characterisePlusFraction()` can SPLIT a plus/TBP fraction into several
     lumped pseudo-components (confirmed: 9 components in, 15 out on a real
     test fluid), and a mixing rule set beforehand leaves the EOS's kij
     matrix sized for the PRE-split component count. Releases up to 3.32.0
     then throw `ArrayIndexOutOfBoundsException` inside
     `EosMixingRuleHandler$ClassicSRK.getkij`. Newer source adds the missing
     pairs for SRK and PR with `classic` (same result in both orders), but
     CPA still stops with `IllegalStateException` (tested 2027-01-01). This reverses the ordering
     previously stated here; `neqsim-flow-assurance` and
     `neqsim-wax-calculations` already documented the correct order.
   - `getUnit("name")` not `getUnitOperation("name")`
   - `setDepreciationYears` takes `double`, not `int`
   - Risk thresholds: always read source for actual comparison logic (subcooling direction, enum ordering)
   - Lumping component count: `getLumpingModel().setNumberOfLumpedComponents(n)`
     does NOT reliably control the pseudo-component count on the default
     ("standard") model -- `StandardLumpingModel.generateLumpedComposition()`
     overwrites it with `numberOfPseudocomponents` (also defaulting to 7) at
     generation time. Use
     `configureLumping().model("standard").totalPseudoComponents(n).build()`
     instead, confirmed by a failing-then-passing JUnit assertion
     (2026-10-12, PR review on `#4303`).
