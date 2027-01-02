---
title: Building NeqSim
description: Complete build reference for NeqSim - Maven commands, POM files explained, troubleshooting, and IDE setup
---

# Building NeqSim

Complete reference for building, testing, and packaging NeqSim.

Run Maven with JDK 21 or newer. The published library runs on Java 17 or newer;
the MCP server requires Java 21 or newer. Check which JDK Maven is using with
`./mvnw -version` (Windows: `.\mvnw.cmd -version`).

---

## Quick Commands

### Windows (PowerShell)
```powershell
# Full build with tests
.\mvnw.cmd clean install

# Tests only
.\mvnw.cmd test

# Package JAR (skip tests)
.\mvnw.cmd package -DskipTests

# Static analysis
.\mvnw.cmd validate checkstyle:check spotbugs:check pmd:check
```

### Linux/Mac (Bash)
```bash
# Full build with tests
./mvnw clean install

# Tests only
./mvnw test

# Package JAR (skip tests)
./mvnw package -DskipTests

# Static analysis
./mvnw validate checkstyle:check spotbugs:check pmd:check
```

---

## Maven Wrapper

NeqSim uses **Maven Wrapper** (`mvnw`/`mvnw.cmd`) for consistent builds across environments.

### Advantages
- ✅ No need to install Maven separately
- ✅ Guaranteed Maven version (defined in `.mvn/wrapper/maven-wrapper.properties`)
- ✅ Uses your configured JDK. Use JDK 21+ for development and CI; the published
  core library runs on Java 17+.
- ✅ Same build behavior in CI and local development

### Using the Wrapper
```powershell
# Windows
.\mvnw.cmd <maven-command>

# Linux/Mac
./mvnw <maven-command>
```

The wrapper auto-downloads the correct Maven version on first run (~5 MB, one-time).

---

## POM Files Explained

### Reactor modules

Start Maven from the repository root for a normal library build. By default,
the root POM builds process and distribution together. Add `-Pserver` to include
the MCP server in that build.

| POM | Artifact | What it does |
|-----|----------|--------------|
| [Root](../../pom.xml) | `neqsim-parent` | Selects the reactor modules and supplies shared settings to process and distribution. It is a parent POM, not a JAR. |
| [Process](../../neqsim-process/pom.xml) | `neqsim-process` | Compiles and tests the core Java library: thermodynamics, PVT, fluid mechanics, process equipment and the flowsheet solver. |
| [Distribution](../../neqsim-distribution/pom.xml) | `neqsim` | Produces the Maven Central `neqsim` artifact and a separate standalone, dependency-bundled shaded JAR for GitHub Releases. Neither includes the MCP server. |
| [MCP server](../../neqsim-mcp-server/pom.xml) | `neqsim-mcp-server` | Builds the Quarkus server, MCP runners and catalogs. It depends on `neqsim-process` but does not inherit from the root POM, even when included via `-Pserver`. To build it separately, use `-f neqsim-mcp-server/pom.xml` with a matching process artifact available to Maven. |

The root POM sets `maven.compiler.release=17`, inherited by process and
distribution. The MCP server POM sets `maven.compiler.release=21` independently.
The release setting controls Java syntax, class-file version and standard-library
APIs. It does not select the JDK that runs Maven or recompile dependencies.

### Tooling and generated POMs

- The [SpotBugs rules POM](../../devtools/spotbugs-neqsim-rules/pom.xml) builds
  custom analysis rules. It is not part of the library distribution.
- The [MCP PMD hook POM](../../.config/pmd-mcp-hook.xml) runs the pre-commit
  source check without building the server. Its `targetJdk` matches the MCP
  compilation release; it is a parser setting, not a compiler target.
- Maven generates `dependency-reduced-pom.xml` when shading the distribution
  and `.flattened-*-pom.xml` files for publication. Edit the source POMs, not
  these generated files.

Spotless keeps a separate index per artifact in each module's build directory. A
clean build removes these indexes.

