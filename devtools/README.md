# devtools — Python Development Tools for NeqSim

This directory is the Python project for NeqSim development scripts, CLI tools,
and Jupyter helpers. Use `uv` to resolve its dependencies and run its commands
from the repository root.

Runnable examples and synthetic test inputs are grouped under
[`examples/`](examples/README.md); see its README for the contents.

## Repeated steady-state process calculations

`process_workflow` provides three opt-in Python helpers. None modifies NeqSim
solver defaults, process scheduling or global state.

* `FluidSnapshot(solved_outlet.getFluid())` clones an upstream boundary once.
  Call `new_fluid()` for each trial and mutate only that case's clone. Rebuild
  the snapshot if a feed, thermodynamic model, upstream specification or
  topology changes. Do not snapshot across a recycle or controller feedback.
* `bracketed_specification(residual, lo, hi, xtol=..., rtol=...,
  residual_tol=..., maxiter=...)` uses SciPy's Brent solver (available in
  the `optimization-docs` dependency group). It requires a continuous,
  sign-bracketed scalar residual on the intended physical branch. Exact
  endpoint roots are allowed. A solver error or failed residual check raises;
  never substitute a returned last iterate.
* `nonselective_recycle_seed(fresh_fluid, return_fraction)` clones the feed
  and sets its flow to `fresh_flow * r / (1 - r)` for `0 < r < 1`. Pass the
  clone to the tear stream **before** running the existing recycle solver.
  Use only for a single fresh feed and fixed, nonselective mixer/splitter loop.
  It does not inspect topology; it is not a phase-selective separator,
  reaction model or convergence certificate. Always check solved status and
  product balance. A zero split is once-through; a unit return has no finite
  steady state for positive fresh feed.

For example, after solving the invariant upstream network:

```python
from process_workflow import FluidSnapshot, bracketed_specification

mixed = FluidSnapshot(mixer.getOutletStream().getFluid())

def vapor_spec(temperature):
    trial = mixed.new_fluid()
    trial.setTemperature(temperature, "K")
    ThermodynamicOperations(trial).TPflash()
    if not (trial.hasPhaseType("gas") and trial.hasPhaseType("oil")):
        raise ValueError("left the intended two-phase branch")
    return trial.getBeta(trial.getPhaseNumberOfPhase("gas")) - target

temperature = bracketed_specification(
    vapor_spec, low_K, high_K, xtol=1e-6, rtol=1e-12,
    residual_tol=1e-8, maxiter=80,
)
```

### Reproduce the comparison

From the repository root, with a compiled NeqSim checkout, a cached runtime
dependency classpath (`target/neqsim-dev-classpath.txt`), JPype and SciPy:

```bash
python devtools/benchmark_process_workflow.py --output study-run --warmups 2 --repeats 6
```

The output directory must be new. If using a separately compiled checkout, add
`--runtime-checkout PATH`; the Python helpers still come from this repository.
Use `timings.csv` and `cases.csv` for the 12-well, six-specification sweep;
`recycle.csv` reports both build-plus-run and solve-only times. Filter on
`phase=measured`, pair by block (and return fraction for recycle), and exclude
`comparable=False` pairs from speed ratios. In one warm-JVM run, median paired
sweep savings were 82% relative to rebuilding the manifold for each target.
Sharing alone saved 84%; adding Brent cut residual evaluations from 174 to 48,
but did not consistently reduce elapsed time relative to shared bisection.
At 80% return, balance initialization cut iterations from 35 to 2 and median
paired build-plus-run time by 72%. At 95% it converged where feed initialization
hit 100 iterations unsolved. These are synthetic workflow comparisons, not
general simulator or flash-kernel speedups.

## Set up with uv

