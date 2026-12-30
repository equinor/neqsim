package neqsim.process.util.optimizer;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.failure.EquipmentFailureMode;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Optimizer for finding optimal operating conditions during degraded operation.
 *
 * <p>
 * When equipment fails or operates at reduced capacity, this optimizer finds the best operating point for the remaining
 * plant to maximize production while respecting constraints.
 * </p>
 *
 * <h2>Key Capabilities</h2>
 * <ul>
 * <li>Find maximum throughput with failed equipment</li>
 * <li>Optimize setpoints for remaining equipment</li>
 * <li>Compare operating modes (run degraded vs. partial shutdown)</li>
 * <li>Generate recovery plan with recommended actions</li>
 * </ul>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>
 * {@code
 * DegradedOperationOptimizer optimizer = new DegradedOperationOptimizer(processSystem);
 * optimizer.setFeedStreamName("Well Feed");
 *
 * // Optimize with compressor down
 * DegradedOperationResult result = optimizer.optimizeWithEquipmentDown("HP Compressor");
 *
 * // Get recommended setpoints
 * Map<String, Double> setpoints = result.getOptimizedSetpoints();
 * }
 * </pre>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class DegradedOperationOptimizer implements Serializable {

  private static final long serialVersionUID = 1000L;

  /** Logger. */
  private static final Logger logger = LogManager.getLogger(DegradedOperationOptimizer.class);

  /** The process system to optimize. */
  private ProcessSystem processSystem;

  /** Name of the feed stream. */
  private String feedStreamName;

  /** Name of the product stream. */
  private String productStreamName;

  /** Optional minimum delivery pressure in bara. */
  private Double minimumProductPressureBara;

  /** Capacity of each remaining parallel train relative to its normal flow. */
  private double trainCapacityFactor = 1.0;

  /** Tolerance for optimization convergence. */
  private double tolerance = 0.01;

  /** Maximum optimization iterations. */
  private int maxIterations = 50;

  /** Minimum flow rate as fraction of baseline. */
  private double minFlowFraction = 0.1;

  /** Flow rate step size for search. */
  private double flowStepFraction = 0.1;

  /** Whether to optimize compressor speeds. */
  private boolean optimizeCompressorSpeeds = true;

  /** Whether to optimize temperatures. */
  private boolean optimizeTemperatures = false;

  /** Baseline production rate (cached). */
  private transient Double baselineProduction = null;

  /** Baseline power consumption (cached). */
  private transient Double baselinePower = null;

  /**
   * Operating mode options during degraded operation.
   */
  public enum OperatingMode {
    /** Normal operation - full capacity. */
    NORMAL,
    /** Reduced throughput to match constraints. */
    REDUCED_CAPACITY,
    /** Partial shutdown - some trains/sections offline. */
    PARTIAL_SHUTDOWN,
    /** Full shutdown of the plant. */
    FULL_SHUTDOWN,
    /** Bypass failed equipment and continue. */
    BYPASS_MODE,
    /** Switch to standby/spare equipment. */
    STANDBY_MODE
  }

  /**
   * Creates a degraded operation optimizer for the given process system.
   *
   * @param processSystem the process system to optimize
   */
  public DegradedOperationOptimizer(ProcessSystem processSystem) {
    this.processSystem = processSystem;
    autoDetectStreams();
  }

  /**
   * Creates optimizer with specified streams.
   *
   * @param processSystem the process system
   * @param feedStreamName name of the feed stream
   * @param productStreamName name of the product stream
   */
  public DegradedOperationOptimizer(ProcessSystem processSystem, String feedStreamName, String productStreamName) {
    this.processSystem = processSystem;
    this.feedStreamName = feedStreamName;
    this.productStreamName = productStreamName;
  }

  private void autoDetectStreams() {
    List<ProcessEquipmentInterface> units = processSystem.getUnitOperations();
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof StreamInterface) {
        if (feedStreamName == null) {
          feedStreamName = unit.getName();
        }
        productStreamName = unit.getName();
      }
    }
  }

  // Configuration methods

  /**
   * Sets the feed stream name.
   *
   * @param name the feed stream name
   * @return this optimizer for chaining
   */
  public DegradedOperationOptimizer setFeedStreamName(String name) {
    this.feedStreamName = name;
    return this;
  }

  /**
   * Sets the product stream name.
   *
   * @param name the product stream name
   * @return this optimizer for chaining
   */
  public DegradedOperationOptimizer setProductStreamName(String name) {
    this.productStreamName = name;
    clearCache();
    return this;
  }

  /**
   * Sets the minimum delivery pressure for counting production in each degraded operating point.
   *
   * @param pressure minimum product pressure
   * @param unit pressure unit, for example bara or kPa
   * @return this optimizer for chaining
   * @throws IllegalArgumentException for an invalid absolute pressure
   */
  public DegradedOperationOptimizer setMinimumProductPressure(double pressure, String unit) {
    minimumProductPressureBara = ProductionImpactAnalyzer.minimumPressureBara(pressure, unit);
    clearCache();
    return this;
  }

  /**
   * States the capacity of each parallel train relative to its normal flow. It is used when another train fails.
   *
   * <p>
   * The default of 1 gives no credit for spare capacity: a train takes no more than in the normal case. Two trains that
   * can each take the full flow have a factor of 2.
   * </p>
   *
   * @param factor finite capacity factor of at least 1
   * @return this optimizer for chaining
   * @throws IllegalArgumentException for an invalid factor
   */
  public DegradedOperationOptimizer setTrainCapacityFactor(double factor) {
    trainCapacityFactor = ProductionImpactAnalyzer.validTrainCapacityFactor(factor);
    return this;
  }

  /**
   * Sets the optimization tolerance.
   *
   * @param tolerance the tolerance
   * @return this optimizer for chaining
   */
  public DegradedOperationOptimizer setTolerance(double tolerance) {
    this.tolerance = tolerance;
    return this;
  }

  /**
   * Clears the cached baseline values.
   */
  public void clearCache() {
    baselineProduction = null;
    baselinePower = null;
  }

  // Optimization methods

  /**
   * Optimizes operation with a single equipment down.
   *
   * @param equipmentName name of the failed equipment
   * @return optimization result with recommended setpoints
   */
  public DegradedOperationResult optimizeWithEquipmentDown(String equipmentName) {
    return optimizeWithEquipmentDown(equipmentName, EquipmentFailureMode.trip(equipmentName));
  }

  /**
   * Optimizes operation with a specific failure mode.
   *
   * @param equipmentName name of the failed equipment
   * @param failureMode the failure mode
   * @return optimization result
   */
  public DegradedOperationResult optimizeWithEquipmentDown(String equipmentName, EquipmentFailureMode failureMode) {
    long startTime = System.currentTimeMillis();

    DegradedOperationResult result = new DegradedOperationResult();
    result.setFailedEquipment(equipmentName);
    result.setFailureMode(failureMode);

    try {
      // Calculate baseline if not cached
      if (baselineProduction == null) {
        processSystem.run();
        baselineProduction = getProductionRate(processSystem);
        baselinePower = getTotalPower(processSystem);
      }
      result.setBaselineProduction(baselineProduction);
      result.setBaselinePower(baselinePower);

      // Create a copy for optimization
      ProcessSystem optimizedProcess = processSystem.copy();

      // Apply failure
      ParallelTrainLimit trains = new ParallelTrainLimit(optimizedProcess, trainCapacityFactor);
      FeedRateLimit limit = applyFailure(optimizedProcess, equipmentName, failureMode, trains);

      // Find optimal flow rate
      OptimizationPoint optimal = findOptimalFlowRate(optimizedProcess, limit, trains.isBlocked());

      result.setOptimalFlowRate(optimal.flowRate);
      result.setOptimalProduction(optimal.production);
      result.setOptimalPower(optimal.power);
      result.setOptimizedSetpoints(optimal.setpoints);
      result.setOperatingMode(determineOperatingMode(optimal, baselineProduction));

      // Calculate metrics
      result.calculateMetrics();
      checkConsequence(result, failureMode.isCompleteFailure(), trains);

    } catch (Exception e) {
      logger.error("Optimization failed for {}: {}", equipmentName, e.getMessage());
      result.setConverged(false);
      result.setNotes("Optimization failed: " + e.getMessage());
    }

    result.setComputeTimeMs(System.currentTimeMillis() - startTime);
    return result;
  }

  /**
   * Optimizes operation with multiple equipment failures.
   *
   * @param failedEquipment list of failed equipment names
   * @return optimization result
   */
  public DegradedOperationResult optimizeWithMultipleFailures(List<String> failedEquipment) {
    long startTime = System.currentTimeMillis();

    DegradedOperationResult result = new DegradedOperationResult();
    result.setFailedEquipment(String.join(", ", failedEquipment));

    try {
      // Calculate baseline
      if (baselineProduction == null) {
        processSystem.run();
        baselineProduction = getProductionRate(processSystem);
        baselinePower = getTotalPower(processSystem);
      }
      result.setBaselineProduction(baselineProduction);
      result.setBaselinePower(baselinePower);

      // Create copy and apply all failures
      ProcessSystem optimizedProcess = processSystem.copy();
      ParallelTrainLimit trains = new ParallelTrainLimit(optimizedProcess, trainCapacityFactor);
      for (String equipName : failedEquipment) {
        applyFailure(optimizedProcess, equipName, EquipmentFailureMode.trip(equipName), trains);
      }

      // Find optimal flow rate
      OptimizationPoint optimal = findOptimalFlowRate(optimizedProcess, trains.isActive() ? trains : null,
          trains.isBlocked());

      result.setOptimalFlowRate(optimal.flowRate);
      result.setOptimalProduction(optimal.production);
      result.setOptimalPower(optimal.power);
      result.setOptimizedSetpoints(optimal.setpoints);
      result.setOperatingMode(determineOperatingMode(optimal, baselineProduction));

      result.calculateMetrics();
      checkConsequence(result, !failedEquipment.isEmpty(), trains);

    } catch (Exception e) {
      logger.error("Multi-failure optimization failed: {}", e.getMessage());
      result.setNotes("Optimization failed: " + e.getMessage());
      result.setConverged(false);
    }

    result.setComputeTimeMs(System.currentTimeMillis() - startTime);
    return result;
  }

  /**
   * Finds the best operating mode for the given failure scenario.
   *
   * @param failedEquipment name of failed equipment
   * @return map of operating mode to expected production
   */
  public Map<OperatingMode, Double> evaluateOperatingModes(String failedEquipment) {
    Map<OperatingMode, Double> modes = new HashMap<OperatingMode, Double>();

    // Full shutdown always produces 0
    modes.put(OperatingMode.FULL_SHUTDOWN, 0.0);

    // Try reduced capacity
    DegradedOperationResult reduced = optimizeWithEquipmentDown(failedEquipment);
    modes.put(OperatingMode.REDUCED_CAPACITY, reduced.isConverged() ? reduced.getOptimalProduction() : 0.0);

    // Try bypass mode (if applicable)
    DegradedOperationResult bypass = optimizeWithEquipmentDown(failedEquipment, EquipmentFailureMode.bypassed());
    modes.put(OperatingMode.BYPASS_MODE, bypass.getOptimalProduction());

    return modes;
  }

  /**
   * Creates a recovery plan with recommended actions.
   *
   * @param failedEquipment name of failed equipment
   * @return recovery plan
   */
  public RecoveryPlan createRecoveryPlan(String failedEquipment) {
    RecoveryPlan plan = new RecoveryPlan(failedEquipment);

    // Get optimized operation
    DegradedOperationResult optimized = optimizeWithEquipmentDown(failedEquipment);

    if (!optimized.isConverged()) {
      plan.addAction(new RecoveryAction(RecoveryAction.Phase.IMMEDIATE, "Manual review: " + optimized.getNotes(), 0.0));
      return plan;
    }
    plan.addAction(new RecoveryAction(RecoveryAction.Phase.IMMEDIATE,
        "Set feed rate to " + String.format("%.0f", optimized.getOptimalFlowRate()) + " kg/hr", 0.0));

    // Add setpoint changes
    for (Map.Entry<String, Double> entry : optimized.getOptimizedSetpoints().entrySet()) {
      plan.addAction(new RecoveryAction(RecoveryAction.Phase.IMMEDIATE,
          "Adjust " + entry.getKey() + " to " + String.format("%.2f", entry.getValue()), 0.0));
    }

    // Add monitoring actions
    plan.addAction(
        new RecoveryAction(RecoveryAction.Phase.STABILIZATION, "Monitor process stability for 30 minutes", 0.5));

    // Add repair actions
    EquipmentFailureMode mode = EquipmentFailureMode.trip(failedEquipment);
    plan.addAction(new RecoveryAction(RecoveryAction.Phase.REPAIR,
        "Repair " + failedEquipment + " (estimated " + mode.getMttr() + " hours)", mode.getMttr()));

    // Add restoration actions
    plan.addAction(
        new RecoveryAction(RecoveryAction.Phase.RESTORATION, "Gradually increase feed rate to baseline", 1.0));

    plan.setExpectedProductionDuringRecovery(optimized.getOptimalProduction());
    plan.setEstimatedRecoveryTime(mode.getMttr() + 2.0); // Add buffer

    return plan;
  }

  // Private helper methods

  /**
   * Keep an unchanged nominal trip rate available for diagnosis without certifying it as saleable.
   *
   * @param result optimized rates
   * @param completeTrip whether any equipment was fully tripped
   * @param trains isolated parallel trains. No product passes a closed train, so unchanged flow is then a real result
   */
  private void checkConsequence(DegradedOperationResult result, boolean completeTrip, ParallelTrainLimit trains) {
    if (trains.isActive()) {
      result.setConverged(true);
      result.setNotes(trains.describe());
      return;
    }
    boolean unresolved = completeTrip && minimumProductPressureBara == null && ProductionImpactAnalyzer
        .productionIsUnchanged(result.getBaselineProduction(), result.getOptimalProduction());
    result.setConverged(!unresolved);
    if (unresolved) {
      result.setNotes("Unchanged nominal trip flow. Set a minimum product pressure to verify saleable production.");
    }
  }

  private FeedRateLimit applyFailure(ProcessSystem process, String equipmentName, EquipmentFailureMode mode,
      ParallelTrainLimit trains) {
    ProcessEquipmentInterface equipment = DegradedFlowLimit.failureTarget(process, equipmentName);
    FeedRateLimit limit = DegradedFlowLimit.forFailure(process, equipment, mode, trains);

    if (mode.isCompleteFailure()) {
      equipment.setSpecification("FAILED");

      if (equipment instanceof neqsim.process.equipment.ProcessEquipmentBaseClass) {
        ((neqsim.process.equipment.ProcessEquipmentBaseClass) equipment).isActive(false);
        ((neqsim.process.equipment.ProcessEquipmentBaseClass) equipment).setCapacityAnalysisEnabled(false);
      }

      // Equipment-specific handling
      if (equipment instanceof Compressor) {
        Compressor comp = (Compressor) equipment;
        comp.setOutletPressure(comp.getInletStream().getPressure());
      } else if (equipment instanceof Pump) {
        Pump pump = (Pump) equipment;
        pump.setOutletPressure(pump.getInletStream().getPressure());
      } else if (equipment instanceof Heater) {
        ((Heater) equipment).setOutletTemperature(((Heater) equipment).getInletStream().getTemperature());
      }
    }
    return limit;
  }

  private OptimizationPoint findOptimalFlowRate(ProcessSystem process, FeedRateLimit limit, boolean blocked) {
    OptimizationPoint best = new OptimizationPoint();
    best.flowRate = 0.0;
    best.production = 0.0;
    best.power = 0.0;
    if (blocked) {
      return best;
    }

    ProcessEquipmentInterface feedUnit = process.getUnit(feedStreamName);
    if (!(feedUnit instanceof StreamInterface)) {
      throw new IllegalArgumentException("Feed stream not found: " + feedStreamName);
    }
    StreamInterface feed = (StreamInterface) feedUnit;
    double baselineFlow = feed.getFlowRate("kg/hr");
    if (!Double.isFinite(baselineFlow) || baselineFlow <= 0.0) {
      throw new IllegalArgumentException("Expected a positive baseline feed flow");
    }
    double firstTrial = limit == null ? baselineFlow : limit.trialFeed(baselineFlow);

    boolean evaluated = false;
    // Search from high to low flow rates
    double[] flowFactors = {1.0, 0.9, 0.8, 0.7, 0.6, 0.5, 0.4, 0.3, 0.2, 0.1};

    for (double factor : flowFactors) {
      double testFlow = firstTrial * factor;
      feed.setFlowRate(testFlow, "kg/hr");

      try {
        process.run();
        if (limit != null && !limit.acceptsFlow()) {
          continue;
        }
        double production = getProductionRate(process);
        double power = getTotalPower(process);
        evaluated = true;

        if (production > best.production) {
          best.flowRate = testFlow;
          best.production = production;
          best.power = power;
          best.setpoints = captureSetpoints(process);
        }
      } catch (Exception e) {
        // This flow rate doesn't work, continue
        logger.debug("Flow rate {} failed: {}", testFlow, e.getMessage());
      }
    }

    if (!evaluated) {
      throw new IllegalStateException("No degraded operating point could be evaluated");
    }
    return best;
  }

  private Map<String, Double> captureSetpoints(ProcessSystem process) {
    Map<String, Double> setpoints = new HashMap<String, Double>();

    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof StreamInterface) {
        setpoints.put(unit.getName() + " flow (kg/hr)", ((StreamInterface) unit).getFlowRate("kg/hr"));
      } else if (unit instanceof Compressor) {
        Compressor comp = (Compressor) unit;
        setpoints.put(unit.getName() + " outlet pressure (bara)", comp.getOutletStream().getPressure("bara"));
      } else if (unit instanceof ThrottlingValve) {
        ThrottlingValve valve = (ThrottlingValve) unit;
        setpoints.put(unit.getName() + " outlet pressure (bara)", valve.getOutletStream().getPressure("bara"));
      }
    }

    return setpoints;
  }

  /**
   * Evaluate delivery pressure after every trial, including single and simultaneous failures.
   *
   * @param process baseline or trial process
   * @return saleable product flow in kg/h
   * @throws IllegalStateException for an unresolved pressure or an off-specification baseline
   */
  private double getProductionRate(ProcessSystem process) {
    ProcessEquipmentInterface unit = productStreamName == null ? null : process.getUnit(productStreamName);
    StreamInterface product = null;
    if (unit instanceof StreamInterface) {
      product = (StreamInterface) unit;
    } else if (unit instanceof neqsim.process.equipment.TwoPortInterface) {
      product = ((neqsim.process.equipment.TwoPortInterface) unit).getOutletStream();
    }
    if (minimumProductPressureBara != null) {
      double pressure = product == null ? Double.NaN : product.getPressure("bara");
      if (!Double.isFinite(pressure)) {
        throw new IllegalStateException("Cannot resolve product pressure");
      }
      if (pressure < minimumProductPressureBara) {
        if (process == processSystem) {
          throw new IllegalStateException("Baseline product is below the minimum delivery pressure");
        }
        return 0.0;
      }
    }
    return product == null ? 0.0 : product.getFlowRate("kg/hr");
  }

  private double getTotalPower(ProcessSystem process) {
    double totalPower = 0.0;
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof Compressor) {
        totalPower += ((Compressor) unit).getPower("kW");
      } else if (unit instanceof Pump) {
        totalPower += ((Pump) unit).getPower();
      }
    }
    return totalPower;
  }

  private OperatingMode determineOperatingMode(OptimizationPoint optimal, double baseline) {
    if (optimal.production <= 0) {
      return OperatingMode.FULL_SHUTDOWN;
    }
    double ratio = optimal.production / baseline;
    if (ratio > 0.95) {
      return OperatingMode.NORMAL;
    } else if (ratio > 0.5) {
      return OperatingMode.REDUCED_CAPACITY;
    } else if (ratio > 0.0) {
      return OperatingMode.PARTIAL_SHUTDOWN;
    }
    return OperatingMode.FULL_SHUTDOWN;
  }

  // Inner classes

  private static class OptimizationPoint {
    double flowRate;
    double production;
    double power;
    Map<String, Double> setpoints = new HashMap<String, Double>();
  }

  /**
   * Recovery action for the recovery plan.
   */
  public static class RecoveryAction implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Recovery phase. */
    public enum Phase {
      IMMEDIATE, STABILIZATION, REPAIR, RESTORATION
    }

    private final Phase phase;
    private final String description;
    private final double estimatedDuration; // hours

    /**
     * Creates a recovery action.
     *
     * @param phase the recovery phase
     * @param description action description
     * @param estimatedDuration duration in hours
     */
    public RecoveryAction(Phase phase, String description, double estimatedDuration) {
      this.phase = phase;
      this.description = description;
      this.estimatedDuration = estimatedDuration;
    }

    public Phase getPhase() {
      return phase;
    }

    public String getDescription() {
      return description;
    }

    public double getEstimatedDuration() {
      return estimatedDuration;
    }

    @Override
    public String toString() {
      return String.format("[%s] %s (%.1f hrs)", phase, description, estimatedDuration);
    }
  }

  /**
   * Recovery plan for restoring normal operation.
   */
  public static class RecoveryPlan implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String failedEquipment;
    private final List<RecoveryAction> actions = new ArrayList<RecoveryAction>();
    private double expectedProductionDuringRecovery;
    private double estimatedRecoveryTime;

    /**
     * Creates a recovery plan.
     *
     * @param failedEquipment the failed equipment name
     */
    public RecoveryPlan(String failedEquipment) {
      this.failedEquipment = failedEquipment;
    }

    public void addAction(RecoveryAction action) {
      actions.add(action);
    }

    public List<RecoveryAction> getActions() {
      return new ArrayList<RecoveryAction>(actions);
    }

    public String getFailedEquipment() {
      return failedEquipment;
    }

    public double getExpectedProductionDuringRecovery() {
      return expectedProductionDuringRecovery;
    }

    public void setExpectedProductionDuringRecovery(double production) {
      this.expectedProductionDuringRecovery = production;
    }

    public double getEstimatedRecoveryTime() {
      return estimatedRecoveryTime;
    }

    public void setEstimatedRecoveryTime(double hours) {
      this.estimatedRecoveryTime = hours;
    }

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder();
      sb.append("=== Recovery Plan for ").append(failedEquipment).append(" ===\n");
      sb.append(String.format("Expected Production: %.0f kg/hr%n", expectedProductionDuringRecovery));
      sb.append(String.format("Estimated Recovery Time: %.1f hours%n%n", estimatedRecoveryTime));
      sb.append("Actions:\n");
      for (RecoveryAction action : actions) {
        sb.append("  ").append(action).append("\n");
      }
      return sb.toString();
    }
  }
}
