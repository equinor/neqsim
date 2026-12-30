package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Random;
import java.util.function.ToDoubleFunction;
import org.junit.jupiter.api.Test;
import neqsim.process.util.optimizer.SteepestAscentSearch.PointEvaluator;
import neqsim.process.util.optimizer.SteepestAscentSearch.Result;
import neqsim.process.util.optimizer.SteepestAscentSearch.ScoredPoint;

/**
 * Tests {@link SteepestAscentSearch} with functions that have a known maximum.
 *
 * @author NeqSim
 * @version 1.0
 */
class SteepestAscentSearchTest {
  /**
   * Makes an evaluator without limits.
   *
   * @param score function to maximize
   * @return evaluator where every point is feasible
   */
  private static PointEvaluator free(ToDoubleFunction<double[]> score) {
    return (x, candidate) -> new ScoredPoint(x, score.applyAsDouble(x), true);
  }

  /**
   * Runs a search with a tolerance of 1e-5 and 200 iterations.
   *
   * @param evaluator function to maximize
   * @param start start position
   * @return answer of the search
   */
  private static Result search(PointEvaluator evaluator, double... start) {
    return new SteepestAscentSearch(evaluator, 1e-5, 200, 5).search(start);
  }

  /** The maximum of random parabolas is found for 1 to 20 variables, whatever the size and offset of the score. */
  @Test
  void findsPeakOfRandomParabolas() {
    Random random = new Random(767);
    for (int variables : new int[] {1, 2, 5, 20}) {
      for (int trial = 0; trial < 50; trial++) {
        double[] peak = random.doubles(variables, 0.05, 0.95).toArray();
        double[] weight = random.doubles(variables, 1.0, 10.0).toArray();
        double size = Math.pow(10.0, random.nextInt(9) - 3);
        Result result = search(free(x -> {
          double sum = 0.0;
          for (int j = 0; j < x.length; j++) {
            sum += weight[j] * (x[j] - peak[j]) * (x[j] - peak[j]);
          }
          return size * (3.0 - sum);
        }), random.doubles(variables).toArray());
        assertArrayEquals(peak, result.getBest().getFractions(), 1e-4);
      }
    }
  }

  /** A maximum outside the box ends at the bound, and the other variable still reaches its own maximum. */
  @Test
  void stopsAtBoundWithoutHoldingBackOtherVariables() {
    Result result = search(free(x -> 50.0 * x[0] - (x[1] - 0.8) * (x[1] - 0.8)), 0.95, 0.1);
    assertArrayEquals(new double[] {1.0, 0.8}, result.getBest().getFractions(), 1e-3);
    assertEquals(SearchTermination.CONVERGED, result.getTermination());
  }

  /** With one variable the search goes all the way to a hard limit, also when it starts just below it. */
  @Test
  void reachesHardLimitWithOneVariable() {
    PointEvaluator limited = (x, candidate) -> new ScoredPoint(x, x[0] <= 0.66 ? x[0] : -1.0, x[0] <= 0.66);
    for (double start : new double[] {0.0, 0.3, 0.6595, 0.66}) {
      Result result = search(limited, start);
      assertEquals(0.66, result.getBest().getFractions()[0], 1e-5, "start " + start);
      assertTrue(result.getBest().isFeasible());
      assertEquals(SearchTermination.CONVERGED, result.getTermination());
    }
  }

  /** With two variables a sloping hard limit is reported, because a point along the limit is better. */
  @Test
  void reportsHardLimitWithTwoVariables() {
    PointEvaluator limited = (x, candidate) -> {
      boolean feasible = x[0] + x[1] <= 1.0;
      return new ScoredPoint(x, feasible ? 2.0 * x[0] + x[1] : -10.0, feasible);
    };
    Result result = search(limited, 0.1, 0.1);
    assertEquals(SearchTermination.HARD_LIMIT, result.getTermination());
    assertEquals(1.0, result.getBest().getFractions()[0] + result.getBest().getFractions()[1], 1e-4);
  }

  /** A flat score gives the start value, and an unusable one is not called converged. */
  @Test
  void handlesFlatFailedAndNaNScores() {
    Result flat = search(free(x -> 7.0), 0.3);
    assertEquals(0.3, flat.getBest().getFractions()[0]);
    assertEquals(SearchTermination.CONVERGED, flat.getTermination());
    assertEquals(SearchTermination.NO_IMPROVING_STEP, search(free(x -> Double.NaN), 0.3).getTermination());

    // The calculation fails above 0.5. The search must stay below and still find the maximum there.
    Result partlyFailed = search(free(x -> x[0] > 0.5 ? Double.NaN : -Math.abs(x[0] - 0.5)), 0.1);
    assertEquals(0.5, partlyFailed.getBest().getFractions()[0], 1e-3);
  }

  /** A peak of the penalty behind the hard limit is not an answer. */
  @Test
  void reportsWhenNoFeasiblePointIsFound() {
    PointEvaluator trap = (x, candidate) -> new ScoredPoint(x, -100.0 - (x[0] - 0.8) * (x[0] - 0.8), x[0] < 0.2);
    Result result = search(trap, 0.7);
    assertFalse(result.getBest().isFeasible());
    assertEquals(SearchTermination.NO_FEASIBLE_POINT, result.getTermination());
  }

  /** Too few iterations are reported, and a tolerance that is not positive is refused. */
  @Test
  void reportsIterationLimitAndRefusesBadTolerance() {
    PointEvaluator slow = free(x -> -(x[0] - 0.9) * (x[0] - 0.9) - 80.0 * (x[1] - 0.2) * (x[1] - 0.2));
    assertEquals(SearchTermination.ITERATION_LIMIT,
        new SteepestAscentSearch(slow, 1e-5, 2, 5).search(new double[] {0.1, 0.9}).getTermination());
    assertThrows(IllegalArgumentException.class, () -> new SteepestAscentSearch(slow, 0.0, 10, 5));
    assertThrows(IllegalArgumentException.class, () -> new SteepestAscentSearch(slow, Double.NaN, 10, 5));
  }
}
