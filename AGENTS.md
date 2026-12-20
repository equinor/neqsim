# NeqSim — Agent Instructions

> Repository-wide guidance for coding agents that load `AGENTS.md`, including
> OpenCode, Codex, Cursor Agent, VS Code Copilot Chat, and current Claude Code.
> This file is kept short on purpose because it is resent on every model call.
> **It is already in your context — do not `read_file` it.** Detail lives in:
> - [docs/development/AGENT_REFERENCE.md](docs/development/AGENT_REFERENCE.md) — full
>   workflow, `results.json` schema, Automation API, code patterns, key paths, JavaDoc
>   and documentation rules. Search it for the heading you need; never read it whole.
> - Skills in `.github/skills/` (find them with `uv run --project devtools --locked devtools/skill_search.py "<topic>"`).
> - For requests to generate a draw.io file or draw a process in diagrams.net, use the `drawio-pfd` agent and the `neqsim-drawio-pfd` skill (`DrawioPfdExporter`: ProcessSystem or ProcessModel, black-and-white ISO 10628-style symbols).
> - [CONTEXT.md](CONTEXT.md) — 60-second repo map. `docs/development/CODE_PATTERNS.md` — starters.

## Hard constraints (CI fails otherwise)

- **Java 8 everywhere, tests included.** Never `var`, `List.of/Set.of/Map.of`,
  `String.repeat` (use `StringUtils.repeat`), `isBlank/strip/lines` (use `trim()`),
  text blocks, records, pattern-matching `instanceof`, `Optional.isEmpty()`.
- **Logging:** Log4j2 only (`private static final Logger logger = LogManager.getLogger(X.class);`,
  parameterized `logger.info("{}", v)`). Never `System.out/err.println`, also not in tests or examples.
- **Spotless and staging:** After Java edits, run `./mvnw spotless:apply` (`.\mvnw.cmd` on Windows).
  CI runs `spotless:check`; never use `--no-verify`. In all agent workflows, stage only when the user
  asks to stage or commit, and use explicit paths or hunks.
- **JavaDoc on every class and method, private included:** description, `@param` for each
  parameter, `@return`, `@throws` for every declared exception, class `@author`/`@version`.
  HTML5: `<table>` needs `<caption>`, no `summary=`; `@see` only with Java references;
  no `</p>` after `</ul>`/`</ol>`; no `->` or raw `>` in JavaDoc (`&gt;`). Check with `mvnw javadoc:javadoc`.
  Spotless/Checkstyle/JavaDoc failures: `neqsim-code-hygiene` skill.
- **Serializable classes:** non-serializable fields (`Function`, `Consumer`, `Thread`, JDBC,
  interpolators) must be `private transient` (SpotBugs SE_BAD_FIELD).
- **Verify APIs before use:** find the class, read constructor/method signatures, never assume
  convenience overloads, enum locations or getter arguments.
- **Java builds use Maven:** the ordinary Java build and test goals do not require `uv`.
  Python package and devtools work uses its Python-specific setup. Repository-wide quality gates,
  including engineering coverage regeneration, still use the locked devtools runner where
  specified. If it is unavailable locally, record validation as pending;
  do not bypass the corresponding CI gates.
- **Discover across all functionality:** in a source checkout use
  `uv run --project devtools --locked devtools/capability_search.py "<task or API>" --json`.
  It returns current source types, workflow agents/skills, guides and test references;
  load only the relevant skill sections. In plugin/MCP-only sessions use runtime discovery.
  Read [the discovery guide](docs/development/AGENT_CAPABILITY_DISCOVERY.md) before declaring
  functionality absent. Routing coverage and test references do not establish qualification.
