package neqsim.thermodynamicoperations.flashops;

import static neqsim.thermo.ThermodynamicModelSettings.phaseFractionMinimumLimit;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

/**
 * Phase fraction and input ownership checks for the array-based Rachford-Rice solvers.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class RachfordRiceTest {
  /**
   * Verify both public solver selections and restore the process-wide setting even on a failure.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void testCalcBeta() throws Exception {
    double[] z = {0.7, 0.3};
    double[] k = {2.0, 0.01};
    RachfordRice solver = new RachfordRice();
    String original = RachfordRice.getMethod();
    try {
      assertEquals(0.407070707, solver.calcBeta(k, z), 1e-6);
      for (String method : new String[] {"Nielsen2023", "Michelsen2001"}) {
        RachfordRice.setMethod(method);
        assertEquals(0.407070707, solver.calcBeta(k, z), 1e-6);
      }
    } finally {
      RachfordRice.setMethod(original);
    }
  }

  /**
   * Check input ownership for a binary endpoint and a vapor-rich two-phase mixture containing an ion.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void testCalcBetaNielsen2023DoesNotMutateInputArray() throws Exception {
    RachfordRice solver = new RachfordRice();
    double[] binaryK = {5.0, 0.2};
    double[] binaryZ = {0.9, 0.1};
    assertEquals(1.0 - phaseFractionMinimumLimit, solver.calcBetaNielsen2023(binaryK, binaryZ));
    assertArrayEquals(new double[] {5.0, 0.2}, binaryK, 0.0);
    assertArrayEquals(new double[] {0.9, 0.1}, binaryZ, 0.0);

    double[] z = {0.63, 0.27, 0.10};
    double[] k = {5.0, 0.2, 1e-40};
    double[] originalK = k.clone();
    double[] originalZ = z.clone();
    assertEquals(0.8, solver.calcBetaNielsen2023(k, z), 1e-10);
    assertArrayEquals(originalK, k, 0.0);
    assertArrayEquals(originalZ, z, 0.0);
  }

  /**
   * Check that the Michelsen getter follows the returned value as the phase count changes.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void michelsenRefreshesSinglePhaseFractions() throws Exception {
    RachfordRice solver = new RachfordRice();
    double[] z = {0.5, 0.5};
    assertEquals(0.5, solver.calcBetaMichelsen2001(new double[] {2.0, 0.5}, z), 1e-12);
    assertEquals(phaseFractionMinimumLimit, solver.calcBetaMichelsen2001(new double[] {0.2, 0.5}, z));
    assertArrayEquals(new double[] {phaseFractionMinimumLimit, 1.0 - phaseFractionMinimumLimit}, solver.getBeta());
    assertEquals(1.0 - phaseFractionMinimumLimit, solver.calcBetaMichelsen2001(new double[] {2.0, 3.0}, z));
    assertArrayEquals(new double[] {1.0 - phaseFractionMinimumLimit, phaseFractionMinimumLimit}, solver.getBeta());
  }

  /**
   * Check that the Nielsen getter follows the returned value as the phase count changes.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void nielsenRefreshesSinglePhaseFractions() throws Exception {
    RachfordRice solver = new RachfordRice();
    double[] z = {0.5, 0.5};
    assertEquals(0.5, solver.calcBetaNielsen2023(new double[] {2.0, 0.5}, z), 1e-12);
    assertEquals(1.0 - phaseFractionMinimumLimit, solver.calcBetaNielsen2023(new double[] {2.0, 3.0}, z));
    assertArrayEquals(new double[] {1.0 - phaseFractionMinimumLimit, phaseFractionMinimumLimit}, solver.getBeta());
    assertEquals(phaseFractionMinimumLimit, solver.calcBetaNielsen2023(new double[] {0.2, 0.5}, z));
    assertArrayEquals(new double[] {phaseFractionMinimumLimit, 1.0 - phaseFractionMinimumLimit}, solver.getBeta());
  }

  /**
   * When K values are 1 +/- d, the exact root is (z0 - z1) / d. Use exactly representable inputs.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void binarySplitResolvesRatiosCloseToUnity() throws Exception {
    RachfordRice solver = new RachfordRice();
    double d = Math.scalb(1.0, -35);
    for (double fraction : new double[] {0.25, 0.75}) {
      double light = (1.0 + fraction * d) / 2.0;
      assertEquals(fraction,
          solver.calcBetaNielsen2023(new double[] {1.0 + d, 1.0 - d}, new double[] {light, 1.0 - light}), 1e-12);
      assertEquals(fraction,
          solver.calcBetaNielsen2023(new double[] {1.0 - d, 1.0 + d}, new double[] {1.0 - light, light}), 1e-12);
      assertArrayEquals(new double[] {fraction, 1.0 - fraction}, solver.getBeta(), 1e-12);
    }
  }

  /**
   * With symmetric offsets of three ulps and a feed difference of one ulp, the exact root is one third. Rounding the
   * two products separately before adding them gives four ninths.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void binarySplitRetainsCancellationBetweenWeightedRatios() throws Exception {
    double ulp = Math.ulp(1.0);
    double[] k = {1.0 + 3.0 * ulp, 1.0 - 3.0 * ulp};
    double[] z = {0.5 + ulp / 2.0, 0.5 - ulp / 2.0};
    assertEquals(1.0 / 3.0, new RachfordRice().calcBetaNielsen2023(k, z), 1e-15);
  }

  /**
   * Sweep a binary feed across both endpoints. At equilibrium the light component has liquid mole fraction 0.2 and
   * vapor mole fraction 0.8, so the lever rule gives the expected fraction independently.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void binarySplitMatchesLeverRuleAndRespectsPhaseLimits() throws Exception {
    RachfordRice solver = new RachfordRice();
    double[] k = {4.0, 0.25};
    for (int i = 1; i < 100; i++) {
      double light = i / 100.0;
      double expected = Math.max(phaseFractionMinimumLimit,
          Math.min(1.0 - phaseFractionMinimumLimit, (light - 0.2) / 0.6));
      double[] z = {light, 1.0 - light};
      assertEquals(expected, solver.calcBetaNielsen2023(k, z), 1e-14);
      assertArrayEquals(new double[] {expected, 1.0 - expected}, solver.getBeta(), 1e-14);
      assertArrayEquals(new double[] {4.0, 0.25}, k);
      assertArrayEquals(new double[] {light, 1.0 - light}, z);
    }
  }

  /**
   * A very volatile neutral component must survive inversion. The two heavy components have identical K, giving the
   * limiting binary root 0.6 / (1 - 0.2) as the light K tends to infinity.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void reciprocalDoesNotTurnVolatileComponentIntoIon() throws Exception {
    double[] k = {1e40, 0.2, 0.2};
    double[] z = {0.6, 0.2, 0.2};
    assertEquals(0.75, new RachfordRice().calcBetaNielsen2023(k, z), 1e-10);
  }
}
