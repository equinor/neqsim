package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Analytical and state-contract regressions for the legacy onshore-pipeline issues 586 through 593.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PipeReviewedBasisTest {
  /**
   * Construct the public synthetic 24-inch X65 example.
   *
   * @return pipe at 10 MPa and 50 C with no corrosion allowance
   */
  private PipeMechanicalDesignCalculator pipe() {
    PipeMechanicalDesignCalculator pipe = new PipeMechanicalDesignCalculator(0.6096, 10.0, 50.0);
    pipe.setCorrosionAllowance(0.0);
    return pipe;
  }

  /** B31.4/B31.8 nominal-wall convention must not silently add the B31.3 mill allowance. */
  @Test
  void pipelineWallIsNominalUnlessAProjectToleranceIsExplicit() {
    for (String code : new String[] {PipeMechanicalDesignCalculator.ASME_B31_4,
        PipeMechanicalDesignCalculator.ASME_B31_8}) {
      PipeMechanicalDesignCalculator pipe = pipe();
      pipe.setDesignCode(code);
      double required = 10.0 * 0.6096 / (2.0 * 448.0 * 0.72);
      assertEquals(1.0, pipe.getFabricationTolerance(), 0.0);
      assertEquals(required, pipe.calculateMinimumWallThickness(), 1e-12);
      pipe.setNominalWallThickness(0.00953);
      assertEquals(2.0 * 448.0 * 0.00953 * 0.72 / 0.6096, pipe.calculateMAOP(), 1e-12);
      assertEquals(10.0 * 0.6096 / (2.0 * 0.00953), pipe.calculateHoopStress(10.0), 1e-10);
      pipe.setFabricationTolerance(0.875, "Project extra wall allowance, synthetic regression");
      assertEquals(required / 0.875, pipe.calculateMinimumWallThickness(), 1e-12);
      Map<?, ?> parameters = (Map<?, ?>) pipe.toMap().get("designParameters");
      assertEquals("Project extra wall allowance, synthetic regression", parameters.get("fabricationToleranceSource"));
      pipe.clearFabricationToleranceOverride();
      assertEquals(required, pipe.calculateMinimumWallThickness(), 1e-12);
    }
  }

  /** Test pressure follows intended MOP/design pressure, never installed-wall pressure capacity. */
  @Test
  void testPressureHasExplicitClassMediumEditionAndOperatingBasis() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setNominalWallThickness(0.0159);
    assertThrows(IllegalStateException.class, pipe::calculateTestPressure);
    pipe.setLocationClass(2);
    pipe.setTestPressureBasis(1.25, "water", "project-screening", "Reviewed project Class 2 minimum factor");
    assertEquals(12.5, pipe.calculateTestPressure(), 0.0);
    double capacity = pipe.calculateMAOP();
    pipe.setNominalWallThickness(0.0254);
    assertTrue(pipe.calculateMAOP() > capacity);
    assertEquals(12.5, pipe.calculateTestPressure(), 0.0);
    pipe.setDesignPressure(12.0);
    assertEquals(15.0, pipe.calculateTestPressure(), 0.0);
    pipe.setTestPressureBasis(1.25, 8.0, "water", "project-screening", "Reviewed intended MOP case");
    pipe.setDesignPressure(14.0);
    assertEquals(10.0, pipe.calculateTestPressure(), 0.0);
    pipe.setLocationClass(3);
    assertThrows(IllegalStateException.class, pipe::calculateTestPressure);
    pipe.setTestPressureBasis(1.5, "water", "project-screening", "Reviewed project Class 3 minimum factor");
    assertEquals(21.0, pipe.calculateTestPressure(), 0.0);
    Map<?, ?> basis = (Map<?, ?>) pipe.toMap().get("testPressureBasis");
    assertEquals("water", basis.get("medium"));
    assertEquals("project-screening", basis.get("codeEdition"));
    assertEquals("NOT_EVALUATED", basis.get("upperTestLimitStatus"));
  }

  /** Class 1 Division 1 is a distinct explicit selection, not a silently discarded 0.80 request. */
  @Test
  void classOneDivisionOneAcceptsPointEightWithoutClamping() {
    PipeMechanicalDesignCalculator pipe = pipe();
    assertEquals(2, pipe.getClass1Division());
    assertThrows(IllegalArgumentException.class, () -> pipe.setDesignFactor(0.80));
    pipe.setClass1Division(1);
    pipe.setDesignFactor(0.80);
    assertEquals(0.80, pipe.getDesignFactor(), 0.0);
    assertEquals(10.0 * 0.6096 / (2.0 * 448.0 * 0.80), pipe.calculateMinimumWallThickness(), 1e-12);
    assertEquals("USER_OVERRIDE", pipe.getDesignFactorSource());
    assertThrows(IllegalArgumentException.class, () -> pipe.setClass1Division(2));
    assertThrows(IllegalArgumentException.class, () -> pipe.setClass1Division(3));
    assertThrows(IllegalArgumentException.class, () -> pipe.setLocationClass(2));
    assertThrows(IllegalArgumentException.class, () -> pipe.setDesignCode(PipeMechanicalDesignCalculator.ASME_B31_4));
    assertThrows(IllegalArgumentException.class, () -> pipe.setDesignCode("ASME_B31_typo"));
    assertEquals(1, pipe.getLocationClass());
    assertEquals(1, pipe.getClass1Division());
    assertEquals(PipeMechanicalDesignCalculator.ASME_B31_8, pipe.getDesignCode());
    pipe.clearDesignFactorOverride();
    pipe.setClass1Division(2);
    assertEquals(0.72, pipe.getDesignFactor(), 0.0);
  }

  /** Reviewed B31.3 allowable stresses are explicit and bound to their material and temperature. */
  @Test
  void processPipingRequiresAnAllowableStressAndTestStressRatio() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setDesignCode(PipeMechanicalDesignCalculator.ASME_B31_3);
    pipe.setNominalWallThickness(0.0159);
    assertThrows(IllegalStateException.class, pipe::calculateMinimumWallThickness);
    Map<?, ?> unavailable = (Map<?, ?>) pipe.toMap().get("calculatedResults");
    assertNull(unavailable.get("minimumWallThickness_mm"));
    assertNotNull(unavailable.get("hoopStress_MPa"));
    // 177 MPa is an explicit synthetic project input, not a claimed licensed code-table lookup.
    pipe.setAllowableStress(177.0, "Reviewed project allowable, X65 at 50 C");
    pipe.setCorrosionAllowance(0.002);
    double wall = (10.0 * 0.6096 / (2.0 * (177.0 + 10.0 * 0.4)) + 0.002) / 0.875;
    assertEquals(wall, pipe.calculateMinimumWallThickness(), 1e-12);
    pipe.setNominalWallThickness(wall);
    assertEquals(10.0, pipe.calculateMAOP(), 1e-10);
    pipe.setTestPressureBasis(1.5, "water", "project-screening", "Reviewed B31.3 test factor");
    assertThrows(IllegalStateException.class, pipe::calculateTestPressure);
    pipe.setTestAllowableStressRatio(1.2, "Reviewed test/design allowable stress ratio at the selected temperatures");
    assertEquals(18.0, pipe.calculateTestPressure(), 1e-12);
    pipe.setDesignTemperature(80.0);
    assertThrows(IllegalStateException.class, pipe::calculateMinimumWallThickness);
    assertNull(((Map<?, ?>) pipe.toMap().get("calculatedResults")).get("maop_MPa"));
    pipe.setAllowableStress(160.0, "Reviewed project allowable, X65 at 80 C");
    assertThrows(IllegalStateException.class, pipe::calculateTestPressure);
  }

  /** Specialized topside material tables remain the allowable-stress source for inherited pressure sizing. */
  @Test
  void topsidePressureSizingUsesItsExistingMaterialAllowable() {
    TopsidePipingMechanicalDesignCalculator pipe = new TopsidePipingMechanicalDesignCalculator();
    pipe.setMaterialGrade("A106-B");
    pipe.setDesignTemperature(20.0);
    pipe.setDesignPressure(5.0);
    pipe.setOuterDiameter(0.1683);
    pipe.setCorrosionAllowance(0.002);
    double expected = (5.0 * 0.1683 / (2.0 * (138.0 + 5.0 * 0.4)) + 0.002) / 0.875;
    assertEquals(138.0, pipe.calculateAllowableStress(), 1e-12);
    assertEquals(expected, pipe.calculateMinimumWallThickness(), 1e-12);
    pipe.setNominalWallThickness(expected);
    assertEquals(5.0, pipe.calculateMAOP(), 1e-10);
    pipe.setTestPressureBasis(1.5, "water", "project-screening", "Synthetic topside test basis");
    pipe.setTestAllowableStressRatio(1.0, "Equal test/design allowable temperatures in this fixture");
    assertEquals(7.5, pipe.calculateTestPressure(), 1e-12);
    pipe.setDesignTemperature(100.0);
    assertThrows(IllegalStateException.class, pipe::calculateTestPressure);
    assertTrue(pipe.calculateMinimumWallThickness() > 0.0);
  }

  /** B31.8 interpolates a supplied table; B31.4 has an independent domain and unity factor. */
  @Test
  void temperatureBasisIsCodeSpecificAndCannotExtrapolate() {
    PipeMechanicalDesignCalculator pipe = pipe();
    double[] temperatures = {50.0, 121.0, 149.0, 177.0, 204.0, 232.0};
    double[] factors = {1.0, 1.0, 0.967, 0.933, 0.900, 0.867};
    pipe.setTemperatureDeratingTable(temperatures, factors,
        "Explicit project table reproducing the reported temperature nodes");
    factors[2] = 0.1;
    temperatures[2] = 1000.0;
    pipe.setDesignTemperature(135.0);
    double expectedFactor = 1.0 + (135.0 - 121.0) / (149.0 - 121.0) * (0.967 - 1.0);
    assertEquals(0.9835, expectedFactor, 1e-12);
    assertEquals(10.0 * 0.6096 / (2.0 * 448.0 * 0.72 * expectedFactor), pipe.calculateMinimumWallThickness(), 1e-12);
    pipe.setDesignTemperature(150.0);
    expectedFactor = 0.967 + (150.0 - 149.0) / (177.0 - 149.0) * (0.933 - 0.967);
    assertEquals(10.0 * 0.6096 / (2.0 * 448.0 * 0.72 * expectedFactor), pipe.calculateMinimumWallThickness(), 1e-12);
    pipe.setDesignTemperature(233.0);
    assertThrows(IllegalStateException.class, pipe::calculateMinimumWallThickness);
    assertEquals("NOT_EVALUATED", ((Map<?, ?>) pipe.toMap().get("calculationStatus")).get("pressureDesign"));
    pipe.setDesignCode(PipeMechanicalDesignCalculator.ASME_B31_4);
    pipe.setDesignTemperature(120.0);
    assertEquals(10.0 * 0.6096 / (2.0 * 448.0 * 0.72), pipe.calculateMinimumWallThickness(), 1e-12);
    pipe.setDesignTemperature(121.0);
    assertThrows(IllegalStateException.class, pipe::calculateMinimumWallThickness);
  }

  /** A reviewed size table and an induction requirement must not share one hard-coded radius. */
  @Test
  void bendRequirementsFollowSizeAndSelectedMethod() {
    PipeMechanicalDesignCalculator pipe = pipe();
    assertThrows(IllegalStateException.class, pipe::calculateMinimumBendRadius);
    pipe.setFieldColdBendTable(new double[] {0.3239, 0.3556, 0.4064, 0.4572, 1.2192},
        new double[] {18.0, 21.0, 24.0, 27.0, 30.0},
        "Explicit project cold-bend table; normative edition review remains external");
    double[] diameters = {0.3239, 0.4064, 0.6096, 1.0668};
    double[] ratios = {18.0, 24.0, 30.0, 30.0};
    for (int i = 0; i < diameters.length; i++) {
      pipe.setOuterDiameter(diameters[i]);
      assertEquals(ratios[i] * diameters[i], pipe.calculateMinimumBendRadius(), 1e-12);
    }
    pipe.setOuterDiameter(1.3);
    assertThrows(IllegalStateException.class, pipe::calculateMinimumBendRadius);
    assertNull(((Map<?, ?>) pipe.toMap().get("detailedDesignResults")).get("minimumBendRadius_m"));
    pipe.setOuterDiameter(1.0668);
    pipe.setBendRadiusRequirement("INDUCTION", 5.0, "Reviewed manufacturer qualification for this synthetic example");
    assertEquals(5.0 * 1.0668, pipe.calculateMinimumBendRadius(), 1e-12);
    Map<?, ?> result = (Map<?, ?>) pipe.toMap().get("detailedDesignResults");
    assertEquals("INDUCTION", result.get("bendMethod"));
    assertEquals(Math.toDegrees(1.0 / 5.0), (double) result.get("bendDeflectionDegreesPerDiameter"), 1e-12);
    pipe.setDesignCode(PipeMechanicalDesignCalculator.ASME_B31_4);
    assertThrows(IllegalStateException.class, pipe::calculateMinimumBendRadius);
    pipe.setBendRadiusRequirement("FIELD_COLD", 40.0, "Reviewed project B31.4 bend requirement");
    assertEquals(40.0 * 1.0668, pipe.calculateMinimumBendRadius(), 1e-12);
  }

  /** Restrained stress includes Poisson and thermal terms, with independently supplied acceptance limits. */
  @Test
  void restrainedStressUsesBothReviewedLimits() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setNominalWallThickness(0.01031);
    double hoop = 10.0 * 0.6096 / (2.0 * 0.01031);
    double axial = 0.3 * hoop - 207000.0 * 11.7e-6 * 45.0;
    double equivalent = Math.sqrt(hoop * hoop + axial * axial - hoop * axial);
    assertEquals(axial, pipe.calculateLongitudinalStress(10.0, 45.0, true), 1e-10);
    assertEquals(equivalent, pipe.calculateVonMisesStress(10.0, 45.0, true), 1e-10);
    assertThrows(IllegalStateException.class, pipe::isDesignSafe);
    pipe.setStressLimits(0.9, 0.9, "Reviewed synthetic operation-case limits");
    assertEquals(1.0 - equivalent / (0.9 * 448.0), pipe.calculateSafetyMargin(), 1e-12);
    assertTrue(pipe.isDesignSafe());
    pipe.calculateVonMisesStress(10.0, 220.0, true);
    pipe.setStressLimits(0.9, 2.0, "Synthetic limits isolating the longitudinal-stress criterion");
    assertTrue(pipe.getVonMisesStress() < 2.0 * 448.0);
    assertFalse(pipe.isDesignSafe());
  }

  /** Forward and inverse screens use the same allowance, tolerance and partial-factor basis. */
  @Test
  void pressureAndWallRoundTripForEveryLegacyCodePath() {
    for (String code : new String[] {PipeMechanicalDesignCalculator.ASME_B31_8,
        PipeMechanicalDesignCalculator.ASME_B31_4, PipeMechanicalDesignCalculator.ASME_B31_3,
        PipeMechanicalDesignCalculator.DNV_OS_F101}) {
      for (double pressure : new double[] {5.0, 10.0, 20.0}) {
        PipeMechanicalDesignCalculator pipe = pipe();
        pipe.setDesignCode(code);
        pipe.setDesignPressure(pressure);
        pipe.setCorrosionAllowance(0.002);
        if (PipeMechanicalDesignCalculator.ASME_B31_3.equals(code)) {
          pipe.setAllowableStress(177.0, "Explicit round-trip regression allowable");
        }
        pipe.setNominalWallThickness(pipe.calculateMinimumWallThickness());
        assertEquals(pressure, pipe.calculateMAOP(), 1e-10, code);
      }
    }
  }

  /** Missing reviewed inputs cannot erase unrelated geometry or produce stale accepted results. */
  @Test
  void reportsKeepUsableResultsAndExplainUnavailableFamilies() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setDesignCode(PipeMechanicalDesignCalculator.ASME_B31_3);
    pipe.setNominalWallThickness(0.0159);
    pipe.calculateWeightsAndAreas();
    pipe.setNominalWallThickness(0.0254);
    Map<String, Object> report = pipe.toMap();
    Map<?, ?> results = (Map<?, ?>) report.get("calculatedResults");
    Map<?, ?> weights = (Map<?, ?>) report.get("weightAndBuoyancy");
    assertNull(results.get("minimumWallThickness_mm"));
    assertNull(results.get("testPressure_MPa"));
    assertNull(results.get("designIsSafe"));
    assertNotNull(results.get("hoopStress_MPa"));
    assertEquals(365.94414140421287, (double) weights.get("steelWeight_kgm"), 1e-10);
    assertTrue(((Map<?, ?>) report.get("notEvaluatedReasons")).get("pressureDesign").toString()
        .contains("setAllowableStress"));
    assertTrue(pipe.generateDesignReport().contains("Test Pressure: NOT_EVALUATED"));
    assertTrue(pipe.toJson().contains("\"testPressure_MPa\": null"));
    assertEquals("NOT_VERIFIED", report.get("codeConformityStatus"));
  }
}
