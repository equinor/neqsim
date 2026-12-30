package neqsim.fluidmechanics.flowsolver.twophaseflowsolver.twophasepipeflowsolver;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.data.DMatrixRMaj;
import org.ejml.dense.row.CommonOps_DDRM;
import org.ejml.dense.row.NormOps_DDRM;
import neqsim.fluidmechanics.flownode.FlowNodeInterface;
import neqsim.fluidmechanics.flownode.fluidboundary.heatmasstransfercalc.nonequilibriumfluidboundary.NonEquilibriumFluidBoundary;
import neqsim.fluidmechanics.flownode.twophasenode.twophasepipeflownode.BubbleFlowNode;
import neqsim.fluidmechanics.flowsystem.FlowSystemInterface;
import neqsim.fluidmechanics.flowsystem.twophaseflowsystem.twophasepipeflowsystem.TwoPhasePipeFlowSystem;
import neqsim.mathlib.generalmath.TDMAsolve;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * TwoPhaseFixedStaggeredGridSolver class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class TwoPhaseFixedStaggeredGridSolver extends TwoPhasePipeFlowSolver
    implements neqsim.thermo.ThermodynamicConstantsInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(TwoPhaseFixedStaggeredGridSolver.class);

  /**
   * Mass transfer mode for non-equilibrium calculations.
   */
  public enum MassTransferMode {
    /** Allow both dissolution (gas to liquid) and evaporation (liquid to gas). */
    BIDIRECTIONAL,
    /** Only allow dissolution (positive flux = gas to liquid). */
    DISSOLUTION_ONLY,
    /** Only allow evaporation (negative flux = liquid to gas). */
    EVAPORATION_ONLY
  }

  /**
   * Solver type enum controlling which equations are solved.
   */
  public enum SolverType {
    /**
     * Simplified mode: only mass and heat transfer via initProfiles(). No momentum balance, so pressure stays constant.
     * Fast but limited.
     */
    SIMPLE(0, false, false, false, false),

    /**
     * Full mode: solves momentum (velocity/pressure), phase fraction, mass conservation, energy, and composition
     * equations. Complete solution but slower.
     */
    FULL(5, true, true, true, true),

    /**
     * Default mode: includes momentum (pressure drop), heat transfer, and mass transfer. Good balance of completeness
     * and performance.
     */
    DEFAULT(5, true, true, true, false);

    private final int legacyType;
    private final boolean solveMomentum;
    private final boolean solvePhaseFraction;
    private final boolean solveEnergy;
    private final boolean solveComposition;

    SolverType(int legacyType, boolean solveMomentum, boolean solvePhaseFraction, boolean solveEnergy,
        boolean solveComposition) {
      this.legacyType = legacyType;
      this.solveMomentum = solveMomentum;
      this.solvePhaseFraction = solvePhaseFraction;
      this.solveEnergy = solveEnergy;
      this.solveComposition = solveComposition;
    }

    /**
     * Get the legacy integer solver type for backward compatibility.
     *
     * @return the legacy solver type as integer
     */
    public int getLegacyType() {
      return legacyType;
    }

    /**
     * Check if momentum (velocity/pressure) equations should be solved.
     *
     * @return true if momentum equations should be solved
     */
    public boolean solveMomentum() {
      return solveMomentum;
    }

    /**
     * Check if phase fraction equations should be solved.
     *
     * @return true if phase fraction equations should be solved
     */
    public boolean solvePhaseFraction() {
      return solvePhaseFraction;
    }

    /**
     * Check if energy equations should be solved.
     *
     * @return true if energy equations should be solved
     */
    public boolean solveEnergy() {
      return solveEnergy;
    }

    /**
     * Check if composition equations should be solved.
     *
     * @return true if composition equations should be solved
     */
    public boolean solveComposition() {
      return solveComposition;
    }
  }

  /** Resolve steep inlet gradients by transferring at most one percent of each component per internal step. */
  private static final double MAX_FILM_STEP_FRACTION = 0.01;

  /** Current mass transfer mode. */
  private MassTransferMode massTransferMode = MassTransferMode.BIDIRECTIONAL;

  /** Current solver type (enum). Default includes momentum, phase, and energy. */
  private SolverType solverTypeEnum = SolverType.DEFAULT;

  /** Mass transfer configuration for advanced settings. */
  private transient MassTransferConfig massTransferConfig = new MassTransferConfig();

  /** Track phases that have disappeared during simulation. */
  private boolean[] phasePresent = {true, true, true};

  /** Cumulative mass transfer for monitoring. */
  private double[][] cumulativeMassTransfer;

  DMatrixRMaj diffMatrix;
  double[][] dn;
  int iter = 0;
  DMatrixRMaj[] diff4Matrix;
  double[][][] xNew;
  protected double[][] oldMass;
  protected double[][] oldComp;
  protected double[][] oldDensity;
  protected double[][] oldVelocity;
  protected double[][][] oldComposition;
  protected double[][] oldInternalEnergy;
  protected double[][] oldImpuls;
  protected double[][] oldEnergy;

  /**
   * Constructor for TwoPhaseFixedStaggeredGridSolver.
   */
  public TwoPhaseFixedStaggeredGridSolver() {
  }

  /**
   * Sets the mass transfer mode for non-equilibrium calculations.
   *
   * @param mode the mass transfer mode to use
   */
  public void setMassTransferMode(MassTransferMode mode) {
    this.massTransferMode = mode;
  }

  /**
   * Gets the current mass transfer mode.
   *
   * @return the current mass transfer mode
   */
  public MassTransferMode getMassTransferMode() {
    return this.massTransferMode;
  }

  /**
   * Sets the mass transfer configuration.
   *
   * @param config the configuration to use
   */
  public void setMassTransferConfig(MassTransferConfig config) {
    this.massTransferConfig = config;
  }

  /**
   * Gets the current mass transfer configuration.
   *
   * @return the current configuration
   */
  public MassTransferConfig getMassTransferConfig() {
    return this.massTransferConfig;
  }

  /**
   * Checks if a phase is present (not fully depleted).
   *
   * @param phaseIndex the phase index (0=gas, 1=liquid, 2=aqueous)
   * @return true if the phase is present
   */
  public boolean isPhasePresent(int phaseIndex) {
    if (phaseIndex >= 0 && phaseIndex < phasePresent.length) {
      return phasePresent[phaseIndex];
    }
    return false;
  }

  /**
   * Gets the cumulative mass transfer for a component.
   *
   * @param componentIndex component index
   * @return net transfer in mol/s (positive to liquid) for a steady march
   */
  public double getCumulativeMassTransfer(int componentIndex) {
    if (cumulativeMassTransfer != null && cumulativeMassTransfer.length > 0 && componentIndex >= 0
        && componentIndex < cumulativeMassTransfer[0].length) {
      double total = 0;
      for (int i = 0; i < cumulativeMassTransfer.length; i++) {
        total += cumulativeMassTransfer[i][componentIndex];
      }
      return total;
    }
    return 0;
  }

  /**
   * Sets the solver type using the SolverType enum.
   *
   * @param type the solver type to use
   */
  public void setSolverType(SolverType type) {
    this.solverTypeEnum = type;
    this.solverType = type.getLegacyType();
  }

  /**
   * Gets the current solver type enum.
   *
   * @return the current solver type
   */
  public SolverType getSolverTypeEnum() {
    return this.solverTypeEnum;
  }

  /**
   * Constructor for TwoPhaseFixedStaggeredGridSolver.
   *
   * @param pipe a {@link neqsim.fluidmechanics.flowsystem.FlowSystemInterface} object
   * @param length a double
   * @param nodes a int
   */
  public TwoPhaseFixedStaggeredGridSolver(FlowSystemInterface pipe, double length, int nodes) {
    super(pipe, length, nodes);
  }

  /**
   * Constructor for TwoPhaseFixedStaggeredGridSolver.
   *
   * @param pipe a {@link neqsim.fluidmechanics.flowsystem.FlowSystemInterface} object
   * @param length a double
   * @param nodes a int
   * @param dynamic a boolean
   */
  public TwoPhaseFixedStaggeredGridSolver(FlowSystemInterface pipe, double length, int nodes, boolean dynamic) {
    super(pipe, length, nodes);
    this.dynamic = dynamic;
    oldMass = new double[2][nodes];
    oldComp = new double[2][nodes];
    oldImpuls = new double[2][nodes];
    diff4Matrix = new DMatrixRMaj[pipe.getNode(0).getBulkSystem().getPhases()[0].getNumberOfComponents()];
    oldEnergy = new double[2][nodes];
    oldVelocity = new double[2][nodes];
    oldDensity = new double[2][nodes];
    oldInternalEnergy = new double[2][nodes];
    oldComposition = new double[2][pipe.getNode(0).getBulkSystem().getPhases()[0].getNumberOfComponents()][nodes];
    numberOfVelocityNodes = nodes;
  }

  /** {@inheritDoc} */
  @Override
  public TwoPhaseFixedStaggeredGridSolver clone() {
    TwoPhaseFixedStaggeredGridSolver clonedSystem = null;
    try {
      clonedSystem = (TwoPhaseFixedStaggeredGridSolver) super.clone();
    } catch (Exception ex) {
      logger.error(ex.getMessage());
    }
    return clonedSystem;
  }

  /**
   * initProfiles.
   */
  public void initProfiles() {
    initProfiles(false);
  }

  private void initProfiles(boolean steadyBubbleFlow) {
    pipe.getNode(0).getBulkSystem().initBeta();
    pipe.getNode(0).getBulkSystem().init_x_y();
    pipe.getNode(0).initFlowCalc();
    pipe.getNode(0).calcFluxes();

    int numComponents = pipe.getNode(0).getBulkSystem().getPhases()[0].getNumberOfComponents();

    for (int i = 1; i < numberOfNodes - 1; i++) {
      // Copy mole state from previous node (i-1) to current node (i)
      // This propagates the accumulated mass transfer through the pipe
      for (int phase = 0; phase < 2; phase++) {
        for (int comp = 0; comp < numComponents; comp++) {
          double prevMoles = pipe.getNode(i - 1).getBulkSystem().getPhase(phase).getComponent(comp)
              .getNumberOfMolesInPhase();
          double currMoles = pipe.getNode(i).getBulkSystem().getPhase(phase).getComponent(comp)
              .getNumberOfMolesInPhase();
          double delta = prevMoles - currMoles;
          if (Math.abs(delta) > 1e-20) {
            pipe.getNode(i).getBulkSystem().getPhases()[phase].addMoles(comp, delta);
          }
        }
      }

      if (steadyBubbleFlow) {
        updateNodePressureFromMomentumBalance(i, true);
      }

      // Re-initialize beta and x,y based on updated moles
      pipe.getNode(i).getBulkSystem().initBeta();
      pipe.getNode(i).getBulkSystem().init_x_y();

      // Save temperature before init(3) - init may reset temperature to system default
      double savedGasTemp = pipe.getNode(i).getBulkSystem().getPhase(0).getTemperature();
      double savedLiqTemp = pipe.getNode(i).getBulkSystem().getPhase(1).getTemperature();

      try {
        pipe.getNode(i).getBulkSystem().init(3);
      } catch (Exception e) {
        try {
          pipe.getNode(i).getBulkSystem().init(1);
        } catch (Exception e2) {
          logger.debug("Node {} thermo init failed, keeping previous state", i);
        }
      }

      // Restore temperature after init - temperature must be propagated along pipe, not reset
      pipe.getNode(i).getBulkSystem().getPhase(0).setTemperature(savedGasTemp);
      pipe.getNode(i).getBulkSystem().getPhase(1).setTemperature(savedLiqTemp);

      try {
        pipe.getNode(i).initFlowCalc();
        pipe.getNode(i).calcFluxes();
      } catch (Exception e) {
        logger.debug("Node {} flow calc failed, skipping: {}", i, e.getMessage());
        continue;
      }

      // ========================================================================
      // SEPARATE ENERGY EQUATIONS FOR GAS AND LIQUID PHASES
      // ========================================================================
      //
      // For each phase, steady-state energy balance:
      // ṁ_phase * Cp_phase * dT_phase = Q̇_interphase + Q̇_wall_phase
      //
      // IMPORTANT: Interphase heat transfer must conserve energy:
      // Q̇_interphase_gas = -Q̇_interphase_liq (what leaves gas enters liquid)
      //
      // The interphase heat flux from FluidBoundary is calculated as:
      // q = -h * (T_bulk - T_interface)
      //
      // For stability, we use the NET interphase heat rate (gas perspective):
      // Q̇_interphase = q_gas * A_interface
      // This heat LEAVES the gas phase and ENTERS the liquid phase.
      //
      // Wall heat transfer is FLOW REGIME DEPENDENT through getWallContactLength():
      // - Stratified: Gas contacts upper wall, liquid contacts lower wall
      // - Annular: Liquid film contacts entire wall, gas has no wall contact
      // - Bubble: Liquid contacts entire wall
      //
      // ========================================================================

      // --- Get node geometry ---
      double nodeLength = pipe.getNode(i).getGeometry().getNodeLength();
      double pipeArea = pipe.getNode(i).getGeometry().getArea();

      // --- Get phase velocities ---
      double gasVelocity = Math.max(pipe.getNode(i).getVelocity(0), 1e-10);
      double liquidVelocity = Math.max(pipe.getNode(i).getVelocity(1), 1e-10);

      // --- Get phase temperatures ---
      double gasTemp = pipe.getNode(i).getBulkSystem().getPhase(0).getTemperature();
      double liquidTemp = pipe.getNode(i).getBulkSystem().getPhase(1).getTemperature();

      // --- Wall heat transfer parameters ---
      double wallHeatCoeff = pipe.getNode(i).getGeometry().getWallHeatTransferCoefficient();
      double ambientTemp = pipe.getNode(i).getGeometry().getSurroundingEnvironment().getTemperature();

      // --- Calculate mass flow rates and thermal capacities ---
      double gasHoldup = 1.0 - pipe.getNode(i).getBulkSystem().getPhase(1).getBeta()
          * pipe.getNode(i).getBulkSystem().getPhase(1).getMolarVolume()
          / pipe.getNode(i).getBulkSystem().getMolarVolume();
      double liquidHoldup = 1.0 - gasHoldup;

      double gasFlowArea = pipeArea * gasHoldup;
      double liquidFlowArea = pipeArea * liquidHoldup;

      double gasDensity = pipe.getNode(i).getBulkSystem().getPhase(0).getDensity("kg/m3");
      double liquidDensity = pipe.getNode(i).getBulkSystem().getPhase(1).getDensity("kg/m3");

      double gasMassFlowRate = gasVelocity * gasFlowArea * gasDensity; // [kg/s]
      double liquidMassFlowRate = liquidVelocity * liquidFlowArea * liquidDensity; // [kg/s]

      double gasCp = pipe.getNode(i).getBulkSystem().getPhase(0).getCp()
          / pipe.getNode(i).getBulkSystem().getPhase(0).getNumberOfMolesInPhase()
          / pipe.getNode(i).getBulkSystem().getPhase(0).getMolarMass(); // [J/kg/K]

      double liquidCp = pipe.getNode(i).getBulkSystem().getPhase(1).getCp()
          / pipe.getNode(i).getBulkSystem().getPhase(1).getNumberOfMolesInPhase()
          / pipe.getNode(i).getBulkSystem().getPhase(1).getMolarMass(); // [J/kg/K]

      // --- Interphase heat transfer ---
      // Use the gas-side flux as the reference (positive = heat INTO gas from interface)
      // The FluidBoundary calculates: q = -h * (T_bulk - T_interface)
      // So if T_gas > T_interface, q_gas < 0 (heat leaving gas to interface)
      double interphaseHeatFluxGas = pipe.getNode(i).getFluidBoundary().getInterphaseHeatFlux(0);
      double interphaseArea = pipe.getNode(i).getInterphaseContactArea();

      // --- Interphase heat transfer with stability control ---
      // The FluidBoundary calculates interphase heat flux based on interface temperature
      // This can give large values even when phases are at similar temperatures
      // We use a stabilized approach based on the actual phase temperature difference

      double tempDiff = gasTemp - liquidTemp; // [K]
      double heatRateGasToLiquid = 0.0; // [W]

      if (Math.abs(tempDiff) > 0.5) {
        // Significant temperature difference between phases
        // Use interphase conductance model: Q = UA * (T_gas - T_liq)
        // where UA is the overall interphase heat transfer coefficient * area

        // Estimate interphase heat transfer coefficient from FluidBoundary flux
        // h_interphase ≈ |q| / |T_bulk - T_interface| ≈ |q| / |ΔT|/2
        double hInterphase = 0.0;
        if (Math.abs(tempDiff) > 1.0) {
          hInterphase = Math.abs(interphaseHeatFluxGas) / (Math.abs(tempDiff) / 2.0);
        } else {
          hInterphase = 100.0; // Default reasonable value [W/m²K]
        }

        // Limit the interphase coefficient to reasonable values
        hInterphase = Math.min(hInterphase, 1000.0); // Max 1000 W/m²K

        // Heat rate from gas to liquid (positive when gas is hotter)
        heatRateGasToLiquid = hInterphase * interphaseArea * tempDiff;

        // Additional stability limit: max heat = fraction of thermal capacity * driving force
        double gasThermalCapRate = gasMassFlowRate * gasCp;
        double liqThermalCapRate = liquidMassFlowRate * liquidCp;
        double minCapRate = Math.min(gasThermalCapRate, liqThermalCapRate);

        // Maximum = 30% of min thermal capacity rate * temperature difference
        double maxInterphaseRate = 0.3 * minCapRate * Math.abs(tempDiff);
        if (Math.abs(heatRateGasToLiquid) > maxInterphaseRate) {
          heatRateGasToLiquid = Math.signum(heatRateGasToLiquid) * maxInterphaseRate;
        }
      }
      // When phases are at similar temperature, no interphase heat transfer needed

      // --- Wall heat transfer (flow regime dependent) ---
      double gasWallPerimeter = pipe.getNode(i).getWallContactLength(0); // [m]
      double liquidWallPerimeter = pipe.getNode(i).getWallContactLength(1); // [m]

      double gasWallArea = gasWallPerimeter * nodeLength; // [m²]
      double liquidWallArea = liquidWallPerimeter * nodeLength; // [m²]

      // Wall heat loss (positive = heat leaving fluid)
      double gasWallHeatLoss = wallHeatCoeff * gasWallArea * (gasTemp - ambientTemp); // [W]
      double liquidWallHeatLoss = wallHeatCoeff * liquidWallArea * (liquidTemp - ambientTemp); // [W]

      // --- Energy balance for each phase ---
      // Gas: loses heat to wall, loses/gains heat to/from liquid
      // dT_gas = (-Q̇_wall_gas - Q̇_to_liquid) / (ṁ_gas * Cp_gas)
      double gasNetHeatRate = -gasWallHeatLoss - heatRateGasToLiquid; // [W] (into gas)
      double gas_dT = 0.0;
      if (gasMassFlowRate * gasCp > 1e-10) {
        gas_dT = gasNetHeatRate / (gasMassFlowRate * gasCp); // [K]
      }

      // Liquid: loses heat to wall, gains/loses heat from/to gas
      // dT_liq = (-Q̇_wall_liq + Q̇_from_gas) / (ṁ_liq * Cp_liq)
      double liquidNetHeatRate = -liquidWallHeatLoss + heatRateGasToLiquid; // [W] (into liquid)
      double liquid_dT = 0.0;
      if (liquidMassFlowRate * liquidCp > 1e-10) {
        liquid_dT = liquidNetHeatRate / (liquidMassFlowRate * liquidCp); // [K]
      }

      // ========================================================================
      // APPLY TEMPERATURE CHANGES WITH STABILITY LIMITS
      // ========================================================================

      // Guard against NaN/Infinity
      if (!Double.isFinite(gas_dT)) {
        gas_dT = 0.0;
      }
      if (!Double.isFinite(liquid_dT)) {
        liquid_dT = 0.0;
      }

      // Apply max temperature change limit from config
      double maxDT = massTransferConfig.getMaxTemperatureChangePerNode();
      gas_dT = Math.max(-maxDT, Math.min(maxDT, gas_dT));
      liquid_dT = Math.max(-maxDT, Math.min(maxDT, liquid_dT));

      // Calculate new temperatures
      double newGasTemp = gasTemp + gas_dT;
      double newLiquidTemp = liquidTemp + liquid_dT;

      // Physical limits: cannot cool below ambient
      newGasTemp = Math.max(ambientTemp, newGasTemp);
      newLiquidTemp = Math.max(ambientTemp, newLiquidTemp);

      // Set next node temperatures
      pipe.getNode(i + 1).getBulkSystem().getPhase(0).setTemperature(newGasTemp);
      pipe.getNode(i + 1).getBulkSystem().getPhase(1).setTemperature(newLiquidTemp);

      // ========================================================================
      // ENHANCED MASS TRANSFER CALCULATION
      // ========================================================================
      // Calculate total system moles for relative thresholds
      double totalSystemMoles = pipe.getNode(i).getBulkSystem().getTotalNumberOfMoles();
      double minMolesThreshold = Math.max(massTransferConfig.getAbsoluteMinMoles(),
          totalSystemMoles * massTransferConfig.getMinMolesFraction());

      SystemInterface fluid = pipe.getNode(i).getBulkSystem();
      boolean dispersedPhasePresent = fluid.getPhase(0).getNumberOfMolesInPhase() > minMolesThreshold;
      SystemInterface equilibrium = steadyBubbleFlow && dispersedPhasePresent
          ? localFilmEquilibrium(fluid, numComponents)
          : null;

      // Calculate and apply mass transfer from this node
      for (int componentNumber = 0; componentNumber < numComponents; componentNumber++) {
        double transferToLiquid = pipe.getNode(i).getFluidBoundary().getInterphaseMolarFlux(componentNumber)
            * pipe.getNode(i).getInterphaseContactArea();

        // Guard against NaN/Infinity from transport coefficient calculations
        if (!Double.isFinite(transferToLiquid)) {
          transferToLiquid = 0.0;
        }

        // Get transfer limits from configuration
        double maxFractionBidir = massTransferConfig.getMaxTransferFractionBidirectional();
        double maxFractionDir = massTransferConfig.getMaxTransferFractionDirectional();
        double maxPhaseDepletion = massTransferConfig.getMaxPhaseDepletionPerNode();

        // Handle transfer based on mass transfer mode
        if (transferToLiquid > 0.0) {
          // Positive flux = dissolution (gas to liquid)
          if (massTransferMode == MassTransferMode.EVAPORATION_ONLY) {
            transferToLiquid = 0.0; // Skip dissolution in evaporation-only mode
          } else {
            // Limit to available gas moles
            double availableInGas = pipe.getNode(i).getBulkSystem().getPhase(0).getComponent(componentNumber)
                .getNumberOfMolesInPhase();

            // Adaptive limiting if enabled
            double maxFraction = (massTransferMode == MassTransferMode.BIDIRECTIONAL) ? maxFractionBidir
                : maxFractionDir;

            if (massTransferConfig.isUseAdaptiveLimiting()) {
              // Courant-like condition: limit based on residence time
              double localGasVelocity = Math.max(pipe.getNode(i).getVelocity(0), 0.01);
              double residenceTime = nodeLength / localGasVelocity;
              double adaptiveFactor = Math.min(1.0, residenceTime * 10.0); // Scale
                                                                           // with
                                                                           // residence
              maxFraction = maxFraction * adaptiveFactor;
            }

            // Apply phase depletion limit for complete dissolution
            double totalGasPhase = pipe.getNode(i).getBulkSystem().getPhase(0).getNumberOfMolesInPhase();
            if (totalGasPhase > minMolesThreshold) {
              double depletionLimit = maxPhaseDepletion * availableInGas;
              transferToLiquid = Math.min(transferToLiquid,
                  Math.min(maxFraction * Math.max(0.0, availableInGas), depletionLimit));
            } else if (massTransferConfig.isAllowPhaseDisappearance()) {
              // Phase nearly depleted - allow complete transfer
              transferToLiquid = Math.min(transferToLiquid, availableInGas);
            }
          }
        } else if (transferToLiquid < 0.0) {
          // Negative flux = evaporation (liquid to gas)
          if (massTransferMode == MassTransferMode.DISSOLUTION_ONLY) {
            transferToLiquid = 0.0; // Skip evaporation in dissolution-only mode
          } else {
            // Limit to available liquid moles
            double availableInLiquid = pipe.getNode(i).getBulkSystem().getPhase(1).getComponent(componentNumber)
                .getNumberOfMolesInPhase();

            // Adaptive limiting if enabled
            double maxFraction = (massTransferMode == MassTransferMode.BIDIRECTIONAL) ? maxFractionBidir
                : maxFractionDir;

            if (massTransferConfig.isUseAdaptiveLimiting()) {
              // Courant-like condition: limit based on residence time
              double localLiquidVelocity = Math.max(pipe.getNode(i).getVelocity(1), 0.001);
              double residenceTime = nodeLength / localLiquidVelocity;
              double adaptiveFactor = Math.min(1.0, residenceTime * 10.0);
              maxFraction = maxFraction * adaptiveFactor;
            }

            // Apply phase depletion limit for complete evaporation
            double totalLiquidPhase = pipe.getNode(i).getBulkSystem().getPhase(1).getNumberOfMolesInPhase();
            if (totalLiquidPhase > minMolesThreshold) {
              double depletionLimit = maxPhaseDepletion * availableInLiquid;
              transferToLiquid = -Math.min(-transferToLiquid,
                  Math.min(maxFraction * Math.max(0.0, availableInLiquid), depletionLimit));
            } else if (massTransferConfig.isAllowPhaseDisappearance()) {
              // Phase nearly depleted - allow complete evaporation
              transferToLiquid = -Math.min(-transferToLiquid, availableInLiquid);
            }
          }
        }

        if (steadyBubbleFlow) {
          transferToLiquid = dispersedPhasePresent
              ? limitFilmTransfer(fluid, componentNumber, transferToLiquid, equilibrium, minMolesThreshold)
              : 0.0;
        }

        // Apply mass transfer: gas loses, liquid gains
        pipe.getNode(i).getBulkSystem().getPhases()[0].addMoles(componentNumber, -transferToLiquid);
        pipe.getNode(i).getBulkSystem().getPhases()[1].addMoles(componentNumber, transferToLiquid);

        // Track cumulative transfer for diagnostics
        if (massTransferConfig.isEnableDiagnostics() && cumulativeMassTransfer != null) {
          cumulativeMassTransfer[i][componentNumber] += transferToLiquid;
        }
      }

      if (!steadyBubbleFlow) {
        floorComponentMoles(i, numComponents);
      }

      // Track phase presence for diagnostics
      if (massTransferConfig.isEnableDiagnostics() && phasePresent != null) {
        double gasPhaseMoles = pipe.getNode(i).getBulkSystem().getPhase(0).getNumberOfMolesInPhase();
        double liquidPhaseMoles = pipe.getNode(i).getBulkSystem().getPhase(1).getNumberOfMolesInPhase();
        phasePresent[i] = (gasPhaseMoles > minMolesThreshold && liquidPhaseMoles > minMolesThreshold);
      }

      // Re-init after applying transfer so phaseFraction reflects new state
      pipe.getNode(i).getBulkSystem().initBeta();
      pipe.getNode(i).getBulkSystem().init_x_y();
      try {
        pipe.getNode(i).initFlowCalc();
      } catch (Exception e) {
        logger.debug("Node {} post-transfer flow calc failed", i);
      }
    }

    // Handle last node - copy from previous node
    int lastNode = numberOfNodes - 1;
    for (int phase = 0; phase < 2; phase++) {
      for (int comp = 0; comp < numComponents; comp++) {
        double prevMoles = pipe.getNode(lastNode - 1).getBulkSystem().getPhase(phase).getComponent(comp)
            .getNumberOfMolesInPhase();
        double currMoles = pipe.getNode(lastNode).getBulkSystem().getPhase(phase).getComponent(comp)
            .getNumberOfMolesInPhase();
        double delta = prevMoles - currMoles;
        if (Math.abs(delta) > 1e-20) {
          pipe.getNode(lastNode).getBulkSystem().getPhases()[phase].addMoles(comp, delta);
        }
      }
    }

    if (steadyBubbleFlow) {
      updateNodePressureFromMomentumBalance(lastNode, true);
    }

    // Save temperature before init(3) - temperature was set during loop
    double savedLastGasTemp = pipe.getNode(lastNode).getBulkSystem().getPhase(0).getTemperature();
    double savedLastLiqTemp = pipe.getNode(lastNode).getBulkSystem().getPhase(1).getTemperature();

    pipe.getNode(lastNode).getBulkSystem().initBeta();
    pipe.getNode(lastNode).getBulkSystem().init_x_y();
    try {
      pipe.getNode(lastNode).getBulkSystem().init(3);
    } catch (Exception e) {
      try {
        pipe.getNode(lastNode).getBulkSystem().init(1);
      } catch (Exception e2) {
        logger.debug("Last node thermo init failed, keeping previous state");
      }
    }

    // Restore temperature after init
    pipe.getNode(lastNode).getBulkSystem().getPhase(0).setTemperature(savedLastGasTemp);
    pipe.getNode(lastNode).getBulkSystem().getPhase(1).setTemperature(savedLastLiqTemp);

    try {
      pipe.getNode(lastNode).initFlowCalc();
      pipe.getNode(lastNode).calcFluxes();
    } catch (Exception e) {
      logger.debug("Last node flow calc failed");
    }
  }

  private void floorComponentMoles(int node, int numComponents) {
    double minMoles = massTransferConfig.getAbsoluteMinMoles();
    SystemInterface fluid = pipe.getNode(node).getBulkSystem();
    for (int phase = 0; phase < 2; phase++) {
      for (int comp = 0; comp < numComponents; comp++) {
        double moles = fluid.getPhase(phase).getComponent(comp).getNumberOfMolesInPhase();
        if (moles < minMoles) {
          fluid.getPhase(phase).addMoles(comp, minMoles - moles);
        }
      }
    }
  }

  /**
   * Calculates a local transfer bound at the continuous liquid temperature and local pressure. The flash operates on a
   * copy and leaves the finite-rate phase split in the pipe node intact.
   *
   * @param fluid local fluid with separate phase flows
   * @param numComponents number of components
   * @return flashed reference fluid
   */
  private SystemInterface localFilmEquilibrium(SystemInterface fluid, int numComponents) {
    double[] feed = new double[numComponents];
    for (int comp = 0; comp < numComponents; comp++) {
      feed[comp] = fluid.getPhase(0).getComponent(comp).getNumberOfMolesInPhase()
          + fluid.getPhase(1).getComponent(comp).getNumberOfMolesInPhase();
    }
    SystemInterface equilibrium = fluid.clone();
    equilibrium.setMolarFlowRates(feed);
    equilibrium.setTemperature(fluid.getTemperature(1));
    new ThermodynamicOperations(equilibrium).TPflash();
    return equilibrium;
  }

  /**
   * Bound a signed film rate by donor availability and distance to the local equilibrium split.
   *
   * @param fluid current phase inventories
   * @param comp component index
   * @param transferToLiquid proposed flow into the liquid in mol/s
   * @param equilibrium equilibrium reference at the local pressure
   * @param floor minimum donor inventory in mol/s
   * @return permitted flow into the liquid in mol/s
   */
  private double limitFilmTransfer(SystemInterface fluid, int comp, double transferToLiquid,
      SystemInterface equilibrium, double floor) {
    double gasMoles = fluid.getPhase(0).getComponent(comp).getNumberOfMolesInPhase();
    double liquidMoles = fluid.getPhase(1).getComponent(comp).getNumberOfMolesInPhase();
    double equilibriumGasMoles = equilibrium.hasPhaseType(PhaseType.GAS)
        ? equilibrium.getPhase(PhaseType.GAS).getComponent(comp).getNumberOfMolesInPhase()
        : 0.0;
    double equilibriumTransfer = gasMoles - equilibriumGasMoles;
    if (transferToLiquid > 0.0) {
      return Math.min(transferToLiquid, Math.max(0.0, Math.min(equilibriumTransfer, gasMoles - floor)));
    }
    return Math.max(transferToLiquid, Math.min(0.0, Math.max(equilibriumTransfer, floor - liquidMoles)));
  }

  /**
   * initMatrix.
   */
  public void initMatrix() {
    for (int i = 0; i < numberOfNodes; i++) {
      pipe.getNode(i).init();
      double enthalpy0 = pipe.getNode(i).getBulkSystem().getPhases()[0].getEnthalpy()
          / pipe.getNode(i).getBulkSystem().getPhases()[0].getNumberOfMolesInPhase()
          / pipe.getNode(i).getBulkSystem().getPhases()[0].getMolarMass();
      double enthalpy1 = pipe.getNode(i).getBulkSystem().getPhases()[1].getEnthalpy()
          / pipe.getNode(i).getBulkSystem().getPhases()[1].getNumberOfMolesInPhase()
          / pipe.getNode(i).getBulkSystem().getPhases()[1].getMolarMass();

      solMatrix[0].set(i, 0, pipe.getNode(i).getVelocityIn(0).doubleValue());
      solMatrix[1].set(i, 0, pipe.getNode(i).getVelocityIn(1).doubleValue());

      sol3Matrix[0].set(i, 0, enthalpy0);
      sol3Matrix[1].set(i, 0, enthalpy1);

      solPhaseConsMatrix[0].set(i, 0,
          pipe.getNode(i).getBulkSystem().getPhases()[0].getPhysicalProperties().getDensity());
      solPhaseConsMatrix[1].set(i, 0, pipe.getNode(i).getPhaseFraction(1));

      for (int phaseNum = 0; phaseNum < 2; phaseNum++) {
        for (int j = 0; j < pipe.getNode(i).getBulkSystem().getPhases()[0].getNumberOfComponents(); j++) {
          solMolFracMatrix[phaseNum][j].set(i, 0,
              pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getComponent(j).getx()
                  * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getComponent(j).getMolarMass()
                  / pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getMolarMass());
        }
      }
    }
  }

  /**
   * initPressure.
   *
   * @param phaseNum a int
   */
  public void initPressure(int phaseNum) {
    final double relaxation = 0.2;
    final double maxStepBar = 10.0;
    final double minPressureBar = 1e-3;
    for (int i = 0; i < numberOfNodes; i++) {
      pipe.getNode(i).init();
      double dPdrho = pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getdPdrho();
      double dRho = diffMatrix.get(i, 0);
      double deltaPBar = relaxation * dPdrho * dRho * 1e-5;
      if (!Double.isFinite(deltaPBar)) {
        deltaPBar = 0.0;
      } else if (deltaPBar > maxStepBar) {
        deltaPBar = maxStepBar;
      } else if (deltaPBar < -maxStepBar) {
        deltaPBar = -maxStepBar;
      }
      double newPressure = pipe.getNode(i).getBulkSystem().getPressure() + deltaPBar;
      if (!Double.isFinite(newPressure) || newPressure < minPressureBar) {
        newPressure = minPressureBar;
      }
      pipe.getNode(i).getBulkSystem().setPressure(newPressure);
      pipe.getNode(i).init();
    }
  }

  /**
   * Updates the pressure profile along the pipe using a simple integrated momentum balance.
   *
   * <p>
   * This avoids solving a separate density-based "pressure" equation that can otherwise keep the pressure nearly
   * constant in steady-state runs. Handles both single-phase and two-phase flows.
   * </p>
   */
  private void updatePressureFromMomentumBalance() {
    for (int i = 1; i < numberOfNodes; i++) {
      updateNodePressureFromMomentumBalance(i, false);
      pipe.getNode(i).initFlowCalc();
      pipe.getNode(i).init();
    }
  }

  private void updateNodePressureFromMomentumBalance(int i, boolean continuousLiquid) {
    final double minPressureBar = 1e-3;
    double dz = pipe.getNode(i).getVerticalPositionOfNode() - pipe.getNode(i - 1).getVerticalPositionOfNode();
    double dx = usesSteadyVerticalMarch() ? dz : pipe.getNode(i - 1).getGeometry().getNodeLength();
    double diameter = pipe.getNode(i - 1).getGeometry().getDiameter();
    double circumference = pipe.getNode(i - 1).getGeometry().getCircumference();

    double dpFricPa = 0.0;
    double rhoMix = 0.0;

    SystemInterface upstreamFluid = pipe.getNode(i - 1).getBulkSystem();
    upstreamFluid.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    int numPhases = upstreamFluid.getNumberOfPhases();

    if (numPhases < 2) {
      // Single-phase flow - use simple Darcy-Weisbach friction
      upstreamFluid.initPhysicalProperties(PhysicalPropertyType.DYNAMIC_VISCOSITY);
      int phaseNum = 0; // Only phase 0 exists
      double rho = upstreamFluid.getPhase(phaseNum).getPhysicalProperties().getDensity();
      double vel = pipe.getNode(i - 1).getVelocity(phaseNum);
      double viscosity = upstreamFluid.getPhase(phaseNum).getPhysicalProperties().getViscosity();
      rhoMix = rho;

      // Calculate friction factor using Haaland equation for turbulent flow
      double Re = rho * Math.abs(vel) * diameter / viscosity;
      double roughness = 1e-5; // Default pipe roughness in meters
      double f;
      if (Re < 2300) {
        // Laminar flow
        f = (Re > 0) ? 64.0 / Re : 0.0;
      } else {
        // Turbulent flow - Haaland equation
        double term = -1.8 * Math.log10(Math.pow(roughness / diameter / 3.7, 1.11) + 6.9 / Re);
        f = (term != 0) ? 1.0 / (term * term) : 0.01;
      }

      if (Double.isFinite(diameter) && diameter > 1e-20) {
        dpFricPa = f * rho * vel * Math.abs(vel) / diameter / 2.0 * dx;
      }
    } else {
      // Two-phase flow - use phase-weighted friction
      for (int phaseNum = 0; phaseNum < 2; phaseNum++) {
        double rho = upstreamFluid.getPhase(phaseNum).getPhysicalProperties().getDensity();
        double vel = pipe.getNode(i - 1).getVelocity(phaseNum);
        double f = pipe.getNode(i - 1).getWallFrictionFactor(phaseNum);
        double alpha = pipe.getNode(i - 1).getPhaseFraction(phaseNum);
        rhoMix += alpha * rho;

        if (Double.isFinite(circumference) && circumference > 1e-20 && Double.isFinite(diameter) && diameter > 1e-20
            && (!continuousLiquid || phaseNum == 1)) {
          double wallContactRatio = continuousLiquid ? 1.0
              : pipe.getNode(i - 1).getWallContactLength(phaseNum) / circumference;
          dpFricPa += wallContactRatio * f * rho * vel * vel / diameter / 2.0 * dx;
        }
      }
    }

    double dpGravPa = rhoMix * gravity * dz;
    double upstreamPbar = upstreamFluid.getPressure();
    double newPbar = upstreamPbar - (dpFricPa + dpGravPa) / 1e5;

    if ((!Double.isFinite(newPbar) || newPbar <= minPressureBar) && !dynamic && dz > 0.0
        && pipe.getNode(0).getFluidBoundary() instanceof NonEquilibriumFluidBoundary) {
      throw new IllegalStateException("Vertical upflow pressure at node " + i + " would be " + newPbar + " bara from "
          + upstreamPbar + " bara. Check inlet pressure, lift rate and elevation.");
    }
    if (!Double.isFinite(newPbar)) {
      newPbar = upstreamPbar;
    } else if (newPbar < minPressureBar) {
      newPbar = minPressureBar;
    }

    pipe.getNode(i).getBulkSystem().setPressure(newPbar);
  }

  /**
   * initVelocity.
   *
   * @param phase a int
   */
  public void initVelocity(int phase) {
    final double relaxation = 0.2;
    final double minVelocity = 0.0;
    final double maxVelocity = 1.0e4;
    for (int i = 0; i < numberOfNodes; i++) {
      double current = pipe.getNode(i).getVelocityIn(phase).doubleValue();
      double target = solMatrix[phase].get(i, 0);
      double updated = current;
      if (Double.isFinite(current) && Double.isFinite(target)) {
        updated = current + relaxation * (target - current);
      }
      if (!Double.isFinite(updated)) {
        updated = current;
      }
      if (updated < minVelocity) {
        updated = minVelocity;
      } else if (updated > maxVelocity) {
        updated = maxVelocity;
      }
      pipe.getNode(i).setVelocityIn(phase, updated);
    }

    for (int i = 0; i < numberOfNodes; i++) {
      double meanVelocity = pipe.getNode(i).getVelocityIn(phase).doubleValue();
      if (!Double.isFinite(meanVelocity) || meanVelocity < minVelocity) {
        meanVelocity = minVelocity;
      } else if (meanVelocity > maxVelocity) {
        meanVelocity = maxVelocity;
      }
      pipe.getNode(i).setVelocity(phase, meanVelocity);
      pipe.getNode(i).init();
    }
  }

  /**
   * initTemperature.
   *
   * @param phaseNum a int
   */
  public void initTemperature(int phaseNum) {
    final double relaxation = 0.2;
    final double maxStepK = 20.0;
    final double minTempK = 50.0;
    final double maxTempK = 5000.0;
    for (int i = 0; i < numberOfNodes; i++) {
      pipe.getNode(i).init();
      double cpMass = pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getCp()
          / pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getNumberOfMolesInPhase()
          / pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getMolarMass();
      double dH = diffMatrix.get(i, 0);
      double deltaT = 0.0;
      if (Double.isFinite(cpMass) && cpMass > 1e-12 && Double.isFinite(dH)) {
        deltaT = relaxation * dH / cpMass;
        if (deltaT > maxStepK) {
          deltaT = maxStepK;
        } else if (deltaT < -maxStepK) {
          deltaT = -maxStepK;
        }
      }
      double newTemp = pipe.getNode(i).getBulkSystem().getTemperature(phaseNum) + deltaT;
      if (!Double.isFinite(newTemp)) {
        newTemp = pipe.getNode(i).getBulkSystem().getTemperature(phaseNum);
      } else if (newTemp < minTempK) {
        newTemp = minTempK;
      } else if (newTemp > maxTempK) {
        newTemp = maxTempK;
      }
      pipe.getNode(i).getBulkSystem().setTemperature(newTemp, phaseNum);
      pipe.getNode(i).init();
    }
  }

  /**
   * Check for phase transitions at each node by performing TPflash. Returns the maximum number of phases found across
   * all nodes. If a new phase is detected, the node is re-initialized for two-phase flow.
   *
   * @return maximum number of phases found (1 or 2)
   */
  public int checkPhaseTransitions() {
    int maxPhases = 1;
    for (int i = 0; i < numberOfNodes; i++) {
      neqsim.thermo.system.SystemInterface nodeSystem = pipe.getNode(i).getBulkSystem();
      int prevPhases = nodeSystem.getNumberOfPhases();

      // Perform TPflash to check for phase formation
      neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          nodeSystem);
      ops.TPflash();

      int newPhases = nodeSystem.getNumberOfPhases();
      if (newPhases > maxPhases) {
        maxPhases = newPhases;
      }

      // If a new phase formed, reinitialize the node for two-phase calculations
      if (newPhases > prevPhases) {
        nodeSystem.initPhysicalProperties();
        pipe.getNode(i).init();
      }
    }
    return Math.min(maxPhases, 2);
  }

  /**
   * initPhaseFraction.
   *
   * @param phase a int
   */
  public void initPhaseFraction(int phase) {
    final double relaxation = 0.2;
    final double minFraction = 1.0e-12;
    final double maxFraction = 1.0 - minFraction;
    for (int i = 0; i < numberOfNodes; i++) {
      double current = pipe.getNode(i).getPhaseFraction(phase);
      double delta = diffMatrix.get(i, 0);
      double updated = current;
      if (Double.isFinite(current) && Double.isFinite(delta)) {
        updated = current + relaxation * delta;
      }
      if (!Double.isFinite(updated)) {
        updated = current;
      }
      if (updated < minFraction) {
        updated = minFraction;
      } else if (updated > maxFraction) {
        updated = maxFraction;
      }
      pipe.getNode(i).setPhaseFraction(phase, updated);
      // Set the complementary phase fraction (the OTHER phase)
      int otherPhase = (phase == 0) ? 1 : 0;
      pipe.getNode(i).setPhaseFraction(otherPhase, 1.0 - updated);
      pipe.getNode(i).init();
    }
  }

  /**
   * initComposition.
   *
   * @param phaseNum a int
   * @param comp a int
   */
  public void initComposition(int phaseNum, int comp) {
    for (int j = 0; j < numberOfNodes; j++) {
      if ((pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponents()[comp].getx()
          + diffMatrix.get(j, 0) * pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getMolarMass()
              / pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponents()[comp].getMolarMass()) > 1.0) {
        pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponents()[comp].setx(1.0 - 1e-30);
      } else if (pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponents()[comp].getx()
          + diffMatrix.get(j, 0) * pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getMolarMass()
              / pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponents()[comp].getMolarMass() < 0.0) {
        pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponents()[comp].setx(1e-30);
      } else {
        pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponents()[comp]
            .setx(pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponents()[comp].getx()
                + diffMatrix.get(j, 0) * pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getMolarMass()
                    / pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponents()[comp].getMolarMass());
        // pipe.getNode(j).getBulkSystem().getPhases()[0].getComponent(p).getx()
        // + 0.5*diff4Matrix[p].get(j,0));
      }

      double xSum = 0.0;
      for (int i = 0; i < pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getNumberOfComponents() - 1; i++) {
        xSum += pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getComponent(i).getx();
      }

      pipe.getNode(j).getBulkSystem().getPhase(phaseNum)
          .getComponents()[pipe.getNode(j).getBulkSystem().getPhase(phaseNum).getNumberOfComponents() - 1]
          .setx(1.0 - xSum);
      pipe.getNode(j).init();
    }
  }

  /**
   * setMassConservationMatrix.
   *
   * @param phaseNum a int
   */
  public void setMassConservationMatrix(int phaseNum) {
    if (!dynamic) {
      double SU = 0;
      a[0] = 0;
      b[0] = 1.0;
      c[0] = 0;
      SU = pipe.getNode(0).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity();
      r[0] = SU;
    } else {
      // double Ae = pipe.getNode(0).getArea(phase);
      // double Aw = pipe.getNode(0).getArea(phase);
      // double Fw = pipe.getNode(0).getVelocityIn(phase).doubleValue() * Aw;
      // double Fe = oldVelocity[phase][0] * Ae;
      // System.out.println("new- old : " +
      // (pipe.getNode(0).getVelocityIn().doubleValue() - oldVelocity[0]));
      oldMass[phaseNum][0] = 1.0 / timeStep * pipe.getNode(0).getGeometry().getArea()
          * pipe.getNode(0).getGeometry().getNodeLength();

      a[0] = 0.0; // Math.max(Fw,0);
      c[0] = 1.0; // Math.max(-Fe,0);
      b[0] = 1.0; // a[0] + c[0] + (Fe - Fw) + oldMass[0];
      r[0] = 0.0; // oldMass[0]*oldDensity[0];

      // setter ligningen paa rett form
      a[0] = -a[0];
      c[0] = -c[0];
    }

    for (int i = 1; i < numberOfNodes - 1; i++) {
      double Ae = pipe.getNode(i).getArea(phaseNum);
      double Aw = pipe.getNode(i - 1).getArea(phaseNum);
      double Fe = pipe.getNode(i).getVelocityOut(phaseNum).doubleValue() * Ae;
      double Fw = pipe.getNode(i).getVelocityIn(phaseNum).doubleValue() * Aw;

      if (dynamic) {
        oldMass[phaseNum][i] = 1.0 / timeStep * pipe.getNode(i).getArea(phaseNum)
            * pipe.getNode(i).getGeometry().getNodeLength();
      } else {
        oldMass[phaseNum][i] = 0.0;
      }

      a[i] = Math.max(Fw, 0);
      c[i] = Math.max(-Fe, 0);
      b[i] = a[i] + c[i] + (Fe - Fw) + oldMass[phaseNum][i];
      r[i] = oldMass[phaseNum][i] * oldDensity[phaseNum][i];

      // setter ligningen paa rett form
      a[i] = -a[i];
      c[i] = -c[i];
    }

    int i = numberOfNodes - 1;
    // double Ae = pipe.getNode(i).getArea(phase);
    // double Aw = pipe.getNode(i - 1).getArea(phase);

    // double Fe = pipe.getNode(i).getVelocity(phase) * Ae;
    // double Fw = pipe.getNode(i).getVelocityIn(phase).doubleValue() * Aw;

    if (dynamic) {
      oldMass[phaseNum][i] = 1.0 / timeStep * pipe.getNode(i).getArea(phaseNum)
          * pipe.getNode(i).getGeometry().getNodeLength();
    } else {
      oldMass[phaseNum][i] = 0.0;
    }

    a[i] = 1; // Math.max(Fw,0);
    c[i] = 0; // Math.max(-Fe,0);
    b[i] = 1; // a[i] + c[i] + (Fe - Fw) + oldMass[phase][i];
    r[i] = 0; // oldMass[phase][i]*oldDensity[phase][i];
    // setter ligningen paa rett form
    a[i] = -a[i];
    c[i] = -c[i];
  }

  /**
   * setPhaseFractionMatrix.
   *
   * @param phaseNum a int
   */
  public void setPhaseFractionMatrix(int phaseNum) {
    if (!dynamic) {
      double SU = 0;
      a[0] = 0;
      b[0] = 1.0;
      c[0] = 0;
      SU = pipe.getNode(0).getPhaseFraction(phaseNum);
      r[0] = SU;
    } else {
      // double Ae = pipe.getNode(0).getGeometry().getArea();
      // double Aw = pipe.getNode(0).getGeometry().getArea();
      // double Fw = pipe.getNode(0).getVelocityIn(phase).doubleValue() * Aw;
      // double Fe = oldVelocity[phase][0] * Ae;
      // System.out.println("new- old : " +
      // (pipe.getNode(0).getVelocityIn().doubleValue() - oldVelocity[0]));
      oldMass[phaseNum][0] = 1.0 / timeStep * pipe.getNode(0).getGeometry().getArea()
          * pipe.getNode(0).getGeometry().getNodeLength();

      a[0] = 0.0; // Math.max(Fw,0);
      c[0] = 1.0; // Math.max(-Fe,0);
      b[0] = 1.0; // a[0] + c[0] + (Fe - Fw) + oldMass[0];
      r[0] = 0.0; // oldMass[0]*oldDensity[0];

      // setter ligningen paa rett form
      a[0] = -a[0];
      c[0] = -c[0];
    }

    for (int i = 1; i < numberOfNodes - 1; i++) {
      double Ae = pipe.getNode(i).getGeometry().getArea();
      double Aw = pipe.getNode(i - 1).getGeometry().getArea();
      double Fe = pipe.getNode(i).getVelocityOut(phaseNum).doubleValue() * Ae
          * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity();
      double Fw = pipe.getNode(i).getVelocityIn(phaseNum).doubleValue() * Aw
          * pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity();

      if (dynamic) {
        oldMass[phaseNum][i] = 1.0 / timeStep * pipe.getNode(i).getGeometry().getArea()
            * pipe.getNode(i).getGeometry().getNodeLength();
      } else {
        oldMass[phaseNum][i] = 0.0;
      }

      a[i] = Math.max(Fw, 0);
      c[i] = Math.max(-Fe, 0);
      b[i] = a[i] + c[i] + (Fe - Fw) + oldMass[phaseNum][i];
      r[i] = oldMass[phaseNum][i] * oldDensity[phaseNum][i];

      // setter ligningen paa rett form
      a[i] = -a[i];
      c[i] = -c[i];
    }

    int i = numberOfNodes - 1;
    double Ae = pipe.getNode(i).getGeometry().getArea();
    double Aw = pipe.getNode(i - 1).getGeometry().getArea();

    double Fe = pipe.getNode(i).getVelocity(phaseNum) * Ae
        * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity();
    double Fw = pipe.getNode(i).getVelocityIn(phaseNum).doubleValue() * Aw
        * pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity();

    if (dynamic) {
      oldMass[phaseNum][i] = 1.0 / timeStep * pipe.getNode(i).getGeometry().getArea()
          * pipe.getNode(i).getGeometry().getNodeLength();
    } else {
      oldMass[phaseNum][i] = 0.0;
    }

    a[i] = Math.max(Fw, 0);
    c[i] = Math.max(-Fe, 0);
    b[i] = a[i] + c[i] + (Fe - Fw) + oldMass[phaseNum][i];
    r[i] = oldMass[phaseNum][i] * oldDensity[phaseNum][i];
    // setter ligningen paa rett form
    a[i] = -a[i];
    c[i] = -c[i];
  }

  /**
   * setImpulsMatrixTDMA.
   *
   * @param phaseNum a int
   */
  public void setImpulsMatrixTDMA(int phaseNum) {
    double sign = (phaseNum == 0) ? 1.0 : -1.0;
    double SU = 0.0;
    double SP = 0.0;
    double Fw = 0.0;

    double Fe = 0.0;
    pipe.getNode(0).initFlowCalc();
    pipe.getNode(0).init();
    pipe.getNode(0).setVelocityIn(phaseNum, pipe.getNode(0).getVelocity(phaseNum));

    a[0] = 0;
    b[0] = 1.0;
    c[0] = 0;

    r[0] = pipe.getNode(0).getVelocityIn(phaseNum).doubleValue();

    a[1] = 0;
    b[1] = 1.0;
    c[1] = 0;

    r[1] = pipe.getNode(0).getVelocityIn(phaseNum).doubleValue();

    for (int i = 2; i < numberOfNodes - 1; i++) {
      double Ae = pipe.getNode(i).getArea(phaseNum);
      double Aw = pipe.getNode(i - 1).getArea(phaseNum);
      double Amean = pipe.getNode(i - 1).getArea(phaseNum);
      double meanFrik = pipe.getNode(i - 1).getWallFrictionFactor(phaseNum);
      double meanDensity = pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity();
      double oldMeanDensity = oldDensity[phaseNum][i];
      double meanVelocity = pipe.getNode(i - 1).getVelocity(phaseNum);
      double vertposchange = pipe.getNode(i).getVerticalPositionOfNode()
          - pipe.getNode(i - 1).getVerticalPositionOfNode();
      double nodeLength = pipe.getNode(i - 1).getGeometry().getNodeLength();
      double interfaceFricition = pipe.getNode(i - 1).getInterPhaseFrictionFactor();
      // System.out.println(" dif: " +
      // (-pipe.getNode(i-1).getWallContactLength(phase)
      // * nodeLength* meanDensity *
      // meanFrik*Math.abs(meanVelocity)*meanVelocity/8.0
      // - pipe.getNode(i-1).getInterphaseContactLength(0)*nodeLength* meanDensity
      // *
      // interfaceFricition*Math.abs(pipe.getNode(i).getVelocity(0) -
      // pipe.getNode(i).getVelocity(1))*(pipe.getNode(i).getVelocity(0) -
      // pipe.getNode(i).getVelocity(1))/8.0*sign));
      SU = -Amean * (pipe.getNode(i).getBulkSystem().getPressure() - pipe.getNode(i - 1).getBulkSystem().getPressure())
          * 1e5
          - Amean * gravity * meanDensity * vertposchange
          + pipe.getNode(i - 1).getWallContactLength(phaseNum) * nodeLength * meanDensity * meanFrik
              * Math.abs(meanVelocity) * meanVelocity / 8.0
          - pipe.getNode(i - 1).getInterphaseContactLength(0) * nodeLength * meanDensity * interfaceFricition
              * Math.abs(pipe.getNode(i).getVelocity(0) - pipe.getNode(i).getVelocity(1))
              * (pipe.getNode(i).getVelocity(0) - pipe.getNode(i).getVelocity(1)) / 8.0 * sign;
      // System.out.println("su " + SU);
      SP = -pipe.getNode(i - 1).getWallContactLength(phaseNum) * nodeLength * meanDensity * meanFrik * meanVelocity
          / 4.0;
      Fw = Aw * pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
          * pipe.getNode(i - 1).getVelocity(phaseNum);
      Fe = Ae * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
          * pipe.getNode(i).getVelocity(phaseNum);

      if (dynamic) {
        oldImpuls[phaseNum][i] = 1.0 / timeStep * oldMeanDensity * nodeLength * Amean;
      } else {
        oldImpuls[phaseNum][i] = 0.0;
      }

      a[i] = Math.max(Fw, 0);
      c[i] = Math.max(-Fe, 0); // - Fe/2.0;
      b[i] = a[i] + c[i] + (Fe - Fw) - SP + oldImpuls[phaseNum][i];
      r[i] = SU + oldImpuls[phaseNum][i] * oldVelocity[phaseNum][i];
      // setter ligningen paa rett form
      a[i] = -a[i];
      c[i] = -c[i];
    }

    int i = numberOfNodes - 1;
    double Ae = pipe.getNode(i - 1).getArea(phaseNum);
    double Aw = pipe.getNode(i - 1).getArea(phaseNum);
    double Amean = pipe.getNode(i - 1).getArea(phaseNum);
    // double meanDiameter = pipe.getNode(i - 1).getGeometry().getDiameter();
    double meanFrik = pipe.getNode(i - 1).getWallFrictionFactor(phaseNum);
    double meanDensity = pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity();
    double oldMeanDensity = oldDensity[phaseNum][i];
    double meanVelocity = pipe.getNode(i - 1).getVelocity(phaseNum);
    double vertposchange = pipe.getNode(i).getVerticalPositionOfNode()
        - pipe.getNode(i - 1).getVerticalPositionOfNode();
    double nodeLength = pipe.getNode(i - 1).getGeometry().getNodeLength();
    double interfaceFricition = pipe.getNode(i - 1).getInterPhaseFrictionFactor();

    SU = -Amean * (pipe.getNode(i).getBulkSystem().getPressure() - pipe.getNode(i - 1).getBulkSystem().getPressure())
        * 1e5
        - Amean * gravity * meanDensity * vertposchange
        + pipe.getNode(i - 1).getWallContactLength(phaseNum) * nodeLength * meanDensity * meanFrik
            * Math.abs(meanVelocity) * meanVelocity / 8.0
        - pipe.getNode(i - 1).getInterphaseContactLength(0) * nodeLength * meanDensity * interfaceFricition
            * Math.abs(pipe.getNode(i).getVelocity(0) - pipe.getNode(i).getVelocity(1))
            * (pipe.getNode(i).getVelocity(0) - pipe.getNode(i).getVelocity(1)) / 8.0 * sign;
    SP = -pipe.getNode(i - 1).getWallContactLength(phaseNum) * nodeLength * meanDensity * meanFrik * meanVelocity / 4.0;
    Fw = Aw * pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
        * pipe.getNode(i).getVelocityIn(phaseNum).doubleValue();
    Fe = Ae * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
        * pipe.getNode(i).getVelocity(phaseNum);

    if (dynamic) {
      oldImpuls[phaseNum][i] = 1.0 / timeStep * oldMeanDensity * nodeLength * Amean;
    } else {
      oldImpuls[phaseNum][i] = 0.0;
    }

    a[i] = Math.max(Fw, 0);
    c[i] = Math.max(-Fe, 0);
    // if(dynamic){c[i] = - Fe/2.0; a[i] = Fw/2.0; }
    b[i] = a[i] + c[i] + (Fe - Fw) - SP + oldImpuls[phaseNum][i];
    r[i] = SU + oldImpuls[phaseNum][i] * oldVelocity[phaseNum][i];

    // setter ligningen paa rett form
    a[numberOfNodes - 1] = -a[numberOfNodes - 1];
    c[numberOfNodes - 1] = -c[numberOfNodes - 1];
  }

  /**
   * setEnergyMatrixTDMA.
   *
   * <p>
   * This method implements the energy conservation equation for two-phase pipe flow. The energy equation includes:
   * </p>
   * <ul>
   * <li>Convective enthalpy transport</li>
   * <li>Wall heat transfer (with proper heat transfer coefficient)</li>
   * <li>Interphase heat transfer</li>
   * <li>Joule-Thomson effect (temperature change due to pressure drop)</li>
   * <li>Latent heat from phase change (evaporation/condensation)</li>
   * <li>Gravitational potential energy changes</li>
   * </ul>
   *
   * @param phaseNum a int
   */
  public void setEnergyMatrixTDMA(int phaseNum) {
    double sign = (phaseNum == 0) ? 1.0 : -1.0;

    a[0] = 0;
    b[0] = 1.0;
    c[0] = 0;
    double SU = pipe.getNode(0).getBulkSystem().getPhase(phaseNum).getEnthalpy()
        / pipe.getNode(0).getBulkSystem().getPhase(phaseNum).getNumberOfMolesInPhase()
        / pipe.getNode(0).getBulkSystem().getPhase(phaseNum).getMolarMass();
    r[0] = SU;

    for (int i = 1; i < numberOfNodes - 1; i++) {
      double fe = pipe.getNode(i + 1).getGeometry().getNodeLength()
          / (pipe.getNode(i).getGeometry().getNodeLength() + pipe.getNode(i + 1).getGeometry().getNodeLength());
      double fw = pipe.getNode(i - 1).getGeometry().getNodeLength()
          / (pipe.getNode(i).getGeometry().getNodeLength() + pipe.getNode(i - 1).getGeometry().getNodeLength());
      double Ae = pipe.getNode(i).getArea(phaseNum);
      double Aw = pipe.getNode(i - 1).getArea(phaseNum);
      double vertposchange = (1 - fe)
          * (pipe.getNode(i + 1).getVerticalPositionOfNode() - pipe.getNode(i).getVerticalPositionOfNode())
          + (1 - fw) * (pipe.getNode(i).getVerticalPositionOfNode() - pipe.getNode(i - 1).getVerticalPositionOfNode());

      // Get proper wall heat transfer coefficient and surrounding temperature
      double wallHeatTransferCoeff = pipe.getNode(i).calcTotalHeatTransferCoefficient(phaseNum);
      double surroundingTemp = pipe.getNode(i).getGeometry().getSurroundingEnvironment().getTemperature();
      double phaseTemp = pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getTemperature();
      double nodeLength = pipe.getNode(i).getGeometry().getNodeLength();
      double diameter = pipe.getNode(i).getGeometry().getDiameter();

      // Calculate Joule-Thomson effect: dT = μ_JT * dP
      // Pressure gradient (Pa/m): dP/dx = (P[i+1] - P[i-1]) / (2 * nodeLength)
      double dPdx = (pipe.getNode(i + 1).getBulkSystem().getPressure()
          - pipe.getNode(i - 1).getBulkSystem().getPressure()) * 1e5
          / (pipe.getNode(i + 1).getGeometry().getNodeLength() + pipe.getNode(i - 1).getGeometry().getNodeLength());
      double jouleThomsonCoeff = pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getJouleThomsonCoefficient();
      // Joule-Thomson contribution to energy (J/kg): ρ * v * μ_JT * dP/dx * A * dx
      double jouleThomsonEnergy = pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getDensity()
          * pipe.getNode(i).getVelocity(phaseNum) * jouleThomsonCoeff * dPdx * pipe.getNode(i).getArea(phaseNum)
          * nodeLength;

      // Calculate latent heat from phase change (evaporation/condensation)
      // This is based on the interphase mass transfer rate and enthalpy of vaporization
      double latentHeatEnergy = 0.0;
      if (pipe.getNode(i).getFluidBoundary() != null) {
        // Sum latent heat contribution from all components
        for (int comp = 0; comp < pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getNumberOfComponents(); comp++) {
          double molarFlux = pipe.getNode(i).getFluidBoundary().getInterphaseMolarFlux(comp);
          // Enthalpy difference between gas and liquid phase for this component
          double gasMolesComp = pipe.getNode(i).getBulkSystem().getPhase(0).getComponent(comp)
              .getNumberOfMolesInPhase();
          double gasEnthalpy = (Math.abs(gasMolesComp) > 1e-30)
              ? pipe.getNode(i).getBulkSystem().getPhase(0).getComponent(comp)
                  .getEnthalpy(pipe.getNode(i).getBulkSystem().getPhase(0).getTemperature()) / gasMolesComp
              : 0.0;
          double liquidMolesComp = pipe.getNode(i).getBulkSystem().getPhase(1).getComponent(comp)
              .getNumberOfMolesInPhase();
          double liquidEnthalpy = (Math.abs(liquidMolesComp) > 1e-30)
              ? pipe.getNode(i).getBulkSystem().getPhase(1).getComponent(comp)
                  .getEnthalpy(pipe.getNode(i).getBulkSystem().getPhase(1).getTemperature()) / liquidMolesComp
              : 0.0;
          double enthalpyOfVaporization = gasEnthalpy - liquidEnthalpy;

          // Latent heat = mass flux * enthalpy of vaporization * contact area * residence
          // time
          double contactLength = pipe.getNode(i).getInterphaseContactLength(phaseNum);
          double residenceTime = nodeLength / Math.max(pipe.getNode(i).getVelocity(phaseNum), 1e-6);
          latentHeatEnergy += sign * molarFlux * enthalpyOfVaporization * contactLength * nodeLength * residenceTime;
        }
      }

      // Wall heat transfer: Q = U * A * (T_wall - T_fluid)
      // Using proper heat transfer coefficient and surrounding temperature
      double wallHeatFlux = pipe.getNode(i).getWallContactLength(phaseNum)
          / pipe.getNode(i).getGeometry().getCircumference() * pipe.getNode(i).getArea(phaseNum) * 4.0
          * wallHeatTransferCoeff * (surroundingTemp - phaseTemp) / diameter * nodeLength;

      // Interphase heat transfer
      double interphaseHeatFlux = sign * pipe.getNode(i).getFluidBoundary().getInterphaseHeatFlux(phaseNum) * nodeLength
          * pipe.getNode(i).getInterphaseContactLength(phaseNum)
          * (nodeLength / Math.max(pipe.getNode(i).getVelocity(phaseNum), 1e-6));

      // Potential energy change (elevation work)
      double potentialEnergy = -pipe.getNode(i).getArea(phaseNum) * gravity
          * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getDensity() * pipe.getNode(i).getVelocity(phaseNum)
          * vertposchange;

      // Total source term
      SU = potentialEnergy + wallHeatFlux + interphaseHeatFlux + jouleThomsonEnergy + latentHeatEnergy;
      double SP = 0;

      double Fw = Aw * pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
          * pipe.getNode(i).getVelocityIn(phaseNum).doubleValue();
      double Fe = Ae * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
          * pipe.getNode(i).getVelocityOut(phaseNum).doubleValue();

      if (dynamic) {
        oldEnergy[phaseNum][i] = 1.0 / timeStep * oldDensity[phaseNum][i]
            * pipe.getNode(i).getGeometry().getNodeLength() * pipe.getNode(i).getArea(phaseNum);
      } else {
        oldEnergy[phaseNum][i] = 0.0;
      }

      a[i] = Math.max(Fw, 0);
      c[i] = Math.max(-Fe, 0);
      b[i] = a[i] + c[i] + (Fe - Fw) - SP + oldEnergy[phaseNum][i];
      r[i] = SU + oldEnergy[phaseNum][i] * oldInternalEnergy[phaseNum][i];

      // setter ligningen paa rett form
      a[i] = -a[i];
      c[i] = -c[i];
    }

    int i = numberOfNodes - 1;

    double fw = pipe.getNode(i - 1).getGeometry().getNodeLength()
        / (pipe.getNode(i).getGeometry().getNodeLength() + pipe.getNode(i - 1).getGeometry().getNodeLength());
    double Ae = pipe.getNode(i).getArea(phaseNum);
    double Aw = pipe.getNode(i - 1).getArea(phaseNum);
    double vertposchange = (1 - fw)
        * (pipe.getNode(i).getVerticalPositionOfNode() - pipe.getNode(i - 1).getVerticalPositionOfNode());

    // Get proper wall heat transfer coefficient and surrounding temperature for last node
    double wallHeatTransferCoeffLast = pipe.getNode(i).calcTotalHeatTransferCoefficient(phaseNum);
    double surroundingTempLast = pipe.getNode(i).getGeometry().getSurroundingEnvironment().getTemperature();
    double phaseTempLast = pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getTemperature();
    double nodeLengthLast = pipe.getNode(i).getGeometry().getNodeLength();
    double diameterLast = pipe.getNode(i).getGeometry().getDiameter();

    // Calculate Joule-Thomson effect for last node (use backward difference)
    double dPdxLast = (pipe.getNode(i).getBulkSystem().getPressure()
        - pipe.getNode(i - 1).getBulkSystem().getPressure()) * 1e5 / pipe.getNode(i - 1).getGeometry().getNodeLength();
    double jouleThomsonCoeffLast = pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getJouleThomsonCoefficient();
    double jouleThomsonEnergyLast = pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getDensity()
        * pipe.getNode(i).getVelocity(phaseNum) * jouleThomsonCoeffLast * dPdxLast * pipe.getNode(i).getArea(phaseNum)
        * nodeLengthLast;

    // Calculate latent heat from phase change for last node
    double latentHeatEnergyLast = 0.0;
    if (pipe.getNode(i).getFluidBoundary() != null) {
      for (int comp = 0; comp < pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getNumberOfComponents(); comp++) {
        double molarFluxLast = pipe.getNode(i).getFluidBoundary().getInterphaseMolarFlux(comp);
        double gasMolesCompLast = pipe.getNode(i).getBulkSystem().getPhase(0).getComponent(comp)
            .getNumberOfMolesInPhase();
        double gasEnthalpyLast = (Math.abs(gasMolesCompLast) > 1e-30)
            ? pipe.getNode(i).getBulkSystem().getPhase(0).getComponent(comp)
                .getEnthalpy(pipe.getNode(i).getBulkSystem().getPhase(0).getTemperature()) / gasMolesCompLast
            : 0.0;
        double liquidMolesCompLast = pipe.getNode(i).getBulkSystem().getPhase(1).getComponent(comp)
            .getNumberOfMolesInPhase();
        double liquidEnthalpyLast = (Math.abs(liquidMolesCompLast) > 1e-30)
            ? pipe.getNode(i).getBulkSystem().getPhase(1).getComponent(comp)
                .getEnthalpy(pipe.getNode(i).getBulkSystem().getPhase(1).getTemperature()) / liquidMolesCompLast
            : 0.0;
        double enthalpyOfVaporizationLast = gasEnthalpyLast - liquidEnthalpyLast;
        double contactLengthLast = pipe.getNode(i).getInterphaseContactLength(phaseNum);
        double residenceTimeLast = nodeLengthLast / Math.max(pipe.getNode(i).getVelocity(phaseNum), 1e-6);
        latentHeatEnergyLast += sign * molarFluxLast * enthalpyOfVaporizationLast * contactLengthLast * nodeLengthLast
            * residenceTimeLast;
      }
    }

    // Wall heat transfer with proper coefficient for last node
    double wallHeatFluxLast = pipe.getNode(i).getWallContactLength(phaseNum)
        / pipe.getNode(i).getGeometry().getCircumference() * pipe.getNode(i).getArea(phaseNum) * 4.0
        * wallHeatTransferCoeffLast * (surroundingTempLast - phaseTempLast) / diameterLast * nodeLengthLast;

    // Interphase heat transfer for last node
    double interphaseHeatFluxLast = sign * pipe.getNode(i).getFluidBoundary().getInterphaseHeatFlux(phaseNum)
        * nodeLengthLast * pipe.getNode(i).getInterphaseContactLength(phaseNum)
        * (nodeLengthLast / Math.max(pipe.getNode(i).getVelocity(phaseNum), 1e-6));

    // Potential energy change for last node
    double potentialEnergyLast = -pipe.getNode(i).getArea(phaseNum) * gravity
        * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getDensity() * pipe.getNode(i).getVelocity(phaseNum)
        * vertposchange;

    // Total source term for last node
    SU = potentialEnergyLast + wallHeatFluxLast + interphaseHeatFluxLast + jouleThomsonEnergyLast
        + latentHeatEnergyLast;
    double SP = 0;

    double Fw = Aw * pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
        * pipe.getNode(i).getVelocityIn(phaseNum).doubleValue();
    double Fe = Ae * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
        * pipe.getNode(i).getVelocity(phaseNum);

    if (dynamic) {
      oldEnergy[phaseNum][i] = 1.0 / timeStep * oldDensity[phaseNum][i] * pipe.getNode(i).getGeometry().getNodeLength()
          * pipe.getNode(i).getArea(phaseNum);
    } else {
      oldEnergy[phaseNum][i] = 0.0;
    }

    a[i] = Math.max(Fw, 0);
    c[i] = Math.max(-Fe, 0);
    b[i] = a[i] + c[i] + (Fe - Fw) - SP + oldEnergy[phaseNum][i];
    r[i] = SU + oldEnergy[phaseNum][i] * oldInternalEnergy[phaseNum][i];
    a[i] = -a[i];
    c[i] = -c[i];
  }

  /**
   * setComponentConservationMatrix2.
   *
   * @param phaseNum a int
   * @param componentNumber a int
   */
  public void setComponentConservationMatrix2(int phaseNum, int componentNumber) {
    double SU = 0;
    double sign = (phaseNum == 0) ? -1.0 : 1.0;
    a[0] = 0;
    b[0] = 1.0;
    c[0] = 0;
    SU = pipe.getNode(0).getBulkSystem().getPhase(phaseNum).getComponents()[componentNumber].getx();
    // System.out.println("phase x0: "
    // +pipe.getNode(0).getBulkSystem().getPhases()[0].getComponents()[componentNumber].getx());
    // System.out.println("phase x1: "
    // +pipe.getNode(0).getBulkSystem().getPhases()[1].getComponents()[componentNumber].getx());
    r[0] = SU;

    for (int i = 1; i < numberOfNodes - 1; i++) {
      double fe = pipe.getNode(i + 1).getGeometry().getNodeLength()
          / (pipe.getNode(i).getGeometry().getNodeLength() + pipe.getNode(i + 1).getGeometry().getNodeLength());
      double fw = pipe.getNode(i - 1).getGeometry().getNodeLength()
          / (pipe.getNode(i).getGeometry().getNodeLength() + pipe.getNode(i - 1).getGeometry().getNodeLength());
      double Ae = 1.0 / ((1.0 - fe) / pipe.getNode(i).getArea(phaseNum) + fe / pipe.getNode(i + 1).getArea(phaseNum));
      double Aw = 1.0 / ((1.0 - fw) / pipe.getNode(i).getArea(phaseNum) + fw / pipe.getNode(i - 1).getArea(phaseNum));

      double Fe = pipe.getNode(i).getVelocityOut(phaseNum).doubleValue()
          * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
          * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getComponents()[componentNumber].getMolarMass()
          / pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getMolarMass() * Ae;
      double Fw = pipe.getNode(i).getVelocityIn(phaseNum).doubleValue()
          * pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
          * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getComponents()[componentNumber].getMolarMass()
          / pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getMolarMass() * Aw;

      // System.out.println("vel: " +
      // pipe.getNode(i).getVelocityOut(phase).doubleValue() + " fe " + Fe);
      a[i] = Math.max(Fw, 0);
      c[i] = Math.max(-Fe, 0); // - Fe/2.0;
      b[i] = a[i] + c[i] + (Fe - Fw)
          - sign * pipe.getNode(i).getArea(phaseNum)
              * pipe.getNode(i).getFluidBoundary().getInterphaseMolarFlux(componentNumber)
              / pipe.getNode(i).getVelocity(phaseNum) * pipe.getNode(i).getGeometry().getNodeLength();
      r[i] = 0;
      // setter ligningen paa rett form
      a[i] = -a[i];
      c[i] = -c[i];
    }

    a[numberOfNodes - 1] = -1.0; // -1.0;
    b[numberOfNodes - 1] = 1.0;
    c[numberOfNodes - 1] = 0;
    SU = pipe.getNode(numberOfNodes - 2).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
        * pipe.getNode(numberOfNodes - 2).getVelocityIn(phaseNum).doubleValue()
        * pipe.getNode(numberOfNodes - 2).getBulkSystem().getPhase(phaseNum).getComponents()[componentNumber].getx()
        / (pipe.getNode(numberOfNodes - 1).getBulkSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
            * pipe.getNode(numberOfNodes - 1).getVelocityIn(phaseNum).doubleValue());
    r[numberOfNodes - 1] = 0; // SU;
  }

  /**
   * setComponentConservationMatrix.
   *
   * @param phaseNum a int
   * @param componentNumber a int
   */
  public void setComponentConservationMatrix(int phaseNum, int componentNumber) {
    double sign = (phaseNum == 0) ? -1.0 : 1.0;
    double SU = 0;
    a[0] = 0;
    b[0] = 1.0;
    c[0] = 0;
    SU = pipe.getNode(0).getBulkSystem().getPhase(phaseNum).getComponents()[componentNumber].getx()
        * pipe.getNode(0).getBulkSystem().getPhase(phaseNum).getComponents()[componentNumber].getMolarMass()
        / pipe.getNode(0).getBulkSystem().getPhase(phaseNum).getMolarMass();
    r[0] = SU;

    for (int i = 1; i < numberOfNodes - 1; i++) {
      double Ae = pipe.getNode(i).getArea(phaseNum);
      double Aw = pipe.getNode(i - 1).getArea(phaseNum);

      double Fe = pipe.getNode(i).getVelocityOut(phaseNum).doubleValue()
          * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getDensity() * Ae;
      double Fw = pipe.getNode(i).getVelocityIn(phaseNum).doubleValue()
          * pipe.getNode(i - 1).getBulkSystem().getPhase(phaseNum).getDensity() * Aw;
      // System.out.println("vel: " +
      // pipe.getNode(i).getVelocityOut(phase).doubleValue() + " fe " + Fe);
      if (dynamic) {
        oldComp[phaseNum][i] = 1.0 / timeStep * pipe.getNode(i).getArea(phaseNum)
            * pipe.getNode(i).getGeometry().getNodeLength()
            * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getDensity();
      } else {
        oldComp[phaseNum][i] = 0.0;
      }

      SU = +sign * pipe.getNode(i).getFluidBoundary().getInterphaseMolarFlux(componentNumber)
          * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getComponents()[componentNumber].getMolarMass()
          * pipe.getNode(i).getGeometry().getNodeLength() * pipe.getNode(i).getInterphaseContactLength(phaseNum)
          * (pipe.getNode(i).getGeometry().getNodeLength() / pipe.getNode(i).getVelocity(phaseNum));
      // double SP = 0;
      // -pipe.getNode(i).getGeometry().getArea() * 4.0 * 12.0 /
      // (pipe.getNode(i).getGeometry().getDiameter()) *
      // pipe.getNode(i).getGeometry().getNodeLength();

      a[i] = Math.max(Fw, 0);
      c[i] = Math.max(-Fe, 0);
      b[i] = a[i] + c[i] + (Fe - Fw) + oldComp[phaseNum][i];
      r[i] = SU + oldComp[phaseNum][i] * oldComposition[phaseNum][componentNumber][i];

      // setter ligningen paa rett form
      a[i] = -a[i];
      c[i] = -c[i];
    }

    int i = numberOfNodes - 1;
    // double fw =
    // pipe.getNode(i-1).getGeometry().getNodeLength() /
    // (pipe.getNode(i).getGeometry().getNodeLength() +
    // pipe.getNode(i-1).getGeometry().getNodeLength());
    // double Ae = pipe.getNode(i).getArea(phaseNum);
    // double Aw = pipe.getNode(i - 1).getArea(phaseNum);

    // double Fe = pipe.getNode(i).getVelocity(phaseNum) *
    // pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getDensity() * Ae;
    // double Fw = pipe.getNode(i).getVelocityIn(phaseNum).doubleValue() * pipe.getNode(i -
    // 1).getBulkSystem().getPhase(phaseNum).getDensity() * Aw;

    SU = +sign * pipe.getNode(i).getFluidBoundary().getInterphaseMolarFlux(componentNumber)
        * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getComponents()[componentNumber].getMolarMass()
        * pipe.getNode(i).getGeometry().getNodeLength() * pipe.getNode(i).getInterphaseContactLength(phaseNum)
        * (pipe.getNode(i).getGeometry().getNodeLength() / pipe.getNode(i).getVelocity(phaseNum));
    // double SP = 0;
    // -pipe.getNode(i).getGeometry().getArea() * 4.0*12.0 /
    // (pipe.getNode(i).getGeometry().getDiameter())*pipe.getNode(i).getGeometry().getNodeLength();

    if (dynamic) {
      oldComp[phaseNum][i] = 1.0 / timeStep * pipe.getNode(i).getArea(phaseNum)
          * pipe.getNode(i).getGeometry().getNodeLength()
          * pipe.getNode(i).getBulkSystem().getPhase(phaseNum).getDensity();
    } else {
      oldComp[phaseNum][i] = 0.0;
    }

    a[i] = 1.0; // Math.max(Fw,0);
    c[i] = 0.0; // Math.max(-Fe,0);
    b[i] = 1.0; // a[i] + c[i] + (Fe - Fw) + oldComp[phase][i];
    r[i] = 0.0; // SU + oldComp[phase][i]*oldComposition[phase][componentNumber][i];
    // setter ligningen paa rett form
    a[i] = -a[i];
    c[i] = -c[i];
  }

  /**
   * initFinalResults.
   *
   * @param phase a int
   */
  public void initFinalResults(int phase) {
    for (int i = 0; i < numberOfNodes; i++) {
      oldVelocity[phase][i] = pipe.getNode(i).getVelocityIn(phase).doubleValue();
      oldDensity[phase][i] = pipe.getNode(i).getBulkSystem().getPhase(phase).getPhysicalProperties().getDensity();
      oldInternalEnergy[phase][i] = pipe.getNode(i).getBulkSystem().getPhase(phase).getEnthalpy()
          / pipe.getNode(i).getBulkSystem().getPhase(phase).getNumberOfMolesInPhase()
          / pipe.getNode(i).getBulkSystem().getPhase(phase).getMolarMass();

      for (int j = 0; j < pipe.getNode(i).getBulkSystem().getPhase(phase).getNumberOfComponents(); j++) {
        oldComposition[phase][j][i] = xNew[phase][j][i];
        // pipe.getNode(i).getBulkSystem().getPhases()[0].getComponent(j).getx() *
        // pipe.getNode(i).getBulkSystem().getPhases()[0].getComponent(j).getMolarMass() /
        // pipe.getNode(i).getBulkSystem().getPhases()[0].getMolarMass();
      }
    }
  }

  /**
   * calcFluxes.
   */
  public void calcFluxes() {
    for (int i = 0; i < numberOfNodes; i++) {
      pipe.getNode(i).calcFluxes();
    }
  }

  /**
   * initNodes.
   */
  public void initNodes() {
    for (int i = 0; i < numberOfNodes; i++) {
      pipe.getNode(i).initFlowCalc();
      pipe.getNode(i).init();
    }
  }

  /**
   * Whether this solve uses the pressure and component-flow march for steady non-equilibrium bubble flow.
   *
   * @return true for the steady default solver with a two-phase bubble-flow inlet and film mass transfer
   */
  public boolean usesSteadyBubbleMarch() {
    return !dynamic && solverTypeEnum == SolverType.DEFAULT && pipe.getNode(0) instanceof BubbleFlowNode
        && !usesSteadyVerticalMarch() && pipe.getNode(0).getBulkSystem().getNumberOfPhases() == 2
        && pipe.getNode(0).getFluidBoundary() instanceof NonEquilibriumFluidBoundary;
  }

  /**
   * Identify a straight rising tube from its physical endpoints, independently of the initial film pattern.
   *
   * @return true for a steady nonreactive film with a common bulk temperature
   */
  public boolean usesSteadyVerticalMarch() {
    if (dynamic || solverTypeEnum != SolverType.DEFAULT || !(pipe instanceof TwoPhasePipeFlowSystem)
        || pipe.getNumberOfLegs() != 1 || length <= 0.0) {
      return false;
    }
    FlowNodeInterface inlet = pipe.getNode(0);
    double rise = pipe.getNode(numberOfNodes - 1).getVerticalPositionOfNode() - inlet.getVerticalPositionOfNode();
    return Math.abs(rise - length) < 1e-9 * length && inlet.getBulkSystem().getNumberOfPhases() == 2
        && inlet.getBulkSystem().getNumberOfComponents() > 1 && !inlet.getBulkSystem().isChemicalSystem()
        && inlet.getFluidBoundary() instanceof NonEquilibriumFluidBoundary
        && !inlet.getFluidBoundary().isHeatTransferCalc();
  }

  /**
   * Determine whether the solver marches component rates with a bounded film step.
   *
   * @return true when transfer diagnostics must use the applied phase flow changes
   */
  public boolean usesConservativeMarch() {
    return usesSteadyVerticalMarch() || usesSteadyBubbleMarch();
  }

  /**
   * Set slip from the vertical Taylor-bubble drift relation used by TubingPerformance. Phase rates are the independent
   * variables. Reconstruct both velocities before init() derives mass flows from velocities and cross sections.
   *
   * @param node current tubing node
   */
  private void initVerticalFlow(FlowNodeInterface node) {
    node.initBulkSystem();
    SystemInterface fluid = node.getBulkSystem();
    double rhoGas = fluid.getPhase(0).getDensity("kg/m3");
    double rhoLiquid = fluid.getPhase(1).getDensity("kg/m3");
    double area = node.getGeometry().getArea();
    double gas = fluid.getPhase(0).getFlowRate("kg/sec") / (rhoGas * area);
    double liquid = fluid.getPhase(1).getFlowRate("kg/sec") / (rhoLiquid * area);
    double drift = 0.35 * Math.sqrt(gravity * node.getGeometry().getDiameter() * (rhoLiquid - rhoGas) / rhoLiquid);
    double gasVelocity = 1.2 * (gas + liquid) + drift;
    double alpha = gas / gasVelocity;
    if (!(alpha > 0.0 && alpha < 1.0 && liquid > 0.0) || !Double.isFinite(gasVelocity)) {
      throw new IllegalStateException("Invalid gas/liquid rates or densities at elevation "
          + node.getVerticalPositionOfNode() + " m. Vertical lift requires a flowing gas and liquid.");
    }
    node.setPhaseFraction(0, alpha);
    node.setPhaseFraction(1, 1.0 - alpha);
    node.setVelocity(0, gasVelocity);
    node.setVelocity(1, liquid / (1.0 - alpha));
    node.init();
    node.setVelocityOut(0, node.getVelocity(0));
    node.setVelocityOut(1, node.getVelocity(1));
  }

  /**
   * Solve the sensible and latent enthalpy balance at fixed phase inventories. A PH flash would erase the film split.
   *
   * @param fluid fluid at the new pressure and composition
   * @param target enthalpy flow after heat exchange and elevation work in W
   * @param index node being solved
   */
  private void balanceVerticalEnergy(SystemInterface fluid, double target, int index) {
    fluid.initBeta();
    fluid.init_x_y();
    for (int iteration = 0; iteration < 12; iteration++) {
      fluid.init(2);
      double residual = target - fluid.getEnthalpy();
      if (Math.abs(residual) < 1e-6 + 1e-10 * Math.abs(target)) {
        return;
      }
      double step = residual / fluid.getCp();
      if (!Double.isFinite(step) || Math.abs(step) > massTransferConfig.getMaxTemperatureChangePerNode()) {
        break;
      }
      fluid.setTemperature(fluid.getTemperature() + step);
    }
    throw new IllegalStateException("Vertical upflow energy balance failed at node " + index);
  }

  /**
   * Apply the interface rate over the distance between adjacent stations, including half cells at both ends. The flash
   * is a bound on a copy, never a replacement for the bulk phase inventories.
   *
   * @param node upstream film
   * @param next downstream fluid at its new pressure
   * @param dz vertical distance in m
   * @param index downstream node
   * @return fraction of the remaining distance advanced
   */
  private double advanceVerticalFilm(FlowNodeInterface node, SystemInterface next, double dz, int index) {
    SystemInterface upstream = node.getBulkSystem();
    int components = upstream.getNumberOfComponents();
    double floor = Math.max(massTransferConfig.getAbsoluteMinMoles(),
        upstream.getTotalNumberOfMoles() * massTransferConfig.getMinMolesFraction());
    double area = node.getInterphaseContactArea() * dz / node.getLengthOfNode();
    if (!(area > 0.0) || !Double.isFinite(area)) {
      throw new IllegalStateException("Invalid vertical upflow film area at node " + (index - 1));
    }
    // Cloned nodes can still hold the inlet film when the caller uses the default boundary.
    if (node.getFluidBoundary().getBulkSystem() != upstream) {
      node.setInterphaseModelType(1);
    }
    node.calcFluxes();
    if (!(node.getFluidBoundary() instanceof NonEquilibriumFluidBoundary)
        || !((NonEquilibriumFluidBoundary) node.getFluidBoundary()).isSegregatedMassTransferConverged()) {
      throw new IllegalStateException("Vertical upflow film failed to converge at node " + (index - 1));
    }
    SystemInterface equilibrium = localFilmEquilibrium(upstream, components);
    double fraction = massTransferMode == MassTransferMode.BIDIRECTIONAL
        ? massTransferConfig.getMaxTransferFractionBidirectional()
        : massTransferConfig.getMaxTransferFractionDirectional();
    fraction = Math.min(fraction, massTransferConfig.getMaxPhaseDepletionPerNode());
    double step = 1.0;
    double[] rates = new double[components];
    for (int c = 0; c < components; c++) {
      double rate = node.getFluidBoundary().getInterphaseMolarFlux(c) * area;
      if (!Double.isFinite(rate)) {
        throw new IllegalStateException("Non-finite film rate at node " + index + " component " + c);
      }
      if (massTransferMode == MassTransferMode.DISSOLUTION_ONLY) {
        rate = Math.max(0, rate);
      } else if (massTransferMode == MassTransferMode.EVAPORATION_ONLY) {
        rate = Math.min(0, rate);
      }
      double gas = upstream.getPhase(0).getComponent(c).getNumberOfMolesInPhase();
      double liquid = upstream.getPhase(1).getComponent(c).getNumberOfMolesInPhase();
      rates[c] = rate;
      // Only refine for a physically available transfer. Near equilibrium a large raw film flux can be harmless.
      if (massTransferConfig.isUseAdaptiveLimiting()) {
        double maxChange = MAX_FILM_STEP_FRACTION * (gas + liquid);
        double bounded = limitFilmTransfer(upstream, c, rate, equilibrium, floor);
        if (Math.abs(bounded) > maxChange) {
          step = Math.min(step, maxChange / Math.abs(rate));
        }
      }
    }
    for (int c = 0; c < components; c++) {
      double gas = upstream.getPhase(0).getComponent(c).getNumberOfMolesInPhase();
      double liquid = upstream.getPhase(1).getComponent(c).getNumberOfMolesInPhase();
      double allowed = Math.max(-fraction * liquid, Math.min(fraction * gas, rates[c] * step));
      double rate = limitFilmTransfer(upstream, c, allowed, equilibrium, floor);
      next.getPhase(0).addMoles(c, gas - rate - next.getPhase(0).getComponent(c).getNumberOfMolesInPhase());
      next.getPhase(1).addMoles(c, liquid + rate - next.getPhase(1).getComponent(c).getNumberOfMolesInPhase());
      cumulativeMassTransfer[index][c] += rate;
    }
    return step;
  }

  /** March vertically from the inlet, preserving phase-specific component rates and a common temperature. */
  private void marchVerticalFlow() {
    TwoPhasePipeFlowSystem tubing = (TwoPhasePipeFlowSystem) pipe;
    SystemInterface feed = pipe.getNode(0).getBulkSystem();
    cumulativeMassTransfer = new double[numberOfNodes][feed.getNumberOfComponents()];
    initVerticalFlow(pipe.getNode(0));
    for (int i = 1; i < numberOfNodes; i++) {
      FlowNodeInterface upstream = pipe.getNode(i - 1);
      FlowNodeInterface node = pipe.getNode(i);
      double dz = node.getVerticalPositionOfNode() - upstream.getVerticalPositionOfNode();
      updateNodePressureFromMomentumBalance(i, true);
      SystemInterface fluid = node.getBulkSystem();
      SystemInterface previous = upstream.getBulkSystem();
      fluid.setTemperature(previous.getTemperature());
      double heat = tubing.calculateWallHeatFlux(i - 1) * upstream.getGeometry().getCircumference() * dz;
      double mass = upstream.getMassFlowRate(0) + upstream.getMassFlowRate(1);
      previous.init(2);
      double inletEnthalpy = previous.getEnthalpy();
      double pressureDrop = previous.getPressure() - fluid.getPressure();
      double remaining = 1.0;
      for (int step = 0; remaining > 0; step++) {
        if (step >= massTransferConfig.getMaxIterations()) {
          throw new IllegalStateException(
              "Vertical film integration failed at node " + i + ". Refine the tubing grid.");
        }
        FlowNodeInterface start = step == 0 ? upstream : node;
        remaining *= 1.0 - advanceVerticalFilm(start, fluid, dz * remaining, i);
        fluid.setPressure(previous.getPressure() - pressureDrop * (1.0 - remaining));
        balanceVerticalEnergy(fluid, inletEnthalpy + (heat - mass * gravity * dz) * (1.0 - remaining), i);
        initVerticalFlow(node);
      }
      for (int c = 0; c < feed.getNumberOfComponents(); c++) {
        double gas = fluid.getPhase(0).getComponent(c).getNumberOfMolesInPhase();
        double liquid = fluid.getPhase(1).getComponent(c).getNumberOfMolesInPhase();
        double total = feed.getPhase(0).getComponent(c).getNumberOfMolesInPhase()
            + feed.getPhase(1).getComponent(c).getNumberOfMolesInPhase();
        if (!(gas >= 0 && liquid >= 0 && Math.abs(gas + liquid - total) <= 1e-10 * Math.max(1.0, total))) {
          throw new IllegalStateException("Vertical upflow component balance failed at node " + i + " component " + c);
        }
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void solveTDMA() {
    if (usesSteadyVerticalMarch()) {
      marchVerticalFlow();
      return;
    }
    if (usesSteadyBubbleMarch()) {
      // March component flows, pressure and temperature together. The staggered-grid iteration
      // writes its trial velocity and holdup back into the node's component flow rates.
      initProfiles(true);
      return;
    }

    double[] d;
    int iter = 0;
    int iterTop = 0;
    double maxDiff = 1e10;
    // double maxDiffOld = 1e10;
    double diff = 0;
    initProfiles();
    dn = new double[numberOfNodes][pipe.getNode(0).getBulkSystem().getPhases()[0].getNumberOfComponents()];
    xNew = new double[2][pipe.getNode(0).getBulkSystem().getPhases()[0].getNumberOfComponents()][numberOfNodes];
    initMatrix();

    // Track number of phases - may change during iteration due to phase transitions
    int numPhasesToSolve = pipe.getNode(0).getBulkSystem().getNumberOfPhases();
    if (numPhasesToSolve < 1) {
      numPhasesToSolve = 1;
    }
    if (numPhasesToSolve > 2) {
      numPhasesToSolve = 2;
    }

    do {
      // maxDiffOld = maxDiff;
      maxDiff = 0;
      iterTop++;

      // Solve momentum equations (velocity and pressure drop)
      iter = 0;
      if (solverTypeEnum.solveMomentum()) {
        // For single-phase flow, skip TDMA momentum solver
        // Velocity is constant along the pipe for incompressible flow
        // Just calculate the pressure drop from friction
        if (numPhasesToSolve < 2) {
          // Single-phase: preserve initial velocity, only update pressure
          updatePressureFromMomentumBalance();
          maxDiff = 0; // No velocity iteration needed
        } else {
          // Two-phase: use full TDMA momentum solver
          for (int phaseNum = 0; phaseNum < numPhasesToSolve; phaseNum++) {
            do {
              iter++;
              setImpulsMatrixTDMA(phaseNum);
              DMatrixRMaj solOld = solMatrix[phaseNum].copy();
              d = TDMAsolve.solve(a, b, c, r);
              solMatrix[phaseNum] = new DMatrixRMaj(d.length, 1, true, d);
              diffMatrix = new DMatrixRMaj(d.length, 1);
              CommonOps_DDRM.subtract(solMatrix[phaseNum], solOld, diffMatrix);
              // System.out.println("diff impuls: "+
              // diffMatrix.norm2()/solMatrix[phase].norm2());
              diff = Math.abs(NormOps_DDRM.normP1(diffMatrix) / NormOps_DDRM.normP1(solMatrix[phaseNum]));
              if (diff > maxDiff) {
                maxDiff = diff;
              }
              initVelocity(phaseNum);
            } while (diff > 1e-10 && iter < 100);
          }
          // Update pressure profile based on current velocities (integrated momentum
          // balance)
          updatePressureFromMomentumBalance();
        }
      }

      // Solve phase fraction equations
      // Skip for single-phase flow (phase fraction is 1.0 for the existing phase)
      iter = 0;
      if (solverTypeEnum.solvePhaseFraction() && numPhasesToSolve >= 2) {
        for (int phaseNum = 1; phaseNum < 2; phaseNum++) {
          do {
            iter++;
            setPhaseFractionMatrix(phaseNum);
            DMatrixRMaj solOld = solPhaseConsMatrix[phaseNum].copy();
            d = TDMAsolve.solve(a, b, c, r);
            solPhaseConsMatrix[phaseNum] = new DMatrixRMaj(d.length, 1, true, d);
            // solPhaseConsMatrix[phase].print(10,10);
            diffMatrix = new DMatrixRMaj(d.length, 1);
            CommonOps_DDRM.subtract(solPhaseConsMatrix[phaseNum], solOld, diffMatrix);
            // System.out.println("diff phase frac: "+
            // diffMatrix.norm2()/solPhaseConsMatrix[phase].norm2());
            diff = Math.abs(NormOps_DDRM.normP1(diffMatrix) / NormOps_DDRM.normP1(solPhaseConsMatrix[phaseNum]));
            if (diff > maxDiff) {
              maxDiff = diff;
            }
            initPhaseFraction(phaseNum);
          } while (diff > 1e-15 && iter < 100);
        }
        // Recompute pressure after phase-fraction update (affects wall contact lengths, etc.)
        if (solverTypeEnum.solveMomentum()) {
          updatePressureFromMomentumBalance();
        }
      }

      // Solve energy equations
      if (solverTypeEnum.solveEnergy()) {
        for (int phaseNum = 0; phaseNum < 2; phaseNum++) {
          iter = 0;
          do {
            iter++;
            DMatrixRMaj sol3Old = sol3Matrix[phaseNum].copy();
            setEnergyMatrixTDMA(phaseNum);
            d = TDMAsolve.solve(a, b, c, r);
            sol3Matrix[phaseNum] = new DMatrixRMaj(d.length, 1, true, d);
            diffMatrix = new DMatrixRMaj(d.length, 1);
            CommonOps_DDRM.subtract(sol3Matrix[phaseNum], sol3Old, diffMatrix);
            // System.out.println("diff energy: " +
            // diffMatrix.norm2()/sol3Matrix[phase].norm2());
            // diffMatrix.print(10,10);
            diff = Math.abs(NormOps_DDRM.normP1(diffMatrix) / NormOps_DDRM.normP1(sol3Matrix[phaseNum]));
            if (diff > maxDiff) {
              maxDiff = diff;
            }
            initTemperature(phaseNum);
          } while (diff > 1e-15 && iter < 100);
        }

        // Check for phase transitions after temperature changes (TPflash)
        // If we were in single-phase mode and a new phase forms, switch to two-phase mode
        if (numPhasesToSolve < 2) {
          numPhasesToSolve = checkPhaseTransitions();
        }
      }

      // Solve composition equations
      if (solverTypeEnum.solveComposition()) {
        double compDiff = 0.0;
        int compIter = 0;
        do {
          calcFluxes();
          compIter++;
          for (int phaseNum = 0; phaseNum < 2; phaseNum++) {
            iter = 0;
            for (int p = 0; p < pipe.getNode(0).getBulkSystem().getPhases()[0].getNumberOfComponents() - 1; p++) {
              do {
                iter++;
                setComponentConservationMatrix(phaseNum, p);
                DMatrixRMaj solOld = solMolFracMatrix[phaseNum][p].copy();
                xNew[phaseNum][p] = TDMAsolve.solve(a, b, c, r);
                solMolFracMatrix[phaseNum][p] = new DMatrixRMaj(xNew[phaseNum][p].length, 1, true, xNew[phaseNum][p]);
                diffMatrix = new DMatrixRMaj(xNew[phaseNum][p].length, 1);
                CommonOps_DDRM.subtract(solMolFracMatrix[phaseNum][p], solOld, diffMatrix);
                diff = Math.abs(NormOps_DDRM.normP2(diffMatrix) / NormOps_DDRM.normP2(solMolFracMatrix[phaseNum][p]));
                if (diff > maxDiff) {
                  maxDiff = diff;
                }
                if (diff > compDiff) {
                  compDiff = diff;
                }
                // Matrix dmat = new Matrix(xNew[phase][p], 1);
                // dmat.print(10,10);
                initComposition(phaseNum, p);
              } while (diff > 1e-12 && iter < 10);
            }
          }
        } while (compDiff > 1e-10 && compIter < 10);
        initNodes();
      }

      // initVelocity();
      // this.setVelocities();*/
    } while (Math.abs(maxDiff) > 1e-7 && iterTop < 15); // diffMatrix.norm2()/sol2Matrix.norm2())>0.1);

  }

  // ========================================================================
  // MASS TRANSFER DIAGNOSTICS AND VALIDATION
  // ========================================================================

  /**
   * Get the total mass transfer summary for all components. Useful for validating complete dissolution or evaporation.
   *
   * @return array containing total dissolution, evaporation and net transfer in mol/s for a steady march
   */
  public double[] getMassTransferSummary() {
    if (cumulativeMassTransfer == null) {
      return new double[] {0.0, 0.0, 0.0};
    }
    double totalDissolution = 0.0;
    double totalEvaporation = 0.0;
    for (int i = 0; i < numberOfNodes; i++) {
      for (int comp = 0; comp < cumulativeMassTransfer[0].length; comp++) {
        double transfer = cumulativeMassTransfer[i][comp];
        if (transfer > 0.0) {
          totalDissolution += transfer;
        } else {
          totalEvaporation += (-transfer);
        }
      }
    }
    return new double[] {totalDissolution, totalEvaporation, totalDissolution - totalEvaporation};
  }

  /**
   * Get the mass transfer for a specific component across all nodes.
   *
   * @param componentNumber The component index
   * @return applied transfer for each step in mol/s for a steady march
   */
  public double[] getComponentMassTransferProfile(int componentNumber) {
    if (cumulativeMassTransfer == null) {
      return new double[numberOfNodes];
    }
    double[] profile = new double[numberOfNodes];
    for (int i = 0; i < numberOfNodes; i++) {
      if (componentNumber < cumulativeMassTransfer[i].length) {
        profile[i] = cumulativeMassTransfer[i][componentNumber];
      }
    }
    return profile;
  }

  /**
   * Check if the gas phase has been completely dissolved. Useful for validating total dissolution scenarios.
   *
   * @return true if gas phase moles are below the threshold at the outlet
   */
  public boolean isGasPhaseCompletelyDissolved() {
    if (pipe == null || numberOfNodes < 2) {
      return false;
    }
    double totalSystemMoles = pipe.getNode(numberOfNodes - 1).getBulkSystem().getTotalNumberOfMoles();
    double minMolesThreshold = Math.max(massTransferConfig.getAbsoluteMinMoles(),
        totalSystemMoles * massTransferConfig.getMinMolesFraction());
    double gasPhase = pipe.getNode(numberOfNodes - 1).getBulkSystem().getPhase(0).getNumberOfMolesInPhase();
    return gasPhase < minMolesThreshold;
  }

  /**
   * Check if the liquid phase has been completely evaporated. Useful for validating total evaporation scenarios.
   *
   * @return true if liquid phase moles are below the threshold at the outlet
   */
  public boolean isLiquidPhaseCompletelyEvaporated() {
    if (pipe == null || numberOfNodes < 2) {
      return false;
    }
    double totalSystemMoles = pipe.getNode(numberOfNodes - 1).getBulkSystem().getTotalNumberOfMoles();
    double minMolesThreshold = Math.max(massTransferConfig.getAbsoluteMinMoles(),
        totalSystemMoles * massTransferConfig.getMinMolesFraction());
    double liquidPhase = pipe.getNode(numberOfNodes - 1).getBulkSystem().getPhase(1).getNumberOfMolesInPhase();
    return liquidPhase < minMolesThreshold;
  }

  /**
   * Get indices of nodes where a phase has disappeared. Returns empty array if all nodes have two phases.
   *
   * @return Array of node indices where one phase is absent
   */
  public int[] getSinglePhaseNodeIndices() {
    if (phasePresent == null) {
      return new int[0];
    }
    int count = 0;
    for (int i = 0; i < numberOfNodes; i++) {
      if (!phasePresent[i]) {
        count++;
      }
    }
    int[] indices = new int[count];
    int idx = 0;
    for (int i = 0; i < numberOfNodes; i++) {
      if (!phasePresent[i]) {
        indices[idx++] = i;
      }
    }
    return indices;
  }

  /**
   * Get the mass transfer rate at a specific node for a given component.
   *
   * @param nodeIndex The node index
   * @param componentNumber The component index
   * @return Mass transfer rate [mol/s] (positive = dissolution, negative = evaporation)
   */
  public double getNodeMassTransferRate(int nodeIndex, int componentNumber) {
    if (pipe == null || nodeIndex < 0 || nodeIndex >= numberOfNodes) {
      return 0.0;
    }
    if (usesSteadyVerticalMarch() && cumulativeMassTransfer != null) {
      return cumulativeMassTransfer[nodeIndex][componentNumber];
    }
    // Mass transfer rate = flux * area
    return pipe.getNode(nodeIndex).getFluidBoundary().getInterphaseMolarFlux(componentNumber)
        * pipe.getNode(nodeIndex).getInterphaseContactArea();
  }

  /**
   * Validate the mass transfer against literature correlations. Compares calculated Sherwood numbers against expected
   * ranges.
   *
   * @return ValidationResult containing pass/fail and diagnostic messages
   */
  public String validateMassTransferAgainstLiterature() {
    StringBuilder sb = new StringBuilder();
    sb.append("Mass Transfer Validation Report\n");
    sb.append("================================\n\n");

    // Get mass transfer summary
    double[] summary = getMassTransferSummary();
    sb.append(String.format("Total Dissolution: %.4e mol%n", summary[0]));
    sb.append(String.format("Total Evaporation: %.4e mol%n", summary[1]));
    sb.append(String.format("Net Transfer: %.4e mol%n%n", summary[2]));

    // Check phase status
    sb.append("Phase Status at Outlet:\n");
    sb.append(String.format("  Gas phase dissolved: %s%n", isGasPhaseCompletelyDissolved()));
    sb.append(String.format("  Liquid phase evaporated: %s%n%n", isLiquidPhaseCompletelyEvaporated()));

    // Sample node validation (middle node)
    if (pipe != null && numberOfNodes > 2) {
      int midNode = numberOfNodes / 2;
      sb.append(String.format("Sample Validation at Node %d:%n", midNode));

      // Get characteristic values
      double gasVelocity = pipe.getNode(midNode).getVelocity(0);
      double liquidVelocity = pipe.getNode(midNode).getVelocity(1);
      double diameter = pipe.getNode(midNode).getGeometry().getDiameter();

      sb.append(String.format("  Gas velocity: %.3f m/s%n", gasVelocity));
      sb.append(String.format("  Liquid velocity: %.3f m/s%n", liquidVelocity));
      sb.append(String.format("  Pipe diameter: %.4f m%n", diameter));

      // Expected Sherwood number ranges (from literature)
      // Typical laminar: Sh ~ 2-20, turbulent: Sh ~ 100-10000
      // Calculate kinematic viscosity: nu = mu / rho
      double gasKinVisc = pipe.getNode(midNode).getBulkSystem().getPhase(0).getViscosity()
          / pipe.getNode(midNode).getBulkSystem().getPhase(0).getDensity();
      double liqKinVisc = pipe.getNode(midNode).getBulkSystem().getPhase(1).getViscosity()
          / pipe.getNode(midNode).getBulkSystem().getPhase(1).getDensity();
      double Re_gas = gasVelocity * diameter / gasKinVisc;
      double Re_liq = liquidVelocity * diameter / liqKinVisc;

      sb.append(String.format("  Gas Reynolds number: %.1f%n", Re_gas));
      sb.append(String.format("  Liquid Reynolds number: %.1f%n", Re_liq));

      // Literature reference: Solbraa (2002), Hewitt & Hall-Taylor (1970)
      String regime = (Re_gas > 4000 && Re_liq > 4000) ? "turbulent"
          : (Re_gas > 4000 || Re_liq > 4000) ? "transitional" : "laminar";
      sb.append(String.format("  Flow regime: %s%n%n", regime));

      sb.append("Literature References:\n");
      sb.append("  - Solbraa (2002): Gas-oil mass transfer in pipelines\n");
      sb.append("  - Hewitt & Hall-Taylor (1970): Annular Two-Phase Flow\n");
      sb.append("  - Perry's Chemical Engineers' Handbook (8th ed.): Chapters 5 & 14\n");
    }

    return sb.toString();
  }

  /**
   * Get mass balance error for diagnostics. Compares inlet and outlet total moles accounting for transfer.
   *
   * @return Relative mass balance error (should be near zero for converged solution)
   */
  public double getMassBalanceError() {
    if (pipe == null || numberOfNodes < 2) {
      return 0.0;
    }
    double inletMoles = pipe.getNode(0).getBulkSystem().getTotalNumberOfMoles();
    double outletMoles = pipe.getNode(numberOfNodes - 1).getBulkSystem().getTotalNumberOfMoles();
    if (inletMoles > 1e-15) {
      return Math.abs(inletMoles - outletMoles) / inletMoles;
    }
    return 0.0;
  }
}
