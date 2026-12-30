package neqsim.process.fielddevelopment.integrated;

import java.io.Serializable;
import java.util.Arrays;
import neqsim.process.equipment.reservoir.WellSystem;

/**
 * Gas-lift performance curve (GLPC) relating injected lift-gas rate to produced oil rate.
 *
 * <p>
 * A gas-lifted well shows a characteristic response: as lift-gas rate increases the produced oil rate first rises
 * (reduced flowing gradient) then falls (excess friction from the added gas), passing through a single optimum. This
 * class stores that response either as tabulated points or as a smooth parametric form
 * </p>
 *
 * <p>
 * q_oil(q_lift) = q_base + a&radic;q_lift - b&middot;q_lift
 * </p>
 *
 * <p>
 * which has a unique maximum at q_lift* = (a / 2b)&sup2;. The incremental slope dq_oil/dq_lift is used by
 * {@link GasLiftNetworkOptimizer} to allocate a limited lift-gas budget across wells by the equal-slope (Lagrangian)
 * optimality criterion.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see GasLiftNetworkOptimizer
 * @see GasLiftResponse
 */
public class GasLiftPerformanceCurve implements Serializable {
  private static final long serialVersionUID = 1000L;

  private final boolean parametric;
  private final double qBase; // Sm3/day oil at zero lift
  private final double coeffA; // sqrt term coefficient
  private final double coeffB; // linear penalty coefficient
  private final double[] liftRates; // Sm3/day (ascending) for tabulated form
  private final double[] oilRates; // Sm3/day for tabulated form
  private final double maxLiftRate; // Sm3/day cap

  /**
   * Creates a parametric gas-lift performance curve.
   *
   * @param baseOilRateSm3PerDay oil rate at zero lift in Sm3/day
   * @param coeffA square-root response coefficient (&gt; 0)
   * @param coeffB linear friction-penalty coefficient (&gt; 0)
   * @param maxLiftRateSm3PerDay maximum lift-gas rate in Sm3/day
   */
  public GasLiftPerformanceCurve(double baseOilRateSm3PerDay, double coeffA, double coeffB,
      double maxLiftRateSm3PerDay) {
    this.parametric = true;
    this.qBase = baseOilRateSm3PerDay;
    this.coeffA = coeffA;
    this.coeffB = coeffB;
    this.liftRates = null;
    this.oilRates = null;
    this.maxLiftRate = maxLiftRateSm3PerDay;
  }

  /**
   * Creates a tabulated gas-lift performance curve.
   *
   * @param liftRatesSm3PerDay lift-gas rates in Sm3/day, strictly ascending; length &ge; 2
   * @param oilRatesSm3PerDay corresponding oil rates in Sm3/day
   */
  public GasLiftPerformanceCurve(double[] liftRatesSm3PerDay, double[] oilRatesSm3PerDay) {
    if (liftRatesSm3PerDay == null || oilRatesSm3PerDay == null || liftRatesSm3PerDay.length != oilRatesSm3PerDay.length
        || liftRatesSm3PerDay.length < 2) {
      throw new IllegalArgumentException("lift and oil arrays must be equal length, >= 2 points");
    }
    this.parametric = false;
    this.qBase = oilRatesSm3PerDay[0];
    this.coeffA = 0.0;
    this.coeffB = 0.0;
    this.liftRates = Arrays.copyOf(liftRatesSm3PerDay, liftRatesSm3PerDay.length);
    this.oilRates = Arrays.copyOf(oilRatesSm3PerDay, oilRatesSm3PerDay.length);
    this.maxLiftRate = liftRatesSm3PerDay[liftRatesSm3PerDay.length - 1];
  }

