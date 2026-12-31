---
name: neqsim-setup
description: "Configure and verify the NeqSim task environment: shared base folder, task/document roots, Word report template, and health of Java, the NeqSim JAR, the MCP server and the neqsim CLI. USE WHEN: a user runs /neqsim-setup, asks to set or show the task/document folder, work path or report template, asks 'is my NeqSim setup working', does first-time setup after installing the plugin, or @solve-task cannot resolve a task root. Settings live in <user-home>/.neqsim/task_defaults.json."
last_verified: "2026-12-30"
---

# NeqSim setup (`/neqsim-setup`)

## Arguments

- `/neqsim-setup --check` reports the resolved base folder, task root,
  document root, report template, and `neqsim doctor` results without changing
  setup.
- `/neqsim-setup --check --verbose` does the same with
  `neqsim doctor --verbose`, including versions of detected NeqSim plugin
  snapshots grouped by plugin and installed environment, with a read-only
  comparison with Marketplace metadata when reachable.
  An unavailable comparison is reported explicitly; it does not imply the
  installed plugin is current. `--verbose` alone adds diagnostic detail to the
  normal interactive setup.

For `--check`, run the CLI discovery in section 0, the read-only folder and template
queries in section 1, and the doctor in section 2. Skip the questions and all
setup actions: do not run `--set-*`, `--reset-*`, create, move or open folders,
install packages, or modify settings. If the CLI or a check is unavailable,
report the problem and a fix hint instead of applying a fix. Do not retry with
an installer. The order of `--check` and `--verbose` does not matter.

Without `--check`, follow the interactive workflow below.

Walk the user through the three user-level settings the task workflow depends
on, then run `neqsim doctor`. Everything here is stored in
`<user-home>/.neqsim/task_defaults.json`, so it is shared by the
workspace checkout, the pip-installed toolkit and the agent plugin.

In descriptive prose, `<user-home>` means the current user's home directory.
Use the host shell's native path syntax when entering a filesystem path in a
command.

An installed setup profile can supply a shared `base_folder`, a `task_root`,
or a `document_root`. A specific profile root takes precedence over the
profile base. Other roots use `tasks/` and `docs/` beneath that base.
Without a profile or user overrides, new tasks go to `<user-home>/neqsim-agentic-ai/tasks` and the document root is
`<user-home>/neqsim-agentic-ai/docs` (both under the unsaved default base
folder), in a source checkout as well as in a plugin or pip install. Always
show the resolved paths rather than assuming them. Explicit paths, per-folder
environment variables and saved settings take precedence over a profile.
Profile-provided paths must be absolute; on Windows, use a drive-qualified path
or a UNC share rather than a root-relative or drive-relative path.
Resetting a saved setting restores the applicable profile or default behavior.

## 0. Find the CLI

