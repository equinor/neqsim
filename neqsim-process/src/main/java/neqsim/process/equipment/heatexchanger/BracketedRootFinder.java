package neqsim.process.equipment.heatexchanger;

import java.util.function.DoubleUnaryOperator;

/**
 * Finds where a function changes sign between two known points.
 *
 * <p>
 * The function is a flowsheet calculation with several flashes, so it is slow, and its slope can have sudden changes
 * where a phase appears. The Illinois method fits this: it draws a straight line between the two end points and moves
 * the end with the same sign. When the same end stays for two steps, the weight of its value is halved, so that both
 * ends move. A step that does not halve the interval within three rounds is replaced by bisection. The sign change
 * always stays inside the interval.
 * </p>
 *
 * @author NeqSim team
 * @version 1.0
 */
final class BracketedRootFinder {
  /** Largest number of function calls. */
  private static final int MAX_EVALUATIONS = 100;

  /** Relative width at which the interval counts as one point. */
  private static final double SMALLEST_RELATIVE_WIDTH = 1.0e-13;

  /** Not to be created. */
  private BracketedRootFinder() {
  }

  /**
   * Finds the root of a function between two points with values of opposite sign.
   *
   * @param function function to solve
   * @param lower lower end of the interval
   * @param lowerValue function value at the lower end
   * @param upper upper end of the interval
   * @param upperValue function value at the upper end, with opposite sign of lowerValue
   * @param tolerance largest accepted absolute function value at the root
   * @return the root, or NaN if the function jumps over zero or gives NaN
   */
  static double solve(DoubleUnaryOperator function, double lower, double lowerValue, double upper, double upperValue,
      double tolerance) {
    double a = lower;
    double b = upper;
    double fa = lowerValue;
    double fb = upperValue;
    double widthAtLastCheck = b - a;
    int lastMovedEnd = 0;
    for (int evaluation = 1; evaluation <= MAX_EVALUATIONS; evaluation++) {
      double x = (a * fb - b * fa) / (fb - fa);
      if (evaluation % 3 == 0) {
        if (b - a > 0.5 * widthAtLastCheck) {
          x = 0.5 * (a + b);
        }
        widthAtLastCheck = b - a;
      }
      double value = function.applyAsDouble(x);
      if (Math.abs(value) <= tolerance) {
        return x;
      }
      if (Double.isNaN(value) || b - a <= SMALLEST_RELATIVE_WIDTH * Math.max(Math.abs(a), Math.abs(b))) {
        return Double.NaN;
      }
      if (value > 0.0 == lowerValue > 0.0) {
        a = x;
        fa = value;
        fb = lastMovedEnd < 0 ? 0.5 * fb : fb;
        lastMovedEnd = -1;
      } else {
        b = x;
        fb = value;
        fa = lastMovedEnd > 0 ? 0.5 * fa : fa;
        lastMovedEnd = 1;
      }
    }
    return Double.NaN;
  }
}
