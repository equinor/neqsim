---
name: neqsim-setup
description: "Configure and verify the NeqSim task environment: shared base folder, task/document roots, Word report template, and health of Java, the NeqSim JAR, the MCP server and the neqsim CLI. USE WHEN: a user runs /neqsim-setup, asks to set or show the task/document folder, work path or report template, asks 'is my NeqSim setup working', does first-time setup after installing the plugin, or @solve-task cannot resolve a task root. Settings live in <user-home>/.neqsim/task_defaults.json."
last_verified: "2026-12-08"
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

For `--check`, run the CLI discovery in section 0, the four `--show-*`
commands in section 1, and the doctor in section 2. Skip the questions and all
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

An installed setup profile may supply task and document roots; otherwise new
tasks go to `<user-home>/neqsim-agentic-ai/tasks` and the document root is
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
that basis. Ask the user to run the same command directly in a PowerShell
terminal and report its output and, immediately after a native command,
`$LASTEXITCODE`. Diagnose the host wrapper separately; do not change the
machine's language or execution policy. The same signature is tracked in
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
Enter explicitly accepts and saves each displayed proposal. In a
non-interactive shell the installer skips these prompts and does not change
folder settings.

For interactive setup, run `neqsim setup-migration` **before the first folder
change**. Keep its JSON values for `tasks` and `documents` for this setup
session. A null value means there is no previous fixed root to migrate.

Show the current values first:

```
neqsim --show-base-folder
neqsim --show-task-root
neqsim --show-document-root
neqsim --show-report-template
```

Then ask, one question each, showing the actual path returned by the
corresponding `--show-*` command as the prefilled default. When unset, these
commands present the defaults above; existing environment or
saved overrides take precedence and must not be replaced without confirmation.
If the user accepts the displayed value, keep it; do not persist a new override
just to accept the system default.

| Setting | Question | Command |
|---|---|---|
| Shared base folder | "Use the default `<user-home>/neqsim-agentic-ai` or choose a different parent folder for task and source-document data?" | `neqsim --set-base-folder "PATH"` |
| Task root override | "Where should new task folders be created? The displayed path is the default; `cwd` means the terminal's folder." | `neqsim --set-task-root "PATH"` |
| Document root override | "Which folder holds your standards, TRs, datasheets and drawings? The displayed path is the default; agents search it and all subfolders." | `neqsim --set-document-root "PATH"` |
| Report template | "Which `.docx`/`.dotx` template should Word reports use? Leave empty for built-in styling." | `neqsim --set-report-template "PATH"` |

The default base is derived from the home folder and is not saved. Do not run
`--set-base-folder` when the user accepts that default. If they choose a base,
setting it creates `tasks/` and `docs/` and clears any saved task/document-root
overrides. `--reset-base-folder` clears the saved base and both overrides while
preserving report-template settings; existing folders are never moved or deleted.

After setting the base, task root, or document root (skip for `cwd`, which has no
single folder to reveal), ask: "Open this folder in File Explorer now?" and, if
yes, re-run the same `--set-base-folder` / `--set-task-root` /
`--set-document-root` command with
`--explorer` appended (add `--vscode` too if the user also wants it added to the
VS Code workspace — both flags combine freely, e.g.
`neqsim --set-document-root "PATH" --vscode --explorer`). Without `--explorer`
the command still prints how to open the folder by hand.

Quote paths with spaces. Do not guess or persist a path the user did not give;
`--reset-task-root` and `--reset-document-root` restore the corresponding
base-folder defaults, while `--reset-report-template` removes only the saved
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

Run `neqsim doctor` and relay the result. It detects its own mode:

- **workspace** (source checkout): Java, Maven, built JAR, Python `neqsim`,
  agents/skills files, base/task/document roots, template, git.
- **toolkit** (pip / plugin, no checkout): Java (>= 8 for NeqSim, **>= 21 for
  the MCP server**), the packaged NeqSim JAR starts and flashes, MCP server jar
  cache, `neqsim` CLI, base/task/document roots, template.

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
| MCP output shows *Could not find or load main class `${PLUGIN_ROOT}`.servers.NeqsimMcpLauncher.java*, exit code 1 | expected: VS Code does not expand `${PLUGIN_ROOT}` in an Agent Plugins `mcp.json` (microsoft/vscode#336882), so the plugin's own `neqsim` server entry always errors. Do **not** blame Java and do not edit the plugin's `mcp.json`. The working entry is an absolute one in the **VS Code user** `mcp.json` (`%APPDATA%\Code\User\mcp.json`), which the SessionStart hook writes; if it is missing the hook never ran — see §0. Manual equivalent: `"servers": { "neqsim": { "type": "stdio", "command": "java", "args": ["<plugin folder>/servers/NeqsimMcpLauncher.java"] } }`, then open a new chat |
| *Registered server java* FAIL, or no `neqsim_*` tools and `<user-home>/.neqsim/mcp-server/` missing | the server may use an old Java or a runtime without a compiler on PATH. The hook pins a validated JDK in the legacy user entry; when that registration is skipped (VS Code 1.141+ or `NEQSIM_SKIP_USER_MCP`), merge the server entry printed by the hook into the VS Code user `mcp.json`, using its absolute JDK executable and launcher path. `JAVA_HOME` alone does not change PATH. Run `neqsim java` for a full search if startup discovery times out. Prove the fix without VS Code: `"<jdk21+>/bin/java" "<plugin>/servers/NeqsimMcpLauncher.java" --prefetch` (exit 0 = OK). MCP tools bind at chat-session start: after any fix open a **new chat** or Reload Window |
| no packaged JAR | `<python-executable> -m pip install neqsim` or set `NEQSIM_JAR` |
| `NeqSimSourceMismatchError` from `neqsim_init` | For multiple distinct NeqSim JARs, keep one provider. For a missing class, wrong source or changed JAR, check the classpath and start a fresh kernel with `neqsim_init` first. For an unknown source, use a class loader that exposes a local file or JAR resource. The [Jupyter guide](../../../docs/development/jupyter_development_workflow.md#the-namespace-object) explains the paths and when a startup digest is available. |
| `NeqSimStaleClassesError` from `neqsim_init` | `target/classes` (or the JAR) was rebuilt after the running JVM started, so it still runs the old classes. Restart Python/the kernel, or call `neqsim_init(recompile=True)` in a notebook |
| `neqsim` on PATH comes from another interpreter | copy the absolute interpreter command printed by doctor (PowerShell on Windows) |
| task root not writable | choose another folder with `--set-task-root` or `--set-base-folder` |

## 4. Confirm

Finish with a three-line summary: base folder, task root, document root, report
template (or "built-in"), and the
`doctor` pass count. Optionally list the document root's contents with
`neqsim documents` so the user sees what agents will be able to find.
