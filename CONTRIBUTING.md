# Contributing

Please follow the project's [Code of Conduct](CODE_OF_CONDUCT.md) in all project interactions.

## Your first contribution

You can open an issue, submit a pull request from a fork, or leave review feedback without a
repository invitation.

- **Report a bug.** Search for an existing issue before opening one. Include your NeqSim version,
  the smallest example that reproduces the problem, and what you expected to happen. For a
  calculation discrepancy, include the inputs, units, and any reference results you can share.
  [NeqSim issues](https://github.com/equinor/neqsim/issues)
- **Submit a fix.** Small bug fixes, documentation corrections, and focused tests can go straight
  to a pull request. Fork the repository, create a branch for your change, and open a pull request
  from that branch targeting `equinor/neqsim:master`. Describe what changed, link any related issue,
  and list the checks you ran.
  [GitHub's guide to contributing from a fork](https://docs.github.com/en/get-started/exploring-projects-on-github/contributing-to-a-project)
- **Review a proposed fix.** Open the pull request and select **Files changed** to leave comments on
  the relevant lines. If you start a review, submit it with **Comment** to share your feedback.
  If you reported the issue, try your original example with the proposed fix and share the result.
  [GitHub's guide to reviewing a pull request](https://docs.github.com/en/pull-requests/get-started/reviewing-pull-requests-quickstart)

Start a discussion in an issue before changing a public API, introducing or substantially changing
an engineering model, or making a change that spans several subsystems. For a major design change,
see the [NeqSim Request for Comments process](docs/development/rfc-process.md).

## Getting Started

**New contributor?** Set up your environment with the onboarding wizard:

```bash
./install.ps1              # Windows one-time setup (macOS/Linux: ./install.sh)
neqsim onboard             # interactive setup — Java, Maven, build, Python, agents
neqsim onboard --check     # non-interactive diagnostic
neqsim doctor              # detailed environment health check
```

> The `install` script finds a working Python and runs `python -m pip` for you,
> so it works even when `pip`/`python` are not on PATH. To install manually,
> use `uv sync --project devtools` (not bare `pip`).

> **`neqsim` not found?** Your Python Scripts directory may not be on PATH.
> See [devtools/README.md](devtools/README.md#troubleshooting-neqsim-not-found) for fix instructions.

## Contributing skills and agents

Skills document reusable methods, API patterns, and troubleshooting guidance.
Agents select skills and coordinate a class of tasks. For catalog discovery,
installation, and tool exports, see the [Skills and Agents Guide](docs/integration/skills_guide.md).

### Where new work belongs

Choose the repository based on what the contribution implements and who can
access its inputs. Use the [Where Does This Go? placement guide](https://github.com/equinor/neqsim-community-skills/blob/main/docs/where-does-this-go.md)
for the full decision tree.

| Home | What belongs there |
| --- | --- |
| **Core** ([`equinor/neqsim`](https://github.com/equinor/neqsim)) | Validated NeqSim Java engineering functionality with JUnit tests, and the co-located skills or agents that directly use those APIs. Update the guidance in the same PR when the API changes. |
| **Community** ([`equinor/neqsim-community-skills`](https://github.com/equinor/neqsim-community-skills) / [`equinor/neqsim-community-agents`](https://github.com/equinor/neqsim-community-agents)) | Public screening methods, Python helpers, file readers, adapters, report helpers, and agents that compose existing capabilities. |
| **Enterprise** ([skills repository setup](docs/integration/enterprise_agent_skill_repos.md#step-1-create-the-enterprise-skills-repository) / [agents repository setup](docs/integration/enterprise_agent_skill_repos.md#step-2-create-the-enterprise-agents-repository)) | Private, company-specific repositories for policy, internal tools and integrations, and data approved for sharing within the company. A company TEG sizing procedure or plant historian integration belongs here when approved for internal reuse. |
| **Private or local workspace** | Personal workflows or restricted project and facility material that cannot be shared in the enterprise repositories. |

Enterprise workflows can build on core and community capabilities. Public
workflows must work with public or synthetic inputs and public dependencies.
Maintain each skill or agent in its owning repository.

### Authoring and review

Check for an existing skill or agent before adding one. Extend an existing
entry when it covers the same task. Put reusable methods in skills or the
engine, and add an agent when users need a distinct task entry point.

- **Core skills:** `neqsim new-skill "name"` scaffolds a core `SKILL.md`. Use a
  kebab-case `name` that matches the directory and write a `description` that
  tells agents when to load it. Document verified patterns and common mistakes.
  Add the skill to the [core skill index](.github/skills/README.md#skill-index)
  and reference it from the agents that use it.
- **Core agents:** Use a kebab-case filename and include `name` and `description`
  in the YAML frontmatter. Use `argument-hint` for the user-facing input hint
  and `required_skills` for the skill dependencies (`[]` when there are none).
  Add the agent to the [core agent index](.github/agents/README.md#available-agents).
- **Shared instructions:** Discuss changes in a GitHub issue first. Keep
  [AGENTS.md](AGENTS.md) focused on repository-wide rules and verify changes in
  the tools that load it.

Verify API references and run code examples against the target NeqSim version.
Update `last_verified` when rechecking the guidance. Label screening methods
and support engineering validation claims with independent benchmark evidence
for the cases tested. The [capability discovery guide](docs/development/AGENT_CAPABILITY_DISCOVERY.md#distinguish-evidence-levels)
explains the evidence levels, and the [skills and agents lint workflow](.github/workflows/ai-skills-and-agents-lint.yml)
checks frontmatter, skill dependencies, NeqSim class references, and the core
plugin build.

Keep each PR focused and record what you tested. See
[AI-assisted contributions](#ai-assisted-contributions-welcome) and
[Governance](GOVERNANCE.md) for disclosure and review requirements.

## GitHub Actions Workflows

See the [workflow catalog and naming rules](.github/WORKFLOWS.md) before adding or
renaming a workflow. Keep executable YAML directly in `.github/workflows/`; use
category filename prefixes rather than subdirectories. Rename-dependent path
filters, dispatch commands, badges, and contract tests must be updated together.

## Code Formatting (Spotless)

Java code formatting is enforced by [Spotless](https://github.com/diffplug/spotless). **CI runs a
check-only gate** — the `Pre-commit checks` workflow verifies formatting on every pull request but
**never modifies your code or pushes commits**. Formatting is the contributor's responsibility.

If the gate fails, your PR shows a `spotless:check` violation. To fix it, run the formatter
locally and commit the result.

### Make the formatting check pass

Run these from the repository root (use `./mvnw` on Linux/macOS, `mvnw.cmd` on Windows):

```bash
./mvnw spotless:apply     # auto-format all Java files (fixes violations)
./mvnw spotless:check      # verify formatting — must exit 0 before pushing
```

After editing Java, run `spotless:apply` and commit the formatted changes before opening or
updating a pull request:

```bash
./mvnw spotless:apply
git add -A
git commit -m "Apply Spotless formatting"
```

### Optional: automate it with pre-commit hooks

To format and check Java on every commit (and verify formatting on push), install the local
[pre-commit](https://pre-commit.com/) hooks from `.pre-commit-config.yaml`:

- `pre-commit` stage: `spotless:apply` (auto-format Java files on commit)
- `pre-commit` stage: `pmd-unused-locals` (check both Java source sets when committing Java changes)
- `pre-push` stage: `spotless:check` (verify formatting before push)

```bash
uv tool install pre-commit
pre-commit install --hook-type pre-commit --hook-type pre-push
```

Run the hooks manually across the whole repository:

```bash
pre-commit run --all-files
```

> The Python hooks require `uv` and use the `devtools` project and its lockfile. The Java hooks
> use the Maven wrapper and a local JDK (JDK 21 or newer for the modern build). The PMD hook runs
> `pmd:check` with one rule, without compiling Java or running tests. The Java hooks are
> **not** run by pre-commit.ci, which has no JVM —
> formatting is checked by the `Pre-commit checks` GitHub Action instead.

The `uv` hooks use [a shared launcher](.github/hooks/run_uv.sh) because GUI Git clients
may not inherit your terminal's PATH. It checks PATH first, then the user's
`.local/bin` and `.cargo/bin` (including Windows `uv.exe`), and standard Homebrew
locations on macOS. It does not install tools or load shell startup files. For
other installation locations, add the directory to the PATH inherited by your
Git client and restart that client. Existing hooks need no reinstallation.

## Pull Request Process

1. Ensure any install or build dependencies are removed before the end of the layer when doing a
   build.
2. Update the README.md with details of changes to the interface, this includes new environment
   variables, exposed ports, useful file locations and container parameters.
3. For a proposed NeqSim core release, use [SemVer](https://semver.org/) and the
   [version-bump decision guidance](.github/skills/neqsim-version-bump-decision/SKILL.md).
   Consider all changes since the relevant published release: compatible fixes can warrant a
   patch; backward-compatible additions warrant a minor. Breaking or unverified compatibility
   requires manual review. Update release-facing examples and the README when preparing a release,
   not merely because a routine PR was opened.
4. You may merge the Pull Request in once you have the sign-off of two other developers, or if you
   do not have permission to do that, you may request the second reviewer to merge it for you.

Repository ownership, independent domain-review requirements, and major-design decisions are governed by
[`GOVERNANCE.md`](GOVERNANCE.md), [`MAINTAINERS.md`](MAINTAINERS.md), and
[the NeqSim Request for Comments process](docs/development/rfc-process.md). Public contracts follow the
[API and schema lifecycle policy](docs/development/api-lifecycle.md).

## AI-Assisted Contributions Welcome

NeqSim embraces AI-assisted development. PRs generated with the help of AI coding agents
(GitHub Copilot, Claude Code, Cursor, Windsurf, Codex, etc.) are first-class contributions.

**When submitting an AI-assisted PR:**

1. **Note testing level** — state whether tests were run locally (`mvnw test`),
   which specific tests passed, and whether static analysis was checked.
2. **Confirm understanding** — briefly confirm you understand what the code does
   and why the change is appropriate, even if AI generated the initial draft.
3. **Include prompts (optional)** — if you used a specific prompt or agent workflow
   that produced the result, sharing it helps reviewers and future contributors.

**What makes a great AI-assisted PR:**

- A focused change (one issue/topic per PR, same as any contribution)
- Java code compatible with the supported Java 17 core target and Java 21 MCP target
- Passing tests (`mvnw.cmd test` on Windows, `./mvnw test` on Linux/Mac)
- Physical/engineering correctness verified (not just "compiles and runs")

**Skill and agent contributions are especially welcome.** You don't need to write Java
to contribute — domain experts can submit:

- **Skills** (`.github/skills/*/SKILL.md`) — domain workflows, best practices, code patterns
- **Agents** (`.github/agents/*.agent.md`) — specialist agent definitions
- **Notebooks** (`examples/notebooks/`) — validated simulation examples
- **Community skills** — host in your own repo, one command to publish:

```bash
neqsim new-skill "skill-name"                          # scaffold a core skill
neqsim skill publish user/neqsim-my-skill              # publish a community skill
```

See the [Skills Guide](docs/integration/skills_guide.md) for the full walkthrough
(core, community, and private skills), [.github/skills/README.md](.github/skills/README.md)
for the quick contribution guide, and [community-skills.yaml](community-skills.yaml) for the community catalog.

## Style guideline

This project uses Google Java style formatting rules.

### Machine-readable numbers

Use `String.format(Locale.ROOT, ...)` or `DecimalFormatSymbols.getInstance(Locale.ROOT)` when a program
will read the formatted numbers. Prefer Gson for JSON. Test file formats under a comma-decimal locale such
as `nb-NO`, isolate tests that change the JVM format locale, and restore its previous value after each test.

### Visual Studio Code

The checked-in `.vscode/settings.json` already configures the Red Hat Java and Checkstyle
extensions for this repository. Its Java section deliberately disables format-on-save because the
extension's bundled Eclipse formatter can produce output that differs from the Eclipse 4.35 engine
pinned by Spotless. Organize-imports on save remains enabled.

The relevant settings are:

```jsonc
"java.configuration.updateBuildConfiguration": "automatic",
"[java]": {
  "editor.codeActionsOnSave": {
    "source.organizeImports": "explicit"
  },
  "editor.defaultFormatter": "redhat.java",
  "editor.formatOnSave": false,
  "editor.tabSize": 2,
  "editor.insertSpaces": true,
  "editor.detectIndentation": false
},
"java.format.settings.url": "${workspaceFolder}/.config/neqsim_formatter.xml",
"java.format.settings.profile": "neqsim_formatter",
"java.checkstyle.version": "14.5.0",
"java.checkstyle.configuration": "${workspaceFolder}/.config/checkstyle_neqsim.xml"
```

Code Health runs on JDK 21. Keep the Checkstyle version in this example,
`neqsim-process/pom.xml` and `.vscode/settings.json` aligned. Checkstyle 13 and later
[require Java 21](https://checkstyle.org/#JRE_and_JDK). Before upgrading, run
`./mvnw -B -ntp -Pcode-health-source -pl :neqsim-process validate checkstyle:check pmd:check`
on JDK 21 or newer.

Use `./mvnw spotless:apply` (Windows: `mvnw.cmd spotless:apply`) as the formatting
authority, then run `spotless:check` before pushing. Do not re-enable Java format-on-save as a
substitute for the repository formatter.

### Eclipse

Import the repository as an existing Maven project. For editor assistance, import
`.config/neqsim_formatter.xml` under **Window → Preferences → Java → Code Style → Formatter**.
The IDE profile is a convenience only: Spotless pins the formatter engine and remains the
authoritative formatter, so run `spotless:apply` and `spotless:check` before pushing.

## Static analysis

Run the [Code Health Maven commands](docs/development/CODE_HEALTH.md#run-the-checks)
before submitting a pull request. CI uses the same native Checkstyle, PMD and
SpotBugs goals for blocking rules and uploads broader reports for review.

## Project structure and package layout

Most contributions will need to add production code, automated tests, and possibly supporting resources. The high-level layout is:

* **Production code:** place Java sources under `neqsim-process/src/main/java` following the existing package hierarchy (for example, `neqsim.thermo` or `neqsim.process`). Each directory boundary should map cleanly to a cohesive module (e.g., `thermo`, `physicalproperties`, `process`).
* **Automated tests:** place JUnit tests under `neqsim-process/src/test/java`, mirroring the package of the code under test. Keep small test fixtures in `neqsim-process/src/test/resources` alongside the relevant package path when possible.
* **Shared resources:** non-test resources that ship with the library belong in `neqsim-process/src/main/resources`. Larger sample data or notebooks should go to `data/`, `examples/`, or `notebooks/` depending on audience and usage.

### Package naming and boundaries

* Use the `neqsim` root, followed by the functional area. For example: `neqsim.thermo` for thermodynamics routines, `neqsim.process` for unit operations and flowsheets, and `neqsim.physicalproperties` for transport properties.
* Use `neqsim.chemicalreactions` for reaction equilibrium and kinetics and `neqsim.statistics.parameterfitting` for parameter estimation. Extend the closest existing package when adding related functionality.
* Keep utilities that are reused across modules in clearly named subpackages such as `neqsim.util.*` so that domain packages remain focused.
* Examples, demos, and notebooks should stay out of the production package tree. Use `examples/` for runnable samples and `notebooks/` for exploratory work.

For a concise overview of where to place new files, see [docs/development/contributing-structure.md](docs/development/contributing-structure.md).
