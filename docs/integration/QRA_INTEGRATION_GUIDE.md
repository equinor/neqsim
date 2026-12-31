---
title: NeqSim QRA Source-Term Integration
description: Source-verified guidance for producing bounded NeqSim release, relief, depressurization, and risk-screening evidence for QRA handoff.
keywords: "QRA, source term, LeakModel, relief sizing, depressurization, risk screening, consequence modelling"
---

NeqSim can provide thermodynamic states and screening source-term evidence for a quantitative risk assessment (QRA).
It does not provide leak frequencies, ignition probabilities, occupied-area modelling, consequence contours, or an
approved risk assessment. Those inputs and decisions remain with the accountable QRA workflow.

## Choose the current API

| Need | Current entry point | Boundary |
| --- | --- | --- |
| Gas leak rate or bounded gas-inventory depletion | `LeakModel` and `SourceTermResult` | The transient calculation requires an unforced, nonreacting single gas phase and rejects condensation or failed conservation checks. |
| Explicit release-model selection | `ReleaseFlowModel` through `LeakModel.calculateReleaseFlow(...)` | Inspect the returned status, stations, diagnostics, and applicability before use. |
| Gas, liquid, or two-phase relief-area screening | Static methods on `ReliefValveSizing` | Supply all stated SI inputs; the result is screening evidence, not certified sizing or installation approval. |
| Vessel blowdown and wall-temperature screening | `VesselDepressurization` and the depressurization study helpers | Timestep sensitivity, heat transfer, material limits, and scenario basis require review. |
| Hydrate, wax, CO2-freezing, and MDMT envelopes | `SafetyEnvelopeCalculator` | These are thermodynamic screening limits, not material-selection or operating-envelope approval. |
| Event-tree and Monte Carlo arithmetic | `RiskModel`, `RiskEvent`, and `RiskResult` | Frequencies, conditional probabilities, severity mapping, and acceptance criteria are caller-owned inputs. |

Use the detailed [release and dispersion scenario guide](../process/safety/release-dispersion-scenarios) for source-term
limitations, the [release-flow model guide](../process/safety/release-flow-models) for model selection, the
[API 521 depressurization workflow](../safety/depressurization_per_API_521) for blowdown studies, and the
[relief-valve sizing guide](../safety/relief_valve_sizing_api) for static relief calculations.

## Produce a traceable gas source term

The following complete Java 17 program owns one reproducible screening case. It creates a gas inventory, runs the
bounded `LeakModel` transient, asserts the returned contract, and writes the actual `SourceTermResult` CSV and JSON.
The literal fence is compiled and run with assertions enabled by
[`QraIntegrationGuideDocumentationTest`](../../neqsim-process/src/test/java/neqsim/documentation/QraIntegrationGuideDocumentationTest.java).

<!-- qra-example: gas-source-term -->

```java
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.safety.release.LeakModel;
import neqsim.process.safety.release.ReleaseOrientation;
import neqsim.process.safety.release.SourceTermResult;
import neqsim.thermo.system.SystemSrkEos;

public final class QraGasSourceTermExample {
  private static final Logger logger =
      LogManager.getLogger(QraGasSourceTermExample.class);

  private QraGasSourceTermExample() {}

  public static void main(String[] args) throws Exception {
    SystemSrkEos gas = new SystemSrkEos(300.0, 80.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.10);
    gas.setMixingRule("classic");

    LeakModel release =
        LeakModel.builder()
            .fluid(gas)
            .holeDiameter(10.0, "mm")
            .dischargeCoefficient(0.62)
            .backPressure(1.01325, "bar")
            .vesselVolume(1.0)
            .orientation(ReleaseOrientation.HORIZONTAL)
            .scenarioName("QRA gas source-term example")
            .build();

    SourceTermResult result = release.calculateSourceTerm(2.0, 0.5);
    assert result.getNumberOfPoints() == 5;
    assert result.getPeakMassFlowRate() > 0.0;
    assert result.getTotalMassReleased() > 0.0;
    assert result.getTime()[result.getNumberOfPoints() - 1] == 2.0;

    Path outputDirectory =
        Paths.get(args.length == 0 ? "qra-source-term-output" : args[0]);
    Files.createDirectories(outputDirectory);
    Path csv = outputDirectory.resolve("gas-source-term.csv");
    Path json = outputDirectory.resolve("gas-source-term.json");
    result.exportToCSV(csv.toString());
    result.exportToJSON(json.toString());
    assert Files.isRegularFile(csv) && Files.size(csv) > 0L;
    assert Files.isRegularFile(json) && Files.size(json) > 0L;

    logger.info(
        "Source term: peak={} kg/s, released={} kg, points={}",
        result.getPeakMassFlowRate(),
        result.getTotalMassReleased(),
        result.getNumberOfPoints());
  }
}
```

