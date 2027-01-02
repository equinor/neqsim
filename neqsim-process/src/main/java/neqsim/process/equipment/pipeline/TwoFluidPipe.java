package neqsim.process.equipment.pipeline;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.commons.lang3.SerializationUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.dynamics.ProcessStepListener;
import neqsim.process.equipment.pipeline.twophasepipe.ConservativeEnergyTransport;
import neqsim.process.equipment.pipeline.twophasepipe.ConservativeThermodynamicRecovery;
import neqsim.process.equipment.pipeline.twophasepipe.FlowRegimeDetector;
import neqsim.process.equipment.pipeline.twophasepipe.LagrangianSlugTracker;
import neqsim.process.equipment.pipeline.twophasepipe.LiquidAccumulationTracker;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.SandTransportStudy;
import neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic;
import neqsim.process.equipment.pipeline.twophasepipe.SlugFilmCoupling;
import neqsim.process.equipment.pipeline.twophasepipe.SlugTracker;
import neqsim.process.equipment.pipeline.twophasepipe.ThermodynamicCoupling;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidComponentTransport;
import neqsim.process.equipment.pipeline.twophasepipe.NonEquilibriumFilmTransfer;
import neqsim.process.equipment.pipeline.twophasepipe.FilmInterphaseTransfer;
import neqsim.process.equipment.pipeline.twophasepipe.HydrocarbonPoolTransfer;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidConservationEquations;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidSection;
import neqsim.process.equipment.pipeline.twophasepipe.closure.BubbleSizeClosure;
import neqsim.process.equipment.pipeline.twophasepipe.closure.InterfacialFriction.BubbleDragModel;
import neqsim.process.equipment.pipeline.twophasepipe.closure.InterfacialFriction;
import neqsim.process.equipment.pipeline.twophasepipe.closure.OilWaterFlowRegimeDetector.OilWaterFlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.closure.SlugForceBalance;
import neqsim.process.equipment.pipeline.twophasepipe.closure.SlugUnitModel;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.AnchoredIsothermalDensityModel;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.ConservativeStateLimiter;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.CoupledPressureMomentumSolver.GasDensityModel;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TimeIntegrator;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TwoFluidUnsplitIntegrator;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TwoFluidUnsplitIntegrator.PreparedInterval;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TwoFluidUnsplitModelAdapter.PhaseDensityModel;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TwoFluidUnsplitModelAdapter.PreparedStep;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TwoFluidUnsplitPublication;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.UnsplitTransientSolver;
import neqsim.process.equipment.separator.ReturnGasSource;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ControlValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.valve.ControlValveSizing;
import neqsim.process.util.monitor.TwoFluidPipeResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.PressureUnit;

/**
 * Two-fluid transient multiphase pipe model.
 *
 * <p>
 * Implements a full two-fluid model for 1D transient multiphase pipeline flow. Unlike the drift-flux based
 * {@link neqsim.process.equipment.pipeline.twophasepipe.TransientPipe}, this model solves separate momentum equations
 * for each phase and supports studies of:
 * </p>
 * <ul>
 * <li>Countercurrent flow</li>
 * <li>Slug flow dynamics</li>
 * <li>Terrain-induced liquid accumulation</li>
 * <li>Transient pressure waves</li>
 * </ul>
 *
 * <h2>Conservation Equations</h2>
 * <ul>
 * <li><b>Gas Mass:</b> ∂/∂t(α_g·ρ_g·A) + ∂/∂x(α_g·ρ_g·v_g·A) = Γ_g</li>
 * <li><b>Liquid Mass:</b> ∂/∂t(α_L·ρ_L·A) + ∂/∂x(α_L·ρ_L·v_L·A) = Γ_L</li>
 * <li><b>Gas Momentum:</b> ∂/∂t(α_g·ρ_g·v_g·A) + ∂/∂x(α_g·ρ_g·v_g²·A + α_g·P·A) = S_g</li>
 * <li><b>Liquid Momentum:</b> ∂/∂t(α_L·ρ_L·v_L·A) + ∂/∂x(α_L·ρ_L·v_L²·A + α_L·P·A) = S_L</li>
 * <li><b>Mixture Energy:</b> (optional)</li>
 * </ul>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * // Create two-phase fluid
 * SystemInterface fluid = new SystemSrkEos(300, 50);
 * fluid.addComponent("methane", 0.85);
 * fluid.addComponent("n-pentane", 0.15);
 * fluid.setMixingRule("classic");
 * fluid.setMultiPhaseCheck(true);
 *
 * // Create inlet stream
 * Stream inlet = new Stream("inlet", fluid);
 * inlet.setFlowRate(10, "kg/sec");
 * inlet.run();
 *
 * // Create two-fluid pipe
 * TwoFluidPipe pipe = new TwoFluidPipe("Pipeline", inlet);
 * pipe.setLength(5000); // 5 km
 * pipe.setDiameter(0.3); // 300 mm
 * pipe.setNumberOfSections(100);
 *
 * // Set terrain profile
 * double[] elevations = new double[100];
 * for (int i = 0; i < 100; i++) {
 *   elevations[i] = 50.0 * Math.sin(i * Math.PI / 50); // Undulating terrain
 * }
 * pipe.setElevationProfile(elevations);
 *
 * // Initialize steady state
 * pipe.run();
 *
 * // Transient simulation
 * UUID id = UUID.randomUUID();
 * for (int step = 0; step < 1000; step++) {
 *   pipe.runTransient(0.1, id); // 0.1 second steps
 * }
 *
 * // Get results
 * double[] pressures = pipe.getPressureProfile();
 * double[] holdups = pipe.getLiquidHoldupProfile();
 * double liquidInventory = pipe.getLiquidInventory("m3");
 * }</pre>
 *
 * <h2>References</h2>
 * <ul>
 * <li>Bendiksen, K.H. et al. (1991) - The Dynamic Two-Fluid Model OLGA</li>
 * <li>Taitel, Y. and Dukler, A.E. (1976) - Flow regime transitions</li>
 * <li>Issa, R.I. and Kempf, M.H.W. (2003) - Simulation of slug flow</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 * @see neqsim.process.equipment.pipeline.twophasepipe.TransientPipe
 * @see TwoFluidConservationEquations
 */
public class TwoFluidPipe extends Pipeline implements ReturnGasSource, ProcessStepListener {

  private static final long serialVersionUID = 1001;
  private static final Logger logger = LogManager.getLogger(TwoFluidPipe.class);
  /** Logger for lost or added plant mass. It is on in the shipped configuration, unlike the logger of the class. */
  private static final Logger plantMassLogger = LogManager.getLogger(TwoFluidPipe.class.getName() + ".plantMass");

  /**
   * Owner-bound result of advancing one complete transient interval on a detached pipe graph.
   *
   * <p>
   * A candidate can be inspected without changing the live pipe. It can be accepted once by its creating pipe, or
   * rolled back once after acceptance by a higher-level transaction coordinator. The owner rejects foreign, stale,
   * reused, and externally modified candidates.
   * </p>
   */
  public static final class TransientCandidate {
    private enum State {
      PREPARED, ACCEPTED, ROLLED_BACK
    }

    private final TwoFluidPipe owner;
    private final TwoFluidPipe candidate;
    private final byte[] baseState;
    private byte[] acceptedState;
    private State state = State.PREPARED;

    /** Create one private owner-bound candidate token. */
    private TransientCandidate(TwoFluidPipe owner, TwoFluidPipe candidate, byte[] baseState) {
      this.owner = owner;
      this.candidate = candidate;
      this.baseState = baseState;
    }

    /** @return candidate phase and total mass balance */
    public TwoFluidMassBalanceReport getMassBalanceReport() {
      return candidate.getLastMassBalanceReport();
    }

    /** @return candidate named-component balance, or {@code null} when component transport is disabled */
    public TwoFluidComponentConservationReport getComponentConservationReport() {
      return candidate.getLastComponentConservationReport();
    }

    /** @return candidate conservative-energy balance, or {@code null} when recovery is disabled */
    public TwoFluidConservativeEnergyReport getConservativeEnergyReport() {
      return candidate.getLastConservativeEnergyReport();
    }

    /** @return candidate pipe simulation time in seconds */
    public double getSimulationTimeSeconds() {
      return candidate.getSimulationTime();
    }
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create()
        .toJson(new TwoFluidPipeResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    TwoFluidPipeResponse response = new TwoFluidPipeResponse(this);
    response.applyConfig(cfg);
    return new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(response);
  }

  /** Numerical epsilon used only inside closure denominators; it is never a phase-state floor. */
  private static final double CLOSURE_DENOMINATOR_EPSILON = 1.0e-14;

  /** Part of a staggered step by which the last step of an interval can be longer, to leave no unusable remainder. */
  private static final double STAGGERED_REMAINDER_TOLERANCE = 1.0e-9;

  /** Volume fraction of a cell above which a phase counts as held by the cell when a flash is checked against it. */
  private static final double OCCUPIED_PHASE_VOLUME_FRACTION = 0.01;

  /** Smallest positive holdup used while solving a singular two-phase closure. */
  private static final double CLOSURE_SOLVER_HOLDUP_EPSILON = 1.0e-15;

  /**
   * No-slip fraction over which drift-flux distribution parameters are smoothly withdrawn near a pure-gas state.
   */
  private static final double DRIFT_FLUX_DEGENERACY_TRANSITION = 1.0e-3;

  /** Upper no-slip fraction for the trace-liquid asymptote of the stratified closure. */
  private static final double STRATIFIED_TRACE_LIQUID_TRANSITION = 1.0e-6;

  /** Geometric scan points used to bracket the thinnest stratified-film root. */
  private static final int STRATIFIED_ROOT_SCAN_POINTS = 60;

  /** Bendiksen (1984) horizontal Taylor bubble drift coefficient. */
  private static final double SLUG_DRIFT_HORIZONTAL_COEFFICIENT = 0.54;

  /** Bendiksen (1984) vertical Taylor bubble drift coefficient. */
  private static final double SLUG_DRIFT_VERTICAL_COEFFICIENT = 0.35;

  /** Bound on the Taylor bubble film holdup as a fraction of the slug body it separates. */
  private static final double SLUG_FILM_HOLDUP_FRACTION_OF_BODY = 0.9;

  /**
   * Brotz falling-film coefficient used for the liquid film draining around a Taylor bubble.
   *
   * <p>
   * Value 9.916 as used by Taitel and Barnea (1990) in {@code v_film = -9.916 sqrt(g D (1 - sqrt(1 - H_film)))}.
   * </p>
   */
  private static final double SLUG_FALLING_FILM_COEFFICIENT = 9.916;

  /** Bisection iterations for the Taylor bubble film mass balance. */
  private static final int SLUG_FILM_SOLVER_ITERATIONS = 60;

  /** Whether a phase reversed at the transmissive outlet during the transient run. */
  private boolean transientOutletBackflowClamped = false;

  /** Whether the interfacial-pressure stabilizer is advanced implicitly by the time integrator. */
  private boolean implicitInterfacialPressureCoupling = true;

  /**
   * Whether pressure, phase mass fluxes, and phase momenta are corrected in the same transient step.
   *
   * <p>
   * Off by default until the long-horizon liquid-rich and severe-slugging acceptance cases pass.
   */
  private boolean coupledPressureMomentumEnabled = false;

  /** True once the closed-boundary pressure warning has been logged for this pipe. */
  private transient boolean closedBoundaryPressureWarningLogged = false;

  /** True once the user has chosen the coupled pressure-momentum option explicitly. */
  private boolean coupledPressureMomentumExplicit = false;

  /** Whether any coupled nonlinear correction failed since the latest steady initialization. */
  private boolean transientCoupledPressureMomentumFailureDetected = false;

  /** Whether any coupled nonlinear pressure correction was limited since steady initialization. */
  private boolean transientCoupledPressureMomentumCorrectionLimited = false;

  /** Number of bounded nonlinear iterations, including rejected substeps, since steady initialization. */
  private long transientPressureLimitCount;
  /** First attempted substep start time with a bounded correction; NaN before any event. */
  private double firstTransientPressureLimitTime = Double.NaN;
  /** Smallest actual Newton damping among pressure-limit events. */
  private double minimumTransientPressureDamping = 1.0;

  /** Coupled nonlinear substeps rejected since the latest steady initialization. */
  private int transientCoupledPressureMomentumRejectedSubsteps = 0;

  /** Exact diagnostics for coupled nonlinear substeps rejected since steady initialization. */
  private String transientCoupledPressureMomentumFailureDiagnostic = "";

  /** Optional phase-resolved compressible volume supplying the inlet pressure boundary. */
  private UpstreamCompressibleVolume upstreamCompressibleVolume = null;

  /** Heat capacity ratio of the reference gas in the valve equation of IEC 60534-2-1. */
  private static final double IEC_REFERENCE_GAMMA = 1.40;
  /** Relative change of the outlet flow that is more than rounding. */
  private static final double OUTLET_FLOW_TOLERANCE = 1.0e-6;
  private boolean staggeredMomentum;
  private double additionalGasVolumeM3;
  private StaggeredPipeStep staggeredStep;
  /** Separator at the outlet that gives the outlet pressure and the returned gas, or null. */
  private Separator receivingSeparator;
  /** Dynamic valve between the outlet and the receiving separator, or null. */
  private ThrottlingValve receivingChoke;
  /** Pressure drop of that valve in the present transient call, or null without a valve. */
  private OutletChoke outletChoke;
  /** Dynamic valve before the inlet whose flow this pipe solves, or null. */
  private ThrottlingValve feedChoke;
  /** Flow law of that valve in the present transient call, or null without a valve. */
  private InletChoke inletChoke;
  /** Flow in kg/s that the last transient call of a severe-slugging pipe gave to the outlet stream, or NaN. */
  private double publishedOutletFlow = Double.NaN;
  /** True after the warning about an outlet flow that other equipment has changed is logged. */
  private boolean changedOutletWarningLogged;
  /** True after the warning about returned gas without a connected separator is logged. */
  private boolean returnGasWarningLogged;
  /** Whether successive transient calls extend one severe-slugging history. */
  private boolean accumulateSevereSluggingHistory;
  /** Whether the loads on the pipe are stored at accepted substeps of the staggered transient. */
  private boolean flowLoadHistoryEnabled;
  /** Shortest time between two stored loads in s. Zero stores every accepted substep. */
  private double flowLoadHistoryInterval;

  /** Default closed-flow fluid-side heat-transfer coefficient in W/(m2 K). */
  private static final double DEFAULT_STAGNANT_INNER_HEAT_TRANSFER_COEFFICIENT = 50.0;

  // ============ Geometry ============

  /** Total pipe length (m). */
  private double length = 1000.0;

  /** Pipe inner diameter (m). */
  private double diameter = 0.2;

  /** Pipe wall roughness (m). */
  private double roughness = 4.6e-5;

  /** Number of computational cells. */
  private int numberOfSections = 50;

  /** Elevation profile at each section (m). */
  private double[] elevationProfile;

  /** Explicit elevations at the N+1 finite-volume faces (m), or null for the legacy section-indexed convention. */
  private double[] cellFaceElevationProfile;

  // ============ Discretization ============

  /** Pipe sections with state. */
  private TwoFluidSection[] sections;

  /**
   * Minimum spatial step size across all sections (m). Used for CFL calculation. Equal to uniform dx when
   * sectionLengths is null.
   */
  private double dx;

  /**
   * Per-section lengths for non-uniform mesh (m). When null, all sections use uniform dx. Length must equal
   * numberOfSections and sum to total pipe length.
   */
  private double[] sectionLengths;

  // ============ Transient state ============

  /** Current simulation time (s). */
  private double simulationTime = 0;

  /** Maximum attempted substeps per call; zero retains the mode-dependent default. */
  private int maximumTransientSubsteps;

  /** Maximum simulation time (s). */
  private double maxSimulationTime = 3600;

  /** CFL number for time stepping (0 &lt; CFL &lt; 1). */
  private double cflNumber = 0.5;

  /** Gas velocity bound applied by section primitive recovery in m/s. */
  private static final double GAS_VELOCITY_RECOVERY_BOUND = 100.0;

  /** Oil and water velocity bound applied by section primitive recovery in m/s. */
  private static final double LIQUID_VELOCITY_RECOVERY_BOUND = 50.0;

  /** Smallest share of the cell mass for which a clipped recovered velocity rejects an adaptive substep. */
  private static final double VELOCITY_LIMITER_MINIMUM_MASS_FRACTION = 0.05;

  /**
   * Largest explicit friction step in friction relaxation times. Forward Euler for {@code du/dt = -u / tau} multiplies
   * the velocity by {@code 1 - dt / tau}, which grows with alternating sign above two relaxation times. The Runge-Kutta
   * methods of {@link TimeIntegrator} have limits of two or more.
   */
  private static final double EXPLICIT_FRICTION_STABILITY_LIMIT = 2.0;

  /** True from the start of a transient interval until it is complete, so a stopped interval leaves it set. */
  private boolean transientIntervalIncomplete;

  /** Adaptive substeps rejected because primitive recovery would have clipped a resolved velocity. */
  private long transientVelocityLimiterRejections;

  // ============ Sub-models ============

  /** Conservation equations solver. */
  private TwoFluidConservationEquations equations;

  /** Experimental pressure interpolation used only by independent unsplit preparation. */
  private boolean unsplitPressureInterpolationEnabled;

  /** Stage the legacy transient on an isolated serializable candidate; default false. */
  private boolean transactionalTransientEnabled;

  /** Opt-in conservative internal energy and volume thermodynamic recovery. */
  private boolean useConservativeEnergyRecovery;

  /** Accepted open-control-volume energy audit for conservative recovery. */
  private TwoFluidConservativeEnergyReport lastConservativeEnergyReport;

  /** Explicitly selected experimental unsplit solver, or null for the legacy integrator. */
  private UnsplitTransientSolver unsplitTransientSolver;

  /** Maximum attempted step in the explicitly selected unsplit route (s). */
  private double unsplitMaximumTimeStep;

  /** Persistent pressure-dependent EOS branches for consecutive accepted unsplit intervals. */
  private AnchoredIsothermalDensityModel unsplitDensityModel;

  /** Original pressure/temperature conditions defining the persistent frozen phase compositions. */
  private TwoFluidSection[] unsplitReferenceSections;

  /** Opt-in reduced shared mechanical slug closure; legacy correlations remain the default. */
  private boolean sharedSlugForceBalanceEnabled;

  /** Shared stateless mechanical evaluator. */
  private SlugForceBalance sharedSlugForceBalance = new SlugForceBalance();

  /** Steady slug-unit closure for the slug share of holdup and friction; on by default. */
  private boolean slugUnitClosureEnabled = true;

  /** Film holdup at which an annular film bridges the bore (Barnea 1986 blockage limit). */
  private static final double ANNULAR_FILM_BRIDGING_HOLDUP = 0.24;

  /** Half width of the bridging band, matching the flow-regime detector's level transition band. */
  private static final double SLUG_BRIDGING_BAND = 0.08;

  /** Inclination above which the stratified-layer bridging test no longer applies, radians. */
  private static final double SLUG_BRIDGING_MAX_INCLINATION = Math.toRadians(45.0);

  /** Stateless slug-unit evaluator. */
  private SlugUnitModel slugUnitModel = new SlugUnitModel();

  /** Time integrator. */
  private TimeIntegrator timeIntegrator;

  /** Flow regime detector. */
  private FlowRegimeDetector flowRegimeDetector;

  /** Liquid accumulation tracker. */
  private LiquidAccumulationTracker accumulationTracker;

  /** Slug tracker (simplified model). */
  private SlugTracker slugTracker;

  /** Detailed Lagrangian slug tracker. */
  private LagrangianSlugTracker lagrangianSlugTracker;

  /**
   * Slug tracking mode.
   */
  public enum SlugTrackingMode {
    /** Simplified slug unit model. */
    SIMPLIFIED,
    /** Detailed Lagrangian tracking. */
    LAGRANGIAN,
    /** Predictive interface motion and conservative slug/film reconstruction in the shared phase fluxes. */
    CONSERVATIVE_LAGRANGIAN,
    /** No slug tracking. */
    DISABLED
  }

  /** Current slug tracking mode. */
  private SlugTrackingMode slugTrackingMode = SlugTrackingMode.LAGRANGIAN;

  // ============ Boundary conditions ============

  /** Boundary condition type. */
  public enum BoundaryCondition {
    /** Constant pressure. */
    CONSTANT_PRESSURE,
    /** Constant mass flow. */
    CONSTANT_FLOW,
    /** Connected to stream. */
    STREAM_CONNECTED,
    /** Closed (no flow - blocked/shut-in). */
    CLOSED,
    /**
     * Characteristic-based (Riemann invariant). Incoming characteristics carry boundary data while outgoing
     * characteristics are extrapolated from the interior. Reduces spurious wave reflections during rapid transients
     * (valve closures, slug arrivals). Based on Toro (2009).
     */
    CHARACTERISTIC
  }

  /** Inlet boundary condition type. */
  private BoundaryCondition inletBCType = BoundaryCondition.STREAM_CONNECTED;

  /** Outlet boundary mode shared by the configuration methods and transient steps. */
  private volatile BoundaryCondition outletBCType = BoundaryCondition.CONSTANT_PRESSURE;

  /** Outlet pressure (Pa). */
  private double outletPressure;

  /** Independently specified thermodynamic donor for reversed outlet flow. */
  private SystemInterface outletBoundaryFluid;

  /** Optional thermodynamic reservoir for a pressure-driven inlet; null uses the connected inlet stream. */
  private SystemInterface inletBoundaryFluid;

  /** Flashed pressure-inlet donor used by the accepted component-transport interval. */
  private SystemInterface activeInletBoundaryFluid;

  /** Cached flash for an explicitly isolated pressure reservoir at the current prescribed pressure. */
  private transient SystemInterface pressureInletReservoirCache;

  /** Pressure represented by {@link #pressureInletReservoirCache}. */
  private transient double pressureInletReservoirCachePressure = Double.NaN;

  /** Number of pressure-reservoir flashes, exposed as a performance diagnostic. */
  private long pressureInletFlashCount;

  /** Flag indicating if outlet pressure was explicitly set. */
  private boolean outletPressureSet = false;

  /** Inlet pressure (Pa) - used when inletBCType is CONSTANT_PRESSURE. */
  private double inletPressure;

  /** Flag indicating if inlet pressure was explicitly set. */
  private boolean inletPressureSet = false;

  /** Inlet mass flow (kg/s) - used when inletBCType is CONSTANT_FLOW. */
  private double inletMassFlow;

  /** Flag indicating if inlet mass flow was explicitly set. */
  private boolean inletMassFlowSet = false;

  // ============ Settings ============

  /** Include energy equation. */
  private boolean includeEnergyEquation = false;
  /** Include mass transfer (flash/condensation). */
  private volatile boolean includeMassTransfer = false;

  /** Enable heat transfer from surroundings. */
  private boolean enableHeatTransfer = false;

  /** Surface temperature for heat transfer (K). */
  private double surfaceTemperature = 288.15;

  /** Overall or simple-model heat transfer coefficient (W/(m²·K)). */
  private double heatTransferCoefficient = 0.0;

  /** Fluid-side heat transfer coefficient used at zero local throughput (W/(m²·K)). */
  private double stagnantInnerHeatTransferCoefficient = DEFAULT_STAGNANT_INNER_HEAT_TRANSFER_COEFFICIENT;

  /** Mean velocity from which the fluid counts as flowing when U is split around the wall (m/s). */
  private static final double FLOWING_VELOCITY = 0.1;

  /** Heat transfer coefficient profile along pipe (W/(m²·K)). */
  private double[] heatTransferProfile = null;

  /** Surface temperature profile along pipe (K). */
  private double[] surfaceTemperatureProfile = null;

  /** Pipe wall thickness (m). */
  private double wallThickness = 0.02;

  /** Pipe wall density (kg/m³) - steel default. */
  private double wallDensity = 7850.0;

  /** Pipe wall specific heat capacity (J/(kg·K)) - steel default. */
  private double wallHeatCapacity = 500.0;

  /** Pipe wall temperature profile (K). */
  private double[] wallTemperatureProfile = null;
  /** Optional caller-owned initial wall state applied after every steady initialization. */
  private double[] initialWallTemperatureProfile = null;

  /**
   * Split the overall U into a flow-dependent fluid film and an outer wall-to-ambient path; default true. False keeps
   * the legacy equal split of the two resistances.
   */
  private boolean physicalWallFilmSplit = true;

  /** Soil/burial thermal resistance (m²·K/W). */
  private double soilThermalResistance = 0.0;

  /** Direct electrical heating power delivered to the fluid (W/m). */
  private double directElectricalHeatingPowerPerMeter = 0.0;

  /** Multi-layer radial heat-transfer calculator and public configuration template. */
  private MultilayerThermalCalculator thermalCalculator = null;

  /** Per-cell temperatures for every stateful radial layer in the multi-layer model. */
  private double[][] multilayerLayerTemperatureProfiles = null;

  /** Enable multi-layer thermal model (vs simple U-value). */
  private boolean useMultilayerThermalModel = false;

  /** Enable Joule-Thomson effect. */
  private boolean enableJouleThomson = true;

  /** Hydrate formation temperature (K). */
  private double hydrateFormationTemperature = 0.0;

  /** Wax appearance temperature (K). */
  private double waxAppearanceTemperature = 0.0;

  // ============ Junction/Bend Loss Coefficients ============

  /**
   * K-factors for local losses (bends, valves, fittings) at specific positions. Key = position (m), Value = K-factor
   * (dimensionless loss coefficient).
   */
  private java.util.Map<Double, Double> localLossKFactors = new java.util.HashMap<>();

  /**
   * Total equivalent length of fittings (m). Used when individual positions are not specified. The equivalent length is
   * added to the total pipe length for friction calculation.
   */
  private double equivalentLengthFittings = 0.0;

  /**
   * Number of 90-degree bends. K-factor = 0.3-0.5 per bend typically.
   */
  private int numberOf90DegreeBends = 0;

  /**
   * Number of 45-degree bends. K-factor = 0.15-0.25 per bend typically.
   */
  private int numberOf45DegreeBends = 0;

  /**
   * Inlet loss coefficient. K-factor for inlet effects (sharp-edge inlet K ~ 0.5, bell-mouth K ~ 0.05).
   */
  private double inletLossCoefficient = 0.0;

  /**
   * Outlet loss coefficient. K-factor for outlet effects (sudden expansion K ~ 1.0).
   */
  private double outletLossCoefficient = 0.0;

  /** Sections flagged for hydrate risk. */
  private boolean[] hydrateRiskSections = null;

  /** Sections flagged for wax risk. */
  private boolean[] waxRiskSections = null;

  /**
   * Insulation type presets with typical U-values.
   */
  public enum InsulationType {
    /** No insulation - bare steel in seawater. */
    NONE(150.0),
    /** Uninsulated subsea - typical bare pipe. */
    UNINSULATED_SUBSEA(25.0),
    /** Standard PU foam insulation. */
    PU_FOAM(10.0),
    /** Multi-layer insulation. */
    MULTI_LAYER(5.0),
    /** Pipe-in-pipe insulation. */
    PIPE_IN_PIPE(2.0),
    /** Vacuum insulated tubing. */
    VIT(0.5),
    /** Buried onshore pipeline. */
    BURIED_ONSHORE(3.0),
    /** Exposed onshore. */
    EXPOSED_ONSHORE(75.0);

    private final double uValue;

    InsulationType(double uValue) {
      this.uValue = uValue;
    }

    /**
     * Get the typical overall heat transfer coefficient.
     *
     * @return U-value in W/(m²·K)
     */
    public double getUValue() {
      return uValue;
    }
  }

  /** Current insulation type. */
  private InsulationType insulationType = InsulationType.NONE;

  /** Enable slug tracking. */
  private boolean enableSlugTracking = true;

  /** Outlet slug statistics. */
  private int outletSlugCount = 0;
  private double totalSlugVolumeAtOutlet = 0;
  private double lastSlugArrivalTime = 0;
  private double maxSlugLengthAtOutlet = 0;
  private double maxSlugVolumeAtOutlet = 0;

  /** Track which slugs have already been counted at outlet (by slug ID). */
  private java.util.Set<Integer> countedOutletSlugs = new java.util.HashSet<>();

  // ============ Literature-inspired model parameters ============

  /**
   * Selects the level of detail used for holdup and flow-regime closures.
   *
   * <p>
   * The enum name is retained for API compatibility. These modes are NeqSim implementations informed by published
   * multiphase-flow literature; they do not claim numerical equivalence with a commercial simulator.
   * </p>
   */
  public enum OLGAModelType {
    /**
     * Flow-regime-specific momentum, film, and slug closures.
     */
    FULL,
    /**
     * Reduced empirical closures for lower computational cost.
     */
    SIMPLIFIED,
    /**
     * Original NeqSim drift-flux closure for backward compatibility.
     */
    DRIFT_FLUX
  }

  /** Current literature-inspired closure set. Default is FULL. */
  private OLGAModelType olgaModelType = OLGAModelType.FULL;

  /**
   * Optional absolute liquid-holdup floor for explicitly configured fixed-floor mode.
   *
   * <p>
   * This value is applied only when minimum-slip enforcement is enabled and adaptive-only mode is disabled. It is not a
   * numerical positivity safeguard and is never applied to an absent phase.
   * </p>
   *
   * <p>
   * The actual minimum applied is the maximum of:
   * </p>
   * <ul>
   * <li>This base value (default 0.1%) in fixed-floor mode</li>
   * <li>A multiple of the no-slip holdup (lambdaL * minimumSlipFactor)</li>
   * </ul>
   * <p>
   * This ensures the minimum is physically reasonable for both lean gas (low liquid loading) and rich gas condensate
   * (high liquid loading) systems.
   * </p>
   *
   * <p>
   * The default is retained for backward-compatible fixed-floor studies; users are responsible for selecting a film
   * value supported by their fluid, pipe-wall wetting, and flow-regime data.
   * </p>
   */
  private double minimumLiquidHoldup = 0.001;

  /**
   * Slip factor applied to no-slip holdup to calculate adaptive minimum.
   *
   * <p>
   * The bound states that the gas moves at least this many times faster than the liquid; see
   * {@link #minimumSlipHoldup(double, double)} for the hold-up it implies. For gas-dominant systems typical slip ratios
   * range from 1.5 to 3.0. The default of 2.0 reduces to twice the no-slip fraction at low liquid loading, which
   * accounts for liquid accumulation due to slip while keeping the minimum from being unrealistically high for lean gas
   * systems.
   * </p>
   */
  private double minimumSlipFactor = 2.0;

  /**
   * Use only adaptive (correlation-based) minimum, without absolute floor.
   *
   * <p>
   * When true, the minimum holdup is calculated purely from flow correlations (Beggs-Brill type) without enforcing the
   * absolute minimumLiquidHoldup floor. This allows the model to predict very low holdups for lean gas systems where
   * the physical holdup may be below 1%.
   * </p>
   * <p>
   * Default is true for better handling of lean gas systems.
   * </p>
   */
  private boolean useAdaptiveMinimumOnly = true;

  /**
   * Enable the minimum-slip closure constraint.
   *
   * <p>
   * When enabled (default), applies a correlation-based lower bound that vanishes with the no-slip liquid fraction.
   * When disabled, no minimum-slip bound is applied. Neither setting creates mass for an absent phase.
   * </p>
   */
  private boolean enforceMinimumSlip = true;

  /**
   * Calibration multiplier applied to the steady-state closure liquid holdup (1.0 = closure used unchanged).
   *
   * <p>
   * It scales the holdup returned by the selected closure set for a section that carries both gas and liquid. It is a
   * tuning lever for matching a measured hydrostatic head, not a physical closure.
   * </p>
   */
  private double liquidHoldupMultiplier = 1.0;

  // ============ Annular Film Closure Parameters ============

  /**
   * Minimum film thickness for annular flow (m).
   *
   * <p>
   * A nonzero film floor is applied only in explicit fixed-floor mode: minimum-slip enforcement enabled, adaptive-only
   * mode disabled, and a positive {@link #minimumLiquidHoldup}. The stored default is 0.1 mm. It is a user-selectable
   * wetting-film assumption, not a numerical phase-presence threshold.
   * </p>
   */
  private double minimumFilmThickness = 0.0001; // 0.1 mm

  /**
   * Entrainment fraction in annular flow.
   *
   * <p>
   * Fraction of liquid entrained as droplets in the gas core. Affects the distribution between film flow and droplet
   * flow in annular regime. The implementation uses an Ishii-Mishima correlation.
   * </p>
   */
  private double annularEntrainmentFraction = 0.0;

  /**
   * Enable the literature-inspired annular film closure.
   *
   * <p>
   * When enabled, the closure accounts for film momentum and liquid entrainment in the gas core. A configured minimum
   * film is active only in explicit fixed-floor mode.
   * </p>
   */
  private boolean enableAnnularFilmModel = true;

  // ============ Terrain Tracking Parameters ============

  /**
   * Enable empirical NeqSim terrain tracking.
   *
   * <p>
   * When enabled, the empirical NeqSim closure identifies terrain extrema, tracks liquid accumulation in valleys, and
   * initiates terrain slugs when configured thresholds are exceeded. It is not an implementation of a proprietary
   * commercial-simulator algorithm.
   * </p>
   */
  private boolean enableTerrainTracking = true;

  /**
   * Critical holdup for terrain-induced slug initiation.
   *
   * <p>
   * When liquid holdup in a low point exceeds this value, a terrain-induced slug is initiated. The default 0.6 is an
   * empirical NeqSim setting, not a published commercial-simulator default.
   * </p>
   */
  private double terrainSlugCriticalHoldup = 0.6;

  /**
   * Liquid fallback coefficient for uphill sections.
   *
   * <p>
   * Controls how much liquid falls back in uphill sections when gas velocity is insufficient to carry liquid upward.
   * Higher values mean more liquid accumulation. The default 0.3 is an empirical NeqSim setting.
   * </p>
   */
  private double liquidFallbackCoefficient = 0.3;

  /**
   * Enable empirical terrain-slug and riser-base liquid-fallback closures.
   *
   * <p>
   * The serialized field name is retained for compatibility. These local closures are separate from the explicit
   * flowline-riser system diagnostic.
   * </p>
   */
  private boolean enableSevereSlugModel = true;

  // ============ Historical Alternate Flow Regime Parameters ============

  /**
   * Use the historical NeqSim alternate flow-regime closure instead of Taitel-Dukler.
   *
   * <p>
   * The serialized field and public method names are retained for compatibility. The closure is literature-inspired;
   * the name does not establish equivalence with or reproduce a proprietary commercial flow-regime map.
   * </p>
   */
  private boolean useOLGAFlowRegimeMap = true;

  /**
   * Flow regime transition hysteresis factor.
   *
   * <p>
   * NeqSim applies this hysteresis to prevent rapid switching between flow regimes. A value of 0.1 means a 10% band
   * around transition boundaries.
   * </p>
   */
  private double flowRegimeHysteresis = 0.1;

  /** Update thermodynamics every N steps. */
  private int thermodynamicUpdateInterval = 10;

  /** Advance gas and oil density at frozen composition between property updates when phases exchange no mass. */
  private volatile boolean frozenCompositionDensityUpdate = true;

  // ============ Steady-State Solver Configuration ============

  /**
   * Under-relaxation factor for steady-state pressure and holdup updates.
   *
   * <p>
   * Values between 0 and 1. Lower values improve stability at the cost of slower convergence. Default 0.5; the solver
   * ramps from 0.3 up to this value over the first iterations.
   * </p>
   */
  private double ssUnderRelaxation = 0.5;

  /**
   * Flash calculation interval during steady-state iterations.
   *
   * <p>
   * A TP-flash is performed for every section only every {@code ssFlashInterval} iterations. Reducing flash frequency
   * from every iteration to every 5th cuts the dominant cost of the steady-state solver without significantly affecting
   * accuracy.
   * </p>
   */
  private int ssFlashInterval = 3;

  /**
   * Maximum wall-clock time for the steady-state solver (seconds).
   *
   * <p>
   * If the solver has not converged within this time, it stops with the best available profile and logs a warning.
   * Prevents truly infinite run times for difficult configurations.
   * </p>
   *
   * <p>
   * A long transmission line needs a few hundred sweeps to settle its pressure profile against the updated section
   * densities; a 74 km line at 320 sections takes about 50 s. The budget has to leave room for that, otherwise the
   * guard silently truncates the solve and {@link #isSteadyStateConverged()} reports false on an otherwise ordinary
   * case.
   * </p>
   */
  private double ssMaxWallClockTime = 300.0;

  /**
   * Use per-phase wall shear for the friction gradient where the phases are separated.
   *
   * <p>
   * Off by default. It is the more consistent description and cuts the three-phase pressure-drop error from +190% to
   * +17%, but because it uses the real liquid-layer geometry it also amplifies the outstanding hold-up deficit, which
   * the mixture correlation masks. On the lean gas-condensate reference line it moves the pressure drop from about +5%
   * to about +16% and drives the highest rate onto the pressure floor. It becomes the right default once hold-up is
   * corrected.
   * </p>
   */
  private boolean useSeparatedFrictionModel = true;

  /**
   * Charge the annular share of the wall friction at the flowing (no-slip) mixture density.
   *
   * <p>
   * See {@link #setAnnularFlowingDensityFriction(boolean)} for the comparison supporting this option.
   * </p>
   */
  private volatile boolean useFlowingDensityAnnularFriction;

  /** Use the connected stream's phase mass fractions for a source-free, phase-metered inlet. */
  private volatile boolean useStreamPhaseSplit;

  /** Last feed object used for a transient inlet flash. A replacement can carry a different EOS or components. */
  private transient SystemInterface splitFeed;
  /** Temperature (K), inlet-cell pressure (Pa) and overall mole fractions at the last transient inlet flash. */
  private transient double[] splitState;
  /** Gas, oil and aqueous mass fractions at {@link #splitState}. */
  private transient double[] splitFractions;

  /** Relative inlet pressure change above which the source-free feed split is evaluated again. */
  private static final double FEED_SPLIT_PRESSURE_TOLERANCE = 1.0e-6;

  /** Gravitational acceleration used in the steady energy balance, m/s2. */
  private static final double GRAVITY_ACCELERATION = 9.81;

  /** Relative temperature perturbation for the equilibrium heat-capacity derivative, K. */
  private static final double THERMAL_DERIVATIVE_TEMPERATURE_STEP = 0.5;

  /** Pressure perturbation for the equilibrium enthalpy-pressure derivative, Pa. */
  private static final double THERMAL_DERIVATIVE_PRESSURE_STEP = 0.5e5;

  /** Per-section equilibrium heat capacity from the last steady thermal refresh, J/(kg K). */
  private double[] steadyThermalCp;

  /** Per-section equilibrium Joule-Thomson coefficient from the last steady thermal refresh, K/Pa. */
  private double[] steadyThermalJouleThomson;

  /** Steady thermal sweeps since initialization, used to refresh the derivatives on the flash cadence. */
  private int steadyThermalCalls;

  /** Calibrate the transient operator so the steady handoff is a fixed point (default true). */
  private boolean steadyConsistentTransient = true;

  /** Whether the steady-consistency correction has been calibrated since the last steady solve. */
  private boolean steadyConsistencyCalibrated = false;

  /** Inlet mass flow of the last steady solve, kg/s. */
  private double steadyCalibrationInletFlow = Double.NaN;

  /** Outlet pressure of the last steady solve, Pa. */
  private double steadyCalibrationOutletPressure = Double.NaN;

  /** Joule-Thomson coefficient of the steady reference fluid for the transient update, K/Pa; NaN until needed. */
  private double transientJouleThomson = Double.NaN;

  /** Heat capacity of the steady reference fluid for the transient update, J/(kg K); NaN until needed. */
  private double transientHeatCapacity = Double.NaN;

  /**
   * Fraction of the inlet pressure the line must lose before the density coupling is taken to matter for steady-state
   * convergence. Below this the fluid density is uniform to within about the same fraction, so the pressure profile
   * cannot be materially wrong for want of a thermodynamic update.
   */
  private static final double SS_DENSITY_COUPLING_PRESSURE_FRACTION = 0.01;

  /**
   * Upper bound on the oil-over-water slip ratio {@code v_oil / v_water} used to close the three-phase holdup split.
   * Beyond roughly this ratio the layers no longer behave as a co-current stratified pair.
   */
  private static final double MAX_OIL_WATER_SLIP_RATIO = 4.0;

  /**
   * Plateau value of {@code S - 1} for the oil-over-water slip ratio in stratified liquid flow, where S is
   * {@code v_oil / v_water}. Water settles towards the pipe bottom and lags the oil layer, so the in-situ water
   * fraction sits above the transported one until the liquid disperses.
   */
  private static final double OIL_WATER_SLIP_PLATEAU = 1.75;

  /**
   * Liquid Froude number above which oil and water are dispersed and travel together, so the slip ratio returns to one.
   */
  private static final double OIL_WATER_SLIP_CRITICAL_FROUDE = 3.0;

  /**
   * Set when the last steady-state initialization was stopped by the wall-clock guard.
   *
   * <p>
   * Wall-clock truncation makes the initial condition depend on machine speed, so reproducible studies should check
   * this flag instead of silently accepting a machine-dependent starting profile.
   * </p>
   */
  private boolean ssWallClockLimited = false;

  /**
   * Lower bound applied to every section pressure during the steady-state march (Pa).
   *
   * <p>
   * The clamp keeps the marching solver numerically alive when the line has no deliverability, but a profile resting on
   * it is not a solution of the momentum balance. {@link #ssPressureFloorLimited} records that so it cannot be mistaken
   * for one.
   * </p>
   */
  private static final double MIN_SECTION_PRESSURE_PA = 1.0e5;

  /** Relative tolerance for source-free total phase mass transport in steady state. */
  private static final double SS_MASS_FLUX_TOLERANCE = 1.0e-8;

  /** Set when the converged steady-state profile rests on {@link #MIN_SECTION_PRESSURE_PA}. */
  private boolean ssPressureFloorLimited = false;

  /** Iterations used by the last steady-state refinement loop. */
  private int ssIterationsUsed = 0;

  /**
   * User-specified iteration limit for the steady-state refinement loop.
   *
   * <p>
   * Zero or negative means the limit is derived from the section count.
   * </p>
   */
  private int ssMaxIterations = 0;

  /** True when the last steady-state refinement loop met its tolerance. */
  private boolean ssConverged = false;

  /** Detailed outcome of the most recent steady-state initialization. */
  private SteadyStateConvergenceReport steadyStateConvergenceReport = new SteadyStateConvergenceReport(
      SteadyStateConvergenceReport.TerminationReason.NOT_RUN, 0, 1.0e-4, Double.POSITIVE_INFINITY,
      Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
      Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, SS_MASS_FLUX_TOLERANCE);

  /** Current step count. */
  private int currentStep = 0;

  /**
   * Enable adaptive timestepping that detects instability and reduces dt automatically.
   *
   * <p>
   * When enabled, the solver: (1) recomputes CFL-stable dt each sub-step based on current velocities, (2) detects
   * instability (diverging pressure/holdup) and halves dt with retry, (3) grows dt back toward the CFL limit when
   * stable.
   * </p>
   */
  private boolean enableAdaptiveTimestepping = false;

  /**
   * Maximum pressure allowed before adaptive dt reduction triggers (Pa). Default 1000 bara.
   */
  private double adaptiveMaxPressure = 1000.0e5;

  /**
   * Maximum allowed pressure change ratio per sub-step before triggering dt reduction. Default 0.2 (200% change per
   * sub-step — catches genuine blow-up, not normal transient dynamics).
   */
  private double adaptiveMaxPressureChangeRatio = 2.0;

  /**
   * Current adaptive dt multiplier (starts at 1.0, reduced on instability, slowly grows back).
   */
  private double adaptiveDtFactor = 1.0;

  /**
   * Restore adaptive stepping for checkpoints written before the multiplier was serialized.
   *
   * @param input serialized pipe state
   * @throws IOException if the state cannot be read
   * @throws ClassNotFoundException if a serialized class is unavailable
   */
  private void readObject(ObjectInputStream input) throws IOException, ClassNotFoundException {
    input.defaultReadObject();
    // Older streams omit this formerly transient field and therefore restore zero.
    if (adaptiveDtFactor == 0.0) {
      adaptiveDtFactor = 1.0;
    }
    pressureInletReservoirCachePressure = Double.NaN;
  }

  /**
   * Minimum adaptive dt factor to prevent timestep from becoming infinitesimally small.
   */
  private static final double MIN_ADAPTIVE_DT_FACTOR = 0.01;

  /**
   * Growth rate for adaptive dt factor per stable sub-step (multiplicative). Controls how quickly the timestep recovers
   * after a reduction.
   */
  private static final double ADAPTIVE_DT_GROWTH = 1.05;

  /** Flag indicating transient mode (inlet P is free, not fixed from stream). */
  private boolean isTransientMode = false;

  /** Discrete mass balance from the most recent transient call. */
  private TwoFluidMassBalanceReport lastMassBalanceReport = null;

  /** True between the start and the end of an outer process step. A copy or stored state is outside any step. */
  private transient boolean processStepOpen = false;

  /** Mass balance over all accepted sub-steps of the most recent outer process step. */
  private TwoFluidMassBalanceReport processStepMassBalanceReport = null;

  /** Discrete sensible/latent thermal balance from the most recent thermal transient call. */
  private TwoFluidThermalEnergyBalanceReport lastThermalEnergyBalanceReport = null;

  /** Enable opt-in component inventories and transport in every hydrodynamic phase and cell. */
  private boolean componentTransportEnabled = false;

  /** Opt-in isothermal component-specific gas/aqueous transfer closure. */
  private NonEquilibriumFilmTransfer nonEquilibriumFilmTransfer;

  /** Opt-in conservative finite-rate gas/oil pool-transfer closure. */
  private HydrocarbonPoolTransfer hydrocarbonPoolTransfer;

  /** Diagnostics from the latest accepted pool-transfer stage. */
  private HydrocarbonPoolTransfer.Result lastHydrocarbonPoolTransferResult;

  /** Opt-in non-equilibrium gas/oil transfer from the multicomponent film model. */
  private FilmInterphaseTransfer filmInterphaseTransfer;

  /** Diagnostics from the latest film-transfer stage. */
  private FilmInterphaseTransfer.Result lastFilmInterphaseTransferResult;

  /** Independently specified residual liquid, cloned on configuration. */
  private SystemInterface initialAqueousFluid;

  /** Initial aqueous volume fractions in physical cells. */
  private double[] initialAqueousHoldup;

  /** Fail-loud relative tolerance for component balance, boundedness, and phase-mass synchronization. */
  private double componentConservationTolerance = 1.0e-8;

  /** Retain one immutable component report per accepted outer transient call. */
  private boolean storeComponentConservationHistory = false;

  /** Distributed component state, initialized after the steady-state hydrodynamic solve. */
  private TwoFluidComponentTransport componentTransport = null;

  /** Component diagnostics from the most recent transient call. */
  private TwoFluidComponentConservationReport lastComponentConservationReport = null;

  /** Accepted component reports retained since the latest steady initialization. */
  private List<TwoFluidComponentConservationReport> componentConservationReports = new ArrayList<>();

  /** Simulation times aligned with {@link #componentConservationReports}. */
  private List<Double> componentConservationTimes = new ArrayList<>();

  // ============ Results storage ============

  /** Pressure profile (Pa). */
  private double[] pressureProfile;

  /** Highest accepted cell-centre pressure in the latest transient interval (Pa); null before a transient call. */
  private double[] lastIntervalPeakPressurePa;

  /** Simulation time of each entry in {@link #lastIntervalPeakPressurePa} (s). */
  private double[] lastIntervalPeakPressureTimeS;

  /** Highest accepted inlet-face mechanical pressure in the latest transient interval (Pa). */
  private volatile double lastIntervalPeakInletFacePressurePa = Double.NaN;

  /** Simulation time of {@link #lastIntervalPeakInletFacePressurePa} (s). */
  private volatile double lastIntervalPeakInletFacePressureTimeS = Double.NaN;

  /** True when the latest interval envelope includes every accepted internal substep. */
  private volatile boolean lastIntervalPeakSubstepResolved;

  /** Temperature profile (K). */
  private double[] temperatureProfile;

  /** Liquid holdup profile. */
  private double[] liquidHoldupProfile;

  /** Gas velocity profile (m/s). */
  private double[] gasVelocityProfile;

  /** Liquid velocity profile (m/s). */
  private double[] liquidVelocityProfile;

  // ============ Thermodynamic reference ============

  /** Reference fluid for flash calculations. */
  private SystemInterface referenceFluid;

  /**
   * Constructor with name only.
   *
   * @param name Equipment name
   */
  public TwoFluidPipe(String name) {
    super(name);
    initSubModels();
  }

  /**
   * Constructor with inlet stream.
   *
   * @param name Equipment name
   * @param inStream Inlet stream
   */
  public TwoFluidPipe(String name, StreamInterface inStream) {
    super(name, inStream);
    initSubModels();
  }

  /**
   * Initialize sub-models.
   */
  private void initSubModels() {
    equations = new TwoFluidConservationEquations();
    // Pressure traction must balance a stationary phase contact even when Bestion
    // stabilization is disabled. This is a consistency term, not an extra drag law.
    equations.setConsistentPhasePressureEnabled(true);
    timeIntegrator = new TimeIntegrator(TimeIntegrator.Method.RK4);
    timeIntegrator.setCoupledPressureMomentumGasDensityModel(GasDensityModel.POLYTROPIC);
    timeIntegrator.setCoupledPressureMomentumCheckerboardCorrectionEnabled(true);
    flowRegimeDetector = new FlowRegimeDetector();
    accumulationTracker = new LiquidAccumulationTracker();
    slugTracker = new SlugTracker();
    lagrangianSlugTracker = new LagrangianSlugTracker();
    lagrangianSlugTracker
        .setConservativeFilmCouplingEnabled(slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN);

    timeIntegrator.setCflNumber(cflNumber);

    // Reset outlet slug statistics
    outletSlugCount = 0;
    totalSlugVolumeAtOutlet = 0;
    lastSlugArrivalTime = 0;
    maxSlugLengthAtOutlet = 0;
    maxSlugVolumeAtOutlet = 0;
    countedOutletSlugs.clear();
  }

  /**
   * Initialize pipe sections with inlet conditions.
   */
  private void initializeSections() {
    if (cellFaceElevationProfile != null) {
      validateCellFaceElevationProfile(cellFaceElevationProfile);
    }
    if (sectionLengths != null) {
      // Non-uniform mesh: use per-section lengths
      numberOfSections = sectionLengths.length;
      dx = sectionLengths[0];
      for (double sl : sectionLengths) {
        dx = Math.min(dx, sl);
      }
    } else {
      // Uniform mesh
      dx = length / numberOfSections;
    }
    sections = new TwoFluidSection[numberOfSections];

    staggeredStep = null;
    isTransientMode = false;
    // Reset slug tracking state on re-initialization
    outletSlugCount = 0;
    totalSlugVolumeAtOutlet = 0;
    lastSlugArrivalTime = 0;
    maxSlugLengthAtOutlet = 0;
    maxSlugVolumeAtOutlet = 0;
    countedOutletSlugs.clear();
    simulationTime = 0;
    setTime(0.0);
    timeIntegrator.reset();

    // Get inlet properties
    SystemInterface inletFluid = getInletStream().getFluid();
    double P_in = inletFluid.getPressure("Pa");
    double T_in = inletFluid.getTemperature("K");

    // Store reference fluid for flash calculations
    referenceFluid = inletFluid.clone();
    steadyThermalCp = null;
    steadyThermalJouleThomson = null;
    steadyThermalCalls = 0;
    equations.setThermodynamicCoupling(new ThermodynamicCoupling(referenceFluid));
    equations.setLocalEquilibriumStates(null);

    // Calculate inlet phase properties - initialize with defaults
    double rhoG = 1.0, rhoL = 800.0, muG = 1e-5, muL = 1e-3;
    double cG = 340, cL = 1200, hG = 0, hL = 0, sigma = 0.02;
    double alphaL = 0.0, alphaG = 1.0; // Default to single-phase gas

    // Three-phase specific properties
    double rhoOil = 800.0, rhoWater = 1000.0;
    double oilSoundSpeed = 0.0, waterSoundSpeed = 0.0;
    double muOil = 1e-3, muWater = 1e-3;
    double inletWaterCut = 0.0;
    double inletOilFraction = 1.0;
    boolean isThreePhase = false;
    boolean hasOil = false;
    boolean hasWater = false;

    // Determine phase fractions based on number of phases
    int numPhases = inletFluid.getNumberOfPhases();

    // Determine which phases are present (check for all cases)
    boolean hasGas = inletFluid.hasPhaseType("gas");
    hasOil = inletFluid.hasPhaseType("oil");
    hasWater = inletFluid.hasPhaseType("aqueous");

    if (numPhases == 1) {
      // Single-phase flow
      if (hasGas) {
        // Pure gas
        alphaG = 1.0;
        alphaL = 0.0;
        rhoG = inletFluid.getPhase("gas").getDensity("kg/m3");
        muG = inletFluid.getPhase("gas").getViscosity("kg/msec");
        cG = inletFluid.getPhase("gas").getSoundSpeed();
        hG = inletFluid.getPhase("gas").getEnthalpy("J/kg");
        // Set liquid properties to dummy values (won't be used)
        rhoL = rhoG;
        muL = muG;
        logger.info("Single-phase gas flow");
      } else if (hasOil) {
        // Pure oil
        alphaG = 0.0;
        alphaL = 1.0;
        rhoL = inletFluid.getPhase("oil").getDensity("kg/m3");
        muL = inletFluid.getPhase("oil").getViscosity("kg/msec");
        cL = inletFluid.getPhase("oil").getSoundSpeed();
        hL = inletFluid.getPhase("oil").getEnthalpy("J/kg");
        rhoOil = rhoL;
        muOil = muL;
        // Set gas properties to dummy values
        rhoG = rhoL;
        muG = muL;
        logger.info("Single-phase oil flow");
      } else if (hasWater) {
        // Pure water
        alphaG = 0.0;
        alphaL = 1.0;
        rhoL = inletFluid.getPhase("aqueous").getDensity("kg/m3");
        muL = inletFluid.getPhase("aqueous").getViscosity("kg/msec");
        cL = inletFluid.getPhase("aqueous").getSoundSpeed();
        hL = inletFluid.getPhase("aqueous").getEnthalpy("J/kg");
        rhoWater = rhoL;
        muWater = muL;
        // Set gas properties to dummy values
        rhoG = rhoL;
        muG = muL;
        logger.info("Single-phase water flow");
      }
    } else {
      // Two-phase or multi-phase flow
      if (hasGas) {
        rhoG = inletFluid.getPhase("gas").getDensity("kg/m3");
        muG = inletFluid.getPhase("gas").getViscosity("kg/msec");
        cG = inletFluid.getPhase("gas").getSoundSpeed();
        hG = inletFluid.getPhase("gas").getEnthalpy("J/kg");
      }

      // Handle all liquid-containing phase combinations

      if (hasOil && hasWater) {
        // Three-phase flow: combine oil and water as effective liquid
        isThreePhase = true;
        rhoOil = inletFluid.getPhase("oil").getDensity("kg/m3");
        rhoWater = inletFluid.getPhase("aqueous").getDensity("kg/m3");
        muOil = inletFluid.getPhase("oil").getViscosity("kg/msec");
        muWater = inletFluid.getPhase("aqueous").getViscosity("kg/msec");
        double volOil = phaseVolumetricFlow(inletFluid, "oil");
        double volWater = phaseVolumetricFlow(inletFluid, "aqueous");
        double volLiquid = volOil + volWater;

        // Water cut = water volume / total liquid volume
        inletWaterCut = volWater / volLiquid;
        inletOilFraction = 1.0 - inletWaterCut;

        // Volume-weighted average liquid density
        rhoL = inletOilFraction * rhoOil + inletWaterCut * rhoWater;

        // Effective viscosity using Brinkman equation for emulsions
        if (inletOilFraction > 0.5) {
          // Oil continuous phase
          muL = muOil * Math.pow(1.0 - inletWaterCut, -2.5);
        } else {
          // Water continuous phase
          muL = muWater * Math.pow(1.0 - inletOilFraction, -2.5);
        }

        oilSoundSpeed = inletFluid.getPhase("oil").getSoundSpeed();
        waterSoundSpeed = inletFluid.getPhase("aqueous").getSoundSpeed();
        hL = calculateLiquidSpecificEnthalpy(inletFluid, inletWaterCut);

        if (inletFluid.hasPhaseType("gas")) {
          // Initialize interfacial properties before getting surface tension
          inletFluid.getInterphaseProperties().init(inletFluid);
          try {
            double sigmaCalc = inletFluid.getInterphaseProperties().getSurfaceTension(inletFluid.getPhaseIndex("gas"),
                inletFluid.getPhaseIndex("oil"));
            // Only use calculated value if it's reasonable (> 1e-6 N/m)
            if (sigmaCalc > 1e-6) {
              sigma = sigmaCalc;
            } else {
              // Default gas-oil IFT: ~20 mN/m (typical hydrocarbon system)
              sigma = 0.020;
              logger.warn(
                  "Interfacial tension calculation returned invalid value ({} N/m). Using default gas-oil IFT: {} N/m",
                  sigmaCalc, sigma);
            }
          } catch (Exception e) {
            // Default gas-oil IFT: ~20 mN/m
            sigma = 0.020;
            logger.warn("Interfacial tension calculation failed. Using default gas-oil IFT: {} N/m. Error: {}", sigma,
                e.getMessage());
          }
        }

        logger.info("Three-phase flow detected: water cut = {}%, oil fraction = {}%", inletWaterCut * 100,
            inletOilFraction * 100);

      } else if (hasOil || hasWater) {
        // Two-phase with single liquid type
        String liqPhase = hasOil ? "oil" : "aqueous";
        rhoL = inletFluid.getPhase(liqPhase).getDensity("kg/m3");
        muL = inletFluid.getPhase(liqPhase).getViscosity("kg/msec");
        cL = inletFluid.getPhase(liqPhase).getSoundSpeed();
        hL = inletFluid.getPhase(liqPhase).getEnthalpy("J/kg");
        if (inletFluid.hasPhaseType("gas")) {
          // Initialize interfacial properties before getting surface tension
          inletFluid.getInterphaseProperties().init(inletFluid);
          try {
            double sigmaCalc = inletFluid.getInterphaseProperties().getSurfaceTension(inletFluid.getPhaseIndex("gas"),
                inletFluid.getPhaseIndex(liqPhase));
            // Only use calculated value if it's reasonable (> 1e-6 N/m)
            if (sigmaCalc > 1e-6) {
              sigma = sigmaCalc;
            } else {
              // Use appropriate default based on liquid type
              // Gas-water: ~72 mN/m, Gas-oil: ~20 mN/m
              sigma = "aqueous".equals(liqPhase) ? 0.072 : 0.020;
              logger.warn(
                  "Interfacial tension calculation returned invalid value ({} N/m). Using default gas-{} IFT: {} N/m",
                  sigmaCalc, liqPhase, sigma);
            }
          } catch (Exception e) {
            // Use appropriate default based on liquid type
            sigma = "aqueous".equals(liqPhase) ? 0.072 : 0.020;
            logger.warn("Interfacial tension calculation failed. Using default gas-{} IFT: {} N/m. Error: {}", liqPhase,
                sigma, e.getMessage());
          }
        }
      }

      // Calculate holdup from volumetric phase fractions
      if (hasGas) {
        double volGas = phaseVolumetricFlow(inletFluid, "gas");
        double volTotal = volGas + phaseVolumetricFlow(inletFluid, "oil") + phaseVolumetricFlow(inletFluid, "aqueous");
        alphaG = volGas / volTotal;
        alphaL = 1.0 - alphaG;
      } else if (hasOil && hasWater) {
        // Oil-water flow (no gas) - treat as two-phase liquid-liquid flow
        // alphaG represents oil (lighter liquid), alphaL represents water (heavier)
        double volOil = phaseVolumetricFlow(inletFluid, "oil");
        double volWater = phaseVolumetricFlow(inletFluid, "aqueous");
        double volTotal = volOil + volWater;
        // Use gas holdup as oil fraction, liquid holdup as water fraction for oil-water
        alphaG = 0.0; // No gas
        alphaL = 1.0; // All liquid
        // Track oil-water split internally
        inletWaterCut = volWater / volTotal;
        inletOilFraction = 1.0 - inletWaterCut;
        isThreePhase = true; // Use three-fluid tracking even without gas
        logger.info("Oil-water flow (no gas): water cut = {}%", inletWaterCut * 100);
      }
    }

    // Create sections
    double area = Math.PI * diameter * diameter / 4.0;
    double massFlow = getInletStream().getFlowRate("kg/sec");
    double rhoMixInit = alphaG * rhoG + alphaL * rhoL;
    double vMix = massFlow / (area * Math.max(rhoMixInit, 1.0));

    // Physics-based initial pressure estimate using Darcy-Weisbach
    double muMixInit = alphaG * muG + alphaL * muL;
    double fInit = calcDarcyFrictionFactor(rhoMixInit, Math.abs(vMix), diameter, muMixInit);
    double dPdxInit = fInit * rhoMixInit * vMix * Math.abs(vMix) / (2.0 * diameter);
    // Add average gravity component from elevation profile
    double[] initialTerrain = cellFaceElevationProfile != null ? cellFaceElevationProfile : elevationProfile;
    if (initialTerrain != null && initialTerrain.length > 1) {
      double totalElevChange = initialTerrain[initialTerrain.length - 1] - initialTerrain[0];
      double avgSinTheta = totalElevChange / length;
      dPdxInit += rhoMixInit * 9.81 * avgSinTheta;
    }
    double totalDpEstimate = Math.max(dPdxInit, 0) * length;
    // Clamp to [1%, 50%] of inlet pressure for stability
    totalDpEstimate = Math.max(totalDpEstimate, P_in * 0.01);
    totalDpEstimate = Math.min(totalDpEstimate, P_in * 0.50);

    double previousInclination = 0.0;
    for (int i = 0; i < numberOfSections; i++) {
      double secDx = (sectionLengths != null) ? sectionLengths[i] : dx;
      // Cumulative position to section midpoint
      double position = 0;
      if (sectionLengths != null) {
        for (int k = 0; k < i; k++) {
          position += sectionLengths[k];
        }
        position += secDx * 0.5;
      } else {
        position = (i + 0.5) * dx;
      }
      double elevation = (elevationProfile != null && i < elevationProfile.length) ? elevationProfile[i] : 0.0;

      // Inclination from the elevation profile. secDx is the cell length along the pipe axis - it is
      // what the finite-volume fluxes use and what sums to the pipe length - so the elevation change
      // across the cell is its vertical component and the angle is asin(dz/secDx), not atan2(dz,
      // secDx). atan2 would treat secDx as a horizontal run and return 45 degrees for a vertical
      // cell, leaving a riser with sin(45) = 71% of its hydrostatic head.
      double inclination = previousInclination;
      if (cellFaceElevationProfile != null) {
        double leftElevation = cellFaceElevationProfile[i];
        double rightElevation = cellFaceElevationProfile[i + 1];
        elevation = 0.5 * leftElevation + 0.5 * rightElevation;
        // Validation permits only roundoff beyond a vertical cell's unit slope.
        inclination = Math.asin(Math.max(-1.0, Math.min(1.0, (rightElevation - leftElevation) / secDx)));
      } else if (elevationProfile != null && i < elevationProfile.length - 1 && secDx > 0.0) {
        double verticalRise = elevationProfile[i + 1] - elevation;
        inclination = Math.asin(Math.max(-1.0, Math.min(1.0, verticalRise / secDx)));
      }
      previousInclination = inclination;

      TwoFluidSection sec = new TwoFluidSection(position, secDx, diameter, inclination);
      sec.setElevation(elevation);
      sec.setRoughness(roughness);

      // Initialize with inlet conditions (Darcy-based pressure drop estimate)
      double posFrac = position / length;
      double P = P_in - posFrac * totalDpEstimate;
      sec.setPressure(P);
      sec.setTemperature(T_in);

      // Phase properties
      sec.setGasDensity(rhoG);
      sec.setLiquidDensity(rhoL);
      sec.setGasViscosity(muG);
      sec.setLiquidViscosity(muL);
      sec.setGasSoundSpeed(cG);
      sec.setLiquidSoundSpeed(cL);
      sec.setGasEnthalpy(hG);
      sec.setLiquidEnthalpy(hL);
      sec.setSurfaceTension(sigma);

      // Holdup and velocities
      sec.setGasHoldup(alphaG);
      sec.setLiquidHoldup(alphaL);
      sec.setGasVelocity(vMix);
      sec.setLiquidVelocity(vMix * 0.8); // Slip

      // Three-phase specific initialization
      if (isThreePhase) {
        sec.setLiquidPhaseSoundSpeeds(oilSoundSpeed, waterSoundSpeed);
        sec.setOilDensity(rhoOil);
        sec.setWaterDensity(rhoWater);
        sec.setOilViscosity(muOil);
        sec.setWaterViscosity(muWater);
        sec.setInputWaterVolumeFraction(inletWaterCut);
        sec.setWaterCut(inletWaterCut);
        sec.setOilFractionInLiquid(inletOilFraction);

        // Initialize water and oil holdups based on inlet water cut
        double alphaW = alphaL * inletWaterCut;
        double alphaO = alphaL * inletOilFraction;
        sec.setWaterHoldup(alphaW);
        sec.setOilHoldup(alphaO);

        // Initialize velocities (assume same as liquid initially, will adjust in steady-state)
        sec.setWaterVelocity(sec.getLiquidVelocity());
        sec.setOilVelocity(sec.getLiquidVelocity());

        // Update water/oil conservative variables
        sec.updateWaterOilConservativeVariables();
      } else if (hasWater && !hasOil) {
        // Two-phase gas + aqueous (no oil) - all liquid is water
        sec.setWaterDensity(rhoL);
        sec.setWaterViscosity(muL);
        sec.setOilDensity(rhoL); // Dummy value, no oil present
        sec.setOilViscosity(muL);
        sec.setInputWaterVolumeFraction(1.0);
        sec.setWaterCut(1.0);
        sec.setOilFractionInLiquid(0.0);

        // All liquid holdup is water
        sec.setWaterHoldup(alphaL);
        sec.setOilHoldup(0.0);
        sec.setWaterVelocity(sec.getLiquidVelocity());
        sec.setOilVelocity(0.0);
        sec.updateWaterOilConservativeVariables();
      } else if (hasOil && !hasWater) {
        // Two-phase gas + oil (no water) OR single-phase oil - all liquid is oil
        sec.setOilDensity(rhoL);
        sec.setOilViscosity(muL);
        sec.setWaterDensity(1000.0); // Dummy value, no water present
        sec.setWaterViscosity(1e-3);
        sec.setInputWaterVolumeFraction(0.0);
        sec.setWaterCut(0.0);
        sec.setOilFractionInLiquid(1.0);

        // All liquid holdup is oil
        sec.setOilHoldup(alphaL);
        sec.setWaterHoldup(0.0);
        sec.setOilVelocity(sec.getLiquidVelocity());
        sec.setWaterVelocity(0.0);
        sec.updateWaterOilConservativeVariables();
      } else if (!hasOil && !hasWater && !hasGas) {
        // No phases detected - this shouldn't happen, log warning
        logger.warn("No phases detected in inlet fluid - using default properties");
      }

      // Initialize derived quantities
      sec.updateDerivedQuantities();
      sec.updateConservativeVariables();
      sec.updateStratifiedGeometry();

      sections[i] = sec;
    }

    // Set outlet pressure if not already set
    if (!outletPressureSet) {
      outletPressure = steadyOutletFacePressure();
    }

    // Initialize accumulation tracker
    accumulationTracker.identifyAccumulationZones(sections);

    logger.info("TwoFluidPipe initialized: {} sections, dx_min={}m{}", numberOfSections, dx,
        sectionLengths != null ? " (non-uniform mesh)" : "");
  }

  /**
   * Run steady-state initialization.
   *
   * <p>
   * Uses a two-phase approach for robust convergence:
   * </p>
   * <ul>
   * <li><b>Phase 1 — Forward march:</b> Single sweep from inlet to outlet computing pressure and holdup
   * section-by-section without flash calculations. Provides a physically consistent initial profile.</li>
   * <li><b>Phase 2 — Iterative refinement:</b> Under-relaxed fixed-point iteration with sparse flash updates (every
   * {@code ssFlashInterval} iterations) to account for condensation effects. Includes a wall-clock time guard to
   * prevent infinite run times.</li>
   * <li><b>Transient handoff:</b> Converts the final primitive profiles to conservative phase mass, momentum, and
   * energy once, so the first transient step starts from the reported steady state.</li>
   * </ul>
   */
  private void runSteadyState() {
    // The refinement loop is an under-relaxed fixed-point sweep, so information travels at
    // roughly one section per iteration. A fixed budget therefore silently fails on long,
    // finely-discretised lines. Scale the default with the mesh unless the user set a limit.
    int maxIter = ssMaxIterations > 0 ? ssMaxIterations : Math.max(100, 20 * numberOfSections);
    double tolerance = 1e-4;
    long startWallClock = System.currentTimeMillis();
    ssWallClockLimited = false;
    ssConverged = false;
    ssPressureFloorLimited = false;
    ssIterationsUsed = 0;
    steadyStateConvergenceReport = new SteadyStateConvergenceReport(
        SteadyStateConvergenceReport.TerminationReason.NOT_RUN, 0, tolerance, Double.POSITIVE_INFINITY,
        Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
        Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, SS_MASS_FLUX_TOLERANCE);
    transientOutletBackflowClamped = false;
    equations.clearOutletBackflowClamped();

    // Get total mass flow rate (conserved)
    double massFlow = getInletStream().getFlowRate("kg/sec");
    double area = Math.PI * diameter * diameter / 4.0;

    // Get inlet pressure - this is a boundary condition
    double P_inlet = inletBCType == BoundaryCondition.CONSTANT_PRESSURE && inletPressureSet && !outletPressureSet
        ? inletPressure
        : getInletStream().getFluid().getPressure("Pa");
    boolean explicitPressureBoundary = cellFaceElevationProfile != null
        || (outletBCType == BoundaryCondition.CONSTANT_PRESSURE && outletPressureSet)
        || (inletBCType == BoundaryCondition.CONSTANT_PRESSURE && inletPressureSet);

    // Fix inlet section pressure to boundary condition
    sections[0].setPressure(P_inlet);

    double sourceFreeOilMassFlow = 0.0;
    double sourceFreeWaterMassFlow = 0.0;
    double sourceFreeSplitPressure = Double.NaN;
    double mDotGas;
    double mDotLiq;
    if (includeMassTransfer) {
      // Retain the equilibrium-transfer initialization. Subsequent flashes may change these
      // local rates through explicit conservative sources in the transient model.
      double inletAlphaL = sections[0].getLiquidHoldup();
      double inletAlphaG = sections[0].getGasHoldup();
      double inletRhoG = sections[0].getGasDensity();
      double inletRhoL = sections[0].getLiquidDensity();
      double rhoMixInlet = inletAlphaG * inletRhoG + inletAlphaL * inletRhoL;
      double gasQualityInlet = inletAlphaG * inletRhoG / rhoMixInlet;
      mDotGas = massFlow * gasQualityInlet;
      mDotLiq = massFlow * (1.0 - gasQualityInlet);
    } else {
      // Without phase-transfer sources, the inlet phase rates are constant along the line.
      // Phase mass rates use the flashed mole inventory and molar masses.
      double[] inletPhaseMassFractions = sourceFreeFeedPhaseMassFractions(P_inlet);
      sourceFreeSplitPressure = P_inlet;
      sourceFreeOilMassFlow = massFlow * inletPhaseMassFractions[1];
      sourceFreeWaterMassFlow = massFlow * inletPhaseMassFractions[2];
      mDotGas = massFlow * inletPhaseMassFractions[0];
      mDotLiq = sourceFreeOilMassFlow + sourceFreeWaterMassFlow;
    }

    // Store local mass flow arrays for condensation tracking
    double[] localMDotGas = new double[numberOfSections];
    double[] localMDotLiq = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      localMDotGas[i] = mDotGas;
      localMDotLiq[i] = mDotLiq;
    }

    // ===== PHASE 1: Forward-marching initialization (single pass, no flash) =====
    // Provides a physically consistent pressure/holdup profile by sweeping
    // inlet-to-outlet one section at a time, using upstream gradient estimates.
    {
      for (TwoFluidSection sec : sections) {
        flowRegimeDetector.classify(sec);
      }

      // Update inlet section holdup
      TwoFluidSection inletSec = sections[0];
      double[] h0 = calculateLocalHoldup(inletSec, null, mDotGas, mDotLiq, area);
      inletSec.setLiquidHoldup(h0[0]);
      inletSec.setGasHoldup(h0[1]);
      inletSec.setGasVelocity(calculateSteadyPhaseVelocity(mDotGas, h0[1], inletSec.getGasDensity(), area));
      inletSec.setLiquidVelocity(calculateSteadyPhaseVelocity(mDotLiq, h0[0], inletSec.getLiquidDensity(), area));
      if (inletSec.getWaterDensity() > 0 && inletSec.getOilDensity() > 0 && h0[0] > 0.0) {
        updateLiquidPhaseSplit(inletSec, null, h0[0], area);
      }
      inletSec.updateDerivedQuantities();
      inletSec.updateStratifiedGeometry();

      // March from inlet to outlet computing pressure and holdup sequentially
      for (int i = 1; i < numberOfSections; i++) {
        TwoFluidSection sec = sections[i];
        TwoFluidSection prev = sections[i - 1];

        // Pressure from upstream section gradient
        double P_new = marchPressure(prev, sec);
        sec.setPressure(P_new);

        // Holdup and velocities
        double[] hi = calculateLocalHoldup(sec, prev, mDotGas, mDotLiq, area);
        sec.setLiquidHoldup(hi[0]);
        sec.setGasHoldup(hi[1]);
        sec.setGasVelocity(calculateSteadyPhaseVelocity(mDotGas, hi[1], sec.getGasDensity(), area));
        sec.setLiquidVelocity(calculateSteadyPhaseVelocity(mDotLiq, hi[0], sec.getLiquidDensity(), area));

        // Water/oil holdups for three-phase
        if (sec.getWaterDensity() > 0 && sec.getOilDensity() > 0 && hi[0] > 0.0) {
          updateLiquidPhaseSplit(sec, prev, hi[0], area);
        }

        flowRegimeDetector.classify(sec);
        sec.updateDerivedQuantities();
        sec.updateStratifiedGeometry();
      }

      logger.info("Forward-marching init complete. Outlet P estimate: {} bara",
          sections[numberOfSections - 1].getPressure() / 1e5);
    }

    // ===== PHASE 2: Iterative refinement with under-relaxation and sparse flash =====
    // The per-section pressure change used below is proportional to the section length, so
    // on a fine mesh it falls under any fixed tolerance after a single sweep even when the
    // accumulated profile is still far from the solution. The total pressure drop is tracked
    // as well, which is mesh-independent and is the quantity the caller actually reads.
    double previousTotalDrop = Double.NaN;
    double pressureMomentumResidual = Double.POSITIVE_INFINITY;
    double pressureUpdateResidual = Double.POSITIVE_INFINITY;
    double liquidHoldupResidual = Double.POSITIVE_INFINITY;
    double liquidSplitResidual = Double.POSITIVE_INFINITY;
    double thermodynamicResidual = Double.POSITIVE_INFINITY;
    double pressureDropResidual = Double.POSITIVE_INFINITY;
    double massFluxResidual = Double.POSITIVE_INFINITY;
    boolean adiabaticEquilibrium = usesSteadyAdiabaticEquilibrium();
    for (int iter = 0; iter < maxIter; iter++) {
      ssIterationsUsed = iter + 1;
      // Wall-clock time guard
      long elapsed = System.currentTimeMillis() - startWallClock;
      if (elapsed > (long) (ssMaxWallClockTime * 1000)) {
        ssWallClockLimited = true;
        logger.warn("Steady-state solver reached wall-clock limit ({}s) after {} iterations", ssMaxWallClockTime, iter);
        break;
      }

      pressureUpdateResidual = 0.0;
      liquidHoldupResidual = 0.0;
      liquidSplitResidual = 0.0;
      double pressureResidualSum = 0.0;

      // Under-relaxation: ramp from 0.3 up to ssUnderRelaxation across first 20 iterations
      double omega = Math.min(ssUnderRelaxation, 0.3 + (ssUnderRelaxation - 0.3) * Math.min(1.0, iter / 20.0));

      // Update flow regimes
      for (TwoFluidSection sec : sections) {
        flowRegimeDetector.classify(sec);
      }

      // Update inlet section (i=0) holdup using same momentum balance as other sections
      // This ensures smooth profile from inlet - no discontinuity at first section
      {
        TwoFluidSection inletSec = sections[0];
        double localMDotG = localMDotGas[0];
        double localMDotL = localMDotLiq[0];
        double inletLiquidHoldupBefore = inletSec.getLiquidHoldup();
        double inletWaterHoldupBefore = inletSec.getWaterHoldup();

        // Calculate inlet holdup using momentum balance (pass null for prev to indicate inlet)
        double[] inletHoldups = calculateLocalHoldup(inletSec, null, localMDotG, localMDotL, area);
        double alphaL_inlet = inletHoldups[0];
        double alphaG_inlet = inletHoldups[1];

        inletSec.setLiquidHoldup(alphaL_inlet);
        inletSec.setGasHoldup(alphaG_inlet);
        liquidHoldupResidual = Math.max(liquidHoldupResidual, Math.abs(alphaL_inlet - inletLiquidHoldupBefore));

        // Update inlet velocities
        inletSec.setGasVelocity(calculateSteadyPhaseVelocity(localMDotG, alphaG_inlet, inletSec.getGasDensity(), area));
        inletSec.setLiquidVelocity(
            calculateSteadyPhaseVelocity(localMDotL, alphaL_inlet, inletSec.getLiquidDensity(), area));

        // Update water/oil holdups for inlet if three-phase
        if (inletSec.getWaterDensity() > 0 && inletSec.getOilDensity() > 0 && alphaL_inlet > 0.0) {
          updateLiquidPhaseSplit(inletSec, null, alphaL_inlet, area);
          liquidSplitResidual = Math.max(liquidSplitResidual,
              Math.abs(inletSec.getWaterHoldup() - inletWaterHoldupBefore));
        }

        inletSec.updateDerivedQuantities();
        inletSec.updateStratifiedGeometry();
      }

      // Update pressures and holdups using momentum balance (under-relaxed)
      for (int i = 1; i < numberOfSections; i++) {
        TwoFluidSection sec = sections[i];
        TwoFluidSection prev = sections[i - 1];

        // Pressure drop estimate (simplified steady-state)
        double P_calc = marchPressure(prev, sec);
        pressureResidualSum += Math.abs(P_calc - sec.getPressure());

        // Under-relaxed pressure update
        double P_new = sec.getPressure() + omega * (P_calc - sec.getPressure());
        double change = Math.abs(P_new - sec.getPressure()) / Math.max(sec.getPressure(), 1e5);
        pressureUpdateResidual = Math.max(pressureUpdateResidual, change);

        sec.setPressure(P_new);

        // Use LOCAL mass flow rates that account for condensation
        double localMDotG = localMDotGas[i];
        double localMDotL = localMDotLiq[i];

        // Update holdup using drift-flux model with terrain effects
        double[] newHoldups = calculateLocalHoldup(sec, prev, localMDotG, localMDotL, area);
        double alphaL_calc = newHoldups[0];

        // Under-relaxed holdup update
        double alphaL_new = sec.getLiquidHoldup() + omega * (alphaL_calc - sec.getLiquidHoldup());
        double alphaG_new = 1.0 - alphaL_new;

        // Track holdup change for convergence
        double holdupChange = Math.abs(alphaL_new - sec.getLiquidHoldup());
        liquidHoldupResidual = Math.max(liquidHoldupResidual, holdupChange);

        // Apply new holdups
        sec.setLiquidHoldup(alphaL_new);
        sec.setGasHoldup(alphaG_new);

        // Update velocities based on new holdups
        sec.setGasVelocity(calculateSteadyPhaseVelocity(localMDotG, alphaG_new, sec.getGasDensity(), area));
        sec.setLiquidVelocity(calculateSteadyPhaseVelocity(localMDotL, alphaL_new, sec.getLiquidDensity(), area));

        // Update water and oil holdups for three-phase flow
        // Check if this is a three-phase system (both oil and water densities set)
        if (sec.getWaterDensity() > 0 && sec.getOilDensity() > 0) {
          double waterHoldupBefore = sec.getWaterHoldup();
          // Always update water/oil holdups when we have liquid and three-phase
          // properties
          if (alphaL_new > 0.0) {
            updateLiquidPhaseSplit(sec, prev, alphaL_new, area);
          } else {
            // No liquid: set water and oil holdups to zero
            sec.setWaterHoldup(0);
            sec.setOilHoldup(0);
            sec.setWaterCut(prev != null ? prev.getWaterCut() : sec.getWaterCut());
          }

          // The liquid split is a solved variable. Leaving it out of the residual lets the solver
          // report convergence while oil and water are still redistributing.
          liquidSplitResidual = Math.max(liquidSplitResidual, Math.abs(sec.getWaterHoldup() - waterHoldupBefore));
        }

        // Update derived quantities
        sec.updateDerivedQuantities();
        sec.updateStratifiedGeometry();
      }

      // Absolute pressure changes the EOS density and therefore the pressure gradient. Close an
      // explicit pressure boundary inside the iteration, before both the thermal sweep and flash;
      // translating the finished profile would leave its properties at a different pressure.
      if (explicitPressureBoundary) {
        pressureUpdateResidual = Math.max(pressureUpdateResidual, applySteadyStatePressureBoundary());
        P_inlet = sections[0].getPressure();
      }

      // Solve the energy equation whenever any thermal mechanism is active. Joule-Thomson is driven
      // by the pressure drop, not by the wall, so an adiabatic line must still cool on expansion,
      // and a DEH-heated line must still warm without wall heat transfer.
      if (!adiabaticEquilibrium && ((enableHeatTransfer && heatTransferCoefficient > 0) || enableJouleThomson
          || directElectricalHeatingPowerPerMeter > 0)) {
        updateTemperatureProfile(massFlow, area);
      }

      // Update thermodynamics only every ssFlashInterval iterations to reduce cost.
      // TP-flash for every section is the dominant expense; sparse updates are sufficient
      // because properties change slowly with small pressure changes between iterations.
      boolean thermodynamicsRefreshed = false;
      boolean thermodynamicsEvaluated = referenceFluid == null;
      double iterationThermodynamicResidual = referenceFluid == null ? 0.0 : Double.POSITIVE_INFINITY;
      if (referenceFluid != null && (iter % ssFlashInterval == 0)) {
        thermodynamicsEvaluated = true;
        double[][] propertiesBefore = new double[numberOfSections][7];
        for (int i = 0; i < numberOfSections; i++) {
          propertiesBefore[i][0] = sections[i].getGasDensity();
          propertiesBefore[i][1] = sections[i].getOilDensity();
          propertiesBefore[i][2] = sections[i].getWaterDensity();
          propertiesBefore[i][3] = sections[i].getInputWaterVolumeFraction();
          propertiesBefore[i][4] = localMDotGas[i];
          propertiesBefore[i][5] = sections[i].getLiquidViscosity();
          propertiesBefore[i][6] = sections[i].getSurfaceTension();
        }
        // With a prescribed outlet pressure the inlet pressure is a result of this solve. The feed split was
        // evaluated at the inlet pressure the solve started from, which is the nominal pressure of the feed stream;
        // re-evaluate it where the pressure boundary has moved the inlet, so the phase rates carried down the line
        // do not depend on a pressure the pipe never sees. The snapshot above holds the rates before this update,
        // so the change is part of the thermodynamic residual.
        if (!includeMassTransfer && !useStreamPhaseSplit && !hasUnshiftedPreparedPurePhInlet()
            && Math.abs(P_inlet - sourceFreeSplitPressure) > FEED_SPLIT_PRESSURE_TOLERANCE * P_inlet) {
          double[] feedPhaseMassFractions = sourceFreeFeedPhaseMassFractions(P_inlet);
          sourceFreeSplitPressure = P_inlet;
          sourceFreeOilMassFlow = massFlow * feedPhaseMassFractions[1];
          sourceFreeWaterMassFlow = massFlow * feedPhaseMassFractions[2];
          mDotGas = massFlow * feedPhaseMassFractions[0];
          mDotLiq = sourceFreeOilMassFlow + sourceFreeWaterMassFlow;
          java.util.Arrays.fill(localMDotGas, mDotGas);
          java.util.Arrays.fill(localMDotLiq, mDotLiq);
        }
        updateThermodynamicsWithCondensation(massFlow, localMDotGas, localMDotLiq, sourceFreeOilMassFlow,
            sourceFreeWaterMassFlow, adiabaticEquilibrium);
        double maxPropertyChange = 0.0;
        for (int i = 0; i < numberOfSections; i++) {
          double[] densities = {sections[i].getGasDensity(), sections[i].getOilDensity(),
              sections[i].getWaterDensity()};
          for (int phase = 0; phase < densities.length; phase++) {
            if (densities[phase] > 0.0) {
              maxPropertyChange = Math.max(maxPropertyChange,
                  Math.abs(densities[phase] - propertiesBefore[i][phase]) / densities[phase]);
            }
          }
          double[] closureProperties = {sections[i].getLiquidViscosity(), sections[i].getSurfaceTension()};
          for (int property = 0; property < closureProperties.length; property++) {
            if (closureProperties[property] > 0.0) {
              maxPropertyChange = Math.max(maxPropertyChange,
                  Math.abs(closureProperties[property] - propertiesBefore[i][5 + property])
                      / closureProperties[property]);
            }
          }
          maxPropertyChange = Math.max(maxPropertyChange,
              Math.abs(sections[i].getInputWaterVolumeFraction() - propertiesBefore[i][3]));
          maxPropertyChange = Math.max(maxPropertyChange,
              Math.abs(localMDotGas[i] - propertiesBefore[i][4]) / Math.max(Math.abs(massFlow), 1.0e-12));
        }
        iterationThermodynamicResidual = maxPropertyChange;
        thermodynamicResidual = maxPropertyChange;
        thermodynamicsRefreshed = maxPropertyChange > tolerance;
      }

      // Identify the accumulation zones so the terrain closure and the post-loop severe-slugging
      // screen can use them, but do NOT integrate the accumulation tracker here. A steady state
      // has zero net liquid accumulation by definition, and the tracker is a time integrator whose
      // volume only ever grows: it adds a non-negative rate every call, ratchets its own volume up
      // to the liquid already present, and then adds that volume back on top of the section holdup
      // that already contains it. Driven once per sweep with a nominal dt it has no fixed point, so
      // valley sections climb to the holdup cap and the profile can never settle. Terrain effects
      // in steady state come from applyTerrainAccumulation, which is algebraic in the section's own
      // Froude number and is therefore a fixed point. The tracker is still integrated in
      // runTransient, where dt is physical time.
      if (enableTerrainTracking && accumulationTracker != null) {
        accumulationTracker.identifyAccumulationZones(sections);
      }

      // The pressure march above ran on the densities the sections had BEFORE the flash in
      // this iteration, so convergence may only be declared once a flash has stopped moving
      // them - on a gas line the density change along the pipe is exactly what makes the
      // pressure gradient steepen towards the outlet. That coupling only exists when the
      // line actually loses a meaningful fraction of its pressure; on a short pipe the
      // density is uniform and the cheaper per-section criterion is sufficient.
      double totalDrop = P_inlet - sections[numberOfSections - 1].getPressure();
      boolean densityCouplingMatters = Math.abs(totalDrop) > SS_DENSITY_COUPLING_PRESSURE_FRACTION * P_inlet;
      boolean liquidSplitCouplingMatters = false;
      for (TwoFluidSection section : sections) {
        liquidSplitCouplingMatters |= section.getOilHoldup() > 0.0 && section.getWaterHoldup() > 0.0;
      }
      pressureDropResidual = Double.isNaN(previousTotalDrop) ? Double.POSITIVE_INFINITY
          : Math.abs(totalDrop - previousTotalDrop) / Math.max(Math.abs(totalDrop), 1.0e3);
      previousTotalDrop = totalDrop;
      pressureMomentumResidual = pressureResidualSum / Math.max(Math.abs(totalDrop), 1.0e3);

      // The flash runs only every ssFlashInterval sweeps, and thermodynamicsRefreshed starts false, so on a
      // non-flash sweep it reports "the flash moved nothing" when in truth no flash was performed. Convergence
      // was therefore reachable on a sweep whose densities had never been re-evaluated - observed as an exit at
      // iteration 1 that returned a pressure drop several per cent away from the settled value. Require a sweep
      // in which the thermodynamics was actually evaluated and found stationary.
      boolean profileSettled = !densityCouplingMatters
          || (pressureDropResidual < tolerance && thermodynamicsEvaluated && !thermodynamicsRefreshed);
      if (explicitPressureBoundary || liquidSplitCouplingMatters) {
        profileSettled &= thermodynamicsEvaluated && !thermodynamicsRefreshed && pressureDropResidual < tolerance;
      }
      if (explicitPressureBoundary) {
        // A small relaxed update relative to absolute pressure can still accumulate a significant
        // error over many cells. Require the unrelaxed momentum residual of the whole pressure
        // profile to be small relative to its calculated drop, independently of the initial guess.
        profileSettled &= pressureMomentumResidual < tolerance;
      }
      boolean iterationSettled = pressureUpdateResidual < tolerance && liquidHoldupResidual < tolerance
          && liquidSplitResidual < tolerance && iterationThermodynamicResidual < tolerance && profileSettled;
      if (iterationSettled) {
        // A section resting on the pressure floor is a fixed point of the clamp, not of the
        // momentum balance: marchPressure keeps returning the floor, the under-relaxed update
        // stops moving, and the loop would otherwise report success on a profile the line
        // cannot actually deliver. Beggs & Brills throws on the same condition.
        if (isAnySectionAtPressureFloor()) {
          ssPressureFloorLimited = true;
          logger.warn("Steady-state profile rests on the {} bara pressure floor after {} iterations; the line cannot "
              + "deliver the specified rate at the specified inlet pressure. Reduce the flow rate, raise the "
              + "inlet pressure, or increase the diameter.", MIN_SECTION_PRESSURE_PA / 1.0e5, iter);
          break;
        }

        // A sparse flash is followed by a mandatory unrelaxed holdup/split resweep. That resweep
        // is part of the solved state, not post-processing: if it moves a variable beyond the
        // tolerance, use the reconciled state as the next iterate instead of returning a false
        // positive and handing a different state to the transient solver.
        double[] finalConsistencyResiduals = reconcileSteadyThermodynamicsAndHoldup(massFlow, localMDotGas,
            localMDotLiq, sourceFreeOilMassFlow, sourceFreeWaterMassFlow, area);
        thermodynamicResidual = finalConsistencyResiduals[0];
        liquidHoldupResidual = Math.max(liquidHoldupResidual, finalConsistencyResiduals[1]);
        liquidSplitResidual = Math.max(liquidSplitResidual, finalConsistencyResiduals[2]);
        pressureMomentumResidual = calculateSteadyPressureMomentumResidual();
        massFluxResidual = calculateSteadyMassFluxResidual(massFlow);
        boolean finalConsistencySettled = thermodynamicResidual < tolerance && liquidHoldupResidual < tolerance
            && liquidSplitResidual < tolerance && pressureMomentumResidual < tolerance
            && massFluxResidual < SS_MASS_FLUX_TOLERANCE;
        if (finalConsistencySettled) {
          ssConverged = true;
          logger.info("Steady-state converged after {} iterations ({}ms wall-clock)", ssIterationsUsed,
              System.currentTimeMillis() - startWallClock);
          break;
        }
      }
    }

    if (!ssPressureFloorLimited && isAnySectionAtPressureFloor()) {
      ssPressureFloorLimited = true;
      ssConverged = false;
    }

    if (!ssConverged && !ssWallClockLimited && !ssPressureFloorLimited) {
      logger.warn("Steady-state solver did not converge within {} iterations for {} sections; "
          + "the reported profile is not converged. Increase setSteadyStateMaxIterations(...) "
          + "or reduce setSteadyStateUnderRelaxation(...).", maxIter, numberOfSections);
    }

    // Preserve a thermodynamically and hydraulically reconciled last iterate even on a limited
    // solve, but keep its residuals visible and never promote it to convergence after the loop.
    if (!ssConverged) {
      double[] finalConsistencyResiduals = reconcileSteadyThermodynamicsAndHoldup(massFlow, localMDotGas, localMDotLiq,
          sourceFreeOilMassFlow, sourceFreeWaterMassFlow, area);
      thermodynamicResidual = finalConsistencyResiduals[0];
      liquidHoldupResidual = Math.max(liquidHoldupResidual, finalConsistencyResiduals[1]);
      liquidSplitResidual = Math.max(liquidSplitResidual, finalConsistencyResiduals[2]);
      pressureMomentumResidual = calculateSteadyPressureMomentumResidual();
    }

    // Final accumulation zone identification after convergence
    if (enableTerrainTracking && accumulationTracker != null) {
      accumulationTracker.identifyAccumulationZones(sections);
    }

    // Update outlet pressure from converged profile (if not user-specified)
    if (!outletPressureSet) {
      outletPressure = steadyOutletFacePressure();
    }

    // The steady solver works in primitive pressure, holdup, and velocity variables.
    // Initialize the finite-volume state from the final converged primitives exactly once,
    // before the transient solver makes conservative phase mass authoritative.
    for (TwoFluidSection sec : sections) {
      double oilVelocity = sec.getOilVelocity();
      double waterVelocity = sec.getWaterVelocity();
      sec.updateConservativeVariables();
      if (sec.getOilHoldup() > 1.0e-12 && sec.getWaterHoldup() > 1.0e-12) {
        // Preserve the independent phase velocities produced by the three-phase steady closure;
        // updateConservativeVariables() otherwise initializes both momenta from bulk-liquid velocity.
        double oilMomentum = sec.getOilMassPerLength() * oilVelocity;
        double waterMomentum = sec.getWaterMassPerLength() * waterVelocity;
        sec.setOilMomentumPerLength(oilMomentum);
        sec.setWaterMomentumPerLength(waterMomentum);
        sec.setLiquidMomentumPerLength(oilMomentum + waterMomentum);
      }
    }

    // Check the exact final state exposed by the phase-flux profiles, including the conservative rebuild.
    massFluxResidual = calculateSteadyMassFluxResidual(massFlow);
    ssConverged &= massFluxResidual < SS_MASS_FLUX_TOLERANCE;

    splitFeed = null;

    SteadyStateConvergenceReport.TerminationReason terminationReason;
    if (ssConverged) {
      terminationReason = SteadyStateConvergenceReport.TerminationReason.CONVERGED;
    } else if (ssPressureFloorLimited) {
      terminationReason = SteadyStateConvergenceReport.TerminationReason.PRESSURE_FLOOR_LIMIT;
    } else if (ssWallClockLimited) {
      terminationReason = SteadyStateConvergenceReport.TerminationReason.WALL_CLOCK_LIMIT;
    } else {
      terminationReason = SteadyStateConvergenceReport.TerminationReason.ITERATION_LIMIT;
    }
    steadyStateConvergenceReport = new SteadyStateConvergenceReport(terminationReason, ssIterationsUsed, tolerance,
        pressureMomentumResidual, pressureUpdateResidual, liquidHoldupResidual, liquidSplitResidual,
        thermodynamicResidual, pressureDropResidual, massFluxResidual, SS_MASS_FLUX_TOLERANCE);

    // Store initial profiles
    updateResultArrays();
  }

  /**
   * Reconcile the steady primitive profile with a mandatory thermodynamic update.
   *
   * @param massFlow total pipe mass flow in kg/s
   * @param localMDotGas local gas mass-flow profile in kg/s
   * @param localMDotLiq local liquid mass-flow profile in kg/s
   * @param sourceFreeOilMassFlow inlet oil mass flow retained when phase transfer is disabled, kg/s
   * @param sourceFreeWaterMassFlow inlet water mass flow retained when phase transfer is disabled, kg/s
   * @param area internal pipe area in m2
   * @return thermodynamic, total-liquid-holdup, and water-holdup residuals
   */
  private double[] reconcileSteadyThermodynamicsAndHoldup(double massFlow, double[] localMDotGas, double[] localMDotLiq,
      double sourceFreeOilMassFlow, double sourceFreeWaterMassFlow, double area) {
    double thermodynamicResidual = 0.0;
    if (referenceFluid != null) {
      double[][] propertiesBefore = snapshotSteadyThermodynamicProperties(localMDotGas);
      updateThermodynamicsWithCondensation(massFlow, localMDotGas, localMDotLiq, sourceFreeOilMassFlow,
          sourceFreeWaterMassFlow, usesSteadyAdiabaticEquilibrium());
      thermodynamicResidual = calculateSteadyThermodynamicResidual(propertiesBefore, localMDotGas, massFlow);
    }

    double liquidHoldupResidual = 0.0;
    double liquidSplitResidual = 0.0;
    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      TwoFluidSection prev = i > 0 ? sections[i - 1] : null;
      double liquidHoldupBefore = sec.getLiquidHoldup();
      double waterHoldupBefore = sec.getWaterHoldup();
      double[] holdups = calculateLocalHoldup(sec, prev, localMDotGas[i], localMDotLiq[i], area);
      sec.setLiquidHoldup(holdups[0]);
      sec.setGasHoldup(holdups[1]);
      sec.setGasVelocity(calculateSteadyPhaseVelocity(localMDotGas[i], holdups[1], sec.getGasDensity(), area));
      sec.setLiquidVelocity(calculateSteadyPhaseVelocity(localMDotLiq[i], holdups[0], sec.getLiquidDensity(), area));
      if (sec.getWaterDensity() > 0 && sec.getOilDensity() > 0 && holdups[0] > 0.0) {
        updateLiquidPhaseSplit(sec, prev, holdups[0], area);
      }
      sec.updateDerivedQuantities();
      sec.updateStratifiedGeometry();
      liquidHoldupResidual = Math.max(liquidHoldupResidual, Math.abs(sec.getLiquidHoldup() - liquidHoldupBefore));
      liquidSplitResidual = Math.max(liquidSplitResidual, Math.abs(sec.getWaterHoldup() - waterHoldupBefore));
    }
    return new double[] {thermodynamicResidual, liquidHoldupResidual, liquidSplitResidual};
  }

  /**
   * Check the source-free total mass flux reconstructed from the published section primitives.
   *
   * @param inletMassFlow prescribed inlet mass flow in kg/s
   * @return maximum relative section mass-flux error, or positive infinity for a nonfinite flux
   */
  private double calculateSteadyMassFluxResidual(double inletMassFlow) {
    if (!Double.isFinite(inletMassFlow) || sections == null || sections.length == 0) {
      return Double.POSITIVE_INFINITY;
    }
    double[] gas = getGasMassFlowProfile();
    double[] oil = getOilMassFlowProfile();
    double[] water = getWaterMassFlowProfile();
    double normalization = Math.max(Math.abs(inletMassFlow), 1.0e-12);
    double residual = 0.0;
    for (int i = 0; i < gas.length; i++) {
      double totalFlow = gas[i] + oil[i] + water[i];
      if (!Double.isFinite(totalFlow)) {
        return Double.POSITIVE_INFINITY;
      }
      residual = Math.max(residual, Math.abs(totalFlow - inletMassFlow) / normalization);
    }
    return residual;
  }

  /** Snapshot the properties that close the steady hydraulic equations. */
  private double[][] snapshotSteadyThermodynamicProperties(double[] localMDotGas) {
    double[][] properties = new double[numberOfSections][7];
    for (int i = 0; i < numberOfSections; i++) {
      properties[i][0] = sections[i].getGasDensity();
      properties[i][1] = sections[i].getOilDensity();
      properties[i][2] = sections[i].getWaterDensity();
      properties[i][3] = sections[i].getInputWaterVolumeFraction();
      properties[i][4] = localMDotGas[i];
      properties[i][5] = sections[i].getLiquidViscosity();
      properties[i][6] = sections[i].getSurfaceTension();
    }
    return properties;
  }

  /** Calculate the maximum normalized change in properties that close the steady equations. */
  private double calculateSteadyThermodynamicResidual(double[][] propertiesBefore, double[] localMDotGas,
      double massFlow) {
    double maximumResidual = 0.0;
    for (int i = 0; i < numberOfSections; i++) {
      double[] densities = {sections[i].getGasDensity(), sections[i].getOilDensity(), sections[i].getWaterDensity()};
      for (int phase = 0; phase < densities.length; phase++) {
        if (densities[phase] > 0.0) {
          maximumResidual = Math.max(maximumResidual,
              Math.abs(densities[phase] - propertiesBefore[i][phase]) / densities[phase]);
        }
      }
      double[] closureProperties = {sections[i].getLiquidViscosity(), sections[i].getSurfaceTension()};
      for (int property = 0; property < closureProperties.length; property++) {
        if (closureProperties[property] > 0.0) {
          maximumResidual = Math.max(maximumResidual,
              Math.abs(closureProperties[property] - propertiesBefore[i][5 + property]) / closureProperties[property]);
        }
      }
      maximumResidual = Math.max(maximumResidual,
          Math.abs(sections[i].getInputWaterVolumeFraction() - propertiesBefore[i][3]));
      maximumResidual = Math.max(maximumResidual,
          Math.abs(localMDotGas[i] - propertiesBefore[i][4]) / Math.max(Math.abs(massFlow), 1.0e-12));
    }
    return maximumResidual;
  }

  /** Calculate the accumulated discrete momentum residual of the returned pressure profile. */
  private double calculateSteadyPressureMomentumResidual() {
    double pressureResidualSum = 0.0;
    // The sweep reads the profile without changing any cell, so each cell's gradient serves both of its neighbours.
    MarchGradients held = new MarchGradients();
    for (int i = 1; i < numberOfSections; i++) {
      pressureResidualSum += Math.abs(marchPressure(sections[i - 1], sections[i], held) - sections[i].getPressure());
    }
    double totalDrop = sections[0].getPressure() - sections[numberOfSections - 1].getPressure();
    return pressureResidualSum / Math.max(Math.abs(totalDrop), 1.0e3);
  }

  /**
   * Align an iterated steady-state pressure profile with explicit pressure boundaries.
   *
   * <p>
   * The steady-state solver computes friction and gravity pressure differences from the specified flow. For a
   * flow-specified inlet with fixed outlet pressure, the absolute pressure level is set by the outlet boundary. The
   * subsequent flash and momentum iterations must reevaluate the density-dependent pressure gradients at this level.
   * </p>
   *
   * @return maximum relative pressure correction, included in the convergence residual
   */
  private double applySteadyStatePressureBoundary() {
    if (sections == null || sections.length == 0) {
      return 0.0;
    }

    double maximumCorrection = 0.0;
    if (outletBCType == BoundaryCondition.CONSTANT_PRESSURE && outletPressureSet) {
      TwoFluidSection last = sections[numberOfSections - 1];
      double targetPressure = outletPressure;
      if (cellFaceElevationProfile != null) {
        targetPressure += 0.5 * last.getLength() * estimatePressureGradient(last);
      }
      double pressureShift = targetPressure - last.getPressure();
      for (TwoFluidSection sec : sections) {
        maximumCorrection = Math.max(maximumCorrection, Math.abs(pressureShift) / Math.max(sec.getPressure(), 1.0e5));
        sec.setPressure(Math.max(1.0e5, sec.getPressure() + pressureShift));
      }
      last.setPressure(Math.max(1.0e5, targetPressure));
    } else if ((inletBCType == BoundaryCondition.CONSTANT_PRESSURE && inletPressureSet)
        || cellFaceElevationProfile != null) {
      double targetPressure = inletBCType == BoundaryCondition.CONSTANT_PRESSURE && inletPressureSet ? inletPressure
          : getInletStream().getFluid().getPressure("Pa");
      if (cellFaceElevationProfile != null) {
        targetPressure -= 0.5 * sections[0].getLength() * estimatePressureGradient(sections[0]);
      }
      double pressureShift = targetPressure - sections[0].getPressure();
      for (TwoFluidSection sec : sections) {
        maximumCorrection = Math.max(maximumCorrection, Math.abs(pressureShift) / Math.max(sec.getPressure(), 1.0e5));
        sec.setPressure(Math.max(1.0e5, sec.getPressure() + pressureShift));
      }
      sections[0].setPressure(Math.max(1.0e5, targetPressure));
    }
    return maximumCorrection;
  }

  /**
   * Update thermodynamics along pipe with condensation tracking.
   *
   * <p>
   * TP-flashes conventional interior sections to account for condensation and vaporization. At a first section
   * coincident with a prepared pure PH inlet, its phase split is specified by the boundary; TP at saturation cannot
   * recover it. The supported adiabatic equilibrium case instead flashes the energy target at each cell centre.
   * </p>
   *
   * @param massFlow Total mass flow rate [kg/s]
   * @param localMDotGas Array to store local gas mass flow rates [kg/s]
   * @param localMDotLiq Array to store local liquid mass flow rates [kg/s]
   * @param sourceFreeOilMassFlow inlet oil mass flow retained when phase transfer is disabled [kg/s]
   * @param sourceFreeWaterMassFlow inlet water mass flow retained when phase transfer is disabled [kg/s]
   * @param adiabaticEquilibrium whether to use the steady face-to-centre PH balance
   */
  private void updateThermodynamicsWithCondensation(double massFlow, double[] localMDotGas, double[] localMDotLiq,
      double sourceFreeOilMassFlow, double sourceFreeWaterMassFlow, boolean adiabaticEquilibrium) {
    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      try {
        SystemInterface flash = referenceFluid.clone();
        if (adiabaticEquilibrium) {
          flashSteadyAdiabaticEquilibrium(flash, sec.getPressure(), sec.getElevation());
          sec.setTemperature(flash.getTemperature("K"));
        } else if (i != 0 || !matchesPreparedPurePhInlet(sec.getPressure(), sec.getTemperature())) {
          flash.setPressure(sec.getPressure() / 1e5, "bara");
          flash.setTemperature(sec.getTemperature(), "K");
          new ThermodynamicOperations(flash).TPflash();
        }
        flash.initProperties();

        // Update phase properties
        if (flash.hasPhaseType("gas")) {
          sec.setGasDensity(flash.getPhase("gas").getDensity("kg/m3"));
          sec.setGasViscosity(flash.getPhase("gas").getViscosity("kg/msec"));
          sec.setGasSoundSpeed(flash.getPhase("gas").getSoundSpeed());
          sec.setGasEnthalpy(flash.getPhase("gas").getEnthalpy("J/kg"));
        }

        // Calculate local phase MASS fractions from flash results
        // Use getMolarMass() weighted by beta (phase fraction) to get mass fractions
        // This properly accounts for condensation as temperature drops
        double gasMassFraction = 0.0;
        double liqMassFraction = 0.0;

        // Calculate total mass-weighted contribution from all phases
        double totalMassWeighted = 0.0;
        for (int p = 0; p < flash.getNumberOfPhases(); p++) {
          // beta is mole fraction, multiply by molar mass to get mass contribution
          double beta = flash.getBeta(p);
          double molarMass = flash.getPhase(p).getMolarMass(); // kg/mol
          totalMassWeighted += beta * molarMass;
        }

        // Now calculate mass fraction for each phase type
        double gasMassContrib = 0.0;
        double liqMassContrib = 0.0;
        double volTotal = 0.0;
        double volLiq = 0.0;

        // Handle liquid phases (oil, water, or both)
        boolean hasOil = flash.hasPhaseType("oil");
        boolean hasWater = flash.hasPhaseType("aqueous");
        sec.setPhaseEnthalpies(hasOil ? flash.getPhase("oil").getEnthalpy("J/kg") : 0.0,
            hasWater ? flash.getPhase("aqueous").getEnthalpy("J/kg") : 0.0);

        for (int p = 0; p < flash.getNumberOfPhases(); p++) {
          double beta = flash.getBeta(p);
          double molarMass = flash.getPhase(p).getMolarMass(); // kg/mol
          double massContrib = beta * molarMass;
          String phaseType = flash.getPhase(p).getType().toString();

          if (phaseType.equalsIgnoreCase("gas")) {
            gasMassContrib += massContrib;
          } else {
            // oil or aqueous
            liqMassContrib += massContrib;
          }

          // Track volumetric flows for water/oil split calculation. Density-consistent,
          // so the split is not biased by the equation-of-state volume shift.
          double phaseDensity = flash.getPhase(p).getDensity("kg/m3");
          double phaseVolFlow = phaseDensity > 0.0 ? flash.getPhase(p).getFlowRate("kg/sec") / phaseDensity : 0.0;
          volTotal += phaseVolFlow;
          if (!phaseType.equalsIgnoreCase("gas")) {
            volLiq += phaseVolFlow;
          }
        }

        // Update liquid phase properties (densities, viscosities)
        if (hasOil) {
          sec.setOilDensity(flash.getPhase("oil").getDensity("kg/m3"));
          sec.setOilViscosity(flash.getPhase("oil").getViscosity("kg/msec"));
        }

        if (hasWater) {
          sec.setWaterDensity(flash.getPhase("aqueous").getDensity("kg/m3"));
          sec.setWaterViscosity(flash.getPhase("aqueous").getViscosity("kg/msec"));
        }

        // Calculate mass fractions and update local mass flow rates only when the
        // transient owns matching conservative phase-transfer sources. Otherwise the
        // local flash supplies properties while the inlet phase rates remain invariant.
        if (includeMassTransfer && totalMassWeighted > 0) {
          gasMassFraction = gasMassContrib / totalMassWeighted;
          liqMassFraction = liqMassContrib / totalMassWeighted;

          // Scale to actual mass flow rate
          localMDotGas[i] = massFlow * gasMassFraction;
          localMDotLiq[i] = massFlow * liqMassFraction;
        }

        // IMPORTANT: DO NOT overwrite holdup from flash volumetric fractions!
        // The holdup from flash (volLiq/volTotal) is the NO-SLIP holdup (λL),
        // NOT the actual in-situ holdup (αL) which is calculated from momentum balance
        // in calculateLocalHoldup(). Overwriting would destroy the slip/accumulation
        // effects and cause the model to miss liquid accumulation at low flows.
        //
        // Instead, only update the water/oil SPLIT within the liquid phase,
        // preserving the total liquid holdup from momentum balance.
        if (!includeMassTransfer) {
          // A source-free transient transports the inlet oil and water masses even when
          // an equilibrium property flash would locally remove one of those phases. Use
          // their density-consistent transported volumes without changing phase presence.
          double volOil = sourceFreeOilMassFlow / Math.max(sec.getOilDensity(), 1.0e-12);
          double volWater = sourceFreeWaterMassFlow / Math.max(sec.getWaterDensity(), 1.0e-12);
          double transportedLiquidVolume = volOil + volWater;
          double transportedWaterFraction = transportedLiquidVolume > 0.0 ? volWater / transportedLiquidVolume : 0.0;
          sec.setInputWaterVolumeFraction(transportedWaterFraction);
          double waterCut = sec.getWaterCut();
          if (!Double.isFinite(waterCut) || waterCut <= 0.0 && transportedWaterFraction > 0.0
              || waterCut >= 1.0 && transportedWaterFraction < 1.0) {
            sec.setWaterCut(transportedWaterFraction);
            sec.setOilFractionInLiquid(1.0 - transportedWaterFraction);
            double existingAlphaL = sec.getLiquidHoldup();
            sec.setWaterHoldup(existingAlphaL * transportedWaterFraction);
            sec.setOilHoldup(existingAlphaL * (1.0 - transportedWaterFraction));
          }
        } else if (volTotal > 0 && volLiq > 0) {
          // Update water/oil split if both are present (preserve total liquid holdup)
          if (hasOil && hasWater) {
            double volOil = phaseVolumetricFlow(flash, "oil");
            double volWater = phaseVolumetricFlow(flash, "aqueous");
            // Transported fraction. The in-situ split is closed against it in
            // updateWaterOilHoldups, which may differ from it through slip.
            double transportedLiquidVolume = volOil + volWater;
            sec.setInputWaterVolumeFraction(transportedLiquidVolume > 0.0 ? volWater / transportedLiquidVolume : 0.0);
            // The flash provides a transported composition, not the in-situ slip split.
            // Resetting an interior split on every flash prevents the hydraulic fixed point
            // from converging. Seed only a newly appearing second liquid; its split is then
            // closed by the next momentum sweep and included in the convergence residual.
            double waterCut = sec.getWaterCut();
            if (!Double.isFinite(waterCut) || waterCut <= 0.0 || waterCut >= 1.0) {
              waterCut = transportedLiquidVolume > 0.0 ? volWater / transportedLiquidVolume : 0.0;
              sec.setWaterCut(waterCut);
              sec.setOilFractionInLiquid(1.0 - waterCut);
              double existingAlphaL = sec.getLiquidHoldup();
              sec.setWaterHoldup(existingAlphaL * waterCut);
              sec.setOilHoldup(existingAlphaL * (1.0 - waterCut));
            }
          } else if (hasWater && !hasOil) {
            // Gas + water only - all liquid is water
            sec.setInputWaterVolumeFraction(1.0);
            sec.setWaterCut(1.0);
            sec.setOilFractionInLiquid(0.0);
            sec.setWaterHoldup(sec.getLiquidHoldup());
            sec.setOilHoldup(0.0);
          } else if (hasOil && !hasWater) {
            // Gas + oil only - all liquid is oil
            sec.setInputWaterVolumeFraction(0.0);
            sec.setWaterCut(0.0);
            sec.setOilFractionInLiquid(1.0);
            sec.setOilHoldup(sec.getLiquidHoldup());
            sec.setWaterHoldup(0.0);
          }
        }

        // Update combined liquid properties
        if (hasOil && hasWater) {
          double rhoOil = flash.getPhase("oil").getDensity("kg/m3");
          double rhoWater = flash.getPhase("aqueous").getDensity("kg/m3");
          double muOil = flash.getPhase("oil").getViscosity("kg/msec");
          double muWater = flash.getPhase("aqueous").getViscosity("kg/msec");
          // Use the same in-situ oil/water property closure as the hydraulic split.
          // A separate Brinkman formula here imposed a different viscosity every flash
          // and prevented the intervening momentum sweeps from reaching a fixed point.
          sec.setOilDensity(rhoOil);
          sec.setWaterDensity(rhoWater);
          sec.setOilViscosity(muOil);
          sec.setWaterViscosity(muWater);
          sec.updateThreePhaseProperties();
          sec.setLiquidPhaseSoundSpeeds(flash.getPhase("oil").getSoundSpeed(),
              flash.getPhase("aqueous").getSoundSpeed());
          sec.setLiquidEnthalpy(calculateLiquidSpecificEnthalpy(flash, sec.getWaterCut()));

        } else if (hasOil) {
          sec.setLiquidDensity(flash.getPhase("oil").getDensity("kg/m3"));
          sec.setLiquidViscosity(flash.getPhase("oil").getViscosity("kg/msec"));
          sec.setLiquidSoundSpeed(flash.getPhase("oil").getSoundSpeed());
          sec.setLiquidEnthalpy(flash.getPhase("oil").getEnthalpy("J/kg"));
          sec.setWaterCut(0.0);
          sec.setOilFractionInLiquid(1.0);
          sec.setOilHoldup(sec.getLiquidHoldup());
          sec.setWaterHoldup(0.0);
        } else if (hasWater) {
          sec.setLiquidDensity(flash.getPhase("aqueous").getDensity("kg/m3"));
          sec.setLiquidViscosity(flash.getPhase("aqueous").getViscosity("kg/msec"));
          sec.setLiquidSoundSpeed(flash.getPhase("aqueous").getSoundSpeed());
          sec.setLiquidEnthalpy(flash.getPhase("aqueous").getEnthalpy("J/kg"));
          sec.setWaterCut(1.0);
          sec.setOilFractionInLiquid(0.0);
          sec.setWaterHoldup(sec.getLiquidHoldup());
          sec.setOilHoldup(0.0);
        }
      } catch (RuntimeException exception) {
        if (adiabaticEquilibrium) {
          throw new IllegalStateException(getName() + ": steady PH recovery failed at section " + i, exception);
        }
        logger.warn("Flash calculation failed for section {} at position {}", i, sec.getPosition(), exception);
      }
    }
  }

  /**
   * Select the PH energy march only for a stream-owned pure equilibrium inlet, an explicit face mesh, and no configured
   * wall heat or electrical heating. Source-free phase transport cannot use equilibrium PH fractions.
   *
   * @return whether the supported steady adiabatic equilibrium balance applies
   */
  private boolean usesSteadyAdiabaticEquilibrium() {
    return includeEnergyEquation && includeMassTransfer && enableJouleThomson && hasUnshiftedPreparedPurePhInlet()
        && cellFaceElevationProfile != null && heatTransferCoefficient == 0.0
        && (heatTransferProfile == null || java.util.Arrays.stream(heatTransferProfile).allMatch(u -> u == 0.0))
        && directElectricalHeatingPowerPerMeter == 0.0 && nonEquilibriumFilmTransfer == null
        && filmInterphaseTransfer == null && hydrocarbonPoolTransfer == null;
  }

  /**
   * Recover the equilibrium state for the steady, no-shaft-work balance h + gz = constant, neglecting kinetic energy
   * changes consistently with the existing steady thermal march. The reference datum is the physical inlet face, not
   * the first cell centre. A PH flash supplies both temperature and latent phase redistribution.
   *
   * @param fluid independent fluid at the required mass rate
   * @param pressurePa local pressure in Pa
   * @param elevationM local elevation in m
   */
  private void flashSteadyAdiabaticEquilibrium(SystemInterface fluid, double pressurePa, double elevationM) {
    double targetEnthalpy = referenceFluid.getEnthalpy("J/kg")
        - GRAVITY_ACCELERATION * (elevationM - cellFaceElevationProfile[0]);
    fluid.setPressure(pressurePa, "Pa");
    new ThermodynamicOperations(fluid).PHflash(targetEnthalpy, "J/kg");
    double error = fluid.getEnthalpy("J/kg") - targetEnthalpy;
    if (!Double.isFinite(error) || Math.abs(error) > 0.1) {
      throw new IllegalStateException("Steady adiabatic PH enthalpy residual [J/kg]: " + error);
    }
  }

  /**
   * Combine oil and water specific enthalpies using the masses in a unit liquid volume.
   *
   * @param fluid flashed fluid containing both oil and aqueous phases
   * @param waterVolumeFraction in-situ water fraction of the liquid volume
   * @return mass-specific liquid enthalpy in J/kg
   */
  private static double calculateLiquidSpecificEnthalpy(SystemInterface fluid, double waterVolumeFraction) {
    double oilMass = (1.0 - waterVolumeFraction) * fluid.getPhase("oil").getDensity("kg/m3");
    double waterMass = waterVolumeFraction * fluid.getPhase("aqueous").getDensity("kg/m3");
    return (oilMass * fluid.getPhase("oil").getEnthalpy("J/kg")
        + waterMass * fluid.getPhase("aqueous").getEnthalpy("J/kg")) / (oilMass + waterMass);
  }

  /**
   * Update temperature profile along the pipe accounting for heat transfer.
   *
   * <p>
   * Steady-state energy balance: m_dot * Cp * dT/dx = -h * π * D * (T - T_surface) + q_DEH - μ_JT * dP/dx
   * </p>
   *
   * @param massFlow Total mass flow rate [kg/s]
   * @param area Pipe cross-sectional area [m²]
   */
  private void updateTemperatureProfile(double massFlow, double area) {
    // Get mixture heat capacity from inlet fluid
    SystemInterface inletFluid = getInletStream().getFluid();
    double Cp = inletFluid.getCp("J/kgK");
    if (Cp <= 0 || Double.isNaN(Cp)) {
      Cp = 2000.0; // Default if not available (gas-liquid mixture)
    }

    // Get Joule-Thomson coefficient if enabled
    double muJT = 0.0;
    if (enableJouleThomson) {
      try {
        // Real thermodynamic coefficient for the actual (possibly two-phase) mixture.
        // Do not gate this on Cp/Cv: for a two-phase mixture that ratio is not bounded by 1..2.
        double muJTperBar = inletFluid.getJouleThomsonCoefficient("K/bar");
        if (!Double.isNaN(muJTperBar) && Math.abs(muJTperBar) < 10.0) {
          muJT = muJTperBar / 1.0e5; // K/bar to K/Pa
        }
      } catch (Exception e) {
        muJT = 0.0;
      }
    }

    double pipePerimeter = Math.PI * diameter;
    double P_prev = sections[0].getPressure();

    // Equilibrium thermal derivatives are refreshed on the flash cadence and reused in between.
    boolean refreshThermal = enableJouleThomson && referenceFluid != null && (steadyThermalCp == null
        || steadyThermalCp.length != numberOfSections || steadyThermalCalls % Math.max(1, ssFlashInterval) == 0);
    if (steadyThermalCp == null || steadyThermalCp.length != numberOfSections) {
      steadyThermalCp = new double[numberOfSections];
      steadyThermalJouleThomson = new double[numberOfSections];
      java.util.Arrays.fill(steadyThermalCp, Double.NaN);
      java.util.Arrays.fill(steadyThermalJouleThomson, Double.NaN);
    }
    steadyThermalCalls++;

    // March through pipe solving energy equation
    for (int i = 1; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      TwoFluidSection prev = sections[i - 1];

      double T_prev = prev.getTemperature();

      // Get local heat transfer coefficient (profile or constant)
      double h = heatTransferCoefficient;
      if (heatTransferProfile != null && i < heatTransferProfile.length) {
        h = heatTransferProfile[i];
      }

      // Get local surface temperature (profile or constant)
      double T_surface = surfaceTemperature;
      if (surfaceTemperatureProfile != null && i < surfaceTemperatureProfile.length) {
        T_surface = surfaceTemperatureProfile[i];
      }

      // Add soil thermal resistance if applicable
      if (soilThermalResistance > 0 && h > 0) {
        // Effective U = 1 / (1/h + R_soil)
        h = 1.0 / (1.0 / h + soilThermalResistance);
      }

      // Joule-Thomson cooling from pressure drop
      double dP = sec.getPressure() - P_prev;
      // Equilibrium (phase-change inclusive) heat capacity and Joule-Thomson coefficient at the local
      // state: a frozen-phase Cp ignores the latent heat released as condensate drops out, so the
      // same wall duty cools a two-phase line too fast.
      double sectionCp = Cp;
      double muJTlocal = muJT;
      if (refreshThermal) {
        double[] derivatives = equilibriumThermalDerivatives(0.5 * (sec.getPressure() + P_prev), T_prev);
        if (derivatives != null) {
          steadyThermalCp[i] = derivatives[0];
          steadyThermalJouleThomson[i] = derivatives[1];
        } else {
          steadyThermalCp[i] = Double.NaN;
          steadyThermalJouleThomson[i] = localJouleThomsonCoefficient(0.5 * (sec.getPressure() + P_prev), T_prev, muJT);
        }
      }
      if (enableJouleThomson && referenceFluid != null) {
        if (Double.isFinite(steadyThermalCp[i]) && steadyThermalCp[i] > 0.0) {
          sectionCp = steadyThermalCp[i];
        }
        if (Double.isFinite(steadyThermalJouleThomson[i])) {
          muJTlocal = steadyThermalJouleThomson[i];
        }
      }
      double dT_JT = muJTlocal * dP; // Temperature change due to J-T effect
      // Steady flow energy balance dh = q - g dz: lifting the fluid converts enthalpy to potential
      // energy. Without this term the hydrostatic part of dP is wrongly credited as JT heating.
      double dT_gravity = -GRAVITY_ACCELERATION * (sec.getElevation() - prev.getElevation()) / sectionCp;

      // Heat transfer calculation with exponential solution. Direct electrical heating enters as a
      // uniform source, which shifts the asymptote the exponential decays towards from the surface
      // temperature to the wall-loss/DEH balance temperature. Solving it this way is exact for a
      // constant source and cannot overshoot the balance the way explicit per-segment stepping does.
      double T_new;
      double T_asymptote = T_surface;
      if (h > 0 && massFlow > 0 && sectionCp > 0) {
        T_asymptote = T_surface + directElectricalHeatingPowerPerMeter / (h * pipePerimeter);
        double exponent = -h * pipePerimeter * sec.getLength() / (massFlow * sectionCp);
        T_new = T_asymptote + (T_prev - T_asymptote) * Math.exp(exponent);
      } else {
        T_new = T_prev;
        if (massFlow > 0 && sectionCp > 0) {
          T_new += directElectricalHeatingPowerPerMeter * sec.getLength() / (massFlow * sectionCp);
        }
      }

      // Bound the heat-exchange term only: wall heat transfer alone can approach the balance
      // temperature but never cross it. Joule-Thomson is applied afterwards and is deliberately
      // not bounded by the surface temperature, because expansion cooling can and does take the
      // fluid below ambient - that is what drives subsea hydrate and MDMT exposure.
      if (h > 0) {
        if (T_prev > T_asymptote) {
          T_new = Math.max(T_new, T_asymptote);
          T_new = Math.min(T_new, T_prev);
        } else {
          T_new = Math.min(T_new, T_asymptote);
          T_new = Math.max(T_new, T_prev);
        }
      }

      // Add Joule-Thomson effect and the potential-energy change
      T_new += dT_JT + dT_gravity;

      T_new = Math.max(T_new, 100.0); // Never below 100K (absolute minimum)

      sec.setTemperature(T_new);

      P_prev = sec.getPressure();
    }
  }

  /**
   * Evaluate the Joule-Thomson coefficient at a local pipe state.
   *
   * <p>
   * The coefficient of a rich gas rises substantially as the fluid expands along the line, so holding the inlet value
   * over the whole pipe under-predicts the expansion cooling.
   * </p>
   *
   * @param pressurePa local pressure in Pa
   * @param temperatureK local temperature in K
   * @param fallback coefficient in K/Pa to return when the local flash is unavailable or fails
   * @return Joule-Thomson coefficient in K/Pa
   */
  private double localJouleThomsonCoefficient(double pressurePa, double temperatureK, double fallback) {
    if (!enableJouleThomson || referenceFluid == null || pressurePa <= 0.0 || temperatureK <= 0.0) {
      return fallback;
    }
    try {
      SystemInterface local = referenceFluid.clone();
      local.setPressure(pressurePa / 1.0e5, "bara");
      local.setTemperature(temperatureK, "K");
      new ThermodynamicOperations(local).TPflash();
      local.initProperties();
      double muJTperBar = local.getJouleThomsonCoefficient("K/bar");
      if (Double.isNaN(muJTperBar) || Math.abs(muJTperBar) >= 10.0) {
        return fallback;
      }
      return muJTperBar / 1.0e5;
    } catch (Exception e) {
      return fallback;
    }
  }

  /**
   * Equilibrium heat capacity and Joule-Thomson coefficient of the flowing mixture at a local state.
   *
   * <p>
   * Both are finite differences of the equilibrium specific enthalpy, so condensation and vaporisation are included:
   * {@code cp = (dh/dT)_P} and {@code muJT = -(dh/dP)_T / cp}. A frozen-phase heat capacity omits the latent heat and
   * over-predicts wall cooling of a two-phase line.
   * </p>
   *
   * @param pressurePa local pressure in Pa
   * @param temperatureK local temperature in K
   * @return {cp in J/(kg K), muJT in K/Pa}, or null when a flash fails or the result is not physical
   */
  private double[] equilibriumThermalDerivatives(double pressurePa, double temperatureK) {
    if (referenceFluid == null || !(pressurePa > 2.0 * THERMAL_DERIVATIVE_PRESSURE_STEP) || !(temperatureK > 100.0)) {
      return null;
    }
    try {
      double h0 = equilibriumSpecificEnthalpy(pressurePa, temperatureK);
      double hT = equilibriumSpecificEnthalpy(pressurePa, temperatureK + THERMAL_DERIVATIVE_TEMPERATURE_STEP);
      double hP = equilibriumSpecificEnthalpy(pressurePa - THERMAL_DERIVATIVE_PRESSURE_STEP, temperatureK);
      double cp = (hT - h0) / THERMAL_DERIVATIVE_TEMPERATURE_STEP;
      if (!Double.isFinite(cp) || cp <= 0.0 || !Double.isFinite(hP)) {
        return null;
      }
      double muJT = (hP - h0) / THERMAL_DERIVATIVE_PRESSURE_STEP / cp;
      if (!Double.isFinite(muJT) || Math.abs(muJT) >= 10.0 / 1.0e5) {
        return null;
      }
      return new double[] {cp, muJT};
    } catch (Exception e) {
      return null;
    }
  }

  /**
   * Equilibrium specific enthalpy of the reference fluid.
   *
   * @param pressurePa pressure in Pa
   * @param temperatureK temperature in K
   * @return specific enthalpy in J/kg
   */
  private double equilibriumSpecificEnthalpy(double pressurePa, double temperatureK) {
    SystemInterface local = referenceFluid.clone();
    local.setPressure(pressurePa / 1.0e5, "bara");
    local.setTemperature(temperatureK, "K");
    new ThermodynamicOperations(local).TPflash();
    local.init(2);
    return local.getEnthalpy() / (local.getTotalNumberOfMoles() * local.getMolarMass());
  }

  /** Time-integrated thermal-model terms for one accepted internal step. */
  private static final class ThermalEnergyStep {
    private double fluidEnergyChangeJ;
    private double wallEnergyChangeJ;
    private double sensibleAdvectionEnergyJ;
    private double jouleThomsonEnergyJ;
    private double latentHeatEnergyJ;
    private double ambientHeatLossJ;
    private double directElectricalHeatingEnergyJ;
  }

  /**
   * Update temperature after an accepted transient hydrodynamic step.
   *
   * <p>
   * Sensible-energy advection uses the integration-weighted phase-resolved finite-volume face mass fluxes retained for
   * each hydrodynamic stage. CLOSED external faces are therefore exactly adiabatic to mass transport while internal
   * convection remains active. Radial heat transfer is applied to every physical cell, including section zero. This
   * post-step update is the sole owner of ambient heat exchange; the equation object's duplicate wall source is
   * disabled by the heat-transfer setters.
   * </p>
   *
   * @param dt time step in seconds
   * @param phaseMassFaceFluxes integration-weighted gas, oil, and water face mass flows in kg/s
   * @param latentHeatEnergyByCellJ compositional/interphase heat added in each cell over the step, in joules
   * @return time-integrated sensible-energy terms for the accepted step
   */
  private ThermalEnergyStep updateTransientTemperature(double dt, double[][] phaseMassFaceFluxes,
      double[] latentHeatEnergyByCellJ) {
    SystemInterface inletFluid = getInletStream().getFluid();
    double Cp = transientHeatCapacity(inletFluid);

    if (wallTemperatureProfile == null || wallTemperatureProfile.length != numberOfSections) {
      wallTemperatureProfile = new double[numberOfSections];
      double steadyOuterDiameter = diameter + 2.0 * wallThickness;
      for (int i = 0; i < numberOfSections; i++) {
        // Start the wall at its steady conduction temperature so that a steady handoff does not
        // spend a wall time constant (hours on a steel line) charging or discharging the wall.
        double fluidTemperature = sections[i].getTemperature();
        double ambient = surfaceTemperature;
        if (surfaceTemperatureProfile != null && i < surfaceTemperatureProfile.length) {
          ambient = surfaceTemperatureProfile[i];
        }
        boolean hasWallLoss = enableHeatTransfer && heatTransferCoefficient > 0.0 && !useMultilayerThermalModel;
        if (hasWallLoss) {
          double[] split = wallFilmSplit(i, sections[i], phaseMassFaceFluxes, steadyOuterDiameter);
          double filmConductance = split[0] * Math.PI * diameter;
          double outerConductance = split[1] * Math.PI * steadyOuterDiameter;
          double total = filmConductance + outerConductance;
          wallTemperatureProfile[i] = total > 0.0
              ? (filmConductance * fluidTemperature + outerConductance * ambient) / total
              : 0.5 * (fluidTemperature + ambient);
        } else {
          wallTemperatureProfile[i] = fluidTemperature;
        }
      }
    }

    if (hydrateRiskSections == null || hydrateRiskSections.length != numberOfSections) {
      hydrateRiskSections = new boolean[numberOfSections];
      waxRiskSections = new boolean[numberOfSections];
    }

    double muJT = transientJouleThomsonCoefficient(inletFluid);
    double[] previousFluidTemperatures = new double[numberOfSections];
    for (int section = 0; section < numberOfSections; section++) {
      previousFluidTemperatures[section] = sections[section].getTemperature();
    }

    if (useMultilayerThermalModel && thermalCalculator != null) {
      return updateTransientTemperatureMultilayer(phaseMassFaceFluxes, previousFluidTemperatures,
          latentHeatEnergyByCellJ, dt, Cp, muJT);
    }

    double pipePerimeter = Math.PI * diameter;
    double outerDiameter = diameter + 2.0 * wallThickness;
    double outerPerimeter = Math.PI * outerDiameter;
    double wallArea = Math.PI * (outerDiameter * outerDiameter - diameter * diameter) / 4.0;
    double wallMassPerLength = wallArea * wallDensity;
    double fallbackFluidMassPerLength = sections[0].getArea() * inletFluid.getDensity("kg/m3");
    ThermalEnergyStep energyStep = new ThermalEnergyStep();

    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      double oldFluidTemperature = previousFluidTemperatures[i];
      double wallTemperature = wallTemperatureProfile[i];
      double oldWallTemperature = wallTemperature;

      double ambientTemperature = surfaceTemperature;
      if (surfaceTemperatureProfile != null && i < surfaceTemperatureProfile.length) {
        ambientTemperature = surfaceTemperatureProfile[i];
      }

      double[] split = wallFilmSplit(i, sec, phaseMassFaceFluxes, outerDiameter);
      double hFilm = split[0];
      double hOuter = split[1];

      double sensibleAdvection = calcSensibleAdvectionSource(i, phaseMassFaceFluxes, previousFluidTemperatures, Cp);
      double jouleThomsonSource = calcLocalJouleThomsonSource(i, phaseMassFaceFluxes, Cp, muJT)
          + calcGravityWorkSource(i, phaseMassFaceFluxes);
      double latentHeatSource = latentHeatEnergyByCellJ[i] / (dt * sec.getLength());
      double dehSource = directElectricalHeatingPowerPerMeter;

      double wallThermalMass = wallMassPerLength * wallHeatCapacity;
      double fluidMassPerLength = getLocalFluidMassPerLength(sec, fallbackFluidMassPerLength);
      double[] temperatures = advanceSimpleWallThermalState(oldFluidTemperature, oldWallTemperature, ambientTemperature,
          fluidMassPerLength * Cp, wallThermalMass, hFilm * pipePerimeter, hOuter * outerPerimeter,
          sensibleAdvection + jouleThomsonSource + latentHeatSource + dehSource, dt);
      double newFluidTemperature = temperatures[0];
      wallTemperature = temperatures[1];
      wallTemperatureProfile[i] = wallTemperature;
      // Use the same implicit endpoint heat flux in both the state update and the energy ledger.
      double wallToAmbientHeat = hOuter * outerPerimeter * (wallTemperature - ambientTemperature);
      newFluidTemperature = Math.max(newFluidTemperature, 100.0);
      sec.setTemperature(newFluidTemperature);
      updateThermalRiskFlags(i, newFluidTemperature);

      double cellLength = sec.getLength();
      energyStep.fluidEnergyChangeJ += (newFluidTemperature - oldFluidTemperature) * fluidMassPerLength * Cp
          * cellLength;
      energyStep.wallEnergyChangeJ += (wallTemperature - oldWallTemperature) * wallThermalMass * cellLength;
      energyStep.sensibleAdvectionEnergyJ += sensibleAdvection * dt * cellLength;
      energyStep.jouleThomsonEnergyJ += jouleThomsonSource * dt * cellLength;
      energyStep.latentHeatEnergyJ += latentHeatEnergyByCellJ[i];
      energyStep.ambientHeatLossJ += wallToAmbientHeat * dt * cellLength;
      energyStep.directElectricalHeatingEnergyJ += dehSource * dt * cellLength;
    }
    return energyStep;
  }

  /**
   * Advance local fluid-wall exchange with a conservative backward-Euler two-temperature solve.
   *
   * <p>
   * Advection and non-wall sources are supplied explicitly. Eliminating the fluid temperature leaves a positive scalar
   * wall equation, avoiding cancellation of the large film terms in a two-by-two determinant. Nonnegative conductances
   * and capacities keep an unforced step within the initial/ambient temperature bounds even when the physical film
   * relaxation is much faster than the hydrodynamic step. Zero wall capacity gives the instantaneous series-resistance
   * limit. Temporal accuracy of the explicit sources still requires timestep refinement.
   * </p>
   *
   * @param fluidTemperature initial fluid temperature in K
   * @param wallTemperature initial wall temperature in K
   * @param ambientTemperature ambient temperature in K
   * @param fluidCapacity fluid heat capacity per unit length in J/(m K), positive
   * @param wallCapacity wall heat capacity per unit length in J/(m K), nonnegative
   * @param filmConductance fluid-to-wall conductance per unit length in W/(m K)
   * @param outerConductance wall-to-ambient conductance per unit length in W/(m K)
   * @param fluidSource explicit non-wall heat source per unit length in W/m
   * @param dt step duration in s
   * @return updated fluid and wall temperatures in K
   */
  static double[] advanceSimpleWallThermalState(double fluidTemperature, double wallTemperature,
      double ambientTemperature, double fluidCapacity, double wallCapacity, double filmConductance,
      double outerConductance, double fluidSource, double dt) {
    double filmRatio = dt * filmConductance / fluidCapacity;
    double forcedFluidTemperature = fluidTemperature + dt * fluidSource / fluidCapacity;
    double effectiveFilm = filmConductance / (1.0 + filmRatio);
    double wallDenominator = wallCapacity + dt * (outerConductance + effectiveFilm);
    double updatedWall = wallDenominator > 0.0
        ? (wallCapacity * wallTemperature
            + dt * (outerConductance * ambientTemperature + effectiveFilm * forcedFluidTemperature)) / wallDenominator
        : wallTemperature;
    double updatedFluid = (forcedFluidTemperature + filmRatio * updatedWall) / (1.0 + filmRatio);
    return new double[] {updatedFluid, updatedWall};
  }

  /**
   * Select the conservative local phase inventory used as fluid thermal inertia.
   *
   * @param section finite-volume cell
   * @param fallbackMassPerLength fallback inventory in kg/m
   * @return finite positive fluid inventory in kg/m
   */
  private double getLocalFluidMassPerLength(TwoFluidSection section, double fallbackMassPerLength) {
    double localMass = section.getGasMassPerLength() + section.getOilMassPerLength() + section.getWaterMassPerLength();
    return selectFinitePositiveFluidMassPerLength(localMass, fallbackMassPerLength);
  }

  /**
   * Select a finite positive thermal-inertia value, preferring local conservative inventory.
   *
   * @param localMassPerLength local phase inventory in kg/m
   * @param fallbackMassPerLength fallback inventory in kg/m
   * @return local value, fallback value, or the positive numerical floor
   */
  static double selectFinitePositiveFluidMassPerLength(double localMassPerLength, double fallbackMassPerLength) {
    if (Double.isFinite(localMassPerLength) && localMassPerLength > 0.0) {
      return localMassPerLength;
    }
    if (Double.isFinite(fallbackMassPerLength) && fallbackMassPerLength > 0.0) {
      return fallbackMassPerLength;
    }
    return 1.0e-12;
  }

  /**
   * Calculate the explicit sensible-energy advection source for one cell.
   *
   * @param cell zero-based cell index
   * @param phaseMassFaceFluxes face-by-phase mass flows in kg/s
   * @param previousFluidTemperatures immutable pre-update cell temperatures in kelvin
   * @param Cp fluid heat capacity in J/(kg K)
   * @return sensible-energy source in W/m
   */
  private double calcSensibleAdvectionSource(int cell, double[][] phaseMassFaceFluxes,
      double[] previousFluidTemperatures, double Cp) {
    return calculateExplicitSensibleAdvectionSource(cell, phaseMassFaceFluxes, previousFluidTemperatures,
        getInletStream().getFluid().getTemperature("K"), Cp, sections[cell].getLength());
  }

  /**
   * Apply first-order upwinding to phase-resolved face mass flows using one pre-update temperature snapshot.
   *
   * <p>
   * Positive face flow is oriented from inlet to outlet. The external inlet uses {@code inletTemperature}; internal
   * reverse flow uses the downstream cell. The external outlet is outflow-only.
   * </p>
   *
   * @param cell zero-based cell index
   * @param phaseMassFaceFluxes face-by-phase mass flows in kg/s, with one more face than cells
   * @param previousFluidTemperatures cell temperatures in kelvin before the explicit update
   * @param inletTemperature external inlet temperature in kelvin
   * @param Cp fluid heat capacity in J/(kg K)
   * @param cellLength cell length in metres
   * @return sensible-energy source in W/m
   */
  static double calculateExplicitSensibleAdvectionSource(int cell, double[][] phaseMassFaceFluxes,
      double[] previousFluidTemperatures, double inletTemperature, double Cp, double cellLength) {
    double cellTemperature = previousFluidTemperatures[cell];
    double source = 0.0;
    for (int phase = 0; phase < 3; phase++) {
      double leftMassFlow = phaseMassFaceFluxes[cell][phase];
      double rightMassFlow = phaseMassFaceFluxes[cell + 1][phase];

      double leftUpwindTemperature = cellTemperature;
      if (leftMassFlow > 0.0) {
        leftUpwindTemperature = cell == 0 ? inletTemperature : previousFluidTemperatures[cell - 1];
      }

      double rightUpwindTemperature = cellTemperature;
      if (rightMassFlow < 0.0 && cell + 1 < previousFluidTemperatures.length) {
        rightUpwindTemperature = previousFluidTemperatures[cell + 1];
      }
      // The external outlet mass flux is outflow-only. The negative right-flow branch above therefore applies only
      // to internal faces, where the downstream cell supplies the upwind temperature.

      source += Cp * (leftMassFlow * (leftUpwindTemperature - cellTemperature)
          - rightMassFlow * (rightUpwindTemperature - cellTemperature)) / cellLength;
    }
    return source;
  }

  private double calcLocalJouleThomsonSource(int cell, double[][] phaseMassFaceFluxes, double Cp, double muJT) {
    double leftPressure = cell > 0 ? sections[cell - 1].getPressure() : Double.NaN;
    double rightPressure = cell + 1 < numberOfSections ? sections[cell + 1].getPressure() : Double.NaN;
    return calculateLocalJouleThomsonSource(cell, phaseMassFaceFluxes, leftPressure, sections[cell].getPressure(),
        rightPressure, Cp, muJT, sections[cell].getLength());
  }

  /**
   * Potential-energy work of the mass entering a cell through its internal faces, in W/m.
   *
   * <p>
   * Mirrors the steady {@code dh = q - g dz} balance: fluid lifted between cell centres loses enthalpy.
   * </p>
   *
   * @param cell zero-based cell index
   * @param phaseMassFaceFluxes face-by-phase mass flows in kg/s
   * @return gravity work source in W/m (negative for uphill flow)
   */
  private double calcGravityWorkSource(int cell, double[][] phaseMassFaceFluxes) {
    double length = sections[cell].getLength();
    if (length <= 0.0) {
      return 0.0;
    }
    double source = 0.0;
    for (int phase = 0; phase < 3; phase++) {
      double left = phaseMassFaceFluxes[cell][phase];
      if (left > 0.0 && cell > 0) {
        source -= left * GRAVITY_ACCELERATION * (sections[cell].getElevation() - sections[cell - 1].getElevation())
            / length;
      }
      double right = phaseMassFaceFluxes[cell + 1][phase];
      if (right < 0.0 && cell + 1 < numberOfSections) {
        source -= right * GRAVITY_ACCELERATION * (sections[cell + 1].getElevation() - sections[cell].getElevation())
            / length;
      }
    }
    return source;
  }

  /**
   * Mass heat capacity for the transient energy update.
   *
   * <p>
   * Taken from the steady reference fluid for the same reason as {@link #transientJouleThomsonCoefficient}: the live
   * inlet stream's property state is not refreshed by a flow-rate edit, so reading it would couple a disconnected inlet
   * into the thermal inertia of a closed pipe.
   * </p>
   *
   * @param inletFluid the inlet fluid, used only when no reference fluid exists
   * @return heat capacity in J/(kg K); 2000 when unavailable
   */
  private double transientHeatCapacity(SystemInterface inletFluid) {
    if (Double.isFinite(transientHeatCapacity)) {
      return transientHeatCapacity;
    }
    double value = Double.NaN;
    try {
      value = (referenceFluid != null ? referenceFluid : inletFluid).getCp("J/kgK");
    } catch (Exception e) {
      logger.debug("Transient heat capacity unavailable: {}", e.getMessage());
    }
    if (!Double.isFinite(value) || value <= 0.0) {
      value = 2000.0;
    }
    transientHeatCapacity = value;
    return value;
  }

  /**
   * Joule-Thomson coefficient for the transient energy update.
   *
   * <p>
   * Taken from the reference fluid captured at the steady solve rather than the live inlet stream, whose property state
   * can change with a flow-rate edit that does not touch the thermodynamic state (and must not, for a closed inlet).
   * </p>
   *
   * @param inletFluid the inlet fluid, used only when no reference fluid exists
   * @return coefficient in K/Pa, zero when disabled or unavailable
   */
  private double transientJouleThomsonCoefficient(SystemInterface inletFluid) {
    if (!enableJouleThomson) {
      return 0.0;
    }
    if (Double.isFinite(transientJouleThomson)) {
      return transientJouleThomson;
    }
    double value = 0.0;
    try {
      SystemInterface source = referenceFluid != null ? referenceFluid.clone() : inletFluid.clone();
      new ThermodynamicOperations(source).TPflash();
      source.initProperties();
      double muJTperBar = source.getJouleThomsonCoefficient("K/bar");
      if (Double.isFinite(muJTperBar) && Math.abs(muJTperBar) < 10.0) {
        value = muJTperBar / 1.0e5;
      }
    } catch (Exception e) {
      logger.debug("Inlet Joule-Thomson coefficient unavailable: {}", e.getMessage());
    }
    transientJouleThomson = value;
    return value;
  }

  /**
   * Calculate the Joule-Thomson source from mass entering a cell at either internal face.
   *
   * <p>
   * Positive face flow is oriented from inlet to outlet. Forward flow therefore uses the left-face pressure increase,
   * while reverse flow uses the right-face pressure increase with the same spatial orientation. External faces are
   * excluded because no external boundary pressure is available to define their local gradient.
   * </p>
   *
   * @param cell zero-based cell index
   * @param phaseMassFaceFluxes face-by-phase mass flows in kg/s
   * @param leftPressure left-neighbour pressure in pascals, or NaN at the inlet boundary
   * @param cellPressure cell pressure in pascals
   * @param rightPressure right-neighbour pressure in pascals, or NaN at the outlet boundary
   * @param Cp fluid heat capacity in J/(kg K)
   * @param muJT Joule-Thomson coefficient in K/Pa
   * @param cellLength cell length in metres
   * @return Joule-Thomson energy source in W/m
   */
  static double calculateLocalJouleThomsonSource(int cell, double[][] phaseMassFaceFluxes, double leftPressure,
      double cellPressure, double rightPressure, double Cp, double muJT, double cellLength) {
    if (muJT == 0.0 || cellLength <= 0.0) {
      return 0.0;
    }
    double source = 0.0;
    for (int phase = 0; phase < 3; phase++) {
      double leftMassFlow = phaseMassFaceFluxes[cell][phase];
      if (leftMassFlow > 0.0 && Double.isFinite(leftPressure)) {
        source += leftMassFlow * Cp * muJT * (cellPressure - leftPressure) / cellLength;
      }
      double rightMassFlow = phaseMassFaceFluxes[cell + 1][phase];
      if (rightMassFlow < 0.0 && Double.isFinite(rightPressure)) {
        source += rightMassFlow * Cp * muJT * (rightPressure - cellPressure) / cellLength;
      }
    }
    return source;
  }

  private double getCellFaceThroughput(int cell, double[][] phaseMassFaceFluxes) {
    double leftThroughput = 0.0;
    double rightThroughput = 0.0;
    for (int phase = 0; phase < 3; phase++) {
      leftThroughput += Math.abs(phaseMassFaceFluxes[cell][phase]);
      rightThroughput += Math.abs(phaseMassFaceFluxes[cell + 1][phase]);
    }
    return Math.max(leftThroughput, rightThroughput);
  }

  private void updateThermalRiskFlags(int section, double temperature) {
    if (hydrateRiskSections == null || hydrateRiskSections.length != numberOfSections) {
      hydrateRiskSections = new boolean[numberOfSections];
      waxRiskSections = new boolean[numberOfSections];
    }
    hydrateRiskSections[section] = hydrateFormationTemperature > 0.0 && temperature < hydrateFormationTemperature;
    waxRiskSections[section] = waxAppearanceTemperature > 0.0 && temperature < waxAppearanceTemperature;
  }

  /**
   * Update temperature using the multi-layer radial thermal model.
   *
   * @param phaseMassFaceFluxes gas, oil, and water mass flow at every finite-volume face in kg/s
   * @param previousFluidTemperatures pre-update cell temperatures in kelvin
   * @param latentHeatEnergyByCellJ compositional/interphase heat added in each cell over the step, in joules
   * @param dt time step in seconds
   * @param Cp fluid heat capacity in J/(kg K)
   * @param muJT Joule-Thomson coefficient in K/Pa
   * @return time-integrated sensible-energy terms for the accepted step
   */
  private ThermalEnergyStep updateTransientTemperatureMultilayer(double[][] phaseMassFaceFluxes,
      double[] previousFluidTemperatures, double[] latentHeatEnergyByCellJ, double dt, double Cp, double muJT) {
    double fallbackFluidMassPerLength = sections[0].getArea() * getInletStream().getFluid().getDensity("kg/m3");
    double[][] layerTemperatures = getOrInitializeMultilayerLayerTemperatures();
    ThermalEnergyStep energyStep = new ThermalEnergyStep();

    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      double oldFluidTemperature = previousFluidTemperatures[i];
      double oldWallEnergyPerLength = calculateMultilayerThermalEnergyPerLength(thermalCalculator,
          layerTemperatures[i]);
      double ambientTemperature = surfaceTemperature;
      if (surfaceTemperatureProfile != null && i < surfaceTemperatureProfile.length) {
        ambientTemperature = surfaceTemperatureProfile[i];
      }

      double localMassFlow = getCellFaceThroughput(i, phaseMassFaceFluxes);
      double hInner = calculateInnerHTC(localMassFlow, sec.getArea());
      double sensibleAdvection = calcSensibleAdvectionSource(i, phaseMassFaceFluxes, previousFluidTemperatures, Cp);
      double jouleThomsonSource = calcLocalJouleThomsonSource(i, phaseMassFaceFluxes, Cp, muJT)
          + calcGravityWorkSource(i, phaseMassFaceFluxes);
      double latentHeatSource = latentHeatEnergyByCellJ[i] / (dt * sec.getLength());
      double dehSource = directElectricalHeatingPowerPerMeter;
      double fluidMassPerLength = getLocalFluidMassPerLength(sec, fallbackFluidMassPerLength);
      double newFluidTemperature = advanceCoupledMultilayerCellThermalState(thermalCalculator, layerTemperatures[i],
          oldFluidTemperature, ambientTemperature, hInner, fluidMassPerLength * Cp,
          sensibleAdvection + jouleThomsonSource + latentHeatSource + dehSource, dt);
      double ambientHeatLoss = thermalCalculator.getLastAmbientHeatTransferPerLength();
      sec.setTemperature(newFluidTemperature);

      if (thermalCalculator.getNumberOfLayers() > 0) {
        wallTemperatureProfile[i] = multilayerInnerWallSurfaceTemperature(thermalCalculator);
      }
      updateThermalRiskFlags(i, newFluidTemperature);

      double cellLength = sec.getLength();
      double newWallEnergyPerLength = calculateMultilayerThermalEnergyPerLength(thermalCalculator,
          layerTemperatures[i]);
      energyStep.fluidEnergyChangeJ += (newFluidTemperature - oldFluidTemperature) * fluidMassPerLength * Cp
          * cellLength;
      energyStep.wallEnergyChangeJ += (newWallEnergyPerLength - oldWallEnergyPerLength) * cellLength;
      energyStep.sensibleAdvectionEnergyJ += sensibleAdvection * dt * cellLength;
      energyStep.jouleThomsonEnergyJ += jouleThomsonSource * dt * cellLength;
      energyStep.latentHeatEnergyJ += latentHeatEnergyByCellJ[i];
      energyStep.ambientHeatLossJ += ambientHeatLoss * dt * cellLength;
      energyStep.directElectricalHeatingEnergyJ += dehSource * dt * cellLength;
    }
    return energyStep;
  }

  /**
   * Calculate stored sensible energy in one cell's radial layers per unit pipe length.
   *
   * @param calculator configured radial-layer properties
   * @param layerTemperatures cell-owned radial-layer temperatures in kelvin
   * @return stored radial-layer energy in J/m relative to zero kelvin
   */
  private static double calculateMultilayerThermalEnergyPerLength(MultilayerThermalCalculator calculator,
      double[] layerTemperatures) {
    double energyPerLength = 0.0;
    List<RadialThermalLayer> layers = calculator.getLayers();
    for (int layer = 0; layer < layers.size(); layer++) {
      energyPerLength += layers.get(layer).getThermalMassPerLength() * layerTemperatures[layer];
    }
    return energyPerLength;
  }

  /**
   * Advance one cell's radial thermal state using a shared calculator configuration.
   *
   * <p>
   * The stored layer temperatures are restored before every advance so sequential cells cannot inherit another cell's
   * state. The updated temperatures are copied back into the caller-owned array.
   * </p>
   *
   * @param calculator configured radial thermal calculator
   * @param layerTemperatures persistent layer temperatures for one cell, in kelvin
   * @param fluidTemperature cell fluid temperature in kelvin
   * @param ambientTemperature local ambient temperature in kelvin
   * @param innerHeatTransferCoefficient fluid-side heat-transfer coefficient in W/(m2 K)
   * @param dt accepted thermal time step in seconds
   * @return inner-wall interface temperature in kelvin, or {@link Double#NaN} when no layers are configured
   * @throws IllegalArgumentException if the stored profile does not match the configured layer count
   */
  static double advanceMultilayerCellThermalState(MultilayerThermalCalculator calculator, double[] layerTemperatures,
      double fluidTemperature, double ambientTemperature, double innerHeatTransferCoefficient, double dt) {
    List<RadialThermalLayer> layers = calculator.getLayers();
    if (layerTemperatures == null || layerTemperatures.length != layers.size()) {
      throw new IllegalArgumentException("Stored radial-layer profile must match the configured layer count");
    }
    for (int layerIndex = 0; layerIndex < layers.size(); layerIndex++) {
      layers.get(layerIndex).initializeTemperature(layerTemperatures[layerIndex]);
    }

    calculator.setFluidTemperature(fluidTemperature);
    calculator.setAmbientTemperature(ambientTemperature);
    calculator.setInnerHTC(innerHeatTransferCoefficient);
    calculator.updateTransient(dt);

    for (int layerIndex = 0; layerIndex < layers.size(); layerIndex++) {
      layerTemperatures[layerIndex] = layers.get(layerIndex).getTemperature();
    }
    return multilayerInnerWallSurfaceTemperature(calculator);
  }

  /**
   * Recover the transient inner-wall surface from the accepted endpoint film flux.
   *
   * @param calculator calculator after one accepted thermal advance
   * @return inner-wall surface temperature in K, or NaN without radial layers
   */
  private static double multilayerInnerWallSurfaceTemperature(MultilayerThermalCalculator calculator) {
    List<RadialThermalLayer> layers = calculator.getLayers();
    if (layers.isEmpty()) {
      return Double.NaN;
    }
    double filmConductance = calculator.getInnerHTC() * 2.0 * Math.PI * layers.get(0).getInnerRadius();
    return filmConductance > 0.0
        ? calculator.getFluidTemperature() - calculator.getLastFluidHeatTransferPerLength() / filmConductance
        : layers.get(0).getTemperature();
  }

  /**
   * Restore one cell's radial state, advance its fluid and layers together, and retain that cell's endpoint.
   *
   * @param calculator shared radial configuration
   * @param layerTemperatures cell-owned radial temperatures in K
   * @param fluidTemperature cell fluid temperature in K
   * @param ambientTemperature cell ambient temperature in K
   * @param innerHeatTransferCoefficient fluid-side heat transfer in W/(m2 K)
   * @param fluidCapacity fluid heat capacity per unit length in J/(m K)
   * @param fluidSource explicit non-wall heat source per unit length in W/m
   * @param dt positive finite thermal step in s
   * @return updated fluid temperature in K
   * @throws IllegalArgumentException if the cell profile dimensions or thermal configuration are invalid
   * @throws IllegalStateException if no positive finite thermal endpoint can be obtained
   */
  static double advanceCoupledMultilayerCellThermalState(MultilayerThermalCalculator calculator,
      double[] layerTemperatures, double fluidTemperature, double ambientTemperature,
      double innerHeatTransferCoefficient, double fluidCapacity, double fluidSource, double dt) {
    List<RadialThermalLayer> layers = calculator.getLayers();
    if (layerTemperatures == null || layerTemperatures.length != layers.size()) {
      throw new IllegalArgumentException("Stored radial-layer profile must match the configured layer count");
    }
    for (int layer = 0; layer < layers.size(); layer++) {
      layers.get(layer).initializeTemperature(layerTemperatures[layer]);
    }
    calculator.setFluidTemperature(fluidTemperature);
    calculator.setAmbientTemperature(ambientTemperature);
    calculator.setInnerHTC(innerHeatTransferCoefficient);
    double updatedFluid = calculator.advanceCoupledTransient(fluidCapacity, fluidSource, dt);
    for (int layer = 0; layer < layers.size(); layer++) {
      layerTemperatures[layer] = layers.get(layer).getTemperature();
    }
    return updatedFluid;
  }

  /**
   * Return the persistent radial-layer temperature state for every finite-volume cell.
   *
   * <p>
   * {@link MultilayerThermalCalculator} is stateful. Each cell therefore stores its own layer temperatures and restores
   * them before advancing the shared configuration template exactly once per accepted thermal time step.
   * </p>
   *
   * @return cell-by-layer temperature array in kelvin
   */
  private double[][] getOrInitializeMultilayerLayerTemperatures() {
    int layerCount = thermalCalculator.getNumberOfLayers();
    boolean dimensionsMatch = multilayerLayerTemperatureProfiles != null
        && multilayerLayerTemperatureProfiles.length == numberOfSections;
    if (dimensionsMatch) {
      for (double[] cellTemperatures : multilayerLayerTemperatureProfiles) {
        if (cellTemperatures.length != layerCount) {
          dimensionsMatch = false;
          break;
        }
      }
    }
    if (dimensionsMatch) {
      return multilayerLayerTemperatureProfiles;
    }

    multilayerLayerTemperatureProfiles = new double[numberOfSections][layerCount];
    List<RadialThermalLayer> layers = thermalCalculator.getLayers();
    for (int cell = 0; cell < numberOfSections; cell++) {
      for (int layerIndex = 0; layerIndex < layerCount; layerIndex++) {
        double initialTemperature = layers.get(layerIndex).getTemperature();
        multilayerLayerTemperatureProfiles[cell][layerIndex] = Double.isFinite(initialTemperature) ? initialTemperature
            : sections[cell].getTemperature();
      }
    }
    return multilayerLayerTemperatureProfiles;
  }

  /**
   * Initialize every radial layer from a configured cell-wise wall temperature.
   *
   * <p>
   * A one-temperature wall profile has no radial gradient information. For the multilayer model its exact contract is
   * therefore a uniform radial temperature in every layer of each cell. The layers evolve independently after the first
   * transient interval.
   * </p>
   *
   * @param cellTemperatures one temperature in kelvin per physical cell
   */
  private void initializeMultilayerLayerTemperaturesFromWallProfile(double[] cellTemperatures) {
    if (!useMultilayerThermalModel || thermalCalculator == null) {
      return;
    }
    int layerCount = thermalCalculator.getNumberOfLayers();
    multilayerLayerTemperatureProfiles = new double[numberOfSections][layerCount];
    for (int cell = 0; cell < numberOfSections; cell++) {
      for (int layer = 0; layer < layerCount; layer++) {
        multilayerLayerTemperatureProfiles[cell][layer] = cellTemperatures[cell];
      }
    }
  }

  /**
   * Return a defensive snapshot of the per-cell radial-layer temperature inventory.
   *
   * @return cell-by-layer temperatures in kelvin, or null before multilayer state is initialized
   */
  double[][] getMultilayerLayerTemperatureProfileSnapshot() {
    if (multilayerLayerTemperatureProfiles == null) {
      return null;
    }
    double[][] snapshot = new double[multilayerLayerTemperatureProfiles.length][];
    for (int cell = 0; cell < multilayerLayerTemperatureProfiles.length; cell++) {
      snapshot[cell] = multilayerLayerTemperatureProfiles[cell].clone();
    }
    return snapshot;
  }

  /**
   * Calculate inner (fluid-side) heat transfer coefficient based on flow conditions.
   *
   * <p>
   * Uses the configured stagnant coefficient at zero local face throughput, Dittus-Boelter for turbulent flow, and the
   * larger of a constant Nusselt number and the stagnant coefficient for laminar flow. The stagnant coefficient is
   * independent of the overall pipe-to-ambient coefficient used by the simple thermal model.
   * </p>
   *
   * @param massFlow Mass flow rate [kg/s]
   * @param area Pipe cross-sectional area [m²]
   * @return Inner HTC in W/(m²·K)
   */
  double calculateInnerHTC(double massFlow, double area) {
    if (massFlow <= 0 || area <= 0) {
      return stagnantInnerHeatTransferCoefficient;
    }

    SystemInterface fluid = getInletStream().getFluid();
    double rho = fluid.getDensity("kg/m3");
    double mu = fluid.getViscosity("kg/msec");
    double k = 0.025; // Default thermal conductivity for gas [W/(m·K)]
    double Pr = 0.7; // Default Prandtl number for gas

    // Estimate from fluid properties if available
    double Cp = fluid.getCp("J/kgK");
    if (Cp > 0 && mu > 0 && k > 0) {
      Pr = mu * Cp / k;
    }

    double velocity = massFlow / (rho * area);
    double Re = rho * velocity * diameter / mu;

    if (Re < 2300) {
      // Laminar: Nu = 3.66, but natural convection does not stop when the fluid moves slowly
      return Math.max(3.66 * k / diameter, stagnantInnerHeatTransferCoefficient);
    } else {
      // Turbulent: Dittus-Boelter Nu = 0.023 * Re^0.8 * Pr^0.3 (cooling)
      double Nu = 0.023 * Math.pow(Re, 0.8) * Math.pow(Pr, 0.3);
      return Nu * k / diameter;
    }
  }

  /**
   * Split the configured overall U of one cell into a fluid film and a wall-to-ambient coefficient.
   *
   * <p>
   * The configured value is the overall bore-referenced U used by the steady solve. The wall node between the two paths
   * carries the thermal inertia, and the series resistance of the two paths must equal {@code 1/U} so that the
   * quasi-steady limit reproduces the steady heat loss exactly. By default the film is the flow-dependent fluid-side
   * coefficient of the cell ({@link #sectionFilmCoefficient}) and the remaining resistance is placed outside the wall,
   * which is where it physically sits for an insulated or buried line. Benchmarking against OLGA showed that the legacy
   * equal split (both paths at {@code 2U}) made the wall respond four times faster than the reference after a rate
   * change, because a weak film decouples the fluid from the wall while a strong outer path discharges the wall. The
   * equal split is kept as a fallback when the film coefficient is not at least twice the overall U, and when
   * {@link #setPhysicalWallFilmSplit(boolean)} is false.
   * </p>
   *
   * <p>
   * When the fluid is almost at rest, the whole of {@code 1/U} is placed outside the wall. The insulation does not
   * change when the flow stops, and the wall, which holds most of the heat, then loses heat with the configured U.
   * Between rest and {@link #FLOWING_VELOCITY} the change is gradual. This holds for an insulated line, where the film
   * is at least 2.5 times U. Without insulation the film is a real part of U, and the split stays as for flow.
   * </p>
   *
   * @param cell zero-based cell index
   * @param sec the cell; its phase holdups, densities and velocities give the local mass flow for the film
   * @param phaseMassFaceFluxes retained for the call sites; the film uses the cell state so that a closed domain at
   * rest does not depend on boundary face bookkeeping
   * @param outerDiameter outer wall diameter in m
   * @return {bore-referenced film coefficient, outer-perimeter-referenced wall-to-ambient coefficient} in W/(m2 K)
   */
  private double[] wallFilmSplit(int cell, TwoFluidSection sec, double[][] phaseMassFaceFluxes, double outerDiameter) {
    double hOverall = heatTransferCoefficient;
    if (heatTransferProfile != null && cell < heatTransferProfile.length) {
      hOverall = heatTransferProfile[cell];
    }
    if (soilThermalResistance > 0.0 && hOverall > 0.0) {
      hOverall = 1.0 / (1.0 / hOverall + soilThermalResistance);
    }
    double diameterRatio = diameter / outerDiameter;
    if (!(hOverall > 0.0)) {
      return new double[] {0.0, 0.0};
    }
    if (physicalWallFilmSplit) {
      double film = sectionFilmCoefficient(sec);
      if (Double.isFinite(film)) {
        double strongFilm = Math.max(film, 2.0 * hOverall);
        double atRest = 1.0 - Math.min(1.0, sectionMeanVelocity(sec) / FLOWING_VELOCITY);
        double insulated = Math.max(0.0, Math.min(1.0, 2.0 * (film / hOverall - 2.0)));
        double outer = diameterRatio / (1.0 / hOverall - (1.0 - atRest * insulated) / strongFilm);
        return new double[] {strongFilm, outer};
      }
    }
    return new double[] {2.0 * hOverall, 2.0 * hOverall * diameterRatio};
  }

  /**
   * Fluid-side film coefficient of one cell from its own state (Dittus-Boelter in turbulent flow).
   *
   * <p>
   * Uses the sum of absolute gas, oil and water mass fluxes, so opposite liquid phase momenta cannot cancel finite
   * throughput. The holdup-weighted mixture viscosity retains the effective bulk-liquid viscosity, including the
   * existing oil-water emulsion and inversion closure. Uses representative thermal conductivity (0.03 W/(m K) gas, 0.12
   * W/(m K) hydrocarbon liquid) and heat capacity (2200 and 2100 J/(kg K)). The value sets how closely the fluid
   * follows the wall node; for an insulated line it exceeds the overall U by one to two orders of magnitude, so the
   * Prandtl-number estimate has little effect on the result. It does not read the inlet stream, so a closed domain at
   * rest is independent of a disconnected feed. The configured stagnant coefficient, which stands for natural
   * convection, is the lowest value. Laminar flow alone would give a film far below it.
   * </p>
   *
   * @param sec the cell
   * @return film coefficient in W/(m2 K)
   */
  private double sectionFilmCoefficient(TwoFluidSection sec) {
    double alphaG = Math.max(0.0, Math.min(1.0, sec.getGasHoldup()));
    double alphaO = Math.max(0.0, Math.min(1.0, sec.getOilHoldup()));
    double alphaW = Math.max(0.0, Math.min(1.0, sec.getWaterHoldup()));
    double alphaL = alphaO + alphaW;
    double rhoG = alphaG > 0.0 ? sec.getGasDensity() : 0.0;
    double rhoO = alphaO > 0.0 ? sec.getOilDensity() : 0.0;
    double rhoW = alphaW > 0.0 ? sec.getWaterDensity() : 0.0;
    double rhoL = alphaL > 0.0 ? sec.getLiquidDensity() : 0.0;
    double muG = alphaG > 0.0 ? sec.getGasViscosity() : 0.0;
    double muL = alphaL > 0.0 ? sec.getLiquidViscosity() : 0.0;
    double area = sec.getArea();
    double massFlux = (alphaG > 0.0 ? alphaG * rhoG * Math.abs(sec.getGasVelocity()) : 0.0)
        + (alphaO > 0.0 ? alphaO * rhoO * Math.abs(sec.getOilVelocity()) : 0.0)
        + (alphaW > 0.0 ? alphaW * rhoW * Math.abs(sec.getWaterVelocity()) : 0.0);
    double rho = alphaG * rhoG + alphaL * rhoL;
    double mu = alphaG * muG + alphaL * muL;
    if (!(massFlux > 0.0) || !(rho > 0.0) || !(mu > 0.0) || !(area > 0.0) || !Double.isFinite(massFlux)) {
      return stagnantInnerHeatTransferCoefficient;
    }
    double conductivity = alphaG * 0.03 + alphaL * 0.12;
    double heatCapacity = alphaG * 2200.0 + alphaL * 2100.0;
    double prandtl = mu * heatCapacity / conductivity;
    double velocity = massFlux / rho;
    double reynolds = rho * velocity * diameter / mu;
    double nusselt = reynolds < 2300.0 ? 3.66 : 0.023 * Math.pow(reynolds, 0.8) * Math.pow(prandtl, 0.3);
    double film = nusselt * conductivity / diameter;
    return Double.isFinite(film) ? Math.max(film, stagnantInnerHeatTransferCoefficient)
        : stagnantInnerHeatTransferCoefficient;
  }

  /**
   * Mean velocity of the fluid in one cell, without a sign for each phase.
   *
   * @param sec the cell
   * @return sum of the volume fraction and the absolute velocity of each phase in m/s
   */
  private static double sectionMeanVelocity(TwoFluidSection sec) {
    double velocity = Math.max(0.0, sec.getGasHoldup()) * Math.abs(sec.getGasVelocity())
        + Math.max(0.0, sec.getOilHoldup()) * Math.abs(sec.getOilVelocity())
        + Math.max(0.0, sec.getWaterHoldup()) * Math.abs(sec.getWaterVelocity());
    return Double.isFinite(velocity) ? velocity : 0.0;
  }

  /**
   * Choose how the overall U is split around the wall thermal mass in the simple transient thermal model.
   *
   * <p>
   * Existing wall temperatures are retained when changing the resistance allocation. Reinitializing them would create
   * an unreported wall-energy change, including when the selected option has not changed.
   * </p>
   *
   * @param enabled true (default) for a flow-dependent fluid film with the remaining resistance outside the wall; false
   * for the legacy equal split of the two resistances
   */
  public void setPhysicalWallFilmSplit(boolean enabled) {
    physicalWallFilmSplit = enabled;
  }

  /** @return true when the transient wall model uses the flow-dependent film split */
  public boolean isPhysicalWallFilmSplit() {
    return physicalWallFilmSplit;
  }

  /**
   * Recover steady velocity from continuity without clipping the transported phase mass flux.
   *
   * @param massFlow phase mass flow rate in kg/s
   * @param holdup phase holdup
   * @param density phase density in kg/m3
   * @param area pipe cross-sectional area in m2
   * @return finite phase velocity in m/s, or zero if the state cannot carry the prescribed flow
   */
  private double calculateSteadyPhaseVelocity(double massFlow, double holdup, double density, double area) {
    // Legacy transient boundary guards must not remove mass from a steady, source-free pipe.
    // Invalid states still return zero and are rejected by the steady mass-flux diagnostic.
    return calculateFinitePhaseVelocity(massFlow, holdup, density, area, Double.POSITIVE_INFINITY);
  }

  /**
   * Convert a phase mass flow to velocity without imposing a finite phase-presence threshold.
   *
   * @param massFlow phase mass flow rate in kg/s
   * @param holdup phase holdup
   * @param density phase density in kg/m3
   * @param area pipe cross-sectional area in m2
   * @param maximumMagnitude velocity magnitude limit in m/s
   * @return finite phase velocity in m/s, or zero for an absent phase
   */
  private double calculateFinitePhaseVelocity(double massFlow, double holdup, double density, double area,
      double maximumMagnitude) {
    if (massFlow == 0.0) {
      return 0.0;
    }
    if (!(holdup > 0.0) || !(density > 0.0) || !(area > 0.0)) {
      return 0.0;
    }
    double velocity = massFlow / (holdup * density * area);
    if (!Double.isFinite(velocity)) {
      return 0.0;
    }
    return Math.max(-maximumMagnitude, Math.min(maximumMagnitude, velocity));
  }

  /**
   * Calculate local liquid holdup using the selected NeqSim closure set and terrain effects.
   *
   * <p>
   * Supports multiple model types:
   * </p>
   * <ul>
   * <li>FULL: Momentum balance for stratified, film model for annular, and a slug closure</li>
   * <li>SIMPLIFIED: Empirical correlations with an optional minimum-slip constraint</li>
   * <li>DRIFT_FLUX: Original NeqSim drift-flux model</li>
   * </ul>
   *
   * @param sec Current section
   * @param prev Previous section (upstream)
   * @param mDotGas Gas mass flow rate [kg/s]
   * @param mDotLiq Liquid mass flow rate [kg/s]
   * @param area Pipe cross-sectional area [m²]
   * @return Array with [liquidHoldup, gasHoldup]
   */
  private double[] calculateLocalHoldup(TwoFluidSection sec, TwoFluidSection prev, double mDotGas, double mDotLiq,
      double area) {
    double[] holdups = calculateClosureHoldup(sec, prev, mDotGas, mDotLiq, area);
    if (liquidHoldupMultiplier == 1.0 || !(holdups[0] > 0.0) || !(holdups[1] > 0.0)) {
      return holdups;
    }
    double scaled = Math.max(1.0e-6, Math.min(1.0 - 1.0e-6, holdups[0] * liquidHoldupMultiplier));
    return new double[] {scaled, 1.0 - scaled};
  }

  /**
   * Evaluate the selected closure set for the local liquid holdup, without calibration.
   *
   * @param sec Current section
   * @param prev Previous section (upstream)
   * @param mDotGas Gas mass flow rate [kg/s]
   * @param mDotLiq Liquid mass flow rate [kg/s]
   * @param area Pipe cross-sectional area [m²]
   * @return Array with [liquidHoldup, gasHoldup]
   */
  private double[] calculateClosureHoldup(TwoFluidSection sec, TwoFluidSection prev, double mDotGas, double mDotLiq,
      double area) {
    double rhoG = sec.getGasDensity();
    double rhoL = sec.getLiquidDensity();
    double sigma = sec.getSurfaceTension();
    double inclination = sec.getInclination(); // radians

    // Conservative phase state owns phase presence. Flow direction does not determine phase
    // presence, so closures use mass-flow magnitudes while momentum transport retains its sign.
    // Only an exactly absent phase is single phase; closure epsilons must not create inventory.
    double gasMassFlowMagnitude = Math.abs(mDotGas);
    double liquidMassFlowMagnitude = Math.abs(mDotLiq);
    if (liquidMassFlowMagnitude == 0.0) {
      return new double[] {0.0, 1.0}; // Pure gas
    }
    if (gasMassFlowMagnitude == 0.0) {
      return new double[] {1.0, 0.0}; // Pure liquid
    }

    // Superficial velocities (based on total area)
    double vsG = gasMassFlowMagnitude / (area * rhoG);
    double vsL = liquidMassFlowMagnitude / (area * rhoL);
    double vMix = vsG + vsL;

    // No-slip holdup (input liquid fraction)
    double lambdaL = vsL / vMix;

    // Determine flow regime to select appropriate correlation
    FlowRegime regime = sec.getFlowRegime();

    // Get viscosities for momentum balance calculations
    double muL = sec.getLiquidViscosity();
    double muG = sec.getGasViscosity();

    double alphaL;

    if (sharedSlugForceBalanceEnabled && SlugForceBalance.applies(sec)) {
      double equilibriumHoldup = sharedSlugForceBalance.solveHoldup(sec, vsG, vsL);
      return new double[] {equilibriumHoldup, 1.0 - equilibriumHoldup};
    }

    // Select the literature-inspired NeqSim closure set. Historical enum and helper
    // names containing OLGA are retained for source and serialization compatibility.
    if (olgaModelType == OLGAModelType.FULL) {
      // ========== FULL CLOSURE SET ==========
      // Use flow-regime-specific literature correlations.

      Map<FlowRegime, Double> regimeWeights = sec.getRegimeWeights();
      Map<FlowRegime, Double> blend = regimeWeights != null ? regimeWeights : Collections.singletonMap(regime, 1.0);
      // On a transition the section is partly each regime; blending the closures removes the
      // step change a hard switch would impose on hold-up.
      double unitShare = 0.0;
      double unitPart = 0.0;
      double otherPart = 0.0;
      // The stratified balance does not depend on the regime share, so one solve serves every share of this cell.
      boolean stratifiedSolved = false;
      double stratified = Double.NaN;
      for (Map.Entry<FlowRegime, Double> entry : blend.entrySet()) {
        double weight = entry.getValue();
        if (weight == 0.0) {
          continue;
        }
        if (entry.getKey() == FlowRegime.SLUG && slugUnitClosureEnabled) {
          SlugUnitModel.Result unit = slugUnitModel.solve(vsG, vsL, rhoG, rhoL, muG, muL, sigma, diameter, roughness,
              inclination);
          if (unit.valid || unit.stratified) {
            if (!stratifiedSolved) {
              stratified = calculateStratifiedHoldupOLGA(vsG, vsL, rhoG, rhoL, muG, muL, sigma, diameter, inclination);
              stratifiedSolved = true;
            }
            double bridging = unit.valid ? slugBridgingWeight(stratified, inclination) : 0.0;
            unitShare += weight * bridging;
            unitPart += weight * bridging * unit.unitHoldup;
            otherPart += weight * (1.0 - bridging) * stratified;
            continue;
          }
        }
        if (usesStratifiedHoldup(entry.getKey())) {
          if (!stratifiedSolved) {
            stratified = calculateStratifiedHoldupOLGA(vsG, vsL, rhoG, rhoL, muG, muL, sigma, diameter, inclination);
            stratifiedSolved = true;
          }
          otherPart += weight * stratified;
        } else {
          otherPart += weight
              * holdupForRegime(entry.getKey(), vsG, vsL, rhoG, rhoL, muG, muL, sigma, inclination, lambdaL);
        }
      }

      // Apply minimum slip constraint. The bound is a statement that the slip ratio cannot fall
      // below a given value, inverted for the hold-up it implies, so it stays a slip statement at
      // every liquid loading. It deliberately does NOT include a correlation-based term: see
      // calculateAdaptiveMinimumHoldup. A slug unit carries its own slip and is not floored.
      double effectiveMin = 0.0;
      if (enforceMinimumSlip && minimumSlipApplies(inclination)) {
        effectiveMin = Math.min(0.9, useAdaptiveMinimumOnly ? minimumSlipHoldup(vsG, vsL) : minimumLiquidHoldup);
      }
      if (unitShare == 0.0) {
        alphaL = applyTerrainAccumulation(sec, prev, otherPart);
        alphaL = Math.max(alphaL, effectiveMin);
      } else {
        otherPart = Math.max(otherPart, (1.0 - unitShare) * effectiveMin);
        alphaL = applyTerrainAccumulation(sec, prev, otherPart + unitPart);
      }

    } else if (olgaModelType == OLGAModelType.SIMPLIFIED) {
      // ========== SIMPLIFIED CLOSURE SET ==========
      // Use empirical correlations with minimum slip

      // For gas-dominant systems, use stratified momentum balance
      boolean isStratified = (regime == FlowRegime.STRATIFIED_SMOOTH || regime == FlowRegime.STRATIFIED_WAVY);
      if (lambdaL < 0.1 || isStratified || regime == FlowRegime.ANNULAR) {
        alphaL = calculateStratifiedHoldupOLGA(vsG, vsL, rhoG, rhoL, muG, muL, sigma, diameter, inclination);
      } else {
        // Higher liquid loading: use drift-flux with terrain correction
        alphaL = calculateDriftFluxHoldup(vsG, vsL, rhoG, rhoL, sigma, inclination);
      }

      // Apply terrain accumulation
      if (enableTerrainTracking) {
        alphaL = applyTerrainAccumulation(sec, prev, alphaL);
      }

      // Apply minimum slip constraint; see the parallel block above for why no correlation term
      // is included.
      if (enforceMinimumSlip && minimumSlipApplies(inclination)) {
        double effectiveMin;
        if (useAdaptiveMinimumOnly) {
          effectiveMin = minimumSlipHoldup(vsG, vsL);
        } else {
          effectiveMin = minimumLiquidHoldup;
        }
        effectiveMin = Math.min(0.9, effectiveMin);

        if (alphaL < effectiveMin) {
          alphaL = effectiveMin;
        }
      }

    } else {
      // ========== ORIGINAL DRIFT-FLUX MODEL ==========
      // For backward compatibility with original NeqSim behavior
      alphaL = calculateDriftFluxHoldup(vsG, vsL, rhoG, rhoL, sigma, inclination);
    }

    if (!Double.isFinite(alphaL)) {
      alphaL = lambdaL;
    }
    alphaL = Math.max(0.0, Math.min(1.0, alphaL));

    // Valley/peak terrain adjustments. The strength ramps with how definite the slope reversal is:
    // a hard threshold here steps the hold-up of a section as terrain drifts past it, which shows up
    // as a pressure drop for an undulation that has zero net elevation change.
    if (prev != null) {
      double inclinationChange = inclination - prev.getInclination();
      double magnitude = 0.3 * Math.min(Math.abs(inclinationChange), 0.2);
      double valleyStrength = slopeStrength(-prev.getInclination()) * slopeStrength(inclination);
      double peakStrength = slopeStrength(prev.getInclination()) * slopeStrength(-inclination);
      double factor = 1.0 + magnitude * (valleyStrength - peakStrength);

      if (factor > 1.0) {
        alphaL = Math.min(0.8, alphaL * factor); // Allow up to 80% in valleys
      } else {
        alphaL = Math.max(0.0, alphaL * factor);
      }
    }

    // Re-apply an explicitly requested fixed floor after terrain modifiers. Adaptive
    // and disabled-minimum modes deliberately have no absolute state floor.
    if (enforceMinimumSlip && !useAdaptiveMinimumOnly) {
      alphaL = Math.max(minimumLiquidHoldup, alphaL);
    }
    alphaL = Math.max(0.0, Math.min(1.0, alphaL));

    return new double[] {alphaL, 1.0 - alphaL};
  }

  /**
   * Whether the minimum-slip bound has a basis on a section of the given inclination.
   *
   * <p>
   * The bound states that the gas outruns the liquid by at least a given factor, which is a property of gas-driven
   * transport: the liquid lags because the gas is what moves it. On a downhill section gravity moves the liquid, the
   * slip ratio legitimately falls, and the bound has no basis - it simply overwrites the momentum balance with a
   * constant. Measured on a 5 km, 200 mm profile undulating by +/-30 m, it was binding on 39 of 42 downhill sections
   * while binding on none of the uphill or level ones, so on that line it was acting only where it does not apply.
   * </p>
   *
   * @param inclination section inclination, in radians
   * @return true where the bound applies
   */
  private static boolean minimumSlipApplies(double inclination) {
    return inclination >= 0.0;
  }

  /**
   * Lowest liquid holdup consistent with the minimum slip ratio.
   *
   * <p>
   * The bound states that the gas moves at least {@code minimumSlipFactor} times faster than the liquid. Writing that
   * out, {@code S = v_SG * alphaL / (v_SL * (1 - alphaL))}, and solving for the holdup gives
   * {@code alphaL >= X / (1 + X)} with {@code X = S * v_SL / v_SG}. The result is below one at every liquid loading,
   * goes to zero with the liquid supply, and goes to one as the gas supply vanishes, which is what a liquid-full line
   * at no gas flow should return.
   * </p>
   *
   * <p>
   * The form previously used, {@code alphaL >= lambdaL * S}, is the same statement only in the lean-gas limit. Its
   * exact slip ratio is {@code S * v_SG / (v_SG + v_SL * (1 - S))}, which diverges as {@code v_SL} approaches
   * {@code v_SG / (S - 1)} and exceeds unity as a holdup beyond {@code lambdaL > 1 / S}. Past that point the bound was
   * no longer a slip statement but the clamp it was truncated to: on the Tengesdal (2002) severe-slugging facility, at
   * a no-slip fraction of 0.33 and a slip factor of 2, it pinned every section of the flowline and riser at the 0.9
   * clamp, so the whole line held a constant hold-up and the momentum balance was not used at all.
   * </p>
   *
   * @param vsG superficial gas velocity, in m/s
   * @param vsL superficial liquid velocity, in m/s
   * @return the minimum liquid holdup, between zero and one
   */
  private double minimumSlipHoldup(double vsG, double vsL) {
    if (vsL <= 0.0) {
      return 0.0;
    }
    if (vsG <= 0.0) {
      return 1.0;
    }
    double ratio = minimumSlipFactor * vsL / vsG;
    return ratio / (1.0 + ratio);
  }

  /**
   * How definitely a section slopes upward, ramped over the near-horizontal band.
   *
   * <p>
   * Zero at or below horizontal, one once the slope is clearly upward. Used so a slope reversal enters and leaves the
   * valley and peak corrections continuously rather than at a threshold.
   * </p>
   *
   * @param inclination section inclination, in radians
   * @return a weight between zero and one
   */
  private static double slopeStrength(double inclination) {
    double lower = 0.02;
    double upper = 0.08;
    if (inclination <= lower) {
      return 0.0;
    }
    if (inclination >= upper) {
      return 1.0;
    }
    return (inclination - lower) / (upper - lower);
  }

  /**
   * Check whether {@link #holdupForRegime} answers a regime with the stratified balance alone.
   *
   * <p>
   * Keep this in step with the branches of {@code holdupForRegime}: annular, slug, churn and both bubble regimes have
   * their own closure there, and every other regime returns the stratified holdup.
   * </p>
   *
   * @param regime flow regime of one share of a cell
   * @return true when the regime's holdup is the stratified holdup
   */
  private static boolean usesStratifiedHoldup(FlowRegime regime) {
    return regime != FlowRegime.ANNULAR && regime != FlowRegime.SLUG && regime != FlowRegime.CHURN
        && regime != FlowRegime.DISPERSED_BUBBLE && regime != FlowRegime.BUBBLE;
  }

  /**
   * Liquid holdup from the closure belonging to a single flow regime.
   *
   * <p>
   * Split out of the holdup calculation so a section sitting on a transition can evaluate more than one closure and
   * blend the results, rather than switching between them at a point.
   * </p>
   *
   * @param regime the regime whose closure is evaluated
   * @param vsG superficial gas velocity, in m/s
   * @param vsL superficial liquid velocity, in m/s
   * @param rhoG gas density, in kg/m3
   * @param rhoL liquid density, in kg/m3
   * @param muG gas viscosity, in Pa.s
   * @param muL liquid viscosity, in Pa.s
   * @param sigma surface tension, in N/m
   * @param inclination section inclination, in radians
   * @param lambdaL no-slip liquid fraction
   * @return liquid holdup for that regime
   */
  private double holdupForRegime(FlowRegime regime, double vsG, double vsL, double rhoG, double rhoL, double muG,
      double muL, double sigma, double inclination, double lambdaL) {
    double g = 9.81;

    if (regime == FlowRegime.ANNULAR) {
      if (enableAnnularFilmModel) {
        double[] annularResult = calculateAnnularHoldupOLGA(vsG, vsL, rhoG, rhoL, muG, muL, sigma, diameter,
            inclination);
        // A film that bridges the bore is intermittent. Approach that limit continuously:
        // a point switch can cycle the water/oil split and viscosity even at fixed regime.
        double bridgingShare = Math.max(0.0, Math.min(1.0,
            (annularResult[1] - (ANNULAR_FILM_BRIDGING_HOLDUP - SLUG_BRIDGING_BAND)) / SLUG_BRIDGING_BAND));
        if (bridgingShare > 0.0) {
          double intermittent = intermittentHoldup(vsG, vsL, rhoG, rhoL, muG, muL, sigma, inclination);
          return (1.0 - bridgingShare) * annularResult[0] + bridgingShare * intermittent;
        }
        return annularResult[0];
      }

      // Annular slip model: the gas core outruns the film, so S = vG/vL is between about 1.5 and 4
      // and holdup follows alphaL = S*lambdaL / (1 + (S-1)*lambdaL).
      double vsgRef = 8.0;
      double velocityRatio = Math.max(0.5, Math.min(4.0, vsG / Math.max(vsgRef, 0.1)));
      double baseSlipRatio = 1.5;
      double maxSlipRatio = 4.0;
      double slipRatio = baseSlipRatio
          + (maxSlipRatio - baseSlipRatio) * Math.min(1.0, velocityRatio * velocityRatio / 4.0);

      double denominator = 1.0 + (slipRatio - 1.0) * lambdaL;
      double alphaL = slipRatio * lambdaL / denominator;

      // A fixed wetting film is a user-selected physical model, not a universal
      // numerical phase floor. Apply it only in explicit fixed-floor mode.
      if (usesExplicitPhysicalFilmFloor()) {
        double filmHoldup = 4.0 * minimumFilmThickness / diameter;
        alphaL = Math.max(filmHoldup, alphaL);
      }
      return alphaL;
    }

    if (regime == FlowRegime.SLUG || regime == FlowRegime.CHURN) {
      return calculateSlugHoldupOLGA(vsG, vsL, rhoG, rhoL, muG, muL, sigma, diameter, inclination);
    }

    if (regime == FlowRegime.DISPERSED_BUBBLE || regime == FlowRegime.BUBBLE) {
      double vSlip = 1.53 * Math.pow(g * sigma * (rhoL - rhoG) / (rhoL * rhoL), 0.25);
      double alphaL = vsL / (vsL + vsG + vSlip * (1.0 - lambdaL));
      return Math.max(lambdaL * 0.9, alphaL);
    }

    return calculateStratifiedHoldupOLGA(vsG, vsL, rhoG, rhoL, muG, muL, sigma, diameter, inclination);
  }

  /**
   * Calculate a correlation-based minimum that vanishes continuously with liquid input.
   *
   * <p>
   * This is the Beggs and Brill horizontal holdup correlation, fitted to 1 to 1.5 inch air-water loops at
   * near-atmospheric pressure and no-slip liquid fractions at or above about 0.01. It is no longer used as a lower
   * bound on the solved holdup. On a 73.8 km 14-inch high-pressure gas-condensate line at a no-slip fraction near 0.008
   * it was binding in every section, so the reported holdup was the correlation rather than the momentum balance: about
   * three times the mechanistic value, which carried roughly twenty per cent onto the pressure drop through the mixture
   * density. Restricting it to the regimes without a mechanistic closure is not a remedy either, because that makes the
   * bound a discontinuous function of the flow map and a section flipping between annular and slug then steps between
   * no floor and the full correlation. The remaining bound is the scale-free no-slip multiple
   * {@code lambdaL * minimumSlipFactor}.
   * </p>
   *
   * <p>
   * The method is retained because the stratified closure uses it as the trace-liquid asymptote, where the momentum
   * balance degenerates and a correlation is the only available value.
   * </p>
   *
   * <p>
   * The epsilon regularizes only the Froude-number denominator. No lower bound is applied to {@code lambdaL}, so the
   * returned holdup tends to zero as the liquid superficial velocity tends to zero.
   * </p>
   *
   * @param lambdaL no-slip liquid fraction
   * @param froudeNumber mixture Froude number
   * @param regime local flow regime
   * @return adaptive liquid-holdup lower bound
   */
  private double calculateAdaptiveMinimumHoldup(double lambdaL, double froudeNumber, FlowRegime regime) {
    if (lambdaL <= 0.0) {
      return 0.0;
    }
    double regularizedFroude = Math.max(CLOSURE_DENOMINATOR_EPSILON, froudeNumber);
    double adaptiveMin;
    if (regime == FlowRegime.STRATIFIED_SMOOTH || regime == FlowRegime.STRATIFIED_WAVY) {
      adaptiveMin = 0.98 * Math.pow(lambdaL, 0.4846) / Math.pow(regularizedFroude, 0.0868);
    } else if (regime == FlowRegime.ANNULAR) {
      adaptiveMin = 1.065 * Math.pow(lambdaL, 0.5824) / Math.pow(regularizedFroude, 0.0609);
      if (usesExplicitPhysicalFilmFloor()) {
        adaptiveMin = Math.max(4.0 * minimumFilmThickness / diameter, adaptiveMin);
      }
    } else if (regime == FlowRegime.SLUG || regime == FlowRegime.CHURN) {
      adaptiveMin = 0.845 * Math.pow(lambdaL, 0.5351) / Math.pow(regularizedFroude, 0.0173);
    } else {
      adaptiveMin = 1.065 * Math.pow(lambdaL, 0.5824) / Math.pow(regularizedFroude, 0.0609);
    }
    return Math.max(0.0, Math.min(1.0, adaptiveMin));
  }

  /** @return true when the user explicitly selected a non-adaptive physical film floor. */
  private boolean usesExplicitPhysicalFilmFloor() {
    return enforceMinimumSlip && !useAdaptiveMinimumOnly && minimumLiquidHoldup > 0.0 && minimumFilmThickness > 0.0;
  }

  /**
   * Calculate holdup using original drift-flux model.
   *
   * <p>
   * Uses the drift-flux model: v_G = C_0 * v_m + v_gj where:
   * </p>
   * <ul>
   * <li>C_0 = distribution coefficient (~1.0-1.2 for pipe flow)</li>
   * <li>v_gj = drift velocity (gas rises relative to mixture)</li>
   * </ul>
   *
   * @param vsG Gas superficial velocity [m/s]
   * @param vsL Liquid superficial velocity [m/s]
   * @param rhoG Gas density [kg/m³]
   * @param rhoL Liquid density [kg/m³]
   * @param sigma Surface tension [N/m]
   * @param inclination Pipe inclination [radians]
   * @return Liquid holdup [-]
   */
  private double calculateDriftFluxHoldup(double vsG, double vsL, double rhoG, double rhoL, double sigma,
      double inclination) {

    double g = 9.81;
    double vMix = vsG + vsL;
    double lambdaL = vsL / vMix;
    double dRho = rhoL - rhoG;

    // Distribution coefficient
    double C0 = 1.2;

    // Terminal rise velocity (Harmathy, 1960)
    double vGj0 = 1.53 * Math.pow(g * sigma * dRho / (rhoL * rhoL), 0.25);

    // Inclination correction factor
    double sinTheta = Math.sin(inclination);
    double cosTheta = Math.cos(inclination);

    double fTheta;
    if (inclination >= 0) {
      fTheta = cosTheta + 1.2 * sinTheta;
    } else {
      fTheta = cosTheta + 0.3 * Math.abs(sinTheta);
    }
    fTheta = Math.max(0.1, fTheta);

    double vGj = vGj0 * fTheta;

    // Pipe diameter effect
    double Eo = g * dRho * diameter * diameter / sigma;
    if (Eo > 40) {
      double inclinationFactor = Math.max(0.2, Math.abs(sinTheta) + 0.2);
      vGj = 0.35 * Math.sqrt(g * diameter * dRho / rhoL) * fTheta * inclinationFactor;
    }

    // Froude number effect
    double Fr = vMix * vMix / (g * diameter);
    if (Fr > 1.0) {
      double frFactor = 1.0 / (1.0 + 0.1 * (Fr - 1.0));
      vGj = vGj * frFactor;
    }

    // Gas velocity from drift-flux
    double vG = C0 * vMix + vGj;

    // Liquid holdup from mass balance
    double alphaG = Math.max(0.0, Math.min(1.0, vsG / vG));
    double driftFluxHoldup = 1.0 - alphaG;

    // C0 and vGj describe interaction with a continuous second phase and otherwise
    // leave a finite liquid holdup as lambdaL -> 0. Smoothly withdraw that slip
    // correction in the model's trace-liquid range. This regularizes the closure only;
    // it does not truncate or seed the conservative phase mass.
    double twoPhaseWeight = lambdaL / (lambdaL + DRIFT_FLUX_DEGENERACY_TRANSITION);
    double liquidHoldup = lambdaL + twoPhaseWeight * (driftFluxHoldup - lambdaL);
    return Math.max(0.0, Math.min(1.0, liquidHoldup));
  }

  /**
   * Calculate stratified-flow liquid holdup using a common-pressure-gradient momentum balance.
   *
   * <p>
   * The liquid level is determined by a momentum balance between the phases. At equilibrium, the pressure gradient is
   * equal in both phases. Exact single-phase endpoints are handled before this two-phase closure is evaluated.
   * </p>
   *
   * <p>
   * The momentum balance accounts for:
   * </p>
   * <ul>
   * <li>Wall friction in each phase (τ_wG, τ_wL)</li>
   * <li>Interfacial friction between phases (τ_i)</li>
   * <li>Gravity component for inclined pipes</li>
   * </ul>
   *
   * <p>
   * Uses exact circular segment geometry for wetted perimeters and areas, which is critical for accurate holdup
   * prediction at low liquid fractions (lean gas systems).
   * </p>
   *
   * <p>
   * Reference: Bendiksen et al. (1991) "The Dynamic Two-Fluid Model OLGA: Theory and Application" SPE Production
   * Engineering, May 1991, pp. 171-180
   * </p>
   *
   * @param vsG Gas superficial velocity [m/s]
   * @param vsL Liquid superficial velocity [m/s]
   * @param rhoG Gas density [kg/m³]
   * @param rhoL Liquid density [kg/m³]
   * @param muG Gas dynamic viscosity [Pa·s]
   * @param muL Liquid dynamic viscosity [Pa·s]
   * @param sigma Surface tension [N/m]
   * @param D Pipe diameter [m]
   * @param theta Pipe inclination [radians]
   * @return Equilibrium liquid holdup [-]
   */
  private double calculateStratifiedHoldupOLGA(double vsG, double vsL, double rhoG, double rhoL, double muG, double muL,
      double sigma, double D, double theta) {
    double vMix = vsG + vsL;
    double lambdaL = vsL / vMix;
    if (lambdaL <= 0.0) {
      return 0.0;
    }
    if (lambdaL >= 1.0) {
      return 1.0;
    }

    double froudeNumber = vMix * vMix / (9.81 * D);
    double asymptoticHoldup = calculateAdaptiveMinimumHoldup(lambdaL, froudeNumber, FlowRegime.STRATIFIED_SMOOTH);
    if (lambdaL <= STRATIFIED_TRACE_LIQUID_TRANSITION) {
      return asymptoticHoldup;
    }

    double lowerBound = Math.max(CLOSURE_SOLVER_HOLDUP_EPSILON, lambdaL * 1.0e-4);
    double upperBound = 1.0 - CLOSURE_SOLVER_HOLDUP_EPSILON;

    // Bisection rather than a damped Newton step with an absolute residual tolerance: the residual is
    // a pressure gradient, so any fixed threshold on it means something different on every line.
    double residualLow = calculateStratifiedMomentumResidual(lowerBound, vsG, vsL, rhoG, rhoL, muG, muL, D, theta);
    double residualHigh = calculateStratifiedMomentumResidual(upperBound, vsG, vsL, rhoG, rhoL, muG, muL, D, theta);

    if (!Double.isFinite(residualLow) || !Double.isFinite(residualHigh) || residualLow * residualHigh > 0.0) {
      return Math.max(0.0, Math.min(1.0, Math.max(lambdaL, asymptoticHoldup)));
    }

    double low = lowerBound;
    double high = upperBound;
    // Upward flow at low liquid loading can have three roots; only the thinnest film is structurally stable
    // (Barnea and Taitel 1992), so bracket the first sign change scanning up from the thin end.
    double ratio = Math.pow(upperBound / lowerBound, 1.0 / STRATIFIED_ROOT_SCAN_POINTS);
    double previous = lowerBound;
    for (int point = 1; point < STRATIFIED_ROOT_SCAN_POINTS; point++) {
      double trial = previous * ratio;
      double value = calculateStratifiedMomentumResidual(trial, vsG, vsL, rhoG, rhoL, muG, muL, D, theta);
      if (Double.isFinite(value) && residualLow * value <= 0.0) {
        high = trial;
        break;
      }
      if (Double.isFinite(value)) {
        low = trial;
        residualLow = value;
      }
      previous = trial;
    }
    for (int iter = 0; iter < 80; iter++) {
      double mid = 0.5 * (low + high);
      double residualMid = calculateStratifiedMomentumResidual(mid, vsG, vsL, rhoG, rhoL, muG, muL, D, theta);
      if (!Double.isFinite(residualMid)) {
        break;
      }

      if (residualLow * residualMid <= 0.0) {
        high = mid;
        residualHigh = residualMid;
      } else {
        low = mid;
        residualLow = residualMid;
      }

      if (high - low < 1.0e-12) {
        break;
      }
    }

    return Math.max(0.0, Math.min(1.0, 0.5 * (low + high)));
  }

  /** Calculate the common-pressure-gradient residual for a stratified section. */
  private double calculateStratifiedMomentumResidual(double alphaL, double vsG, double vsL, double rhoG, double rhoL,
      double muG, double muL, double D, double theta) {
    double area = Math.PI * D * D / 4.0;
    double alphaG = 1.0 - alphaL;
    double liquidArea = alphaL * area;
    double gasArea = alphaG * area;
    double areaEpsilon = CLOSURE_DENOMINATOR_EPSILON * area;
    double regularizedLiquidArea = Math.max(areaEpsilon, liquidArea);
    double regularizedGasArea = Math.max(areaEpsilon, gasArea);
    double beta = calculateStratifiedCentralAngle(alphaL);

    double liquidPerimeter = D * beta / 2.0;
    double gasPerimeter = D * (Math.PI - beta / 2.0);
    double interfaceWidth = D * Math.sin(beta / 2.0);
    // Taitel and Dukler hydraulic diameters: the interface is a shear surface for the gas but not a
    // wall for the liquid, so it enters the gas perimeter only.
    double liquidHydraulicDiameter = 4.0 * liquidArea / Math.max(CLOSURE_DENOMINATOR_EPSILON, liquidPerimeter);
    double gasHydraulicDiameter = 4.0 * gasArea / Math.max(CLOSURE_DENOMINATOR_EPSILON, gasPerimeter + interfaceWidth);

    double liquidVelocity = vsL / Math.max(CLOSURE_DENOMINATOR_EPSILON, alphaL);
    double gasVelocity = vsG / Math.max(CLOSURE_DENOMINATOR_EPSILON, alphaG);
    double liquidReynolds = rhoL * Math.abs(liquidVelocity) * liquidHydraulicDiameter
        / Math.max(CLOSURE_DENOMINATOR_EPSILON, muL);
    double gasReynolds = rhoG * Math.abs(gasVelocity) * gasHydraulicDiameter
        / Math.max(CLOSURE_DENOMINATOR_EPSILON, muG);
    double liquidFriction = liquidReynolds < 2000.0 ? 16.0 / Math.max(CLOSURE_DENOMINATOR_EPSILON, liquidReynolds)
        : 0.046 / Math.pow(liquidReynolds, 0.2);
    double gasFriction = gasReynolds < 2000.0 ? 16.0 / Math.max(CLOSURE_DENOMINATOR_EPSILON, gasReynolds)
        : 0.046 / Math.pow(gasReynolds, 0.2);
    double interfacialFriction = gasFriction
        * InterfacialFriction.stratifiedWaveEnhancement(vsG, rhoG, 0.5 * (1.0 - Math.cos(beta / 2.0)));

    double liquidWallShear = liquidFriction * rhoL * liquidVelocity * Math.abs(liquidVelocity) / 2.0;
    double gasWallShear = gasFriction * rhoG * gasVelocity * Math.abs(gasVelocity) / 2.0;
    double relativeVelocity = gasVelocity - liquidVelocity;
    double interfacialShear = interfacialFriction * rhoG * relativeVelocity * Math.abs(relativeVelocity) / 2.0;

    double sinTheta = Math.sin(theta);
    double gasPressureGradient = gasWallShear * gasPerimeter / regularizedGasArea
        + interfacialShear * interfaceWidth / regularizedGasArea + rhoG * 9.81 * sinTheta;
    double liquidPressureGradient = liquidWallShear * liquidPerimeter / regularizedLiquidArea
        - interfacialShear * interfaceWidth / regularizedLiquidArea + rhoL * 9.81 * sinTheta;
    return gasPressureGradient - liquidPressureGradient;
  }

  /** Solve {@code beta - sin(beta) = 2*pi*alphaL} without a finite geometry floor. */
  private double calculateStratifiedCentralAngle(double alphaL) {
    if (alphaL <= 0.0) {
      return 0.0;
    }
    if (alphaL >= 1.0) {
      return 2.0 * Math.PI;
    }
    if (alphaL > 0.5) {
      return 2.0 * Math.PI - calculateStratifiedCentralAngle(1.0 - alphaL);
    }

    double target = 2.0 * Math.PI * alphaL;
    double beta = Math.cbrt(6.0 * target);
    for (int iter = 0; iter < 20; iter++) {
      double residual;
      double derivative;
      if (beta < 1.0e-3) {
        double beta2 = beta * beta;
        double beta3 = beta2 * beta;
        residual = beta3 / 6.0 - beta3 * beta2 / 120.0 + beta3 * beta2 * beta2 / 5040.0 - target;
        derivative = beta2 / 2.0 - beta2 * beta2 / 24.0 + beta2 * beta2 * beta2 / 720.0;
      } else {
        residual = beta - Math.sin(beta) - target;
        derivative = 1.0 - Math.cos(beta);
      }
      if (Math.abs(residual) <= Math.max(CLOSURE_DENOMINATOR_EPSILON, target * 1.0e-12)) {
        break;
      }
      beta -= residual / Math.max(CLOSURE_DENOMINATOR_EPSILON, derivative);
      beta = Math.max(CLOSURE_SOLVER_HOLDUP_EPSILON, Math.min(Math.PI, beta));
    }
    return beta;
  }

  /**
   * Calculate liquid holdup for annular flow using a literature-inspired film model.
   *
   * <p>
   * In annular flow, liquid exists as a thin film on the pipe wall and as entrained droplets in the gas core. This
   * closure uses:
   * </p>
   * <ul>
   * <li>Film flow momentum balance</li>
   * <li>Entrainment/deposition equilibrium</li>
   * <li>An optional, explicitly selected minimum film thickness constraint</li>
   * </ul>
   *
   * <p>
   * Reference: Bendiksen et al. (1991) and Ishii-Mishima entrainment correlations. This implementation does not claim
   * numerical equivalence with a commercial simulator.
   * </p>
   *
   * @param vsG Gas superficial velocity [m/s]
   * @param vsL Liquid superficial velocity [m/s]
   * @param rhoG Gas density [kg/m³]
   * @param rhoL Liquid density [kg/m³]
   * @param muG Gas dynamic viscosity [Pa·s]
   * @param muL Liquid dynamic viscosity [Pa·s]
   * @param sigma Surface tension [N/m]
   * @param D Pipe diameter [m]
   * @param theta Pipe inclination [radians]
   * @return Array with [total liquid holdup, film holdup, entrained fraction]
   */
  private double[] calculateAnnularHoldupOLGA(double vsG, double vsL, double rhoG, double rhoL, double muG, double muL,
      double sigma, double D, double theta) {

    double A = Math.PI * D * D / 4.0;
    double lambdaL = vsL / Math.max(CLOSURE_DENOMINATOR_EPSILON, vsG + vsL);
    boolean applyPhysicalFilmFloor = usesExplicitPhysicalFilmFloor();

    // Calculate entrainment fraction using Ishii-Mishima correlation
    // E = tanh(7.25e-7 * We^1.25 * Re_L^0.25)
    // where We = ρ_G * v_SG² * D / σ (gas Weber number)
    // and Re_L = ρ_L * v_SL * D / μ_L (liquid Reynolds number)

    // Entrainment fraction from the selected NeqSim closure set
    double entrainment = entrainedLiquidFraction(vsG, vsL, rhoG, rhoL, muL, sigma, D);

    // Film superficial velocity (liquid not entrained)
    double vsLF = vsL * (1.0 - entrainment);

    // A minimum physical film is optional and user-selected. In adaptive mode the
    // film thickness is initialized from available liquid and may vanish continuously.
    double minFilmArea = applyPhysicalFilmFloor ? Math.PI * D * minimumFilmThickness : 0.0;
    double minFilmHoldup = minFilmArea / A;

    // Calculate film holdup from momentum balance
    // For thin film: τ_i = τ_wL where interfacial shear balances wall friction
    // This gives: δ/D = (f_L * ρ_L * v_LF²) / (f_i * ρ_G * v_G² * 4)

    double vG = vsG / 0.95; // Approximate gas core velocity
    double ReG = rhoG * vG * D / muG;
    double fG = (ReG < 2000) ? 16.0 / Math.max(ReG, 1.0) : 0.046 / Math.pow(ReG, 0.2);

    // Interfacial friction factor for annular flow (Wallis correlation)
    // f_i = f_G * (1 + 300 * δ/D)
    double minimumDeltaOverD = applyPhysicalFilmFloor ? minimumFilmThickness / D : 0.0;
    double deltaOverD = Math.max(CLOSURE_SOLVER_HOLDUP_EPSILON, Math.max(minimumDeltaOverD, lambdaL / 4.0));

    // Iterative solution for film thickness
    for (int iter = 0; iter < 10; iter++) {
      double filmHoldup = 4.0 * deltaOverD * (1.0 - deltaOverD);
      double regularizedFilmHoldup = Math.max(CLOSURE_DENOMINATOR_EPSILON, filmHoldup);
      double vLF = vsLF / regularizedFilmHoldup;
      double ReLF = rhoL * Math.abs(vLF) * (2.0 * deltaOverD * D) / muL;
      double fLF = (ReLF < 2000) ? 16.0 / Math.max(ReLF, 1.0) : 0.046 / Math.pow(ReLF, 0.2);

      // Interfacial friction with roughness correction
      double fi = fG * (1.0 + 300.0 * deltaOverD);

      // Film momentum balance along the pipe axis. For a thin film the wetted and interfacial
      // perimeters are both close to pi*D and the film area is close to pi*D*delta, so the balance
      // reduces to tau_i = tau_wL + rhoL * g * sin(theta) * delta. Gravity thickens the film on an
      // uphill section and thins it on a downhill one, which is how terrain enters an annular
      // closure; omitting it left the annular regime with no inclination dependence at all and the
      // terrain response had to be supplied by an empirical multiplier applied afterwards.
      double filmThickness = deltaOverD * D;
      double gravityShear = rhoL * 9.81 * Math.sin(theta) * filmThickness;
      double drivingShear = fLF * rhoL * vLF * vLF / 2.0 + gravityShear;
      double tauRatio = 2.0 * Math.max(0.0, drivingShear) / (fi * rhoG * vG * vG + 1e-10);

      // Update film thickness estimate
      double newDeltaOverD = deltaOverD * Math.sqrt(tauRatio);
      newDeltaOverD = Math.max(minimumDeltaOverD, Math.min(0.2, newDeltaOverD));

      if (Math.abs(newDeltaOverD - deltaOverD) < 1e-6) {
        break;
      }
      deltaOverD = 0.5 * deltaOverD + 0.5 * newDeltaOverD;
    }

    // Final film holdup
    double filmHoldup = 4.0 * deltaOverD * (1.0 - deltaOverD);
    if (applyPhysicalFilmFloor) {
      filmHoldup = Math.max(minFilmHoldup, filmHoldup);
    }

    // Entrained droplet holdup (homogeneous with gas core)
    // v_droplet ≈ v_gas (droplets carried by gas)
    double vsLE = vsL * entrainment;
    double dropletHoldup = vsLE / Math.max(CLOSURE_DENOMINATOR_EPSILON, vsG + vsLE);

    // Total liquid holdup
    double totalHoldup = filmHoldup + dropletHoldup * (1.0 - filmHoldup);

    // Apply slip ratio model for annular flow
    // In annular flow, gas flows faster than liquid film (slip ratio S = vG/vL > 1)
    // Holdup formula: αL = S*λL / (1 + (S-1)*λL)
    // Typical slip ratios for annular flow: S = 1.5 to 4.0
    double vsgRef = 8.0;
    double velocityRatio = Math.min(4.0, vsG / Math.max(vsgRef, 0.1));

    // Slip ratio increases with gas velocity
    double baseSlipRatio = 1.5;
    double maxSlipRatio = 4.0;
    double slipRatio = baseSlipRatio
        + (maxSlipRatio - baseSlipRatio) * Math.min(1.0, velocityRatio * velocityRatio / 4.0);

    // Recover the in-situ holdup from vG/vL = S and the superficial phase velocities.
    double denominator = 1.0 + (slipRatio - 1.0) * lambdaL;
    double slipBasedHoldup = slipRatio * lambdaL / denominator;

    // Use physics-based calculation, with slip model as minimum
    // The film model can under-predict when gas velocity is high
    totalHoldup = Math.max(totalHoldup, slipBasedHoldup);
    if (applyPhysicalFilmFloor) {
      totalHoldup = Math.max(4.0 * minimumFilmThickness / D, totalHoldup);
    }
    totalHoldup = Math.max(0.0, Math.min(0.9, totalHoldup));

    // Store entrainment for diagnostic purposes
    this.annularEntrainmentFraction = entrainment;

    return new double[] {totalHoldup, filmHoldup, entrainment};
  }

  /**
   * Calculate liquid holdup for slug flow using a literature-inspired unit-cell model.
   *
   * <p>
   * Slug flow is represented as a sequence of liquid slugs separated by Taylor bubbles. The average holdup is
   * determined by the slug body holdup, the film holdup under the Taylor bubble, and the slug length ratio.
   * </p>
   *
   * <p>
   * The film under the Taylor bubble is solved with the same wall-film balance the annular closure uses,
   * {@code tau_i = tau_wL + rhoL*g*sin(theta)*delta}, rather than being taken as a constant multiple of the no-slip
   * fraction. That balance is where terrain physically enters a slug unit: gravity thickens the film on an uphill
   * section and thins it on a downhill one. Without it the closure had no usable inclination response at all, and what
   * response remained pointed the wrong way, because the drift velocity grows with upward inclination and enters the
   * DENOMINATOR of the slug length ratio. Measured on a 5 km, 200 mm profile undulating by +/-30 m, uphill sections
   * returned 0.0328 against 0.0493 downhill, the opposite of the accumulation a pipeline shows.
   * </p>
   *
   * <p>
   * The balance is not always solvable at the position it is asked about. In a riser the film weight exceeds the gas
   * shear by more than two orders of magnitude and the iteration stops at its thickness clamp, returning a film hold-up
   * of 0.64 that is the clamp rather than a Taylor bubble. Taken alone that pinned the average hold-up of a riser slug
   * unit at the 0.9 clamp of this method, so the riser of the Tengesdal (2002) benchmark held a constant 0.9 and could
   * not drain. The film is therefore also bounded by
   * {@link #taylorBubbleFilmHoldup(double, double, double, double, double)}, which states liquid conservation across
   * the slug unit for a gravity-drained film and does have a root at any inclination; the smaller of the two is used.
   * </p>
   *
   * <p>
   * The unit cell is kept rather than replaced by the drift-flux form {@code alpha_G = v_sG / (C0*v_m + v_d)}. Drift
   * flux also corrects the direction, but with {@code C0 > 1} and a finite drift velocity the gas fraction stays below
   * one even at zero liquid input, so it invents inventory and fails the trace-liquid degeneracy pinned by
   * {@code TwoFluidPipePhaseDegeneracyTest}. Weighting the drift by {@code (1 - alpha_G)^n} in the Zuber-Findlay manner
   * restores the degeneracy but suppresses the drift by more than an order of magnitude at the liquid fractions of
   * interest, removing the response again. The slug length ratio of the unit cell vanishes with the liquid supply, and
   * the annular film balance vanishes with it too, so the unit cell degenerates correctly while carrying the gravity
   * term.
   * </p>
   *
   * @param vsG Gas superficial velocity [m/s]
   * @param vsL Liquid superficial velocity [m/s]
   * @param rhoG Gas density [kg/m³]
   * @param rhoL Liquid density [kg/m³]
   * @param muG Gas dynamic viscosity [Pa·s]
   * @param muL Liquid dynamic viscosity [Pa·s]
   * @param sigma Surface tension [N/m]
   * @param D Pipe diameter [m]
   * @param theta Pipe inclination [radians]
   * @return Slug flow average liquid holdup [-]
   */
  private double calculateSlugHoldupOLGA(double vsG, double vsL, double rhoG, double rhoL, double muG, double muL,
      double sigma, double D, double theta) {

    double g = 9.81;
    double vMix = vsG + vsL;

    // Slug body holdup using Gregory correlation
    // H_LS = 1 / (1 + (v_m / 8.66)^1.39)
    double slugBodyHoldup = 1.0 / (1.0 + Math.pow(vMix / 8.66, 1.39));
    slugBodyHoldup = Math.max(0.5, Math.min(0.98, slugBodyHoldup));

    double dRho = rhoL - rhoG;
    double C0 = 1.2; // Distribution coefficient

    // Bendiksen (1984) drift velocity: one expression over the whole inclination range, the
    // horizontal and vertical coefficients projected onto the pipe axis, so a negative inclination
    // reduces the drift through sin(theta) instead of through a separate down-flow branch.
    double driftScale = Math.sqrt(g * D * Math.max(0.0, dRho) / Math.max(CLOSURE_DENOMINATOR_EPSILON, rhoL));
    double vD = driftScale
        * (SLUG_DRIFT_HORIZONTAL_COEFFICIENT * Math.cos(theta) + SLUG_DRIFT_VERTICAL_COEFFICIENT * Math.sin(theta));

    // Taylor bubble velocity
    double vTB = C0 * vMix + vD;

    double lambdaL = vsL / vMix;
    // Wall film under the Taylor bubble. Two independent statements bound it: the annular wall-film
    // momentum balance, and liquid conservation across the slug unit with a gravity-drained film.
    // The momentum balance is written for a film carried upward by the gas core, so on a steep
    // section, where the film weight exceeds the gas shear, it has no root and stops at its
    // thickness clamp. Liquid conservation still has one, so the film is taken as the smaller of the
    // two: a film cannot be thicker than the shear that supports it allows, nor thicker than the
    // liquid the unit cell can supply against its own drainage.
    double annularFilm = calculateAnnularHoldupOLGA(vsG, vsL, rhoG, rhoL, muG, muL, sigma, D, theta)[1];
    double conservedFilm = taylorBubbleFilmHoldup(vMix, vTB, slugBodyHoldup, D, theta);
    double filmHoldup = Math.max(0.1 * lambdaL, Math.min(annularFilm, conservedFilm));
    // The film cannot be as liquid-rich as the slug body it separates; the margin keeps the slug
    // length ratio below its own denominator.
    filmHoldup = Math.min(filmHoldup, SLUG_FILM_HOLDUP_FRACTION_OF_BODY * slugBodyHoldup);

    // Slug unit composition using mass balance
    // Slug length ratio (Ls/Lu) from Dukler-Hubbard
    double slugLengthRatio = vsL / (vTB * (slugBodyHoldup - filmHoldup) + 1e-10);
    slugLengthRatio = Math.max(0.0, Math.min(0.9, slugLengthRatio));

    // Average holdup = Ls/Lu * H_LS + (1 - Ls/Lu) * H_film
    double avgHoldup = slugLengthRatio * slugBodyHoldup + (1.0 - slugLengthRatio) * filmHoldup;

    return Math.max(0.0, Math.min(0.9, avgHoldup));
  }

  /**
   * Liquid hold-up of the film around a Taylor bubble, from liquid conservation across the slug unit.
   *
   * <p>
   * In a frame moving with the bubble nose the liquid entering the film from the slug ahead must equal the liquid the
   * film carries, {@code H_film (v_TB - v_film) = H_LS (v_TB - v_m)}, and the film drains under its own weight at the
   * Brotz velocity {@code v_film = -9.916 sqrt(g D |sin(theta)| (1 - sqrt(1 - H_film)))}. This is the closure of Taitel
   * and Barnea (1990); it is the statement the annular wall-film balance cannot make, because that balance assumes the
   * film is dragged along with the gas and therefore has no solution once the film weight exceeds the gas shear.
   * </p>
   *
   * <p>
   * The left-hand side increases monotonically with the film hold-up while the right-hand side is fixed, so the root is
   * unique and is found by bisection. On a level section the drainage term vanishes and the closure reduces to the
   * classical no-drainage unit cell {@code H_film = H_LS (1 - v_m / v_TB)}. A Taylor bubble that does not overtake the
   * mixture carries no film.
   * </p>
   *
   * @param vMix mixture velocity in m/s
   * @param vTB Taylor bubble translational velocity in m/s
   * @param slugBodyHoldup liquid hold-up of the slug body, dimensionless and in (0, 1]
   * @param diameterM pipe inside diameter in m
   * @param theta pipe inclination in radians
   * @return film liquid hold-up, dimensionless and in [0, slugBodyHoldup]
   */
  private double taylorBubbleFilmHoldup(double vMix, double vTB, double slugBodyHoldup, double diameterM,
      double theta) {
    double required = slugBodyHoldup * (vTB - vMix);
    if (required <= 0.0) {
      return 0.0;
    }
    double drainageScale = SLUG_FALLING_FILM_COEFFICIENT * Math.sqrt(9.81 * diameterM * Math.abs(Math.sin(theta)));
    double low = 0.0;
    double high = slugBodyHoldup;
    for (int iteration = 0; iteration < SLUG_FILM_SOLVER_ITERATIONS; iteration++) {
      double middle = 0.5 * (low + high);
      double drainage = drainageScale * Math.sqrt(Math.max(0.0, 1.0 - Math.sqrt(Math.max(0.0, 1.0 - middle))));
      if (middle * (vTB + drainage) < required) {
        low = middle;
      } else {
        high = middle;
      }
    }
    return 0.5 * (low + high);
  }

  /**
   * Calculate terrain-induced liquid accumulation with empirical NeqSim modifiers.
   *
   * <p>
   * This implements empirical NeqSim terrain holdup modifiers which account for:
   * </p>
   * <ul>
   * <li><b>Low Point Accumulation:</b> Liquid pools in valleys due to gravity. The volume of accumulated liquid depends
   * on the depth of the valley and gas carrying capacity.</li>
   * <li><b>Uphill Liquid Fallback:</b> When gas velocity is below critical velocity, liquid falls back. The critical
   * velocity is based on Taitel-Dukler flooding criterion.</li>
   * <li><b>Downhill Drainage:</b> Liquid accelerates on downhill sections, reducing holdup.</li>
   * <li><b>Riser Base Accumulation:</b> Special treatment for transition from horizontal/downhill to steep uphill
   * (severe slugging potential).</li>
   * <li><b>Terrain-Induced Slugging:</b> When low-point holdup exceeds critical value, slugs form and surge out.</li>
   * </ul>
   *
   * <p>
   * Reference: Bendiksen et al. (1991) "The Dynamic Two-Fluid Model OLGA: Theory and Application" SPE Production
   * Engineering, May 1991, pp. 171-180
   * </p>
   *
   * @param sec Current pipe section
   * @param prev Previous pipe section
   * @param baseHoldup Base holdup from flow regime correlation
   * @return Enhanced holdup accounting for terrain effects
   */
  private double applyTerrainAccumulation(TwoFluidSection sec, TwoFluidSection prev, double baseHoldup) {

    if (!enableTerrainTracking) {
      return baseHoldup;
    }

    double g = 9.81;
    double inclination = sec.getInclination();
    double prevInclination = (prev != null) ? prev.getInclination() : inclination;

    // Get flow properties
    double vsG = sec.getSuperficialGasVelocity();
    double vsL = sec.getSuperficialLiquidVelocity();
    double rhoG = sec.getGasDensity();
    double rhoL = sec.getLiquidDensity();
    double dRho = rhoL - rhoG;
    double sigma = sec.getSurfaceTension();

    // Classify terrain features
    boolean isLowPoint = prevInclination < -0.01 && inclination > 0.01;
    boolean isHighPoint = prevInclination > 0.01 && inclination < -0.01;
    boolean isUphill = inclination > 0.02; // > ~1 degree uphill
    boolean isDownhill = inclination < -0.02; // > ~1 degree downhill
    boolean isSteepUphill = inclination > Math.toRadians(15); // > 15 degrees
    boolean isRiserBase = prevInclination < Math.toRadians(5) && inclination > Math.toRadians(30);

    double enhancedHoldup = baseHoldup;

    // ========== LOW POINT ACCUMULATION ==========
    if (isLowPoint || sec.isLowPoint()) {
      // At low points, liquid accumulates due to gravity pooling
      // NeqSim uses a modified Froude-number screen for accumulation

      // Elevation change into the low point
      double elevChange = (prev != null) ? Math.abs(sec.getElevation() - prev.getElevation()) : 0;

      // Gas Froude number - indicates ability to sweep liquid from low point
      // Fr = vG / sqrt(g * D * (rhoL - rhoG) / rhoG)
      double froudeG = vsG / Math.sqrt(g * diameter * dRho / Math.max(rhoG, 1.0));

      // Liquid accumulation factor increases as Froude decreases
      // Below Fr ~ 1.5, significant accumulation occurs
      // ENHANCED: Use stronger accumulation for very low Froude numbers (low gas velocity)
      // Field data shows accumulation factors of 5-15x at Fr < 0.5
      double criticalFroude = 1.5;
      double accumulationFactor = 1.0;

      if (froudeG < criticalFroude) {
        // Use stronger non-linear relationship for low Froude numbers
        // At Fr = 0, factor should be ~10-15x; at Fr = criticalFroude, factor = 1
        double froudeRatio = froudeG / criticalFroude;

        // Enhanced formula: factor = 1 + A * (1 - Fr/Fr_crit)^n
        // With A = 10 and n = 1.5 for stronger low-velocity response
        double exponent = 1.5;
        double amplitude = 10.0;
        accumulationFactor = 1.0 + amplitude * Math.pow(1.0 - froudeRatio, exponent);

        // Additional factor for very low velocities (Fr < 0.3)
        // This captures the "pooling" regime where gas cannot sweep liquid
        if (froudeG < 0.3) {
          double poolingFactor = 1.0 + 3.0 * (0.3 - froudeG) / 0.3;
          accumulationFactor *= poolingFactor;
        }

        // Additional factor for deep valleys
        double depthFactor = 1.0 + 0.5 * Math.min(elevChange / diameter, 10.0);
        accumulationFactor *= depthFactor;
      }

      // Allow holdup up to 85% in low points at very low gas velocities
      double maxHoldup = (froudeG < 0.5) ? 0.85 : terrainSlugCriticalHoldup + 0.2;
      enhancedHoldup = Math.min(maxHoldup, baseHoldup * accumulationFactor);

      // Check for terrain-induced slug initiation
      if (enhancedHoldup > terrainSlugCriticalHoldup && enableSevereSlugModel) {
        // Liquid level high enough to bridge pipe - slug will form
        sec.setTerrainSlugPending(true);
      }
    }

    // ========== RISER-BASE LIQUID FALLBACK CLOSURE ==========
    else if (isRiserBase && enableSevereSlugModel) {
      // This local carryover closure adjusts holdup only. System severe-slugging stability is
      // evaluated separately by evaluateSevereSluggingSystem().

      // Gas velocity must exceed the local carryover velocity to prevent buildup
      double sinTheta = Math.sin(inclination);
      double vCritRiser = 1.5 * Math.sqrt(g * diameter * dRho * sinTheta / Math.max(rhoG, 1.0));

      if (vsG < vCritRiser) {
        // Local liquid-fallback conditions - high accumulation
        // Enhanced: use stronger factor for very low velocities
        double velocityRatio = vsG / vCritRiser;
        double severityFactor = 1.0 + 4.0 * Math.pow(1.0 - velocityRatio, 1.5);
        enhancedHoldup = Math.min(0.90, baseHoldup * severityFactor);
        sec.setInclinedSectionLiquidFallbackPotential(true);
      }
    }

    // ========== UPHILL LIQUID FALLBACK ==========
    else if (isUphill) {
      double sinTheta = Math.sin(inclination);

      // Critical gas velocity for liquid carryover (Turner droplet model + film flow)
      // For film flow: vG_crit = C * sqrt(g * D * (rhoL - rhoG) * sin(theta) / rhoG)
      // where C ~ 0.8-1.2 depending on liquid loading
      double filmCarryFactor = 0.9 + 0.3 * Math.min(baseHoldup * 10.0, 1.0);
      double vCritFilm = filmCarryFactor * Math.sqrt(g * diameter * dRho * sinTheta / Math.max(rhoG, 1.0));

      // For droplet entrainment (Turner correlation)
      // vG_crit_droplet = 1.593 * (sigma * (rhoL - rhoG) * g / rhoG^2)^0.25
      double vCritDroplet = 1.593 * Math.pow(sigma * dRho * g / (rhoG * rhoG), 0.25);

      // Use more conservative (higher) of the two criteria for steep angles
      double vCrit = isSteepUphill ? Math.max(vCritFilm, vCritDroplet) : vCritFilm;

      if (vsG < vCrit) {
        // Liquid falls back - accumulation factor depends on how far below critical
        double fallbackRatio = Math.min(1.0, vsG / vCrit);
        double fallbackFactor = 1.0 + liquidFallbackCoefficient * (1.0 - fallbackRatio) * 2.0;

        // Additional factor for steep uphills
        if (isSteepUphill) {
          fallbackFactor *= (1.0 + sinTheta);
        }

        enhancedHoldup = Math.min(0.75, baseHoldup * fallbackFactor);
      } else if (vsG > 1.3 * vCrit) {
        // Well above critical - good liquid carryover, slight holdup reduction
        enhancedHoldup = baseHoldup * 0.95;
      }
    }

    // ========== DOWNHILL DRAINAGE ==========
    else if (isDownhill) {
      double sinTheta = Math.abs(Math.sin(inclination));

      // On downhill sections, gravity accelerates liquid, reducing holdup
      // Drainage factor depends on angle and liquid loading
      double drainageFactor = 1.0 - 0.15 * sinTheta * (1.0 - baseHoldup);

      // But at very low velocities, liquid can still pool on downhill
      double froudeL = vsL / Math.sqrt(g * diameter * sinTheta);
      if (froudeL < 0.3) {
        // Low liquid Froude - stratified pooling possible
        drainageFactor = Math.max(drainageFactor, 0.9);
      }

      enhancedHoldup = baseHoldup * drainageFactor;
    }

    // ========== HIGH POINT GAS ACCUMULATION ==========
    else if (isHighPoint) {
      // At high points, gas accumulates (liquid drains away)
      // This can cause flow instabilities and gas blowby
      double gasAccumulationFactor = 0.85;
      enhancedHoldup = baseHoldup * gasAccumulationFactor;
    }

    // The enhanced value above is used to RAISE THE TERRAIN FLAGS ONLY; it is deliberately not
    // returned as the holdup.
    //
    // The holdup handed in has already been solved from the two-fluid momentum balance at this
    // section's own inclination - calculateStratifiedMomentumResidual carries rhoG*g*sin(theta) and
    // rhoL*g*sin(theta), and calculateStratifiedHoldupOLGA is called with the local angle. Scaling
    // that result by a further terrain factor counts the same gravity term twice. The low-point
    // branch compounded three separate proxies for one effect (a Froude factor up to 11, a pooling
    // factor up to 4 and a depth factor up to 6) to a multiplier of order 100 before an arbitrary
    // clip.
    //
    // It is also the wrong kind of model for a steady state. As this package already states for the
    // severe-slugging diagnostic, terrain slugging is a system instability rather than a local
    // pipe-section threshold: liquid accumulates and surges cyclically, which is a transient
    // process. A converged steady state carries no net accumulation by definition, so its low-point
    // holdup is whatever the momentum balance holds there.
    //
    // Measured on a 73.8 km export line at 4 MSm3/d: the multiplier raised the maximum holdup to
    // 11.0 times the median of the same profile, which is far beyond what the momentum balance
    // alone produces on that terrain.
    return baseHoldup;
  }

  /**
   * March the steady-state pressure from one section to the next.
   *
   * <p>
   * Both the forward-marching initialization and the iterative refinement must integrate the <em>same</em> discrete
   * momentum balance, otherwise the refinement drives the profile away from a consistent initialization. The gradient
   * is therefore always evaluated on the upstream section and applied over that section's own length, so the
   * hydrostatic contribution telescopes to {@code rho * g * dz} across the line and terrain undulation cancels
   * correctly.
   * </p>
   *
   * @param prev upstream section supplying the pressure and the gradient
   * @return pressure at the downstream section (Pa), floored at 1 bar
   */
  private double marchPressure(TwoFluidSection prev) {
    double dPdx = estimatePressureGradient(prev);
    return Math.max(MIN_SECTION_PRESSURE_PA, prev.getPressure() - dPdx * prev.getLength());
  }

  /**
   * Integrate between cell centers using the two half-cell gradients for explicit face terrain.
   *
   * <p>
   * With constant density and zero velocity, the gravity part is exactly rho*g times the difference of midpoint
   * elevations, including on a nonuniform mesh and across changes in slope. Legacy section-indexed terrain retains its
   * upstream whole-cell march. This geometry convention does not make the steady closure an unsplit fixed point.
   * </p>
   *
   * @param previous upstream cell
   * @param current downstream cell
   * @return downstream midpoint pressure in Pa, subject to the existing pressure floor
   */
  private double marchPressure(TwoFluidSection previous, TwoFluidSection current) {
    return marchPressure(previous, current, null);
  }

  /**
   * Integrate between cell centers, taking gradients already evaluated in the same march from {@code held}.
   *
   * @param previous upstream cell
   * @param current downstream cell
   * @param held gradients of the cells this march has just evaluated, or null to evaluate both cells
   * @return downstream midpoint pressure in Pa, subject to the existing pressure floor
   */
  private double marchPressure(TwoFluidSection previous, TwoFluidSection current, MarchGradients held) {
    if (cellFaceElevationProfile == null) {
      return marchPressure(previous);
    }
    double pressureDrop = pressureDropBetweenCenters(previous, current, held);
    return Math.max(MIN_SECTION_PRESSURE_PA, previous.getPressure() - pressureDrop);
  }

  /**
   * Integrate the pressure loss between neighboring midpoints with the configured terrain convention.
   *
   * @param upstream upstream section
   * @param downstream downstream section
   * @param held gradients of the cells this march has just evaluated, or null to evaluate both cells
   * @return signed pressure loss in Pa
   */
  private double pressureDropBetweenCenters(TwoFluidSection upstream, TwoFluidSection downstream, MarchGradients held) {
    double upstreamDrop = upstream.getLength() * estimatePressureGradient(upstream, held);
    return cellFaceElevationProfile == null ? upstreamDrop
        : 0.5 * (upstreamDrop + downstream.getLength() * estimatePressureGradient(downstream, held));
  }

  /**
   * Pressure gradients of the two cells a pressure march evaluated last.
   *
   * <p>
   * With explicit cell-face terrain a march integrates between cell centres with the gradients of both neighbours, so
   * every interior cell is needed twice. {@link #estimatePressureGradient(TwoFluidSection)} reads holdups, velocities,
   * densities, viscosities, regime weights and inclination, never the cell pressure. A march that writes nothing but
   * cell pressures therefore gets the same gradient for a cell each time it asks, and the held value is that gradient
   * bit for bit. One instance belongs to one march: create it where the march starts and do not keep it across code
   * that updates holdup, velocity, properties or flow regime.
   * </p>
   */
  private static final class MarchGradients {
    /** Cells whose gradients are held. */
    private final TwoFluidSection[] cells = new TwoFluidSection[2];
    /** Gradients of {@link #cells}, Pa/m. */
    private final double[] gradients = new double[2];
    /** Slot the next evaluated gradient replaces. */
    private int nextSlot;

    /**
     * Find a held cell.
     *
     * @param cell cell to look for
     * @return slot of the cell, or -1 when its gradient is not held
     */
    private int slotOf(TwoFluidSection cell) {
      for (int slot = 0; slot < cells.length; slot++) {
        if (cells[slot] == cell) {
          return slot;
        }
      }
      return -1;
    }

    /**
     * Hold the gradient of a cell in place of the older of the two held ones.
     *
     * @param cell evaluated cell
     * @param gradient its pressure gradient, Pa/m
     */
    private void hold(TwoFluidSection cell, double gradient) {
      cells[nextSlot] = cell;
      gradients[nextSlot] = gradient;
      nextSlot = (nextSlot + 1) % cells.length;
    }
  }

  /**
   * Pressure gradient of a cell during a pressure march.
   *
   * @param sec pipe section
   * @param held gradients of the cells this march has just evaluated, or null to always evaluate
   * @return pressure gradient (Pa/m)
   */
  private double estimatePressureGradient(TwoFluidSection sec, MarchGradients held) {
    if (held == null) {
      return estimatePressureGradient(sec);
    }
    int slot = held.slotOf(sec);
    if (slot >= 0) {
      return held.gradients[slot];
    }
    double gradient = estimatePressureGradient(sec);
    held.hold(sec, gradient);
    return gradient;
  }

  /** Extrapolate the last midpoint to its physical boundary only for explicit face terrain. */
  private double steadyOutletFacePressure() {
    TwoFluidSection last = sections[numberOfSections - 1];
    double pressure = last.getPressure();
    if (cellFaceElevationProfile != null) {
      pressure -= 0.5 * last.getLength() * estimatePressureGradient(last);
    }
    return cellFaceElevationProfile == null ? pressure : Math.max(MIN_SECTION_PRESSURE_PA, pressure);
  }

  /**
   * Cell-centre pressure that represents the constant outlet pressure during a transient.
   *
   * <p>
   * With an explicit cell-face elevation profile the steady solve places the prescribed outlet pressure at the outlet
   * face and keeps the last midpoint half a cell upstream of it. The transient must use the same placement, otherwise
   * the first time step moves the pressure level of the whole line by the half-cell friction and gravity head without
   * any change of boundary condition. Without a face profile the legacy convention is kept and the prescribed value is
   * the last cell pressure.
   * </p>
   *
   * @return pressure in Pa to impose on the last cell of the transient solution
   */
  private double transientOutletCellPressure() {
    return transientOutletCellPressure(null);
  }

  /**
   * Cell-centre pressure for the constant outlet pressure, sharing the last cell's gradient with a pressure march.
   *
   * @param held gradients of the cells the march has just evaluated, or null to evaluate the last cell
   * @return pressure in Pa to impose on the last cell of the transient solution
   */
  private double transientOutletCellPressure(MarchGradients held) {
    if (!isTransientMode || cellFaceElevationProfile == null || outletBCType != BoundaryCondition.CONSTANT_PRESSURE
        || sections == null || numberOfSections < 1 || sections[numberOfSections - 1] == null) {
      return outletPressure;
    }
    TwoFluidSection last = sections[numberOfSections - 1];
    double cellPressure = outletPressure + 0.5 * last.getLength() * estimatePressureGradient(last, held);
    return Double.isFinite(cellPressure) ? Math.max(MIN_SECTION_PRESSURE_PA, cellPressure) : outletPressure;
  }

  /**
   * Check whether any section pressure rests on the marching floor.
   *
   * @return true when at least one section sits at {@link #MIN_SECTION_PRESSURE_PA}
   */
  private boolean isAnySectionAtPressureFloor() {
    if (sections == null) {
      return false;
    }
    for (TwoFluidSection sec : sections) {
      if (sec != null && sec.getPressure() <= MIN_SECTION_PRESSURE_PA * (1.0 + 1.0e-9)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Estimate pressure gradient for steady-state initialization.
   *
   * <p>
   * Uses Haaland equation (explicit approximation to Colebrook-White) for friction factor, consistent with
   * AdiabaticPipe and PipeBeggsAndBrills.
   * </p>
   *
   * @param sec Current pipe section
   * @return Pressure gradient estimate (Pa/m)
   */
  private double estimatePressureGradient(TwoFluidSection sec) {
    if (sharedSlugForceBalanceEnabled && SlugForceBalance.applies(sec)) {
      return sharedSlugForceBalance.pressureGradient(sec);
    }
    double alphaG = sec.getGasHoldup();
    double alphaL = sec.getLiquidHoldup();
    double rhoG = sec.getGasDensity();
    double rhoL = sec.getLiquidDensity();
    double vG = sec.getGasVelocity();
    double vL = sec.getLiquidVelocity();

    // Mixture density (holdup-weighted for friction and gravity)
    double rhoMix = alphaG * rhoG + alphaL * rhoL;

    // Mixture velocity (total volumetric flux J = U_SG + U_SL)
    double vMix = alphaG * vG + alphaL * vL;

    // Quality (vapor mass fraction of flow)
    double gGas = alphaG * rhoG * Math.abs(vG);
    double gLiq = alphaL * rhoL * Math.abs(vL);
    double gTotal = gGas + gLiq;
    double x = (gTotal > 1e-10) ? gGas / gTotal : 1.0;

    // McAdams two-phase viscosity: 1/muTP = x/muG + (1-x)/muL
    // This quality-based harmonic averaging is more physical than holdup-weighted
    // for separated flows where gas and liquid have different velocities
    double muG = sec.getGasViscosity();
    double muL = sec.getLiquidViscosity();
    double muTP;
    if (muG > 1e-20 && muL > 1e-20 && x > 0.001 && x < 0.999) {
      muTP = 1.0 / (x / muG + (1.0 - x) / muL);
    } else {
      muTP = alphaG * muG + alphaL * muL;
    }

    // Calculate Darcy friction factor using Haaland equation
    double fTP = calcDarcyFrictionFactor(rhoMix, Math.abs(vMix), diameter, muTP);

    // Darcy-Weisbach: dP/dx = f * rho * v^2 / (2 * D)
    double dPdx_fric = fTP * rhoMix * vMix * vMix / (2.0 * diameter);

    // A mixture correlation charges the whole perimeter with a liquid-weighted density, which is
    // right for a dispersed flow and badly wrong for a separated one. Where the phases are
    // separated the wall shear belongs to each phase over its own wetted perimeter.
    if (useSeparatedFrictionModel) {
      double separatedWeight = separatedFrictionWeight(sec);
      if (separatedWeight > 0.0) {
        double dPdx_sep = separatedFrictionGradient(sec);
        if (Double.isFinite(dPdx_sep)) {
          dPdx_fric = (1.0 - separatedWeight) * dPdx_fric + separatedWeight * dPdx_sep;
        }
      }
    }
    // An annular film is driven by the gas core and moves well below the mixture velocity, so charging its in-situ
    // mass at that velocity counts liquid the wall never sees at that speed. The annular share is charged at the
    // flowing mixture density instead; see setAnnularFlowingDensityFriction for the measurement behind it.
    if (useFlowingDensityAnnularFriction) {
      double annularWeight = annularWeight(sec);
      if (annularWeight > 0.0) {
        double flowingFriction = flowingDensityFrictionGradient(gTotal, vMix, vG, vL, muTP);
        if (Double.isFinite(flowingFriction)) {
          double mixtureFriction = fTP * rhoMix * vMix * vMix / (2.0 * diameter);
          dPdx_fric += annularWeight * (flowingFriction - mixtureFriction);
        }
      }
    }

    double slugWeight = slugUnitClosureEnabled ? slugWeight(sec) : 0.0;
    double vsG = alphaG * vG;
    double vsL = alphaL * vL;
    if (slugWeight > 0.0 && vsG > 0.0 && vsL > 0.0) {
      SlugUnitModel.Result unit = slugUnitModel.solve(vsG, vsL, rhoG, rhoL, muG, muL, sec.getSurfaceTension(), diameter,
          roughness, sec.getInclination());
      double slugFriction = Double.NaN;
      if (unit.valid || unit.stratified) {
        double separated = separatedFrictionGradient(sec);
        double stratified = calculateStratifiedHoldupOLGA(vsG, vsL, rhoG, rhoL, muG, muL, sec.getSurfaceTension(),
            diameter, sec.getInclination());
        double bridging = slugBridgingWeight(stratified, sec.getInclination());
        // A layer that can bridge the bore without developed slugs is elongated bubbles or short plugs.
        // The phases are then mixed on the scale of the pipe, so the mixture friction above applies.
        double mixture = fTP * rhoMix * vMix * vMix / (2.0 * diameter);
        double developed = unit.valid ? developedSlugWeight(vMix, sec.getInclination()) : 0.0;
        double bridged = developed > 0.0 ? developed * unit.frictionGradient + (1.0 - developed) * mixture : mixture;
        slugFriction = bridging > 0.0 && !Double.isFinite(separated) ? bridged
            : bridging * bridged + (1.0 - bridging) * separated;
      }
      if (Double.isFinite(slugFriction)) {
        // The slug share was charged the mixture friction above; replace it with the unit value.
        double mixtureFriction = fTP * rhoMix * vMix * vMix / (2.0 * diameter);
        dPdx_fric += slugWeight * (slugFriction - mixtureFriction);
      }
    }

    // Gravity gradient
    double dPdx_grav = rhoMix * 9.81 * Math.sin(sec.getInclination());

    return dPdx_fric + dPdx_grav;
  }

  /**
   * Fraction of the friction gradient that should come from the separated model.
   *
   * <p>
   * Stratified flow has a liquid layer at the bottom of the bore, which is the geometry
   * {@link #separatedFrictionGradient(TwoFluidSection)} builds its wetted perimeters from, so the wall shear is per
   * phase there. Slug, churn and dispersed bubble flow are mixed on the scale of the pipe, where the mixture
   * correlation is the appropriate description.
   * </p>
   *
   * <p>
   * Annular flow is deliberately excluded even though its phases are separated. Its film wets the whole perimeter, so
   * the circular-segment split that assigns most of the wall to the gas does not describe it. Including annular flow
   * was measured on a 73.8 km export line: the pressure drop error went from +1.4 per cent to +14.7 per cent at 10
   * MSm3/d, and 12 MSm3/d, previously exact, ran into the pressure floor and failed to converge, while the
   * stratified-dominated cases at 4 and 7 MSm3/d improved from +6.0 and +8.0 per cent to +1.4 and +1.7 per cent. A
   * separated form for annular flow needs the film geometry, not this one.
   * </p>
   *
   * @param sec section being evaluated
   * @return a weight between zero and one
   */
  private double separatedFrictionWeight(TwoFluidSection sec) {
    Map<FlowRegime, Double> weights = sec.getRegimeWeights();
    if (weights == null) {
      return isSeparatedRegime(sec.getFlowRegime()) ? 1.0 : 0.0;
    }

    double separated = 0.0;
    for (Map.Entry<FlowRegime, Double> entry : weights.entrySet()) {
      if (isSeparatedRegime(entry.getKey())) {
        separated += entry.getValue();
      }
    }
    return Math.max(0.0, Math.min(1.0, separated));
  }

  /**
   * Holdup of an intermittent section: the slug unit where one exists, otherwise the legacy slug correlation.
   *
   * @param vsG superficial gas velocity, m/s
   * @param vsL superficial liquid velocity, m/s
   * @param rhoG gas density, kg/m3
   * @param rhoL liquid density, kg/m3
   * @param muG gas viscosity, Pa.s
   * @param muL liquid viscosity, Pa.s
   * @param sigma surface tension, N/m
   * @param inclination inclination, radians
   * @return liquid holdup
   */
  private double intermittentHoldup(double vsG, double vsL, double rhoG, double rhoL, double muG, double muL,
      double sigma, double inclination) {
    if (slugUnitClosureEnabled) {
      SlugUnitModel.Result unit = slugUnitModel.solve(vsG, vsL, rhoG, rhoL, muG, muL, sigma, diameter, roughness,
          inclination);
      if (unit.valid) {
        return unit.unitHoldup;
      }
    }
    return calculateSlugHoldupOLGA(vsG, vsL, rhoG, rhoL, muG, muL, sigma, diameter, inclination);
  }

  /**
   * Share of a slug-flagged section in which slugs can actually form.
   *
   * <p>
   * Slugs grow from a stratified layer that bridges the bore. Below Barnea's (1987) blockage holdup the layer cannot
   * bridge and the section stays stratified; the share ramps across the same band the flow-regime detector uses. The
   * share therefore vanishes continuously with the liquid supply, where a slug unit alone would keep a finite
   * recirculating inventory. On steep sections the layer geometry does not apply and the unit is used as solved.
   * </p>
   *
   * @param stratifiedHoldup equilibrium stratified holdup at the same superficial velocities
   * @param inclination inclination, radians
   * @return slug share between zero and one
   */
  private static double slugBridgingWeight(double stratifiedHoldup, double inclination) {
    if (Math.abs(inclination) > SLUG_BRIDGING_MAX_INCLINATION) {
      return 1.0;
    }
    double lower = ANNULAR_FILM_BRIDGING_HOLDUP - SLUG_BRIDGING_BAND;
    double weight = (stratifiedHoldup - lower) / (2.0 * SLUG_BRIDGING_BAND);
    return Math.max(0.0, Math.min(1.0, weight));
  }

  /**
   * Share of the slug friction that comes from the slug unit, and not from the mixture correlation.
   *
   * <p>
   * On a flat line the unit counts only wall shear below a mixture Froude number of 2.3. For gas and oil that is 35 to
   * 45 per cent below the correlations of Beggs and Brill, Friedel and Mueller-Steinhagen and Heck, which are made from
   * measured data. The share follows the front loss of the unit: zero at 2.3 and one from 3.0. On a slope of more than
   * 2 degrees the unit is used at all rates.
   * </p>
   *
   * @param mixtureVelocity mixture velocity in m/s
   * @param inclination inclination in radians
   * @return share between zero and one
   */
  private double developedSlugWeight(double mixtureVelocity, double inclination) {
    double froude = Math.abs(mixtureVelocity) / Math.sqrt(9.81 * diameter);
    double onset = Math.max(0.0, Math.min(1.0, (froude - 2.3) / 0.7));
    double slope = Math.min(1.0, Math.abs(Math.sin(inclination)) / 0.035);
    return Math.max(onset, slope);
  }

  /**
   * Share of a section classified as slug flow.
   *
   * @param sec section being evaluated
   * @return slug weight between zero and one
   */
  private static double slugWeight(TwoFluidSection sec) {
    Map<FlowRegime, Double> weights = sec.getRegimeWeights();
    if (weights == null) {
      return sec.getFlowRegime() == FlowRegime.SLUG ? 1.0 : 0.0;
    }
    Double slug = weights.get(FlowRegime.SLUG);
    return slug == null ? 0.0 : Math.max(0.0, Math.min(1.0, slug));
  }

  /**
   * Share of a section classified as annular flow.
   *
   * @param sec section being evaluated
   * @return annular weight between zero and one
   */
  private static double annularWeight(TwoFluidSection sec) {
    Map<FlowRegime, Double> weights = sec.getRegimeWeights();
    if (weights == null) {
      return sec.getFlowRegime() == FlowRegime.ANNULAR ? 1.0 : 0.0;
    }
    Double annular = weights.get(FlowRegime.ANNULAR);
    return annular == null ? 0.0 : Math.max(0.0, Math.min(1.0, annular));
  }

  /**
   * Friction pressure gradient of the mixture charged at its flowing (no-slip) density.
   *
   * <p>
   * The flowing density is the total mass flux divided by the total volumetric flux, so each phase is weighted by the
   * mass it transports instead of the volume it occupies. With no slip it equals the hold-up weighted density and the
   * result is the mixture friction unchanged. Counter-current phases have no flowing density and return NaN, which
   * leaves the hold-up weighted mixture friction in place.
   * </p>
   *
   * @param totalMassFlux sum of the gas and liquid mass flux magnitudes, in kg/m2s
   * @param mixtureVelocity total volumetric flux, in m/s
   * @param gasVelocity gas velocity, in m/s
   * @param liquidVelocity liquid velocity, in m/s
   * @param mixtureViscosity two-phase viscosity used for the Reynolds number, in Pa.s
   * @return friction pressure gradient, in Pa/m, or NaN when the phases are not co-current or do not flow
   */
  private double flowingDensityFrictionGradient(double totalMassFlux, double mixtureVelocity, double gasVelocity,
      double liquidVelocity, double mixtureViscosity) {
    double volumetricFlux = Math.abs(mixtureVelocity);
    if (gasVelocity * liquidVelocity < 0.0 || !(volumetricFlux > 1.0e-10) || !(totalMassFlux > 1.0e-10)) {
      return Double.NaN;
    }
    double flowingDensity = totalMassFlux / volumetricFlux;
    double frictionFactor = calcDarcyFrictionFactor(flowingDensity, volumetricFlux, diameter, mixtureViscosity);
    return frictionFactor * flowingDensity * mixtureVelocity * mixtureVelocity / (2.0 * diameter);
  }

  /**
   * Whether a regime keeps the phases separated in a layer the segment geometry describes.
   *
   * <p>
   * Annular flow is excluded even though its phases are separated. Its film wets the whole perimeter, so the
   * circular-segment split that assigns most of the wall to the gas does not describe it. Measured on a 73.8 km export
   * line, including annular flow moved the pressure drop error from +1.4 to +14.7 per cent at 10 MSm3/d and pushed 12
   * MSm3/d, previously exact, into the pressure floor, while the stratified-dominated cases at 4 and 7 MSm3/d improved
   * from +6.0 and +8.0 to +1.4 and +1.6 per cent. Charging only the non-entrained film to the wall was tried and does
   * not recover it: it leaves +12.1 and +34.8 per cent at those two rates. A separated form for annular flow needs the
   * film geometry rather than this one.
   * </p>
   *
   * @param regime the flow regime
   * @return true for stratified flow
   */
  private static boolean isSeparatedRegime(FlowRegime regime) {
    return regime == FlowRegime.STRATIFIED_SMOOTH || regime == FlowRegime.STRATIFIED_WAVY;
  }

  /**
   * Fraction of the liquid carried as droplets in the gas core.
   *
   * <p>
   * Ishii-Mishima form {@code E = tanh(7.25e-7 * We^1.25 * Re_L^0.25)} on the gas Weber number and the liquid Reynolds
   * number, capped at 0.95 so a film always remains.
   * </p>
   *
   * @param vsG superficial gas velocity, in m/s
   * @param vsL superficial liquid velocity, in m/s
   * @param rhoG gas density, in kg/m3
   * @param rhoL liquid density, in kg/m3
   * @param muL liquid viscosity, in Pa.s
   * @param sigma surface tension, in N/m
   * @param D pipe inner diameter, in m
   * @return entrained fraction of the liquid, between zero and 0.95
   */
  private static double entrainedLiquidFraction(double vsG, double vsL, double rhoG, double rhoL, double muL,
      double sigma, double D) {
    if (sigma <= 0.0 || muL <= 0.0 || vsG <= 0.0 || vsL <= 0.0) {
      return 0.0;
    }
    double weberGas = rhoG * vsG * vsG * D / sigma;
    double reynoldsLiquid = rhoL * vsL * D / muL;
    if (weberGas <= 0.0 || reynoldsLiquid <= 0.0) {
      return 0.0;
    }
    double argument = 7.25e-7 * Math.pow(weberGas, 1.25) * Math.pow(reynoldsLiquid, 0.25);
    return Math.min(0.95, Math.tanh(argument));
  }

  /**
   * Friction pressure gradient from the per-phase wall shear of a separated flow.
   *
   * <p>
   * Summing the gas and liquid momentum equations cancels the interfacial shear and leaves
   * {@code -dP/dx = (tau_wG*S_G + tau_wL*S_L)/A + rho_mix*g*sin(theta)}, so only the wall terms enter here. Each phase
   * carries its own density, velocity and hydraulic diameter, with the interface counted in the gas perimeter alone.
   * The single-phase limit reduces to Darcy-Weisbach exactly.
   * </p>
   *
   * @param sec section being evaluated
   * @return friction pressure gradient, in Pa/m, or NaN when the geometry is degenerate
   */
  private double separatedFrictionGradient(TwoFluidSection sec) {
    double alphaL = sec.getLiquidHoldup();
    double alphaG = 1.0 - alphaL;
    if (alphaL <= 0.0 || alphaG <= 0.0) {
      return Double.NaN;
    }

    double area = Math.PI * diameter * diameter / 4.0;
    double liquidArea = alphaL * area;
    double gasArea = alphaG * area;
    double beta = calculateStratifiedCentralAngle(alphaL);
    double liquidPerimeter = diameter * beta / 2.0;
    double gasPerimeter = diameter * (Math.PI - beta / 2.0);
    double interfaceWidth = diameter * Math.sin(beta / 2.0);

    if (liquidPerimeter <= 0.0 || gasPerimeter <= 0.0) {
      return Double.NaN;
    }

    double liquidHydraulicDiameter = 4.0 * liquidArea / liquidPerimeter;
    double gasHydraulicDiameter = 4.0 * gasArea / (gasPerimeter + interfaceWidth);

    double liquidVelocity = sec.getLiquidVelocity();
    double gasVelocity = sec.getGasVelocity();
    double rhoL = sec.getLiquidDensity();
    double rhoG = sec.getGasDensity();

    double fL = calcDarcyFrictionFactor(rhoL, Math.abs(liquidVelocity), liquidHydraulicDiameter,
        sec.getLiquidViscosity());
    double fG = calcDarcyFrictionFactor(rhoG, Math.abs(gasVelocity), gasHydraulicDiameter, sec.getGasViscosity());

    // tau_w = f_Darcy * rho * U|U| / 8 follows from dP/dx = 4*tau_w/D in the single-phase limit.
    double liquidWallShear = fL * rhoL * liquidVelocity * Math.abs(liquidVelocity) / 8.0;
    double gasWallShear = fG * rhoG * gasVelocity * Math.abs(gasVelocity) / 8.0;

    return (gasWallShear * gasPerimeter + liquidWallShear * liquidPerimeter) / area;
  }

  /**
   * Calculate Darcy friction factor using the Haaland equation.
   *
   * @param rho fluid density (kg/m3)
   * @param velocity flow velocity (m/s)
   * @param D pipe diameter (m)
   * @param mu dynamic viscosity (Pa.s)
   * @return Darcy friction factor
   */
  private double calcDarcyFrictionFactor(double rho, double velocity, double D, double mu) {
    if (velocity < 1e-10 || mu < 1e-20) {
      return 0.0;
    }
    double Re = rho * velocity * D / mu;
    double relativeRoughness = roughness / D;

    if (Re < 1e-10) {
      return 0.0;
    } else if (Re < 2300) {
      return 64.0 / Re;
    } else if (Re < 4000) {
      double fLaminar = 64.0 / 2300.0;
      double fTurbulent = Math.pow(1.0 / (-1.8 * Math.log10(6.9 / 4000.0 + Math.pow(relativeRoughness / 3.7, 1.11))),
          2.0);
      return fLaminar + (fTurbulent - fLaminar) * (Re - 2300.0) / 1700.0;
    } else {
      return Math.pow(1.0 / (-1.8 * Math.log10(6.9 / Re + Math.pow(relativeRoughness / 3.7, 1.11))), 2.0);
    }
  }

  /**
   * Update oil/water holdups without inventing an absent liquid phase.
   *
   * @param sec current pipe section
   * @param prev previous pipe section
   * @param alphaL total liquid holdup
   * @param area pipe cross-sectional area
   */
  private void updateLiquidPhaseSplit(TwoFluidSection sec, TwoFluidSection prev, double alphaL, double area) {
    double waterCut = sec.getWaterCut();
    if (Double.isNaN(waterCut)) {
      waterCut = prev != null ? prev.getWaterCut() : 0.0;
    }

    if (waterCut <= 1.0e-8 || waterCut >= 1.0 - 1.0e-8) {
      boolean oilContinuousEndpoint = waterCut <= 1.0e-8;
      waterCut = Math.max(0.0, Math.min(1.0, waterCut));
      sec.setWaterCut(waterCut);
      sec.setOilFractionInLiquid(1.0 - waterCut);
      sec.setWaterHoldup(alphaL * waterCut);
      sec.setOilHoldup(alphaL * (1.0 - waterCut));
      // The steady closure has just updated the bulk-liquid velocity. Keep the
      // phase-resolved endpoint state on that same transported flux instead of
      // rebuilding momentum from a stale oil/water velocity.
      if (oilContinuousEndpoint) {
        sec.setOilVelocity(sec.getLiquidVelocity());
        sec.setWaterVelocity(waterCut > 0.0 ? sec.getLiquidVelocity() : 0.0);
      } else {
        sec.setOilVelocity(waterCut < 1.0 ? sec.getLiquidVelocity() : 0.0);
        sec.setWaterVelocity(sec.getLiquidVelocity());
      }
      sec.updateWaterOilConservativeVariables();
      return;
    }

    updateWaterOilHoldups(sec, prev, alphaL, area);
  }

  /**
   * Update water and oil holdups for three-phase flow with terrain effects.
   *
   * <p>
   * Water is denser than oil, so it tends to accumulate in valleys (low spots) more than oil. This method calculates
   * the local water cut which can vary along the pipe based on:
   * </p>
   * <ul>
   * <li>Gravity segregation: water settles faster in low-velocity regions</li>
   * <li>Terrain effects: water accumulates more in valleys</li>
   * <li>Slip between oil and water phases</li>
   * </ul>
   *
   * @param sec Current section
   * @param prev Previous section (upstream)
   * @param alphaL Total liquid holdup
   * @param area Pipe cross-sectional area
   */
  private void updateWaterOilHoldups(TwoFluidSection sec, TwoFluidSection prev, double alphaL, double area) {
    double rhoOil = sec.getOilDensity();
    double rhoWater = sec.getWaterDensity();
    double g = 9.81;
    double inclination = sec.getInclination();
    double sinTheta = Math.sin(inclination);
    double deltaRho = rhoWater - rhoOil; // Positive: water is heavier

    // Transported (no-slip) water volume fraction. This is the conservation basis: it comes
    // from the local flash, so it follows condensation, and it must not be modified here.
    double lambdaW = sec.getInputWaterVolumeFraction();
    if (lambdaW <= 0.0 && prev != null) {
      lambdaW = prev.getInputWaterVolumeFraction();
    }
    lambdaW = Math.max(0.0, Math.min(1.0, lambdaW));

    // Get liquid velocity for stratification assessment
    double vL = sec.getLiquidVelocity();
    double liquidMassFlux = alphaL * sec.getLiquidDensity() * vL;

    // ========== Low-Velocity Water Stratification Model ==========
    // At low liquid velocities the denser water segregates towards the pipe bottom and
    // travels slower than the oil. The in-situ water holdup fraction is then LARGER than
    // the transported water fraction. That effect is expressed here as an oil/water slip
    // ratio S = v_oil / v_water >= 1, so the holdup split can be closed on the phase mass
    // balance instead of by scaling the water cut directly (which creates water).

    // Mixing Froude number for stratification assessment: Fr = v_mix / sqrt(g * D * Δρ/ρ_L). Stratified and slug
    // flow mix the liquids at the bulk liquid velocity; gas-agitated regimes (annular, churn, bubbly, mist) mix
    // them at the total volumetric flux. The transient oil-water regime detector uses the same velocity, so the
    // steady split handed to the transient is not a slip the transient drag closure cannot sustain (#5046).
    double effectiveRhoL = lambdaW * rhoWater + (1.0 - lambdaW) * rhoOil;
    double liquidFroude = sec.calcOilWaterMixingVelocity()
        / Math.sqrt(g * diameter * Math.abs(deltaRho) / effectiveRhoL + 1e-10);

    // Oil-over-water slip ratio S = v_oil / v_water. The ratio plateaus near 2.75 while the
    // liquid is stratified and rolls off to 1 once it disperses above a liquid Froude number
    // of about 3.
    double slipRatio = 1.0;

    if (deltaRho > 10.0 && alphaL > 0.01) {
      double froudeRatio = liquidFroude / OIL_WATER_SLIP_CRITICAL_FROUDE;
      double excess = OIL_WATER_SLIP_PLATEAU * Math.max(0.0, 1.0 - froudeRatio * froudeRatio);

      // Inclination tilts the settling balance; kept as a modest correction.
      if (sinTheta < -0.02) {
        // Downhill: water runs ahead, so the layers separate less.
        excess *= 1.0 + 0.3 * Math.abs(sinTheta);
      } else if (sinTheta > 0.02) {
        // Uphill: water lags further behind and pools.
        excess *= 1.0 + 0.5 * sinTheta;
      }

      slipRatio = 1.0 + excess;
    }

    // Oil/water drift is only meaningful when both liquids are actually present and the
    // liquid layer is thick enough to stratify.
    if (!isWaterOilSlipEnabled() || deltaRho <= 0.0 || alphaL <= 0.02 || lambdaW <= 1.0e-6 || lambdaW >= 1.0 - 1.0e-6) {
      slipRatio = 1.0;
    }
    slipRatio = Math.max(1.0, Math.min(MAX_OIL_WATER_SLIP_RATIO, slipRatio));

    // Close the split on the phase mass balance. With q_w/(q_w + q_o) = lambdaW and
    // S = v_o/v_w, requiring rho_k*alpha_k*A*v_k to reproduce the transported phase flows
    // gives alpha_w = alpha_L * S*lambdaW / ((1 - lambdaW) + S*lambdaW). At S = 1 this is
    // the no-slip split, so the previous behaviour is recovered exactly when slip is off.
    double denom = (1.0 - lambdaW) + slipRatio * lambdaW;
    double waterCut = denom > 0.0 ? slipRatio * lambdaW / denom : lambdaW;

    // Exact oil-only and water-only states are valid conservative limits. Denominator
    // regularization belongs in closures and must not seed the absent liquid phase.
    waterCut = Math.max(0.0, Math.min(1.0, waterCut));

    // Calculate water and oil holdups from water cut and total liquid holdup
    double alphaW = alphaL * waterCut;
    double alphaO = alphaL * (1.0 - waterCut);

    // Update section properties
    sec.setWaterCut(waterCut);
    sec.setOilFractionInLiquid(1.0 - waterCut);
    sec.setWaterHoldup(alphaW);
    sec.setOilHoldup(alphaO);

    // Update water and oil mass per length
    sec.setWaterMassPerLength(alphaW * rhoWater * area);
    sec.setOilMassPerLength(alphaO * rhoOil * area);

    // Phase velocities follow from the same mass balance that set the holdups, so
    // rho_k*alpha_k*A*v_k reproduces the transported phase flows by construction.
    // vL was calculated from the in-situ mixture density. Splitting that volume flux by
    // transported composition would change the total mass flow whenever oil and water slip.
    // Recover the prescribed mass flux first, then use the transported mixture density.
    double qLiquid = liquidMassFlux / effectiveRhoL;
    double vOil = vL;
    double vWater = vL;
    if (alphaW > 1.0e-9 && alphaO > 1.0e-9) {
      vWater = qLiquid * lambdaW / alphaW;
      vOil = qLiquid * (1.0 - lambdaW) / alphaO;
    } else if (alphaW > 1.0e-9) {
      vWater = qLiquid / alphaW;
      vOil = 0.0;
    } else if (alphaO > 1.0e-9) {
      vOil = qLiquid / alphaO;
      vWater = 0.0;
    }

    sec.setOilVelocity(vOil);
    sec.setWaterVelocity(vWater);

    // Update combined liquid properties based on new water cut
    sec.updateThreePhaseProperties();

    // Update momentum variables
    sec.setOilMomentumPerLength(sec.getOilMassPerLength() * vOil);
    sec.setWaterMomentumPerLength(sec.getWaterMassPerLength() * vWater);
    double liquidMass = sec.getOilMassPerLength() + sec.getWaterMassPerLength();
    double liquidMomentum = sec.getOilMomentumPerLength() + sec.getWaterMomentumPerLength();
    sec.setLiquidMassPerLength(liquidMass);
    sec.setLiquidMomentumPerLength(liquidMomentum);
    if (liquidMass > 0.0) {
      sec.setLiquidVelocity(liquidMomentum / liquidMass);
    }
  }

  /**
   * Initialize the steady pipe state and publish its outlet fluid.
   *
   * @param id calculation identifier
   * @throws IllegalStateException if the positive-flow outlet thermodynamic state cannot be initialized
   */
  @Override
  public void run(UUID id) {
    validateOutletTakeoffCompatibility();
    if (cellFaceElevationProfile != null) {
      validateCellFaceElevationProfile(cellFaceElevationProfile);
    }
    unsplitDensityModel = null;
    unsplitReferenceSections = null;
    lastConservativeEnergyReport = null;
    lastMassBalanceReport = null;
    processStepMassBalanceReport = null;
    lastThermalEnergyBalanceReport = null;
    lastComponentConservationReport = null;
    lastHydrocarbonPoolTransferResult = null;
    lastFilmInterphaseTransferResult = null;
    if (filmInterphaseTransfer != null) {
      filmInterphaseTransfer = filmInterphaseTransfer.copyConfiguration();
    }
    componentConservationReports.clear();
    componentConservationTimes.clear();
    transientOutletBackflowClamped = false;
    transientIntervalIncomplete = false;
    transientCoupledPressureMomentumFailureDetected = false;
    transientCoupledPressureMomentumCorrectionLimited = false;
    transientPressureLimitCount = 0;
    synchronized (this) {
      transientVelocityLimiterRejections = 0;
    }
    firstTransientPressureLimitTime = Double.NaN;
    minimumTransientPressureDamping = 1.0;
    transientCoupledPressureMomentumRejectedSubsteps = 0;
    transientCoupledPressureMomentumFailureDiagnostic = "";
    clearIntervalPressureEnvelope();
    // A new steady state owns a new wall-temperature field, including every radial layer.
    wallTemperatureProfile = null;
    multilayerLayerTemperatureProfiles = null;
    transientJouleThomson = Double.NaN;
    transientHeatCapacity = Double.NaN;
    steadyConsistencyCalibrated = false;
    equations.clearSteadyMomentumCorrection();

    if (initialAqueousFluid != null && !componentTransportEnabled) {
      throw new IllegalStateException("Initial film requires component transport before run()");
    }
    componentTransport = null;
    equations.setFiniteRateComponentSources(null);
    // Initialize sections
    initializeSections();

    // Run steady-state
    runSteadyState();

    if (initialWallTemperatureProfile != null) {
      if (initialWallTemperatureProfile.length != numberOfSections) {
        throw new IllegalStateException("Initial wall-temperature profile must match the initialized section count");
      }
      wallTemperatureProfile = initialWallTemperatureProfile.clone();
      initializeMultilayerLayerTemperaturesFromWallProfile(initialWallTemperatureProfile);
    }

    if (componentTransportEnabled) {
      if (initialAqueousFluid != null) {
        initializeAqueousInventory();
      }
      componentTransport = new TwoFluidComponentTransport(referenceFluid, sections, initialAqueousFluid);
      if (initialAqueousFluid != null) {
        lastComponentConservationReport = componentTransport.createReport(0.0, 0, componentConservationTolerance);
      }
    } else {
      componentTransport = null;
    }

    if (staggeredMomentum) {
      validateStaggeredConfiguration();
      staggeredStep = new StaggeredPipeStep(sections, additionalGasVolumeM3);
    }

    // Set up outlet stream
    updateOutletStream(true);
    steadyCalibrationInletFlow = getInletStream().getFlowRate("kg/sec");
    steadyCalibrationOutletPressure = outletPressure;

    setCalculationIdentifier(id);
  }

  /**
   * Obtain independent snapshots of the current accepted finite-volume sections.
   *
   * @return defensive section clones, including conservative state, geometry and closure diagnostics
   * @throws IllegalStateException if the pipe has not been initialized by run
   */
  public synchronized TwoFluidSection[] getSectionSnapshots() {
    if (sections == null || sections.length == 0) {
      throw new IllegalStateException("Call run() to initialize the pipe before requesting section snapshots");
    }
    TwoFluidSection[] snapshot = new TwoFluidSection[sections.length];
    for (int cell = 0; cell < sections.length; cell++) {
      snapshot[cell] = sections[cell].clone();
    }
    return snapshot;
  }

  /**
   * Enable transient pressure interpolation within the conservative fluxes of unsplit preparation.
   *
   * <p>
   * This couples the alternating cell-pressure mode using the selected temporal weight times each attempted step. It
   * changes only the experimental prepared candidate. It does not select a production transient solver, retain
   * face-velocity history, or qualify general hydrostatic balance or severe slugging.
   * </p>
   *
   * @param enabled whether to include pressure interpolation; default false
   */
  public synchronized void setUnsplitPressureInterpolationEnabled(boolean enabled) {
    unsplitPressureInterpolationEnabled = enabled;
  }

  /** @return whether pressure interpolation is enabled for unsplit preparation */
  public synchronized boolean isUnsplitPressureInterpolationEnabled() {
    return unsplitPressureInterpolationEnabled;
  }

  /**
   * Snapshot an anchored, frozen-composition SRK/PR density closure for isothermal unsplit qualification.
   *
   * <p>
   * One deep copy of the initialized inlet reference supplies a uniform composition for each conserved phase. Every
   * cell receives an independent copy of those phase templates, evaluated at its own accepted temperature and pressure
   * by the anchored density model. A constant specific-volume offset anchors the EOS response to the accepted cell
   * density, avoiding a density jump at handoff. Uniform frozen phase composition is required because this route does
   * not transport named components or perform transient phase equilibrium. An absent inventory whose legacy density is
   * zero receives an explicit constant 1 kg/m3 algebraic extension on the copied state only. That extension cannot
   * support accepted phase appearance or inflow.
   * </p>
   *
   * @return independent pressure-dependent phase-density closure
   * @throws IllegalStateException if initialization is absent, named component transport is active, or a flash fails
   * @throws IllegalArgumentException if an accepted phase has no supported EOS template
   */
  public synchronized AnchoredIsothermalDensityModel createUnsplitDensityModel() {
    TwoFluidSection[] snapshot = getSectionSnapshots();
    if (referenceFluid == null || componentTransportEnabled) {
      throw new IllegalStateException(
          "Frozen reference-phase densities require initialization without component transport");
    }
    SystemInterface[] fluids = new SystemInterface[snapshot.length];
    boolean[][] residualDensityExtension = new boolean[snapshot.length][3];
    SystemInterface frozenReference = SerializationUtils.clone(referenceFluid);
    for (int cell = 0; cell < snapshot.length; cell++) {
      double[] state = snapshot[cell].getStateVector();
      if (state[0] == 0.0 && snapshot[cell].getGasDensity() == 0.0) {
        snapshot[cell].setGasDensity(1.0);
        residualDensityExtension[cell][0] = true;
      }
      if (state[1] == 0.0 && snapshot[cell].getOilDensity() == 0.0) {
        snapshot[cell].setOilDensity(1.0);
        residualDensityExtension[cell][1] = true;
      }
      if (state[2] == 0.0 && snapshot[cell].getWaterDensity() == 0.0) {
        snapshot[cell].setWaterDensity(1.0);
        residualDensityExtension[cell][2] = true;
      }
      fluids[cell] = SerializationUtils.clone(frozenReference);
    }
    AnchoredIsothermalDensityModel model = new AnchoredIsothermalDensityModel(snapshot, fluids);
    for (int cell = 0; cell < snapshot.length; cell++) {
      for (int phase = 0; phase < 3; phase++) {
        if (residualDensityExtension[cell][phase] && model.hasPhase(cell, phase)) {
          throw new IllegalArgumentException("A reference flash cannot give physical availability to an algebraic "
              + "density extension in cell " + cell + ", phase " + phase);
        }
      }
    }
    return model;
  }

  /**
   * Prepare, but do not commit, an isothermal unsplit interval using frozen reference-phase EOS densities.
   *
   * @param dt requested interval in s
   * @param solver configured nonlinear solver with relative tolerance no greater than 1e-8
   * @return independently verified interval and exact accepted-substep transport ledgers
   * @throws IllegalArgumentException for invalid time, solver or unsupported phase EOS inputs
   * @throws IllegalStateException for unsupported pipe configuration or unsuccessful interval preparation
   */
  public synchronized PreparedInterval prepareUnsplitTransient(double dt, UnsplitTransientSolver solver) {
    validateUnsplitPreparation(dt, solver);
    return prepareUnsplitTransient(dt, solver, createUnsplitDensityModel());
  }

  /**
   * Prepare an independent unsplit candidate from the current pipe state without advancing the pipe.
   *
   * <p>
   * The operator is deeply copied, including its configured closures. Phase-flow inlet pressure follows the current
   * trial first cell; prescribed outlet pressure acts only at the external face. Phase-pressure consistency is retained
   * independently of Bestion stabilization. Legacy RK/IMEX/coupled-pressure settings are unchanged and do not
   * participate: on the copied operator the physical Bestion term is included at the common time level rather than
   * omitted for a separate implicit update. Viscosities, sound speeds and cell temperatures remain frozen.
   * </p>
   *
   * <p>
   * Success and failure both leave sections, clocks, identifiers, reports, trackers, result profiles and streams
   * unchanged. This method is a qualification/preparation interface; the separately selected unsplit runTransient route
   * owns publication within its narrower composition contract. In particular this preparation method does not publish
   * an inlet-composition outlet stream from unequal phase transports; accepted component composition and atomic stream
   * publication remain separate integration requirements. Caller-supplied density callbacks must be side-effect-free
   * and match accepted present-phase densities at the initial state.
   * </p>
   *
   * @param dt requested interval in s, with at most eight nonlinear halvings
   * @param solver configured nonlinear solver with relative tolerance no greater than 1e-8
   * @param densityModel pressure-dependent isothermal phase density closure
   * @return complete immutable candidate with defensive endpoints and exact integrated face/source transfers
   * @throws IllegalArgumentException for invalid time, solver, density or an inconsistent initial density closure
   * @throws IllegalStateException for unsupported configuration, missing phase composition or preparation failure
   */
  public synchronized PreparedInterval prepareUnsplitTransient(double dt, UnsplitTransientSolver solver,
      PhaseDensityModel densityModel) {
    return prepareUnsplitTransient(dt, dt, solver, densityModel);
  }

  /**
   * Prepare a complete pipe interval with a separate nominal time-step bound, without committing any pipe state.
   *
   * <p>
   * The accepted-substep budget is {@link #getMaximumTransientSubsteps()}; each nominal attempt allows at most eight
   * nonlinear halvings. Initial occupied volume must already match the cell area within 1e-8.
   * </p>
   *
   * @param dt complete requested interval in s
   * @param maximumTimeStep positive finite nominal step bound in s; rejected attempts can be subdivided further
   * @param solver configured nonlinear solver with relative tolerance no greater than 1e-8
   * @param densityModel side-effect-free isothermal phase-density closure matching the accepted state
   * @return immutable complete candidate and exact accepted-substep ledgers
   * @throws IllegalArgumentException for invalid inputs, excessive nominal steps or inconsistent initial densities
   * @throws IllegalStateException for unsupported configuration, missing phase composition or preparation failure
   * @see #prepareUnsplitTransient(double, UnsplitTransientSolver, PhaseDensityModel)
   */
  @SuppressFBWarnings(value = "IS2_INCONSISTENT_SYNC", justification = "This public preparation boundary is synchronized and snapshots the legacy slug toggle and tracker before detached trial execution")
  public synchronized PreparedInterval prepareUnsplitTransient(double dt, double maximumTimeStep,
      UnsplitTransientSolver solver, PhaseDensityModel densityModel) {
    validateUnsplitPreparation(dt, solver);
    if (densityModel == null || !(maximumTimeStep > 0.0) || !Double.isFinite(maximumTimeStep)) {
      throw new IllegalArgumentException("An unsplit density model and positive finite nominal time step are required");
    }
    TwoFluidSection[] snapshot = getSectionSnapshots();
    for (int cell = 0; cell < snapshot.length; cell++) {
      double[] state = snapshot[cell].getStateVector();
      double[] density = densityModel.calculate(cell, state.clone(), snapshot[cell].getPressure(), simulationTime);
      double[] acceptedDensity = {snapshot[cell].getGasDensity(), snapshot[cell].getOilDensity(),
          snapshot[cell].getWaterDensity()};
      if (density == null || density.length != 3) {
        throw new IllegalArgumentException("Density model must return gas, oil and water densities");
      }
      for (int phase = 0; phase < 3; phase++) {
        if (!(density[phase] > 0.0) || !Double.isFinite(density[phase])
            || state[phase] > 0.0 && (!(acceptedDensity[phase] > 0.0) || !Double.isFinite(acceptedDensity[phase])
                || Math.abs(density[phase] / acceptedDensity[phase] - 1.0) > 1.0e-8)) {
          throw new IllegalArgumentException(
              "Density closure does not match accepted cell " + cell + ", phase " + phase);
        }
      }
      double occupiedArea = 0.0;
      for (int phase = 0; phase < 3; phase++) {
        if (!Double.isFinite(state[phase]) || state[phase] < 0.0) {
          throw new IllegalArgumentException("Accepted phase inventories must be finite and nonnegative");
        }
        occupiedArea += state[phase] / density[phase];
      }
      if (!(snapshot[cell].getArea() > 0.0) || !Double.isFinite(occupiedArea)
          || Math.abs(occupiedArea / snapshot[cell].getArea() - 1.0) > 1.0e-8) {
        throw new IllegalArgumentException("Accepted volume closure is inconsistent in cell " + cell);
      }
    }
    TwoFluidConservationEquations trialEquations;
    synchronized (equations) {
      trialEquations = SerializationUtils.clone(equations);
    }
    LagrangianSlugTracker trialSlugTracker = null;
    if (enableSlugTracking && slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN) {
      if (lagrangianSlugTracker == null || !lagrangianSlugTracker.isConservativeFilmCouplingEnabled()) {
        throw new IllegalStateException("Conservative unsplit slug transport requires an initialized film tracker");
      }
      trialSlugTracker = SerializationUtils.clone(lagrangianSlugTracker);
      trialSlugTracker.setClosedBoundaries(inletBCType == BoundaryCondition.CLOSED,
          outletBCType == BoundaryCondition.CLOSED);
      trialEquations.setConservativeSlugs(trialSlugTracker.getSlugs());
    } else {
      trialEquations.setConservativeSlugs(null);
    }
    trialEquations.setIncludeEnergyEquation(false);
    trialEquations.setIncludeMassTransfer(false);
    trialEquations.setConsistentPhasePressureEnabled(true);
    trialEquations.setImplicitInterfacialPressure(false);
    trialEquations.getFluxCalculator().setCenteredPressureFluxEnabled(false);
    trialEquations.setClosedBoundaries(inletBCType == BoundaryCondition.CLOSED,
        outletBCType == BoundaryCondition.CLOSED);
    trialEquations.setOutletBoundaryState(outletBCType == BoundaryCondition.CONSTANT_PRESSURE
        && trialEquations.isOutletPhaseBackflowAllowed() && outletBoundaryFluid != null
            ? createPressureOutletFace(snapshot[snapshot.length - 1], SerializationUtils.clone(outletBoundaryFluid))
            : null);
    trialEquations.setInletBoundaryState(null);
    if (inletBCType != BoundaryCondition.CLOSED) {
      double flow = inletBCType == BoundaryCondition.CONSTANT_FLOW ? inletMassFlow
          : getInletStream().getFlowRate("kg/sec");
      if (!Double.isFinite(flow) || flow < 0.0) {
        throw new IllegalStateException("Unsplit preparation requires finite nonnegative prescribed inlet flow");
      }
      TwoFluidSection inletFace = createPrescribedInletFace(snapshot[0], flow,
          SerializationUtils.clone(getInletStream().getFluid()));
      if (flow > 0.0 && densityModel instanceof AnchoredIsothermalDensityModel) {
        AnchoredIsothermalDensityModel frozen = (AnchoredIsothermalDensityModel) densityModel;
        double[] inletState = inletFace.getStateVector();
        for (int phase = 0; phase < 3; phase++) {
          if (inletState[phase] > 0.0 && !frozen.hasPhase(0, phase)) {
            throw new IllegalStateException("Inlet phase has no frozen composition for phase " + phase);
          }
        }
      }
      trialEquations.setInletPhaseFlowBoundaryState(inletFace);
    }
    TwoFluidUnsplitIntegrator integrator = new TwoFluidUnsplitIntegrator(trialEquations, densityModel, solver, 8,
        getMaximumTransientSubsteps(), trialSlugTracker);
    integrator.setPressureInterpolationEnabled(unsplitPressureInterpolationEnabled);
    PreparedInterval interval = integrator.prepareInterval(snapshot, dx, dt, simulationTime, outletPressure,
        outletBCType == BoundaryCondition.CONSTANT_PRESSURE, 1.0e-8, maximumTimeStep);
    if (densityModel instanceof AnchoredIsothermalDensityModel) {
      AnchoredIsothermalDensityModel frozen = (AnchoredIsothermalDensityModel) densityModel;
      for (PreparedStep step : interval.getSubsteps()) {
        TwoFluidSection[] endpoint = step.getEndpointSections();
        double[][] faces = step.getEvaluation().getPhaseMassFaceFluxes();
        for (int cell = 0; cell < endpoint.length; cell++) {
          double[] state = endpoint[cell].getStateVector();
          for (int phase = 0; phase < 3; phase++) {
            if (!frozen.hasPhase(cell, phase)
                && (state[phase] > 0.0 || faces[cell][phase] > 0.0 || faces[cell + 1][phase] < 0.0)) {
              throw new IllegalStateException(
                  "Prepared phase appearance or inflow has no frozen composition in cell " + cell + ", phase " + phase);
            }
          }
        }
      }
    }
    return interval;
  }

  /** Validate the bounded isothermal preparation contract before any trial callback or state change. */
  private void validateUnsplitPreparation(double dt, UnsplitTransientSolver solver) {
    if (!Double.isFinite(dt) || dt <= 0.0 || !Double.isFinite(simulationTime + dt)
        || simulationTime + dt <= simulationTime || solver == null || solver.getRelativeTolerance() > 1.0e-8) {
      throw new IllegalArgumentException(
          "Unsplit preparation requires finite advancing time and solver tolerance <= 1e-8");
    }
    if (sections == null || sections.length == 0 || referenceFluid == null) {
      throw new IllegalStateException("Call run() to initialize the pipe before unsplit preparation");
    }
    if (componentTransportEnabled || includeEnergyEquation || includeMassTransfer || enableHeatTransfer
        || directElectricalHeatingPowerPerMeter != 0.0 || upstreamCompressibleVolume != null
        || enableSlugTracking && slugTrackingMode != SlugTrackingMode.CONSERVATIVE_LAGRANGIAN
        || equations.isStiffBubbleDragEnabled()
        || equations.isConservativeSlugForceIntegrationEnabled()
            && (!enableSlugTracking || slugTrackingMode != SlugTrackingMode.CONSERVATIVE_LAGRANGIAN)
        || equations.isRusanovInternalFluxEnabled()) {
      throw new IllegalStateException("Unsplit preparation requires isothermal flow without component/phase transfer, "
          + "heat, unowned slug geometry, upstream volume, two-sided Rusanov transport or unsupported stiff sources");
    }
    if (!(inletBCType == BoundaryCondition.CLOSED || inletBCType == BoundaryCondition.STREAM_CONNECTED
        || inletBCType == BoundaryCondition.CONSTANT_FLOW && inletMassFlowSet)
        || !(outletBCType == BoundaryCondition.CLOSED || outletBCType == BoundaryCondition.CONSTANT_PRESSURE)) {
      throw new IllegalStateException(
          "Unsplit preparation supports a phase-flow or closed inlet and pressure or closed outlet");
    }
  }

  /**
   * Run transient simulation for specified time step.
   *
   * <p>
   * The default legacy route retains completed substeps on an incomplete interval. When no substep is accepted, the
   * connected outlet retains its previously published fluid. Selecting a complete transaction, conservative energy
   * recovery or an experimental unsplit solver instead leaves the entire accepted interval unchanged on failure.
   * </p>
   *
   * @param dt Requested time step (s)
   * @param id Calculation identifier
   * @throws IllegalArgumentException if {@code dt} is not positive and finite
   * @throws IllegalStateException if initialization is missing, the requested interval cannot be completed, or the
   * positive-flow outlet thermodynamic state cannot be initialized; the balance report and clocks retain only accepted
   * substeps
   */
  @Override
  public synchronized void runTransient(double dt, UUID id) {
    validateOutletTakeoffCompatibility();
    useReceivingSeparatorPressure();
    SystemInterface chokedFeed = readFeedChoke();
    if (staggeredMomentum) {
      warnIfOutletFlowWasChanged();
      validateStaggeredConfiguration();
    }
    warnIfClosedBoundaryWithoutCompressiblePressure();
    if (useConservativeEnergyRecovery) {
      validateConservativeEnergyConfiguration();
    }
    if (transactionalTransientEnabled || useConservativeEnergyRecovery || unsplitTransientSolver != null) {
      runTransactionalTransient(dt, id);
      publishFeedChokeFlow(chokedFeed, id);
      return;
    }
    TwoFluidMassBalanceReport previousReport = lastMassBalanceReport;
    try {
      runTransientCandidate(dt, id, 0.0);
    } finally {
      // This route keeps the sub-steps it accepted before a failure, so they belong to the balance too.
      if (lastMassBalanceReport != null && lastMassBalanceReport != previousReport) {
        addToProcessStepBalance(lastMassBalanceReport);
      }
    }
    publishFeedChokeFlow(chokedFeed, id);
  }

  /**
   * Adds one transient call to the balance of the outer process step.
   *
   * <p>
   * The calls of one outer step follow each other, so the sum has the initial inventory of the first call, the final
   * inventory of the last call, and the added boundary and source masses of all calls. A call outside a process step is
   * an outer step of its own.
   * </p>
   *
   * @param report mass balance of the call
   */
  private void addToProcessStepBalance(TwoFluidMassBalanceReport report) {
    boolean firstCall = !processStepOpen || processStepMassBalanceReport == null;
    processStepMassBalanceReport = firstCall ? report
        : aggregateMassReports(Arrays.asList(processStepMassBalanceReport, report));
  }

  /** {@inheritDoc} */
  @Override
  public synchronized void processStepStarted() {
    processStepOpen = true;
    processStepMassBalanceReport = null;
  }

  /** {@inheritDoc} */
  @Override
  public synchronized void processStepEnded() {
    processStepOpen = false;
  }

  /**
   * Log a warning (once per pipe) when a boundary is closed but pressure is still rebuilt from the steady
   * friction/gravity profile.
   *
   * <p>
   * With the default pressure split, the transient step reconstructs the pressure profile from steady friction and
   * gravity anchored at the open or stream-connected boundary. Mass then accumulates behind a closed outlet while the
   * pressure stays flat (a 400 m, 12 inch line receiving 300 t/h gained 8 % mass in 10 s with no pressure rise).
   * Shut-in, line-packing and HIPPS studies need the compressible pressure response of
   * {@link #setEnableCoupledPressureMomentum(boolean)}; with it the same case rises by about 20 bar.
   * </p>
   */
  private void warnIfClosedBoundaryWithoutCompressiblePressure() {
    if (closedBoundaryPressureWarningLogged || coupledPressureMomentumEnabled) {
      return;
    }
    if (inletBCType == BoundaryCondition.CLOSED || outletBCType == BoundaryCondition.CLOSED) {
      closedBoundaryPressureWarningLogged = true;
      logger.warn("{}: CLOSED boundary needs setEnableCoupledPressureMomentum(true) for line packing", getName());
    }
  }

  /**
   * Select experimental recovery of common pressure and temperature from transported total energy and fixed volume.
   * Enable before run(); named-component transport is enabled automatically. Each transient interval is staged on a
   * private copy and published only after complete success. The supported initial route is coupled Euler with simple
   * wall heat transfer, without slug tracking, finite-rate film transfer, upstream volumes or an unsplit solver.
   * Independently transported phase compositions are never replaced by an equilibrium VU flash. Joule-Thomson and
   * latent contributions are represented by EOS energy and enthalpy transport, rather than added again as sources.
   *
   * @param enabled true to select conservative thermodynamic recovery; default false
   * @throws IllegalStateException if changing the energy owner after cell initialization
   */
  public synchronized void setUseConservativeEnergyRecovery(boolean enabled) {
    if (sections != null && enabled != useConservativeEnergyRecovery) {
      throw new IllegalStateException("Select the energy recovery owner before run(), or use "
          + "prepareConservativeEnergyTransientFromSteadyState() on a converged, unadvanced steady state");
    }
    if (enabled) {
      setComponentTransportEnabled(true);
    }
    useConservativeEnergyRecovery = enabled;
    lastConservativeEnergyReport = null;
  }

  /**
   * Prepare an accepted steady state for conservative-energy transient simulation without rerunning the steady solve.
   *
   * <p>
   * This controlled handoff retains the converged pressure, temperature, holdup, phase velocity and conservative
   * section fields. It initializes named-component inventories directly from those accepted phase inventories and
   * selects the supported coupled-Euler transient configuration. The operation is allowed only before any transient
   * time has advanced. Unsupported optional models and boundary combinations fail before the pipe state is changed.
   * </p>
   *
   * <p>
   * Calling this method on an already prepared pipe is idempotent as long as its supported configuration has not been
   * changed. This is the post-steady counterpart to selecting {@link #setUseConservativeEnergyRecovery(boolean)} before
   * {@link #run(UUID)}.
   * </p>
   *
   * @throws IllegalStateException if no converged steady state exists, transient time has advanced, or the initialized
   * pipe uses an unsupported conservative-energy configuration
   */
  public synchronized void prepareConservativeEnergyTransientFromSteadyState() {
    if (sections == null || referenceFluid == null) {
      throw new IllegalStateException("Conservative-energy handoff requires an initialized steady state");
    }
    if (!isSteadyStateConverged()) {
      throw new IllegalStateException("Conservative-energy handoff requires a converged steady state");
    }
    if (simulationTime != 0.0 || time != 0.0 || timeIntegrator.getCurrentTime() != 0.0) {
      throw new IllegalStateException("Conservative-energy handoff is only available before transient time advances");
    }
    if (useConservativeEnergyRecovery) {
      validateConservativeEnergyConfiguration();
      return;
    }
    validateConservativeEnergyCompatibility();

    TwoFluidComponentTransport initializedTransport = componentTransport;
    if (initializedTransport == null) {
      initializedTransport = TwoFluidComponentTransport.fromAcceptedSteadyState(referenceFluid, sections,
          initialAqueousFluid);
    }

    setIncludeEnergyEquation(true);
    setComponentTransportEnabled(true);
    componentTransport = initializedTransport;
    setTimeIntegrationMethod(TimeIntegrator.Method.EULER);
    setEnableSlugTracking(false);
    setEnableCoupledPressureMomentum(true);
    useConservativeEnergyRecovery = true;
    lastConservativeEnergyReport = null;
    lastThermalEnergyBalanceReport = null;
    validateConservativeEnergyConfiguration();
  }

  /** @return whether conservative thermodynamic recovery owns transient temperature */
  public synchronized boolean isUseConservativeEnergyRecovery() {
    return useConservativeEnergyRecovery;
  }

  /** @return accepted conservative total-energy audit, or null when the legacy thermal owner is selected */
  public TwoFluidConservativeEnergyReport getLastConservativeEnergyReport() {
    return lastConservativeEnergyReport;
  }

  /** Reject unsupported combinations before evaluating a conservative interval. */
  private void validateConservativeEnergyConfiguration() {
    if (!includeEnergyEquation || !componentTransportEnabled || !coupledPressureMomentumEnabled
        || timeIntegrator.getMethod() != TimeIntegrator.Method.EULER || enableSlugTracking) {
      throw new IllegalStateException(
          "Conservative energy recovery requires coupled Euler, energy and component transport with slug tracking "
              + "disabled");
    }
    validateConservativeEnergyCompatibility();
  }

  /** Reject optional-model and boundary combinations unsupported by conservative thermodynamic recovery. */
  private void validateConservativeEnergyCompatibility() {
    if (nonEquilibriumFilmTransfer != null || useMultilayerThermalModel || upstreamCompressibleVolume != null
        || unsplitTransientSolver != null || equations.isConservativeSlugForceIntegrationEnabled()
        || equations.isStiffBubbleDragEnabled()) {
      throw new IllegalStateException("Conservative energy recovery does not support a multilayer, film, "
          + "upstream-volume, unsplit or split-force model");
    }
    if (equations.isOutletPhaseBackflowAllowed() && outletBoundaryFluid == null) {
      throw new IllegalStateException(componentOutletBackflowUnsupportedMessage());
    }
    if (outletBoundaryFluid != null && outletBCType != BoundaryCondition.CONSTANT_PRESSURE) {
      throw new IllegalStateException("An outlet boundary fluid requires a constant-pressure outlet");
    }
    validateOutletTakeoffCompatibility();
    if (!(inletBCType == BoundaryCondition.CLOSED || inletBCType == BoundaryCondition.STREAM_CONNECTED
        || inletBCType == BoundaryCondition.CONSTANT_FLOW && inletMassFlowSet
        || inletBCType == BoundaryCondition.CONSTANT_PRESSURE && inletPressureSet)
        || !(outletBCType == BoundaryCondition.CLOSED || outletBCType == BoundaryCondition.CONSTANT_PRESSURE)) {
      throw new IllegalStateException("Conservative energy recovery supports a phase-flow, pressure-face or closed "
          + "inlet and a pressure-face or closed outlet");
    }
  }

  /** Reject a phase-selective outlet unless pressure traction has an explicit constant-pressure owner. */
  private void validateOutletTakeoffCompatibility() {
    if (equations.isGasOnlyOutletTakeoffEnabled() && outletBCType != BoundaryCondition.CONSTANT_PRESSURE) {
      throw new IllegalStateException("Gas-only outlet takeoff requires a constant-pressure outlet");
    }
  }

  /**
   * Reject pressure-projection inflow when no external gas state owns the added mass and energy.
   *
   * @param outletCorrectionKg signed gas, oil and water pressure-correction transfers; positive is outflow
   */
  void validateGasOnlyOutletCorrectionDonor(double[] outletCorrectionKg) {
    if (!equations.isGasOnlyOutletTakeoffEnabled() || outletBoundaryFluid != null) {
      return;
    }
    if (outletCorrectionKg == null || outletCorrectionKg.length != 3) {
      throw new IllegalArgumentException("Outlet pressure correction must provide gas, oil and water transfers");
    }
    if (outletCorrectionKg[0] < 0.0) {
      throw new IllegalStateException("Gas-only outlet pressure correction attempted gas inflow without an external "
          + "thermodynamic donor; configure setOutletBoundaryFluid(...) before repressurization");
    }
  }

  /**
   * Complete the disappearance of phases whose transported inventory is below one molecule in a cell.
   *
   * <p>
   * The component transport moves the sub-molecular inventory to the dominant phase of the cell. This method applies
   * the same transfer to the hydrodynamic state: the vanished phase's mass and momentum per length are added to the
   * receiver and set to exactly zero, so cell mass, momentum and total energy are unchanged. Without this step an
   * equilibrium relaxation toward an absent phase leaves a geometrically decaying, eventually subnormal inventory whose
   * volume fraction underflows and stops the conservative endpoint recovery.
   * </p>
   *
   * @param sourceMassKg accepted gas, oil and water interphase source ledger in kg, updated in place
   */
  private void completePhaseDisappearance(double[] sourceMassKg) {
    double[][] transferKg = componentTransport.absorbSubmolecularPhases();
    for (int cell = 0; cell < numberOfSections; cell++) {
      int receiver = -1;
      for (int phase = 0; phase < 3; phase++) {
        if (transferKg[cell][phase] > 0.0) {
          receiver = phase;
        }
      }
      if (receiver < 0) {
        continue;
      }
      double[] state = sections[cell].getStateVector();
      for (int phase = 0; phase < 3; phase++) {
        if (transferKg[cell][phase] < 0.0) {
          state[receiver] += state[phase];
          state[receiver + 3] += state[phase + 3];
          state[phase] = 0.0;
          state[phase + 3] = 0.0;
        }
        sourceMassKg[phase] += transferKg[cell][phase];
      }
      sections[cell].setStateVector(state);
    }
  }

  /** Recover the EOS state at each actual transported gas, oil and aqueous composition. */
  private void recoverConservativeThermodynamics() {
    for (int cell = 0; cell < numberOfSections; cell++) {
      recoverConservativeCell(cell);
    }
  }

  /**
   * Recover one cell without changing its conserved inventories.
   *
   * @param cell physical cell index
   */
  private void recoverConservativeCell(int cell) {
    TwoFluidSection section = sections[cell];
    SystemInterface[] phaseStates = new SystemInterface[3];
    double[] state = section.getStateVector();
    for (int phase = 0; phase < 3; phase++) {
      if (state[phase] > 0.0) {
        phaseStates[phase] = componentTransport.createPhaseState(cell, phase, referenceFluid, section.getPressure(),
            section.getTemperature());
      }
    }
    ConservativeThermodynamicRecovery.recover(section, phaseStates).applyTo(section);
    updateThermalRiskFlags(cell, section.getTemperature());
  }

  /** @return integrated conservative total internal plus kinetic energy in J */
  private double integratedConservativeEnergy() {
    double energy = 0.0;
    if (sections != null) {
      for (TwoFluidSection section : sections) {
        energy += section.getEnergyPerLength() * section.getLength();
      }
    }
    return energy;
  }

  /** @return physical cell lengths in m for accepted face transfer bookkeeping */
  private double[] sectionLengthsForEnergy() {
    double[] lengths = new double[numberOfSections];
    for (int cell = 0; cell < numberOfSections; cell++) {
      lengths[cell] = sections[cell].getLength();
    }
    return lengths;
  }

  /**
   * Build phase total enthalpy donors for the acoustic correction's accepted mass transfers.
   *
   * @param donors frozen thermodynamic cell states
   * @return gas, oil and aqueous specific total enthalpies in J/kg
   */
  private static double[][] phaseTotalEnthalpies(TwoFluidSection[] donors) {
    double[][] enthalpies = new double[donors.length][3];
    for (int cell = 0; cell < donors.length; cell++) {
      TwoFluidSection section = donors[cell];
      enthalpies[cell][0] = section.getGasEnthalpy() + 0.5 * Math.pow(section.getGasVelocity(), 2);
      enthalpies[cell][1] = section.getOilEnthalpy() + 0.5 * Math.pow(section.getOilVelocity(), 2);
      enthalpies[cell][2] = section.getWaterEnthalpy() + 0.5 * Math.pow(section.getWaterVelocity(), 2);
    }
    return enthalpies;
  }

  /** @return maximum relative occupied-volume and published-state energy reconstruction residuals */
  private double[] conservativeRecoveryResiduals() {
    double volumeResidual = 0.0;
    double energyResidual = 0.0;
    for (TwoFluidSection section : sections) {
      double[] state = section.getStateVector();
      double[] density = {section.getGasDensity(), section.getOilDensity(), section.getWaterDensity()};
      double[] enthalpy = {section.getGasEnthalpy(), section.getOilEnthalpy(), section.getWaterEnthalpy()};
      double occupied = 0.0;
      double energy = 0.0;
      for (int phase = 0; phase < 3; phase++) {
        if (state[phase] > 0.0) {
          occupied += state[phase] / density[phase];
          energy += state[phase] * (enthalpy[phase] - section.getPressure() / density[phase])
              + 0.5 * state[phase + 3] * state[phase + 3] / state[phase];
        }
      }
      volumeResidual = Math.max(volumeResidual, Math.abs(occupied / section.getArea() - 1.0));
      double scale = Math.max(1.0, Math.max(Math.abs(state[6]),
          (state[0] + state[1] + state[2]) * section.getMixtureHeatCapacity() * section.getTemperature()));
      energyResidual = Math.max(energyResidual, Math.abs(energy - state[6]) / scale);
    }
    return new double[] {volumeResidual, energyResidual};
  }

  /**
   * Apply simple-wall heat once to the conservative energy. The existing backward-Euler two-node heat model uses
   * locally evaluated Cv for its linearized fluid capacity; a subsequent EOS solve publishes the actual temperature.
   * The same heat is removed from the wall node. No sensible advection, JT, latent or gravity source is added here.
   *
   * @param dt accepted hydrodynamic step in s
   * @param phaseMassFaceFluxes accepted phase mass face fluxes in kg/s
   * @return net heat added to fluid including direct electrical heating, in J
   */
  private double advanceConservativeWallHeat(double dt, double[][] phaseMassFaceFluxes) {
    boolean wallExchange = enableHeatTransfer && (heatTransferCoefficient > 0.0 || heatTransferProfile != null);
    if (!wallExchange && directElectricalHeatingPowerPerMeter == 0.0) {
      return 0.0;
    }
    if (wallTemperatureProfile == null || wallTemperatureProfile.length != numberOfSections) {
      wallTemperatureProfile = new double[numberOfSections];
      for (int cell = 0; cell < numberOfSections; cell++) {
        wallTemperatureProfile[cell] = sections[cell].getTemperature();
      }
    }
    double outerDiameter = diameter + 2.0 * wallThickness;
    double wallCapacity = Math.PI * (outerDiameter * outerDiameter - diameter * diameter) / 4.0 * wallDensity
        * wallHeatCapacity;
    double totalHeatJ = 0.0;
    for (int cell = 0; cell < numberOfSections; cell++) {
      TwoFluidSection section = sections[cell];
      double ambient = surfaceTemperatureProfile != null && cell < surfaceTemperatureProfile.length
          ? surfaceTemperatureProfile[cell]
          : surfaceTemperature;
      double[] split = wallExchange ? wallFilmSplit(cell, section, phaseMassFaceFluxes, outerDiameter) : new double[2];
      double fluidCapacity = (section.getGasMassPerLength() + section.getOilMassPerLength()
          + section.getWaterMassPerLength()) * section.getMixtureHeatCapacity();
      double[] temperatures = advanceSimpleWallThermalState(section.getTemperature(), wallTemperatureProfile[cell],
          ambient, fluidCapacity, wallCapacity, split[0] * Math.PI * diameter, split[1] * Math.PI * outerDiameter,
          directElectricalHeatingPowerPerMeter, dt);
      double heatPerLength = fluidCapacity * (temperatures[0] - section.getTemperature());
      if (!Double.isFinite(heatPerLength) || !Double.isFinite(temperatures[1])) {
        throw new IllegalStateException("Nonfinite conservative wall heat exchange");
      }
      section.setEnergyPerLength(section.getEnergyPerLength() + heatPerLength);
      wallTemperatureProfile[cell] = temperatures[1];
      recoverConservativeCell(cell);
      updateThermalRiskFlags(cell, section.getTemperature());
      totalHeatJ += heatPerLength * section.getLength();
    }
    return totalHeatJ;
  }

  /**
   * Enable complete-interval rollback for the legacy transient route.
   *
   * <p>
   * The pipe and its serializable model graph are evaluated on a private copy. A failed call preserves accepted cells,
   * component/thermal/slug state, diagnostics, histories, clocks and connected streams. On success the connected inlet
   * and outlet objects retain their identity; callers holding a model returned by a submodel getter must reacquire it
   * after acceptance. Copying adds memory and runtime cost. This is an exception transaction, not a guarantee of
   * concurrent access through unsynchronized getters or arbitrary user-defined stream callbacks. The supported concrete
   * fluid phases are SRK, PR, SRK-CPA, SRK-CPAs and ideal gas; other EOS helpers and pipe subclasses require a separate
   * snapshot/commit contract and are rejected before evaluation.
   * </p>
   *
   * @param enabled true to stage the entire interval; default false preserves legacy partial-interval behavior
   */
  public synchronized void setTransactionalTransientEnabled(boolean enabled) {
    transactionalTransientEnabled = enabled;
  }

  /** @return whether complete-interval staging is selected for the legacy transient route */
  public synchronized boolean isTransactionalTransientEnabled() {
    return transactionalTransientEnabled;
  }

  /**
   * Select the experimental frozen-phase unsplit route for subsequent {@link #runTransient(double, UUID)} calls.
   *
   * <p>
   * Every call is a complete-interval transaction. The selected solver is defensively copied. Density branches and
   * phase compositions are frozen on the first accepted call and retained across later calls until {@link #run(UUID)}
   * reinitializes the pipe. Each phase's composition must be spatially uniform and match the prescribed inlet within
   * 1e-10 in component mass fraction. Changing composition, energy/phase transfer, slug tracking, upstream storage and
   * Signed phase outlet transfers require {@link #setOutletBoundaryFluid(SystemInterface)}. Boundary inflow keeps its
   * sign in the phase ledger and uses that donor, while the downstream stream publishes only positive phase exports.
   * Selection does not establish experimental flow qualification.
   * </p>
   *
   * @param solver nonlinear solver with tolerance no greater than 1e-8, or null to restore the legacy route
   * @param maximumTimeStep positive finite nominal unsplit step bound in s; ignored when solver is null
   * @throws IllegalArgumentException for an invalid bound or insufficient solver tolerance
   */
  public synchronized void setUnsplitTransientSolver(UnsplitTransientSolver solver, double maximumTimeStep) {
    if (solver == null) {
      unsplitTransientSolver = null;
      unsplitMaximumTimeStep = 0.0;
      return;
    }
    if (!(maximumTimeStep > 0.0) || !Double.isFinite(maximumTimeStep) || solver.getRelativeTolerance() > 1.0e-8) {
      throw new IllegalArgumentException("Unsplit selection requires a positive finite step and tolerance <= 1e-8");
    }
    unsplitTransientSolver = SerializationUtils.clone(solver);
    unsplitMaximumTimeStep = maximumTimeStep;
  }

  /** @return defensive solver configuration, or null when the legacy route is selected */
  public synchronized UnsplitTransientSolver getUnsplitTransientSolver() {
    return unsplitTransientSolver == null ? null : SerializationUtils.clone(unsplitTransientSolver);
  }

  /** @return nominal unsplit time-step bound in s, or zero when the legacy route is selected */
  public synchronized double getUnsplitMaximumTimeStep() {
    return unsplitMaximumTimeStep;
  }

  /**
   * Advance one complete transient interval on a detached graph without changing this pipe.
   *
   * <p>
   * This is the prepare phase used by network coordinators. The returned token is bound to this exact pipe state and
   * becomes stale if any live pipe configuration or state changes before acceptance.
   * </p>
   *
   * @param dt requested interval in seconds
   * @param id calculation identifier
   * @return owner-bound candidate that exposes only immutable balance reports and candidate time
   * @throws IllegalArgumentException if the interval cannot advance both finite clocks
   * @throws IllegalStateException if initialization or transactional serialization support is missing
   */
  public synchronized TransientCandidate prepareTransientCandidate(double dt, UUID id) {
    return prepareTransientCandidate(dt, id, 1);
  }

  /**
   * Advance one detached candidate through an integer number of equal subcycles.
   *
   * <p>
   * The candidate remains one outer-interval transaction: no subcycle is published to the live pipe. Boundary states
   * remain frozen for the outer interval, while mass, component, thermal-energy, and conservative-energy reports are
   * accumulated across all completed subcycles. A value of one follows the original single-interval path exactly.
   * </p>
   *
   * @param dt requested outer interval in seconds
   * @param id calculation identifier
   * @param subcycles positive number of equal detached subcycles
   * @return owner-bound candidate covering the complete outer interval
   * @throws IllegalArgumentException if subcycles is not positive or the subcycle interval cannot advance finite clocks
   * @throws IllegalStateException if initialization or transactional serialization support is missing
   */
  public synchronized TransientCandidate prepareTransientCandidate(double dt, UUID id, int subcycles) {
    return prepareTransientCandidateInternal(dt, id, Double.NaN, Double.NaN, null, null, false, subcycles);
  }

  /**
   * Advance one detached candidate with trial pressure boundaries without changing the live pipe.
   *
   * <p>
   * This overload exists for algebraic network coordinators that evaluate several junction-pressure trials from one
   * accepted pipe state. Boundary pressures and optional thermodynamic donor fluids are applied only to the detached
   * candidate. The owner remains byte-identical until the returned token is accepted. A non-null inlet fluid overrides
   * the candidate's isolated pressure reservoir and is retained on acceptance; the connected live inlet-stream object
   * and its fluid are not replaced. A null inlet fluid retains the previously configured reservoir or connected feed.
   * </p>
   *
   * @param dt requested interval in seconds
   * @param id calculation identifier
   * @param inletPressurePa trial inlet pressure in Pa
   * @param outletPressurePa trial outlet pressure in Pa
   * @param inletBoundaryFluid optional inlet thermodynamic donor, or {@code null} to retain the configured inlet fluid
   * @param outletBoundaryFluid optional reversed-outlet donor, or {@code null} to retain the configured donor
   * @return owner-bound candidate evaluated with the supplied detached boundaries
   * @throws IllegalArgumentException if either pressure is non-positive or non-finite
   * @throws IllegalStateException if initialization or transactional serialization support is missing
   */
  public synchronized TransientCandidate prepareTransientCandidate(double dt, UUID id, double inletPressurePa,
      double outletPressurePa, SystemInterface inletBoundaryFluid, SystemInterface outletBoundaryFluid) {
    return prepareTransientCandidate(dt, id, inletPressurePa, outletPressurePa, inletBoundaryFluid, outletBoundaryFluid,
        1);
  }

  /**
   * Advance one detached, fixed-boundary candidate through equal subcycles.
   *
   * <p>
   * Trial pressures and donor fluids are frozen over the complete outer interval. The returned token contains one
   * aggregate conservative ledger and can be accepted or rejected only as a whole.
   * </p>
   *
   * @param dt requested outer interval in seconds
   * @param id calculation identifier
   * @param inletPressurePa trial inlet pressure in Pa
   * @param outletPressurePa trial outlet pressure in Pa
   * @param inletBoundaryFluid optional inlet thermodynamic donor, or {@code null}
   * @param outletBoundaryFluid optional reversed-outlet donor, or {@code null}
   * @param subcycles positive number of equal detached subcycles
   * @return owner-bound candidate covering the complete outer interval
   * @throws IllegalArgumentException if pressures or subcycles are invalid
   * @throws IllegalStateException if initialization or transactional serialization support is missing
   */
  public synchronized TransientCandidate prepareTransientCandidate(double dt, UUID id, double inletPressurePa,
      double outletPressurePa, SystemInterface inletBoundaryFluid, SystemInterface outletBoundaryFluid, int subcycles) {
    if (!Double.isFinite(inletPressurePa) || inletPressurePa <= 0.0 || !Double.isFinite(outletPressurePa)
        || outletPressurePa <= 0.0) {
      throw new IllegalArgumentException("Detached candidate pressures must be positive and finite");
    }
    validateOptionalTransactionalFluid(inletBoundaryFluid);
    validateOptionalTransactionalFluid(outletBoundaryFluid);
    return prepareTransientCandidateInternal(dt, id, inletPressurePa, outletPressurePa, inletBoundaryFluid,
        outletBoundaryFluid, true, subcycles);
  }

  /**
   * Prepare a candidate with either the accepted live boundaries or detached trial boundaries.
   *
   * @param dt requested interval in seconds
   * @param id calculation identifier
   * @param inletPressurePa detached inlet pressure in Pa
   * @param outletPressurePa detached outlet pressure in Pa
   * @param inletBoundaryFluid optional detached inlet fluid
   * @param outletBoundaryFluid optional detached outlet donor
   * @param useDetachedBoundaries true to apply the detached boundary configuration
   * @param subcycles positive number of equal detached subcycles
   * @return owner-bound transient candidate
   */
  private TransientCandidate prepareTransientCandidateInternal(double dt, UUID id, double inletPressurePa,
      double outletPressurePa, SystemInterface inletBoundaryFluid, SystemInterface outletBoundaryFluid,
      boolean useDetachedBoundaries, int subcycles) {
    validateOutletTakeoffCompatibility();
    if (useConservativeEnergyRecovery) {
      validateConservativeEnergyConfiguration();
    }
    if (getClass() != TwoFluidPipe.class) {
      throw new IllegalStateException("Transactional transient simulation requires a concrete TwoFluidPipe; "
          + "subclasses need an explicit snapshot and commit contract");
    }
    if (subcycles < 1) {
      throw new IllegalArgumentException("Transient candidate subcycles must be positive");
    }
    double subcycleInterval = dt / subcycles;
    if (!Double.isFinite(dt) || dt <= 0.0 || !Double.isFinite(subcycleInterval) || subcycleInterval <= 0.0
        || !Double.isFinite(simulationTime + dt) || simulationTime + dt <= simulationTime || !Double.isFinite(time + dt)
        || time + dt <= time) {
      throw new IllegalArgumentException("Transient time step must advance both finite clocks");
    }
    if (sections == null || sections.length == 0 || inStream == null || outStream == null) {
      throw new IllegalStateException("Call run() before transactional transient simulation");
    }
    if (inStream == outStream) {
      throw new IllegalStateException("Transactional publication requires distinct inlet and outlet streams");
    }
    validateTransactionalFluid(referenceFluid);
    validateTransactionalFluid(inStream.getFluid());
    byte[] baseState = SerializationUtils.serialize(this);
    TwoFluidPipe candidate = SerializationUtils.deserialize(baseState);
    if (useDetachedBoundaries) {
      candidate.inletBCType = BoundaryCondition.CONSTANT_PRESSURE;
      candidate.outletBCType = BoundaryCondition.CONSTANT_PRESSURE;
      candidate.setInletPressure(inletPressurePa);
      candidate.setOutletPressure(outletPressurePa);
      if (inletBoundaryFluid != null) {
        SystemInterface detachedInletFluid = SerializationUtils.clone(inletBoundaryFluid);
        detachedInletFluid.setPressure(inletPressurePa, "Pa");
        if (!candidate.useConservativeEnergyRecovery) {
          new ThermodynamicOperations(detachedInletFluid).TPflash();
        }
        candidate.inStream.setFluid(detachedInletFluid);
        candidate.inletBoundaryFluid = detachedInletFluid;
      }
      if (outletBoundaryFluid != null) {
        SystemInterface detachedOutletFluid = SerializationUtils.clone(outletBoundaryFluid);
        detachedOutletFluid.setPressure(outletPressurePa, "Pa");
        new ThermodynamicOperations(detachedOutletFluid).TPflash();
        candidate.setOutletBoundaryFluid(detachedOutletFluid);
      }
    }
    // Section cloning preserves the configured transient oil/water detector and accepted closure result.
    candidate.sections = getSectionSnapshots();
    // Java serialization omits this adaptive history; a candidate must retain it.
    candidate.adaptiveDtFactor = adaptiveDtFactor;
    candidate.runDetachedSubcycles(subcycleInterval, subcycles, id);
    if (upstreamCompressibleVolume != null) {
      upstreamCompressibleVolume.validateCandidateConfiguration(candidate.upstreamCompressibleVolume);
    }
    if (thermalCalculator != null) {
      thermalCalculator.validateCandidateConfiguration(candidate.thermalCalculator);
    }
    return new TransientCandidate(this, candidate, baseState);
  }

  /** Run detached subcycles and replace per-subcycle diagnostics with one outer-interval ledger. */
  private void runDetachedSubcycles(double subcycleInterval, int subcycles, UUID id) {
    if (subcycles == 1) {
      if (unsplitTransientSolver == null) {
        runTransientCandidate(subcycleInterval, id, 0.0);
      } else {
        runUnsplitTransientCandidate(subcycleInterval, id);
      }
      return;
    }
    int componentHistorySize = componentConservationReports.size();
    List<TwoFluidMassBalanceReport> massReports = new ArrayList<TwoFluidMassBalanceReport>(subcycles);
    List<TwoFluidComponentConservationReport> componentReports = new ArrayList<TwoFluidComponentConservationReport>(
        subcycles);
    List<TwoFluidConservativeEnergyReport> conservativeEnergyReports = new ArrayList<TwoFluidConservativeEnergyReport>(
        subcycles);
    List<TwoFluidThermalEnergyBalanceReport> thermalEnergyReports = new ArrayList<TwoFluidThermalEnergyBalanceReport>(
        subcycles);
    for (int subcycle = 0; subcycle < subcycles; subcycle++) {
      if (unsplitTransientSolver == null) {
        runTransientCandidate(subcycleInterval, id, subcycle * subcycleInterval);
      } else {
        runUnsplitTransientCandidate(subcycleInterval, id);
      }
      massReports.add(lastMassBalanceReport);
      componentReports.add(lastComponentConservationReport);
      conservativeEnergyReports.add(lastConservativeEnergyReport);
      thermalEnergyReports.add(lastThermalEnergyBalanceReport);
    }
    lastMassBalanceReport = aggregateMassReports(massReports);
    if (staggeredMomentum) {
      // The downstream stream and cycle history must cover the same window as the mass ledger.
      updateOutletStream();
    }
    lastComponentConservationReport = aggregateComponentReports(componentReports);
    lastConservativeEnergyReport = aggregateConservativeEnergyReports(conservativeEnergyReports);
    lastThermalEnergyBalanceReport = aggregateThermalEnergyReports(thermalEnergyReports);
    if (storeComponentConservationHistory && lastComponentConservationReport != null) {
      while (componentConservationReports.size() > componentHistorySize) {
        componentConservationReports.remove(componentConservationReports.size() - 1);
        componentConservationTimes.remove(componentConservationTimes.size() - 1);
      }
      componentConservationReports.add(lastComponentConservationReport);
      componentConservationTimes.add(simulationTime);
    }
  }

  /** Combine phase-mass reports from contiguous detached subcycles. */
  private static TwoFluidMassBalanceReport aggregateMassReports(List<TwoFluidMassBalanceReport> reports) {
    TwoFluidMassBalanceReport first = reports.get(0);
    TwoFluidMassBalanceReport last = reports.get(reports.size() - 1);
    double elapsed = 0.0;
    int acceptedSubsteps = 0;
    int rejected = 0;
    long evaluations = 0;
    double[] initial = massPhaseValues(first, true);
    double[] finalMass = massPhaseValues(last, false);
    double[] inlet = new double[3];
    double[] outlet = new double[3];
    double[] source = new double[3];
    for (TwoFluidMassBalanceReport report : reports) {
      if (report == null) {
        throw new IllegalStateException("A detached subcycle returned no mass-balance report");
      }
      elapsed += report.getElapsedTimeSeconds();
      acceptedSubsteps = Math.addExact(acceptedSubsteps, report.getAcceptedSubsteps());
      rejected = rejected < 0 || report.getRejectedAttempts() < 0 ? -1
          : Math.addExact(rejected, report.getRejectedAttempts());
      evaluations = evaluations < 0 || report.getModelEvaluations() < 0 ? -1
          : Math.addExact(evaluations, report.getModelEvaluations());
      for (int phase = 0; phase < 3; phase++) {
        TwoFluidMassBalanceReport.Phase identity = massPhase(phase);
        inlet[phase] += report.getInletMassKg(identity);
        outlet[phase] += report.getOutletMassKg(identity);
        source[phase] += report.getSourceMassKg(identity);
      }
    }
    return new TwoFluidMassBalanceReport(elapsed, acceptedSubsteps, initial, finalMass, inlet, outlet, source, rejected,
        evaluations);
  }

  /** Extract gas, oil, and water inventory from one mass report. */
  private static double[] massPhaseValues(TwoFluidMassBalanceReport report, boolean initial) {
    if (report == null) {
      throw new IllegalStateException("A detached subcycle returned no mass-balance report");
    }
    double[] values = new double[3];
    for (int phase = 0; phase < values.length; phase++) {
      TwoFluidMassBalanceReport.Phase identity = massPhase(phase);
      values[phase] = initial ? report.getInitialMassKg(identity) : report.getFinalMassKg(identity);
    }
    return values;
  }

  /** Map a hydrodynamic phase index to the mass-report identity. */
  private static TwoFluidMassBalanceReport.Phase massPhase(int phase) {
    switch (phase) {
    case 0:
      return TwoFluidMassBalanceReport.Phase.GAS;
    case 1:
      return TwoFluidMassBalanceReport.Phase.OIL;
    case 2:
      return TwoFluidMassBalanceReport.Phase.WATER;
    default:
      throw new IllegalArgumentException("Hydrodynamic phase index must be 0, 1, or 2");
    }
  }

  /** Combine component ledgers while retaining the final profiles and phase inventories. */
  private TwoFluidComponentConservationReport aggregateComponentReports(
      List<TwoFluidComponentConservationReport> reports) {
    TwoFluidComponentConservationReport first = reports.get(0);
    if (first == null) {
      requireConsistentNullReports(reports, "component-conservation");
      return null;
    }
    TwoFluidComponentConservationReport last = reports.get(reports.size() - 1);
    String[] names = first.getComponentNames();
    int count = names.length;
    double elapsed = 0.0;
    int acceptedSubsteps = 0;
    double[][] inletPhase = new double[3][count];
    double[][] outletPhase = new double[3][count];
    double[][] transfer = new double[3][count];
    double maximumTransferResidual = 0.0;
    double minimumFraction = Double.POSITIVE_INFINITY;
    double maximumFraction = Double.NEGATIVE_INFINITY;
    double maximumFractionSumError = 0.0;
    double maximumSynchronizationError = 0.0;
    double latentHeat = 0.0;
    boolean converged = true;
    for (TwoFluidComponentConservationReport report : reports) {
      if (report == null || !Arrays.equals(names, report.getComponentNames())) {
        throw new IllegalStateException("Detached subcycles returned inconsistent component ledgers");
      }
      elapsed += report.getElapsedTimeSeconds();
      acceptedSubsteps = Math.addExact(acceptedSubsteps, report.getAcceptedSubsteps());
      converged &= report.isConverged();
      minimumFraction = Math.min(minimumFraction, report.getMinimumMassFraction());
      maximumFraction = Math.max(maximumFraction, report.getMaximumMassFraction());
      maximumFractionSumError = Math.max(maximumFractionSumError, report.getMaximumMassFractionSumError());
      maximumSynchronizationError = Math.max(maximumSynchronizationError,
          report.getMaximumPhaseMassSynchronizationErrorKg());
      maximumTransferResidual = Math.max(maximumTransferResidual, report.getMaximumInterphaseTransferResidualKg());
      latentHeat += report.getInterphaseLatentHeatEnergyJ();
      for (int phase = 0; phase < 3; phase++) {
        TwoFluidComponentConservationReport.Phase identity = componentPhase(phase);
        addValues(inletPhase[phase], report.getInletBoundaryMassKg(identity));
        addValues(outletPhase[phase], report.getOutletBoundaryMassKg(identity));
        for (int component = 0; component < count; component++) {
          transfer[phase][component] += report.getInterphaseTransferKg(identity, names[component]);
        }
      }
    }
    double[] initial = first.getInitialInventoryKg();
    double[] finalMass = last.getFinalInventoryKg();
    double[] inlet = sumPhaseValues(inletPhase);
    double[] outlet = sumPhaseValues(outletPhase);
    double[] residual = new double[count];
    double[] relative = new double[count];
    double maximumRelative = 0.0;
    double synchronizationScale = 0.0;
    double transferScale = 1.0e-12;
    for (int component = 0; component < count; component++) {
      residual[component] = finalMass[component] - initial[component] - inlet[component] + outlet[component];
      double scale = Math.max(Math.abs(initial[component]), Math.abs(finalMass[component]));
      scale = Math.max(scale, Math.abs(inlet[component]));
      scale = Math.max(scale, Math.abs(outlet[component]));
      scale = Math.max(scale, 1.0e-12);
      relative[component] = residual[component] / scale;
      maximumRelative = Math.max(maximumRelative, Math.abs(relative[component]));
      synchronizationScale += finalMass[component];
      double transferResidual = transfer[0][component] + transfer[1][component] + transfer[2][component];
      maximumTransferResidual = Math.max(maximumTransferResidual, Math.abs(transferResidual));
      for (int phase = 0; phase < 3; phase++) {
        transferScale = Math.max(transferScale, Math.abs(transfer[phase][component]));
      }
    }
    double[][] finalPhase = new double[3][count];
    double[][][] profiles = new double[3][][];
    for (int phase = 0; phase < 3; phase++) {
      TwoFluidComponentConservationReport.Phase identity = componentPhase(phase);
      profiles[phase] = last.getPhaseMassFractionProfile(identity);
      for (int component = 0; component < count; component++) {
        finalPhase[phase][component] = last.getFinalPhaseInventoryKg(identity, names[component]);
      }
    }
    converged &= maximumRelative <= componentConservationTolerance;
    converged &= maximumTransferResidual <= componentConservationTolerance * transferScale;
    converged &= minimumFraction >= -componentConservationTolerance;
    converged &= maximumFraction <= 1.0 + componentConservationTolerance;
    converged &= maximumFractionSumError <= componentConservationTolerance;
    synchronizationScale = Math.max(1.0e-12, synchronizationScale);
    converged &= maximumSynchronizationError <= componentConservationTolerance * synchronizationScale;
    String message = converged ? "Detached component subcycles converged over the outer interval"
        : "Detached component subcycle aggregate failed conservation or boundedness checks";
    return new TwoFluidComponentConservationReport(elapsed, acceptedSubsteps, names, initial, finalMass, inlet, outlet,
        residual, relative, maximumRelative, finalPhase, transfer, maximumTransferResidual, profiles, minimumFraction,
        maximumFraction, maximumFractionSumError, maximumSynchronizationError, latentHeat, inletPhase, outletPhase,
        converged, message);
  }

  /** Map a hydrodynamic phase index to the component-report identity. */
  private static TwoFluidComponentConservationReport.Phase componentPhase(int phase) {
    switch (phase) {
    case 0:
      return TwoFluidComponentConservationReport.Phase.GAS;
    case 1:
      return TwoFluidComponentConservationReport.Phase.OIL;
    case 2:
      return TwoFluidComponentConservationReport.Phase.WATER;
    default:
      throw new IllegalArgumentException("Hydrodynamic phase index must be 0, 1, or 2");
    }
  }

  /** Combine conservative-energy ledgers from contiguous detached subcycles. */
  private static TwoFluidConservativeEnergyReport aggregateConservativeEnergyReports(
      List<TwoFluidConservativeEnergyReport> reports) {
    TwoFluidConservativeEnergyReport first = reports.get(0);
    if (first == null) {
      requireConsistentNullReports(reports, "conservative-energy");
      return null;
    }
    TwoFluidConservativeEnergyReport last = reports.get(reports.size() - 1);
    double elapsed = 0.0;
    double[] inletPhase = new double[3];
    double[] outletPhase = new double[3];
    double gravity = 0.0;
    double wallHeat = 0.0;
    double maximumVolumeResidual = 0.0;
    double maximumThermodynamicResidual = 0.0;
    for (TwoFluidConservativeEnergyReport report : reports) {
      if (report == null) {
        throw new IllegalStateException("Detached subcycles returned inconsistent conservative-energy ledgers");
      }
      elapsed += report.getElapsedTimeSeconds();
      addValues(inletPhase, report.getInletPhaseAdvectedEnergyJ());
      addValues(outletPhase, report.getOutletPhaseAdvectedEnergyJ());
      gravity += report.getGravitationalWorkJ();
      wallHeat += report.getWallHeatToFluidJ();
      maximumVolumeResidual = Math.max(maximumVolumeResidual, report.getMaxRelativeVolumeResidual());
      maximumThermodynamicResidual = Math.max(maximumThermodynamicResidual,
          report.getMaxRelativeThermodynamicEnergyResidual());
    }
    double inlet = sumValues(inletPhase);
    double outlet = sumValues(outletPhase);
    return new TwoFluidConservativeEnergyReport(elapsed, first.getInitialEnergyJ(), last.getFinalEnergyJ(), inlet,
        outlet, inletPhase, outletPhase, gravity, wallHeat, maximumVolumeResidual, maximumThermodynamicResidual);
  }

  /** Combine thermal-energy ledgers from contiguous detached subcycles. */
  private static TwoFluidThermalEnergyBalanceReport aggregateThermalEnergyReports(
      List<TwoFluidThermalEnergyBalanceReport> reports) {
    TwoFluidThermalEnergyBalanceReport first = reports.get(0);
    if (first == null) {
      requireConsistentNullReports(reports, "thermal-energy");
      return null;
    }
    double elapsed = 0.0;
    int acceptedSubsteps = 0;
    double fluid = 0.0;
    double wall = 0.0;
    double advection = 0.0;
    double jouleThomson = 0.0;
    double latent = 0.0;
    double ambient = 0.0;
    double electrical = 0.0;
    for (TwoFluidThermalEnergyBalanceReport report : reports) {
      if (report == null) {
        throw new IllegalStateException("Detached subcycles returned inconsistent thermal-energy ledgers");
      }
      elapsed += report.getElapsedTimeSeconds();
      acceptedSubsteps = Math.addExact(acceptedSubsteps, report.getAcceptedSubsteps());
      fluid += report.getFluidEnergyChangeJ();
      wall += report.getWallEnergyChangeJ();
      advection += report.getSensibleAdvectionEnergyJ();
      jouleThomson += report.getJouleThomsonEnergyJ();
      latent += report.getLatentHeatEnergyJ();
      ambient += report.getAmbientHeatLossJ();
      electrical += report.getDirectElectricalHeatingEnergyJ();
    }
    return new TwoFluidThermalEnergyBalanceReport(elapsed, acceptedSubsteps, fluid, wall, advection, jouleThomson,
        latent, ambient, electrical);
  }

  /** Require every optional subcycle report to be absent when the first report is absent. */
  private static void requireConsistentNullReports(List<?> reports, String reportName) {
    for (Object report : reports) {
      if (report != null) {
        throw new IllegalStateException("Detached subcycles returned inconsistent " + reportName + " ledgers");
      }
    }
  }

  /** Add one same-length vector into another. */
  private static void addValues(double[] target, double[] values) {
    if (target.length != values.length) {
      throw new IllegalStateException("Detached subcycle ledger dimensions changed");
    }
    for (int index = 0; index < target.length; index++) {
      target[index] += values[index];
    }
  }

  /** Sum phase-by-component values into a component vector. */
  private static double[] sumPhaseValues(double[][] values) {
    double[] totals = new double[values[0].length];
    for (double[] phaseValues : values) {
      addValues(totals, phaseValues);
    }
    return totals;
  }

  /** Sum one vector. */
  private static double sumValues(double[] values) {
    double total = 0.0;
    for (double value : values) {
      total += value;
    }
    return total;
  }

  /** Validate one optional detached-boundary thermodynamic fluid. */
  private static void validateOptionalTransactionalFluid(SystemInterface fluid) {
    if (fluid != null) {
      validateTransactionalFluid(fluid);
    }
  }

  /**
   * Validate that a prepared candidate can still be accepted without changing either state.
   *
   * @param token candidate returned by {@link #prepareTransientCandidate(double, UUID)}
   * @throws IllegalArgumentException if the token belongs to another pipe
   * @throws IllegalStateException if it was reused or the live pipe changed after preparation
   */
  public synchronized void validateTransientCandidate(TransientCandidate token) {
    if (token == null) {
      throw new IllegalArgumentException("Transient candidate cannot be null");
    }
    if (token.owner != this) {
      throw new IllegalArgumentException("Transient candidate belongs to another pipe");
    }
    if (token.state != TransientCandidate.State.PREPARED) {
      throw new IllegalStateException("Transient candidate has already been consumed");
    }
    if (!Arrays.equals(token.baseState, SerializationUtils.serialize(this))) {
      throw new IllegalStateException("Transient candidate is stale because the live pipe changed after preparation");
    }
    if (upstreamCompressibleVolume != null) {
      upstreamCompressibleVolume.validateCandidateConfiguration(token.candidate.upstreamCompressibleVolume);
    }
    if (thermalCalculator != null) {
      thermalCalculator.validateCandidateConfiguration(token.candidate.thermalCalculator);
    }
  }

  /**
   * Atomically publish one validated detached candidate while retaining connected stream and storage identities.
   *
   * @param token candidate returned by {@link #prepareTransientCandidate(double, UUID)}
   * @throws IllegalArgumentException if the token belongs to another pipe
   * @throws IllegalStateException if the candidate is stale or already consumed
   */
  public synchronized void acceptTransientCandidate(TransientCandidate token) {
    validateTransientCandidate(token);
    TwoFluidPipe candidate = token.candidate;
    SystemInterface acceptedOutletFluid = outStream.getFluid();
    try {
      outStream.setFluid(candidate.outStream.getFluid());
    } catch (RuntimeException publicationFailure) {
      try {
        outStream.setFluid(acceptedOutletFluid);
      } catch (RuntimeException rollbackFailure) {
        publicationFailure.addSuppressed(rollbackFailure);
      }
      throw publicationFailure;
    }
    if (upstreamCompressibleVolume != null) {
      upstreamCompressibleVolume.acceptCandidateState(candidate.upstreamCompressibleVolume);
      candidate.upstreamCompressibleVolume = upstreamCompressibleVolume;
    }
    if (thermalCalculator != null) {
      thermalCalculator.acceptCandidateState(candidate.thermalCalculator);
      candidate.thermalCalculator = thermalCalculator;
    }
    installTransientCandidate(candidate);
    addToProcessStepBalance(lastMassBalanceReport);
    token.state = TransientCandidate.State.ACCEPTED;
    token.acceptedState = SerializationUtils.serialize(this);
  }

  /**
   * Restore the accepted pipe-owned state recorded before an immediately preceding candidate acceptance.
   *
   * <p>
   * This compensation hook exists for higher-level coordinators that accept several prevalidated pipes. Rollback is
   * refused if the pipe changed after acceptance, preventing an old token from overwriting newer work.
   * </p>
   *
   * @param token candidate previously accepted by this pipe
   * @throws IllegalArgumentException if the token belongs to another pipe
   * @throws IllegalStateException if the token is not accepted or the accepted pipe state changed
   */
  public synchronized void rollbackTransientCandidate(TransientCandidate token) {
    if (token == null || token.owner != this) {
      throw new IllegalArgumentException("Transient candidate belongs to another pipe");
    }
    if (token.state != TransientCandidate.State.ACCEPTED) {
      throw new IllegalStateException("Only an accepted transient candidate can be rolled back");
    }
    if (!Arrays.equals(token.acceptedState, SerializationUtils.serialize(this))) {
      throw new IllegalStateException("Accepted pipe changed before transient candidate rollback");
    }
    TwoFluidPipe base = SerializationUtils.deserialize(token.baseState);
    if (upstreamCompressibleVolume != null) {
      upstreamCompressibleVolume.validateCandidateConfiguration(base.upstreamCompressibleVolume);
    }
    if (thermalCalculator != null) {
      thermalCalculator.validateCandidateConfiguration(base.thermalCalculator);
    }
    SystemInterface acceptedOutletFluid = outStream.getFluid();
    try {
      outStream.setFluid(base.outStream.getFluid());
    } catch (RuntimeException publicationFailure) {
      try {
        outStream.setFluid(acceptedOutletFluid);
      } catch (RuntimeException rollbackFailure) {
        publicationFailure.addSuppressed(rollbackFailure);
      }
      throw publicationFailure;
    }
    if (upstreamCompressibleVolume != null) {
      upstreamCompressibleVolume.acceptCandidateState(base.upstreamCompressibleVolume);
      base.upstreamCompressibleVolume = upstreamCompressibleVolume;
    }
    if (thermalCalculator != null) {
      thermalCalculator.acceptCandidateState(base.thermalCalculator);
      base.thermalCalculator = thermalCalculator;
    }
    installTransientCandidate(base);
    processStepMassBalanceReport = base.processStepMassBalanceReport;
    token.state = TransientCandidate.State.ROLLED_BACK;
  }

  /** Evaluate on a detached graph, then publish only a completely accepted interval. */
  private void runTransactionalTransient(double dt, UUID id) {
    acceptTransientCandidate(prepareTransientCandidate(dt, id));
  }

  /** Restrict serialized thermodynamic evaluation to phases with supported cache reconstruction. */
  private static void validateTransactionalFluid(SystemInterface fluid) {
    if (fluid == null) {
      throw new IllegalStateException("Transactional transient simulation requires an initialized fluid");
    }
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      Class<?> type = fluid.getPhase(phase).getClass();
      if (type != neqsim.thermo.phase.PhaseSrkEos.class && type != neqsim.thermo.phase.PhasePrEos.class
          && type != neqsim.thermo.phase.PhaseSrkCPA.class && type != neqsim.thermo.phase.PhaseSrkCPAs.class
          && type != neqsim.thermo.phase.PhaseIdealGas.class) {
        throw new IllegalStateException("Transactional transient simulation does not support phase " + type.getName());
      }
    }
  }

  /** Advance the selected frozen-phase route entirely on a private complete-pipe candidate. */
  private void runUnsplitTransientCandidate(double dt, UUID id) {
    validateUnsplitPreparation(dt, unsplitTransientSolver);
    TwoFluidSection[] initial = getSectionSnapshots();
    if (unsplitDensityModel == null) {
      unsplitDensityModel = createUnsplitDensityModel();
      unsplitReferenceSections = getSectionSnapshots();
    }
    PreparedInterval interval = prepareUnsplitTransient(dt, unsplitMaximumTimeStep, unsplitTransientSolver,
        unsplitDensityModel);
    TwoFluidUnsplitPublication publication = TwoFluidUnsplitPublication.prepare(interval, initial, simulationTime, dt,
        1.0e-8);
    TwoFluidSection[] endpoint = publication.getEndpointSections();
    TwoFluidSection outlet = endpoint[endpoint.length - 1];
    double pressure = outletBCType == BoundaryCondition.CONSTANT_PRESSURE ? outletPressure : outlet.getPressure();
    SystemInterface outletFluid = publication.createOutletFluid(referenceFluid,
        inletBCType == BoundaryCondition.CLOSED ? null : getInletStream().getFluid(), outletBoundaryFluid,
        unsplitReferenceSections, pressure, outlet.getTemperature());
    double elapsed = publication.getElapsedTimeSeconds();
    double integratorEnd = timeIntegrator.getCurrentTime() + elapsed;
    if (!Double.isFinite(time + elapsed) || !(time + elapsed > time) || !Double.isFinite(integratorEnd)
        || !(integratorEnd > timeIntegrator.getCurrentTime())) {
      throw new IllegalStateException("Accepted unsplit interval cannot advance every finite clock");
    }
    // Classification changes diagnostics only. Do not apply legacy primitive recovery to a strict endpoint.
    for (TwoFluidSection section : endpoint) {
      flowRegimeDetector.classify(section);
    }
    LagrangianSlugTracker acceptedSlugTracker = interval.getAcceptedSlugTracker();
    if (acceptedSlugTracker != null) {
      lagrangianSlugTracker = acceptedSlugTracker;
      equations.setConservativeSlugs(lagrangianSlugTracker.getSlugs());
    }
    beginIntervalPressureEnvelope(false);
    sections = endpoint;
    clearSevereSluggingSystemClassification();
    lastMassBalanceReport = new TwoFluidMassBalanceReport(elapsed, publication.getAcceptedSubsteps(),
        publication.getInitialMassKg(), publication.getFinalMassKg(), publication.getInletMassKg(),
        publication.getOutletMassKg(), publication.getSourceMassKg(), publication.getRejectedAttempts(),
        publication.getModelEvaluations());
    lastThermalEnergyBalanceReport = null;
    lastComponentConservationReport = null;
    isTransientMode = true;
    currentStep = Math.addExact(currentStep, publication.getAcceptedSubsteps());
    simulationTime = publication.getEndTimeSeconds();
    time += elapsed;
    timeIntegrator.setCurrentTime(integratorEnd);
    observeIntervalPressureEnvelope(simulationTime);
    outStream.setFluid(outletFluid);
    updateResultArrays();
    calcIdentifier = id;
  }

  /** Install only pipe-owned fields; external equipment connections retain their identity. */
  private void installTransientCandidate(TwoFluidPipe candidate) {
    transientOutletBackflowClamped = candidate.transientOutletBackflowClamped;
    implicitInterfacialPressureCoupling = candidate.implicitInterfacialPressureCoupling;
    coupledPressureMomentumEnabled = candidate.coupledPressureMomentumEnabled;
    coupledPressureMomentumExplicit = candidate.coupledPressureMomentumExplicit;
    transientCoupledPressureMomentumFailureDetected = candidate.transientCoupledPressureMomentumFailureDetected;
    transientCoupledPressureMomentumCorrectionLimited = candidate.transientCoupledPressureMomentumCorrectionLimited;
    transientPressureLimitCount = candidate.transientPressureLimitCount;
    transientVelocityLimiterRejections = candidate.getTransientVelocityLimiterRejectionCount();
    firstTransientPressureLimitTime = candidate.firstTransientPressureLimitTime;
    minimumTransientPressureDamping = candidate.minimumTransientPressureDamping;
    transientCoupledPressureMomentumRejectedSubsteps = candidate.transientCoupledPressureMomentumRejectedSubsteps;
    transientCoupledPressureMomentumFailureDiagnostic = candidate.transientCoupledPressureMomentumFailureDiagnostic;
    upstreamCompressibleVolume = candidate.upstreamCompressibleVolume;
    staggeredMomentum = candidate.staggeredMomentum;
    additionalGasVolumeM3 = candidate.additionalGasVolumeM3;
    staggeredStep = candidate.staggeredStep;
    publishedOutletFlow = candidate.publishedOutletFlow;
    accumulateSevereSluggingHistory = candidate.accumulateSevereSluggingHistory;
    flowLoadHistoryEnabled = candidate.flowLoadHistoryEnabled;
    flowLoadHistoryInterval = candidate.flowLoadHistoryInterval;
    length = candidate.length;
    diameter = candidate.diameter;
    roughness = candidate.roughness;
    numberOfSections = candidate.numberOfSections;
    elevationProfile = candidate.elevationProfile;
    cellFaceElevationProfile = candidate.cellFaceElevationProfile;
    sections = candidate.sections;
    dx = candidate.dx;
    sectionLengths = candidate.sectionLengths;
    simulationTime = candidate.simulationTime;
    maximumTransientSubsteps = candidate.maximumTransientSubsteps;
    maxSimulationTime = candidate.maxSimulationTime;
    cflNumber = candidate.cflNumber;
    equations = candidate.equations;
    unsplitPressureInterpolationEnabled = candidate.unsplitPressureInterpolationEnabled;
    transactionalTransientEnabled = candidate.transactionalTransientEnabled;
    useConservativeEnergyRecovery = candidate.useConservativeEnergyRecovery;
    lastConservativeEnergyReport = candidate.lastConservativeEnergyReport;
    unsplitTransientSolver = candidate.unsplitTransientSolver;
    unsplitMaximumTimeStep = candidate.unsplitMaximumTimeStep;
    unsplitDensityModel = candidate.unsplitDensityModel;
    unsplitReferenceSections = candidate.unsplitReferenceSections;
    sharedSlugForceBalanceEnabled = candidate.sharedSlugForceBalanceEnabled;
    sharedSlugForceBalance = candidate.sharedSlugForceBalance;
    slugUnitClosureEnabled = candidate.slugUnitClosureEnabled;
    slugUnitModel = candidate.slugUnitModel;
    timeIntegrator = candidate.timeIntegrator;
    flowRegimeDetector = candidate.flowRegimeDetector;
    accumulationTracker = candidate.accumulationTracker;
    slugTracker = candidate.slugTracker;
    lagrangianSlugTracker = candidate.lagrangianSlugTracker;
    slugTrackingMode = candidate.slugTrackingMode;
    inletBCType = candidate.inletBCType;
    outletPressure = candidate.outletPressure;
    outletPressureSet = candidate.outletPressureSet;
    outletBoundaryFluid = candidate.outletBoundaryFluid;
    outletBCType = candidate.outletBCType;
    inletBoundaryFluid = candidate.inletBoundaryFluid;
    activeInletBoundaryFluid = candidate.activeInletBoundaryFluid;
    pressureInletReservoirCache = null;
    pressureInletReservoirCachePressure = Double.NaN;
    pressureInletFlashCount = candidate.pressureInletFlashCount;
    inletPressure = candidate.inletPressure;
    inletPressureSet = candidate.inletPressureSet;
    inletMassFlow = candidate.inletMassFlow;
    inletMassFlowSet = candidate.inletMassFlowSet;
    includeEnergyEquation = candidate.includeEnergyEquation;
    includeMassTransfer = candidate.includeMassTransfer;
    nonEquilibriumFilmTransfer = candidate.nonEquilibriumFilmTransfer;
    hydrocarbonPoolTransfer = candidate.hydrocarbonPoolTransfer;
    lastHydrocarbonPoolTransferResult = candidate.lastHydrocarbonPoolTransferResult;
    filmInterphaseTransfer = candidate.filmInterphaseTransfer;
    lastFilmInterphaseTransferResult = candidate.lastFilmInterphaseTransferResult;
    initialAqueousFluid = candidate.initialAqueousFluid;
    initialAqueousHoldup = candidate.initialAqueousHoldup;
    enableHeatTransfer = candidate.enableHeatTransfer;
    surfaceTemperature = candidate.surfaceTemperature;
    heatTransferCoefficient = candidate.heatTransferCoefficient;
    stagnantInnerHeatTransferCoefficient = candidate.stagnantInnerHeatTransferCoefficient;
    heatTransferProfile = candidate.heatTransferProfile;
    surfaceTemperatureProfile = candidate.surfaceTemperatureProfile;
    wallThickness = candidate.wallThickness;
    wallDensity = candidate.wallDensity;
    wallHeatCapacity = candidate.wallHeatCapacity;
    physicalWallFilmSplit = candidate.physicalWallFilmSplit;
    wallTemperatureProfile = candidate.wallTemperatureProfile;
    initialWallTemperatureProfile = candidate.initialWallTemperatureProfile;
    soilThermalResistance = candidate.soilThermalResistance;
    directElectricalHeatingPowerPerMeter = candidate.directElectricalHeatingPowerPerMeter;
    thermalCalculator = candidate.thermalCalculator;
    multilayerLayerTemperatureProfiles = candidate.multilayerLayerTemperatureProfiles;
    useMultilayerThermalModel = candidate.useMultilayerThermalModel;
    enableJouleThomson = candidate.enableJouleThomson;
    hydrateFormationTemperature = candidate.hydrateFormationTemperature;
    waxAppearanceTemperature = candidate.waxAppearanceTemperature;
    localLossKFactors = candidate.localLossKFactors;
    equivalentLengthFittings = candidate.equivalentLengthFittings;
    numberOf90DegreeBends = candidate.numberOf90DegreeBends;
    numberOf45DegreeBends = candidate.numberOf45DegreeBends;
    inletLossCoefficient = candidate.inletLossCoefficient;
    outletLossCoefficient = candidate.outletLossCoefficient;
    hydrateRiskSections = candidate.hydrateRiskSections;
    waxRiskSections = candidate.waxRiskSections;
    insulationType = candidate.insulationType;
    enableSlugTracking = candidate.enableSlugTracking;
    outletSlugCount = candidate.outletSlugCount;
    totalSlugVolumeAtOutlet = candidate.totalSlugVolumeAtOutlet;
    lastSlugArrivalTime = candidate.lastSlugArrivalTime;
    maxSlugLengthAtOutlet = candidate.maxSlugLengthAtOutlet;
    maxSlugVolumeAtOutlet = candidate.maxSlugVolumeAtOutlet;
    countedOutletSlugs = candidate.countedOutletSlugs;
    olgaModelType = candidate.olgaModelType;
    minimumLiquidHoldup = candidate.minimumLiquidHoldup;
    minimumSlipFactor = candidate.minimumSlipFactor;
    useAdaptiveMinimumOnly = candidate.useAdaptiveMinimumOnly;
    enforceMinimumSlip = candidate.enforceMinimumSlip;
    liquidHoldupMultiplier = candidate.liquidHoldupMultiplier;
    minimumFilmThickness = candidate.minimumFilmThickness;
    annularEntrainmentFraction = candidate.annularEntrainmentFraction;
    enableAnnularFilmModel = candidate.enableAnnularFilmModel;
    enableTerrainTracking = candidate.enableTerrainTracking;
    terrainSlugCriticalHoldup = candidate.terrainSlugCriticalHoldup;
    liquidFallbackCoefficient = candidate.liquidFallbackCoefficient;
    enableSevereSlugModel = candidate.enableSevereSlugModel;
    useOLGAFlowRegimeMap = candidate.useOLGAFlowRegimeMap;
    flowRegimeHysteresis = candidate.flowRegimeHysteresis;
    thermodynamicUpdateInterval = candidate.thermodynamicUpdateInterval;
    frozenCompositionDensityUpdate = candidate.frozenCompositionDensityUpdate;
    ssUnderRelaxation = candidate.ssUnderRelaxation;
    ssFlashInterval = candidate.ssFlashInterval;
    ssMaxWallClockTime = candidate.ssMaxWallClockTime;
    useSeparatedFrictionModel = candidate.useSeparatedFrictionModel;
    useFlowingDensityAnnularFriction = candidate.useFlowingDensityAnnularFriction;
    useStreamPhaseSplit = candidate.useStreamPhaseSplit;
    splitFeed = null;
    steadyConsistentTransient = candidate.steadyConsistentTransient;
    steadyConsistencyCalibrated = candidate.steadyConsistencyCalibrated;
    steadyCalibrationInletFlow = candidate.steadyCalibrationInletFlow;
    steadyCalibrationOutletPressure = candidate.steadyCalibrationOutletPressure;
    transientJouleThomson = candidate.transientJouleThomson;
    transientHeatCapacity = candidate.transientHeatCapacity;
    ssWallClockLimited = candidate.ssWallClockLimited;
    ssPressureFloorLimited = candidate.ssPressureFloorLimited;
    ssIterationsUsed = candidate.ssIterationsUsed;
    ssMaxIterations = candidate.ssMaxIterations;
    ssConverged = candidate.ssConverged;
    steadyStateConvergenceReport = candidate.steadyStateConvergenceReport;
    currentStep = candidate.currentStep;
    enableAdaptiveTimestepping = candidate.enableAdaptiveTimestepping;
    adaptiveMaxPressure = candidate.adaptiveMaxPressure;
    adaptiveMaxPressureChangeRatio = candidate.adaptiveMaxPressureChangeRatio;
    adaptiveDtFactor = candidate.adaptiveDtFactor;
    isTransientMode = candidate.isTransientMode;
    transientIntervalIncomplete = candidate.transientIntervalIncomplete;
    lastMassBalanceReport = candidate.lastMassBalanceReport;
    lastThermalEnergyBalanceReport = candidate.lastThermalEnergyBalanceReport;
    componentTransportEnabled = candidate.componentTransportEnabled;
    componentConservationTolerance = candidate.componentConservationTolerance;
    storeComponentConservationHistory = candidate.storeComponentConservationHistory;
    componentTransport = candidate.componentTransport;
    lastComponentConservationReport = candidate.lastComponentConservationReport;
    componentConservationReports = candidate.componentConservationReports;
    componentConservationTimes = candidate.componentConservationTimes;
    pressureProfile = candidate.pressureProfile;
    lastIntervalPeakPressurePa = candidate.lastIntervalPeakPressurePa;
    lastIntervalPeakPressureTimeS = candidate.lastIntervalPeakPressureTimeS;
    lastIntervalPeakInletFacePressurePa = candidate.lastIntervalPeakInletFacePressurePa;
    lastIntervalPeakInletFacePressureTimeS = candidate.lastIntervalPeakInletFacePressureTimeS;
    lastIntervalPeakSubstepResolved = candidate.lastIntervalPeakSubstepResolved;
    temperatureProfile = candidate.temperatureProfile;
    liquidHoldupProfile = candidate.liquidHoldupProfile;
    gasVelocityProfile = candidate.gasVelocityProfile;
    liquidVelocityProfile = candidate.liquidVelocityProfile;
    referenceFluid = candidate.referenceFluid;
    time = candidate.time;
    calcIdentifier = candidate.calcIdentifier;
  }

  /**
   * Execute the numerical route on its owning graph.
   *
   * @param dt subinterval duration in seconds
   * @param id calculation identifier
   * @param intervalOffset elapsed time within the outer interval, for contiguous cycle measurements
   */
  private void runTransientCandidate(double dt, UUID id, double intervalOffset) {
    if (useConservativeEnergyRecovery) {
      validateConservativeEnergyConfiguration();
    }
    if (equations.isConservativeSlugForceIntegrationEnabled()
        && (slugTrackingMode != SlugTrackingMode.CONSERVATIVE_LAGRANGIAN || !sharedSlugForceBalanceEnabled
            || equations.isStiffBubbleDragEnabled())) {
      throw new IllegalStateException(
          "Subcell forces require conservative tracking, shared slug forces and disabled stiff bubble drag");
    }
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Transient time step must be positive and finite");
    }
    if (nonEquilibriumFilmTransfer != null && (!componentTransportEnabled || !includeMassTransfer
        || timeIntegrator.getMethod() != TimeIntegrator.Method.EULER || cflNumber > 0.5 || includeEnergyEquation
        || enableHeatTransfer || directElectricalHeatingPowerPerMeter != 0.0 || enableSlugTracking)) {
      throw new IllegalStateException("Finite-rate film transfer requires component transport, mass transfer, "
          + "isothermal Euler, CFL <= 0.5, and disabled slug tracking and heating");
    }
    if (hydrocarbonPoolTransfer != null && (!componentTransportEnabled || !includeMassTransfer
        || !useConservativeEnergyRecovery || timeIntegrator.getMethod() != TimeIntegrator.Method.EULER
        || enableSlugTracking || nonEquilibriumFilmTransfer != null)) {
      throw new IllegalStateException("Hydrocarbon pool transfer requires conservative-energy Euler with component "
          + "and mass transfer, disabled slug tracking, and no aqueous-film transfer");
    }
    if (filmInterphaseTransfer != null && (!componentTransportEnabled || !includeMassTransfer
        || !useConservativeEnergyRecovery || timeIntegrator.getMethod() != TimeIntegrator.Method.EULER
        || enableSlugTracking || nonEquilibriumFilmTransfer != null || hydrocarbonPoolTransfer != null)) {
      throw new IllegalStateException("Film interphase transfer requires conservative-energy Euler with component "
          + "and mass transfer, disabled slug tracking, and no other finite-rate transfer closure");
    }
    if (componentTransportEnabled && includeMassTransfer && slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN
        && getTimeIntegrationStageWeights().length > 1) {
      throw new IllegalStateException("Conservative slug/film transport with named-component phase transfer "
          + "currently requires a single-stage time integrator; multi-stage phase appearance needs "
          + "stage-local component inventories");
    }
    if (sections == null || sections.length == 0) {
      throw new IllegalStateException("Call run() to initialize the pipe before runTransient()");
    }
    if (sharedSlugForceBalanceEnabled
        && (!coupledPressureMomentumEnabled || !equations.isEnableInterfacialPressure())) {
      throw new IllegalStateException(
          "Shared slug force balance requires coupled pressure-momentum and interfacial pressure");
    }
    if (!Double.isFinite(simulationTime + dt) || simulationTime + dt <= simulationTime) {
      throw new IllegalArgumentException("Transient time step cannot advance the finite simulation clock");
    }
    if (equations.isMaterialWaveRusanovEnabled() && !coupledPressureMomentumEnabled) {
      throw new IllegalStateException("Material-wave Rusanov requires coupled pressure-momentum");
    }
    if (staggeredMomentum) {
      validateStaggeredConfiguration();
      if (staggeredStep == null) {
        throw new IllegalStateException("Call run() after configuring severe slugging");
      }
    }
    isTransientMode = true;
    transientIntervalIncomplete = true;
    selectCoupledPressureForLiquidFullLine();
    synchronizeUpstreamCompressibleVolumePressure();
    lastConservativeEnergyReport = null;
    lastMassBalanceReport = null;
    lastThermalEnergyBalanceReport = null;
    lastComponentConservationReport = null;
    if (componentTransportEnabled) {
      if (componentTransport == null) {
        throw new IllegalStateException(
            "Component transport is enabled but not initialized; call run() before runTransient()");
      }
      componentTransport.beginInterval();
    }
    clearSevereSluggingSystemClassification();
    double[] initialMassKg = getPhaseMassInventoriesKg();
    double[] integratedInletMassKg = new double[3];
    double[] integratedOutletMassKg = new double[3];
    double[] integratedSourceMassKg = new double[3];
    double initialConservativeEnergyJ = useConservativeEnergyRecovery ? integratedConservativeEnergy() : 0.0;
    double conservativeInletEnergyJ = 0.0;
    double conservativeOutletEnergyJ = 0.0;
    double[] conservativeInletPhaseEnergyJ = new double[3];
    double[] conservativeOutletPhaseEnergyJ = new double[3];
    double conservativeGravityJ = 0.0;
    double conservativeWallHeatJ = 0.0;
    double maximumRecoveryVolumeResidual = 0.0;
    double maximumRecoveryEnergyResidual = 0.0;
    double fluidEnergyChangeJ = 0.0;
    double wallEnergyChangeJ = 0.0;
    double sensibleAdvectionEnergyJ = 0.0;
    double jouleThomsonEnergyJ = 0.0;
    double latentHeatEnergyJ = 0.0;
    double ambientHeatLossJ = 0.0;
    double directElectricalHeatingEnergyJ = 0.0;
    boolean thermalEnergyTracked = false;
    double acceptedElapsedTime = 0.0;
    double acceptedElapsedCompensation = 0.0;
    int acceptedSubsteps = 0;
    String lastStepRejection = "substep budget exhausted";

    // Boundary changes must affect the first accepted finite-volume step. With the
    // conservative state initialized by run(), this updates flux primitives and
    // momenta only; it does not replace cell phase inventory.
    if (!staggeredMomentum) {
      applyBoundaryConditions();
    }
    validateSectionStates();
    beginIntervalPressureEnvelope(true);
    equations.setConservativeSlugs(enableSlugTracking && slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN
        ? lagrangianSlugTracker.getSlugs()
        : null);

    boolean isIMEX = (timeIntegrator.getMethod() == TimeIntegrator.Method.IMEX_PRESSURE_CORRECTION);
    // Every coupled predictor uses the implicit acoustic response, including Runge-Kutta methods.
    // The gas-velocity-dependent AUSM pressure split would otherwise feed an additional acoustic
    // traction into all phase momenta and destabilize countercurrent, liquid-rich states.
    equations.getFluxCalculator().setCenteredPressureFluxEnabled(coupledPressureMomentumEnabled);
    boolean useImplicitVoidWave = equations.isEnableInterfacialPressure() && implicitInterfacialPressureCoupling;
    equations.setImplicitInterfacialPressure(useImplicitVoidWave);

    boolean prescribedInletFlow = inletBCType == BoundaryCondition.STREAM_CONNECTED
        || inletBCType == BoundaryCondition.CONSTANT_FLOW && inletMassFlowSet;
    boolean calibrateCoupledMomentum = outletBCType == BoundaryCondition.CONSTANT_PRESSURE
        && usesCoupledOutletFacePressure() && isSteadyStateConverged() && prescribedInletFlow && !includeMassTransfer
        && !includeEnergyEquation;
    double boundaryMassFlow = inletBCType == BoundaryCondition.CONSTANT_FLOW && inletMassFlowSet ? inletMassFlow
        : getInletStream().getFlowRate("kg/sec");
    if (!staggeredMomentum && steadyConsistentTransient && !steadyConsistencyCalibrated
        && (!coupledPressureMomentumEnabled || calibrateCoupledMomentum)) {
      // Calibrate only while the boundaries still carry the steady state; a boundary change made
      // before the first step is the disturbance to simulate, not part of the steady residual.
      boolean steadyBoundaries = inletBCType != BoundaryCondition.CLOSED && outletBCType != BoundaryCondition.CLOSED
          && Math.abs(boundaryMassFlow - steadyCalibrationInletFlow) <= 1.0e-9
              * Math.max(1.0, Math.abs(steadyCalibrationInletFlow))
          && Math.abs(outletPressure - steadyCalibrationOutletPressure) <= 1.0e-9
              * Math.max(1.0, Math.abs(steadyCalibrationOutletPressure));
      if (steadyBoundaries) {
        equations.calibrateSteadyMomentumCorrection(getSectionSnapshots(), dx);
      }
      steadyConsistencyCalibrated = true;
    }
    if (equations.hasSteadyMomentumCorrection() && steadyCalibrationInletFlow > 0.0) {
      double flowRatio = Math.min(3.0, Math.max(0.0, boundaryMassFlow / steadyCalibrationInletFlow));
      equations.setSteadyMomentumCorrectionScale(flowRatio * flowRatio);
    }

    double[] staggeredFeed = null;
    int rejectedSteps = 0;
    if (staggeredMomentum) {
      // Behind a choke, the flow depends on the pipe pressure, and the phases of the pipe stay those of its first feed.
      staggeredFeed = calculateInletPhaseMassFractions(
          inletChoke == null ? getInletStream().getFluid() : referenceFluid);
      double feedRate = inletChoke == null ? boundaryMassFlow
          : inletChoke.massRate(inletChoke.upstreamPressure() - sections[0].getPressure());
      for (int phase = 0; phase < staggeredFeed.length; phase++) {
        staggeredFeed[phase] *= feedRate;
      }
      if (intervalOffset == 0.0) {
        staggeredStep.beginInterval(accumulateSevereSluggingHistory, staggeredFeed,
            outletChoke == null ? outletPressure : outletChoke.downstreamPressure(),
            outletChoke == null ? 0.0 : outletChoke.conductance());
      }
    }
    // Calculate initial stable time step from the current-velocity CFL limit
    double dtCFL = staggeredMomentum ? dt : isIMEX ? calcConvectiveTimeStep() : calcStableTimeStep();
    if (enableAdaptiveTimestepping) {
      dtCFL *= adaptiveDtFactor;
    }
    double dtActual = Math.min(dt, dtCFL);

    // Keep the requested uniform step at or below CFL. An iteration budget is
    // never a reason to increase the physical time step beyond stability.
    if (!enableAdaptiveTimestepping) {
      double subSteps = Math.max(2.0, Math.ceil(dt / dtActual));
      dtActual = dt / subSteps;
    }
    double nominalTimeStep = dtActual;

    double timeRemaining = dt;
    double completionTolerance = Math.min(dt * 1.0e-12, 8.0 * Math.ulp(dt));
    int maxSubSteps = getMaximumTransientSubsteps(dt);
    int stepCount = 0;
    // True when the time step itself cannot advance the clock, which more attempts would not change.
    boolean clockStopped = false;
    int consecutiveCoupledPressureMomentumFailures = 0;
    int lastRejectedCell = -1;
    int lastRejectedVariable = -1;
    double lastRejectedValue = Double.NaN;
    double lastRejectedPreviousValue = Double.NaN;

    // True for one attempt after the implicit friction step could not treat the state of the coupled route.
    boolean keepExplicitFriction = false;

    while (timeRemaining > completionTolerance && stepCount < maxSubSteps) {
      stepCount++;

      if (staggeredMomentum) {
        double stable = staggeredStep.stableStep(Math.min(cflNumber, 0.4));
        // A remainder below the resolution of the clock can never be run, so the step before it takes it along.
        dtActual = timeRemaining <= stable * (1.0 + STAGGERED_REMAINDER_TOLERANCE) ? timeRemaining : stable;
        if (!(dtActual > 0.0) || !Double.isFinite(dtActual) || simulationTime + dtActual <= simulationTime) {
          lastStepRejection = "staggered time step cannot advance the clock";
          clockStopped = true;
          break;
        }
        if (!staggeredStep.advance(sections, staggeredFeed, inletChoke, outletPressure, outletChoke,
            adaptiveMaxPressure, dtActual, integratedInletMassKg, integratedOutletMassKg)) {
          rejectedSteps++;
          lastStepRejection = "inadmissible staggered phase transport";
          continue;
        }
        double corrected = dtActual - acceptedElapsedCompensation;
        double elapsed = acceptedElapsedTime + corrected;
        acceptedElapsedCompensation = (elapsed - acceptedElapsedTime) - corrected;
        acceptedElapsedTime = elapsed;
        staggeredStep.observe(intervalOffset + elapsed);
        acceptedSubsteps++;
        currentStep++;
        simulationTime += dtActual;
        increaseTime(dtActual);
        timeRemaining = dt - acceptedElapsedTime;
        timeIntegrator.advanceTime(dtActual);
        observeIntervalPressureEnvelope(simulationTime);
        if (flowLoadHistoryEnabled) {
          staggeredStep.storeLoads(simulationTime, flowLoadHistoryInterval);
        }
        continue;
      }
      // Recompute CFL even without rejection control: a transient can accelerate
      // after its first step, particularly at valve changes and moving slug fronts.
      dtCFL = isIMEX ? calcConvectiveTimeStep() : calcStableTimeStep();
      if (enableAdaptiveTimestepping) {
        dtCFL *= adaptiveDtFactor;
        dtActual = Math.min(dtCFL, timeRemaining);
      } else {
        dtActual = Math.min(Math.min(nominalTimeStep, dtCFL), timeRemaining);
      }
      if (dtActual < Math.ulp(simulationTime) && timeRemaining <= dtCFL) {
        // Forced subdivision must not prevent a representable, CFL-safe interval
        // from advancing, or round each half-step into a whole clock increment.
        dtActual = timeRemaining;
      }
      if (!Double.isFinite(dtActual) || dtActual <= 0.0) {
        lastStepRejection = "invalid stable time step " + dtActual + " s (CFL bound=" + dtCFL + " s)";
        clockStopped = true;
        break;
      }
      if (simulationTime + dtActual <= simulationTime) {
        lastStepRejection = "stable time step cannot advance the simulation clock: dt=" + dtActual
            + " s, simulationTime=" + simulationTime + " s, clock resolution=" + Math.ulp(simulationTime) + " s";
        clockStopped = true;
        break;
      }

      // Pressure, phase densities and closure state are part of the rejected
      // trial too. Restoring only U would leave the next attempt at a different EOS state.
      TwoFluidSection[] previousSections = new TwoFluidSection[numberOfSections];
      for (int cell = 0; cell < numberOfSections; cell++) {
        previousSections[cell] = sections[cell].clone();
      }

      // 1. Update thermodynamic properties (periodically)
      currentStep++;
      if (useConservativeEnergyRecovery) {
        recoverConservativeThermodynamics();
      } else if (currentStep % thermodynamicUpdateInterval == 0) {
        updateThermodynamics();
      }

      TwoFluidSection[] energyDonors = useConservativeEnergyRecovery ? getSectionSnapshots() : null;
      // 2. Store previous state for rollback capability
      equations.setConservativeSlugs(enableSlugTracking && slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN
          ? lagrangianSlugTracker.getSlugs()
          : null);
      double[][] U_prev = equations.extractState(sections);

      // 3. Calculate RHS and advance solution
      final double dtFinal = dtActual;
      final boolean implicitFriction = ownsImplicitFrictionSourceStep()
          || !keepExplicitFriction && isFrictionTooStiffForExplicitStep(dtFinal);
      keepExplicitFriction = false;
      final boolean captureThermalStageFluxes = includeEnergyEquation
          || enableHeatTransfer && heatTransferCoefficient > 0.0 || componentTransportEnabled
          || directElectricalHeatingPowerPerMeter > 0.0;
      final boolean captureComponentStageFluxes = componentTransportEnabled;
      final boolean capturePhaseStageTerms = captureThermalStageFluxes || captureComponentStageFluxes;
      final List<TwoFluidConservationEquations.MassBalanceRate> stageMassBalanceRates = new ArrayList<>();
      final double[] phaseStageWeights = capturePhaseStageTerms ? getTimeIntegrationStageWeights() : new double[0];
      final boolean limitOutletInflowToPredictorOutflow = coupledPressureMomentumEnabled
          && nonEquilibriumFilmTransfer != null && outletBoundaryFluid == null
          && timeIntegrator.getMethod() == TimeIntegrator.Method.EULER;
      if (!limitOutletInflowToPredictorOutflow) {
        timeIntegrator.setCoupledPressureMomentumOutletInflowBudgetKg(null);
      }
      final double[][] weightedPhaseMassFaceFluxes = capturePhaseStageTerms ? new double[numberOfSections + 1][3]
          : new double[0][0];
      final double[][][] weightedDirectionalPhaseMassFaceFluxes = captureComponentStageFluxes
          ? new double[Math.max(0, numberOfSections - 1)][3][2]
          : null;
      final double[][] weightedBoundaryPhaseEnergyFluxes = useConservativeEnergyRecovery ? new double[2][3]
          : new double[0][0];
      final double[][] weightedPhaseMassSources = captureComponentStageFluxes ? new double[numberOfSections][3]
          : new double[0][0];
      final double[][][] weightedComponentSources = captureComponentStageFluxes && includeMassTransfer
          ? new double[numberOfSections][3][componentTransport.getComponentNames().length]
          : null;
      final double[] weightedLatentHeatSources = captureComponentStageFluxes && includeMassTransfer
          ? new double[numberOfSections]
          : null;
      final int[] phaseStageIndex = {0};
      final double[] conservativeGravityRateW = new double[1];
      final double[][] correctionBoundaryPhaseEnergyJ = new double[2][3];

      final double filmTransferTime = simulationTime + acceptedElapsedTime;
      TimeIntegrator.RHSFunction rhs = (state, t) -> {
        equations.applyState(sections, state);
        // Boundary conditions are part of the semi-discrete operator and must be
        // enforced for every Runge-Kutta stage, not only after an accepted step.
        // This is especially important for CLOSED boundaries because intermediate
        // stage momenta can otherwise create a spurious boundary flux.
        applyBoundaryConditions();
        SystemInterface[] localEquilibriumStates = null;
        double[][][] finiteRateSources = nonEquilibriumFilmTransfer == null ? null
            : nonEquilibriumFilmTransfer.calculate(componentTransport, sections, referenceFluid, dtFinal);
        equations.setFiniteRateComponentSources(finiteRateSources);
        boolean equilibriumRelaxation = false;
        if (componentTransportEnabled && includeMassTransfer && finiteRateSources == null) {
          localEquilibriumStates = new SystemInterface[numberOfSections];
          for (int cell = 0; cell < numberOfSections; cell++) {
            // Component inventory changes only after an accepted transport step. Trial flashes
            // read that conserved composition at each stage's P/T and cannot alter a rejected step.
            localEquilibriumStates[cell] = componentTransport.createThermodynamicState(cell, referenceFluid,
                sections[cell].getPressure(), sections[cell].getTemperature());
          }
          if (hydrocarbonPoolTransfer != null) {
            HydrocarbonPoolTransfer.Result poolResult = hydrocarbonPoolTransfer.calculate(componentTransport, sections,
                localEquilibriumStates, dtFinal);
            finiteRateSources = poolResult.getSourcesKgPerMetreSecond();
            lastHydrocarbonPoolTransferResult = poolResult;
            equilibriumRelaxation = true;
            equations.setComponentMassTransferSources(finiteRateSources);
          } else if (filmInterphaseTransfer != null) {
            FilmInterphaseTransfer.Result filmResult = filmInterphaseTransfer.calculate(componentTransport, sections,
                referenceFluid, localEquilibriumStates, filmTransferTime, dtFinal);
            finiteRateSources = filmResult.getSourcesKgPerMetreSecond();
            lastFilmInterphaseTransferResult = filmResult;
            equilibriumRelaxation = true;
            equations.setComponentMassTransferSources(finiteRateSources);
          } else if (useConservativeEnergyRecovery) {
            finiteRateSources = componentTransport.createEquilibriumRelaxationSourceRates(localEquilibriumStates,
                sections, equations.getMassTransferRelaxationTime());
            equilibriumRelaxation = true;
            equations.setComponentMassTransferSources(finiteRateSources);
          }
        }
        equations.setLocalEquilibriumStates(localEquilibriumStates);
        boolean savedConservativeDrag = equations.isConservativeFrictionEnabled();
        double[][] derivative;
        try {
          equations.setConservativeFrictionEnabled(savedConservativeDrag || implicitFriction);
          derivative = equations.calcRHS(sections, dx);
        } finally {
          equations.setConservativeFrictionEnabled(savedConservativeDrag);
        }
        if (useConservativeEnergyRecovery) {
          double weight = phaseStageWeights[phaseStageIndex[0]];
          for (int cell = 0; cell < numberOfSections; cell++) {
            double source = sections[cell].getEnergySource() * sections[cell].getLength();
            conservativeGravityRateW[0] += weight * source;
          }
          equations.accumulateLastBoundaryPhaseEnergyFluxes(weightedBoundaryPhaseEnergyFluxes, weight);
        }
        stageMassBalanceRates.add(equations.getLastMassBalanceRate());
        if (limitOutletInflowToPredictorOutflow) {
          // Without an external outlet fluid a phase can only give back what this step took out: the pinned outlet
          // cell must not close its volume by creating liquid of a film that hardly moves.
          double[][] faceFlux = new double[numberOfSections + 1][3];
          equations.accumulateLastPhaseMassFaceFluxes(faceFlux, 1.0);
          double[] budgetKg = new double[3];
          for (int phase = 0; phase < 3; phase++) {
            budgetKg[phase] = Math.max(0.0, faceFlux[numberOfSections][phase]) * dtFinal;
          }
          timeIntegrator.setCoupledPressureMomentumOutletInflowBudgetKg(budgetKg);
        }
        if (capturePhaseStageTerms) {
          int stage = phaseStageIndex[0]++;
          if (stage >= phaseStageWeights.length) {
            throw new IllegalStateException(
                "Received more phase-flux stages than expected for " + timeIntegrator.getMethod());
          }
          equations.accumulateLastPhaseMassFaceFluxes(weightedPhaseMassFaceFluxes, phaseStageWeights[stage]);
          if (captureComponentStageFluxes) {
            equations.accumulateLastDirectionalPhaseMassFaceFluxes(weightedDirectionalPhaseMassFaceFluxes,
                phaseStageWeights[stage]);
            equations.accumulateLastPhaseMassSourcesPerLength(weightedPhaseMassSources, phaseStageWeights[stage]);
            if (includeMassTransfer) {
              double[][] phaseSources = new double[numberOfSections][3];
              equations.accumulateLastPhaseMassSourcesPerLength(phaseSources, 1.0);
              double[][][] componentSources = finiteRateSources != null ? finiteRateSources
                  : componentTransport.createComponentSourceRates(phaseSources, localEquilibriumStates,
                      componentConservationTolerance);
              double[] latentHeatSources = finiteRateSources != null && !equilibriumRelaxation
                  ? new double[numberOfSections]
                  : componentTransport.createLatentHeatSourceRates(componentSources, localEquilibriumStates);
              for (int cell = 0; cell < numberOfSections; cell++) {
                weightedLatentHeatSources[cell] += phaseStageWeights[stage] * latentHeatSources[cell];
                for (int phase = 0; phase < 3; phase++) {
                  for (int component = 0; component < weightedComponentSources[cell][phase].length; component++) {
                    weightedComponentSources[cell][phase][component] += phaseStageWeights[stage]
                        * componentSources[cell][phase][component];
                  }
                }
              }
            }
          }
        }
        return derivative;
      };

      // Provide cell properties for the implicit acoustic, void-wave, and
      // coupled pressure-momentum solves.
      if (isIMEX || useImplicitVoidWave || coupledPressureMomentumEnabled) {
        double[] soundSpeeds = new double[numberOfSections];
        double[] gasSoundSpeeds = new double[numberOfSections];
        double[] oilSoundSpeeds = new double[numberOfSections];
        double[] waterSoundSpeeds = new double[numberOfSections];
        double[] voidWaveSpeeds = new double[numberOfSections];
        double[] voidWaveSlipCoefficients = new double[numberOfSections];
        double[] densities = new double[numberOfSections];
        double[] areas = new double[numberOfSections];
        double[] lengths = new double[numberOfSections];
        double[] pressures = new double[numberOfSections];
        double[] gasDensities = new double[numberOfSections];
        double[] oilDensities = new double[numberOfSections];
        double[] waterDensities = new double[numberOfSections];
        for (int i = 0; i < numberOfSections; i++) {
          TwoFluidSection sec = sections[i];
          double alphaG = sec.getGasHoldup();
          double alphaL = sec.getLiquidHoldup();
          double rhoG = Double.isFinite(sec.getGasDensity()) && sec.getGasDensity() > 0.0 ? sec.getGasDensity() : 0.1;
          double rhoL = Double.isFinite(sec.getLiquidDensity()) && sec.getLiquidDensity() > 0.0 ? sec.getLiquidDensity()
              : 100.0;
          double rhoO = Double.isFinite(sec.getOilDensity()) && sec.getOilDensity() > 0.0 ? sec.getOilDensity() : rhoL;
          double rhoW = Double.isFinite(sec.getWaterDensity()) && sec.getWaterDensity() > 0.0 ? sec.getWaterDensity()
              : rhoL;
          densities[i] = alphaG * rhoG + alphaL * rhoL;
          areas[i] = sec.getArea();
          gasDensities[i] = rhoG;
          oilDensities[i] = rhoO;
          waterDensities[i] = rhoW;
          // Mixture sound speed (Wood's equation for two-phase)
          double cG = Double.isFinite(sec.getGasSoundSpeed()) && sec.getGasSoundSpeed() > 0.0 ? sec.getGasSoundSpeed()
              : 100.0;
          double cL = sec.getLiquidSoundSpeed();
          if (!(cL > 0.0) || !Double.isFinite(cL)) {
            cL = 500.0;
          }
          gasSoundSpeeds[i] = cG;
          double oilSpeed = sec.getOilSoundSpeed();
          double waterSpeed = sec.getWaterSoundSpeed();
          oilSoundSpeeds[i] = oilSpeed > 0.0 && Double.isFinite(oilSpeed) ? oilSpeed : cL;
          waterSoundSpeeds[i] = waterSpeed > 0.0 && Double.isFinite(waterSpeed) ? waterSpeed : cL;
          lengths[i] = sec.getLength();
          pressures[i] = sec.getPressure();
          soundSpeeds[i] = ThermodynamicCoupling.homogeneousSoundSpeed(alphaL, rhoG, cG, rhoL, cL);
          soundSpeeds[i] = Math.max(soundSpeeds[i], 1.0);
          voidWaveSpeeds[i] = equations.calcVoidWaveSpeed(sec);
          voidWaveSlipCoefficients[i] = equations.calcVoidWaveSlipCoefficient(sec);
        }
        if (isIMEX) {
          boolean outletFixed = (outletBCType == BoundaryCondition.CONSTANT_PRESSURE
              || outletBCType == BoundaryCondition.CHARACTERISTIC);
          timeIntegrator.setIMEXProperties(soundSpeeds, densities, areas, gasDensities, oilDensities, waterDensities,
              dx, transientOutletCellPressure(), outletFixed);
        }
        timeIntegrator.setImplicitVoidWaveProperties(voidWaveSpeeds, voidWaveSlipCoefficients, areas, gasDensities,
            oilDensities, waterDensities, dx, useImplicitVoidWave);
        // An explicit fixed-pressure outlet already supplies boundary traction. Pinning the last cell
        // as well makes its remaining EOS volume error appear as fictitious outlet phase transfer.
        boolean outletFixed = !useConservativeEnergyRecovery && (outletBCType == BoundaryCondition.CHARACTERISTIC
            || outletBCType == BoundaryCondition.CONSTANT_PRESSURE && !usesCoupledOutletFacePressure());
        timeIntegrator.setCoupledPressureMomentumProperties(pressures, areas, lengths, gasDensities, oilDensities,
            waterDensities, gasSoundSpeeds, oilSoundSpeeds, waterSoundSpeeds, transientOutletCellPressure(),
            outletFixed, coupledPressureMomentumEnabled);
        timeIntegrator.setCoupledPressureMomentumOutletPhaseOpen(
            equations.isGasOnlyOutletTakeoffEnabled() ? new boolean[] {true, false, false}
                : new boolean[] {true, true, true});
      } else {
        timeIntegrator.setCoupledPressureMomentumEnabled(false);
      }

      // The conservative-energy route integrates the momentum interpolation in time, with the friction of this step,
      // so that the coupling between neighbouring cells does not weaken with the step.
      boolean retainedMomentumInterpolation = useConservativeEnergyRecovery && coupledPressureMomentumEnabled
          && timeIntegrator.isCoupledPressureMomentumCheckerboardCorrectionEnabled();
      timeIntegrator.setCoupledRetainedMomentumInterpolation(retainedMomentumInterpolation,
          retainedMomentumInterpolation ? equations.calcConservativeFrictionCellRelaxation(U_prev, sections, dtFinal)
              : null);

      double[][] splitState = applyConservativeSlugFrictionStep(U_prev, 0.5 * dtFinal);
      splitState = applyStiffBubbleDragSourceStep(splitState, 0.5 * dtFinal);
      double[][] U_new = timeIntegrator.step(splitState, rhs, dtFinal);
      U_new = applyStiffBubbleDragSourceStep(U_new, 0.5 * dtFinal);
      U_new = applyConservativeSlugFrictionStep(U_new, 0.5 * dtFinal);

      if (coupledPressureMomentumEnabled && timeIntegrator.isCoupledPressureMomentumPressureCorrectionLimited()) {
        transientCoupledPressureMomentumCorrectionLimited = true;
        for (neqsim.process.equipment.pipeline.twophasepipe.numerics.CoupledPressureMomentumSolver.PressureLimitEvent event : timeIntegrator
            .getCoupledPressureLimitEvents()) {
          transientPressureLimitCount++;
          if (Double.isNaN(firstTransientPressureLimitTime)) {
            firstTransientPressureLimitTime = simulationTime;
          }
          minimumTransientPressureDamping = Math.min(minimumTransientPressureDamping, event.getDamping());
          org.apache.logging.log4j.LogManager.getLogger(TwoFluidPipe.class.getName() + ".pressureLimits").debug(
              "Pressure limit: startTime={} attemptedDt={} iteration={} cell={} reason={} damping={} "
                  + "proposedPa={} dampedPa={}",
              simulationTime, dtFinal, event.getIteration(), event.getCell(), event.getReason(), event.getDamping(),
              event.getProposedCorrectionPa(), event.getAppliedCorrectionPa());
        }
      }

      if (coupledPressureMomentumEnabled && !timeIntegrator.isCoupledPressureMomentumConverged()) {
        lastStepRejection = "coupled pressure correction did not converge";
        if (consecutiveCoupledPressureMomentumFailures == 0) {
          logger.warn(
              "{}: rejecting coupled pressure-momentum substep of {} s after {}/{} iterations; "
                  + "relative cell-volume residual={}, tolerance={}, pressureCorrectionLimited={}",
              getName(), dtActual, timeIntegrator.getCoupledPressureMomentumIterations(),
              timeIntegrator.getCoupledPressureMomentumMaximumIterations(),
              timeIntegrator.getCoupledPressureMomentumVolumeResidual(),
              timeIntegrator.getCoupledPressureMomentumRelativeVolumeTolerance(),
              timeIntegrator.isCoupledPressureMomentumPressureCorrectionLimited());
        }
        transientCoupledPressureMomentumFailureDetected = true;
        transientCoupledPressureMomentumRejectedSubsteps++;
        String rejectionDiagnostic = "elapsed=" + acceptedElapsedTime + " s, attemptedDt=" + dtActual
            + " s, iterations=" + timeIntegrator.getCoupledPressureMomentumIterations() + "/"
            + timeIntegrator.getCoupledPressureMomentumMaximumIterations() + ", relativeCellVolumeResidual="
            + timeIntegrator.getCoupledPressureMomentumVolumeResidual() + ", tolerance="
            + timeIntegrator.getCoupledPressureMomentumRelativeVolumeTolerance() + ", pressureCorrectionLimited="
            + timeIntegrator.isCoupledPressureMomentumPressureCorrectionLimited() + ", minimumMassFluxCorrectionScale="
            + timeIntegrator.getCoupledPressureMomentumMinimumMassFluxCorrectionScale();
        transientCoupledPressureMomentumFailureDiagnostic = transientCoupledPressureMomentumFailureDiagnostic.isEmpty()
            ? rejectionDiagnostic
            : transientCoupledPressureMomentumFailureDiagnostic + "; " + rejectionDiagnostic;
        consecutiveCoupledPressureMomentumFailures++;
        sections = previousSections;
        currentStep--;
        if (enableAdaptiveTimestepping) {
          adaptiveDtFactor = Math.max(adaptiveDtFactor * 0.5, MIN_ADAPTIVE_DT_FACTOR);
          if (adaptiveDtFactor <= MIN_ADAPTIVE_DT_FACTOR && consecutiveCoupledPressureMomentumFailures >= 2) {
            break;
          }
          continue;
        }
        break;
      }
      consecutiveCoupledPressureMomentumFailures = 0;
      validateGasOnlyOutletCorrectionDonor(timeIntegrator.getCoupledPressureMomentumOutletMassCorrectionKg());

      // The conservative-energy Euler route advances wall and interfacial resistance as a passive
      // first-order source split. Total energy stays fixed; the subsequent EOS recovery
      // converts dissipated phase kinetic energy into internal energy exactly once.
      // The coupled isothermal route uses the same split for the steps where explicit friction is unstable.
      if (implicitFriction) {
        try {
          U_new = applyConservativeFrictionSourceStep(U_new, dtFinal);
        } catch (IllegalStateException exception) {
          if (ownsImplicitFrictionSourceStep()) {
            throw exception;
          }
          // The implicit step refuses a wall closure that adds energy, for example in counter-current slug flow.
          // Repeat the same substep with explicit friction, which is the treatment of all other substeps.
          logger.debug("{}: explicit friction kept for the substep at {} s: {}", getName(), simulationTime,
              exception.getMessage());
          keepExplicitFriction = true;
          sections = previousSections;
          currentStep--;
          stepCount--;
          continue;
        }
      }

      if (equations.isMaterialWaveRusanovEnabled() && hasValidConservativeState(U_new)) {
        TwoFluidConservationEquations.applyAcousticFaceTraction(U_new, sections, dtFinal);
      }

      // 4. Every mode must reject an invalid raw predictor before recovery can
      // borrow another phase's mass or silently replace a nonfinite value. Fixed
      // stepping fails at the last accepted state; adaptive stepping may retry.
      if (!hasValidConservativeState(U_new)) {
        lastStepRejection = describeInvalidConservativeState(U_new);
        lastRejectedCell = -1;
        for (int cell = 0; cell < U_new.length; cell++) {
          for (int variable = 0; variable < U_new[cell].length; variable++) {
            double value = U_new[cell][variable];
            if (!Double.isFinite(value) || (variable < 3 && value < 0.0)) {
              lastRejectedCell = cell;
              lastRejectedVariable = variable;
              lastRejectedValue = value;
              lastRejectedPreviousValue = U_prev[cell][variable];
              break;
            }
          }
          if (lastRejectedCell == cell) {
            break;
          }
        }
        sections = previousSections;
        currentStep--;
        if (!enableAdaptiveTimestepping || adaptiveDtFactor <= MIN_ADAPTIVE_DT_FACTOR) {
          break;
        }
        adaptiveDtFactor = Math.max(adaptiveDtFactor * 0.5, MIN_ADAPTIVE_DT_FACTOR);
        continue;
      }

      // 5. Now safe to apply corrections and state
      if (useConservativeEnergyRecovery) {
        double[][] correctionEnergyJ = ConservativeEnergyTransport.applyPhaseResolvedFaceTransfers(U_new,
            timeIntegrator.getCoupledPressureMomentumPhaseMassCorrectionsKg(), phaseTotalEnthalpies(energyDonors),
            new double[3], sectionLengthsForEnergy());
        for (int boundary = 0; boundary < 2; boundary++) {
          System.arraycopy(correctionEnergyJ[boundary], 0, correctionBoundaryPhaseEnergyJ[boundary], 0, 3);
        }
      }
      validateAndCorrectState(U_new, U_prev);

      if (coupledPressureMomentumEnabled) {
        applyCoupledPressureMomentumState(U_new);
      }
      equations.applyState(sections, U_new);

      // 6. The coupled path has already solved pressure from compressibility and
      // corrected phase mass fluxes and momenta with the same face gradients.
      // The legacy path retains the steady friction/gravity pressure march.
      if (!coupledPressureMomentumEnabled) {
        reconstructPressureProfile();
      }

      // 7. Apply boundary conditions
      applyBoundaryConditions();

      // 8. Validate section states and fix any issues
      validateSectionStates();

      // 8b. Adaptive: post-correction sanity check (catch remaining issues)
      if (enableAdaptiveTimestepping) {
        boolean postRejected = false;

        for (int cell = 0; cell < sections.length; cell++) {
          TwoFluidSection sec = sections[cell];
          double p = sec.getPressure();
          if (p > adaptiveMaxPressure || Double.isNaN(p) || p <= 0) {
            lastStepRejection = "inadmissible pressure " + p + " Pa at x=" + sec.getPosition() + " m";
            postRejected = true;
            break;
          }
          double vg = sec.getGasVelocity();
          double vl = sec.getLiquidVelocity();
          double vo = sec.getOilVelocity();
          double vw = sec.getWaterVelocity();
          if (!Double.isFinite(vg) || !Double.isFinite(vl) || !Double.isFinite(vo) || !Double.isFinite(vw)
              || Math.abs(vg) > 300.0 || Math.abs(vl) > 300.0 || Math.abs(vo) > 300.0 || Math.abs(vw) > 300.0) {
            lastStepRejection = "inadmissible velocities at x=" + sec.getPosition() + " m: gas=" + vg + ", liquid=" + vl
                + ", oil=" + vo + ", water=" + vw + " m/s";
            postRejected = true;
            break;
          }
          // Conservative EOS recovery installs momentum / mass after component transport.
          // Only legacy primitive recovery publishes the bounded predictor velocity.
          if (!useConservativeEnergyRecovery) {
            String limiterRejection = describeEngagedVelocityLimiter(U_new[cell], sec.getPosition());
            if (limiterRejection != null) {
              lastStepRejection = limiterRejection;
              transientVelocityLimiterRejections++;
              postRejected = true;
              break;
            }
          }
        }

        if (postRejected) {
          sections = previousSections;
          currentStep--;
          if (adaptiveDtFactor <= MIN_ADAPTIVE_DT_FACTOR) {
            break;
          }
          adaptiveDtFactor = Math.max(adaptiveDtFactor * 0.25, MIN_ADAPTIVE_DT_FACTOR);
          continue;
        }

        // Step accepted: gradually grow dt factor back toward 1.0 (PI-style recovery)
        if (adaptiveDtFactor < 1.0) {
          adaptiveDtFactor = Math.min(adaptiveDtFactor * ADAPTIVE_DT_GROWTH, 1.0);
        }
      }

      accumulateAcceptedMassBalance(stageMassBalanceRates, dtActual, integratedInletMassKg, integratedOutletMassKg,
          integratedSourceMassKg);
      timeIntegrator.acceptCoupledFaceMassFlow();
      if (capturePhaseStageTerms && phaseStageIndex[0] != phaseStageWeights.length) {
        throw new IllegalStateException("Expected " + phaseStageWeights.length + " phase-flux stages for "
            + timeIntegrator.getMethod() + " but received " + phaseStageIndex[0]);
      }
      if (capturePhaseStageTerms && coupledPressureMomentumEnabled) {
        // Component and sensible-energy transport must see the same accepted face
        // transfers as the pressure correction. These are cumulative kg, not an
        // additional external mass source, and are included only after acceptance.
        double[][] correctionKg = timeIntegrator.getCoupledPressureMomentumPhaseMassCorrectionsKg();
        if (correctionKg.length != weightedPhaseMassFaceFluxes.length) {
          throw new IllegalStateException("Missing accepted pressure-correction face transfers");
        }
        for (int face = 0; face < correctionKg.length; face++) {
          for (int phase = 0; phase < 3; phase++) {
            double correctionFlowKgS = correctionKg[face][phase] / dtActual;
            weightedPhaseMassFaceFluxes[face][phase] += correctionFlowKgS;
            if (captureComponentStageFluxes && face > 0 && face < numberOfSections) {
              if (correctionFlowKgS >= 0.0) {
                weightedDirectionalPhaseMassFaceFluxes[face - 1][phase][0] += correctionFlowKgS;
              } else {
                weightedDirectionalPhaseMassFaceFluxes[face - 1][phase][1] -= correctionFlowKgS;
              }
            }
          }
        }
      }
      double[] latentHeatEnergyByCellJ = new double[numberOfSections];
      if (captureComponentStageFluxes) {
        latentHeatEnergyByCellJ = componentTransport.advance(dtActual, weightedPhaseMassFaceFluxes,
            weightedDirectionalPhaseMassFaceFluxes, weightedPhaseMassSources, weightedComponentSources,
            weightedLatentHeatSources, sections,
            activeInletBoundaryFluid == null ? getInletStream().getFluid() : activeInletBoundaryFluid,
            outletBoundaryFluid, referenceFluid, componentConservationTolerance);
        if (useConservativeEnergyRecovery) {
          completePhaseDisappearance(integratedSourceMassKg);
        }
      }
      if (useConservativeEnergyRecovery) {
        recoverConservativeThermodynamics();
        conservativeWallHeatJ += advanceConservativeWallHeat(dtActual, weightedPhaseMassFaceFluxes);
        double[] residuals = conservativeRecoveryResiduals();
        maximumRecoveryVolumeResidual = Math.max(maximumRecoveryVolumeResidual, residuals[0]);
        maximumRecoveryEnergyResidual = Math.max(maximumRecoveryEnergyResidual, residuals[1]);
        for (int phase = 0; phase < 3; phase++) {
          conservativeInletPhaseEnergyJ[phase] += dtActual * weightedBoundaryPhaseEnergyFluxes[0][phase]
              + correctionBoundaryPhaseEnergyJ[0][phase];
          conservativeOutletPhaseEnergyJ[phase] += dtActual * weightedBoundaryPhaseEnergyFluxes[1][phase]
              + correctionBoundaryPhaseEnergyJ[1][phase];
        }
        conservativeGravityJ += dtActual * conservativeGravityRateW[0];
      }
      // Compensated accepted-time summation prevents repeated subtraction from leaving
      // a spurious, unrepresentable tail after hundreds of CFL-limited steps.
      double elapsedIncrement = dtActual - acceptedElapsedCompensation;
      double updatedElapsed = acceptedElapsedTime + elapsedIncrement;
      acceptedElapsedCompensation = (updatedElapsed - acceptedElapsedTime) - elapsedIncrement;
      acceptedElapsedTime = updatedElapsed;
      acceptedSubsteps++;

      // 8. Update accumulation tracking and slug tracking
      if (enableSlugTracking && slugTrackingMode != SlugTrackingMode.DISABLED) {
        accumulationTracker.observeConservativeAccumulation(sections, dtActual);

        // Set reference velocity for slug propagation (from inlet)
        double inletMixtureVelocity = sections[0].getMixtureVelocity();

        if (slugTrackingMode == SlugTrackingMode.LAGRANGIAN
            || slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN) {
          // Detailed Lagrangian tracking
          lagrangianSlugTracker.setReferenceVelocity(inletMixtureVelocity);

          // Check for terrain-induced slug initiation from accumulation zones
          for (LiquidAccumulationTracker.AccumulationZone zone : accumulationTracker.getAccumulationZones()) {
            LiquidAccumulationTracker.SlugCharacteristics slugChar = accumulationTracker.checkForSlugRelease(zone,
                sections);
            if (slugChar != null) {
              lagrangianSlugTracker.initializeTerrainSlug(slugChar, sections);
            }
          }

          // Advance slugs with full Lagrangian tracking
          lagrangianSlugTracker.advanceTimeStep(sections, dtActual);

          // Track slugs arriving at outlet
          trackOutletSlugsLagrangian();

        } else {
          // Simplified slug unit model
          slugTracker.setReferenceVelocity(inletMixtureVelocity);

          // Check for terrain-induced slug initiation from accumulation zones
          for (LiquidAccumulationTracker.AccumulationZone zone : accumulationTracker.getAccumulationZones()) {
            LiquidAccumulationTracker.SlugCharacteristics slugChar = accumulationTracker.checkForSlugRelease(zone,
                sections);
            if (slugChar != null) {
              slugTracker.initializeTerrainSlug(slugChar, sections);
            }
          }

          // Advance existing slugs through the pipeline
          List<SlugTracker.SlugUnit> advancedSlugs = slugTracker.getSlugs();
          slugTracker.advanceSlugs(sections, dtActual);

          // Track slugs arriving at outlet
          trackOutletSlugs(advancedSlugs, simulationTime + dtActual);
        }

      }

      // 9. Update temperature profile when thermal or component transport is enabled
      if (captureThermalStageFluxes && nonEquilibriumFilmTransfer == null && !useConservativeEnergyRecovery) {
        ThermalEnergyStep energyStep = updateTransientTemperature(dtActual, weightedPhaseMassFaceFluxes,
            latentHeatEnergyByCellJ);
        fluidEnergyChangeJ += energyStep.fluidEnergyChangeJ;
        wallEnergyChangeJ += energyStep.wallEnergyChangeJ;
        sensibleAdvectionEnergyJ += energyStep.sensibleAdvectionEnergyJ;
        jouleThomsonEnergyJ += energyStep.jouleThomsonEnergyJ;
        latentHeatEnergyJ += energyStep.latentHeatEnergyJ;
        ambientHeatLossJ += energyStep.ambientHeatLossJ;
        directElectricalHeatingEnergyJ += energyStep.directElectricalHeatingEnergyJ;
        thermalEnergyTracked = true;
      }

      // 10. Advance time
      simulationTime += dtActual;
      increaseTime(dtActual);
      timeRemaining = dt - acceptedElapsedTime;
      timeIntegrator.advanceTime(dtActual);
      observeIntervalPressureEnvelope(simulationTime);
    }

    lastMassBalanceReport = new TwoFluidMassBalanceReport(acceptedElapsedTime, acceptedSubsteps, initialMassKg,
        getPhaseMassInventoriesKg(), integratedInletMassKg, integratedOutletMassKg, integratedSourceMassKg,
        staggeredMomentum ? rejectedSteps : -1, staggeredMomentum ? acceptedSubsteps + rejectedSteps : -1);
    if (useConservativeEnergyRecovery) {
      conservativeInletEnergyJ = conservativeInletPhaseEnergyJ[0] + conservativeInletPhaseEnergyJ[1]
          + conservativeInletPhaseEnergyJ[2];
      conservativeOutletEnergyJ = conservativeOutletPhaseEnergyJ[0] + conservativeOutletPhaseEnergyJ[1]
          + conservativeOutletPhaseEnergyJ[2];
      lastConservativeEnergyReport = new TwoFluidConservativeEnergyReport(acceptedElapsedTime,
          initialConservativeEnergyJ, integratedConservativeEnergy(), conservativeInletEnergyJ,
          conservativeOutletEnergyJ, conservativeInletPhaseEnergyJ, conservativeOutletPhaseEnergyJ,
          conservativeGravityJ, conservativeWallHeatJ, maximumRecoveryVolumeResidual, maximumRecoveryEnergyResidual);
    }
    if (thermalEnergyTracked) {
      lastThermalEnergyBalanceReport = new TwoFluidThermalEnergyBalanceReport(acceptedElapsedTime, acceptedSubsteps,
          fluidEnergyChangeJ, wallEnergyChangeJ, sensibleAdvectionEnergyJ, jouleThomsonEnergyJ, latentHeatEnergyJ,
          ambientHeatLossJ, directElectricalHeatingEnergyJ);
    }
    if (componentTransportEnabled) {
      lastComponentConservationReport = componentTransport.createReport(acceptedElapsedTime, acceptedSubsteps,
          componentConservationTolerance);
      if (storeComponentConservationHistory) {
        componentConservationTimes.add(simulationTime);
        componentConservationReports.add(lastComponentConservationReport);
      }
      if (!lastComponentConservationReport.isConverged()) {
        throw new IllegalStateException(lastComponentConservationReport.getMessage());
      }
    }

    // An empty report is diagnostic only. Publishing it would fall back to the current inlet rate.
    if (acceptedSubsteps > 0) {
      if (outletChoke != null) {
        // The pipe ends before the choke, where the pressure follows from the flow.
        outletPressure = staggeredStep.meanOutletPressure();
      }
      updateOutletStream();
    }
    updateResultArrays();

    if (!staggeredMomentum && equations.isOutletBackflowClamped() && !transientOutletBackflowClamped) {
      transientOutletBackflowClamped = true;
      logger.warn("{}: a phase reversed at the outlet, where the transmissive boundary can only carry mass out, so its "
          + "outflow is clamped at zero while the inlet keeps feeding it. Liquid inventory will grow without "
          + "bound and the transient result must not be used. This is the ill-posedness of the classical "
          + "two-fluid system in liquid-rich flow; see setEnableInterfacialPressure(boolean).", getName());
    }

    if (timeRemaining > completionTolerance) {
      String progress = getName() + ": transient advanced " + acceptedElapsedTime + " of requested " + dt + " s after "
          + stepCount + " substep attempts; "
          + (clockStopped ? "" : describeAttemptLimit(maxSubSteps, acceptedSubsteps, acceptedElapsedTime));
      if (staggeredMomentum) {
        // The coupled pressure iteration below is not part of the staggered step, so its fields would be empty.
        throw new IllegalStateException(progress + (rejectedSteps == 0 && !clockStopped ? "no attempt was rejected"
            : "rejected attempts=" + rejectedSteps + ", last rejection=" + lastStepRejection));
      }
      throw new IllegalStateException(progress + "latest maximum relative cell-volume residual="
          + timeIntegrator.getCoupledPressureMomentumVolumeResidual() + ", tolerance="
          + timeIntegrator.getCoupledPressureMomentumRelativeVolumeTolerance() + ", iterations="
          + timeIntegrator.getCoupledPressureMomentumIterations() + "/"
          + timeIntegrator.getCoupledPressureMomentumMaximumIterations() + ", pressureCorrectionLimited="
          + timeIntegrator.isCoupledPressureMomentumPressureCorrectionLimited() + "; last rejection="
          + lastStepRejection + ", lastRejectedCell=" + lastRejectedCell + ", lastRejectedVariable="
          + lastRejectedVariable + ", lastRejectedValue=" + lastRejectedValue + ", lastRejectedPreviousValue="
          + lastRejectedPreviousValue);
    }

    transientIntervalIncomplete = false;
    setCalculationIdentifier(id);
  }

  /**
   * Explain that a call used all its attempts, and what the user can do about it.
   *
   * @param limit number of attempts allowed in the call
   * @param accepted number of accepted attempts
   * @param acceptedTime time covered by the accepted attempts in s
   * @return message part that ends with a separator
   */
  private static String describeAttemptLimit(int limit, int accepted, double acceptedTime) {
    StringBuilder text = new StringBuilder("attempt limit reached (limit=").append(limit).append(", accepted=")
        .append(accepted);
    if (accepted > 0) {
      text.append(", mean accepted step=").append(acceptedTime / accepted).append(" s");
    }
    return text
        .append("). Request a shorter interval or raise setMaximumTransientSubsteps(int) if the accepted step is "
            + "reasonable for the mesh; ")
        .toString();
  }

  /** Preserve invalid raw trials for adaptive rejection before any primitive reconstruction. */
  private double[][] applyConservativeSlugFrictionStep(double[][] state, double timeStep) {
    if (!equations.isConservativeSlugForceIntegrationEnabled() || !hasValidConservativeState(state)) {
      return state;
    }
    return equations.applyConservativeSlugFriction(state, sections, timeStep);
  }

  /**
   * Whether wall and interfacial friction leave the explicit right-hand side and are advanced by the linearly implicit
   * source step.
   *
   * <p>
   * The conservative-energy route always does. The isothermal finite-rate film route does too: the wall friction of a
   * residual film relaxes its velocity in milliseconds, far below the acoustic time step, and an explicit friction
   * source then overshoots with growing amplitude.
   * </p>
   *
   * @return true when the implicit friction source step owns friction
   */
  private boolean ownsImplicitFrictionSourceStep() {
    return useConservativeEnergyRecovery || nonEquilibriumFilmTransfer != null;
  }

  /**
   * Check if explicit friction would be unstable for this step of the coupled pressure-momentum route.
   *
   * <p>
   * The acoustic step does not depend on friction. A liquid film that almost disappears, or that stops and turns, has
   * so little momentum that friction changes its velocity in less than a millisecond. The explicit friction force then
   * overshoots with growing amplitude: a film of 0.004 kg/m went from 0 to several hundred m/s in three steps and
   * reversed the gas. Such a step uses the implicit friction source step instead. All other steps keep the explicit
   * source, so their result does not change. So does a step with a state that the implicit step refuses.
   * </p>
   *
   * <p>
   * Stiff bubble drag, subcell slug forces and conservative slug tracking have their own friction treatment and are
   * left out.
   * </p>
   *
   * @param timeStep step in seconds
   * @return true when the step is longer than the stability limit of explicit friction in at least one cell
   */
  private boolean isFrictionTooStiffForExplicitStep(double timeStep) {
    if (!coupledPressureMomentumEnabled || equations.isStiffBubbleDragEnabled()
        || equations.isConservativeSlugForceIntegrationEnabled()
        || enableSlugTracking && slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN) {
      return false;
    }
    return timeStep > EXPLICIT_FRICTION_STABILITY_LIMIT * equations.calcExplicitMomentumSourceTimeStep(sections);
  }

  /**
   * Advance stiff wall and interfacial friction without changing phase inventories or conservative total energy.
   *
   * @param state post-predictor conservative cell state
   * @param timeStep accepted predictor interval in seconds
   * @return passively damped momenta, or the unchanged state for an invalid trial
   */
  private double[][] applyConservativeFrictionSourceStep(double[][] state, double timeStep) {
    if (!hasValidConservativeState(state)) {
      return state;
    }
    boolean savedConservativeDrag = equations.isConservativeFrictionEnabled();
    try {
      equations.setConservativeFrictionEnabled(true);
      return equations.applyConservativeFriction(state, sections, timeStep);
    } finally {
      equations.setConservativeFrictionEnabled(savedConservativeDrag);
    }
  }

  private double[][] applyStiffBubbleDragSourceStep(double[][] state, double timeStep) {
    // Primitive recovery repairs negative masses. Preserve an invalid raw trial
    // for the adaptive rejection check instead of hiding it in that recovery.
    if (!equations.isStiffBubbleDragEnabled() || timeStep == 0.0 || !hasValidConservativeState(state)) {
      return state;
    }
    equations.applyState(sections, state);
    applyBoundaryConditions();
    double[][] boundaryState = equations.extractState(sections);
    return equations.applyStiffBubbleDrag(sections, boundaryState, timeStep);
  }

  /**
   * Check a raw trial before any primitive recovery can redistribute phase inventory.
   *
   * @param state conservative cell values
   * @return true for finite state variables and nonnegative gas, oil and water masses
   */
  private static boolean hasValidConservativeState(double[][] state) {
    return describeInvalidConservativeState(state) == null;
  }

  /** Return the first invalid raw conservative value, without repairing the trial. */
  private static String describeInvalidConservativeState(double[][] state) {
    for (int cell = 0; cell < state.length; cell++) {
      for (int variable = 0; variable < state[cell].length; variable++) {
        double value = state[cell][variable];
        if (!Double.isFinite(value) || variable < 3 && value < 0.0) {
          return "invalid conservative value " + value + " at cell " + cell + ", variable " + variable;
        }
      }
    }
    return null;
  }

  private void accumulateAcceptedMassBalance(List<TwoFluidConservationEquations.MassBalanceRate> stageRates,
      double timeStepSeconds, double[] inletMassKg, double[] outletMassKg, double[] sourceMassKg) {
    double[] weights = getTimeIntegrationStageWeights(stageRates.size());
    double[] acceptedInletMassKg = new double[3];
    for (int stage = 0; stage < stageRates.size(); stage++) {
      TwoFluidConservationEquations.MassBalanceRate rate = stageRates.get(stage);
      double[] inletRate = rate.getInletMassFlowKgPerSecond();
      double[] outletRate = rate.getOutletMassFlowKgPerSecond();
      double[] sourceRate = rate.getSourceMassFlowKgPerSecond();
      double weightedTime = weights[stage] * timeStepSeconds;
      for (int phase = 0; phase < 3; phase++) {
        double acceptedInlet = inletRate[phase] * weightedTime;
        inletMassKg[phase] += acceptedInlet;
        acceptedInletMassKg[phase] += acceptedInlet;
        outletMassKg[phase] += outletRate[phase] * weightedTime;
        sourceMassKg[phase] += sourceRate[phase] * weightedTime;
      }
    }
    if (upstreamCompressibleVolume != null) {
      upstreamCompressibleVolume.advance(timeStepSeconds, acceptedInletMassKg);
      synchronizeUpstreamCompressibleVolumePressure();
    }
    if (coupledPressureMomentumEnabled) {
      double[] outletCorrectionKg = timeIntegrator.getCoupledPressureMomentumOutletMassCorrectionKg();
      for (int phase = 0; phase < 3; phase++) {
        outletMassKg[phase] += outletCorrectionKg[phase];
      }
    }
  }

  private void synchronizeUpstreamCompressibleVolumePressure() {
    if (upstreamCompressibleVolume == null) {
      return;
    }
    inletBCType = BoundaryCondition.CONSTANT_PRESSURE;
    inletPressure = upstreamCompressibleVolume.getPressurePa();
    inletPressureSet = true;
  }

  private double[] getTimeIntegrationStageWeights(int stageCount) {
    double[] weights = getTimeIntegrationStageWeights();
    if (stageCount != weights.length) {
      throw new IllegalStateException("Expected " + weights.length + " integration stages for "
          + timeIntegrator.getMethod() + " but received " + stageCount);
    }
    return weights;
  }

  private double[] getTimeIntegrationStageWeights() {
    TimeIntegrator.Method method = timeIntegrator.getMethod();
    double[] weights;
    switch (method) {
    case EULER:
    case IMEX_PRESSURE_CORRECTION:
      weights = new double[] {1.0};
      break;
    case RK2:
      weights = new double[] {0.5, 0.5};
      break;
    case RK4:
      weights = new double[] {1.0 / 6.0, 1.0 / 3.0, 1.0 / 3.0, 1.0 / 6.0};
      break;
    case SSP_RK3:
      weights = new double[] {1.0 / 6.0, 1.0 / 6.0, 2.0 / 3.0};
      break;
    default:
      throw new IllegalStateException("Unsupported time integration method: " + method);
    }
    return weights;
  }

  /**
   * Describe a phase velocity that primitive recovery would clip, or return null.
   *
   * <p>
   * {@link TwoFluidSection#extractPrimitiveVariables()} bounds recovered gas velocities to 100 m/s and liquid
   * velocities to 50 m/s. Those bounds sit below the 300 m/s admissibility check, so without this test an unstable
   * substep is silently clipped instead of being retried with a smaller step. A clipped velocity in a resolved phase
   * drives a fixed-pressure outlet out of balance: in a shut-in riser it blew the top cells down from 56 to 6 bara
   * against a 56 bara boundary. Phases holding less than {@value #VELOCITY_LIMITER_MINIMUM_MASS_FRACTION} of the cell
   * mass keep the historical clipping, which the explicit time-step selection relies on for trace phases.
   * </p>
   *
   * @param state conservative cell state ordered by the conservation equations
   * @param position cell centre in metres
   * @return diagnostic when a resolved velocity reaches its recovery bound, otherwise null
   */
  static String describeEngagedVelocityLimiter(double[] state, double position) {
    double cellMass = state[TwoFluidConservationEquations.IDX_GAS_MASS]
        + state[TwoFluidConservationEquations.IDX_OIL_MASS] + state[TwoFluidConservationEquations.IDX_WATER_MASS];
    if (!(cellMass > 0.0)) {
      return null;
    }
    for (int phase = 0; phase < 3; phase++) {
      double mass = state[TwoFluidConservationEquations.IDX_GAS_MASS + phase];
      if (mass <= 1.0e-12 || mass < VELOCITY_LIMITER_MINIMUM_MASS_FRACTION * cellMass) {
        continue;
      }
      double velocity = state[TwoFluidConservationEquations.IDX_GAS_MOMENTUM + phase] / mass;
      double bound = phase == 0 ? GAS_VELOCITY_RECOVERY_BOUND : LIQUID_VELOCITY_RECOVERY_BOUND;
      if (Math.abs(velocity) >= bound) {
        String name = phase == 0 ? "gas" : phase == 1 ? "oil" : "water";
        return "velocity limiter engaged at x=" + position + " m: " + name + "=" + velocity
            + " m/s, cell mass fraction=" + mass / cellMass;
      }
    }
    return null;
  }

  /**
   * Validate and correct state vector to prevent numerical instabilities.
   *
   * @param U_new New state to validate
   * @param U_prev Previous state for fallback
   */
  private void validateAndCorrectState(double[][] U_new, double[][] U_prev) {
    for (int i = 0; i < U_new.length; i++) {
      double[] previous = U_prev != null && i < U_prev.length ? U_prev[i] : null;
      ConservativeStateLimiter.enforceThreePhaseMassPositivity(U_new[i], previous);
    }
  }

  /**
   * Validate section states and fix any numerical issues.
   */
  private void validateSectionStates() {
    // Get reference values from inlet stream
    double refPressure = getInletStream().getFluid().getPressure("Pa");
    double refTemperature = getInletStream().getFluid().getTemperature("K");

    for (TwoFluidSection sec : sections) {
      // Ensure holdups are valid (non-NaN, non-negative)
      double alphaL = sec.getLiquidHoldup();
      double alphaG = sec.getGasHoldup();
      double alphaO = sec.getOilHoldup();
      double alphaW = sec.getWaterHoldup();

      // Fix NaN or negative values
      boolean needsRecalc = false;
      if (Double.isNaN(alphaL) || alphaL < 0) {
        needsRecalc = true;
      }
      if (Double.isNaN(alphaG) || alphaG < 0) {
        needsRecalc = true;
      }
      if (Double.isNaN(alphaO) || alphaO < 0) {
        alphaO = 0;
        sec.setOilHoldup(0);
      }
      if (Double.isNaN(alphaW) || alphaW < 0) {
        alphaW = 0;
        sec.setWaterHoldup(0);
      }

      // If liquid or gas holdup is invalid, recalculate from oil+water
      if (needsRecalc) {
        alphaO = sec.getOilHoldup();
        alphaW = sec.getWaterHoldup();
        alphaL = alphaO + alphaW;
        alphaG = 1.0 - alphaL;

        // Clamp to valid range
        alphaL = Math.max(0, Math.min(1, alphaL));
        alphaG = Math.max(0, Math.min(1, alphaG));

        sec.setLiquidHoldup(alphaL);
        sec.setGasHoldup(alphaG);
      }

      // Ensure consistency: liquidHoldup should equal oilHoldup + waterHoldup
      // If they don't match, trust the oil+water values (from conservative variables)
      double sumOilWater = sec.getOilHoldup() + sec.getWaterHoldup();
      double diff = Math.abs(sec.getLiquidHoldup() - sumOilWater);
      if (diff > 1.0e-12) {
        // Determine which source to trust
        if (sumOilWater > 0.0) {
          // We have oil and/or water holdups - use them as the liquid holdup
          double newLiqHL = sumOilWater;
          double newGasHL = Math.max(0, Math.min(1, 1.0 - newLiqHL));
          sec.setLiquidHoldup(newLiqHL);
          sec.setGasHoldup(newGasHL);
        } else if (sec.getLiquidHoldup() > 0.0) {
          // We have liquid holdup but no oil/water - distribute based on water cut
          double waterCut = sec.getWaterCut();
          if (Double.isNaN(waterCut)) {
            waterCut = 0.5; // Default to 50/50 only if no valid water cut exists
          }
          waterCut = Math.max(0.0, Math.min(1.0, waterCut));
          double newAlphaW = sec.getLiquidHoldup() * waterCut;
          double newAlphaO = sec.getLiquidHoldup() * (1.0 - waterCut);
          sec.setWaterHoldup(newAlphaW);
          sec.setOilHoldup(newAlphaO);
        }
      }

      // Ensure pressure is positive
      if (sec.getPressure() <= 0 || Double.isNaN(sec.getPressure())) {
        sec.setPressure(refPressure); // Reset to inlet pressure
      }

      // Ensure temperature is positive
      if (sec.getTemperature() <= 0 || Double.isNaN(sec.getTemperature())) {
        sec.setTemperature(refTemperature);
      }
    }
  }

  /**
   * Calculate the acoustic, void-wave and slug-film CFL time step for explicit integration.
   *
   * <p>
   * This legacy selector does not bound every momentum-source relaxation time. A newly appearing laminar film can have
   * a much shorter drag timescale even at zero velocity; general phase-appearance stability requires an implicit drag
   * treatment rather than a minimum phase inventory or timestep floor.
   * </p>
   *
   * @return stable time step [s]
   */
  private double calcStableTimeStep() {
    synchronizeConservativeSlugGeometry();
    double minDt = Double.MAX_VALUE;

    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      double gasSpeed = Math.abs(sec.getGasVelocity()) + sec.getGasSoundSpeed();
      double liqSpeed = Math.abs(sec.getLiquidVelocity()) + sec.getLiquidSoundSpeed();
      liqSpeed = Math.max(liqSpeed, Math.max(Math.abs(sec.getOilVelocity()) + sec.getOilSoundSpeed(),
          Math.abs(sec.getWaterVelocity()) + sec.getWaterSoundSpeed()));
      double maxSpeed = Math.max(1.0, Math.max(gasSpeed, liqSpeed));
      if (equations != null) {
        maxSpeed = Math.max(maxSpeed, equations.calcVoidWaveSpeed(sec));
      }
      double secDx = sec.getLength();
      minDt = Math.min(minDt, cflNumber * secDx / maxSpeed);
    }

    return Math.min(minDt, calcSlugFilmTimeStep(true));
  }

  /**
   * Calculate stable time step using convective CFL (material velocities only, no sound speed). Used by the IMEX
   * pressure correction method which handles acoustic waves implicitly.
   *
   * <p>
   * dt_convective = CFL * dx / max(|v_G|, |v_L|)
   * </p>
   *
   * <p>
   * The explicit wall and interphase friction relaxation also limits this step. The acoustic solve does not integrate
   * those momentum sources implicitly, so a convective CFL alone can overshoot drag equilibrium in liquid-rich flow.
   * The local estimate can approach zero for a vanishing viscous film; it is not a general implicit drag solve.
   * </p>
   *
   * @return stable convective time step (s)
   */
  private double calcConvectiveTimeStep() {
    synchronizeConservativeSlugGeometry();
    double minDt = equations == null ? Double.MAX_VALUE
        : cflNumber * equations.calcExplicitMomentumSourceTimeStep(sections);

    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      double secDx = sec.getLength();
      double gasSpeed = Math.abs(sec.getGasVelocity());
      double liqSpeed = Math.abs(sec.getLiquidVelocity());
      liqSpeed = Math.max(liqSpeed, Math.max(Math.abs(sec.getOilVelocity()), Math.abs(sec.getWaterVelocity())));
      double maxMaterialSpeed = Math.max(1.0, Math.max(gasSpeed, liqSpeed));

      // The interfacial pressure term adds a void wave on top of the material velocities.
      if (equations != null) {
        maxMaterialSpeed = Math.max(maxMaterialSpeed, equations.calcVoidWaveSpeed(sec));
      }

      // Include gravity-wave speed for inclined/vertical sections (critical for risers)
      // Gravity waves propagate at ~sqrt(g * D * |sin(theta)| * (rhoL - rhoG) / rhoMix)
      if (enableAdaptiveTimestepping
          && (cellFaceElevationProfile != null || (elevationProfile != null && i < numberOfSections - 1))) {
        double sinTheta = cellFaceElevationProfile != null ? Math.abs(Math.sin(sec.getInclination()))
            : Math.abs(elevationProfile[Math.min(i + 1, elevationProfile.length - 1)] - elevationProfile[i]) / secDx;
        if (sinTheta > 0.01) { // Only for significantly inclined sections
          double rhoG = Math.max(sec.getGasDensity(), 0.1);
          double rhoL = Math.max(sec.getLiquidDensity(), 100.0);
          double alphaG = sec.getGasHoldup();
          double alphaL = sec.getLiquidHoldup();
          double rhoMix = alphaG * rhoG + alphaL * rhoL;
          if (rhoMix > 0.1) {
            double gravWaveSpeed = Math.sqrt(9.81 * diameter * sinTheta * Math.abs(rhoL - rhoG) / rhoMix);
            maxMaterialSpeed = Math.max(maxMaterialSpeed, gravWaveSpeed);
          }
        }
      }

      minDt = Math.min(minDt, cflNumber * secDx / maxMaterialSpeed);
    }

    return Math.min(minDt, calcSlugFilmTimeStep(false));
  }

  /**
   * Synchronize current marker membership before timestep selection decides explicit source ownership.
   *
   * <p>
   * Tracker additions and removals change whether cell friction is advanced by the implicit subcell split. An empty
   * tracker, disabled tracking, or another tracking mode must clear stale equation geometry before the source estimate
   * or a slug-film CFL early return. Reading the current marker list does not advance tracker state.
   * </p>
   */
  private void synchronizeConservativeSlugGeometry() {
    if (equations != null) {
      equations.setConservativeSlugs(enableSlugTracking && slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN
          && lagrangianSlugTracker != null ? lagrangianSlugTracker.getSlugs() : null);
    }
  }

  /** Include reconstructed velocities, interface motion and phase draining in the accepted-step CFL bound. */
  private double calcSlugFilmTimeStep(boolean acoustic) {
    if (!enableSlugTracking || slugTrackingMode != SlugTrackingMode.CONSERVATIVE_LAGRANGIAN
        || lagrangianSlugTracker == null || lagrangianSlugTracker.getSlugCount() == 0) {
      return Double.POSITIVE_INFINITY;
    }
    double minimum = Double.POSITIVE_INFINITY;
    double interfaceSpeed = lagrangianSlugTracker.getMaximumInterfaceSpeed(sections);
    List<LagrangianSlugTracker.SlugBubbleUnit> slugs = lagrangianSlugTracker.getSlugs();
    for (TwoFluidSection cell : sections) {
      SlugFilmCoupling.Reconstruction reconstruction = SlugFilmCoupling.reconstruct(cell, slugs);
      TwoFluidSection[] states = {reconstruction.getBodyState(), reconstruction.getFilmState()};
      double speed = Math.max(1.0, interfaceSpeed);
      for (TwoFluidSection state : states) {
        speed = Math.max(speed, Math.abs(state.getGasVelocity()) + (acoustic ? state.getGasSoundSpeed() : 0.0));
        speed = Math.max(speed, Math.abs(state.getOilVelocity()) + (acoustic ? state.getOilSoundSpeed() : 0.0));
        speed = Math.max(speed, Math.abs(state.getWaterVelocity()) + (acoustic ? state.getWaterSoundSpeed() : 0.0));
      }
      minimum = Math.min(minimum, cflNumber * cell.getLength() / speed);
    }
    // A body face can contain much more liquid than its cell average. A velocity
    // CFL alone can then empty a phase before the interface crosses the cell.
    // Bound the outgoing phase inventory using the actual reconstructed fluxes.
    equations.setConservativeSlugs(slugs);
    double[][] faceFlux = equations.calcPhaseMassFaceFluxes(sections, dx);
    for (int cell = 0; cell < sections.length; cell++) {
      double[] state = sections[cell].getStateVector();
      for (int phase = 0; phase < 3; phase++) {
        double outgoing = Math.max(0.0, -faceFlux[cell][phase]) + Math.max(0.0, faceFlux[cell + 1][phase]);
        if (outgoing > 0.0) {
          minimum = Math.min(minimum, cflNumber * state[phase] * sections[cell].getLength() / outgoing);
        }
      }
    }
    return minimum;
  }

  /**
   * Update thermodynamic properties using flash calculations.
   */
  private void updateThermodynamics() {
    boolean preserveSingleLiquidAcoustics = coupledPressureMomentumEnabled && !includeMassTransfer
        && !componentTransportEnabled && !includeEnergyEquation
        && !(enableHeatTransfer && heatTransferCoefficient > 0.0) && directElectricalHeatingPowerPerMeter == 0.0;
    for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
      TwoFluidSection sec = sections[sectionIndex];
      try {
        if (nonEquilibriumFilmTransfer != null && componentTransport != null) {
          updateNonEquilibriumPhaseProperties(sectionIndex);
          continue;
        }
        SystemInterface flash;
        if (componentTransportEnabled && componentTransport != null) {
          // The flash is reconstructed from the conservative cell inventory. It may
          // update phase properties and identity, but never overwrites component mass.
          flash = componentTransport.createThermodynamicState(sectionIndex, referenceFluid, sec.getPressure(),
              sec.getTemperature());
        } else {
          flash = referenceFluid.clone();
          flash.setPressure(sec.getPressure() / 1e5, "bara"); // Convert Pa to bar
          flash.setTemperature(sec.getTemperature(), "K");

          ThermodynamicOperations ops = new ThermodynamicOperations(flash);
          ops.TPflash();
          flash.initProperties();
        }

        // An equilibrium split changes the liquid composition even when no mass transfers.
        // For a single liquid on the coupled isothermal route, retain the density and
        // sound speed of the acoustic state instead of projecting against that split.
        if (preserveSingleLiquidAcoustics && flash.getNumberOfPhases() > 1 && sec.getGasMassPerLength() == 0.0
            && (sec.getOilMassPerLength() > 0.0 && sec.getWaterMassPerLength() == 0.0 && flash.hasPhaseType("oil")
                || sec.getWaterMassPerLength() > 0.0 && sec.getOilMassPerLength() == 0.0
                    && flash.hasPhaseType("aqueous"))) {
          continue;
        }

        // A flash without a gas-oil split has one merged hydrocarbon phase. Its properties belong to
        // neither phase of a cell that holds both, and the liquid branches below would then zero the
        // oil or water holdup. Keep the last consistent phase properties of the cell instead.
        if (!componentTransportEnabled && lacksOccupiedHydrocarbonPhase(sec, flash)) {
          logger.debug("{}: flash at {} m has no gas-oil split for a cell holding both; phase properties kept",
              getName(), sec.getPosition());
          continue;
        }

        // Update phase properties
        if (flash.hasPhaseType("gas")) {
          sec.setGasDensity(gasDensityForUpdate(sec, flash.getPhase("gas")));
          sec.setGasViscosity(flash.getPhase("gas").getViscosity("kg/msec"));
          sec.setGasSoundSpeed(flash.getPhase("gas").getSoundSpeed());
          sec.setGasEnthalpy(flash.getPhase("gas").getEnthalpy("J/kg"));
        }

        // Handle liquid phases (oil, water, or both)
        boolean hasOil = flash.hasPhaseType("oil");
        boolean hasWater = flash.hasPhaseType("aqueous");
        sec.setPhaseEnthalpies(hasOil ? flash.getPhase("oil").getEnthalpy("J/kg") : 0.0,
            hasWater ? flash.getPhase("aqueous").getEnthalpy("J/kg") : 0.0);

        if (hasOil && hasWater) {
          // Three-phase: combine oil and water as effective liquid
          double rhoOil = oilDensityForUpdate(sec, flash.getPhase("oil"));
          double rhoWater = flash.getPhase("aqueous").getDensity("kg/m3");
          double muOil = flash.getPhase("oil").getViscosity("kg/msec");
          double muWater = flash.getPhase("aqueous").getViscosity("kg/msec");
          double volOil = phaseVolumetricFlow(flash, "oil");
          double volWater = phaseVolumetricFlow(flash, "aqueous");
          double volLiquid = volOil + volWater;

          double waterCut = volLiquid > 0 ? volWater / volLiquid : 0;
          sec.setInputWaterVolumeFraction(waterCut);

          // Update individual phase properties for three-phase tracking
          sec.setOilDensity(rhoOil);
          sec.setWaterDensity(rhoWater);
          sec.setOilViscosity(muOil);
          sec.setWaterViscosity(muWater);

          // Use the same in-situ oil/water property closure as the hydraulic split.
          // A separate Brinkman formula here imposed a different viscosity every flash
          // and prevented the intervening momentum sweeps from reaching a fixed point.
          sec.setOilDensity(rhoOil);
          sec.setWaterDensity(rhoWater);
          sec.setOilViscosity(muOil);
          sec.setWaterViscosity(muWater);
          sec.updateThreePhaseProperties();
          sec.setLiquidPhaseSoundSpeeds(flash.getPhase("oil").getSoundSpeed(),
              flash.getPhase("aqueous").getSoundSpeed());
          sec.setLiquidEnthalpy(calculateLiquidSpecificEnthalpy(flash, sec.getWaterCut()));

        } else if (hasOil) {
          double rhoOil = oilDensityForUpdate(sec, flash.getPhase("oil"));
          sec.setLiquidDensity(rhoOil);
          sec.setOilDensity(rhoOil);
          sec.setOilViscosity(flash.getPhase("oil").getViscosity("kg/msec"));
          sec.setLiquidViscosity(flash.getPhase("oil").getViscosity("kg/msec"));
          sec.setLiquidSoundSpeed(flash.getPhase("oil").getSoundSpeed());
          sec.setLiquidEnthalpy(flash.getPhase("oil").getEnthalpy("J/kg"));
          sec.setWaterCut(0.0);
          sec.setOilFractionInLiquid(1.0);
          sec.setOilHoldup(sec.getLiquidHoldup());
          sec.setWaterHoldup(0.0);
        } else if (hasWater) {
          double rhoWater = flash.getPhase("aqueous").getDensity("kg/m3");
          sec.setLiquidDensity(rhoWater);
          sec.setWaterDensity(rhoWater);
          sec.setWaterViscosity(flash.getPhase("aqueous").getViscosity("kg/msec"));
          sec.setLiquidViscosity(flash.getPhase("aqueous").getViscosity("kg/msec"));
          sec.setLiquidSoundSpeed(flash.getPhase("aqueous").getSoundSpeed());
          sec.setLiquidEnthalpy(flash.getPhase("aqueous").getEnthalpy("J/kg"));
          sec.setWaterCut(1.0);
          sec.setOilFractionInLiquid(0.0);
          sec.setWaterHoldup(sec.getLiquidHoldup());
          sec.setOilHoldup(0.0);
        }
      } catch (Exception e) {
        if (componentTransportEnabled) {
          throw new IllegalStateException("Component thermodynamic synchronization failed for section at position "
              + sec.getPosition() + ": " + e.getMessage(), e);
        }
        logger.warn("Flash calculation failed for section at position {}", sec.getPosition());
      }
    }
  }

  /**
   * Returns the oil density a property update gives a cell.
   *
   * <p>
   * The flash is made on the feed composition at the cell pressure and temperature. Its oil is the equilibrium oil at
   * that pressure, which holds more dissolved gas as pressure rises, so the equilibrium oil density falls with pressure
   * (about -0.55 kg/m3 per bar for a volatile oil between 150 and 250 bara). When the transient moves no mass between
   * gas and oil, resetting the cell to that density swells the oil without adding the gas that would swell it, and a
   * cell that is mostly liquid then expands as its pressure rises. See
   * {@link #frozenCompositionDensity(neqsim.thermo.phase.PhaseInterface, double, double, double, double, double[])} for
   * the update used instead.
   * </p>
   *
   * @param sec cell being updated; its oil density reference is refreshed
   * @param oil oil phase of the equilibrium flash at the cell pressure and temperature
   * @return oil density in kg/m3
   */
  private double oilDensityForUpdate(TwoFluidSection sec, neqsim.thermo.phase.PhaseInterface oil) {
    if (!isFrozenCompositionDensityActive()) {
      return oil.getDensity("kg/m3");
    }
    double[] reference = sec.getOilMassPerLength() > 0.0 ? sec.getOilDensityReference() : null;
    double[] update = frozenCompositionDensity(oil, sec.getOilDensity(), sec.getOilSoundSpeed(), sec.getPressure(),
        sec.getTemperature(), reference);
    sec.setOilDensityReference(java.util.Arrays.copyOfRange(update, 1, update.length));
    return update[0];
  }

  /**
   * Returns the gas density a property update gives a cell.
   *
   * <p>
   * The equilibrium gas of the feed takes up heavier components as pressure rises, so its density rises faster with
   * pressure than a gas of fixed composition does. See
   * {@link #frozenCompositionDensity(neqsim.thermo.phase.PhaseInterface, double, double, double, double, double[])} for
   * the update used instead.
   * </p>
   *
   * @param sec cell being updated; its gas density reference is refreshed
   * @param gas gas phase of the equilibrium flash at the cell pressure and temperature
   * @return gas density in kg/m3
   */
  private double gasDensityForUpdate(TwoFluidSection sec, neqsim.thermo.phase.PhaseInterface gas) {
    if (!isFrozenCompositionDensityActive()) {
      return gas.getDensity("kg/m3");
    }
    double[] reference = sec.getGasMassPerLength() > 0.0 ? sec.getGasDensityReference() : null;
    double[] update = frozenCompositionDensity(gas, sec.getGasDensity(), sec.getGasSoundSpeed(), sec.getPressure(),
        sec.getTemperature(), reference);
    sec.setGasDensityReference(java.util.Arrays.copyOfRange(update, 1, update.length));
    return update[0];
  }

  /**
   * Advance a phase density from its last property update at frozen composition.
   *
   * <p>
   * The target follows the phase's own isothermal compressibility and thermal expansivity from the stored state to the
   * cell state, {@code rhoTarget = rhoRef * exp(kappa * dP - beta * dT)} with the two coefficients averaged over the
   * interval. Without a stored state the target is the equilibrium density.
   * </p>
   *
   * <p>
   * The coupled pressure solve advances density with the phase sound speed, {@code dRho = dP / c2}. A property update
   * that moves the cell density by {@code dRho} therefore moves the cell pressure by about {@code -c2 * dRho} in the
   * next solve. Setting the density straight to a target multiplies a pressure offset from the consistent state by
   * {@code 1 - r}, where {@code r = c2 * dRhoTarget/dP}. For a volatile-oil feed at 80 C the equilibrium-flash gas has
   * {@code r} of 1.5 at 100 bara, 2.0 at 180 bara and 2.6 at 260 bara, so above about 180 bara the pressure of a packed
   * line alternated between updates with growing amplitude; the equilibrium-flash oil has {@code r} of -3 to -4.5, so a
   * liquid-rich cell diverged without alternating. At frozen composition {@code r = rho * c2 * kappa}, the ratio of
   * isothermal to isentropic compressibility, is 1.5 to 1.7 for that gas and 1.25 for the oil. The density step is
   * divided by {@code r} when {@code r} exceeds one, which lands the next solve on the pressure that the frozen
   * composition gives for the cell's mass and volume.
   * </p>
   *
   * @param phase phase of the equilibrium flash at the cell pressure and temperature
   * @param currentDensity phase density the transient holds in the cell in kg/m3
   * @param soundSpeed phase sound speed the coupled pressure solve used since the last update in m/s
   * @param pressure cell pressure in Pa
   * @param temperature cell temperature in K
   * @param reference state stored by the last update, or null when the cell has none
   * @return the phase density to give the cell in kg/m3, followed by the state to store for the next update: target
   * density in kg/m3, pressure in Pa, temperature in K, isothermal compressibility in 1/Pa and thermal expansivity in
   * 1/K
   */
  private double[] frozenCompositionDensity(neqsim.thermo.phase.PhaseInterface phase, double currentDensity,
      double soundSpeed, double pressure, double temperature, double[] reference) {
    double kappa = phase.getIsothermalCompressibility() / 1.0e5; // 1/bar to 1/Pa
    double beta = phase.getIsobaricThermalExpansivity();
    double target = phase.getDensity("kg/m3");
    boolean derivativesUsable = kappa > 0.0 && Double.isFinite(kappa) && Double.isFinite(beta);
    if (derivativesUsable && reference != null && reference[0] > 0.0) {
      boolean referenceDerivatives = reference[3] > 0.0;
      double meanKappa = referenceDerivatives ? 0.5 * (kappa + reference[3]) : kappa;
      double meanBeta = referenceDerivatives ? 0.5 * (beta + reference[4]) : beta;
      double exponent = meanKappa * (pressure - reference[1]) - meanBeta * (temperature - reference[2]);
      if (Double.isFinite(exponent) && Math.abs(exponent) < 0.5) {
        target = reference[0] * Math.exp(exponent);
      }
    }
    double density = target;
    if (derivativesUsable && reference != null && currentDensity > 0.0 && soundSpeed > 0.0) {
      double ratio = currentDensity * soundSpeed * soundSpeed * kappa;
      if (ratio > 1.0 && Double.isFinite(ratio)) {
        density = currentDensity + (target - currentDensity) / ratio;
      }
    }
    return new double[] {density, target, pressure, temperature, derivativesUsable ? kappa : 0.0,
        derivativesUsable ? beta : 0.0};
  }

  /**
   * Tells whether property updates advance gas and oil density at frozen composition.
   *
   * @return true when the option is selected, pressure comes from the coupled solve and no model moves mass between gas
   * and oil
   */
  private boolean isFrozenCompositionDensityActive() {
    return frozenCompositionDensityUpdate && coupledPressureMomentumEnabled && !includeMassTransfer
        && !componentTransportEnabled && nonEquilibriumFilmTransfer == null;
  }

  /**
   * Tells whether a cell holds both gas and oil while the flash has only one hydrocarbon phase.
   *
   * <p>
   * The transient advances the gas and oil mass of a cell separately. An equilibrium flash of the feed at the cell
   * pressure and temperature can still return a single hydrocarbon phase: above the saturation pressure of the feed,
   * and occasionally at isolated conditions inside the two-phase region where the phase split is missed (for example
   * 172.13 bara and 339.28 K for a methane/ethane/n-heptane/n-decane/water feed). Using that merged phase to reset the
   * gas or oil density of the cell leaves the cell volume far from closed, and its pressure collapses within a few
   * steps. A phase counts as held by the cell when it fills more than {@link #OCCUPIED_PHASE_VOLUME_FRACTION} of the
   * cell.
   * </p>
   *
   * @param sec cell to check
   * @param flash equilibrium flash at the cell pressure and temperature
   * @return true if the cell holds both gas and oil and the flash lacks the gas or the oil phase
   */
  private static boolean lacksOccupiedHydrocarbonPhase(TwoFluidSection sec, SystemInterface flash) {
    if (flash.hasPhaseType("gas") && flash.hasPhaseType("oil")) {
      return false;
    }
    double area = sec.getArea();
    double gasDensity = sec.getGasDensity();
    double oilDensity = sec.getOilDensity();
    if (!(area > 0.0) || !(gasDensity > 0.0) || !(oilDensity > 0.0)) {
      return false;
    }
    double gasFraction = sec.getGasMassPerLength() / (gasDensity * area);
    double oilFraction = sec.getOilMassPerLength() / (oilDensity * area);
    return gasFraction > OCCUPIED_PHASE_VOLUME_FRACTION && oilFraction > OCCUPIED_PHASE_VOLUME_FRACTION;
  }

  /**
   * Apply pressure and phase densities from the latest coupled correction.
   *
   * @param state corrected conservative state
   */
  private void applyCoupledPressureMomentumState(double[][] state) {
    double[] pressure = timeIntegrator.getCoupledPressureMomentumPressure();
    double[] gasDensity = timeIntegrator.getCoupledPressureMomentumGasDensity();
    double[] oilDensity = timeIntegrator.getCoupledPressureMomentumOilDensity();
    double[] waterDensity = timeIntegrator.getCoupledPressureMomentumWaterDensity();
    double[] gasSoundSpeed = timeIntegrator.getCoupledPressureMomentumGasSoundSpeed();
    if (pressure == null || gasDensity == null || oilDensity == null || waterDensity == null
        || pressure.length != numberOfSections) {
      throw new IllegalStateException("Coupled pressure-momentum correction did not return a complete cell state");
    }

    for (int cell = 0; cell < numberOfSections; cell++) {
      TwoFluidSection section = sections[cell];
      section.setPressure(pressure[cell]);
      section.setGasDensity(gasDensity[cell]);
      section.setOilDensity(oilDensity[cell]);
      section.setWaterDensity(waterDensity[cell]);
      if (timeIntegrator.getCoupledPressureMomentumGasDensityModel() == GasDensityModel.POLYTROPIC
          && gasSoundSpeed != null && gasSoundSpeed.length == numberOfSections) {
        section.setGasSoundSpeed(gasSoundSpeed[cell]);
      }

      double oilMass = Math.max(state[cell][TwoFluidConservationEquations.IDX_OIL_MASS], 0.0);
      double waterMass = Math.max(state[cell][TwoFluidConservationEquations.IDX_WATER_MASS], 0.0);
      double liquidVolume = oilMass / Math.max(oilDensity[cell], CLOSURE_DENOMINATOR_EPSILON)
          + waterMass / Math.max(waterDensity[cell], CLOSURE_DENOMINATOR_EPSILON);
      if (liquidVolume > CLOSURE_DENOMINATOR_EPSILON) {
        section.setLiquidDensity((oilMass + waterMass) / liquidVolume);
      }
    }
  }

  /**
   * Reconstruct pressure profile from the evolved conservative variables.
   *
   * <p>
   * After mass and momentum are updated by the time integrator, the pressure at each section must be recomputed. The
   * method handles different boundary condition types:
   * </p>
   * <ul>
   * <li>CONSTANT_PRESSURE: Fixed pressure (Dirichlet BC) - backward march from outlet</li>
   * <li>CLOSED: Zero gradient (Neumann BC, dp/dx = 0) - pressure floats based on interior</li>
   * </ul>
   *
   * <p>
   * When both boundaries are CLOSED, pressure evolves from the interior state without external forcing, allowing the
   * system to reach true equilibrium.
   * </p>
   */
  private void reconstructPressureProfile() {
    if (sections == null || numberOfSections < 2) {
      return;
    }
    // The marches below write cell pressures only, so each cell's gradient serves both of its neighbours.
    MarchGradients held = new MarchGradients();

    // Handle different boundary condition combinations
    boolean outletClosed = (outletBCType == BoundaryCondition.CLOSED);
    boolean inletClosed = (inletBCType == BoundaryCondition.CLOSED);
    boolean outletCharacteristic = (outletBCType == BoundaryCondition.CHARACTERISTIC);

    if (outletClosed && inletClosed) {
      // BOTH ENDS CLOSED: True closed system
      // Pressure evolves from interior dynamics only (no external forcing)
      // Use momentum-based pressure reconstruction from interior reference
      reconstructPressureClosedSystem();
    } else if (outletClosed) {
      // OUTLET CLOSED: Use Neumann BC (dp/dx = 0) at outlet
      // Pressure at outlet equals interior cell adjacent to it
      // March forward from inlet (if constant flow/pressure) or use interior reference
      reconstructPressureOutletClosed();
    } else if (outletCharacteristic) {
      // CHARACTERISTIC outlet: pressure is set later by applyCharacteristicOutletBC()
      // For now, do backward march from current outlet pressure (which from previous step
      // was set by the characteristic solver). This provides a smooth profile.
      for (int i = numberOfSections - 2; i >= 0; i--) {
        TwoFluidSection sec = sections[i];
        TwoFluidSection downstream = sections[i + 1];
        double P_new = downstream.getPressure() + pressureDropBetweenCenters(sec, downstream, held);
        P_new = Math.max(1e5, P_new);
        sec.setPressure(P_new);
      }
    } else {
      // OUTLET OPEN (constant pressure): Standard backward march
      // Start from outlet with known pressure (Dirichlet BC)
      sections[numberOfSections - 1].setPressure(transientOutletCellPressure(held));

      // March backward from outlet to inlet
      for (int i = numberOfSections - 2; i >= 0; i--) {
        TwoFluidSection sec = sections[i];
        TwoFluidSection downstream = sections[i + 1];

        double P_new = downstream.getPressure() + pressureDropBetweenCenters(sec, downstream, held);

        // Ensure physically reasonable bound
        P_new = Math.max(1e5, P_new); // Minimum 1 bar

        sec.setPressure(P_new);
      }
    }

    // Apply Neumann BC at inlet if CLOSED (after reconstruction)
    if (inletClosed && !outletClosed) {
      // Inlet pressure = adjacent interior cell (dp/dx = 0)
      sections[0].setPressure(sections[1].getPressure());
    }
  }

  /**
   * Reconstruct pressure for fully closed system (both ends CLOSED).
   *
   * <p>
   * In a closed system, there is no external pressure reference. The simplest stable approach is to NOT modify interior
   * pressures (let them evolve naturally from the transient momentum equations), and ONLY apply Neumann BC at the
   * boundaries.
   * </p>
   *
   * <p>
   * The key insight: the time integrator has already evolved the conservative variables (mass, momentum) consistently.
   * We should not fight that by imposing additional pressure changes. Instead, we just ensure the boundaries have zero
   * pressure gradient.
   * </p>
   */
  private void reconstructPressureClosedSystem() {
    // Do NOT modify interior pressures - they evolve naturally from momentum balance
    // Only apply Neumann BC at boundaries (dp/dx = 0)

    // Outlet: P_outlet = P_interior (copy from adjacent interior cell)
    sections[numberOfSections - 1].setPressure(sections[numberOfSections - 2].getPressure());

    // Inlet: P_inlet = P_interior (copy from adjacent interior cell)
    sections[0].setPressure(sections[1].getPressure());
  }

  /**
   * Reconstruct pressure when outlet is CLOSED (Neumann BC at outlet).
   *
   * <p>
   * Use forward marching from inlet reference, then apply Neumann BC at outlet.
   * </p>
   */
  private void reconstructPressureOutletClosed() {
    // Get inlet reference pressure
    double P_inlet;
    if (inletBCType == BoundaryCondition.CONSTANT_PRESSURE && inletPressureSet) {
      P_inlet = inletPressure;
    } else if (inletBCType == BoundaryCondition.STREAM_CONNECTED) {
      P_inlet = getInletStream().getFluid().getPressure("Pa");
    } else {
      // Use current inlet section pressure as reference
      P_inlet = sections[0].getPressure();
    }

    sections[0].setPressure(P_inlet);

    // March forward from inlet to outlet
    for (int i = 1; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      TwoFluidSection upstream = sections[i - 1];

      // Local pressure gradient from upstream section
      double dPdx = estimatePressureGradient(upstream);

      // P_downstream = P_upstream - dPdx * dx_i (pressure decreases going downstream)
      double P_new = upstream.getPressure() - dPdx * upstream.getLength();

      // Ensure physically reasonable bound
      P_new = Math.max(1e5, P_new); // Minimum 1 bar

      sec.setPressure(P_new);
    }

    // Apply Neumann BC at outlet: P_outlet = P_interior (dp/dx = 0)
    sections[numberOfSections - 1].setPressure(sections[numberOfSections - 2].getPressure());
  }

  /**
   * Checks whether the source-free coupled split solver applies pressure at the physical outlet face.
   *
   * @return true when the prescribed pressure acts at the explicit outlet face
   */
  private boolean usesCoupledOutletFacePressure() {
    return coupledPressureMomentumEnabled && !useConservativeEnergyRecovery
        && (!includeMassTransfer || nonEquilibriumFilmTransfer != null) && cellFaceElevationProfile != null
        && outletPressureSet;
  }

  /**
   * Apply boundary conditions.
   */
  private void applyBoundaryConditions() {
    // Inlet boundary
    TwoFluidSection inlet = sections[0];
    activeInletBoundaryFluid = null;
    equations.setClosedBoundaries(inletBCType == BoundaryCondition.CLOSED, outletBCType == BoundaryCondition.CLOSED);
    // Calibration and every integration stage must use the same external traction.
    equations.setOutletBoundaryPressure(
        outletBCType == BoundaryCondition.CONSTANT_PRESSURE && outletPressureSet ? outletPressure : Double.NaN);
    if (lagrangianSlugTracker != null) {
      lagrangianSlugTracker.setClosedBoundaries(inletBCType == BoundaryCondition.CLOSED,
          outletBCType == BoundaryCondition.CLOSED);
    }
    equations.setInletBoundaryState(null);
    equations.setOutletBoundaryState(null);
    if (isTransientMode && (coupledPressureMomentumEnabled || cellFaceElevationProfile != null)
        && (inletBCType == BoundaryCondition.STREAM_CONNECTED
            || inletBCType == BoundaryCondition.CONSTANT_FLOW && inletMassFlowSet)) {
      // The external face carries the prescribed feed. Editing the first cell instead can
      // change its inventory-derived flux and miss the specified rate at individual RK stages.
      double feedMassFlow = inletBCType == BoundaryCondition.CONSTANT_FLOW ? inletMassFlow
          : getInletStream().getFlowRate("kg/sec");
      equations.setInletBoundaryState(createPrescribedInletFace(inlet, feedMassFlow));
    } else if (inletBCType == BoundaryCondition.STREAM_CONNECTED) {
      // Use inlet stream properties for flow rate and composition
      // NOTE: Inlet PRESSURE is NOT set from stream during transient.
      // It comes from reconstructPressureProfile (backward march from outlet BC).
      // Only the steady-state solver sets inlet P from stream.
      SystemInterface inFluid = getInletStream().getFluid();
      if (!isTransientMode) {
        inlet.setPressure(inFluid.getPressure("Pa"));
      }
      if (!preserveTransientCellTemperature()) {
        inlet.setTemperature(inFluid.getTemperature("K"));
      }

      // Calculate target mass flow rates from inlet stream
      double massFlow = getInletStream().getFlowRate("kg/sec");
      double area = Math.PI * diameter * diameter / 4.0;

      // Get phase mass fractions from inlet stream (these define the BC).
      double[] phaseMassFractions = inletFeedPhaseMassFractions(inFluid);
      double gasMassFraction = phaseMassFractions[0];
      double oilMassFraction = phaseMassFractions[1];
      double waterMassFraction = phaseMassFractions[2];

      double mDotGas = massFlow * gasMassFraction;
      double mDotOil = massFlow * oilMassFraction;
      double mDotWater = massFlow * waterMassFraction;
      double mDotLiq = mDotOil + mDotWater;

      // Retain the physical cell EOS during a transient. Copying densities from the
      // feed pressure changes recovered holdup at fixed conserved phase masses.
      double rhoG = inlet.getGasDensity();
      double rhoOil = inlet.getOilDensity() > 100 ? inlet.getOilDensity() : 700.0;
      double rhoWater = inlet.getWaterDensity() > 100 ? inlet.getWaterDensity() : 1000.0;

      if (!isTransientMode && inFluid.hasPhaseType("gas")) {
        rhoG = inFluid.getPhase("gas").getDensity("kg/m3");
        inlet.setGasDensity(rhoG);
      }
      if (!isTransientMode && inFluid.hasPhaseType("oil")) {
        rhoOil = inFluid.getPhase("oil").getDensity("kg/m3");
        inlet.setOilDensity(rhoOil);
        inlet.setLiquidDensity(rhoOil);
      }
      if (!isTransientMode && inFluid.hasPhaseType("aqueous")) {
        rhoWater = inFluid.getPhase("aqueous").getDensity("kg/m3");
        inlet.setWaterDensity(rhoWater);
      }

      // Get current inlet holdups (from solver state)
      double alphaG = inlet.getGasHoldup();
      double alphaL = inlet.getLiquidHoldup();

      // Calculate velocities to maintain inlet mass flow rates
      // mDot = alpha * rho * v * A => v = mDot / (alpha * rho * A)
      double rhoL = inlet.getLiquidDensity() > 100 ? inlet.getLiquidDensity() : 700.0;
      double vG = calculateFinitePhaseVelocity(mDotGas, alphaG, rhoG, area, 100.0);
      double vL = calculateFinitePhaseVelocity(mDotLiq, alphaL, rhoL, area, 50.0);
      double vOil = mDotOil == 0.0 ? 0.0 : vL;
      double vWater = mDotWater == 0.0 ? 0.0 : vL;

      inlet.setGasVelocity(vG);
      inlet.setLiquidVelocity(vL);
      inlet.setOilVelocity(vOil);
      inlet.setWaterVelocity(vWater);

      // CRITICAL: Enforce inlet water cut from inlet stream
      // The inlet section should have the water cut defined by the inlet stream,
      // not whatever the solver computed. This is a Dirichlet BC for water cut.
      double inletWaterCut = 0.01; // Default
      if (mDotLiq > 0) {
        // Calculate water cut from volume fractions
        if (inFluid.hasPhaseType("oil") && inFluid.hasPhaseType("aqueous")) {
          double volOil = phaseVolumetricFlow(inFluid, "oil");
          double volWater = phaseVolumetricFlow(inFluid, "aqueous");
          if (volOil + volWater > 0) {
            inletWaterCut = volWater / (volOil + volWater);
          }
        } else if (inFluid.hasPhaseType("aqueous")) {
          inletWaterCut = 1.0;
        } else {
          inletWaterCut = 0.0;
        }
      }

      // Apply inlet water cut to redistribute oil and water holdups
      double alphaW_target = alphaL * inletWaterCut;
      double alphaO_target = alphaL * (1.0 - inletWaterCut);
      inlet.setInputWaterVolumeFraction(inletWaterCut);
      inlet.setWaterCut(inletWaterCut);
      inlet.setOilFractionInLiquid(1.0 - inletWaterCut);
      inlet.setWaterHoldup(alphaW_target);
      inlet.setOilHoldup(alphaO_target);

      // The inlet flux uses these primitive boundary values. Do not overwrite the
      // finite-volume phase masses: they are cell inventory advanced by the PDE.
      // Replacing them here would create a domain-volume-scaled mass impulse.
      inlet.setGasMomentumPerLength(inlet.getGasMassPerLength() * inlet.getGasVelocity());
      inlet.setOilMomentumPerLength(inlet.getOilMassPerLength() * inlet.getOilVelocity());
      inlet.setWaterMomentumPerLength(inlet.getWaterMassPerLength() * inlet.getWaterVelocity());
      inlet.setLiquidMomentumPerLength(inlet.getLiquidMassPerLength() * inlet.getLiquidVelocity());
    } else if (inletBCType == BoundaryCondition.CONSTANT_FLOW && inletMassFlowSet) {
      // Use explicit mass flow value (temperature/composition still from inlet stream)
      SystemInterface inFluid = getInletStream().getFluid();
      if (!preserveTransientCellTemperature()) {
        inlet.setTemperature(inFluid.getTemperature("K"));
      }

      double massFlow = inletMassFlow; // Explicit mass flow BC
      double area = Math.PI * diameter * diameter / 4.0;

      // Get phase mass fractions from inlet stream.
      double[] phaseMassFractions = inletFeedPhaseMassFractions(inFluid);
      double gasMassFraction = phaseMassFractions[0];
      double oilMassFraction = phaseMassFractions[1];
      double waterMassFraction = phaseMassFractions[2];

      double mDotGas = massFlow * gasMassFraction;
      double mDotOil = massFlow * oilMassFraction;
      double mDotWater = massFlow * waterMassFraction;
      double mDotLiq = mDotOil + mDotWater;

      // Retain cell EOS densities during a transient, as for a stream-connected inlet.
      double rhoG = inlet.getGasDensity();
      if (!isTransientMode && inFluid.hasPhaseType("gas")) {
        rhoG = inFluid.getPhase("gas").getDensity("kg/m3");
        inlet.setGasDensity(rhoG);
      }
      if (!isTransientMode && inFluid.hasPhaseType("oil")) {
        inlet.setOilDensity(inFluid.getPhase("oil").getDensity("kg/m3"));
        inlet.setLiquidDensity(inFluid.getPhase("oil").getDensity("kg/m3"));
      }

      double alphaG = inlet.getGasHoldup();
      double alphaL = inlet.getLiquidHoldup();

      // Calculate velocities to achieve target mass flow
      double rhoL = inlet.getLiquidDensity() > 100 ? inlet.getLiquidDensity() : 700.0;
      double vG = calculateFinitePhaseVelocity(mDotGas, alphaG, rhoG, area, 100.0);
      double vL = calculateFinitePhaseVelocity(mDotLiq, alphaL, rhoL, area, 50.0);

      inlet.setGasVelocity(vG);
      inlet.setLiquidVelocity(vL);
      inlet.setOilVelocity(mDotOil == 0.0 ? 0.0 : vL);
      inlet.setWaterVelocity(mDotWater == 0.0 ? 0.0 : vL);

      inlet.setGasMomentumPerLength(inlet.getGasMassPerLength() * vG);
      inlet.setLiquidMomentumPerLength(inlet.getLiquidMassPerLength() * vL);
    } else if (inletBCType == BoundaryCondition.CONSTANT_PRESSURE && inletPressureSet) {
      // Conservative thermodynamic transport requires a distinct external donor state. A one-sided acoustic
      // compatibility relation supplies signed face velocity; pressure traction alone cannot advect reservoir mass.
      if (isTransientMode && useConservativeEnergyRecovery) {
        equations.setInletPressureBoundaryState(createPressureDrivenInletFace(inlet));
      } else {
        // Legacy route fixes the inlet cell pressure directly.
        inlet.setPressure(inletPressure);
      }
      if (!preserveTransientCellTemperature()) {
        inlet.setTemperature(getInletStream().getFluid().getTemperature("K"));
      }
    } else if (inletBCType == BoundaryCondition.CLOSED && !(isTransientMode && coupledPressureMomentumEnabled)) {
      // Coupled transients impose zero flow at the external face; the physical cell retains its inertia.
      // Zero velocity at inlet (blocked/no inflow condition)
      // Pressure floats based on mass loss through outlet
      inlet.setGasVelocity(0.0);
      inlet.setLiquidVelocity(0.0);
      inlet.setOilVelocity(0.0);
      inlet.setWaterVelocity(0.0);
      inlet.setGasMomentumPerLength(0.0);
      inlet.setLiquidMomentumPerLength(0.0);
      inlet.setOilMomentumPerLength(0.0);
      inlet.setWaterMomentumPerLength(0.0);
    } else if (inletBCType == BoundaryCondition.CHARACTERISTIC) {
      // Riemann-invariant-based inlet boundary (Toro 2009, Chapter 6)
      // At the inlet, the flow is typically subsonic. In a 1D hyperbolic system the
      // characteristics carry information along dx/dt = v ± c.
      // Incoming characteristic (from outside): carries boundary data (mass flow, composition)
      // Outgoing characteristic (from interior): extrapolated from interior cells
      //
      // Gas Riemann invariants: J+ = v + 2c/(gamma-1), J- = v - 2c/(gamma-1)
      // For an inlet: J+ is prescribed from external data, J- comes from interior.
      applyCharacteristicInletBC(inlet);
    }

    // Outlet boundary
    TwoFluidSection outlet = sections[numberOfSections - 1];
    if (outletBCType == BoundaryCondition.CONSTANT_PRESSURE) {
      if (outletBoundaryFluid != null) {
        equations.setOutletBoundaryState(createPressureOutletFace(outlet, outletBoundaryFluid));
      }
      if (!(isTransientMode && (useConservativeEnergyRecovery || usesCoupledOutletFacePressure()))) {
        outlet.setPressure(transientOutletCellPressure());
      }
    } else if (outletBCType == BoundaryCondition.CLOSED && !(isTransientMode && coupledPressureMomentumEnabled)) {
      // Repeatedly resetting a finite cell's momentum is an artificial impulse, not a closed-face condition.
      // Zero velocity at outlet (blocked/shut-in condition)
      // Pressure floats based on mass accumulation
      outlet.setGasVelocity(0.0);
      outlet.setLiquidVelocity(0.0);
      outlet.setOilVelocity(0.0);
      outlet.setWaterVelocity(0.0);
      outlet.setGasMomentumPerLength(0.0);
      outlet.setLiquidMomentumPerLength(0.0);
      outlet.setOilMomentumPerLength(0.0);
      outlet.setWaterMomentumPerLength(0.0);
    } else if (outletBCType == BoundaryCondition.CHARACTERISTIC) {
      // Riemann-invariant-based outlet boundary
      // At the outlet: J- is prescribed (typically from back-pressure), J+ from interior.
      applyCharacteristicOutletBC(outlet);
    }
  }

  /**
   * Determine whether the evolving physical-cell temperature belongs to the post-step thermal balance.
   *
   * @return true when boundary data must enter through the external thermal flux instead of resetting cell inventory
   */
  private boolean preserveTransientCellTemperature() {
    return isTransientMode && nonEquilibriumFilmTransfer == null
        && (includeEnergyEquation || enableHeatTransfer && heatTransferCoefficient > 0.0 || componentTransportEnabled
            || directElectricalHeatingPowerPerMeter > 0.0);
  }

  /** Build a feed face without modifying any physical cell inventory or equation-of-state state. */
  private TwoFluidSection createPrescribedInletFace(TwoFluidSection cell, double massFlow) {
    if (massFlow <= 0.0) {
      return createPrescribedInletOutflowFace(cell, massFlow);
    }
    return createPrescribedInletFace(cell, massFlow, getInletStream().getFluid());
  }

  /**
   * Build a signed inlet outflow face from the first physical cell.
   *
   * <p>
   * At shut-in the face retains cell properties and transports zero mass. A negative prescribed inlet rate removes the
   * phases actually present in the pipe. It must not flash the external feed and manufacture a boundary mixture. One
   * common face velocity preserves the cell phase split and reproduces the configured total mass rate exactly.
   * </p>
   *
   * @param cell first physical pipe cell
   * @param massFlow signed total inlet mass flow in kg/s
   * @return prescribed face using the cell as donor
   */
  private TwoFluidSection createPrescribedInletOutflowFace(TwoFluidSection cell, double massFlow) {
    TwoFluidSection face = cell.clone();
    double mixtureMassPerVolume = cell.getGasHoldup() * cell.getGasDensity()
        + cell.getOilHoldup() * cell.getOilDensity() + cell.getWaterHoldup() * cell.getWaterDensity();
    if (!Double.isFinite(massFlow) || !(mixtureMassPerVolume > 0.0) || !Double.isFinite(mixtureMassPerVolume)) {
      throw new IllegalStateException("Prescribed inlet outflow requires finite flow and positive cell phase inertia");
    }
    double velocity = massFlow / (face.getArea() * mixtureMassPerVolume);
    face.setGasVelocity(cell.getGasHoldup() > 0.0 ? velocity : 0.0);
    face.setLiquidVelocity(cell.getLiquidHoldup() > 0.0 ? velocity : 0.0);
    face.setOilVelocity(cell.getOilHoldup() > 0.0 ? velocity : 0.0);
    face.setWaterVelocity(cell.getWaterHoldup() > 0.0 ? velocity : 0.0);
    face.setPressure(inletFacePressureFromCells(cell));
    face.updateConservativeVariables();
    return face;
  }

  /**
   * Build a boundary face with the supplied donor properties and admitted phase split.
   *
   * @param cell adjacent physical cell
   * @param massFlow total boundary mass flow in kg/s
   * @param fluid donor fluid supplying intensive properties
   * @return detached boundary face
   */
  private TwoFluidSection createPrescribedInletFace(TwoFluidSection cell, double massFlow, SystemInterface fluid) {
    TwoFluidSection face = cell.clone();
    // Positive prescribed flow can use a detached copy of the connected feed during unsplit preparation.
    // Pressure-reservoir faces pass zero here and carry the phase split of their own flashed donor.
    double[] fractions = massFlow > 0.0 ? inletFeedPhaseMassFractions(fluid) : calculateInletPhaseMassFractions(fluid);
    String[] names = {"gas", "oil", "aqueous"};
    double[] densities = {cell.getGasDensity(), cell.getOilDensity(), cell.getWaterDensity()};
    double[] volumes = new double[3];
    double totalSpecificVolume = 0.0;
    double liquidEnthalpy = 0.0;
    double liquidMassFraction = 0.0;
    for (int phase = 0; phase < 3; phase++) {
      // A shut-in feed (closed choke, zero-rate well) keeps its phase objects but holds no moles.
      // Such a phase defines neither density nor specific enthalpy; the face then keeps the
      // donor-cell values, which carry no flux because the face velocity is zero.
      if (fluid.hasPhaseType(names[phase]) && hasPositivePhaseMass(fluid.getPhase(names[phase]))) {
        double feedDensity = fluid.getPhase(names[phase]).getDensity("kg/m3");
        if (feedDensity > 0.0 && Double.isFinite(feedDensity)) {
          densities[phase] = feedDensity;
        }
        double enthalpy = fluid.getPhase(names[phase]).getEnthalpy("J/kg");
        if (phase == 0) {
          face.setGasEnthalpy(enthalpy);
        } else {
          if (useConservativeEnergyRecovery) {
            face.setPhaseEnthalpies(phase == 1 ? enthalpy : face.getOilEnthalpy(),
                phase == 2 ? enthalpy : face.getWaterEnthalpy());
          }
          liquidEnthalpy += fractions[phase] * enthalpy;
          liquidMassFraction += fractions[phase];
        }
      }
      if (!(densities[phase] > 0.0) || !Double.isFinite(densities[phase])) {
        densities[phase] = phase == 0 ? 1.0 : 1000.0;
      }
      volumes[phase] = fractions[phase] / densities[phase];
      totalSpecificVolume += volumes[phase];
    }
    if (!(totalSpecificVolume > 0.0) || !Double.isFinite(massFlow)) {
      throw new IllegalStateException("Prescribed inlet requires finite flow and positive phase specific volume");
    }
    double alphaGas = volumes[0] / totalSpecificVolume;
    double alphaOil = volumes[1] / totalSpecificVolume;
    double alphaWater = volumes[2] / totalSpecificVolume;
    double liquidFraction = alphaOil + alphaWater;
    double velocity = massFlow * totalSpecificVolume / face.getArea();
    face.setGasDensity(densities[0]);
    face.setOilDensity(densities[1]);
    face.setWaterDensity(densities[2]);
    face.setGasHoldup(alphaGas);
    face.setLiquidHoldup(liquidFraction);
    face.setOilHoldup(alphaOil);
    face.setWaterHoldup(alphaWater);
    face.setWaterCut(liquidFraction > 0.0 ? alphaWater / liquidFraction : 0.0);
    if (liquidFraction > 0.0) {
      face.setLiquidDensity((alphaOil * densities[1] + alphaWater * densities[2]) / liquidFraction);
    }
    if (liquidMassFraction > 0.0) {
      face.setLiquidEnthalpy(liquidEnthalpy / liquidMassFraction);
    }
    face.setGasVelocity(alphaGas > 0.0 ? velocity : 0.0);
    face.setLiquidVelocity(liquidFraction > 0.0 ? velocity : 0.0);
    face.setOilVelocity(alphaOil > 0.0 ? velocity : 0.0);
    face.setWaterVelocity(alphaWater > 0.0 ? velocity : 0.0);
    face.setTemperature(fluid.getTemperature("K"));
    face.setPressure(inletFacePressureFromCells(cell));
    face.updateConservativeVariables();
    return face;
  }

  /**
   * Check whether a feed phase holds enough mass to define intensive properties.
   *
   * <p>
   * A closed wellhead choke or a zero-rate stream keeps its phase objects with zero moles. Intensive properties per
   * unit mass are then undefined, and {@code getEnthalpy("J/kg")} throws.
   * </p>
   *
   * @param phase feed phase
   * @return true when the phase mass is finite and positive
   */
  private static boolean hasPositivePhaseMass(neqsim.thermo.phase.PhaseInterface phase) {
    double mass = phase.getNumberOfMolesInPhase() * phase.getMolarMass();
    return mass > 0.0 && Double.isFinite(mass);
  }

  /**
   * Construct the external donor for reverse phase flow at a pressure outlet.
   *
   * @param cell last interior cell supplying face geometry
   * @param donor external fluid supplying the incoming phase split and properties
   * @return detached donor state at the prescribed outlet pressure
   */
  private TwoFluidSection createPressureOutletFace(TwoFluidSection cell, SystemInterface donor) {
    TwoFluidSection face = createPrescribedInletFace(cell, 0.0, donor);
    face.setPressure(outletPressureSet ? outletPressure : donor.getPressure("Pa"));
    return face;
  }

  /**
   * Build a flashed pressure-reservoir face without mutating the connected stream or a physical pipe cell.
   *
   * @param cell first physical pipe cell
   * @return external donor at the currently prescribed pressure
   */
  private TwoFluidSection createPressureDrivenInletFace(TwoFluidSection cell) {
    SystemInterface reservoir;
    if (inletBoundaryFluid != null && pressureInletReservoirCache != null
        && Double.compare(pressureInletReservoirCachePressure, inletPressure) == 0) {
      reservoir = pressureInletReservoirCache;
    } else {
      reservoir = (inletBoundaryFluid == null ? getInletStream().getFluid() : inletBoundaryFluid).clone();
      try {
        reservoir.setPressure(inletPressure, "Pa");
        new ThermodynamicOperations(reservoir).TPflash();
        reservoir.initProperties();
      } catch (Exception exception) {
        throw new IllegalStateException("Unable to flash the pressure-driven inlet reservoir", exception);
      }
      pressureInletFlashCount++;
      if (inletBoundaryFluid != null) {
        pressureInletReservoirCache = reservoir;
        pressureInletReservoirCachePressure = inletPressure;
      }
    }
    TwoFluidSection face = createPrescribedInletFace(cell, 0.0, reservoir);
    face.setPressure(inletPressure);
    if (reservoir.hasPhaseType("gas")) {
      face.setGasSoundSpeed(reservoir.getPhase("gas").getSoundSpeed());
    }
    boolean hasOil = reservoir.hasPhaseType("oil") && hasPositivePhaseMass(reservoir.getPhase("oil"));
    boolean hasWater = reservoir.hasPhaseType("aqueous") && hasPositivePhaseMass(reservoir.getPhase("aqueous"));
    if (hasOil && hasWater) {
      face.setLiquidPhaseSoundSpeeds(reservoir.getPhase("oil").getSoundSpeed(),
          reservoir.getPhase("aqueous").getSoundSpeed());
    } else if (hasOil || hasWater) {
      face.setLiquidSoundSpeed(reservoir.getPhase(hasOil ? "oil" : "aqueous").getSoundSpeed());
    }
    activeInletBoundaryFluid = reservoir;
    return face;
  }

  /**
   * Pressure at the external inlet face, extrapolated from the two inlet cells.
   *
   * <p>
   * The interior faces carry the mean of two cell pressures, so a face that carries the inlet-cell centre pressure
   * gives the inlet cell only half of its pressure force while it carries the full gravity and friction of the cell. On
   * a 100 m cell at 6 degrees that deficit is 0.4 bar and it seeds an odd-even velocity mode in the first transient
   * step. The second-order extrapolation restores the full force for a locally linear pressure field.
   * </p>
   *
   * @param cell the inlet cell (expected to be {@code sections[0]})
   * @return inlet-face pressure in Pa
   */
  private double inletFacePressureFromCells(TwoFluidSection cell) {
    double pressure = cell.getPressure();
    if (sections == null || numberOfSections < 2 || sections[0] != cell || sections[1] == null) {
      return pressure;
    }
    TwoFluidSection next = sections[1];
    double distance = 0.5 * (cell.getLength() + next.getLength());
    if (!(distance > 0.0) || !Double.isFinite(next.getPressure()) || !Double.isFinite(pressure)) {
      return pressure;
    }
    double face = pressure - 0.5 * cell.getLength() * (next.getPressure() - pressure) / distance;
    return Double.isFinite(face) ? Math.max(0.1 * pressure, face) : pressure;
  }

  /**
   * Get the volumetric flow of one phase as mass flow divided by density.
   *
   * <p>
   * {@code PhaseInterface.getVolume()} reports the untranslated equation-of-state volume, so when a Peneloux volume
   * shift is active it disagrees with {@code getDensity()} by that shift. The error is negligible for gas but reaches
   * roughly 17% for oil and 32% for water on a typical SRK three-phase system, which biases every phase fraction built
   * from it. Mass flow and density are mutually consistent, so phase fractions are built from those instead.
   * </p>
   *
   * @param fluid flashed fluid to query
   * @param phaseName phase type name, for example gas, oil, or aqueous
   * @return volumetric flow in m3/s, or zero when the phase is absent
   */
  private static double phaseVolumetricFlow(SystemInterface fluid, String phaseName) {
    if (!fluid.hasPhaseType(phaseName)) {
      return 0.0;
    }
    double density = fluid.getPhase(phaseName).getDensity("kg/m3");
    if (!(density > 0.0)) {
      return 0.0;
    }
    return fluid.getPhase(phaseName).getFlowRate("kg/sec") / density;
  }

  /**
   * Feed phase mass fractions evaluated at the pipe inlet pressure for a source-free steady solve.
   *
   * <p>
   * The feed stream carries its own nominal pressure. When the inlet pressure is prescribed on the pipe, or follows
   * from a prescribed outlet pressure, the feed enters at that pressure, so the split is flashed there at the inlet
   * temperature. Without a thermodynamic reference fluid the stream state is used as it is.
   * </p>
   *
   * @param inletPressurePa pipe inlet pressure in Pa
   * @return gas, oil and aqueous mass fractions of the feed
   */
  private double[] sourceFreeFeedPhaseMassFractions(double inletPressurePa) {
    SystemInterface feed = getInletStream().getFluid();
    if (useStreamPhaseSplit || referenceFluid == null || hasUnshiftedPreparedPurePhInlet()
        || matchesPreparedPurePhInlet(inletPressurePa, sections[0].getTemperature())) {
      return calculateInletPhaseMassFractions(feed);
    }
    return flashFeedPhaseMassFractions(feed, inletPressurePa, sections[0].getTemperature());
  }

  /**
   * Check whether the connected stream owns the actual admission state, rather than a pressure-boundary solve.
   *
   * @return true for a prepared pure PH feed with no separate specified inlet or outlet pressure
   */
  private boolean hasUnshiftedPreparedPurePhInlet() {
    // In an explicit face mesh the first cell centre is not the admission face. Its pressure drop changes local
    // properties, not the phase rates entering a source-free pipe.
    return !inletPressureSet && !outletPressureSet && hasPreparedPurePhInlet();
  }

  /**
   * Check for a pure gas/liquid pressure-enthalpy inlet whose phase split was provided by the caller.
   *
   * @return whether the steady reference owns a pure two-phase state
   */
  private boolean hasPreparedPurePhInlet() {
    return referenceFluid != null && "PH".equals(getInletStream().getSpecification())
        && referenceFluid.getNumberOfComponents() == 1 && referenceFluid.getNumberOfPhases() == 2
        && referenceFluid.hasPhaseType("gas") && referenceFluid.hasPhaseType("oil");
  }

  /**
   * Recognize a pure gas/liquid PH boundary at the same pressure and temperature as the first steady section.
   *
   * @param pressurePa section pressure in Pa
   * @param temperatureK section temperature in K
   * @return whether the prepared boundary state supplies the phase split
   */
  private boolean matchesPreparedPurePhInlet(double pressurePa, double temperatureK) {
    if (!hasPreparedPurePhInlet()) {
      return false;
    }
    double feedPressurePa = referenceFluid.getPressure("Pa");
    double feedTemperatureK = referenceFluid.getTemperature("K");
    // Allow only roundoff from unit conversion, not a physically shifted inlet pressure boundary.
    return Math.abs(pressurePa - feedPressurePa) <= 4.0 * Math.ulp(feedPressurePa)
        && Math.abs(temperatureK - feedTemperatureK) <= 4.0 * Math.ulp(feedTemperatureK);
  }

  /**
   * Flash an independent feed copy at its admission state.
   *
   * @param feed connected feed
   * @param pressurePa admission pressure in Pa
   * @param temperatureK admission temperature in K
   * @return gas, oil and aqueous mass fractions
   */
  private double[] flashFeedPhaseMassFractions(SystemInterface feed, double pressurePa, double temperatureK) {
    SystemInterface local = feed.clone();
    local.setPressure(pressurePa, "Pa");
    local.setTemperature(temperatureK, "K");
    new ThermodynamicOperations(local).TPflash();
    return calculateInletPhaseMassFractions(local);
  }

  /**
   * Check the intensive variables against the last flash, allowing for numerical noise in an upstream reflash.
   *
   * @param feed connected feed
   * @param pressurePa inlet-cell pressure in Pa
   * @return true if the cached split applies
   */
  private boolean matchesFeedSplit(SystemInterface feed, double pressurePa) {
    if (splitFeed != feed || splitState == null || splitState.length != feed.getNumberOfComponents() + 2
        || Math.abs(pressurePa - splitState[1]) > FEED_SPLIT_PRESSURE_TOLERANCE * pressurePa
        || Math.abs(feed.getTemperature() - splitState[0]) > 1.0e-10 * splitState[0]) {
      return false;
    }
    for (int i = 0; i < feed.getNumberOfComponents(); i++) {
      double z = splitState[i + 2];
      if (Math.abs(feed.getComponent(i).getz() - z) > 1.0e-14 + 1.0e-10 * Math.abs(z)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Source-free prescribed feeds enter at the current inlet-cell pressure when a pressure boundary is set. A change in
   * total rate scales all phase rates immediately. The changing cell pressure changes their split.
   *
   * @param feed connected inlet stream fluid
   * @return gas, oil and aqueous mass fractions for read-only use
   */
  private double[] inletFeedPhaseMassFractions(SystemInterface feed) {
    if (useStreamPhaseSplit || includeMassTransfer || referenceFluid == null || !(outletPressureSet || inletPressureSet)
        || !(feed.getTotalNumberOfMoles() > 0.0)) {
      return calculateInletPhaseMassFractions(feed);
    }
    double pressurePa = sections[0].getPressure();
    if (feed != getInletStream().getFluid()) {
      // Unsplit preparation owns a detached feed and must leave the live admission cache untouched.
      return flashFeedPhaseMassFractions(feed, pressurePa, feed.getTemperature());
    }
    if (!matchesFeedSplit(feed, pressurePa)) {
      double[] fractions = flashFeedPhaseMassFractions(feed, pressurePa, feed.getTemperature());
      double[] state = new double[feed.getNumberOfComponents() + 2];
      state[0] = feed.getTemperature();
      state[1] = pressurePa;
      for (int i = 0; i < feed.getNumberOfComponents(); i++) {
        state[i + 2] = feed.getComponent(i).getz();
      }
      splitState = state;
      splitFractions = fractions;
      splitFeed = feed;
    }
    return splitFractions;
  }

  /**
   * Calculate flashed phase mass fractions from flow rates or, for a static reservoir, phase inventories.
   *
   * @param inFluid flashed boundary fluid
   * @return gas, oil and aqueous mass fractions
   */
  private double[] calculateInletPhaseMassFractions(SystemInterface inFluid) {
    double[] fractions = new double[3];
    double massTotal = inFluid.getFlowRate("kg/sec");

    if (massTotal > 0.0) {
      if (inFluid.hasPhaseType("gas")) {
        fractions[0] = inFluid.getPhase("gas").getFlowRate("kg/sec") / massTotal;
      }
      if (inFluid.hasPhaseType("oil")) {
        fractions[1] = inFluid.getPhase("oil").getFlowRate("kg/sec") / massTotal;
      }
      if (inFluid.hasPhaseType("aqueous")) {
        fractions[2] = inFluid.getPhase("aqueous").getFlowRate("kg/sec") / massTotal;
      }
    }

    double sum = fractions[0] + fractions[1] + fractions[2];
    if (sum <= 0.0) {
      if (inFluid.hasPhaseType("gas")) {
        fractions[0] = inFluid.getPhase("gas").getMass();
      }
      if (inFluid.hasPhaseType("oil")) {
        fractions[1] = inFluid.getPhase("oil").getMass();
      }
      if (inFluid.hasPhaseType("aqueous")) {
        fractions[2] = inFluid.getPhase("aqueous").getMass();
      }
      sum = fractions[0] + fractions[1] + fractions[2];
    }
    if (sum <= 0.0) {
      boolean hasGas = inFluid.hasPhaseType("gas");
      boolean hasOil = inFluid.hasPhaseType("oil");
      boolean hasWater = inFluid.hasPhaseType("aqueous");
      int phaseCount = 0;
      if (hasGas) {
        phaseCount++;
      }
      if (hasOil) {
        phaseCount++;
      }
      if (hasWater) {
        phaseCount++;
      }
      if (phaseCount == 0) {
        fractions[0] = 1.0;
      } else {
        double equalFraction = 1.0 / phaseCount;
        fractions[0] = hasGas ? equalFraction : 0.0;
        fractions[1] = hasOil ? equalFraction : 0.0;
        fractions[2] = hasWater ? equalFraction : 0.0;
      }
      return fractions;
    }

    fractions[0] /= sum;
    fractions[1] /= sum;
    fractions[2] /= sum;
    return fractions;
  }

  /**
   * Apply characteristic (Riemann-invariant) boundary condition at inlet.
   *
   * <p>
   * For subsonic inflow, there are two incoming characteristics (one from outside with boundary data, one from
   * interior). The gas-phase Riemann invariants are:
   * </p>
   * <ul>
   * <li>J+ = v + 2c/(gamma-1) : right-running, carries information from outside at inlet</li>
   * <li>J- = v - 2c/(gamma-1) : left-running, carries information from interior</li>
   * </ul>
   *
   * <p>
   * At the inlet, J+ is specified from the boundary data (inlet stream) and J- is extrapolated from the interior (cell
   * 1). The boundary state is solved from the intersection.
   * </p>
   *
   * @param inlet the inlet section to update
   */
  private void applyCharacteristicInletBC(TwoFluidSection inlet) {
    // Get interior state from cell 1 (first interior cell)
    TwoFluidSection interior = sections[1];

    // Gas phase: use isentropic gas relations with effective gamma
    double gammaEff = 1.3; // Effective ratio of specific heats for gas-condensate
    double cInt = Math.max(interior.getGasSoundSpeed(), 1.0);
    double vInt = interior.getGasVelocity();

    // Outgoing characteristic from interior (J- travels leftward out of domain)
    double Jminus = vInt - 2.0 * cInt / (gammaEff - 1.0);

    // Incoming characteristic from boundary (J+ carries inflow data)
    // Use inlet stream mass flow to determine target velocity
    SystemInterface inFluid = getInletStream().getFluid();
    double massFlow = getInletStream().getFlowRate("kg/sec");
    double area = Math.PI * diameter * diameter / 4.0;
    double rhoG = inlet.getGasDensity();
    if (inFluid.hasPhaseType("gas")) {
      rhoG = inFluid.getPhase("gas").getDensity("kg/m3");
    }
    double alphaG = inlet.getGasHoldup();
    double[] phaseMassFractions = inletFeedPhaseMassFractions(inFluid);
    double vTarget = calculateFinitePhaseVelocity(massFlow * phaseMassFractions[0], alphaG, rhoG, area, 100.0);

    double cTarget = Math.max(inlet.getGasSoundSpeed(), 1.0);
    double Jplus = vTarget + 2.0 * cTarget / (gammaEff - 1.0);

    // Solve for boundary state: v_b = (J+ + J-) / 2, c_b = (gamma-1)/4 * (J+ - J-)
    double vBoundary = 0.5 * (Jplus + Jminus);
    double cBoundary = 0.25 * (gammaEff - 1.0) * (Jplus - Jminus);
    cBoundary = Math.max(cBoundary, 1.0);

    // Corresponding pressure: P_b = P_int * (c_b / c_int)^(2*gamma/(gamma-1))
    double pressureRatio = Math.pow(cBoundary / cInt, 2.0 * gammaEff / (gammaEff - 1.0));
    double Pb = interior.getPressure() * pressureRatio;
    Pb = Math.max(1e5, Pb); // minimum 1 bar

    // Apply to inlet section
    inlet.setGasVelocity(vBoundary);
    inlet.setPressure(Pb);
    if (!preserveTransientCellTemperature()) {
      inlet.setTemperature(inFluid.getTemperature("K"));
    }

    // Liquid phase: use simple upwind for liquid velocity (subsonic liquid always has
    // both characteristics entering at inlet for typical subsonic liquid velocities)
    double rhoL = inlet.getLiquidDensity() > 100 ? inlet.getLiquidDensity() : 700.0;
    double alphaL = inlet.getLiquidHoldup();
    double mDotOil = massFlow * phaseMassFractions[1];
    double mDotWater = massFlow * phaseMassFractions[2];
    double mDotLiq = mDotOil + mDotWater;
    double vL = calculateFinitePhaseVelocity(mDotLiq, alphaL, rhoL, area, 50.0);
    inlet.setLiquidVelocity(vL);
    inlet.setOilVelocity(mDotOil == 0.0 ? 0.0 : vL);
    inlet.setWaterVelocity(mDotWater == 0.0 ? 0.0 : vL);

    // Update momenta consistently
    inlet.setGasMomentumPerLength(inlet.getGasMassPerLength() * vBoundary);
    inlet.setLiquidMomentumPerLength(inlet.getLiquidMassPerLength() * vL);
    inlet.setOilMomentumPerLength(inlet.getOilMassPerLength() * vL);
    inlet.setWaterMomentumPerLength(inlet.getWaterMassPerLength() * vL);
  }

  /**
   * Apply characteristic (Riemann-invariant) boundary condition at outlet.
   *
   * <p>
   * For subsonic outflow, there is one incoming characteristic from outside (back-pressure) and one outgoing from
   * interior. At the outlet:
   * </p>
   * <ul>
   * <li>J- = v - 2c/(gamma-1) : left-running, carries boundary data (back-pressure)</li>
   * <li>J+ = v + 2c/(gamma-1) : right-running, carries information from interior</li>
   * </ul>
   *
   * @param outlet the outlet section to update
   */
  private void applyCharacteristicOutletBC(TwoFluidSection outlet) {
    // Get interior state from second-to-last cell
    TwoFluidSection interior = sections[numberOfSections - 2];

    double gammaEff = 1.3;
    double cInt = Math.max(interior.getGasSoundSpeed(), 1.0);
    double vInt = interior.getGasVelocity();

    // Outgoing characteristic from interior (J+ travels rightward out of domain)
    double Jplus = vInt + 2.0 * cInt / (gammaEff - 1.0);

    // Incoming characteristic from boundary (J- carries back-pressure data)
    // Back-pressure determines the target pressure at outlet
    double Ptarget = outletPressureSet ? outletPressure : outlet.getPressure();

    // Sound speed at target pressure (isentropic relation)
    double cTarget = cInt
        * Math.pow(Ptarget / Math.max(interior.getPressure(), 1e5), (gammaEff - 1.0) / (2.0 * gammaEff));
    cTarget = Math.max(cTarget, 1.0);

    // Estimate velocity at target state for J-
    double vTarget = outlet.getGasVelocity();
    double Jminus = vTarget - 2.0 * cTarget / (gammaEff - 1.0);

    // Solve for boundary state
    double vBoundary = 0.5 * (Jplus + Jminus);
    double cBoundary = 0.25 * (gammaEff - 1.0) * (Jplus - Jminus);
    cBoundary = Math.max(cBoundary, 1.0);

    // Pressure from characteristic sound speed
    double pressureRatio = Math.pow(cBoundary / cInt, 2.0 * gammaEff / (gammaEff - 1.0));
    double Pb = interior.getPressure() * pressureRatio;
    Pb = Math.max(1e5, Pb);

    // Apply: use characteristic pressure (which will be close to target for subsonic)
    outlet.setPressure(Pb);
    outlet.setGasVelocity(Math.max(0, vBoundary)); // only outflow

    // Liquid: extrapolate from interior (outgoing information for subsonic liquid)
    double vLInt = interior.getLiquidVelocity();
    outlet.setLiquidVelocity(Math.max(0, vLInt));
    outlet.setOilVelocity(Math.max(0, vLInt));
    outlet.setWaterVelocity(Math.max(0, vLInt));

    // Update momenta
    outlet.setGasMomentumPerLength(outlet.getGasMassPerLength() * outlet.getGasVelocity());
    outlet.setLiquidMomentumPerLength(outlet.getLiquidMassPerLength() * outlet.getLiquidVelocity());
    outlet.setOilMomentumPerLength(outlet.getOilMassPerLength() * outlet.getOilVelocity());
    outlet.setWaterMomentumPerLength(outlet.getWaterMassPerLength() * outlet.getWaterVelocity());
  }

  /**
   * Update outlet stream with current outlet conditions.
   *
   * <p>
   * Steady-state calculations use the inlet mass flow to enforce global steady closure. After a transient call, the
   * stream exposes the interval-average total outlet flux integrated over the accepted internal stages. Phase-resolved
   * integrals remain available from {@link #getLastMassBalanceReport()}. With named-component transport, the outlet
   * composition also uses those accepted component transfers; its TP flash preserves each component mass flow.
   * </p>
   *
   * <p>
   * Positive outlet flow is normalized before the final TP flash and property initialization. Rate normalization resets
   * phase state, so it must not follow the flash. A zero or reverse net outlet flux publishes an empty fluid; intensive
   * thermodynamic properties are not defined for that empty stream.
   * </p>
   */
  private void updateOutletStream() {
    updateOutletStream(false);
  }

  /**
   * Recombine actual outward phase transfers using the frozen feed phase compositions. A signed gas return belongs to
   * the pressure reservoir and cannot contribute moles to outgoing liquid.
   *
   * @param outlet fluid to flash at the accepted interval-average net flow
   */
  private void applyFrozenOutletComposition(SystemInterface outlet) {
    double[] moles = new double[referenceFluid.getNumberOfComponents()];
    double total = 0.0;
    for (TwoFluidMassBalanceReport.Phase phase : Arrays.asList(TwoFluidMassBalanceReport.Phase.GAS,
        TwoFluidMassBalanceReport.Phase.OIL, TwoFluidMassBalanceReport.Phase.WATER)) {
      double mass = lastMassBalanceReport.getOutletMassKg(phase);
      if (mass <= 0.0) {
        continue;
      }
      String name = phase == TwoFluidMassBalanceReport.Phase.GAS ? "gas"
          : phase == TwoFluidMassBalanceReport.Phase.OIL ? "oil" : "aqueous";
      neqsim.thermo.phase.PhaseInterface donor = referenceFluid.getPhase(name);
      double amount = mass / donor.getMolarMass();
      for (int i = 0; i < moles.length; i++) {
        moles[i] += amount * donor.getComponent(i).getx();
      }
      total += amount;
    }
    for (int i = 0; i < moles.length; i++) {
      moles[i] /= total;
    }
    outlet.setMolarComposition(moles);
  }

  /** Publish with an explicit steady-state context so transient pressure never uses a steady-gradient extrapolation. */
  private void updateOutletStream(boolean steadyPublication) {
    if (sections == null || sections.length == 0) {
      return;
    }

    TwoFluidSection outlet = sections[numberOfSections - 1];
    double publishedPressure = outletStreamPressure(outlet, steadyPublication);
    if (lastComponentConservationReport != null && lastComponentConservationReport.getElapsedTimeSeconds() > 0.0) {
      if (componentTransport == null || !lastComponentConservationReport.isConverged()
          || lastMassBalanceReport == null) {
        throw new IllegalStateException("Component outlet publication requires verified component and phase ledgers");
      }
      double elapsed = lastComponentConservationReport.getElapsedTimeSeconds();
      if (elapsed != lastMassBalanceReport.getElapsedTimeSeconds()) {
        throw new IllegalStateException("Component and phase outlet ledgers must cover the same accepted interval");
      }
      double componentMass = 0.0;
      for (double mass : lastComponentConservationReport.getOutletBoundaryMassKg()) {
        componentMass += mass;
      }
      double phaseMass = lastMassBalanceReport.getOutletMassKg(TwoFluidMassBalanceReport.Phase.TOTAL);
      double tolerance = Math.max(1.0e-10,
          componentConservationTolerance * Math.max(Math.abs(componentMass), Math.abs(phaseMass)));
      if (!Double.isFinite(componentMass) || !Double.isFinite(phaseMass)
          || Math.abs(componentMass - phaseMass) > tolerance) {
        throw new IllegalStateException("Component and phase outlet transfers do not agree");
      }
      SystemInterface componentOutlet = componentTransport.createOutletFluid(referenceFluid, publishedPressure,
          outlet.getTemperature(), elapsed);
      getOutletStream().setFluid(componentOutlet);
      return;
    }
    SystemInterface outFluid = (staggeredMomentum && !steadyPublication ? referenceFluid : getInletStream().getFluid())
        .clone();

    outFluid.setPressure(publishedPressure / 1e5, "bara");
    outFluid.setTemperature(outlet.getTemperature(), "K");

    // Calculate outlet mass flow rate from section state
    double area = Math.PI * diameter * diameter / 4.0;
    double alphaG = outlet.getGasHoldup();
    double alphaL = outlet.getLiquidHoldup();
    double rhoG = outlet.getGasDensity();
    double rhoL = outlet.getLiquidDensity();
    double vG = outlet.getGasVelocity();
    double vL = outlet.getLiquidVelocity();

    // Mass flow from section state (for diagnostics)
    double massFlowFromState = (alphaG * rhoG * vG + alphaL * rhoL * vL) * area;

    // In steady state, mass conservation requires inlet flow = outlet flow. The
    // section-level velocities come from momentum correlations that may not be
    // perfectly consistent with total mass flux.
    double massFlowIn = getInletStream().getFlowRate("kg/sec");
    double massFlowOut = massFlowIn;

    // Transient downstream equipment must see transport and inventory effects,
    // not the current inlet boundary. Use the accepted interval-average outlet
    // flux assembled with the same stage weights as the conservative update.
    if (lastMassBalanceReport != null && lastMassBalanceReport.getElapsedTimeSeconds() > 0.0) {
      massFlowOut = lastMassBalanceReport.getOutletMassKg(TwoFluidMassBalanceReport.Phase.TOTAL)
          / lastMassBalanceReport.getElapsedTimeSeconds();
      if (receivingSeparator != null && !steadyPublication) {
        // The separator accounts for the returned gas itself, so the stream must not subtract it from the liquid.
        massFlowOut = outwardPhaseMassKg() / lastMassBalanceReport.getElapsedTimeSeconds();
      } else {
        warnIfReturnGasIsLost();
      }
    }

    if (massFlowFromState > 0.0 && massFlowOut > 0.0 && Math.abs(massFlowFromState - massFlowOut) / massFlowOut > 0.1) {
      logger.debug("Outlet section state mass flow ({} kg/s) differs from published outlet ({} kg/s) by {}%",
          massFlowFromState, massFlowOut, 100.0 * Math.abs(massFlowFromState - massFlowOut) / massFlowOut);
    }

    if (!Double.isFinite(massFlowOut)) {
      throw new IllegalStateException(
          "Outlet mass flow must be finite: outlet=" + massFlowOut + " kg/s, inlet=" + massFlowIn + " kg/s");
    }
    if (massFlowOut > 0.0) {
      // setTotalFlowRate calls init(0), which discards the equilibrium phase split.
      // Complete every rate mutation before initializing the published state.
      if (staggeredMomentum && !steadyPublication) {
        applyFrozenOutletComposition(outFluid);
      }
      outFluid.setTotalFlowRate(massFlowOut, "kg/sec");
      try {
        if (steadyPublication && usesSteadyAdiabaticEquilibrium()) {
          flashSteadyAdiabaticEquilibrium(outFluid, publishedPressure,
              cellFaceElevationProfile[cellFaceElevationProfile.length - 1]);
        } else {
          new ThermodynamicOperations(outFluid).TPflash();
        }
        outFluid.initProperties();
      } catch (Exception e) {
        throw new IllegalStateException(getName() + ": outlet thermodynamic initialization failed", e);
      }
    } else {
      // Do not flash zero inventory: a closed/clamped outlet must remain empty.
      outFluid.setEmptyFluid();
    }

    getOutletStream().setFluid(outFluid);
    publishedOutletFlow = staggeredMomentum && !steadyPublication ? getOutletStream().getFlowRate("kg/sec")
        : Double.NaN;
  }

  /**
   * Tell once that the equipment after a severe-slugging pipe has replaced the flow that the pipe gave it. A dynamic
   * valve does this, because it calculates a flow of its own. The difference disappears from the plant or is added to
   * it.
   */
  private void warnIfOutletFlowWasChanged() {
    if (changedOutletWarningLogged || Double.isNaN(publishedOutletFlow)) {
      return;
    }
    double flow = getOutletStream().getFlowRate("kg/sec");
    if (Math.abs(flow - publishedOutletFlow) > OUTLET_FLOW_TOLERANCE * Math.max(publishedOutletFlow, flow)) {
      changedOutletWarningLogged = true;
      plantMassLogger.warn(
          "{}: the equipment after the pipe changed its outlet flow from {} to {} kg/s, so the plant does not "
              + "keep its mass. For a choke before a separator, call connectReceivingSeparator(choke, separator)",
          getName(), publishedOutletFlow, flow);
    }
  }

  /**
   * Connect the separator that receives the flow of a severe-slugging riser, so that gas can go both ways.
   *
   * <p>
   * During the liquid build-up of a cycle, gas can flow from the separator back into the riser. A process stream has no
   * negative flow, so without this connection that gas enters the riser without leaving the separator. With the
   * connection:
   * </p>
   * <ul>
   * <li>each transient step of the pipe uses the pressure that the separator had at the start of the step;</li>
   * <li>the outlet stream has only the phases that flowed out, also when gas came back at the same time;</li>
   * <li>the separator takes {@link #getReturnGasRate()} out of its gas phase in the same step.</li>
   * </ul>
   * <p>
   * Run the separator after the pipe with the same time step, as a process system does. The pipe keeps the gas
   * composition of its feed, so the returned mass is exact, and the small difference per component is given by
   * {@link Separator#getReturnGasLedger()}.
   * </p>
   *
   * @param separator separator with the outlet stream of this pipe as a direct inlet, or null to disconnect
   * @throws IllegalStateException if severe slugging is not configured
   * @throws IllegalArgumentException if the outlet stream of this pipe is not an inlet of the separator, or if the
   * separator already has another source of returned gas
   */
  public synchronized void connectReceivingSeparator(Separator separator) {
    if (separator != null) {
      validateReceivingSeparator(separator, getOutletStream(), getName());
    }
    replaceReceivingEquipment(null, separator);
  }

  /**
   * Connect a choke valve and the separator after it, so that the three units share one flow and one pressure balance.
   *
   * <p>
   * A dynamic valve normally calculates its own flow and writes it to its inlet stream. The pipe has then already moved
   * another amount, and the difference disappears from the plant. With this connection:
   * </p>
   * <ul>
   * <li>each internal step of the pipe solves the pressure before the choke together with its own pressures, so that
   * the flow out of the pipe is the flow that the choke passes at its present opening;</li>
   * <li>the choke moves its actuator and passes that flow on to the separator, with an isenthalpic pressure drop;</li>
   * <li>the pressure after the choke is that of the separator at the start of the step;</li>
   * <li>gas can return from the separator through the choke, and the separator gives it from its gas phase. Gas and
   * liquid do not pass each other in the choke: the smaller volume flow is then stopped.</li>
   * </ul>
   * <p>
   * The pressure drop follows the default valve sizing method of NeqSim for liquid and for gas, and adds the volumes of
   * the two phases for a mixture. Other sizing methods are refused. Run pipe, choke and separator in this order with
   * the same time step, as a process system does. An opening that changes in a step has effect on the pipe in the next
   * step. {@link #getOutletPressure()} gives the average pressure before the choke after each step.
   * </p>
   *
   * @param choke dynamic valve fed by the outlet stream of this pipe, with its Kv set
   * @param separator separator with the outlet stream of the choke as a direct inlet
   * @throws IllegalStateException if severe slugging is not configured
   * @throws IllegalArgumentException if the units do not follow each other directly, if the separator already has
   * another source of returned gas, or if the valve type, its sizing method or its Kv cannot be used
   */
  public synchronized void connectReceivingSeparator(ThrottlingValve choke, Separator separator) {
    if (choke == null || separator == null) {
      throw new IllegalArgumentException("Give both the choke and the separator, or use "
          + "connectReceivingSeparator(Separator) for a separator without a choke");
    }
    validateReceivingSeparator(separator, choke.getOutletStream(), choke.getName());
    if (choke.getInletStream() != getOutletStream()) {
      throw new IllegalArgumentException(
          choke.getName() + " must have the outlet stream of " + getName() + " as inlet");
    }
    createOutletChoke(choke, separator.getPressure());
    replaceReceivingEquipment(choke, separator);
  }

  /**
   * Remove the present two-way connection and make a new one.
   *
   * @param choke valve between pipe and separator, or null for none
   * @param separator separator, or null to disconnect
   */
  private void replaceReceivingEquipment(ThrottlingValve choke, Separator separator) {
    if (receivingSeparator != null && receivingSeparator.getReturnGasSource() == this) {
      receivingSeparator.setReturnGasSource(null);
    }
    if (receivingChoke != null) {
      receivingChoke.setFlowGivenByInlet(false);
    }
    receivingSeparator = separator;
    receivingChoke = choke;
    outletChoke = null;
    if (separator != null) {
      separator.setReturnGasSource(this);
    }
    if (choke != null) {
      choke.setFlowGivenByInlet(true);
    }
  }

  /**
   * Check that a separator can be connected.
   *
   * @param separator separator to check
   * @param feed stream that must be one of its inlets
   * @param feedName name of the equipment that gives the stream
   * @throws IllegalStateException if severe slugging is not configured
   * @throws IllegalArgumentException if the stream is not an inlet, or if another riser is connected
   */
  private void validateReceivingSeparator(Separator separator, StreamInterface feed, String feedName) {
    if (!staggeredMomentum) {
      throw new IllegalStateException("Call configureSevereSlugging(...) before connecting the receiving separator");
    }
    boolean direct = false;
    for (StreamInterface inlet : separator.getInletStreams()) {
      direct |= inlet == feed;
    }
    if (!direct) {
      throw new IllegalArgumentException(
          separator.getName() + " must have the outlet stream of " + feedName + " as a direct inlet");
    }
    if (separator.getReturnGasSource() != null && separator.getReturnGasSource() != this) {
      throw new IllegalArgumentException(separator.getName() + " is already connected to another riser");
    }
  }

  /**
   * Read the present opening and sizing data of the choke.
   *
   * @param choke valve after the pipe
   * @param downstreamPressureBara pressure after the valve in bara
   * @return pressure-drop law for one transient call
   * @throws IllegalArgumentException if the valve cannot be represented
   */
  private OutletChoke createOutletChoke(ThrottlingValve choke, double downstreamPressureBara) {
    // Subclasses such as check and relief valves have rules of their own for when they pass flow.
    if (choke.getClass() != ThrottlingValve.class && choke.getClass() != ControlValve.class) {
      throw new IllegalArgumentException(choke.getName() + " must be a ThrottlingValve or a ControlValve, but is a "
          + choke.getClass().getSimpleName());
    }
    var sizing = choke.getMechanicalDesign().getValveSizingMethod();
    if (sizing.getClass() != ControlValveSizing.class) {
      throw new IllegalArgumentException(
          choke.getName() + " must use the default valve sizing method, but uses " + sizing.getClass().getSimpleName());
    }
    if (choke.isCalcOutPressure()) {
      throw new IllegalArgumentException(
          choke.getName() + " calculates its outlet pressure, but the connected equipment gives that pressure");
    }
    double flowCoefficient = choke.getKvAtPresentOpening();
    double gamma = referenceFluid != null && referenceFluid.hasPhaseType("gas")
        ? referenceFluid.getPhase("gas").getGamma2()
        : IEC_REFERENCE_GAMMA;
    double criticalRatio = sizing.getxT() * gamma / IEC_REFERENCE_GAMMA;
    if (!(choke.getKv() > 0.0) || !Double.isFinite(flowCoefficient) || !(criticalRatio > 0.0)
        || !Double.isFinite(criticalRatio)) {
      throw new IllegalArgumentException(
          choke.getName() + " needs a positive Kv and xT, but has Kv=" + choke.getKv() + " and xT=" + sizing.getxT());
    }
    return new OutletChoke(downstreamPressureBara * 1.0e5, OutletChoke.conductanceOf(flowCoefficient), criticalRatio,
        sizing.isAllowChoked());
  }

  /**
   * Connect a choke valve at the inlet, so that the flow into the pipe follows the pressure in the pipe.
   *
   * <p>
   * A dynamic valve normally calculates its flow from the pressure of its outlet stream. A severe-slugging pipe takes
   * that flow as given and does not change that pressure, so the valve does not feel the slugging. With this
   * connection:
   * </p>
   * <ul>
   * <li>each internal step of the pipe solves the pressure of its first cell together with the flow that the choke
   * passes at that pressure. An additional gas space has the same pressure;</li>
   * <li>after the step, the streams before and after the choke get the average flow of the step, and the outlet of the
   * choke gets the pressure of the first cell at the end of the step, with the enthalpy before the choke;</li>
   * <li>the choke moves its actuator when it runs. Run the choke before the pipe with the same time step, as a process
   * system does;</li>
   * <li>the choke does not pass flow back. The flow is zero while the pipe has the higher pressure.</li>
   * </ul>
   * <p>
   * The flow law is that of {@link #connectReceivingSeparator(ThrottlingValve, Separator)}. For gas alone and for
   * liquid alone it is the default valve sizing method of NeqSim. For a mixture it also counts the expansion of the
   * gas, so a connected valve can pass less than the same valve without the connection. The pressure before the choke
   * is that of its inlet stream at the start of the step. The pipe keeps the phases of the feed that it was initialized
   * with, and the flow enters with those phase fractions. The feed composition must therefore stay the same.
   * </p>
   *
   * @param choke dynamic valve whose outlet stream is the inlet of this pipe, with its Kv set, or null to disconnect
   * @throws IllegalStateException if severe slugging is not configured, or if another unit decides the flow of the
   * valve
   * @throws IllegalArgumentException if the valve is not directly before the pipe, or if its type, its sizing method or
   * its Kv cannot be used
   */
  public synchronized void connectInletChoke(ThrottlingValve choke) {
    if (choke != null) {
      if (!staggeredMomentum) {
        throw new IllegalStateException("Call configureSevereSlugging(...) before connecting the inlet choke");
      }
      if (choke.getOutletStream() != getInletStream()) {
        throw new IllegalArgumentException(
            getName() + " must have the outlet stream of " + choke.getName() + " as inlet");
      }
      createOutletChoke(choke, choke.getOutletStream().getPressure("bara"));
      if (choke != feedChoke) {
        if (choke.isFlowGivenByOutlet()) {
          throw new IllegalStateException(choke.getName() + " is already connected to other equipment");
        }
        choke.setFlowGivenByOutlet(true);
      }
    }
    if (feedChoke != null && feedChoke != choke) {
      feedChoke.setFlowGivenByOutlet(false);
    }
    feedChoke = choke;
    inletChoke = null;
  }

  /**
   * Read the opening of the inlet choke and the fluid before it, for one transient call.
   *
   * @return fluid before the choke with its phases and a flow above zero, or null without a connected choke
   * @throws IllegalStateException if the choke or the feed cannot be used in this step
   */
  private SystemInterface readFeedChoke() {
    if (feedChoke == null) {
      return null;
    }
    if (!staggeredMomentum || inletBCType != BoundaryCondition.STREAM_CONNECTED || referenceFluid == null) {
      throw new IllegalStateException("The inlet choke needs severe slugging, a stream-connected inlet and a pipe that "
          + "is initialized with run(); otherwise disconnect it with connectInletChoke(null)");
    }
    if (feedChoke.getCalculateSteadyState() || !feedChoke.isFlowGivenByOutlet()) {
      throw new IllegalStateException(feedChoke.getName()
          + " must be dynamic and connected; call setCalculateSteadyState(false) on it and connect it again");
    }
    SystemInterface feed = feedChoke.getInletStream().getFluid().clone();
    if (!(feed.getTotalNumberOfMoles() > 0.0)) {
      // The choke stood still, so the stream has a composition and a state but no amount to calculate volumes from.
      feed.setTotalNumberOfMoles(1.0);
      new ThermodynamicOperations(feed).TPflash();
    }
    feed.initProperties();
    requireFeedComposition(feed);
    OutletChoke valveData = createOutletChoke(feedChoke, feed.getPressure("bara"));
    double mass = feed.getTotalNumberOfMoles() * feed.getMolarMass();
    double gasVolume = 0.0;
    double liquidVolume = 0.0;
    for (int phase = 0; phase < feed.getNumberOfPhases(); phase++) {
      double volume = feed.getPhase(phase).getMass() / feed.getPhase(phase).getDensity("kg/m3") / mass;
      if (feed.getPhase(phase).getType() == PhaseType.GAS) {
        gasVolume += volume;
      } else {
        liquidVolume += volume;
      }
    }
    if (!(gasVolume + liquidVolume > 0.0) || !Double.isFinite(gasVolume + liquidVolume)) {
      throw new IllegalStateException(feedChoke.getName() + " has no valid density of the fluid before it");
    }
    double[] fractions = calculateInletPhaseMassFractions(referenceFluid);
    inletChoke = new InletChoke(feed.getPressure("bara") * 1.0e5, valveData.conductance(), valveData.criticalRatio(),
        valveData.limited(), gasVolume, liquidVolume, fractions[0], fractions[1], fractions[2]);
    return feed;
  }

  /**
   * Check that the fluid before the inlet choke still has the composition that initialized the pipe.
   *
   * @param feed fluid before the choke
   * @throws IllegalStateException if the components or their fractions have changed
   */
  private void requireFeedComposition(SystemInterface feed) {
    boolean same = Arrays.equals(referenceFluid.getComponentNames(), feed.getComponentNames());
    for (int i = 0; same && i < feed.getNumberOfComponents(); i++) {
      same = Math.abs(feed.getComponent(i).getz() - referenceFluid.getComponent(i).getz()) <= 1.0e-8;
    }
    if (!same) {
      throw new IllegalStateException("Reinitialize " + getName() + " with run() after a change of the composition "
          + "before " + feedChoke.getName());
    }
  }

  /**
   * Give the streams of the inlet choke the flow that the pipe took in the completed transient call.
   *
   * @param feed fluid before the choke, or null without a connected choke
   * @param id calculation identifier
   */
  private void publishFeedChokeFlow(SystemInterface feed, UUID id) {
    if (feed != null) {
      feedChoke.passFlowFromOutlet(feed, staggeredStep.meanFeedRate(), sections[0].getPressure() / 1.0e5, id);
    }
  }

  /** Use the present pressure of the connected separator as the outlet pressure of the next step. */
  private void useReceivingSeparatorPressure() {
    if (receivingSeparator == null) {
      return;
    }
    if (!staggeredMomentum || receivingSeparator.getReturnGasSource() != this) {
      throw new IllegalStateException("The receiving separator needs severe slugging and a two-way connection. Call "
          + "configureSevereSlugging(...) and connectReceivingSeparator(...) again, or disconnect the separator");
    }
    if (receivingSeparator.getCalculateSteadyState()) {
      throw new IllegalStateException(receivingSeparator.getName()
          + " must be dynamic to supply returned gas; call setCalculateSteadyState(false) on it");
    }
    if (receivingChoke == null) {
      setOutletPressure(receivingSeparator.getPressure(), "bara");
      return;
    }
    if (receivingChoke.getCalculateSteadyState() || !receivingChoke.isFlowGivenByInlet()) {
      throw new IllegalStateException(receivingChoke.getName()
          + " must be dynamic and connected; call setCalculateSteadyState(false) on it and connect it again");
    }
    outletChoke = createOutletChoke(receivingChoke, receivingSeparator.getPressure());
    // The choke and the pipe must use the same pressure after the choke in this step.
    receivingChoke.getOutletStream().setPressure(receivingSeparator.getPressure(), "bara");
  }

  /**
   * Get the average rate of gas that flowed back through the outlet in the last transient call of a severe-slugging
   * pipe. It is the net gas flow of the call, so gas that went out and back within the same call is not counted.
   *
   * @return rate in kg/s, zero when the net gas flow was outward or there is no accepted transient call
   */
  @Override
  public double getReturnGasRate() {
    if (!staggeredMomentum || lastMassBalanceReport == null || !(lastMassBalanceReport.getElapsedTimeSeconds() > 0.0)) {
      return 0.0;
    }
    double gasOut = lastMassBalanceReport.getOutletMassKg(TwoFluidMassBalanceReport.Phase.GAS);
    return Math.max(0.0, -gasOut / lastMassBalanceReport.getElapsedTimeSeconds());
  }

  /** {@inheritDoc} The pipe stores returned gas with the gas composition of its feed. */
  @Override
  public double getReturnGasMassFraction(String componentName) {
    if (referenceFluid == null || !referenceFluid.hasPhaseType("gas")
        || !referenceFluid.getPhase("gas").hasComponent(componentName)) {
      return 0.0;
    }
    var gas = referenceFluid.getPhase("gas");
    var component = gas.getComponent(componentName);
    return component.getx() * component.getMolarMass() / gas.getMolarMass();
  }

  /**
   * Add the phases that flowed out in the last transient call. Gas that came back does not reduce the sum.
   *
   * @return outward mass in kg, exactly zero when no phase flowed out
   */
  private double outwardPhaseMassKg() {
    double mass = 0.0;
    for (TwoFluidMassBalanceReport.Phase phase : Arrays.asList(TwoFluidMassBalanceReport.Phase.GAS,
        TwoFluidMassBalanceReport.Phase.OIL, TwoFluidMassBalanceReport.Phase.WATER)) {
      mass += Math.max(0.0, lastMassBalanceReport.getOutletMassKg(phase));
    }
    return mass;
  }

  /** Tell once that the outlet stream does not show gas coming back, which matters when a vessel follows the pipe. */
  private void warnIfReturnGasIsLost() {
    if (!returnGasWarningLogged && getReturnGasRate() > 0.0) {
      returnGasWarningLogged = true;
      logger.warn("{}: gas flows back through the outlet, and the outlet stream cannot carry it. If a separator "
          + "follows, call connectReceivingSeparator(...) to keep its mass balance", getName());
    }
  }

  /**
   * Select the external face pressure for the explicit terrain convention.
   *
   * <p>
   * A constant-pressure outlet always uses its boundary value. Other steady outlets use the half-cell extrapolation of
   * the accepted steady midpoint. Transient outlets retain the current boundary-section value; no steady momentum
   * gradient is applied to an evolving state. The legacy terrain convention retains its previous section pressure.
   * </p>
   */
  private double outletStreamPressure(TwoFluidSection outlet, boolean steadyPublication) {
    if (staggeredMomentum && outletBCType == BoundaryCondition.CONSTANT_PRESSURE) {
      return outletPressure;
    }
    if (cellFaceElevationProfile != null) {
      if (outletBCType == BoundaryCondition.CONSTANT_PRESSURE) {
        return outletPressure;
      }
      if (steadyPublication) {
        return steadyOutletFacePressure();
      }
    }
    return outlet.getPressure();
  }

  /**
   * Update result arrays from section states.
   *
   * <p>
   * Array length equals numberOfSections, with each element representing the section midpoint values.
   * </p>
   */
  private void updateResultArrays() {
    if (sections == null) {
      return;
    }

    // Array length equals number of sections
    pressureProfile = new double[numberOfSections];
    temperatureProfile = new double[numberOfSections];
    liquidHoldupProfile = new double[numberOfSections];
    gasVelocityProfile = new double[numberOfSections];
    liquidVelocityProfile = new double[numberOfSections];

    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      pressureProfile[i] = sec.getPressure();
      temperatureProfile[i] = sec.getTemperature();
      liquidHoldupProfile[i] = sec.getLiquidHoldup();
      gasVelocityProfile[i] = sec.getGasVelocity();
      liquidVelocityProfile[i] = sec.getLiquidVelocity();
    }
    refreshThermalRiskFlags();
  }

  /**
   * Compare the published temperature of every section with the hydrate and wax thresholds.
   *
   * <p>
   * The energy sweep starts at the second section and is skipped when no thermal mechanism is active. Deriving the
   * flags from the published profile covers the inlet section and isothermal lines too, and keeps the flags valid when
   * a threshold is set after the calculation.
   * </p>
   */
  private void refreshThermalRiskFlags() {
    if (temperatureProfile == null || temperatureProfile.length != numberOfSections) {
      return;
    }
    // New arrays, so that flags a caller has read from an earlier calculation stay unchanged.
    hydrateRiskSections = new boolean[numberOfSections];
    waxRiskSections = new boolean[numberOfSections];
    for (int section = 0; section < numberOfSections; section++) {
      updateThermalRiskFlags(section, temperatureProfile[section]);
    }
  }

  // ============ Result access methods ============

  /** Gross inconsistency screen for published transient results, independent of solver convergence tolerances. */
  private static final double TRANSIENT_VOLUME_ERROR_LIMIT = 0.10;

  /**
   * Measure cell filling directly from the current conservative inventories and phase densities.
   *
   * <p>
   * In a finite volume of length L and area A the phase volumes must sum to A L. The common length cancels when using
   * mass per unit length. The normalized holdups returned by primitive recovery lose this information. Unlike
   * {@link #getCoupledPressureMomentumVolumeResidual()}, this check also covers the legacy pressure march and measures
   * the published state, not an internal pressure iteration.
   * </p>
   *
   * @return largest absolute fractional volume mismatch over all cells, NaN before initialization, or positive infinity
   * for an invalid inventory, occupied-phase density or area
   */
  public synchronized double getMaximumRelativeCellVolumeResidual() {
    if (sections == null || sections.length == 0) {
      return Double.NaN;
    }
    double maximum = 0.0;
    for (TwoFluidSection cell : sections) {
      double area = cell.getArea();
      double occupied = occupiedArea(cell.getGasMassPerLength(), cell.getGasDensity())
          + occupiedArea(cell.getOilMassPerLength(), cell.getOilDensity())
          + occupiedArea(cell.getWaterMassPerLength(), cell.getWaterDensity());
      if (!(area > 0.0) || !Double.isFinite(area) || !Double.isFinite(occupied)) {
        return Double.POSITIVE_INFINITY;
      }
      maximum = Math.max(maximum, Math.abs(occupied / area - 1.0));
    }
    return maximum;
  }

  private static double occupiedArea(double massPerLength, double density) {
    if (massPerLength == 0.0) {
      return 0.0;
    }
    if (!(massPerLength > 0.0) || !(density > 0.0) || !Double.isFinite(density)) {
      return Double.POSITIVE_INFINITY;
    }
    return massPerLength / density;
  }

  /**
   * Legacy primitive recovery can clip a published velocity even when pressure coupling closes the cell volume. Reuse
   * the adaptive acceptance test with the unclipped momentum and phase masses. Check the published speed first to avoid
   * allocating a state vector for ordinary cells. Conservative energy recovery does not impose these caps.
   *
   * @return the first resolved phase at a recovery bound, or null for an unclipped endpoint
   */
  private String transientVelocityWarning() {
    if (useConservativeEnergyRecovery || sections == null) {
      return null;
    }
    for (TwoFluidSection cell : sections) {
      if (Math.abs(cell.getGasVelocity()) >= GAS_VELOCITY_RECOVERY_BOUND
          || Math.abs(cell.getOilVelocity()) >= LIQUID_VELOCITY_RECOVERY_BOUND
          || Math.abs(cell.getWaterVelocity()) >= LIQUID_VELOCITY_RECOVERY_BOUND) {
        String warning = describeEngagedVelocityLimiter(cell.getStateVector(), cell.getPosition());
        if (warning != null) {
          return warning;
        }
      }
    }
    return null;
  }

  /**
   * Screen the current transient endpoint for a gross volume mismatch above 10% or a resolved phase at its velocity
   * recovery bound. The result is also invalid after a transient interval that stopped with an exception and kept its
   * accepted substeps, until an interval is completed or {@link #run(UUID)} is called. A transactional interval that
   * fails leaves the pipe at the last complete interval, so it does not change this result. This diagnostic does not
   * change the step, reject the result or certify transient accuracy.
   *
   * @return true if the inherited checks pass, the last interval is complete and both transient screens pass
   */
  @Override
  public synchronized boolean isSimulationValid() {
    return super.isSimulationValid() && !transientIntervalIncomplete
        && (lastMassBalanceReport == null || (getMaximumRelativeCellVolumeResidual() <= TRANSIENT_VOLUME_ERROR_LIMIT
            && transientVelocityWarning() == null));
  }

  /** {@inheritDoc} */
  @Override
  public synchronized List<String> getSimulationValidationErrors() {
    List<String> errors = super.getSimulationValidationErrors();
    if (transientIntervalIncomplete) {
      errors
          .add(getName() + ": the last transient interval stopped before it was complete. The results are for the last "
              + "accepted substep, at " + simulationTime + " s.");
    }
    if (lastMassBalanceReport != null) {
      double residual = getMaximumRelativeCellVolumeResidual();
      if (!Double.isFinite(residual) || residual > TRANSIENT_VOLUME_ERROR_LIMIT) {
        errors.add(getName() + ": transient cell-volume mismatch (maximum relative error " + residual + ", limit "
            + TRANSIENT_VOLUME_ERROR_LIMIT + "). Check pressure coupling and phase inventories.");
      }
      String warning = transientVelocityWarning();
      if (warning != null) {
        errors.add(getName() + ": " + warning + " (velocity before clipping).");
      }
    }
    return errors;
  }

  /**
   * Get the total gas, oil, and water mass stored in the computational domain.
   *
   * <p>
   * The inventory is integrated directly from the conservative phase masses per unit length. It is therefore suitable
   * for checking the finite-volume balance {@code M(t + dt) - M(t) = integral(mDotIn - mDotOut) dt} for cases without
   * external mass sources.
   * </p>
   *
   * @return total domain mass in kg
   */
  public double getTotalMassInventory() {
    double[] phaseMasses = getPhaseMassInventoriesKg();
    return phaseMasses[0] + phaseMasses[1] + phaseMasses[2];
  }

  private double[] getPhaseMassInventoriesKg() {
    double[] phaseMasses = new double[3];
    if (sections == null) {
      return phaseMasses;
    }

    for (TwoFluidSection sec : sections) {
      double sectionLength = sec.getLength();
      phaseMasses[0] += sec.getGasMassPerLength() * sectionLength;
      phaseMasses[1] += sec.getOilMassPerLength() * sectionLength;
      phaseMasses[2] += sec.getWaterMassPerLength() * sectionLength;
    }
    return phaseMasses;
  }

  /**
   * Get the discrete mass balance from the most recent {@link #runTransient(double, UUID)} call.
   *
   * <p>
   * Boundary fluxes and source terms are integrated with the same stage weights as the configured time integrator. The
   * report includes gas, oil, water, combined-liquid, and total residuals in kg and relative form. A steady-state
   * {@link #run(UUID)} clears the previous report.
   * </p>
   *
   * <p>
   * A {@code ProcessSystem} can divide its timestep into sub-steps and call the pipe once for each. This report then
   * covers only the last sub-step. Use {@link #getProcessStepMassBalanceReport()} for the whole process step.
   * </p>
   *
   * @return last transient mass-balance report, or {@code null} before a transient call
   */
  public TwoFluidMassBalanceReport getLastMassBalanceReport() {
    return lastMassBalanceReport;
  }

  /**
   * Get the discrete mass balance over the most recent {@code ProcessSystem.runTransient(dt, id)} call, summed over all
   * its sub-steps.
   *
   * <p>
   * Without sub-steps, or when the pipe is run directly, this is the same as {@link #getLastMassBalanceReport()}. If a
   * process step fails, the report covers what the pipe accepted before the failure, so compare
   * {@link TwoFluidMassBalanceReport#getElapsedTimeSeconds()} with the requested step.
   * </p>
   *
   * @return mass balance of the last process step, or {@code null} when the pipe did not advance in it
   */
  public TwoFluidMassBalanceReport getProcessStepMassBalanceReport() {
    return processStepMassBalanceReport;
  }

  /**
   * Get the thermal-energy balance from the most recent transient thermal update.
   *
   * <p>
   * The report integrates fluid and wall energy changes, conservative-face sensible advection, the optional
   * Joule-Thomson source, component-resolved interphase latent heat, and ambient heat loss over the accepted internal
   * substeps. It is intended for closed-domain thermal validation; its stored-energy terms do not make it a complete
   * control-volume energy balance for open-boundary inventory changes. It is cleared by steady-state
   * {@link #run(UUID)}. Without component transport it remains {@code null} when external heat transfer is disabled;
   * component transport evaluates the thermal step even with zero external heat transfer so sensible advection and
   * latent heat remain coupled.
   * </p>
   *
   * @return last thermal-energy balance report, or {@code null} when no thermal transient was evaluated
   */
  public TwoFluidThermalEnergyBalanceReport getLastThermalEnergyBalanceReport() {
    return lastThermalEnergyBalanceReport;
  }

  /**
   * Select finite-rate, independently directed component transfer in isothermal Euler transients.
   *
   * @param closure immutable closure, or null to retain the default equilibrium-relaxation path
   */
  public void setNonEquilibriumFilmTransfer(NonEquilibriumFilmTransfer closure) {
    if (closure != null && (hydrocarbonPoolTransfer != null || filmInterphaseTransfer != null)) {
      throw new IllegalStateException("Aqueous-film and hydrocarbon-pool transfer cannot own the same stage");
    }
    nonEquilibriumFilmTransfer = closure;
  }

  /**
   * Select conservative finite-rate gas/oil pool transfer for shutdown and restart studies.
   *
   * <p>
   * The closure is opt-in and requires conservative-energy recovery, named-component transport, mass transfer and the
   * Euler integrator. Its coefficients remain explicit model inputs rather than an embedded predictive correlation.
   * </p>
   *
   * @param closure immutable closure, or null to retain equilibrium relaxation
   */
  public void setHydrocarbonPoolTransfer(HydrocarbonPoolTransfer closure) {
    if (closure != null && (nonEquilibriumFilmTransfer != null || filmInterphaseTransfer != null)) {
      throw new IllegalStateException("Hydrocarbon-pool and aqueous-film transfer cannot own the same stage");
    }
    hydrocarbonPoolTransfer = closure;
    lastHydrocarbonPoolTransferResult = null;
  }

  /**
   * Select non-equilibrium transfer between gas, oil and aqueous phase from the multicomponent film model of the
   * fluid-mechanics package.
   *
   * <p>
   * Opt-in. It requires conservative-energy recovery, named-component transport, mass transfer and the Euler
   * integrator, and replaces the relaxation-time source: each wet cell exchanges components at the Maxwell-Stefan film
   * fluxes for its own flow state. See {@link FilmInterphaseTransfer} for scope and assumptions.
   * </p>
   *
   * @param closure settings to copy into a fresh pipe-owned closure, or null to use equilibrium relaxation
   */
  public void setFilmInterphaseTransfer(FilmInterphaseTransfer closure) {
    if (closure != null && (nonEquilibriumFilmTransfer != null || hydrocarbonPoolTransfer != null)) {
      throw new IllegalStateException("Only one finite-rate transfer closure can own a stage");
    }
    filmInterphaseTransfer = closure == null ? null : closure.copyConfiguration();
    lastFilmInterphaseTransferResult = null;
  }

  /**
   * Get diagnostics from the latest film-transfer source stage.
   *
   * @return result, or null before a film-transfer transient has run
   */
  public FilmInterphaseTransfer.Result getLastFilmInterphaseTransferResult() {
    return lastFilmInterphaseTransferResult;
  }

  /**
   * Get diagnostics from the latest accepted hydrocarbon-pool source stage.
   *
   * @return immutable result, or null before a pool-transfer transient is accepted
   */
  public HydrocarbonPoolTransfer.Result getLastHydrocarbonPoolTransferResult() {
    return lastHydrocarbonPoolTransferResult;
  }

  /**
   * Configure residual aqueous liquid independently from the flowing inlet before run(). The inlet must contain the
   * same named-component slate, including zero-flow MEG if needed. The specified liquid starts at rest. Gas velocity is
   * retained from steady gas initialization; the resulting state is a transient initial condition, not a converged
   * two-phase steady state.
   *
   * <p>
   * A seeded film selects the coupled pressure-momentum correction unless
   * {@link #setEnableCoupledPressureMomentum(boolean)} was called: the split pressure reconstruction does not hold the
   * gas flow once the seeding has cleared the steady momentum correction. Give the pipe a cell-face elevation profile
   * and an outlet pressure so the outlet pressure acts on the outlet face.
   * </p>
   *
   * @param liquid homogeneous liquid composition at the initial temperature and pressure
   * @param holdup aqueous volume fraction [0, 1) in each physical cell
   */
  public void setInitialAqueousFilm(SystemInterface liquid, double[] holdup) {
    if (liquid == null || liquid.getNumberOfPhases() != 1 || !liquid.hasPhaseType("aqueous") || holdup == null
        || holdup.length == 0) {
      throw new IllegalArgumentException("Initial film requires a liquid and a nonempty holdup profile");
    }
    for (double value : holdup) {
      if (!Double.isFinite(value) || value < 0.0 || value >= 1.0) {
        throw new IllegalArgumentException("Initial aqueous holdup must be finite in [0, 1)");
      }
    }
    initialAqueousFluid = liquid.clone();
    initialAqueousHoldup = holdup.clone();
  }

  /** Install the configured independent aqueous inventory after steady gas initialization. */
  private void initializeAqueousInventory() {
    if (nonEquilibriumFilmTransfer == null || initialAqueousHoldup.length != sections.length
        || !referenceFluid.hasPhaseType("gas") || referenceFluid.getNumberOfPhases() != 1) {
      throw new IllegalStateException(
          "Initial film requires a gas-only inlet, a matching cell profile " + "and the non-equilibrium film closure");
    }
    for (int cell = 0; cell < sections.length; cell++) {
      TwoFluidSection section = sections[cell];
      SystemInterface liquid = initialAqueousFluid.clone();
      liquid.setTemperature(section.getTemperature());
      liquid.setPressure(section.getPressure() / 1.0e5);
      liquid.setNumberOfPhases(1);
      liquid.setMaxNumberOfPhases(1);
      liquid.setForcePhaseTypes(true);
      liquid.init(0);
      liquid.setNumberOfPhases(1);
      liquid.setBeta(0, 1.0);
      liquid.setPhaseType(0, neqsim.thermo.phase.PhaseType.AQUEOUS);
      liquid.initProperties();
      double density = liquid.getPhase(0).getDensity("kg/m3");
      double viscosity = liquid.getPhase(0).getViscosity("kg/msec");
      section.setWaterDensity(density);
      section.setLiquidDensity(density);
      section.setWaterViscosity(viscosity);
      section.setLiquidViscosity(viscosity);
      section.setLiquidSoundSpeed(liquid.getPhase(0).getSoundSpeed());
      section.setLiquidEnthalpy(liquid.getPhase(0).getEnthalpy("J/kg"));
      section.setGasHoldup(1.0 - initialAqueousHoldup[cell]);
      section.setLiquidHoldup(initialAqueousHoldup[cell]);
      section.setOilHoldup(0.0);
      section.setWaterHoldup(initialAqueousHoldup[cell]);
      section.setWaterCut(1.0);
      section.setOilFractionInLiquid(0.0);
      section.setLiquidVelocity(0.0);
      section.setOilVelocity(0.0);
      section.setWaterVelocity(0.0);
      section.updateConservativeVariables();
    }
    // A seeded inventory must not be cancelled by the steady momentum-defect correction.
    steadyConsistencyCalibrated = true;
    equations.clearSteadyMomentumCorrection();
    // Without that correction the split pressure reconstruction does not hold the gas-only steady state: the gas flow
    // of a seeded line decays at constant boundaries. The coupled correction conserves the prescribed inlet flow.
    if (!coupledPressureMomentumExplicit) {
      applyCoupledPressureMomentum(true);
    }
    updateResultArrays();
  }

  /**
   * Update properties at actual phase compositions without a bulk equilibrium flash.
   *
   * @param cell physical cell index
   */
  private void updateNonEquilibriumPhaseProperties(int cell) {
    TwoFluidSection section = sections[cell];
    if (section.getGasMassPerLength() > 0.0) {
      SystemInterface gas = componentTransport.createPhaseState(cell, 0, referenceFluid, section.getPressure(),
          section.getTemperature());
      section.setGasDensity(gas.getPhase(0).getDensity("kg/m3"));
      section.setGasViscosity(gas.getPhase(0).getViscosity("kg/msec"));
      section.setGasSoundSpeed(gas.getPhase(0).getSoundSpeed());
      section.setGasEnthalpy(gas.getPhase(0).getEnthalpy("J/kg"));
    }
    if (section.getWaterMassPerLength() > 0.0) {
      SystemInterface liquid = componentTransport.createPhaseState(cell, 2, referenceFluid, section.getPressure(),
          section.getTemperature());
      double density = liquid.getPhase(0).getDensity("kg/m3");
      double viscosity = liquid.getPhase(0).getViscosity("kg/msec");
      section.setWaterDensity(density);
      section.setLiquidDensity(density);
      section.setWaterViscosity(viscosity);
      section.setLiquidViscosity(viscosity);
      section.setLiquidSoundSpeed(liquid.getPhase(0).getSoundSpeed());
      section.setLiquidEnthalpy(liquid.getPhase(0).getEnthalpy("J/kg"));
    }
  }

  /** Operational residual criterion; neither success nor horizon expiry means exact zero inventory. */
  public enum FilmDryingStatus {
    /** Residual mass is above the threshold and the horizon has not been reached. */
    RUNNING,
    /** Remaining aqueous mass is at or below the declared positive operational threshold. */
    RESIDUAL_THRESHOLD_REACHED,
    /** The horizon was reached while liquid remains above the threshold. */
    HORIZON_REACHED
  }

  /**
   * Classify the accepted state against a declared residual mass and simulation horizon. This observation neither
   * advances time nor removes any inventory. Solver exceptions must be handled separately and must never be interpreted
   * as successful drying.
   *
   * @param residualMassKg positive operational threshold for total aqueous mass in kg
   * @param horizonSeconds positive horizon measured from the latest run() initialization, in seconds
   * @return operational status of the accepted state
   */
  public FilmDryingStatus getFilmDryingStatus(double residualMassKg, double horizonSeconds) {
    if (!Double.isFinite(residualMassKg) || residualMassKg <= 0.0 || !Double.isFinite(horizonSeconds)
        || horizonSeconds <= 0.0) {
      throw new IllegalArgumentException("Residual mass threshold and horizon must be positive and finite");
    }
    if (sections == null || componentTransport == null || nonEquilibriumFilmTransfer == null) {
      throw new IllegalStateException("Initialize a non-equilibrium film calculation before reading its status");
    }
    if (getPhaseMassInventoriesKg()[2] <= residualMassKg) {
      return FilmDryingStatus.RESIDUAL_THRESHOLD_REACHED;
    }
    return simulationTime >= horizonSeconds ? FilmDryingStatus.HORIZON_REACHED : FilmDryingStatus.RUNNING;
  }

  /**
   * Return full-circumference equivalent aqueous-film thickness, including pooled inventory.
   *
   * @return thickness in metres; this is not a local pool depth or a wetting prediction
   */
  public double[] getEquivalentAqueousFilmThicknessProfile() {
    double[] holdup = getWaterHoldupProfile();
    double[] thickness = new double[holdup.length];
    for (int i = 0; i < holdup.length; i++) {
      thickness[i] = sections[i].getDiameter() * 0.5 * (1.0 - Math.sqrt(1.0 - holdup[i]));
    }
    return thickness;
  }

  /**
   * Enable conservative, component-resolved transport in every gas, oil, and water cell inventory.
   *
   * <p>
   * This opt-in path uses the accepted hydrodynamic phase face fluxes and interphase source terms. Enable it before
   * {@link #run(UUID)} so the distributed component state can be initialized from the steady phase inventories. With
   * mass transfer enabled, phase mass targets come from a flash of the conserved local component composition, so
   * hydraulic slip alone does not create evaporation. Signed outlet inflow additionally requires an explicit
   * thermodynamic donor configured with {@link #setOutletBoundaryFluid(SystemInterface)}. The named component slate
   * must remain unchanged.
   * </p>
   *
   * @param enabled true to track named components conservatively
   */
  public void setComponentTransportEnabled(boolean enabled) {
    if (enabled && equations.isOutletPhaseBackflowAllowed() && outletBoundaryFluid == null) {
      throw new IllegalStateException(componentOutletBackflowUnsupportedMessage());
    }
    componentTransportEnabled = enabled;
    if (!enabled) {
      componentTransport = null;
      lastComponentConservationReport = null;
      componentConservationReports.clear();
      componentConservationTimes.clear();
    }
  }

  /** @return true when component-resolved transport is enabled */
  public boolean isComponentTransportEnabled() {
    return componentTransportEnabled;
  }

  /**
   * Set the fail-loud relative component conservation and synchronization tolerance.
   *
   * @param tolerance positive finite relative tolerance
   */
  public void setComponentConservationTolerance(double tolerance) {
    if (!Double.isFinite(tolerance) || tolerance <= 0.0) {
      throw new IllegalArgumentException("Component conservation tolerance must be positive and finite");
    }
    componentConservationTolerance = tolerance;
  }

  /** @return configured relative component conservation tolerance */
  public double getComponentConservationTolerance() {
    return componentConservationTolerance;
  }

  /**
   * Configure storage of one immutable component report per accepted outer transient call.
   *
   * @param store true to retain report history after the next steady initialization
   */
  public void setStoreComponentConservationHistory(boolean store) {
    storeComponentConservationHistory = store;
  }

  /** @return true when full outer-step component report history is retained */
  public boolean isComponentConservationHistoryStorageEnabled() {
    return storeComponentConservationHistory;
  }

  /** @return latest immutable component report, or {@code null} before component transport runs */
  public TwoFluidComponentConservationReport getLastComponentConservationReport() {
    return lastComponentConservationReport;
  }

  /**
   * Get immutable, time-aligned component reports retained since the latest steady initialization.
   *
   * @return defensive immutable history
   */
  public TwoFluidComponentConservationHistory getComponentConservationHistory() {
    double[] times = new double[componentConservationTimes.size()];
    for (int index = 0; index < times.length; index++) {
      times[index] = componentConservationTimes.get(index);
    }
    return new TwoFluidComponentConservationHistory(times, componentConservationReports);
  }

  /**
   * Get a physical-cell component mass-fraction profile in one phase.
   *
   * @param phase gas, oil, or water phase identity
   * @param componentName NeqSim component name
   * @return defensive cell profile; empty-phase cells are reported as zero
   */
  public double[] getComponentMassFractionProfile(TwoFluidComponentConservationReport.Phase phase,
      String componentName) {
    if (componentTransport == null) {
      throw new IllegalStateException("Component transport has not been initialized");
    }
    return componentTransport.getMassFractionProfile(componentPhaseIndex(phase), componentName);
  }

  /**
   * Get the outlet-cell component mass fraction in one phase.
   *
   * @param phase gas, oil, or water phase identity
   * @param componentName NeqSim component name
   * @return outlet-cell mass fraction, or zero when the phase is absent
   */
  public double getOutletComponentMassFraction(TwoFluidComponentConservationReport.Phase phase, String componentName) {
    double[] profile = getComponentMassFractionProfile(phase, componentName);
    return profile[profile.length - 1];
  }

  private int componentPhaseIndex(TwoFluidComponentConservationReport.Phase phase) {
    if (phase == null) {
      throw new IllegalArgumentException("Component phase identity cannot be null");
    }
    switch (phase) {
    case GAS:
      return 0;
    case OIL:
      return 1;
    case WATER:
      return 2;
    default:
      throw new IllegalArgumentException("Unsupported component phase identity: " + phase);
    }
  }

  /**
   * Get total liquid inventory in the pipe.
   *
   * <p>
   * Calculates inventory from conservative mass per length, converted to volume using local liquid density. This
   * ensures consistency with the solver's mass tracking. Mass units return the unclipped conservative oil and water
   * mass; an unrecognised unit is rejected instead of silently returning cubic metres.
   * </p>
   *
   * @param unit volume unit ("m3", "bbl", "L") or mass unit ("kg", "tonnes")
   * @return liquid volume or mass in the requested unit
   * @throws IllegalArgumentException if the unit is not supported
   */
  public double getLiquidInventory(String unit) {
    String normalizedUnit = unit == null ? "" : unit.toLowerCase();
    if (!("m3".equals(normalizedUnit) || "bbl".equals(normalizedUnit) || "l".equals(normalizedUnit)
        || "kg".equals(normalizedUnit) || "tonnes".equals(normalizedUnit) || "t".equals(normalizedUnit))) {
      throw new IllegalArgumentException(
          "Unsupported liquid inventory unit '" + unit + "'; use m3, bbl, L, kg or tonnes");
    }
    double volume = 0;
    double liquidMass = 0;
    double pipeVolume = Math.PI * diameter * diameter / 4.0 * length; // Max possible volume

    for (TwoFluidSection sec : sections) {
      // Calculate oil volume from oil mass and oil density
      double oilMass = sec.getOilMassPerLength() * sec.getLength();
      liquidMass += oilMass;
      // Retain the legacy volume sanity cap, but do not truncate the conservative mass inventory.
      double maxMassPerSection = sec.getArea() * sec.getLength() * 1000.0; // Max: all water
      oilMass = Math.min(oilMass, maxMassPerSection);

      double rhoO = sec.getOilDensity();
      if (rhoO > 100) {
        volume += oilMass / rhoO;
      } else if (sec.getLiquidDensity() > 100) {
        volume += oilMass / sec.getLiquidDensity();
      } else {
        volume += oilMass / 700.0; // Default oil density
      }

      // Calculate water volume from water mass and water density
      double waterMass = sec.getWaterMassPerLength() * sec.getLength();
      liquidMass += waterMass;
      waterMass = Math.min(waterMass, maxMassPerSection);

      double rhoW = sec.getWaterDensity();
      if (rhoW > 100) {
        volume += waterMass / rhoW;
      } else {
        volume += waterMass / 1000.0; // Default water density
      }
    }

    // Sanity check: volume cannot exceed pipe volume
    volume = Math.min(volume, pipeVolume);

    switch (normalizedUnit) {
    case "bbl":
      return volume * 6.28981;
    case "l":
      return volume * 1000;
    case "m3":
      return volume;
    case "kg":
      return liquidMass;
    case "tonnes":
    case "t":
      return liquidMass / 1000.0;
    default:
      throw new IllegalArgumentException(
          "Unsupported liquid inventory unit '" + unit + "'; use m3, bbl, L, kg or tonnes");
    }
  }

  /**
   * Get pressure profile.
   *
   * @return Pressure at each section (Pa)
   */
  @Override
  public double[] getPressureProfile() {
    return pressureProfile != null ? pressureProfile.clone() : new double[0];
  }

  /**
   * Get temperature profile.
   *
   * @return Temperature at each section (K)
   */
  @Override
  public double[] getTemperatureProfile() {
    return temperatureProfile != null ? temperatureProfile.clone() : new double[0];
  }

  /**
   * Get liquid holdup profile.
   *
   * <p>
   * For consistency with oil and water holdups, the liquid holdup is calculated as the sum of oil and water holdups.
   * </p>
   *
   * @return Holdup at each section (0-1)
   */
  @Override
  public double[] getLiquidHoldupProfile() {
    if (sections == null) {
      return liquidHoldupProfile != null ? liquidHoldupProfile.clone() : new double[0];
    }
    // Return consistent values: liquidHoldup = oilHoldup + waterHoldup
    double[] profile = new double[numberOfSections];

    for (int i = 0; i < numberOfSections; i++) {
      double oilHL = sections[i].getOilHoldup();
      double waterHL = sections[i].getWaterHoldup();
      double sumOilWater = oilHL + waterHL;
      // Use phase-resolved values whenever a liquid phase is present.
      if (sumOilWater > 0.0) {
        profile[i] = sumOilWater;
      } else {
        profile[i] = sections[i].getLiquidHoldup();
      }
    }
    return profile;
  }

  /**
   * Get water cut profile along the pipeline.
   *
   * <p>
   * For three-phase flow, water cut can vary along the pipeline as water accumulates in low spots (valleys) due to its
   * higher density compared to oil.
   * </p>
   *
   * @return Water cut at each section (0-1, fraction of liquid that is water)
   */
  public double[] getWaterCutProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] waterCuts = new double[numberOfSections];

    for (int i = 0; i < numberOfSections; i++) {
      waterCuts[i] = sections[i].getWaterCut();
    }
    return waterCuts;
  }

  /**
   * Get water holdup profile along the pipeline.
   *
   * @return Water holdup at each section (0-1, fraction of pipe area occupied by water)
   */
  public double[] getWaterHoldupProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] waterHoldups = new double[numberOfSections];

    for (int i = 0; i < numberOfSections; i++) {
      waterHoldups[i] = sections[i].getWaterHoldup();
    }
    return waterHoldups;
  }

  /**
   * Get oil holdup profile along the pipeline.
   *
   * @return Oil holdup at each section (0-1, fraction of pipe area occupied by oil)
   */
  public double[] getOilHoldupProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] oilHoldups = new double[numberOfSections];

    for (int i = 0; i < numberOfSections; i++) {
      oilHoldups[i] = sections[i].getOilHoldup();
    }
    return oilHoldups;
  }

  /**
   * Get the per-section gas mass flux along the pipeline.
   *
   * <p>
   * Returns {@code rho_g * alpha_g * A * v_g} for each section. In a converged steady state without mass transfer this
   * profile and the liquid-phase profiles should reproduce the inlet mass flow before transient integration begins.
   * </p>
   *
   * @return gas mass flow at each section (kg/s)
   */
  public double[] getGasMassFlowProfile() {
    if (sections == null) {
      return new double[0];
    }
    double area = Math.PI * diameter * diameter / 4.0;
    double[] flows = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      flows[i] = sec.getGasDensity() * sec.getGasHoldup() * area * sec.getGasVelocity();
    }
    return flows;
  }

  /**
   * Get the per-section oil mass flux along the pipeline.
   *
   * <p>
   * Returns {@code rho_o * alpha_o * A * v_o} for each section. In a converged steady state without mass transfer this
   * profile must be flat and equal to the inlet oil mass flow, so it is the direct check that the oil/water holdup
   * split is closed on the phase mass balance.
   * </p>
   *
   * @return oil mass flow at each section (kg/s)
   */
  public double[] getOilMassFlowProfile() {
    if (sections == null) {
      return new double[0];
    }
    double area = Math.PI * diameter * diameter / 4.0;
    double[] flows = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      flows[i] = sec.getOilDensity() * sec.getOilHoldup() * area * sec.getOilVelocity();
    }
    return flows;
  }

  /**
   * Get the per-section water mass flux along the pipeline.
   *
   * <p>
   * Returns {@code rho_w * alpha_w * A * v_w} for each section. See {@link #getOilMassFlowProfile()} for how to read
   * it.
   * </p>
   *
   * @return water mass flow at each section (kg/s)
   */
  public double[] getWaterMassFlowProfile() {
    if (sections == null) {
      return new double[0];
    }
    double area = Math.PI * diameter * diameter / 4.0;
    double[] flows = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      TwoFluidSection sec = sections[i];
      flows[i] = sec.getWaterDensity() * sec.getWaterHoldup() * area * sec.getWaterVelocity();
    }
    return flows;
  }

  /**
   * Get gas velocity profile.
   *
   * @return Gas velocity at each section (m/s)
   */
  public double[] getGasVelocityProfile() {
    return gasVelocityProfile != null ? gasVelocityProfile.clone() : new double[0];
  }

  /**
   * Get gas density profile.
   *
   * @return in-situ gas density at each section (kg/m3), or an empty array before the first run. A section without gas
   * keeps a reference density, so read the value together with the holdup
   */
  public double[] getGasDensityProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] densities = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      densities[i] = sections[i].getGasDensity();
    }
    return densities;
  }

  /**
   * Start an independent dilute-sand study on this pipe's converged steady profiles.
   *
   * @param depositionVelocity onset of deposition (in-situ liquid m/s)
   * @param pickupVelocity onset of pickup (in-situ liquid m/s)
   * @param exchangeTime sand exchange time scale (s)
   * @return initially clean sand inventory for one size class
   */
  public SandTransportStudy createSandTransportStudy(double depositionVelocity, double pickupVelocity,
      double exchangeTime) {
    return new SandTransportStudy(this, depositionVelocity, pickupVelocity, exchangeTime);
  }

  /**
   * Get liquid velocity profile.
   *
   * @return Liquid velocity at each section (m/s)
   */
  public double[] getLiquidVelocityProfile() {
    return liquidVelocityProfile != null ? liquidVelocityProfile.clone() : new double[0];
  }

  /**
   * Get oil velocity profile along the pipeline.
   *
   * <p>
   * When water-oil slip is enabled, this returns the independent oil velocity. Otherwise, it returns the combined
   * liquid velocity.
   * </p>
   *
   * @return Oil velocity at each section (m/s)
   */
  public double[] getOilVelocityProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] velocities = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      velocities[i] = sections[i].getOilVelocity();
    }
    return velocities;
  }

  /**
   * Get water velocity profile along the pipeline.
   *
   * <p>
   * When water-oil slip is enabled, this returns the independent water velocity. Otherwise, it returns the combined
   * liquid velocity.
   * </p>
   *
   * @return Water velocity at each section (m/s)
   */
  public double[] getWaterVelocityProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] velocities = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      velocities[i] = sections[i].getWaterVelocity();
    }
    return velocities;
  }

  /**
   * Get oil-water velocity slip profile along the pipeline.
   *
   * <p>
   * Returns the difference between oil and water velocities (vOil - vWater). Positive values indicate oil is flowing
   * faster than water.
   * </p>
   *
   * @return Oil-water slip velocity at each section (m/s)
   */
  public double[] getOilWaterSlipProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] slip = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      slip[i] = sections[i].getOilVelocity() - sections[i].getWaterVelocity();
    }
    return slip;
  }

  /**
   * Get flow regime at each section.
   *
   * @return Array of flow regimes
   */
  public FlowRegime[] getFlowRegimeProfile() {
    if (sections == null) {
      return new FlowRegime[0];
    }
    FlowRegime[] regimes = new FlowRegime[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      regimes[i] = sections[i].getFlowRegime();
    }
    return regimes;
  }

  /**
   * Get oil-water flow regime at each section.
   *
   * @return oil-water flow regime profile; an entry is {@code null} when the closure has not been evaluated
   */
  public OilWaterFlowRegime[] getOilWaterFlowRegimeProfile() {
    if (sections == null) {
      return new OilWaterFlowRegime[0];
    }
    OilWaterFlowRegime[] regimes = new OilWaterFlowRegime[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      regimes[i] = sections[i].getOilWaterFlowRegime();
    }
    return regimes;
  }

  /**
   * Get the water-wetting diagnostic at each section.
   *
   * @return water-wetting flags for corrosion screening
   */
  public boolean[] getWaterWettingProfile() {
    if (sections == null) {
      return new boolean[0];
    }
    boolean[] profile = new boolean[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      profile[i] = sections[i].isWaterWetting();
    }
    return profile;
  }

  /**
   * Get the water-dropout diagnostic at each section.
   *
   * @return water-dropout risk flags
   */
  public boolean[] getWaterDropoutRiskProfile() {
    if (sections == null) {
      return new boolean[0];
    }
    boolean[] profile = new boolean[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      profile[i] = sections[i].isWaterDropoutRisk();
    }
    return profile;
  }

  /**
   * Get estimated liquid entrainment fraction at each section.
   *
   * @return entrainment fraction profile, bounded from 0 to 1
   */
  public double[] getEntrainmentFractionProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] profile = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      profile[i] = sections[i].getEntrainmentFraction();
    }
    return profile;
  }

  /**
   * Get characteristic entrained droplet diameter at each section.
   *
   * @return entrained droplet diameter profile in metres
   */
  public double[] getEntrainedDropletDiameterProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] profile = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      profile[i] = sections[i].getEntrainedDropletDiameter();
    }
    return profile;
  }

  /**
   * Get the local inclined-section gas-carryover number at each section.
   *
   * <p>
   * Values below 1 indicate possible liquid fallback. The number is a local closure screen; it does not diagnose severe
   * slugging in a flowline-riser system.
   * </p>
   *
   * @return local gas-carryover-number profile
   */
  public double[] getInclinedSectionGasCarryoverNumberProfile() {
    if (sections == null) {
      return new double[0];
    }
    double[] profile = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      profile[i] = sections[i].getInclinedSectionGasCarryoverNumber();
    }
    return profile;
  }

  /**
   * Get the local inclined-section liquid-fallback screen at each section.
   *
   * <p>
   * This profile is maintained by local closure calculations. It is separate from the explicit flowline-riser
   * severe-slugging system classification.
   * </p>
   *
   * @return local liquid-fallback flags
   */
  public boolean[] getInclinedSectionLiquidFallbackPotentialProfile() {
    if (sections == null) {
      return new boolean[0];
    }
    boolean[] profile = new boolean[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      profile[i] = sections[i].isInclinedSectionLiquidFallbackPotential();
    }
    return profile;
  }

  /**
   * Legacy alias for {@link #getInclinedSectionGasCarryoverNumberProfile()}.
   *
   * @return local gas-carryover-number profile
   * @deprecated The returned quantity is not a severe-slugging system stability number.
   */
  @Deprecated
  public double[] getSevereSluggingNumberProfile() {
    return getInclinedSectionGasCarryoverNumberProfile();
  }

  /**
   * Get the most recent explicit severe-slugging system classification as a section profile.
   *
   * <p>
   * The profile is all false until {@link #evaluateSevereSluggingSystem()} or an indexed overload is called. An
   * applicable unstable result marks only the selected riser-base section. Each subsequent
   * {@link #runTransient(double, UUID)} call invalidates and clears the classification because the section state has
   * changed.
   * </p>
   *
   * @return explicit system-classification flags
   */
  public boolean[] getSevereSlugPotentialProfile() {
    if (sections == null) {
      return new boolean[0];
    }
    boolean[] profile = new boolean[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      profile[i] = sections[i].isSevereSlugPotential();
    }
    return profile;
  }

  /**
   * Settled-window measurements of an interval. A pressure crossing alone does not establish severe slugging. Check
   * sustained pressure swing and repeated unloading against the feed and riser head.
   *
   * @param inletPressure first-cell pressure metrics in Pa and seconds
   * @param minimumLiquidRateKgPerS minimum liquid flow through the outlet in kg/s
   * @param maximumLiquidRateKgPerS maximum liquid flow through the outlet in kg/s
   * @param peakLiquidSurgeKg maximum accumulated excess liquid in kg for a receiver initially empty draining at the
   * inlet liquid rate whenever inventory is available
   * @param liquidBlowouts count of outlet transitions from at most 75% to at least 125% of positive liquid feed
   */
  public record SluggingCycleReport(TwoFluidBenchmarkMetrics.LimitCycleMetrics inletPressure,
      double minimumLiquidRateKgPerS, double maximumLiquidRateKgPerS, double peakLiquidSurgeKg, int liquidBlowouts) {
  }

  /**
   * Analyze the most recent complete staggered interval without rerunning the pipe or flashing intermediate states. For
   * a study with fixed boundaries, use a single long call to {@link #runTransient(double, UUID)}, or several shorter
   * calls after {@link #setAccumulateSevereSluggingHistory(boolean)}.
   *
   * @param warmUpSeconds elapsed seconds to discard from the start of this interval or of the accumulated history
   * @return inlet pressure cycle statistics, liquid rates and peak excess liquid mass
   * @throws IllegalStateException if no complete staggered interval is available, or if the feed rate or outlet
   * pressure changed within an accumulated history
   * @throws IllegalArgumentException if warm-up is invalid or fewer than three accepted samples remain
   */
  public synchronized SluggingCycleReport analyzeSevereSlugging(double warmUpSeconds) {
    requireCompleteStaggeredInterval();
    return staggeredStep.analyze(warmUpSeconds);
  }

  /**
   * Get the highest outlet liquid rate of the analyzed history, averaged over a chosen time.
   *
   * <p>
   * {@link SluggingCycleReport#maximumLiquidRateKgPerS()} is the rate of one accepted step. The liquid front that
   * reaches the outlet gets steeper with a finer mesh, so that value keeps growing and is not suitable for sizing. An
   * average over some seconds follows the liquid mass that arrives, which depends much less on the mesh. Choose the
   * time from the equipment, for example the response time of a level valve, and still compare at least two meshes.
   * </p>
   *
   * @param warmUpSeconds elapsed seconds to discard from the start of the interval or of the accumulated history
   * @param windowSeconds averaging time in seconds, at most the history after the warm-up
   * @return highest window average in kg/s, negative if liquid flows back in every window
   * @throws IllegalStateException if no complete staggered interval is available, or if the feed rate or outlet
   * pressure changed within an accumulated history
   * @throws IllegalArgumentException if the warm-up or the averaging time is invalid
   */
  public synchronized double getSevereSluggingPeakLiquidRate(double warmUpSeconds, double windowSeconds) {
    requireCompleteStaggeredInterval();
    return staggeredStep.peakLiquidRate(warmUpSeconds, windowSeconds);
  }

  /** Refuse statistics before a staggered interval has been completed. */
  private void requireCompleteStaggeredInterval() {
    if (staggeredStep == null || transientIntervalIncomplete || lastMassBalanceReport == null) {
      throw new IllegalStateException("Complete a staggered transient interval before analyzing cycles");
    }
  }

  /**
   * Choose whether {@link #analyzeSevereSlugging(double)} covers all transient calls or only the last one.
   *
   * <p>
   * Off by default. When on, each {@link #runTransient(double, UUID)} call adds its accepted steps to one history, so a
   * line that is run in short calls, for example to sample profiles or inside a process simulation, still gets cycle
   * statistics. A change of this setting starts a new history at the next call, and {@link #run()} clears it. The
   * history uses about 24 bytes for each accepted step.
   * </p>
   *
   * @param accumulate true to analyze successive calls as one interval
   */
  public synchronized void setAccumulateSevereSluggingHistory(boolean accumulate) {
    if (accumulate != accumulateSevereSluggingHistory) {
      clearSevereSluggingHistory();
    }
    accumulateSevereSluggingHistory = accumulate;
  }

  /**
   * Check whether successive transient calls extend one severe-slugging history.
   *
   * @return true when {@link #analyzeSevereSlugging(double)} covers more than the last call
   */
  public boolean isSevereSluggingHistoryAccumulated() {
    return accumulateSevereSluggingHistory;
  }

  /**
   * Get the loads of the fluid on the pipe at the end of the last transient call.
   *
   * <p>
   * The loads come from the staggered step, so this needs {@link #configureSevereSlugging()} and a completed
   * {@link #runTransient(double, UUID)} call. For the values between the ends of the calls, see
   * {@link #setFlowLoadHistoryEnabled(boolean)}.
   * </p>
   *
   * @return mass and momentum of each cell, momentum flux and pressure at each face, and the resulting forces
   * @throws IllegalStateException if the staggered step is not configured or has no complete interval
   */
  public synchronized TwoFluidPipeLoads getFlowInducedLoads() {
    requireStaggeredLoads();
    return staggeredStep.loads(simulationTime);
  }

  /**
   * Choose whether the loads on the pipe are stored at the accepted time steps of each transient call.
   *
   * <p>
   * Off by default. Like the severe-slugging history, the stored loads cover the last
   * {@link #runTransient(double, UUID)} call, or all calls after {@link #setAccumulateSevereSluggingHistory(boolean)}.
   * {@link #run()} and {@link #clearSevereSluggingHistory()} clear them. One time step uses about 56 bytes for each
   * cell. Storage stops with a warning at 400 MB, and {@link TwoFluidPipeLoadHistory#isComplete()} is then false.
   * </p>
   *
   * @param enabled true to store the loads. False also discards the stored loads
   */
  public synchronized void setFlowLoadHistoryEnabled(boolean enabled) {
    flowLoadHistoryEnabled = enabled;
    if (!enabled && staggeredStep != null) {
      staggeredStep.clearLoadHistory();
    }
  }

  /**
   * Check whether the loads on the pipe are stored.
   *
   * @return true when transient calls fill the load history
   */
  public boolean isFlowLoadHistoryEnabled() {
    return flowLoadHistoryEnabled;
  }

  /**
   * Set the shortest time between two stored loads, to limit the size of a long history.
   *
   * <p>
   * Each sample still holds the values of one accepted time step, and not an average. A force peak between two samples
   * is not stored.
   * </p>
   *
   * @param seconds shortest time between samples in s, or zero to store every accepted step, which is the default
   * @throws IllegalArgumentException if the time is negative or not finite
   */
  public synchronized void setFlowLoadHistoryInterval(double seconds) {
    if (!Double.isFinite(seconds) || seconds < 0.0) {
      throw new IllegalArgumentException(
          "Load history interval must be finite and not negative, got " + seconds + " s");
    }
    flowLoadHistoryInterval = seconds;
  }

  /**
   * Get the shortest time between two stored loads.
   *
   * @return time in s, or zero when every accepted step is stored
   */
  public double getFlowLoadHistoryInterval() {
    return flowLoadHistoryInterval;
  }

  /**
   * Get the stored loads of the fluid on the pipe.
   *
   * @return loads at the accepted time steps, see {@link #setFlowLoadHistoryEnabled(boolean)}
   * @throws IllegalStateException if the storage is off, or if the staggered step has no complete interval
   */
  public synchronized TwoFluidPipeLoadHistory getFlowLoadHistory() {
    if (!flowLoadHistoryEnabled) {
      throw new IllegalStateException("Call setFlowLoadHistoryEnabled(true) before runTransient() to store the loads");
    }
    requireStaggeredLoads();
    return staggeredStep.getLoadHistory();
  }

  /** Check that the face values belong to a completed staggered interval. */
  private void requireStaggeredLoads() {
    if (!staggeredMomentum || staggeredStep == null || transientIntervalIncomplete || lastMassBalanceReport == null) {
      throw new IllegalStateException(
          "Flow-induced loads need configureSevereSlugging(), run() and a completed " + "runTransient() call");
    }
  }

  /**
   * Discard the stored severe-slugging samples without changing the state of the pipe. Call this after a change of feed
   * rate or outlet pressure, so that the statistics describe the new operating point only.
   */
  public synchronized void clearSevereSluggingHistory() {
    if (staggeredStep != null) {
      staggeredStep.clearHistory();
    }
  }

  /**
   * Select the staggered isothermal two-fluid step with no gas storage beyond the pipe. Call before {@link #run()} and
   * use the ordinary transient API.
   */
  public void configureSevereSlugging() {
    configureSevereSlugging(0.0);
  }

  /**
   * Select staggered momentum for a rate-fed line discharging into a constant-pressure gas space. This selects the
   * stream phase split, frozen phase masses, signed gas return, and resolved liquid motion in place of empirical slug
   * tracking. Call run() to initialize from the steady solution. A positive gas volume is external to the mesh and
   * shares the pressure of the first cell.
   *
   * @param upstreamGasVolumeM3 additional gas-only storage at actual conditions in m3, zero for none
   * @throws IllegalArgumentException if gas volume is negative or nonfinite
   */
  public void configureSevereSlugging(double upstreamGasVolumeM3) {
    if (!Double.isFinite(upstreamGasVolumeM3) || upstreamGasVolumeM3 < 0.0) {
      throw new IllegalArgumentException("Additional gas volume must be finite and nonnegative");
    }
    additionalGasVolumeM3 = upstreamGasVolumeM3;
    staggeredMomentum = true;
    staggeredStep = null;
    setUseStreamPhaseSplit(true);
    setIncludeMassTransfer(false);
    setEnableSlugTracking(false);
    setAllowOutletPhaseBackflow(true);
    setEnableAdaptiveTimestepping(true);
    clearSevereSluggingSystemClassification();
  }

  /**
   * Check whether the staggered momentum step takes precedence over the collocated time integrator.
   *
   * @return true after configuring severe slugging
   */
  public boolean isSevereSluggingConfigured() {
    return staggeredMomentum;
  }

  /**
   * Allow changes in rate while preserving each phase composition used to publish the frozen outlet.
   *
   * @param feed current flashed inlet fluid
   */
  private void validateFrozenFeed(SystemInterface feed) {
    if (!Arrays.equals(referenceFluid.getComponentNames(), feed.getComponentNames())) {
      throw new IllegalStateException("Reinitialize staggered transport after a feed component change");
    }
    for (String name : Arrays.asList("gas", "oil", "aqueous")) {
      if (!feed.hasPhaseType(name)) {
        continue;
      }
      if (!referenceFluid.hasPhaseType(name)) {
        throw new IllegalStateException("Reinitialize staggered transport for a new " + name + " phase");
      }
      var original = referenceFluid.getPhase(name);
      var current = feed.getPhase(name);
      for (int i = 0; i < feed.getNumberOfComponents(); i++) {
        double change = current.getComponent(i).getx() - original.getComponent(i).getx();
        if (!Double.isFinite(change) || Math.abs(change) > 1.0e-8) {
          throw new IllegalStateException(
              "Reinitialize staggered transport after a change in " + name + " composition");
        }
      }
    }
  }

  /** Reject incompatible physics instead of silently dropping their contributions. */
  private void validateStaggeredConfiguration() {
    double rate = inletBCType == BoundaryCondition.CONSTANT_FLOW ? inletMassFlow
        : getInletStream().getFlowRate("kg/sec");
    if (!Double.isFinite(rate) || rate < 0.0 || !Double.isFinite(outletPressure) || !outletPressureSet
        || outletBoundaryFluid != null || equations.isGasOnlyOutletTakeoffEnabled()
        || (inletBCType != BoundaryCondition.STREAM_CONNECTED
            && !(inletBCType == BoundaryCondition.CONSTANT_FLOW && inletMassFlowSet))
        || outletBCType != BoundaryCondition.CONSTANT_PRESSURE || !(outletPressure > 0.0)
        || !equations.isOutletPhaseBackflowAllowed() || upstreamCompressibleVolume != null) {
      throw new IllegalStateException("Severe slugging requires a rate inlet and a fixed-pressure gas outlet");
    }
    // Behind a connected choke, the phases of the inlet stream follow the pressure, so its total composition is
    // checked.
    if (referenceFluid != null && feedChoke == null) {
      validateFrozenFeed(getInletStream().getFluid());
    }
    if (includeMassTransfer || !useStreamPhaseSplit || enableSlugTracking || includeEnergyEquation
        || !enableAdaptiveTimestepping || !(cflNumber > 0.0) || !Double.isFinite(cflNumber)
        || sharedSlugForceBalanceEnabled || equations.isStiffBubbleDragEnabled() || enableHeatTransfer
        || componentTransportEnabled || useConservativeEnergyRecovery || unsplitTransientSolver != null
        || directElectricalHeatingPowerPerMeter != 0.0) {
      throw new IllegalStateException("Staggered momentum requires isothermal frozen phases without separate tracking");
    }
  }

  /**
   * Screen the solved line at its riser base, the first rising section after a level or descending flowline.
   *
   * <p>
   * A riser with more than one rising limb (S-riser, lazy-S, lazy-wave) returns the metrics with the status
   * {@code NOT_VALIDATED_MULTI_LIMB_RISER}. Use {@link #runTransient(double, UUID)} and
   * {@link #analyzeSevereSlugging(double)} to find out whether such a riser cycles.
   * </p>
   *
   * <p>
   * Level or slightly descending pipe after the riser top is topside piping and is left out of the riser. The result
   * tells how many sections and how much length that is.
   * </p>
   *
   * @return Taitel stability and pressure build-up diagnostics or an explicit inapplicability status
   * @throws IllegalStateException if the pipe has not been initialized
   */
  public SevereSluggingSystemDiagnostic.Result evaluateSevereSluggingSystem() {
    if (sections == null || sections.length != numberOfSections || staggeredMomentum && staggeredStep == null) {
      throw new IllegalStateException("Run the pipe before evaluating flowline-riser stability");
    }
    int base = SevereSluggingSystemDiagnostic.findScreeningRiserBase(sections);
    if (base < 0) {
      clearSevereSluggingSystemClassification();
      return SevereSluggingSystemDiagnostic.invalidTopology();
    }
    return evaluateSevereSluggingSystem(base);
  }

  /**
   * Evaluate severe-slugging stability for a flowline feeding a constant-area riser.
   *
   * <p>
   * The solved section states provide upstream gas volume, average riser holdup and density, riser height, and absolute
   * outlet pressure. The default gas-cap void fraction is 0.89, following the air-water basis used in Taitel's
   * published comparison.
   * </p>
   *
   * @param riserBaseSection index of the first rising section after the flowline
   * @return explicit system-level stability result
   */
  public SevereSluggingSystemDiagnostic.Result evaluateSevereSluggingSystem(int riserBaseSection) {
    return evaluateSevereSluggingSystem(riserBaseSection, 0.89, 0.0);
  }

  /**
   * Evaluate severe-slugging stability with explicit gas-cap and static-choke inputs.
   *
   * <p>
   * The static choke pressure drop is added to absolute outlet pressure. It represents one operating point only;
   * dynamic choke response is outside this quasi-steady diagnostic. Three-phase systems and non-stratified feeders
   * return a not-applicable status; use {@link #evaluateSevereSluggingSystem(int, double, double, boolean)} to screen a
   * gas-oil-water system with oil and water as one liquid.
   * </p>
   *
   * <p>
   * Evaluation clears the previous system-classification profile and marks the selected riser-base section only when
   * the result is applicable and unstable.
   * </p>
   *
   * @param riserBaseSection index of the first rising section after the flowline
   * @param gasCapVoidFraction void fraction alpha-prime in the penetrating gas cap
   * @param staticChokePressureDropPa fixed choke pressure drop in Pa
   * @return explicit system-level stability result
   */
  public SevereSluggingSystemDiagnostic.Result evaluateSevereSluggingSystem(int riserBaseSection,
      double gasCapVoidFraction, double staticChokePressureDropPa) {
    return evaluateSevereSluggingSystem(riserBaseSection, gasCapVoidFraction, staticChokePressureDropPa, false);
  }

  /**
   * Evaluate severe-slugging stability, optionally with oil and water as one liquid.
   *
   * <p>
   * With {@code treatLiquidsAsMixture} a gas-oil-water system is evaluated with the in-situ oil-water mixture density
   * of the riser column, and the result reports {@code isLiquidMixtureBasis()}. The Taitel condition has no three-phase
   * validation, and the mixture basis does not describe water that separates and collects at the riser base. Evaluation
   * clears the previous system-classification profile and marks the selected riser-base section only when the result is
   * applicable and unstable.
   * </p>
   *
   * @param riserBaseSection index of the first rising section after the flowline
   * @param gasCapVoidFraction void fraction alpha-prime in the penetrating gas cap
   * @param staticChokePressureDropPa fixed choke pressure drop in Pa
   * @param treatLiquidsAsMixture true to evaluate a gas-oil-water system with oil and water as one liquid
   * @return explicit system-level stability result
   */
  public SevereSluggingSystemDiagnostic.Result evaluateSevereSluggingSystem(int riserBaseSection,
      double gasCapVoidFraction, double staticChokePressureDropPa, boolean treatLiquidsAsMixture) {
    if (sections == null || sections.length != numberOfSections || staggeredMomentum && staggeredStep == null) {
      throw new IllegalStateException("Run the pipe before evaluating flowline-riser stability");
    }
    if (riserBaseSection <= 0 || riserBaseSection >= sections.length) {
      throw new IllegalArgumentException("riserBaseSection must be between 1 and numberOfSections - 1");
    }

    SevereSluggingSystemDiagnostic.Input input = SevereSluggingSystemDiagnostic.fromSections(sections, riserBaseSection,
        gasCapVoidFraction, staticChokePressureDropPa, treatLiquidsAsMixture,
        upstreamCompressibleVolume == null ? additionalGasVolumeM3 : upstreamCompressibleVolume.getGasVolumeM3(),
        outletStreamPressure(sections[sections.length - 1], !isTransientMode));
    SevereSluggingSystemDiagnostic.Result result = SevereSluggingSystemDiagnostic.evaluate(input);

    clearSevereSluggingSystemClassification();
    if (result.isSevereSluggingPossible()) {
      sections[riserBaseSection].setSevereSlugPotential(true);
    }
    return result;
  }

  /** Clear the section marker produced by the explicit system diagnostic. */
  private void clearSevereSluggingSystemClassification() {
    if (sections == null) {
      return;
    }
    for (TwoFluidSection section : sections) {
      if (section != null) {
        section.setSevereSlugPotential(false);
      }
    }
  }

  /**
   * Get position array for plotting.
   *
   * @return Position along pipe (m), one value per section at section midpoint
   */
  public double[] getPositionProfile() {
    double[] positions = new double[numberOfSections];
    if (sections != null) {
      for (int i = 0; i < numberOfSections; i++) {
        positions[i] = sections[i].getPosition();
      }
    } else {
      for (int i = 0; i < numberOfSections; i++) {
        positions[i] = (i + 0.5) * dx;
      }
    }
    return positions;
  }

  /**
   * Get current simulation time.
   *
   * @return Time (s)
   */
  public double getSimulationTime() {
    return simulationTime;
  }

  /**
   * Get accumulation tracker for detailed analysis.
   *
   * @return Accumulation tracker
   */
  public LiquidAccumulationTracker getAccumulationTracker() {
    return accumulationTracker;
  }

  /**
   * Get slug tracker for slug statistics (simplified model).
   *
   * @return Slug tracker
   */
  public SlugTracker getSlugTracker() {
    return slugTracker;
  }

  /**
   * Get the detailed Lagrangian slug tracker.
   *
   * @return Lagrangian slug tracker
   */
  public LagrangianSlugTracker getLagrangianSlugTracker() {
    return lagrangianSlugTracker;
  }

  /**
   * Get current slug tracking mode.
   *
   * @return slug tracking mode
   */
  public SlugTrackingMode getSlugTrackingMode() {
    return slugTrackingMode;
  }

  /**
   * Set slug tracking mode.
   *
   * <p>
   * Available modes:
   * </p>
   * <ul>
   * <li><b>SIMPLIFIED:</b> Simple slug unit model with basic tracking</li>
   * <li><b>LAGRANGIAN:</b> Detailed tracking with wake effects, frequency-based initiation, and slug statistics</li>
   * <li><b>CONSERVATIVE_LAGRANGIAN:</b> Liquid-continuity interface motion and subcell slug/film states in the shared
   * finite-volume flux. Selecting this mode also enables coupled pressure, interfacial pressure and adaptive
   * steps.</li>
   * <li><b>DISABLED:</b> No slug tracking</li>
   * </ul>
   *
   * @param mode slug tracking mode
   */
  public void setSlugTrackingMode(SlugTrackingMode mode) {
    if (mode == null) {
      throw new IllegalArgumentException("Slug tracking mode must not be null");
    }
    this.slugTrackingMode = mode;
    this.enableSlugTracking = (mode != SlugTrackingMode.DISABLED);
    if (lagrangianSlugTracker != null) {
      lagrangianSlugTracker.setConservativeFilmCouplingEnabled(mode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN);
    }
    if (equations != null) {
      equations.setConservativeSlugs(null);
    }
    if (mode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN) {
      setEnableCoupledPressureMomentum(true);
      setEnableInterfacialPressure(true);
      setEnableAdaptiveTimestepping(true);
    }
  }

  /**
   * Configure Lagrangian slug tracker parameters.
   *
   * <p>
   * This method provides access to detailed Lagrangian slug-tracking configuration.
   * </p>
   *
   * @param enableInletGeneration enable hydrodynamic slug generation at inlet
   * @param enableTerrainGeneration enable terrain-induced slug generation
   * @param enableWakeEffects enable wake interaction between slugs
   */
  public void configureLagrangianSlugTracking(boolean enableInletGeneration, boolean enableTerrainGeneration,
      boolean enableWakeEffects) {
    if (lagrangianSlugTracker != null) {
      lagrangianSlugTracker.setEnableInletSlugGeneration(enableInletGeneration);
      lagrangianSlugTracker.setEnableTerrainSlugGeneration(enableTerrainGeneration);
      lagrangianSlugTracker.setEnableWakeEffects(enableWakeEffects);
    }
  }

  /**
   * Get slug tracking statistics as JSON string.
   *
   * @return JSON string with slug statistics
   */
  public String getSlugTrackingStatisticsJson() {
    if ((slugTrackingMode == SlugTrackingMode.LAGRANGIAN
        || slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN) && lagrangianSlugTracker != null) {
      return lagrangianSlugTracker.toJson();
    } else if (slugTracker != null) {
      return slugTracker.getStatisticsString();
    }
    return "{}";
  }

  /**
   * Track slug fronts reaching the physical outlet, including units removed after crossing in one substep.
   *
   * @param advancedSlugs snapshot of unit references before advancing the tracker
   * @param stepEndTime time at the end of the accepted substep (s)
   */
  private void trackOutletSlugs(List<SlugTracker.SlugUnit> advancedSlugs, double stepEndTime) {
    if (slugTracker == null || sections == null || sections.length == 0) {
      return;
    }

    List<SlugTracker.SlugUnit> activeSlugs = slugTracker.getSlugs();
    for (SlugTracker.SlugUnit slug : advancedSlugs) {
      if (!slug.hasExited && !activeSlugs.contains(slug)) {
        // An absorbed or dissipated unit is not an outlet event.
        continue;
      }
      // Skip if already counted this slug
      if (countedOutletSlugs.contains(slug.id)) {
        continue;
      }

      // Check if slug front has reached outlet
      if (slug.frontPosition >= length) {
        // This slug is arriving at outlet for the first time - record statistics
        if (slug.age > 0 && slug.slugBodyLength > 0) {
          outletSlugCount++;
          countedOutletSlugs.add(slug.id);
          if (!Double.isNaN(slug.liquidVolume)) {
            totalSlugVolumeAtOutlet += slug.liquidVolume;
            maxSlugVolumeAtOutlet = Math.max(maxSlugVolumeAtOutlet, slug.liquidVolume);
          }
          lastSlugArrivalTime = stepEndTime;
          maxSlugLengthAtOutlet = Math.max(maxSlugLengthAtOutlet, slug.slugBodyLength);
        }
      }
    }
  }

  /**
   * Track slugs arriving at outlet using Lagrangian tracker.
   */
  private void trackOutletSlugsLagrangian() {
    if (lagrangianSlugTracker == null || sections == null || sections.length == 0) {
      return;
    }

    // Statistics are tracked internally by LagrangianSlugTracker
    // Update local statistics from the tracker
    outletSlugCount = lagrangianSlugTracker.getTotalSlugsExited();
    maxSlugVolumeAtOutlet = lagrangianSlugTracker.getMaxSlugVolumeAtOutlet();
    maxSlugLengthAtOutlet = 0.0;
    for (Double slugLength : lagrangianSlugTracker.getOutletSlugLengths()) {
      maxSlugLengthAtOutlet = Math.max(maxSlugLengthAtOutlet, slugLength);
    }
    lastSlugArrivalTime = Math.max(0.0, lagrangianSlugTracker.getLastOutletArrivalTime());

    // Get total volume from outlet slug volumes
    double totalVol = 0;
    for (Double vol : lagrangianSlugTracker.getOutletSlugVolumes()) {
      totalVol += vol;
    }
    totalSlugVolumeAtOutlet = totalVol;
  }

  /**
   * Get number of slugs that have arrived at outlet.
   *
   * @return Outlet slug count
   */
  public int getOutletSlugCount() {
    return outletSlugCount;
  }

  /**
   * Get total liquid volume delivered by slugs at outlet.
   *
   * @return Total slug volume (m³)
   */
  public double getTotalSlugVolumeAtOutlet() {
    return totalSlugVolumeAtOutlet;
  }

  /**
   * Get time of last slug arrival at outlet.
   *
   * @return Time (s)
   */
  public double getLastSlugArrivalTime() {
    return lastSlugArrivalTime;
  }

  /**
   * Get maximum slug length observed at outlet.
   *
   * @return Max length (m)
   */
  public double getMaxSlugLengthAtOutlet() {
    return maxSlugLengthAtOutlet;
  }

  /**
   * Get maximum slug volume observed at outlet.
   *
   * @return Max volume (m³)
   */
  public double getMaxSlugVolumeAtOutlet() {
    return maxSlugVolumeAtOutlet;
  }

  /**
   * Get slug statistics summary string.
   *
   * @return Statistics summary
   */
  public String getSlugStatisticsSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Slug Statistics ===\n");
    sb.append(String.format("Tracking mode: %s\n", slugTrackingMode));

    if ((slugTrackingMode == SlugTrackingMode.LAGRANGIAN
        || slugTrackingMode == SlugTrackingMode.CONSERVATIVE_LAGRANGIAN) && lagrangianSlugTracker != null) {
      // Use Lagrangian tracker statistics
      sb.append(String.format("Active slugs in pipe: %d\n", lagrangianSlugTracker.getSlugCount()));
      sb.append(String.format("Slugs generated: %d\n", lagrangianSlugTracker.getTotalSlugsGenerated()));
      sb.append(String.format("Slugs merged: %d\n", lagrangianSlugTracker.getTotalSlugsMerged()));
      sb.append(String.format("Slugs dissipated: %d\n", lagrangianSlugTracker.getTotalSlugsDissipated()));
      sb.append(String.format("Slugs at outlet: %d\n", lagrangianSlugTracker.getTotalSlugsExited()));
      sb.append(String.format("Inlet slug frequency: %.4f Hz\n", lagrangianSlugTracker.getInletSlugFrequency()));
      sb.append(String.format("Outlet slug frequency: %.4f Hz\n", lagrangianSlugTracker.getOutletSlugFrequency()));
      sb.append(String.format("Average slug length: %.2f m\n", lagrangianSlugTracker.getAverageSlugLength()));
      sb.append(String.format("Max slug length: %.2f m\n", lagrangianSlugTracker.getMaxSlugLength()));
      sb.append(
          String.format("Max slug volume at outlet: %.4f m³\n", lagrangianSlugTracker.getMaxSlugVolumeAtOutlet()));
      sb.append(String.format("Mass conservation error: %.6f kg\n", lagrangianSlugTracker.getMassConservationError()));
    } else if (slugTracker != null) {
      // Use simplified tracker statistics
      sb.append(String.format("Active slugs in pipe: %d\n", slugTracker.getSlugCount()));
      sb.append(String.format("Slugs generated: %d\n", slugTracker.getTotalSlugsGenerated()));
      sb.append(String.format("Slugs merged: %d\n", slugTracker.getTotalSlugsMerged()));
      sb.append(String.format("Slugs at outlet: %d\n", outletSlugCount));
      sb.append(String.format("Total slug volume at outlet: %.2f m³\n", totalSlugVolumeAtOutlet));
      sb.append(String.format("Max slug length at outlet: %.1f m\n", maxSlugLengthAtOutlet));
      sb.append(String.format("Max slug volume at outlet: %.3f m³\n", maxSlugVolumeAtOutlet));
      if (outletSlugCount > 0 && simulationTime > 0) {
        double avgFrequency = outletSlugCount / simulationTime;
        sb.append(String.format("Average slug frequency: %.4f Hz (%.1f min between slugs)\n", avgFrequency,
            avgFrequency > 0 ? 1.0 / (avgFrequency * 60) : 0));
      }
    }

    return sb.toString();
  }

  // ============ Configuration methods ============

  /**
   * Set pipe length.
   *
   * @param length Length (m)
   */
  @Override
  public void setLength(double length) {
    staggeredStep = null;
    this.length = length;
  }

  /**
   * Get pipe length.
   *
   * @return Length (m)
   */
  @Override
  public double getLength() {
    return length;
  }

  /**
   * Set pipe diameter.
   *
   * @param diameter Diameter (m)
   */
  @Override
  public void setDiameter(double diameter) {
    staggeredStep = null;
    this.diameter = diameter;
  }

  /**
   * Get pipe diameter.
   *
   * @return Diameter (m)
   */
  @Override
  public double getDiameter() {
    return diameter;
  }

  /**
   * Set pipe wall roughness.
   *
   * @param roughness Roughness (m)
   */
  public void setRoughness(double roughness) {
    staggeredStep = null;
    this.roughness = roughness;
  }

  /**
   * Get pipe wall roughness.
   *
   * @return Roughness (m)
   */
  public double getRoughness() {
    return roughness;
  }

  /**
   * Set number of computational sections.
   *
   * @param numberOfSections Number of sections
   */
  public void setNumberOfSections(int numberOfSections) {
    staggeredStep = null;
    this.numberOfSections = numberOfSections;
  }

  /**
   * Set per-section lengths for non-uniform mesh.
   *
   * <p>
   * Enables variable spatial resolution along the pipe. Use shorter sections at elevation changes, risers, and dips
   * where flow regime transitions occur, and longer sections in uniform horizontal/vertical runs. This follows the same
   * standard finite-volume practice for concentrating resolution where gradients are largest.
   * </p>
   *
   * <p>
   * The array length determines the number of sections. The sum of all lengths must equal the total pipe length (set
   * via {@link #setLength(double)}). The CFL time step will be governed by the smallest section length.
   * </p>
   *
   * @param lengths Array of section lengths (m), one per computational cell
   * @throws IllegalArgumentException if lengths is null or empty
   */
  public void setSectionLengths(double[] lengths) {
    if (lengths == null || lengths.length < 2) {
      throw new IllegalArgumentException("Section lengths array must have at least 2 elements");
    }
    staggeredStep = null;
    this.sectionLengths = lengths.clone();
    this.numberOfSections = lengths.length;
  }

  /**
   * Get per-section lengths. Returns null if uniform mesh is used.
   *
   * @return Array of section lengths (m) or null for uniform mesh
   */
  public double[] getSectionLengths() {
    return sectionLengths != null ? sectionLengths.clone() : null;
  }

  /**
   * Generate a non-uniform mesh with refinement at elevation changes.
   *
   * <p>
   * Automatically creates finer sections where the elevation profile has large gradients (risers, dips, terrain
   * changes) and coarser sections in uniform regions. The refinement factor controls how much finer the mesh is at
   * elevation changes relative to flat sections.
   * </p>
   *
   * <p>
   * Use short sections at elevation breaks and longer sections on uniform runs. Demonstrate mesh convergence for the
   * quantities being reported; severe-slug cycle period can be especially sensitive to riser-base cell placement.
   * </p>
   *
   * @param baseSections Base number of sections for uniform regions
   * @param refinementFactor How much finer to make sections at elevation changes (2-10)
   */
  public void generateRefinedMesh(int baseSections, double refinementFactor) {
    if (cellFaceElevationProfile != null) {
      throw new IllegalStateException("Explicit cell-face terrain requires elevations resampled on the chosen mesh; "
          + "set the section lengths and then the matching N+1 face elevations");
    }
    if (elevationProfile == null || elevationProfile.length < 2) {
      // No elevation profile, use uniform mesh
      setNumberOfSections(baseSections);
      this.sectionLengths = null;
      return;
    }

    refinementFactor = Math.max(1.5, Math.min(refinementFactor, 10.0));

    // Calculate elevation gradients at each profile point
    int nProfile = elevationProfile.length;
    double dxProfile = length / (nProfile - 1);
    double[] gradients = new double[nProfile];
    double maxGrad = 0;
    for (int i = 0; i < nProfile; i++) {
      if (i == 0) {
        gradients[i] = Math.abs(elevationProfile[1] - elevationProfile[0]) / dxProfile;
      } else if (i == nProfile - 1) {
        gradients[i] = Math.abs(elevationProfile[i] - elevationProfile[i - 1]) / dxProfile;
      } else {
        gradients[i] = Math.abs(elevationProfile[i + 1] - elevationProfile[i - 1]) / (2.0 * dxProfile);
      }
      maxGrad = Math.max(maxGrad, gradients[i]);
    }

    if (maxGrad < 0.01) {
      // Essentially flat, use uniform mesh
      setNumberOfSections(baseSections);
      this.sectionLengths = null;
      return;
    }

    // Compute desired section density (inverse of desired dx) along the pipe
    // Higher gradient → shorter sections
    double[] density = new double[baseSections];
    double baseDx = length / baseSections;
    for (int i = 0; i < baseSections; i++) {
      double pos = (i + 0.5) * baseDx;
      // Interpolate gradient at this position
      double fracIdx = pos / dxProfile;
      int idx = Math.min((int) fracIdx, nProfile - 2);
      double frac = fracIdx - idx;
      double localGrad = gradients[idx] * (1 - frac) + gradients[idx + 1] * frac;
      // Refinement: scale by 1 to refinementFactor based on gradient
      density[i] = 1.0 + (refinementFactor - 1.0) * (localGrad / maxGrad);
    }

    // Convert density to section lengths: higher density → shorter section
    // Section length is inversely proportional to density
    double totalInvDensity = 0;
    for (int i = 0; i < baseSections; i++) {
      totalInvDensity += 1.0 / density[i];
    }
    double[] lengths = new double[baseSections];
    for (int i = 0; i < baseSections; i++) {
      lengths[i] = length * (1.0 / density[i]) / totalInvDensity;
      // Clamp to reasonable range: [dx/refinementFactor, dx*refinementFactor]
      lengths[i] = Math.max(lengths[i], baseDx / refinementFactor);
      lengths[i] = Math.min(lengths[i], baseDx * refinementFactor);
    }

    // Normalise so they sum exactly to total length
    double sum = 0;
    for (double l : lengths) {
      sum += l;
    }
    for (int i = 0; i < lengths.length; i++) {
      lengths[i] *= length / sum;
    }

    setSectionLengths(lengths);
  }

  /**
   * Get number of sections.
   *
   * @return Number of sections
   */
  public int getNumberOfSections() {
    return numberOfSections;
  }

  /**
   * Set the legacy section-indexed elevation profile.
   *
   * <p>
   * This preserves the historical convention: entry i is stored on section i and the next elevation difference is
   * divided by that section's arc length; the last available inclination is repeated. Use
   * {@link #setCellFaceElevationProfile(double[])} to specify physical finite-volume faces and midpoint elevations.
   * Calling this method selects the legacy convention and clears any explicit face profile.
   * </p>
   *
   * @param elevations Elevation at each section (m)
   */
  public void setElevationProfile(double[] elevations) {
    staggeredStep = null;
    this.elevationProfile = elevations.clone();
    this.cellFaceElevationProfile = null;
  }

  /**
   * Get the configured elevation profile.
   *
   * @return copy of the elevation profile in metres, or {@code null} when no profile is configured
   */
  public double[] getElevationProfile() {
    return elevationProfile == null ? null : elevationProfile.clone();
  }

  /**
   * Specify the elevations of all finite-volume faces using the current mesh.
   *
   * <p>
   * Supply N+1 elevations in metres, starting at the inlet face and ending at the outlet face. Cell lengths are arc
   * lengths along the pipe axis; each cell is represented by a straight segment with sine of inclination equal to its
   * face elevation rise divided by its length. The cell elevation is the mean of its two face elevations. Thus
   * integrated gravity uses the specified elevation rise once, including the first and last half cells. Steady
   * pressures are midpoint values and specified boundary pressures lie at their physical external faces.
   * </p>
   *
   * <p>
   * Set total length and the uniform or nonuniform mesh before this method. Replace the face profile after changing the
   * mesh; automatic refinement cannot reinterpret these samples. Invalid inputs are rejected before the previous
   * profile is replaced and are rechecked before initialization. The legacy elevation profile is cleared. This geometry
   * convention does not qualify general hydrostatic balance of the transient operator or a steady/transient closure
   * fixed point.
   * </p>
   *
   * @param elevations finite elevations in metres, one per cell face
   * @throws IllegalArgumentException if the mesh or elevations are inconsistent or a rise exceeds the cell arc length
   */
  public void setCellFaceElevationProfile(double[] elevations) {
    validateCellFaceElevationProfile(elevations);
    staggeredStep = null;
    cellFaceElevationProfile = elevations.clone();
    elevationProfile = null;
  }

  /** @return defensive copy of the explicit face elevations in metres, or null for the legacy convention */
  public double[] getCellFaceElevationProfile() {
    return cellFaceElevationProfile == null ? null : cellFaceElevationProfile.clone();
  }

  /** Validate the explicit terrain against arc lengths without changing geometry or accepted state. */
  private void validateCellFaceElevationProfile(double[] elevations) {
    int count = sectionLengths == null ? numberOfSections : sectionLengths.length;
    if (count < 2 || elevations == null || elevations.length != count + 1 || !(length > 0.0)
        || !Double.isFinite(length)) {
      throw new IllegalArgumentException(
          "Cell-face terrain requires N+1 elevations, at least two cells and finite positive length");
    }
    for (double elevation : elevations) {
      if (!Double.isFinite(elevation)) {
        throw new IllegalArgumentException("Cell-face elevations must be finite");
      }
    }
    double total = 0.0;
    for (int cell = 0; cell < count; cell++) {
      double cellLength = sectionLengths == null ? length / count : sectionLengths[cell];
      if (!(cellLength > 0.0) || !Double.isFinite(cellLength)) {
        throw new IllegalArgumentException("Cell-face terrain requires finite positive cell arc lengths");
      }
      total += cellLength;
      double rise = elevations[cell + 1] - elevations[cell];
      double scale = Math.max(cellLength, Math.max(Math.abs(elevations[cell]), Math.abs(elevations[cell + 1])));
      double roundoff = 8.0 * Math.ulp(scale);
      if (!Double.isFinite(rise) || Math.abs(rise) - cellLength > roundoff) {
        throw new IllegalArgumentException("Cell-face elevation rise exceeds the arc length of cell " + cell);
      }
    }
    double roundoff = 16.0 * count * Math.ulp(Math.max(length, total));
    if (!Double.isFinite(total) || Math.abs(total - length) > roundoff) {
      throw new IllegalArgumentException("Cell arc lengths must sum to total pipe length for cell-face terrain");
    }
  }

  /**
   * Set outlet pressure.
   *
   * @param pressure Pressure (Pa)
   */
  @Override
  public void setOutletPressure(double pressure) {
    this.outletPressure = pressure;
    this.outletPressureSet = true;
  }

  /**
   * Specify the external thermodynamic reservoir used by a constant-pressure inlet.
   *
   * <p>
   * The fluid is defensively copied and flashed at each newly prescribed inlet pressure. Its composition, temperature,
   * density, acoustic speed and enthalpy supply signed inflow; reversed flow continues to use the first pipe cell as
   * donor. Pass {@code null} to use the connected inlet stream as the reservoir.
   * </p>
   *
   * @param fluid external inlet reservoir, or {@code null} for the connected inlet stream
   */
  public void setInletBoundaryFluid(SystemInterface fluid) {
    inletBoundaryFluid = fluid == null ? null : fluid.clone();
    pressureInletReservoirCache = null;
    pressureInletReservoirCachePressure = Double.NaN;
  }

  /**
   * Get a defensive copy of the pressure-driven inlet reservoir.
   *
   * @return configured reservoir, or {@code null} when the connected inlet stream is used
   */
  public SystemInterface getInletBoundaryFluid() {
    return inletBoundaryFluid == null ? null : inletBoundaryFluid.clone();
  }

  /**
   * Get the number of thermodynamic flashes performed for pressure-driven inlet states.
   *
   * <p>
   * An explicitly configured inlet reservoir is isolated from external mutation, so repeated solver stages at one
   * prescribed pressure reuse one flash. A connected stream is not isolated and is therefore flashed on every boundary
   * application. This counter allows callers and qualification tests to verify that distinction.
   * </p>
   *
   * @return cumulative pressure-inlet flash count
   */
  public long getPressureInletFlashCount() {
    return pressureInletFlashCount;
  }

  /**
   * Specify the external thermodynamic donor used only for reversed phase flow at a pressure outlet.
   *
   * <p>
   * The fluid is defensively copied. Its flashed phase composition, density and enthalpy supply material entering from
   * the outlet; the configured outlet pressure remains the mechanical traction. Forward outflow continues to use the
   * final pipe cell. Call {@link #setAllowOutletPhaseBackflow(boolean)} separately to enable signed flow. Pass
   * {@code null} to clear the external donor.
   * </p>
   *
   * @param fluid external donor fluid, or {@code null}
   */
  public void setOutletBoundaryFluid(SystemInterface fluid) {
    if (fluid == null && componentTransportEnabled && equations.isOutletPhaseBackflowAllowed()) {
      throw new IllegalStateException(componentOutletBackflowUnsupportedMessage());
    }
    outletBoundaryFluid = fluid == null ? null : fluid.clone();
  }

  /**
   * Get a defensive copy of the reversed-outlet thermodynamic donor.
   *
   * @return configured donor, or {@code null}
   */
  public SystemInterface getOutletBoundaryFluid() {
    return outletBoundaryFluid == null ? null : outletBoundaryFluid.clone();
  }

  /**
   * Select a gas-only constant-pressure outlet that retains oil and water in the pipe.
   *
   * <p>
   * Gas keeps the existing signed pressure-face mass, component and energy contracts. Oil and water keep their pressure
   * and hydrostatic traction but have exactly zero external mass, component and advected-energy transfer. Internal
   * liquid transport and gravity drainage remain active. When signed gas fallback is enabled, an explicit external
   * thermodynamic donor is still required for named-component transport.
   * </p>
   *
   * @param enabled true to retain both liquid phases at the outlet
   */
  public void setGasOnlyOutletTakeoff(boolean enabled) {
    equations.setGasOnlyOutletTakeoff(enabled);
  }

  /** @return true when only gas may cross the external pressure outlet */
  public boolean isGasOnlyOutletTakeoffEnabled() {
    return equations.isGasOnlyOutletTakeoffEnabled();
  }

  /**
   * Set inlet boundary condition type.
   *
   * <p>
   * Options:
   * <ul>
   * <li>STREAM_CONNECTED (default): Flow rate, temperature, composition from inlet stream</li>
   * <li>CONSTANT_FLOW: Use explicit mass flow set via setInletMassFlow()</li>
   * <li>CONSTANT_PRESSURE: Use explicit pressure set via setInletPressure()</li>
   * </ul>
   *
   * @param bcType the inlet boundary condition type
   */
  public void setInletBoundaryCondition(BoundaryCondition bcType) {
    this.inletBCType = bcType;
  }

  /**
   * Set outlet boundary condition type.
   *
   * <p>
   * Options:
   * <ul>
   * <li>CONSTANT_PRESSURE (default): Fixed pressure at outlet</li>
   * <li>CONSTANT_FLOW: Fixed mass flow at outlet (requires inlet pressure BC)</li>
   * <li>STREAM_CONNECTED: Pressure from downstream equipment</li>
   * <li>CLOSED: Zero flow velocity (blocked/shut-in) - pressure floats</li>
   * </ul>
   *
   * @param bcType the outlet boundary condition type
   */
  public void setOutletBoundaryCondition(BoundaryCondition bcType) {
    this.outletBCType = bcType;
  }

  /**
   * Get inlet boundary condition type.
   *
   * @return the inlet boundary condition type
   */
  public BoundaryCondition getInletBoundaryCondition() {
    return inletBCType;
  }

  /**
   * Get outlet boundary condition type.
   *
   * @return the outlet boundary condition type
   */
  public BoundaryCondition getOutletBoundaryCondition() {
    return outletBCType;
  }

  /**
   * Set inlet mass flow for CONSTANT_FLOW boundary condition.
   *
   * <p>
   * Positive flow uses the external inlet stream as donor. Negative flow is physical outflow and uses the first pipe
   * cell as donor, retaining its phase split, composition and enthalpy.
   * </p>
   *
   * @param massFlow Mass flow rate (kg/s)
   */
  public void setInletMassFlow(double massFlow) {
    this.inletMassFlow = massFlow;
    this.inletMassFlowSet = true;
  }

  /**
   * Set inlet mass flow with unit for CONSTANT_FLOW boundary condition.
   *
   * @param massFlow Mass flow rate value
   * @param unit Unit ("kg/s", "kg/hr", "kg/sec", "ton/hr")
   */
  public void setInletMassFlow(double massFlow, String unit) {
    double mDot;
    switch (unit.toLowerCase()) {
    case "kg/hr":
      mDot = massFlow / 3600.0;
      break;
    case "ton/hr":
      mDot = massFlow * 1000.0 / 3600.0;
      break;
    default:
      mDot = massFlow;
    }
    setInletMassFlow(mDot);
  }

  /**
   * Set inlet pressure for CONSTANT_PRESSURE boundary condition.
   *
   * @param pressure Pressure (Pa)
   */
  @Override
  public void setInletPressure(double pressure) {
    if (Double.compare(this.inletPressure, pressure) != 0) {
      pressureInletReservoirCache = null;
      pressureInletReservoirCachePressure = Double.NaN;
    }
    this.inletPressure = pressure;
    this.inletPressureSet = true;
  }

  /**
   * Set inlet pressure with unit.
   *
   * @param pressure Pressure value
   * @param unit Pressure unit ("Pa", "bara", "barg", "psia")
   */
  public void setInletPressure(double pressure, String unit) {
    double P_pa;
    switch (unit.toLowerCase()) {
    case "bara":
    case "bar":
      P_pa = pressure * 1e5;
      break;
    case "barg":
      P_pa = (pressure + 1.01325) * 1e5;
      break;
    case "psia":
      P_pa = pressure * 6894.76;
      break;
    default:
      P_pa = pressure;
    }
    setInletPressure(P_pa);
  }

  /**
   * Set outlet pressure with unit.
   *
   * @param pressure Pressure value
   * @param unit Pressure unit ("Pa", "bara", "barg", "psia")
   */
  @Override
  public void setOutletPressure(double pressure, String unit) {
    double P_pa;
    switch (unit.toLowerCase()) {
    case "bara":
    case "bar":
      P_pa = pressure * 1e5;
      break;
    case "barg":
      P_pa = (pressure + 1.01325) * 1e5;
      break;
    case "psia":
      P_pa = pressure * 6894.76;
      break;
    default:
      P_pa = pressure;
    }
    setOutletPressure(P_pa);
  }

  /**
   * Close the pipe outlet (blocked/shut-in condition).
   *
   * <p>
   * Sets outlet boundary condition to CLOSED, meaning zero flow velocity at outlet. Useful for:
   * <ul>
   * <li>Shut-in scenario analysis</li>
   * <li>Pressure surge/water hammer studies</li>
   * <li>Line packing simulations</li>
   * <li>Emergency shutdown modeling</li>
   * </ul>
   *
   * <p>
   * Pressure builds up as mass accumulates only with {@link #setEnableCoupledPressureMomentum(boolean)} enabled. With
   * the default pressure split the profile is rebuilt from steady friction and gravity, so it stays flat while the
   * inventory grows; {@code runTransient} logs a warning in that case.
   * </p>
   */
  public void closeOutlet() {
    this.outletBCType = BoundaryCondition.CLOSED;
  }

  /**
   * Open the pipe outlet with constant pressure boundary condition.
   *
   * <p>
   * Restores outlet to CONSTANT_PRESSURE boundary condition. The outlet pressure is set to the value previously set via
   * setOutletPressure(), or defaults to 1 bara if not set.
   */
  public void openOutlet() {
    if (!outletPressureSet) {
      this.outletPressure = 1e5; // Default to 1 bara
    }
    this.outletBCType = BoundaryCondition.CONSTANT_PRESSURE;
  }

  /**
   * Open the pipe outlet with specified pressure.
   *
   * @param pressure Outlet pressure value
   * @param unit Pressure unit ("Pa", "bara", "barg", "psia")
   */
  public void openOutlet(double pressure, String unit) {
    setOutletPressure(pressure, unit);
    this.outletBCType = BoundaryCondition.CONSTANT_PRESSURE;
  }

  /**
   * Close the pipe inlet (blocked/no inflow condition).
   *
   * <p>
   * Sets inlet boundary condition to CLOSED, meaning zero flow velocity at inlet. Pressure will decrease during
   * transient simulation as mass leaves the pipe. Useful for:
   * <ul>
   * <li>Blowdown simulation</li>
   * <li>Depressurization studies</li>
   * <li>Emergency shutdown with upstream closure</li>
   * </ul>
   */
  public void closeInlet() {
    this.inletBCType = BoundaryCondition.CLOSED;
  }

  /**
   * Open the pipe inlet with stream-connected boundary condition.
   *
   * <p>
   * Restores inlet to STREAM_CONNECTED boundary condition, using flow rate, temperature, and composition from the
   * connected inlet stream.
   */
  public void openInlet() {
    this.inletBCType = BoundaryCondition.STREAM_CONNECTED;
  }

  /**
   * Check if outlet is closed.
   *
   * @return true if outlet boundary condition is CLOSED
   */
  public boolean isOutletClosed() {
    return outletBCType == BoundaryCondition.CLOSED;
  }

  /**
   * Check if inlet is closed.
   *
   * @return true if inlet boundary condition is CLOSED
   */
  public boolean isInletClosed() {
    return inletBCType == BoundaryCondition.CLOSED;
  }

  /**
   * Set CFL number for time stepping.
   *
   * @param cfl CFL number (0 &lt; cfl &lt; 1)
   * @throws IllegalArgumentException if the CFL number is not finite and strictly between zero and one
   */
  public void setCflNumber(double cfl) {
    if (!Double.isFinite(cfl) || cfl <= 0.0 || cfl >= 1.0) {
      throw new IllegalArgumentException("CFL number must be finite and strictly between zero and one");
    }
    this.cflNumber = cfl;
    if (timeIntegrator != null) {
      timeIntegrator.setCflNumber(cflNumber);
    }
  }

  /**
   * Set the collocated time integration method. Selecting a method after configuring severe slugging clears the
   * staggered history and additional gas volume. Other settings such as the feed phase split remain unchanged.
   * Reinitialize with {@link #run()} before stepping again.
   *
   * <p>
   * {@link TimeIntegrator.Method#IMEX_PRESSURE_CORRECTION} provides a semi-implicit momentum correction while retaining
   * explicit phase-mass transport. Its legacy scalar correction is not a coupled multiphase volume solve. Select the
   * pressure/momentum coupling separately where required, inspect its convergence diagnostics, and establish usable
   * time steps by refinement rather than assuming acoustic or explicit-source stability.
   * </p>
   *
   * @param method integration method (RK4, EULER, IMEX_PRESSURE_CORRECTION, etc.)
   */
  public void setTimeIntegrationMethod(TimeIntegrator.Method method) {
    if (staggeredMomentum) {
      staggeredMomentum = false;
      additionalGasVolumeM3 = 0.0;
      staggeredStep = null;
      lastMassBalanceReport = null;
      sections = null;
    }
    if (timeIntegrator != null) {
      timeIntegrator.setMethod(method);
    }
  }

  /**
   * Get the collocated integration method. This is inactive while {@link #isSevereSluggingConfigured()} is true.
   *
   * @return current integration method
   */
  public TimeIntegrator.Method getTimeIntegrationMethod() {
    if (timeIntegrator != null) {
      return timeIntegrator.getMethod();
    }
    return TimeIntegrator.Method.RK4;
  }

  /**
   * Enable or disable conservative local implicit treatment of dispersed-bubble drag.
   *
   * <p>
   * The treatment is opt-in because the corrected closure is not yet quantitatively validated by the public Tengesdal
   * severe-slugging benchmark. Enabling it selects the configured bubble force (Schiller-Naumann by default) and the
   * local implicit source solve together.
   * </p>
   *
   * @param enable true to use the local stiff source solve
   */
  public void setEnableStiffBubbleDrag(boolean enable) {
    equations.setEnableStiffBubbleDrag(enable);
  }

  /**
   * Check whether dispersed-bubble drag uses the conservative local implicit source solve.
   *
   * @return true when the stiff source treatment is enabled
   */
  public boolean isStiffBubbleDragEnabled() {
    return equations.isStiffBubbleDragEnabled();
  }

  /**
   * Select a correlation for the corrected bubble force. Enable stiff bubble drag separately to activate it.
   *
   * @param model drag correlation for bubble and dispersed-bubble regimes
   */
  public void setBubbleDragModel(BubbleDragModel model) {
    equations.getInterfacialFriction().setBubbleDragModel(model);
  }

  /** @return configured correlation for the stiff dispersed-bubble source */
  public BubbleDragModel getBubbleDragModel() {
    return equations.getInterfacialFriction().getBubbleDragModel();
  }

  /**
   * Get the bubble-size closure used by bubble and dispersed-bubble regimes.
   *
   * @return mutable bubble-size closure configuration
   */
  public BubbleSizeClosure getBubbleSizeClosure() {
    return equations.getBubbleSizeClosure();
  }

  /**
   * Set the fixed bubble-size surface tension.
   *
   * <p>
   * This value is used by default and preserves legacy behavior at {@code 0.02 N/m}. Enable local surface tension
   * explicitly to use each section's thermodynamic phase-property value instead.
   * </p>
   *
   * @param surfaceTension fixed surface tension in N/m
   */
  public void setBubbleSurfaceTension(double surfaceTension) {
    getBubbleSizeClosure().setSurfaceTension(surfaceTension);
  }

  /** @return configured fixed bubble-size surface tension in N/m */
  public double getBubbleSurfaceTension() {
    return getBubbleSizeClosure().getSurfaceTension();
  }

  /**
   * Select local thermodynamic phase-property surface tension for the bubble-size closure.
   *
   * @param useLocal true to use the surface tension stored for each pipe section
   */
  public void setUseLocalBubbleSurfaceTension(boolean useLocal) {
    getBubbleSizeClosure().setUseLocalSurfaceTension(useLocal);
  }

  /** @return true when section-local surface tension is selected */
  public boolean isUseLocalBubbleSurfaceTension() {
    return getBubbleSizeClosure().isUseLocalSurfaceTension();
  }

  /**
   * Set the maximum bubble diameter as a fraction of pipe diameter.
   *
   * @param fraction fraction in the interval (0, 1]
   */
  public void setMaximumBubbleDiameterFraction(double fraction) {
    getBubbleSizeClosure().setMaximumPipeDiameterFraction(fraction);
  }

  /** @return maximum bubble diameter divided by pipe diameter */
  public double getMaximumBubbleDiameterFraction() {
    return getBubbleSizeClosure().getMaximumPipeDiameterFraction();
  }

  /**
   * Set maximum simulation time for transient calculations.
   *
   * @param time Maximum simulation time in seconds
   */
  public void setMaxSimulationTime(double time) {
    this.maxSimulationTime = Math.max(1.0, time);
  }

  /**
   * Get maximum simulation time.
   *
   * @return Maximum simulation time in seconds
   */
  public double getMaxSimulationTime() {
    return maxSimulationTime;
  }

  /**
   * Enable/disable energy equation.
   *
   * @param include true to include energy equation
   */
  public void setIncludeEnergyEquation(boolean include) {
    this.includeEnergyEquation = include;
    if (equations != null) {
      equations.setIncludeEnergyEquation(include);
    }
  }

  /**
   * Set surface temperature for heat transfer calculations.
   *
   * <p>
   * Defines the thermal boundary temperature and enables the energy equation. A positive heat-transfer coefficient,
   * coefficient profile, or configured multi-layer calculator is also required before a transient heat flux is applied.
   * </p>
   *
   * @param temperature Surface temperature in the specified unit
   * @param unit Temperature unit ("K" or "C")
   */
  public void setSurfaceTemperature(double temperature, String unit) {
    if ("K".equals(unit)) {
      this.surfaceTemperature = temperature;
    } else if ("C".equals(unit)) {
      this.surfaceTemperature = temperature + 273.15;
    } else {
      throw new IllegalArgumentException("Unsupported temperature unit: " + unit + ". Use 'K' or 'C'.");
    }
    this.enableHeatTransfer = true;
    this.includeEnergyEquation = true;
    if (equations != null) {
      equations.setIncludeEnergyEquation(true);
      equations.setSurfaceTemperature(this.surfaceTemperature);
      // The post-step temperature model owns ambient heat exchange.
      equations.setEnableHeatTransfer(false);
    }
  }

  /**
   * Set the overall heat transfer coefficient used by the simple thermal model.
   *
   * <p>
   * Heat transfer rate: Q = U * A * (T_pipe - T_surface)<br>
   * where U = overall heat transfer coefficient (W/(m²·K))<br>
   * A = pipe surface area (m²)<br>
   * T_pipe = bulk fluid temperature (K)<br>
   * T_surface = surrounding surface temperature (K)<br>
   * </p>
   *
   * <p>
   * Typical values:
   * <ul>
   * <li>Insulated subsea pipe: 5-15 W/(m²·K)</li>
   * <li>Uninsulated subsea pipe: 20-30 W/(m²·K)</li>
   * <li>Exposed/above-ground pipe: 50-100 W/(m²·K)</li>
   * </ul>
   *
   * <p>
   * For the multi-layer model, this value enables heat transfer and reports the configuration-level overall U-value; it
   * is not used as the fluid-side film coefficient. Configure the zero-throughput fluid film with
   * {@link #setStagnantInnerHeatTransferCoefficient(double)}.
   * </p>
   *
   * @param heatTransferCoefficient overall heat transfer coefficient in W/(m²·K)
   */
  @Override
  public void setHeatTransferCoefficient(double heatTransferCoefficient) {
    if (heatTransferCoefficient < 0) {
      throw new IllegalArgumentException("Heat transfer coefficient must be non-negative: " + heatTransferCoefficient);
    }
    this.heatTransferCoefficient = heatTransferCoefficient;
    this.enableHeatTransfer = heatTransferCoefficient > 0;
    if (heatTransferCoefficient > 0) {
      this.includeEnergyEquation = true;
      if (equations != null) {
        equations.setIncludeEnergyEquation(true);
        equations.setHeatTransferCoefficient(heatTransferCoefficient);
        // The post-step temperature model owns ambient heat exchange.
        equations.setEnableHeatTransfer(false);
      }
    }
  }

  /**
   * Get the surface temperature used for heat transfer calculations.
   *
   * @return Surface temperature in Kelvin
   */
  public double getSurfaceTemperature() {
    return surfaceTemperature;
  }

  /**
   * Set the direct electrical heating (DEH) power delivered to the fluid, distributed uniformly over the pipe length.
   *
   * <p>
   * DEH passes current through the pipe wall to keep the fluid above the hydrate or wax formation temperature. The
   * power set here is the electrical power actually reaching the fluid, so cable and coating losses must already be
   * deducted. It is added directly to the fluid energy equation, independently of the wall heat loss it counteracts,
   * and therefore bypasses the wall thermal mass in transient runs. The same convention is used by
   * {@link PipeBeggsAndBrills#setDirectElectricalHeatingPower(double)}, so the two models can be compared
   * like-for-like. DEH is active in both steady-state and transient runs, and also when wall heat transfer is off.
   * </p>
   *
   * @param power total DEH power delivered to the fluid in W, non-negative
   * @throws IllegalArgumentException if power is negative or the pipe length is not positive
   */
  public void setDirectElectricalHeatingPower(double power) {
    if (power < 0) {
      throw new IllegalArgumentException("DEH power must be non-negative, got: " + power);
    }
    if (!Double.isFinite(length) || length <= 0) {
      throw new IllegalArgumentException("Pipe length must be set before the total DEH power");
    }
    this.directElectricalHeatingPowerPerMeter = power / length;
    if (this.directElectricalHeatingPowerPerMeter > 0) {
      this.includeEnergyEquation = true;
      if (equations != null) {
        equations.setIncludeEnergyEquation(true);
      }
    }
  }

  /**
   * Set the direct electrical heating (DEH) power per metre of pipe.
   *
   * @param powerPerMeter DEH power delivered to the fluid in W/m, non-negative
   * @throws IllegalArgumentException if powerPerMeter is negative
   * @see #setDirectElectricalHeatingPower(double)
   */
  public void setDirectElectricalHeatingPowerPerMeter(double powerPerMeter) {
    if (powerPerMeter < 0) {
      throw new IllegalArgumentException("DEH power per metre must be non-negative, got: " + powerPerMeter);
    }
    this.directElectricalHeatingPowerPerMeter = powerPerMeter;
    if (powerPerMeter > 0) {
      this.includeEnergyEquation = true;
      if (equations != null) {
        equations.setIncludeEnergyEquation(true);
      }
    }
  }

  /**
   * Get the direct electrical heating (DEH) power per metre of pipe.
   *
   * @return DEH power delivered to the fluid in W/m, zero when DEH is not used
   */
  public double getDirectElectricalHeatingPowerPerMeter() {
    return directElectricalHeatingPowerPerMeter;
  }

  /**
   * Get the total direct electrical heating (DEH) power over the pipe length.
   *
   * @return total DEH power delivered to the fluid in W, zero when DEH is not used or the length is unset
   */
  public double getDirectElectricalHeatingPower() {
    if (!Double.isFinite(length)) {
      return 0.0;
    }
    return directElectricalHeatingPowerPerMeter * length;
  }

  /**
   * Get the overall or simple-model heat transfer coefficient.
   *
   * @return overall heat transfer coefficient in W/(m²·K)
   */
  @Override
  public double getHeatTransferCoefficient() {
    return heatTransferCoefficient;
  }

  /**
   * Set the fluid-side heat transfer coefficient used at zero local face throughput.
   *
   * <p>
   * This coefficient is used by the multi-layer transient model and the simple model's physical wall-film split when
   * the local cell has no gas, oil, or water throughput. It represents stagnant fluid-to-inner-wall heat transfer and
   * is independent of the overall pipe-to-ambient coefficient configured by
   * {@link #setHeatTransferCoefficient(double)}. The default is 50 W/(m2 K), a pragmatic gas-rich shutdown assumption
   * that should be replaced with a case-specific value when available.
   * </p>
   *
   * @param coefficient stagnant fluid-side heat transfer coefficient in W/(m2 K)
   * @throws IllegalArgumentException if the coefficient is negative or non-finite
   */
  public void setStagnantInnerHeatTransferCoefficient(double coefficient) {
    if (!Double.isFinite(coefficient) || coefficient < 0.0) {
      throw new IllegalArgumentException(
          "Stagnant inner heat transfer coefficient must be finite and non-negative: " + coefficient);
    }
    stagnantInnerHeatTransferCoefficient = coefficient;
  }

  /**
   * Get the fluid-side heat transfer coefficient used at zero local face throughput.
   *
   * @return stagnant fluid-side heat transfer coefficient in W/(m2 K)
   */
  public double getStagnantInnerHeatTransferCoefficient() {
    return stagnantInnerHeatTransferCoefficient;
  }

  /**
   * Check if heat transfer is enabled.
   *
   * @return true if heat transfer modeling is active
   */
  public boolean isHeatTransferEnabled() {
    return enableHeatTransfer && heatTransferCoefficient > 0;
  }

  /**
   * Use the phase mass fractions supplied by a connected stream for a source-free flow inlet. Select this when upstream
   * equipment meters the gas and liquid separately. Both steady and transient calculations scale the supplied fractions
   * by the boundary mass rate. By default the feed equilibrates at the pipe inlet pressure.
   *
   * @param enable true to use the stream phase split
   */
  public void setUseStreamPhaseSplit(boolean enable) {
    useStreamPhaseSplit = enable;
  }

  /**
   * Enable/disable mass transfer (flashing/condensation).
   *
   * <p>
   * When enabled, PT-flash equilibrium generates conservative gas, hydrocarbon-liquid, and aqueous-liquid sources.
   * Condensation follows the equilibrium liquid mass split, while evaporation is limited by the actual oil and water
   * inventories. Transferred momentum uses donor velocity. The hydrodynamic state tracks bulk phase inventories. When
   * {@link #setComponentTransportEnabled(boolean)} is enabled before {@link #run()}, the same accepted phase sources
   * are also mapped by component identity and their composition-dependent latent heat enters the thermal ledger.
   * </p>
   *
   * @param include true to include mass transfer
   */
  public synchronized void setIncludeMassTransfer(boolean include) {
    if (equations != null) {
      equations.setIncludeMassTransfer(include);
    }
    this.includeMassTransfer = include;
  }

  /**
   * Check whether conservative flash-driven phase transfer is enabled.
   *
   * @return true when mass transfer is enabled
   */
  public boolean isMassTransferEnabled() {
    return includeMassTransfer;
  }

  /**
   * Set relaxation time for flash-driven evaporation/condensation source terms.
   *
   * @param relaxationTime relaxation time in seconds
   */
  public void setMassTransferRelaxationTime(double relaxationTime) {
    if (equations != null) {
      equations.setMassTransferRelaxationTime(relaxationTime);
    }
  }

  /**
   * Enable/disable slug tracking.
   *
   * @param enable true to enable slug tracking
   */
  public void setEnableSlugTracking(boolean enable) {
    this.enableSlugTracking = enable;
  }

  /**
   * Enable adaptive timestepping.
   *
   * <p>
   * When enabled, the solver automatically adjusts the internal sub-step size to maintain stability. Per sub-step, it:
   * (1) recomputes the CFL-stable dt from current velocities, (2) monitors solution quality (pressure change, holdup
   * divergence, velocity blow-up), (3) rejects bad steps and halves dt with state rollback, (4) gradually grows dt back
   * when stable.
   * </p>
   *
   * <p>
   * With IMEX integration, the CFL estimate uses material velocities rather than sound speed. Step rejection improves
   * robustness but does not by itself establish accuracy or stability for a particular transient; benchmark timestep
   * sensitivity for the scenario being reported.
   * </p>
   *
   * @param enable true to enable adaptive timestepping
   */
  public void setEnableAdaptiveTimestepping(boolean enable) {
    this.enableAdaptiveTimestepping = enable;
    if (enable) {
      this.adaptiveDtFactor = 1.0;
    }
  }

  /**
   * Check if adaptive timestepping is enabled.
   *
   * @return true if adaptive timestepping is enabled
   */
  public boolean isAdaptiveTimesteppingEnabled() {
    return enableAdaptiveTimestepping;
  }

  /**
   * Set the maximum number of accepted and rejected substep attempts per transient call.
   *
   * <p>
   * Exhausting this budget throws with an incomplete-interval diagnostic. It never increases the CFL step. Accepted
   * work remains available in the conservation report and simulation clocks.
   * </p>
   *
   * @param maximum positive attempt limit
   * @throws IllegalArgumentException if the limit is not positive
   */
  public void setMaximumTransientSubsteps(int maximum) {
    if (maximum <= 0) {
      throw new IllegalArgumentException("Maximum transient substeps must be positive");
    }
    maximumTransientSubsteps = maximum;
  }

  /**
   * Get the substep attempt budget of a short transient call.
   *
   * @return configured budget, or the default of 50000 adaptive / 10000 non-adaptive attempts
   * @see #getMaximumTransientSubsteps(double)
   */
  public int getMaximumTransientSubsteps() {
    return maximumTransientSubsteps > 0 ? maximumTransientSubsteps : (enableAdaptiveTimestepping ? 50000 : 10000);
  }

  /**
   * Get the substep attempt budget of a transient call with a given duration.
   *
   * <p>
   * A configured budget always applies. The default is a fixed number, except after {@link #configureSevereSlugging()}.
   * That step has a known largest duration, so its default grows with the interval: 20 attempts for each step of the
   * largest duration, at least 50000 and at most 10 million.
   * </p>
   *
   * @param intervalSeconds requested duration of the call in s
   * @return maximum number of accepted and rejected attempts
   * @throws IllegalArgumentException if the interval is not positive and finite
   */
  public int getMaximumTransientSubsteps(double intervalSeconds) {
    if (!Double.isFinite(intervalSeconds) || intervalSeconds <= 0.0) {
      throw new IllegalArgumentException("Transient interval must be positive and finite");
    }
    int fixedBudget = getMaximumTransientSubsteps();
    if (maximumTransientSubsteps > 0 || !staggeredMomentum || staggeredStep == null) {
      return fixedBudget;
    }
    return staggeredStep.defaultAttemptLimit(intervalSeconds, fixedBudget);
  }

  /**
   * Get the current adaptive dt factor (1.0 = full CFL step, lower = reduced for stability).
   *
   * <p>
   * Useful for monitoring: if this stays well below 1.0, the simulation is fighting instability.
   * </p>
   *
   * @return current adaptive dt factor in range [0.001, 1.0]
   */
  public double getAdaptiveDtFactor() {
    return adaptiveDtFactor;
  }

  /**
   * Set the maximum pressure before adaptive dt reduction triggers.
   *
   * @param maxPressureBar maximum pressure in bara (default 1000)
   */
  public void setAdaptiveMaxPressure(double maxPressureBar) {
    this.adaptiveMaxPressure = Math.max(10.0, maxPressureBar) * 1e5;
  }

  /**
   * Enable water-oil velocity slip modeling.
   *
   * <p>
   * When enabled, uses 7-equation model with separate oil and water momentum equations, allowing water and oil phases
   * to flow at different velocities. This is important for:
   * </p>
   * <ul>
   * <li>Uphill flow: water slips back relative to oil due to higher density</li>
   * <li>Downhill flow: water accelerates relative to oil</li>
   * <li>Stratified oil-water flow with shear at interface</li>
   * </ul>
   *
   * @param enable true to enable 7-equation model with oil-water slip
   */
  public void setEnableWaterOilSlip(boolean enable) {
    if (equations != null) {
      equations.setEnableWaterOilSlip(enable);
    }
  }

  /**
   * Check if water-oil velocity slip modeling is enabled.
   *
   * @return true if 7-equation model is enabled
   */
  public boolean isWaterOilSlipEnabled() {
    if (equations != null) {
      return equations.isEnableWaterOilSlip();
    }
    return false;
  }

  /**
   * Select the optional two-sided Rusanov operator for internal phase faces.
   *
   * <p>
   * This experimental route retains both donor compositions through accepted Runge-Kutta component transport. It
   * requires {@link #setEnableWaterOilSlip(boolean) independent oil/water faces}; it is deliberately rejected by the
   * one-direction unsplit complementarity route and by reconstructed slug-face transport. The default AUSM+ operator is
   * unchanged.
   * </p>
   *
   * @param enabled true to select Rusanov on internal faces
   */
  public void setRusanovInternalFluxEnabled(boolean enabled) {
    equations.setRusanovInternalFluxEnabled(enabled);
  }

  /**
   * Select a two-donor local Lax-Friedrichs transport flux using the maximum occupied phase speed at each face. The
   * coupled pressure-momentum solve supplies the acoustic response. Stationary phase contacts have zero mass diffusion
   * and countercurrent donors carry their own momentum, enthalpy and composition.
   *
   * @param enabled true to select material-wave Rusanov, false to restore AUSM+
   * @see #setEnableCoupledPressureMomentum(boolean)
   * @see #setEnableWaterOilSlip(boolean)
   */
  public void setMaterialWaveRusanovEnabled(boolean enabled) {
    equations.setMaterialWaveRusanovEnabled(enabled);
  }

  /** @return whether the material-wave Rusanov predictor is selected */
  public boolean isMaterialWaveRusanovEnabled() {
    return equations.isMaterialWaveRusanovEnabled();
  }

  /** @return true when the optional Rusanov internal-face operator is selected */
  public boolean isRusanovInternalFluxEnabled() {
    return equations.isRusanovInternalFluxEnabled();
  }

  /**
   * Select conservative two-donor AUSM transport across internal-face flow reversal.
   *
   * @param enabled true to retain both split-Mach donor contributions
   */
  public void setSignedDonorTransportEnabled(boolean enabled) {
    equations.setSignedDonorTransportEnabled(enabled);
  }

  /** @return whether both signed AUSM donor contributions are retained */
  public boolean isSignedDonorTransportEnabled() {
    return equations.isSignedDonorTransportEnabled();
  }

  /**
   * Enable or disable the holdup-gradient momentum term and its interfacial pressure correction.
   *
   * <p>
   * The term cancels the spurious force left by carrying {@code alpha * p} in the momentum flux and keeps the two-fluid
   * system hyperbolic. Disabling it reproduces the historical, ill-posed behaviour and is intended only for regression
   * comparisons.
   * </p>
   *
   * @param enable true to apply the term
   */
  public void setEnableInterfacialPressure(boolean enable) {
    if (equations != null) {
      equations.setEnableInterfacialPressure(enable);
    }
  }

  /**
   * Couple circular-stratified cross-sectional hydrostatic pressure moments to transient momentum and energy.
   *
   * <p>
   * The option treats the solved thermodynamic pressure as the gas-liquid interface pressure, adds the signed
   * cross-sectional pressure traction to every finite-volume face, and transports the matching pressure work with the
   * same phase donor as mass. It supports gas with one liquid phase, including exact all-gas and all-liquid endpoints.
   * Simultaneous positive oil and water fail explicitly because the qualified geometry has only one liquid interface.
   * The option is off by default and does not alter the historical operator when disabled.
   * </p>
   *
   * @param enabled true to couple signed stratified pressure moments
   */
  public void setStratifiedHydrostaticPressureMomentsEnabled(boolean enabled) {
    equations.setStratifiedHydrostaticPressureMomentsEnabled(enabled);
  }

  /** @return whether signed circular-stratified pressure moments are coupled to the transient operator */
  public boolean isStratifiedHydrostaticPressureMomentsEnabled() {
    return equations.isStratifiedHydrostaticPressureMomentsEnabled();
  }

  /**
   * Get the signed stratified hydrostatic pressure force retained at each numerical face.
   *
   * <p>
   * Rows are inlet, internal faces in order, then outlet; columns are gas, oil, and water. An empty matrix means that
   * the option was disabled for the most recent operator evaluation.
   * </p>
   *
   * @return defensive face-by-phase pressure-force matrix in N
   */
  public double[][] getLastStratifiedHydrostaticPressureForces() {
    return equations.getLastStratifiedHydrostaticPressureForces();
  }

  /**
   * Allow signed phase flow through the zero-gradient outlet boundary.
   *
   * <p>
   * A reversed phase then uses the extrapolated interior phase state instead of being clamped at zero. Enable only for
   * a pressure boundary that physically permits fallback and use a well-posed pressure-momentum formulation.
   *
   * @param allow true to carry signed phase mass and energy through the outlet
   */
  public void setAllowOutletPhaseBackflow(boolean allow) {
    if (allow && componentTransportEnabled && outletBoundaryFluid == null) {
      throw new IllegalStateException(componentOutletBackflowUnsupportedMessage());
    }
    equations.setAllowOutletPhaseBackflow(allow);
  }

  private static String componentOutletBackflowUnsupportedMessage() {
    return "Named-component transport requires setOutletBoundaryFluid(...) before signed outlet backflow: "
        + "reverse outlet inflow must have an external composition and enthalpy owner";
  }

  /** @return true when signed outlet phase flow is enabled */
  public boolean isOutletPhaseBackflowAllowed() {
    return equations.isOutletPhaseBackflowAllowed();
  }

  /**
   * Enable the coupled compressible pressure-momentum transient correction.
   *
   * <p>
   * The option solves the cell-volume pressure equation and corrects phase mass fluxes and phase momenta with the same
   * face pressure gradients. It replaces the post-step steady friction/gravity pressure reconstruction. The option
   * remains off by default while the long-horizon liquid-rich and severe-slugging validation suite is being qualified.
   *
   * <p>
   * All coupled integration methods use centered face pressure for the explicit predictor. The coupled solve supplies
   * the acoustic pressure response; a separate gas-velocity-dependent AUSM pressure traction must not be added to the
   * phase momenta. Mass and energy advection retain their AUSM fluxes. Disabling this option restores the original
   * pressure split.
   *
   * <p>
   * Use together with {@link #setEnableInterfacialPressure(boolean)} so the transient momentum equations use the
   * physically correct pressure force and the Bestion hyperbolicity closure.
   *
   * @param enabled true to use the coupled correction
   */
  public synchronized void setEnableCoupledPressureMomentum(boolean enabled) {
    coupledPressureMomentumExplicit = true;
    applyCoupledPressureMomentum(enabled);
  }

  /**
   * Set the coupled option without marking it as a user choice.
   *
   * @param enabled true to use the coupled correction
   */
  private void applyCoupledPressureMomentum(boolean enabled) {
    coupledPressureMomentumEnabled = enabled;
    if (timeIntegrator != null) {
      timeIntegrator.setCoupledPressureMomentumEnabled(enabled);
    }
  }

  /**
   * Use the coupled pressure-momentum solve on a liquid-full line unless the user chose the option.
   *
   * <p>
   * With the default post-step pressure reconstruction a liquid rate step rings with a period of hundreds of seconds,
   * because pressure is marched from the outlet instead of advanced with the liquid acoustic response. On a line with
   * no gas the coupled solve has no severe-slugging or void-wave qualification concern and settles the step within one
   * acoustic transit. Two-phase lines keep the default until that option is qualified for them.
   * </p>
   */
  private void selectCoupledPressureForLiquidFullLine() {
    if (coupledPressureMomentumExplicit || coupledPressureMomentumEnabled || sharedSlugForceBalanceEnabled) {
      return;
    }
    for (TwoFluidSection sec : sections) {
      if (sec.getGasHoldup() > 0.0) {
        return;
      }
    }
    if (!equations.isEnableInterfacialPressure()) {
      setEnableInterfacialPressure(true);
    }
    applyCoupledPressureMomentum(true);
  }

  /** @return true when the coupled pressure-momentum correction is selected */
  public boolean isCoupledPressureMomentumEnabled() {
    return coupledPressureMomentumEnabled;
  }

  /** @return convergence status of the most recent coupled correction */
  public boolean isCoupledPressureMomentumConverged() {
    return !coupledPressureMomentumEnabled || timeIntegrator.isCoupledPressureMomentumConverged();
  }

  /**
   * Set the nonlinear iteration budget for each coupled pressure-momentum correction.
   *
   * @param maximumIterations positive maximum iteration count
   */
  public void setCoupledPressureMomentumMaximumIterations(int maximumIterations) {
    timeIntegrator.setCoupledPressureMomentumMaximumIterations(maximumIterations);
  }

  /** @return nonlinear iteration budget for each coupled pressure-momentum correction */
  public int getCoupledPressureMomentumMaximumIterations() {
    return timeIntegrator.getCoupledPressureMomentumMaximumIterations();
  }

  /**
   * Set the convergence tolerance for the relative cell-volume residual.
   *
   * @param tolerance positive finite relative tolerance
   */
  public void setCoupledPressureMomentumRelativeVolumeTolerance(double tolerance) {
    timeIntegrator.setCoupledPressureMomentumRelativeVolumeTolerance(tolerance);
  }

  /** @return convergence tolerance for the relative cell-volume residual */
  public double getCoupledPressureMomentumRelativeVolumeTolerance() {
    return timeIntegrator.getCoupledPressureMomentumRelativeVolumeTolerance();
  }

  /**
   * Set the positive absolute numerical pressure bound used by the coupled transient correction.
   *
   * @param pressurePa positive finite pressure in Pa; the default is 1 Pa
   */
  public void setCoupledPressureMomentumMinimumPressure(double pressurePa) {
    timeIntegrator.setCoupledPressureMomentumMinimumPressure(pressurePa);
  }

  /** @return absolute numerical pressure bound in Pa */
  public double getCoupledPressureMomentumMinimumPressure() {
    return timeIntegrator.getCoupledPressureMomentumMinimumPressure();
  }

  /**
   * Choose the gas density response for the coupled transient pressure correction.
   *
   * <p>
   * The default POLYTROPIC response matches local density and acoustic compressibility, remains positive during finite
   * pressure changes and carries its updated sound speed into the next step. It is a frozen-composition barotropic
   * approximation; phase change and general real-fluid behavior still require thermodynamic updates. AFFINE retains the
   * original local linear density response for controlled comparisons.
   * </p>
   *
   * @param model gas pressure-density response
   */
  public void setCoupledPressureMomentumGasDensityModel(GasDensityModel model) {
    timeIntegrator.setCoupledPressureMomentumGasDensityModel(model);
  }

  /** @return the gas pressure-density response used by the coupled correction */
  public GasDensityModel getCoupledPressureMomentumGasDensityModel() {
    return timeIntegrator.getCoupledPressureMomentumGasDensityModel();
  }

  /**
   * Enable the implicit face-pressure correction that removes alternating cell-pressure modes.
   *
   * @param enabled true to enable momentum interpolation; enabled by default in the coupled pipe solver
   */
  public void setCoupledPressureMomentumCheckerboardCorrectionEnabled(boolean enabled) {
    timeIntegrator.setCoupledPressureMomentumCheckerboardCorrectionEnabled(enabled);
  }

  /** @return whether the coupled solver uses momentum interpolation at faces */
  public boolean isCoupledPressureMomentumCheckerboardCorrectionEnabled() {
    return timeIntegrator.isCoupledPressureMomentumCheckerboardCorrectionEnabled();
  }

  /**
   * Check whether any coupled correction failed since the latest steady initialization.
   *
   * @return true after at least one rejected, non-converged coupled correction
   */
  public boolean isTransientCoupledPressureMomentumFailureDetected() {
    return transientCoupledPressureMomentumFailureDetected;
  }

  /** Forget the interval pressure envelope; a new steady state has no transient history. */
  private void clearIntervalPressureEnvelope() {
    lastIntervalPeakPressurePa = null;
    lastIntervalPeakPressureTimeS = null;
    lastIntervalPeakInletFacePressurePa = Double.NaN;
    lastIntervalPeakInletFacePressureTimeS = Double.NaN;
    lastIntervalPeakSubstepResolved = false;
  }

  /**
   * Start the interval envelope from the state at the beginning of a transient call.
   *
   * @param substepResolved true when every accepted internal substep will be observed
   */
  private void beginIntervalPressureEnvelope(boolean substepResolved) {
    clearIntervalPressureEnvelope();
    if (sections == null || sections.length == 0) {
      return;
    }
    lastIntervalPeakPressurePa = new double[sections.length];
    lastIntervalPeakPressureTimeS = new double[sections.length];
    for (int i = 0; i < sections.length; i++) {
      lastIntervalPeakPressurePa[i] = sections[i].getPressure();
      lastIntervalPeakPressureTimeS[i] = simulationTime;
    }
    lastIntervalPeakInletFacePressurePa = equations.getInletFacePressure(sections);
    lastIntervalPeakInletFacePressureTimeS = simulationTime;
    lastIntervalPeakSubstepResolved = substepResolved;
  }

  /**
   * Include the current accepted state in the interval envelope.
   *
   * @param stateTime simulation time of the accepted state (s)
   */
  private void observeIntervalPressureEnvelope(double stateTime) {
    if (lastIntervalPeakPressurePa == null || sections == null
        || sections.length != lastIntervalPeakPressurePa.length) {
      return;
    }
    for (int i = 0; i < sections.length; i++) {
      double pressure = sections[i].getPressure();
      if (pressure > lastIntervalPeakPressurePa[i]) {
        lastIntervalPeakPressurePa[i] = pressure;
        lastIntervalPeakPressureTimeS[i] = stateTime;
      }
    }
    double face = equations.getInletFacePressure(sections);
    if (face > lastIntervalPeakInletFacePressurePa) {
      lastIntervalPeakInletFacePressurePa = face;
      lastIntervalPeakInletFacePressureTimeS = stateTime;
    }
  }

  /**
   * Get the highest cell-centre pressure reached in each cell during the latest transient call.
   *
   * <p>
   * The envelope starts from the state at the beginning of the call and includes every accepted internal substep of the
   * legacy and transactional routes; rejected attempts are excluded. A short local pressure excursion can occur and
   * decay between two outer calls. Sampling {@link #getPressureProfile()} after each call then records or misses the
   * excursion depending on the outer step, which makes a peak screening depend on the reporting interval rather than on
   * the solution. Use this envelope for pressure-protection and rating checks. The experimental unsplit route reports
   * only its start and end states; see {@link #isLastIntervalPressureEnvelopeSubstepResolved()}.
   * </p>
   *
   * @param unit pressure unit, for example "bara" or "Pa"
   * @return one value per cell, or an empty array before the first transient call after initialization
   */
  public double[] getLastIntervalPeakPressureProfile(String unit) {
    if (lastIntervalPeakPressurePa == null) {
      return new double[0];
    }
    double[] result = new double[lastIntervalPeakPressurePa.length];
    for (int i = 0; i < result.length; i++) {
      result[i] = new PressureUnit(lastIntervalPeakPressurePa[i], "Pa").getValue(unit);
    }
    return result;
  }

  /**
   * Get the simulation time at which each entry of {@link #getLastIntervalPeakPressureProfile(String)} occurred.
   *
   * @return accepted-state times in seconds, or an empty array before the first transient call
   */
  public double[] getLastIntervalPeakPressureTimeProfile() {
    return lastIntervalPeakPressureTimeS == null ? new double[0] : lastIntervalPeakPressureTimeS.clone();
  }

  /**
   * Get the highest inlet-face mechanical pressure reached during the latest transient call.
   *
   * @param unit pressure unit
   * @return pressure in the requested unit, or NaN before the first transient call
   */
  public double getLastIntervalPeakInletFacePressure(String unit) {
    return Double.isNaN(lastIntervalPeakInletFacePressurePa) ? Double.NaN
        : new PressureUnit(lastIntervalPeakInletFacePressurePa, "Pa").getValue(unit);
  }

  /**
   * Get the simulation time of {@link #getLastIntervalPeakInletFacePressure(String)}.
   *
   * @return time in seconds, or NaN before the first transient call
   */
  public double getLastIntervalPeakInletFacePressureTime() {
    return lastIntervalPeakInletFacePressureTimeS;
  }

  /**
   * Check whether the latest interval envelope includes every accepted internal substep.
   *
   * @return false before a transient call and for the experimental unsplit route, which exposes endpoints only
   */
  public boolean isLastIntervalPressureEnvelopeSubstepResolved() {
    return lastIntervalPeakSubstepResolved;
  }

  /** @return count of bounded Newton iterations, including rejected attempts, since the last run() */
  public long getTransientPressureLimitCount() {
    return transientPressureLimitCount;
  }

  /**
   * Get the number of adaptive substeps rejected because a resolved phase velocity reached its recovery bound.
   *
   * <p>
   * Section primitive recovery bounds gas velocity to 100 m/s and oil and water velocity to 50 m/s. A phase holding at
   * least 5 % of a cell's mass that reaches its bound marks an unstable substep. With adaptive time stepping the
   * substep is retried with a smaller step; a nonzero count with a completed run means the retry succeeded. Fixed-step
   * runs do not apply the check.
   * </p>
   *
   * @return rejected substeps since the last {@code run()}
   */
  public synchronized long getTransientVelocityLimiterRejectionCount() {
    return transientVelocityLimiterRejections;
  }

  /** @return first limited attempted-substep start time in seconds, or NaN if no limit occurred */
  public double getFirstTransientPressureLimitTime() {
    return firstTransientPressureLimitTime;
  }

  /** @return smallest Newton damping recorded by a pressure limit, or one when none occurred */
  public double getMinimumTransientPressureDamping() {
    return minimumTransientPressureDamping;
  }

  /**
   * Enable experimental subcell friction integration for conservative slug/film transport. This option requires
   * conservative Lagrangian tracking and a shared slug force closure. The existing default and steady initialization
   * are unchanged; severe-slug qualification remains open.
   *
   * @param enabled true to integrate reconstructed body/film forces
   */
  public void setConservativeSlugForceIntegrationEnabled(boolean enabled) {
    if (enabled && (slugTrackingMode != SlugTrackingMode.CONSERVATIVE_LAGRANGIAN || !sharedSlugForceBalanceEnabled
        || equations.isStiffBubbleDragEnabled())) {
      throw new IllegalStateException(
          "Subcell forces require CONSERVATIVE_LAGRANGIAN tracking, shared slug forces and disabled stiff bubble drag");
    }
    equations.setConservativeSlugForceIntegrationEnabled(enabled);
  }

  /**
   * Enable sampling of the latest evaluated mechanical source forces. No state is modified by sampling.
   *
   * @param enabled true to retain gas/liquid wall, interface and gravity forces
   */
  public void setMomentumForceDiagnosticsEnabled(boolean enabled) {
    equations.setMomentumForceDiagnosticsEnabled(enabled);
  }

  /**
   * Snapshot of the latest RHS evaluation, which may precede the accepted pressure correction. Pressure and advection
   * are flux terms and are not included here.
   *
   * @return rows by cell, columns gas wall, liquid wall, gas interface, liquid interface, gas gravity, liquid gravity,
   * all signed N/m; empty when sampling is disabled
   */
  public double[][] getLastMomentumSourceForcesPerLength() {
    return equations.getLastMomentumSourceForcesPerLength();
  }

  /**
   * Check whether any coupled correction reached its pressure-correction limiter.
   *
   * @return true when pressure correction was limited since the latest steady initialization
   */
  public boolean isTransientCoupledPressureMomentumCorrectionLimited() {
    return transientCoupledPressureMomentumCorrectionLimited;
  }

  /**
   * Get the number of rejected coupled nonlinear substeps since steady initialization.
   *
   * @return rejected coupled substep count
   */
  public int getTransientCoupledPressureMomentumRejectedSubsteps() {
    return transientCoupledPressureMomentumRejectedSubsteps;
  }

  /**
   * Get exact diagnostics for rejected coupled nonlinear substeps since steady initialization.
   *
   * @return semicolon-separated rejection diagnostics, or an empty string when none were rejected
   */
  public String getTransientCoupledPressureMomentumFailureDiagnostic() {
    return transientCoupledPressureMomentumFailureDiagnostic;
  }

  /**
   * Check whether the latest coupled correction reached its pressure-correction limiter.
   *
   * @return true when the latest coupled correction was limited
   */
  public boolean isCoupledPressureMomentumPressureCorrectionLimited() {
    return coupledPressureMomentumEnabled && timeIntegrator.isCoupledPressureMomentumPressureCorrectionLimited();
  }

  /**
   * Connect a phase-resolved compressible volume to the inlet pressure boundary.
   *
   * <p>
   * The pipe withdraws the phase masses measured by its accepted finite-volume inlet flux. The volume updates pressure
   * from its fixed-volume compressibility closure after every accepted internal substep. Connecting a volume selects
   * {@link BoundaryCondition#CONSTANT_PRESSURE} at the inlet; removing it does not otherwise change the selected
   * boundary condition.
   * </p>
   *
   * @param volume upstream volume, or {@code null} to disconnect it
   */
  public void setUpstreamCompressibleVolume(UpstreamCompressibleVolume volume) {
    upstreamCompressibleVolume = volume;
    synchronizeUpstreamCompressibleVolumePressure();
  }

  /** @return connected upstream compressible volume, or {@code null} when disconnected */
  public UpstreamCompressibleVolume getUpstreamCompressibleVolume() {
    return upstreamCompressibleVolume;
  }

  /**
   * Initialize and connect an upstream volume from the current inlet-section phase state.
   *
   * <p>
   * Call {@link #run()} first so phase holdups, densities, and sound speeds are initialized. The new volume begins in
   * pressure and volume equilibrium with the first pipe section.
   * </p>
   *
   * @param volumeM3 fixed upstream volume in m3
   * @return the initialized and connected volume
   */
  public UpstreamCompressibleVolume initializeUpstreamCompressibleVolume(double volumeM3) {
    if (sections == null || sections.length == 0) {
      throw new IllegalStateException("Run the pipe before initializing an upstream compressible volume");
    }
    TwoFluidSection inlet = sections[0];
    double gasHoldup = Math.max(inlet.getGasHoldup(), 0.0);
    double oilHoldup = Math.max(inlet.getOilHoldup(), 0.0);
    double waterHoldup = Math.max(inlet.getWaterHoldup(), 0.0);
    double holdupSum = gasHoldup + oilHoldup + waterHoldup;
    if (!(holdupSum > 0.0)) {
      throw new IllegalStateException("Inlet section has no initialized phase volume");
    }
    gasHoldup /= holdupSum;
    oilHoldup /= holdupSum;
    waterHoldup /= holdupSum;

    double gasDensity = Math.max(inlet.getGasDensity(), CLOSURE_DENOMINATOR_EPSILON);
    double oilDensity = Math.max(inlet.getOilDensity(), CLOSURE_DENOMINATOR_EPSILON);
    double waterDensity = Math.max(inlet.getWaterDensity(), CLOSURE_DENOMINATOR_EPSILON);
    double[] phaseMassKg = {gasHoldup * volumeM3 * gasDensity, oilHoldup * volumeM3 * oilDensity,
        waterHoldup * volumeM3 * waterDensity};
    double[] phaseDensityKgM3 = {gasDensity, oilDensity, waterDensity};
    double gasSoundSpeed = Math.max(inlet.getGasSoundSpeed(), CLOSURE_DENOMINATOR_EPSILON);
    double[] phaseSoundSpeedMS = {gasSoundSpeed, Math.max(inlet.getOilSoundSpeed(), CLOSURE_DENOMINATOR_EPSILON),
        Math.max(inlet.getWaterSoundSpeed(), CLOSURE_DENOMINATOR_EPSILON)};

    UpstreamCompressibleVolume volume = new UpstreamCompressibleVolume(volumeM3, inlet.getPressure(), phaseMassKg,
        phaseDensityKgM3, phaseSoundSpeedMS);
    setUpstreamCompressibleVolume(volume);
    return volume;
  }

  /** @return maximum relative cell-volume residual of the most recent correction */
  public double getCoupledPressureMomentumVolumeResidual() {
    return timeIntegrator.getCoupledPressureMomentumVolumeResidual();
  }

  /** @return nonlinear iterations used by the most recent correction */
  public int getCoupledPressureMomentumIterations() {
    return timeIntegrator.getCoupledPressureMomentumIterations();
  }

  /**
   * Select how the interfacial-pressure stabilizer is advanced in time.
   *
   * <p>
   * The stabilizer carries the void wave, so treating it explicitly inside the spatial right-hand side requires a CFL
   * number near 0.05 and makes the term impractical. The implicit treatment solves the linearized drift-flux subsystem
   * after the transport step, which removes that restriction while leaving every phase mass and the cell total momentum
   * unchanged. Disable only to reproduce the explicit behaviour for verification.
   * </p>
   *
   * @param implicitCoupling true to advance the stabilizer implicitly
   */
  public void setImplicitInterfacialPressureCoupling(boolean implicitCoupling) {
    this.implicitInterfacialPressureCoupling = implicitCoupling;
  }

  /**
   * Whether the interfacial-pressure stabilizer is advanced implicitly.
   *
   * @return true when the implicit drift-flux treatment is selected
   */
  public boolean isImplicitInterfacialPressureCoupling() {
    return implicitInterfacialPressureCoupling;
  }

  /** @return true when the interfacial pressure momentum term is applied */
  public boolean isInterfacialPressureEnabled() {
    return equations != null && equations.isEnableInterfacialPressure();
  }

  /**
   * Set the interfacial pressure coefficient delta used by the Bestion closure.
   *
   * @param coefficient non-negative coefficient; values below one leave the system ill-posed
   */
  public void setInterfacialPressureCoefficient(double coefficient) {
    if (equations != null) {
      equations.setInterfacialPressureCoefficient(coefficient);
    }
  }

  /** @return interfacial pressure coefficient delta */
  public double getInterfacialPressureCoefficient() {
    return equations != null ? equations.getInterfacialPressureCoefficient() : 0.0;
  }

  /**
   * Select how a property update sets gas and oil density when the transient moves no mass between the phases.
   *
   * <p>
   * With {@code true} (default) each density follows the phase's own isothermal compressibility and thermal expansivity
   * from one update to the next, and the step is scaled to the sound speed the coupled pressure solve uses. With
   * {@code false} every update resets the densities to those of the equilibrium flash of the feed at the cell pressure.
   * The equilibrium oil density falls as pressure rises, which gives a liquid-rich cell a negative compressibility, and
   * for a volatile-oil feed above about 180 bara the equilibrium gas density rises more than twice as fast as the solve
   * assumes, which makes the pressure of a packed line alternate between updates. The option acts only with
   * {@link #setEnableCoupledPressureMomentum(boolean)} and without mass transfer, component transport or
   * non-equilibrium film transfer; those routes keep the equilibrium densities.
   * </p>
   *
   * @param enabled true to advance gas and oil density at frozen composition, false to reset them to the equilibrium
   * values
   */
  public void setFrozenCompositionDensityUpdate(boolean enabled) {
    this.frozenCompositionDensityUpdate = enabled;
  }

  /**
   * Tells whether the frozen-composition density update is selected.
   *
   * @return true when selected
   */
  public boolean isFrozenCompositionDensityUpdate() {
    return frozenCompositionDensityUpdate;
  }

  /**
   * Set thermodynamic update interval.
   *
   * @param interval Update every N time steps
   */
  public void setThermodynamicUpdateInterval(int interval) {
    this.thermodynamicUpdateInterval = Math.max(1, interval);
  }

  /**
   * Set the under-relaxation factor for steady-state pressure and holdup updates.
   *
   * @param factor Relaxation factor in range (0, 1]. Lower is more stable but slower.
   */
  public void setSteadyStateUnderRelaxation(double factor) {
    this.ssUnderRelaxation = Math.max(0.05, Math.min(1.0, factor));
  }

  /**
   * Set the flash calculation interval during steady-state iterations.
   *
   * <p>
   * A TP-flash is performed for every section only every N iterations. Default is 5.
   * </p>
   *
   * @param interval Flash every N iterations (1 = every iteration)
   */
  public void setSteadyStateFlashInterval(int interval) {
    this.ssFlashInterval = Math.max(1, interval);
  }

  /**
   * Set the maximum wall-clock time for the steady-state solver.
   *
   * @param seconds Maximum time in seconds (default 30)
   */
  public void setSteadyStateMaxWallClockTime(double seconds) {
    this.ssMaxWallClockTime = Math.max(1.0, seconds);
  }

  /**
   * Check whether the last steady-state initialization was stopped by the wall-clock guard.
   *
   * <p>
   * A truncated steady-state solve produces a machine-speed-dependent initial condition, so reproducible or
   * cross-platform studies should either assert that this is {@code false} or raise the limit with
   * {@link #setSteadyStateMaxWallClockTime(double)}.
   * </p>
   *
   * @return true when the wall-clock guard stopped the refinement loop before convergence
   */
  public boolean isSteadyStateWallClockLimited() {
    return ssWallClockLimited;
  }

  /**
   * Select the reduced shared slug force balance before a new steady solve.
   *
   * <p>
   * This opt-in model assigns slug wall resistance to the wetting liquid and solves holdup from the same phase forces
   * used by the transient equations. Minimum-slip and terrain holdup overrides do not apply to sections containing a
   * slug contribution. This is not a resolved slug-unit model or experimental severe-slugging qualification. Transients
   * require both {@link #setEnableInterfacialPressure(boolean)} and {@link #setEnableCoupledPressureMomentum(boolean)}
   * to be enabled explicitly.
   * </p>
   *
   * @param enabled true to select the shared mechanical closure; default false
   */
  public void setSharedSlugForceBalanceEnabled(boolean enabled) {
    sharedSlugForceBalanceEnabled = enabled;
    if (sharedSlugForceBalance == null) {
      sharedSlugForceBalance = new SlugForceBalance();
    }
    equations.setSharedSlugForceBalanceEnabled(enabled);
  }

  /**
   * Return whether the shared mechanical slug closure is selected.
   *
   * @return true when enabled
   */
  public boolean isSharedSlugForceBalanceEnabled() {
    return sharedSlugForceBalanceEnabled;
  }

  /**
   * Select the steady slug-unit closure for the slug share of a section.
   *
   * <p>
   * With the closure on, the slug share of holdup and friction comes from {@link SlugUnitModel}: mixture friction over
   * the slug body only and per-phase friction over the film zone. The slug-front mixing loss is counted with an
   * OLGA-calibrated weight that is zero on slopes beyond about 2 degrees; {@link #setSlugFrontMixingLossIncluded} and
   * {@link #setSlugFrontMixingLossWeight(double)} override it. Where the unit balance admits no slugs the share is
   * treated as stratified. The minimum-slip floor does not apply to the slug-unit holdup, which carries its own slip.
   * With the closure off, the legacy slug correlation and mixture friction over the whole section are used.
   * </p>
   *
   * @param enabled true to use the slug-unit closure; default true
   */
  public void setSlugUnitClosureEnabled(boolean enabled) {
    slugUnitClosureEnabled = enabled;
    if (slugUnitModel == null) {
      slugUnitModel = new SlugUnitModel();
    }
  }

  /**
   * Choose whether the slug-front mixing loss is counted in the steady slug-unit friction.
   *
   * <p>
   * See {@link SlugUnitModel#setFrontMixingLossIncluded(boolean)}. Counting the whole term on every slope brought a
   * horizontal gas-oil slug line from 29 to 20 per cent below OLGA but moved an undulating one from 5 to 53 per cent
   * above, so without this call an OLGA-calibrated weight is used that is zero on slopes steeper than about 2 degrees.
   * </p>
   *
   * @param included true to count the whole front-mixing loss; false for the wall-shear-only unit gradient
   */
  public void setSlugFrontMixingLossIncluded(boolean included) {
    if (slugUnitModel == null) {
      slugUnitModel = new SlugUnitModel();
    }
    slugUnitModel.setFrontMixingLossIncluded(included);
  }

  /** @return true when the whole slug-front mixing loss is counted in the steady slug-unit friction */
  public boolean isSlugFrontMixingLossIncluded() {
    return slugUnitModel != null && slugUnitModel.isFrontMixingLossIncluded();
  }

  /**
   * Set the share of the slug-front mixing loss counted in the steady slug-unit friction.
   *
   * @param weight share between zero and one; NaN restores the OLGA-calibrated automatic weight
   * @throws IllegalArgumentException if the weight is outside zero to one and not NaN
   */
  public void setSlugFrontMixingLossWeight(double weight) {
    if (slugUnitModel == null) {
      slugUnitModel = new SlugUnitModel();
    }
    slugUnitModel.setFrontMixingLossWeight(weight);
  }

  /**
   * Choose whether the slug unit reduces its gas-liquid slip towards no-slip at high mixture Froude number.
   *
   * <p>
   * See {@link SlugUnitModel#setHighFroudeSlipReductionEnabled(boolean)}. On by default; it removed a 20 to 40 per cent
   * holdup over-prediction against OLGA 2025.1 on horizontal gas-oil and gas-oil-water lines above Froude number 3.
   * </p>
   *
   * @param enabled true (default) to apply the reduction; false for the plain Bendiksen coefficients
   */
  public void setSlugHighFroudeSlipReductionEnabled(boolean enabled) {
    if (slugUnitModel == null) {
      slugUnitModel = new SlugUnitModel();
    }
    slugUnitModel.setHighFroudeSlipReductionEnabled(enabled);
  }

  /** @return true when the slug unit applies the high-Froude slip reduction */
  public boolean isSlugHighFroudeSlipReductionEnabled() {
    return slugUnitModel == null || slugUnitModel.isHighFroudeSlipReductionEnabled();
  }

  /**
   * Return whether the steady slug-unit closure is selected.
   *
   * @return true when enabled
   */
  public boolean isSlugUnitClosureEnabled() {
    return slugUnitClosureEnabled;
  }

  /**
   * Calibrate the legacy transient momentum residual at the converged steady state.
   *
   * <p>
   * The steady solver and the transient momentum equations use different mechanical closures. Without this correction a
   * liquid-loaded line drifts away from its own steady state at constant boundaries (measured: half the inventory lost
   * in an hour on a 5 km gas-oil slug line; a 7 per cent outlet-flow deficit on a gas-condensate line). The correction
   * is calibrated once, at the first transient step after {@link #run(UUID)} that still carries the steady boundary
   * conditions, and scales with the square of the inlet mass flow relative to calibration, as a friction force does. It
   * is also applied to converged coupled split states with prescribed inlet flow and outlet-face pressure, without
   * phase-transfer or energy sources. Other coupled solver routes retain their own initialization.
   * </p>
   *
   * <p>
   * This balances the initial momentum rates only, not phase-mass or thermal transport. It does not establish a fixed
   * point of the complete transient operator or validate a calibrated holdup for changing operating conditions.
   * </p>
   *
   * @param enabled true to calibrate (default), false for the uncorrected legacy operator
   */
  public void setSteadyConsistentTransient(boolean enabled) {
    this.steadyConsistentTransient = enabled;
    if (!enabled) {
      steadyConsistencyCalibrated = false;
      if (equations != null) {
        equations.clearSteadyMomentumCorrection();
      }
    }
  }

  /** @return whether the steady-consistency transient correction is enabled */
  public boolean isSteadyConsistentTransient() {
    return steadyConsistentTransient;
  }

  /**
   * Whether the friction gradient uses per-phase wall shear where the phases are separated.
   *
   * @return true when the separated friction model is active
   */
  public boolean isSeparatedFrictionModel() {
    return useSeparatedFrictionModel;
  }

  /**
   * Selects the friction model used for the pressure gradient.
   *
   * <p>
   * The mixture form charges the whole perimeter with a hold-up weighted density. That is right for a dispersed flow,
   * but in a separated flow it applies a liquid-dominated density to a bore that is mostly gas and over-predicts the
   * pressure drop badly at high liquid hold-up. Disable only to reproduce the mixture-only behaviour.
   * </p>
   *
   * <p>
   * The separated form is the default because the mixture form left the two halves of the model solving different
   * equations: hold-up came from the per-phase momentum balance while the pressure march used a homogeneous correlation
   * over the whole perimeter. That inconsistency produced the error pattern the model used to show - agreement within a
   * few per cent on a lean gas line, where the mixture density degenerates to the gas density, and a pressure drop
   * nearly three times the reference on a liquid-rich three-phase line. It also inverts the sign of the terrain
   * response, because the mixture friction scales as {@code G^2 / rho_mix}, so a section that holds more liquid returns
   * a LOWER frictional gradient.
   * </p>
   *
   * @param enable true to use per-phase wall shear in stratified and annular flow
   */
  public void setSeparatedFrictionModel(boolean enable) {
    this.useSeparatedFrictionModel = enable;
  }

  /**
   * Whether the annular share of the wall friction is charged at the flowing mixture density.
   *
   * @return true when annular friction uses the flowing (no-slip) density
   */
  public boolean isAnnularFlowingDensityFriction() {
    return useFlowingDensityAnnularFriction;
  }

  /**
   * Selects the density that the annular share of the steady wall friction is charged at.
   *
   * <p>
   * In annular flow the liquid travels as a wall film and as droplets in the gas core. The hold-up weighted mixture
   * density charges every kilogram of liquid in the bore at the mixture velocity, although the film moves several times
   * slower. On a lean high-pressure line the two densities differ by a few per cent and the choice does not show. On a
   * low-pressure line that carries a large liquid mass fraction the hold-up weighted density is 1.3 to 2.5 times the
   * flowing density, and so was the friction gradient. The flowing density is the total mass flux divided by the total
   * volumetric flux. The gravity term keeps the hold-up weighted density, and the hold-up closure is unchanged.
   * </p>
   *
   * <p>
   * Measured 2026-11-25 against OLGA 2025.1.0 on the same fluid, geometry and boundary conditions (78 sections here,
   * 164 to 308 in OLGA), 13 bara at the outlet of a 15.5 km, 285.7 mm line with a 121 m riser carrying a rich gas with
   * 38 per cent liquid by mass at 18, 37 and 55 kg/s, and 80 bara at the outlet of a 30 km, 355 mm lean gas-condensate
   * line at 69.4 kg/s:
   * </p>
   *
   * <table>
   * <caption>Inlet pressure in bara for a fixed outlet pressure</caption>
   * <tr>
   * <th>Case</th>
   * <th>OLGA</th>
   * <th>Hold-up weighted</th>
   * <th>Flowing density</th>
   * </tr>
   * <tr>
   * <td>Rich gas, 18 kg/s</td>
   * <td>26.49</td>
   * <td>30.95</td>
   * <td>26.05</td>
   * </tr>
   * <tr>
   * <td>Rich gas, 37 kg/s</td>
   * <td>49.71</td>
   * <td>59.27</td>
   * <td>47.22</td>
   * </tr>
   * <tr>
   * <td>Rich gas, 55 kg/s</td>
   * <td>71.88</td>
   * <td>83.97</td>
   * <td>67.86</td>
   * </tr>
   * <tr>
   * <td>Lean gas-condensate</td>
   * <td>113.85</td>
   * <td>114.04</td>
   * <td>112.44</td>
   * </tr>
   * </table>
   *
   * <p>
   * In OLGA the local friction gradient is 1.03 to 1.10 times the flowing-density value in all four cases, so the
   * flowing-density form is 3 to 7 per cent low on pressure drop where the hold-up weighted form is 21 to 33 per cent
   * high on the rich line. On the lean line it moves the pressure drop from 0.6 per cent high to 4.2 per cent low. The
   * comparison is against another simulator, not against measurements, and the hold-up closure is unchanged. New pipes
   * and models serialized before this option use the hold-up weighted density by default.
   * </p>
   *
   * @param enable true to charge annular friction at the flowing density, false to restore the hold-up weighted mixture
   * density
   */
  public void setAnnularFlowingDensityFriction(boolean enable) {
    this.useFlowingDensityAnnularFriction = enable;
  }

  /**
   * Check whether the steady-state profile rests on the internal pressure floor.
   *
   * <p>
   * True means the line cannot deliver the specified rate at the specified inlet pressure, so one or more sections were
   * clamped at 1 bara. {@link #isSteadyStateConverged()} is false in that case, and the reported pressure profile is
   * the clamp rather than a solution. Reduce the rate, raise the inlet pressure, or increase the diameter.
   * </p>
   *
   * @return true when at least one section was clamped at the pressure floor
   */
  public boolean isSteadyStatePressureFloorLimited() {
    return ssPressureFloorLimited;
  }

  /**
   * Finds where a line that can not deliver the flow has no pressure left.
   *
   * @return distance from the inlet to the first section at the pressure floor in m, or NaN when
   * {@link #isSteadyStatePressureFloorLimited()} is false
   */
  public double getPressureFloorPosition() {
    if (!ssPressureFloorLimited || sections == null) {
      return Double.NaN;
    }
    double[] pressures = getPressureProfile();
    double[] positions = getPositionProfile();
    for (int i = 0; i < pressures.length; i++) {
      if (pressures[i] <= MIN_SECTION_PRESSURE_PA * (1.0 + 1.0e-9)) {
        return positions[i];
      }
    }
    return Double.NaN;
  }

  /**
   * Explains a line that can not deliver the flow.
   *
   * @return message with the flow and the position, or null when the line can deliver the flow
   */
  public String getPressureFloorMessage() {
    if (!ssPressureFloorLimited) {
      return null;
    }
    return String.format(java.util.Locale.ROOT,
        "%s can not deliver %.4g kg/hr from %.4g bara: no pressure is left after %.3g of %.3g km. Reduce the flow, raise "
            + "the inlet pressure or use a larger diameter",
        getName(), getInletStream().getFlowRate("kg/hr"), getInletStream().getPressure("bara"),
        getPressureFloorPosition() / 1000.0, getLength() / 1000.0);
  }

  /**
   * Whether a phase reversed at the outlet during the transient run.
   *
   * <p>
   * The transmissive outlet can only carry mass out, so a reversed phase velocity is clamped to zero. That clamp is
   * correct as a boundary condition and is also a one-way trap: the phase momentum equations of the classical two-fluid
   * system are ill-posed in liquid-rich flow and can develop sustained backflow, after which the outflow of that phase
   * pins at exactly zero while the inlet keeps feeding it and the inventory grows without bound. When this is true the
   * transient profile is not a solution and must be discarded, in the same way as
   * {@link #isSteadyStatePressureFloorLimited()} for the steady solve. The consistent phase-pressure operator removes
   * artificial contact forces, but does not guarantee a stable multiphase handoff.
   * {@link #setEnableInterfacialPressure(boolean)} adds Bestion stabilization; its effectiveness and time-step
   * requirements must be qualified for the simulated case.
   * </p>
   *
   * @return true when at least one phase reversed at the outlet since the last steady-state solve
   */
  public boolean isTransientOutletBackflowClamped() {
    return transientOutletBackflowClamped;
  }

  /**
   * Get the number of refinement iterations used by the last steady-state initialization.
   *
   * @return iteration count, zero when no steady-state solve has run
   */
  public int getSteadyStateIterationsUsed() {
    return ssIterationsUsed;
  }

  /**
   * Set the maximum number of steady-state refinement iterations.
   *
   * <p>
   * The refinement loop is an under-relaxed fixed-point sweep, so information travels roughly one section per
   * iteration. When this is not set, the limit defaults to {@code max(100, 20 * numberOfSections)}, which is adequate
   * for long transport lines. Set an explicit value to trade run time against convergence.
   * </p>
   *
   * @param maxIterations maximum refinement iterations; zero or negative restores the mesh-derived default
   */
  public void setSteadyStateMaxIterations(int maxIterations) {
    this.ssMaxIterations = maxIterations;
  }

  /**
   * Get the maximum number of steady-state refinement iterations.
   *
   * @return the user-specified limit, or zero when the mesh-derived default is in use
   */
  public int getSteadyStateMaxIterations() {
    return ssMaxIterations;
  }

  /**
   * Check whether the last steady-state solve met its convergence tolerance.
   *
   * <p>
   * When this returns {@code false} the reported pressure, holdup and temperature profiles are the last iterate rather
   * than a converged solution and must not be used for design.
   * </p>
   *
   * @return true when the last steady-state refinement loop converged
   */
  public boolean isSteadyStateConverged() {
    return ssConverged;
  }

  /**
   * Get residuals and the termination reason from the latest steady-state initialization.
   *
   * <p>
   * Unlike {@link #isSteadyStateConverged()}, this report identifies the variable that prevented convergence and
   * distinguishes iteration, wall-clock, and pressure-floor limits. The returned value is immutable.
   * </p>
   *
   * @return detailed steady-state convergence report, or a {@code NOT_RUN} report before the first solve
   */
  public SteadyStateConvergenceReport getSteadyStateConvergenceReport() {
    return steadyStateConvergenceReport;
  }

  // ============ Minimum Slip Methods ============

  /**
   * Set the optional absolute liquid-holdup floor.
   *
   * <p>
   * The value is used only when {@link #setEnforceMinimumSlip(boolean)} is enabled and
   * {@link #setUseAdaptiveMinimumOnly(boolean)} is disabled. Zero disables the absolute floor, including the annular
   * wetting-film floor. An exactly absent phase always remains at zero regardless of this setting.
   * </p>
   *
   * <p>
   * Typical values:
   * </p>
   * <ul>
   * <li>0.001 (0.1%) - Stored default for backward-compatible fixed-floor studies</li>
   * <li>0.005 (0.5%) - Example calibrated wetting-film assumption</li>
   * <li>0.01 (1%) - Conservative estimate for wet gas</li>
   * <li>0.02 (2%) - High liquid loading or wavy stratified flow</li>
   * </ul>
   *
   * @param minHoldup absolute minimum liquid holdup fraction (0-0.5), stored default 0.001
   */
  public void setMinimumLiquidHoldup(double minHoldup) {
    this.minimumLiquidHoldup = Math.max(0.0, Math.min(0.5, minHoldup));
  }

  /**
   * Get the configured absolute minimum liquid holdup.
   *
   * @return configured minimum liquid holdup fraction
   */
  public double getMinimumLiquidHoldup() {
    return minimumLiquidHoldup;
  }

  /**
   * Set the slip factor used for adaptive minimum holdup calculation.
   *
   * <p>
   * The bound is the minimum ratio of gas to liquid velocity; the hold-up it implies is {@code X / (1 + X)} with
   * {@code X = slipFactor * v_SL / v_SG}. At low liquid loading that reduces to {@code lambdaL * slipFactor}, the form
   * this setting used to be documented as.
   * </p>
   *
   * <p>
   * Example: For a lean gas with 0.5% liquid loading and slipFactor=2.0:
   * </p>
   * <ul>
   * <li>adaptiveMin = 0.005 * 2.0 = 1% holdup</li>
   * <li>This is more reasonable than a fixed 5% minimum</li>
   * </ul>
   *
   * @param slipFactor Minimum ratio of gas to liquid velocity (1.0-5.0), default 2.0
   */
  public void setMinimumSlipFactor(double slipFactor) {
    this.minimumSlipFactor = Math.max(1.0, Math.min(5.0, slipFactor));
  }

  /**
   * Get the slip factor used for adaptive minimum holdup calculation.
   *
   * @return Slip factor (multiplier for no-slip holdup)
   */
  public double getMinimumSlipFactor() {
    return minimumSlipFactor;
  }

  /**
   * Enable or disable the minimum-slip closure constraint.
   *
   * <p>
   * When enabled (default), a correlation-based lower bound is applied for a present liquid phase. The adaptive bound
   * tends continuously to zero with the no-slip liquid fraction and never activates an absent phase.
   * </p>
   *
   * <p>
   * When disabled, no minimum-slip bound is applied.
   * </p>
   *
   * @param enforce true to apply the selected minimum-slip mode, false to disable it
   */
  public void setEnforceMinimumSlip(boolean enforce) {
    this.enforceMinimumSlip = enforce;
  }

  /**
   * Check if the minimum-slip constraint is enabled.
   *
   * @return true if minimum slip is enforced
   */
  public boolean isEnforceMinimumSlip() {
    return enforceMinimumSlip;
  }

  /**
   * Set the calibration multiplier applied to the steady-state closure liquid holdup.
   *
   * <p>
   * The multiplier is applied after the closure set (and its minimum-slip bound) to every section that carries both gas
   * and liquid; the resulting holdup is kept inside (0, 1) and phase velocities are recovered from continuity. A value
   * below 1 lowers the liquid inventory and the hydrostatic head, for example to reproduce a measured tubing pressure
   * drop when the closure over-predicts holdup. A value of 1 (default) leaves the closure unchanged. The factor does
   * not act on single-phase sections and is not a physical closure: report it with the calibration it was fitted to.
   * </p>
   *
   * <p>
   * This is a steady-state calibration only. Transient holdups evolve from conserved phase inventories, not this
   * multiplier. A tuned steady profile therefore need not be a transient equilibrium; check unchanged-boundary
   * pressure, phase rates and inventory before using a disturbance response.
   * </p>
   *
   * @param multiplier positive holdup multiplier, 1.0 for no calibration
   * @throws IllegalArgumentException if the multiplier is not finite and positive
   */
  public void setLiquidHoldupMultiplier(double multiplier) {
    if (!Double.isFinite(multiplier) || multiplier <= 0.0) {
      throw new IllegalArgumentException("Liquid holdup multiplier must be finite and positive: " + multiplier);
    }
    this.liquidHoldupMultiplier = multiplier;
  }

  /**
   * Get the calibration multiplier applied to the steady-state closure liquid holdup.
   *
   * @return holdup multiplier, 1.0 when no calibration is applied
   */
  public double getLiquidHoldupMultiplier() {
    return liquidHoldupMultiplier;
  }

  /**
   * Set whether to use adaptive-only minimum holdup (no absolute floor).
   *
   * <p>
   * When true (default), the minimum holdup is calculated from flow correlations and the no-slip holdup without an
   * absolute state floor. The bound tends continuously to zero as liquid input vanishes.
   * </p>
   *
   * <p>
   * When false, {@link #minimumLiquidHoldup} is enforced in addition to the correlation-based minimum for a present
   * liquid phase. This opt-in physical assumption may overpredict trace-liquid inventory. Setting the configured
   * minimum to zero disables that absolute floor.
   * </p>
   *
   * @param useAdaptive true to use correlation-only minimum (recommended for lean gas), false to also enforce absolute
   * floor
   */
  public void setUseAdaptiveMinimumOnly(boolean useAdaptive) {
    this.useAdaptiveMinimumOnly = useAdaptive;
  }

  /**
   * Check if adaptive-only minimum holdup mode is enabled.
   *
   * @return true if using correlation-based minimum only (no absolute floor)
   */
  public boolean isUseAdaptiveMinimumOnly() {
    return useAdaptiveMinimumOnly;
  }

  // ============ Closure-set Configuration Methods ============

  /**
   * Set the NeqSim closure set for holdup and flow-regime calculations.
   *
   * <p>
   * The method and enum names are retained for API compatibility and do not imply numerical equivalence with a
   * commercial simulator. Available modes:
   * </p>
   * <ul>
   * <li>FULL - Flow-regime-specific momentum, film, and slug closures</li>
   * <li>SIMPLIFIED - Reduced empirical correlations</li>
   * <li>DRIFT_FLUX - Original NeqSim drift-flux model (for backward compatibility)</li>
   * </ul>
   *
   * @param modelType closure set to use
   */
  public void setOLGAModelType(OLGAModelType modelType) {
    this.olgaModelType = modelType;
    // Update related settings based on model type
    if (modelType == OLGAModelType.FULL) {
      this.enforceMinimumSlip = true;
      this.enableAnnularFilmModel = true;
      this.enableTerrainTracking = true;
      this.useOLGAFlowRegimeMap = true;
    } else if (modelType == OLGAModelType.SIMPLIFIED) {
      this.enforceMinimumSlip = true;
      this.enableAnnularFilmModel = false;
      this.enableTerrainTracking = true;
      this.useOLGAFlowRegimeMap = false;
    } else {
      // DRIFT_FLUX - original NeqSim behavior
      this.enforceMinimumSlip = false;
      this.enableAnnularFilmModel = false;
      this.enableTerrainTracking = false;
      this.useOLGAFlowRegimeMap = false;
    }
  }

  /**
   * Get the current NeqSim closure set.
   *
   * @return current closure-set enum value
   */
  public OLGAModelType getOLGAModelType() {
    return olgaModelType;
  }

  /**
   * Set minimum film thickness for annular flow model.
   *
   * <p>
   * This value becomes a physical holdup floor only in explicit fixed-floor mode. It is otherwise an annular-closure
   * parameter and does not activate an absent liquid phase.
   * </p>
   *
   * @param thickness minimum film thickness in meters (default 0.0001 m = 0.1 mm)
   */
  public void setMinimumFilmThickness(double thickness) {
    this.minimumFilmThickness = Math.max(0.0, thickness);
  }

  /**
   * Get minimum film thickness for annular flow model.
   *
   * @return minimum film thickness in meters
   */
  public double getMinimumFilmThickness() {
    return minimumFilmThickness;
  }

  /**
   * Enable or disable the literature-inspired annular film model.
   *
   * @param enable true to enable annular film model
   */
  public void setEnableAnnularFilmModel(boolean enable) {
    this.enableAnnularFilmModel = enable;
  }

  /**
   * Check if annular film model is enabled.
   *
   * @return true if annular film model is enabled
   */
  public boolean isEnableAnnularFilmModel() {
    return enableAnnularFilmModel;
  }

  /**
   * Select how the horizontal branch of the flow map decides annular flow.
   *
   * <p>
   * Delegates to the flow regime detector owned by this pipe. See
   * {@link FlowRegimeDetector#setUseEquilibriumLevelAnnularTransition(boolean)} for the two criteria and why the
   * equilibrium-level branch of Taitel and Dukler (1976) is the horizontal one.
   * </p>
   *
   * @param enable true to branch on the equilibrium liquid level, false to use the droplet-entrainment criterion
   */
  public void setUseEquilibriumLevelAnnularTransition(boolean enable) {
    flowRegimeDetector.setUseEquilibriumLevelAnnularTransition(enable);
  }

  /**
   * Which horizontal annular criterion this pipe is using.
   *
   * @return true when the equilibrium-level transition is active
   */
  public boolean isUseEquilibriumLevelAnnularTransition() {
    return flowRegimeDetector.isUseEquilibriumLevelAnnularTransition();
  }

  /**
   * Require the inclined annular branch to satisfy the opt-in liquid film-bridging criterion.
   *
   * @param enabled true to include the local liquid-inventory constraint; default false
   * @see FlowRegimeDetector#setUseInclinedFilmBridgingCriterion(boolean)
   */
  public synchronized void setUseInclinedFilmBridgingCriterion(boolean enabled) {
    flowRegimeDetector.setUseInclinedFilmBridgingCriterion(enabled);
    equations.getFlowRegimeDetector().setUseInclinedFilmBridgingCriterion(enabled);
  }

  /** @return whether the inclined film-bridging constraint is enabled */
  public synchronized boolean isUseInclinedFilmBridgingCriterion() {
    return flowRegimeDetector.isUseInclinedFilmBridgingCriterion();
  }

  /**
   * Blend the inclined annular and slug closures across their gas-lift and optional film transition bands.
   *
   * @param enabled true to enable the opt-in continuous closure weights; default false
   * @see FlowRegimeDetector#setBlendInclinedAnnularSlugTransitions(boolean)
   */
  public synchronized void setBlendInclinedAnnularSlugTransitions(boolean enabled) {
    flowRegimeDetector.setBlendInclinedAnnularSlugTransitions(enabled);
    equations.getFlowRegimeDetector().setBlendInclinedAnnularSlugTransitions(enabled);
  }

  /** @return whether the opt-in inclined annular-to-slug transition blend is enabled */
  public synchronized boolean isBlendInclinedAnnularSlugTransitions() {
    return flowRegimeDetector.isBlendInclinedAnnularSlugTransitions();
  }

  /**
   * Enable or disable full terrain tracking.
   *
   * <p>
   * Terrain tracking identifies low points and applies empirical liquid-accumulation modifiers in valleys. Establish
   * mesh and timestep convergence against suitable data for the quantity being reported.
   * </p>
   *
   * @param enable true to enable terrain tracking (default true)
   */
  public void setEnableTerrainTracking(boolean enable) {
    this.enableTerrainTracking = enable;
  }

  /**
   * Check if terrain tracking is enabled.
   *
   * @return true if terrain tracking is enabled
   */
  public boolean isEnableTerrainTracking() {
    return enableTerrainTracking;
  }

  /**
   * Set the critical holdup for terrain-induced slug initiation.
   *
   * @param criticalHoldup holdup fraction (0-1) at which terrain slug initiates (default 0.6)
   */
  public void setTerrainSlugCriticalHoldup(double criticalHoldup) {
    this.terrainSlugCriticalHoldup = Math.max(0.0, Math.min(1.0, criticalHoldup));
  }

  /**
   * Get the critical holdup for terrain-induced slug initiation.
   *
   * @return critical holdup fraction
   */
  public double getTerrainSlugCriticalHoldup() {
    return terrainSlugCriticalHoldup;
  }

  /**
   * Set the liquid fallback coefficient for uphill sections.
   *
   * <p>
   * Controls empirical liquid accumulation in uphill sections. Higher values mean more liquid falls back and
   * accumulates. The default 0.3 is a NeqSim setting and is not attributed to a commercial simulator.
   * </p>
   *
   * @param coefficient fallback coefficient (0-1), default 0.3
   */
  public void setLiquidFallbackCoefficient(double coefficient) {
    this.liquidFallbackCoefficient = Math.max(0.0, Math.min(1.0, coefficient));
  }

  /**
   * Get the liquid fallback coefficient.
   *
   * @return liquid fallback coefficient
   */
  public double getLiquidFallbackCoefficient() {
    return liquidFallbackCoefficient;
  }

  /**
   * Enable or disable empirical terrain-slug and riser-base liquid-fallback closures.
   *
   * @param enable true to enable the local closures
   */
  public void setEnableTerrainSlugClosures(boolean enable) {
    this.enableSevereSlugModel = enable;
  }

  /**
   * Check whether empirical terrain-slug and riser-base liquid-fallback closures are enabled.
   *
   * @return true if the local closures are enabled
   */
  public boolean isEnableTerrainSlugClosures() {
    return enableSevereSlugModel;
  }

  /**
   * Legacy alias for {@link #setEnableTerrainSlugClosures(boolean)}.
   *
   * @param enable true to enable the local closures
   * @deprecated This switch does not enable or disable the explicit severe-slugging system diagnostic.
   */
  @Deprecated
  public void setEnableSevereSlugModel(boolean enable) {
    setEnableTerrainSlugClosures(enable);
  }

  /**
   * Legacy alias for {@link #isEnableTerrainSlugClosures()}.
   *
   * @return true if the local closures are enabled
   * @deprecated This value does not report availability of the explicit severe-slugging system diagnostic.
   */
  @Deprecated
  public boolean isEnableSevereSlugModel() {
    return isEnableTerrainSlugClosures();
  }

  /**
   * Enable or disable the historical alternate flow-regime closure.
   *
   * <p>
   * The method name is retained for API compatibility. Enabling it selects a literature-inspired NeqSim closure, not a
   * proprietary commercial flow-regime map.
   * </p>
   *
   * @param enable true to use the historical alternate closure (default true)
   */
  public void setUseOLGAFlowRegimeMap(boolean enable) {
    this.useOLGAFlowRegimeMap = enable;
  }

  /**
   * Check if the historical alternate flow-regime closure is used.
   *
   * @return true if the historical alternate closure is enabled
   */
  public boolean isUseOLGAFlowRegimeMap() {
    return useOLGAFlowRegimeMap;
  }

  /**
   * Set flow regime transition hysteresis factor.
   *
   * <p>
   * Prevents rapid switching between flow regimes near transition boundaries. A value of 0.1 means 10% hysteresis band.
   * </p>
   *
   * @param hysteresis hysteresis factor (0-0.5), default 0.1
   */
  public void setFlowRegimeHysteresis(double hysteresis) {
    this.flowRegimeHysteresis = Math.max(0.0, Math.min(0.5, hysteresis));
  }

  /**
   * Get flow regime transition hysteresis factor.
   *
   * @return hysteresis factor
   */
  public double getFlowRegimeHysteresis() {
    return flowRegimeHysteresis;
  }

  // ============ New Heat Transfer API Methods ============

  /**
   * Set insulation type using predefined U-values.
   *
   * <p>
   * This is a convenience method that sets appropriate heat transfer coefficient based on insulation type.
   * Automatically enables heat transfer modeling.
   * </p>
   *
   * @param type Insulation type preset
   */
  public void setInsulationType(InsulationType type) {
    this.insulationType = type;
    setHeatTransferCoefficient(type.getUValue());
  }

  /**
   * Get the current insulation type.
   *
   * @return Current insulation type
   */
  public InsulationType getInsulationTypeEnum() {
    return insulationType;
  }

  /** {@inheritDoc} */
  @Override
  public String getInsulationType() {
    return insulationType != null ? insulationType.name() : "NONE";
  }

  /** {@inheritDoc} */
  @Override
  public void setInsulationType(String type) {
    try {
      this.insulationType = InsulationType.valueOf(type.toUpperCase().replace(" ", "_"));
      setHeatTransferCoefficient(this.insulationType.getUValue());
    } catch (IllegalArgumentException e) {
      // Try to match common names
      if (type.toLowerCase().contains("polyurethane") || type.toLowerCase().contains("pu")) {
        this.insulationType = InsulationType.PU_FOAM;
      } else if (type.toLowerCase().contains("pipe-in-pipe") || type.toLowerCase().contains("pip")) {
        this.insulationType = InsulationType.PIPE_IN_PIPE;
      } else if (type.toLowerCase().contains("vit") || type.toLowerCase().contains("vacuum")) {
        this.insulationType = InsulationType.VIT;
      } else if (type.toLowerCase().contains("buried")) {
        this.insulationType = InsulationType.BURIED_ONSHORE;
      } else if (type.toLowerCase().contains("multi")) {
        this.insulationType = InsulationType.MULTI_LAYER;
      } else {
        this.insulationType = InsulationType.NONE;
      }
      setHeatTransferCoefficient(this.insulationType.getUValue());
    }
  }

  /**
   * Set heat transfer coefficient profile along the pipe.
   *
   * <p>
   * Allows different U-values at different positions (e.g., buried vs exposed sections).
   * </p>
   *
   * @param profile Array of U-values [W/(m²·K)], one per section
   */
  public void setHeatTransferProfile(double[] profile) {
    this.heatTransferProfile = profile;
    if (profile != null && profile.length > 0) {
      this.enableHeatTransfer = true;
      this.includeEnergyEquation = true;
      // Set average value as default coefficient
      double avg = 0;
      for (double h : profile) {
        avg += h;
      }
      this.heatTransferCoefficient = avg / profile.length;
    }
  }

  /**
   * Get the heat transfer coefficient profile.
   *
   * @return Array of U-values or null if constant
   */
  public double[] getHeatTransferProfile() {
    return heatTransferProfile;
  }

  /**
   * Set surface temperature profile along the pipe in Kelvin.
   *
   * <p>
   * Values are absolute temperatures, not Celsius. For example, a seawater profile from 5 to 8 degrees Celsius must be
   * supplied as 278.15 to 281.15 K, or through {@link #setSurfaceTemperatureProfile(double[], String)} with unit
   * {@code "C"}. Values below 100 K are accepted for compatibility but produce a warning because Celsius values passed
   * here can cause extreme cooling.
   * </p>
   *
   * @param profile array of surface temperatures in K, one per section; null clears the profile
   * @throws IllegalArgumentException if a temperature is non-finite or not above absolute zero
   */
  public void setSurfaceTemperatureProfile(double[] profile) {
    setSurfaceTemperatureProfile(profile, "K");
    if (profile != null) {
      for (int i = 0; i < profile.length; i++) {
        if (profile[i] < 100.0) {
          logger.warn("Surface temperature profile entry {} is {} K. The single-argument setter uses absolute "
              + "Kelvin; use setSurfaceTemperatureProfile(profile, \"C\") for Celsius input.", i, profile[i]);
          break;
        }
      }
    }
  }

  /**
   * Set surface temperature profile along the pipe with explicit temperature units.
   *
   * <p>
   * The input is copied and converted to Kelvin for both steady and transient heat transfer. A shorter profile retains
   * the constant surface temperature for sections beyond the array, as in the Kelvin-only setter.
   * </p>
   *
   * @param profile array of surface temperatures, one per section; null clears the profile
   * @param unit temperature unit ("K" or "C")
   * @throws IllegalArgumentException if the unit is unsupported or a converted temperature is non-finite or not above
   * absolute zero
   */
  public void setSurfaceTemperatureProfile(double[] profile, String unit) {
    if (!"K".equals(unit) && !"C".equals(unit)) {
      throw new IllegalArgumentException("Unsupported temperature unit: " + unit + ". Use 'K' or 'C'.");
    }
    double[] kelvinProfile = profile == null ? null : profile.clone();
    if (kelvinProfile != null) {
      for (int i = 0; i < kelvinProfile.length; i++) {
        if ("C".equals(unit)) {
          kelvinProfile[i] += 273.15;
        }
        if (!Double.isFinite(kelvinProfile[i]) || kelvinProfile[i] <= 0.0) {
          throw new IllegalArgumentException("Surface temperature profile entry " + i
              + " must be finite and above absolute zero after conversion to Kelvin.");
        }
      }
    }
    this.surfaceTemperatureProfile = kelvinProfile;
    if (profile != null && profile.length > 0) {
      this.enableHeatTransfer = true;
      this.includeEnergyEquation = true;
    }
  }

  /**
   * Get the surface temperature profile.
   *
   * @return array of surface temperatures in Kelvin, or null if constant
   */
  public double[] getSurfaceTemperatureProfile() {
    return surfaceTemperatureProfile;
  }

  /**
   * Set pipe wall properties for transient thermal calculations.
   *
   * @param thickness Wall thickness [m]
   * @param density Wall material density [kg/m³]
   * @param heatCapacity Wall specific heat capacity [J/(kg·K)]
   */
  public void setWallProperties(double thickness, double density, double heatCapacity) {
    if (!Double.isFinite(thickness) || thickness <= 0.0 || !Double.isFinite(density) || density <= 0.0
        || !Double.isFinite(heatCapacity) || heatCapacity <= 0.0) {
      throw new IllegalArgumentException("Wall thickness, density and heat capacity must be finite and positive");
    }
    setWallThickness(thickness);
    this.wallDensity = density;
    this.wallHeatCapacity = heatCapacity;
  }

  /**
   * Configure the wall thermal inventory used after steady hydraulic initialization.
   *
   * <p>
   * The profile is copied, validated against the configured cell count and applied after {@link #run(UUID)}. It is
   * retained through accepted transient event intervals, copy/serialization and transactional rollback. With the
   * multilayer model, each cell value initializes every radial layer uniformly; the layers then evolve independently.
   * Passing {@code null} restores the default steady-conduction initialization on the next {@code run()}.
   * </p>
   *
   * @param profile one wall-node temperature per physical cell, or null for the default initialization
   * @param unit temperature unit, K or C
   */
  public synchronized void setInitialWallTemperatureProfile(double[] profile, String unit) {
    if (!"K".equals(unit) && !"C".equals(unit)) {
      throw new IllegalArgumentException("Unsupported wall-temperature unit: " + unit + ". Use K or C.");
    }
    if (profile == null) {
      initialWallTemperatureProfile = null;
      return;
    }
    if (profile.length != numberOfSections) {
      throw new IllegalArgumentException(
          "Initial wall-temperature profile must contain " + numberOfSections + " entries");
    }
    double[] kelvin = profile.clone();
    for (int cell = 0; cell < kelvin.length; cell++) {
      if ("C".equals(unit)) {
        kelvin[cell] += 273.15;
      }
      if (!Double.isFinite(kelvin[cell]) || kelvin[cell] <= 0.0) {
        throw new IllegalArgumentException(
            "Wall temperature at cell " + cell + " must be finite and above absolute zero");
      }
    }
    initialWallTemperatureProfile = kelvin;
  }

  /**
   * Get the configured wall state that will be applied after steady initialization.
   *
   * @return defensive profile in K, or null when the default initialization is selected
   */
  public synchronized double[] getInitialWallTemperatureProfile() {
    return initialWallTemperatureProfile == null ? null : initialWallTemperatureProfile.clone();
  }

  /**
   * Set the steel wall thickness used for heat capacity, outside diameter and mechanical design.
   *
   * <p>
   * Layers that are already configured keep their thickness. Call this method before
   * {@link #configureSubseaThermalModel(double, double, RadialThermalLayer.MaterialType)} or
   * {@link #configureBuriedThermalModel(double, boolean)}, which read the wall thickness once.
   * </p>
   *
   * @param thickness wall thickness [m], positive and finite
   * @throws IllegalArgumentException if the thickness is not positive and finite
   */
  @Override
  public void setWallThickness(double thickness) {
    if (!Double.isFinite(thickness) || thickness <= 0.0) {
      throw new IllegalArgumentException("Wall thickness must be finite and positive");
    }
    super.setWallThickness(thickness);
    this.wallThickness = thickness;
  }

  /**
   * Get pipe wall thickness.
   *
   * @return Wall thickness [m]
   */
  @Override
  public double getWallThickness() {
    return wallThickness;
  }

  /**
   * Set soil/burial thermal resistance.
   *
   * <p>
   * For buried pipelines, this adds thermal resistance between pipe outer wall and ambient. The effective U-value
   * becomes: U_eff = 1 / (1/U + R_soil)
   * </p>
   *
   * @param resistance Soil thermal resistance [m²·K/W]
   */
  public void setSoilThermalResistance(double resistance) {
    this.soilThermalResistance = Math.max(0, resistance);
  }

  /**
   * Get soil thermal resistance.
   *
   * @return Soil thermal resistance [m²·K/W]
   */
  public double getSoilThermalResistance() {
    return soilThermalResistance;
  }

  // ============ Multi-layer Thermal Model API ============

  /**
   * Get or create the multi-layer thermal calculator.
   *
   * <p>
   * If not yet created, initializes with current pipe geometry. The calculator allows defining multiple radial thermal
   * layers (steel wall, insulation, coatings, etc.) for accurate heat transfer calculations.
   * </p>
   *
   * @return MultilayerThermalCalculator instance
   */
  public MultilayerThermalCalculator getThermalCalculator() {
    if (thermalCalculator == null) {
      thermalCalculator = new MultilayerThermalCalculator(diameter / 2.0);
    }
    return thermalCalculator;
  }

  /**
   * Set a pre-configured thermal calculator.
   *
   * @param calculator Configured MultilayerThermalCalculator
   */
  public void setThermalCalculator(MultilayerThermalCalculator calculator) {
    this.thermalCalculator = calculator;
    this.multilayerLayerTemperatureProfiles = null;
    this.useMultilayerThermalModel = (calculator != null);
    if (calculator != null) {
      setHeatTransferCoefficient(calculator.calculateOverallUValue());
    }
  }

  /**
   * Enable the multi-layer radial heat-transfer model.
   *
   * <p>
   * When enabled, uses the MultilayerThermalCalculator for accurate heat transfer with proper modeling of:
   * </p>
   * <ul>
   * <li>Steel pipe wall thermal mass and conductivity</li>
   * <li>Insulation layers (PU foam, syntactic, aerogel, etc.)</li>
   * <li>Coating layers (FBE, 3LPE, etc.)</li>
   * <li>Concrete weight coating</li>
   * <li>Burial/soil effects</li>
   * </ul>
   *
   * @param enable true to use multi-layer model, false to use simple U-value
   */
  public void setUseMultilayerThermalModel(boolean enable) {
    this.useMultilayerThermalModel = enable;
    this.multilayerLayerTemperatureProfiles = null;
    if (enable) {
      setHeatTransferCoefficient(getThermalCalculator().calculateOverallUValue());
    }
  }

  /**
   * Check if multi-layer thermal model is enabled.
   *
   * @return true if using multi-layer thermal model
   */
  public boolean isUseMultilayerThermalModel() {
    return useMultilayerThermalModel;
  }

  /**
   * Configure standard subsea pipe thermal model.
   *
   * <p>
   * Creates a typical subsea configuration with:
   * </p>
   * <ol>
   * <li>Steel wall</li>
   * <li>FBE corrosion coating</li>
   * <li>Insulation (optional)</li>
   * <li>Concrete weight coating (optional)</li>
   * </ol>
   *
   * @param insulationThickness Insulation thickness [m], 0 for uninsulated
   * @param concreteThickness Concrete coating thickness [m], 0 for none
   * @param insulationMaterial Type of insulation material
   */
  public void configureSubseaThermalModel(double insulationThickness, double concreteThickness,
      RadialThermalLayer.MaterialType insulationMaterial) {
    MultilayerThermalCalculator calc = getThermalCalculator();
    calc.createSubseaPipeConfig(diameter, wallThickness, insulationThickness, concreteThickness, insulationMaterial);
    calc.setAmbientTemperature(surfaceTemperature);
    multilayerLayerTemperatureProfiles = null;
    useMultilayerThermalModel = true;
    // Retain the calculated overall U-value for reporting and activation. Closed-flow inner-film
    // resistance is owned independently by stagnantInnerHeatTransferCoefficient.
    setHeatTransferCoefficient(calc.calculateOverallUValue());
  }

  /**
   * Configure buried onshore pipe thermal model.
   *
   * @param burialDepth Depth of cover [m]
   * @param wetSoil true for wet soil, false for dry
   */
  public void configureBuriedThermalModel(double burialDepth, boolean wetSoil) {
    MultilayerThermalCalculator calc = getThermalCalculator();
    RadialThermalLayer.MaterialType soilType = wetSoil ? RadialThermalLayer.MaterialType.SOIL_WET
        : RadialThermalLayer.MaterialType.SOIL_DRY;
    calc.createBuriedOnshorePipe(diameter, wallThickness, burialDepth, soilType);
    calc.setAmbientTemperature(surfaceTemperature);
    multilayerLayerTemperatureProfiles = null;
    useMultilayerThermalModel = true;
    setHeatTransferCoefficient(calc.calculateOverallUValue());
  }

  /**
   * Calculate cooldown time from current state to a target temperature.
   *
   * <p>
   * Estimates shutdown cooldown time, useful for hydrate prevention planning. The heat in the fluid and in the pipe
   * wall leaves through the overall resistance to the surroundings. With the multilayer model the heat in every layer
   * is counted too, see {@link MultilayerThermalCalculator#calculateShutdownCooldownTime(double, double)}.
   * </p>
   *
   * @param targetTemperature Target temperature
   * @param unit Temperature unit ("K" or "C")
   * @return Cooldown time in hours
   */
  public double calculateCooldownTime(double targetTemperature, String unit) {
    double targetK = "C".equals(unit) ? targetTemperature + 273.15 : targetTemperature;
    return calculateCooldownTimeFrom(getInletStream().getTemperature("K"), targetK);
  }

  /**
   * Calculate the cooldown time of the coldest section of the current temperature profile.
   *
   * <p>
   * {@link #calculateCooldownTime(double, String)} starts from the inlet stream temperature. After a run, the far end
   * of a long insulated line (typically the riser base) is much colder than the inlet and reaches the target first, so
   * the inlet-based value overstates the no-touch time. This method starts the same cooldown calculation from the
   * lowest temperature in {@link #getTemperatureProfile()}. Before the pipe has been run it falls back to the inlet
   * temperature.
   * </p>
   *
   * @param targetTemperature Target temperature
   * @param unit Temperature unit ("K" or "C")
   * @return Cooldown time of the coldest section in hours
   */
  public double calculateColdestSectionCooldownTime(double targetTemperature, String unit) {
    double targetK = "C".equals(unit) ? targetTemperature + 273.15 : targetTemperature;
    double startK = getInletStream().getTemperature("K");
    if (temperatureProfile != null && temperatureProfile.length > 0) {
      double coldest = Double.POSITIVE_INFINITY;
      for (double temperature : temperatureProfile) {
        if (temperature > 0.0 && Double.isFinite(temperature)) {
          coldest = Math.min(coldest, temperature);
        }
      }
      if (Double.isFinite(coldest)) {
        startK = coldest;
      }
    }
    return calculateCooldownTimeFrom(startK, targetK);
  }

  /**
   * Calculate the cooldown time of the coldest section to the hydrate formation temperature.
   *
   * @return Cooldown time in hours, or infinity for an unset or unreachable threshold
   * @see #calculateColdestSectionCooldownTime(double, String)
   */
  public double calculateColdestSectionHydrateCooldownTime() {
    if (hydrateFormationTemperature <= 0) {
      return Double.POSITIVE_INFINITY;
    }
    return calculateColdestSectionCooldownTime(hydrateFormationTemperature, "K");
  }

  /**
   * Cooldown time from a given start temperature to a target temperature.
   *
   * @param initialTemp start fluid temperature [K]
   * @param targetK target temperature [K]
   * @return Cooldown time in hours
   */
  private double calculateCooldownTimeFrom(double initialTemp, double targetK) {
    if (targetK >= initialTemp) {
      return 0.0;
    }
    double ambient = useMultilayerThermalModel && thermalCalculator != null ? thermalCalculator.getAmbientTemperature()
        : surfaceTemperature;
    if (targetK <= ambient) {
      return Double.POSITIVE_INFINITY;
    }
    if (useMultilayerThermalModel && thermalCalculator != null) {
      double configuredInnerHtc = thermalCalculator.getInnerHTC();
      double configuredFluidTemperature = thermalCalculator.getFluidTemperature();
      thermalCalculator.setFluidTemperature(initialTemp);
      thermalCalculator.setInnerHTC(stagnantInnerHeatTransferCoefficient);
      try {
        return thermalCalculator.calculateShutdownCooldownTime(targetK, calculateFluidHeatCapacityPerLength());
      } finally {
        thermalCalculator.setInnerHTC(configuredInnerHtc);
        thermalCalculator.setFluidTemperature(configuredFluidTemperature);
      }
    }

    // Simple exponential decay estimate with U-value
    if (heatTransferCoefficient <= 0) {
      return Double.POSITIVE_INFINITY;
    }

    double fluidTemp = initialTemp;
    double ambientTemp = surfaceTemperature;

    // Thermal mass per unit length (fluid + wall)
    double wallArea = Math.PI * (Math.pow(diameter / 2 + wallThickness, 2) - Math.pow(diameter / 2, 2));
    double thermalMass = calculateFluidHeatCapacityPerLength() + wallArea * wallDensity * wallHeatCapacity;

    // Heat transfer surface area per unit length
    double perimeter = Math.PI * diameter;

    // Time constant tau = m*Cp / (h*A)
    double tau = thermalMass / (heatTransferCoefficient * perimeter);

    double dT0 = fluidTemp - ambientTemp;
    double dT_target = targetK - ambientTemp;

    double cooldownSeconds = -tau * Math.log(dT_target / dT0);
    return cooldownSeconds / 3600.0;
  }

  /**
   * Heat capacity of the fluid that fills the bore, with density and specific heat capacity of the inlet stream.
   *
   * @return fluid heat capacity per unit pipe length in J/(m K)
   */
  private double calculateFluidHeatCapacityPerLength() {
    double boreArea = Math.PI * diameter * diameter / 4.0;
    double density = getInletStream().getFluid().getDensity("kg/m3");
    double specificHeatCapacity = getInletStream().getFluid().getCp("J/kgK");
    return boreArea * density * specificHeatCapacity;
  }

  /**
   * Estimate inlet-based cooldown to hydrate formation. Use {@link #calculateColdestSectionHydrateCooldownTime()} for
   * the flowing profile after a run. An already reached threshold gives zero hours. An unreachable target gives
   * positive infinity.
   *
   * @return Cooldown time in hours, or infinity if hydrate temp not set
   */
  public double calculateHydrateCooldownTime() {
    if (hydrateFormationTemperature <= 0) {
      return Double.POSITIVE_INFINITY;
    }
    return calculateCooldownTime(hydrateFormationTemperature, "K");
  }

  /**
   * Get thermal summary including U-value and layer details.
   *
   * @return Formatted thermal summary string
   */
  public String getThermalSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("Pipeline Thermal Configuration:\n");
    sb.append(String.format("  Pipe ID: %.1f mm%n", diameter * 1000));
    sb.append(String.format("  Wall thickness: %.1f mm%n", wallThickness * 1000));
    sb.append(String.format("  Heat transfer enabled: %s%n", enableHeatTransfer));

    if (useMultilayerThermalModel && thermalCalculator != null) {
      sb.append("\nMulti-layer model enabled:\n");
      sb.append(String.format("  Closed-flow inner HTC: %.1f W/(m²·K) (independent)%n",
          stagnantInnerHeatTransferCoefficient));
      sb.append(thermalCalculator.getSummary());
    } else {
      sb.append(String.format("  U-value: %.2f W/(m²·K)%n", heatTransferCoefficient));
      sb.append(String.format("  Insulation type: %s%n", insulationType));
      sb.append(String.format("  Surface temperature: %.1f °C%n", surfaceTemperature - 273.15));
    }

    if (hydrateFormationTemperature > 0) {
      sb.append(String.format("%nHydrate formation temperature: %.1f °C%n", hydrateFormationTemperature - 273.15));
      sb.append(String.format("Inlet cooldown to hydrate: %.1f hours%n", calculateHydrateCooldownTime()));
      sb.append(String.format("Coldest section cooldown: %.1f hours%n", calculateColdestSectionHydrateCooldownTime()));
    } else {
      sb.append("Hydrate threshold unset. Risk has not been assessed.\n");
    }
    if (!(waxAppearanceTemperature > 0)) {
      sb.append("Wax threshold unset. Risk has not been assessed.\n");
    }

    return sb.toString();
  }

  /**
   * Enable or disable Joule-Thomson effect.
   *
   * <p>
   * When enabled, temperature drops due to pressure reduction are calculated. This is important for gas pipelines with
   * significant pressure drop.
   * </p>
   *
   * @param enable true to enable J-T effect
   */
  public void setEnableJouleThomson(boolean enable) {
    this.enableJouleThomson = enable;
  }

  /**
   * Check if Joule-Thomson effect is enabled.
   *
   * @return true if J-T effect is modeled
   */
  public boolean isJouleThomsonEnabled() {
    return enableJouleThomson;
  }

  /**
   * Set hydrate formation temperature for risk monitoring.
   *
   * @param temperature Hydrate formation temperature
   * @param unit Temperature unit ("K" or "C")
   */
  public void setHydrateFormationTemperature(double temperature, String unit) {
    if ("K".equals(unit)) {
      this.hydrateFormationTemperature = temperature;
    } else if ("C".equals(unit)) {
      this.hydrateFormationTemperature = temperature + 273.15;
    } else {
      throw new IllegalArgumentException("Unsupported unit: " + unit);
    }
    refreshThermalRiskFlags();
  }

  /**
   * Distinguish missing hydrate input from an assessed line with no flagged sections.
   *
   * @return true when a positive threshold in kelvin has been supplied
   */
  public boolean hasHydrateFormationTemperature() {
    return hydrateFormationTemperature > 0.0;
  }

  /**
   * Estimate cooldown from the coldest flowing section using the configured hydrate threshold. Positive infinity means
   * unreachable under the selected heat-loss model.
   *
   * @param unit h, min or s
   * @return time from the coldest section, or the inlet before a run
   */
  public double getHydrateCooldownTime(String unit) {
    if (!hasHydrateFormationTemperature()) {
      throw new IllegalStateException("Hydrate formation temperature is unset");
    }
    double hours = calculateColdestSectionHydrateCooldownTime();
    if ("h".equals(unit)) {
      return hours;
    }
    if ("min".equals(unit)) {
      return hours * 60;
    }
    if ("s".equals(unit)) {
      return hours * 3600;
    }
    throw new IllegalArgumentException("Expected h, min or s");
  }

  /**
   * Evaluate local hydrate temperatures using the inlet composition, including dissolved inhibitor, at each section
   * pressure. The calculation leaves the live fluid and risk threshold unchanged.
   *
   * @return formation temperatures in Celsius, in section order
   */
  public double[] calculateHydrateProfileC() {
    double[] pressure = getPressureProfile();
    double[] temperature = getTemperatureProfile();
    if (pressure.length == 0 || pressure.length != temperature.length
        || !getInletStream().getFluid().hasComponent("water")) {
      throw new IllegalStateException(
          "Run a pipe with an explicit water component before checking hydrate equilibrium");
    }
    neqsim.pvtsimulation.flowassurance.HydrateRiskMapper mapper = new neqsim.pvtsimulation.flowassurance.HydrateRiskMapper(
        getInletStream().getFluid());
    for (int i = 0; i < pressure.length; i++) {
      mapper.addProfilePoint(i * length / pressure.length / 1000.0, pressure[i] / 1e5, temperature[i] - 273.15);
    }
    double[] result = new double[pressure.length];
    int index = 0;
    for (neqsim.pvtsimulation.flowassurance.HydrateRiskMapper.RiskPoint point : mapper.calculate().getPoints()) {
      if (!Double.isFinite(point.hydrateTemperatureC)) {
        throw new IllegalStateException("Hydrate boundary unresolved at section " + index);
      }
      result[index++] = point.hydrateTemperatureC;
    }
    if (index != pressure.length) {
      throw new IllegalStateException("Incomplete hydrate profile");
    }
    return result;
  }

  /**
   * Get hydrate formation temperature.
   *
   * @return Hydrate formation temperature [K], or 0 if not set
   */
  public double getHydrateFormationTemperature() {
    if (!(hydrateFormationTemperature > 0)) {
      logger.warn("{}: hydrateFormationTemperature unset. Zero kelvin is a sentinel and risk is unassessed", getName());
    }
    return hydrateFormationTemperature;
  }

  /**
   * Set wax appearance temperature for risk monitoring.
   *
   * @param temperature Wax appearance temperature
   * @param unit Temperature unit ("K" or "C")
   */
  public void setWaxAppearanceTemperature(double temperature, String unit) {
    if ("K".equals(unit)) {
      this.waxAppearanceTemperature = temperature;
    } else if ("C".equals(unit)) {
      this.waxAppearanceTemperature = temperature + 273.15;
    } else {
      throw new IllegalArgumentException("Unsupported unit: " + unit);
    }
    refreshThermalRiskFlags();
  }

  /**
   * Distinguish missing wax input from an assessed line with no flagged sections.
   *
   * @return true when a positive threshold in kelvin has been supplied
   */
  public boolean hasWaxAppearanceTemperature() {
    return waxAppearanceTemperature > 0.0;
  }

  /**
   * Get wax appearance temperature.
   *
   * @return Wax appearance temperature [K], or 0 if not set
   */
  public double getWaxAppearanceTemperature() {
    if (!(waxAppearanceTemperature > 0)) {
      logger.warn("{}: waxAppearanceTemperature unset. Zero kelvin is a sentinel and risk is unassessed", getName());
    }
    return waxAppearanceTemperature;
  }

  /**
   * Get sections with hydrate formation risk.
   *
   * @return Array of booleans, true where temperature is below hydrate formation temperature
   */
  public boolean[] getHydrateRiskSections() {
    return hydrateRiskSections;
  }

  /**
   * Get sections with wax deposition risk.
   *
   * @return Array of booleans, true where temperature is below wax appearance temperature
   */
  public boolean[] getWaxRiskSections() {
    return waxRiskSections;
  }

  /**
   * Check if any section has hydrate risk.
   *
   * <p>
   * Without a threshold the answer is false because nothing was assessed. Check
   * {@link #hasHydrateFormationTemperature()} first.
   * </p>
   *
   * @return true if any section temperature is below hydrate formation temperature
   */
  public boolean hasHydrateRisk() {
    if (hydrateRiskSections == null) {
      return false;
    }
    for (boolean risk : hydrateRiskSections) {
      if (risk) {
        return true;
      }
    }
    return false;
  }

  /**
   * Check if any section has wax risk.
   *
   * <p>
   * Without a threshold the answer is false because nothing was assessed. Check {@link #hasWaxAppearanceTemperature()}
   * first.
   * </p>
   *
   * @return true if any section temperature is below wax appearance temperature
   */
  public boolean hasWaxRisk() {
    if (waxRiskSections == null) {
      return false;
    }
    for (boolean risk : waxRiskSections) {
      if (risk) {
        return true;
      }
    }
    return false;
  }

  /**
   * Get temperature profile with specified unit.
   *
   * @param unit Temperature unit ("K", "C", or "F")
   * @return Temperature profile in the specified unit
   */
  public double[] getTemperatureProfile(String unit) {
    if (temperatureProfile == null) {
      return null;
    }
    double[] result = new double[temperatureProfile.length];
    for (int i = 0; i < temperatureProfile.length; i++) {
      double T_K = temperatureProfile[i];
      switch (unit.toUpperCase()) {
      case "K":
        result[i] = T_K;
        break;
      case "C":
        result[i] = T_K - 273.15;
        break;
      case "F":
        result[i] = (T_K - 273.15) * 9.0 / 5.0 + 32.0;
        break;
      default:
        result[i] = T_K; // Default to Kelvin
      }
    }
    return result;
  }

  /**
   * Get the pipe wall temperature profile.
   *
   * <p>
   * For the multi-layer model this is the inner-wall surface reconstructed from the accepted endpoint film flux.
   * Individual radial layer temperatures represent their geometric-midradius nodes.
   * </p>
   *
   * @return Wall temperature profile [K], or null if not calculated
   */
  public double[] getWallTemperatureProfile() {
    return wallTemperatureProfile == null ? null : wallTemperatureProfile.clone();
  }

  /**
   * Get number of sections with hydrate risk.
   *
   * @return Count of sections below hydrate formation temperature
   */
  public int getHydrateRiskSectionCount() {
    if (hydrateRiskSections == null) {
      return 0;
    }
    int count = 0;
    for (boolean risk : hydrateRiskSections) {
      if (risk) {
        count++;
      }
    }
    return count;
  }

  /**
   * Get first section index with hydrate risk.
   *
   * @return Section index where hydrate risk first occurs, or -1 if no risk
   */
  public int getFirstHydrateRiskSection() {
    if (hydrateRiskSections == null) {
      return -1;
    }
    for (int i = 0; i < hydrateRiskSections.length; i++) {
      if (hydrateRiskSections[i]) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Get distance to first hydrate risk location.
   *
   * @return Distance [m] from inlet to first hydrate risk, or -1 if no risk
   */
  public double getDistanceToHydrateRisk() {
    int idx = getFirstHydrateRiskSection();
    if (idx < 0) {
      return -1;
    }
    if (sections != null) {
      return sections[idx].getPosition();
    }
    return idx * dx;
  }

  // ============ Flow Analysis Methods ============

  /**
   * Get average liquid holdup in the pipe.
   *
   * @return Volume-weighted average liquid holdup (fraction 0-1)
   */
  public double getAverageLiquidHoldup() {
    if (sections == null || sections.length == 0) {
      return 0;
    }
    double totalHoldupVolume = 0;
    double totalVolume = 0;

    for (TwoFluidSection sec : sections) {
      double V = sec.getArea() * sec.getLength();
      totalHoldupVolume += sec.getLiquidHoldup() * V;
      totalVolume += V;
    }
    return totalVolume > 0 ? totalHoldupVolume / totalVolume : 0;
  }

  /**
   * Get dominant flow regime in the pipe.
   *
   * <p>
   * Returns the most common flow regime across all sections.
   * </p>
   *
   * @return Name of dominant flow regime
   */
  public String getDominantFlowRegime() {
    if (sections == null || sections.length == 0) {
      return "Unknown";
    }

    java.util.Map<String, Integer> regimeCounts = new java.util.HashMap<>();
    for (TwoFluidSection sec : sections) {
      neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime regime = sec.getFlowRegime();
      if (regime != null) {
        String regimeName = regime.name();
        regimeCounts.merge(regimeName, 1, Integer::sum);
      }
    }

    if (regimeCounts.isEmpty()) {
      return "Unknown";
    }

    return regimeCounts.entrySet().stream().max(java.util.Map.Entry.comparingByValue()).map(java.util.Map.Entry::getKey)
        .orElse("Unknown");
  }

  /**
   * Get average superficial gas velocity in the pipe.
   *
   * @return Average superficial gas velocity [m/s]
   */
  public double getAverageSuperficialGasVelocity() {
    if (sections == null || sections.length == 0) {
      return 0;
    }
    double total = 0;
    for (TwoFluidSection sec : sections) {
      total += sec.getSuperficialGasVelocity();
    }
    return total / sections.length;
  }

  /**
   * Get average superficial liquid velocity in the pipe.
   *
   * @return Average superficial liquid velocity [m/s]
   */
  public double getAverageSuperficialLiquidVelocity() {
    if (sections == null || sections.length == 0) {
      return 0;
    }
    double total = 0;
    for (TwoFluidSection sec : sections) {
      total += sec.getSuperficialLiquidVelocity();
    }
    return total / sections.length;
  }

  /**
   * Get inlet pressure.
   *
   * @return Inlet pressure [bara]
   */
  @Override
  public double getInletPressure() {
    if (upstreamCompressibleVolume != null) {
      return upstreamCompressibleVolume.getPressurePa() / 1e5;
    }
    if (sections == null || sections.length == 0) {
      return getInletStream().getPressure("bara");
    }
    return sections[0].getPressure() / 1e5; // Pa to bara
  }

  /**
   * Get the mechanical pressure at the physical inlet face.
   *
   * <p>
   * Unlike {@link #getInletPressure()}, this includes the closed-wall hydrostatic half-cell head or the configured
   * external pressure traction. Use it as the starting value when changing a closed inlet to a pressure ramp so the
   * event does not introduce an artificial pressure-force step.
   * </p>
   *
   * @param unit requested pressure unit
   * @return inlet-face pressure in the requested unit
   */
  public double getInletFacePressure(String unit) {
    double pressurePa = sections == null || sections.length == 0 ? getInletStream().getPressure("Pa")
        : equations.getInletFacePressure(sections);
    return new PressureUnit(pressurePa, "Pa").getValue(unit);
  }

  /**
   * Get the published outlet stream pressure in bara.
   *
   * <p>
   * With explicit cell-face elevations, the outlet is at the physical boundary. The last entry of
   * {@link #getPressureProfile()} gives the pressure at the last cell midpoint. Before initialization this method
   * returns the specified outlet pressure, or the inlet pressure if no outlet pressure is specified.
   * </p>
   *
   * @return Outlet pressure [bara]
   */
  @Override
  public double getOutletPressure() {
    if (sections == null || sections.length == 0) {
      if (outletPressure > 0) {
        return outletPressure / 1.0e5;
      }
      return getInletStream().getPressure("bara");
    }
    return getOutletPressure("bara");
  }

  // ============ API 14E Erosional Velocity Methods ============

  /**
   * Calculate erosional velocity per API RP 14E.
   *
   * <p>
   * The API 14E erosional velocity is given by:
   * </p>
   *
   * <p>
   * $$V_e = \frac{C}{\sqrt{\rho_{mix}}}$$
   *
   * <p>
   * where:
   * </p>
   * <ul>
   * <li>$V_e$ = Erosional velocity (m/s)</li>
   * <li>$C$ = Empirical constant (typically 100-150 for continuous service)</li>
   * <li>$\rho_{mix}$ = Average mixture density (kg/m³)</li>
   * </ul>
   *
   * <p>
   * <b>C-Factor Guidelines (API RP 14E)</b>
   * </p>
   * <table>
   * <caption>API 14E C-factor recommendations</caption>
   * <tr>
   * <th>Service</th>
   * <th>C-factor (SI)</th>
   * </tr>
   * <tr>
   * <td>Continuous service</td>
   * <td>100-122</td>
   * </tr>
   * <tr>
   * <td>Intermittent service</td>
   * <td>122-183</td>
   * </tr>
   * <tr>
   * <td>Clean, non-corrosive service</td>
   * <td>122-152</td>
   * </tr>
   * <tr>
   * <td>Corrosive service (CO2, H2S)</td>
   * <td>75-100</td>
   * </tr>
   * </table>
   *
   * <p>
   * Reference: API RP 14E (2007), "Recommended Practice for Design and Installation of Offshore Production Platform
   * Piping Systems", Section 2.5.
   * </p>
   *
   * @param cFactor API 14E C-factor constant (SI units: m/s * sqrt(kg/m³))
   * @return Erosional velocity in m/s
   */
  public double getErosionalVelocity(double cFactor) {
    double rhoMix = getAverageMixtureDensity();
    if (rhoMix <= 0) {
      return Double.POSITIVE_INFINITY;
    }
    return cFactor / Math.sqrt(rhoMix);
  }

  /**
   * Calculate erosional velocity using default C-factor of 122.
   *
   * <p>
   * The default C-factor of 122 (SI) corresponds to the commonly used value for continuous service in non-corrosive
   * conditions.
   * </p>
   *
   * @return Erosional velocity in m/s
   */
  public double getErosionalVelocity() {
    return getErosionalVelocity(122.0);
  }

  /**
   * Get average mixture density in the pipe.
   *
   * <p>
   * Calculates volume-weighted average density from all pipe sections.
   * </p>
   *
   * @return Average mixture density in kg/m³
   */
  public double getAverageMixtureDensity() {
    if (sections == null || sections.length == 0) {
      return 0;
    }
    double totalMass = 0;
    double totalVolume = 0;

    for (TwoFluidSection sec : sections) {
      double A = sec.getArea();
      double L = sec.getLength();
      double V = A * L;

      double alphaG = sec.getGasHoldup();
      double alphaL = sec.getLiquidHoldup();
      double rhoG = sec.getGasDensity();
      double rhoL = sec.getLiquidDensity();

      // Handle zero density values with defaults
      if (rhoG <= 0) {
        rhoG = 1.0;
      }
      if (rhoL <= 0) {
        rhoL = 700.0;
      }

      double rhoMixSection = alphaG * rhoG + alphaL * rhoL;
      totalMass += rhoMixSection * V;
      totalVolume += V;
    }

    return totalVolume > 0 ? totalMass / totalVolume : 0;
  }

  /**
   * Get maximum mixture velocity in the pipe.
   *
   * <p>
   * Scans all sections to find the highest mixture velocity, which occurs where velocity is maximum.
   * </p>
   *
   * @return Maximum mixture velocity in m/s
   */
  public double getMaxMixtureVelocity() {
    if (sections == null || sections.length == 0) {
      return 0;
    }
    double maxVmix = 0;

    for (TwoFluidSection sec : sections) {
      double alphaG = sec.getGasHoldup();
      double alphaL = sec.getLiquidHoldup();
      double vG = sec.getGasVelocity();
      double vL = sec.getLiquidVelocity();

      // Mixture velocity weighted by volume fraction
      double vMix = alphaG * vG + alphaL * vL;
      maxVmix = Math.max(maxVmix, Math.abs(vMix));
    }
    return maxVmix;
  }

  /**
   * Check if mixture velocity exceeds erosional limit.
   *
   * @param cFactor API 14E C-factor constant (SI units)
   * @return true if maximum velocity exceeds erosional limit
   */
  public boolean isVelocityAboveErosionalLimit(double cFactor) {
    double vE = getErosionalVelocity(cFactor);
    double vMax = getMaxMixtureVelocity();
    return vMax > vE;
  }

  /**
   * Check if mixture velocity exceeds erosional limit using default C-factor.
   *
   * @return true if maximum velocity exceeds erosional limit (C=122)
   */
  public boolean isVelocityAboveErosionalLimit() {
    return isVelocityAboveErosionalLimit(122.0);
  }

  /**
   * Get erosional velocity margin.
   *
   * <p>
   * Calculates the ratio of actual maximum velocity to erosional velocity. Values greater than 1.0 indicate erosion
   * risk.
   * </p>
   *
   * @param cFactor API 14E C-factor constant (SI units)
   * @return Velocity margin (V_max / V_erosional). Values &gt; 1.0 indicate erosion risk.
   */
  public double getErosionalVelocityMargin(double cFactor) {
    double vE = getErosionalVelocity(cFactor);
    if (vE <= 0 || Double.isInfinite(vE)) {
      return 0;
    }
    return getMaxMixtureVelocity() / vE;
  }

  /**
   * Get erosion risk assessment.
   *
   * <p>
   * Returns a summary of erosion risk based on API 14E criteria.
   * </p>
   *
   * @param cFactor API 14E C-factor constant
   * @return Erosion risk assessment string
   */
  public String getErosionRiskAssessment(double cFactor) {
    double vE = getErosionalVelocity(cFactor);
    double vMax = getMaxMixtureVelocity();
    double margin = getErosionalVelocityMargin(cFactor);

    StringBuilder sb = new StringBuilder();
    sb.append("=== API 14E Erosion Assessment ===\n");
    sb.append(String.format("C-factor: %.0f (SI units)\n", cFactor));
    sb.append(String.format("Average mixture density: %.2f kg/m³\n", getAverageMixtureDensity()));
    sb.append(String.format("Erosional velocity (V_e): %.2f m/s\n", vE));
    sb.append(String.format("Maximum mixture velocity: %.2f m/s\n", vMax));
    sb.append(String.format("Velocity margin (V_max/V_e): %.2f\n", margin));

    if (margin < 0.7) {
      sb.append("Status: LOW RISK - Velocity well below erosional limit\n");
    } else if (margin < 0.9) {
      sb.append("Status: MEDIUM RISK - Approaching erosional limit\n");
    } else if (margin < 1.0) {
      sb.append("Status: HIGH RISK - Near erosional limit, monitor closely\n");
    } else {
      sb.append("Status: EXCEEDS LIMIT - Erosion damage likely, reduce velocity\n");
    }

    return sb.toString();
  }

  /**
   * Get flow quality analysis summary for comparison with literature data.
   *
   * <p>
   * Returns key dimensionless parameters used in published two-phase flow correlations.
   * </p>
   *
   * @return Flow analysis summary with dimensionless parameters
   */
  public String getFlowAnalysisSummary() {
    if (sections == null || sections.length == 0) {
      return "No data - run simulation first";
    }

    TwoFluidSection midSection = sections[sections.length / 2];
    double vSL = midSection.getSuperficialLiquidVelocity();
    double vSG = midSection.getSuperficialGasVelocity();
    double vMix = vSL + vSG;
    double lambdaL = vMix > 0 ? vSL / vMix : 0;
    double alphaL = midSection.getLiquidHoldup();
    double rhoL = midSection.getLiquidDensity();
    double rhoG = midSection.getGasDensity();
    double rhoMix = alphaL * rhoL + (1 - alphaL) * rhoG;
    double muL = midSection.getLiquidViscosity();
    double sigma = midSection.getSurfaceTension();

    // Froude number
    double Fr = vMix * vMix / (9.81 * diameter);

    // Weber number
    double We = rhoMix * vMix * vMix * diameter / sigma;

    // Liquid Reynolds number
    double ReL = rhoL * vSL * diameter / muL;

    // Superficial gas Reynolds
    double muG = midSection.getGasViscosity();
    double ReG = rhoG * vSG * diameter / muG;

    // Slip ratio
    double vG = midSection.getGasVelocity();
    double vL = midSection.getLiquidVelocity();
    double slip = vL > 0 ? vG / vL : 1.0;

    StringBuilder sb = new StringBuilder();
    sb.append("=== Two-Phase Flow Analysis (Mid-Pipe) ===\n");
    sb.append(String.format("Flow regime: %s\n", midSection.getFlowRegime()));
    sb.append("\n--- Velocities ---\n");
    sb.append(String.format("Superficial gas velocity (v_SG): %.3f m/s\n", vSG));
    sb.append(String.format("Superficial liquid velocity (v_SL): %.3f m/s\n", vSL));
    sb.append(String.format("Mixture velocity: %.3f m/s\n", vMix));
    sb.append(String.format("Actual gas velocity: %.3f m/s\n", vG));
    sb.append(String.format("Actual liquid velocity: %.3f m/s\n", vL));

    sb.append("\n--- Holdup ---\n");
    sb.append(String.format("No-slip holdup (λ_L): %.4f\n", lambdaL));
    sb.append(String.format("Actual liquid holdup (H_L): %.4f\n", alphaL));
    sb.append(String.format("Slip ratio (v_G/v_L): %.3f\n", slip));

    sb.append("\n--- Dimensionless Parameters (Literature Comparison) ---\n");
    sb.append(String.format("Froude number (Fr): %.3f\n", Fr));
    sb.append(String.format("Weber number (We): %.1f\n", We));
    sb.append(String.format("Liquid Reynolds (Re_SL): %.0f\n", ReL));
    sb.append(String.format("Gas Reynolds (Re_SG): %.0f\n", ReG));

    sb.append("\n--- Properties ---\n");
    sb.append(String.format("Gas density: %.2f kg/m³\n", rhoG));
    sb.append(String.format("Liquid density: %.2f kg/m³\n", rhoL));
    sb.append(String.format("Mixture density: %.2f kg/m³\n", rhoMix));
    sb.append(String.format("Surface tension: %.4f N/m\n", sigma));

    return sb.toString();
  }

  // ============ Junction/Bend Loss Methods ============

  /**
   * Add a local loss (K-factor) at a specific pipe position.
   *
   * <p>
   * K-factors represent minor losses from fittings, valves, and bends. The pressure drop is: ΔP = K × 0.5 × ρ × v²
   * </p>
   *
   * <p>
   * Typical K-factor values:
   * </p>
   * <table>
   * <caption>Typical K-factor values for pipe fittings</caption>
   * <tr>
   * <th>Fitting</th>
   * <th>K-factor</th>
   * </tr>
   * <tr>
   * <td>90° elbow (standard)</td>
   * <td>0.30</td>
   * </tr>
   * <tr>
   * <td>90° elbow (long radius)</td>
   * <td>0.20</td>
   * </tr>
   * <tr>
   * <td>45° elbow</td>
   * <td>0.17</td>
   * </tr>
   * <tr>
   * <td>Tee (straight through)</td>
   * <td>0.20</td>
   * </tr>
   * <tr>
   * <td>Tee (branch)</td>
   * <td>1.00</td>
   * </tr>
   * <tr>
   * <td>Gate valve (fully open)</td>
   * <td>0.10</td>
   * </tr>
   * <tr>
   * <td>Ball valve (fully open)</td>
   * <td>0.05</td>
   * </tr>
   * <tr>
   * <td>Check valve (swing)</td>
   * <td>2.00</td>
   * </tr>
   * <tr>
   * <td>Sudden expansion</td>
   * <td>1.00</td>
   * </tr>
   * <tr>
   * <td>Sudden contraction</td>
   * <td>0.50</td>
   * </tr>
   * </table>
   *
   * @param position Distance from inlet (m)
   * @param kFactor Loss coefficient (dimensionless)
   */
  public void addLocalLoss(double position, double kFactor) {
    if (position >= 0 && position <= length && kFactor >= 0) {
      localLossKFactors.put(position, kFactor);
    }
  }

  /**
   * Clear all local losses.
   */
  public void clearLocalLosses() {
    localLossKFactors.clear();
  }

  /**
   * Get local loss K-factor at a specific position.
   *
   * @param position Distance from inlet (m)
   * @return K-factor at that position, or 0 if none defined
   */
  public double getLocalLossKFactor(double position) {
    Double k = localLossKFactors.get(position);
    return (k != null) ? k : 0.0;
  }

  /**
   * Get total of all local loss K-factors.
   *
   * @return Sum of all K-factors
   */
  public double getTotalLocalLossKFactors() {
    double total = 0;
    for (Double k : localLossKFactors.values()) {
      total += k;
    }
    // Add entrance/exit losses
    total += inletLossCoefficient;
    total += outletLossCoefficient;
    // Add bend losses
    total += numberOf90DegreeBends * 0.30; // Standard K for 90° bend
    total += numberOf45DegreeBends * 0.17; // Standard K for 45° bend
    return total;
  }

  /**
   * Set number of 90-degree bends in the pipe.
   *
   * @param count Number of 90° bends
   */
  public void setNumberOf90DegreeBends(int count) {
    this.numberOf90DegreeBends = Math.max(0, count);
  }

  /**
   * Set number of 45-degree bends in the pipe.
   *
   * @param count Number of 45° bends
   */
  public void setNumberOf45DegreeBends(int count) {
    this.numberOf45DegreeBends = Math.max(0, count);
  }

  /**
   * Set inlet loss coefficient.
   *
   * @param kFactor Inlet K-factor (sharp-edge ~ 0.5, bell-mouth ~ 0.05)
   */
  public void setInletLossCoefficient(double kFactor) {
    this.inletLossCoefficient = Math.max(0, kFactor);
  }

  /**
   * Set outlet loss coefficient.
   *
   * @param kFactor Outlet K-factor (sudden expansion ~ 1.0)
   */
  public void setOutletLossCoefficient(double kFactor) {
    this.outletLossCoefficient = Math.max(0, kFactor);
  }

  /**
   * Set equivalent length of fittings.
   *
   * <p>
   * Alternative to specifying K-factors: add equivalent pipe length that produces the same friction loss as the
   * fittings.
   * </p>
   *
   * @param equivalentLength Equivalent length in meters
   */
  public void setEquivalentLengthFittings(double equivalentLength) {
    this.equivalentLengthFittings = Math.max(0, equivalentLength);
  }

  /**
   * Get equivalent length of fittings.
   *
   * @return Equivalent length in meters
   */
  public double getEquivalentLengthFittings() {
    return equivalentLengthFittings;
  }

  /**
   * Calculate total pressure drop from local losses.
   *
   * <p>
   * Uses the formula: ΔP = Σ(K × 0.5 × ρ_mix × v_mix²)
   * </p>
   *
   * @return Total pressure drop from fittings/bends in Pa
   */
  public double calculateLocalLossPressureDrop() {
    double totalK = getTotalLocalLossKFactors();
    if (totalK <= 0 || sections == null || sections.length == 0) {
      return 0;
    }

    // Use average conditions in pipe
    double rhoMix = getAverageMixtureDensity();
    double vMix = getMaxMixtureVelocity();

    // ΔP = K × 0.5 × ρ × v²
    return totalK * 0.5 * rhoMix * vMix * vMix;
  }

  /**
   * Calculate total pressure drop including local losses.
   *
   * @return Total pressure drop (friction + gravity + local losses) in bar
   */
  public double getTotalPressureDrop() {
    double pIn = getInletPressure();
    double pOut = getOutletPressure();
    double frictionAndGravityDrop = pIn - pOut; // bar

    // Add local losses
    double localLossDrop = calculateLocalLossPressureDrop() / 1e5; // Pa to bar

    return frictionAndGravityDrop + localLossDrop;
  }

  /**
   * Get a summary of local losses.
   *
   * @return Summary string of all local losses
   */
  public String getLocalLossSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Local Loss Summary ===\n");
    sb.append(String.format("90° bends: %d (K = %.2f each)\n", numberOf90DegreeBends, 0.30));
    sb.append(String.format("45° bends: %d (K = %.2f each)\n", numberOf45DegreeBends, 0.17));
    sb.append(String.format("Inlet K-factor: %.3f\n", inletLossCoefficient));
    sb.append(String.format("Outlet K-factor: %.3f\n", outletLossCoefficient));
    sb.append(String.format("Custom K-factors: %d locations\n", localLossKFactors.size()));
    for (java.util.Map.Entry<Double, Double> entry : localLossKFactors.entrySet()) {
      sb.append(String.format("  Position %.1f m: K = %.3f\n", entry.getKey(), entry.getValue()));
    }
    sb.append(String.format("Equivalent length: %.1f m\n", equivalentLengthFittings));
    sb.append(String.format("Total K-factor: %.3f\n", getTotalLocalLossKFactors()));
    sb.append(String.format("Local loss pressure drop: %.3f bar\n", calculateLocalLossPressureDrop() / 1e5));
    return sb.toString();
  }
}
