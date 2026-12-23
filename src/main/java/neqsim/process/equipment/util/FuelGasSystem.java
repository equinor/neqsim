package neqsim.process.equipment.util;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineUnit;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Models fuel gas systems for process facilities.
 *
 * <p>
 * Fuel gas systems provide conditioned gas for:
 * </p>
 * <ul>
 * <li><b>Gas turbines</b> - Power generation and compressor drivers</li>
 * <li><b>Fired heaters</b> - Process heating</li>
 * <li><b>Flare pilots</b> - Continuous ignition source</li>
 * <li><b>Hot oil heaters</b> - Heat transfer fluid heating</li>
 * <li><b>Regeneration gas heaters</b> - TEG/mol sieve regeneration</li>
 * </ul>
 *
 * <h2>Design Standards</h2>
 * <ul>
 * <li>API 618 - Reciprocating Compressors for Petroleum Industry</li>
 * <li>NORSOK P-002 - Process System Design</li>
 * <li>ISO 21789 - Gas Turbine Applications</li>
 * </ul>
 *
 * <h2>Typical Fuel Gas Specifications</h2>
 * <table border="1">
 * <caption>Fuel gas quality requirements</caption>
 * <tr>
 * <th>Parameter</th>
 * <th>Gas Turbine</th>
 * <th>Fired Heater</th>
 * </tr>
 * <tr>
 * <td>Pressure</td>
 * <td>20-50 barg</td>
 * <td>2-5 barg</td>
 * </tr>
 * <tr>
 * <td>Superheat</td>
 * <td>20-30°C above dew point</td>
 * <td>10°C above dew point</td>
 * </tr>
 * <tr>
 * <td>Wobbe Index</td>
 * <td>±5% of design</td>
 * <td>±10% of design</td>
 * </tr>
 * <tr>
 * <td>H2S</td>
 * <td>&lt;20 ppmv</td>
 * <td>&lt;100 ppmv</td>
 * </tr>
 * <tr>
 * <td>Liquids</td>
 * <td>None</td>
 * <td>Minimal</td>
 * </tr>
 * </table>
 *
 * <h2>Calculation</h2>
 * <p>
 * The gas is let down at constant enthalpy, condensed liquid is removed in the knockout drum, and the remaining gas is
 * heated to the required superheat above its dew point at delivery pressure. Heating value and Wobbe index follow ISO
 * 6976. Gas turbines can be connected with {@link #addConsumer(GasTurbineUnit)}, so that demand follows turbine load.
 * Use {@link FuelGasBalance} to withdraw the fuel from the process.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class FuelGasSystem extends ProcessEquipmentBaseClass {

  private static final long serialVersionUID = 1001L;
  private static final Logger logger = LogManager.getLogger(FuelGasSystem.class);
  /** Standard atmosphere [bar]. */
  private static final double ATMOSPHERIC_PRESSURE = 1.01325;
  /** Cooling below the letdown temperature that is searched for a dew point [°C]. */
  private static final double DEW_POINT_SEARCH_RANGE = 120.0;

  // ============================================================================
  // Fuel Gas Specifications
  // ============================================================================

  /**
   * Fuel gas consumer type with specific requirements.
   */
  public enum ConsumerType {
    /** Gas turbine - stringent requirements. */
    GAS_TURBINE(30.0, 25.0, 20.0, 0.0, "High pressure, superheated"),
    /** Fired heater - moderate requirements. */
    FIRED_HEATER(3.0, 15.0, 100.0, 0.0, "Low pressure, moderate superheat"),
    /** Flare pilot - minimal requirements. */
    FLARE_PILOT(1.5, 10.0, 500.0, 0.0, "Continuous small flow"),
    /** Hot oil heater - similar to fired heater. */
    HOT_OIL_HEATER(3.0, 15.0, 100.0, 0.0, "Low pressure"),
    /** Regeneration gas - may allow some H2S. */
    REGEN_HEATER(2.0, 10.0, 200.0, 0.0, "Lower quality acceptable"),
    /** Incinerator - least stringent. */
    INCINERATOR(1.0, 5.0, 1000.0, 0.0, "Minimal conditioning");

    private final double typicalPressureBarg;
    private final double minSuperheatC;
    private final double maxH2Sppmv;
    private final double maxLiquidsPpmv;
    private final String description;

    ConsumerType(double pressure, double superheat, double h2s, double liquids, String desc) {
      this.typicalPressureBarg = pressure;
      this.minSuperheatC = superheat;
      this.maxH2Sppmv = h2s;
      this.maxLiquidsPpmv = liquids;
      this.description = desc;
    }

    /**
     * Gets typical pressure.
     *
     * @return pressure [barg]
     */
    public double getTypicalPressureBarg() {
      return typicalPressureBarg;
    }

    /**
     * Gets minimum superheat.
     *
     * @return superheat [°C]
     */
    public double getMinSuperheatC() {
      return minSuperheatC;
    }

    /**
     * Gets max H2S.
     *
     * @return H2S [ppmv]
     */
    public double getMaxH2Sppmv() {
      return maxH2Sppmv;
    }

    /**
     * Gets description.
     *
     * @return description
     */
    public String getDescription() {
      return description;
    }
  }

  // ============================================================================
  // System Components
  // ============================================================================

  /** Inlet stream from fuel gas source. */
  private StreamInterface inletStream;

  /** Liquid removed in the knockout drum; null when the letdown gas is dry. */
  private StreamInterface knockoutLiquidStream;

  /** Conditioned fuel gas outlet stream. */
  private StreamInterface outletStream;

  // ============================================================================
  // Operating Parameters
  // ============================================================================

  /** Inlet pressure [barg]. */
  private double inletPressure = 70.0;

  /** Inlet temperature [°C]. */
  private double inletTemperature = 30.0;

  /** Required outlet pressure [barg]. */
  private double outletPressure = 30.0;

  /** Required outlet temperature [°C]. */
  private double outletTemperature = 50.0;

  /** Total fuel gas demand [kg/hr]. */
  private double totalDemand = 1000.0;

  /** Whether the delivery pressure was set by the user and must not follow the consumers. */
  private boolean outletPressureSet = false;

  /** Lowest delivery temperature requested by the user [°C]; NaN when only superheat governs. */
  private double minimumOutletTemperature = Double.NaN;

  /** Whether a {@link FuelGasBalance} controls the inlet flow, so that all inlet gas is delivered. */
  private boolean inletFlowControlled = false;

  /** Fraction of the inlet mass that leaves as fuel gas after the knockout drum. */
  private double gasYield = 1.0;

  /** Gas dew point at outlet pressure [°C]. */
  private double dewPointAtOutletPressure = 0.0;

  /** Superheat above dew point [°C]. */
  private double superheatC = 0.0;

  /** Wobbe index of fuel gas [MJ/Sm³]. */
  private double wobbeIndex = 50.0;

  /** Lower heating value [MJ/kg]. */
  private double lowerHeatingValueMJkg = 45.0;

  /** Heater duty required [kW]. */
  private double heaterDutyKW = 0.0;

  /** JT cooling across valve [°C]. */
  private double jtCoolingC = 0.0;

  // ============================================================================
  // Consumer Tracking
  // ============================================================================

  /** List of fuel gas consumers. */
  private final List<FuelGasConsumer> consumers = new ArrayList<>();

  // ============================================================================
  // Constructors
  // ============================================================================

  /**
   * Default constructor.
   *
   * @param name system name
   */
  public FuelGasSystem(String name) {
    super(name);
  }

  /**
   * Constructor with inlet stream.
   *
   * @param name system name
   * @param inletStream fuel gas inlet
   */
  public FuelGasSystem(String name, StreamInterface inletStream) {
    super(name);
    setInletStream(inletStream);
  }

  // ============================================================================
  // Configuration
  // ============================================================================

  /**
   * Sets inlet stream.
   *
   * @param stream inlet stream
   */
  public void setInletStream(StreamInterface stream) {
    this.inletStream = stream;
    if (stream != null && stream.getFluid() != null && outletStream == null) {
      // Created here so that turbines can be connected before the first run.
      outletStream = new Stream(getName() + "_outlet", stream.getFluid().clone());
    }
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    return inletStream == null ? Collections.<StreamInterface>emptyList() : Collections.singletonList(inletStream);
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> streams = new ArrayList<StreamInterface>();
    if (outletStream != null) {
      streams.add(outletStream);
    }
    if (knockoutLiquidStream != null) {
      streams.add(knockoutLiquidStream);
    }
    return streams;
  }

  /**
   * Gets the liquid removed in the knockout drum.
   *
   * @return liquid stream, or null when the gas is dry after letdown
   */
  public StreamInterface getKnockoutLiquidStream() {
    return knockoutLiquidStream;
  }

  /**
   * Gets inlet stream.
   *
   * @return inlet stream
   */
  public StreamInterface getInletStream() {
    return inletStream;
  }

  /**
   * Gets outlet stream.
   *
   * @return conditioned fuel gas stream
   */
  public StreamInterface getOutletStream() {
    return outletStream;
  }

  /**
   * Add a fuel gas consumer.
   *
   * @param consumer fuel gas consumer
   */
  public void addConsumer(FuelGasConsumer consumer) {
    consumers.add(consumer);
    updateTotalDemand();
  }

  /**
   * Add consumer by parameters.
   *
   * @param name consumer name
   * @param type consumer type
   * @param demandKgh fuel demand [kg/hr]
   */
  public void addConsumer(String name, ConsumerType type, double demandKgh) {
    consumers.add(new FuelGasConsumer(name, type, demandKgh));
    updateTotalDemand();
  }

  /**
   * Connect a gas turbine whose fuel demand follows its load. Use {@link #getOutletStream()} as the turbine fuel
   * stream.
   *
   * @param turbine direct-drive or generator turbine
   */
  public void addConsumer(GasTurbineUnit turbine) {
    consumers.add(new TurbineConsumer(turbine));
    updateTotalDemand();
  }

  /**
   * Update total demand from consumers.
   */
  private void updateTotalDemand() {
    if (!consumers.isEmpty()) {
      totalDemand = consumers.stream().mapToDouble(FuelGasConsumer::getDemandKgh).sum();
      if (!outletPressureSet) {
        // Set outlet pressure to most demanding consumer
        outletPressure = consumers.stream().mapToDouble(c -> c.getType().getTypicalPressureBarg()).max()
            .orElse(outletPressure);
      }
    }
  }

  // ============================================================================
  // Run Calculation
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (inletStream == null || inletStream.getFluid() == null) {
      logger.warn("No inlet stream defined for fuel gas system");
      setCalculationIdentifier(id);
      return;
    }

    updateTotalDemand();

    SystemInterface inlet = inletStream.getFluid().clone();
    inlet.init(3);
    inletPressure = inlet.getPressure("barg");
    inletTemperature = inlet.getTemperature("C");

    // Pressure letdown at constant enthalpy
    double deliveryPressureBara = outletPressure + ATMOSPHERIC_PRESSURE;
    if (inlet.getPressure() < deliveryPressureBara) {
      logger.warn("{}: inlet pressure {} barg is below the delivery pressure {} barg; fuel gas is delivered at inlet "
          + "pressure", getName(), inletPressure, outletPressure);
      deliveryPressureBara = inlet.getPressure();
    }
    double enthalpy = inlet.getEnthalpy();
    inlet.setPressure(deliveryPressureBara);
    new ThermodynamicOperations(inlet).PHflash(enthalpy);
    double letdownTemperature = inlet.getTemperature("C");
    jtCoolingC = inletTemperature - letdownTemperature;

    // Knockout drum
    double inletMassFlow = inletStream.getFlowRate("kg/hr");
    SystemInterface gas = inlet;
    gasYield = 1.0;
    boolean condensed = inlet.hasPhaseType("gas") && inlet.getNumberOfPhases() > 1;
    if (condensed) {
      gas = inlet.phaseToSystem("gas");
      gasYield = inlet.getPhase("gas").getFlowRate("kg/hr") / inlet.getFlowRate("kg/hr");
    }
    // Gas that leaves a drum with liquid is at its dew point.
    dewPointAtOutletPressure = condensed ? letdownTemperature : calculateDewPoint(gas, letdownTemperature);

    // Heater to the required superheat
    outletTemperature = Math.max(letdownTemperature, dewPointAtOutletPressure + getRequiredSuperheat());
    if (Double.isFinite(minimumOutletTemperature)) {
      outletTemperature = Math.max(outletTemperature, minimumOutletTemperature);
    }
    superheatC = outletTemperature - dewPointAtOutletPressure;
    double fuelFlow = inletFlowControlled ? inletMassFlow * gasYield : totalDemand;
    gas.setTotalFlowRate(fuelFlow, "kg/hr");
    gas.init(3);
    double unheatedEnthalpy = gas.getEnthalpy();

    calculateGasQuality(gas);

    // The same stream object is kept so that connected turbines see the new state.
    gas = gas.clone();
    gas.setTemperature(outletTemperature, "C");
    if (outletStream == null) {
      outletStream = new Stream(getName() + "_outlet", gas);
    } else {
      outletStream.setThermoSystem(gas);
    }
    outletStream.run(id);
    outletStream.getFluid().init(3);
    heaterDutyKW = Math.max(0.0, outletStream.getFluid().getEnthalpy() - unheatedEnthalpy) / 1000.0;

    updateKnockoutLiquid(condensed, inlet, fuelFlow, id);
    setCalculationIdentifier(id);
  }

  /**
   * Update the knockout liquid in proportion to the delivered gas.
   *
   * @param condensed true when liquid formed in the letdown
   * @param letdown fluid after letdown
   * @param fuelFlow delivered gas in kg/hr
   * @param id calculation identifier
   */
  private void updateKnockoutLiquid(boolean condensed, SystemInterface letdown, double fuelFlow, UUID id) {
    if (!condensed) {
      knockoutLiquidStream = null;
      return;
    }
    // Component amounts that are not in the gas phase, so that several liquid phases are kept together.
    SystemInterface liquid = letdown.clone();
    int components = letdown.getPhase(0).getNumberOfComponents();
    double[] amounts = new double[components];
    double beta = letdown.getPhase("gas").getBeta();
    for (int i = 0; i < components; i++) {
      amounts[i] = Math.max(0.0,
          letdown.getPhase(0).getComponent(i).getz() - beta * letdown.getPhase("gas").getComponent(i).getx());
    }
    liquid.setMolarComposition(amounts);
    liquid.setTotalFlowRate(fuelFlow * (1.0 - gasYield) / gasYield, "kg/hr");
    if (knockoutLiquidStream == null) {
      knockoutLiquidStream = new Stream(getName() + "_knockout_liquid", liquid);
    } else {
      knockoutLiquidStream.setThermoSystem(liquid);
    }
    knockoutLiquidStream.run(id);
  }

  /**
   * Find the temperature where the first liquid forms when dry gas is cooled at constant pressure. Bisection on the
   * phase split is used because it also works close to the cricondenbar.
   *
   * @param gas single-phase gas at delivery pressure
   * @param temperature gas temperature in °C
   * @return dew point in °C, or the lowest searched temperature when the gas stays dry
   */
  private static double calculateDewPoint(SystemInterface gas, double temperature) {
    double dry = temperature;
    double wet = Math.max(temperature - DEW_POINT_SEARCH_RANGE, -150.0);
    if (!formsLiquid(gas, wet)) {
      return wet;
    }
    while (dry - wet > 0.01) {
      double middle = 0.5 * (dry + wet);
      if (formsLiquid(gas, middle)) {
        wet = middle;
      } else {
        dry = middle;
      }
    }
    return dry;
  }

  /**
   * Check for liquid at a temperature.
   *
   * @param gas gas at delivery pressure
   * @param temperature temperature in °C
   * @return true when the flash gives more than one phase, or a liquid
   */
  private static boolean formsLiquid(SystemInterface gas, double temperature) {
    SystemInterface trial = gas.clone();
    trial.setTemperature(temperature, "C");
    new ThermodynamicOperations(trial).TPflash();
    return trial.getNumberOfPhases() > 1 || !trial.hasPhaseType("gas");
  }

  /**
   * Calculate heating value and Wobbe index with ISO 6976.
   *
   * @param gas fuel gas
   */
  private void calculateGasQuality(SystemInterface gas) {
    Standard_ISO6976 massBasis = new Standard_ISO6976(gas.clone(), 0, 15.55, "mass");
    massBasis.setReferenceState("real");
    massBasis.calculate();
    lowerHeatingValueMJkg = massBasis.getValue("InferiorCalorificValue") / 1000.0;
    Standard_ISO6976 volumeBasis = new Standard_ISO6976(gas.clone(), 15, 15, "volume");
    volumeBasis.setReferenceState("real");
    volumeBasis.calculate();
    wobbeIndex = volumeBasis.getValue("SuperiorWobbeIndex") / 1000.0;
  }

  /**
   * Gets the superheat required by the most demanding consumer.
   *
   * @return superheat above dew point [°C]; the gas turbine value when no consumer is defined
   */
  public double getRequiredSuperheat() {
    return consumers.stream().mapToDouble(c -> c.getType().getMinSuperheatC()).max()
        .orElse(ConsumerType.GAS_TURBINE.getMinSuperheatC());
  }

  /**
   * Gets the inlet flow that covers the present demand and the liquid removed in the knockout drum.
   *
   * @return inlet flow [kg/hr]
   */
  public double getRequiredInletFlow() {
    updateTotalDemand();
    return totalDemand / gasYield;
  }

  /**
   * Let the inlet flow decide the delivered flow. {@link FuelGasBalance} uses this to keep the mass balance closed.
   *
   * @param controlled true when the inlet flow is controlled to the demand
   */
  void setInletFlowControlled(boolean controlled) {
    inletFlowControlled = controlled;
  }

  /**
   * Gets the turbines connected as fuel consumers.
   *
   * @return turbines
   */
  List<GasTurbineUnit> getTurbines() {
    List<GasTurbineUnit> turbines = new ArrayList<GasTurbineUnit>();
    for (FuelGasConsumer consumer : consumers) {
      if (consumer instanceof TurbineConsumer) {
        turbines.add(((TurbineConsumer) consumer).turbine);
      }
    }
    return turbines;
  }

  // ============================================================================
  // Results
  // ============================================================================

  /**
   * Gets heater duty.
   *
   * @return heater duty [kW]
   */
  public double getHeaterDutyKW() {
    return heaterDutyKW;
  }

  /**
   * Gets JT cooling.
   *
   * @return JT cooling [°C]
   */
  public double getJTCooling() {
    return jtCoolingC;
  }

  /**
   * Gets Wobbe index.
   *
   * @return Wobbe index [MJ/Sm³]
   */
  public double getWobbeIndex() {
    return wobbeIndex;
  }

  /**
   * Gets lower heating value.
   *
   * @return LHV [MJ/kg]
   */
  public double getLowerHeatingValue() {
    return lowerHeatingValueMJkg;
  }

  /**
   * Gets dew point.
   *
   * @return dew point [°C]
   */
  public double getDewPoint() {
    return dewPointAtOutletPressure;
  }

  /**
   * Gets superheat.
   *
   * @return superheat above dew point [°C]
   */
  public double getSuperheat() {
    return superheatC;
  }

  /**
   * Checks if superheat is adequate.
   *
   * @param minSuperheat minimum required superheat [°C]
   * @return true if adequate
   */
  public boolean isSuperheatAdequate(double minSuperheat) {
    return superheatC >= minSuperheat;
  }

  /**
   * Calculate thermal power delivered.
   *
   * @return thermal power [MW]
   */
  public double getThermalPowerMW() {
    return totalDemand * lowerHeatingValueMJkg / 3600.0;
  }

  /**
   * Calculate annual fuel consumption.
   *
   * @param operatingHours annual operating hours
   * @return annual consumption [tonnes]
   */
  public double getAnnualConsumptionTonnes(double operatingHours) {
    return totalDemand * operatingHours / 1000.0;
  }

  /**
   * Gets results as JSON.
   *
   * @return JSON string
   */
  @Override
  public String toJson() {
    Map<String, Object> results = new LinkedHashMap<>();
    results.put("systemName", getName());

    Map<String, Object> inletConditions = new LinkedHashMap<>();
    inletConditions.put("pressureBarg", inletPressure);
    inletConditions.put("temperatureC", inletTemperature);
    inletConditions.put("flowRateKgh", totalDemand);
    results.put("inlet", inletConditions);

    Map<String, Object> outletConditions = new LinkedHashMap<>();
    outletConditions.put("pressureBarg", outletPressure);
    outletConditions.put("temperatureC", outletTemperature);
    outletConditions.put("dewPointC", dewPointAtOutletPressure);
    outletConditions.put("superheatC", superheatC);
    results.put("outlet", outletConditions);

    Map<String, Object> gasProperties = new LinkedHashMap<>();
    gasProperties.put("wobbeIndexMJSm3", wobbeIndex);
    gasProperties.put("lhvMJkg", lowerHeatingValueMJkg);
    gasProperties.put("thermalPowerMW", getThermalPowerMW());
    results.put("gasProperties", gasProperties);

    Map<String, Object> equipmentDuties = new LinkedHashMap<>();
    equipmentDuties.put("heaterDutyKW", heaterDutyKW);
    equipmentDuties.put("jtCoolingC", jtCoolingC);
    results.put("equipmentDuties", equipmentDuties);

    if (!consumers.isEmpty()) {
      List<Map<String, Object>> consumerList = new ArrayList<>();
      for (FuelGasConsumer c : consumers) {
        Map<String, Object> cmap = new LinkedHashMap<>();
        cmap.put("name", c.getName());
        cmap.put("type", c.getType().name());
        cmap.put("demandKgh", c.getDemandKgh());
        cmap.put("thermalPowerMW", c.getDemandKgh() * lowerHeatingValueMJkg / 3600.0);
        consumerList.add(cmap);
      }
      results.put("consumers", consumerList);
    }

    return new GsonBuilder().setPrettyPrinting().create().toJson(results);
  }

  // ============================================================================
  // Getters and Setters
  // ============================================================================

  /**
   * Gets outlet pressure.
   *
   * @return pressure [barg]
   */
  public double getOutletPressure() {
    return outletPressure;
  }

  /**
   * Sets outlet pressure.
   *
   * @param pressure pressure [barg]; consumers added later do not change it
   */
  public void setOutletPressure(double pressure) {
    this.outletPressure = pressure;
    this.outletPressureSet = true;
  }

  /**
   * Gets outlet temperature.
   *
   * @return temperature [°C]
   */
  public double getOutletTemperature() {
    return outletTemperature;
  }

  /**
   * Sets the lowest delivery temperature. The gas is heated further when the required superheat needs it.
   *
   * @param temperature temperature [°C]
   */
  public void setOutletTemperature(double temperature) {
    this.outletTemperature = temperature;
    this.minimumOutletTemperature = temperature;
  }

  /**
   * Gets total fuel demand.
   *
   * @return demand [kg/hr]
   */
  public double getTotalDemand() {
    return totalDemand;
  }

  /**
   * Sets total fuel demand.
   *
   * @param demand demand [kg/hr]
   */
  public void setTotalDemand(double demand) {
    this.totalDemand = demand;
  }

  /**
   * Gets consumers list.
   *
   * @return list of consumers
   */
  public List<FuelGasConsumer> getConsumers() {
    return new ArrayList<>(consumers);
  }

  // ============================================================================
  // Inner Classes
  // ============================================================================

  /**
   * Fuel gas consumer (equipment using fuel gas).
   */
  public static class FuelGasConsumer implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String name;
    private final ConsumerType type;
    private double demandKgh;
    private boolean isRunning;
    private double efficiencyPercent;

    /**
     * Creates a fuel gas consumer.
     *
     * @param name consumer name
     * @param type consumer type
     * @param demandKgh fuel demand [kg/hr]
     */
    public FuelGasConsumer(String name, ConsumerType type, double demandKgh) {
      this.name = name;
      this.type = type;
      this.demandKgh = demandKgh;
      this.isRunning = true;
      this.efficiencyPercent = 85.0;
    }

    /**
     * Gets name.
     *
     * @return name
     */
    public String getName() {
      return name;
    }

    /**
     * Gets type.
     *
     * @return consumer type
     */
    public ConsumerType getType() {
      return type;
    }

    /**
     * Gets demand.
     *
     * @return demand [kg/hr]
     */
    public double getDemandKgh() {
      return isRunning ? demandKgh : 0.0;
    }

    /**
     * Sets demand.
     *
     * @param demand demand [kg/hr]
     */
    public void setDemandKgh(double demand) {
      this.demandKgh = demand;
    }

    /**
     * Checks if running.
     *
     * @return true if running
     */
    public boolean isRunning() {
      return isRunning;
    }

    /**
     * Sets running state.
     *
     * @param running true if running
     */
    public void setRunning(boolean running) {
      this.isRunning = running;
    }

    /**
     * Gets efficiency.
     *
     * @return efficiency [%]
     */
    public double getEfficiencyPercent() {
      return efficiencyPercent;
    }

    /**
     * Sets efficiency.
     *
     * @param efficiency efficiency [%]
     */
    public void setEfficiencyPercent(double efficiency) {
      this.efficiencyPercent = efficiency;
    }

    /**
     * Calculate useful thermal output.
     *
     * @param lhvMJkg lower heating value [MJ/kg]
     * @return useful thermal power [kW]
     */
    public double getUsefulThermalPowerKW(double lhvMJkg) {
      return demandKgh * lhvMJkg * efficiencyPercent / 100.0 / 3.6;
    }
  }

  /** Consumer whose demand is the calculated fuel flow of a gas turbine. */
  private static final class TurbineConsumer extends FuelGasConsumer {
    private static final long serialVersionUID = 1L;
    private final GasTurbineUnit turbine;

    /**
     * Constructor.
     *
     * @param turbine gas turbine
     */
    private TurbineConsumer(GasTurbineUnit turbine) {
      super(turbine.getName(), ConsumerType.GAS_TURBINE, 0.0);
      this.turbine = turbine;
    }

    /** {@inheritDoc} */
    @Override
    public double getDemandKgh() {
      return isRunning() ? turbine.getFuelMassFlowKgPerHr() : 0.0;
    }
  }
}
