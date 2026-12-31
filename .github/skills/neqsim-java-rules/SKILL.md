---
name: neqsim-java-rules
description: "USE WHEN: writing or reviewing NeqSim Java code, tests and examples. Covers core and server release targets, API verification, JavaDoc and serialization."
last_verified: "2026-12-21"
---

# Java compatibility for NeqSim

Build with JDK 21 or newer. Check the JVM in `./mvnw -version` before troubleshooting
a compiler or plugin failure.

| Location | Target | Responsibility |
|---|---|---|
| `neqsim-process/src/` | Java 17 | Simulation, validation, integration and reusable benchmarks |
| `neqsim-mcp-server/src/` | Java 21 | MCP runners, models, catalogs, transports and tests that use them |

The core compiler uses `--release 17`. Use language features and APIs available
in that release, including records and pattern matching for `instanceof` where
appropriate. Keep examples compatible with the module they use. Avoid changing
the serialized form or existing public signatures during syntax cleanups.
Check runtime dependencies with the packaged library on Java 17.

## Code Formatting (Spotless) — MANDATORY

AI-generated Java is NOT auto-formatted. After creating or editing ANY `.java`
file, reformat it before committing — do not rely on local pre-commit hooks
being installed:

```bash
bash devtools/run_spotless.sh apply  # formats core and MCP Java sources
bash devtools/run_spotless.sh check  # verifies both modules — this is what CI runs
```

- Core formatter profile: `.config/neqsim_formatter.xml` (configured in `pom.xml`),
  applied to core `neqsim-process/src/main/java` and `neqsim-process/src/test/java`. The MCP POM uses the same
  formatter for its Java 21 sources and tests.
- CI runs `bash devtools/run_spotless.sh check` and FAILS on unformatted core or MCP files.
- Run `spotless:apply`, then `git add` the reformatted files, then commit.
- NEVER bypass the gate with `git commit --no-verify`.

## API Verification (MANDATORY)

Before using any NeqSim class in code or examples:

1. **Search** for the class: `file_search("**/ClassName.java")`
2. **Read** constructor and method signatures from the actual source
3. **Use only methods that actually exist** with correct parameter types
4. Do NOT assume convenience overloads — check first

Common API mistakes:
- Assuming `getXxx95()` when actual is `getXxx(int percentile)`
- Assuming 1-arg constructors when 2+ args are required
- Calling methods on wrong class
- Assuming `calculate()` when actual is `calculateRisk()` or `run()`

## JavaDoc Requirements

All classes and methods (public, protected, AND private) require complete JavaDoc:
- Class-level: description, `@author`, `@version`
- Method-level: description, `@param` for every parameter, `@return` for non-void, `@throws` for each exception
- HTML5 compatible: use `<caption>` in tables (no `summary` attribute)
- No `@see` with plain text — only valid Java references
- No lambda arrows (`->`) in JavaDoc code examples

## Build Commands

```bash
./mvnw install                            # core and distribution
./mvnw -Pserver -pl :neqsim-mcp-server -am test  # server with core
./mvnw -pl :neqsim-process test -Dtest=ClassName              # single test class
./mvnw -pl :neqsim-process test -Dtest=ClassName#methodName   # single method
./mvnw checkstyle:check spotbugs:check pmd:check  # static analysis
./mvnw javadoc:javadoc                    # verify JavaDoc
```

## Serialization — SE_BAD_FIELD Rule (MANDATORY)

SpotBugs enforces that all instance fields in `Serializable` classes are either
serializable themselves or marked `transient`. This applies to any class extending
`ProcessEquipmentBaseClass`, `MeasurementDeviceBaseClass`, `MechanicalDesign`,
thermo phase classes, or any other `Serializable` class.

### When to use `transient`

Mark a field `transient` when its type does NOT implement `Serializable`:
- Functional interfaces: `Function`, `BiConsumer`, `Consumer`, `Supplier`
- JDBC: `Connection`, `Statement`, `ResultSet`
- Threads: `Thread`, `ExecutorService`
- Apache Commons Math: `BicubicInterpolator`, `BicubicInterpolatingFunction`, `LinearInterpolator`
- Inner classes that don't implement `Serializable` (e.g., `NetworkNode`, `GibbsComponent`)
- External library types not designed for serialization

### Correct modifier order

```java
// private fields
private transient MyType field;
private final transient List<NonSerializableInner> items = new ArrayList<>();

// package-private fields
transient SomeType field;
```

### Verify with SpotBugs

```bash
./mvnw spotbugs:check 2>&1 | Select-String "SE_BAD_FIELD"  # should return empty
```
