package neqsim.process.equipment.util;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.util.uncertainty.SensitivityMatrix;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * RecycleController class for managing multiple recycle streams in process simulations.
 *
 * <p>
 * This class coordinates convergence of multiple recycle loops, supporting:
 * <ul>
 * <li>Priority-based sequencing of nested recycles</li>
 * <li>Individual acceleration methods per recycle (Wegstein, Broyden)</li>
 * <li>Coordinated multi-recycle Broyden acceleration for coupled systems</li>
 * </ul>
 *
 * @author asmund
 * @version $Id: $Id
 */
public class RecycleController implements Serializable {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(RecycleController.class);
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Fraction of each configured tolerance accepted for reusing a prior recycle state. */
  private static final double ACCEPTED_STATE_TOLERANCE_FRACTION = 1.0e-6;

  ArrayList<Recycle> recycleArray = new ArrayList<Recycle>();
  ArrayList<Integer> priorityArray = new ArrayList<Integer>();
  private int currentPriorityLevel = 100;
  private int minimumPriorityLevel = 100;
  private int maximumPriorityLevel = 100;

  /** One-use observations taken before Recycle.run replaces the outlet fluid. */
  private transient Map<Recycle, TearInput> tearInputs;

  /** Coordinates for the current secant history, in recycle and component order. */
  private ArrayList<String> compositionCoordinates;

  /** Coordinated Broyden accelerator for multi-recycle systems. */
  private BroydenAccelerator coordinatedAccelerator = null;

  /** Whether to use coordinated acceleration across all recycles at current priority. */
  private boolean useCoordinatedAcceleration = false;

  /**
   * Recycles whose previously accepted state can seed the first observation of this solve. Held as a list scanned by
   * identity rather than an {@link java.util.IdentityHashMap} because XStream has no converter for that type and cannot
   * reflect into {@code java.util} on JDK 9+, which breaks saving a process from an embedded host.
   */
  private List<Recycle> acceptedRecycleSeeds = new ArrayList<Recycle>();

  /** Optional convergence test on product streams, used instead of the flow test of each recycle. */
  private ProductConvergenceMonitor productMonitor = new ProductConvergenceMonitor();

  /** Stable provenance identity for this controller's transaction state. */
  private String transientStateIdentity = UUID.randomUUID().toString();

  /**
   * Constructor for RecycleController.
   */
  public RecycleController() {
  }

  /**
   * Initializes the controller for a new convergence cycle.
   */
  public void init() {
    minimumPriorityLevel = 100;
    maximumPriorityLevel = 100;
    acceptedRecycleSeeds().clear();
    productMonitor().startNewSolve();
    for (Recycle recyc : recycleArray) {
      boolean hadAcceptedState = hasReusableAcceptedState(recyc);
      recyc.resetIterations();
      if (hadAcceptedState) {
        acceptedRecycleSeeds().add(recyc);
      }
      if (recyc.getPriority() < minimumPriorityLevel) {
        minimumPriorityLevel = recyc.getPriority();
      }
      if (recyc.getPriority() > maximumPriorityLevel) {
        maximumPriorityLevel = recyc.getPriority();
      }
    }

    tearInputs = null;
    compositionCoordinates = null;
    // Reset coordinated accelerator
    if (coordinatedAccelerator != null) {
      coordinatedAccelerator.reset();
    }

    currentPriorityLevel = minimumPriorityLevel;
  }

  /**
   * resetPriorityLevel.
   */
  public void resetPriorityLevel() {
    currentPriorityLevel = minimumPriorityLevel;
  }

  /**
   * addRecycle.
   *
   * @param recycle a {@link neqsim.process.equipment.util.Recycle} object
   */
  public void addRecycle(Recycle recycle) {
    recycleArray.add(recycle);
    priorityArray.add(recycle.getPriority());
  }

  /**
   * doSolveRecycle.
   *
   * @param recycle a {@link neqsim.process.equipment.util.Recycle} object
   * @return a boolean
   */
  public boolean doSolveRecycle(Recycle recycle) {
    if (recycle.getPriority() == getCurrentPriorityLevel()) {
      if (recycle.iterations == 0 && containsIdentity(acceptedRecycleSeeds(), recycle)) {
        recycle.iterations = 1;
      }
      if (useCoordinatedAcceleration && recycle.getOutletStream() != null
          && recycle.getOutletStream().getFluid() != null
          && recycle.getOutletStream().getFluid().getNumberOfPhases() > 0) {
        if (tearInputs == null) {
          tearInputs = new IdentityHashMap<>();
        }
        tearInputs.put(recycle, new TearInput(recycle));
      }
      return true;
    } else {
      return false;
    }
  }

