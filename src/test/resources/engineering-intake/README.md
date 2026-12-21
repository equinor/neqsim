# Engineering hand-off 1.0

These synthetic examples are available under Apache-2.0. They contain no project data. They exercise single-area steady-state exchange, with no dependency on an external SDK.

## Send a model

Use [three-phase.json](three-phase.json) or [recycle.json](recycle.json) directly with JsonProcessBuilder.buildAndRun or ProcessRunner.run. For an offline engineering exchange wrap the parsed JSON object as `{"profileVersion":"1.0","model": …}`. Validate the envelope against [profile.schema.json](profile.schema.json) and send only its model member to NeqSim. Existing unwrapped calls remain unchanged. The envelope is a proposed producer convention. The runner does not interpret it.

Resolve the schema URN with [SchemaCatalog.processInputSchema()](../../../../neqsim-mcp-server/src/main/java/neqsim/mcp/catalog/SchemaCatalog.java) from the receiving build. Its equipment enumeration comes from [EquipmentFactory](../../../main/java/neqsim/process/equipment/EquipmentFactory.java). Use the matching [builder](../../../main/java/neqsim/process/processmodel/JsonProcessBuilder.java), [exporter](../../../main/java/neqsim/process/processmodel/JsonProcessExporter.java) and [runner](../../../../neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ProcessRunner.java). Record the NeqSim revision alongside each exchange. The profile version does not freeze the upstream equipment catalogue.

Version 1.0 restricts input to an explicit fluid, temperature in K, pressure in bara, mixing rule, component mole fractions and named operations. Reject unknown versions before execution. To migrate a compact input, resolve missing defaults with its author, normalize units, validate and compare results before adopting the new envelope. Preserve the original input. Schema validation alone cannot establish physical completeness, wiring or convergence.

## Reproduce

From the repository root with Maven and Python with jsonschema 4.18 or newer installed, run

```sh
./mvnw -pl :neqsim-process -am install -DskipTests -Dmaven.javadoc.skip=true
<<<<<<<< HEAD:src/test/resources/engineering-intake/README.md
./mvnw -Pserver -pl :neqsim-mcp-server test -Dtest=EngineeringIntakeTest -Dsurefire.failIfNoSpecifiedTests=true
python devtools/check_engineering_intake.py
```

Surefire runs the cross-module test from the repository root. The JUnit test generates process-input.json and both DEXPI 2.0.1 Process XML files under neqsim-mcp-server/target/engineering-intake. It checks each XML against NeqSim's schema and profile assessment. These are generated Process exports. Partner-authored Plant P&IDs, native import, external SDK acceptance and live MCP transport remain separate tests. Alongside the XML, each `<case>.evidence.json` records the independent Java wiring, reference and MCP runner port rates in kg/h, and signed mass, energy and component residuals for the Java reference, import and replay. The JUnit test compares the source, imported export, reloaded export and MCP process definition by tag, type and ordered connections. The LP gas rate is an internal check and must be excluded from the product total. Regenerate evidence from a clean output directory with the same NeqSim revision used to produce the schema.
========
./mvnw -f neqsim-mcp-server/pom.xml test -Dtest=EngineeringIntakeTest -Dsurefire.failIfNoSpecifiedTests=true
python devtools/check_engineering_intake.py
```

Surefire runs the test with the repository root as its working directory. The JUnit test generates process-input.json and both DEXPI 2.0.1 Process XML files under neqsim-mcp-server/target/engineering-intake. It checks each XML against NeqSim's schema and profile assessment. These are generated Process exports. Partner-authored Plant P&IDs, native import, external SDK acceptance and live MCP transport remain separate tests. Alongside the XML, each `<case>.evidence.json` records the independent Java wiring, reference and MCP runner port rates in kg/h, and signed mass, energy and component residuals for the Java reference, import and replay. The JUnit test compares the source, imported export, reloaded export and MCP process definition by tag, type and ordered connections. The LP gas rate is an internal check and must be excluded from the product total. Regenerate evidence from a clean output directory with the same NeqSim revision used to produce the schema.
>>>>>>>> origin/master:neqsim-mcp-server/src/test/resources/engineering-intake/README.md

## Check a producer file

After running the JUnit suite, use either command below on an envelope with `profileVersion` and `model`. The second command also compares the candidate's wiring with the independently built recycle example.

```sh
python devtools/check_engineering_intake.py candidate.json
python devtools/check_engineering_intake.py --case recycle candidate.json
```

The checker reads local JSON only. It does not execute the candidate, follow fluid paths or call a server. A nonzero exit indicates an error. For example, routing HP gas into the letdown valve instead of liquid reports `$.model.process[3].inlet` for the supplied declaration order. Unit order can change, but mixer inlet order and port names must match. Omit the filename to check both examples and 14 negative variants.

The profile excludes multi-area definitions. The checker rejects duplicate JSON keys, nonfinite numbers and duplicate tags. For a complete explicit composition it allows an absolute mole-sum error of 1e-8 to accommodate decimal rounding and never renormalizes. For TBP, plus fractions and E300 sources the builder must check the complete composition. General profile validation does not resolve connections. The optional fixture check compares only inline wiring and equipment types. Neither check certifies the operating conditions or replaces simulation.

## Reference cases

Both feeds use SRK at 298.15 K, 40 bara and 10,000 kg/h. Approximate rates below help diagnose wiring errors. The executable oracle is a separately constructed Java model using the same thermodynamics.

| Case | Connections | Indicative kg/h |
| --- | --- | --- |
| Three phases | Feed to V101 with gas, oil and water products | 3262.09, 6196.24, 541.67 |
| Recycle | Feed and tear to mixer, HP liquid through valve to LP at 10 bara, LP gas compressed to 40 bara and cooled to 298.15 K back to tear | HP gas 2723.93, LP liquid 7276.06, return 205.74 |

Compare positive product and recycle rates to the Java reference within 1e-6 relative after import, export/rebuild and MCP runner execution. Check tear identity and convergence. Exclude internal recycle from the external balance. Scale mass error by feed mass flow and component molar error by each feed component rate (1e-6 relative, 1e-10 mol/s absolute floor). Component molecular weights cancel for each conserved species. Use the steady-flow first law with positive compressor work into the fluid and signed cooler duty. Limit enthalpy residual to 1e-5 times absolute net incoming energy with a 1 W scale floor. These comparisons qualify software interoperability, not the accuracy of SRK for water partitioning.
