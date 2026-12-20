package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Regressions for the onshore pipeline notebook, EvenSol/NeqSim-Colab issues 586, 588, 590 to 593. */
class PipeDesignStateTest {
  private PipeMechanicalDesignCalculator pipe() {
    PipeMechanicalDesignCalculator pipe = new PipeMechanicalDesignCalculator(0.6096, 10.0, 50.0);
    pipe.setCorrosionAllowance(0.0);
    pipe.setNominalWallThickness(0.0159);
    pipe.setStressLimits(0.9, 0.9, "Project regression stress limits");
    pipe.setTestPressureBasis(1.25, "water", "project-screening", "Project regression minimum test factor");
    pipe.setTemperatureDeratingTable(new double[] {50, 121, 149, 177, 204, 232},
        new double[] {1.0, 1.0, 0.967, 0.933, 0.900, 0.867}, "Explicit regression temperature-factor table");
    return pipe;
  }

  @Test
  void pressureChangeUpdatesVerdictBeforeAnyExplicitRecalculation() {
    PipeMechanicalDesignCalculator pipe = pipe();
    assertTrue(pipe.isDesignSafe());
    double margin = pipe.calculateSafetyMargin();
    pipe.setDesignPressure(40.0);
    assertFalse(pipe.isDesignSafe());
    assertEquals(4.0 * (1.0 - margin), 1.0 - pipe.calculateSafetyMargin(), 1e-12);
    assertEquals(766.8, pipe.getHoopStress(), 0.1);
    pipe.setDesignPressure(100.0, "bar");
    assertEquals(margin, pipe.calculateSafetyMargin(), 1e-12);
  }

  @Test
  void testPressureTracksIntendedPressureWhileCapacityTracksWallAndFactors() {
    PipeMechanicalDesignCalculator pipe = pipe();
    assertEquals(12.50, pipe.calculateTestPressure(), 0.01);
    double initialCapacity = pipe.calculateMAOP();
    pipe.setNominalWallThickness(0.0254);
    assertEquals(12.50, pipe.calculateTestPressure(), 0.01);
    assertEquals(initialCapacity * 25.4 / 15.9, pipe.getMaop(), 1e-10);
    pipe.setNominalWallThickness(15.9, "mm");
    pipe.setFabricationTolerance(1.0);
    pipe.setCorrosionAllowance(0.9, "mm");
    pipe.setJointFactor(0.9);
    pipe.setOuterDiameter(600.0, "mm");
    assertEquals(2 * 448 * 0.015 * 0.72 * 0.9 / 0.6, pipe.getMaop(), 1e-12);
    pipe.setDesignTemperature(145.0);
    double derated = pipe.getMaop();
    assertEquals(pipe.calculateMAOP(), derated, 1e-12);
  }

