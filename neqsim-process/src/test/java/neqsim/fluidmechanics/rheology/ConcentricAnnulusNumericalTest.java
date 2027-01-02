package neqsim.fluidmechanics.rheology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Numerical sensitivity regressions for the laminar annulus; reference values use independent adaptive quadrature and
 * Brent root finding (Newtonian case uses high-precision analytical Poiseuille flow).
 *
 * @author NeqSim
 * @version 1.0
 */
class ConcentricAnnulusNumericalTest {
  /** Tests narrow-gap cancellation, positive yield, and a wide power-law annulus with signed flow. */
  @Test
  void referenceCases() {
    double[][] cases = {{0.9999, 1, 0, 1000.0100000000001, 3.490518876480923e-13},
        {0.9999, 0.65, 5, 1000000.0100003876, 1.3420095903936197e-29},
        {0.9999, 0.65, 5, 1010000.0000003915, 2.254169615372451e-14},
        {0.95, 2, 5, 2000.0000199999981, 2.9477469831732604e-17},
        {0.95, 2, 5, 2019.9999999999982, 2.9069977518848914e-8},
        {0.01, 0.65, 0, 1000.0100000000001, 4.286285546707439},
        {1e-6, 1.8, 5, 200.00020000019998, 0.0036986049942000715},
        {0.025, 0.35, 5, 1128.2051282051282, 6569.715988845176},
        {0.05, 0.25, 0, 100, 334.2616237934757}};
    for (double[] row : cases) {
      ConcentricAnnulus annulus = new ConcentricAnnulus(0.1 * row[0], 0.1);
      HerschelBulkley fluid = new HerschelBulkley(row[2], 0.15, row[1]);
      for (int sign : new int[] {-1, 1}) {
        double gradient = sign * row[3];
        double rate = sign * row[4];
        assertEquals(rate, annulus.laminarFlow(fluid, gradient), Math.abs(rate) * 1e-5);
        double inverse = annulus.pressureGradient(fluid, rate);
        assertEquals(gradient, inverse, Math.abs(gradient) * 1e-5);
        assertEquals(rate, annulus.laminarFlow(fluid, inverse), Math.abs(rate) * 1e-9);
      }
    }
  }

  /** Verifies a very wide Bingham annulus using independent analytical antiderivatives. */
  @Test
  void wideBinghamAnnulus() {
    ConcentricAnnulus annulus = new ConcentricAnnulus(0.00001, 0.1);
    HerschelBulkley fluid = new HerschelBulkley(10, 0.15, 1);
    double gradient = 2200.2200220022;
    double rate = 0.4515770518092737;
    for (int sign : new int[] {-1, 1}) {
      assertEquals(sign * rate, annulus.laminarFlow(fluid, sign * gradient), rate * 1e-6);
      assertEquals(sign * gradient, annulus.pressureGradient(fluid, sign * rate), gradient * 1e-6);
    }
  }

  /** Rejects a prescribed positive rate too small for any representable scalar gradient above yield. */
  @Test
  void unrepresentableRate() {
    ConcentricAnnulus annulus = new ConcentricAnnulus(0.05, 0.1);
    HerschelBulkley fluid = new HerschelBulkley(5, 0.15, 1);
    assertThrows(ArithmeticException.class, () -> annulus.pressureGradient(fluid, 1e-100));
  }
}