The release profile is configured in the root POM so the parent and library
artifacts are signed and staged together. Its parent output uses `target-parent/`;
the distribution module copies both JARs to the root `target/` directory.
Maven Central publishes the distribution's main artifact,
`com.equinor.neqsim:neqsim:<version>` (`neqsim-<version>.jar`). The Maven Shade
Plugin embeds only the compiled `neqsim-process` classes and resources, keeping
the JAR thin: Maven resolves third-party runtime dependencies from the published
POM. The separate `neqsim-<version>-shaded.jar` bundles those dependencies for
standalone use and is distributed through GitHub Releases, not Maven Central.
The Central artifact is staged with process-only source and Javadoc archives.
Before publishing to Central, the release workflow rehearses the signed reactor
bundle without upload and checks its coordinates, contents, checksums and
signatures. This local rehearsal does not establish Central's remote acceptance.
The selected tag must match the core and MCP POM versions for a combined release.
The core container is published only when its release tag matches the core
revision. Prereleases do not replace stable `latest` tags; a manually dispatched
MCP image publishes its versioned tag only because it lacks release status.

`neqsim.util.validation` is a split package: `ValidationResult` stays in process because every
`validateSetup()` returns it; the facade classes are packaged with the MCP server.
The MCP server builds its runner implementation together with the Quarkus server.
Standalone Java 17 users should use `target/neqsim-<version>-shaded.jar`; the main
`neqsim` JAR requires its Maven dependencies on the runtime classpath.

The MCP server directly depends on `neqsim-process`; its executable server package
embeds the process and runner classes from the same reactor revision. The core
distribution remains independent of the MCP server.

`neqsim.process.util.monitor.FluidResponse` has been removed. Migrate imports to
`neqsim.thermo.util.readwrite.FluidResponse` and recompile clients: the types of
`FlashResult.getFluidResponse()` and `ThreePhaseSeparatorResponse` fluid fields
have changed. Their JSON structure remains unchanged.
`neqsim.process.util.monitor.Value` has also been removed; process response maps
now contain `neqsim.thermo.util.readwrite.Value`. Migrate imports and recompile
clients, including clients that read values from response maps. The monitor
`FluidComponentResponse` has also been removed; migrate imports to
`neqsim.thermo.util.readwrite.FluidComponentResponse` and recompile callers.

### Layering rules (ArchUnit)

`neqsim-process/src/test/java/neqsim/ArchitectureLayeringTest.java` encodes the dependency direction the
planned further split of `neqsim-process` relies on (thermo incl. standards -> fluidmechanics ->
pvtsimulation -> process equipment and flowsheet -> peripheral process packages such as
`safety`, `fielddevelopment`, `ml`, `costestimation`, `optimization`). It runs with the normal
core test suite:

```bash
./mvnw -pl :neqsim-process test -Dtest=ArchitectureLayeringTest -Dsurefire.failIfNoSpecifiedTests=true
```

A failure lists the offending class and target. Fix it by moving the type to the lower layer
or changing the signature with a documented migration. The published `neqsim.process.ml.StateVector` and
`StateVectorProvider` remain core process contracts with an exact-type architecture
exception to preserve their binary names and method descriptors. Only add tracked
exceptions in the test with a written resolution.

The black-oil validator now lives in `neqsim.blackoil`; the old PVT utility remains a
deprecated facade. `BlackOilPVTTable.validateLiveOil()` and
`BlackOilConverter.Result.liveOilValidation` return the new result type and require
callers to recompile. For aqueous scale inventories, pass `stream.getFluid()` to
`ScalePredictionCalculator.aqueousSpeciesMgL` instead of passing the stream.

### Current Version
Check `pom.xml` for the current version:
```xml
<revision>3.5.0</revision>
```

---

## Build Profiles & Options

### Skip Tests
Save time during development by skipping tests:
```bash
./mvnw package -DskipTests
```

### Include excluded test groups

The core module excludes `slow`, `benchmark`, and `documentation` tags by default.
A test that takes longer than 15 seconds is tagged `@Tag("slow")` on the test method,
measured as the per-test time in the Surefire report of the CI fast-test job (for a
parameterized test, the total over its invocations). The other tests of the class stay
in the default suite.
Tests that read Markdown under `docs/` use the `documentation` tag; mixed-purpose
classes tag only those methods so their other tests remain in the default suite.
To run all groups:
```bash
./mvnw test -DexcludedTestGroups=
```

To run only documentation-tagged core tests:
```bash
./mvnw -pl :neqsim-process test -Dgroups=documentation -DexcludedTestGroups=
```

