---
title: "Code health and agentic maintenance"
description: "Measured maintainability checks, reviewed debt baselines, maintenance agents and protected coding-task evaluations."
---

# Code health and agentic maintenance

Use `@code-health` to assess a package, `@refactor` to simplify one responsibility,
and `@code-review` for independent source review. Reuse `@neqsim-test` and
`@documentation`. Task/report review remains with `@review`.
The corresponding skills are `neqsim-code-health`, `neqsim-safe-refactoring` and
`neqsim-code-review`. All tools use the selected Python interpreter; commands below
use the locked repository runner.

## Run the checks

The ordinary Maven Java build and test goals do not require `uv`. Run the
applicable Maven build, test, formatting, Checkstyle and JavaDoc goals directly.
The repository's source, PMD and SpotBugs comparison remains a default quality
gate for Java source, test and Maven changes, including PR repairs. It uses the
locked Python devtools runner for report preparation and baseline comparisons.
If the runner is unavailable locally, report the gate as pending CI, not passed.

Use fresh reports, Java 17 or newer and the reviewed base-branch baseline for
local pre-publication checks. A missing report or new selected finding fails the
local check. GitHub Actions runs the authoritative comparison on the exact
workflow-pinned runtime; a local runtime mismatch is preliminary.

```bash
uv run --project devtools --locked devtools/code_health.py --output target/code-health-source.json
./mvnw -B -ntp -Pcode-health -DskipTests clean compile pmd:pmd
uv run --project devtools --locked devtools/prepare_code_health_input.py
./mvnw -B -ntp -f devtools/spotbugs-neqsim-rules/pom.xml install
./mvnw -B -ntp -Pcode-health -pl :neqsim-core spotbugs:spotbugs
uv run --project devtools --locked devtools/code_health.py --tools source,pmd,spotbugs --pmd target/pmd.xml --pmd neqsim-agentic/target/pmd.xml --spotbugs target/spotbugsXml.xml --output target/code-health.json
```

The opt-in `code-health` Maven profile gives SpotBugs a 2 GiB heap, bounds its
JVM processor count to two, and makes
analyzer execution errors fail Maven; ordinary build defaults are retained.

## NeqSim thermodynamic-state rules

The `devtools/spotbugs-neqsim-rules` plugin adds SpotBugs rules for NeqSim's
initialisation contract. It is build tooling only and is not shipped with NeqSim.
Install it before running SpotBugs (see the commands above); the gate fails
closed if the plugin did not load. The rules scan the bytecode of each method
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
from the caller; those are baselined and are not a sign of a defect by themselves.

Existing findings are recorded in `.config/neqsim-rules-baseline.json`, which
unlike the SpotBugs baseline does not depend on the analysis JDK. CI compares
against the base branch's copy, so a new violation fails the **Code health
static analysis** check while existing ones are tracked as debt. Fix a finding
by initialising the fluid in the method that reads it, or by recording a
reviewed baseline exception when the caller guarantees an initialised fluid.
Regenerate the file only for a deliberate, reviewed change, using the same
`read_analyzer` and `make_baseline` functions as the main baseline, and remove
entries whose diagnostics disappeared. Detector changes that find more
violations need a reviewed baseline update in the same PR.
CI separately caps Maven at 1 GiB so the parent and fork fit a normal hosted runner.
The static job pins Temurin 17.0.21+9. Compile, prepare input, then analyze in that
order. Preparation archives every compiled class in sorted entry order with fixed
ZIP metadata; SpotBugs scans this single nested archive instead of filesystem order.
The manifest records class count and content/archive fingerprints and is retained
with the CI reports. No detector or finding priority is disabled by canonicalization.
The source check requires no Java build or third-party Python package. The full
check requires completed PMD and SpotBugs XML reports. Missing, malformed or failed
analysis is a failed check, including reported missing classes. A successful check
means no **new findings in the selected checks** against the reviewed baseline;
it does not mean the repository has no existing findings.

