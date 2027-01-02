# GitHub Actions Workflow Catalog

Workflow YAML files must remain directly in [workflows/](workflows/): GitHub Actions
does not discover workflows in category subdirectories. Use lowercase, kebab-case
filenames with the category prefix below, followed by a readable slug of the
workflow's Actions display name. For example, `core-static-analysis-and-code-health.yml`
maps to the display name `[Core] Static Analysis and Code Health`.

Mirror the category prefix and filename description in the Actions display name.
Keep job IDs and job-level required check names stable when changing display
names. AI includes agent, MCP, task, and research tooling; it does not imply
that a workflow invokes an LLM.

## Core Java and Quality

| Workflow | Actions Display Name | Events | Responsibility |
|---|---|---|---|
| [core-run-build-test-and-javadoc.yml](workflows/core-run-build-test-and-javadoc.yml) | [Core] Build, Test, and Javadoc | Push, PR, schedule, manual | Java 21 tests on Ubuntu/Windows, Javadoc, numerical contracts, eight slow-test shards, coverage, and retained Surefire reports. Documentation-only changes run the audited documentation JUnit inventory separately, not the full fast or slow suites. Java changes (including comments), build inputs and runtime/test resources run the Ubuntu fast suite; mixed changes run both. The Windows fast-test leg and the eight slow-test shards run daily on `schedule` (01:17 UTC), on `workflow_dispatch`, and on pull requests labeled `run-full-ci`, rather than on every routine PR or `master` push. Scheduled nightly failures open or update a single deduplicated `nightly-failure` GitHub issue with failed job links and commits merged since the last green nightly, auto-closing on recovery. Markdown fixtures within runtime/test resources are test inputs, not documentation-only changes. The Java classifier remains advisory because source-text contracts also depend on Java comments. The Java 21 fast-test matrix has a 180-minute job budget for coverage overhead and hosted-runner variation; both platforms use three surefire forks, and JaCoCo coverage runs only on scheduled nightly runs (uploading to Codecov on `master`) and manual dispatches. Preserves four legacy slow-test check contexts; fast matrix failures do not cancel other platforms. Also retains agent benchmark and agent-skill checks. |
| [core-pre-commit-checks.yml](workflows/core-pre-commit-checks.yml) | [Core] Pre-commit Checks | PR, manual | Check-only contributor quality gate; on PRs an independent job also produces a formatting patch artifact. Neither job commits or pushes changes. |
| [core-safety-source-term-contract.yml](workflows/core-safety-source-term-contract.yml) | [Core] Safety Source-Term Contract | PR, manual | Java and Python release-source-term contract validation. |
| [core-engineering-diagram-performance.yml](workflows/core-engineering-diagram-performance.yml) | [Core] Engineering Diagram Performance | PR, manual | Java diagram benchmark and Python performance-budget validation. |
| [core-static-analysis-and-code-health.yml](workflows/core-static-analysis-and-code-health.yml) | [Core] Static Analysis and Code Health | PR, push, manual | Native Checkstyle, PMD and SpotBugs gates for blocking rules; broader analyzer reports and coding-grader smoke tests. The static-analysis compile step has a 3 GiB Maven heap for Quarkus packaging; analysis steps retain the 1 GiB limit. |
| [core-drawio-pfd-render.yml](workflows/core-drawio-pfd-render.yml) | [Core] draw.io PFD render check | PR, manual | Renders generated example PFDs with draw.io and retains the images. |
| [core-stabilization-commissioning-cold-start.yml](workflows/core-stabilization-commissioning-cold-start.yml) | [Core] Stabilization Commissioning Cold Start | PR, manual | Runs the native stabilization cold-start qualification and retains its traces. |
| [core-v101-relief-and-blowdown-benchmark.yml](workflows/core-v101-relief-and-blowdown-benchmark.yml) | [Core] V-101 Relief and Blowdown Benchmark | PR, manual | Replays relief, disposal and blowdown benchmarks and retains results. |

The core workflow also builds both distributions with JDK 21 and runs a packaged
TP-flash smoke test on the Java 17 runtime. These smoke tests do not replace the
full test suites.

CodeQL security analysis (Java/Kotlin, Python, and GitHub Actions) is managed by
GitHub's dynamic CodeQL Default Setup (`dynamic/github-code-scanning/codeql`)
rather than a repository YAML workflow. Do not add a duplicate CodeQL workflow
file while Default Setup remains enabled.

