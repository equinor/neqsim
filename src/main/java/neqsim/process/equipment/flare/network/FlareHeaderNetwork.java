package neqsim.process.equipment.flare.network;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.simple.SimpleMatrix;
import com.google.gson.GsonBuilder;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType;
import neqsim.process.equipment.flare.network.FlareNetworkNode.NodeType;
import neqsim.process.equipment.flare.network.FlareNetworkNode.TeeMethod;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.validation.ValidationResult;

/**
 * Unit operation for the hydraulics of a gas relief and flare header network.
 *
 * <p>
 * The network is a set of sources (pressure safety valves, blowdown valves and control valves), pipes given in their
 * flow direction, nodes (connectors, tees, a knock-out drum) and one tip. The mass flow of every source is given, and
 * the pressure is calculated from the tip backward to each source:
 * </p>
 * <ul>
 * <li>pipes: compressible isenthalpic flow of real gas, with wall friction (Chen friction factor), fitting losses,
 * acceleration and elevation;</li>
 * <li>connectors: sudden enlargement or contraction of compressible flow;</li>
 * <li>tees: Gardel loss coefficients, or one of the simpler methods of {@link FlareNetworkNode.TeeMethod};</li>
 * <li>knock-out drum: expansion of each inlet into the vapour space and contraction into the outlet pipe;</li>
 * <li>tip: vendor pressure-drop curve, a loss coefficient or an open pipe end;</li>
 * <li>choked flow: the pressure at a pipe outlet is never below the pressure at which the gas reaches the speed of
 * sound.</li>
 * </ul>
 *
 * <p>
 * Where a header divides into two pipes that join again downstream, the split is solved so that both routes give the
 * same pressure at the dividing tee. Streams that meet are mixed in composition and enthalpy. The result at both ends
 * of each pipe (pressure, temperature, velocity, Mach number, &rho;v<sup>2</sup>) and the back pressure of each source
 * are read from the pipes and sources after the network is run.
 * </p>
 *
 * <p>
 * <b>Use in a process model.</b> Sources are connected to process streams or to valves
 * ({@link FlareNetworkSource#fromStream(String, String, StreamInterface)},
 * {@link FlareNetworkSource#fromValve(String, String, neqsim.process.equipment.TwoPortInterface)}); the network is
 * added to a {@code ProcessSystem} after them and is run with the process. {@link #getOutletStream()} is the mixed gas
 * at the tip and can feed a {@code Flare} or {@code FlareStack}. Mach number, &rho;v<sup>2</sup> and back-pressure
 * limits set on pipes and sources are reported as capacity constraints of the unit, so they take part in bottleneck and
 * utilisation analysis of the process.
 * </p>
 *
 * <p>
 * <b>Transient calculations.</b> {@link #runTransient(double, UUID)} solves the network for the source flows of the
 * time step (quasi-steady: no gas is accumulated in the headers) and keeps the highest back pressure, Mach number and
 * &rho;v<sup>2</sup> reached. {@link #getResidenceTime()} gives the time the gas spends in the network; the
 * quasi-steady result holds when the source flows change slowly compared with that time. The unit takes part in the
 * transient step transactions of a process model: {@link #captureTransientState()} and
 * {@link #restoreTransientState(TransientState)} checkpoint and roll back its settings, results and clock.
 * </p>
 *
 * <p>
 * Limits of the model: single-phase gas (a warning is given if an equilibrium flash finds liquid), adiabatic pipes, no
 * kinetic-energy term in the energy balance, sudden size changes only, pipe directions given by the user, and source
 * flows that do not depend on the back pressure.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public class FlareHeaderNetwork extends ProcessEquipmentBaseClass
    implements TransientStateParticipant<FlareHeaderNetwork.TransientState> {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(FlareHeaderNetwork.class);
  private static final double MIN_FLOW = 1.0e-9;
  private static final double SPLIT_MARGIN = 1.0e-6;
  private static final int MAX_OUTER_ITERATIONS = 12;
  private static final int MAX_NEWTON_ITERATIONS = 40;
  private static final double RESIDUAL_TOLERANCE = 1.0e-7;
  /** Name of the capacity constraint for the Mach number limits of the pipes. */
  public static final String MACH_CONSTRAINT = "flare network Mach number";
  /** Name of the capacity constraint for the momentum-flux limits of the pipes. */
  public static final String RHO_V2_CONSTRAINT = "flare network rho v2";
  /** Name of the capacity constraint for the allowable back pressure of the sources. */
  public static final String BACK_PRESSURE_CONSTRAINT = "flare network back pressure";

  private final Map<String, FlareNetworkPipe> pipes = new LinkedHashMap<String, FlareNetworkPipe>();
  private final Map<String, FlareNetworkSource> sources = new LinkedHashMap<String, FlareNetworkSource>();
  private final Map<String, FlareNetworkNode> nodes = new LinkedHashMap<String, FlareNetworkNode>();
  private final SolverState solver = new SolverState();
  private final List<String> warnings = new ArrayList<String>();
  private final Map<String, Double> splitFractions = new LinkedHashMap<String, Double>();
  private final Map<String, Double> peakBackPressureBara = new LinkedHashMap<String, Double>();
  private final Map<String, Double> peakMach = new LinkedHashMap<String, Double>();
  private final Map<String, Double> peakRhoV2 = new LinkedHashMap<String, Double>();
  private String transientStateIdentity;

  private transient List<String> order;
  private transient Map<String, List<PipeState>> incoming;
  private transient Map<String, List<PipeState>> outgoing;
  private transient Map<String, List<FlareNetworkSource>> nodeSources;
  private transient List<String> dividingNodes;
  private transient Map<String, FlareGasStream> sourceStreams;
  private transient Map<String, double[]> sourceSignatures;
  private transient Map<String, FlareGasStream> nodeStreams;
  private transient Map<String, MixRecord> mixCache;
  private transient Set<String> passWarnings;
  private transient Map<String, CapacityConstraint> limitConstraints;

  /**
   * Settings, solution status and outlet stream of the network. They are kept in one object so that the unit operation
   * itself holds only references.
   */
  private static final class SolverState implements Serializable {
    private static final long serialVersionUID = 1L;
    private double atmosphericPressurePa = 101325.0;
    private int elementsPerPipe = 20;
    private int propertyTablePoints = 24;
    private boolean liquidCheck = true;
    private boolean updateValveOutletPressure;
    private StreamInterface outletStream;
    private boolean solved;
    private boolean converged;
    private int iterations;
    private double peakTotalFlowKgPerS;
    private double timeOfPeakTotalFlow = Double.NaN;
    private double tableMinBara;
    private double tableMaxBara;
  }

  /**
   * Working state of one pipe during the solution.
   */
  private static final class PipeState {
    private final FlareNetworkPipe pipe;
    private final double area;
    private double flow;
    private double inletPa;
    private double outletPa;
    private double friction;
    private boolean choked;
    private FlareGasStream stream;

    /**
     * Creates the state of a pipe.
     *
     * @param pipe pipe
     */
    private PipeState(FlareNetworkPipe pipe) {
      this.pipe = pipe;
      this.area = pipe.getFlowArea();
    }
  }

  /**
   * Result of mixing the streams entering a node, kept to avoid repeating the property calculation.
   */
  private static final class MixRecord {
    private FlareGasStream[] parts;
    private double[] fractions;
    private FlareGasStream result;
  }

  /**
   * Creates an empty network.
   *
   * @param name name of the unit operation
   */
  public FlareHeaderNetwork(String name) {
    super(name);
  }

  /**
   * Adds a pipe.
   *
   * @param pipe pipe, given in its flow direction
   * @return the pipe
   * @throws IllegalArgumentException if the pipe is null or a pipe with the same name exists
   */
  public FlareNetworkPipe addPipe(FlareNetworkPipe pipe) {
    if (pipe == null || pipes.containsKey(pipe.getName())) {
      throw new IllegalArgumentException("pipe is null or its name is already used");
    }
    pipes.put(pipe.getName(), pipe);
    solver.solved = false;
    return pipe;
  }

  /**
   * Adds a source.
   *
   * @param source relief source
   * @return the source
   * @throws IllegalArgumentException if the source is null or a source with the same name exists
   */
  public FlareNetworkSource addSource(FlareNetworkSource source) {
    if (source == null || sources.containsKey(source.getName())) {
      throw new IllegalArgumentException("source is null or its name is already used");
    }
    sources.put(source.getName(), source);
    if (solver.outletStream == null) {
      solver.outletStream = new Stream(getName() + " outlet", source.getFluid());
    }
    solver.solved = false;
    return source;
  }

  /**
   * Adds a tee, a knock-out drum or the tip.
   *
   * @param node node definition
   * @return the node
   * @throws IllegalArgumentException if the node is null or a node with the same name exists
   */
  public FlareNetworkNode addNode(FlareNetworkNode node) {
    if (node == null || nodes.containsKey(node.getName())) {
      throw new IllegalArgumentException("node is null or its name is already used");
    }
    nodes.put(node.getName(), node);
    solver.solved = false;
    return node;
  }

  /**
   * Sets the atmospheric pressure at the tip. The default is 1.01325 bara.
   *
   * @param pressureBara atmospheric pressure, bara
   * @throws IllegalArgumentException if the pressure is not positive
   */
  public void setAtmosphericPressure(double pressureBara) {
    if (!(pressureBara > 0.0)) {
      throw new IllegalArgumentException("atmospheric pressure must be positive");
    }
    solver.atmosphericPressurePa = pressureBara * 1.0e5;
  }

  /**
   * Sets the number of integration steps along each pipe. The default is 20.
   *
   * @param elements number of steps, at least 1
   * @throws IllegalArgumentException if the number is below 1
   */
  public void setElementsPerPipe(int elements) {
    if (elements < 1) {
      throw new IllegalArgumentException("elements per pipe must be at least 1");
    }
    solver.elementsPerPipe = elements;
  }

  /**
   * Sets the number of pressures at which the gas properties of each stream are calculated. The default is 24.
   *
   * @param points number of pressures, at least 4
   * @throws IllegalArgumentException if the number is below 4
   */
  public void setPropertyTablePoints(int points) {
    if (points < 4) {
      throw new IllegalArgumentException("property table points must be at least 4");
    }
    solver.propertyTablePoints = points;
  }

  /**
   * Switches the check for liquid formation on or off. When on (the default), an equilibrium flash is run for each
   * stream at its highest and lowest pressure and a warning is given if liquid is found.
   *
   * @param check true to check for liquid
   */
  public void setLiquidCheck(boolean check) {
    solver.liquidCheck = check;
  }

  /**
   * Chooses whether the solved back pressure is written to the outlet pressure of the valves that sources are connected
   * to. When on, a valve that is run after the network (in the next pass of a process with recycles, or in the next
   * time step of a transient calculation) discharges at the back pressure of the flare network. The default is off.
   *
   * @param update true to write the back pressure to the connected valves
   */
  public void setUpdateValveOutletPressure(boolean update) {
    solver.updateValveOutletPressure = update;
  }

  /**
   * Checks the network definition.
   *
   * @return list of problems, each as the problem followed by the action that removes it; empty if the network can be
   * solved
   */
  public List<String> validate() {
    List<String> result = new ArrayList<String>();
    for (String[] problem : findProblems()) {
      result.add(problem[0] + ": " + problem[1]);
    }
    return result;
  }

  /** {@inheritDoc} */
  @Override
  public ValidationResult validateSetup() {
    ValidationResult result = new ValidationResult(getName());
    for (String[] problem : findProblems()) {
      result.addError("flare network", problem[0], problem[1]);
    }
    return result;
  }

  /**
   * Adds a problem to a list.
   *
   * @param problems list of problems
   * @param message what is wrong
   * @param remedy action that removes the problem
   */
  private static void problem(List<String[]> problems, String message, String remedy) {
    problems.add(new String[] {message, remedy});
  }

  /**
   * Finds the problems in the network definition.
   *
   * @return list of problems, each as {message, remedy}
   */
  private List<String[]> findProblems() {
    List<String[]> errors = new ArrayList<String[]>();
    if (pipes.isEmpty()) {
      problem(errors, "The network has no pipes", "add pipes with addPipe");
    }
    if (sources.isEmpty()) {
      problem(errors, "The network has no sources", "add at least one source with addSource");
    }
    if (!errors.isEmpty()) {
      return errors;
    }
    Map<String, List<FlareNetworkPipe>> in = new LinkedHashMap<String, List<FlareNetworkPipe>>();
    Map<String, List<FlareNetworkPipe>> out = new LinkedHashMap<String, List<FlareNetworkPipe>>();
    for (FlareNetworkPipe pipe : pipes.values()) {
      if (pipe.getFromNode().equals(pipe.getToNode())) {
        problem(errors, "Pipe " + pipe.getName() + " starts and ends at node " + pipe.getFromNode(),
            "give it two different nodes");
      }
      list(out, pipe.getFromNode()).add(pipe);
      list(in, pipe.getToNode()).add(pipe);
      list(in, pipe.getFromNode());
      list(out, pipe.getToNode());
    }
    Map<String, Integer> sourceCount = new LinkedHashMap<String, Integer>();
    for (FlareNetworkSource source : sources.values()) {
      Integer count = sourceCount.get(source.getNode());
      sourceCount.put(source.getNode(), count == null ? 1 : count + 1);
      if (!in.containsKey(source.getNode())) {
        problem(errors, "Source " + source.getName() + " discharges to node " + source.getNode()
            + ", which no pipe is connected to", "add its tail pipe");
      } else if (!in.get(source.getNode()).isEmpty() || out.get(source.getNode()).size() != 1) {
        problem(errors,
            "Source " + source.getName() + " must discharge to a node with one pipe leaving it and no pipe entering it",
            "give the source its own node and tail pipe");
      }
    }
    for (Map.Entry<String, Integer> entry : sourceCount.entrySet()) {
      if (entry.getValue() > 1) {
        problem(errors, "Node " + entry.getKey() + " has more than one source", "give each source its own node");
      }
    }
    for (String declared : nodes.keySet()) {
      if (!in.containsKey(declared)) {
        problem(errors, "Node " + declared + " is declared but no pipe is connected to it",
            "remove it or correct its name");
      }
    }
    List<String> ends = new ArrayList<String>();
    for (Map.Entry<String, List<FlareNetworkPipe>> entry : in.entrySet()) {
      String node = entry.getKey();
      validateNode(node, entry.getValue(), out.get(node), sourceCount.containsKey(node), errors);
      if (out.get(node).isEmpty()) {
        ends.add(node);
      }
    }
    if (ends.size() != 1) {
      problem(errors, "The network must have exactly one outlet node, found " + ends,
          "connect all pipes to one tip or remove unused pipes");
    }
    if (topologicalOrder(in, out).size() != in.size()) {
      problem(errors, "The pipes form a closed circuit",
          "check the flow direction (from node, to node) of the pipes in loops");
    }
    return errors;
  }

  /**
   * Checks the pipes connected to one node against its type.
   *
   * @param node node name
   * @param in pipes entering the node
   * @param out pipes leaving the node
   * @param hasSource true if a source discharges to the node
   * @param errors list the problems are added to
   */
  private void validateNode(String node, List<FlareNetworkPipe> in, List<FlareNetworkPipe> out, boolean hasSource,
      List<String[]> errors) {
    FlareNetworkNode declared = nodes.get(node);
    NodeType type = declared == null ? NodeType.CONNECTOR : declared.getType();
    if (hasSource) {
      if (declared != null) {
        problem(errors, "Node " + node + " has a source and cannot also be a " + type, "remove the node declaration");
      }
      return;
    }
    if (in.isEmpty()) {
      problem(errors, "Node " + node + " has no pipe entering it and no source", "add a source or remove the pipe");
      return;
    }
    if (out.isEmpty()) {
      if (type != NodeType.TIP) {
        problem(errors, "Node " + node + " is the outlet of the network but is not a tip",
            "declare it with FlareNetworkNode.tip(\"" + node + "\")");
      }
      return;
    }
    switch (type) {
    case TIP:
      problem(errors, "Tip " + node + " has a pipe leaving it", "make the tip the last node");
      break;
    case KNOCK_OUT_DRUM:
      if (out.size() != 1) {
        problem(errors, "Knock-out drum " + node + " has " + out.size() + " outlet pipes",
            "connect exactly one outlet pipe");
      }
      break;
    case TEE:
      validateTee(declared, in, out, errors);
      break;
    default:
      if (in.size() != 1 || out.size() != 1) {
        problem(errors, "Node " + node + " joins " + (in.size() + out.size()) + " pipes",
            "declare it with FlareNetworkNode.tee(...) or FlareNetworkNode.horizontalKnockOutDrum(...)");
      }
      break;
    }
  }

  /**
   * Checks a tee definition.
   *
   * @param tee tee node
   * @param in pipes entering the tee
   * @param out pipes leaving the tee
   * @param errors list the problems are added to
   */
  private void validateTee(FlareNetworkNode tee, List<FlareNetworkPipe> in, List<FlareNetworkPipe> out,
      List<String[]> errors) {
    String node = tee.getName();
    int count = in.size() + out.size();
    if (count > 3 || out.size() > 2) {
      problem(errors, "Tee " + node + " joins " + count + " pipes with " + out.size() + " outlets",
          "a tee has three legs and at most two outlets; split it into two tees");
      return;
    }
    List<String> names = new ArrayList<String>();
    for (FlareNetworkPipe pipe : in) {
      names.add(pipe.getName());
    }
    for (FlareNetworkPipe pipe : out) {
      names.add(pipe.getName());
    }
    if (tee.getBranchPipe() != null && !names.contains(tee.getBranchPipe())) {
      problem(errors, "Tee " + node + " names branch pipe " + tee.getBranchPipe() + ", which is not connected to it",
          "use one of " + names);
    }
    if (tee.getAngleRunPipe() != null && !names.contains(tee.getAngleRunPipe())) {
      problem(errors,
          "Tee " + node + " names angle run pipe " + tee.getAngleRunPipe() + ", which is not connected to it",
          "use one of " + names);
    }
    TeeMethod method = tee.getTeeMethod();
    boolean needsBranch = method == TeeMethod.GARDEL || method == TeeMethod.SIMPLE || method == TeeMethod.USER;
    if (count == 3 && needsBranch && tee.getBranchPipe() == null) {
      problem(errors, "Tee " + node + " joins three pipes but has no branch pipe",
          "name the branch pipe in FlareNetworkNode.tee(...)");
    }
    if (method == TeeMethod.USER
        && (Double.isNaN(tee.getRunCoefficient()) || Double.isNaN(tee.getBranchCoefficient()))) {
      problem(errors, "Tee " + node + " uses the USER method without coefficients", "call setUserCoefficients");
    }
  }

  /**
   * Returns the list stored under a key, creating it if needed.
   *
   * @param map map of lists
   * @param key key
   * @param <T> element type
   * @return list for the key
   */
  private static <T> List<T> list(Map<String, List<T>> map, String key) {
    List<T> values = map.get(key);
    if (values == null) {
      values = new ArrayList<T>();
      map.put(key, values);
    }
    return values;
  }

  /**
   * Orders the nodes so that every pipe runs from an earlier node to a later node.
   *
   * @param in pipes entering each node
   * @param out pipes leaving each node
   * @return node names in flow order; shorter than the node count if the pipes form a closed circuit
   */
  private static List<String> topologicalOrder(Map<String, List<FlareNetworkPipe>> in,
      Map<String, List<FlareNetworkPipe>> out) {
    Map<String, Integer> pending = new LinkedHashMap<String, Integer>();
    List<String> ready = new ArrayList<String>();
    for (Map.Entry<String, List<FlareNetworkPipe>> entry : in.entrySet()) {
      pending.put(entry.getKey(), entry.getValue().size());
      if (entry.getValue().isEmpty()) {
        ready.add(entry.getKey());
      }
    }
    List<String> result = new ArrayList<String>();
    while (!ready.isEmpty()) {
      String node = ready.remove(0);
      result.add(node);
      for (FlareNetworkPipe pipe : out.get(node)) {
        int left = pending.get(pipe.getToNode()) - 1;
        pending.put(pipe.getToNode(), left);
        if (left == 0) {
          ready.add(pipe.getToNode());
        }
      }
    }
    return result;
  }

  /**
   * Solves the network for the current values of the sources, without reading connected streams again and without
   * updating the outlet stream. Use {@link #run()} in a process model.
   *
   * @throws IllegalStateException if {@link #validate()} reports a problem
   */
  public void solve() {
    List<String> errors = validate();
    if (!errors.isEmpty()) {
      throw new IllegalStateException("Flare network " + getName() + " cannot be solver.solved: " + errors);
    }
    buildTopology();
    warnings.clear();
    int n = dividingNodes.size();
    double[] x = new double[n];
    for (int i = 0; i < n; i++) {
      Double previous = splitFractions.get(dividingNodes.get(i));
      x[i] = previous == null ? 0.5 : Math.max(SPLIT_MARGIN, Math.min(1.0 - SPLIT_MARGIN, previous));
    }
    splitFractions.clear();
    passWarnings = new LinkedHashSet<String>();
    double[] residual = evaluate(x, true);
    solver.converged = n == 0;
    solver.iterations = 0;
    for (int outer = 0; outer < MAX_OUTER_ITERATIONS && n > 0; outer++) {
      for (int it = 0; it < MAX_NEWTON_ITERATIONS && norm(residual) > 0.01 * RESIDUAL_TOLERANCE; it++) {
        solver.iterations++;
        double[] step = newtonStep(x, residual);
        if (step == null) {
          break;
        }
        double base = norm(residual);
        double scale = 1.0;
        for (double value : step) {
          scale = Math.min(scale, 0.25 / Math.max(Math.abs(value), 1.0e-12));
        }
        for (int search = 0; search < 10; search++) {
          double[] trial = new double[n];
          for (int j = 0; j < n; j++) {
            trial[j] = Math.max(SPLIT_MARGIN, Math.min(1.0 - SPLIT_MARGIN, x[j] + scale * step[j]));
          }
          double[] trialResidual = evaluate(trial, false);
          if (norm(trialResidual) < base || search == 9) {
            x = trial;
            residual = trialResidual;
            break;
          }
          scale *= 0.5;
        }
      }
      residual = evaluate(x, true);
      logger.debug("flare network {} pass {} residual {}", getName(), outer, norm(residual));
      if (norm(residual) < RESIDUAL_TOLERANCE) {
        solver.converged = true;
        break;
      }
    }
    passWarnings = new LinkedHashSet<String>();
    evaluate(x, false);
    storeResults(x);
    solver.solved = true;
  }

  /**
   * Calculates the Newton step for the flow splits from a finite-difference Jacobian.
   *
   * @param x current split fractions
   * @param residual residuals at x
   * @return step in the split fractions, or null if the Jacobian is singular
   */
  private double[] newtonStep(double[] x, double[] residual) {
    int n = x.length;
    SimpleMatrix jacobian = new SimpleMatrix(n, n);
    for (int j = 0; j < n; j++) {
      double[] shifted = x.clone();
      double delta = x[j] < 0.5 ? 1.0e-4 : -1.0e-4;
      shifted[j] += delta;
      double[] shiftedResidual = evaluate(shifted, false);
      for (int i = 0; i < n; i++) {
        jacobian.set(i, j, (shiftedResidual[i] - residual[i]) / delta);
      }
    }
    SimpleMatrix rhs = new SimpleMatrix(n, 1);
    for (int i = 0; i < n; i++) {
      rhs.set(i, 0, -residual[i]);
    }
    double[] step = new double[n];
    try {
      SimpleMatrix solution = jacobian.solve(rhs);
      for (int i = 0; i < n; i++) {
        step[i] = solution.get(i, 0);
        if (Double.isNaN(step[i]) || Double.isInfinite(step[i])) {
          return null;
        }
      }
    } catch (RuntimeException ex) {
      logger.debug("flare network {}: singular split Jacobian: {}", getName(), ex.getMessage());
      return null;
    }
    return step;
  }

  /**
   * Largest absolute value of a vector.
   *
   * @param values vector
   * @return largest absolute value, 0 for an empty vector
   */
  private static double norm(double[] values) {
    double max = 0.0;
    for (double value : values) {
      max = Math.max(max, Math.abs(value));
    }
    return max;
  }

  /**
   * Builds the node order, the pipe lists of each node and the source streams.
   */
  private void buildTopology() {
    Map<String, List<FlareNetworkPipe>> in = new LinkedHashMap<String, List<FlareNetworkPipe>>();
    Map<String, List<FlareNetworkPipe>> out = new LinkedHashMap<String, List<FlareNetworkPipe>>();
    incoming = new LinkedHashMap<String, List<PipeState>>();
    outgoing = new LinkedHashMap<String, List<PipeState>>();
    for (FlareNetworkPipe pipe : pipes.values()) {
      PipeState state = new PipeState(pipe);
      list(out, pipe.getFromNode()).add(pipe);
      list(in, pipe.getToNode()).add(pipe);
      list(in, pipe.getFromNode());
      list(out, pipe.getToNode());
      list(outgoing, pipe.getFromNode()).add(state);
      list(incoming, pipe.getToNode()).add(state);
      list(incoming, pipe.getFromNode());
      list(outgoing, pipe.getToNode());
    }
    order = topologicalOrder(in, out);
    nodeSources = new LinkedHashMap<String, List<FlareNetworkSource>>();
    Map<String, FlareGasStream> previousStreams = sourceStreams;
    sourceStreams = new LinkedHashMap<String, FlareGasStream>();
    nodeStreams = new LinkedHashMap<String, FlareGasStream>();
    if (mixCache == null || sourceSignatures == null) {
      mixCache = new LinkedHashMap<String, MixRecord>();
      sourceSignatures = new LinkedHashMap<String, double[]>();
    }
    solver.tableMinBara = 0.5 * solver.atmosphericPressurePa / 1.0e5;
    solver.tableMaxBara = 2.0 * solver.atmosphericPressurePa / 1.0e5;
    for (FlareNetworkSource source : sources.values()) {
      solver.tableMaxBara = Math.max(solver.tableMaxBara, source.getUpstreamPressure());
    }
    for (FlareNetworkSource source : sources.values()) {
      list(nodeSources, source.getNode()).add(source);
      if (source.getMassFlow() > MIN_FLOW) {
        double[] state = source.stateSignature();
        double[] signature = Arrays.copyOf(state, state.length + 3);
        signature[state.length] = solver.tableMinBara;
        signature[state.length + 1] = solver.tableMaxBara;
        signature[state.length + 2] = solver.propertyTablePoints;
        FlareGasStream stream = previousStreams == null ? null : previousStreams.get(source.getName());
        if (stream == null || !Arrays.equals(signature, sourceSignatures.get(source.getName()))) {
          stream = FlareGasStream.atConditions(source.getFluid(), source.getUpstreamPressure(),
              source.getUpstreamTemperature());
          stream.tabulate(solver.tableMinBara, solver.tableMaxBara, solver.propertyTablePoints);
          sourceSignatures.put(source.getName(), signature);
        }
        sourceStreams.put(source.getName(), stream);
      }
    }
    dividingNodes = new ArrayList<String>();
    for (String node : order) {
      List<PipeState> legs = outgoing.get(node);
      if (legs.size() == 2) {
        FlareNetworkNode tee = nodes.get(node);
        if (tee != null && legs.get(1).pipe.getName().equals(tee.getBranchPipe())) {
          Collections.swap(legs, 0, 1);
        }
        dividingNodes.add(node);
      }
    }
  }

  /**
   * Calculates flows, streams and pressures for given flow splits.
   *
   * @param x fraction of the flow through each dividing node that takes its first outlet pipe
   * @param rebuildStreams true to mix the streams again for the new flows; false to keep the streams of the last
   * rebuild and change only the flows
   * @return pressure mismatch at each dividing node, divided by the atmospheric pressure
   */
  private double[] evaluate(double[] x, boolean rebuildStreams) {
    for (String node : order) {
      double total = 0.0;
      List<FlareGasStream> parts = new ArrayList<FlareGasStream>();
      List<Double> flows = new ArrayList<Double>();
      for (PipeState state : incoming.get(node)) {
        if (state.flow > MIN_FLOW && state.stream != null) {
          total += state.flow;
          parts.add(state.stream);
          flows.add(state.flow);
        }
      }
      List<FlareNetworkSource> here = nodeSources.get(node);
      if (here != null) {
        for (FlareNetworkSource source : here) {
          if (source.getMassFlow() > MIN_FLOW) {
            total += source.getMassFlow();
            parts.add(sourceStreams.get(source.getName()));
            flows.add(source.getMassFlow());
          }
        }
      }
      if (rebuildStreams || (nodeStreams.get(node) == null && !parts.isEmpty())) {
        nodeStreams.put(node, mixAtNode(node, parts, flows));
      }
      FlareGasStream stream = nodeStreams.get(node);
      List<PipeState> legs = outgoing.get(node);
      if (legs.size() == 1) {
        legs.get(0).flow = total;
        legs.get(0).stream = stream;
      } else if (legs.size() == 2) {
        double fraction = x[dividingNodes.indexOf(node)];
        legs.get(0).flow = fraction * total;
        legs.get(1).flow = (1.0 - fraction) * total;
        legs.get(0).stream = stream;
        legs.get(1).stream = stream;
      }
    }
    double[] residual = new double[x.length];
    for (int i = order.size() - 1; i >= 0; i--) {
      solveNode(order.get(i), residual);
    }
    return residual;
  }

  /**
   * Mixes the streams entering a node.
   *
   * @param node node name
   * @param parts streams with flow
   * @param flows mass flow of each stream, kg/s
   * @return stream leaving the node, or null without flow
   */
  private FlareGasStream mixAtNode(String node, List<FlareGasStream> parts, List<Double> flows) {
    if (parts.isEmpty()) {
      return null;
    }
    boolean same = true;
    double total = 0.0;
    for (int i = 0; i < parts.size(); i++) {
      same = same && parts.get(i) == parts.get(0);
      total += flows.get(i);
    }
    if (same) {
      return parts.get(0);
    }
    FlareGasStream[] streams = parts.toArray(new FlareGasStream[0]);
    double[] fractions = new double[streams.length];
    double[] mass = new double[streams.length];
    for (int i = 0; i < streams.length; i++) {
      mass[i] = flows.get(i);
      fractions[i] = mass[i] / total;
    }
    MixRecord record = mixCache.get(node);
    if (record != null && record.parts.length == streams.length) {
      boolean reuse = true;
      for (int i = 0; i < streams.length; i++) {
        reuse = reuse && record.parts[i] == streams[i] && Math.abs(record.fractions[i] - fractions[i]) < 1.0e-9;
      }
      if (reuse) {
        return record.result;
      }
    }
    record = new MixRecord();
    record.parts = streams;
    record.fractions = fractions;
    record.result = FlareGasStream.mix(streams, mass);
    record.result.tabulate(solver.tableMinBara, solver.tableMaxBara, solver.propertyTablePoints);
    mixCache.put(node, record);
    return record.result;
  }

  /**
   * Calculates the outlet pressure of the pipes entering a node from the inlet pressure of the pipes leaving it, and
   * then the inlet pressure of the entering pipes.
   *
   * @param node node name
   * @param residual array receiving the pressure mismatch of dividing nodes
   */
  private void solveNode(String node, double[] residual) {
    List<PipeState> in = incoming.get(node);
    List<PipeState> out = outgoing.get(node);
    if (in.isEmpty()) {
      return;
    }
    FlareNetworkNode declared = nodes.get(node);
    NodeType type = declared == null ? NodeType.CONNECTOR : declared.getType();
    double[] upstream = new double[in.size()];
    if (type == NodeType.TIP) {
      solveTip(declared, in, upstream);
    } else if (type == NodeType.KNOCK_OUT_DRUM) {
      solveDrum(declared, in, out.get(0), upstream);
    } else if (out.size() == 2) {
      PipeState common = in.get(0);
      double first = dividingLeg(declared, common, out.get(0), out);
      double second = dividingLeg(declared, common, out.get(1), out);
      upstream[0] = 0.5 * (first + second);
      residual[dividingNodes.indexOf(node)] = common.flow > MIN_FLOW ? (first - second) / solver.atmosphericPressurePa
          : 0.0;
    } else if (type == NodeType.TEE) {
      solveCombiningTee(declared, in, out.get(0), upstream);
    } else {
      PipeState down = out.get(0);
      PipeState up = in.get(0);
      upstream[0] = up.flow > MIN_FLOW
          ? FlareCompressibleFlow.sizeChange(up.stream, up.flow, up.area, down.area, down.inletPa, null)
          : down.inletPa;
    }
    for (int i = 0; i < in.size(); i++) {
      finishPipe(in.get(i), upstream[i]);
    }
  }

  /**
   * Sets the outlet pressure of a pipe, raised to the sonic pressure if needed, and integrates to its inlet.
   *
   * @param state pipe state
   * @param outletPa static pressure imposed by the downstream node, Pa
   */
  private void finishPipe(PipeState state, double outletPa) {
    state.choked = false;
    state.friction = Double.NaN;
    if (state.flow <= MIN_FLOW || state.stream == null) {
      state.outletPa = outletPa;
      state.inletPa = outletPa;
      return;
    }
    double flux = state.flow / state.area;
    double sonic = state.stream.chokePressure(flux);
    if (outletPa < sonic) {
      state.choked = true;
      outletPa = sonic;
    }
    state.outletPa = outletPa;
    state.friction = FlareCompressibleFlow.frictionFactor(state.stream, flux, state.pipe.getInsideDiameter(),
        state.pipe.getRoughness() / state.pipe.getInsideDiameter(), outletPa);
    state.inletPa = FlareCompressibleFlow.pipeInletPressure(state.stream, state.flow, state.pipe, outletPa,
        solver.elementsPerPipe);
  }

  /**
   * Pressure at the end of the pipes entering the tip.
   *
   * @param tip tip node
   * @param in pipes entering the tip
   * @param upstream array receiving the static pressure at the end of each pipe, Pa
   */
  private void solveTip(FlareNetworkNode tip, List<PipeState> in, double[] upstream) {
    double total = 0.0;
    double heat = 0.0;
    for (PipeState state : in) {
      if (state.flow > MIN_FLOW) {
        total += state.flow;
        heat += state.flow * state.stream.temperature(solver.atmosphericPressurePa);
      }
    }
    Arrays.fill(upstream, solver.atmosphericPressurePa);
    if (!(total > MIN_FLOW)) {
      return;
    }
    double curve = tip.tipCurvePressureDrop(total, heat / total);
    for (int i = 0; i < in.size(); i++) {
      PipeState state = in.get(i);
      if (state.flow <= MIN_FLOW) {
        continue;
      }
      if (!Double.isNaN(curve)) {
        upstream[i] = solver.atmosphericPressurePa + curve;
        continue;
      }
      double p = solver.atmosphericPressurePa;
      for (int it = 0; it < 50 && tip.getTipLossCoefficient() > 0.0; it++) {
        double next = solver.atmosphericPressurePa + tip.getTipLossCoefficient()
            * FlareCompressibleFlow.dynamicPressure(state.flow, state.area, state.stream.density(p));
        if (Math.abs(next - p) < 1.0e-10 * p) {
          p = next;
          break;
        }
        p = 0.5 * (p + next);
      }
      upstream[i] = p;
    }
  }

  /**
   * Pressure at the end of the pipes entering a knock-out drum.
   *
   * @param drum drum node
   * @param in pipes entering the drum
   * @param outlet pipe leaving the drum
   * @param upstream array receiving the static pressure at the end of each inlet pipe, Pa
   */
  private void solveDrum(FlareNetworkNode drum, List<PipeState> in, PipeState outlet, double[] upstream) {
    double body = outlet.inletPa;
    double vapourArea = drum.getVapourArea();
    if (outlet.flow > MIN_FLOW) {
      double sigma = Math.min(1.0, outlet.area / vapourArea);
      double dynamic = FlareCompressibleFlow.dynamicPressure(outlet.flow, outlet.area,
          outlet.stream.density(outlet.inletPa));
      body += (FlareFittingLosses.contractionLossCoefficient(sigma) + 1.0 - sigma * sigma) * dynamic;
    }
    for (int i = 0; i < in.size(); i++) {
      PipeState state = in.get(i);
      upstream[i] = state.flow > MIN_FLOW && state.area < vapourArea
          ? FlareCompressibleFlow.sizeChange(state.stream, state.flow, state.area, vapourArea, body, null)
          : body;
    }
  }

  /**
   * Finds the pipe state of the branch of a tee among the pipes at the tee.
   *
   * @param tee tee node, or null
   * @param first pipes entering or leaving the tee
   * @param second further pipes at the tee
   * @return state of the branch pipe, or null if the tee has no branch pipe in the network
   */
  private static PipeState branchOf(FlareNetworkNode tee, List<PipeState> first, List<PipeState> second) {
    if (tee == null || tee.getBranchPipe() == null) {
      return null;
    }
    for (PipeState state : first) {
      if (state.pipe.getName().equals(tee.getBranchPipe())) {
        return state;
      }
    }
    for (PipeState state : second) {
      if (state.pipe.getName().equals(tee.getBranchPipe())) {
        return state;
      }
    }
    return null;
  }

  /**
   * Angle by which the branch flow turns in a tee, for the Gardel coefficients.
   *
   * @param tee tee node
   * @param common pipe on the leg that carries the whole flow
   * @return angle, radians
   */
  private static double deflection(FlareNetworkNode tee, FlareNetworkPipe common) {
    double angle = tee.getAngle();
    if (common.getName().equals(tee.getAngleRunPipe())) {
      angle = 180.0 - angle;
    }
    return Math.toRadians(angle);
  }

  /**
   * Limits a flow ratio to the range 0 to 1.
   *
   * @param ratio flow ratio
   * @return ratio within 0 to 1
   */
  private static double unit(double ratio) {
    return Math.max(0.0, Math.min(1.0, ratio));
  }

  /**
   * Pressure at the end of the pipes entering a tee that has one outlet pipe.
   *
   * @param tee tee node
   * @param in pipes entering the tee
   * @param common pipe leaving the tee
   * @param upstream array receiving the static pressure at the end of each entering pipe, Pa
   */
  private void solveCombiningTee(FlareNetworkNode tee, List<PipeState> in, PipeState common, double[] upstream) {
    double p3 = common.inletPa;
    Arrays.fill(upstream, p3);
    if (common.flow <= MIN_FLOW) {
      return;
    }
    double rho3 = common.stream.density(p3);
    double dynamic3 = FlareCompressibleFlow.dynamicPressure(common.flow, common.area, rho3);
    double total3 = p3 + dynamic3;
    double volume3 = common.flow / rho3;
    PipeState branch = branchOf(tee, in, Collections.singletonList(common));
    boolean intoBranch = branch == common;
    int flowing = 0;
    for (PipeState state : in) {
      flowing += state.flow > MIN_FLOW ? 1 : 0;
    }
    TeeMethod method = tee.getTeeMethod();
    if (method == TeeMethod.GARDEL && intoBranch && flowing > 1) {
      passWarnings.add("Tee " + tee.getName() + ": both run legs flow into the branch, which the Gardel method does"
          + " not cover; a sudden size change is used for each leg.");
      method = TeeMethod.SIZE_CHANGE;
    }
    boolean rightAngle = Math.abs(tee.getAngle() - 90.0) < 1.0e-6;
    double theta = deflection(tee, common.pipe);
    double branchVolume = 0.0;
    if (method == TeeMethod.GARDEL && !intoBranch && branch != null && branch.flow > MIN_FLOW) {
      double ps = p3;
      double areaRatio = branch.area / common.area;
      for (int it = 0; it < 100; it++) {
        double q = branch.flow / branch.stream.density(ps) / volume3;
        q = flowing == 1 ? Math.min(q, 1.0) : unit(q);
        double k = FlareFittingLosses.gardelCombiningBranch(q, areaRatio, theta, tee.getFilletRatio());
        double next = FlareCompressibleFlow.staticFromTotal(branch.stream, branch.flow, branch.area,
            total3 + k * dynamic3);
        if (Math.abs(next - ps) < 1.0e-10 * ps) {
          ps = next;
          break;
        }
        ps = next;
      }
      upstream[in.indexOf(branch)] = ps;
      branchVolume = branch.flow / branch.stream.density(ps);
    }
    for (int i = 0; i < in.size(); i++) {
      PipeState state = in.get(i);
      if (state.flow <= MIN_FLOW) {
        continue;
      }
      boolean branchLeg = state == branch || intoBranch;
      switch (method) {
      case EQUAL_STATIC_PRESSURE:
        upstream[i] = p3;
        break;
      case SIZE_CHANGE:
        upstream[i] = FlareCompressibleFlow.sizeChange(state.stream, state.flow, state.area, common.area, p3, null);
        break;
      case SIMPLE:
        upstream[i] = p3 + FlareFittingLosses.simpleTeeCoefficient(branchLeg, rightAngle) * dynamic3;
        break;
      case USER:
        upstream[i] = FlareCompressibleFlow.staticFromTotal(state.stream, state.flow, state.area,
            total3 + (branchLeg ? tee.getBranchCoefficient() : tee.getRunCoefficient()) * dynamic3);
        break;
      default:
        if (intoBranch) {
          upstream[i] = gardelRunIntoBranch(tee, state, common, total3);
        } else if (state != branch) {
          double areaRatio = branchVolume > 0.0 ? branch.area / common.area : 1.0;
          double k = FlareFittingLosses.gardelCombiningRun(unit(branchVolume / volume3), areaRatio, theta,
              tee.getFilletRatio());
          double body = FlareCompressibleFlow.staticFromTotal(state.stream, state.flow, common.area,
              total3 + k * dynamic3);
          upstream[i] = FlareCompressibleFlow.sizeChange(state.stream, state.flow, state.area, common.area, body, null);
        }
        break;
      }
    }
  }

  /**
   * Pressure at the end of a run pipe whose whole flow turns into the branch of a tee (Gardel dividing-branch
   * coefficient at a flow ratio of one).
   *
   * @param tee tee node
   * @param run pipe entering the tee on a run leg
   * @param branch pipe leaving the tee on the branch
   * @param branchTotalPa total pressure at the inlet of the branch pipe, Pa
   * @return static pressure at the end of the run pipe, Pa
   */
  private static double gardelRunIntoBranch(FlareNetworkNode tee, PipeState run, PipeState branch,
      double branchTotalPa) {
    double k = FlareFittingLosses.gardelDividingBranch(1.0, branch.area / run.area, deflection(tee, run.pipe),
        tee.getFilletRatio());
    double p = branchTotalPa;
    for (int it = 0; it < 200; it++) {
      double next = branchTotalPa
          + (k - 1.0) * FlareCompressibleFlow.dynamicPressure(run.flow, run.area, run.stream.density(p));
      if (Math.abs(next - p) < 1.0e-10 * p) {
        return next;
      }
      p = 0.5 * (p + next);
    }
    return p;
  }

  /**
   * Pressure at the end of the pipe entering a dividing tee, as required by one of its two outlet pipes.
   *
   * @param tee tee node
   * @param common pipe entering the tee
   * @param leg outlet pipe considered
   * @param out both outlet pipes
   * @return static pressure at the end of the entering pipe, Pa
   */
  private double dividingLeg(FlareNetworkNode tee, PipeState common, PipeState leg, List<PipeState> out) {
    if (common.flow <= MIN_FLOW) {
      return leg.inletPa;
    }
    TeeMethod method = tee.getTeeMethod();
    FlareGasStream stream = common.stream;
    if (method == TeeMethod.EQUAL_STATIC_PRESSURE || leg.flow <= MIN_FLOW) {
      return leg.inletPa;
    }
    if (method == TeeMethod.SIZE_CHANGE) {
      return FlareCompressibleFlow.sizeChange(stream, leg.flow, common.area, leg.area, leg.inletPa, null);
    }
    PipeState branch = branchOf(tee, out, Collections.singletonList(common));
    boolean fromBranch = branch == common || branch == null;
    boolean branchLeg = leg == branch || fromBranch;
    double legRho = stream.density(leg.inletPa);
    double legTotal = leg.inletPa + FlareCompressibleFlow.dynamicPressure(leg.flow, leg.area, legRho);
    double legVolume = leg.flow / legRho;
    double branchVolume = fromBranch ? legVolume : branch.flow / stream.density(branch.inletPa);
    double areaRatio = (fromBranch ? leg.area : branch.area) / common.area;
    double theta = fromBranch ? 0.5 * Math.PI : deflection(tee, common.pipe);
    if (method == TeeMethod.GARDEL && fromBranch) {
      passWarnings.add("Tee " + tee.getName() + ": the flow enters through the branch and divides into both run legs,"
          + " which the Gardel method does not cover; each leg is treated as a 90 degree dividing branch.");
    }
    boolean rightAngle = Math.abs(tee.getAngle() - 90.0) < 1.0e-6;
    double p = leg.inletPa;
    for (int it = 0; it < 200; it++) {
      double rho3 = stream.density(p);
      double dynamic3 = FlareCompressibleFlow.dynamicPressure(common.flow, common.area, rho3);
      double next;
      if (method == TeeMethod.SIMPLE) {
        next = leg.inletPa + FlareFittingLosses.simpleTeeCoefficient(branchLeg, rightAngle) * dynamic3;
      } else if (method == TeeMethod.USER) {
        next = legTotal + ((branchLeg ? tee.getBranchCoefficient() : tee.getRunCoefficient()) - 1.0) * dynamic3;
      } else {
        double q = unit(branchVolume / (common.flow / rho3));
        double k = branchLeg ? FlareFittingLosses.gardelDividingBranch(q, areaRatio, theta, tee.getFilletRatio())
            : FlareFittingLosses.gardelDividingRun(q);
        next = legTotal + (k - 1.0) * dynamic3;
      }
      if (Math.abs(next - p) < 1.0e-10 * p) {
        return next;
      }
      p = 0.5 * (p + next);
    }
    return p;
  }

  /**
   * Copies the solution to the pipes and sources and collects the warnings.
   *
   * @param x solved flow splits
   */
  private void storeResults(double[] x) {
    Map<FlareGasStream, double[]> range = new IdentityHashMap<FlareGasStream, double[]>();
    for (List<PipeState> states : outgoing.values()) {
      for (PipeState state : states) {
        state.pipe.setResult(state.stream, state.flow, state.inletPa, state.outletPa, state.friction, state.choked);
        if (state.choked) {
          warnings.add("Pipe " + state.pipe.getName() + " is choked at its outlet (Mach 1): the pipe is too small for"
              + " this flow.");
        }
        if (state.flow > MIN_FLOW) {
          double[] limits = range.get(state.stream);
          if (limits == null) {
            limits = new double[] {state.outletPa, state.inletPa};
            range.put(state.stream, limits);
          }
          limits[0] = Math.min(limits[0], state.outletPa);
          limits[1] = Math.max(limits[1], state.inletPa);
        }
      }
    }
    for (FlareNetworkSource source : sources.values()) {
      PipeState tail = outgoing.get(source.getNode()).get(0);
      FlareGasStream stream = sourceStreams.get(source.getName());
      if (stream == null) {
        source.setResult(tail.inletPa, Double.NaN, Double.NaN, false);
        continue;
      }
      boolean[] sonic = new boolean[1];
      double back = tail.inletPa;
      if (!Double.isNaN(source.getOutletFlangeDiameter())) {
        double flange = 0.25 * Math.PI * source.getOutletFlangeDiameter() * source.getOutletFlangeDiameter();
        back = FlareCompressibleFlow.sizeChange(stream, source.getMassFlow(), flange, tail.area, tail.inletPa, sonic);
      }
      source.setResult(back, stream.temperature(back), stream.getMolarMass(), sonic[0]);
      if (sonic[0]) {
        warnings.add("Source " + source.getName() + ": the flow is sonic in the contraction from the outlet flange to"
            + " pipe " + tail.pipe.getName() + ".");
      }
      if (back >= source.getUpstreamPressure() * 1.0e5) {
        warnings.add("Source " + source.getName() + ": the back pressure " + round(back / 1.0e5)
            + " bara is not below the upstream pressure " + round(source.getUpstreamPressure())
            + " bara; the source cannot relieve this flow.");
      }
      double[] limits = range.get(stream);
      if (limits != null) {
        limits[1] = Math.max(limits[1], source.getUpstreamPressure() * 1.0e5);
      }
    }
    for (int i = 0; i < x.length; i++) {
      String node = dividingNodes.get(i);
      splitFractions.put(node, x[i]);
      if (x[i] <= 2.0 * SPLIT_MARGIN || x[i] >= 1.0 - 2.0 * SPLIT_MARGIN) {
        List<PipeState> legs = outgoing.get(node);
        warnings.add("Node " + node + ": all flow takes one outlet pipe; the flow in pipe "
            + legs.get(x[i] < 0.5 ? 0 : 1).pipe.getName() + " may be opposite to the direction given.");
      }
    }
    if (!solver.converged) {
      warnings.add("The flow split between parallel pipes did not converge; pressures at dividing nodes differ.");
    }
    warnings.addAll(passWarnings);
    if (solver.liquidCheck) {
      for (Map.Entry<FlareGasStream, double[]> entry : range.entrySet()) {
        for (double pressure : entry.getValue()) {
          double liquid = entry.getKey().liquidMoleFraction(pressure / 1.0e5);
          if (liquid > 1.0e-6) {
            warnings.add("A stream of molar mass " + round(entry.getKey().getMolarMass()) + " kg/kmol forms "
                + round(100.0 * liquid) + " mol% liquid at " + round(pressure / 1.0e5)
                + " bara in an equilibrium flash; the network model treats it as gas.");
          }
        }
      }
    }
  }

  /**
   * Rounds a number to four significant digits for messages.
   *
   * @param value number
   * @return rounded number
   */
  private static double round(double value) {
    if (value == 0.0 || Double.isNaN(value) || Double.isInfinite(value)) {
      return value;
    }
    double scale = Math.pow(10.0, 3 - (int) Math.floor(Math.log10(Math.abs(value))));
    return Math.round(value * scale) / scale;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Reads the connected streams and valves, solves the network and updates the outlet stream.
   * </p>
   */
  @Override
  public void run(UUID id) {
    for (FlareNetworkSource source : sources.values()) {
      source.refresh();
    }
    solve();
    updateOutletStream(id);
    if (solver.updateValveOutletPressure) {
      for (FlareNetworkSource source : sources.values()) {
        source.applyBackPressureToValve();
      }
    }
    setCalculationIdentifier(id);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The network is solved for the source flows of the time step, without accumulation of gas in the headers, and the
   * highest back pressure, Mach number and &rho;v<sup>2</sup> reached so far are kept. The flow split of the previous
   * step is the starting point and gas properties are reused for sources whose upstream state has not changed, so a
   * time step costs little more than one pass through the pipes.
   * </p>
   */
  @Override
  public void runTransient(double dt, UUID id) {
    boolean repeated = id != null && id.equals(getCalculationIdentifier());
    run(id);
    if (!repeated) {
      increaseTime(dt);
    }
    recordPeaks();
  }

  /**
   * Updates the highest values reached in a transient calculation with the current solution.
   */
  private void recordPeaks() {
    double total = 0.0;
    for (FlareNetworkSource source : sources.values()) {
      total += source.getMassFlow();
      if (source.getMassFlow() > MIN_FLOW) {
        raise(peakBackPressureBara, source.getName(), source.getBackPressure());
      }
    }
    for (FlareNetworkPipe pipe : pipes.values()) {
      raise(peakMach, pipe.getName(), pipe.getMaxMach());
      raise(peakRhoV2, pipe.getName(), pipe.getMaxRhoV2());
    }
    if (total > solver.peakTotalFlowKgPerS) {
      solver.peakTotalFlowKgPerS = total;
      solver.timeOfPeakTotalFlow = getTime();
    }
  }

  /**
   * Stores a value under a key if it is higher than the value already stored.
   *
   * @param map map of highest values
   * @param key key
   * @param value new value
   */
  private static void raise(Map<String, Double> map, String key, double value) {
    Double stored = map.get(key);
    if (!Double.isNaN(value) && (stored == null || value > stored)) {
      map.put(key, value);
    }
  }

  /**
   * Clears the highest values kept from a transient calculation.
   */
  public void resetPeaks() {
    peakBackPressureBara.clear();
    peakMach.clear();
    peakRhoV2.clear();
    solver.peakTotalFlowKgPerS = 0.0;
    solver.timeOfPeakTotalFlow = Double.NaN;
  }

  /**
   * Returns the highest back pressure of a source during a transient calculation.
   *
   * @param sourceName source name
   * @return back pressure, bara, or NaN if the source has not relieved
   */
  public double getPeakBackPressure(String sourceName) {
    Double value = peakBackPressureBara.get(sourceName);
    return value == null ? Double.NaN : value;
  }

  /**
   * Returns the highest Mach number of a pipe during a transient calculation.
   *
   * @param pipeName pipe name
   * @return Mach number, or NaN before a transient calculation
   */
  public double getPeakMach(String pipeName) {
    Double value = peakMach.get(pipeName);
    return value == null ? Double.NaN : value;
  }

  /**
   * Returns the highest &rho;v<sup>2</sup> of a pipe during a transient calculation.
   *
   * @param pipeName pipe name
   * @return momentum flux, kg/(m s2), or NaN before a transient calculation
   */
  public double getPeakRhoV2(String pipeName) {
    Double value = peakRhoV2.get(pipeName);
    return value == null ? Double.NaN : value;
  }

  /**
   * Returns the highest total source flow during a transient calculation.
   *
   * @return mass flow, kg/s
   */
  public double getPeakTotalFlow() {
    return solver.peakTotalFlowKgPerS;
  }

  /**
   * Returns the time at which the total source flow was highest during a transient calculation.
   *
   * @return time, s, or NaN before a transient calculation
   */
  public double getTimeOfPeakTotalFlow() {
    return solver.timeOfPeakTotalFlow;
  }

  /**
   * Returns the mixed gas leaving the network at the tip, at atmospheric pressure and the calculated tip temperature.
   *
   * @return outlet stream, or null before a source has been added
   */
  public StreamInterface getOutletStream() {
    return solver.outletStream;
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    if (solver.outletStream == null) {
      return Collections.emptyList();
    }
    return Collections.singletonList(solver.outletStream);
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    List<StreamInterface> inlets = new ArrayList<StreamInterface>();
    for (FlareNetworkSource source : sources.values()) {
      if (source.connectedStream() != null) {
        inlets.add(source.connectedStream());
      }
    }
    return inlets;
  }

  /**
   * Sets the outlet stream to the mixture of the sources at the tip.
   *
   * @param id calculation identifier
   */
  private void updateOutletStream(UUID id) {
    if (solver.outletStream == null) {
      return;
    }
    SystemInterface mixed = null;
    for (FlareNetworkSource source : sources.values()) {
      if (source.getMassFlow() > MIN_FLOW) {
        SystemInterface part = source.getFluid();
        part.setTotalFlowRate(source.getMassFlow(), "kg/sec");
        if (mixed == null) {
          mixed = part;
        } else {
          mixed.addFluid(part);
        }
      }
    }
    if (mixed == null) {
      solver.outletStream.getFluid().setTotalFlowRate(0.0, "kg/sec");
      solver.outletStream.setCalculationIdentifier(id);
      return;
    }
    double flow = 0.0;
    double heat = 0.0;
    for (PipeState state : incoming.get(order.get(order.size() - 1))) {
      if (state.flow > MIN_FLOW) {
        flow += state.flow;
        heat += state.flow * state.stream.temperature(state.outletPa);
      }
    }
    mixed.setPressure(solver.atmosphericPressurePa / 1.0e5);
    mixed.setTemperature(heat / flow);
    solver.outletStream.setThermoSystem(mixed);
    solver.outletStream.run(id);
  }

  /**
   * Returns the internal volume of the pipes.
   *
   * @return volume, m3
   */
  public double getPipeVolume() {
    double volume = 0.0;
    for (FlareNetworkPipe pipe : pipes.values()) {
      volume += pipe.getFlowArea() * pipe.getLength();
    }
    return volume;
  }

  /**
   * Returns the mass of gas in the pipes that carry flow, from the mean of the inlet and outlet density of each pipe.
   * It is the line pack that a quasi-steady transient calculation neglects.
   *
   * @return gas inventory, kg
   * @throws IllegalStateException if the network has not been solved
   */
  public double getGasInventory() {
    requireSolved();
    double mass = 0.0;
    for (FlareNetworkPipe pipe : pipes.values()) {
      if (pipe.getMassFlow() > MIN_FLOW) {
        mass += pipe.getFlowArea() * pipe.getLength() * 0.5 * (pipe.getInletDensity() + pipe.getOutletDensity());
      }
    }
    return mass;
  }

  /**
   * Returns the time the gas spends in the network: the gas inventory divided by the total source flow. A transient
   * calculation with this unit is valid when the source flows change slowly compared with this time.
   *
   * @return residence time, s, or NaN without flow
   * @throws IllegalStateException if the network has not been solved
   */
  public double getResidenceTime() {
    double total = 0.0;
    for (FlareNetworkSource source : sources.values()) {
      total += source.getMassFlow();
    }
    return total > MIN_FLOW ? getGasInventory() / total : Double.NaN;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Besides constraints added by the user, the map holds three constraints with a design value of 1:
   * {@link #MACH_CONSTRAINT}, {@link #RHO_V2_CONSTRAINT} and {@link #BACK_PRESSURE_CONSTRAINT}. Each reports the
   * highest ratio of a solved value to the limit set on a pipe or source, and 0 when no such limit is set.
   * </p>
   */
  @Override
  public Map<String, CapacityConstraint> getCapacityConstraints() {
    if (limitConstraints == null) {
      limitConstraints = new LinkedHashMap<String, CapacityConstraint>();
      limitConstraints.put(MACH_CONSTRAINT,
          limitConstraint(MACH_CONSTRAINT, "Highest ratio of pipe Mach number to its limit", new DoubleSupplier() {
            @Override
            public double getAsDouble() {
              return solver.solved ? machUtilisation() : 0.0;
            }
          }));
      limitConstraints.put(RHO_V2_CONSTRAINT,
          limitConstraint(RHO_V2_CONSTRAINT, "Highest ratio of pipe rho v2 to its limit", new DoubleSupplier() {
            @Override
            public double getAsDouble() {
              return solver.solved ? rhoV2Utilisation() : 0.0;
            }
          }));
      limitConstraints.put(BACK_PRESSURE_CONSTRAINT, limitConstraint(BACK_PRESSURE_CONSTRAINT,
          "Highest ratio of source back pressure to its allowable back pressure", new DoubleSupplier() {
            @Override
            public double getAsDouble() {
              return solver.solved ? backPressureUtilisation() : 0.0;
            }
          }));
    }
    Map<String, CapacityConstraint> all = new LinkedHashMap<String, CapacityConstraint>(super.getCapacityConstraints());
    all.putAll(limitConstraints);
    return Collections.unmodifiableMap(all);
  }

  /** {@inheritDoc} */
  @Override
  public CapacityConstraint getBottleneckConstraint() {
    CapacityConstraint bottleneck = null;
    double highest = -1.0;
    for (CapacityConstraint constraint : getCapacityConstraints().values()) {
      if (constraint.isEnabled() && constraint.getUtilization() > highest) {
        highest = constraint.getUtilization();
        bottleneck = constraint;
      }
    }
    return bottleneck;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxUtilization() {
    CapacityConstraint bottleneck = getBottleneckConstraint();
    return bottleneck == null ? 0.0 : Math.max(bottleneck.getUtilization(), 0.0);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityExceeded() {
    for (CapacityConstraint constraint : getCapacityConstraints().values()) {
      if (constraint.isEnabled() && constraint.isViolated()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (CapacityConstraint constraint : getCapacityConstraints().values()) {
      if (constraint.isEnabled() && constraint.isHardLimitExceeded()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isNearCapacityLimit() {
    for (CapacityConstraint constraint : getCapacityConstraints().values()) {
      if (constraint.isEnabled() && constraint.isNearLimit()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, Double> getUtilizationSummary() {
    Map<String, Double> summary = new LinkedHashMap<String, Double>();
    for (Map.Entry<String, CapacityConstraint> entry : getCapacityConstraints().entrySet()) {
      if (entry.getValue().isEnabled()) {
        summary.put(entry.getKey(), entry.getValue().getUtilization() * 100.0);
      }
    }
    return summary;
  }

  /**
   * Creates a constraint on a utilisation ratio with a design value of 1.
   *
   * @param constraintName name of the constraint
   * @param description what the ratio is
   * @param supplier supplier of the current ratio
   * @return capacity constraint
   */
  private static CapacityConstraint limitConstraint(String constraintName, String description,
      DoubleSupplier supplier) {
    return new CapacityConstraint(constraintName, "-", ConstraintType.SOFT).setDesignValue(1.0).setWarningThreshold(0.9)
        .setDescription(description).setValueSupplier(supplier);
  }

  /**
   * Highest ratio of the Mach number of a pipe to its limit.
   *
   * @return utilisation, 0 if no pipe has a Mach number limit
   */
  private double machUtilisation() {
    double max = 0.0;
    for (FlareNetworkPipe pipe : pipes.values()) {
      if (!Double.isNaN(pipe.getMachLimit())) {
        max = Math.max(max, pipe.getMaxMach() / pipe.getMachLimit());
      }
    }
    return max;
  }

  /**
   * Highest ratio of &rho;v<sup>2</sup> of a pipe to its limit.
   *
   * @return utilisation, 0 if no pipe has a limit
   */
  private double rhoV2Utilisation() {
    double max = 0.0;
    for (FlareNetworkPipe pipe : pipes.values()) {
      if (!Double.isNaN(pipe.getRhoV2Limit())) {
        max = Math.max(max, pipe.getMaxRhoV2() / pipe.getRhoV2Limit());
      }
    }
    return max;
  }

  /**
   * Highest ratio of the back pressure of a relieving source to its allowable back pressure.
   *
   * @return utilisation, 0 if no source has an allowable back pressure
   */
  private double backPressureUtilisation() {
    double max = 0.0;
    for (FlareNetworkSource source : sources.values()) {
      if (!Double.isNaN(source.getAllowableBackPressure()) && source.getMassFlow() > MIN_FLOW) {
        max = Math.max(max, source.getBackPressure() / source.getAllowableBackPressure());
      }
    }
    return max;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null) {
      transientStateIdentity = UUID.randomUUID().toString();
    }
    return "equipment:flare-header-network:" + transientStateIdentity;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != FlareHeaderNetwork.class) {
      return "flare header network subclass must extend its owned snapshot";
    }
    String issue = getBaseTransientStateCoverageIssue();
    if (issue != null) {
      return issue;
    }
    if (solver.outletStream != null) {
      if (solver.outletStream.getClass() != Stream.class) {
        return "flare network outlet must be a concrete local Stream";
      }
      issue = ((Stream) solver.outletStream).getTransientStateCoverageIssue();
      if (issue != null) {
        return "flare network outlet: " + issue;
      }
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String issue = getTransientStateCoverageIssue();
    if (issue != null) {
      throw new IllegalStateException("Cannot capture flare header network '" + getName() + "': " + issue);
    }
    return new TransientState(this);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(TransientState snapshot) {
    if (snapshot == null || !getTransientStateIdentity().equals(snapshot.identity)) {
      throw new IllegalArgumentException("Snapshot belongs to another flare header network");
    }
    if (!snapshot.pipeStates.keySet().equals(pipes.keySet()) || !snapshot.sourceStates.keySet().equals(sources.keySet())
        || !snapshot.nodeStates.keySet().equals(nodes.keySet())
        || (snapshot.outlet == null) != (solver.outletStream == null)) {
      throw new IllegalStateException("Flare header network membership changed since checkpoint");
    }
    restoreBaseTransientState(snapshot.base);
    if (solver.outletStream != null) {
      ((Stream) solver.outletStream).restoreTransientState(snapshot.outlet);
    }
    for (Map.Entry<String, Object[]> entry : snapshot.pipeStates.entrySet()) {
      pipes.get(entry.getKey()).restoreState(entry.getValue());
    }
    for (Map.Entry<String, Object[]> entry : snapshot.sourceStates.entrySet()) {
      sources.get(entry.getKey()).restoreState(entry.getValue());
    }
    for (Map.Entry<String, Object[]> entry : snapshot.nodeStates.entrySet()) {
      nodes.get(entry.getKey()).restoreState(entry.getValue());
    }
    solver.atmosphericPressurePa = snapshot.numbers[0];
    solver.peakTotalFlowKgPerS = snapshot.numbers[1];
    solver.timeOfPeakTotalFlow = snapshot.numbers[2];
    solver.elementsPerPipe = snapshot.counts[0];
    solver.propertyTablePoints = snapshot.counts[1];
    solver.iterations = snapshot.counts[2];
    solver.liquidCheck = snapshot.flags[0];
    solver.updateValveOutletPressure = snapshot.flags[1];
    solver.solved = snapshot.flags[2];
    solver.converged = snapshot.flags[3];
    replace(warnings, snapshot.warnings);
    replace(splitFractions, snapshot.splitFractions);
    replace(peakBackPressureBara, snapshot.peakBackPressureBara);
    replace(peakMach, snapshot.peakMach);
    replace(peakRhoV2, snapshot.peakRhoV2);
  }

  /**
   * Replaces the content of a list.
   *
   * @param target list to change
   * @param source new content
   */
  private static void replace(List<String> target, List<String> source) {
    target.clear();
    target.addAll(source);
  }

  /**
   * Replaces the content of a map.
   *
   * @param target map to change
   * @param source new content
   */
  private static void replace(Map<String, Double> target, Map<String, Double> source) {
    target.clear();
    target.putAll(source);
  }

  /**
   * Checkpoint of a flare header network for a transient step transaction: settings that can be changed, source values,
   * solved state, peak values, clock and outlet stream.
   *
   * @author ESOL
   * @version 1.0
   */
  public static final class TransientState implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String identity;
    private final ProcessEquipmentTransientState base;
    private final Stream.TransientState outlet;
    private final Map<String, Object[]> pipeStates = new LinkedHashMap<String, Object[]>();
    private final Map<String, Object[]> sourceStates = new LinkedHashMap<String, Object[]>();
    private final Map<String, Object[]> nodeStates = new LinkedHashMap<String, Object[]>();
    private final double[] numbers;
    private final int[] counts;
    private final boolean[] flags;
    private final ArrayList<String> warnings;
    private final LinkedHashMap<String, Double> splitFractions;
    private final LinkedHashMap<String, Double> peakBackPressureBara;
    private final LinkedHashMap<String, Double> peakMach;
    private final LinkedHashMap<String, Double> peakRhoV2;

    /**
     * Creates a checkpoint.
     *
     * @param source network to capture
     */
    private TransientState(FlareHeaderNetwork source) {
      identity = source.getTransientStateIdentity();
      base = source.captureBaseTransientState();
      outlet = source.solver.outletStream == null ? null
          : ((Stream) source.solver.outletStream).captureTransientState();
      for (FlareNetworkPipe pipe : source.pipes.values()) {
        pipeStates.put(pipe.getName(), pipe.captureState());
      }
      for (FlareNetworkSource item : source.sources.values()) {
        sourceStates.put(item.getName(), item.captureState());
      }
      for (FlareNetworkNode node : source.nodes.values()) {
        nodeStates.put(node.getName(), node.captureState());
      }
      numbers = new double[] {source.solver.atmosphericPressurePa, source.solver.peakTotalFlowKgPerS,
          source.solver.timeOfPeakTotalFlow};
      counts = new int[] {source.solver.elementsPerPipe, source.solver.propertyTablePoints, source.solver.iterations};
      flags = new boolean[] {source.solver.liquidCheck, source.solver.updateValveOutletPressure, source.solver.solved,
          source.solver.converged};
      warnings = new ArrayList<String>(source.warnings);
      splitFractions = new LinkedHashMap<String, Double>(source.splitFractions);
      peakBackPressureBara = new LinkedHashMap<String, Double>(source.peakBackPressureBara);
      peakMach = new LinkedHashMap<String, Double>(source.peakMach);
      peakRhoV2 = new LinkedHashMap<String, Double>(source.peakRhoV2);
    }
  }

  /**
   * Checks that the network has been solved.
   *
   * @throws IllegalStateException if {@link #solve()} has not been called since the last change
   */
  private void requireSolved() {
    if (!solver.solved) {
      throw new IllegalStateException("run the flare network before reading results");
    }
  }

  /**
   * Returns the pipes in the order they were added.
   *
   * @return unmodifiable collection of pipes
   */
  public Collection<FlareNetworkPipe> getPipes() {
    return Collections.unmodifiableCollection(pipes.values());
  }

  /**
   * Returns the sources in the order they were added.
   *
   * @return unmodifiable collection of sources
   */
  public Collection<FlareNetworkSource> getSources() {
    return Collections.unmodifiableCollection(sources.values());
  }

  /**
   * Returns a pipe by name.
   *
   * @param pipeName pipe name
   * @return pipe
   * @throws IllegalArgumentException if no pipe has this name
   */
  public FlareNetworkPipe getPipe(String pipeName) {
    FlareNetworkPipe pipe = pipes.get(pipeName);
    if (pipe == null) {
      throw new IllegalArgumentException("no pipe named " + pipeName);
    }
    return pipe;
  }

  /**
   * Returns a source by name.
   *
   * @param sourceName source name
   * @return source
   * @throws IllegalArgumentException if no source has this name
   */
  public FlareNetworkSource getSource(String sourceName) {
    FlareNetworkSource source = sources.get(sourceName);
    if (source == null) {
      throw new IllegalArgumentException("no source named " + sourceName);
    }
    return source;
  }

  /**
   * Returns true if the network has been solved since it was last changed.
   *
   * @return true if results can be read
   */
  public boolean isSolved() {
    return solver.solved;
  }

  /**
   * Returns true if the flow splits between parallel pipes converged (always true for a network without parallel
   * pipes).
   *
   * @return true if converged
   * @throws IllegalStateException if the network has not been solved
   */
  public boolean isConverged() {
    requireSolved();
    return solver.converged;
  }

  /**
   * Returns the number of Newton iterations used for the flow splits.
   *
   * @return number of iterations
   * @throws IllegalStateException if the network has not been solved
   */
  public int getIterations() {
    requireSolved();
    return solver.iterations;
  }

  /**
   * Returns the solved flow split of each dividing node: the fraction of the flow that takes the branch pipe of the
   * tee, or the first outlet pipe added if the branch is the inlet.
   *
   * @return unmodifiable map from node name to split fraction
   * @throws IllegalStateException if the network has not been solved
   */
  public Map<String, Double> getSplitFractions() {
    requireSolved();
    return Collections.unmodifiableMap(splitFractions);
  }

  /**
   * Returns the warnings of the last solution: choked pipes, sources that cannot relieve, liquid formation and parts of
   * the network solved with an approximation.
   *
   * @return unmodifiable list of warnings
   * @throws IllegalStateException if the network has not been solved
   */
  public List<String> getWarnings() {
    requireSolved();
    return Collections.unmodifiableList(warnings);
  }

  /**
   * Returns the highest Mach number in the network.
   *
   * @return Mach number
   * @throws IllegalStateException if the network has not been solved
   */
  public double getMaxMach() {
    requireSolved();
    double max = 0.0;
    for (FlareNetworkPipe pipe : pipes.values()) {
      max = Math.max(max, pipe.getMaxMach());
    }
    return max;
  }

  /**
   * Lists the limits that are exceeded: Mach number and &rho;v<sup>2</sup> of pipes and back pressure of sources, for
   * the elements where a limit has been set.
   *
   * @return list of violations, empty if all limits are met
   * @throws IllegalStateException if the network has not been solved
   */
  public List<String> getLimitViolations() {
    requireSolved();
    List<String> violations = new ArrayList<String>();
    for (FlareNetworkPipe pipe : pipes.values()) {
      if (pipe.getMaxMach() > pipe.getMachLimit()) {
        violations
            .add("Pipe " + pipe.getName() + ": Mach " + round(pipe.getMaxMach()) + " exceeds " + pipe.getMachLimit());
      }
      if (pipe.getMaxRhoV2() > pipe.getRhoV2Limit()) {
        violations.add("Pipe " + pipe.getName() + ": rho v2 " + round(pipe.getMaxRhoV2()) + " kg/(m s2) exceeds "
            + pipe.getRhoV2Limit());
      }
    }
    for (FlareNetworkSource source : sources.values()) {
      if (source.getMassFlow() > MIN_FLOW && source.getBackPressure() > source.getAllowableBackPressure()) {
        violations.add("Source " + source.getName() + ": back pressure " + round(source.getBackPressure())
            + " bara exceeds " + source.getAllowableBackPressure() + " bara");
      }
    }
    return violations;
  }

  /**
   * Returns the highest ratio of a calculated value to its limit, over the Mach number and &rho;v<sup>2</sup> limits of
   * pipes and the allowable back pressure of sources.
   *
   * @return highest utilisation, 0 if no limit has been set; above 1 means a limit is exceeded
   * @throws IllegalStateException if the network has not been solved
   */
  public double getMaxLimitUtilisation() {
    requireSolved();
    return Math.max(machUtilisation(), Math.max(rhoV2Utilisation(), backPressureUtilisation()));
  }

  /**
   * Finds the highest common mass flow of a group of sources at which no limit set on the pipes and sources is
   * exceeded, by bisection. The other sources keep their flow. The network is left solved at the returned flow.
   *
   * <p>
   * The search assumes that the limits are met at the low flow and that utilisation rises with flow. Utilisation of a
   * pipe that carries only other sources can fall as the flow rises, because the pressure in the network rises; check
   * {@link #getLimitViolations()} at lower flows where that matters.
   * </p>
   *
   * @param sourceNames names of the sources that get the same mass flow
   * @param lowKgPerS flow per source at which the limits are met, kg/s
   * @param highKgPerS highest flow per source to consider, kg/s
   * @param toleranceKgPerS width of the final bracket, kg/s
   * @return highest flow per source that meets the limits, kg/s; {@code highKgPerS} if that flow meets them
   * @throws IllegalArgumentException if the flows are not in order or a source name is unknown
   * @throws IllegalStateException if a limit is exceeded at the low flow
   */
  public double findMaximumSourceFlow(List<String> sourceNames, double lowKgPerS, double highKgPerS,
      double toleranceKgPerS) {
    if (sourceNames == null || sourceNames.isEmpty() || !(lowKgPerS >= 0.0) || !(highKgPerS > lowKgPerS)
        || !(toleranceKgPerS > 0.0)) {
      throw new IllegalArgumentException("need source names, 0 <= low < high and a positive tolerance");
    }
    if (!meetsLimits(sourceNames, lowKgPerS)) {
      throw new IllegalStateException(
          "limits are exceeded at the low flow " + lowKgPerS + " kg/s: " + getLimitViolations());
    }
    if (meetsLimits(sourceNames, highKgPerS)) {
      return highKgPerS;
    }
    double low = lowKgPerS;
    double high = highKgPerS;
    while (high - low > toleranceKgPerS) {
      double mid = 0.5 * (low + high);
      if (meetsLimits(sourceNames, mid)) {
        low = mid;
      } else {
        high = mid;
      }
    }
    meetsLimits(sourceNames, low);
    return low;
  }

  /**
   * Solves the network with a common flow for a group of sources and tells whether all limits are met.
   *
   * @param sourceNames names of the sources that get the flow
   * @param flowKgPerS flow per source, kg/s
   * @return true if no limit is exceeded and no pipe is choked
   */
  private boolean meetsLimits(List<String> sourceNames, double flowKgPerS) {
    for (String sourceName : sourceNames) {
      getSource(sourceName).setMassFlow(flowKgPerS);
    }
    solver.solved = false;
    solve();
    return getMaxLimitUtilisation() <= 1.0;
  }

  /**
   * Returns the solution as JSON: network status, warnings, and the results of every source and pipe.
   *
   * @return JSON text
   * @throws IllegalStateException if the network has not been solved
   */
  @Override
  public String toJson() {
    requireSolved();
    Map<String, Object> root = new LinkedHashMap<String, Object>();
    root.put("name", getName());
    root.put("converged", solver.converged);
    root.put("iterations", solver.iterations);
    root.put("atmosphericPressure_bara", solver.atmosphericPressurePa / 1.0e5);
    root.put("splitFractions", splitFractions);
    root.put("warnings", warnings);
    root.put("limitViolations", getLimitViolations());
    List<Map<String, Object>> sourceList = new ArrayList<Map<String, Object>>();
    for (FlareNetworkSource source : sources.values()) {
      Map<String, Object> item = new LinkedHashMap<String, Object>();
      item.put("name", source.getName());
      item.put("massFlow_kg_per_s", source.getMassFlow());
      item.put("upstreamPressure_bara", source.getUpstreamPressure());
      item.put("backPressure_bara", source.getBackPressure());
      item.put("outletTemperature_K", source.getOutletTemperature());
      item.put("molarMass_kg_per_kmol", source.getMolarMass());
      item.put("choked", source.isChoked());
      sourceList.add(item);
    }
    root.put("sources", sourceList);
    List<Map<String, Object>> pipeList = new ArrayList<Map<String, Object>>();
    for (FlareNetworkPipe pipe : pipes.values()) {
      Map<String, Object> item = new LinkedHashMap<String, Object>();
      item.put("name", pipe.getName());
      item.put("from", pipe.getFromNode());
      item.put("to", pipe.getToNode());
      item.put("massFlow_kg_per_s", pipe.getMassFlow());
      item.put("inletPressure_bara", pipe.getInletPressure());
      item.put("outletPressure_bara", pipe.getOutletPressure());
      item.put("inletTemperature_K", pipe.getInletTemperature());
      item.put("outletTemperature_K", pipe.getOutletTemperature());
      item.put("inletMach", pipe.getInletMach());
      item.put("outletMach", pipe.getOutletMach());
      item.put("inletRhoV2_kg_per_m_s2", pipe.getInletRhoV2());
      item.put("outletRhoV2_kg_per_m_s2", pipe.getOutletRhoV2());
      item.put("choked", pipe.isChoked());
      pipeList.add(item);
    }
    root.put("pipes", pipeList);
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(root);
  }
}
