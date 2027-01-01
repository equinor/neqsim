package neqsim.process.util.optimizer;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.optimizer.ProductionOptimizer.ConstraintSeverity;
import neqsim.process.util.optimizer.ProductionOptimizer.OptimizationConfig;
import neqsim.process.util.optimizer.ProductionOptimizer.OptimizationConstraint;
import neqsim.process.util.optimizer.ProductionOptimizer.OptimizationResult;

/**
 * Multi-objective optimizer for process systems.
 *
 * <p>
 * This optimizer finds Pareto-optimal solutions when optimizing multiple competing objectives. It supports two main
 * methods:
 * </p>
 * <ul>
 * <li><b>Weighted Sum</b>: Varies weights to find different trade-off points</li>
 * <li><b>Epsilon-Constraint</b>: Optimizes one objective while constraining others</li>
 * </ul>
 *
 * <p>
 * Example usage:
 * </p>
 *
 * <pre>{@code
 * List<ObjectiveFunction> objectives = Arrays.asList(StandardObjective.MAXIMIZE_THROUGHPUT,
 *     StandardObjective.MINIMIZE_POWER);
 *
 * MultiObjectiveOptimizer moo = new MultiObjectiveOptimizer();
 * ParetoFront front = moo.optimizeWeightedSum(process, feedStream, objectives, baseConfig, 20);
 *
 * ParetoSolution knee = front.findKneePoint();
 * System.out.println("Best trade-off: " + knee);
 * }</pre>
 *
 * @author ASMF
 * @version 1.0
 */
public class MultiObjectiveOptimizer implements Serializable {

  private static final long serialVersionUID = 1L;

  /** Logger for this class. */
  private static final org.apache.logging.log4j.Logger logger = org.apache.logging.log4j.LogManager
      .getLogger(MultiObjectiveOptimizer.class);

  /** Default number of weight combinations to explore. */
  public static final int DEFAULT_WEIGHT_COMBINATIONS = 20;

  /** Default number of grid points for epsilon-constraint method. */
  public static final int DEFAULT_GRID_POINTS = 15;

  /** Minimum number of objectives required. */
  private static final int MIN_OBJECTIVES = 1;

  /** Maximum number of objectives supported efficiently. */
  private static final int MAX_OBJECTIVES_EFFICIENT = 5;

  /** Number of equally spaced calibration solves for weighted-sum scaling. */
  private static final int WEIGHTED_SCALE_SAMPLES = 5;

  /** Inner single-objective optimizer. */
  private final transient ProductionOptimizer singleObjectiveOptimizer;

  /** Whether to include infeasible solutions in the front. */
  private boolean includeInfeasible = false;

  /** Callback for progress reporting. */
  private transient ProgressCallback progressCallback;

  /**
   * Progress callback interface.
   */
  public interface ProgressCallback {
    /**
     * Called when a new solution is evaluated.
     *
     * @param iteration current iteration number
     * @param totalIterations total planned iterations
     * @param currentSolution current solution (may be null if infeasible)
     */
    void onProgress(int iteration, int totalIterations, ParetoSolution currentSolution);
  }

  /**
   * Create a new multi-objective optimizer.
   */
  public MultiObjectiveOptimizer() {
    this.singleObjectiveOptimizer = new ProductionOptimizer();
  }

  /**
   * Set whether to include infeasible solutions in the Pareto front.
   *
   * @param include true to include infeasible solutions
   * @return this optimizer for chaining
   */
  public MultiObjectiveOptimizer includeInfeasible(boolean include) {
    this.includeInfeasible = include;
    return this;
  }

  /**
   * Set progress callback.
   *
   * @param callback callback to receive progress updates
   * @return this optimizer for chaining
   */
  public MultiObjectiveOptimizer onProgress(ProgressCallback callback) {
    this.progressCallback = callback;
    return this;
  }

  /**
   * Find Pareto front using weighted-sum scalarization.
   *
   * <p>
   * This method varies weights across objectives and solves single-objective problems. It's simple but may miss
   * solutions on non-convex regions of the front.
   * </p>
   *
   * @param process the process system to optimize
   * @param feedStream the feed stream to manipulate
   * @param objectives list of objectives to optimize
   * @param baseConfig base optimization configuration
   * @param numWeightCombinations number of weight combinations to explore
   * @return Pareto front of non-dominated solutions
   */
  public ParetoFront optimizeWeightedSum(ProcessSystem process, StreamInterface feedStream,
      List<ObjectiveFunction> objectives, OptimizationConfig baseConfig, int numWeightCombinations) {
    return optimizeWeightedSum(process, feedStream, objectives, baseConfig, numWeightCombinations,
        Collections.emptyList());
  }

