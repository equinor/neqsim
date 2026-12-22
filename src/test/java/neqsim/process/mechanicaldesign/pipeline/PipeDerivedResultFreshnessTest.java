package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for geometry-dependent results after pipeline input changes.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PipeDerivedResultFreshnessTest {
  /**
   * Create the public 24-inch X65 regression case.
   *
   * @return pipe with explicitly selected nominal wall and no corrosion allowance
   */
  private PipeMechanicalDesignCalculator pipe() {
    PipeMechanicalDesignCalculator pipe = new PipeMechanicalDesignCalculator(0.6096, 10.0, 50.0);
    pipe.setCorrosionAllowance(0.0);
    pipe.setNominalWallThickness(0.0159);
    pipe.setStressLimits(0.9, 0.9, "Project regression stress limits");
    pipe.setBendRadiusRequirement("PROJECT_LAYOUT_SCREEN", 18.0, "Explicit geometric freshness-test assumption");
    return pipe;
  }

  /** Verify both JSON and direct reads update without an intervening calculation call. */
  @Test
  void wallChangeRefreshesJsonAndWeightGetters() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateWeightsAndAreas();
    assertEquals(232.80038954622182, pipe.getSteelWeightPerMeter(), 1e-10);
    pipe.setNominalWallThickness(25.4, "mm");

    JsonObject weights = JsonParser.parseString(pipe.toJson()).getAsJsonObject().getAsJsonObject("weightAndBuoyancy");
    assertEquals(365.94414140421287, weights.get("steelWeight_kgm").getAsDouble(), 1e-10);
    assertEquals(365.94414140421287, pipe.getSteelWeightPerMeter(), 1e-10);

    pipe.setOuterDiameter(508.0, "mm");
    pipe.setPipelineLength(1250.0);
    pipe.setSteelDensity(7800.0);
    // Annular steel area times material density; kg/m before multiplication by length.
    double steel = Math.PI * 0.0254 * (0.508 - 0.0254) * 7800.0;
    assertEquals(steel, pipe.getSteelWeightPerMeter(), 1e-10);
    assertEquals(pipe.getTotalDryWeightPerMeter() * 1250.0, pipe.getTotalPipelineWeight(), 1e-8);
    assertEquals(Math.PI * 0.508 * 1250.0, pipe.getTotalExternalSurfaceArea(), 1e-10);
  }

  /** Verify the content-density load case survives a geometry change, including empty contents. */
  @Test
  void submergedWeightRetainsItsContentDensity() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateSubmergedWeight(800.0);
    pipe.setNominalWallThickness(0.0254);
    pipe.setCoatingThickness(0.005);
    pipe.setInsulationThickness(0.025);
    pipe.setConcreteCoatingThickness(0.04);

    double innerDiameter = 0.6096 - 2.0 * 0.0254;
    double coatingDiameter = 0.6096 + 2.0 * 0.005;
    double insulatedDiameter = coatingDiameter + 2.0 * 0.025;
    double concreteDiameter = insulatedDiameter + 2.0 * 0.04;
    double dryWeight = Math.PI / 4.0
        * (7850.0 * (0.6096 * 0.6096 - innerDiameter * innerDiameter)
            + 950.0 * (coatingDiameter * coatingDiameter - 0.6096 * 0.6096)
            + 80.0 * (insulatedDiameter * insulatedDiameter - coatingDiameter * coatingDiameter)
            + 3040.0 * (concreteDiameter * concreteDiameter - insulatedDiameter * insulatedDiameter));
    double expected = dryWeight + Math.PI / 4.0 * innerDiameter * innerDiameter * 800.0
        - Math.PI / 4.0 * concreteDiameter * concreteDiameter * 1025.0;
    assertEquals(expected, pipe.getSubmergedWeightPerMeter(), 1e-10);

    pipe.calculateSubmergedWeight(0.0);
    pipe.setConcreteCoatingThickness(0.0);
    Map<?, ?> weights = (Map<?, ?>) pipe.toMap().get("weightAndBuoyancy");
    assertEquals(0.0, (double) weights.get("contentWeight_kgm"), 0.0);
    assertEquals(0.0, (double) weights.get("concreteWeight_kgm"), 0.0);
  }

  /** Current geometry is available immediately without inventing contents or estimate load cases. */
  @Test
  void geometryReadsDoNotInventBuoyancyOrEstimateLoadCases() {
    PipeMechanicalDesignCalculator pipe = pipe();
    assertEquals(232.80038954622182, pipe.getSteelWeightPerMeter(), 1e-10);
    assertEquals(0.0, pipe.getSubmergedWeightPerMeter(), 0.0);
    pipe.calculateWeightsAndAreas();
    pipe.setNominalWallThickness(0.0254);
    assertEquals(0.0, pipe.getSubmergedWeightPerMeter(), 0.0);
  }

  /** Keep automatic costing supports distinct from an explicitly requested support study. */
  @Test
  void automaticSupportsFollowInstallationAndEmptyLinesHaveNoConnections() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateProjectCost();
    assertTrue(pipe.getNumberOfSupports() > 0);
    pipe.setInstallationMethod("S-lay");
    pipe.setWaterDepth(100.0);
    pipe.generateBillOfMaterials();
    assertEquals(0, pipe.getNumberOfSupports());
    assertEquals(6.0, pipe.getSupportSpacing(), 0.0);

    pipe.calculateSupportSpacing(0.001);
    assertTrue(pipe.getNumberOfSupports() > 0);
    pipe.calculateExpansionLoopLength(45.0, "U-loop");
    pipe.setPipelineLength(0.0);
    Map<String, Object> report = pipe.toMap();
    assertEquals(0, pipe.getNumberOfJoints());
    assertEquals(0, pipe.getNumberOfFieldWelds());
    assertEquals(0, pipe.getNumberOfSupports());
    assertEquals(0, ((Map<?, ?>) report.get("supportsAndExpansion")).get("numberOfAnchors"));
    assertEquals(0.0, pipe.getTotalPipelineWeight(), 0.0);
  }

  /** Verify automatically sized wall changes propagate through mass calculations. */
  @Test
  void automaticWallTracksPressureMaterialAndCodeFactors() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setNominalWallThickness(0.0);
    pipe.calculateWeightsAndAreas();
    pipe.setDesignPressure(20.0);
    pipe.setMaterialGrade("X52");
    pipe.setLocationClass(3);
    double wall = 20.0 * 0.6096 / (2.0 * 359.0 * 0.5);
    double steel = Math.PI * wall * (0.6096 - wall) * 7850.0;
    assertEquals(steel, pipe.getSteelWeightPerMeter(), 1e-10);
    pipe.setSteelDensity(0.0);
    assertEquals(0.0, pipe.getSteelWeightPerMeter(), 0.0);
    pipe.setSteelDensity(7850.0);
    assertEquals(steel, pipe.getSteelWeightPerMeter(), 1e-10);
  }

  /** Verify downstream estimates retain explicit support, flange and stress assumptions. */
  @Test
  void costsAndBomRetainSelectedCasesWhileRefreshingQuantities() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateVonMisesStress(8.0, 45.0, false);
    double spacing = pipe.calculateSupportSpacing(0.001);
    pipe.setFlangeClass(1500);
    pipe.setNumberOfFlangePairs(2);
    pipe.calculateProjectCost();
    pipe.calculateLaborManhours();
    assertEquals(spacing, pipe.getSupportSpacing(), 0.0);
    assertEquals(1500, pipe.getFlangeClass());

    pipe.setPipelineLength(2400.0);
    pipe.setSteelPricePerKg(2.0);
    pipe.setCoatingPricePerM2(35.0);
    pipe.setFieldWeldCost(3000.0);
    pipe.setContingencyPercentage(0.2);
    pipe.setNumberOfValves(3);
    int joints = (int) Math.ceil(2400.0 / 12.2);
    int supports = (int) Math.ceil(2400.0 / spacing) + 1;
    assertEquals(joints, pipe.getNumberOfJoints());
    assertEquals(joints - 1, pipe.getNumberOfFieldWelds());
    assertEquals(supports, pipe.getNumberOfSupports());
    assertEquals((joints - 1) * 8.0 + 2400.0 * 2.5 + supports * 4.0, pipe.getTotalLaborManhours(), 1e-10);
    double readCost = pipe.getTotalProjectCost();
    assertEquals(pipe.calculateProjectCost(), readCost, 1e-8);

    Map<String, Object> report = pipe.toMap();
    Map<?, ?> costs = (Map<?, ?>) report.get("costEstimation");
    assertEquals(pipe.getTotalDirectCost() * 1.35, pipe.getTotalProjectCost(), 1e-8);
    assertEquals(pipe.getTotalProjectCost(), (double) costs.get("totalProjectCost_USD"), 1e-8);
    Map<?, ?> stress = (Map<?, ?>) report.get("calculatedResults");
    assertEquals(8.0, (double) stress.get("stressPressure_MPa"), 0.0);
    assertEquals(45.0, (double) stress.get("stressDeltaT_K"), 0.0);
    assertEquals(false, stress.get("restrained"));

    List<Map<String, Object>> bom = pipe.generateBillOfMaterials();
    assertEquals((double) costs.get("steelMaterialCost_USD"), (double) bom.get(0).get("totalCost_USD"), 1e-8);
    assertEquals(spacing, pipe.getSupportSpacing(), 0.0);
    assertEquals(1500, pipe.getFlangeClass());
    assertEquals(0.001, (double) ((Map<?, ?>) pipe.toMap().get("supportsAndExpansion")).get("maxDeflection_m"), 0.0);
    pipe.setCoatingPricePerM2(50.0);
    bom = pipe.generateBillOfMaterials();
    assertEquals(Math.PI * 0.6096 * 2400.0 * 50.0, (double) bom.get(1).get("totalCost_USD"), 1e-8);
  }

  /** Verify zero and previously calculated auxiliary results follow their inputs. */
  @Test
  @SuppressWarnings("deprecation")
  void detailedReportRetainsExpansionAndSpanCases() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateExpansionLoopLength(45.0, "Z-loop");
    pipe.calculateAllowableSpanLength(0.7);
    pipe.calculateExternalPressure();
    pipe.calculateCollapsePressure();
    pipe.calculatePropagationBucklingPressure();
    pipe.calculateMinimumBendRadius();
    pipe.selectFlangeClass();
    pipe.setOuterDiameter(0.508);
    pipe.setNominalWallThickness(0.0254);
    pipe.setYoungsModulus(200000.0);
    pipe.setThermalExpansion(12e-6);
    pipe.setAnchorSpacing(80.0);
    pipe.setPipelineLength(1600.0);
    pipe.setWaterDepth(250.0);
    pipe.setDesignPressure(20.0);

    Map<String, Object> report = pipe.toMap();
    Map<?, ?> supports = (Map<?, ?>) report.get("supportsAndExpansion");
    Map<?, ?> details = (Map<?, ?>) report.get("detailedDesignResults");
    double expansionLength = Math.sqrt(2.0 * 200000.0 * 0.508 * 12e-6 * 45.0 * 80.0 / (0.67 * 448.0));
    assertEquals(expansionLength, (double) supports.get("expansionLoopLength_m"), 1e-12);
    assertEquals(20, supports.get("numberOfExpansionLoops"));
    assertEquals(21, supports.get("numberOfAnchors"));
    assertEquals("Z-loop", supports.get("expansionLoopType"));
    assertEquals(45.0, (double) supports.get("expansionDeltaT_K"), 0.0);
    assertEquals(1025.0 * 9.81 * 250.0 / 1e6, (double) details.get("externalPressure_MPa"), 1e-12);
    assertEquals(18.0 * 0.508, (double) details.get("minimumBendRadius_m"), 1e-12);
    assertEquals(1500, pipe.getFlangeClass());
    // These comparisons test refresh ordering while retaining the existing legacy equations.
    assertEquals(pipe.calculateAllowableSpanLength(0.7), (double) details.get("allowableSpanLength_m"), 1e-12);
    assertEquals(pipe.calculateCollapsePressure(), (double) details.get("collapsePressure_MPa"), 1e-12);
    assertEquals(pipe.calculatePropagationBucklingPressure(), (double) details.get("propagationBucklingPressure_MPa"),
        1e-12);
    assertEquals(pipe.calculateCollapsePressure(), pipe.getCollapsePressure(), 1e-12);
  }

  /**
   * Verify a serialized calculator retains its calculation requests and their input cases.
   *
   * @throws IOException if the round trip fails
   * @throws ClassNotFoundException if the serialized class cannot be resolved
   */
  @Test
  void serializationRetainsLoadCasesAndGetterRefresh() throws IOException, ClassNotFoundException {
    PipeMechanicalDesignCalculator original = pipe();
    original.calculateSubmergedWeight(0.0);
    original.calculateSupportSpacing(0.003);
    original.setFlangeClass(900);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(original);
    }
    PipeMechanicalDesignCalculator restored;
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      restored = (PipeMechanicalDesignCalculator) in.readObject();
    }
    restored.setNominalWallThickness(0.0254);
    original.setNominalWallThickness(0.0254);
    assertEquals(original.calculateSubmergedWeight(0.0), restored.getSubmergedWeightPerMeter(), 1e-12);
    assertEquals(original.calculateSupportSpacing(0.003), restored.getSupportSpacing(), 1e-12);
    restored.calculateProjectCost();
    assertEquals(900, restored.getFlangeClass());
  }

  /**
   * Preserve the load cases and estimate requests recorded by the upstream quantity-refresh version.
   *
   * @throws IOException if reading the upstream-binary fixture fails
   * @throws ClassNotFoundException if the serialized class cannot be resolved
   */
  @Test
  void quantityRefreshSerializedCasesSurviveReviewedBasisUpgrade() throws IOException, ClassNotFoundException {
    InputStream fixture = getClass().getResourceAsStream("pipe-calculator-16cd5f2.ser.b64");
    assertNotNull(fixture);
    PipeMechanicalDesignCalculator restored;
    try (ObjectInputStream input = new ObjectInputStream(Base64.getMimeDecoder().wrap(fixture))) {
      restored = (PipeMechanicalDesignCalculator) input.readObject();
    }
    restored.setNominalWallThickness(0.0254);
    restored.setPipelineLength(2400.0);
    restored.setInstallationMethod("S-lay");
    restored.setWaterDepth(200.0);
    restored.setDesignPressure(15.0);

    PipeMechanicalDesignCalculator fresh = pipe();
    fresh.setNominalWallThickness(0.0254);
    fresh.setPipelineLength(2400.0);
    fresh.setInstallationMethod("S-lay");
    fresh.setWaterDepth(200.0);
    fresh.setDesignPressure(15.0);
    fresh.calculateExpansionLoopLength(45.0, "U-loop");
    assertEquals(fresh.calculateSubmergedWeight(800.0), restored.getSubmergedWeightPerMeter(), 1e-10);
    assertEquals(fresh.calculateProjectCost(), restored.getTotalProjectCost(), 1e-8);
    assertEquals(fresh.calculateLaborManhours(), restored.getTotalLaborManhours(), 1e-10);
    assertEquals(0, restored.getNumberOfSupports());
    assertEquals(900, restored.getFlangeClass());

    Map<String, Object> report = restored.toMap();
    Map<?, ?> supports = (Map<?, ?>) report.get("supportsAndExpansion");
    assertFalse(supports.containsKey("maxDeflection_m"));
    assertEquals(45.0, supports.get("expansionDeltaT_K"));
    assertEquals("U-loop", supports.get("expansionLoopType"));
    Map<?, ?> details = (Map<?, ?>) report.get("detailedDesignResults");
    assertEquals(fresh.calculateExternalPressure(), (double) details.get("externalPressure_MPa"), 1e-12);
    assertEquals(fresh.calculateAllowableSpanLength(0.5), (double) details.get("allowableSpanLength_m"), 1e-12);
    assertEquals("NOT_EVALUATED", ((Map<?, ?>) report.get("calculationStatus")).get("bend"));
    assertEquals("AUTOMATIC_SCREEN", ((Map<?, ?>) report.get("flangesAndConnections")).get("flangeClassSource"));
  }

  /**
   * An actual old stream cannot retain stale optional results when the corresponding load cases were not serialized.
   *
   * @throws IOException if reading the upstream-binary fixture fails
   * @throws ClassNotFoundException if the serialized class cannot be resolved
   */
  @Test
  void oldSerializedSnapshotsDiscardUnknownCasesButKeepRecordedInputs() throws IOException, ClassNotFoundException {
    InputStream fixture = getClass().getResourceAsStream("pipe-calculator-80dbffa.ser.b64");
    assertNotNull(fixture);
    PipeMechanicalDesignCalculator restored;
    try (ObjectInputStream input = new ObjectInputStream(Base64.getMimeDecoder().wrap(fixture))) {
      restored = (PipeMechanicalDesignCalculator) input.readObject();
    }
    restored.setNominalWallThickness(0.0254);
    assertEquals(365.94414140421287, restored.getSteelWeightPerMeter(), 1e-10);
    assertEquals(0.0, restored.getSubmergedWeightPerMeter(), 0.0);
    assertEquals(0.0, restored.getTotalProjectCost(), 0.0);
    assertEquals(2, restored.getClass1Division());
    assertEquals(1.0, restored.getFabricationTolerance(), 0.0);
    // The upstream cost call overwrote the earlier 900 input before serialization; preserve the stored 600.
    assertEquals(600, restored.getFlangeClass());

    Map<String, Object> report = restored.toMap();
    assertEquals(true, report.get("legacySerializedResultsDiscarded"));
    assertEquals("LEGACY_STORED_SELECTION_UNVERIFIED",
        ((Map<?, ?>) report.get("flangesAndConnections")).get("flangeClassSource"));
    Map<?, ?> stress = (Map<?, ?>) report.get("calculatedResults");
    assertEquals(8.0, stress.get("stressPressure_MPa"));
    assertEquals(40.0, stress.get("stressDeltaT_K"));
    assertEquals(0.002, ((Map<?, ?>) report.get("supportsAndExpansion")).get("maxDeflection_m"));
    assertEquals("NOT_EVALUATED", ((Map<?, ?>) report.get("calculationStatus")).get("buoyancy"));
    assertFalse(((Map<?, ?>) report.get("weightAndBuoyancy")).containsKey("contentDensity_kgm3"));

    restored.calculateSubmergedWeight(0.0);
    restored.setNominalWallThickness(0.0159);
    assertEquals(232.80038954622182, restored.getSteelWeightPerMeter(), 1e-10);
    assertEquals(restored.calculateSubmergedWeight(0.0), restored.getSubmergedWeightPerMeter(), 1e-10);
    restored.setDesignPressure(20.0);
    assertEquals(600, restored.getFlangeClass());
    restored.selectFlangeClass();
    assertEquals(1500, restored.getFlangeClass());
    assertEquals("AUTOMATIC_SCREEN",
        ((Map<?, ?>) restored.toMap().get("flangesAndConnections")).get("flangeClassSource"));
  }

  /** Exercise the documented weight example, including components available through the map. */
  @Test
  void documentedWeightExampleUsesExistingAccessors() {
    PipeMechanicalDesignCalculator calc = pipe();
    calc.setPipelineLength(50000.0);
    calc.setCoatingType("3LPE");
    calc.setCoatingThickness(0.003);
    calc.setConcreteCoatingThickness(0.050);
    calc.calculateWeightsAndAreas();
    double steelWeight = calc.getSteelWeightPerMeter();
    Map<?, ?> weights = (Map<?, ?>) calc.toMap().get("weightAndBuoyancy");
    double coatingWeight = (double) weights.get("coatingWeight_kgm");
    double concreteWeight = (double) weights.get("concreteWeight_kgm");
    double totalDry = calc.getTotalDryWeightPerMeter();
    assertEquals(steelWeight + coatingWeight + concreteWeight, totalDry, 1e-10);
    assertTrue(coatingWeight > 0.0);
    assertTrue(concreteWeight > 0.0);
    assertFalse(weights.containsKey("contentDensity_kgm3"));
  }
}
