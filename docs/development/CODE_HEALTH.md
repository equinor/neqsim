---
title: "Code health and agentic maintenance"
description: "Native Maven quality checks, analyzer reports, maintenance agents and protected coding-task evaluations."
---

# Code health and agentic maintenance

Use `@code-health` to assess a package, `@refactor` to simplify one responsibility,
and `@code-review` for independent source review. Reuse `@neqsim-test` and
`@documentation`. Task/report review remains with `@review`.
The corresponding skills are `neqsim-code-health`, `neqsim-safe-refactoring` and
`neqsim-code-review`. The Python tools use the locked devtools runner.

## Run the checks

The [Code Health workflow](../../.github/workflows/core-static-analysis-and-code-health.yml) runs the
native Maven check goals on the candidate checkout. A violation of any blocking
rule fails the job, regardless of when it was introduced. The workflow uploads
broader findings for review. Select local checks appropriate to the change and
record their commands and results. The full checks below remain available locally
and run in CI; report checks not run locally as pending CI, not as passed.
When running these checks locally, use JDK 21 or newer; exact vendor and patch
versions are not required. Inspect broader findings when assessing code health.

Install the thermodynamics artifact first so Maven can resolve the process
module's dependency. For a full local run, perform the import and unused-local
checks on both core modules and the MCP server before the compiled-code checks.
Checkstyle records console-output findings at `info` severity in each module's
`target/checkstyle-result.xml`. Only violations at `warning` or `error` fail the
Checkstyle gate.

```bash
./mvnw -B -ntp -pl :neqsim-thermo -am install -DskipTests -Dmaven.javadoc.skip=true -Djacoco.skip=true
./mvnw -B -ntp -Pcode-health-source -pl :neqsim-thermo,:neqsim-process validate checkstyle:check pmd:check
./mvnw -B -ntp -f neqsim-mcp-server/pom.xml -Pcode-health-source validate checkstyle:check pmd:check
```

Run the reports and compiled-code check with JDK 21 or newer:

```bash
./mvnw -B -ntp -Pserver -pl :neqsim-mcp-server -am -DskipTests -Dmaven.javadoc.skip=true install
uv run --project devtools --locked devtools/prepare_code_health_input.py
./mvnw -B -ntp -f neqsim-mcp-server/pom.xml -Pcode-health-blocking spotbugs:check
./mvnw -B -ntp -Pserver -DskipTests -DlinkXRef=false compile pmd:pmd
./mvnw -B -ntp -f devtools/spotbugs-neqsim-rules/pom.xml install
./mvnw -B -ntp -f neqsim-mcp-server/pom.xml -Pcode-health -Dspotbugs.threshold=Low -Dspotbugs.outputXmlFilename=spotbugs-all.xml spotbugs:spotbugs
```

`code-health-blocking` runs native `spotbugs:check` on the prepared archive
containing thermo, process and MCP runner classes. PMD runs alongside `compile`
for the reactor modules, and the source-contract gate also checks the standalone
MCP POM.
The `code-health` profile reports all findings with NeqSim's additional detectors
and uses a sorted class archive for reproducibility. Both profiles give SpotBugs
a 2 GiB heap, bound its JVM processor count to two and fail on analyzer execution
errors; ordinary build defaults are retained.

| Tool | Fails CI on | Also reported |
|---|---|---|
| Checkstyle | JAMA imports and forbidden imports from thermodynamics packages, configured in `.config/checkstyle-code-health-checks.xml` | Direct `System.out` and `System.err` references |
| PMD | Unused locals in production and test code, configured in `.config/pmd-unused-locals.xml` | All findings from Maven's default PMD ruleset, including lower priorities |
| SpotBugs | Selected null, self-assignment, and comparison bugs in `.config/spotbugs-code-health-checks.xml` | All priorities, including NeqSim's thermodynamic-state rules |

The initial blocking rules were selected against clean results for those rules.
Expand their rulesets once existing findings for the additional rules have been
fixed or specifically suppressed with a reviewed reason. Do not use global warning
count allowances. The optional pre-commit hook uses the same blocking PMD rule for
core and MCP production and test sources. Run them with
`pre-commit run pmd-unused-locals --all-files` and
`pre-commit run pmd-unused-locals-mcp --all-files`. Core Maven PMD analysis uses the
same Java 17 language level as the core compiler. The MCP POM's code-health profile
scans the consolidated MCP sources.
The MCP pre-commit hook uses the dependency-free `.config/pmd-mcp-hook.xml` to
scan the same production and test sources without building or installing core.
Its PMD cache is stored under `neqsim-mcp-server/target/pmd-hook` and is rebuilt
after a clean. Keep its PMD version and rule configuration aligned with the MCP
POM's `code-health-source` profile; CI continues to run the full source gate.