Python 3.11 or newer is required. Pillow 13.0.0 or newer is required to fix
[CVE-2026-96639 / GHSA-v9pv-5gc8-w2m6](https://github.com/python-pillow/Pillow/security/advisories/GHSA-v9pv-5gc8-w2m6).
These constraints apply to both the locked uv project and editable pip installs.

Install `uv`, then sync the devtools environment from the repository root:

```bash
uv sync --project devtools --locked
uv run --project devtools --locked neqsim --help
```

Use the test dependency group when running devtools tests:

```bash
uv sync --project devtools --locked --group test
uv run --project devtools --locked --group test python -m pytest devtools/tests/
```

For a single unittest suite, set the discovery root to `devtools` so tests can import the checkout's modules.

```bash
uv run --project devtools --locked --group test python -m unittest discover -s devtools/tests -t devtools -p test_run_huron_vidal_selected_pair_benchmark.py
```

Docker, Java locator and quiet-subprocess tests are grouped in
`devtools/tests/runtime/`; shared reporting tests are in
`devtools/tests/reporting/`; Huron-Vidal audit and benchmark tests are in
`devtools/tests/huron_vidal/`.

Run Ruff on the Python development tools with the locked lint dependency group:

```bash
uv sync --project devtools --locked --group lint
uv run --project devtools --locked --group lint ruff check devtools/
```

Declare dependency changes in `pyproject.toml` and keep the committed lockfile
in sync with uv:

```bash
uv lock --project devtools
uv lock --project devtools --upgrade  # refresh compatible package versions
uv sync --project devtools --locked
```

CI uses `--locked`, so it fails rather than silently resolving dependencies
when `uv.lock` is stale.

## Plugin installer

To refresh an already-installed toolkit from a NeqSim plugin, run
`neqsim doctor --update`. Older toolkit installations that do not yet support
this option need a one-time manual installation from the plugin's `toolkit/`
directory. The command uses the Python interpreter running it
and reinstalls only `neqsim-dev-setup` without changing dependencies. If the
plugin cannot be selected unambiguously, use `--plugin-root PATH` with the
core plugin directory (the directory containing `plugin.json` and `toolkit/`).
`neqsim doctor --verbose --plugin-root PATH` reports the interpreter, versions,
SHA-256 fingerprints of installed files and bundled installable files, and
synchronization status. The comparison also checks the Python requirement and
declared dependencies; it does not support editable installs or missing RECORD
metadata. `--update` skips installation when already synchronized, otherwise
reinstalls and verifies the selected bundle, even if the package version has
not changed. It runs `pip check` without changing dependencies and reports
conflicts, including any from unrelated packages. Run `neqsim doctor` again
after the update.

On Windows, `neqsim doctor --repair-python` explicitly prepares a separate
environment under the resolved NeqSim base, installs and verifies the selected
core plugin and any co-located community and enterprise plugins, and asks
before saving `NEQSIM_PYTHON` for the user. It never moves the old environment or changes
folder permissions. Use `--plugin-root PATH` when the core plugin is
ambiguous. Package installation may require network access; if it fails, or the
folder is not writable, the existing selection remains unchanged. Ask IT for
an approved writable folder or select an existing approved interpreter. To
use a different approved base for the new environment without changing the
task/document base, pass `--repair-base PATH`.
Restart VS Code/Copilot after accepting the new selection.

If `neqsim` resolves to an unwanted interpreter, run `neqsim doctor --fix-cli`
and copy its command into the current PowerShell or POSIX shell. It verifies
that `neqsim_cli` is available in `NEQSIM_PYTHON` (or the running interpreter
when unset) and prints a session-only function that invokes that interpreter.
The doctor process cannot change its parent shell; this does not change PATH,
replace `neqsim.exe`, or persist after the shell closes. Existing aliases can
take precedence in PowerShell. For POSIX shells the printed first line removes
an existing `neqsim` alias before the function is defined. CMD is not supported.
An inactive virtual environment is not selected automatically by an executable
elsewhere on PATH.
Use `neqsim doctor --help` to list the supported options. Unknown or abbreviated
options fail without running the diagnostic; legacy `--fix` only runs checks.

`neqsim doctor --update-neqsim` upgrades the `neqsim` Python package, including
its packaged JAR, in the interpreter running the command. It verifies the
installed JAR against the newest locally known NeqSim release when available;
the Python package may lag that release. It does not repair or switch Python
environments, update the plugin toolkit, or replace `NEQSIM_JAR`. To target a
specific interpreter, run `<python> -m neqsim_cli doctor --update-neqsim`.
Restart Python or the notebook kernel after updating.

`build_agent_plugin.py` generates a configured `install_skill_packages.py`
entry point and bundles `plugin_installer.py` alongside it in each plugin.
Maintain the shared installer logic in `devtools/plugin_installer.py`, not in
the generated marketplace copies. Each plugin carries its own copy so its
session hook can run before any other plugin or Python package is installed.
On Windows, staged source directories retry transient rename failures and use
the completed staging tree as the build source if the rename remains blocked.
Skill bundles also include `skill-runtime-checks.json`, generated from each
skill's mandatory project dependencies, frontmatter package declarations, and
the transitive dependency closure of required skills. Missing required skills
fail readiness. Invalid PEP 508 declarations are omitted with a build warning;
the installer also logs and skips invalid requirements in older manifests.
Skipped declarations are not verified and should be corrected at their source.
The installer verifies distribution versions as well as package
imports before marking a skill ready. For legacy requirements naming a bundled
skill, it checks that the skill's discovered packages import in the selected
interpreter instead of checking individual distribution metadata. If no packages
can be discovered, it checks the distribution normally. An import check does not
verify the bundled skill's version. Its registry is scoped to the plugin
root, version, and selected interpreter. Install and refresh workers atomically
claim an ownership-token lock; a registry refresh is refused unless the matching
installation stamp is still valid.

## Versioning and releases

The package version is maintained in `devtools/pyproject.toml`. Bump it when
preparing a new devtools package release, not for every code or dependency
change. While the version is below `1.0.0`, use a patch bump for fixes and
dependency refreshes that preserve user-facing behavior, and a minor bump for
new user-facing features or breaking CLI, API, or installation changes. Once
the package reaches `1.0.0`, follow SemVer: patch for compatible fixes, minor
for backward-compatible features, and major for breaking changes. Before
publishing, build and test the package from the updated project metadata; the
generated `devtools/neqsim_dev_setup.egg-info/` files are local build artifacts
and should not be committed.

Before refreshing the core plugin from NeqSim, compare its vendored toolkit
with the devtools files that will be shipped. If those files have changed
without a corresponding package-version change, prepare a devtools package
release using the policy above, update `pyproject.toml` and `uv.lock`, and
merge and push it to the default branch before generating the plugin update.
If the shipped toolkit is unchanged or already has a new version, do not bump
it again. The toolkit package version is separate from the plugin's
`plugin.json` version and its content-change version gate. Publication of a
package release requires its own authorization.

The `install.sh` and `install.ps1` scripts remain available for users who need
to install the CLI into an existing Python environment. For repository
development and CI, use the uv project and committed lockfile.

## Recommended no-admin runbook for the user

On a locked-down / corporate PC (e.g. no administrator rights), everything
below installs into your **user profile** and needs **no elevation**.
Prerequisites — Git, Python 3.11 or newer, JDK 21+, and VS Code — must already be
provisioned per-user (via your software portal or `winget --scope user`).

```powershell
# 0. One-time Git setting (user-scope, no admin) — avoids >260-char path errors
git config --global core.longpaths true

# 1. Clone into your user profile (not C:\Program Files, not a short drive root)
cd $env:USERPROFILE\Documents\GitHub
git clone https://github.com/equinor/neqsim.git
cd neqsim

# 2. Python devtools in a venv ('neqsim' works in terminals where it is activated)
py -3 -m venv .venv
Set-ExecutionPolicy -Scope Process -ExecutionPolicy RemoteSigned   # per-process, no admin
.\.venv\Scripts\Activate.ps1
.\install.ps1
neqsim doctor --skip-jar  # checks the CLI setup before building the Java JAR

# 3. Java build — needs JDK 21+. No admin? Let the installer fetch a PORTABLE JDK:
.\install.ps1 -InstallJdk       # downloads Temurin into $env:USERPROFILE\.neqsim\jdk, sets user env vars
# (or install a JDK manually and set JAVA_HOME yourself), then in a NEW terminal:
.\mvnw.cmd install -DskipTests
neqsim doctor                # full check, including the built JAR

# 4. Install AI agents/skills into $env:USERPROFILE\.copilot for VS Code Copilot (no admin)
neqsim agent install --all --vscode
neqsim skill install --all
#    Start over from a blank slate (only what NeqSim installed is removed —
#    core, community and enterprise agents/skills plus their $env:USERPROFILE\.copilot exports;
#    anything else in $env:USERPROFILE\.copilot is left alone). Preview first with --dry-run:
neqsim agent remove --all --with-skills --dry-run
neqsim agent remove --all --with-skills --yes
#    Or per catalog / per kind:
neqsim agent remove --all --source private --yes    # enterprise agents only
neqsim skill remove --all --source community --yes  # community skills only

# 5. Choose a shared parent for task and source-document data (optional)
neqsim --show-base-folder
neqsim --set-base-folder "PATH"
neqsim --show-task-root      # defaults to <base>\tasks
neqsim --show-document-root  # defaults to <base>\docs

# 6. Choose the Word template reports are built from (optional)
neqsim --set-report-template "C:\Users\you\Documents\company report template.docx"
neqsim --show-report-template

# 7. Search source documents in the default or selected base folder
neqsim documents "C-12345"      # search the root and every subfolder
```

The shared base folder defaults to `<user-home>/neqsim-agentic-ai`; its
`tasks/` child holds dated task folders and its `docs/` child is the recursive
source-document library. This default is derived and not saved. Setting a base
creates both children and saves only the path explicitly chosen; it clears saved
task-root/document-root overrides. The setting is shared by all NeqSim clones in
`<user-home>/.neqsim/task_defaults.json`. `--reset-base-folder` removes the
saved base and both root overrides without moving or deleting folders; the
report-template setting is preserved. Interactive setup offers separate moves for
existing tasks and documents when their roots change. Each move requires
confirmation. The CLI supports a read-only preview and explicit per-root
approval (`neqsim setup-migration --help`).

Installed distributions can provide environment-specific defaults through the
`neqsim.setup_profiles` Python entry-point group. Each entry point is a
zero-argument callable returning a mapping containing `base_folder`,
`task_root`, and/or `document_root` as absolute paths, or an empty mapping
when not applicable. A profile-specific root takes precedence over the shared
base folder; otherwise roots are derived under `tasks/` and `docs/`.
On Windows, paths must include a drive (for example `C:\dept\docs`) or a UNC
share; root-relative paths such as `\dept\docs` and drive-relative paths such
as `C:dept\docs` are rejected. Conflicting providers and invalid paths raise an
error. For each setting, explicit paths, per-folder environment variables and
saved values take precedence over the corresponding profile value; profile
defaults are not saved automatically. Base-folder resolution is explicit path
> saved `base_folder` > profile `base_folder` > the unsaved conventional
default.

The task-root precedence is `--task-root PATH` > `NEQSIM_TASK_ROOT` > saved
singular `task_root` / first saved `task_roots` entry > saved base `tasks/` >
profile `task_root` > profile `base_folder/tasks/` > the unsaved
`<user-home>/neqsim-agentic-ai/tasks/` default. When `NEQSIM_TASK_ROOT` lists
multiple paths, new tasks use its first path. Corpus search includes all
configured roots unless an explicit root is supplied. Document-root precedence
is explicit path > `NEQSIM_DOCUMENT_ROOT` > saved document root > saved base
`docs/` > profile `document_root` > profile `base_folder/docs/` > unsaved
`<user-home>/neqsim-agentic-ai/docs/`. `--reset-task-root` and
`--reset-document-root` remove their saved overrides without moving existing
folders.

In `task_defaults.json`, `task_root` is one path string. Use a JSON array
of path strings for `task_roots`; a platform path-list string is also accepted
(`;` on Windows, `:` on POSIX, double-quote paths containing the separator).
Search/index tools combine existing environment, singular and plural roots,
deduplicate them in that order, and use the base/profile default only when none
exists. A repeated explicit search root restricts the operation to those roots.
`--reset-task-root` clears only the singular key. An explicit base save/reset
clears both keys and the document override. Files stay at their existing paths.
Run `neqsim folder-status` for the effective paths and sources, or
`neqsim folder-status --base "PATH"` to preview a base save, including every
setting it would remove. Accepting current paths in chat leaves settings alone.

For Python solves, `neqsim solve-python --python "ABSOLUTE_EXECUTABLE" --require neqsim_cli`
checks the selected executable and imports under a 30-second deadline. Repeat
`--require` for each needed module. A ready result supplies the absolute
executable for child processes and delegated agents, preserving virtual
environments. A missing module, launch failure, timeout or policy block is
reported without a configuration, creation or install attempt.

For MCP diagnostics, choose `neqsim doctor --host copilot-cli`, `--host vscode`
(plugin registration) or `--host vscode-legacy` (user registration). Specify
`--mcp-config "PATH"` for a profile, remote host, or nonstandard plugin location.
Doctor distinguishes a verified declaration, a missing registration, and a
configuration it could not check. A verified declaration does not establish
live host activation. Check the host's MCP tools for that.

Add `--vscode` to any `--set-base-folder`, `--set-task-root`, or
`--set-document-root` command to also
add the folder to the VS Code workspace, or `--explorer` to open it in the file
explorer right away (both combine freely).

The report template is a `.docx`/`.dotx` file whose styles, fonts, headers, and
footers every generated Word report inherits — set it once and all later tasks
follow it. It is stored in the same settings file. Precedence:
`generate_report.py --template PATH` > `NEQSIM_REPORT_TEMPLATE` > the saved
default > built-in styling. The template's own body text is dropped (pass
`--keep-template-content` to keep it), `--no-template` ignores the setting for one
run, and `neqsim --reset-report-template` removes it. The scientific paper keeps
journal formatting and ignores the template.