  /**
   * Builds a gas-lift performance curve anchored on a rigorous {@link WellSystem} nodal solution (NIP-1 bridge).
   *
   * <p>
   * The well is solved for its natural (zero-lift) IPR&ndash;VLP operating point, and the resulting oil rate is used as
   * the rigorous base rate {@code q_base}. The lift response is then fitted to the standard parametric shape
   * {@code q_oil(q_lift) = q_base + a&radic;q_lift - b&middot;q_lift} so that it passes through {@code (0, q_base)} and
   * has its unique maximum {@code peakOilRate} at {@code optimumLiftRate}. This mirrors the existing
   * {@link WellDeliverabilityCurve#fromWellSystem} pattern and removes the need to hand-fit a curve for every well when
   * building a large gas-lifted fleet.
   * </p>
   *
   * <p>
   * The exact fit is {@code b = (peakOilRate - q_base) / optimumLiftRate} and {@code a = 2 b &radic;optimumLiftRate}.
   * If the anchors imply no benefit (peak not above base, or non-positive optimum lift) a flat curve at {@code q_base}
   * is returned so downstream allocators simply inject no gas into the well.
   * </p>
   *
   * <p>
   * The base rate is the stock-tank oil of the well stream, from one flash at 15 &deg;C and 1.01325 bara. It is not
   * {@link WellSystem#getOperatingFlowRate(String)}, which is the standard gas volume of the whole stream. The base
   * rate is zero if the inflow and tubing curves do not cross. To calculate the lift response instead of fitting it,
   * use {@link GasLiftResponse}.
   * </p>
   *
   * @param well a configured well system (must be runnable); it is run by this method
   * @param optimumLiftRateSm3PerDay lift-gas rate in Sm3/day at which oil peaks (from a well test)
   * @param peakOilRateSm3PerDay peak oil rate in Sm3/day at the optimum lift
   * @param maxLiftRateSm3PerDay maximum lift-gas rate the well can accept in Sm3/day
   * @return a gas-lift performance curve with a NeqSim-rigorous base rate and a calibrated lift response
   * @throws IllegalStateException if the well solve fails to converge
   */
  public static GasLiftPerformanceCurve fromWellSystem(neqsim.process.equipment.reservoir.WellSystem well,
      double optimumLiftRateSm3PerDay, double peakOilRateSm3PerDay, double maxLiftRateSm3PerDay) {
    return fitPeak(stockTankOilRate(well), optimumLiftRateSm3PerDay, peakOilRateSm3PerDay, maxLiftRateSm3PerDay);
  }

  /**
   * Fits the parametric shape to a base rate and a peak.
   *
   * @param qBase oil rate without lift gas in Sm3/day
   * @param optimumLiftRateSm3PerDay lift-gas rate at the peak in Sm3/day
   * @param peakOilRateSm3PerDay peak oil rate in Sm3/day
   * @param maxLiftRateSm3PerDay maximum lift-gas rate in Sm3/day
   * @return fitted curve, flat if the peak is not above the base rate
   */
  private static GasLiftPerformanceCurve fitPeak(double qBase, double optimumLiftRateSm3PerDay,
      double peakOilRateSm3PerDay, double maxLiftRateSm3PerDay) {
    double maxLift = Math.max(1.0, maxLiftRateSm3PerDay);
    if (optimumLiftRateSm3PerDay <= 0.0 || peakOilRateSm3PerDay <= qBase) {
      return new GasLiftPerformanceCurve(qBase, 0.0, 0.0, maxLift);
    }
    double b = (peakOilRateSm3PerDay - qBase) / optimumLiftRateSm3PerDay;
    double a = 2.0 * b * Math.sqrt(optimumLiftRateSm3PerDay);
    return new GasLiftPerformanceCurve(qBase, a, b, maxLift);
  }

  /**
   * Runs a well and gets its stock-tank oil rate.
   *
   * @param well configured well system
   * @return oil rate in Sm3/day at 15 &deg;C and 1.01325 bara, zero if the inflow and tubing curves do not cross
   * @throws IllegalStateException if the well solve fails to converge
   */
  private static double stockTankOilRate(WellSystem well) {
    well.run();
    if (!well.isOperatingPointConverged()) {
      // The tubing needs more pressure than the inflow offers. Without a crossing, the solver stops at a search limit
      // or closes in on zero rate.
      boolean noCrossing = well.getOperatingPointIterations() == 0 || well.getOperatingFlowRate("Sm3/day") < 1.0e-6;
      if (noCrossing && well.getOperatingPointResidual("bar") < 0.0) {
        return 0.0;
      }
      throw new IllegalStateException("Well " + well.getName() + " has no converged operating point");
    }
    if (!(well.getOperatingFlowRate("Sm3/day") > 0.0)) {
      return 0.0;
    }
    return well.getOutletStream().getStandardLiquidFlowRate("oil", "Sm3/day");
  }

  /**
   * Builds a gas-lift performance curve from a {@link WellSystem} using a fractional-uplift calibration (NIP-1 bridge).
   *
   * <p>
   * Convenience form of {@link #fromWellSystem} for the common case where a well test gives the fractional oil uplift
   * at the optimum lift rate rather than an absolute peak rate. The peak oil rate is taken as
   * {@code q_base &middot; (1 + upliftFraction)}.
   * </p>
   *
   * @param well a configured well system (must be runnable); it is run by this method
   * @param upliftFraction fractional oil uplift at the optimum lift (e.g. 0.25 for +25%); must be &ge; 0
   * @param optimumLiftRateSm3PerDay lift-gas rate in Sm3/day at which oil peaks
   * @param maxLiftRateSm3PerDay maximum lift-gas rate the well can accept in Sm3/day
   * @return a gas-lift performance curve with a NeqSim-rigorous base rate and a calibrated lift response
   * @throws IllegalStateException if the well solve fails to converge
   */
  public static GasLiftPerformanceCurve fromWellSystemUplift(neqsim.process.equipment.reservoir.WellSystem well,
      double upliftFraction, double optimumLiftRateSm3PerDay, double maxLiftRateSm3PerDay) {
    double qBase = stockTankOilRate(well);
    double peak = qBase * (1.0 + Math.max(0.0, upliftFraction));
    return fitPeak(qBase, optimumLiftRateSm3PerDay, peak, maxLiftRateSm3PerDay);
  }

