package neqsim.process.util.optimizer;

import java.util.Objects;

/**
 * Steepest ascent search for the maximum of a function on the unit box.
 *
 * <p>
 * Every variable is a fraction of its range, from 0 at the lower bound to 1 at the upper bound. The search is therefore
 * independent of the engineering units: a flow in kg/hr and the same flow in tonnes/hr give the same path.
 * </p>
 *
 * <p>
 * One iteration has three parts:
 * </p>
 * <ol>
 * <li><b>Direction.</b> Finite differences give the slope for each variable. From a feasible point only feasible
 * neighbours are used. A neighbour behind a hard limit has a large penalty, which would otherwise turn the direction
 * away from the limit and stop the search too early. A slope that points out of the box is set to zero.</li>
 * <li><b>Step.</b> The step is a fraction of the range. It is reduced until the score rises enough (Armijo condition).
 * A parabola through the known slope and the two scores then proposes a better step, which is tried once.</li>
 * <li><b>Hard limit.</b> If a longer step was refused because it is infeasible, bisection moves the point towards the
 * limit until the distance is within the tolerance.</li>
 * </ol>
 *
 * <p>
 * The method finds a local maximum. With more than one variable it cannot follow a hard limit sideways, because every
 * step along the slope goes through the limit. It then stops with {@link SearchTermination#HARD_LIMIT}.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class SteepestAscentSearch {
  /** Half width of the finite difference, large enough to rise above the convergence noise of a flowsheet. */
  private static final double DIFFERENCE_STEP = 1e-3;
  /** Step tried first, as a fraction of the range. */
  private static final double FIRST_STEP = 0.1;
  /** Longest step, the full range. */
  private static final double LONGEST_STEP = 1.0;
  /** Shortest step that is worth a new simulation, whatever the tolerance. */
  private static final double SHORTEST_STEP = 1e-10;
  /** Part of the gain promised by the slope that a step must give (Armijo condition). */
  private static final double ARMIJO_FRACTION = 1e-4;
  /** Slope, relative to the score, below which the score is flat. */
  private static final double FLAT_SLOPE = 1e-10;
  /** Gain, relative to the score, below which an iteration counts as stagnated. */
  private static final double STAGNATION_GAIN = 1e-9;
  /** Number of short moves in a row that ends the search. */
  private static final int SHORT_MOVES_TO_CONVERGE = 2;

  private final PointEvaluator evaluator;
  private final double tolerance;
  private final double shortestStep;
  private final int maxIterations;
  private final int stagnationLimit;

  /**
   * Calculates the score of one point.
   */
  @FunctionalInterface
  interface PointEvaluator {
    /**
     * Evaluates one point.
     *
     * @param fractions position in the range of each variable, from 0 to 1
     * @param candidate true for a point that can become the answer, false for a point that is only used for a slope
     * @return score and feasibility of the point
     */
    ScoredPoint evaluate(double[] fractions, boolean candidate);
  }

  /**
   * Position with its score.
   */
  static final class ScoredPoint {
    private final double[] fractions;
    private final double score;
    private final boolean feasible;

    /**
     * Stores one evaluated point.
     *
     * @param fractions position in the range of each variable
     * @param score value to maximize, including penalties when the point is infeasible
     * @param feasible true when all hard limits are kept
     */
    ScoredPoint(double[] fractions, double score, boolean feasible) {
      this.fractions = fractions.clone();
      this.score = Double.isNaN(score) ? Double.NEGATIVE_INFINITY : score;
      this.feasible = feasible;
    }

    /**
     * Gets the position.
     *
     * @return copy of the position in the range of each variable
     */
    double[] getFractions() {
      return fractions.clone();
    }

    /**
     * Gets the score.
     *
     * @return score, negative infinity when the calculation failed
     */
    double getScore() {
      return score;
    }

    /**
     * Tells whether the point keeps all hard limits.
     *
     * @return true when feasible
     */
    boolean isFeasible() {
      return feasible;
    }
  }

  /**
   * Answer of the search.
   */
  static final class Result {
    private final ScoredPoint best;
    private final int iterations;
    private final SearchTermination termination;

    /**
     * Stores the answer.
     *
     * @param best best point found
     * @param iterations number of iterations used
     * @param termination reason why the search stopped
     */
    Result(ScoredPoint best, int iterations, SearchTermination termination) {
      this.best = best;
      this.iterations = iterations;
      this.termination = termination;
    }

    /**
     * Gets the best point.
     *
     * @return best point found
     */
    ScoredPoint getBest() {
      return best;
    }

    /**
     * Gets the number of iterations.
     *
     * @return iterations used, at least one
     */
    int getIterations() {
      return iterations;
    }

    /**
     * Gets the reason why the search stopped.
     *
     * @return termination reason
     */
    SearchTermination getTermination() {
      return termination;
    }
  }

  /**
   * Outcome of one search along the slope.
   */
  private static final class LineStep {
    private final ScoredPoint point;
    private final double length;
    private final boolean stoppedByLimit;

    /**
     * Stores the outcome.
     *
     * @param point accepted point, or null when no step gave a better score
     * @param length accepted step length
     * @param stoppedByLimit true when a longer step was refused because it is infeasible
     */
    private LineStep(ScoredPoint point, double length, boolean stoppedByLimit) {
      this.point = point;
      this.length = length;
      this.stoppedByLimit = stoppedByLimit;
    }
  }

  /**
   * Creates a search.
   *
   * @param evaluator function to maximize
   * @param tolerance wanted accuracy of the position, as a fraction of the range
   * @param maxIterations largest number of iterations
   * @param stagnationLimit number of iterations without a gain that ends the search, 0 to disable
   */
  SteepestAscentSearch(PointEvaluator evaluator, double tolerance, int maxIterations, int stagnationLimit) {
    this.evaluator = Objects.requireNonNull(evaluator, "Point evaluator is required");
    if (!(tolerance > 0.0)) {
      throw new IllegalArgumentException("Tolerance must be positive, but is " + tolerance);
    }
    // A tolerance of the order of the range would accept the start value without a search.
    this.tolerance = Math.min(tolerance, 0.1 * FIRST_STEP);
    this.shortestStep = Math.max(SHORTEST_STEP, 0.1 * this.tolerance);
    this.maxIterations = maxIterations;
    this.stagnationLimit = stagnationLimit;
  }

  /**
   * Searches from a start point.
   *
   * @param start start position, each value from 0 to 1
   * @return best point found and the reason why the search stopped
   */
  Result search(double[] start) {
    Result result = climb(start);
    // The penalty of an infeasible point can have a peak of its own. That is not an answer.
    return result.best.feasible ? result
        : new Result(result.best, result.iterations, SearchTermination.NO_FEASIBLE_POINT);
  }

  /**
   * Moves uphill from a start point until no better point is found or the iterations are used.
   *
   * @param start start position, each value from 0 to 1
   * @return last point, which is the best one because every move has to raise the score
   */
  private Result climb(double[] start) {
    ScoredPoint current = evaluator.evaluate(start, true);
    double firstStep = FIRST_STEP;
    int shortMoves = 0;
    int stagnated = 0;

    for (int iteration = 1; iteration <= maxIterations; iteration++) {
      if (Double.isInfinite(current.score)) {
        // The simulation failed at the start value, so there is no score to compare with.
        return new Result(current, iteration, SearchTermination.NO_IMPROVING_STEP);
      }
      double[] slope = slopeInsideBox(current);
      double steepness = length(slope);
      if (steepness <= FLAT_SLOPE * Math.abs(current.score)) {
        return new Result(current, iteration, SearchTermination.CONVERGED);
      }

      LineStep step = searchAlongSlope(current, slope, steepness, firstStep);
      if (step.point == null) {
        return new Result(current, iteration, terminationWithoutStep(step, start.length, iteration));
      }

      double gain = step.point.score - current.score;
      boolean shortMove = largestMove(current, step.point) < tolerance && !reachedBound(current, step.point);
      stagnated = gain <= STAGNATION_GAIN * Math.abs(current.score) ? stagnated + 1 : 0;
      shortMoves = shortMove ? shortMoves + 1 : 0;
      current = step.point;

      if (shortMoves >= SHORT_MOVES_TO_CONVERGE) {
        boolean blocked = step.stoppedByLimit && start.length > 1;
        return new Result(current, iteration, blocked ? SearchTermination.HARD_LIMIT : SearchTermination.CONVERGED);
      }
      if (stagnationLimit > 0 && stagnated >= stagnationLimit) {
        return new Result(current, iteration, SearchTermination.STAGNATED);
      }
      // Start near the last step length, but always so long that a short move means a peak and not a cautious step.
      firstStep = Math.min(FIRST_STEP, Math.max(2.0 * step.length, 4.0 * Math.sqrt(start.length) * tolerance));
    }
    return new Result(current, maxIterations, SearchTermination.ITERATION_LIMIT);
  }

  /**
   * Finds the reason for a line search without a better point.
   *
   * @param step failed line search
   * @param variableCount number of variables
   * @param iteration current iteration number
   * @return termination reason
   */
  private static SearchTermination terminationWithoutStep(LineStep step, int variableCount, int iteration) {
    if (step.stoppedByLimit) {
      // With one variable the limit itself is the answer. With several, a point along the limit may be better.
      return variableCount == 1 ? SearchTermination.CONVERGED : SearchTermination.HARD_LIMIT;
    }
    return iteration == 1 ? SearchTermination.NO_IMPROVING_STEP : SearchTermination.CONVERGED;
  }

  /**
   * Calculates the slope for each variable, without the parts that point out of the box.
   *
   * @param current current point
   * @return change of score per full range of each variable
   */
  private double[] slopeInsideBox(ScoredPoint current) {
    double[] slope = new double[current.fractions.length];
    for (int j = 0; j < slope.length; j++) {
      ScoredPoint above = neighbour(current, j, DIFFERENCE_STEP);
      ScoredPoint below = neighbour(current, j, -DIFFERENCE_STEP);
      double distance = above.fractions[j] - below.fractions[j];
      double value = distance > 0.0 ? (above.score - below.score) / distance : 0.0;
      boolean outOfBox = value > 0.0 && current.fractions[j] >= 1.0 || value < 0.0 && current.fractions[j] <= 0.0;
      slope[j] = outOfBox ? 0.0 : value;
    }
    return slope;
  }

  /**
   * Evaluates a neighbour for the finite difference.
   *
   * @param current current point
   * @param variable index of the variable to change
   * @param change change of that variable, as a fraction of its range
   * @return the neighbour, or the current point when the neighbour cannot be used for a slope
   */
  private ScoredPoint neighbour(ScoredPoint current, int variable, double change) {
    double[] fractions = current.fractions.clone();
    fractions[variable] = clamp(fractions[variable] + change);
    if (fractions[variable] == current.fractions[variable]) {
      return current;
    }
    ScoredPoint point = evaluator.evaluate(fractions, false);
    boolean behindLimit = current.feasible && !point.feasible;
    return behindLimit || Double.isInfinite(point.score) ? current : point;
  }

  /**
   * Finds a better point along the slope.
   *
   * @param current current point
   * @param slope change of score per full range of each variable
   * @param steepness length of the slope vector
   * @param firstStep step length to try first
   * @return accepted step, or a step without a point when nothing better was found
   */
  private LineStep searchAlongSlope(ScoredPoint current, double[] slope, double steepness, double firstStep) {
    double refusedByLimit = Double.NaN;
    double length = firstStep;
    while (length >= shortestStep) {
      ScoredPoint trial = pointAlong(current, slope, steepness, length);
      double promisedGain = promisedGain(current, trial, slope);
      if (trial.score >= current.score + ARMIJO_FRACTION * promisedGain && trial.score > current.score) {
        return improveStep(current, slope, steepness, trial, length, refusedByLimit);
      }
      if (current.feasible && !trial.feasible) {
        refusedByLimit = length;
        length *= 0.5;
      } else {
        // Keep the proposal of the parabola within bounds, because the score need not be a parabola.
        double proposed = length * peakOfParabola(promisedGain, trial.score - current.score);
        length = Math.max(0.1 * length, Math.min(0.5 * length, proposed));
      }
    }
    return new LineStep(null, 0.0, !Double.isNaN(refusedByLimit));
  }

  /**
   * Improves an accepted step with a parabola, and with bisection when a hard limit is in the way.
   *
   * @param current current point
   * @param slope change of score per full range of each variable
   * @param steepness length of the slope vector
   * @param accepted accepted point
   * @param acceptedLength step length of the accepted point
   * @param refusedByLimit shortest step known to be infeasible, or NaN
   * @return best step found
   */
  private LineStep improveStep(ScoredPoint current, double[] slope, double steepness, ScoredPoint accepted,
      double acceptedLength, double refusedByLimit) {
    ScoredPoint best = accepted;
    double bestLength = acceptedLength;
    double limit = refusedByLimit;

    double gain = accepted.score - current.score;
    double factor = Math.min(4.0, peakOfParabola(promisedGain(current, accepted, slope), gain));
    double proposed = Math.min(LONGEST_STEP * Math.sqrt(slope.length), factor * acceptedLength);
    boolean worthTrying = Math.abs(proposed - acceptedLength) > 0.1 * acceptedLength && proposed >= shortestStep;
    if (worthTrying && !(proposed >= limit)) {
      ScoredPoint trial = pointAlong(current, slope, steepness, proposed);
      if (current.feasible && !trial.feasible) {
        limit = proposed;
      } else if (trial.score > best.score) {
        best = trial;
        bestLength = proposed;
      }
    }

    // The limit is between the best step and the refused step. Go on as long as the score rises towards it.
    while (limit - bestLength > shortestStep) {
      double middle = 0.5 * (bestLength + limit);
      ScoredPoint trial = pointAlong(current, slope, steepness, middle);
      if (!trial.feasible) {
        limit = middle;
      } else if (trial.score > best.score) {
        best = trial;
        bestLength = middle;
      } else {
        return new LineStep(best, bestLength, false);
      }
    }
    return new LineStep(best, bestLength, !Double.isNaN(limit));
  }

  /**
   * Finds the peak of the parabola with a given slope at the start and a given gain at the trial step.
   *
   * @param promisedGain gain if the score had followed the slope to the trial step
   * @param gain real gain at the trial step
   * @return position of the peak relative to the trial step, infinite when the score curves upwards or is straight
   */
  private static double peakOfParabola(double promisedGain, double gain) {
    double loss = promisedGain - gain;
    return loss > 0.0 ? 0.5 * promisedGain / loss : Double.POSITIVE_INFINITY;
  }

  /**
   * Evaluates the point at a distance along the slope, kept inside the box.
   *
   * @param current current point
   * @param slope change of score per full range of each variable
   * @param steepness length of the slope vector
   * @param distance step length, as a fraction of the range
   * @return evaluated point
   */
  private ScoredPoint pointAlong(ScoredPoint current, double[] slope, double steepness, double distance) {
    double[] fractions = current.fractions.clone();
    for (int j = 0; j < fractions.length; j++) {
      fractions[j] = clamp(fractions[j] + distance * slope[j] / steepness);
    }
    return evaluator.evaluate(fractions, true);
  }

  /**
   * Calculates the gain that the slope promises for a move. The move can be shorter than the step because of a bound.
   *
   * @param from start of the move
   * @param to end of the move
   * @param slope change of score per full range of each variable
   * @return expected gain
   */
  private static double promisedGain(ScoredPoint from, ScoredPoint to, double[] slope) {
    double gain = 0.0;
    for (int j = 0; j < slope.length; j++) {
      gain += slope[j] * (to.fractions[j] - from.fractions[j]);
    }
    return gain;
  }

  /**
   * Finds the largest move of one variable.
   *
   * @param from start of the move
   * @param to end of the move
   * @return largest move, as a fraction of the range
   */
  private static double largestMove(ScoredPoint from, ScoredPoint to) {
    double largest = 0.0;
    for (int j = 0; j < from.fractions.length; j++) {
      largest = Math.max(largest, Math.abs(to.fractions[j] - from.fractions[j]));
    }
    return largest;
  }

  /**
   * Checks if a variable came to its bound in a move. The other variables may then still have far to go.
   *
   * @param from start of the move
   * @param to end of the move
   * @return true when a variable that was inside the box is now at a bound
   */
  private static boolean reachedBound(ScoredPoint from, ScoredPoint to) {
    for (int j = 0; j < from.fractions.length; j++) {
      boolean atBound = to.fractions[j] <= 0.0 || to.fractions[j] >= 1.0;
      if (atBound && to.fractions[j] != from.fractions[j]) {
        return true;
      }
    }
    return false;
  }

  /**
   * Calculates the length of a vector.
   *
   * @param vector vector
   * @return Euclidean length
   */
  private static double length(double[] vector) {
    double sum = 0.0;
    for (double value : vector) {
      sum += value * value;
    }
    return Math.sqrt(sum);
  }

  /**
   * Keeps a value inside the box.
   *
   * @param fraction position in the range
   * @return value from 0 to 1
   */
  private static double clamp(double fraction) {
    return Math.max(0.0, Math.min(1.0, fraction));
  }
}
