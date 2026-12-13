package neqsim.process.equipment.pipeline.twophasepipe.numerics;

import static neqsim.util.util.ArrayUtils.copyMatrixArray;

import java.io.Serializable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Solves one isothermal two-fluid time level with phase transport, momentum and pressure-dependent volume closure in a
 * common nonlinear system.
 *
 * <p>
 * Each finite-volume cell has seven nonlinear unknowns: gas, oil and water mass per length; gas, oil and water momentum
 * per length; and cell pressure. The six conservation residuals use implicit midpoint by default, with backward Euler
 * available explicitly for temporal damping. The seventh residual is pressure-dependent volume closure. Total energy
 * remains unchanged by this isothermal kernel and must be advanced by a separately qualified thermal model.
 * </p>
 *
 * <p>
 * A fixed outlet pressure is supplied to {@link Model#evaluate} as a boundary-face condition. It is deliberately not
 * imposed on the final cell pressure, so the final cell retains its volume-closure equation and boundary transport can
 * remain conservative.
 * </p>
 *
 * <p>
 * The model callback must be transactional: repeated evaluations with identical arguments must return identical results
 * and must not advance accepted ledgers or retain trial state. Donor, regime and complementarity selections may be
 * frozen during a Jacobian through {@link Model#beginLinearization} and refreshed after a Newton update through
 * {@link Model#updateActiveSet}. The base residual and all colored probes use the same frozen choices. Every reported
 * active-set change triggers a fresh residual before the next refresh, with a bounded refresh budget per iterate.
 * </p>
 *
 * @author Even Solbraa
 */
public final class UnsplitTransientSolver implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(UnsplitTransientSolver.class);

  /** Number of phase mass and momentum conservation variables per cell. */
  public static final int CONSERVATIVE_VARIABLE_COUNT = 6;

  /** Number of nonlinear unknowns and residuals per cell. */
  public static final int BLOCK_SIZE = 7;

  private static final int PHASE_COUNT = 3;
  private static final double MINIMUM_SCALE = 1.0;
  private static final double MINIMUM_PRESSURE_SCALE = 1.0e5;
  private static final int DEFAULT_MAXIMUM_ACTIVE_SET_UPDATES = 20;

  private int maximumIterations = 20;
  private int maximumLineSearchSteps = 12;
  private int maximumActiveSetUpdates = DEFAULT_MAXIMUM_ACTIVE_SET_UPDATES;
  private static final int[] RESIDUAL_PROBE_ULPS = {-1, 1, -4, 4, -16, 16};
  private int cellStencilHalfWidth = 2;
  private double relativeTolerance = 1.0e-7;
  private double finiteDifferenceStep = 1.0e-6;
  private double minimumPressure = 1.0;
  private double fractionToBoundary = 0.99;
  private TimeIntegrationMethod timeIntegrationMethod = TimeIntegrationMethod.IMPLICIT_MIDPOINT;
  private boolean directionalComplementarityEnabled;

  /** Supported time levels for evaluating the complete conservative spatial operator. */
  public enum TimeIntegrationMethod {
    /** Second-order midpoint evaluation; the default method. */
    IMPLICIT_MIDPOINT(0.5),
    /** First-order endpoint evaluation with damping of stiff decaying modes. */
    BACKWARD_EULER(1.0);

    private final double weight;

    TimeIntegrationMethod(double weight) {
      this.weight = weight;
    }
  }

  /**
   * Transactional spatial model evaluated by the nonlinear solver.
   */
  public interface Model {
    /**
     * Evaluate six conservative rates and three phase densities at the selected trial time level.
     *
     * @param state seven-column conservative state; column six is unchanged isothermal energy
     * @param pressure cell-centre pressure in Pa at the selected time level used by conservative rates
     * @param closureState end-of-step conservative state used by volume closure
     * @param closurePressure end-of-step cell pressure in Pa used by phase densities
     * @param time selected coefficient-evaluation time in s, also used for end-state closure densities
     * @param outletPressure fixed outlet-face pressure in Pa, or NaN for a free outlet
     * @param outletPressureFixed true when the outlet face has a pressure boundary condition
     * @return transactional model evaluation
     */
    Evaluation evaluate(double[][] state, double[] pressure, double[][] closureState, double[] closurePressure,
        double time, double outletPressure, boolean outletPressureFixed);

    /**
     * Freeze nonsmooth donor, flow-regime and complementarity choices for one Jacobian, including its unperturbed base
     * residual. The solver releases these choices before the line search, even when initialization or a probe fails.
     *
     * @param state conservative state at the selected time level
     * @param pressure pressure in Pa at the selected time level
     */
    default void beginLinearization(double[][] state, double[] pressure) {
      // Optional for smooth models.
    }

    /**
     * Release any choices frozen by {@link #beginLinearization}, including partially initialized choices if that call
     * failed. Implementations must permit cleanup after a failed initialization.
     */
    default void endLinearization() {
      // Optional for smooth models.
    }

    /**
     * Refresh nonsmooth choices at the initial iterate or after an accepted Newton update. After a reported change the
     * solver reevaluates the residual before calling this method again at the same iterate. Calls receive defensive
     * state copies and occur outside a frozen linearization.
     *
     * @param state updated conservative state at the selected time level
     * @param pressure updated pressure in Pa at the selected time level
     * @return true when an active choice changed and the residual must be reevaluated
     */
    default boolean updateActiveSet(double[][] state, double[] pressure) {
      return false;
    }
  }

  /** Immutable result of one transactional model evaluation. */
  public static final class Evaluation {
    private final double[][] conservativeRates;
    private final double[][] phaseDensities;
    private final DirectionalPhaseFaceFlux[][] directionalPhaseFaceFluxes;
    private final double[] cellLengthsM;
    private final double[][] phaseMassSourcesPerLength;

    /**
     * Create an evaluation.
     *
     * @param conservativeRates six or more rates per cell in conservative-variable order
     * @param phaseDensities gas, oil and water densities with shape {@code [3][cellCount]}
     */
    public Evaluation(double[][] conservativeRates, double[][] phaseDensities) {
      this(conservativeRates, phaseDensities, null, null, null);
    }

    /**
     * Create an evaluation carrying the exact free directional face ledger used by the conservative rates.
     *
     * @param conservativeRates six or more rates per cell in conservative-variable order
     * @param phaseDensities gas, oil and water densities with shape {@code [3][cellCount]}
     * @param directionalPhaseFaceFluxes internal-face ledgers with shape {@code [cellCount - 1][3]}, or null for a
     * model without face diagnostics
     */
    public Evaluation(double[][] conservativeRates, double[][] phaseDensities,
        DirectionalPhaseFaceFlux[][] directionalPhaseFaceFluxes) {
      this(conservativeRates, phaseDensities, directionalPhaseFaceFluxes, null, null);
    }

    /**
     * Create an evaluation carrying the complete geometry and source ledger needed by a mixed face solve.
     *
     * @param conservativeRates six or more rates per cell in conservative-variable order
     * @param phaseDensities gas, oil and water densities with shape {@code [3][cellCount]}
     * @param directionalPhaseFaceFluxes internal-face ledgers with shape {@code [cellCount - 1][3]}, or null for a
     * model without face diagnostics
     * @param cellLengthsM physical cell lengths in m, or null for a model without geometry diagnostics
     * @param phaseMassSourcesPerLength phase mass sources in kg/(m s), shape {@code [cellCount][3]}, or null for a
     * model without source diagnostics
     */
    public Evaluation(double[][] conservativeRates, double[][] phaseDensities,
        DirectionalPhaseFaceFlux[][] directionalPhaseFaceFluxes, double[] cellLengthsM,
        double[][] phaseMassSourcesPerLength) {
      if (conservativeRates == null || phaseDensities == null) {
        throw new IllegalArgumentException("Model evaluation arrays cannot be null");
      }
      this.conservativeRates = copyMatrixArray(conservativeRates);
      this.phaseDensities = copyMatrixArray(phaseDensities);
      this.directionalPhaseFaceFluxes = copyMatrixArray(directionalPhaseFaceFluxes);
      this.cellLengthsM = cellLengthsM == null ? null : cellLengthsM.clone();
      this.phaseMassSourcesPerLength = phaseMassSourcesPerLength == null ? null
          : copyMatrixArray(phaseMassSourcesPerLength);
    }

    private void validate(int cellCount) {
      if (conservativeRates.length != cellCount || phaseDensities.length != PHASE_COUNT) {
        throw new IllegalArgumentException("Model evaluation dimensions do not match the cell count");
      }
      for (int cell = 0; cell < cellCount; cell++) {
        if (conservativeRates[cell] == null || conservativeRates[cell].length < CONSERVATIVE_VARIABLE_COUNT) {
          throw new IllegalArgumentException("Each cell requires six conservative rates");
        }
        for (int variable = 0; variable < CONSERVATIVE_VARIABLE_COUNT; variable++) {
          if (!Double.isFinite(conservativeRates[cell][variable])) {
            throw new IllegalArgumentException("Conservative rates must be finite");
          }
        }
      }
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        if (phaseDensities[phase] == null || phaseDensities[phase].length != cellCount) {
          throw new IllegalArgumentException("Each phase requires one density per cell");
        }
        for (int cell = 0; cell < cellCount; cell++) {
          if (!(phaseDensities[phase][cell] > 0.0) || !Double.isFinite(phaseDensities[phase][cell])) {
            throw new IllegalArgumentException("Phase densities must be positive and finite");
          }
        }
      }
      if (directionalPhaseFaceFluxes != null) {
        if (directionalPhaseFaceFluxes.length != Math.max(0, cellCount - 1)) {
          throw new IllegalArgumentException("Directional face count must be one less than the cell count");
        }
        for (DirectionalPhaseFaceFlux[] face : directionalPhaseFaceFluxes) {
          if (face == null || face.length != PHASE_COUNT) {
            throw new IllegalArgumentException("Every directional face requires gas, oil and water ledgers");
          }
          for (DirectionalPhaseFaceFlux phase : face) {
            if (phase == null) {
              throw new IllegalArgumentException("Directional phase face ledgers cannot be null");
            }
          }
        }
      }
      if (cellLengthsM != null) {
        if (cellLengthsM.length != cellCount) {
          throw new IllegalArgumentException("Cell-length count must match the cell count");
        }
        for (double cellLength : cellLengthsM) {
          if (!(cellLength > 0.0) || !Double.isFinite(cellLength)) {
            throw new IllegalArgumentException("Cell lengths must be positive and finite");
          }
        }
      }
      if (phaseMassSourcesPerLength != null) {
        if (phaseMassSourcesPerLength.length != cellCount) {
          throw new IllegalArgumentException("Phase-source count must match the cell count");
        }
        for (double[] cellSources : phaseMassSourcesPerLength) {
          if (cellSources == null || cellSources.length != PHASE_COUNT) {
            throw new IllegalArgumentException("Every cell requires gas, oil and water source rates");
          }
          for (double source : cellSources) {
            if (!Double.isFinite(source)) {
              throw new IllegalArgumentException("Phase mass sources must be finite");
            }
          }
        }
      }
    }

    /**
     * Return the exact free face transport associated with this rate evaluation.
     *
     * @return defensive outer copy, or null when the model did not provide a face ledger
     */
    public DirectionalPhaseFaceFlux[][] getDirectionalPhaseFaceFluxes() {
      return copyMatrixArray(directionalPhaseFaceFluxes);
    }

    /** @return defensive cell lengths in m, or null when the model did not provide geometry diagnostics */
    public double[] getCellLengthsM() {
      return cellLengthsM == null ? null : cellLengthsM.clone();
    }

    /**
     * @return defensive phase mass sources in kg/(m s), or null when the model did not provide source diagnostics
     */
    public double[][] getPhaseMassSourcesPerLength() {
      return phaseMassSourcesPerLength == null ? null : copyMatrixArray(phaseMassSourcesPerLength);
    }

    /** @return defensive conservative rates for an internal augmented residual */
    double[][] copyConservativeRates() {
      return copyMatrixArray(conservativeRates);
    }
  }

  /**
   * Reason a bounded nonlinear solve stopped. Model callback exceptions are propagated instead of returning a result.
   */
  public enum TerminationReason {
    /** Residual and active-set convergence gates passed. */
    CONVERGED,
    /** The nonlinear iteration budget was exhausted. */
    MAXIMUM_ITERATIONS,
    /** Active-set refreshes did not stabilize within the per-iterate budget. */
    ACTIVE_SET_UPDATE_LIMIT,
    /** The linearized system was singular or produced a nonfinite update. */
    SINGULAR_JACOBIAN,
    /** No positive Newton step satisfied the phase-mass and pressure bounds. */
    NO_ADMISSIBLE_STEP,
    /** No admissible trial passed the bounded line search. */
    LINE_SEARCH_FAILED
  }

  /** Immutable, serializable nonlinear solve result. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;
    private final double[][] state;
    private final double[] pressure;
    private final int iterations;
    private final int modelEvaluations;
    private final double maximumScaledResidual;
    private final int maximumScaledResidualIndex;
    private final double minimumAcceptedStepLength;
    private final boolean activeSetStable;
    private final boolean converged;
    private final TerminationReason terminationReason;
    private final double timeIntegrationWeight;
    private final DirectionalPhaseFaceFlux[][] directionalPhaseFaceFluxes;
    private final double[][] rejectedTrialState;
    private final double[] rejectedTrialPressure;

    private Result(double[][] state, double[] pressure, int iterations, int modelEvaluations,
        double maximumScaledResidual, int maximumScaledResidualIndex, double minimumAcceptedStepLength,
        boolean activeSetStable, boolean converged, TerminationReason terminationReason, double timeIntegrationWeight,
        DirectionalPhaseFaceFlux[][] directionalPhaseFaceFluxes, double[][] rejectedTrialState,
        double[] rejectedTrialPressure) {
      this.state = copyMatrixArray(state);
      this.pressure = pressure.clone();
      this.iterations = iterations;
      this.modelEvaluations = modelEvaluations;
      this.maximumScaledResidual = maximumScaledResidual;
      this.maximumScaledResidualIndex = maximumScaledResidualIndex;
      this.minimumAcceptedStepLength = minimumAcceptedStepLength;
      this.activeSetStable = activeSetStable;
      this.converged = converged;
      this.terminationReason = terminationReason;
      this.timeIntegrationWeight = timeIntegrationWeight;
      this.directionalPhaseFaceFluxes = copyMatrixArray(directionalPhaseFaceFluxes);
      this.rejectedTrialState = copyMatrixArray(rejectedTrialState);
      this.rejectedTrialPressure = rejectedTrialPressure == null ? null : rejectedTrialPressure.clone();
    }

    /** @return defensive copy of the conservative state */
    public double[][] getState() {
      return copyMatrixArray(state);
    }

    /** @return defensive copy of cell pressure in Pa */
    public double[] getPressure() {
      return pressure.clone();
    }

    /** @return nonlinear iterations used */
    public int getIterations() {
      return iterations;
    }

    /**
     * @return actual calls made by the solver to {@link Model#evaluate}, including frozen bases, colored probes,
     * active-set refresh residuals and rejected line-search trials; excludes work internal to model callbacks
     */
    public int getModelEvaluations() {
      return modelEvaluations;
    }

    /** @return maximum absolute scaled residual */
    public double getMaximumScaledResidual() {
      return maximumScaledResidual;
    }

    /** @return flattened cell-equation index owning the maximum scaled residual, or -1 for an empty system */
    public int getMaximumScaledResidualIndex() {
      return maximumScaledResidualIndex;
    }

    /** @return smallest accepted Newton line-search length */
    public double getMinimumAcceptedStepLength() {
      return minimumAcceptedStepLength;
    }

    /** @return whether donor/regime/complementarity choices were stable at exit */
    public boolean isActiveSetStable() {
      return activeSetStable;
    }

    /** @return true when residual and active-set gates both passed */
    public boolean isConverged() {
      return converged;
    }

    /** @return reason the nonlinear solve stopped */
    public TerminationReason getTerminationReason() {
      return terminationReason;
    }

    /**
     * Return the immutable end-state weight used by this solve, independently of subsequent solver configuration.
     *
     * @return 0.5 for implicit midpoint or 1.0 for backward Euler
     */
    public double getTimeIntegrationWeight() {
      // Results serialized before the method option was introduced used midpoint and have a zero field.
      return timeIntegrationWeight == 0.0 ? 0.5 : timeIntegrationWeight;
    }

    /**
     * Return solved internal gas/oil/water face transport when directional complementarity was enabled.
     *
     * @return defensive face-ledger array, or null for the legacy cell-only solve
     */
    public DirectionalPhaseFaceFlux[][] getDirectionalPhaseFaceFluxes() {
      return copyMatrixArray(directionalPhaseFaceFluxes);
    }

    /** @return whether the result retained a final rejected line-search trial */
    boolean hasRejectedTrial() {
      return rejectedTrialState != null && rejectedTrialPressure != null;
    }

    /** @return defensive final rejected conservative state, or null when line search did not fail */
    double[][] getRejectedTrialState() {
      return copyMatrixArray(rejectedTrialState);
    }

    /** @return defensive final rejected cell pressure in Pa, or null when line search did not fail */
    double[] getRejectedTrialPressure() {
      return rejectedTrialPressure == null ? null : rejectedTrialPressure.clone();
    }
  }

  private static final class CountingModel implements Model {
    private final Model delegate;
    private int evaluations;

    private CountingModel(Model delegate) {
      this.delegate = delegate;
    }

    @Override
    public Evaluation evaluate(double[][] state, double[] pressure, double[][] closureState, double[] closurePressure,
        double time, double outletPressure, boolean outletPressureFixed) {
      evaluations++;
      return delegate.evaluate(state, pressure, closureState, closurePressure, time, outletPressure,
          outletPressureFixed);
    }

    @Override
    public void beginLinearization(double[][] state, double[] pressure) {
      delegate.beginLinearization(state, pressure);
    }

    @Override
    public void endLinearization() {
      delegate.endLinearization();
    }

    @Override
    public boolean updateActiveSet(double[][] state, double[] pressure) {
      return delegate.updateActiveSet(state, pressure);
    }
  }

  private static final class ResidualEvaluation {
    private final double[] residual;
    private final double[][] midpointState;
    private final double[] midpointPressure;
    private final Evaluation modelEvaluation;

    private ResidualEvaluation(double[] residual, double[][] midpointState, double[] midpointPressure,
        Evaluation modelEvaluation) {
      this.residual = residual;
      this.midpointState = midpointState;
      this.midpointPressure = midpointPressure;
      this.modelEvaluation = modelEvaluation;
    }
  }

  /** Failure-only regularized trial accepted against the original nonlinear residual. */
  private static final class GlobalizedTrial {
    private final double[][] state;
    private final double[] pressure;
    private final ResidualEvaluation evaluation;
    private final double stepLength;
    private final double damping;
    private final double reductionRatio;

    /**
     * Store one accepted regularized step.
     *
     * @param state accepted detached conservative state
     * @param pressure accepted detached pressure in Pa
     * @param evaluation residual at the accepted state
     * @param stepLength admissibility fraction applied to the regularized update
     * @param damping dimensionless Levenberg damping
     * @param reductionRatio actual to predicted squared-residual reduction
     */
    private GlobalizedTrial(double[][] state, double[] pressure, ResidualEvaluation evaluation, double stepLength,
        double damping, double reductionRatio) {
      this.state = state;
      this.pressure = pressure;
      this.evaluation = evaluation;
      this.stepLength = stepLength;
      this.damping = damping;
      this.reductionRatio = reductionRatio;
    }
  }

  private static final class ActiveSetEvaluation {
    private final ResidualEvaluation evaluation;
    private final boolean stable;

    private ActiveSetEvaluation(ResidualEvaluation evaluation, boolean stable) {
      this.evaluation = evaluation;
      this.stable = stable;
    }
  }

  /** One evaluation of the augmented cell and face residual. */
  private static final class DirectionalResidualEvaluation {
    private final double[] residual;
    private final double[][] midpointState;
    private final double[] midpointPressure;
    private final Evaluation modelEvaluation;
    private final double[][] correctedRates;
    private final DirectionalPhaseFaceFlux[][] solvedFaces;

    /** Store one augmented residual and the ledgers needed by finite differences. */
    private DirectionalResidualEvaluation(double[] residual, double[][] midpointState, double[] midpointPressure,
        Evaluation modelEvaluation, double[][] correctedRates, DirectionalPhaseFaceFlux[][] solvedFaces) {
      this.residual = residual;
      this.midpointState = midpointState;
      this.midpointPressure = midpointPressure;
      this.modelEvaluation = modelEvaluation;
      this.correctedRates = correctedRates;
      this.solvedFaces = solvedFaces;
    }
  }

  private static final class Linearization implements AutoCloseable {
    private final Model model;

    private Linearization(Model model, ResidualEvaluation base) {
      this.model = model;
      try {
        model.beginLinearization(copyMatrixArray(base.midpointState), base.midpointPressure.clone());
      } catch (RuntimeException | Error failure) {
        try {
          model.endLinearization();
        } catch (RuntimeException | Error cleanupFailure) {
          if (cleanupFailure != failure) {
            failure.addSuppressed(cleanupFailure);
          }
        }
        throw failure;
      }
    }

    @Override
    public void close() {
      model.endLinearization();
    }
  }

  /**
   * Solve one common time level using the configured temporal method captured at entry.
   *
   * @param previousState accepted seven-column state
   * @param previousPressure accepted cell pressure in Pa
   * @param cellAreas pipe cross-sectional area per cell in m2
   * @param timeStep positive step duration in s
   * @param startTime accepted start time in s
   * @param outletPressure fixed outlet-face pressure in Pa, or NaN for a free outlet
   * @param outletPressureFixed true when the outlet face pressure is prescribed
   * @param model transactional spatial model
   * @return nonlinear result with a termination reason; a nonconverged result retains its final admissible iterate
   */
  public Result solve(double[][] previousState, double[] previousPressure, double[] cellAreas, double timeStep,
      double startTime, double outletPressure, boolean outletPressureFixed, Model model) {
    return solveWithTolerance(previousState, previousPressure, cellAreas, timeStep, startTime, outletPressure,
        outletPressureFixed, model, relativeTolerance, false);
  }

  /**
   * Solve one step with caller-owned convergence controls without mutating this solver's configuration.
   *
   * @param previousState accepted seven-column state
   * @param previousPressure accepted cell pressure in Pa
   * @param cellAreas pipe cross-sectional area per cell in m2
   * @param timeStep positive step duration in s
   * @param startTime accepted start time in s
   * @param outletPressure fixed outlet-face pressure in Pa, or NaN for a free outlet
   * @param outletPressureFixed true when the outlet face pressure is prescribed
   * @param model transactional spatial model
   * @param solveTolerance positive scaled tolerance bounded by the configured tolerance
   * @param allowNewtonRestart whether the cell-only solve may restart once from its first admissible trial after a
   * failed line search
   * @return nonlinear result subject to the same residual and active-set gates
   */
  Result solveWithTolerance(double[][] previousState, double[] previousPressure, double[] cellAreas, double timeStep,
      double startTime, double outletPressure, boolean outletPressureFixed, Model model, double solveTolerance,
      boolean allowNewtonRestart) {
    validateInputs(previousState, previousPressure, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed,
        model);
    if (!(solveTolerance > 0.0) || !Double.isFinite(solveTolerance) || solveTolerance > relativeTolerance) {
      throw new IllegalArgumentException("Solve tolerance must be positive, finite and no looser than configured");
    }
    if (isDirectionalComplementarityEnabled()) {
      return solveDirectional(previousState, previousPressure, cellAreas, timeStep, startTime, outletPressure,
          outletPressureFixed, model, solveTolerance);
    }
    double timeWeight = getTimeIntegrationMethod().weight;
    double[][] state = copyMatrixArray(previousState);
    double[] pressure = previousPressure.clone();
    double[] variableScale = createVariableScale(previousState, previousPressure);
    double[] jacobianIncrementOverrides = new double[variableScale.length];
    double[] lastAdaptiveIncrements = new double[variableScale.length];
    CountingModel countedModel = new CountingModel(model);
    int iterations = 0;
    double minimumAcceptedStep = 1.0;
    boolean restartAvailable = allowNewtonRestart;
    ResidualEvaluation current = evaluateResidual(previousState, previousPressure, state, pressure, cellAreas, timeStep,
        startTime, outletPressure, outletPressureFixed, countedModel, timeWeight);
    ActiveSetEvaluation refreshed = refreshActiveSet(previousState, previousPressure, state, pressure, cellAreas,
        timeStep, startTime, outletPressure, outletPressureFixed, countedModel, current, timeWeight);
    current = refreshed.evaluation;
    boolean activeSetStable = refreshed.stable;
    double residualNorm = maximumAbsolute(current.residual);
    TerminationReason terminationReason = activeSetStable ? TerminationReason.MAXIMUM_ITERATIONS
        : TerminationReason.ACTIVE_SET_UPDATE_LIMIT;

    double[][] rejectedTrialState = null;
    double[] rejectedTrialPressure = null;

    while (activeSetStable && iterations < maximumIterations && residualNorm > solveTolerance) {
      iterations++;
      double[][] jacobian;
      try (Linearization ignored = new Linearization(countedModel, current)) {
        current = evaluateResidual(previousState, previousPressure, state, pressure, cellAreas, timeStep, startTime,
            outletPressure, outletPressureFixed, countedModel, timeWeight);
        residualNorm = maximumAbsolute(current.residual);
        jacobian = approximateJacobian(previousState, previousPressure, state, pressure, cellAreas, variableScale,
            jacobianIncrementOverrides, current, timeStep, startTime, outletPressure, outletPressureFixed, countedModel,
            timeWeight);
      }
      for (int column = 0; column < jacobianIncrementOverrides.length; column++) {
        jacobianIncrementOverrides[column] = 0.0;
      }

      double[] rightHandSide = new double[current.residual.length];
      for (int row = 0; row < rightHandSide.length; row++) {
        rightHandSide[row] = -current.residual[row];
      }
      double[] normalizedUpdate;
      try {
        normalizedUpdate = solveDense(jacobian, rightHandSide);
      } catch (IllegalStateException singular) {
        terminationReason = TerminationReason.SINGULAR_JACOBIAN;
        break;
      }

      double admissibleStep = admissibleStepLength(state, pressure, variableScale, normalizedUpdate);
      double stepLength = Math.min(1.0, admissibleStep);
      if (!(stepLength > 0.0)) {
        terminationReason = TerminationReason.NO_ADMISSIBLE_STEP;
        break;
      }
      boolean accepted = false;
      ResidualEvaluation trial = current;
      double[][] trialState = state;
      double[] trialPressure = pressure;
      double[][] restartState = null;
      double[] restartPressure = null;
      ResidualEvaluation restart = null;
      double lastRejectedStepLength = Double.NaN;
      for (int lineSearch = 0; lineSearch < maximumLineSearchSteps && stepLength > 0.0; lineSearch++) {
        lastRejectedStepLength = stepLength;
        trialState = copyMatrixArray(state);
        trialPressure = pressure.clone();
        applyUpdate(trialState, trialPressure, variableScale, normalizedUpdate, stepLength);
        trial = evaluateResidual(previousState, previousPressure, trialState, trialPressure, cellAreas, timeStep,
            startTime, outletPressure, outletPressureFixed, countedModel, timeWeight);
        double trialNorm = maximumAbsolute(trial.residual);
        if (restartAvailable && iterations < maximumIterations && lineSearch == 0 && Double.isFinite(trialNorm)) {
          restart = trial;
          restartState = trialState;
          restartPressure = trialPressure;
        }
        if (trialNorm <= residualNorm * (1.0 - 1.0e-4 * stepLength) || trialNorm < solveTolerance) {
          accepted = true;
          break;
        }
        stepLength *= 0.5;
      }
      // A sub-ULP Newton update can round back to the starting vector. Evaluate the actual
      // finite-volume residual at neighboring representable states before rejecting a tracked step.
      if (!accepted && allowNewtonRestart && timeWeight == 1.0 && residualNorm <= 64.0 * solveTolerance) {
        ResidualEvaluation neighbor = improveRepresentableResidual(previousState, previousPressure, state, pressure,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, countedModel, timeWeight, current);
        if (neighbor != null) {
          // This recovery is restricted to backward Euler, where the evaluation point is the endpoint.
          trialState = neighbor.midpointState;
          trialPressure = neighbor.midpointPressure;
          trial = neighbor;
          accepted = true;
          stepLength = 1.0;
        }
      }
      if (!accepted && restart == null && allowNewtonRestart) {
        int worstRow = maximumAbsoluteIndex(trial.residual);
        int dominantColumn = dominantUpdateColumn(jacobian[worstRow], normalizedUpdate, lastRejectedStepLength);
        double adaptiveIncrement = selectAdaptiveMomentumIncrement(previousState, previousPressure, state, pressure,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, countedModel, timeWeight, current,
            worstRow, dominantColumn, variableScale);
        if (dominantColumn >= 0 && Double.isFinite(adaptiveIncrement)
            && adaptiveIncrement < 0.5 * finiteDifferenceIncrement(
                current.midpointState[dominantColumn / BLOCK_SIZE], dominantColumn % BLOCK_SIZE,
                variableScale[dominantColumn])
            && (lastAdaptiveIncrements[dominantColumn] == 0.0
                || adaptiveIncrement < 0.5 * lastAdaptiveIncrements[dominantColumn])) {
          jacobianIncrementOverrides[dominantColumn] = adaptiveIncrement;
          lastAdaptiveIncrements[dominantColumn] = adaptiveIncrement;
          logger.debug("Retrying Newton linearization with consistent centered momentum increment {} for column {}",
              adaptiveIncrement, dominantColumn);
          continue;
        }
        GlobalizedTrial globalized = tryRegularizedStep(previousState, previousPressure, state, pressure, cellAreas,
            timeStep, startTime, outletPressure, outletPressureFixed, countedModel, timeWeight, current, jacobian,
            variableScale);
        if (globalized != null) {
          trialState = globalized.state;
          trialPressure = globalized.pressure;
          trial = globalized.evaluation;
          stepLength = globalized.stepLength;
          accepted = true;
          logger.debug("Accepted failure-only regularized Newton step: damping={}, ratio={}, step={}",
              globalized.damping, globalized.reductionRatio, globalized.stepLength);
        }
      }
      if (!accepted) {
        if (restart == null) {
          rejectedTrialState = trialState;
          rejectedTrialPressure = trialPressure;
          if (logger.isDebugEnabled()) {
            String dominantColumnProbe = probeDominantColumn(previousState, previousPressure, state, pressure,
                cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight, current,
                jacobian, variableScale, normalizedUpdate, lastRejectedStepLength, trial.residual);
            logger.debug("Unsplit Newton line-search failure: {}{}{}",
                describeLineSearchFailure(current.residual, jacobian, normalizedUpdate, lastRejectedStepLength,
                    trial.residual),
                describePressureIteration(previousPressure, pressure, trialPressure, variableScale, normalizedUpdate,
                    lastRejectedStepLength, maximumAbsoluteIndex(trial.residual)),
                dominantColumnProbe);
          }
          terminationReason = TerminationReason.LINE_SEARCH_FAILED;
          break;
        }
        // A closure switch can block descent from the current side. Use the first admissible trial only as a
        // new linearization point and require convergence of the original equations before preparing an endpoint.
        restartAvailable = false;
        trialState = restartState;
        trialPressure = restartPressure;
        trial = restart;
      } else {
        minimumAcceptedStep = Math.min(minimumAcceptedStep, stepLength);
      }

      state = trialState;
      pressure = trialPressure;
      current = trial;
      for (int column = 0; column < lastAdaptiveIncrements.length; column++) {
        lastAdaptiveIncrements[column] = 0.0;
      }
      refreshed = refreshActiveSet(previousState, previousPressure, state, pressure, cellAreas, timeStep, startTime,
          outletPressure, outletPressureFixed, countedModel, current, timeWeight);
      current = refreshed.evaluation;
      activeSetStable = refreshed.stable;
      residualNorm = maximumAbsolute(current.residual);
      if (!activeSetStable) {
        terminationReason = TerminationReason.ACTIVE_SET_UPDATE_LIMIT;
      }
    }

    boolean converged = terminationReason == TerminationReason.MAXIMUM_ITERATIONS && residualNorm <= solveTolerance
        && activeSetStable;
    if (converged) {
      terminationReason = TerminationReason.CONVERGED;
    }
    return new Result(state, pressure, iterations, countedModel.evaluations, residualNorm,
        maximumAbsoluteIndex(current.residual), minimumAcceptedStep, activeSetStable, converged, terminationReason,
        timeWeight, null, rejectedTrialState, rejectedTrialPressure);
  }

  /** Solve the opt-in augmented cell/face system with frozen one-sided donor-presence rows. */
  private Result solveDirectional(double[][] previousState, double[] previousPressure, double[] cellAreas,
      double timeStep, double startTime, double outletPressure, boolean outletPressureFixed, Model model,
      double solveTolerance) {
    double timeWeight = getTimeIntegrationMethod().weight;
    double[][] state = copyMatrixArray(previousState);
    double[] pressure = previousPressure.clone();
    CountingModel countedModel = new CountingModel(model);
    Evaluation initialEvaluation = evaluateModel(previousState, previousPressure, state, pressure, startTime,
        outletPressure, outletPressureFixed, countedModel, timeWeight, timeStep);
    SignedFaceComplementarity.State faceState = SignedFaceComplementarity.initialize(initialEvaluation, state);
    double[] auxiliary = faceState.getValues();
    double[] variableScale = createDirectionalVariableScale(previousState, previousPressure, faceState);
    int iterations = 0;
    double minimumAcceptedStep = 1.0;
    DirectionalResidualEvaluation current = evaluateDirectionalResidual(previousState, previousPressure, state,
        pressure, auxiliary, faceState, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed,
        countedModel, timeWeight);
    boolean activeSetStable = refreshDirectionalActiveSet(previousState, previousPressure, state, pressure, auxiliary,
        faceState, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, countedModel, current,
        timeWeight);
    current = evaluateDirectionalResidual(previousState, previousPressure, state, pressure, auxiliary, faceState,
        cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, countedModel, timeWeight);
    double residualNorm = maximumAbsolute(current.residual);
    TerminationReason terminationReason = activeSetStable ? TerminationReason.MAXIMUM_ITERATIONS
        : TerminationReason.ACTIVE_SET_UPDATE_LIMIT;

    while (activeSetStable && iterations < maximumIterations && residualNorm > solveTolerance) {
      iterations++;
      double[][] jacobian;
      try (Linearization ignored = new Linearization(countedModel, new ResidualEvaluation(current.residual,
          current.midpointState, current.midpointPressure, current.modelEvaluation))) {
        current = evaluateDirectionalResidual(previousState, previousPressure, state, pressure, auxiliary, faceState,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, countedModel, timeWeight);
        residualNorm = maximumAbsolute(current.residual);
        jacobian = approximateDirectionalJacobian(previousState, previousPressure, state, pressure, auxiliary,
            faceState, cellAreas, variableScale, current, timeStep, startTime, outletPressure, outletPressureFixed,
            countedModel, timeWeight);
      }

      double[] rightHandSide = new double[current.residual.length];
      for (int row = 0; row < rightHandSide.length; row++) {
        rightHandSide[row] = -current.residual[row];
      }
      double[] normalizedUpdate;
      try {
        // The augmented KKT ordering deliberately couples zero-residual face rows to cell variables with different
        // indices. The cell-only homogeneous-block shortcut assumes identical row/column partitions and can therefore
        // report a singular subblock even when the complete complementarity Jacobian is nonsingular.
        normalizedUpdate = solveDenseDirect(jacobian, rightHandSide);
      } catch (IllegalStateException singular) {
        terminationReason = TerminationReason.SINGULAR_JACOBIAN;
        break;
      }
      projectDirectionalUpdateAtActiveBounds(state, auxiliary, variableScale, normalizedUpdate);
      double admissibleStep = directionalAdmissibleStepLength(state, pressure, auxiliary, variableScale,
          normalizedUpdate);
      double stepLength = Math.min(1.0, admissibleStep);
      if (!(stepLength > 0.0)) {
        terminationReason = TerminationReason.NO_ADMISSIBLE_STEP;
        break;
      }
      boolean accepted = false;
      DirectionalResidualEvaluation trial = current;
      double[][] trialState = state;
      double[] trialPressure = pressure;
      double[] trialAuxiliary = auxiliary;
      SignedFaceComplementarity.State trialFaceState = faceState;
      for (int lineSearch = 0; lineSearch < maximumLineSearchSteps && stepLength > 0.0; lineSearch++) {
        trialState = copyMatrixArray(state);
        trialPressure = pressure.clone();
        trialAuxiliary = auxiliary.clone();
        trialFaceState = faceState.copy();
        applyDirectionalUpdate(trialState, trialPressure, trialAuxiliary, variableScale, normalizedUpdate, stepLength);
        trial = evaluateDirectionalResidual(previousState, previousPressure, trialState, trialPressure, trialAuxiliary,
            trialFaceState, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, countedModel,
            timeWeight);
        if (SignedFaceComplementarity.refreshActiveSet(trial.modelEvaluation, trialState, trialFaceState)) {
          trial = evaluateDirectionalResidual(previousState, previousPressure, trialState, trialPressure,
              trialAuxiliary, trialFaceState, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed,
              countedModel, timeWeight);
        }
        double trialNorm = maximumAbsolute(trial.residual);
        if (trialNorm <= residualNorm * (1.0 - 1.0e-4 * stepLength) || trialNorm < solveTolerance) {
          accepted = true;
          break;
        }
        stepLength *= 0.5;
      }
      if (!accepted) {
        terminationReason = TerminationReason.LINE_SEARCH_FAILED;
        break;
      }
      state = trialState;
      pressure = trialPressure;
      auxiliary = trialAuxiliary;
      faceState = trialFaceState;
      faceState.setValues(auxiliary);
      current = trial;
      minimumAcceptedStep = Math.min(minimumAcceptedStep, stepLength);
      activeSetStable = refreshDirectionalActiveSet(previousState, previousPressure, state, pressure, auxiliary,
          faceState, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, countedModel, current,
          timeWeight);
      current = evaluateDirectionalResidual(previousState, previousPressure, state, pressure, auxiliary, faceState,
          cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, countedModel, timeWeight);
      residualNorm = maximumAbsolute(current.residual);
      if (!activeSetStable) {
        terminationReason = TerminationReason.ACTIVE_SET_UPDATE_LIMIT;
      }
    }
    boolean converged = terminationReason == TerminationReason.MAXIMUM_ITERATIONS && residualNorm <= solveTolerance
        && activeSetStable;
    if (converged) {
      terminationReason = TerminationReason.CONVERGED;
    }
    return new Result(state, pressure, iterations, countedModel.evaluations, residualNorm,
        maximumAbsoluteIndex(current.residual), minimumAcceptedStep, activeSetStable, converged, terminationReason,
        timeWeight, current.solvedFaces, null, null);
  }

  /** Evaluate the free model once at the selected time level. */
  private Evaluation evaluateModel(double[][] previousState, double[] previousPressure, double[][] candidateState,
      double[] candidatePressure, double startTime, double outletPressure, boolean outletPressureFixed, Model model,
      double timeWeight, double timeStep) {
    int cellCount = previousState.length;
    double[][] selectedState = copyMatrixArray(previousState);
    double[] selectedPressure = new double[cellCount];
    for (int cell = 0; cell < cellCount; cell++) {
      for (int variable = 0; variable < CONSERVATIVE_VARIABLE_COUNT; variable++) {
        selectedState[cell][variable] = timeWeight == 1.0 ? candidateState[cell][variable]
            : 0.5 * (previousState[cell][variable] + candidateState[cell][variable]);
      }
      selectedPressure[cell] = timeWeight == 1.0 ? candidatePressure[cell]
          : 0.5 * (previousPressure[cell] + candidatePressure[cell]);
    }
    Evaluation evaluation = model.evaluate(copyMatrixArray(selectedState), selectedPressure.clone(),
        copyMatrixArray(candidateState), candidatePressure.clone(), startTime + timeWeight * timeStep, outletPressure,
        outletPressureFixed);
    if (evaluation == null) {
      throw new IllegalArgumentException("Model evaluation cannot be null");
    }
    evaluation.validate(cellCount);
    return evaluation;
  }

  /** Evaluate cell conservation, endpoint volume and signed-face KKT rows together. */
  private DirectionalResidualEvaluation evaluateDirectionalResidual(double[][] previousState, double[] previousPressure,
      double[][] candidateState, double[] candidatePressure, double[] auxiliary,
      SignedFaceComplementarity.State faceState, double[] cellAreas, double timeStep, double startTime,
      double outletPressure, boolean outletPressureFixed, Model model, double timeWeight) {
    int cellCount = previousState.length;
    double[][] midpointState = copyMatrixArray(previousState);
    double[] midpointPressure = new double[cellCount];
    for (int cell = 0; cell < cellCount; cell++) {
      for (int variable = 0; variable < CONSERVATIVE_VARIABLE_COUNT; variable++) {
        midpointState[cell][variable] = timeWeight == 1.0 ? candidateState[cell][variable]
            : 0.5 * (previousState[cell][variable] + candidateState[cell][variable]);
      }
      midpointPressure[cell] = timeWeight == 1.0 ? candidatePressure[cell]
          : 0.5 * (previousPressure[cell] + candidatePressure[cell]);
    }
    Evaluation evaluation = model.evaluate(copyMatrixArray(midpointState), midpointPressure.clone(),
        copyMatrixArray(candidateState), candidatePressure.clone(), startTime + timeWeight * timeStep, outletPressure,
        outletPressureFixed);
    if (evaluation == null) {
      throw new IllegalArgumentException("Model evaluation cannot be null");
    }
    evaluation.validate(cellCount);
    faceState.setValues(auxiliary);
    SignedFaceComplementarity.Evaluation faceEvaluation = SignedFaceComplementarity.evaluate(evaluation, candidateState,
        faceState);
    double[][] correctedRates = faceEvaluation.getConservativeRates();
    double[] faceResidual = faceEvaluation.getResidual();
    double[] residual = new double[cellCount * BLOCK_SIZE + faceResidual.length];
    for (int cell = 0; cell < cellCount; cell++) {
      int offset = cell * BLOCK_SIZE;
      for (int variable = 0; variable < CONSERVATIVE_VARIABLE_COUNT; variable++) {
        double scale = Math.max(MINIMUM_SCALE, Math.abs(previousState[cell][variable]));
        residual[offset + variable] = (candidateState[cell][variable] - previousState[cell][variable]
            - timeStep * correctedRates[cell][variable]) / scale;
      }
      double occupiedArea = 0.0;
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        occupiedArea += candidateState[cell][phase] / evaluation.phaseDensities[phase][cell];
      }
      residual[offset + CONSERVATIVE_VARIABLE_COUNT] = (occupiedArea - cellAreas[cell]) / cellAreas[cell];
    }
    System.arraycopy(faceResidual, 0, residual, cellCount * BLOCK_SIZE, faceResidual.length);
    return new DirectionalResidualEvaluation(residual, midpointState, midpointPressure, evaluation, correctedRates,
        faceEvaluation.getSolvedFaces());
  }

  /** Refresh model and exact donor-presence active rows with a bounded deterministic loop. */
  private boolean refreshDirectionalActiveSet(double[][] previousState, double[] previousPressure,
      double[][] candidateState, double[] candidatePressure, double[] auxiliary,
      SignedFaceComplementarity.State faceState, double[] cellAreas, double timeStep, double startTime,
      double outletPressure, boolean outletPressureFixed, Model model, DirectionalResidualEvaluation current,
      double timeWeight) {
    for (int update = 0; update < getMaximumActiveSetUpdates(); update++) {
      boolean changed = model.updateActiveSet(copyMatrixArray(current.midpointState), current.midpointPressure.clone());
      changed |= SignedFaceComplementarity.refreshActiveSet(current.modelEvaluation, candidateState, faceState);
      if (!changed) {
        return true;
      }
      current = evaluateDirectionalResidual(previousState, previousPressure, candidateState, candidatePressure,
          auxiliary, faceState, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
    }
    return false;
  }

  /** Create fixed physical scaling for cell and auxiliary unknowns. */
  private static double[] createDirectionalVariableScale(double[][] state, double[] pressure,
      SignedFaceComplementarity.State faceState) {
    double[] cellScale = createVariableScale(state, pressure);
    double[] faceScale = faceState.getScales();
    double[] result = new double[cellScale.length + faceScale.length];
    System.arraycopy(cellScale, 0, result, 0, cellScale.length);
    System.arraycopy(faceScale, 0, result, cellScale.length, faceScale.length);
    return result;
  }

  /** Build the exact 71-color augmented finite-difference Jacobian. */
  private double[][] approximateDirectionalJacobian(double[][] previousState, double[] previousPressure,
      double[][] candidateState, double[] candidatePressure, double[] auxiliary,
      SignedFaceComplementarity.State faceState, double[] cellAreas, double[] variableScale,
      DirectionalResidualEvaluation base, double timeStep, double startTime, double outletPressure,
      boolean outletPressureFixed, Model model, double timeWeight) {
    int cellCount = previousState.length;
    int dimension = SignedFaceComplementarity.dimension(cellCount);
    double[][] jacobian = new double[dimension][dimension];
    for (int color = 0; color < SignedFaceComplementarity.TOTAL_COLOR_COUNT; color++) {
      double[][] perturbedState = copyMatrixArray(candidateState);
      double[] perturbedPressure = candidatePressure.clone();
      double[] perturbedAuxiliary = auxiliary.clone();
      double[] increments = new double[dimension];
      for (int column = 0; column < dimension; column++) {
        if (SignedFaceComplementarity.color(cellCount, column) != color) {
          continue;
        }
        double increment;
        if (column < cellCount * BLOCK_SIZE) {
          int cell = column / BLOCK_SIZE;
          int variable = column % BLOCK_SIZE;
          increment = finiteDifferenceIncrement(base.midpointState[cell], variable, variableScale[column]);
          if (variable < CONSERVATIVE_VARIABLE_COUNT) {
            perturbedState[cell][variable] += increment;
            if (perturbedState[cell][variable] == candidateState[cell][variable]) {
              perturbedState[cell][variable] = Math.nextUp(candidateState[cell][variable]);
            }
            increments[column] = perturbedState[cell][variable] - candidateState[cell][variable];
          } else {
            perturbedPressure[cell] += increment;
            if (perturbedPressure[cell] == candidatePressure[cell]) {
              perturbedPressure[cell] = Math.nextUp(candidatePressure[cell]);
            }
            increments[column] = perturbedPressure[cell] - candidatePressure[cell];
          }
        } else {
          int local = column - cellCount * BLOCK_SIZE;
          increment = finiteDifferenceStep * variableScale[column];
          perturbedAuxiliary[local] += increment;
          if (perturbedAuxiliary[local] == auxiliary[local]) {
            perturbedAuxiliary[local] = Math.nextUp(auxiliary[local]);
          }
          increments[column] = perturbedAuxiliary[local] - auxiliary[local];
        }
      }
      DirectionalResidualEvaluation perturbed = evaluateDirectionalResidual(previousState, previousPressure,
          perturbedState, perturbedPressure, perturbedAuxiliary, faceState, cellAreas, timeStep, startTime,
          outletPressure, outletPressureFixed, model, timeWeight);
      for (int column = 0; column < dimension; column++) {
        if (increments[column] == 0.0) {
          continue;
        }
        fillDirectionalJacobianColumn(jacobian, column, increments[column], variableScale[column], previousState,
            candidateState, perturbedState, cellAreas, base, perturbed, timeStep);
      }
    }
    faceState.setValues(auxiliary);
    return jacobian;
  }

  /** Fill only rows in the declared support of one colored column. */
  private void fillDirectionalJacobianColumn(double[][] jacobian, int column, double increment, double columnScale,
      double[][] previousState, double[][] candidateState, double[][] perturbedState, double[] cellAreas,
      DirectionalResidualEvaluation base, DirectionalResidualEvaluation perturbed, double timeStep) {
    int cellCount = previousState.length;
    int cellDimension = cellCount * BLOCK_SIZE;
    if (column < cellDimension) {
      int cell = column / BLOCK_SIZE;
      int firstCell = Math.max(0, cell - cellStencilHalfWidth);
      int lastCell = Math.min(cellCount - 1, cell + cellStencilHalfWidth);
      for (int rowCell = firstCell; rowCell <= lastCell; rowCell++) {
        for (int variable = 0; variable < BLOCK_SIZE; variable++) {
          int row = rowCell * BLOCK_SIZE + variable;
          jacobian[row][column] = directionalResidualDifference(previousState, candidateState, perturbedState,
              cellAreas, base, perturbed, rowCell, variable, timeStep) / increment * columnScale;
        }
      }
      int firstFace = Math.max(0, cell - cellStencilHalfWidth);
      int lastFace = Math.min(cellCount - 2, cell + cellStencilHalfWidth);
      for (int face = firstFace; face <= lastFace; face++) {
        for (int variable = 0; variable < SignedFaceComplementarity.VARIABLES_PER_FACE; variable++) {
          int row = cellDimension + face * SignedFaceComplementarity.VARIABLES_PER_FACE + variable;
          jacobian[row][column] = (perturbed.residual[row] - base.residual[row]) / increment * columnScale;
        }
      }
      return;
    }
    int local = column - cellDimension;
    int face = local / SignedFaceComplementarity.VARIABLES_PER_FACE;
    for (int rowCell = face; rowCell <= face + 1; rowCell++) {
      for (int variable = 0; variable < BLOCK_SIZE; variable++) {
        int row = rowCell * BLOCK_SIZE + variable;
        jacobian[row][column] = directionalResidualDifference(previousState, candidateState, perturbedState, cellAreas,
            base, perturbed, rowCell, variable, timeStep) / increment * columnScale;
      }
    }
    for (int variable = 0; variable < SignedFaceComplementarity.VARIABLES_PER_FACE; variable++) {
      int row = cellDimension + face * SignedFaceComplementarity.VARIABLES_PER_FACE + variable;
      jacobian[row][column] = (perturbed.residual[row] - base.residual[row]) / increment * columnScale;
    }
  }

  /** Difference augmented cell residual terms before summing. */
  private static double directionalResidualDifference(double[][] previousState, double[][] candidateState,
      double[][] perturbedState, double[] cellAreas, DirectionalResidualEvaluation base,
      DirectionalResidualEvaluation perturbed, int cell, int variable, double timeStep) {
    if (variable < CONSERVATIVE_VARIABLE_COUNT) {
      double scale = Math.max(MINIMUM_SCALE, Math.abs(previousState[cell][variable]));
      double stateDifference = perturbedState[cell][variable] - candidateState[cell][variable];
      double rateDifference = perturbed.correctedRates[cell][variable] - base.correctedRates[cell][variable];
      return (stateDifference - timeStep * rateDifference) / scale;
    }
    double occupiedAreaDifference = 0.0;
    for (int phase = 0; phase < PHASE_COUNT; phase++) {
      double density = base.modelEvaluation.phaseDensities[phase][cell];
      double perturbedDensity = perturbed.modelEvaluation.phaseDensities[phase][cell];
      double massDifference = perturbedState[cell][phase] - candidateState[cell][phase];
      occupiedAreaDifference += massDifference / perturbedDensity
          + candidateState[cell][phase] / perturbedDensity * ((density - perturbedDensity) / density);
    }
    return occupiedAreaDifference / cellAreas[cell];
  }

  /**
   * Project outward Newton components at exact nonnegative bounds onto the feasible tangent cone.
   *
   * <p>
   * This changes the search direction before a trial is formed; it does not clip a cell inventory or accepted flux.
   * Positive release directions remain available to the nonlinear solve.
   * </p>
   *
   * @param state current conservative cell state
   * @param auxiliary current face variables
   * @param variableScale physical scaling for the augmented nonlinear vector
   * @param normalizedUpdate Newton update to project in place
   */
  private static void projectDirectionalUpdateAtActiveBounds(double[][] state, double[] auxiliary,
      double[] variableScale, double[] normalizedUpdate) {
    for (int cell = 0; cell < state.length; cell++) {
      int cellOffset = cell * BLOCK_SIZE;
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        int variable = cellOffset + phase;
        if (state[cell][phase] == 0.0 && variableScale[variable] * normalizedUpdate[variable] < 0.0) {
          normalizedUpdate[variable] = 0.0;
        }
      }
    }
    int offset = state.length * BLOCK_SIZE;
    for (int variable = 0; variable < auxiliary.length; variable++) {
      int localVariable = variable % SignedFaceComplementarity.VARIABLES_PER_PHASE_FACE;
      int directionalVariable = localVariable % SignedFaceComplementarity.VARIABLES_PER_DIRECTION;
      if (directionalVariable != SignedFaceComplementarity.ADVECTIVE_MOMENTUM && auxiliary[variable] == 0.0
          && variableScale[offset + variable] * normalizedUpdate[offset + variable] < 0.0) {
        normalizedUpdate[offset + variable] = 0.0;
      }
    }
  }

  /**
   * Bound cell phase masses, pressure, directional magnitude and multiplier.
   *
   * <p>
   * Directional phase masses and complementarity variables may land exactly on zero so the next frozen active-set
   * refresh can select an exact phase-absence or donor-direction event. Pressure retains the configured interior
   * fraction because it has no complementary boundary row.
   * </p>
   */
  private double directionalAdmissibleStepLength(double[][] state, double[] pressure, double[] auxiliary,
      double[] variableScale, double[] normalizedUpdate) {
    double step = 1.0;
    for (int cell = 0; cell < state.length; cell++) {
      int cellOffset = cell * BLOCK_SIZE;
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        double change = variableScale[cellOffset + phase] * normalizedUpdate[cellOffset + phase];
        if (change < 0.0) {
          step = Math.min(step, state[cell][phase] / -change);
        }
      }
      double pressureChange = variableScale[cellOffset + CONSERVATIVE_VARIABLE_COUNT]
          * normalizedUpdate[cellOffset + CONSERVATIVE_VARIABLE_COUNT];
      if (pressureChange < 0.0) {
        step = Math.min(step, fractionToBoundary * (pressure[cell] - minimumPressure) / -pressureChange);
      }
    }
    int offset = state.length * BLOCK_SIZE;
    for (int variable = 0; variable < auxiliary.length; variable++) {
      int localVariable = variable % SignedFaceComplementarity.VARIABLES_PER_PHASE_FACE;
      int directionalVariable = localVariable % SignedFaceComplementarity.VARIABLES_PER_DIRECTION;
      if (directionalVariable == SignedFaceComplementarity.ADVECTIVE_MOMENTUM) {
        continue;
      }
      double change = variableScale[offset + variable] * normalizedUpdate[offset + variable];
      if (change < 0.0) {
        step = Math.min(step, auxiliary[variable] / -change);
      }
    }
    return Math.max(0.0, step);
  }

  /** Apply one augmented Newton update. */
  private static void applyDirectionalUpdate(double[][] state, double[] pressure, double[] auxiliary,
      double[] variableScale, double[] normalizedUpdate, double stepLength) {
    double[][] originalState = copyMatrixArray(state);
    double[] originalAuxiliary = auxiliary.clone();
    applyUpdate(state, pressure, variableScale, normalizedUpdate, stepLength);
    int offset = state.length * BLOCK_SIZE;
    for (int cell = 0; cell < state.length; cell++) {
      int cellOffset = cell * BLOCK_SIZE;
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        double change = variableScale[cellOffset + phase] * normalizedUpdate[cellOffset + phase];
        if (change < 0.0 && stepLength == originalState[cell][phase] / -change) {
          state[cell][phase] = 0.0;
        }
      }
    }
    for (int variable = 0; variable < auxiliary.length; variable++) {
      double change = variableScale[offset + variable] * normalizedUpdate[offset + variable];
      auxiliary[variable] += stepLength * change;
      int localVariable = variable % SignedFaceComplementarity.VARIABLES_PER_PHASE_FACE;
      int directionalVariable = localVariable % SignedFaceComplementarity.VARIABLES_PER_DIRECTION;
      if (directionalVariable != SignedFaceComplementarity.ADVECTIVE_MOMENTUM && change < 0.0
          && stepLength == originalAuxiliary[variable] / -change) {
        auxiliary[variable] = 0.0;
      }
    }
  }

  /**
   * Evaluate the scaled residual with the currently configured temporal method for directional-derivative tests.
   *
   * @param previousState accepted state
   * @param previousPressure accepted pressure in Pa
   * @param candidateState candidate state
   * @param candidatePressure candidate pressure in Pa
   * @param cellAreas cell areas in m2
   * @param timeStep step duration in s
   * @param startTime accepted start time in s
   * @param outletPressure outlet-face pressure in Pa
   * @param outletPressureFixed whether the outlet-face pressure is prescribed
   * @param model transactional model
   * @return scaled residual ordered by seven-variable cell blocks
   */
  public double[] residual(double[][] previousState, double[] previousPressure, double[][] candidateState,
      double[] candidatePressure, double[] cellAreas, double timeStep, double startTime, double outletPressure,
      boolean outletPressureFixed, Model model) {
    validateInputs(previousState, previousPressure, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed,
        model);
    validateCandidate(candidateState, candidatePressure, previousState.length);
    return evaluateResidual(previousState, previousPressure, candidateState, candidatePressure, cellAreas, timeStep,
        startTime, outletPressure, outletPressureFixed, model, getTimeIntegrationMethod().weight).residual;
  }

  /**
   * Build the colored finite-difference Jacobian of the scaled residual with respect to scaled unknowns. This
   * diagnostic uses the currently configured temporal method and supports independent directional-derivative
   * qualification without exposing or mutating a nonlinear solve in progress.
   *
   * <p>
   * A present phase is perturbed relative to its own common-time-level mass or momentum, while the nonlinear variable
   * and residual scales remain unchanged. This avoids replacing a small phase inventory by a much larger one merely to
   * estimate a derivative. Conservative and occupied-area differences are evaluated term by term so a trace-phase
   * volume derivative is not lost when the bulk liquid volume is added. This does not remove finite-precision limits or
   * discontinuities in the supplied constitutive model.
   * </p>
   *
   * @param previousState accepted state
   * @param previousPressure accepted pressure in Pa
   * @param candidateState candidate state
   * @param candidatePressure candidate pressure in Pa
   * @param cellAreas cell areas in m2
   * @param timeStep step duration in s
   * @param startTime accepted start time in s
   * @param outletPressure outlet-face pressure in Pa
   * @param outletPressureFixed whether the outlet-face pressure is prescribed
   * @param model transactional model
   * @return square Jacobian ordered by seven-variable cell blocks
   * @throws IllegalStateException if the active set does not stabilize within the configured refresh budget
   */
  public double[][] scaledJacobian(double[][] previousState, double[] previousPressure, double[][] candidateState,
      double[] candidatePressure, double[] cellAreas, double timeStep, double startTime, double outletPressure,
      boolean outletPressureFixed, Model model) {
    validateInputs(previousState, previousPressure, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed,
        model);
    validateCandidate(candidateState, candidatePressure, previousState.length);
    double timeWeight = getTimeIntegrationMethod().weight;
    ResidualEvaluation base = evaluateResidual(previousState, previousPressure, candidateState, candidatePressure,
        cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
    ActiveSetEvaluation refreshed = refreshActiveSet(previousState, previousPressure, candidateState, candidatePressure,
        cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, base, timeWeight);
    if (!refreshed.stable) {
      throw new IllegalStateException(
          "Active set did not stabilize after " + getMaximumActiveSetUpdates() + " refresh attempts");
    }
    base = refreshed.evaluation;
    try (Linearization ignored = new Linearization(model, base)) {
      // Use the same frozen choices for the base and every perturbed column.
      base = evaluateResidual(previousState, previousPressure, candidateState, candidatePressure, cellAreas, timeStep,
          startTime, outletPressure, outletPressureFixed, model, timeWeight);
      return approximateJacobian(previousState, previousPressure, candidateState, candidatePressure, cellAreas,
          createVariableScale(previousState, previousPressure), new double[previousState.length * BLOCK_SIZE], base,
          timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
    }
  }

  /**
   * Resolve roundoff close to a backward-Euler root by testing representable neighbors in the stencil of the worst
   * equation. The fixed search budget applies only after line search stalls. Every probe counts as a model evaluation
   * and must improve the original maximum residual.
   */
  private ResidualEvaluation improveRepresentableResidual(double[][] previousState, double[] previousPressure,
      double[][] state, double[] pressure, double[] cellAreas, double timeStep, double startTime, double outletPressure,
      boolean outletPressureFixed, CountingModel model, double timeWeight, ResidualEvaluation current) {
    int worstCell = maximumAbsoluteIndex(current.residual) / BLOCK_SIZE;
    double best = maximumAbsolute(current.residual);
    ResidualEvaluation result = null;
    for (int cell = Math.max(0, worstCell - cellStencilHalfWidth); cell <= Math.min(state.length - 1,
        worstCell + cellStencilHalfWidth); cell++) {
      for (int variable = 0; variable < BLOCK_SIZE; variable++) {
        boolean pressureColumn = variable == CONSERVATIVE_VARIABLE_COUNT;
        double value = pressureColumn ? pressure[cell] : state[cell][variable];
        if (value == 0.0) {
          continue;
        }
        for (int ulps : RESIDUAL_PROBE_ULPS) {
          double shifted = value + ulps * Math.ulp(value);
          if (!Double.isFinite(shifted) || ((pressureColumn || variable < PHASE_COUNT) && shifted <= 0.0)) {
            continue;
          }
          double[][] probeState = copyMatrixArray(state);
          double[] probePressure = pressure.clone();
          if (pressureColumn) {
            probePressure[cell] = shifted;
          } else {
            probeState[cell][variable] = shifted;
          }
          ResidualEvaluation probe = evaluateResidual(previousState, previousPressure, probeState, probePressure,
              cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
          double score = maximumAbsolute(probe.residual);
          if (score < best) {
            best = score;
            result = probe;
          }
        }
      }
    }
    return result;
  }

  private ActiveSetEvaluation refreshActiveSet(double[][] previousState, double[] previousPressure,
      double[][] candidateState, double[] candidatePressure, double[] cellAreas, double timeStep, double startTime,
      double outletPressure, boolean outletPressureFixed, Model model, ResidualEvaluation current, double timeWeight) {
    for (int update = 0; update < getMaximumActiveSetUpdates(); update++) {
      if (!model.updateActiveSet(copyMatrixArray(current.midpointState), current.midpointPressure.clone())) {
        return new ActiveSetEvaluation(current, true);
      }
      // Even the last permitted switch invalidates the old residual. Keep the
      // returned diagnostics consistent with the final active choices on failure.
      current = evaluateResidual(previousState, previousPressure, candidateState, candidatePressure, cellAreas,
          timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
    }
    return new ActiveSetEvaluation(current, false);
  }

  private ResidualEvaluation evaluateResidual(double[][] previousState, double[] previousPressure,
      double[][] candidateState, double[] candidatePressure, double[] cellAreas, double timeStep, double startTime,
      double outletPressure, boolean outletPressureFixed, Model model, double timeWeight) {
    int cellCount = previousState.length;
    double[][] midpointState = copyMatrixArray(previousState);
    double[] midpointPressure = new double[cellCount];
    for (int cell = 0; cell < cellCount; cell++) {
      for (int variable = 0; variable < CONSERVATIVE_VARIABLE_COUNT; variable++) {
        midpointState[cell][variable] = timeWeight == 1.0 ? candidateState[cell][variable]
            : 0.5 * (previousState[cell][variable] + candidateState[cell][variable]);
      }
      midpointPressure[cell] = timeWeight == 1.0 ? candidatePressure[cell]
          : 0.5 * (previousPressure[cell] + candidatePressure[cell]);
    }
    Evaluation evaluation = model.evaluate(copyMatrixArray(midpointState), midpointPressure.clone(),
        copyMatrixArray(candidateState), candidatePressure.clone(), startTime + timeWeight * timeStep, outletPressure,
        outletPressureFixed);
    if (evaluation == null) {
      throw new IllegalArgumentException("Model evaluation cannot be null");
    }
    evaluation.validate(cellCount);

    double[] residual = new double[cellCount * BLOCK_SIZE];
    for (int cell = 0; cell < cellCount; cell++) {
      int offset = cell * BLOCK_SIZE;
      for (int variable = 0; variable < CONSERVATIVE_VARIABLE_COUNT; variable++) {
        double scale = Math.max(MINIMUM_SCALE, Math.abs(previousState[cell][variable]));
        residual[offset + variable] = (candidateState[cell][variable] - previousState[cell][variable]
            - timeStep * evaluation.conservativeRates[cell][variable]) / scale;
      }
      double occupiedArea = 0.0;
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        occupiedArea += candidateState[cell][phase] / evaluation.phaseDensities[phase][cell];
      }
      residual[offset + CONSERVATIVE_VARIABLE_COUNT] = (occupiedArea - cellAreas[cell]) / cellAreas[cell];
    }
    return new ResidualEvaluation(residual, midpointState, midpointPressure, evaluation);
  }

  private double[][] approximateJacobian(double[][] previousState, double[] previousPressure, double[][] candidateState,
      double[] candidatePressure, double[] cellAreas, double[] variableScale, double[] incrementOverrides,
      ResidualEvaluation base, double timeStep, double startTime, double outletPressure, boolean outletPressureFixed,
      Model model, double timeWeight) {
    int cellCount = previousState.length;
    int dimension = cellCount * BLOCK_SIZE;
    int colorCount = 2 * cellStencilHalfWidth + 1;
    int activeColorCount = Math.min(colorCount, cellCount);
    double[][] jacobian = new double[dimension][dimension];

    for (int variable = 0; variable < BLOCK_SIZE; variable++) {
      for (int color = 0; color < activeColorCount; color++) {
        double[][] perturbedState = copyMatrixArray(candidateState);
        double[] perturbedPressure = candidatePressure.clone();
        double[] increments = new double[cellCount];
        for (int cell = color; cell < cellCount; cell += colorCount) {
          int column = cell * BLOCK_SIZE + variable;
          double increment = incrementOverrides[column] > 0.0 ? incrementOverrides[column]
              : finiteDifferenceIncrement(base.midpointState[cell], variable, variableScale[column]);
          if (variable < CONSERVATIVE_VARIABLE_COUNT) {
            perturbedState[cell][variable] += increment;
            if (perturbedState[cell][variable] == candidateState[cell][variable]) {
              perturbedState[cell][variable] = Math.nextUp(candidateState[cell][variable]);
            }
            increments[cell] = perturbedState[cell][variable] - candidateState[cell][variable];
          } else {
            perturbedPressure[cell] += increment;
            if (perturbedPressure[cell] == candidatePressure[cell]) {
              perturbedPressure[cell] = Math.nextUp(candidatePressure[cell]);
            }
            increments[cell] = perturbedPressure[cell] - candidatePressure[cell];
          }
        }
        ResidualEvaluation perturbed = evaluateResidual(previousState, previousPressure, perturbedState,
            perturbedPressure, cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
        for (int cell = color; cell < cellCount; cell += colorCount) {
          int column = cell * BLOCK_SIZE + variable;
          int firstRowCell = Math.max(0, cell - cellStencilHalfWidth);
          int lastRowCell = Math.min(cellCount - 1, cell + cellStencilHalfWidth);
          for (int rowCell = firstRowCell; rowCell <= lastRowCell; rowCell++) {
            for (int rowVariable = 0; rowVariable < BLOCK_SIZE; rowVariable++) {
              int row = rowCell * BLOCK_SIZE + rowVariable;
              double difference = residualDifference(previousState, candidateState, perturbedState, cellAreas, base,
                  perturbed, rowCell, rowVariable, timeStep);
              jacobian[row][column] = difference / increments[cell] * variableScale[column];
            }
          }
        }
      }
    }
    return jacobian;
  }

  /**
   * Perturb a present phase relative to its own inertia. Momentum uses a one m/s reference velocity near rest; the
   * nonlinear variable scaling is unchanged. Exactly absent phases retain the original probe scale.
   */
  private double finiteDifferenceIncrement(double[] evaluationState, int variable, double variableScale) {
    double scale = variableScale;
    if (variable < CONSERVATIVE_VARIABLE_COUNT) {
      double mass = evaluationState[variable % PHASE_COUNT];
      if (mass > 0.0) {
        double phaseScale = variable < PHASE_COUNT ? mass : Math.max(mass, Math.abs(evaluationState[variable]));
        scale = Math.min(scale, phaseScale);
      }
    }
    return finiteDifferenceStep * scale;
  }

  /** Difference residual terms before summing, avoiding cancellation against a larger phase inventory. */
  private static double residualDifference(double[][] previousState, double[][] candidateState,
      double[][] perturbedState, double[] cellAreas, ResidualEvaluation base, ResidualEvaluation perturbed, int cell,
      int variable, double timeStep) {
    if (variable < CONSERVATIVE_VARIABLE_COUNT) {
      double scale = Math.max(MINIMUM_SCALE, Math.abs(previousState[cell][variable]));
      double stateDifference = perturbedState[cell][variable] - candidateState[cell][variable];
      double rateDifference = perturbed.modelEvaluation.conservativeRates[cell][variable]
          - base.modelEvaluation.conservativeRates[cell][variable];
      return (stateDifference - timeStep * rateDifference) / scale;
    }
    double occupiedAreaDifference = 0.0;
    for (int phase = 0; phase < PHASE_COUNT; phase++) {
      double density = base.modelEvaluation.phaseDensities[phase][cell];
      double perturbedDensity = perturbed.modelEvaluation.phaseDensities[phase][cell];
      double massDifference = perturbedState[cell][phase] - candidateState[cell][phase];
      occupiedAreaDifference += massDifference / perturbedDensity
          + candidateState[cell][phase] / perturbedDensity * ((density - perturbedDensity) / density);
    }
    return occupiedAreaDifference / cellAreas[cell];
  }

  private double admissibleStepLength(double[][] state, double[] pressure, double[] variableScale,
      double[] normalizedUpdate) {
    double step = 1.0;
    for (int cell = 0; cell < state.length; cell++) {
      int offset = cell * BLOCK_SIZE;
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        double change = variableScale[offset + phase] * normalizedUpdate[offset + phase];
        if (change < 0.0) {
          step = Math.min(step, fractionToBoundary * state[cell][phase] / -change);
        }
      }
      double pressureChange = variableScale[offset + CONSERVATIVE_VARIABLE_COUNT]
          * normalizedUpdate[offset + CONSERVATIVE_VARIABLE_COUNT];
      if (pressureChange < 0.0) {
        step = Math.min(step, fractionToBoundary * (pressure[cell] - minimumPressure) / -pressureChange);
      }
    }
    return Math.max(0.0, step);
  }

  private static void applyUpdate(double[][] state, double[] pressure, double[] variableScale,
      double[] normalizedUpdate, double stepLength) {
    for (int cell = 0; cell < state.length; cell++) {
      int offset = cell * BLOCK_SIZE;
      for (int variable = 0; variable < CONSERVATIVE_VARIABLE_COUNT; variable++) {
        state[cell][variable] += stepLength * variableScale[offset + variable] * normalizedUpdate[offset + variable];
      }
      pressure[cell] += stepLength * variableScale[offset + CONSERVATIVE_VARIABLE_COUNT]
          * normalizedUpdate[offset + CONSERVATIVE_VARIABLE_COUNT];
    }
  }

  private static double[] createVariableScale(double[][] state, double[] pressure) {
    double[] scale = new double[state.length * BLOCK_SIZE];
    for (int cell = 0; cell < state.length; cell++) {
      int offset = cell * BLOCK_SIZE;
      for (int variable = 0; variable < CONSERVATIVE_VARIABLE_COUNT; variable++) {
        scale[offset + variable] = Math.max(MINIMUM_SCALE, Math.abs(state[cell][variable]));
      }
      scale[offset + CONSERVATIVE_VARIABLE_COUNT] = Math.max(MINIMUM_PRESSURE_SCALE, Math.abs(pressure[cell]));
    }
    return scale;
  }

  private static double[] solveDense(double[][] matrix, double[] rightHandSide) {
    int dimension = rightHandSide.length;
    boolean[] homogeneous = new boolean[dimension];
    int[] forced = new int[dimension];
    int forcedCount = 0;
    for (int row = 0; row < dimension; row++) {
      if (!Double.isFinite(rightHandSide[row])) {
        return solveDenseDirect(matrix, rightHandSide);
      }
      homogeneous[row] = rightHandSide[row] == 0.0;
      if (!homogeneous[row]) {
        forced[forcedCount++] = row;
      }
      for (int column = 0; column < dimension; column++) {
        // Do not hide a nonfinite coefficient in a coupling to an otherwise homogeneous block.
        if (!Double.isFinite(matrix[row][column])) {
          return solveDenseDirect(matrix, rightHandSide);
        }
      }
    }
    if (forcedCount == 0 || forcedCount == dimension) {
      return solveDenseDirect(matrix, rightHandSide);
    }

    // Remove each zero-RHS row that depends on an already forced unknown. Propagating those dependencies finds
    // the maximal closed homogeneous subset using exact zeros, without phase identities or numerical cutoffs.
    for (int next = 0; next < forcedCount; next++) {
      int column = forced[next];
      for (int row = 0; row < dimension; row++) {
        if (homogeneous[row] && matrix[row][column] != 0.0) {
          homogeneous[row] = false;
          forced[forcedCount++] = row;
        }
      }
    }
    if (forcedCount == dimension) {
      return solveDenseDirect(matrix, rightHandSide);
    }

    int[] zeroIndices = new int[dimension - forcedCount];
    int[] activeIndices = new int[forcedCount];
    int zeroCount = 0;
    int activeCount = 0;
    for (int row = 0; row < dimension; row++) {
      if (homogeneous[row]) {
        zeroIndices[zeroCount++] = row;
      } else {
        activeIndices[activeCount++] = row;
      }
    }
    double[] activeRightHandSide = new double[activeCount];
    for (int row = 0; row < activeCount; row++) {
      activeRightHandSide[row] = rightHandSide[activeIndices[row]];
    }
    // A_II x_I = 0 is independent of the remaining equations. Factor it to check nonsingularity before using its
    // exact-zero solution; the active equations then reduce to A_JJ x_J = b_J. Separate pivoting cannot seed a
    // disconnected zero inventory through cancellation against forced rows with large off-block coefficients.
    double[] zeroSolution = solveDenseDirect(squareSubmatrix(matrix, zeroIndices), new double[zeroCount]);
    double[] activeSolution = solveDenseDirect(squareSubmatrix(matrix, activeIndices), activeRightHandSide);
    double[] result = new double[dimension];
    for (int row = 0; row < zeroCount; row++) {
      result[zeroIndices[row]] = zeroSolution[row];
    }
    for (int row = 0; row < activeCount; row++) {
      result[activeIndices[row]] = activeSolution[row];
    }
    return result;
  }

  private static double[][] squareSubmatrix(double[][] matrix, int[] indices) {
    double[][] result = new double[indices.length][indices.length];
    for (int row = 0; row < indices.length; row++) {
      for (int column = 0; column < indices.length; column++) {
        result[row][column] = matrix[indices[row]][indices[column]];
      }
    }
    return result;
  }

  private static double[] solveDenseDirect(double[][] matrix, double[] rightHandSide) {
    int dimension = rightHandSide.length;
    double[][] coefficients = copyMatrixArray(matrix);
    double[] result = rightHandSide.clone();
    for (int pivot = 0; pivot < dimension; pivot++) {
      int pivotRow = pivot;
      double pivotMagnitude = Math.abs(coefficients[pivot][pivot]);
      for (int row = pivot + 1; row < dimension; row++) {
        double magnitude = Math.abs(coefficients[row][pivot]);
        if (magnitude > pivotMagnitude) {
          pivotMagnitude = magnitude;
          pivotRow = row;
        }
      }
      if (!(pivotMagnitude > 1.0e-14) || !Double.isFinite(pivotMagnitude)) {
        throw new IllegalStateException("Unsplit transient Jacobian is singular at pivot " + pivot);
      }
      if (pivotRow != pivot) {
        double[] row = coefficients[pivot];
        coefficients[pivot] = coefficients[pivotRow];
        coefficients[pivotRow] = row;
        double value = result[pivot];
        result[pivot] = result[pivotRow];
        result[pivotRow] = value;
      }
      for (int row = pivot + 1; row < dimension; row++) {
        double factor = coefficients[row][pivot] / coefficients[pivot][pivot];
        if (factor == 0.0) {
          continue;
        }
        coefficients[row][pivot] = 0.0;
        for (int column = pivot + 1; column < dimension; column++) {
          coefficients[row][column] -= factor * coefficients[pivot][column];
        }
        result[row] -= factor * result[pivot];
      }
    }
    for (int row = dimension - 1; row >= 0; row--) {
      for (int column = row + 1; column < dimension; column++) {
        result[row] -= coefficients[row][column] * result[column];
      }
      result[row] /= coefficients[row][row];
      if (!Double.isFinite(result[row])) {
        throw new IllegalStateException("Unsplit transient Jacobian produced a nonfinite update");
      }
    }
    return result;
  }

  private void validateInputs(double[][] state, double[] pressure, double[] areas, double timeStep, double startTime,
      double outletPressure, boolean outletPressureFixed, Model model) {
    if (state == null || pressure == null || areas == null || model == null || state.length == 0
        || state.length != pressure.length || state.length != areas.length) {
      throw new IllegalArgumentException("State, pressure, area and model dimensions must agree");
    }
    if (!(timeStep > 0.0) || !Double.isFinite(timeStep) || !Double.isFinite(startTime)) {
      throw new IllegalArgumentException("Time step must be positive and times finite");
    }
    if (outletPressureFixed && (!(outletPressure > 0.0) || !Double.isFinite(outletPressure))) {
      throw new IllegalArgumentException("A fixed outlet pressure must be positive and finite");
    }
    validateCandidate(state, pressure, state.length);
    for (int cell = 0; cell < state.length; cell++) {
      if (!(areas[cell] > 0.0) || !Double.isFinite(areas[cell])) {
        throw new IllegalArgumentException("Cell areas must be positive and finite");
      }
      if (pressure[cell] < minimumPressure) {
        throw new IllegalArgumentException("Accepted pressure is below the configured minimum");
      }
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        if (state[cell][phase] < 0.0) {
          throw new IllegalArgumentException("Accepted phase masses must be nonnegative");
        }
      }
    }
  }

  private static void validateCandidate(double[][] state, double[] pressure, int cellCount) {
    if (state == null || pressure == null || state.length != cellCount || pressure.length != cellCount) {
      throw new IllegalArgumentException("Candidate dimensions must agree with the accepted state");
    }
    for (int cell = 0; cell < cellCount; cell++) {
      if (state[cell] == null || state[cell].length < BLOCK_SIZE || !Double.isFinite(pressure[cell])) {
        throw new IllegalArgumentException("Each candidate cell requires seven finite state values");
      }
      for (int variable = 0; variable < BLOCK_SIZE; variable++) {
        if (!Double.isFinite(state[cell][variable])) {
          throw new IllegalArgumentException("Candidate state values must be finite");
        }
      }
    }
  }

  private static double maximumAbsolute(double[] values) {
    double maximum = 0.0;
    for (double value : values) {
      maximum = Math.max(maximum, Math.abs(value));
    }
    return maximum;
  }

  /**
   * Describe a rejected Newton line search without changing the nonlinear solve.
   *
   * @param currentResidual scaled residual at the linearization point
   * @param jacobian scaled finite-difference Jacobian
   * @param normalizedUpdate normalized Newton update
   * @param rejectedStepLength length of the last rejected step
   * @param trialResidual scaled residual at the last rejected trial
   * @return current, predicted and actual residual maxima plus the dominant columns of the actual worst row
   */
  static String describeLineSearchFailure(double[] currentResidual, double[][] jacobian, double[] normalizedUpdate,
      double rejectedStepLength, double[] trialResidual) {
    int currentRow = maximumAbsoluteIndex(currentResidual);
    int trialRow = maximumAbsoluteIndex(trialResidual);
    double[] predictedResidual = new double[currentResidual.length];
    for (int row = 0; row < currentResidual.length; row++) {
      predictedResidual[row] = currentResidual[row];
      for (int column = 0; column < normalizedUpdate.length; column++) {
        predictedResidual[row] += rejectedStepLength * jacobian[row][column] * normalizedUpdate[column];
      }
    }
    int predictedRow = maximumAbsoluteIndex(predictedResidual);
    StringBuilder message = new StringBuilder();
    message.append("step=").append(rejectedStepLength);
    appendResidualMaximum(message, ", current", currentResidual, currentRow);
    appendResidualMaximum(message, ", predicted", predictedResidual, predictedRow);
    appendResidualMaximum(message, ", actual", trialResidual, trialRow);
    message.append(", actualWorstPredicted=").append(predictedResidual[trialRow]);
    message.append(", dominantActualRowColumns=[");
    appendDominantRowContributions(message, jacobian[trialRow], normalizedUpdate, rejectedStepLength);
    return message.append(']').toString();
  }

  /**
   * Probe the dominant single Jacobian column against the actual residual operator at the final rejected step.
   *
   * <p>
   * The detached trial uses the original transactional model directly, so this diagnostic-only evaluation does not
   * alter the reported nonlinear model-evaluation count.
   */
  private String probeDominantColumn(double[][] previousState, double[] previousPressure, double[][] state,
      double[] pressure, double[] cellAreas, double timeStep, double startTime, double outletPressure,
      boolean outletPressureFixed, Model model, double timeWeight, ResidualEvaluation current, double[][] jacobian,
      double[] variableScale, double[] normalizedUpdate, double rejectedStepLength, double[] trialResidual) {
    int row = maximumAbsoluteIndex(trialResidual);
    int column = dominantUpdateColumn(jacobian[row], normalizedUpdate, rejectedStepLength);
    if (column < 0) {
      return ", dominantColumnProbe=unavailable";
    }
    int cell = column / BLOCK_SIZE;
    int variable = column % BLOCK_SIZE;
    double currentValue = variable < CONSERVATIVE_VARIABLE_COUNT ? state[cell][variable] : pressure[cell];
    double appliedChange = rejectedStepLength * variableScale[column] * normalizedUpdate[column];
    double finiteDifferenceIncrement = finiteDifferenceIncrement(current.midpointState[cell], variable,
        variableScale[column]);
    double[][] probeState = copyMatrixArray(state);
    double[] probePressure = pressure.clone();
    applySingleUpdate(probeState, probePressure, variableScale, normalizedUpdate, rejectedStepLength, column);
    double[][] finiteDifferenceState = copyMatrixArray(state);
    double[] finiteDifferencePressure = pressure.clone();
    applyPhysicalColumnIncrement(finiteDifferenceState, finiteDifferencePressure, column, finiteDifferenceIncrement);
    try {
      ResidualEvaluation unfrozenBase = evaluateResidual(previousState, previousPressure, state, pressure, cellAreas,
          timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
      ResidualEvaluation unfrozenProbe = evaluateResidual(previousState, previousPressure, probeState, probePressure,
          cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
      double frozenActualChange;
      double singleColumnPredictedChange;
      String derivativeScaleProbe;
      String updateGroupProbe;
      try (Linearization ignored = new Linearization(model, current)) {
        ResidualEvaluation frozenBase = evaluateResidual(previousState, previousPressure, state, pressure, cellAreas,
            timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
        ResidualEvaluation frozenProbe = evaluateResidual(previousState, previousPressure, probeState, probePressure,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
        ResidualEvaluation finiteDifferenceProbe = evaluateResidual(previousState, previousPressure,
            finiteDifferenceState, finiteDifferencePressure, cellAreas, timeStep, startTime, outletPressure,
            outletPressureFixed, model, timeWeight);
        frozenActualChange = frozenProbe.residual[row] - frozenBase.residual[row];
        double singleColumnJacobian = (finiteDifferenceProbe.residual[row] - frozenBase.residual[row])
            / finiteDifferenceIncrement * variableScale[column];
        singleColumnPredictedChange = rejectedStepLength * singleColumnJacobian * normalizedUpdate[column];
        derivativeScaleProbe = probeDerivativeScales(previousState, previousPressure, state, pressure, cellAreas,
            timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight, frozenBase, row, column,
            currentValue, appliedChange, finiteDifferenceIncrement);
        updateGroupProbe = probeUpdateGroups(previousState, previousPressure, state, pressure, cellAreas, timeStep,
            startTime, outletPressure, outletPressureFixed, model, timeWeight, frozenBase, row, jacobian, variableScale,
            normalizedUpdate, rejectedStepLength);
      }
      double predictedChange = rejectedStepLength * jacobian[row][column] * normalizedUpdate[column];
      double releaseShift = unfrozenBase.residual[row] - current.residual[row];
      double unfrozenActualChange = unfrozenProbe.residual[row] - unfrozenBase.residual[row];
      return describeDominantColumnProbe(row, column, predictedChange, singleColumnPredictedChange, releaseShift,
          unfrozenActualChange, frozenActualChange, appliedChange, finiteDifferenceIncrement, Math.ulp(currentValue))
          + derivativeScaleProbe + updateGroupProbe;
    } catch (RuntimeException failure) {
      logger.debug("Dominant-column residual probe was unavailable", failure);
      return ", dominantColumnProbe=unavailable";
    }
  }

  /**
   * Probe one frozen residual column over successively smaller centered increments.
   *
   * @param previousState accepted conservative state at the start of the time step
   * @param previousPressure accepted pressure at the start of the time step
   * @param state current conservative Newton state
   * @param pressure current Newton pressure
   * @param cellAreas cell flow areas in m2
   * @param timeStep physical time step in s
   * @param startTime start time of the physical step in s
   * @param outletPressure prescribed outlet face pressure in Pa
   * @param outletPressureFixed whether the outlet face pressure is prescribed
   * @param model residual model
   * @param timeWeight time-integration weight
   * @param frozenBase residual evaluation with the retained linearization state
   * @param row residual row to probe
   * @param column physical state column to perturb
   * @param currentValue current physical value of the probed column
   * @param appliedChange final rejected physical line-search change
   * @param finiteDifferenceIncrement production finite-difference increment
   * @return compact multi-scale derivative evidence
   */
  private String probeDerivativeScales(double[][] previousState, double[] previousPressure, double[][] state,
      double[] pressure, double[] cellAreas, double timeStep, double startTime, double outletPressure,
      boolean outletPressureFixed, Model model, double timeWeight, ResidualEvaluation frozenBase, int row, int column,
      double currentValue, double appliedChange, double finiteDifferenceIncrement) {
    double[] scaleFactors = {1.0, 1.0e-1, 1.0e-2, 1.0e-3, 1.0e-4, 1.0e-5, 1.0e-6, 1.0e-7};
    double[] increments = new double[scaleFactors.length];
    double[] forwardChanges = new double[scaleFactors.length];
    double[] backwardChanges = new double[scaleFactors.length];
    double[] centeredPredictedChanges = new double[scaleFactors.length];
    int cell = column / BLOCK_SIZE;
    int variable = column % BLOCK_SIZE;
    double minimumIncrement = 32.0 * Math.ulp(currentValue);
    try {
      for (int index = 0; index < scaleFactors.length; index++) {
        double requestedIncrement = finiteDifferenceIncrement * scaleFactors[index];
        double increment = Math.max(requestedIncrement, minimumIncrement);
        double[][] positiveState = copyMatrixArray(state);
        double[] positivePressure = pressure.clone();
        double[][] negativeState = copyMatrixArray(state);
        double[] negativePressure = pressure.clone();
        applyPhysicalColumnIncrement(positiveState, positivePressure, column, increment);
        applyPhysicalColumnIncrement(negativeState, negativePressure, column, -increment);
        double positiveValue = variable < CONSERVATIVE_VARIABLE_COUNT ? positiveState[cell][variable]
            : positivePressure[cell];
        double negativeValue = variable < CONSERVATIVE_VARIABLE_COUNT ? negativeState[cell][variable]
            : negativePressure[cell];
        double span = positiveValue - negativeValue;
        ResidualEvaluation positive = evaluateResidual(previousState, previousPressure, positiveState, positivePressure,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
        ResidualEvaluation negative = evaluateResidual(previousState, previousPressure, negativeState, negativePressure,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
        increments[index] = 0.5 * span;
        forwardChanges[index] = positive.residual[row] - frozenBase.residual[row];
        backwardChanges[index] = negative.residual[row] - frozenBase.residual[row];
        centeredPredictedChanges[index] = span == 0.0 ? Double.NaN
            : (positive.residual[row] - negative.residual[row]) / span * appliedChange;
      }
      return describeDerivativeScaleProbe(scaleFactors, increments, forwardChanges, backwardChanges,
          centeredPredictedChanges);
    } catch (RuntimeException failure) {
      logger.debug("Dominant-column derivative-scale probe was unavailable", failure);
      return ", derivativeScaleProbe=unavailable";
    }
  }

  /**
   * Format centered multi-scale derivative evidence.
   *
   * @param scaleFactors factors relative to the production finite-difference increment
   * @param increments realized centered half-spans in physical units
   * @param forwardChanges positive-increment residual changes
   * @param backwardChanges negative-increment residual changes
   * @param centeredPredictedChanges centered derivative predictions at the rejected applied change
   * @return compact scale-probe description
   */
  static String describeDerivativeScaleProbe(double[] scaleFactors, double[] increments, double[] forwardChanges,
      double[] backwardChanges, double[] centeredPredictedChanges) {
    int count = Math.min(scaleFactors.length, increments.length);
    count = Math.min(count, forwardChanges.length);
    count = Math.min(count, backwardChanges.length);
    count = Math.min(count, centeredPredictedChanges.length);
    StringBuilder message = new StringBuilder(", derivativeScaleProbe=[");
    for (int index = 0; index < count; index++) {
      if (index > 0) {
        message.append("; ");
      }
      message.append("factor=").append(scaleFactors[index]).append(", increment=").append(increments[index])
          .append(", forwardChange=").append(forwardChanges[index]).append(", backwardChange=")
          .append(backwardChanges[index]).append(", centeredPredictedChange=").append(centeredPredictedChanges[index]);
    }
    return message.append(']').toString();
  }

  /**
   * Select a smaller momentum-column increment only after two centered scales agree and each is locally symmetric.
   *
   * <p>
   * This fallback is evaluated only after an exhausted Newton line search on the pressure-coupled robust route. It
   * leaves normally converging steps and the public {@link #solve} contract on the established colored
   * forward-difference path, and it refuses a scale indistinguishable from residual round-off.
   * </p>
   *
   * @param previousState accepted conservative state
   * @param previousPressure accepted pressure in Pa
   * @param state current Newton state
   * @param pressure current Newton pressure in Pa
   * @param cellAreas cell areas in m2
   * @param timeStep physical time step in s
   * @param startTime physical step start in s
   * @param outletPressure outlet-face pressure in Pa
   * @param outletPressureFixed whether outlet pressure is prescribed
   * @param model counted transactional model
   * @param timeWeight temporal evaluation weight
   * @param current current residual and frozen state
   * @param row residual row used for consistency screening
   * @param column candidate momentum column
   * @param variableScale normalized variable scales
   * @return selected physical increment, or NaN when consistency is not established
   */
  private double selectAdaptiveMomentumIncrement(double[][] previousState, double[] previousPressure, double[][] state,
      double[] pressure, double[] cellAreas, double timeStep, double startTime, double outletPressure,
      boolean outletPressureFixed, CountingModel model, double timeWeight, ResidualEvaluation current, int row,
      int column, double[] variableScale) {
    if (column < 0) {
      return Double.NaN;
    }
    int cell = column / BLOCK_SIZE;
    int variable = column % BLOCK_SIZE;
    if (variable < PHASE_COUNT || variable >= CONSERVATIVE_VARIABLE_COUNT) {
      return Double.NaN;
    }
    double baseIncrement = finiteDifferenceIncrement(current.midpointState[cell], variable, variableScale[column]);
    double currentValue = state[cell][variable];
    double minimumIncrement = 32.0 * Math.ulp(currentValue);
    double[] factors = {1.0, 1.0e-1, 1.0e-2, 1.0e-3, 1.0e-4, 1.0e-5, 1.0e-6};
    double[] increments = new double[factors.length];
    double[] forwardChanges = new double[factors.length];
    double[] backwardChanges = new double[factors.length];
    try (Linearization ignored = new Linearization(model, current)) {
      ResidualEvaluation frozenBase = evaluateResidual(previousState, previousPressure, state, pressure, cellAreas,
          timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
      for (int index = 0; index < factors.length; index++) {
        double increment = Math.max(baseIncrement * factors[index], minimumIncrement);
        double[][] positiveState = copyMatrixArray(state);
        double[] positivePressure = pressure.clone();
        double[][] negativeState = copyMatrixArray(state);
        double[] negativePressure = pressure.clone();
        applyPhysicalColumnIncrement(positiveState, positivePressure, column, increment);
        applyPhysicalColumnIncrement(negativeState, negativePressure, column, -increment);
        double positiveValue = positiveState[cell][variable];
        double negativeValue = negativeState[cell][variable];
        increments[index] = 0.5 * (positiveValue - negativeValue);
        ResidualEvaluation positive = evaluateResidual(previousState, previousPressure, positiveState, positivePressure,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
        ResidualEvaluation negative = evaluateResidual(previousState, previousPressure, negativeState, negativePressure,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
        forwardChanges[index] = positive.residual[row] - frozenBase.residual[row];
        backwardChanges[index] = negative.residual[row] - frozenBase.residual[row];
      }
      return selectConsistentDerivativeIncrement(frozenBase.residual[row], increments, forwardChanges,
          backwardChanges);
    } catch (RuntimeException failure) {
      logger.debug("Adaptive momentum derivative selection was unavailable", failure);
      return Double.NaN;
    }
  }

  /**
   * Select the larger of two successive locally symmetric increments with agreeing centered derivatives.
   *
   * @param baseResidual frozen residual before either perturbation
   * @param increments realized centered half-spans
   * @param forwardChanges residual changes at positive increments
   * @param backwardChanges residual changes at negative increments
   * @return selected increment, or NaN when no two successive scales establish consistency
   */
  static double selectConsistentDerivativeIncrement(double baseResidual, double[] increments, double[] forwardChanges,
      double[] backwardChanges) {
    int count = Math.min(increments.length, forwardChanges.length);
    count = Math.min(count, backwardChanges.length);
    double residualNoise = 256.0 * Math.ulp(baseResidual);
    double previousIncrement = Double.NaN;
    double previousDerivative = Double.NaN;
    for (int index = 0; index < count; index++) {
      double increment = increments[index];
      double forward = forwardChanges[index];
      double backward = backwardChanges[index];
      double amplitude = Math.max(Math.abs(forward), Math.abs(backward));
      if (!(increment > 0.0) || !Double.isFinite(increment) || !(amplitude > residualNoise)) {
        previousIncrement = Double.NaN;
        previousDerivative = Double.NaN;
        continue;
      }
      double symmetryDefect = Math.abs(forward + backward) / amplitude;
      double derivative = (forward - backward) / (2.0 * increment);
      if (!(symmetryDefect <= 5.0e-2) || !Double.isFinite(derivative)) {
        previousIncrement = Double.NaN;
        previousDerivative = Double.NaN;
        continue;
      }
      if (Double.isFinite(previousDerivative)) {
        double derivativeScale = Math.max(Math.abs(previousDerivative), Math.abs(derivative));
        if (derivativeScale > 0.0
            && Math.abs(derivative - previousDerivative) <= 1.0e-1 * derivativeScale) {
          return previousIncrement;
        }
      }
      previousIncrement = increment;
      previousDerivative = derivative;
    }
    return Double.NaN;
  }

  /**
   * Try a bounded Levenberg step only after the ordinary admissible Newton line search has been exhausted.
   *
   * <p>
   * The scaled Jacobian already uses normalized unknowns. Damping therefore acts in the normalized variable metric.
   * Acceptance requires reduction of both the squared residual and its infinity norm against the original nonlinear
   * equations; predicted reduction alone is never sufficient.
   * </p>
   *
   * @param previousState accepted conservative state
   * @param previousPressure accepted pressure in Pa
   * @param state current Newton state
   * @param pressure current pressure in Pa
   * @param cellAreas cell areas in m2
   * @param timeStep physical time step in s
   * @param startTime physical step start in s
   * @param outletPressure outlet-face pressure in Pa
   * @param outletPressureFixed whether outlet pressure is prescribed
   * @param model counted transactional model
   * @param timeWeight temporal evaluation weight
   * @param current current nonlinear residual
   * @param jacobian scaled Jacobian, including any qualified column retry
   * @param variableScale normalized variable scales
   * @return accepted regularized trial, or null when all bounded damping levels fail
   */
  private GlobalizedTrial tryRegularizedStep(double[][] previousState, double[] previousPressure, double[][] state,
      double[] pressure, double[] cellAreas, double timeStep, double startTime, double outletPressure,
      boolean outletPressureFixed, CountingModel model, double timeWeight, ResidualEvaluation current,
      double[][] jacobian, double[] variableScale) {
    double currentSquaredNorm = sumOfSquares(current.residual);
    double currentMaximumNorm = maximumAbsolute(current.residual);
    double damping = 1.0e-6;
    for (int attempt = 0; attempt < 8; attempt++) {
      double[] update;
      try {
        update = regularizedLeastSquaresStep(jacobian, current.residual, damping);
      } catch (IllegalStateException invalidStep) {
        damping *= 100.0;
        continue;
      }
      double stepLength = Math.min(1.0, admissibleStepLength(state, pressure, variableScale, update));
      if (!(stepLength > 0.0)) {
        damping *= 100.0;
        continue;
      }
      double[] predictedResidual = current.residual.clone();
      for (int row = 0; row < jacobian.length; row++) {
        double predictedChange = 0.0;
        for (int column = 0; column < update.length; column++) {
          predictedChange += jacobian[row][column] * update[column];
        }
        predictedResidual[row] += stepLength * predictedChange;
      }
      double predictedReduction = currentSquaredNorm - sumOfSquares(predictedResidual);
      if (!(predictedReduction > 0.0) || !Double.isFinite(predictedReduction)) {
        damping *= 100.0;
        continue;
      }

      double[][] trialState = copyMatrixArray(state);
      double[] trialPressure = pressure.clone();
      applyUpdate(trialState, trialPressure, variableScale, update, stepLength);
      ResidualEvaluation trial = evaluateResidual(previousState, previousPressure, trialState, trialPressure,
          cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
      double actualReduction = currentSquaredNorm - sumOfSquares(trial.residual);
      double reductionRatio = actualReduction / predictedReduction;
      if (actualReduction > 0.0 && Double.isFinite(reductionRatio) && reductionRatio >= 1.0e-4
          && maximumAbsolute(trial.residual) < currentMaximumNorm) {
        return new GlobalizedTrial(trialState, trialPressure, trial, stepLength, damping, reductionRatio);
      }
      damping *= 100.0;
    }
    return null;
  }

  /**
   * Solve a diagonally scaled Levenberg normal equation in normalized variables.
   *
   * @param jacobian scaled residual Jacobian
   * @param residual current scaled residual
   * @param damping nonnegative dimensionless damping
   * @return normalized regularized update
   */
  static double[] regularizedLeastSquaresStep(double[][] jacobian, double[] residual, double damping) {
    if (jacobian.length != residual.length || !(damping >= 0.0) || !Double.isFinite(damping)) {
      throw new IllegalArgumentException("Regularized solve requires a square Jacobian and finite nonnegative damping");
    }
    int dimension = residual.length;
    double[][] normal = new double[dimension][dimension];
    double[] rightHandSide = new double[dimension];
    for (int row = 0; row < dimension; row++) {
      if (jacobian[row].length != dimension) {
        throw new IllegalArgumentException("Regularized solve requires a square Jacobian");
      }
      for (int column = 0; column < dimension; column++) {
        rightHandSide[column] -= jacobian[row][column] * residual[row];
        for (int other = column; other < dimension; other++) {
          normal[column][other] += jacobian[row][column] * jacobian[row][other];
        }
      }
    }
    for (int row = 0; row < dimension; row++) {
      for (int column = row + 1; column < dimension; column++) {
        normal[column][row] = normal[row][column];
      }
      normal[row][row] += damping * Math.max(1.0, normal[row][row]);
    }
    return solveDenseDirect(normal, rightHandSide);
  }

  /**
   * Sum finite squared residuals.
   *
   * @param values residual values
   * @return sum of squares, or positive infinity when any term is nonfinite
   */
  private static double sumOfSquares(double[] values) {
    double sum = 0.0;
    for (double value : values) {
      if (!Double.isFinite(value)) {
        return Double.POSITIVE_INFINITY;
      }
      sum += value * value;
    }
    return sum;
  }

  /**
   * Probe the complete rejected update by block-variable group under the retained linearization.
   *
   * <p>
   * Each gas/oil/water mass, phase-momentum and pressure group is evaluated alone and with that group removed from the
   * complete update. Comparing its isolated effect with its marginal effect in the complete update exposes cross-group
   * nonlinear interaction without changing the nonlinear solve or its reported evaluation count.
   * </p>
   */
  private String probeUpdateGroups(double[][] previousState, double[] previousPressure, double[][] state,
      double[] pressure, double[] cellAreas, double timeStep, double startTime, double outletPressure,
      boolean outletPressureFixed, Model model, double timeWeight, ResidualEvaluation frozenBase, int row,
      double[][] jacobian, double[] variableScale, double[] normalizedUpdate, double rejectedStepLength) {
    double[] predictedChanges = new double[BLOCK_SIZE];
    double[] isolatedActualChanges = new double[BLOCK_SIZE];
    double[] marginalActualChanges = new double[BLOCK_SIZE];
    double[] interactionChanges = new double[BLOCK_SIZE];
    try {
      double[][] fullState = copyMatrixArray(state);
      double[] fullPressure = pressure.clone();
      applyUpdate(fullState, fullPressure, variableScale, normalizedUpdate, rejectedStepLength);
      ResidualEvaluation full = evaluateResidual(previousState, previousPressure, fullState, fullPressure, cellAreas,
          timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);
      double fullActualChange = full.residual[row] - frozenBase.residual[row];
      double fullPredictedChange = 0.0;
      double isolatedSum = 0.0;
      for (int variable = 0; variable < BLOCK_SIZE; variable++) {
        double[][] isolatedState = copyMatrixArray(state);
        double[] isolatedPressure = pressure.clone();
        applySelectedUpdate(isolatedState, isolatedPressure, variableScale, normalizedUpdate, rejectedStepLength,
            variable, true);
        ResidualEvaluation isolated = evaluateResidual(previousState, previousPressure, isolatedState, isolatedPressure,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);

        double[][] withoutState = copyMatrixArray(state);
        double[] withoutPressure = pressure.clone();
        applySelectedUpdate(withoutState, withoutPressure, variableScale, normalizedUpdate, rejectedStepLength,
            variable, false);
        ResidualEvaluation without = evaluateResidual(previousState, previousPressure, withoutState, withoutPressure,
            cellAreas, timeStep, startTime, outletPressure, outletPressureFixed, model, timeWeight);

        for (int column = variable; column < normalizedUpdate.length; column += BLOCK_SIZE) {
          predictedChanges[variable] += rejectedStepLength * jacobian[row][column] * normalizedUpdate[column];
        }
        fullPredictedChange += predictedChanges[variable];
        isolatedActualChanges[variable] = isolated.residual[row] - frozenBase.residual[row];
        isolatedSum += isolatedActualChanges[variable];
        double withoutActualChange = without.residual[row] - frozenBase.residual[row];
        marginalActualChanges[variable] = fullActualChange - withoutActualChange;
        interactionChanges[variable] = marginalActualChanges[variable] - isolatedActualChanges[variable];
      }
      return describeUpdateGroupProbe(row, fullPredictedChange, fullActualChange, fullActualChange - isolatedSum,
          predictedChanges, isolatedActualChanges, marginalActualChanges, interactionChanges);
    } catch (RuntimeException failure) {
      logger.debug("Rejected-update group probe was unavailable", failure);
      return ", updateGroupProbe=unavailable";
    }
  }

  /**
   * Apply either one block-variable group or every group except it to a detached state.
   */
  private static void applySelectedUpdate(double[][] state, double[] pressure, double[] variableScale,
      double[] normalizedUpdate, double stepLength, int selectedVariable, boolean selectedOnly) {
    for (int cell = 0; cell < state.length; cell++) {
      int offset = cell * BLOCK_SIZE;
      for (int variable = 0; variable < BLOCK_SIZE; variable++) {
        if ((variable == selectedVariable) != selectedOnly) {
          continue;
        }
        double change = stepLength * variableScale[offset + variable] * normalizedUpdate[offset + variable];
        if (variable < CONSERVATIVE_VARIABLE_COUNT) {
          state[cell][variable] += change;
        } else {
          pressure[cell] += change;
        }
      }
    }
  }

  /**
   * Format rejected-update group interaction evidence.
   *
   * @param row residual row being probed
   * @param fullPredictedChange complete linearized residual change
   * @param fullActualChange complete frozen residual change
   * @param totalCrossInteraction complete change minus the sum of isolated group changes
   * @param predictedChanges linearized changes by block-variable group
   * @param isolatedActualChanges frozen changes when each group is applied alone
   * @param marginalActualChanges frozen marginal changes when each group is removed from the complete update
   * @param interactionChanges marginal minus isolated changes for each group
   * @return compact group-interaction description
   */
  static String describeUpdateGroupProbe(int row, double fullPredictedChange, double fullActualChange,
      double totalCrossInteraction, double[] predictedChanges, double[] isolatedActualChanges,
      double[] marginalActualChanges, double[] interactionChanges) {
    int count = Math.min(BLOCK_SIZE, predictedChanges.length);
    count = Math.min(count, isolatedActualChanges.length);
    count = Math.min(count, marginalActualChanges.length);
    count = Math.min(count, interactionChanges.length);
    StringBuilder message = new StringBuilder(", updateGroupProbe=[row=");
    appendRowIdentity(message, row);
    message.append(", fullPredictedChange=").append(fullPredictedChange).append(", fullActualChange=")
        .append(fullActualChange).append(", totalCrossInteraction=").append(totalCrossInteraction);
    for (int variable = 0; variable < count; variable++) {
      message.append("; group=").append(variableName(variable)).append(", predictedChange=")
          .append(predictedChanges[variable]).append(", isolatedActualChange=").append(isolatedActualChanges[variable])
          .append(", marginalActualChange=").append(marginalActualChanges[variable]).append(", interactionChange=")
          .append(interactionChanges[variable]);
    }
    return message.append(']').toString();
  }

  /**
   * Select the nonzero Jacobian-update product with the largest absolute contribution.
   *
   * @param jacobianRow selected scaled Jacobian row
   * @param normalizedUpdate normalized Newton update
   * @param stepLength rejected step length
   * @return dominant flattened column, or -1 when every finite contribution is zero
   */
  static int dominantUpdateColumn(double[] jacobianRow, double[] normalizedUpdate, double stepLength) {
    int dominant = -1;
    double dominantMagnitude = 0.0;
    for (int column = 0; column < jacobianRow.length; column++) {
      double contribution = stepLength * jacobianRow[column] * normalizedUpdate[column];
      double magnitude = Math.abs(contribution);
      if (Double.isFinite(magnitude) && magnitude > dominantMagnitude) {
        dominant = column;
        dominantMagnitude = magnitude;
      }
    }
    return dominant;
  }

  /**
   * Describe one transactional residual probe without changing the nonlinear solve.
   *
   * @param row probed residual row
   * @param column isolated update column
   * @param predictedChange colored scaled-Jacobian prediction for that column
   * @param singleColumnPredictedChange uncolored prediction using the same finite-difference increment
   * @param releaseShift unfrozen base residual minus the retained frozen base residual
   * @param unfrozenActualChange unfrozen one-column residual change
   * @param frozenActualChange frozen one-column residual change
   * @param appliedChange physical isolated update applied at the rejected line-search step
   * @param finiteDifferenceIncrement physical increment used to form the Jacobian column
   * @param currentUlp ULP of the current physical column value
   * @return compact probe description
   */
  static String describeDominantColumnProbe(int row, int column, double predictedChange,
      double singleColumnPredictedChange, double releaseShift, double unfrozenActualChange, double frozenActualChange,
      double appliedChange, double finiteDifferenceIncrement, double currentUlp) {
    StringBuilder message = new StringBuilder(", dominantColumnProbe=[row=");
    appendRowIdentity(message, row);
    message.append(", column=").append(column).append(", ");
    appendRowIdentity(message, column);
    message.append(", predictedChange=").append(predictedChange).append(", singleColumnPredictedChange=")
        .append(singleColumnPredictedChange).append(", releaseShift=").append(releaseShift)
        .append(", unfrozenActualChange=").append(unfrozenActualChange).append(", frozenActualChange=")
        .append(frozenActualChange).append(", appliedChange=").append(appliedChange)
        .append(", finiteDifferenceIncrement=").append(finiteDifferenceIncrement).append(", currentUlp=")
        .append(currentUlp);
    return message.append(']').toString();
  }

  /**
   * Apply one physical increment to a detached cell/pressure state.
   */
  private static void applyPhysicalColumnIncrement(double[][] state, double[] pressure, int column, double increment) {
    int cell = column / BLOCK_SIZE;
    int variable = column % BLOCK_SIZE;
    if (variable < CONSERVATIVE_VARIABLE_COUNT) {
      state[cell][variable] += increment;
    } else {
      pressure[cell] += increment;
    }
  }

  /**
   * Apply one flattened normalized update to a detached cell/pressure state.
   */
  private static void applySingleUpdate(double[][] state, double[] pressure, double[] variableScale,
      double[] normalizedUpdate, double stepLength, int column) {
    int cell = column / BLOCK_SIZE;
    int variable = column % BLOCK_SIZE;
    double change = stepLength * variableScale[column] * normalizedUpdate[column];
    if (variable < CONSERVATIVE_VARIABLE_COUNT) {
      state[cell][variable] += change;
    } else {
      pressure[cell] += change;
    }
  }

  /**
   * Describe the pressure trajectory retained around a rejected line-search row.
   *
   * @param timeAcceptedPressure accepted time-level pressure in Pa
   * @param currentNewtonPressure pressure at the current Newton linearization in Pa
   * @param rejectedTrialPressure pressure at the final rejected line-search trial in Pa
   * @param variableScale nonlinear variable scales
   * @param normalizedUpdate normalized Newton update
   * @param rejectedStepLength length of the final rejected line-search step
   * @param worstResidualRow flattened row with the largest final trial residual
   * @return pressure trajectory for the worst cell and its immediate neighbors
   */
  static String describePressureIteration(double[] timeAcceptedPressure, double[] currentNewtonPressure,
      double[] rejectedTrialPressure, double[] variableScale, double[] normalizedUpdate, double rejectedStepLength,
      int worstResidualRow) {
    int cellCount = currentNewtonPressure.length;
    if (timeAcceptedPressure.length != cellCount || rejectedTrialPressure.length != cellCount
        || variableScale.length != cellCount * BLOCK_SIZE || normalizedUpdate.length != cellCount * BLOCK_SIZE
        || worstResidualRow < 0 || worstResidualRow >= cellCount * BLOCK_SIZE) {
      throw new IllegalArgumentException("Pressure-iteration diagnostic inputs must share the solver shape");
    }
    int worstCell = worstResidualRow / BLOCK_SIZE;
    StringBuilder message = new StringBuilder(", pressureIterates=[");
    for (int cell = Math.max(0, worstCell - 1); cell <= Math.min(cellCount - 1, worstCell + 1); cell++) {
      if (cell > Math.max(0, worstCell - 1)) {
        message.append("; ");
      }
      int pressureIndex = cell * BLOCK_SIZE + CONSERVATIVE_VARIABLE_COUNT;
      double fullNewtonDelta = variableScale[pressureIndex] * normalizedUpdate[pressureIndex];
      message.append("cell=").append(cell).append(", timeAcceptedPressure=").append(timeAcceptedPressure[cell])
          .append(", currentNewtonPressure=").append(currentNewtonPressure[cell]).append(", accumulatedNewtonDelta=")
          .append(currentNewtonPressure[cell] - timeAcceptedPressure[cell]).append(", rejectedTrialPressure=")
          .append(rejectedTrialPressure[cell]).append(", rejectedTrialDelta=")
          .append(rejectedTrialPressure[cell] - currentNewtonPressure[cell]).append(", fullNewtonPressureDelta=")
          .append(fullNewtonDelta).append(", appliedNewtonPressureDelta=").append(rejectedStepLength * fullNewtonDelta);
    }
    return message.append(']').toString();
  }

  /**
   * Append one residual maximum and its cell-variable identity.
   *
   * @param message destination
   * @param label residual-set label
   * @param residual residual vector
   * @param row maximum row
   */
  private static void appendResidualMaximum(StringBuilder message, String label, double[] residual, int row) {
    message.append(label).append("Norm=").append(Math.abs(residual[row]));
    message.append(", ").append(label.substring(2)).append("Row=");
    appendRowIdentity(message, row);
    message.append(", ").append(label.substring(2)).append("Value=").append(residual[row]);
  }

  /**
   * Append the six largest absolute Jacobian-update products for one row.
   *
   * @param message destination
   * @param jacobianRow selected Jacobian row
   * @param normalizedUpdate normalized Newton update
   * @param stepLength rejected step length
   */
  private static void appendDominantRowContributions(StringBuilder message, double[] jacobianRow,
      double[] normalizedUpdate, double stepLength) {
    int retained = Math.min(6, jacobianRow.length);
    int[] columns = new int[retained];
    double[] contributions = new double[retained];
    for (int rank = 0; rank < retained; rank++) {
      columns[rank] = -1;
    }
    for (int column = 0; column < jacobianRow.length; column++) {
      double contribution = stepLength * jacobianRow[column] * normalizedUpdate[column];
      double magnitude = Math.abs(contribution);
      for (int rank = 0; rank < retained; rank++) {
        if (columns[rank] < 0 || magnitude > Math.abs(contributions[rank])) {
          for (int shifted = retained - 1; shifted > rank; shifted--) {
            columns[shifted] = columns[shifted - 1];
            contributions[shifted] = contributions[shifted - 1];
          }
          columns[rank] = column;
          contributions[rank] = contribution;
          break;
        }
      }
    }
    boolean first = true;
    for (int rank = 0; rank < retained; rank++) {
      if (columns[rank] < 0 || contributions[rank] == 0.0) {
        continue;
      }
      if (!first) {
        message.append("; ");
      }
      first = false;
      message.append("column=").append(columns[rank]).append(", ");
      appendRowIdentity(message, columns[rank]);
      message.append(", contribution=").append(contributions[rank]);
    }
  }

  /**
   * Append a flattened cell-variable identity.
   *
   * @param message destination
   * @param index flattened row or column index
   */
  private static void appendRowIdentity(StringBuilder message, int index) {
    message.append("cell=").append(index / BLOCK_SIZE);
    message.append(", variable=").append(variableName(index % BLOCK_SIZE));
  }

  /**
   * Return the stable diagnostic name for one block variable.
   *
   * @param variable block-local variable index
   * @return phase inventory, phase momentum or pressure name
   */
  private static String variableName(int variable) {
    switch (variable) {
    case 0:
      return "gasMass";
    case 1:
      return "oilMass";
    case 2:
      return "waterMass";
    case 3:
      return "gasMomentum";
    case 4:
      return "oilMomentum";
    case 5:
      return "waterMomentum";
    case 6:
      return "pressure";
    default:
      return "unknown";
    }
  }

  /** Return the first flattened residual index attaining the maximum absolute value. */
  private static int maximumAbsoluteIndex(double[] values) {
    int index = -1;
    double maximum = -1.0;
    for (int candidate = 0; candidate < values.length; candidate++) {
      double magnitude = Math.abs(values[candidate]);
      if (magnitude > maximum) {
        maximum = magnitude;
        index = candidate;
      }
    }
    return index;
  }

  /**
   * Select the time level for the complete conservative operator. This does not change nonlinear tolerances or the
   * physical model. A solve captures its selection at entry; changing this option does not alter an existing result.
   *
   * @param timeIntegrationMethod nonnull method, default {@link TimeIntegrationMethod#IMPLICIT_MIDPOINT}
   */
  public void setTimeIntegrationMethod(TimeIntegrationMethod timeIntegrationMethod) {
    if (timeIntegrationMethod == null) {
      throw new IllegalArgumentException("Time integration method cannot be null");
    }
    this.timeIntegrationMethod = timeIntegrationMethod;
  }

  /** @return configured temporal method, with midpoint retained for solvers serialized before this option */
  public TimeIntegrationMethod getTimeIntegrationMethod() {
    return timeIntegrationMethod == null ? TimeIntegrationMethod.IMPLICIT_MIDPOINT : timeIntegrationMethod;
  }

  /** @param maximumIterations positive nonlinear iteration budget */
  public void setMaximumIterations(int maximumIterations) {
    if (maximumIterations <= 0) {
      throw new IllegalArgumentException("Maximum iterations must be positive");
    }
    this.maximumIterations = maximumIterations;
  }

  /** @return nonlinear iteration budget */
  public int getMaximumIterations() {
    return maximumIterations;
  }

  /**
   * Set the maximum active-set refresh attempts at the initial iterate and after each accepted Newton update. A final
   * attempt returning false is required to establish stability; every attempt returning true causes a fresh residual,
   * including the last permitted attempt.
   *
   * @param maximumActiveSetUpdates positive refresh-attempt budget, default 20
   */
  public void setMaximumActiveSetUpdates(int maximumActiveSetUpdates) {
    if (maximumActiveSetUpdates <= 0) {
      throw new IllegalArgumentException("Maximum active-set updates must be positive");
    }
    this.maximumActiveSetUpdates = maximumActiveSetUpdates;
  }

  /** @return active-set refresh-attempt budget per iterate */
  public int getMaximumActiveSetUpdates() {
    // A solver serialized before this setting was introduced has a zero field.
    return maximumActiveSetUpdates == 0 ? DEFAULT_MAXIMUM_ACTIVE_SET_UPDATES : maximumActiveSetUpdates;
  }

  /** @param relativeTolerance positive finite scaled-residual tolerance */
  public void setRelativeTolerance(double relativeTolerance) {
    if (!(relativeTolerance > 0.0) || !Double.isFinite(relativeTolerance)) {
      throw new IllegalArgumentException("Relative tolerance must be positive and finite");
    }
    this.relativeTolerance = relativeTolerance;
  }

  /** @return scaled-residual tolerance */
  public double getRelativeTolerance() {
    return relativeTolerance;
  }

  /** @param minimumPressure positive finite lower pressure bound in Pa */
  public void setMinimumPressure(double minimumPressure) {
    if (!(minimumPressure > 0.0) || !Double.isFinite(minimumPressure)) {
      throw new IllegalArgumentException("Minimum pressure must be positive and finite");
    }
    this.minimumPressure = minimumPressure;
  }

  /** @return lower pressure bound in Pa */
  public double getMinimumPressure() {
    return minimumPressure;
  }

  /**
   * @param cellStencilHalfWidth maximum number of neighboring cells affected on either side
   */
  public void setCellStencilHalfWidth(int cellStencilHalfWidth) {
    if (cellStencilHalfWidth < 0) {
      throw new IllegalArgumentException("Cell stencil half-width cannot be negative");
    }
    this.cellStencilHalfWidth = cellStencilHalfWidth;
  }

  /** @return configured cell stencil half-width */
  public int getCellStencilHalfWidth() {
    return cellStencilHalfWidth;
  }

  /**
   * Select the experimental augmented signed-face complementarity path. The default remains the legacy cell-only
   * kernel. Enabling this option requires the model evaluation to provide every internal directional phase face and
   * physical cell length.
   *
   * @param enabled true to solve directional mass, advective momentum and donor multipliers with the cell state
   */
  public void setDirectionalComplementarityEnabled(boolean enabled) {
    directionalComplementarityEnabled = enabled;
  }

  /** @return true when the augmented signed-face complementarity path is selected */
  public boolean isDirectionalComplementarityEnabled() {
    return directionalComplementarityEnabled;
  }
}