## NeqSim thermodynamic-state rules

The `devtools/spotbugs-neqsim-rules` plugin adds SpotBugs rules for NeqSim's
initialisation contract. It is build tooling only and is not shipped with NeqSim.
Maven loads it from the `code-health` profile after the installation step above.
The rules scan the bytecode of each method
linearly and skip the classes that implement the properties
(`neqsim.thermo`, `neqsim.thermodynamicoperations`, `neqsim.physicalproperties`).

| Rule | Reports | Fix |
|------|---------|-----|
| `NEQSIM_CALORIC_WITHOUT_INIT` | Enthalpy, entropy, Cp, Cv, Gibbs energy, internal energy, gamma, kappa, Joule-Thomson or speed of sound read with no `init(...)`, `initProperties()`, flash or `run()` earlier in the method. A TP flash leaves phases at init level 1, where these are stale. | `init(2)` or higher, `initProperties()` or `initThermoProperties()` first. |
| `NEQSIM_PHYSICAL_WITHOUT_INIT` | Density (physical property model), viscosity, thermal conductivity, diffusion coefficient or interfacial tension read without initialising that property. | Initialise only what is needed (fastest): `initPhysicalProperties("density")`, `"viscosity"` or `"conductivity"`, or the `PhysicalPropertyType` overload. A targeted call counts only for its own property. Diffusion and interfacial tension need `initPhysicalProperties()`, `initProperties()` or `calcInterfaceProperties()`. |
| `NEQSIM_REDUNDANT_INIT` | An identical `init(n)`, `initProperties()` or `initPhysicalProperties(...)` call repeated on the same fluid with no call, store or branch in between. | Remove the repeat; it only costs computation time. |
| `NEQSIM_STALE_PROPERTY_READ` | A fluid changed (`setTemperature`, `setPressure`, `setMolarComposition`, `addComponent`, `init(0\|1)`) or TP-flashed (linked through `new ThermodynamicOperations(fluid)`) in the method, then a caloric or physical property read with no re-init. `initPhysicalProperties()` does not refresh caloric derivatives and a flash never refreshes physical properties. | Initialise after the change and before the read. |
| `NEQSIM_SHARED_FLUID_MUTATION` | A state-changing call directly on `getThermoSystem()`/`getFluid()` of an input stream (a method parameter or an inlet getter), which changes the caller's stream. Own outlet streams and clones are not flagged. | `clone()` first, or change the stream through its API when that is the intent. |
| `NEQSIM_MISSING_MIXING_RULE` | A fluid created with `new SystemXxx(...)` in the method is initialised or flashed before `setMixingRule(...)`. | Call `setMixingRule(...)` after adding components. |

The stale-read, shared-mutation and mixing-rule rules need local evidence in one method
and forget state at jump targets, at overwritten variables and when the fluid is passed
to another method or the class calls its own helper, so they report only certain cases.
The first three rules also fire on accessors and helpers that take an initialised fluid
from the caller; inspect the caller before adding another initialisation. Fix genuine
violations and narrowly scope any reviewed suppression of a demonstrated false
positive. The full SpotBugs report includes these findings for review.
CI separately caps Maven at 1 GiB so the parent and fork fit a normal hosted runner.
The static-analysis job uses JDK 21. Compile, prepare input, then analyze in that
order. Preparation archives every compiled class in sorted entry order with fixed
ZIP metadata; SpotBugs scans this single nested archive instead of filesystem order.
The manifest records class count and content/archive fingerprints and is retained
with the CI reports. No detector or finding priority is disabled by canonicalization.
Inspect the SpotBugs XML report for the plugin, missing classes and class inventory
when verifying analyzer coverage. The native Maven check fails on selected findings
and nonzero analyzer process exits; missing auxiliary classes can be reported in
the XML without a failing exit status.