On Windows, submit each setup command directly to the execution tool; do not
add a PowerShell wrapper that calls `$host.SetShouldExit(...)`. In
ConstrainedLanguage that call can fail after the command runs, obscuring its
actual exit status. If the execution host adds the wrapper itself and reports
`MethodInvocationNotSupportedInConstrainedLanguage`, do not infer that the
CLI failed or succeeded and do not repeat installation or setting changes on
that basis. Compare a harmless command in a direct terminal and in the host.
Run the selected Python with `-c "import sys; sys.exit(0)"`, then separately
with `-c "import sys; sys.exit(7)"`; read `$LASTEXITCODE` immediately after
each native invocation. Record the host and version and both statuses. Inspect
current state before repeating any setting change. Keep language policy in place. The same signature is tracked in
[Copilot CLI #5679](https://github.com/github/copilot-cli/issues/5679).

Run `neqsim --show-task-root`. If the shell says `neqsim` is not recognized,
use `<python-executable> -m neqsim_cli --show-task-root` where
`<python-executable>` is `NEQSIM_PYTHON` if set, else the first `python3` /
`py -3` / `python` on PATH. Use that same form for every command below. If
neither works the toolkit is not installed yet. In a plugin install the
SessionStart hook installs it in the background on the first prompt of a
session; check `<user-home>/.neqsim/plugin-install/neqsim/install.log` (last line
`== ... OK` or `== ... FAILED` with the pip error above it). If the log is
missing or failed, install by hand from the plugin's vendored copy:
`<python-executable> -m pip install "<plugin folder>/toolkit"` where the
plugin folder is
`<user-home>/.vscode/agent-plugins/github.com/equinor/neqsim-copilot-plugin/neqsim`.
A marketplace
install lands there, **not** under `agentPlugins` in the VS Code user-data
folder — that one only holds synced customization plugins, so do not conclude
from its absence that the plugin is not installed. A Copilot CLI install lands
in `<user-home>/.copilot/installed-plugins/neqsim-copilot-plugin/<plugin>`. Without a
plugin:
`<python-executable> -m pip install "neqsim-dev-setup @ git+https://github.com/equinor/neqsim.git#subdirectory=devtools"`.
Installing the toolkit also pip-installs the `neqsim` PyPI package (the packaged
JAR + jpype bridge), and the hook's own `install.log` runs `IMPORT_OK=1
IMPORT_FAILED=0` against it afterwards, so a plugin-only install always ends up
with the full NeqSim Python API importable — not just the CLI.

The `neqsim-community` and `neqsim-enterprise` plugins install their skill
packages through the same hook, into the same interpreter:
`<user-home>/.neqsim/plugin-install/<plugin>/install.log`. A healthy log ends with
`live dependencies: all N installed`, `IMPORT_OK=<n> IMPORT_FAILED=0` and
`== ... OK`. Each `FAILED <package> (<error>)` line names a skill package that
does not import and why — most often a missing live dependency
(`ModuleNotFoundError: stidapi`, `eq_api_connector`, `msal_bearer`, `pepr_client`,
`tagreader`), which means the STID / SAP-Maintenance / PDM / PEPR / historian
agents cannot reach their systems. Fix by hand with
`<python-executable> -m pip install -e "<plugin folder>/neqsim-enterprise" --no-deps`
followed by
`<python-executable> -m pip install -r "<plugin folder>/neqsim-enterprise/requirements-live.txt"`
(add `--no-index --find-links "<plugin folder>/neqsim-enterprise/wheels"` for an
offline bundle). A missing log means the hook never ran for that plugin: start a
new chat, then check the plugin version against these known hook failures —
all fixed by updating the plugin:

| Hook error in chat | Cause | Fixed in |
|---|---|---|
| *The argument '/scripts/install_skill_packages.ps1' ... does not exist* | VS Code does not expand `${PLUGIN_ROOT}` | 1.1.1 / 1.0.1 |
| PowerShell parse errors with variables replaced by nothing (`+  = ''; if (-not  ...`) | the hook's `windows` string had its `$` tokens stripped | a later 1.1.x / 1.0.x |
| *install_skill_packages.ps1 ... is not digitally signed. You cannot run this script on the current system* (often arriving as a `#< CLIXML` blob), once per installed plugin | a Group Policy execution policy on a managed PC overrides `-ExecutionPolicy Bypass`, so the hook's unsigned `.ps1` cannot run; nothing is pip-installed and the MCP entry is never repaired | neqsim 1.1.7 / community 1.0.5 / enterprise 1.0.8 |

On an older plugin, do the hook's work by hand (`pip` and a `.py` are not
covered by the execution policy):
`<python-executable> "<plugin folder>\scripts\install_skill_packages.py"` with
`PLUGIN_ROOT` set to that folder, for each installed plugin.

## 1. Ask for the three paths (skip any the user already has)

The source install scripts (`install.ps1`, `install.cmd`, and `install.sh`)
prompt in this order: base folder, tasks folder, then docs folder. They propose
`%USERPROFILE%\neqsim-agentic-ai` on Windows or `$HOME/neqsim-agentic-ai` on
macOS/Linux, followed by `tasks` and `docs` under the selected base. Pressing
Enter accepts the displayed proposal. On first use with conventional defaults
this initializes the folders. In an existing setup, accepting the current paths
preserves their settings and any additional search roots. In a
non-interactive shell the installer skips these prompts and does not change
folder settings.

For interactive setup, run `neqsim setup-migration` **before the first folder
change**. Keep its JSON values for `tasks` and `documents` for this setup
session. A null value means there is no previous fixed root to migrate.

Read `neqsim folder-status` and `neqsim --show-report-template` first.
Show the effective base, new-task destination and document root with each
reported source. Show the existing search/index roots separately. A saved
`task_root` is a single destination; `task_roots` lists search locations and
its first entry is the creation fallback when the singular setting is absent.

If these settings already serve the request, keep them and continue directly
to verification. In particular, an unsaved home default alongside saved roots
elsewhere is a valid setup. Never ask “use the default base or keep settings?”
A request to keep or accept the current paths entails no setting command.

For a requested change to the base, run `neqsim folder-status --base "PATH"`.
Show `preview.clears` (including additional search roots), the resulting
effective paths with their sources, and which paths change. Environment
overrides can mask the change. If only persistence changes, say so. Confirm
the specific change once before `neqsim --set-base-folder "PATH"`; skip the
write and confirmation when `settings_changed` is false. The explicit setter
creates the base's children and removes saved task/document overrides.

For a requested individual override, show its current value/source and confirm
the new value before using `--set-task-root`, `--set-document-root` or
`--set-report-template`. A task root of `cwd` follows the terminal's folder.
Only offer to reset a setting when the user intends to restore inheritance.

If the user wants to open a fixed folder after a change, include the option
in the confirmed setting command. Use the relevant `--set-base-folder` / `--set-task-root` /
`--set-document-root` command with
`--explorer` appended (add `--vscode` too if the user also wants it added to the
VS Code workspace — both flags combine freely, e.g.
`neqsim --set-document-root "PATH" --vscode --explorer`). Without `--explorer`
the command still prints how to open the folder by hand.

Quote paths with spaces. Do not guess or persist a path the user did not give;
`--reset-task-root` and `--reset-document-root` restore the corresponding
next applicable source (including the first saved `task_roots` entry), while `--reset-report-template` removes only the saved
template. `--reset-base-folder` clears the saved base and both root overrides.
Per-session overrides are the environment variables `NEQSIM_TASK_ROOT`,
`NEQSIM_DOCUMENT_ROOT`, and `NEQSIM_REPORT_TEMPLATE`.

After **all** folder choices have been saved, preview the actual changes with
`neqsim setup-migration --previous-tasks "OLD_TASKS" --previous-documents "OLD_DOCS"`.
Use the original snapshot, omit each null option, and skip this step if both
were null. For each proposed move, show its old and new paths and ask separately
whether to move its contents. Accept only an explicit yes. If at least one move
is approved, repeat the preview command with `--move-tasks-to "NEW_TASKS"`
and/or `--move-documents-to "NEW_DOCS"` for the approved destinations only.
Report skipped entries, errors and both locations for incomplete moves. An
existing destination entry is kept in place. Reconfiguration can finish even
if the user leaves all files at their old locations.

## 2. Configure Java only with consent

The SessionStart hook and `neqsim doctor` use the shared standalone-JDK
discovery. It validates that `bin/java` and `bin/javac` both run and report the
same Java 21+ version. It searches supported vendor installation metadata and
standard install locations, including Windows registry entries, but never uses
the VS Code Java extension's bundled runtime.

When `JAVA_HOME` is unset, run `neqsim java` to list every validated candidate
and its discovery source. Show the selected JDK and why it was chosen, then ask
before saving anything. Only after an explicit yes, run
`neqsim java --set-user-home "<selected JDK home>"`. This writes only the
current user's JAVA_HOME (Windows user environment registry or the active
login-shell profile); it never changes PATH or machine-level configuration.
The command refuses to overwrite an existing process or user-level value.
After a successful save, tell the user to fully restart VS Code/Copilot because
a SessionStart child cannot change the parent process environment.