The [documentation JUnit inventory](scripts/documentation-junit-tests.txt) lists
the classes audited for repository documentation reads, plus documentation-example
tests. Mixed-purpose classes run in their entirety. When adding or changing a
documentation-reading test, update this inventory. The selector checks that every
entry exists in exactly one module, but cannot discover an indirect documentation
read automatically. The job installs the current process module before running the
MCP tests because Quarkus resolves that dependency from the local Maven repository.

The three standalone Markdown example tests previously tagged `slow` are tagged
`documentation` instead. They are excluded from the default Java suite and run in
[docs-junit-consistency.yml](workflows/docs-junit-consistency.yml), with the
repository root as their working directory. They remain in the existing inventory.

The model-specification and slow-test steps retry Maven once after 10 seconds only
when it reports a plugin or dependency resolution failure, such as a Maven Central
HTTP 429 response. This includes Surefire's explicit unresolved-provider-artifact
diagnostic, which Maven reports as `MojoExecutionException` instead of
`DependencyResolutionException`. Other execution exceptions are not retryable.
Both attempts use `-U` to recheck failed downloads. Compilation errors and test
failures fail immediately; the retry preserves the selected tests and the final
Maven exit status. `devtools/tests/test_maven_resolution_retry.py` executes the actual
workflow steps with controlled Maven outcomes in both Python CI jobs.

### Windows JVM crash workaround

