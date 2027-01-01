package neqsim.process.controllerdevice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Finds the cheapest set of control moves within limits of different priority.
 *
 * <p>
 * The cost of control i is weight[i] * (value[i] - wish[i])^2. The limits have three priorities, from high to low:
 * </p>
 * <ol>
 * <li>the allowed interval of each control</li>
 * <li>the linear move limits</li>
 * <li>the quality limits</li>
 * </ol>
 * <p>
 * A limit that conflicts with limits of higher priority is met as well as possible and is never dropped. There is
 * therefore always an answer.
 * </p>
 *
 * <p>
 * <b>Geometry.</b> Each move is multiplied by the square root of its weight. In these coordinates the cost is the
 * squared distance to the wish, so the cheapest answer is the point nearest to the wish that is within all limits. A
 * limit is divided by the length of its coefficients. Its excess is then the distance to the limit, which does not
 * depend on the units of the controls or the quality.
 * </p>
 *
 * <p>
 * <b>Steps.</b> For the move limits, and then for the quality limits, {@link #relaxToReachable} finds the point with
 * the smallest sum of squared excess and moves each limit that cannot be met out to this point. All limits can now be
 * met together, and {@link #nearestPoint} finds the cheapest answer.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class ControlMoveSolver {
  /** Smallest slope of a limit along a search direction that counts as moving towards the limit. */
  private static final double SLOPE_TOLERANCE = 1.0e-9;

  /** Relative size of a step or a multiplier that counts as zero. */
  private static final double ZERO_TOLERANCE = 1.0e-12;

  /** Weight of staying at the last point, relative to the weight of the excess, when the excess is minimised. */
  private static final double STAY_WEIGHT = 1.0e-8;

  /** Largest number of repeated excess minimisations. Two or three are normally enough. */
  private static final int MAX_STAY_STEPS = 50;

  /**
   * Private constructor for utility class.
   */
  private ControlMoveSolver() {
  }

  /**
   * Linear limits of the form row * point &lt;= bound, with rows of length one.
   */
  private static final class Limits {
    /** Coefficients of each limit. */
    private final List<double[]> rows = new ArrayList<>();
    /** Largest allowed value of each limit. */
    private final List<Double> bounds = new ArrayList<>();

    /**
     * Creates an empty set of linear limits.
     */
    private Limits() {
    }

    /**
     * Add a limit after scaling the coefficients to length one. A limit without coefficients can not be changed by the
     * controls and is left out.
     *
     * @param row coefficients
     * @param bound largest allowed value of row * point
     */
    private void add(double[] row, double bound) {
      double length = Math.sqrt(dot(row, row));
      if (length <= 0.0) {
        return;
      }
      double[] unitRow = new double[row.length];
      for (int i = 0; i < row.length; i++) {
        unitRow[i] = row[i] / length;
      }
      rows.add(unitRow);
      bounds.add(bound / length);
    }

    /**
     * Add all limits of another set.
     *
     * @param other limits to add
     */
    private void addAll(Limits other) {
      rows.addAll(other.rows);
      bounds.addAll(other.bounds);
    }

    /**
     * Get how far a point is outside a limit.
     *
     * @param index limit index
     * @param point point to check
     * @return distance to the limit, negative inside
     */
    private double excess(int index, double[] point) {
      return dot(rows.get(index), point) - bounds.get(index);
    }

    /**
     * Check a point against all limits.
     *
     * @param point point to check
     * @return true when no limit is exceeded
     */
    private boolean contains(double[] point) {
      for (int i = 0; i < rows.size(); i++) {
        if (excess(i, point) > 0.0) {
          return false;
        }
      }
      return true;
    }
  }

  /**
   * Find the cheapest control values within the limits.
   *
   * @param wish control values with the lowest cost when there are no limits
   * @param weights cost weight of each control, above zero
   * @param previous control values of the last step
   * @param lower lowest allowed value of each control, may be negative infinity
   * @param upper highest allowed value of each control, may be positive infinity and must not be below lower
   * @param moveRows coefficients of the linear move limits, row * (value - previous) &lt;= bound
   * @param moveBounds bounds of the linear move limits
   * @param qualityRows change of each quality for a unit change of each control
   * @param qualityBounds largest allowed change of each quality
   * @return control values that are always within lower and upper
   */
  static double[] solve(double[] wish, double[] weights, double[] previous, double[] lower, double[] upper,
      List<double[]> moveRows, List<Double> moveBounds, List<double[]> qualityRows, List<Double> qualityBounds) {
    int count = wish.length;
    double[] scale = new double[count];
    double[] scaledWish = new double[count];
    double[] start = new double[count];
    Limits limits = new Limits();
    for (int i = 0; i < count; i++) {
      scale[i] = Math.sqrt(weights[i]);
      scaledWish[i] = (wish[i] - previous[i]) * scale[i];
      start[i] = (clamp(previous[i], lower[i], upper[i]) - previous[i]) * scale[i];
      double[] axis = new double[count];
      axis[i] = 1.0;
      if (!Double.isInfinite(upper[i])) {
        limits.add(axis, (upper[i] - previous[i]) * scale[i]);
      }
      if (!Double.isInfinite(lower[i])) {
        axis[i] = -1.0;
        limits.add(axis, (previous[i] - lower[i]) * scale[i]);
      }
    }

    double[] point = relaxToReachable(start, limits, scaledLimits(moveRows, moveBounds, scale));
    point = relaxToReachable(point, limits, scaledLimits(qualityRows, qualityBounds, scale));
    point = nearestPoint(scaledWish, limits, point);

    double[] values = new double[count];
    for (int i = 0; i < count; i++) {
      // The clamp only removes rounding errors from the scaling
      values[i] = clamp(previous[i] + point[i] / scale[i], lower[i], upper[i]);
    }
    return values;
  }

  /**
   * Convert limits on the control moves to the scaled coordinates.
   *
   * @param rows coefficients for the control moves
   * @param bounds largest allowed values
   * @param scale square root of the cost weights
   * @return limits in scaled coordinates
   */
  private static Limits scaledLimits(List<double[]> rows, List<Double> bounds, double[] scale) {
    Limits limits = new Limits();
    for (int index = 0; index < rows.size(); index++) {
      double[] row = new double[scale.length];
      for (int i = 0; i < scale.length; i++) {
        row[i] = rows.get(index)[i] / scale[i];
      }
      limits.add(row, bounds.get(index));
    }
    return limits;
  }

  /**
   * Find a point that exceeds the new limits as little as possible, and add these limits to the firm limits. A limit
   * that is still exceeded at this point is moved out to the point first.
   *
   * <p>
   * The sum of squared excess can have many lowest points. A small extra cost for leaving the last point selects one of
   * them and keeps the problem well conditioned. The extra cost also pulls the answer slightly back, so the search is
   * repeated from the new point until the point stands still. The pull is then zero.
   * </p>
   *
   * <p>
   * Each search is again a nearest point problem. It has one extra coordinate for the excess of each new limit, and the
   * wish is the last point with zero excess.
   * </p>
   *
   * @param start point within the firm limits
   * @param firm limits that must be met; the new limits are added to this set
   * @param added new limits with lower priority
   * @return point within all limits in firm after the call
   */
  private static double[] relaxToReachable(double[] start, Limits firm, Limits added) {
    double[] point = start;
    if (!added.contains(start)) {
      int count = start.length;
      int size = count + added.rows.size();
      double stayScale = Math.sqrt(STAY_WEIGHT);
      Limits extended = new Limits();
      for (int index = 0; index < firm.rows.size(); index++) {
        extended.add(Arrays.copyOf(firm.rows.get(index), size), firm.bounds.get(index) * stayScale);
      }
      for (int index = 0; index < added.rows.size(); index++) {
        double[] row = Arrays.copyOf(added.rows.get(index), size);
        row[count + index] = -stayScale;
        extended.add(row, added.bounds.get(index) * stayScale);
      }

      for (int step = 0; step < MAX_STAY_STEPS; step++) {
        double[] wish = new double[size];
        for (int i = 0; i < count; i++) {
          wish[i] = point[i] * stayScale;
        }
        double[] extendedStart = wish.clone();
        for (int index = 0; index < added.rows.size(); index++) {
          extendedStart[count + index] = Math.max(0.0, added.excess(index, point));
        }
        double[] extendedPoint = nearestPoint(wish, extended, extendedStart);
        double[] next = new double[count];
        double largestChange = 0.0;
        double sizeOfNumbers = 1.0;
        for (int i = 0; i < count; i++) {
          next[i] = extendedPoint[i] / stayScale;
          largestChange = Math.max(largestChange, Math.abs(next[i] - point[i]));
          sizeOfNumbers = Math.max(sizeOfNumbers, Math.abs(next[i]));
        }
        point = next;
        if (largestChange <= ZERO_TOLERANCE * sizeOfNumbers) {
          break;
        }
      }
    }
    for (int index = 0; index < added.rows.size(); index++) {
      double excess = added.excess(index, point);
      if (excess > 0.0) {
        added.bounds.set(index, added.bounds.get(index) + excess);
      }
    }
    firm.addAll(added);
    return point;
  }

  /**
   * Find the point nearest to a wish within linear limits, with the primal active set method.
   *
   * <p>
   * The method keeps a list of limits that the point rests on. It repeats these steps:
   * </p>
   * <ol>
   * <li>Go towards the wish, but along the limits in the list.</li>
   * <li>If another limit is hit on the way, stop there and add it to the list.</li>
   * <li>If the point cannot come nearer, look at the force on each limit in the list. A negative force means that the
   * limit holds the point back from the inside. Remove the limit with the most negative force. When there is none, the
   * point is the nearest one.</li>
   * </ol>
   * <p>
   * The point is within the limits all the time and never goes away from the wish. If the largest number of steps is
   * reached, the last point is therefore still a safe answer.
   * </p>
   *
   * @param wish point to come close to
   * @param limits limits with rows of length one
   * @param start point within the limits
   * @return nearest point within the limits
   */
  private static double[] nearestPoint(double[] wish, Limits limits, double[] start) {
    double[] point = start.clone();
    List<Integer> active = new ArrayList<>();
    int maxSteps = 100 + 20 * (limits.rows.size() + wish.length);
    for (int step = 0; step < maxSteps; step++) {
      double[] remaining = subtract(wish, point);
      double sizeOfNumbers = 1.0 + Math.sqrt(dot(wish, wish)) + Math.sqrt(dot(point, point));
      List<double[]> basis = new ArrayList<>();
      double[] force = new double[active.size()];
      double[] direction = splitAlongLimits(remaining, limits, active, basis, force);

      if (Math.sqrt(dot(direction, direction)) <= ZERO_TOLERANCE * sizeOfNumbers) {
        // In the last half of the steps the first negative force is used, which stops endless loops
        int release = findNegativeForce(force, ZERO_TOLERANCE * sizeOfNumbers, step > maxSteps / 2);
        if (release < 0) {
          return point;
        }
        active.remove(release);
        continue;
      }

      double directionLength = Math.sqrt(dot(direction, direction));
      double stepLength = 1.0;
      int hit = -1;
      for (int index = 0; index < limits.rows.size(); index++) {
        double slope = dot(limits.rows.get(index), direction);
        if (slope <= SLOPE_TOLERANCE * directionLength || active.contains(index)) {
          continue;
        }
        double distance = Math.max(0.0, -limits.excess(index, point)) / slope;
        if (distance < stepLength) {
          stepLength = distance;
          hit = index;
        }
      }
      for (int i = 0; i < point.length; i++) {
        point[i] += stepLength * direction[i];
      }
      if (hit >= 0) {
        active.add(hit);
      }
    }
    return point;
  }

  /**
   * Split the way to the wish in a part along the active limits and the forces that hold the point at these limits.
   *
   * <p>
   * The rows of the active limits are made orthogonal one by one (Gram-Schmidt, done twice for accuracy). The part
   * along the limits is what is left after the parts along these orthogonal directions are removed. Back substitution
   * then gives the force on each limit, so that the forces times the rows equal the removed part.
   * </p>
   *
   * @param remaining vector from the point to the wish
   * @param limits all limits
   * @param active indices of the active limits
   * @param basis empty list that is filled with the orthogonal directions
   * @param force filled with the force on each active limit
   * @return part of the vector along the active limits
   */
  private static double[] splitAlongLimits(double[] remaining, Limits limits, List<Integer> active,
      List<double[]> basis, double[] force) {
    int activeCount = active.size();
    double[][] factor = new double[activeCount][activeCount];
    for (int column = 0; column < activeCount; column++) {
      double[] vector = limits.rows.get(active.get(column)).clone();
      for (int pass = 0; pass < 2; pass++) {
        for (int row = 0; row < column; row++) {
          factor[row][column] += removePart(vector, basis.get(row));
        }
      }
      double length = Math.sqrt(dot(vector, vector));
      factor[column][column] = length;
      for (int i = 0; i < vector.length; i++) {
        vector[i] /= length;
      }
      basis.add(vector);
    }

    double[] direction = remaining.clone();
    for (int pass = 0; pass < 2; pass++) {
      for (int row = 0; row < activeCount; row++) {
        force[row] += removePart(direction, basis.get(row));
      }
    }
    for (int row = activeCount - 1; row >= 0; row--) {
      for (int column = row + 1; column < activeCount; column++) {
        force[row] -= factor[row][column] * force[column];
      }
      force[row] /= factor[row][row];
    }
    return direction;
  }

  /**
   * Remove the part of a vector that is along a direction.
   *
   * @param vector vector that is changed
   * @param unitDirection direction with length one
   * @return length of the removed part
   */
  private static double removePart(double[] vector, double[] unitDirection) {
    double part = dot(vector, unitDirection);
    for (int i = 0; i < vector.length; i++) {
      vector[i] -= part * unitDirection[i];
    }
    return part;
  }

  /**
   * Find a limit with a negative force.
   *
   * @param force force on each active limit
   * @param tolerance size that counts as zero
   * @param takeFirst true to take the first one, false to take the most negative one
   * @return position in the list, or -1 when there is none
   */
  private static int findNegativeForce(double[] force, double tolerance, boolean takeFirst) {
    int found = -1;
    double lowest = -tolerance;
    for (int i = 0; i < force.length; i++) {
      if (force[i] < lowest) {
        found = i;
        lowest = force[i];
        if (takeFirst) {
          break;
        }
      }
    }
    return found;
  }

  /**
   * Limit a value to an interval.
   *
   * @param value value to limit
   * @param lower lowest allowed value
   * @param upper highest allowed value
   * @return value within the interval
   */
  private static double clamp(double value, double lower, double upper) {
    return Math.max(lower, Math.min(upper, value));
  }

  /**
   * Subtract two vectors.
   *
   * @param first first vector
   * @param second vector to subtract
   * @return first - second
   */
  private static double[] subtract(double[] first, double[] second) {
    double[] difference = new double[first.length];
    for (int i = 0; i < first.length; i++) {
      difference[i] = first[i] - second[i];
    }
    return difference;
  }

  /**
   * Calculate the scalar product of two vectors.
   *
   * @param first first vector
   * @param second second vector with the same length
   * @return sum of the products
   */
  private static double dot(double[] first, double[] second) {
    double sum = 0.0;
    for (int i = 0; i < first.length; i++) {
      sum += first[i] * second[i];
    }
    return sum;
  }
}