- **Code health is a default Java coding gate:** before publishing Java source/test or Maven changes,
  run the current source, PMD and SpotBugs checks in `docs/development/CODE_HEALTH.md` locally
  with JDK 17 or newer; exact vendor and patch versions are not required. Generate fresh reports
  and inspect findings outside the blocking rules as well. The GitHub Actions check remains
  authoritative for CI. Keep `pom.xml` and
  `pomJava8.xml` coordinated and test dependency changes on actual Java 8. Do not loosen a
  blocking rule merely to make a PR green. Record commands and exact-head results.
- **Ruff is a required pre-push gate for Python changes:** run
  `uvx --from ruff==0.17.6 ruff check <changed .py/.ipynb files>` from the repository root.
  This pinned, isolated tool invocation does not require a globally installed Ruff or modify the
  devtools lockfile. Fix every reported finding in those files before pushing. Include the exact
  command and result in the handoff; findings in untouched files are outside this gate unless the
  task requests a broader cleanup.
- **NeqSim core release versioning:** for a proposed release or version bump, load
  `neqsim-version-bump-decision` and classify the entire release since its published base, not
  just the latest PR. Prefer a patch for compatible fixes/refactors, a minor for compatible
  additions, and manual review for breaking or unverified compatibility. Do not default to a
  minor because earlier releases did; do not bump or publish merely for routine changes.
- **Devtools release versioning:** when a PR explicitly prepares a devtools package release, choose
  the version bump using the policy in `devtools/README.md` (“Versioning and releases”), then update
  `devtools/pyproject.toml` and regenerate/check `devtools/uv.lock` with uv. Do not bump the package
  version for routine PRs that are not preparing a release. Before refreshing the core plugin from
  NeqSim, compare its vendored toolkit with the shipped devtools content: if the content changed
  without a corresponding package-version change, prepare and merge a devtools release first.
  Follow the clean pushed-default-branch rule below; the devtools package version and plugin
  `plugin.json` version are separate.
- **Quiet by default (agents, skills, plugin):** no pop-up windows, no run-time installs, no surprise
  sign-ins. Child processes use `creationflags=CREATE_NO_WINDOW` (toolkit entry points call
  `quiet_subprocess.install()`); dependencies are declared in the skill `pyproject.toml` and installed
  by the plugin in the background, never with `pip install` mid-task; **one login per session**: tokens come
  silently from `enterprise-sso-auth` (cache, broker, allow-listed `az account get-access-token`); a tool, hook
  or retry loop never runs or suggests `az login`, never opens a browser and never builds an SDK client with its
  own credential (`InteractiveBrowserCredential`, `ots_sdk.TimeseriesAPI()` without `azure_credential`: it prompts
  in every new working directory). Run `python -m enterprise_sso_auth preflight --services <needed>` once and ask
  the user for the ONE `login` command it prints. Skill repos enforce it with `test_quiet_processes.py` and
  `test_no_implicit_interactive_login.py`; exceptions need `# quiet-ok: <reason>` / `# interactive-ok: <reason>`.
  Full rule: "Quiet by default" in each skills/agents repo's `CONTRIBUTING.md`.
- **Agent/MCP coverage:** CI and release builds regenerate
  `neqsim-agentic/src/main/resources/neqsim/mcp/engineering-coverage.json`; don't regenerate it routinely or edit it by
  hand (merge conflicts: `docs/development/ENGINEERING_CAPABILITY_COVERAGE.md`). Register engineering
  operations with routes and evidence in `devtools/engineering_capabilities.json`; source presence is
  not validation.
- **Plugin updates use pushed default branches only:** before generating a plugin update, verify every
  source repository is clean and its checked-out commit exactly matches its fetched remote default-branch
  head. Never generate an update from uncommitted changes, local overlays, unmerged branches, or stale
  snapshots. If a source change is needed, merge and push it to that repository's default branch first;
  if the remote state cannot be verified, stop.
- **AI workflow names:** GitHub Actions workflows for agent, skill, MCP, task, or research
  tooling MUST use `ai-<purpose>.yml` in lowercase kebab-case, directly in `.github/workflows/`.
  Categorize by primary responsibility: publishing MCP artifacts still uses `publish-`.
  Follow [.github/WORKFLOWS.md](.github/WORKFLOWS.md); update filename references when renaming
  and preserve required-check names unless their consumers have been reviewed.
