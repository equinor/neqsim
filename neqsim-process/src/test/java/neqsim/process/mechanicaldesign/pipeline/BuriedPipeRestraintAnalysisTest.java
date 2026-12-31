package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.CaseResult;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.CombinedCriterion;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.FrictionResponse;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.Input;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.LoadCase;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.PipeSection;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.Result;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.Soil;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.StressLimits;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Independent force equilibrium, strain integration and boundary tests for onshore buried restraint.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class BuriedPipeRestraintAnalysisTest {
  /** @return synthetic notebook-scale 24-inch X65 section with a declared nominal analysis wall */
  private PipeSection pipe() {
    return new PipeSection(0.6096, 0.01031, 448.0, 207000.0, 0.3, 11.7e-6, 7850.0,
        "Synthetic X65 example, nominal 10.31 mm analysis wall");
  }

  /**
   * @param lower lower coefficient
   * @param upper upper coefficient
   * @return explicit notebook normal-load model
   */
  private Soil soil(double lower, double upper) {
    return new Soil(1.2, 18000.0, 2.0, lower, upper, 1.0,
        "Synthetic project soil: gamma 18 kN/m3, H to centreline, 2*gamma*H*D normal load");
  }

  /**
   * @param criterion equivalent stress criterion
   * @return source-labelled synthetic operating limits
   */
  private StressLimits limits(CombinedCriterion criterion) {
    return new StressLimits("ASME_B31_8", "project-screening", 0.9, 0.9, criterion,
        "Explicit project factors; licensed code/edition verification remains open");
  }

  /** @return operation at 10 MPa and 45 K rise with an explicit 80 kg/m3 density */
  private LoadCase operation() {
    return new LoadCase("operation", 10.0, 50.0, 5.0, 80.0, 1.0,
        "Synthetic operation case; density is an explicit fixture input");
  }

  /**
   * @param ground soil envelope
   * @param loads cases
   * @param length available length
   * @return complete input
   */
  private Input input(Soil ground, List<LoadCase> loads, Double length) {
    return new Input(pipe(), ground, limits(CombinedCriterion.TRESCA), loads, 2.0e6, 0.1, length);
  }

  /** The force balances free and restrained wall loads; the soil displacement matches numerical strain integration. */
  @Test
  void notebookScaleExampleClosesForceAndStrainBalances() {
    CaseResult result = BuriedPipeRestraintAnalysis
        .analyze(input(soil(0.4, 0.4), Collections.singletonList(operation()), 1000.0)).getCases().get(0);
    assertEquals(295.635305528613, result.getHoopStressMPa(), 1e-10);
    assertEquals(-20.294908341416104, result.getLongitudinalStressMPa(), 1e-10);
    assertEquals(306.2874607419843, result.getVonMisesStressMPa(), 1e-10);
    assertEquals(315.9302138700291, result.getTrescaStressMPa(), 1e-10);
    assertEquals(3118468.468391537, result.getAnchorForceN(), 1e-7);
    assertEquals(0.10788375102364886, result.getLowerFriction().getSemiInfiniteEndMovementM(), 1e-12);
    assertEquals(0.0, (result.getLongitudinalStressMPa() - 0.3 * result.getHoopStressMPa()) / 207000.0 + 11.7e-6 * 45.0,
        1e-14);
    double freeWallForce = 10.0e6 * pipe().getBoreAreaM2();
    double buriedWallForce = result.getLongitudinalStressMPa() * 1.0e6 * pipe().getSteelAreaM2();
    assertEquals(freeWallForce - buriedWallForce, result.getAnchorForceN(), 1e-7);
    FrictionResponse response = result.getLowerFriction();
    double length = response.getVirtualAnchorLengthM();
    double dx = length / 100.0;
    double integral = 0.0;
    for (int i = 0; i <= 100; i++) {
      double force = result.getAnchorForceN() - response.getFrictionNPerM() * i * dx;
      double strain = force / (207000.0e6 * pipe().getSteelAreaM2());
      integral += (i == 0 || i == 100 ? 0.5 : 1.0) * strain * dx;
    }
    assertEquals(integral, response.getSemiInfiniteEndMovementM(), 1e-12);
    assertEquals(315.9302138700291 / (0.9 * 448.0), result.getChecks().get(1).getUtilization(), 1e-12);
  }

  /**
   * Lower friction increases both transition length and movement, without changing fully restrained reference stress.
   */
  @Test
  void frictionEnvelopeReproduces144And72MillimetreBounds() {
    CaseResult result = BuriedPipeRestraintAnalysis
        .analyze(input(soil(0.3, 0.6), Collections.singletonList(operation()), 1000.0)).getCases().get(0);
    assertEquals(0.14384500136486514, result.getLowerFriction().getSemiInfiniteEndMovementM(), 1e-12);
    assertEquals(0.07192250068243257, result.getUpperFriction().getSemiInfiniteEndMovementM(), 1e-12);
    assertEquals(2.0 * result.getUpperFriction().getVirtualAnchorLengthM(),
        result.getLowerFriction().getVirtualAnchorLengthM(), 1e-10);
    assertEquals(result.getUpperFriction().getFrictionNPerM(), 2.0 * result.getLowerFriction().getFrictionNPerM(),
        1e-8);
  }

  /** Cooling produces contraction; hydrotest and shut-in retain independent density and temperature inputs. */
  @Test
  void operationHydrotestShutinAndColdCasesRemainIndependent() {
    List<LoadCase> loads = Arrays.asList(operation(),
        new LoadCase("hydrotest", 12.5, 5.0, 5.0, 1000.0, 1.0, "Project water test case"),
        new LoadCase("shutin", 10.0, 8.0, 5.0, 80.0, 1.0, "Project ground-temperature case"),
        new LoadCase("minimum", 0.0, -20.0, 5.0, 0.0, 1.0, "Project minimum-temperature case"));
    List<CaseResult> results = BuriedPipeRestraintAnalysis.analyze(input(soil(0.3, 0.6), loads, 1000.0)).getCases();
    assertEquals(4, results.size());
    assertEquals(0.3 * results.get(1).getHoopStressMPa(), results.get(1).getLongitudinalStressMPa(), 1e-12);
    assertTrue(results.get(1).getNormalLoadNPerM() > results.get(0).getNormalLoadNPerM());
    assertTrue(results.get(2).getAnchorForceN() < results.get(0).getAnchorForceN());
    assertTrue(results.get(3).getLongitudinalStressMPa() > 0.0);
    assertTrue(results.get(3).getAnchorForceN() < 0.0);
    assertTrue(results.get(3).getLowerFriction().getSemiInfiniteEndMovementM() < 0.0);
    assertTrue(results.get(3).getLowerFriction().getVirtualAnchorLengthM() > 0.0);
  }

  /** Tresca must include the zero radial principal stress, not only the hoop-minus-axial difference. */
  @Test
  void equalInPlanePrincipalStressesDoNotProduceZeroTresca() {
    double hoop = 10.0 * 0.6096 / (2.0 * 0.01031);
    double delta = (0.3 * hoop - hoop) / (207000.0 * 11.7e-6);
    LoadCase cooling = new LoadCase("biaxial", 10.0, 5.0 + delta, 5.0, 80.0, 1.0, "Synthetic plane-stress identity");
    CaseResult result = BuriedPipeRestraintAnalysis
        .analyze(input(soil(0.4, 0.4), Collections.singletonList(cooling), 1000.0)).getCases().get(0);
    assertEquals(hoop, result.getLongitudinalStressMPa(), 1e-10);
    assertEquals(hoop, result.getTrescaStressMPa(), 1e-10);
    assertEquals(hoop, result.getVonMisesStressMPa(), 1e-10);
  }

  /** No finite transition is invented at zero friction, and inadequate length is a quantified referral. */
  @Test
  void zeroFrictionAndFiniteLengthCannotClaimFullRestraint() {
    Result result = BuriedPipeRestraintAnalysis
        .analyze(input(soil(0.0, 0.6), Collections.singletonList(operation()), 20.0));
    assertNull(result.getCases().get(0).getLowerFriction().getVirtualAnchorLengthM());
    assertNull(result.getCases().get(0).getLowerFriction().getSemiInfiniteEndMovementM());
    assertEquals("UNBOUNDED_ZERO_FRICTION", result.getCases().get(0).getLowerFriction().getApplicability());
    assertEquals("INSUFFICIENT_BURIED_LENGTH", result.getCases().get(0).getUpperFriction().getApplicability());
    assertTrue(result.getReferrals().stream().anyMatch(r -> r.getRule().contains("zero_friction")));
    assertTrue(result.getReferrals().stream().anyMatch(r -> r.getRule().contains("buried_length")));
    LoadCase unloaded = new LoadCase("unloaded", 0.0, 5.0, 5.0, 0.0, 1.0, "Zero-demand limit");
    CaseResult zero = BuriedPipeRestraintAnalysis
        .analyze(input(soil(0.0, 0.0), Collections.singletonList(unloaded), 20.0)).getCases().get(0);
    assertEquals(0.0, zero.getLowerFriction().getVirtualAnchorLengthM(), 0.0);
    assertEquals(0.0, zero.getLowerFriction().getSemiInfiniteEndMovementM(), 0.0);
  }

  /** A supplied angle convention, coating factor and normal-load multiplier remain explicit project choices. */
  @Test
  void interfaceAngleAndCoatingBasisAreReproducible() {
    Soil angles = Soil.fromFrictionAngles(1.2, 18000.0, 2.0, Math.toDegrees(Math.atan(0.3)),
        Math.toDegrees(Math.atan(0.6)), 0.5, "Explicit project interface angles and coating factor");
    CaseResult result = BuriedPipeRestraintAnalysis
        .analyze(input(angles, Collections.singletonList(operation()), 1000.0)).getCases().get(0);
    assertEquals(0.3, result.getLowerFriction().getFrictionCoefficient(), 1e-12);
    assertEquals(2.0 * 0.14384500136486514, result.getLowerFriction().getSemiInfiniteEndMovementM(), 1e-12);
    assertThrows(IllegalArgumentException.class, () -> Soil.fromFrictionAngles(1.2, 18000, 2, 30, 90, 1, "project"));
  }

  /** Native results are immutable, while generated JSON includes derived utilisations and explicit review limits. */
  @Test
  void jsonRoundTripRetainsProvenanceReferralsAndNullability() {
    List<LoadCase> loads = new ArrayList<LoadCase>(Collections.singletonList(operation()));
    Input input = input(soil(0.0, 0.6), loads, 1000.0);
    loads.clear();
    assertEquals(1, input.getCases().size());
    String json = new Gson().toJson(input.toMap());
    String response = BuriedPipeRestraintAnalysis.calculateJson(json);
    JsonObject report = JsonParser.parseString(response).getAsJsonObject();
    assertEquals("NOT_VERIFIED", report.get("codeConformityStatus").getAsString());
    assertTrue(report.get("engineeringApprovalRequired").getAsBoolean());
    assertTrue(report.getAsJsonArray("referrals").size() >= 2);
    JsonObject result = report.getAsJsonArray("cases").get(0).getAsJsonObject();
    assertTrue(result.getAsJsonObject("lowerFriction").get("virtualAnchorLengthM").isJsonNull());
    assertTrue(result.getAsJsonArray("checks").get(1).getAsJsonObject().has("utilization"));
    assertFalse(response.contains("NaN"));
    assertFalse(response.contains("Infinity"));
    assertThrows(UnsupportedOperationException.class, () -> input.getCases().clear());
    assertThrows(UnsupportedOperationException.class,
        () -> BuriedPipeRestraintAnalysis.analyze(input).getCases().clear());
    JsonObject bad = JsonParser.parseString(json).getAsJsonObject();
    bad.addProperty("unknownPressureBasis", 10.0);
    assertThrows(IllegalArgumentException.class, () -> BuriedPipeRestraintAnalysis.calculateJson(bad.toString()));
    assertEquals(response, BuriedPipeRestraintAnalysis.calculateJson(json));
  }

  /** A calculated process outlet supplies temperatures, density and pressure without a second process run. */
  @Test
  void processOutletAndProfileAdaptersPreserveModelState() {
    SystemSrkEos fluid = new SystemSrkEos(323.15, 100.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("restraint feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    PipeBeggsAndBrills model = new PipeBeggsAndBrills("restraint source", feed);
    model.setLength(1000.0);
    model.setDiameter(0.6);
    model.setNumberOfIncrements(2);
    model.run();
    double temperature = model.getOutletStream().getTemperature("C");
    double pressure = model.getOutletStream().getPressure("MPa");
    LoadCase load = BuriedPipeRestraintAnalysis.fromPipeOutlet("model outlet", model, 0.1, 5.0, 1.0,
        "Calculated synthetic process outlet and explicit unity strength factor");
    assertEquals(temperature - 5.0, load.getTemperatureChangeK(), 1e-12);
    assertEquals(pressure - 0.1, (double) load.toMap().get("pressureMPa"), 1e-12);
    assertEquals(temperature, model.getOutletStream().getTemperature("C"), 0.0);
    assertEquals(pressure, model.getOutletStream().getPressure("MPa"), 0.0);
    double[] profile = model.getTemperatureProfile();
    List<LoadCase> cases = BuriedPipeRestraintAnalysis.fromTemperatureProfile("profile", profile, 10.0, 5.0, 80.0, 1.0,
        "Uniform-case sensitivities from the current process temperature profile");
    assertEquals(profile.length, cases.size());
    double original = cases.get(0).getTemperatureChangeK();
    profile[0] = 1.0;
    assertEquals(original, cases.get(0).getTemperatureChangeK(), 0.0);
  }

  /** Incomplete/invalid geometry, factors and soil ordering fail before producing numeric acceptance. */
  @Test
  void invalidEngineeringInputsAreRejected() {
    assertThrows(IllegalArgumentException.class,
        () -> new PipeSection(0.6, 0.3, 448, 207000, 0.3, 11e-6, 7850, "fixture"));
    assertThrows(IllegalArgumentException.class, () -> new Soil(1.2, 18000, 2, 0.6, 0.3, 1, "fixture"));
    assertThrows(IllegalArgumentException.class,
        () -> new StressLimits("ASME_B31_3", "project", 0.9, 0.9, CombinedCriterion.TRESCA, "fixture"));
    assertThrows(IllegalArgumentException.class, () -> new LoadCase("cold", 10, -274, 5, 80, 1, "fixture"));
    assertThrows(IllegalArgumentException.class,
        () -> input(soil(0.3, 0.6), Arrays.asList(operation(), operation()), 1000.0));
    assertThrows(IllegalArgumentException.class, () -> new Soil(1.2, 18000, 2, 0.3, 0.6, 1, " "));
  }
}
