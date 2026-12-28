# neqsim.mcp.runners — Stateless Calculation Engines

Framework-agnostic runner classes that perform NeqSim calculations from JSON input.
Every class is stateless with only static methods — no instantiation needed.

## Classes

### FlashRunner

Thermodynamic flash (phase equilibrium) calculations.

```java
// String-based API
String result = FlashRunner.run(jsonInput);

// Typed API
ApiEnvelope<FlashResult> result = FlashRunner.runTyped(flashRequest);
```

**9 flash types:** TP, PH, PS, TV, dewPointT, dewPointP, bubblePointT, bubblePointP, hydrateTP
**6 EOS models:** SRK, PR, CPA, GERG2008, PCSAFT, UMRPRU
**Pressure units:** bara, barg, Pa, kPa, MPa, psi, atm
**Temperature units:** C, K, F

Output includes per-phase: density, viscosity, thermal conductivity, Cp, Cv,
Z-factor, molar mass, speed of sound, JT coefficient, and component mole fractions.

### ProcessRunner

Process flowsheet simulation.

```java
// String-based API
String result = ProcessRunner.run(processJson);

// With pre-validation
String result = ProcessRunner.validateAndRun(processJson);

// Typed API
ApiEnvelope<ProcessResult> result = ProcessRunner.runTyped(processJson);
```

**Core equipment types:** Stream, Separator, Compressor, Cooler, Heater, Valve,
Mixer, Splitter, HeatExchanger, DistillationColumn, Pipe

The JSON builder also supports additional `EquipmentFactory`-backed units such
as Pump, Expander, Tank, ComponentSplitter, Recycle, Adjuster, GasScrubber,
ThreePhaseSeparator, SimpleReservoir, Flare, FlareStack, FuelCell,
Electrolyzer, CO2Electrolyzer, and power equipment. Top-level `areas` JSON is
accepted for multi-area `ProcessModel` execution.

Delegates to `ProcessSystem.fromJsonAndRun()` which uses `JsonProcessBuilder`
for two-pass construction: create all units, then wire inlet/outlet connections.

### Validator

Pre-flight input validation. Auto-detects flash vs. process JSON.

```java
String result = Validator.validate(jsonInput);
```

Returns `{"valid": true/false, "issues": [...]}` with error codes and fix suggestions.

### HAZOPStudyRunner

Simulation-backed IEC 61882 HAZOP worksheet generation from a NeqSim process
definition, optional STID/P&ID-extracted nodes, selected failure modes, and an
optional barrier register.

```java
String result = HAZOPStudyRunner.run(hazopJson);
```

The runner builds and runs the baseline `ProcessSystem`, uses
`AutomaticScenarioGenerator` to identify equipment-failure scenarios, runs those
scenarios against copied process models, maps failures to HAZOP guidewords and
parameters, and returns worksheet rows, scenario evidence, quality gates,
barrier-register handoff, and report markdown.

### ComponentQuery

Component database search and fuzzy matching.

```java
// Search (partial match)
String json = ComponentQuery.search("meth");  // → methane, methanol, ...

// Exact match
boolean exists = ComponentQuery.exists("methane");  // → true

// Fuzzy suggestions for typos
List<String> suggestions = ComponentQuery.suggest("metane");  // → ["methane"]

// All component names
List<String> all = ComponentQuery.getAllNames();  // → 100+ components
```

## Test Coverage

6 test classes in `neqsim-mcp/src/test/java/neqsim/mcp/runners/`:

| Test | Checks |
|---|---|
| `FlashRunnerTest` | All flash types, all EOS, error cases, unit parsing |
| `FlashRunnerTypedTest` | Typed API, FlashRequest builder, FlashResult accessors |
| `ProcessRunnerTest` | Equipment types, multi-unit trains, error handling |
| `ProcessRunnerTypedTest` | Typed API, ProcessResult, report parsing |
| `ValidatorTest` | All 12+ validation codes, edge cases, multi-error |
| `ComponentQueryTest` | Search, exists, suggest, empty/null input |