  /**
   * Returns a private copy of lift breakpoints including the zero-injection option, or an empty array for smooth
   * curves.
   */
  double[] allocationKnots() {
    if (parametric) {
      if (!Double.isFinite(qBase) || !Double.isFinite(coeffA) || !Double.isFinite(coeffB)
          || !Double.isFinite(maxLiftRate) || qBase < 0.0 || coeffA < 0.0 || coeffB < 0.0 || maxLiftRate < 0.0) {
        throw new IllegalArgumentException("Smooth response parameters must be finite and nonnegative");
      }
      return new double[0];
    }
    int offset = liftRates[0] > 0.0 ? 1 : 0;
    double[] knots = new double[liftRates.length + offset];
    for (int i = 0; i < liftRates.length; i++) {
      if (!Double.isFinite(liftRates[i]) || liftRates[i] < 0.0 || !Double.isFinite(oilRates[i])
          || (i > 0 && liftRates[i] <= liftRates[i - 1])) {
        throw new IllegalArgumentException("Require finite oil rates and strictly increasing nonnegative lift rates");
      }
      knots[i + offset] = liftRates[i];
    }
    return knots;
  }

  /** Returns smooth-curve demand at a marginal oil price in Sm3 oil per Sm3 gas. */
  double smoothDemand(double price) {
    // Invert dq/dL = a/(2 sqrt(L)) - b and respect the physical injection cap.
    if (coeffA == 0.0) {
      return 0.0;
    }
    double root = 0.5 * coeffA / (price + coeffB);
    return Math.min(maxLiftRate, root * root);
  }

  /**
   * Returns the produced oil rate at a given lift-gas rate.
   *
   * @param liftRateSm3PerDay lift-gas rate in Sm3/day
   * @return oil rate in Sm3/day
   */
  public double oilRateAt(double liftRateSm3PerDay) {
    double qLift = Math.max(0.0, Math.min(maxLiftRate, liftRateSm3PerDay));
    if (parametric) {
      return Math.max(0.0, qBase + coeffA * Math.sqrt(qLift) - coeffB * qLift);
    }
    if (qLift <= liftRates[0]) {
      return oilRates[0];
    }
    if (qLift >= liftRates[liftRates.length - 1]) {
      return oilRates[oilRates.length - 1];
    }
    int hi = Arrays.binarySearch(liftRates, qLift);
    if (hi >= 0) {
      return oilRates[hi];
    }
    hi = -hi - 1;
    int lo = hi - 1;
    double frac = (qLift - liftRates[lo]) / (liftRates[hi] - liftRates[lo]);
    return oilRates[lo] + frac * (oilRates[hi] - oilRates[lo]);
  }

  /**
   * Returns the incremental oil-per-lift slope (dq_oil/dq_lift) at a given lift-gas rate.
   *
   * @param liftRateSm3PerDay lift-gas rate in Sm3/day
   * @return incremental slope (dimensionless, Sm3 oil per Sm3 lift)
   */
  public double incrementalSlope(double liftRateSm3PerDay) {
    double qLift = Math.max(1.0e-6, Math.min(maxLiftRate, liftRateSm3PerDay));
    if (parametric) {
      return 0.5 * coeffA / Math.sqrt(qLift) - coeffB;
    }
    double dq = 0.01 * Math.max(1.0, maxLiftRate);
    double up = oilRateAt(qLift + dq);
    double dn = oilRateAt(Math.max(0.0, qLift - dq));
    return (up - dn) / (qLift + dq - Math.max(0.0, qLift - dq));
  }

  /**
   * Returns the lift-gas rate that maximises produced oil (the GLPC peak).
   *
   * @return optimal lift-gas rate in Sm3/day
   */
  public double optimalLiftRate() {
    if (parametric) {
      if (coeffB <= 0.0) {
        return maxLiftRate;
      }
      double qStar = (coeffA / (2.0 * coeffB)) * (coeffA / (2.0 * coeffB));
      return Math.max(0.0, Math.min(maxLiftRate, qStar));
    }
    double best = liftRates[0];
    double bestOil = oilRates[0];
    for (int i = 1; i < liftRates.length; i++) {
      if (oilRates[i] > bestOil) {
        bestOil = oilRates[i];
        best = liftRates[i];
      }
    }
    return best;
  }

  /**
   * Returns the maximum allowed lift-gas rate.
   *
   * @return maximum lift-gas rate in Sm3/day
   */
  public double getMaxLiftRate() {
    return maxLiftRate;
  }

  /**
   * Returns the base oil rate at zero lift.
   *
   * @return base oil rate in Sm3/day
   */
  public double getBaseOilRate() {
    return parametric ? qBase : oilRates[0];
  }
}