Report files are named after the report title — a study titled "Hydrate margin
for the export line" produces `Hydrate_margin_for_the_export_line.docx` and
`.html` (paper: `..._Paper.docx`). Report files written under an earlier title
are deleted on regeneration, so a renamed study leaves no superseded deliverable.

The report language is English unless the task says otherwise. Set
`report.language` in the task's `study_config.yaml` (`en` default, `nb`/`no` for
Norwegian, or any ISO code); precedence is `generate_report.py --language CODE` >
`NEQSIM_REPORT_LANGUAGE` > `report.language` > English. It translates the report
furniture the generator owns — section headings, cover labels, caption prefixes,
navigation — and sets the document language of the `.docx` and `.html` so Word
spell-checks in that language. Write the study content (`results.json`,
`task_spec.md`) in the same language. A code with no built-in wording table still
gets its document language set, the headings stay English, and the generator says
so. The scientific paper stays English for journal submission.

For a formatting-only pilot, use
`neqsim report-design "SOURCE.docx" --output "formatting_pilot\PILOT.docx" --render`.
This opt-in finishing pass preserves the source, template fonts, branding and
technical wording. It improves table readability, adds missing numbered table
captions and page numbering, and writes a PDF, all-page PNG previews and a QA
JSON next to the derivative. The command refuses source overwrites and requires
`--overwrite` to replace an existing derivative. Use `--table-label Tabell` for
new Norwegian captions. Rendering needs Microsoft Word with pywin32 on Windows
or an installed LibreOffice; it never uses an online converter. The QA record
stays `PENDING` until someone actually inspects the page images. See the
[report-design and visual-QA skill](../.github/skills/neqsim-report-design-and-visual-qa/SKILL.md).
Normal report generation and scientific-paper styles are unchanged.

