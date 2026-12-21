---
title: Building NeqSim
description: Complete build reference for NeqSim - Maven commands, POM files explained, troubleshooting, and IDE setup
---

# Building NeqSim

Complete reference for building, testing, and packaging NeqSim.

Build from source with JDK 21 or newer. The library and its dependencies must
run on Java 17 or newer. The optional MCP server requires Java 21 or newer.
Check the Maven JVM with `./mvnw -version` (Windows `.\mvnw.cmd -version`).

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
- ✅ Uses JDK 21+ to build the library and optional server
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

The root `pom.xml` defines the `neqsim-parent` reactor and the common revision.
The default build produces the Java library. Add `-Pserver` for the MCP deployment.

| Build file | Artifact | What belongs here |
|---|---|---|
| `pom-process.xml` | `neqsim-process` | The Java 17 simulation API under `src/`, including validation, integration checks and benchmark utilities |
| `neqsim-distribution/pom.xml` | `neqsim` | Java 17 library assembled from the process classes, with Maven dependencies or bundled dependencies in the shaded JAR |
| `neqsim-mcp-server/pom.xml` | `neqsim-mcp-server` | Java 21 MCP runners, models, schemas, coverage inventory and Quarkus transports |

Both the distribution and the server depend directly on `neqsim-process`. Keep
simulation logic in the library. Place JSON tool adapters, catalogs, protocol
fixtures and tests that call MCP runners in the server. Core builds must work
without Quarkus or MCP. Run both from the repository root with:

```bash
./mvnw clean package
./mvnw -Pserver -pl :neqsim-mcp-server -am package
```

### Migrating to NeqSim 4.0

- Use `com.equinor.neqsim:neqsim` for Maven applications. For a standalone JVM
  or Python gateway use `target/neqsim-<version>-shaded.jar`. The slim
  `target/neqsim-<version>.jar` requires its third-party dependencies.
  Choose one distribution to avoid loading the process classes twice.
- Upgrade legacy Java 8 applications to Java 17 or later before adopting 4.0.
  There is no Java 8 build in this release line. Use JDK 21+ for Maven builds.
  MATLAB users should check the Java runtime in their MATLAB session before
  upgrading. See the [compatibility discussion](https://github.com/equinor/neqsim/issues/5953).
- Remove the former `neqsim-agentic` dependency. The validation, integration
  and benchmark APIs retain their Java package names in the library.
  The `neqsim.mcp` runners are part of the [MCP server](../integration/mcp_server_guide.md).
  Clients that previously imported runners from Java or Python should call the
  server over STDIO or HTTP, or use the public NeqSim simulation API directly.
- For source builds, replace the former `:neqsim-core` Maven selector with
  `:neqsim-process`. Thermodynamics and process simulation share this module.

Spotless keeps a separate index per artifact in each build directory. This prevents
the parent and process module, which share a directory, from invalidating each
other's formatting cache. A clean build removes these indexes.

The parent release profile stages the library artifacts together and uses
`target-parent/` for parent output. The distribution copies both JARs to the
root `target/` and packages source and Javadoc archives from the library.
The MCP executable has its own build version. The GitHub release uses the
NeqSim version for both download names (`neqsim-<version>-shaded.jar` and
`neqsim-mcp-server-<version>-runner.jar`) and publishes their SHA-256 checksums.
Verify the packaged library on Java 17 and the executable on Java 21.
The [release workflows](../../.github/WORKFLOWS.md) block publication until
reactor-wide Maven Central deployment, signing and attachments are qualified.

`neqsim.util.validation` is split across the artifacts: `ValidationResult` stays
in process because every `validateSetup()` returns it; the facade classes are
packaged with the MCP server. The server embeds process and runner classes from
the same reactor revision. The core distribution remains independent of the MCP
server. Standalone Java 17 users should use
`target/neqsim-<version>-shaded.jar`; the main `neqsim` JAR requires its Maven
dependencies on the runtime classpath.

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

`src/test/java/neqsim/ArchitectureLayeringTest.java` encodes the dependency direction the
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
Read `<revision>` in the root `pom.xml` for the current core version.
Keep the fallback revision in `neqsim-mcp-server/pom.xml` in sync.

---

## Build Profiles & Options

### Skip Tests
Save time during development by skipping tests:
```bash
./mvnw package -DskipTests
```

### Include Slow Tests
By default, tests tagged with `@Tag("slow")` are excluded. To run all tests:
```bash
./mvnw test -DexcludedTestGroups=
```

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

For MCP tests, install the core dependency first, then select only the MCP module for the focused test:
```bash
./mvnw -pl :neqsim-process -am install -DskipTests -Dmaven.javadoc.skip=true
./mvnw -Pserver -pl :neqsim-mcp-server test -Dtest=FlashRunnerTest -Dsurefire.failIfNoSpecifiedTests=true
```

On Windows use `mvnw.cmd` and double quotes around package patterns. Do not disable missing-test failures globally: a selector that matches no tests in its owning module must fail.

### Test Output
- **Console**: Test results printed to terminal
- **Reports**: `target/surefire-reports/` (HTML and XML)
- **Coverage**: `target/site/jacoco/` (if jacoco enabled)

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
not the thin Maven artifact. The standalone JAR includes the simulation and validation APIs. Run MCP tools through the server.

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

**Note**: Adjust Python version and path as needed. The runtime loads `lib/*` (flat), so copy the JAR directly into `neqsim/lib/`.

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
Output: `target/site/apidocs/index.html`

### Generate Test Coverage Report
```bash
./mvnw clean verify
```
Output: `target/site/jacoco/index.html`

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
cancel the Ubuntu tests or hide their diagnostics. Both fast-test platforms run
`-Dsurefire.forkCount=3`; the Ubuntu step generates the JaCoCo report only on
master pushes and manual dispatches, while pull-request runs on both platforms
skip JaCoCo. Each job retains its Surefire
reports as `fast-test-reports-<platform>`, including after failure when reports are
available.

Javadoc, the fast-test matrix, the model-specification job and slow shards
run on Java 21. The Java 17 runtime smoke test exercises the packaged library.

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
eight-shard matrix to succeed; failure, cancellation, or unexpected skipping
cannot pass. It skips only when change detection succeeds and no Java build is
required, matching the existing path-filter behavior.

### CI Configuration Files
- **Azure Pipelines**: `azure-pipelines.yml`
- **GitHub Actions**: `.github/workflows/core-run-build-test-and-javadoc.yml`

---

## See Also

- [CONTRIBUTING.md](../../CONTRIBUTING.md) - Code style and contribution guidelines
- [GETTING_STARTED_DEVELOPER.md](GETTING_STARTED_DEVELOPER.md) - Developer onboarding
- TESTING.md - Testing guidelines *(planned)*
- [pom.xml](../../pom.xml) - Main build configuration
