package neqsim.process.processmodel;

// Reorganized imports into proper groups and order
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Reader;
import java.io.Serializable;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.ProcessElementInterface;
import neqsim.process.SimulationBaseClass;
import neqsim.process.alarm.ProcessAlarmManager;
import neqsim.process.conditionmonitor.ConditionMonitor;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.controllerdevice.structure.ControlStructureInterface;
import neqsim.process.dynamics.EventScheduler;
import neqsim.process.dynamics.ExplicitEulerIntegrator;
import neqsim.process.dynamics.IntegratorStrategy;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.dynamics.TransientTransactionCoverage;
import neqsim.process.equipment.EquipmentEnum;
import neqsim.process.equipment.EquipmentFactory;
import neqsim.process.equipment.ExergyBalance;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.capacity.EquipmentDesignData;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.RecycleFlowCoordinator;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.expander.TurboExpanderCompressor;
import neqsim.process.equipment.flare.FlareStack;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchangerInterface;
import neqsim.process.equipment.manifold.Manifold;
import neqsim.process.equipment.mixer.MixerInterface;
import neqsim.process.equipment.network.FieldWellNetworkProcessUnit;
import neqsim.process.equipment.network.LoopedPipeNetwork;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.reactor.FurnaceBurner;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.subsea.SubseaBooster;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.util.MultiVariableAdjuster;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.util.RecycleController;
import neqsim.process.equipment.util.Setter;
import neqsim.process.equipment.util.TearStreamDiagnostics;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.processmodel.graph.ProcessEdge;
import neqsim.process.processmodel.graph.ProcessGraph;
import neqsim.process.processmodel.graph.ProcessGraphBuilder;
import neqsim.process.processmodel.graph.ProcessNode;
import neqsim.process.util.event.ProcessEvent;
import neqsim.process.util.event.ProcessEventBus;
import neqsim.process.util.optimizer.FlowRateOptimizer;
import neqsim.process.util.optimizer.ProcessOptimizationEngine;
import neqsim.process.util.report.Report;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Represents a process system containing unit operations.
 *
 * <p>
 * <b>Identity equality.</b> {@code ProcessSystem} does not override {@link Object#equals(Object)} or
 * {@link Object#hashCode()}, so two process systems are equal only when they are the same instance. The previous
 * value-based implementation hashed mutable state ({@code time}, {@code timeStepNumber}, the measurement history and
 * every unit operation), all of which is rewritten by {@link #run()}; an entry stored in a {@link java.util.HashMap}
 * before a run therefore became unreachable afterwards. To compare two models by value use
 * {@link neqsim.process.processmodel.lifecycle.ProcessModelState#compare}.
 * </p>
 *
 * @author esol
 */
public class ProcessSystem extends SimulationBaseClass {
  /**
   * Serialization version UID.
   */
  private static final long serialVersionUID = 1000;

  /**
   * Logger object for class.
   */
  static Logger logger = LogManager.getLogger(ProcessSystem.class);

  transient Thread thisThread;
  private MeasurementHistory measurementHistory = new MeasurementHistory();
  /**
   * Whether transient steps append measurement rows to {@link #measurementHistory}. A boxed value preserves the
   * historical enabled default when deserializing process models written before this setting existed.
   */
  private volatile Boolean recordMeasurementHistory = Boolean.TRUE;
  /**
   * Whether {@link #runTransient(double, UUID)} splits a step into sub-steps no longer than the smallest
   * {@link ProcessEquipmentInterface#getMaxStableTransientTimeStep()} of the units. Boxed so that models serialized
   * before this setting existed deserialize with the enabled default ({@code null} means enabled).
   */
  private Boolean automaticTransientSubstepping = Boolean.TRUE;
  /** User cap on the transient sub-step length in seconds; non-positive or non-finite means no cap. */
  private volatile double maxTransientSubstepSeconds = 0.0;
  /** Upper bound on sub-steps per requested step; non-positive means {@link #DEFAULT_MAX_TRANSIENT_SUBSTEPS}. */
  private volatile int maxTransientSubstepsPerStep = 0;
  /** Default upper bound on sub-steps per requested transient step. */
  public static final int DEFAULT_MAX_TRANSIENT_SUBSTEPS = 1000;
  /** Number of integration sub-steps used by the most recent {@link #runTransient(double, UUID)} call. */
  private transient int lastTransientSubstepCount = 0;
  /** True while an intermediate sub-step runs, so only the final sub-step appends a measurement-history row. */
  private transient boolean intermediateTransientSubstep = false;
  /** Identity-preserving checkpoint of the initial state used by {@link #reset()}; null when unavailable. */
  private transient InPlaceInitialState inPlaceInitialState;
  private double surroundingTemperature = 288.15;
  private int timeStepNumber = 0;
  /**
   * List of unit operations in the process system.
   */
  private List<ProcessEquipmentInterface> unitOperations = new ArrayList<>();
  List<MeasurementDeviceInterface> measurementDevices = new ArrayList<MeasurementDeviceInterface>(0);
  List<ControllerDeviceInterface> controllerDevices = new ArrayList<ControllerDeviceInterface>(0);
  List<ControlStructureInterface> controlStructures = new ArrayList<ControlStructureInterface>(0);
  private List<ProcessConnection> connections = new ArrayList<ProcessConnection>(0);
  private ProcessAlarmManager alarmManager = new ProcessAlarmManager();
  RecycleController recycleController = new RecycleController();
  private double timeStep = 1.0;
  private boolean runStep = false;
  private boolean solveFullyInModelStep = false;

  private final Map<String, Integer> equipmentCounter = new HashMap<>();
  private ProcessEquipmentInterface lastAddedUnit = null;
  private transient ProcessSystem initialStateSnapshot;
  // An absent field in older serialized processes defaults to false, preserving automatic capture.
  private volatile boolean automaticInitialStateSnapshotDisabled;
  /**
   * Multiphase (three-phase) flash setting applied to every fluid in this process system. {@code null} means the
   * multiphase check of each fluid is left untouched. See {@link #setMultiPhaseCheck(boolean)}.
   */
  private Boolean multiPhaseCheck = null;
  private double massBalanceErrorThreshold = 0.1; // Default 0.1% error threshold
  private double minimumFlowForMassBalanceError = 1e-6; // Default 1e-6 kg/sec

  /** Whether {@link #runUntilConverged(int)} derives its low-flow bypass threshold from the process flow scale. */
  private boolean autoConvergenceTuning = true;

  /** Noise-floor fraction of the total process feed flow used by {@link #runUntilConverged(int)}. */
  private double autoTuningFlowFraction = 1.0e-6;

  // Transient simulation settings
  private int maxTransientIterations = 3; // Number of iterations within each time step
  private boolean enableMassBalanceTracking = false;
  private double previousTotalMass = 0.0;
  private double massBalanceError = 0.0;

  /** Consecutive non-improving recycle iterations that mark a stalled recycle solve. */
  private static final int RECYCLE_NO_PROGRESS_WINDOW = 15;
  /** Minimum recycle-loop iterations before the stagnation guard may trigger. */
  private static final int RECYCLE_MIN_STALL_ITERATIONS = 8;
  /** Minimum relative improvement in the worst recycle error to count as progress. */
  private static final double RECYCLE_STALL_IMPROVEMENT_FRACTION = 1.0e-3;

  // ============ Advanced Transient Simulation Settings ============
  /**
   * Available integration methods for transient simulation.
   */
  public enum IntegrationMethod {
    /** Explicit (forward) Euler — simple single-pass. */
    EXPLICIT_EULER,
    /** Semi-implicit — runs equipment twice per step for improved stability. */
    SEMI_IMPLICIT
  }

  /** Integration method used in runTransient. Default is explicit Euler. */
  private IntegrationMethod integrationMethod = IntegrationMethod.EXPLICIT_EULER;
  /** Whether adaptive timestep control is enabled. */
  private boolean adaptiveTimestepEnabled = false;
  /** Minimum allowed timestep in seconds for adaptive control. */
  private double minTimestep = 0.001;
  /** Maximum allowed timestep in seconds for adaptive control. */
  private double maxTimestep = 10.0;
  /** Relative tolerance for adaptive timestep error control. */
  private double adaptiveTimestepTolerance = 0.01;
  /**
   * Whether multi-threaded equipment execution is enabled for transient steps.
   */
  private boolean parallelTransientEnabled = false;
  /** Thread pool size for parallel transient execution. */
  private int transientThreadPoolSize = Runtime.getRuntime().availableProcessors();
  /**
   * Reusable worker pool for parallel transient execution. The executor is transient because threads and executor
   * services are runtime resources rather than process-model state.
   */
  private transient ExecutorService parallelTransientExecutor;
  /** Worker count used to create {@link #parallelTransientExecutor}. */
  private transient int parallelTransientExecutorSize;
  /** Counter used to give reusable transient workers stable diagnostic names. */
  private static final AtomicInteger TRANSIENT_WORKER_COUNTER = new AtomicInteger();

  /**
   * Pluggable integration strategy advertised to equipment during {@code runTransient}. Defaults to
   * {@link ExplicitEulerIntegrator} so equipment that opt into the new {@link IntegratorStrategy} API get
   * backwards-compatible explicit-Euler behaviour. Equipment that still embed their own hand-rolled integration are
   * unaffected — they ignore this field. See {@code neqsim-dynamic-simulation} skill for the migration pattern.
   */
  private IntegratorStrategy integratorStrategy = new ExplicitEulerIntegrator();

  /**
   * Optional event scheduler. When set, all events with {@code time <= currentTime} are fired at the top of every
   * {@link #runTransient(double, UUID)} step, before equipment is run. This is the integration point for
   * ESD/IOA/setpoint-change events in dynamic studies.
   *
   * <p>
   * Declared {@code transient} because scheduled event payloads ({@link Runnable}) are typically not serializable
   * (lambdas, anonymous inner classes capturing non-serializable references). A deserialized {@code ProcessSystem}
   * starts with no scheduler attached; the caller must re-install one if event-driven behaviour is needed after
   * restore.
   * </p>
   */
  private transient EventScheduler eventScheduler = null;

  /** Active identity-preserving transient transaction, or {@code null} outside a trial step. */
  private transient ProcessSystemStepTransaction activeTransientStepTransaction = null;

  // Graph-based execution fields
  /** Cached process graph for topology analysis. */
  private transient ProcessGraph cachedGraph = null;
  /** Whether run() closes implicit feedback loops with generated recycles. */
  private boolean autoRecycles = false;
  /** Re-entrancy guard so the seeding run inside makeRecycles() does not trigger insertion again. */
  private transient boolean autoRecycleInProgress = false;
  /** Flag indicating if the cached graph needs to be rebuilt. */
  private boolean graphDirty = true;
  /** Monotonic version for topology-derived cache invalidation in parent ProcessModels. */
  private transient long structureVersion = 0;
  /**
   * Cached parallel execution plan: grouped nodes per level for runParallel().
   */
  private transient List<List<List<ProcessNode>>> cachedParallelPlan = null;
  /** Cached dataflow execution plan derived from {@link #cachedParallelPlan}. */
  private transient DataflowExecutionPlan cachedDataflowPlan = null;
  /** Cached hybrid execution plan for recycle-containing optimized runs. */
  private transient HybridExecutionPlan cachedHybridPlan = null;
  /** Cached result of hasAdjusters() - null means not yet computed. */
  private transient Boolean cachedHasAdjusters = null;
  /** Cached result of hasRecycles() - null means not yet computed. */
  private transient Boolean cachedHasRecycles = null;
  /** Topology-derived units eligible for automatic low-flow tuning. */
  private transient volatile List<ProcessEquipmentBaseClass> cachedAutoLowFlowUnits = null;
  /** Topology-derived recycle subset shared by automatic recycle tuning passes. */
  private transient volatile List<Recycle> cachedAutoTuningRecycles = null;
  /** Cached result of hasCalculators() - null means not yet computed. */
  private transient Boolean cachedHasCalculators = null;
  /** Cached result of hasMultiInputEquipment() - null means not yet computed. */
  private transient Boolean cachedHasMultiInput = null;
  /**
   * Minimum number of units required for dataflow scheduling (vs level-based parallel) in {@link #runOptimized(UUID)}.
   * Below this threshold the {@link java.util.concurrent.CompletableFuture} overhead outweighs the
   * straggler-elimination benefit.
   */
  private static final int DATAFLOW_UNIT_THRESHOLD = 8;
  /** Whether to use graph-based execution order instead of insertion order. */
  private boolean useGraphBasedExecution = false;
  /**
   * Whether to use optimized execution (parallel/hybrid) by default when run() is called. When true, run() delegates to
   * runOptimized() which automatically selects the best strategy. When false, run() uses sequential execution in
   * insertion order (legacy behavior). Default is true for optimal performance - runOptimized() automatically falls
   * back to level-based execution when a feed-forward topology is too small or too narrow to amortize dataflow
   * scheduling.
   */
  private boolean useOptimizedExecution = true;
  /** Solve units downstream of all recycle loops once, after the loops have converged. */
  private volatile boolean deferPostRecycleUnits = !"false"
      .equalsIgnoreCase(System.getProperty("neqsim.process.deferPostRecycleUnits", "true"));

  /** Estimate compressors in recycle loops while the loops converge, see {@link LoopCompressorDeferral}. */
  private volatile boolean deferLoopCompressors = false;

  /** Cached task graph used by dataflow execution. */
  private static final class DataflowExecutionPlan {
    private final List<List<ProcessNode>> tasks;
    private final List<java.util.Set<Integer>> taskPredecessors;
    private final boolean hasParallelTasks;

    private DataflowExecutionPlan(List<List<ProcessNode>> tasks, List<java.util.Set<Integer>> taskPredecessors,
        boolean hasParallelTasks) {
      this.tasks = tasks;
      this.taskPredecessors = taskPredecessors;
      this.hasParallelTasks = hasParallelTasks;
    }
  }

  /** Cached partitioning used by hybrid recycle execution. */
  private static final class HybridExecutionPlan {
    private final List<List<List<ProcessNode>>> feedForwardLevelGroups;
    private final List<ProcessEquipmentInterface> iterativeSection;
    /** Units downstream of every recycle loop; solved once after the loops have converged. */
    private final List<ProcessEquipmentInterface> postRecycleSection;
    /** Passes that a tear state needs to reach every unit of the iterative section. */
    private final int iterativeOrderLag;
    /** Passes that the converged loop state needs to reach every unit of the post-recycle section, minus one. */
    private final int postRecycleOrderLag;

    private HybridExecutionPlan(List<List<List<ProcessNode>>> feedForwardLevelGroups,
        List<ProcessEquipmentInterface> iterativeSection, List<ProcessEquipmentInterface> postRecycleSection,
        int iterativeOrderLag, int postRecycleOrderLag) {
      this.feedForwardLevelGroups = feedForwardLevelGroups;
      this.iterativeSection = iterativeSection;
      this.postRecycleSection = postRecycleSection;
      this.iterativeOrderLag = iterativeOrderLag;
      this.postRecycleOrderLag = postRecycleOrderLag;
    }
  }

  /**
   * Transient listener for simulation progress callbacks. Used for real-time visualization in Jupyter notebooks and
   * digital twin dashboards. Marked transient to avoid serialization issues.
   */
  private transient SimulationProgressListener progressListener = null;

  /**
   * When true, lifecycle events are published to the ProcessEventBus singleton during simulation. Default is false for
   * zero overhead when not needed. Enable via setPublishEvents(true).
   */
  private volatile boolean publishEvents = false;

  /**
   * When true, validateSetup() is auto-invoked on each equipment unit before the first iteration. Validation warnings
   * are logged but do not abort execution. Enable via setAutoValidate(true).
   */
  private boolean autoValidate = false;

  /**
   * When true, the iterative TPflash inside every fluid evaluation re-uses the previously converged K-values as a warm
   * start instead of seeding from Wilson on every call. This is applied via
   * {@code ThermodynamicModelSettings.setUseWarmStartKValues(true)} for the duration of {@link #run(java.util.UUID)}
   * and restored afterwards (try/finally), so flowsheet-level usage does not leak into other code on the same thread.
   * Default is {@code false} (historical behaviour) — recycle-heavy flowsheets are sensitive to flash trajectory and
   * warm-start can shift the converged fixed point. Opt in via {@link #setUseFlashWarmStart(boolean)} for 10–20%
   * wall-time reduction on flowsheets that re-flash near-identical conditions.
   */
  private boolean useFlashWarmStart = false;

  /**
   * Flowsheet-wide physical-property initialization level applied to every {@link Stream} in this process system.
   *
   * <p>
   * {@code null} (default) means each stream keeps its own setting, i.e. the historical
   * {@link Stream.PropertyInitLevel#FULL} behaviour. Setting it to {@link Stream.PropertyInitLevel#DENSITY_ONLY} via
   * {@link #setPropertyInitLevel(Stream.PropertyInitLevel)} skips the viscosity, thermal-conductivity and diffusivity
   * correlations after every stream flash, which is roughly an order of magnitude cheaper.
   * </p>
   */
  private Stream.PropertyInitLevel propertyInitLevel = null;

  /**
   * When true, per-unit execution timing is recorded during simulation. After run() completes, call
   * {@link #getExecutionProfile()} to retrieve a map from equipment name to cumulative execution time in milliseconds.
   * Enable via {@link #setProfilingEnabled(boolean)}.
   */
  private transient boolean profilingEnabled = false;

  /**
   * Stores cumulative execution time per equipment unit in nanoseconds. Keyed by equipment name. Populated during
   * simulation when {@link #profilingEnabled} is true.
   */
  private transient Map<String, long[]> executionTimingNanos = null;

  /**
   * Stores the total elapsed wall-clock time of the last run() call in nanoseconds.
   */
  private transient long lastRunElapsedNanos = 0;

  /**
   * Structured per-unit outcome of the most recent {@link #run(UUID)} call. Populated during the run and queryable via
   * {@link #getRunStatus()} and {@link #getRunStatusJson()}.
   */
  private transient RunStatus lastRunStatus = new RunStatus();

  /** Whether the latest recycle iteration loop detected stagnation. */
  private transient boolean recycleSolveStagnated = false;

  /** Opt-in time, cancellation and stall budget owned by this process (all features off by default). */
  private transient volatile RunBudget ownRunBudget = null;

  /** Budget used by the current run: the own budget, or the budget of the enclosing {@link ProcessModel}. */
  private transient volatile RunBudget activeRunBudget = null;

  /** Diagnostics of the last run, captured when the run scope closes. */
  private transient volatile RunDiagnostics lastRunDiagnostics = null;

  /** Number of iterations of the last iterative run loop. */
  private transient int lastRunPasses = 0;

  /**
   * Immutable success records reused while the unit structure, names and types remain unchanged.
   */
  private transient List<UnitRunStatus> cachedSuccessfulRunStatuses = null;

  /**
   * Interface for monitoring simulation progress during execution. Implementations receive callbacks after each unit
   * operation completes, enabling real-time visualization, progress tracking, and early termination detection.
   *
   * <p>
   * This interface is designed for integration with:
   * <ul>
   * <li>Jupyter notebooks for live plotting</li>
   * <li>Digital twin dashboards for production monitoring</li>
   * <li>Debugging tools for convergence analysis</li>
   * <li>Training/educational applications</li>
   * </ul>
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public interface SimulationProgressListener {
    /**
     * Called after each unit operation completes successfully.
     *
     * @param unit the completed unit operation
     * @param unitIndex zero-based index of current unit in execution order
     * @param totalUnits total number of unit operations in the system
     * @param iterationNumber current iteration number (for recycle loops, starts at 1)
     */
    void onUnitComplete(ProcessEquipmentInterface unit, int unitIndex, int totalUnits, int iterationNumber);

    /**
     * Called when an iteration of the process system completes. For systems with recycles, this is called after each
     * complete pass through all units.
     *
     * @param iterationNumber the iteration that just completed (starts at 1)
     * @param converged true if all recycles have converged
     * @param recycleError maximum relative error across all recycle streams (0.0 if no recycles)
     */
    default void onIterationComplete(int iterationNumber, boolean converged, double recycleError) {
      // Default implementation does nothing
    }

    /**
     * Called if a unit operation encounters an error during execution.
     *
     * @param unit the unit operation that failed
     * @param exception the exception that was thrown
     * @return true to continue with next unit, false to abort simulation
     */
    default boolean onUnitError(ProcessEquipmentInterface unit, Exception exception) {
      return false; // Default: abort on error
    }

    /**
     * Called before each unit operation is executed. Useful for state inspection, cache warming, or injecting external
     * data before a unit runs.
     *
     * @param unit the unit about to be executed
     * @param unitIndex zero-based index of the unit in execution order
     * @param totalUnits total number of unit operations
     * @param iterationNumber current iteration number (starts at 1)
     */
    default void onBeforeUnit(ProcessEquipmentInterface unit, int unitIndex, int totalUnits, int iterationNumber) {
      // Default implementation does nothing
    }

    /**
     * Called at the start of each iteration before any units are executed. Useful for resetting state, applying
     * external data, or logging iteration starts.
     *
     * @param iterationNumber the iteration about to start (starts at 1)
     */
    default void onBeforeIteration(int iterationNumber) {
      // Default implementation does nothing
    }

    /**
     * Called once when the simulation begins, before the first iteration.
     *
     * @param totalUnits total number of unit operations in the system
     */
    default void onSimulationStart(int totalUnits) {
      // Default implementation does nothing
    }

    /**
     * Called once when the simulation ends, after all iterations complete.
     *
     * @param totalIterations total number of iterations performed
     * @param converged true if the simulation converged
     */
    default void onSimulationComplete(int totalIterations, boolean converged) {
      // Default implementation does nothing
    }
  }

  /**
   * Constructor for ProcessSystem.
   */
  public ProcessSystem() {
    this("Process system");
  }

  /**
   * Constructor for ProcessSystem.
   *
   * @param name name of process
   */
  public ProcessSystem(String name) {
    super(name);
  }

  /**
   * Add to end.
   *
   * @param operation a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public synchronized void add(ProcessEquipmentInterface operation) {
    // Add to end
    add(this.getUnitOperations().size(), operation);
  }

  /**
   * Add to specific position.
   *
   * @param position 0-based position
   * @param operation a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public synchronized void add(int position, ProcessEquipmentInterface operation) {
    List<ProcessEquipmentInterface> units = this.getUnitOperations();

    for (ProcessEquipmentInterface unit : units) {
      if (unit == operation) {
        logger.info("Equipment " + operation.getName() + " is already included in ProcessSystem");
        return;
      }
    }

    if (getAllUnitNames().contains(operation.getName())) {
      ProcessEquipmentInterface existing = this.getUnit(operation.getName());
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("ProcessSystem", "add", "operation",
          "- Process equipment of type " + existing.getClass().getSimpleName() + " named " + operation.getName()
              + " already included in ProcessSystem"));
    }

    getUnitOperations().add(position, operation);
    invalidateStructureCaches();
    if (propertyInitLevel != null) {
      applyPropertyInitLevel(operation, propertyInitLevel,
          Collections.newSetFromMap(new IdentityHashMap<StreamInterface, Boolean>()));
    }
    if (operation instanceof ModuleInterface) {
      ((ModuleInterface) operation).initializeModule();
    }
  }

  /**
   * Applies a physical-property initialization level to a single unit operation.
   *
   * <p>
   * The level is applied to the unit itself when it is a {@link Stream}, and to every inlet and outlet stream it
   * exposes through {@link ProcessEquipmentInterface#getInletStreams()} and
   * {@link ProcessEquipmentInterface#getOutletStreams()}, so streams that are owned by a separator, mixer or splitter
   * (and therefore never registered directly in the process system) are covered as well.
   * </p>
   *
   * @param operation the unit operation to configure; ignored when null
   * @param level the property-initialization level to apply; must not be null
   * @param visited identity set of streams already updated, used to avoid double counting shared streams
   * @return the number of distinct streams updated
   */
  private int applyPropertyInitLevel(ProcessEquipmentInterface operation, Stream.PropertyInitLevel level,
      java.util.Set<StreamInterface> visited) {
    if (operation == null) {
      return 0;
    }
    int count = 0;
    if (operation instanceof ModuleInterface) {
      ProcessSystem subProcess = ((ModuleInterface) operation).getOperations();
      if (subProcess != null && subProcess != this) {
        return subProcess.setPropertyInitLevel(level);
      }
      return 0;
    }
    if (operation instanceof Stream && visited.add((StreamInterface) operation)) {
      ((Stream) operation).setPropertyInitLevel(level);
      count++;
    }
    try {
      List<StreamInterface> connected = new ArrayList<StreamInterface>();
      if (operation.getInletStreams() != null) {
        connected.addAll(operation.getInletStreams());
      }
      if (operation.getOutletStreams() != null) {
        connected.addAll(operation.getOutletStreams());
      }
      for (StreamInterface connectedStream : connected) {
        if (connectedStream instanceof Stream && visited.add(connectedStream)) {
          ((Stream) connectedStream).setPropertyInitLevel(level);
          count++;
        }
      }
    } catch (Exception ex) {
      logger.debug("could not propagate property init level to streams of " + operation.getName(), ex);
    }
    return count;
  }

  /**
   * Applies the configured property-initialization level to every stream in this process system. Does nothing when
   * {@link #setPropertyInitLevel(Stream.PropertyInitLevel)} has not been called.
   *
   * @return the number of distinct streams updated
   */
  private int applyPropertyInitLevel() {
    if (propertyInitLevel == null) {
      return 0;
    }
    java.util.Set<StreamInterface> visited = Collections.newSetFromMap(new IdentityHashMap<StreamInterface, Boolean>());
    int count = 0;
    for (ProcessEquipmentInterface operation : getUnitOperations()) {
      count += applyPropertyInitLevel(operation, propertyInitLevel, visited);
    }
    return count;
  }

  /**
   * Sets the physical-property initialization level used by every {@link Stream} in this process system.
   *
   * <p>
   * By default each stream runs {@code initProperties()} after its flash, which evaluates mass density, viscosity,
   * thermal conductivity and diffusivity. Selecting {@link Stream.PropertyInitLevel#DENSITY_ONLY} evaluates the mass
   * density only and skips the transport-property correlations, which measures roughly an order of magnitude faster per
   * stream and typically removes a significant share of the wall time of a large flowsheet.
   * </p>
   *
   * <p>
   * <b>Warning - transport properties read back as zero.</b> {@link Stream.PropertyInitLevel#DENSITY_ONLY} does not
   * throw when a transport property is requested afterwards; {@code getViscosity()}, {@code getThermalConductivity()}
   * and the diffusion coefficients simply return {@code 0.0}. Only use it for flowsheets that need mass and energy
   * balances, and switch back to {@link Stream.PropertyInitLevel#FULL} before any pipeline, heat-exchanger,
   * mechanical-design or flow-assurance calculation that reads transport properties.
   * </p>
   *
   * <p>
   * The setting is applied immediately to all streams currently held by the unit operations, is propagated to nested
   * {@link ModuleInterface} sub-processes, is applied to any unit added afterwards, and is re-applied at the start of
   * every execution entry point ({@link #run(UUID)}, {@link #run_step(UUID)}, {@link #runSequential(UUID)},
   * {@link #runParallel(UUID)}, {@link #runHybrid(UUID)}, {@link #runDataflow(UUID)} and
   * {@link #runTransient(double, UUID)}).
   * </p>
   *
   * @param level the level to apply; null restores per-stream control without changing already applied settings
   * @return the number of distinct streams updated
   */
  public int setPropertyInitLevel(Stream.PropertyInitLevel level) {
    this.propertyInitLevel = level;
    return applyPropertyInitLevel();
  }

  /**
   * Gets the flowsheet-wide physical-property initialization level.
   *
   * @return the configured level, or null when each stream controls its own level
   */
  public Stream.PropertyInitLevel getPropertyInitLevel() {
    return propertyInitLevel;
  }

  /**
   * Add measurementdevice.
   *
   * @param measurementDevice a {@link neqsim.process.measurementdevice.MeasurementDeviceInterface} object
   */
  public synchronized void add(MeasurementDeviceInterface measurementDevice) {
    if (measurementDevices == null) {
      measurementDevices = new ArrayList<MeasurementDeviceInterface>(0);
    }
    measurementDevices.add(measurementDevice);
    alarmManager.register(measurementDevice);
  }

  /**
   * Add a standalone controller device to the process system. Controllers added here participate in the explicit
   * controller scan during {@code runTransient}. Each controller identity is scheduled at most once in that scan. A
   * controller that already reports the current timestep calculation identifier, for example after equipment-owned
   * execution, is not advanced again. Merely attaching a controller to equipment that does not execute it does not
   * suppress its standalone update.
   *
   * @param controllerDevice a {@link neqsim.process.controllerdevice.ControllerDeviceInterface} object
   */
  public synchronized void add(ControllerDeviceInterface controllerDevice) {
    if (controllerDevices == null) {
      controllerDevices = new ArrayList<ControllerDeviceInterface>(0);
    }
    controllerDevices.add(controllerDevice);
  }

  /**
   * Adds a process-level control structure to the physical transient scan.
   *
   * <p>
   * Registered structures execute after equipment and before standalone controllers. The process calculation UUID is
   * passed through unchanged. Duplicate registration of the same Java object is coalesced for one physical step, and a
   * controller advanced by the structure is skipped later when it reports the same UUID.
   * </p>
   *
   * @param controlStructure non-null control structure
   */
  @SuppressFBWarnings(value = "USO_UNSAFE_METHOD_SYNCHRONIZATION", justification = "This overload preserves the same public registry lock contract as the existing synchronized add methods")
  public synchronized void add(ControlStructureInterface controlStructure) {
    if (controlStructure == null) {
      throw new IllegalArgumentException("Control structure must not be null");
    }
    if (controlStructures == null) {
      controlStructures = new ArrayList<ControlStructureInterface>(0);
    }
    controlStructures.add(controlStructure);
  }

  /**
   * Returns all process elements — equipment, measurement devices, controllers, and control structures — registered in
   * this system.
   *
   * @return list of all {@link neqsim.process.ProcessElementInterface} objects
   */
  public List<ProcessElementInterface> getAllElements() {
    if (measurementDevices == null) {
      measurementDevices = new ArrayList<MeasurementDeviceInterface>(0);
    }
    if (controllerDevices == null) {
      controllerDevices = new ArrayList<ControllerDeviceInterface>(0);
    }
    if (controlStructures == null) {
      controlStructures = new ArrayList<ControlStructureInterface>(0);
    }
    List<ProcessElementInterface> all = new ArrayList<ProcessElementInterface>(
        unitOperations.size() + measurementDevices.size() + controllerDevices.size() + controlStructures.size());
    all.addAll(unitOperations);
    all.addAll(measurementDevices);
    all.addAll(controllerDevices);
    for (ControlStructureInterface structure : controlStructures) {
      if (structure instanceof ProcessElementInterface) {
        all.add((ProcessElementInterface) structure);
      }
    }
    return all;
  }

  /**
   * Returns the list of measurement devices registered in this process system.
   *
   * @return list of {@link MeasurementDeviceInterface} objects
   */
  public List<MeasurementDeviceInterface> getMeasurementDevices() {
    // Objects reconstructed via reflection-based deserialization (e.g. XStream)
    // bypass field initializers, so this list can be null for a process system
    // that had no measurement devices at save time.
    if (measurementDevices == null) {
      measurementDevices = new ArrayList<MeasurementDeviceInterface>(0);
    }
    return Collections.unmodifiableList(measurementDevices);
  }

  /**
   * Returns the list of controller devices registered in this process system.
   *
   * @return list of {@link ControllerDeviceInterface} objects
   */
  public List<ControllerDeviceInterface> getControllerDevices() {
    // Objects reconstructed via reflection-based deserialization (e.g. XStream)
    // bypass field initializers, so this list can be null for a process system
    // that had no controller devices at save time.
    if (controllerDevices == null) {
      controllerDevices = new ArrayList<ControllerDeviceInterface>(0);
    }
    return Collections.unmodifiableList(controllerDevices);
  }

  /**
   * Returns control structures registered for the physical transient scan.
   *
   * @return unmodifiable registration-order view
   */
  public List<ControlStructureInterface> getControlStructures() {
    if (controlStructures == null) {
      controlStructures = new ArrayList<ControlStructureInterface>(0);
    }
    return Collections.unmodifiableList(controlStructures);
  }

  /**
   * Declares an explicit connection between two equipment ports. This is a metadata record; it does not create or wire
   * stream objects. Interchange formats like DEXPI and topology analyses can query the connection list via
   * {@link #getConnections()}.
   *
   * @param sourceEquipment name of upstream equipment
   * @param sourcePort port name on source (e.g. "gasOut")
   * @param targetEquipment name of downstream equipment
   * @param targetPort port name on target (e.g. "inlet")
   * @param type connection type
   */
  public void connect(String sourceEquipment, String sourcePort, String targetEquipment, String targetPort,
      ProcessConnection.ConnectionType type) {
    connections.add(new ProcessConnection(sourceEquipment, sourcePort, targetEquipment, targetPort, type));
  }

  /**
   * Declares a material connection between two equipment ports with default port names.
   *
   * @param sourceEquipment name of upstream equipment
   * @param targetEquipment name of downstream equipment
   */
  public void connect(String sourceEquipment, String targetEquipment) {
    connections.add(new ProcessConnection(sourceEquipment, targetEquipment));
  }

  /**
   * Returns an unmodifiable view of the declared connections.
   *
   * @return unmodifiable list of {@link ProcessConnection} objects
   */
  public List<ProcessConnection> getConnections() {
    return Collections.unmodifiableList(connections);
  }

  /**
   * Add multiple process equipment to end.
   *
   * @param operations an array of {@link neqsim.process.equipment.ProcessEquipmentInterface} objects
   */
  public void add(ProcessEquipmentInterface[] operations) {
    getUnitOperations().addAll(Arrays.asList(operations));
    invalidateStructureCaches();
  }

  /**
   * Replace a unitoperation.
   *
   * @param name Name of the object to replace
   * @param newObject the object to replace it with
   * @return a {@link java.lang.Boolean} object
   */
  public boolean replaceUnit(String name, ProcessEquipmentInterface newObject) {
    try {
      for (int i = 0; i < unitOperations.size(); i++) {
        if (unitOperations.get(i).getName().equals(name)) {
          unitOperations.set(i, newObject);
          invalidateStructureCaches();
          return true;
        }
      }
      logger.error("Unit operation with name '" + name + "' not found for replacement");
      return false;
    } catch (Exception e) {
      logger.error(e.getMessage(), e);
    }
    return false;
  }

  /**
   * Get process equipmen by name.
   *
   * @param name Name of
   * @return a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public ProcessEquipmentInterface getUnit(String name) {
    for (int i = 0; i < getUnitOperations().size(); i++) {
      if (getUnitOperations().get(i) instanceof ModuleInterface) {
        for (int j = 0; j < ((ModuleInterface) getUnitOperations().get(i)).getOperations().getUnitOperations()
            .size(); j++) {
          if (((ModuleInterface) getUnitOperations().get(i)).getOperations().getUnitOperations().get(j).getName()
              .equals(name)) {
            return ((ModuleInterface) getUnitOperations().get(i)).getOperations().getUnitOperations().get(j);
          }
        }
      } else if (getUnitOperations().get(i).getName().equals(name)) {
        return getUnitOperations().get(i);
      }
    }
    return null;
  }

  /**
   * Looks up a process equipment unit by its IEC 81346 reference designation string (e.g. {@code "=A1.B1"},
   * {@code "-B1"}).
   *
   * @param refDesignation the reference designation string to match
   * @return the matching equipment, or {@code null} if not found
   */
  public ProcessEquipmentInterface getUnitByReferenceDesignation(String refDesignation) {
    if (refDesignation == null || refDesignation.trim().isEmpty()) {
      return null;
    }
    for (int i = 0; i < getUnitOperations().size(); i++) {
      ProcessEquipmentInterface unit = getUnitOperations().get(i);
      if (unit instanceof ModuleInterface) {
        for (int j = 0; j < ((ModuleInterface) unit).getOperations().getUnitOperations().size(); j++) {
          ProcessEquipmentInterface inner = ((ModuleInterface) unit).getOperations().getUnitOperations().get(j);
          if (refDesignation.equals(inner.getReferenceDesignationString())) {
            return inner;
          }
        }
      } else if (refDesignation.equals(unit.getReferenceDesignationString())) {
        return unit;
      }
    }
    return null;
  }

  /**
   * Generates IEC 81346 reference designations for all equipment in this process system. This is a convenience wrapper
   * around {@link neqsim.process.equipment.iec81346.ReferenceDesignationGenerator}.
   *
   * @param functionPrefix the function-aspect prefix (e.g. "A1" for the first process area)
   * @param locationPrefix the location-aspect prefix (e.g. "G1" for a specific platform)
   * @return the generator instance (for further queries such as {@code toJson()})
   */
  public neqsim.process.equipment.iec81346.ReferenceDesignationGenerator generateReferenceDesignations(
      String functionPrefix, String locationPrefix) {
    neqsim.process.equipment.iec81346.ReferenceDesignationGenerator gen = new neqsim.process.equipment.iec81346.ReferenceDesignationGenerator();
    gen.setFunctionPrefix(functionPrefix);
    gen.setLocationPrefix(locationPrefix);
    gen.generate(this);
    return gen;
  }

  /**
   * hasUnitName.
   *
   * @param name a {@link java.lang.String} object
   * @return a boolean
   */
  public boolean hasUnitName(String name) {
    if (getUnit(name) == null) {
      return false;
    } else {
      return true;
    }
  }

  /**
   * Get MeasureDevice by name.
   *
   * @param name Name of measurement device
   * @return a {@link neqsim.process.measurementdevice.MeasurementDeviceInterface} object
   */
  public MeasurementDeviceInterface getMeasurementDevice(String name) {
    for (int i = 0; i < measurementDevices.size(); i++) {
      if (measurementDevices.get(i).getName().equals(name)) {
        return measurementDevices.get(i);
      }
    }
    return null;
  }

  /**
   * Look up a measurement device by its instrument tag. Tags are assigned via
   * {@link MeasurementDeviceInterface#setTag(String)} and typically correspond to plant historian signal identifiers
   * (e.g. "PT-101", "TT-201").
   *
   * @param tag the instrument tag to search for
   * @return the matching device, or {@code null} if no device carries the given tag
   */
  public MeasurementDeviceInterface getMeasurementDeviceByTag(String tag) {
    for (int i = 0; i < measurementDevices.size(); i++) {
      if (tag.equals(measurementDevices.get(i).getTag())) {
        return measurementDevices.get(i);
      }
    }
    return null;
  }

  /**
   * Returns all measurement devices that have the specified {@link neqsim.process.measurementdevice.InstrumentTagRole}.
   *
   * @param role the tag role to filter on
   * @return unmodifiable list of matching devices (may be empty)
   */
  public List<MeasurementDeviceInterface> getMeasurementDevicesByRole(
      neqsim.process.measurementdevice.InstrumentTagRole role) {
    List<MeasurementDeviceInterface> result = new ArrayList<MeasurementDeviceInterface>();
    for (int i = 0; i < measurementDevices.size(); i++) {
      if (measurementDevices.get(i).getTagRole() == role) {
        result.add(measurementDevices.get(i));
      }
    }
    return Collections.unmodifiableList(result);
  }

  /**
   * Sets field data values on measurement devices identified by their instrument tags. Devices with role
   * {@link neqsim.process.measurementdevice.InstrumentTagRole#INPUT INPUT} will push the values into the model via
   * {@link MeasurementDeviceInterface#applyFieldValue()}.
   *
   * @param fieldData map of instrument tag to field value
   */
  public void setFieldData(Map<String, Double> fieldData) {
    for (Map.Entry<String, Double> entry : fieldData.entrySet()) {
      MeasurementDeviceInterface device = getMeasurementDeviceByTag(entry.getKey());
      if (device != null) {
        device.setFieldValue(entry.getValue());
      }
    }
  }

  /**
   * Applies field values from all {@link neqsim.process.measurementdevice.InstrumentTagRole#INPUT INPUT} instruments to
   * their connected streams or equipment. Call this before running the process to push field boundary conditions into
   * the model.
   */
  public void applyFieldInputs() {
    for (int i = 0; i < measurementDevices.size(); i++) {
      MeasurementDeviceInterface device = measurementDevices.get(i);
      if (device.getTagRole() == neqsim.process.measurementdevice.InstrumentTagRole.INPUT && device.hasFieldValue()) {
        device.applyFieldValue();
      }
    }
  }

  /**
   * Returns a map of instrument tag to deviation (model minus field) for all
   * {@link neqsim.process.measurementdevice.InstrumentTagRole#BENCHMARK BENCHMARK} instruments that have field data.
   * Useful for model validation and parameter optimisation.
   *
   * @return map of tag to deviation value
   */
  public Map<String, Double> getBenchmarkDeviations() {
    Map<String, Double> deviations = new HashMap<String, Double>();
    for (int i = 0; i < measurementDevices.size(); i++) {
      MeasurementDeviceInterface device = measurementDevices.get(i);
      if (device.getTagRole() == neqsim.process.measurementdevice.InstrumentTagRole.BENCHMARK
          && device.hasFieldValue()) {
        deviations.put(device.getTag(), device.getDeviation());
      }
    }
    return deviations;
  }

  /**
   * getUnitNumber.
   *
   * @param name a {@link java.lang.String} object
   * @return a int
   */
  public int getUnitNumber(String name) {
    for (int i = 0; i < getUnitOperations().size(); i++) {
      if (getUnitOperations().get(i) instanceof ModuleInterface) {
        for (int j = 0; j < ((ModuleInterface) getUnitOperations().get(i)).getOperations().getUnitOperations()
            .size(); j++) {
          if (((ModuleInterface) getUnitOperations().get(i)).getOperations().getUnitOperations().get(j).getName()
              .equals(name)) {
            return j;
          }
        }
      } else if (getUnitOperations().get(i).getName().equals(name)) {
        return i;
      }
    }
    return -1;
  }

  /**
   * replaceObject.
   *
   * @param unitName a {@link java.lang.String} object
   * @param operation a {@link neqsim.process.equipment.ProcessEquipmentBaseClass} object
   */
  public synchronized void replaceObject(String unitName, ProcessEquipmentBaseClass operation) {
    Objects.requireNonNull(unitName, "unitName");
    Objects.requireNonNull(operation, "operation");

    int index = getUnitNumber(unitName);
    if (index < 0 || index >= unitOperations.size() || getUnit(unitName) == null) {
      throw new IllegalArgumentException("No process equipment named '" + unitName + "' exists in this ProcessSystem");
    }

    operation.setName(unitName);
    unitOperations.set(index, operation);
    invalidateStructureCaches();
  }

  /**
   * getAllUnitNames.
   *
   * @return a {@link java.util.ArrayList} object
   */
  public ArrayList<String> getAllUnitNames() {
    ArrayList<String> unitNames = new ArrayList<String>();
    for (int i = 0; i < getUnitOperations().size(); i++) {
      if (getUnitOperations().get(i) instanceof ModuleInterface) {
        for (int j = 0; j < ((ModuleInterface) getUnitOperations().get(i)).getOperations().getUnitOperations()
            .size(); j++) {
          unitNames
              .add(((ModuleInterface) getUnitOperations().get(i)).getOperations().getUnitOperations().get(j).getName());
        }
      }
      unitNames.add(unitOperations.get(i).getName());
    }
    return unitNames;
  }

  /**
   * Gets the list of unit operations.
   *
   * @return the list of unit operations
   */
  public List<ProcessEquipmentInterface> getUnitOperations() {
    return unitOperations;
  }

  /**
   * Sets the minimum tear-stream flow on every {@link Recycle} unit in this process system.
   *
   * <p>
   * The minimum flow acts as a lower bound on the recycle tear-stream flow rate and helps stabilize recycle loops that
   * would otherwise collapse to a near-zero flow.
   * </p>
   *
   * @param minimumFlowKgPerHr the minimum recycle flow rate in kg/hr; must be non-negative
   * @return the number of {@link Recycle} units updated
   * @throws IllegalArgumentException if {@code minimumFlowKgPerHr} is negative
   */
  public int setRecycleMinimumFlow(double minimumFlowKgPerHr) {
    if (minimumFlowKgPerHr < 0.0) {
      throw new IllegalArgumentException("minimumFlowKgPerHr cannot be negative");
    }
    int count = 0;
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Recycle) {
        ((Recycle) unit).setMinimumFlow(minimumFlowKgPerHr);
        count++;
      }
    }
    return count;
  }

  /**
   * Enables or disables the multiphase (three-phase) flash on every fluid in this process system.
   *
   * <p>
   * Turning the multiphase check off on a process area that is known to be two-phase only (for example a dry-gas
   * compression train) avoids the extra phase-stability work in every flash and can speed up the solve considerably.
   * The setting is applied immediately to all fluids currently held by the unit operations and their inlet/outlet
   * streams, is propagated to nested {@link ModuleInterface} sub-processes, and is re-applied at the start of every
   * execution entry point ({@link #run(UUID)}, {@link #run_step(UUID)}, {@link #runSequential(UUID)},
   * {@link #runParallel(UUID)}, {@link #runHybrid(UUID)}, {@link #runDataflow(UUID)} and
   * {@link #runTransient(double, UUID)}) so equipment that temporarily enables the check (for example
   * {@link neqsim.process.equipment.separator.ThreePhaseSeparator}) cannot leak the setting into the rest of the area.
   * </p>
   *
   * <p>
   * If this method is never called the multiphase check of each fluid is left untouched.
   * </p>
   *
   * @param enabled true to enable the multiphase flash, false to turn it off for this process system
   * @return the number of distinct fluids updated
   */
  public int setMultiPhaseCheck(boolean enabled) {
    this.multiPhaseCheck = Boolean.valueOf(enabled);
    return applyMultiPhaseCheck();
  }

  /**
   * Returns the multiphase-check setting configured for this process system.
   *
   * @return {@link Boolean#TRUE} or {@link Boolean#FALSE} if {@link #setMultiPhaseCheck(boolean)} has been called, or
   * null when the multiphase check of each fluid is left untouched
   */
  public Boolean getMultiPhaseCheck() {
    return multiPhaseCheck;
  }

  /**
   * Applies the configured multiphase-check setting to every fluid in this process system. Does nothing when
   * {@link #setMultiPhaseCheck(boolean)} has not been called.
   *
   * @return the number of distinct fluids updated
   */
  private int applyMultiPhaseCheck() {
    if (multiPhaseCheck == null) {
      return 0;
    }
    boolean enabled = multiPhaseCheck.booleanValue();
    java.util.Set<SystemInterface> visited = Collections.newSetFromMap(new IdentityHashMap<SystemInterface, Boolean>());
    int count = 0;
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit == null) {
        continue;
      }
      if (unit instanceof ModuleInterface) {
        ProcessSystem subProcess = ((ModuleInterface) unit).getOperations();
        if (subProcess != null && subProcess != this) {
          count += subProcess.setMultiPhaseCheck(enabled);
        }
        continue;
      }
      count += applyMultiPhaseCheck(unit.getThermoSystem(), enabled, visited);
      count += applyMultiPhaseCheck(unit.getInletStreams(), enabled, visited);
      count += applyMultiPhaseCheck(unit.getOutletStreams(), enabled, visited);
    }
    return count;
  }

  /**
   * Applies the multiphase-check setting to the fluids of a list of streams.
   *
   * @param streams the streams to update; may be null
   * @param enabled true to enable the multiphase flash, false to turn it off
   * @param visited identity set of fluids already updated, used to avoid double counting shared fluids
   * @return the number of distinct fluids updated
   */
  private int applyMultiPhaseCheck(List<StreamInterface> streams, boolean enabled,
      java.util.Set<SystemInterface> visited) {
    if (streams == null) {
      return 0;
    }
    int count = 0;
    for (StreamInterface stream : streams) {
      if (stream != null) {
        count += applyMultiPhaseCheck(stream.getThermoSystem(), enabled, visited);
      }
    }
    return count;
  }

  /**
   * Applies the multiphase-check setting to a single fluid.
   *
   * @param fluid the fluid to update; may be null
   * @param enabled true to enable the multiphase flash, false to turn it off
   * @param visited identity set of fluids already updated, used to avoid double counting shared fluids
   * @return 1 if the fluid was updated, otherwise 0
   */
  private int applyMultiPhaseCheck(SystemInterface fluid, boolean enabled, java.util.Set<SystemInterface> visited) {
    if (fluid == null || !visited.add(fluid)) {
      return 0;
    }
    fluid.setMultiPhaseCheck(enabled);
    return 1;
  }

  /**
   * Re-applies every flowsheet-wide fluid and stream setting configured on this process system.
   *
   * <p>
   * Called at the start of each execution entry point ({@link #run(UUID)}, {@link #run_step(UUID)},
   * {@link #runSequential(UUID)}, {@link #runParallel(UUID)}, {@link #runHybrid(UUID)}, {@link #runDataflow(UUID)} and
   * {@link #runTransient(double, UUID)}) so that equipment which temporarily changes a setting - for example
   * {@link neqsim.process.equipment.separator.ThreePhaseSeparator} enabling the multiphase check - cannot leak it into
   * the rest of the area, and so that streams created after the setting was configured are covered as well.
   * </p>
   */
  private void applyFlowsheetWideSettings() {
    applyMultiPhaseCheck();
    applyPropertyInitLevel();
  }

  /**
   * Validates the process system setup before execution.
   *
   * <p>
   * This method validates:
   * <ul>
   * <li>The process system has at least one unit operation</li>
   * <li>Each unit operation passes its own validateSetup() check</li>
   * <li>Feed streams are defined</li>
   * <li>Equipment names are unique (warning)</li>
   * </ul>
   *
   * @return validation result with errors and warnings for all equipment
   */
  public neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getName());

    // Check: Has unit operations
    if (unitOperations.isEmpty()) {
      result.addError("process", "No unit operations in process system",
          "Add equipment: processSystem.add(stream); processSystem.add(separator);");
      return result;
    }

    // Validate each unit operation
    int feedStreamCount = 0;
    java.util.Set<String> names = new java.util.HashSet<>();
    for (int i = 0; i < unitOperations.size(); i++) {
      ProcessEquipmentInterface equipment = unitOperations.get(i);

      if (equipment == null) {
        result.addError("unit[" + i + "]", "Null equipment at index " + i,
            "Ensure all equipment is properly initialized before adding");
        continue;
      }

      // Check for duplicate names
      String name = equipment.getName();
      if (name != null && !name.isEmpty()) {
        if (names.contains(name)) {
          result.addWarning("unit." + name, "Duplicate equipment name: " + name,
              "Use unique names for each equipment for easier debugging");
        }
        names.add(name);
      }

      // Count feed streams
      if (equipment.getClass().getSimpleName().contains("Stream")) {
        feedStreamCount++;
      }

      // Validate individual equipment
      neqsim.util.validation.ValidationResult equipResult = equipment.validateSetup();
      for (neqsim.util.validation.ValidationResult.ValidationIssue issue : equipResult.getIssues()) {
        String equipName = (name != null && !name.isEmpty()) ? name : "unit[" + i + "]";
        if (issue.getSeverity() == neqsim.util.validation.ValidationResult.Severity.CRITICAL) {
          result.addError(equipName + "." + issue.getCategory(), issue.getMessage(), issue.getRemediation());
        } else if (issue.getSeverity() == neqsim.util.validation.ValidationResult.Severity.MAJOR) {
          result.addWarning(equipName + "." + issue.getCategory(), issue.getMessage(), issue.getRemediation());
        }
      }
    }

    // Check: Has at least one feed stream
    if (feedStreamCount == 0) {
      result.addWarning("feeds", "No obvious feed streams detected",
          "Ensure process has input streams with defined compositions");
    }

    return result;
  }

  /**
   * Validates all equipment in the process system and returns individual results.
   *
   * <p>
   * Unlike {@link #validateSetup()} which returns a combined result, this method returns a map of equipment names to
   * their individual validation results, making it easier to identify specific issues.
   * </p>
   *
   * @return map of equipment names to their validation results
   */
  public java.util.Map<String, neqsim.util.validation.ValidationResult> validateAll() {
    java.util.Map<String, neqsim.util.validation.ValidationResult> results = new java.util.LinkedHashMap<>();

    for (int i = 0; i < unitOperations.size(); i++) {
      ProcessEquipmentInterface equipment = unitOperations.get(i);
      if (equipment != null) {
        String name = equipment.getName();
        if (name == null || name.isEmpty()) {
          name = "unit[" + i + "]";
        }
        results.put(name, equipment.validateSetup());
      }
    }

    return results;
  }

  /**
   * Checks if the process system is ready to run.
   *
   * <p>
   * Convenience method that returns true if validateSetup() finds no critical errors.
   * </p>
   *
   * @return true if process system passes validation, false otherwise
   */
  public boolean isReadyToRun() {
    return validateSetup().isValid();
  }

  /**
   * Validates the process setup and returns a structured SimulationResult.
   *
   * <p>
   * Converts ValidationResult issues into SimulationResult.ErrorDetail objects for web API consumption. Returns a
   * success result if no critical errors are found.
   * </p>
   *
   * @return a SimulationResult with validation errors or success status
   */
  public SimulationResult validateAndReport() {
    neqsim.util.validation.ValidationResult valResult = validateSetup();
    List<SimulationResult.ErrorDetail> errorDetails = new ArrayList<>();
    List<String> warningMessages = new ArrayList<>();

    for (neqsim.util.validation.ValidationResult.ValidationIssue issue : valResult.getIssues()) {
      if (issue.getSeverity() == neqsim.util.validation.ValidationResult.Severity.CRITICAL) {
        errorDetails.add(new SimulationResult.ErrorDetail(
            "VALIDATION_" + issue.getCategory().toUpperCase().replace('.', '_'), issue.getMessage(),
            issue.getCategory().contains(".") ? issue.getCategory().split("\\.")[0] : null, issue.getRemediation()));
      } else {
        warningMessages.add(issue.toString());
      }
    }

    if (!errorDetails.isEmpty()) {
      return SimulationResult.failure(this, errorDetails, warningMessages);
    }
    return SimulationResult.success(this, null, warningMessages);
  }

  /**
   * Runs the process system and returns a structured SimulationResult.
   *
   * <p>
   * Validates the setup first, then runs the simulation. Returns a structured result containing the full JSON report on
   * success, or detailed errors on failure. Designed for web API integration.
   * </p>
   *
   * @return a SimulationResult with the simulation report or errors
   */
  public SimulationResult runAndReport() {
    // Validate first
    SimulationResult validation = validateAndReport();
    if (validation.isError()) {
      return validation;
    }

    List<String> warningMessages = new ArrayList<>(validation.getWarnings());

    try {
      run();
      String report = getReport_json();
      return SimulationResult.success(this, report, warningMessages);
    } catch (Exception e) {
      List<SimulationResult.ErrorDetail> errorDetails = new ArrayList<>();
      errorDetails.add(new SimulationResult.ErrorDetail("SIMULATION_ERROR", "Simulation failed: " + e.getMessage(),
          null, "Check equipment configuration, fluid definitions, and stream connections"));
      return SimulationResult.failure(this, errorDetails, warningMessages);
    }
  }

  /**
   * removeUnit.
   *
   * @param name a {@link java.lang.String} object
   */
  public synchronized void removeUnit(String name) {
    for (int i = 0; i < unitOperations.size(); i++) {
      if (unitOperations.get(i).getName().equals(name)) {
        unitOperations.remove(i);
        invalidateStructureCaches();
      }
    }
  }

  /**
   * clearAll.
   */
  public synchronized void clearAll() {
    unitOperations.clear();
    invalidateStructureCaches();
  }

  /**
   * clear.
   */
  public synchronized void clear() {
    unitOperations = new ArrayList<ProcessEquipmentInterface>(0);
    invalidateStructureCaches();
  }

  /**
   * setFluid.
   *
   * @param fluid1 a {@link neqsim.thermo.system.SystemInterface} object
   * @param fluid2 a {@link neqsim.thermo.system.SystemInterface} object
   * @param addNewComponents a boolean
   */
  public void setFluid(SystemInterface fluid1, SystemInterface fluid2, boolean addNewComponents) {
    fluid1.setEmptyFluid();
    boolean addedComps = false;
    for (int i = 0; i < fluid2.getNumberOfComponents(); i++) {
      if (fluid1.getPhase(0).hasComponent(fluid2.getComponent(i).getName())) {
        fluid1.addComponent(fluid2.getComponent(i).getName(), fluid2.getComponent(i).getNumberOfmoles());
      } else {
        if (addNewComponents) {
          addedComps = true;
          if (fluid2.getComponent(i).isIsTBPfraction() || fluid2.getComponent(i).isIsPlusFraction()) {
            fluid1.addTBPfraction(fluid2.getComponent(i).getName(), fluid2.getComponent(i).getNumberOfmoles(),
                fluid2.getComponent(i).getMolarMass(), fluid2.getComponent(i).getNormalLiquidDensity());
          } else {
            fluid1.addComponent(fluid2.getComponent(i).getName(), fluid2.getComponent(i).getNumberOfmoles());
          }
        }
      }
    }
    if (addedComps) {
      fluid1.createDatabase(true);
    }
    fluid1.init(0);
    fluid1.setTemperature(fluid2.getTemperature());
    fluid1.setPressure(fluid2.getPressure());
  }

  /**
   * setFluid.
   *
   * @param fluid1 a {@link neqsim.thermo.system.SystemInterface} object
   * @param fluid2 a {@link neqsim.thermo.system.SystemInterface} object
   */
  public void setFluid(SystemInterface fluid1, SystemInterface fluid2) {
    fluid1.setEmptyFluid();
    boolean addedComps = false;
    for (int i = 0; i < fluid2.getNumberOfComponents(); i++) {
      if (fluid1.getPhase(0).hasComponent(fluid2.getComponent(i).getName())) {
        fluid1.addComponent(fluid2.getComponent(i).getName(), fluid2.getComponent(i).getNumberOfmoles());
      } else {
        addedComps = true;
        if (fluid2.getComponent(i).isIsTBPfraction() || fluid2.getComponent(i).isIsPlusFraction()) {
          fluid1.addTBPfraction(fluid2.getComponent(i).getName(), fluid2.getComponent(i).getNumberOfmoles(),
              fluid2.getComponent(i).getMolarMass(), fluid2.getComponent(i).getNormalLiquidDensity());
        } else {
          fluid1.addComponent(fluid2.getComponent(i).getName(), fluid2.getComponent(i).getNumberOfmoles());
        }
      }
    }
    if (addedComps) {
      fluid1.createDatabase(true);
    }
    fluid1.init(0);
    fluid1.setTemperature(fluid2.getTemperature());
    fluid1.setPressure(fluid2.getPressure());
  }

  /**
   * Runs this process in a separate thread using the global NeqSim thread pool.
   *
   * <p>
   * This method submits the process to the shared {@link neqsim.util.NeqSimThreadPool} and returns a
   * {@link java.util.concurrent.Future} that can be used to monitor completion, cancel the task, or retrieve any
   * exceptions that occurred.
   * </p>
   *
   * @return a {@link java.util.concurrent.Future} representing the pending completion of the task
   * @see neqsim.util.NeqSimThreadPool
   */
  public java.util.concurrent.Future<?> runAsTask() {
    return neqsim.util.NeqSimThreadPool.submit(this);
  }

  /**
   * Runs the process system using the optimal execution strategy based on topology analysis.
   *
   * <p>
   * This method automatically selects the best execution mode:
   * </p>
   * <ul>
   * <li>For acyclic processes: uses dependency-aware parallel execution</li>
   * <li>For processes with explicit recycles: uses hybrid iterative execution</li>
   * <li>For feedback loops without explicit recycles: iterates sequentially to stable outlet states</li>
   * </ul>
   *
   * <p>
   * This is the recommended method for most use cases as it provides the best performance without requiring manual
   * configuration.
   * </p>
   */
  public void runOptimized() {
    runOptimized(UUID.randomUUID());
  }

  /**
   * Runs the process system using the optimal execution strategy based on topology analysis.
   *
   * <p>
   * This method automatically selects the best execution mode:
   * </p>
   * <ul>
   * <li>For processes with adjusters: sequential execution (adjusters modify upstream variables and read downstream
   * targets, creating implicit feedback loops)</li>
   * <li>For processes with recycles (no adjusters): hybrid feed-forward parallelism and iterative convergence</li>
   * <li>For cyclic topology without explicit recycles: sequential outlet-state convergence</li>
   * <li>For feed-forward processes, including multi-input equipment: dependency-aware dataflow for sufficiently wide
   * topologies, otherwise level-based parallel execution</li>
   * </ul>
   *
   * @param id calculation identifier for tracking
   */
  public void runOptimized(UUID id) {
    enterRunScope();
    try {
      // The concrete method selected below applies flowsheet-wide settings and
      // performs the active-state reset when runOptimized() is called directly.
      // When run() delegates here, its outer run scope already performed the
      // active-state reset, so repeating preparation in this dispatcher is wasteful.
      if (hasAdjusters()) {
        // Adjusters create implicit feedback loops via signal connections and
        // iterate on a target variable. The graph partitioner cannot represent
        // that iterative coupling, so adjuster-containing systems must run
        // sequentially to ensure correct evaluation order.
        runSequential(id);
      } else if (hasRecycleFlowCoordinators()) {
        // A recycle flow coordinator reads a valve result and writes the associated
        // splitter specification. That signal dependency is not represented by stream
        // connectivity, so preserving flowsheet insertion order is required.
        runSequential(id);
      } else if (hasRecycles()) {
        // Process has Recycle units. runHybrid() parallelises feed-forward levels
        // before the first recycle level, then runs the iterative section in
        // insertion order using the same needRecalculation() guard as
        // runSequential(), so the fixed point should match. If hybrid throws
        // InterruptedException, fall back to sequential.
        try {
          runHybrid(id);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          logger.warn("Hybrid execution interrupted, falling back to sequential");
          runSequential(id);
        }
      } else if (hasImplicitRecycleLoops()) {
        // Recuperators can form thermal feedback through downstream equipment without
        // an explicit Recycle. A single pass over a graph tear leaves stale products.
        runSequential(id);
      } else {
        // Feed-forward process. For larger, genuinely wide flowsheets use dataflow
        // scheduling (no level barriers, units fire as soon as predecessors
        // complete). Multi-input equipment is safe because the dataflow plan uses
        // the same predecessor graph and shared-input grouping as runParallel().
        // Serial plans cannot benefit from futures, and small trees do not
        // amortize their overhead.
        try {
          if (shouldUseDataflowExecution()) {
            runDataflow(id);
          } else {
            runParallel(id);
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          logger.warn("Parallel execution interrupted, falling back to sequential");
          runSequential(id);
        }
      }
    } finally {
      exitRunScope();
    }
  }

  /**
   * Returns whether this feed-forward process is wide enough to amortize dataflow scheduling.
   *
   * @return true when the cached plan contains useful parallel tasks and meets the size threshold
   */
  private boolean shouldUseDataflowExecution() {
    return unitOperations.size() >= DATAFLOW_UNIT_THRESHOLD && getCachedDataflowPlan().hasParallelTasks;
  }

  /**
   * Creates a runtime exception for a failed unit operation run and logs the failure with unit context.
   *
   * @param unit the unit operation that failed
   * @param cause the exception thrown by the unit operation
   * @return runtime exception containing the unit name and original cause
   */
  private RuntimeException createUnitRunException(ProcessEquipmentInterface unit, Exception cause) {
    String unitName = unit == null ? "<unknown>" : unit.getName();
    String unitType = unit == null ? null : unit.getClass().getSimpleName();
    if (lastRunStatus != null) {
      lastRunStatus.recordFailure(unitName, unitType, cause.getMessage());
    }
    logger.error("equipment: " + unitName + " error: " + cause.getMessage(), cause);
    publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.ERROR, unitName,
        "Unit error: " + cause.getMessage(), ProcessEvent.Severity.ERROR));
    return new RuntimeException("Failed to run unit operation " + unitName, cause);
  }

  /**
   * Converts an execution exception from a worker thread into the original runtime failure when possible.
   *
   * @param mode the execution mode that failed
   * @param exception the execution exception returned by the worker future
   * @return runtime exception to propagate to the process caller
   */
  private RuntimeException createWorkerExecutionException(String mode,
      java.util.concurrent.ExecutionException exception) {
    Throwable cause = exception.getCause();
    if (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) {
      cause = cause.getCause();
    }
    if (cause instanceof RuntimeException) {
      return (RuntimeException) cause;
    }
    return new RuntimeException(mode + " execution failed", cause == null ? exception : cause);
  }

  /**
   * Checks if the process contains any Adjuster units that require iterative convergence.
   *
   * @return true if there are Adjuster units in the process
   */
  public boolean hasAdjusters() {
    if (cachedHasAdjusters != null) {
      return cachedHasAdjusters;
    }
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Adjuster || unit instanceof MultiVariableAdjuster) {
        cachedHasAdjusters = true;
        return true;
      }
    }
    cachedHasAdjusters = false;
    return false;
  }

  /**
   * Checks if the process contains any Calculator units.
   *
   * <p>
   * Calculator units read input streams and write to an output stream property using signal connections rather than
   * physical stream connections. They create implicit feedback loops that the graph-based partitioner does not detect,
   * so parallel execution cannot place them correctly.
   * </p>
   *
   * @return true if there are any Calculator units in the process
   */
  public boolean hasCalculators() {
    if (cachedHasCalculators != null) {
      return cachedHasCalculators;
    }
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Calculator) {
        cachedHasCalculators = true;
        return true;
      }
    }
    cachedHasCalculators = false;
    return false;
  }

  /**
   * Checks if the process contains any Recycle units.
   *
   * <p>
   * This method directly checks for Recycle units in the process, which is more reliable than graph-based cycle
   * detection for determining if iterative execution is needed.
   * </p>
   *
   * @return true if there are Recycle units in the process
   */
  public boolean hasRecycles() {
    if (cachedHasRecycles != null) {
      return cachedHasRecycles;
    }
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Recycle) {
        cachedHasRecycles = true;
        return true;
      }
    }
    cachedHasRecycles = false;
    return false;
  }

  /**
   * Closes every feedback loop that has no {@link Recycle} with an automatically inserted one.
   *
   * <p>
   * Loops are found as strongly connected components of the flowsheet graph. For each one the inlet with the smallest
   * recycle ratio is swapped for a tear stream seeded from the current loop stream, and a {@code Recycle} tuned for
   * fast and stable convergence is registered to close it. The flowsheet is run once first when its streams have no
   * fluid yet, so the tear streams start from a physical state; calling this again is a no-op for loops that are
   * already closed.
   * </p>
   *
   * @return the recycles created
   */
  public List<Recycle> makeRecycles() {
    return makeRecycles(AutoRecycleBuilder.DEFAULT_TOLERANCE);
  }

  /**
   * Closes every feedback loop that has no {@link Recycle} with an automatically inserted one.
   *
   * @param tolerance relative tear tolerance for the created recycles, must be positive
   * @return the recycles created
   */
  public List<Recycle> makeRecycles(double tolerance) {
    if (autoRecycleInProgress) {
      return new ArrayList<Recycle>();
    }
    autoRecycleInProgress = true;
    try {
      if (needsSeedRun()) {
        run();
      }
      return AutoRecycleBuilder.insertRecycles(this, tolerance);
    } finally {
      autoRecycleInProgress = false;
    }
  }

  /**
   * Whether {@link #run()} closes implicit feedback loops with generated recycles before executing.
   *
   * @return true when automatic recycle insertion is enabled
   */
  public boolean isAutoRecycles() {
    return autoRecycles;
  }

  /**
   * Enables automatic recycle insertion on {@link #run()}.
   *
   * <p>
   * With this enabled the caller no longer has to run the flowsheet, call {@link #makeRecycles()} and run again: the
   * first {@code run()} that sees a loop without a {@code Recycle} seeds and closes it, and every later run uses the
   * generated tear. Disabled by default, because inserting a tear changes how an existing flowsheet iterates.
   * </p>
   *
   * @param autoRecycles true to close implicit loops automatically
   */
  public void setAutoRecycles(boolean autoRecycles) {
    this.autoRecycles = autoRecycles;
  }

  /**
   * Checks whether the flowsheet still has streams without a fluid, which a tear stream cannot be seeded from.
   *
   * @return true when at least one outlet stream has no fluid yet
   */
  private boolean needsSeedRun() {
    for (ProcessEquipmentInterface unit : unitOperations) {
      for (StreamInterface outlet : unit.getOutletStreams()) {
        if (outlet != null && outlet.getFluid() == null) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Closes implicit loops before a run when automatic recycle insertion is enabled.
   *
   * <p>
   * The analysis is redone on every run rather than cached, because rewiring a stream into an existing mixer is
   * invisible to the structure caches. It costs one graph build and one strongly-connected-component pass, which is
   * negligible next to the thermodynamics of the run itself.
   * </p>
   */
  private void applyAutoRecycles() {
    if (autoRecycles && !autoRecycleInProgress) {
      makeRecycles();
    }
  }

  /**
   * Detects feedback loops that have no explicit recycle convergence controller.
   *
   * @return true for cyclic stream topology without Recycle equipment
   */
  private boolean hasImplicitRecycleLoops() {
    if (hasRecycles() || !hasRecycleLoops()) {
      return false;
    }
    // The full graph also contains adjuster/calculator signal feedback. Only
    // physical stream dependencies require implicit outlet-state convergence.
    ProcessGraph graph = buildGraph();
    Map<ProcessNode, Integer> incoming = new IdentityHashMap<>();
    Deque<ProcessNode> ready = new LinkedList<>();
    for (ProcessNode node : graph.getNodes()) {
      incoming.put(node, 0);
    }
    for (ProcessEdge edge : graph.getEdges()) {
      if (edge.getEdgeType() == ProcessEdge.EdgeType.MATERIAL) {
        incoming.put(edge.getTarget(), incoming.get(edge.getTarget()) + 1);
      }
    }
    for (ProcessNode node : graph.getNodes()) {
      if (incoming.get(node) == 0) {
        ready.add(node);
      }
    }
    int visited = 0;
    while (!ready.isEmpty()) {
      ProcessNode node = ready.removeFirst();
      visited++;
      for (ProcessEdge edge : node.getOutgoingEdges()) {
        if (edge.getEdgeType() == ProcessEdge.EdgeType.MATERIAL) {
          ProcessNode target = edge.getTarget();
          int remaining = incoming.get(target) - 1;
          incoming.put(target, remaining);
          if (remaining == 0) {
            ready.add(target);
          }
        }
      }
    }
    return visited < graph.getNodes().size();
  }

  /**
   * Captures outlet states after a complete pass through an implicit feedback loop.
   *
   * @param executionOrder units evaluated in this pass
   * @return independent fluid snapshots keyed by stream identity
   */
  private Map<StreamInterface, SystemInterface> captureImplicitRecycleState(
      List<ProcessEquipmentInterface> executionOrder) {
    Map<StreamInterface, SystemInterface> states = new IdentityHashMap<>();
    for (ProcessEquipmentInterface unit : executionOrder) {
      for (StreamInterface outlet : unit.getOutletStreams()) {
        if (outlet != null && outlet.getFluid() != null && !states.containsKey(outlet)) {
          states.put(outlet, outlet.getFluid().clone());
        }
      }
    }
    return states;
  }

  /**
   * Checks thermal state and every component flow, including downstream products, between complete passes.
   *
   * @param previous previous pass, or null before the first pass
   * @param current current pass
   * @return true when all finite states agree within the implicit-loop tolerances
   */
  private boolean implicitRecycleStatesMatch(Map<StreamInterface, SystemInterface> previous,
      Map<StreamInterface, SystemInterface> current) {
    if (previous == null || previous.size() != current.size() || current.isEmpty()) {
      return false;
    }
    for (Map.Entry<StreamInterface, SystemInterface> entry : current.entrySet()) {
      SystemInterface before = previous.get(entry.getKey());
      SystemInterface after = entry.getValue();
      if (before == null || before.getNumberOfComponents() != after.getNumberOfComponents()
          || !implicitRecycleValueMatches(before.getTemperature(), after.getTemperature(), 1e-7)
          || !implicitRecycleValueMatches(before.getPressure(), after.getPressure(), 1e-8)
          || !implicitRecycleValueMatches(before.getEnthalpy(), after.getEnthalpy(), 1e-5)) {
        return false;
      }
      for (int i = 0; i < after.getNumberOfComponents(); i++) {
        if (!before.getComponent(i).getComponentName().equals(after.getComponent(i).getComponentName())
            || !implicitRecycleValueMatches(before.getComponent(i).getNumberOfmoles(),
                after.getComponent(i).getNumberOfmoles(), 1e-10)) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Compares finite values using a relative tolerance of 1e-8 and a quantity-specific absolute floor.
   *
   * @param before previous value
   * @param after current value
   * @param absoluteTolerance tolerance near zero in the native SI-based quantity
   * @return true when the values agree
   */
  private boolean implicitRecycleValueMatches(double before, double after, double absoluteTolerance) {
    return Double.isFinite(before) && Double.isFinite(after)
        && Math.abs(before - after) <= absoluteTolerance + 1e-8 * Math.max(Math.abs(before), Math.abs(after));
  }

  /**
   * Checks whether the process contains recycle flow coordinators that require insertion-order execution.
   *
   * @return true if at least one {@link RecycleFlowCoordinator} is present
   */
  public boolean hasRecycleFlowCoordinators() {
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof RecycleFlowCoordinator) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks if the process contains any multi-input equipment.
   *
   * <p>
   * Multi-input equipment (Mixer, Manifold, TurboExpanderCompressor, Ejector, HeatExchanger, MultiStreamHeatExchanger)
   * requires dependency-aware execution to ensure correct mass balance. Parallel and dataflow execution preserve inlet
   * ordering and serialize consumers that share the same mutable stream object.
   * </p>
   *
   * @return true if there are multi-input equipment units in the process
   */
  public boolean hasMultiInputEquipment() {
    if (cachedHasMultiInput != null) {
      return cachedHasMultiInput;
    }
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof MixerInterface || unit instanceof Manifold || unit instanceof TurboExpanderCompressor
          || unit instanceof Ejector || unit instanceof HeatExchanger
          || unit instanceof MultiStreamHeatExchangerInterface || unit instanceof FurnaceBurner
          || unit instanceof FlareStack) {
        cachedHasMultiInput = true;
        return true;
      }
      // Check if Separator has multiple input streams (uses internal mixer)
      if (unit instanceof neqsim.process.equipment.separator.Separator) {
        neqsim.process.equipment.separator.Separator sep = (neqsim.process.equipment.separator.Separator) unit;
        if (sep.numberOfInputStreams > 1) {
          cachedHasMultiInput = true;
          return true;
        }
      }
      // Check if Tank has multiple input streams (uses internal mixer like
      // Separator).
      // Use the generic inlet-streams API instead of reflection on a private field.
      if (unit instanceof neqsim.process.equipment.tank.Tank) {
        try {
          java.util.List<neqsim.process.equipment.stream.StreamInterface> inlets = unit.getInletStreams();
          if (inlets != null && inlets.size() > 1) {
            cachedHasMultiInput = true;
            return true;
          }
        } catch (Exception e) {
          // Fall through - conservative default (no multi-input)
        }
      }
      // Generic fallback: any equipment reporting 2+ inlet streams via the
      // interface method is treated as multi-input. This catches future
      // equipment classes without requiring edits here.
      try {
        java.util.List<neqsim.process.equipment.stream.StreamInterface> inlets = unit.getInletStreams();
        if (inlets != null && inlets.size() > 1) {
          cachedHasMultiInput = true;
          return true;
        }
      } catch (Exception e) {
        // Conservative default - fall through to next unit
      }
    }
    cachedHasMultiInput = false;
    return false;
  }

  /**
   * Returns the cached grouped level plan used by parallel and dataflow execution.
   *
   * @return grouped process-node levels
   */
  private List<List<List<ProcessNode>>> getCachedParallelPlan() {
    if (cachedParallelPlan == null) {
      ProcessGraph graph = buildGraph();
      ProcessGraph.ParallelPartition partition = graph.partitionForParallelExecution();
      List<List<List<ProcessNode>>> plan = new ArrayList<>();
      for (List<ProcessNode> level : partition.getLevels()) {
        if (level.size() <= 1) {
          List<List<ProcessNode>> singleGroup = new ArrayList<>();
          singleGroup.add(level);
          plan.add(singleGroup);
        } else {
          List<List<ProcessNode>> groups = groupNodesBySharedInputStreams(level);
          Collections.sort(groups, new Comparator<List<ProcessNode>>() {
            @Override
            public int compare(List<ProcessNode> left, List<ProcessNode> right) {
              return Integer.compare(left.get(0).getIndex(), right.get(0).getIndex());
            }
          });
          plan.add(groups);
        }
      }
      cachedParallelPlan = plan;
    }
    return cachedParallelPlan;
  }

  /**
   * Returns the cached dataflow task graph for topology-stable repeated runs.
   *
   * @return dataflow execution plan
   */
  private DataflowExecutionPlan getCachedDataflowPlan() {
    if (cachedDataflowPlan != null) {
      return cachedDataflowPlan;
    }

    List<List<ProcessNode>> tasks = new ArrayList<>();
    boolean hasParallelTasks = false;
    for (List<List<ProcessNode>> level : getCachedParallelPlan()) {
      if (level.size() > 1) {
        hasParallelTasks = true;
      }
      tasks.addAll(level);
    }

    Map<ProcessNode, Integer> nodeToTaskIndex = new IdentityHashMap<>();
    for (int i = 0; i < tasks.size(); i++) {
      for (ProcessNode node : tasks.get(i)) {
        nodeToTaskIndex.put(node, i);
      }
    }

    List<java.util.Set<Integer>> taskPredecessors = new ArrayList<>(tasks.size());
    for (int i = 0; i < tasks.size(); i++) {
      java.util.Set<Integer> predSet = new java.util.HashSet<>();
      for (ProcessNode node : tasks.get(i)) {
        for (ProcessEdge edge : node.getIncomingEdges()) {
          if (edge.isBackEdge()) {
            continue;
          }
          Integer srcTask = nodeToTaskIndex.get(edge.getSource());
          if (srcTask != null && srcTask != i) {
            predSet.add(srcTask);
          }
        }
      }
      taskPredecessors.add(predSet);
    }

    cachedDataflowPlan = new DataflowExecutionPlan(tasks, taskPredecessors, hasParallelTasks);
    return cachedDataflowPlan;
  }

  /**
   * Returns the cached split between feed-forward and iterative recycle execution.
   *
   * @return hybrid execution plan
   */
  private HybridExecutionPlan getCachedHybridPlan() {
    if (cachedHybridPlan != null) {
      return cachedHybridPlan;
    }

    ProcessGraph graph = buildGraph();
    ProcessGraph.ParallelPartition partition = graph.partitionForParallelExecution();
    java.util.Set<ProcessNode> recycleNodes = graph.getNodesInRecycleLoops();
    List<List<ProcessNode>> levels = partition.getLevels();

    int firstRecycleLevel = -1;
    int firstAdjusterLevel = -1;
    List<List<List<ProcessNode>>> feedForwardLevelGroups = new ArrayList<>();

    for (int levelIdx = 0; levelIdx < levels.size(); levelIdx++) {
      List<ProcessNode> level = levels.get(levelIdx);
      boolean hasRecycleUnit = false;
      boolean hasAdjusterUnit = false;
      for (ProcessNode node : level) {
        if (recycleNodes.contains(node)) {
          hasRecycleUnit = true;
        }
        if (node.getEquipment() instanceof Adjuster) {
          hasAdjusterUnit = true;
        }
      }
      if (hasRecycleUnit && firstRecycleLevel < 0) {
        firstRecycleLevel = levelIdx;
      }
      if (hasAdjusterUnit && firstAdjusterLevel < 0) {
        firstAdjusterLevel = levelIdx;
      }
      if (hasRecycleUnit || hasAdjusterUnit) {
        break;
      }
      if (level.size() <= 1) {
        feedForwardLevelGroups.add(Collections.singletonList(level));
      } else {
        feedForwardLevelGroups.add(groupNodesBySharedInputStreams(level));
      }
    }

    int firstIterativeLevel = -1;
    if (firstRecycleLevel >= 0 && firstAdjusterLevel >= 0) {
      firstIterativeLevel = Math.min(firstRecycleLevel, firstAdjusterLevel);
    } else if (firstRecycleLevel >= 0) {
      firstIterativeLevel = firstRecycleLevel;
    } else if (firstAdjusterLevel >= 0) {
      firstIterativeLevel = firstAdjusterLevel;
    }

    List<ProcessEquipmentInterface> iterativeSection = new ArrayList<>();
    if (firstIterativeLevel >= 0) {
      // Identity based: the traversal must treat each unit as a distinct node regardless of any
      // future equality semantics, so membership is decided by object identity only.
      java.util.Set<ProcessEquipmentInterface> iterativeSet = java.util.Collections
          .newSetFromMap(new IdentityHashMap<ProcessEquipmentInterface, Boolean>());
      for (int levelIdx = firstIterativeLevel; levelIdx < levels.size(); levelIdx++) {
        for (ProcessNode node : levels.get(levelIdx)) {
          iterativeSet.add(node.getEquipment());
        }
      }
      for (ProcessEquipmentInterface unit : unitOperations) {
        if (iterativeSet.contains(unit)) {
          iterativeSection.add(unit);
        }
      }
      iterativeSection = reorderRecyclesWithinSCCs(iterativeSection);
    }

    List<ProcessEquipmentInterface> postRecycleSection = new ArrayList<>();
    if (deferPostRecycleUnits && !iterativeSection.isEmpty()) {
      postRecycleSection = findPostRecycleSection(graph, iterativeSection);
      if (!postRecycleSection.isEmpty()) {
        java.util.Set<ProcessEquipmentInterface> deferred = java.util.Collections
            .newSetFromMap(new IdentityHashMap<ProcessEquipmentInterface, Boolean>());
        deferred.addAll(postRecycleSection);
        List<ProcessEquipmentInterface> loopSection = new ArrayList<>();
        for (ProcessEquipmentInterface unit : iterativeSection) {
          if (!deferred.contains(unit)) {
            loopSection.add(unit);
          }
        }
        iterativeSection = loopSection;
      }
    }

    cachedHybridPlan = new HybridExecutionPlan(feedForwardLevelGroups, iterativeSection, postRecycleSection,
        executionOrderLag(iterativeSection), executionOrderLag(postRecycleSection));
    return cachedHybridPlan;
  }

  /**
   * Counts the extra passes needed before every unit in an execution order has seen the current tear streams.
   *
   * <p>
   * A unit that runs before the unit producing its inlet reads the result of the previous pass. A recycle fed by such a
   * unit can then compare two old states and look converged although the loop balance is open. The count is the largest
   * number of such delayed connections on any path through the order. It is zero when all units are added in
   * calculation order. Connections from a {@link Recycle} are the intended tears and are not counted.
   * </p>
   *
   * @param order units in the order they are run in each pass
   * @return number of delayed connections on the worst path
   */
  private int executionOrderLag(List<ProcessEquipmentInterface> order) {
    if (order.size() < 2) {
      return 0;
    }
    Map<ProcessEquipmentInterface, Integer> positions = new IdentityHashMap<>();
    for (int position = 0; position < order.size(); position++) {
      positions.put(order.get(position), position);
    }
    Map<ProcessNode, Integer> lags = new IdentityHashMap<>();
    int worst = 0;
    for (ProcessNode node : buildGraph().getNodes()) {
      if (positions.containsKey(node.getEquipment())) {
        worst = Math.max(worst, executionOrderLag(node, positions, lags));
      }
    }
    return worst;
  }

  /**
   * Counts the delayed connections on the worst path that ends in one unit.
   *
   * @param node unit to evaluate
   * @param positions position of every unit in the execution order
   * @param lags results of earlier evaluations; a unit under evaluation has the value -1
   * @return number of delayed connections upstream of the unit
   */
  private static int executionOrderLag(ProcessNode node, Map<ProcessEquipmentInterface, Integer> positions,
      Map<ProcessNode, Integer> lags) {
    Integer known = lags.get(node);
    if (known != null) {
      // A loop without a recycle has no calculation order; the connection that closes it is ignored.
      return Math.max(0, known);
    }
    lags.put(node, -1);
    int position = positions.get(node.getEquipment());
    int lag = 0;
    for (ProcessEdge edge : node.getIncomingEdges()) {
      ProcessNode source = edge.getSource();
      Integer sourcePosition = source == null ? null : positions.get(source.getEquipment());
      if (edge.getEdgeType() != ProcessEdge.EdgeType.MATERIAL || sourcePosition == null
          || source.getEquipment() instanceof Recycle || Integer.valueOf(-1).equals(lags.get(source))) {
        continue;
      }
      lag = Math.max(lag, executionOrderLag(source, positions, lags) + (sourcePosition > position ? 1 : 0));
    }
    lags.put(node, lag);
    return lag;
  }

  /**
   * Exact equipment classes that are known to exchange information only through their process streams. Only flowsheet
   * sections built entirely from these classes are eligible for post-recycle deferral.
   */
  private static final java.util.Set<Class<?>> STREAM_ONLY_EQUIPMENT = new java.util.HashSet<Class<?>>(
      java.util.Arrays.<Class<?>>asList(neqsim.process.equipment.stream.Stream.class,
          neqsim.process.equipment.separator.Separator.class,
          neqsim.process.equipment.separator.ThreePhaseSeparator.class,
          neqsim.process.equipment.separator.GasScrubber.class, neqsim.process.equipment.mixer.Mixer.class,
          neqsim.process.equipment.mixer.StaticMixer.class, neqsim.process.equipment.splitter.Splitter.class,
          neqsim.process.equipment.valve.ThrottlingValve.class, neqsim.process.equipment.heatexchanger.Heater.class,
          neqsim.process.equipment.heatexchanger.Cooler.class, neqsim.process.equipment.compressor.Compressor.class,
          neqsim.process.equipment.pump.Pump.class, neqsim.process.equipment.expander.Expander.class));

  /**
   * Identifies stationary recycle components after the first physical pass. A shared upstream feed is fixed during
   * iteration and a downstream mixer cannot affect its suppliers. A path from another iterative component, however, can
   * still change the inlet on a later pass.
   *
   * @param section hybrid units in execution order
   * @return equipment that can be omitted for the rest of this invocation, compared by identity
   */
  private java.util.Set<ProcessEquipmentInterface> stationaryRecycleUnits(List<ProcessEquipmentInterface> section) {
    // Compressor deferral finishes its units outside the pass loop and a product tolerance replaces the bulk recycle
    // criteria. Neither has been qualified together with omitted loops. Registered controllers are not process units,
    // so the equipment check below cannot see what they change.
    if (!deferPostRecycleUnits || deferLoopCompressors || recycleController.isUseCoordinatedAcceleration()
        || !recycleController.getToleranceProducts().isEmpty()
        || (controllerDevices != null && !controllerDevices.isEmpty())) {
      return Collections.emptySet();
    }
    Map<ProcessEquipmentInterface, Integer> order = new IdentityHashMap<>();
    int recycles = 0;
    int priority = 0;
    for (int i = 0; i < section.size(); i++) {
      ProcessEquipmentInterface unit = section.get(i);
      if (unit instanceof Recycle) {
        Recycle recycle = (Recycle) unit;
        if (unit.getClass() != Recycle.class || recycle.isAdaptiveAcceleration() || recycle.isFlowAcceleration()
            || recycle.getAccelerationMethod() != neqsim.process.equipment.util.AccelerationMethod.DIRECT_SUBSTITUTION
            || (recycles > 0 && priority != recycle.getPriority())) {
          return Collections.emptySet();
        }
        priority = recycle.getPriority();
        recycles++;
      }
      order.put(unit, i);
    }
    if (recycles < 2) {
      return Collections.emptySet();
    }

    ProcessGraph graph = buildGraph();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if ((unit.getClass() != Recycle.class && !STREAM_ONLY_EQUIPMENT.contains(unit.getClass()))
          || graph.getNode(unit) == null || ((ProcessEquipmentBaseClass) unit).isSetEnergyStream()) {
        return Collections.emptySet();
      }
      // A stream that wraps another stream writes its flashed fluid back to it, and the graph has no edge for that.
      // With a specification other than TP the write changes the wrapped stream after its loop was judged settled.
      if (unit instanceof neqsim.process.equipment.stream.Stream && !unit.getInletStreams().isEmpty()
          && !"TP".equals(unit.getSpecification())) {
        return Collections.emptySet();
      }
    }
    for (ProcessEdge edge : graph.getEdges()) {
      if (edge.getEdgeType() != ProcessEdge.EdgeType.MATERIAL && edge.getEdgeType() != ProcessEdge.EdgeType.RECYCLE) {
        return Collections.emptySet();
      }
    }

    java.util.Set<ProcessEquipmentInterface> finished = Collections.newSetFromMap(new IdentityHashMap<>());
    ProcessGraph.SCCResult components = graph.findStronglyConnectedComponents();
    Map<ProcessNode, Integer> membership = components.getNodeToComponent();
    // The hybrid plan puts the tear last within a loop. Propagate settled inputs in actual execution
    // order. An upstream stage may share a graph level with a recycle yet have no varying inputs.
    for (ProcessEquipmentInterface unit : section) {
      ProcessNode current = graph.getNode(unit);
      List<ProcessNode> loop = components.getComponents().get(membership.get(current));
      if ((unit instanceof Recycle || loop.size() == 1) && hasStationaryInputs(loop, order, membership, finished)) {
        for (ProcessNode node : loop) {
          finished.add(node.getEquipment());
        }
      }
    }
    return finished;
  }

  /**
   * Checks a component and its directed inputs. After cutting the recycle edge, every internal producer must have run
   * before its consumer. An external input must be fixed for the rest of this solve.
   *
   * @param loop strongly connected component of the process graph
   * @param order position of each unit in the hybrid iteration
   * @param membership component index of each graph node
   * @param finished equipment that has settled earlier in this pass
   * @return true for a fixed acyclic stage or a physically confirmed single-tear loop
   */
  private boolean hasStationaryInputs(List<ProcessNode> loop, Map<ProcessEquipmentInterface, Integer> order,
      Map<ProcessNode, Integer> membership, java.util.Set<ProcessEquipmentInterface> finished) {
    Recycle tear = null;
    for (ProcessNode node : loop) {
      ProcessEquipmentInterface unit = node.getEquipment();
      Integer position = order.get(unit);
      if (position == null || !unit.isActive() || unit.isLockedInactive() || node.getIncomingEdges().isEmpty()) {
        return false;
      }
      if (unit instanceof Recycle) {
        if (tear != null) {
          return false;
        }
        tear = (Recycle) unit;
      }
      for (ProcessEdge edge : node.getIncomingEdges()) {
        ProcessNode source = edge.getSource();
        Integer predecessor = order.get(source.getEquipment());
        if (predecessor == null) {
          continue;
        }
        boolean internal = membership.get(node).equals(membership.get(source));
        if (internal && source.getEquipment() instanceof Recycle) {
          continue;
        }
        if (predecessor >= position || (!internal && !finished.contains(source.getEquipment()))) {
          return false;
        }
      }
    }
    if (loop.size() == 1) {
      return tear == null;
    }
    // The controller's accepted-state test also covers selected components and aqueous tracers, which can still move
    // while the bulk residuals are zero. It scales with the configured tolerances, so the absolute floor is kept too:
    // a loop is omitted only when another pass could not change it.
    final double floor = 1e-12;
    return tear != null && RecycleController.hasReusableAcceptedState(tear) && Math.abs(tear.getErrorFlow()) <= floor
        && Math.abs(tear.getErrorComposition()) <= floor && Math.abs(tear.getErrorTemperature()) <= floor
        && Math.abs(tear.getErrorPressure()) <= floor;
  }

  /**
   * Finds the units of the iterative section that lie downstream of every recycle loop.
   *
   * <p>
   * A unit that has no path to a {@link Recycle} cannot influence any tear stream, so re-solving it on every recycle
   * pass is wasted work: it only needs the converged loop state. Such units are returned in insertion order and are
   * solved once after the loops have converged. The deferral is deliberately conservative: it is used only when every
   * unit of the iterative section is a plain stream-connected equipment class (or a {@link Recycle}). Any controller,
   * calculator, adjuster, energy-coupled or otherwise specialised unit disables it, because such units may read or
   * write other equipment outside the stream topology.
   * </p>
   *
   * @param graph process graph of this system
   * @param iterativeSection units of the iterative section in execution order
   * @return units that can be solved once after recycle convergence, empty if deferral is not applicable
   */
  private List<ProcessEquipmentInterface> findPostRecycleSection(ProcessGraph graph,
      List<ProcessEquipmentInterface> iterativeSection) {
    List<ProcessEquipmentInterface> result = new ArrayList<>();
    java.util.Deque<ProcessNode> pending = new java.util.ArrayDeque<>();
    java.util.Set<ProcessNode> upstreamOfRecycle = java.util.Collections
        .newSetFromMap(new IdentityHashMap<ProcessNode, Boolean>());
    for (ProcessEquipmentInterface unit : iterativeSection) {
      if (unit instanceof Recycle) {
        ProcessNode node = graph.getNode(unit);
        if (node == null) {
          return result;
        }
        if (upstreamOfRecycle.add(node)) {
          pending.add(node);
        }
      } else if (!STREAM_ONLY_EQUIPMENT.contains(unit.getClass()) || graph.getNode(unit) == null) {
        return result;
      }
    }
    if (pending.isEmpty()) {
      return result;
    }
    // A product with a tolerance is read after every pass, so the units that make it must run in every pass.
    for (StreamInterface product : recycleController.getToleranceProducts()) {
      ProcessNode producer = graph.getNode(findProducer(product));
      if (producer != null && upstreamOfRecycle.add(producer)) {
        pending.add(producer);
      }
    }
    for (ProcessEdge edge : graph.getEdges()) {
      if (edge.getEdgeType() != ProcessEdge.EdgeType.MATERIAL && edge.getEdgeType() != ProcessEdge.EdgeType.RECYCLE) {
        return result;
      }
    }
    while (!pending.isEmpty()) {
      ProcessNode node = pending.poll();
      for (ProcessEdge edge : node.getIncomingEdges()) {
        ProcessNode source = edge.getSource();
        if (source != null && upstreamOfRecycle.add(source)) {
          pending.add(source);
        }
      }
    }
    for (ProcessEquipmentInterface unit : iterativeSection) {
      if (!upstreamOfRecycle.contains(graph.getNode(unit))) {
        result.add(unit);
      }
    }
    return result;
  }

  /**
   * Accepts the recycle loops when a product stream is close enough to its final flow.
   *
   * <p>
   * Use it when small return streams need many passes that no longer change the product, for example "export oil within
   * 1e-4". The remaining error is estimated from how fast the product flow changes shrink from pass to pass, so a
   * slowly creeping loop is not accepted too early. The products then replace the flow, composition and temperature
   * tolerances of each {@link Recycle}. Tolerances on pressure, selected components and aqueous tracers still apply.
   * Products can be added for several streams; all of them must converge.
   * </p>
   *
   * <p>
   * Only the listed product flows and the overall mass balance are controlled. Set tolerances for all products that
   * matter.
   * </p>
   *
   * @param product an outlet stream of a unit in this process
   * @param relativeTolerance accepted relative error of the product mass flow, for example 1e-4
   * @throws IllegalArgumentException if no unit in this process has the stream as outlet, or if the tolerance is not
   * between 0 and 1
   */
  public void setRecycleProductTolerance(StreamInterface product, double relativeTolerance) {
    if (findProducer(product) == null) {
      throw new IllegalArgumentException("Product tolerance needs an outlet stream of a unit in process " + getName());
    }
    recycleController.setProductTolerance(product, relativeTolerance);
    cachedHybridPlan = null;
  }

  /** Removes all product tolerances, so that the tolerances of each {@link Recycle} decide the convergence again. */
  public void clearRecycleProductTolerances() {
    recycleController.clearProductTolerances();
    cachedHybridPlan = null;
  }

  /**
   * Finds the unit that has a stream as outlet.
   *
   * @param stream the stream to look for, compared by identity
   * @return the unit, or null if no unit in this process produces the stream
   */
  private ProcessEquipmentInterface findProducer(StreamInterface stream) {
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit == stream) {
        return unit;
      }
      for (StreamInterface outlet : unit.getOutletStreams()) {
        if (outlet == stream) {
          return unit;
        }
      }
    }
    return null;
  }

  /**
   * Checks whether a unit is solved. A recycle also counts as solved when the loops were accepted on the products.
   *
   * @param unit the unit to check
   * @return true if the unit needs no more passes
   */
  private boolean isUnitSolved(ProcessEquipmentInterface unit) {
    return unit.solved() || (unit instanceof Recycle && recycleController.isConvergedOnProducts());
  }

  /**
   * Controls whether units located downstream of all recycle loops are solved once after recycle convergence instead of
   * on every recycle pass.
   *
   * @param defer true (default) to solve post-recycle units once after the loops have converged
   */
  public void setDeferPostRecycleUnits(boolean defer) {
    if (this.deferPostRecycleUnits != defer) {
      this.deferPostRecycleUnits = defer;
      cachedHybridPlan = null;
    }
  }

  /**
   * Returns whether units downstream of all recycle loops are solved once after recycle convergence.
   *
   * @return true if post-recycle deferral is enabled
   */
  public boolean isDeferPostRecycleUnits() {
    return deferPostRecycleUnits;
  }

  /**
   * Controls whether compressors inside recycle loops are estimated while the loops converge.
   *
   * <p>
   * It applies to a compressor with a specified outlet pressure whose gas goes to a cooler with a specified outlet
   * temperature, directly or through mixers. Such a compressor does not change the return streams, so its work is
   * calculated in the first pass and again after the loops have converged. The last pass always runs all units, so the
   * result is converged to the same tolerances as without this option. The option has no effect when the loops contain
   * units that may read the compressor outside the stream connections, such as adjusters and calculators.
   * </p>
   *
   * @param defer true to estimate these compressors during the iteration, false (default) to calculate them in each
   * pass
   */
  public void setDeferLoopCompressors(boolean defer) {
    this.deferLoopCompressors = defer;
  }

  /**
   * Returns whether compressors inside recycle loops are estimated while the loops converge.
   *
   * @return true if the option is on
   */
  public boolean isDeferLoopCompressors() {
    return deferLoopCompressors;
  }

  /**
   * Selects the compressors that are estimated in this solve.
   *
   * @param iterativeUnits units that are run in each pass, in execution order
   * @return the selection, empty if the option is off or not applicable
   */
  private LoopCompressorDeferral createLoopCompressorDeferral(List<ProcessEquipmentInterface> iterativeUnits) {
    if (!deferLoopCompressors || runStep) {
      return new LoopCompressorDeferral();
    }
    for (ProcessEquipmentInterface unit : iterativeUnits) {
      if (!(unit instanceof Recycle) && !STREAM_ONLY_EQUIPMENT.contains(unit.getClass())
          && unit.getClass() != neqsim.process.equipment.splitter.ComponentSplitter.class) {
        return new LoopCompressorDeferral();
      }
    }
    ProcessGraph graph = buildGraph();
    for (ProcessEdge edge : graph.getEdges()) {
      if (edge.getEdgeType() != ProcessEdge.EdgeType.MATERIAL && edge.getEdgeType() != ProcessEdge.EdgeType.RECYCLE) {
        return new LoopCompressorDeferral();
      }
    }
    return new LoopCompressorDeferral(graph, iterativeUnits);
  }

  /**
   * Executes grouped process nodes in one feed-forward level.
   *
   * @param levelGroups independent groups in a level
   * @param id calculation identifier
   * @throws InterruptedException if the executing thread is interrupted while running units
   */
  private void runLevelGroups(List<List<ProcessNode>> levelGroups, UUID id) throws InterruptedException {
    if (levelGroups.size() == 1) {
      for (ProcessNode node : levelGroups.get(0)) {
        ProcessEquipmentInterface unit = node.getEquipment();
        if (!(unit instanceof Setter)) {
          try {
            runUnitProfiled(unit, id);
          } catch (Exception ex) {
            throw createUnitRunException(unit, ex);
          }
        }
      }
      return;
    }

    List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
    for (List<ProcessNode> group : levelGroups) {
      final List<ProcessNode> groupToRun = group;
      final UUID calcId = id;
      futures.add(neqsim.util.NeqSimThreadPool.submit(() -> {
        for (ProcessNode node : groupToRun) {
          ProcessEquipmentInterface unit = node.getEquipment();
          if (!(unit instanceof Setter)) {
            try {
              runUnitProfiled(unit, calcId);
            } catch (Exception ex) {
              throw createUnitRunException(unit, ex);
            }
          }
        }
      }));
    }
    for (java.util.concurrent.Future<?> future : futures) {
      try {
        future.get();
      } catch (java.util.concurrent.ExecutionException ex) {
        throw createWorkerExecutionException("Parallel", ex);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        throw ex;
      }
    }
  }

  /**
   * Returns whether a unit is dirty, including a low-flow threshold that has not yet been evaluated.
   *
   * @param unit unit to inspect
   * @return true when the unit must run
   */
  private boolean needsRecalculation(ProcessEquipmentInterface unit) {
    if (unit instanceof neqsim.process.equipment.ProcessEquipmentBaseClass
        && ((neqsim.process.equipment.ProcessEquipmentBaseClass) unit).isMinimumFlowRecalculationPending()) {
      return true;
    }
    return unit.needRecalculation();
  }

  /**
   * Checks whether any non-setter unit needs recalculation after setters have been applied.
   *
   * @return true if any regular unit reports dirty state
   */
  private boolean hasUnitsNeedingRecalculation() {
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (!(unit instanceof Setter) && needsRecalculation(unit)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Marks every unit and this process system with the current calculation id.
   *
   * @param id calculation identifier
   */
  private void updateCalculationIdentifiers(UUID id) {
    for (ProcessEquipmentInterface unit : unitOperations) {
      unit.setCalculationIdentifier(id);
    }
    setCalculationIdentifier(id);
  }

  /**
   * Returns whether a recycle needs the legacy second observation before its state can be accepted.
   *
   * <p>
   * A recycle with fewer than two completed observations cannot safely call {@link Recycle#solved()}, because an
   * unconfigured recycle may not have an outlet stream yet. Previously accepted recycles are inspected before their
   * per-run iteration counters are reset so an unchanged process can reuse that accepted state.
   * </p>
   *
   * @return true when at least one recycle does not have a previously accepted state
   */
  private boolean requiresRecycleConfirmation() {
    boolean hasRecycle = false;
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Recycle) {
        hasRecycle = true;
        Recycle recycle = (Recycle) unit;
        if (recycle.getIterations() <= 1 || !recycle.solved()) {
          return true;
        }
      }
    }
    return !hasRecycle;
  }

  /**
   * Returns whether a recycle auto-deactivated during the current physical pass.
   *
   * <p>
   * A recycle that collapses below its low-flow threshold reports itself solved and clears its residuals. When the run
   * started from an accepted active recycle state, one additional process pass is still required to clear the prior
   * loop inventory from upstream equipment.
   * </p>
   *
   * @return true when at least one recycle is auto-deactivated but not explicitly locked inactive
   */
  private boolean hasAutoDeactivatedRecycle() {
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Recycle && !unit.isLockedInactive() && !unit.isActive()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Runs the process using hybrid execution strategy.
   *
   * <p>
   * This method partitions the process into:
   * </p>
   * <ul>
   * <li>Feed-forward section: Units at the beginning with no recycle dependencies - run in parallel</li>
   * <li>Recycle section: Units that are part of or depend on recycle loops - run with graph-based iteration</li>
   * </ul>
   *
   * @param id calculation identifier for tracking
   * @throws InterruptedException if thread is interrupted during parallel execution
   */
  public synchronized void runHybrid(UUID id) throws InterruptedException {
    if (hasImplicitRecycleLoops()) {
      runSequential(id);
      return;
    }
    boolean requireRecycleConfirmation = requiresRecycleConfirmation();
    resetActiveStates();
    applyFlowsheetWideSettings();
    HybridExecutionPlan plan = getCachedHybridPlan();

    // Run setters first (sequential, they set conditions)
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Setter) {
        unit.run(id);
      }
    }

    for (List<List<ProcessNode>> levelGroups : plan.feedForwardLevelGroups) {
      runLevelGroups(levelGroups, id);
    }

    if (!plan.iterativeSection.isEmpty()) {
      // Initialize recycle controller for these units
      recycleController.clear();
      for (ProcessEquipmentInterface unit : plan.iterativeSection) {
        if (unit instanceof Recycle) {
          recycleController.addRecycle((Recycle) unit);
        }
      }
      recycleController.init();

      // Iterate until convergence
      java.util.Set<ProcessEquipmentInterface> finished = Collections.emptySet();
      boolean isConverged = true;
      int iter = 0;
      int settledPasses = 0;
      double bestRecycleError = Double.POSITIVE_INFINITY;
      int recycleNoProgress = 0;
      final RunBudget loopBudget = budget();
      final RunBudget.StallTracker stallTracker = loopBudget.newStallTracker();
      final LoopCompressorDeferral compressorDeferral = createLoopCompressorDeferral(plan.iterativeSection);
      do {
        iter++;
        lastRunPasses = iter;
        isConverged = true;

        for (ProcessEquipmentInterface unit : plan.iterativeSection) {
          if (Thread.currentThread().isInterrupted()) {
            logger.debug("Process simulation was interrupted, exiting runHybrid()..." + getName());
            break;
          }
          if (loopBudget.checkStop(null)) {
            break;
          }
          if (finished.contains(unit)) {
            continue;
          }
          if (!(unit instanceof Recycle)) {
            try {
              if (!compressorDeferral.estimate(unit, iter, id)
                  && (compressorDeferral.mustRun(unit) || iter == 1 || needsRecalculation(unit))) {
                runUnitProfiled(unit, id);
              }
            } catch (Exception ex) {
              throw createUnitRunException(unit, ex);
            }
          }
          if (unit instanceof Recycle && recycleController.doSolveRecycle((Recycle) unit)) {
            try {
              runUnitProfiled(unit, id);
            } catch (Exception ex) {
              throw createUnitRunException(unit, ex);
            }
          }
        }

        if (recycleController.isUseCoordinatedAcceleration()
            && recycleController.getRecyclesAtCurrentPriority().size() > 1
            && !recycleController.solvedCurrentPriorityLevel() && iter > 1) {
          recycleController.runSimultaneousAcceleration();
        }

        recycleController.recordProductFlows();
        if (!recycleController.solvedAll() || recycleController.hasHigherPriorityLevel()) {
          isConverged = false;
        }
        if (recycleController.solvedCurrentPriorityLevel()) {
          recycleController.nextPriorityLevel();
        } else if (recycleController.hasLoverPriorityLevel() && !recycleController.solvedAll()) {
          recycleController.resetPriorityLevel();
        }

        boolean adjustersConverged = true;
        for (ProcessEquipmentInterface unit : plan.iterativeSection) {
          if (unit instanceof Adjuster) {
            if (!((Adjuster) unit).solved()) {
              isConverged = false;
              adjustersConverged = false;
              break;
            }
          }
          if (unit instanceof MultiVariableAdjuster) {
            if (!((MultiVariableAdjuster) unit).solved()) {
              isConverged = false;
              adjustersConverged = false;
              break;
            }
          }
        }

        isConverged = compressorDeferral.confirmConvergence(isConverged);
        settledPasses = isConverged ? settledPasses + 1 : 0;
        if (settledPasses > 0 && settledPasses <= plan.iterativeOrderLag) {
          // Units that run ahead of their feeds have not seen this tear state yet.
          isConverged = false;
          continue;
        }

        // Stagnation guard: when the adjusters are converged but the recycle set is
        // not, and its worst tolerance-normalized error stops improving over a window
        // of iterations, stop early instead of grinding to the 100-iteration cap.
        // Improving iterations reset the counter, so genuinely (even slowly)
        // converging systems are unaffected. This bounds oscillating low-flow recycles
        // that never satisfy their (absolute) flow tolerance.
        if (!isConverged && adjustersConverged) {
          double worstRecycleError = recycleController.getMaxNormalizedError();
          if (Double.isFinite(worstRecycleError)
              && worstRecycleError < bestRecycleError * (1.0 - RECYCLE_STALL_IMPROVEMENT_FRACTION)) {
            bestRecycleError = worstRecycleError;
            recycleNoProgress = 0;
          } else {
            recycleNoProgress++;
          }
          if (recycleNoProgress >= RECYCLE_NO_PROGRESS_WINDOW && iter >= RECYCLE_MIN_STALL_ITERATIONS) {
            recycleSolveStagnated = true;
            logger.debug(
                "Recycle solve stalled in {}: worst normalized error {} not improving for {} iterations; "
                    + "stopping at iteration {} of 100.",
                getName(), Double.valueOf(worstRecycleError), Integer.valueOf(recycleNoProgress),
                Integer.valueOf(iter));
            break;
          }
        } else {
          recycleNoProgress = 0;
        }
        if (!isConverged && loopBudget.getStallWindow() > 0 && !loopBudget.isTripped()) {
          stallTracker.record(normalizedLoopResidual(plan.iterativeSection, true), iter);
        }
        if (iter == 1 && !isConverged && !requireRecycleConfirmation && !loopBudget.isTripped()
            && !Thread.currentThread().isInterrupted()) {
          finished = stationaryRecycleUnits(plan.iterativeSection);
        }
      } while ((!isConverged || (iter < 2 && (requireRecycleConfirmation || hasAutoDeactivatedRecycle()))) && iter < 100
          && !Thread.currentThread().isInterrupted() && !loopBudget.checkStop(null));
      runUnfinishedCompressors(compressorDeferral, id);
    }

    // Units downstream of every recycle loop cannot change a tear stream; solve them once on the
    // converged loop state instead of on every recycle pass. Repeat only for units added ahead of their feeds.
    for (int pass = 0; pass <= plan.postRecycleOrderLag; pass++) {
      for (ProcessEquipmentInterface unit : plan.postRecycleSection) {
        if (Thread.currentThread().isInterrupted()) {
          break;
        }
        try {
          runUnitProfiled(unit, id);
        } catch (Exception ex) {
          throw createUnitRunException(unit, ex);
        }
      }
    }

    // Update calculation identifiers
    for (ProcessEquipmentInterface unit : unitOperations) {
      unit.setCalculationIdentifier(id);
    }
    setCalculationIdentifier(id);
  }

  /**
   * Explains why {@link #runOptimized()} chose a particular execution strategy.
   *
   * <p>
   * Useful for agents or developers who expect full parallel execution and want to know which specific unit(s) forced
   * sequential or hybrid mode. Returns a multi-line string with the selected strategy and the equipment blocking higher
   * parallelism (if any).
   * </p>
   *
   * @return human-readable explanation of the chosen execution strategy
   */
  public String getExecutionStrategyExplanation() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Execution Strategy Explanation ===\n");
    List<String> adjusters = new ArrayList<>();
    List<String> recycles = new ArrayList<>();
    List<String> recycleFlowCoordinators = new ArrayList<>();
    List<String> calculators = new ArrayList<>();
    List<String> multiInput = new ArrayList<>();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Adjuster || unit instanceof MultiVariableAdjuster) {
        adjusters.add(unit.getName());
      }
      if (unit instanceof Recycle) {
        recycles.add(unit.getName());
      }
      if (unit instanceof RecycleFlowCoordinator) {
        recycleFlowCoordinators.add(unit.getName());
      }
      if (unit instanceof Calculator) {
        calculators.add(unit.getName());
      }
      if (isMultiInputUnit(unit)) {
        multiInput.add(unit.getName() + " (" + unit.getClass().getSimpleName() + ")");
      }
    }
    String strategy;
    String reason;
    if (!adjusters.isEmpty()) {
      strategy = "sequential";
      reason = "process contains Adjuster/MultiVariableAdjuster units which require "
          + "iterative feedback and cannot be represented in the graph partitioner";
    } else if (!recycleFlowCoordinators.isEmpty()) {
      strategy = "sequential (recycle flow coordination)";
      reason = "process contains recycle flow coordinators whose valve-to-splitter signal dependency requires "
          + "insertion-order execution";
    } else if (!recycles.isEmpty()) {
      strategy = "hybrid (parallel feed-forward then iterative recycle section)";
      reason = "process contains Recycle units - iterative convergence required";
    } else if (hasImplicitRecycleLoops()) {
      strategy = "sequential (implicit recycle convergence)";
      reason = "stream topology contains a feedback loop without an explicit Recycle unit";
    } else if (shouldUseDataflowExecution()) {
      strategy = "dataflow (dependency-aware parallel tasks)";
      reason = multiInput.isEmpty()
          ? "wide feed-forward process has independent tasks that can run without level barriers"
          : "wide feed-forward process includes multi-input equipment protected by predecessor dependencies and "
              + "shared-input grouping";
    } else {
      strategy = "parallel (topological levels with union-find grouping)";
      reason = "feed-forward plan is too small or too narrow to amortize dataflow scheduling";
    }
    sb.append("Strategy: ").append(strategy).append("\n");
    sb.append("Reason: ").append(reason).append("\n");
    sb.append("\nBlocking/controlling units:\n");
    appendUnitList(sb, "  Adjusters", adjusters);
    appendUnitList(sb, "  Recycles", recycles);
    appendUnitList(sb, "  Recycle flow coordinators", recycleFlowCoordinators);
    appendUnitList(sb, "  Calculators", calculators);
    appendUnitList(sb, "  Multi-input equipment", multiInput);
    if (adjusters.isEmpty() && recycles.isEmpty() && recycleFlowCoordinators.isEmpty() && calculators.isEmpty()
        && multiInput.isEmpty()) {
      sb.append("  (none - all units are single-input feed-forward)\n");
    }
    try {
      ProcessGraph.ParallelPartition partition = getParallelPartition();
      sb.append("\nTopology:\n");
      sb.append("  Parallel levels:   ").append(partition.getLevelCount()).append("\n");
      sb.append("  Max parallelism:   ").append(partition.getMaxParallelism()).append("\n");
      sb.append("  Total units:       ").append(unitOperations.size()).append("\n");
    } catch (Exception e) {
      sb.append("\n(graph partition unavailable: ").append(e.getMessage()).append(")\n");
    }
    return sb.toString();
  }

  /**
   * Appends a labelled unit list to a builder if non-empty.
   *
   * @param sb target builder
   * @param label label prefix
   * @param names unit names
   */
  private void appendUnitList(StringBuilder sb, String label, List<String> names) {
    if (names.isEmpty()) {
      return;
    }
    sb.append(label).append(" (").append(names.size()).append("): ");
    for (int i = 0; i < names.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(names.get(i));
    }
    sb.append("\n");
  }

  /**
   * Class-based or inlet-count-based multi-input check for a single unit.
   *
   * @param unit equipment instance
   * @return {@code true} if the unit is multi-input
   */
  private boolean isMultiInputUnit(ProcessEquipmentInterface unit) {
    if (unit == null) {
      return false;
    }
    if (unit instanceof MixerInterface || unit instanceof Manifold || unit instanceof TurboExpanderCompressor
        || unit instanceof Ejector || unit instanceof HeatExchanger || unit instanceof MultiStreamHeatExchangerInterface
        || unit instanceof FurnaceBurner || unit instanceof FlareStack) {
      return true;
    }
    if (unit instanceof neqsim.process.equipment.separator.Separator
        && ((neqsim.process.equipment.separator.Separator) unit).numberOfInputStreams > 1) {
      return true;
    }
    try {
      java.util.List<neqsim.process.equipment.stream.StreamInterface> inlets = unit.getInletStreams();
      return inlets != null && inlets.size() > 1;
    } catch (Exception e) {
      return false;
    }
  }

  /**
   * Gets a description of how the process will be partitioned for execution.
   *
   * <p>
   * This method analyzes the process topology and returns information about:
   * </p>
   * <ul>
   * <li>Whether the process has recycle loops</li>
   * <li>Number of parallel execution levels</li>
   * <li>Maximum parallelism achievable</li>
   * <li>Which units are in recycle loops</li>
   * </ul>
   *
   * @return description of the execution partitioning
   */
  public String getExecutionPartitionInfo() {
    ProcessGraph graph = buildGraph();
    StringBuilder sb = new StringBuilder();
    sb.append("=== Execution Partition Analysis ===\n");
    sb.append("Total units: ").append(unitOperations.size()).append("\n");
    sb.append("Has recycle loops: ").append(hasRecycleLoops()).append("\n");

    ProcessGraph.ParallelPartition partition = graph.partitionForParallelExecution();
    sb.append("Parallel levels: ").append(partition.getLevelCount()).append("\n");
    sb.append("Max parallelism: ").append(partition.getMaxParallelism()).append("\n");

    // Show units in recycle loops
    java.util.Set<ProcessNode> recycleNodes = graph.getNodesInRecycleLoops();
    if (!recycleNodes.isEmpty()) {
      sb.append("Units in recycle loops: ").append(recycleNodes.size()).append("\n");
      for (ProcessNode node : recycleNodes) {
        sb.append("  - ").append(node.getName()).append("\n");
      }
    }

    // Calculate hybrid partition info
    List<List<ProcessNode>> levels = partition.getLevels();
    int feedForwardLevels = 0;
    int feedForwardUnits = 0;
    int recycleSectionLevels = 0;
    int recycleSectionUnits = 0;
    boolean inRecycleSection = false;

    for (List<ProcessNode> level : levels) {
      boolean hasRecycleUnit = false;
      for (ProcessNode node : level) {
        if (recycleNodes.contains(node)) {
          hasRecycleUnit = true;
          break;
        }
      }
      if (hasRecycleUnit) {
        inRecycleSection = true;
      }
      if (inRecycleSection) {
        recycleSectionLevels++;
        recycleSectionUnits += level.size();
      } else {
        feedForwardLevels++;
        feedForwardUnits += level.size();
      }
    }

    sb.append("\n=== Hybrid Execution Strategy ===\n");
    sb.append("Phase 1 (Parallel): ").append(feedForwardLevels).append(" levels, ").append(feedForwardUnits)
        .append(" units\n");
    sb.append("Phase 2 (Iterative): ").append(recycleSectionLevels).append(" levels, ").append(recycleSectionUnits)
        .append(" units\n");

    // Show execution levels
    sb.append("\nExecution levels:\n");
    int levelNum = 0;
    inRecycleSection = false;
    for (java.util.List<ProcessNode> level : partition.getLevels()) {
      boolean hasRecycleUnit = false;
      for (ProcessNode node : level) {
        if (recycleNodes.contains(node)) {
          hasRecycleUnit = true;
          break;
        }
      }
      if (hasRecycleUnit && !inRecycleSection) {
        inRecycleSection = true;
        sb.append("  --- Recycle Section Start (iterative) ---\n");
      }

      sb.append("  Level ").append(levelNum++);
      if (!inRecycleSection) {
        sb.append(" [PARALLEL]");
      }
      sb.append(": ");
      for (int i = 0; i < level.size(); i++) {
        if (i > 0) {
          sb.append(", ");
        }
        ProcessNode node = level.get(i);
        sb.append(node.getName());
        if (recycleNodes.contains(node)) {
          sb.append(" [RECYCLE]");
        }
      }
      sb.append("\n");
    }

    return sb.toString();
  }

  /**
   * Runs the process system using parallel execution for independent equipment.
   *
   * <p>
   * This method uses the process graph to identify equipment that can run in parallel (i.e., equipment with no
   * dependencies between them). Equipment at the same "level" in the dependency graph are executed concurrently using
   * the NeqSim thread pool.
   * </p>
   *
   * <p>
   * Note: This method does not handle recycles or adjusters - use regular {@link #run()} for processes with recycle
   * loops. This is suitable for feed-forward processes where maximum parallelism is desired.
   * </p>
   *
   * @throws InterruptedException if the thread is interrupted while waiting for tasks
   */
  public void runParallel() throws InterruptedException {
    runParallel(UUID.randomUUID());
  }

  /**
   * Runs the process system using parallel execution for independent equipment.
   *
   * <p>
   * This method uses the process graph to identify equipment that can run in parallel (i.e., equipment with no
   * dependencies between them). Equipment at the same "level" in the dependency graph are executed concurrently using
   * the NeqSim thread pool.
   * </p>
   *
   * @param id calculation identifier for tracking
   * @throws InterruptedException if the thread is interrupted while waiting for tasks
   */
  public synchronized void runParallel(UUID id) throws InterruptedException {
    if (hasImplicitRecycleLoops()) {
      runSequential(id);
      return;
    }
    resetActiveStates();
    applyFlowsheetWideSettings();
    // Publish simulation start event
    if (publishEvents) {
      publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.INFO, getName(),
          "Parallel simulation started with " + unitOperations.size() + " units", ProcessEvent.Severity.INFO));
    }

    // Auto-validate equipment setup before first run
    if (autoValidate) {
      runAutoValidation(unitOperations);
    }

    // Run setters first (sequential, they set conditions)
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Setter) {
        unit.run(id);
      }
    }
    if (!hasUnitsNeedingRecalculation()) {
      updateCalculationIdentifiers(id);
      if (publishEvents) {
        publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.SIMULATION_COMPLETE, getName(),
            "Parallel simulation completed with no dirty units", ProcessEvent.Severity.INFO));
      }
      return;
    }

    // Execute each level using the cached plan
    for (List<List<ProcessNode>> levelGroups : getCachedParallelPlan()) {
      if (levelGroups.size() == 1 && levelGroups.get(0).size() == 1) {
        // Single unit at this level - run directly (no thread pool overhead)
        ProcessEquipmentInterface unit = levelGroups.get(0).get(0).getEquipment();
        if (!(unit instanceof Setter) && needsRecalculation(unit)) {
          try {
            runUnitProfiled(unit, id);
          } catch (Exception ex) {
            throw createUnitRunException(unit, ex);
          }
        }
      } else if (levelGroups.size() == 1) {
        // Single group with multiple units sharing input streams - run sequentially
        for (ProcessNode node : levelGroups.get(0)) {
          ProcessEquipmentInterface unit = node.getEquipment();
          if (!(unit instanceof Setter) && needsRecalculation(unit)) {
            try {
              runUnitProfiled(unit, id);
            } catch (Exception ex) {
              throw createUnitRunException(unit, ex);
            }
          }
        }
      } else {
        // Multiple independent groups - run in parallel
        List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        for (List<ProcessNode> group : levelGroups) {
          if (group.size() == 1) {
            final ProcessEquipmentInterface unitToRun = group.get(0).getEquipment();
            if (!(unitToRun instanceof Setter) && needsRecalculation(unitToRun)) {
              final UUID calcId = id;
              futures.add(neqsim.util.NeqSimThreadPool.submit(() -> {
                try {
                  runUnitProfiled(unitToRun, calcId);
                } catch (Exception ex) {
                  throw createUnitRunException(unitToRun, ex);
                }
              }));
            }
          } else {
            final List<ProcessNode> groupToRun = group;
            final UUID calcId = id;
            futures.add(neqsim.util.NeqSimThreadPool.submit(() -> {
              for (ProcessNode node : groupToRun) {
                ProcessEquipmentInterface unit = node.getEquipment();
                if (!(unit instanceof Setter) && needsRecalculation(unit)) {
                  try {
                    runUnitProfiled(unit, calcId);
                  } catch (Exception ex) {
                    throw createUnitRunException(unit, ex);
                  }
                }
              }
            }));
          }
        }
        // Wait for all groups at this level to complete before moving to next level
        for (java.util.concurrent.Future<?> future : futures) {
          try {
            future.get();
          } catch (java.util.concurrent.ExecutionException ex) {
            throw createWorkerExecutionException("Parallel", ex);
          }
        }
      }
    }

    // Update calculation identifiers
    for (ProcessEquipmentInterface unit : unitOperations) {
      unit.setCalculationIdentifier(id);
    }
    setCalculationIdentifier(id);

    // Publish simulation complete event
    if (publishEvents) {
      publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.SIMULATION_COMPLETE, getName(),
          "Parallel simulation completed", ProcessEvent.Severity.INFO));
    }
  }

  /**
   * Runs the process using dataflow scheduling.
   *
   * <p>
   * Unlike {@link #runParallel(UUID)} which uses level barriers, this method fires each unit (or shared-input group) as
   * soon as its direct predecessors have completed. Eliminates straggler penalty on wide asymmetric flowsheets where a
   * slow unit on one branch currently delays unrelated units on other branches.
   * </p>
   *
   * <p>
   * Safety contract is identical to {@link #runParallel(UUID)}:
   * </p>
   * <ul>
   * <li>Units sharing an input stream are collapsed into a single sequential task via
   * {@link #groupNodesBySharedInputStreams(List)}.</li>
   * <li>Each task starts only after its external predecessor tasks complete.</li>
   * <li>Setter units run sequentially first (as in {@link #runParallel(UUID)}).</li>
   * </ul>
   *
   * @param id calculation identifier for tracking
   * @throws InterruptedException if the thread is interrupted while waiting for dataflow completion
   */
  public synchronized void runDataflow(UUID id) throws InterruptedException {
    if (hasImplicitRecycleLoops()) {
      runSequential(id);
      return;
    }
    resetActiveStates();
    applyFlowsheetWideSettings();
    publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.INFO, getName(),
        "Dataflow simulation started with " + unitOperations.size() + " units", ProcessEvent.Severity.INFO));

    if (autoValidate) {
      runAutoValidation(unitOperations);
    }

    DataflowExecutionPlan plan = getCachedDataflowPlan();

    // Run setters first (sequential, they set boundary conditions).
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Setter) {
        unit.run(id);
      }
    }
    if (!hasUnitsNeedingRecalculation()) {
      updateCalculationIdentifiers(id);
      publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.SIMULATION_COMPLETE, getName(),
          "Dataflow simulation completed with no dirty units", ProcessEvent.Severity.INFO));
      return;
    }

    // Build CompletableFutures: each task waits for its predecessors, then
    // runs its contained nodes sequentially on the NeqSim thread pool.
    java.util.concurrent.ExecutorService executor = neqsim.util.NeqSimThreadPool.getPool();
    List<java.util.concurrent.CompletableFuture<Void>> taskFutures = new ArrayList<>(plan.tasks.size());
    for (int i = 0; i < plan.tasks.size(); i++) {
      final List<ProcessNode> taskNodes = plan.tasks.get(i);
      final UUID calcId = id;
      Runnable body = () -> {
        for (ProcessNode node : taskNodes) {
          ProcessEquipmentInterface unit = node.getEquipment();
          if (!(unit instanceof Setter) && needsRecalculation(unit)) {
            try {
              runUnitProfiled(unit, calcId);
            } catch (Exception ex) {
              throw createUnitRunException(unit, ex);
            }
          }
        }
      };

      java.util.Set<Integer> preds = plan.taskPredecessors.get(i);
      java.util.concurrent.CompletableFuture<Void> future;
      if (preds.isEmpty()) {
        future = java.util.concurrent.CompletableFuture.runAsync(body, executor);
      } else {
        java.util.concurrent.CompletableFuture<?>[] predArr = new java.util.concurrent.CompletableFuture[preds.size()];
        int k = 0;
        for (Integer p : preds) {
          predArr[k++] = taskFutures.get(p);
        }
        future = java.util.concurrent.CompletableFuture.allOf(predArr).thenRunAsync(body, executor);
      }
      taskFutures.add(future);
    }

    // Wait for all tasks to finish.
    try {
      java.util.concurrent.CompletableFuture.allOf(taskFutures.toArray(new java.util.concurrent.CompletableFuture[0]))
          .get();
    } catch (java.util.concurrent.ExecutionException ex) {
      throw createWorkerExecutionException("Dataflow", ex);
    }

    for (ProcessEquipmentInterface unit : unitOperations) {
      unit.setCalculationIdentifier(id);
    }
    setCalculationIdentifier(id);

    publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.SIMULATION_COMPLETE, getName(),
        "Dataflow simulation completed", ProcessEvent.Severity.INFO));
  }

  /**
   * Groups nodes by shared input streams for parallel execution safety.
   *
   * <p>
   * Units that share the same input stream cannot safely run in parallel because they would concurrently read from the
   * same thermo system. This method uses Union-Find to group nodes that share any input stream, so they can be run
   * sequentially within their group while different groups run in parallel.
   * </p>
   *
   * @param nodes list of nodes at the same execution level
   * @return list of groups, where each group contains nodes that share input streams
   */
  private List<List<ProcessNode>> groupNodesBySharedInputStreams(List<ProcessNode> nodes) {
    // Use Union-Find to group nodes that share input streams
    // Map each node to its group representative
    Map<ProcessNode, ProcessNode> parent = new IdentityHashMap<>();
    for (ProcessNode node : nodes) {
      parent.put(node, node);
    }

    // Find with path compression
    java.util.function.Function<ProcessNode, ProcessNode> find = new java.util.function.Function<ProcessNode, ProcessNode>() {
      @Override
      public ProcessNode apply(ProcessNode node) {
        if (parent.get(node) != node) {
          parent.put(node, this.apply(parent.get(node)));
        }
        return parent.get(node);
      }
    };

    // Union operation
    java.util.function.BiConsumer<ProcessNode, ProcessNode> union = (a, b) -> {
      ProcessNode rootA = find.apply(a);
      ProcessNode rootB = find.apply(b);
      if (rootA != rootB) {
        parent.put(rootA, rootB);
      }
    };

    // Build a map from input stream to nodes that use it
    Map<StreamInterface, List<ProcessNode>> streamToNodes = new IdentityHashMap<>();
    for (ProcessNode node : nodes) {
      for (ProcessEdge edge : node.getIncomingEdges()) {
        StreamInterface stream = edge.getStream();
        if (stream != null) {
          if (!streamToNodes.containsKey(stream)) {
            streamToNodes.put(stream, new ArrayList<>());
          }
          streamToNodes.get(stream).add(node);
        }
      }
    }

    // Union every pair of consumers that shares the same mutable stream object.
    // Equipment commonly clones its inlet before calculating, but SystemInterface
    // clone and initialization can touch shared thermodynamic helper state. Treating
    // single-input consumers as read-only therefore permits platform-dependent races.
    // Consumers of distinct stream objects remain in independent parallel groups.
    for (List<ProcessNode> nodesWithSameStream : streamToNodes.values()) {
      if (nodesWithSameStream.size() > 1) {
        ProcessNode first = nodesWithSameStream.get(0);
        for (int i = 1; i < nodesWithSameStream.size(); i++) {
          union.accept(first, nodesWithSameStream.get(i));
        }
      }
    }

    // Group nodes by their root representative
    Map<ProcessNode, List<ProcessNode>> groups = new IdentityHashMap<>();
    for (ProcessNode node : nodes) {
      ProcessNode root = find.apply(node);
      if (!groups.containsKey(root)) {
        groups.put(root, new ArrayList<>());
      }
      groups.get(root).add(node);
    }

    return new ArrayList<>(groups.values());
  }

  /**
   * Gets the parallel execution partition for this process.
   *
   * <p>
   * This method returns information about how the process can be parallelized, including: - The number of parallel
   * levels - Maximum parallelism (max units that can run concurrently) - Which units are at each level
   * </p>
   *
   * @return parallel partition result, or null if graph cannot be built
   */
  public ProcessGraph.ParallelPartition getParallelPartition() {
    ProcessGraph graph = buildGraph();
    return graph.partitionForParallelExecution();
  }

  /**
   * Checks if parallel execution would be beneficial for this process.
   *
   * <p>
   * Parallel execution is considered beneficial when:
   * <ul>
   * <li>There are at least 2 units that can run in parallel (maxParallelism &gt;= 2)</li>
   * <li>The process has no recycle loops (which require iterative sequential execution)</li>
   * <li>There are enough units to justify thread overhead (typically &gt; 4 units)</li>
   * </ul>
   *
   * @return true if parallel execution is recommended
   */
  public boolean isParallelExecutionBeneficial() {
    // Need enough units to justify parallelism overhead
    if (unitOperations.size() < 4) {
      return false;
    }

    // Check for recycles and adjusters - they require iterative execution
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Recycle) {
        return false;
      }
      if (unit instanceof Adjuster) {
        return false;
      }
    }
    // Note: multi-input equipment (Mixer, HeatExchanger, etc.) is handled safely
    // by level-based parallel execution - multi-input units are placed at a level
    // after all their inputs, and groupNodesBySharedInputStreams() prevents race
    // conditions on shared streams.

    // Check parallel partition
    ProcessGraph.ParallelPartition partition = getParallelPartition();
    if (partition == null) {
      return false;
    }

    // Need at least 2 units that can run in parallel
    return partition.getMaxParallelism() >= 2;
  }

  /**
   * Runs the process using the optimal execution strategy.
   *
   * <p>
   * This method automatically determines whether to use parallel or sequential execution based on the process
   * structure. It will use parallel execution if:
   * <ul>
   * <li>The process has independent branches that can benefit from parallelism</li>
   * <li>There are no recycle loops or adjusters requiring iterative execution</li>
   * <li>The process is large enough to justify the thread management overhead</li>
   * </ul>
   *
   * <p>
   * For processes with recycles or adjusters, this method falls back to the standard sequential {@link #run()} method
   * which properly handles convergence iterations.
   */
  public void runOptimal() {
    runOptimal(UUID.randomUUID());
  }

  /**
   * Runs the process using the optimal execution strategy with calculation ID tracking.
   *
   * @param id calculation identifier for tracking
   * @see #runOptimal()
   */
  public void runOptimal(UUID id) {
    if (isParallelExecutionBeneficial()) {
      try {
        runParallel(id);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        logger.warn("Parallel execution interrupted, falling back to sequential", e);
        run(id);
      }
    } else {
      run(id);
    }
  }

  /**
   * runAsThread.
   *
   * @return a {@link java.lang.Thread} object
   * @deprecated Use {@link #runAsTask()} instead for better resource management. This method creates a new unmanaged
   * thread directly.
   */
  @Deprecated
  public Thread runAsThread() {
    Thread processThread = new Thread(this);
    processThread.start();
    return processThread;
  }

  /** {@inheritDoc} */
  @Override
  public synchronized void run(UUID id) {
    applyAutoRecycles();
    enterRunScope();
    final RunBudget runBudget = budget();
    runBudget.enter();
    lastRunPasses = 0;
    if (lastRunStatus == null) {
      lastRunStatus = new RunStatus();
    }
    lastRunStatus.reset();
    recycleSolveStagnated = false;
    boolean runThrew = false;
    try {
      resetExecutionProfile();
      // runOptimized() establishes an inner run scope before selecting a concrete
      // execution method. Reset active states here while this scope is outermost;
      // the legacy sequential path performs its own reset at the same run depth.
      if (useOptimizedExecution) {
        resetActiveStates();
      }
      long wallStart = System.nanoTime();
      boolean prevWarmStart = neqsim.thermo.ThermodynamicModelSettings.isUseWarmStartKValues();
      if (useFlashWarmStart) {
        neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(true);
      }
      try {
        // Use optimized execution by default for best performance
        if (useOptimizedExecution) {
          runOptimized(id);
          return;
        }
        // Legacy sequential execution path
        runSequential(id);
      } finally {
        if (useFlashWarmStart) {
          neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(prevWarmStart);
        }
        lastRunElapsedNanos = System.nanoTime() - wallStart;
      }
    } catch (RuntimeException ex) {
      runThrew = true;
      throw ex;
    } finally {
      try {
        finalizeRunStatus(runThrew);
      } finally {
        lastRunDiagnostics = runBudget.snapshot(lastRunPasses, getTearStreamDiagnostics());
        runBudget.exit();
        exitRunScope();
      }
    }
  }

  /**
   * Finalizes the {@link #lastRunStatus} after a run completes. On a clean run, records a success entry for every unit
   * operation that has no prior failure entry; on a thrown run, marks the overall status as failed (the failed unit was
   * already captured by {@link #createUnitRunException(ProcessEquipmentInterface, Exception)}).
   *
   * @param runThrew true if the run propagated a {@link RuntimeException}
   */
  private void finalizeRunStatus(boolean runThrew) {
    if (lastRunStatus == null) {
      return;
    }
    if (!runThrew) {
      java.util.Set<String> failedNames = null;
      for (UnitRunStatus status : lastRunStatus.getUnits()) {
        if (!status.isSuccess()) {
          if (failedNames == null) {
            failedNames = new java.util.HashSet<String>();
          }
          failedNames.add(status.getUnitName());
        }
      }
      List<UnitRunStatus> successfulStatuses = getSuccessfulRunStatuses();
      for (UnitRunStatus status : successfulStatuses) {
        if (failedNames == null || !failedNames.contains(status.getUnitName())) {
          lastRunStatus.recordSuccess(status);
        }
      }
    }
    lastRunStatus.markComplete(!runThrew);
    if (!runThrew) {
      lastRunStatus.recordMassImbalances(findMassImbalances());
    }
    List<String> openRecycles = getOpenRecycles();
    boolean converged = !runThrew && openRecycles.isEmpty() && recycleController.solvedAll();
    final RunBudget runBudget = budget();
    if (runBudget.isTripped()) {
      converged = false;
    }
    if (converged) {
      // Active states were prepared before dispatch. Reuse them here instead of
      // calling solved(), which would repeat the locked-inactive scan.
      for (ProcessEquipmentInterface unit : unitOperations) {
        if (unit.isActive() && !isUnitSolved(unit)) {
          converged = false;
          break;
        }
      }
    }
    String reason = runThrew ? "FAILED"
        : converged ? "CONVERGED"
            : Thread.currentThread().isInterrupted() ? "INTERRUPTED"
                : recycleSolveStagnated ? "STAGNATED" : "NOT_CONVERGED";
    lastRunStatus.recordConvergence(converged, recycleSolveStagnated, 1, openRecycles, reason);
    if (runBudget.isTripped()) {
      lastRunStatus.recordBudget(runBudget.getOutcome(), runBudget.getReason(), runBudget.getTripUnit());
    }
  }

  /**
   * Collects the convergence record of every recycle in this process.
   *
   * @return records in process order
   */
  private List<TearStreamDiagnostics> getTearStreamDiagnostics() {
    List<TearStreamDiagnostics> tearStreams = new ArrayList<TearStreamDiagnostics>();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Recycle && ((Recycle) unit).getOutletStream() != null) {
        tearStreams.add(((Recycle) unit).getTearStreamDiagnostics());
      }
    }
    return tearStreams;
  }

  /**
   * Finds units whose declared outlet streams do not carry the mass of their declared inlet streams.
   *
   * <p>
   * The check only reads stream flows. A unit that was bypassed on low flow is included when flow has returned to its
   * inlet, because it then removes that flow from the process. Units without inlet or outlet streams, units locked
   * inactive by the user and units below their low-flow cutoff are skipped.
   * </p>
   *
   * @return the imbalances above the mass balance error threshold, in process order
   */
  private List<UnitMassImbalance> findMassImbalances() {
    List<UnitMassImbalance> imbalances = new ArrayList<UnitMassImbalance>();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit == null) {
        continue;
      }
      try {
        List<StreamInterface> inlets = new ArrayList<StreamInterface>();
        List<StreamInterface> outlets = new ArrayList<StreamInterface>();
        addUniqueStreams(unit.getInletStreams(), inlets);
        addUniqueStreams(unit.getOutletStreams(), outlets);
        if (inlets.isEmpty() || outlets.isEmpty()) {
          continue;
        }
        double inletFlow = sumStreamFlows(inlets, "kg/hr");
        if (!(inletFlow > Math.max(minimumFlowForMassBalanceError * 3600.0, unit.getMinimumFlow()))) {
          continue;
        }
        double outletFlow = sumStreamFlows(outlets, "kg/hr");
        double percentError = calculatePercentError(outletFlow - inletFlow, inletFlow);
        boolean imbalance = Double.isNaN(percentError) || percentError > massBalanceErrorThreshold;
        if (imbalance && !unit.isLockedInactive()) {
          imbalances.add(new UnitMassImbalance(unit.getName(), inletFlow, outletFlow, !unit.isActive(), null));
        }
      } catch (RuntimeException ex) {
        logger.debug("Could not check the mass balance of unit {}: {}", unit.getName(), ex.getMessage());
      }
    }
    return imbalances;
  }

  /**
   * Returns cached immutable success records, rebuilding them if a unit was renamed or replaced without changing the
   * structure version.
   *
   * @return success records in process execution order
   */
  private List<UnitRunStatus> getSuccessfulRunStatuses() {
    int nonNullUnitCount = 0;
    List<UnitRunStatus> cachedStatuses = cachedSuccessfulRunStatuses;
    boolean cacheMatches = cachedStatuses != null;
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit == null) {
        continue;
      }
      if (cacheMatches && cachedStatuses != null) {
        if (nonNullUnitCount >= cachedStatuses.size()) {
          cacheMatches = false;
        } else {
          UnitRunStatus cached = cachedStatuses.get(nonNullUnitCount);
          String unitType = unit.getClass().getSimpleName();
          if (!java.util.Objects.equals(cached.getUnitName(), unit.getName())
              || !java.util.Objects.equals(cached.getUnitType(), unitType)) {
            cacheMatches = false;
          }
        }
      }
      nonNullUnitCount++;
    }
    if (cacheMatches && cachedStatuses != null && nonNullUnitCount == cachedStatuses.size()) {
      return cachedStatuses;
    }

    List<UnitRunStatus> rebuilt = new ArrayList<UnitRunStatus>(nonNullUnitCount);
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit != null) {
        rebuilt.add(new UnitRunStatus(unit.getName(), unit.getClass().getSimpleName(), true, null, null));
      }
    }
    cachedSuccessfulRunStatuses = rebuilt;
    return rebuilt;
  }

  /**
   * Returns the structured outcome of the most recent {@link #run(UUID)} call.
   *
   * <p>
   * The returned {@link RunStatus} reports whether the run succeeded and, on failure, the first unit that failed and
   * its error message &mdash; allowing agents to react to a failed run without catching and parsing a
   * {@link RuntimeException}.
   * </p>
   *
   * @return the last run status (never null; reports {@code completed=false} before the first run)
   */
  public RunStatus getRunStatus() {
    if (lastRunStatus == null) {
      lastRunStatus = new RunStatus();
    }
    return lastRunStatus;
  }

  /**
   * Returns the structured outcome of the most recent run as a JSON string.
   *
   * @return schema-versioned JSON describing the last run outcome
   */
  public String getRunStatusJson() {
    return getRunStatus().toJson();
  }

  /**
   * Returns the run budget of this process, creating it on first use.
   *
   * @return the own run budget (never null)
   */
  private RunBudget ownBudget() {
    RunBudget b = ownRunBudget;
    if (b == null) {
      synchronized (RunBudget.class) {
        b = ownRunBudget;
        if (b == null) {
          b = new RunBudget();
          ownRunBudget = b;
        }
      }
    }
    return b;
  }

  /**
   * Returns the budget in force: the budget of the enclosing model run if one is attached, else the own budget.
   *
   * @return the active run budget (never null)
   */
  private RunBudget budget() {
    RunBudget active = activeRunBudget;
    return active != null ? active : ownBudget();
  }

  /**
   * Attaches the budget of an enclosing {@link ProcessModel} run so that all areas share one clock and one stop flag.
   *
   * @param shared the model budget, or null to detach and use the own budget again
   */
  void attachRunBudget(RunBudget shared) {
    this.activeRunBudget = shared;
  }

  /**
   * Sets an opt-in wall-clock budget for {@link #run()}, {@link #run(UUID)} and {@link #runUntilConverged(int)}. The
   * budget is checked cooperatively between unit operations and between recycle and adjuster iterations; when it is
   * exceeded the run stops, returns normally and reports {@link RunStatus#TIMED_OUT} with the unit that was running
   * through {@link #getRunStatus()} and {@link #getLastRunDiagnostics()}. A single unit operation that never returns
   * cannot be interrupted. The default of zero disables the budget (no change in behaviour).
   *
   * @param seconds maximum wall-clock time of one run in seconds; zero or negative disables the budget
   */
  public void setMaxRunTimeSeconds(double seconds) {
    ownBudget().setMaxRunTimeSeconds(seconds);
  }

  /**
   * Returns the wall-clock budget of a run.
   *
   * @return maximum run time in seconds, zero if disabled
   */
  public double getMaxRunTimeSeconds() {
    return ownBudget().getMaxRunTimeSeconds();
  }

  /**
   * Enables opt-in stagnation detection of the recycle and adjuster iterations. When the worst tolerance-normalised
   * residual (recycle error or adjuster error divided by its tolerance) does not improve by the minimum relative
   * fraction for the given number of consecutive iterations, the run stops and reports {@link RunStatus#STALLED}. The
   * default (window zero) keeps the existing behaviour.
   *
   * @param window number of consecutive iterations without improvement that stalls the run; zero or negative disables
   * detection
   * @param minRelativeImprovement minimum relative improvement of the best residual that counts as progress, for
   * example 1.0e-3
   */
  public void setStallDetection(int window, double minRelativeImprovement) {
    ownBudget().setStallDetection(window, minRelativeImprovement);
  }

  /**
   * Requests cooperative cancellation of the run in progress from another thread. The run stops at the next check
   * (between unit operations or iterations), returns normally and reports {@link RunStatus#STOPPED}. A request made
   * while no run is active is discarded when the next run starts. A unit operation that is already executing is not
   * interrupted.
   */
  public void requestStop() {
    budget().requestStop();
    ownBudget().requestStop();
  }

  /**
   * Returns whether a stop request is pending.
   *
   * @return true if {@link #requestStop()} was called during the current run
   */
  public boolean isStopRequested() {
    return budget().isStopRequested();
  }

  /**
   * Returns the diagnostics of the last run: elapsed time, budget outcome (timed out, stopped, stalled), the unit that
   * was running when the budget tripped, and the recent residual history. Safe to call from another thread while the
   * run is in progress (then it reflects the previous run).
   *
   * @return diagnostics of the last run, or a snapshot of the idle budget before the first run
   */
  public RunDiagnostics getLastRunDiagnostics() {
    RunDiagnostics d = lastRunDiagnostics;
    return d != null ? d : ownBudget().snapshot(0);
  }

  /**
   * Computes the worst tolerance-normalised residual of the recycle and adjuster loops for stall detection.
   *
   * @param units units in execution order
   * @param hasRecycle whether the process has recycle units
   * @return worst normalised residual, zero if nothing is open
   */
  private double normalizedLoopResidual(List<ProcessEquipmentInterface> units, boolean hasRecycle) {
    double worst = 0.0;
    if (hasRecycle && !recycleController.solvedAll()) {
      double e = recycleController.getMaxNormalizedError();
      worst = Double.isFinite(e) ? e : Double.POSITIVE_INFINITY;
    }
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof Adjuster && unit.isActive() && !unit.isLockedInactive()) {
        Adjuster adj = (Adjuster) unit;
        if (!adj.solved()) {
          double tol = Math.max(Math.abs(adj.getTolerance()), 1.0e-300);
          double e = Math.abs(adj.getError()) / tol;
          worst = Math.max(worst, Double.isFinite(e) ? e : Double.POSITIVE_INFINITY);
        }
      }
    }
    return worst;
  }

  /**
   * Runs the process system using sequential execution.
   *
   * <p>
   * This method executes units in insertion order (or topological order if useGraphBasedExecution is enabled). It
   * handles recycle loops by iterating until convergence. This is the legacy execution mode preserved for backward
   * compatibility. When topology contains feedback but no explicit Recycle, complete passes are repeated until all
   * outlet temperatures, pressures, enthalpies and component flows stabilize. Such implicit loops are limited to 100
   * passes and throw on non-convergence, except when single-step execution is requested.
   * </p>
   *
   * @param id calculation identifier for tracking
   * @throws IllegalStateException if an implicit feedback loop does not converge
   */
  public synchronized void runSequential(UUID id) {
    boolean implicitRecycle = hasImplicitRecycleLoops();
    Map<StreamInterface, SystemInterface> previousImplicitState = null;
    boolean requireRecycleConfirmation = requiresRecycleConfirmation();
    resetActiveStates();
    applyFlowsheetWideSettings();
    // Determine execution order: use graph-based if enabled, otherwise use
    // insertion order
    List<ProcessEquipmentInterface> executionOrder;
    if (useGraphBasedExecution) {
      List<ProcessEquipmentInterface> topoOrder = getTopologicalOrder();
      executionOrder = (topoOrder != null) ? topoOrder : unitOperations;
    } else {
      executionOrder = unitOperations;
    }

    // Publish simulation start event
    publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.INFO, getName(),
        "Sequential simulation started with " + executionOrder.size() + " units", ProcessEvent.Severity.INFO));

    // Auto-validate equipment setup before first run
    if (autoValidate) {
      runAutoValidation(executionOrder);
    }

    // Run setters first to set conditions
    for (int i = 0; i < executionOrder.size(); i++) {
      ProcessEquipmentInterface unit = executionOrder.get(i);
      if (unit instanceof Setter) {
        unit.run(id);
      }
    }

    boolean hasRecycle = false;

    // Initializing recycle controller
    recycleController.clear();
    for (int i = 0; i < executionOrder.size(); i++) {
      ProcessEquipmentInterface unit = executionOrder.get(i);
      if (unit instanceof Recycle) {
        hasRecycle = true;
        recycleController.addRecycle((Recycle) unit);
      }
    }
    recycleController.init();

    boolean isConverged = true;
    int iter = 0;
    final int orderLag = hasRecycle ? executionOrderLag(executionOrder) : 0;
    int settledPasses = 0;
    double bestRecycleError = Double.POSITIVE_INFINITY;
    int recycleNoProgress = 0;
    final RunBudget loopBudget = budget();
    final RunBudget.StallTracker stallTracker = loopBudget.newStallTracker();
    final LoopCompressorDeferral compressorDeferral = hasRecycle && !implicitRecycle
        ? createLoopCompressorDeferral(executionOrder)
        : new LoopCompressorDeferral();
    do {
      iter++;
      lastRunPasses = iter;
      isConverged = true;
      for (int i = 0; i < executionOrder.size(); i++) {
        ProcessEquipmentInterface unit = executionOrder.get(i);
        if (Thread.currentThread().isInterrupted()) {
          logger.debug("Process simulation was interrupted, exiting run()..." + getName());
          break;
        }
        if (loopBudget.checkStop(null)) {
          break;
        }
        if (!(unit instanceof Recycle)) {
          try {
            if (!compressorDeferral.estimate(unit, iter, id)
                && (compressorDeferral.mustRun(unit) || implicitRecycle || iter == 1 || needsRecalculation(unit))) {
              runUnitProfiled(unit, id);
            }
          } catch (Exception ex) {
            throw createUnitRunException(unit, ex);
          }
        }
        if (unit instanceof Recycle && recycleController.doSolveRecycle((Recycle) unit)) {
          try {
            runUnitProfiled(unit, id);
          } catch (Exception ex) {
            throw createUnitRunException(unit, ex);
          }
        }
      }
      recycleController.recordProductFlows();
      if (!recycleController.solvedAll() || recycleController.hasHigherPriorityLevel()) {
        isConverged = false;
      }

      if (recycleController.solvedCurrentPriorityLevel()) {
        recycleController.nextPriorityLevel();
      } else if (recycleController.hasLoverPriorityLevel() && !recycleController.solvedAll()) {
        recycleController.resetPriorityLevel();
      }

      for (int i = 0; i < executionOrder.size(); i++) {
        ProcessEquipmentInterface unit = executionOrder.get(i);
        // Skip bypassed / inactive adjusters — they never execute, so solved() may
        // stay false and would otherwise burn the full iteration budget for nothing.
        if (unit.isLockedInactive() || !unit.isActive()) {
          continue;
        }
        if (unit instanceof Adjuster) {
          if (!((Adjuster) unit).solved()) {
            isConverged = false;
            break;
          }
        }
        if (unit instanceof MultiVariableAdjuster) {
          if (!((MultiVariableAdjuster) unit).solved()) {
            isConverged = false;
            break;
          }
        }
      }
      if (hasRecycle && !recycleController.solvedAll()) {
        double error = recycleController.getMaxNormalizedError();
        if (Double.isFinite(error) && error < bestRecycleError * (1.0 - RECYCLE_STALL_IMPROVEMENT_FRACTION)) {
          bestRecycleError = error;
          recycleNoProgress = 0;
        } else {
          recycleNoProgress++;
        }
      } else {
        recycleNoProgress = 0;
      }
      if (implicitRecycle) {
        Map<StreamInterface, SystemInterface> currentState = captureImplicitRecycleState(executionOrder);
        isConverged = implicitRecycleStatesMatch(previousImplicitState, currentState) && isConverged;
        previousImplicitState = currentState;
      }
      isConverged = compressorDeferral.confirmConvergence(isConverged);
      settledPasses = isConverged ? settledPasses + 1 : 0;
      if (settledPasses > 0 && settledPasses <= orderLag) {
        // Units that run ahead of their feeds have not seen this tear state yet.
        isConverged = false;
      }
      if (!isConverged && loopBudget.getStallWindow() > 0 && !loopBudget.isTripped()) {
        stallTracker.record(normalizedLoopResidual(executionOrder, hasRecycle), iter);
      }
    } while (((!isConverged || (iter < 2 && hasRecycle && (requireRecycleConfirmation || hasAutoDeactivatedRecycle())))
        && iter < 100) && !runStep && !Thread.currentThread().isInterrupted() && !loopBudget.checkStop(null));
    runUnfinishedCompressors(compressorDeferral, id);

    recycleSolveStagnated = hasRecycle && !recycleController.solvedAll()
        && recycleNoProgress >= RECYCLE_NO_PROGRESS_WINDOW && iter >= RECYCLE_MIN_STALL_ITERATIONS;
    if (implicitRecycle && !isConverged && !runStep && !loopBudget.isTripped()) {
      throw new IllegalStateException("Implicit recycle loop did not converge after " + iter + " iterations in process "
          + getName() + "; add an explicit Recycle for convergence control");
    }

    // Publish simulation complete event
    publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.SIMULATION_COMPLETE, getName(),
        "Sequential simulation completed after " + iter + " iterations, converged=" + isConverged,
        isConverged ? ProcessEvent.Severity.INFO : ProcessEvent.Severity.WARNING));

    for (int i = 0; i < executionOrder.size(); i++) {
      executionOrder.get(i).setCalculationIdentifier(id);
    }

    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public void run_step(UUID id) {
    applyFlowsheetWideSettings();
    for (int i = 0; i < unitOperations.size(); i++) {
      try {
        if (Thread.currentThread().isInterrupted()) {
          logger.debug("Process simulation was interrupted, exiting run()..." + getName());
          break;
        }
        ProcessEquipmentInterface unit = unitOperations.get(i);
        // Mirror the bypass guard used by run(UUID): deactivated units must stay
        // dormant during transient timesteps as well, otherwise dynamic simulations
        // get zero benefit from deactivateSection() / low-flow auto-bypass.
        if (unit.isLockedInactive() || !unit.isActive()) {
          continue;
        }
        unit.run(id);
      } catch (Exception ex) {
        throw createUnitRunException(unitOperations.get(i), ex);
      }
    }
    for (int i = 0; i < unitOperations.size(); i++) {
      unitOperations.get(i).setCalculationIdentifier(id);
    }
    setCalculationIdentifier(id);
  }

  /**
   * Set a listener to receive progress updates during simulation. Useful for real-time visualization in Jupyter
   * notebooks and digital twin dashboards.
   *
   * <p>
   * Example usage in Python/Jupyter:
   *
   * <pre>
   * class MyListener(ProcessSystem.SimulationProgressListener):
   *     def onUnitComplete(self, unit, index, total, iteration):
   *         print(f"Completed {unit.getName()} ({index+1}/{total})")
   *
   * process.setProgressListener(MyListener())
   * process.run()
   * </pre>
   *
   * @param listener the progress listener, or null to disable callbacks
   */
  public void setProgressListener(SimulationProgressListener listener) {
    this.progressListener = listener;
  }

  /**
   * Get the current progress listener.
   *
   * @return the current listener, or null if none is set
   */
  public SimulationProgressListener getProgressListener() {
    return this.progressListener;
  }

  /**
   * Enables or disables event publishing to the ProcessEventBus singleton. When enabled, lifecycle events (simulation
   * start/complete, unit errors, threshold crossings) are published to the event bus during steady-state and transient
   * execution.
   *
   * @param publish true to enable event publishing, false to disable (default)
   */
  public void setPublishEvents(boolean publish) {
    this.publishEvents = publish;
  }

  /**
   * Returns whether event publishing is enabled.
   *
   * @return true if events are published to ProcessEventBus during simulation
   */
  public boolean isPublishEvents() {
    return this.publishEvents;
  }

  /**
   * Enables or disables automatic equipment validation before the first simulation iteration. When enabled,
   * validateSetup() is called on each equipment unit before the first run. Validation failures are logged as warnings
   * but do not abort execution.
   *
   * @param validate true to enable auto-validation, false to disable (default)
   */
  public void setAutoValidate(boolean validate) {
    this.autoValidate = validate;
  }

  /**
   * Returns whether auto-validation is enabled.
   *
   * @return true if equipment setup is validated before simulation runs
   */
  public boolean isAutoValidate() {
    return this.autoValidate;
  }

  /**
   * Enables or disables per-unit execution timing profiling. When enabled, each call to an equipment unit's run()
   * method is timed and accumulated. After simulation completes, use {@link #getExecutionProfile()} to retrieve timing
   * data and {@link #printExecutionProfile()} to print it.
   *
   * @param enabled true to enable profiling, false to disable (default)
   */
  public void setProfilingEnabled(boolean enabled) {
    this.profilingEnabled = enabled;
    if (enabled && executionTimingNanos == null) {
      executionTimingNanos = new java.util.concurrent.ConcurrentHashMap<>();
    }
  }

  /**
   * Returns whether execution profiling is enabled.
   *
   * @return true if per-unit timing data is being collected
   */
  public boolean isProfilingEnabled() {
    return profilingEnabled;
  }

  /**
   * Returns the execution profile from the last simulation run.
   *
   * <p>
   * The returned map contains equipment names as keys and arrays of {@code [total_time_ms, call_count]} as values.
   * Equipment is sorted by total time descending.
   * </p>
   *
   * @return map from equipment name to [total_time_ms, call_count], or empty map if profiling is disabled
   */
  public Map<String, double[]> getExecutionProfile() {
    Map<String, double[]> result = new java.util.LinkedHashMap<>();
    if (executionTimingNanos == null) {
      return result;
    }
    // Sort by total time descending
    List<Map.Entry<String, long[]>> entries = new ArrayList<>(executionTimingNanos.entrySet());
    Collections.sort(entries, (a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
    for (Map.Entry<String, long[]> entry : entries) {
      long[] nanos = entry.getValue();
      result.put(entry.getKey(), new double[] {nanos[0] / 1e6, nanos[1]});
    }
    return result;
  }

  /**
   * Returns the total wall-clock elapsed time of the last run() call in milliseconds.
   *
   * @return elapsed time in milliseconds, or 0 if no run has been executed
   */
  public double getLastRunElapsedMs() {
    return lastRunElapsedNanos / 1e6;
  }

  /**
   * Prints the execution profile to System.out in a formatted table.
   *
   * <p>
   * Shows each equipment unit's total execution time, percentage of total, and call count. Useful for identifying
   * bottleneck equipment in large process simulations.
   * </p>
   */
  public void printExecutionProfile() {
    Map<String, double[]> profile = getExecutionProfile();
    if (profile.isEmpty()) {
      System.out.println("No profiling data. Enable with setProfilingEnabled(true) before run().");
      return;
    }
    double totalMs = 0;
    for (double[] vals : profile.values()) {
      totalMs += vals[0];
    }
    System.out.printf("=== Execution Profile (total wall-clock: %.1f ms) ===%n", getLastRunElapsedMs());
    System.out.printf("%-40s %10s %8s %8s%n", "Equipment", "Time (ms)", "% Total", "Calls");
    System.out.printf("%-40s %10s %8s %8s%n", "----------------------------------------", "----------", "--------",
        "--------");
    for (Map.Entry<String, double[]> entry : profile.entrySet()) {
      double ms = entry.getValue()[0];
      int calls = (int) entry.getValue()[1];
      double pct = totalMs > 0 ? (ms / totalMs) * 100.0 : 0;
      System.out.printf("%-40s %10.1f %7.1f%% %8d%n", entry.getKey(), ms, pct, calls);
    }
  }

  /**
   * Records execution time for a unit operation when profiling is enabled.
   *
   * <p>
   * Uses a {@link java.util.concurrent.ConcurrentHashMap} and {@link java.util.concurrent.atomic.AtomicLong} fields on
   * the per-unit timing record to avoid lock contention when multiple units run in parallel. Previously this method
   * used a global {@code synchronized(map)} block which serialized all concurrent unit runs and hid real parallel
   * speedup when profiling was enabled.
   * </p>
   *
   * @param unitName the name of the equipment unit
   * @param elapsedNanos the elapsed time in nanoseconds
   */
  private void recordUnitTiming(String unitName, long elapsedNanos) {
    if (!profilingEnabled || executionTimingNanos == null) {
      return;
    }
    long[] timing = executionTimingNanos.get(unitName);
    if (timing == null) {
      long[] fresh = new long[] {0L, 0L};
      long[] existing = ((java.util.concurrent.ConcurrentHashMap<String, long[]>) executionTimingNanos)
          .putIfAbsent(unitName, fresh);
      timing = (existing != null) ? existing : fresh;
    }
    // Fine-grained synchronization only on the per-unit record (no cross-unit
    // contention).
    synchronized (timing) {
      timing[0] += elapsedNanos;
      timing[1]++;
    }
  }

  /**
   * Resets the execution profile data. Called at the start of each run.
   */
  private void resetExecutionProfile() {
    if (profilingEnabled) {
      if (executionTimingNanos == null) {
        executionTimingNanos = new java.util.concurrent.ConcurrentHashMap<>();
      } else {
        executionTimingNanos.clear();
      }
    }
  }

  /**
   * A unit bypassed on an early recycle pass can receive material again on the next pass. Check live inlets rather than
   * the internal mixed stream, which still describes the bypassed state. The unit itself rechecks its cutoff and any
   * component or tracer residuals when it runs.
   *
   * @param unit unlocked inactive unit selected for recalculation
   * @return whether the inlet flow warrants another physical pass
   */
  private static boolean hasRestoredFeed(ProcessEquipmentInterface unit) {
    // A gas cooler and compressor may start dry together. Match their kg/hr bypass checks, without
    // extending single-inlet recovery to other equipment such as multi-sided Heater subclasses.
    if (unit instanceof Pump || unit.getClass() == Cooler.class || unit.getClass() == Heater.class
        || unit.getClass() == Compressor.class) {
      StreamInterface inlet = ((TwoPortEquipment) unit).getInletStream();
      double rate = inlet == null ? 0.0 : inlet.getFlowRate("kg/hr");
      return rate > 0.0 && rate >= unit.getMinimumFlow();
    }
    if (!(unit instanceof neqsim.process.equipment.separator.Separator) && !(unit instanceof Recycle)) {
      return false;
    }
    double flow = 0.0;
    for (StreamInterface inlet : unit.getInletStreams()) {
      // A passive tracer still requires a physical balance even below the bulk flow cutoff.
      if (inlet.getFluid().getAqueousTracerState().hasPositiveMass()) {
        return true;
      }
      flow += inlet.getFlowRate("kg/hr");
    }
    return flow > 0.0 && flow >= unit.getMinimumFlow();
  }

  /**
   * Calculates compressors that still hold an estimate because the iteration stopped before the loops converged. The
   * run budget is not checked here, because an estimate must not remain in the result.
   *
   * @param compressorDeferral the compressors of this solve
   * @param id calculation identifier
   */
  private void runUnfinishedCompressors(LoopCompressorDeferral compressorDeferral, UUID id) {
    for (ProcessEquipmentInterface unit : compressorDeferral.takeUnfinishedUnits()) {
      try {
        unit.run(id);
      } catch (Exception ex) {
        throw createUnitRunException(unit, ex);
      }
    }
  }

  /**
   * Runs a single equipment unit with optional profiling.
   *
   * @param unit the equipment unit to run
   * @param id the calculation identifier
   */
  private void runUnitProfiled(ProcessEquipmentInterface unit, UUID id) {
    if (budget().checkStop(unit.getName())) {
      // Opt-in run budget tripped (time, stop request or stall): cooperative cancellation between units.
      return;
    }
    if (unit.isLockedInactive()) {
      unit.setCalculationIdentifier(id);
      return;
    }
    if (!unit.isActive()) {
      if (!hasRestoredFeed(unit)) {
        unit.setCalculationIdentifier(id);
        return;
      }
      unit.isActive(true);
    }
    if (profilingEnabled) {
      long t0 = System.nanoTime();
      unit.run(id);
      recordUnitTiming(unit.getName(), System.nanoTime() - t0);
    } else {
      unit.run(id);
    }
    if (unit instanceof neqsim.process.equipment.ProcessEquipmentBaseClass) {
      ((neqsim.process.equipment.ProcessEquipmentBaseClass) unit).clearMinimumFlowRecalculationPending();
    }
  }

  /**
   * Skip-aware wrapper used by the dynamic ({@code runTransient}) stepping loops. Mirrors the gate in
   * {@link #runUnitProfiled} so units that are manually locked via
   * {@link neqsim.process.equipment.ProcessEquipmentBaseClass#setLockedInactive(boolean)} or auto-deactivated by
   * low-flow bypass keep their current state during the timestep instead of being re-integrated. See
   * docs/process/processmodel/low_flow_bypass.md.
   *
   * @param unit the equipment unit to step
   * @param dt time step in seconds
   * @param id the calculation identifier for this timestep
   */
  private void runUnitTransientSkippingInactive(ProcessEquipmentInterface unit, double dt, UUID id) {
    // Setters are a dedicated pre-step specification phase. They have already
    // received one runTransient(dt, id) call, including their single clock
    // advance, and must not be integrated again in explicit, semi-implicit, or
    // parallel equipment passes.
    if (unit instanceof Setter) {
      return;
    }
    // Honor only the explicit user lock during dynamic stepping. Units that were
    // auto-bypassed by the low-flow heuristic on a previous (possibly steady-state)
    // pass must be given a chance to re-evaluate each timestep: they may hold dynamic
    // inventory (separators, accumulators), have just had their mode switched from
    // steady→dynamic, or have had inlet flow restored by upstream changes (e.g. a
    // splitter re-routing to a previously-zero outlet during an ESD). Each unit's
    // run()/runTransient() is self-protecting via checkAndHandleLowFlow, so it will
    // simply re-bypass itself on the next call if the inlet is still empty.
    if (unit.isLockedInactive()) {
      unit.setCalculationIdentifier(id);
      return;
    }
    if (!unit.isActive()) {
      unit.isActive(true);
    }
    unit.runTransient(dt, id);
  }

  /**
   * Resets the transient {@code isActive} flag to {@code true} for every unit operation that has not been explicitly
   * locked inactive via {@link neqsim.process.equipment.ProcessEquipmentBaseClass#setLockedInactive(boolean)}.
   *
   * <p>
   * Called automatically at the start of each public {@code run()} entry point so that units which auto-deactivated
   * themselves on a previous solve (via
   * {@link neqsim.process.equipment.ProcessEquipmentBaseClass#checkAndHandleLowFlow}) are given a chance to re-evaluate
   * when feed conditions change.
   * </p>
   */
  private void resetActiveStates() {
    // Only clear transient (auto-bypass) inactive state on the OUTERMOST run() invocation,
    // and only for units whose inputs have actually changed since the last solve. Inner
    // overload chaining (e.g. run() -> runOptimized() -> runParallel()) must NOT clobber a
    // bypass that the unit's own run() just set, otherwise the recalculation-cache may skip
    // the unit and leave a stale isActive=true. Likewise, on a second outer run() with
    // unchanged feed, the unit would be skipped by needRecalculation() and would not get a
    // chance to re-bypass itself, so we must leave its sticky bypass state alone.
    boolean outermost = getRunDepth().get().intValue() <= 1;
    if (!outermost) {
      return;
    }
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit.isLockedInactive()) {
        // Manually locked-off equipment must stay inactive across runs.
        unit.isActive(false);
      } else if (needsRecalculation(unit)) {
        // Fresh user-invoked solve AND inputs have changed: give the unit a chance to
        // re-evaluate its low-flow status. Its run() will be invoked and any auto-bypass
        // unit (Splitter/Separator/Heater/Compressor) will re-check flow via
        // checkAndHandleLowFlow at the top of run().
        unit.isActive(true);
      }
      // Otherwise (inner reset OR no input change): preserve sticky bypass state.
    }
  }

  /**
   * Thread-local re-entrancy counter for {@link #resetActiveStates()}. Incremented on entry to any public
   * {@code run(...)} overload and decremented on exit; used to distinguish the outermost (user-invoked) solve from
   * nested inner-overload calls so transient low-flow bypass state is not clobbered mid-solve.
   */
  private transient ThreadLocal<Integer> runDepth;

  /**
   * Lazily returns the re-entrancy counter ThreadLocal, initializing it if needed. Required because {@link ThreadLocal}
   * is not {@link java.io.Serializable}; the {@code transient} field is {@code null} after deserialization (e.g. via
   * {@link #copy()}).
   *
   * @return non-null ThreadLocal whose initial value is 0
   */
  private synchronized ThreadLocal<Integer> getRunDepth() {
    if (runDepth == null) {
      runDepth = new ThreadLocal<Integer>() {
        @Override
        protected Integer initialValue() {
          return Integer.valueOf(0);
        }
      };
    }
    return runDepth;
  }

  /**
   * Increments the re-entrancy counter used by {@link #resetActiveStates()}. Must be paired with
   * {@link #exitRunScope()} in a try/finally.
   */
  private void enterRunScope() {
    ThreadLocal<Integer> d = getRunDepth();
    d.set(Integer.valueOf(d.get().intValue() + 1));
  }

  /**
   * Decrements the re-entrancy counter used by {@link #resetActiveStates()}. See {@link #enterRunScope()}.
   */
  private void exitRunScope() {
    ThreadLocal<Integer> d = getRunDepth();
    int next = d.get().intValue() - 1;
    if (next <= 0) {
      d.remove();
    } else {
      d.set(Integer.valueOf(next));
    }
  }

  /**
   * Sets the low-flow bypass threshold ({@code minimumFlow}, kg/hr) on every unit operation in this process. Equipment
   * whose primary inlet mass flow falls below this threshold will auto-bypass (mark itself inactive and skip its run)
   * via {@link neqsim.process.equipment.ProcessEquipmentBaseClass#checkAndHandleLowFlow}.
   *
   * @param thresholdKgPerHour low-flow cutoff in kg/hr (must be &gt;= 0); equipment with inlet flow below this value is
   * bypassed
   */
  public void setSectionLowFlowThreshold(double thresholdKgPerHour) {
    if (thresholdKgPerHour < 0.0) {
      throw new IllegalArgumentException("Low-flow threshold must be >= 0");
    }
    for (ProcessEquipmentInterface unit : unitOperations) {
      unit.setMinimumFlow(thresholdKgPerHour);
    }
  }

  /**
   * Sets the low-flow bypass threshold on every unit operation in this process, expressed in a chosen mass-flow unit.
   *
   * @param threshold low-flow cutoff expressed in {@code unit} (must be &gt;= 0)
   * @param unit mass-flow unit; see
   * {@link neqsim.process.equipment.ProcessEquipmentBaseClass#setMinimumFlow(double, String)}
   * @throws IllegalArgumentException if the threshold is negative or the unit is not a recognised mass-flow unit
   */
  public void setSectionLowFlowThreshold(double threshold, String unit) {
    setSectionLowFlowThreshold(
        threshold * neqsim.process.equipment.ProcessEquipmentBaseClass.massFlowConversionToKgPerHour(unit));
  }

  /**
   * Sets the low-flow bypass threshold ({@code minimumFlow}, kg/hr) on a single named unit operation. Useful for tuning
   * per-unit cutoffs (e.g., a higher threshold on a small recycle pump than on the main feed train).
   *
   * @param unitName name of the unit to configure
   * @param thresholdKgPerHour low-flow cutoff in kg/hr (must be &gt;= 0)
   * @throws IllegalArgumentException if no unit with the given name exists or the threshold is negative
   */
  public void setSectionLowFlowThreshold(String unitName, double thresholdKgPerHour) {
    if (thresholdKgPerHour < 0.0) {
      throw new IllegalArgumentException("Low-flow threshold must be >= 0");
    }
    ProcessEquipmentInterface unit = getUnit(unitName);
    if (unit == null) {
      throw new IllegalArgumentException("No unit named '" + unitName + "' in process");
    }
    unit.setMinimumFlow(thresholdKgPerHour);
  }

  /**
   * Sets the low-flow bypass threshold on every unit operation as a fraction of the unit's current primary inlet flow.
   * Useful as a relative cutoff (e.g., "bypass anything currently below 1% of its inlet flow"). Units with no inlet
   * stream or whose inlet flow lookup fails are skipped.
   *
   * @param fraction fraction of the current inlet flow to use as the cutoff (must be &gt;= 0, typical values 0.001 -
   * 0.05)
   * @return the number of units whose threshold was updated
   * @throws IllegalArgumentException if fraction is negative
   */
  public int setSectionLowFlowThresholdFraction(double fraction) {
    if (fraction < 0.0) {
      throw new IllegalArgumentException("Fraction must be >= 0");
    }
    int updated = 0;
    for (ProcessEquipmentInterface unit : unitOperations) {
      java.util.List<neqsim.process.equipment.stream.StreamInterface> inlets;
      try {
        inlets = unit.getInletStreams();
      } catch (RuntimeException ex) {
        continue;
      }
      if (inlets == null || inlets.isEmpty() || inlets.get(0) == null) {
        continue;
      }
      try {
        double inletFlow = inlets.get(0).getFlowRate("kg/hr");
        if (Double.isFinite(inletFlow) && inletFlow > 0.0) {
          unit.setMinimumFlow(inletFlow * fraction);
          updated++;
        }
      } catch (RuntimeException ex) {
        // skip units with no thermo system yet
      }
    }
    return updated;
  }

  /**
   * Returns the names of every unit operation that is currently bypassed (either manually locked inactive or
   * auto-bypassed via low-flow detection). Useful for post-run diagnostics in agents and notebooks.
   *
   * @return ordered list of bypassed unit names (may be empty)
   */
  public java.util.List<String> getBypassedUnits() {
    java.util.List<String> bypassed = new java.util.ArrayList<String>();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit.isLockedInactive() || !unit.isActive()) {
        bypassed.add(unit.getName());
      }
    }
    return bypassed;
  }

  /**
   * Largest mass flow found on any unit inlet or outlet stream in this process.
   *
   * <p>
   * Streams that cannot be read - typically because the unit has not been solved yet - are skipped.
   * </p>
   *
   * @return the largest mass flow in kg/hr, or 0.0 when no stream could be read
   */
  public double getMaxStreamFlowRate() {
    double largest = 0.0;
    for (ProcessEquipmentInterface unit : unitOperations) {
      largest = Math.max(largest, largestFlowIn(unit.getInletStreams()));
      largest = Math.max(largest, largestFlowIn(unit.getOutletStreams()));
    }
    return largest;
  }

  /**
   * Streams that enter this process from outside it: inlet streams of some unit that no unit in this process produces.
   *
   * <p>
   * This is the process mass-balance boundary on the feed side, and it is what {@link #getTotalFeedFlowRate()} sums.
   * Recycle loops are excluded automatically because a recycle's target stream is an outlet of the
   * {@link neqsim.process.equipment.util.Recycle} unit.
   * </p>
   *
   * @return identity-distinct list of feed streams (may be empty)
   */
  public java.util.List<neqsim.process.equipment.stream.StreamInterface> getFeedStreams() {
    java.util.Set<neqsim.process.equipment.stream.StreamInterface> produced = java.util.Collections
        .newSetFromMap(new java.util.IdentityHashMap<neqsim.process.equipment.stream.StreamInterface, Boolean>());
    collectProducedStreams(produced);
    java.util.Set<neqsim.process.equipment.stream.StreamInterface> inlets = java.util.Collections
        .newSetFromMap(new java.util.IdentityHashMap<neqsim.process.equipment.stream.StreamInterface, Boolean>());
    collectInletStreams(inlets);
    java.util.List<neqsim.process.equipment.stream.StreamInterface> feeds = new java.util.ArrayList<neqsim.process.equipment.stream.StreamInterface>();
    for (neqsim.process.equipment.stream.StreamInterface stream : inlets) {
      if (!produced.contains(stream)) {
        feeds.add(stream);
      }
    }
    return feeds;
  }

  /**
   * Total mass flow entering this process across its feed boundary.
   *
   * <p>
   * This is the physical throughput of the flowsheet and the reference scale used by automatic convergence tuning. It
   * is deliberately a sum over the feed boundary rather than a maximum over all streams: an internal recycle or a
   * not-yet-solved stream can carry an arbitrarily large flow and would otherwise set a meaningless scale.
   * </p>
   *
   * @return total feed mass flow in kg/hr, or 0.0 when no feed stream could be read
   */
  public double getTotalFeedFlowRate() {
    double total = 0.0;
    for (neqsim.process.equipment.stream.StreamInterface stream : getFeedStreams()) {
      try {
        double flow = stream.getFlowRate("kg/hr");
        if (!Double.isNaN(flow) && !Double.isInfinite(flow) && flow > 0.0) {
          total += flow;
        }
      } catch (RuntimeException ex) {
        logger.debug("Could not read feed flow rate while detecting the process flow scale", ex);
      }
    }
    return total;
  }

  /**
   * Adds every stream produced by a unit in this process to the supplied identity set.
   *
   * @param produced set to add to
   */
  void collectProducedStreams(java.util.Set<neqsim.process.equipment.stream.StreamInterface> produced) {
    for (ProcessEquipmentInterface unit : unitOperations) {
      java.util.List<neqsim.process.equipment.stream.StreamInterface> outlets;
      try {
        outlets = unit.getOutletStreams();
      } catch (RuntimeException ex) {
        continue;
      }
      if (outlets == null) {
        continue;
      }
      for (neqsim.process.equipment.stream.StreamInterface stream : outlets) {
        if (stream != null && stream != unit) {
          produced.add(stream);
        }
      }
    }
  }

  /**
   * Adds every stream consumed by a unit in this process to the supplied identity set.
   *
   * @param inlets set to add to
   */
  void collectInletStreams(java.util.Set<neqsim.process.equipment.stream.StreamInterface> inlets) {
    for (ProcessEquipmentInterface unit : unitOperations) {
      java.util.List<neqsim.process.equipment.stream.StreamInterface> streams;
      try {
        streams = unit.getInletStreams();
      } catch (RuntimeException ex) {
        continue;
      }
      if (streams == null) {
        continue;
      }
      for (neqsim.process.equipment.stream.StreamInterface stream : streams) {
        if (stream != null && stream != unit) {
          inlets.add(stream);
        }
      }
    }
  }

  /**
   * Largest readable mass flow in a list of streams.
   *
   * @param streams streams to inspect; may be null or contain nulls
   * @return the largest mass flow in kg/hr, or 0.0 when none could be read
   */
  private double largestFlowIn(java.util.List<neqsim.process.equipment.stream.StreamInterface> streams) {
    if (streams == null) {
      return 0.0;
    }
    double largest = 0.0;
    for (neqsim.process.equipment.stream.StreamInterface stream : streams) {
      if (stream == null) {
        continue;
      }
      try {
        double flow = stream.getFlowRate("kg/hr");
        if (!Double.isNaN(flow) && !Double.isInfinite(flow)) {
          largest = Math.max(largest, Math.abs(flow));
        }
      } catch (RuntimeException ex) {
        logger.debug("Could not read flow rate while detecting the process flow scale", ex);
      }
    }
    return largest;
  }

  /**
   * Applies an automatically derived low-flow bypass threshold to every unit that has no caller-supplied threshold.
   *
   * <p>
   * Unlike {@link #setSectionLowFlowThreshold(double)} this never overwrites a threshold the caller configured, and it
   * remembers which units it manages so {@link #resetAutoLowFlowThreshold()} can undo it. Units whose inlet flow falls
   * below the threshold auto-bypass on their next run and reactivate automatically if flow returns.
   * </p>
   *
   * @param thresholdKgPerHour low-flow bypass threshold in kg/hr; must be &gt;= 0
   * @return the number of units now managed by the automatic threshold
   * @throws IllegalArgumentException if the threshold is negative or not finite
   */
  public int applyAutoLowFlowThreshold(double thresholdKgPerHour) {
    if (Double.isNaN(thresholdKgPerHour) || Double.isInfinite(thresholdKgPerHour) || thresholdKgPerHour < 0.0) {
      throw new IllegalArgumentException(
          "Low-flow threshold must be a finite non-negative number, was " + thresholdKgPerHour);
    }
    int managed = 0;
    for (ProcessEquipmentBaseClass unit : getAutoLowFlowUnits()) {
      if (unit.applyAutoMinimumFlow(thresholdKgPerHour)) {
        managed++;
      }
    }
    return managed;
  }

  /**
   * Gives every recycle without an explicit absolute flow tolerance the supplied flow noise floor.
   *
   * <p>
   * A tear stream otherwise converges on {@link neqsim.process.equipment.util.Recycle#flowBalanceCheck()}, which is an
   * absolute kg/sec residual on small loops but a percentage on large ones. Handing it the same kg/hr noise floor the
   * plant-wide gate uses makes the two criteria agree, so a loop cannot report itself solved on a looser basis than the
   * model demands, nor keep iterating on a residual the model already accepts.
   * </p>
   *
   * @param thresholdKgPerHour absolute flow tolerance in kg/hr; must be &gt;= 0
   * @return the number of recycles the tolerance was applied to
   * @throws IllegalArgumentException if the threshold is negative or not finite
   */
  public int applyAutoRecycleFlowTolerance(double thresholdKgPerHour) {
    if (Double.isNaN(thresholdKgPerHour) || Double.isInfinite(thresholdKgPerHour) || thresholdKgPerHour < 0.0) {
      throw new IllegalArgumentException(
          "Recycle flow tolerance must be a finite non-negative number, was " + thresholdKgPerHour);
    }
    int applied = 0;
    for (Recycle recycle : getAutoTuningRecycles()) {
      if (recycle.applyAutoAbsoluteFlowTolerance(thresholdKgPerHour)) {
        applied++;
      }
    }
    return applied;
  }

  /**
   * Clears automatically assigned recycle tolerances before measuring a fresh process scenario.
   *
   * @return the number of recycle tolerances cleared
   */
  int resetAutoRecycleFlowTolerance() {
    int cleared = 0;
    for (Recycle recycle : getAutoTuningRecycles()) {
      if (recycle.resetAutoAbsoluteFlowTolerance()) {
        cleared++;
      }
    }
    return cleared;
  }

  /**
   * Enables adaptive acceleration on recycles whose caller has not explicitly enabled or disabled it.
   *
   * @return the number of recycles managed by automatic convergence tuning
   */
  int applyAutoRecycleAdaptiveAcceleration() {
    int managed = 0;
    for (Recycle recycle : getAutoTuningRecycles()) {
      if (recycle.applyAutoAdaptiveAcceleration()) {
        managed++;
      }
    }
    return managed;
  }

  /**
   * Clears adaptive acceleration previously enabled by automatic convergence tuning.
   *
   * @return the number of automatically managed recycle settings cleared
   */
  int resetAutoRecycleAdaptiveAcceleration() {
    int cleared = 0;
    for (Recycle recycle : getAutoTuningRecycles()) {
      if (recycle.resetAutoAdaptiveAcceleration()) {
        cleared++;
      }
    }
    return cleared;
  }

  /**
   * Clears every low-flow bypass threshold written by {@link #applyAutoLowFlowThreshold(double)} and reactivates the
   * affected units. Thresholds the caller configured are left untouched.
   *
   * @return the number of units whose automatic threshold was cleared
   */
  public int resetAutoLowFlowThreshold() {
    int cleared = 0;
    for (ProcessEquipmentBaseClass unit : getAutoLowFlowUnits()) {
      if (unit.resetAutoMinimumFlow()) {
        cleared++;
        if (!unit.isLockedInactive()) {
          unit.isActive(true);
        }
      }
    }
    return cleared;
  }

  /** Returns the topology-stable set of units eligible for automatic low-flow tuning. */
  private List<ProcessEquipmentBaseClass> getAutoLowFlowUnits() {
    List<ProcessEquipmentBaseClass> cached = cachedAutoLowFlowUnits;
    if (cached == null) {
      cached = new ArrayList<ProcessEquipmentBaseClass>();
      for (ProcessEquipmentInterface unit : unitOperations) {
        if (!(unit instanceof Setter) && unit instanceof ProcessEquipmentBaseClass) {
          cached.add((ProcessEquipmentBaseClass) unit);
        }
      }
      cachedAutoLowFlowUnits = cached;
    }
    return cached;
  }

  /** Returns the topology-stable recycle subset used by automatic recycle tuning. */
  private List<Recycle> getAutoTuningRecycles() {
    List<Recycle> cached = cachedAutoTuningRecycles;
    if (cached == null) {
      cached = new ArrayList<Recycle>();
      for (ProcessEquipmentInterface unit : unitOperations) {
        if (unit instanceof Recycle) {
          cached.add((Recycle) unit);
        }
      }
      cachedAutoTuningRecycles = cached;
    }
    return cached;
  }

  /**
   * Runs this process until it is solved, letting NeqSim work out its own low-flow filtering.
   *
   * <p>
   * {@link #run()} already iterates the internal recycles to convergence, so a single pass is normally enough. This
   * wrapper adds two things a large flowsheet needs and that otherwise have to be hand-configured per model: after the
   * first pass the total feed flow entering the process is measured and every unit without an explicit threshold gets a
   * low-flow bypass cutoff of {@link #getAutoTuningFlowFraction()} times that scale, so stagnant legs stop being
   * solved. Recycles without an explicit adaptive-acceleration setting may upgrade a stalled direct-substitution loop
   * to Wegstein during this auto-tuned run. The process is then re-run until {@link #solved()} or the pass budget is
   * spent.
   * </p>
   *
   * @param maxIterations maximum number of full process passes to attempt; must be at least 1
   * @return true if the process solved within the pass budget
   * @throws IllegalArgumentException if maxIterations is less than 1
   */
  public boolean runUntilConverged(int maxIterations) {
    if (maxIterations < 1) {
      throw new IllegalArgumentException("maxIterations must be at least 1, was " + maxIterations);
    }
    if (autoConvergenceTuning) {
      resetAutoLowFlowThreshold();
      resetAutoRecycleFlowTolerance();
      resetAutoRecycleAdaptiveAcceleration();
      applyAutoRecycleAdaptiveAcceleration();
    }
    final RunBudget passBudget = budget();
    passBudget.enter();
    try {
      run();
      boolean tuned = false;
      if (autoConvergenceTuning) {
        double scale = getTotalFeedFlowRate();
        if (scale > 0.0 && !Double.isInfinite(scale)) {
          double noiseFloor = scale * autoTuningFlowFraction;
          applyAutoRecycleFlowTolerance(noiseFloor);
          tuned = applyAutoLowFlowThreshold(noiseFloor) > 0;
        }
      }
      int passes = 1;
      while (passes < maxIterations && !Thread.currentThread().isInterrupted() && !passBudget.checkStop(null)
          && (tuned || !solved() || !getOpenRecycles().isEmpty())) {
        run();
        passes++;
        tuned = false;
      }
      boolean converged = solved() && getOpenRecycles().isEmpty() && !passBudget.isTripped();
      RunStatus status = getRunStatus();
      String reason = converged ? "CONVERGED"
          : Thread.currentThread().isInterrupted() ? "INTERRUPTED"
              : recycleSolveStagnated ? "STAGNATED" : "ITERATION_LIMIT";
      status.recordConvergence(converged, recycleSolveStagnated, passes, getOpenRecycles(), reason);
      if (passBudget.isTripped()) {
        status.recordBudget(passBudget.getOutcome(), passBudget.getReason(), passBudget.getTripUnit());
      }
      lastRunDiagnostics = passBudget.snapshot(passes, getTearStreamDiagnostics());
      return converged;
    } finally {
      passBudget.exit();
    }
  }

  /**
   * Runs this process until it is solved, using a default budget of 10 passes.
   *
   * @return true if the process solved within the pass budget
   */
  public boolean runUntilConverged() {
    return runUntilConverged(10);
  }

  /**
   * Whether {@link #runUntilConverged(int)} derives its low-flow bypass threshold from the process flow scale.
   *
   * @return true if automatic convergence tuning is enabled (default)
   */
  public boolean isAutoConvergenceTuning() {
    return autoConvergenceTuning;
  }

  /**
   * Enables or disables automatic convergence tuning for {@link #runUntilConverged(int)}.
   *
   * @param autoConvergenceTuning true to let the process tune its own low-flow bypass threshold
   */
  public void setAutoConvergenceTuning(boolean autoConvergenceTuning) {
    this.autoConvergenceTuning = autoConvergenceTuning;
  }

  /**
   * Noise-floor fraction of the total process feed flow used by {@link #runUntilConverged(int)}.
   *
   * @return the fraction (default 1e-6)
   */
  public double getAutoTuningFlowFraction() {
    return autoTuningFlowFraction;
  }

  /**
   * Sets the noise-floor fraction of the total process feed flow used by {@link #runUntilConverged(int)}.
   *
   * @param autoTuningFlowFraction fraction of the total feed flow; must be finite and in [0, 1)
   * @throws IllegalArgumentException if the value is not finite or outside [0, 1)
   */
  public void setAutoTuningFlowFraction(double autoTuningFlowFraction) {
    if (Double.isNaN(autoTuningFlowFraction) || Double.isInfinite(autoTuningFlowFraction)
        || autoTuningFlowFraction < 0.0 || autoTuningFlowFraction >= 1.0) {
      throw new IllegalArgumentException(
          "autoTuningFlowFraction must be a finite value in [0, 1), was " + autoTuningFlowFraction);
    }
    this.autoTuningFlowFraction = autoTuningFlowFraction;
  }

  /**
   * Manually deactivates a section of the flowsheet by locking the named starting unit and every downstream unit
   * reachable via {@link ProcessConnection.ConnectionType#MATERIAL} edges in {@link #getConnections()}. Traversal stops
   * at any {@link neqsim.process.equipment.mixer.Mixer} whose other inlet streams are still served by active equipment,
   * so the active part of the flowsheet keeps running.
   *
   * @param startUnitName name of the unit at the top of the section to deactivate
   * @return the number of units that were locked inactive (including the start unit)
   * @throws IllegalArgumentException if no unit with the given name exists
   */
  public int deactivateSection(String startUnitName) {
    ProcessEquipmentInterface start = getUnit(startUnitName);
    if (start == null) {
      throw new IllegalArgumentException("No unit named '" + startUnitName + "' in process");
    }
    // Identity based: the traversal must visit each unit exactly once as a distinct node,
    // regardless of any future equality semantics.
    java.util.Set<ProcessEquipmentInterface> visited = java.util.Collections
        .newSetFromMap(new IdentityHashMap<ProcessEquipmentInterface, Boolean>());
    java.util.Deque<ProcessEquipmentInterface> stack = new java.util.ArrayDeque<ProcessEquipmentInterface>();
    stack.push(start);
    while (!stack.isEmpty()) {
      ProcessEquipmentInterface u = stack.pop();
      if (!visited.add(u)) {
        continue;
      }
      // If this is a mixer or recycle node with other (still-active) feed equipment, do not
      // descend past it — otherwise we would silently kill an unrelated branch that still has live
      // feeds.
      if (u != start && (u instanceof neqsim.process.equipment.mixer.Mixer
          || u instanceof neqsim.process.equipment.util.Recycle)) {
        boolean hasOtherActiveFeed = false;
        for (ProcessConnection c : connections) {
          if (c.getType() != ProcessConnection.ConnectionType.MATERIAL) {
            continue;
          }
          ProcessEquipmentInterface target = getUnit(c.getTargetEquipment());
          ProcessEquipmentInterface source = getUnit(c.getSourceEquipment());
          if (target == u && source != null && !visited.contains(source) && !source.isLockedInactive()) {
            hasOtherActiveFeed = true;
            break;
          }
        }
        // Fallback: detect other active feeds via stream wiring (inlet stream of u produced by
        // a
        // unit that is still active). This makes the guard work for flowsheets built with
        // getOutletStream() wiring without explicit connect() registration.
        if (!hasOtherActiveFeed && hasOtherActiveFeedViaStreams(u, visited)) {
          hasOtherActiveFeed = true;
        }
        if (hasOtherActiveFeed) {
          // This node is a live boundary (a parallel feed keeps it active): do not
          // descend past it
          // and do not lock it. Only units strictly downstream of the start belong to the
          // section.
          visited.remove(u);
          continue;
        }
      }
      for (ProcessConnection c : connections) {
        if (c.getType() != ProcessConnection.ConnectionType.MATERIAL) {
          continue;
        }
        ProcessEquipmentInterface source = getUnit(c.getSourceEquipment());
        ProcessEquipmentInterface target = getUnit(c.getTargetEquipment());
        if (source == u && target != null) {
          stack.push(target);
        }
      }
      // Fallback: also walk via stream wiring (outlet stream of u == inlet stream of v).
      // This makes deactivateSection() work for flowsheets built with getOutletStream() wiring
      // without requiring explicit connect() registration.
      pushDownstreamViaStreams(u, stack);
    }
    for (ProcessEquipmentInterface u : visited) {
      u.setLockedInactive(true);
    }
    return visited.size();
  }

  /**
   * Detects whether a mixer/recycle node still has at least one active feed coming from a unit that is not already part
   * of the deactivated set, using stream wiring (an inlet stream of the node is an outlet stream of some other
   * still-active unit). Complements the {@link ProcessConnection} based check so the guard also protects flowsheets
   * built with {@code getOutletStream()} wiring.
   *
   * @param node the mixer or recycle unit being evaluated
   * @param visited the set of units already scheduled for deactivation
   * @return {@code true} if another active feed reaches the node, {@code false} otherwise
   */
  private boolean hasOtherActiveFeedViaStreams(ProcessEquipmentInterface node,
      java.util.Set<ProcessEquipmentInterface> visited) {
    java.util.List<neqsim.process.equipment.stream.StreamInterface> nodeInlets;
    try {
      nodeInlets = node.getInletStreams();
    } catch (Exception ex) {
      return false;
    }
    if (nodeInlets == null || nodeInlets.isEmpty()) {
      return false;
    }
    for (neqsim.process.equipment.stream.StreamInterface inlet : nodeInlets) {
      if (inlet == null) {
        continue;
      }
      // An inlet stream that is itself a still-active registered unit (e.g. a feed Stream, which
      // is both a StreamInterface and a ProcessEquipmentInterface) counts as a live feed. Feed
      // streams report no outlet streams, so they are not found by the source-outlet scan below.
      if (inlet instanceof ProcessEquipmentInterface && unitOperations.contains(inlet) && !visited.contains(inlet)
          && !((ProcessEquipmentInterface) inlet).isLockedInactive()) {
        return true;
      }
      for (ProcessEquipmentInterface source : unitOperations) {
        if (source == node || visited.contains(source) || source.isLockedInactive()) {
          continue;
        }
        java.util.List<neqsim.process.equipment.stream.StreamInterface> sourceOutlets;
        try {
          sourceOutlets = source.getOutletStreams();
        } catch (Exception ex) {
          continue;
        }
        if (sourceOutlets == null) {
          continue;
        }
        for (neqsim.process.equipment.stream.StreamInterface outlet : sourceOutlets) {
          if (outlet == inlet) {
            return true;
          }
        }
      }
    }
    return false;
  }

  /**
   * Pushes onto the stack every unit operation in this process whose inlet stream list contains an outlet stream of the
   * given source unit. Used as a fallback traversal in {@link #deactivateSection(String)} and
   * {@link #activateSection(String)} so the feature works even when {@link ProcessConnection} edges were never
   * registered with {@link #connect(String, String)}.
   *
   * @param source the unit whose outlet streams should be followed downstream
   * @param stack DFS stack to push discovered downstream units onto
   */
  private void pushDownstreamViaStreams(ProcessEquipmentInterface source,
      java.util.Deque<ProcessEquipmentInterface> stack) {
    java.util.List<neqsim.process.equipment.stream.StreamInterface> outlets;
    try {
      outlets = source.getOutletStreams();
    } catch (Exception ex) {
      return;
    }
    if (outlets == null || outlets.isEmpty()) {
      return;
    }
    for (ProcessEquipmentInterface v : unitOperations) {
      if (v == source) {
        continue;
      }
      java.util.List<neqsim.process.equipment.stream.StreamInterface> vInlets;
      try {
        vInlets = v.getInletStreams();
      } catch (Exception ex) {
        continue;
      }
      if (vInlets == null) {
        continue;
      }
      for (neqsim.process.equipment.stream.StreamInterface outlet : outlets) {
        if (outlet == null) {
          continue;
        }
        for (neqsim.process.equipment.stream.StreamInterface inlet : vInlets) {
          if (inlet == outlet) {
            stack.push(v);
            break;
          }
        }
      }
    }
  }

  /**
   * Re-activates a previously deactivated section of the flowsheet by clearing the locked-inactive flag on the named
   * starting unit and every downstream unit reachable via MATERIAL connections.
   *
   * @param startUnitName name of the unit at the top of the section to reactivate
   * @return the number of units that were unlocked (including the start unit)
   * @throws IllegalArgumentException if no unit with the given name exists
   */
  public int activateSection(String startUnitName) {
    ProcessEquipmentInterface start = getUnit(startUnitName);
    if (start == null) {
      throw new IllegalArgumentException("No unit named '" + startUnitName + "' in process");
    }
    // Identity based: see deactivateSection(String).
    java.util.Set<ProcessEquipmentInterface> visited = java.util.Collections
        .newSetFromMap(new IdentityHashMap<ProcessEquipmentInterface, Boolean>());
    java.util.Deque<ProcessEquipmentInterface> stack = new java.util.ArrayDeque<ProcessEquipmentInterface>();
    stack.push(start);
    while (!stack.isEmpty()) {
      ProcessEquipmentInterface u = stack.pop();
      if (!visited.add(u)) {
        continue;
      }
      for (ProcessConnection c : connections) {
        if (c.getType() != ProcessConnection.ConnectionType.MATERIAL) {
          continue;
        }
        ProcessEquipmentInterface source = getUnit(c.getSourceEquipment());
        ProcessEquipmentInterface target = getUnit(c.getTargetEquipment());
        if (source == u && target != null) {
          stack.push(target);
        }
      }
      pushDownstreamViaStreams(u, stack);
    }
    for (ProcessEquipmentInterface u : visited) {
      u.setLockedInactive(false);
    }
    return visited.size();
  }

  /**
   * Unlocks every unit operation in this process system, restoring full execution on the next run.
   *
   * @return the number of units that had their locked-inactive flag cleared
   */
  public int activateAll() {
    int count = 0;
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit.isLockedInactive()) {
        unit.setLockedInactive(false);
        count++;
      }
    }
    return count;
  }

  /**
   * Run simulation with a simple callback for each completed unit operation. This is a convenience method for
   * Python/Jupyter integration where implementing the full SimulationProgressListener interface may be cumbersome.
   *
   * <p>
   * Example usage in Python/Jupyter:
   *
   * <pre>
   * def on_complete(unit):
   *     print(f"Completed: {unit.getName()}")
   *     temp = unit.getOutletStream().getTemperature("C")
   *     # Update live plot...
   *
   * process.runWithCallback(on_complete)
   * </pre>
   *
   * @param callback Consumer function called with each completed unit operation. May be null for no callbacks
   * (equivalent to regular run()).
   */
  public void runWithCallback(java.util.function.Consumer<ProcessEquipmentInterface> callback) {
    runWithCallback(callback, UUID.randomUUID());
  }

  /**
   * Run simulation with a simple callback for each completed unit operation.
   *
   * @param callback Consumer function called with each completed unit operation
   * @param id calculation identifier for tracking
   */
  public void runWithCallback(java.util.function.Consumer<ProcessEquipmentInterface> callback, UUID id) {
    // Wrap the simple callback in a full listener if provided
    SimulationProgressListener originalListener = this.progressListener;
    if (callback != null) {
      this.progressListener = new SimulationProgressListener() {
        @Override
        public void onUnitComplete(ProcessEquipmentInterface unit, int unitIndex, int totalUnits, int iterationNumber) {
          callback.accept(unit);
        }
      };
    }

    try {
      runWithProgress(id);
    } finally {
      // Restore original listener
      this.progressListener = originalListener;
    }
  }

  /**
   * Run simulation with full progress monitoring. This method executes the process system and invokes the registered
   * SimulationProgressListener after each unit operation and iteration completes.
   *
   * <p>
   * This is the primary method for digital twin applications requiring real-time feedback. It supports:
   * <ul>
   * <li>Progress callbacks after each unit operation</li>
   * <li>Iteration callbacks for recycle convergence monitoring</li>
   * <li>Error callbacks with optional continuation</li>
   * <li>Thread interruption handling</li>
   * </ul>
   *
   * @param id calculation identifier for tracking
   */
  public void runWithProgress(UUID id) {
    boolean requireRecycleConfirmation = requiresRecycleConfirmation();
    // Determine execution order
    List<ProcessEquipmentInterface> executionOrder;
    if (useGraphBasedExecution) {
      List<ProcessEquipmentInterface> topoOrder = getTopologicalOrder();
      executionOrder = (topoOrder != null) ? topoOrder : unitOperations;
    } else {
      executionOrder = unitOperations;
    }

    int totalUnits = executionOrder.size();

    // Notify simulation start
    notifySimulationStart(totalUnits);
    publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.INFO, getName(),
        "Simulation started with " + totalUnits + " units", ProcessEvent.Severity.INFO));

    // Auto-validate equipment setup before first run
    if (autoValidate) {
      runAutoValidation(executionOrder);
    }

    // Run setters first
    for (int i = 0; i < totalUnits; i++) {
      ProcessEquipmentInterface unit = executionOrder.get(i);
      if (unit instanceof Setter) {
        unit.run(id);
        notifyUnitComplete(unit, i, totalUnits, 0);
      }
    }

    // Initialize recycle controller
    boolean hasRecycle = false;
    recycleController.clear();
    for (int i = 0; i < totalUnits; i++) {
      ProcessEquipmentInterface unit = executionOrder.get(i);
      if (unit instanceof Recycle) {
        hasRecycle = true;
        recycleController.addRecycle((Recycle) unit);
      }
    }
    recycleController.init();

    // Main iteration loop
    boolean isConverged = true;
    int iter = 0;
    do {
      iter++;
      isConverged = true;

      // Notify before-iteration
      notifyBeforeIteration(iter);
      publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.STATE_CHANGE, getName(),
          "Starting iteration " + iter, ProcessEvent.Severity.DEBUG));

      for (int i = 0; i < totalUnits; i++) {
        ProcessEquipmentInterface unit = executionOrder.get(i);

        if (Thread.currentThread().isInterrupted()) {
          logger.debug("Process simulation was interrupted, exiting runWithProgress()..." + getName());
          break;
        }

        if (!(unit instanceof Recycle)) {
          try {
            if (iter == 1 || needsRecalculation(unit)) {
              notifyBeforeUnit(unit, i, totalUnits, iter);
              runUnitProfiled(unit, id);
            }
            notifyUnitComplete(unit, i, totalUnits, iter);
          } catch (Exception ex) {
            logger.error("Error running unit operation " + unit.getName() + " " + ex.getMessage(), ex);
            publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.ERROR, unit.getName(),
                "Unit error: " + ex.getMessage(), ProcessEvent.Severity.ERROR));
            if (!notifyUnitError(unit, ex)) {
              // Listener requested abort
              return;
            }
          }
        }

        if (unit instanceof Recycle && recycleController.doSolveRecycle((Recycle) unit)) {
          try {
            notifyBeforeUnit(unit, i, totalUnits, iter);
            runUnitProfiled(unit, id);
            notifyUnitComplete(unit, i, totalUnits, iter);
          } catch (Exception ex) {
            logger.error(ex.getMessage(), ex);
            if (!notifyUnitError(unit, ex)) {
              return;
            }
          }
        }
      }

      // Check convergence
      recycleController.recordProductFlows();
      if (!recycleController.solvedAll() || recycleController.hasHigherPriorityLevel()) {
        isConverged = false;
      }

      if (recycleController.solvedCurrentPriorityLevel()) {
        recycleController.nextPriorityLevel();
      } else if (recycleController.hasLoverPriorityLevel() && !recycleController.solvedAll()) {
        recycleController.resetPriorityLevel();
      }

      for (int i = 0; i < totalUnits; i++) {
        ProcessEquipmentInterface unit = executionOrder.get(i);
        if (unit instanceof Adjuster) {
          if (!((Adjuster) unit).solved()) {
            isConverged = false;
            break;
          }
        }
        if (unit instanceof MultiVariableAdjuster) {
          if (!((MultiVariableAdjuster) unit).solved()) {
            isConverged = false;
            break;
          }
        }
      }

      // Notify iteration complete
      double recycleError = recycleController.getMaxResidualError();
      notifyIterationComplete(iter, isConverged, recycleError);

    } while (((!isConverged || (iter < 2 && hasRecycle && (requireRecycleConfirmation || hasAutoDeactivatedRecycle())))
        && iter < 100) && !runStep && !Thread.currentThread().isInterrupted());

    // Notify simulation complete
    notifySimulationComplete(iter, isConverged);
    publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.SIMULATION_COMPLETE, getName(),
        "Simulation completed after " + iter + " iterations, converged=" + isConverged,
        isConverged ? ProcessEvent.Severity.INFO : ProcessEvent.Severity.WARNING));

    for (int i = 0; i < totalUnits; i++) {
      executionOrder.get(i).setCalculationIdentifier(id);
    }
    setCalculationIdentifier(id);
  }

  /**
   * Notify the progress listener that a unit operation has completed.
   *
   * @param unit the completed unit
   * @param unitIndex index of the unit
   * @param totalUnits total number of units
   * @param iterationNumber current iteration
   */
  private void notifyUnitComplete(ProcessEquipmentInterface unit, int unitIndex, int totalUnits, int iterationNumber) {
    if (progressListener != null) {
      try {
        progressListener.onUnitComplete(unit, unitIndex, totalUnits, iterationNumber);
      } catch (Exception ex) {
        logger.warn("Progress listener threw exception in onUnitComplete: " + ex.getMessage());
      }
    }
  }

  /**
   * Notify the progress listener that an iteration has completed.
   *
   * @param iterationNumber the completed iteration
   * @param converged whether the system has converged
   * @param recycleError maximum recycle error
   */
  private void notifyIterationComplete(int iterationNumber, boolean converged, double recycleError) {
    if (progressListener != null) {
      try {
        progressListener.onIterationComplete(iterationNumber, converged, recycleError);
      } catch (Exception ex) {
        logger.warn("Progress listener threw exception in onIterationComplete: " + ex.getMessage());
      }
    }
  }

  /**
   * Notify the progress listener that a unit operation encountered an error.
   *
   * @param unit the unit that failed
   * @param exception the exception
   * @return true to continue, false to abort
   */
  private boolean notifyUnitError(ProcessEquipmentInterface unit, Exception exception) {
    if (progressListener != null) {
      try {
        return progressListener.onUnitError(unit, exception);
      } catch (Exception ex) {
        logger.warn("Progress listener threw exception in onUnitError: " + ex.getMessage());
      }
    }
    return false; // Default: abort on error
  }

  /**
   * Notify the progress listener that a unit operation is about to start.
   *
   * @param unit the unit about to run
   * @param unitIndex index of the unit
   * @param totalUnits total number of units
   * @param iterationNumber current iteration
   */
  private void notifyBeforeUnit(ProcessEquipmentInterface unit, int unitIndex, int totalUnits, int iterationNumber) {
    if (progressListener != null) {
      try {
        progressListener.onBeforeUnit(unit, unitIndex, totalUnits, iterationNumber);
      } catch (Exception ex) {
        logger.warn("Progress listener threw exception in onBeforeUnit: " + ex.getMessage());
      }
    }
  }

  /**
   * Notify the progress listener that an iteration is about to start.
   *
   * @param iterationNumber the iteration about to start
   */
  private void notifyBeforeIteration(int iterationNumber) {
    if (progressListener != null) {
      try {
        progressListener.onBeforeIteration(iterationNumber);
      } catch (Exception ex) {
        logger.warn("Progress listener threw exception in onBeforeIteration: " + ex.getMessage());
      }
    }
  }

  /**
   * Notify the progress listener that the simulation is starting.
   *
   * @param totalUnits total number of unit operations
   */
  private void notifySimulationStart(int totalUnits) {
    if (progressListener != null) {
      try {
        progressListener.onSimulationStart(totalUnits);
      } catch (Exception ex) {
        logger.warn("Progress listener threw exception in onSimulationStart: " + ex.getMessage());
      }
    }
  }

  /**
   * Notify the progress listener that the simulation has completed.
   *
   * @param totalIterations total number of iterations executed
   * @param converged whether the simulation converged
   */
  private void notifySimulationComplete(int totalIterations, boolean converged) {
    if (progressListener != null) {
      try {
        progressListener.onSimulationComplete(totalIterations, converged);
      } catch (Exception ex) {
        logger.warn("Progress listener threw exception in onSimulationComplete: " + ex.getMessage());
      }
    }
  }

  /**
   * Publish a process event to the event bus if event publishing is enabled.
   *
   * @param event the event to publish
   */
  private void publishEvent(ProcessEvent event) {
    if (publishEvents && event != null) {
      try {
        ProcessEventBus.getInstance().publish(event);
      } catch (Exception ex) {
        logger.warn("Failed to publish process event: " + ex.getMessage());
      }
    }
  }

  /**
   * Run auto-validation on all equipment units. Called once before the first iteration when autoValidate is enabled.
   *
   * @param executionOrder the list of units to validate
   */
  private void runAutoValidation(List<ProcessEquipmentInterface> executionOrder) {
    for (int i = 0; i < executionOrder.size(); i++) {
      ProcessEquipmentInterface unit = executionOrder.get(i);
      try {
        neqsim.util.validation.ValidationResult result = unit.validateSetup();
        if (result != null && !result.isValid()) {
          logger.warn("Validation warning for " + unit.getName() + ": " + result);
          if (publishEvents) {
            publishEvent(ProcessEvent.warning(unit.getName(), "Setup validation failed: " + result.toString()));
          }
        }
      } catch (Exception ex) {
        logger.debug("Could not validate " + unit.getName() + ": " + ex.getMessage());
      }
    }
  }

  /*
   * signalDB = new String[1000][1 + 3 * measurementDevices.size()];
   *
   * signalDB[timeStepNumber] = new String[1 + 3 * measurementDevices.size()]; for (int i = 0; i <
   * measurementDevices.size(); i++) { signalDB[timeStepNumber][0] = Double.toString(time); signalDB[timeStepNumber][3 *
   * i + 1] = ((MeasurementDeviceInterface) measurementDevices.get(i)) .getName(); signalDB[timeStepNumber][3 * i + 2] =
   * Double .toString(((MeasurementDeviceInterface) measurementDevices.get(i)).getMeasuredValue());
   * signalDB[timeStepNumber][3 * i + 3] = ((MeasurementDeviceInterface) measurementDevices.get(i)) .getUnit(); }
   */

  /**
   * Validates a requested transient timestep before any process state is changed.
   *
   * @param dt timestep in seconds
   * @throws IllegalArgumentException if {@code dt} is non-finite or not greater than zero
   */
  static void validateTransientTimestep(double dt) {
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Transient timestep must be finite and greater than zero: " + dt);
    }
  }

  /**
   * runTransient.
   */
  public void runTransient() {
    runTransient(getTimeStep(), UUID.randomUUID());
  }

  /**
   * Advances one transient process timestep.
   *
   * <p>
   * Setter units execute once as a dedicated pre-step specification phase through their transient contract. They are
   * excluded from subsequent equipment integration passes so explicit, semi-implicit, and parallel stepping apply each
   * setter once and advance its clock by exactly {@code dt}.
   * </p>
   *
   * @param dt timestep in seconds
   * @param id calculation identifier shared by the timestep
   * @throws IllegalArgumentException if {@code dt} is non-finite or not greater than zero
   */
  @Override
  public synchronized void runTransient(double dt, UUID id) {
    validateTransientTimestep(dt);
    double limit = transientSubstepLimit();
    if (limit == Double.POSITIVE_INFINITY) {
      // No unit constrains the step: one plain integration step, no checkpointing overhead.
      lastTransientSubstepCount = 1;
      runTransientInternal(dt, id, true);
      return;
    }
    // A finite limit marks stiffness potential. Even when the pre-step limit allows the whole step, it is checked
    // afterwards: the limit is estimated from the previous state, and the first dynamic step or a controller action
    // can raise the boundary flows far above it.
    int maxSubsteps = getMaxTransientSubstepsPerStep();
    double minimumSubstep = dt / maxSubsteps;
    boolean retryable = (activeTransientStepTransaction == null || !activeTransientStepTransaction.isOpen())
        && isTransientSubstepRollbackAvailable();
    double remaining = dt;
    int count = 0;
    try {
      while (true) {
        double h = Math.max(Math.min(limit, remaining), minimumSubstep);
        int pieces = (int) Math.ceil(remaining / h - 1.0e-9);
        // At the sub-step cap the final sub-step covers the remaining time and cannot be shortened by a retry.
        boolean forced = count + 1 >= maxSubsteps;
        boolean last = pieces <= 1 || forced;
        h = last ? remaining : remaining / pieces;
        boolean shortenable = !forced && h > minimumSubstep * (1.0 + 1.0e-9);
        intermediateTransientSubstep = !last;
        UUID substepId = last ? id : UUID.randomUUID();
        if (!retryable) {
          count++;
          runTransientInternal(h, substepId, true);
        } else {
          TransientStepTransaction transaction = beginTransientStepTransaction();
          double nextLimit;
          try {
            runTransientInternal(h, substepId, true);
            nextLimit = transientSubstepLimit();
          } catch (RuntimeException ex) {
            transaction.rollback();
            if (!shortenable) {
              throw ex;
            }
            limit = Math.max(h * 0.25, minimumSubstep);
            continue;
          }
          if (shortenable && h > TRANSIENT_SUBSTEP_REJECT_RATIO * nextLimit) {
            // The step changed the state (e.g. a controller opened a valve) so much that it was far longer than the
            // limit of the new state: discard it and retry with the new limit.
            transaction.rollback();
            limit = Math.max(nextLimit, minimumSubstep);
            continue;
          }
          transaction.commit();
          count++;
          limit = nextLimit;
        }
        if (last) {
          break;
        }
        remaining -= h;
        if (!retryable) {
          limit = transientSubstepLimit();
        }
      }
    } finally {
      intermediateTransientSubstep = false;
      lastTransientSubstepCount = count;
      setTimeStep(dt);
    }
  }

  /**
   * Ratio between an accepted sub-step and the stability limit of the state it produced above which the sub-step is
   * rolled back and retried. With the separator factor of 0.1 this rejects steps longer than 0.4 gas-cap inventory time
   * constants of the new state.
   */
  private static final double TRANSIENT_SUBSTEP_REJECT_RATIO = 4.0;

  /**
   * Returns whether automatic sub-steps can be rolled back and retried, which requires complete transient transaction
   * coverage.
   *
   * @return true when every process element supports transient checkpoints
   */
  private boolean isTransientSubstepRollbackAvailable() {
    try {
      return getTransientTransactionCoverage().isComplete();
    } catch (RuntimeException ex) {
      return false;
    }
  }

  /**
   * Returns the largest sub-step allowed by the user cap and, when automatic sub-stepping is enabled, by the stability
   * estimates of the active units.
   *
   * @return sub-step limit in seconds, or positive infinity when unconstrained
   */
  private double transientSubstepLimit() {
    double limit = Double.POSITIVE_INFINITY;
    if (maxTransientSubstepSeconds > 0.0 && Double.isFinite(maxTransientSubstepSeconds)) {
      limit = maxTransientSubstepSeconds;
    }
    if (isAutomaticTransientSubstepping()) {
      for (int i = 0; i < unitOperations.size(); i++) {
        ProcessEquipmentInterface unit = unitOperations.get(i);
        if (unit == null || unit.isLockedInactive() || !unit.isActive()) {
          continue;
        }
        double unitLimit;
        try {
          unitLimit = unit.getMaxStableTransientTimeStep();
        } catch (RuntimeException ex) {
          continue;
        }
        if (unitLimit > 0.0 && unitLimit < limit) {
          limit = unitLimit;
        }
      }
    }
    return limit;
  }

  /**
   * Enables or disables automatic transient sub-stepping. When enabled (the default), each
   * {@link #runTransient(double, UUID)} call is split into equal sub-steps no longer than the smallest
   * {@link ProcessEquipmentInterface#getMaxStableTransientTimeStep()} reported by the active units, for example a
   * dynamic {@link neqsim.process.equipment.separator.Separator} whose gas cap would otherwise overshoot. The process
   * clock still advances by the requested step, only one measurement-history row is stored per call, and the process
   * time step is restored to the requested value afterwards.
   *
   * @param enabled true to enable automatic sub-stepping
   */
  public void setAutomaticTransientSubstepping(boolean enabled) {
    automaticTransientSubstepping = Boolean.valueOf(enabled);
  }

  /**
   * Returns whether automatic transient sub-stepping is enabled.
   *
   * @return true when enabled (the default)
   */
  public boolean isAutomaticTransientSubstepping() {
    return automaticTransientSubstepping == null || automaticTransientSubstepping.booleanValue();
  }

  /**
   * Sets a fixed upper limit on the transient sub-step length. It applies whether or not automatic sub-stepping is
   * enabled.
   *
   * @param seconds largest sub-step in seconds; zero, negative or non-finite removes the cap
   */
  public void setMaxTransientSubstep(double seconds) {
    maxTransientSubstepSeconds = seconds;
  }

  /**
   * Returns the fixed upper limit on the transient sub-step length.
   *
   * @return largest sub-step in seconds, or positive infinity when no cap is set
   */
  public double getMaxTransientSubstep() {
    return maxTransientSubstepSeconds > 0.0 && Double.isFinite(maxTransientSubstepSeconds) ? maxTransientSubstepSeconds
        : Double.POSITIVE_INFINITY;
  }

  /**
   * Sets the largest number of sub-steps one {@link #runTransient(double, UUID)} call may use. When the stability limit
   * would need more, the sub-step is lengthened to {@code dt / maxSubsteps}.
   *
   * @param maxSubsteps maximum sub-steps per call; non-positive restores {@link #DEFAULT_MAX_TRANSIENT_SUBSTEPS}
   */
  public void setMaxTransientSubstepsPerStep(int maxSubsteps) {
    maxTransientSubstepsPerStep = maxSubsteps;
  }

  /**
   * Returns the largest number of sub-steps one transient call may use.
   *
   * @return maximum sub-steps per call
   */
  public int getMaxTransientSubstepsPerStep() {
    return maxTransientSubstepsPerStep > 0 ? maxTransientSubstepsPerStep : DEFAULT_MAX_TRANSIENT_SUBSTEPS;
  }

  /**
   * Returns the number of integration sub-steps used by the most recent {@link #runTransient(double, UUID)} call.
   *
   * @return sub-step count, or 0 before the first transient call
   */
  public int getLastTransientSubstepCount() {
    return lastTransientSubstepCount;
  }

  /**
   * Advances an adaptive trial after its coordinator has fired start-of-interval events.
   *
   * @param dt trial timestep in seconds
   * @param id physical child identifier
   */
  synchronized void runTransientAdaptiveTrial(double dt, UUID id) {
    runTransientInternal(dt, id, false);
  }

  /**
   * Executes the common transient path with explicit scheduler ownership.
   *
   * @param dt timestep in seconds
   * @param id physical-step identity
   * @param fireEndEvents whether to preserve the legacy end-time scheduler semantics
   */
  private void runTransientInternal(double dt, UUID id, boolean fireEndEvents) {
    validateTransientTimestep(dt);
    if (controlStructures == null) {
      controlStructures = new ArrayList<ControlStructureInterface>(0);
    }
    ensureInitialStateSnapshot();
    applyFlowsheetWideSettings();

    // Construct transient events lazily: publishing is disabled by default, and building
    // descriptions, IDs, timestamps, and property maps is otherwise pure overhead.
    if (publishEvents) {
      publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.STATE_CHANGE, getName(),
          "Transient timestep " + timeStepNumber + " starting at t=" + String.format("%.3f", time) + " s, dt="
              + String.format("%.4f", dt) + " s",
          ProcessEvent.Severity.DEBUG));
    }

    for (int i = 0; i < unitOperations.size(); i++) {
      ProcessEquipmentInterface unit = unitOperations.get(i);
      if (unit instanceof Setter) {
        unit.runTransient(dt, id);
      }
    }

    setTimeStep(dt);
    increaseTime(dt);

    // Fire any scheduled events whose trigger time has been reached. Events run BEFORE
    // equipment so an ESD/IOA action (e.g. valve close, setpoint change) takes effect on
    // the current timestep. Exceptions inside an event payload are surfaced to stderr by
    // the scheduler and do not abort the transient loop.
    if (fireEndEvents && eventScheduler != null) {
      eventScheduler.fireDueEvents(time);
    }

    // Apply field data from INPUT instruments before running the model
    applyFieldInputs();

    // One opt-in physical instrument scan occurs after events and field inputs but before equipment/controllers.
    // Duplicate registration remains safe because sampled devices are idempotent for one physical-step identifier.
    for (int i = 0; i < measurementDevices.size(); i++) {
      MeasurementDeviceInterface device = measurementDevices.get(i);
      if (device instanceof neqsim.process.measurementdevice.TransientMeasurementDevice) {
        neqsim.process.measurementdevice.TransientMeasurementDevice sampled = (neqsim.process.measurementdevice.TransientMeasurementDevice) device;
        if (sampled.isTransientSamplingEnabled()) {
          sampled.sampleTransient(dt, id);
        }
      }
    }

    // Track mass before transient step
    if (enableMassBalanceTracking) {
      double currentMass = calculateTotalSystemMass();
      if (previousTotalMass > 0) {
        massBalanceError = Math.abs(currentMass - previousTotalMass) / previousTotalMass * 100.0;
        if (massBalanceError > massBalanceErrorThreshold) {
          logger.warn("Mass balance error: " + String.format("%.3f", massBalanceError) + "% (threshold: "
              + massBalanceErrorThreshold + "%) at time " + time + " s");
          publishEvent(ProcessEvent.thresholdCrossed(getName(), "massBalanceError", massBalanceError,
              massBalanceErrorThreshold, true));
        }
      }
      previousTotalMass = currentMass;
    }

    // Run equipment transient calculations
    // Note: Multiple iterations cause accumulation errors - run once per time step.
    // Equipment that is manually locked inactive (setLockedInactive) or auto-deactivated
    // by low-flow bypass keeps its current state during the timestep — same skip gate as
    // the steady run() path (runUnitProfiled). See docs/process/processmodel/low_flow_bypass.md.
    if (parallelTransientEnabled && unitOperations.size() > 1 && !hasRecycles() && !hasRecycleFlowCoordinators()) {
      if (!runEquipmentTransientParallel(dt, id)) {
        return;
      }
    } else {
      for (int i = 0; i < unitOperations.size(); i++) {
        runUnitTransientSkippingInactive(unitOperations.get(i), dt, id);
      }
    }

    // Semi-implicit: run a second pass for improved stability
    if (integrationMethod == IntegrationMethod.SEMI_IMPLICIT) {
      if (parallelTransientEnabled && unitOperations.size() > 1 && !hasRecycles() && !hasRecycleFlowCoordinators()) {
        if (!runEquipmentTransientParallel(dt, id)) {
          return;
        }
      } else {
        for (int i = 0; i < unitOperations.size(); i++) {
          runUnitTransientSkippingInactive(unitOperations.get(i), dt, id);
        }
      }
    }

    // Process-level control structures run after equipment and before standalone controllers. One Java object is
    // scheduled at most once, while each qualified structure owns UUID idempotence across repeated process calls.
    java.util.Set<ControlStructureInterface> scheduledStructures = java.util.Collections
        .newSetFromMap(new IdentityHashMap<ControlStructureInterface, Boolean>());
    for (int i = 0; i < controlStructures.size(); i++) {
      ControlStructureInterface structure = controlStructures.get(i);
      if (structure == null) {
        throw new IllegalStateException("Process system '" + getName() + "' contains a null control structure");
      }
      if (scheduledStructures.add(structure) && structure.isActive() && !structure.hasRunTransient(id)) {
        structure.runTransient(dt, id);
      }
    }

    // Explicit controller scan phase: run standalone controllers registered via
    // add(ControllerDeviceInterface). Identity coalescing prevents repeated standalone
    // registration from integrating mutable state more than once. The calculation
    // identifier distinguishes a controller actually executed inside equipment from one
    // merely attached to equipment for association or discovery.
    java.util.Set<ControllerDeviceInterface> scheduledControllers = java.util.Collections
        .newSetFromMap(new IdentityHashMap<ControllerDeviceInterface, Boolean>());
    for (int i = 0; i < controllerDevices.size(); i++) {
      ControllerDeviceInterface ctrl = controllerDevices.get(i);
      if (scheduledControllers.add(ctrl) && ctrl.isActive() && !ctrl.hasRunTransient(id)) {
        ctrl.runTransient(ctrl.getResponse(), dt, id);
      }
    }

    // Publish post-controller, pre-measurement event
    if (publishEvents) {
      publishEvent(new ProcessEvent(ProcessEvent.generateId(), ProcessEvent.EventType.STATE_CHANGE, getName(),
          "Controllers completed for timestep " + timeStepNumber, ProcessEvent.Severity.DEBUG));
    }

    timeStepNumber++;
    String[] row = null;
    if (isMeasurementHistoryRecordingEnabled() && !intermediateTransientSubstep) {
      row = new String[1 + 3 * measurementDevices.size()];
      row[0] = Double.toString(time);
    }
    for (int i = 0; i < measurementDevices.size(); i++) {
      MeasurementDeviceInterface device = measurementDevices.get(i);
      double measuredValue;
      if (device instanceof neqsim.process.measurementdevice.TransientMeasurementDevice
          && ((neqsim.process.measurementdevice.TransientMeasurementDevice) device).hasTransientSample(id)) {
        measuredValue = ((neqsim.process.measurementdevice.TransientMeasurementDevice) device).getTransientSample();
      } else {
        measuredValue = device.getMeasuredValue();
      }
      if (row != null) {
        row[3 * i + 1] = device.getName();
        row[3 * i + 2] = Double.toString(measuredValue);
        row[3 * i + 3] = device.getUnit();
      }
      alarmManager.evaluateMeasurement(device, measuredValue, dt, time);
    }
    if (row != null) {
      measurementHistory.add(row);
    }
    setCalculationIdentifier(id);
  }

  /**
   * Runs transient calculations in dependency order using the cached process-graph levels. Independent groups within a
   * level execute in parallel; a downstream level is not submitted until every upstream group has completed. Worker
   * exceptions propagate fail-loudly to the caller, stop later groups and dependency levels, and prevent controller,
   * measurement-history, alarm, timestep-counter, and calculation-identifier commit for the failed step. If the caller
   * is interrupted while waiting, its interrupt status is restored and the wait loop stops. Each dependency level
   * checks that status before submitting work, so an interrupt at a level boundary does not enqueue downstream
   * equipment. Already submitted equipment that is queued is cancelled without interrupting tasks already updating
   * state.
   *
   * <p>
   * This boundary is not a whole-step transaction: the process clock, due-event effects, and state already mutated by
   * equipment (including same-level siblings) are not rolled back.
   * </p>
   *
   * @param dt time step in seconds
   * @param id calculation identifier
   * @return {@code true} if the equipment pass completed, or {@code false} if the caller was interrupted
   */
  private boolean runEquipmentTransientParallel(double dt, UUID id) {
    if (Thread.currentThread().isInterrupted()) {
      logger.warn("Parallel transient execution skipped because the caller is interrupted");
      return false;
    }
    ExecutorService executor = getParallelTransientExecutor();
    final AtomicBoolean stopRequested = new AtomicBoolean(false);
    for (List<List<ProcessNode>> levelGroups : getCachedParallelPlan()) {
      if (Thread.currentThread().isInterrupted()) {
        stopRequested.set(true);
        logger.warn("Parallel transient execution stopped before submitting the next dependency level");
        return false;
      }
      List<Future<?>> futures = new ArrayList<Future<?>>(levelGroups.size());
      for (List<ProcessNode> group : levelGroups) {
        final List<ProcessNode> groupToRun = group;
        final double stepSize = dt;
        final UUID calcId = id;
        futures.add(executor.submit(new Runnable() {
          @Override
          public void run() {
            for (ProcessNode node : groupToRun) {
              if (stopRequested.get()) {
                return;
              }
              runUnitTransientSkippingInactive(node.getEquipment(), stepSize, calcId);
            }
          }
        }));
      }
      for (int i = 0; i < futures.size(); i++) {
        Future<?> f = futures.get(i);
        try {
          f.get();
        } catch (InterruptedException ex) {
          stopRequested.set(true);
          Thread.currentThread().interrupt();
          for (int pendingIndex = i; pendingIndex < futures.size(); pendingIndex++) {
            futures.get(pendingIndex).cancel(false);
          }
          logger.warn("Parallel transient execution interrupted; caller interrupt status restored");
          return false;
        } catch (ExecutionException ex) {
          stopRequested.set(true);
          for (int pendingIndex = i + 1; pendingIndex < futures.size(); pendingIndex++) {
            futures.get(pendingIndex).cancel(false);
          }
          throw createWorkerExecutionException("Parallel transient", ex);
        }
      }
    }
    return true;
  }

  /**
   * Returns the reusable executor for parallel transient steps, creating it lazily for the configured worker count.
   * Core workers are allowed to time out after one minute of inactivity so discarded process models do not retain idle
   * threads indefinitely.
   *
   * @return reusable executor sized by {@link #getTransientThreadPoolSize()}
   */
  private synchronized ExecutorService getParallelTransientExecutor() {
    if (parallelTransientExecutor != null && !parallelTransientExecutor.isShutdown()
        && parallelTransientExecutorSize == transientThreadPoolSize) {
      return parallelTransientExecutor;
    }
    shutdownParallelTransientExecutor();
    final ThreadFactory defaultFactory = Executors.defaultThreadFactory();
    ThreadFactory daemonFactory = new ThreadFactory() {
      @Override
      public Thread newThread(Runnable task) {
        Thread worker = defaultFactory.newThread(task);
        worker.setDaemon(true);
        worker.setName("NeqSim-Transient-Worker-" + TRANSIENT_WORKER_COUNTER.getAndIncrement());
        return worker;
      }
    };
    ThreadPoolExecutor executor = new ThreadPoolExecutor(transientThreadPoolSize, transientThreadPoolSize, 60L,
        TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(), daemonFactory);
    executor.allowCoreThreadTimeOut(true);
    parallelTransientExecutor = executor;
    parallelTransientExecutorSize = transientThreadPoolSize;
    return parallelTransientExecutor;
  }

  /**
   * Retires the reusable parallel transient executor, if one has been created.
   */
  private synchronized void shutdownParallelTransientExecutor() {
    if (parallelTransientExecutor != null) {
      parallelTransientExecutor.shutdown();
      parallelTransientExecutor = null;
      parallelTransientExecutorSize = 0;
    }
  }

  /**
   * Runs the legacy temperature-change timestep heuristic. It advances one full step and recommends the following
   * timestep; it does not estimate truncation error, reject, restore or retry a step.
   *
   * <p>
   * Use the explicit-options overload for transactional full-step/two-half-step error control.
   * </p>
   *
   * @param dt the requested timestep in seconds
   * @param id calculation identifier
   * @return suggested following timestep, or dt when the legacy heuristic is disabled
   * @throws IllegalArgumentException if {@code dt} is non-finite or not greater than zero
   */
  public double runTransientAdaptive(double dt, UUID id) {
    validateTransientTimestep(dt);
    if (!adaptiveTimestepEnabled) {
      runTransient(dt, id);
      return dt;
    }

    double currentDt = Math.min(Math.max(dt, minTimestep), maxTimestep);

    // Save state for error estimation: use temperature of first equipment's outlet
    // as reference
    double refTempBefore = 0.0;
    if (!unitOperations.isEmpty()) {
      ProcessEquipmentInterface firstUnit = unitOperations.get(0);
      List<neqsim.process.equipment.stream.StreamInterface> outlets = firstUnit.getOutletStreams();
      if (outlets != null && !outlets.isEmpty() && outlets.get(0) != null && outlets.get(0).getThermoSystem() != null) {
        refTempBefore = outlets.get(0).getThermoSystem().getTemperature();
      }
    }

    // Full step
    runTransient(currentDt, id);

    double refTempFullStep = 0.0;
    if (!unitOperations.isEmpty()) {
      ProcessEquipmentInterface firstUnit = unitOperations.get(0);
      List<neqsim.process.equipment.stream.StreamInterface> outlets = firstUnit.getOutletStreams();
      if (outlets != null && !outlets.isEmpty() && outlets.get(0) != null && outlets.get(0).getThermoSystem() != null) {
        refTempFullStep = outlets.get(0).getThermoSystem().getTemperature();
      }
    }

    // Estimate error from the step (Richardson extrapolation would require two half
    // steps,
    // but that doubles computation. Use a simplified check based on temperature
    // change rate.)
    double tempChange = Math.abs(refTempFullStep - refTempBefore);
    double relError = refTempBefore > 0 ? tempChange / Math.abs(refTempBefore) : tempChange;

    // Adjust timestep using standard adaptive formula: dt_new = dt * (tol /
    // err)^0.5
    if (relError > 0 && relError > adaptiveTimestepTolerance) {
      double factor = Math.sqrt(adaptiveTimestepTolerance / relError);
      currentDt = Math.max(minTimestep, currentDt * Math.max(0.2, factor));
    } else if (relError > 0 && relError < 0.5 * adaptiveTimestepTolerance) {
      double factor = Math.sqrt(adaptiveTimestepTolerance / Math.max(relError, 1e-15));
      currentDt = Math.min(maxTimestep, currentDt * Math.min(2.0, factor));
    }

    setTimeStep(currentDt);
    return currentDt;
  }

  /**
   * Accepts one bounded interval using explicit numerical state and transactional step doubling.
   *
   * <p>
   * The accepted state is two consecutive half steps. Scheduled events execute at interval starts; an event at the
   * accepted endpoint remains pending until the next call. Caller-supplied providers must describe all relevant
   * numerical state of every transaction participant.
   * </p>
   *
   * @param dt requested upper bound on accepted physical time in seconds
   * @param id non-null, new parent physical-interval identity
   * @param options explicit timestep, retry, method-order and numerical-state policy
   * @return accepted interval, error, retry and child-identity evidence
   * @throws IllegalArgumentException if the request or numerical policy is invalid
   * @throws IllegalStateException if coverage, trial execution or bounded acceptance fails
   */
  public synchronized neqsim.process.dynamics.AdaptiveTransientResult runTransientAdaptive(double dt, UUID id,
      neqsim.process.dynamics.AdaptiveTransientOptions options) {
    return AdaptiveTransientStepper.advance(this, dt, id, options);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Units that are bypassed - either locked inactive by the user or auto-bypassed because their inlet flow fell below
   * the configured low-flow threshold (see {@link #setSectionLowFlowThreshold(double)}) - are excluded from the check.
   * A bypassed unit never executes, so its {@code solved()} flag carries no information and would otherwise make an
   * otherwise fully converged area report NOT SOLVED.
   * </p>
   */
  @Override
  public boolean solved() {
    /* */
    if (recycleController.solvedAll()) {
      for (int i = 0; i < unitOperations.size(); i++) {
        ProcessEquipmentInterface unit = unitOperations.get(i);
        if (unit.isLockedInactive() || !unit.isActive()) {
          continue;
        }
        if (logger.isDebugEnabled()) {
          logger.debug("unit " + unit.getName() + " solved: " + unit.solved());
        }
        if (!isUnitSolved(unit)) {
          return false;
        }
      }
    } else {
      return false;
    }
    return true;
  }

  /**
   * Returns the names of active, unsolved Recycle units in execution order.
   *
   * <p>
   * Loops are identified by equipment type, regardless of their name. Disabled loops are excluded consistently with the
   * process solved check.
   * </p>
   *
   * @return immutable list of open recycle names; inactive and locked units are excluded
   */
  public List<String> getOpenRecycles() {
    List<String> names = new ArrayList<String>();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Recycle && !unit.isLockedInactive() && unit.isActive() && !isUnitSolved(unit)) {
        names.add(unit.getName());
      }
    }
    return Collections.unmodifiableList(names);
  }

  /**
   * Builds a human-readable diagnostic report including open recycle names.
   *
   * @return convergence diagnostics
   */
  public String getConvergenceDiagnostics() {
    StringBuilder diagnostics = new StringBuilder();
    diagnostics.append("ProcessSystem Diagnostics:\n");
    diagnostics.append("  Name: ").append(getName()).append("\n");
    diagnostics.append("  Units: ").append(unitOperations.size()).append("\n");
    diagnostics.append("  Recycles solved: ").append(recycleController.solvedAll()).append("\n");
    diagnostics.append("  Open recycles: ").append(getOpenRecycles()).append("\n");

    int unsolvedUnits = 0;
    diagnostics.append("  Unsolved units:\n");
    for (ProcessEquipmentInterface unit : unitOperations) {
      boolean unitSolved = false;
      try {
        unitSolved = unit.solved();
      } catch (Exception ex) {
        diagnostics.append("    - ").append(unit.getName()).append(" (").append(unit.getClass().getSimpleName())
            .append(") threw ").append(ex.getClass().getSimpleName()).append(" while checking solved state: ")
            .append(ex.getMessage()).append("\n");
        unsolvedUnits++;
        continue;
      }
      if (!unitSolved) {
        diagnostics.append("    - ").append(unit.getName()).append(" (").append(unit.getClass().getSimpleName())
            .append(")\n");
        if (unit instanceof DistillationColumn) {
          appendIndentedDiagnostics(diagnostics, ((DistillationColumn) unit).getConvergenceDiagnostics(), "      ");
        }
        unsolvedUnits++;
      }
    }
    if (unsolvedUnits == 0) {
      diagnostics.append("    none\n");
    }
    if (hasRecycles()) {
      diagnostics.append("  Recycle diagnostics:\n");
      appendIndentedDiagnostics(diagnostics, recycleController.getConvergenceDiagnostics(), "    ");
    }
    return diagnostics.toString();
  }

  /**
   * Append a multi-line diagnostic block using a fixed indentation prefix.
   *
   * @param diagnostics destination report builder
   * @param block diagnostic block to append
   * @param indent prefix added before every line of {@code block}
   */
  private void appendIndentedDiagnostics(StringBuilder diagnostics, String block, String indent) {
    String[] lines = block.split("\\R");
    for (String line : lines) {
      diagnostics.append(indent).append(line).append("\n");
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getTime() {
    return time;
  }

  /**
   * Getter for the field <code>time</code>.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getTime(String unit) {
    if (unit.equals("sec")) {
    } else if (unit.equals("hr")) {
      return time / 3600.0;
    } else if (unit.equals("day")) {
      return time / (3600.0 * 24);
    } else if (unit.equals("year")) {
      return time / (3600.0 * 24 * 365);
    }
    return time;
  }

  /**
   * Calculate total system mass across all equipment and streams.
   *
   * @return Total mass in kg
   */
  private double calculateTotalSystemMass() {
    double totalMass = 0.0;
    for (ProcessEquipmentInterface unit : unitOperations) {
      try {
        SystemInterface system = unit.getThermoSystem();
        if (system != null && system.getTotalNumberOfMoles() > 0) {
          totalMass += system.getTotalNumberOfMoles() * system.getMolarMass();
        }
      } catch (Exception e) {
        // Some units may not have a thermo system
      }
    }
    return totalMass;
  }

  /**
   * Enable or disable mass balance tracking during transient simulations.
   *
   * @param enable true to enable tracking
   */
  public void setEnableMassBalanceTracking(boolean enable) {
    this.enableMassBalanceTracking = enable;
    if (enable) {
      previousTotalMass = calculateTotalSystemMass();
    }
  }

  /**
   * Get the current mass balance error percentage.
   *
   * @return Mass balance error in percent
   */
  public double getMassBalanceError() {
    return massBalanceError;
  }

  /**
   * Set the maximum number of iterations within each transient time step.
   *
   * <p>
   * Multiple iterations help converge circular dependencies between equipment. Default is 3. Set to 1 to disable
   * iterative convergence.
   * </p>
   *
   * @param iterations Number of iterations (must be &gt;= 1)
   */
  public void setMaxTransientIterations(int iterations) {
    if (iterations < 1) {
      throw new IllegalArgumentException("Iterations must be >= 1");
    }
    this.maxTransientIterations = iterations;
  }

  /**
   * Get the maximum number of iterations within each transient time step.
   *
   * @return Number of iterations
   */
  public int getMaxTransientIterations() {
    return maxTransientIterations;
  }

  // ============ Advanced Transient Simulation Configuration ============

  /**
   * Sets the integration method for transient simulation.
   *
   * @param method the integration method to use
   */
  public void setIntegrationMethod(IntegrationMethod method) {
    this.integrationMethod = method;
  }

  /**
   * Gets the integration method used for transient simulation.
   *
   * @return the current integration method
   */
  public IntegrationMethod getIntegrationMethod() {
    return integrationMethod;
  }

  /**
   * Returns the pluggable {@link IntegratorStrategy} (defaults to {@link ExplicitEulerIntegrator}). Equipment that opt
   * into the new strategy API should call this getter inside their own {@code runTransient} implementation to advance
   * state.
   *
   * @return the current integrator strategy (never {@code null})
   */
  public IntegratorStrategy getIntegratorStrategy() {
    return integratorStrategy;
  }

  /**
   * Sets the pluggable {@link IntegratorStrategy} used by equipment that opt into the strategy API. Passing
   * {@code null} restores the default {@link ExplicitEulerIntegrator}.
   *
   * @param strategy integrator strategy, or {@code null} for default
   */
  public void setIntegratorStrategy(IntegratorStrategy strategy) {
    this.integratorStrategy = (strategy == null) ? new ExplicitEulerIntegrator() : strategy;
  }

  /**
   * Returns the attached {@link EventScheduler}, or {@code null} if no scheduler has been configured.
   *
   * @return the event scheduler or {@code null}
   */
  public EventScheduler getEventScheduler() {
    return eventScheduler;
  }

  /**
   * Attaches an {@link EventScheduler}. When set, its {@code fireDueEvents(currentTime)} is called at the top of every
   * {@link #runTransient(double, UUID)} step. Pass {@code null} to detach.
   *
   * @param scheduler scheduler instance, or {@code null} to detach
   */
  public void setEventScheduler(EventScheduler scheduler) {
    this.eventScheduler = scheduler;
  }

  /**
   * Audits whether every mutable process element can participate in an identity-preserving transient step transaction.
   *
   * <p>
   * Duplicate registrations of the same Java object are counted once. State identities must be non-empty and unique
   * among the participating objects. Shared {@link RecycleController} orchestration is captured separately and is not
   * included in the process-element or participant counts; each recycle unit must still provide its own state contract.
   * </p>
   *
   * @return immutable quantitative coverage report
   */
  public TransientTransactionCoverage getTransientTransactionCoverage() {
    return getTransientTransactionCoverage(Collections.<String>emptySet());
  }

  /**
   * Audits local transaction coverage while accepting event targets owned by a coordinating multi-area model.
   *
   * @param additionalEventStateIdentities completely covered participant identities owned by sibling process areas
   * @return immutable quantitative local coverage report
   */
  TransientTransactionCoverage getTransientTransactionCoverage(Collection<String> additionalEventStateIdentities) {
    List<ProcessElementInterface> elements = getUniqueTransientElements();
    List<String> blockingIssues = new ArrayList<String>();
    Map<String, ProcessElementInterface> identities = new HashMap<String, ProcessElementInterface>();
    int participantCount = 0;

    for (ProcessElementInterface element : elements) {
      if (!(element instanceof TransientStateParticipant<?>)) {
        blockingIssues.add(
            "process element " + describeTransientElement(element) + " does not implement TransientStateParticipant");
        continue;
      }
      participantCount++;
      TransientStateParticipant<?> participant = (TransientStateParticipant<?>) element;
      String coverageIssue;
      try {
        coverageIssue = normalizeTransientStateIdentity(participant.getTransientStateCoverageIssue());
      } catch (RuntimeException ex) {
        blockingIssues.add("process element " + describeTransientElement(element)
            + " failed to report transient state coverage: " + ex.getMessage());
        continue;
      }
      if (coverageIssue != null) {
        blockingIssues.add("process element " + describeTransientElement(element)
            + " has incomplete transient state coverage: " + coverageIssue);
        continue;
      }
      String stateIdentity;
      try {
        stateIdentity = normalizeTransientStateIdentity(participant.getTransientStateIdentity());
      } catch (RuntimeException ex) {
        blockingIssues.add("process element " + describeTransientElement(element)
            + " failed to provide a transient state identity: " + ex.getMessage());
        continue;
      }
      if (stateIdentity == null) {
        blockingIssues.add(
            "process element " + describeTransientElement(element) + " has a null or empty transient state identity");
        continue;
      }
      ProcessElementInterface previous = identities.put(stateIdentity, element);
      if (previous != null && previous != element) {
        blockingIssues.add("transient state identity '" + stateIdentity + "' is shared by "
            + describeTransientElement(previous) + " and " + describeTransientElement(element));
      }
    }

    for (ControlStructureInterface structure : getControlStructures()) {
      if (!(structure instanceof ProcessElementInterface)) {
        blockingIssues.add("registered control structure " + describeControlStructure(structure)
            + " does not implement ProcessElementInterface and cannot provide a transaction snapshot");
      }
    }

    if (parallelTransientEnabled) {
      blockingIssues.add("parallel transient execution may leave same-level workers running after one worker fails; "
          + "rollback cannot start until worker quiescence is guaranteed");
    }
    if (publishEvents) {
      blockingIssues
          .add("ProcessEventBus publishing is externally visible and has no rejected-step commit/defer contract");
    }
    if (alarmManager != null && !alarmManager.getActionHandlers().isEmpty()) {
      blockingIssues.add("alarm action handlers may produce external side effects and have no rejected-step "
          + "commit/defer contract");
    }
    if (eventScheduler != null) {
      java.util.Set<String> eventStateIdentities = new java.util.HashSet<String>(identities.keySet());
      eventStateIdentities.addAll(additionalEventStateIdentities);
      addEventTransactionCoverageIssues(blockingIssues, eventScheduler.getPendingEvents(), eventStateIdentities,
          "pending event");
    }
    return new TransientTransactionCoverage(elements.size(), participantCount, blockingIssues);
  }

  /**
   * Adds deterministic blockers for scheduler actions that cannot be covered by participant snapshots.
   *
   * @param blockingIssues destination for coverage diagnostics
   * @param events events to validate
   * @param participantStateIdentities covered participants keyed by stable state identity
   * @param eventKind diagnostic description such as {@code pending event}
   */
  private static void addEventTransactionCoverageIssues(List<String> blockingIssues,
      List<EventScheduler.ScheduledEvent> events, java.util.Set<String> participantStateIdentities, String eventKind) {
    for (EventScheduler.ScheduledEvent event : events) {
      String eventDescription = eventKind + " '" + event.getLabel() + "' at t=" + event.getTime() + " s";
      if (!event.hasDeclaredTransientStateScope()) {
        blockingIssues.add(eventDescription
            + " uses an unscoped Runnable; use scheduleTransactionalEvent and declare every mutated participant");
        continue;
      }
      for (String stateIdentity : event.getTransientStateIdentities()) {
        if (!participantStateIdentities.contains(stateIdentity)) {
          blockingIssues.add(eventDescription + " declares transient state identity '" + stateIdentity
              + "' that is not a completely covered participant in this process system");
        }
      }
    }
  }

  /**
   * Captures an identity-preserving rollback point for one physical transient step.
   *
   * <p>
   * The method completes coverage validation and captures every participant before returning. It therefore fails before
   * trial mutation when coverage is incomplete or snapshot capture fails. Only one transaction may be open for a
   * process system at a time.
   * </p>
   *
   * @return open single-use transaction
   * @throws IllegalStateException if coverage is incomplete, a snapshot is invalid, or another transaction is open
   */
  public synchronized TransientStepTransaction beginTransientStepTransaction() {
    return beginTransientStepTransaction(Collections.<String>emptySet());
  }

  /**
   * Captures a rollback point with model-level event targets included in scheduler coverage.
   *
   * @param additionalEventStateIdentities completely covered participant identities owned by sibling process areas
   * @return open single-use transaction
   */
  synchronized TransientStepTransaction beginTransientStepTransaction(
      Collection<String> additionalEventStateIdentities) {
    if (activeTransientStepTransaction != null && activeTransientStepTransaction.isOpen()) {
      throw new IllegalStateException(
          "A transient step transaction is already open for process system '" + getName() + "'");
    }

    TransientTransactionCoverage coverage = getTransientTransactionCoverage(additionalEventStateIdentities);
    coverage.assertComplete();
    List<ProcessElementInterface> elements = getUniqueTransientElements();
    List<TransientParticipantCheckpoint> participantCheckpoints = new ArrayList<TransientParticipantCheckpoint>(
        elements.size());
    for (ProcessElementInterface element : elements) {
      TransientStateParticipant<?> participant = (TransientStateParticipant<?>) element;
      Serializable snapshot = captureParticipantSnapshot(participant);
      String stateIdentity = normalizeTransientStateIdentity(participant.getTransientStateIdentity());
      if (stateIdentity == null) {
        throw new IllegalStateException(
            "Transient state identity changed to null or empty while capturing " + describeTransientElement(element));
      }
      participantCheckpoints.add(new TransientParticipantCheckpoint(participant, stateIdentity, snapshot));
    }

    RecycleController capturedRecycleController = recycleController;
    RecycleController.Snapshot recycleControllerSnapshot = capturedRecycleController == null ? null
        : capturedRecycleController.captureTransientState();
    ProcessSystemStepTransaction transaction = new ProcessSystemStepTransaction(elements, participantCheckpoints,
        capturedRecycleController, recycleControllerSnapshot, eventScheduler,
        eventScheduler == null ? null : eventScheduler.snapshot(), new ArrayList<>(alarmManager.getHistory()),
        additionalEventStateIdentities);
    activeTransientStepTransaction = transaction;
    return transaction;
  }

  /**
   * Advances one transient step and commits it only if the complete step succeeds.
   *
   * <p>
   * Any runtime exception or error from event, equipment, controller, measurement, or alarm execution closes the
   * transaction and restores all captured state in place. This method is intentionally separate from legacy
   * {@link #runTransient(double, UUID)} so existing simulations are not silently rejected while built-in equipment
   * families adopt the participant contract.
   * </p>
   *
   * @param dt timestep in seconds
   * @param id physical-step calculation identifier
   * @throws IllegalStateException if transaction coverage is incomplete
   */
  public void runTransientTransactional(double dt, UUID id) {
    try (TransientStepTransaction transaction = beginTransientStepTransaction()) {
      runTransient(dt, id);
      transaction.commit();
    }
  }

  /**
   * Returns unique registered process elements in deterministic registration order.
   *
   * @return identity-de-duplicated process elements
   */
  List<ProcessElementInterface> getUniqueTransientElements() {
    List<ProcessElementInterface> unique = new ArrayList<ProcessElementInterface>();
    java.util.Set<ProcessElementInterface> seen = Collections
        .newSetFromMap(new IdentityHashMap<ProcessElementInterface, Boolean>());
    for (ProcessElementInterface element : getAllElements()) {
      if (element == null) {
        throw new IllegalStateException("Process system '" + getName() + "' contains a null process element");
      }
      if (seen.add(element)) {
        unique.add(element);
      }
    }
    for (ProcessEquipmentInterface unit : unitOperations) {
      Collection<ControllerDeviceInterface> attachedControllers = unit.getControllers();
      if (attachedControllers == null) {
        throw new IllegalStateException(
            "Process equipment " + describeTransientElement(unit) + " returned a null controller collection");
      }
      for (ControllerDeviceInterface controller : attachedControllers) {
        if (controller == null) {
          throw new IllegalStateException(
              "Process equipment " + describeTransientElement(unit) + " contains a null attached controller");
        }
        if (seen.add(controller)) {
          unique.add(controller);
        }
      }
    }
    for (ControlStructureInterface structure : getControlStructures()) {
      Collection<ProcessElementInterface> dependencies = structure.getManagedProcessElements();
      if (dependencies == null) {
        throw new IllegalStateException(
            "Control structure " + describeControlStructure(structure) + " returned a null dependency collection");
      }
      for (ProcessElementInterface dependency : dependencies) {
        if (dependency == null) {
          throw new IllegalStateException(
              "Control structure " + describeControlStructure(structure) + " contains a null managed dependency");
        }
        if (seen.add(dependency)) {
          unique.add(dependency);
        }
      }
    }
    return unique;
  }

  /**
   * Returns every locally complete participant identity for multi-area event-scope validation.
   *
   * @return deterministic set of complete local participant identities
   */
  java.util.Set<String> getCompleteTransientStateIdentities() {
    java.util.Set<String> identities = new java.util.LinkedHashSet<String>();
    for (ProcessElementInterface element : getUniqueTransientElements()) {
      if (element instanceof TransientStateParticipant<?>) {
        TransientStateParticipant<?> participant = (TransientStateParticipant<?>) element;
        try {
          String coverageIssue = normalizeTransientStateIdentity(participant.getTransientStateCoverageIssue());
          String identity = normalizeTransientStateIdentity(participant.getTransientStateIdentity());
          if (coverageIssue == null && identity != null) {
            identities.add(identity);
          }
        } catch (RuntimeException ex) {
          // The area coverage audit below owns the deterministic diagnostic for this participant.
        }
      }
    }
    return identities;
  }

  /**
   * Returns a deterministic diagnostic label for a process element.
   *
   * @param element process element
   * @return diagnostic label
   */
  private static String describeTransientElement(ProcessElementInterface element) {
    String name = element.getName();
    return "'" + (name == null ? "" : name) + "' (" + element.getClass().getName() + ")";
  }

  /**
   * Returns a deterministic diagnostic label for a control structure without requiring process-element metadata.
   *
   * @param structure registered control structure
   * @return diagnostic label
   */
  private static String describeControlStructure(ControlStructureInterface structure) {
    if (structure == null) {
      return "<null>";
    }
    if (structure instanceof ProcessElementInterface) {
      return describeTransientElement((ProcessElementInterface) structure);
    }
    return "(" + structure.getClass().getName() + ")";
  }

  /**
   * Normalizes a state identity without manufacturing a fallback identity.
   *
   * @param identity participant-provided identity
   * @return trimmed identity, or {@code null} when absent
   */
  private static String normalizeTransientStateIdentity(String identity) {
    if (identity == null || identity.trim().isEmpty()) {
      return null;
    }
    return identity.trim();
  }

  /**
   * Captures a typed participant snapshot through a wildcard-safe helper.
   *
   * @param participant state participant
   * @return non-null serializable snapshot
   */
  private static <S extends Serializable> Serializable captureParticipantSnapshot(
      TransientStateParticipant<S> participant) {
    S snapshot = participant.captureTransientState();
    if (snapshot == null) {
      throw new IllegalStateException(
          "Transient state participant '" + participant.getTransientStateIdentity() + "' returned a null snapshot");
    }
    return snapshot;
  }

  /**
   * Restores a typed participant snapshot through one checked cast boundary.
   *
   * @param participant participant to restore
   * @param snapshot captured snapshot
   * @param <S> participant snapshot type
   */
  @SuppressWarnings("unchecked")
  private static <S extends Serializable> void restoreParticipantSnapshot(TransientStateParticipant<S> participant,
      Serializable snapshot) {
    participant.restoreTransientState((S) snapshot);
  }

  /** Captured state for one participant, keyed by object identity. */
  private static final class TransientParticipantCheckpoint {
    private final TransientStateParticipant<?> participant;
    private final String stateIdentity;
    private final Serializable snapshot;

    private TransientParticipantCheckpoint(TransientStateParticipant<?> participant, String stateIdentity,
        Serializable snapshot) {
      this.participant = participant;
      this.stateIdentity = stateIdentity;
      this.snapshot = snapshot;
    }
  }

  /** Process-system transaction implementation. */
  private final class ProcessSystemStepTransaction implements TransientStepTransaction {
    private final List<ProcessElementInterface> elementIdentities;
    private final List<TransientParticipantCheckpoint> participantCheckpoints;
    private final double capturedTime = time;
    private final double capturedTimeStep = timeStep;
    private final int capturedTimeStepNumber = timeStepNumber;
    private final UUID capturedCalculationIdentifier = getCalculationIdentifier();
    private final MeasurementHistory capturedMeasurementHistory = measurementHistory;
    private final Boolean capturedRecordMeasurementHistory = recordMeasurementHistory;
    private final double capturedPreviousTotalMass = previousTotalMass;
    private final double capturedMassBalanceError = massBalanceError;
    private final ProcessSystem capturedInitialStateSnapshot = initialStateSnapshot;
    private final InPlaceInitialState capturedInPlaceInitialState = inPlaceInitialState;
    private final RecycleController capturedRecycleController;
    private final RecycleController.Snapshot capturedRecycleControllerSnapshot;
    private final EventScheduler capturedEventScheduler;
    private final EventScheduler.Snapshot capturedEventSchedulerSnapshot;
    private final List<neqsim.process.alarm.AlarmEvent> capturedAlarmHistory;
    private final java.util.Set<String> allowedEventStateIdentities;
    private Status status = Status.OPEN;

    private ProcessSystemStepTransaction(List<ProcessElementInterface> elementIdentities,
        List<TransientParticipantCheckpoint> participantCheckpoints, RecycleController capturedRecycleController,
        RecycleController.Snapshot capturedRecycleControllerSnapshot, EventScheduler capturedEventScheduler,
        EventScheduler.Snapshot capturedEventSchedulerSnapshot,
        List<neqsim.process.alarm.AlarmEvent> capturedAlarmHistory, Collection<String> additionalEventStateIdentities) {
      this.elementIdentities = new ArrayList<ProcessElementInterface>(elementIdentities);
      this.participantCheckpoints = new ArrayList<TransientParticipantCheckpoint>(participantCheckpoints);
      this.capturedRecycleController = capturedRecycleController;
      this.capturedRecycleControllerSnapshot = capturedRecycleControllerSnapshot;
      this.capturedEventScheduler = capturedEventScheduler;
      this.capturedEventSchedulerSnapshot = capturedEventSchedulerSnapshot;
      this.capturedAlarmHistory = new ArrayList<neqsim.process.alarm.AlarmEvent>(capturedAlarmHistory);
      this.allowedEventStateIdentities = new java.util.HashSet<String>(additionalEventStateIdentities);
      for (TransientParticipantCheckpoint checkpoint : participantCheckpoints) {
        this.allowedEventStateIdentities.add(checkpoint.stateIdentity);
      }
      capturedMeasurementHistory.beginCheckpoint();
    }

    /** {@inheritDoc} */
    @Override
    public void prepareCommit() {
      synchronized (ProcessSystem.this) {
        requireOpen("prepare commit");
        RuntimeException validationFailure = validateIdentityContract();
        if (validationFailure != null) {
          throw validationFailure;
        }
      }
    }

    /** {@inheritDoc} */
    @Override
    public void commit() {
      synchronized (ProcessSystem.this) {
        try {
          prepareCommit();
        } catch (RuntimeException validationFailure) {
          try {
            rollback();
          } catch (RuntimeException rollbackFailure) {
            validationFailure.addSuppressed(rollbackFailure);
          }
          throw validationFailure;
        }
        capturedMeasurementHistory.commitCheckpoint();
        status = Status.COMMITTED;
        activeTransientStepTransaction = null;
      }
    }

    /** {@inheritDoc} */
    @Override
    public void rollback() {
      synchronized (ProcessSystem.this) {
        if (status == Status.ROLLED_BACK) {
          return;
        }
        requireOpen("rollback");
        RuntimeException failure = validateIdentityContract();

        for (int i = participantCheckpoints.size() - 1; i >= 0; i--) {
          TransientParticipantCheckpoint checkpoint = participantCheckpoints.get(i);
          try {
            restoreCapturedParticipant(checkpoint);
          } catch (RuntimeException ex) {
            failure = accumulateTransactionFailure(failure,
                "Failed to restore transient state participant '" + checkpoint.stateIdentity + "'", ex);
          }
        }

        try {
          if (recycleController != capturedRecycleController) {
            failure = accumulateTransactionFailure(failure,
                "RecycleController identity changed during transient transaction",
                new IllegalStateException("Expected the captured RecycleController instance"));
            recycleController = capturedRecycleController;
          }
          if (capturedRecycleController != null) {
            capturedRecycleController.restoreTransientState(capturedRecycleControllerSnapshot);
          }
        } catch (RuntimeException ex) {
          failure = accumulateTransactionFailure(failure, "Failed to restore RecycleController state", ex);
        }

        try {
          time = capturedTime;
          timeStep = capturedTimeStep;
          timeStepNumber = capturedTimeStepNumber;
          setCalculationIdentifier(capturedCalculationIdentifier);
          capturedMeasurementHistory.rollbackCheckpoint();
          measurementHistory = capturedMeasurementHistory;
          recordMeasurementHistory = capturedRecordMeasurementHistory;
          previousTotalMass = capturedPreviousTotalMass;
          massBalanceError = capturedMassBalanceError;
          initialStateSnapshot = capturedInitialStateSnapshot;
          inPlaceInitialState = capturedInPlaceInitialState;
          eventScheduler = capturedEventScheduler;
          if (capturedEventScheduler != null) {
            capturedEventScheduler.restore(capturedEventSchedulerSnapshot);
          }
          alarmManager.restoreHistory(capturedAlarmHistory);
        } catch (RuntimeException ex) {
          failure = accumulateTransactionFailure(failure, "Failed to restore ProcessSystem orchestration state", ex);
        } finally {
          status = Status.ROLLED_BACK;
          activeTransientStepTransaction = null;
        }

        if (failure != null) {
          throw failure;
        }
      }
    }

    /** {@inheritDoc} */
    @Override
    public Status getStatus() {
      return status;
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
      if (isOpen()) {
        rollback();
      }
    }

    /**
     * Restores one captured participant.
     *
     * @param checkpoint participant snapshot
     */
    private void restoreCapturedParticipant(TransientParticipantCheckpoint checkpoint) {
      restoreParticipantSnapshot(checkpoint.participant, checkpoint.snapshot);
    }

    /**
     * Validates object, registration-order, and stable-state identities.
     *
     * @return failure diagnostic, or {@code null}
     */
    private RuntimeException validateIdentityContract() {
      List<ProcessElementInterface> currentElements;
      try {
        currentElements = getUniqueTransientElements();
      } catch (RuntimeException ex) {
        return new IllegalStateException("Could not inspect process elements while finalizing transient transaction",
            ex);
      }
      if (currentElements.size() != elementIdentities.size()) {
        return new IllegalStateException("Process structure changed during transient transaction: captured "
            + elementIdentities.size() + " unique elements but found " + currentElements.size());
      }
      for (int i = 0; i < elementIdentities.size(); i++) {
        if (currentElements.get(i) != elementIdentities.get(i)) {
          return new IllegalStateException(
              "Process element identity or registration order changed during transient transaction at index " + i);
        }
      }
      for (TransientParticipantCheckpoint checkpoint : participantCheckpoints) {
        String currentIdentity = normalizeTransientStateIdentity(checkpoint.participant.getTransientStateIdentity());
        if (!checkpoint.stateIdentity.equals(currentIdentity)) {
          return new IllegalStateException("Transient state identity changed during transaction from '"
              + checkpoint.stateIdentity + "' to '" + currentIdentity + "'");
        }
      }
      if (recycleController != capturedRecycleController) {
        return new IllegalStateException("RecycleController identity changed during transient transaction");
      }
      if (eventScheduler != capturedEventScheduler) {
        return new IllegalStateException("EventScheduler identity changed during transient transaction");
      }
      if (capturedEventScheduler != null) {
        List<String> eventCoverageIssues = new ArrayList<String>();
        addEventTransactionCoverageIssues(eventCoverageIssues, capturedEventScheduler.getPendingEvents(),
            allowedEventStateIdentities, "pending event");
        List<EventScheduler.ScheduledEvent> firedEvents = capturedEventScheduler.getFiredEvents();
        int capturedFiredEventCount = capturedEventSchedulerSnapshot.getFiredEventCount();
        if (firedEvents.size() < capturedFiredEventCount) {
          eventCoverageIssues.add("event scheduler fired-event history shrank during transient transaction");
        } else if (firedEvents.size() > capturedFiredEventCount) {
          addEventTransactionCoverageIssues(eventCoverageIssues,
              firedEvents.subList(capturedFiredEventCount, firedEvents.size()), allowedEventStateIdentities,
              "event fired during transaction");
        }
        if (!eventCoverageIssues.isEmpty()) {
          return new IllegalStateException(
              "EventScheduler transaction coverage became incomplete: " + eventCoverageIssues);
        }
      }
      return null;
    }

    /**
     * Enforces single-use transaction semantics.
     *
     * @param operation requested lifecycle operation
     */
    private void requireOpen(String operation) {
      if (status != Status.OPEN) {
        throw new IllegalStateException("Cannot " + operation + " transient transaction in state " + status);
      }
    }
  }

  /**
   * Accumulates rollback failures while allowing later participants and orchestration state to restore.
   *
   * @param existing first failure, or {@code null}
   * @param message diagnostic context
   * @param cause new failure
   * @return first failure with later failures suppressed
   */
  private static RuntimeException accumulateTransactionFailure(RuntimeException existing, String message,
      RuntimeException cause) {
    RuntimeException wrapped = new IllegalStateException(message, cause);
    if (existing == null) {
      return wrapped;
    }
    existing.addSuppressed(wrapped);
    return existing;
  }

  /**
   * Enables or disables the legacy two-argument adaptive method's temperature-change heuristic. The explicit-options
   * overload controls its own step-doubling policy independently of this flag.
   *
   * @param enabled true to enable adaptive timestep
   */
  public void setAdaptiveTimestepEnabled(boolean enabled) {
    this.adaptiveTimestepEnabled = enabled;
  }

  /**
   * Returns whether the legacy temperature-change timestep heuristic is enabled.
   *
   * @return true if adaptive timestep is enabled
   */
  public boolean isAdaptiveTimestepEnabled() {
    return adaptiveTimestepEnabled;
  }

  /**
   * Sets the minimum timestep for the legacy temperature-change heuristic.
   *
   * @param minDt minimum timestep in seconds
   */
  public void setMinTimestep(double minDt) {
    this.minTimestep = Math.max(1e-6, minDt);
  }

  /**
   * Gets the minimum timestep for the legacy temperature-change heuristic.
   *
   * @return minimum timestep in seconds
   */
  public double getMinTimestep() {
    return minTimestep;
  }

  /**
   * Sets the maximum timestep for the legacy temperature-change heuristic.
   *
   * @param maxDt maximum timestep in seconds
   */
  public void setMaxTimestep(double maxDt) {
    this.maxTimestep = maxDt;
  }

  /**
   * Gets the maximum timestep for the legacy temperature-change heuristic.
   *
   * @return maximum timestep in seconds
   */
  public double getMaxTimestep() {
    return maxTimestep;
  }

  /**
   * Sets the relative temperature-change threshold for the legacy timestep heuristic.
   *
   * @param tol relative tolerance (e.g. 0.01 for 1%)
   */
  public void setAdaptiveTimestepTolerance(double tol) {
    this.adaptiveTimestepTolerance = Math.max(1e-10, tol);
  }

  /**
   * Gets the relative temperature-change threshold for the legacy timestep heuristic.
   *
   * @return relative tolerance
   */
  public double getAdaptiveTimestepTolerance() {
    return adaptiveTimestepTolerance;
  }

  /**
   * Enables or disables multi-threaded equipment execution during transient steps. Stream dependencies are respected
   * through process-graph level barriers, while independent groups in the same level may execute concurrently. Recycle
   * and other iterative transient couplings still require separate convergence semantics. Disabling the feature retires
   * any reusable transient worker pool owned by this process system.
   *
   * @param enabled true to enable parallel execution
   */
  public synchronized void setParallelTransientEnabled(boolean enabled) {
    this.parallelTransientEnabled = enabled;
    if (!enabled) {
      shutdownParallelTransientExecutor();
    }
  }

  /**
   * Returns whether parallel transient execution is enabled.
   *
   * @return true if parallel transient is active
   */
  public boolean isParallelTransientEnabled() {
    return parallelTransientEnabled;
  }

  /**
   * Sets the thread pool size for parallel transient execution. Changing the size retires the existing reusable worker
   * pool; a replacement is created lazily on the next parallel transient step.
   *
   * @param poolSize number of threads
   */
  public synchronized void setTransientThreadPoolSize(int poolSize) {
    int normalizedPoolSize = Math.max(1, poolSize);
    if (normalizedPoolSize != transientThreadPoolSize) {
      transientThreadPoolSize = normalizedPoolSize;
      shutdownParallelTransientExecutor();
    }
  }

  /**
   * Gets the thread pool size for parallel transient execution.
   *
   * @return number of threads
   */
  public int getTransientThreadPoolSize() {
    return transientThreadPoolSize;
  }

  /**
   * size.
   *
   * @return a int
   */
  public int size() {
    return unitOperations.size();
  }

  /**
   * view.
   */
  public void view() {
    this.displayResult();
  }

  /**
   * displayResult.
   */
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    try {
      thisThread.join();
    } catch (Exception ex) {
      logger.error("Thread did not finish", ex);
    }
    for (int i = 0; i < unitOperations.size(); i++) {
      unitOperations.get(i).displayResult();
    }

    /*
     * JFrame frame = new JFrame(); frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE); frame.setLayout(new
     * GridLayout(1, 0, 5, 5)); JTextArea area1 = new JTextArea(10, 10); JTable Jtab = new JTable(reportResults(),
     * reportResults()[0]); frame.add(area1); frame.pack(); frame.setLocationRelativeTo(null); frame.setVisible(true);
     */
  }

  /**
   * reportMeasuredValues.
   */
  public void reportMeasuredValues() {
    try {
      thisThread.join();
    } catch (Exception ex) {
      logger.error("Thread did not finish", ex);
    }
    for (int i = 0; i < measurementDevices.size(); i++) {
      System.out.println("Measurements Device Name: " + measurementDevices.get(i).getName());
      System.out.println(
          "Value: " + measurementDevices.get(i).getMeasuredValue() + " " + measurementDevices.get(i).getUnit());
    }
  }

  /**
   * save.
   *
   * @param filePath a {@link java.lang.String} object
   */
  public void save(String filePath) {
    try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(filePath, false))) {
      out.writeObject(this);
      logger.info("process file saved to:  " + filePath);
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }

  /**
   * open.
   *
   * @param filePath a {@link java.lang.String} object
   * @return a {@link neqsim.process.processmodel.ProcessSystem} object
   */
  public static ProcessSystem open(String filePath) {
    try (ObjectInputStream objectinputstream = new ObjectInputStream(new FileInputStream(filePath))) {
      return (ProcessSystem) objectinputstream.readObject();
      // logger.info("process file open ok: " + filePath);
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    return null;
  }

  /**
   * reportResults.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[][] reportResults() {
    String[][] text = new String[200][];

    int numb = 0;
    for (int i = 0; i < unitOperations.size(); i++) {
      for (int k = 0; k < unitOperations.get(i).reportResults().length; k++) {
        text[numb++] = unitOperations.get(i).reportResults()[k];
      }
    }
    return text;
  }

  /**
   * Returns a consolidated formatted stream summary table showing key properties for all streams in this process
   * system. Similar to the Workbook/Stream Summary in commercial process simulators.
   *
   * <p>
   * The table includes: stream name, temperature (C), pressure (bara), total molar flow (kmole/hr), mass flow (kg/hr),
   * vapor fraction, molar mass (kg/kmol), and mole fraction of each component.
   * </p>
   *
   * @return formatted string table of all stream properties
   */
  public String getStreamSummaryTable() {
    List<StreamInterface> streams = getAllStreams();
    if (streams.isEmpty()) {
      return "No streams found in process system.\n";
    }

    // Collect component names from the first stream
    SystemInterface firstFluid = streams.get(0).getFluid();
    int numComponents = firstFluid.getNumberOfComponents();
    List<String> componentNames = new ArrayList<>();
    for (int i = 0; i < numComponents; i++) {
      componentNames.add(firstFluid.getPhase(0).getComponent(i).getComponentName());
    }

    // Define rows
    List<String> rowLabels = new ArrayList<>();
    rowLabels.add("Temperature [C]");
    rowLabels.add("Pressure [bara]");
    rowLabels.add("Total Flow [kg/hr]");
    rowLabels.add("Total Flow [kmole/hr]");
    rowLabels.add("Vapor Fraction [mole]");
    rowLabels.add("Molar Mass [kg/kmol]");
    rowLabels.add("--- Mole Fractions ---");
    for (String compName : componentNames) {
      rowLabels.add(compName);
    }

    // Determine column width
    int labelWidth = 0;
    for (String label : rowLabels) {
      labelWidth = Math.max(labelWidth, label.length());
    }
    labelWidth = Math.max(labelWidth, 22);
    int colWidth = 0;
    for (StreamInterface stream : streams) {
      colWidth = Math.max(colWidth, stream.getName().length());
    }
    colWidth = Math.max(colWidth, 14);

    StringBuilder sb = new StringBuilder();

    // Header row
    sb.append(String.format("%-" + labelWidth + "s", ""));
    for (StreamInterface stream : streams) {
      sb.append(String.format("  %" + colWidth + "s", stream.getName()));
    }
    sb.append("\n");

    // Separator line
    int totalWidth = labelWidth + streams.size() * (colWidth + 2);
    for (int i = 0; i < totalWidth; i++) {
      sb.append("-");
    }
    sb.append("\n");

    // Data rows
    for (int row = 0; row < rowLabels.size(); row++) {
      String label = rowLabels.get(row);
      sb.append(String.format("%-" + labelWidth + "s", label));

      if (label.startsWith("---")) {
        // Section header - no data
        sb.append("\n");
        continue;
      }

      for (StreamInterface stream : streams) {
        SystemInterface fluid = stream.getFluid();
        String value;

        if (row == 0) {
          // Temperature in C
          value = String.format("%.2f", fluid.getTemperature("C"));
        } else if (row == 1) {
          // Pressure in bara
          value = String.format("%.4f", fluid.getPressure("bara"));
        } else if (row == 2) {
          // Mass flow kg/hr
          value = String.format("%.2f", stream.getFlowRate("kg/hr"));
        } else if (row == 3) {
          // Molar flow kmole/hr
          value = String.format("%.4f", fluid.getTotalNumberOfMoles() * 3600.0);
        } else if (row == 4) {
          // Vapor fraction
          if (fluid.getNumberOfPhases() > 1) {
            value = String.format("%.6f", fluid.getBeta());
          } else {
            if (fluid.getPhase(0).getType() == neqsim.thermo.phase.PhaseType.GAS) {
              value = "1.000000";
            } else {
              value = "0.000000";
            }
          }
        } else if (row == 5) {
          // Molar mass kg/kmol
          value = String.format("%.4f", fluid.getMolarMass() * 1000.0);
        } else {
          // Component mole fractions (row >= 7, component index = row - 7)
          int compIdx = row - 7;
          if (compIdx >= 0 && compIdx < fluid.getPhase(0).getNumberOfComponents()) {
            value = String.format("%.6f", fluid.getPhase(0).getComponent(compIdx).getz());
          } else {
            value = "---";
          }
        }

        sb.append(String.format("  %" + colWidth + "s", value));
      }
      sb.append("\n");
    }

    return sb.toString();
  }

  /**
   * Returns a consolidated stream summary as a JSON string. Each stream is a key in the JSON object containing
   * temperature, pressure, flow rates, vapor fraction, molar mass, and composition.
   *
   * @return JSON string with stream summary data
   */
  public String getStreamSummaryJson() {
    List<StreamInterface> streams = getAllStreams();
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();

    for (StreamInterface stream : streams) {
      SystemInterface fluid = stream.getFluid();
      com.google.gson.JsonObject streamObj = new com.google.gson.JsonObject();

      streamObj.addProperty("temperature_C", fluid.getTemperature("C"));
      streamObj.addProperty("pressure_bara", fluid.getPressure("bara"));
      streamObj.addProperty("massFlow_kg_hr", stream.getFlowRate("kg/hr"));
      streamObj.addProperty("molarFlow_kmole_hr", fluid.getFlowRate("kmole/hr"));

      if (fluid.getNumberOfPhases() > 1) {
        streamObj.addProperty("vaporFraction", fluid.getBeta());
      } else {
        if (fluid.getPhase(0).getType() == neqsim.thermo.phase.PhaseType.GAS) {
          streamObj.addProperty("vaporFraction", 1.0);
        } else {
          streamObj.addProperty("vaporFraction", 0.0);
        }
      }

      streamObj.addProperty("molarMass_kg_kmol", fluid.getMolarMass() * 1000.0);

      // Composition
      com.google.gson.JsonObject compObj = new com.google.gson.JsonObject();
      for (int i = 0; i < fluid.getPhase(0).getNumberOfComponents(); i++) {
        compObj.addProperty(fluid.getPhase(0).getComponent(i).getComponentName(),
            fluid.getPhase(0).getComponent(i).getz());
      }
      streamObj.add("composition_mole", compObj);

      root.add(stream.getName(), streamObj);
    }

    return new com.google.gson.GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create()
        .toJson(root);
  }

  /**
   * Returns a list of all streams in this process system. Collects all inlet and outlet streams from all equipment,
   * removing duplicates.
   *
   * @return list of unique streams in the process
   */
  public List<StreamInterface> getAllStreams() {
    java.util.LinkedHashSet<StreamInterface> streamSet = new java.util.LinkedHashSet<>();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof StreamInterface) {
        streamSet.add((StreamInterface) unit);
      }
    }
    return new ArrayList<>(streamSet);
  }

  /**
   * printLogFile.
   *
   * @param filename a {@link java.lang.String} object
   */
  public void printLogFile(String filename) {
    neqsim.datapresentation.filehandling.TextFile tempFile = new neqsim.datapresentation.filehandling.TextFile();
    tempFile.setOutputFileName(filename);
    tempFile.setValues(measurementHistory.toArray());
    tempFile.createFile();
  }

  /**
   * Clears all stored transient measurement history entries and resets the time step counter.
   */
  public void clearHistory() {
    measurementHistory.clear();
    timeStepNumber = 0;
    alarmManager.clearHistory();
  }

  /**
   * Returns the number of stored transient measurement entries.
   *
   * @return number of stored history entries
   */
  public int getHistorySize() {
    return measurementHistory.size();
  }

  /**
   * Returns the alarm manager responsible for coordinating alarm evaluation.
   *
   * @return alarm manager
   */
  public ProcessAlarmManager getAlarmManager() {
    return alarmManager;
  }

  /**
   * Returns a snapshot of the transient measurement history.
   *
   * @return the measurement history as a two-dimensional array
   */
  public String[][] getHistorySnapshot() {
    return measurementHistory.toArray();
  }

  /**
   * Enables or disables appending measurement-history rows during transient execution. Measurement devices and alarms
   * continue to be evaluated when recording is disabled. Recording is enabled by default for compatibility. Disabling
   * it avoids row allocation and retained history growth in long-running simulations that use an external historian or
   * do not consume {@link #getHistorySnapshot()}.
   *
   * @param enabled {@code true} to append a row after each transient step
   */
  public void setMeasurementHistoryRecordingEnabled(boolean enabled) {
    recordMeasurementHistory = Boolean.valueOf(enabled);
  }

  /**
   * Returns whether transient steps append rows to the measurement history.
   *
   * @return {@code true} when measurement history recording is enabled
   */
  public boolean isMeasurementHistoryRecordingEnabled() {
    return recordMeasurementHistory == null || recordMeasurementHistory.booleanValue();
  }

  /**
   * Sets the maximum number of entries retained in the measurement history. A value less than or equal to zero disables
   * truncation (unbounded history).
   *
   * @param maxEntries maximum number of entries to keep, or non-positive for unlimited
   */
  public void setHistoryCapacity(int maxEntries) {
    measurementHistory.setMaxSize(maxEntries);
  }

  /**
   * Returns the configured history capacity. A value less than or equal to zero means the history grows without bounds.
   *
   * @return configured maximum number of history entries or non-positive for unlimited
   */
  public int getHistoryCapacity() {
    return measurementHistory.getMaxSize();
  }

  /**
   * Controls automatic capture of the initial state for {@link #reset()}. Enabled by default. Disable before stepping a
   * process with non-serializable units, such as Python proxies, when the caller owns initialization. This policy does
   * not discard an existing snapshot, change explicit {@link #storeInitialState()} calls or relax the requirements for
   * transactional stepping. Re-enabling capture without a stored snapshot makes the next transient step store its
   * starting state.
   *
   * @param enabled whether to capture a missing reset snapshot before transient integration
   */
  public void setAutomaticInitialStateSnapshotEnabled(boolean enabled) {
    automaticInitialStateSnapshotDisabled = !enabled;
  }

  /**
   * Reports the automatic reset snapshot policy, independent of whether a snapshot already exists.
   *
   * @return true if a missing initial state is captured before transient integration
   */
  public boolean isAutomaticInitialStateSnapshotEnabled() {
    return !automaticInitialStateSnapshotDisabled;
  }

  /**
   * Stores a snapshot of the current process system state that can later be restored with {@link #reset()}.
   */
  public void storeInitialState() {
    captureInitialState(true);
  }

  /**
   * Restores the process system to the stored initial state. By default the first transient step stores this state.
   * With automatic capture disabled, use {@link #storeInitialState()} explicitly on a serializable process.
   *
   * @throws IllegalStateException if no initial state has been stored
   */
  public void reset() {
    if (initialStateSnapshot == null) {
      throw new IllegalStateException("Initial state has not been stored. Call storeInitialState() before reset().");
    }
    ProcessSystem restored = initialStateSnapshot.copy();
    InPlaceInitialState inPlace = inPlaceInitialState;
    if (inPlace != null && inPlace.matches(this)) {
      try {
        applyStateKeepingElements(restored);
        inPlace.restore(this);
        return;
      } catch (RuntimeException ex) {
        logger.warn("In-place reset of process system '" + getName()
            + "' failed; replacing equipment with copies of the initial state. References to equipment, controllers"
            + " and measurement devices obtained before reset() must be fetched again.", ex);
      }
    } else {
      logger.info("Process system '" + getName() + "' could not be reset in place (the structure changed or some"
          + " element does not support transient checkpoints). Equipment, controllers and measurement devices were"
          + " replaced by copies; fetch them again with getUnit(...) after reset().");
    }
    applyState(restored);
    inPlaceInitialState = InPlaceInitialState.capture(this);
  }

  /**
   * Applies the process-level state of {@code source} (time, settings, history) while keeping the current equipment,
   * measurement-device and recycle-controller objects, whose state is restored separately in place.
   *
   * @param source copy of the stored initial state
   */
  private void applyStateKeepingElements(ProcessSystem source) {
    List<ProcessEquipmentInterface> keptUnits = unitOperations;
    List<MeasurementDeviceInterface> keptDevices = measurementDevices;
    List<ControllerDeviceInterface> keptControllers = controllerDevices;
    List<ControlStructureInterface> keptControlStructures = controlStructures;
    RecycleController keptRecycleController = recycleController;
    Map<String, Integer> keptCounter = new HashMap<String, Integer>(equipmentCounter);
    ProcessEquipmentInterface keptLastAddedUnit = lastAddedUnit;
    applyState(source);
    unitOperations = keptUnits;
    measurementDevices = keptDevices;
    controllerDevices = keptControllers;
    controlStructures = keptControlStructures;
    recycleController = keptRecycleController;
    equipmentCounter.clear();
    equipmentCounter.putAll(keptCounter);
    lastAddedUnit = keptLastAddedUnit;
    alarmManager.applyFrom(source.alarmManager, measurementDevices);
  }

  /**
   * Returns whether {@link #reset()} can restore the stored initial state into the existing equipment, controller and
   * measurement-device objects. When false, {@code reset()} replaces them with copies and references obtained earlier
   * must be fetched again with {@link #getUnit(String)}.
   *
   * @return true when an identity-preserving reset is available
   */
  public boolean isInPlaceResetAvailable() {
    return initialStateSnapshot != null && inPlaceInitialState != null && inPlaceInitialState.matches(this);
  }

  private void ensureInitialStateSnapshot() {
    if (isAutomaticInitialStateSnapshotEnabled()) {
      captureInitialState(false);
    }
  }

  private void captureInitialState(boolean force) {
    if (!force && initialStateSnapshot != null) {
      return;
    }

    ProcessSystem previousSnapshot = initialStateSnapshot;
    try {
      initialStateSnapshot = null;
      ProcessSystem snapshot = deepCopy();
      initialStateSnapshot = snapshot;
      inPlaceInitialState = InPlaceInitialState.capture(this);
    } catch (RuntimeException ex) {
      initialStateSnapshot = previousSnapshot;
      throw ex;
    }
  }

  private void applyState(ProcessSystem source) {
    setName(source.getName());
    String tagName = source.getTagName();
    if (tagName != null) {
      setTagName(tagName);
    }
    setCalculateSteadyState(source.getCalculateSteadyState());
    setRunInSteps(source.isRunInSteps());
    setTime(source.getTime());
    surroundingTemperature = source.surroundingTemperature;
    timeStepNumber = source.timeStepNumber;
    unitOperations = new ArrayList<>(source.unitOperations);
    measurementDevices = new ArrayList<>(source.measurementDevices);
    controllerDevices = source.controllerDevices == null ? new ArrayList<ControllerDeviceInterface>(0)
        : new ArrayList<ControllerDeviceInterface>(source.controllerDevices);
    controlStructures = source.controlStructures == null ? new ArrayList<ControlStructureInterface>(0)
        : new ArrayList<ControlStructureInterface>(source.controlStructures);
    if (source.alarmManager != null) {
      alarmManager.applyFrom(source.alarmManager, measurementDevices);
    } else {
      alarmManager = new ProcessAlarmManager();
      alarmManager.registerAll(measurementDevices);
    }
    recycleController = source.recycleController;
    timeStep = source.timeStep;
    runStep = source.runStep;
    solveFullyInModelStep = source.solveFullyInModelStep;
    equipmentCounter.clear();
    equipmentCounter.putAll(source.equipmentCounter);
    lastAddedUnit = source.lastAddedUnit;
    measurementHistory = source.measurementHistory.copy();
    recordMeasurementHistory = source.recordMeasurementHistory;
    thisThread = null;
    setCalculationIdentifier(source.getCalculationIdentifier());
  }

  /**
   * Getter for the field <code>timeStep</code>.
   *
   * @return a double
   */
  public double getTimeStep() {
    return timeStep;
  }

  /**
   * Setter for the field <code>timeStep</code>.
   *
   * @param timeStep a double
   */
  public void setTimeStep(double timeStep) {
    this.timeStep = timeStep;
  }

  /** {@inheritDoc} */
  @Override
  public String getName() {
    return name;
  }

  /** {@inheritDoc} */
  @Override
  public void setName(String name) {
    this.name = name;
  }

  /**
   * Setter for the field <code>runStep</code>.
   *
   * @param runStep A <code>boolean</code> value if run only one iteration
   */
  public void setRunStep(boolean runStep) {
    this.runStep = runStep;
  }

  /**
   * Getter for the field <code>runStep</code>.
   *
   * @return A <code>boolean</code> value if run only one iteration
   */
  public boolean isRunStep() {
    return runStep;
  }

  /**
   * Controls how this process area behaves when its owning {@link ProcessModel} is run in step mode
   * ({@code ProcessModel.setRunStep(true)}).
   *
   * <p>
   * By default ({@code false}) every area advances exactly one pass per model step. When set to {@code true} this
   * specific area is fully converged (recycles included) on each model step, while other areas still single-step. This
   * is useful when one sub-process (for example an anti-surge recycle loop) must reach a consistent state every step
   * while the rest of the plant is advanced incrementally.
   * </p>
   *
   * @param solveFullyInModelStep {@code true} to fully solve this area on each model step, {@code false} to advance
   * only a single pass
   */
  public void setSolveFullyInModelStep(boolean solveFullyInModelStep) {
    this.solveFullyInModelStep = solveFullyInModelStep;
  }

  /**
   * Returns whether this process area is fully converged on each step when its owning {@link ProcessModel} is run in
   * step mode.
   *
   * @return {@code true} if this area fully solves on each model step, otherwise {@code false}
   */
  public boolean isSolveFullyInModelStep() {
    return solveFullyInModelStep;
  }

  /**
   * Sum of the entropy production across all unit operations in this process system. Individual entries are
   * <em>not</em> logged to avoid flooding stdout on large flowsheets; iterate with {@link #getUnitOperations()} if
   * per-unit detail is required.
   *
   * @param unit target unit passed straight through to {@link ProcessEquipmentInterface#getEntropyProduction(String)}
   * @return total entropy production
   */
  public double getEntropyProduction(String unit) {
    double entropyProduction = 0.0;
    for (int i = 0; i < unitOperations.size(); i++) {
      entropyProduction += unitOperations.get(i).getEntropyProduction(unit);
    }
    return entropyProduction;
  }

  /**
   * Net change in stream exergy (outlet minus inlet) aggregated over all unit operations, using this system's
   * {@link #getSurroundingTemperature() surrounding temperature} as the dead state. The returned value is in the
   * requested {@code unit} (supported values: {@code J, kJ, MJ, W, kW, MW}); other units are refused.
   *
   * @param unit energy / power unit of the returned value
   * @return total exergy change across all units in the requested unit
   */
  public double getExergyChange(String unit) {
    return getExergyChange(unit, getSurroundingTemperature());
  }

  /**
   * Net change in stream exergy aggregated over all unit operations using an explicit surrounding temperature.
   *
   * @param unit energy / power unit of the returned value
   * @param surroundingTemperature dead-state temperature in K
   * @return total exergy change across all units
   */
  public double getExergyChange(String unit, double surroundingTemperature) {
    double exergyChangeJ = 0.0;
    for (int i = 0; i < unitOperations.size(); i++) {
      exergyChangeJ += unitOperations.get(i).getExergyChange("J", surroundingTemperature);
    }
    return ExergyBalance.convertEnergy(exergyChangeJ, unit);
  }

  /**
   * Total exergy destruction rate aggregated over all unit operations, using this system's
   * {@link #getSurroundingTemperature() surrounding temperature}.
   *
   * @param unit energy / power unit of the returned value
   * @return total exergy destruction in the requested unit
   */
  public double getExergyDestruction(String unit) {
    return getExergyDestruction(unit, getSurroundingTemperature());
  }

  /**
   * Total exergy destruction rate aggregated over all unit operations using an explicit surrounding temperature.
   *
   * @param unit energy / power unit of the returned value
   * @param surroundingTemperature dead-state temperature in K
   * @return total exergy destruction in the requested unit
   */
  public double getExergyDestruction(String unit, double surroundingTemperature) {
    double destructionJ = 0.0;
    for (int i = 0; i < unitOperations.size(); i++) {
      destructionJ += unitOperations.get(i).getExergyDestruction("J", surroundingTemperature);
    }
    return ExergyBalance.convertEnergy(destructionJ, unit);
  }

  /**
   * Build a structured {@link neqsim.process.util.exergy.ExergyAnalysisReport} with one entry per unit operation.
   * Useful for identifying exergy-destruction hot spots on large flowsheets.
   *
   * @return a new report using this system's surrounding temperature
   */
  public neqsim.process.util.exergy.ExergyAnalysisReport getExergyAnalysis() {
    return getExergyAnalysis(getSurroundingTemperature());
  }

  /**
   * Build a structured {@link neqsim.process.util.exergy.ExergyAnalysisReport} with one entry per unit operation using
   * an explicit dead-state temperature.
   *
   * @param surroundingTemperature dead-state temperature in K
   * @return a new report
   */
  public neqsim.process.util.exergy.ExergyAnalysisReport getExergyAnalysis(double surroundingTemperature) {
    neqsim.process.util.exergy.ExergyAnalysisReport report = new neqsim.process.util.exergy.ExergyAnalysisReport(
        surroundingTemperature);
    populateExergyAnalysis(report, surroundingTemperature, null);
    return report;
  }

  /**
   * Populate an existing report with entries for this process system. Intended to be called by
   * {@link neqsim.process.processmodel.ProcessModel#getExergyAnalysis()} so that multi-area aggregation keeps area
   * labels on every row.
   *
   * @param report report instance to append to
   * @param surroundingTemperature dead-state temperature in K
   * @param areaName optional area name tag; may be {@code null}
   */
  public void populateExergyAnalysis(neqsim.process.util.exergy.ExergyAnalysisReport report,
      double surroundingTemperature, String areaName) {
    if (report == null) {
      return;
    }
    for (int i = 0; i < unitOperations.size(); i++) {
      ProcessEquipmentInterface op = unitOperations.get(i);
      report.addEntry(createExergyEntry(op, surroundingTemperature, areaName));
    }
  }

  /**
   * Calculates the row of one unit in the exergy report. A number that can not be calculated becomes NaN with a note,
   * so that it is not mistaken for a unit without loss.
   *
   * @param unit unit operation
   * @param surroundingTemperature dead-state temperature in K
   * @param areaName area name, may be {@code null}
   * @return row for the report
   */
  private static neqsim.process.util.exergy.ExergyAnalysisReport.Entry createExergyEntry(ProcessEquipmentInterface unit,
      double surroundingTemperature, String areaName) {
    double exergyChange = Double.NaN;
    double exergyDestruction = Double.NaN;
    java.util.List<String> notes = new ArrayList<String>();
    try {
      exergyChange = unit.getExergyChange("J", surroundingTemperature);
      if (Double.isNaN(exergyChange)) {
        notes.add("exergy change has no value for this unit");
      }
    } catch (RuntimeException ex) {
      logger.warn("Exergy change of {} could not be calculated", unit.getName(), ex);
      notes.add("exergy change failed: " + ex.getMessage());
    }
    try {
      exergyDestruction = unit.getExergyDestruction("J", surroundingTemperature);
      if (Double.isNaN(exergyDestruction)) {
        notes.add("exergy destruction has no value for this unit");
      } else if (exergyDestruction == 0.0 && losesHeatOutsideBalance(unit, exergyChange, surroundingTemperature)) {
        notes.add("entropy falls because heat leaves the unit; the loss is not included");
      }
    } catch (RuntimeException ex) {
      logger.warn("Exergy destruction of {} could not be calculated", unit.getName(), ex);
      notes.add("exergy destruction failed: " + ex.getMessage());
    }
    return new neqsim.process.util.exergy.ExergyAnalysisReport.Entry(unit.getName(), unit.getClass().getSimpleName(),
        areaName, exergyChange, exergyDestruction, notes.isEmpty() ? null : String.join("; ", notes));
  }

  /**
   * Tells if a unit has a loss of zero only because the heat it gives off is missing in its entropy balance. The
   * entropy of the streams then falls. Falls below 10 % of the exergy change are taken as numerical noise.
   *
   * @param unit unit operation with a calculated loss of zero
   * @param exergyChange exergy change of the unit in J
   * @param surroundingTemperature dead-state temperature in K
   * @return true if the zero should be explained in the report
   */
  private static boolean losesHeatOutsideBalance(ProcessEquipmentInterface unit, double exergyChange,
      double surroundingTemperature) {
    double entropyFall = -surroundingTemperature * unit.getEntropyProduction("J/K");
    return entropyFall > Math.max(1.0, 0.1 * Math.abs(exergyChange));
  }

  /**
   * getPower.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getPower(String unit) {
    double power = 0.0;
    for (int i = 0; i < unitOperations.size(); i++) {
      ProcessEquipmentInterface unitOp = unitOperations.get(i);
      if (unitOp instanceof Compressor) {
        power += ((Compressor) unitOp).getPower();
      } else if (unitOp instanceof neqsim.process.equipment.compressor.MinimumFlowSpill) {
        power += ((neqsim.process.equipment.compressor.MinimumFlowSpill) unitOp).getPower("W");
      } else if (unitOp instanceof Pump) {
        power += ((Pump) unitOp).getPower();
      } else if (unitOp instanceof SubseaBooster) {
        power += ((SubseaBooster) unitOp).getPower();
      } else if (unitOp instanceof FieldWellNetworkProcessUnit) {
        power += ((FieldWellNetworkProcessUnit) unitOp).getPower("W");
      } else if (unitOp instanceof LoopedPipeNetwork) {
        power += ((LoopedPipeNetwork) unitOp).getPower("W");
      }
    }
    if (unit.equals("MW")) {
      return power / 1.0e6;
    } else if (unit.equals("kW")) {
      return power / 1.0e3;
    } else {
      return power;
    }
  }

  /**
   * getCoolerDuty.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getCoolerDuty(String unit) {
    double heat = 0.0;
    for (int i = 0; i < unitOperations.size(); i++) {
      ProcessEquipmentInterface unitOp = unitOperations.get(i);
      if (unitOp instanceof Cooler) {
        heat += ((Cooler) unitOp).getDuty();
      } else if (unitOp instanceof neqsim.process.equipment.compressor.MinimumFlowSpill) {
        heat -= ((neqsim.process.equipment.compressor.MinimumFlowSpill) unitOp).getSpillCoolingDuty("W");
      }
    }
    if (unit.equals("MW")) {
      return heat / 1.0e6;
    } else if (unit.equals("kW")) {
      return heat / 1.0e3;
    } else {
      return heat;
    }
  }

  /**
   * getHeaterDuty.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getHeaterDuty(String unit) {
    double heat = 0.0;
    for (int i = 0; i < unitOperations.size(); i++) {
      ProcessEquipmentInterface unitOp = unitOperations.get(i);
      if (unitOp instanceof Heater) {
        heat += ((Heater) unitOp).getDuty();
      }
    }
    if (unit.equals("MW")) {
      return heat / 1.0e6;
    } else if (unit.equals("kW")) {
      return heat / 1.0e3;
    } else {
      return heat;
    }
  }

  /**
   * Getter for the field <code>surroundingTemperature</code>.
   *
   * @return a double
   */
  public double getSurroundingTemperature() {
    return surroundingTemperature;
  }

  /**
   * Setter for the field <code>surroundingTemperature</code>.
   *
   * @param surroundingTemperature a double
   */
  public void setSurroundingTemperature(double surroundingTemperature) {
    this.surroundingTemperature = surroundingTemperature;
  }

  /**
   * Create deep copy.
   *
   * @return a {@link neqsim.process.processmodel.ProcessSystem} object
   */
  public synchronized ProcessSystem copy() {
    ProcessSystem snapshot = initialStateSnapshot;
    try {
      initialStateSnapshot = null;
      return deepCopy();
    } finally {
      initialStateSnapshot = snapshot;
    }
  }

  private ProcessSystem deepCopy() {
    try {
      ByteArrayOutputStream byteOut = new ByteArrayOutputStream();
      try (ObjectOutputStream out = new ObjectOutputStream(byteOut)) {
        out.writeObject(this);
      }
      ByteArrayInputStream byteIn = new ByteArrayInputStream(byteOut.toByteArray());
      try (ObjectInputStream in = new ObjectInputStream(byteIn)) {
        return (ProcessSystem) in.readObject();
      }
    } catch (Exception e) {
      throw new RuntimeException("Failed to copy ProcessSystem", e);
    }
  }

  /**
   * getConditionMonitor.
   *
   * @return a {@link neqsim.process.conditionmonitor.ConditionMonitor} object
   */
  public ConditionMonitor getConditionMonitor() {
    return new ConditionMonitor(this);
  }

  /**
   * Check mass balance of all unit operations in the process system.
   *
   * <p>
   * Bypassed units (locked inactive or auto-bypassed on low flow) are still reported, but are tagged via
   * {@link MassBalanceResult#isBypassed()} so callers can exclude them: a unit that never executed has no meaningful
   * inlet/outlet balance, and on a near-zero dead leg the percentage error degenerates towards 100 %.
   * </p>
   *
   * @param unit unit for mass flow rate (e.g., "kg/sec", "kg/hr", "mole/sec")
   * @return a map with unit operation name as key and mass balance result as value
   */
  public Map<String, MassBalanceResult> checkMassBalance(String unit) {
    Map<String, MassBalanceResult> massBalanceResults = new HashMap<>();
    for (ProcessEquipmentInterface unitOp : unitOperations) {
      boolean bypassed = unitOp.isLockedInactive() || !unitOp.isActive();
      try {
        double massBalanceError = unitOp.getMassBalance(unit);
        double inletFlow = calculateInletFlow(unitOp, unit);
        double percentError = calculatePercentError(massBalanceError, inletFlow);
        massBalanceResults.put(unitOp.getName(), new MassBalanceResult(massBalanceError, percentError, unit, bypassed));
      } catch (Exception e) {
        logger.warn("Failed to calculate mass balance for unit: " + unitOp.getName(), e);
        massBalanceResults.put(unitOp.getName(), new MassBalanceResult(Double.NaN, Double.NaN, unit, bypassed));
      }
    }
    return massBalanceResults;
  }

  /**
   * Check mass balance of all unit operations in the process system using kg/sec.
   *
   * @return a map with unit operation name as key and mass balance result as value in kg/sec
   */
  public Map<String, MassBalanceResult> checkMassBalance() {
    return checkMassBalance("kg/sec");
  }

  /**
   * Get unit operations that failed mass balance check based on percentage error threshold.
   *
   * <p>
   * Bypassed units and units whose inlet flow is below their own low-flow cutoff
   * ({@link neqsim.process.equipment.ProcessEquipmentInterface#getMinimumFlow()}) are skipped: a leg that has been
   * declared negligible cannot produce a meaningful percentage balance, and a near-zero stream trivially reports ~100 %
   * error.
   * </p>
   *
   * @param unit unit for mass flow rate (e.g., "kg/sec", "kg/hr", "mole/sec")
   * @param percentThreshold percentage error threshold (default: 0.1%)
   * @return a map with failed unit operation names and their mass balance results
   */
  public Map<String, MassBalanceResult> getFailedMassBalance(String unit, double percentThreshold) {
    Map<String, MassBalanceResult> failedUnits = new HashMap<>();

    // Convert minimum flow threshold to the requested unit
    double minimumFlowInUnit = minimumFlowForMassBalanceError;
    // Conversion of a unit's own low-flow cutoff (always kg/hr) into the requested
    // reporting unit. NaN means "no meaningful conversion", so the per-unit cutoff
    // filter is skipped for that reporting unit.
    double kgPerHourToUnit = Double.NaN;
    if (unit.equals("kg/hr")) {
      minimumFlowInUnit *= 3600.0; // kg/sec to kg/hr
      kgPerHourToUnit = 1.0;
    } else if (unit.equals("kg/sec")) {
      kgPerHourToUnit = 1.0 / 3600.0;
    } else if (unit.equals("mole/sec")) {
      // For mole/sec, we use the kg/sec threshold as approximation
      // since we don't have molecular weight info here
      minimumFlowInUnit = minimumFlowForMassBalanceError;
    }

    // Evaluate and filter in one pass. Calling checkMassBalance() here materialized a
    // result for every unit and then read every active unit's inlet flow a second time.
    for (ProcessEquipmentInterface unitOp : unitOperations) {
      boolean bypassed = unitOp.isLockedInactive() || !unitOp.isActive();
      double massBalanceError;
      double inletFlow;
      double percentError;
      try {
        massBalanceError = unitOp.getMassBalance(unit);
        inletFlow = calculateInletFlow(unitOp, unit);
        percentError = calculatePercentError(massBalanceError, inletFlow);
      } catch (Exception e) {
        logger.warn("Failed to calculate mass balance for unit: " + unitOp.getName(), e);
        massBalanceError = Double.NaN;
        percentError = Double.NaN;
        inletFlow = calculateInletFlow(unitOp, unit);
      }

      if (bypassed) {
        continue;
      }

      // Skip units with insignificant inlet flow
      if (Math.abs(inletFlow) < minimumFlowInUnit) {
        continue;
      }

      // Skip units whose inlet flow is below their own configured low-flow cutoff: the
      // leg has explicitly been declared negligible, so a percentage balance on it is
      // numerical noise rather than a mass-conservation defect.
      if (unitOp != null && !Double.isNaN(kgPerHourToUnit)) {
        double unitCutoff = unitOp.getMinimumFlow() * kgPerHourToUnit;
        if (unitCutoff > 0.0 && Math.abs(inletFlow) < unitCutoff) {
          continue;
        }
      }

      if (Double.isNaN(percentError) || Math.abs(percentError) > percentThreshold) {
        failedUnits.put(unitOp.getName(), new MassBalanceResult(massBalanceError, percentError, unit, bypassed));
      }
    }
    return failedUnits;
  }

  /**
   * Get unit operations that failed mass balance check using kg/sec and default threshold.
   *
   * @return a map with failed unit operation names and their mass balance results
   */
  public Map<String, MassBalanceResult> getFailedMassBalance() {
    return getFailedMassBalance("kg/sec", massBalanceErrorThreshold);
  }

  /**
   * Get unit operations that failed mass balance check using specified threshold.
   *
   * @param percentThreshold percentage error threshold
   * @return a map with failed unit operation names and their mass balance results in kg/sec
   */
  public Map<String, MassBalanceResult> getFailedMassBalance(double percentThreshold) {
    return getFailedMassBalance("kg/sec", percentThreshold);
  }

  /**
   * Get a formatted mass balance report for this process system.
   *
   * @param unit unit for mass flow rate (e.g., "kg/sec", "kg/hr", "mole/sec")
   * @return a formatted string report with mass balance results
   */
  public String getMassBalanceReport(String unit) {
    StringBuilder report = new StringBuilder();
    report.append("Process: ").append(getName()).append("\n");
    report.append(String.format("%0" + 60 + "d", 0).replace('0', '=')).append("\n");

    Map<String, MassBalanceResult> results = checkMassBalance(unit);
    if (results.isEmpty()) {
      report.append("No unit operations found.\n");
    } else {
      for (Map.Entry<String, MassBalanceResult> entry : results.entrySet()) {
        report.append(String.format("  %-30s: %s\n", entry.getKey(), entry.getValue().toString()));
      }
    }
    return report.toString();
  }

  /**
   * Get a formatted mass balance report for this process system using kg/sec.
   *
   * @return a formatted string report with mass balance results
   */
  public String getMassBalanceReport() {
    return getMassBalanceReport("kg/sec");
  }

  /**
   * Get a formatted report of failed mass balance checks for this process system.
   *
   * @param unit unit for mass flow rate (e.g., "kg/sec", "kg/hr", "mole/sec")
   * @param percentThreshold percentage error threshold
   * @return a formatted string report with failed unit operations
   */
  public String getFailedMassBalanceReport(String unit, double percentThreshold) {
    StringBuilder report = new StringBuilder();
    Map<String, MassBalanceResult> failedResults = getFailedMassBalance(unit, percentThreshold);

    if (failedResults.isEmpty()) {
      report.append("All unit operations passed mass balance check.\n");
    } else {
      report.append("Process: ").append(getName()).append("\n");
      report.append(String.format("%0" + 60 + "d", 0).replace('0', '=')).append("\n");
      for (Map.Entry<String, MassBalanceResult> entry : failedResults.entrySet()) {
        report.append(String.format("  %-30s: %s\n", entry.getKey(), entry.getValue().toString()));
      }
    }
    return report.toString();
  }

  /**
   * Get a formatted report of failed mass balance checks for this process system using kg/sec and default threshold.
   *
   * @return a formatted string report with failed unit operations
   */
  public String getFailedMassBalanceReport() {
    return getFailedMassBalanceReport("kg/sec", massBalanceErrorThreshold);
  }

  /**
   * Get a formatted report of failed mass balance checks for this process system using specified threshold.
   *
   * @param percentThreshold percentage error threshold
   * @return a formatted string report with failed unit operations in kg/sec
   */
  public String getFailedMassBalanceReport(double percentThreshold) {
    return getFailedMassBalanceReport("kg/sec", percentThreshold);
  }

  /**
   * Set the default mass balance error threshold for this process system.
   *
   * @param percentThreshold percentage error threshold (e.g., 0.1 for 0.1%)
   */
  public void setMassBalanceErrorThreshold(double percentThreshold) {
    this.massBalanceErrorThreshold = percentThreshold;
  }

  /**
   * Get the default mass balance error threshold for this process system.
   *
   * @return percentage error threshold
   */
  public double getMassBalanceErrorThreshold() {
    return massBalanceErrorThreshold;
  }

  /**
   * Set the minimum flow threshold for mass balance error checking. Units with inlet flow below this threshold are not
   * considered errors.
   *
   * @param minimumFlow minimum flow in kg/sec (e.g., 1e-6)
   */
  public void setMinimumFlowForMassBalanceError(double minimumFlow) {
    this.minimumFlowForMassBalanceError = minimumFlow;
  }

  /**
   * Get the minimum flow threshold for mass balance error checking.
   *
   * @return minimum flow in kg/sec
   */
  public double getMinimumFlowForMassBalanceError() {
    return minimumFlowForMassBalanceError;
  }

  /**
   * Calculates total inlet flow for a unit from its reported inlet streams.
   *
   * @param unitOp unit operation to inspect
   * @param unit flow-rate unit
   * @return total inlet flow in the requested unit, or fallback flow for source units
   */
  private double calculateInletFlow(ProcessEquipmentInterface unitOp, String unit) {
    try {
      List<StreamInterface> inletStreams = getReportedInletStreams(unitOp);
      if (inletStreams != null && !inletStreams.isEmpty()) {
        return sumStreamFlows(inletStreams, unit);
      }
    } catch (Exception e) {
      logger.debug("Could not read inlet streams for unit {}: {}", unitOp.getName(), e.getMessage());
    }

    if (unitOp instanceof StreamInterface) {
      try {
        return ((StreamInterface) unitOp).getFlowRate(unit);
      } catch (Exception e) {
        logger.debug("Could not read stream flow for unit {}: {}", unitOp.getName(), e.getMessage());
      }
    }

    try {
      if (unitOp.getThermoSystem() != null) {
        return unitOp.getThermoSystem().getFlowRate(unit);
      }
    } catch (Exception e) {
      logger.debug("Could not read thermo-system flow for unit {}: {}", unitOp.getName(), e.getMessage());
    }
    return 0.0;
  }

  /**
   * Gets inlet streams reported by equipment-specific getter methods.
   *
   * @param unitOp unit operation to inspect
   * @return list of inlet streams reported by the unit operation
   */
  private List<StreamInterface> getReportedInletStreams(ProcessEquipmentInterface unitOp) {
    List<StreamInterface> inletStreams = new ArrayList<>();
    addUniqueStreams(unitOp.getInletStreams(), inletStreams);
    if (!inletStreams.isEmpty()) {
      return inletStreams;
    }
    addStreamsFromGetter(unitOp, "getInputStreams", inletStreams);
    if (!inletStreams.isEmpty()) {
      return inletStreams;
    }
    addStreamsFromGetter(unitOp, "getInletStream", inletStreams);
    return inletStreams;
  }

  /**
   * Adds stream entries to a destination list while preserving identity uniqueness.
   *
   * @param sourceStreams source stream entries
   * @param destination destination stream list
   */
  private void addUniqueStreams(Iterable<StreamInterface> sourceStreams, List<StreamInterface> destination) {
    if (sourceStreams == null) {
      return;
    }
    for (StreamInterface stream : sourceStreams) {
      addUniqueStream(stream, destination);
    }
  }

  /**
   * Adds a stream if the same stream object is not already present.
   *
   * @param stream stream to add
   * @param streams destination stream list
   */
  private void addUniqueStream(StreamInterface stream, List<StreamInterface> streams) {
    if (stream == null) {
      return;
    }
    for (StreamInterface existing : streams) {
      if (existing == stream) {
        return;
      }
    }
    streams.add(stream);
  }

  /**
   * Adds streams returned by a no-argument getter if the unit exposes it.
   *
   * @param unitOp unit operation to inspect
   * @param getterName name of the getter method
   * @param streams destination stream list
   */
  private void addStreamsFromGetter(ProcessEquipmentInterface unitOp, String getterName,
      List<StreamInterface> streams) {
    try {
      java.lang.reflect.Method getter = unitOp.getClass().getMethod(getterName);
      getter.setAccessible(true);
      Object value = getter.invoke(unitOp);
      if (value instanceof StreamInterface) {
        addUniqueStream((StreamInterface) value, streams);
      } else if (value instanceof Iterable<?>) {
        for (Object stream : (Iterable<?>) value) {
          if (stream instanceof StreamInterface) {
            addUniqueStream((StreamInterface) stream, streams);
          }
        }
      } else if (value instanceof StreamInterface[]) {
        for (StreamInterface stream : (StreamInterface[]) value) {
          addUniqueStream(stream, streams);
        }
      }
    } catch (NoSuchMethodException e) {
      logger.trace("Unit {} has no {} method", unitOp.getName(), getterName);
    } catch (Exception e) {
      logger.debug("Could not invoke {} on unit {}: {}", getterName, unitOp.getName(), e.getMessage());
    }
  }

  /**
   * Sums flow rates for reported streams.
   *
   * @param streams streams to sum
   * @param unit flow-rate unit
   * @return total flow rate in the requested unit
   */
  private double sumStreamFlows(List<StreamInterface> streams, String unit) {
    double totalFlow = 0.0;
    for (StreamInterface stream : streams) {
      if (stream != null) {
        totalFlow += stream.getFlowRate(unit);
      }
    }
    return totalFlow;
  }

  private double calculatePercentError(double massBalanceError, double inletFlow) {
    if (inletFlow == 0.0 || Double.isNaN(inletFlow) || Double.isNaN(massBalanceError)) {
      return Double.NaN;
    }
    return 100.0 * Math.abs(massBalanceError) / Math.abs(inletFlow);
  }

  /**
   * Inner class to hold mass balance results.
   */
  public static class MassBalanceResult {
    private final double absoluteError;
    private final double percentError;
    private final String unit;
    private final boolean bypassed;

    /**
     * Constructor for MassBalanceResult.
     *
     * @param absoluteError absolute mass balance error (outlet - inlet)
     * @param percentError percentage error
     * @param unit unit of measurement
     */
    public MassBalanceResult(double absoluteError, double percentError, String unit) {
      this(absoluteError, percentError, unit, false);
    }

    /**
     * Constructor for MassBalanceResult.
     *
     * @param absoluteError absolute mass balance error (outlet - inlet)
     * @param percentError percentage error
     * @param unit unit of measurement
     * @param bypassed true when the unit was bypassed (locked inactive or auto-bypassed on low flow) and the balance
     * therefore carries no information
     */
    public MassBalanceResult(double absoluteError, double percentError, String unit, boolean bypassed) {
      this.absoluteError = absoluteError;
      this.percentError = percentError;
      this.unit = unit;
      this.bypassed = bypassed;
    }

    /**
     * Get the absolute mass balance error.
     *
     * @return absolute error (outlet - inlet)
     */
    public double getAbsoluteError() {
      return absoluteError;
    }

    /**
     * Get the percentage error.
     *
     * @return percentage error
     */
    public double getPercentError() {
      return percentError;
    }

    /**
     * Get the unit of measurement.
     *
     * @return unit string
     */
    public String getUnit() {
      return unit;
    }

    /**
     * Reports whether the unit was bypassed when the balance was taken.
     *
     * <p>
     * A bypassed unit never executed, so its inlet/outlet balance is not a mass-conservation result. Callers should
     * exclude these from pass/fail reporting; {@link ProcessSystem#getFailedMassBalance(String, double)} already does.
     * </p>
     *
     * @return true when the unit was locked inactive or auto-bypassed on low flow
     */
    public boolean isBypassed() {
      return bypassed;
    }

    @Override
    public String toString() {
      return String.format("%.6f %s (%.4f%%)%s", absoluteError, unit, percentError, bypassed ? " [bypassed]" : "");
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getReport_json() {
    return new Report(this).generateJsonReport();
  }

  /**
   * addUnit.
   *
   * @param name a {@link java.lang.String} object
   * @param equipmentType a {@link java.lang.String} object
   * @param <T> a T class
   * @return a T object
   */
  @SuppressWarnings("unchecked")
  public <T extends ProcessEquipmentInterface> T addUnit(String name, String equipmentType) {
    ProcessEquipmentInterface unit = EquipmentFactory.createEquipment(name, equipmentType);

    // If the provided name is null or empty, generate a unique name based on the
    // equipment type.
    if (name == null || name.trim().isEmpty()) {
      name = generateUniqueName(equipmentType);
    }

    unit.setName(name);

    // Auto-connect streams if possible.
    autoConnect(lastAddedUnit, unit);

    this.add(unit);
    lastAddedUnit = unit; // Update last added unit
    return (T) unit;
  }

  /**
   * addUnit.
   *
   * @param name a {@link java.lang.String} object
   * @param equipmentEnum a {@link neqsim.process.equipment.EquipmentEnum} object
   * @param <T> a T class
   * @return a T object
   */
  @SuppressWarnings("unchecked")
  public <T extends ProcessEquipmentInterface> T addUnit(String name, EquipmentEnum equipmentEnum) {
    return (T) addUnit(name, equipmentEnum.name());
  }

  // New overload: addUnit only with equipmentType String
  /**
   * addUnit.
   *
   * @param equipmentType a {@link java.lang.String} object
   * @param <T> a T class
   * @return a T object
   */
  @SuppressWarnings("unchecked")
  public <T extends ProcessEquipmentInterface> T addUnit(String equipmentType) {
    return (T) addUnit(null, equipmentType);
  }

  // New overload: addUnit only with EquipmentEnum
  /**
   * addUnit.
   *
   * @param equipmentEnum a {@link neqsim.process.equipment.EquipmentEnum} object
   * @param <T> a T class
   * @return a T object
   */
  @SuppressWarnings("unchecked")
  public <T extends ProcessEquipmentInterface> T addUnit(EquipmentEnum equipmentEnum) {
    return (T) addUnit(null, equipmentEnum);
  }

  /**
   * Adds a new process equipment unit of the specified type and name, and sets its inlet stream.
   *
   * @param <T> the type of process equipment
   * @param name the name of the equipment (if null or empty, a unique name is generated)
   * @param equipmentType the type of equipment to create (as a String)
   * @param stream the inlet stream to set for the new equipment
   * @return the created and added process equipment unit
   */
  public <T extends ProcessEquipmentInterface> T addUnit(String name, String equipmentType,
      neqsim.process.equipment.stream.StreamInterface stream) {
    ProcessEquipmentInterface unit = EquipmentFactory.createEquipment(name, equipmentType);

    if (name == null || name.trim().isEmpty()) {
      name = generateUniqueName(equipmentType);
    }
    unit.setName(name);

    // Set the inlet stream if possible
    try {
      java.lang.reflect.Method setInlet = unit.getClass().getMethod("setInletStream",
          neqsim.process.equipment.stream.StreamInterface.class);
      setInlet.invoke(unit, stream);
    } catch (NoSuchMethodException ignored) {
      // If the method does not exist, do nothing
    } catch (Exception e) {
      logger.error("Error setting inlet stream on equipment: " + e.getMessage(), e);
    }

    this.add(unit);
    lastAddedUnit = unit;
    return (T) unit;
  }

  /**
   * addUnit.
   *
   * @param name a {@link java.lang.String} object
   * @param equipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   * @return a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public ProcessEquipmentInterface addUnit(String name, ProcessEquipmentInterface equipment) {
    unitOperations.add(equipment);
    equipment.setName(name);
    lastAddedUnit = equipment;
    equipment.run();
    return equipment;
  }

  /**
   * addUnit.
   *
   * @param equipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   * @return a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public ProcessEquipmentInterface addUnit(ProcessEquipmentInterface equipment) {
    String generatedName = generateUniqueName(equipment.getClass().getSimpleName());
    return addUnit(generatedName, equipment);
  }

  private String generateUniqueName(String equipmentType) {
    int count = equipmentCounter.getOrDefault(equipmentType, 0) + 1;
    equipmentCounter.put(equipmentType, count);
    String formatted = equipmentType.substring(0, 1).toLowerCase() + equipmentType.substring(1);
    return formatted + "_" + count;
  }

  // --- Auto Connection (Outlet -> Inlet) ---

  private void autoConnect(ProcessEquipmentInterface fromUnit, ProcessEquipmentInterface toUnit) {
    if (fromUnit == null) {
      return;
    }
    fromUnit.run();
    try {
      java.lang.reflect.Method getOutlet = fromUnit.getClass().getMethod("getOutletStream");
      Object outletStream = getOutlet.invoke(fromUnit);

      if (outletStream != null) {
        java.lang.reflect.Method setInlet = toUnit.getClass().getMethod("setInletStream",
            neqsim.process.equipment.stream.StreamInterface.class);
        setInlet.invoke(toUnit, outletStream);
      }
    } catch (NoSuchMethodException ignored) {
    } catch (Exception e) {
      logger.error("Error in autoConnect: " + e.getMessage(), e);
    }
  }

  /**
   * Identity-preserving checkpoint of the initial state. Every unique process element's transient snapshot, and the
   * recycle controller's state, are serialized together so that each {@link #reset()} restores a fresh copy into the
   * same objects. References from a snapshot to live process objects (elements, their streams and controllers) are
   * written as tokens and resolved back to the same live objects, matching the semantics of a transient step
   * transaction. Only built when the transient transaction coverage of the process system is complete.
   */
  private static final class InPlaceInitialState {
    private final List<ProcessElementInterface> elements;
    private final List<TransientStateParticipant<?>> participants;
    private final RecycleController recycleController;
    private final List<Object> liveObjects;
    private final byte[] snapshotBytes;

    private InPlaceInitialState(List<ProcessElementInterface> elements, List<TransientStateParticipant<?>> participants,
        RecycleController recycleController, List<Object> liveObjects, byte[] snapshotBytes) {
      this.elements = elements;
      this.participants = participants;
      this.recycleController = recycleController;
      this.liveObjects = liveObjects;
      this.snapshotBytes = snapshotBytes;
    }

    /**
     * Captures the checkpoint, or returns null when the process system cannot be checkpointed in place.
     *
     * @param process process system to capture
     * @return checkpoint, or null
     */
    static InPlaceInitialState capture(ProcessSystem process) {
      try {
        if (!process.getTransientTransactionCoverage().isComplete()) {
          return null;
        }
        List<ProcessElementInterface> elements = process.getUniqueTransientElements();
        List<TransientStateParticipant<?>> participants = new ArrayList<TransientStateParticipant<?>>(elements.size());
        Object[] snapshots = new Object[elements.size() + 1];
        for (int i = 0; i < elements.size(); i++) {
          TransientStateParticipant<?> participant = (TransientStateParticipant<?>) elements.get(i);
          participants.add(participant);
          snapshots[i] = captureParticipantSnapshot(participant);
        }
        RecycleController controller = process.recycleController;
        snapshots[elements.size()] = controller == null ? null : controller.captureTransientState();
        List<Object> liveObjects = collectLiveObjects(process, elements);
        return new InPlaceInitialState(elements, participants, controller, liveObjects,
            serialize(snapshots, liveObjects));
      } catch (RuntimeException ex) {
        logger
            .debug("In-place initial-state checkpoint unavailable for '" + process.getName() + "': " + ex.getMessage());
        return null;
      }
    }

    /**
     * Collects the live objects that snapshots may reference by identity: process elements, unit operations, their
     * inlet and outlet streams, attached controllers and measurement devices.
     *
     * @param process process system
     * @param elements unique transient elements
     * @return live objects in a deterministic order, without duplicates
     */
    private static List<Object> collectLiveObjects(ProcessSystem process, List<ProcessElementInterface> elements) {
      java.util.Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
      List<Object> live = new ArrayList<Object>();
      List<Object> candidates = new ArrayList<Object>(elements);
      candidates.addAll(process.getUnitOperations());
      candidates.addAll(process.measurementDevices);
      candidates.addAll(process.controllerDevices);
      candidates.addAll(process.controlStructures);
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        try {
          candidates.addAll(unit.getInletStreams());
          candidates.addAll(unit.getOutletStreams());
          candidates.addAll(unit.getControllers());
        } catch (RuntimeException ex) {
          // A unit without stream or controller introspection only contributes itself.
        }
      }
      for (Object candidate : candidates) {
        if (candidate != null && seen.add(candidate)) {
          live.add(candidate);
        }
      }
      return live;
    }

    /**
     * Returns whether the process still has exactly the captured elements, in the same order.
     *
     * @param process process system to check
     * @return true when the checkpoint can be restored in place
     */
    boolean matches(ProcessSystem process) {
      if (process.recycleController != recycleController) {
        return false;
      }
      List<ProcessElementInterface> current;
      try {
        current = process.getUniqueTransientElements();
      } catch (RuntimeException ex) {
        return false;
      }
      if (current.size() != elements.size()) {
        return false;
      }
      for (int i = 0; i < current.size(); i++) {
        if (current.get(i) != elements.get(i)) {
          return false;
        }
      }
      return true;
    }

    /**
     * Restores every participant from a fresh copy of its captured snapshot.
     *
     * @param process process system being reset
     */
    void restore(ProcessSystem process) {
      Object[] snapshots = (Object[]) deserialize(snapshotBytes, liveObjects);
      for (int i = participants.size() - 1; i >= 0; i--) {
        restoreParticipantSnapshot(participants.get(i), (Serializable) snapshots[i]);
      }
      Object recycleSnapshot = snapshots[participants.size()];
      if (recycleController != null && recycleSnapshot != null) {
        recycleController.restoreTransientState((RecycleController.Snapshot) recycleSnapshot);
      }
    }

    /** Serialized placeholder for a live process object. */
    private static final class LiveObjectToken implements Serializable {
      private static final long serialVersionUID = 1L;
      private final int index;

      private LiveObjectToken(int index) {
        this.index = index;
      }
    }

    private static byte[] serialize(Object value, List<Object> liveObjects) {
      IdentityHashMap<Object, Integer> indices = new IdentityHashMap<Object, Integer>();
      for (int i = 0; i < liveObjects.size(); i++) {
        indices.put(liveObjects.get(i), Integer.valueOf(i));
      }
      try {
        ByteArrayOutputStream byteOut = new ByteArrayOutputStream();
        try (LiveObjectOutputStream out = new LiveObjectOutputStream(byteOut, indices)) {
          out.writeObject(value);
        }
        return byteOut.toByteArray();
      } catch (java.io.IOException ex) {
        throw new IllegalStateException("Could not serialize transient checkpoint", ex);
      }
    }

    private static Object deserialize(byte[] bytes, List<Object> liveObjects) {
      try (LiveObjectInputStream in = new LiveObjectInputStream(new ByteArrayInputStream(bytes), liveObjects)) {
        return in.readObject();
      } catch (java.io.IOException | ClassNotFoundException ex) {
        throw new IllegalStateException("Could not restore transient checkpoint", ex);
      }
    }
  }

  /** Object stream that writes live process objects as {@code LiveObjectToken} placeholders. */
  private static final class LiveObjectOutputStream extends ObjectOutputStream {
    private final IdentityHashMap<Object, Integer> indices;

    /**
     * Creates the stream.
     *
     * @param out target stream
     * @param indices live object to token index
     * @throws java.io.IOException if the stream header cannot be written
     */
    LiveObjectOutputStream(java.io.OutputStream out, IdentityHashMap<Object, Integer> indices)
        throws java.io.IOException {
      super(out);
      this.indices = indices;
      enableReplaceObject(true);
    }

    /** {@inheritDoc} */
    @Override
    protected Object replaceObject(Object obj) throws java.io.IOException {
      Integer index = indices.get(obj);
      return index == null ? obj : new InPlaceInitialState.LiveObjectToken(index.intValue());
    }
  }

  /** Object stream that resolves {@code LiveObjectToken} placeholders back to the live process objects. */
  private static final class LiveObjectInputStream extends ObjectInputStream {
    private final List<Object> liveObjects;

    /**
     * Creates the stream.
     *
     * @param in source stream
     * @param liveObjects live objects by token index
     * @throws java.io.IOException if the stream header cannot be read
     */
    LiveObjectInputStream(java.io.InputStream in, List<Object> liveObjects) throws java.io.IOException {
      super(in);
      this.liveObjects = liveObjects;
      enableResolveObject(true);
    }

    /** {@inheritDoc} */
    @Override
    protected Object resolveObject(Object obj) throws java.io.IOException {
      if (obj instanceof InPlaceInitialState.LiveObjectToken) {
        return liveObjects.get(((InPlaceInitialState.LiveObjectToken) obj).index);
      }
      return obj;
    }
  }

  private static final class MeasurementHistory implements java.io.Serializable {
    private static final long serialVersionUID = 1L;
    private int maxSize;
    private Deque<String[]> entries = new LinkedList<>();
    /** Rows are owned by this history. Only original rows evicted during an open trial need saving. */
    private transient List<String[]> evictedRows;
    private transient int retainedCheckpointRows;
    private transient int checkpointCapacity;

    /** Marks the current prefix. Appending a row to an unbounded history requires no snapshot copy. */
    private void beginCheckpoint() {
      retainedCheckpointRows = entries.size();
      checkpointCapacity = maxSize;
      evictedRows = new ArrayList<>();
    }

    /** Releases any original rows removed during an accepted trial. */
    private void commitCheckpoint() {
      evictedRows = null;
    }

    /** Discards trial appends and reinstates the original prefix and capacity. */
    private void rollbackCheckpoint() {
      while (entries.size() > retainedCheckpointRows) {
        entries.removeLast();
      }
      for (int i = evictedRows.size() - 1; i >= 0; i--) {
        entries.addFirst(evictedRows.get(i));
      }
      maxSize = checkpointCapacity;
      commitCheckpoint();
    }

    /** Removes the oldest entry, retaining it for rollback if it predates the trial. */
    private void evictFirst() {
      String[] row = entries.removeFirst();
      if (evictedRows != null && retainedCheckpointRows > 0) {
        evictedRows.add(row);
        retainedCheckpointRows--;
      }
    }

    void add(String[] entry) {
      if (entry == null) {
        throw new IllegalArgumentException("History entry cannot be null");
      }
      if (maxSize > 0 && entries.size() >= maxSize) {
        evictFirst();
      }
      entries.addLast(Arrays.copyOf(entry, entry.length));
    }

    void clear() {
      while (evictedRows != null && retainedCheckpointRows > 0) {
        evictFirst();
      }
      entries.clear();
    }

    int size() {
      return entries.size();
    }

    int getMaxSize() {
      return maxSize;
    }

    void setMaxSize(int maxSize) {
      this.maxSize = maxSize;
      if (maxSize > 0) {
        while (entries.size() > maxSize) {
          evictFirst();
        }
      }
    }

    MeasurementHistory copy() {
      MeasurementHistory copy = new MeasurementHistory();
      copy.maxSize = maxSize;
      for (String[] entry : entries) {
        copy.entries.addLast(Arrays.copyOf(entry, entry.length));
      }
      return copy;
    }

    String[][] toArray() {
      String[][] array = new String[entries.size()][];
      int index = 0;
      for (String[] entry : entries) {
        array[index++] = Arrays.copyOf(entry, entry.length);
      }
      return array;
    }
  }

  /**
   * exportToGraphviz.
   *
   * @param filename a {@link java.lang.String} object
   */
  public void exportToGraphviz(String filename) {
    new ProcessSystemGraphvizExporter().export(this, filename);
  }

  /**
   * Export the process to Graphviz with configurable stream annotations.
   *
   * @param filename the Graphviz output file
   * @param options export options controlling stream annotations and table output
   */
  public void exportToGraphviz(String filename, ProcessSystemGraphvizExporter.GraphvizExportOptions options) {
    new ProcessSystemGraphvizExporter().export(this, filename, options);
  }

  /**
   * Append equipment from the legacy YAML layout using {@code unit} and implicit connections. For named equipment,
   * explicit connections and the canonical flowsheet schema, see {@link #fromYamlFile(Path)}.
   *
   * @param yamlFile the YAML file to load
   */
  public void loadProcessFromYaml(File yamlFile) {
    try {
      neqsim.process.processmodel.ProcessLoader.loadProcessFromYaml(yamlFile, this);
    } catch (Exception e) {
      logger.error("Error loading process from YAML file", e);
    }
  }

  /**
   * Builds a ProcessSystem from a JSON process definition string.
   *
   * <p>
   * This is the primary entry point for web API and Python integration. Accepts a declarative JSON definition of
   * fluids, equipment, and stream connections and returns a structured result with the built ProcessSystem or detailed
   * error information.
   * </p>
   *
   * @param json the JSON process definition string
   * @return a SimulationResult containing the built process or errors
   * @see JsonProcessBuilder
   */
  public static SimulationResult fromJson(String json) {
    return new JsonProcessBuilder().build(json);
  }

  /**
   * Build the same named equipment, fluid definitions and stream connections as {@link #fromJson(String)} from YAML.
   * Use {@code autoRun: true} in the definition to also execute the flowsheet.
   *
   * @param yaml one YAML mapping in the JSON process schema
   * @return built or executed process, or structured errors
   */
  public static SimulationResult fromYaml(String yaml) {
    if (yaml == null) {
      return SimulationResult.error("YAML_PARSE_ERROR", "YAML input is null", "Provide a process definition");
    }
    try {
      return ProcessLoader.buildCanonicalYaml(new StringReader(yaml));
    } catch (IOException ex) {
      return SimulationResult.error("YAML_READ_ERROR", ex.getMessage(), "Provide a readable process definition");
    }
  }

  /**
   * Read a UTF-8 YAML file in the canonical process schema and apply {@link #fromYaml(String)} semantics.
   *
   * @param path path to the flowsheet definition
   * @return built or executed process, or structured errors
   */
  public static SimulationResult fromYamlFile(Path path) {
    if (path == null) {
      return SimulationResult.error("YAML_READ_ERROR", "YAML file path is null", "Provide a readable UTF-8 file");
    }
    try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
      return ProcessLoader.buildCanonicalYaml(reader);
    } catch (IOException ex) {
      return SimulationResult.error("YAML_READ_ERROR", ex.getMessage(), "Provide a readable UTF-8 file");
    }
  }

  public static ProcessJsonValidator.ValidationReport validateJson(String json) {
    return ProcessJsonValidator.validate(json);
  }

  /**
   * Exports this ProcessSystem to the JSON schema consumed by {@link JsonProcessBuilder}.
   *
   * <p>
   * The exported JSON is round-trippable: the output can be fed back into {@link #fromJson(String)} to reconstruct an
   * equivalent ProcessSystem. This enables exporting NeqSim process models to external simulators (e.g., UniSim Design
   * via COM automation).
   * </p>
   *
   * @return JSON string representing this process system
   * @see JsonProcessExporter
   * @see JsonProcessBuilder
   */
  public String toJson() {
    return new JsonProcessExporter().toJson(this);
  }

  /**
   * Builds and immediately runs a ProcessSystem from a JSON definition.
   *
   * <p>
   * Convenience method that combines building and execution in a single call. The result contains the full simulation
   * report JSON.
   * </p>
   *
   * @param json the JSON process definition string
   * @return a SimulationResult containing the executed process and report, or errors
   * @see JsonProcessBuilder#buildAndRun(String)
   */
  public static SimulationResult fromJsonAndRun(String json) {
    return JsonProcessBuilder.buildAndRun(json);
  }

  /**
   * Builds and runs a process simulation from a JSON definition using a pre-built fluid.
   *
   * <p>
   * This overload is used when the fluid has been loaded from an external source (e.g., an Eclipse E300 file via
   * {@link neqsim.thermo.util.readwrite.EclipseFluidReadWrite}) and should be used instead of parsing the fluid section
   * in the JSON. The pre-built fluid preserves all component critical properties (Tc, Pc, acentric factor, MW, BIPs)
   * for both standard and hypothetical/pseudo components.
   * </p>
   *
   * @param json the JSON process definition string (the 'fluid' section is ignored)
   * @param fluid the pre-built thermodynamic system to use
   * @return a SimulationResult containing the executed process and report, or errors
   * @see JsonProcessBuilder#buildAndRun(String, SystemInterface)
   */
  public static SimulationResult fromJsonAndRun(String json, SystemInterface fluid) {
    return JsonProcessBuilder.buildAndRun(json, fluid);
  }

  /**
   * Resolves a named stream reference within this process system.
   *
   * <p>
   * Supports dot-notation for specific outlet ports:
   * <ul>
   * <li>"unitName" — default outlet stream</li>
   * <li>"unitName.gasOut" — gas outlet of separator</li>
   * <li>"unitName.liquidOut" — liquid outlet of separator</li>
   * <li>"unitName.outlet" — explicit outlet stream</li>
   * </ul>
   *
   * @param ref the stream reference (e.g., "feed", "HP Sep.gasOut")
   * @return the resolved StreamInterface, or null if not found
   */
  public StreamInterface resolveStreamReference(String ref) {
    if (ref == null || ref.trim().isEmpty()) {
      return null;
    }
    String normalizedRef = ref.trim();

    String unitName;
    String port = "outlet";

    if (normalizedRef.contains(".")) {
      String[] parts = normalizedRef.split("\\.", 2);
      unitName = parts[0].trim();
      port = parts[1].trim().toLowerCase();
    } else {
      unitName = normalizedRef;
    }

    ProcessEquipmentInterface unit = getUnit(unitName);
    if (unit == null) {
      return null;
    }

    // If the unit is a Stream, return it directly
    if (unit instanceof StreamInterface) {
      return (StreamInterface) unit;
    }

    try {
      switch (port) {
      case "gasout":
      case "gasoutstream":
      case "gas":
        return (StreamInterface) unit.getClass().getMethod("getGasOutStream").invoke(unit);
      case "liquidout":
      case "liquidoutstream":
      case "liquid":
        return (StreamInterface) unit.getClass().getMethod("getLiquidOutStream").invoke(unit);
      case "oilout":
      case "oil":
        return (StreamInterface) unit.getClass().getMethod("getOilOutStream").invoke(unit);
      case "waterout":
      case "water":
        return (StreamInterface) unit.getClass().getMethod("getWaterOutStream").invoke(unit);
      case "out":
      case "outstream":
      case "outlet":
      default:
        // Handle legacy indexed split aliases: "splitStream_0", "splitStream_1", etc.
        if (port.startsWith("splitstream_") && port.length() > 12) {
          try {
            int idx = Integer.parseInt(port.substring(12));
            return (StreamInterface) unit.getClass().getMethod("getSplitStream", int.class).invoke(unit, idx);
          } catch (NumberFormatException nfe) {
            // fall through to default outlet
          }
        }
        // Handle indexed split streams: "split0", "split1", etc.
        if (port.startsWith("split") && port.length() > 5) {
          try {
            int idx = Integer.parseInt(port.substring(5));
            return (StreamInterface) unit.getClass().getMethod("getSplitStream", int.class).invoke(unit, idx);
          } catch (NumberFormatException nfe) {
            // fall through to default outlet
          }
        }
        // Handle indexed HeatExchanger ports emitted by JsonProcessExporter:
        // "outlet1", "outlet2", etc. Plain "outlet" remains the first outlet.
        if (port.startsWith("outlet") && port.length() > 6) {
          try {
            int idx = Integer.parseInt(port.substring(6));
            if (unit instanceof HeatExchanger) {
              return ((HeatExchanger) unit).getOutStream(idx);
            }
          } catch (NumberFormatException nfe) {
            // fall through to default outlet
          }
        }
        // Handle indexed HeatExchanger ports: "hx0", "hx1", etc.
        if (port.startsWith("hx") && port.length() > 2) {
          try {
            int idx = Integer.parseInt(port.substring(2));
            if (unit instanceof HeatExchanger) {
              return ((HeatExchanger) unit).getOutStream(idx);
            }
          } catch (NumberFormatException nfe) {
            // fall through to default outlet
          }
        }
        // Handle HeatExchanger which uses getOutStream(int) instead of
        // getOutletStream()
        if (unit instanceof HeatExchanger) {
          return ((HeatExchanger) unit).getOutStream(0);
        }
        return (StreamInterface) unit.getClass().getMethod("getOutletStream").invoke(unit);
      }
    } catch (NoSuchMethodException e) {
      // Fallback chain: getOutStream(int) -> getOutletStreams().get(0) ->
      // getOutStream()
      try {
        return (StreamInterface) unit.getClass().getMethod("getOutStream", int.class).invoke(unit, 0);
      } catch (Exception ex2) {
        try {
          List<StreamInterface> outlets = unit.getOutletStreams();
          if (outlets != null && !outlets.isEmpty()) {
            return outlets.get(0);
          }
        } catch (Exception ex3) {
          // ignore
        }
        try {
          return (StreamInterface) unit.getClass().getMethod("getOutStream").invoke(unit);
        } catch (Exception ex4) {
          return null;
        }
      }
    } catch (Exception e) {
      return null;
    }
  }

  /**
   * Wires an inlet stream from a named reference to a target equipment unit.
   *
   * <p>
   * Resolves the stream reference by name and connects it to the target unit.
   * </p>
   *
   * @param targetUnitName the name of the equipment to wire the inlet to
   * @param sourceRef the stream reference (e.g., "feed", "HP Sep.gasOut")
   * @return true if wiring succeeded, false if source or target not found
   */
  public boolean wireStream(String targetUnitName, String sourceRef) {
    ProcessEquipmentInterface target = getUnit(targetUnitName);
    if (target == null) {
      logger.warn("wireStream: target unit '{}' not found", targetUnitName);
      return false;
    }

    StreamInterface stream = resolveStreamReference(sourceRef);
    if (stream == null) {
      logger.warn("wireStream: source reference '{}' could not be resolved", sourceRef);
      return false;
    }

    try {
      java.lang.reflect.Method setInlet = target.getClass().getMethod("setInletStream", StreamInterface.class);
      setInlet.invoke(target, stream);
      return true;
    } catch (NoSuchMethodException e) {
      try {
        java.lang.reflect.Method addStream = target.getClass().getMethod("addStream", StreamInterface.class);
        addStream.invoke(target, stream);
        return true;
      } catch (Exception ex) {
        logger.warn("wireStream: cannot set inlet on '{}': {}", targetUnitName, ex.getMessage());
        return false;
      }
    } catch (Exception e) {
      logger.warn("wireStream: error wiring '{}' to '{}': {}", sourceRef, targetUnitName, e.getMessage());
      return false;
    }
  }

  /**
   * getBottleneck.
   *
   * <p>
   * Identifies the equipment with the highest capacity utilization. This method checks both:
   * </p>
   * <ul>
   * <li>Traditional capacity: {@code getCapacityDuty() / getCapacityMax()}</li>
   * <li>Multi-constraint capacity: Equipment implementing
   * {@link neqsim.process.equipment.capacity.CapacityConstrainedEquipment}</li>
   * </ul>
   *
   * @return a {@link neqsim.process.equipment.ProcessEquipmentInterface} object representing the bottleneck, or null if
   * no equipment has capacity defined
   */
  public ProcessEquipmentInterface getBottleneck() {
    ProcessEquipmentInterface bottleneck = null;
    double maxUtilization = 0.0;

    for (ProcessEquipmentInterface unit : unitOperations) {
      double utilization = 0.0;

      // Check if equipment implements CapacityConstrainedEquipment (multi-constraint)
      if (unit instanceof neqsim.process.equipment.capacity.CapacityConstrainedEquipment) {
        neqsim.process.equipment.capacity.CapacityConstrainedEquipment constrained = (neqsim.process.equipment.capacity.CapacityConstrainedEquipment) unit;
        utilization = constrained.getMaxUtilization();
      } else {
        // Fall back to traditional single capacity metric
        double capacity = unit.getCapacityMax();
        double duty = unit.getCapacityDuty();
        if (capacity > 1e-12) {
          utilization = duty / capacity;
        }
      }

      if (!Double.isNaN(utilization) && !Double.isInfinite(utilization) && utilization > maxUtilization) {
        maxUtilization = utilization;
        bottleneck = unit;
      }
    }
    return bottleneck;
  }

  /**
   * Gets the utilization ratio of the bottleneck equipment.
   *
   * @return utilization as fraction (1.0 = 100%), or 0.0 if no bottleneck found
   */
  public double getBottleneckUtilization() {
    ProcessEquipmentInterface bottleneck = getBottleneck();
    if (bottleneck == null) {
      return 0.0;
    }

    if (bottleneck instanceof neqsim.process.equipment.capacity.CapacityConstrainedEquipment) {
      return ((neqsim.process.equipment.capacity.CapacityConstrainedEquipment) bottleneck).getMaxUtilization();
    }

    double capacity = bottleneck.getCapacityMax();
    if (capacity > 1e-12) {
      return bottleneck.getCapacityDuty() / capacity;
    }
    return 0.0;
  }

  // ============ GRAPH-BASED PROCESS REPRESENTATION ============

  /**
   * Builds an explicit graph representation of this process system.
   *
   * <p>
   * The graph representation enables:
   * <ul>
   * <li>Automatic detection of calculation order (derived from topology, not insertion order)</li>
   * <li>Partitioning for parallel execution</li>
   * <li>AI agents to reason about flowsheet structure</li>
   * <li>Cycle detection for recycle handling</li>
   * <li>Graph neural network compatible representation</li>
   * </ul>
   *
   * <p>
   * Example usage:
   *
   * <pre>
   * ProcessSystem system = new ProcessSystem();
   * // ... add units ...
   * ProcessGraph graph = system.buildGraph();
   *
   * // Get topology-based calculation order
   * List&lt;ProcessEquipmentInterface&gt; order = graph.getCalculationOrder();
   *
   * // Partition for parallel execution
   * ProcessGraph.ParallelPartition partition = graph.partitionForParallelExecution();
   * </pre>
   *
   * @return the process graph
   * @see ProcessGraph
   * @see ProcessGraphBuilder
   */
  public ProcessGraph buildGraph() {
    if (cachedGraph == null || graphDirty) {
      cachedGraph = ProcessGraphBuilder.buildGraph(this);
      graphDirty = false;
    }
    return cachedGraph;
  }

  /**
   * Forces a rebuild of the process graph on next access.
   *
   * <p>
   * Use this method when you have made structural changes to the process that the automatic detection may have missed
   * (e.g., modifying stream connections directly).
   * </p>
   */
  public void invalidateGraph() {
    structureVersion++;
    graphDirty = true;
    cachedGraph = null;
    cachedParallelPlan = null;
    cachedDataflowPlan = null;
    cachedHybridPlan = null;
    cachedHasAdjusters = null;
    cachedHasRecycles = null;
    cachedAutoLowFlowUnits = null;
    cachedAutoTuningRecycles = null;
    cachedHasCalculators = null;
    cachedHasMultiInput = null;
  }

  /**
   * Invalidates all structure-derived caches in a single call. Equivalent to {@link #invalidateGraph()} but named to
   * reflect the general contract: any mutation of {@code unitOperations} (add/remove/replace/clear) MUST call this
   * method. Keeping the invalidation in one place prevents the common bug of adding a new cache field and forgetting to
   * clear it at one of the mutation sites.
   */
  private void invalidateStructureCaches() {
    cachedSuccessfulRunStatuses = null;
    invalidateGraph();
  }

  /**
   * Returns the current topology version for this process system.
   *
   * <p>
   * The value increments whenever topology-derived caches are invalidated, including unit additions and explicit calls
   * to {@link #invalidateGraph()}. Parent {@link ProcessModel}s use this to detect child wiring changes after an area
   * has already been registered.
   * </p>
   *
   * @return monotonic structure version for topology-sensitive caches
   */
  public long getStructureVersion() {
    return structureVersion;
  }

  /**
   * Enable or disable coordinated Broyden acceleration for coupled recycle groups.
   *
   * @param useCoordinatedAcceleration true to apply coordinated acceleration across current-priority recycle loops
   */
  public void setUseCoordinatedRecycleAcceleration(boolean useCoordinatedAcceleration) {
    recycleController.setUseCoordinatedAcceleration(useCoordinatedAcceleration);
  }

  /**
   * Returns whether coordinated recycle acceleration is enabled.
   *
   * @return true if coordinated recycle acceleration is enabled
   */
  public boolean isUseCoordinatedRecycleAcceleration() {
    return recycleController.isUseCoordinatedAcceleration();
  }

  /**
   * Apply an acceleration method to every {@link Recycle} unit in this {@code ProcessSystem}. Convenience wrapper that
   * avoids iterating and configuring each {@code Recycle} individually.
   *
   * <p>
   * Wegstein acceleration (see {@link neqsim.process.equipment.util.AccelerationMethod#WEGSTEIN}) typically reduces
   * outer-loop iteration count by 2-3x on single-variable recycle loops and is a safe default for most flowsheets.
   * Broyden's method is more effective for tightly coupled multi-recycle systems.
   * </p>
   *
   * @param method acceleration method to apply (must not be {@code null})
   * @return number of {@code Recycle} units updated
   */
  public int setRecycleAccelerationMethod(neqsim.process.equipment.util.AccelerationMethod method) {
    if (method == null) {
      throw new IllegalArgumentException("AccelerationMethod must not be null");
    }
    int count = 0;
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof Recycle) {
        ((Recycle) unit).setAccelerationMethod(method);
        count++;
      }
    }
    return count;
  }

  /**
   * Reorder the iterative section so that within each non-trivial SCC the {@link Recycle} units appear <em>after</em>
   * their SCC peers. Relative order of non-Recycle units is preserved exactly (stable), and the position of each SCC
   * block relative to units outside the SCC is preserved (anchored at the first member in insertion order).
   *
   * <p>
   * This is a safe, conservative refinement of the insertion-order iterative section used by {@link #runHybrid(UUID)}.
   * It only moves {@code Recycle} units within their own SCC block, never across SCC boundaries or across non-SCC
   * units, so it cannot change the fixed point of successive substitution. For flowsheets that already follow the
   * common convention of adding {@code Recycle} units last, this method is a no-op.
   * </p>
   *
   * @param iterativeSection insertion-ordered iterative section
   * @return refined list with recycles moved to end of their SCC block
   */
  private List<ProcessEquipmentInterface> reorderRecyclesWithinSCCs(List<ProcessEquipmentInterface> iterativeSection) {
    if (iterativeSection.size() < 2) {
      return iterativeSection;
    }
    neqsim.process.processmodel.graph.ProcessGraph graph = buildGraph();
    if (graph == null) {
      return iterativeSection;
    }
    neqsim.process.processmodel.graph.ProcessGraph.SCCResult sccRes;
    try {
      sccRes = graph.findStronglyConnectedComponents();
    } catch (Exception e) {
      return iterativeSection;
    }
    if (sccRes == null) {
      return iterativeSection;
    }
    // Map equipment -> SCC index (only for non-trivial SCCs, size > 1).
    java.util.Map<ProcessEquipmentInterface, Integer> eqToScc = new java.util.IdentityHashMap<>();
    java.util.List<java.util.List<neqsim.process.processmodel.graph.ProcessNode>> comps = sccRes.getComponents();
    for (int i = 0; i < comps.size(); i++) {
      java.util.List<neqsim.process.processmodel.graph.ProcessNode> scc = comps.get(i);
      if (scc.size() < 2) {
        continue;
      }
      for (neqsim.process.processmodel.graph.ProcessNode n : scc) {
        eqToScc.put(n.getEquipment(), i);
      }
    }
    if (eqToScc.isEmpty()) {
      return iterativeSection;
    }
    // Single pass: for each non-trivial SCC, collect members in insertion
    // order, split into (non-recycles) and (recycles), then re-emit.
    List<ProcessEquipmentInterface> result = new ArrayList<>(iterativeSection.size());
    java.util.Set<Integer> emittedSccs = new java.util.HashSet<>();
    for (int idx = 0; idx < iterativeSection.size(); idx++) {
      ProcessEquipmentInterface unit = iterativeSection.get(idx);
      Integer sccIdx = eqToScc.get(unit);
      if (sccIdx == null) {
        result.add(unit);
        continue;
      }
      if (emittedSccs.contains(sccIdx)) {
        // Already flushed this SCC block when we hit its first member.
        continue;
      }
      emittedSccs.add(sccIdx);
      // Gather all remaining members of this SCC in insertion order.
      List<ProcessEquipmentInterface> nonRecycles = new ArrayList<>();
      List<ProcessEquipmentInterface> recycles = new ArrayList<>();
      for (int j = idx; j < iterativeSection.size(); j++) {
        ProcessEquipmentInterface u = iterativeSection.get(j);
        Integer s = eqToScc.get(u);
        if (s != null && s.equals(sccIdx)) {
          if (u instanceof Recycle) {
            recycles.add(u);
          } else {
            nonRecycles.add(u);
          }
        }
      }
      result.addAll(nonRecycles);
      result.addAll(recycles);
    }
    return result;
  }

  /**
   * Sets whether to use graph-based execution order.
   *
   * <p>
   * When enabled, the run() method will execute units in topological order derived from stream connections rather than
   * the order units were added. This can be safer when unit insertion order doesn't match the physical flow.
   * </p>
   *
   * @param useGraphBased true to use topological execution order, false to use insertion order
   */
  public void setUseGraphBasedExecution(boolean useGraphBased) {
    this.useGraphBasedExecution = useGraphBased;
  }

  /**
   * Returns whether graph-based execution order is enabled.
   *
   * @return true if using topological execution order
   */
  public boolean isUseGraphBasedExecution() {
    return useGraphBasedExecution;
  }

  /**
   * Sets whether to use optimized execution (parallel/hybrid) by default when run() is called.
   *
   * <p>
   * When enabled (default), run() automatically selects the best execution strategy:
   * </p>
   * <ul>
   * <li>For processes WITHOUT recycles: parallel execution for maximum speed (28-57% faster)</li>
   * <li>For processes WITH recycles: hybrid execution - parallel for feed-forward sections, then iterative for recycle
   * sections (28-38% faster)</li>
   * </ul>
   *
   * <p>
   * When disabled, run() uses sequential execution in insertion order (legacy behavior). This may be useful for
   * debugging or when deterministic single-threaded execution is required.
   * </p>
   *
   * @param useOptimized true to use optimized execution (default), false for sequential execution
   */
  public void setUseOptimizedExecution(boolean useOptimized) {
    this.useOptimizedExecution = useOptimized;
  }

  /**
   * Returns whether optimized execution is enabled.
   *
   * <p>
   * When true (default), run() delegates to runOptimized() which automatically selects the best execution strategy
   * based on process topology.
   * </p>
   *
   * @return true if optimized execution is enabled
   */
  public boolean isUseOptimizedExecution() {
    return useOptimizedExecution;
  }

  /**
   * Enable or disable the warm-start K-value path for flash calculations performed during this process system's
   * {@link #run(java.util.UUID)} (and the no-arg {@code run()}).
   *
   * <p>
   * When enabled, {@code ThermodynamicModelSettings.setUseWarmStartKValues(true)} is set on the calling thread for the
   * duration of the run and restored to its prior value in a finally block. This makes every TPflash issued during
   * equipment evaluation re-use the previously converged K-values as the initial estimate rather than seeding from the
   * Wilson correlation on every call. Recycle loops, parametric sweeps, and any flowsheet that re-flashes the same
   * fluid at near-identical conditions typically see 10–20% wall-time reduction with no change to the converged
   * solution. Default is {@code false} (historical behaviour).
   * </p>
   *
   * @param useWarmStart true to enable warm-start K-values during run, false to keep the current thread-local setting
   * unchanged
   */
  public void setUseFlashWarmStart(boolean useWarmStart) {
    this.useFlashWarmStart = useWarmStart;
  }

  /**
   * Returns whether flash warm-start is enabled for this process system's run.
   *
   * @return true if warm-start K-values will be activated for the duration of run
   */
  public boolean isUseFlashWarmStart() {
    return useFlashWarmStart;
  }

  /**
   * Gets the calculation order derived from process topology.
   *
   * <p>
   * This method returns units in the order they should be calculated based on stream connections, not the order they
   * were added to the ProcessSystem. This is safer than relying on insertion order, which can lead to wrong results if
   * units are rearranged or recycles are added late.
   * </p>
   *
   * @return list of equipment in topology-derived calculation order
   */
  public List<ProcessEquipmentInterface> getTopologicalOrder() {
    ProcessGraph graph = buildGraph();
    return graph.getCalculationOrder();
  }

  /**
   * Checks if the process has recycle loops that require iterative solving.
   *
   * @return true if the process contains cycles (recycles)
   */
  public boolean hasRecycleLoops() {
    ProcessGraph graph = buildGraph();
    return graph.hasCycles();
  }

  /**
   * Gets the number of levels for parallel execution.
   *
   * <p>
   * Units at the same level have no dependencies on each other and can be executed in parallel.
   * </p>
   *
   * @return number of parallel execution levels
   */
  public int getParallelLevelCount() {
    ProcessGraph graph = buildGraph();
    return graph.partitionForParallelExecution().getLevelCount();
  }

  /**
   * Gets the maximum parallelism (max units that can run simultaneously).
   *
   * @return maximum number of units that can execute in parallel
   */
  public int getMaxParallelism() {
    ProcessGraph graph = buildGraph();
    return graph.partitionForParallelExecution().getMaxParallelism();
  }

  /**
   * Validates the process structure and returns any issues found.
   *
   * <p>
   * Checks include:
   * <ul>
   * <li>Isolated units (no connections)</li>
   * <li>Duplicate edges</li>
   * <li>Self-loops</li>
   * <li>Unhandled cycles</li>
   * </ul>
   *
   * @return list of validation issues (empty if valid)
   */
  public List<String> validateStructure() {
    ProcessGraph graph = buildGraph();
    return graph.validate();
  }

  /**
   * Gets a summary of the process graph structure.
   *
   * @return summary string with node/edge counts, cycles, parallelism info
   */
  public String getGraphSummary() {
    ProcessGraph graph = buildGraph();
    return graph.getSummary();
  }

  /**
   * Gets the strongly connected components (SCCs) in the process graph.
   *
   * <p>
   * SCCs with more than one unit represent recycle loops that require iterative convergence. This method uses Tarjan's
   * algorithm to identify these components.
   * </p>
   *
   * @return list of SCCs, each containing a list of equipment in that component
   */
  public List<List<ProcessEquipmentInterface>> getRecycleBlocks() {
    ProcessGraph graph = buildGraph();
    ProcessGraph.SCCResult sccResult = graph.findStronglyConnectedComponents();
    List<List<ProcessNode>> recycleLoops = sccResult.getRecycleLoops();

    // Convert from ProcessNode lists to ProcessEquipmentInterface lists
    List<List<ProcessEquipmentInterface>> recycleBlocks = new java.util.ArrayList<>();
    for (List<ProcessNode> loop : recycleLoops) {
      List<ProcessEquipmentInterface> block = new java.util.ArrayList<>();
      for (ProcessNode node : loop) {
        block.add(node.getEquipment());
      }
      recycleBlocks.add(block);
    }
    return recycleBlocks;
  }

  /**
   * Gets the number of recycle blocks (cycles) in the process.
   *
   * @return number of strongly connected components with more than one unit
   */
  public int getRecycleBlockCount() {
    return getRecycleBlocks().size();
  }

  /**
   * Checks if a specific unit is part of a recycle loop.
   *
   * @param unit the unit to check
   * @return true if the unit is in a recycle block
   */
  public boolean isInRecycleLoop(ProcessEquipmentInterface unit) {
    for (List<ProcessEquipmentInterface> block : getRecycleBlocks()) {
      if (block.contains(unit)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Gets a diagnostic report of recycle blocks for debugging.
   *
   * @return formatted string describing each recycle block
   */
  public String getRecycleBlockReport() {
    List<List<ProcessEquipmentInterface>> blocks = getRecycleBlocks();
    if (blocks.isEmpty()) {
      return "No recycle blocks detected in process.";
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Recycle Blocks Report\n");
    sb.append("=====================\n");
    sb.append("Total recycle blocks: ").append(blocks.size()).append("\n\n");

    int blockNum = 1;
    for (List<ProcessEquipmentInterface> block : blocks) {
      sb.append("Block ").append(blockNum++).append(" (").append(block.size()).append(" units):\n");
      for (ProcessEquipmentInterface unit : block) {
        sb.append("  - ").append(unit.getName()).append(" [").append(unit.getClass().getSimpleName()).append("]\n");
      }
      sb.append("\n");
    }
    return sb.toString();
  }

  // ============ DIGITAL TWIN LIFECYCLE & SUSTAINABILITY ============

  /**
   * Exports the current state of this process system for checkpointing or versioning.
   *
   * <p>
   * This method captures all equipment states, fluid compositions, and operating conditions into a serializable format
   * that can be saved to disk, stored in a database, or used for model versioning in digital twin applications.
   * </p>
   *
   * <p>
   * Example usage:
   *
   * <pre>
   * ProcessSystem system = new ProcessSystem();
   * // ... configure and run ...
   * ProcessSystemState state = system.exportState();
   * state.saveToFile("checkpoint_v1.json");
   * </pre>
   *
   * @return the current state as a serializable object
   * @see neqsim.process.processmodel.lifecycle.ProcessSystemState
   */
  public neqsim.process.processmodel.lifecycle.ProcessSystemState exportState() {
    return neqsim.process.processmodel.lifecycle.ProcessSystemState.fromProcessSystem(this);
  }

  /**
   * Exports the current state to a JSON file for versioning or backup.
   *
   * @param filename the file path to save the state
   */
  public void exportStateToFile(String filename) {
    exportState().saveToFile(filename);
  }

  /**
   * Loads process state from a JSON file and applies it to this system.
   *
   * <p>
   * Note: This method updates equipment states but does not recreate equipment. The process structure must match the
   * saved state.
   * </p>
   *
   * @param filename the file path to load state from
   */
  public void loadStateFromFile(String filename) {
    neqsim.process.processmodel.lifecycle.ProcessSystemState state = neqsim.process.processmodel.lifecycle.ProcessSystemState
        .loadFromFile(filename);
    if (state != null) {
      state.applyTo(this);
    }
  }

  // ============ NEQSIM FILE SERIALIZATION ============

  /**
   * Saves this process system to a compressed .neqsim file using XStream serialization.
   *
   * <p>
   * This is the recommended format for production use, providing compact storage with full process state preservation.
   * The file can be loaded with {@link #loadFromNeqsim(String)}.
   * </p>
   *
   * <p>
   * Example usage:
   *
   * <pre>
   * ProcessSystem process = new ProcessSystem();
   * // ... configure and run ...
   * process.saveToNeqsim("my_model.neqsim");
   * </pre>
   *
   * @param filename the file path to save to (recommended extension: .neqsim)
   * @return true if save was successful, false otherwise
   */
  public boolean saveToNeqsim(String filename) {
    return neqsim.util.serialization.NeqSimXtream.saveNeqsim(this, filename);
  }

  /**
   * Loads a process system from a compressed .neqsim file.
   *
   * <p>
   * After loading, the process is automatically run to reinitialize calculations. This ensures the internal state is
   * consistent.
   * </p>
   *
   * <p>
   * Example usage:
   *
   * <pre>
   * ProcessSystem loaded = ProcessSystem.loadFromNeqsim("my_model.neqsim");
   * // Process is already run and ready to use
   * Stream outlet = (Stream) loaded.getUnit("outlet");
   * </pre>
   *
   * @param filename the file path to load from
   * @return the loaded ProcessSystem, or null if loading fails
   */
  public static ProcessSystem loadFromNeqsim(String filename) {
    try {
      Object loaded = neqsim.util.serialization.NeqSimXtream.openNeqsim(filename);
      if (loaded instanceof ProcessSystem) {
        ProcessSystem process = (ProcessSystem) loaded;
        process.run();
        return process;
      } else {
        logger
            .error("Loaded object is not a ProcessSystem: " + (loaded != null ? loaded.getClass().getName() : "null"));
        return null;
      }
    } catch (java.io.IOException e) {
      logger.error("Failed to load process from file: " + filename, e);
      return null;
    }
  }

  /**
   * Saves the current state to a file with automatic format detection.
   *
   * <p>
   * File format is determined by extension:
   * <ul>
   * <li>.neqsim → XStream compressed XML (full serialization)</li>
   * <li>.json → JSON state (lightweight, Git-friendly)</li>
   * <li>other → Java binary serialization (legacy)</li>
   * </ul>
   *
   * @param filename the file path to save to
   * @return true if save was successful
   */
  public boolean saveAuto(String filename) {
    String lowerName = filename.toLowerCase();
    if (lowerName.endsWith(".neqsim")) {
      return saveToNeqsim(filename);
    } else if (lowerName.endsWith(".json")) {
      try {
        exportStateToFile(filename);
        return true;
      } catch (Exception e) {
        logger.error("Failed to save JSON state: " + filename, e);
        return false;
      }
    } else {
      try {
        save(filename);
        return true;
      } catch (Exception e) {
        logger.error("Failed to save process: " + filename, e);
        return false;
      }
    }
  }

  /**
   * Loads a process system from a file with automatic format detection.
   *
   * <p>
   * File format is determined by extension:
   * <ul>
   * <li>.neqsim → XStream compressed XML</li>
   * <li>other → Java binary serialization (legacy)</li>
   * </ul>
   *
   * @param filename the file path to load from
   * @return the loaded ProcessSystem, or null if loading fails
   */
  public static ProcessSystem loadAuto(String filename) {
    String lowerName = filename.toLowerCase();
    if (lowerName.endsWith(".neqsim")) {
      return loadFromNeqsim(filename);
    } else {
      return open(filename);
    }
  }

  /**
   * Calculates current emissions from all equipment in this process system.
   *
   * <p>
   * Tracks CO2-equivalent emissions from:
   * <ul>
   * <li>Flares (combustion emissions)</li>
   * <li>Furnaces and burners</li>
   * <li>Compressors (electricity-based, using grid emission factor)</li>
   * <li>Pumps (electricity-based)</li>
   * <li>Heaters and coolers (if fuel-fired or electric)</li>
   * </ul>
   *
   * <p>
   * Example usage:
   *
   * <pre>
   * ProcessSystem system = new ProcessSystem();
   * // ... configure and run ...
   * EmissionsReport report = system.getEmissions();
   * System.out.println("Total CO2e: " + report.getTotalCO2e("kg/hr") + " kg/hr");
   * report.exportToCSV("emissions_report.csv");
   * </pre>
   *
   * @return emissions report with breakdown by equipment and category
   * @see neqsim.process.sustainability.EmissionsTracker
   */
  public neqsim.process.sustainability.EmissionsTracker.EmissionsReport getEmissions() {
    neqsim.process.sustainability.EmissionsTracker tracker = new neqsim.process.sustainability.EmissionsTracker(this);
    return tracker.calculateEmissions();
  }

  /**
   * Calculates emissions using a custom grid emission factor.
   *
   * <p>
   * Different regions have different electricity grid carbon intensities. Use this method to apply location-specific
   * emission factors.
   * </p>
   *
   * @param gridEmissionFactor kg CO2 per kWh of electricity (e.g., 0.05 for Norway, 0.4 for global average)
   * @return emissions report with equipment breakdown
   */
  public neqsim.process.sustainability.EmissionsTracker.EmissionsReport getEmissions(double gridEmissionFactor) {
    neqsim.process.sustainability.EmissionsTracker tracker = new neqsim.process.sustainability.EmissionsTracker(this);
    tracker.setGridEmissionFactor(gridEmissionFactor);
    return tracker.calculateEmissions();
  }

  /**
   * Gets total CO2-equivalent emissions from this process in kg/hr.
   *
   * <p>
   * This is a convenience method for quick emission checks. For detailed breakdown, use {@link #getEmissions()}.
   * </p>
   *
   * @return total CO2e emissions in kg/hr
   */
  public double getTotalCO2Emissions() {
    return getEmissions().getTotalCO2e("kg/hr");
  }

  // ============ BATCH STUDY & OPTIMIZATION ============

  /**
   * Creates a batch study builder for running parallel parameter studies on this process.
   *
   * <p>
   * Batch studies allow exploring the design space by running many variations of this process in parallel. Useful for
   * concept screening, sensitivity analysis, and optimization.
   * </p>
   *
   * <p>
   * Example usage:
   *
   * <pre>
   * BatchStudy study = system.createBatchStudy().addParameter("separator1", "pressure", 30.0, 50.0, 70.0)
   *     .addParameter("compressor1", "outletPressure", 80.0, 100.0, 120.0).addObjective("totalPower", true) // minimize
   *     .withParallelism(4).build();
   * BatchStudyResult result = study.run();
   * </pre>
   *
   * @return a new batch study builder configured for this process
   * @see neqsim.process.util.optimizer.BatchStudy
   */
  public neqsim.process.util.optimizer.BatchStudy.Builder createBatchStudy() {
    return neqsim.process.util.optimizer.BatchStudy.builder(this);
  }

  // ============ SAFETY SCENARIO GENERATION ============

  /**
   * Generates automatic safety scenarios based on equipment failure modes.
   *
   * <p>
   * This method analyzes the process structure and generates scenarios for common failure modes such as:
   * <ul>
   * <li>Cooling system failure</li>
   * <li>Valve stuck open/closed</li>
   * <li>Compressor/pump trips</li>
   * <li>Power failure</li>
   * <li>Blocked outlets</li>
   * </ul>
   *
   * <p>
   * Example usage:
   *
   * <pre>
   * List&lt;ProcessSafetyScenario&gt; scenarios = system.generateSafetyScenarios();
   * for (ProcessSafetyScenario scenario : scenarios) {
   *   scenario.applyTo(system.copy());
   *   system.run();
   *   // Check for dangerous conditions
   * }
   * </pre>
   *
   * @return list of safety scenarios for this process
   * @see neqsim.process.safety.scenario.AutomaticScenarioGenerator
   */
  public List<neqsim.process.safety.ProcessSafetyScenario> generateSafetyScenarios() {
    neqsim.process.safety.scenario.AutomaticScenarioGenerator generator = new neqsim.process.safety.scenario.AutomaticScenarioGenerator(
        this);
    return generator.enableAllFailureModes().generateSingleFailures();
  }

  /**
   * Generates combination failure scenarios (multiple simultaneous failures).
   *
   * <p>
   * This is useful for analyzing cascading failures and common-cause scenarios.
   * </p>
   *
   * @param maxSimultaneousFailures maximum number of failures to combine (2-3 recommended)
   * @return list of combination scenarios
   */
  public List<neqsim.process.safety.ProcessSafetyScenario> generateCombinationScenarios(int maxSimultaneousFailures) {
    neqsim.process.safety.scenario.AutomaticScenarioGenerator generator = new neqsim.process.safety.scenario.AutomaticScenarioGenerator(
        this);
    return generator.enableAllFailureModes().generateCombinations(maxSimultaneousFailures);
  }

  // ============ DIAGRAM EXPORT ============

  /**
   * Exports the process as a DOT format diagram string.
   *
   * <p>
   * Generates a professional oil &amp; gas style process flow diagram (PFD) following industry conventions:
   * </p>
   * <ul>
   * <li>Gravity logic - Gas equipment at top, liquid at bottom</li>
   * <li>Phase-aware styling - Streams colored by vapor/liquid fraction</li>
   * <li>Separator semantics - Gas exits top, liquid exits bottom</li>
   * <li>Equipment shapes matching P&amp;ID symbols</li>
   * </ul>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * String dot = process.toDOT();
   * Files.writeString(Path.of("process.dot"), dot);
   * // Render with: dot -Tsvg process.dot -o process.svg
   * </pre>
   *
   * @return Graphviz DOT format string
   * @see neqsim.process.processmodel.diagram.ProcessDiagramExporter
   */
  public String toDOT() {
    return new neqsim.process.processmodel.diagram.ProcessDiagramExporter(this).toDOT();
  }

  /**
   * Exports the process as a DOT format diagram with specified detail level.
   *
   * @param detailLevel the level of detail to include (CONCEPTUAL, ENGINEERING, DEBUG)
   * @return Graphviz DOT format string
   * @see neqsim.process.processmodel.diagram.DiagramDetailLevel
   */
  public String toDOT(neqsim.process.processmodel.diagram.DiagramDetailLevel detailLevel) {
    return new neqsim.process.processmodel.diagram.ProcessDiagramExporter(this).setDetailLevel(detailLevel).toDOT();
  }

  /**
   * Renders the process diagram to an SVG string.
   *
   * <p>
   * This convenience method is intended for notebooks and web applications that want to display a professional process
   * flow diagram inline. Graphviz (dot) must be installed and available in PATH.
   * </p>
   *
   * @return rendered SVG document as a UTF-8 string
   * @throws java.io.IOException if Graphviz is unavailable or rendering fails
   * @see neqsim.process.processmodel.diagram.ProcessDiagramExporter#toSVG()
   */
  public String toSVG() throws java.io.IOException {
    return new neqsim.process.processmodel.diagram.ProcessDiagramExporter(this).toSVG();
  }

  /**
   * Creates a diagram exporter for this process with full configuration options.
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * process.createDiagramExporter().setTitle("Gas Processing Plant").setDetailLevel(DiagramDetailLevel.ENGINEERING)
   *     .setVerticalLayout(true).exportSVG(Path.of("diagram.svg"));
   * </pre>
   *
   * @return a new ProcessDiagramExporter configured for this process
   * @see neqsim.process.processmodel.diagram.ProcessDiagramExporter
   */
  public neqsim.process.processmodel.diagram.ProcessDiagramExporter createDiagramExporter() {
    return new neqsim.process.processmodel.diagram.ProcessDiagramExporter(this);
  }

  /**
   * Exports the process diagram to SVG format.
   *
   * <p>
   * Requires Graphviz (dot) to be installed and available in PATH.
   * </p>
   *
   * @param path the output file path
   * @throws java.io.IOException if export fails
   */
  public void exportDiagramSVG(java.nio.file.Path path) throws java.io.IOException {
    new neqsim.process.processmodel.diagram.ProcessDiagramExporter(this).exportSVG(path);
  }

  /**
   * Exports the process diagram to PNG format.
   *
   * <p>
   * Requires Graphviz (dot) to be installed and available in PATH.
   * </p>
   *
   * @param path the output file path
   * @throws java.io.IOException if export fails
   */
  public void exportDiagramPNG(java.nio.file.Path path) throws java.io.IOException {
    new neqsim.process.processmodel.diagram.ProcessDiagramExporter(this).exportPNG(path);
  }

  // ==================== Capacity Constraint Methods ====================

  /**
   * Enables or disables capacity analysis for all equipment in this process system.
   *
   * <p>
   * This is a convenience method that applies the setting to all equipment that extends
   * {@link ProcessEquipmentBaseClass}. When disabled, equipment is excluded from:
   * <ul>
   * <li>System bottleneck detection ({@code findBottleneck()})</li>
   * <li>Capacity utilization summaries ({@code getCapacityUtilizationSummary()})</li>
   * <li>Equipment near capacity lists ({@code getEquipmentNearCapacityLimit()})</li>
   * <li>Optimization constraint checking</li>
   * </ul>
   *
   * @param enabled true to enable capacity analysis for all equipment, false to disable
   * @return the number of equipment items that were updated
   */
  public int setCapacityAnalysisEnabled(boolean enabled) {
    int count = 0;
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof ProcessEquipmentBaseClass) {
        ((ProcessEquipmentBaseClass) unit).setCapacityAnalysisEnabled(enabled);
        count++;
      }
    }
    return count;
  }

  /**
   * Gets all capacity-constrained equipment in the process.
   *
   * <p>
   * Returns equipment that implements the CapacityConstrainedEquipment interface, such as separators, compressors,
   * pumps, etc.
   * </p>
   *
   * @return list of capacity-constrained equipment
   */
  public java.util.List<neqsim.process.equipment.capacity.CapacityConstrainedEquipment> getConstrainedEquipment() {
    java.util.List<neqsim.process.equipment.capacity.CapacityConstrainedEquipment> result = new java.util.ArrayList<>();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof neqsim.process.equipment.capacity.CapacityConstrainedEquipment) {
        result.add((neqsim.process.equipment.capacity.CapacityConstrainedEquipment) unit);
      }
    }
    return result;
  }

  /**
   * Finds the process bottleneck with detailed constraint information.
   *
   * <p>
   * This method extends {@link #getBottleneck()} by returning detailed information about which specific constraint is
   * limiting the bottleneck equipment. Uses the universal constraint API on {@link ProcessEquipmentInterface} so ALL
   * equipment types are checked, not just those implementing CapacityConstrainedEquipment.
   * </p>
   *
   * <p>
   * For simple bottleneck detection without constraint details, use {@link #getBottleneck()}.
   * </p>
   *
   * @return BottleneckResult containing the bottleneck equipment, limiting constraint, and utilization; returns empty
   * result if no constrained equipment found
   * @see #getBottleneck()
   */
  public neqsim.process.equipment.capacity.BottleneckResult findBottleneck() {
    ProcessEquipmentInterface bottleneckEquipment = null;
    neqsim.process.equipment.capacity.CapacityConstraint limitingConstraint = null;
    double maxUtil = 0.0;

    for (ProcessEquipmentInterface unit : unitOperations) {
      // Skip equipment with capacity analysis disabled
      if (unit instanceof ProcessEquipmentBaseClass
          && !((ProcessEquipmentBaseClass) unit).isCapacityAnalysisEnabled()) {
        continue;
      }
      neqsim.process.equipment.capacity.CapacityConstraint constraint = unit.getBottleneckConstraint();
      if (constraint != null && constraint.isEnabled()) {
        double util = constraint.getUtilization();
        if (!Double.isNaN(util) && util > maxUtil) {
          maxUtil = util;
          bottleneckEquipment = unit;
          limitingConstraint = constraint;
        }
      }
    }

    if (bottleneckEquipment == null) {
      return neqsim.process.equipment.capacity.BottleneckResult.empty();
    }
    return new neqsim.process.equipment.capacity.BottleneckResult(bottleneckEquipment, limitingConstraint, maxUtil);
  }

  /**
   * Checks if any equipment in the process is overloaded (exceeds design capacity).
   *
   * <p>
   * All equipment with capacity constraints is checked, not just those implementing CapacityConstrainedEquipment. Only
   * equipment with capacity analysis enabled is checked.
   * </p>
   *
   * @return true if any equipment has capacity utilization above 100%
   */
  public boolean isAnyEquipmentOverloaded() {
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof ProcessEquipmentBaseClass
          && !((ProcessEquipmentBaseClass) unit).isCapacityAnalysisEnabled()) {
        continue;
      }
      if (unit.isCapacityExceeded()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks if any equipment exceeds a HARD capacity limit.
   *
   * <p>
   * HARD limits represent absolute equipment limits that cannot be exceeded without trip or damage, such as maximum
   * compressor speed or surge limits. All equipment is checked.
   * </p>
   *
   * @return true if any HARD constraint is exceeded
   */
  public boolean isAnyHardLimitExceeded() {
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof ProcessEquipmentBaseClass
          && !((ProcessEquipmentBaseClass) unit).isCapacityAnalysisEnabled()) {
        continue;
      }
      if (unit.isHardLimitExceeded()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Gets a summary of capacity utilization for all equipment with constraints.
   *
   * <p>
   * Returns a map of equipment names to their maximum constraint utilization. Only equipment with capacity analysis
   * enabled and at least one enabled constraint is included.
   * </p>
   *
   * @return map of equipment name to utilization percentage
   */
  public java.util.Map<String, Double> getCapacityUtilizationSummary() {
    java.util.Map<String, Double> summary = new java.util.LinkedHashMap<>();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof ProcessEquipmentBaseClass
          && !((ProcessEquipmentBaseClass) unit).isCapacityAnalysisEnabled()) {
        continue;
      }
      double util = unit.getMaxUtilization();
      if (!Double.isNaN(util) && util > 0.0) {
        summary.put(unit.getName(), util * 100.0);
      }
    }
    return summary;
  }

  /**
   * Gets equipment that is near its capacity limit (above warning threshold).
   *
   * <p>
   * Returns equipment where at least one constraint is above its warning threshold (typically 90% of design). All
   * equipment is checked.
   * </p>
   *
   * @return list of equipment names that are near capacity limits
   */
  public java.util.List<String> getEquipmentNearCapacityLimit() {
    java.util.List<String> nearLimit = new java.util.ArrayList<>();
    for (ProcessEquipmentInterface unit : unitOperations) {
      if (unit instanceof ProcessEquipmentBaseClass
          && !((ProcessEquipmentBaseClass) unit).isCapacityAnalysisEnabled()) {
        continue;
      }
      if (unit.isNearCapacityLimit()) {
        nearLimit.add(unit.getName());
      }
    }
    return nearLimit;
  }

  /**
   * Disables all capacity constraints on all equipment in the process system.
   *
   * <p>
   * Use this for what-if scenarios where you want to ignore capacity limits and see what the process would do without
   * constraints. To re-enable, call {@link #enableAllConstraints()}.
   * </p>
   *
   * <p>
   * This method also sets {@code capacityAnalysisEnabled = false} on each equipment, which prevents the optimizer from
   * using fallback capacity rules for equipment types.
   * </p>
   *
   * @return the total number of constraints that were disabled
   */
  public int disableAllConstraints() {
    int totalCount = 0;
    for (neqsim.process.equipment.capacity.CapacityConstrainedEquipment equip : getConstrainedEquipment()) {
      totalCount += equip.disableAllConstraints();
      equip.setCapacityAnalysisEnabled(false);
    }
    return totalCount;
  }

  /**
   * Enables all capacity constraints on all equipment in the process system.
   *
   * <p>
   * Re-enables all constraints that were previously disabled. This restores normal capacity analysis mode for the
   * entire process.
   * </p>
   *
   * <p>
   * This method also sets {@code capacityAnalysisEnabled = true} on each equipment.
   * </p>
   *
   * @return the total number of constraints that were enabled
   */
  public int enableAllConstraints() {
    int totalCount = 0;
    for (neqsim.process.equipment.capacity.CapacityConstrainedEquipment equip : getConstrainedEquipment()) {
      equip.setCapacityAnalysisEnabled(true);
      totalCount += equip.enableAllConstraints();
    }
    return totalCount;
  }

  /**
   * Builds a stable, machine-readable utilization observation for this process system as a
   * {@link com.google.gson.JsonArray}.
   *
   * <p>
   * The snapshot is <b>side-effect free</b> &mdash; it does not call {@link #run()} and only reads already-computed
   * capacity utilization from each unit's {@link neqsim.process.equipment.capacity.CapacityConstraint constraints}. It
   * is intended as the observation vector for machine-learning / reinforcement-learning optimization loops, paired with
   * {@link neqsim.process.automation.ProcessAutomation#evaluate} (action + reward). Units are emitted in insertion
   * order so the observation vector is deterministic across calls.
   * </p>
   *
   * @param areaLabel optional area name to attach to each unit (use {@code null} for a single, non-area-qualified
   * process system)
   * @return a JSON array of per-unit utilization objects
   */
  com.google.gson.JsonArray buildUtilizationUnitsJson(String areaLabel) {
    com.google.gson.JsonArray unitsArr = new com.google.gson.JsonArray();
    for (ProcessEquipmentInterface unit : getUnitOperations()) {
      com.google.gson.JsonObject u = new com.google.gson.JsonObject();
      if (areaLabel != null) {
        u.addProperty("area", areaLabel);
      }
      u.addProperty("name", unit.getName());
      u.addProperty("type", unit.getClass().getSimpleName());

      boolean analysisEnabled = !(unit instanceof ProcessEquipmentBaseClass)
          || ((ProcessEquipmentBaseClass) unit).isCapacityAnalysisEnabled();
      u.addProperty("capacityAnalysisEnabled", analysisEnabled);

      double maxUtil = 0.0;
      String limitingConstraint = null;
      boolean feasible = true;
      boolean hardLimitExceeded = false;
      boolean hasEnabledConstraint = false;
      com.google.gson.JsonArray constraintsArr = new com.google.gson.JsonArray();
      if (analysisEnabled) {
        try {
          maxUtil = unit.getMaxUtilization();
        } catch (Exception e) {
          maxUtil = 0.0;
        }
        try {
          neqsim.process.equipment.capacity.CapacityConstraint bottleneck = unit.getBottleneckConstraint();
          if (bottleneck != null) {
            limitingConstraint = bottleneck.getName();
          }
        } catch (Exception e) {
          // no limiting constraint available
        }
        try {
          feasible = !unit.isCapacityExceeded();
        } catch (Exception e) {
          feasible = true;
        }
        try {
          hardLimitExceeded = unit.isHardLimitExceeded();
        } catch (Exception e) {
          hardLimitExceeded = false;
        }
        try {
          for (neqsim.process.equipment.capacity.CapacityConstraint c : unit.getCapacityConstraints().values()) {
            com.google.gson.JsonObject co = new com.google.gson.JsonObject();
            co.addProperty("name", c.getName());
            double cu = c.getUtilization();
            co.addProperty("utilization", cu);
            co.addProperty("utilizationPercent", cu * 100.0);
            co.addProperty("current", c.getCurrentValue());
            co.addProperty("design", c.getDisplayDesignValue());
            co.addProperty("applicableLimit", c.getApplicableLimit());
            co.addProperty("applicableLimitRole", c.getApplicableLimitRole().name());
            co.addProperty("applicableLimitSource", c.getApplicableLimitSource().name());
            co.addProperty("applicableLimitSourceReference", c.getApplicableLimitSourceReference());
            co.addProperty("basis", c.getBasis());
            if (c.hasOperatingLimit()) {
              co.addProperty("operatingLimit", c.getOperatingLimit());
              co.addProperty("operatingLimitSource", c.getOperatingLimitSource().name());
              co.addProperty("operatingLimitSourceReference", c.getOperatingLimitSourceReference());
              if (c.hasOperatingLimitConfidence()) {
                co.addProperty("operatingLimitConfidence", c.getOperatingLimitConfidence());
              }
              if (c.hasOperatingLimitValidityRange()) {
                co.addProperty("operatingLimitValidityMinimum", c.getOperatingLimitValidityMinimum());
                co.addProperty("operatingLimitValidityMaximum", c.getOperatingLimitValidityMaximum());
              }
            }
            if (c.getUnit() != null) {
              co.addProperty("unit", c.getUnit());
            }
            boolean enabled = c.isEnabled();
            hasEnabledConstraint |= enabled && Double.isFinite(cu);
            co.addProperty("enabled", enabled);
            co.addProperty("violated", c.isViolated());
            if (c.getDataSource() != null) {
              co.addProperty("dataSource", c.getDataSource());
            }
            if (c.getSource() != null) {
              co.addProperty("source", c.getSource().name());
            }
            if (c.getSourceReference() != null && !c.getSourceReference().trim().isEmpty()) {
              co.addProperty("sourceReference", c.getSourceReference());
            }
            constraintsArr.add(co);
          }
        } catch (Exception e) {
          // skip constraint detail on failure
        }
      }

      // Chartless compressors without a rating are not capacity observations. Preserve the
      // legacy numeric field for callers, but do not rank a machine against a missing limit.
      if (unit instanceof neqsim.process.equipment.compressor.Compressor) {
        u.addProperty("capacityAssessmentAvailable", hasEnabledConstraint);
      }
      u.addProperty("maxUtilization", Double.isNaN(maxUtil) ? 0.0 : maxUtil);
      u.addProperty("maxUtilizationPercent", Double.isNaN(maxUtil) ? 0.0 : maxUtil * 100.0);
      if (limitingConstraint != null) {
        u.addProperty("limitingConstraint", limitingConstraint);
      } else {
        u.add("limitingConstraint", com.google.gson.JsonNull.INSTANCE);
      }
      u.addProperty("feasible", feasible);
      u.addProperty("hardLimitExceeded", hardLimitExceeded);

      Double powerKw = readPowerKwSafe(unit);
      if (powerKw != null) {
        u.addProperty("power_kW", powerKw.doubleValue());
      }
      u.add("constraints", constraintsArr);
      unitsArr.add(u);
    }
    return unitsArr;
  }

  /**
   * Reads the shaft power of a unit in kW without throwing, returning {@code null} when the unit has no meaningful
   * power reading.
   *
   * @param unit the equipment to read power from
   * @return power in kW, or {@code null} if not applicable / unavailable
   */
  private Double readPowerKwSafe(ProcessEquipmentInterface unit) {
    try {
      if (unit instanceof neqsim.process.equipment.compressor.Compressor) {
        return Double.valueOf(((neqsim.process.equipment.compressor.Compressor) unit).getPower("kW"));
      }
      if (unit instanceof neqsim.process.equipment.pump.Pump) {
        return Double.valueOf(((neqsim.process.equipment.pump.Pump) unit).getPower("kW"));
      }
      if (unit instanceof SubseaBooster) {
        return Double.valueOf(((SubseaBooster) unit).getPower("kW"));
      }
    } catch (Exception e) {
      return null;
    }
    return null;
  }

  /**
   * Returns a stable, side-effect-free JSON utilization snapshot of every unit in this process system.
   *
   * <p>
   * This is the recommended observation endpoint for machine-learning / reinforcement-learning optimization loops. It
   * reports, for every unit, the maximum capacity utilization, the limiting constraint name, a per-constraint
   * breakdown, feasibility, and (for compressors and pumps) the shaft power. The process-wide {@code bottleneck} and
   * {@code anyOverloaded} flags summarise the whole flowsheet. Schema is versioned by {@code schemaVersion} ("1.0").
   * </p>
   *
   * <p>
   * The method does <b>not</b> run the flowsheet; call {@link #run()} (or
   * {@link neqsim.process.automation.ProcessAutomation#evaluate}) first so the reported utilization reflects the latest
   * setpoints.
   * </p>
   *
   * @return JSON string {@code {schemaVersion, name, units:[...], bottleneck:{...}, anyOverloaded,
   * anyHardLimitExceeded}}
   */
  public String getUtilizationSnapshotJson() {
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", "1.0");
    if (getName() != null) {
      root.addProperty("name", getName());
    }
    root.add("units", buildUtilizationUnitsJson(null));

    neqsim.process.equipment.capacity.BottleneckResult bottleneck = findBottleneck();
    com.google.gson.JsonObject bn = new com.google.gson.JsonObject();
    if (bottleneck != null && bottleneck.getEquipment() != null) {
      bn.addProperty("name", bottleneck.getEquipment().getName());
      bn.addProperty("utilization", bottleneck.getUtilization());
      bn.addProperty("utilizationPercent", bottleneck.getUtilization() * 100.0);
      if (bottleneck.getConstraint() != null) {
        bn.addProperty("limitingConstraint", bottleneck.getConstraint().getName());
      }
      root.add("bottleneck", bn);
    } else {
      root.add("bottleneck", com.google.gson.JsonNull.INSTANCE);
    }
    root.addProperty("anyOverloaded", isAnyEquipmentOverloaded());
    root.addProperty("anyHardLimitExceeded", isAnyHardLimitExceeded());
    return root.toString();
  }

  // ==========================================================================
  // AUTO-SIZING METHODS
  // ==========================================================================

  /**
   * Automatically sizes all equipment in the process system that implements AutoSizeable.
   *
   * <p>
   * This method iterates through all unit operations and calls autoSize() on each one that implements the
   * {@link neqsim.process.design.AutoSizeable} interface. Equipment dimensions are calculated based on current flow
   * conditions, so the process should be run before calling this method.
   * </p>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * processSystem.run(); // Run first to establish flow conditions
   * int sized = processSystem.autoSizeEquipment(); // Size all equipment
   * processSystem.run(); // Run again to update calculations with new dimensions
   * </pre>
   *
   * @return the number of equipment items that were auto-sized
   */
  public int autoSizeEquipment() {
    return autoSizeEquipment(1.2);
  }

  /**
   * Automatically sizes all equipment in the process system with specified safety factor.
   *
   * <p>
   * This method iterates through all unit operations and calls autoSize() on each one that implements the
   * {@link neqsim.process.design.AutoSizeable} interface. Equipment dimensions are calculated based on current flow
   * conditions, so the process should be run before calling this method.
   * </p>
   *
   * @param safetyFactor multiplier for design capacity, typically 1.1-1.3 (10-30% over design)
   * @return the number of equipment items that were auto-sized
   */
  public int autoSizeEquipment(double safetyFactor) {
    int count = 0;
    for (ProcessEquipmentInterface equipment : unitOperations) {
      if (equipment instanceof neqsim.process.design.AutoSizeable) {
        ((neqsim.process.design.AutoSizeable) equipment).autoSize(safetyFactor);
        count++;
      }
    }
    return count;
  }

  /**
   * Automatically sizes all equipment using company-specific design standards.
   *
   * <p>
   * This method applies design rules from the specified company's technical requirements (TR) documents. The standards
   * are loaded from the NeqSim design database.
   * </p>
   *
   * @param companyStandard company name (e.g., "Equinor", "Shell", "TotalEnergies")
   * @param trDocument TR document reference (e.g., "TR2000", "DEP-31.38.01.11")
   * @return the number of equipment items that were auto-sized
   */
  public int autoSizeEquipment(String companyStandard, String trDocument) {
    int count = 0;
    for (ProcessEquipmentInterface equipment : unitOperations) {
      if (equipment instanceof neqsim.process.design.AutoSizeable) {
        ((neqsim.process.design.AutoSizeable) equipment).autoSize(companyStandard, trDocument);
        count++;
      }
    }
    return count;
  }

  /**
   * Applies mechanical-design-derived capacity constraints to every equipment item in this process system.
   *
   * <p>
   * This is the bulk counterpart of
   * {@link neqsim.process.equipment.ProcessEquipmentInterface#applyMechanicalDesignCapacityConstraints()}. It iterates
   * over all unit operations and, for each, derives capacity constraints from the limits configured on its
   * {@link neqsim.process.mechanicaldesign.MechanicalDesign} (for example {@code setMaxDesignPower},
   * {@code setMaxDesignVolumeFlow}, {@code setMaxDesignDuty}). After this call the limits surface in
   * {@link neqsim.process.equipment.ProcessEquipmentInterface#getMaxUtilization()} and in
   * {@link #getUtilizationSnapshotJson()}.
   * </p>
   *
   * <p>
   * Typical workflow &mdash; size automatically, then light up utilization in one call:
   * </p>
   *
   * <pre>
   * processSystem.run();
   * processSystem.autoSizeEquipment(); // populate maxDesign* limits from flow conditions
   * processSystem.applyMechanicalDesignCapacityConstraints(); // surface them as utilization
   * String snapshot = processSystem.getUtilizationSnapshotJson();
   * </pre>
   *
   * <p>
   * The method is idempotent (derived constraints use stable names) and never throws &mdash; an equipment whose
   * mechanical design cannot be read simply contributes no derived constraints. Call it again whenever design limits or
   * operating conditions change.
   * </p>
   *
   * @return the total number of mechanical-design-derived constraints registered across all equipment
   */
  public int applyMechanicalDesignCapacityConstraints() {
    int count = 0;
    for (ProcessEquipmentInterface equipment : getUnitOperations()) {
      count += equipment.applyMechanicalDesignCapacityConstraints();
    }
    return count;
  }

  /**
   * Applies normalized design capacities to named equipment using the same units and setters as JSON design data.
   *
   * <p>
   * All names, supported properties and finite positive values are validated before any design value is changed. Names
   * refer to direct unit operations and must resolve uniquely. Supported properties are those documented by
   * {@link EquipmentDesignData}. Supplied values replace earlier values; omitted properties remain unchanged. The
   * method does not run the process, size equipment or register generic mechanical-design constraints.
   * </p>
   *
   * <p>
   * This strict Java/JPype entry point differs from advisory JSON building, which reports missing or unsupported
   * equipment and continues. Validation errors here throw before application. Unexpected equipment setter failures
   * during application are propagated and are not rolled back.
   * </p>
   *
   * @param designCapacities map from equipment name to normalized numeric capacity properties
   * @return application reports in equipment-name order
   * @throws IllegalArgumentException if a target or property is missing, ambiguous, unsupported or invalid
   */
  public Map<String, EquipmentDesignData.ApplyResult> applyDesignCapacities(
      Map<String, Map<String, Object>> designCapacities) {
    return applyDesignCapacitiesJson(prepareDesignCapacities(designCapacities));
  }

  /**
   * Validates and snapshots a design-capacity map without changing equipment.
   *
   * @param designCapacities normalized capacity properties keyed by direct equipment name
   * @return validated JSON in deterministic name and property order
   */
  com.google.gson.JsonObject prepareDesignCapacities(Map<String, Map<String, Object>> designCapacities) {
    if (designCapacities == null) {
      throw new IllegalArgumentException("Design capacities must not be null");
    }
    for (String name : designCapacities.keySet()) {
      if (name == null || name.trim().isEmpty()) {
        throw new IllegalArgumentException("Design capacity equipment name must not be blank");
      }
    }
    com.google.gson.JsonObject normalized = new com.google.gson.JsonObject();
    for (Map.Entry<String, Map<String, Object>> entry : new java.util.TreeMap<String, Map<String, Object>>(
        designCapacities).entrySet()) {
      String name = entry.getKey();
      ProcessEquipmentInterface target = null;
      for (ProcessEquipmentInterface equipment : getUnitOperations()) {
        if (name.equals(equipment.getName())) {
          if (target != null) {
            throw new IllegalArgumentException("Ambiguous design capacity equipment: " + name);
          }
          target = equipment;
        }
      }
      if (target == null) {
        throw new IllegalArgumentException("Design capacity equipment not found: " + name);
      }
      List<String> supported;
      if (target instanceof neqsim.process.equipment.separator.Separator) {
        supported = Arrays.asList("internalDiameter", "separatorLength", "designGasLoadFactor");
      } else if (target instanceof Compressor) {
        supported = Arrays.asList("maxSpeed", "ratedPower");
      } else if (target instanceof Heater) {
        supported = Arrays.asList("maxDesignDuty", "maxDesignDutyKW", "maxDesignDutyMW");
      } else if (target instanceof Pump) {
        supported = Arrays.asList("maxDesignPower", "maxDesignVolumeFlow");
      } else {
        throw new IllegalArgumentException("Unsupported design capacity equipment: " + name);
      }
      Map<String, Object> properties = entry.getValue();
      if (properties == null || properties.isEmpty()) {
        throw new IllegalArgumentException("Design capacity properties must not be empty for " + name);
      }
      for (String property : properties.keySet()) {
        if (property == null || !supported.contains(property)) {
          throw new IllegalArgumentException("Unsupported design capacity property for " + name + ": " + property);
        }
      }
      if (target instanceof Heater && properties.size() > 1) {
        throw new IllegalArgumentException("Specify one duty unit for " + name);
      }
      com.google.gson.JsonObject values = new com.google.gson.JsonObject();
      for (Map.Entry<String, Object> property : new java.util.TreeMap<String, Object>(properties).entrySet()) {
        if (!(property.getValue() instanceof Number)) {
          throw new IllegalArgumentException("Design capacity must be numeric: " + name + "." + property.getKey());
        }
        double value = ((Number) property.getValue()).doubleValue();
        double multiplier = "maxDesignDutyMW".equals(property.getKey()) ? 1.0e6
            : ("maxDesignDutyKW".equals(property.getKey()) || "maxDesignPower".equals(property.getKey()) ? 1000.0
                : 1.0);
        if (!Double.isFinite(value) || value <= 0.0 || !Double.isFinite(value * multiplier)) {
          throw new IllegalArgumentException(
              "Design capacity must be finite and positive in native units: " + name + "." + property.getKey());
        }
        values.addProperty(property.getKey(), value);
      }
      validateDesignCapacityConstraintUnits(target, properties);
      normalized.add(name, values);
    }
    return normalized;
  }

  /**
   * Rejects a rating update when an affected same-name constraint uses a different physical unit.
   *
   * @param equipment the equipment whose cached constraints will be refreshed
   * @param properties the validated normalized capacity properties
   */
  private void validateDesignCapacityConstraintUnits(ProcessEquipmentInterface equipment,
      Map<String, Object> properties) {
    Map<String, String> expectedUnits = new java.util.LinkedHashMap<String, String>();
    if (equipment instanceof Pump) {
      if (properties.containsKey("maxDesignPower")) {
        expectedUnits.put("power", "kW");
      }
      if (properties.containsKey("maxDesignVolumeFlow")) {
        expectedUnits.put("flowRate", "m3/hr");
      }
    } else if (equipment instanceof Heater) {
      expectedUnits.put("duty", "W");
    } else if (equipment instanceof Compressor && properties.containsKey("maxSpeed")) {
      expectedUnits.put("speed", "RPM");
    } else if (equipment instanceof neqsim.process.equipment.separator.Separator
        && properties.containsKey("designGasLoadFactor")) {
      expectedUnits.put("gasLoadFactor", "m/s");
    }
    if (expectedUnits.isEmpty()) {
      return;
    }
    Map<String, neqsim.process.equipment.capacity.CapacityConstraint> constraints = ((neqsim.process.equipment.capacity.CapacityConstrainedEquipment) equipment)
        .getCapacityConstraints();
    for (Map.Entry<String, String> expected : expectedUnits.entrySet()) {
      neqsim.process.equipment.capacity.CapacityConstraint constraint = constraints.get(expected.getKey());
      if (constraint != null && !expected.getValue().equals(constraint.getUnit())) {
        throw new IllegalArgumentException("Incompatible design capacity constraint unit for " + equipment.getName()
            + "." + expected.getKey() + ": expected " + expected.getValue() + ", found " + constraint.getUnit());
      }
    }
  }

  /**
   * Applies the shared JSON capacity representation, retaining the advisory reporting contract of JSON builds.
   *
   * @param designCapacities capacity JSON keyed by direct equipment name
   * @return per-equipment application report
   */
  Map<String, EquipmentDesignData.ApplyResult> applyDesignCapacitiesJson(com.google.gson.JsonObject designCapacities) {
    return EquipmentDesignData.apply(this, designCapacities);
  }

  /**
   * Gets the design report for all auto-sized equipment in JSON format.
   *
   * <p>
   * Returns a JSON object containing design reports for all equipment that implements AutoSizeable. Each equipment's
   * report includes design basis, calculated dimensions, and capacity constraints.
   * </p>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * processSystem.run();
   * processSystem.autoSizeEquipment();
   * String designReport = processSystem.getDesignReportJson();
   * System.out.println(designReport);
   * </pre>
   *
   * @return JSON string with design reports for all auto-sized equipment
   */
  public String getDesignReportJson() {
    com.google.gson.JsonObject report = new com.google.gson.JsonObject();
    report.addProperty("processName", getName());
    report.addProperty("timestamp", java.time.Instant.now().toString());

    com.google.gson.JsonArray equipmentArray = new com.google.gson.JsonArray();

    for (ProcessEquipmentInterface equipment : unitOperations) {
      if (equipment instanceof neqsim.process.design.AutoSizeable) {
        neqsim.process.design.AutoSizeable sizeable = (neqsim.process.design.AutoSizeable) equipment;

        com.google.gson.JsonObject equipReport = new com.google.gson.JsonObject();
        equipReport.addProperty("name", equipment.getName());
        equipReport.addProperty("type", equipment.getClass().getSimpleName());
        equipReport.addProperty("autoSized", sizeable.isAutoSized());

        // Get JSON sizing report if available. Some equipment cannot calculate a sizing
        // report before its first process run; keep the process-level report usable and
        // make that state explicit instead of aborting the complete capacity report.
        equipReport.addProperty("sizingDataAvailable", false);
        try {
          String jsonReport = sizeable.getSizingReportJson();
          if (jsonReport != null && !jsonReport.equals("{}")) {
            try {
              com.google.gson.JsonObject sizingData = com.google.gson.JsonParser.parseString(jsonReport)
                  .getAsJsonObject();
              equipReport.add("sizingData", sizingData);
            } catch (Exception e) {
              equipReport.addProperty("sizingData", jsonReport);
            }
            equipReport.addProperty("sizingDataAvailable", true);
          }
        } catch (RuntimeException ex) {
          equipReport.addProperty("sizingDataError", ex.getClass().getSimpleName());
        }

        // Add capacity constraints if equipment is capacity-constrained
        if (equipment instanceof neqsim.process.equipment.capacity.CapacityConstrainedEquipment) {
          neqsim.process.equipment.capacity.CapacityConstrainedEquipment constrained = (neqsim.process.equipment.capacity.CapacityConstrainedEquipment) equipment;

          com.google.gson.JsonObject capacityData = new com.google.gson.JsonObject();
          capacityData.addProperty("maxUtilization", constrained.getMaxUtilization() * 100.0);
          capacityData.addProperty("capacityExceeded", constrained.isCapacityExceeded());

          com.google.gson.JsonArray constraintsArray = new com.google.gson.JsonArray();
          for (java.util.Map.Entry<String, neqsim.process.equipment.capacity.CapacityConstraint> entry : constrained
              .getCapacityConstraints().entrySet()) {
            neqsim.process.equipment.capacity.CapacityConstraint constraint = entry.getValue();
            com.google.gson.JsonObject constraintObj = new com.google.gson.JsonObject();
            constraintObj.addProperty("name", constraint.getName());
            constraintObj.addProperty("currentValue", constraint.getCurrentValue());
            constraintObj.addProperty("designValue", constraint.getDisplayDesignValue());
            constraintObj.addProperty("minimumConstraint", constraint.isMinimumConstraint());
            constraintObj.addProperty("applicableLimit", constraint.getApplicableLimit());
            constraintObj.addProperty("unit", constraint.getUnit());
            constraintObj.addProperty("utilization", constraint.getUtilization() * 100.0);
            constraintObj.addProperty("violated", constraint.isViolated());
            constraintsArray.add(constraintObj);
          }
          capacityData.add("constraints", constraintsArray);
          equipReport.add("capacityConstraints", capacityData);
        }

        equipmentArray.add(equipReport);
      }
    }

    report.add("equipment", equipmentArray);

    return new com.google.gson.GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create()
        .toJson(report);
  }

  /**
   * Gets a summary design report for all auto-sized equipment.
   *
   * <p>
   * Returns a human-readable text report summarizing the design of all equipment.
   * </p>
   *
   * @return formatted text report
   */
  public String getDesignReport() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== PROCESS DESIGN REPORT ===\n");
    sb.append("Process: ").append(getName()).append("\n");
    sb.append("Generated: ").append(java.time.Instant.now()).append("\n\n");

    for (ProcessEquipmentInterface equipment : unitOperations) {
      if (equipment instanceof neqsim.process.design.AutoSizeable) {
        neqsim.process.design.AutoSizeable sizeable = (neqsim.process.design.AutoSizeable) equipment;
        sb.append("--- ").append(equipment.getName()).append(" (").append(equipment.getClass().getSimpleName())
            .append(") ---\n");
        sb.append("Auto-sized: ").append(sizeable.isAutoSized()).append("\n");
        sb.append(sizeable.getSizingReport()).append("\n");
      }
    }

    return sb.toString();
  }

  // ==========================================================================
  // OPTIMIZATION METHODS
  // ==========================================================================

  /**
   * Creates a ProcessOptimizationEngine for this process system.
   *
   * <p>
   * The optimization engine provides advanced optimization capabilities including:
   * </p>
   * <ul>
   * <li>Maximum throughput optimization</li>
   * <li>Constraint evaluation and bottleneck detection</li>
   * <li>Sensitivity analysis</li>
   * <li>Lift curve generation</li>
   * </ul>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * ProcessOptimizationEngine engine = process.createOptimizer();
   * engine.setSearchAlgorithm(SearchAlgorithm.BFGS);
   * OptimizationResult result = engine.findMaximumThroughput(50, 10, 1000, 100000);
   * </pre>
   *
   * @return a new ProcessOptimizationEngine configured for this process
   */
  public ProcessOptimizationEngine createOptimizer() {
    return new ProcessOptimizationEngine(this);
  }

  /**
   * Creates a FlowRateOptimizer for this process system.
   *
   * <p>
   * The FlowRateOptimizer provides detailed flow rate optimization capabilities including lift curve generation and
   * Eclipse VFP export.
   * </p>
   *
   * @param inletStreamName name of the inlet stream
   * @param outletStreamName name of the outlet stream (or equipment)
   * @return a new FlowRateOptimizer configured for this process
   */
  public FlowRateOptimizer createFlowRateOptimizer(String inletStreamName, String outletStreamName) {
    return new FlowRateOptimizer(this, inletStreamName, outletStreamName);
  }

  /**
   * Finds the maximum throughput for given pressure boundaries.
   *
   * <p>
   * This is a convenience method that creates an optimizer, runs the optimization, and returns the result. For more
   * control over the optimization process, use {@link #createOptimizer()}.
   * </p>
   *
   * @param inletPressure inlet pressure in bara
   * @param outletPressure outlet pressure in bara
   * @param minFlow minimum flow rate to consider in kg/hr
   * @param maxFlow maximum flow rate to consider in kg/hr
   * @return the maximum feasible flow rate in kg/hr, or NaN if optimization fails
   */
  public double findMaxThroughput(double inletPressure, double outletPressure, double minFlow, double maxFlow) {
    ProcessOptimizationEngine engine = createOptimizer();
    ProcessOptimizationEngine.OptimizationResult result = engine.findMaximumThroughput(inletPressure, outletPressure,
        minFlow, maxFlow);
    return result.getOptimalValue();
  }

  /**
   * Finds the maximum throughput using default flow bounds.
   *
   * <p>
   * Uses default minimum flow of 100 kg/hr and maximum flow of 1,000,000 kg/hr.
   * </p>
   *
   * @param inletPressure inlet pressure in bara
   * @param outletPressure outlet pressure in bara
   * @return the maximum feasible flow rate in kg/hr, or NaN if optimization fails
   */
  public double findMaxThroughput(double inletPressure, double outletPressure) {
    return findMaxThroughput(inletPressure, outletPressure, 100.0, 1000000.0);
  }

  /**
   * Optimizes the process throughput and returns detailed results.
   *
   * <p>
   * This method provides a complete optimization result including the optimal flow rate, constraint status, and
   * bottleneck information.
   * </p>
   *
   * @param inletPressure inlet pressure in bara
   * @param outletPressure outlet pressure in bara
   * @param minFlow minimum flow rate to consider in kg/hr
   * @param maxFlow maximum flow rate to consider in kg/hr
   * @return optimization result with detailed information
   */
  public ProcessOptimizationEngine.OptimizationResult optimizeThroughput(double inletPressure, double outletPressure,
      double minFlow, double maxFlow) {
    ProcessOptimizationEngine engine = createOptimizer();
    return engine.findMaximumThroughput(inletPressure, outletPressure, minFlow, maxFlow);
  }

  /**
   * Evaluates all equipment constraints in the process.
   *
   * <p>
   * Returns a detailed report of all capacity constraints across all equipment in the process. Useful for understanding
   * the current operating status and identifying potential bottlenecks.
   * </p>
   *
   * @return constraint report with utilization information for all equipment
   */
  public ProcessOptimizationEngine.ConstraintReport evaluateConstraints() {
    ProcessOptimizationEngine engine = createOptimizer();
    return engine.evaluateAllConstraints();
  }

  /**
   * Generates a lift curve for this process.
   *
   * <p>
   * Creates a table of maximum flow rates for different pressure and temperature conditions. The result can be exported
   * to Eclipse VFP format for reservoir simulation.
   * </p>
   *
   * @param pressures array of pressures to evaluate (bara)
   * @param temperatures array of temperatures to evaluate (K)
   * @param waterCuts array of water cuts as fraction
   * @param GORs array of gas-oil ratios in Sm3/Sm3
   * @return lift curve data
   */
  public ProcessOptimizationEngine.LiftCurveData generateLiftCurve(double[] pressures, double[] temperatures,
      double[] waterCuts, double[] GORs) {
    ProcessOptimizationEngine engine = createOptimizer();
    return engine.generateLiftCurve(pressures, temperatures, waterCuts, GORs);
  }

  /**
   * Performs sensitivity analysis at the given flow rate.
   *
   * <p>
   * Calculates how sensitive the process is to changes in flow rate, identifying which constraints become binding and
   * the rate of change of key variables.
   * </p>
   *
   * @param optimalFlow optimal flow rate to analyze in kg/hr
   * @param inletPressure inlet pressure in bara
   * @param outletPressure outlet pressure in bara
   * @return sensitivity analysis result
   */
  public ProcessOptimizationEngine.SensitivityResult analyzeSensitivity(double optimalFlow, double inletPressure,
      double outletPressure) {
    ProcessOptimizationEngine engine = createOptimizer();
    return engine.analyzeSensitivity(optimalFlow, inletPressure, outletPressure);
  }

  /**
   * Creates a fluent optimization builder for this process.
   *
   * <p>
   * The builder provides a convenient way to configure and run optimizations with method chaining.
   * </p>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * double maxFlow = process.optimize().withPressures(50, 10).withFlowBounds(1000, 100000)
   *     .usingAlgorithm(SearchAlgorithm.BFGS).findMaxThroughput();
   * </pre>
   *
   * @return a new OptimizationBuilder for this process
   */
  public OptimizationBuilder optimize() {
    return new OptimizationBuilder(this);
  }

  /**
   * Fluent builder for process optimization.
   *
   * <p>
   * Provides a convenient API for configuring and running process optimizations.
   * </p>
   */
  public static class OptimizationBuilder {
    private final ProcessSystem process;
    private double inletPressure = 50.0;
    private double outletPressure = 10.0;
    private double minFlow = 100.0;
    private double maxFlow = 1000000.0;
    private ProcessOptimizationEngine.SearchAlgorithm algorithm = ProcessOptimizationEngine.SearchAlgorithm.GOLDEN_SECTION;
    private int maxIterations = 50;
    private double tolerance = 1e-4;

    /**
     * Creates a new optimization builder for the given process.
     *
     * @param process the process to optimize
     */
    public OptimizationBuilder(ProcessSystem process) {
      this.process = process;
    }

    /**
     * Sets the inlet and outlet pressures.
     *
     * @param inlet inlet pressure in bara
     * @param outlet outlet pressure in bara
     * @return this builder for chaining
     */
    public OptimizationBuilder withPressures(double inlet, double outlet) {
      this.inletPressure = inlet;
      this.outletPressure = outlet;
      return this;
    }

    /**
     * Sets the flow rate bounds.
     *
     * @param min minimum flow rate in kg/hr
     * @param max maximum flow rate in kg/hr
     * @return this builder for chaining
     */
    public OptimizationBuilder withFlowBounds(double min, double max) {
      this.minFlow = min;
      this.maxFlow = max;
      return this;
    }

    /**
     * Sets the search algorithm.
     *
     * @param algorithm the optimization algorithm to use
     * @return this builder for chaining
     */
    public OptimizationBuilder usingAlgorithm(ProcessOptimizationEngine.SearchAlgorithm algorithm) {
      this.algorithm = algorithm;
      return this;
    }

    /**
     * Sets the maximum number of iterations.
     *
     * @param iterations maximum iterations
     * @return this builder for chaining
     */
    public OptimizationBuilder withMaxIterations(int iterations) {
      this.maxIterations = iterations;
      return this;
    }

    /**
     * Sets the convergence tolerance.
     *
     * @param tol convergence tolerance
     * @return this builder for chaining
     */
    public OptimizationBuilder withTolerance(double tol) {
      this.tolerance = tol;
      return this;
    }

    /**
     * Finds the maximum throughput with the configured settings.
     *
     * @return the maximum feasible flow rate in kg/hr
     */
    public double findMaxThroughput() {
      ProcessOptimizationEngine engine = new ProcessOptimizationEngine(process);
      engine.setSearchAlgorithm(algorithm);
      engine.setMaxIterations(maxIterations);
      engine.setTolerance(tolerance);
      ProcessOptimizationEngine.OptimizationResult result = engine.findMaximumThroughput(inletPressure, outletPressure,
          minFlow, maxFlow);
      return result.getOptimalValue();
    }

    /**
     * Runs optimization and returns detailed results.
     *
     * @return optimization result with full details
     */
    public ProcessOptimizationEngine.OptimizationResult optimize() {
      ProcessOptimizationEngine engine = new ProcessOptimizationEngine(process);
      engine.setSearchAlgorithm(algorithm);
      engine.setMaxIterations(maxIterations);
      engine.setTolerance(tolerance);
      return engine.findMaximumThroughput(inletPressure, outletPressure, minFlow, maxFlow);
    }

    /**
     * Generates a lift curve with the configured settings.
     *
     * @param pressures array of pressures to evaluate (bara)
     * @param temperatures array of temperatures to evaluate (K)
     * @param waterCuts array of water cuts as fraction
     * @param GORs array of gas-oil ratios in Sm3/Sm3
     * @return lift curve data
     */
    public ProcessOptimizationEngine.LiftCurveData generateLiftCurve(double[] pressures, double[] temperatures,
        double[] waterCuts, double[] GORs) {
      ProcessOptimizationEngine engine = new ProcessOptimizationEngine(process);
      engine.setSearchAlgorithm(algorithm);
      engine.setMaxIterations(maxIterations);
      engine.setTolerance(tolerance);
      return engine.generateLiftCurve(pressures, temperatures, waterCuts, GORs);
    }
  }

  /*
   * @XmlRootElement private class Report extends Object{ public Double name; public ArrayList<ReportInterface>
   * unitOperationsReports = new ArrayList<ReportInterface>();
   *
   * Report(){ name= getName();
   *
   * for (int i = 0; i < unitOperations.size(); i++) { unitOperationsReports.add(unitOperations.getReport()); } } }
   *
   * public Report getReport(){ return this.new Report(); }
   */

  // ============================================================================
  // Mechanical Design and Cost Estimation API
  // ============================================================================

  /** System-level mechanical design (lazy initialized and persisted with the process). */
  private neqsim.process.mechanicaldesign.SystemMechanicalDesign systemMechanicalDesign;

  /** Process-level cost estimate (lazy initialized). */
  private transient neqsim.process.costestimation.ProcessCostEstimate processCostEstimate;

  /**
   * Initialize mechanical design for all equipment in the process.
   *
   * <p>
   * This method initializes equipment that does not yet have a mechanical design. Existing design objects are retained
   * so configured standards, limits, and sizing inputs remain part of the process design state. It should be called
   * after process simulation has run.
   * </p>
   *
   * <p>
   * Workflow: ProcessSystem.run() → initAllMechanicalDesigns() → runAllMechanicalDesigns() → getCostEstimate()
   * </p>
   */
  public void initAllMechanicalDesigns() {
    for (ProcessEquipmentInterface equipment : unitOperations) {
      if (equipment != null) {
        getOrInitializeMechanicalDesign(equipment);
      }
    }
  }

  /**
   * Run mechanical design calculations for all equipment in the process.
   *
   * <p>
   * This method calls calcDesign() on each equipment's mechanical design. Equipment must have had
   * initMechanicalDesign() called first, or this method will call it automatically.
   * </p>
   *
   * <p>
   * Workflow: ProcessSystem.run() → initAllMechanicalDesigns() → runAllMechanicalDesigns() → getCostEstimate()
   * </p>
   */
  public void runAllMechanicalDesigns() {
    for (ProcessEquipmentInterface equipment : unitOperations) {
      if (equipment != null) {
        neqsim.process.mechanicaldesign.MechanicalDesign mecDesign = getOrInitializeMechanicalDesign(equipment);
        if (mecDesign != null) {
          mecDesign.calcDesign();
        }
      }
    }
  }

  /**
   * Return the current mechanical design, initializing it only when it is absent.
   *
   * @param equipment process equipment
   * @return persistent mechanical design, or {@code null} when the equipment provides none
   */
  private neqsim.process.mechanicaldesign.MechanicalDesign getOrInitializeMechanicalDesign(
      ProcessEquipmentInterface equipment) {
    neqsim.process.mechanicaldesign.MechanicalDesign mechanicalDesign = equipment.getMechanicalDesign();
    if (mechanicalDesign == null) {
      equipment.initMechanicalDesign();
      mechanicalDesign = equipment.getMechanicalDesign();
    }
    return mechanicalDesign;
  }

  /**
   * Get the system-level mechanical design aggregator.
   *
   * <p>
   * The SystemMechanicalDesign provides aggregated views of all equipment mechanical designs, including total weights,
   * dimensions, and utility requirements.
   * </p>
   *
   * <p>
   * Example:
   * </p>
   *
   * <pre>
   * {@code
   * process.run();
   * SystemMechanicalDesign mecDesign = process.getSystemMechanicalDesign();
   * mecDesign.runDesignCalculation();
   * System.out.println("Total weight: " + mecDesign.getTotalWeight() + " kg");
   * System.out.println(mecDesign.toJson());
   * }
   * </pre>
   *
   * @return the system mechanical design object
   */
  public neqsim.process.mechanicaldesign.SystemMechanicalDesign getSystemMechanicalDesign() {
    if (systemMechanicalDesign == null) {
      systemMechanicalDesign = new neqsim.process.mechanicaldesign.SystemMechanicalDesign(this);
    }
    return systemMechanicalDesign;
  }

  /**
   * Get the process-level cost estimate.
   *
   * <p>
   * The ProcessCostEstimate provides comprehensive cost estimation for the entire process, including purchased
   * equipment cost, bare module cost, total module cost, and grass roots cost.
   * </p>
   *
   * <p>
   * Workflow: ProcessSystem.run() → getCostEstimate() → calculateAllCosts() → toJson()
   * </p>
   *
   * <p>
   * Example:
   * </p>
   *
   * <pre>
   * {@code
   * process.run();
   * ProcessCostEstimate costEst = process.getCostEstimate();
   * costEst.calculateAllCosts();
   * System.out.println("PEC: $" + costEst.getTotalPurchasedEquipmentCost());
   * System.out.println("Grass Roots: $" + costEst.getTotalGrassRootsCost());
   * System.out.println(costEst.toJson());
   * }
   * </pre>
   *
   * @return the process cost estimate object
   */
  public neqsim.process.costestimation.ProcessCostEstimate getCostEstimate() {
    if (processCostEstimate == null) {
      processCostEstimate = new neqsim.process.costestimation.ProcessCostEstimate(this);
    }
    return processCostEstimate;
  }

  /**
   * Run complete mechanical design and cost estimation for the process.
   *
   * <p>
   * This is a convenience method that performs the full workflow:
   * </p>
   * <ol>
   * <li>Initialize all mechanical designs</li>
   * <li>Run all mechanical design calculations</li>
   * <li>Calculate system-level mechanical design aggregations</li>
   * <li>Calculate process cost estimates</li>
   * </ol>
   *
   * <p>
   * Example:
   * </p>
   *
   * <pre>
   * {@code
   * process.run();
   * process.runMechanicalDesignAndCostEstimation();
   *
   * // Get results
   * SystemMechanicalDesign mecDesign = process.getSystemMechanicalDesign();
   * ProcessCostEstimate costEst = process.getCostEstimate();
   *
   * System.out.println("Total weight: " + mecDesign.getTotalWeight() + " kg");
   * System.out.println("Grass Roots Cost: $" + costEst.getTotalGrassRootsCost());
   * }
   * </pre>
   */
  public void runMechanicalDesignAndCostEstimation() {
    // Run individual equipment mechanical designs
    runAllMechanicalDesigns();

    // Calculate system-level aggregations
    getSystemMechanicalDesign().runDesignCalculation();

    // Calculate cost estimates
    getCostEstimate().calculateAllCosts();
  }

  /**
   * Get a comprehensive JSON report of mechanical design and cost estimation.
   *
   * <p>
   * This method runs the full mechanical design and cost estimation workflow if not already done, then returns a
   * combined JSON report including both mechanical design data and cost estimates.
   * </p>
   *
   * @return JSON string with combined mechanical design and cost estimate data
   */
  public String getMechanicalDesignAndCostEstimateJson() {
    runMechanicalDesignAndCostEstimation();

    // Combine both reports
    java.util.Map<String, Object> combined = new java.util.LinkedHashMap<String, Object>();
    combined.put("processName", getName());
    combined.put("reportType", "MechanicalDesignAndCostEstimate");
    combined.put("generatedAt", java.time.Instant.now().toString());

    // Add mechanical design summary
    neqsim.process.mechanicaldesign.SystemMechanicalDesign mecDesign = getSystemMechanicalDesign();
    java.util.Map<String, Object> mecSummary = new java.util.LinkedHashMap<String, Object>();
    mecSummary.put("totalWeight_kg", mecDesign.getTotalWeight());
    mecSummary.put("totalVolume_m3", mecDesign.getTotalVolume());
    mecSummary.put("totalPlotSpace_m2", mecDesign.getTotalPlotSpace());
    mecSummary.put("equipmentCount", mecDesign.getEquipmentList().size());
    mecSummary.put("totalPowerRequired_kW", mecDesign.getTotalPowerRequired());
    mecSummary.put("totalPowerRecovered_kW", mecDesign.getTotalPowerRecovered());
    mecSummary.put("totalHeatingDuty_kW", mecDesign.getTotalHeatingDuty());
    mecSummary.put("totalCoolingDuty_kW", mecDesign.getTotalCoolingDuty());
    combined.put("mechanicalDesignSummary", mecSummary);

    // Add cost estimate summary
    neqsim.process.costestimation.ProcessCostEstimate costEst = getCostEstimate();
    java.util.Map<String, Object> costSummary = new java.util.LinkedHashMap<String, Object>();
    costSummary.put("purchasedEquipmentCost_USD", costEst.getTotalPurchasedEquipmentCost());
    costSummary.put("bareModuleCost_USD", costEst.getTotalBareModuleCost());
    costSummary.put("totalModuleCost_USD", costEst.getTotalModuleCost());
    costSummary.put("grassRootsCost_USD", costEst.getTotalGrassRootsCost());
    costSummary.put("installationManHours", costEst.getTotalInstallationManHours());
    combined.put("costEstimateSummary", costSummary);

    // Add estimate quality basis and full project cost stack
    combined.put("estimateBasis", costEst.getEstimateBasis().toMap());
    combined.put("projectCostBreakdown_USD", costEst.getProjectCostBreakdown());
    combined.put("detailedEstimateResult", costEst.getDetailedEstimateResult().toMap());

    // Add weight breakdown
    combined.put("weightByEquipmentType_kg", mecDesign.getWeightByEquipmentType());
    combined.put("weightByDiscipline_kg", mecDesign.getWeightByDiscipline());

    // Add cost breakdown
    combined.put("costByEquipmentType_USD", costEst.getCostByEquipmentType());
    combined.put("costByDiscipline_USD", costEst.getCostByDiscipline());

    return new com.google.gson.GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create()
        .toJson(combined);
  }

  /**
   * Get cost estimate for a specific equipment by name.
   *
   * @param equipmentName name of the equipment
   * @return the cost estimate for the equipment, or null if not found
   */
  public neqsim.process.costestimation.UnitCostEstimateBaseClass getEquipmentCostEstimate(String equipmentName) {
    ProcessEquipmentInterface equipment = getUnit(equipmentName);
    if (equipment == null) {
      return null;
    }
    neqsim.process.mechanicaldesign.MechanicalDesign mecDesign = equipment.getMechanicalDesign();
    if (mecDesign == null) {
      equipment.initMechanicalDesign();
      mecDesign = equipment.getMechanicalDesign();
    }
    if (mecDesign == null) {
      return null;
    }
    mecDesign.calcDesign();
    mecDesign.calculateCostEstimate();
    return mecDesign.getCostEstimate();
  }

  /**
   * Get mechanical design for a specific equipment by name.
   *
   * @param equipmentName name of the equipment
   * @return the mechanical design for the equipment, or null if not found
   */
  public neqsim.process.mechanicaldesign.MechanicalDesign getEquipmentMechanicalDesign(String equipmentName) {
    ProcessEquipmentInterface equipment = getUnit(equipmentName);
    if (equipment == null) {
      return null;
    }
    neqsim.process.mechanicaldesign.MechanicalDesign mecDesign = getOrInitializeMechanicalDesign(equipment);
    if (mecDesign != null) {
      mecDesign.calcDesign();
    }
    return mecDesign;
  }

  // ============================================================================
  // Electrical Design API
  // ============================================================================

  /**
   * Initialize electrical design for all equipment in the process.
   *
   * <p>
   * Calls initElectricalDesign() on each equipment item, preparing them for electrical design calculations. Should be
   * called after process simulation has run.
   * </p>
   */
  public void initAllElectricalDesigns() {
    for (ProcessEquipmentInterface equipment : unitOperations) {
      if (equipment != null) {
        equipment.initElectricalDesign();
      }
    }
  }

  /**
   * Run electrical design calculations for all equipment in the process.
   *
   * <p>
   * Calls calcDesign() on each equipment's electrical design. Automatically initializes electrical designs that have
   * not been initialized.
   * </p>
   */
  public void runAllElectricalDesigns() {
    for (ProcessEquipmentInterface equipment : unitOperations) {
      if (equipment != null) {
        neqsim.process.electricaldesign.ElectricalDesign elecDesign = equipment.getElectricalDesign();
        if (elecDesign != null) {
          elecDesign.calcDesign();
        }
      }
    }
  }

  /**
   * Get the electrical load list for all equipment in the process.
   *
   * <p>
   * Aggregates electrical loads from all equipment into a single load list with summary calculations for transformer
   * and generator sizing.
   * </p>
   *
   * <p>
   * Example:
   * </p>
   *
   * <pre>
   * {@code
   * process.run();
   * process.runAllElectricalDesigns();
   * ElectricalLoadList loadList = process.getElectricalLoadList();
   * System.out.println("Total demand: " + loadList.getMaximumDemandKW() + " kW");
   * System.out.println(loadList.toJson());
   * }
   * </pre>
   *
   * @return the electrical load list
   */
  public neqsim.process.electricaldesign.loadanalysis.ElectricalLoadList getElectricalLoadList() {
    neqsim.process.electricaldesign.loadanalysis.ElectricalLoadList loadList = new neqsim.process.electricaldesign.loadanalysis.ElectricalLoadList(
        getName());

    for (ProcessEquipmentInterface equipment : unitOperations) {
      if (equipment == null) {
        continue;
      }
      neqsim.process.electricaldesign.ElectricalDesign elecDesign = equipment.getElectricalDesign();
      if (elecDesign == null || elecDesign.getElectricalInputKW() <= 0) {
        continue;
      }

      neqsim.process.electricaldesign.loadanalysis.LoadItem item = new neqsim.process.electricaldesign.loadanalysis.LoadItem(
          equipment.getName(), equipment.getClass().getSimpleName(), elecDesign.getMotor().getRatedPowerKW());
      item.setAbsorbedPowerKW(elecDesign.getElectricalInputKW());
      item.setApparentPowerKVA(elecDesign.getApparentPowerKVA());
      item.setPowerFactor(elecDesign.getPowerFactor());
      item.setRatedVoltageV(elecDesign.getRatedVoltageV());
      item.setRatedCurrentA(elecDesign.getFullLoadCurrentA());
      item.setHasVFD(elecDesign.isUseVFD());
      item.setDiversityFactor(elecDesign.getDiversityFactor());

      loadList.addLoadItem(item);
    }

    loadList.calculateSummary();
    return loadList;
  }

  /**
   * Get electrical design for a specific equipment by name.
   *
   * @param equipmentName name of the equipment
   * @return the electrical design, or null if not found
   */
  public neqsim.process.electricaldesign.ElectricalDesign getEquipmentElectricalDesign(String equipmentName) {
    ProcessEquipmentInterface equipment = getUnit(equipmentName);
    if (equipment == null) {
      return null;
    }
    neqsim.process.electricaldesign.ElectricalDesign elecDesign = equipment.getElectricalDesign();
    if (elecDesign != null) {
      elecDesign.calcDesign();
    }
    return elecDesign;
  }

  /**
   * Create a system-level electrical design for the entire process.
   *
   * <p>
   * Runs all equipment-level electrical designs and produces a plant-wide summary including utility loads, UPS loads,
   * and main transformer/generator sizing.
   * </p>
   *
   * @return the system electrical design with aggregated results
   */
  public neqsim.process.electricaldesign.system.SystemElectricalDesign getSystemElectricalDesign() {
    neqsim.process.electricaldesign.system.SystemElectricalDesign systemDesign = new neqsim.process.electricaldesign.system.SystemElectricalDesign(
        this);
    systemDesign.calcDesign();
    return systemDesign;
  }

  /**
   * Get a system-wide instrument design summary that aggregates instrument lists, I/O counts, DCS and SIS cabinet
   * sizing, and cost estimates across all equipment in this process system.
   *
   * @return the system instrument design with aggregated results
   */
  public neqsim.process.instrumentdesign.system.SystemInstrumentDesign getSystemInstrumentDesign() {
    neqsim.process.instrumentdesign.system.SystemInstrumentDesign systemDesign = new neqsim.process.instrumentdesign.system.SystemInstrumentDesign(
        this);
    systemDesign.calcDesign();
    return systemDesign;
  }

  // ========================== Automation API ==========================

  /**
   * Cached automation facade for this process system. Lazily initialized on first call to {@link #getAutomation()} so
   * that diagnostic state (learned corrections, operation history, dirty flag) accumulates across calls instead of
   * being thrown away.
   */
  private transient neqsim.process.automation.ProcessAutomation cachedAutomation;

  /**
   * Returns an automation facade for this process system. The facade provides a stable, string-addressable API for
   * scripts and AI agents to interact with the simulation without navigating Java object hierarchies.
   *
   * <p>
   * The facade is cached and reused across calls so that diagnostics (learned corrections, operation history,
   * dirty-state tracking) persist for the lifetime of the process system.
   * </p>
   *
   * @return a {@link neqsim.process.automation.ProcessAutomation} facade
   */
  public neqsim.process.automation.ProcessAutomation getAutomation() {
    if (cachedAutomation == null) {
      cachedAutomation = new neqsim.process.automation.ProcessAutomation(this);
    }
    return cachedAutomation;
  }

  /**
   * Returns the names of all unit operations in this process system. Convenience delegate for
   * {@link neqsim.process.automation.ProcessAutomation#getUnitList()}.
   *
   * @return unmodifiable list of unit operation names
   */
  public List<String> getUnitNames() {
    return getAutomation().getUnitList();
  }

  /**
   * Returns all available variables for the named unit operation. Convenience delegate for
   * {@link neqsim.process.automation.ProcessAutomation#getVariableList(String)}.
   *
   * @param unitName the name of the unit operation
   * @return list of variable descriptors
   * @throws IllegalArgumentException if the unit is not found
   */
  public List<neqsim.process.automation.SimulationVariable> getVariableList(String unitName) {
    return getAutomation().getVariableList(unitName);
  }

  /**
   * Reads the current value of a simulation variable by its dot-notation address. Convenience delegate for
   * {@link neqsim.process.automation.ProcessAutomation#getVariableValue(String, String)}.
   *
   * @param address the dot-notation address, e.g. "separator-1.gasOutStream.temperature"
   * @param unitOfMeasure the desired unit, e.g. "C", "bara", "kg/hr"
   * @return the variable value in the requested unit
   * @throws IllegalArgumentException if the address cannot be resolved
   */
  public double getVariableValue(String address, String unitOfMeasure) {
    return getAutomation().getVariableValue(address, unitOfMeasure);
  }

  /**
   * Sets the value of a simulation input variable. Convenience delegate for
   * {@link neqsim.process.automation.ProcessAutomation#setVariableValue(String, double, String)}.
   *
   * @param address the dot-notation address, e.g. "Compressor.outletPressure"
   * @param value the value to set
   * @param unitOfMeasure the unit of the provided value, e.g. "bara", "C"
   * @throws IllegalArgumentException if the address cannot be resolved or the variable is read-only
   */
  public void setVariableValue(String address, double value, String unitOfMeasure) {
    getAutomation().setVariableValue(address, value, unitOfMeasure);
  }

  /**
   * Creates a fast K-value process simulator from the current solved process state.
   *
   * <p>
   * Call {@link #run()} once first to establish rigorous base-case K-values and fallback split factors. The returned
   * simulator can then evaluate source-flow scenarios without running EOS flashes in every unit operation.
   * </p>
   *
   * @return a K-value based fast process simulator
   */
  public neqsim.process.fastsimulation.KValueProcessSimulator createKValueProcessSimulator() {
    return neqsim.process.fastsimulation.KValueProcessSimulator.fromBaseCase(this);
  }

  /**
   * Runs a fast K-value process simulation for the current base-case source flows.
   *
   * @return component-resolved fast simulation result
   */
  public neqsim.process.fastsimulation.KValueProcessResult runFastKValueSimulation() {
    return createKValueProcessSimulator().run();
  }
}