The canonical generator accepts both `benchmark_validation.tests` lists and
named benchmark mappings. Word and HTML outputs retain the source, numerical
comparisons, and PASS/FAIL status. Before rendering, the generator checks for
contradictions between benchmarks, validation, risk, discussions, and conclusions.
Findings appear in the console and the technical report's **Report Consistency
Review** section; calculation findings are written to `fixes_needed.json`.
These checks request review and do not rewrite the study's conclusions.

The document root is the folder the AI agents read source documents from —
standards, datasheets, P&IDs, vendor documents, historian exports — and **every
subfolder below it is in scope**. By default this is `<base>/docs`; an explicitly
selected or saved base folder is shared in `<user-home>/.neqsim/task_defaults.json`, and
the conventional default is not persisted. A task records its resolved path as
`inputs.document_root` in `study_config.yaml`. Precedence: explicit path >
`NEQSIM_DOCUMENT_ROOT` > saved document root > saved base `docs/` > installed
setup profile > conventional `<user-home>/neqsim-agentic-ai/docs`.
`neqsim documents [PATTERN]` lists matches from the root and all subfolders,
`neqsim documents --index [TASK_DIR]` refreshes the per-task listing at
`step1_scope_and_research/references/document_root_index.md` (written at task
creation so agents see the library without running the CLI; `--index --all [ROOT]`
backfills existing tasks, `--dry-run` shows the scope first), and
`neqsim --reset-document-root` restores the base-folder default. A configured
folder that no longer exists is reported as an error rather than silently ignored.

