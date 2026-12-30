package neqsim.process.equipment.heatexchanger;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleUnaryOperator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Dryer for removing moisture from wet solids or liquid streams.
 *
 * <p>
 * Models various drying equipment including drum dryers, spray dryers, and flash dryers. The dryer evaporates volatile
 * components (typically water) from the feed. Give either the outlet temperature or the target moisture:
 * </p>
 *
 * <ul>
 * <li>With an outlet temperature, the moisture of the product is a result. A warning is logged if it is above the
 * target.</li>
 * <li>Without an outlet temperature, the dryer finds the temperature that gives the target moisture.</li>
 * </ul>
 *
 * <p>
 * The drying process is modeled as a heated flash: the feed is heated to generate vapor, which is separated from the
 * dried product. Product and vapor are in equilibrium, and no drying air is included.
 * </p>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * Dryer dryer = new Dryer("Product Dryer", wetFeedStream);
 * dryer.setDryerType("drum");
 * dryer.setTargetMoistureContent(0.05); // 5 weight % moisture, the temperature is calculated
 * dryer.run();
 *
 * StreamInterface driedProduct = dryer.getDriedProductStream();
 * StreamInterface vapor = dryer.getVaporStream();
 * </pre>
 *
 * @author NeqSim team
 * @version 1.0
 */
