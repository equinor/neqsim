package neqsim.process.equipment.network;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.reservoir.InflowPerformance;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.WellstreamRecombiner;

/**
 * Wells that commingle in one flowline, solved the way a GAP-style steady-state network is: each well is an inflow
 * relationship, a tubing, a fixed-pressure-drop tree choke and a jumper, the wells share a flowline and riser with a
 * fixed-pressure-drop topside choke, and the discharge pressure is fixed.
 *
 * <p>
 * The group offers what a production network calibrated to plant data needs:
 * </p>
 * <ul>
 * <li>a per-well active flag, so a shut-in well is masked out of the solve;</li>
 * <li>a fixed choke pressure drop on every well tree and at the flowline topside, applied as a measured pressure drop
 * rather than computed from a valve model;</li>
 * <li>a multi-segment profile (length, elevation, diameter, roughness) for jumpers and the shared flowline;</li>
 * <li>friction and holdup multipliers on the Beggs and Brill pipes for tuning against measured pressures;</li>
 * <li>an operating-branch choice for a well whose lift curve is non-monotonic: either the stable high-rate
 * intersection, or the intersection nearest a reference rate.</li>
 * </ul>
 * <p>
 * Pressures are in bara and liquid rates in Sm3/day (oil plus water at standard conditions). Pipes are isothermal at
 * the temperature given for the well or the flowline. A well whose lift curve does not reach the manifold pressure is
 * dead and gets zero rate. Each pipe pass is a Beggs and Brill calculation on the recombined wellstream, so a solve is
 * limited by the number of pipe runs; the manifold search uses a bracketed secant method.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class FlowlineWellGroup implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Smallest rate in Sm3/day counted as a producing well. */
  private static final double MIN_PRODUCING_RATE = 0.5;

  /**
   * Group operating-point outcome.
   *
   * @author NeqSim
   * @version 1.0
   */
  public enum Status {
    CONVERGED, MARGINAL, NO_OPERATING_POINT, NOT_CONVERGED, ALL_DEAD
  }

  /** Group name. */
  private final String name;
  /** Wells in the group, in insertion order. */
  private final List<Well> wells = new ArrayList<Well>();
  /** Shared flowline and riser segments, inlet first. */
  private final List<PipeSegment> flowline = new ArrayList<PipeSegment>();
  /** Friction multiplier of the shared flowline. */
  private double flowlineFrictionMultiplier = 1.0;
  /** Holdup multiplier of the shared flowline. */
  private double flowlineHoldupMultiplier = 1.0;
  /** Flowline temperature in K. */
  private double flowlineTemperature = 335.0;
  /** Fixed pressure drop of the topside choke in bar. */
  private double topsideChokePressureDrop = 0.0;

  /** How the operating point of a well on its lift curve is chosen when the curve has several intersections. */
  public enum OperatingBranch {
    /** The stable intersection found first when scanning upwards in rate from a low rate. */
    STABLE_HIGH_RATE,
    /** The intersection nearest the reference rate of the well; needs {@link Well#setReferenceRate(double)}. */
    NEAREST_REFERENCE_RATE
  }

  /**
   * One straight pipe segment with elevation change.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class PipeSegment implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double length;
    private final double elevation;
    private final double diameter;
    private final double roughness;

    /**
     * Create a segment.
     *
     * @param length length in m, positive
     * @param elevation elevation gain in m from inlet to outlet, negative for a downward segment
     * @param diameter inner diameter in m, positive
     * @param roughness pipe wall roughness in m, zero or greater
     * @throws IllegalArgumentException if the length or diameter is not positive or the roughness is negative
     */
    public PipeSegment(double length, double elevation, double diameter, double roughness) {
      if (!(length > 0.0) || !(diameter > 0.0) || roughness < 0.0) {
        throw new IllegalArgumentException("segment needs positive length and diameter and non-negative roughness");
      }
      this.length = length;
      this.elevation = elevation;
      this.diameter = diameter;
      this.roughness = roughness;
    }

    /**
     * Get the length.
     *
     * @return length in m
     */
    public double getLength() {
      return length;
    }

    /**
     * Get the elevation gain.
     *
     * @return elevation gain in m
     */
    public double getElevation() {
      return elevation;
    }

    /**
     * Get the inner diameter.
     *
     * @return diameter in m
     */
    public double getDiameter() {
      return diameter;
    }

    /**
     * Get the wall roughness.
     *
     * @return roughness in m
     */
    public double getRoughness() {
      return roughness;
    }
  }

  /**
   * Pressures and rate of one well at the solved operating point.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class WellResult implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double rate;
    private final double flowingBottomHolePressure;
    private final double wellheadPressure;
    private final double treeOutletPressure;
    private final double manifoldPressure;

    /**
     * Create a well result.
     *
     * @param rate liquid rate in Sm3/day
     * @param flowingBottomHolePressure sandface flowing pressure in bara, NaN when dead
     * @param wellheadPressure pressure before the tree choke in bara, NaN when dead
     * @param treeOutletPressure pressure after the tree choke in bara, NaN when dead
     * @param manifoldPressure pressure at the flowline inlet in bara, NaN when dead
     */
    WellResult(double rate, double flowingBottomHolePressure, double wellheadPressure, double treeOutletPressure,
        double manifoldPressure) {
      this.rate = rate;
      this.flowingBottomHolePressure = flowingBottomHolePressure;
      this.wellheadPressure = wellheadPressure;
      this.treeOutletPressure = treeOutletPressure;
      this.manifoldPressure = manifoldPressure;
    }

    /**
     * Get the liquid rate.
     *
     * @return oil plus water rate in Sm3/day, zero for a masked or dead well
     */
    public double getRate() {
      return rate;
    }

    /**
     * Get the flowing bottom-hole pressure.
     *
     * @return pressure in bara, NaN for a masked or dead well
     */
    public double getFlowingBottomHolePressure() {
      return flowingBottomHolePressure;
    }

    /**
     * Get the wellhead pressure upstream of the tree choke.
     *
     * @return pressure in bara, NaN for a masked or dead well
     */
    public double getWellheadPressure() {
      return wellheadPressure;
    }

    /**
     * Get the pressure downstream of the tree choke.
     *
     * @return pressure in bara, NaN for a masked or dead well
     */
    public double getTreeOutletPressure() {
      return treeOutletPressure;
    }

    /**
     * Get the pressure at the flowline inlet after the jumper.
     *
     * @return pressure in bara, NaN for a masked or dead well
     */
    public double getManifoldPressure() {
      return manifoldPressure;
    }
  }

  /**
   * Solution of the group for one discharge pressure.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final Map<String, WellResult> wellResults;
    private final double manifoldPressure;
    private final double flowlineOutletPressure;
    private final double dischargePressure;
    private final boolean converged;
    private final boolean allDead;
    private final boolean marginal;
    private final double flowlineMolarRate;

    /**
     * Create a group result.
     *
     * @param wellResults per-well results by well name
     * @param manifoldPressure flowline inlet pressure in bara
     * @param flowlineOutletPressure flowline outlet pressure before the topside choke in bara
     * @param dischargePressure pressure after the topside choke in bara
     * @param converged whether the manifold pressure balance was met
     * @param allDead whether no well produces
     * @param flowlineMolarRate combined formation and fixed injection rate in mol/s
     * @param marginal whether the point is a marginal maximum of the pressure balance
     */
    Result(Map<String, WellResult> wellResults, double manifoldPressure, double flowlineOutletPressure,
        double dischargePressure, boolean converged, boolean allDead, boolean marginal, double flowlineMolarRate) {
      this.wellResults = Collections.unmodifiableMap(wellResults);
      this.manifoldPressure = manifoldPressure;
      this.flowlineOutletPressure = flowlineOutletPressure;
      this.dischargePressure = dischargePressure;
      this.converged = converged;
      this.allDead = allDead;
      this.marginal = marginal;
      this.flowlineMolarRate = flowlineMolarRate;
    }

    /**
     * Classify the solve independently of the legacy pressure tolerance flag.
     *
     * @return operating-point status
     */
    public Status getStatus() {
      if (allDead) {
        return Status.ALL_DEAD;
      }
      if (Double.isNaN(manifoldPressure)) {
        return Status.NO_OPERATING_POINT;
      }
      if (marginal) {
        return Status.MARGINAL;
      }
      return converged ? Status.CONVERGED : Status.NOT_CONVERGED;
    }

    /**
     * Get the flowline feed including fixed lift gas.
     *
     * @return mol/s
     */
    public double getFlowlineMolarRate() {
      return flowlineMolarRate;
    }

    /**
     * Get the per-well results.
     *
     * @return unmodifiable map from well name to result, in insertion order
     */
    public Map<String, WellResult> getWellResults() {
      return wellResults;
    }

    /**
     * Get the result of one well.
     *
     * @param wellName well name
     * @return the result, or null when the name is unknown
     */
    public WellResult getWellResult(String wellName) {
      return wellResults.get(wellName);
    }

    /**
     * Get the flowline inlet pressure.
     *
     * @return pressure in bara, NaN when no well produces
     */
    public double getManifoldPressure() {
      return manifoldPressure;
    }

    /**
     * Get the flowline outlet pressure before the topside choke.
     *
     * @return pressure in bara, NaN when no well produces
     */
    public double getFlowlineOutletPressure() {
      return flowlineOutletPressure;
    }

    /**
     * Get the pressure after the topside choke, which equals the specified discharge pressure when converged.
     *
     * @return pressure in bara, NaN when no well produces
     */
    public double getDischargePressure() {
      return dischargePressure;
    }

    /**
     * Whether the manifold pressure balance was met.
     *
     * @return true when converged
     */
    public boolean isConverged() {
      return converged;
    }

    /**
     * Whether no well produces.
     *
     * @return true when every well is masked or dead
     */
    public boolean isAllDead() {
      return allDead;
    }

    /**
     * Whether the operating point is a marginal maximum of the pressure balance: the wells just fail to reach the
     * discharge pressure at the top of their lift curve, and the flowline is taken to operate at the best attainable
     * point.
     *
     * @return true when marginal
     */
    public boolean isMarginal() {
      return marginal;
    }

    /**
     * Total liquid rate of all wells.
     *
     * @return oil plus water rate in Sm3/day
     */
    public double getTotalLiquidRate() {
      double sum = 0.0;
      for (WellResult w : wellResults.values()) {
        sum += w.rate;
      }
      return sum;
    }
  }

  /**
   * One well: inflow, tubing, tree choke and jumper.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Well implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String wellName;
    private final WellstreamRecombiner.Wellstream stream;
    private final SystemInterface fluid;
    private final InflowPerformance inflow;
    private boolean active = true;
    private PipeSegment tubing = new PipeSegment(3450.0, 3000.0, 0.1, 3.0e-5);
    private double tubingFrictionMultiplier = 1.0;
    private double tubingHoldupMultiplier = 1.0;
    private double tubingTemperature = 355.0;
    private int tubingIncrements = 8;
    private double treeChokePressureDrop = 0.0;
    private final List<PipeSegment> jumper = new ArrayList<PipeSegment>();
    private double jumperTemperature = 340.0;
    private OperatingBranch branch = OperatingBranch.STABLE_HIGH_RATE;
    private double referenceRate = 0.0;
    private double rateHint = 0.0;
    private double liftMol;
    private double[] liftFractions;
    private double injectionDepth;

    /**
     * Create a well.
     *
     * @param wellName well name
     * @param stream recombined wellstream of the well
     * @param inflow inflow relationship on a stock-tank liquid basis; the well keeps its own copy
     */
    Well(String wellName, WellstreamRecombiner.Wellstream stream, InflowPerformance inflow) {
      this.wellName = wellName;
      this.stream = stream;
      this.fluid = stream.getFluid();
      this.inflow = inflow.copy();
    }

    /**
     * Supply metered gas to an active well. Set tubing first. Zero rate clears injection.
     *
     * @param sm3PerDay ideal standard gas rate at 15 degrees Celsius and 1.01325 bara
     * @param gas composition using a subset of the well components
     * @param depth measured distance from the wellhead in metres
     * @throws IllegalArgumentException for invalid rate, depth or composition
     */
    public void setFixedLiftGas(double sm3PerDay, SystemInterface gas, double depth) {
      if (!Double.isFinite(sm3PerDay) || sm3PerDay < 0 || !(depth > 0 && depth <= tubing.length)) {
        throw new IllegalArgumentException("need non-negative lift rate and measured depth within tubing");
      }
      if (sm3PerDay == 0) {
        liftMol = 0;
        return;
      }
      SystemInterface source = gas.clone();
      source.init(0);
      List<String> names = Arrays.asList(fluid.getComponentNames());
      double[] fractions = new double[names.size()];
      double sum = 0;
      for (int j = 0; j < source.getNumberOfComponents(); j++) {
        int index = names.indexOf(source.getComponent(j).getComponentName());
        double z = source.getComponent(j).getz();
        if (index < 0 || !(z >= 0)) {
          throw new IllegalArgumentException("invalid lift gas fraction or missing well component");
        }
        fractions[index] = z;
        sum += z;
      }
      if (Math.abs(sum - 1) > 1e-8) {
        throw new IllegalArgumentException("lift gas fractions must sum to one");
      }
      liftFractions = fractions;
      liftMol = sm3PerDay / 86400.0 * WellstreamRecombiner.MOL_PER_SM3_GAS;
      injectionDepth = depth;
      rateHint = 0;
    }

    /**
     * Accumulate formation and injection component flows above the injection point.
     *
     * @param moles destination component flows in mol/s
     * @param rate formation liquid rate in Sm3/day
     * @return combined rate for this well in mol/s
     */
    private double addFlows(double[] moles, double rate) {
      double mol = stream.molarFlowRate(rate);
      for (int j = 0; j < moles.length; j++) {
        moles[j] += mol * fluid.getComponent(j).getz() + (liftMol > 0 ? liftMol * liftFractions[j] : 0);
      }
      return mol + liftMol;
    }

    /**
     * Get the well name.
     *
     * @return the name
     */
    public String getName() {
      return wellName;
    }

    /**
     * Get the reservoir pressure of the well's inflow relationship.
     *
     * @return reservoir pressure in bara
     */
    public double getReservoirPressure() {
      return inflow.getReservoirPressure();
    }

    /**
     * Set the reservoir pressure of the well's inflow relationship.
     *
     * @param reservoirPressure reservoir pressure in bara, greater than zero
     * @throws IllegalArgumentException if the pressure is not positive
     */
    public void setReservoirPressure(double reservoirPressure) {
      inflow.setReservoirPressure(reservoirPressure);
    }

    /**
     * Reset the reservoir pressure so the inflow reproduces a measured flowing point, for example a downhole gauge
     * reading and the measured rate.
     *
     * @param bottomHolePressure measured bottom-hole flowing pressure in bara, greater than zero
     * @param liquidRate measured stock-tank liquid rate in Sm3/day
     * @return the new reservoir pressure in bara
     * @throws IllegalArgumentException if the flowing pressure is not positive or the rate cannot be delivered
     */
    public double calibrateReservoirPressure(double bottomHolePressure, double liquidRate) {
      return inflow.calibrateReservoirPressure(bottomHolePressure, liquidRate);
    }

    /**
     * Mask a well out of the solve or bring it back.
     *
     * @param active false to shut the well in
     */
    public void setActive(boolean active) {
      this.active = active;
    }

    /**
     * Whether the well takes part in the solve.
     *
     * @return true when active
     */
    public boolean isActive() {
      return active;
    }

    /**
     * Set the equivalent tubing from sandface to wellhead.
     *
     * @param measuredLength measured length in m, positive
     * @param trueVerticalDepth elevation gain from sandface to wellhead in m
     * @param diameter inner diameter in m, positive
     * @param roughness wall roughness in m
     */
    public void setTubing(double measuredLength, double trueVerticalDepth, double diameter, double roughness) {
      if (liftMol > 0 && measuredLength < injectionDepth) {
        throw new IllegalArgumentException("tubing must reach the lift gas injection depth");
      }
      this.tubing = new PipeSegment(measuredLength, trueVerticalDepth, diameter, roughness);
    }

    /**
     * Set tuning multipliers of the tubing pressure drop.
     *
     * @param frictionMultiplier friction multiplier, positive
     * @param holdupMultiplier holdup multiplier, positive
     */
    public void setTubingMultipliers(double frictionMultiplier, double holdupMultiplier) {
      if (!(frictionMultiplier > 0.0) || !(holdupMultiplier > 0.0)) {
        throw new IllegalArgumentException("multipliers must be positive");
      }
      this.tubingFrictionMultiplier = frictionMultiplier;
      this.tubingHoldupMultiplier = holdupMultiplier;
    }

    /**
     * Set the isothermal tubing temperature.
     *
     * @param temperatureK temperature in K
     */
    public void setTubingTemperature(double temperatureK) {
      this.tubingTemperature = temperatureK;
    }

    /**
     * Set the fixed pressure drop over the tree choke, for example the measured drop.
     *
     * @param pressureDropBar pressure drop in bar, zero or greater
     */
    public void setTreeChokePressureDrop(double pressureDropBar) {
      if (pressureDropBar < 0.0) {
        throw new IllegalArgumentException("pressure drop must not be negative");
      }
      this.treeChokePressureDrop = pressureDropBar;
    }

    /**
     * Get the fixed tree choke pressure drop.
     *
     * @return pressure drop in bar
     */
    public double getTreeChokePressureDrop() {
      return treeChokePressureDrop;
    }

    /**
     * Set the jumper between tree and flowline inlet as a multi-segment profile.
     *
     * @param segments jumper segments, tree side first; empty for no jumper
     * @param temperatureK isothermal jumper temperature in K
     */
    public void setJumper(List<PipeSegment> segments, double temperatureK) {
      this.jumper.clear();
      this.jumper.addAll(segments);
      this.jumperTemperature = temperatureK;
    }

    /**
     * Choose how the operating point is picked on a non-monotonic lift curve.
     *
     * @param branch branch rule
     * @param referenceRate reference liquid rate in Sm3/day for {@link OperatingBranch#NEAREST_REFERENCE_RATE}, for
     * example the measured rate; ignored for the stable branch
     */
    public void setOperatingBranch(OperatingBranch branch, double referenceRate) {
      this.branch = branch;
      this.referenceRate = referenceRate;
    }

    /**
     * Set the reference rate and select the nearest-intersection branch rule.
     *
     * @param referenceRate reference liquid rate in Sm3/day
     */
    public void setReferenceRate(double referenceRate) {
      setOperatingBranch(OperatingBranch.NEAREST_REFERENCE_RATE, referenceRate);
    }

    /**
     * Highest rate considered, the rate at 2 bara flowing pressure.
     *
     * @return rate in Sm3/day
     */
    double maxRate() {
      return inflow.rate(2.0);
    }
  }

  /**
   * Create a well group.
   *
   * @param name group name
   */
  public FlowlineWellGroup(String name) {
    this.name = name;
  }

  /**
   * Get the group name.
   *
   * @return the name
   */
  public String getName() {
    return name;
  }

  /**
   * Add a well.
   *
   * @param wellName unique well name
   * @param stream recombined wellstream of the well; all wells of a group must share the component list
   * @param inflow inflow relationship on a stock-tank liquid basis
   * @return the new well, for further configuration
   * @throws IllegalArgumentException if the name is taken or the component list differs from the first well
   */
  public Well addWell(String wellName, WellstreamRecombiner.Wellstream stream, InflowPerformance inflow) {
    for (Well w : wells) {
      if (w.wellName.equals(wellName)) {
        throw new IllegalArgumentException("duplicate well name " + wellName);
      }
    }
    Well w = new Well(wellName, stream, inflow);
    if (!wells.isEmpty() && !Arrays.equals(wells.get(0).fluid.getComponentNames(), w.fluid.getComponentNames())) {
      throw new IllegalArgumentException("all wells of a group must use the same component list");
    }
    wells.add(w);
    return w;
  }

  /**
   * Get a well by name.
   *
   * @param wellName well name
   * @return the well, or null when unknown
   */
  public Well getWell(String wellName) {
    for (Well w : wells) {
      if (w.wellName.equals(wellName)) {
        return w;
      }
    }
    return null;
  }

  /**
   * Set the shared flowline and riser profile.
   *
   * @param segments segments from the manifold to the topside choke; at least one
   * @param temperatureK isothermal temperature in K
   * @param frictionMultiplier friction multiplier, positive
   * @param holdupMultiplier holdup multiplier, positive
   * @throws IllegalArgumentException if there is no segment or a multiplier is not positive
   */
  public void setFlowline(List<PipeSegment> segments, double temperatureK, double frictionMultiplier,
      double holdupMultiplier) {
    if (segments.isEmpty() || !(frictionMultiplier > 0.0) || !(holdupMultiplier > 0.0)) {
      throw new IllegalArgumentException("flowline needs a segment and positive multipliers");
    }
    flowline.clear();
    flowline.addAll(segments);
    flowlineTemperature = temperatureK;
    flowlineFrictionMultiplier = frictionMultiplier;
    flowlineHoldupMultiplier = holdupMultiplier;
  }

  /**
   * Set the fixed pressure drop of the topside choke.
   *
   * @param pressureDropBar pressure drop in bar, zero or greater
   */
  public void setTopsideChokePressureDrop(double pressureDropBar) {
    if (pressureDropBar < 0.0) {
      throw new IllegalArgumentException("pressure drop must not be negative");
    }
    this.topsideChokePressureDrop = pressureDropBar;
  }

  /**
   * Solve the operating point of the active wells for a fixed discharge pressure.
   *
   * @param dischargePressureBara pressure after the topside choke in bara
   * @return the solution; wells that are masked or dead have zero rate
   * @throws IllegalStateException if no flowline profile has been set
   */
  public Result solve(double dischargePressureBara) {
    if (flowline.isEmpty()) {
      throw new IllegalStateException("set a flowline profile before solving");
    }
    List<Well> active = new ArrayList<Well>();
    double maxReservoirPressure = 0.0;
    for (Well w : wells) {
      if (w.active) {
        active.add(w);
        maxReservoirPressure = Math.max(maxReservoirPressure, w.inflow.getReservoirPressure());
      }
    }
    double pLo = dischargePressureBara + topsideChokePressureDrop + 0.05;
    double pHi = maxReservoirPressure + 1.0;
    if (!Double.isFinite(dischargePressureBara) || dischargePressureBara <= 0) {
      throw new IllegalArgumentException("discharge pressure must be finite and positive");
    }
    if (active.isEmpty() || pLo >= maxReservoirPressure) {
      return buildResult(active, null, false);
    }

    Evaluation lo = evaluate(active, pLo, dischargePressureBara);
    if (lo.molarRate == 0) {
      return buildResult(active, lo, false);
    }
    Evaluation best = lo;
    boolean marginal = false;
    if (lo.balance < 0.0) {
      List<Evaluation> scan = new ArrayList<Evaluation>();
      scan.add(lo);
      double step = 2.0;
      double p = pLo;
      Evaluation below = lo;
      Evaluation hi = null;
      while (hi == null) {
        p = Math.min(p + step, pHi);
        Evaluation e = evaluate(active, p, dischargePressureBara);
        // Shut-in is not a positive pressure balance. Search up to the last flowing pressure.
        if (e.molarRate == 0 && p - below.pressure > 0.01) {
          pHi = p;
          p = below.pressure;
          step = (pHi - p) / 2;
          continue;
        }
        scan.add(e);
        if (e.balance >= 0.0 || p >= pHi || e.molarRate == 0) {
          hi = e;
        } else {
          below = e;
        }
        step *= 1.25;
      }
      lo = below;
      best = hi;
      Evaluation marginalPoint = findMarginalMaximum(active, scan, dischargePressureBara);
      if (marginalPoint != null) {
        best = marginalPoint;
        marginal = true;
      } else if (hi.balance < 0.0 || hi.molarRate == 0) {
        return buildResult(active, null, false);
      } else {
        int side = 0;
        for (int it = 0; it < 12 && Math.abs(best.balance) >= 0.1; it++) {
          double denom = hi.balance - lo.balance;
          double p2 = Math.abs(denom) > 1.0e-12 ? hi.pressure - hi.balance * (hi.pressure - lo.pressure) / denom
              : 0.5 * (lo.pressure + hi.pressure);
          p2 = Math.min(Math.max(p2, lo.pressure + 1.0e-3), hi.pressure - 1.0e-3);
          Evaluation e = evaluate(active, p2, dischargePressureBara);
          best = e;
          if (e.balance < 0.0) {
            lo = e;
            if (side == -1) {
              hi = new Evaluation(hi.pressure, hi.balance * 0.5, hi.rates, hi.outlet, hi.molarRate);
            }
            side = -1;
          } else {
            hi = e;
            if (side == 1) {
              lo = new Evaluation(lo.pressure, lo.balance * 0.5, lo.rates, lo.outlet, lo.molarRate);
            }
            side = 1;
          }
        }
      }
    }
    return buildResult(active, best, marginal);
  }

  /**
   * Look for a marginal operating point: a local maximum of the pressure balance that stays just below zero.
   *
   * <p>
   * A well sitting at the top of its lift curve gives a balance that touches zero without crossing it, so the plain
   * root search finds no solution. A local maximum within 3 bar below zero is refined by golden-section search and is
   * accepted when it reaches within 0.4 bar of zero.
   * </p>
   *
   * @param active active wells
   * @param scan evaluations scanned upwards in manifold pressure, lowest pressure first
   * @param discharge discharge pressure in bara
   * @return the marginal point, or null when there is none
   */
  private Evaluation findMarginalMaximum(List<Well> active, List<Evaluation> scan, double discharge) {
    for (int i = 1; i < scan.size() - 1; i++) {
      Evaluation c = scan.get(i);
      if (c.balance > -3.0 && c.balance < 0.0 && c.balance >= scan.get(i - 1).balance
          && c.balance >= scan.get(i + 1).balance) {
        double a = scan.get(i - 1).pressure;
        double b = scan.get(i + 1).pressure;
        Evaluation best = c;
        for (int k = 0; k < 7; k++) {
          double c1 = a + 0.382 * (b - a);
          double c2 = a + 0.618 * (b - a);
          Evaluation e1 = evaluate(active, c1, discharge);
          Evaluation e2 = evaluate(active, c2, discharge);
          if (e1.balance > best.balance) {
            best = e1;
          }
          if (e2.balance > best.balance) {
            best = e2;
          }
          if (e1.balance >= e2.balance) {
            b = c2;
          } else {
            a = c1;
          }
        }
        if (best.balance > -0.4) {
          return best;
        }
      }
    }
    return null;
  }

  /** Manifold pressure trial with the resulting rates and pressure balance. */
  private static final class Evaluation {
    final double pressure;
    final double balance;
    final double[] rates;
    final double outlet;
    final double molarRate;

    Evaluation(double pressure, double balance, double[] rates, double outlet, double molarRate) {
      this.pressure = pressure;
      this.balance = balance;
      this.rates = rates;
      this.outlet = outlet;
      this.molarRate = molarRate;
    }
  }

  /**
   * Evaluate the pressure balance at one manifold pressure.
   *
   * @param active active wells
   * @param manifoldPressure manifold pressure in bara
   * @param discharge discharge pressure in bara
   * @return the evaluation; balance is flowline outlet less topside choke drop less discharge pressure
   */
  private Evaluation evaluate(List<Well> active, double manifoldPressure, double discharge) {
    double[] rates = new double[active.size()];
    double[] moles = new double[active.get(0).fluid.getNumberOfComponents()];
    double total = 0;
    for (int i = 0; i < active.size(); i++) {
      rates[i] = solveWellRate(active.get(i), manifoldPressure);
      if (rates[i] <= MIN_PRODUCING_RATE) {
        rates[i] = 0;
      }
      total += active.get(i).addFlows(moles, rates[i]);
    }
    if (total == 0) {
      return new Evaluation(manifoldPressure, Double.NEGATIVE_INFINITY, rates, Double.NaN, 0);
    }
    SystemInterface mix = active.get(0).fluid.clone();
    mix.setMolarComposition(moles);
    mix.init(0);
    double outlet = runFlowline(mix, total, manifoldPressure);
    double balance = Double.isNaN(outlet) ? -(Math.abs(manifoldPressure - 2.0) + 1.0)
        : outlet - topsideChokePressureDrop - discharge;
    return new Evaluation(manifoldPressure, balance, rates, outlet, total);
  }

  /**
   * Build the result from a solved manifold pressure.
   *
   * @param active active wells
   * @param point evaluated point or null if no operating point exists
   * @param marginal whether the point is a marginal maximum of the pressure balance
   * @return the result
   */
  private Result buildResult(List<Well> active, Evaluation point, boolean marginal) {
    Map<String, WellResult> map = new LinkedHashMap<String, WellResult>();
    for (Well w : wells) {
      map.put(w.wellName, new WellResult(0.0, Double.NaN, Double.NaN, Double.NaN, Double.NaN));
    }
    if (point == null || point.molarRate == 0) {
      return new Result(map, Double.NaN, Double.NaN, Double.NaN, false, active.isEmpty() || point != null, false, 0);
    }
    boolean producing = false;
    for (int i = 0; i < active.size(); i++) {
      if (point.rates[i] > MIN_PRODUCING_RATE) {
        producing = true;
        double[] p = wellSide(active.get(i), point.rates[i]);
        map.put(active.get(i).wellName, new WellResult(point.rates[i], p[0], p[1], p[2], p[3]));
      }
    }
    return new Result(map, point.pressure, point.outlet, point.outlet - topsideChokePressureDrop,
        producing && Math.abs(point.balance) < 1.0, !producing, marginal, point.molarRate);
  }

  /**
   * Run the shared flowline for the commingled stream of the producing wells.
   *
   * @param mix commingled fluid
   * @param total molar rate in mol/s
   * @param inletPressure flowline inlet pressure in bara
   * @return flowline outlet pressure in bara, NaN when the march fails
   */
  private double runFlowline(SystemInterface mix, double total, double inletPressure) {
    double p = inletPressure;
    for (PipeSegment s : flowline) {
      int increments = s.length > 10000.0 ? 12 : (s.length > 300.0 ? 8 : 4);
      p = runPipe(mix, total, flowlineTemperature, p, s, flowlineFrictionMultiplier, flowlineHoldupMultiplier,
          increments);
      if (Double.isNaN(p)) {
        return Double.NaN;
      }
    }
    return p;
  }

  /**
   * Pressures of a well at a given rate: sandface, wellhead, after the tree choke, after the jumper.
   *
   * @param w well
   * @param rate liquid rate in Sm3/day
   * @return array of the four pressures in bara, NaN where the march fails
   */
  private double[] wellSide(Well w, double rate) {
    double[] out = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};
    double pwf = w.inflow.bottomHolePressure(rate);
    out[0] = pwf;
    if (!(pwf >= 2.0)) {
      return out;
    }
    double mol = w.stream.molarFlowRate(rate);
    SystemInterface fluid = w.fluid;
    PipeSegment upper = w.tubing;
    double inlet = pwf;
    if (w.liftMol > 0) {
      double fraction = w.injectionDepth / w.tubing.length;
      if (fraction < 1) {
        PipeSegment lower = new PipeSegment(w.tubing.length - w.injectionDepth, w.tubing.elevation * (1 - fraction),
            w.tubing.diameter, w.tubing.roughness);
        inlet = runPipe(fluid, mol, w.tubingTemperature, pwf, lower, w.tubingFrictionMultiplier,
            w.tubingHoldupMultiplier, w.tubingIncrements);
        upper = new PipeSegment(w.injectionDepth, w.tubing.elevation * fraction, w.tubing.diameter, w.tubing.roughness);
      }
      double[] moles = new double[fluid.getNumberOfComponents()];
      mol = w.addFlows(moles, rate);
      fluid = fluid.clone();
      fluid.setMolarComposition(moles);
      fluid.init(0);
    }
    double whp = runPipe(fluid, mol, w.tubingTemperature, inlet, upper, w.tubingFrictionMultiplier,
        w.tubingHoldupMultiplier, w.tubingIncrements);
    out[1] = whp;
    if (Double.isNaN(whp)) {
      return out;
    }
    double p = whp - w.treeChokePressureDrop;
    out[2] = p;
    for (PipeSegment s : w.jumper) {
      if (!(p > 2.0)) {
        p = Double.NaN;
        break;
      }
      p = runPipe(fluid, mol, w.jumperTemperature, p, s, 1.0, 1.0, 4);
    }
    out[3] = Double.isNaN(p) ? Double.NaN : p;
    return out;
  }

  /**
   * Pressure margin at the manifold: well delivery pressure less the target.
   *
   * @param w well
   * @param rate liquid rate in Sm3/day
   * @param target manifold pressure in bara
   * @return margin in bar, a large negative value when the march fails
   */
  private double margin(Well w, double rate, double target) {
    double v = wellSide(w, rate)[3];
    return Double.isNaN(v) ? -1.0e3 : v - target;
  }

  /**
   * Operating rate of a well for a manifold pressure.
   *
   * @param w well
   * @param target manifold pressure in bara
   * @return liquid rate in Sm3/day, zero when the well cannot deliver at that pressure
   */
  private double solveWellRate(Well w, double target) {
    double qMax = w.maxRate();
    if (!(qMax > 1.0)) {
      return 0.0;
    }
    double q;
    if (w.branch == OperatingBranch.NEAREST_REFERENCE_RATE && w.referenceRate > 0.0) {
      q = nearestRoot(w, target, qMax);
    } else {
      q = highRateRoot(w, target, qMax);
    }
    w.rateHint = q;
    return q;
  }

  /**
   * Root nearest the reference rate: outward search in factor 1.2 steps, then regula falsi.
   *
   * @param w well
   * @param target manifold pressure in bara
   * @param qMax highest rate in Sm3/day
   * @return rate in Sm3/day, zero when no intersection exists
   */
  private double nearestRoot(Well w, double target, double qMax) {
    double q0 = Math.min(Math.max(w.referenceRate, 2.0), qMax);
    double f0 = margin(w, q0, target);
    if (Math.abs(f0) < 0.05) {
      return q0;
    }
    double[] up = {q0, f0};
    double[] dn = {q0, f0};
    double[] bracket = null;
    for (int k = 1; k < 16; k++) {
      double qu = Math.min(q0 * Math.pow(1.2, k), qMax);
      double qd = Math.max(q0 / Math.pow(1.2, k), 1.0);
      Double fu = qu > up[0] ? Double.valueOf(margin(w, qu, target)) : null;
      Double fd = qd < dn[0] ? Double.valueOf(margin(w, qd, target)) : null;
      if (fu != null) {
        if ((fu > 0.0) != (up[1] > 0.0)) {
          bracket = new double[] {up[0], up[1], qu, fu};
          break;
        }
        up = new double[] {qu, fu};
      }
      if (fd != null) {
        if ((fd > 0.0) != (dn[1] > 0.0)) {
          bracket = new double[] {qd, fd, dn[0], dn[1]};
          break;
        }
        dn = new double[] {qd, fd};
      }
      if (fu == null && fd == null) {
        break;
      }
    }
    if (bracket == null) {
      boolean reachesMax = up[1] > 0.0 && up[0] >= qMax * 0.999;
      return f0 < 0.0 && up[1] < 0.0 && dn[1] < 0.0 ? 0.0 : (reachesMax ? qMax : 0.0);
    }
    return refine(w, target, bracket[0], bracket[1], bracket[2], bracket[3], 14);
  }

  /**
   * Stable root found when scanning upwards in rate from a low rate; the previous solution is used as a first guess.
   *
   * @param w well
   * @param target manifold pressure in bara
   * @param qMax highest rate in Sm3/day
   * @return rate in Sm3/day, the highest rate when the well is not limited by the manifold, zero when dead
   */
  private double highRateRoot(Well w, double target, double qMax) {
    double[] bracket = null;
    if (w.rateHint > 0.0) {
      double a = Math.max(w.rateHint / 1.4, 1.0);
      double b = Math.min(w.rateHint * 1.4, qMax);
      double fa = margin(w, a, target);
      double fb = margin(w, b, target);
      if (fa > 0.0 && fb < 0.0) {
        bracket = new double[] {a, fa, b, fb};
      }
    }
    if (bracket == null) {
      double q = 2.0;
      double prevQ = Double.NaN;
      double prevF = Double.NaN;
      while (q <= qMax * 1.0001) {
        double f = margin(w, q, target);
        if (!Double.isNaN(prevF) && prevF > 0.0 && f <= 0.0) {
          bracket = new double[] {prevQ, prevF, q, f};
          break;
        }
        prevQ = q;
        prevF = f;
        q *= 1.7;
      }
      if (bracket == null) {
        return !Double.isNaN(prevF) && prevF > 0.0 ? qMax : 0.0;
      }
    }
    return refine(w, target, bracket[0], bracket[1], bracket[2], bracket[3], 14);
  }

  /**
   * Illinois regula falsi on the margin between two rates of opposite sign.
   *
   * @param w well
   * @param target manifold pressure in bara
   * @param qa first rate
   * @param fa margin at the first rate
   * @param qb second rate
   * @param fb margin at the second rate
   * @param maxIterations iteration limit
   * @return rate at the root
   */
  private double refine(Well w, double target, double qa, double fa, double qb, double fb, int maxIterations) {
    double a = qa;
    double b = qb;
    double ya = fa;
    double yb = fb;
    double mid = a;
    int side = 0;
    for (int i = 0; i < maxIterations; i++) {
      double span = Math.abs(b - a);
      mid = Math.abs(yb - ya) > 1.0e-12 ? b - yb * (b - a) / (yb - ya) : 0.5 * (a + b);
      mid = Math.min(Math.max(mid, Math.min(a, b) + 1.0e-6 * span), Math.max(a, b) - 1.0e-6 * span);
      double fm = margin(w, mid, target);
      if (Math.abs(fm) < 0.05) {
        break;
      }
      if ((fm > 0.0) == (ya > 0.0)) {
        a = mid;
        ya = fm;
        if (side == 1) {
          yb *= 0.5;
        }
        side = 1;
      } else {
        b = mid;
        yb = fm;
        if (side == -1) {
          ya *= 0.5;
        }
        side = -1;
      }
    }
    return mid;
  }

  /**
   * One isothermal Beggs and Brill pass.
   *
   * @param fluid fluid at any condition, cloned
   * @param molarFlow molar flow in mol/s
   * @param temperatureK temperature in K
   * @param inletPressure inlet pressure in bara
   * @param segment pipe segment
   * @param frictionMultiplier friction multiplier
   * @param holdupMultiplier holdup multiplier, not applied when 1
   * @param increments number of calculation increments
   * @return outlet pressure in bara, NaN when the inlet is below 1.5 bara, the flow is not positive or the march fails
   */
  private static double runPipe(SystemInterface fluid, double molarFlow, double temperatureK, double inletPressure,
      PipeSegment segment, double frictionMultiplier, double holdupMultiplier, int increments) {
    if (!(inletPressure > 1.5) || !(molarFlow > 0.0)) {
      return Double.NaN;
    }
    SystemInterface fl = fluid.clone();
    fl.setTemperature(temperatureK, "K");
    fl.setPressure(inletPressure, "bara");
    fl.setTotalFlowRate(molarFlow, "mol/sec");
    try {
      Stream in = new Stream("in", fl);
      in.run();
      PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", in);
      pipe.setLength(segment.length);
      pipe.setElevation(segment.elevation);
      pipe.setDiameter(segment.diameter);
      pipe.setPipeWallRoughness(segment.roughness);
      pipe.setNumberOfIncrements(increments);
      pipe.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.ISOTHERMAL);
      pipe.setFrictionMultiplier(frictionMultiplier);
      if (holdupMultiplier != 1.0) {
        pipe.setHoldupMultiplier(holdupMultiplier);
      }
      pipe.run();
      double out = pipe.getOutletStream().getPressure("bara");
      return out > 1.0 ? out : Double.NaN;
    } catch (RuntimeException ex) {
      return Double.NaN;
    }
  }
}