Run the owning regression with:

```bash
./mvnw -Dtest=QraIntegrationGuideDocumentationTest test
```

`calculateSourceTerm(duration, timeStep)` includes the exact requested final time. It internally reduces the
integration step when needed, stops at the configured back pressure, and fails rather than silently crossing a phase
boundary or accepting a mass/energy-closure failure. The reported orientation is metadata for downstream geometry;
the bounded depletion calculation does not predict dispersion, impingement, rainout, or occupied-area effects.

## Interpret the exported evidence

`SourceTermResult` exposes defensive copies of the time, mass-flow, temperature, pressure, vapor-mass-fraction,
jet-velocity, jet-momentum, and droplet-size arrays. It also reports total released mass, peak mass flow, time to
empty, initial and final inventory, and released energy.

The `exportToCSV(...)` and `exportToJSON(...)` methods serialize NeqSim's own source-term contract as UTF-8,
using a decimal point regardless of the JVM locale. JSON preserves the numeric precision of the result and
escapes scenario names.

The `exportToPHAST(...)`, `exportToFLACS(...)`, `exportToKFX(...)`, and `exportToOpenFOAM(...)` helpers create
NeqSim handoff files; their names do not establish compatibility with every version or import profile of those products.
Qualify the exact receiving tool, version, units, coordinate convention, and required fields before relying on an
import.

At minimum, retain:

- NeqSim revision and source-term model;
- fluid model, composition, pressure, temperature, and initialization basis;
- hole size, discharge coefficient, back pressure, inventory volume, duration, and reporting interval;
- every returned diagnostic, applicability limitation, and failed case;
- the exact exported-file digest and receiving-tool/version qualification evidence;
- sensitivity to inventory, opening size, discharge coefficient, boundary pressure, and timestep;
- accountable review of scenario frequency, consequence modelling, escalation, exposure, and acceptance.

## Keep relief, blowdown, and risk ownership separate

`ReliefValveSizing` is a static utility. Call `calculateRequiredArea(...)` with the required gas inputs and read the
returned `PSVSizingResult`; do not instantiate it with a fluid or call a zero-argument sizing method. Likewise,
`RiskModel.addInitiatingEvent(...)` returns a `RiskEvent`, and `addConditionalEvent(...)` creates a branch from an
existing parent. The model combines caller-supplied frequencies, probabilities, and consequence categories; it does
not derive those inputs from a process simulation or a reliability database.

For vessel blowdown, use the maintained [depressurization guide](../safety/depressurization_per_API_521) rather than
copying a generic loop from this page. For the broader safety-capability map and review boundaries, see the
[safety simulation roadmap](../safety/SAFETY_SIMULATION_ROADMAP) and the [risk framework guide](../risk/index).

## QRA handoff gate

Before releasing source-term evidence:

1. freeze the process case, fluid, revision, geometry, boundary conditions, and scenario identity;
2. verify the selected API and release model against the current source and focused regression;
3. retain failed or unsupported cases instead of replacing them with default values;
4. benchmark the relevant fluid and release regime against accepted project evidence;
5. perform parameter and timestep sensitivity checks appropriate to the decision;
6. qualify the exact consequence-tool import and preserve the exported-file digest;
7. keep source-term evidence distinct from frequency, ignition, escalation, consequence, and risk-acceptance work;
8. require accountable engineering review before using results for design, safeguarding, or risk acceptance.
