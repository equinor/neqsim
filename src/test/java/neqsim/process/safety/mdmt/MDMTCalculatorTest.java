package neqsim.process.safety.mdmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Locale;
import neqsim.process.safety.mdmt.MDMTCalculator.MaterialCurve;
import org.junit.jupiter.api.Test;

/**
 * Compares {@link MDMTCalculator} with points of ASME VIII-1 Fig. UCS-66 and Fig. UCS-66.1 from independent sources,
 * and checks the limits of the method.
 *
 * @author ESOL
 * @version 1.0
 */
class MDMTCalculatorTest {
  /** Temperature tolerance in °C. The figure was read by eye to about 1 °C. */
  private static final double FIGURE_TOLERANCE_C = 1.0;

  /**
   * Convert a temperature from °F to °C.
   *
   * @param temperatureF temperature in °F
   * @return temperature in °C
   */
  private static double toCelsius(double temperatureF) {
    return (temperatureF - 32.0) / 1.8;
  }

  /**
   * Get the exemption temperature without stress reduction.
   *
   * @param curve exemption curve
   * @param thicknessMm governing thickness in mm
   * @return temperature in °C
   */
  private static double exemption(MaterialCurve curve, double thicknessMm) {
    return new MDMTCalculator(curve, thicknessMm).getExemptionTemperatureC();
  }

  /**
   * Get the reduction for low stress.
   *
   * @param stressRatio stress ratio
   * @return reduction in °C
   */
  private static double reduction(double stressRatio) {
    return new MDMTCalculator(MaterialCurve.B, 25.4).setStressRatio(stressRatio).getStressReductionC();
  }

  /** Points of Fig. UCS-66M listed in EvenSol/NeqSim-Colab issue 680. */
  @Test
  void exemptionCurvesFollowFigure() {
    double[] thicknessMm = {25.4, 38.1, 50.8};
    double[][] figureC = {{20.0, 31.0, 37.0}, {-1.0, 11.0, 17.0}, {-19.0, -10.0, -3.0}, {-35.0, -26.0, -20.0}};
    MaterialCurve[] curves = MaterialCurve.values();
    for (int i = 0; i < curves.length; i++) {
      for (int j = 0; j < thicknessMm.length; j++) {
        assertEquals(figureC[i][j], exemption(curves[i], thicknessMm[j]), FIGURE_TOLERANCE_C,
            curves[i] + " at " + thicknessMm[j] + " mm");
      }
    }
  }

  /** Exemption temperatures printed in vessel calculations by two commercial programs, thickness in inches and °F. */
  @Test
  void exemptionCurvesFollowPrintedCalculations() {
    double[][] curveB = {{0.25, -20.0}, {0.438, -14.0}, {0.5, -6.0}, {0.75, 16.0}, {1.0, 31.0}};
    for (double[] point : curveB) {
      assertEquals(toCelsius(point[1]), exemption(MaterialCurve.B, point[0] * 25.4), FIGURE_TOLERANCE_C);
    }
    assertEquals(toCelsius(41.48), exemption(MaterialCurve.C, 3.03 * 25.4), FIGURE_TOLERANCE_C);
    assertEquals(toCelsius(-26.0), exemption(MaterialCurve.D, 1.125 * 25.4), FIGURE_TOLERANCE_C);
  }

  /** Thin plate has a flat curve, and curves C and D stop at the floor of -48 °C. */
  @Test
  void thinPlateUsesFlatPartOfCurve() {
    assertEquals(-7.8, exemption(MaterialCurve.A, 10.0), 0.1);
    assertEquals(-28.9, exemption(MaterialCurve.B, 10.0), 0.1);
    assertEquals(-48.0, exemption(MaterialCurve.C, 10.0), 1.0e-9);
    assertEquals(-48.0, exemption(MaterialCurve.D, 10.0), 1.0e-9);
  }

  /**
   * Thicker steel never gets a colder limit, there is no jump (the steepest part, curve C just above 10 mm, rises 1 °C
   * per 0.1 mm), and the curves keep their order.
   */
  @Test
  void exemptionCurvesAreContinuousAndRising() {
    double stepMm = 0.1;
    for (double thicknessMm = 1.0; thicknessMm < 99.9; thicknessMm += stepMm) {
      double tougherCurve = Double.POSITIVE_INFINITY;
      for (MaterialCurve curve : MaterialCurve.values()) {
        double here = exemption(curve, thicknessMm);
        double next = exemption(curve, thicknessMm + stepMm);
        String point = curve + " at " + thicknessMm + " mm";
        assertTrue(next >= here - 1.0e-9, point);
        assertTrue(next - here < 1.2, point);
        assertTrue(here <= tougherCurve, point);
        tougherCurve = here;
      }
    }
  }

