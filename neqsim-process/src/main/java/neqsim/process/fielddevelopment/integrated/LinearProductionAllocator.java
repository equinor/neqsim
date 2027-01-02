package neqsim.process.fielddevelopment.integrated;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ojalgo.optimisation.Expression;
import org.ojalgo.optimisation.ExpressionsBasedModel;
import org.ojalgo.optimisation.Optimisation;
import org.ojalgo.optimisation.Variable;
import com.google.gson.GsonBuilder;

/**
 * Allocates production and lift gas over a well fleet with a linear programme and returns the shadow price of every
 * facility limit.
 *
 * <p>
 * Each well is a list of operating points with lift gas, oil, produced gas and water rates. The programme mixes the
 * points of a well, and may shut it, so that the objective is largest while every linear facility limit holds. Lift gas
 * and choke are therefore decided together: a well gives up lift gas when the compressor capacity is worth more in
 * another well. {@link ChokeAndGasLiftAllocationOptimizer} fixes the lift gas first and chokes afterwards.
 * </p>
 *
 * <h2>Shadow prices</h2>
 *
 * <p>
 * The shadow price is the gain of the objective per unit of a limit, at the solution. It is zero for a limit with spare
 * capacity. It holds until the set of binding limits changes, and is one of several valid values when more limits bind
 * than needed. The prices come from the separately solved dual programme, so {@link Result#getDualityGap()} near zero
 * confirms that the allocation is optimal for the given points.
 * </p>
 *
 * <h2>Validity</h2>
 *
 * <p>
 * A mix of points is one steady operating point only where the well curve is concave. A mix of points that are not
 * neighbours, or of a point and shut-in for a well that needs lift gas to flow, means switching between them over time.
 * {@link WellResult#isTimeShared()} marks these wells. Wells do not affect each other in the programme; back-pressure
 * through a shared network has to be handled by updating the points and solving again.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see ChokeAndGasLiftAllocationOptimizer
 */
