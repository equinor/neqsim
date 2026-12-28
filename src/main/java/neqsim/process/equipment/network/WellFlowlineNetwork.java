package neqsim.process.equipment.network;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.reservoir.WellFlow;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.util.unit.PressureUnit;

/**
 * Network wrapper that links {@link WellFlow} inflow models with {@link PipeBeggsAndBrills} hydraulics and gathers the
 * outlets into configurable manifolds.
 */
public class WellFlowlineNetwork extends ProcessEquipmentBaseClass {
  private static final long serialVersionUID = 1000L;

  /** A branch represents one well + flowline path to a manifold. */
  public static class Branch {
    private final String name;
    private final WellFlow well;
    private final PipeBeggsAndBrills pipeline;
    private ThrottlingValve choke;

    Branch(String name, WellFlow well, PipeBeggsAndBrills pipeline, ThrottlingValve choke) {
      this.name = name;
      this.well = well;
      this.pipeline = pipeline;
      this.choke = choke;
      updatePipelineInlet();
    }

    private void updatePipelineInlet() {
      if (choke != null) {
        choke.setInletStream(well.getOutletStream());
        pipeline.setInletStream(choke.getOutletStream());
      } else {
        pipeline.setInletStream(well.getOutletStream());
      }
    }

    /**
     * Run steady-state inflow and hydraulics for this branch.
     *
     * @param id calculation identifier
     */
    void run(UUID id) {
      well.run(id);
      if (choke != null) {
        choke.run(id);
      }
      pipeline.run(id);
    }

    /**
     * Run transient inflow and hydraulics for this branch.
     *
     * @param dt time step
     * @param id calculation identifier
     */
    void runTransient(double dt, UUID id) {
      well.runTransient(dt, id);
      if (choke != null) {
        choke.runTransient(dt, id);
      }
      pipeline.runTransient(dt, id);
    }

    public String getName() {
      return name;
    }

    public WellFlow getWell() {
      return well;
    }

    public PipeBeggsAndBrills getPipeline() {
      return pipeline;
    }

    public ThrottlingValve getChoke() {
      return choke;
    }

    public void setChoke(ThrottlingValve choke) {
      this.choke = choke;
      updatePipelineInlet();
    }
  }

  /**
   * Represents a manifold that mixes incoming branches (and optional upstream pipeline) before optionally sending flow
   * further downstream through a connecting pipeline.
   */
  public static class ManifoldNode {
    private final String name;
    private final Mixer mixer;
    private final List<Branch> branches = new ArrayList<>();
    private final List<PipeBeggsAndBrills> inboundPipelines = new ArrayList<>();
    private PipeBeggsAndBrills pipelineToNext;

    ManifoldNode(String name) {
      this.name = name;
      this.mixer = new Mixer(name + " mixer");
    }

    public String getName() {
      return name;
    }

    public Mixer getMixer() {
      return mixer;
    }

    public List<Branch> getBranches() {
      return Collections.unmodifiableList(branches);
    }

    void addBranch(Branch branch) {
      branches.add(branch);
      mixer.addStream(branch.getPipeline().getOutletStream());
    }

    void addInboundPipeline(PipeBeggsAndBrills pipeline) {
      if (pipeline != null) {
        inboundPipelines.add(pipeline);
        // Note: Stream is added to mixer in runManifold() after pipeline has been wired and run
      }
    }

    List<PipeBeggsAndBrills> getInboundPipelines() {
      return Collections.unmodifiableList(inboundPipelines);
    }

    void setPipelineToNext(PipeBeggsAndBrills pipelineToNext) {
      this.pipelineToNext = pipelineToNext;
    }

    PipeBeggsAndBrills getPipelineToNext() {
      return pipelineToNext;
    }
  }

  private final transient List<ManifoldNode> manifolds = new ArrayList<>();
  private PipeBeggsAndBrills facilityPipeline;
  private boolean propagateArrivalPressureToWells = true;
  private boolean forceFlowFromPressureSolve = true;
  private Double targetEndpointPressure;
  private String targetEndpointPressureUnit = "bara";
  private double iterationTolerance = 1.0e-4;
  private int maxIterations = 20;
  private Double lastTerminalManifoldPressure;
  private boolean boundedInflow;
  private boolean evaluated;
  private String limitingElement;
  private String hydraulicFailure;
  private int endpointEvaluations;

  /**
   * Create a new network wrapper.
   *
   * @param name network name
   */
  public WellFlowlineNetwork(String name) {
    super(name);
    manifolds.add(new ManifoldNode(name + " arrival manifold"));
  }

