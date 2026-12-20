package neqsim.process.fielddevelopment.integrated;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gas-lift allocation optimiser using the equal-slope (Lagrangian) criterion.
 *
 * <p>
 * Given a fleet of gas-lifted wells, each with its own {@link GasLiftPerformanceCurve}, and a limited total lift-gas
 * budget, a smooth concave response maximises total oil when the incremental oil response dq_oil/dq_lift is equal
 * across all wells that receive gas (interior optimum) or a well is driven to a bound. This is the classic result
 * reproduced by Petex GAP's gas-lift optimisation.
 * </p>
 *
 * <p>
 * Smooth curves use the common marginal slope. For tabulated curves the marginal response jumps at knots and may
 * increase after a dead interval. The allocator solves a concave relaxation, then splits any partially used chord that
 * skips physical knots. Only rates evaluated on the original curves count toward the reported production.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see GasLiftPerformanceCurve
 */
public class GasLiftNetworkOptimizer implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** A well registered for gas-lift allocation. */
  private static class LiftWell implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String name;
    private final GasLiftPerformanceCurve curve;

    LiftWell(String name, GasLiftPerformanceCurve curve) {
      this.name = name;
      this.curve = curve;
    }
  }

  /**
   * Result of a gas-lift allocation.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class AllocationResult implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final Map<String, Double> liftRates;
    private final Map<String, Double> oilRates;
    private final double totalOil;
    private final double totalLift;
    private double unusedLift = Double.NaN;
    private boolean searchComplete;

    /**
     * Creates an allocation result.
     *
     * @param liftRates per-well lift-gas allocation in Sm3/day
     * @param oilRates per-well oil rate in Sm3/day
     * @param totalOil total oil rate in Sm3/day
     * @param totalLift total lift gas used in Sm3/day
     */
    public AllocationResult(Map<String, Double> liftRates, Map<String, Double> oilRates, double totalOil,
        double totalLift) {
      this.liftRates = liftRates;
      this.oilRates = oilRates;
      this.totalOil = totalOil;
      this.totalLift = totalLift;
    }

    /**
     * Returns the per-well lift-gas allocation.
     *
     * @return map of well name to lift rate in Sm3/day
     */
    public Map<String, Double> getLiftRates() {
      return liftRates;
    }

    /**
     * Returns the per-well oil rates.
     *
     * @return map of well name to oil rate in Sm3/day
     */
    public Map<String, Double> getOilRates() {
      return oilRates;
    }

    /**
     * Returns the total oil rate.
     *
     * @return total oil in Sm3/day
     */
    public double getTotalOil() {
      return totalOil;
    }

    /**
     * Returns the total lift gas used.
     *
     * @return total lift gas in Sm3/day
     */
    public double getTotalLift() {
      return totalLift;
    }

    /**
     * Returns unallocated lift gas.
     *
     * @return unused Sm3/day or NaN for a manually constructed result without a budget
     */
    public double getUnusedLift() {
      return unusedLift;
    }

    /**
     * Reports whether the allocation search finished without reaching its work limit.
     *
     * @return false for a bounded incumbent or a result constructed without a search
     */
    public boolean isSearchComplete() {
      return searchComplete;
    }
  }

  private final List<LiftWell> wells = new ArrayList<LiftWell>();

  /**
   * Registers a gas-lifted well.
   *
   * @param name unique well name
   * @param curve gas-lift performance curve for the well
   * @return this optimiser for chaining
   * @throws IllegalArgumentException if the curve or name is null or the well name is already registered
   */
  public GasLiftNetworkOptimizer addWell(String name, GasLiftPerformanceCurve curve) {
    if (name == null || curve == null || wells.stream().anyMatch(well -> name.equals(well.name))) {
      throw new IllegalArgumentException("Each lift curve needs a unique non-null well name");
    }
    wells.add(new LiftWell(name, curve));
    return this;
  }

  /**
   * Allocates a total lift-gas budget across the registered wells to maximise total oil.
   *
   * <p>
   * The branch search stops at 4096 nodes or 64 levels. If either limit prevents exploration, the returned rates are
   * feasible but optimality is unconfirmed. Inspect the completion flag before using a result as a benchmark.
   * </p>
   *
   * @param totalLiftGasSm3PerDay total available lift gas in Sm3/day
   * @return best feasible allocation, with {@link AllocationResult#isSearchComplete()} indicating search completion
   * @throws IllegalArgumentException for invalid budgets or malformed tables
   */
  public AllocationResult allocate(double totalLiftGasSm3PerDay) {
    if (!Double.isFinite(totalLiftGasSm3PerDay) || totalLiftGasSm3PerDay < 0.0) {
      throw new IllegalArgumentException("Lift budget must be finite and nonnegative");
    }
    LiftSearch search = new LiftSearch(totalLiftGasSm3PerDay);
    search.solve(0);
    Map<String, Double> lift = new LinkedHashMap<>();
    Map<String, Double> oil = new LinkedHashMap<>();
    double totalOil = 0.0;
    double totalLift = 0.0;
    for (int i = 0; i < wells.size(); i++) {
      LiftWell well = wells.get(i);
      double rate = Math.min(search.best[i], Math.max(0.0, totalLiftGasSm3PerDay - totalLift));
      if (totalLift + rate > totalLiftGasSm3PerDay) {
        rate = Math.nextDown(rate);
      }
      double produced = well.curve.oilRateAt(rate);
      lift.put(well.name, rate);
      oil.put(well.name, produced);
      totalOil += produced;
      totalLift += rate;
    }
    AllocationResult result = new AllocationResult(lift, oil, totalOil, totalLift);
    result.unusedLift = Math.max(0.0, totalLiftGasSm3PerDay - totalLift);
    result.searchComplete = search.complete;
    return result;
  }

  /** One positive-slope edge of the upper hull of a well response. */
  private static final class Edge {
    private final int well;
    private final int left;
    private final int right;
    private final double slope;

    Edge(int well, int left, int right, double slope) {
      this.well = well;
      this.left = left;
      this.right = right;
      this.slope = slope;
    }
  }

  /**
   * A chord above a kick-off interval bounds achievable oil from above. In descending slope order only one edge needs
   * partial filling. If this edge skips a knot, split its well's domain there and solve both subproblems. Otherwise the
   * relaxation is feasible on the original curves and attains its bound. This derivation assumes independent
   * instantaneous wells, one shared gas budget and concave smooth responses.
   */
  private final class LiftSearch {
    private final double budget;
    private final double[][] knots = new double[wells.size()][];
    private final int[] low = new int[wells.size()];
    private final int[] high = new int[wells.size()];
    private final List<Integer> smooth = new ArrayList<>();
    private double[] best = new double[wells.size()];
    private double bestOil;
    private boolean complete = true;
    private int nodes;

    LiftSearch(double budget) {
      this.budget = budget;
      for (int i = 0; i < wells.size(); i++) {
        GasLiftPerformanceCurve curve = wells.get(i).curve;
        bestOil += curve.oilRateAt(0.0);
        knots[i] = curve.allocationKnots();
        if (knots[i].length == 0) {
          smooth.add(i);
        } else {
          high[i] = knots[i].length - 1;
        }
      }
    }

    private double slope(int i, int a, int b) {
      GasLiftPerformanceCurve curve = wells.get(i).curve;
      double[] x = knots[i];
      return (curve.oilRateAt(x[b]) - curve.oilRateAt(x[a])) / (x[b] - x[a]);
    }

    private void appendHull(int i, List<Edge> edges) {
      int[] hull = new int[high[i] - low[i] + 1];
      int count = 0;
      for (int k = low[i]; k <= high[i]; k++) {
        // Remove points below a chord. Retain collinear knots to avoid unnecessary branching on ties.
        while (count >= 2 && slope(i, hull[count - 2], hull[count - 1]) < slope(i, hull[count - 1], k)) {
          count--;
        }
        hull[count++] = k;
      }
      for (int k = 1; k < count; k++) {
        double price = slope(i, hull[k - 1], hull[k]);
        if (price <= 0.0) {
          break;
        }
        edges.add(new Edge(i, hull[k - 1], hull[k], price));
      }
    }

    private double demand(double price) {
      double total = 0.0;
      for (int i : smooth) {
        total += wells.get(i).curve.smoothDemand(price);
      }
      return total;
    }

    private void allocateSmooth(double[] rates, double available) {
      if (smooth.isEmpty() || available <= 0.0) {
        return;
      }
      double lower = 0.0;
      double upper = 0.0;
      if (demand(0.0) > available) {
        upper = 1.0;
        while (demand(upper) > available) {
          upper *= 2.0;
        }
        for (int iteration = 0; iteration < 80; iteration++) {
          double mid = 0.5 * (lower + upper);
          if (demand(mid) > available) {
            lower = mid;
          } else {
            upper = mid;
          }
        }
      }
      for (int i : smooth) {
        rates[i] = wells.get(i).curve.smoothDemand(upper);
      }
    }

    void solve(int depth) {
      // Worst-case nonconcave allocation is combinatorial. Bound work and expose any truncation to callers.
      if (++nodes > 4096 || depth > 64) {
        complete = false;
        return;
      }
      double[] rates = new double[wells.size()];
      double remaining = budget;
      List<Edge> edges = new ArrayList<>();
      for (int i = 0; i < wells.size(); i++) {
        if (knots[i].length != 0) {
          rates[i] = knots[i][low[i]];
          remaining -= rates[i];
          if (remaining < 0.0) {
            return;
          }
          appendHull(i, edges);
        }
      }
      edges.sort((a, b) -> Double.compare(b.slope, a.slope));
      Edge split = null;
      double gap = 0.0;
      for (Edge edge : edges) {
        int i = edge.well;
        double room = remaining - demand(edge.slope);
        if (room <= 0.0) {
          break;
        }
        double width = knots[i][edge.right] - knots[i][edge.left];
        if (room < width) {
          rates[i] += room;
          remaining -= room;
          if (edge.right > edge.left + 1) {
            GasLiftPerformanceCurve curve = wells.get(i).curve;
            gap = curve.oilRateAt(knots[i][edge.left]) + edge.slope * room - curve.oilRateAt(rates[i]);
            split = edge;
          }
          break;
        }
        rates[i] = knots[i][edge.right];
        remaining -= width;
      }
      allocateSmooth(rates, remaining);
      double oil = 0.0;
      for (int i = 0; i < rates.length; i++) {
        oil += wells.get(i).curve.oilRateAt(rates[i]);
      }
      if (oil > bestOil) {
        bestOil = oil;
        best = rates;
      }
      if (split != null && oil + gap > bestOil) {
        int i = split.well;
        int left = low[i];
        int right = high[i];
        int middle = split.left + (split.right - split.left) / 2;
        high[i] = middle;
        solve(depth + 1);
        high[i] = right;
        low[i] = middle;
        solve(depth + 1);
        low[i] = left;
      }
    }
  }
}
