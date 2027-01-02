package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Checks the Taylor series arithmetic against derivatives in closed form.
 *
 * @author esol
 * @version 1.0
 */
class PackingFractionSeriesTest {
  /** Packing fraction of the tests. */
  private static final double ETA = 0.3;

  /**
   * Checks the value and the first derivatives of a series.
   *
   * @param series the series
   * @param expected value, first derivative, second derivative and so on
   */
  private static void assertDerivatives(PackingFractionSeries series, double... expected) {
    for (int degree = 0; degree < expected.length; degree++) {
      assertEquals(expected[degree], series.derivative(degree), 1.0e-13 * Math.max(1.0, Math.abs(expected[degree])),
          "derivative " + degree);
    }
  }

  @Test
  void elementaryFunctionsHaveTheirKnownDerivatives() {
    PackingFractionSeries eta = PackingFractionSeries.variable(ETA, 3);
    double e = Math.exp(2.0 * ETA);
    assertDerivatives(eta.times(2.0).exp(), e, 2.0 * e, 4.0 * e, 8.0 * e);
    assertDerivatives(eta.log(), Math.log(ETA), 1.0 / ETA, -1.0 / (ETA * ETA), 2.0 / (ETA * ETA * ETA));
    assertDerivatives(eta.times(eta).times(eta), ETA * ETA * ETA, 3.0 * ETA * ETA, 6.0 * ETA, 6.0);
    double x = 1.0 - ETA;
    assertDerivatives(PackingFractionSeries.constant(1.0, 3).dividedBy(eta.times(-1.0).plus(1.0)), 1.0 / x,
        1.0 / (x * x), 2.0 / (x * x * x), 6.0 / (x * x * x * x));
  }

  @Test
  void inverseOperationsReturnTheOriginalSeries() {
    PackingFractionSeries f = MiePairPerturbation.hardSphereContact(PackingFractionSeries.variable(ETA, 4));
    PackingFractionSeries g = MiePairPerturbation.hardSphereEnergy(PackingFractionSeries.variable(ETA, 4));
    for (int degree = 0; degree <= 4; degree++) {
      double size = Math.abs(f.derivative(degree));
      assertEquals(f.derivative(degree), f.log().exp().derivative(degree), 1.0e-12 * size);
      assertEquals(f.derivative(degree), f.times(g).dividedBy(g).derivative(degree), 1.0e-12 * size);
    }
  }

  @Test
  void differentiationAndMixedOrdersKeepOnlyKnownDerivatives() {
    PackingFractionSeries eta = PackingFractionSeries.variable(ETA, 3);
    PackingFractionSeries slope = eta.times(eta).times(eta).differentiate();
    assertEquals(2, slope.order());
    assertDerivatives(slope, 3.0 * ETA * ETA, 6.0 * ETA, 6.0);
    assertEquals(1, eta.plus(2.0, PackingFractionSeries.variable(ETA, 1)).order());
    assertEquals(0, eta.times(PackingFractionSeries.variable(ETA, 0)).order());
  }

  @Test
  void invalidNumbersAreFound() {
    assertTrue(PackingFractionSeries.variable(ETA, 2).isFinite());
    assertFalse(PackingFractionSeries.variable(-ETA, 2).log().isFinite());
    assertFalse(PackingFractionSeries.constant(1.0, 2).dividedBy(PackingFractionSeries.variable(0.0, 2)).isFinite());
  }
}