  /**
   * Create an unconnected manifold node that can later be linked to other manifolds via pipelines.
   *
   * @param name manifold name
   * @return the created {@link ManifoldNode}
   */
  public ManifoldNode createManifold(String name) {
    ManifoldNode node = new ManifoldNode(name);
    invalidateResults();
    manifolds.add(node);
    return node;
  }

  /**
   * Add a branch to the network using preconfigured well and pipeline units. The pipeline inlet is forced to the well
   * outlet and its outlet is attached to the terminal manifold by default.
   *
   * @param branchName branch identifier
   * @param well configured {@link WellFlow}
   * @param pipeline configured {@link PipeBeggsAndBrills}
   * @return the added {@link Branch}
   */
  public Branch addBranch(String branchName, WellFlow well, PipeBeggsAndBrills pipeline) {
    return addBranch(branchName, well, pipeline, null, getTailManifold());
  }

  /**
   * Add a branch to a specific manifold in the network.
   *
   * @param branchName branch identifier
   * @param well configured {@link WellFlow}
   * @param pipeline configured {@link PipeBeggsAndBrills}
   * @param manifold manifold that should receive the branch outlet
   * @return the added {@link Branch}
   */
  public Branch addBranch(String branchName, WellFlow well, PipeBeggsAndBrills pipeline, ManifoldNode manifold) {
    return addBranch(branchName, well, pipeline, null, manifold);
  }

  /**
   * Add a branch with an optional production choke to a specific manifold.
   *
   * @param branchName branch identifier
   * @param well configured {@link WellFlow}
   * @param pipeline configured {@link PipeBeggsAndBrills}
   * @param choke optional {@link ThrottlingValve} placed between the well outlet and pipeline inlet
   * @param manifold manifold that should receive the branch outlet
   * @return the added {@link Branch}
   */
  public Branch addBranch(String branchName, WellFlow well, PipeBeggsAndBrills pipeline, ThrottlingValve choke,
      ManifoldNode manifold) {
    Objects.requireNonNull(well, "well cannot be null");
    Objects.requireNonNull(pipeline, "pipeline cannot be null");
    Objects.requireNonNull(manifold, "manifold cannot be null");
    Branch branch = new Branch(branchName, well, pipeline, choke);
    invalidateResults();
    manifold.addBranch(branch);
    return branch;
  }

  /**
   * Convenience helper that creates a branch from a reservoir stream by instantiating a {@link WellFlow} and
   * {@link PipeBeggsAndBrills} pair and attaching it to the terminal manifold.
   *
   * @param branchName branch identifier
   * @param reservoirStream stream representing reservoir inflow
   * @return the created {@link Branch}
   */
  public Branch addBranch(String branchName, StreamInterface reservoirStream) {
    return addBranch(branchName, reservoirStream, getTailManifold());
  }

  /**
   * Convenience helper that creates a branch from a reservoir stream for a specific manifold.
   *
   * @param branchName branch identifier
   * @param reservoirStream stream representing reservoir inflow
   * @param manifold manifold that should receive the branch outlet
   * @return the created {@link Branch}
   */
  public Branch addBranch(String branchName, StreamInterface reservoirStream, ManifoldNode manifold) {
    WellFlow well = new WellFlow(branchName + " well");
    well.setInletStream(reservoirStream);
    PipeBeggsAndBrills pipeline = new PipeBeggsAndBrills(branchName + " pipeline", well.getOutletStream());
    return addBranch(branchName, well, pipeline, null, manifold);
  }

  /**
   * Get an immutable view of network branches for optimization or tuning.
   *
   * @return list of branches
   */
  public List<Branch> getBranches() {
    List<Branch> allBranches = new ArrayList<>();
    for (ManifoldNode manifold : manifolds) {
      allBranches.addAll(manifold.getBranches());
    }
    return Collections.unmodifiableList(allBranches);
  }

  /**
   * Get the streams that feed the wells of the network.
   *
   * <p>
   * The process graph uses this list to run the reservoirs before the network. Without it, both are solved at the same
   * time on different threads, and a well can read its inlet while the reservoir is still flashing it.
   * </p>
   *
   * @return inlet streams of all branch wells, without duplicates
   */
  @Override
  public List<StreamInterface> getInletStreams() {
    List<StreamInterface> streams = new ArrayList<>();
    // The manifolds are transient, so a deserialized network has none.
    if (manifolds == null) {
      return streams;
    }
    for (Branch branch : getBranches()) {
      for (StreamInterface stream : branch.getWell().getInletStreams()) {
        if (!streams.contains(stream)) {
          streams.add(stream);
        }
      }
    }
    return streams;
  }

  /**
   * Get the configured manifolds in upstream-to-downstream order.
   *
   * @return manifolds
   */
  public List<ManifoldNode> getManifolds() {
    return Collections.unmodifiableList(manifolds);
  }