- **Documentation code must be test-verified:** every Java/Python snippet in docs gets a JUnit
  test (e.g. `DocExamplesCompilationTest`) that is run and passes before the doc is done.
- **Notebooks must be executed** end to end (NeqSim Runner by default); unexecuted = incomplete.
- **Every flow diagram must pass `pfd-layout-review` before it is used** (PFD/BFD/P&ID sketch/flow network in a report,
  paper or figure folder): `neqsim pfd-check <svg|layout.json>` must give PASS (no overlaps, labels on lines, crossings,
  missing arrowheads/tags; WARNs fixed or explained), then view the picture; fix the generator (`devtools/pfd_diagram.py`),
  never the PNG. Skill `neqsim-pfd-layout-review`.
- **Linux-only engines** (FluidMagic, OpenFOAM, OPM Flow) need Docker Desktop/WSL2 on Windows;
  run `neqsim docker ensure --linux` before container work to start installed Docker
  automatically and wait for readiness (source checkout:
  `uv run --project devtools --locked devtools/docker_runtime.py ensure --linux`).
  Never install/elevate, switch contexts or container modes, or stop Docker automatically.
  Report missing installations, startup timeouts and denied access as blockers, never skip silently.
- **FluidMagic is Equinor-internal, not on PyPI** (enterprise agents/skills only): running it needs the
  private repo `equinor/FluidMagic` (own GitHub SSO; `gh repo clone equinor/FluidMagic`,
  `pip install -e FluidMagic/fluidmagic`). Never `pip install fluidmagic`; if `import fluidmagic`
  fails, tell the user how to get it and fall back to the offline hand-off.

## Maintaining source code

Use `@code-health` for measured debt triage, `@refactor` for bounded source changes,
and `@code-review` for independent code review. Commands and blocking rules live in
[docs/development/CODE_HEALTH.md](docs/development/CODE_HEALTH.md).

## Running calculations

- **MCP first:** for a single flash/PVT/process/standards/sizing calculation use a curated
  `mcp_neqsim_*` tool (confirm fields with `getSchema`/`validateInput`), then `runCapability`
  (`search` → `inspectApi` → invoke). Write Python/Java only for loops, plotting, state,
  notebooks, reports, or inside `/solve-task`. If NeqSim lacks a capability, add it in Java + tests.
- **Python:** use the interpreter selected by the user, the session hook or the parent workflow;
  else `NEQSIM_PYTHON` if set; else the interpreter that already has `neqsim` and the task toolkit
  installed (`neqsim doctor` names it). Always call it by absolute path (`<python>` in examples);
  never bare `python`/`pip`/`pytest`, never create/activate/select environments; children reuse
  `sys.executable`. Missing package or interpreter = report the blocker.
- **Python in a source checkout runs on the checkout's classes** — every script, plot, notebook and
  runner job, not only task notebooks. Start the JVM through `devtools/neqsim_dev_setup.py`
  (`ns = neqsim_init(project_root=...)`, then `ns.*` / `ns.JClass`) so NeqSim is loaded from
  `target/classes`; never the PyPI or a packaged NeqSim JAR, never `from neqsim import jneqsim` before
  `neqsim_init`. A wrong or suspect result is then fixed in the Java source and re-run
  (`recompile=True` or `mvnw compile`). Without another selected interpreter use the toolkit
  environment: `uv run --project devtools --locked python <script>`.
  Java not found → `uv run --project devtools --locked devtools/java_locator.py` / `ensure_java_home()` before declaring it missing.
