package neqsim.process.equipment.compressor;

import java.awt.Container;
import java.awt.FlowLayout;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.text.DecimalFormat;
import java.text.FieldPosition;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleUnaryOperator;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import org.apache.commons.lang3.SerializationUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.design.AutoSizeable;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.electricaldesign.compressor.CompressorElectricalDesign;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.StandardConstraintType;
import neqsim.process.equipment.stream.EnergyBus;
import neqsim.process.equipment.stream.EnergyPort;
import neqsim.process.equipment.stream.EnergyPortDirection;
import neqsim.process.equipment.stream.EnergyPortMode;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.compressor.CompressorMechanicalDesign;
import neqsim.process.ml.StateVector;
import neqsim.process.ml.StateVectorProvider;
import neqsim.process.util.monitor.CompressorResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseCPAInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Compressor class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class Compressor extends TwoPortEquipment implements CompressorInterface,
    TransientStateParticipant<Compressor.Snapshot>, StateVectorProvider, CapacityConstrainedEquipment, AutoSizeable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Compressor.class);

  /**
   * Signals that a pressure-target search found no valid chart state for the current inlet.
   *
   * <p>
   * Optimizers may reject this operating point without hiding unrelated calculation errors.
   * </p>
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static class SpeedSolveException extends IllegalStateException {
    /** Serialization identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates a failed chart-search diagnostic.
     *
     * @param compressorName name of the compressor whose search failed
     */
    public SpeedSolveException(String compressorName) {
      super("Speed solver found no finite chart operating point for " + compressorName);
    }
  }

  /**
   * Signals an invalid fixed-speed chart evaluation that an optimizer may reject as infeasible.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static class ChartOperatingPointException extends IllegalArgumentException {
    /** Serialization identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates a diagnostic retaining the rejected map coordinates and physical bounds.
     *
     * @param diagnostic invalid operating-point description
     */
    public ChartOperatingPointException(String diagnostic) {
      super(diagnostic);
    }
  }

  /**
   * Calculation strategy used when the compressor participates in a dynamic process.
   */
  public enum TransientCalculationMode {
    /** Solve upstream flow on the compressor map and reject off-map or unconverged trial flows. */
    MAP_FLOW_SOLVER,
    /** Preserve the upstream flow and evaluate the compressor map algebraically at each time step. */
    QUASI_STEADY
  }

  /** Largest number of efficiency trials in one transient map-flow solution. */
  private static final int MAX_TRANSIENT_EFFICIENCY_ITERATIONS = 30;
  /** Accepted difference between trial and map efficiency (fraction) in the transient map-flow solution. */
  private static final double TRANSIENT_EFFICIENCY_TOLERANCE = 1.0e-8;
  /** Largest number of flow trials when one head is looked up on the map. */
  private static final int MAX_MAP_FLOW_ITERATIONS = 200;
  /** Accepted head difference in the chart's head unit when one head is looked up on the map. */
  private static final double MAP_HEAD_TOLERANCE = 1.0e-7;

  /** Minimum total entropy residual accepted by compressor PS fallback calculations. */
  private static final double MIN_ENTROPY_FLASH_TOLERANCE = 1.0e-4;

  /** Relative total entropy residual accepted by compressor PS fallback calculations. */
  private static final double RELATIVE_ENTROPY_FLASH_TOLERANCE = 1.0e-10;

  /** Maximum number of TP-flash Newton iterations in the compressor entropy fallback. */
  private static final int MAX_ENTROPY_FLASH_ITERATIONS = 30;

  /** Maximum physically meaningful compressor efficiency. */
  private static final double MAX_EFFICIENCY = 1.0;

  /** Small positive floor used when efficiency is configured as zero/negative/non-finite. */
  private static final double MIN_EFFICIENCY = 1.0e-6;

  /** Serializes steady, transient and measured-endpoint calculations on this compressor. */
  private transient Object operatingPointLock = new Object();

  /** Allocated on first use so older serialized compressors can participate without migration. */
  private UUID transientStateIdentity;

  /**
   * Restores transient synchronization state and defaults for older serialized compressors.
   *
   * @param input deserialization input
   * @throws IOException if the stream cannot be read
   * @throws ClassNotFoundException if a serialized class cannot be resolved
   */
  private void readObject(ObjectInputStream input) throws IOException, ClassNotFoundException {
    input.defaultReadObject();
    // Both settings are absent from older serialized compressors. A configured zero liquid limit is meaningful.
    if (polytropicInitialSteps == 0) {
      polytropicInitialSteps = PolytropicPerformance.DEFAULT_INITIAL_STEPS;
      polytropicLiquidMoleFractionLimit = PolytropicPerformance.DEFAULT_LIQUID_MOLE_FRACTION_LIMIT;
    }
    operatingPointLock = new Object();
  }

  /** Working thermodynamic system for compressor calculations. */
  public SystemInterface thermoSystem;
  /** Specified or calculated outlet temperature in kelvin. */
  private volatile double outTemperature = 298.15;
  /** Whether outlet temperature is the active calculation specification. */
  private boolean useOutTemperature = false;
  /** Requested compression ratio. */
  private double compressionRatio = 2.0;
  /** Calculated compression ratio achieved at the outlet. */
  private double actualCompressionRatio = 2.0;
  /** Whether compression ratio is the active calculation specification. */
  private volatile boolean useCompressionRatio = false;
  /** Maximum outlet pressure in bara when compression ratio is specified. */
  private double maxOutletPressure = 10000.0;
  /** Whether a maximum outlet pressure has been explicitly set. */
  private boolean isSetMaxOutletPressure = false;
  /** Inlet-guide-vane opening fraction (1.0 = fully open = no correction). */
  private double inletGuideVaneOpening = 1.0;
  /** Parametric inlet-guide-vane model (head / efficiency / surge-flow corrections vs opening). */
  private InletGuideVaneModel inletGuideVaneModel = new InletGuideVaneModel();
  /** Optional vendor IGV-position chart family; when set, it supplies the chart per opening (bypasses the model). */
  private CompressorChartIGV guideVaneChart = null;
  /** Maximum discharge temperature in Kelvin for capacity constraint. */
  private double maxDischargeTemperature = 473.15; // 200°C default
  /** Whether a maximum discharge temperature has been explicitly set. */
  private boolean isSetMaxDischargeTemperature = false;
  /** Property models selected for compressor performance calculations. */
  private CompressorPropertyProfile propertyProfile = new CompressorPropertyProfile();
  /** Current enthalpy/work result used by compressor calculations. */
  public double dH = 0.0;
  /** Inlet enthalpy used by the current compressor calculation. */
  public double inletEnthalpy = 0;
  /** Whether the compressor solves rotational speed to meet a pressure target. */
  private boolean solveSpeed = false;
  /** Whether the latest speed solve delivered its requested pressure. */
  private boolean speedSolveConverged = false;
  /** Whether the last run was already reported as outside the chart, so the warning is not repeated. */
  private transient boolean outsideChartWarned = false;
  /** True when the last run had the pressure change in the wrong direction, so the warning is not repeated. */
  private transient boolean wrongDirectionWarned = false;
  /** Achieved minus requested pressure in bar for the latest speed solve. */
  private double speedSolvePressureResidual = Double.NaN;

  /** Exact head relation at the requested pressure, consumed only by the immediate speed replay. */
  private transient DoubleUnaryOperator speedReplayHead;
  /** Absolute pressure tolerance for the speed solver, in bar. */
  private static final double SPEED_SOLVE_PRESSURE_TOLERANCE = 1.0e-3;
  /** Maximum number of map evaluations used to bring a compressor out of surge. */
  private static final int MAX_ANTI_SURGE_FLOW_ATTEMPTS = 32;
  /** Pressure target or result in the configured pressure unit. */
  public double pressure = 0.0;
  /** Outlet pressure that was asked for, or null. A run with a map replaces {@link #pressure}, but never this value. */
  private Double requestedOutletPressure = null;
  /** Unit of {@link #requestedOutletPressure}. */
  private String requestedOutletPressureUnit = "bara";
  /** Current compressor speed in rpm. */
  private double speed = 3000;
  /** False for an explicit or controlled speed and conservatively for older serialized units. */
  private boolean speedUnspecified = true;
  /** Maximum allowed compressor speed in rpm. */
  private double maxspeed = 30000;
  /** Minimum allowed compressor speed in rpm. */
  private double minspeed = 0;
  /** Isentropic efficiency as a fraction. */
  public double isentropicEfficiency = 1.0;
  /** Polytropic efficiency as a fraction. */
  public double polytropicEfficiency = 1.0;
  /** Whether a polytropic performance calculation is selected. */
  public boolean usePolytropicCalc = false;
  /** Whether shaft power is explicitly specified rather than calculated from a compressor chart. */
  public boolean powerSet = false;
  /** Whether outlet pressure is calculated from the specified operating condition. */
  public boolean calcPressureOut = false;
  /** Compressor performance chart used for map-based calculations. */
  private CompressorChartInterface compressorChart = new CompressorChart();
  /** Optional source library used to populate compressor charts. */
  private CompressorChartLibrary chartLibrary = null;
  /** Anti-surge control configuration associated with this compressor. */
  private AntiSurge antiSurge = new AntiSurge();
  /**
   * Anti-surge control-line flow margin as a fraction of the surge flow (e.g. 0.10 for a control line 10 % to the right
   * of the surge line). A value of 0 disables the control-line concept.
   */
  private double surgeControlMargin = 0.0;
  /**
   * True once {@link #setSurgeControlMargin(double)} has been called. Lets consumers with their own historical default
   * distinguish "not configured" from "configured to zero".
   */
  private boolean surgeControlMarginSet = false;
  /** Calculated polytropic head. */
  private double polytropicHead = 0;

  /** Other-mode result of the last gas compression, kept separate from the input for the next run. */
  private transient volatile Double alternateEfficiency;
  /** Calculated fluid polytropic head. */
  private double polytropicFluidHead = 0;
  /** Calculated polytropic head expressed as a fluid column height. */
  private double polytropicHeadMeter = 0.0;
  /** Polytropic exponent used by the selected performance method. */
  private double polytropicExponent = 0;
  /** Number of calculation steps used by the compressor performance method. */
  private volatile int numberOfCompressorCalcSteps = 40;
  /** Initial pressure intervals for multistep polytropic integration. */
  private int polytropicInitialSteps = PolytropicPerformance.DEFAULT_INITIAL_STEPS;
  /** Maximum combined liquid mole fraction allowed in PTC gas evaluations. */
  private double polytropicLiquidMoleFractionLimit = PolytropicPerformance.DEFAULT_LIQUID_MOLE_FRACTION_LIMIT;
  /** Whether the rigorous polytropic performance method is enabled. */
  private boolean useRigorousPolytropicMethod = false;
  /** Whether GERG-2008 properties are selected for the PTC calculation. */
  private boolean useGERG2008 = false;
  /** Whether Leachman properties are selected for the PTC calculation. */
  private boolean useLeachman = false;
  /** Whether Vega properties are selected for the PTC calculation. */
  private boolean useVega = false;
  /** Whether the configured speed bounds are enforced. */
  private boolean limitSpeed = false;
  /** Whether the energy-efficiency chart is used. */
  private boolean useEnergyEfficiencyChart = false;
  /** Inlet temperature recorded for the last completed calculation. */
  private double lastInletTemperature = Double.NaN;
  /** Inlet pressure recorded for the last completed calculation. */
  private double lastInletPressure = Double.NaN;
  /** Inlet flow rate recorded for the last completed calculation. */
  private double lastInletFlowRate = Double.NaN;
  /** Inlet composition recorded for the last completed calculation. */
  private double[] lastInletComposition = null;
  /** True when the machine is made for gas with liquid. */
  private boolean wetGas = false;
  /** Outlet pressure recorded for the last completed calculation. */
  private double lastOutletPressure = Double.NaN;
  /** Unit of the cached pressure setpoint. */
  private String lastPressureUnit = null;
  /** Polytropic method used by the cached calculation. */
  private String lastPolytropicMethod = null;
  /** Minimum speed used by the cached speed solve. */
  private double lastMinimumSpeed = Double.NaN;
  /** Maximum speed used by the cached speed solve. */
  private double lastMaximumSpeed = Double.NaN;
  /** Whether speed bounds were enforced by the cached speed solve. */
  private boolean lastLimitSpeed = false;
  /** Speed used by the last completed calculation. */
  private double lastSpeed = Double.NaN;
  /** Compression ratio used by the last completed calculation. */
  private double lastCompressionRatio = Double.NaN;
  /** Outlet-temperature specification used by the last completed calculation. */
  private double lastOutTemperature = Double.NaN;
  /** Isentropic efficiency used by the last completed calculation. */
  private double lastIsentropicEfficiency = Double.NaN;
  /** Polytropic efficiency used by the last completed calculation. */
  private double lastPolytropicEfficiency = Double.NaN;
  /** Power specification used by the last completed calculation. */
  private double lastPower = Double.NaN;
  /** Calculation-step count used by the last completed calculation. */
  private int lastNumberOfCompressorCalcSteps = -1;
  /** Whether outlet-temperature specification was active in the last calculation. */
  private boolean lastUseOutTemperature = false;
  /** Whether compression-ratio specification was active in the last calculation. */
  private boolean lastUseCompressionRatio = false;
  /** Whether polytropic calculation was selected in the last calculation. */
  private boolean lastUsePolytropicCalc = false;
  /** Whether power was specified in the last calculation. */
  private boolean lastPowerSet = false;
  /** Whether outlet pressure was calculated in the last calculation. */
  private boolean lastCalcPressureOut = false;
  /** Whether speed solving was selected in the last calculation. */
  private boolean lastSolveSpeed = false;
  /** Whether a compressor chart was active in the last calculation. */
  private boolean lastUseCompressorChart = false;
  /** Whether the energy-efficiency chart was active in the last calculation. */
  private boolean lastUseEnergyEfficiencyChart = false;
  /** Whether the rigorous polytropic method was active in the last calculation. */
  private boolean lastUseRigorousPolytropicMethod = false;
  /** Whether GERG-2008 properties were active in the last calculation. */
  private boolean lastUseGERG2008 = false;
  /** Whether Leachman properties were active in the last calculation. */
  private boolean lastUseLeachman = false;
  /** Whether Vega properties were active in the last calculation. */
  private boolean lastUseVega = false;
  /** Effect of guide vanes, anti-surge control, pressure limit and deposits in the last calculation. */
  private double[] lastControlSettings = null;
  /** Content of the compressor chart in the last calculation, or 0 when no chart was used. */
  private int lastChartContent = 0;

  // Dynamic simulation fields
  /** Current dynamic operating state. */
  private CompressorState operatingState = CompressorState.STOPPED;
  /** Driver attached to the compressor shaft. */
  private CompressorDriver driver = null;
  /** Optional driver performance curve. */
  private neqsim.process.equipment.compressor.driver.DriverCurve driverCurve = null;
  /** Recorded operating history for this compressor. */
  private CompressorOperatingHistory operatingHistory = null;
  /** Configured startup profile. */
  private StartupProfile startupProfile = null;
  /** Configured shutdown profile. */
  private ShutdownProfile shutdownProfile = null;
  /** Listeners receiving compressor operating events. */
  private transient java.util.List<CompressorEventListener> eventListeners = new java.util.ArrayList<>();

  // Inertia and acceleration modeling
  /** Combined rotor rotational inertia in kg m2. */
  private double rotationalInertia = 10.0; // kg⋅m² combined rotor inertia
  /** Maximum acceleration rate in rpm/s. */
  private double maxAccelerationRate = 100.0; // RPM/s maximum acceleration
  /** Maximum deceleration rate in rpm/s. */
  private double maxDecelerationRate = 200.0; // RPM/s maximum deceleration
  /** Target speed for dynamic control in rpm. */
  private double targetSpeed = 0.0; // Target speed for dynamic control
  /** Whether speed is determined automatically from the operating point. */
  private boolean autoSpeedMode = false; // Automatically calculate speed from operating point
  /** Dynamic calculation strategy used by the compressor. */
  private TransientCalculationMode transientCalculationMode = TransientCalculationMode.MAP_FLOW_SOLVER;
  /** Whether the controller speed-rate limit is enabled. */
  private boolean controllerSpeedRateLimitEnabled = false;

  // Performance degradation modeling
  /** Performance multiplier, with one representing the undegraded condition. */
  private double degradationFactor = 1.0; // 1.0 = new, <1.0 = degraded
  /** Fractional head reduction attributed to fouling. */
  private double foulingFactor = 0.0; // Head reduction due to fouling (0-1)
  /** Accumulated compressor operating time in hours. */
  private double operatingHours = 0.0; // Total operating hours
  /** Optional deposit (fouling) model driving degradation from deposit mass. */
  private CompressorDeposit depositModel = null;
  /** Clean (design) polytropic efficiency baseline used when a deposit model is active. */
  private double designPolytropicEfficiency = Double.NaN;

  // Efficiency solving tolerance (Kelvin)
  /** Temperature tolerance used by the efficiency solver in kelvin. */
  private double efficiencySolveTolerance = 0.01;

  // AutoSizeable fields
  /** Flag indicating if compressor has been auto-sized. */
  private boolean autoSized = false;
  /** Template used for curve generation. */
  private String curveTemplate = "CENTRIFUGAL_STANDARD";
  /** Number of speed curves to generate. */
  private int numberOfSpeedCurves = 5;

  // Surge margin thresholds for warnings/alarms
  /** Surge-margin threshold that activates a warning. */
  private double surgeWarningThreshold = 0.15; // 15% margin triggers warning
  /** Surge-margin threshold that activates a critical alarm. */
  private double surgeCriticalThreshold = 0.05; // 5% margin triggers critical
  /** Stonewall-margin threshold that activates a warning. */
  private double stoneWallWarningThreshold = 0.10; // 10% margin to stone wall

  // Startup/shutdown tracking
  /** Elapsed time in the current startup sequence, in seconds. */
  private double startupElapsedTime = 0.0;
  /** Elapsed time in the current shutdown sequence, in seconds. */
  private double shutdownElapsedTime = 0.0;
  /** Compressor speed when the current shutdown sequence began, in rpm. */
  private double speedAtShutdownStart = 0.0;

  // Event tracking flags
  /** Whether a surge warning is currently active. */
  private boolean surgeWarningActive = false;
  /** Whether a critical surge alarm is currently active. */
  private boolean surgeCriticalActive = false;
  /** Whether a speed-limit warning is currently active. */
  private boolean speedLimitWarningActive = false;

  // State memory for improved chart convergence
  /** Previous actual flow used as an initial estimate for chart convergence. */
  private volatile double previousActualFlow = 0.0;
  /** Previous polytropic head used as an initial estimate for chart convergence. */
  private double previousPolyHead = 0.0;

  /** Compressor type for the mechanical design, or null for the centrifugal default. */
  private String compressorType = null;

  /** Lazy mechanical-design model. */
  CompressorMechanicalDesign mechanicalDesign;

  /** Lazy electrical-design model. */
  CompressorElectricalDesign electricalDesign;
  /** Lazy instrument-design model. */
  neqsim.process.instrumentdesign.compressor.CompressorInstrumentDesign instrumentDesign;

  /** Mechanical losses model for seal gas and bearing calculations. */
  private CompressorMechanicalLosses mechanicalLosses = null;

  /** Optional lumped thermal network for local metal, bearing, seal and casing temperatures. */
  private CompressorThermalModel thermalModel = null;

  /** Unit used for configured compressor pressures. */
  private String pressureUnit = "bara";
  /** Name of the selected polytropic performance method. */
  private String polytropicMethod = "schultz";

  /** Zero retains the default for compressor instances serialized before the PTC methods were added. */
  private volatile double polytropicIntegrationTolerance;

  /** Supported names, including the historical explicit "default" exponent method. */
  private static final String POLYTROPIC_METHOD_NAMES = "schultz, detailed, ideal_inlet_properties, default, sandberg_colby, huntington, sandberg_colby_multistep";

  /**
   * Capacity constraints map for this compressor. Marked transient because constraints contain lambdas/method
   * references that are not serializable. Constraints are re-initialized after deserialization when needed.
   */
  private transient Map<String, CapacityConstraint> capacityConstraints = new LinkedHashMap<String, CapacityConstraint>();

  /**
   * Constructor for Compressor.
   *
   * @param name Name of compressor
   */
  public Compressor(String name) {
    super(name);
    registerEnergyPort("shaftPower", EnergyType.SHAFT_WORK, getShaftPowerDirection(), EnergyPortMode.CALCULATED);
    initMechanicalDesign();
    initElectricalDesign();
    initInstrumentDesign();
    initializeCapacityConstraints();
  }

  /**
   * Gets the physical direction of the shaft-power port.
   *
   * <p>
   * Subclasses such as expanders override this hook so the inherited constructor registers the port once with the
   * correct direction.
   * </p>
   *
   * @return shaft-power direction
   */
  protected EnergyPortDirection getShaftPowerDirection() {
    return EnergyPortDirection.INPUT;
  }

  /**
   * Constructor for Compressor.
   *
   * @param name a {@link java.lang.String} object
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public Compressor(String name, StreamInterface inletStream) {
    this(name);
    setInletStream(inletStream);
  }

  /**
   * Constructor for Compressor.
   *
   * @param name Name of compressor
   * @param interpolateMapLookup a boolean
   */
  public Compressor(String name, boolean interpolateMapLookup) {
    this(name);
    if (interpolateMapLookup) {
      compressorChart = new CompressorChartAlternativeMapLookup();
    }
  }

  /**
   * Connects an external shaft-power specification using the legacy single-stream API.
   *
   * @param energyStream shaft-work stream
   */
  @Override
  public void setEnergyStream(EnergyStream energyStream) {
    super.connectEnergyStream("shaftPower", energyStream, EnergyPortMode.SPECIFICATION);
  }

  /** {@inheritDoc} */
  @Override
  public void connectEnergyStream(String portName, EnergyStream stream) {
    if ("shaftPower".equals(portName)) {
      super.connectEnergyStream(portName, stream, EnergyPortMode.SPECIFICATION);
    } else {
      super.connectEnergyStream(portName, stream);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void disconnectEnergyStream(String portName) {
    super.disconnectEnergyStream(portName);
    if ("shaftPower".equals(portName)) {
      getEnergyPort(portName).setMode(EnergyPortMode.CALCULATED);
    }
  }

  /** {@inheritDoc} */
  @Override
  public CompressorMechanicalDesign getMechanicalDesign() {
    return mechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    mechanicalDesign = new CompressorMechanicalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public CompressorElectricalDesign getElectricalDesign() {
    return electricalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initElectricalDesign() {
    electricalDesign = new CompressorElectricalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.process.instrumentdesign.compressor.CompressorInstrumentDesign getInstrumentDesign() {
    return instrumentDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initInstrumentDesign() {
    instrumentDesign = new neqsim.process.instrumentdesign.compressor.CompressorInstrumentDesign(this);
  }

  /**
   * Get the mechanical losses model for seal gas and bearing calculations.
   *
   * @return mechanical losses model, or null if not configured
   */
  public CompressorMechanicalLosses getMechanicalLosses() {
    return mechanicalLosses;
  }

  /**
   * Set the mechanical losses model.
   *
   * @param mechanicalLosses the mechanical losses model
   */
  public void setMechanicalLosses(CompressorMechanicalLosses mechanicalLosses) {
    this.mechanicalLosses = mechanicalLosses;
  }

  /**
   * Get the optional compressor thermal network.
   *
   * @return thermal model, or null when not configured
   */
  public CompressorThermalModel getThermalModel() {
    return thermalModel;
  }

  /**
   * Attach a compressor thermal network.
   *
   * @param thermalModel thermal model, or null to remove it
   */
  public void setThermalModel(CompressorThermalModel thermalModel) {
    this.thermalModel = thermalModel;
  }

  /**
   * Apply a named definition from a compressor catalog.
   *
   * @param catalog compressor catalog
   * @param entryId catalog entry identifier
   */
  public void applyCatalogEntry(CompressorCatalog catalog, String entryId) {
    if (catalog == null) {
      throw new IllegalArgumentException("compressor catalog must not be null");
    }
    catalog.apply(entryId, this);
  }

  /** Solve the attached thermal network at steady state. */
  public void solveThermalModel() {
    if (thermalModel == null) {
      throw new IllegalStateException("no thermal model is attached to compressor '" + getName() + "'");
    }
    thermalModel.solveSteadyState(this);
  }

  /**
   * Advance the attached thermal network by one implicit transient step.
   *
   * @param timeStepSeconds time step in seconds
   */
  public void solveThermalModelTransient(double timeStepSeconds) {
    if (thermalModel == null) {
      throw new IllegalStateException("no thermal model is attached to compressor '" + getName() + "'");
    }
    thermalModel.solveTransient(this, timeStepSeconds);
  }

  /**
   * Initialize a default mechanical losses model based on current compressor configuration.
   *
   * <p>
   * This creates a mechanical losses model with typical parameters for a centrifugal compressor with dry gas seals and
   * tilting pad bearings.
   * </p>
   *
   * @return the initialized mechanical losses model
   */
  public CompressorMechanicalLosses initMechanicalLosses() {
    mechanicalLosses = new CompressorMechanicalLosses();
    return mechanicalLosses;
  }

  /**
   * Initialize a mechanical losses model with specified shaft diameter.
   *
   * @param shaftDiameterMm shaft diameter in mm
   * @return the initialized mechanical losses model
   */
  public CompressorMechanicalLosses initMechanicalLosses(double shaftDiameterMm) {
    mechanicalLosses = new CompressorMechanicalLosses(shaftDiameterMm);
    return mechanicalLosses;
  }

  /**
   * Update mechanical losses model with current operating conditions.
   *
   * <p>
   * Call this after running the compressor to update seal gas consumption and bearing losses.
   * </p>
   */
  public void updateMechanicalLosses() {
    if (mechanicalLosses == null) {
      return;
    }
    double suctionP = getInletStream().getPressure("bara");
    double dischargeP = getOutletStream().getPressure("bara");
    double gasMW = getInletStream().getFluid().getMolarMass() * 1000.0; // kg/kmol
    double gasZ = getInletStream().getFluid().getZ();

    mechanicalLosses.setOperatingConditions(suctionP, dischargeP, speed, gasMW, gasZ);
    mechanicalLosses.logNewWarnings();
  }

  /**
   * Get total seal gas consumption: primary leakage, secondary leakage and buffer gas.
   *
   * @return seal gas consumption in Nm³/hr, or 0.0 if mechanical losses not configured
   */
  public double getSealGasConsumption() {
    if (mechanicalLosses == null) {
      return 0.0;
    }
    updateMechanicalLosses();
    return mechanicalLosses.getTotalSealGasConsumption();
  }

  /**
   * Get total bearing power loss.
   *
   * @return bearing power loss in kW, or 0.0 if mechanical losses not configured
   */
  public double getBearingLoss() {
    if (mechanicalLosses == null) {
      return 0.0;
    }
    updateMechanicalLosses();
    return mechanicalLosses.getTotalBearingLoss();
  }

  /**
   * Get mechanical efficiency accounting for bearing and seal friction losses.
   *
   * @return mechanical efficiency (0-1), or 0.98 if mechanical losses not configured
   */
  public double getMechanicalEfficiency() {
    if (mechanicalLosses == null) {
      return 0.98; // Default assumption
    }
    updateMechanicalLosses();
    return mechanicalLosses.getMechanicalEfficiency(getPower("kW"));
  }

  /** {@inheritDoc} */
  @Override
  public Compressor copy() {
    return (Compressor) super.copy();
  }

  /** {@inheritDoc} */
  @Override
  public void setInletStream(StreamInterface inletStream) {
    synchronized (operatingPointLock) {
      // A downstream unit can already hold the discharge when ProcessModel replaces a boundary feed.
      // TwoPortEquipment refreshes the fluid without disconnecting that consumer. Force the first
      // calculation even for an equivalent feed because the discharge now holds the inlet state.
      super.setInletStream(inletStream);
      lastInletComposition = null;
    }
  }

  /**
   * Legacy placeholder that never calculated recycle.
   *
   * @deprecated Use {@link AntiSurgeRecycleCalculator#solve()} with a separate fresh suction stream.
   */
  @Deprecated
  public void solveAntiSurge() {
    logger.warn("Compressor {}: solveAntiSurge does not calculate recycle; use AntiSurgeRecycleCalculator.solve()",
        getName());
  }

  /** {@inheritDoc} */
  @Override
  public void setOutletPressure(double pressure) {
    setOutletPressure(pressure, pressureUnit);
  }

  /**
   * setOutletPressure.
   *
   * @param pressure a double
   * @param unit a {@link java.lang.String} object
   */
  @Override
  public void setOutletPressure(double pressure, String unit) {
    storeCalculatedOutletPressure(pressure, unit);
    requestedOutletPressure = pressure;
    requestedOutletPressureUnit = unit;
  }

  /**
   * Stores an outlet pressure that this compressor has calculated, without changing the pressure that was asked for.
   *
   * @param calculatedPressure calculated outlet pressure
   * @param unit unit of the calculated pressure
   */
  private void storeCalculatedOutletPressure(double calculatedPressure, String unit) {
    pressure = calculatedPressure;
    pressureUnit = unit;
  }

  /**
   * Gets the outlet pressure that was last set with {@link #setOutletPressure(double, String)}.
   *
   * <p>
   * With a map and a fixed speed the discharge pressure is a result, and {@link #getOutletPressure()} returns that
   * result after a run. This method still returns the pressure that was asked for, so the two can be compared.
   * </p>
   *
   * @param unit pressure unit of the returned value
   * @return requested outlet pressure, or NaN when none was set
   */
  public double getRequestedOutletPressure(String unit) {
    if (requestedOutletPressure == null) {
      return Double.NaN;
    }
    return new neqsim.util.unit.PressureUnit(requestedOutletPressure, requestedOutletPressureUnit).getValue(unit);
  }

  /**
   * Checks whether the map decides the outlet pressure, so that a pressure set by the user is not used.
   *
   * <p>
   * This is the case with an active map and a fixed speed: flow and speed give the head, and the head gives the
   * pressure. It is false when the speed is solved for the pressure, and when the user chose compression ratio, power
   * or outlet temperature as the specification instead of a pressure.
   * </p>
   *
   * @return true if a requested outlet pressure is ignored in favour of the map
   */
  public boolean isOutletPressureSetByMap() {
    return compressorChart != null && compressorChart.isUseCompressorChart() && !solveSpeed && !useCompressionRatio
        && !useOutTemperature && !calcPressureOut && !powerSet && !isSetEnergyStream();
  }

  /** {@inheritDoc} */
  @Override
  public double getOutletPressure() {
    return pressure;
  }

  /**
   * Gets the unit in which the outlet pressure set point was specified.
   *
   * @return the pressure unit of {@link #getOutletPressure()}, for example "bara" or "barg"
   */
  public String getOutletPressureUnit() {
    return pressureUnit;
  }

  /** {@inheritDoc} */
  @Override
  public double getEnergy() {
    return getTotalWork();
  }

  /**
   * getPower.
   *
   * @return a double
   */
  public double getPower() {
    return getTotalWork();
  }

  /**
   * Gets the power in a chosen unit.
   *
   * @param unit power unit: "W", "kW", "MW", "hp" or "BTU/hr"
   * @return power in the unit
   * @throws IllegalArgumentException if the unit is not a power unit
   */
  public double getPower(String unit) {
    return neqsim.util.unit.PowerUnit.convert(getPower(), "W", unit);
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, Map<String, Object>> getEquipmentState(String temperatureUnit, String pressureUnit,
      String flowUnit) {
    Map<String, Map<String, Object>> state = new LinkedHashMap<String, Map<String, Object>>();
    StreamInterface out = getOutletStream();
    if (out != null) {
      state.put("flow", ProcessEquipmentInterface.createStateEntry(out.getFlowRate(flowUnit), flowUnit));
      state.put("pressure", ProcessEquipmentInterface.createStateEntry(out.getPressure(pressureUnit), pressureUnit));
      state.put("temperature",
          ProcessEquipmentInterface.createStateEntry(out.getTemperature(temperatureUnit), temperatureUnit));
    }
    state.put("power", ProcessEquipmentInterface.createStateEntry(getPower("kW"), "kW"));
    if (thermalModel != null) {
      for (Map.Entry<String, Double> temperature : thermalModel.getTemperatureProfile(temperatureUnit).entrySet()) {
        state.put("thermal_" + temperature.getKey(),
            ProcessEquipmentInterface.createStateEntry(temperature.getValue(), temperatureUnit));
      }
    }
    return state;
  }

  /**
   * Specifies shaft power for the compressor calculation.
   *
   * @param p shaft power in watts
   */
  public void setPower(double p) {
    powerSet = true;
    dH = p;
  }

  /**
   * Calculates polytropic or isentropic efficiency by matching the specified outlet temperature with a safeguarded
   * secant iteration for legacy methods. For a PTC 10-2022 method the measured states directly determine head and
   * efficiency. For a secant iteration the outlet temperature must match within
   * {@link #setEfficiencySolveTolerance(double)} (default 0.01 K). Each trajectory uses at most 50 evaluations and
   * stays inside the physical efficiency bounds. A phase boundary can make outlet temperature jump, so a stalled sign
   * bracket is followed by a short local secant and, if needed, the same solve from an interior efficiency. The
   * configured temperature mode is restored even if the calculation fails; a successful solve also records the target
   * for temperature mode.
   *
   * @param outTemperature the finite, positive target outlet temperature in Kelvin
   * @return the calculated efficiency (polytropic or isentropic depending on configuration)
   * @throws IllegalArgumentException if the target or solve tolerance is non-finite or non-positive
   * @throws IllegalStateException if the outlet temperature is non-finite or the target cannot be matched
   * @see #setEfficiencySolveTolerance(double)
   */
  public double solveEfficiency(double outTemperature) {
    if (!Double.isFinite(outTemperature) || outTemperature <= 0.0) {
      throw new IllegalArgumentException("Compressor efficiency target temperature must be finite and positive");
    }
    if (!Double.isFinite(efficiencySolveTolerance) || efficiencySolveTolerance <= 0.0) {
      throw new IllegalArgumentException("Compressor efficiency solve tolerance must be finite and positive");
    }
    boolean previousUseOutTemperature = useOutTemperature;
    if (usePolytropicCalc && isPtcPolytropicMethod(polytropicMethod)) {
      return solveMeasuredPtcEfficiency(outTemperature);
    }
    useOutTemperature = false;
    try {
      double startEfficiency = usePolytropicCalc ? polytropicEfficiency : isentropicEfficiency;
      EfficiencyResidualSample best = new EfficiencyResidualSample();
      double solved = runEfficiencySecant(outTemperature, best);
      if (Double.isFinite(solved)) {
        return solved;
      }
      solved = recoverStalledEfficiency(outTemperature, startEfficiency, best);
      if (Double.isFinite(solved)) {
        return solved;
      }
      throw new IllegalStateException("Compressor efficiency solve could not match target " + outTemperature
          + " K within " + efficiencySolveTolerance + " K; last outlet temperature was "
          + getThermoSystem().getTemperature() + " K");
    } finally {
      useOutTemperature = previousUseOutTemperature;
    }
  }

  /**
   * Solves a measured PTC endpoint on a separate compressor, publishing its thermodynamic state and duty only after a
   * successful solve. The trial reads the live inlet and works on the private fluid cloned by run().
   *
   * @param temperature measured discharge temperature in K
   * @return inferred polytropic efficiency
   */
  private double solveMeasuredPtcEfficiency(double temperature) {
    synchronized (operatingPointLock) {
      if (inStream.getFlowRate("kg/hr") < getMinimumFlow()) {
        throw new IllegalStateException("Cannot infer polytropic efficiency while the compressor is bypassed");
      }
      Compressor trial = newPolytropicReference(inStream);
      trial.setOutletPressure(pressure, pressureUnit);
      trial.useCompressionRatio = useCompressionRatio;
      trial.compressionRatio = compressionRatio;
      trial.isSetMaxOutletPressure = isSetMaxOutletPressure;
      trial.maxOutletPressure = maxOutletPressure;
      trial.setMinimumFlow(getMinimumFlow());
      trial.calcPressureOut = calcPressureOut;
      trial.dH = isSetEnergyStream() ? getEnergyPort("shaftPower").getPowerMagnitude() : dH;
      trial.polytropicEfficiency = polytropicEfficiency;
      trial.designPolytropicEfficiency = designPolytropicEfficiency;
      trial.isentropicEfficiency = isentropicEfficiency;
      trial.depositModel = depositModel;
      trial.useEnergyEfficiencyChart = useEnergyEfficiencyChart;
      trial.compressorChart = compressorChart;
      trial.speed = speed;
      trial.getAntiSurge().setActive(getAntiSurge().isActive());
      trial.getAntiSurge().setCurrentSurgeFraction(getAntiSurge().getCurrentSurgeFraction());
      if (thermalModel != null && thermalModel.isAutoSolve()) {
        // Boundary temperatures and bearing-loss calculations can change before a singular network is detected.
        trial.thermalModel = SerializationUtils.clone(thermalModel);
        trial.mechanicalLosses = SerializationUtils.clone(mechanicalLosses);
      }
      trial.setOutletTemperature(temperature);
      trial.run();

      thermoSystem = trial.thermoSystem;
      inletEnthalpy = trial.inletEnthalpy;
      storePolytropicEfficiency(trial.polytropicEfficiency);
      polytropicExponent = trial.polytropicExponent;
      polytropicHead = trial.polytropicHead;
      polytropicHeadMeter = trial.polytropicHeadMeter;
      polytropicFluidHead = trial.polytropicFluidHead;
      actualCompressionRatio = trial.actualCompressionRatio;
      degradationFactor = trial.degradationFactor;
      foulingFactor = trial.foulingFactor;
      pressure = trial.pressure;
      pressureUnit = trial.pressureUnit;
      outTemperature = temperature;
      dH = trial.dH;
      isActive(true);
      outStream.setThermoSystem(thermoSystem);
      if (trial.thermalModel != null) {
        for (Map.Entry<String, CompressorThermalNode> node : trial.thermalModel.getNodes().entrySet()) {
          thermalModel.getNode(node.getKey()).setTemperatureK(node.getValue().getTemperatureK());
        }
        if (mechanicalLosses != null && thermalModel.isUseMechanicalLossHeatSources()) {
          updateMechanicalLosses();
        }
      }
      finishRun(trial.getCalculationIdentifier(), false);
      // The published state was calculated from a measured temperature, even when subsequent runs use a chart.
      lastUseOutTemperature = true;
      return polytropicEfficiency;
    }
  }

  /**
   * One safeguarded secant trajectory from the efficiency currently set on this compressor.
   *
   * <p>
   * A hotter outlet raises the lower efficiency bound and a colder outlet lowers the upper bound. A trial that leaves
   * that bracket is replaced by its midpoint. The closest sample is recorded even when the trajectory stalls on a
   * temperature jump.
   * </p>
   *
   * @param outTemperature target outlet temperature in kelvin
   * @param best closest sample found by this trajectory; updated in place
   * @return the matching efficiency, or {@link Double#NaN} when the target is not met
   * @throws IllegalStateException if an outlet temperature is non-finite
   */
  private double runEfficiencySecant(double outTemperature, EfficiencyResidualSample best) {
    double effLow = MIN_EFFICIENCY;
    double effHigh = MAX_EFFICIENCY;
    double previousEfficiency = Double.NaN;
    double previousResidual = Double.NaN;
    for (int iter = 0; iter < 50; iter++) {
      run();
      double efficiency = usePolytropicCalc ? polytropicEfficiency : isentropicEfficiency;
      double residual = outletTemperatureResidual(outTemperature);
      best.offer(efficiency, residual);
      if (Math.abs(residual) <= efficiencySolveTolerance) {
        this.outTemperature = outTemperature;
        return efficiency;
      }
      // For compression, a hotter outlet requires a higher efficiency. Keep all subsequent trials inside
      // the feasible interval instead of clipping a secant overshoot to an efficiency limit.
      if (residual > 0.0) {
        effLow = Math.max(effLow, efficiency);
      } else {
        effHigh = Math.min(effHigh, efficiency);
      }
      double nextEfficiency = efficiency + 0.01;
      if (Double.isFinite(previousResidual) && residual != previousResidual) {
        nextEfficiency = efficiency - residual * (efficiency - previousEfficiency) / (residual - previousResidual);
      }
      if (!Double.isFinite(nextEfficiency) || nextEfficiency <= effLow || nextEfficiency >= effHigh) {
        nextEfficiency = 0.5 * (effLow + effHigh);
      }
      if (nextEfficiency == efficiency || iter == 49) {
        break;
      }
      previousEfficiency = efficiency;
      previousResidual = residual;
      storePolytropicEfficiency(nextEfficiency);
      storeIsentropicEfficiency(nextEfficiency);
    }
    return Double.NaN;
  }

  /**
   * Continue an efficiency solve after the sign bracket has stalled.
   *
   * <p>
   * Outlet temperature is not monotone across a phase boundary, so the secant can lock onto a jump of about a tenth of
   * a kelvin and exclude a nearby match. A short secant around the closest sample is tried first. Interior starts then
   * repeat the full bracketed secant, because a different initial efficiency can keep the root inside the bracket. A
   * miss larger than 2 K is left untouched: that is outside this pocket and includes a target colder than unity
   * efficiency.
   * </p>
   *
   * @param outTemperature target outlet temperature in kelvin
   * @param startEfficiency efficiency at which the stalled trajectory began
   * @param best closest sample of the stalled trajectory
   * @return a matching efficiency, or {@link Double#NaN} when recovery does not meet the tolerance
   * @throws IllegalStateException if an outlet temperature is non-finite
   */
  private double recoverStalledEfficiency(double outTemperature, double startEfficiency,
      EfficiencyResidualSample best) {
    if (!Double.isFinite(best.residual) || Math.abs(best.residual) > 2.0) {
      return Double.NaN;
    }
    double local = runLocalEfficiencySecant(outTemperature, best.efficiency, best.residual);
    if (outletMatchesEfficiencyTarget(outTemperature)) {
      this.outTemperature = outTemperature;
      return local;
    }
    double[] seeds = new double[] {0.75, 0.5, 0.25};
    for (int i = 0; i < seeds.length; i++) {
      if (Math.abs(seeds[i] - startEfficiency) <= 1.0e-12 || Math.abs(seeds[i] - best.efficiency) <= 1.0e-12) {
        continue;
      }
      storePolytropicEfficiency(seeds[i]);
      storeIsentropicEfficiency(seeds[i]);
      double solved = runEfficiencySecant(outTemperature, new EfficiencyResidualSample());
      if (Double.isFinite(solved)) {
        return solved;
      }
    }
    return Double.NaN;
  }

  /**
   * Secant search on a short interval around an efficiency that is already close to the target.
   *
   * <p>
   * The first probe is a few ten-thousandths of efficiency, and every trial stays inside a window of 0.003 around
   * {@code center}. The sign bracket is not allowed to move past the closest sample, so a temperature jump cannot
   * discard that sample.
   * </p>
   *
   * @param outTemperature target outlet temperature in kelvin
   * @param center efficiency with the smallest residual seen so far
   * @param centerResidual signed outlet-temperature residual at {@code center}, in kelvin
   * @return the best efficiency found; the compressor is left at that operating point
   * @throws IllegalStateException if an outlet temperature is non-finite
   */
  private double runLocalEfficiencySecant(double outTemperature, double center, double centerResidual) {
    double window = 0.003;
    double probe = 5.0e-4;
    double effLow = Math.max(MIN_EFFICIENCY, center - window);
    double effHigh = Math.min(MAX_EFFICIENCY, center + window);
    double bestEfficiency = center;
    double bestAbs = Math.abs(centerResidual);
    double efficiency = center;
    double residual = centerResidual;
    double previousEfficiency = center;
    double previousResidual = centerResidual;
    for (int iter = 0; iter < 40; iter++) {
      if (residual > 0.0) {
        if (efficiency <= bestEfficiency) {
          effLow = Math.max(effLow, efficiency);
        }
      } else if (efficiency >= bestEfficiency) {
        effHigh = Math.min(effHigh, efficiency);
      }
      if (!(effLow < effHigh)) {
        break;
      }
      double nextEfficiency = efficiency + Math.copySign(probe, residual);
      if (efficiency != previousEfficiency && residual != previousResidual) {
        nextEfficiency = efficiency - residual * (efficiency - previousEfficiency) / (residual - previousResidual);
      }
      if (!Double.isFinite(nextEfficiency) || nextEfficiency <= effLow || nextEfficiency >= effHigh) {
        nextEfficiency = 0.5 * (effLow + effHigh);
      }
      if (nextEfficiency == efficiency) {
        break;
      }
      previousEfficiency = efficiency;
      previousResidual = residual;
      storePolytropicEfficiency(nextEfficiency);
      storeIsentropicEfficiency(nextEfficiency);
      run();
      efficiency = usePolytropicCalc ? polytropicEfficiency : isentropicEfficiency;
      residual = outletTemperatureResidual(outTemperature);
      if (Math.abs(residual) < bestAbs) {
        bestAbs = Math.abs(residual);
        bestEfficiency = efficiency;
      }
      if (Math.abs(residual) <= efficiencySolveTolerance) {
        return efficiency;
      }
    }
    if ((usePolytropicCalc ? polytropicEfficiency : isentropicEfficiency) != bestEfficiency) {
      storePolytropicEfficiency(bestEfficiency);
      storeIsentropicEfficiency(bestEfficiency);
      run();
      outletTemperatureResidual(outTemperature);
    }
    return bestEfficiency;
  }

  /**
   * Outlet temperature minus the efficiency-solve target.
   *
   * @param outTemperature target outlet temperature in kelvin
   * @return signed residual in kelvin
   * @throws IllegalStateException if the outlet temperature is non-finite
   */
  private double outletTemperatureResidual(double outTemperature) {
    double residual = getThermoSystem().getTemperature() - outTemperature;
    if (!Double.isFinite(residual)) {
      throw new IllegalStateException("Compressor efficiency solve produced a non-finite outlet temperature");
    }
    return residual;
  }

  /**
   * Whether the current outlet temperature is inside the efficiency-solve tolerance.
   *
   * @param outTemperature target outlet temperature in kelvin
   * @return true when the absolute residual is within the configured solve tolerance
   */
  private boolean outletMatchesEfficiencyTarget(double outTemperature) {
    return Math.abs(getThermoSystem().getTemperature() - outTemperature) <= efficiencySolveTolerance;
  }

  /**
   * Closest outlet-temperature residual seen by one efficiency search.
   */
  private static final class EfficiencyResidualSample {
    /** Efficiency that produced the stored residual. */
    private double efficiency = Double.NaN;

    /** Signed outlet temperature residual in kelvin. */
    private double residual = Double.NaN;

    /**
     * Keep this sample when it is closer to the target than the stored one.
     *
     * @param candidate efficiency that was run
     * @param candidateResidual signed outlet-temperature residual in kelvin
     */
    private void offer(double candidate, double candidateResidual) {
      if (!Double.isFinite(residual) || Math.abs(candidateResidual) < Math.abs(residual)) {
        efficiency = candidate;
        residual = candidateResidual;
      }
    }
  }

  /**
   * findOutPressure.
   *
   * @param hinn a double
   * @param hout a double
   * @param polytropicEfficiency a double
   * @return a double
   */
  public double findOutPressure(double hinn, double hout, double polytropicEfficiency) {
    double entropy = getThermoSystem().getEntropy();
    getThermoSystem().setPressure(getThermoSystem().getPressure() + 1.0, pressureUnit);

    // System.out.println("entropy inn.." + entropy);
    ThermodynamicOperations thermoOps = new ThermodynamicOperations(getThermoSystem());
    runRegularPsFlash(thermoOps, entropy);

    double houtGuess = hinn + dH / polytropicEfficiency;
    thermoOps.PHflash(houtGuess, 0);
    logger.debug("Compressor outlet temperature after PH flash: {}", getThermoSystem().getTemperature());
    return getThermoSystem().getPressure();
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    synchronized (operatingPointLock) {
      if (thermoSystem == null || inStream == null || inStream.getThermoSystem() == null) {
        return true;
      }
      if (isSetEnergyStream() || lastInletComposition == null) {
        return true;
      }
      SystemInterface inletSystem = inStream.getThermoSystem();
      if (inletSystem.getTemperature() != lastInletTemperature || inletSystem.getPressure() != lastInletPressure
          || pressure != lastOutletPressure || !java.util.Objects.equals(pressureUnit, lastPressureUnit)
          || minspeed != lastMinimumSpeed || maxspeed != lastMaximumSpeed || limitSpeed != lastLimitSpeed
          || speed != lastSpeed || compressionRatio != lastCompressionRatio || outTemperature != lastOutTemperature
          || isentropicEfficiency != lastIsentropicEfficiency || polytropicEfficiency != lastPolytropicEfficiency
          || dH != lastPower || numberOfCompressorCalcSteps != lastNumberOfCompressorCalcSteps
          || useOutTemperature != lastUseOutTemperature || useCompressionRatio != lastUseCompressionRatio
          || usePolytropicCalc != lastUsePolytropicCalc || powerSet != lastPowerSet
          || calcPressureOut != lastCalcPressureOut || solveSpeed != lastSolveSpeed
          || compressorChart.isUseCompressorChart() != lastUseCompressorChart
          || useEnergyEfficiencyChart != lastUseEnergyEfficiencyChart
          || useRigorousPolytropicMethod != lastUseRigorousPolytropicMethod || useGERG2008 != lastUseGERG2008
          || useLeachman != lastUseLeachman || useVega != lastUseVega
          || !java.util.Objects.equals(polytropicMethod, lastPolytropicMethod)
          || !java.util.Arrays.equals(controlSettings(), lastControlSettings) || chartContent() != lastChartContent) {
        return true;
      }
      double flow = inletSystem.getFlowRate("kg/hr");
      if (flow <= 0.0 || lastInletFlowRate <= 0.0 || Math.abs(flow - lastInletFlowRate) / flow >= 1e-6) {
        return true;
      }
      neqsim.thermo.phase.PhaseInterface phase = inletSystem.getPhase(0);
      int numberOfComponents = phase.getNumberOfComponents();
      if (numberOfComponents != lastInletComposition.length) {
        return true;
      }
      for (int i = 0; i < numberOfComponents; i++) {
        if (phase.getComponent(i).getz() != lastInletComposition[i]) {
          return true;
        }
      }
      return false;
    }
  }

  /**
   * Stores the current calculation inputs for detecting changes before the next run.
   */
  private void updateRecalculationState() {
    synchronized (operatingPointLock) {
      if (inStream == null || inStream.getThermoSystem() == null) {
        lastInletComposition = null;
        return;
      }
      SystemInterface inletSystem = inStream.getThermoSystem();
      lastInletTemperature = inletSystem.getTemperature();
      lastInletPressure = inletSystem.getPressure();
      lastInletFlowRate = inletSystem.getFlowRate("kg/hr");
      lastInletComposition = inletSystem.getMolarComposition();
      lastOutletPressure = pressure;
      lastPressureUnit = pressureUnit;
      lastPolytropicMethod = polytropicMethod;
      lastMinimumSpeed = minspeed;
      lastMaximumSpeed = maxspeed;
      lastLimitSpeed = limitSpeed;
      lastSpeed = speed;
      lastCompressionRatio = compressionRatio;
      lastOutTemperature = outTemperature;
      lastIsentropicEfficiency = isentropicEfficiency;
      lastPolytropicEfficiency = polytropicEfficiency;
      lastPower = dH;
      lastNumberOfCompressorCalcSteps = numberOfCompressorCalcSteps;
      lastUseOutTemperature = useOutTemperature;
      lastUseCompressionRatio = useCompressionRatio;
      lastUsePolytropicCalc = usePolytropicCalc;
      lastPowerSet = powerSet;
      lastCalcPressureOut = calcPressureOut;
      lastSolveSpeed = solveSpeed;
      lastUseCompressorChart = compressorChart.isUseCompressorChart();
      lastUseEnergyEfficiencyChart = useEnergyEfficiencyChart;
      lastUseRigorousPolytropicMethod = useRigorousPolytropicMethod;
      lastUseGERG2008 = useGERG2008;
      lastUseLeachman = useLeachman;
      lastUseVega = useVega;
      lastControlSettings = controlSettings();
      lastChartContent = chartContent();
    }
  }

  /**
   * Collects the settings that live in attached objects, or that only act together with them.
   *
   * <p>
   * The guide-vane model, the anti-surge control and the deposit model are changed in place, so a comparison of the
   * objects would not see a change. Their present effect is therefore compared as numbers. {@link #needRecalculation()}
   * and {@link #updateRecalculationState()} both use this list, so a setting added here is stored and compared.
   * </p>
   *
   * @return settings in a fixed order; an effect that is switched off has a constant value
   */
  private double[] controlSettings() {
    boolean antiSurgeActive = antiSurge != null && antiSurge.isActive();
    return new double[] {applyInletGuideVaneHead(1.0), applyInletGuideVaneEfficiency(100.0),
        applyInletGuideVaneSurgeFlow(1.0), antiSurgeActive ? antiSurge.getSurgeControlFactor() : Double.NaN,
        isSetMaxOutletPressure ? maxOutletPressure : Double.NaN,
        depositModel != null ? depositModel.getEfficiencyMultiplier() : 1.0,
        depositModel != null ? depositModel.getHeadMultiplier() : 1.0};
  }

  /**
   * Summarizes the data of the active chart in one number, to detect a map that was replaced or edited in place.
   *
   * <p>
   * The chart hash covers the speed lines and the surge curve. Head unit and real-kappa option are added, because
   * lookup charts keep their own copy of these outside the hash.
   * </p>
   *
   * @return hash of the chart data, or 0 when no chart is used
   */
  private int chartContent() {
    if (compressorChart == null || !(compressorChart.isUseCompressorChart() || useEnergyEfficiencyChart)) {
      return 0;
    }
    return java.util.Objects.hash(compressorChart, compressorChart.getHeadUnit(), compressorChart.useRealKappa());
  }

  /**
   * Removes the results of the last run with flow when the compressor is stopped.
   *
   * <p>
   * Head is work per kg of gas, so it has no meaning without flow and is set to zero. The pressure ratio follows from
   * the two streams, because the outlet stream still gets the specified pressure. The inlet enthalpy is set equal to
   * the outlet enthalpy, so the power also stays zero if the unit is marked active again before the next run.
   * </p>
   */
  private void clearResultsWithoutFlow() {
    inletEnthalpy = thermoSystem.getEnthalpy();
    polytropicHead = 0.0;
    polytropicFluidHead = 0.0;
    polytropicHeadMeter = 0.0;
    polytropicExponent = 0.0;
    actualCompressionRatio = thermoSystem.getPressure("bara") / inStream.getThermoSystem().getPressure("bara");
  }

  /**
   * Finalizes a calculation and solves the thermal network when configured.
   *
   * @param id calculation identifier
   */
  private void finishRun(UUID id) {
    finishRun(id, true);
  }

  /**
   * Finalizes the current result and optionally solves the attached thermal network.
   *
   * @param id calculation identifier
   * @param solveThermal whether the network still needs to be solved for this result
   */
  private void finishRun(UUID id, boolean solveThermal) {
    if (!isSetEnergyStream() || getEnergyPort("shaftPower").getEnergyStream() instanceof EnergyBus) {
      // A stopped compressor takes no power, but dH may hold a power given by the user, so dH itself is kept
      getEnergyPort("shaftPower").setDuty(isActive() ? dH : 0.0);
    }
    updateRecalculationState();
    if (solveThermal && thermalModel != null && thermalModel.isAutoSolve()) {
      thermalModel.solveSteadyState(this);
    }
    if (outStream != null) {
      outStream.setCalculationIdentifier(id);
    }
    setCalculationIdentifier(id);
    warnIfOutsideChart();
    warnIfWrongDirection(-1.0);
  }

  /**
   * Logs a warning the first time a result has the pressure change in the wrong direction. The calculation follows the
   * entropy path both ways, so the result looks normal, but the machine can not run like that. The run is not stopped,
   * because a flowsheet with recycles can pass such a point before it converges.
   *
   * @param wrongSign sign of the pressure change that this machine can not give, -1 for a compressor and 1 for an
   * expander
   */
  protected void warnIfWrongDirection(double wrongSign) {
    if (inStream == null || thermoSystem == null) {
      return;
    }
    double inletPressure = inStream.getThermoSystem().getPressure("bara");
    double outletPressure = thermoSystem.getPressure("bara");
    boolean wrong = (outletPressure - inletPressure) * wrongSign > 1.0e-6;
    if (wrong && !wrongDirectionWarned) {
      logger.warn("{} {} changes the pressure from {} to {} bara, which is the wrong direction for this machine",
          getClass().getSimpleName(), getName(), inletPressure, outletPressure);
    }
    wrongDirectionWarned = wrong;
  }

  /**
   * Run a PH flash and recover gracefully when the default first-order solver raises an IsNaN-derived RuntimeException.
   * The default {@code PHflash} (type 0) damped Newton iteration on 1/T is fragile for low-flow, single-phase gas at
   * high reduced pressure: an intermediate temperature can drive the cubic EOS into a region with no positive
   * compressibility-factor root, producing {@code PhasePrEos:molarVolumeAnalytical} NaN. The second-order solver (type
   * 1, {@code SysNewtonRhapsonPHflash}) re-initialises from a fresh TP flash and converges robustly on the same
   * well-posed problem, so it is used as the primary recovery. A multi-phase-check-disabled retry is kept as a final
   * fallback for systems that seed a non-physical 2-phase split near the cricondenbar (PR #2099).
   *
   * @param thermoOps thermodynamic operations bound to the compressor thermo system
   * @param hout target total enthalpy in J
   */
  private void runPHflashWithNaNRetry(ThermodynamicOperations thermoOps, double hout) {
    double preFlashTemperature = getThermoSystem().getTemperature();
    try {
      thermoOps.PHflash(hout, 0);
    } catch (RuntimeException ex) {
      Throwable cause = ex.getCause();
      boolean isNaN = (ex.getMessage() != null && ex.getMessage().contains("NaN"))
          || (cause != null && cause.getMessage() != null && cause.getMessage().contains("NaN"));
      if (!isNaN) {
        throw ex;
      }
      logger.debug("PHflash (type 0) produced NaN; retrying with second-order solver (type 1)");
      try {
        getThermoSystem().setTemperature(preFlashTemperature);
        thermoOps.PHflash(hout, 1);
      } catch (RuntimeException ex2) {
        logger.debug("Second-order PHflash also failed; retrying with multi-phase check disabled");
        boolean savedMpc = getThermoSystem().doMultiPhaseCheck();
        getThermoSystem().setMultiPhaseCheck(false);
        try {
          getThermoSystem().setTemperature(preFlashTemperature);
          getThermoSystem().init(0);
          thermoOps.PHflash(hout, 1);
        } finally {
          getThermoSystem().setMultiPhaseCheck(savedMpc);
        }
      }
    }
  }

  /**
   * Match the PS solver to the entropy reference used for the compressor inlet.
   *
   * @param thermoOps operations bound to the compressor fluid
   * @param targetEntropy total entropy from the selected property model in J/K
   */
  private void runPsFlashForSelectedModel(ThermodynamicOperations thermoOps, double targetEntropy) {
    // Match the precedence used when the inlet entropy and enthalpy are selected in run().
    if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
      thermoOps.PSflashVega(targetEntropy);
    } else if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
      thermoOps.PSflashLeachman(targetEntropy);
    } else if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
      thermoOps.PSflashGERG2008(targetEntropy);
    } else {
      runRegularPsFlash(thermoOps, targetEntropy);
    }
  }

  /**
   * Run a pressure-entropy flash with a robust CPA multiphase shortcut.
   *
   * @param thermoOps thermodynamic operations bound to the compressor thermo system
   * @param targetEntropy target total entropy in J/K
   */
  private void runRegularPsFlash(ThermodynamicOperations thermoOps, double targetEntropy) {
    double initialTemperature = getThermoSystem().getTemperature();
    if (shouldUseTemperatureEntropyFlash()) {
      solveEntropyAtCurrentPressureWithTpFlash(thermoOps, targetEntropy, initialTemperature);
      return;
    }

    try {
      thermoOps.PSflash(targetEntropy);
    } catch (RuntimeException ex) {
      if (!isNaNFlashFailure(ex)) {
        throw ex;
      }
      logger.debug("PSflash produced NaN in compressor {}; retrying with TP-based entropy fallback", getName());
      solveEntropyAtCurrentPressureWithTpFlash(thermoOps, targetEntropy, initialTemperature);
      return;
    }

    double currentEntropy = getThermoSystem().getEntropy();
    if (!Double.isFinite(currentEntropy)) {
      logger.debug("PSflash produced non-finite entropy in compressor {}; retrying with TP-based entropy fallback",
          getName());
      solveEntropyAtCurrentPressureWithTpFlash(thermoOps, targetEntropy, initialTemperature);
      return;
    }
    double entropyError = Math.abs(currentEntropy - targetEntropy);
    double fallbackTolerance = Math.max(1.0e-3, getEntropyFlashTolerance(targetEntropy) * 10.0);
    if (entropyError > fallbackTolerance) {
      solveEntropyAtCurrentPressureWithTpFlash(thermoOps, targetEntropy, initialTemperature);
    }
  }

  /**
   * Check whether a flash failure is caused by NaN values in the EOS/flash path.
   *
   * @param throwable throwable to inspect
   * @return true if any throwable in the cause chain includes a NaN message
   */
  private boolean isNaNFlashFailure(Throwable throwable) {
    Throwable current = throwable;
    while (current != null) {
      String message = current.getMessage();
      if (message != null && message.contains("NaN")) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }

  /**
   * Sanitize restored compressor efficiencies before using them in thermodynamic calculations.
   *
   * <p>
   * XML deserialization may populate fields directly and bypass the setter checks. This method enforces physical bounds
   * at the beginning of {@link #run(UUID)} so legacy artifacts do not seed unstable flash calculations.
   * </p>
   */
  private void sanitizeEfficiencyStateForRun() {
    isentropicEfficiency = normalizeEfficiency(isentropicEfficiency, "isentropicEfficiency");
    polytropicEfficiency = normalizeEfficiency(polytropicEfficiency, "polytropicEfficiency");
    if (!Double.isFinite(designPolytropicEfficiency) || designPolytropicEfficiency <= 0.0
        || designPolytropicEfficiency > MAX_EFFICIENCY) {
      designPolytropicEfficiency = polytropicEfficiency;
    }
  }

  /**
   * Check whether the generic PS flash should be bypassed for the current compressor system.
   *
   * @return true when the system is multiphase CPA and the TP-based entropy solve is safer
   */
  private boolean shouldUseTemperatureEntropyFlash() {
    return getThermoSystem().getNumberOfPhases() > 1 && isCpaThermoSystem();
  }

  /**
   * Check whether any phase in the compressor thermo system uses a CPA phase model.
   *
   * @return true if at least one phase implements the CPA phase interface
   */
  private boolean isCpaThermoSystem() {
    for (int phaseIndex = 0; phaseIndex < getThermoSystem().getNumberOfPhases(); phaseIndex++) {
      if (getThermoSystem().getPhase(phaseIndex) instanceof PhaseCPAInterface) {
        return true;
      }
    }
    return false;
  }

  /**
   * Solve {@code S(T, Pcurrent) = targetEntropy} by Newton updates around robust TP flashes.
   *
   * @param thermoOps thermodynamic operations bound to the compressor thermo system
   * @param targetEntropy target total entropy in J/K
   * @param initialTemperature starting temperature in K
   */
  private void solveEntropyAtCurrentPressureWithTpFlash(ThermodynamicOperations thermoOps, double targetEntropy,
      double initialTemperature) {
    double temperatureGuess = Math.max(initialTemperature, 50.0);
    double bestTemperature = temperatureGuess;
    double bestResidual = Double.MAX_VALUE;
    double entropyTolerance = getEntropyFlashTolerance(targetEntropy);

    getThermoSystem().setTemperature(temperatureGuess);
    thermoOps.TPflash();

    for (int iteration = 0; iteration < MAX_ENTROPY_FLASH_ITERATIONS; iteration++) {
      getThermoSystem().init(2);
      double residual = getThermoSystem().getEntropy() - targetEntropy;
      if (Math.abs(residual) < Math.abs(bestResidual)) {
        bestResidual = residual;
        bestTemperature = temperatureGuess;
      }
      if (Math.abs(residual) <= entropyTolerance) {
        break;
      }

      double heatCapacity = getThermoSystem().getCp();
      double entropyTemperatureDerivative = heatCapacity / temperatureGuess;
      if (heatCapacity <= 0.0 || Math.abs(entropyTemperatureDerivative) < 1.0e-20 || !Double.isFinite(heatCapacity)
          || !Double.isFinite(entropyTemperatureDerivative)) {
        break;
      }

      double temperatureStep = -residual / entropyTemperatureDerivative;
      if (temperatureStep > 50.0) {
        temperatureStep = 50.0;
      } else if (temperatureStep < -50.0) {
        temperatureStep = -50.0;
      }

      if (Math.abs(temperatureStep) < 1.0e-3) {
        break;
      }
      temperatureGuess = Math.max(temperatureGuess + temperatureStep, 50.0);
      getThermoSystem().setTemperature(temperatureGuess);
      thermoOps.TPflash();
    }

    if (Math.abs(getThermoSystem().getEntropy() - targetEntropy) > Math.abs(bestResidual)) {
      getThermoSystem().setTemperature(bestTemperature);
      thermoOps.TPflash();
    }
    getThermoSystem().init(3);
  }

  /**
   * Calculate the entropy residual tolerance for compressor entropy flashes.
   *
   * @param targetEntropy target total entropy in J/K
   * @return accepted absolute entropy residual in J/K
   */
  private double getEntropyFlashTolerance(double targetEntropy) {
    return Math.max(MIN_ENTROPY_FLASH_TOLERANCE, Math.abs(targetEntropy) * RELATIVE_ENTROPY_FLASH_TOLERANCE);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    synchronized (operatingPointLock) {
      // The inputs are stored again when the run has finished, so a refused run is always followed by a new calculation
      lastInletComposition = null;
      alternateEfficiency = null;
      DoubleUnaryOperator targetPressureHead = speedReplayHead;
      speedReplayHead = null;
      speedSolveConverged = false;
      speedSolvePressureResidual = Double.NaN;
      double requestedPressure = new neqsim.util.unit.PressureUnit(pressure, pressureUnit).getValue("bara");
      if (!Double.isFinite(requestedPressure) || requestedPressure < 0.0) {
        throw new IllegalArgumentException("The outlet pressure of compressor " + getName()
            + " must be a number above zero, was " + pressure + " " + pressureUnit);
      }
      thermoSystem = inStream.getThermoSystem().clone();
      sanitizeEfficiencyStateForRun();

      isActive(true);

      // Update compressor chart with inlet stream for automatic MW detection
      if (compressorChart != null) {
        compressorChart.setInletStream(inStream);
      }

      if (inStream.getFlowRate("kg/hr") < getMinimumFlow()) {
        isActive(false);
        thermoSystem.setPressure(pressure, pressureUnit);
        getOutletStream().setThermoSystem(thermoSystem);
        clearResultsWithoutFlow();
        finishRun(id);
        return;
      }

      // A finite pressure rise must retain its head even below one microbar; otherwise
      // inversion of a small, nonzero duty encounters a discontinuous zero-head interval.
      if ((pressure == thermoSystem.getPressure(pressureUnit)
          || (!usePolytropicCalc && Math.abs(pressure - thermoSystem.getPressure(pressureUnit)) < 1.0e-6))
          && !compressorChart.isUseCompressorChart()
          && !(useOutTemperature && usePolytropicCalc && isPtcPolytropicMethod(polytropicMethod))) {
        thermoSystem.initProperties();
        inletEnthalpy = thermoSystem.getEnthalpy();
        if (inStream.getThermoSystem().getNumberOfPhases() == 1) {
          double[] properties = null;
          // Match the enthalpy basis used by getTotalWork(), including its existing precedence.
          if (useGERG2008) {
            properties = thermoSystem.getPhase(0).getProperties_GERG2008();
          } else if (useLeachman) {
            properties = thermoSystem.getPhase(0).getProperties_Leachman();
          } else if (useVega) {
            properties = thermoSystem.getPhase(0).getProperties_Vega();
          }
          if (properties != null) {
            inletEnthalpy = properties[7] * thermoSystem.getPhase(0).getNumberOfMolesInPhase();
          }
        }
        outStream.setThermoSystem(getThermoSystem());
        outStream.setCalculationIdentifier(id);
        dH = 0.0;
        polytropicHead = 0.0;
        polytropicFluidHead = 0.0;
        polytropicHeadMeter = 0.0;
        polytropicExponent = 0.0;
        actualCompressionRatio = 1.0;
        finishRun(id);
        return;
      }

      if (isSetEnergyStream()) {
        setPower(getEnergyPort("shaftPower").getPowerMagnitude());
      }

      ThermodynamicOperations thermoOps = new ThermodynamicOperations(getThermoSystem());
      boolean ptcGas = usePolytropicCalc && isPtcPolytropicMethod(polytropicMethod);
      if (ptcGas && (thermoSystem.getNumberOfPhases() != 1 || !thermoSystem.hasPhaseType("gas"))) {
        thermoOps.TPflash();
        PolytropicPerformance.checkedLiquidFraction(thermoSystem, polytropicLiquidMoleFractionLimit);
      }
      boolean gasPropertyInlet = ptcGas || inStream.getThermoSystem().getNumberOfPhases() == 1;
      getThermoSystem().init(2);
      getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);

      // Optimization: disable stability analysis for single-phase inlet gas, where no
      // additional phase can appear during compression. For multi-phase inlets (e.g.
      // gas + aqueous), stability analysis must remain active to maintain the correct
      // phase structure as pressure increases.
      // Also treat phantom phases (beta < 1e-10) as single-phase, otherwise the
      // phantom phase carries non-physical Z values that can seed NaN in
      // PhasePrEos:molarVolumeAnalytical when MPC is left enabled.
      boolean originalMultiPhaseCheck = getThermoSystem().doMultiPhaseCheck();
      int inletPhases = getThermoSystem().getNumberOfPhases();
      int realPhases = 0;
      for (int phaseIdx = 0; phaseIdx < inletPhases; phaseIdx++) {
        if (getThermoSystem().getPhase(phaseIdx).getBeta() > 1.0e-10) {
          realPhases++;
        }
      }
      if (realPhases <= 1 && originalMultiPhaseCheck) {
        getThermoSystem().setMultiPhaseCheck(false);
      }

      double presinn = getThermoSystem().getPressure();
      double hinn = getThermoSystem().getEnthalpy();
      double densInn = getThermoSystem().getDensity();
      double entropy = getThermoSystem().getEntropy();

      if (useEnergyEfficiencyChart()) {
        double flow = getThermoSystem().getFlowRate("m3/hr");
        storePolytropicEfficiency(getCompressorChart().getPolytropicEfficiency(flow, getSpeed()) / 100.0);
      }

      // Apply deposit/fouling degradation (if a deposit model is attached) before the polytropic
      // efficiency is consumed by the head/power calculation below.
      applyDepositDegradation();

      if (useGERG2008 && gasPropertyInlet) {
        double[] gergProps;
        gergProps = propertyPhase().getProperties_GERG2008();
        hinn = gergProps[7] * propertyPhase().getNumberOfMolesInPhase();
        entropy = gergProps[8] * propertyPhase().getNumberOfMolesInPhase();
        densInn = propertyPhase().getDensity_GERG2008();
      }

      if (useLeachman && gasPropertyInlet) {
        double[] LeachmanProps;
        LeachmanProps = propertyPhase().getProperties_Leachman();
        hinn = LeachmanProps[7] * propertyPhase().getNumberOfMolesInPhase();
        entropy = LeachmanProps[8] * propertyPhase().getNumberOfMolesInPhase();
        densInn = propertyPhase().getDensity_Leachman();
      }

      if (useVega && gasPropertyInlet) {
        double[] VegaProps;
        VegaProps = propertyPhase().getProperties_Vega();
        hinn = VegaProps[7] * propertyPhase().getNumberOfMolesInPhase();
        entropy = VegaProps[8] * propertyPhase().getNumberOfMolesInPhase();
        densInn = propertyPhase().getDensity_Vega();
      }

      inletEnthalpy = hinn;
      double chartFlowRatio = 1.0;
      double kappa = 0.0;
      if (useCompressionRatio) {
        double outpres = presinn * compressionRatio;
        if (isSetMaxOutletPressure && outpres > maxOutletPressure) {
          outpres = maxOutletPressure;
        }
        storeCalculatedOutletPressure(outpres, pressureUnit);
      }
      if (isCalcPressureOut()) {
        thermoSystem.getFlowRate("m3/hr");
        double z_inlet = thermoSystem.getZ();
        double MW = thermoSystem.getMolarMass();
        double efficiency = 0.8;
        if (usePolytropicCalc) {
          efficiency = getPolytropicEfficiency();
        } else {
          efficiency = getIsentropicEfficiency();
        }
        polytropicHead = dH / getThermoSystem().getFlowRate("kg/sec") / 1000.0 * efficiency;
        polytropicFluidHead = polytropicHead;
        polytropicHeadMeter = polytropicFluidHead * 1000.0 / ThermodynamicConstantsInterface.gravity;
        double temperature_inlet = thermoSystem.getTemperature();
        if (getCompressorChart().useRealKappa()) {
          kappa = thermoSystem.getGamma();
        } else {
          kappa = thermoSystem.getGamma2();
        }
        double n = 1.0 / (1.0 - (kappa - 1.0) / kappa * 1.0 / (getPolytropicEfficiency()));
        double pressureRatio = Math.pow(
            (polytropicFluidHead * 1000.0
                + (n / (n - 1.0) * z_inlet * ThermodynamicConstantsInterface.R * (temperature_inlet) / MW))
                / (n / (n - 1.0) * z_inlet * ThermodynamicConstantsInterface.R * (temperature_inlet) / MW),
            n / (n - 1.0));
        storeCalculatedOutletPressure(
            chartPressureForHead(polytropicFluidHead, efficiency, pressureRatio * getInletPressure()), "bara");
      }
      if (useOutTemperature) {
        if (usePolytropicCalc && isPtcPolytropicMethod(polytropicMethod)) {
          thermoSystem.setMultiPhaseCheck(originalMultiPhaseCheck);
          thermoSystem.setPressure(pressure, pressureUnit);
          thermoSystem.setTemperature(outTemperature);
          thermoOps.TPflash();
          thermoSystem.initProperties();
          PolytropicPerformance.Result performance = PolytropicPerformance.evaluate(inStream.getThermoSystem(),
              thermoSystem, polytropicMethod, ptcPropertyModel(), polytropicInitialSteps,
              getPolytropicIntegrationTolerance(), polytropicLiquidMoleFractionLimit);
          double efficiency = performance.getEfficiency();
          if (!(efficiency > 0.0 && efficiency <= 1.0 + 1.0e-9)) {
            throw new IllegalStateException(
                "Measured discharge gives a nonphysical polytropic efficiency: " + efficiency);
          }
          storePolytropicEfficiency(efficiency);
          polytropicExponent = performance.getExponent();
          polytropicFluidHead = performance.getHeadJPerKg() / 1000.0;
          polytropicHeadMeter = polytropicFluidHead * 1000.0 / 9.81;
          polytropicHead = compressorChart.isUseCompressorChart() && "meter".equals(compressorChart.getHeadUnit())
              ? polytropicHeadMeter
              : polytropicFluidHead;
          dH = getTotalWork();
          actualCompressionRatio = thermoSystem.getPressure("bara") / presinn;
          outStream.setThermoSystem(thermoSystem);
          finishRun(id);
          return;
        }
        if (useRigorousPolytropicMethod || (usePolytropicCalc && !compressorChart.isUseCompressorChart())) {
          solveEfficiency(outTemperature);
          polytropicHead = getPower() / getThermoSystem().getFlowRate("kg/sec") / 1000.0 * getPolytropicEfficiency();
          polytropicFluidHead = polytropicHead;
          polytropicHeadMeter = polytropicFluidHead * 1000.0 / ThermodynamicConstantsInterface.gravity;
          getThermoSystem().setMultiPhaseCheck(originalMultiPhaseCheck);
          finishRun(id);
          return;
        } else {
          double MW = thermoSystem.getMolarMass();
          thermoSystem.setPressure(getOutletPressure(), pressureUnit);
          runPsFlashForSelectedModel(thermoOps, entropy);
          thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
          double densOutIsentropic = thermoSystem.getDensity("kg/m3");
          double enthalpyOutIsentropic = thermoSystem.getEnthalpy();
          if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
            double[] gergProps;
            gergProps = getThermoSystem().getPhase(0).getProperties_GERG2008();
            densOutIsentropic = getThermoSystem().getPhase(0).getDensity_GERG2008();
            enthalpyOutIsentropic = gergProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
          }
          if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
            double[] LeachmanProps;
            LeachmanProps = getThermoSystem().getPhase(0).getProperties_Leachman();
            densOutIsentropic = getThermoSystem().getPhase(0).getDensity_Leachman();
            enthalpyOutIsentropic = LeachmanProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
          }
          if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
            double[] VegaProps;
            VegaProps = getThermoSystem().getPhase(0).getProperties_Vega();
            densOutIsentropic = getThermoSystem().getPhase(0).getDensity_Vega();
            enthalpyOutIsentropic = VegaProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
          }
          thermoSystem.setTemperature(outTemperature);
          thermoOps.TPflash();
          thermoSystem.init(2);
          thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
          double outEnthalpy = thermoSystem.getEnthalpy();
          double densOut = thermoSystem.getDensity("kg/m3");
          if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
            double[] gergProps;
            gergProps = getThermoSystem().getPhase(0).getProperties_GERG2008();
            outEnthalpy = gergProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            densOut = getThermoSystem().getPhase(0).getDensity_GERG2008();
          }
          if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
            double[] LeachmanProps;
            LeachmanProps = getThermoSystem().getPhase(0).getProperties_Leachman();
            outEnthalpy = LeachmanProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            densOut = getThermoSystem().getPhase(0).getDensity_Leachman();
          }
          if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
            double[] VegaProps;
            VegaProps = getThermoSystem().getPhase(0).getProperties_Vega();
            outEnthalpy = VegaProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            densOut = getThermoSystem().getPhase(0).getDensity_Vega();
          }
          dH = outEnthalpy - inletEnthalpy;
          // System.out.println("total power " +
          // dH/getThermoSystem().getFlowRate("kg/sec"));

          double n = Math.log(getOutletPressure() / presinn) / Math.log(densOut / densInn);
          double CF = (enthalpyOutIsentropic - inletEnthalpy) / thermoSystem.getFlowRate("kg/sec")
              / (n / (n - 1.0) * (getOutletPressure() * 1e5 / densOutIsentropic - presinn * 1e5 / densInn));

          double F1 = thermoSystem.getTotalNumberOfMoles();
          double polytropicPower = F1 * MW * (n / (n - 1.0)) * CF * presinn * 1e5 / densInn
              * (Math.pow((getOutletPressure() / presinn), (n - 1.0) / n) - 1.0);
          // System.out.println("polytropic power " +
          // polytropicPower/getThermoSystem().getFlowRate("kg/sec"));
          storePolytropicEfficiency(polytropicPower / getThermoSystem().getFlowRate("kg/sec")
              / (dH / getThermoSystem().getFlowRate("kg/sec")));
          storeIsentropicEfficiency((enthalpyOutIsentropic - inletEnthalpy) / dH);

          // isentropicEfficiency = (getThermoSystem().getEnthalpy() - hinn) / dH;
          double k = Math.log(getOutletPressure() / presinn) / Math.log(densOutIsentropic / densInn);
          double term1 = Math.pow(getOutletPressure() / presinn, (n - 1.0) / n) - 1.0;
          double term2 = n / (n - 1.0) * (k - 1.0) / k;
          double term3 = Math.pow(getOutletPressure() / presinn, (k - 1.0) / k) - 1.0;
          double polyPow = term1 * term2 / term3 * isentropicEfficiency;
          storePolytropicEfficiency(polyPow);
          polytropicPower = dH * polytropicEfficiency;
          // System.out.println("polytropic eff " + polytropicEfficiency);
          // System.out.println("isentropic eff " + isentropicEfficiency);
          polytropicFluidHead = polytropicPower / getThermoSystem().getFlowRate("kg/sec") / 1000.0;
          polytropicHeadMeter = polytropicFluidHead * 1000.0 / 9.81;
          polytropicHead = polytropicFluidHead;
          if (getCompressorChart().isUseCompressorChart()) {
            if (getCompressorChart().getHeadUnit().equals("meter")) {
              polytropicHead = polytropicHeadMeter;
            } else {
              polytropicHead = polytropicFluidHead;
            }
          }
          getThermoSystem().setMultiPhaseCheck(originalMultiPhaseCheck);
          outStream.setThermoSystem(getThermoSystem());
          finishRun(id);
          return;
        }
      }
      // A chart duty constrains only this run; it must not latch an explicit power input.
      boolean usePowerForOutlet = powerSet;
      if (compressorChart.isUseCompressorChart()) {
        if (solveSpeed) {
          double targetPressure = new neqsim.util.unit.PressureUnit(pressure, pressureUnit).getValue("bara");
          if (!Double.isFinite(targetPressure) || targetPressure <= 0.0) {
            throw new IllegalArgumentException("Speed-solve target pressure must be finite and positive");
          }
          double tolerance = SPEED_SOLVE_PRESSURE_TOLERANCE;
          double minSpeed = getMinimumSpeed(); // Minimum speed for the compressor
          double maxSpeed = getMaximumSpeed(); // Maximum speed for the compressor
          double currentSpeed = getSpeed(); // Initial guess for speed

          // Improve initial guess: if starting speed is far from chart range, use chart
          // reference
          // speed as initial guess to avoid polynomial extrapolation issues
          double chartMinSpeed = getCompressorChart().getMinSpeedCurve();
          double chartMaxSpeed = getCompressorChart().getMaxSpeedCurve();
          double chartRefSpeed = (chartMinSpeed + chartMaxSpeed) / 2.0;
          if (currentSpeed < chartMinSpeed * 0.5 || currentSpeed > chartMaxSpeed * 2.0) {
            currentSpeed = chartRefSpeed;
          }
          if (limitSpeed) {
            currentSpeed = Math.max(minSpeed, Math.min(maxSpeed, currentSpeed));
          }
          double bestSpeed = Double.NaN;
          double bestResidualMagnitude = Double.POSITIVE_INFINITY;
          boolean ptcSpeedSolve = usePolytropicCalc && isPtcPolytropicMethod(polytropicMethod);
          DoubleUnaryOperator targetHead = createTargetHeadFunction(targetPressure, entropy, densInn);
          double previousSpeed = Double.NaN;
          double previousResidual = Double.NaN;

          double maxIterations = 200; // Maximum number of iterations
          double deltaSpeed = 100.0; // Small increment for numerical derivative
          int iteration = 1;

          while (iteration < maxIterations) {
            // Calculate the pressure at the current speed
            double actualFlowRate = thermoSystem.getFlowRate("m3/hr");
            double z_inlet = thermoSystem.getZ();
            double MW = thermoSystem.getMolarMass();
            if (getCompressorChart().useRealKappa()) {
              kappa = thermoSystem.getGamma();
            } else {
              kappa = thermoSystem.getGamma2();
            }

            if (useGERG2008 && gasPropertyInlet) {
              double[] gergProps = propertyPhase().getProperties_GERG2008();
              actualFlowRate *= gergProps[1] / z_inlet;
              kappa = gergProps[14];
              z_inlet = gergProps[1];
            }

            if (useLeachman && gasPropertyInlet) {
              double[] LeachmanProps = propertyPhase().getProperties_Leachman();
              actualFlowRate *= LeachmanProps[1] / z_inlet;
              kappa = LeachmanProps[14];
              z_inlet = LeachmanProps[1];
            }

            if (useVega && gasPropertyInlet) {
              double[] VegaProps = propertyPhase().getProperties_Vega();
              actualFlowRate *= VegaProps[1] / z_inlet;
              kappa = VegaProps[14];
              z_inlet = VegaProps[1];
            }

            // The map sees the gross flow once the embedded anti-surge control recycles gas.
            double netFlow = actualFlowRate;
            actualFlowRate = antiSurgeProtectedFlow(netFlow, currentSpeed);
            if (!Double.isFinite(actualFlowRate)) {
              break;
            }
            double polytropEff = applyInletGuideVaneEfficiency(
                getCompressorChart().getPolytropicEfficiency(actualFlowRate, currentSpeed));
            if (!Double.isFinite(polytropEff) || polytropEff <= 0.0 || polytropEff > 100.0) {
              break;
            }
            storePolytropicEfficiency(polytropEff / 100.0);

            polytropicHead = applyInletGuideVaneHead(
                getCompressorChart().getPolytropicHead(actualFlowRate, currentSpeed));
            double temperature_inlet = thermoSystem.getTemperature();
            double n = 1.0 / (1.0 - (kappa - 1.0) / kappa * 1.0 / (polytropEff / 100.0));
            polytropicFluidHead = (getCompressorChart().getHeadUnit().equals("meter")) ? polytropicHead / 1000.0 * 9.81
                : polytropicHead;
            if (!Double.isFinite(polytropicFluidHead) || polytropicFluidHead < 0.0) {
              break;
            }
            double pressureRatio = Math.pow(
                (polytropicFluidHead * 1000.0
                    + (n / (n - 1.0) * z_inlet * ThermodynamicConstantsInterface.R * (temperature_inlet) / MW))
                    / (n / (n - 1.0) * z_inlet * ThermodynamicConstantsInterface.R * (temperature_inlet) / MW),
                n / (n - 1.0));
            double currentResidual;
            double residualTolerance = tolerance;
            if (targetHead != null) {
              currentResidual = polytropicFluidHead - targetHead.applyAsDouble(polytropEff / 100.0);
              residualTolerance = chartHeadTolerance(polytropicFluidHead);
            } else {
              double currentPressure = thermoSystem.getPressure() * pressureRatio;
              if (!Double.isFinite(currentPressure) || currentPressure <= 0.0) {
                break;
              }
              currentResidual = currentPressure - targetPressure;
            }
            if (!Double.isFinite(currentResidual)) {
              break;
            }
            double residualMagnitude = Math.abs(currentResidual);
            if (residualMagnitude < bestResidualMagnitude) {
              bestResidualMagnitude = residualMagnitude;
              bestSpeed = currentSpeed;
            }

            // Retain an accepted root before attempting another derivative or speed update.
            if (residualMagnitude <= residualTolerance) {
              break;
            }

            // Reuse the slope between accepted thermodynamic trials on a locally improving PTC chart.
            double dResidual_dSpeed = (currentResidual - previousResidual) / (currentSpeed - previousSpeed);
            boolean useSecant = ptcSpeedSolve && !limitSpeed && Double.isFinite(dResidual_dSpeed)
                && dResidual_dSpeed > 1e-6 && residualMagnitude < Math.abs(previousResidual);
            if (!useSecant) {
              // Differentiate the pressure or selected-method head residual with respect to speed.
              // Recycle steps from zero to a finite rate at the surge line, so stay on the current branch.
              double flowDelta = actualFlowRate > netFlow ? antiSurgeProtectedFlow(netFlow, currentSpeed + deltaSpeed)
                  : actualFlowRate;
              double polytropEffDelta = applyInletGuideVaneEfficiency(
                  getCompressorChart().getPolytropicEfficiency(flowDelta, currentSpeed + deltaSpeed));
              double polytropicHeadDelta = applyInletGuideVaneHead(
                  getCompressorChart().getPolytropicHead(flowDelta, currentSpeed + deltaSpeed));
              double nDelta = 1.0 / (1.0 - (kappa - 1.0) / kappa * 1.0 / (polytropEffDelta / 100.0));
              double polytropicFluidHeadDelta = (getCompressorChart().getHeadUnit().equals("meter"))
                  ? polytropicHeadDelta / 1000.0 * 9.81
                  : polytropicHeadDelta;
              if (!Double.isFinite(polytropicFluidHeadDelta) || polytropicFluidHeadDelta < 0.0
                  || !Double.isFinite(polytropEffDelta) || polytropEffDelta <= 0.0 || polytropEffDelta > 100.0) {
                break;
              }
              double pressureRatioDelta = Math.pow((polytropicFluidHeadDelta * 1000.0
                  + (nDelta / (nDelta - 1.0) * z_inlet * ThermodynamicConstantsInterface.R * (temperature_inlet) / MW))
                  / (nDelta / (nDelta - 1.0) * z_inlet * ThermodynamicConstantsInterface.R * (temperature_inlet) / MW),
                  nDelta / (nDelta - 1.0));
              double deltaResidual;
              if (targetHead != null) {
                deltaResidual = polytropicFluidHeadDelta - targetHead.applyAsDouble(polytropEffDelta / 100.0);
              } else {
                deltaResidual = thermoSystem.getPressure() * pressureRatioDelta - targetPressure;
              }

              dResidual_dSpeed = (deltaResidual - currentResidual) / deltaSpeed;
            }
            previousSpeed = currentSpeed;
            previousResidual = currentResidual;
            if (!Double.isFinite(dResidual_dSpeed)) {
              break;
            }

            // Handle case where derivative is too small or wrong sign
            if (Math.abs(dResidual_dSpeed) < 1e-6) {
              // Derivative too small - use a reasonable default based on typical
              // compressor
              // behavior
              // Head and pressure normally increase with speed.
              dResidual_dSpeed = 0.01;
            }

            // Update speed using Newton-Raphson method
            double relaxationFactor = useSecant ? 1.0 : Math.min(0.8, iteration / (iteration + 3.0));

            double speedUpdate = -currentResidual / dResidual_dSpeed;

            // Limit speed update to avoid large oscillations
            double maxSpeedUpdate = Math.max(500.0, 0.2 * currentSpeed);
            if (Math.abs(speedUpdate) > maxSpeedUpdate) {
              speedUpdate = Math.signum(speedUpdate) * maxSpeedUpdate;
            }

            currentSpeed += relaxationFactor * speedUpdate;
            if (currentSpeed < 0) {
              if (minSpeed > 1) {
                currentSpeed = minSpeed;
              } else {
                currentSpeed = getCompressorChart().getMinSpeedCurve();
              }
            }
            if (iteration % 10 == 0 && deltaSpeed > 10) {
              deltaSpeed = deltaSpeed / 2;
            }

            // Check if speed is within bounds
            if (currentSpeed < minSpeed || currentSpeed > maxSpeed) {
              if (limitSpeed) {
                setSpeed(Math.max(minSpeed, Math.min(maxSpeed, currentSpeed)));
                runAtSolvedSpeed(id, targetPressure);
                return;
              }
            }

            iteration++;
          }

          if (!Double.isFinite(bestSpeed)) {
            throw new SpeedSolveException(getName());
          }
          setSpeed(bestSpeed);
          // Keep specialized run implementations on the full fixed-speed replay.
          if (getClass() == Compressor.class) {
            speedReplayHead = targetHead;
          }
          try {
            runAtSolvedSpeed(id, targetPressure);
          } finally {
            speedReplayHead = null;
          }
          return;
        } else {
          double controlledFlow = 0.0;
          int recycleAttempts = 0;
          boolean inSurge;
          do {
            double actualFlowRate = thermoSystem.getFlowRate("m3/hr");
            double z_inlet = thermoSystem.getZ();
            double MW = thermoSystem.getMolarMass();

            if (getCompressorChart().useRealKappa()) {
              kappa = thermoSystem.getGamma();
            } else {
              kappa = thermoSystem.getGamma2();
            }
            if (useGERG2008 && gasPropertyInlet) {
              double[] gergProps;
              gergProps = propertyPhase().getProperties_GERG2008();
              actualFlowRate *= gergProps[1] / z_inlet;
              kappa = gergProps[14];
              z_inlet = gergProps[1];
            }

            if (useLeachman && gasPropertyInlet) {
              double[] LeachmanProps;
              LeachmanProps = propertyPhase().getProperties_Leachman();
              actualFlowRate *= LeachmanProps[1] / z_inlet;
              kappa = LeachmanProps[14];
              z_inlet = LeachmanProps[1];
            }

            if (useVega && gasPropertyInlet) {
              double[] VegaProps;
              VegaProps = propertyPhase().getProperties_Vega();
              actualFlowRate *= VegaProps[1] / z_inlet;
              kappa = VegaProps[14];
              z_inlet = VegaProps[1];
            }

            // The implicit recycle returns at suction conditions. Only the map sees the gross flow.
            // Keep the flashed inlet and its phase inventory intact for head inversion and the PH flash.
            double netFlow = actualFlowRate;
            if (controlledFlow > 0.0) {
              actualFlowRate = controlledFlow;
            }
            double polytropEff = getCompressorChart().getPolytropicEfficiency(actualFlowRate, getSpeed());
            polytropEff = applyInletGuideVaneEfficiency(polytropEff);
            double chartHead = applyInletGuideVaneHead(
                getCompressorChart().getPolytropicHead(actualFlowRate, getSpeed()));
            // Apply the same physical bounds used by the speed solver before the efficiency
            // setter can clamp an invalid map result or a caloric flash consumes its head.
            if (!Double.isFinite(chartHead) || chartHead < 0.0 || !Double.isFinite(polytropEff) || polytropEff <= 0.0
                || polytropEff > 100.0) {
              getThermoSystem().setMultiPhaseCheck(originalMultiPhaseCheck);
              throw new ChartOperatingPointException("Invalid compressor chart operating point for " + getName()
                  + ": flow=" + actualFlowRate + " m3/hr, speed=" + getSpeed() + " rpm, head=" + chartHead + " "
                  + getCompressorChart().getHeadUnit() + ", efficiency=" + polytropEff
                  + " percent; require finite nonnegative head and efficiency in (0, 100]. Check the map flow/speed range.");
            }
            inSurge = getAntiSurge().isActive() && isSurge(chartHead, actualFlowRate);
            if (inSurge) {
              // Surge curves use the native chart head (metres or kJ/kg). Re-evaluate head and efficiency
              // at the protected flow before doing the expensive pressure inversion.
              controlledFlow = getAntiSurge().getSurgeControlFactor()
                  * getCompressorChart().getSurgeCurve().getSurgeFlow(chartHead);
              recycleAttempts++;
              chartFlowRatio = controlledFlow / netFlow;
              if (!Double.isFinite(chartFlowRatio) || controlledFlow <= actualFlowRate || !(netFlow > 0.0)
                  || recycleAttempts > MAX_ANTI_SURGE_FLOW_ATTEMPTS) {
                getThermoSystem().setMultiPhaseCheck(originalMultiPhaseCheck);
                throw new ChartOperatingPointException("Cannot establish anti-surge flow for " + getName() + " at "
                    + actualFlowRate + " m3/hr. Check the surge curve and control factor.");
              }
              continue;
            }
            if (getAntiSurge().isActive()) {
              getAntiSurge().setCurrentSurgeFraction(chartFlowRatio - 1.0);
            }
            storePolytropicEfficiency(polytropEff / 100.0);
            polytropicHead = chartHead;
            double temperature_inlet = thermoSystem.getTemperature();
            double n = 1.0 / (1.0 - (kappa - 1.0) / kappa * 1.0 / (polytropEff / 100.0));
            polytropicExponent = usePolytropicCalc && !"ideal_inlet_properties".equals(polytropicMethod) ? 0.0 : n;
            if (getCompressorChart().getHeadUnit().equals("meter")) {
              polytropicFluidHead = polytropicHead / 1000.0 * 9.81;
              polytropicHeadMeter = polytropicHead;
            } else {
              polytropicFluidHead = polytropicHead;
              polytropicHeadMeter = polytropicHead * 1000.0 / 9.81;
            }
            double pressureRatio = Math.pow(
                (polytropicFluidHead * 1000.0
                    + (n / (n - 1.0) * z_inlet * ThermodynamicConstantsInterface.R * (temperature_inlet) / MW))
                    / (n / (n - 1.0) * z_inlet * ThermodynamicConstantsInterface.R * (temperature_inlet) / MW),
                n / (n - 1.0));
            // Recheck the selected speed's actual map head and efficiency at the pressure target before
            // accepting it. A missed target still needs the fixed-speed pressure inversion.
            double headTolerance = chartHeadTolerance(polytropicFluidHead);
            boolean targetMatchesHead = targetPressureHead != null && !useCompressionRatio && !getAntiSurge().isActive()
                && pressure - presinn > 1.0e-7 * presinn && Math.abs(
                    targetPressureHead.applyAsDouble(getPolytropicEfficiency()) - polytropicFluidHead) <= headTolerance;
            if (!targetMatchesHead) {
              storeCalculatedOutletPressure(chartPressureForHead(polytropicFluidHead, polytropEff / 100.0,
                  thermoSystem.getPressure() * pressureRatio), "bara");
            }
          } while (inSurge);
          usePowerForOutlet = true;
          dH = polytropicFluidHead * 1000.0 * thermoSystem.getMolarMass() / getPolytropicEfficiency()
              * thermoSystem.getTotalNumberOfMoles();
        }
      }

      boolean reportGasPath = !usePowerForOutlet && !compressorChart.isUseCompressorChart() && !useGERG2008
          && !useLeachman && !useVega && thermoSystem.getNumberOfPhases() == 1 && thermoSystem.hasPhaseType("gas");
      Double wetInletEntropy = !reportGasPath && !usePowerForOutlet && !compressorChart.isUseCompressorChart()
          && !useGERG2008 && !useLeachman && !useVega ? thermoSystem.getEntropy() : null;
      double idealWork = 0.0;
      double idealPVRatio = Double.NaN;
      double inletPV = reportGasPath && !usePolytropicCalc ? presinn * thermoSystem.getVolume() : Double.NaN;
      if (usePolytropicCalc) {
        double pressureRise = new neqsim.util.unit.PressureUnit(pressure, pressureUnit).getValue("bara") - presinn;
        // The differential work avoids subtracting almost equal isentropic enthalpies.
        // Scale by efficiency so that the associated temperature perturbation also remains small.
        boolean differentialStep = pressureRise > 0.0 && pressureRise <= 1.0e-7 * presinn * polytropicEfficiency;
        if (differentialStep) {
          double differentialWork = usePowerForOutlet ? dH
              : thermoSystem.getFlowRate("kg/sec") * 1.0e5 * pressureRise / densInn / polytropicEfficiency;
          double temperatureRise = differentialPolytropicTemperatureRise(pressureRise, differentialWork);
          double relativeVolumeChange = Math
              .abs((thermoSystem.getdVdPtn() * pressureRise + thermoSystem.getdVdTpn() * temperatureRise)
                  / thermoSystem.getVolume());
          double head = differentialWork * polytropicEfficiency / thermoSystem.getFlowRate("kg/sec") / 1000.0;
          // Reserve a decade below the head solve tolerance for the local first-order error.
          differentialStep = Double.isFinite(temperatureRise) && Double.isFinite(relativeVolumeChange)
              && 0.5 * Math.abs(head) * relativeVolumeChange <= 1.0e-9;
          if (differentialStep) {
            dH = differentialWork;
            thermoSystem.setTemperature(thermoSystem.getTemperature() + temperatureRise);
          }
        }
        if (usePowerForOutlet || differentialStep) {
          double hout = hinn + dH;
          thermoSystem.setPressure(pressure, pressureUnit);
          thermoOps = new ThermodynamicOperations(getThermoSystem());
          if (differentialStep && gasPropertyInlet && (useGERG2008 || useLeachman || useVega)) {
            // Retain the differential seed on the selected enthalpy basis rather than first
            // solving an unrelated cubic-EOS enthalpy target at an almost unchanged pressure.
            if (useVega) {
              thermoOps.PHflashVega(hout);
            } else if (useLeachman) {
              thermoOps.PHflashLeachman(hout);
            } else {
              thermoOps.PHflashGERG2008(hout);
            }
          } else {
            runPHflashWithNaNRetry(thermoOps, hout);
            if (useGERG2008 && gasPropertyInlet) {
              thermoOps.PHflashGERG2008(hout);
            }
            if (useLeachman && gasPropertyInlet) {
              thermoOps.PHflashLeachman(hout);
            }
            if (useVega && gasPropertyInlet) {
              thermoOps.PHflashVega(hout);
            }
            if (differentialStep && !(gasPropertyInlet && (useGERG2008 || useLeachman || useVega))) {
              refineDifferentialEnthalpy(thermoOps, hout);
            }
          }
        } else {
          if (isPtcPolytropicMethod(polytropicMethod)) {
            double pressureBara = new neqsim.util.unit.PressureUnit(pressure, pressureUnit).getValue("bara");
            thermoSystem.setMultiPhaseCheck(originalMultiPhaseCheck);
            double dischargeTemperature = PolytropicPerformance.dischargeTemperature(thermoSystem, pressureBara,
                polytropicEfficiency, polytropicMethod, ptcPropertyModel(), polytropicInitialSteps,
                getPolytropicIntegrationTolerance(), polytropicLiquidMoleFractionLimit);
            thermoSystem.setPressure(pressureBara);
            thermoSystem.setTemperature(dischargeTemperature);
            thermoOps.TPflash();
            thermoSystem.init(2);
            dH = getTotalWork();
          } else if (polytropicMethod.equals("ideal_inlet_properties")) {
            dH = idealInletPolytropicHead(getOutletPressure(), polytropicEfficiency) * 1000.0
                * thermoSystem.getFlowRate("kg/sec") / polytropicEfficiency;
            thermoSystem.setPressure(getOutletPressure(), pressureUnit);
            double hout = hinn + dH;
            runPHflashWithNaNRetry(thermoOps, hout);
            if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              thermoOps.PHflashGERG2008(hout);
            }
            if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              thermoOps.PHflashLeachman(hout);
            }
            if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              thermoOps.PHflashVega(hout);
            }
          } else if (polytropicMethod.equals("detailed")) {
            // The stepwise path changes entropy at every step. Its last PS step is not the overall ideal work.
            if (reportGasPath && pressureRise > 0.0) {
              idealWork = overallIsentropicWork(entropy, presinn + pressureRise);
            }
            int numbersteps = numberOfCompressorCalcSteps;
            double dp = (pressure - getThermoSystem().getPressure()) / (1.0 * numbersteps);
            for (int i = 0; i < numbersteps; i++) {
              entropy = getThermoSystem().getEntropy();
              hinn = getThermoSystem().getEnthalpy();
              if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
                double[] gergProps;
                gergProps = getThermoSystem().getPhase(0).getProperties_GERG2008();
                hinn = gergProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
                entropy = gergProps[8] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
              }
              if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
                double[] LeachmanProps;
                LeachmanProps = getThermoSystem().getPhase(0).getProperties_Leachman();
                hinn = LeachmanProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
                entropy = LeachmanProps[8] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
              }
              if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
                double[] VegaProps;
                VegaProps = getThermoSystem().getPhase(0).getProperties_Vega();
                hinn = VegaProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
                entropy = VegaProps[8] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
              }
              getThermoSystem().setPressure(getThermoSystem().getPressure() + dp, pressureUnit);
              thermoOps = new ThermodynamicOperations(getThermoSystem());
              runPsFlashForSelectedModel(thermoOps, entropy);
              double newEnt = getThermoSystem().getEnthalpy();
              if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
                double[] gergProps;
                gergProps = getThermoSystem().getPhase(0).getProperties_GERG2008();
                newEnt = gergProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
              }
              if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
                double[] LeachmanProps;
                LeachmanProps = getThermoSystem().getPhase(0).getProperties_Leachman();
                newEnt = LeachmanProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
              }
              if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
                double[] VegaProps;
                VegaProps = getThermoSystem().getPhase(0).getProperties_Vega();
                newEnt = VegaProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
              }
              double hout = hinn + (newEnt - hinn) / polytropicEfficiency;
              runPHflashWithNaNRetry(thermoOps, hout);
              if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
                thermoOps.PHflashGERG2008(hout);
              }
              if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
                thermoOps.PHflashLeachman(hout);
              }
              if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
                thermoOps.PHflashVega(hout);
              }
              if (propertyProfile.isActive()) {
                propertyProfile.addFluid(thermoSystem.clone());
              }
            }
          } else if (polytropicMethod.equals("schultz")) {
            double schultzX = thermoSystem.getTemperature() / thermoSystem.getVolume() * thermoSystem.getdVdTpn() - 1.0;
            double schultzY = -thermoSystem.getPressure() / thermoSystem.getVolume() * thermoSystem.getdVdPtn();
            thermoSystem.setPressure(getOutletPressure(), pressureUnit);
            runPsFlashForSelectedModel(thermoOps, entropy);
            thermoSystem.initProperties();
            double densOutIsentropic = thermoSystem.getDensity("kg/m3");
            double enthalpyOutIsentropic = thermoSystem.getEnthalpy();
            if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              double[] gergProps;
              gergProps = getThermoSystem().getPhase(0).getProperties_GERG2008();
              densOutIsentropic = getThermoSystem().getPhase(0).getDensity_GERG2008();
              enthalpyOutIsentropic = gergProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            }
            if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              double[] LeachmanProps;
              LeachmanProps = getThermoSystem().getPhase(0).getProperties_Leachman();
              densOutIsentropic = getThermoSystem().getPhase(0).getDensity_Leachman();
              enthalpyOutIsentropic = LeachmanProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            }
            if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              double[] VegaProps;
              VegaProps = getThermoSystem().getPhase(0).getProperties_Vega();
              densOutIsentropic = getThermoSystem().getPhase(0).getDensity_Vega();
              enthalpyOutIsentropic = VegaProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            }
            idealWork = enthalpyOutIsentropic - inletEnthalpy;
            double isenthalpicvolumeexponent = Math.log(getOutletPressure() / presinn)
                / Math.log(densOutIsentropic / densInn);
            double nV = (1.0 + schultzX) / (1.0 / isenthalpicvolumeexponent * (1.0 / polytropicEfficiency + schultzX)
                - schultzY * (1.0 / polytropicEfficiency - 1.0));
            polytropicExponent = nV;
            double term = nV / (nV - 1.0);
            double term2 = 1e5 * (getOutletPressure() / densOutIsentropic - presinn / densInn);
            double term3 = isenthalpicvolumeexponent / (isenthalpicvolumeexponent - 1.0);
            double CF = (enthalpyOutIsentropic - inletEnthalpy) / (term2 * term3);
            dH = term * CF * 1e5 * presinn / densInn * (Math.pow(getOutletPressure() / presinn, 1.0 / term) - 1.0)
                / polytropicEfficiency;
            double hout = hinn + dH;
            thermoOps = new ThermodynamicOperations(getThermoSystem());
            runPHflashWithNaNRetry(thermoOps, hout);
            if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              thermoOps.PHflashGERG2008(hout);
            }
            if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              thermoOps.PHflashLeachman(hout);
            }
            if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              thermoOps.PHflashVega(hout);
            }
          } else {
            thermoSystem.setPressure(getOutletPressure(), pressureUnit);
            runPsFlashForSelectedModel(thermoOps, entropy);
            thermoSystem.initProperties();
            double densOutIsentropic = thermoSystem.getDensity("kg/m3");
            double enthalpyOutIsentropic = thermoSystem.getEnthalpy();
            if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              double[] gergProps;
              gergProps = getThermoSystem().getPhase(0).getProperties_GERG2008();
              densOutIsentropic = getThermoSystem().getPhase(0).getDensity_GERG2008();
              enthalpyOutIsentropic = gergProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            }
            if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              double[] LeachmanProps;
              LeachmanProps = getThermoSystem().getPhase(0).getProperties_Leachman();
              densOutIsentropic = getThermoSystem().getPhase(0).getDensity_Leachman();
              enthalpyOutIsentropic = LeachmanProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            }
            if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              double[] VegaProps;
              VegaProps = getThermoSystem().getPhase(0).getProperties_Vega();
              densOutIsentropic = getThermoSystem().getPhase(0).getDensity_Vega();
              enthalpyOutIsentropic = VegaProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            }
            idealWork = enthalpyOutIsentropic - inletEnthalpy;
            double isenthalpicvolumeexponent = Math.log(getOutletPressure() / presinn)
                / Math.log(densOutIsentropic / densInn);
            // Calculate polytropic exponent from isentropic exponent and efficiency
            // n_poly = k_s / (1 - (k_s - 1) / k_s * (1 - eta_poly))
            // Simplified: use isenthalpicvolumeexponent as base
            polytropicExponent = isenthalpicvolumeexponent
                / (1.0 - (isenthalpicvolumeexponent - 1.0) / isenthalpicvolumeexponent * (1.0 - polytropicEfficiency));
            double term = isenthalpicvolumeexponent / (isenthalpicvolumeexponent - 1.0) * (polytropicEfficiency);
            double term2 = 1e5 * (getOutletPressure() / densOutIsentropic - presinn / densInn);
            double CF = (enthalpyOutIsentropic - inletEnthalpy) / (term * term2);
            dH = term * CF * 1e5 * presinn / densInn * (Math.pow(getOutletPressure() / presinn, 1.0 / term) - 1.0);
            double hout = hinn + dH;
            thermoOps = new ThermodynamicOperations(getThermoSystem());
            runPHflashWithNaNRetry(thermoOps, hout);
            if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              thermoOps.PHflashGERG2008(hout);
            }
            if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              thermoOps.PHflashLeachman(hout);
            }
            if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
              thermoOps.PHflashVega(hout);
            }
          }
        }
      } else {
        getThermoSystem().setPressure(pressure, pressureUnit);
        // System.out.println("entropy inn.." + entropy);
        thermoOps = new ThermodynamicOperations(getThermoSystem());
        runPsFlashForSelectedModel(thermoOps, entropy);
        // double densOutIdeal = getThermoSystem().getDensity();
        double newEnt = getThermoSystem().getEnthalpy();
        if (!usePowerForOutlet) {
          dH = (getThermoSystem().getEnthalpy() - hinn) / isentropicEfficiency;
          if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
            double[] gergProps;
            gergProps = getThermoSystem().getPhase(0).getProperties_GERG2008();
            newEnt = gergProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            dH = (newEnt - hinn) / isentropicEfficiency;
          }
          if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
            double[] LeachmanProps;
            LeachmanProps = getThermoSystem().getPhase(0).getProperties_Leachman();
            newEnt = LeachmanProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            dH = (newEnt - hinn) / isentropicEfficiency;
          }
          if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
            double[] VegaProps;
            VegaProps = getThermoSystem().getPhase(0).getProperties_Vega();
            newEnt = VegaProps[7] * getThermoSystem().getPhase(0).getNumberOfMolesInPhase();
            dH = (newEnt - hinn) / isentropicEfficiency;
          }
        }
        double hout = hinn + dH;
        storeIsentropicEfficiency((newEnt - hinn) / dH);
        if (reportGasPath && thermoSystem.getPressure() > presinn && thermoSystem.getNumberOfPhases() == 1
            && thermoSystem.hasPhaseType("gas")) {
          idealWork = newEnt - hinn;
          idealPVRatio = thermoSystem.getPressure() * thermoSystem.getVolume() / inletPV;
        } else {
          storePolytropicEfficiency(getIsentropicEfficiency());
        }
        dH = hout - hinn;
        thermoOps = new ThermodynamicOperations(getThermoSystem());
        runPHflashWithNaNRetry(thermoOps, hout);
        if (useGERG2008 && inStream.getThermoSystem().getNumberOfPhases() == 1) {
          thermoOps.PHflashGERG2008(hout);
        }
        if (useLeachman && inStream.getThermoSystem().getNumberOfPhases() == 1) {
          thermoOps.PHflashLeachman(hout);
        }
        if (useVega && inStream.getThermoSystem().getNumberOfPhases() == 1) {
          thermoOps.PHflashVega(hout);
        }
      }
      // The flash used net flow. The shaft port carries gross duty, just as getTotalWork() includes
      // the recycle fraction. Specific head below is per kg passing through the impeller.
      if (chartFlowRatio > 1.0) {
        dH *= chartFlowRatio;
      }

      // Restore original multiPhaseCheck setting
      getThermoSystem().setMultiPhaseCheck(originalMultiPhaseCheck);

      thermoSystem.initProperties();
      outStream.setThermoSystem(getThermoSystem());

      double actualWork = getPower();
      if (reportGasPath && (idealWork > 0.0 || Double.isNaN(idealWork)) && actualWork > 0.0
          && thermoSystem.getNumberOfPhases() == 1 && thermoSystem.hasPhaseType("gas")) {
        double result = idealWork / actualWork;
        if (!usePolytropicCalc) {
          double actualPVRatio = thermoSystem.getPressure() * thermoSystem.getVolume() / inletPV;
          result *= meanPVRatio(actualPVRatio) / meanPVRatio(idealPVRatio);
        }
        // Independent PS and PH solves can differ slightly at unit efficiency. Do not hide larger violations.
        alternateEfficiency = result > 0.0 && result <= 1.0 + 1e-7 ? Math.min(result, 1.0) : Double.NaN;
      } else if (usePolytropicCalc && wetInletEntropy != null && actualWork > 0.0) {
        double result = overallIsentropicWork(wetInletEntropy, thermoSystem.getPressure()) / actualWork;
        alternateEfficiency = result > 0.0 && result <= 1.0 + 1e-6 ? Math.min(result, 1.0) : Double.NaN;
      }
      polytropicFluidHead = actualWork / (chartFlowRatio * getThermoSystem().getFlowRate("kg/sec")) / 1000.0
          * getPolytropicEfficiency();
      polytropicHeadMeter = polytropicFluidHead * 1000.0 / 9.81;
      actualCompressionRatio = getThermoSystem().getPressure("bara") / presinn;
      // A chart has its own head unit. All chart-free paths report the computed fluid head in kJ/kg.
      if (!compressorChart.isUseCompressorChart()) {
        polytropicHead = polytropicFluidHead;
      }

      // Calculate polytropic exponent from actual compression process if not already
      // set
      // n = ln(P2/P1) / ln(rho2/rho1) - polytropic volume exponent
      if (polytropicExponent == 0 || !getCompressorChart().isUseCompressorChart()) {
        // The PTC endpoint exponent uses the same EOS volumes as Z along the path.
        double densOut = usePolytropicCalc && isPtcPolytropicMethod(polytropicMethod) ? getThermoSystem().getDensity()
            : getThermoSystem().getDensity("kg/m3");
        if (useGERG2008 && getThermoSystem().getNumberOfPhases() == 1) {
          densOut = getThermoSystem().getPhase(0).getDensity_GERG2008();
        } else if (useLeachman && getThermoSystem().getNumberOfPhases() == 1) {
          densOut = getThermoSystem().getPhase(0).getDensity_Leachman();
        } else if (useVega && getThermoSystem().getNumberOfPhases() == 1) {
          densOut = getThermoSystem().getPhase(0).getDensity_Vega();
        }
        double pressureRatioCalc = actualCompressionRatio;
        double densityRatio = densOut / densInn;
        if (pressureRatioCalc > 1.0 && densityRatio > 1.0) {
          polytropicExponent = Math.log(pressureRatioCalc) / Math.log(densityRatio);
        }
      }

      finishRun(id);

      // Evaluate capacity constraints after run and log warnings for violated constraints
      evaluateCapacityConstraints();
    }
  }

  /**
   * Evaluate the full pressure rise at the original entropy without changing the detailed path.
   *
   * @param entropy inlet entropy in J/K
   * @param dischargePressure discharge pressure in bara
   * @return ideal enthalpy rise in J, or NaN if unavailable
   */
  private double overallIsentropicWork(double entropy, double dischargePressure) {
    try {
      SystemInterface ideal = thermoSystem.clone();
      ideal.setPressure(dischargePressure);
      new ThermodynamicOperations(ideal).PSflash(entropy);
      ideal.init(2);
      double work = ideal.getEnthalpy() - inletEnthalpy;
      return work > 0.0 && Double.isFinite(work) ? work : Double.NaN;
    } catch (RuntimeException ex) {
      logger.debug("Cannot evaluate isentropic reference for {}", getName(), ex);
      return Double.NaN;
    }
  }

  /**
   * Logarithmic mean of inlet and discharge PV divided by inlet PV. The common pressure ratio cancels between the
   * actual and ideal paths in the Schultz head correction.
   *
   * @param ratio discharge PV divided by inlet PV on a common molar basis
   * @return dimensionless logarithmic mean, including its limit at unity
   */
  private static double meanPVRatio(double ratio) {
    double change = ratio - 1.0;
    return Math.abs(change) < 1e-8 ? 1.0 + 0.5 * change : change / Math.log1p(change);
  }

  /**
   * Seeds a very small compression step from the enthalpy differential. The subsequent selected-model PH flash still
   * closes the outlet energy and phase equilibrium; the frozen-phase derivatives here are only an initial guess.
   *
   * @param pressureRise positive absolute pressure increment in bar
   * @param power compression duty in W
   * @return initial temperature increment in K
   */
  private double differentialPolytropicTemperatureRise(double pressureRise, double power) {
    double temperatureRise = (power
        + pressureRise * (thermoSystem.getTemperature() * thermoSystem.getdVdTpn() - thermoSystem.getVolume()))
        / thermoSystem.getCp();
    if (inStream.getThermoSystem().getNumberOfPhases() == 1) {
      double[] properties = null;
      if (useGERG2008) {
        properties = thermoSystem.getPhase(0).getProperties_GERG2008();
      }
      if (useLeachman) {
        properties = thermoSystem.getPhase(0).getProperties_Leachman();
      }
      if (useVega) {
        properties = thermoSystem.getPhase(0).getProperties_Vega();
      }
      if (properties != null) {
        double heatCapacity = properties[10] * thermoSystem.getPhase(0).getNumberOfMolesInPhase();
        temperatureRise = power / heatCapacity + 100.0 * properties[13] * pressureRise;
      }
    }
    return temperatureRise;
  }

  /**
   * Refines a differential EOS compression step when the PH flash's total-enthalpy tolerance cannot resolve its duty.
   * Each temperature correction is followed by a TP flash, so phase fractions and compositions remain equilibrated. A
   * secant slope accounts for latent heat after the first heat-capacity estimate. Ordinary steps and selected-model
   * single-phase PH flashes retain their existing convergence behavior.
   *
   * @param thermoOps thermodynamic operations bound to the compressor fluid
   * @param targetEnthalpy requested total outlet enthalpy in J
   * @throws IllegalStateException if the differential energy balance cannot be resolved
   */
  private void refineDifferentialEnthalpy(ThermodynamicOperations thermoOps, double targetEnthalpy) {
    double tolerance = Math.max(16.0 * Math.ulp(Math.max(Math.abs(inletEnthalpy), Math.abs(targetEnthalpy))),
        1.0e-8 * Math.abs(targetEnthalpy - inletEnthalpy));
    double previousTemperature = Double.NaN;
    double previousResidual = Double.NaN;
    for (int iteration = 0; iteration < 10; iteration++) {
      thermoSystem.init(2);
      double residual = thermoSystem.getEnthalpy() - targetEnthalpy;
      if (Math.abs(residual) <= tolerance) {
        return;
      }
      double temperature = thermoSystem.getTemperature();
      double derivative = thermoSystem.getCp();
      if (temperature != previousTemperature && Double.isFinite(previousResidual)) {
        double secantDerivative = (residual - previousResidual) / (temperature - previousTemperature);
        if (Double.isFinite(secantDerivative) && secantDerivative > 0.0) {
          derivative = secantDerivative;
        }
      }
      if (!Double.isFinite(residual) || !Double.isFinite(derivative) || derivative <= 0.0) {
        break;
      }
      double correctedTemperature = temperature - residual / derivative;
      if (!Double.isFinite(correctedTemperature) || correctedTemperature <= 0.0
          || correctedTemperature == temperature) {
        break;
      }
      previousTemperature = temperature;
      previousResidual = residual;
      thermoSystem.setTemperature(correctedTemperature);
      boolean previousWarmStart = neqsim.thermo.ThermodynamicModelSettings.isUseWarmStartKValues();
      try {
        neqsim.thermo.ThermodynamicModelSettings
            .setUseWarmStartKValues(neqsim.thermo.ThermodynamicModelSettings.isInnerFlashWarmStartSafe(thermoSystem));
        thermoOps.TPflash();
      } finally {
        neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(previousWarmStart);
      }
    }
    throw new IllegalStateException("Differential compressor energy balance did not converge for " + getName());
  }

  /**
   * Inverts the selected chart-free polytropic calculation without changing the live inlet or chart. The historical
   * inlet-property pressure is only an initial bracket estimate. The same forward calculation therefore defines chart
   * head, power and discharge temperature.
   *
   * @param head chart head in kJ/kg
   * @param efficiency chart efficiency as a fraction
   * @param idealPressure inlet-property pressure estimate in bara
   * @return outlet pressure in bara
   * @throws IllegalStateException if no finite, converged head-pressure relation is found
   */
  private double chartPressureForHead(double head, double efficiency, double idealPressure) {
    if (!usePolytropicCalc || "ideal_inlet_properties".equals(polytropicMethod)) {
      return idealPressure;
    }
    if (!Double.isFinite(head) || head < 0.0 || !Double.isFinite(efficiency) || efficiency <= 0.0 || efficiency > 1.0) {
      return Double.NaN;
    }
    double inletPressure = thermoSystem.getPressure("bara");
    if (head == 0.0) {
      return inletPressure;
    }
    Compressor reference = createPolytropicReference();
    reference.storePolytropicEfficiency(efficiency);
    double lower = 0.0;
    double lowerResidual = -head;
    double upper = Double.isFinite(idealPressure) && idealPressure > inletPressure
        ? Math.log(idealPressure / inletPressure)
        : Math.log(2.0);
    // Scale convergence to the requested head: an absolute 1e-8 kJ/kg tolerance can
    // accept a sizeable relative error for sub-watt compressor duties.
    double tolerance = chartHeadTolerance(head);
    double upperResidual = polytropicHeadResidual(reference, inletPressure * Math.exp(upper), head);
    for (int expansion = 0; upperResidual < 0.0 && expansion < 12; expansion++) {
      lower = upper;
      lowerResidual = upperResidual;
      upper *= 2.0;
      upperResidual = polytropicHeadResidual(reference, inletPressure * Math.exp(upper), head);
    }
    if (Math.abs(upperResidual) <= tolerance) {
      return inletPressure * Math.exp(upper);
    }
    if (upperResidual < 0.0) {
      throw new IllegalStateException("Cannot bracket compressor chart head for " + getName());
    }
    for (int iteration = 0; iteration < 72; iteration++) {
      // Interpolate within the bracket to avoid repeated expensive caloric flashes.
      // Periodic bisection prevents false-position stagnation on strongly curved residuals.
      // Retain the full sixty-step bisection budget after twelve accelerated trials.
      double trial = upper - upperResidual * (upper - lower) / (upperResidual - lowerResidual);
      if (iteration >= 12 || !Double.isFinite(trial) || trial <= lower || trial >= upper || iteration % 5 == 4) {
        trial = 0.5 * (lower + upper);
      }
      double trialPressure = inletPressure * Math.exp(trial);
      double residual = polytropicHeadResidual(reference, trialPressure, head);
      if (Math.abs(residual) <= tolerance) {
        return trialPressure;
      }
      if (residual < 0.0) {
        lower = trial;
        lowerResidual = residual;
      } else {
        upper = trial;
        upperResidual = residual;
      }
    }
    throw new IllegalStateException("Compressor chart head-pressure solve did not converge for " + getName());
  }

  /**
   * Returns the residual tolerance shared by chart pressure inversion and speed replay.
   *
   * @param head requested chart head in kJ/kg
   * @return accepted head residual in kJ/kg
   */
  private static double chartHeadTolerance(double head) {
    return Math.max(1.0e-12, 1.0e-8 * head);
  }

  /**
   * Creates an isolated chart-free evaluator with this compressor's polytropic and property models.
   *
   * @return pressure-specified polytropic reference compressor
   */
  private Compressor createPolytropicReference() {
    SystemInterface referenceFluid = thermoSystem.clone();
    if (isPtcPolytropicMethod(polytropicMethod)) {
      referenceFluid.setMultiPhaseCheck(inStream.getThermoSystem().doMultiPhaseCheck());
    }
    Stream referenceInlet = new Stream(getName() + " polytropic reference inlet", referenceFluid);
    return newPolytropicReference(referenceInlet);
  }

  /**
   * Builds a separate compressor with the selected caloric and integration settings.
   *
   * @param referenceInlet inlet read by the reference compressor
   * @return isolated calculation unit
   */
  private Compressor newPolytropicReference(StreamInterface referenceInlet) {
    Compressor reference = new Compressor(getName() + " polytropic reference", referenceInlet);
    reference.setUsePolytropicCalc(true);
    reference.setPolytropicMethod(polytropicMethod);
    reference.setNumberOfCompressorCalcSteps(numberOfCompressorCalcSteps);
    reference.setPolytropicInitialSteps(polytropicInitialSteps);
    reference.setPolytropicLiquidMoleFractionLimit(polytropicLiquidMoleFractionLimit);
    reference.setPolytropicIntegrationTolerance(getPolytropicIntegrationTolerance());
    reference.setUseGERG2008(useGERG2008);
    reference.setUseLeachman(useLeachman);
    reference.setUseVega(useVega);
    return reference;
  }

  /**
   * Creates the exact head relation for one target pressure. The replay and derivative can revisit an efficiency, so
   * each distinct efficiency needs at most one reference run during this speed solve.
   *
   * @param pressureBara target discharge pressure in bara
   * @param entropy inlet entropy in J/K
   * @param inletDensity inlet density in kg/m3
   * @return head in kJ/kg as a function of efficiency, or null for the inlet-property pressure relation
   */
  private DoubleUnaryOperator createTargetHeadFunction(double pressureBara, double entropy, double inletDensity) {
    if (!usePolytropicCalc || "ideal_inlet_properties".equals(polytropicMethod)) {
      return null;
    }
    if ("schultz".equals(polytropicMethod) && pressureBara > thermoSystem.getPressure("bara") + 1.0e-6) {
      return createSchultzHeadFunction(pressureBara, entropy, inletDensity);
    }
    Compressor reference = createPolytropicReference();
    Map<Double, Double> heads = new LinkedHashMap<>();
    return efficiency -> heads.computeIfAbsent(efficiency, trialEfficiency -> {
      reference.storePolytropicEfficiency(trialEfficiency);
      return polytropicHeadResidual(reference, pressureBara, 0.0);
    });
  }

  /**
   * Builds the Schultz head relation for a fixed discharge pressure. The isentropic endpoint does not depend on
   * polytropic efficiency, so one pressure-entropy flash supplies every efficiency trial in a speed solve. The accepted
   * speed is replayed through the chart calculation with the same head residual check as fixed-speed inversion.
   *
   * @param outletPressure requested absolute discharge pressure in bara
   * @param entropy selected-model inlet entropy in J/K
   * @param inletDensity selected-model inlet density in kg/m3
   * @return polytropic head in kJ/kg as a function of fractional efficiency
   */
  private DoubleUnaryOperator createSchultzHeadFunction(double outletPressure, double entropy, double inletDensity) {
    double inletPressure = thermoSystem.getPressure("bara");
    double schultzX = thermoSystem.getTemperature() / thermoSystem.getVolume() * thermoSystem.getdVdTpn() - 1.0;
    double schultzY = -inletPressure / thermoSystem.getVolume() * thermoSystem.getdVdPtn();
    Compressor reference = createPolytropicReference();
    reference.thermoSystem = reference.inStream.getThermoSystem().clone();
    reference.thermoSystem.setPressure(outletPressure, "bara");
    reference.runPsFlashForSelectedModel(new ThermodynamicOperations(reference.thermoSystem), entropy);
    reference.thermoSystem.initProperties();
    double isentropicDensity = reference.thermoSystem.getDensity("kg/m3");
    double isentropicEnthalpy = reference.thermoSystem.getEnthalpy();
    if (inStream.getThermoSystem().getNumberOfPhases() == 1) {
      if (useGERG2008) {
        double[] properties = reference.thermoSystem.getPhase(0).getProperties_GERG2008();
        isentropicDensity = reference.thermoSystem.getPhase(0).getDensity_GERG2008();
        isentropicEnthalpy = properties[7] * reference.thermoSystem.getPhase(0).getNumberOfMolesInPhase();
      }
      if (useLeachman) {
        double[] properties = reference.thermoSystem.getPhase(0).getProperties_Leachman();
        isentropicDensity = reference.thermoSystem.getPhase(0).getDensity_Leachman();
        isentropicEnthalpy = properties[7] * reference.thermoSystem.getPhase(0).getNumberOfMolesInPhase();
      }
      if (useVega) {
        double[] properties = reference.thermoSystem.getPhase(0).getProperties_Vega();
        isentropicDensity = reference.thermoSystem.getPhase(0).getDensity_Vega();
        isentropicEnthalpy = properties[7] * reference.thermoSystem.getPhase(0).getNumberOfMolesInPhase();
      }
    }
    double pressureRatio = outletPressure / inletPressure;
    double isentropicExponent = Math.log(pressureRatio) / Math.log(isentropicDensity / inletDensity);
    double correctionFactor = (isentropicEnthalpy - inletEnthalpy)
        / (1.0e5 * (outletPressure / isentropicDensity - inletPressure / inletDensity) * isentropicExponent
            / (isentropicExponent - 1.0));
    double headFactor = correctionFactor * 1.0e5 * inletPressure / inletDensity / thermoSystem.getFlowRate("kg/sec")
        / 1000.0;
    return efficiency -> {
      double inverseEfficiency = 1.0 / efficiency;
      double exponent = (1.0 + schultzX)
          / ((inverseEfficiency + schultzX) / isentropicExponent - schultzY * (inverseEfficiency - 1.0));
      double term = exponent / (exponent - 1.0);
      return term * headFactor * (Math.pow(pressureRatio, 1.0 / term) - 1.0);
    };
  }

  /**
   * Evaluates a chart-free head residual using the selected thermodynamic model.
   *
   * @param reference isolated pressure-specified compressor
   * @param outletPressure trial absolute pressure in bara
   * @param head target head in kJ/kg
   * @return calculated minus target head in kJ/kg
   * @throws IllegalStateException if the forward calculation is non-finite
   */
  private double polytropicHeadResidual(Compressor reference, double outletPressure, double head) {
    reference.setOutletPressure(outletPressure, "bara");
    reference.run();
    double residual = reference.getPolytropicHead("kJ/kg") - head;
    if (!Double.isFinite(residual)) {
      throw new IllegalStateException("Non-finite compressor chart head for " + getName());
    }
    return residual;
  }

  /**
   * Calculates the historical constant-inlet-property polytropic head explicitly.
   *
   * @param outletPressure discharge pressure in the configured pressure unit
   * @param efficiency polytropic efficiency as a fraction
   * @return head in kJ/kg
   */
  private double idealInletPolytropicHead(double outletPressure, double efficiency) {
    double z = thermoSystem.getZ();
    double kappa = compressorChart.useRealKappa() ? thermoSystem.getGamma() : thermoSystem.getGamma2();
    if (inStream.getThermoSystem().getNumberOfPhases() == 1) {
      double[] properties = null;
      if (useGERG2008) {
        properties = thermoSystem.getPhase(0).getProperties_GERG2008();
      } else if (useLeachman) {
        properties = thermoSystem.getPhase(0).getProperties_Leachman();
      } else if (useVega) {
        properties = thermoSystem.getPhase(0).getProperties_Vega();
      }
      if (properties != null) {
        z = properties[1];
        kappa = properties[14];
      }
    }
    double exponent = (kappa - 1.0) / kappa / efficiency;
    double absolutePressure = new neqsim.util.unit.PressureUnit(outletPressure, pressureUnit).getValue("bara");
    double logRatio = Math.log(absolutePressure / thermoSystem.getPressure("bara"));
    double integral = Math.abs(exponent) < 1.0e-12 ? logRatio : Math.expm1(exponent * logRatio) / exponent;
    return z * ThermodynamicConstantsInterface.R * thermoSystem.getTemperature() / thermoSystem.getMolarMass()
        * integral / 1000.0;
  }

  /**
   * Evaluate the selected speed through the normal fixed-speed path, preserving the requested setpoint and modes. This
   * keeps pressure, temperature, head and power consistent even when the search misses its target.
   *
   * @param id calculation identifier shared with the calling run
   * @param targetPressure requested absolute pressure in bara
   */
  private void runAtSolvedSpeed(UUID id, double targetPressure) {
    double requestedPressure = pressure;
    String requestedPressureUnit = pressureUnit;
    boolean requestedCalcPressureOut = calcPressureOut;
    try {
      solveSpeed = false;
      calcPressureOut = false;
      // The chart-forward pressure calculation uses bara internally.
      pressureUnit = "bara";
      pressure = targetPressure;
      run(id);
      speedSolvePressureResidual = outStream.getPressure("bara") - targetPressure;
      speedSolveConverged = Double.isFinite(speedSolvePressureResidual)
          && Math.abs(speedSolvePressureResidual) <= SPEED_SOLVE_PRESSURE_TOLERANCE && Double.isFinite(dH)
          && Double.isFinite(outStream.getTemperature());
      if (!speedSolveConverged) {
        logger.warn("Compressor {} speed solve missed target {} bara: achieved {} bara at {} rpm (residual {} bar)",
            getName(), targetPressure, outStream.getPressure("bara"), speed, speedSolvePressureResidual);
      }
    } finally {
      solveSpeed = true;
      calcPressureOut = requestedCalcPressureOut;
      pressure = requestedPressure;
      pressureUnit = requestedPressureUnit;
    }
    updateRecalculationState();
  }

  /**
   * Checks whether the energy-efficiency chart is enabled.
   *
   * @return true if the chart is enabled
   */
  private boolean useEnergyEfficiencyChart() {
    return useEnergyEfficiencyChart;
  }

  /**
   * Enables or disables use of the energy-efficiency chart.
   *
   * @param useEnergyEfficiencyChart true to use the chart
   */
  public void setUseEnergyEfficiencyChart(boolean useEnergyEfficiencyChart) {
    this.useEnergyEfficiencyChart = useEnergyEfficiencyChart;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    synchronized (operatingPointLock) {
      if (transientStateIdentity == null) {
        transientStateIdentity = UUID.randomUUID();
      }
      return "equipment:compressor:" + transientStateIdentity;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    synchronized (operatingPointLock) {
      if (getClass() != Compressor.class) {
        return "Compressor subclasses must cover their additional state";
      }
      if (!getCalculateSteadyState() || useCompressionRatio || useOutTemperature || usePolytropicCalc || calcPressureOut
          || powerSet || solveSpeed || speedReplayHead != null || !hasOnlyInternalCalculatedEnergyPort("shaftPower")) {
        return "Compressor requires algebraic pressure control with isentropic efficiency and calculated shaft work";
      }
      if (compressorChart == null || compressorChart.getClass() != CompressorChart.class
          || compressorChart.isUseCompressorChart() || useEnergyEfficiencyChart || guideVaneChart != null
          || chartLibrary != null || antiSurge == null || antiSurge.isActive() || propertyProfile.isActive()) {
        return "Compressor maps, anti-surge control and property profiles require separate transaction support";
      }
      if (thermalModel != null || mechanicalLosses != null || driver != null || driverCurve != null
          || operatingHistory != null || startupProfile != null || shutdownProfile != null || depositModel != null
          || (eventListeners != null && !eventListeners.isEmpty())) {
        return "Attached machine models, history and event listeners require independent checkpoints";
      }
      String issue = getBaseTransientStateCoverageIssue(false, true);
      if (issue != null) {
        return issue;
      }
      if (!(inStream instanceof Stream) || !(outStream instanceof Stream)) {
        return "Compressor requires concrete inlet and outlet streams";
      }
      for (StreamInterface port : new StreamInterface[] {inStream, outStream}) {
        issue = ((Stream) port).getTransientStateCoverageIssue();
        if (issue != null) {
          return "Compressor stream " + port.getName() + ": " + issue;
        }
      }
      if (inStream.getThermoSystem() == outStream.getThermoSystem()) {
        return "Compressor requires independent inlet and outlet fluids";
      }
      if (thermoSystem != null && thermoSystem != outStream.getThermoSystem()) {
        return "Compressor calculation state is detached from the discharge";
      }
      return null;
    }
  }

  /** {@inheritDoc} */
  @Override
  public Snapshot captureTransientState() {
    synchronized (operatingPointLock) {
      String issue = getTransientStateCoverageIssue();
      if (issue != null) {
        throw new IllegalStateException(issue);
      }
      return new Snapshot(this);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(Snapshot state) {
    synchronized (operatingPointLock) {
      if (state == null || !getTransientStateIdentity().equals(state.owner)) {
        throw new IllegalArgumentException("Snapshot belongs to another compressor");
      }
      if (!(inStream instanceof Stream) || !(outStream instanceof Stream)
          || !state.inletId.equals(((Stream) inStream).getTransientStateIdentity())
          || !state.outletId.equals(((Stream) outStream).getTransientStateIdentity())
          || !hasOnlyInternalCalculatedEnergyPort("shaftPower")
          || !state.shaftId.equals(getEnergyPort("shaftPower").getParticipantId())) {
        throw new IllegalStateException("Compressor connections changed during trial");
      }
      restoreBaseTransientState(state.base);
      ((Stream) inStream).restoreTransientState(state.inlet);
      ((Stream) outStream).restoreTransientState(state.outlet);
      // The discharge and the reported operating point must still share the same fluid after rollback.
      thermoSystem = state.initialized ? outStream.getThermoSystem() : null;
      EnergyPort shaft = getEnergyPort("shaftPower");
      shaft.setRequestedPower(state.requestedPower);
      shaft.setDuty(state.duty);
      outTemperature = state.outTemperature;
      useOutTemperature = state.useOutTemperature;
      compressionRatio = state.compressionRatio;
      actualCompressionRatio = state.actualCompressionRatio;
      useCompressionRatio = state.useCompressionRatio;
      dH = state.dH;
      inletEnthalpy = state.inletEnthalpy;
      solveSpeed = state.solveSpeed;
      speedSolveConverged = state.speedSolveConverged;
      outsideChartWarned = state.outsideChartWarned;
      wrongDirectionWarned = state.wrongDirectionWarned;
      speedSolvePressureResidual = state.speedSolvePressureResidual;
      pressure = state.pressure;
      requestedOutletPressure = state.requestedOutletPressure;
      requestedOutletPressureUnit = state.requestedOutletPressureUnit;
      speed = state.speed;
      speedUnspecified = state.speedUnspecified;
      isentropicEfficiency = state.isentropicEfficiency;
      polytropicEfficiency = state.polytropicEfficiency;
      usePolytropicCalc = state.usePolytropicCalc;
      powerSet = state.powerSet;
      calcPressureOut = state.calcPressureOut;
      polytropicHead = state.polytropicHead;
      alternateEfficiency = state.alternateEfficiency;
      polytropicFluidHead = state.polytropicFluidHead;
      polytropicHeadMeter = state.polytropicHeadMeter;
      polytropicExponent = state.polytropicExponent;
// A target may have changed since the last flash. Rebuilding the cache from current inputs
// would incorrectly mark that pending pressure change as solved.
      lastInletTemperature = state.lastInletTemperature;
      lastInletPressure = state.lastInletPressure;
      lastInletFlowRate = state.lastInletFlowRate;
      lastInletComposition = state.lastInletComposition == null ? null : state.lastInletComposition.clone();
      lastOutletPressure = state.lastOutletPressure;
      lastPressureUnit = state.lastPressureUnit;
      lastPolytropicMethod = state.lastPolytropicMethod;
      lastMinimumSpeed = state.lastMinimumSpeed;
      lastMaximumSpeed = state.lastMaximumSpeed;
      lastLimitSpeed = state.lastLimitSpeed;
      lastSpeed = state.lastSpeed;
      lastCompressionRatio = state.lastCompressionRatio;
      lastOutTemperature = state.lastOutTemperature;
      lastIsentropicEfficiency = state.lastIsentropicEfficiency;
      lastPolytropicEfficiency = state.lastPolytropicEfficiency;
      lastPower = state.lastPower;
      lastNumberOfCompressorCalcSteps = state.lastNumberOfCompressorCalcSteps;
      lastUseOutTemperature = state.lastUseOutTemperature;
      lastUseCompressionRatio = state.lastUseCompressionRatio;
      lastUsePolytropicCalc = state.lastUsePolytropicCalc;
      lastPowerSet = state.lastPowerSet;
      lastCalcPressureOut = state.lastCalcPressureOut;
      lastSolveSpeed = state.lastSolveSpeed;
      lastUseCompressorChart = state.lastUseCompressorChart;
      lastUseEnergyEfficiencyChart = state.lastUseEnergyEfficiencyChart;
      lastUseRigorousPolytropicMethod = state.lastUseRigorousPolytropicMethod;
      lastUseGERG2008 = state.lastUseGERG2008;
      lastUseLeachman = state.lastUseLeachman;
      lastUseVega = state.lastUseVega;
      lastControlSettings = state.lastControlSettings == null ? null : state.lastControlSettings.clone();
      lastChartContent = state.lastChartContent;
      transientCalculationMode = state.transientCalculationMode;
      designPolytropicEfficiency = state.designPolytropicEfficiency;
      pressureUnit = state.pressureUnit;
    }
  }

  /**
   * Checkpoint for fixed connections and pressure-specified algebraic compression. The live streams and shaft port stay
   * connected while their contents, operating point and flash inputs are restored together.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Snapshot implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String owner;
    private final ProcessEquipmentTransientState base;
    private final String inletId;
    private final String outletId;
    private final Stream.TransientState inlet;
    private final Stream.TransientState outlet;
    private final boolean initialized;
    private final String shaftId;
    private final double requestedPower;
    private final double duty;
    private final double outTemperature;
    private final boolean useOutTemperature;
    private final double compressionRatio;
    private final double actualCompressionRatio;
    private final boolean useCompressionRatio;
    private final double dH;
    private final double inletEnthalpy;
    private final boolean solveSpeed;
    private final boolean speedSolveConverged;
    private final boolean outsideChartWarned;
    private final boolean wrongDirectionWarned;
    private final double speedSolvePressureResidual;
    private final double pressure;
    private final Double requestedOutletPressure;
    private final String requestedOutletPressureUnit;
    private final double speed;
    private final boolean speedUnspecified;
    private final double isentropicEfficiency;
    private final double polytropicEfficiency;
    private final boolean usePolytropicCalc;
    private final boolean powerSet;
    private final boolean calcPressureOut;
    private final double polytropicHead;
    private final Double alternateEfficiency;
    private final double polytropicFluidHead;
    private final double polytropicHeadMeter;
    private final double polytropicExponent;
    private final double lastInletTemperature;
    private final double lastInletPressure;
    private final double lastInletFlowRate;
    private final double[] lastInletComposition;
    private final double lastOutletPressure;
    private final String lastPressureUnit;
    private final String lastPolytropicMethod;
    private final double lastMinimumSpeed;
    private final double lastMaximumSpeed;
    private final boolean lastLimitSpeed;
    private final double lastSpeed;
    private final double lastCompressionRatio;
    private final double lastOutTemperature;
    private final double lastIsentropicEfficiency;
    private final double lastPolytropicEfficiency;
    private final double lastPower;
    private final int lastNumberOfCompressorCalcSteps;
    private final boolean lastUseOutTemperature;
    private final boolean lastUseCompressionRatio;
    private final boolean lastUsePolytropicCalc;
    private final boolean lastPowerSet;
    private final boolean lastCalcPressureOut;
    private final boolean lastSolveSpeed;
    private final boolean lastUseCompressorChart;
    private final boolean lastUseEnergyEfficiencyChart;
    private final boolean lastUseRigorousPolytropicMethod;
    private final boolean lastUseGERG2008;
    private final boolean lastUseLeachman;
    private final boolean lastUseVega;
    private final double[] lastControlSettings;
    private final int lastChartContent;
    private final TransientCalculationMode transientCalculationMode;
    private final double designPolytropicEfficiency;
    private final String pressureUnit;

    /**
     * Captures both boundaries even when the upstream feed has no separate entry in the process.
     *
     * @param unit compressor locked for the duration of capture
     */
    private Snapshot(Compressor unit) {
      owner = unit.getTransientStateIdentity();
      base = unit.captureBaseTransientState();
      inletId = ((Stream) unit.inStream).getTransientStateIdentity();
      outletId = ((Stream) unit.outStream).getTransientStateIdentity();
      inlet = ((Stream) unit.inStream).captureTransientState();
      outlet = ((Stream) unit.outStream).captureTransientState();
      initialized = unit.thermoSystem != null;
      EnergyPort shaft = unit.getEnergyPort("shaftPower");
      shaftId = shaft.getParticipantId();
      requestedPower = shaft.getRequestedPower();
      duty = shaft.getDuty();
      outTemperature = unit.outTemperature;
      useOutTemperature = unit.useOutTemperature;
      compressionRatio = unit.compressionRatio;
      actualCompressionRatio = unit.actualCompressionRatio;
      useCompressionRatio = unit.useCompressionRatio;
      dH = unit.dH;
      inletEnthalpy = unit.inletEnthalpy;
      solveSpeed = unit.solveSpeed;
      speedSolveConverged = unit.speedSolveConverged;
      outsideChartWarned = unit.outsideChartWarned;
      wrongDirectionWarned = unit.wrongDirectionWarned;
      speedSolvePressureResidual = unit.speedSolvePressureResidual;
      pressure = unit.pressure;
      requestedOutletPressure = unit.requestedOutletPressure;
      requestedOutletPressureUnit = unit.requestedOutletPressureUnit;
      speed = unit.speed;
      speedUnspecified = unit.speedUnspecified;
      isentropicEfficiency = unit.isentropicEfficiency;
      polytropicEfficiency = unit.polytropicEfficiency;
      usePolytropicCalc = unit.usePolytropicCalc;
      powerSet = unit.powerSet;
      calcPressureOut = unit.calcPressureOut;
      polytropicHead = unit.polytropicHead;
      alternateEfficiency = unit.alternateEfficiency;
      polytropicFluidHead = unit.polytropicFluidHead;
      polytropicHeadMeter = unit.polytropicHeadMeter;
      polytropicExponent = unit.polytropicExponent;
      lastInletTemperature = unit.lastInletTemperature;
      lastInletPressure = unit.lastInletPressure;
      lastInletFlowRate = unit.lastInletFlowRate;
      lastInletComposition = unit.lastInletComposition == null ? null : unit.lastInletComposition.clone();
      lastOutletPressure = unit.lastOutletPressure;
      lastPressureUnit = unit.lastPressureUnit;
      lastPolytropicMethod = unit.lastPolytropicMethod;
      lastMinimumSpeed = unit.lastMinimumSpeed;
      lastMaximumSpeed = unit.lastMaximumSpeed;
      lastLimitSpeed = unit.lastLimitSpeed;
      lastSpeed = unit.lastSpeed;
      lastCompressionRatio = unit.lastCompressionRatio;
      lastOutTemperature = unit.lastOutTemperature;
      lastIsentropicEfficiency = unit.lastIsentropicEfficiency;
      lastPolytropicEfficiency = unit.lastPolytropicEfficiency;
      lastPower = unit.lastPower;
      lastNumberOfCompressorCalcSteps = unit.lastNumberOfCompressorCalcSteps;
      lastUseOutTemperature = unit.lastUseOutTemperature;
      lastUseCompressionRatio = unit.lastUseCompressionRatio;
      lastUsePolytropicCalc = unit.lastUsePolytropicCalc;
      lastPowerSet = unit.lastPowerSet;
      lastCalcPressureOut = unit.lastCalcPressureOut;
      lastSolveSpeed = unit.lastSolveSpeed;
      lastUseCompressorChart = unit.lastUseCompressorChart;
      lastUseEnergyEfficiencyChart = unit.lastUseEnergyEfficiencyChart;
      lastUseRigorousPolytropicMethod = unit.lastUseRigorousPolytropicMethod;
      lastUseGERG2008 = unit.lastUseGERG2008;
      lastUseLeachman = unit.lastUseLeachman;
      lastUseVega = unit.lastUseVega;
      lastControlSettings = unit.lastControlSettings == null ? null : unit.lastControlSettings.clone();
      lastChartContent = unit.lastChartContent;
      transientCalculationMode = unit.transientCalculationMode;
      designPolytropicEfficiency = unit.designPolytropicEfficiency;
      pressureUnit = unit.pressureUnit;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    synchronized (operatingPointLock) {
      boolean alreadyEvaluatedForStep = id != null && id.equals(getCalculationIdentifier());
      if (getCalculateSteadyState()) {
        run(id);
        if (!alreadyEvaluatedForStep) {
          increaseTime(dt);
        }
        return;
      }

      // Update compressor chart with inlet stream for automatic MW detection
      if (compressorChart != null) {
        compressorChart.setInletStream(inStream);
      }

      runController(dt, id);

      if (transientCalculationMode == TransientCalculationMode.QUASI_STEADY) {
        // A compressor has negligible process inventory compared with separators and
        // piping. In a pressure-driven dynamic network it therefore acts as an
        // algebraic map element: upstream equipment owns the flow, while speed and the
        // map determine discharge pressure, head and power for the current step.
        run(id);
        if (!alreadyEvaluatedForStep) {
          increaseTime(dt);
        }
        return;
      }

      // Dynamic upstream equipment can momentarily hand over an empty stream while its
      // inventory and controllers are initialized. Specific enthalpy is undefined at zero
      // mass, so populate the compressor outlet with one algebraic bootstrap evaluation
      // before entering the compressor-map transient equations.
      if (inStream.getFlowRate("kg/hr") < getMinimumFlow() || outStream.getFlowRate("kg/hr") < getMinimumFlow()) {
        run(id);
        if (!alreadyEvaluatedForStep) {
          increaseTime(dt);
        }
        return;
      }

      // An earlier step without flow may have marked the machine as stopped
      isActive(true);

      if (!getCompressorChart().isUseCompressorChart() && getCompressorChart().getSpeeds() == null) {
        throw new IllegalStateException("Compressor '" + getName()
            + "' requires a speed map for MAP_FLOW_SOLVER. Supply compressorChart curves or select transientCalculationMode QUASI_STEADY.");
      }
      if (!Double.isFinite(getSpeed()) || getSpeed() <= 0.0) {
        throw new IllegalStateException(
            "Compressor '" + getName() + "' MAP_FLOW_SOLVER requires positive finite specific work and speed.");
      }
      solveMapFlowAtDischargePressure(id);
      setCalculationIdentifier(id);
      if (!alreadyEvaluatedForStep) {
        increaseTime(dt);
      }
    }
  }

  /**
   * Finds the flow that the map delivers between the present suction state and discharge pressure, and writes the
   * matching outlet state.
   *
   * <p>
   * The downstream inventory owns the discharge pressure; the discharge temperature is a result. For a trial efficiency
   * the selected steady-state head relation gives the head needed to reach that pressure, and the map gives the flow at
   * that head. The solution is the efficiency that the map also returns at that flow. The outlet then follows from a
   * pressure-enthalpy flash with the shaft work added to the suction enthalpy. The old outlet temperature is only used
   * as the first guess in the flash, so it cannot influence the result. Both streams are written after every check has
   * passed, so a rejected step leaves streams, power and time as they were.
   *
   * @param id calculation identifier
   * @throws IllegalStateException if the map has no accepted flow at the discharge pressure
   */
  private void solveMapFlowAtDischargePressure(UUID id) {
    SystemInterface previousThermoSystem = thermoSystem;
    double previousInletEnthalpy = inletEnthalpy;
    boolean accepted = false;
    try {
      double dischargePressure = outStream.getThermoSystem().getPressure("bara");
      thermoSystem = inStream.getThermoSystem().clone();
      thermoSystem.init(2);
      thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      double[] inlet = selectedModelInletProperties();
      inletEnthalpy = inlet[0];
      // The map reads the volume flow of the selected property model, the stream that of the cubic equation of state.
      double volumeRatio = inlet[3] / thermoSystem.getZ();
      DoubleUnaryOperator requiredHead = createTargetHeadFunction(dischargePressure, inlet[1], inlet[2]);
      if (requiredHead == null) {
        double pressureInUnit = new neqsim.util.unit.PressureUnit(dischargePressure, "bara").getValue(pressureUnit);
        requiredHead = trialEfficiency -> idealInletPolytropicHead(pressureInUnit, trialEfficiency);
      }

      double guessFlow = previousActualFlow > 0.0 ? previousActualFlow
          : thermoSystem.getFlowRate("m3/hr") * volumeRatio;
      double mapFlow = solveMapFlow(requiredHead, guessFlow);
      double efficiency = compressorChart.getPolytropicEfficiency(mapFlow, getSpeed()) / 100.0;
      boolean headInMeters = "meter".equals(compressorChart.getHeadUnit());
      double chartHead = compressorChart.getPolytropicHead(mapFlow, getSpeed());
      double fluidHead = headInMeters ? chartHead * 9.81 / 1000.0 : chartHead;
      double specificWork = fluidHead / efficiency;

      double suctionFlow = mapFlow / volumeRatio;
      double flowChange = suctionFlow / thermoSystem.getFlowRate("m3/hr");
      SystemInterface outlet = flashTransientOutlet(suctionFlow, dischargePressure, specificWork);

      inStream.setFlowRate(suctionFlow, "Am3/hr");
      inStream.run(id);
      inStream.getThermoSystem().init(3);
      inStream.getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      outStream.setThermoSystem(outlet);
      outStream.setCalculationIdentifier(id);
      thermoSystem = outlet.clone();
      // Total enthalpy grows with the flow, and getPower() subtracts it from the outlet enthalpy.
      inletEnthalpy *= flowChange;
      accepted = true;

      previousActualFlow = mapFlow;
      previousPolyHead = specificWork;
      storePolytropicEfficiency(efficiency);
      polytropicFluidHead = fluidHead;
      polytropicHeadMeter = fluidHead * 1000.0 / 9.81;
      polytropicHead = chartHead;
      actualCompressionRatio = dischargePressure / inStream.getThermoSystem().getPressure("bara");
      dH = specificWork * 1000.0 * outlet.getFlowRate("kg/sec");
    } finally {
      if (!accepted) {
        thermoSystem = previousThermoSystem;
        inletEnthalpy = previousInletEnthalpy;
      }
    }
  }

  /**
   * Solves the map flow for a head requirement that depends weakly on efficiency.
   *
   * <p>
   * The inner step reads the flow at a fixed head from the map, which costs only map lookups. The outer step then
   * updates the head with the map efficiency at that flow. Head for a given pressure ratio changes much less than
   * efficiency, so the outer substitution contracts quickly: one evaluation of the head relation when the operating
   * point stands still, and a few when it moves.
   *
   * @param requiredHead head in kJ/kg needed to reach the discharge pressure, as a function of fractional efficiency
   * @param guessFlow first flow estimate in m3/h
   * @return accepted flow in m3/h at the map's inlet conditions
   * @throws IllegalStateException if no in-range converged flow exists
   */
  private double solveMapFlow(DoubleUnaryOperator requiredHead, double guessFlow) {
    boolean headInMeters = "meter".equals(compressorChart.getHeadUnit());
    double trial = polytropicEfficiency > 0.0 && polytropicEfficiency <= 1.0 ? polytropicEfficiency : 0.75;
    double flow = guessFlow;
    double change = Double.NaN;
    for (int iteration = 0; iteration < MAX_TRANSIENT_EFFICIENCY_ITERATIONS; iteration++) {
      double head = requiredHead.applyAsDouble(trial);
      if (!Double.isFinite(head) || head <= 0.0) {
        throw new IllegalStateException("Compressor '" + getName()
            + "' MAP_FLOW_SOLVER requires positive finite specific work and speed. The head was " + head
            + " kJ/kg from " + inStream.getThermoSystem().getPressure("bara") + " to "
            + outStream.getThermoSystem().getPressure("bara") + " bara.");
      }
      double chartHead = headInMeters ? head * 1000.0 / 9.81 : head;
      flow = findMapFlowForHead(chartHead, flow);
      double mapEfficiency = compressorChart.getPolytropicEfficiency(flow, getSpeed()) / 100.0;
      checkedTransientEfficiency(flow, chartHead / mapEfficiency);
      change = mapEfficiency - trial;
      if (Math.abs(change) <= TRANSIENT_EFFICIENCY_TOLERANCE) {
        return flow;
      }
      trial = mapEfficiency;
    }
    throw new IllegalStateException("Compressor '" + getName() + "' MAP_FLOW_SOLVER at " + getSpeed()
        + " rpm did not converge on the map efficiency; last change " + change);
  }

  /**
   * Finds the flow on the falling (stable) branch of the speed curve where the map gives the requested head.
   *
   * <p>
   * Newton steps with a local slope are limited to 20 percent of the flow and kept inside the bracket found so far. On
   * the rising branch left of the head maximum the search moves right, because a compressor is not stable there. The
   * search stops as soon as the root is known to lie outside the digitized curve.
   *
   * @param targetHead requested head in the chart's head unit
   * @param guessFlow first flow estimate in m3/h
   * @return flow in m3/h
   * @throws IllegalStateException if the curve does not give this head inside its digitized flow range
   */
  private double findMapFlowForHead(double targetHead, double guessFlow) {
    double flow = guessFlow > 0.0 && Double.isFinite(guessFlow) ? guessFlow : 1000.0;
    double lower = 0.0;
    double upper = Double.POSITIVE_INFINITY;
    String context = "Compressor '" + getName() + "' MAP_FLOW_SOLVER at " + getSpeed() + " rpm: ";
    for (int iteration = 0; iteration < MAX_MAP_FLOW_ITERATIONS; iteration++) {
      double head = compressorChart.getPolytropicHead(flow, getSpeed());
      double step = 1.0e-4 * flow;
      double slope = (compressorChart.getPolytropicHead(flow + step, getSpeed()) - head) / step;
      if (!Double.isFinite(head) || !Double.isFinite(slope)) {
        throw new IllegalStateException(context + "invalid map head " + head + " at " + flow + " m3/h");
      }
      double residual = head - targetHead;
      if (Math.abs(residual) <= MAP_HEAD_TOLERANCE) {
        return flow;
      }
      double next;
      if (slope < 0.0) {
        String status = compressorChart.getFlowRangeStatus(flow, getSpeed());
        boolean belowRange = "EXTRAPOLATED_LOW_FLOW".equals(status) && residual < 0.0;
        boolean aboveRange = "EXTRAPOLATED_HIGH_FLOW".equals(status) && residual > 0.0;
        if (belowRange || aboveRange) {
          throw new IllegalStateException(
              context + status + " outside the digitized flow range. The discharge pressure "
                  + outStream.getThermoSystem().getPressure("bara") + " bara needs a head of " + targetHead + " "
                  + compressorChart.getHeadUnit() + "; the map gives " + head + " at " + flow + " m3/h.");
        }
        if (residual > 0.0) {
          lower = Math.max(lower, flow);
        } else {
          upper = Math.min(upper, flow);
        }
        next = flow - Math.max(-0.2 * flow, Math.min(0.2 * flow, residual / slope));
      } else {
        lower = Math.max(lower, flow);
        next = 1.1 * flow;
      }
      if (next <= lower || next >= upper) {
        next = Double.isInfinite(upper) ? 1.1 * flow : 0.5 * (lower + upper);
      }
      if (!Double.isInfinite(upper) && upper - lower <= 1.0e-13 * upper) {
        break;
      }
      flow = next;
    }
    throw new IllegalStateException(
        context + "the map gives no stable flow at a head of " + targetHead + " " + compressorChart.getHeadUnit()
            + ", which the discharge pressure " + outStream.getThermoSystem().getPressure("bara") + " bara needs");
  }

  /**
   * Flashes the discharge state from the suction fluid held in {@code thermoSystem}.
   *
   * @param inletFlow suction flow in m3/h on the stream's own volume basis
   * @param dischargePressure discharge pressure in bara
   * @param specificWork shaft work in kJ/kg
   * @return initialized outlet fluid with the inlet composition and the new flow
   */
  private SystemInterface flashTransientOutlet(double inletFlow, double dischargePressure, double specificWork) {
    double flowRatio = inletFlow / thermoSystem.getFlowRate("m3/hr");
    double massFlow = thermoSystem.getFlowRate("kg/sec") * flowRatio;
    double outletEnthalpy = inletEnthalpy * flowRatio + specificWork * 1000.0 * massFlow;
    boolean singlePhaseInlet = thermoSystem.getNumberOfPhases() == 1;
    SystemInterface outlet = thermoSystem.clone();
    boolean multiPhaseCheck = outlet.doMultiPhaseCheck();
    if (singlePhaseInlet) {
      // As in run(): heating a single-phase gas by compression cannot form another phase.
      outlet.setMultiPhaseCheck(false);
    }
    outlet.setTotalFlowRate(massFlow, "kg/sec");
    outlet.setPressure(dischargePressure, "bara");
    outlet.setTemperature(outStream.getThermoSystem().getTemperature());

    // The PH helper retries on the compressor's own fluid, so make the outlet current while it runs.
    SystemInterface suction = thermoSystem;
    thermoSystem = outlet;
    try {
      ThermodynamicOperations operations = new ThermodynamicOperations(outlet);
      runPHflashWithNaNRetry(operations, outletEnthalpy);
      if (singlePhaseInlet && useGERG2008) {
        operations.PHflashGERG2008(outletEnthalpy);
      } else if (singlePhaseInlet && useLeachman) {
        operations.PHflashLeachman(outletEnthalpy);
      } else if (singlePhaseInlet && useVega) {
        operations.PHflashVega(outletEnthalpy);
      }
    } finally {
      thermoSystem = suction;
    }
    outlet.setMultiPhaseCheck(multiPhaseCheck);
    outlet.init(3);
    outlet.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    return outlet;
  }

  /**
   * Reads the suction enthalpy, entropy, density and compressibility factor from the property model selected for this
   * compressor.
   *
   * @return total enthalpy in J, total entropy in J/K, density in kg/m3 and compressibility factor
   */
  private double[] selectedModelInletProperties() {
    if (thermoSystem.getNumberOfPhases() == 1 && (useGERG2008 || useLeachman || useVega)) {
      neqsim.thermo.phase.PhaseInterface phase = thermoSystem.getPhase(0);
      double[] properties = useGERG2008 ? phase.getProperties_GERG2008()
          : useLeachman ? phase.getProperties_Leachman() : phase.getProperties_Vega();
      double density = useGERG2008 ? phase.getDensity_GERG2008()
          : useLeachman ? phase.getDensity_Leachman() : phase.getDensity_Vega();
      double moles = phase.getNumberOfMolesInPhase();
      return new double[] {properties[7] * moles, properties[8] * moles, density, properties[1]};
    }
    // run() uses the same density call, so both calculations give the same head for the same suction state.
    return new double[] {thermoSystem.getEnthalpy(), thermoSystem.getEntropy(), thermoSystem.getDensity(),
        thermoSystem.getZ()};
  }

  /**
   * Validate the inverse map result before changing either stream or saving the next initial guess. A small residual
   * alone can represent an extrapolated root, including one where both head and efficiency are negative.
   *
   * @param flow candidate inlet volume rate in m3/h
   * @param chartWork required enthalpy rise expressed in the chart's head unit
   * @return polytropic efficiency as a fraction
   * @throws IllegalStateException if the inverse result cannot be accepted
   */
  private double checkedTransientEfficiency(double flow, double chartWork) {
    String context = "Compressor '" + getName() + "' MAP_FLOW_SOLVER at " + getSpeed() + " rpm, " + flow + " m3/h: ";
    if (!Double.isFinite(flow) || flow <= 0.0) {
      throw new IllegalStateException(context + "expected a positive finite flow");
    }
    String status = compressorChart.getFlowRangeStatus(flow, getSpeed());
    if ("EXTRAPOLATED_LOW_FLOW".equals(status) || "EXTRAPOLATED_HIGH_FLOW".equals(status)) {
      throw new IllegalStateException(context + status + " outside the digitized flow range");
    }
    double efficiency = compressorChart.getPolytropicEfficiency(flow, getSpeed()) / 100.0;
    double mapHead = compressorChart.getPolytropicHead(flow, getSpeed());
    if (!(efficiency > 0.0 && efficiency <= 1.0) || !Double.isFinite(mapHead) || mapHead <= 0.0) {
      throw new IllegalStateException(context + "invalid map head " + mapHead + " or efficiency " + efficiency);
    }
    double residual = mapHead / efficiency - chartWork;
    if (!Double.isFinite(residual) || Math.abs(residual) > 1.0e-6) {
      throw new IllegalStateException(
          context + "specific work residual " + residual + " " + compressorChart.getHeadUnit());
    }
    return efficiency;
  }

  /**
   * generateCompressorCurves.
   */
  public void generateCompressorCurves() {
    double flowRef = getThermoSystem().getFlowRate("m3/hr");
    double factor = flowRef / 4000.0;
    double[] chartConditions = new double[] {0.3, 1.0, 1.0, 1.0};
    double[] speed = new double[] {12913, 12298, 11683, 11098, 10453, 9224, 8609, 8200};
    double[][] flow = new double[][] {
        {2789.1285, 3174.0375, 3689.2288, 4179.4503, 4570.2768, 4954.7728, 5246.0329, 5661.0331},
        {2571.1753, 2943.7254, 3440.2675, 3837.4448, 4253.0898, 4668.6643, 4997.1926, 5387.4952},
        {2415.3793, 2763.0706, 3141.7095, 3594.7436, 4047.6467, 4494.1889, 4853.7353, 5138.7858},
        {2247.2043, 2799.7342, 3178.3428, 3656.1551, 4102.778, 4394.1591, 4648.3224, 4840.4998},
        {2072.8397, 2463.9483, 2836.4078, 3202.5266, 3599.6333, 3978.0203, 4257.0022, 4517.345},
        {1835.9552, 2208.455, 2618.1322, 2940.8034, 3244.7852, 3530.1279, 3753.3738, 3895.9746},
        {1711.3386, 1965.8848, 2356.9431, 2685.9247, 3008.5154, 3337.2855, 3591.5092},
        {1636.5807, 2002.8708, 2338.0319, 2642.1245, 2896.4894, 3113.6264, 3274.8764, 3411.2977}};

    for (int i = 0; i < flow.length; i++) {
      for (int j = 0; j < flow[i].length; j++) {
        flow[i][j] *= factor;
      }
    }

    double[][] head = new double[][] {{80.0375, 78.8934, 76.2142, 71.8678, 67.0062, 60.6061, 53.0499, 39.728},
        {72.2122, 71.8369, 68.9009, 65.8341, 60.7167, 54.702, 47.2749, 35.7471},
        {65.1576, 64.5253, 62.6118, 59.1619, 54.0455, 47.0059, 39.195, 31.6387},
        {58.6154, 56.9627, 54.6647, 50.4462, 44.4322, 38.4144, 32.9084, 28.8109},
        {52.3295, 51.0573, 49.5283, 46.3326, 42.3685, 37.2502, 31.4884, 25.598},
        {40.6578, 39.6416, 37.6008, 34.6603, 30.9503, 27.1116, 23.2713, 20.4546},
        {35.2705, 34.6359, 32.7228, 31.0645, 27.0985, 22.7482, 18.0113},
        {32.192, 31.1756, 29.1329, 26.833, 23.8909, 21.3324, 18.7726, 16.3403},};

    for (int i = 0; i < head.length; i++) {
      for (int j = 0; j < head[i].length; j++) {
        head[i][j] *= factor / 5.0;
      }
    }
    double[][] polyEff = new double[][] {
        {77.2452238409573, 79.4154186459363, 80.737960012489, 80.5229826589649, 79.2210931638144, 75.4719133864634,
            69.6034181197298, 58.7322388482707},
        {77.0107837113504, 79.3069974136389, 80.8941189021135, 80.7190194665918, 79.5313242980328, 75.5912622896367,
            69.6846136362097, 60.0043057990909},
        {77.0043065299874, 79.1690958847856, 80.8038169975675, 80.6543975614197, 78.8532389102705, 73.6664774270613,
            66.2735600426727, 57.671664571658},
        {77.0716623789093, 80.4629750233093, 81.1390811169072, 79.6374242667478, 75.380928428817, 69.5332969549779,
            63.7997587622339, 58.8120614497758},
        {76.9705872525642, 79.8335492585324, 80.9468133671171, 80.5806471927835, 78.0462158225426, 73.0403707523258,
            66.5572286338589, 59.8624822515064},
        {77.5063036680357, 80.2056198362559, 81.0339108025933, 79.6085962687939, 76.3814534404405, 70.8027503005902,
            64.6437367160571, 60.5299349982342},
        {77.8175271586685, 80.065165942218, 81.0631362122632, 79.8955051771299, 76.1983240929369, 69.289982774309,
            60.8567149372229},
        {78.0924334304045, 80.9353551568667, 80.7904437766234, 78.8639325223295, 75.2170936751143, 70.3105081673411,
            65.5507568533569, 61.0391468300337}};

    getCompressorChart().setCurves(chartConditions, speed, flow, head, polyEff);
    getCompressorChart().setHeadUnit("kJ/kg");
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    DecimalFormat nf = new DecimalFormat();
    nf.setMaximumFractionDigits(5);
    nf.applyPattern("#.#####E0");

    JDialog dialog = new JDialog(new JFrame(), "Results from TPflash");
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new FlowLayout());

    getThermoSystem().initPhysicalProperties();
    String[][] table = new String[50][5];
    String[] names = {"", "Phase 1", "Phase 2", "Phase 3", "Unit"};
    table[0][0] = "";
    table[0][1] = "";
    table[0][2] = "";
    table[0][3] = "";
    StringBuffer buf = new StringBuffer();
    FieldPosition test = new FieldPosition(0);

    for (int i = 0; i < getThermoSystem().getNumberOfPhases(); i++) {
      for (int j = 0; j < getThermoSystem().getPhases()[0].getNumberOfComponents(); j++) {
        table[j + 1][0] = getThermoSystem().getPhases()[0].getComponent(j).getName();
        buf = new StringBuffer();
        table[j + 1][i + 1] = nf.format(getThermoSystem().getPhases()[i].getComponent(j).getx(), buf, test).toString();
        table[j + 1][4] = "[-]";
      }
      buf = new StringBuffer();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 2][0] = "Density";
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 2][i + 1] = nf
          .format(getThermoSystem().getPhases()[i].getPhysicalProperties().getDensity(), buf, test).toString();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 2][4] = "[kg/m^3]";

      // Double.longValue(thermoSystem.getPhases()[i].getBeta());
      buf = new StringBuffer();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 3][0] = "PhaseFraction";
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 3][i + 1] = nf
          .format(getThermoSystem().getPhases()[i].getBeta(), buf, test).toString();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 3][4] = "[-]";

      buf = new StringBuffer();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 4][0] = "MolarMass";
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 4][i + 1] = nf
          .format(getThermoSystem().getPhases()[i].getMolarMass() * 1000, buf, test).toString();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 4][4] = "[kg/kmol]";

      buf = new StringBuffer();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 5][0] = "Cp";
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 5][i + 1] = nf
          .format((getThermoSystem().getPhases()[i].getCp() / getThermoSystem().getPhases()[i].getNumberOfMolesInPhase()
              * 1.0 / getThermoSystem().getPhases()[i].getMolarMass() * 1000), buf, test)
          .toString();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 5][4] = "[kJ/kg*K]";

      buf = new StringBuffer();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 7][0] = "Viscosity";
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 7][i + 1] = nf
          .format((getThermoSystem().getPhases()[i].getPhysicalProperties().getViscosity()), buf, test).toString();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 7][4] = "[kg/m*sec]";

      buf = new StringBuffer();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 8][0] = "Conductivity";
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 8][i + 1] = nf
          .format(getThermoSystem().getPhases()[i].getPhysicalProperties().getConductivity(), buf, test).toString();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 8][4] = "[W/m*K]";

      buf = new StringBuffer();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 10][0] = "Pressure";
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 10][i + 1] = Double
          .toString(getThermoSystem().getPhases()[i].getPressure());
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 10][4] = "[bar]";

      buf = new StringBuffer();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 11][0] = "Temperature";
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 11][i + 1] = Double
          .toString(getThermoSystem().getPhases()[i].getTemperature());
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 11][4] = "[K]";
      Double.toString(getThermoSystem().getPhases()[i].getTemperature());

      buf = new StringBuffer();
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 13][0] = "Stream";
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 13][i + 1] = name;
      table[getThermoSystem().getPhases()[0].getNumberOfComponents() + 13][4] = "-";
    }

    JTable Jtab = new JTable(table, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.pack();
    dialog.setVisible(true);
  }

  /** {@inheritDoc} */
  @Override
  public String[][] getResultTable() {
    return thermoSystem.getResultTable();
  }

  /**
   * Gets the shaft work of the last calculation.
   *
   * <p>
   * The work is the enthalpy out minus the enthalpy in. A compressor that is not active (flow below
   * {@link #getMinimumFlow()}, or locked inactive) takes no power.
   * </p>
   *
   * @return shaft power in W, or 0 when the compressor is not active
   */
  public double getTotalWork() {
    if (!isActive()) {
      return 0.0;
    }
    double multi = 1.0;
    if (getAntiSurge().isActive()) {
      multi = 1.0 + getAntiSurge().getCurrentSurgeFraction();
    }
    boolean gasPropertyInlet = (useGERG2008 || useLeachman || useVega)
        && (inStream.getThermoSystem().getNumberOfPhases() == 1
            || (usePolytropicCalc && isPtcPolytropicMethod(polytropicMethod)));
    if (useGERG2008 && gasPropertyInlet) {
      double[] gergProps;
      gergProps = propertyPhase().getProperties_GERG2008();
      double enth = gergProps[7] * propertyPhase().getNumberOfMolesInPhase();
      return (enth - inletEnthalpy) * multi;
    } else if (useLeachman && gasPropertyInlet) {
      double[] LeachmanProps;
      LeachmanProps = propertyPhase().getProperties_Leachman();
      double enth = LeachmanProps[7] * propertyPhase().getNumberOfMolesInPhase();
      return (enth - inletEnthalpy) * multi;
    } else if (useVega && gasPropertyInlet) {
      double[] VegaProps;
      VegaProps = propertyPhase().getProperties_Vega();
      double enth = VegaProps[7] * propertyPhase().getNumberOfMolesInPhase();
      return (enth - inletEnthalpy) * multi;
    } else {
      return multi * (getThermoSystem().getEnthalpy() - inletEnthalpy);
    }
  }

  /**
   * Tells that the machine is made for gas with liquid. Checks of the flowsheet then accept liquid at the inlet.
   *
   * @param wetGas true for a wet gas compressor
   */
  public void setWetGas(boolean wetGas) {
    this.wetGas = wetGas;
  }

  /**
   * Checks whether the machine is made for gas with liquid.
   *
   * @return true for a wet gas compressor
   */
  public boolean isWetGas() {
    return wetGas;
  }

  /** {@inheritDoc} */
  @Override
  public double getIsentropicEfficiency() {
    Double result = alternateEfficiency;
    return usePolytropicCalc && result != null ? result : isentropicEfficiency;
  }

  /**
   * Sets the isentropic efficiency used by the next calculation.
   *
   * @param isentropicEfficiency efficiency as a fraction above 0 and at most 1, for example 0.85 for 85 %
   * @throws IllegalArgumentException if the value is outside that range or is not a number. The old value is kept.
   */
  @Override
  public void setIsentropicEfficiency(double isentropicEfficiency) {
    requireEfficiencyFraction(isentropicEfficiency, "isentropicEfficiency");
    storeIsentropicEfficiency(isentropicEfficiency);
  }

  /**
   * Stores an isentropic efficiency that the compressor calculated itself.
   *
   * @param efficiency calculated efficiency, moved to the nearest bound when it is outside the physical range
   */
  private void storeIsentropicEfficiency(double efficiency) {
    alternateEfficiency = null;
    this.isentropicEfficiency = normalizeEfficiency(efficiency, "isentropicEfficiency");
  }

  /**
   * usePolytropicCalc.
   *
   * @return the usePolytropicCalc
   */
  public boolean usePolytropicCalc() {
    return usePolytropicCalc;
  }

  /**
   * Setter for the field <code>usePolytropicCalc</code>.
   *
   * @param usePolytropicCalc the usePolytropicCalc to set
   */
  public void setUsePolytropicCalc(boolean usePolytropicCalc) {
    alternateEfficiency = null;
    this.usePolytropicCalc = usePolytropicCalc;
  }

  /** {@inheritDoc} */
  @Override
  public double getPolytropicEfficiency() {
    Double result = alternateEfficiency;
    return !usePolytropicCalc && result != null ? result : polytropicEfficiency;
  }

  /**
   * Sets the polytropic efficiency used by the next calculation.
   *
   * @param polytropicEfficiency efficiency as a fraction above 0 and at most 1, for example 0.85 for 85 %
   * @throws IllegalArgumentException if the value is outside that range or is not a number. The old value is kept.
   */
  @Override
  public void setPolytropicEfficiency(double polytropicEfficiency) {
    requireEfficiencyFraction(polytropicEfficiency, "polytropicEfficiency");
    storePolytropicEfficiency(polytropicEfficiency);
  }

  /**
   * Stores a polytropic efficiency that the compressor calculated itself or read from its map.
   *
   * @param efficiency calculated efficiency, moved to the nearest bound when it is outside the physical range
   */
  private void storePolytropicEfficiency(double efficiency) {
    alternateEfficiency = null;
    this.polytropicEfficiency = normalizeEfficiency(efficiency, "polytropicEfficiency");
    // Record the clean (design) baseline so an attached deposit model degrades from a fixed
    // reference each run (non-compounding across repeated run() calls).
    this.designPolytropicEfficiency = this.polytropicEfficiency;
  }

  /**
   * Refuses an efficiency that the user can not have meant. A percentage such as 85 would otherwise become the ideal
   * machine with efficiency 1, and zero or a negative value a machine that uses all its power for heat.
   *
   * @param efficiency efficiency given by the user
   * @param label name of the property for the message
   * @throws IllegalArgumentException if the value is not above 0 and at most 1
   */
  private void requireEfficiencyFraction(double efficiency, String label) {
    if (efficiency > 0.0 && efficiency <= MAX_EFFICIENCY) {
      return;
    }
    String hint = "";
    if (efficiency >= 10.0 && efficiency <= 100.0) {
      hint = " If " + efficiency + " % is meant, give " + efficiency / 100.0 + ".";
    }
    throw new IllegalArgumentException(
        label + " " + efficiency + " on " + getName() + " must be a fraction above 0 and at most 1." + hint);
  }

  /**
   * Clamp a calculated compressor efficiency to a physically meaningful range. Values given by the user are checked by
   * {@link #requireEfficiencyFraction(double, String)} instead.
   *
   * <p>
   * Values above 1.0 are clamped to 1.0. Non-finite or non-positive values are clamped to a small positive floor to
   * avoid division-by-zero and sign-flip issues in downstream head/power calculations.
   * </p>
   *
   * @param efficiency candidate efficiency value
   * @param label name of the efficiency field for diagnostics
   * @return clamped efficiency in the interval [{@link #MIN_EFFICIENCY}, {@link #MAX_EFFICIENCY}]
   */
  private double normalizeEfficiency(double efficiency, String label) {
    if (!Double.isFinite(efficiency) || efficiency <= 0.0) {
      logger.warn("Compressor {} received invalid {}={} - clamping to {}", getName(), label, efficiency,
          MIN_EFFICIENCY);
      return MIN_EFFICIENCY;
    }
    if (efficiency > MAX_EFFICIENCY) {
      logger.warn("Compressor {} received {}={} above physical maximum - clamping to {}", getName(), label, efficiency,
          MAX_EFFICIENCY);
      return MAX_EFFICIENCY;
    }
    return efficiency;
  }

  /**
   * Get the temperature tolerance used for efficiency solving iterations.
   *
   * @return the efficiency solve tolerance in Kelvin
   */
  public double getEfficiencySolveTolerance() {
    return efficiencySolveTolerance;
  }

  /**
   * Set the temperature tolerance used for efficiency solving iterations. A larger tolerance provides faster
   * convergence when using computationally expensive equations of state like GERG-2008, while still providing good
   * engineering accuracy.
   *
   * @param tolerance the temperature tolerance in Kelvin (default is 0.01 K)
   */
  public void setEfficiencySolveTolerance(double tolerance) {
    this.efficiencySolveTolerance = tolerance;
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return thermoSystem;
  }

  /**
   * Getter for the field <code>compressorChart</code>.
   *
   * @return a {@link neqsim.process.equipment.compressor.CompressorChartInterface} object
   */
  public CompressorChartInterface getCompressorChart() {
    return compressorChart;
  }

  /**
   * Classify the current operating flow against the compressor chart's valid flow range, to detect off-design
   * (extrapolated) operation that otherwise happens silently. Evaluated at the current inlet volumetric flow and speed.
   *
   * @return one of {@code "IN_RANGE"}, {@code "EXTRAPOLATED_LOW_FLOW"}, {@code "EXTRAPOLATED_HIGH_FLOW"} or
   * {@code "NO_CHART"} (when no chart is in use or no fluid is available)
   */
  public String getChartFlowStatus() {
    if (compressorChart == null || !compressorChart.isUseCompressorChart() || getInletStream() == null
        || getInletStream().getThermoSystem() == null) {
      return "NO_CHART";
    }
    // The working fluid is at discharge conditions after run(). Chart coordinates are suction volumes.
    double actualFlow = getInletStream().getFlowRate("m3/hr");
    return compressorChart.getFlowRangeStatus(actualFlow, getSpeed());
  }

  /**
   * Check whether the suction flow is outside the flow range of the performance chart at the current speed
   * (extrapolated). The speed itself is not checked. Use {@link #isSpeedExtrapolated()} for that.
   *
   * @return {@code true} if the chart flow status is an extrapolation, {@code false} otherwise
   */
  public boolean isChartExtrapolated() {
    String status = getChartFlowStatus();
    return status.startsWith("EXTRAPOLATED");
  }

  /**
   * Check whether the current speed is outside the measured speed lines of the performance chart. Head and efficiency
   * are then fan-law extrapolations. This happens when a speed is set outside the chart, and when
   * {@link #setSolveSpeed(boolean)} needs another speed to reach the outlet pressure, which is always the case for a
   * single-speed chart unless the target lies on that speed line. A relative tolerance of 0.1 percent is allowed.
   *
   * @return {@code true} if a chart is in use and the speed is outside its speed range
   */
  public boolean isSpeedExtrapolated() {
    if (compressorChart == null || !compressorChart.isUseCompressorChart()) {
      return false;
    }
    double minimum = compressorChart.getMinSpeedCurve();
    double maximum = compressorChart.getMaxSpeedCurve();
    return (minimum > 0.0 && speed < minimum * 0.999) || (maximum > 0.0 && speed > maximum * 1.001);
  }

  /**
   * Log a warning the first time a result uses the chart beyond its speed range or past its last flow point.
   */
  private void warnIfOutsideChart() {
    if (compressorChart == null || !compressorChart.isUseCompressorChart()) {
      outsideChartWarned = false;
      return;
    }
    boolean speedOutside = isSpeedExtrapolated();
    String flowStatus = "NO_CHART";
    try {
      flowStatus = getChartFlowStatus();
    } catch (RuntimeException ex) {
      // A diagnostic must never fail a run that produced a result.
      logger.debug("Could not classify chart flow range for {}: {}", getName(), ex.getMessage());
    }
    // Low flow is not reported here; surge protection covers it.
    boolean outside = speedOutside || "EXTRAPOLATED_HIGH_FLOW".equals(flowStatus);
    if (outside && !outsideChartWarned) {
      logger.warn(
          "Compressor {} operates outside its chart: speed {} rpm (chart {} to {} rpm), flow status {}. "
              + "Head and efficiency are extrapolated.",
          getName(), speed, compressorChart.getMinSpeedCurve(), compressorChart.getMaxSpeedCurve(), flowStatus);
    }
    outsideChartWarned = outside;
  }

  /**
   * Setter for the field <code>compressorChart</code>.
   *
   * @param compressorChart a {@link neqsim.process.equipment.compressor.CompressorChartInterface} object
   */
  public void setCompressorChart(CompressorChartInterface compressorChart) {
    this.compressorChart = compressorChart;
    // Another map gives another result, so the next run must recalculate.
    lastInletComposition = null;
  }

  /**
   * Get the compressor chart library (bundle) for this compressor, creating an empty one on first access. The library
   * lets the compressor hold several named performance charts (e.g. vendor expected, as-tested, field-fitted) and
   * switch between them with {@link #selectChart(String)}.
   *
   * @return the chart library (never null)
   */
  public CompressorChartLibrary getChartLibrary() {
    if (chartLibrary == null) {
      chartLibrary = new CompressorChartLibrary(getName() + " chart library");
    }
    return chartLibrary;
  }

  /**
   * Set the compressor chart library (bundle) for this compressor.
   *
   * @param library the chart library
   */
  public void setChartLibrary(CompressorChartLibrary library) {
    this.chartLibrary = library;
  }

  /**
   * Add a named chart to this compressor's library.
   *
   * @param name the unique chart name
   * @param chart the chart to store
   * @return this compressor for chaining
   */
  public Compressor addChart(String name, CompressorChartInterface chart) {
    getChartLibrary().add(name, chart);
    return this;
  }

  /**
   * Add a named chart with descriptive metadata to this compressor's library.
   *
   * @param name the unique chart name
   * @param chart the chart to store
   * @param metadata descriptive metadata (may be null)
   * @return this compressor for chaining
   */
  public Compressor addChart(String name, CompressorChartInterface chart, CompressorChartMetadata metadata) {
    getChartLibrary().add(name, chart, metadata);
    return this;
  }

  /**
   * Select (switch to) a chart from this compressor's library by name and make it the active performance chart. This is
   * the professional, one-call way to switch between vendor curve bundles.
   *
   * @param name the chart name in the library
   * @return the selected chart
   * @throws IllegalArgumentException if no chart with that name exists in the library
   */
  public CompressorChartInterface selectChart(String name) {
    CompressorChartInterface chart = getChartLibrary().select(name);
    setCompressorChart(chart);
    chart.setUseCompressorChart(true);
    setUsePolytropicCalc(true);
    return chart;
  }

  /**
   * Get the names of the charts available in this compressor's library.
   *
   * @return a list of chart names (empty if no library has been created)
   */
  public java.util.List<String> getAvailableCharts() {
    return chartLibrary == null ? new java.util.ArrayList<String>() : chartLibrary.getNames();
  }

  /**
   * Get the name of the currently selected library chart.
   *
   * @return the selected chart name, or null if no library has been created
   */
  public String getSelectedChartName() {
    return chartLibrary == null ? null : chartLibrary.getSelectedName();
  }

  /**
   * Save compressor chart to a CSV file.
   *
   * <p>
   * The CSV format is compatible with {@link CompressorChartReader} for loading:
   * </p>
   *
   * <pre>
   * speed;flow;head;polyEff
   * 2000.00;9598.75;33.36;78.30
   * ...
   * </pre>
   *
   * @param filePath the path to save the CSV file
   * @throws java.io.IOException if file cannot be written
   */
  public void saveCompressorChartToCsv(String filePath) throws java.io.IOException {
    if (compressorChart == null || !compressorChart.isUseCompressorChart()) {
      throw new IllegalStateException("No compressor chart available to save");
    }

    double[] speeds = compressorChart.getSpeeds();
    double[][] flows = compressorChart.getFlows();
    double[][] heads = compressorChart.getHeads();
    double[][] efficiencies = compressorChart.getPolytropicEfficiencies();

    try (java.io.PrintWriter writer = new java.io.PrintWriter(filePath)) {
      // Write header
      writer.println("speed;flow;head;polyEff");

      // Write data points for each speed curve
      for (int i = 0; i < speeds.length; i++) {
        if (flows != null && flows[i] != null) {
          for (int j = 0; j < flows[i].length; j++) {
            writer.println(String.format(java.util.Locale.US, "%.2f;%.2f;%.2f;%.2f", speeds[i], flows[i][j],
                heads[i][j], efficiencies[i][j]));
          }
        }
      }
    }
  }

  /**
   * Save compressor chart to a JSON file.
   *
   * <p>
   * The JSON format includes metadata (name, head unit, max design power) and is compatible with
   * {@link CompressorChartJsonReader} for loading:
   * </p>
   *
   * <pre>
   * {
   *   "compressorName": "Compressor Name",
   *   "headUnit": "kJ/kg",
   *   "maxDesignPower_kW": 16619.42,
   *   "speedCurves": [...]
   * }
   * </pre>
   *
   * @param filePath the path to save the JSON file
   * @throws java.io.IOException if file cannot be written
   */
  public void saveCompressorChartToJson(String filePath) throws java.io.IOException {
    if (compressorChart == null || !compressorChart.isUseCompressorChart()) {
      throw new IllegalStateException("No compressor chart available to save");
    }

    double[] speeds = compressorChart.getSpeeds();
    double[][] flows = compressorChart.getFlows();
    double[][] heads = compressorChart.getHeads();
    double[][] efficiencies = compressorChart.getPolytropicEfficiencies();

    try (java.io.PrintWriter writer = new java.io.PrintWriter(filePath)) {
      StringBuilder json = new StringBuilder();
      json.append("{\n");
      json.append("  \"compressorName\": \"").append(getName()).append("\",\n");
      json.append("  \"headUnit\": \"").append(compressorChart.getHeadUnit()).append("\",\n");
      json.append("  \"maxDesignPower_kW\": ").append(getMechanicalDesign().maxDesignPower).append(",\n");
      json.append("  \"speedCurves\": [\n");

      for (int i = 0; i < speeds.length; i++) {
        json.append("    {\n");
        json.append("      \"speed_rpm\": ").append(speeds[i]).append(",\n");
        json.append("      \"flow_m3h\": [");
        for (int j = 0; j < flows[i].length; j++) {
          json.append(String.format(java.util.Locale.US, "%.2f", flows[i][j]));
          if (j < flows[i].length - 1) {
            json.append(", ");
          }
        }
        json.append("],\n");
        json.append("      \"head_kJkg\": [");
        for (int j = 0; j < heads[i].length; j++) {
          json.append(String.format(java.util.Locale.US, "%.2f", heads[i][j]));
          if (j < heads[i].length - 1) {
            json.append(", ");
          }
        }
        json.append("],\n");
        json.append("      \"polytropicEfficiency_pct\": [");
        for (int j = 0; j < efficiencies[i].length; j++) {
          json.append(String.format(java.util.Locale.US, "%.2f", efficiencies[i][j]));
          if (j < efficiencies[i].length - 1) {
            json.append(", ");
          }
        }
        json.append("]\n");
        json.append("    }");
        if (i < speeds.length - 1) {
          json.append(",");
        }
        json.append("\n");
      }
      json.append("  ]\n");
      json.append("}");
      writer.print(json.toString());
    }
  }

  /**
   * Load compressor chart from a CSV file.
   *
   * <p>
   * The CSV format should match the output of {@link #saveCompressorChartToCsv(String)}:
   * </p>
   *
   * <pre>
   * speed;flow;head;polyEff
   * 2000.00;9598.75;33.36;78.30
   * ...
   * </pre>
   *
   * @param filePath the path to the CSV file
   * @throws Exception if file cannot be read or parsed
   */
  public void loadCompressorChartFromCsv(String filePath) throws Exception {
    CompressorChartReader reader = new CompressorChartReader(filePath);
    reader.setCurvesToCompressor(this);
    compressorChart.setUseCompressorChart(true);
    // Reinitialize constraints so min/max speed limits reflect the loaded chart curves
    reinitializeCapacityConstraints();
  }

  /**
   * Load compressor chart from a JSON file.
   *
   * <p>
   * The JSON format should match the output of {@link #saveCompressorChartToJson(String)}. This method also restores
   * the maxDesignPower if present in the JSON file.
   * </p>
   *
   * @param filePath the path to the JSON file
   * @throws Exception if file cannot be read or parsed
   */
  public void loadCompressorChartFromJson(String filePath) throws Exception {
    CompressorChartJsonReader reader = new CompressorChartJsonReader(filePath);
    reader.setCurvesToCompressor(this);
    compressorChart.setUseCompressorChart(true);
    // Reinitialize constraints so min/max speed limits reflect the loaded chart curves
    reinitializeCapacityConstraints();
  }

  /**
   * Load compressor chart from a JSON string.
   *
   * @param jsonString the JSON string containing chart data
   * @throws Exception if JSON cannot be parsed
   */
  public void loadCompressorChartFromJsonString(String jsonString) throws Exception {
    CompressorChartJsonReader reader = new CompressorChartJsonReader(jsonString, true);
    reader.setCurvesToCompressor(this);
    compressorChart.setUseCompressorChart(true);
    // Reinitialize constraints so min/max speed limits reflect the loaded chart curves
    reinitializeCapacityConstraints();
  }

  /**
   * Get the compressor chart as a JSON string.
   *
   * @return JSON string representation of the compressor chart
   */
  public String getCompressorChartAsJson() {
    if (compressorChart == null || !compressorChart.isUseCompressorChart()) {
      return "{}";
    }

    double[] speeds = compressorChart.getSpeeds();
    double[][] flows = compressorChart.getFlows();
    double[][] heads = compressorChart.getHeads();
    double[][] efficiencies = compressorChart.getPolytropicEfficiencies();

    StringBuilder json = new StringBuilder();
    json.append("{\n");
    json.append("  \"compressorName\": \"").append(getName()).append("\",\n");
    json.append("  \"chartType\": \"").append(compressorChart.getClass().getSimpleName()).append("\",\n");
    json.append("  \"headUnit\": \"").append(compressorChart.getHeadUnit()).append("\",\n");
    json.append("  \"maxDesignPower_kW\": ").append(getMechanicalDesign().maxDesignPower).append(",\n");

    // Reference conditions
    json.append("  \"referenceConditions\": {\n");
    double[] conditions = compressorChart.getChartConditions();
    if (conditions != null && conditions.length >= 4) {
      json.append("    \"molecularWeight\": ").append(conditions[0]).append(",\n");
      json.append("    \"temperature_K\": ").append(conditions[1]).append(",\n");
      json.append("    \"pressure_bara\": ").append(conditions[2]).append(",\n");
      json.append("    \"compressibilityZ\": ").append(conditions[3]).append("\n");
    }
    json.append("  },\n");

    // Speed curves
    json.append("  \"speedCurves\": [\n");
    if (speeds != null) {
      for (int i = 0; i < speeds.length; i++) {
        json.append("    {\n");
        json.append("      \"speed_rpm\": ").append(speeds[i]).append(",\n");

        json.append("      \"flow_m3h\": [");
        if (flows != null && flows[i] != null) {
          for (int j = 0; j < flows[i].length; j++) {
            json.append(String.format(java.util.Locale.US, "%.2f", flows[i][j]));
            if (j < flows[i].length - 1) {
              json.append(", ");
            }
          }
        }
        json.append("],\n");

        json.append("      \"head_kJkg\": [");
        if (heads != null && heads[i] != null) {
          for (int j = 0; j < heads[i].length; j++) {
            json.append(String.format(java.util.Locale.US, "%.2f", heads[i][j]));
            if (j < heads[i].length - 1) {
              json.append(", ");
            }
          }
        }
        json.append("],\n");

        json.append("      \"polytropicEfficiency_pct\": [");
        if (efficiencies != null && efficiencies[i] != null) {
          for (int j = 0; j < efficiencies[i].length; j++) {
            json.append(String.format(java.util.Locale.US, "%.2f", efficiencies[i][j]));
            if (j < efficiencies[i].length - 1) {
              json.append(", ");
            }
          }
        }
        json.append("]\n");

        json.append("    }");
        if (i < speeds.length - 1) {
          json.append(",");
        }
        json.append("\n");
      }
    }
    json.append("  ],\n");

    // Surge curve (flow/head arrays included when available, so consumers do not have to
    // reconstruct the surge line from the lowest-flow point of each speed curve).
    SafeSplineSurgeCurve surge = compressorChart.getSurgeCurve();
    json.append("  \"surgeCurve\": { \"active\": ").append(surge != null);
    if (surge != null && surge.getSortedFlow() != null && surge.getSortedHead() != null
        && surge.getSortedFlow().length > 0) {
      json.append(", \"flow_m3h\": ");
      appendDoubleArray(json, surge.getSortedFlow());
      json.append(", \"head_kJkg\": ");
      appendDoubleArray(json, surge.getSortedHead());
    }
    json.append(" },\n");

    // Stonewall (choke) curve (flow/head arrays included when a spline stonewall curve is present).
    StoneWallCurve stone = compressorChart.getStoneWallCurve();
    json.append("  \"stonewallCurve\": { \"active\": ").append(stone != null && stone.isActive());
    if (stone instanceof SafeSplineStoneWallCurve) {
      SafeSplineStoneWallCurve splineStone = (SafeSplineStoneWallCurve) stone;
      if (splineStone.getSortedFlow() != null && splineStone.getSortedHead() != null
          && splineStone.getSortedFlow().length > 0) {
        json.append(", \"flow_m3h\": ");
        appendDoubleArray(json, splineStone.getSortedFlow());
        json.append(", \"head_kJkg\": ");
        appendDoubleArray(json, splineStone.getSortedHead());
      }
    }
    json.append(" }\n");

    json.append("}");

    return json.toString();
  }

  /**
   * Append a double array to a JSON string builder as a bracketed, comma-separated list with two-decimal US-locale
   * formatting.
   *
   * @param json the string builder to append to
   * @param values the values to append
   */
  private static void appendDoubleArray(StringBuilder json, double[] values) {
    json.append("[");
    for (int i = 0; i < values.length; i++) {
      json.append(String.format(java.util.Locale.US, "%.2f", values[i]));
      if (i < values.length - 1) {
        json.append(", ");
      }
    }
    json.append("]");
  }

  /** {@inheritDoc} */
  @Override
  public AntiSurge getAntiSurge() {
    return antiSurge;
  }

  /**
   * Calculates the inlet flow that the compressor map sees with the embedded anti-surge control.
   *
   * <p>
   * The rule equals the fixed-speed calculation: when the net flow is inside surge at the given speed, the map flow is
   * raised to the surge flow times the surge control factor. The anti-surge state is not changed, so the method can be
   * used for trial speeds.
   * </p>
   *
   * @param netFlow net suction flow in m3/hr
   * @param trialSpeed compressor speed in rpm
   * @return the net flow when no recycle is needed, the controlled gross flow in m3/hr when it is, or NaN when no
   * protected flow exists at this speed
   */
  private double antiSurgeProtectedFlow(double netFlow, double trialSpeed) {
    if (!getAntiSurge().isActive()) {
      return netFlow;
    }
    double mapFlow = netFlow;
    for (int attempt = 0; attempt <= MAX_ANTI_SURGE_FLOW_ATTEMPTS; attempt++) {
      double chartHead = applyInletGuideVaneHead(getCompressorChart().getPolytropicHead(mapFlow, trialSpeed));
      if (!getCompressorChart().getSurgeCurve().isSurge(chartHead, mapFlow)) {
        return mapFlow;
      }
      double controlledFlow = getAntiSurge().getSurgeControlFactor()
          * getCompressorChart().getSurgeCurve().getSurgeFlow(chartHead);
      if (!Double.isFinite(controlledFlow) || controlledFlow <= mapFlow) {
        return Double.NaN;
      }
      mapFlow = controlledFlow;
    }
    return Double.NaN;
  }

  /**
   * isSurge.
   *
   * @param flow a double
   * @param head a double
   * @return a boolean
   */
  public boolean isSurge(double flow, double head) {
    getAntiSurge().setSurge(getCompressorChart().getSurgeCurve().isSurge(flow, head));
    return getAntiSurge().isSurge();
  }

  /** {@inheritDoc} */
  @Override
  public double getDistanceToSurge() {
    // For single speed compressors, surge curve is not active, so use
    // getSurgeFlowAtSpeed
    if (!getCompressorChart().getSurgeCurve().isActive()) {
      double surgeFlowAtSpeed = applyInletGuideVaneSurgeFlow(getCompressorChart().getSurgeFlowAtSpeed(getSpeed()));
      if (surgeFlowAtSpeed > 0) {
        return getInletStream().getFlowRate("m3/hr") / surgeFlowAtSpeed - 1.0;
      }
      return Double.POSITIVE_INFINITY; // No surge data available
    }
    // For multi-speed compressors, use the surge curve interpolation
    return getInletStream().getFlowRate("m3/hr")
        / applyInletGuideVaneSurgeFlow(getCompressorChart().getSurgeCurve().getSurgeFlow(getHeadInChartUnit())) - 1;
  }

  /**
   * Distance to surge, guarded against silently trusting an extrapolated compressor chart.
   *
   * <p>
   * {@link #getDistanceToSurge()} evaluates the chart's surge curve at the current operating point even when that point
   * lies outside the chart's valid flow/speed range (e.g. an auto-generated single-design-point chart driven far
   * off-design during a transient such as a driver-trip coastdown screening). In that region the returned margin can be
   * numerically finite but is not physically meaningful, which is easy to miss in an automated sweep. This method
   * returns {@link Double#NaN} instead whenever {@link #isChartExtrapolated()} is {@code true}, so callers can
   * distinguish "outside the validated chart envelope" from a genuine surge-margin result without re-implementing the
   * flow-range check themselves.
   * </p>
   *
   * @return the surge margin from {@link #getDistanceToSurge()}, or {@link Double#NaN} when the current operating point
   * is outside the compressor chart's validated flow/speed range
   */
  public double getValidatedDistanceToSurge() {
    if (isChartExtrapolated()) {
      return Double.NaN;
    }
    return getDistanceToSurge();
  }

  /** {@inheritDoc} */
  @Override
  public double getSurgeFlowRateMargin() {
    return getInletStream().getFlowRate("m3/hr")
        - applyInletGuideVaneSurgeFlow(getCompressorChart().getSurgeCurve().getSurgeFlow(getHeadInChartUnit()));
  }

  /** {@inheritDoc} */
  @Override
  public double getSurgeFlowRate() {
    return applyInletGuideVaneSurgeFlow(getCompressorChart().getSurgeCurve().getSurgeFlow(getHeadInChartUnit()));
  }

  /** {@inheritDoc} */
  @Override
  public double getSurgeFlowRateStd() {
    return getCompressorChart().getSurgeCurve().getSurgeFlow(getHeadInChartUnit()) * getInletPressure() / 1.01325
        * 288.15 / getInletTemperature() * 1.0 / getInletStream().getFluid().getZvolcorr();
  }

  /**
   * Set the inlet-guide-vane (IGV) opening fraction. {@code 1.0} is fully open (the fully-open chart, no correction);
   * lower values close the vanes, which at a fixed speed reduces head and efficiency and lowers the surge flow. The
   * corrections are applied to the chart-based (fixed-speed) operating point through the configured
   * {@link InletGuideVaneModel}.
   *
   * @param opening the opening fraction, clamped to {@code [0, 1]}
   */
  public void setInletGuideVaneOpening(double opening) {
    this.inletGuideVaneOpening = Math.max(0.0, Math.min(1.0, opening));
    if (guideVaneChart != null && guideVaneChart.getNumberOfPositions() > 0) {
      // A vendor IGV-position chart family is attached: rebuild the active chart at this opening.
      // The parametric model is bypassed (the chart already encodes the IGV effect).
      setCompressorChart(guideVaneChart.getChartAtOpening(this.inletGuideVaneOpening));
    }
  }

  /**
   * Attach a vendor IGV-position chart family. When set, the compressor chart is rebuilt from the family at the current
   * opening (and on every {@link #setInletGuideVaneOpening(double)}), and the parametric {@link InletGuideVaneModel}
   * corrections are bypassed so the IGV effect is not double-counted.
   *
   * @param chartFamily the IGV chart family, or {@code null} to detach it
   */
  public void setInletGuideVaneChart(CompressorChartIGV chartFamily) {
    this.guideVaneChart = chartFamily;
    if (chartFamily != null && chartFamily.getNumberOfPositions() > 0) {
      setCompressorChart(chartFamily.getChartAtOpening(this.inletGuideVaneOpening));
    }
  }

  /**
   * Get the attached vendor IGV-position chart family.
   *
   * @return the IGV chart family, or {@code null} if none is attached
   */
  public CompressorChartIGV getInletGuideVaneChart() {
    return guideVaneChart;
  }

  /**
   * Get the inlet-guide-vane opening fraction ({@code 1.0} = fully open).
   *
   * @return the opening fraction
   */
  public double getInletGuideVaneOpening() {
    return inletGuideVaneOpening;
  }

  /**
   * Set the inlet-guide-vane opening from a guide-vane angle (deg), using the configured {@link InletGuideVaneModel}
   * open/closed reference angles.
   *
   * @param angleDeg the guide-vane angle in degrees
   */
  public void setGuideVaneAngle(double angleDeg) {
    setInletGuideVaneOpening(inletGuideVaneModel.openingFromAngle(angleDeg));
  }

  /**
   * Get the guide-vane angle (deg) corresponding to the current opening, using the configured
   * {@link InletGuideVaneModel}.
   *
   * @return the guide-vane angle in degrees
   */
  public double getGuideVaneAngle() {
    return inletGuideVaneModel.angleFromOpening(inletGuideVaneOpening);
  }

  /**
   * Get the parametric inlet-guide-vane model (head / efficiency / surge-flow sensitivities).
   *
   * @return the IGV model
   */
  public InletGuideVaneModel getInletGuideVaneModel() {
    return inletGuideVaneModel;
  }

  /**
   * Set the parametric inlet-guide-vane model.
   *
   * @param model the IGV model (must not be {@code null})
   */
  public void setInletGuideVaneModel(InletGuideVaneModel model) {
    if (model != null) {
      this.inletGuideVaneModel = model;
    }
  }

  /**
   * Apply the IGV head correction to a fully-open chart head.
   *
   * @param head the fully-open chart head
   * @return the IGV-corrected head
   */
  private double applyInletGuideVaneHead(double head) {
    if (guideVaneChart != null || inletGuideVaneOpening >= 1.0 || inletGuideVaneModel == null) {
      return head;
    }
    return head * inletGuideVaneModel.headMultiplier(inletGuideVaneOpening);
  }

  /**
   * Apply the IGV efficiency correction to a fully-open chart polytropic efficiency (in percent).
   *
   * @param efficiencyPercent the fully-open chart polytropic efficiency in percent
   * @return the IGV-corrected efficiency in percent (clamped to a small positive value)
   */
  private double applyInletGuideVaneEfficiency(double efficiencyPercent) {
    if (guideVaneChart != null || inletGuideVaneOpening >= 1.0 || inletGuideVaneModel == null) {
      return efficiencyPercent;
    }
    double corrected = efficiencyPercent + 100.0 * inletGuideVaneModel.efficiencyDelta(inletGuideVaneOpening);
    return Math.max(1.0, corrected);
  }

  /**
   * Apply the IGV surge-flow correction to a fully-open surge flow.
   *
   * @param surgeFlow the fully-open surge flow
   * @return the IGV-corrected surge flow
   */
  private double applyInletGuideVaneSurgeFlow(double surgeFlow) {
    if (guideVaneChart != null || inletGuideVaneOpening >= 1.0 || inletGuideVaneModel == null) {
      return surgeFlow;
    }
    return surgeFlow * inletGuideVaneModel.surgeFlowMultiplier(inletGuideVaneOpening);
  }

  /**
   * Set the anti-surge control-line flow margin.
   *
   * <p>
   * The anti-surge control line sits a fixed flow margin to the right of the surge line; it is the line the anti-surge
   * controller acts on. A margin of {@code 0.10} places the control line 10 % above the surge flow. A value of 0
   * disables the control-line concept.
   * </p>
   *
   * @param fraction control-line flow margin as a fraction of surge flow (must be &gt;= 0)
   */
  public void setSurgeControlMargin(double fraction) {
    if (fraction < 0) {
      throw new IllegalArgumentException("surgeControlMargin can not be less than 0");
    }
    this.surgeControlMargin = fraction;
    this.surgeControlMarginSet = true;
  }

  /**
   * Get the anti-surge control-line flow margin (fraction of surge flow).
   *
   * @return the control-line flow margin as a fraction of surge flow
   */
  public double getSurgeControlMargin() {
    return surgeControlMargin;
  }

  /**
   * Check whether the anti-surge control-line margin has been set explicitly on this compressor.
   *
   * <p>
   * Consumers that carry their own historical default margin (for example {@link AntiSurgeRecycleCalculator} and
   * {@link CompressorConstraintConfig}) use this to let an explicit compressor setting win while still distinguishing
   * it from the unconfigured default of 0.
   * </p>
   *
   * @return true if {@link #setSurgeControlMargin(double)} has been called
   */
  public boolean isSurgeControlMarginSet() {
    return surgeControlMarginSet;
  }

  /**
   * Get the anti-surge control-line flow at the current operating head.
   *
   * <p>
   * Computed as {@code surgeFlow * (1 + surgeControlMargin)} where the surge flow is taken at the current polytropic
   * head from the compressor chart surge curve.
   * </p>
   *
   * @return the control-line inlet volumetric flow (m3/hr)
   */
  public double getControlLineFlow() {
    return getSurgeFlowRate() * (1.0 + surgeControlMargin);
  }

  /**
   * Get the distance from the current operating point to the anti-surge control line.
   *
   * <p>
   * Defined analogously to {@link #getDistanceToSurge()} as {@code inletFlow / controlLineFlow - 1}. A positive value
   * means the operating point is to the right of the control line (the anti-surge valve can be closed); a negative
   * value means the control line is encroached and recycle is required.
   * </p>
   *
   * @return the fractional distance to the control line (dimensionless)
   */
  public double getDistanceToControlLine() {
    double controlFlow = getControlLineFlow();
    if (!(controlFlow > 0)) {
      return Double.POSITIVE_INFINITY;
    }
    return getInletStream().getFlowRate("m3/hr") / controlFlow - 1.0;
  }

  /**
   * Screening estimate of the recycle mass fraction required to hold the operating point on the anti-surge control
   * line.
   *
   * <p>
   * If the natural operating point already sits to the right of the control line, no recycle is needed and this returns
   * 0. Otherwise it returns {@code (controlFlow - inletFlow) / controlFlow}, i.e. the fraction of the total suction
   * flow that must be recycled (volumetric fraction, used here as a screening proxy for the mass fraction).
   * </p>
   *
   * @return the required recycle fraction of total suction flow (0 to 1)
   */
  public double getRequiredRecycleFractionToControlLine() {
    double controlFlow = getControlLineFlow();
    if (!(controlFlow > 0)) {
      return 0.0;
    }
    double inletFlow = getInletStream().getFlowRate("m3/hr");
    if (inletFlow >= controlFlow) {
      return 0.0;
    }
    return (controlFlow - inletFlow) / controlFlow;
  }

  /**
   * Screening estimate of the shaft power wasted by anti-surge recycle.
   *
   * <p>
   * When the anti-surge valve recycles, the compressor pumps the process throughput plus the recycle mass; the recycle
   * mass is compressed and then throttled back to suction, so its compression work is lost. At fixed head and
   * efficiency the wasted power scales with the recycle fraction of the total suction flow:
   * {@code P_wasted = P_shaft * recycleFraction}.
   * </p>
   *
   * @param recycleFraction recycle flow as a fraction of the total suction flow (0 to 1)
   * @param unit power unit understood by {@link #getPower(String)} (e.g. "kW", "MW")
   * @return the wasted shaft power in the requested unit
   */
  public double getAntiSurgeRecyclePower(double recycleFraction, String unit) {
    if (recycleFraction < 0) {
      recycleFraction = 0.0;
    }
    return getPower(unit) * recycleFraction;
  }

  /**
   * Screening estimate of the heat duty the recycle cooler must reject due to anti-surge recycle.
   *
   * <p>
   * The heat rejected by the recycle cooler equals the enthalpy rise of the recycled gas across the compressor, which
   * at the screening level equals the wasted shaft work ({@link #getAntiSurgeRecyclePower(double, String)}).
   * </p>
   *
   * @param recycleFraction recycle flow as a fraction of the total suction flow (0 to 1)
   * @param unit power/duty unit understood by {@link #getPower(String)} (e.g. "kW", "MW")
   * @return the recycle cooler heat duty in the requested unit
   */
  public double getAntiSurgeRecycleHeatDuty(double recycleFraction, String unit) {
    return getAntiSurgeRecyclePower(recycleFraction, unit);
  }

  @Override
  public boolean isStoneWall() {
    StoneWallCurve stoneWallCurve = getCompressorChart().getStoneWallCurve();
    if (stoneWallCurve == null || !stoneWallCurve.isActive()) {
      return false;
    }
    double head = getHeadInChartUnit();
    double flow = getInletStream().getFlowRate("m3/hr");
    if (Double.isNaN(head) || Double.isNaN(flow)) {
      return false;
    }
    return stoneWallCurve.isStoneWall(head, flow);
  }

  /**
   * Polytropic head of the present operating point in the unit of the compressor map.
   *
   * <p>
   * The surge and stone wall curves of a map are given in its head unit, metres or kJ/kg, while
   * {@link #getPolytropicFluidHead()} is always in kJ/kg. Without a map in use the head unit has no meaning, and curves
   * that stand alone are read in kJ/kg.
   * </p>
   *
   * @return polytropic head in metres or kJ/kg
   */
  private double getHeadInChartUnit() {
    double head = getPolytropicFluidHead();
    CompressorChartInterface chart = getCompressorChart();
    return chart.isUseCompressorChart() && "meter".equals(chart.getHeadUnit()) ? head * 1000.0 / 9.81 : head;
  }

  /**
   * Calculate the distance to the stone wall (choke) limit at the running speed.
   *
   * <p>
   * The value is a ratio. For example, 0.5 means that the stone wall flow is 50% above the current flow. A negative
   * value means that the compressor is choked.
   * </p>
   *
   * <p>
   * The stone wall flow is where the speed line of the running speed ends, or where it meets the stone wall curve if
   * that comes first. Outside the speeds of the map, the end of the nearest speed line is moved with the fan law when a
   * stone wall curve is active.
   * </p>
   *
   * @return distance to stone wall as a ratio (stone wall flow / current flow - 1), or positive infinity when the map
   * has no stone wall data
   */
  public double getDistanceToStoneWall() {
    double stoneWallFlow = CompressorChokeFlow.atSpeed(getCompressorChart(), getSpeed(), this::applyInletGuideVaneHead);
    if (stoneWallFlow > 0) {
      return stoneWallFlow / getInletStream().getFlowRate("m3/hr") - 1.0;
    }
    return Double.POSITIVE_INFINITY; // No stone wall data available
  }

  /**
   * isStoneWall.
   *
   * @param flow a double
   * @param head a double
   * @return a boolean
   */
  public boolean isStoneWall(double flow, double head) {
    return getCompressorChart().getStoneWallCurve().isStoneWall(flow, head);
  }

  /**
   * Safely evaluate a {@code double}-valued supplier, returning {@link Double#NaN} when the underlying calculation
   * throws or is not yet initialised.
   *
   * <p>
   * This is intended for the machine-readable operating-point accessors, which are frequently called by automation/AI
   * agents before every quantity has been initialised. Returning {@code NaN} instead of propagating an exception keeps
   * the result object usable.
   * </p>
   *
   * @param supplier the calculation to evaluate
   * @return the evaluated value, or {@link Double#NaN} if evaluation fails
   */
  private double safeDouble(java.util.function.DoubleSupplier supplier) {
    try {
      return supplier.getAsDouble();
    } catch (Exception | StackOverflowError ex) {
      return Double.NaN;
    }
  }

  /**
   * Safely evaluate a {@code boolean}-valued supplier, returning {@code false} when the underlying calculation throws.
   *
   * @param supplier the calculation to evaluate
   * @return the evaluated value, or {@code false} if evaluation fails
   */
  private boolean safeBoolean(java.util.function.BooleanSupplier supplier) {
    try {
      return supplier.getAsBoolean();
    } catch (Exception | StackOverflowError ex) {
      return false;
    }
  }

  /**
   * Return a structured, machine-readable snapshot of the compressor operating point.
   *
   * <p>
   * This is a single aggregation of the quantities an analyst or AI agent normally extracts one call at a time (flow,
   * head, speed, efficiency, power) together with the compressor-map constraint picture ({@link #getDistanceToSurge()},
   * {@link #getDistanceToStoneWall()}, {@link #isSurge()}, {@link #isStoneWall()}). The intent is that the question "is
   * this machine feasible at this operating point?" becomes a field ({@code withinChart} / {@code limitingConstraint})
   * instead of a re-implementation in client code.
   * </p>
   *
   * <p>
   * Keys carry their unit in the name (for example {@code flow_m3hr}, {@code head_kJkg}, {@code power_MW}). Values that
   * cannot be evaluated are returned as {@link Double#NaN}. When no compressor chart is in use the chart-related fields
   * are still present: {@code chartActive} is {@code false}, {@code withinChart} is {@code true} (no map limit to
   * violate) and {@code limitingConstraint} is {@code "no_chart"}.
   * </p>
   *
   * <table>
   * <caption>Operating-point keys</caption>
   * <tr>
   * <th>Key</th>
   * <th>Meaning</th>
   * </tr>
   * <tr>
   * <td>flow_m3hr</td>
   * <td>Actual inlet volumetric flow rate</td>
   * </tr>
   * <tr>
   * <td>head_kJkg</td>
   * <td>Polytropic fluid head</td>
   * </tr>
   * <tr>
   * <td>speed_rpm</td>
   * <td>Shaft speed</td>
   * </tr>
   * <tr>
   * <td>polytropicEfficiency</td>
   * <td>Polytropic efficiency (fraction)</td>
   * </tr>
   * <tr>
   * <td>power_MW / power_kW</td>
   * <td>Shaft power</td>
   * </tr>
   * <tr>
   * <td>outletPressure_bara</td>
   * <td>Discharge pressure</td>
   * </tr>
   * <tr>
   * <td>outletTemperature_C</td>
   * <td>Discharge temperature</td>
   * </tr>
   * <tr>
   * <td>distanceToSurge</td>
   * <td>(flow/surgeFlow - 1); negative means in surge</td>
   * </tr>
   * <tr>
   * <td>distanceToStoneWall</td>
   * <td>(stoneWallFlow/flow - 1); negative means choked</td>
   * </tr>
   * <tr>
   * <td>surgeFlowRate_m3hr</td>
   * <td>Surge flow at current head</td>
   * </tr>
   * <tr>
   * <td>surgeFlowRateMargin_m3hr</td>
   * <td>flow - surgeFlow</td>
   * </tr>
   * <tr>
   * <td>chartActive</td>
   * <td>Whether a compressor chart is in use</td>
   * </tr>
   * <tr>
   * <td>withinChart</td>
   * <td>True when not in surge and not in stone wall</td>
   * </tr>
   * <tr>
   * <td>limitingConstraint</td>
   * <td>"surge", "stonewall", "none" or "no_chart"</td>
   * </tr>
   * <tr>
   * <td>chartFlowStatus</td>
   * <td>{@link #getChartFlowStatus()}; reports flow past the chart also without a stone wall curve</td>
   * </tr>
   * <tr>
   * <td>speedExtrapolated</td>
   * <td>{@link #isSpeedExtrapolated()}</td>
   * </tr>
   * </table>
   *
   * @return an ordered map describing the operating point (never {@code null})
   */
  public Map<String, Object> getOperatingPoint() {
    Map<String, Object> point = new LinkedHashMap<String, Object>();
    point.put("schemaVersion", "1.1");
    point.put("name", getName());

    final StreamInterface in = getInletStream();
    point.put("flow_m3hr", in == null ? Double.NaN : safeDouble(() -> in.getFlowRate("m3/hr")));
    point.put("head_kJkg", safeDouble(this::getPolytropicFluidHead));
    point.put("speed_rpm", safeDouble(this::getSpeed));
    point.put("polytropicEfficiency", safeDouble(this::getPolytropicEfficiency));
    point.put("power_MW", safeDouble(() -> getPower("MW")));
    point.put("power_kW", safeDouble(() -> getPower("kW")));
    point.put("outletPressure_bara", safeDouble(this::getOutletPressure));
    point.put("outletTemperature_C", safeDouble(() -> getOutTemperature() - 273.15));

    boolean chartActive = safeBoolean(
        () -> getCompressorChart() != null && getCompressorChart().isUseCompressorChart());
    point.put("chartActive", chartActive);
    String chartFlowStatus = "NO_CHART";
    try {
      chartFlowStatus = getChartFlowStatus();
    } catch (RuntimeException ex) {
      logger.debug("Could not classify chart flow range for {}: {}", getName(), ex.getMessage());
    }
    point.put("chartFlowStatus", chartFlowStatus);
    point.put("speedExtrapolated", safeBoolean(this::isSpeedExtrapolated));

    double distanceToSurge = safeDouble(this::getDistanceToSurge);
    double distanceToStoneWall = safeDouble(this::getDistanceToStoneWall);
    point.put("distanceToSurge", distanceToSurge);
    point.put("distanceToStoneWall", distanceToStoneWall);
    point.put("surgeFlowRate_m3hr", safeDouble(this::getSurgeFlowRate));
    point.put("surgeFlowRateMargin_m3hr", safeDouble(this::getSurgeFlowRateMargin));

    point.put("surgeControlMargin", surgeControlMargin);
    point.put("controlLineFlow_m3hr", safeDouble(this::getControlLineFlow));
    point.put("distanceToControlLine", safeDouble(this::getDistanceToControlLine));

    if (!chartActive) {
      point.put("withinChart", true);
      point.put("limitingConstraint", "no_chart");
    } else {
      boolean inSurge = safeBoolean(this::isSurge);
      boolean inStoneWall = safeBoolean(this::isStoneWall);
      point.put("withinChart", !inSurge && !inStoneWall);
      if (inSurge) {
        point.put("limitingConstraint", "surge");
      } else if (inStoneWall) {
        point.put("limitingConstraint", "stonewall");
      } else {
        point.put("limitingConstraint", "none");
      }
    }
    return point;
  }

  /**
   * Return {@link #getOperatingPoint()} serialised as a JSON string.
   *
   * <p>
   * {@link Double#NaN} and infinite values are serialised (rather than rejected) so the response is always valid for an
   * agent to parse.
   * </p>
   *
   * @return a JSON document describing the compressor operating point
   */
  public String getOperatingPointJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(getOperatingPoint());
  }

  /**
   * Returns an immutable, capacity-aware operating-point result.
   *
   * <p>
   * The result adds pressure-target classification, anti-surge recycle losses, and detached capacity-constraint
   * snapshots to the legacy {@link #getOperatingPoint()} map.
   * </p>
   *
   * @return typed compressor operating-point result
   */
  public CompressorOperatingPointResult getOperatingPointResult() {
    return CompressorOperatingPointResult.from(this);
  }

  /**
   * Returns an immutable operating-point result with a caller-defined pressure tolerance.
   *
   * @param pressureToleranceFraction non-negative relative discharge-pressure tolerance
   * @return typed compressor operating-point result
   */
  public CompressorOperatingPointResult getOperatingPointResult(double pressureToleranceFraction) {
    return CompressorOperatingPointResult.from(this, pressureToleranceFraction);
  }

  /**
   * Setter for the field <code>antiSurge</code>.
   *
   * @param antiSurge a {@link neqsim.process.equipment.compressor.AntiSurge} object
   */
  public void setAntiSurge(AntiSurge antiSurge) {
    this.antiSurge = antiSurge;
  }

  /**
   * Get the safety-factor-corrected surge flow and head at the current compressor speed.
   * <p>
   * This method returns the safe minimum operating point by applying the surge control factor (typically 1.05 for 5%
   * margin) to the surge flow at the current speed. The head is calculated at this safe flow rate using the compressor
   * chart. This is particularly useful for single speed compressors where speed cannot be adjusted to move away from
   * surge.
   * </p>
   *
   * @return A double array with two elements: [0] = safe surge flow (m3/hr), [1] = head at safe flow (kJ/kg or meter
   * depending on chart headUnit)
   */
  public double[] getSafetyFactorCorrectedFlowHeadAtCurrentSpeed() {
    double currentSpeed = getSpeed();
    double surgeFlow = getCompressorChart().getSurgeFlowAtSpeed(currentSpeed);
    double surgeControlFactor = getAntiSurge().getSurgeControlFactor();

    // Apply safety factor to surge flow
    double safeFlow = surgeFlow * surgeControlFactor;

    // Get head at the safe flow rate
    double safeHead = getCompressorChart().getPolytropicHead(safeFlow, currentSpeed);

    return new double[] {safeFlow, safeHead};
  }

  /**
   * Getter for the field <code>speed</code>.
   *
   * @return a double
   */
  public double getSpeed() {
    return speed;
  }

  /**
   * Check if the current compressor speed is higher than the maximum speed in the compressor curves.
   *
   * <p>
   * This method is useful for detecting when the compressor is operating outside its design envelope (requires speed
   * extrapolation beyond the defined curves).
   * </p>
   *
   * @return true if the current speed exceeds the maximum curve speed, false otherwise
   */
  public boolean isHigherThanMaxSpeed() {
    if (getCompressorChart() == null) {
      return false;
    }
    return getCompressorChart().isHigherThanMaxSpeed(getSpeed());
  }

  /**
   * Check if a calculated speed is higher than the maximum speed in the compressor curves.
   *
   * @param calculatedSpeed the speed to check in RPM
   * @return true if the calculated speed exceeds the maximum curve speed, false otherwise
   */
  public boolean isHigherThanMaxSpeed(double calculatedSpeed) {
    if (getCompressorChart() == null) {
      return false;
    }
    return getCompressorChart().isHigherThanMaxSpeed(calculatedSpeed);
  }

  /**
   * Get the ratio of the current compressor speed to the maximum speed in the compressor curves.
   *
   * <p>
   * A ratio greater than 1.0 indicates the speed exceeds the maximum curve speed.
   * </p>
   *
   * @return the ratio speed/maxSpeedCurve (dimensionless), or NaN if chart not set
   */
  public double getRatioToMaxSpeed() {
    if (getCompressorChart() == null) {
      return Double.NaN;
    }
    return getCompressorChart().getRatioToMaxSpeed(getSpeed());
  }

  /**
   * Get the ratio of a calculated speed to the maximum speed in the compressor curves.
   *
   * @param calculatedSpeed the speed to compare in RPM
   * @return the ratio calculatedSpeed/maxSpeedCurve (dimensionless), or NaN if chart not set
   */
  public double getRatioToMaxSpeed(double calculatedSpeed) {
    if (getCompressorChart() == null) {
      return Double.NaN;
    }
    return getCompressorChart().getRatioToMaxSpeed(calculatedSpeed);
  }

  /**
   * Check if the current compressor speed is lower than the minimum speed in the compressor curves.
   *
   * <p>
   * This method is useful for detecting when the compressor is operating below its design envelope (requires speed
   * extrapolation below the defined curves), which may indicate turndown issues.
   * </p>
   *
   * @return true if the current speed is below the minimum curve speed, false otherwise
   */
  public boolean isLowerThanMinSpeed() {
    if (getCompressorChart() == null) {
      return false;
    }
    return getCompressorChart().isLowerThanMinSpeed(getSpeed());
  }

  /**
   * Check if a calculated speed is lower than the minimum speed in the compressor curves.
   *
   * @param calculatedSpeed the speed to check in RPM
   * @return true if the calculated speed is below the minimum curve speed, false otherwise
   */
  public boolean isLowerThanMinSpeed(double calculatedSpeed) {
    if (getCompressorChart() == null) {
      return false;
    }
    return getCompressorChart().isLowerThanMinSpeed(calculatedSpeed);
  }

  /**
   * Get the ratio of the current compressor speed to the minimum speed in the compressor curves.
   *
   * <p>
   * A ratio less than 1.0 indicates the speed is below the minimum curve speed.
   * </p>
   *
   * @return the ratio speed/minSpeedCurve (dimensionless), or NaN if chart not set
   */
  public double getRatioToMinSpeed() {
    if (getCompressorChart() == null) {
      return Double.NaN;
    }
    return getCompressorChart().getRatioToMinSpeed(getSpeed());
  }

  /**
   * Get the ratio of a calculated speed to the minimum speed in the compressor curves.
   *
   * @param calculatedSpeed the speed to compare in RPM
   * @return the ratio calculatedSpeed/minSpeedCurve (dimensionless), or NaN if chart not set
   */
  public double getRatioToMinSpeed(double calculatedSpeed) {
    if (getCompressorChart() == null) {
      return Double.NaN;
    }
    return getCompressorChart().getRatioToMinSpeed(calculatedSpeed);
  }

  /**
   * Check if the current compressor speed is within the defined compressor curve speed range.
   *
   * @return true if the speed is within [minSpeedCurve, maxSpeedCurve], false otherwise
   */
  public boolean isSpeedWithinRange() {
    if (getCompressorChart() == null) {
      return true; // No chart means no range constraints
    }
    return getCompressorChart().isSpeedWithinRange(getSpeed());
  }

  /**
   * Check if a calculated speed is within the defined compressor curve speed range.
   *
   * @param calculatedSpeed the speed to check in RPM
   * @return true if the speed is within [minSpeedCurve, maxSpeedCurve], false otherwise
   */
  public boolean isSpeedWithinRange(double calculatedSpeed) {
    if (getCompressorChart() == null) {
      return true; // No chart means no range constraints
    }
    return getCompressorChart().isSpeedWithinRange(calculatedSpeed);
  }

  /**
   * Check whether the default process speed is available for preliminary mechanical selection.
   *
   * @return true only for an unspecified speed with no map, driver or controller fixing the duty
   */
  public boolean canSelectMechanicalDesignSpeed() {
    return speedUnspecified && speed == 3000.0 && !solveSpeed && !hasController && driver == null
        && !useEnergyEfficiencyChart && (compressorChart == null || !compressorChart.isUseCompressorChart());
  }

  /**
   * Set an explicit speed, even when the supplied value equals the initial process speed.
   *
   * @param speed shaft speed in rpm
   */
  public void setSpeed(double speed) {
    speedUnspecified = false;
    if (Math.abs(this.speed - speed) > 1.0) {
      // Speed changed significantly - reset state memory to avoid using
      // flow rates from previous operating point as initial guess
      previousActualFlow = 0.0;
      previousPolyHead = 0.0;
    }
    this.speed = speed;
  }

  /**
   * Getter for the field <code>polytropicHead</code>.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getPolytropicHead(String unit) {
    if (unit.equals("kJ/kg")) {
      return polytropicFluidHead;
    } else if (unit.equals("meter")) {
      return polytropicHeadMeter;
    } else {
      return polytropicHead;
    }
  }

  /**
   * Return the calculated head in the active chart's unit, or kJ/kg without a chart.
   *
   * @return polytropic head
   */
  public double getPolytropicHead() {
    return polytropicHead;
  }

  /**
   * Getter for the field <code>polytropicFluidHead</code>.
   *
   * @return a double
   */
  public double getPolytropicFluidHead() {
    return polytropicFluidHead;
  }

  /**
   * Getter for the field <code>polytropicExponent</code>.
   *
   * @return a double
   */
  public double getPolytropicExponent() {
    return polytropicExponent;
  }

  /**
   * Getter for the field <code>polytropicHeadMeter</code>.
   *
   * @return a double
   */
  public double getPolytropicHeadMeter() {
    return polytropicHeadMeter;
  }

  /**
   * Setter for the field <code>polytropicHeadMeter</code>.
   *
   * @param polytropicHeadMeter a double
   */
  public void setPolytropicHeadMeter(double polytropicHeadMeter) {
    this.polytropicHeadMeter = polytropicHeadMeter;
  }

  /**
   * Getter for the field <code>outTemperature</code>.
   *
   * @return outlet temperature in Kelvin
   */
  public double getOutTemperature() {
    if (useOutTemperature) {
      return outTemperature;
    } else {
      return getThermoSystem().getTemperature();
    }
  }

  /**
   * Set the outlet temperature of the compressor.
   *
   * @param outTemperature outlet temperature in Kelvin
   */
  @Override
  public void setOutletTemperature(double outTemperature) {
    useOutTemperature = true;
    this.outTemperature = outTemperature;
  }

  /**
   * Set the outlet temperature of the compressor with unit specification.
   *
   * @param temperature outlet temperature value
   * @param unit temperature unit (e.g., "K", "C", "R", "F")
   */
  @Override
  public void setOutletTemperature(double temperature, String unit) {
    useOutTemperature = true;
    if (unit.equalsIgnoreCase("K") || unit.equalsIgnoreCase("Kelvin")) {
      this.outTemperature = temperature;
    } else if (unit.equalsIgnoreCase("C") || unit.equalsIgnoreCase("Celsius")) {
      this.outTemperature = temperature + 273.15;
    } else if (unit.equalsIgnoreCase("F") || unit.equalsIgnoreCase("Fahrenheit")) {
      this.outTemperature = (temperature - 32.0) * 5.0 / 9.0 + 273.15;
    } else if (unit.equalsIgnoreCase("R") || unit.equalsIgnoreCase("Rankine")) {
      this.outTemperature = temperature * 5.0 / 9.0;
    } else {
      this.outTemperature = temperature;
    }
  }

  /**
   * Setter for the field <code>outTemperature</code>.
   *
   * @param outTemperature outlet temperature in Kelvin
   * @deprecated use {@link #setOutletTemperature(double)} instead
   */
  @Override
  @Deprecated
  public void setOutTemperature(double outTemperature) {
    setOutletTemperature(outTemperature);
  }

  /**
   * useOutTemperature.
   *
   * @param useOutTemperature a boolean
   */
  public void useOutTemperature(boolean useOutTemperature) {
    this.useOutTemperature = useOutTemperature;
  }

  /**
   * Returns the fixed step count configured for the {@code detailed} polytropic method.
   *
   * @return configured number of pressure increments
   */
  public int getNumberOfCompressorCalcSteps() {
    return numberOfCompressorCalcSteps;
  }

  /**
   * Sets the fixed number of equal pressure increments for the {@code detailed} polytropic method. This setting does
   * not switch methods or change the default {@code schultz} calculation. For {@code sandberg_colby_multistep}, use
   * {@link #setPolytropicInitialSteps(int)} instead.
   *
   * @param numberOfCompressorCalcSteps number of pressure increments for {@code detailed} (default 40)
   * @see #setPolytropicMethod(String)
   */
  public void setNumberOfCompressorCalcSteps(int numberOfCompressorCalcSteps) {
    this.numberOfCompressorCalcSteps = numberOfCompressorCalcSteps;
  }

  /**
   * isUseRigorousPolytropicMethod.
   *
   * @return a boolean
   */
  public boolean isUseRigorousPolytropicMethod() {
    return useRigorousPolytropicMethod;
  }

  /**
   * Setter for the field <code>useRigorousPolytropicMethod</code>.
   *
   * @param useRigorousPolytropicMethod a boolean
   */
  public void setUseRigorousPolytropicMethod(boolean useRigorousPolytropicMethod) {
    this.useRigorousPolytropicMethod = useRigorousPolytropicMethod;
  }

  /** {@inheritDoc} */
  @Override
  public void setPressure(double pressure) {
    setOutletPressure(pressure);
  }

  /**
   * Setter for the field <code>pressure</code>.
   *
   * @param pressure a double
   * @param unit a {@link java.lang.String} object
   */
  public void setPressure(double pressure, String unit) {
    setOutletPressure(pressure);
    pressureUnit = unit;
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    return outStream.getThermoSystem().getEntropy(unit) - inStream.getThermoSystem().getEntropy(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double getExergyChange(String unit, double surroundingTemperature) {
    return outStream.getThermoSystem().getExergy(surroundingTemperature, unit)
        - inStream.getThermoSystem().getExergy(surroundingTemperature, unit);
  }

  /**
   * Returns the selected polytropic performance method.
   *
   * @return selected method name
   */
  public String getPolytropicMethod() {
    return polytropicMethod;
  }

  /**
   * Selects the polytropic method used for pressure-specified and chart calculations. Chart head is inverted on this
   * same basis. The default is {@code schultz}. The PTC 10-2022 options are {@code sandberg_colby}, {@code huntington}
   * and {@code sandberg_colby_multistep}. The NeqSim {@code detailed} method takes equal pressure increments using
   * isentropic step efficiency. The explicit {@code default} name retains the legacy exponent calculation. Select
   * {@code ideal_inlet_properties} to reproduce the historical chart pressure relation using constant inlet
   * compressibility and heat-capacity ratio.
   *
   * @param polytropicMethod selected method name
   * @throws IllegalArgumentException for an unknown method name
   */
  public void setPolytropicMethod(String polytropicMethod) {
    if (!"schultz".equals(polytropicMethod) && !"detailed".equals(polytropicMethod)
        && !"ideal_inlet_properties".equals(polytropicMethod) && !"default".equals(polytropicMethod)
        && !isPtcPolytropicMethod(polytropicMethod)) {
      throw new IllegalArgumentException(
          "Unknown polytropic method '" + polytropicMethod + "'. Valid methods: " + POLYTROPIC_METHOD_NAMES);
    }
    this.polytropicMethod = polytropicMethod;
  }

  /**
   * Identifies methods evaluated directly from measured endpoint states.
   *
   * @param method method name
   * @return true for a PTC 10-2022 calculation
   */
  private static boolean isPtcPolytropicMethod(String method) {
    return "sandberg_colby".equals(method) || "huntington".equals(method) || "sandberg_colby_multistep".equals(method);
  }

  /**
   * Returns the phase whose properties are used by the current polytropic calculation.
   *
   * @return active gas for a PTC calculation, or the historical primary phase for other methods
   */
  private neqsim.thermo.phase.PhaseInterface propertyPhase() {
    return usePolytropicCalc && isPtcPolytropicMethod(polytropicMethod) ? thermoSystem.getPhase("gas")
        : thermoSystem.getPhase(0);
  }

  /**
   * Resolves the selected single-phase property model for a PTC calculation.
   *
   * @return property model used for enthalpy, entropy and density
   */
  private PolytropicPerformance.PropertyModel ptcPropertyModel() {
    if ((useGERG2008 && (useLeachman || useVega)) || (useLeachman && useVega)) {
      throw new IllegalStateException("Select one property model for the PTC polytropic calculation");
    }
    if (useGERG2008) {
      return PolytropicPerformance.PropertyModel.GERG2008;
    }
    if (useLeachman) {
      return PolytropicPerformance.PropertyModel.LEACHMAN;
    }
    return useVega ? PolytropicPerformance.PropertyModel.VEGA : PolytropicPerformance.PropertyModel.EOS;
  }

  /**
   * Returns the initial pressure intervals used for Sandberg-Colby multistep integration.
   *
   * @return initial number of pressure intervals
   */
  public int getPolytropicInitialSteps() {
    return polytropicInitialSteps;
  }

  /**
   * Sets the initial pressure grid for Sandberg-Colby multistep integration.
   *
   * @param steps initial number of pressure intervals, from 2 to 995
   */
  public void setPolytropicInitialSteps(int steps) {
    PolytropicPerformance.validateInitialSteps(steps);
    synchronized (operatingPointLock) {
      polytropicInitialSteps = steps;
      lastInletComposition = null;
    }
  }

  /**
   * Returns the maximum combined liquid mole fraction accepted by the PTC gas methods.
   *
   * @return maximum combined liquid mole fraction
   */
  public double getPolytropicLiquidMoleFractionLimit() {
    return polytropicLiquidMoleFractionLimit;
  }

  /**
   * Sets the maximum combined liquid mole fraction accepted at PTC gas evaluation states.
   *
   * @param limit fraction in [0, 1), with zero requiring dry gas
   */
  public void setPolytropicLiquidMoleFractionLimit(double limit) {
    PolytropicPerformance.validateLiquidLimit(limit);
    synchronized (operatingPointLock) {
      polytropicLiquidMoleFractionLimit = limit;
      lastInletComposition = null;
    }
  }

  /**
   * Gets the convergence tolerance of the refined Sandberg-Colby integration.
   *
   * @return dimensionless tolerance
   */
  public double getPolytropicIntegrationTolerance() {
    return polytropicIntegrationTolerance > 0.0 ? polytropicIntegrationTolerance : 1.0e-5;
  }

  /**
   * Sets the convergence tolerance of the refined Sandberg-Colby integration.
   *
   * @param tolerance finite positive convergence tolerance
   * @throws IllegalArgumentException if the tolerance is non-finite or non-positive
   */
  public void setPolytropicIntegrationTolerance(double tolerance) {
    if (!Double.isFinite(tolerance) || tolerance <= 0.0) {
      throw new IllegalArgumentException("Polytropic integration tolerance must be finite and positive");
    }
    synchronized (operatingPointLock) {
      polytropicIntegrationTolerance = tolerance;
      lastInletComposition = null;
    }
  }

  /**
   * Getter for property useGERG2008.
   *
   * @return Value
   */
  public boolean isUseGERG2008() {
    return useGERG2008;
  }

  /**
   * Setter for property useGERG2008.
   *
   * @param useGERG2008 Value to set
   */
  public void setUseGERG2008(boolean useGERG2008) {
    this.useGERG2008 = useGERG2008;
  }

  /**
   * Getter for property useLeachman.
   *
   * @return Value
   */
  public boolean isUseLeachman() {
    return useLeachman;
  }

  /**
   * Setter for property useLeachman.
   *
   * @param useLeachman Value to set
   */
  public void setUseLeachman(boolean useLeachman) {
    this.useLeachman = useLeachman;
  }

  /**
   * Getter for property useVega.
   *
   * @return Value
   */
  public boolean isUseVega() {
    return useVega;
  }

  /**
   * Setter for property useVega.
   *
   * @param useVega Value to set
   */
  public void setUseVega(boolean useVega) {
    this.useVega = useVega;
  }

  /**
   * Getter for the field <code>propertyProfile</code>.
   *
   * @return a {@link neqsim.process.equipment.compressor.CompressorPropertyProfile} object
   */
  public CompressorPropertyProfile getPropertyProfile() {
    return propertyProfile;
  }

  /**
   * Setter for the field <code>propertyProfile</code>.
   *
   * @param propertyProfile a {@link neqsim.process.equipment.compressor.CompressorPropertyProfile} object
   */
  public void setPropertyProfile(CompressorPropertyProfile propertyProfile) {
    this.propertyProfile = propertyProfile;
  }

  /**
   * runController.
   *
   * @param dt a double
   * @param id Calculation identifier
   */
  public void runController(double dt, UUID id) {
    if (hasController && getController().isActive()) {
      double initialSpeed = this.speed;
      getController().runTransient(this.speed, dt, id);
      double requestedSpeed = getController().getResponse();
      if (requestedSpeed > maxspeed) {
        requestedSpeed = maxspeed;
      }
      if (requestedSpeed < minspeed) {
        requestedSpeed = minspeed;
      }
      if (controllerSpeedRateLimitEnabled) {
        requestedSpeed = Math.min(requestedSpeed, initialSpeed + maxAccelerationRate * dt);
        requestedSpeed = Math.max(requestedSpeed, initialSpeed - maxDecelerationRate * dt);
      }
      speedUnspecified = false;
      this.speed = requestedSpeed;
    }
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public void setMaximumSpeed(double maxSpeed) {
    this.maxspeed = maxSpeed;
  }

  /** {@inheritDoc} */
  @Override
  public void setMinimumSpeed(double minspeed) {
    this.minspeed = minspeed;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaximumSpeed() {
    return maxspeed;
  }

  /** {@inheritDoc} */
  @Override
  public double getMinimumSpeed() {
    return minspeed;
  }

  /**
   * Setter for the field <code>compressionRatio</code>.
   *
   * @param compRatio a double
   */
  public void setCompressionRatio(double compRatio) {
    this.compressionRatio = compRatio;
    useCompressionRatio = true;
  }

  /**
   * Getter for the field <code>compressionRatio</code>.
   *
   * @return a double
   */
  public double getCompressionRatio() {
    return compressionRatio;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new CompressorResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    CompressorResponse res = new CompressorResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  /**
   * Getter for the field <code>maxOutletPressure</code>.
   *
   * @return a double
   */
  public double getMaxOutletPressure() {
    return maxOutletPressure;
  }

  /**
   * Setter for the field <code>maxOutletPressure</code>.
   *
   * @param maxOutletPressure a double
   */
  public void setMaxOutletPressure(double maxOutletPressure) {
    this.maxOutletPressure = maxOutletPressure;
    this.isSetMaxOutletPressure = true;
  }

  /**
   * isSetMaxOutletPressure.
   *
   * @return a boolean
   */
  public boolean isSetMaxOutletPressure() {
    return isSetMaxOutletPressure;
  }

  /**
   * Setter for the field <code>isSetMaxOutletPressure</code>.
   *
   * @param isSetMaxOutletPressure a boolean
   */
  public void setIsSetMaxOutletPressure(boolean isSetMaxOutletPressure) {
    this.isSetMaxOutletPressure = isSetMaxOutletPressure;
  }

  /**
   * Gets the maximum discharge temperature.
   *
   * @return maximum discharge temperature in Kelvin
   */
  public double getMaxDischargeTemperature() {
    return maxDischargeTemperature;
  }

  /**
   * Gets the maximum discharge temperature in specified unit.
   *
   * @param unit temperature unit ("K", "C", or "F")
   * @return maximum discharge temperature in specified unit
   */
  public double getMaxDischargeTemperature(String unit) {
    if (unit.equalsIgnoreCase("C")) {
      return maxDischargeTemperature - 273.15;
    } else if (unit.equalsIgnoreCase("F")) {
      return (maxDischargeTemperature - 273.15) * 9.0 / 5.0 + 32.0;
    }
    return maxDischargeTemperature; // Kelvin
  }

  /**
   * Sets the maximum discharge temperature constraint.
   *
   * <p>
   * This value is used by the capacity constraint framework to track discharge temperature utilization. When the actual
   * discharge temperature exceeds this limit, the compressor will be flagged as over-utilized.
   * </p>
   *
   * @param temp maximum discharge temperature
   * @param unit temperature unit ("K", "C", or "F")
   */
  public void setMaxDischargeTemperature(double temp, String unit) {
    if (unit.equalsIgnoreCase("C")) {
      this.maxDischargeTemperature = temp + 273.15;
    } else if (unit.equalsIgnoreCase("F")) {
      this.maxDischargeTemperature = (temp - 32.0) * 5.0 / 9.0 + 273.15;
    } else {
      this.maxDischargeTemperature = temp; // Kelvin
    }
    this.isSetMaxDischargeTemperature = true;
  }

  /**
   * Sets the maximum discharge temperature in Kelvin.
   *
   * @param tempKelvin maximum discharge temperature in Kelvin
   */
  public void setMaxDischargeTemperature(double tempKelvin) {
    this.maxDischargeTemperature = tempKelvin;
    this.isSetMaxDischargeTemperature = true;
  }

  /**
   * Checks if maximum discharge temperature has been explicitly set.
   *
   * @return true if max discharge temperature is set
   */
  public boolean isSetMaxDischargeTemperature() {
    return isSetMaxDischargeTemperature;
  }

  /**
   * Getter for the field <code>actualCompressionRatio</code>.
   *
   * @return a double
   */
  public double getActualCompressionRatio() {
    return actualCompressionRatio;
  }

  /** {@inheritDoc} */
  @Override
  public void setCompressorChartType(String type) {
    if (type.equals("simple") || type.equals("fan law")) {
      compressorChart = new CompressorChart();
    } else if (type.equals("interpolate")) {
      compressorChart = new CompressorChartAlternativeMapLookup();
    } else if (type.equals("interpolate and extrapolate")) {
      compressorChart = new CompressorChartAlternativeMapLookupExtrapolate();
    } else if (type.equals("khader 2015")) {
      compressorChart = new CompressorChartKhader2015(inStream, 1.0);
    } else {
      compressorChart = new CompressorChart();
    }
  }

  /**
   * Generates a compressor chart based on the current operating point.
   *
   * <p>
   * This is a convenience method that creates a single-speed compressor chart using the compressor's current speed and
   * operating conditions. The chart type will match the compressor's current chart type setting.
   * </p>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * compressor.setSpeed(10000);
   * compressor.run();
   * compressor.generateCompressorChart(); // Generates chart at current speed
   * </pre>
   */
  public void generateCompressorChart() {
    generateCompressorChart("normal curves", 1);
  }

  /**
   * Generates a compressor chart with multiple speed curves.
   *
   * <p>
   * Creates a multi-speed compressor chart centered around the current speed. The speeds are distributed from 80% to
   * 120% of the current speed.
   * </p>
   *
   * @param numberOfSpeeds Number of speed curves to generate (must be at least 1)
   */
  public void generateCompressorChart(int numberOfSpeeds) {
    generateCompressorChart("normal curves", numberOfSpeeds);
  }

  /**
   * Generates a compressor chart with specified options.
   *
   * <p>
   * Available generation options:
   * </p>
   * <ul>
   * <li>"normal curves" - Standard 5-point curves with surge, design, and stonewall points</li>
   * <li>"mid range" - 3-point simplified curves</li>
   * </ul>
   *
   * @param generationOption The generation option to use
   */
  public void generateCompressorChart(String generationOption) {
    generateCompressorChart(generationOption, 1);
  }

  /**
   * Generates a compressor chart with specified options and number of speeds.
   *
   * <p>
   * This is the main chart generation method that provides full control over the generated chart. The generated chart
   * will automatically use the compressor's current chart type (simple, interpolate, or interpolate and extrapolate).
   * </p>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * // Generate 5-speed chart with normal curves
   * compressor.generateCompressorChart("normal curves", 5);
   *
   * // Generate 3-speed chart with simplified curves
   * compressor.generateCompressorChart("mid range", 3);
   * </pre>
   *
   * @param generationOption The generation option: "normal curves" or "mid range"
   * @param numberOfSpeeds Number of speed curves to generate (must be at least 1)
   */
  public void generateCompressorChart(String generationOption, int numberOfSpeeds) {
    CompressorChartGenerator generator = new CompressorChartGenerator(this);
    // Use the current chart type
    String chartType = getCompressorChartType();
    generator.setChartType(chartType);
    CompressorChartInterface newChart = generator.generateCompressorChart(generationOption, numberOfSpeeds);
    this.compressorChart = newChart;
  }

  /**
   * Generates and attaches a compressor chart anchored to an EXPLICIT design point (e.g. read from a vendor datasheet
   * or performance map) rather than the compressor's current converged operating point.
   *
   * <p>
   * The inlet stream supplies the reference gas properties, so run the inlet stream first; the compressor itself does
   * not need to have been run at the design point. Useful for building a realistic chart directly from vendor rated
   * data so that at the design speed and design flow the compressor reproduces the rated head.
   * </p>
   *
   * <pre>
   * // Vendor rated point: 7551 rpm, 7540 m3/hr, 97 kJ/kg polytropic head, 78% efficiency
   * compressor.generateCompressorChartFromDesignPoint(7551.0, 7540.0, 97.0, 0.78, 5);
   * </pre>
   *
   * @param designSpeed design shaft speed in RPM (the 100% speed line)
   * @param designFlowM3hr design actual inlet volumetric flow in m3/hr
   * @param designHeadKJkg design polytropic head in kJ/kg
   * @param designPolyEff design polytropic efficiency as a fraction between 0 and 1
   * @param numberOfSpeeds the number of speed lines to generate (must be at least 1)
   */
  public void generateCompressorChartFromDesignPoint(double designSpeed, double designFlowM3hr, double designHeadKJkg,
      double designPolyEff, int numberOfSpeeds) {
    CompressorChartGenerator generator = new CompressorChartGenerator(this);
    generator.setChartType(getCompressorChartType());
    CompressorChartInterface newChart = generator.generateChartFromDesignPoint(designSpeed, designFlowM3hr,
        designHeadKJkg, designPolyEff, "normal curves", numberOfSpeeds);
    this.compressorChart = newChart;
    setSpeed(designSpeed);
  }

  /**
   * Generates a compressor chart from a predefined template.
   *
   * <p>
   * Templates provide realistic compressor curve shapes based on typical compressor characteristics. Available
   * templates:
   * </p>
   * <ul>
   * <li>"CENTRIFUGAL_STANDARD" - Standard centrifugal compressor curves</li>
   * <li>"CENTRIFUGAL_HIGH_FLOW" - High flow, lower head compressor</li>
   * <li>"CENTRIFUGAL_HIGH_HEAD" - High head, narrower operating range</li>
   * </ul>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * compressor.generateCompressorChartFromTemplate("CENTRIFUGAL_STANDARD", 9);
   * </pre>
   *
   * @param templateName Name of the template to use
   * @param numberOfSpeeds Number of speed curves to generate
   */
  public void generateCompressorChartFromTemplate(String templateName, int numberOfSpeeds) {
    CompressorChartGenerator generator = new CompressorChartGenerator(this);
    String chartType = getCompressorChartType();
    generator.setChartType(chartType);
    CompressorChartInterface newChart = generator.generateFromTemplate(templateName, numberOfSpeeds);
    this.compressorChart = newChart;
  }

  /**
   * Generates a compressor chart with specific speed values.
   *
   * <p>
   * This method allows precise control over which speeds are included in the chart.
   * </p>
   *
   * @param generationOption The generation option: "normal curves" or "mid range"
   * @param speeds Array of speed values in RPM
   */
  public void generateCompressorChart(String generationOption, double[] speeds) {
    CompressorChartGenerator generator = new CompressorChartGenerator(this);
    String chartType = getCompressorChartType();
    generator.setChartType(chartType);
    CompressorChartInterface newChart = generator.generateCompressorChart(generationOption, speeds);
    this.compressorChart = newChart;
  }

  /**
   * Gets the current compressor chart type as a string.
   *
   * @return The chart type: "simple", "interpolate", or "interpolate and extrapolate"
   */
  public String getCompressorChartType() {
    if (compressorChart instanceof CompressorChartAlternativeMapLookupExtrapolate) {
      return "interpolate and extrapolate";
    } else if (compressorChart instanceof CompressorChartAlternativeMapLookup) {
      return "interpolate";
    } else {
      return "simple";
    }
  }

  /**
   * Checks whether the outlet pressure is an input. It is a result when it follows from power, speed, head or
   * compression ratio.
   *
   * @return true if the compressor calculates the work needed to reach a specified outlet pressure
   */
  public boolean isOutletPressureSpecified() {
    boolean pressureFollowsFromChart = compressorChart != null && compressorChart.isUseCompressorChart() && !solveSpeed;
    return !calcPressureOut && !powerSet && !useCompressionRatio && !isSetMaxOutletPressure && !useOutTemperature
        && !pressureFollowsFromChart && !isSetEnergyStream();
  }

  /**
   * Gets the specified outlet pressure, independent of the unit it was given in.
   *
   * @param unit pressure unit of the returned value
   * @return the outlet pressure specification
   */
  public double getOutletPressureSpecification(String unit) {
    return new neqsim.util.unit.PressureUnit(pressure, pressureUnit).getValue(unit);
  }

  /**
   * isSolveSpeed.
   *
   * @return a boolean
   */
  public boolean isSolveSpeed() {
    return solveSpeed;
  }

  /**
   * Setter for the field <code>solveSpeed</code>.
   *
   * @param solveSpeed a boolean
   */
  public void setSolveSpeed(boolean solveSpeed) {
    this.solveSpeed = solveSpeed;
  }

  /**
   * Check whether the latest speed solve delivered the requested pressure within 0.001 bar. This does not assert
   * mechanical or operating-envelope feasibility. Returns false before a speed solve or after any other run mode. When
   * speed limiting is disabled, pressure convergence can occur outside the speed limits.
   *
   * @return true only for a finite final speed-solve result within pressure tolerance
   */
  public boolean isSpeedSolveConverged() {
    return speedSolveConverged;
  }

  /**
   * Get achieved minus requested outlet pressure for the latest speed solve.
   *
   * @return signed pressure residual in bar, or NaN when the latest run produced no speed-solve result
   */
  public double getSpeedSolvePressureResidual() {
    return speedSolvePressureResidual;
  }

  /** {@inheritDoc} */
  @Override
  public boolean solved() {
    return super.solved() && (!solveSpeed || !compressorChart.isUseCompressorChart() || speedSolveConverged);
  }

  /**
   * isCalcPressureOut.
   *
   * @return a boolean
   */
  public boolean isCalcPressureOut() {
    return calcPressureOut;
  }

  /**
   * Setter for the field <code>calcPressureOut</code>.
   *
   * @param calcPressureOut a boolean
   */
  public void setCalcPressureOut(boolean calcPressureOut) {
    this.calcPressureOut = calcPressureOut;
  }

  /**
   * Checks if the compressor speed is limited.
   *
   * @return {@code true} if the compressor speed is limited, {@code false} otherwise.
   */
  public boolean isLimitSpeed() {
    return limitSpeed;
  }

  /**
   * Sets whether the pressure-target speed search should enforce the configured speed bounds. When false, extrapolation
   * beyond the bounds is allowed for compatibility. Pressure convergence does not imply that the resulting speed is
   * mechanically feasible.
   *
   * @param limitSpeed {@code true} to limit the compressor speed, {@code false} otherwise.
   */
  public void setLimitSpeed(boolean limitSpeed) {
    this.limitSpeed = limitSpeed;
  }

  /** {@inheritDoc} */
  @Override
  public double getExergyChange(String unit) {
    return getExergyChange(unit, 288.15);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For compressors, capacity duty is defined as the total shaft work (power consumption) in Watts. This is used in
   * conjunction with {@link #getCapacityMax()} for bottleneck analysis via
   * {@link neqsim.process.processmodel.ProcessSystem#getBottleneck()}.
   * </p>
   *
   * <p>
   * For more detailed constraint analysis including speed and surge limits, use the
   * {@link neqsim.process.equipment.capacity.CapacityConstrainedEquipment} interface methods.
   * </p>
   *
   * @return shaft power in Watts
   */
  @Override
  public double getCapacityDuty() {
    return getTotalWork();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For compressors, maximum capacity is determined in priority order:
   * </p>
   * <ol>
   * <li>Driver performance curve ({@link neqsim.process.equipment.compressor.driver.DriverCurve}), which models
   * ambient-temperature and altitude derating, evaluated at the driver's rated speed (peak deliverable power) if
   * set</li>
   * <li>Driver speed-dependent max power curve (if {@link CompressorDriver} and speed are set)</li>
   * <li>Mechanical design maximum power</li>
   * <li>Driver rated power with 10% overload margin</li>
   * </ol>
   *
   * @return maximum design power in Watts (converted from the driver or mechanical-design rating in kW)
   */
  @Override
  public double getCapacityMax() {
    // Priority 1: Rich driver performance curve (ambient/altitude derating at current speed)
    if (driverCurve != null) {
      // The capacity ceiling is the driver's maximum deliverable power. Evaluate at the driver's
      // rated speed (peak of the curve, with ambient/altitude derating applied) rather than the
      // compressor's mechanical speed, which lives on a different speed scale than the driver.
      double availableKW = driverCurve.getAvailablePower(driverCurve.getRatedSpeed());
      if (availableKW > 0) {
        return availableKW * 1000.0; // kW to W
      }
    }
    // Priority 2: Driver with speed-dependent power curve
    if (driver != null && driver.getRatedSpeed() > 0 && speed > 0) {
      // Driver returns kW, convert to Watts for consistency with getTotalWork()
      return driver.getMaxAvailablePowerAtSpeed(speed) * 1000.0;
    }
    // Priority 3: Mechanical design max power
    if (getMechanicalDesign().maxDesignPower > 0) {
      return getMechanicalDesign().maxDesignPower * 1000.0; // kW to W, as for driver ratings
    }
    // Priority 4: Driver rated power with 10% overload margin
    if (driver != null && driver.getRatedPower() > 0) {
      return driver.getRatedPower() * 1.1 * 1000.0; // kW to W
    }
    // Fallback: no limit defined
    return Double.MAX_VALUE;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns state vector containing:
   * <ul>
   * <li>inlet_pressure - Inlet pressure [bar]</li>
   * <li>outlet_pressure - Outlet pressure [bar]</li>
   * <li>inlet_temperature - Inlet temperature [K]</li>
   * <li>outlet_temperature - Outlet temperature [K]</li>
   * <li>compression_ratio - Compression ratio [-]</li>
   * <li>polytropic_efficiency - Polytropic efficiency [fraction]</li>
   * <li>isentropic_efficiency - Isentropic efficiency [fraction]</li>
   * <li>power - Shaft power [kW]</li>
   * <li>speed - Rotational speed [rpm]</li>
   * <li>surge_margin - Distance to surge [%]</li>
   * <li>polytropic_head - Polytropic head [kJ/kg]</li>
   * <li>inlet_flow - Inlet mass flow [kg/s]</li>
   * </ul>
   */
  @Override
  public StateVector getStateVector() {
    StateVector state = new StateVector();

    // Pressures
    state.add("inlet_pressure", getInletStream().getPressure("bar"), 0.0, 200.0, "bar");
    state.add("outlet_pressure", getOutletPressure(), 0.0, 500.0, "bar");

    // Temperatures
    state.add("inlet_temperature", getInletStream().getTemperature("K"), 200.0, 500.0, "K");
    state.add("outlet_temperature", getOutletStream().getTemperature("K"), 200.0, 700.0, "K");

    // Performance
    state.add("compression_ratio", getCompressionRatio(), 1.0, 10.0, "ratio");
    state.add("polytropic_efficiency", getPolytropicEfficiency(), 0.0, 1.0, "fraction");
    state.add("isentropic_efficiency", getIsentropicEfficiency(), 0.0, 1.0, "fraction");
    state.add("power", getPower("kW"), 0.0, 50000.0, "kW");
    state.add("speed", getSpeed(), minspeed, maxspeed, "rpm");

    // Surge protection
    if (getAntiSurge() != null) {
      // Surge fraction: 0 = at surge line, 1 = far from surge
      double surgeFraction = getAntiSurge().getCurrentSurgeFraction();
      state.add("surge_fraction", surgeFraction, 0.0, 2.0, "fraction");
    }

    // Head
    state.add("polytropic_head", getPolytropicHead("kJ/kg"), 0.0, 500.0, "kJ/kg");

    // Flow
    state.add("inlet_flow", getInletStream().getFlowRate("kg/sec"), 0.0, 500.0, "kg/s");

    return state;
  }

  // ================================================================================
  // Dynamic Simulation Methods
  // ================================================================================

  /**
   * Get the current operating state of the compressor.
   *
   * @return the current CompressorState
   */
  public CompressorState getOperatingState() {
    return operatingState;
  }

  /**
   * Set the operating state of the compressor.
   *
   * @param state the new operating state
   */
  public void setOperatingState(CompressorState state) {
    CompressorState oldState = this.operatingState;
    this.operatingState = state;
    if (oldState != state) {
      fireStateChangeEvent(oldState, state);
    }
  }

  /**
   * Get the compressor driver model.
   *
   * @return the driver model, or null if not set
   */
  public CompressorDriver getDriver() {
    return driver;
  }

  /**
   * Set the compressor driver model.
   *
   * <p>
   * Setting a new driver will reinitialize capacity constraints to incorporate the driver's rated speed limit into the
   * speed constraint.
   * </p>
   *
   * @param driver the driver model
   */
  public void setDriver(CompressorDriver driver) {
    this.driver = driver;
    // Reinitialize constraints since speed constraint depends on driver rated speed
    reinitializeCapacityConstraints();
  }

  /**
   * Create and set a new driver with specified type and rated power.
   *
   * <p>
   * Setting a new driver will reinitialize capacity constraints to incorporate the driver's rated speed limit into the
   * speed constraint.
   * </p>
   *
   * @param type driver type
   * @param ratedPower rated power in kW
   */
  public void setDriver(DriverType type, double ratedPower) {
    this.driver = new CompressorDriver(type, ratedPower);
    // Reinitialize constraints since speed constraint depends on driver rated speed
    reinitializeCapacityConstraints();
  }

  /**
   * Get the rich driver performance curve.
   *
   * <p>
   * The {@link neqsim.process.equipment.compressor.driver.DriverCurve} family
   * ({@link neqsim.process.equipment.compressor.driver.GasTurbineDriver},
   * {@link neqsim.process.equipment.compressor.driver.ElectricMotorDriver},
   * {@link neqsim.process.equipment.compressor.driver.SteamTurbineDriver}) models ambient and altitude derating and is
   * used as the highest-priority source in {@link #getCapacityMax()} when set.
   * </p>
   *
   * @return the driver performance curve, or null if not set
   */
  public neqsim.process.equipment.compressor.driver.DriverCurve getDriverCurve() {
    return driverCurve;
  }

  /**
   * Set the rich driver performance curve.
   *
   * <p>
   * When set, the curve's speed- and ambient-dependent available power takes priority over the simpler
   * {@link CompressorDriver} model in {@link #getCapacityMax()}. This lets gas-turbine, electric-motor, and
   * steam-turbine drivers feed a physically derated power limit into capacity and bottleneck analysis.
   * </p>
   *
   * @param driverCurve the driver performance curve, or null to clear it
   */
  public void setDriverCurve(neqsim.process.equipment.compressor.driver.DriverCurve driverCurve) {
    this.driverCurve = driverCurve;
  }

  /**
   * Gets the compressor capacity at the speed and power the driver curve can still deliver, using the chart maximum
   * speed as the chart speed at the driver rated speed.
   *
   * @return the driver-limited envelope
   * @throws IllegalStateException if no driver curve is set
   * @see #getDriverLimitedEnvelope(double)
   */
  public DriverLimitedEnvelope getDriverLimitedEnvelope() {
    double reference = compressorChart != null ? compressorChart.getMaxSpeedCurve() : 0.0;
    return getDriverLimitedEnvelope(reference);
  }

  /**
   * Gets the compressor capacity at the speed and power the driver curve can still deliver.
   *
   * <p>
   * The driver speed fraction (driver maximum speed over driver rated speed) is applied to the chart speed that
   * corresponds to the driver rated speed. A cell-bypass or ambient derating of the driver therefore reduces the
   * reported head, flow range and power without a manual affinity-law calculation. Chart quantities are NaN when no
   * chart curves are loaded.
   * </p>
   *
   * @param chartSpeedAtDriverRatedSpeed chart speed in RPM that corresponds to 100 % of the driver rated speed
   * @return the driver-limited envelope
   * @throws IllegalStateException if no driver curve is set; call {@link #setDriverCurve} first
   */
  public DriverLimitedEnvelope getDriverLimitedEnvelope(double chartSpeedAtDriverRatedSpeed) {
    if (driverCurve == null) {
      throw new IllegalStateException("No driver curve set on compressor " + getName() + ". Call setDriverCurve(...)");
    }
    double ratedSpeed = driverCurve.getRatedSpeed();
    double fraction = ratedSpeed > 0.0 ? driverCurve.getMaxSpeed() / ratedSpeed : 0.0;
    double limitedSpeed = fraction * chartSpeedAtDriverRatedSpeed;
    double power = driverCurve.getAvailablePower(driverCurve.getMaxSpeed());

    double surge = Double.NaN;
    double stonewall = Double.NaN;
    double head = Double.NaN;
    double referenceHead = Double.NaN;
    if (compressorChart != null && chartSpeedAtDriverRatedSpeed > 0.0 && compressorChart.getMaxSpeedCurve() > 0.0) {
      surge = compressorChart.getSurgeFlowAtSpeed(limitedSpeed);
      stonewall = compressorChart.getStoneWallFlowAtSpeed(limitedSpeed);
      if (!Double.isNaN(surge)) {
        head = compressorChart.getPolytropicHead(surge, limitedSpeed);
        referenceHead = compressorChart.getPolytropicHead(
            compressorChart.getSurgeFlowAtSpeed(chartSpeedAtDriverRatedSpeed), chartSpeedAtDriverRatedSpeed);
      }
    }
    return new DriverLimitedEnvelope(fraction, chartSpeedAtDriverRatedSpeed, limitedSpeed, power, surge, stonewall,
        head, referenceHead);
  }

  /**
   * Get the operating history tracker.
   *
   * @return the operating history, or null if not enabled
   */
  public CompressorOperatingHistory getOperatingHistory() {
    return operatingHistory;
  }

  /**
   * Enable operating history tracking.
   */
  public void enableOperatingHistory() {
    if (operatingHistory == null) {
      operatingHistory = new CompressorOperatingHistory();
    }
  }

  /**
   * Disable operating history tracking.
   */
  public void disableOperatingHistory() {
    operatingHistory = null;
  }

  /**
   * Record the current operating point to history.
   *
   * @param time simulation time in seconds
   */
  public void recordOperatingPoint(double time) {
    if (operatingHistory != null) {
      operatingHistory.recordOperatingPoint(time, this);
    }
  }

  /**
   * Get the startup profile.
   *
   * @return the startup profile, or null if not set
   */
  public StartupProfile getStartupProfile() {
    return startupProfile;
  }

  /**
   * Set the startup profile.
   *
   * @param profile the startup profile
   */
  public void setStartupProfile(StartupProfile profile) {
    this.startupProfile = profile;
  }

  /**
   * Get the shutdown profile.
   *
   * @return the shutdown profile, or null if not set
   */
  public ShutdownProfile getShutdownProfile() {
    return shutdownProfile;
  }

  /**
   * Set the shutdown profile.
   *
   * @param profile the shutdown profile
   */
  public void setShutdownProfile(ShutdownProfile profile) {
    this.shutdownProfile = profile;
  }

  /**
   * Add an event listener for compressor events.
   *
   * @param listener the event listener to add
   */
  public void addEventListener(CompressorEventListener listener) {
    if (eventListeners == null) {
      eventListeners = new java.util.ArrayList<>();
    }
    if (listener != null && !eventListeners.contains(listener)) {
      eventListeners.add(listener);
    }
  }

  /**
   * Remove an event listener.
   *
   * @param listener the event listener to remove
   */
  public void removeEventListener(CompressorEventListener listener) {
    if (eventListeners != null) {
      eventListeners.remove(listener);
    }
  }

  /**
   * Get the rotational inertia of the compressor rotor.
   *
   * @return inertia in kg⋅m²
   */
  public double getRotationalInertia() {
    return rotationalInertia;
  }

  /**
   * Set the rotational inertia of the compressor rotor.
   *
   * @param inertia inertia in kg⋅m²
   */
  public void setRotationalInertia(double inertia) {
    this.rotationalInertia = inertia;
  }

  /**
   * Get the maximum acceleration rate.
   *
   * @return max acceleration in RPM/s
   */
  public double getMaxAccelerationRate() {
    return maxAccelerationRate;
  }

  /**
   * Set the maximum acceleration rate.
   *
   * @param rate max acceleration in RPM/s
   */
  public void setMaxAccelerationRate(double rate) {
    this.maxAccelerationRate = rate;
  }

  /**
   * Get the maximum deceleration rate.
   *
   * @return max deceleration in RPM/s
   */
  public double getMaxDecelerationRate() {
    return maxDecelerationRate;
  }

  /**
   * Set the maximum deceleration rate.
   *
   * @param rate max deceleration in RPM/s
   */
  public void setMaxDecelerationRate(double rate) {
    this.maxDecelerationRate = rate;
  }

  /**
   * Get the transient compressor calculation strategy.
   *
   * @return configured transient calculation mode
   */
  public TransientCalculationMode getTransientCalculationMode() {
    return transientCalculationMode;
  }

  /**
   * Select how the compressor participates in a dynamic process network.
   *
   * <p>
   * {@link TransientCalculationMode#QUASI_STEADY} is intended for pressure-driven process simulations where vessels,
   * valves and piping own the dynamic inventory and flow calculation. It prevents the compressor map from overwriting
   * the flow supplied by upstream equipment.
   *
   * @param mode transient calculation mode
   */
  public void setTransientCalculationMode(TransientCalculationMode mode) {
    if (mode == null) {
      throw new IllegalArgumentException("Transient calculation mode cannot be null");
    }
    this.transientCalculationMode = mode;
  }

  /**
   * Check whether a controller response is constrained by the configured acceleration rates.
   *
   * @return true when controller speed rate limiting is enabled
   */
  public boolean isControllerSpeedRateLimitEnabled() {
    return controllerSpeedRateLimitEnabled;
  }

  /**
   * Enable or disable acceleration and deceleration limits for controller speed commands.
   *
   * @param enabled true to constrain controller speed commands
   */
  public void setControllerSpeedRateLimitEnabled(boolean enabled) {
    this.controllerSpeedRateLimitEnabled = enabled;
  }

  /**
   * Get the target speed for dynamic control.
   *
   * @return target speed in RPM
   */
  public double getTargetSpeed() {
    return targetSpeed;
  }

  /**
   * Set the target speed for dynamic control.
   *
   * @param speed target speed in RPM
   */
  public void setTargetSpeed(double speed) {
    this.targetSpeed = speed;
  }

  /**
   * Check if auto-speed mode is enabled.
   *
   * <p>
   * In auto-speed mode, the compressor automatically calculates the required speed from the current operating point
   * (flow and head) using the compressor chart.
   * </p>
   *
   * @return true if auto-speed mode is enabled
   */
  public boolean isAutoSpeedMode() {
    return autoSpeedMode;
  }

  /**
   * Enable or disable auto-speed mode.
   *
   * @param enabled true to enable auto-speed mode
   */
  public void setAutoSpeedMode(boolean enabled) {
    this.autoSpeedMode = enabled;
  }

  /**
   * Get the performance degradation factor.
   *
   * @return degradation factor (1.0 = new, less than 1.0 = degraded)
   */
  public double getDegradationFactor() {
    return degradationFactor;
  }

  /**
   * Set the performance degradation factor.
   *
   * @param factor degradation factor (1.0 = new, less than 1.0 = degraded)
   */
  public void setDegradationFactor(double factor) {
    this.degradationFactor = Math.max(0.0, Math.min(1.0, factor));
  }

  /**
   * Get the fouling factor.
   *
   * @return fouling factor (0 = clean, higher = more fouled)
   */
  public double getFoulingFactor() {
    return foulingFactor;
  }

  /**
   * Set the fouling factor.
   *
   * @param factor fouling factor (0 = clean, higher = more fouled)
   */
  public void setFoulingFactor(double factor) {
    this.foulingFactor = Math.max(0.0, factor);
  }

  /**
   * Get the attached deposit (fouling) model, if any.
   *
   * @return the deposit model, or null if none is attached
   */
  public CompressorDeposit getDepositModel() {
    return depositModel;
  }

  /**
   * Attach a deposit (fouling) model. When set, {@link #run(java.util.UUID)} reduces the effective polytropic
   * efficiency according to the accumulated deposit, so the simulated power and discharge temperature reflect the
   * degraded machine. Passing {@code null} removes degradation.
   *
   * @param depositModel deposit model to attach, or null to remove
   */
  public void setDepositModel(CompressorDeposit depositModel) {
    this.depositModel = depositModel;
    if (depositModel != null && Double.isNaN(designPolytropicEfficiency)) {
      designPolytropicEfficiency = polytropicEfficiency;
    }
    if (depositModel == null) {
      degradationFactor = 1.0;
      foulingFactor = 0.0;
    }
  }

  /**
   * Apply deposit-driven degradation to the polytropic efficiency for the current run.
   *
   * <p>
   * The efficiency is degraded from a fixed clean baseline (the design efficiency for a fixed setpoint, or the
   * compressor-chart value for the current operating point) so repeated {@link #run(java.util.UUID)} calls do not
   * compound the degradation. The {@link #getDegradationFactor()} and {@link #getFoulingFactor()} reporting fields are
   * updated from the deposit model.
   * </p>
   */
  private void applyDepositDegradation() {
    if (depositModel == null) {
      return;
    }
    double effMultiplier = depositModel.getEfficiencyMultiplier();
    degradationFactor = effMultiplier;
    foulingFactor = 1.0 - depositModel.getHeadMultiplier();
    // When a performance chart is in use, degradation must be applied through a degraded chart (see
    // buildDegradedChart), which reduces both delivered head and efficiency. Do not additionally
    // mutate the efficiency here, otherwise the efficiency loss would be double-counted.
    if (getCompressorChart() != null && getCompressorChart().isUseCompressorChart()) {
      return;
    }
    double cleanEfficiency;
    if (useEnergyEfficiencyChart()) {
      // Chart already set the clean efficiency for this operating point.
      cleanEfficiency = polytropicEfficiency;
    } else {
      if (Double.isNaN(designPolytropicEfficiency)) {
        designPolytropicEfficiency = polytropicEfficiency;
      }
      cleanEfficiency = designPolytropicEfficiency;
    }
    // Preserve the clean baseline so repeated run() calls do not compound the degradation.
    polytropicEfficiency = normalizeEfficiency(cleanEfficiency * effMultiplier, "polytropicEfficiency");
  }

  /**
   * Build a degraded performance chart from the current (clean) compressor chart and the attached
   * {@link CompressorDeposit} model.
   *
   * <p>
   * This produces the compressor map after the accumulated deposit (for example after 500 operating hours): the head
   * and polytropic-efficiency curves are scaled by the deposit head and efficiency multipliers, and the surge and
   * stone-wall curves are regenerated. The returned chart can be inspected/plotted, or installed on the compressor with
   * {@code getCompressorChart-style replacement} to simulate the degraded machine.
   * </p>
   *
   * @return the degraded chart, or {@code null} if no chart or no deposit model is available
   */
  public CompressorChart buildDegradedChart() {
    if (depositModel == null || !(compressorChart instanceof CompressorChart)) {
      return null;
    }
    return ((CompressorChart) compressorChart).getDegradedChart(depositModel.getHeadMultiplier(),
        depositModel.getEfficiencyMultiplier());
  }

  /**
   * Perform an online (live) wash of the attached {@link CompressorDeposit} model with a wash fluid.
   *
   * <p>
   * Dissolves deposit the fluid can remove (for example water for salt, xylene for elemental sulfur), updating the
   * deposit model in place so a subsequent {@link #run(java.util.UUID)} reflects the recovered performance. Use
   * {@link CompressorDepositWash#recommend(CompressorDeposit)} to choose a fluid and {@link CompressorDepositWash}
   * planning methods to size the rate/duration.
   * </p>
   *
   * @param fluid wash fluid
   * @param fluidRateKgHr wash fluid mass rate in kg/hr
   * @param durationHours wash duration in hours
   * @return the wash result, or {@code null} if no deposit model is attached
   */
  public CompressorDepositWash.WashResult washOnline(WashFluid fluid, double fluidRateKgHr, double durationHours) {
    if (depositModel == null) {
      return null;
    }
    return new CompressorDepositWash().wash(depositModel, fluid, fluidRateKgHr, durationHours);
  }

  /**
   * Get the total operating hours.
   *
   * @return operating hours
   */
  public double getOperatingHours() {
    return operatingHours;
  }

  /**
   * Set the total operating hours.
   *
   * @param hours operating hours
   */
  public void setOperatingHours(double hours) {
    this.operatingHours = hours;
  }

  /**
   * Add operating time.
   *
   * @param hours hours to add
   */
  public void addOperatingHours(double hours) {
    this.operatingHours += hours;
  }

  /**
   * Get the surge warning threshold.
   *
   * @return threshold as ratio (e.g., 0.15 = 15% margin)
   */
  public double getSurgeWarningThreshold() {
    return surgeWarningThreshold;
  }

  /**
   * Set the surge warning threshold.
   *
   * @param threshold threshold as ratio
   */
  public void setSurgeWarningThreshold(double threshold) {
    this.surgeWarningThreshold = threshold;
  }

  /**
   * Get the surge critical threshold.
   *
   * @return threshold as ratio (e.g., 0.05 = 5% margin)
   */
  public double getSurgeCriticalThreshold() {
    return surgeCriticalThreshold;
  }

  /**
   * Set the surge critical threshold.
   *
   * @param threshold threshold as ratio
   */
  public void setSurgeCriticalThreshold(double threshold) {
    this.surgeCriticalThreshold = threshold;
  }

  /**
   * Get the stone wall warning threshold.
   *
   * @return threshold as ratio
   */
  public double getStoneWallWarningThreshold() {
    return stoneWallWarningThreshold;
  }

  /**
   * Set the stone wall warning threshold.
   *
   * @param threshold threshold as ratio
   */
  public void setStoneWallWarningThreshold(double threshold) {
    this.stoneWallWarningThreshold = threshold;
  }

  /**
   * Check surge margin and fire events if thresholds are crossed.
   */
  public void checkSurgeMargin() {
    double surgeMargin = getDistanceToSurge();

    // Check for critical threshold
    if (surgeMargin <= surgeCriticalThreshold) {
      if (!surgeCriticalActive) {
        surgeCriticalActive = true;
        fireSurgeApproachEvent(surgeMargin, true);
      }
    } else if (surgeMargin <= surgeWarningThreshold) {
      if (!surgeWarningActive) {
        surgeWarningActive = true;
        surgeCriticalActive = false;
        fireSurgeApproachEvent(surgeMargin, false);
      }
    } else {
      surgeWarningActive = false;
      surgeCriticalActive = false;
    }

    // Check for actual surge
    if (surgeMargin < 0) {
      fireSurgeOccurredEvent(surgeMargin);
      setOperatingState(CompressorState.SURGE_PROTECTION);
    }
  }

  /**
   * Check stone wall margin and fire events if threshold is crossed.
   */
  public void checkStoneWallMargin() {
    double stoneWallMargin = getDistanceToStoneWall();
    if (stoneWallMargin <= stoneWallWarningThreshold) {
      fireStoneWallApproachEvent(stoneWallMargin);
    }
  }

  /**
   * Check speed limits and fire events if limits are exceeded.
   */
  public void checkSpeedLimits() {
    if (isHigherThanMaxSpeed()) {
      if (!speedLimitWarningActive) {
        speedLimitWarningActive = true;
        fireSpeedLimitExceededEvent(getSpeed(), getRatioToMaxSpeed());
      }
      setOperatingState(CompressorState.SPEED_LIMITED);
    } else if (isLowerThanMinSpeed() && operatingState.isOperational()) {
      fireSpeedBelowMinimumEvent(getSpeed(), getRatioToMinSpeed());
    } else {
      speedLimitWarningActive = false;
    }
  }

  /**
   * Check driver power limits and fire events if limits are exceeded.
   */
  public void checkPowerLimits() {
    if (driver != null) {
      double currentPower = getPower("kW");
      double maxPower = driver.getMaxAvailablePower();
      if (currentPower > maxPower) {
        firePowerLimitExceededEvent(currentPower, maxPower);
      }
    }
  }

  /**
   * Start the compressor following the startup profile.
   *
   * @param targetOperatingSpeed the final target speed in RPM
   */
  public void startCompressor(double targetOperatingSpeed) {
    if (!operatingState.canStart()) {
      logger.warn("Cannot start compressor from state: {}", operatingState);
      return;
    }

    this.targetSpeed = targetOperatingSpeed;
    this.startupElapsedTime = 0.0;
    setOperatingState(CompressorState.STARTING);

    if (startupProfile == null) {
      startupProfile = new StartupProfile();
    }

    // Open antisurge valve if required
    if (startupProfile.isRequireAntisurgeOpen() && antiSurge != null) {
      antiSurge.setActive(true);
    }
  }

  /**
   * Stop the compressor following the shutdown profile.
   *
   * @param type the type of shutdown
   */
  public void stopCompressor(ShutdownProfile.ShutdownType type) {
    if (operatingState == CompressorState.STOPPED || operatingState == CompressorState.SHUTDOWN) {
      return;
    }

    this.speedAtShutdownStart = getSpeed();
    this.shutdownElapsedTime = 0.0;
    setOperatingState(CompressorState.SHUTDOWN);

    if (shutdownProfile == null) {
      shutdownProfile = new ShutdownProfile(type, speedAtShutdownStart);
    } else {
      shutdownProfile.setShutdownType(type, speedAtShutdownStart);
    }
  }

  /**
   * Normal shutdown.
   */
  public void stopCompressor() {
    stopCompressor(ShutdownProfile.ShutdownType.NORMAL);
  }

  /**
   * Emergency shutdown (ESD).
   */
  public void emergencyShutdown() {
    stopCompressor(ShutdownProfile.ShutdownType.EMERGENCY);
    setOperatingState(CompressorState.TRIPPED);
  }

  /**
   * Update the compressor state during a transient simulation step.
   *
   * <p>
   * This method should be called during dynamic simulation to update the compressor speed, state, and fire appropriate
   * events.
   * </p>
   *
   * @param timeStep the time step in seconds
   */
  public void updateDynamicState(double timeStep) {
    // Update operating hours if running
    if (operatingState.isOperational()) {
      addOperatingHours(timeStep / 3600.0);
    }

    // Handle state-specific updates
    switch (operatingState) {
    case STARTING:
      updateStartup(timeStep);
      break;
    case SHUTDOWN:
    case DEPRESSURIZING:
      updateShutdown(timeStep);
      break;
    case RUNNING:
    case SURGE_PROTECTION:
      // Check limits during normal operation
      checkSurgeMargin();
      checkStoneWallMargin();
      checkSpeedLimits();
      checkPowerLimits();

      // Update speed if in auto-speed mode
      if (autoSpeedMode) {
        updateAutoSpeed();
      }
      break;
    default:
      break;
    }

    // Record to history if enabled
    recordOperatingPoint(operatingHours * 3600.0);
  }

  /**
   * Update startup sequence.
   *
   * @param timeStep time step in seconds
   */
  private void updateStartup(double timeStep) {
    startupElapsedTime += timeStep;

    if (startupProfile != null) {
      double targetSpd = startupProfile.getTargetSpeedAtTime(startupElapsedTime, targetSpeed);
      updateSpeedWithInertia(targetSpd, timeStep);

      if (startupProfile.isStartupComplete(startupElapsedTime, getSpeed(), targetSpeed, 10.0)) {
        setOperatingState(CompressorState.RUNNING);
        fireStartupCompleteEvent();
      }
    } else {
      // Simple linear ramp if no profile
      updateSpeedWithInertia(targetSpeed, timeStep);
      if (Math.abs(getSpeed() - targetSpeed) < 10.0) {
        setOperatingState(CompressorState.RUNNING);
        fireStartupCompleteEvent();
      }
    }
  }

  /**
   * Update shutdown sequence.
   *
   * @param timeStep time step in seconds
   */
  private void updateShutdown(double timeStep) {
    shutdownElapsedTime += timeStep;

    if (shutdownProfile != null) {
      double targetSpd = shutdownProfile.getTargetSpeedAtTime(shutdownElapsedTime, speedAtShutdownStart);
      updateSpeedWithInertia(targetSpd, timeStep);

      // Open antisurge if needed
      if (shutdownProfile.shouldOpenAntisurge(shutdownElapsedTime) && antiSurge != null) {
        antiSurge.setActive(true);
      }

      if (shutdownProfile.isShutdownComplete(shutdownElapsedTime, getSpeed())) {
        setSpeed(0.0);
        setOperatingState(CompressorState.STOPPED);
        fireShutdownCompleteEvent();
      }
    } else {
      // Simple linear ramp down if no profile
      updateSpeedWithInertia(0.0, timeStep);
      if (getSpeed() < 10.0) {
        setSpeed(0.0);
        setOperatingState(CompressorState.STOPPED);
        fireShutdownCompleteEvent();
      }
    }
  }

  /**
   * Update speed considering inertia constraints.
   *
   * @param targetSpd target speed in RPM
   * @param timeStep time step in seconds
   */
  private void updateSpeedWithInertia(double targetSpd, double timeStep) {
    double currentSpd = getSpeed();
    double speedDiff = targetSpd - currentSpd;

    if (Math.abs(speedDiff) < 0.1) {
      setSpeed(targetSpd);
      return;
    }

    double maxChange;
    if (driver != null) {
      // Use driver model for acceleration limits
      double newSpeed = driver.calculateSpeedChange(currentSpd, targetSpd, getPower("kW"), timeStep);
      setSpeed(newSpeed);
    } else {
      // Use simple rate limits
      if (speedDiff > 0) {
        maxChange = maxAccelerationRate * timeStep;
        setSpeed(currentSpd + Math.min(speedDiff, maxChange));
      } else {
        maxChange = maxDecelerationRate * timeStep;
        setSpeed(currentSpd + Math.max(speedDiff, -maxChange));
      }
    }
  }

  /**
   * Update speed automatically based on operating point.
   */
  private void updateAutoSpeed() {
    if (compressorChart != null && compressorChart.isUseCompressorChart()) {
      double flow = getInletStream().getFlowRate("m3/hr");
      double head = getPolytropicFluidHead();
      double calculatedSpeed = compressorChart.getSpeed(flow, head);
      if (!Double.isNaN(calculatedSpeed) && calculatedSpeed > 0) {
        setTargetSpeed(calculatedSpeed);
      }
    }
  }

  /**
   * Get the effective polytropic head accounting for degradation.
   *
   * @return effective head in kJ/kg
   */
  public double getEffectivePolytropicHead() {
    return polytropicFluidHead * degradationFactor * (1.0 - foulingFactor);
  }

  /**
   * Get the effective efficiency accounting for degradation.
   *
   * @return effective polytropic efficiency
   */
  public double getEffectivePolytropicEfficiency() {
    return polytropicEfficiency * degradationFactor;
  }

  // Event firing methods

  /**
   * Fire surge approach event to all listeners.
   *
   * @param surgeMargin current surge margin
   * @param isCritical true if critical threshold
   */
  private void fireSurgeApproachEvent(double surgeMargin, boolean isCritical) {
    if (eventListeners != null) {
      for (CompressorEventListener listener : eventListeners) {
        listener.onSurgeApproach(this, surgeMargin, isCritical);
      }
    }
  }

  /**
   * Fire surge occurred event.
   *
   * @param surgeMargin current surge margin
   */
  private void fireSurgeOccurredEvent(double surgeMargin) {
    if (eventListeners != null) {
      for (CompressorEventListener listener : eventListeners) {
        listener.onSurgeOccurred(this, surgeMargin);
      }
    }
  }

  /**
   * Fire speed limit exceeded event.
   *
   * @param currentSpeed current speed
   * @param ratio ratio to max speed
   */
  private void fireSpeedLimitExceededEvent(double currentSpeed, double ratio) {
    if (eventListeners != null) {
      for (CompressorEventListener listener : eventListeners) {
        listener.onSpeedLimitExceeded(this, currentSpeed, ratio);
      }
    }
  }

  /**
   * Fire speed below minimum event.
   *
   * @param currentSpeed current speed
   * @param ratio ratio to min speed
   */
  private void fireSpeedBelowMinimumEvent(double currentSpeed, double ratio) {
    if (eventListeners != null) {
      for (CompressorEventListener listener : eventListeners) {
        listener.onSpeedBelowMinimum(this, currentSpeed, ratio);
      }
    }
  }

  /**
   * Fire power limit exceeded event.
   *
   * @param currentPower current power in kW
   * @param maxPower max available power in kW
   */
  private void firePowerLimitExceededEvent(double currentPower, double maxPower) {
    if (eventListeners != null) {
      for (CompressorEventListener listener : eventListeners) {
        listener.onPowerLimitExceeded(this, currentPower, maxPower);
      }
    }
  }

  /**
   * Fire state change event.
   *
   * @param oldState previous state
   * @param newState new state
   */
  private void fireStateChangeEvent(CompressorState oldState, CompressorState newState) {
    if (eventListeners != null) {
      for (CompressorEventListener listener : eventListeners) {
        listener.onStateChange(this, oldState, newState);
      }
    }
  }

  /**
   * Fire stone wall approach event.
   *
   * @param stoneWallMargin margin to stone wall
   */
  private void fireStoneWallApproachEvent(double stoneWallMargin) {
    if (eventListeners != null) {
      for (CompressorEventListener listener : eventListeners) {
        listener.onStoneWallApproach(this, stoneWallMargin);
      }
    }
  }

  /**
   * Fire startup complete event.
   */
  private void fireStartupCompleteEvent() {
    if (eventListeners != null) {
      for (CompressorEventListener listener : eventListeners) {
        listener.onStartupComplete(this);
      }
    }
  }

  /**
   * Fire shutdown complete event.
   */
  private void fireShutdownCompleteEvent() {
    if (eventListeners != null) {
      for (CompressorEventListener listener : eventListeners) {
        listener.onShutdownComplete(this);
      }
    }
  }

  /**
   * Acknowledge a tripped compressor to allow restart.
   */
  public void acknowledgeTrip() {
    if (operatingState == CompressorState.TRIPPED) {
      setOperatingState(CompressorState.STANDBY);
    }
  }

  /**
   * Reset all dynamic simulation state.
   */
  public void resetDynamicState() {
    operatingState = CompressorState.STOPPED;
    startupElapsedTime = 0.0;
    shutdownElapsedTime = 0.0;
    speedAtShutdownStart = 0.0;
    surgeWarningActive = false;
    surgeCriticalActive = false;
    speedLimitWarningActive = false;
    if (driver != null) {
      driver.resetOverloadTimer();
    }
  }

  // ==================== CapacityConstrainedEquipment Interface Implementation
  // ====================

  private static boolean validPowerBasis(double powerKW) {
    return Double.isFinite(powerKW) && powerKW > 0.0;
  }

  private double mechanicalPowerBasisKW() {
    return getMechanicalDesign() == null ? 0.0 : getMechanicalDesign().maxDesignPower;
  }

  private double availablePowerBasisKW() {
    if (driver != null && driver.getRatedSpeed() > 0 && speed > 0) {
      return driver.getMaxAvailablePowerAtSpeed(speed);
    }
    double design = mechanicalPowerBasisKW();
    if (validPowerBasis(design)) {
      return design;
    }
    return driver == null ? 0.0 : driver.getRatedPower() * 1.1;
  }

  private double ratedPowerBasisKW() {
    return driver != null && validPowerBasis(driver.getRatedPower()) ? driver.getRatedPower()
        : mechanicalPowerBasisKW();
  }

  private double shaftPowerPercent(double basisKW) {
    if (!validPowerBasis(basisKW) || getThermoSystem() == null) {
      return 0.0;
    }
    double duty = getPower("kW");
    return duty > 0.0 ? (duty / basisKW) * 100.0 : 0.0;
  }

  /**
   * Initializes default capacity constraints for this compressor.
   *
   * <p>
   * Creates constraints for speed, power, and surge margin based on the compressor's design parameters. Additional
   * constraints can be added after construction.
   * </p>
   */
  protected void initializeCapacityConstraints() {
    // Determine max speed from curve, mechanical limit, OR driver rated speed
    // Priority: Use driver rated speed if available, otherwise mechanical limit, otherwise chart
    // max
    double effectiveMaxSpeed = maxspeed;
    double effectiveMinSpeed = minspeed;
    // Speed, surge and stonewall constraints are only physically meaningful when a compressor
    // performance chart is active. Without a chart the compressor runs on a fixed
    // outlet-pressure/polytropic-efficiency model where speed is not used and surge/stonewall
    // distances are undefined (getDistanceToSurge() returns +Infinity, pinning utilization at a
    // degenerate flat 100%). Gate those constraints on chart availability so the utilization
    // observation stays smooth and power-driven for chartless compressors.
    final boolean chartActive = getCompressorChart() != null && getCompressorChart().isUseCompressorChart();
    if (chartActive) {
      double curveMaxSpeed = getCompressorChart().getMaxSpeedCurve();
      double curveMinSpeed = getCompressorChart().getMinSpeedCurve();
      if (!Double.isNaN(curveMaxSpeed) && curveMaxSpeed > 0) {
        effectiveMaxSpeed = Math.min(maxspeed, curveMaxSpeed);
      }
      if (!Double.isNaN(curveMinSpeed) && curveMinSpeed > 0 && curveMinSpeed < Double.MAX_VALUE) {
        effectiveMinSpeed = Math.max(minspeed, curveMinSpeed);
      }
    }

    // NOTE: The driver rated speed is NOT used to clamp effectiveMaxSpeed.
    // For VFD motors, the rated speed is the base speed (constant torque region).
    // Above base speed the motor enters field-weakening (constant power region)
    // with reduced torque — but this power limitation is already captured by the
    // power constraint which uses driver.getMaxAvailablePowerAtSpeed(speed).
    // Using the driver rated speed as a hard speed limit would double-count the
    // limitation and make all operating points above base speed appear infeasible.
    // The speed constraint should reflect the MECHANICAL maximum (chart max or
    // compressor design limit), not the electrical base speed.

    // Max speed constraint (from curve or mechanical limit)
    // Design value = max speed, so utilization = currentSpeed / maxSpeed
    // This gives proper utilization: 87% speed = 87% utilization
    final double maxSpeedLimit = effectiveMaxSpeed;
    addCapacityConstraint(StandardConstraintType.COMPRESSOR_SPEED.createConstraint().setDesignValue(maxSpeedLimit)
        .setMaxValue(maxSpeedLimit).setWarningThreshold(0.9).setValueSupplier(() -> this.speed)
        .setEnabled(chartActive));

    // Min speed constraint (from curve minimum)
    // This constraint tracks if the compressor speed is above the minimum allowable
    // speed
    // Utilization = minSpeed/currentSpeed: <100% means above min (good), >100%
    // means below min
    // (bad)
    if (effectiveMinSpeed > 0) {
      final double minSpeedLimit = effectiveMinSpeed;
      addCapacityConstraint(
          StandardConstraintType.COMPRESSOR_MIN_SPEED.createConstraint().setDesignValue(Double.MAX_VALUE) // MAX_VALUE
              // signals
              // this is a
              // min
              // constraint
              .setMinValue(minSpeedLimit).setWarningThreshold(0.95) // Warning when within 5%
              // of minimum
              .setValueSupplier(() -> this.speed).setEnabled(chartActive));
    }

    // Read the live basis because mechanical design and driver ratings can change after initialization.
    addCapacityConstraint(StandardConstraintType.COMPRESSOR_POWER.createConstraint().setUnit("%").setDesignValue(100.0)
        .setMaxValue(110.0).setWarningThreshold(0.9)
        .setDescription("Shaft power as % of available driver or mechanical design power (requires a positive limit)")
        .setAvailabilitySupplier(() -> validPowerBasis(availablePowerBasisKW()))
        .setValueSupplier(() -> shaftPowerPercent(availablePowerBasisKW())));

    addCapacityConstraint(new CapacityConstraint("ratedPower", "%", CapacityConstraint.ConstraintType.DESIGN)
        .setDesignValue(100.0).setMaxValue(110.0).setWarningThreshold(0.9)
        .setDescription("Shaft power as % of driver rating or mechanical design power (requires a positive rating)")
        .setAvailabilitySupplier(() -> validPowerBasis(ratedPowerBasisKW()))
        .setValueSupplier(() -> shaftPowerPercent(ratedPowerBasisKW())));

    // Surge margin constraint
    // The capacity abstraction expects the raw physical margin as current value and
    // represents a minimum-good constraint with designValue = Double.MAX_VALUE.
    // getDistanceToSurge() returns (currentFlow / surgeFlow) - 1.
    addCapacityConstraint(StandardConstraintType.COMPRESSOR_SURGE_MARGIN.createConstraint()
        .setDesignValue(Double.MAX_VALUE).setMinValue(10.0).setWarningThreshold(0.85)
        .setUtilizationFunction(CapacityConstraint::getMarginUtilization).setValueSupplier(() -> {
          double marginRatio = this.getDistanceToSurge();
          if (Double.isNaN(marginRatio) || Double.isInfinite(marginRatio)) {
            return 0.0;
          }
          return marginRatio * 100.0;
        }).setEnabled(chartActive));

    // Stonewall margin constraint
    // getDistanceToStoneWall() returns (stoneWallFlow / currentFlow) - 1.
    addCapacityConstraint(StandardConstraintType.COMPRESSOR_STONEWALL_MARGIN.createConstraint()
        .setDesignValue(Double.MAX_VALUE).setMinValue(5.0).setWarningThreshold(0.90)
        .setUtilizationFunction(CapacityConstraint::getMarginUtilization).setValueSupplier(() -> {
          double marginRatio = this.getDistanceToStoneWall();
          if (Double.isNaN(marginRatio) || Double.isInfinite(marginRatio)) {
            return 0.0;
          }
          return marginRatio * 100.0;
        }).setEnabled(chartActive));

    // Discharge temperature constraint
    // Track actual discharge temperature vs maximum allowable
    if (isSetMaxDischargeTemperature) {
      final double maxTempC = maxDischargeTemperature - 273.15;
      addCapacityConstraint(new CapacityConstraint("dischargeTemperature").setDesignValue(maxTempC)
          .setMaxValue(maxTempC * 1.1).setUnit("C").setSeverity(CapacityConstraint.ConstraintSeverity.HARD)
          .setWarningThreshold(0.9).setValueSupplier(() -> {
            if (getOutletStream() == null || getOutletStream().getThermoSystem() == null) {
              return 0.0;
            }
            return getOutletStream().getTemperature("C");
          }));
    }
  }

  /**
   * Reinitializes capacity constraints with current configuration.
   *
   * <p>
   * Call this method after setting compressor charts or changing speed limits to update the constraints with the new
   * values. This clears existing constraints and recreates them based on current settings.
   * </p>
   */
  public void reinitializeCapacityConstraints() {
    ensureCapacityConstraintsInitialized();
    capacityConstraints.clear();
    initializeCapacityConstraints();
  }

  /**
   * Ensures the capacity constraints map is initialized. Called after deserialization since the map is transient.
   */
  private void ensureCapacityConstraintsInitialized() {
    if (capacityConstraints == null) {
      capacityConstraints = new LinkedHashMap<String, CapacityConstraint>();
      initializeCapacityConstraints();
    }
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, CapacityConstraint> getCapacityConstraints() {
    ensureCapacityConstraintsInitialized();
    return Collections.unmodifiableMap(capacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public CapacityConstraint getBottleneckConstraint() {
    ensureCapacityConstraintsInitialized();
    CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if (!constraint.isEnabled()) {
        continue;
      }
      double util = constraint.getUtilization();
      if (!Double.isNaN(util) && util > maxUtil) {
        maxUtil = util;
        bottleneck = constraint;
      }
    }
    return bottleneck;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityExceeded() {
    ensureCapacityConstraintsInitialized();
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if (constraint.isEnabled() && constraint.isViolated()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    ensureCapacityConstraintsInitialized();
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if (constraint.isEnabled() && constraint.isHardLimitExceeded()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Evaluates all capacity constraints and logs warnings for any violations or near-limit conditions detected after a
   * compressor run.
   *
   * <p>
   * This method is called automatically at the end of {@link #run(UUID)}. It iterates through all registered
   * constraints, updates their current values via the value suppliers, and logs appropriate warnings. Violations at
   * CRITICAL or HARD severity are logged as errors; SOFT and ADVISORY violations as warnings. Near-limit conditions
   * (within warning threshold) are logged as info.
   * </p>
   */
  protected void evaluateCapacityConstraints() {
    ensureCapacityConstraintsInitialized();
    for (Map.Entry<String, CapacityConstraint> entry : capacityConstraints.entrySet()) {
      CapacityConstraint constraint = entry.getValue();
      if (!constraint.isEnabled()) {
        continue;
      }
      if (constraint.isViolated()) {
        CapacityConstraint.ConstraintSeverity severity = constraint.getSeverity();
        String msg = getName() + ": capacity constraint '" + entry.getKey() + "' violated - "
            + String.format("%.1f%% utilization (limit: %.1f %s)", constraint.getUtilization() * 100.0,
                constraint.getDesignValue(), constraint.getUnit());
        if (severity == CapacityConstraint.ConstraintSeverity.CRITICAL
            || severity == CapacityConstraint.ConstraintSeverity.HARD) {
          logger.error(msg);
        } else {
          logger.warn(msg);
        }
      } else if (constraint.isNearLimit()) {
        logger.info(getName() + ": capacity constraint '" + entry.getKey() + "' near limit - "
            + String.format("%.1f%% utilization", constraint.getUtilization() * 100.0));
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxUtilization() {
    ensureCapacityConstraintsInitialized();
    double maxUtil = 0.0;
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if (!constraint.isEnabled()) {
        continue;
      }
      double util = constraint.getUtilization();
      if (!Double.isNaN(util) && util > maxUtil) {
        maxUtil = util;
      }
    }
    // If no enabled constraints or all returned NaN, fall back to simulation
    // validity
    // A compressor in surge or operating outside its envelope should show high
    // utilization
    if (maxUtil == 0.0 && !isSimulationValid()) {
      // A completed zero-flow bypass does not calculate a compression head. It is not an
      // invalid operating point on a running compressor. Preserve the invalid-point sentinel
      // for actual operation, and retain all enabled physical limits above.
      if (!isActive() && thermoSystem != null && inStream != null && inStream.getFlowRate("kg/hr") == 0.0) {
        return 0.0;
      }
      return 1.5; // 150% utilization indicates operating beyond capacity
    }
    return maxUtil;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Validates that the compressor simulation produced physically reasonable results. Checks for:
   * <ul>
   * <li>Positive power consumption (compressors consume energy)</li>
   * <li>Positive polytropic head (work done on gas)</li>
   * <li>Outlet temperature greater than inlet (compression heats gas)</li>
   * <li>Pressure ratio greater than 1.0</li>
   * <li>Non-NaN values for key properties</li>
   * <li>Pressure-target convergence when chart speed solving is enabled</li>
   * <li>Speed within compressor chart limits (if chart is active)</li>
   * <li>Operating point not in surge region (if surge curve is defined)</li>
   * <li>Operating point not beyond stonewall/choke (if stonewall curve is defined)</li>
   * </ul>
   */
  @Override
  public boolean isSimulationValid() {
    if (solveSpeed && compressorChart.isUseCompressorChart() && !speedSolveConverged) {
      return false;
    }
    // Check basic thermodynamic system
    if (thermoSystem == null) {
      return false;
    }

    // Check for NaN values
    double power = getPower();
    double head = getPolytropicFluidHead();
    double inletTemp = getInletTemperature();
    double outletTemp = getOutletTemperature();
    double pressureRatio = getActualCompressionRatio();

    if (Double.isNaN(power) || Double.isNaN(head) || Double.isNaN(inletTemp) || Double.isNaN(outletTemp)
        || Double.isNaN(pressureRatio)) {
      return false;
    }

    // Power must be positive (compressor consumes energy)
    if (power < 0) {
      return false;
    }

    // Polytropic head must be strictly positive (work done on gas)
    // Zero head indicates invalid operating point (e.g., speed outside chart range)
    if (head <= 0) {
      return false;
    }

    // Outlet temperature must be greater than or equal to inlet for compression
    // (Allow small tolerance for numerical precision)
    if (outletTemp < inletTemp - 1.0) {
      return false;
    }

    // Pressure ratio must be >= 1.0 for compression
    if (pressureRatio < 0.99) {
      return false;
    }

    // Check if operating within compressor chart speed limits (if chart is active)
    if (getCompressorChart() != null && getCompressorChart().isUseCompressorChart()) {
      double chartMinSpeed = getCompressorChart().getMinSpeedCurve();
      double chartMaxSpeed = getCompressorChart().getMaxSpeedCurve();
      // Strict enforcement - speed must be within chart boundaries
      if (chartMinSpeed > 0 && speed < chartMinSpeed) {
        return false;
      }
      if (chartMaxSpeed > 0 && speed > chartMaxSpeed) {
        return false;
      }

      // Check if operating in surge region (if surge curve is defined)
      // Skip surge check if AntiSurge is active - the controller handles surge
      // protection
      if (getCompressorChart().getSurgeCurve() != null && getCompressorChart().getSurgeCurve().isActive()
          && !(getAntiSurge() != null && getAntiSurge().isActive())) {
        try {
          double actualFlow = getInletStream().getFlowRate("m3/hr");
          double polytropicHeadValue = getHeadInChartUnit();
          double surgeFlow = getCompressorChart().getSurgeCurve().getSurgeFlow(polytropicHeadValue);
          // Only flag as surge if actual flow is significantly below surge flow
          // Allow small tolerance (0.5%) to handle floating-point precision and
          // compressors operating exactly on the surge line with anti-surge control
          double surgeTolerance = 0.005; // 0.5% tolerance
          if (actualFlow < surgeFlow * (1.0 - surgeTolerance)) {
            return false;
          }
        } catch (Exception e) {
          // If we can't check surge, don't fail validation
          logger.debug("Could not check surge condition: " + e.getMessage());
        }
      }

      // Check if operating beyond stonewall (choke) region (if stonewall curve is
      // defined)
      if (getCompressorChart().getStoneWallCurve() != null && getCompressorChart().getStoneWallCurve().isActive()) {
        try {
          double actualFlow = getInletStream().getFlowRate("m3/hr");
          double polytropicHeadValue = getHeadInChartUnit();
          if (getCompressorChart().getStoneWallCurve().isStoneWall(polytropicHeadValue, actualFlow)) {
            return false;
          }
        } catch (Exception e) {
          // If we can't check stonewall, don't fail validation
          logger.debug("Could not check stonewall condition: " + e.getMessage());
        }
      }
    }

    return true;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns detailed validation errors for the compressor simulation.
   * </p>
   */
  @Override
  public List<String> getSimulationValidationErrors() {
    List<String> errors = new ArrayList<String>();
    if (solveSpeed && compressorChart.isUseCompressorChart() && !speedSolveConverged) {
      errors.add(getName() + ": Speed solve did not converge to the requested outlet pressure (residual "
          + speedSolvePressureResidual + " bar)");
    }

    if (thermoSystem == null) {
      errors.add(getName() + ": No thermodynamic system - simulation not run");
      return errors;
    }

    double power = getPower();
    double head = getPolytropicFluidHead();
    double inletTemp = getInletTemperature();
    double outletTemp = getOutletTemperature();
    double pressureRatio = getActualCompressionRatio();

    if (Double.isNaN(power)) {
      errors.add(getName() + ": Power calculation returned NaN");
    } else if (power < 0) {
      errors.add(String.format("%s: Negative power (%.1f kW) - compressor beyond operating envelope", getName(),
          power / 1000.0));
    }

    if (Double.isNaN(head)) {
      errors.add(getName() + ": Polytropic head calculation returned NaN");
    } else if (head <= 0) {
      errors.add(
          String.format("%s: Zero or negative polytropic head (%.2f J/kg) - compressor outside valid operating range",
              getName(), head));
    }

    if (Double.isNaN(pressureRatio)) {
      errors.add(getName() + ": Pressure ratio calculation returned NaN");
    } else if (pressureRatio < 0.99) {
      errors.add(
          String.format("%s: Pressure ratio (%.2f) less than 1.0 - indicates pressure drop", getName(), pressureRatio));
    }

    if (Double.isNaN(outletTemp) || Double.isNaN(inletTemp)) {
      errors.add(getName() + ": Temperature calculation returned NaN");
    } else if (outletTemp < inletTemp - 1.0) {
      errors.add(
          String.format("%s: Outlet temperature (%.1f K) less than inlet (%.1f K)", getName(), outletTemp, inletTemp));
    }

    // Check if operating within compressor chart speed limits
    if (getCompressorChart() != null && getCompressorChart().isUseCompressorChart()) {
      double chartMinSpeed = getCompressorChart().getMinSpeedCurve();
      double chartMaxSpeed = getCompressorChart().getMaxSpeedCurve();
      if (chartMinSpeed > 0 && speed < chartMinSpeed * 0.95) {
        errors.add(String.format("%s: Speed (%.0f RPM) below chart minimum (%.0f RPM) - outside valid operating range",
            getName(), speed, chartMinSpeed));
      }
      if (chartMaxSpeed > 0 && speed > chartMaxSpeed * 1.05) {
        errors.add(String.format("%s: Speed (%.0f RPM) above chart maximum (%.0f RPM) - outside valid operating range",
            getName(), speed, chartMaxSpeed));
      }

      // Check surge condition (skip if AntiSurge is active - controller handles it)
      if (getCompressorChart().getSurgeCurve() != null && getCompressorChart().getSurgeCurve().isActive()
          && !(getAntiSurge() != null && getAntiSurge().isActive())) {
        try {
          double actualFlow = getInletStream().getFlowRate("m3/hr");
          double polytropicHeadValue = getHeadInChartUnit();
          double surgeFlow = getCompressorChart().getSurgeCurve().getSurgeFlow(polytropicHeadValue);
          // Only flag as surge if actual flow is significantly below surge flow
          // Allow small tolerance (0.5%) to handle floating-point precision and
          // compressors operating exactly on the surge line with anti-surge control
          double surgeTolerance = 0.005; // 0.5% tolerance
          if (actualFlow < surgeFlow * (1.0 - surgeTolerance)) {
            double surgeMargin = (actualFlow - surgeFlow) / surgeFlow * 100.0;
            errors.add(String.format(
                "%s: Operating in SURGE region - actual flow %.0f m3/hr < surge flow %.0f m3/hr (margin: %.1f%%)",
                getName(), actualFlow, surgeFlow, surgeMargin));
          }
        } catch (Exception e) {
          // Ignore if we can't check
        }
      }

      // Check stonewall condition
      if (getCompressorChart().getStoneWallCurve() != null && getCompressorChart().getStoneWallCurve().isActive()) {
        try {
          double actualFlow = getInletStream().getFlowRate("m3/hr");
          double polytropicHeadValue = getHeadInChartUnit();
          if (getCompressorChart().getStoneWallCurve().isStoneWall(polytropicHeadValue, actualFlow)) {
            double stonewallFlow = getCompressorChart().getStoneWallCurve().getStoneWallFlow(polytropicHeadValue);
            errors.add(String.format(
                "%s: Operating beyond STONEWALL (choke) - actual flow %.0f m3/hr > stonewall flow %.0f m3/hr",
                getName(), actualFlow, stonewallFlow));
          }
        } catch (Exception e) {
          // Ignore if we can't check
        }
      }
    }

    return errors;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Checks if the compressor is operating within its valid envelope (between surge and stonewall).
   * </p>
   */
  @Override
  public boolean isWithinOperatingEnvelope() {
    if (!isSimulationValid()) {
      return false;
    }

    // Check surge condition
    if (isSurge()) {
      return false;
    }

    // Check stonewall condition
    if (isStoneWall()) {
      return false;
    }

    // Check if compressor chart is being used and we're within bounds
    if (getCompressorChart() != null && getCompressorChart().isUseCompressorChart()) {
      double surgeMargin = getDistanceToSurge();
      double stonewallMargin = getDistanceToStoneWall();

      // Negative margin means beyond the limit
      if (!Double.isNaN(surgeMargin) && !Double.isInfinite(surgeMargin) && surgeMargin < 0) {
        return false;
      }
      if (!Double.isNaN(stonewallMargin) && !Double.isInfinite(stonewallMargin) && stonewallMargin < 0) {
        return false;
      }
    }

    return true;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getOperatingEnvelopeViolation() {
    if (!isSimulationValid()) {
      List<String> errors = getSimulationValidationErrors();
      if (!errors.isEmpty()) {
        return errors.get(0);
      }
      return "Invalid simulation result";
    }

    if (isSurge()) {
      return "Operating below surge limit - flow too low for current head";
    }

    if (isStoneWall()) {
      return "Operating above stonewall (choke) limit - flow too high";
    }

    if (getCompressorChart() != null && getCompressorChart().isUseCompressorChart()) {
      double surgeMargin = getDistanceToSurge();
      double stonewallMargin = getDistanceToStoneWall();

      if (!Double.isNaN(surgeMargin) && !Double.isInfinite(surgeMargin) && surgeMargin < 0) {
        return String.format("Below surge: margin = %.1f%%", surgeMargin);
      }
      if (!Double.isNaN(stonewallMargin) && !Double.isInfinite(stonewallMargin) && stonewallMargin < 0) {
        return String.format("Above stonewall: margin = %.1f%%", stonewallMargin);
      }
    }

    return null;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(CapacityConstraint constraint) {
    ensureCapacityConstraintsInitialized();
    if (constraint != null) {
      capacityConstraints.put(constraint.getName(), constraint);
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    ensureCapacityConstraintsInitialized();
    return capacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    ensureCapacityConstraintsInitialized();
    capacityConstraints.clear();
  }

  /**
   * Updates the speed constraint design values.
   *
   * <p>
   * Call this method after setting design speed and maximum speed to update the constraint.
   * </p>
   *
   * @param designSpeed the design speed in RPM
   * @param maximumSpeed the maximum allowable speed in RPM
   */
  public void updateSpeedConstraint(double designSpeed, double maximumSpeed) {
    CapacityConstraint speedConstraint = capacityConstraints.get("speed");
    if (speedConstraint != null) {
      speedConstraint.setDesignValue(designSpeed);
      speedConstraint.setMaxValue(maximumSpeed);
    }
  }

  /**
   * Updates the driver and fallback mechanical power rating used by the normalized power constraint.
   *
   * <p>
   * The input is a physical rating in kW. The native constraint remains a percentage of available power, with a design
   * value of 100% and an overload limit of 110%. Its existing supplier retains driver speed dependence; enabled state,
   * severity, provenance and other constraints are preserved.
   * </p>
   *
   * @param driverPowerRating the finite positive driver power rating in kW
   * @throws IllegalArgumentException if the rating is invalid or a custom power constraint uses incompatible units
   */
  public void updatePowerConstraint(double driverPowerRating) {
    if (!Double.isFinite(driverPowerRating) || driverPowerRating <= 0.0 || !Double.isFinite(driverPowerRating * 1.1)) {
      throw new IllegalArgumentException("Driver power rating must be finite and positive in kW");
    }
    ensureCapacityConstraintsInitialized();
    CapacityConstraint powerConstraint = capacityConstraints.get("power");
    if (powerConstraint != null && !"%".equals(powerConstraint.getUnit())) {
      throw new IllegalArgumentException("Native compressor power constraint must use % units");
    }
    if (getMechanicalDesign() == null) {
      initMechanicalDesign();
    }
    getMechanicalDesign().setMaxDesignPower(driverPowerRating);
    if (driver != null) {
      driver.setRatedPower(driverPowerRating);
    }
    if (powerConstraint != null) {
      powerConstraint.setDesignValue(100.0).setMaxValue(110.0);
    }
  }

  // ============================================================================
  // AutoSizeable Implementation
  // ============================================================================

  /** Minimum default design power in kW for zero-flow compressors. */
  private static final double MIN_DEFAULT_DESIGN_POWER_KW = 100.0;

  /** Minimum default design volume flow in m3/hr for zero-flow compressors. */
  private static final double MIN_DEFAULT_DESIGN_FLOW_M3H = 500.0;

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    if (inStream == null) {
      throw new IllegalStateException("Inlet stream must be set before auto-sizing");
    }

    // First run to get operating point if not already run
    if (thermoSystem == null) {
      run();
    }

    // Initialize mechanical design if not already done
    initMechanicalDesign();
    getMechanicalDesign().calcDesign();

    // Dynamic-machine curves with surge and stonewall do not describe a screw or reciprocating compressor
    boolean centrifugal = getMechanicalDesign().getPositiveDisplacementSizing() == null;
    if (centrifugal) {
      attachTemplateMap(safetyFactor);
    }
    setDesignCapacity(safetyFactor);

    if (centrifugal) {
      // Enable speed solving - compressor will calculate speed from pressure ratio
      setSolveSpeed(true);
    }

    // Reinitialize capacity constraints with updated design values
    reinitializeCapacityConstraints();

    autoSized = true;
    logger.info("Compressor {} auto-sized as {}, safety factor {}", getName(), getMechanicalDesign().getDesignedType(),
        safetyFactor);
  }

  /**
   * Generate a map from the curve template at the operating point, attach it and set the speed limits from it.
   *
   * @param safetyFactor speed margin above the operating point
   */
  private void attachTemplateMap(double safetyFactor) {
    // Generate compressor curves from template scaled to current operating point
    CompressorChartGenerator chartGenerator = new CompressorChartGenerator(this);
    chartGenerator.setChartType("interpolate and extrapolate");

    // Select template based on application (can be overridden via setCurveTemplate)
    CompressorChartInterface generatedChart = chartGenerator.generateFromTemplate(curveTemplate, numberOfSpeedCurves);

    // The top template curve is the current speed. Flow follows speed, so the flow margin needs the same speed margin.
    double marginSpeed = getSpeed() * safetyFactor;
    if (marginSpeed > generatedChart.getMaxSpeedCurve()) {
      double[] templateSpeeds = generatedChart.getSpeeds();
      double[] speedsWithMargin = java.util.Arrays.copyOf(templateSpeeds, templateSpeeds.length + 1);
      speedsWithMargin[templateSpeeds.length] = marginSpeed;
      generatedChart = chartGenerator.generateFromTemplate(curveTemplate, speedsWithMargin);
    }

    // Set the chart on the compressor
    setCompressorChart(generatedChart);
    getCompressorChart().setUseCompressorChart(true);

    // Update max speed to match the chart's max speed curve with safety margin
    double chartMaxSpeed = getCompressorChart().getMaxSpeedCurve();
    if (!Double.isNaN(chartMaxSpeed) && chartMaxSpeed > 0) {
      // Set max speed to chart max - this represents the design limit
      setMaximumSpeed(chartMaxSpeed);
    }

    // Update min speed to match the chart's min speed curve
    double chartMinSpeed = getCompressorChart().getMinSpeedCurve();
    if (!Double.isNaN(chartMinSpeed) && chartMinSpeed > 0 && chartMinSpeed < Double.MAX_VALUE) {
      setMinimumSpeed(chartMinSpeed);
    }
  }

  /**
   * Set design power and design flow with a margin above the operating point.
   *
   * @param safetyFactor margin above the operating point
   */
  private void setDesignCapacity(double safetyFactor) {
    // Apply safety factor to power design value
    // This ensures the compressor is sized with margin above current operating
    // power
    double currentPowerKW = getPower("kW");
    double designPowerKW;
    if (!Double.isNaN(currentPowerKW) && currentPowerKW > 0) {
      designPowerKW = currentPowerKW * safetyFactor;
    } else {
      // For zero-flow or zero-power compressors, estimate design power from stream
      // properties
      // Estimate based on typical specific power consumption (200-300 kJ/m3)
      double inletFlowM3h = inStream.getFlowRate("m3/hr");
      if (!Double.isNaN(inletFlowM3h) && inletFlowM3h > 0) {
        // Estimate 250 kJ/m3 specific power, convert to kW
        designPowerKW = (inletFlowM3h / 3600.0) * 250.0 * safetyFactor;
      } else {
        // Use minimum default design power
        designPowerKW = MIN_DEFAULT_DESIGN_POWER_KW;
      }
    }
    getMechanicalDesign().setMaxDesignPower(designPowerKW);
    logger.debug("Set maxDesignPower to {} kW (current {} kW * safety factor {})", designPowerKW, currentPowerKW,
        safetyFactor);

    // Set design volume flow with safety factor for capacity tracking
    double currentFlowM3h = inStream.getFlowRate("m3/hr");
    double designFlowM3h;
    if (!Double.isNaN(currentFlowM3h) && currentFlowM3h > 0) {
      designFlowM3h = currentFlowM3h * safetyFactor;
    } else {
      // For zero-flow compressors, use minimum default design flow
      designFlowM3h = MIN_DEFAULT_DESIGN_FLOW_M3H;
    }
    getMechanicalDesign().setMaxDesignVolumeFlow(designFlowM3h);
    getMechanicalDesign().setMaxDesignGassVolumeFlow(designFlowM3h);
    logger.debug("Set maxDesignVolumeFlow to {} m3/hr (current {} m3/hr * safety factor {})", designFlowM3h,
        currentFlowM3h, safetyFactor);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize() {
    autoSize(1.2);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(String company, String trDocument) {
    // Initialize mechanical design with company standards
    initMechanicalDesign();
    getMechanicalDesign().setCompanySpecificDesignStandards(company);
    getMechanicalDesign().readDesignSpecifications();

    // Run design calculations
    getMechanicalDesign().calcDesign();

    // Select template based on typical application
    // Could be enhanced to read from TR document
    selectTemplateForApplication();

    // Generate and apply curves
    autoSize(1.2);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return autoSized;
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Compressor Auto-Sizing Report ===\n");
    sb.append("Equipment: ").append(getName()).append("\n");
    sb.append("Auto-sized: ").append(autoSized).append("\n");
    sb.append("Curve Template: ").append(curveTemplate).append("\n");
    sb.append("Number of Speed Curves: ").append(numberOfSpeedCurves).append("\n");
    sb.append("Solve Speed Mode: ").append(isSolveSpeed()).append("\n");
    sb.append("\n--- Operating Point ---\n");
    sb.append("Speed: ").append(String.format("%.0f RPM", getSpeed())).append("\n");
    sb.append("Polytropic Efficiency: ").append(String.format("%.1f%%", getPolytropicEfficiency() * 100)).append("\n");
    sb.append("Polytropic Head: ").append(String.format("%.2f kJ/kg", getPolytropicFluidHead())).append("\n");
    sb.append("Power: ").append(String.format("%.2f kW", getPower("kW"))).append("\n");

    if (inStream != null) {
      sb.append("\n--- Design Basis ---\n");
      sb.append("Inlet Flow: ").append(String.format("%.1f m3/hr", inStream.getFlowRate("m3/hr"))).append("\n");
      sb.append("Inlet Pressure: ").append(String.format("%.2f bara", inStream.getPressure("bara"))).append("\n");
      sb.append("Outlet Pressure: ").append(String.format("%.2f bara", getOutletPressure())).append("\n");
      sb.append("Compression Ratio: ").append(String.format("%.2f", getActualCompressionRatio())).append("\n");
    }

    if (getCompressorChart() != null && getCompressorChart().isUseCompressorChart()) {
      sb.append("\n--- Compressor Map ---\n");
      sb.append("Using Compressor Chart: Yes\n");
      double[] speeds = getCompressorChart().getSpeeds();
      if (speeds != null && speeds.length > 0) {
        sb.append("Speed Range: ").append(String.format("%.0f - %.0f RPM", speeds[0], speeds[speeds.length - 1]))
            .append("\n");
      }
    }

    if (getMechanicalDesign() != null) {
      sb.append("\n--- Mechanical Design ---\n");
      CompressorMechanicalDesign mechDesign = getMechanicalDesign();
      sb.append("Number of Stages: ").append(mechDesign.getNumberOfStages()).append("\n");
      if (mechDesign.getPositiveDisplacementSizing() != null) {
        sb.append("Compressor Type: ").append(mechDesign.getDesignedType().getLabel()).append(", ")
            .append(mechDesign.getPositiveDisplacementSizing().getFrame()).append("\n");
      } else {
        sb.append("Impeller Diameter: ").append(String.format("%.0f mm", mechDesign.getImpellerDiameter()))
            .append("\n");
      }
      sb.append("Driver Power: ").append(String.format("%.0f kW", mechDesign.getDriverPower())).append("\n");
    }

    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReportJson() {
    Map<String, Object> report = new LinkedHashMap<String, Object>();
    report.put("equipmentName", getName());
    report.put("autoSized", autoSized);
    report.put("curveTemplate", curveTemplate);
    report.put("numberOfSpeedCurves", numberOfSpeedCurves);
    report.put("solveSpeed", isSolveSpeed());
    report.put("speed_rpm", getSpeed());
    report.put("polytropicEfficiency", getPolytropicEfficiency());
    report.put("polytropicHead_kJkg", getPolytropicFluidHead());
    report.put("power_kW", getPower("kW"));

    if (inStream != null) {
      report.put("inletFlow_m3hr", inStream.getFlowRate("m3/hr"));
      report.put("inletPressure_bara", inStream.getPressure("bara"));
      report.put("outletPressure_bara", getOutletPressure());
      report.put("compressionRatio", getActualCompressionRatio());
    }

    if (getMechanicalDesign() != null) {
      CompressorMechanicalDesign mechDesign = getMechanicalDesign();
      Map<String, Object> mechReport = new LinkedHashMap<String, Object>();
      mechReport.put("numberOfStages", mechDesign.getNumberOfStages());
      if (mechDesign.getPositiveDisplacementSizing() != null) {
        mechReport.put("compressorType", mechDesign.getDesignedType().getLabel());
        mechReport.put("compressorTypeReason", mechDesign.getCompressorTypeReason());
        mechReport.put("positiveDisplacementSizing", mechDesign.getPositiveDisplacementSizing().toMap());
      } else {
        mechReport.put("impellerDiameter_mm", mechDesign.getImpellerDiameter());
      }
      mechReport.put("driverPower_kW", mechDesign.getDriverPower());
      report.put("mechanicalDesign", mechReport);
    }

    return new GsonBuilder().setPrettyPrinting().create().toJson(report);
  }

  /**
   * Set the compressor type for mechanical design and auto-sizing. The process calculation does not depend on it.
   *
   * @param type auto, centrifugal, screw or reciprocating; null restores the centrifugal default
   * @throws IllegalArgumentException if the type is unknown
   */
  public void setCompressorType(String type) {
    compressorType = type == null ? null
        : neqsim.process.mechanicaldesign.compressor.CompressorType.fromName(type).getLabel();
  }

  /**
   * Get the compressor type that was asked for.
   *
   * @return auto, centrifugal, screw, reciprocating, or null when none was set
   */
  public String getCompressorType() {
    return compressorType;
  }

  /**
   * Set the curve template to use for auto-sizing.
   *
   * <p>
   * Available templates:
   * </p>
   * <ul>
   * <li>"CENTRIFUGAL_STANDARD" - Standard centrifugal compressor (default)</li>
   * <li>"CENTRIFUGAL_HIGH_FLOW" - High flow, lower head compressor</li>
   * <li>"CENTRIFUGAL_HIGH_HEAD" - High head, narrower operating range</li>
   * <li>"PIPELINE" - Pipeline/export compressor</li>
   * <li>"EXPORT" - Offshore export compressor</li>
   * <li>"INJECTION" - Gas injection compressor</li>
   * <li>"GAS_LIFT" - Gas lift compressor</li>
   * <li>"REFRIGERATION" - Refrigeration compressor</li>
   * <li>"BOOSTER" - Booster compressor</li>
   * </ul>
   *
   * @param template the template name
   */
  public void setCurveTemplate(String template) {
    this.curveTemplate = template;
  }

  /**
   * Get the curve template used for auto-sizing.
   *
   * @return the template name
   */
  public String getCurveTemplate() {
    return curveTemplate;
  }

  /**
   * Set the number of speed curves to generate during auto-sizing.
   *
   * @param numberOfCurves number of curves (typically 3-9)
   */
  public void setNumberOfSpeedCurves(int numberOfCurves) {
    this.numberOfSpeedCurves = numberOfCurves;
  }

  /**
   * Get the number of speed curves generated during auto-sizing.
   *
   * @return number of speed curves
   */
  public int getNumberOfSpeedCurves() {
    return numberOfSpeedCurves;
  }

  /**
   * Select an appropriate curve template based on operating conditions. Called during autoSize(company, trDocument) to
   * pick a suitable template.
   */
  private void selectTemplateForApplication() {
    if (inStream == null) {
      return;
    }

    double compressionRatioVal = getActualCompressionRatio();
    double flowRate = inStream.getFlowRate("m3/hr");

    // Select template based on compression ratio and flow
    if (compressionRatioVal > 5.0) {
      curveTemplate = "INJECTION"; // High compression ratio
    } else if (compressionRatioVal > 3.0) {
      curveTemplate = "EXPORT"; // Medium-high compression
    } else if (flowRate > 50000) {
      curveTemplate = "PIPELINE"; // High flow
    } else if (compressionRatioVal < 2.0) {
      curveTemplate = "BOOSTER"; // Low compression
    } else {
      curveTemplate = "CENTRIFUGAL_STANDARD"; // Default
    }
  }

  /**
   * Creates a new Builder for constructing a Compressor with a fluent API.
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * Compressor comp = Compressor.builder("K-100").inletStream(feed).outletPressure(50.0, "bara")
   *     .polytropicEfficiency(0.75).speed(8000).build();
   * </pre>
   *
   * @param name the name of the compressor
   * @return a new Builder instance
   */
  public static Builder builder(String name) {
    return new Builder(name);
  }

  /**
   * Builder class for constructing Compressor instances with a fluent API.
   *
   * <p>
   * Provides a readable and maintainable way to construct complex compressor configurations. All configuration options
   * available through setters on Compressor are accessible via builder methods.
   * </p>
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class Builder {
    /** Compressor name assigned when the builder creates the instance. */
    private final String name;
    /** Inlet stream supplied to the compressor. */
    private StreamInterface inletStream = null;
    /** Requested outlet pressure, or the unset sentinel. */
    private double outletPressure = -1.0;
    /** Unit for the requested outlet pressure. */
    private String pressureUnit = "bara";
    /** Requested compression ratio, or the unset sentinel. */
    private double compressionRatio = -1.0;
    /** Isentropic efficiency as a fraction. */
    private double isentropicEfficiency = 1.0;
    /** Polytropic efficiency as a fraction. */
    private double polytropicEfficiency = 1.0;
    /** Whether to use a polytropic performance calculation. */
    private boolean usePolytropicCalc = false;
    /** Initial compressor speed in rpm. */
    private Double speed;
    /** Maximum allowed compressor speed in rpm. */
    private double maxSpeed = 30000;
    /** Minimum allowed compressor speed in rpm. */
    private double minSpeed = 0;
    /** Requested outlet temperature in kelvin, or the unset sentinel. */
    private double outTemperature = -1.0;
    /** Whether outlet temperature is the selected operating specification. */
    private boolean useOutTemperature = false;
    /** Maximum outlet pressure, or the unset sentinel. */
    private double maxOutletPressure = -1.0;
    /** Whether to use a compressor performance chart. */
    private boolean useCompressorChart = false;
    /** Selected polytropic performance method. */
    private String polytropicMethod = "schultz";
    /** Whether to use the rigorous polytropic method. */
    private boolean useRigorousPolytropicMethod = false;
    /** Whether to use GERG-2008 properties for PTC calculations. */
    private boolean useGERG2008 = false;
    /** Whether to use Leachman properties for PTC calculations. */
    private boolean useLeachman = false;
    /** Whether to use Vega properties for PTC calculations. */
    private boolean useVega = false;
    /** Number of calculation steps used by the compressor performance method. */
    private int numberOfCompressorCalcSteps = 40;
    /** Whether to interpolate compressor-map lookups. */
    private boolean interpolateMapLookup = false;

    /**
     * Creates a new Builder with the specified compressor name.
     *
     * @param name the name of the compressor
     */
    public Builder(String name) {
      this.name = name;
    }

    /**
     * Sets the inlet stream for the compressor.
     *
     * @param stream the inlet stream
     * @return this builder for chaining
     */
    public Builder inletStream(StreamInterface stream) {
      this.inletStream = stream;
      return this;
    }

    /**
     * Sets the outlet pressure in bara.
     *
     * @param pressure outlet pressure value in bara
     * @return this builder for chaining
     */
    public Builder outletPressure(double pressure) {
      this.outletPressure = pressure;
      this.pressureUnit = "bara";
      return this;
    }

    /**
     * Sets the outlet pressure with unit specification.
     *
     * @param pressure outlet pressure value
     * @param unit pressure unit (e.g., "bara", "barg", "psia")
     * @return this builder for chaining
     */
    public Builder outletPressure(double pressure, String unit) {
      this.outletPressure = pressure;
      this.pressureUnit = unit;
      return this;
    }

    /**
     * Sets the compression ratio (outlet/inlet pressure).
     *
     * @param ratio compression ratio (must be {@code >} 1.0)
     * @return this builder for chaining
     */
    public Builder compressionRatio(double ratio) {
      this.compressionRatio = ratio;
      return this;
    }

    /**
     * Sets the isentropic efficiency.
     *
     * @param efficiency efficiency value (0.0-1.0)
     * @return this builder for chaining
     */
    public Builder isentropicEfficiency(double efficiency) {
      this.isentropicEfficiency = efficiency;
      this.usePolytropicCalc = false;
      return this;
    }

    /**
     * Sets the polytropic efficiency.
     *
     * @param efficiency efficiency value (0.0-1.0)
     * @return this builder for chaining
     */
    public Builder polytropicEfficiency(double efficiency) {
      this.polytropicEfficiency = efficiency;
      this.usePolytropicCalc = true;
      return this;
    }

    /**
     * Sets the compressor speed in RPM.
     *
     * @param speed speed in RPM
     * @return this builder for chaining
     */
    public Builder speed(double speed) {
      this.speed = speed;
      return this;
    }

    /**
     * Sets the maximum allowed speed in RPM.
     *
     * @param maxSpeed maximum speed in RPM
     * @return this builder for chaining
     */
    public Builder maxSpeed(double maxSpeed) {
      this.maxSpeed = maxSpeed;
      return this;
    }

    /**
     * Sets the minimum allowed speed in RPM.
     *
     * @param minSpeed minimum speed in RPM
     * @return this builder for chaining
     */
    public Builder minSpeed(double minSpeed) {
      this.minSpeed = minSpeed;
      return this;
    }

    /**
     * Sets the target outlet temperature (used for back-calculating efficiency).
     *
     * @param temperature outlet temperature in Kelvin
     * @return this builder for chaining
     */
    public Builder outletTemperature(double temperature) {
      this.outTemperature = temperature;
      this.useOutTemperature = true;
      return this;
    }

    /**
     * Sets the outlet temperature with unit specification.
     *
     * @param temperature outlet temperature value
     * @param unit temperature unit ("K", "C", "F")
     * @return this builder for chaining
     */
    public Builder outletTemperature(double temperature, String unit) {
      if ("C".equalsIgnoreCase(unit)) {
        this.outTemperature = temperature + 273.15;
      } else if ("F".equalsIgnoreCase(unit)) {
        this.outTemperature = (temperature - 32.0) * 5.0 / 9.0 + 273.15;
      } else {
        this.outTemperature = temperature;
      }
      this.useOutTemperature = true;
      return this;
    }

    /**
     * Sets the maximum outlet pressure limit.
     *
     * @param pressure maximum outlet pressure in bara
     * @return this builder for chaining
     */
    public Builder maxOutletPressure(double pressure) {
      this.maxOutletPressure = pressure;
      return this;
    }

    /**
     * Enables use of a compressor performance chart.
     *
     * @return this builder for chaining
     */
    public Builder useCompressorChart() {
      this.useCompressorChart = true;
      return this;
    }

    /**
     * Enables interpolated map lookup for compressor chart.
     *
     * @return this builder for chaining
     */
    public Builder interpolateMapLookup() {
      this.interpolateMapLookup = true;
      return this;
    }

    /**
     * Sets the polytropic calculation method.
     *
     * @param method method name accepted by {@link Compressor#setPolytropicMethod(String)}
     * @return this builder for chaining
     */
    public Builder polytropicMethod(String method) {
      this.polytropicMethod = method;
      return this;
    }

    /**
     * Enables the rigorous polytropic calculation method with many steps.
     *
     * @return this builder for chaining
     */
    public Builder useRigorousPolytropicMethod() {
      this.useRigorousPolytropicMethod = true;
      return this;
    }

    /**
     * Sets the fixed step count for {@code detailed}. The default {@code schultz} method ignores this count.
     *
     * @param steps number of steps (default is 40)
     * @return this builder for chaining
     */
    public Builder numberOfCompressorCalcSteps(int steps) {
      this.numberOfCompressorCalcSteps = steps;
      return this;
    }

    /**
     * Enables GERG-2008 equation of state for calculations.
     *
     * @return this builder for chaining
     */
    public Builder useGERG2008() {
      this.useGERG2008 = true;
      return this;
    }

    /**
     * Enables Leachman equation of state for hydrogen calculations.
     *
     * @return this builder for chaining
     */
    public Builder useLeachman() {
      this.useLeachman = true;
      return this;
    }

    /**
     * Enables VEGA equation of state for helium calculations.
     *
     * @return this builder for chaining
     */
    public Builder useVega() {
      this.useVega = true;
      return this;
    }

    /**
     * Builds and returns the configured Compressor instance.
     *
     * @return a new Compressor instance with the specified configuration
     * @throws IllegalStateException if required parameters are missing
     */
    public Compressor build() {
      Compressor compressor;
      if (interpolateMapLookup) {
        compressor = new Compressor(name, true);
      } else {
        compressor = new Compressor(name);
      }

      if (inletStream != null) {
        compressor.setInletStream(inletStream);
      }

      if (outletPressure > 0) {
        compressor.setOutletPressure(outletPressure, pressureUnit);
      }

      if (compressionRatio > 0) {
        compressor.setCompressionRatio(compressionRatio);
      }

      compressor.setIsentropicEfficiency(isentropicEfficiency);
      compressor.setPolytropicEfficiency(polytropicEfficiency);
      compressor.setUsePolytropicCalc(usePolytropicCalc);
      if (speed != null) {
        compressor.setSpeed(speed);
      }
      compressor.setMaximumSpeed(maxSpeed);
      compressor.setMinimumSpeed(minSpeed);

      if (useOutTemperature && outTemperature > 0) {
        compressor.setOutletTemperature(outTemperature);
      }

      if (maxOutletPressure > 0) {
        compressor.setMaxOutletPressure(maxOutletPressure);
        compressor.setIsSetMaxOutletPressure(true);
      }

      if (useCompressorChart) {
        compressor.getCompressorChart().setUseCompressorChart(true);
      }

      compressor.setPolytropicMethod(polytropicMethod);
      compressor.setUseRigorousPolytropicMethod(useRigorousPolytropicMethod);
      compressor.setNumberOfCompressorCalcSteps(numberOfCompressorCalcSteps);
      compressor.setUseGERG2008(useGERG2008);
      compressor.setUseLeachman(useLeachman);
      compressor.setUseVega(useVega);

      return compressor;
    }
  }
}