If no suitable JDK is found, say so and provide installation or user-supplied
path guidance. If JAVA_HOME already exists but is invalid, report it and do not
offer a replacement command until the user corrects or unsets that value.
`--check` remains read-only and must not run the configure command.

## 3. Verify

Run `neqsim doctor` and relay the result. For an Agent Plugins installation, check the
configuration consumed by the active host. When the host is known, pass
`--host copilot-cli`, `--host vscode` (plugin manifest), or
`--host vscode-legacy` (user registration). For a custom install, Insiders,
remote editor, or multiple profiles/snapshots, pass the active
`--mcp-config "PATH"`. "Verified" describes the inspected declaration.
Check the host's active MCP tools separately to establish live activation.
Doctor detects its installation mode:

- **workspace** (source checkout): Java, Maven, built JAR, Python `neqsim`,
  agents/skills files, base/task/document roots, template, git.
- **toolkit** (pip / plugin, no checkout): Java (>= 8 for NeqSim, **>= 21 for
  the MCP server**), the packaged NeqSim JAR starts and flashes, MCP server jar
  cache, `neqsim` CLI, base/task/document roots, template.

Both modes report whether `uv` runs. It is optional, so missing or unusable
`uv` is a warning, not a health-check failure. When available, `uv venv <path>`
can create an isolated environment for the CLI and skill packages; the normal
doctor check does not create environments or install packages.