- **Build/test:** `mvnw.cmd install`; focused core test `mvnw.cmd -pl :neqsim-process test -Dtest=Class#method -Dsurefire.failIfNoSpecifiedTests=true`.
  For a focused MCP/agent-tooling test (`neqsim.mcp`, `util.agentic`, `util.validation` facade, `integration`),
  first install core with `mvnw.cmd -pl :neqsim-process -am install -DskipTests -Dmaven.javadoc.skip=true`,
  then use `mvnw.cmd -pl :neqsim-agentic test -Dtest=Class#method -Dsurefire.failIfNoSpecifiedTests=true`.
  For Java 8 use `-f pomJava8.xml` on both commands. Do not suppress missing-test failures globally.
  Static analysis `checkstyle:check spotbugs:check pmd:check`.
- **Layering:** `ArchitectureLayeringTest` (core) fails when thermo/standards, fluidmechanics, pvtsimulation or
  `process.equipment` reach into a higher layer; move the type down instead of adding an exception
  (rules and tracked exceptions: `docs/development/BUILD.md` "Layering rules").
- **Concurrent agent builds:** Before a build, test, formatter or analyzer that writes this checkout,
  coordinate with other sessions and atomically acquire the checkout-root `.agent-build.lock` directory
  (`mkdir`, not a check followed by creation). Record the owning host, PID and task inside it; hold the
  lock until the entire command and its children finish, then remove only your own lock. If acquisition
  fails or an uncoordinated build is active, wait or agree on another checkout; never remove a lock of
  unknown ownership or assume it is stale. Keep locks outside `target`, which Maven may clean. Separate
  worktrees are optional unless isolation is explicitly required; avoid overwriting shared local Maven
  artifacts by using distinct candidate versions or separate local repositories.
