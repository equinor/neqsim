package neqsim.process.corrosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.pvtsimulation.flowassurance.CO2CorrosionAnalyzer;

/** Checks the rate, the range handling and the pH basis of {@link NorsokM506Rev2Assessment}. */
class NorsokM506Rev2AssessmentTest {
  /**
   * Creates a model for a 0.25 m pipe with 3 m/s, the service used in all reference cases.
   *
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @param co2 CO2 mole fraction
   * @param pH water pH, or -1 to estimate it
   * @return configured model
   */
  private static NorsokM506CorrosionRate model(double temperatureC, double pressureBara, double co2, double pH) {
    NorsokM506CorrosionRate model = new NorsokM506CorrosionRate(temperatureC, pressureBara, co2);
    model.setActualPH(pH);
    model.setFlowVelocityMs(3.0);
    model.setPipeDiameterM(0.25);
    return model;
  }

  /** The reference rates were calculated from the equations of the standard with a separate program. */
  @Test
  void agreesWithIndependentRatesInsideTheRange() {
    double[][] cases = {{40, 30, 0.02, 6.0, 1.91}, {20, 20, 0.05, 5.5, 2.32}, {60, 30, 0.02, 6.0, 1.35},
        {120, 100, 0.03, 5.5, 2.11}, {60, 100, 0.02, 5.5, 5.07}, {40, 50, 0.03, 4.5, 10.2}, {60, 100, 0.02, 4.5, 13.6},
        {90, 100, 0.03, 4.5, 10.9}};
    for (double[] c : cases) {
      NorsokM506Rev2Assessment result = model(c[0], c[1], c[2], c[3]).assessRev2();
      assertEquals(c[4], result.getRateMmPerYear(), 0.005 * c[4]);
      assertEquals(NorsokM506Rev2Assessment.RATE_MODEL, result.getRateModel());
      assertEquals(NorsokM506Rev2Assessment.PH_SUPPLIED, result.getPHBasis());
      assertTrue(result.getWarnings().isEmpty());
    }
  }

  @Test
  void estimatedPHIsUsedAndReported() {
    NorsokM506Rev2Assessment result = model(60.0, 100.0, 0.02, -1.0).assessRev2();
    assertEquals(3.99, result.getInSituPH(), 0.01);
    assertEquals(14.9, result.getRateMmPerYear(), 0.1);
    assertEquals(NorsokM506Rev2Assessment.PH_ESTIMATED, result.getPHBasis());
    assertEquals(1, result.getWarnings().size());
    assertTrue(result.isInsideStandardRange());
  }

  @Test
  void inhibitorAndGlycolReduceTheRateAndAreListed() {
    NorsokM506CorrosionRate model = model(60.0, 100.0, 0.02, 4.5);
    model.setInhibitorEfficiency(0.9);
    model.setGlycolWeightFraction(0.3);
    NorsokM506Rev2Assessment result = model.assessRev2();
    assertEquals(0.1, result.getInhibitorFactor(), 1.0e-12);
    assertEquals(0.7, result.getGlycolFactor(), 1.0e-12);
    assertEquals(0.07 * result.getUnmitigatedRateMmPerYear(), result.getRateMmPerYear(), 1.0e-12);
  }

  @Test
  void rateIsContinuousAtTheFugacityLimitsAndGoesToZeroWithCO2() {
    for (double temperatureC : new double[] {10.0, 17.0, 60.0}) {
      double coefficient = NorsokM506Rev2.fugacityBar(temperatureC, 50.0, 1.0);
      for (double limit : new double[] {0.1, 10.0}) {
        double below = model(temperatureC, 50.0, 0.999999 * limit / coefficient, 5.0).assessRev2().getRateMmPerYear();
        double above = model(temperatureC, 50.0, 1.000001 * limit / coefficient, 5.0).assessRev2().getRateMmPerYear();
        assertEquals(below, above, 1.0e-5 * below);
      }
    }
    NorsokM506Rev2Assessment trace = model(60.0, 50.0, 1.0e-7, 5.0).assessRev2();
    assertTrue(trace.getRateMmPerYear() > 0.0 && trace.getRateMmPerYear() < 0.01);
    assertFalse(trace.isInsideStandardRange());
    NorsokM506Rev2Assessment dense = model(60.0, 100.0, 0.5, 4.0).assessRev2();
    assertTrue(dense.getRateMmPerYear() > model(60.0, 100.0, 0.1, 4.0).assessRev2().getRateMmPerYear());
    assertEquals(NorsokM506Rev2Assessment.EXTRAPOLATED_RATE_MODEL, dense.getRateModel());
  }