  /**
   * Find Pareto front using weighted-sum scalarization with additional constraints.
   *
   * <p>
   * For multiple objectives, weights combine dimensionless values scaled by the finite ranges observed at five evenly
   * spaced feed rates. An objective with zero sampled span contributes zero to the score. Returned Pareto values remain
   * in their original units. Use a score-based search mode to sweep the weight combinations.
   * </p>
   *
   * <p>
   * <strong>Limitation:</strong> Weighted-sum scalarization can only discover Pareto-optimal solutions that lie on the
   * <em>convex</em> hull of the true Pareto front. Non-convex regions of the front will be missed because no weight
   * vector maps to those solutions. For problems where the Pareto front may be non-convex, prefer
   * {@link #optimizeEpsilonConstraint} or {@link #sampleParetoFront} which can find non-convex Pareto-optimal points.
   * </p>
   *
   * <p>
   * <em>Note:</em> This method is best suited for convex Pareto fronts. If you observe large gaps between adjacent
   * solutions, the front is likely non-convex and epsilon-constraint or direct sampling methods should be used instead.
   * </p>
   *
   * @param process the process system to optimize
   * @param feedStream the feed stream to manipulate
   * @param objectives list of objectives to optimize
   * @param baseConfig base optimization configuration
   * @param numWeightCombinations number of weight combinations to explore
   * @param constraints additional optimization constraints
   * @return Pareto front of non-dominated solutions
   */
  public ParetoFront optimizeWeightedSum(ProcessSystem process, StreamInterface feedStream,
      List<ObjectiveFunction> objectives, OptimizationConfig baseConfig, int numWeightCombinations,
      List<OptimizationConstraint> constraints) {
    Objects.requireNonNull(process, "Process cannot be null");
    Objects.requireNonNull(feedStream, "Feed stream cannot be null");
    Objects.requireNonNull(objectives, "Objectives list cannot be null");
    Objects.requireNonNull(baseConfig, "Optimization config cannot be null");

    if (objectives.isEmpty()) {
      throw new IllegalArgumentException("At least one objective is required");
    }
    if (objectives.size() > MAX_OBJECTIVES_EFFICIENT) {
      logger.warn(
          "Using {} objectives may result in slow computation. "
              + "Consider reducing to {} or fewer for efficient optimization.",
          objectives.size(), MAX_OBJECTIVES_EFFICIENT);
    }
    if (numWeightCombinations < 2) {
      throw new IllegalArgumentException(
          "Number of weight combinations must be at least 2, got: " + numWeightCombinations);
    }

    logger.info("Starting weighted-sum optimization with {} objectives, {} weight combinations", objectives.size(),
        numWeightCombinations);

    if (objectives.size() == 1) {
      // Single objective - just run normal optimization
      logger.debug("Single objective detected, delegating to single-objective optimizer");
      return optimizeSingleObjective(process, feedStream, objectives.get(0), baseConfig, constraints);
    }

    ParetoFront front = new ParetoFront(!includeInfeasible);
    double[][] ranges = sampleWeightedObjectiveRanges(process, feedStream, objectives, baseConfig);
    for (int i = 0; i < objectives.size(); i++) {
      if (!Double.isFinite(ranges[i][0])) {
        logger.warn("No finite calibration values for weighted objective {}", objectives.get(i).getName());
        return front;
      }
    }

    // Generate weight combinations
    List<double[]> weights = generateWeights(objectives.size(), numWeightCombinations);
    int iteration = 0;

    for (double[] w : weights) {
      iteration++;

      try {
        ProcessSystem processCopy = process.copy();
        StreamInterface feedCopy = findWeightedFeedStream(processCopy, feedStream.getName());
        if (feedCopy == null) {
          continue; // Can't find feed stream
        }

        ProductionOptimizer.OptimizationObjective weightedObjective = createWeightedObjective(objectives, w, ranges);

        // Run single-objective optimization
        OptimizationResult result = singleObjectiveOptimizer.optimize(processCopy, feedCopy, baseConfig,
            Collections.singletonList(weightedObjective), constraints);

        // Set the optimized process state and run
        feedCopy.setFlowRate(result.getOptimalRate(), baseConfig.getRateUnit());
        processCopy.run();

        // Evaluate all objectives at this solution
        double[] rawValues = evaluateObjectives(processCopy, objectives);
        if (!Arrays.stream(rawValues).allMatch(Double::isFinite) || !Double.isFinite(result.getScore())) {
          if (progressCallback != null) {
            progressCallback.onProgress(iteration, weights.size(), null);
          }
          continue;
        }

        // Create Pareto solution
        Map<String, Double> decisionVars = new HashMap<>();
        decisionVars.put("flowRate", result.getOptimalRate());

        ParetoSolution solution = new ParetoSolution.Builder().objectives(objectives, rawValues)
            .decisionVariables(decisionVars).feasible(result.isFeasible()).build();

        solution.addMetadata("weights", w);
        solution.addMetadata("weightedScore", result.getScore());
        solution.addMetadata("objectiveScalingRanges",
            Arrays.stream(ranges).map(double[]::clone).toArray(double[][]::new));

        front.add(solution);

        if (progressCallback != null) {
          progressCallback.onProgress(iteration, weights.size(), solution);
        }
      } catch (Exception e) {
        // Skip failed iterations
        if (progressCallback != null) {
          progressCallback.onProgress(iteration, weights.size(), null);
        }
      }
    }

    return front;
  }

