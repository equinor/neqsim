package neqsim.process.util.optimizer;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.capacity.BottleneckResult;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.failure.EquipmentFailureMode;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.optimizer.ProductionImpactResult.RecommendedAction;
import neqsim.util.unit.PressureUnit;

/**
 * Analyzer for assessing production impact of equipment failures.
 *
 * <p>
 * This class provides comprehensive analysis of how equipment failures affect production rates and helps determine
 * optimal operating strategies during degraded conditions.
 * </p>
 *
 * <h2>Key Capabilities</h2>
 * <ul>
 * <li>Analyze impact of single equipment failure</li>
 * <li>Compare degraded operation vs. full plant shutdown</li>
 * <li>Find optimized operating point with failed equipment</li>
 * <li>Rank equipment by criticality</li>
 * <li>Identify bottleneck shifts</li>
 * </ul>
 *
 * <p>
 * A complete failure that leaves nominal product flow unchanged is reported as unresolved unless a configured product
 * specification proves whether the product remains saleable. This prevents an inactive unit or bypass-like model state
 * from being interpreted as a converged zero-loss result.
 * </p>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>
 * {@code
 * // Create analyzer
 * ProductionImpactAnalyzer analyzer = new ProductionImpactAnalyzer(processSystem);
 * analyzer.setFeedStreamName("Well Feed");
 * analyzer.setProductStreamName("Export Gas");
 * analyzer.setMinimumProductPressure(90.0, "bara");
 *
 * // Analyze compressor failure
 * ProductionImpactResult result = analyzer.analyzeFailureImpact("HP Compressor");
 * double productionLossPercent = result.getPercentLoss();
 * RecommendedAction recommendation = result.getRecommendedAction();
 *
 * // Get criticality ranking
 * List<ProductionImpactResult> ranking = analyzer.rankEquipmentByCriticality();
 * }
 * </pre>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class ProductionImpactAnalyzer implements Serializable {

  private static final long serialVersionUID = 1000L;

  /** Logger. */
  private static final Logger logger = LogManager.getLogger(ProductionImpactAnalyzer.class);

  /** The process system to analyze. */
  private ProcessSystem processSystem;

  /** Name of the feed stream for flow rate calculations. */
  private String feedStreamName;

  /** Name of the product/outlet stream for production measurement. */
  private String productStreamName;

  /** Product price for economic calculations ($/kg). */
  private double productPricePerKg = 0.0;

  /** Whether to include optimization of degraded operation. */
  private boolean optimizeDegradedOperation = true;

  /** Tolerance for flow rate optimization. */
  private double optimizationTolerance = 0.01;

  /** Relative tolerance used to identify unchanged production after a complete failure. */
  private static final double UNCHANGED_PRODUCTION_RELATIVE_TOLERANCE = 1.0e-9;

  /** Optional minimum saleable-product pressure in bara. */
  private Double minimumProductPressureBara = null;

  /** Capacity of each remaining parallel train relative to its normal flow. */
  private double trainCapacityFactor = 1.0;

  /** Maximum iterations for optimization. */
  private int maxOptimizationIterations = 50;

  /** Cache for baseline values. */
  private transient Double cachedBaselineProduction = null;
  private transient Double cachedBaselinePower = null;
  private transient String cachedBaselineBottleneck = null;
  private transient Double cachedBaselineBottleneckUtil = null;

  /**
   * Creates a production impact analyzer for the given process system.
   *
   * @param processSystem the process system to analyze
   */
  public ProductionImpactAnalyzer(ProcessSystem processSystem) {
    this.processSystem = processSystem;
    autoDetectStreams();
  }

  /**
   * Creates a production impact analyzer with specified streams.
   *
   * @param processSystem the process system
   * @param feedStreamName name of the feed stream
   * @param productStreamName name of the product stream
   */
  public ProductionImpactAnalyzer(ProcessSystem processSystem, String feedStreamName, String productStreamName) {
    this.processSystem = processSystem;
    this.feedStreamName = feedStreamName;
    this.productStreamName = productStreamName;
  }

  /**
   * Auto-detects feed and product streams from the process system.
   */
  private void autoDetectStreams() {
    List<ProcessEquipmentInterface> units = processSystem.getUnitOperations();

    // Find first and last stream-like equipment
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof StreamInterface) {
        if (feedStreamName == null) {
          feedStreamName = unit.getName();
        }
        productStreamName = unit.getName(); // Last stream becomes product
      }
    }

    logger.debug("Auto-detected feed stream: {}, product stream: {}", feedStreamName, productStreamName);
  }

  // Configuration methods

  /**
   * Sets the feed stream name.
   *
   * @param name the feed stream name
   * @return this analyzer for chaining
   */
  public ProductionImpactAnalyzer setFeedStreamName(String name) {
    this.feedStreamName = name;
    return this;
  }

  /**
   * Sets the product stream name.
   *
   * @param name the product stream name
   * @return this analyzer for chaining
   */
  public ProductionImpactAnalyzer setProductStreamName(String name) {
    this.productStreamName = name;
    clearCache();
    return this;
  }

  /**
   * Sets the minimum pressure for product flow to count as saleable production.
   *
   * <p>
   * When a failed case is below this pressure, its saleable production is reported as zero even if the process model
   * still carries the same nominal mass flow through an inactive or bypassed unit.
   * </p>
   *
   * @param pressure finite positive minimum product pressure
   * @param unit pressure unit supported by {@link PressureUnit}
   * @return this analyzer for chaining
   */
  public ProductionImpactAnalyzer setMinimumProductPressure(double pressure, String unit) {
    this.minimumProductPressureBara = minimumPressureBara(pressure, unit);
    clearCache();
    return this;
  }

  /**
   * Converts the delivery threshold shared by impact, optimization and risk calculations.
   *
   * @param pressure minimum product pressure
   * @param unit input pressure unit
   * @return absolute pressure in bar
   * @throws IllegalArgumentException for a non-positive or non-finite absolute pressure
   */
  public static double minimumPressureBara(double pressure, String unit) {
    double pressureBara = new PressureUnit(pressure, unit).getValue("bara");
    if (!Double.isFinite(pressureBara) || pressureBara <= 0.0) {
      throw new IllegalArgumentException("Minimum product pressure must be finite and positive");
    }
    return pressureBara;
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
   * @return this analyzer for chaining
   * @throws IllegalArgumentException for an invalid factor
   */
  public ProductionImpactAnalyzer setTrainCapacityFactor(double factor) {
    trainCapacityFactor = validTrainCapacityFactor(factor);
    return this;
  }

  /**
   * Checks the train capacity shared by impact, optimization and risk calculations.
   *
   * @param factor capacity of a train relative to its normal flow
   * @return the same factor
   * @throws IllegalArgumentException for a factor that is not finite or below 1
   */
  public static double validTrainCapacityFactor(double factor) {
    if (!Double.isFinite(factor) || factor < 1.0) {
      throw new IllegalArgumentException("Train capacity factor must be finite and at least 1, was " + factor);
    }
    return factor;
  }

  /**
   * Sets the product price for economic calculations.
   *
   * @param pricePerKg price per kg of product
   * @return this analyzer for chaining
   */
  public ProductionImpactAnalyzer setProductPricePerKg(double pricePerKg) {
    this.productPricePerKg = pricePerKg;
    return this;
  }

  /**
   * Sets whether to optimize degraded operation.
   *
   * @param optimize true to optimize
   * @return this analyzer for chaining
   */
  public ProductionImpactAnalyzer setOptimizeDegradedOperation(boolean optimize) {
    this.optimizeDegradedOperation = optimize;
    return this;
  }

  /**
   * Clears the baseline cache, forcing recalculation.
   */
  public void clearCache() {
    cachedBaselineProduction = null;
    cachedBaselinePower = null;
    cachedBaselineBottleneck = null;
    cachedBaselineBottleneckUtil = null;
  }

  // Analysis methods

  /**
   * Analyzes the production impact of failing a specific equipment.
   *
   * @param equipmentName name of the equipment to fail
   * @return production impact result
   */
  public ProductionImpactResult analyzeFailureImpact(String equipmentName) {
    return analyzeFailureImpact(equipmentName, EquipmentFailureMode.trip(equipmentName));
  }

  /**
   * Analyzes the production impact of a specific failure mode.
   *
   * @param equipmentName name of the equipment
   * @param failureMode the failure mode to simulate
   * @return production impact result
   */
  public ProductionImpactResult analyzeFailureImpact(String equipmentName, EquipmentFailureMode failureMode) {
    long startTime = System.currentTimeMillis();
    boolean failedProcessConverged = false;
    boolean consequenceResolved = true;

    ProductionImpactResult result = new ProductionImpactResult(equipmentName, failureMode);
    result.setProductPricePerKg(productPricePerKg);

    try {
      // Get the equipment
      ProcessEquipmentInterface equipment = processSystem.getUnit(equipmentName);
      if (equipment == null) {
        result.setAnalysisNotes("Equipment not found: " + equipmentName);
        result.setRecommendedAction(RecommendedAction.MANUAL_REVIEW);
        result.setConverged(false);
        return result;
      }

      result.setEquipmentType(equipment.getClass().getSimpleName());

      // Calculate baseline (normal operation)
      calculateBaseline(result);

      // Create a copy of the process for failure simulation
      ProcessSystem failedProcess = processSystem.copy();

      // Apply failure to the equipment
      ParallelTrainLimit trains = new ParallelTrainLimit(failedProcess, trainCapacityFactor);
      FeedRateLimit limit = applyFailure(failedProcess, equipmentName, failureMode, result, trains);
      if (trains.isBlocked()) {
        reportBlockedTrains(result, trains);
        result.setAnalysisComputeTime(System.currentTimeMillis() - startTime);
        return result;
      }
      if (limit != null) {
        reduceFeed(failedProcess, limit);
        appendAnalysisNote(result,
            trains.isActive() ? trains.describe() : "Capacity is relative to the baseline equipment inlet mass flow.");
      }

      // Run the failed process
      try {
        failedProcess.run();
        if (limit != null && !limit.acceptsFlow()) {
          throw new IllegalStateException("Degraded inlet capacity exceeded at the scaled feed rate");
        }
        failedProcessConverged = true;

        // Get production with failure
        double simulatedProductionWithFailure = getProductionRate(failedProcess);
        ProductSpecificationStatus productStatus = evaluateProductSpecification(failedProcess, result);
        double productionWithFailure = productStatus == ProductSpecificationStatus.OFF_SPECIFICATION ? 0.0
            : simulatedProductionWithFailure;
        result.setProductionWithFailure(productionWithFailure);
        result.setPowerWithFailure(getTotalPower(failedProcess));

        if (productStatus == ProductSpecificationStatus.UNRESOLVED) {
          consequenceResolved = false;
        } else if (!trains.isActive() && failureMode != null && failureMode.isCompleteFailure()
            && productStatus == ProductSpecificationStatus.NOT_CONFIGURED
            && productionIsUnchanged(result.getBaselineProductionRate(), simulatedProductionWithFailure)) {
          consequenceResolved = false;
          appendAnalysisNote(result,
              "Complete equipment trip left nominal product flow unchanged; saleable-throughput consequence is "
                  + "unresolved. Configure a product specification or topology-aware isolation/bypass model.");
        }

        // Find new bottleneck
        BottleneckResult newBottleneck = findBottleneck(failedProcess);
        if (newBottleneck != null && newBottleneck.hasBottleneck()) {
          result.setNewBottleneck(newBottleneck.getEquipmentName());
          result.setNewBottleneckUtilization(newBottleneck.getUtilization());
        }

      } catch (Exception e) {
        logger.warn("Failed process did not converge: {}", e.getMessage());
        result.setProductionWithFailure(0.0);
        result.setPowerWithFailure(0.0);
        result.setAnalysisNotes("Failed process did not converge: " + e.getMessage());
        failedProcessConverged = false;
      }

      // Optimize degraded operation if requested
      if (optimizeDegradedOperation && failedProcessConverged && consequenceResolved
          && result.getProductionWithFailure() > 0) {
        optimizeDegradedOperation(failedProcess, limit, result);
      }

      // Full shutdown comparison
      result.setFullShutdownProduction(0.0);

      // Calculate derived metrics
      result.calculateDerivedMetrics();

      // Set recovery time estimate
      if (failureMode != null) {
        result.setEstimatedRecoveryTime(failureMode.getMttr());
      }

      result.setConverged(failedProcessConverged && consequenceResolved);
      if (!consequenceResolved) {
        result.setRecommendedAction(RecommendedAction.MANUAL_REVIEW);
        result.setRecommendationReason(
            "Failure consequence is unresolved; unchanged nominal flow must not be counted as confirmed saleable output");
      }

    } catch (Exception e) {
      logger.error("Error analyzing failure impact for {}: {}", equipmentName, e.getMessage());
      result.setAnalysisNotes("Analysis error: " + e.getMessage());
      result.setRecommendedAction(RecommendedAction.MANUAL_REVIEW);
      result.setConverged(false);
    }

    result.setAnalysisComputeTime(System.currentTimeMillis() - startTime);
    return result;
  }

  /**
   * Reduces the feed of a failed case to the estimate of its limit.
   *
   * @param process failed process
   * @param limit throughput restriction
   */
  private void reduceFeed(ProcessSystem process, FeedRateLimit limit) {
    ProcessEquipmentInterface feedUnit = process.getUnit(feedStreamName);
    if (!(feedUnit instanceof StreamInterface)) {
      throw new IllegalArgumentException("Feed stream not found: " + feedStreamName);
    }
    StreamInterface feed = (StreamInterface) feedUnit;
    feed.setFlowRate(limit.trialFeed(feed.getFlowRate("kg/hr")), "kg/hr");
  }

  /**
   * Reports zero production when no parallel train is left. There is no operating point to simulate.
   *
   * @param result result with the baseline values
   * @param trains closed trains
   */
  private void reportBlockedTrains(ProductionImpactResult result, ParallelTrainLimit trains) {
    result.setProductionWithFailure(0.0);
    result.setPowerWithFailure(0.0);
    result.setFullShutdownProduction(0.0);
    result.calculateDerivedMetrics();
    if (result.getFailureMode() != null) {
      result.setEstimatedRecoveryTime(result.getFailureMode().getMttr());
    }
    appendAnalysisNote(result, trains.describe());
    result.setConverged(true);
  }

  /**
   * Calculates baseline (normal operation) values.
   *
   * @param result the result object to populate with baseline values
   */
  private void calculateBaseline(ProductionImpactResult result) {
    if (cachedBaselineProduction == null) {
      // Run baseline
      processSystem.run();
      validateBaselineProductSpecification(processSystem);
      cachedBaselineProduction = getProductionRate(processSystem);
      cachedBaselinePower = getTotalPower(processSystem);

      BottleneckResult bottleneck = findBottleneck(processSystem);
      if (bottleneck != null && bottleneck.hasBottleneck()) {
        cachedBaselineBottleneck = bottleneck.getEquipmentName();
        cachedBaselineBottleneckUtil = bottleneck.getUtilization();
      }
    }

    result.setBaselineProductionRate(cachedBaselineProduction);
    result.setBaselinePower(cachedBaselinePower);
    result.setOriginalBottleneck(cachedBaselineBottleneck);
    if (cachedBaselineBottleneckUtil != null) {
      result.setOriginalBottleneckUtilization(cachedBaselineBottleneckUtil);
    }
  }

  /**
   * Applies a failure mode to equipment in the process.
   *
   * @param process the process system containing the equipment
   * @param equipmentName the name of the equipment to fail
   * @param failureMode the failure mode to apply
   * @param result the result object to populate with failure details
   * @param trains parallel trains restricted in this case
   * @return the partial capacity constraint, or null for an unrestricted trial
   */
  private FeedRateLimit applyFailure(ProcessSystem process, String equipmentName, EquipmentFailureMode failureMode,
      ProductionImpactResult result, ParallelTrainLimit trains) {

    ProcessEquipmentInterface equipment = DegradedFlowLimit.failureTarget(process, equipmentName);
    FeedRateLimit limit = DegradedFlowLimit.forFailure(process, equipment, failureMode, trains);
    if (trains.isActive()) {
      result.setParallelTrainHeader(trains.getHeaderName());
    }

    // Mark equipment as inactive for complete failures
    if (failureMode.isCompleteFailure()) {
      equipment.setSpecification("FAILED");

      // For equipment that can be deactivated
      if (equipment instanceof neqsim.process.equipment.ProcessEquipmentBaseClass) {
        ((neqsim.process.equipment.ProcessEquipmentBaseClass) equipment).isActive(false);
      }

      // Disable capacity analysis to avoid including in bottleneck detection
      if (equipment instanceof neqsim.process.equipment.ProcessEquipmentBaseClass) {
        ((neqsim.process.equipment.ProcessEquipmentBaseClass) equipment).setCapacityAnalysisEnabled(false);
      }

      // For compressors, set to bypass mode (no pressure increase)
      if (equipment instanceof Compressor) {
        Compressor comp = (Compressor) equipment;
        comp.setOutletPressure(comp.getInletStream().getPressure());
      }

      // For pumps, similar bypass
      if (equipment instanceof Pump) {
        Pump pump = (Pump) equipment;
        pump.setOutletPressure(pump.getInletStream().getPressure());
      }

      // For heaters/coolers, set to no heat transfer
      if (equipment instanceof Heater) {
        ((Heater) equipment).setOutletTemperature(((Heater) equipment).getInletStream().getTemperature());
      }
      if (equipment instanceof Cooler) {
        ((Cooler) equipment).setOutletTemperature(((Cooler) equipment).getInletStream().getTemperature());
      }

      result.addAffectedEquipment(equipmentName);

    } else if (failureMode.getCapacityFactor() < 1.0) {
      result.addAffectedEquipment(equipmentName);
    }

    // Find downstream equipment that may be affected
    identifyAffectedEquipment(process, equipmentName, result);
    return limit;
  }

  /**
   * Identifies equipment affected by the failure.
   *
   * @param process the process system to analyze
   * @param failedEquipment the name of the failed equipment
   * @param result the result object to populate with affected equipment
   */
  private void identifyAffectedEquipment(ProcessSystem process, String failedEquipment, ProductionImpactResult result) {

    // Simple approach: mark all equipment downstream as potentially affected
    boolean foundFailed = false;
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit.getName().equals(failedEquipment)) {
        foundFailed = true;
        continue;
      }
      if (foundFailed) {
        result.addAffectedEquipment(unit.getName());
      }
    }
  }

  /**
   * Optimizes operation with failed equipment.
   *
   * @param failedProcess the process system with the failed equipment
   * @param limit optional inlet mass-rate constraint
   * @param result the production impact result to update with optimized values
   */
  private void optimizeDegradedOperation(ProcessSystem failedProcess, FeedRateLimit limit,
      ProductionImpactResult result) {

    try {
      // Find the feed stream
      ProcessEquipmentInterface feedUnit = failedProcess.getUnit(feedStreamName);
      if (!(feedUnit instanceof StreamInterface)) {
        return;
      }
      StreamInterface feed = (StreamInterface) feedUnit;

      // Get current flow rate
      double currentFlow = feed.getFlowRate("kg/hr");
      double optimalFlow = currentFlow;
      double maxProduction = result.getProductionWithFailure();

      // Simple optimization: try reducing flow in steps
      double[] flowFactors = {1.0, 0.9, 0.8, 0.7, 0.6, 0.5};

      for (double factor : flowFactors) {
        double testFlow = currentFlow * factor;
        feed.setFlowRate(testFlow, "kg/hr");

        try {
          failedProcess.run();
          if ((limit != null && !limit.acceptsFlow()) || !meetsDeliveryPressure(failedProcess)) {
            continue;
          }
          double production = getProductionRate(failedProcess);

          // Check if this is better (higher production or more stable)
          if (production > maxProduction * 0.99) {
            // Similar production but potentially more stable
            optimalFlow = testFlow;
            maxProduction = production;
          }
        } catch (Exception e) {
          // This flow rate doesn't work
          continue;
        }
      }

      result.setOptimizedProductionWithFailure(maxProduction);
      result.addOptimizedSetpoint(feedStreamName + " flow rate (kg/hr)", optimalFlow);

      // Reset to original and get power at optimal
      feed.setFlowRate(optimalFlow, "kg/hr");
      failedProcess.run();
      result.setPowerWithFailure(getTotalPower(failedProcess));

    } catch (Exception e) {
      logger.warn("Could not optimize degraded operation: {}", e.getMessage());
    }
  }

  /** Check optional delivery pressure without recording warnings for rejected trial points. */
  private boolean meetsDeliveryPressure(ProcessSystem process) {
    if (minimumProductPressureBara == null) {
      return true;
    }
    StreamInterface stream = getProductStream(process);
    double pressure = stream == null ? Double.NaN : stream.getPressure("bara");
    return Double.isFinite(pressure) && pressure >= minimumProductPressureBara;
  }

  /**
   * Gets the production rate from a process system.
   *
   * @param process the process system to get production rate from
   * @return the production rate in kg/hr, or 0.0 if unavailable
   */
  private double getProductionRate(ProcessSystem process) {
    StreamInterface productStream = getProductStream(process);
    return productStream == null ? 0.0 : productStream.getFlowRate("kg/hr");
  }

  /** Product-specification state for the simulated product stream. */
  private enum ProductSpecificationStatus {
    /** No product specification was configured. */
    NOT_CONFIGURED,
    /** Product stream satisfies the configured specification. */
    ON_SPECIFICATION,
    /** Product stream violates the configured specification. */
    OFF_SPECIFICATION,
    /** Product specification could not be evaluated. */
    UNRESOLVED
  }

  /**
   * Gets the configured product stream or the outlet of configured two-port equipment.
   *
   * @param process process containing the configured product
   * @return product stream, or null if it cannot be resolved
   */
  private StreamInterface getProductStream(ProcessSystem process) {
    if (productStreamName == null) {
      return null;
    }

    ProcessEquipmentInterface unit = process.getUnit(productStreamName);
    if (unit instanceof StreamInterface) {
      return (StreamInterface) unit;
    }
    if (unit instanceof neqsim.process.equipment.TwoPortInterface) {
      return ((neqsim.process.equipment.TwoPortInterface) unit).getOutletStream();
    }
    return null;
  }

  /**
   * Validates that the baseline product satisfies any configured minimum pressure.
   *
   * @param process baseline process
   */
  public void validateBaselineProductSpecification(ProcessSystem process) {
    if (minimumProductPressureBara == null) {
      return;
    }
    StreamInterface productStream = getProductStream(process);
    if (productStream == null) {
      throw new IllegalStateException("Configured product stream could not be resolved for pressure specification");
    }
    double pressureBara = productStream.getPressure("bara");
    if (!Double.isFinite(pressureBara) || pressureBara < minimumProductPressureBara) {
      throw new IllegalStateException(
          String.format("Baseline product pressure %.6g bara is below the configured minimum %.6g bara", pressureBara,
              minimumProductPressureBara));
    }
  }

  /**
   * Evaluates the failed product against the configured minimum pressure.
   *
   * @param process failed process
   * @param result result receiving diagnostic notes
   * @return product specification status
   */
  private ProductSpecificationStatus evaluateProductSpecification(ProcessSystem process,
      ProductionImpactResult result) {
    if (minimumProductPressureBara == null) {
      return ProductSpecificationStatus.NOT_CONFIGURED;
    }
    StreamInterface productStream = getProductStream(process);
    if (productStream == null) {
      appendAnalysisNote(result,
          "Configured product stream could not be resolved; product specification is unresolved.");
      return ProductSpecificationStatus.UNRESOLVED;
    }

    double pressureBara = productStream.getPressure("bara");
    if (!Double.isFinite(pressureBara)) {
      appendAnalysisNote(result, "Failed product pressure is non-finite; product specification is unresolved.");
      return ProductSpecificationStatus.UNRESOLVED;
    }
    if (pressureBara < minimumProductPressureBara) {
      appendAnalysisNote(result,
          String.format("Product pressure %.6g bara is below minimum %.6g bara; saleable production set to zero.",
              pressureBara, minimumProductPressureBara));
      return ProductSpecificationStatus.OFF_SPECIFICATION;
    }
    return ProductSpecificationStatus.ON_SPECIFICATION;
  }

  /**
   * Checks whether failed production is unchanged from the baseline within numerical tolerance.
   *
   * @param baselineProduction baseline production rate
   * @param failedProduction failed-case production rate
   * @return true when rates are numerically unchanged
   */
  static boolean productionIsUnchanged(double baselineProduction, double failedProduction) {
    double scale = Math.max(1.0, Math.max(Math.abs(baselineProduction), Math.abs(failedProduction)));
    return Math.abs(baselineProduction - failedProduction) <= UNCHANGED_PRODUCTION_RELATIVE_TOLERANCE * scale;
  }

  /**
   * Appends a diagnostic note without discarding an earlier note.
   *
   * @param result result to update
   * @param note note to append
   */
  private void appendAnalysisNote(ProductionImpactResult result, String note) {
    String existing = result.getAnalysisNotes();
    result.setAnalysisNotes(existing == null || existing.trim().isEmpty() ? note : existing + " " + note);
  }

  /**
   * Gets the total power consumption from a process system.
   *
   * @param process the process system to get total power from
   * @return the total power consumption in kW
   */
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

  /**
   * Finds the current bottleneck in the process.
   *
   * @param process the process system to analyze
   * @return the bottleneck result
   */
  private BottleneckResult findBottleneck(ProcessSystem process) {
    ProcessEquipmentInterface bottleneckEquip = null;
    double maxUtilization = 0.0;

    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof CapacityConstrainedEquipment) {
        CapacityConstrainedEquipment constrained = (CapacityConstrainedEquipment) unit;
        double util = constrained.getMaxUtilization();
        if (util > maxUtilization) {
          maxUtilization = util;
          bottleneckEquip = unit;
        }
      }
    }

    if (bottleneckEquip != null) {
      return new BottleneckResult(bottleneckEquip, null, maxUtilization);
    }
    return BottleneckResult.empty();
  }

  /**
   * Compares running with failed equipment vs. full plant shutdown.
   *
   * @param equipmentName name of the failed equipment
   * @return comparison result with recommendation
   */
  public ProductionImpactResult compareToPlantStop(String equipmentName) {
    ProductionImpactResult result = analyzeFailureImpact(equipmentName);

    // Full shutdown produces nothing
    result.setFullShutdownProduction(0.0);

    if (!result.isConverged()) {
      return result;
    }

    // Recalculate metrics with this in mind
    result.calculateDerivedMetrics();

    // Enhanced recommendation based on comparison
    double productionWithFailure = result.getProductionWithFailure();
    double baselineProduction = result.getBaselineProductionRate();

    if (productionWithFailure > 0) {
      double hoursToRecover = result.getEstimatedRecoveryTime();
      double lostProductionDegraded = result.getAbsoluteLoss() * hoursToRecover;
      double lostProductionShutdown = baselineProduction * hoursToRecover;

      if (lostProductionDegraded < lostProductionShutdown) {
        result.setRecommendedAction(RecommendedAction.REDUCE_THROUGHPUT);
        result.setRecommendationReason(String.format("Degraded operation saves %.0f kg over %.1f hours vs shutdown",
            lostProductionShutdown - lostProductionDegraded, hoursToRecover));
      } else {
        result.setRecommendedAction(RecommendedAction.FULL_SHUTDOWN);
        result.setRecommendationReason("Shutdown and repair is more economical");
      }
    }

    return result;
  }

  /**
   * Ranks all equipment by criticality (production impact of failure).
   *
   * @return list of results sorted by production impact (highest first)
   */
  public List<ProductionImpactResult> rankEquipmentByCriticality() {
    List<ProductionImpactResult> results = new ArrayList<ProductionImpactResult>();

    // Calculate baseline first
    clearCache();
    processSystem.run();
    cachedBaselineProduction = getProductionRate(processSystem);
    cachedBaselinePower = getTotalPower(processSystem);

    // Analyze each equipment
    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      // Skip streams (they represent connections, not equipment)
      if (unit instanceof StreamInterface) {
        continue;
      }

      try {
        ProductionImpactResult result = analyzeFailureImpact(unit.getName());
        results.add(result);
      } catch (Exception e) {
        logger.warn("Could not analyze {}: {}", unit.getName(), e.getMessage());
      }
    }

    // Sort by percent loss (highest first = most critical)
    Collections.sort(results, new Comparator<ProductionImpactResult>() {
      @Override
      public int compare(ProductionImpactResult a, ProductionImpactResult b) {
        return Double.compare(b.getPercentLoss(), a.getPercentLoss());
      }
    });

    return results;
  }

  /**
   * Analyzes multiple simultaneous equipment failures.
   *
   * @param equipmentNames list of equipment names to fail
   * @return combined production impact result
   */
  public ProductionImpactResult analyzeMultipleFailures(List<String> equipmentNames) {
    ProductionImpactResult result = new ProductionImpactResult();
    result.setEquipmentName(String.join(", ", equipmentNames));
    result.setProductPricePerKg(productPricePerKg);

    try {
      // Calculate baseline
      calculateBaseline(result);

      // Create a copy and apply all failures
      ProcessSystem failedProcess = processSystem.copy();

      ParallelTrainLimit trains = new ParallelTrainLimit(failedProcess, trainCapacityFactor);
      for (String equipmentName : equipmentNames) {
        applyFailure(failedProcess, equipmentName, EquipmentFailureMode.trip(equipmentName), result, trains);
      }
      if (trains.isBlocked()) {
        reportBlockedTrains(result, trains);
        return result;
      }
      if (trains.isActive()) {
        reduceFeed(failedProcess, trains);
        appendAnalysisNote(result, trains.describe());
      }

      failedProcess.run();
      if (!trains.acceptsFlow()) {
        throw new IllegalStateException("Remaining train capacity exceeded at the scaled feed rate");
      }
      ProductSpecificationStatus status = evaluateProductSpecification(failedProcess, result);
      double production = getProductionRate(failedProcess);
      result.setProductionWithFailure(status == ProductSpecificationStatus.OFF_SPECIFICATION ? 0.0 : production);
      result.setPowerWithFailure(getTotalPower(failedProcess));

      result.setFullShutdownProduction(0.0);
      result.calculateDerivedMetrics();
      boolean unresolved = status == ProductSpecificationStatus.UNRESOLVED
          || (status == ProductSpecificationStatus.NOT_CONFIGURED && !trains.isActive() && !equipmentNames.isEmpty()
              && productionIsUnchanged(result.getBaselineProductionRate(), production));
      result.setConverged(!unresolved);
      if (unresolved) {
        appendAnalysisNote(result, "Multi-failure saleable production unresolved.");
        result.setRecommendedAction(RecommendedAction.MANUAL_REVIEW);
      }
    } catch (Exception e) {
      logger.error("Error analyzing multiple failures: {}", e.getMessage());
      result.setAnalysisNotes("Analysis error: " + e.getMessage());
      result.setRecommendedAction(RecommendedAction.MANUAL_REVIEW);
      result.setConverged(false);
    }

    return result;
  }

  /**
   * Gets what-if analysis comparing different failure scenarios.
   *
   * @param equipmentNames list of equipment to compare
   * @return list of results for each scenario
   */
  public List<ProductionImpactResult> compareFailureScenarios(List<String> equipmentNames) {
    List<ProductionImpactResult> results = new ArrayList<ProductionImpactResult>();

    clearCache();

    for (String name : equipmentNames) {
      results.add(analyzeFailureImpact(name));
    }

    return results;
  }

  /**
   * Gets the process system.
   *
   * @return the process system
   */
  public ProcessSystem getProcessSystem() {
    return processSystem;
  }

  /**
   * Sets a new process system.
   *
   * @param processSystem the new process system
   */
  public void setProcessSystem(ProcessSystem processSystem) {
    this.processSystem = processSystem;
    clearCache();
    autoDetectStreams();
  }
}