  /**
   * isHighestPriority.
   *
   * @param recycle a {@link neqsim.process.equipment.util.Recycle} object
   * @return a boolean
   */
  public boolean isHighestPriority(Recycle recycle) {
    if (recycle.getPriority() == maximumPriorityLevel) {
      return true;
    } else {
      return false;
    }
  }

  /**
   * solvedCurrentPriorityLevel.
   *
   * @return a boolean
   */
  public boolean solvedCurrentPriorityLevel() {
    for (Recycle recyc : recycleArray) {
      if (isDeactivated(recyc)) {
        continue;
      }
      if (recyc.getPriority() == currentPriorityLevel) {
        if (!recyc.solved()) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Reports whether a recycle is currently bypassed and must therefore be excluded from the convergence gates.
   *
   * <p>
   * A recycle is bypassed either because the user locked it inactive or because its loop flow fell below the configured
   * low-flow cutoff. Such a recycle never executes its balance equations, so requiring it to converge would keep the
   * whole flowsheet iterating on a dead leg.
   * </p>
   *
   * @param recycle recycle to test
   * @return true when the recycle is locked inactive or has been auto-deactivated on low flow
   * @throws IllegalStateException if bypass would hide a stale or unconverged native tracer criterion
   */
  private static boolean isDeactivated(Recycle recycle) {
    boolean skipped = recycle.isLockedInactive() || !recycle.isActive();
    if (skipped && !(recycle.getMaxNormalizedAqueousTracerError() <= 1.0)) {
      throw new IllegalStateException("Cannot bypass recycle '" + recycle.getName()
          + "' without a current converged aqueous-tracer comparison; unlock/reactivate and solve the native transport");
    }
    return skipped;
  }

  /**
   * nextPriorityLevel.
   */
  public void nextPriorityLevel() {
    currentPriorityLevel = maximumPriorityLevel;
  }

  /**
   * hasLoverPriorityLevel.
   *
   * @return a boolean
   */
  public boolean hasLoverPriorityLevel() {
    if (currentPriorityLevel > minimumPriorityLevel) {
      return true;
    } else {
      return false;
    }
  }

  /**
   * hasHigherPriorityLevel.
   *
   * @return a boolean
   */
  public boolean hasHigherPriorityLevel() {
    if (currentPriorityLevel < maximumPriorityLevel) {
      return true;
    } else {
      return false;
    }
  }

  /**
   * Accepts the recycle loops when a product stream is close enough to its final flow.
   *
   * <p>
   * With one or more products, the products decide when the loops are converged. The flow, composition and temperature
   * tolerances of each recycle are then not used. Pressure tolerances and tolerances on selected components or aqueous
   * tracers still apply.
   * </p>
   *
   * @param product the product stream
   * @param relativeTolerance accepted relative error of the product mass flow, for example 1e-4
   * @throws IllegalArgumentException if the stream is null or the tolerance is not between 0 and 1
   */
  public void setProductTolerance(StreamInterface product, double relativeTolerance) {
    productMonitor().setProduct(product, relativeTolerance);
  }

  /** Removes all product tolerances, so that the tolerances of each recycle decide again. */
  public void clearProductTolerances() {
    productMonitor().clear();
  }

  /**
   * Gets the product streams that decide the convergence.
   *
   * @return the product streams, empty when each recycle is tested on its own tolerances
   */
  public List<StreamInterface> getToleranceProducts() {
    return productMonitor().getStreams();
  }

  /** Reads the product flows. Call once after each pass through the recycle loops. */
  public void recordProductFlows() {
    productMonitor().recordPass();
  }

  /**
   * Checks whether the loops are accepted because the products have converged.
   *
   * <p>
   * The overall mass balance is open by the amount that the return flows still change from pass to pass. A product can
   * be steady while a return stream to another part of the plant is not, so the sum of these changes must also be below
   * the accepted product error.
   * </p>
   *
   * @return true if product tolerances are set and met, the mass balance is closed to the same accuracy, and no recycle
   * has an open pressure, component or tracer check
   */
  public boolean isConvergedOnProducts() {
    if (!productMonitor().isConverged()) {
      return false;
    }
    double openMassBalance = 0.0;
    for (Recycle recycle : recycleArray) {
      if (isDeactivated(recycle)) {
        continue;
      }
      if (!meetsChecksOutsideProductTolerance(recycle)) {
        return false;
      }
      openMassBalance += recycle.getAbsoluteFlowChange();
    }
    // Written so that an unknown (NaN) flow change is not accepted.
    return openMassBalance <= productMonitor().getSmallestAcceptedError();
  }

  /**
   * Tests the criteria that a product flow cannot replace.
   *
   * @param recycle an active recycle
   * @return true if pressure, selected components and aqueous tracers are within their tolerances
   */
  private static boolean meetsChecksOutsideProductTolerance(Recycle recycle) {
    return Math.abs(recycle.getErrorPressure()) < recycle.getPressureTolerance()
        && recycle.getMaxNormalizedComponentError() < 1.0 && recycle.getMaxNormalizedAqueousTracerError() <= 1.0;
  }

  /**
   * Returns the product monitor, recreating it after deserialization of an older model.
   *
   * @return the product monitor
   */
  private ProductConvergenceMonitor productMonitor() {
    if (productMonitor == null) {
      productMonitor = new ProductConvergenceMonitor();
    }
    return productMonitor;
  }

  /**
   * Checks whether all recycles are solved, or accepted on the product tolerances when these are set.
   *
   * @return true if the recycle loops need no more passes
   */
  public boolean solvedAll() {
    if (productMonitor().isEnabled()) {
      return isConvergedOnProducts();
    }
    for (Recycle recyc : recycleArray) {
      if (isDeactivated(recyc)) {
        continue;
      }
      if (logger.isDebugEnabled()) {
        logger.debug(recyc.getName() + " solved " + recyc.solved());
      }
      if (!recyc.solved()) {
        return false;
      }
    }
    normalizeAcceptedRecycleSeeds();
    return true;
  }

  /**
   * Removes the internal accepted-state seed after a successful solve while retaining the legacy externally reported
   * minimum of two recycle observations.
   */
  private void normalizeAcceptedRecycleSeeds() {
    List<Recycle> seeds = acceptedRecycleSeeds();
    for (Recycle recycle : seeds) {
      if (recycle.iterations > 0) {
        recycle.iterations = Math.max(2, recycle.iterations - 1);
      }
    }
    seeds.clear();
  }

  /**
   * Returns the accepted-seed list, recreating it after deserialization of an older model.
   *
   * @return accepted recycle seeds for the active solve
   */
  private List<Recycle> acceptedRecycleSeeds() {
    if (acceptedRecycleSeeds == null) {
      acceptedRecycleSeeds = new ArrayList<Recycle>();
    }
    return acceptedRecycleSeeds;
  }

  /**
   * Tests membership by reference, because {@link Recycle} inherits value-based equality.
   *
   * @param seeds list to scan
   * @param recycle recycle to look for
   * @return true when the exact instance is present
   */
  private static boolean containsIdentity(List<Recycle> seeds, Recycle recycle) {
    for (int i = 0; i < seeds.size(); i++) {
      if (seeds.get(i) == recycle) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks whether a previously converged recycle is close enough to its fixed point to reuse its accepted state.
   *
   * <p>
   * Merely satisfying the user-configured convergence tolerance is not sufficient: a second observation can still move
   * process results measurably. Reuse is therefore limited to finite residuals within one millionth of every configured
   * tolerance (with a numerical floor), which preserves the legacy confirmation pass for ordinary tolerance-level
   * convergence.
   * </p>
   *
   * @param recycle recycle to inspect before its iteration counter is reset
   * @return true when its accepted state is effectively unchanged
   */
  private static boolean hasReusableAcceptedState(Recycle recycle) {
    return recycle.getIterations() > 1 && recycle.solved()
        && recycle.getMaxNormalizedComponentError() <= ACCEPTED_STATE_TOLERANCE_FRACTION
        && recycle.getMaxNormalizedAqueousTracerError() <= ACCEPTED_STATE_TOLERANCE_FRACTION
        && isWithinReuseTolerance(recycle.getErrorFlow(), recycle.getFlowTolerance())
        && isWithinReuseTolerance(recycle.getErrorComposition(), recycle.getCompositionTolerance())
        && isWithinReuseTolerance(recycle.getErrorTemperature(), recycle.getTemperatureTolerance())
        && isWithinReuseTolerance(recycle.getErrorPressure(), recycle.getPressureTolerance());
  }

  /**
   * Tests one stored residual against the conservative reuse threshold.
   *
   * @param error stored absolute residual
   * @param tolerance configured convergence tolerance
   * @return true when the residual is finite and effectively zero
   */
  private static boolean isWithinReuseTolerance(double error, double tolerance) {
    double reuseTolerance = Math.max(1.0e-12, Math.abs(tolerance) * ACCEPTED_STATE_TOLERANCE_FRACTION);
    return Double.isFinite(error) && Math.abs(error) <= reuseTolerance;
  }

  /**
   * Compute the maximum tolerance-normalized error across all registered recycles. Each recycle contributes the largest
   * of its flow, composition, temperature, pressure, selected component and native aqueous-tracer errors divided by
   * their tolerances. A value below 1.0 means every recycle is within its tolerances. Used by the process solver to
   * detect a stalled (non-improving) recycle set so it can stop early instead of iterating to the cap. With product
   * tolerances, the estimated product errors are used instead.
   *
   * @return the maximum normalized recycle error, or 0.0 when there are no recycles
   */
  public double getMaxNormalizedError() {
    if (productMonitor().isEnabled()) {
      return productMonitor().getLargestNormalizedError();
    }
    double maxNorm = 0.0;
    for (Recycle recyc : recycleArray) {
      if (isDeactivated(recyc)) {
        continue;
      }
      maxNorm = Math.max(maxNorm, recyc.getMaxNormalizedComponentError());
      maxNorm = Math.max(maxNorm, recyc.getMaxNormalizedAqueousTracerError());
      maxNorm = Math.max(maxNorm, normalizedError(recyc.getErrorFlow(), recyc.getFlowTolerance()));
      maxNorm = Math.max(maxNorm, normalizedError(recyc.getErrorComposition(), recyc.getCompositionTolerance()));
      maxNorm = Math.max(maxNorm, normalizedError(recyc.getErrorTemperature(), recyc.getTemperatureTolerance()));
      maxNorm = Math.max(maxNorm, normalizedError(recyc.getErrorPressure(), recyc.getPressureTolerance()));
    }
    return maxNorm;
  }

  /**
   * Normalize an absolute error by its tolerance, guarding against a non-positive tolerance.
   *
   * @param error the absolute error value
   * @param tolerance the convergence tolerance
   * @return the tolerance-normalized error magnitude
   */
  private static double normalizedError(double error, double tolerance) {
    double t = tolerance > 0.0 ? tolerance : 1.0e-12;
    double e = Math.abs(error);
    return Double.isFinite(e) ? e / t : Double.POSITIVE_INFINITY;
  }

  /**
   * clear.
   */
  public void clear() {
    discardCoordinatedHistory();
    recycleArray.clear();
    acceptedRecycleSeeds().clear();
    priorityArray.clear();
    minimumPriorityLevel = 100;
    maximumPriorityLevel = 100;
    currentPriorityLevel = 100;
  }

  /**
   * Getter for the field <code>currentPriorityLevel</code>.
   *
   * @return a int
   */
  public int getCurrentPriorityLevel() {
    return currentPriorityLevel;
  }

  /**
   * Setter for the field <code>currentPriorityLevel</code>.
   *
   * @param currentPriorityLevel a int
   */
  public void setCurrentPriorityLevel(int currentPriorityLevel) {
    this.currentPriorityLevel = currentPriorityLevel;
  }

  /** {@inheritDoc} */
  @Override
  public int hashCode() {
    return Objects.hash(currentPriorityLevel, maximumPriorityLevel, minimumPriorityLevel, priorityArray, recycleArray);
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null) {
      return false;
    }
    if (getClass() != obj.getClass()) {
      return false;
    }
    RecycleController other = (RecycleController) obj;
    return currentPriorityLevel == other.currentPriorityLevel && maximumPriorityLevel == other.maximumPriorityLevel
        && minimumPriorityLevel == other.minimumPriorityLevel && Objects.equals(priorityArray, other.priorityArray)
        && Objects.equals(recycleArray, other.recycleArray);
  }

  // ============ ACCELERATION METHOD SUPPORT ============

  /**
   * Sets the acceleration method for all recycles managed by this controller.
   *
   * @param method the acceleration method to use
   */
  public void setAccelerationMethod(AccelerationMethod method) {
    for (Recycle recycle : recycleArray) {
      recycle.setAccelerationMethod(method);
    }
  }

  /**
   * Sets the acceleration method for recycles at the specified priority level.
   *
   * @param method the acceleration method to use
   * @param priority the priority level to apply to
   */
  public void setAccelerationMethod(AccelerationMethod method, int priority) {
    for (Recycle recycle : recycleArray) {
      if (recycle.getPriority() == priority) {
        recycle.setAccelerationMethod(method);
      }
    }
  }

  /**
   * Checks if coordinated multi-recycle acceleration is enabled.
   *
   * @return true if coordinated acceleration is enabled
   */
  public boolean isUseCoordinatedAcceleration() {
    return useCoordinatedAcceleration;
  }

  /**
   * Enables or disables coordinated Broyden acceleration across all recycles at the same priority.
   *
   * <p>
   * When enabled, all recycles at the current priority level will share a single Broyden accelerator, treating the
   * combined tear stream values as a single multi-variable system. This can improve convergence for tightly coupled
   * recycle loops.
   *
   * <p>
   * When disabled (default), each recycle uses its own acceleration method independently.
   *
   * @param useCoordinatedAcceleration true to enable coordinated acceleration
   */
  public void setUseCoordinatedAcceleration(boolean useCoordinatedAcceleration) {
    if (this.useCoordinatedAcceleration != useCoordinatedAcceleration) {
      discardCoordinatedHistory();
    }
    this.useCoordinatedAcceleration = useCoordinatedAcceleration;
    if (useCoordinatedAcceleration && coordinatedAccelerator == null) {
      coordinatedAccelerator = new BroydenAccelerator();
    }
  }

  /**
   * Gets the coordinated Broyden accelerator.
   *
   * @return the coordinated accelerator, or null if not using coordinated acceleration
   */
  public BroydenAccelerator getCoordinatedAccelerator() {
    return coordinatedAccelerator;
  }

  /**
   * Gets all recycles at the current priority level.
   *
   * @return list of recycles at current priority
   */
  public List<Recycle> getRecyclesAtCurrentPriority() {
    List<Recycle> result = new ArrayList<>();
    for (Recycle recycle : recycleArray) {
      if (recycle.getPriority() == currentPriorityLevel) {
        result.add(recycle);
      }
    }
    return result;
  }

  /**
   * Gets the number of recycles managed by this controller.
   *
   * @return number of recycles
   */
  public int getRecycleCount() {
    return recycleArray.size();
  }

  /**
   * Gets all recycles managed by this controller.
   *
   * @return list of all recycles
   */
  public List<Recycle> getRecycles() {
    return new ArrayList<>(recycleArray);
  }

  // ============ SIMULTANEOUS MODULAR SOLVING ============

  /**
   * Restore completed secants only. An interrupted pass cannot supply both sides of a new observation.
   *
   * @param input serialized controller
   * @throws IOException if the state cannot be read
   * @throws ClassNotFoundException if a stored class cannot be loaded
   */
  private void readObject(ObjectInputStream input) throws IOException, ClassNotFoundException {
    input.defaultReadObject();
    tearInputs = null;
  }

  /** Independent observation of an overall tear composition before a physical pass. */
  private static final class TearInput {
    final int iteration;
    final String[] names;
    final double[] fractions;

    TearInput(Recycle recycle) {
      SystemInterface fluid = recycle.getOutletStream().getFluid();
      iteration = recycle.getIterations();
      names = fluid.getComponentNames();
      fractions = fluid.getMolarComposition();
    }
  }

  /**
   * Check the flashed phase split against each requested overall fraction. The absolute 1e-9 mole-fraction tolerance is
   * a numerical material-balance check, independent of the configured recycle tolerances.
   *
   * @param fluid proposed flashed return
   * @param z proposed overall mole fractions
   * @return whether the phase amounts reproduce the proposed composition
   */
  private static boolean closesMaterialBalance(SystemInterface fluid, double[] z) {
    for (int i = 0; i < z.length; i++) {
      double overall = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        overall += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent(i).getx();
      }
      if (!Double.isFinite(overall) || Math.abs(overall - z[i]) > 1e-9) {
        return false;
      }
    }
    return true;
  }

  /** Keep direct substitution after an incomplete pass or a rejected coordinated step. */
  private void discardCoordinatedHistory() {
    tearInputs = null;
    compositionCoordinates = null;
    if (coordinatedAccelerator != null) {
      coordinatedAccelerator.reset();
    }
  }

  /**
   * Applies one coordinated composition step after the current priority group has run. Each
   * {@link #doSolveRecycle(Recycle)} captures the previous estimate before the outlet and mixed fluid alias. Following
   * {@link BroydenAccelerator}, the residual is g(z) - z for overall mole fractions. Temperature, pressure and total
   * molar flow retain their physical return values, as in individual recycle acceleration.
   *
   * @return convergence of the measured physical pass, never inferred from an accelerated estimate
   */
  public boolean runSimultaneousAcceleration() {
    List<Recycle> group = getRecyclesAtCurrentPriority();
    Map<Recycle, TearInput> inputs = tearInputs;
    tearInputs = null;
    if (solvedCurrentPriorityLevel()) {
      return true;
    }
    ArrayList<String> coordinates = new ArrayList<>();
    for (Recycle recycle : group) {
      TearInput input = inputs == null ? null : inputs.get(recycle);
      if (input == null || input.fractions.length == 0 || input.iteration + 1 != recycle.getIterations()
          || isDeactivated(recycle) || recycle.getAccelerationMethod() != AccelerationMethod.DIRECT_SUBSTITUTION
          || !Arrays.equals(input.names, recycle.getThermoSystem().getComponentNames())) {
        discardCoordinatedHistory();
        return false;
      }
      for (String name : input.names) {
        coordinates.add(recycle.getName() + ".z." + name);
      }
    }
    if (!coordinates.equals(compositionCoordinates)) {
      coordinatedAccelerator.initialize(coordinates.size());
      compositionCoordinates = coordinates;
    }
    double[] x = new double[coordinates.size()];
    double[] output = new double[x.length];
    int offset = 0;
    for (Recycle recycle : group) {
      double[] previous = inputs.get(recycle).fractions;
      System.arraycopy(previous, 0, x, offset, previous.length);
      System.arraycopy(recycle.getThermoSystem().getMolarComposition(), 0, output, offset, previous.length);
      offset += previous.length;
    }

    double[] proposal = coordinatedAccelerator.accelerate(x, output);
    if (Arrays.equals(output, proposal)) {
      return false;
    }
    // Only publish after every proposed fluid is usable. Do not overwrite phase x with overall z.
    SystemInterface[] candidates = new SystemInterface[group.size()];
    offset = 0;
    for (int i = 0; i < group.size(); i++) {
      Recycle recycle = group.get(i);
      SystemInterface raw = recycle.getThermoSystem();
      int end = offset + raw.getNumberOfComponents();
      double[] z = Arrays.copyOfRange(proposal, offset, end);
      if (!recycle.solved() && !Arrays.equals(z, raw.getMolarComposition())) {
        for (double fraction : z) {
          if (!Double.isFinite(fraction) || fraction < 0.0) {
            discardCoordinatedHistory();
            return false;
          }
        }
        try {
          SystemInterface candidate = raw.clone();
          candidate.setMolarComposition(z);
          new ThermodynamicOperations(candidate).TPflashForModel();
          if (!closesMaterialBalance(candidate, z)) {
            discardCoordinatedHistory();
            return false;
          }
          candidates[i] = candidate;
        } catch (RuntimeException ex) {
          logger.debug("Rejected coordinated tear estimate for {}", recycle.getName(), ex);
          discardCoordinatedHistory();
          return false;
        }
      }
      offset = end;
    }
    for (int i = 0; i < group.size(); i++) {
      if (candidates[i] != null) {
        group.get(i).publishCoordinatedEstimate(candidates[i]);
      }
    }
    return false;
  }

  /**
   * Gets the total iteration count across all recycles.
   *
   * @return sum of iterations from all recycles
   */
  public int getTotalIterations() {
    int total = 0;
    for (Recycle recycle : recycleArray) {
      total += recycle.getIterations();
    }
    return total;
  }

  /**
   * Gets the maximum residual error across all recycles at current priority.
   *
   * @return maximum composition error
   */
  public double getMaxResidualError() {
    double maxError = 0.0;
    for (Recycle recycle : getRecyclesAtCurrentPriority()) {
      maxError = Math.max(maxError, recycle.getErrorComposition());
      maxError = Math.max(maxError, recycle.getErrorFlow());
    }
    return maxError;
  }

  /**
   * Resets all recycles and the coordinated accelerator for a new convergence cycle.
   */
  public void resetAll() {
    for (Recycle recycle : recycleArray) {
      recycle.resetIterations();
    }
    if (coordinatedAccelerator != null) {
      coordinatedAccelerator.reset();
    }
    init();
  }

  /**
   * Gets convergence diagnostics for the current state.
   *
   * @return diagnostic string with convergence information
   */
  public String getConvergenceDiagnostics() {
    StringBuilder sb = new StringBuilder();
    sb.append("RecycleController Diagnostics:\n");
    sb.append("  Total recycles: ").append(recycleArray.size()).append("\n");
    sb.append("  Current priority level: ").append(currentPriorityLevel).append("\n");
    sb.append("  Using coordinated acceleration: ").append(useCoordinatedAcceleration).append("\n");

    List<Recycle> current = getRecyclesAtCurrentPriority();
    sb.append("  Recycles at current priority: ").append(current.size()).append("\n");

    for (Recycle recycle : current) {
      sb.append("    - ").append(recycle.getName());
      sb.append(" [iterations=").append(recycle.getIterations());
      sb.append(", solved=").append(recycle.solved());
      sb.append(", errComp=").append(String.format("%.2e", recycle.getErrorComposition()));
      sb.append(", errFlow=").append(String.format("%.2e", recycle.getErrorFlow()));
      sb.append("]\n");
    }

    if (coordinatedAccelerator != null) {
      sb.append("  Coordinated accelerator residual norm: ")
          .append(String.format("%.2e", coordinatedAccelerator.getResidualNorm())).append("\n");
    }

    return sb.toString();
  }

  /**
   * Gets the sensitivity matrix from the Broyden convergence Jacobian.
   *
   * <p>
   * This provides sensitivities computed as a byproduct of convergence, without additional simulations. The matrix
   * represents d(output)/d(input) for tear stream variables.
   *
   * @return SensitivityMatrix from convergence, or null if not available
   */
  public SensitivityMatrix getTearStreamSensitivityMatrix() {
    if (coordinatedAccelerator == null) {
      return null;
    }

    double[][] invJ = coordinatedAccelerator.getInverseJacobian();
    if (invJ == null) {
      return null;
    }

    List<String> varNames = getTearStreamVariableNames();
    String[] names = varNames.toArray(new String[0]);
    int dim = Math.min(names.length, invJ.length);

    // Create sensitivity matrix - use dim x dim submatrix
    String[] actualNames = new String[dim];
    System.arraycopy(names, 0, actualNames, 0, dim);

    SensitivityMatrix matrix = new SensitivityMatrix(actualNames, actualNames);

    // For f = g(z) - z, the response to an additive perturbation of g is approximately -invJ.
    for (int i = 0; i < dim; i++) {
      for (int j = 0; j < dim; j++) {
        matrix.setSensitivity(actualNames[i], actualNames[j], -invJ[i][j]);
      }
    }

    return matrix;
  }

  /**
   * Gets the raw inverse Jacobian matrix from the Broyden accelerator.
   *
   * <p>
   * This is the direct output of the Broyden update formula, useful for advanced analysis.
   *
   * @return inverse Jacobian matrix, or null if not available
   */
  public double[][] getConvergenceJacobian() {
    if (coordinatedAccelerator == null) {
      return null;
    }
    return coordinatedAccelerator.getInverseJacobian();
  }

  /**
   * Gets the names of tear stream variables in Jacobian order.
   *
   * @return list of variable names corresponding to Jacobian rows/columns
   */
  public List<String> getTearStreamVariableNames() {
    if (compositionCoordinates != null) {
      return new ArrayList<>(compositionCoordinates);
    }
    List<String> varNames = new ArrayList<>();
    for (Recycle recycle : getRecyclesAtCurrentPriority()) {
      String baseName = recycle.getName();
      varNames.add(baseName + ".temperature");
      varNames.add(baseName + ".pressure");
      varNames.add(baseName + ".flowRate");
    }
    return varNames;
  }

  /**
   * Checks if sensitivity data is available from convergence.
   *
   * @return true if Broyden Jacobian is available
   */
  public boolean hasSensitivityData() {
    return coordinatedAccelerator != null && coordinatedAccelerator.getInverseJacobian() != null
        && coordinatedAccelerator.getIterationCount() > 2;
  }

  /**
   * Returns the stable identity used to reject snapshots captured from another controller.
   *
   * @return non-empty identity preserved by Java serialization
   */
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null || transientStateIdentity.trim().isEmpty()) {
      transientStateIdentity = UUID.randomUUID().toString();
    }
    return transientStateIdentity;
  }

  /**
   * Captures controller-owned recycle orchestration and coordinated solver state.
   *
   * <p>
   * Recycle equipment state is intentionally not captured here. Every registered recycle remains responsible for its
   * own future {@code TransientStateParticipant} contract.
   * </p>
   *
   * @return immutable serializable controller snapshot
   */
  public Snapshot captureTransientState() {
    ArrayList<Integer> acceptedSeedIndexes = new ArrayList<Integer>();
    List<Recycle> seeds = acceptedRecycleSeeds();
    for (int i = 0; i < recycleArray.size(); i++) {
      if (containsIdentity(seeds, recycleArray.get(i))) {
        acceptedSeedIndexes.add(i);
      }
    }
    return new Snapshot(getTransientStateIdentity(), new ArrayList<Recycle>(recycleArray),
        new ArrayList<Integer>(priorityArray), currentPriorityLevel, minimumPriorityLevel, maximumPriorityLevel,
        useCoordinatedAcceleration, coordinatedAccelerator == null ? null : coordinatedAccelerator.captureState(),
        acceptedSeedIndexes, compositionCoordinates);
  }

  /**
   * Restores a captured controller snapshot without replacing this controller instance.
   *
   * @param snapshot snapshot returned by {@link #captureTransientState()}
   * @throws NullPointerException if {@code snapshot} is null
   * @throws IllegalArgumentException if the snapshot belongs to another controller
   */
  public void restoreTransientState(Snapshot snapshot) {
    Objects.requireNonNull(snapshot, "snapshot cannot be null");
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException("Snapshot belongs to another RecycleController");
    }

    recycleArray.clear();
    recycleArray.addAll(snapshot.recycles);
    priorityArray.clear();
    priorityArray.addAll(snapshot.priorities);
    currentPriorityLevel = snapshot.currentPriorityLevel;
    minimumPriorityLevel = snapshot.minimumPriorityLevel;
    maximumPriorityLevel = snapshot.maximumPriorityLevel;
    useCoordinatedAcceleration = snapshot.useCoordinatedAcceleration;

    tearInputs = null;
    compositionCoordinates = snapshot.compositionCoordinates;
    if (snapshot.coordinatedAcceleratorState == null) {
      coordinatedAccelerator = null;
    } else {
      if (coordinatedAccelerator == null) {
        coordinatedAccelerator = new BroydenAccelerator();
      }
      coordinatedAccelerator.restoreState(snapshot.coordinatedAcceleratorState);
    }

    List<Recycle> seeds = acceptedRecycleSeeds();
    seeds.clear();
    for (int index : snapshot.acceptedSeedIndexes) {
      if (index < 0 || index >= recycleArray.size()) {
        throw new IllegalArgumentException("Snapshot contains an invalid accepted-recycle index " + index);
      }
      seeds.add(recycleArray.get(index));
    }
  }