  /**
   * Get the arrival mixer that gathers all branch outlets (useful for reporting or re-routing).
   *
   * @return arrival mixer
   */
  public Mixer getArrivalMixer() {
    return getTailManifold().getMixer();
  }

  /**
   * Attach a common pipeline from the arrival manifold to the receiving facility. The pipeline inlet is automatically
   * wired to the terminal manifold outlet.
   *
   * @param pipeline configured {@link PipeBeggsAndBrills} representing the shared pipeline
   */
  public synchronized void setFacilityPipeline(PipeBeggsAndBrills pipeline) {
    invalidateResults();
    this.facilityPipeline = pipeline;
    if (pipeline != null) {
      pipeline.setInletStream(getTailManifold().getMixer().getOutletStream());
    }
  }

  /**
   * Add an additional manifold downstream of the current endpoint, connecting it with the supplied pipeline. The
   * pipeline inlet is automatically wired to the current terminal manifold outlet.
   *
   * @param name manifold name
   * @param connectionPipeline pipeline from the current endpoint manifold to the new manifold
   * @return the created {@link ManifoldNode}
   */
  public ManifoldNode addManifold(String name, PipeBeggsAndBrills connectionPipeline) {
    Objects.requireNonNull(connectionPipeline, "connectionPipeline cannot be null");
    ManifoldNode previousTail = getTailManifold();
    // Note: inlet stream connection is deferred until run() when outlet stream is guaranteed to
    // exist
    invalidateResults();
    previousTail.setPipelineToNext(connectionPipeline);

    ManifoldNode newNode = new ManifoldNode(name);
    newNode.addInboundPipeline(connectionPipeline);
    manifolds.add(newNode);
    return newNode;
  }

  /**
   * Connect an upstream manifold to a downstream manifold using the provided pipeline.
   *
   * @param upstream upstream manifold
   * @param downstream downstream manifold that should receive the pipeline outlet
   * @param connectionPipeline pipeline from upstream to downstream
   */
  public void connectManifolds(ManifoldNode upstream, ManifoldNode downstream, PipeBeggsAndBrills connectionPipeline) {
    Objects.requireNonNull(upstream, "upstream manifold cannot be null");
    Objects.requireNonNull(downstream, "downstream manifold cannot be null");
    Objects.requireNonNull(connectionPipeline, "connectionPipeline cannot be null");
    // Note: inlet stream connection is deferred until run() when outlet stream is guaranteed to
    // exist
    invalidateResults();
    upstream.setPipelineToNext(connectionPipeline);
    downstream.addInboundPipeline(connectionPipeline);
  }

  /**
   * Control whether the arrival pressure should be pushed back to wells that are configured to compute flow from outlet
   * pressure (production-index, Vogel, or Fetkovich modes with {@code solveFlowFromOutletPressure(true)}).
   *
   * @param propagate true to push arrival pressure back to wells
   */
  public synchronized void setPropagateArrivalPressureToWells(boolean propagate) {
    invalidateResults();
    this.propagateArrivalPressureToWells = propagate;
  }

  /**
   * Automatically switch wells to solve for flow from outlet pressure when running with a specified target endpoint
   * pressure.
   *
   * Explicitly enabling this mode requests a bounded bottom-hole pressure solve for direct unchoked branches with a
   * terminal pressure target. Set false for a specified feed rate.
   *
   * @param enable true to force wells to solve for flow from pressure
   */
  public synchronized void setForceFlowFromPressureSolve(boolean enable) {
    invalidateResults();
    if (boundedInflow && !enable) {
      for (Branch branch : getBranches()) {
        branch.well.solveFlowFromOutletPressure(false);
      }
    }
    this.forceFlowFromPressureSolve = enable;
    this.boundedInflow = enable;
  }

  /**
   * Specify the desired pressure at the network endpoint (arrival manifold if no facility pipeline, otherwise the
   * facility pipeline outlet). The network will iterate manifold pressure to match this target while solving individual
   * well rates from backpressure.
   *
   * @param pressure target endpoint pressure
   * @param unit pressure unit
   */
  public synchronized void setTargetEndpointPressure(double pressure, String unit) {
    double target = new PressureUnit(pressure, unit).getValue("bara");
    if (!Double.isFinite(target) || target <= 0) {
      throw new IllegalArgumentException("Endpoint pressure must be positive in bara");
    }
    invalidateResults();
    this.targetEndpointPressure = target;
    this.targetEndpointPressureUnit = unit;
  }