**Behind a corporate proxy?** Set it for the current session (user-scope, no
admin) so `git`, `pip`, and agent-catalog downloads work:

```powershell
$env:HTTPS_PROXY = "http://proxy.example.com:8080"
$env:HTTP_PROXY  = $env:HTTPS_PROXY
```

**VS Code Insiders?** The `--vscode` export auto-detects Insiders; force the
target with `NEQSIM_VSCODE_FLAVOR=insiders` or point `NEQSIM_VSCODE_AGENTS_DIR`
at the exact folder. macOS/Linux users run the same steps with `./install.sh`
and forward slashes.

## Set up private / enterprise agents & skills

Public community agents/skills install with `neqsim agent install` /
`neqsim skill install`. To also use **company-private** agents and skills, register
your internal repository with `private-init`. It can register the repo **and**
sign you in with browser SSO in a single command:

```powershell
# GitHub (registers the repo and runs `gh auth login --web`):
# --catalog-path points at the catalog file published in the repo
neqsim agent private-init --repo my-org/neqsim-enterprise-agents --catalog-path enterprise-agents.yaml --login
neqsim skill private-init --repo my-org/neqsim-enterprise-skills --catalog-path enterprise-skills.yaml

# Internal Git server instead of GitHub:
neqsim agent private-init --url https://git.internal.company.com/neqsim/enterprise-agents.git

# Add more private repos later (same options; auto-creates the catalog if needed):
neqsim agent add-repo --repo my-org/another-agents-repo --login
neqsim skill add-repo --repo my-org/another-skills-repo --login

# Then discover + install as usual:
neqsim agent list --private
neqsim agent install <name> --vscode
neqsim skill install <name> --target vscode
```

