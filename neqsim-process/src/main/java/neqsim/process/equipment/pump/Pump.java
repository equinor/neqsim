package neqsim.process.equipment.pump;

import java.awt.Container;
import java.awt.FlowLayout;
import java.io.Serializable;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.EnergyPort;
import java.text.DecimalFormat;
import java.text.FieldPosition;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.electricaldesign.pump.PumpElectricalDesign;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.EnergyBus;
import neqsim.process.equipment.stream.EnergyPortDirection;
import neqsim.process.equipment.stream.EnergyPortMode;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.pump.PumpMechanicalDesign;
import neqsim.process.util.monitor.PumpResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Centrifugal pump simulation model for process systems.
 *
 * <p>
 * This class simulates a centrifugal pump using one of three modes:
 * </p>
 * <ul>
 * <li>Isentropic compression with specified outlet pressure and efficiency</li>
 * <li>Manufacturer pump curves via {@link PumpChart} for realistic performance</li>
 * <li>Fixed outlet temperature mode using {@link #setOutletTemperature(double, String)}</li>
 * </ul>
 *
 * <h2>Key Features</h2>
 * <ul>
 * <li><b>Pump Curves:</b> Support for head, efficiency, and NPSH curves with affinity law scaling</li>
 * <li><b>Density Correction:</b> Automatic head correction when pumping fluids different from chart test fluid</li>
 * <li><b>NPSH Monitoring:</b> Cavitation detection based on available vs required NPSH</li>
 * <li><b>Operating Status:</b> Surge, stonewall, and efficiency monitoring</li>
 * <li><b>Outlet Temperature Mode:</b> When outlet temperature is set, the pump performs a TP flash at the specified
 * temperature and outlet pressure. Power is back-calculated from the enthalpy difference. This is useful when discharge
 * conditions are known from plant data.</li>
 * </ul>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * // Simple usage with outlet pressure
 * Pump pump = new Pump("MainPump", feedStream);
 * pump.setOutletPressure(10.0, "bara");
 * pump.setIsentropicEfficiency(0.75);
 * pump.run();
 *
 * // With fixed outlet temperature (useful for plant data matching)
 * Pump pump2 = new Pump("PlantPump", feedStream);
 * pump2.setOutletPressure(10.0, "bara");
 * pump2.setOutletTemperature(35.0, "C");
 * pump2.run();
 * double power = pump2.getPower("kW"); // back-calculated
 *
 * // With manufacturer pump curves
 * double[] speed = {1000.0, 1500.0};
 * double[][] flow = {{10, 20, 30}, {15, 30, 45}};
 * double[][] head = {{100, 95, 85}, {225, 214, 191}};
 * double[][] efficiency = {{70, 80, 75}, {72, 82, 77}};
 * double[] chartConditions = {18.0, 298.15, 1.0, 1.0, 998.0}; // Include ref density
 * pump.getPumpChart().setCurves(chartConditions, speed, flow, head, efficiency);
 * pump.getPumpChart().setHeadUnit("meter");
 * pump.setSpeed(1200.0);
 * pump.run();
 * }</pre>
 *
 * @author esol
 * @version $Id: $Id
 * @see PumpChart
 * @see PumpChartInterface
 */
