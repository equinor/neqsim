package neqsim.process.fielddevelopment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests the dimensionless radial flow solutions against values calculated independently with mpmath.
 *
 * @author ESOL
 * @version 1.0
 */
class RadialFlowPressureTest {
  /**
   * The exponential integral is right on both sides of the change of method at x = 1.
   *
   * @param x argument
   * @param expected E1(x) from mpmath
   */
  @ParameterizedTest
  @CsvSource({"1e-6, 13.238295893062", "0.01, 4.0379295765381", "0.5, 0.55977359477616", "0.999999, 0.21938430227533",
      "1, 0.21938393439552", "1.5, 0.10001958240663", "5, 0.0011482955912753", "20, 9.8355252906499e-11"})
  void exponentialIntegralMatchesReference(double x, double expected) {
    assertEquals(expected, RadialFlowPressure.exponentialIntegralE1(x), 1e-11 * expected);
  }

  /** Time zero gives no pressure drop, and very large arguments do not give NaN. */
  @Test
  void exponentialIntegralGoesToZero() {
    assertEquals(0.0, RadialFlowPressure.exponentialIntegralE1(1000.0), 0.0);
    assertEquals(0.0, RadialFlowPressure.infinite(0.0), 0.0);
  }

  /**
   * Compares the series with the solution for a well with a real radius, from numerical Laplace inversion.
   *
   * @param boundaryTime time as eta t / re^2
   * @param closed reference for the closed circle, re / rw = 1000
   * @param constantPressure reference for constant pressure at the boundary, re / rw = 1000
   */
  @ParameterizedTest
  @CsvSource({"0.06, 5.9056427, 5.9056426", "0.1, 6.1610615, 6.1610116", "0.25, 6.6363859, 6.6052299",
      "1, 8.1577702, 6.9038048"})
  void boundedSolutionsMatchLaplaceInversion(double boundaryTime, double closed, double constantPressure) {
    double timeD = boundaryTime * 1.0e6;
    assertEquals(closed, RadialFlowPressure.closedCircle(timeD, 1000.0), 2e-4);
    assertEquals(constantPressure, RadialFlowPressure.constantPressureCircle(timeD, 1000.0), 2e-4);
  }

  /**
   * There is no step where the bounded solutions leave the infinite solution.
   *
   * @param radiusRatio outer radius divided by well radius
   */
  @ParameterizedTest
  @CsvSource({"200", "5000", "100000"})
  void noStepWhenTheBoundaryIsFelt(double radiusRatio) {
    double change = RadialFlowPressure.BOUNDARY_ARRIVAL_TIME * radiusRatio * radiusRatio;
    double before = RadialFlowPressure.infinite(change * (1.0 - 1e-9));
    double tolerance = 1e-4;
    assertEquals(before, RadialFlowPressure.closedCircle(change * (1.0 + 1e-9), radiusRatio), tolerance);
    assertEquals(before, RadialFlowPressure.constantPressureCircle(change * (1.0 + 1e-9), radiusRatio), tolerance);
  }

  /** The pressure drop never becomes smaller during production, for any boundary. */
  @Test
  void pressureDropNeverFalls() {
    double infinite = 0.0;
    double closed = 0.0;
    double constantPressure = 0.0;
    for (double timeD = 1e-3; timeD < 1e9; timeD *= 1.05) {
      double nextInfinite = RadialFlowPressure.infinite(timeD);
      double nextClosed = RadialFlowPressure.closedCircle(timeD, 5000.0);
      double nextConstantPressure = RadialFlowPressure.constantPressureCircle(timeD, 5000.0);
      assertTrue(nextInfinite >= infinite, "infinite at tD " + timeD);
      assertTrue(nextClosed >= closed, "closed at tD " + timeD);
      assertTrue(nextConstantPressure >= constantPressure - 1e-12, "constant pressure at tD " + timeD);
      infinite = nextInfinite;
      closed = nextClosed;
      constantPressure = nextConstantPressure;
    }
  }
}