  /**
   * Find Pareto front using epsilon-constraint method.
   *
   * <p>
   * This method optimizes the primary objective while constraining other objectives. It can find solutions on
   * non-convex regions of the front.
   * </p>
   *
   * @param process the process system to optimize
   * @param feedStream the feed stream to manipulate
   * @param primaryObjective the objective to optimize
   * @param constrainedObjectives objectives to treat as constraints
   * @param baseConfig base optimization configuration
   * @param gridPoints number of epsilon values to try for each constraint
   * @return Pareto front of non-dominated solutions
   */
  public ParetoFront optimizeEpsilonConstraint(ProcessSystem process, StreamInterface feedStream,
      ObjectiveFunction primaryObjective, List<ObjectiveFunction> constrainedObjectives, OptimizationConfig baseConfig,
      int gridPoints) {
    return optimizeEpsilonConstraint(process, feedStream, primaryObjective, constrainedObjectives, baseConfig,
        gridPoints, Collections.emptyList());
  }

  /**
   * Find Pareto front using epsilon-constraint method with additional constraints.
   *
   * @param process the process system to optimize
   * @param feedStream the feed stream to manipulate
   * @param primaryObjective the objective to optimize
   * @param constrainedObjectives objectives to treat as constraints
   * @param baseConfig base optimization configuration
   * @param gridPoints number of epsilon values to try for each constraint
   * @param additionalConstraints additional hard constraints
   * @return Pareto front of non-dominated solutions
   */
  public ParetoFront optimizeEpsilonConstraint(ProcessSystem process, StreamInterface feedStream,
      ObjectiveFunction primaryObjective, List<ObjectiveFunction> constrainedObjectives, OptimizationConfig baseConfig,
      int gridPoints, List<OptimizationConstraint> additionalConstraints) {
    Objects.requireNonNull(process, "Process cannot be null");
    Objects.requireNonNull(feedStream, "Feed stream cannot be null");
    Objects.requireNonNull(primaryObjective, "Primary objective cannot be null");
    Objects.requireNonNull(constrainedObjectives, "Constrained objectives list cannot be null");
    Objects.requireNonNull(baseConfig, "Optimization config cannot be null");

    if (constrainedObjectives.isEmpty()) {
      throw new IllegalArgumentException(
          "At least one constrained objective is required for epsilon-constraint method");
    }
    if (gridPoints < 2) {
      throw new IllegalArgumentException("Number of grid points must be at least 2, got: " + gridPoints);
    }

    int totalObjectives = 1 + constrainedObjectives.size();
    if (totalObjectives > MAX_OBJECTIVES_EFFICIENT) {
      logger.warn("Using {} objectives may result in slow computation. "
          + "Grid size grows exponentially with constrained objectives.", totalObjectives);
    }

    logger.info("Starting epsilon-constraint optimization: primary={}, constrained={}, grid={}",
        primaryObjective.getName(), constrainedObjectives.size(), gridPoints);

    ParetoFront front = new ParetoFront(!includeInfeasible);

    // First, find bounds for each constrained objective
    Map<ObjectiveFunction, double[]> bounds = findObjectiveBounds(process, feedStream, constrainedObjectives,
        baseConfig);

    // Create all objectives list for evaluation
    List<ObjectiveFunction> allObjectives = new ArrayList<>();
    allObjectives.add(primaryObjective);
    allObjectives.addAll(constrainedObjectives);

    // Generate epsilon grid
    List<double[]> epsilonGrid = generateEpsilonGrid(constrainedObjectives, bounds, gridPoints);
    int iteration = 0;
    int totalIterations = epsilonGrid.size();

    for (double[] epsilons : epsilonGrid) {
      iteration++;
      ProcessSystem processCopy = process.copy();
      StreamInterface feedCopy = (StreamInterface) processCopy.getUnit(feedStream.getName());

      // Create epsilon constraints
      List<OptimizationConstraint> allConstraints = new ArrayList<>(additionalConstraints);
      for (int i = 0; i < constrainedObjectives.size(); i++) {
        ObjectiveFunction obj = constrainedObjectives.get(i);
        double epsilon = epsilons[i];

        OptimizationConstraint epsilonConstraint = createEpsilonConstraint(obj, epsilon);
        allConstraints.add(epsilonConstraint);
      }

      // Create primary objective for ProductionOptimizer
      ProductionOptimizer.OptimizationObjective primaryObjConfig = objectiveFunctionToConfig(primaryObjective);

      // Run optimization
      OptimizationResult result = singleObjectiveOptimizer.optimize(processCopy, feedCopy, baseConfig,
          Collections.singletonList(primaryObjConfig), allConstraints);

      if (!result.isFeasible() && !includeInfeasible) {
        continue;
      }

      // Set process state and evaluate
      feedCopy.setFlowRate(result.getOptimalRate(), baseConfig.getRateUnit());
      try {
        processCopy.run();
      } catch (Exception e) {
        continue;
      }

      double[] rawValues = evaluateObjectives(processCopy, allObjectives);

      Map<String, Double> decisionVars = new HashMap<>();
      decisionVars.put("flowRate", result.getOptimalRate());

      ParetoSolution solution = new ParetoSolution.Builder().objectives(allObjectives, rawValues)
          .decisionVariables(decisionVars).feasible(result.isFeasible()).build();

      solution.addMetadata("epsilons", epsilons);

      front.add(solution);

      if (progressCallback != null) {
        progressCallback.onProgress(iteration, totalIterations, solution);
      }
    }

    return front;
  }