  /**
   * Configure convergence tolerance when iterating manifold pressure to reach the target endpoint pressure.
   *
   * @param tolerance absolute pressure tolerance in bara
   */
  public synchronized void setIterationTolerance(double tolerance) {
    if (!Double.isFinite(tolerance) || tolerance <= 0) {
      throw new IllegalArgumentException("Pressure tolerance must be positive and finite");
    }
    invalidateResults();
    this.iterationTolerance = tolerance;
  }

  /**
   * Configure maximum number of iterations when matching target endpoint pressure.
   *
   * @param maxIterations iteration cap
   */
  public synchronized void setMaxIterations(int maxIterations) {
    invalidateResults();
    this.maxIterations = maxIterations;
  }

  /**
   * Stream representing combined arrival conditions at the platform inlet.
   *
   * @return arrival stream
   */
  public synchronized StreamInterface getArrivalStream() {
    ManifoldNode tail = getTailManifold();
    if (tail == null) {
      return null;
    }
    Mixer mixer = tail.getMixer();
    if (mixer == null) {
      return null;
    }
    if (mixer.getOutletStream() == null && mixer.getNumberOfInputStreams() > 0) {
      mixer.run(UUID.randomUUID());
    }
    if (mixer.getNumberOfInputStreams() == 0) {
      // Tail manifold has no input streams, cannot produce outlet stream
      return null;
    }
    return mixer.getOutletStream();
  }

  /**
   * Report the most recent pressure enforced at the terminal manifold while solving toward a target endpoint pressure.
   *
   * @param unit requested unit
   * @return terminal manifold pressure, or {@code null} if the network has not been run
   */
  public synchronized Double getTerminalManifoldPressure(String unit) {
    if (lastTerminalManifoldPressure == null) {
      return null;
    }
    return new PressureUnit(lastTerminalManifoldPressure, "bara").getValue(unit);
  }

  /**
   * Get a specific manifold pressure after a run.
   *
   * @param name exact manifold name
   * @param unit pressure unit
   * @return measured pressure or null for an unevaluated node
   */
  public synchronized Double getManifoldPressure(String name, String unit) {
    for (ManifoldNode node : manifolds) {
      if (node.getName().equals(name)) {
        return evaluated && node.getMixer().getNumberOfInputStreams() > 0
            ? node.getMixer().getOutletStream().getPressure(unit)
            : null;
      }
    }
    throw new IllegalArgumentException("Unknown manifold: " + name);
  }

  /**
   * Get the actual endpoint after the optional facility pipeline.
   *
   * @return solved stream or null if no complete run is available
   */
  public synchronized StreamInterface getEndpointStream() {
    if (!evaluated) {
      return null;
    }
    return facilityPipeline == null ? getArrivalStream() : facilityPipeline.getOutletStream();
  }

  /**
   * Report the residual of the final state, after pressure harmonization.
   *
   * @return calculated minus requested endpoint pressure in bar or null without a solved target
   */
  public synchronized Double getEndpointPressureResidualBar() {
    StreamInterface end = getEndpointStream();
    return targetEndpointPressure == null || end == null ? null : end.getPressure("bara") - targetEndpointPressure;
  }

  /** Discard diagnostics and stream availability from the previous configuration or run. */
  private synchronized void invalidateResults() {
    evaluated = false;
    hydraulicFailure = null;
    limitingElement = null;
    lastTerminalManifoldPressure = null;
    endpointEvaluations = 0;
    setCalculationIdentifier(null);
  }

  /** {@inheritDoc} */
  @Override
  public synchronized boolean solved() {
    Double residual = getEndpointPressureResidualBar();
    return evaluated && hydraulicFailure == null
        && (targetEndpointPressure == null || residual != null && Math.abs(residual) <= iterationTolerance);
  }

  /** {@inheritDoc} */
  @Override
  public synchronized void run(UUID id) {
    invalidateResults();
    if (getBranches().isEmpty()) {
      return;
    }
    if (boundedInflow && targetEndpointPressure == null) {
      throw new IllegalStateException("Set an endpoint pressure before requesting a bounded inflow solve");
    }
    try {
      if (targetEndpointPressure != null) {
        iterateForEndpointPressure(id);
      } else {
        runManifolds(id, false, null);
        if (facilityPipeline != null) {
          facilityPipeline.setInletStream(getTailManifold().getMixer().getOutletStream());
        }
        enforceManifoldPressures(id);
      }
      evaluated = true;
      if (targetEndpointPressure == null) {
        lastTerminalManifoldPressure = getArrivalStream().getPressure("bara");
      }
      setCalculationIdentifier(id);
    } catch (IllegalStateException failure) {
      if (limitingElement == null) {
        throw failure;
      }
      hydraulicFailure = failure.toString();
      lastTerminalManifoldPressure = null;
    }
  }