The Windows fast-test step sets `JAVA_TOOL_OPTIONS` to exclude two methods from
JIT compilation: `org.ejml.dense.row.linsol.lu.LinearSolverLu_DDRM::solve` and
`neqsim.thermo.phase.PhaseSrkCPA::initCPAMatrix`.
PR [#4484](https://github.com/equinor/neqsim/pull/4484) exposed a fatal
`EXCEPTION_ACCESS_VIOLATION` in the LU solver's C2-compiled code on Temurin
21.0.12.1 while running `PTPhaseEnvelopeReferenceEosTest`. PR
[#4499](https://github.com/equinor/neqsim/pull/4499) retained a second fatal
access violation in C2-compiled `PhaseSrkCPA.initCPAMatrix` during
`SystemHybridEosGeFlashTest` on the same JVM build; see
[the failing Windows job](https://github.com/equinor/neqsim/actions/runs/39612791624/job/119266533232)
and its `jvm-crash-logs-Windows` artifact. Both methods still run through the
interpreter; EJML remains the numerical backend and every test stays
enabled. The setting reaches the forked Surefire JVM and is limited to the
Windows step. Ubuntu coverage and production JVM options are unchanged.

Both fast-test platforms retain HotSpot `hs_err_pid*.log` and `replay_pid*.log`
files in a separate `jvm-crash-logs-<platform>` artifact when present. Existing
Surefire report artifact names and layouts are preserved. Inspect the fatal
error and problematic frame before changing numerical code or test tolerances.
Remove an exclusion only after the Windows full suite passes on a replacement
JDK without that exclusion; a passing Linux run alone is insufficient evidence.

## Publishing and Distribution

| Workflow | Actions Display Name | Events | Responsibility and Side Effects |
|---|---|---|---|
| [publish-create-versioned-github-release.yml](workflows/publish-create-versioned-github-release.yml) | [Publish] Create Versioned GitHub Release | Push, manual | Builds release assets only when a default-branch push changes the core POM revision, or on manual dispatch. Regenerates and tests the engineering capability inventory, creates or updates GitHub releases, dispatches downstream publishers, and can notify the plugin marketplace. |
| [publish-package-to-maven-central.yml](workflows/publish-package-to-maven-central.yml) | [Publish] Publish Package to Maven Central | Published release, manual | Regenerates and tests the engineering capability inventory, then signs and publishes Maven packages using release credentials. |
| [publish-deploy-javadoc.yml](workflows/publish-deploy-javadoc.yml) | [Publish] Deploy Javadoc | Published release, manual | Generates the core API Javadoc from `neqsim-process/pom.xml` and deploys it to the Javadoc branch. Additional source modules require generation and publisher subdirectory entries. |
| [publish-build-and-publish-neqsim-docker-image.yml](workflows/publish-build-and-publish-neqsim-docker-image.yml) | [Publish] Build and Publish NeqSim Docker Image | Published release, manual | Regenerates and tests the engineering capability inventory before pushing the self-contained NeqSim Docker image, which includes Java, Maven, Python and compiled source. |
| [publish-prebuild-dev-container.yml](workflows/publish-prebuild-dev-container.yml) | [Publish] Prebuild Dev Container | Push, schedule, manual | Publishes the developer toolchain container, distinct from the runtime image. |
| [publish-build-mcp-server-release.yml](workflows/publish-build-mcp-server-release.yml) | [Publish] Build MCP Server Release | Selected PRs, push, published release, manual | Packages the full server reactor and tests the runner. PRs, releases and manual runs verify the downloaded checksum, image contents and MCP discovery. Only release and manual runs push the tested image to GHCR. |

Release dispatches use workflow filenames at the selected release tag. New tags
must contain the renamed workflows. Historical tags retain their original workflow
files; do not rewrite tags or use a publishing dispatch as a migration smoke test.
The release workflow compares the core revision at the push's before and after
commits, so unrelated POM edits do not create drafts. A version-changing push
normally creates a draft; `[publish-release]` in the head commit message explicitly
requests publication. Manual dispatch remains available for releases and repairs.

## AI Tooling, Tasks, and Research

| Workflow | Actions Display Name | Events | Responsibility and Side Effects |
|---|---|---|---|
| [ai-devtools-python-tests.yml](workflows/ai-devtools-python-tests.yml) | [AI] Devtools Python Tests | PR, push | Python toolkit, hermetic agent installation/discovery, production guard, and ledger tests. |
| [ai-pvt-study-qualification.yml](workflows/ai-pvt-study-qualification.yml) | [AI] PVT Study Qualification | PR, master push, manual | Compiled-source forward proxy, strict oil and condensate CLI studies, and numerical holdout. |
| [ai-skills-and-agents-lint.yml](workflows/ai-skills-and-agents-lint.yml) | [AI] Skills and Agents Lint | PR, push | Agent/skill structure, API references, and mapping consistency. |
| [ai-engineering-capability-coverage.yml](workflows/ai-engineering-capability-coverage.yml) | [AI] Engineering Capability Coverage | PR, push, manual | Rebuilds, validates and retains the engineering capability inventory as an artifact. A conditional step updates eligible same-repository PR branches; default-branch, fork and Dependabot runs never push. |
| [ai-field-network-dexpi-qualification.yml](workflows/ai-field-network-dexpi-qualification.yml) | [AI] Field Network DEXPI Qualification | PR, push, manual | Builds the canonical mixed production/injection field from exact source, delivers its assessed BFD, runs NeqSim and pyDEXPI 2.1 validation on the exact DEXPI 2.0.1 Process XML, and retains strict native-layout evidence. |
| [ai-mcp-protocol-qualification.yml](workflows/ai-mcp-protocol-qualification.yml) | [AI] MCP Protocol Qualification | PR, push | Packaged MCP protocol and capability contracts. |
| [ai-production-restart-and-pipeline-qualification.yml](workflows/ai-production-restart-and-pipeline-qualification.yml) | [AI] Production Restart and Pipeline Qualification | PR, manual | Qualifies production restart contracts and tracked-force mesh and time-step cases; an experimental directional control is available manually. |
| [ai-agent-install-smoke-test.yml](workflows/ai-agent-install-smoke-test.yml) | [AI] Agent Install Smoke Test | PR, push, schedule, manual | Community agent installer smoke tests. |
| [ai-task-quality-gate.yml](workflows/ai-task-quality-gate.yml) | [AI] Task Quality Gate | PR | Changed task result schemas and consistency checks. |
| [ai-create-improvement-issues.yml](workflows/ai-create-improvement-issues.yml) | [AI] Create Improvement Issues | Push | Opens GitHub issues for new task improvement proposals. |
| [ai-paperlab-replication-gate.yml](workflows/ai-paperlab-replication-gate.yml) | [AI] PaperLab Replication Gate | PR, manual | Research reproducibility and numerical result comparison. |
| [ai-research-scan-and-issue-creation.yml](workflows/ai-research-scan-and-issue-creation.yml) | [AI] Research Scan and Issue Creation | PR, schedule, manual | Tests research scanning on PRs; scheduled/manual scans can open issues. |

## Examples and Scientific Qualification

These workflows qualify executable examples and scientific contracts. They are
not categorized as AI merely because an agent can use their results.

| Workflow | Actions Display Name | Events | Responsibility |
|---|---|---|---|
| [examples-execute-complete-pid-synthesis-notebook.yml](workflows/examples-execute-complete-pid-synthesis-notebook.yml) | [Examples] Execute Complete P&ID Synthesis Notebook | PR, manual | P&ID synthesis notebook and supporting tests. |
| [examples-execute-complete-offshore-engineering-notebook.yml](workflows/examples-execute-complete-offshore-engineering-notebook.yml) | [Examples] Execute Complete Offshore Engineering Notebook | PR, manual | Executes the offshore notebook once and validates the engineering and NCS HAZOP/safety outputs; a separate job runs focused safety tests. |
| [examples-execute-process-to-engineering-simulator-notebook.yml](workflows/examples-execute-process-to-engineering-simulator-notebook.yml) | [Examples] Execute Process-to-Engineering Simulator Notebook | PR, manual | Process-to-engineering simulator notebook and handover contracts. |
| [examples-execute-energy-network-notebooks.yml](workflows/examples-execute-energy-network-notebooks.yml) | [Examples] Execute Energy Network Notebooks | PR, manual | Energy-network notebook execution. |
| [examples-production-optimization-documentation.yml](workflows/examples-production-optimization-documentation.yml) | [Examples] Production Optimization Documentation | PR, manual | Production optimization examples and documentation validation. |
| [examples-optional-combustion-physics.yml](workflows/examples-optional-combustion-physics.yml) | [Examples] Optional Combustion Physics | PR, manual | Combustion benchmark provenance and optional chemistry qualification. |

## Documentation

| Workflow | Actions Display Name | Events | Responsibility and Side Effects |
|---|---|---|---|
| [docs-junit-consistency.yml](workflows/docs-junit-consistency.yml) | [Docs] JUnit Consistency | Push, PR, manual | Executes the three standalone Markdown examples previously in the slow suite and retains reports. |
| [docs-convert-notebooks-to-markdown.yml](workflows/docs-convert-notebooks-to-markdown.yml) | [Docs] Convert Notebooks to Markdown | Push, manual | Converts documentation notebooks and opens a pull request for generated Markdown changes. |
| [docs-documentation-search-coverage.yml](workflows/docs-documentation-search-coverage.yml) | [Docs] Documentation Search Coverage | PR, manual | Builds and verifies the documentation search index. |

## Maintenance

| Workflow | Actions Display Name | Events | Responsibility and Side Effects |
|---|---|---|---|
| [maintenance-security-metrics-badge.yml](workflows/maintenance-security-metrics-badge.yml) | [Maintenance] Security Metrics Badge | Schedule, push, manual | Intentionally disabled by `if: false`; would update security badge data if explicitly re-enabled. |

## Contributor Rules

- Choose the prefix by primary responsibility, not language or runtime.
- Keep the filename suffix aligned with the workflow display name and its category
  label. Do not rename jobs or alter required check names to rename a workflow.
- Keep all executable YAML flat in `workflows/`, with a `.yml` extension.
- Update this catalog when adding, removing, or changing a workflow's responsibility.
- Update self-path filters, cross-workflow dispatches, badges, documentation links,
  pre-commit patterns, and tests that read workflow files whenever renaming one.
- Preserve check names unless branch protection and ruleset consumers are reviewed.
- Keep publishing credentials and write permissions out of read-only test jobs.
- Reserve `.github/actions/` for genuinely reusable composite actions; do not create
  category subfolders under `workflows/` or duplicate workflows as filename aliases.
- Do not retain or commit `.orig` backup files in the checkout. The repository
  ignores `*.orig`; remove local backups when they are no longer needed.

Branch and path filters remain authoritative in each linked YAML file. The event
columns are summaries, not a promise that every change triggers every workflow.
Workflow consolidation and extracting the agent jobs from the core Java build are
separate changes, not part of this naming migration.

## Validation of stacked pull requests

The core build/test/Javadoc, pre-commit and documentation-search workflows
run for pull requests targeting any branch, including feature branches used for
stacked changes. Push-triggered publication and master coverage remain restricted
to their existing targets. Required check names and permissions are unchanged.
A green auxiliary workflow does not substitute for the complete applicable matrix
on the current head.