  /**
   * Optimize a single objective (convenience method).
   *
   * @param process the process system to optimize
   * @param feedStream the feed stream to manipulate
   * @param objective the single objective function to optimize
   * @param baseConfig base optimization configuration
   * @param constraints additional optimization constraints
   * @return Pareto front containing the single optimal solution
   */
  private ParetoFront optimizeSingleObjective(ProcessSystem process, StreamInterface feedStream,
      ObjectiveFunction objective, OptimizationConfig baseConfig, List<OptimizationConstraint> constraints) {
    ParetoFront front = new ParetoFront(!includeInfeasible);

    ProcessSystem processCopy = process.copy();
    StreamInterface feedCopy = (StreamInterface) processCopy.getUnit(feedStream.getName());

    ProductionOptimizer.OptimizationObjective objConfig = objectiveFunctionToConfig(objective);

    OptimizationResult result = singleObjectiveOptimizer.optimize(processCopy, feedCopy, baseConfig,
        Collections.singletonList(objConfig), constraints);

    feedCopy.setFlowRate(result.getOptimalRate(), baseConfig.getRateUnit());
    try {
      processCopy.run();
    } catch (Exception e) {
      return front;
    }

    double[] rawValues = new double[] {objective.evaluate(processCopy)};

    Map<String, Double> decisionVars = new HashMap<>();
    decisionVars.put("flowRate", result.getOptimalRate());

    ParetoSolution solution = new ParetoSolution.Builder().objectives(Collections.singletonList(objective), rawValues)
        .decisionVariables(decisionVars).feasible(result.isFeasible()).build();

    front.add(solution);
    return front;
  }

  /**
   * Generate Pareto front by sampling at fixed flow rates within the feasible range.
   *
   * <p>
   * This method directly samples the decision variable space by evaluating the process at different flow rates. It's
   * useful when objectives are linearly related (e.g., throughput vs power) where weighted-sum methods converge to a
   * single point.
   * </p>
   *
   * @param process the process system to evaluate
   * @param feedStream the feed stream to manipulate
   * @param objectives objectives to evaluate at each sample point
   * @param baseConfig base optimization configuration (defines flow rate range)
   * @param numSamples number of sample points across the flow range
   * @return Pareto front of non-dominated solutions from sampled points
   */
  public ParetoFront sampleParetoFront(ProcessSystem process, StreamInterface feedStream,
      List<ObjectiveFunction> objectives, OptimizationConfig baseConfig, int numSamples) {
    return sampleParetoFront(process, feedStream, objectives, baseConfig, numSamples, Collections.emptyList());
  }

