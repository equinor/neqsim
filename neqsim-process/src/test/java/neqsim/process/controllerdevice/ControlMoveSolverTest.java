package neqsim.process.controllerdevice;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Checks that {@link ControlMoveSolver} keeps the firm limits and finds the cheapest moves.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ControlMoveSolverTest {
  /** Number of random problems. */
  private static final int PROBLEM_COUNT = 300;

  /** Number of random points that try to be better than the answer. */
  private static final int RIVAL_COUNT = 400;

  /**
   * The problem is convex. The answer is therefore the best one when no allowed point near it is better: either less
   * total excess of the quality limits, or the same excess at a lower cost.
   */
  @Test
  void noAllowedPointIsBetterThanTheAnswer() {
    Random random = new Random(824);
    for (int problem = 0; problem < PROBLEM_COUNT; problem++) {
      int count = 1 + random.nextInt(5);
      double[] wish = new double[count];
      double[] weights = new double[count];
      double[] previous = new double[count];
      double[] lower = new double[count];
      double[] upper = new double[count];
      double[] moveRow = new double[count];
      for (int i = 0; i < count; i++) {
        previous[i] = 100.0 * random.nextDouble();
        wish[i] = previous[i] + 10.0 * random.nextGaussian();
        weights[i] = Math.pow(10.0, 2.0 * random.nextDouble() - 1.0);
        lower[i] = Math.max(0.0, previous[i] - 5.0);
        upper[i] = Math.min(100.0, previous[i] + 5.0);
        moveRow[i] = 1.0;
      }
      List<double[]> qualityRows = new ArrayList<>();
      List<Double> qualityBounds = new ArrayList<>();
      int qualityCount = 1 + random.nextInt(3);
      for (int quality = 0; quality < qualityCount; quality++) {
        double[] row = new double[count];
        for (int i = 0; i < count; i++) {
          row[i] = random.nextGaussian();
        }
        qualityRows.add(row);
        qualityBounds.add(8.0 * random.nextGaussian());
      }

      double[] answer = ControlMoveSolver.solve(wish, weights, previous, lower, upper,
          Collections.singletonList(moveRow), Collections.singletonList(4.0), qualityRows, qualityBounds);

      assertTrue(isAllowed(answer, previous, lower, upper, 1.0e-9), "Problem " + problem + " keeps the firm limits");
      double excess = squaredExcess(answer, previous, weights, qualityRows, qualityBounds);
      double cost = cost(answer, wish, weights);
      for (int trial = 0; trial < RIVAL_COUNT; trial++) {
        double distance = Math.pow(10.0, -3.0 * random.nextDouble());
        double[] rival = new double[count];
        for (int i = 0; i < count; i++) {
          rival[i] = Math.max(lower[i], Math.min(upper[i], answer[i] + distance * random.nextGaussian()));
        }
        if (isAllowed(rival, previous, lower, upper, 0.0)) {
          double rivalExcess = squaredExcess(rival, previous, weights, qualityRows, qualityBounds);
          assertTrue(rivalExcess >= excess - 1.0e-9, "Problem " + problem + " has the smallest excess");
          if (rivalExcess <= 0.0) {
            assertTrue(cost(rival, wish, weights) >= cost - 1.0e-7, "Problem " + problem + " has the lowest cost");
          }
        }
      }
    }
  }

  /** The answer must not depend on the unit of a control: 0 to 1 and 0 to 1,000,000 give the same position. */
  @Test
  void answerDoesNotDependOnUnits() {
    List<double[]> rows = new ArrayList<>();
    rows.add(new double[] {1.0, 2.0});
    rows.add(new double[] {-1.0, -1.0});
    List<Double> bounds = new ArrayList<>();
    bounds.add(-3.0);
    bounds.add(-2.0);
    double[] answer = solveTwoControls(1.0, rows, bounds);

    double unit = 1.0e6;
    List<double[]> scaledRows = new ArrayList<>();
    for (double[] row : rows) {
      scaledRows.add(new double[] {row[0], row[1] / unit});
    }
    double[] scaledAnswer = solveTwoControls(unit, scaledRows, bounds);
    assertArrayEquals(answer, new double[] {scaledAnswer[0], scaledAnswer[1] / unit}, 1.0e-7);
  }

  /**
   * Solve a problem with two controls where the second one has another unit.
   *
   * @param unit size of the unit of the second control
   * @param rows quality sensitivities
   * @param bounds largest allowed quality changes
   * @return control values
   */
  private static double[] solveTwoControls(double unit, List<double[]> rows, List<Double> bounds) {
    return ControlMoveSolver.solve(new double[] {5.0, 4.0 * unit}, new double[] {1.0, 2.0 / (unit * unit)},
        new double[] {5.0, 5.0 * unit}, new double[] {4.0, 4.5 * unit}, new double[] {6.0, 6.0 * unit},
        Collections.<double[]>emptyList(), Collections.<Double>emptyList(), rows, bounds);
  }

  /**
   * Check the range of each control and the limit of 4 on the sum of the moves.
   *
   * @param values control values to check
   * @param previous values before the step
   * @param lower lowest allowed values
   * @param upper highest allowed values
   * @param tolerance allowed rounding error
   * @return true when all firm limits are kept
   */
  private static boolean isAllowed(double[] values, double[] previous, double[] lower, double[] upper,
      double tolerance) {
    double sumOfMoves = 0.0;
    for (int i = 0; i < values.length; i++) {
      if (values[i] < lower[i] || values[i] > upper[i]) {
        return false;
      }
      sumOfMoves += values[i] - previous[i];
    }
    return sumOfMoves <= 4.0 + tolerance;
  }

  /**
   * Calculate the sum of squared excess of the quality limits, each divided by the cost-weighted sensitivity.
   *
   * @param values control values
   * @param previous values before the step
   * @param weights cost weights
   * @param rows quality sensitivities
   * @param bounds largest allowed quality changes
   * @return sum of squared excess
   */
  private static double squaredExcess(double[] values, double[] previous, double[] weights, List<double[]> rows,
      List<Double> bounds) {
    double sum = 0.0;
    for (int index = 0; index < rows.size(); index++) {
      double change = 0.0;
      double squaredLength = 0.0;
      for (int i = 0; i < values.length; i++) {
        double sensitivity = rows.get(index)[i];
        change += sensitivity * (values[i] - previous[i]);
        squaredLength += sensitivity * sensitivity / weights[i];
      }
      double excess = Math.max(0.0, change - bounds.get(index));
      sum += excess * excess / squaredLength;
    }
    return sum;
  }

  /**
   * Calculate the cost of control values.
   *
   * @param values control values
   * @param wish values with the lowest cost
   * @param weights cost weights
   * @return cost
   */
  private static double cost(double[] values, double[] wish, double[] weights) {
    double sum = 0.0;
    for (int i = 0; i < values.length; i++) {
      sum += weights[i] * (values[i] - wish[i]) * (values[i] - wish[i]);
    }
    return sum;
  }
}