> `private-init` and `add-repo` accept the same repo options — use `private-init`
> for first-time setup and `add-repo` to register additional repos later. Both
> print the catalog file path when they finish.

> **`neqsim` not recognized?** Without elevated privileges the console script may
> not be on PATH. Run every command above as `python -m neqsim_cli ...` instead
> (same arguments), or see
> [Troubleshooting](#troubleshooting-neqsim-not-found).

**Which file gets edited, and where?** `private-init` writes a per-user catalog:

| Content | macOS / Linux path | Windows path |
|---------|------|--------------|
| Private skills | `$HOME/.neqsim/private-skills.yaml` | `%USERPROFILE%\.neqsim\private-skills.yaml` |
| Private agents | `$HOME/.neqsim/private-agents.yaml` | `%USERPROFILE%\.neqsim\private-agents.yaml` |

The command **prints the full path when it finishes** so you can open the file to
add or adjust entries by hand. These files are per-user and must never be committed
to a public repo. Useful options: `--source`, `--auth`, `--branch`,
`--catalog-path`, `--name-prefix`, and `--skill-path-glob` / `--agent-path-glob`
(run `neqsim agent private-init --help`). Authentication uses the GitHub CLI or Git
Credential Manager via browser SSO — NeqSim never requests, inspects, or stores
credentials. Full guide: [Enterprise Agent & Skill Repositories](../docs/integration/enterprise_agent_skill_repos.md)
and the [Skills & Agents Guide](../docs/integration/skills_guide.md#private-skill-catalog).

## One-time setup

**Recommended:** sync the uv project from the repository root:

```bash
uv sync --project devtools --locked
uv run --project devtools --locked neqsim --help
```

The platform installer scripts remain available for existing Python
environments. They find a working interpreter and install the package there:

```powershell
# Windows (PowerShell):
.\install.ps1
```

```bash
# macOS / Linux:
./install.sh
```

> **"install.ps1 is not digitally signed" / execution-policy error on Windows?**
> That is PowerShell blocking scripts, not a problem with the file. Use the
> pure-batch installer instead — it avoids PowerShell, so it works even on locked-down machines where the execution
> policy is enforced by **Group Policy** (where even
> `powershell -ExecutionPolicy Bypass` is ignored):
>
> ```bat
> install.cmd            :: install neqsim-dev-setup (editable)
> install.cmd pdf        :: also install the optional [pdf] extras
> install.cmd ocr        :: also install the optional [ocr] extras
> install.cmd uv         :: install with the fast 'uv' package manager
> ```
>
> Equivalent one-liner (no script at all): `uv sync --project devtools --locked`.
> The `-InstallJdk` option is `install.ps1`-only; on a GPO-locked machine
> install a JDK separately. With uv, use `uv run --project devtools --locked neqsim`
> instead of relying on a shell PATH entry.

**Using [uv](https://docs.astral.sh/uv/)?** The installer scripts also support
uv when installing into an existing environment. If uv is missing, the selected
uv installer path bootstraps it before installing the package:

```powershell
.\install.ps1 -Uv        # Windows
./install.sh --uv        # macOS / Linux
```

**Manual alternative.** From the repository root, sync the uv project:

```bash
uv sync --project devtools --locked
```

Run the CLI without activating the project environment with
`uv run --project devtools --locked neqsim --help`.

This installs `neqsim_dev_setup` and the **`neqsim` CLI** into the project
environment, so notebooks can import it without `sys.path` hacks.

### Core and MCP runtimes

The NeqSim library runs on Java 17 or newer. Use JDK 21 or newer to build
the project and run the MCP server. In a source checkout, `neqsim_init()`
starts JPype with core classes, resources and their Maven dependencies.
Run the [MCP server](../neqsim-mcp-server/README.md) separately to use its tools.

### The `neqsim` CLI

After installation you get a single `neqsim` command:

```bash
neqsim try               # interactive playground — explore NeqSim in 30 seconds
neqsim onboard           # interactive setup wizard
neqsim doctor            # check your environment is healthy (including a built JAR)
neqsim doctor --skip-jar # initial CLI/agent setup; explicitly omit only the JAR check
neqsim java              # list validated standalone JDKs
neqsim contribute        # guided wizard for your first contribution
neqsim new-task TITLE    # create a task-solving workspace
neqsim process-report MODEL   # process-study report (stream tables, BFD/PFD, balances, validation) from a Python/JSON/.neqsim model; see docs/development/PROCESS_STUDY_REPORT.md
neqsim process-overview SRC --out DIR  # one-sheet A3 process overview (colour + mono) and 16:9 slide from process_data.json or a model; see docs/development/PROCESS_OVERVIEW.md
neqsim flow-assurance-report ROUTE --basis B --cases C   # flow-assurance report + A3 pipeline drawings (--init DIR scaffolds inputs, --demo runs the synthetic example); see docs/development/FLOW_ASSURANCE_STUDY_REPORT.md
neqsim surf-study STUDY.yaml --out DIR                    # SURF design study: generated and solved NeqSim network, concept comparison, up to 15 A3 sheets, 20-chapter report (--init DIR scaffolds, --demo runs the synthetic example, --stage build-model|run|report); see docs/development/SURF_DESIGN_STUDY.md
neqsim file-issue TASK   # offer to file a recorded NeqSim gap as an issue (and PR)
neqsim new-skill NAME    # scaffold a new AI skill
neqsim skill CMD         # manage community/private skills (list/search/install/export/doctor)
neqsim agent CMD         # manage community/private agents (list/search/install/export/doctor/validate/schema)
```

`neqsim doctor` also checks whether `uv` is available. It is optional: a missing
or unusable `uv` produces a warning, not a failed health check. When available,
`uv venv <path>` can create an isolated Python environment for the CLI and skill
packages. The normal health check does not create an environment or install
packages; the explicit Windows `--repair-python` option does both.

Flow-assurance report and solver tests are in `devtools/tests/flow_assurance/`.

`neqsim java --set-user-home "<JDK home>"` persists `JAVA_HOME` for the current
user only. Use it only after confirming the selected JDK; it refuses to replace
an existing setting and does not modify `PATH`.
The session hook bounds its JDK probes to keep startup responsive; `neqsim java`
can perform a full search. If plugin-managed MCP uses bare `java` and PATH is
not a validated JDK, the hook prints a VS Code user `mcp.json` server entry
with the selected executable and launcher. Merge that entry into existing
servers and start a new chat. Saving `JAVA_HOME` alone does not change PATH.

Run `neqsim --help` for the full list.

### Troubleshooting: `neqsim` not found

If `neqsim` is not recognized in your shell, run it through the project:
`uv run --project devtools --locked neqsim`. The project environment does not need to be
activated or added to PATH.

**Unblock yourself immediately (no setup, always works):**
```bash
uv run --project devtools --locked neqsim --help
```
This is the same entry point the `neqsim` command runs, so every command in this
README works with it — prefix commands with `uv run --project devtools --locked`.

**Find out why, and fix it:**
```bash
uv run --project devtools --locked neqsim doctor --skip-jar   # names the cause under "CLI command"
uv run --project devtools --locked devtools/ensure_on_path.py  # puts the Scripts dir on your user PATH
```
Use `ensure_on_path.py` rather than editing PATH by hand: it writes the user
PATH through the registry, which avoids the truncation and the
machine-PATH-duplicated-into-user-PATH damage that `setx %PATH%` and
`SetEnvironmentVariable("PATH", $env:PATH + ...)` cause. Then open a **new**
terminal — and in VS Code, fully quit and reopen the window, because VS Code
captures PATH at launch and a new integrated terminal is not enough.

**Using the project environment:**
```bash
uv sync --project devtools --locked
uv run --project devtools --locked neqsim --help
```
`uv run` selects the project environment automatically in every terminal.

**Where did pip put it?**
```bash
python -c "import sysconfig; print(sysconfig.get_path('scripts'))"
```
Typical locations: `%APPDATA%\Python\Python312\Scripts` (Windows, no admin),
`$HOME/.local/bin` (Linux), `/opt/homebrew/bin` or `/usr/local/bin` (macOS Homebrew).

**GitHub Codespaces:**

The devcontainer automatically installs the CLI and configures PATH.
If `neqsim` is not found, run:
```bash
export PATH="$HOME/.local/bin:$PATH"
```

**Alternative — run without PATH (works everywhere):**
```bash
python -m neqsim_cli          # runs the CLI module directly
uv run --project devtools --locked devtools/neqsim_cli.py  # runs the script file directly
```

## Usage (any notebook, any directory)

```python
# Cell 1 — start JVM (compile if needed)
from neqsim_dev_setup import neqsim_init, neqsim_classes
ns = neqsim_init(recompile=True)

# Cell 2 — import Java classes
ns = neqsim_classes(ns)          # standard set
# or cherry-pick:
# ns.MyClass = ns.JClass("neqsim.my.package.MyClass")
```

Then use `ns.SystemSrkEos`, `ns.Stream`, `ns.Compressor`, etc.

## Re-running after Java edits

Just re-run Cell 1. If the JVM is already running it will:
1. Recompile (`mvnw compile`)
2. Restart the kernel automatically
3. On restart, Cell 1 runs again with a fresh JVM

## Example notebook

See [`examples/notebooks/neqsim_dev.ipynb`](../examples/notebooks/neqsim_dev.ipynb)
for a working demo.

## Detailed documentation

See [Jupyter Development Workflow](../docs/development/jupyter_development_workflow.md)
for a full explanation of the architecture and internals.

## Files

| File | Purpose |
|------|---------|
| `neqsim_cli.py` | **Unified CLI entry point** — dispatches `neqsim try`, `neqsim onboard`, etc. |
| `neqsim_try.py` | Interactive playground — drops into a Python REPL with a sample fluid ready |
| `neqsim_contribute.py` | Guided contribution wizard — walks new contributors through their first PR |
| `neqsim_dev_setup.py` | JVM bootstrap, class imports, compile + kernel restart |
| `pyproject.toml`, `uv.lock` | Define and lock the uv-managed devtools project |
| `new_task.py` | Create task-solving folders for the 4-step AI workflow |
| `new_skill.py` | Scaffold a new skill for the agentic system (`neqsim new-skill "name"`) |
| `install_skill.py` | Community/private skill manager — `neqsim skill list/search/info/install[/--all]/installed/export/remove/publish/sync-packages/ensure/doctor/private-init/add-repo` |
| `install_agent.py` | Community/private agent manager — `neqsim agent list/search/info/install[/--all]/installed/export/remove/validate/run/schema/doctor/private-init/add-repo` |
| `neqsim_doctor.py` | Diagnostic tool — checks Java, Maven, JAR, Python, agents, skills, cross-tool configs; `neqsim doctor --verbose` shows setup settings and allowlisted environment variables |
| `onboard.py` | Interactive onboarding wizard — walks new contributors through full environment setup |
| `consistency_checker.py` | **Pre-report quality gate.** Extracts numerical values from notebooks and results.json, detects inconsistencies (numerical mismatches, scope mismatches, contradictory claims). Run before `generate_report.py`. Produces `consistency_report.json`. |
| `unisim_reader.py` | UniSim/HYSYS .usc COM reader → NeqSim Python/notebook/EOT/JSON. Full-mode conversion with E300 full-fluid export, registry-driven operation mapping, port-specific forward refs, and auto-recycle wiring. |
| `test_unisim_outputs.py` | Pure-Python regression tests for UniSim converter output modes, E300 fluid export, operation handler strategies, and mapping summaries (no COM needed) |
| `explore_unisim_com.py` | Diagnostic: dump UniSim COM object model from any .usc file |
| `pdf_to_figures.py` | Convert PDF pages to PNG images for AI analysis. Use `pdf_to_pngs()` for single files, `pdf_folder_to_pngs()` for batch. Requires the `pdf` extra (`uv sync --project devtools --locked --extra pdf`). |
| `tests/discovery/` | Agent, skill and capability discovery and reference-validation tests. |
| `neqsim_runner/` | Supervised simulation execution — isolated subprocesses with own JVM, auto-retry, checkpointing, rate limiting, and context-window-exhaustion resilience. See [`neqsim_runner/README.md`](neqsim_runner/README.md). |

## Solving Engineering Tasks

The `new_task.py` script creates structured task folders for the
[AI-Supported Task Solving](../docs/development/TASK_SOLVING_GUIDE.md) workflow.

**Recommended:** Use the `@solve-task` Copilot agent instead — it runs the
script automatically and handles all 4 steps:

```
@solve-task JT cooling for rich gas at 100 bara
```

**Manual alternative:**

```bash
neqsim new-task "JT cooling for rich gas" --type A
neqsim new-task --list    # list existing tasks
neqsim new-task --setup   # create task_solve/ without a task
```
