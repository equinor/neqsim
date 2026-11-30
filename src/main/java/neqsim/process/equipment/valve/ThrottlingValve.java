package neqsim.process.equipment.valve;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign;
import neqsim.process.mechanicaldesign.valve.ValveTrimSizingResult;
import neqsim.process.util.monitor.ValveResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.accelerator.CubicEosEnthalpyFlash;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.unit.PressureUnit;

/**
 * ThrottlingValve class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class ThrottlingValve extends TwoPortEquipment
    implements ValveInterface, neqsim.process.equipment.capacity.CapacityConstrainedEquipment,
    neqsim.process.design.AutoSizeable, TransientStateParticipant<ThrottlingValve.TransientState> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Persistent identity used by transient rollback and event provenance. */
  private String transientStateIdentity = UUID.randomUUID().toString();
  /** Last physical-step identity that advanced actuator dynamics. */
  private UUID lastActuatorStepId = null;
  /** Whether repeated calls with one physical-step identity advance actuator state only once. */
  private boolean physicalStepIdempotencyEnabled = false;
  /** Whether this hydraulic valve published its inlet demand as zero in the prior step. */
  private boolean transientInletZeroFlowPublished = false;
  /**
   * Largest enthalpy mismatch, expressed as a temperature, at which the fast enthalpy flash accepts the outlet state
   * [K].
   */
  private static final double FAST_ENTHALPY_FLASH_TOLERANCE_K = 1.0e-6;
  /** Whether the transient outlet temperature is found with the flat-array pressure-enthalpy flash. */
  private boolean fastEnthalpyFlashEnabled = false;
  /** The flat-array pressure-enthalpy flash of the current fluid model; null when it is not built or not supported. */
  private transient CubicEosEnthalpyFlash fastEnthalpyFlash;
  /** Fluid class and component names the fast enthalpy flash was built for. */
  private transient String fastEnthalpyFlashModelKey;
  /** Why the fast enthalpy flash was not used in the latest transient step; null when it was used. */
  private transient String fastEnthalpyFlashReason;
  /** Whether the latest transient step used the fast enthalpy flash. */
  private transient boolean fastEnthalpyFlashUsed;
  /** Outlet temperature of the latest step that used the fast enthalpy flash [K]; start value of the next. */
  private transient double fastEnthalpyFlashTemperature = Double.NaN;
  /** Work array of overall mole fractions for the fast enthalpy flash. */
  private transient double[] fastEnthalpyFlashComposition;
  /** Number of kernel flashes in the last accepted fast calculation. */
  private transient int fastEnthalpyFlashCount;
  /** Whether a restored kernel must be reconstructed from the restored fluid. */
  private transient boolean fastEnthalpyFlashRebuild;
  /** Warm-start slope retained while a restored kernel awaits reconstruction. */
  private transient double fastEnthalpyFlashRestoredSlope = Double.NaN;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ThrottlingValve.class);
  SystemInterface thermoSystem;

  private boolean valveKvSet = false;

  private boolean isoThermal = false;

  double pressure = 0.0;
  private double Kv;
  private double maxMolarFlow = 1000.0;
  private double minMolarFlow = 0.0;
  private double maxValveOpening = 100.0;
  private double minValveOpening = 0.0;
  private double percentValveOpening = 100.0;
  private double requestedValveOpening = percentValveOpening;
  private double valveTravelTimeSec = 0.0;
  private double valveOpeningTravelTimeSec = Double.NaN;
  private double valveClosingTravelTimeSec = Double.NaN;
  private double valveTimeConstantSec = 0.0;
  private ValveTravelModel travelModel = ValveTravelModel.NONE;
  /** Valve deadband in percent — signal changes smaller than this are ignored. */
  private double valveDeadband = 0.0;
  /** Valve stiction band in percent — valve sticks until force overcomes this threshold. */
  private double valveStiction = 0.0;
  /** Hysteresis band in percent — position offset between increasing/decreasing signal. */
  private double valveHysteresis = 0.0;
  /** Last direction the valve moved: +1 = opening, -1 = closing, 0 = initial. */
  private int lastMoveDirection = 0;
  /** Whether the valve is currently stuck due to stiction. */
  private boolean isStuck = true;
  /** The valve position when it last became stuck. */
  private double stuckPosition = Double.NaN;
  double molarFlow = 0.0;
  private String pressureUnit = "bara";
  private boolean acceptNegativeDP = true;
  ValveMechanicalDesign valveMechanicalDesign;
  boolean isCalcPressure = false;
  private boolean gasValve = true;
  private double Fp = 1.0;
  /**
   * Fouling fraction in the range [0, 1) representing the loss of effective flow coefficient caused by scale/solids
   * deposition on the valve trim. An effective Kv of {@code Kv * (1 - foulingFraction)} is used in all flow and
   * pressure calculations. 0.0 means a clean valve; 0.9 means 90% of the trim capacity is lost.
   */
  private double foulingFraction = 0.0;
  private double deltaPressure = 0.0;
  private boolean allowChoked = false;
  private boolean allowLaminar = true;
  private double lastInletTemperature = Double.NaN;
  private double lastInletPressure = Double.NaN;
  private double lastInletFlowRate = Double.NaN;
  private double[] lastInletComposition = null;
  private double lastOutletPressure = Double.NaN;
  private double lastKv = Double.NaN;
  private double lastPercentValveOpening = Double.NaN;
  private double lastRequestedValveOpening = Double.NaN;
  private double lastDeltaPressure = Double.NaN;
  private double lastFp = Double.NaN;
  private double lastFoulingFraction = Double.NaN;
  private double lastXt = Double.NaN;
  private String lastPressureUnit = null;
  private String lastSpecification = null;
  private boolean lastValveKvSet = false;
  private boolean lastIsoThermal = false;
  private boolean lastAcceptNegativeDP = false;
  private boolean lastIsCalcPressure = false;
  private boolean lastAllowChoked = false;
  private boolean lastAllowLaminar = false;

  /** Flag indicating if valve has been auto-sized. */
  private boolean autoSized = false;

  /** Maximum design AIV (Acoustic-Induced Vibration) power level in kW. */
  private double maxDesignAIV = 10.0;

  /**
   * * Constructor for ThrottlingValve.
   *
   * @param name name of valve
   */
  public ThrottlingValve(String name) {
    super(name);
    setCalculateSteadyState(true);
    initMechanicalDesign();
  }

  /**
   * Constructor for ThrottlingValve.
   *
   * @param name a {@link java.lang.String} object
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public ThrottlingValve(String name, StreamInterface inletStream) {
    this(name);
    setInletStream(inletStream);
    initMechanicalDesign();
  }

  /**
   * getDeltaPressure.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getDeltaPressure(String unit) {
    return inStream.getFluid().getPressure(unit) - thermoSystem.getPressure(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityDuty() {
    return getOutStream().getFlowRate("m3/hr");
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityMax() {
    return getMechanicalDesign().maxDesignVolumeFlow;
  }

  /**
   * Returns the configured outlet pressure in absolute bar, independently of the unit used to set it.
   *
   * @return configured outlet pressure in bara
   */
  @Override
  public double getOutletPressure() {
    return new PressureUnit(pressure, pressureUnit).getValue("bara");
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return thermoSystem;
  }

  /** {@inheritDoc} */
  @Override
  public double getInletPressure() {
    return getInletStream().getThermoSystem().getPressure();
  }

  /**
   * Run a choke-collapse diagnostic on this valve. Convenience wrapper around {@link ChokeCollapseAnalyzer}. The valve
   * must have been run at least once.
   *
   * @return analysis result with flow regime, collapse mode, pressure ratio margin and recommendations
   */
  public ChokeCollapseResult analyseChokeCollapse() {
    return new ChokeCollapseAnalyzer(this).analyze();
  }

  /**
   * Run an inadvertent valve operation (IVO) diagnostic on this valve. Convenience wrapper around
   * {@link InadvertentValveOperationAnalyzer}. The valve must have been run at least once. Defaults: role = BLOCK, mode
   * = SPURIOUS_CLOSE.
   *
   * @param role functional role of the valve
   * @param mode inadvertent operation mode to evaluate
   * @param designPressureBara MAWP (bara) of the segment that becomes exposed by the IVO
   * @return analysis result with severity, frequency, overpressure factor and recommendations
   */
  public InadvertentValveOperationResult analyseInadvertentOperation(InadvertentValveOperationResult.ValveRole role,
      InadvertentValveOperationResult.IvoMode mode, double designPressureBara) {
    return new InadvertentValveOperationAnalyzer(this).setRole(role).setMode(mode)
        .setDesignPressure(designPressureBara, "bara").analyze();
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
    setOutletPressure(pressure, unit);
  }

  /** {@inheritDoc} */
  @Override
  public void setOutletPressure(double pressure) {
    this.pressure = pressure;
    getOutletStream().getThermoSystem().setPressure(pressure, pressureUnit);
  }

  /**
   * setOutletPressure.
   *
   * @param pressure a double
   * @param unit a {@link java.lang.String} object
   */
  @Override
  public void setOutletPressure(double pressure, String unit) {
    pressureUnit = unit;
    this.pressure = pressure;
    getOutletStream().getThermoSystem().setPressure(pressure, pressureUnit);
  }

  /**
   * Applies a solver pressure without changing the user's configured pressure unit.
   *
   * @param pressureBara calculated outlet pressure in absolute bar
   */
  private void setCalculatedOutletPressure(double pressureBara) {
    setOutletPressure(new PressureUnit(pressureBara, "bara").getValue(pressureUnit));
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    if (thermoSystem == null || getInletStream() == null || getInletStream().getThermoSystem() == null
        || lastInletComposition == null) {
      return true;
    }
    SystemInterface inThermo = getInletStream().getThermoSystem();
    if (inThermo.getTemperature() != lastInletTemperature || inThermo.getPressure() != lastInletPressure
        || pressure != lastOutletPressure || Kv != lastKv || percentValveOpening != lastPercentValveOpening
        || requestedValveOpening != lastRequestedValveOpening || deltaPressure != lastDeltaPressure || Fp != lastFp
        || foulingFraction != lastFoulingFraction || getMechanicalDesign().getValveSizingMethod().getxT() != lastXt
        || valveKvSet != lastValveKvSet || isoThermal != lastIsoThermal || acceptNegativeDP != lastAcceptNegativeDP
        || isCalcPressure != lastIsCalcPressure
        || getMechanicalDesign().getValveSizingMethod().isAllowChoked() != lastAllowChoked
        || allowLaminar != lastAllowLaminar || !java.util.Objects.equals(pressureUnit, lastPressureUnit)
        || !java.util.Objects.equals(getSpecification(), lastSpecification)) {
      return true;
    }
    double flow = inThermo.getFlowRate("kg/hr");
    if (flow <= 0.0 || lastInletFlowRate <= 0.0 || Math.abs(flow - lastInletFlowRate) / flow >= 1e-6) {
      return true;
    }
    neqsim.thermo.phase.PhaseInterface phase = inThermo.getPhase(0);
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

  /**
   * Captures the connected inlet and valve configuration for subsequent recalculation checks. Subclasses using a
   * temporary hydraulic inlet must refresh this state after restoring their connected inlet.
   */
  protected void updateRecalculationState() {
    if (getInletStream() == null || getInletStream().getThermoSystem() == null) {
      lastInletComposition = null;
      return;
    }
    SystemInterface inThermo = getInletStream().getThermoSystem();
    lastInletTemperature = inThermo.getTemperature();
    lastInletPressure = inThermo.getPressure();
    lastInletFlowRate = inThermo.getFlowRate("kg/hr");
    lastInletComposition = inThermo.getMolarComposition();
    lastOutletPressure = pressure;
    lastKv = Kv;
    lastPercentValveOpening = percentValveOpening;
    lastRequestedValveOpening = requestedValveOpening;
    lastDeltaPressure = deltaPressure;
    lastFp = Fp;
    lastFoulingFraction = foulingFraction;
    lastXt = getMechanicalDesign().getValveSizingMethod().getxT();
    lastPressureUnit = pressureUnit;
    lastSpecification = getSpecification();
    lastValveKvSet = valveKvSet;
    lastIsoThermal = isoThermal;
    lastAcceptNegativeDP = acceptNegativeDP;
    lastIsCalcPressure = isCalcPressure;
    lastAllowChoked = getMechanicalDesign().getValveSizingMethod().isAllowChoked();
    lastAllowLaminar = allowLaminar;
  }

  private void finishRun(UUID id) {
    updateRecalculationState();
    outStream.setCalculationIdentifier(id);
    setCalculationIdentifier(id);
  }

  /**
   * calcKv.
   */
  public void calcKv() {
    Map<String, Object> design = getMechanicalDesign().calcValveSize();
    setKv((Double) design.get("Kv"));
  }

  /**
   * Calculates molar flow for a gas based on IEC 60534 standards. This method accounts for choked (critical) flow.
   *
   * @return Molar flow in mole/sec.
   */
  public double calculateMolarFlow() {
    return calculateMolarFlowForStreams(inStream, outStream);
  }

  /**
   * Evaluates the same native capacity on explicit, initialized intensive stream states.
   *
   * <p>
   * Reviewed pressure-boundary subclasses may supply a detached normalized inlet for an algebraic capacity query. This
   * helper does not flash, mutate a stream, move an actuator or stamp calculation identifiers. Ordinary valve execution
   * continues to supply its actual connected streams.
   * </p>
   *
   * @param capacityInlet initialized inlet state for the capacity evaluation
   * @param capacityOutlet downstream pressure boundary for the capacity evaluation
   * @return native capacity in mole/sec
   */
  protected final double calculateMolarFlowForStreams(StreamInterface capacityInlet, StreamInterface capacityOutlet) {
    double flow_m3_sec = getMechanicalDesign().getValveSizingMethod()
        .calculateFlowRateFromValveOpening(adjustKv(Kv, percentValveOpening), capacityInlet, capacityOutlet);

    return flow_m3_sec * capacityInlet.getFluid().getDensity("kg/m3") / capacityInlet.getFluid().getMolarMass("kg/mol");
  }

  /**
   * Calculates the outlet pressure based on the adjusted Kv value.
   *
   * @param KvAdjusted the adjusted flow coefficient (Kv)
   * @return the calculated outlet pressure in bara, independently of the configured pressure unit
   */
  public double calculateOutletPressure(double KvAdjusted) {
    return getMechanicalDesign().getValveSizingMethod().findOutletPressureForFixedKv(KvAdjusted, inStream) / 1.0e5;
  }

  /**
   * Adjusts the flow coefficient (Kv) based on the percentage valve opening.
   *
   * @param Kv Flow coefficient SI (for 100% opening)
   * @param percentValveOpening Percentage valve opening (0 to 100).
   * @return Adjusted flow coefficient (Kv)
   */
  private double adjustKv(double Kv, double percentValveOpening) {
    double characterizedKv = getMechanicalDesign().getValveCharacterizationMethod().getActualKv(Kv,
        percentValveOpening);
    return characterizedKv * (1.0 - foulingFraction);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    StreamInterface inlet = getInletStream();
    if (inlet.getThermoSystem() == null) {
      logger.error("Inlet stream thermo system is null");
      return;
    }
    double inletMolarFlow = inlet.getThermoSystem().getFlowRate("mole/sec");
    if (inlet.getCalculationIdentifier() == null && !isNegligibleFlow(inletMolarFlow)) {
      // A flow-rate setter initializes EOS properties but does not establish the equilibrium inlet phase.
      inlet.run(id);
      inletMolarFlow = inlet.getThermoSystem().getFlowRate("mole/sec");
    }
    thermoSystem = inlet.getThermoSystem().clone();
    if (isBelowLowFlowThreshold()) {
      isActive(false);
      applyZeroFlowState(id);
      return;
    }
    if (isNegligibleFlow(inletMolarFlow)) {
      applyZeroFlowState(id);
      return;
    }
    isActive(true);

    thermoSystem.init(2);

    if (thermoSystem.hasPhaseType(PhaseType.GAS) && thermoSystem.getVolumeFraction(0) > 0.5) {
      setGasValve(true);
    } else {
      setGasValve(false);
    }

    if (!valveKvSet) {
      thermoSystem.initPhysicalProperties("density");
      calcKv();
      valveKvSet = true;
    }
    // inStream.getThermoSystem().initProperties();
    double enthalpy = thermoSystem.getEnthalpy();

    double outPres = getOutletStream().getThermoSystem().getPressure();
    double molarFlowStart = getInletStream().getThermoSystem().getFlowRate("mole/sec");
    // first estimate of flow from current outlet pressure
    // Calculate molar flow rate for gas directly here (without calling
    // calculateMolarFlowRateGas)
    double inletPressure = inStream.getThermoSystem().getPressure("bara");
    double outletPressure = outStream.getThermoSystem().getPressure("bara");

    double deltaP = Math.max(inletPressure - outletPressure, 0.0);
    if (deltaP > 0.0 && !isCalcPressure) {
      molarFlow = calculateMolarFlow();
    } else {
      molarFlow = 0.0;
    }

    // update outlet pressure if required
    if (valveKvSet && isCalcPressure) {
      outPres = calculateOutletPressure(adjustKv(Kv, percentValveOpening));
      setCalculatedOutletPressure(outPres);
    }
    if (deltaPressure != 0) {
      thermoSystem.setPressure(thermoSystem.getPressure(pressureUnit) - deltaPressure, pressureUnit);
      setCalculatedOutletPressure(thermoSystem.getPressure("bara"));
    }

    if ((inStream.getPressure(pressureUnit) - pressure) < 0) {
      if (isAcceptNegativeDP()) {
        thermoSystem.setPressure(pressure, pressureUnit);
      } else {
        thermoSystem.setPressure(inStream.getPressure(pressureUnit), pressureUnit);
      }
    } else {
      thermoSystem.setPressure(pressure, pressureUnit);
    }

    if (getSpecification().equals("out stream")) {
      thermoSystem.setPressure(outStream.getPressure("bara"), "bara");
    }

    // An unset pressure retains the outlet stream's existing absolute pressure.
    if (getOutletPressure() == 0.0) {
      thermoSystem.setPressure(outPres, "bara");
    }

    ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);
    if (isIsoThermal() || Math.abs(thermoSystem.getPressure("bara") - inletPressure) < 1e-6
        || thermoSystem.getTotalNumberOfMoles() < 1e-12 || thermoSystem.getPressure("bara") == 0) {
      thermoOps.TPflash();
    } else {
      runPHflashWithNaNRetry(thermoOps, enthalpy);
    }
    outStream.setThermoSystem(thermoSystem);

    finishRun(id);
  }

  /**
   * Run an isenthalpic (PH) flash and recover gracefully when the default first-order solver raises an IsNaN-derived
   * RuntimeException. The default {@code PHflash} (type 0) damped Newton iteration on 1/T is fragile for low-flow,
   * single-phase gas at high reduced pressure: an intermediate temperature can drive the cubic EOS into a region with
   * no positive compressibility-factor root, producing {@code PhasePrEos:molarVolumeAnalytical} NaN. The second-order
   * solver (type 1, {@code SysNewtonRhapsonPHflash}) re-initialises from a fresh TP flash and converges robustly on the
   * same well-posed problem, so it is used as the primary recovery. A multi-phase-check-disabled retry is kept as a
   * final fallback.
   *
   * @param thermoOps thermodynamic operations bound to the valve thermo system
   * @param enthalpy target total enthalpy in J
   */
  private void runPHflashWithNaNRetry(ThermodynamicOperations thermoOps, double enthalpy) {
    double preFlashTemperature = thermoSystem.getTemperature();
    try {
      thermoOps.PHflash(enthalpy, 0);
    } catch (RuntimeException ex) {
      Throwable cause = ex.getCause();
      boolean isNaN = (ex.getMessage() != null && ex.getMessage().contains("NaN"))
          || (cause != null && cause.getMessage() != null && cause.getMessage().contains("NaN"));
      if (!isNaN) {
        throw ex;
      }
      logger.debug("PHflash (type 0) produced NaN; retrying with second-order solver (type 1)");
      try {
        thermoSystem.setTemperature(preFlashTemperature);
        thermoOps.PHflash(enthalpy, 1);
      } catch (RuntimeException ex2) {
        logger.debug("Second-order PHflash also failed; retrying with multi-phase check disabled");
        boolean savedMpc = thermoSystem.doMultiPhaseCheck();
        thermoSystem.setMultiPhaseCheck(false);
        try {
          thermoSystem.setTemperature(preFlashTemperature);
          thermoSystem.init(0);
          thermoOps.PHflash(enthalpy, 1);
        } finally {
          thermoSystem.setMultiPhaseCheck(savedMpc);
        }
      }
    }
  }

  /**
   * Find the transient outlet state with the flat-array pressure-enthalpy flash.
   *
   * <p>
   * The kernel flash finds the outlet temperature. The valve fluid is then flashed at that temperature with the
   * ordinary NeqSim flash and its enthalpy is compared with the specification, with one corrected flash when the
   * mismatch exceeds the tolerance. When the fluid is not supported, the kernel does not converge or the enthalpy still
   * differs, the temperature is restored and false is returned so that the ordinary pressure-enthalpy flash runs.
   * </p>
   *
   * @param thermoOps thermodynamic operations bound to the valve thermo system
   * @param enthalpy target total enthalpy in J
   * @param isothermal whether the valve uses an isothermal flash
   * @return true when {@link #thermoSystem} holds the outlet state
   */
  private synchronized boolean runFastEnthalpyFlash(ThermodynamicOperations thermoOps, double enthalpy,
      boolean isothermal) {
    fastEnthalpyFlashUsed = false;
    if (isothermal || !fastEnthalpyFlashEnabled) {
      return false;
    }
    double startTemperature = thermoSystem.getTemperature();
    try {
      if (thermoSystem.getNumberOfComponents() < 2) {
        fastEnthalpyFlashReason = "a single-component fluid uses the ordinary flash";
        return false;
      }
      if (!prepareFastEnthalpyFlash()) {
        return false;
      }
      double moles = thermoSystem.getTotalNumberOfMoles();
      double mass = moles * thermoSystem.getMolarMass();
      if (!(mass > 0.0)) {
        fastEnthalpyFlashReason = "the fluid has no mass";
        return false;
      }
      int components = fastEnthalpyFlash.getNumberOfComponents();
      if (fastEnthalpyFlashComposition == null || fastEnthalpyFlashComposition.length != components) {
        fastEnthalpyFlashComposition = new double[components];
      }
      for (int i = 0; i < components; i++) {
        fastEnthalpyFlashComposition[i] = thermoSystem.getPhase(0).getComponent(i).getNumberOfmoles() / moles;
      }
      double guess = Double.isNaN(fastEnthalpyFlashTemperature) ? startTemperature : fastEnthalpyFlashTemperature;
      if (!fastEnthalpyFlash.solve(thermoSystem.getPressure("bara"), enthalpy / mass, guess,
          fastEnthalpyFlashComposition)) {
        fastEnthalpyFlashReason = fastEnthalpyFlash.getFailureReason();
        fastEnthalpyFlashTemperature = Double.NaN;
        thermoSystem.setTemperature(startTemperature);
        return false;
      }
      double capacity = mass * fastEnthalpyFlash.getEnthalpySlope();
      double temperature = fastEnthalpyFlash.getTemperature();
      double mismatch = Double.NaN;
      for (int attempt = 0; attempt < 2; attempt++) {
        thermoSystem.setTemperature(temperature);
        thermoOps.TPflash();
        thermoSystem.init(2);
        mismatch = (enthalpy - thermoSystem.getEnthalpy()) / capacity;
        if (Math.abs(mismatch) <= FAST_ENTHALPY_FLASH_TOLERANCE_K) {
          fastEnthalpyFlashTemperature = temperature;
          fastEnthalpyFlashReason = null;
          fastEnthalpyFlashUsed = true;
          fastEnthalpyFlashCount = fastEnthalpyFlash.getNumberOfFlashes();
          return true;
        }
        if (Double.isNaN(mismatch) || Math.abs(mismatch) > 0.01) {
          break;
        }
        temperature += mismatch;
      }
      fastEnthalpyFlashReason = "the enthalpy of the ordinary flash at the kernel temperature differs by " + mismatch
          + " K";
    } catch (RuntimeException ex) {
      fastEnthalpyFlashReason = ex.toString();
    }
    fastEnthalpyFlashTemperature = Double.NaN;
    thermoSystem.setTemperature(startTemperature);
    return false;
  }

  /**
   * Build, or reuse, the flat-array pressure-enthalpy flash of the fluid model of the valve. Called with the valve
   * monitor held by {@link #runFastEnthalpyFlash}.
   *
   * @return true when the fast enthalpy flash can be used for the current fluid
   */
  private boolean prepareFastEnthalpyFlash() {
    StringBuilder key = new StringBuilder(thermoSystem.getClass().getName());
    for (int i = 0; i < thermoSystem.getNumberOfComponents(); i++) {
      key.append('|').append(thermoSystem.getPhase(0).getComponent(i).getComponentName());
    }
    String modelKey = key.toString();
    boolean sameModel = modelKey.equals(fastEnthalpyFlashModelKey);
    if (!sameModel || fastEnthalpyFlashRebuild) {
      fastEnthalpyFlashModelKey = modelKey;
      fastEnthalpyFlash = null;
      if (!sameModel) {
        fastEnthalpyFlashTemperature = Double.NaN;
        fastEnthalpyFlashRestoredSlope = Double.NaN;
      }
      fastEnthalpyFlashRebuild = false;
      String reason = CubicEosEnthalpyFlash.unsupportedReason(thermoSystem);
      if (reason == null) {
        try {
          fastEnthalpyFlash = new CubicEosEnthalpyFlash(thermoSystem);
          fastEnthalpyFlash.restoreWarmStartSlope(fastEnthalpyFlashRestoredSlope);
        } catch (RuntimeException ex) {
          reason = ex.toString();
        }
      }
      fastEnthalpyFlashRestoredSlope = Double.NaN;
      fastEnthalpyFlashReason = reason;
      if (reason != null) {
        logger.info("{}: fast enthalpy flash not used, ordinary PH flash instead: {}", getName(), reason);
      }
    }
    return fastEnthalpyFlash != null;
  }

  /**
   * Find the outlet temperature of {@link #runTransient(double, UUID)} with a pressure-enthalpy flash on flat arrays
   * instead of the ordinary pressure-enthalpy flash.
   *
   * <p>
   * The outlet fluid is still produced by the ordinary temperature-pressure flash, at the temperature the kernel found,
   * and is accepted only when its enthalpy matches the inlet enthalpy within 1e-6 K. It applies to SRK and PR fluids
   * with the classic mixing rule that contain only hydrocarbons and inert gases. For other fluids, and when the kernel
   * does not converge, the ordinary pressure-enthalpy flash runs. Steady-state {@code run()} and isothermal valves are
   * not affected. Use {@link #getFastEnthalpyFlashStatus()} to see which path the latest step took. The kernel copies
   * the fluid model the first time it is used; switch the option off and on after changing interaction parameters of
   * the fluid during a simulation.
   * </p>
   *
   * @param enabled true to use the fast enthalpy flash where it applies
   */
  public synchronized void setFastEnthalpyFlashEnabled(boolean enabled) {
    this.fastEnthalpyFlashEnabled = enabled;
    this.fastEnthalpyFlash = null;
    this.fastEnthalpyFlashModelKey = null;
    this.fastEnthalpyFlashReason = null;
    this.fastEnthalpyFlashUsed = false;
    this.fastEnthalpyFlashTemperature = Double.NaN;
    this.fastEnthalpyFlashCount = 0;
    this.fastEnthalpyFlashRebuild = false;
    this.fastEnthalpyFlashRestoredSlope = Double.NaN;
  }

  /**
   * Tell whether the fast enthalpy flash was requested.
   *
   * @return true when {@link #setFastEnthalpyFlashEnabled(boolean)} was switched on
   */
  public synchronized boolean isFastEnthalpyFlashEnabled() {
    return fastEnthalpyFlashEnabled;
  }

  /**
   * Describe how the outlet state of the latest transient step was calculated.
   *
   * @return a text that starts with "fast enthalpy flash" when the kernel was used, with "disabled" when the option is
   * off, and otherwise gives the reason the ordinary flash ran
   */
  public synchronized String getFastEnthalpyFlashStatus() {
    if (!fastEnthalpyFlashEnabled) {
      return "disabled";
    }
    if (fastEnthalpyFlashUsed) {
      return "fast enthalpy flash in " + fastEnthalpyFlashCount + " kernel flashes";
    }
    return "ordinary PH flash: "
        + (fastEnthalpyFlashReason == null ? "no transient step with an enthalpy flash has run yet"
            : fastEnthalpyFlashReason);
  }

  /**
   * Restore persistent valve settings and discard transient enthalpy flash cache state.
   *
   * @param input serialized valve input
   * @throws IOException if the valve cannot be read
   * @throws ClassNotFoundException if a serialized class cannot be resolved
   */
  private void readObject(ObjectInputStream input) throws IOException, ClassNotFoundException {
    input.defaultReadObject();
    fastEnthalpyFlashReason = null;
    fastEnthalpyFlashTemperature = Double.NaN;
    fastEnthalpyFlashRestoredSlope = Double.NaN;
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    thermoSystem.display(getName());
  }

  /** {@inheritDoc} */
  @Override
  public String[][] getResultTable() {
    return thermoSystem.getResultTable();
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (getCalculateSteadyState()) {
      run(id);
      increaseTime(dt);
      return;
    }

    runController(dt, id);

    double inletMolarFlow = inStream.getThermoSystem().getFlowRate("mole/sec");
    boolean pressureBoundaryZero = isZeroFlowPressureBoundaryEnabled() && Double.isFinite(inletMolarFlow)
        && inletMolarFlow >= 0.0 && isNegligibleFlow(inletMolarFlow);
    boolean recoveringOwnZero = !isCalcPressure
        && ((transientInletZeroFlowPublished && inletMolarFlow == 0.0) || pressureBoundaryZero)
        && hasUsableInletComposition();
    if (isBelowLowFlowThreshold()) {
      thermoSystem = inStream.getThermoSystem().clone();
      isActive(false);
      applyZeroTransientFlowState(id);
      return;
    }
    if (isNegligibleFlow(inletMolarFlow) && !recoveringOwnZero) {
      thermoSystem = inStream.getThermoSystem().clone();
      transientInletZeroFlowPublished = false;
      applyZeroFlowState(id);
      return;
    }
    isActive(true);

    boolean positiveFlowPublished = false;
    try {
      if (recoveringOwnZero) {
        // Positive normalization is intensive-property workspace only. It is replaced
        // by actual hydraulic flow below, or restored to exact zero in finally.
        inStream.getThermoSystem().setTotalNumberOfMoles(1.0);
      }
      SystemInterface inletFluid = inStream.getThermoSystem();
      inletFluid.initProperties();
      double enthalpy = inletFluid.getEnthalpy();
      thermoSystem = inletFluid.clone();

      double outPres = getOutletStream().getPressure("bara");
      pressure = getOutletStream().getPressure(pressureUnit);
      double deltaP = Math.max(inStream.getPressure() - outPres, 0.0);

      if ((thermoSystem.getPressure("bara") - outPres) < 0) {
        if (isAcceptNegativeDP()) {
          thermoSystem.setPressure(outPres, "bara");
        }
      } else {
        thermoSystem.setPressure(outPres, "bara");
      }

      if (getSpecification().equals("out stream")) {
        thermoSystem.setPressure(outStream.getPressure("bara"), "bara");
      }
      double adjustKv = adjustKv(Kv, percentValveOpening);
      if (deltaP > 0.0 && !isCalcPressure) {
        molarFlow = ensureValidMolarFlow(calculateMolarFlow());

        if (molarFlow > 0.0) {
          inStream.getThermoSystem().setTotalNumberOfMoles(molarFlow);
          inStream.getThermoSystem().initThermoProperties();
        }
      }
      // update outlet pressure if required
      if (valveKvSet && isCalcPressure) {
        outPres = calculateOutletPressure(adjustKv);
        thermoSystem.setPressure(outPres, "bara");
        setCalculatedOutletPressure(outPres);
        deltaP = Math.max(inStream.getPressure("bara") - outPres, 0.0);
      }

      ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);
      boolean isothermal = isIsoThermal();
      boolean usedFastFlash = runFastEnthalpyFlash(thermoOps, enthalpy, isothermal);
      if (isothermal) {
        thermoOps.TPflash();
      } else if (!usedFastFlash) {
        runPHflashWithNaNRetry(thermoOps, enthalpy);
      }
      thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      outStream.setThermoSystem(thermoSystem);

      if (deltaP > 0.0) {
        molarFlow = ensureValidMolarFlow(calculateMolarFlow());
        if (molarFlow <= 0.0) {
          applyZeroTransientFlowState(id);
          return;
        }
      } else {
        applyZeroTransientFlowState(id);
        return;
      }

      try {
        inStream.getThermoSystem().setTotalNumberOfMoles(molarFlow);
        inStream.getThermoSystem().initThermoProperties();
      } catch (Exception ex) {
        logger.error(ex.getMessage());
      }
      try {
        outStream.getThermoSystem().setTotalNumberOfMoles(molarFlow);
        outStream.getThermoSystem().initProperties();
      } catch (Exception ex) {
        logger.error(ex.getMessage());
      }
      transientInletZeroFlowPublished = false;
      finishRun(id);
      positiveFlowPublished = true;
    } finally {
      if (recoveringOwnZero && (!positiveFlowPublished || transientInletZeroFlowPublished)) {
        inStream.getThermoSystem().setTotalNumberOfMoles(0.0);
        if (outStream != null && outStream.getThermoSystem() != null) {
          outStream.getThermoSystem().setTotalNumberOfMoles(0.0);
        }
      }
    }
  }

  /**
   * Allows a reviewed pressure-boundary subclass to calculate native Cv flow from zero specified throughput.
   *
   * <p>
   * The default is false: an ordinary initially dry valve remains dry. An opt-in model treats finite nonnegative
   * negligible throughput with usable composition as an intensive-property workspace only; actual computed flow
   * replaces it, or both ports return to exact zero on closure, absent forward pressure difference or failure. This
   * does not supply an inventory.
   * </p>
   *
   * @return true only for an explicitly pressure-driven boundary model
   */
  protected boolean isZeroFlowPressureBoundaryEnabled() {
    return false;
  }

  /**
   * Reports whether a previously blocked inlet retains a finite composition seed.
   *
   * @return true when all stored fractions are finite and their sum is positive
   */
  private boolean hasUsableInletComposition() {
    if (inStream.getFluid().getNumberOfComponents() == 0) {
      return false;
    }
    double sum = 0.0;
    for (double fraction : inStream.getFluid().getMolarComposition()) {
      if (!Double.isFinite(fraction) || fraction < 0.0) {
        return false;
      }
      sum += fraction;
    }
    return Double.isFinite(sum) && sum > 0.0;
  }

  /**
   * Publishes no hydraulic withdrawal at both ports without changing steady-state semantics.
   *
   * @param id current physical-step identifier
   */
  private void applyZeroTransientFlowState(UUID id) {
    if (!isCalcPressure) {
      double previousFlow = inStream.getThermoSystem().getTotalNumberOfMoles();
      transientInletZeroFlowPublished = transientInletZeroFlowPublished
          || (Double.isFinite(previousFlow) && previousFlow > minimumMolarFlow);
      inStream.getThermoSystem().setTotalNumberOfMoles(0.0);
    }
    applyZeroFlowState(id);
  }

  private static final double minimumMolarFlow = 1e-12;

  private double ensureValidMolarFlow(double flow) {
    if (Double.isFinite(flow)) {
      if (flow > minimumMolarFlow) {
        return flow;
      }
    }
    return 0.0;
  }

  private boolean isNegligibleFlow(double flow) {
    return !Double.isFinite(flow) || Math.abs(flow) <= minimumMolarFlow;
  }

  /**
   * Checks whether the inlet mass flow is below the configured low-flow bypass threshold.
   *
   * <p>
   * A valve does not "skip its run" the way most equipment does, because downstream units (typically a mixer or a
   * separator) still need a correctly specified outlet pressure even at zero flow. The valve therefore routes to
   * {@link #applyZeroFlowState(UUID)}, which publishes the outlet pressure with zero moles instead of returning without
   * touching the outlet stream.
   * </p>
   *
   * <p>
   * The check is opt-in: it only fires when a threshold above
   * {@link neqsim.process.equipment.ProcessEquipmentBaseClass#DEFAULT_MINIMUM_FLOW} has been configured. Deactivating
   * on the default sentinel would permanently skip a valve that is merely momentarily dry inside a recycle loop (e.g. a
   * JT valve on a separator liquid outlet before liquid has formed), because {@code ProcessSystem} skips inactive units
   * for the remainder of the solve pass.
   * </p>
   *
   * @return true when an explicit threshold is configured and the inlet mass flow is below it
   */
  private boolean isBelowLowFlowThreshold() {
    double threshold = getMinimumFlow();
    if (!(threshold > neqsim.process.equipment.ProcessEquipmentBaseClass.DEFAULT_MINIMUM_FLOW)) {
      return false;
    }
    try {
      return getInletStream().getFlowRate("kg/hr") < threshold;
    } catch (RuntimeException ex) {
      logger.debug("Could not read inlet flow for low-flow check on '{}'", getName());
      return false;
    }
  }

  /**
   * Publishes a zero-flow outlet state that still carries the valve outlet pressure.
   *
   * <p>
   * This is what makes a bypassed valve safe for downstream units: the outlet stream keeps the inlet composition and is
   * set to the valve outlet pressure with zero moles, so a downstream mixer, separator or pipeline sees a consistent
   * pressure boundary rather than a stale or unset one.
   * </p>
   *
   * <p>
   * Note that this method deliberately does NOT deactivate the valve. A momentarily dry valve inside a recycle loop
   * must keep being re-run so it can recover when flow returns; only the explicit low-flow threshold path marks the
   * valve inactive.
   * </p>
   *
   * @param id current calculation identifier
   */
  private void applyZeroFlowState(UUID id) {
    molarFlow = 0.0;
    double targetPressure = pressure;
    if (!(targetPressure > 0.0)) {
      try {
        targetPressure = getOutletStream().getThermoSystem().getPressure(pressureUnit);
      } catch (Exception ex) {
        targetPressure = getInletStream().getThermoSystem().getPressure(pressureUnit);
      }
    }

    try {
      // Preserve inlet composition by keeping component mole fractions
      // before setting total moles to zero
      thermoSystem.setTotalNumberOfMoles(0.0);
      thermoSystem.init(0);
    } catch (Exception ex) {
      logger.debug("Unable to initialize zero-flow state: {}", ex.getMessage());
    }

    thermoSystem.setPressure(targetPressure, pressureUnit);
    outStream.setThermoSystem(thermoSystem);
    finishRun(id);
  }

  /**
   * runController.
   *
   * @param dt a double
   * @param id Calculation identifier
   */
  public void runController(double dt, UUID id) {
    if (physicalStepIdempotencyEnabled && dt == 0.0) {
      setCalculationIdentifier(id);
      return;
    }
    if (physicalStepIdempotencyEnabled && id != null && id.equals(lastActuatorStepId)) {
      setCalculationIdentifier(id);
      return;
    }
    double controllerRequest = requestedValveOpening;
    if (hasController && getController().isActive()) {
      getController().runTransient(this.percentValveOpening, dt, id);
      controllerRequest = getController().getResponse();
    }
    controllerRequest = clampValveOpening(controllerRequest);
    setTargetPercentValveOpening(controllerRequest);
    percentValveOpening = clampValveOpening(applyTravelDynamics(percentValveOpening, requestedValveOpening, dt));
    if (physicalStepIdempotencyEnabled && dt > 0.0) {
      lastActuatorStepId = id;
    }
    setCalculationIdentifier(id);
  }

  /**
   * Enables one actuator advance per non-null physical-step UUID.
   *
   * <p>
   * The policy is disabled by default so legacy loops that reuse one calculation identifier across multiple physical
   * timesteps retain their historical behavior. Transactional adaptive studies should enable it and supply a distinct
   * UUID for every physical interval. Zero-duration algebraic evaluations do not consume actuator advancement for a
   * later positive interval with that identifier.
   * </p>
   *
   * @param enabled true to make actuator advancement idempotent for one physical-step UUID
   */
  public void setPhysicalStepIdempotencyEnabled(boolean enabled) {
    physicalStepIdempotencyEnabled = enabled;
    if (!enabled) {
      lastActuatorStepId = null;
    }
  }

  /**
   * Reports whether physical-step UUID idempotency is enabled.
   *
   * @return true when one UUID can advance actuator state only once
   */
  public boolean isPhysicalStepIdempotencyEnabled() {
    return physicalStepIdempotencyEnabled;
  }

  /**
   * Audits valve-owned state without rejecting controllers that the process transaction captures independently.
   *
   * @return {@code null} when this valve can be captured, otherwise a deterministic blocker
   */
  protected final String getValveTransientStateCoverageIssue() {
    String baseIssue = getBaseTransientStateCoverageIssue(true);
    if (baseIssue != null) {
      return baseIssue;
    }
    if (inStream == null || outStream == null || thermoSystem == null) {
      return "valve inlet, outlet, and thermodynamic state must be initialized";
    }
    if (outStream.getClass() != Stream.class) {
      return "valve outlet must be a concrete local Stream instance";
    }
    String outletIssue = ((Stream) outStream).getTransientStateCoverageIssue();
    if (outletIssue != null) {
      return "valve outlet: " + outletIssue;
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null || transientStateIdentity.trim().isEmpty()) {
      transientStateIdentity = UUID.randomUUID().toString();
    }
    return "equipment:valve:" + transientStateIdentity;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != ThrottlingValve.class && getClass() != ControlValve.class) {
      return "valve subclass " + getClass().getName() + " must extend the snapshot for subclass-owned mutable state";
    }
    return getValveTransientStateCoverageIssue();
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String coverageIssue = getTransientStateCoverageIssue();
    if (coverageIssue != null) {
      throw new IllegalStateException("Cannot capture valve '" + getName() + "': " + coverageIssue);
    }
    return new TransientState(this);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(TransientState snapshot) {
    restoreTransientStepState(snapshot);
  }

  /**
   * Restores valve-owned state without replacing the valve or either connected stream.
   *
   * @param snapshot checkpoint captured from this valve
   */
  protected void restoreTransientStepState(TransientState snapshot) {
    Objects.requireNonNull(snapshot, "valve transient snapshot cannot be null");
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException("Transient snapshot belongs to another valve");
    }
    restoreBaseTransientState(snapshot.baseState);
    ((Stream) outStream).restoreTransientState(snapshot.outletState);
    thermoSystem = snapshot.thermoSystemIsOutletSystem ? outStream.getThermoSystem()
        : cloneSystem(snapshot.thermoSystem);
    valveKvSet = snapshot.valveKvSet;
    isoThermal = snapshot.isoThermal;
    pressure = snapshot.pressure;
    Kv = snapshot.kv;
    maxMolarFlow = snapshot.maxMolarFlow;
    minMolarFlow = snapshot.minMolarFlow;
    maxValveOpening = snapshot.maxValveOpening;
    minValveOpening = snapshot.minValveOpening;
    percentValveOpening = snapshot.percentValveOpening;
    requestedValveOpening = snapshot.requestedValveOpening;
    valveTravelTimeSec = snapshot.valveTravelTimeSec;
    valveOpeningTravelTimeSec = snapshot.valveOpeningTravelTimeSec;
    valveClosingTravelTimeSec = snapshot.valveClosingTravelTimeSec;
    valveTimeConstantSec = snapshot.valveTimeConstantSec;
    travelModel = snapshot.travelModel;
    valveDeadband = snapshot.valveDeadband;
    valveStiction = snapshot.valveStiction;
    valveHysteresis = snapshot.valveHysteresis;
    lastMoveDirection = snapshot.lastMoveDirection;
    isStuck = snapshot.stuck;
    stuckPosition = snapshot.stuckPosition;
    molarFlow = snapshot.molarFlow;
    pressureUnit = snapshot.pressureUnit;
    acceptNegativeDP = snapshot.acceptNegativeDp;
    isCalcPressure = snapshot.calcPressure;
    gasValve = snapshot.gasValve;
    Fp = snapshot.fp;
    foulingFraction = snapshot.foulingFraction;
    deltaPressure = snapshot.deltaPressure;
    allowChoked = snapshot.allowChoked;
    getMechanicalDesign().getValveSizingMethod().setAllowChoked(snapshot.sizingAllowChoked);
    getMechanicalDesign().getValveSizingMethod().setxT(snapshot.sizingXt);
    allowLaminar = snapshot.allowLaminar;
    lastInletTemperature = snapshot.lastInletTemperature;
    lastInletPressure = snapshot.lastInletPressure;
    lastInletFlowRate = snapshot.lastInletFlowRate;
    lastInletComposition = snapshot.lastInletComposition == null ? null : snapshot.lastInletComposition.clone();
    lastOutletPressure = snapshot.lastOutletPressure;
    lastKv = snapshot.lastKv;
    lastPercentValveOpening = snapshot.lastPercentValveOpening;
    lastRequestedValveOpening = snapshot.lastRequestedValveOpening;
    lastDeltaPressure = snapshot.lastDeltaPressure;
    lastFp = snapshot.lastFp;
    lastFoulingFraction = snapshot.lastFoulingFraction;
    lastXt = snapshot.lastXt;
    lastPressureUnit = snapshot.lastPressureUnit;
    lastSpecification = snapshot.lastSpecification;
    lastValveKvSet = snapshot.lastValveKvSet;
    lastIsoThermal = snapshot.lastIsoThermal;
    lastAcceptNegativeDP = snapshot.lastAcceptNegativeDp;
    lastIsCalcPressure = snapshot.lastIsCalcPressure;
    lastAllowChoked = snapshot.lastAllowChoked;
    lastAllowLaminar = snapshot.lastAllowLaminar;
    autoSized = snapshot.autoSized;
    maxDesignAIV = snapshot.maxDesignAiv;
    lastActuatorStepId = snapshot.lastActuatorStepId;
    physicalStepIdempotencyEnabled = snapshot.physicalStepIdempotencyEnabled;
    transientInletZeroFlowPublished = snapshot.transientInletZeroFlowPublished;
    restoreFastFlashState(snapshot);
  }

  /**
   * Restores the fast-flash configuration and accepted diagnostic state, discarding trial work arrays.
   *
   * @param snapshot checkpoint captured from this valve
   */
  private synchronized void restoreFastFlashState(TransientState snapshot) {
    fastEnthalpyFlashEnabled = snapshot.fastFlashEnabled;
    fastEnthalpyFlashModelKey = snapshot.fastFlashModelKey;
    fastEnthalpyFlashReason = snapshot.fastFlashReason;
    fastEnthalpyFlashUsed = snapshot.fastFlashUsed;
    fastEnthalpyFlashTemperature = snapshot.fastFlashTemperature;
    fastEnthalpyFlashCount = snapshot.fastFlashCount;
    fastEnthalpyFlashRestoredSlope = snapshot.fastFlashSlope;
    fastEnthalpyFlashRebuild = snapshot.fastFlashHadKernel;
    fastEnthalpyFlash = null;
    fastEnthalpyFlashComposition = null;
  }

  /**
   * Clones a thermodynamic system for an identity-preserving valve checkpoint.
   *
   * @param source system to copy
   * @return independent copy, or {@code null}
   */
  private static SystemInterface cloneSystem(SystemInterface source) {
    return source == null ? null : source.clone();
  }

  /** Serializable checkpoint for valve actuator, flow, cache, and outlet state. */
  public static class TransientState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final ProcessEquipmentTransientState baseState;
    private final SystemInterface thermoSystem;
    private final boolean thermoSystemIsOutletSystem;
    private final Stream.TransientState outletState;
    private final boolean valveKvSet;
    private final boolean isoThermal;
    private final double pressure;
    private final double kv;
    private final double maxMolarFlow;
    private final double minMolarFlow;
    private final double maxValveOpening;
    private final double minValveOpening;
    private final double percentValveOpening;
    private final double requestedValveOpening;
    private final double valveTravelTimeSec;
    private final double valveOpeningTravelTimeSec;
    private final double valveClosingTravelTimeSec;
    private final double valveTimeConstantSec;
    private final ValveTravelModel travelModel;
    private final double valveDeadband;
    private final double valveStiction;
    private final double valveHysteresis;
    private final int lastMoveDirection;
    private final boolean stuck;
    private final double stuckPosition;
    private final double molarFlow;
    private final String pressureUnit;
    private final boolean acceptNegativeDp;
    private final boolean calcPressure;
    private final boolean gasValve;
    private final double fp;
    private final double foulingFraction;
    private final double deltaPressure;
    private final boolean allowChoked;
    private final boolean sizingAllowChoked;
    private final double sizingXt;
    private final boolean allowLaminar;
    private final double lastInletTemperature;
    private final double lastInletPressure;
    private final double lastInletFlowRate;
    private final double[] lastInletComposition;
    private final double lastOutletPressure;
    private final double lastKv;
    private final double lastPercentValveOpening;
    private final double lastRequestedValveOpening;
    private final double lastDeltaPressure;
    private final double lastFp;
    private final double lastFoulingFraction;
    private final double lastXt;
    private final String lastPressureUnit;
    private final String lastSpecification;
    private final boolean lastValveKvSet;
    private final boolean lastIsoThermal;
    private final boolean lastAcceptNegativeDp;
    private final boolean lastIsCalcPressure;
    private final boolean lastAllowChoked;
    private final boolean lastAllowLaminar;
    private final boolean autoSized;
    private final double maxDesignAiv;
    private final UUID lastActuatorStepId;
    private final boolean physicalStepIdempotencyEnabled;
    private final boolean transientInletZeroFlowPublished;
    private final boolean fastFlashEnabled;
    private final String fastFlashModelKey;
    private final String fastFlashReason;
    private final boolean fastFlashUsed;
    private final double fastFlashTemperature;
    private final int fastFlashCount;
    private final double fastFlashSlope;
    private final boolean fastFlashHadKernel;

    /**
     * Creates a complete checkpoint of mutable state owned by a throttling valve.
     *
     * @param source valve to capture
     */
    protected TransientState(ThrottlingValve source) {
      stateIdentity = source.getTransientStateIdentity();
      baseState = source.captureBaseTransientState();
      thermoSystemIsOutletSystem = source.outStream != null
          && source.thermoSystem == source.outStream.getThermoSystem();
      thermoSystem = thermoSystemIsOutletSystem ? null : cloneSystem(source.thermoSystem);
      outletState = ((Stream) source.outStream).captureTransientState();
      valveKvSet = source.valveKvSet;
      isoThermal = source.isoThermal;
      pressure = source.pressure;
      kv = source.Kv;
      maxMolarFlow = source.maxMolarFlow;
      minMolarFlow = source.minMolarFlow;
      maxValveOpening = source.maxValveOpening;
      minValveOpening = source.minValveOpening;
      percentValveOpening = source.percentValveOpening;
      requestedValveOpening = source.requestedValveOpening;
      valveTravelTimeSec = source.valveTravelTimeSec;
      valveOpeningTravelTimeSec = source.valveOpeningTravelTimeSec;
      valveClosingTravelTimeSec = source.valveClosingTravelTimeSec;
      valveTimeConstantSec = source.valveTimeConstantSec;
      travelModel = source.travelModel;
      valveDeadband = source.valveDeadband;
      valveStiction = source.valveStiction;
      valveHysteresis = source.valveHysteresis;
      lastMoveDirection = source.lastMoveDirection;
      stuck = source.isStuck;
      stuckPosition = source.stuckPosition;
      molarFlow = source.molarFlow;
      pressureUnit = source.pressureUnit;
      acceptNegativeDp = source.acceptNegativeDP;
      calcPressure = source.isCalcPressure;
      gasValve = source.gasValve;
      fp = source.Fp;
      foulingFraction = source.foulingFraction;
      deltaPressure = source.deltaPressure;
      allowChoked = source.allowChoked;
      sizingAllowChoked = source.getMechanicalDesign().getValveSizingMethod().isAllowChoked();
      sizingXt = source.getMechanicalDesign().getValveSizingMethod().getxT();
      allowLaminar = source.allowLaminar;
      lastInletTemperature = source.lastInletTemperature;
      lastInletPressure = source.lastInletPressure;
      lastInletFlowRate = source.lastInletFlowRate;
      lastInletComposition = source.lastInletComposition == null ? null : source.lastInletComposition.clone();
      lastOutletPressure = source.lastOutletPressure;
      lastKv = source.lastKv;
      lastPercentValveOpening = source.lastPercentValveOpening;
      lastRequestedValveOpening = source.lastRequestedValveOpening;
      lastDeltaPressure = source.lastDeltaPressure;
      lastFp = source.lastFp;
      lastFoulingFraction = source.lastFoulingFraction;
      lastXt = source.lastXt;
      lastPressureUnit = source.lastPressureUnit;
      lastSpecification = source.lastSpecification;
      lastValveKvSet = source.lastValveKvSet;
      lastIsoThermal = source.lastIsoThermal;
      lastAcceptNegativeDp = source.lastAcceptNegativeDP;
      lastIsCalcPressure = source.lastIsCalcPressure;
      lastAllowChoked = source.lastAllowChoked;
      lastAllowLaminar = source.lastAllowLaminar;
      autoSized = source.autoSized;
      maxDesignAiv = source.maxDesignAIV;
      lastActuatorStepId = source.lastActuatorStepId;
      physicalStepIdempotencyEnabled = source.physicalStepIdempotencyEnabled;
      transientInletZeroFlowPublished = source.transientInletZeroFlowPublished;
      synchronized (source) {
        fastFlashEnabled = source.fastEnthalpyFlashEnabled;
        fastFlashModelKey = source.fastEnthalpyFlashModelKey;
        fastFlashReason = source.fastEnthalpyFlashReason;
        fastFlashUsed = source.fastEnthalpyFlashUsed;
        fastFlashTemperature = source.fastEnthalpyFlashTemperature;
        fastFlashCount = source.fastEnthalpyFlashCount;
        fastFlashHadKernel = source.fastEnthalpyFlash != null || source.fastEnthalpyFlashRebuild;
        fastFlashSlope = source.fastEnthalpyFlash == null ? source.fastEnthalpyFlashRestoredSlope
            : source.fastEnthalpyFlash.getWarmStartSlope();
      }
    }
  }

  private double clampValveOpening(double value) {
    return Math.min(maxValveOpening, Math.max(minValveOpening, value));
  }

  private double applyTravelDynamics(double current, double target, double dt) {
    // Step 1: Apply deadband — ignore small signal changes
    double effectiveTarget = target;
    if (valveDeadband > 0.0 && Math.abs(target - current) < valveDeadband) {
      effectiveTarget = current;
    }

    // Step 2: Apply stiction — valve sticks until force exceeds stiction band
    if (valveStiction > 0.0) {
      if (Double.isNaN(stuckPosition)) {
        stuckPosition = current;
        isStuck = true;
      }
      if (isStuck) {
        if (Math.abs(effectiveTarget - stuckPosition) >= valveStiction) {
          isStuck = false;
          // Valve breaks free — jump to target
        } else {
          effectiveTarget = stuckPosition;
        }
      } else {
        // Valve is moving — check if it should re-stick
        if (Math.abs(effectiveTarget - current) < valveStiction * 0.1) {
          isStuck = true;
          stuckPosition = current;
          effectiveTarget = current;
        }
      }
    }

    // Step 3: Apply hysteresis — offset position based on direction
    if (valveHysteresis > 0.0 && Math.abs(effectiveTarget - current) > 1e-12) {
      int direction = effectiveTarget > current ? 1 : -1;
      if (direction != lastMoveDirection && lastMoveDirection != 0) {
        // Direction reversal — apply half hysteresis band as offset
        effectiveTarget = effectiveTarget - direction * valveHysteresis / 2.0;
      }
      lastMoveDirection = direction;
    }

    // Step 4: Apply rate limiting / lag as before
    if (travelModel == null || travelModel == ValveTravelModel.NONE) {
      return effectiveTarget;
    }

    double effectiveDt = Math.max(0.0, dt);
    switch (travelModel) {
    case LINEAR_RATE_LIMIT:
      double delta = effectiveTarget - current;
      if (Math.abs(delta) < 1e-12 || effectiveDt <= 0.0) {
        return effectiveTarget;
      }
      double travelTime = delta >= 0.0 ? getEffectiveOpeningTravelTime() : getEffectiveClosingTravelTime();
      if (travelTime <= 0.0) {
        return effectiveTarget;
      }
      double maxRate = 100.0 / travelTime;
      double maxChange = maxRate * effectiveDt;
      if (Math.abs(delta) <= maxChange) {
        return effectiveTarget;
      }
      return current + Math.copySign(maxChange, delta);
    case FIRST_ORDER_LAG:
      double tau = valveTimeConstantSec > 0.0 ? valveTimeConstantSec : valveTravelTimeSec;
      if (tau <= 0.0 || effectiveDt <= 0.0) {
        return effectiveTarget;
      }
      double alpha = 1.0 - Math.exp(-effectiveDt / tau);
      return current + alpha * (effectiveTarget - current);
    default:
      return effectiveTarget;
    }
  }

  private double getEffectiveOpeningTravelTime() {
    if (!Double.isNaN(valveOpeningTravelTimeSec)) {
      return Math.max(0.0, valveOpeningTravelTimeSec);
    }
    return Math.max(0.0, valveTravelTimeSec);
  }

  private double getEffectiveClosingTravelTime() {
    if (!Double.isNaN(valveClosingTravelTimeSec)) {
      return Math.max(0.0, valveClosingTravelTimeSec);
    }
    return Math.max(0.0, valveTravelTimeSec);
  }

  /**
   * setMinimumValveOpening.
   *
   * @param minopen a double
   */
  public void setMinimumValveOpening(double minopen) {
    minValveOpening = Math.max(0.0, Math.min(maxValveOpening, minopen));
    percentValveOpening = clampValveOpening(percentValveOpening);
    requestedValveOpening = clampValveOpening(requestedValveOpening);
  }

  /**
   * Sets the maximum valve opening in percent.
   *
   * @param maxopen a double representing the maximum permitted opening
   */
  public void setMaximumValveOpening(double maxopen) {
    maxValveOpening = Math.max(minValveOpening, Math.min(100.0, maxopen));
    percentValveOpening = clampValveOpening(percentValveOpening);
    requestedValveOpening = clampValveOpening(requestedValveOpening);
  }

  /**
   * Gets the maximum valve opening in percent.
   *
   * @return maximum valve opening percentage (0 to 100)
   */
  public double getMaximumValveOpening() {
    return maxValveOpening;
  }

  /**
   * Sets the valve deadband in percent. Signal changes smaller than this are ignored.
   *
   * @param deadband deadband in percent (0 to 100)
   */
  public void setValveDeadband(double deadband) {
    this.valveDeadband = Math.max(0.0, deadband);
  }

  /**
   * Gets the valve deadband in percent.
   *
   * @return deadband in percent
   */
  public double getValveDeadband() {
    return valveDeadband;
  }

  /**
   * Sets the valve stiction band in percent. The valve sticks until the requested change exceeds this threshold, then
   * jumps to the target position.
   *
   * @param stiction stiction band in percent (0 to 100)
   */
  public void setValveStiction(double stiction) {
    this.valveStiction = Math.max(0.0, stiction);
  }

  /**
   * Gets the valve stiction band in percent.
   *
   * @return stiction band in percent
   */
  public double getValveStiction() {
    return valveStiction;
  }

  /**
   * Sets the valve hysteresis band in percent. This models the positional offset between increasing and decreasing
   * signal directions.
   *
   * @param hysteresis hysteresis band in percent (0 to 100)
   */
  public void setValveHysteresis(double hysteresis) {
    this.valveHysteresis = Math.max(0.0, hysteresis);
  }

  /**
   * Gets the valve hysteresis band in percent.
   *
   * @return hysteresis band in percent
   */
  public double getValveHysteresis() {
    return valveHysteresis;
  }

  /**
   * Gets the minimum valve opening in percent.
   *
   * @return minimum valve opening percentage (0 to 100)
   */
  public double getMinimumValveOpening() {
    return minValveOpening;
  }

  /** {@inheritDoc} */
  @Override
  public double getKv() {
    return Kv;
  }

  /** {@inheritDoc} */
  @Override
  public double getCv() {
    return getCv("US");
  }

  /** {@inheritDoc} */
  @Override
  public double getCv(String unit) {
    if (unit.equals("US")) {
      return Kv * 1.156;
    } else if (unit.equalsIgnoreCase("SI") || unit.isEmpty()) {
      return Kv;
    } else {
      logger.warn("Invalid unit specified for getKv. Returning SI value.");
      return Kv;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setCv(double Cv) {
    setCv(Cv, "US");
  }

  /** {@inheritDoc} */
  @Override
  public void setKv(double Kv) {
    setCv(Kv, "SI");
  }

  /** {@inheritDoc} */
  @Override
  public void setCv(double cv, String unit) {
    if (unit.equals("US")) {
      this.Kv = cv / 1.156;
    } else {
      this.Kv = cv;
    }
    valveKvSet = true;
  }

  /**
   * Returns the fouling fraction representing loss of effective flow coefficient from scale/solids deposition.
   *
   * @return fouling fraction in the range [0, 1); 0.0 means a clean valve
   */
  public double getFoulingFraction() {
    return foulingFraction;
  }

  /**
   * Sets the fouling fraction representing the loss of effective flow coefficient caused by scale/solids deposition on
   * the valve trim. The effective flow coefficient used in all flow and pressure calculations becomes
   * {@code Kv * (1 - foulingFraction)}.
   *
   * @param foulingFraction fouling fraction in the range [0, 1); values are clamped to this range
   */
  public void setFoulingFraction(double foulingFraction) {
    if (foulingFraction < 0.0) {
      this.foulingFraction = 0.0;
    } else if (foulingFraction >= 1.0) {
      this.foulingFraction = 0.999999;
    } else {
      this.foulingFraction = foulingFraction;
    }
  }

  /**
   * Returns the effective (fouled) flow coefficient in SI units, i.e. {@code Kv * (1 - foulingFraction)}.
   *
   * @return effective flow coefficient Kv (SI)
   */
  public double getEffectiveKv() {
    return Kv * (1.0 - foulingFraction);
  }

  /**
   * Returns the effective (fouled) flow coefficient in US units, i.e. {@code Cv * (1 - foulingFraction)}.
   *
   * @return effective flow coefficient Cv (US)
   */
  public double getEffectiveCv() {
    return getCv("US") * (1.0 - foulingFraction);
  }

  /** {@inheritDoc} */
  @Override
  public void setTravelTime(double travelTimeSec) {
    valveTravelTimeSec = Math.max(0.0, travelTimeSec);
  }

  /** {@inheritDoc} */
  @Override
  public double getTravelTime() {
    return Math.max(0.0, valveTravelTimeSec);
  }

  /** {@inheritDoc} */
  @Override
  public void setOpeningTravelTime(double travelTimeSec) {
    valveOpeningTravelTimeSec = travelTimeSec > 0.0 ? travelTimeSec : Double.NaN;
  }

  /** {@inheritDoc} */
  @Override
  public double getOpeningTravelTime() {
    return getEffectiveOpeningTravelTime();
  }

  /** {@inheritDoc} */
  @Override
  public void setClosingTravelTime(double travelTimeSec) {
    valveClosingTravelTimeSec = travelTimeSec > 0.0 ? travelTimeSec : Double.NaN;
  }

  /** {@inheritDoc} */
  @Override
  public double getClosingTravelTime() {
    return getEffectiveClosingTravelTime();
  }

  /** {@inheritDoc} */
  @Override
  public void setTravelTimeConstant(double timeConstantSec) {
    valveTimeConstantSec = Math.max(0.0, timeConstantSec);
  }

  /** {@inheritDoc} */
  @Override
  public double getTravelTimeConstant() {
    return valveTimeConstantSec;
  }

  /** {@inheritDoc} */
  @Override
  public void setTravelModel(ValveTravelModel travelModel) {
    if (travelModel == null) {
      this.travelModel = ValveTravelModel.NONE;
    } else {
      this.travelModel = travelModel;
    }
  }

  /** {@inheritDoc} */
  @Override
  public ValveTravelModel getTravelModel() {
    return travelModel;
  }

  /** {@inheritDoc} */
  @Override
  public double getCg() {
    double Cl = 1360.0;
    return getCv() * Cl;
  }

  /** {@inheritDoc} */
  @Override
  public double getPercentValveOpening() {
    return percentValveOpening;
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, Map<String, Object>> getEquipmentState(String temperatureUnit, String pressureUnit,
      String flowUnit) {
    Map<String, Map<String, Object>> state = new LinkedHashMap<String, Map<String, Object>>();
    state.put("percent_opening", ProcessEquipmentInterface.createStateEntry(percentValveOpening, "%"));
    StreamInterface out = getOutletStream();
    if (out != null) {
      state.put("temperature",
          ProcessEquipmentInterface.createStateEntry(out.getTemperature(temperatureUnit), temperatureUnit));
      state.put("pressure", ProcessEquipmentInterface.createStateEntry(out.getPressure(pressureUnit), pressureUnit));
      state.put("flow", ProcessEquipmentInterface.createStateEntry(out.getFlowRate(flowUnit), flowUnit));
    }
    return state;
  }

  /** {@inheritDoc} */
  @Override
  public void setPercentValveOpening(double percentValveOpening) {
    double clamped = clampValveOpening(percentValveOpening);
    this.percentValveOpening = clamped;
    this.requestedValveOpening = clamped;
  }

  /** {@inheritDoc} */
  @Override
  public double getTargetPercentValveOpening() {
    return requestedValveOpening;
  }

  /** {@inheritDoc} */
  @Override
  public void setTargetPercentValveOpening(double percentValveOpening) {
    this.requestedValveOpening = clampValveOpening(percentValveOpening);
  }

  /**
   * isValveKvSet.
   *
   * @return a boolean
   */
  public boolean isValveKvSet() {
    return valveKvSet;
  }

  /**
   * Setter for the field <code>valveKvSet</code>.
   *
   * @param valveKvSet a boolean
   */
  public void setValveKvSet(boolean valveKvSet) {
    this.valveKvSet = valveKvSet;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isIsoThermal() {
    return isoThermal;
  }

  /** {@inheritDoc} */
  @Override
  public void setIsoThermal(boolean isoThermal) {
    this.isoThermal = isoThermal;
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    outStream.getThermoSystem().init(2);
    inStream.getThermoSystem().init(2);
    return outStream.getThermoSystem().getEntropy(unit) - inStream.getThermoSystem().getEntropy(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double getExergyChange(String unit, double surroundingTemperature) {
    outStream.getThermoSystem().init(3);
    inStream.getThermoSystem().init(3);
    return outStream.getThermoSystem().getExergy(surroundingTemperature, unit)
        - inStream.getThermoSystem().getExergy(surroundingTemperature, unit);
  }

  /**
   * Returns whether a requested outlet pressure above the inlet is retained.
   *
   * <p>
   * The default is {@code true}. This flag controls the outlet thermodynamic pressure state; it does not enable reverse
   * flow, compressor work, or a bidirectional network calculation.
   *
   * @return {@code true} when a requested outlet pressure above the inlet is retained, or {@code false} when it is
   * clamped to the inlet pressure
   */
  public boolean isAcceptNegativeDP() {
    return acceptNegativeDP;
  }

  /**
   * Sets whether a requested outlet pressure above the inlet is retained.
   *
   * <p>
   * Set to {@code false} for a one-way pressure-letdown model that must clamp the outlet thermodynamic pressure to the
   * inlet pressure. When {@code true}, the requested outlet pressure is retained, while the valve hydraulic driving
   * differential is limited to zero. This setting does not calculate reverse flow, compressor work, or a bidirectional
   * network.
   *
   * @param acceptNegativeDP {@code true} to retain the requested outlet pressure, or {@code false} to clamp it to the
   * inlet pressure
   */
  public void setAcceptNegativeDP(boolean acceptNegativeDP) {
    this.acceptNegativeDP = acceptNegativeDP;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    valveMechanicalDesign = new ValveMechanicalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public ValveMechanicalDesign getMechanicalDesign() {
    return valveMechanicalDesign;
  }

  /**
   * setIsCalcOutPressure.
   *
   * @param isSetPres a boolean
   */
  public void setIsCalcOutPressure(boolean isSetPres) {
    isCalcPressure = isSetPres;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new ValveResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    ValveResponse res = new ValveResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  /**
   * isGasValve.
   *
   * @return a boolean
   */
  public boolean isGasValve() {
    return gasValve;
  }

  /**
   * Setter for the field <code>gasValve</code>.
   *
   * @param gasValve a boolean
   */
  public void setGasValve(boolean gasValve) {
    this.gasValve = gasValve;
  }

  /**
   * getFp.
   *
   * @return a double
   */
  public double getFp() {
    return Fp;
  }

  /**
   * setFp.
   *
   * @param fp a double
   */
  public void setFp(double fp) {
    Fp = fp;
  }

  /**
   * Getter for the field <code>deltaPressure</code>.
   *
   * @return a double
   */
  public double getDeltaPressure() {
    return deltaPressure;
  }

  /**
   * Setter for the field <code>deltaPressure</code>.
   *
   * @param deltaPressure a double
   * @param unit a {@link java.lang.String} object
   */
  public void setDeltaPressure(double deltaPressure, String unit) {
    this.deltaPressure = deltaPressure;
    this.pressureUnit = unit;
  }

  /**
   * Returns whether the active valve-sizing method applies its choked-flow capacity limit.
   *
   * @return {@code true} when choked-flow capacity limiting is enabled
   */
  public boolean isAllowChoked() {
    if (getMechanicalDesign() != null && getMechanicalDesign().getValveSizingMethod() != null) {
      return getMechanicalDesign().getValveSizingMethod().isAllowChoked();
    }
    return allowChoked;
  }

  /**
   * Sets whether the active valve-sizing method applies its choked-flow capacity limit.
   *
   * @param allowChoked {@code true} to cap flow at the choked-flow limit
   */
  public void setAllowChoked(boolean allowChoked) {
    this.allowChoked = allowChoked;
    if (getMechanicalDesign() != null && getMechanicalDesign().getValveSizingMethod() != null) {
      getMechanicalDesign().getValveSizingMethod().setAllowChoked(allowChoked);
    }
  }

  /**
   * isAllowLaminar.
   *
   * @return a boolean
   */
  public boolean isAllowLaminar() {
    return allowLaminar;
  }

  /**
   * Setter for the field <code>allowLaminar</code>.
   *
   * @param allowLaminar a boolean
   */
  public void setAllowLaminar(boolean allowLaminar) {
    this.allowLaminar = allowLaminar;
  }

  // ============================================================================
  // Acoustic-Induced Vibration (AIV) Calculations
  // ============================================================================

  /**
   * Calculate Acoustic-Induced Vibration (AIV) power level.
   *
   * <p>
   * AIV is most significant at control valves where high pressure drops occur. The acoustic power generated is a
   * function of mass flow rate, pressure drop, and temperature. This method implements the Energy Institute Guidelines
   * formula for AIV screening.
   * </p>
   *
   * <p>
   * AIV Power Level interpretation (per Energy Institute Guidelines):
   * </p>
   * <ul>
   * <li>&lt; 1 kW: Low risk - no special measures required</li>
   * <li>1 - 10 kW: Medium risk - screening required</li>
   * <li>10 - 25 kW: High risk - detailed assessment required</li>
   * <li>&gt; 25 kW: Very high risk - design modifications needed</li>
   * </ul>
   *
   * @return AIV acoustic power level in kW
   */
  public double calculateAIV() {
    if (inStream == null || outStream == null) {
      return 0.0;
    }

    double p1 = inStream.getPressure("Pa"); // Upstream pressure in Pa
    double p2 = outStream.getPressure("Pa"); // Downstream pressure in Pa

    if (p1 <= 0 || p2 <= 0 || p1 <= p2) {
      return 0.0; // No pressure drop or invalid pressures
    }

    double tempK = inStream.getTemperature("K");
    double mdot = inStream.getFlowRate("kg/sec"); // Mass flow rate in kg/s

    // Pressure ratio for acoustic power calculation
    double pressureRatio = (p1 - p2) / p1;
    if (pressureRatio > 1.0) {
      pressureRatio = 1.0;
    }

    // Energy Institute formula for acoustic power level
    // W_acoustic = 3.2e-9 * mdot * P1 * (dP/P1)^3.6 * (T/273.15)^0.8
    double acousticPowerWatts = 3.2e-9 * mdot * p1 * Math.pow(pressureRatio, 3.6) * Math.pow(tempK / 273.15, 0.8);

    return acousticPowerWatts / 1000.0; // Return in kW
  }

  /**
   * Calculate AIV Likelihood of Failure based on acoustic power and downstream pipe geometry.
   *
   * <p>
   * AIV LOF interpretation:
   * </p>
   * <ul>
   * <li>&lt; 0.3: Low risk</li>
   * <li>0.3 - 0.5: Medium risk - monitoring recommended</li>
   * <li>0.5 - 0.7: High risk - detailed assessment required</li>
   * <li>&gt; 0.7: Very high risk - design changes needed</li>
   * </ul>
   *
   * @param downstreamDiameter downstream pipe diameter in meters
   * @param downstreamThickness downstream pipe wall thickness in meters
   * @return AIV likelihood of failure (0.0-1.0)
   */
  public double calculateAIVLikelihoodOfFailure(double downstreamDiameter, double downstreamThickness) {
    double acousticPowerKW = calculateAIV();

    double externalDiameter = downstreamDiameter + 2 * downstreamThickness;
    double dtRatio = externalDiameter / downstreamThickness;

    // Screening parameter: acoustic power * (D/t)^2
    double screeningParam = acousticPowerKW * 1000 * Math.pow(dtRatio, 2); // Convert to W

    // LOF based on screening parameter thresholds
    if (screeningParam < 1e4) {
      return 0.1;
    } else if (screeningParam < 1e5) {
      return 0.3;
    } else if (screeningParam < 1e6) {
      return 0.6;
    } else {
      return 0.9;
    }
  }

  /**
   * Set maximum design AIV power level for capacity constraints.
   *
   * @param aivKW maximum AIV power level in kW
   */
  public void setMaxDesignAIV(double aivKW) {
    this.maxDesignAIV = aivKW;
  }

  /**
   * Get maximum design AIV power level.
   *
   * @return maximum AIV power level in kW
   */
  public double getMaxDesignAIV() {
    return maxDesignAIV;
  }

  // ============================================================================
  // CapacityConstrainedEquipment Implementation
  // ============================================================================

  /** Storage for capacity constraints. */
  private final java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> capacityConstraints = new java.util.LinkedHashMap<>();

  /**
   * Initializes default capacity constraints for the valve.
   *
   * <p>
   * NOTE: All constraints are disabled by default for backwards compatibility. Enable specific constraints when valve
   * capacity analysis is needed (e.g., when Cv has been sized).
   * </p>
   */
  protected void initializeCapacityConstraints() {
    // Cv utilization constraint (HARD limit) - disabled by default
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("cvUtilization", "",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.HARD)
        .setDesignValue(getMechanicalDesign().maxDesignCv).setWarningThreshold(0.9)
        .setDescription("Cv utilization vs design maximum").setValueSupplier(() -> getCv()).setEnabled(false));

    // Volume flow constraint (DESIGN limit) - disabled by default
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("volumeFlow", "m3/hr",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN)
        .setDesignValue(getMechanicalDesign().maxDesignVolumeFlow).setWarningThreshold(0.9)
        .setDescription("Volume flow vs design maximum")
        .setValueSupplier(() -> getOutStream() != null ? getOutStream().getFlowRate("m3/hr") : 0.0).setEnabled(false));

    // Valve opening constraint (SOFT limit) - disabled by default
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("valveOpening", "%",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(maxValveOpening)
        .setWarningThreshold(0.9).setDescription("Valve opening percentage").setValueSupplier(() -> percentValveOpening)
        .setEnabled(false));

    // AIV (Acoustic-Induced Vibration) constraint - critical for control valves -
    // disabled by default
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("AIV", "kW",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(maxDesignAIV)
        .setMaxValue(50.0).setWarningThreshold(0.4)
        .setDescription("AIV acoustic power (<1kW=low, 1-10kW=medium, >25kW=very high risk)")
        .setValueSupplier(() -> calculateAIV()).setEnabled(false));
  }

  /** {@inheritDoc} */
  @Override
  public java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> getCapacityConstraints() {
    if (capacityConstraints.isEmpty()) {
      initializeCapacityConstraints();
    }
    return java.util.Collections.unmodifiableMap(capacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.process.equipment.capacity.CapacityConstraint getBottleneckConstraint() {
    neqsim.process.equipment.capacity.CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint c : getCapacityConstraints().values()) {
      if (!c.isEnabled()) {
        continue;
      }
      double util = c.getUtilization();
      if (!Double.isNaN(util) && util > maxUtil) {
        maxUtil = util;
        bottleneck = c;
      }
    }
    return bottleneck;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint c : getCapacityConstraints().values()) {
      if (!c.isEnabled()) {
        continue;
      }
      if (c.isViolated()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint c : getCapacityConstraints().values()) {
      if (!c.isEnabled()) {
        continue;
      }
      if (c.isHardLimitExceeded()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxUtilization() {
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint c : getCapacityConstraints().values()) {
      if (!c.isEnabled()) {
        continue;
      }
      double util = c.getUtilization();
      if (!Double.isNaN(util)) {
        maxUtil = Math.max(maxUtil, util);
      }
    }
    return maxUtil;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(neqsim.process.equipment.capacity.CapacityConstraint constraint) {
    if (constraint != null) {
      capacityConstraints.put(constraint.getName(), constraint);
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    return capacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    capacityConstraints.clear();
  }

  // ============================================================================
  // AutoSizeable Implementation
  // ============================================================================

  /**
   * Default design opening percentage for valve sizing (50% for good control range).
   */
  private static final double DESIGN_OPENING_PERCENT = 50.0;

  /** Minimum design Cv when flow is zero or very low. */
  private static final double MIN_DEFAULT_CV = 1.0;

  /**
   * Auto-sizes the valve based on current flow conditions.
   *
   * <p>
   * This method calculates the required Cv value so that the valve operates at approximately 50% opening at the current
   * flow rate. This provides good control range - the valve can open further for higher flows or close for lower flows.
   * </p>
   *
   * <p>
   * Design philosophy:
   * </p>
   * <ul>
   * <li>At normal flow, valve should be at ~50% opening (design point)</li>
   * <li>Maximum Cv (100% opening) = Cv needed at 50% opening * 2 (approximately)</li>
   * <li>This gives control range from ~25% to 100% opening for typical flow variations</li>
   * <li>For zero flow valves (bypass, emergency), uses minimum default Cv or estimates from connected equipment</li>
   * </ul>
   *
   * @param safetyFactor safety factor to apply (e.g., 1.2 for 20% margin)
   */
  @Override
  public void autoSize(double safetyFactor) {
    autoSize(safetyFactor, DESIGN_OPENING_PERCENT);
  }

  /**
   * Auto-sizes the valve based on current flow conditions with specified design opening. The inlet must have been
   * flashed at the design conditions. Sizing preserves its flow, phase split and initialized thermodynamic state.
   *
   * @param safetyFactor safety factor to apply (e.g., 1.2 for 20% margin)
   * @param designOpeningPercent the target valve opening percentage at design flow (typically 50%)
   * @throws IllegalArgumentException if the safety factor is not finite and positive or the design opening is not in
   * (0, 100]
   */
  public void autoSize(double safetyFactor, double designOpeningPercent) {
    if (!Double.isFinite(safetyFactor) || safetyFactor <= 0.0 || !Double.isFinite(designOpeningPercent)
        || designOpeningPercent <= 0.0 || designOpeningPercent > 100.0) {
      throw new IllegalArgumentException(
          "Valve sizing requires a positive safety factor and design opening in (0, 100]");
    }
    if (getInletStream() == null) {
      throw new IllegalStateException("Cannot auto-size valve without inlet stream");
    }

    // Preserve the process design flow before evaluating the valve. A previous run may
    // have established a Cv at a different operating point; running with that stale Cv
    // must not overwrite the new design flow before it is captured for sizing.
    double designFlowRate = getInletStream().getFlowRate("kg/hr");
    double designMolarFlowRate = getInletStream().getFlowRate("mole/sec");
    double outletMolarFlowRate = getOutletStream().getFlowRate("mole/sec");

    // Run the valve first to establish phase type and thermodynamic conditions.
    run();

    // setFlowRate() reinitializes the phase state even for an unchanged rate. In
    // rich gas this can nearly double the density and size a different valve.
    restoreMolarFlowRate(getInletStream(), designMolarFlowRate);
    restoreMolarFlowRate(getOutletStream(), outletMolarFlowRate);

    // Check if we have meaningful flow
    double flowRate = designFlowRate;
    boolean hasFlow = flowRate > 1e-6; // More than 1 mg/hr

    double designCv;

    if (hasFlow) {
      // calcDesign converts effective Cv to full-open Cv using the current opening.
      // Select the requested design opening before sizing, including when re-sizing
      // a valve that is currently operating at a different position.
      setPercentValveOpening(designOpeningPercent);
      getMechanicalDesign().calcDesign();
      double calculatedCv = getMechanicalDesign().getValveCvMax();

      if (calculatedCv <= 0 || Double.isNaN(calculatedCv)) {
        // Fallback if calculation fails
        calculatedCv = estimateCvFromFlow(flowRate);
      }

      // calcDesign() sizes at the valve's current opening and already converts the
      // required effective Cv to the corresponding full-open Cv. Applying the
      // opening factor again here over-sizes every partially open valve and causes a
      // discontinuous flow increase when switching from steady-state to transient
      // flow calculation.
      designCv = calculatedCv;

      // Apply safety factor
      designCv = designCv * safetyFactor;

      logger.info("Valve {} auto-sized: flow={} kg/hr, Cv@100%={}, designOpening={}%, designCv={}", getName(), flowRate,
          calculatedCv, designOpeningPercent, designCv);
    } else {
      // Zero flow valve - estimate based on connected equipment or use default
      designCv = estimateCvForZeroFlowValve(safetyFactor);
      logger.info("Valve {} auto-sized for zero flow: using default/estimated Cv={}", getName(), designCv);
    }

    // Ensure minimum Cv
    designCv = Math.max(designCv, MIN_DEFAULT_CV);

    // Set the Cv on the valve (this is what controls valve sizing)
    setCv(designCv);

    // Assess any explicit vendor trim catalog against the final design Cv.
    ValveTrimSizingResult trimResult = getMechanicalDesign().assessTrimOptionsForRequiredCv(designCv);
    if (!trimResult.isEvaluated()) {
      // Preserve legacy behavior when no explicit trim catalog is configured.
      getMechanicalDesign().setMaxDesignCv(designCv);
    }

    // Set the valve opening to the design point for meaningful utilization
    if (hasFlow) {
      setPercentValveOpening(designOpeningPercent);
    }

    // Set volume flow design value
    if (getOutStream() != null) {
      double volumeFlow = getOutStream().getFlowRate("m3/hr");
      if (volumeFlow > 0) {
        getMechanicalDesign().maxDesignVolumeFlow = volumeFlow * safetyFactor;
      }
    }

    // Clear and reinitialize capacity constraints with new design values
    capacityConstraints.clear();
    initializeCapacityConstraints();

    autoSized = true;
  }

  /**
   * Restores a sizing flow only when it changed, retaining the stream's phase split and composition.
   *
   * @param stream stream whose design flow is to be restored
   * @param molarFlowRate original molar flow in mol/s
   */
  private void restoreMolarFlowRate(StreamInterface stream, double molarFlowRate) {
    SystemInterface fluid = stream.getFluid();
    if (fluid.getTotalNumberOfMoles() != molarFlowRate) {
      fluid.setTotalNumberOfMoles(molarFlowRate);
      fluid.init(2);
    }
  }

  /**
   * Estimates Cv from flow rate using simplified correlation.
   *
   * <p>
   * This is a rough estimate when the standard calculation fails. Uses typical valve sizing rules of thumb.
   * </p>
   *
   * @param flowRateKghr mass flow rate in kg/hr
   * @return estimated Cv value
   */
  private double estimateCvFromFlow(double flowRateKghr) {
    // Rule of thumb: For liquids, Cv ≈ Q (gpm) for water at 1 psi drop
    // For gases, Cv ≈ Q (scfh) / 1360 at critical flow
    // Use a conservative estimate based on mass flow
    if (isGasValve()) {
      // Gas: assume typical conditions, rough estimate
      // Cv ≈ mass flow (kg/hr) / 50 (very rough rule of thumb)
      return Math.max(flowRateKghr / 50.0, MIN_DEFAULT_CV);
    } else {
      // Liquid: assume water-like, rough estimate
      // Cv ≈ volume flow (m3/hr) * 0.865 for water at 1 bar drop
      double volumeFlow = flowRateKghr / 1000.0; // Approximate for water-like
      return Math.max(volumeFlow * 0.865, MIN_DEFAULT_CV);
    }
  }

  /**
   * Estimates Cv for a valve with zero or negligible flow.
   *
   * <p>
   * For valves like bypass valves, emergency relief valves, or startup valves that normally have no flow, this method
   * estimates an appropriate Cv based on:
   * </p>
   * <ul>
   * <li>Connected stream design conditions (if available)</li>
   * <li>Pressure drop across the valve</li>
   * <li>Default minimum values based on valve type</li>
   * </ul>
   *
   * @param safetyFactor safety factor to apply
   * @return estimated design Cv
   */
  private double estimateCvForZeroFlowValve(double safetyFactor) {
    double estimatedCv = MIN_DEFAULT_CV;

    // Try to estimate from pressure conditions
    if (getInletStream() != null && getOutStream() != null) {
      double p1 = getInletStream().getPressure("bara");
      double p2 = getOutStream().getPressure("bara");
      double dp = Math.abs(p1 - p2);

      if (dp > 0.1) {
        // There's a pressure drop defined - estimate Cv for potential flow
        // Use a conservative estimate based on typical design flow for the pipe size
        // Assume the valve might need to pass up to 10% of typical process flow
        // For now, use pressure-based scaling
        if (isGasValve()) {
          // For gas, Cv roughly scales with sqrt(P1^2 - P2^2) / P1
          // Use conservative estimate: Cv = 10 * sqrt(dp) for small valves
          estimatedCv = 10.0 * Math.sqrt(dp);
        } else {
          // For liquid, Cv roughly scales with sqrt(dp)
          estimatedCv = 5.0 * Math.sqrt(dp);
        }
      }
    }

    // Apply safety factor and ensure minimum
    estimatedCv = estimatedCv * safetyFactor;
    return Math.max(estimatedCv, MIN_DEFAULT_CV * safetyFactor);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize() {
    autoSize(1.2); // Default 20% safety factor
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(String company, String trDocument) {
    // For now, use default safety factor
    // In the future, look up company-specific sizing requirements
    double safetyFactor = 1.2;

    // Company-specific safety factors could be loaded from database
    if ("Equinor".equalsIgnoreCase(company)) {
      safetyFactor = 1.25; // Example: Equinor requires 25% margin
    }

    autoSize(safetyFactor);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return autoSized;
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    StringBuilder report = new StringBuilder();
    report.append("Valve Sizing Report for: ").append(getName()).append("\n");
    report.append("=========================================\n");

    if (!autoSized) {
      report.append("Valve has not been auto-sized.\n");
      return report.toString();
    }

    report.append("Auto-sized: Yes\n");

    // Operating conditions
    if (getInletStream() != null) {
      report.append("\nOperating Conditions:\n");
      report.append(String.format("  Inlet Pressure: %.2f bara\n", getInletPressure()));
      report.append(String.format("  Outlet Pressure: %.2f bara\n", getOutletPressure()));
      report.append(String.format("  Pressure Drop: %.2f bar\n", getInletPressure() - pressure));
      report.append(String.format("  Flow Rate: %.2f kg/hr\n", getInletStream().getFlowRate("kg/hr")));
      report.append(String.format("  Valve Opening: %.1f%%\n", percentValveOpening));
    }

    // Valve sizing results
    report.append("\nSizing Results:\n");
    report.append(String.format("  Cv (max): %.2f\n", getMechanicalDesign().getValveCvMax()));
    report.append(String.format("  Nominal Size: %.0f inch\n", getMechanicalDesign().getNominalSizeInches()));
    report.append(String.format("  ANSI Class: %d\n", getMechanicalDesign().getAnsiPressureClass()));
    report.append(String.format("  Face-to-Face: %.1f mm\n", getMechanicalDesign().getFaceToFace()));

    // Weight
    report.append("\nWeight Estimate:\n");
    report.append(String.format("  Body Weight: %.1f kg\n", getMechanicalDesign().getBodyWeight()));
    report.append(String.format("  Actuator Weight: %.1f kg\n", getMechanicalDesign().getActuatorWeight()));

    return report.toString();
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReportJson() {
    java.util.Map<String, Object> reportData = new java.util.LinkedHashMap<String, Object>();

    reportData.put("equipmentName", getName());
    reportData.put("equipmentType", "ThrottlingValve");
    reportData.put("autoSized", autoSized);

    if (autoSized && getInletStream() != null) {
      // Operating conditions
      java.util.Map<String, Object> operating = new java.util.LinkedHashMap<String, Object>();
      operating.put("inletPressure_bara", getInletPressure());
      operating.put("outletPressure_bara", getOutletPressure());
      operating.put("pressureDrop_bar", getInletPressure() - pressure);
      operating.put("flowRate_kghr", getInletStream().getFlowRate("kg/hr"));
      operating.put("valveOpening_percent", percentValveOpening);
      reportData.put("operatingConditions", operating);

      // Sizing results
      java.util.Map<String, Object> sizing = new java.util.LinkedHashMap<String, Object>();
      sizing.put("cvMax", getMechanicalDesign().getValveCvMax());
      sizing.put("nominalSize_inch", getMechanicalDesign().getNominalSizeInches());
      sizing.put("ansiClass", getMechanicalDesign().getAnsiPressureClass());
      sizing.put("faceToFace_mm", getMechanicalDesign().getFaceToFace());
      reportData.put("sizingResults", sizing);

      // Weight
      java.util.Map<String, Object> weight = new java.util.LinkedHashMap<String, Object>();
      weight.put("bodyWeight_kg", getMechanicalDesign().getBodyWeight());
      weight.put("actuatorWeight_kg", getMechanicalDesign().getActuatorWeight());
      reportData.put("weightEstimate", weight);
    }

    return new GsonBuilder().setPrettyPrinting().create().toJson(reportData);
  }
}
