package neqsim.process.fielddevelopment.integrated;

import java.util.ArrayList;
import java.util.List;
import neqsim.process.equipment.reservoir.InflowPerformance;
import neqsim.process.fielddevelopment.reservoir.VlpProvider;

/**
 * Gas-lift response of one well, calculated from its inflow and tubing models at every lift-gas rate.
 *
 * <p>
 * {@link GasLiftPerformanceCurve#fromWellSystem} fits a square-root shape to one measured peak. This class solves the
 * operating point instead: the highest rate at which the reservoir still offers the bottom-hole pressure that the
 * tubing needs. That is the stable intersection of the inflow and lift curves when the lift curve is U-shaped. A well
 * without an intersection does not flow. Neither does a well below 1 % of its open-flow rate, where tubing
 * correlations are outside their range. The lift rate where it starts or stops flowing is located and added to the
 * curve, so that no production is interpolated across the jump.
 * </p>
 *
 * <p>
 * The well is solved at a fixed wellhead pressure. Use
 * {@link neqsim.process.equipment.network.LoopedPipeNetwork#calculateGasLiftResponse} when the wells share a flowline
 * and the back-pressure changes with the rate. The lift gas enters where the {@link VlpProvider} puts it; with a
 * {@link neqsim.process.fielddevelopment.reservoir.TubingVlpProvider} that is the bottom of the tubing.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class GasLiftResponse {
  /** Number of intervals in the search for a flowing rate. */
  private static final int SCAN_INTERVALS = 24;
  /** Lowest rate that counts as flowing, as a fraction of the open-flow rate. */
  private static final double MINIMUM_RATE_FRACTION = 0.01;
  /** Golden-section ratio. */
  private static final double GOLDEN = 0.5 * (Math.sqrt(5.0) - 1.0);
  /** Relative width at which a search in rate or lift gas stops. */
  private static final double RELATIVE_TOLERANCE = 1.0e-5;

  private final InflowPerformance inflow;
  private final VlpProvider tubing;
  private final double wellheadPressure;
  private final double waterCut;
  private final double gasOilRatio;
  private final double maximumOilRate;
  private final List<double[]> points = new ArrayList<double[]>();
  private int evaluations = 0;
  private int failedEvaluations = 0;

  /**
   * Calculates the response of a well to lift gas.
   *
   * @param inflow inflow performance on liquid rate in Sm3/day; it is copied
   * @param tubing lift model with stock-tank oil rate in Sm3/day, water cut, gas-oil ratio and lift gas in Sm3/day
   * @param wellheadPressureBara flowing wellhead pressure in bara
   * @param waterCut water fraction of the liquid, from 0 to below 1
   * @param gasOilRatio produced gas-oil ratio in Sm3/Sm3, without lift gas
   * @param liftRatesSm3PerDay lift-gas rates in Sm3/day, not negative and strictly ascending, at least two
   * @throws IllegalArgumentException if an input is missing or outside its range
   */
  public GasLiftResponse(InflowPerformance inflow, VlpProvider tubing, double wellheadPressureBara, double waterCut,
      double gasOilRatio, double[] liftRatesSm3PerDay) {
    if (inflow == null || tubing == null) {
      throw new IllegalArgumentException("An inflow and a tubing model are required");
    }
    if (!(wellheadPressureBara > 0.0) || !(waterCut >= 0.0 && waterCut < 1.0) || !(gasOilRatio >= 0.0)
        || Double.isInfinite(wellheadPressureBara) || Double.isInfinite(gasOilRatio)) {
      throw new IllegalArgumentException(
          "Require a positive wellhead pressure, a water cut from 0 to below 1 and a gas-oil ratio of at least 0");
    }
    if (liftRatesSm3PerDay == null || liftRatesSm3PerDay.length < 2) {
      throw new IllegalArgumentException("At least two lift-gas rates are required");
    }
    for (int i = 0; i < liftRatesSm3PerDay.length; i++) {
      if (!(liftRatesSm3PerDay[i] >= 0.0) || Double.isInfinite(liftRatesSm3PerDay[i])
          || (i > 0 && liftRatesSm3PerDay[i] <= liftRatesSm3PerDay[i - 1])) {
        throw new IllegalArgumentException("Lift-gas rates must be finite, not negative and strictly ascending");
      }
    }
    this.inflow = inflow.copy();
    this.tubing = tubing;
    this.wellheadPressure = wellheadPressureBara;
    this.waterCut = waterCut;
    this.gasOilRatio = gasOilRatio;
    this.maximumOilRate = this.inflow.absoluteOpenFlow() * (1.0 - waterCut);
    solve(liftRatesSm3PerDay);
  }

  /**
   * Solves every lift-gas rate and adds the rates where the well starts or stops flowing.
   *
   * @param liftRates requested lift-gas rates in Sm3/day
   */
  private void solve(double[] liftRates) {
    double previousLift = liftRates[0];
    double previousOil = operatingOilRate(previousLift);
    add(previousLift, previousOil);
    for (int i = 1; i < liftRates.length; i++) {
      double oil = operatingOilRate(liftRates[i]);
      if (previousOil > 0.0 != oil > 0.0) {
        addFlowLimit(previousLift, previousOil, liftRates[i], oil);
      }
      if (liftRates[i] > points.get(points.size() - 1)[0]) {
        add(liftRates[i], oil);
      }
      previousLift = liftRates[i];
      previousOil = oil;
    }
  }

  /**
   * Halves an interval with a flowing and a dead end, and adds both sides of the limit.
   *
   * @param lowerLift lower lift-gas rate in Sm3/day
   * @param lowerOil oil rate at the lower lift-gas rate in Sm3/day
   * @param upperLift upper lift-gas rate in Sm3/day
   * @param upperOil oil rate at the upper lift-gas rate in Sm3/day
   */
  private void addFlowLimit(double lowerLift, double lowerOil, double upperLift, double upperOil) {
    double low = lowerLift;
    double lowOil = lowerOil;
    double high = upperLift;
    double highOil = upperOil;
    while (high - low > RELATIVE_TOLERANCE * upperLift) {
      double middle = 0.5 * (low + high);
      double oil = operatingOilRate(middle);
      if (oil > 0.0 == lowOil > 0.0) {
        low = middle;
        lowOil = oil;
      } else {
        high = middle;
        highOil = oil;
      }
    }
    if (low > lowerLift) {
      add(low, lowOil);
    }
    add(high, highOil);
  }

  /**
   * Stores one point of the curve.
   *
   * @param lift lift-gas rate in Sm3/day
   * @param oil oil rate in Sm3/day
   */
  private void add(double lift, double oil) {
    points.add(new double[] {lift, oil, oil > 0.0 ? inflow.bottomHolePressure(oil / (1.0 - waterCut)) : Double.NaN});
  }

  /**
   * Finds the highest oil rate that the well can lift.
   *
   * @param lift lift-gas rate in Sm3/day
   * @return stock-tank oil rate in Sm3/day, zero if the well does not flow
   */
  private double operatingOilRate(double lift) {
    double step = maximumOilRate / SCAN_INTERVALS;
    double best = Double.NaN;
    double bestSurplus = Double.NEGATIVE_INFINITY;
    for (int i = SCAN_INTERVALS; i > 0; i--) {
      double rate = i * step;
      double value = surplus(rate, lift);
      if (value >= 0.0) {
        return i == SCAN_INTERVALS ? rate : crossing(rate, rate + step, lift);
      }
      if (value > bestSurplus) {
        best = rate;
        bestSurplus = value;
      }
    }
    if (Double.isNaN(best)) {
      return 0.0;
    }
    // No scanned rate flows, but a narrow flowing range can lie next to the smallest deficit.
    double low = Math.max(MINIMUM_RATE_FRACTION * maximumOilRate, best - step);
    double high = Math.min(maximumOilRate, best + step);
    while (high - low > RELATIVE_TOLERANCE * maximumOilRate) {
      double left = high - GOLDEN * (high - low);
      double right = low + GOLDEN * (high - low);
      double leftSurplus = surplus(left, lift);
      double rightSurplus = surplus(right, lift);
      if (leftSurplus >= 0.0 || rightSurplus >= 0.0) {
        return rightSurplus >= 0.0 ? crossing(right, high, lift) : crossing(left, right, lift);
      }
      if (leftSurplus > rightSurplus) {
        high = right;
      } else {
        low = left;
      }
    }
    return 0.0;
  }

  /**
   * Halves an interval from a rate that flows to a higher rate that does not.
   *
   * @param flowing oil rate that the well can lift in Sm3/day
   * @param notFlowing higher oil rate that the well cannot lift in Sm3/day
   * @param lift lift-gas rate in Sm3/day
   * @return highest oil rate that the well can lift in Sm3/day
   */
  private double crossing(double flowing, double notFlowing, double lift) {
    double low = flowing;
    double high = notFlowing;
    while (high - low > 0.1 * RELATIVE_TOLERANCE * maximumOilRate) {
      double middle = 0.5 * (low + high);
      if (surplus(middle, lift) >= 0.0) {
        low = middle;
      } else {
        high = middle;
      }
    }
    return low;
  }

  /**
   * Pressure that the reservoir offers minus the pressure that the tubing needs.
   *
   * @param oilRate stock-tank oil rate in Sm3/day
   * @param lift lift-gas rate in Sm3/day
   * @return surplus in bar, negative infinity when the tubing model has no solution
   */
  private double surplus(double oilRate, double lift) {
    evaluations++;
    double needed = tubing.bottomHolePressure(oilRate, wellheadPressure, waterCut, gasOilRatio, lift);
    if (Double.isNaN(needed) || Double.isInfinite(needed)) {
      failedEvaluations++;
      return Double.NEGATIVE_INFINITY;
    }
    return inflow.bottomHolePressure(oilRate / (1.0 - waterCut)) - needed;
  }

  /**
   * Copies one column of the calculated points.
   *
   * @param index column index
   * @return column values
   */
  private double[] column(int index) {
    double[] values = new double[points.size()];
    for (int i = 0; i < values.length; i++) {
      values[i] = points.get(i)[index];
    }
    return values;
  }

  /**
   * Gets the curve for the gas-lift allocators.
   *
   * @return tabulated gas-lift performance curve
   */
  public GasLiftPerformanceCurve getCurve() {
    return new GasLiftPerformanceCurve(column(0), column(1));
  }

  /**
   * Gets the lift-gas rates, including the added rates where the well starts or stops flowing.
   *
   * @return lift-gas rates in Sm3/day
   */
  public double[] getLiftRates() {
    return column(0);
  }

  /**
   * Gets the stock-tank oil rates.
   *
   * @return oil rates in Sm3/day, zero where the well does not flow
   */
  public double[] getOilRates() {
    return column(1);
  }

  /**
   * Gets the flowing bottom-hole pressures.
   *
   * @return bottom-hole pressures in bara, NaN where the well does not flow
   */
  public double[] getBottomHolePressures() {
    return column(2);
  }

  /**
   * Gets the lowest calculated lift-gas rate with a stable operating point. Starting a dead well can need more.
   *
   * @return lift-gas rate in Sm3/day, or NaN if the well flows at none of the rates
   */
  public double getKickOffLiftRate() {
    for (double[] point : points) {
      if (point[1] > 0.0) {
        return point[0];
      }
    }
    return Double.NaN;
  }

  /**
   * Gets the number of tubing evaluations.
   *
   * @return evaluation count
   */
  public int getEvaluations() {
    return evaluations;
  }

  /**
   * Gets the number of tubing evaluations without a solution. These rates count as not flowing, so check the tubing
   * model when the number is high.
   *
   * @return count of evaluations that returned NaN or infinity
   */
  public int getFailedEvaluations() {
    return failedEvaluations;
  }
}