  @Test
  void eachInputOutsideTheRangeGivesAWarning() {
    double[][] outside = {{4.0, 50.0, 0.03, 5.0}, {160.0, 50.0, 0.03, 5.0}, {60.0, 0.9, 0.5, 5.0},
        {60.0, 1100.0, 0.005, 5.0}, {60.0, 50.0, 0.03, 3.0}, {60.0, 50.0, 0.03, 7.0}};
    for (double[] c : outside) {
      NorsokM506Rev2Assessment result = model(c[0], c[1], c[2], c[3]).assessRev2();
      assertEquals(1, result.getWarnings().size(), () -> result.getWarnings().toString());
      assertTrue(result.getRateMmPerYear() > 0.0);
      assertEquals(NorsokM506Rev2Assessment.EXTRAPOLATED_RATE_MODEL, result.toMap().get("rateModel"));
    }
    NorsokM506CorrosionRate stagnant = model(60.0, 50.0, 0.03, 5.0);
    stagnant.setFlowVelocityMs(0.0);
    assertFalse(stagnant.assessRev2().isInsideStandardRange());
  }

  @Test
  void withoutCO2TheRateIsZeroWithoutWarnings() {
    NorsokM506Rev2Assessment result = model(200.0, 50.0, 0.0, -1.0).assessRev2();
    assertEquals(0.0, result.getRateMmPerYear(), 0.0);
    assertEquals("Low", result.getSeverity());
    assertTrue(result.getWarnings().isEmpty());
  }

  @Test
  void impossibleInputsAreRefused() {
    assertThrows(IllegalArgumentException.class, () -> model(-300.0, 50.0, 0.03, 5.0).assessRev2());
    assertThrows(IllegalArgumentException.class, () -> model(Double.NaN, 50.0, 0.03, 5.0).assessRev2());
    assertThrows(IllegalArgumentException.class, () -> model(60.0, 0.0, 0.03, 5.0).assessRev2());
    assertThrows(IllegalArgumentException.class, () -> model(60.0, 50.0, Double.NaN, 5.0).assessRev2());
    NorsokM506CorrosionRate model = model(60.0, 50.0, 0.03, 5.0);
    model.setInhibitorEfficiency(Double.NaN);
    assertThrows(IllegalArgumentException.class, model::assessRev2);
  }

  @Test
  void legacyResultsAreLeftUnchanged() {
    NorsokM506CorrosionRate model = model(60.0, 100.0, 0.02, 4.5);
    double legacy = model.getCorrectedCorrosionRate();
    assertTrue(model.assessRev2().getRateMmPerYear() > 2.0 * legacy);
    assertEquals(legacy, model.getCorrectedCorrosionRate(), 0.0);
  }

  /** Both entry points should agree for the same gas partial pressure, aqueous pH and water-filled pipe. */
  @Test
  void processAndPvtUseTheSameWetGasAssessment() {
    CO2CorrosionAnalyzer analyzer = new CO2CorrosionAnalyzer(120.0, 100.0);
    analyzer.setCO2MoleFractionInGas(0.02);
    analyzer.setWaterMoleFractionInGas(0.10);
    analyzer.setMethaneMoleFractionInGas(0.88);
    analyzer.setFlowVelocity(3.0);
    analyzer.setPipeDiameter(0.25);
    analyzer.run();
    assertTrue(analyzer.isFreeWaterPresent());
    NorsokM506Rev2Assessment process = model(120.0, 100.0, analyzer.getCO2PartialPressure() / 100.0,
        analyzer.getAqueousPH()).assessRev2();
    assertEquals(process.getWallShearStressPa(), analyzer.getNorsokM506Assessment().getWallShearStressPa(), 1.0e-12);
    assertEquals(process.getUnmitigatedRateMmPerYear(), analyzer.getNorsokM506CorrosionRate(), 1.0e-12);
    assertEquals(process.getWarnings(), analyzer.getNorsokM506Assessment().getWarnings());
  }
}