Source rules reject new console output and JAMA imports in production Java, and
dependencies from `thermo`/`thermodynamicoperations` into `process`, `mcp` or
`util.agentic`. These are lexical import rules, not a complete bytecode architecture
analysis: reflection, fully qualified uses and transitive cycles need separate review.
PMD priorities 1–2 and SpotBugs priorities 1–2 are compared as counted findings.
For public-field warnings, the comparison uses the declaring class and field signature.
SpotBugs can select a different access site for the same inherited field between builds.
Analyzer versions and the SpotBugs analysis JDK/runtime versions are recorded.
GitHub Actions requires the SpotBugs runtime to match the reviewed baseline.
Locally, a different runtime still compares findings but emits a warning and reports
`preliminary` rather than `passed` when no new findings are found. A preliminary
result exits successfully and satisfies the local runtime requirement before
publication, but does not replace the authoritative GitHub Actions result. Analyzer
errors and new findings still fail locally.
Differences in findings can arise from the runtime, not source changes.
Generate the reviewed baseline with the pinned CI runtime.
JDK updates and analysis-input format changes also require an explicit baseline
comparison. SpotBugs 4.10.5 enumerates class directories in filesystem order
([upstream implementation](https://github.com/spotbugs/spotbugs/blob/4.10.5/spotbugs/src/main/java/edu/umd/cs/findbugs/RecursiveFileSearch.java));
its inferred clone-nullness diagnostics can differ between unchanged local and
hosted builds. Canonical input alone is insufficient: measured byte-identical
archives still produced different clone-inference findings under OpenJDK 17.0.20
and Temurin 17.0.21+9. Keep both the canonical input and the exact runtime pin in
the pipeline, and qualify the initial baseline from the hosted report.
Line numbers are display metadata; normal line shifts do not create new debt.

Clone-failure findings require source inspection across the inheritance chain. A
catch-and-log wrapper must not return null or a partially copied object when a
parent clone or an owned-state copy fails. Preserve successful deep-copy and cache
reset behavior, and propagate failure with its cause. Test both injected copy
failures and normal clone independence. Do not hide inherited clone diagnostics
with nullable annotations or broaden the reviewed baseline to obtain a pass.

Keep provided annotation dependencies synchronized between `pom.xml` and
`pomJava8.xml`. A `--release 8` compile against the modern POM does not verify the
Java 8 dependency graph; also build and test the Java 8 POM on a Java 8 runtime.

## Interpret the evidence

| Evidence | Meaning and limit |
|---|---|
| Lines, branch tokens, imports | Triage proxies; branch tokens are not a formal cyclomatic complexity score |
| Duplicate windows | Exact normalized 12-line Java windows across files, including overlaps; inspect examples before calling them duplication |
| Optional `--history 100` | Changes in at most 100 available Git commits; shallow/snapshot history is incomplete |
| Optional `--jacoco target/site/jacoco/jacoco.xml` | Measured coverage counters; omitted coverage is explicitly unmeasured |
| New/resolved findings | Difference from the reviewed multiset, with repeat occurrences counted |
| Existing debt | Recorded findings, not accepted correctness or permission to copy them |

Use change frequency, branch counts, dependency impact, duplication candidates and
regression evidence together. First measured candidates include large process,
distillation and pipeline classes; choose a responsibility only after reading its
callers. Preserve one coherent maintenance PR and coordinate overlap with active
domain campaigns. Do not rank code quality by lines removed, PR count or coverage alone.

## Baseline governance

`.config/code-health-baseline.json` records the source revision and selected tools.
It is generated data: use the CLI summary and retained analyzer reports rather than
loading the entire baseline into an agent context. Normal checks never change it. CI compares against the base branch's copy, so
adding exceptions in a candidate baseline cannot hide a new finding. The first
delivery bootstraps this file and requires its initial contents to be reviewed.

To propose a deliberate baseline change, rerun complete selected analyzers and use
`--write-baseline --revision <tested-commit> --tools source,pmd,spotbugs` with the
report arguments above. Review each added exception, its reason, owner and follow-up.
Remove resolved debt after confirming that the diagnostic actually disappeared.
Never regenerate a baseline merely to make CI green. Analyzer upgrades need a
separate reviewed baseline comparison because rules and diagnostics can change.

Adding a workflow does not make it a required merge check. Administrators should
require **Code health source contracts** and **Code health static analysis** after
the bootstrap PR passes; retain the existing test, formatting and numerical gates.
Fast source checks and focused tests provide early feedback; broader suites still
run according to change risk. Do not install expensive analyzer work in every local
commit hook.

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
