package neqsim.process.util.optimizer;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Rates a sized plant: how much gas, oil, water or injection it can handle, and what limits each of them.
 *
 * <p>
 * Each service has a flow and the equipment that carries it. All feeds are scaled together until the first enabled
 * capacity constraint of that equipment reaches 100 %. The flow at that point is the capacity of the service. The
 * services share their process solutions, so a rating of several services costs little more than a rating of one.
 * Repeat the rating over a pressure or another setting with {@link #rate(DoubleConsumer, double[])}.
 * </p>
 *
 * <p>
 * The composition of the feeds is constant. If the gas-oil ratio or water cut changes, set the new feeds and rate the
 * plant again. A rating of a service ignores the limits of equipment outside the service, but the whole plant must
 * solve.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see ProcessModelThroughputOptimizer
 */
public class PlantCapacityRating {
  private static final Logger logger = LogManager.getLogger(PlantCapacityRating.class);
  private static final String FLOW_UNIT = "kg/hr";
  /** Largest number of process solutions to narrow one limit. */
  private static final int MAXIMUM_REFINEMENTS = 15;
  /** Largest step in feed scale before a limit is bracketed. */
  private static final double SCALE_STEP = 1.5;
  /** Step in feed scale when a higher feed is needed to clear a minimum-flow limit. */
  private static final double UPWARD_STEP = 1.2;
  /** Smallest step in feed scale before a limit is bracketed. */
  private static final double MINIMUM_SCALE_STEP = 1.05;

  private final ProcessSystem plant;
  private final List<StreamInterface> feeds = new ArrayList<StreamInterface>();
  private final Map<String, Service> services = new LinkedHashMap<String, Service>();
  private double minimumScale = 0.1;
  private double maximumScale = 3.0;
  private double tolerance = 1.0e-3;

  /** Reason why a rating ended. */
  public enum Status {
    /** A constraint is at 100 % within the tolerance. */
    LIMITED,
    /** No constraint reached 100 % up to the largest feed scale. The capacity is a lower bound. */
    ABOVE_RANGE,
    /** A constraint is above 100 % at every feed scale tried, so there is no capacity to report. */
    NO_CAPACITY,
    /** The process did not solve, or utilization jumped across 100 %. The capacity is a lower bound. */
    NOT_RESOLVED
  }

  /** A flow and the equipment that limits it. */
  private static class Service {
    private final DoubleSupplier flow;
    private final List<ProcessEquipmentInterface> equipment;

    /**
     * Creates a service.
     *
     * @param flow flow to report
     * @param equipment equipment that can limit the flow
     */
    Service(DoubleSupplier flow, List<ProcessEquipmentInterface> equipment) {
      this.flow = flow;
      this.equipment = equipment;
    }
  }

  /** Flow and highest utilization of one service in one process solution. */
  private static class Reading {
    private double flow = Double.NaN;
    private double utilization = Double.NaN;
    private String equipment = "";
    private String constraint = "";
  }

  /** Capacity of one service. */
  public static class Capacity implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double flow;
    private final double feedScale;
    private final double utilization;
    private final String equipment;
    private final String constraint;
    private final Status status;

    /**
     * Creates a capacity.
     *
     * @param reading reading at the rated point, or null without a feasible point
     * @param limit reading that names the limit, or null
     * @param feedScale feed scale of the rated point
     * @param status reason why the rating ended
     */
    Capacity(Reading reading, Reading limit, double feedScale, Status status) {
      this.flow = reading == null ? Double.NaN : reading.flow;
      this.utilization = reading == null ? Double.NaN : reading.utilization;
      this.feedScale = reading == null ? Double.NaN : feedScale;
      this.equipment = limit == null ? "" : limit.equipment;
      this.constraint = limit == null ? "" : limit.constraint;
      this.status = status;
    }

    /**
     * Gets the capacity.
     *
     * @return flow of the service in its own unit, NaN with status {@link Status#NO_CAPACITY}
     */
    public double getFlow() {
      return flow;
    }

    /**
     * Gets the feed scale at the capacity.
     *
     * @return feed flow divided by the feed flow at the start of the rating
     */
    public double getFeedScale() {
      return feedScale;
    }

    /**
     * Gets the highest utilization of the service at the capacity.
     *
     * @return utilization as a fraction
     */
    public double getUtilization() {
      return utilization;
    }

    /**
     * Gets the equipment with the highest utilization.
     *
     * @return equipment name, empty if no constraint was found
     */
    public String getLimitingEquipment() {
      return equipment;
    }

    /**
     * Gets the constraint with the highest utilization.
     *
     * @return constraint name, empty if no constraint was found
     */
    public String getLimitingConstraint() {
      return constraint;
    }

    /**
     * Gets the reason why the rating ended.
     *
     * @return status
     */
    public Status getStatus() {
      return status;
    }
  }

  /**
   * Creates a rating of a sized plant.
   *
   * @param plant process with sized equipment and enabled capacity constraints
   * @throws IllegalArgumentException if the plant is missing
   */
  public PlantCapacityRating(ProcessSystem plant) {
    if (plant == null) {
      throw new IllegalArgumentException("A process is required");
    }
    this.plant = plant;
  }

  /**
   * Adds a feed. All feeds are scaled by the same factor.
   *
   * @param feed feed stream of the plant
   * @return this rating
   * @throws IllegalArgumentException if the feed is missing or already added
   */
  public PlantCapacityRating addFeed(StreamInterface feed) {
    if (feed == null || feeds.contains(feed)) {
      throw new IllegalArgumentException("Require a feed that is not already added");
    }
    feeds.add(feed);
    return this;
  }

  /**
   * Adds a service to rate.
   *
   * @param name service name, for example "gas"
   * @param flow flow to report, read after each process solution
   * @param equipmentNames equipment that can limit the service; every unit of the plant if left out
   * @return this rating
   * @throws IllegalArgumentException if the name is used, the flow is missing or a unit is not in the plant
   */
  public PlantCapacityRating addService(String name, DoubleSupplier flow, String... equipmentNames) {
    if (name == null || services.containsKey(name) || flow == null) {
      throw new IllegalArgumentException("Require a new service name and a flow");
    }
    List<ProcessEquipmentInterface> equipment = new ArrayList<ProcessEquipmentInterface>();
    if (equipmentNames == null || equipmentNames.length == 0) {
      equipment.addAll(plant.getUnitOperations());
    } else {
      for (String equipmentName : equipmentNames) {
        ProcessEquipmentInterface unit = plant.getUnit(equipmentName);
        if (unit == null) {
          throw new IllegalArgumentException("No unit " + equipmentName + " in the plant");
        }
        equipment.add(unit);
      }
    }
    services.put(name, new Service(flow, equipment));
    return this;
  }

  /**
   * Sets the range of the feed scale.
   *
   * @param minimum smallest feed scale, above 0 and at most 1 (default 0.1)
   * @param maximum largest feed scale, at least 1 (default 3)
   * @return this rating
   * @throws IllegalArgumentException if the range is invalid
   */
  public PlantCapacityRating setScaleRange(double minimum, double maximum) {
    if (!(minimum > 0.0 && minimum <= 1.0) || !(maximum >= 1.0) || Double.isInfinite(maximum)) {
      throw new IllegalArgumentException("Require 0 < minimum <= 1 <= maximum");
    }
    this.minimumScale = minimum;
    this.maximumScale = maximum;
    return this;
  }

  /**
   * Sets the tolerance on utilization.
   *
   * @param tolerance accepted distance below 100 %, as a fraction (default 0.001)
   * @return this rating
   * @throws IllegalArgumentException if the tolerance is not between 0 and 1
   */
  public PlantCapacityRating setTolerance(double tolerance) {
    if (!(tolerance > 0.0 && tolerance < 1.0)) {
      throw new IllegalArgumentException("Tolerance must be between 0 and 1");
    }
    this.tolerance = tolerance;
    return this;
  }

  /**
   * Rates every service at the current settings. The feeds are restored and the plant is solved again afterwards.
   *
   * @return capacity of each service by name, in the order they were added
   * @throws IllegalStateException if no feed or service is added, or a feed has no flow
   */
  public Map<String, Capacity> rate() {
    if (feeds.isEmpty() || services.isEmpty()) {
      throw new IllegalStateException("Add at least one feed and one service");
    }
    double[] baseFlows = new double[feeds.size()];
    for (int i = 0; i < baseFlows.length; i++) {
      baseFlows[i] = feeds.get(i).getFlowRate(FLOW_UNIT);
      if (!(baseFlows[i] > 0.0)) {
        throw new IllegalStateException("Feed " + feeds.get(i).getName() + " has no flow");
      }
    }
    TreeMap<Double, Map<String, Reading>> solutions = new TreeMap<Double, Map<String, Reading>>();
    Map<String, Capacity> capacities = new LinkedHashMap<String, Capacity>();
    try {
      for (String name : services.keySet()) {
        capacities.put(name, rateService(name, baseFlows, solutions));
      }
    } finally {
      setFeeds(baseFlows, 1.0);
      plant.run();
    }
    return Collections.unmodifiableMap(capacities);
  }

  /**
   * Rates every service at several settings, for example separator pressures.
   *
   * <p>
   * The last setting stays in the plant, because the original value is not known here. The flows of one service over
   * the settings can be passed to {@code SupplyCapacityBalance.PressureCapacityCurve}.
   * </p>
   *
   * @param setting sets the value in the plant; the plant is solved afterwards
   * @param values values to rate
   * @return one map of capacities for each value
   * @throws IllegalArgumentException if the setting or the values are missing
   */
  public List<Map<String, Capacity>> rate(DoubleConsumer setting, double[] values) {
    if (setting == null || values == null || values.length == 0) {
      throw new IllegalArgumentException("Require a setting and at least one value");
    }
    List<Map<String, Capacity>> ratings = new ArrayList<Map<String, Capacity>>();
    for (double value : values) {
      setting.accept(value);
      ratings.add(rate());
    }
    return ratings;
  }

  /**
   * Finds the feed scale where the first constraint of a service reaches its limit.
   *
   * @param name service name
   * @param baseFlows feed flows at scale 1 in kg/hr
   * @param solutions readings by feed scale, shared between the services
   * @return capacity of the service
   */
  private Capacity rateService(String name, double[] baseFlows, TreeMap<Double, Map<String, Reading>> solutions) {
    double low = feasibleScale(name, baseFlows, solutions);
    if (Double.isNaN(low)) {
      Reading reading = solutions.get(1.0).get(name);
      return new Capacity(null, reading, 1.0,
          Double.isNaN(reading.utilization) ? Status.NOT_RESOLVED : Status.NO_CAPACITY);
    }
    double high = Double.NaN;
    while (Double.isNaN(high) && low < maximumScale) {
      Double known = solutions.higherKey(low);
      double scale = known != null ? known : Math.min(maximumScale, nextScale(low, solutions.get(low).get(name)));
      if (withinLimit(solve(scale, baseFlows, solutions).get(name))) {
        low = scale;
      } else {
        high = scale;
      }
    }
    if (Double.isNaN(high)) {
      Reading reading = solutions.get(low).get(name);
      return new Capacity(reading, reading, low, Status.ABOVE_RANGE);
    }
    return refine(name, low, high, baseFlows, solutions);
  }

  /**
   * Finds a feed scale within the limits of a service: the present feed, then lower feeds, then higher feeds. A higher
   * feed helps when a compressor is below its surge margin.
   *
   * @param name service name
   * @param baseFlows feed flows at scale 1 in kg/hr
   * @param solutions readings by feed scale
   * @return feed scale, or NaN if none was found
   */
  private double feasibleScale(String name, double[] baseFlows, TreeMap<Double, Map<String, Reading>> solutions) {
    double scale = 1.0;
    while (!withinLimit(solve(scale, baseFlows, solutions).get(name))) {
      if (scale <= minimumScale) {
        scale = 1.0;
        while (scale < maximumScale) {
          scale = Math.min(maximumScale, scale * UPWARD_STEP);
          if (withinLimit(solve(scale, baseFlows, solutions).get(name))) {
            return scale;
          }
        }
        return Double.NaN;
      }
      scale = Math.max(minimumScale, scale / SCALE_STEP);
    }
    return scale;
  }

  /**
   * Narrows an interval with a feasible lower end and an infeasible upper end.
   *
   * @param name service name
   * @param start feasible feed scale
   * @param end infeasible feed scale
   * @param baseFlows feed flows at scale 1 in kg/hr
   * @param solutions readings by feed scale
   * @return capacity at the feasible end
   */
  private Capacity refine(String name, double start, double end, double[] baseFlows,
      TreeMap<Double, Map<String, Reading>> solutions) {
    double low = start;
    double high = end;
    int stalled = 0;
    // Aim just inside the limit so that the accepted point is feasible.
    double target = 1.0 - 0.5 * tolerance;
    for (int i = 0; i < MAXIMUM_REFINEMENTS && high - low > 1.0e-6 * high; i++) {
      Reading lower = solutions.get(low).get(name);
      Reading upper = solutions.get(high).get(name);
      if (lower.utilization >= 1.0 - tolerance) {
        break;
      }
      double trial = 0.5 * (low + high);
      if (stalled < 2 && !Double.isNaN(upper.utilization)) {
        double interpolated = low
            + (high - low) * (target - lower.utilization) / (upper.utilization - lower.utilization);
        if (interpolated > low && interpolated < high) {
          trial = interpolated;
        }
      }
      double width = high - low;
      if (withinLimit(solve(trial, baseFlows, solutions).get(name))) {
        low = trial;
      } else {
        high = trial;
      }
      stalled = high - low > 0.5 * width ? stalled + 1 : 0;
    }
    Reading reading = solutions.get(low).get(name);
    boolean resolved = reading.utilization >= 1.0 - tolerance;
    return new Capacity(reading, resolved ? reading : solutions.get(high).get(name), low,
        resolved ? Status.LIMITED : Status.NOT_RESOLVED);
  }

  /**
   * Estimates the feed scale at the limit from proportional utilization, with a limited step.
   *
   * @param scale feasible feed scale
   * @param reading reading at that scale
   * @return larger feed scale to try
   */
  private static double nextScale(double scale, Reading reading) {
    double proportional = reading.utilization > 0.0 ? 1.02 / reading.utilization : SCALE_STEP;
    return scale * Math.max(MINIMUM_SCALE_STEP, Math.min(SCALE_STEP, proportional));
  }

  /**
   * Checks that a process solution is valid and within the limits of a service.
   *
   * @param reading reading of the service
   * @return true if every constraint is at most 100 %
   */
  private static boolean withinLimit(Reading reading) {
    return reading.utilization <= 1.0;
  }

  /**
   * Sets all feeds.
   *
   * @param baseFlows feed flows at scale 1 in kg/hr
   * @param scale feed scale
   */
  private void setFeeds(double[] baseFlows, double scale) {
    for (int i = 0; i < baseFlows.length; i++) {
      feeds.get(i).setFlowRate(baseFlows[i] * scale, FLOW_UNIT);
    }
  }

  /**
   * Solves the plant at a feed scale and reads all services, unless this was done before.
   *
   * @param scale feed scale
   * @param baseFlows feed flows at scale 1 in kg/hr
   * @param solutions readings by feed scale
   * @return readings by service name; utilization is NaN if the plant did not solve
   */
  private Map<String, Reading> solve(double scale, double[] baseFlows,
      TreeMap<Double, Map<String, Reading>> solutions) {
    Map<String, Reading> readings = solutions.get(scale);
    if (readings != null) {
      return readings;
    }
    boolean solved = false;
    try {
      setFeeds(baseFlows, scale);
      plant.run();
      solved = plant.solved();
      if (!solved) {
        logger.warn("Plant did not solve at feed scale {}", scale);
      }
    } catch (RuntimeException ex) {
      logger.warn("Plant did not run at feed scale {}: {}", scale, ex.toString());
    }
    readings = new LinkedHashMap<String, Reading>();
    for (Map.Entry<String, Service> entry : services.entrySet()) {
      readings.put(entry.getKey(), solved ? read(entry.getValue()) : new Reading());
    }
    solutions.put(scale, readings);
    return readings;
  }

  /**
   * Reads the flow and the highest utilization of a service.
   *
   * @param service service
   * @return reading; utilization is NaN if a constraint has no value
   */
  private static Reading read(Service service) {
    Reading reading = new Reading();
    reading.flow = service.flow.getAsDouble();
    reading.utilization = 0.0;
    for (ProcessEquipmentInterface unit : service.equipment) {
      if (unit instanceof ProcessEquipmentBaseClass
          && !((ProcessEquipmentBaseClass) unit).isCapacityAnalysisEnabled()) {
        continue;
      }
      for (CapacityConstraint constraint : unit.getCapacityConstraints().values()) {
        if (!constraint.isEnabled()) {
          continue;
        }
        double utilization = constraint.getUtilization();
        if (Double.isNaN(utilization) || utilization > reading.utilization) {
          reading.utilization = utilization;
          reading.equipment = unit.getName();
          reading.constraint = constraint.getName();
        }
        if (Double.isNaN(utilization)) {
          return reading;
        }
      }
    }
    return reading;
  }
}