The documentation CI job also runs the audited classes in
`.github/scripts/documentation-junit-tests.txt`, including untagged example tests.

### Clean Build
Remove all generated files and rebuild from scratch:
```bash
./mvnw clean install
```

### Offline Mode
Build without downloading dependencies (requires previous successful build):
```bash
./mvnw -o install
```

---

## Testing

### Run All Tests
```bash
./mvnw test
```

### Run Single Test Class
Select the module that owns the test. The core module has no upstream reactor dependency:
```bash
./mvnw -pl :neqsim-process test -Dtest=SeparatorTest -Dsurefire.failIfNoSpecifiedTests=true
```

### Run Single Test Method
```bash
./mvnw -pl :neqsim-process test -Dtest=SeparatorTest#testSimpleSeparator -Dsurefire.failIfNoSpecifiedTests=true
```

### Run Tests by Package
```bash
./mvnw -pl :neqsim-process test -Dtest='neqsim.thermo.**' -Dsurefire.failIfNoSpecifiedTests=true
```

For MCP tests, install the core dependency first, then run the focused test from the MCP server POM:
```bash
./mvnw -pl :neqsim-process -am install -DskipTests -Dmaven.javadoc.skip=true
./mvnw -f neqsim-mcp-server/pom.xml test -Dtest=FlashRunnerTest -Dsurefire.failIfNoSpecifiedTests=true
```

Core tests run against the Java 17 target. On Windows use `mvnw.cmd` and double
quotes around package patterns. Do not disable missing-test failures globally:
a selector that matches no tests in its owning module must fail.

### Test Output
- **Console**: Test results printed to terminal
- **Reports**: `neqsim-process/target/surefire-reports/` for core tests and
  `neqsim-mcp-server/target/surefire-reports/` for MCP server tests (text and XML)
- **Coverage**: `neqsim-process/target/site/jacoco/` (if jacoco enabled)

---

## Static Analysis

NeqSim uses three static analysis tools:

### Checkstyle (Code Formatting)
```bash
./mvnw validate checkstyle:check
```
Configuration: `.config/checkstyle_neqsim.xml`. `validate` checks the Maven JVM
before the Checkstyle plugin loads; a direct `checkstyle:check` goal does not run
the lifecycle-bound JDK prerequisite.

### SpotBugs (Bug Detection)
```bash
./mvnw spotbugs:check
```
Detects common programming mistakes and potential bugs.

### PMD (Code Quality)
```bash
./mvnw pmd:check
```
Detects code quality issues and bad practices.

### Run All Checks
```bash
./mvnw validate checkstyle:check spotbugs:check pmd:check
```

**Note**: These checks are configured not to fail the build by default, but all contributions should address reported issues.

---

## Packaging

### Create JAR
```bash
./mvnw package
```
Output: `target/neqsim-<version>.jar`

### Create JAR with Dependencies (Fat JAR)
```bash
./mvnw package
```
Output: `target/neqsim-<version>-shaded.jar`

### Install to Local Maven Repository
```bash
./mvnw install
```
Installs the artifact into Maven's configured local repository.

---

## IDE Integration

### Visual Studio Code

