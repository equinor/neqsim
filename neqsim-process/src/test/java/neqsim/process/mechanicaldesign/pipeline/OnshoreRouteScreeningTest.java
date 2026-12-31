package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.engineering.calculation.EngineeringCalculationContext;
import neqsim.process.engineering.calculation.EngineeringCalculationResult;
import neqsim.process.engineering.calculation.EngineeringCalculationResult.Status;
import neqsim.process.mechanicaldesign.pipeline.OnshoreCrossingInput.CrossingType;

/**
 * Independent crossing examples, exact mass/beam references and route input-boundary regressions.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class OnshoreRouteScreeningTest {
  private static final double PSI_TO_MPA = 0.006894757293168361;
  private static final double INCH_TO_M = 0.0254;
  private static final double LBF_TO_N = 4.4482216152605;

  /** Verifies the published API RP 1102 Annex B.1 highway example with its rounded chart inputs. */
  @Test
  void matchesPublishedHighwayCrossingExample() {
    EngineeringCalculationResult<OnshoreRouteAssessment> result = OnshoreRouteScreeningCalculator.assessCrossing(
        crossing(CrossingType.HIGHWAY).build(), EngineeringCalculationContext.builder().designCaseId("API-B1").build());
    assertEquals(Status.CALCULATED_REVIEW_REQUIRED, result.getStatus());
    assertEquals("API-B1", result.getContext().getDesignCaseId());
    assertTrue(result.getReadiness().requiresReview());
    OnshoreRouteAssessment value = result.getValue();
    // Published integer-psi outputs have rounded chart and pressure inputs: use a two-psi allowance.
    assertEquals(3219.0, q(value, "earthHoopStressMPa") / PSI_TO_MPA, 2.0);
    assertEquals(1444.0, q(value, "liveHoopStressRangeMPa") / PSI_TO_MPA, 2.0);
    assertEquals(1020.0, q(value, "liveLongitudinalStressRangeMPa") / PSI_TO_MPA, 2.0);
    assertEquals(25000.0, q(value, "pressureHoopStressMPa") / PSI_TO_MPA, 1.0e-9);
    assertEquals(25500.0, q(value, "barlowHoopStressMPa") / PSI_TO_MPA, 1.0e-9);
    assertEquals(29663.0, q(value, "principalHoopStressMPa") / PSI_TO_MPA, 3.0);
    assertEquals(9486.0, q(value, "principalLongitudinalStressMPa") / PSI_TO_MPA, 2.0);
    assertEquals(-1000.0, q(value, "principalRadialStressMPa") / PSI_TO_MPA, 1.0e-12);
    assertEquals(26994.0, q(value, "effectiveStressMPa") / PSI_TO_MPA, 3.0);
    assertEquals(4, value.getChecks().size());
    assertTrue(value.allConstraintsSatisfied());
    assertEquals("API RP 1102 Annex B.1, Figures 3-5", value.getProvenance().get("earthFactors"));
    assertTrue(check(value, "girth-weld-fatigue").getReference().contains("equation 17"));
  }

  /** Verifies that the published Annex B.2 initial railway wall fails effective stress. */
  @Test
  void retainsPublishedRailwayFailure() {
    OnshoreRouteAssessment value = crossingValue(crossing(CrossingType.RAILWAY));
    assertEquals(8634.0, q(value, "liveHoopStressRangeMPa") / PSI_TO_MPA, 2.0);
    assertEquals(7427.0, q(value, "liveLongitudinalStressRangeMPa") / PSI_TO_MPA, 2.0);
    assertEquals(36853.0, q(value, "principalHoopStressMPa") / PSI_TO_MPA, 3.0);
    assertEquals(15893.0, q(value, "principalLongitudinalStressMPa") / PSI_TO_MPA, 2.0);
    assertEquals(32845.0, q(value, "effectiveStressMPa") / PSI_TO_MPA, 3.0);
    assertFalse(check(value, "effective-stress").isPassing());
    assertTrue(check(value, "barlow-pressure-stress").isPassing());
    assertTrue(check(value, "girth-weld-fatigue").isPassing());
    assertTrue(check(value, "longitudinal-weld-fatigue").isPassing());
    assertFalse(value.allConstraintsSatisfied());
  }

  /** Separates peak multi-track principal stresses from the API single-track fatigue ranges. */
  @Test
  void appliesRailwayFatigueTrackAndWeldPositionCorrections() {
    OnshoreRouteAssessment base = crossingValue(crossing(CrossingType.RAILWAY));
    OnshoreRouteAssessment revised = crossingValue(
        crossing(CrossingType.RAILWAY).railwayFactors(2.0, 3.0, 0.5, "Synthetic track and weld-position sensitivity"));
    assertEquals(q(base, "liveHoopStressRangeMPa") * 2.0 / 1.11, q(revised, "liveHoopStressRangeMPa"), 1.0e-12);
    assertEquals(q(base, "liveLongitudinalStressRangeMPa") * 3.0, q(revised, "liveLongitudinalStressRangeMPa"),
        1.0e-12);
    assertEquals(q(base, "girthWeldStressRangeMPa") * 0.5, q(revised, "girthWeldStressRangeMPa"), 1.0e-12);
    assertEquals(q(base, "longitudinalWeldStressRangeMPa"), q(revised, "longitudinalWeldStressRangeMPa"), 1.0e-12);
  }

  /** Checks the sign of restrained heating and cooling without mixing thermal stress into cyclic traffic stress. */
  @Test
  void preservesSignedCrossingThermalStressAndIndependentFatigue() {
    OnshoreRouteAssessment base = crossingValue(crossing(CrossingType.HIGHWAY));
    OnshoreRouteAssessment hot = crossingValue(crossing(CrossingType.HIGHWAY).loads(1000.0 * PSI_TO_MPA, 50.0,
        10000.0 * LBF_TO_N, 144.0 * INCH_TO_M * INCH_TO_M, "Hot case"));
    OnshoreRouteAssessment cold = crossingValue(crossing(CrossingType.HIGHWAY).loads(1000.0 * PSI_TO_MPA, -50.0,
        10000.0 * LBF_TO_N, 144.0 * INCH_TO_M * INCH_TO_M, "Cold case"));
    double shift = 30.0e6 * PSI_TO_MPA * 11.7e-6 * 50.0;
    assertEquals(-shift, q(hot, "thermalLongitudinalStressMPa"), 1.0e-12);
    assertEquals(shift, q(cold, "thermalLongitudinalStressMPa"), 1.0e-12);
    assertEquals(q(base, "principalLongitudinalStressMPa") - shift, q(hot, "principalLongitudinalStressMPa"), 1.0e-12);
    assertEquals(q(base, "girthWeldStressRangeMPa"), q(hot, "girthWeldStressRangeMPa"), 0.0);
  }

  /** Rejects incomplete factors, mismatched configurations and physically impossible geometry. */
  @Test
  void blocksCrossingInputsWithoutRequiredBoundsAndSources() {
    assertEquals(Status.BLOCKED, OnshoreRouteScreeningCalculator.assessCrossing(null).getStatus());
    assertEquals(Status.BLOCKED, OnshoreRouteScreeningCalculator
        .assessCrossing(OnshoreCrossingInput.builder(CrossingType.HIGHWAY).build()).getStatus());
    assertCrossingBlocked(crossing(CrossingType.HIGHWAY).equationBasis("unverified edition"));
    assertCrossingBlocked(crossing(CrossingType.HIGHWAY).earthFactors(3024.0, 1.09, 1.11, ""));
    assertCrossingBlocked(crossing(CrossingType.HIGHWAY).railwayFactors(1.0, 1.0, 1.0, "Wrong configuration"));
    assertCrossingBlocked(crossing(CrossingType.HIGHWAY).geometry(0.3, 0.15, 1.0, 0.4, "Solid section"));
    assertCrossingBlocked(crossing(CrossingType.HIGHWAY).geometry(0.3, 0.01, 1.0, 0.2, "Undersize bore"));
    assertCrossingBlocked(
        crossing(CrossingType.HIGHWAY).material(300.0, 200000.0, 0.5, 1.2e-5, "Invalid Poisson ratio"));
    assertCrossingBlocked(crossing(CrossingType.RAILWAY).railwayFactors(1.0, 0.0, 1.0, "Invalid divisor"));
    assertCrossingBlocked(crossing(CrossingType.HIGHWAY).limits(1.01, 1.0, 1.0, 80.0, 120.0, "Invalid factor"));
  }

  /** Checks a freshwater case against independently evaluated 45-digit decimal annular-volume balances. */
  @Test
  void matchesIndependentBuoyancyAndRestraintReference() {
    OnshoreRouteAssessment value = buoyancyValue(buoyancy());
    assertEquals(0.0153938040025899869, q(value, "steelAreaM2"), 1.0e-16);
    assertEquals(0.180955736846772091, q(value, "internalAreaM2"), 1.0e-15);
    assertEquals(125.344991568885045, q(value, "dryMassKgPerM"), 1.0e-11);
    assertEquals(1972.02125066125307, q(value, "buoyantForceNPerM"), 1.0e-10);
    assertEquals(1229.21446156900653, q(value, "emptyWeightNPerM"), 1.0e-10);
    assertEquals(3003.78403831740405, q(value, "waterFilledWeightNPerM"), 1.0e-10);
    assertEquals(-742.806789092246546, q(value, "emptyNetDownwardForceNPerM"), 1.0e-10);
    assertEquals(940.008914158371853, q(value, "emptyAdditionalDesignRestraintNPerM"), 1.0e-10);
    assertEquals(0.0299621975868117524, q(value, "emptyRequiredTotalConcreteThicknessM"), 1.0e-14);
    assertEquals(21.2763939775047900, q(value, "emptyMaximumAnchorSpacingM"), 1.0e-12);
    assertEquals(26559.6770833333333, q(value, "emptySetOnWeightDesignContributionN"), 1.0e-9);
    assertEquals(28.2547076770152660, q(value, "emptyMaximumSetOnWeightSpacingM"), 1.0e-12);
    assertFalse(check(value, "empty-buoyancy").isPassing());
    assertTrue(check(value, "waterFilled-buoyancy").isPassing());
    assertNull(value.getQuantities().get("waterFilledMaximumAnchorSpacingM"));
    assertFalse(value.getDecisions().get("waterFilledAdditionalRestraintRequired"));
  }

  /** Confirms continuous total-thickness sizing, its numerical boundary, and an explicit fabrication-limit failure. */
  @Test
  void sizesConcreteWithoutSteppingOrReportingAnUnmetCapAsSuccess() {
    double needed = q(buoyancyValue(buoyancy()), "emptyRequiredTotalConcreteThicknessM");
    OnshoreRouteAssessment boundary = buoyancyValue(buoyancy().geometry(0.5, 0.01, 0.003, needed, 0.15, "Boundary"));
    assertEquals(1.1, q(boundary, "emptyAchievedSafetyFactor"), 1.0e-13);
    assertEquals(needed, q(boundary, "emptyRequiredTotalConcreteThicknessM"), 1.0e-15);
    OnshoreRouteAssessment below = buoyancyValue(buoyancy().geometry(0.5, 0.01, 0.003, needed - 1.0e-6, 0.15, "Below"));
    OnshoreRouteAssessment above = buoyancyValue(buoyancy().geometry(0.5, 0.01, 0.003, needed + 1.0e-6, 0.15, "Above"));
    assertFalse(check(below, "empty-buoyancy").isPassing());
    assertTrue(above.allConstraintsSatisfied());
    OnshoreRouteAssessment capped = buoyancyValue(
        buoyancy().geometry(0.5, 0.01, 0.003, 0.005, 0.005, "Fabrication limit"));
    assertEquals(needed, q(capped, "emptyRequiredTotalConcreteThicknessM"), 1.0e-15);
    assertFalse(capped.getDecisions().get("emptyConcreteTargetWithinThicknessLimit"));
    assertFalse(capped.getDecisions().get("emptyTargetMetAtMaximumConcreteThickness"));
    assertFalse(capped.allConstraintsSatisfied());
  }

  /** Treats concrete and set-on weights that displace too much water as infeasible options. */
  @Test
  void detectsDensityLimitedConcreteAndSetOnWeightTargets() {
    OnshoreRouteAssessment value = buoyancyValue(buoyancy().materials(7850.0, 950.0, 1100.0, "Low density concrete")
        .restraints(5000.0, 1100.0, 0.0, "Neutral design contribution"));
    assertNull(value.getQuantities().get("emptyRequiredTotalConcreteThicknessM"));
    assertFalse(value.getDecisions().get("emptyConcreteTargetHasFiniteSolution"));
    assertFalse(value.getDecisions().get("emptyConcreteTargetWithinThicknessLimit"));
    assertFalse(value.getDecisions().get("emptySetOnWeightOptionAvailable"));
    assertFalse(value.getDecisions().get("emptyAnchorOptionAvailable"));
    assertNull(value.getQuantities().get("emptyMaximumSetOnWeightSpacingM"));
    assertNull(value.getQuantities().get("emptyMaximumAnchorSpacingM"));
    assertTrue(value.getLimitations().stream().anyMatch(s -> s.contains("density does not exceed")));
    // The filled case needs no concrete, even though more of this material cannot improve the design ratio.
    assertEquals(0.0, q(value, "waterFilledRequiredTotalConcreteThicknessM"), 0.0);
  }

  /** Distinguishes fresh and salt water and refuses missing zero-valued optional restraints. */
  @Test
  void usesExplicitWaterDensityAndRequiresExplicitRestraintOptions() {
    OnshoreRouteAssessment fresh = buoyancyValue(buoyancy());
    OnshoreRouteAssessment salt = buoyancyValue(buoyancy().water(1025.0, 1000.0, "Seawater site"));
    assertEquals(1.025 * q(fresh, "buoyantForceNPerM"), q(salt, "buoyantForceNPerM"), 1.0e-10);
    assertTrue(q(salt, "emptyRequiredTotalConcreteThicknessM") > q(fresh, "emptyRequiredTotalConcreteThicknessM"));
    assertEquals(Status.BLOCKED, OnshoreRouteScreeningCalculator.assessBuoyancy(null).getStatus());
    assertEquals(Status.BLOCKED,
        OnshoreRouteScreeningCalculator.assessBuoyancy(OnshoreBuoyancyInput.builder().build()).getStatus());
    assertEquals(Status.BLOCKED, OnshoreRouteScreeningCalculator
        .assessBuoyancy(buoyancy().restraints(0.0, 2400.0, 0.0, "Inconsistent option").build()).getStatus());
    assertEquals(Status.BLOCKED, OnshoreRouteScreeningCalculator
        .assessBuoyancy(buoyancy().safetyFactor(0.9, "Invalid target").build()).getStatus());
    assertEquals(Status.BLOCKED,
        OnshoreRouteScreeningCalculator
            .assessBuoyancy(buoyancy().geometry(0.5, 0.01, 0.003, 0.2, 0.15, "Outside fabrication range").build())
            .getStatus());
  }

  /** Verifies crest equilibrium and cover sizing with an independent 45-digit decimal beam reference. */
  @Test
  void matchesIndependentElasticOverbendReference() {
    OnshoreRouteAssessment value = upheavalValue(upheaval());
    assertEquals(0.000958415774192612168, q(value, "secondMomentM4"), 1.0e-17);
    assertEquals(198392065.257870719, q(value, "bendingRigidityNM2"), 1.0e-6);
    assertEquals(0.00236870505626144607, q(value, "crestCurvaturePerM"), 1.0e-17);
    assertEquals(14212.2303375686764, q(value, "compressionUpliftNPerM"), 1.0e-9);
    assertEquals(7420.87324612902953, q(value, "elasticRestoringForceNPerM"), 1.0e-9);
    assertEquals(6791.35709143964688, q(value, "mechanicalUpliftNPerM"), 1.0e-9);
    assertEquals(1.17686592457347327, q(value, "requiredCoverDepthM"), 1.0e-13);
    assertEquals(0.981882952979226056, check(value, "upheaval-cover-weight").getUtilization(), 1.0e-13);
    assertTrue(value.allConstraintsSatisfied());
    assertTrue(value.getLimitations().stream().anyMatch(s -> s.contains("initially straight stress-free")));
  }

  /** Exercises the cover pass/fail boundary, force threshold and signed submerged pipe weight. */
  @Test
  void distinguishesUpheavalBoundaryAndBuoyantPipeDemand() {
    OnshoreRouteAssessment base = upheavalValue(upheaval());
    assertFalse(upheavalValue(upheaval().geometry(0.6, 0.012, 1.17, 0.65, "Reduced cover")).allConstraintsSatisfied());
    double eulerForce = q(base, "bendingRigidityNM2") * Math.PI * Math.PI / (25.0 * 25.0);
    assertEquals(0.0,
        q(upheavalValue(upheaval().forceAndProfile(eulerForce, 0.15, 25.0, "Threshold")), "mechanicalUpliftNPerM"),
        1.0e-8);
    OnshoreRouteAssessment straight = upheavalValue(
        upheaval().forceAndProfile(6.0e6, 0.0, 25.0, "Zero modeled imperfection").resistance(10000.0, -500.0, 1.2,
            "Buoyant pipe"));
    assertEquals(0.0, q(straight, "mechanicalUpliftNPerM"), 0.0);
    assertEquals(500.0, q(straight, "designUpliftDemandNPerM"), 0.0);
    assertEquals(500.0 / 6500.0, q(straight, "requiredCoverDepthM"), 1.0e-15);
    assertEquals(7800.0, q(straight, "totalDownwardResistanceNPerM"), 1.0e-10);
  }

  /** Blocks unsupported initial-curvature models, tensile-force sign mistakes and the small-slope domain violation. */
  @Test
  void blocksUnsupportedUpheavalModelsAndBounds() {
    assertEquals(Status.BLOCKED, OnshoreRouteScreeningCalculator.assessUpheaval(null).getStatus());
    assertEquals(Status.BLOCKED,
        OnshoreRouteScreeningCalculator.assessUpheaval(OnshoreUpheavalInput.builder().build()).getStatus());
    assertEquals(Status.BLOCKED,
        OnshoreRouteScreeningCalculator
            .assessUpheaval(
                upheaval().elasticModel("STRESS_FREE_CURVED_PIPE", 207.0e9, "Different intrinsic curvature").build())
            .getStatus());
    assertEquals(Status.BLOCKED, OnshoreRouteScreeningCalculator
        .assessUpheaval(upheaval().forceAndProfile(-1.0e6, 0.15, 25.0, "Tension sign error").build()).getStatus());
    assertEquals(Status.BLOCKED, OnshoreRouteScreeningCalculator
        .assessUpheaval(upheaval().forceAndProfile(6.0e6, 1.0, 25.0, "Steep profile").build()).getStatus());
    assertEquals(Status.BLOCKED, OnshoreRouteScreeningCalculator
        .assessUpheaval(upheaval().geometry(0.6, 0.012, 0.0, 0.65, "No cover").build()).getStatus());
  }

  /** Reports overflow without a partly valid assessment or non-finite public output. */
  @Test
  void failsUnrepresentableNumericsWithoutPartialResults() {
    EngineeringCalculationResult<OnshoreRouteAssessment> result = OnshoreRouteScreeningCalculator.assessCrossing(
        crossing(CrossingType.HIGHWAY).earthFactors(Double.MAX_VALUE, 2.0, 1.11, "Overflow probe").build());
    assertEquals(Status.FAILED, result.getStatus());
    assertNull(result.getValue());
    EngineeringCalculationResult<OnshoreRouteAssessment> incomplete = OnshoreRouteScreeningCalculator
        .assessUpheaval(OnshoreUpheavalInput.builder().build());
    String serialized = new Gson().toJson(incomplete.toMap());
    assertFalse(serialized.contains("NaN"));
    assertFalse(serialized.contains("Infinity"));
  }

  /** Ensures JSON adapters expose actual plain maps and the same numerics as their typed assessments. */
  @Test
  void jsonAdaptersUseTypedAssessmentsAndRetainSources() {
    Map<String, Object> crossing = OnshoreRouteScreening.calculateCrossing(crossingJson());
    Map<String, Object> buoyancy = OnshoreRouteScreening.calculateBuoyancy(buoyancyJson());
    Map<String, Object> upheaval = OnshoreRouteScreening.calculateUpheaval(upheavalJson());
    assertEquals(JsonParser.parseString(new GsonBuilder().serializeNulls().create().toJson(crossing)),
        JsonParser.parseString(OnshoreRouteScreening.calculateCrossingJson(crossingJson())));
    assertEquals(JsonParser.parseString(new GsonBuilder().serializeNulls().create().toJson(buoyancy)),
        JsonParser.parseString(OnshoreRouteScreening.calculateBuoyancyJson(buoyancyJson())));
    assertEquals(JsonParser.parseString(new GsonBuilder().serializeNulls().create().toJson(upheaval)),
        JsonParser.parseString(OnshoreRouteScreening.calculateUpheavalJson(upheavalJson())));
    for (Map<String, Object> result : Arrays.asList(crossing, buoyancy, upheaval)) {
      assertEquals("CALCULATED_REVIEW_REQUIRED", result.get("status"));
      assertTrue(result.get("value") instanceof Map);
      assertEquals(Boolean.TRUE, result.get("engineeringApprovalRequired"));
      JsonObject roundtrip = JsonParser.parseString(new Gson().toJson(result)).getAsJsonObject();
      assertEquals("route-doc-case", roundtrip.getAsJsonObject("context").get("designCaseId").getAsString());
      assertTrue(roundtrip.getAsJsonObject("value").getAsJsonArray("checks").size() > 0);
    }
    JsonObject buoyancyValue = JsonParser.parseString(new Gson().toJson(buoyancy)).getAsJsonObject()
        .getAsJsonObject("value");
    assertEquals(0.0299621975868117524,
        buoyancyValue.getAsJsonObject("quantities").get("emptyRequiredTotalConcreteThicknessM").getAsDouble(), 1.0e-14);
    assertEquals("Synthetic geometry", buoyancyValue.getAsJsonObject("provenance").get("geometry").getAsString());
  }

  /** Checks schema typos, missing values, duplicate names, coercions, comments, arrays, trailing input and depth. */
  @Test
  void jsonBoundaryRejectsAmbiguousAndUnboundedInputs() {
    String valid = buoyancyJson();
    assertThrows(IllegalArgumentException.class,
        () -> OnshoreRouteScreening.calculateBuoyancy(valid.replace("wallThicknessM", "wallThicknesM")));
    assertThrows(IllegalArgumentException.class,
        () -> OnshoreRouteScreening.calculateBuoyancy(valid.replace("\"value\":1.1,", "")));
    assertThrows(IllegalArgumentException.class,
        () -> OnshoreRouteScreening.calculateBuoyancy(valid.replace("\"value\":1.1", "\"value\":\"1.1\"")));
    assertThrows(IllegalArgumentException.class,
        () -> OnshoreRouteScreening.calculateBuoyancy(valid.replace("\"value\":1.1", "\"value\":true")));
    assertThrows(IllegalArgumentException.class,
        () -> OnshoreRouteScreening.calculateBuoyancy(valid.replace("\"value\":1.1", "\"value\":null")));
    IllegalArgumentException duplicate = assertThrows(IllegalArgumentException.class,
        () -> OnshoreRouteScreening.calculateBuoyancy(valid.replace("\"value\":1.1", "\"value\":1.1,\"value\":1.2")));
    assertTrue(duplicate.getMessage().contains("Duplicate"));
    assertThrows(IllegalArgumentException.class, () -> OnshoreRouteScreening.calculateBuoyancy(valid + "{}"));
    assertThrows(IllegalArgumentException.class, () -> OnshoreRouteScreening.calculateBuoyancy("/*comment*/" + valid));
    assertThrows(IllegalArgumentException.class,
        () -> OnshoreRouteScreening.calculateBuoyancy(valid.replace("\"value\":1.1", "\"value\":NaN")));
    assertThrows(IllegalArgumentException.class,
        () -> OnshoreRouteScreening.calculateBuoyancy(valid.replace("\"value\":1.1", "\"value\":1e999")));
    assertThrows(IllegalArgumentException.class, () -> OnshoreRouteScreening.calculateBuoyancy("[]"));
    assertThrows(IllegalArgumentException.class,
        () -> OnshoreRouteScreening.calculateBuoyancy("{\"a\":{\"b\":{\"c\":1}}}"));
    StringBuilder oversized = new StringBuilder();
    for (int i = 0; i < 17000; i++) {
      oversized.append(' ');
    }
    assertThrows(IllegalArgumentException.class, () -> OnshoreRouteScreening.calculateBuoyancy(oversized.toString()));
    assertThrows(IllegalArgumentException.class, () -> OnshoreRouteScreening.calculateBuoyancy(null));
  }

  /** Preserves a typed BLOCKED domain result after valid JSON syntax passes the adapter. */
  @Test
  void jsonBoundaryPreservesNumericalReadinessFailures() {
    Map<String, Object> result = OnshoreRouteScreening
        .calculateBuoyancy(buoyancyJson().replace("\"value\":1.1", "\"value\":0.9"));
    assertEquals("BLOCKED", result.get("status"));
    assertNull(result.get("value"));
    assertTrue(new Gson().toJson(result).contains("requiredSafetyFactor"));
    assertThrows(IllegalArgumentException.class, () -> OnshoreRouteScreening
        .calculateCrossing(crossingJson().replace("\"pavementFactor\":1.0", "\"hoopTrackFactor\":1.0")));
  }

  /**
   * Verifies immutable input snapshots, result maps and Java serialization.
   *
   * @throws Exception if the serialization contract fails
   */
  @Test
  void snapshotsRemainImmutableAndSerializable() throws Exception {
    OnshoreBuoyancyInput.Builder builder = buoyancy();
    OnshoreBuoyancyInput input = builder.build();
    builder.water(1025.0, 1000.0, "Later project change");
    assertEquals(1000.0, input.getExternalWaterDensityKgM3(), 0.0);
    OnshoreRouteAssessment value = OnshoreRouteScreeningCalculator.assessBuoyancy(input).getValue();
    assertThrows(UnsupportedOperationException.class, () -> value.getQuantities().put("tampered", 0.0));
    assertThrows(UnsupportedOperationException.class, () -> input.getReferences().put("water", "tampered"));
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(value);
    }
    try (ObjectInputStream stream = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      OnshoreRouteAssessment restored = (OnshoreRouteAssessment) stream.readObject();
      assertEquals(value.getQuantities(), restored.getQuantities());
      assertEquals(value.getProvenance(), restored.getProvenance());
      assertEquals(value.allConstraintsSatisfied(), restored.allConstraintsSatisfied());
    }
  }

  /** Runs the complete Java snippet in the route-screening guide. */
  @Test
  void documentationExampleUsesExplicitInputsAndReportsTheEmptyCase() {
    OnshoreBuoyancyInput input = OnshoreBuoyancyInput.builder()
        .geometry(0.5, 0.01, 0.003, 0.0, 0.15, "Synthetic geometry")
        .materials(7850.0, 950.0, 3000.0, "Synthetic dry bulk densities")
        .water(1000.0, 1000.0, "Freshwater site and water fill")
        .safetyFactor(1.1, "Illustrative project stability criterion")
        .restraints(5000.0, 2400.0, 20000.0, "Illustrative weight and design anchor capacity").build();
    EngineeringCalculationResult<OnshoreRouteAssessment> result = OnshoreRouteScreeningCalculator.assessBuoyancy(input);
    OnshoreRouteAssessment assessment = result.getValue();
    double requiredConcreteM = assessment.getQuantities().get("emptyRequiredTotalConcreteThicknessM");
    assertEquals(Status.CALCULATED_REVIEW_REQUIRED, result.getStatus());
    assertEquals(0.0299621975868117524, requiredConcreteM, 1.0e-14);
    assertFalse(assessment.allConstraintsSatisfied());
  }

  /**
   * @param type load arrangement
   * @return API Annex B input builder retaining published factor provenance
   */
  private static OnshoreCrossingInput.Builder crossing(CrossingType type) {
    OnshoreCrossingInput.Builder b = OnshoreCrossingInput.builder(type)
        .equationBasis(OnshoreCrossingInput.EQUATION_BASIS)
        .geometry(12.75 * INCH_TO_M, 0.25 * INCH_TO_M, 6.0 * 0.3048, 14.8 * INCH_TO_M, "API RP 1102 Annex B geometry")
        .material(42000.0 * PSI_TO_MPA, 30.0e6 * PSI_TO_MPA, 0.30, 11.7e-6, "API RP 1102 Annex B steel")
        .loads(1000.0 * PSI_TO_MPA, 0.0, type == CrossingType.HIGHWAY ? 10000.0 * LBF_TO_N : 13.9 * PSI_TO_MPA * 1.0e6,
            type == CrossingType.HIGHWAY ? 144.0 * INCH_TO_M * INCH_TO_M : 1.0,
            "Annex B footprint load; rail rounded 13.9 psi")
        .soil("Loose sand", 0.069 * LBF_TO_N / (INCH_TO_M * INCH_TO_M * INCH_TO_M), 500.0 * PSI_TO_MPA,
            10000.0 * PSI_TO_MPA, "API RP 1102 Annex B soil; rounded 0.069 lbf/in3")
        .earthFactors(3024.0, 1.09, 1.11, "API RP 1102 Annex B.1, Figures 3-5")
        .limits(0.72, 1.0, 1.0, 12000.0 * PSI_TO_MPA, 21000.0 * PSI_TO_MPA, "API RP 1102 Annex B X42 ERW limits");
    return type == CrossingType.HIGHWAY
        ? b.liveLoadFactors(14.3, 0.99, 9.9, 1.01, 1.47, "API RP 1102 Annex B.1, Figures 7,14-17").highwayFactors(1.0,
            1.0, "API RP 1102 Annex B.1, flexible pavement, tandem axles")
        : b.liveLoadFactors(332.0, 0.98, 317.0, 0.98, 1.72, "API RP 1102 Annex B.2, Figures 7-13").railwayFactors(1.11,
            1.0, 1.0, "API RP 1102 Annex B.2, two tracks; girth weld at track");
  }

  /** @return independently evaluated freshwater buoyancy case builder */
  private static OnshoreBuoyancyInput.Builder buoyancy() {
    return OnshoreBuoyancyInput.builder().geometry(0.5, 0.01, 0.003, 0.0, 0.15, "Synthetic geometry")
        .materials(7850.0, 950.0, 3000.0, "Synthetic densities").water(1000.0, 1000.0, "Freshwater")
        .safetyFactor(1.1, "Synthetic criterion").restraints(5000.0, 2400.0, 20000.0, "Synthetic restraint options");
  }

  /** @return independently evaluated elastic overbend case builder */
  private static OnshoreUpheavalInput.Builder upheaval() {
    return OnshoreUpheavalInput.builder().geometry(0.6, 0.012, 1.2, 0.65, "Synthetic surveyed section")
        .elasticModel(OnshoreUpheavalInput.PROFILE_BASIS, 207.0e9, "Initially straight elastic pinned half-sine")
        .forceAndProfile(6.0e6, 0.15, 25.0, "Synthetic effective compression and profile")
        .resistance(10000.0, 500.0, 1.2, "Effective weight prism and project load factor");
  }

  /**
   * @param builder crossing case
   * @return calculated assessment after checking status
   */
  private static OnshoreRouteAssessment crossingValue(OnshoreCrossingInput.Builder builder) {
    EngineeringCalculationResult<OnshoreRouteAssessment> result = OnshoreRouteScreeningCalculator
        .assessCrossing(builder.build());
    assertEquals(Status.CALCULATED_REVIEW_REQUIRED, result.getStatus(), result.getMessage());
    return result.getValue();
  }

  /**
   * @param builder buoyancy case
   * @return calculated assessment after checking status
   */
  private static OnshoreRouteAssessment buoyancyValue(OnshoreBuoyancyInput.Builder builder) {
    EngineeringCalculationResult<OnshoreRouteAssessment> result = OnshoreRouteScreeningCalculator
        .assessBuoyancy(builder.build());
    assertEquals(Status.CALCULATED_REVIEW_REQUIRED, result.getStatus(), result.getMessage());
    return result.getValue();
  }

  /**
   * @param builder upheaval case
   * @return calculated assessment after checking status
   */
  private static OnshoreRouteAssessment upheavalValue(OnshoreUpheavalInput.Builder builder) {
    EngineeringCalculationResult<OnshoreRouteAssessment> result = OnshoreRouteScreeningCalculator
        .assessUpheaval(builder.build());
    assertEquals(Status.CALCULATED_REVIEW_REQUIRED, result.getStatus(), result.getMessage());
    return result.getValue();
  }

  /** @param builder invalid crossing input builder */
  private static void assertCrossingBlocked(OnshoreCrossingInput.Builder builder) {
    EngineeringCalculationResult<OnshoreRouteAssessment> result = OnshoreRouteScreeningCalculator
        .assessCrossing(builder.build());
    assertEquals(Status.BLOCKED, result.getStatus());
    assertFalse(result.getReadiness().isReady());
    assertNull(result.getValue());
  }

  /**
   * @param value assessment
   * @param name output name
   * @return required numeric quantity
   */
  private static double q(OnshoreRouteAssessment value, String name) {
    Double number = value.getQuantities().get(name);
    assertNotNull(number, name);
    return number.doubleValue();
  }

  /**
   * @param value assessment
   * @param id check identifier
   * @return required check
   */
  private static PipelineScreeningCheck check(OnshoreRouteAssessment value, String id) {
    return value.getChecks().stream().filter(c -> id.equals(c.getId())).findFirst().get();
  }

  /** @return complete small highway JSON request */
  private static String crossingJson() {
    return fixture("onshore_crossing.json");
  }

  /** @return complete freshwater JSON request */
  private static String buoyancyJson() {
    return fixture("onshore_buoyancy.json");
  }

  /** @return complete elastic overbend JSON request */
  private static String upheavalJson() {
    return fixture("onshore_upheaval.json");
  }

  /**
   * Reads the same concrete request fixtures used by generic MCP invocation tests.
   *
   * @param name checked-in fixture filename
   * @return compact JSON input so mutation tests do not depend on indentation
   */
  private static String fixture(String name) {
    InputStream input = OnshoreRouteScreeningTest.class.getResourceAsStream("/pipeline/" + name);
    if (input == null) {
      throw new IllegalStateException("Missing route fixture " + name);
    }
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
      StringBuilder text = new StringBuilder();
      String line;
      while ((line = reader.readLine()) != null) {
        text.append(line);
      }
      return JsonParser.parseString(text.toString()).toString();
    } catch (IOException ex) {
      throw new IllegalStateException("Could not read route fixture " + name, ex);
    }
  }
}