  /**
   * Generate Pareto front by sampling at fixed flow rates with constraint checking.
   *
   * @param process the process system to evaluate
   * @param feedStream the feed stream to manipulate
   * @param objectives objectives to evaluate at each sample point
   * @param baseConfig base optimization configuration (defines flow rate range)
   * @param numSamples number of sample points across the flow range
   * @param constraints constraints to check feasibility at each point
   * @return Pareto front of non-dominated solutions from sampled points
   */
  public ParetoFront sampleParetoFront(ProcessSystem process, StreamInterface feedStream,
      List<ObjectiveFunction> objectives, OptimizationConfig baseConfig, int numSamples,
      List<OptimizationConstraint> constraints) {
    ParetoFront front = new ParetoFront(!includeInfeasible);

    double lowerBound = baseConfig.getLowerBound();
    double upperBound = baseConfig.getUpperBound();
    String rateUnit = baseConfig.getRateUnit();

    // Generate sample points
    double step = (upperBound - lowerBound) / Math.max(1, numSamples - 1);

    for (int i = 0; i < numSamples; i++) {
      double flowRate = lowerBound + i * step;

      // Don't exceed upper bound due to floating point
      if (flowRate > upperBound) {
        flowRate = upperBound;
      }

      try {
        ProcessSystem processCopy = process.copy();
        StreamInterface feedCopy = (StreamInterface) processCopy.getUnit(feedStream.getName());

        if (feedCopy == null) {
          continue;
        }

        // Set flow rate and run process
        feedCopy.setFlowRate(flowRate, rateUnit);
        processCopy.run();

        // Check feasibility using constraints and equipment utilization
        boolean feasible = checkFeasibility(processCopy, baseConfig, constraints);

        if (!feasible && !includeInfeasible) {
          if (progressCallback != null) {
            progressCallback.onProgress(i + 1, numSamples, null);
          }
          continue;
        }

        // Evaluate all objectives
        double[] rawValues = evaluateObjectives(processCopy, objectives);

        // Create solution
        Map<String, Double> decisionVars = new HashMap<>();
        decisionVars.put("flowRate", flowRate);

        ParetoSolution solution = new ParetoSolution.Builder().objectives(objectives, rawValues)
            .decisionVariables(decisionVars).feasible(feasible).build();

        front.add(solution);

        if (progressCallback != null) {
          progressCallback.onProgress(i + 1, numSamples, solution);
        }
      } catch (Exception e) {
        // Skip failed samples
        if (progressCallback != null) {
          progressCallback.onProgress(i + 1, numSamples, null);
        }
      }
    }

    return front;
  }

  /**
   * Checks process feasibility against equipment utilization limits and hard constraints.
   *
   * @param process the process system to check
   * @param config optimization configuration providing the utilization limit
   * @param constraints list of explicit optimization constraints
   * @return true if all utilization and hard constraints are satisfied
   */
  private boolean checkFeasibility(ProcessSystem process, OptimizationConfig config,
      List<OptimizationConstraint> constraints) {
    // Check equipment utilization limits using the configured limit from OptimizationConfig
    double utilizationLimit = config != null ? config.getDefaultUtilizationLimit()
        : ProductionOptimizer.DEFAULT_UTILIZATION_LIMIT;

    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      double duty = unit.getCapacityDuty();
      double max = unit.getCapacityMax();
      if (max > 0 && duty / max > utilizationLimit) {
        return false;
      }
    }

    // Check explicit constraints using the existing API (isSatisfied method)
    for (OptimizationConstraint constraint : constraints) {
      if (constraint.getSeverity() == ConstraintSeverity.HARD) {
        if (!constraint.isSatisfied(process)) {
          return false;
        }
      }
    }