  @Override
  public synchronized void runTransient(double dt, UUID id) {
    if (getBranches().isEmpty()) {
      return;
    }
    if (targetEndpointPressure != null) {
      run(id);
    } else {
      invalidateResults();
      for (ManifoldNode manifold : getReachableManifoldsInFlowOrder()) {
        for (Branch branch : manifold.getBranches()) {
          branch.runTransient(dt, id);
        }
        // Mixer has no dedicated transient API; recompute arrival conditions after transient
        // steps.
        manifold.getMixer().run(id);
        if (manifold.getPipelineToNext() != null) {
          manifold.getPipelineToNext().setInletStream(manifold.getMixer().getOutletStream());
          manifold.getPipelineToNext().runTransient(dt, id);
        }
      }
      if (facilityPipeline != null) {
        facilityPipeline.setInletStream(getTailManifold().getMixer().getOutletStream());
        facilityPipeline.runTransient(dt, id);
      }
      enforceManifoldPressures(id);
      evaluated = true;
      lastTerminalManifoldPressure = getArrivalStream().getPressure("bara");
      setCalculationIdentifier(id);
    }
  }

  @Override
  public void setName(String name) {
    super.setName(name);
    if (!manifolds.isEmpty()) {
      manifolds.get(manifolds.size() - 1).getMixer().setName(name + " arrival mixer");
    }
  }

  @Override
  public synchronized String toJson() {
    if (getBranches().isEmpty()) {
      return null;
    }
    JsonObject result = new JsonObject();
    if (evaluated && getArrivalStream() != null) {
      result = JsonParser.parseString(getTailManifold().getMixer().toJson()).getAsJsonObject();
    }
    result.addProperty("network", getName());
    result.addProperty("converged", solved());
    result.addProperty("endpointEvaluations", endpointEvaluations);
    result.addProperty("targetPressure_bara", targetEndpointPressure);
    if (hydraulicFailure != null) {
      result.addProperty("status", "hydraulic_failure");
      result.addProperty("limitingElement", limitingElement);
      result.addProperty("reason", hydraulicFailure);
      return result.toString();
    }
    if (!evaluated) {
      result.addProperty("status", "not_run");
      return result.toString();
    }
    result.addProperty("status", solved() ? "success" : "not_converged");
    result.addProperty("pressureResidual_bar", getEndpointPressureResidualBar());
    StreamInterface end = getEndpointStream();
    result.addProperty("endpointPressure_bara", end.getPressure("bara"));
    result.addProperty("endpointTemperature_C", end.getTemperature("C"));
    result.addProperty("endpointFlow_kg_hr", end.getFlowRate("kg/hr"));
    JsonArray nodes = new JsonArray();
    double total = 0.0;
    double hottest = Double.NEGATIVE_INFINITY;
    for (ManifoldNode node : getReachableManifoldsInFlowOrder()) {
      JsonObject manifold = new JsonObject();
      manifold.addProperty("name", node.getName());
      manifold.addProperty("pressure_bara", getManifoldPressure(node.getName(), "bara"));
      JsonArray branches = new JsonArray();
      for (Branch branch : node.getBranches()) {
        JsonObject row = new JsonObject();
        row.addProperty("name", branch.name);
        row.addProperty("well", branch.well.getName());
        StreamInterface well = branch.well.getOutletStream();
        total += well.getFlowRate("kg/hr");
        hottest = Math.max(hottest, branch.well.getInletStream().getTemperature("C"));
        row.addProperty("flow_kg_hr", well.getFlowRate("kg/hr"));
        row.addProperty("bottomHolePressure_bara", well.getPressure("bara"));
        row.addProperty("pipe", branch.pipeline.getName());
        row.addProperty("outletPressure_bara", branch.pipeline.getOutletStream().getPressure("bara"));
        if (branch.choke != null) {
          row.addProperty("choke", branch.choke.getName());
          row.addProperty("chokePressure_bara", branch.choke.getOutletStream().getPressure("bara"));
        }
        branches.add(row);
      }
      manifold.add("branches", branches);
      nodes.add(manifold);
    }
    result.add("manifolds", nodes);
    result.addProperty("wellFlow_kg_hr", total);
    result.addProperty("flowResidual_kg_hr", end.getFlowRate("kg/hr") - total);
    result.addProperty("aboveHottestFeed", end.getTemperature("C") > hottest + 1.0e-6);
    return result.toString();
  }

  /**
   * Run a hydraulic element while retaining its identity if the calculation fails.
   *
   * @param pipe active line
   * @param id calculation identifier
   */
  private synchronized void runPipe(PipeBeggsAndBrills pipe, UUID id) {
    limitingElement = pipe.getName();
    pipe.run(id);
    limitingElement = null;
  }