public class Pump extends TwoPortEquipment implements PumpInterface, TransientStateParticipant<Pump.Snapshot>,
    neqsim.process.equipment.capacity.CapacityConstrainedEquipment, neqsim.process.design.AutoSizeable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Pump.class);

  /** Mechanical design for the pump. */
  private PumpMechanicalDesign mechanicalDesign;

  /** Electrical design for the pump. */
  private PumpElectricalDesign electricalDesign;

  /** Working fluid for the pump calculation. */
  SystemInterface thermoSystem;
  /** Calculated or specified pump power in W. */
  double dH = 0.0;
  /** Outlet pressure in the configured pressure unit. */
  double pressure = 0.0;
  /** Configured molar flow value. */
  private double molarFlow = 10.0;
  /** Pump speed in rpm. */
  private double speed = 1000.0;
  private volatile boolean speedSpecified;
  /** Minimum inlet mass flow in kg/hr for a pump calculation. */
  private double minimumFlow = 1e-20;

  /** Specified outlet temperature in K. */
  private double outTemperature = 298.15;
  /** Whether to use the specified outlet temperature. */
  private boolean useOutTemperature = false;
  /** Whether ideal work comes from an isentropic flash (true) or from the inlet density alone (false). */
  private boolean calculateAsCompressor = true;
  /** Isentropic efficiency used in the pump calculation. */
  public double isentropicEfficiency = 1.0;
  /** Whether pump power is specified. */
  public boolean powerSet = false;
  /** Unit used for the outlet pressure. */
  private String pressureUnit = "bara";
  /** Pump performance chart. */
  private PumpChartInterface pumpChart = new PumpChart();
  /** Optional measured relative performance at increasing NPSHa/NPSH3. */
  private double[][] cavitationCurve;

  /** Whether NPSH is checked. */
  private boolean checkNPSH = false;
  /** Safety factor applied to required NPSH in the cavitation check. */
  private double npshMargin = 1.3; // Safety margin for NPSH (NPSHa should be > npshMargin *
  // NPSHr)
  /** Height of the liquid level above the pump in m, used for the available NPSH only. */
  private double suctionLiquidHeight = 0.0;
  /** Pressure drop in the suction line in bar, used for the available NPSH only. */
  private double suctionLinePressureDrop = 0.0;
  /** Inlet temperature recorded after the previous run. */
  private double lastInletTemperature = Double.NaN;
  /** Inlet pressure recorded after the previous run. */
  private double lastInletPressure = Double.NaN;
  /** Inlet mass flow recorded after the previous run, in kg/hr. */
  private double lastInletFlowRate = Double.NaN;
  /** Inlet molar composition recorded after the previous run. */
  private double[] lastInletComposition = null;
  /** Outlet pressure setpoint recorded after the previous run. */
  private double lastOutletPressure = Double.NaN;
  /** Outlet temperature setpoint recorded after the previous run. */
  private double lastOutTemperature = Double.NaN;
  /** Speed recorded after the previous run. */
  private double lastSpeed = Double.NaN;
  /** Minimum flow setting recorded after the previous run. */
  private double lastMinimumFlow = Double.NaN;
  /** Efficiency recorded after the previous run. */
  private double lastIsentropicEfficiency = Double.NaN;
  /** Power recorded after the previous run. */
  private double lastPower = Double.NaN;
  /** Outlet-temperature mode recorded after the previous run. */
  private boolean lastUseOutTemperature = false;
  /** Compressor calculation mode recorded after the previous run. */
  private boolean lastCalculateAsCompressor = false;
  /** Power specification mode recorded after the previous run. */
  private boolean lastPowerSet = false;
  /** Pump-chart mode recorded after the previous run. */
  private boolean lastUsePumpChart = false;
  /** Performance data revision at the last calculation. */
  private volatile long lastCurveRevision;
  /** NPSH-check mode recorded after the previous run. */
  private boolean lastCheckNPSH = false;

  /** Largest number of corrections when the outlet pressure is found from a given shaft power. */
  private static final int MAX_PRESSURE_ITERATIONS = 20;

  /** Relative tolerance on ideal work when the outlet pressure is found from a given shaft power. */
  private static final double IDEAL_WORK_TOLERANCE = 1.0e-7;

  /** Dynamic shaft speed used by transient calculations, in rpm. */
  private double dynamicSpeed = Double.NaN;

  /**
   * Dynamic outlet-pressure setpoint used by transient calculations, in the configured pressure unit.
   */
  private double dynamicOutletPressure = Double.NaN;

  /** Dynamic shaft power after driver ramp limiting, in W. */
  private double dynamicPower = 0.0;

  /**
   * Maximum speed increase/decrease rate in rpm/s. Non-positive or infinite values disable rate limiting.
   */
  private double speedRampRate = Double.POSITIVE_INFINITY;

  /**
   * First-order shaft-speed lag time constant in seconds. Non-positive values disable first-order lag.
   */
  private double speedTimeConstant = 0.0;

  /** Maximum outlet-pressure setpoint slew rate in configured pressure units per second. */
  private double outletPressureRampRate = Double.POSITIVE_INFINITY;

  /**
   * First-order outlet-pressure actuator lag time constant in seconds. Non-positive values disable first-order lag.
   */
  private double outletPressureTimeConstant = 0.0;

  /**
   * Maximum shaft-power increase/decrease rate in W/s. Non-positive or infinite values disable rate limiting.
   */
  private double powerRampRate = Double.POSITIVE_INFINITY;

  /** Shaft-speed coastdown time constant in seconds used when the pump is tripped. */
  private double tripCoastdownTimeConstant = 5.0;

  /** Minimum speed treated as stopped in dynamic simulations, in rpm. */
  private double stoppedSpeed = 1.0e-6;

  /** Flag indicating that the pump driver is tripped and coasting down. */
  private boolean tripped = false;

  /** Lazily initialized for pumps serialized before transaction support. */
  private UUID transientStateIdentity;

  /** Physical time advances once even when a recycle recalculates the pump. */
  private UUID lastTransientStep;

  /** Initial driver state for re-evaluation at a revised inlet within the same physical step. */
  private UUID dynamicStep;
  private double startSpeed;
  private double startPressure;
  private double startPower;

  /**
   * Constructor for Pump.
   *
   * @param name name of pump
   */
  public Pump(String name) {
    super(name);
    registerEnergyPort("shaftPower", EnergyType.SHAFT_WORK, EnergyPortDirection.INPUT, EnergyPortMode.CALCULATED);
    initMechanicalDesign();
    initElectricalDesign();
  }

  /**
   * Constructor for Pump.
   *
   * @param name name of pump
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public Pump(String name, StreamInterface inletStream) {
    this(name);
    setInletStream(inletStream);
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
  public PumpMechanicalDesign getMechanicalDesign() {
    return mechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    mechanicalDesign = new PumpMechanicalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public PumpElectricalDesign getElectricalDesign() {
    return electricalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initElectricalDesign() {
    electricalDesign = new PumpElectricalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public double getEnergy() {
    return dH;
  }

  /** {@inheritDoc} */
  @Override
  public double getPower() {
    return dH;
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityDuty() {
    return getPower();
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityMax() {
    return getMechanicalDesign().maxDesignPower;
  }

  /**
   * getPower.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getPower(String unit) {
    neqsim.util.unit.PowerUnit powerUnit = new neqsim.util.unit.PowerUnit(dH, "W");
    return powerUnit.getValue(unit);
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
    state.put("dynamicSpeed", ProcessEquipmentInterface.createStateEntry(getDynamicSpeed(), "rpm"));
    state.put("dynamicPower", ProcessEquipmentInterface.createStateEntry(getDynamicPower("kW"), "kW"));
    state.put("tripped", ProcessEquipmentInterface.createStateEntry(isTripped() ? 1.0 : 0.0, "-"));
    return state;
  }

  /**
   * getDuty.
   *
   * @return a double
   */
  public double getDuty() {
    return dH;
  }

  /**
   * Select how the ideal work is calculated when an outlet pressure and an efficiency are given.
   *
   * @param setPumpCalcType true for the isentropic calculation (default), false for pressure rise times inlet volume
   */
  public void calculateAsCompressor(boolean setPumpCalcType) {
    calculateAsCompressor = setPumpCalcType;
  }

  /**
   * Select how the ideal work is calculated when an outlet pressure and an efficiency are given. Same as
   * {@link #calculateAsCompressor(boolean)}, with a name that process JSON can reach.
   *
   * @param calculateAsCompressor true for the isentropic calculation (default), which includes the compressibility of
   * the fluid; false for pressure rise times inlet volume
   */
  public void setCalculateAsCompressor(boolean calculateAsCompressor) {
    calculateAsCompressor(calculateAsCompressor);
  }

  /**
   * Report how the ideal work is calculated.
   *
   * @return true for the isentropic calculation, false for pressure rise times inlet volume
   */
  public boolean isCalculateAsCompressor() {
    return calculateAsCompressor;
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    if (thermoSystem == null || inStream == null || inStream.getThermoSystem() == null
        || lastInletComposition == null) {
      return true;
    }
    SystemInterface inletSystem = inStream.getThermoSystem();
    if (inletSystem.getTemperature() != lastInletTemperature || inletSystem.getPressure() != lastInletPressure
        || pressure != lastOutletPressure || outTemperature != lastOutTemperature || speed != lastSpeed
        || minimumFlow != lastMinimumFlow || isentropicEfficiency != lastIsentropicEfficiency || dH != lastPower
        || useOutTemperature != lastUseOutTemperature || calculateAsCompressor != lastCalculateAsCompressor
        || powerSet != lastPowerSet || pumpChart.isUsePumpChart() != lastUsePumpChart || checkNPSH != lastCheckNPSH
        || pumpChart.getCurveRevision() != lastCurveRevision
        || (isSetEnergyStream() && getEnergyStream().getDuty() != dH)) {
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

  /** Save the current inlet and settings for subsequent recalculation checks. */
  private void updateRecalculationState() {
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
    lastOutTemperature = outTemperature;
    lastSpeed = speed;
    lastMinimumFlow = minimumFlow;
    lastIsentropicEfficiency = isentropicEfficiency;
    lastPower = dH;
    lastUseOutTemperature = useOutTemperature;
    lastCalculateAsCompressor = calculateAsCompressor;
    lastPowerSet = powerSet;
    lastUsePumpChart = pumpChart.isUsePumpChart();
    lastCurveRevision = pumpChart.getCurveRevision();
    lastCheckNPSH = checkNPSH;
  }

  /**
   * Record the completed run and its calculation identifier.
   *
   * @param id calculation identifier
   */
  private void finishRun(UUID id) {
    updateRecalculationState();
    outStream.setCalculationIdentifier(id);
    setCalculationIdentifier(id);
  }

  /**
   * Initializes transient state from the current steady-state setpoints and last calculated duty.
   */
  private void initializeDynamicState() {
    if (!Double.isFinite(dynamicSpeed)) {
      dynamicSpeed = speed;
    }
    if (!Double.isFinite(dynamicOutletPressure)) {
      dynamicOutletPressure = pressure;
    }
    if (!Double.isFinite(dynamicPower)) {
      dynamicPower = 0.0;
    }
  }

  /**
   * Advances a dynamic state toward a target with first-order lag and optional slew-rate limiting.
   *
   * @param current current state value
   * @param target target value
   * @param dt timestep in seconds
   * @param timeConstant first-order time constant in seconds
   * @param rampRate maximum absolute rate in state units per second
   * @return updated state value
   */
  private double advanceDynamicValue(double current, double target, double dt, double timeConstant, double rampRate) {
    if (!Double.isFinite(current)) {
      current = target;
    }
    double candidate = target;
    if (timeConstant > 0.0 && dt > 0.0) {
      double alpha = 1.0 - Math.exp(-dt / timeConstant);
      candidate = current + (target - current) * alpha;
    }
    if (Double.isFinite(rampRate) && rampRate > 0.0 && dt > 0.0) {
      double maxChange = rampRate * dt;
      double change = Math.max(-maxChange, Math.min(maxChange, candidate - current));
      return current + change;
    }
    return candidate;
  }

  /**
   * Updates the dynamic driver-load state toward the requested hydraulic duty.
   *
   * @param requestedPower requested shaft power in W
   * @param dt timestep in seconds
   */
  private void updateDynamicPower(double requestedPower, double dt) {
    dynamicPower = advanceDynamicValue(dynamicPower, requestedPower, dt, 0.0, powerRampRate);
  }

  /**
   * Applies zero-speed pump state by propagating inlet conditions to the outlet without added head.
   *
   * @param id current calculation identifier
   */
  private void applyStoppedPumpState(UUID id) {
    thermoSystem = inStream.getThermoSystem().clone();
    thermoSystem.setPressure(inStream.getPressure(pressureUnit), pressureUnit);
    thermoSystem.init(3);
    dH = 0.0;
    dynamicPower = 0.0;
    if (!isSetEnergyStream()) {
      getEnergyPort("shaftPower").setDuty(0.0);
    }
    outStream.setThermoSystem(thermoSystem);
    finishRun(id);
  }

  /**
   * Runs an attached controller against the pump speed target.
   *
   * @param dt timestep in seconds
   * @param id current calculation identifier
   */
  public void runController(double dt, UUID id) {
    if (hasController && getController().isActive()) {
      getController().runTransient(this.speed, dt, id);
      this.speed = Math.max(0.0, getController().getResponse());
    }
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    boolean repeated = id != null && id.equals(lastTransientStep);
    if (getCalculateSteadyState()) {
      run(id);
      if (!repeated) {
        increaseTime(dt);
      }
      lastTransientStep = id;
      return;
    }

    initializeDynamicState();
    if (repeated && id.equals(dynamicStep)) {
      dynamicSpeed = startSpeed;
      dynamicOutletPressure = startPressure;
      dynamicPower = startPower;
    } else {
      dynamicStep = id;
      startSpeed = dynamicSpeed;
      startPressure = dynamicOutletPressure;
      startPower = dynamicPower;
    }
    runController(dt, id);

    double targetSpeed = tripped ? 0.0 : speed;
    if (tripped) {
      dynamicSpeed = advanceDynamicValue(dynamicSpeed, 0.0, dt, tripCoastdownTimeConstant, Double.POSITIVE_INFINITY);
    } else {
      dynamicSpeed = advanceDynamicValue(dynamicSpeed, targetSpeed, dt, speedTimeConstant, speedRampRate);
    }
    dynamicSpeed = Math.max(0.0, dynamicSpeed);

    dynamicOutletPressure = advanceDynamicValue(dynamicOutletPressure, pressure, dt, outletPressureTimeConstant,
        outletPressureRampRate);

    double targetSpeedBackup = speed;
    double targetPressureBackup = pressure;
    speed = dynamicSpeed;
    pressure = dynamicOutletPressure;
    try {
      if (dynamicSpeed <= stoppedSpeed) {
        applyStoppedPumpState(id);
      } else {
        run(id);
        updateDynamicPower(dH, dt);
      }
      if (usesChartForPressureRise()) {
        dynamicOutletPressure = outStream.getPressure(pressureUnit);
      }
    } finally {
      speed = targetSpeedBackup;
      pressure = targetPressureBackup;
    }
    if (!repeated) {
      increaseTime(dt);
    }
    lastTransientStep = id;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null) {
      transientStateIdentity = UUID.randomUUID();
    }
    return "equipment:pump:" + transientStateIdentity;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != Pump.class) {
      return "Pump subclass must cover its additional mutable state";
    }
    if (!hasOnlyInternalCalculatedEnergyPort("shaftPower") || powerSet || useOutTemperature) {
      return "Pump requires a pressure target and internal calculated shaft work";
    }
    if (pumpChart == null || pumpChart.getClass() != PumpChart.class || pumpChart.isUsePumpChart() || checkNPSH
        || cavitationCurve != null || !capacityConstraints.isEmpty()) {
      return "Pump chart, cavitation and runtime constraint state require separate coverage";
    }
    String issue = getBaseTransientStateCoverageIssue(false, true);
    if (issue != null) {
      return issue;
    }
    if (!(inStream instanceof Stream) || !(outStream instanceof Stream)) {
      return "Pump requires concrete inlet and outlet streams";
    }
    for (StreamInterface port : new StreamInterface[] {inStream, outStream}) {
      issue = ((Stream) port).getTransientStateCoverageIssue();
      if (issue != null) {
        return "Pump stream " + port.getName() + ": " + issue;
      }
    }
    if (inStream.getThermoSystem() == outStream.getThermoSystem()) {
      return "Pump requires independent inlet and outlet fluids";
    }
    if (thermoSystem != null && thermoSystem != outStream.getThermoSystem()) {
      return "Pump calculation state is detached from its outlet";
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public Snapshot captureTransientState() {
    String issue = getTransientStateCoverageIssue();
    if (issue != null) {
      throw new IllegalStateException(issue);
    }
    return new Snapshot(this);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(Snapshot state) {
    if (state == null || !getTransientStateIdentity().equals(state.owner)) {
      throw new IllegalArgumentException("Snapshot belongs to another pump");
    }
    if (!(inStream instanceof Stream) || !(outStream instanceof Stream)
        || !state.inletId.equals(((Stream) inStream).getTransientStateIdentity())
        || !state.outletId.equals(((Stream) outStream).getTransientStateIdentity())
        || !hasOnlyInternalCalculatedEnergyPort("shaftPower")
        || !state.shaftId.equals(getEnergyPort("shaftPower").getParticipantId()) || pumpChart == null
        || pumpChart.getClass() != PumpChart.class || pumpChart.isUsePumpChart()
        || pumpChart.getCurveRevision() != state.chartRevision || cavitationCurve != null) {
      throw new IllegalStateException("Pump connections or performance curves changed during trial");
    }
    restoreBaseTransientState(state.base);
    ((Stream) inStream).restoreTransientState(state.inlet);
    ((Stream) outStream).restoreTransientState(state.outlet);
    thermoSystem = state.initialized ? outStream.getThermoSystem() : null;
    EnergyPort shaft = getEnergyPort("shaftPower");
    shaft.setRequestedPower(state.requestedPower);
    shaft.setDuty(state.duty);
    // The last flash used the delivered pressure and speed, which can differ from the live targets.
    // Preserve its invalidation keys instead of rebuilding the cache from the restored setpoints.
    lastTransientStep = state.lastTransientStep;
    dynamicStep = state.dynamicStep;
    startSpeed = state.startSpeed;
    startPressure = state.startPressure;
    startPower = state.startPower;
    dH = state.dH;
    pressure = state.pressure;
    molarFlow = state.molarFlow;
    speed = state.speed;
    minimumFlow = state.minimumFlow;
    outTemperature = state.outTemperature;
    isentropicEfficiency = state.isentropicEfficiency;
    speedSpecified = state.speedSpecified;
    useOutTemperature = state.useOutTemperature;
    calculateAsCompressor = state.calculateAsCompressor;
    powerSet = state.powerSet;
    checkNPSH = state.checkNPSH;
    pressureUnit = state.pressureUnit;
    npshMargin = state.npshMargin;
    suctionLiquidHeight = state.suctionLiquidHeight;
    suctionLinePressureDrop = state.suctionLinePressureDrop;
    dynamicSpeed = state.dynamicSpeed;
    dynamicOutletPressure = state.dynamicOutletPressure;
    dynamicPower = state.dynamicPower;
    speedRampRate = state.speedRampRate;
    speedTimeConstant = state.speedTimeConstant;
    outletPressureRampRate = state.outletPressureRampRate;
    outletPressureTimeConstant = state.outletPressureTimeConstant;
    powerRampRate = state.powerRampRate;
    tripCoastdownTimeConstant = state.tripCoastdownTimeConstant;
    stoppedSpeed = state.stoppedSpeed;
    tripped = state.tripped;
    lastInletTemperature = state.lastInletTemperature;
    lastInletPressure = state.lastInletPressure;
    lastInletFlowRate = state.lastInletFlowRate;
    lastOutletPressure = state.lastOutletPressure;
    lastOutTemperature = state.lastOutTemperature;
    lastSpeed = state.lastSpeed;
    lastMinimumFlow = state.lastMinimumFlow;
    lastIsentropicEfficiency = state.lastIsentropicEfficiency;
    lastPower = state.lastPower;
    lastInletComposition = state.lastInletComposition == null ? null : state.lastInletComposition.clone();
    lastUseOutTemperature = state.lastUseOutTemperature;
    lastCalculateAsCompressor = state.lastCalculateAsCompressor;
    lastPowerSet = state.lastPowerSet;
    lastUsePumpChart = state.lastUsePumpChart;
    lastCheckNPSH = state.lastCheckNPSH;
    lastCurveRevision = state.lastCurveRevision;
  }

  /**
   * Fixed-connection pressure-mode checkpoint. Includes the inlet even if it is not a separate process element.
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
    private final long chartRevision;
    private final UUID lastTransientStep;
    private final UUID dynamicStep;
    private final double startSpeed;
    private final double startPressure;
    private final double startPower;
    private final double dH;
    private final double pressure;
    private final double molarFlow;
    private final double speed;
    private final double minimumFlow;
    private final double outTemperature;
    private final double isentropicEfficiency;
    private final boolean speedSpecified;
    private final boolean useOutTemperature;
    private final boolean calculateAsCompressor;
    private final boolean powerSet;
    private final boolean checkNPSH;
    private final String pressureUnit;
    private final double npshMargin;
    private final double suctionLiquidHeight;
    private final double suctionLinePressureDrop;
    private final double dynamicSpeed;
    private final double dynamicOutletPressure;
    private final double dynamicPower;
    private final double speedRampRate;
    private final double speedTimeConstant;
    private final double outletPressureRampRate;
    private final double outletPressureTimeConstant;
    private final double powerRampRate;
    private final double tripCoastdownTimeConstant;
    private final double stoppedSpeed;
    private final boolean tripped;
    private final double lastInletTemperature;
    private final double lastInletPressure;
    private final double lastInletFlowRate;
    private final double lastOutletPressure;
    private final double lastOutTemperature;
    private final double lastSpeed;
    private final double lastMinimumFlow;
    private final double lastIsentropicEfficiency;
    private final double lastPower;
    private final double[] lastInletComposition;
    private final boolean lastUseOutTemperature;
    private final boolean lastCalculateAsCompressor;
    private final boolean lastPowerSet;
    private final boolean lastUsePumpChart;
    private final boolean lastCheckNPSH;
    private final long lastCurveRevision;

    /**
     * Saves the accepted machine state and recalculation keys without retaining live fluid references.
     *
     * @param pump pressure-controlled pump
     */
    private Snapshot(Pump pump) {
      owner = pump.getTransientStateIdentity();
      base = pump.captureBaseTransientState();
      inletId = ((Stream) pump.inStream).getTransientStateIdentity();
      outletId = ((Stream) pump.outStream).getTransientStateIdentity();
      inlet = ((Stream) pump.inStream).captureTransientState();
      outlet = ((Stream) pump.outStream).captureTransientState();
      initialized = pump.thermoSystem != null;
      EnergyPort shaft = pump.getEnergyPort("shaftPower");
      shaftId = shaft.getParticipantId();
      requestedPower = shaft.getRequestedPower();
      duty = shaft.getDuty();
      chartRevision = pump.pumpChart.getCurveRevision();
      lastTransientStep = pump.lastTransientStep;
      dynamicStep = pump.dynamicStep;
      startSpeed = pump.startSpeed;
      startPressure = pump.startPressure;
      startPower = pump.startPower;
      dH = pump.dH;
      pressure = pump.pressure;
      molarFlow = pump.molarFlow;
      speed = pump.speed;
      minimumFlow = pump.minimumFlow;
      outTemperature = pump.outTemperature;
      isentropicEfficiency = pump.isentropicEfficiency;
      speedSpecified = pump.speedSpecified;
      useOutTemperature = pump.useOutTemperature;
      calculateAsCompressor = pump.calculateAsCompressor;
      powerSet = pump.powerSet;
      checkNPSH = pump.checkNPSH;
      pressureUnit = pump.pressureUnit;
      npshMargin = pump.npshMargin;
      suctionLiquidHeight = pump.suctionLiquidHeight;
      suctionLinePressureDrop = pump.suctionLinePressureDrop;
      dynamicSpeed = pump.dynamicSpeed;
      dynamicOutletPressure = pump.dynamicOutletPressure;
      dynamicPower = pump.dynamicPower;
      speedRampRate = pump.speedRampRate;
      speedTimeConstant = pump.speedTimeConstant;
      outletPressureRampRate = pump.outletPressureRampRate;
      outletPressureTimeConstant = pump.outletPressureTimeConstant;
      powerRampRate = pump.powerRampRate;
      tripCoastdownTimeConstant = pump.tripCoastdownTimeConstant;
      stoppedSpeed = pump.stoppedSpeed;
      tripped = pump.tripped;
      lastInletTemperature = pump.lastInletTemperature;
      lastInletPressure = pump.lastInletPressure;
      lastInletFlowRate = pump.lastInletFlowRate;
      lastOutletPressure = pump.lastOutletPressure;
      lastOutTemperature = pump.lastOutTemperature;
      lastSpeed = pump.lastSpeed;
      lastMinimumFlow = pump.lastMinimumFlow;
      lastIsentropicEfficiency = pump.lastIsentropicEfficiency;
      lastPower = pump.lastPower;
      lastInletComposition = pump.lastInletComposition == null ? null : pump.lastInletComposition.clone();
      lastUseOutTemperature = pump.lastUseOutTemperature;
      lastCalculateAsCompressor = pump.lastCalculateAsCompressor;
      lastPowerSet = pump.lastPowerSet;
      lastUsePumpChart = pump.lastUsePumpChart;
      lastCheckNPSH = pump.lastCheckNPSH;
      lastCurveRevision = pump.lastCurveRevision;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    // Low-flow bypass. The threshold is interpreted in kg/hr, consistent with
    // ProcessEquipmentBaseClass.checkAndHandleLowFlow and with
    // ProcessSystem.setSectionLowFlowThreshold, so that a plant-wide low-flow
    // threshold does not silently mean something different for pumps.
    double inletMassFlow = inStream.getFlowRate("kg/hr");
    if (inletMassFlow <= 0.0 || inletMassFlow < minimumFlow) {
      thermoSystem = inStream.getThermoSystem().clone();
      thermoSystem.setPressure(pressure, pressureUnit);
      thermoSystem.init(3);
      dH = 0.0;
      if (!isSetEnergyStream()) {
        getEnergyPort("shaftPower").setDuty(0.0);
      }
      outStream.setThermoSystem(thermoSystem);
      isActive(false);
      finishRun(id);
      return;
    }
    isActive(true);

    // Check for cavitation risk if enabled
    if (checkNPSH && isCavitating()) {
      logger.warn("Pump " + getName() + " may be operating in cavitation conditions");
    }

    inStream.getThermoSystem().init(3);
    double hinn = inStream.getThermoSystem().getEnthalpy();
    double entropy = inStream.getThermoSystem().getEntropy();

    if (isSetEnergyStream()) {
      runWithSpecifiedShaftPower(hinn, id);
      return;
    }

    boolean passiveResistance = false;
    if (useOutTemperature) {
      thermoSystem = inStream.getThermoSystem().clone();
      ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);
      // thermoSystem.setTotalNumberOfMoles(molarFlow);
      thermoSystem.setTemperature(outTemperature);
      thermoSystem.setPressure(pressure, pressureUnit);
      thermoOps.TPflashForModel();
      thermoSystem.init(3);
    } else {
      if (!pumpChart.isUsePumpChart() && calculateAsCompressor) {
        SystemInterface inletSystem = inStream.getThermoSystem();
        thermoSystem = inletSystem.clone();
        thermoSystem.setPressure(pressure, pressureUnit);
        double idealWork = calculateIsentropicWork(thermoSystem, hinn, entropy, calculateVolumeCorrection(inletSystem));
        if (!powerSet) {
          // Keep the specified efficiency: recomputing it from zero ideal and shaft work gives NaN.
          requireEfficiencyFraction();
          dH = idealWork / isentropicEfficiency;
        } else {
          isentropicEfficiency = idealWork / dH;
        }
        new ThermodynamicOperations(thermoSystem).PHflash(hinn + dH, 0);
      } else if (pumpChart.isUsePumpChart()) {
        thermoSystem = inStream.getThermoSystem().clone();
        inStream.getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
        double flowRate_m3hr = inStream.getThermoSystem().getFlowRate("m3/hr");
        double densityInlet = inStream.getThermoSystem().getDensity("kg/m3");

        // Get kinematic viscosity for viscosity correction (cSt = mm²/s)
        // Dynamic viscosity (Pa·s) / density (kg/m³) × 1e6 = cSt
        double viscosity_cSt = 1.0; // Default to water-like
        try {
          thermoSystem.initPhysicalProperties();
          if (thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous")) {
            int liquidPhase = thermoSystem.hasPhaseType("oil") ? thermoSystem.getPhaseNumberOfPhase("oil")
                : thermoSystem.getPhaseNumberOfPhase("aqueous");
            double dynViscosity = thermoSystem.getPhase(liquidPhase).getPhysicalProperties().getViscosity(); // Pa·s
            double phaseDensity = thermoSystem.getPhase(liquidPhase).getDensity("kg/m3");
            viscosity_cSt = (dynViscosity / phaseDensity) * 1.0e6;
          }
        } catch (Exception e) {
          logger.debug("Could not get viscosity, using default: " + e.getMessage());
        }

        // Get head and efficiency with optional density and viscosity corrections
        double pumpHead;
        double efficiencyPercent;

        if (getPumpChart().isUseViscosityCorrection() && viscosity_cSt > 4.0) {
          // Use fully corrected values for viscous fluids
          pumpHead = getPumpChart().getFullyCorrectedHead(flowRate_m3hr, getSpeed(), densityInlet, viscosity_cSt);
          efficiencyPercent = getPumpChart().getCorrectedEfficiency(flowRate_m3hr, getSpeed(), viscosity_cSt);
          logger.debug("Using viscosity correction: ν={} cSt, Cq={}, Ch={}, Cη={}",
              String.format("%.1f", viscosity_cSt), String.format("%.3f", getPumpChart().getFlowCorrectionFactor()),
              String.format("%.3f", getPumpChart().getHeadCorrectionFactor()),
              String.format("%.3f", getPumpChart().getEfficiencyCorrectionFactor()));
        } else {
          // Only density correction (or no correction)
          pumpHead = getPumpChart().getCorrectedHead(flowRate_m3hr, getSpeed(), densityInlet);
          efficiencyPercent = getPumpChart().getEfficiency(flowRate_m3hr, getSpeed());
        }

        if (!Double.isFinite(pumpHead) || !Double.isFinite(efficiencyPercent) || efficiencyPercent <= 0.0) {
          throw new IllegalArgumentException("Pump " + getName()
              + " requires finite chart head and positive efficiency at operating flow " + flowRate_m3hr + " m3/h");
        }
        double headFactor = 1.0;
        double efficiencyFactor = 1.0;
        if (cavitationCurve != null && pumpHead > 0.0) {
          if (!pumpChart.hasNPSHCurve()) {
            throw new IllegalStateException("Cavitation correction requires a pump NPSH3 curve");
          }
          double required = pumpChart.getNPSHRequired(flowRate_m3hr, getSpeed());
          double available = getNPSHAvailable();
          if (!Double.isFinite(available) || !Double.isFinite(required) || required <= 0.0) {
            throw new IllegalStateException("Cannot determine pump NPSHa/NPSH3");
          }
          double ratio = available / required;
          headFactor = cavitationFactor(ratio, 1);
          efficiencyFactor = cavitationFactor(ratio, 2);
          pumpHead *= headFactor;
          efficiencyPercent *= efficiencyFactor;
        }
        double efficiencyDecimal = efficiencyPercent / 100.0;
        isentropicEfficiency = efficiencyPercent; // Store as percentage for consistency

        // Calculate pressure rise based on head unit
        double deltaP_Pa; // Pressure rise in Pa

        if (getPumpChart().getHeadUnit().equals("meter")) {
          // Head in meters: ΔP = ρ·g·H
          deltaP_Pa = pumpHead * densityInlet * ThermodynamicConstantsInterface.gravity;
        } else if (getPumpChart().getHeadUnit().equals("kJ/kg")) {
          // Specific energy in kJ/kg: ΔP = E·ρ
          deltaP_Pa = pumpHead * 1000.0 * densityInlet; // Convert kJ to J
        } else {
          throw new RuntimeException(new neqsim.util.exception.InvalidInputException(this, "run", "headUnit",
              "Unsupported head unit: " + getPumpChart().getHeadUnit() + ". Use 'meter' or 'kJ/kg'."));
        }

        // Set outlet pressure
        double deltaP_bar = deltaP_Pa / 1.0e5;
        thermoSystem.setPressure(inStream.getPressure() + deltaP_bar);

        // Calculate shaft power and enthalpy rise
        double volumetricFlow = thermoSystem.getFlowRate("kg/sec") / densityInlet; // m³/s
        double hydraulicPower = volumetricFlow * deltaP_Pa; // W
        passiveResistance = pumpHead < 0.0 && pumpChart.isHeadExtrapolated(flowRate_m3hr, getSpeed());
        double ratedPower = Double.NaN;
        if (!passiveResistance && !pumpChart.hasDensityCorrection()
            && !(pumpChart.isUseViscosityCorrection() && viscosity_cSt > 4.0)) {
          ratedPower = pumpChart.getShaftPower(flowRate_m3hr, getSpeed(), densityInlet);
          ratedPower *= headFactor / efficiencyFactor;
        }
        double shaftPower = Double.isNaN(ratedPower) ? hydraulicPower / efficiencyDecimal : ratedPower;
        if (!Double.isNaN(ratedPower)) {
          isentropicEfficiency = 100.0 * hydraulicPower / shaftPower;
        }
        // Beyond runout a negative extrapolated head represents a dissipative restriction.
        dH = passiveResistance ? 0.0 : shaftPower; // J/s = W

        // Flash to find outlet temperature
        ThermodynamicOperations thermoOps = new ThermodynamicOperations(getThermoSystem());
        double hout = hinn + dH;
        thermoOps.PHflash(hout, 0);
        thermoSystem.init(3);
      } else {
        // Simple pressure rise calculation without pump curve
        requireEfficiencyFraction();
        thermoSystem = inStream.getThermoSystem().clone();
        thermoSystem.setPressure(pressure, pressureUnit);

        // Calculate hydraulic power and shaft power using the inlet liquid density.
        inStream.getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
        double densityInlet = inStream.getThermoSystem().getDensity("kg/m3");
        double volumetricFlow = thermoSystem.getFlowRate("kg/sec") / densityInlet; // m³/s
        double deltaP_Pa = thermoSystem.getPressure("Pa") - inStream.getThermoSystem().getPressure("Pa");
        double hydraulicPower = volumetricFlow * deltaP_Pa; // W
        double shaftPower = hydraulicPower / isentropicEfficiency; // W
        dH = shaftPower;

        // Flash to find outlet temperature
        ThermodynamicOperations thermoOps = new ThermodynamicOperations(getThermoSystem());
        double hout = hinn + dH;
        thermoOps.PHflash(hout, 0);
        thermoSystem.init(3);
      }
    }

    // double entropy= inletStream.getThermoSystem().getEntropy();
    // thermoSystem.setPressure(pressure);
    // System.out.println("entropy inn.." + entropy);
    // thermoOps.PSflash(entropy);
    dH = passiveResistance ? 0.0 : thermoSystem.getEnthalpy() - hinn;
    getEnergyPort("shaftPower").setDuty(dH);
    outStream.setThermoSystem(thermoSystem);
    finishRun(id);

    // outStream.run(id);
  }

  /**
   * Calculate the volume that the equation of state has in excess of the volume behind the reported density.
   *
   * <p>
   * SRK and PR give a liquid volume that is too large: 32 % for water with SRK. NeqSim corrects this in the density
   * (volume translation, or a water model) but not in the enthalpy. Because dh = v dP at constant entropy, the pump
   * work from enthalpies contains the uncorrected volume. The difference returned here is used to remove it.
   * </p>
   *
   * @param inletSystem inlet system, initialized at its pressure and temperature
   * @return equation of state volume minus corrected volume for the total flow, in m3 (per second for a stream), or
   * zero when no valid density is available
   */
  private double calculateVolumeCorrection(SystemInterface inletSystem) {
    // A clone keeps the inlet free of physical property objects, which would slow down each copy in the flashes.
    SystemInterface system = inletSystem.clone();
    system.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    double massFlow = system.getFlowRate("kg/sec");
    double correctedVolume = massFlow / system.getDensity("kg/m3");
    double phaseVolume = 0.0;
    double phaseMass = 0.0;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      PhaseInterface phase = system.getPhase(i);
      // Phase molar volume is in 1e-5 m3/mol
      phaseVolume += phase.getNumberOfMolesInPhase() * phase.getMolarVolume() * 1.0e-5;
      phaseMass += phase.getNumberOfMolesInPhase() * phase.getMolarMass();
    }
    // Volume per mass is used because the phase amounts of a feed that is not flashed yet do not add up to the total
    double equationOfStateVolume = massFlow * phaseVolume / phaseMass;
    double correction = equationOfStateVolume - correctedVolume;
    if (!Double.isFinite(correction) || correctedVolume <= 0.0) {
      logger.warn("Pump {}: no valid inlet density, so the power uses the uncorrected volume of the equation of state",
          getName());
      return 0.0;
    }
    return correction;
  }

  /**
   * Calculate the ideal (isentropic) work from the inlet to the pressure of an outlet system.
   *
   * <p>
   * The enthalpy rise at constant entropy is the integral of v dP with the volume of the equation of state. A volume
   * translation moves v by a constant, so the work with the corrected volume is the enthalpy rise minus the volume
   * difference times the pressure rise. The compressibility of the fluid is kept, which matters for light liquids such
   * as ethane and CO2. The result is unchanged for models without a volume correction.
   * </p>
   *
   * @param outletSystem clone of the inlet system with the outlet pressure set; holds the isentropic state on return
   * @param inletEnthalpy total inlet enthalpy in J
   * @param inletEntropy total inlet entropy in J/K
   * @param volumeCorrection value from {@link #calculateVolumeCorrection(SystemInterface)} in m3
   * @return ideal work for the total flow in W
   */
  private double calculateIsentropicWork(SystemInterface outletSystem, double inletEnthalpy, double inletEntropy,
      double volumeCorrection) {
    double pressureRise = outletSystem.getPressure("Pa") - inStream.getThermoSystem().getPressure("Pa");
    new ThermodynamicOperations(outletSystem).PSflash(inletEntropy);
    return outletSystem.getEnthalpy() - inletEnthalpy - volumeCorrection * pressureRise;
  }

  /**
   * Find the pressure rise that uses a given ideal work, so that a pump with a given power and a pump with a given
   * outlet pressure agree.
   *
   * <p>
   * For a liquid the work is almost proportional to the pressure rise. Each step therefore scales the pressure rise
   * with wanted work over calculated work, which converges in a few steps. With gas at the inlet, or when the density
   * calculation is selected, the estimate from the inlet density is returned.
   * </p>
   *
   * @param idealWork ideal work in W, positive
   * @param estimate pressure rise from the inlet density in Pa
   * @return pressure rise in Pa
   */
  private double calculatePressureRise(double idealWork, double estimate) {
    SystemInterface inletSystem = inStream.getThermoSystem();
    if (!calculateAsCompressor || getInletGasVolumeFraction() > 0.0) {
      return estimate;
    }
    double inletPressure = inletSystem.getPressure("Pa");
    double inletEnthalpy = inletSystem.getEnthalpy();
    double inletEntropy = inletSystem.getEntropy();
    double volumeCorrection = calculateVolumeCorrection(inletSystem);
    double pressureRise = estimate;
    for (int i = 0; i < MAX_PRESSURE_ITERATIONS; i++) {
      SystemInterface outletSystem = inletSystem.clone();
      outletSystem.setPressure(inletPressure + pressureRise, "Pa");
      double ratio = idealWork / calculateIsentropicWork(outletSystem, inletEnthalpy, inletEntropy, volumeCorrection);
      if (!Double.isFinite(ratio) || ratio <= 0.0) {
        break;
      }
      pressureRise *= ratio;
      if (Math.abs(ratio - 1.0) < IDEAL_WORK_TOLERANCE) {
        return pressureRise;
      }
    }
    logger.warn("Pump {}: outlet pressure from shaft power did not converge, inlet density is used", getName());
    return estimate;
  }

  /**
   * Check that the efficiency can be used as a divisor for shaft power. A percentage would give a power that is 100
   * times too low.
   *
   * @throws IllegalArgumentException if the efficiency is not above 0 and at most 1
   */
  private void requireEfficiencyFraction() {
    if (!(isentropicEfficiency > 0.0 && isentropicEfficiency <= 1.0)) {
      throw new IllegalArgumentException("Pump " + getName() + ": isentropic efficiency " + isentropicEfficiency
          + " must be above 0 and at most 1. Efficiency is a fraction, use 0.75 for 75 %.");
    }
  }

  /**
   * Calculate the volume fraction of gas at the pump inlet. A dense supercritical fluid can be labelled as gas although
   * a pump can handle it, so only a phase lighter than 250 kg/m3 counts.
   *
   * @return gas volume divided by total volume at inlet conditions, from 0 to 1
   */
  public double getInletGasVolumeFraction() {
    final double densePhaseLimit = 250.0;
    SystemInterface system = inStream.getThermoSystem();
    double gasVolume = 0.0;
    double totalVolume = 0.0;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      PhaseInterface phase = system.getPhase(i);
      double volume = phase.getNumberOfMolesInPhase() * phase.getMolarVolume();
      totalVolume += volume;
      // kg/mol divided by 1e-5 m3/mol
      double density = phase.getMolarMass() / phase.getMolarVolume() * 1.0e5;
      if (phase.getType() == PhaseType.GAS && density < densePhaseLimit) {
        gasVolume += volume;
      }
    }
    return totalVolume > 0.0 ? gasVolume / totalVolume : 0.0;
  }

  /**
   * Calculates outlet pressure and state from a connected shaft-power specification.
   *
   * @param inletEnthalpy total inlet enthalpy in J
   * @param id calculation identifier
   * @throws IllegalArgumentException if power, efficiency, density, or flow is not positive
   */
  private void runWithSpecifiedShaftPower(double inletEnthalpy, UUID id) {
    double shaftPower = getEnergyPort("shaftPower").getPowerMagnitude();
    double efficiency = isentropicEfficiency > 1.0 ? isentropicEfficiency / 100.0 : isentropicEfficiency;
    if (!Double.isFinite(shaftPower) || shaftPower <= 0.0) {
      throw new IllegalArgumentException(
          "Connected shaft power for pump " + getName() + " must be finite and positive");
    }
    if (!Double.isFinite(efficiency) || efficiency <= 0.0 || efficiency > 1.0) {
      throw new IllegalArgumentException("Isentropic efficiency for pump " + getName() + " must be in (0, 1]");
    }

    inStream.getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    double densityInlet = inStream.getThermoSystem().getDensity("kg/m3");
    double volumetricFlow = inStream.getThermoSystem().getFlowRate("kg/sec") / densityInlet;
    if (!Double.isFinite(densityInlet) || densityInlet <= 0.0 || !Double.isFinite(volumetricFlow)
        || volumetricFlow <= 0.0) {
      throw new IllegalArgumentException("Pump " + getName() + " requires positive inlet density and volumetric flow");
    }

    double hydraulicPower = shaftPower * efficiency;
    double deltaPressure = calculatePressureRise(hydraulicPower, hydraulicPower / volumetricFlow);
    thermoSystem = inStream.getThermoSystem().clone();
    thermoSystem.setPressure(inStream.getThermoSystem().getPressure("Pa") + deltaPressure, "Pa");
    pressure = thermoSystem.getPressure(pressureUnit);

    ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);
    dH = shaftPower;
    thermoOps.PHflash(inletEnthalpy + dH, 0);
    thermoSystem.init(3);
    outStream.setThermoSystem(thermoSystem);
    if (getEnergyPort("shaftPower").getEnergyStream() instanceof EnergyBus) {
      getEnergyPort("shaftPower").setDuty(dH);
    }
    finishRun(id);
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

    thermoSystem.initPhysicalProperties();
    String[][] table = new String[50][5];
    String[] names = {"", "Phase 1", "Phase 2", "Phase 3", "Unit"};
    table[0][0] = "";
    table[0][1] = "";
    table[0][2] = "";
    table[0][3] = "";
    StringBuffer buf = new StringBuffer();
    FieldPosition test = new FieldPosition(0);

    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      for (int j = 0; j < thermoSystem.getPhases()[0].getNumberOfComponents(); j++) {
        table[j + 1][0] = thermoSystem.getPhases()[0].getComponent(j).getName();
        buf = new StringBuffer();
        table[j + 1][i + 1] = nf.format(thermoSystem.getPhases()[i].getComponent(j).getx(), buf, test).toString();
        table[j + 1][4] = "[-]";
      }
      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 2][0] = "Density";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 2][i + 1] = nf
          .format(thermoSystem.getPhases()[i].getPhysicalProperties().getDensity(), buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 2][4] = "[kg/m^3]";

      // Double.longValue(thermoSystem.getPhases()[i].getBeta());
      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 3][0] = "PhaseFraction";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 3][i + 1] = nf
          .format(thermoSystem.getPhases()[i].getBeta(), buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 3][4] = "[-]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 4][0] = "MolarMass";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 4][i + 1] = nf
          .format(thermoSystem.getPhases()[i].getMolarMass() * 1000, buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 4][4] = "[kg/kmol]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 5][0] = "Cp";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 5][i + 1] = nf
          .format((thermoSystem.getPhases()[i].getCp() / thermoSystem.getPhases()[i].getNumberOfMolesInPhase() * 1.0
              / thermoSystem.getPhases()[i].getMolarMass() * 1000), buf, test)
          .toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 5][4] = "[kJ/kg*K]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 7][0] = "Viscosity";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 7][i + 1] = nf
          .format((thermoSystem.getPhases()[i].getPhysicalProperties().getViscosity()), buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 7][4] = "[kg/m*sec]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 8][0] = "Conductivity";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 8][i + 1] = nf
          .format(thermoSystem.getPhases()[i].getPhysicalProperties().getConductivity(), buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 8][4] = "[W/m*K]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 10][0] = "Pressure";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 10][i + 1] = Double
          .toString(thermoSystem.getPhases()[i].getPressure());
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 10][4] = "[bar]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 11][0] = "Temperature";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 11][i + 1] = Double
          .toString(thermoSystem.getPhases()[i].getTemperature());
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 11][4] = "[K]";
      Double.toString(thermoSystem.getPhases()[i].getTemperature());

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 13][0] = "Stream";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 13][i + 1] = name;
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 13][4] = "-";
    }

    JTable Jtab = new JTable(table, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.pack();
    dialog.setVisible(true);
  }

  /**
   * Getter for the field <code>molarFlow</code>.
   *
   * @return a double
   */
  public double getMolarFlow() {
    return molarFlow;
  }

  /**
   * Setter for the field <code>molarFlow</code>.
   *
   * @param molarFlow a double
   */
  public void setMolarFlow(double molarFlow) {
    this.molarFlow = molarFlow;
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return thermoSystem;
  }

  /**
   * Getter for the field <code>isentropicEfficiency</code>.
   *
   * @return the isentropicEfficiency
   */
  public double getIsentropicEfficiency() {
    return isentropicEfficiency;
  }

  /**
   * Set the isentropic efficiency used with a given outlet pressure or shaft power.
   *
   * @param isentropicEfficiency efficiency as a fraction above 0 and at most 1, for example 0.75. With a given outlet
   * pressure the run stops with an error for any other value.
   */
  public void setIsentropicEfficiency(double isentropicEfficiency) {
    this.isentropicEfficiency = isentropicEfficiency;
  }

  /**
   * Getter for the field <code>outTemperature</code>.
   *
   * @return a double
   */
  public double getOutTemperature() {
    if (useOutTemperature) {
      return outTemperature;
    } else {
      return getThermoSystem().getTemperature();
    }
  }

  /**
   * Set the outlet temperature of the pump in Kelvin.
   *
   * <p>
   * When set, the pump skips the isentropic or pump-curve calculation and instead performs a TP flash at this
   * temperature and the outlet pressure. Power is back-calculated from the enthalpy difference between inlet and
   * outlet.
   * </p>
   *
   * @param outTemperature outlet temperature in Kelvin
   */
  @Override
  public void setOutletTemperature(double outTemperature) {
    useOutTemperature = true;
    this.outTemperature = outTemperature;
  }

  /**
   * Set the outlet temperature of the pump with unit specification.
   *
   * <p>
   * When set, the pump skips the isentropic or pump-curve calculation and instead performs a TP flash at this
   * temperature and the outlet pressure. Power is back-calculated from the enthalpy difference between inlet and
   * outlet. Supported units: "K" (Kelvin), "C" (Celsius), "F" (Fahrenheit), "R" (Rankine).
   * </p>
   *
   * @param temperature outlet temperature value
   * @param unit temperature unit ("K", "C", "F", or "R"), case-insensitive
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

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    return outStream.getThermoSystem().getEntropy(unit) - inStream.getThermoSystem().getEntropy(unit);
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
  public void setOutletPressure(double pressure) {
    this.pressure = pressure;
  }

  /**
   * Setter for the field <code>pressure</code>.
   *
   * @param pressure a double
   * @param unit a {@link java.lang.String} object
   */
  @Override
  public void setOutletPressure(double pressure, String unit) {
    setOutletPressure(pressure);
    pressureUnit = unit;
  }

  /**
   * Setter for the field <code>speed</code>.
   *
   * @param speed a double
   */
  public void setSpeed(double speed) {
    this.speed = speed;
    speedSpecified = true;
  }

  /**
   * Checks for a speed provided by the process model.
   *
   * @return true for a specified, controlled or chart-based speed
   */
  public boolean hasDesignSpeedBasis() {
    return speedSpecified || speed != 1000.0 || hasController || (pumpChart != null && pumpChart.isUsePumpChart());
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
   * Gets the actual transient shaft speed used by {@link #runTransient(double, UUID)}.
   *
   * @return dynamic shaft speed in rpm
   */
  public double getDynamicSpeed() {
    return Double.isFinite(dynamicSpeed) ? dynamicSpeed : speed;
  }

  /**
   * Sets the actual transient shaft speed initial condition.
   *
   * @param dynamicSpeed dynamic shaft speed in rpm
   */
  public void setDynamicSpeed(double dynamicSpeed) {
    this.dynamicSpeed = Math.max(0.0, dynamicSpeed);
  }

  /**
   * Gets the delivered pressure in chart mode or the transient pressure setpoint in pressure mode.
   *
   * @return dynamic outlet pressure in the configured pressure unit
   */
  public double getDynamicOutletPressure() {
    return Double.isFinite(dynamicOutletPressure) ? dynamicOutletPressure : pressure;
  }

  /**
   * Sets the actual transient outlet-pressure initial condition.
   *
   * @param dynamicOutletPressure dynamic outlet pressure in the configured pressure unit
   */
  public void setDynamicOutletPressure(double dynamicOutletPressure) {
    this.dynamicOutletPressure = dynamicOutletPressure;
  }

  /**
   * Gets the dynamic driver-load state.
   *
   * @return dynamic shaft power in W
   */
  public double getDynamicPower() {
    return dynamicPower;
  }

  /**
   * Gets the dynamic driver-load state in a requested unit.
   *
   * @param unit power unit string
   * @return dynamic shaft power in the requested unit
   */
  public double getDynamicPower(String unit) {
    neqsim.util.unit.PowerUnit powerUnit = new neqsim.util.unit.PowerUnit(dynamicPower, "W");
    return powerUnit.getValue(unit);
  }

  /**
   * Sets the dynamic driver-load initial condition.
   *
   * @param dynamicPower dynamic shaft power in W
   */
  public void setDynamicPower(double dynamicPower) {
    this.dynamicPower = Math.max(0.0, dynamicPower);
  }

  /**
   * Sets the maximum shaft-speed ramp rate.
   *
   * @param speedRampRate maximum speed change rate in rpm/s
   */
  public void setSpeedRampRate(double speedRampRate) {
    this.speedRampRate = speedRampRate;
  }

  /**
   * Gets the maximum shaft-speed ramp rate.
   *
   * @return maximum speed change rate in rpm/s
   */
  public double getSpeedRampRate() {
    return speedRampRate;
  }

  /**
   * Sets the shaft-speed first-order time constant.
   *
   * @param speedTimeConstant time constant in seconds
   */
  public void setSpeedTimeConstant(double speedTimeConstant) {
    this.speedTimeConstant = Math.max(0.0, speedTimeConstant);
  }

  /**
   * Gets the shaft-speed first-order time constant.
   *
   * @return time constant in seconds
   */
  public double getSpeedTimeConstant() {
    return speedTimeConstant;
  }

  /**
   * Sets the outlet-pressure setpoint ramp rate.
   *
   * @param outletPressureRampRate maximum pressure change rate in configured pressure units per second
   */
  public void setOutletPressureRampRate(double outletPressureRampRate) {
    this.outletPressureRampRate = outletPressureRampRate;
  }

  /**
   * Gets the outlet-pressure setpoint ramp rate.
   *
   * @return maximum pressure change rate in configured pressure units per second
   */
  public double getOutletPressureRampRate() {
    return outletPressureRampRate;
  }

  /**
   * Sets the outlet-pressure setpoint first-order time constant.
   *
   * @param outletPressureTimeConstant time constant in seconds
   */
  public void setOutletPressureTimeConstant(double outletPressureTimeConstant) {
    this.outletPressureTimeConstant = Math.max(0.0, outletPressureTimeConstant);
  }

  /**
   * Gets the outlet-pressure setpoint first-order time constant.
   *
   * @return time constant in seconds
   */
  public double getOutletPressureTimeConstant() {
    return outletPressureTimeConstant;
  }

  /**
   * Sets the dynamic driver-load ramp rate.
   *
   * @param powerRampRate maximum power change rate in W/s
   */
  public void setPowerRampRate(double powerRampRate) {
    this.powerRampRate = powerRampRate;
  }

  /**
   * Gets the dynamic driver-load ramp rate.
   *
   * @return maximum power change rate in W/s
   */
  public double getPowerRampRate() {
    return powerRampRate;
  }

  /**
   * Sets the trip coastdown time constant.
   *
   * @param tripCoastdownTimeConstant coastdown time constant in seconds
   */
  public void setTripCoastdownTimeConstant(double tripCoastdownTimeConstant) {
    this.tripCoastdownTimeConstant = Math.max(0.0, tripCoastdownTimeConstant);
  }

  /**
   * Gets the trip coastdown time constant.
   *
   * @return coastdown time constant in seconds
   */
  public double getTripCoastdownTimeConstant() {
    return tripCoastdownTimeConstant;
  }

  /**
   * Sets the minimum shaft speed treated as stopped.
   *
   * @param stoppedSpeed stopped-speed threshold in rpm
   */
  public void setStoppedSpeed(double stoppedSpeed) {
    this.stoppedSpeed = Math.max(0.0, stoppedSpeed);
  }

  /**
   * Gets the minimum shaft speed treated as stopped.
   *
   * @return stopped-speed threshold in rpm
   */
  public double getStoppedSpeed() {
    return stoppedSpeed;
  }

  /**
   * Trips the pump driver so transient calculations coast the shaft toward zero speed.
   */
  public void trip() {
    tripped = true;
  }

  /**
   * Restarts the pump driver so transient calculations ramp toward the configured speed target.
   */
  public void restart() {
    tripped = false;
  }

  /**
   * Checks whether the pump driver is tripped.
   *
   * @return true if the pump is tripped
   */
  public boolean isTripped() {
    return tripped;
  }

  /**
   * Resets transient state so the next transient run reinitializes from steady-state setpoints.
   */
  public void resetDynamicState() {
    dynamicStep = null;
    dynamicSpeed = Double.NaN;
    dynamicOutletPressure = Double.NaN;
    dynamicPower = 0.0;
    tripped = false;
  }

  /**
   * Check whether the active run specification takes the pressure rise from the pump chart.
   *
   * @return true for chart operation without an overriding temperature or connected shaft-power specification
   */
  public boolean usesChartForPressureRise() {
    return pumpChart.isUsePumpChart() && !useOutTemperature && !isSetEnergyStream();
  }

  /**
   * Getter for the field <code>pumpChart</code>.
   *
   * @return a {@link neqsim.process.equipment.pump.PumpChart} object
   */
  public PumpChartInterface getPumpChart() {
    return pumpChart;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new PumpResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    PumpResponse res = new PumpResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  /** {@inheritDoc} */
  @Override
  public void setPumpChartType(String type) {
    lastInletComposition = null;
    if (type.equals("simple") || type.equals("fan law")) {
      pumpChart = new PumpChart();
    } else if (type.equals("interpolate and extrapolate")) {
      pumpChart = new PumpChartAlternativeMapLookupExtrapolate();
    } else {
      pumpChart = new PumpChart();
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getMinimumFlow() {
    return minimumFlow;
  }

  /** {@inheritDoc} */
  @Override
  public void setMinimumFlow(double minimumFlow) {
    this.minimumFlow = minimumFlow;
    super.setMinimumFlow(minimumFlow);
  }

  /**
   * Applies measured relative head and efficiency to positive chart head. Each row contains NPSHa/NPSH3, head divided
   * by unaffected head and efficiency divided by unaffected efficiency. Include a row {1, 0.97, measured efficiency
   * fraction} for the three percent head drop. Interpolation is linear and values below the first ratio are held at
   * that endpoint. The final row restores full performance. This quasi-steady model is independent of the alarm margin
   * and requires a chart with NPSH3 data.
   *
   * @param rows increasing nonnegative ratios with nondecreasing factors in (0, 1], or null to disable
   */
  public void setCavitationCurve(double[][] rows) {
    if (rows != null) {
      double[][] copy = new double[rows.length][];
      double[] previous = {-1.0, 0.0, 0.0};
      for (int i = 0; i < rows.length; i++) {
        double[] row = rows[i];
        if (row == null || row.length != 3 || !Double.isFinite(row[0]) || row[0] < 0.0 || row[0] <= previous[0]) {
          throw new IllegalArgumentException("Expected increasing NPSH ratios and two factors per row");
        }
        for (int j = 1; j <= 2; j++) {
          if (!(row[j] > 0.0 && row[j] <= 1.0 && row[j] >= previous[j])) {
            throw new IllegalArgumentException("Expected nondecreasing cavitation factors in (0, 1]");
          }
        }
        copy[i] = row.clone();
        previous = copy[i];
      }
      if (rows.length < 2 || previous[1] != 1.0 || previous[2] != 1.0) {
        throw new IllegalArgumentException("Provide at least two rows ending at full performance");
      }
      cavitationCurve = copy;
    } else {
      cavitationCurve = null;
    }
    lastInletComposition = null;
  }

  /**
   * Interpolates the configured performance curve with constant endpoint extension.
   *
   * @param ratio available head divided by NPSH3
   * @param column one for head or two for efficiency
   * @return fraction of unaffected performance
   */
  private double cavitationFactor(double ratio, int column) {
    double[] left = cavitationCurve[0];
    if (ratio <= left[0]) {
      return left[column];
    }
    for (int i = 1; i < cavitationCurve.length; i++) {
      double[] right = cavitationCurve[i];
      if (ratio <= right[0]) {
        double fraction = (ratio - left[0]) / (right[0] - left[0]);
        return left[column] + fraction * (right[column] - left[column]);
      }
      left = right;
    }
    return 1.0;
  }

  /**
   * Calculates the bubble pressure on an isolated copy of the inlet at its current temperature.
   *
   * @return inlet vapour pressure in bara, or NaN when unavailable
   */
  public double calculateInletVaporPressureBara() {
    try {
      SystemInterface liquid = inStream.getThermoSystem().clone();
      new ThermodynamicOperations(liquid).bubblePointPressureFlash(false);
      double bubblePressure = liquid.getPressure("bara");
      return Double.isFinite(bubblePressure) && bubblePressure > 0.0 ? bubblePressure : Double.NaN;
    } catch (Exception e) {
      logger.warn("Could not calculate vapor pressure for NPSH calculation: {}", e.getMessage());
      return Double.NaN;
    }
  }

  /**
   * Calculate the Net Positive Suction Head Available (NPSHa) at the pump inlet.
   *
   * <p>
   * NPSHa represents the absolute pressure head available at the pump suction above the fluid vapor pressure. It must
   * exceed the pump's NPSHr to avoid cavitation.
   * </p>
   *
   * <p>
   * Formula: NPSHa = (P_suction - P_vapor - dP_line) / (ρ·g) + v²/(2·g) + z, with the liquid height z from
   * {@link #setSuctionLiquidHeight(double)} and the line loss from {@link #setSuctionLinePressureDrop(double)}. Both
   * are zero when they are not given.
   * </p>
   *
   * @return NPSHa in meters
   */
  @Override
  public double getNPSHAvailable() {
    try {
      inStream.getThermoSystem().init(3);
      double pressureSuction = inStream.getPressure("Pa");
      double pressureVapor = calculateInletVaporPressureBara() * 1.0e5;
      double density = inStream.getThermoSystem().getDensity("kg/m3");

      // Calculate velocity from flow rate and pipe diameter if available
      // For conservative estimate, assume low velocity contribution
      double velocity = 0.0; // m/s - velocity head contribution typically small

      // NPSH_a = (P_suction - P_vapor)/(ρ·g) + v²/(2·g) + z - suction line loss
      double npsha = (pressureSuction - pressureVapor - suctionLinePressureDrop * 1.0e5)
          / (density * ThermodynamicConstantsInterface.gravity)
          + (velocity * velocity) / (2.0 * ThermodynamicConstantsInterface.gravity) + suctionLiquidHeight;

      return npsha;
    } catch (Exception e) {
      logger.error("Error calculating NPSH available: {}", e.getMessage());
      return Double.NaN;
    }
  }

  /**
   * Get the required Net Positive Suction Head (NPSHr) for the pump at current operating conditions.
   *
   * <p>
   * If a pump chart with NPSH curve is available, uses manufacturer data. Otherwise returns a conservative estimate
   * based on pump type and flow rate.
   * </p>
   *
   * @return NPSHr in meters
   */
  @Override
  public double getNPSHRequired() {
    // Try to get NPSH from pump chart if available
    if (pumpChart != null && pumpChart.isUsePumpChart() && pumpChart.hasNPSHCurve()) {
      try {
        double flowRate = inStream.getFlowRate("m3/hr");
        double npshFromChart = pumpChart.getNPSHRequired(flowRate,
            getCalculateSteadyState() ? speed : getDynamicSpeed());
        if (npshFromChart > 0.0) {
          return npshFromChart;
        }
      } catch (Exception e) {
        logger.warn("Error reading NPSH from pump chart: " + e.getMessage() + ". Using estimated value.");
      }
    }

    // Fallback: Conservative estimate based on pump flow rate
    // Typical values: 2-10 m for centrifugal pumps
    double flowRate = inStream.getFlowRate("m3/hr");
    if (flowRate < 10) {
      return 2.0; // Low flow pumps
    } else if (flowRate < 100) {
      return 5.0; // Medium flow pumps
    } else {
      return 8.0; // High flow pumps
    }
  }

  /**
   * Check if the pump is at risk of cavitation based on NPSH criteria.
   *
   * <p>
   * Cavitation occurs when NPSHa &lt; NPSHr, causing vapor bubbles to form and collapse, potentially damaging the pump.
   * </p>
   *
   * @return true if cavitation risk exists (NPSHa &lt; npshMargin * NPSHr)
   */
  @Override
  public boolean isCavitating() {
    if (!checkNPSH) {
      return false;
    }
    double npsha = getNPSHAvailable();
    double npshr = getNPSHRequired();
    if (!Double.isFinite(npsha) || !Double.isFinite(npshr) || npshr <= 0.0) {
      logger.warn("Pump {} NPSH status is unknown because NPSHa or NPSHr is unavailable", getName());
      return true;
    }
    boolean cavitating = npsha < (npshMargin * npshr);
    if (cavitating) {
      logger.warn("Pump " + getName() + " cavitation risk: NPSHa=" + String.format("%.2f", npsha) + " m < "
          + String.format("%.2f", npshMargin) + " × NPSHr=" + String.format("%.2f", npshr) + " m");
    }
    return cavitating;
  }

  /**
   * Describes a cavitation risk for reports.
   *
   * @return message with available and required NPSH, or null when there is no risk or {@code checkNPSH} is off
   */
  public String getCavitationMessage() {
    return isCavitating() ? getSuctionMarginMessage() : null;
  }

  /**
   * Describes a suction head that is too small or unknown, also when {@code checkNPSH} is off.
   *
   * <p>
   * The margin is NPSHa - {@code npshMargin} x NPSHr, the same number as in the operating report. Each NPSHa costs one
   * bubble point flash, so both values are calculated once and used for the decision and for the text.
   * </p>
   *
   * @return message with available and required NPSH and the shortage, or null when the suction head is sufficient
   */
  public String getSuctionMarginMessage() {
    double available = getNPSHAvailable();
    double required = getNPSHRequired();
    double margin = available - npshMargin * required;
    if (!Double.isFinite(margin) || required <= 0.0 || npshMargin <= 0.0) {
      return "Pump '" + getName() + "': the suction margin is unknown, because the available NPSH, the required NPSH "
          + "or the margin factor has no usable value. Check the vapour pressure of the inlet and NPSHMargin.";
    }
    if (margin >= 0.0) {
      return null;
    }
    boolean curve = pumpChart != null && pumpChart.isUsePumpChart() && pumpChart.hasNPSHCurve();
    // Without a height, a pump under a separator always looks short. Say which input is missing.
    String height = suctionLiquidHeight == 0.0
        ? " The height of the liquid level above the pump is not given. Give suctionLiquidHeight in m."
        : "";
    return String.format(java.util.Locale.ROOT,
        "Pump '%s': NPSH available %.1f m, required %.1f m (%s) with margin %.2g, which is %.2f m short.%s Raise the "
            + "vessel, cool the liquid or choose another pump.",
        getName(), available, required, curve ? "from the pump curve" : "estimate", npshMargin, -margin, height);
  }

  /**
   * Checks whether the inlet liquid starts to boil at a slightly lower pressure.
   *
   * @return true when 1 % lower pressure gives gas
   */
  public boolean isInletAtBoilingPoint() {
    SystemInterface liquid = inStream.getThermoSystem().clone();
    if (liquid.getNumberOfPhases() > 1 && liquid.hasPhaseType("gas")) {
      return false;
    }
    liquid.setPressure(0.99 * liquid.getPressure("bara"), "bara");
    new ThermodynamicOperations(liquid).TPflash();
    return liquid.hasPhaseType("gas");
  }

  /**
   * Sets the height of the liquid level above the pump, which gives suction head.
   *
   * @param height height in m, negative when the level is below the pump
   */
  public void setSuctionLiquidHeight(double height) {
    if (!Double.isFinite(height)) {
      throw new IllegalArgumentException("suctionLiquidHeight must be a number in m, got " + height);
    }
    this.suctionLiquidHeight = height;
    lastInletComposition = null;
  }

  /**
   * Gets the height of the liquid level above the pump.
   *
   * @return height in m
   */
  public double getSuctionLiquidHeight() {
    return suctionLiquidHeight;
  }

  /**
   * Sets the pressure drop in the suction line. It is only used for the available NPSH, not for the pump power.
   *
   * @param pressureDrop pressure drop in bar, zero or more
   */
  public void setSuctionLinePressureDrop(double pressureDrop) {
    if (!(pressureDrop >= 0.0) || Double.isInfinite(pressureDrop)) {
      throw new IllegalArgumentException("suctionLinePressureDrop must be zero or more bar, got " + pressureDrop);
    }
    this.suctionLinePressureDrop = pressureDrop;
    lastInletComposition = null;
  }

  /**
   * Gets the pressure drop in the suction line.
   *
   * @return pressure drop in bar
   */
  public double getSuctionLinePressureDrop() {
    return suctionLinePressureDrop;
  }

  /**
   * Enable or disable NPSH checking during pump operation.
   *
   * @param checkNPSH true to enable NPSH checking
   */
  @Override
  public void setCheckNPSH(boolean checkNPSH) {
    this.checkNPSH = checkNPSH;
  }

  /**
   * Get whether NPSH checking is enabled.
   *
   * @return true if NPSH checking is enabled
   */
  public boolean isCheckNPSH() {
    return checkNPSH;
  }

  /**
   * Set the NPSH safety margin. NPSHa must be greater than npshMargin × NPSHr.
   *
   * @param npshMargin safety margin factor (typically 1.1 to 1.5)
   */
  public void setNPSHMargin(double npshMargin) {
    this.npshMargin = npshMargin;
  }

  /**
   * Get the NPSH safety margin factor.
   *
   * @return NPSH margin factor
   */
  public double getNPSHMargin() {
    return npshMargin;
  }

  // ============================================================================
  // AutoSizeable Implementation
  // ============================================================================

  /** Flag indicating if pump has been auto-sized. */
  private boolean autoSized = false;

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    if (inStream == null) {
      throw new IllegalStateException("Inlet stream must be connected before auto-sizing pump");
    }

    // Run the inlet stream to get current conditions
    inStream.run();
    inStream.getThermoSystem().initPhysicalProperties();

    // Get flow rate and conditions
    double volumeFlow = inStream.getFlowRate("m3/hr");
    inStream.getFlowRate("kg/hr");

    // Calculate design flow with safety factor
    double designVolumeFlow = volumeFlow * safetyFactor;

    // Set mechanical design parameters
    if (mechanicalDesign != null) {
      mechanicalDesign.setMaxDesignVolumeFlow(designVolumeFlow);

      // Calculate design power based on current operating point with safety
      if (dH > 0) {
        double designPower = dH * safetyFactor * safetyFactor; // Power scales with flow squared
        mechanicalDesign.setMaxDesignPower(designPower);
      }
    }

    // Update capacity constraints with new design values
    initializeCapacityConstraints();
    // Enable the limits that sizing gave a design value. NPSH margin stays opt-in.
    getCapacityConstraints().get("power").setEnabled(mechanicalDesign != null && mechanicalDesign.maxDesignPower > 0.0);
    getCapacityConstraints().get("flowRate")
        .setEnabled(mechanicalDesign != null && mechanicalDesign.maxDesignVolumeFlow > 0.0);

    autoSized = true;
    logger.info("Pump '{}' auto-sized: Design flow = {} m3/hr, Safety factor = {}", getName(), designVolumeFlow,
        safetyFactor);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize() {
    autoSize(1.2); // Default 20% margin
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(String companyStandard, String trDocument) {
    // Set company standard on mechanical design
    if (mechanicalDesign != null) {
      mechanicalDesign.setCompanySpecificDesignStandards(companyStandard);
      mechanicalDesign.readDesignSpecifications();
    }

    // Use company-specific safety factor if available, otherwise default
    double safetyFactor = 1.2;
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
    StringBuilder sb = new StringBuilder();
    sb.append("=== Pump Auto-Sizing Report ===\n");
    sb.append("Equipment: ").append(getName()).append("\n");
    sb.append("Auto-sized: ").append(autoSized).append("\n");

    if (inStream != null) {
      sb.append("\n--- Design Basis ---\n");
      sb.append("Flow Rate: ").append(String.format("%.2f m3/hr", inStream.getFlowRate("m3/hr"))).append("\n");
      sb.append("Mass Flow: ").append(String.format("%.2f kg/hr", inStream.getFlowRate("kg/hr"))).append("\n");
      sb.append("Inlet Pressure: ").append(String.format("%.2f bara", inStream.getPressure("bara"))).append("\n");
      sb.append("Outlet Pressure: ").append(String.format("%.2f bara", pressure)).append("\n");
    }

    sb.append("\n--- Operating Parameters ---\n");
    sb.append("Power: ").append(String.format("%.2f kW", getPower("kW"))).append("\n");
    sb.append("Isentropic Efficiency: ").append(String.format("%.1f%%", isentropicEfficiency * 100)).append("\n");
    sb.append("Speed: ").append(String.format("%.0f RPM", speed)).append("\n");

    if (mechanicalDesign != null) {
      sb.append("\n--- Design Limits ---\n");
      if (mechanicalDesign.isRatedSpeedEstimated()) {
        sb.append("Estimated rated speed: ").append(String.format("%.0f RPM", mechanicalDesign.getRatedSpeed()))
            .append("\n");
      }
      sb.append("Max Design Power: ").append(String.format("%.2f kW", mechanicalDesign.maxDesignPower / 1000.0))
          .append("\n");
      sb.append("Max Design Flow: ").append(String.format("%.2f m3/hr", mechanicalDesign.getMaxDesignVolumeFlow()))
          .append("\n");
    }

    if (checkNPSH) {
      sb.append("\n--- NPSH Analysis ---\n");
      sb.append("NPSHa: ").append(String.format("%.2f m", getNPSHAvailable())).append("\n");
      sb.append("NPSHr: ").append(String.format("%.2f m", getNPSHRequired())).append("\n");
      sb.append("NPSH Margin: ").append(String.format("%.2f", npshMargin)).append("\n");
      sb.append("Cavitation Risk: ").append(isCavitating() ? "YES" : "No").append("\n");
    }

    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReportJson() {
    java.util.Map<String, Object> report = new java.util.LinkedHashMap<>();
    report.put("equipmentName", getName());
    report.put("equipmentType", "Pump");
    report.put("autoSized", autoSized);

    if (inStream != null) {
      java.util.Map<String, Object> designBasis = new java.util.LinkedHashMap<>();
      designBasis.put("volumeFlow_m3hr", inStream.getFlowRate("m3/hr"));
      designBasis.put("massFlow_kghr", inStream.getFlowRate("kg/hr"));
      designBasis.put("inletPressure_bara", inStream.getPressure("bara"));
      designBasis.put("outletPressure_bara", pressure);
      report.put("designBasis", designBasis);
    }

    java.util.Map<String, Object> operating = new java.util.LinkedHashMap<>();
    operating.put("power_kW", getPower("kW"));
    operating.put("isentropicEfficiency", isentropicEfficiency);
    operating.put("speed_rpm", speed);
    report.put("operatingParameters", operating);

    if (mechanicalDesign != null) {
      java.util.Map<String, Object> limits = new java.util.LinkedHashMap<>();
      if (mechanicalDesign.isRatedSpeedEstimated()) {
        limits.put("estimatedRatedSpeed_rpm", mechanicalDesign.getRatedSpeed());
      }
      limits.put("maxDesignPower_kW", mechanicalDesign.maxDesignPower / 1000.0);
      limits.put("maxDesignFlow_m3hr", mechanicalDesign.getMaxDesignVolumeFlow());
      report.put("designLimits", limits);
    }

    if (checkNPSH) {
      java.util.Map<String, Object> npsh = new java.util.LinkedHashMap<>();
      npsh.put("npshaAvailable_m", getNPSHAvailable());
      npsh.put("npshrRequired_m", getNPSHRequired());
      npsh.put("npshMargin", npshMargin);
      npsh.put("cavitationRisk", isCavitating());
      report.put("npshAnalysis", npsh);
    }

    return new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(report);
  }

  // ============================================================================
  // CapacityConstrainedEquipment Implementation
  // ============================================================================

  /** Storage for capacity constraints. */
  private final java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> capacityConstraints = new java.util.LinkedHashMap<>();

  /**
   * Initializes default capacity constraints for the pump.
   *
   * <p>
   * NOTE: All constraints are disabled by default for backwards compatibility. Enable specific constraints when pump
   * capacity analysis is needed (e.g., after sizing).
   * </p>
   */
  protected void initializeCapacityConstraints() {
    capacityConstraints.clear();
    // Power constraint (HARD limit) - disabled by default
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("power", "kW",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.HARD)
        .setDesignValue(getMechanicalDesign().maxDesignPower / 1000.0).setWarningThreshold(0.9)
        .setValueSupplier(() -> getPower("kW")).setEnabled(false));

    // Flow rate constraint (DESIGN limit) - disabled by default
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("flowRate", "m3/hr",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN)
        .setDesignValue(getMechanicalDesign().maxDesignVolumeFlow).setWarningThreshold(0.9)
        .setValueSupplier(() -> inStream != null ? inStream.getFlowRate("m3/hr") : 0.0).setEnabled(false));

    // NPSH margin constraint (SOFT limit) - disabled by default
    if (checkNPSH) {
      // Required (NPSHr with margin) over available NPSH: above 100 % means cavitation risk.
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("npshMargin", "-",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(1.0)
          .setWarningThreshold(0.9).setValueSupplier(() -> {
            double npsha = getNPSHAvailable();
            double npshr = getNPSHRequired();
            if (npshr <= 0) {
              return 0.0;
            }
            return npsha > 0 ? npshMargin * npshr / npsha : Double.MAX_VALUE;
          }).setEnabled(false));
    }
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
}