public class Dryer extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(Dryer.class);

  /** Largest accepted error of the product moisture as mass fraction. */
  private static final double MOISTURE_TOLERANCE = 1.0e-7;

  /** Highest temperature in the search for the target moisture in K. */
  private static final double MAX_TEMPERATURE = 900.0;

  /** Inlet wet feed stream. */
  private StreamInterface inletStream;

  /** Dried product outlet stream. */
  private StreamInterface driedProductStream;

  /** Vapor (moisture) outlet stream. */
  private StreamInterface vaporStream;

  /** Type of dryer: "drum", "spray", "flash", "rotary". */
  private String dryerType = "drum";

  /** Outlet temperature of the dried product in Kelvin. */
  private double outletTemperature = Double.NaN;

  /** Target moisture content (mass fraction) in dried product. */
  private double targetMoistureContent = 0.10;

  /** Name of the component that is counted as moisture. */
  private String moistureComponent = "water";

  /** Mass fraction of moisture in the dried product (calculated). */
  private double productMoistureContent = Double.NaN;

  /** Heating medium temperature (steam) in Kelvin. */
  private double heatingTemperature = 273.15 + 150.0;

  /** Overall heat transfer coefficient in W/(m2*K). */
  private volatile double overallHeatTransferCoefficient = 200.0;

  /** Heat transfer area in m2. */
  private volatile double heatTransferArea = 0.0;

  /** Thermal efficiency (fraction of heat input used for evaporation). */
  private double thermalEfficiency = 0.85;

  /** Heat duty for drying in Watts. */
  private double heatDuty = 0.0;

  /** Specific energy consumption in kWh per kg moisture evaporated, NaN if nothing evaporates. */
  private double specificEnergy = Double.NaN;

  /** Pressure drop in bar. */
  private double pressureDrop = 0.0;

  /**
   * Constructor for Dryer.
   *
   * @param name name of the dryer
   */
  public Dryer(String name) {
    super(name);
  }

  /**
   * Constructor for Dryer with inlet stream.
   *
   * @param name name of the dryer
   * @param inletStream the wet feed stream
   */
  public Dryer(String name, StreamInterface inletStream) {
    super(name);
    setInletStream(inletStream);
  }

  /**
   * Set the inlet stream.
   *
   * @param inletStream the feed stream
   */
  public void setInletStream(StreamInterface inletStream) {
    this.inletStream = inletStream;
    SystemInterface sys = inletStream.getThermoSystem().clone();
    driedProductStream = new Stream(getName() + " dried product", sys);
    vaporStream = new Stream(getName() + " vapor", sys.clone());
  }

  /**
   * Get the inlet stream.
   *
   * @return inlet stream
   */
  public StreamInterface getInletStream() {
    return inletStream;
  }

  /**
   * Get the dried product stream.
   *
   * @return dried product stream
   */
  public StreamInterface getDriedProductStream() {
    return driedProductStream;
  }

  /**
   * Get the vapor (moisture) stream.
   *
   * @return vapor stream
   */
  public StreamInterface getVaporStream() {
    return vaporStream;
  }

  /** {@inheritDoc} */
  @Override
  public java.util.List<StreamInterface> getInletStreams() {
    if (inletStream == null) {
      return java.util.Collections.emptyList();
    }
    return java.util.Collections.singletonList(inletStream);
  }

  /** {@inheritDoc} */
  @Override
  public java.util.List<StreamInterface> getOutletStreams() {
    java.util.List<StreamInterface> out = new java.util.ArrayList<>();
    if (driedProductStream != null) {
      out.add(driedProductStream);
    }
    if (vaporStream != null) {
      out.add(vaporStream);
    }
    return out;
  }

  /**
   * Set the dryer type.
   *
   * @param type dryer type: "drum", "spray", "flash", "rotary"
   */
  public void setDryerType(String type) {
    this.dryerType = type;
  }

  /**
   * Get the dryer type.
   *
   * @return dryer type
   */
  public String getDryerType() {
    return dryerType;
  }

  /**
   * Set the outlet temperature of dried product.
   *
   * @param temperatureK temperature in Kelvin, or NaN to calculate it from the target moisture
   */
  public void setOutletTemperature(double temperatureK) {
    this.outletTemperature = temperatureK;
  }

  /**
   * Set the outlet temperature with unit.
   *
   * @param temperature temperature value
   * @param unit temperature unit ("K", "C", "F")
   */
  public void setOutletTemperature(double temperature, String unit) {
    if ("C".equalsIgnoreCase(unit)) {
      this.outletTemperature = temperature + 273.15;
    } else if ("F".equalsIgnoreCase(unit)) {
      this.outletTemperature = (temperature - 32.0) * 5.0 / 9.0 + 273.15;
    } else {
      this.outletTemperature = temperature;
    }
  }

  /**
   * Get the specified outlet temperature in Kelvin. The calculated temperature is that of the product stream.
   *
   * @return outlet temperature, or NaN if it is calculated from the target moisture
   */
  public double getOutletTemperature() {
    return outletTemperature;
  }

  /**
   * Set the target moisture content in the dried product.
   *
   * @param moistureFraction mass fraction of moisture (0.0 to 1.0)
   * @throws IllegalArgumentException if the fraction is outside 0.0 to 1.0
   */
  public void setTargetMoistureContent(double moistureFraction) {
    if (!(moistureFraction >= 0.0 && moistureFraction <= 1.0)) {
      throw new IllegalArgumentException("Moisture content must be between 0 and 1, got " + moistureFraction);
    }
    this.targetMoistureContent = moistureFraction;
  }

  /**
   * Get the target moisture content.
   *
   * @return target moisture fraction
   */
  public double getTargetMoistureContent() {
    return targetMoistureContent;
  }

  /**
   * Set the component that is counted as moisture. The standard is water.
   *
   * @param componentName component name
   */
  public void setMoistureComponent(String componentName) {
    this.moistureComponent = componentName;
  }

  /**
   * Get the component that is counted as moisture.
   *
   * @return component name
   */
  public String getMoistureComponent() {
    return moistureComponent;
  }

  /**
   * Get the calculated moisture content of the dried product.
   *
   * @return mass fraction of moisture, or NaN if there is no product or the dryer has not been run
   */
  public double getProductMoistureContent() {
    return productMoistureContent;
  }

  /**
   * Set the thermal efficiency.
   *
   * @param efficiency efficiency fraction (above 0.0, up to 1.0)
   * @throws IllegalArgumentException if the efficiency is outside these limits
   */
  public void setThermalEfficiency(double efficiency) {
    if (!(efficiency > 0.0 && efficiency <= 1.0)) {
      throw new IllegalArgumentException("Thermal efficiency must be above 0 and at most 1, got " + efficiency);
    }
    this.thermalEfficiency = efficiency;
  }

  /**
   * Get the thermal efficiency.
   *
   * @return thermal efficiency
   */
  public double getThermalEfficiency() {
    return thermalEfficiency;
  }

  /**
   * Set the pressure drop.
   *
   * @param dP pressure drop in bar
   */
  public void setPressureDrop(double dP) {
    this.pressureDrop = dP;
  }

  /**
   * Get the pressure drop.
   *
   * @return pressure drop in bar
   */
  public double getPressureDrop() {
    return pressureDrop;
  }

  /**
   * Sizes the heating surface of a contact dryer using its solved heat input, the specified effective mean
   * utility-to-product driving temperature difference and the design overall coefficient.
   *
   * @param overallCoefficient overall coefficient for this material and dryer in W/(m2 K)
   * @param effectiveDeltaTK effective mean temperature difference in K
   * @return heat transfer area in m2
   */
  public double sizeHeatingSurface(double overallCoefficient, double effectiveDeltaTK) {
    if (!Double.isFinite(overallCoefficient) || overallCoefficient <= 0.0 || !Double.isFinite(effectiveDeltaTK)
        || effectiveDeltaTK <= 0.0) {
      throw new IllegalArgumentException("Use a positive design overall coefficient and effective driving temperature");
    }
    if (getCalculationIdentifier() == null || !Double.isFinite(heatDuty) || heatDuty <= 0.0) {
      throw new IllegalStateException("Run the dryer with a positive heating duty before sizing");
    }
    overallHeatTransferCoefficient = overallCoefficient;
    heatTransferArea = heatDuty / (overallCoefficient * effectiveDeltaTK);
    return heatTransferArea;
  }

  /**
   * Get the heat duty for drying.
   *
   * @return heat duty in Watts
   */
  public double getHeatDuty() {
    return heatDuty;
  }

  /**
   * Get the heat duty in the specified unit.
   *
   * @param unit unit ("W", "kW", "MW")
   * @return heat duty
   */
  public double getHeatDuty(String unit) {
    if ("kW".equalsIgnoreCase(unit)) {
      return heatDuty / 1000.0;
    } else if ("MW".equalsIgnoreCase(unit)) {
      return heatDuty / 1.0e6;
    }
    return heatDuty;
  }

  /**
   * Get the specific energy consumption.
   *
   * @return heat duty divided by evaporated moisture in kWh/kg, or NaN if no moisture evaporates
   */
  public double getSpecificEnergy() {
    return specificEnergy;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if the outlet pressure is not positive, or if no outlet temperature is given and the
   * target moisture cannot be reached
   */
  @Override
  public void run(UUID id) {
    SystemInterface feed = inletStream.getThermoSystem().clone();
    double pressure = feed.getPressure() - pressureDrop;
    if (!(pressure > 0.0)) {
      throw new IllegalStateException(
          "Dryer '" + getName() + "' has a pressure drop of " + pressureDrop + " bar, which is more than the pressure");
    }
    if (!(feed.getTotalNumberOfMoles() > 0.0)) {
      setEmptyResult(feed);
      setCalculationIdentifier(id);
      return;
    }
    // Just above the bubble point the flash needs the stability check to see that vapor forms.
    feed.setMultiPhaseCheck(true);
    feed.init(3);
    double inletEnthalpy = feed.getEnthalpy();
    feed.setPressure(pressure);

    boolean temperatureIsGiven = !Double.isNaN(outletTemperature);
    double temperature = temperatureIsGiven ? outletTemperature : findDryingTemperature(feed);
    SystemInterface dried = flash(feed, temperature);
    VaporLiquidSplit split = new VaporLiquidSplit(dried);
    productMoistureContent = split.hasLiquid() ? moistureFraction(split.getLiquid()) : Double.NaN;
    warnAboutProduct(split, temperatureIsGiven);

    heatDuty = (dried.getEnthalpy() - inletEnthalpy) / thermalEfficiency;
    double evaporatedMoisture = split.hasVapor() ? moistureMass(split.getVapor()) : 0.0;
    // W / (kg/s) is J/kg, and one kWh is 3.6e6 J.
    specificEnergy = evaporatedMoisture > 0.0 ? heatDuty / evaporatedMoisture / 3.6e6 : Double.NaN;

    setOutlet(driedProductStream, split.getLiquid(), split.hasLiquid());
    setOutlet(vaporStream, split.getVapor(), split.hasVapor());
    setCalculationIdentifier(id);
  }

  /**
   * Sets zero flow in both outlets for a feed without flow.
   *
   * @param feed feed fluid without flow
   */
  private void setEmptyResult(SystemInterface feed) {
    driedProductStream.setThermoSystem(feed);
    vaporStream.setThermoSystem(feed.clone());
    heatDuty = 0.0;
    specificEnergy = Double.NaN;
    productMoistureContent = Double.NaN;
  }

  /**
   * Sets the fluid of an outlet stream.
   *
   * @param stream outlet stream
   * @param fluid outlet fluid
   * @param hasFlow false if the fluid has zero flow, and then no properties are calculated
   */
  private static void setOutlet(StreamInterface stream, SystemInterface fluid, boolean hasFlow) {
    if (hasFlow) {
      fluid.initProperties();
    }
    stream.setThermoSystem(fluid);
  }

  /**
   * Tells the user about a product that is missing or wetter than the target.
   *
   * @param split outlets
   * @param temperatureIsGiven true if the user has given the outlet temperature
   */
  private void warnAboutProduct(VaporLiquidSplit split, boolean temperatureIsGiven) {
    if (!split.hasLiquid()) {
      logger.warn("Dryer '{}' evaporates the whole feed, so there is no dried product", getName());
    } else if (temperatureIsGiven && productMoistureContent > targetMoistureContent + MOISTURE_TOLERANCE) {
      logger
          .warn("Dryer '{}': the product has {} mass fraction moisture at the given outlet temperature, more than the "
              + "target {}", getName(), productMoistureContent, targetMoistureContent);
    }
  }

  /**
   * Flash at the outlet pressure.
   *
   * @param feed feed at the outlet pressure; not changed
   * @param temperature temperature in K
   * @return new flashed fluid
   */
  private static SystemInterface flash(SystemInterface feed, double temperature) {
    SystemInterface fluid = feed.clone();
    fluid.setTemperature(temperature);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return fluid;
  }

  /**
   * Finds the outlet temperature that gives the target moisture.
   *
   * <p>
   * The temperature is raised from the feed temperature in growing steps until the product is dry enough or everything
   * has evaporated. Then the interval of the last step is closed. A feed that is already dry enough is not heated.
   * </p>
   *
   * @param feed feed at the outlet pressure
   * @return temperature in K
   */
  private double findDryingTemperature(SystemInterface feed) {
    if (!(moistureMass(feed) > 0.0)) {
      return feed.getTemperature();
    }
    DoubleUnaryOperator excess = temperature -> excessMoisture(feed, temperature);
    double lower = feed.getTemperature();
    double lowerExcess = excess.applyAsDouble(lower);
    if (lowerExcess <= MOISTURE_TOLERANCE) {
      return lower;
    }
    double step = 10.0;
    double upper = lower + step;
    double upperExcess = excess.applyAsDouble(upper);
    while (upperExcess > MOISTURE_TOLERANCE && upper < MAX_TEMPERATURE) {
      lower = upper;
      lowerExcess = upperExcess;
      step *= 1.5;
      upper += step;
      upperExcess = excess.applyAsDouble(upper);
    }
    if (Math.abs(upperExcess) <= MOISTURE_TOLERANCE) {
      return upper;
    }
    double temperature = upperExcess < 0.0
        ? BracketedRootFinder.solve(excess, lower, lowerExcess, upper, upperExcess, MOISTURE_TOLERANCE)
        : Double.NaN;
    if (Double.isNaN(temperature)) {
      throw new IllegalStateException("Dryer '" + getName() + "' cannot reach the target moisture "
          + targetMoistureContent + ": the whole feed evaporates before the product is dry enough. Give an outlet "
          + "temperature, a higher target, or a feed with a component that does not evaporate.");
    }
    return temperature;
  }

  /**
   * Moisture of the product above the target.
   *
   * @param feed feed at the outlet pressure
   * @param temperature temperature in K
   * @return difference in mass fraction. When everything evaporates it is the value for a fully dry product, minus a
   * small number to keep it negative for the target zero
   */
  private double excessMoisture(SystemInterface feed, double temperature) {
    VaporLiquidSplit split = new VaporLiquidSplit(flash(feed, temperature));
    double moisture = split.hasLiquid() ? moistureFraction(split.getLiquid()) : -2.0 * MOISTURE_TOLERANCE;
    return moisture - targetMoistureContent;
  }

  /**
   * Mass flow of moisture in a fluid.
   *
   * @param fluid fluid
   * @return mass flow in kg/s, zero if the fluid does not have the moisture component
   */
  private double moistureMass(SystemInterface fluid) {
    if (!fluid.hasComponent(moistureComponent)) {
      return 0.0;
    }
    return fluid.getComponent(moistureComponent).getNumberOfmoles()
        * fluid.getComponent(moistureComponent).getMolarMass();
  }

  /**
   * Mass fraction of moisture in a fluid.
   *
   * @param fluid fluid with flow
   * @return mass fraction
   */
  private double moistureFraction(SystemInterface fluid) {
    double total = 0.0;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      total += fluid.getComponent(i).getNumberOfmoles() * fluid.getComponent(i).getMolarMass();
    }
    return moistureMass(fluid) / total;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(toMap());
  }

  /**
   * Get a map representation of the dryer.
   *
   * @return map of properties
   */
  private Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("name", getName());
    map.put("type", "Dryer");
    map.put("dryerType", dryerType);
    if (heatTransferArea > 0.0) {
      map.put("designHeatingSurface_m2", heatTransferArea);
      map.put("designOverallCoefficient_W_m2K", overallHeatTransferCoefficient);
    }
    map.put("targetMoistureContent", targetMoistureContent);
    map.put("productMoistureContent", productMoistureContent);
    map.put("thermalEfficiency", thermalEfficiency);
    map.put("heatDuty_W", heatDuty);
    map.put("specificEnergy_kWh_kg", specificEnergy);
    map.put("pressureDrop_bar", pressureDrop);
    if (!Double.isNaN(outletTemperature)) {
      map.put("outletTemperature_K", outletTemperature);
    }
    return map;
  }
}
