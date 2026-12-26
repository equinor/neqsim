package neqsim.process.safety.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.release.ReleaseFlowResult.Diagnostic;
import neqsim.process.safety.release.ReleaseFlowResult.Station;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Equilibrium mixture-solid source closure, applicability and live contract regressions.
 *
 * @author Even Solbraa
 * @version 1.0.0
 */
class EquilibriumSelectedSolidReleaseModelTest extends neqsim.NeqSimTest {
  private static final double RESTRICTION_PRESSURE_PA = 15.0e5;
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T00:00:00Z"), ZoneOffset.UTC);

  /**
   * Creates the retained methane/CO2 source state.
   *
   * @param co2MoleFraction CO2 feed mole fraction
   * @return configured SRK mixture at 300 K and 60 bara
   */
  private SystemInterface mixture(double co2MoleFraction) {
    SystemInterface fluid = new SystemSrkEos(300.0, 60.0);
    fluid.addComponent("methane", 1.0 - co2MoleFraction);
    fluid.addComponent("CO2", co2MoleFraction);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Calculates one selected-solid short-opening case.
   *
   * @param fluid source mixture
   * @param backPressurePa absolute receiving pressure in Pa
   * @return immutable model result
   */
  private ReleaseFlowResult calculate(SystemInterface fluid, double backPressurePa) {
    return new EquilibriumSelectedSolidReleaseModel("CO2", RESTRICTION_PRESSURE_PA)
        .calculate(new ReleaseFlowRequest(fluid, 0.01, 0.62, backPressurePa));
  }

  /**
   * Retains broad composition closure evidence and a machine-readable benchmark receipt.
   *
   * @throws Exception when the receipt cannot be written
   */
  @Test
  void broadCompositionCasesCloseComponentsEntropyAndEnergy() throws Exception {
    double[][] cases = {{0.40, 1.0e5}, {0.50, 1.5e5}, {0.60, 2.0e5}, {0.70, 2.0e5}, {0.80, 3.0e5}, {0.90, 1.0e5}};
    List<String> rows = new ArrayList<String>();
    rows.add("co2_mole_fraction,backpressure_Pa,rate_kg_s,ambient_temperature_K,solid_mass_fraction,"
        + "entropy_residual_J_kgK,stagnation_energy_residual_J_kg,status,evidence");
    for (double[] testCase : cases) {
      double co2MoleFraction = testCase[0];
      double backPressurePa = testCase[1];
      SystemInterface input = mixture(co2MoleFraction);
      double originalTemperatureK = input.getTemperature();
      double originalPressureBar = input.getPressure();
      ReleaseFlowResult result = calculate(input, backPressurePa);
      assertTrue(result.isUsable(), () -> "CO2=" + co2MoleFraction + ", backPressurePa=" + backPressurePa + ": "
          + result.getDiagnostics().get(0).getMessage());
      ReleaseState upstream = result.getStations().get(Station.UPSTREAM_STAGNATION);
      ReleaseState ambient = result.getStations().get(Station.AMBIENT_EXPANDED);
      assertTrue(result.isChoked());
      assertEquals(backPressurePa, ambient.getPressurePa(), backPressurePa * 1.0e-12);
      double entropyResidualJkgK = ambient.getEntropyJkgK() - upstream.getEntropyJkgK();
      assertEquals(0.0, entropyResidualJkgK, Math.max(0.1, 1.0e-4 * Math.abs(upstream.getEntropyJkgK())));
      double energyResidualJkg = upstream.getEnthalpyJkg() - ambient.getEnthalpyJkg()
          - 0.5 * ambient.getVelocityMs() * ambient.getVelocityMs();
      assertEquals(0.0, energyResidualJkg, 1.0e-5);
      assertEquals(upstream.getComponentMassFractions(), ambient.getComponentMassFractions());
      for (Map.Entry<String, Double> component : upstream.getComponentMassFractions().entrySet()) {
        double reconstructedMassFraction = 0.0;
        for (Map.Entry<String, Double> phase : ambient.getPhaseMassFractions().entrySet()) {
          reconstructedMassFraction += phase.getValue()
              * ambient.getPhaseComponentMassFractions().get(phase.getKey()).get(component.getKey());
        }
        assertEquals(component.getValue(), reconstructedMassFraction, 1.0e-8, component.getKey());
      }
      assertEquals(1.0, ambient.getPhaseMassFractions().values().stream().mapToDouble(Double::doubleValue).sum(),
          1.0e-8);
      double solidMassFraction = ambient.getPhaseMassFractions().get(PhaseType.SOLID.name());
      assertTrue(solidMassFraction > 0.0);
      assertTrue(solidMassFraction < 1.0);
      assertEquals(1.0, ambient.getPhaseComponentMassFractions().get(PhaseType.SOLID.name()).get("CO2"), 1.0e-10);
      assertTrue(ambient.getPhaseComponentMassFractions().size() >= 2);
      assertEquals(originalTemperatureK, input.getTemperature());
      assertEquals(originalPressureBar, input.getPressure());
      assertFalse(input.doSolidPhaseCheck());
      rows.add(co2MoleFraction + "," + backPressurePa + "," + result.getMassFlowRateKgS() + ","
          + ambient.getTemperatureK() + "," + solidMassFraction + "," + entropyResidualJkgK + "," + energyResidualJkg
          + "," + result.getStatus() + ",analytical-closure-only");
    }
    Path outputDirectory = Paths.get("target", "source-term-benchmarks");
    Files.createDirectories(outputDirectory);
    Files.write(outputDirectory.resolve("selected-solid-mixture.csv"), rows, StandardCharsets.UTF_8);
  }

  /** Verifies pressure continuity and rate invariance inside one resolved root interval. */
  @Test
  void nearbyReceivingPressureSweepIsContinuousWhenTheSolidRootIsResolved() {
    SystemInterface input = mixture(0.50);
    double previousTemperatureK = 0.0;
    double referenceRateKgS = Double.NaN;
    for (double backPressurePa : new double[] {1.5e5, 2.0e5, 2.5e5}) {
      ReleaseFlowResult result = calculate(input, backPressurePa);
      assertTrue(result.isUsable(), result.getDiagnostics().get(0).getMessage());
      ReleaseState ambient = result.getStations().get(Station.AMBIENT_EXPANDED);
      assertTrue(ambient.getTemperatureK() > previousTemperatureK);
      if (Double.isNaN(referenceRateKgS)) {
        referenceRateKgS = result.getMassFlowRateKgS();
      } else {
        assertEquals(referenceRateKgS, result.getMassFlowRateKgS(), referenceRateKgS * 1.0e-12);
      }
      previousTemperatureK = ambient.getTemperatureK();
    }
  }

  /**
   * A mixture close to pure CO2 ends close to the sublimation point of CO2, 194.7 K at 1.013 bara, and the solid
   * fraction changes little with composition.
   */
  @Test
  void co2RichReleasesEndNearTheSublimationLine() {
    ReleaseState nearlyPure = calculate(mixture(0.98), 1.01325e5).getStations().get(Station.AMBIENT_EXPANDED);
    assertEquals(194.7, nearlyPure.getTemperatureK(), 1.0);
    for (double co2MoleFraction : new double[] {0.70, 0.90}) {
      ReleaseFlowResult result = calculate(mixture(co2MoleFraction), 1.5e5);
      assertTrue(result.isUsable(), result.getDiagnostics().get(0).getMessage());
      ReleaseState ambient = result.getStations().get(Station.AMBIENT_EXPANDED);
      assertEquals(0.194, ambient.getPhaseMassFractions().get(PhaseType.SOLID.name()), 0.005);
    }
  }

  /** An entropy inside a jump, here where a liquid appears next to gas and solid, gives no result. */
  @Test
  void discontinuousOrUnclosedSolidRootsFailClosed() {
    for (double backPressurePa : new double[] {1.0e5, 2.0e5}) {
      SystemInterface fluid = new SystemSrkEos(300.0, 60.0);
      fluid.addComponent("ethane", 0.60);
      fluid.addComponent("CO2", 0.40);
      fluid.setMixingRule("classic");
      if (backPressurePa < 1.5e5) {
        fluid.setTemperature(260.0);
      }
      ReleaseFlowResult result = calculate(fluid, backPressurePa);
      Diagnostic diagnostic = result.getDiagnostics().get(0);
      String message = diagnostic.getMessage();
      assertEquals(ReleaseFlowResult.Status.INVALID, result.getStatus(), message);
      assertEquals("CALCULATION_FAILED", diagnostic.getCode(), message);
      assertTrue(result.getStations().isEmpty());
      assertThrows(IllegalStateException.class, result::getMassFlowRateKgS);
      assertNull(result.getThroatSoundSpeedMs());
      assertTrue(message.startsWith("Selected-solid entropy solve did not satisfy its closure tolerance"), message);
    }
  }

  /** Verifies deterministic schema-valid output with explicit unqualified evidence. */
  @Test
  void sourceFramesRemainDeterministicAndSchemaValid() {
    SystemInterface fluid = mixture(0.70);
    ReleaseFlowRequest request = new ReleaseFlowRequest(fluid, 0.01, 0.62, 2.0e5);
    EquilibriumSelectedSolidReleaseModel model = new EquilibriumSelectedSolidReleaseModel("CO2",
        RESTRICTION_PRESSURE_PA);
    ReleaseFlowResult firstResult = model.calculate(request);
    ReleaseFlowResult secondResult = model.calculate(request);
    assertTrue(firstResult.isUsable(), firstResult.getDiagnostics().get(0).getMessage());
    SourceTermFrame first = SourceTermFrame.calculated("mixture-solid", "opening",
        UUID.fromString("00000000-0000-0000-0000-000000003860"), 0, 0.0, Instant.parse("2026-11-29T00:00:00Z"), request,
        firstResult, java.util.Collections.<String, String>emptyMap());
    SourceTermFrame second = SourceTermFrame.calculated("mixture-solid", "opening",
        UUID.fromString("00000000-0000-0000-0000-000000003860"), 0, 0.0, Instant.parse("2026-11-29T00:00:00Z"), request,
        secondResult, java.util.Collections.<String, String>emptyMap());
    assertEquals(first.toJson(), second.toJson());
    SourceTermFrame.verifyEnvelope(first.toJson());
    assertTrue(first.toJson().contains("equilibrium-selected-solid-mixture-orifice"));
    assertTrue(first.toJson().contains("UNQUALIFIED"));
  }

  /** Verifies the same model and source contract through both supported process containers. */
  @Test
  void processSystemAndProcessModelUseTheSameSelectedSolidModel() {
    for (boolean useProcessModel : new boolean[] {false, true}) {
      Stream feed = new Stream("feed", mixture(0.70));
      feed.setFlowRate(10.0, "kg/hr");
      ProcessSystem process = new ProcessSystem();
      process.add(feed);
      EquilibriumSelectedSolidReleaseModel releaseModel = new EquilibriumSelectedSolidReleaseModel("CO2",
          RESTRICTION_PRESSURE_PA);
      SourceTermSession session;
      if (useProcessModel) {
        ProcessModel model = new ProcessModel();
        model.add("area", process);
        session = new SourceTermSession("mixture-solid-live", model, CLOCK);
        session.addSource("opening", "area", "feed", -1, 0.01, 0.62, 2.0e5, releaseModel);
      } else {
        session = new SourceTermSession("mixture-solid-live", process, CLOCK);
        session.addSource("opening", "feed", 0.01, 0.62, 2.0e5, releaseModel);
      }
      List<SourceTermFrame> frames = session.runSteadyState();
      assertEquals(1, frames.size());
      assertTrue(frames.get(0).getStatus() == SourceTermFrame.Status.VALID
          || frames.get(0).getStatus() == SourceTermFrame.Status.VALID_WITH_WARNINGS, frames.get(0).toJson());
      SourceTermFrame.verifyEnvelope(frames.get(0).toJson());
      assertTrue(frames.get(0).toJson().contains("SOLID"));
      List<SourceTermFrame> dynamicFrames = session.step(0.25);
      assertEquals(1, dynamicFrames.size());
      assertTrue(
          dynamicFrames.get(0).getStatus() == SourceTermFrame.Status.VALID
              || dynamicFrames.get(0).getStatus() == SourceTermFrame.Status.VALID_WITH_WARNINGS,
          dynamicFrames.get(0).toJson());
      assertEquals(0.25, dynamicFrames.get(0).getSimulationTimeS(), 0.0);
      SourceTermFrame.verifyEnvelope(dynamicFrames.get(0).toJson());
      assertTrue(dynamicFrames.get(0).toJson().contains("SOLID"));
    }
  }

  /** Verifies caller configuration and all bounded applicability failures. */
  @Test
  void applicabilityFailuresReturnNoNumericPayload() {
    EquilibriumSelectedSolidReleaseModel model = new EquilibriumSelectedSolidReleaseModel("CO2",
        RESTRICTION_PRESSURE_PA);
    assertEquals("CO2", model.getSolidComponentName());
    assertEquals(RESTRICTION_PRESSURE_PA, model.getSolidFreeRestrictionPressurePa());
    assertThrows(IllegalArgumentException.class, () -> new EquilibriumSelectedSolidReleaseModel(" ", 1.0e5));
    ReleaseFlowResult pressureOrder = model.calculate(new ReleaseFlowRequest(mixture(0.70), 0.01, 0.62, 16.0e5));
    assertEquals(ReleaseFlowResult.Status.UNSUPPORTED, pressureOrder.getStatus());
    assertTrue(pressureOrder.getStations().isEmpty());
    assertThrows(IllegalStateException.class, pressureOrder::getMassFlowRateKgS);

    ReleaseFlowResult unchokedRestriction = new EquilibriumSelectedSolidReleaseModel("CO2", 55.0e5)
        .calculate(new ReleaseFlowRequest(mixture(0.70), 0.01, 0.62, 2.0e5));
    assertEquals(ReleaseFlowResult.Status.UNSUPPORTED, unchokedRestriction.getStatus());
    assertTrue(unchokedRestriction.getDiagnostics().get(0).getMessage().contains("choked restriction"));

    ReleaseFlowResult absent = new EquilibriumSelectedSolidReleaseModel("ethane", RESTRICTION_PRESSURE_PA)
        .calculate(new ReleaseFlowRequest(mixture(0.70), 0.01, 0.62, 2.0e5));
    assertEquals(ReleaseFlowResult.Status.UNSUPPORTED, absent.getStatus());
    assertTrue(absent.getStations().isEmpty());

    SystemInterface wet = mixture(0.70);
    wet.addComponent("water", 0.01);
    ReleaseFlowResult water = model.calculate(new ReleaseFlowRequest(wet, 0.01, 0.62, 2.0e5));
    assertEquals(ReleaseFlowResult.Status.UNSUPPORTED, water.getStatus());
    assertTrue(water.getDiagnostics().get(0).getMessage().contains("Water"));

    ReleaseFlowResult pipe = model.calculate(new ReleaseFlowRequest(mixture(0.70), 0.01, 0.62, 2.0e5, 10.0, 0.01));
    assertEquals(ReleaseFlowResult.Status.UNSUPPORTED, pipe.getStatus());
    assertTrue(pipe.getDiagnostics().get(0).getMessage().contains("Short-opening model"));
  }
}