  /** Reductions of Fig. UCS-66.1: read from the figure, and printed in vessel calculations. */
  @Test
  void stressReductionFollowsFigure() {
    assertEquals(0.0, reduction(1.0), 1.0e-9);
    assertEquals(11.0, reduction(0.8), FIGURE_TOLERANCE_C);
    assertEquals(23.0, reduction(0.6), FIGURE_TOLERANCE_C);
    assertEquals(51.0, reduction(0.4), FIGURE_TOLERANCE_C);
    double[][] printedF = {{0.957, 4.0}, {0.911, 9.0}, {0.805, 19.0}, {0.725, 28.0}, {0.7216, 27.8}, {0.574, 45.0},
        {0.4827, 61.9}, {0.35, 140.0}, {0.162, 140.0}};
    for (double[] point : printedF) {
      assertEquals(point[1] / 1.8, reduction(point[0]), 0.6, "ratio " + point[0]);
    }
  }

  /** Less stress never gives a smaller reduction. */
  @Test
  void stressReductionRisesWhenStressFalls() {
    for (double ratio = 0.02; ratio < 1.0; ratio += 0.01) {
      assertTrue(reduction(ratio - 0.01) >= reduction(ratio), "ratio " + ratio);
    }
  }

  /** The case that the old curves passed: curve B, 50.8 mm, stress ratio 0.6 and a blowdown to -20 °C. */
  @Test
  void coldBlowdownOfThickCurveBPlateFails() {
    MDMTCalculator calculator = new MDMTCalculator(MaterialCurve.B, 50.8).setStressRatio(0.6);
    assertEquals(-6.0, calculator.getMDMT_C(), FIGURE_TOLERANCE_C);
    assertFalse(calculator.isAcceptable(-20.0));
    assertTrue(calculator.report(-20.0).contains("FAIL"));
    assertTrue(calculator.isAcceptable(calculator.getMDMT_C()));
    assertFalse(calculator.isAcceptable(Double.NaN));
    assertTrue(calculator.getWarnings().isEmpty());
  }

  /** Low stress does not take the result below -48 °C, and a ratio of 0.35 or less gives a warning. */
  @Test
  void lowStressStopsAtFloorWithWarning() {
    MDMTCalculator calculator = new MDMTCalculator(MaterialCurve.D, 25.4).setStressRatio(0.35);
    assertEquals(-48.0, calculator.getMDMT_C(), 1.0e-9);
    assertEquals(1, calculator.getWarnings().size());
    assertTrue(calculator.report(-60.0).contains("UCS-66(b)(3)"));
    assertTrue(new MDMTCalculator(MaterialCurve.D, 25.4).setStressRatio(0.36).getWarnings().isEmpty());
  }

  /** Above 100 mm the curves do not apply to welded parts. Low stress must not hide that. */
  @Test
  void thickSectionNeedsImpactTesting() {
    MDMTCalculator calculator = new MDMTCalculator(MaterialCurve.D, 100.1).setStressRatio(0.5);
    assertEquals(50.0, calculator.getMDMT_C(), 1.0e-9);
    assertFalse(calculator.isAcceptable(20.0));
    assertTrue(calculator.report(20.0).contains("above 100 mm"));
    assertTrue(new MDMTCalculator(MaterialCurve.A, 100.0).getMDMT_C() < 50.0);
    assertTrue(new MDMTCalculator(MaterialCurve.D, 100.0).getWarnings().isEmpty());
  }

  /** Bad input is refused, also when it is not a number. */
  @Test
  void invalidInputIsRefused() {
    for (double thickness : new double[] {0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> new MDMTCalculator(MaterialCurve.B, thickness));
    }
    assertThrows(IllegalArgumentException.class, () -> new MDMTCalculator(null, 10.0));
    MDMTCalculator calculator = new MDMTCalculator(MaterialCurve.B, 10.0);
    for (double ratio : new double[] {0.0, -0.1, 1.01, Double.NaN}) {
      assertThrows(IllegalArgumentException.class, () -> calculator.setStressRatio(ratio));
    }
  }

  /** The report uses a decimal point in every locale. */
  @Test
  void reportDoesNotDependOnLocale() {
    Locale original = Locale.getDefault();
    try {
      Locale.setDefault(Locale.GERMANY);
      assertTrue(new MDMTCalculator(MaterialCurve.B, 50.8).report(20.0).contains("50.80 mm"));
    } finally {
      Locale.setDefault(original);
    }
  }
}