#### Required Extensions
- [Language Support for Java (Red Hat)](https://marketplace.visualstudio.com/items?itemName=redhat.java)
- [Checkstyle for Java](https://marketplace.visualstudio.com/items?itemName=shengchen.vscode-checkstyle)

#### Settings
Add to `.vscode/settings.json` (already configured in project):
```json
{
  "java.configuration.updateBuildConfiguration": "interactive",
  "[java]": {
    "editor.defaultFormatter": "redhat.java",
    "editor.formatOnSave": true,
    "editor.tabSize": 2
  },
  "java.format.settings.url": "https://raw.githubusercontent.com/google/styleguide/gh-pages/eclipse-java-google-style.xml",
  "java.checkstyle.configuration": "${workspaceFolder}/.config/checkstyle_neqsim.xml"
}
```

### Eclipse

1. Import as Maven project: **File → Import → Maven → Existing Maven Projects**
2. Install Google style formatter:
   - Download [eclipse-java-google-style.xml](../../.config/eclipse-java-google-style.xml)
   - **Window → Preferences → Java → Code Style → Formatter → Import**

See [CONTRIBUTING.md](../../CONTRIBUTING.md) for detailed IDE setup.

### IntelliJ IDEA

1. Import as Maven project: **File → Open** (select `pom.xml`)
2. Install Google Java Format plugin
3. Configure checkstyle: **Settings → Tools → Checkstyle** → Add `.config/checkstyle_neqsim.xml`

---

## Updating Python Package

For an explicitly requested Python package update, copy the standalone shaded JAR,
not the thin Maven artifact. The standalone JAR does not include agentic APIs:

```powershell
# Windows
.\mvnw.cmd package -DskipTests
Copy-Item target\neqsim-3.5.0-shaded.jar $env:APPDATA\Python\Python312\site-packages\neqsim\lib\ -Force
```

```bash
# Linux/Mac
./mvnw package -DskipTests
cp target/neqsim-3.5.0-shaded.jar $HOME/.local/lib/python3.12/site-packages/neqsim/lib/
```

**Note**: Adjust Python version and path as needed. The runtime loads `lib/*` (flat), so copy the JAR directly into `neqsim/lib/`, not a version-specific subfolder.

---

## Troubleshooting

### Build Fails with "package does not exist"
**Solution**: Clean and recompile:
```bash
./mvnw clean compile
```

### Tests Fail Intermittently
**Possible causes**:
- Some tests are tagged `@Tag("slow")` and may have timing dependencies
- Parallel test execution conflicts

**Solution**: Run tests sequentially:
```bash
./mvnw test -DexcludedTestGroups= -Dmaven.test.parallel=false
```

### Maven Wrapper Fails to Download
**Error**: "Error downloading Maven distribution"

**Solution**: Check network/proxy settings, or manually download:
1. Check Maven version in `.mvn/wrapper/maven-wrapper.properties`
2. Download from https://maven.apache.org/download.cgi
3. Place it in the Maven Wrapper distribution cache configured for this checkout.

### OutOfMemoryError During Build
**Solution**: Increase Maven memory:
```bash
export MAVEN_OPTS="-Xmx2g -XX:MaxPermSize=512m"
./mvnw clean install
```

### JAR Not Updating in Python
**Issue**: Changes not reflected after rebuild

**Solution**: Force copy and restart Python/Jupyter:
```powershell
.\mvnw.cmd package -DskipTests
Copy-Item target\neqsim-3.5.0-shaded.jar <path-to-python-neqsim> -Force
# Restart Jupyter kernel or Python interpreter
```

### Checkstyle/SpotBugs Errors
**Solution**: Fix reported issues or temporarily skip:
```bash
./mvnw install -Dcheckstyle.skip -Dspotbugs.skip
```

**Note**: All contributions should address static analysis issues before merging.

---

## Advanced Build Options

### Generate JavaDoc
```bash
./mvnw javadoc:javadoc
```
Output: `neqsim-process/target/reports/apidocs/index.html`

### Generate Test Coverage Report
```bash
./mvnw clean verify
```
Output: `neqsim-process/target/site/jacoco/index.html`

### Run Specific Build Phase
```bash
./mvnw compile        # Compile only
./mvnw test-compile   # Compile tests
./mvnw verify         # Run integration tests
```

### Multi-Module Builds
Build specific modules only:
```bash
./mvnw package -pl :neqsim -am
```

### Debugging Build Issues
Verbose output:
```bash
./mvnw -X clean install    # Debug mode
./mvnw -e clean install    # Show full error stack traces
```

---

## Continuous Integration

NeqSim uses Azure Pipelines and GitHub Actions for CI/CD.

### CI Checks
On every PR, CI runs:
1. Clean build: `mvn clean install`
2. All tests (including slow tests)
3. Static analysis: checkstyle, spotbugs, pmd
4. Test coverage measurement
5. Security vulnerability scanning

### Test isolation and diagnostics

Devtools routing tests create a temporary synthetic agent catalog and exercise the
real discovery and cue parser. Public CI therefore verifies installed-agent and
plugin discovery, aliases, absent catalogs, and malformed cues without requiring
an optional enterprise installation. The workflow also runs the production guard
and persistent-ledger regression suite.

The Java 21 fast-test matrix uses `fail-fast: false`, so a Windows failure does not
cancel the Ubuntu tests or hide their diagnostics. Routine pull requests and `master`
pushes run Ubuntu only (without JaCoCo); the Windows leg runs daily on the nightly
`schedule` (01:17 UTC), on manual `workflow_dispatch`, and on pull requests carrying
the `run-full-ci` label. Both fast-test platforms run `-Dsurefire.forkCount=3`. The
Ubuntu step generates the JaCoCo report only on scheduled nightly runs (uploading to
Codecov on `master`) and manual dispatches, while routine pull-request and `master`
push runs skip JaCoCo. Each job retains its Surefire
reports as `fast-test-reports-<platform>`, including after failure when reports are
available.

Javadoc, the fast-test matrix, the model-specification job and the slow shards
run on Java 21. A packaged-runtime smoke test verifies the Java 17 core artifact.
Release and Maven Central workflows publish only the supported Java 17 core
artifact and Java 21 MCP server.

The model-specification jobs and Java 21 slow shards retry a recognized Maven
dependency-resolution failure once after 10 seconds, using `-U` to recheck cached
missing releases. This includes Surefire provider downloads whose POM descriptor
cannot be fetched from Maven Central, such as an HTTP 403 response wrapped in
`MojoExecutionException`. A second failure retains Maven's nonzero exit status.
Compilation failures, test failures and JVM crashes do not trigger this retry.

The Windows Java 21 step interprets the EJML LU `solve` and
`PhaseSrkCPA.initCPAMatrix` methods after retained HotSpot logs identified native
access violations in their C2-compiled code on Temurin 21.0.12.1. The exclusions
are confined to that CI step; the complete test suite and its numerical assertions
remain enabled. See the [workflow catalog](../../.github/WORKFLOWS.md#windows-jvm-crash-workaround)
for crash evidence, diagnostic artifacts and the full-Windows-suite removal gate.

### Slow-test shards

The Java 21 slow suite runs in eight parallel jobs, each with a 60-minute limit and
JaCoCo disabled. CI sorts the Java source files containing `@Tag("slow")` and assigns
them round-robin using the matrix job count. Every discovered class belongs to one
shard; Maven's `slow` group filter selects its slow tests. Adding a slow test can
change the assignments, so use the selected-class list printed in each job's log
when investigating a failure.

The eight jobs split the previous four shards in half. In PR #4328, the four-shard
[run 38524415607](https://github.com/equinor/neqsim/actions/runs/38524415607)
timed out one shard at about 60 minutes; all eight shards in
[run 38534959694](https://github.com/equinor/neqsim/actions/runs/38534959694)
passed, with the longest taking about 27 minutes. These are observed job wall times,
including runner variation, not a claim of reduced total CPU work. This gives the
expensive separator, distillation and transient tests more time to finish without
increasing the job timeout or removing numerical checks. Each job uploads its Surefire reports
as `slow-test-reports-<zero-based shard>` even after failure, when reports are
available. A runner terminated by the job timeout may not reach artifact upload;
the selected-class list and test progress remain in its log.

The `Assert all slow tests with Java 21 on Ubuntu` gate requires the complete
eight-shard matrix to succeed whenever the slow suite runs; failure, cancellation,
or unexpected skipping cannot pass. To keep pull-request turnaround fast at high
commit velocity, the slow-test shards run daily on the nightly `schedule`
(01:17 UTC), on manual `workflow_dispatch`, and on pull requests opted in with
the `run-full-ci` label. Scheduled nightly failures create or update a single
deduplicated `nightly-failure` GitHub issue listing the failed jobs and commits
merged since the last green nightly run, and close it automatically on recovery.

### CI Configuration Files
- **Azure Pipelines**: `azure-pipelines.yml`
- **GitHub Actions**: `.github/workflows/core-run-build-test-and-javadoc.yml`

---

## See Also

- [CONTRIBUTING.md](../../CONTRIBUTING.md) - Code style and contribution guidelines
- [GETTING_STARTED_DEVELOPER.md](GETTING_STARTED_DEVELOPER.md) - Developer onboarding
- TESTING.md - Testing guidelines *(planned)*
- [pom.xml](../../pom.xml) - Main build configuration
