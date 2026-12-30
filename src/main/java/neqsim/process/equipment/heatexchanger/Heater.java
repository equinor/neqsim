/*
 * Heater.java
 *
 * Created on 15. mars 2001, 14:17
 */

package neqsim.process.equipment.heatexchanger;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.design.AutoSizeable;
import neqsim.process.electricaldesign.heatexchanger.HeatExchangerElectricalDesign;
import neqsim.process.equipment.ExergyBalance;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.EnergyBus;
import neqsim.process.equipment.stream.EnergyPortDirection;
import neqsim.process.equipment.stream.EnergyPortMode;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.instrumentdesign.heatexchanger.HeatExchangerInstrumentDesign;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerMechanicalDesign;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerType;
import neqsim.process.util.monitor.HeaterResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.unit.PressureUnit;

/**
 * Heater class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class Heater extends TwoPortEquipment
    implements HeaterInterface, neqsim.process.equipment.capacity.CapacityConstrainedEquipment, AutoSizeable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Heater.class);

  /** Whether an outlet temperature is specified. */
  boolean setTemperature = false;

  /** Whether an outlet pressure is specified. */
  boolean setOutPressure = false;

  /** Working fluid for the heater calculation. */
  SystemInterface system;
  /** Specified outlet temperature. */
  protected double temperatureOut = 0;

  /** Specified temperature difference. */
  protected double dT = 0.0;

  /** Specified outlet pressure. */
  protected double pressureOut = 0;

  /** Whether a heat duty is specified. */
  private boolean setEnergyInput = false;
  /** Heat duty in W. */
  private double energyInput = 0.0;
  /** Specified pressure drop. */
  private double pressureDrop = 0.0;
  /** Unit for the temperature specification. */
  private String temperatureUnit = "K";
  /** Unit for the pressure specification. */
  private String pressureUnit = "bara";
  /** Cooling-medium temperature in K. */
  double coolingMediumTemperature = 278.15;

  // Design temperature limits for capacity constraint checking
  /**
   * Maximum outlet temperature limit in Kelvin. Double.MAX_VALUE means no limit.
   */
  private double maxOutletTemperatureLimit = Double.MAX_VALUE;
  /** Minimum outlet temperature limit in Kelvin. 0.0 means no limit. */
  private double minOutletTemperatureLimit = 0.0;
  /** Unit for temperature limits (for display/reporting purposes). */
  private String temperatureLimitUnit = "K";

  // Results from previous calculation
  /** Inlet temperature recorded after the last calculation. */
  protected double lastTemperature = 0.0;
  /** Inlet pressure recorded after the last calculation. */
  protected double lastPressure = 0.0;
  /** Inlet mass flow recorded after the last calculation in kg/h. */
  protected double lastFlowRate = 0.0;
  /** Outlet-pressure specification recorded after the last calculation. */
  protected double lastOutPressure = 0.0;
  /** Outlet-temperature specification recorded after the last calculation. */
  protected double lastOutTemperature = 0.0;
  /** Duty recorded after the last calculation. */
  protected double lastDuty = 0.0;
  /** Pressure-drop specification recorded after the last calculation. */
  protected double lastPressureDrop = 0.0;
  /** Inlet composition recorded after the last calculation. */
  protected double[] lastComposition = null;

  /** Whether the local specification snapshot belongs to a completed run in this instance. */
  private transient boolean acceptedSpecificationValid;
  /** Accepted temperature-difference specification. */
  private transient double acceptedDeltaTemperature;
  /** Accepted temperature-specification selection. */
  private transient boolean acceptedSetTemperature;
  /** Accepted pressure-specification selection. */
  private transient boolean acceptedSetOutPressure;
  /** Accepted duty-specification selection. */
  private transient boolean acceptedSetEnergyInput;
  /** Whether the accepted run used an external energy specification. */
  private transient boolean acceptedExternalEnergy;
  /** Accepted temperature unit, including its use in the temperature-difference path. */
  private transient String acceptedTemperatureUnit;
  /** Accepted pressure unit. */
  private transient String acceptedPressureUnit;
  /** Accepted specification selector. */
  private transient String acceptedSpecification;

  /** Lazy mechanical-design object. */
  protected transient HeatExchangerMechanicalDesign mechanicalDesign;
  /** Lazy electrical-design object. */
  HeatExchangerElectricalDesign electricalDesign;
  /** Lazy instrument-design object. */
  HeatExchangerInstrumentDesign instrumentDesign;
  private UtilityStreamSpecification utilitySpecification = new UtilityStreamSpecification();
  /** Exchanger type for the mechanical design, or null for the automatic selection. */
  private HeatExchangerType heatExchangerType;

  /**
   * Constructor for Heater.
   *
   * @param name name of heater
   */
  public Heater(String name) {
    super(name);
    registerEnergyPort("heatDuty", EnergyType.HEAT, EnergyPortDirection.BIDIRECTIONAL, EnergyPortMode.CALCULATED);
  }

  /**
   * Constructor for Heater.
   *
   * @param name a {@link java.lang.String} object
   * @param inStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public Heater(String name, StreamInterface inStream) {
    this(name);
    this.inStream = inStream;
    system = inStream.getThermoSystem().clone();
    outStream = new Stream("outStream", system);
  }

  /**
   * Connects an external heat-duty specification using the legacy single-stream API.
   *
   * @param energyStream heat-duty stream
   */
  @Override
  public void setEnergyStream(EnergyStream energyStream) {
    super.connectEnergyStream("heatDuty", energyStream, EnergyPortMode.SPECIFICATION);
  }

  /** {@inheritDoc} */
  @Override
  public void connectEnergyStream(String portName, EnergyStream stream) {
    if ("heatDuty".equals(portName)) {
      super.connectEnergyStream(portName, stream, EnergyPortMode.SPECIFICATION);
    } else {
      super.connectEnergyStream(portName, stream);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void disconnectEnergyStream(String portName) {
    super.disconnectEnergyStream(portName);
    if ("heatDuty".equals(portName)) {
      getEnergyPort(portName).setMode(EnergyPortMode.CALCULATED);
    }
  }

  /** {@inheritDoc} */
  @Override
  public HeatExchangerMechanicalDesign getMechanicalDesign() {
    if (mechanicalDesign == null) {
      initMechanicalDesign();
    }
    return mechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    mechanicalDesign = new HeatExchangerMechanicalDesign(this);
    if (heatExchangerType != null) {
      mechanicalDesign.setManualSelection(heatExchangerType);
    }
  }

  /** {@inheritDoc} */
  @Override
  public HeatExchangerElectricalDesign getElectricalDesign() {
    if (electricalDesign == null) {
      initElectricalDesign();
    }
    return electricalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initElectricalDesign() {
    electricalDesign = new HeatExchangerElectricalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public HeatExchangerInstrumentDesign getInstrumentDesign() {
    if (instrumentDesign == null) {
      initInstrumentDesign();
    }
    return instrumentDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initInstrumentDesign() {
    instrumentDesign = new HeatExchangerInstrumentDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityDuty() {
    return getDuty();
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityMax() {
    return getMechanicalDesign().maxDesignDuty;
  }

  /**
   * Returns the utility-side specification used by the mechanical design calculation.
   *
   * @return the utility specification instance for this heater/cooler
   */
  public UtilityStreamSpecification getUtilitySpecification() {
    return utilitySpecification;
  }

  /**
   * Replace the current utility-side specification.
   *
   * @param specification new utility specification instance
   */
  public void setUtilitySpecification(UtilityStreamSpecification specification) {
    this.utilitySpecification = specification != null ? specification : new UtilityStreamSpecification();
  }

  /**
   * Convenience method to set the utility supply temperature.
   *
   * @param temperature utility temperature value
   * @param unit unit of the provided value (e.g. "K" or "C")
   */
  public void setUtilitySupplyTemperature(double temperature, String unit) {
    utilitySpecification.setSupplyTemperature(temperature, unit);
  }

  /**
   * Convenience method to set the utility return temperature.
   *
   * @param temperature utility temperature value
   * @param unit unit of the provided value (e.g. "K" or "C")
   */
  public void setUtilityReturnTemperature(double temperature, String unit) {
    utilitySpecification.setReturnTemperature(temperature, unit);
  }

  /**
   * Convenience method to set the minimum approach temperature between process and utility.
   *
   * @param approach minimum temperature difference
   * @param unit unit of the provided value (e.g. "K" or "C")
   */
  public void setUtilityApproachTemperature(double approach, String unit) {
    utilitySpecification.setApproachTemperature(approach, unit);
  }

  /**
   * Convenience method to set the assumed utility-side heat capacity rate.
   *
   * @param heatCapacityRate utility heat capacity rate in W/K
   */
  public void setUtilityHeatCapacityRate(double heatCapacityRate) {
    utilitySpecification.setHeatCapacityRate(heatCapacityRate);
  }

  /**
   * Convenience method to set the assumed overall heat-transfer coefficient for sizing.
   *
   * @param u overall heat-transfer coefficient in W/(m^2*K)
   */
  public void setUtilityOverallHeatTransferCoefficient(double u) {
    utilitySpecification.setOverallHeatTransferCoefficient(u);
  }

  /**
   * Selects the exchanger type for the mechanical design, instead of the type with the smallest area.
   *
   * @param type SHELL_AND_TUBE, PLATE_AND_FRAME, AIR_COOLER, DOUBLE_PIPE or PLATE_FIN
   * @throws IllegalArgumentException if the type is unknown
   */
  public void setHeatExchangerType(String type) {
    HeatExchangerType selected;
    try {
      selected = HeatExchangerType.valueOf(type == null ? "" : type.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknownType) {
      throw new IllegalArgumentException("Unknown heat exchanger type '" + type + "'. Use one of "
          + java.util.Arrays.toString(HeatExchangerType.values()) + ".", unknownType);
    }
    heatExchangerType = selected;
    if (mechanicalDesign != null) {
      mechanicalDesign.setManualSelection(selected);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setdT(double dT) {
    setTemperature = false;
    setEnergyInput = false;
    this.dT = dT;
  }

  /**
   * Set the outlet pressure of the heater.
   *
   * @param pressure Pressure in bara
   */
  @Override
  public void setOutletPressure(double pressure) {
    setOutletPressure(pressure, "bara");
  }

  /** {@inheritDoc} */
  @Override
  public void setOutletPressure(double pressure, String unit) {
    double pressureBara = new PressureUnit(pressure, unit).getValue("bara");
    if (!Double.isFinite(pressureBara) || pressureBara < 0.0) {
      throw new IllegalArgumentException("Expected a finite nonnegative absolute outlet pressure for '" + getName()
          + "', but got " + pressure + " " + unit + " (" + pressureBara + " bara)");
    }
    setOutPressure = true;
    this.pressureOut = pressure;
    this.pressureUnit = unit;
  }

  /**
   * Checks whether an explicit outlet-pressure specification has been set.
   *
   * @return true if the heater applies a specified outlet pressure during {@link #run(UUID)}
   */
  public boolean hasOutletPressureSpecification() {
    return setOutPressure;
  }

  /**
   * Gets the specified outlet pressure value.
   *
   * @return specified outlet pressure in {@link #getSpecifiedOutletPressureUnit()}, or 0.0 if not specified
   */
  public double getSpecifiedOutletPressure() {
    return pressureOut;
  }

  /**
   * Gets the unit used for the specified outlet pressure.
   *
   * @return pressure unit string used by {@link #setOutletPressure(double, String)}
   */
  public String getSpecifiedOutletPressureUnit() {
    return pressureUnit;
  }

  /**
   * Set the outlet temperature of the heater.
   *
   * @param temperature Temperature in Kelvin
   */
  @Override
  public void setOutletTemperature(double temperature) {
    setTemperature = true;
    setEnergyInput = false;
    this.temperatureUnit = "K";
    this.temperatureOut = temperature;
  }

  /**
   * Set the outlet temperature of the heater.
   *
   * @param temperature Temperature in Kelvin
   * @deprecated use {@link #setOutletTemperature(double)} instead
   */
  @Override
  @Deprecated
  public void setOutTemperature(double temperature) {
    setOutletTemperature(temperature);
  }

  /** {@inheritDoc} */
  @Override
  public void setOutletTemperature(double temperature, String unit) {
    setTemperature = true;
    setEnergyInput = false;
    this.temperatureUnit = unit;
    this.temperatureOut = temperature;
  }

  /**
   * Returns the specified outlet temperature, in the unit it was specified in.
   *
   * @return specified outlet temperature, or zero when no outlet temperature has been specified
   * @see #getSpecifiedOutletTemperatureUnit()
   */
  public double getSpecifiedOutletTemperature() {
    return setTemperature ? temperatureOut : 0.0;
  }

  /**
   * Checks whether an explicit outlet-temperature specification is currently active.
   *
   * @return true when {@link #run(UUID)} will honor the outlet-temperature specification
   */
  public boolean hasOutletTemperatureSpecification() {
    return setTemperature;
  }

  /**
   * Returns the unit of the specified outlet temperature.
   *
   * @return temperature unit, for example "K" or "C"
   */
  public String getSpecifiedOutletTemperatureUnit() {
    return temperatureUnit;
  }

  /** {@inheritDoc} */
  @Override
  public void setOutTP(double temperature, double pressure) {
    setTemperature = true;
    setEnergyInput = false;
    this.temperatureOut = temperature;
    temperatureUnit = "K";
    this.pressureUnit = "bara";
    setOutPressure = true;
    this.pressureOut = pressure;
  }

  /**
   * Checks whether the outlet temperature is an input. It is a result when it follows from a duty, a temperature change
   * or a specified outlet stream.
   *
   * @return true if the outlet temperature is specified
   */
  public boolean isOutletTemperatureSpecified() {
    return setTemperature && !isSetEnergyStream() && !"out stream".equals(getSpecification());
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    // External streams/buses and outlet specifications can mutate without a local setter.
    // Keep them conservative instead of treating a cached result duty as an input version.
    if (!acceptedSpecificationValid || isSetEnergyStream() || "out stream".equals(getSpecification())
        || acceptedExternalEnergy != isSetEnergyStream() || acceptedDeltaTemperature != dT
        || acceptedSetTemperature != setTemperature || acceptedSetOutPressure != setOutPressure
        || acceptedSetEnergyInput != setEnergyInput || !Objects.equals(acceptedTemperatureUnit, temperatureUnit)
        || !Objects.equals(acceptedPressureUnit, pressureUnit)
        || !Objects.equals(acceptedSpecification, getSpecification())) {
      return true;
    }
    if (inStream == null || inStream.getFluid() == null || lastComposition == null) {
      return true;
    }
    SystemInterface inFluid = inStream.getFluid();
    // Cheap scalar checks first - avoid the composition array walk if any fail.
    if (inFluid.getTemperature() != lastTemperature || inFluid.getPressure() != lastPressure || lastDuty != getDuty()
        || lastOutPressure != pressureOut || lastOutTemperature != temperatureOut
        || getPressureDrop() != lastPressureDrop) {
      return true;
    }
    double inFlow = inFluid.getFlowRate("kg/hr");
    if (inFlow <= 0.0 || lastFlowRate <= 0.0 || Math.abs(inFlow - lastFlowRate) / inFlow >= 1e-6) {
      return true;
    }
    // Allocation-free composition comparison.
    neqsim.thermo.phase.PhaseInterface ph0 = inFluid.getPhase(0);
    int n = ph0.getNumberOfComponents();
    if (n != lastComposition.length) {
      return true;
    }
    for (int i = 0; i < n; i++) {
      if (ph0.getComponent(i).getz() != lastComposition[i]) {
        return true;
      }
    }
    return false;
  }

  /** Records local specification inputs only after a successful calculation or low-flow bypass. */
  private void acceptSpecification() {
    acceptedDeltaTemperature = dT;
    acceptedSetTemperature = setTemperature;
    acceptedSetOutPressure = setOutPressure;
    acceptedSetEnergyInput = setEnergyInput;
    acceptedExternalEnergy = isSetEnergyStream();
    acceptedTemperatureUnit = temperatureUnit;
    acceptedPressureUnit = pressureUnit;
    acceptedSpecification = getSpecification();
    acceptedSpecificationValid = true;
  }

  /**
   * Removes the duty of the last run with flow when no fluid is heated or cooled.
   *
   * <p>
   * One field holds both a duty given by the user and a calculated duty. A given duty is an input for the next run with
   * flow and must be kept. {@link #getDuty()} is zero in both cases for as long as the unit is not active.
   * </p>
   */
  private void clearDutyWithoutFlow() {
    if (!setEnergyInput) {
      energyInput = 0.0;
    }
    if (!isSetEnergyStream() || getEnergyPort("heatDuty").getEnergyStream() instanceof EnergyBus) {
      getEnergyPort("heatDuty").setDuty(0.0);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    acceptedSpecificationValid = false;
    system = inStream.getThermoSystem().clone();
    isActive(true);

    if (inStream.getFlowRate("kg/hr") < getMinimumFlow()) {
      isActive(false);
      clearDutyWithoutFlow();
      getOutletStream().setThermoSystem(system);
      lastTemperature = inStream.getFluid().getTemperature();
      lastPressure = inStream.getFluid().getPressure();
      lastFlowRate = inStream.getFluid().getFlowRate("kg/hr");
      lastDuty = getDuty();
      lastOutPressure = pressureOut;
      lastOutTemperature = temperatureOut;
      lastPressureDrop = pressureDrop;
      lastComposition = inStream.getFluid().getMolarComposition().clone();
      setCalculationIdentifier(id);
      acceptSpecification();
      return;
    }
    // Use init(2) instead of init(3) - only need enthalpy (from init level 2), not composition
    // derivatives (level 3). The clone from the inlet already has valid thermodynamic state.
    system.init(2);
    double oldH = system.getEnthalpy();
    if (isSetEnergyStream()) {
      if (getEnergyPort("heatDuty").getEnergyStream() instanceof EnergyBus) {
        energyInput = getEnergyPort("heatDuty").getPowerMagnitude();
      } else {
        energyInput = -getEnergyPort("heatDuty").getDuty();
      }
    }
    double newEnthalpy = energyInput + oldH;
    system.setPressure(system.getPressure() - pressureDrop, pressureUnit);
    if (setOutPressure) {
      system.setPressure(pressureOut, pressureUnit);
    }
    ThermodynamicOperations testOps = new ThermodynamicOperations(system);
    if (getSpecification().equals("out stream")) {
      getOutletStream().setFlowRate(getInletStream().getFlowRate("kg/sec"), "kg/sec");
      getOutletStream().run(id);
      temperatureOut = getOutletStream().getTemperature();
      system = getOutletStream().getThermoSystem().clone();
    } else if (setTemperature) {
      system.setTemperature(temperatureOut, temperatureUnit);
      testOps.TPflashForModel();
    } else if (setEnergyInput || isSetEnergyStream()) {
      testOps.PHflash(newEnthalpy, 0);
    } else {
      // System.out.println("temperaturee out " + inStream.getTemperature());
      system.setTemperature(inStream.getTemperature() + dT, temperatureUnit);
      testOps.TPflashForModel();
    }

    // Physical properties initialize thermodynamic properties at level 2, which is sufficient
    // for enthalpy. Do this before reading newH to avoid a redundant level-3 derivative pass.
    system.initProperties();
    double newH = system.getEnthalpy();
    energyInput = newH - oldH;
    if (!isSetEnergyStream() || getEnergyPort("heatDuty").getEnergyStream() instanceof EnergyBus) {
      getEnergyPort("heatDuty").setDuty(energyInput);
    }
    getOutletStream().setThermoSystem(system);
    lastTemperature = inStream.getFluid().getTemperature();
    lastPressure = inStream.getFluid().getPressure();
    lastFlowRate = inStream.getFluid().getFlowRate("kg/hr");
    lastDuty = getDuty();
    lastOutPressure = pressureOut;
    lastOutTemperature = temperatureOut;
    lastPressureDrop = pressureDrop;
    lastComposition = inStream.getFluid().getMolarComposition().clone();
    setCalculationIdentifier(id);
    acceptSpecification();
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (getCalculateSteadyState()) {
      run(id);
      increaseTime(dt);
    } else {
      inStream.setPressure(outStream.getPressure());
      inStream.run();
      run(id);
      increaseTime(dt);
    }
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    // System.out.println("heater dH: " + energyInput);
    getOutletStream().displayResult();
  }

  /**
   * Gets the given duty, or the calculated duty when no duty is given. A given duty is also returned while the unit has
   * no flow. Use {@link #getDuty()} for the heat that is transferred.
   *
   * @return duty in W, positive for heating
   */
  public double getEnergyInput() {
    return energyInput;
  }

  /**
   * Gets the heat transferred to the fluid.
   *
   * @return duty in W, positive for heating and negative for cooling, or 0 when the unit is not active (flow below
   * {@link #getMinimumFlow()}, or locked inactive)
   */
  public double getDuty() {
    return isActive() ? energyInput : 0.0;
  }

  /**
   * Gets the heat transferred to the fluid.
   *
   * @param unit power unit, for example "W", "kW" or "MW"
   * @return duty in the given unit, or 0 when the unit is not active
   * @see #getDuty()
   */
  public double getDuty(String unit) {
    // Use PowerUnit for conversion
    neqsim.util.unit.PowerUnit powerUnit = new neqsim.util.unit.PowerUnit(getDuty(), "W");
    return powerUnit.getValue(unit);
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, Map<String, Object>> getEquipmentState(String temperatureUnit, String pressureUnit,
      String flowUnit) {
    Map<String, Map<String, Object>> state = new LinkedHashMap<String, Map<String, Object>>();
    StreamInterface out = getOutletStream();
    if (out != null) {
      state.put("temperature",
          ProcessEquipmentInterface.createStateEntry(out.getTemperature(temperatureUnit), temperatureUnit));
      state.put("pressure", ProcessEquipmentInterface.createStateEntry(out.getPressure(pressureUnit), pressureUnit));
      state.put("flow", ProcessEquipmentInterface.createStateEntry(out.getFlowRate(flowUnit), flowUnit));
    }
    state.put("duty", ProcessEquipmentInterface.createStateEntry(getDuty("kW"), "kW"));
    return state;
  }

  /**
   * Setter for the field <code>energyInput</code>.
   *
   * @param energyInput a double
   */
  public void setEnergyInput(double energyInput) {
    this.energyInput = energyInput;
    setTemperature = false;
    setEnergyInput = true;
  }

  /**
   * Checks whether an explicit duty specification is currently active.
   *
   * @return true when {@link #run(UUID)} will honor the specified duty
   */
  public boolean hasDutySpecification() {
    return setEnergyInput;
  }

  /**
   * setDuty.
   *
   * @param energyInput a double
   */
  public void setDuty(double energyInput) {
    setEnergyInput(energyInput);
  }

  /**
   * Sets the maximum design duty (heating or cooling capacity) for capacity constraint checking.
   *
   * <p>
   * The duty is specified in Watts (W). Positive values indicate heating capacity, negative values indicate cooling
   * capacity. For constraint checking, the absolute value is used.
   * </p>
   *
   * @param maxDuty maximum design duty in Watts [W]
   */
  public void setMaxDesignDuty(double maxDuty) {
    getMechanicalDesign().setMaxDesignDuty(maxDuty);
    // Reinitialize capacity constraints with the new design value
    capacityConstraints.clear();
  }

  /**
   * Sets the maximum design duty with unit specification.
   *
   * @param maxDuty maximum design duty value
   * @param unit unit of the duty value (e.g., "W", "kW", "MW")
   */
  public void setMaxDesignDuty(double maxDuty, String unit) {
    neqsim.util.unit.PowerUnit powerUnit = new neqsim.util.unit.PowerUnit(maxDuty, unit);
    setMaxDesignDuty(powerUnit.getValue("W"));
  }

  /**
   * Gets the maximum design duty for this heater/cooler.
   *
   * @return maximum design duty in Watts [W]
   */
  public double getMaxDesignDuty() {
    return getMechanicalDesign().maxDesignDuty;
  }

  /**
   * Gets the maximum design duty in the specified unit.
   *
   * @param unit unit for the returned value (e.g., "W", "kW", "MW")
   * @return maximum design duty in the specified unit
   */
  public double getMaxDesignDuty(String unit) {
    neqsim.util.unit.PowerUnit powerUnit = new neqsim.util.unit.PowerUnit(getMechanicalDesign().maxDesignDuty, "W");
    return powerUnit.getValue(unit);
  }

  // ============================================================================
  // Temperature Limit Methods
  // ============================================================================

  /**
   * Sets the maximum outlet temperature limit in Kelvin.
   *
   * <p>
   * When set, this creates a capacity constraint that tracks whether the outlet temperature exceeds this limit. Useful
   * for coolers where a maximum cooling temperature is desired.
   * </p>
   *
   * @param maxTemp maximum outlet temperature in Kelvin [K]
   */
  public void setMaxOutletTemperature(double maxTemp) {
    this.maxOutletTemperatureLimit = maxTemp;
    this.temperatureLimitUnit = "K";
    // Clear constraints to force re-initialization with new limits
    capacityConstraints.clear();
  }

  /**
   * Sets the maximum outlet temperature limit with unit specification.
   *
   * @param maxTemp maximum outlet temperature value
   * @param unit unit of the temperature value (e.g., "K", "C")
   */
  public void setMaxOutletTemperature(double maxTemp, String unit) {
    neqsim.util.unit.TemperatureUnit tempUnit = new neqsim.util.unit.TemperatureUnit(maxTemp, unit);
    this.maxOutletTemperatureLimit = tempUnit.getValue("K");
    this.temperatureLimitUnit = unit;
    capacityConstraints.clear();
  }

  /**
   * Gets the maximum outlet temperature limit.
   *
   * @return maximum outlet temperature in Kelvin [K], or Double.MAX_VALUE if not set
   */
  public double getMaxOutletTemperature() {
    return maxOutletTemperatureLimit;
  }

  /**
   * Gets the maximum outlet temperature limit in the specified unit.
   *
   * @param unit unit for the returned value (e.g., "K", "C")
   * @return maximum outlet temperature in the specified unit
   */
  public double getMaxOutletTemperature(String unit) {
    if (maxOutletTemperatureLimit == Double.MAX_VALUE) {
      return Double.MAX_VALUE;
    }
    neqsim.util.unit.TemperatureUnit tempUnit = new neqsim.util.unit.TemperatureUnit(maxOutletTemperatureLimit, "K");
    return tempUnit.getValue(unit);
  }

  /**
   * Sets the minimum outlet temperature limit in Kelvin.
   *
   * <p>
   * When set, this creates a capacity constraint that tracks whether the outlet temperature falls below this limit.
   * Useful for heaters where a minimum heating temperature is desired.
   * </p>
   *
   * @param minTemp minimum outlet temperature in Kelvin [K]
   */
  public void setMinOutletTemperature(double minTemp) {
    this.minOutletTemperatureLimit = minTemp;
    this.temperatureLimitUnit = "K";
    capacityConstraints.clear();
  }

  /**
   * Sets the minimum outlet temperature limit with unit specification.
   *
   * @param minTemp minimum outlet temperature value
   * @param unit unit of the temperature value (e.g., "K", "C")
   */
  public void setMinOutletTemperature(double minTemp, String unit) {
    neqsim.util.unit.TemperatureUnit tempUnit = new neqsim.util.unit.TemperatureUnit(minTemp, unit);
    this.minOutletTemperatureLimit = tempUnit.getValue("K");
    this.temperatureLimitUnit = unit;
    capacityConstraints.clear();
  }

  /**
   * Gets the minimum outlet temperature limit.
   *
   * @return minimum outlet temperature in Kelvin [K], or 0.0 if not set
   */
  public double getMinOutletTemperature() {
    return minOutletTemperatureLimit;
  }

  /**
   * Gets the minimum outlet temperature limit in the specified unit.
   *
   * @param unit unit for the returned value (e.g., "K", "C")
   * @return minimum outlet temperature in the specified unit
   */
  public double getMinOutletTemperature(String unit) {
    if (minOutletTemperatureLimit == 0.0) {
      return 0.0;
    }
    neqsim.util.unit.TemperatureUnit tempUnit = new neqsim.util.unit.TemperatureUnit(minOutletTemperatureLimit, "K");
    return tempUnit.getValue(unit);
  }

  /**
   * Checks if a maximum outlet temperature limit has been set.
   *
   * @return true if a maximum outlet temperature limit is configured
   */
  public boolean hasMaxOutletTemperatureLimit() {
    return maxOutletTemperatureLimit != Double.MAX_VALUE;
  }

  /**
   * Checks if a minimum outlet temperature limit has been set.
   *
   * @return true if a minimum outlet temperature limit is configured
   */
  public boolean hasMinOutletTemperatureLimit() {
    return minOutletTemperatureLimit > 0.0;
  }

  /**
   * isSetEnergyInput.
   *
   * @return a boolean
   */
  public boolean isSetEnergyInput() {
    return setEnergyInput;
  }

  /**
   * Setter for the field <code>setEnergyInput</code>.
   *
   * @param setEnergyInput a boolean
   */
  public void setSetEnergyInput(boolean setEnergyInput) {
    this.setEnergyInput = setEnergyInput;
  }

  /**
   * Getter for the field <code>pressureDrop</code>.
   *
   * @return the pressureDrop
   */
  public double getPressureDrop() {
    return pressureDrop;
  }

  /**
   * Setter for the field <code>pressureDrop</code>.
   *
   * @param pressureDrop the pressureDrop to set
   */
  public void setPressureDrop(double pressureDrop) {
    this.pressureDrop = pressureDrop;
  }

  /**
   * Setter for the field <code>outStream</code>.
   *
   * @param outStream the outStream to set
   */
  @Deprecated
  public void setOutStream(StreamInterface outStream) {
    setOutletStream(outStream);
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    UUID id = UUID.randomUUID();
    inStream.run(id);
    inStream.getFluid().init(2);
    outStream.run(id);
    outStream.getFluid().init(2);

    double entrop = outStream.getThermoSystem().getEntropy(unit) - inStream.getThermoSystem().getEntropy(unit);

    return entrop;
  }

  /**
   * Calculates the exergy that is lost when the stream is heated or cooled.
   *
   * <p>
   * The loss depends on the temperature of the heating or cooling medium. It is taken from
   * {@link #getUtilitySpecification()} when a supply temperature is given there. Without it, a heater is electric, and
   * a cooler gives its heat to the surroundings. A cooler that goes below the temperature of the surroundings needs a
   * colder medium. It is then taken at the outlet temperature, which gives the lowest loss that is possible.
   * </p>
   *
   * @param unit J, kJ, MJ, W, kW or MW
   * @param surroundingTemperature temperature of the surroundings in K
   * @return lost exergy, never negative; NaN when the given medium can not heat or cool the stream
   */
  @Override
  public double getExergyDestruction(String unit, double surroundingTemperature) {
    if (!usesExternalMedium()) {
      return super.getExergyDestruction(unit, surroundingTemperature);
    }
    if (!ExergyBalance.hasFlow(inStream) || !ExergyBalance.hasFlow(outStream)) {
      return ExergyBalance.convertEnergy(0.0, unit);
    }
    SystemInterface inletFluid = inStream.getFluid();
    SystemInterface outletFluid = outStream.getFluid();
    inletFluid.init(2);
    outletFluid.init(2);
    double heatToStream = outletFluid.getEnthalpy() - inletFluid.getEnthalpy();
    double entropyChange = outletFluid.getEntropy() - inletFluid.getEntropy();
    double mediumTemperature = getMediumTemperature(heatToStream, surroundingTemperature);
    double destruction = ExergyBalance.getHeatTransferDestruction(heatToStream, entropyChange, mediumTemperature,
        surroundingTemperature);
    if (utilitySpecification.hasSupplyTemperature() && destruction < -1.0e-3 * Math.abs(heatToStream)) {
      logger.warn("No exergy loss for {}: a medium at {} K can not heat or cool the stream from {} to {} K", getName(),
          mediumTemperature, inletFluid.getTemperature(), outletFluid.getTemperature());
      return Double.NaN;
    }
    return ExergyBalance.convertEnergy(Math.max(0.0, destruction), unit);
  }

  /**
   * Tells if the heat comes from or goes to a medium that is not one of the streams of this unit. Exchangers with both
   * sides as streams return false, because their entropy balance is already complete.
   *
   * @return true for a heater or cooler with one stream
   */
  protected boolean usesExternalMedium() {
    return true;
  }

  /**
   * Finds the mean temperature at which the heating or cooling medium gives or takes the heat.
   *
   * <p>
   * With both supply and return temperature it is the logarithmic mean, which is exact for a medium with constant heat
   * capacity: the heat is C (Ts - Tr) and the entropy is C ln(Ts / Tr).
   * </p>
   *
   * @param heatToStream heat that the stream takes up in W, negative for cooling
   * @param surroundingTemperature temperature of the surroundings in K
   * @return temperature in K, positive infinity for electric heat
   */
  private double getMediumTemperature(double heatToStream, double surroundingTemperature) {
    if (utilitySpecification.hasSupplyTemperature()) {
      double supply = utilitySpecification.getSupplyTemperature();
      double returned = utilitySpecification.hasReturnTemperature() ? utilitySpecification.getReturnTemperature()
          : supply;
      boolean constantTemperature = Math.abs(supply - returned) < 1.0e-6 * supply;
      return constantTemperature ? supply : (supply - returned) / Math.log(supply / returned);
    }
    if (heatToStream > 0.0) {
      return Double.POSITIVE_INFINITY;
    }
    return Math.min(surroundingTemperature, outStream.getFluid().getTemperature());
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new HeaterResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    HeaterResponse res = new HeaterResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  // ============================================================================
  // AutoSizeable Implementation
  // ============================================================================

  /** Flag indicating if heater has been auto-sized. */
  private volatile boolean autoSized = false;

  /**
   * Records a thermal capacity in watts for exchangers that do not have the single utility side used by the heater
   * mechanical design. Refresh the duty constraint without dropping other configured constraints.
   *
   * @param designDuty positive, finite design heat load in W
   */
  protected final void recordAutoSizedDuty(double designDuty) {
    getMechanicalDesign().setMaxDesignDuty(designDuty);
    initializeDutyConstraint();
    autoSized = true;
  }

  /** Minimum default design duty in Watts when current duty is zero. */
  private static final double MIN_DEFAULT_DESIGN_DUTY = 100000.0; // 100 kW

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    if (inStream == null || inStream.getThermoSystem() == null) {
      throw new IllegalStateException("Inlet stream must be connected before auto-sizing");
    }

    // Run to establish operating conditions
    run();

    // Calculate duty required to achieve the specified temperature change
    double calculatedDuty = Math.abs(getDuty());

    // For zero or very low duty (e.g., bypass heater, startup heater),
    // estimate a reasonable design duty based on the stream
    double designDuty;
    if (calculatedDuty <= 0 || Double.isNaN(calculatedDuty)) {
      // Estimate design duty based on stream heat capacity
      // Typical design: capacity to heat/cool stream by 50°C
      double massFlow = inStream.getFlowRate("kg/hr");
      double cp = 2000.0; // Approximate Cp in J/(kg·K) for hydrocarbons

      if (inStream.getThermoSystem() != null) {
        try {
          // Try to get actual Cp
          cp = inStream.getThermoSystem().getCp("J/kgK");
          if (Double.isNaN(cp) || cp <= 0) {
            cp = 2000.0;
          }
        } catch (Exception e) {
          cp = 2000.0;
        }
      }

      if (massFlow > 0) {
        // Design duty for 50°C temperature change
        double deltaT = 50.0;
        designDuty = massFlow * cp * deltaT / 3600.0; // Convert to Watts
        designDuty = Math.max(designDuty, MIN_DEFAULT_DESIGN_DUTY);
      } else {
        // No flow - use minimum default
        designDuty = MIN_DEFAULT_DESIGN_DUTY;
      }

      logger.info("Heater '{}' has zero current duty, estimated design duty: {} kW", getName(), designDuty / 1000.0);
    } else {
      // Normal case - use calculated duty with safety factor
      designDuty = calculatedDuty * safetyFactor;
    }

    // Initialize and calculate mechanical design
    if (mechanicalDesign == null) {
      initMechanicalDesign();
    }

    // Set design parameters
    mechanicalDesign.maxDesignDuty = designDuty;
    mechanicalDesign.calcDesign();

    // Clear and reinitialize capacity constraints with new design values
    capacityConstraints.clear();
    initializeCapacityConstraints();

    autoSized = true;
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize() {
    autoSize(1.2);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(String company, String trDocument) {
    // Set company standard on mechanical design to load correct design parameters
    if (mechanicalDesign == null) {
      initMechanicalDesign();
    }

    // Set company-specific design standards which triggers database lookup
    mechanicalDesign.setCompanySpecificDesignStandards(company);

    // Read design specifications from database
    mechanicalDesign.readDesignSpecifications();

    // Use default safety factor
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
    sb.append("=== Heater/Cooler Auto-Sizing Report ===\n");
    sb.append("Equipment: ").append(getName()).append("\n");
    sb.append("Auto-sized: ").append(autoSized).append("\n");

    if (inStream != null && outStream != null) {
      double inletTemp = inStream.getTemperature("C");
      double outletTemp = outStream.getTemperature("C");
      double duty = getDuty();

      sb.append("\n--- Operating Conditions ---\n");
      sb.append("Inlet Temperature: ").append(String.format(Locale.US, "%.2f C", inletTemp)).append("\n");
      sb.append("Outlet Temperature: ").append(String.format(Locale.US, "%.2f C", outletTemp)).append("\n");
      sb.append("Temperature Change: ").append(String.format(Locale.US, "%.2f C", outletTemp - inletTemp)).append("\n");
      sb.append("Duty: ").append(String.format(Locale.US, "%.2f kW", duty / 1000.0)).append("\n");

      if (mechanicalDesign != null) {
        sb.append("\n--- Design Parameters ---\n");
        sb.append("Max Design Duty: ")
            .append(String.format(Locale.US, "%.2f kW", mechanicalDesign.maxDesignDuty / 1000.0)).append("\n");
        sb.append("Duty Utilization: ")
            .append(String.format(Locale.US, "%.1f%%", Math.abs(duty) / mechanicalDesign.maxDesignDuty * 100))
            .append("\n");
      }
    }

    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReportJson() {
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("equipmentName", getName());
    report.put("autoSized", autoSized);

    if (inStream != null && outStream != null) {
      double inletTemp = inStream.getTemperature("C");
      double outletTemp = outStream.getTemperature("C");
      double duty = getDuty();

      report.put("inletTemperature_C", inletTemp);
      report.put("outletTemperature_C", outletTemp);
      report.put("temperatureChange_C", outletTemp - inletTemp);
      report.put("duty_kW", duty / 1000.0);

      if (mechanicalDesign != null) {
        report.put("maxDesignDuty_kW", mechanicalDesign.maxDesignDuty / 1000.0);
        report.put("dutyUtilization", Math.abs(duty) / mechanicalDesign.maxDesignDuty);
        report.put("thermalDesign", mechanicalDesign.getThermalDesignSummary());
      }
    }

    return new GsonBuilder().setPrettyPrinting().create().toJson(report);
  }

  // ============================================================================
  // CapacityConstrainedEquipment Implementation
  // ============================================================================

  /** Storage for capacity constraints. */
  private final java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> capacityConstraints = new java.util.LinkedHashMap<>();

  /** Refreshes the heat load limit using the current design duty. */
  private void initializeDutyConstraint() {
    // Duty constraint (HARD limit) - only add if maxDesignDuty is set
    double maxDuty = getMechanicalDesign().maxDesignDuty;
    if (maxDuty > 0.0) {
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("duty", "W",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.HARD).setDesignValue(maxDuty)
          .setWarningThreshold(0.9).setValueSupplier(() -> Math.abs(getDuty())));
    }
  }

  /**
   * Initializes default capacity constraints for the heater.
   */
  protected void initializeCapacityConstraints() {
    initializeDutyConstraint();

    // Pressure drop constraint (DESIGN limit) - only add if maxDesignPressureDrop
    // is set
    double maxPressureDrop = getMechanicalDesign().maxDesignPressureDrop;
    if (maxPressureDrop > 0.0) {
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("pressureDrop", "bara",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN).setDesignValue(maxPressureDrop)
          .setWarningThreshold(0.9).setValueSupplier(() -> pressureDrop));
    }

    // Maximum outlet temperature constraint (for coolers)
    if (hasMaxOutletTemperatureLimit()) {
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("maxOutletTemperature", "K",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.HARD)
          .setDesignValue(maxOutletTemperatureLimit).setWarningThreshold(0.9)
          .setUtilizationFunction((outlet, limit) -> temperatureLimitUtilization(outlet, limit, -1.0))
          .setValueSupplier(() -> getOutletStream() != null ? getOutletStream().getTemperature() : 0.0));
    }

    // Minimum outlet temperature constraint (for heaters)
    if (hasMinOutletTemperatureLimit()) {
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("minOutletTemperature", "K",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.HARD)
          .setMinValue(minOutletTemperatureLimit).setWarningThreshold(0.9)
          .setUtilizationFunction((outlet, limit) -> temperatureLimitUtilization(outlet, limit, 1.0))
          .setValueSupplier(() -> getOutletStream() != null ? getOutletStream().getTemperature() : Double.MAX_VALUE));
    }
  }

  /**
   * Utilization of an outlet temperature limit.
   *
   * <p>
   * A ratio of absolute temperatures says little: 293 K against 323 K is 91 %. Inside the limit, the utilization is the
   * temperature change that is needed to reach the limit, divided by the change that the unit gives. It is zero when
   * the inlet already meets the limit. Outside the limit it is 1 plus the exceedance divided by 100 K.
   * </p>
   *
   * @param outlet outlet temperature in K
   * @param limit limit in K
   * @param direction 1 for a minimum outlet temperature (heating), -1 for a maximum (cooling)
   * @return utilization as a fraction, or NaN without an inlet stream
   */
  private double temperatureLimitUtilization(double outlet, double limit, double direction) {
    double missing = direction * (limit - outlet);
    if (missing > 0.0) {
      return 1.0 + missing / 100.0;
    }
    if (getInletStream() == null) {
      return Double.NaN;
    }
    double inlet = getInletStream().getTemperature();
    double needed = direction * (limit - inlet);
    return needed <= 0.0 ? 0.0 : needed / (direction * (outlet - inlet));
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
      double util = c.getUtilization();
      if (c.isEnabled() && !Double.isNaN(util) && util > maxUtil) {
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
      if (c.isEnabled() && c.isViolated()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint c : getCapacityConstraints().values()) {
      if (c.isEnabled() && c.isHardLimitExceeded()) {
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
      double util = c.getUtilization();
      if (c.isEnabled() && !Double.isNaN(util)) {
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

  /**
   * Audits inherited mutable configuration before a derived thermal participant captures state.
   *
   * @return unsupported inherited state, or null when covered
   */
  protected final String getHeaterTransientStateCoverageIssue() {
    if (!capacityConstraints.isEmpty() || utilitySpecification == null
        || utilitySpecification.getClass() != UtilityStreamSpecification.class) {
      return "Thermal snapshots require standard utility specification and no inherited capacity constraints";
    }
    return null;
  }

  /**
   * Captures inherited heater specifications and cached calculations.
   *
   * @return detached inherited state
   */
  protected final HeaterSpecificationState captureHeaterSpecificationState() {
    return new HeaterSpecificationState(this);
  }

  /**
   * Restores inherited specifications on this equipment without replacing its data references.
   *
   * @param state original inherited specification
   */
  protected final void restoreHeaterSpecificationState(HeaterSpecificationState state) {
    state.restore(this);
  }

  /**
   * Detached specification and cache state used by the thermal transaction boundary.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  protected static final class HeaterSpecificationState implements java.io.Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** Captured outlet-temperature selection. */
    private final boolean setTemperature;
    /** Captured outlet-pressure selection. */
    private final boolean setOutPressure;
    /** Captured duty selection. */
    private final boolean setEnergyInput;
    /** Whether the accepted specification was valid. */
    private final boolean acceptedSpecificationValid;
    /** Accepted outlet-temperature selection. */
    private final boolean acceptedSetTemperature;
    /** Accepted outlet-pressure selection. */
    private final boolean acceptedSetOutPressure;
    /** Accepted duty selection. */
    private final boolean acceptedSetEnergyInput;
    /** Accepted external-energy selection. */
    private final boolean acceptedExternalEnergy;
    /** Captured autosizing status. */
    private final boolean autoSized;
    /** Captured outlet-temperature specification. */
    private final double temperatureOut;
    /** Captured temperature-difference specification. */
    private final double dT;
    /** Captured outlet-pressure specification. */
    private final double pressureOut;
    /** Captured heat duty. */
    private final double energyInput;
    /** Captured pressure-drop specification. */
    private final double pressureDrop;
    /** Captured cooling-medium temperature. */
    private final double coolingMediumTemperature;
    /** Captured maximum outlet-temperature limit. */
    private final double maxOutletTemperatureLimit;
    /** Captured minimum outlet-temperature limit. */
    private final double minOutletTemperatureLimit;
    /** Cached inlet temperature. */
    private final double lastTemperature;
    /** Cached inlet pressure. */
    private final double lastPressure;
    /** Cached inlet mass flow. */
    private final double lastFlowRate;
    /** Cached outlet-pressure specification. */
    private final double lastOutPressure;
    /** Cached outlet-temperature specification. */
    private final double lastOutTemperature;
    /** Cached duty. */
    private final double lastDuty;
    /** Cached pressure-drop specification. */
    private final double lastPressureDrop;
    /** Accepted temperature-difference specification. */
    private final double acceptedDeltaTemperature;
    /** Captured temperature unit. */
    private final String temperatureUnit;
    /** Captured pressure unit. */
    private final String pressureUnit;
    /** Captured temperature-limit display unit. */
    private final String temperatureLimitUnit;
    /** Accepted temperature unit. */
    private final String acceptedTemperatureUnit;
    /** Accepted pressure unit. */
    private final String acceptedPressureUnit;
    /** Accepted specification selector. */
    private final String acceptedSpecification;
    /** Cached inlet composition. */
    private final double[] lastComposition;
    /** Original utility specification reference. */
    private final UtilityStreamSpecification utility;
    /** Captured utility specification values. */
    private final double[] utilityValues;

    /**
     * Captures the current specification without replacing referenced data.
     *
     * @param source actual equipment instance
     */
    private HeaterSpecificationState(Heater source) {
      setTemperature = source.setTemperature;
      setOutPressure = source.setOutPressure;
      setEnergyInput = source.setEnergyInput;
      acceptedSpecificationValid = source.acceptedSpecificationValid;
      acceptedSetTemperature = source.acceptedSetTemperature;
      acceptedSetOutPressure = source.acceptedSetOutPressure;
      acceptedSetEnergyInput = source.acceptedSetEnergyInput;
      acceptedExternalEnergy = source.acceptedExternalEnergy;
      autoSized = source.autoSized;
      temperatureOut = source.temperatureOut;
      dT = source.dT;
      pressureOut = source.pressureOut;
      energyInput = source.energyInput;
      pressureDrop = source.pressureDrop;
      coolingMediumTemperature = source.coolingMediumTemperature;
      maxOutletTemperatureLimit = source.maxOutletTemperatureLimit;
      minOutletTemperatureLimit = source.minOutletTemperatureLimit;
      lastTemperature = source.lastTemperature;
      lastPressure = source.lastPressure;
      lastFlowRate = source.lastFlowRate;
      lastOutPressure = source.lastOutPressure;
      lastOutTemperature = source.lastOutTemperature;
      lastDuty = source.lastDuty;
      lastPressureDrop = source.lastPressureDrop;
      acceptedDeltaTemperature = source.acceptedDeltaTemperature;
      temperatureUnit = source.temperatureUnit;
      pressureUnit = source.pressureUnit;
      temperatureLimitUnit = source.temperatureLimitUnit;
      acceptedTemperatureUnit = source.acceptedTemperatureUnit;
      acceptedPressureUnit = source.acceptedPressureUnit;
      acceptedSpecification = source.acceptedSpecification;
      lastComposition = source.lastComposition == null ? null : source.lastComposition.clone();
      utility = source.utilitySpecification;
      utilityValues = new double[] {utility.getSupplyTemperature(), utility.getReturnTemperature(),
          utility.getApproachTemperature(), utility.getHeatCapacityRate(), utility.getOverallHeatTransferCoefficient()};
    }

    /**
     * Restores specification and cache values on the same live equipment.
     *
     * @param target original equipment instance
     */
    private void restore(Heater target) {
      target.setTemperature = setTemperature;
      target.setOutPressure = setOutPressure;
      target.setEnergyInput = setEnergyInput;
      target.acceptedSpecificationValid = acceptedSpecificationValid;
      target.acceptedSetTemperature = acceptedSetTemperature;
      target.acceptedSetOutPressure = acceptedSetOutPressure;
      target.acceptedSetEnergyInput = acceptedSetEnergyInput;
      target.acceptedExternalEnergy = acceptedExternalEnergy;
      target.autoSized = autoSized;
      target.temperatureOut = temperatureOut;
      target.dT = dT;
      target.pressureOut = pressureOut;
      target.energyInput = energyInput;
      target.pressureDrop = pressureDrop;
      target.coolingMediumTemperature = coolingMediumTemperature;
      target.maxOutletTemperatureLimit = maxOutletTemperatureLimit;
      target.minOutletTemperatureLimit = minOutletTemperatureLimit;
      target.lastTemperature = lastTemperature;
      target.lastPressure = lastPressure;
      target.lastFlowRate = lastFlowRate;
      target.lastOutPressure = lastOutPressure;
      target.lastOutTemperature = lastOutTemperature;
      target.lastDuty = lastDuty;
      target.lastPressureDrop = lastPressureDrop;
      target.acceptedDeltaTemperature = acceptedDeltaTemperature;
      target.temperatureUnit = temperatureUnit;
      target.pressureUnit = pressureUnit;
      target.temperatureLimitUnit = temperatureLimitUnit;
      target.acceptedTemperatureUnit = acceptedTemperatureUnit;
      target.acceptedPressureUnit = acceptedPressureUnit;
      target.acceptedSpecification = acceptedSpecification;
      target.lastComposition = lastComposition == null ? null : lastComposition.clone();
      target.utilitySpecification = utility;
      utility.setSupplyTemperature(utilityValues[0]);
      utility.setReturnTemperature(utilityValues[1]);
      utility.setApproachTemperature(utilityValues[2]);
      utility.setHeatCapacityRate(utilityValues[3]);
      utility.setOverallHeatTransferCoefficient(utilityValues[4]);
    }
  }

}