public class LinearProductionAllocator implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Schema version of the JSON result. */
  public static final String SCHEMA_VERSION = "1.0";

  /** Largest number of solver iterations. */
  private static final int MAX_ITERATIONS = 100000;

  /** Weights below this are numerical noise of the LP solver. */
  private static final double WEIGHT_TOLERANCE = 1.0e-7;

  /** Relative slack below which a limit is reported as binding. */
  private static final double BINDING_TOLERANCE = 1.0e-6;

  /** Relative excess over the well curve below which a mix still counts as a point on the curve. */
  private static final double CURVE_TOLERANCE = 1.0e-3;

  /** Registered wells in input order. */
  private final List<Well> wells = new ArrayList<Well>();

  /** Registered facility limits in input order. */
  private final Map<String, Limit> limits = new LinkedHashMap<String, Limit>();

  /** Value of the four rates in the objective: oil, water, gas, lift gas. */
  private double[] objective = {1.0, 0.0, 0.0, 0.0};

  /** Number of intervals used to tabulate a {@link GasLiftPerformanceCurve}. */
  private int curveIntervals = 40;

  /**
   * Adds a well with tabulated operating points, for example from a tubing model solved at each lift rate.
   *
   * @param name unique well name
   * @param liftGas lift-gas rates in Sm3/day, strictly increasing
   * @param oil oil rate at each lift rate in Sm3/day
   * @param gas total produced gas at each lift rate in Sm3/day, lift gas included
   * @param water produced water at each lift rate in Sm3/day
   * @return this allocator for chaining
   * @throws IllegalArgumentException if the name is used already or the arrays are empty, differ in length, hold
   * negative or non-finite rates, or the lift rates do not increase
   */
  public LinearProductionAllocator addWell(String name, double[] liftGas, double[] oil, double[] gas, double[] water) {
    if (liftGas == null || oil == null || gas == null || water == null || liftGas.length == 0
        || oil.length != liftGas.length || gas.length != liftGas.length || water.length != liftGas.length) {
      throw new IllegalArgumentException("Well " + name + " needs equally long, non-empty rate arrays");
    }
    double[][] points = new double[liftGas.length][];
    for (int i = 0; i < points.length; i++) {
      points[i] = new double[] {oil[i], water[i], gas[i], liftGas[i]};
      for (double rate : points[i]) {
        if (!Double.isFinite(rate) || rate < 0.0) {
          throw new IllegalArgumentException("Well " + name + " has a negative or non-finite rate");
        }
      }
      if (i > 0 && !(liftGas[i] > liftGas[i - 1])) {
        throw new IllegalArgumentException("Well " + name + " needs increasing lift rates");
      }
    }
    addWell(new Well(name, points, Double.NaN, 1.0));
    return this;
  }

  /**
   * Adds a well described by a gas-lift performance curve, gas/oil ratio and water cut.
   *
   * <p>
   * The curve is tabulated with {@link #setCurveIntervals(int)} intervals up to its maximum lift rate. The gas ceiling,
   * the maximum choke opening and a forced shut-in of the well are respected.
   * </p>
   *
   * @param well the well
   * @return this allocator for chaining
   * @throws IllegalArgumentException if the well is null, its name is used already or its gas ceiling is negative
   */
  public LinearProductionAllocator addWell(ChokeableGasLiftWell well) {
    if (well == null) {
      throw new IllegalArgumentException("The well must be given");
    }
    boolean shut = well.isForcedShut() || well.getMaxChokeFraction() <= 0.0;
    double maxLift = shut ? 0.0 : well.getCurve().getMaxLiftRate();
    int intervals = maxLift > 0.0 && Double.isFinite(maxLift) ? curveIntervals : 0;
    double[][] points = new double[intervals + 1][];
    for (int i = 0; i <= intervals; i++) {
      double lift = intervals == 0 ? 0.0 : maxLift * i / intervals;
      double oil = shut ? 0.0 : Math.max(0.0, well.getCurve().oilRateAt(lift));
      points[i] = new double[] {oil, well.producedWaterRate(oil), well.producedGasRate(oil, lift), lift};
    }
    addWell(new Well(well.getName(), points, well.getGasHandlingLimit(), well.getMaxChokeFraction()));
    return this;
  }

  /**
   * Registers a well after checking its name and gas ceiling.
   *
   * @param well well to register
   * @throws IllegalArgumentException if the name is missing or used already, or the gas ceiling is negative
   */
  private void addWell(Well well) {
    if (well.name == null || well.name.trim().isEmpty()) {
      throw new IllegalArgumentException("A well needs a name");
    }
    for (Well other : wells) {
      if (other.name.equals(well.name)) {
        throw new IllegalArgumentException("Well " + well.name + " is added already");
      }
    }
    if (well.gasCeiling < 0.0) {
      throw new IllegalArgumentException("Well " + well.name + " has a negative gas ceiling");
    }
    wells.add(well);
  }

  /**
   * Sets the number of intervals for wells added afterwards with {@link #addWell(ChokeableGasLiftWell)}.
   *
   * @param curveIntervals number of intervals, at least one
   * @return this allocator for chaining
   * @throws IllegalArgumentException if the number is below one
   */
  public LinearProductionAllocator setCurveIntervals(int curveIntervals) {
    if (curveIntervals < 1) {
      throw new IllegalArgumentException("At least one curve interval is needed");
    }
    this.curveIntervals = curveIntervals;
    return this;
  }

  /**
   * Sets the value of each rate in the objective. The default maximises oil.
   *
   * @param oilValue value per Sm3 oil
   * @param waterValue value per Sm3 produced water, negative for a cost
   * @param gasValue value per Sm3 total produced gas, lift gas included, negative for a cost
   * @param liftGasValue value per Sm3 lift gas, negative for a cost
   * @return this allocator for chaining
   * @throws IllegalArgumentException if a value is not finite
   */
  public LinearProductionAllocator setObjective(double oilValue, double waterValue, double gasValue,
      double liftGasValue) {
    objective = finite("Objective", oilValue, waterValue, gasValue, liftGasValue);
    return this;
  }

  /**
   * Adds or replaces a facility limit: the weighted sum of the field rates may not exceed the limit.
   *
   * <p>
   * Oil capacity has the weights (1, 0, 0, 0) and total liquid capacity (1, 1, 0, 0). Formation gas to export or
   * injection, without the circulating lift gas, has the weights (0, 0, 1, -1).
   * </p>
   *
   * @param name name of the limit, used for its shadow price
   * @param oilWeight weight of the oil rate
   * @param waterWeight weight of the water rate
   * @param gasWeight weight of the total produced gas rate, lift gas included
   * @param liftGasWeight weight of the lift-gas rate
   * @param limit upper limit in the unit of the weighted sum, zero or larger
   * @return this allocator for chaining
   * @throws IllegalArgumentException if the name is missing, a weight is not finite or the limit is negative
   */
  public LinearProductionAllocator addLimit(String name, double oilWeight, double waterWeight, double gasWeight,
      double liftGasWeight, double limit) {
    if (name == null || name.trim().isEmpty()) {
      throw new IllegalArgumentException("A limit needs a name");
    }
    if (!Double.isFinite(limit) || limit < 0.0) {
      throw new IllegalArgumentException("Limit " + name + " must be finite and not negative");
    }
    limits.put(name, new Limit(finite(name, oilWeight, waterWeight, gasWeight, liftGasWeight), limit));
    return this;
  }

  /**
   * Checks that all numbers are finite.
   *
   * @param owner name used in the message
   * @param values numbers to check
   * @return the numbers
   * @throws IllegalArgumentException if a number is not finite
   */
  private static double[] finite(String owner, double... values) {
    for (double value : values) {
      if (!Double.isFinite(value)) {
        throw new IllegalArgumentException(owner + " needs finite weights");
      }
    }
    return values;
  }

  /**
   * Solves the allocation.
   *
   * @return allocation, limits with shadow prices and optimality check
   * @throws IllegalStateException if no well has been added or the solver does not reach an optimum
   */
  public Result solve() {
    if (wells.isEmpty()) {
      throw new IllegalStateException("Add at least one well before solving");
    }
    int numberOfPoints = 0;
    for (Well well : wells) {
      numberOfPoints += well.points.length;
    }

    // Row order: facility limits, well gas ceilings, then one row per well that limits its weights to one.
    List<double[]> rows = new ArrayList<double[]>();
    List<Double> bounds = new ArrayList<Double>();
    for (Limit limit : limits.values()) {
      double[] row = new double[numberOfPoints];
      int column = 0;
      for (Well well : wells) {
        for (double[] point : well.points) {
          row[column++] = dot(limit.weights, point);
        }
      }
      rows.add(row);
      bounds.add(limit.value);
    }
    int first = 0;
    for (Well well : wells) {
      if (!Double.isNaN(well.gasCeiling)) {
        double[] row = new double[numberOfPoints];
        for (int i = 0; i < well.points.length; i++) {
          row[first + i] = well.points[i][2];
        }
        rows.add(row);
        bounds.add(well.gasCeiling);
      }
      first += well.points.length;
    }
    first = 0;
    for (Well well : wells) {
      double[] row = new double[numberOfPoints];
      Arrays.fill(row, first, first + well.points.length, 1.0);
      rows.add(row);
      bounds.add(1.0);
      first += well.points.length;
    }

    double[] values = new double[numberOfPoints];
    int column = 0;
    for (Well well : wells) {
      for (double[] point : well.points) {
        values[column++] = dot(objective, point);
      }
    }

    // Rates span several decades, so each row and the objective are scaled to order one.
    double objectiveScale = largestMagnitude(values);
    double[] scaledValues = scaled(values, objectiveScale);
    double[] rowScales = new double[rows.size()];
    double[][] matrix = new double[rows.size()][];
    double[] rightHandSide = new double[rows.size()];
    for (int i = 0; i < rows.size(); i++) {
      rowScales[i] = largestMagnitude(rows.get(i));
      matrix[i] = scaled(rows.get(i), rowScales[i]);
      rightHandSide[i] = bounds.get(i) / rowScales[i];
    }

    double[] weights = optimize(matrix, rightHandSide, scaledValues, true);
    double[][] transposed = new double[numberOfPoints][rows.size()];
    for (int i = 0; i < rows.size(); i++) {
      for (int j = 0; j < numberOfPoints; j++) {
        transposed[j][i] = matrix[i][j];
      }
    }
    double[] duals = optimize(transposed, scaledValues, rightHandSide, false);

    double primalObjective = dot(scaledValues, weights) * objectiveScale;
    double dualObjective = dot(rightHandSide, duals) * objectiveScale;
    for (int i = 0; i < duals.length; i++) {
      duals[i] *= objectiveScale / rowScales[i];
    }
    return new Result(this, weights, duals, primalObjective, dualObjective);
  }

  /**
   * Solves one linear programme with non-negative variables.
   *
   * @param matrix constraint coefficients by row
   * @param rightHandSide constraint bounds
   * @param coefficients objective coefficients
   * @param maximise true to maximise with the bounds as upper limits, false to minimise with the bounds as lower limits
   * @return optimal variables
   * @throws IllegalStateException if the solver does not reach an optimum
   */
  private static double[] optimize(double[][] matrix, double[] rightHandSide, double[] coefficients, boolean maximise) {
    ExpressionsBasedModel model = new ExpressionsBasedModel();
    try {
      model.options.iterations_abort = MAX_ITERATIONS;
      Variable[] variables = new Variable[coefficients.length];
      for (int i = 0; i < variables.length; i++) {
        variables[i] = model.newVariable("x" + i).lower(0.0).weight(coefficients[i]);
      }
      for (int i = 0; i < matrix.length; i++) {
        Expression constraint = model.newExpression("c" + i);
        if (maximise) {
          constraint.upper(rightHandSide[i]);
        } else {
          constraint.lower(rightHandSide[i]);
        }
        for (int j = 0; j < variables.length; j++) {
          constraint.set(variables[j], matrix[i][j]);
        }
      }

      Optimisation.Result optimum = maximise ? model.maximise() : model.minimise();
      if (!optimum.getState().isOptimal()) {
        throw new IllegalStateException("Production allocation did not find an optimum: " + optimum.getState());
      }
      double[] point = new double[variables.length];
      for (int i = 0; i < point.length; i++) {
        point[i] = optimum.doubleValue(i);
      }
      return point;
    } finally {
      model.dispose();
    }
  }

  /**
   * Scalar product.
   *
   * @param first first vector
   * @param second second vector of the same length
   * @return sum of the products
   */
  private static double dot(double[] first, double[] second) {
    double sum = 0.0;
    for (int i = 0; i < first.length; i++) {
      sum += first[i] * second[i];
    }
    return sum;
  }

  /**
   * Largest magnitude in a vector, for scaling.
   *
   * @param values vector
   * @return largest magnitude, or one for a zero vector
   */
  private static double largestMagnitude(double[] values) {
    double largest = 0.0;
    for (double value : values) {
      largest = Math.max(largest, Math.abs(value));
    }
    return largest > 0.0 ? largest : 1.0;
  }

  /**
   * Divides a vector by a scale.
   *
   * @param values vector
   * @param scale divisor
   * @return new scaled vector
   */
  private static double[] scaled(double[] values, double scale) {
    double[] result = new double[values.length];
    for (int i = 0; i < values.length; i++) {
      result[i] = values[i] / scale;
    }
    return result;
  }

  /**
   * Operating points of one well.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class Well implements Serializable {
    private static final long serialVersionUID = 1000L;
    /** Well name. */
    private final String name;
    /** Oil, water, gas and lift-gas rate of each point, by increasing lift gas. */
    private final double[][] points;
    /** Largest produced gas rate, NaN without a ceiling. */
    private final double gasCeiling;
    /** Choke opening of the tabulated points. */
    private final double maxChokeFraction;

    /**
     * Creates the well data.
     *
     * @param name well name
     * @param points rates of each point
     * @param gasCeiling largest produced gas rate, NaN without a ceiling
     * @param maxChokeFraction choke opening of the points
     */
    private Well(String name, double[][] points, double gasCeiling, double maxChokeFraction) {
      this.name = name;
      this.points = points;
      this.gasCeiling = gasCeiling;
      this.maxChokeFraction = maxChokeFraction;
    }

    /**
     * Oil rate of the tabulated curve at a lift rate.
     *
     * @param liftGas lift-gas rate in Sm3/day
     * @return interpolated oil rate, zero below the first point
     */
    private double oilOnCurve(double liftGas) {
      double tolerance = CURVE_TOLERANCE * points[points.length - 1][3];
      if (liftGas < points[0][3] - tolerance) {
        return 0.0;
      }
      for (int i = 1; i < points.length; i++) {
        if (liftGas <= points[i][3]) {
          double fraction = Math.max(0.0, (liftGas - points[i - 1][3]) / (points[i][3] - points[i - 1][3]));
          return points[i - 1][0] + fraction * (points[i][0] - points[i - 1][0]);
        }
      }
      return points[points.length - 1][0];
    }
  }

  /**
   * Weights and bound of a facility limit.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class Limit implements Serializable {
    private static final long serialVersionUID = 1000L;
    /** Weights of oil, water, gas and lift gas. */
    private final double[] weights;
    /** Upper bound of the weighted sum. */
    private final double value;

    /**
     * Creates a limit.
     *
     * @param weights weights of oil, water, gas and lift gas
     * @param value upper bound
     */
    private Limit(double[] weights, double value) {
      this.weights = weights;
      this.value = value;
    }
  }

  /**
   * Allocation of one well.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class WellResult implements Serializable {
    private static final long serialVersionUID = 1000L;
    /** Well name. */
    private final String name;
    /** Oil rate in Sm3/day. */
    private final double oilRate;
    /** Water rate in Sm3/day. */
    private final double waterRate;
    /** Total produced gas rate in Sm3/day. */
    private final double gasRate;
    /** Lift-gas rate in Sm3/day. */
    private final double liftGasRate;
    /** Choke opening that gives the oil rate at the lift rate, NaN for a time-shared well. */
    private final double chokeFraction;
    /** Whether the rates are an average over time. */
    private final boolean timeShared;

    /**
     * Creates the result of a well.
     *
     * @param well well data
     * @param rates oil, water, gas and lift-gas rate
     */
    private WellResult(Well well, double[] rates) {
      name = well.name;
      oilRate = rates[0];
      waterRate = rates[1];
      gasRate = rates[2];
      liftGasRate = rates[3];
      double onCurve = well.oilOnCurve(liftGasRate);
      timeShared = oilRate > onCurve * (1.0 + CURVE_TOLERANCE) + 1.0e-9;
      if (timeShared) {
        chokeFraction = Double.NaN;
      } else {
        chokeFraction = onCurve > 0.0 ? well.maxChokeFraction * Math.min(1.0, oilRate / onCurve) : 0.0;
      }
    }

    /**
     * Gets the well name.
     *
     * @return well name
     */
    public String getName() {
      return name;
    }

    /**
     * Gets the oil rate.
     *
     * @return oil rate in Sm3/day
     */
    public double getOilRate() {
      return oilRate;
    }

    /**
     * Gets the water rate.
     *
     * @return water rate in Sm3/day
     */
    public double getWaterRate() {
      return waterRate;
    }

    /**
     * Gets the total produced gas rate.
     *
     * @return gas rate in Sm3/day, lift gas included
     */
    public double getGasRate() {
      return gasRate;
    }

    /**
     * Gets the lift-gas rate.
     *
     * @return lift-gas rate in Sm3/day
     */
    public double getLiftGasRate() {
      return liftGasRate;
    }

    /**
     * Gets the choke opening, with oil proportional to the opening as in {@link ChokeableGasLiftWell}.
     *
     * @return choke opening from 0 to 1, or NaN for a time-shared well
     */
    public double getChokeFraction() {
      return chokeFraction;
    }

    /**
     * Tells whether the rates are an average over time instead of one steady operating point.
     *
     * @return true when the oil rate lies above the well curve at the allocated lift rate
     */
    public boolean isTimeShared() {
      return timeShared;
    }
  }

  /**
   * Use and shadow price of one facility limit.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class LimitResult implements Serializable {
    private static final long serialVersionUID = 1000L;
    /** Weighted sum of the field rates. */
    private final double used;
    /** Upper bound of the weighted sum. */
    private final double limit;
    /** Objective gain per unit of the limit. */
    private final double shadowPrice;

    /**
     * Creates the result of a limit.
     *
     * @param used weighted sum of the field rates
     * @param limit upper bound
     * @param shadowPrice objective gain per unit of the limit
     */
    private LimitResult(double used, double limit, double shadowPrice) {
      this.used = used;
      this.limit = limit;
      this.shadowPrice = shadowPrice;
    }

    /**
     * Gets the used capacity.
     *
     * @return weighted sum of the field rates
     */
    public double getUsed() {
      return used;
    }

    /**
     * Gets the limit.
     *
     * @return upper bound of the weighted sum
     */
    public double getLimit() {
      return limit;
    }

    /**
     * Gets the shadow price.
     *
     * @return gain of the objective per unit of the limit
     */
    public double getShadowPrice() {
      return shadowPrice;
    }

    /**
     * Tells whether the limit is reached.
     *
     * @return true when no capacity is left
     */
    public boolean isBinding() {
      return limit - used <= BINDING_TOLERANCE * Math.max(1.0, limit);
    }
  }

  /**
   * Allocation of the field.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1000L;
    /** Allocation by well name. */
    private final Map<String, WellResult> wells = new LinkedHashMap<String, WellResult>();
    /** Facility limits by name. */
    private final Map<String, LimitResult> limits = new LinkedHashMap<String, LimitResult>();
    /** Shadow price of the gas ceiling of each well that has one. */
    private final Map<String, Double> wellGasCeilingShadowPrices = new LinkedHashMap<String, Double>();
    /** Field rates of oil, water, gas and lift gas. */
    private final double[] totals = new double[4];
    /** Objective of the allocation. */
    private final double objectiveValue;
    /** Relative difference to the dual programme. */
    private final double dualityGap;

    /**
     * Collects the result of a solve.
     *
     * @param allocator solved allocator
     * @param weights weight of each operating point
     * @param duals dual value of each constraint row in original units
     * @param primalObjective objective of the allocation
     * @param dualObjective objective of the dual programme
     */
    private Result(LinearProductionAllocator allocator, double[] weights, double[] duals, double primalObjective,
        double dualObjective) {
      int column = 0;
      for (Well well : allocator.wells) {
        double[] rates = new double[4];
        for (double[] point : well.points) {
          double weight = weights[column++];
          if (weight > WEIGHT_TOLERANCE) {
            for (int i = 0; i < rates.length; i++) {
              rates[i] += weight * point[i];
            }
          }
        }
        wells.put(well.name, new WellResult(well, rates));
        for (int i = 0; i < rates.length; i++) {
          totals[i] += rates[i];
        }
      }
      int row = 0;
      for (Map.Entry<String, Limit> entry : allocator.limits.entrySet()) {
        Limit limit = entry.getValue();
        limits.put(entry.getKey(), new LimitResult(dot(limit.weights, totals), limit.value, duals[row++]));
      }
      for (Well well : allocator.wells) {
        if (!Double.isNaN(well.gasCeiling)) {
          wellGasCeilingShadowPrices.put(well.name, duals[row++]);
        }
      }
      objectiveValue = primalObjective;
      dualityGap = Math.abs(dualObjective - primalObjective) / Math.max(1.0, Math.abs(primalObjective));
    }

    /**
     * Gets the allocation of each well.
     *
     * @return unmodifiable map by well name, in input order
     */
    public Map<String, WellResult> getWells() {
      return Collections.unmodifiableMap(wells);
    }

    /**
     * Gets the facility limits with their use and shadow price.
     *
     * @return unmodifiable map by limit name, in input order
     */
    public Map<String, LimitResult> getLimits() {
      return Collections.unmodifiableMap(limits);
    }

    /**
     * Gets the shadow prices of the well gas ceilings.
     *
     * @return unmodifiable map by well name, only wells with a ceiling
     */
    public Map<String, Double> getWellGasCeilingShadowPrices() {
      return Collections.unmodifiableMap(wellGasCeilingShadowPrices);
    }

    /**
     * Gets the field oil rate.
     *
     * @return oil rate in Sm3/day
     */
    public double getTotalOil() {
      return totals[0];
    }

    /**
     * Gets the field water rate.
     *
     * @return water rate in Sm3/day
     */
    public double getTotalWater() {
      return totals[1];
    }

    /**
     * Gets the field gas rate.
     *
     * @return produced gas in Sm3/day, lift gas included
     */
    public double getTotalGas() {
      return totals[2];
    }

    /**
     * Gets the field lift-gas rate.
     *
     * @return lift gas in Sm3/day
     */
    public double getTotalLiftGas() {
      return totals[3];
    }

    /**
     * Gets the objective of the allocation.
     *
     * @return objective value, the oil rate by default
     */
    public double getObjectiveValue() {
      return objectiveValue;
    }

    /**
     * Gets the relative difference between the allocation and the separately solved dual programme.
     *
     * @return duality gap, zero for a proven optimum
     */
    public double getDualityGap() {
      return dualityGap;
    }

    /**
     * Writes the result as JSON.
     *
     * @return JSON text
     */
    public String toJson() {
      Map<String, Object> root = new LinkedHashMap<String, Object>();
      root.put("schemaVersion", SCHEMA_VERSION);
      root.put("objectiveValue", objectiveValue);
      root.put("dualityGap", dualityGap);
      root.put("totalOil_Sm3_d", totals[0]);
      root.put("totalWater_Sm3_d", totals[1]);
      root.put("totalGas_Sm3_d", totals[2]);
      root.put("totalLiftGas_Sm3_d", totals[3]);
      List<Map<String, Object>> wellRows = new ArrayList<Map<String, Object>>();
      for (WellResult well : wells.values()) {
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        entry.put("name", well.name);
        entry.put("oil_Sm3_d", well.oilRate);
        entry.put("water_Sm3_d", well.waterRate);
        entry.put("gas_Sm3_d", well.gasRate);
        entry.put("liftGas_Sm3_d", well.liftGasRate);
        entry.put("chokeFraction", well.timeShared ? null : well.chokeFraction);
        entry.put("timeShared", well.timeShared);
        wellRows.add(entry);
      }
      root.put("wells", wellRows);
      List<Map<String, Object>> limitRows = new ArrayList<Map<String, Object>>();
      for (Map.Entry<String, LimitResult> limit : limits.entrySet()) {
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        entry.put("name", limit.getKey());
        entry.put("used", limit.getValue().used);
        entry.put("limit", limit.getValue().limit);
        entry.put("binding", limit.getValue().isBinding());
        entry.put("shadowPrice", limit.getValue().shadowPrice);
        limitRows.add(entry);
      }
      root.put("limits", limitRows);
      root.put("wellGasCeilingShadowPrices", wellGasCeilingShadowPrices);
      return new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(root);
    }
  }
}