  /**
   * Force a single pressure at each manifold outlet and optionally push that backpressure to wells that solve for flow
   * from outlet pressure.
   *
   * @param id calculation identifier
   */
  private synchronized void enforceManifoldPressures(UUID id) {
    if (getBranches().isEmpty()) {
      return;
    }

    for (ManifoldNode manifold : getReachableManifoldsInFlowOrder()) {
      double manifoldPressure = manifold.getMixer().getOutletStream().getPressure("bara");

      for (Branch branch : manifold.getBranches()) {
        branch.getPipeline().getOutletStream().setPressure(manifoldPressure, "bara");
        if (branch.getChoke() != null
            && (targetEndpointPressure != null || branch.getChoke().getOutletPressure() == 0)) {
          branch.getChoke().getOutletStream().setPressure(manifoldPressure, "bara");
        }
        if (!boundedInflow && propagateArrivalPressureToWells && !branch.getWell().isCalculatingOutletPressure()
            && branch.getChoke() == null) {
          branch.getWell().setOutletPressure(manifoldPressure, "bara");
        }
      }

      for (PipeBeggsAndBrills inbound : manifold.getInboundPipelines()) {
        inbound.getOutletStream().setPressure(manifoldPressure, "bara");
      }

      // Recompute combined arrival with harmonized pressures.
      manifold.getMixer().run(id);
    }

    if (facilityPipeline != null) {
      runPipe(facilityPipeline, id);
    }
  }

  /**
   * Iteratively adjust terminal manifold pressure so that the endpoint (arrival or facility outlet) pressure matches
   * the configured target.
   *
   * @param id calculation identifier
   */
  private synchronized void iterateForEndpointPressure(UUID id) {
    double manifoldGuess = targetEndpointPressure;
    double achievedPressure = runWithEndpointPressure(manifoldGuess, id);

    double prevGuess = manifoldGuess;
    double prevAchieved = achievedPressure;
    boolean haveSecantPoint = false;

    for (int i = 0; i < maxIterations
        && Math.abs(achievedPressure - targetEndpointPressure) > iterationTolerance; i++) {
      double error = achievedPressure - targetEndpointPressure;

      double nextGuess;
      if (haveSecantPoint) {
        // Estimate the local endpoint sensitivity dP_endpoint/dP_manifold from the last two
        // evaluations and take a secant (Newton-like) step. This converges far faster and more
        // robustly than the unity-slope assumption when a facility pipeline with a flow-dependent
        // pressure drop sits between the terminal manifold and the endpoint, where the true slope
        // is not 1.0.
        double slope = (achievedPressure - prevAchieved) / (manifoldGuess - prevGuess);
        if (Double.isFinite(slope) && Math.abs(slope) > 1.0e-6) {
          nextGuess = manifoldGuess - error / slope;
        } else {
          nextGuess = manifoldGuess - error;
        }
      } else {
        // First correction: only one evaluation available, fall back to the unity-slope step.
        nextGuess = manifoldGuess - error;
      }
      nextGuess = Math.max(0.1, nextGuess);

      prevGuess = manifoldGuess;
      prevAchieved = achievedPressure;
      manifoldGuess = nextGuess;
      achievedPressure = runWithEndpointPressure(manifoldGuess, id);
      haveSecantPoint = true;
    }

    // Harmonize pressures after the final iteration to keep branch and manifold streams aligned
    // with the terminal pressure used to hit the endpoint target.
    enforceManifoldPressures(id);
  }

  /**
   * Execute branch runs and facility pipeline while enforcing a specified terminal manifold pressure.
   *
   * @param manifoldPressure pressure in bara at the terminal manifold
   * @param id calculation identifier
   * @return pressure achieved at the endpoint (arrival if no facility pipeline, otherwise facility pipeline outlet)
   */
  private synchronized double runWithEndpointPressure(double manifoldPressure, UUID id) {
    endpointEvaluations++;
    lastTerminalManifoldPressure = manifoldPressure;
    runManifolds(id, true, manifoldPressure);

    if (facilityPipeline != null) {
      facilityPipeline.setInletStream(getTailManifold().getMixer().getOutletStream());
      runPipe(facilityPipeline, id);
      return facilityPipeline.getOutletStream().getPressure("bara");
    }

    return getTailManifold().getMixer().getOutletStream().getPressure("bara");
  }