  /** Immutable serializable state owned by one recycle controller. */
  public static final class Snapshot implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final ArrayList<Recycle> recycles;
    private final ArrayList<Integer> priorities;
    private final int currentPriorityLevel;
    private final int minimumPriorityLevel;
    private final int maximumPriorityLevel;
    private final boolean useCoordinatedAcceleration;
    private final BroydenAccelerator.Snapshot coordinatedAcceleratorState;
    private final ArrayList<Integer> acceptedSeedIndexes;
    /** Coordinate labels matching the stored inverse Jacobian, absent for legacy snapshots. */
    private final ArrayList<String> compositionCoordinates;

    private Snapshot(String stateIdentity, ArrayList<Recycle> recycles, ArrayList<Integer> priorities,
        int currentPriorityLevel, int minimumPriorityLevel, int maximumPriorityLevel,
        boolean useCoordinatedAcceleration, BroydenAccelerator.Snapshot coordinatedAcceleratorState,
        ArrayList<Integer> acceptedSeedIndexes, ArrayList<String> compositionCoordinates) {
      this.stateIdentity = stateIdentity;
      this.recycles = recycles;
      this.priorities = priorities;
      this.currentPriorityLevel = currentPriorityLevel;
      this.minimumPriorityLevel = minimumPriorityLevel;
      this.maximumPriorityLevel = maximumPriorityLevel;
      this.useCoordinatedAcceleration = useCoordinatedAcceleration;
      this.coordinatedAcceleratorState = coordinatedAcceleratorState;
      this.acceptedSeedIndexes = acceptedSeedIndexes;
      this.compositionCoordinates = compositionCoordinates == null ? null : new ArrayList<>(compositionCoordinates);
    }
  }
}
