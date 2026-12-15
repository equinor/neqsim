package neqsim.process.equipment.pipeline.twophasepipe.numerics;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import static neqsim.util.util.ArrayUtils.copyMatrixArray;

import java.io.Serializable;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidConservationEquations;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidConservationEquations.TransactionalEvaluation;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidSection;
import neqsim.process.equipment.pipeline.twophasepipe.closure.SlugForceBalance;

/**
 * Transactional bridge between {@link UnsplitTransientSolver} and the two-fluid finite-volume operator.
 *
 * <p>
 * Every residual probe starts from cloned accepted section templates. Trial pressure-dependent densities are installed
 * before conservative variables are recovered, and the closure densities are evaluated at the end-state pressure used
 * by the solver's volume equation. A prescribed outlet pressure is applied at the external boundary face only.
 * </p>
 *
 * <p>
 * This adapter is intentionally not selected by {@code TwoFluidPipe.runTransient}. It establishes the evaluator
 * contract needed for subsequent pipe integration and severe-slugging qualification without changing a production
 * default.
 * </p>
 *
 * <p>
 * When transient pressure interpolation is enabled, the adapter also owns the semismooth hard
 * {@code SLUG}/{@code DISPERSED_BUBBLE} source-ownership active set. That choice is retained through one Newton
 * Jacobian and its line search while the free detector result is still recorded.
 * The choice is refreshed only at the solver's accepted-iterate active-set boundary. Continuous regime weights remain
 * freely evaluated and the zero-interpolation route is unchanged.
 * </p>
 */
public final class TwoFluidUnsplitModelAdapter implements UnsplitTransientSolver.Model, Serializable {
  private static final long serialVersionUID = 1L;
  private static final int PHASE_COUNT = 3;
  private static final int STATE_SIZE = 7;

  /** Pressure-dependent gas, oil, and water density closure. */
  @FunctionalInterface
  public interface PhaseDensityModel extends Serializable {
    /**
     * Evaluate phase densities for one cell.
     *
     * @param cell cell index
     * @param conservativeState seven-column conservative state
     * @param pressure cell pressure in Pa
     * @param time selected coefficient-evaluation time in s, also used at the end-state pressure
     * @return gas, oil, and water densities in kg/m3
     */
    double[] calculate(int cell, double[] conservativeState, double pressure, double time);
  }

  /**
   * Owns nonsmooth choices made by the finite-volume closure while Newton forms and accepts an active set.
   *
   * <p>
   * The controller must not mutate the pipe's accepted sections. Implementations may retain only donor, regime and
   * phase-presence choices derived from the supplied defensive state copies.
   * </p>
   */
  public interface ActiveSetController extends Serializable {
    /**
     * Freeze the choices used by all residual probes in one Jacobian.
     *
     * @param state defensive conservative state at the selected time level
     * @param pressure defensive pressure in Pa at the selected time level, including pressure-dependent donor choices
     */
    default void beginLinearization(double[][] state, double[] pressure) {
    }

    /** Release choices frozen for the completed Jacobian. */
    default void endLinearization() {
    }

    /**
     * Refresh choices after an accepted Newton update.
     *
     * @param state defensive conservative state at the selected time level
     * @param pressure defensive pressure in Pa at the selected time level
     * @return true when a choice changed and the residual must be relinearized
     */
    default boolean update(double[][] state, double[] pressure) {
      return false;
    }
  }

  private static final ActiveSetController SMOOTH_ACTIVE_SET = new ActiveSetController() {
    private static final long serialVersionUID = 1L;
  };

  private final TwoFluidConservationEquations equations;
  private final TwoFluidSection[] acceptedTemplates;
  private final double spatialStep;
  private final PhaseDensityModel densityModel;
  private final ActiveSetController activeSetController;
  private final double pressureInterpolationTimeScale;
  private final boolean conservativeFrictionSplitEnabled;
  private final boolean flowRegimeActiveSetEnabled;
  private FlowRegime[] activeFlowRegimes;
  private boolean[] activeRegimeBlended;
  private FlowRegime[] candidateFlowRegimes;
  private boolean[] candidateRegimeBlended;
  private double frictionTimeStep;
  private double[][][] frictionRelaxation;
  private boolean[] coupledFrictionCells;

  /**
   * Couple passive friction to the backward-Euler transport predictor in uncovered cells. Cells containing both mobile
   * liquids retain the native oil-water slip source update.
   *
   * @param timeStep attempted backward-Euler step in seconds
   */
  synchronized void coupleMeanCellFriction(double timeStep) {
    if (!conservativeFrictionSplitEnabled) {
      return;
    }
    double[][] state = new double[acceptedTemplates.length][];
    boolean[] coupledCells = new boolean[acceptedTemplates.length];
    for (int cell = 0; cell < acceptedTemplates.length; cell++) {
      state[cell] = acceptedTemplates[cell].getStateVector();
      coupledCells[cell] = !(state[cell][1] > 0.0 && state[cell][2] > 0.0)
          && !equations.hasConservativeSlugCoverage(acceptedTemplates[cell]);
    }
    frictionRelaxation = equations.calcConservativeFrictionCellRelaxation(state, acceptedTemplates, timeStep);
    frictionTimeStep = timeStep;
    coupledFrictionCells = coupledCells;
  }