On Windows, an explicitly requested `neqsim doctor --repair-python` prepares
a new environment under the resolved NeqSim base, installs and verifies the
selected core plugin and any co-located skill plugins, and asks before saving
the user-level `NEQSIM_PYTHON`. Use `--plugin-root PATH` when the plugin is ambiguous. It
does not move the old environment or alter security settings. On a write failure,
use `--repair-base PATH` with an approved writable folder or seek IT assistance;
this option does not change task/document settings. This repair is never
part of `/neqsim-setup --check` or a normal `neqsim doctor`.

Report the pass count and the `[!!]` and `[??]` lines with their fix hints. If
`--verbose` was supplied or the user needs more setup context, run
`neqsim doctor --verbose`; it shows the selected
Python interpreter, saved setup settings, installed setup profiles, and an
allowlist of setup/plugin environment variables. It does not dump the full
environment. The output may contain local paths, so review it before sharing.
Typical fixes:

| Symptom | Fix |
|---|---|
| No standalone JDK 21+ | install a JDK 21+ (`winget install EclipseAdoptium.Temurin.21.JDK`) or unpack a JDK into the user profile; NeqSim itself runs on 8+ but the MCP server needs a working JDK 21+ |
| `JAVA_HOME` is invalid | correct or remove the existing setting yourself; setup and startup discovery never replace an existing value |
| MCP output contains a literal `${PLUGIN_ROOT}` in the Java class name | Check the active host and version. Legacy VS Code needs an absolute launcher in its user/profile `mcp.json`. For plugin-capable VS Code or Copilot CLI inspect the enabled plugin and its declared launcher. Restart that host after correcting its registration. |
| *Registered server java* FAIL | Check the Java command from the configuration doctor identified. The legacy user entry can pin an absolute JDK. For a plugin manifest using bare `java`, check the host process PATH. Use `neqsim java` to identify a JDK and restart the host after correcting its environment. A standalone `--prefetch` checks the runtime separately. |
| no packaged JAR | `<python-executable> -m pip install neqsim` or set `NEQSIM_JAR` |
| `NeqSimSourceMismatchError` from `neqsim_init` | For multiple distinct NeqSim JARs, keep one provider. For a missing class, wrong source or changed JAR, check the classpath and start a fresh kernel with `neqsim_init` first. For an unknown source, use a class loader that exposes a local file or JAR resource. The [Jupyter guide](../../../docs/development/jupyter_development_workflow.md#the-namespace-object) explains the paths and when a startup digest is available. |
| `NeqSimStaleClassesError` from `neqsim_init` | `neqsim-process/target/classes` or `neqsim-thermo/target/classes` (or the JAR) was rebuilt after the running JVM started, so it still runs the old classes. Restart Python/the kernel, or call `neqsim_init(recompile=True)` in a notebook |
| `neqsim` on PATH may come from another interpreter | use `neqsim doctor --fix-cli` and copy its session-only PowerShell or POSIX function; it selects `NEQSIM_PYTHON` when set. A user-site Scripts folder can also belong to the same interpreter |
| packaged JAR is outdated | explicitly run `<python> -m neqsim_cli doctor --update-neqsim` for the intended interpreter; it upgrades the Python package and verifies the JAR, but does not replace `NEQSIM_JAR` or repair Python |
| task root not writable | choose another folder with `--set-task-root` or `--set-base-folder` |

## 4. Confirm

Finish with a three-line summary: base folder, task root, document root, report
template (or "built-in"), and the
`doctor` pass count. Optionally list the document root's contents with
`neqsim documents` so the user sees what agents will be able to find.