  /**
   * Run through all manifolds and branches in upstream-to-downstream order.
   *
   * @param id calculation identifier
   * @param forceEndpointPressure whether to force endpoint pressure
   * @param endpointPressure the endpoint pressure to force
   */
  private void runManifolds(UUID id, boolean forceEndpointPressure, Double endpointPressure) {
    List<ManifoldNode> orderedManifolds = getReachableManifoldsInFlowOrder();
    for (int i = 0; i < orderedManifolds.size(); i++) {
      ManifoldNode manifold = orderedManifolds.get(i);
      boolean isTerminal = manifold == getTailManifold();
      runManifold(manifold, id, forceEndpointPressure && isTerminal, endpointPressure);
    }
  }

  /**
   * Bracket a direct branch solution between minimum flowing pressure and reservoir pressure. Excessive flow at low
   * pressure may collapse the hydraulic profile. Never accept a failed trial.
   *
   * @param branch producing branch
   * @param target terminal pressure in bara
   * @param id calculation identifier
   */
  private synchronized void matchInflow(Branch branch, double target, UUID id) {
    WellFlow well = branch.well;
    double low = Math.max(0.1, well.getMinBottomHolePressure());
    double high = well.getInletStream().getPressure("bara");
    if (well.usesLiquidInflowPerformance() && !(well.getProducedMassPerStockTankVolume() > 0)) {
      throw new IllegalStateException("Stock-tank inflow requires produced mass per stock-tank volume");
    }
    if (target >= high && branch.pipeline.getElevation() >= 0.0) {
      throw new IllegalStateException("Target is at or above reservoir pressure for an ascending production branch");
    }
    for (int trial = 0; trial < 55 && high > low; trial++) {
      double pressure = low + 0.5 * (high - low);
      well.setFlowingBottomHolePressure(pressure, "bara");
      well.run(id);
      try {
        branch.pipeline.run(id);
      } catch (IllegalStateException ex) {
        if (ex.getMessage() == null || !ex.getMessage().contains("Non-positive pipeline pressure")) {
          throw ex;
        }
        low = pressure;
        continue;
      }
      double residual = branch.pipeline.getOutletStream().getPressure("bara") - target;
      if (!Double.isFinite(residual)) {
        throw new IllegalStateException("Nonfinite branch pressure");
      }
      if (Math.abs(residual) <= iterationTolerance) {
        return;
      }
      if (residual > 0) {
        high = pressure;
      } else {
        low = pressure;
      }
    }
    throw new IllegalStateException("No branch inflow solution at " + target + " bara within pressure bounds");
  }

  private synchronized void runManifold(ManifoldNode manifold, UUID id, boolean overridePressure,
      Double forcedPressure) {
    // Step 1: Run all inbound pipelines and add their outlet streams to the mixer
    for (PipeBeggsAndBrills inbound : manifold.getInboundPipelines()) {
      // Wire inlet stream if it's a pipelineToNext from an upstream manifold
      if (inbound.getInletStream() == null) {
        // Find the upstream manifold that has this pipeline as its pipelineToNext
        for (ManifoldNode upstream : manifolds) {
          if (upstream.getPipelineToNext() == inbound) {
            inbound.setInletStream(upstream.getMixer().getOutletStream());
            break;
          }
        }
      }
      runPipe(inbound, id);

      // Add outlet stream to mixer if not already added
      StreamInterface inboundStream = inbound.getOutletStream();
      if (inboundStream != null) {
        boolean alreadyAdded = false;
        for (int i = 0; i < manifold.getMixer().getNumberOfInputStreams(); i++) {
          if (manifold.getMixer().getStream(i) == inboundStream) {
            alreadyAdded = true;
            break;
          }
        }
        if (!alreadyAdded) {
          manifold.getMixer().addStream(inboundStream);
        }
      }
    }

    // Step 2: Run all branches
    for (Branch branch : manifold.getBranches()) {
      if (forceFlowFromPressureSolve && targetEndpointPressure == null && branch.getWell().isCalculatingOutletPressure()
          && branch.choke == null) {
        branch.getWell().solveFlowFromOutletPressure(true);
      }
      if (overridePressure && forcedPressure != null) {
        if (branch.getChoke() != null) {
          branch.getChoke().setOutletPressure(forcedPressure, "bara");
        }
      }
      limitingElement = branch.pipeline.getName();
      if (boundedInflow && targetEndpointPressure != null) {
        if (!overridePressure || branch.choke != null) {
          throw new IllegalStateException("Bounded inflow requires an unchoked branch at the target manifold");
        }
        matchInflow(branch, forcedPressure, id);
      } else if (forceFlowFromPressureSolve && targetEndpointPressure == null && branch.choke != null
          && branch.choke.isValveKvSet() && branch.choke.getOutletPressure() > 0
          && branch.well.isCalculatingOutletPressure()) {
        matchChokeFlow(branch, id);
      } else {
        branch.run(id);
      }
      double outletPressure = branch.pipeline.getOutletStream().getPressure("bara");
      if (!Double.isFinite(outletPressure) || outletPressure <= 0) {
        throw new IllegalStateException("Invalid pipeline outlet pressure " + outletPressure);
      }
      limitingElement = null;
    }

    // Step 3: Run mixer to combine all inbound and branch streams
    if (manifold.getMixer().getNumberOfInputStreams() > 0) {
      manifold.getMixer().run(id);
    }

    // Step 4: Propagate manifold pressure back to all outlets
    if (manifold.getMixer().getOutletStream() == null) {
      // Nothing reached this manifold, so skip pressure harmonization and downstream updates
      return;
    }

    double manifoldPressure = manifold.getMixer().getOutletStream().getPressure("bara");
    if (overridePressure && forcedPressure != null) {
      manifoldPressure = forcedPressure;
      manifold.getMixer().getOutletStream().setPressure(manifoldPressure, "bara");
    }

    for (Branch branch : manifold.getBranches()) {
      branch.getPipeline().getOutletStream().setPressure(manifoldPressure, "bara");
      if (branch.getChoke() != null && (targetEndpointPressure != null || branch.getChoke().getOutletPressure() == 0)) {
        branch.getChoke().getOutletStream().setPressure(manifoldPressure, "bara");
      }
      if (!boundedInflow && propagateArrivalPressureToWells && !branch.getWell().isCalculatingOutletPressure()
          && branch.getChoke() == null) {
        branch.getWell().setOutletPressure(manifoldPressure, "bara");
      }
    }

    for (PipeBeggsAndBrills inbound : manifold.getInboundPipelines()) {
      inbound.getOutletStream().setPressure(manifoldPressure, "bara");
    }

    // Step 5: Re-run mixer to ensure all pressures are consistent
    if (manifold.getMixer().getNumberOfInputStreams() > 0) {
      manifold.getMixer().run(id);
    }

    // Wire the next line once the upstream mixer has a stream.
    if (manifold.getPipelineToNext() != null) {
      manifold.getPipelineToNext().setInletStream(manifold.getMixer().getOutletStream());
      // The receiving manifold runs this line once, after the upstream mixer is current.
    }
  }