Keep the JDK major version and analysis-input format consistent when comparing reports.
SpotBugs 4.10.5 enumerates class directories in filesystem order
([upstream implementation](https://github.com/spotbugs/spotbugs/blob/4.10.5/spotbugs/src/main/java/edu/umd/cs/findbugs/RecursiveFileSearch.java));
its inferred clone-nullness diagnostics can differ between unchanged local and
hosted builds. Canonical input alone is insufficient: measured byte-identical
archives still produced different clone-inference findings under OpenJDK 17.0.20
and Temurin 17.0.21+9. Treat clone diagnostics as runtime-sensitive when comparing
results across JDK distributions or patch releases; exact runtime pins are not
a prerequisite for local checks.

Clone-failure findings require source inspection across the inheritance chain. A
catch-and-log wrapper must not return null or a partially copied object when a
parent clone or an owned-state copy fails. Preserve successful deep-copy and cache
reset behavior, and propagate failure with its cause. Test both injected copy
failures and normal clone independence. Do not hide inherited clone diagnostics
with nullable annotations or coarse suppressions.

Keep provided annotation dependencies synchronized across the current root and
module POMs when both declare them. Validate the supported Java 17 artifact with
the current Maven build; Java 8 compatibility is no longer a release gate.

## Interpret the evidence

| Evidence | Meaning and limit |
|---|---|
| `checkstyle-result.xml` | Blocking import violations and informational console-output findings |
| `pmd-unused-locals/pmd.xml`, `spotbugsXml.xml` | Reports for the blocking rules |
| `pmd.xml`, `spotbugs-all.xml` | Broader findings for review |
| `code-health-input/manifest.json` | SpotBugs class inventory and reproducible input |

Use change frequency, branch counts, dependency impact, duplication candidates and
regression evidence together. First measured candidates include large process,
distillation and pipeline classes; choose a responsibility only after reading its
callers. Preserve one coherent maintenance PR and coordinate overlap with active
domain campaigns. Do not rank code quality by lines removed, PR count or coverage alone.

Preserve the **Code health source contracts** and **Code health static analysis**
check names for existing branch protection. Keep heavyweight analysis out of the
pre-commit hook.

## Preserve engineering and integration contracts

Before refactoring record units, valid ranges, initialization, mutation and clone
ownership, thread safety, serialization, subclass hooks, error behavior and API
compatibility where applicable. Retain facades and migrate callers deliberately.
Follow the [API lifecycle policy](api-lifecycle.md). For proposed JAR-level binary
checks, evaluate japicmp in a separate integration before making it a release gate;
this initial source-maintenance pilot does not add that dependency or claim binary
compatibility qualification.

Use the [numerical model specifications](model_spec_harness.md) for accuracy,
invariants, state refresh and unsupported cases. Use the existing
[paired process benchmark](steady_state_performance_benchmark.md) for hot paths,
including cold, repeated and changed-state runs, convergence, phase topology and
balance checks. Choose a regression budget after measuring noise. Do not use a
noisy wall-clock assertion in ordinary unit tests or change tolerances to conceal
a regression. A recorded output preserves behavior; an independent reference
establishes accuracy.

## Coding-task evaluation

`devtools/code_health_evals/cases.json` starts with one real, pinned maintenance
case: consolidate scalar frontmatter parsing while preserving quote content and
folded descriptions. This is separate from `agent_eval.py` routing/result-schema
evaluation and the Java numerical agent benchmarks.

The evaluator is tool-neutral: it grades an agent-produced candidate; it does not
launch or select an LLM. Use a trusted evaluator checkout and a separate candidate
checkout based on the catalog commit. Derive the changed-path JSON list from the
actual candidate diff using the trusted orchestration, then run:

```bash
uv run --project devtools --locked devtools/coding_eval.py --case frontmatter-scalar-refactor --candidate-root /absolute/candidate --base-root /absolute/pinned-base --base-revision d8c9354ab490564c3c2220b8f735c645cd575c79 --changed-paths /absolute/changed-paths.json --output target/coding-eval.json
```

Acceptance tests stay in the evaluator checkout. Receipts record catalog/test and
candidate-file fingerprints, declared base revision, command, exit status, elapsed
time and output. Base inputs are checked against catalog fingerprints. Run arbitrary
candidate code only in a secret-free disposable job; Python isolation and a reduced
environment are not a security sandbox. Scope information comes from trusted
orchestration, not from a candidate-generated manifest.

Qualification requires a failing original baseline, a passing candidate, and an
independent source review. The CI smoke test protects this grading behavior; it is
not a new LLM evaluation on every PR. Expand with historical numerical bugs, API
additions and representative refactorings after recording their pinned baselines,
acceptance checks and risk-specific performance evidence. One Python case cannot
estimate whole-project agent success rate.

## First pilot

The [recorded pilot evidence](../../devtools/code_health_evals/pilot_20261107.json)
contains the failing original, the fresh-agent candidate, source review and validation
results. Hosted CI remains a separate result from local validation.

The [static-input qualification record](../../devtools/code_health_evals/static_input_20261107.json)
records the initial hosted failure, unchanged class coverage, the canonical-input
baseline migration and the separate local/hosted runtime qualification boundary.

The verifier now delegates scalar parsing to `agent_frontmatter.parse_frontmatter`
through its existing compatibility wrapper. It no longer implements a second
parser. Scalar quote content is preserved and dependency lists remain separate.
This changes developer metadata verification only; no Java equations, solver
thresholds, process execution or public simulation APIs are changed.

Track new/resolved findings, review corrections, focused-check duration, coding-task
pass rate and regression escapes over comparable changes. Establish measured
baselines before setting improvement targets.