- **"Package and update python":** `.\mvnw.cmd package -DskipTests`, then copy
  `target\neqsim-<version>.jar` into `...\site-packages\neqsim\lib\` (flat, not a java11 subfolder).

## Physics and API gotchas

- Extend the existing equipment class for transient behavior; execution mode alone must never
  introduce a separate `Dynamic*` unit operation. Preserve stream/tag/DEXPI identity and steady defaults.
  See `.github/skills/neqsim-dynamic-simulation/SKILL.md` for mode-transition and rollback checks.

- **EJML-only numerical code:** Use primitive arrays at public numerical boundaries and EJML or
  `LinearAlgebraOperations` for calculations. Do not restore a JAMA dependency or reference backend.
  Former matrix-specific hooks and accessors now use EJML `SimpleMatrix`; downstream callers must migrate.
  Preserve dimensions, orientation, ownership and subclass-hook dispatch. EJML LU `setA` can accept a singular
  matrix: reject non-finite results. Pure-component phase-envelope points must satisfy the EOS pressure equation
  for both volume roots as well as fugacity equilibrium; a spinodal-stalled volume is not a saturation root.
- Always `setMixingRule(...)` (numeric for CPA); `createDatabase(true)` for new components.
  Temperatures in K and pressures in bara by default. `clone()` fluids before branching.
- After any flash call `fluid.initProperties()` before reading density/viscosity/conductivity;
  `init(3)` alone leaves transport properties at zero. Choosing `init(...)` levels in Java:
  `neqsim-thermodynamic-initialization` skill.
- **Initialise before reading, once, and only what is needed** (enforced by SpotBugs rules
  `NEQSIM_CALORIC_WITHOUT_INIT`, `NEQSIM_PHYSICAL_WITHOUT_INIT`, `NEQSIM_REDUNDANT_INIT`,
  `NEQSIM_STALE_PROPERTY_READ`, `NEQSIM_SHARED_FLUID_MUTATION`, `NEQSIM_MISSING_MIXING_RULE`; see the
  full SpotBugs report and `docs/development/CODE_HEALTH.md`): call `init(2)` or
  higher (or `initProperties()`/`initThermoProperties()`) before enthalpy/entropy/Cp/Cv; for a single
  physical property use `initPhysicalProperties("density"|"viscosity"|"conductivity")`, the fastest
  option; never repeat an identical init on an unchanged fluid.
- Phase envelopes: classify branches physically (the branch holding the cricondentherm is the dew
  curve); do not trust getter/label names alone — see `neqsim-phase-envelope`.
- Multi-area plants: one `ProcessSystem` per area, combined in a `ProcessModel`
  (`plant.add("area", ps)`); never add a `ProcessModel`/`ProcessModule` to a `ProcessSystem`.
- Loops: prefer `process.makeRecycles()` / `setAutoRecycles(true)` to hand-written tears.
  `runUntilConverged(n)` self-tunes tolerances — do not set a tolerance "to be helpful".
- Agents drive models through `process.getAutomation()` (cached facade): string addresses,
  `getVariableValueSafe`/`setVariableValueSafe`, `evaluate(...)` as the never-throwing optimizer step
  gated on `feasible`, `getUtilizationSnapshot()` as the observation, `newOptimizer()` for
  `AgenticProcessOptimizer`. Details: `neqsim-agentic-process-optimization` skill.
- Separator/vessel geometry and internals go through `SeparatorMechanicalDesign`, not `Separator`.
- New equipment extends `ProcessEquipmentBaseClass`, implements `validateSetup()` with remediation hints.

## Solving engineering tasks

Use the `solve-task` agent; its workflow is the `neqsim-task-workflow` skill (load per phase).
Non-negotiables:

1. **Create the task folder first:** `neqsim new-task "title" --type X --author "Name" --prompt "<verbatim request>"`
  (`neqsim` not found → `<python> -m neqsim_cli ...`, same arguments). Root:
  `neqsim --show-task-root` (explicit > `NEQSIM_TASK_ROOT` > saved task root >
  saved base `tasks/` > installed setup profile > checkout or unsaved
  `<user-home>/neqsim-agentic-ai/tasks` default). Pass the absolute
   task path to every child agent/tool; resume existing tasks in place; never fall back silently.
2. **All output and downloaded documents stay in the task folder** — documents under
   `step1_scope_and_research/references/<source>/`; run
   `uv run --project devtools --locked devtools/generate_sources_md.py <task> --organize` for `SOURCES.md` + manifest.
   Search the document root (`neqsim documents PATTERN`, read-only; defaults to
   `<user-home>/neqsim-agentic-ai/docs`) and run
   `neqsim fetch-docs <task>` before calling a standard, datasheet or P&ID unavailable.
   **Always search the whole document root including every subfolder** (the command recurses;
   a manual search must use a recursive listing, never just the top level) and try several
   keyword variants (standard number, topic, vendor) before concluding a document is missing.
3. Standard/Comprehensive: `capability_assessment.md`, `analysis.md`, skill + agent discovery
   (`devtools/skill_search.py`, `devtools/agent_search.py`), benchmark validation against
   independent data, Monte Carlo P10/P50/P90 + tornado, ISO 31000 risk register,
   `devtools/consistency_checker.py` before the report.
4. `results.json` passes `TaskResultValidator` / `devtools/validate_task_results.py`, with
   `assumptions` and `data_gaps` always filled (schema: AGENT_REFERENCE.md Part A).
5. **Report:** `neqsim report <task>` (Word+HTML, `--pdf` optional). Title from `study.title`,
   language from `report.language`. Hand-written prose goes in
   `step3_report/report_sections.json` — **never open, edit or copy `generate_report.py`**
   (~320 KB). The report run also writes `WORK_RECORD.md`; fill its narrative blocks.
6. **Improve the tooling every task** (Java + JUnit for NeqSim gaps, `SKILL.md`/`*.agent.md`
   for tooling gaps), commit and push each fix to the repo that owns it, and record it in
   `neqsim_improvements.md` and `results.json` `improvements` (or state that nothing was needed).
   Never commit task output or company data to a code repo.
7. **Close the loop upstream.** Prefer the connected GitHub capability when available or required.
   Honor existing user/campaign authorization for issues and PRs; otherwise ask once whether
   to file it on `equinor/neqsim` now: `neqsim file-issue <task>` (`--list` to preview, `--pr` to
   also propose opening a PR for an already-implemented gap). Every issue and PR is confirmed
   interactively (or needs `--yes`) and `--dry-run` never calls `gh`/`git` — never file or push
   without authorization. `--yes` can reuse existing authorization. Remove private task data.
   Without a connector, no `gh`/no local checkout (the common case for plugin
   users) falls back to a pre-filled `github.com/.../issues/new` link opened in a browser —
   a form is not a filed issue. Details: `neqsim-task-workflow` §6.4.
8. Close with a privacy-safe `docs/development/TASK_LOG.md` entry.

Quick tasks skip the ceremony: answer with units, assumptions and a validation note.

## Token budget (every call resends the whole context)

- Search before reading: grep/`grep_search` then read the matching range. Never read whole
  `TASK_LOG.md`, `AGENT_REFERENCE.md`, `generate_report.py` or large skills end to end.
- Load a skill only when its topic is in play; load `neqsim-task-workflow` sections per phase.
- Documents: metadata first (STID `get_doc_references()` gives titles/types), extract text/OCR
  in a script, write a small JSON summary, read that. Use `view_image` only on cropped regions.
- Keep tool output small (counts, `Select-Object -First`, no full JSON/notebook dumps).
- Bulk work goes to scripts or subagents that write files; read only their summaries.

## Documentation

Docs in `docs/` need YAML front matter (`title`, `description`; quote values with colons),
KaTeX `$...$` / `$$...$$` (never `\(` `\[`), no markdown inside HTML blocks, verified relative
links, and entries in `docs/REFERENCE_MANUAL_INDEX.md` plus the section `index.md`.
Full rules: AGENT_REFERENCE.md Part B.

## Continuous improvement

Improving the docs, agents and skills used — and their hand-offs — is part of every task, not a
follow-up. Fix missing patterns, API signatures and gotchas in the owning `SKILL.md`/`*.agent.md`,
add cross-references both ways, and keep site-specific detail in the enterprise repos.

**Where new agents, skills and tooling go (mandatory):**
- Equinor- or company-specific content (internal systems, shares, asset data, TRs, policy) goes in
  `neqsim-enterprise-skills` / `neqsim-enterprise-agents`.
- Anything that is not NeqSim Java functionality (Python methods, file readers, data adapters,
  screening helpers, orchestrating agents) goes in `neqsim-community-skills` / `neqsim-community-agents`.
- This repo only takes NeqSim Java functionality, plus `.github/` skills or agents that call it.
  Do not mirror community or enterprise skills here. Full guide:
  [where-does-this-go.md](https://github.com/equinor/neqsim-community-skills/blob/main/docs/where-does-this-go.md).

A change is not done until, in the same branch and PR:

- canonical docs cover new public APIs, user-facing changes, and corrections to stale guidance.
  Test changed snippets. Keep issue-specific regression details in tests and fix history in the PR;
- the owning skill and any agent that recommends the changed API give the new recommendation and
  bump `last_verified`;
- a recommendation between alternatives (solver, EOS, method) states the measurement behind it:
  cases, what was compared, date. Replace it when a new measurement disagrees; do not stack advice.

If nothing needed updating, say so in the PR description.

## Fork pull request promotion

- Prefer creating the upstream PR directly from the fork branch. If a fork PR already exists, fetch its full title and Markdown body and copy them verbatim into the upstream PR, with a source PR link. Preserve theory, references, benchmarks and validation status; never imply upstream CI has passed based on fork CI. Resolve ambiguous local issue references explicitly without deleting original text. Check for an existing upstream PR for the same head/base before creating one; preserve its existing body when repairing it. Read back and verify the complete source body is present. Do not automatically close the source PR or delete its branch. See the [promotion workflow](.github/PR_PROMOTION.md).