  /** Return (R - I) times the predicted momentum divided by dt for the source ledger. */
  private double[][] frictionRateCorrection(double[][] state, double[][] rates) {
    double[][] correction = new double[state.length][STATE_SIZE];
    for (int cell = 0; cell < state.length; cell++) {
      if (!coupledFrictionCells[cell]) {
        continue;
      }
      double[] previous = acceptedTemplates[cell].getStateVector();
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        if (previous[phase] <= 0.0 || state[cell][phase] <= 0.0) {
          continue;
        }
        for (int drivingPhase = 0; drivingPhase < PHASE_COUNT; drivingPhase++) {
          double coefficient = frictionRelaxation[cell][phase][drivingPhase] - (phase == drivingPhase ? 1.0 : 0.0);
          int momentum = drivingPhase + PHASE_COUNT;
          correction[cell][phase + PHASE_COUNT] += coefficient
              * (previous[momentum] / frictionTimeStep + rates[cell][momentum]);
        }
      }
    }
    return correction;
  }

  /**
   * Create a transactional adapter.
   *
   * @param equations configured finite-volume operator
   * @param acceptedTemplates accepted section state used as the trial template
   * @param spatialStep representative cell size in m
   * @param densityModel pressure-dependent phase density model
   */
  public TwoFluidUnsplitModelAdapter(TwoFluidConservationEquations equations, TwoFluidSection[] acceptedTemplates,
      double spatialStep, PhaseDensityModel densityModel) {
    this(equations, acceptedTemplates, spatialStep, densityModel, SMOOTH_ACTIVE_SET);
  }

  /**
   * Create a transactional adapter with explicit ownership of nonsmooth closure choices.
   *
   * @param equations configured finite-volume operator
   * @param acceptedTemplates accepted section state used as the trial template
   * @param spatialStep representative cell size in m
   * @param densityModel pressure-dependent phase density model
   * @param activeSetController donor, regime and phase-presence active-set owner
   */
  public TwoFluidUnsplitModelAdapter(TwoFluidConservationEquations equations, TwoFluidSection[] acceptedTemplates,
      double spatialStep, PhaseDensityModel densityModel, ActiveSetController activeSetController) {
    this(equations, acceptedTemplates, spatialStep, densityModel, activeSetController, 0.0);
  }

  /**
   * Create an adapter with transient pressure interpolation inside the conservative face fluxes.
   *
   * @param equations configured finite-volume operator
   * @param acceptedTemplates accepted section state used as the trial template
   * @param spatialStep representative cell size in m
   * @param densityModel pressure-dependent phase density model
   * @param pressureInterpolationTimeScale zero to disable, or the temporal end-state weight times the attempted step
   */
  public TwoFluidUnsplitModelAdapter(TwoFluidConservationEquations equations, TwoFluidSection[] acceptedTemplates,
      double spatialStep, PhaseDensityModel densityModel, double pressureInterpolationTimeScale) {
    this(equations, acceptedTemplates, spatialStep, densityModel, SMOOTH_ACTIVE_SET, pressureInterpolationTimeScale);
  }

  /**
   * Create an adapter with pressure interpolation and an optional conservative friction source split.
   *
   * @param equations configured finite-volume operator
   * @param acceptedTemplates accepted section state used as the trial template
   * @param spatialStep representative cell size in m
   * @param densityModel pressure-dependent phase density model
   * @param pressureInterpolationTimeScale zero to disable, or the temporal end-state weight times the attempted step
   * @param conservativeFrictionSplitEnabled true to integrate passive friction after the transport solve
   */
  public TwoFluidUnsplitModelAdapter(TwoFluidConservationEquations equations, TwoFluidSection[] acceptedTemplates,
      double spatialStep, PhaseDensityModel densityModel, double pressureInterpolationTimeScale,
      boolean conservativeFrictionSplitEnabled) {
    this(equations, acceptedTemplates, spatialStep, densityModel, SMOOTH_ACTIVE_SET, pressureInterpolationTimeScale,
        conservativeFrictionSplitEnabled);
  }

  /**
   * Create a transactional adapter with explicit active choices and pressure interpolation.
   *
   * @param equations configured finite-volume operator
   * @param acceptedTemplates accepted section state used as the trial template
   * @param spatialStep representative cell size in m
   * @param densityModel pressure-dependent phase density model
   * @param activeSetController donor, regime and phase-presence active-set owner
   * @param pressureInterpolationTimeScale zero to disable, or the temporal end-state weight times the attempted step
   */
  public TwoFluidUnsplitModelAdapter(TwoFluidConservationEquations equations, TwoFluidSection[] acceptedTemplates,
      double spatialStep, PhaseDensityModel densityModel, ActiveSetController activeSetController,
      double pressureInterpolationTimeScale) {
    this(equations, acceptedTemplates, spatialStep, densityModel, activeSetController, pressureInterpolationTimeScale,
        false);
  }

  /**
   * Create a transactional adapter with a separately integrated conservative friction source. The configured operator
   * is shared with the integrator. Trial evaluations hold its monitor and restore its state.
   *
   * @param equations configured finite-volume operator
   * @param acceptedTemplates accepted section state used as the trial template
   * @param spatialStep representative cell size in m
   * @param densityModel pressure-dependent phase density model
   * @param activeSetController donor, regime and phase-presence active-set owner
   * @param pressureInterpolationTimeScale zero to disable, or the temporal end-state weight times the attempted step
   * @param conservativeFrictionSplitEnabled true to remove friction from the nonlinear transport residual and apply the
   * conservative passive source once after transport convergence
   */
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "The integrator and adapter share the configured operator and synchronize transactional probes on that operator")
  public TwoFluidUnsplitModelAdapter(TwoFluidConservationEquations equations, TwoFluidSection[] acceptedTemplates,
      double spatialStep, PhaseDensityModel densityModel, ActiveSetController activeSetController,
      double pressureInterpolationTimeScale, boolean conservativeFrictionSplitEnabled) {
    if (equations == null || densityModel == null) {
      throw new IllegalArgumentException("Equations and density model cannot be null");
    }
    if (activeSetController == null) {
      throw new IllegalArgumentException("Active-set controller cannot be null");
    }
    if (acceptedTemplates == null || acceptedTemplates.length == 0) {
      throw new IllegalArgumentException("At least one accepted section template is required");
    }
    if (!(spatialStep > 0.0) || !Double.isFinite(spatialStep)) {
      throw new IllegalArgumentException("Spatial step must be positive and finite");
    }
    if (!(pressureInterpolationTimeScale >= 0.0) || !Double.isFinite(pressureInterpolationTimeScale)) {
      throw new IllegalArgumentException("Pressure interpolation time scale must be nonnegative and finite");
    }
    this.equations = equations;
    this.acceptedTemplates = cloneSections(acceptedTemplates);
    double[][] acceptedState = new double[this.acceptedTemplates.length][];
    double[] acceptedPressure = new double[this.acceptedTemplates.length];
    for (int cell = 0; cell < this.acceptedTemplates.length; cell++) {
      TwoFluidSection section = this.acceptedTemplates[cell];
      if (!(section.getLength() > 0.0) || !Double.isFinite(section.getLength()) || !(section.getArea() > 0.0)
          || !Double.isFinite(section.getArea())) {
        throw new IllegalArgumentException("Accepted cells must have positive finite length and area");
      }
      acceptedState[cell] = section.getStateVector();
      acceptedPressure[cell] = section.getPressure();
    }
    validateShape(acceptedState, acceptedPressure, "accepted");
    this.spatialStep = spatialStep;
    this.densityModel = densityModel;
    this.activeSetController = activeSetController;
    this.pressureInterpolationTimeScale = pressureInterpolationTimeScale;
    this.conservativeFrictionSplitEnabled = conservativeFrictionSplitEnabled;
    this.flowRegimeActiveSetEnabled = pressureInterpolationTimeScale > 0.0;
    if (flowRegimeActiveSetEnabled) {
      activeFlowRegimes = new FlowRegime[this.acceptedTemplates.length];
      activeRegimeBlended = new boolean[this.acceptedTemplates.length];
      for (int cell = 0; cell < this.acceptedTemplates.length; cell++) {
        activeFlowRegimes[cell] = this.acceptedTemplates[cell].getFlowRegime();
        activeRegimeBlended[cell] = this.acceptedTemplates[cell].getRegimeWeights() != null;
      }
    }
  }

  @Override
  public synchronized void beginLinearization(double[][] state, double[] pressure) {
    validateShape(state, pressure, "linearization");
    activeSetController.beginLinearization(copyMatrixArray(state), pressure.clone());
  }

  @Override
  public synchronized void endLinearization() {
    activeSetController.endLinearization();
  }

  @Override
  public synchronized boolean updateActiveSet(double[][] state, double[] pressure) {
    validateShape(state, pressure, "active-set");
    boolean changed = activeSetController.update(copyMatrixArray(state), pressure.clone());
    if (!flowRegimeActiveSetEnabled || candidateFlowRegimes == null) {
      return changed;
    }
    if (candidateFlowRegimes.length != activeFlowRegimes.length
        || candidateRegimeBlended.length != activeRegimeBlended.length) {
      throw new IllegalStateException("Candidate flow-regime count must match the active mesh");
    }
    for (int cell = 0; cell < activeFlowRegimes.length; cell++) {
      if (isSlugDispersedTransition(activeFlowRegimes[cell], candidateFlowRegimes[cell])) {
        changed = true;
      }
    }
    activeFlowRegimes = candidateFlowRegimes.clone();
    activeRegimeBlended = candidateRegimeBlended.clone();
    return changed;
  }

  /**
   * Return the retained hard-regime active choices for focused numerical contracts.
   *
   * @return defensive regimes in mesh order, or null when pressure interpolation is disabled
   */
  synchronized FlowRegime[] getActiveFlowRegimes() {
    return activeFlowRegimes == null ? null : activeFlowRegimes.clone();
  }

  /**
   * Return the free candidates from the latest transactional operator evaluation.
   *
   * @return defensive regimes in mesh order, or null before the first enabled evaluation
   */
  synchronized FlowRegime[] getCandidateFlowRegimes() {
    return candidateFlowRegimes == null ? null : candidateFlowRegimes.clone();
  }

  /** Build the hard-regime override, leaving other and continuously blended cells free. */
  private FlowRegime[] frozenFlowRegimes() {
    FlowRegime[] frozen = new FlowRegime[activeFlowRegimes.length];
    for (int cell = 0; cell < frozen.length; cell++) {
      if (!activeRegimeBlended[cell]
          && (activeFlowRegimes[cell] == FlowRegime.SLUG
              || activeFlowRegimes[cell] == FlowRegime.DISPERSED_BUBBLE)) {
        frozen[cell] = activeFlowRegimes[cell];
      }
    }
    return frozen;
  }

  /**
   * Return whether two hard choices cross the qualified source-ownership boundary.
   *
   * @param first first regime, or null
   * @param second second regime, or null
   * @return true only for slug and dispersed-bubble in opposite order
   */
  private static boolean isSlugDispersedTransition(FlowRegime first, FlowRegime second) {
    return first == FlowRegime.SLUG && second == FlowRegime.DISPERSED_BUBBLE
        || first == FlowRegime.DISPERSED_BUBBLE && second == FlowRegime.SLUG;
  }

  @Override
  public synchronized UnsplitTransientSolver.Evaluation evaluate(double[][] state, double[] pressure,
      double[][] closureState, double[] closurePressure, double time, double outletPressure,
      boolean outletPressureFixed) {
    validateShape(state, pressure, "evaluation");
    validateShape(closureState, closurePressure, "closure");
    if (!Double.isFinite(time)) {
      throw new IllegalArgumentException("Coefficient-evaluation time must be finite");
    }
    if (outletPressureFixed && (!(outletPressure > 0.0) || !Double.isFinite(outletPressure))) {
      throw new IllegalArgumentException("A fixed outlet pressure must be positive and finite");
    }

    TwoFluidSection[] trialSections = createTrialSections(state, pressure, time);

    double[][] closureDensities = new double[PHASE_COUNT][trialSections.length];
    for (int cell = 0; cell < trialSections.length; cell++) {
      double[] densities = densities(cell, closureState[cell], closurePressure[cell], time);
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        closureDensities[phase][cell] = densities[phase];
      }
    }

    TransactionalEvaluation transport;
    synchronized (equations) {
      double savedOutletPressure = equations.getOutletBoundaryPressure();
      double savedInterpolationTimeScale = equations.getPressureInterpolationTimeScale();
      boolean savedConservativeFriction = equations.isConservativeFrictionEnabled();
      try {
        equations.setOutletBoundaryPressure(outletPressureFixed ? outletPressure : Double.NaN);
        equations.setPressureInterpolationTimeScale(pressureInterpolationTimeScale);
        equations.setConservativeFrictionEnabled(conservativeFrictionSplitEnabled);
        if (flowRegimeActiveSetEnabled) {
          equations.setFrozenFlowRegimes(frozenFlowRegimes());
        }
        transport = equations.evaluateTransactional(trialSections, spatialStep);
        if (flowRegimeActiveSetEnabled) {
          candidateFlowRegimes = transport.getCandidateFlowRegimes();
          candidateRegimeBlended = transport.getCandidateRegimeBlended();
        }
        if (coupledFrictionCells != null) {
          transport = transport.withRateCorrections(frictionRateCorrection(state, transport.getRates()));
        }
      } finally {
        equations.clearFrozenFlowRegimes();
        equations.setOutletBoundaryPressure(savedOutletPressure);
        equations.setPressureInterpolationTimeScale(savedInterpolationTimeScale);
        equations.setConservativeFrictionEnabled(savedConservativeFriction);
      }
    }
    double[] cellLengthsM = new double[trialSections.length];
    for (int cell = 0; cell < trialSections.length; cell++) {
      cellLengthsM[cell] = trialSections[cell].getLength();
    }
    return new UnsplitTransientSolver.Evaluation(transport.getRates(), closureDensities,
        transport.getDirectionalPhaseFaceFluxes(), cellLengthsM, transport.getPhaseMassSourcesPerLength());
  }

  /**
   * Re-evaluate a rejected backward-Euler candidate on detached sections for terminal diagnostics.
   *
   * @param state rejected conservative endpoint state
   * @param pressure rejected endpoint pressure in Pa
   * @param time endpoint coefficient time in s
   * @param outletPressure prescribed external pressure in Pa
   * @param outletPressureFixed whether the outlet pressure is fixed
   * @param cell cell containing the worst scaled residual
   * @return selected closure and gas face ledger, without publishing a trial state
   */
  synchronized String describeRejectedTrial(double[][] state, double[] pressure, double time, double outletPressure,
      boolean outletPressureFixed, int cell) {
    validateShape(state, pressure, "rejected diagnostic");
    TwoFluidSection[] trial = createTrialSections(state, pressure, time);
    TransactionalEvaluation transport;
    synchronized (equations) {
      double savedOutletPressure = equations.getOutletBoundaryPressure();
      double savedInterpolationTimeScale = equations.getPressureInterpolationTimeScale();
      boolean savedConservativeFriction = equations.isConservativeFrictionEnabled();
      try {
        equations.setOutletBoundaryPressure(outletPressureFixed ? outletPressure : Double.NaN);
        equations.setPressureInterpolationTimeScale(pressureInterpolationTimeScale);
        equations.setConservativeFrictionEnabled(conservativeFrictionSplitEnabled);
        transport = equations.evaluateTransactional(trial, spatialStep);
      } finally {
        equations.setOutletBoundaryPressure(savedOutletPressure);
        equations.setPressureInterpolationTimeScale(savedInterpolationTimeScale);
        equations.setConservativeFrictionEnabled(savedConservativeFriction);
      }
    }
    TwoFluidSection section = trial[cell];
    StringBuilder details = new StringBuilder("candidateRegime=").append(section.getFlowRegime())
        .append(", candidateRegimeWeights=").append(section.getRegimeWeights()).append(", candidateOilWaterRegime=")
        .append(section.getOilWaterFlowRegime()).append(", gasPhasePresent=").append(state[cell][0] > 0.0)
        .append(", oilPhasePresent=").append(state[cell][1] > 0.0).append(", waterPhasePresent=")
        .append(state[cell][2] > 0.0).append(", slugContribution=").append(SlugForceBalance.applies(section))
        .append(", conservativeSlugCoverage=").append(equations.hasConservativeSlugCoverage(section))
        .append(", frictionSplitCoupled=")
        .append(coupledFrictionCells != null && cell < coupledFrictionCells.length && coupledFrictionCells[cell])
        .append(", inclinedCarryoverNumber=").append(section.getInclinedSectionGasCarryoverNumber())
        .append(", inclinedLiquidFallback=").append(section.isInclinedSectionLiquidFallbackPotential())
        .append(", gasHoldup=").append(section.getGasHoldup()).append(", gasWallShear=")
        .append(section.getGasWallShear()).append(", interfacialShear=").append(section.getInterfacialShear())
        .append(", interfacialWidth=").append(section.getInterfacialWidth()).append(", gasMomentumRate=")
        .append(transport.getRates()[cell][3]);
    DirectionalPhaseFaceFlux[][] faces = transport.getDirectionalPhaseFaceFluxes();
    for (int face = Math.max(0, cell - 1); face <= cell && face < faces.length; face++) {
      DirectionalPhaseFaceFlux gas = faces[face][0];
      if (gas != null) {
        details.append(", gasFace[").append(face).append("]: forwardMass=").append(gas.getForwardMassFlowKgPerSecond())
            .append(", reverseMass=").append(gas.getReverseMassFlowKgPerSecond()).append(", advectiveMomentum=")
            .append(gas.getAdvectiveMomentumN()).append(", pressureTraction=").append(gas.getPressureTractionN());
      }
    }
    double[][] boundaryMomentum = transport.getBoundaryPhaseMomentumFluxes();
    double[][] boundaryPressure = transport.getBoundaryPhasePressureForces();
    DirectionalPhaseFaceFlux leftGas = cell > 0 && cell - 1 < faces.length ? faces[cell - 1][0] : null;
    DirectionalPhaseFaceFlux rightGas = cell < faces.length ? faces[cell][0] : null;
    boolean hasLeft = cell == 0 ? boundaryMomentum.length > 0 && boundaryPressure.length > 0 : leftGas != null;
    boolean hasRight = cell == trial.length - 1 ? boundaryMomentum.length > 1 && boundaryPressure.length > 1
        : rightGas != null;
    if (hasLeft && hasRight) {
      double leftAdvective = cell == 0 ? boundaryMomentum[0][0] - boundaryPressure[0][0]
          : leftGas.getAdvectiveMomentumN();
      double rightAdvective = cell == trial.length - 1 ? boundaryMomentum[1][0] - boundaryPressure[1][0]
          : rightGas.getAdvectiveMomentumN();
      double gasAdvectiveRate = -(rightAdvective - leftAdvective) / section.getLength();
      double gasMomentumRate = transport.getRates()[cell][3];
      details.append(", gasAdvectiveRate=").append(gasAdvectiveRate).append(", gasNonAdvectiveRate=")
          .append(gasMomentumRate - gasAdvectiveRate);
      double[][] sourceForces = transport.getMomentumSourceForcesPerLength();
      if (cell < sourceForces.length && sourceForces[cell].length >= 6) {
        double gasWallSourceRate = sourceForces[cell][0];
        double gasInterfacialSourceRate = sourceForces[cell][2];
        double gasGravitySourceRate = sourceForces[cell][4];
        double gasMechanicalSourceRate = gasWallSourceRate + gasInterfacialSourceRate + gasGravitySourceRate;
        details.append(", gasWallSourceRate=").append(gasWallSourceRate).append(", gasInterfacialSourceRate=")
            .append(gasInterfacialSourceRate).append(", gasGravitySourceRate=").append(gasGravitySourceRate)
            .append(", gasMechanicalSourceRate=").append(gasMechanicalSourceRate)
            .append(", gasPressureCouplingRemainderRate=")
            .append(gasMomentumRate - gasAdvectiveRate - gasMechanicalSourceRate);
      }
      double[][] pressureCouplingRates = transport.getPressureCouplingMomentumRatesPerLength();
      if (cell < pressureCouplingRates.length && pressureCouplingRates[cell].length >= 9) {
        details.append(", gasInterfacialPressureRate=").append(pressureCouplingRates[cell][0])
            .append(", gasVirtualMassRate=").append(pressureCouplingRates[cell][3]).append(", gasSteadyCorrectionRate=")
            .append(pressureCouplingRates[cell][6]);
      }
      double[] interfacePressures = transport.getInterfacePressures();
      if (cell > 0 && cell < interfacePressures.length) {
        double gasPressureGradientCoefficient = -section.getGasHoldup() * section.getArea() / section.getLength();
        double gasPressureStencil = interfacePressures[cell] - interfacePressures[cell - 1];
        details.append(", gasPressureLeftFace=").append(interfacePressures[cell - 1]).append(", gasPressureRightFace=")
            .append(interfacePressures[cell]).append(", gasPressureStencil=").append(gasPressureStencil)
            .append(", gasPressureGradientCoefficient=").append(gasPressureGradientCoefficient)
            .append(", gasPressureGradientReconstruction=").append(gasPressureGradientCoefficient * gasPressureStencil);
        double[][] pressureComponents = transport.getGasFacePressureComponents();
        if (cell < pressureComponents.length && pressureComponents[cell - 1].length >= 8
            && pressureComponents[cell].length >= 8) {
          details.append(", gasBasePressureLeftFace=").append(pressureComponents[cell - 1][0])
              .append(", gasBasePressureRightFace=").append(pressureComponents[cell][0])
              .append(", gasBasePressureStencil=").append(pressureComponents[cell][0] - pressureComponents[cell - 1][0])
              .append(", gasHydrostaticCorrectionLeftFace=").append(pressureComponents[cell - 1][1])
              .append(", gasHydrostaticCorrectionRightFace=").append(pressureComponents[cell][1])
              .append(", gasHydrostaticCorrectionStencil=")
              .append(pressureComponents[cell][1] - pressureComponents[cell - 1][1])
              .append(", gasPressureInterpolationVelocityLeftFace=").append(pressureComponents[cell - 1][2])
              .append(", gasPressureInterpolationVelocityRightFace=").append(pressureComponents[cell][2])
              .append(", gasPressureGradientDefectLeftFace=").append(pressureComponents[cell - 1][3])
              .append(", gasPressureGradientDefectRightFace=").append(pressureComponents[cell][3])
              .append(", gasBasePressureLeftFaceLeftHoldup=").append(pressureComponents[cell - 1][4])
              .append(", gasBasePressureLeftFaceRightHoldup=").append(pressureComponents[cell - 1][5])
              .append(", gasBasePressureLeftFaceLeftCellPressure=").append(pressureComponents[cell - 1][6])
              .append(", gasBasePressureLeftFaceRightCellPressure=").append(pressureComponents[cell - 1][7])
              .append(", gasBasePressureRightFaceLeftHoldup=").append(pressureComponents[cell][4])
              .append(", gasBasePressureRightFaceRightHoldup=").append(pressureComponents[cell][5])
              .append(", gasBasePressureRightFaceLeftCellPressure=").append(pressureComponents[cell][6])
              .append(", gasBasePressureRightFaceRightCellPressure=").append(pressureComponents[cell][7]);
        }
      }
    }
    return details.toString();
  }

  /**
   * Independently verify a converged isothermal candidate and prepare its endpoint and exact time-level ledger.
   *
   * <p>
   * Nothing is committed: accepted section templates, equation diagnostics, clocks and streams remain unchanged. This
   * checks the actual finite-volume residual again instead of trusting a solver result produced with another adapter,
   * boundary, time step or configuration. Callers still own atomic commit/rollback and physical qualification. Legacy
   * trial primitive recovery remains the residual extension away from volume closure; endpoint recovery never repairs
   * the converged state. The candidate's immutable time weight determines the state, pressure and common coefficient
   * time used for conservative rates and end-pressure densities, as in {@link #evaluate}. Subsequent changes to the
   * solver's temporal method cannot alter this verification.
   * </p>
   *
   * @param candidate nonlinear solve result
   * @param timeStep step duration in s
   * @param startTime accepted start time in s
   * @param outletPressure prescribed external face pressure in Pa
   * @param outletPressureFixed whether the outlet face has a pressure boundary
   * @param relativeTolerance positive finite scaled conservation and relative-volume tolerance
   * @return immutable prepared step with defensive endpoint sections and the exact selected-time transport ledger
   * @throws IllegalArgumentException for invalid inputs or endpoint properties
   * @throws IllegalStateException for an unconverged, inconsistent or unsupported candidate
   */
  public synchronized PreparedStep prepareStep(UnsplitTransientSolver.Result candidate, double timeStep,
      double startTime, double outletPressure, boolean outletPressureFixed, double relativeTolerance) {
    if (candidate == null || !(timeStep > 0.0) || !Double.isFinite(timeStep) || !Double.isFinite(startTime)
        || !Double.isFinite(startTime + timeStep) || startTime + timeStep <= startTime || !(relativeTolerance > 0.0)
        || !Double.isFinite(relativeTolerance)) {
      throw new IllegalArgumentException("Step preparation requires a candidate, finite advancing time and tolerance");
    }
    if (!candidate.isConverged() || !candidate.isActiveSetStable()) {
      throw new IllegalStateException("An unconverged or active-set-unstable result cannot be prepared");
    }
    double[][] endpointState = candidate.getState();
    double[] endpointPressure = candidate.getPressure();
    validateShape(endpointState, endpointPressure, "endpoint");
    if (outletPressureFixed && (!(outletPressure > 0.0) || !Double.isFinite(outletPressure))) {
      throw new IllegalArgumentException("A fixed outlet pressure must be positive and finite");
    }
    double timeWeight = candidate.getTimeIntegrationWeight();
    if (timeWeight != 0.5 && timeWeight != 1.0) {
      throw new IllegalArgumentException("Candidate time weight must select midpoint or backward Euler");
    }
    if (pressureInterpolationTimeScale > 0.0 && pressureInterpolationTimeScale != timeWeight * timeStep) {
      throw new IllegalArgumentException("Pressure interpolation must use the candidate time weight times its step");
    }
    double evaluationTime = startTime + timeWeight * timeStep;
    double[][] midpointState = new double[acceptedTemplates.length][STATE_SIZE];
    double[] midpointPressure = new double[acceptedTemplates.length];
    double[][] previousState = new double[acceptedTemplates.length][];
    for (int cell = 0; cell < acceptedTemplates.length; cell++) {
      previousState[cell] = acceptedTemplates[cell].getStateVector();
      if (endpointState[cell][6] != previousState[cell][6]) {
        throw new IllegalStateException("An isothermal candidate cannot change the retained energy variable");
      }
      for (int variable = 0; variable < STATE_SIZE; variable++) {
        midpointState[cell][variable] = timeWeight == 1.0 ? endpointState[cell][variable]
            : 0.5 * previousState[cell][variable] + 0.5 * endpointState[cell][variable];
      }
      midpointPressure[cell] = timeWeight == 1.0 ? endpointPressure[cell]
          : 0.5 * acceptedTemplates[cell].getPressure() + 0.5 * endpointPressure[cell];
    }
    TwoFluidSection[] midpoint = createTrialSections(midpointState, midpointPressure, evaluationTime);
    TwoFluidSection[] endpoint = cloneSections(acceptedTemplates);
    for (int cell = 0; cell < endpoint.length; cell++) {
      installDensities(endpoint[cell], densities(cell, endpointState[cell], endpointPressure[cell], evaluationTime));
      endpoint[cell].setPressure(endpointPressure[cell]);
      endpoint[cell].setConservativeEndpoint(endpointState[cell], relativeTolerance);
    }

    TransactionalEvaluation evaluation;
    synchronized (equations) {
      validatePreparedOperator();
      double savedOutletPressure = equations.getOutletBoundaryPressure();
      double savedInterpolationTimeScale = equations.getPressureInterpolationTimeScale();
      boolean savedConservativeFriction = equations.isConservativeFrictionEnabled();
      try {
        equations.setOutletBoundaryPressure(outletPressureFixed ? outletPressure : Double.NaN);
        equations.setPressureInterpolationTimeScale(pressureInterpolationTimeScale);
        equations.setConservativeFrictionEnabled(conservativeFrictionSplitEnabled);
        evaluation = equations.evaluateTransactional(midpoint, spatialStep);
      } finally {
        equations.setOutletBoundaryPressure(savedOutletPressure);
        equations.setPressureInterpolationTimeScale(savedInterpolationTimeScale);
        equations.setConservativeFrictionEnabled(savedConservativeFriction);
      }
    }
    double[][] rates = evaluation.getRates();
    DirectionalPhaseFaceFlux[][] solvedFaces = candidate.getDirectionalPhaseFaceFluxes();
    if (solvedFaces != null) {
      double[] cellLengths = new double[midpoint.length];
      for (int cell = 0; cell < midpoint.length; cell++) {
        cellLengths[cell] = midpoint[cell].getLength();
      }
      rates = SignedFaceComplementarity.replaceInternalFluxes(rates, cellLengths,
          evaluation.getDirectionalPhaseFaceFluxes(), solvedFaces);
    }
    double[][] conservativeFrictionImpulsePerLength = new double[endpointState.length][PHASE_COUNT];
    boolean conservativeSlugForceSplitEnabled = equations.isConservativeSlugForceIntegrationEnabled();
    if (coupledFrictionCells != null) {
      double[][] coupledRates = frictionRateCorrection(endpointState, rates);
      evaluation = evaluation.withRateCorrections(coupledRates);
      rates = evaluation.getRates();
      for (int cell = 0; cell < endpoint.length; cell++) {
        for (int phase = 0; phase < PHASE_COUNT; phase++) {
          conservativeFrictionImpulsePerLength[cell][phase] = timeStep * coupledRates[cell][phase + PHASE_COUNT];
        }
      }
    }
    if (conservativeFrictionSplitEnabled || conservativeSlugForceSplitEnabled) {
      double[][] transportEndpointState = copyMatrixArray(endpointState);
      synchronized (equations) {
        boolean savedConservativeFriction = equations.isConservativeFrictionEnabled();
        try {
          equations.setConservativeFrictionEnabled(conservativeFrictionSplitEnabled);
          endpointState = conservativeSlugForceSplitEnabled
              ? equations.applyConservativeSlugFriction(endpointState, midpoint, timeStep, coupledFrictionCells)
              : equations.applyConservativeFriction(endpointState, midpoint, timeStep);
        } finally {
          equations.setConservativeFrictionEnabled(savedConservativeFriction);
        }
      }
      double[][] corrections = new double[endpointState.length][STATE_SIZE];
      for (int cell = 0; cell < endpointState.length; cell++) {
        for (int phase = 0; phase < PHASE_COUNT; phase++) {
          conservativeFrictionImpulsePerLength[cell][phase] += endpointState[cell][phase + PHASE_COUNT]
              - transportEndpointState[cell][phase + PHASE_COUNT];
          corrections[cell][phase + PHASE_COUNT] = (endpointState[cell][phase + PHASE_COUNT]
              - transportEndpointState[cell][phase + PHASE_COUNT]) / timeStep;
          rates[cell][phase + PHASE_COUNT] += corrections[cell][phase + PHASE_COUNT];
        }
      }
      evaluation = evaluation.withRateCorrections(corrections);
      for (int cell = 0; cell < endpoint.length; cell++) {
        endpoint[cell].setConservativeEndpoint(endpointState[cell], relativeTolerance);
      }
    }
    double maximumResidual = 0.0;
    for (int cell = 0; cell < endpoint.length; cell++) {
      for (int variable = 0; variable < UnsplitTransientSolver.CONSERVATIVE_VARIABLE_COUNT; variable++) {
        double residual = (endpointState[cell][variable] - previousState[cell][variable]
            - timeStep * rates[cell][variable]) / Math.max(1.0, Math.abs(previousState[cell][variable]));
        if (!Double.isFinite(residual)) {
          throw new IllegalStateException("Prepared-step conservation residual must be finite");
        }
        maximumResidual = Math.max(maximumResidual, Math.abs(residual));
      }
    }
    if (maximumResidual > relativeTolerance) {
      throw new IllegalStateException("Candidate does not satisfy the selected time-level operator: scaled residual="
          + maximumResidual + ", tolerance=" + relativeTolerance);
    }
    return new PreparedStep(endpoint, acceptedTemplates, evaluation, solvedFaces, timeStep, startTime, maximumResidual,
        timeWeight, pressureInterpolationTimeScale, conservativeFrictionImpulsePerLength);
  }

  /** Fail unsupported configurations before an interval controller starts nonlinear attempts. */
  void validatePreparedOperator() {
    synchronized (equations) {
      if (equations.isIncludeEnergyEquation() || equations.isIncludeMassTransfer() || equations.isHeatTransferEnabled()
          || equations.isImplicitInterfacialPressure() || equations.isStiffBubbleDragEnabled()) {
        throw new IllegalStateException("Prepared unsplit steps require an isothermal operator without phase transfer "
            + "or unsupported stiff source integration");
      }
    }
  }

  /** Immutable, verified candidate; preparation alone does not advance physical time or commit any pipe state. */
  public static final class PreparedStep implements Serializable {
    private static final long serialVersionUID = 1L;
    private final TwoFluidSection[] endpointSections;
    private final TransactionalEvaluation midpointEvaluation;
    private final DirectionalPhaseFaceFlux[][] solvedDirectionalPhaseFaceFluxes;
    private final double timeStep;
    private final double startTime;
    private final double maximumScaledResidual;
    private final double timeIntegrationWeight;
    private final double pressureInterpolationTimeScale;
    private final double[][] conservativeFrictionImpulsePerLength;
    private final double[] initialMassKg = new double[PHASE_COUNT];
    private final double[] finalMassKg = new double[PHASE_COUNT];

    private PreparedStep(TwoFluidSection[] endpoint, TwoFluidSection[] previous, TransactionalEvaluation evaluation,
        DirectionalPhaseFaceFlux[][] solvedDirectionalPhaseFaceFluxes, double timeStep, double startTime,
        double maximumScaledResidual, double timeIntegrationWeight, double pressureInterpolationTimeScale,
        double[][] conservativeFrictionImpulsePerLength) {
      endpointSections = cloneSections(endpoint);
      midpointEvaluation = evaluation;
      this.solvedDirectionalPhaseFaceFluxes = copyMatrixArray(solvedDirectionalPhaseFaceFluxes);
      this.timeStep = timeStep;
      this.startTime = startTime;
      this.maximumScaledResidual = maximumScaledResidual;
      this.timeIntegrationWeight = timeIntegrationWeight;
      this.pressureInterpolationTimeScale = pressureInterpolationTimeScale;
      this.conservativeFrictionImpulsePerLength = copyMatrixArray(conservativeFrictionImpulsePerLength);
      for (int cell = 0; cell < endpoint.length; cell++) {
        double[] before = previous[cell].getStateVector();
        double[] after = endpoint[cell].getStateVector();
        for (int phase = 0; phase < PHASE_COUNT; phase++) {
          initialMassKg[phase] += before[phase] * previous[cell].getLength();
          finalMassKg[phase] += after[phase] * endpoint[cell].getLength();
        }
      }
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        if (!Double.isFinite(initialMassKg[phase]) || !Double.isFinite(finalMassKg[phase])) {
          throw new IllegalStateException("Prepared inventories must be finite");
        }
      }
    }

    /**
     * @return defensive conserved/primitive endpoint clones with solved cell pressures; closure diagnostics still
     * require a separate endpoint refresh as described by {@link TwoFluidSection#setConservativeEndpoint}
     */
    public TwoFluidSection[] getEndpointSections() {
      return cloneSections(endpointSections);
    }

    /**
     * Compatibility accessor for the selected-time evaluation. It is at the midpoint for the default method and at the
     * endpoint for backward Euler.
     *
     * @return immutable exact derivatives and transport ledger
     */
    public TransactionalEvaluation getMidpointEvaluation() {
      return midpointEvaluation;
    }

    /** @return immutable exact derivatives and transport ledger at the candidate's selected time level */
    public TransactionalEvaluation getEvaluation() {
      return midpointEvaluation;
    }

    /**
     * Return the internal transport used by the verified conservation equations.
     *
     * @return defensive solved gas/oil/water face ledgers, or null for a cell-only candidate
     */
    public DirectionalPhaseFaceFlux[][] getSolvedDirectionalPhaseFaceFluxes() {
      return copyMatrixArray(solvedDirectionalPhaseFaceFluxes);
    }

    /** @return immutable end-state weight: 0.5 for midpoint or 1.0 for backward Euler */
    public double getTimeIntegrationWeight() {
      // Prepared steps serialized before this setting was introduced used midpoint.
      return timeIntegrationWeight == 0.0 ? 0.5 : timeIntegrationWeight;
    }

    /** @return common coefficient-evaluation time in s for the verified rates and density closure */
    public double getEvaluationTimeSeconds() {
      return startTime + getTimeIntegrationWeight() * timeStep;
    }

    /** @return pressure-interpolation mobility time in s, or zero when disabled */
    public double getPressureInterpolationTimeScale() {
      return pressureInterpolationTimeScale;
    }

    /**
     * Return the separately integrated passive-friction momentum impulse for every cell and phase.
     *
     * @return defensive gas/oil/water impulse per pipe length in N s/m; all zero when the split is disabled
     */
    public double[][] getConservativeFrictionImpulsePerLength() {
      return conservativeFrictionImpulsePerLength == null ? new double[endpointSections.length][PHASE_COUNT]
          : copyMatrixArray(conservativeFrictionImpulsePerLength);
    }

    /** @return prepared duration in s; no clock is advanced */
    public double getTimeStepSeconds() {
      return timeStep;
    }

    /** @return accepted start time in s */
    public double getStartTimeSeconds() {
      return startTime;
    }

    /** @return independently verified maximum scaled conservative residual */
    public double getMaximumScaledResidual() {
      return maximumScaledResidual;
    }

    /** @return defensive initial gas/oil/water inventories in kg */
    public double[] getInitialMassKg() {
      return initialMassKg.clone();
    }

    /** @return defensive final gas/oil/water inventories in kg */
    public double[] getFinalMassKg() {
      return finalMassKg.clone();
    }

    /** @return gas/oil/water mass-balance residuals in kg, using the exact selected-time boundary/source transfers */
    public double[] getMassResidualKg() {
      double[] inlet = midpointEvaluation.getMassBalanceRate().getInletMassFlowKgPerSecond();
      double[] outlet = midpointEvaluation.getMassBalanceRate().getOutletMassFlowKgPerSecond();
      double[] source = midpointEvaluation.getMassBalanceRate().getSourceMassFlowKgPerSecond();
      double[] residual = new double[PHASE_COUNT];
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        residual[phase] = finalMassKg[phase] - initialMassKg[phase]
            - timeStep * (inlet[phase] - outlet[phase] + source[phase]);
      }
      return residual;
    }
  }

  /**
   * Build physical trial sections for the spatial closures without changing the nonlinear unknowns.
   *
   * @param state selected-time conservative variables, possibly containing a momentum probe at zero phase mass
   * @param pressure selected-time pressures in Pa
   * @param time coefficient evaluation time in seconds
   * @return independent sections for face and source evaluation
   */
  private TwoFluidSection[] createTrialSections(double[][] state, double[] pressure, double time) {
    TwoFluidSection[] trial = cloneSections(acceptedTemplates);
    double[][] transportState = state.clone();
    for (int cell = 0; cell < trial.length; cell++) {
      trial[cell].setPressure(pressure[cell]);
      installDensities(trial[cell], densities(cell, state[cell], pressure[cell], time));
      for (int phase = 0; phase < PHASE_COUNT; phase++) {
        int momentum = phase + PHASE_COUNT;
        if (state[cell][phase] == 0.0 && state[cell][momentum] != 0.0) {
          // The momentum row still sees the original unknown. An absent phase cannot carry it into face or source laws.
          if (transportState[cell] == state[cell]) {
            transportState[cell] = state[cell].clone();
          }
          transportState[cell][momentum] = 0.0;
        }
      }
    }
    equations.applyState(trial, transportState);
    for (int cell = 0; cell < trial.length; cell++) {
      recoverTraceTrialVelocities(trial[cell], transportState[cell]);
      if (coupledFrictionCells != null) {
        // Use the same momentum/mass ratio on detached Newton probes as on accepted endpoints.
        double[] conservative = transportState[cell];
        TwoFluidSection sec = trial[cell];
        if (conservative[0] > 0.0) {
          sec.setGasVelocity(conservative[3] / conservative[0]);
        }
        if (conservative[1] > 0.0) {
          sec.setOilVelocity(conservative[4] / conservative[1]);
        }
        if (conservative[2] > 0.0) {
          sec.setWaterVelocity(conservative[5] / conservative[2]);
        }
        double liquidMass = conservative[1] + conservative[2];
        if (liquidMass > 0.0) {
          sec.setLiquidVelocity((conservative[4] + conservative[5]) / liquidMass);
        }
        sec.updateDerivedQuantities();
        sec.updateThreePhaseProperties();
      }
    }
    return trial;
  }

  /**
   * Recover the velocity of positive trace inventories on detached nonlinear probes.
   *
   * <p>
   * Legacy primitive recovery retains the accepted template velocity at or below
   * {@link TwoFluidSection#LEGACY_TRACE_MASS_PER_LENGTH}. That makes a trial's friction and regime closure depend on
   * stale momentum when a trace phase reverses direction. Use the bounded velocity extension that
   * {@link TwoFluidSection#extractPrimitiveVariables()} applies above the threshold, so the recovered velocity is
   * continuous across it, without changing any conservative unknown, the accepted template or the uncapped endpoint
   * recovery.
   * </p>
   *
   * @param section detached trial section after legacy primitive recovery
   * @param state trial conservative masses and momenta
   */
  static void recoverTraceTrialVelocities(TwoFluidSection section, double[] state) {
    boolean changed = false;
    if (isLegacyTrace(state[0])) {
      section.setGasVelocity(
          TwoFluidSection.boundedVelocity(state[3], state[0], TwoFluidSection.LEGACY_MAXIMUM_GAS_VELOCITY));
      changed = true;
    }
    double liquidMass = state[1] + state[2];
    if (isLegacyTrace(liquidMass)) {
      section.setLiquidVelocity(TwoFluidSection.boundedVelocity(state[4] + state[5], liquidMass,
          TwoFluidSection.LEGACY_MAXIMUM_LIQUID_VELOCITY));
      changed = true;
    }
    if (isLegacyTrace(state[1])) {
      section.setOilVelocity(
          TwoFluidSection.boundedVelocity(state[4], state[1], TwoFluidSection.LEGACY_MAXIMUM_LIQUID_VELOCITY));
      changed = true;
    }
    if (isLegacyTrace(state[2])) {
      section.setWaterVelocity(
          TwoFluidSection.boundedVelocity(state[5], state[2], TwoFluidSection.LEGACY_MAXIMUM_LIQUID_VELOCITY));
      changed = true;
    }
    if (changed) {
      section.updateDerivedQuantities();
      section.updateThreePhaseProperties();
    }
  }

  /**
   * Identify a positive inventory whose velocity legacy primitive recovery leaves at the template value.
   *
   * @param massPerLength phase mass per length in kg/m
   * @return true for a positive mass at or below the legacy trace threshold
   */
  private static boolean isLegacyTrace(double massPerLength) {
    return massPerLength > 0.0 && massPerLength <= TwoFluidSection.LEGACY_TRACE_MASS_PER_LENGTH;
  }

  private static void installDensities(TwoFluidSection section, double[] densities) {
    section.setGasDensity(densities[0]);
    section.setOilDensity(densities[1]);
    section.setWaterDensity(densities[2]);
  }

  private double[] densities(int cell, double[] state, double pressure, double time) {
    double[] values = densityModel.calculate(cell, state.clone(), pressure, time);
    if (values == null || values.length != PHASE_COUNT) {
      throw new IllegalArgumentException("Density model must return gas, oil, and water densities");
    }
    for (double value : values) {
      if (!(value > 0.0) || !Double.isFinite(value)) {
        throw new IllegalArgumentException("Phase densities must be positive and finite");
      }
    }
    return values.clone();
  }

  private void validateShape(double[][] state, double[] pressure, String label) {
    if (state == null || pressure == null || state.length != acceptedTemplates.length
        || pressure.length != acceptedTemplates.length) {
      throw new IllegalArgumentException(label + " arrays must match the accepted section count");
    }
    for (int cell = 0; cell < state.length; cell++) {
      if (state[cell] == null || state[cell].length < STATE_SIZE) {
        throw new IllegalArgumentException(label + " state requires seven variables per cell");
      }
      if (!(pressure[cell] > 0.0) || !Double.isFinite(pressure[cell])) {
        throw new IllegalArgumentException(label + " pressures must be positive and finite");
      }
      for (int variable = 0; variable < STATE_SIZE; variable++) {
        if (!Double.isFinite(state[cell][variable]) || variable < PHASE_COUNT && state[cell][variable] < 0.0) {
          throw new IllegalArgumentException(label + " state must be finite with nonnegative phase masses");
        }
      }
    }
  }

  private static TwoFluidSection[] cloneSections(TwoFluidSection[] sections) {
    TwoFluidSection[] copy = new TwoFluidSection[sections.length];
    for (int cell = 0; cell < sections.length; cell++) {
      if (sections[cell] == null) {
        throw new IllegalArgumentException("Section templates cannot contain null entries");
      }
      copy[cell] = sections[cell].clone();
    }
    return copy;
  }

}