  /**
   * Match production to a fixed downstream choke pressure without propagating manifold pressure through the valve.
   *
   * @param branch production branch with specified valve coefficient
   * @param id calculation identifier
   */
  private void matchChokeFlow(Branch branch, UUID id) {
    WellFlow well = branch.well;
    ThrottlingValve choke = branch.choke;
    double downstream = choke.getOutletPressure();
    double lower = Math.max(downstream, well.getMinBottomHolePressure());
    double upper = well.getInletStream().getPressure("bara");
    limitingElement = choke.getName();
    choke.getOutletStream().setPressure(downstream, "bara");
    try {
      for (int i = 0; i < 50 && upper > lower; i++) {
        // A binding well limit can rule out a solution before bisection.
        double pressure = i == 0 && lower > downstream ? lower : 0.5 * (lower + upper);
        well.setFlowingBottomHolePressure(pressure, "bara");
        well.run(id);
        double production = well.getOutletStream().getFlowRate("mole/sec");
        double capacity = choke.calculateMolarFlow();
        if (!Double.isFinite(capacity) || !Double.isFinite(production) || capacity < 0 || production < 0) {
          break;
        }
        if (Math.abs(production - capacity) <= 1e-7 * Math.max(1.0, production)) {
          choke.run(id);
          limitingElement = branch.pipeline.getName();
          branch.pipeline.run(id);
          return;
        }
        if (production > capacity) {
          lower = pressure;
        } else {
          upper = pressure;
        }
      }
      throw new IllegalStateException("No balanced production rate for " + choke.getName());
    } finally {
      well.solveFlowFromOutletPressure(false);
    }
  }

  /**
   * Determine a topologically sorted list of manifolds that feed the tail manifold. Manifolds that are not connected to
   * the terminal chain are ignored to avoid null arrival streams interfering with calculations.
   *
   * @return list of manifolds in flow order
   */
  private List<ManifoldNode> getReachableManifoldsInFlowOrder() {
    List<ManifoldNode> ordered = new ArrayList<>();
    ManifoldNode tail = getTailManifold();
    for (ManifoldNode manifold : manifolds) {
      if (!manifold.getBranches().isEmpty() || !manifold.getInboundPipelines().isEmpty() || manifold == tail) {
        ordered.add(manifold);
      }
    }
    return ordered;
  }

  private ManifoldNode getTailManifold() {
    return manifolds.get(manifolds.size() - 1);
  }
}
