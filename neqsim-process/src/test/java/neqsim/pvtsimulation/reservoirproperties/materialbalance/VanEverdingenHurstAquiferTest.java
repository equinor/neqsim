package neqsim.pvtsimulation.reservoirproperties.materialbalance;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link VanEverdingenHurstAquifer}.
 */
public class VanEverdingenHurstAquiferTest {

  @Test
  public void testInfiniteActingPdMonotonic() {
    double prev = 0.0;
    double[] tDs = {0.005, 0.05, 0.5, 5.0, 50.0, 150.0, 500.0, 5000.0};
    for (double tD : tDs) {
      double pd = VanEverdingenHurstAquifer.infiniteActingPd(tD);
      Assertions.assertTrue(pd > prev, "P_D should increase with t_D at t_D = " + tD);
      Assertions.assertTrue(pd > 0.0);
      prev = pd;
    }
  }

  @Test
  public void testLateTimeApproachesSemilog() {
    // At large t_D the infinite-acting solution approaches 0.5(ln t_D + 0.80907).
    double tD = 1.0e5;
    double pd = VanEverdingenHurstAquifer.infiniteActingPd(tD);
    double semilog = 0.5 * (Math.log(tD) + 0.80907);
    Assertions.assertEquals(semilog, pd, semilog * 0.03, "Late-time P_D should approach the semilog line");
  }

  @Test
  public void testFiniteAquiferBounded() {
    double reD = 5.0;
    double pdInfinite = VanEverdingenHurstAquifer.dimensionlessPressure(100.0, Double.POSITIVE_INFINITY);
    double pdFinite = VanEverdingenHurstAquifer.dimensionlessPressure(100.0, reD);
    Assertions.assertTrue(pdFinite >= pdInfinite, "Bounded P_D should exceed infinite-acting at late time");
  }

  @Test
  public void testCarterTracyInfluxIncreases() {
    double[] tD = {0.0, 10.0, 20.0, 40.0, 80.0, 160.0};
    double[] deltaP = {0.0, 5.0, 12.0, 22.0, 35.0, 50.0};
    double u = VanEverdingenHurstAquifer.aquiferConstant(0.20, 1.0e-4, 30.0, 3000.0, 180.0);
    double[] we = VanEverdingenHurstAquifer.cumulativeInfluxCarterTracy(tD, deltaP, u, Double.POSITIVE_INFINITY);
    Assertions.assertEquals(0.0, we[0], 1.0e-12);
    for (int i = 1; i < we.length; i++) {
      Assertions.assertTrue(we[i] >= we[i - 1], "Cumulative influx should be non-decreasing");
    }
    Assertions.assertTrue(we[we.length - 1] > 0.0, "Total influx should be positive");
  }

  @Test
  public void testDimensionlessTimePositive() {
    double tD = VanEverdingenHurstAquifer.dimensionlessTime(1.0e-13, 8.64e7, 0.2, 5.0e-4, 1.0e-9, 3000.0);
    Assertions.assertTrue(tD > 0.0);
  }

  @Test
  public void testAqutabExportFormat() {
    double[] tD = {1.0, 10.0, 100.0, 1000.0};
    String aqutab = VanEverdingenHurstAquifer.exportAqutab(tD, Double.POSITIVE_INFINITY);
    Assertions.assertTrue(aqutab.startsWith("AQUTAB"), "Export should start with AQUTAB keyword");
    Assertions.assertTrue(aqutab.trim().endsWith("/"), "Table should be terminated with a slash");
  }

  /** Before the pressure signal has returned from the outer boundary, the size of the aquifer cannot matter. */
  @Test
  public void testBoundedAquiferIsInfiniteActingAtEarlyTime() {
    double infinite = VanEverdingenHurstAquifer.dimensionlessPressure(0.1, Double.POSITIVE_INFINITY);
    double infiniteSlope = VanEverdingenHurstAquifer.dimensionlessPressureDerivative(0.1, Double.POSITIVE_INFINITY);
    for (double reD : new double[] {2.0, 3.0, 4.0, 6.0, 8.0, 10.0, 30.0, 1.0e3, 1.0e6}) {
      double tolerance = reD == 2.0 ? 1.0e-3 : 1.0e-9;
      Assertions.assertEquals(infinite, VanEverdingenHurstAquifer.dimensionlessPressure(0.1, reD), tolerance,
          "P_D at r_eD = " + reD);
      Assertions.assertEquals(infiniteSlope, VanEverdingenHurstAquifer.dimensionlessPressureDerivative(0.1, reD),
          20.0 * tolerance, "slope at r_eD = " + reD);
    }
  }

