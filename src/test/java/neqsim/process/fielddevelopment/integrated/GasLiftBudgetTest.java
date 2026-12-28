package neqsim.process.fielddevelopment.integrated;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Random;
import org.junit.jupiter.api.Test;
import neqsim.process.fielddevelopment.integrated.GasLiftNetworkOptimizer.AllocationResult;

/**
 * Budget and physical curve checks for the field lifetime examples in NeqSim-Colab issue 605.
 *
 * @author NeqSim
 * @version 1.0
 */
class GasLiftBudgetTest {
  private static final double[] LIFT = {0, 40000, 80000, 130000, 190000, 250000};

  @Test
  void reproducesFieldStudyWithoutSpendingUnavailableGas() {
    checkStudy(new double[][] {{0, 722, 920, 1080, 1200, 1260}, {0, 445, 624, 738, 825, 871},
        {0, 227, 403, 496, 557, 592}, {0, 104, 254, 338, 386, 413}}, new double[] {1771, 2297, 2632.2});
  }

  @Test
  void paysKickOffCostBeforeCountingOil() {
    checkStudy(
        new double[][] {{0, 0, 0, 651, 805, 896}, {0, 0, 0, 0, 461, 523}, {0, 0, 0, 0, 0, 302}, {0, 0, 0, 0, 0, 99}},
        new double[] {805 + 91.0 / 6.0, 1189, 1419});
  }

  private void checkStudy(double[][] oil, double[] expected) {
    GasLiftNetworkOptimizer opt = new GasLiftNetworkOptimizer();
    for (int i = 0; i < oil.length; i++) {
      opt.addWell("A" + i, new GasLiftPerformanceCurve(LIFT, oil[i]));
    }
    for (int i = 0; i < expected.length; i++) {
      double budget = 200000 + i * 150000;
      AllocationResult result = opt.allocate(budget);
      assertTrue(result.isSearchComplete());
      assertEquals(budget, result.getTotalLift(), 1.0e-8);
      assertEquals(expected[i], result.getTotalOil(), 1.0e-8);
    }
  }

  @Test
  void agreesWithIndependentIntegerEnumeration() {
    // On a piecewise-linear cell a vertex has at most one interpolated well. Integer knots and a single integer
    // budget make that remaining rate integral too. Exhaustive integer enumeration is therefore exact here.
    Random random = new Random(605);
    for (int trial = 0; trial < 100; trial++) {
      GasLiftNetworkOptimizer opt = new GasLiftNetworkOptimizer();
      GasLiftPerformanceCurve[] curves = new GasLiftPerformanceCurve[3];
      for (int i = 0; i < curves.length; i++) {
        curves[i] = new GasLiftPerformanceCurve(new double[] {0, 2, 5, 7},
            new double[] {2, random.nextInt(8), random.nextInt(10), random.nextInt(13)});
        opt.addWell("W" + i, curves[i]);
      }
      int budget = random.nextInt(23);
      double best = 0.0;
      for (int a = 0; a <= budget; a++) {
        for (int b = 0; b <= budget - a; b++) {
          for (int c = 0; c <= budget - a - b; c++) {
            best = Math.max(best, curves[0].oilRateAt(a) + curves[1].oilRateAt(b) + curves[2].oilRateAt(c));
          }
        }
      }
      AllocationResult result = opt.allocate(budget);
      assertTrue(result.isSearchComplete());
      assertTrue(result.getTotalLift() <= budget);
      assertEquals(best, result.getTotalOil(), 1.0e-10);
      assertEquals(budget, result.getTotalLift() + result.getUnusedLift(), 1.0e-12);
    }
  }

  @Test
  void mixedPortfolioSharesMarginalSlopeAndReportsSurplus() {
    GasLiftNetworkOptimizer opt = new GasLiftNetworkOptimizer();
    opt.addWell("smooth", new GasLiftPerformanceCurve(0.0, 4.0, 1.0, 10.0));
    opt.addWell("table", new GasLiftPerformanceCurve(new double[] {0, 5}, new double[] {0, 5}));
    // The smooth marginal rate 2/sqrt(L) - 1 equals the table slope at L = 1.
    AllocationResult result = opt.allocate(3.0);
    assertEquals(1.0, result.getLiftRates().get("smooth"), 1.0e-12);
    assertEquals(2.0, result.getLiftRates().get("table"), 1.0e-12);
    assertEquals(11.0, opt.allocate(20.0).getUnusedLift(), 1.0e-12);
  }

  @Test
  void boundedSearchReportsUnresolvedKickOffCombinations() {
    GasLiftNetworkOptimizer opt = new GasLiftNetworkOptimizer();
    for (int i = 0; i < 20; i++) {
      opt.addWell("W" + i, new GasLiftPerformanceCurve(new double[] {0, 1, 2}, new double[] {0, 0, 1}));
    }
    AllocationResult result = opt.allocate(19.0);
    assertFalse(result.isSearchComplete());
    assertTrue(result.getTotalLift() <= 19.0);
    assertEquals(9.0, result.getTotalOil(), 1.0e-12);
  }

  @Test
  void rejectsInvalidInputs() {
    GasLiftNetworkOptimizer opt = new GasLiftNetworkOptimizer();
    assertThrows(IllegalArgumentException.class, () -> opt.allocate(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> opt.allocate(-1.0));
    GasLiftPerformanceCurve bad = new GasLiftPerformanceCurve(new double[] {0, 0}, new double[] {0, 5});
    opt.addWell("A", bad);
    assertThrows(IllegalArgumentException.class, () -> opt.addWell("A", bad));
    assertThrows(IllegalArgumentException.class, () -> opt.allocate(1.0));
  }
}