  @Test
  void automaticWallAndReportUseCurrentGeometry() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setNominalWallThickness(0.0);
    double initial = pipe.getMinimumWallThickness();
    pipe.calculateMAOP();
    pipe.setOuterDiameter(0.3048);
    assertEquals(initial / 2, pipe.getMinimumWallThickness(), 1e-12);
    pipe.setDesignPressure(20.0);
    Map<?, ?> results = (Map<?, ?>) pipe.toMap().get("calculatedResults");
    assertEquals(20.0, (double) results.get("maop_MPa"), 1e-10);
    assertEquals(448.0 * 0.72, (double) results.get("hoopStress_MPa"), 1e-10);
    assertEquals(initial * 1000, (double) results.get("minimumWallThickness_mm"), 1e-10);
    pipe.setNominalWallThickness(0.0254);
    assertTrue(pipe.generateDesignReport().contains(String.format("MAOP: %.2f MPa", 2 * 448 * 0.0254 * 0.72 / 0.3048)));
    assertEquals(0.3048 - 2 * 0.0254, pipe.getInnerDiameter(), 1e-12);
  }

  @Test
  void zeroAxialStrainAndFreeClosedEndsAreDistinctBoundaryConditions() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setNominalWallThickness(0.01031);
    pipe.setFabricationTolerance(1.0);
    double hoop = 10.0 * 0.6096 / (2 * 0.01031);
    assertEquals(hoop / 2, pipe.calculateLongitudinalStress(10, 45, false), 1e-10);
    double axial = pipe.calculateLongitudinalStress(10, 45, true);
    assertEquals(0.0, (axial - 0.3 * hoop) / 207000 + 11.7e-6 * 45, 1e-14);
    assertEquals(306.3, pipe.calculateVonMisesStress(10, 45, true), 0.1);
  }

  @Test
  void reportsRetainThermalLoadAndIgnoreUnrelatedHoopProbe() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateVonMisesStress(8, 45, true);
    pipe.setDesignPressure(24.0);
    pipe.setYoungsModulus(200000);
    pipe.calculateHoopStress(1);
    Map<?, ?> results = (Map<?, ?>) pipe.toMap().get("calculatedResults");
    double hoop = 24 * 0.6096 / (2 * 0.0159);
    assertEquals(hoop, (double) results.get("hoopStress_MPa"), 1e-10);
    assertEquals(0.3 * hoop - 200000 * 11.7e-6 * 45, (double) results.get("longitudinalStress_MPa"), 1e-10);
    assertEquals(false, results.get("designIsSafe"));
    pipe.calculateVonMisesStress(8, 45, false);
    pipe.setOuterDiameter(0.508);
    assertEquals(Math.sqrt(0.75) * 8 * 0.508 / (2 * 0.0159), pipe.getVonMisesStress(), 1e-10);
  }

  /** Direct axial-stress calls retain their complete case; hoop-only probes do not replace it. */
  @Test
  void directLongitudinalCaseSurvivesReportAndGeometryChanges() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateLongitudinalStress(8.0, 45.0, false);
    pipe.calculateHoopStress(1.0);
    pipe.setNominalWallThickness(0.0254);
    Map<?, ?> results = (Map<?, ?>) pipe.toMap().get("calculatedResults");
    assertEquals(8.0, results.get("stressPressure_MPa"));
    assertEquals(45.0, results.get("stressDeltaT_K"));
    assertEquals(false, results.get("restrained"));
    assertEquals(8.0 * 0.6096 / (4.0 * 0.0254), (double) results.get("longitudinalStress_MPa"), 1e-10);
    pipe.calculateLongitudinalStress(9.0, 35.0, true);
    pipe.setYoungsModulus(210000.0);
    double hoop = 9.0 * 0.6096 / (2.0 * 0.0254);
    double axial = 0.3 * hoop - 210000.0 * 11.7e-6 * 35.0;
    assertEquals(Math.sqrt(hoop * hoop + axial * axial - hoop * axial), pipe.getVonMisesStress(), 1e-10);
  }

  @Test
  void rejectExhaustedWallAndInvalidSelections() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setNominalWallThickness(0.003);
    pipe.setCorrosionAllowance(0.003);
    assertThrows(IllegalArgumentException.class, () -> pipe.calculateHoopStress(10));
    assertThrows(IllegalArgumentException.class, pipe::calculateTestPressure);
    pipe.setFabricationTolerance(1.0);
    assertThrows(IllegalArgumentException.class, pipe::isDesignSafe);
    assertThrows(IllegalArgumentException.class, () -> pipe.setLocationClass(7));
    assertThrows(IllegalArgumentException.class, () -> pipe.setCompanyLocationClass(0));
    pipe.setCompanyLocationClass(2);
    assertEquals(2, pipe.getLocationClass());
    assertThrows(IllegalArgumentException.class, () -> pipe.calculateExpansionLoopLength(45, "banana"));
  }

  @Test
  void reportShowsRequestedAndLimitedValues() {
    PipeMechanicalDesignCalculator pipe = pipe();
    assertThrows(IllegalArgumentException.class, () -> pipe.setDesignFactor(0.8));
    pipe.setClass1Division(1);
    pipe.setDesignFactor(0.8);
    assertEquals(12.0, pipe.calculateSupportSpacing(0.5));
    Map<String, Object> report = pipe.toMap();
    Map<?, ?> factors = (Map<?, ?>) report.get("designFactors");
    assertEquals(0.8, factors.get("requestedDesignFactor"));
    assertEquals(0.80, factors.get("designFactor_F"));
    assertEquals("USER_OVERRIDE", factors.get("designFactorSource"));
    assertEquals(1, factors.get("class1Division"));
    Map<?, ?> supports = (Map<?, ?>) report.get("supportsAndExpansion");
    assertTrue((double) supports.get("deflectionSpan_m") > 12.0);
    assertEquals("PRACTICAL_MAXIMUM", supports.get("spacingLimit"));
  }

  @Test
  void inversePressureUsesSameGeometryAsForwardProcessPipingScreen() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setDesignCode(PipeMechanicalDesignCalculator.ASME_B31_3);
    pipe.setCorrosionAllowance(0.002);
    pipe.setWeldJointEfficiency(0.85);
    pipe.setSmys(360.0);
    pipe.setAllowableStress(120.0, "Project regression allowable at 50 C");
    double expected = (10 * 0.6096 / (2 * (120 * 0.85 + 10 * 0.4)) + 0.002) / 0.875;
    assertEquals(expected, pipe.calculateMinimumWallThickness(), 1e-12);
    pipe.setNominalWallThickness(expected);
    assertEquals(10, pipe.calculateMAOP(), 1e-10);
  }

  @Test
  void legacyLayoutAndBucklingMethodsSignalTheirLimitations() throws NoSuchMethodException {
    for (String method : new String[] {"calculateCollapsePressure", "calculatePropagationBucklingPressure"}) {
      assertTrue(PipeMechanicalDesignCalculator.class.getMethod(method).isAnnotationPresent(Deprecated.class), method);
    }
  }
}