  /** A larger aquifer supports the pressure better, so that the pressure drop never rises with its size. */
  @Test
  public void testPressureDropFallsWithAquiferSize() {
    double[] radii = {1.01, 1.1, 1.5, 2.0, 3.0, 6.0, 10.0, 50.0, 1.0e3, 1.0e6, Double.POSITIVE_INFINITY};
    for (double tD = 1.0e-4; tD < 1.0e6; tD *= 3.0) {
      double previous = Double.POSITIVE_INFINITY;
      for (double reD : radii) {
        double pd = VanEverdingenHurstAquifer.dimensionlessPressure(tD, reD);
        Assertions.assertTrue(pd <= previous * (1.0 + 1.0e-10), "t_D = " + tD + ", r_eD = " + reD);
        previous = pd;
      }
    }
  }

  /** The radius argument and a prepared response must give the same table, export and influx, also in turn. */
  @Test
  public void testRadiusArgumentUsesTheSealedAnnulus() {
    double[] tD = {0.0, 0.01, 0.1, 1.0, 20.0, 100.0, 1.0e4};
    double[] deltaP = {0.0, 1.0, 3.0, 5.0, 9.0, 12.0, 15.0};
    for (double reD : new double[] {1.5, 6.0, 40.0, 6.0, 1.5}) {
      FiniteRadialAquiferInfluence annulus = new FiniteRadialAquiferInfluence(reD);
      Assertions.assertArrayEquals(VanEverdingenHurstAquifer.influenceTable(tD, annulus),
          VanEverdingenHurstAquifer.influenceTable(tD, reD));
      Assertions.assertEquals(VanEverdingenHurstAquifer.exportAqutab(tD, annulus),
          VanEverdingenHurstAquifer.exportAqutab(tD, reD));
      Assertions.assertArrayEquals(VanEverdingenHurstAquifer.cumulativeInfluxCarterTracy(tD, deltaP, 7.0, annulus),
          VanEverdingenHurstAquifer.cumulativeInfluxCarterTracy(tD, deltaP, 7.0, reD));
    }
  }

  /** After a long time a sealed aquifer has given up the water that its compressibility allows, and no more. */
  @Test
  public void testBoundedInfluxEndsAtTheStorageOfTheAquifer() {
    double[] tD = {0.0, 0.1, 1.0, 10.0, 100.0, 1.0e3, 1.0e5, 1.0e7};
    double[] deltaP = {10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0};
    for (double reD : new double[] {1.5, 5.0, 25.0}) {
      double[] we = VanEverdingenHurstAquifer.cumulativeInfluxCarterTracy(tD, deltaP, 3.0, reD);
      double storage = 3.0 * 10.0 * 0.5 * (reD * reD - 1.0);
      Assertions.assertEquals(storage, we[we.length - 1], 1.0e-6 * storage, "r_eD = " + reD);
      for (int i = 1; i < we.length; i++) {
        Assertions.assertTrue(we[i] >= we[i - 1] * (1.0 - 1.0e-12) && we[i] <= storage * (1.0 + 1.0e-12));
      }
    }
  }

  /** An outer radius inside or at the inner radius is an input error, and must not become an infinite aquifer. */
  @Test
  public void testImpossibleOuterRadiusIsRefused() {
    double[] tD = {0.0, 1.0};
    for (double reD : new double[] {Double.NaN, Double.MIN_VALUE, 0.5, 1.0, Math.nextDown(1.01)}) {
      Assertions.assertThrows(IllegalArgumentException.class,
          () -> VanEverdingenHurstAquifer.dimensionlessPressure(1.0e-9, reD));
      Assertions.assertThrows(IllegalArgumentException.class,
          () -> VanEverdingenHurstAquifer.dimensionlessPressureDerivative(1.0, reD));
      Assertions.assertThrows(IllegalArgumentException.class, () -> VanEverdingenHurstAquifer.influenceTable(tD, reD));
      Assertions.assertThrows(IllegalArgumentException.class, () -> VanEverdingenHurstAquifer.exportAqutab(tD, reD));
      Assertions.assertThrows(IllegalArgumentException.class,
          () -> VanEverdingenHurstAquifer.cumulativeInfluxCarterTracy(tD, tD, 0.0, reD));
    }
    for (double time : new double[] {-1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      Assertions.assertThrows(IllegalArgumentException.class,
          () -> VanEverdingenHurstAquifer.dimensionlessPressure(time, 5.0));
      Assertions.assertThrows(IllegalArgumentException.class,
          () -> VanEverdingenHurstAquifer.influenceTable(new double[] {1.0, time}, 5.0));
    }
  }

  /** The documented ways to ask for an infinite aquifer stay equal. */
  @Test
  public void testInfiniteAquiferConventions() {
    double expected = VanEverdingenHurstAquifer.infiniteActingPd(1.0e6);
    for (double reD : new double[] {Double.POSITIVE_INFINITY, 0.0, -1.0, Double.NEGATIVE_INFINITY, 1.0e13,
        Double.MAX_VALUE}) {
      Assertions.assertEquals(expected, VanEverdingenHurstAquifer.dimensionlessPressure(1.0e6, reD), "r_eD = " + reD);
    }
  }
}