    return true;
  }

  /**
   * Generates weight combinations for n objectives using linear interpolation (2 objectives) or simplex lattice design
   * (3+ objectives).
   *
   * @param numObjectives the number of objectives
   * @param numCombinations the number of weight combinations to generate
   * @return list of weight arrays, each summing to 1.0
   */
  private List<double[]> generateWeights(int numObjectives, int numCombinations) {
    List<double[]> weights = new ArrayList<>();

    if (numObjectives == 2) {
      // Simple linear interpolation for 2 objectives
      for (int i = 0; i <= numCombinations; i++) {
        double w1 = (double) i / numCombinations;
        weights.add(new double[] {w1, 1.0 - w1});
      }
    } else {
      // For more objectives, use simplex lattice design
      generateSimplexWeights(weights, numObjectives, numCombinations, new double[numObjectives], 0, 1.0);
    }

    return weights;
  }

  /**
   * Recursively generates simplex lattice weights where all entries sum to 1.0.
   *
   * @param weights accumulator list for generated weight arrays
   * @param numObjectives total number of objectives
   * @param divisions number of divisions along each axis
   * @param current working array holding the current partial weight assignment
   * @param index current dimension being filled
   * @param remaining remaining weight budget (starts at 1.0)
   */
  private void generateSimplexWeights(List<double[]> weights, int numObjectives, int divisions, double[] current,
      int index, double remaining) {
    if (index == numObjectives - 1) {
      current[index] = remaining;
      weights.add(Arrays.copyOf(current, current.length));
      return;
    }

    for (int i = 0; i <= divisions; i++) {
      double w = (double) i / divisions;
      if (w <= remaining + 1e-9) {
        current[index] = w;
        generateSimplexWeights(weights, numObjectives, divisions, current, index + 1, remaining - w);
      }
    }
  }

  /**
   * Estimate raw objective ranges from solved, evenly spaced feed-rate probes. These are scale estimates, not
   * feasibility bounds. The weighted search applies the supplied constraints independently.
   *
   * @param process original process template
   * @param feedStream stream whose feed rate varies
   * @param objectives objectives in scoring order
   * @param config search bounds and flow unit
   * @return an array of [minimum, maximum] sample pairs, one per objective
   */
  private double[][] sampleWeightedObjectiveRanges(ProcessSystem process, StreamInterface feedStream,
      List<ObjectiveFunction> objectives, OptimizationConfig config) {
    double[][] ranges = new double[objectives.size()][2];
    for (double[] range : ranges) {
      range[0] = Double.POSITIVE_INFINITY;
      range[1] = Double.NEGATIVE_INFINITY;
    }
    for (int sample = 0; sample < WEIGHTED_SCALE_SAMPLES; sample++) {
      double fraction = (double) sample / (WEIGHTED_SCALE_SAMPLES - 1);
      double rate = (1.0 - fraction) * config.getLowerBound() + fraction * config.getUpperBound();
      try {
        ProcessSystem copy = process.copy();
        StreamInterface feedCopy = findWeightedFeedStream(copy, feedStream.getName());
        if (feedCopy == null) {
          break;
        }
        feedCopy.setFlowRate(rate, config.getRateUnit());
        copy.run();
        if (!copy.solved()) {
          continue;
        }
        for (int i = 0; i < objectives.size(); i++) {
          double value = objectives.get(i).evaluate(copy);
          if (Double.isFinite(value)) {
            ranges[i][0] = Math.min(ranges[i][0], value);
            ranges[i][1] = Math.max(ranges[i][1], value);
          }
        }
      } catch (RuntimeException ex) {
        logger.debug("Weighted objective calibration failed at feed rate {}", rate, ex);
      }
    }
    return ranges;
  }

  /**
   * Look up the requested feed on a copy, retaining the weighted search fallback to the first stream.
   *
   * @param process copied process
   * @param feedName name of the requested feed
   * @return the stream, or null when the process has no streams
   */
  private StreamInterface findWeightedFeedStream(ProcessSystem process, String feedName) {
    if (process.getUnit(feedName) instanceof StreamInterface feed) {
      return feed;
    }
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof StreamInterface feed) {
        return feed;
      }
    }
    return null;
  }

  /**
   * Creates a single weighted objective that combines multiple objectives with the given weights.
   *
   * @param objectives the list of objective functions
   * @param weights array of weights (same length as objectives), should sum to 1.0
   * @param ranges sampled raw minima and maxima in objective order
   * @return a ProductionOptimizer objective representing the weighted sum
   */
  private ProductionOptimizer.OptimizationObjective createWeightedObjective(List<ObjectiveFunction> objectives,
      double[] weights, double[][] ranges) {
    return new ProductionOptimizer.OptimizationObjective("WeightedSum", process -> {
      double score = 0.0;
      for (int i = 0; i < objectives.size(); i++) {
        double min = ranges[i][0];
        double max = ranges[i][1];
        if (weights[i] == 0.0 || min == max) {
          continue;
        }
        ObjectiveFunction obj = objectives.get(i);
        double value = normalizeWeightedObjective(obj.evaluate(process), min, max);
        score += weights[i] * (obj.getDirection() == ObjectiveFunction.Direction.MINIMIZE ? 1.0 - value : value);
      }
      return score;
    }, 1.0, ProductionOptimizer.ObjectiveType.MAXIMIZE);
  }

  /**
   * Scale to the sampled range without clipping candidates outside that range.
   *
   * @param value raw objective value
   * @param min sampled minimum
   * @param max sampled maximum
   * @return dimensionless objective value
   */
  private double normalizeWeightedObjective(double value, double min, double max) {
    double span = max - min;
    if (!Double.isFinite(span) || !Double.isFinite(value - min)) {
      return (0.5 * value - 0.5 * min) / (0.5 * max - 0.5 * min);
    }
    return (value - min) / span;
  }

  /**
   * Converts an {@link ObjectiveFunction} to a {@link ProductionOptimizer.OptimizationObjective}.
   *
   * @param objective the objective function to convert
   * @return the equivalent ProductionOptimizer objective
   */
  private ProductionOptimizer.OptimizationObjective objectiveFunctionToConfig(ObjectiveFunction objective) {
    ProductionOptimizer.ObjectiveType type = objective.getDirection() == ObjectiveFunction.Direction.MAXIMIZE
        ? ProductionOptimizer.ObjectiveType.MAXIMIZE
        : ProductionOptimizer.ObjectiveType.MINIMIZE;
    return new ProductionOptimizer.OptimizationObjective(objective.getName(), objective::evaluate, 1.0, type);
  }

  /**
   * Evaluates all objectives for the current process state.
   *
   * @param process the process system
   * @param objectives the list of objective functions
   * @return array of objective values in the same order as the input list
   */
  private double[] evaluateObjectives(ProcessSystem process, List<ObjectiveFunction> objectives) {
    double[] values = new double[objectives.size()];
    for (int i = 0; i < objectives.size(); i++) {
      values[i] = objectives.get(i).evaluate(process);
    }
    return values;
  }

  /**
   * Finds the min/max bounds for each objective by running single-objective optimization.
   *
   * @param process the process system template (will be copied)
   * @param feedStream the feed stream to vary
   * @param objectives the objectives to bound
   * @param baseConfig the base optimization configuration
   * @return map from each objective to a [min, max] array
   */
  private Map<ObjectiveFunction, double[]> findObjectiveBounds(ProcessSystem process, StreamInterface feedStream,
      List<ObjectiveFunction> objectives, OptimizationConfig baseConfig) {
    Map<ObjectiveFunction, double[]> bounds = new HashMap<>();

    for (ObjectiveFunction obj : objectives) {
      ProcessSystem processCopy = process.copy();
      StreamInterface feedCopy = (StreamInterface) processCopy.getUnit(feedStream.getName());

      // Find minimum
      ProductionOptimizer.OptimizationObjective minObj = new ProductionOptimizer.OptimizationObjective(
          obj.getName() + "_min", obj::evaluate, 1.0, ProductionOptimizer.ObjectiveType.MINIMIZE);
      OptimizationResult minResult = singleObjectiveOptimizer.optimize(processCopy, feedCopy, baseConfig,
          Collections.singletonList(minObj), Collections.emptyList());

      feedCopy.setFlowRate(minResult.getOptimalRate(), baseConfig.getRateUnit());
      try {
        processCopy.run();
      } catch (Exception e) {
        // Use config bounds as fallback
      }
      double minValue = obj.evaluate(processCopy);

      // Find maximum
      processCopy = process.copy();
      feedCopy = (StreamInterface) processCopy.getUnit(feedStream.getName());

      ProductionOptimizer.OptimizationObjective maxObj = new ProductionOptimizer.OptimizationObjective(
          obj.getName() + "_max", obj::evaluate, 1.0, ProductionOptimizer.ObjectiveType.MAXIMIZE);
      OptimizationResult maxResult = singleObjectiveOptimizer.optimize(processCopy, feedCopy, baseConfig,
          Collections.singletonList(maxObj), Collections.emptyList());

      feedCopy.setFlowRate(maxResult.getOptimalRate(), baseConfig.getRateUnit());
      try {
        processCopy.run();
      } catch (Exception e) {
        // Use config bounds as fallback
      }
      double maxValue = obj.evaluate(processCopy);

      bounds.put(obj, new double[] {Math.min(minValue, maxValue), Math.max(minValue, maxValue)});
    }

    return bounds;
  }

  /**
   * Generates an epsilon grid for the epsilon-constraint method.
   *
   * @param objectives the constrained objectives
   * @param bounds map of objective bounds ([min, max])
   * @param gridPoints number of grid divisions per objective
   * @return list of epsilon value arrays
   */
  private List<double[]> generateEpsilonGrid(List<ObjectiveFunction> objectives,
      Map<ObjectiveFunction, double[]> bounds, int gridPoints) {
    List<double[]> grid = new ArrayList<>();

    if (objectives.size() == 1) {
      // Single constrained objective - linear grid
      ObjectiveFunction obj = objectives.get(0);
      double[] bound = bounds.get(obj);
      for (int i = 0; i <= gridPoints; i++) {
        double epsilon = bound[0] + (bound[1] - bound[0]) * i / gridPoints;
        grid.add(new double[] {epsilon});
      }
    } else {
      // Multiple constrained objectives - full grid
      generateGrid(grid, objectives, bounds, gridPoints, new double[objectives.size()], 0);
    }

    return grid;
  }

  /**
   * Recursively generates a full combinatorial grid of epsilon values.
   *
   * @param grid accumulator list for generated epsilon arrays
   * @param objectives the constrained objectives
   * @param bounds map of objective bounds ([min, max])
   * @param gridPoints number of grid divisions per objective
   * @param current working array for the current grid point
   * @param index current dimension being filled
   */
  private void generateGrid(List<double[]> grid, List<ObjectiveFunction> objectives,
      Map<ObjectiveFunction, double[]> bounds, int gridPoints, double[] current, int index) {
    if (index == objectives.size()) {
      grid.add(Arrays.copyOf(current, current.length));
      return;
    }

    ObjectiveFunction obj = objectives.get(index);
    double[] bound = bounds.get(obj);
    for (int i = 0; i <= gridPoints; i++) {
      current[index] = bound[0] + (bound[1] - bound[0]) * i / gridPoints;
      generateGrid(grid, objectives, bounds, gridPoints, current, index + 1);
    }
  }

  /**
   * Creates an epsilon constraint bounding an objective from above or below.
   *
   * @param objective the objective function to constrain
   * @param epsilon the epsilon bound value
   * @return an optimization constraint enforcing the bound
   */
  private OptimizationConstraint createEpsilonConstraint(ObjectiveFunction objective, double epsilon) {
    if (objective.getDirection() == ObjectiveFunction.Direction.MINIMIZE) {
      // For minimize objectives, constraint is: value <= epsilon
      return OptimizationConstraint.lessThan("epsilon_" + objective.getName(), objective::evaluate, epsilon,
          ConstraintSeverity.HARD, 0.0, "Epsilon constraint for " + objective.getName());
    } else {
      // For maximize objectives, constraint is: value >= epsilon
      return OptimizationConstraint.greaterThan("epsilon_" + objective.getName(), objective::evaluate, epsilon,
          ConstraintSeverity.HARD, 0.0, "Epsilon constraint for " + objective.getName());
    }
  }

  /**
   * Result container for multi-objective optimization.
   */
  public static class MultiObjectiveResult implements Serializable {
    private static final long serialVersionUID = 1L;

    private final ParetoFront paretoFront;
    private final ParetoSolution kneePoint;
    private final List<ObjectiveFunction> objectives;
    private final String method;
    private final long computationTimeMs;

    /**
     * Constructor for MultiObjectiveResult.
     *
     * @param paretoFront the Pareto front
     * @param objectives list of objectives
     * @param method optimization method used
     * @param computationTimeMs computation time in milliseconds
     */
    public MultiObjectiveResult(ParetoFront paretoFront, List<ObjectiveFunction> objectives, String method,
        long computationTimeMs) {
      this.paretoFront = paretoFront;
      this.kneePoint = paretoFront.findKneePoint();
      this.objectives = objectives;
      this.method = method;
      this.computationTimeMs = computationTimeMs;
    }

    public ParetoFront getParetoFront() {
      return paretoFront;
    }

    public ParetoSolution getKneePoint() {
      return kneePoint;
    }

    public List<ObjectiveFunction> getObjectives() {
      return objectives;
    }

    public String getMethod() {
      return method;
    }

    public long getComputationTimeMs() {
      return computationTimeMs;
    }

    public int getNumSolutions() {
      return paretoFront.size();
    }

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder("MultiObjectiveResult{\n");
      sb.append("  method=").append(method).append("\n");
      sb.append("  solutions=").append(paretoFront.size()).append("\n");
      sb.append("  computationTime=").append(computationTimeMs).append("ms\n");
      if (kneePoint != null) {
        sb.append("  kneePoint=").append(kneePoint).append("\n");
      }
      sb.append("}");
      return sb.toString();
    }
  }
}
