package neqsim.process.equipment.powergeneration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.design.AutoSizeable;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.EnergyPort;
import neqsim.process.equipment.stream.EnergyPortDirection;
import neqsim.process.equipment.stream.EnergyPortMode;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.compressor.CompressorMechanicalDesign;
import neqsim.process.mechanicaldesign.compressor.CompressorMechanicalDesignResponse;
import neqsim.process.mechanicaldesign.powergeneration.PowerGenerationMechanicalDesign;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.humidair.HumidAir;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.TemperatureUnit;

/**
 * Gas turbine model with integrated air compression, combustion, and expansion.
 *
 * <p>
 * Implements {@link CapacityConstrainedEquipment} and {@link AutoSizeable} for integration with the production
 * optimization framework. Capacity constraints track power output vs rated capacity and thermal efficiency.
 * </p>
 *
 * <p>
 * Without a specified thermal efficiency, the power comes from a detailed cycle of air compressor, combustor and
 * expander. The expander has an isentropic efficiency of 0.88 by default
 * ({@link #setExpanderIsentropicEfficiency(double)}). The air compressor is ideal until
 * {@code airCompressor.setIsentropicEfficiency(...)} is called, and the combustor has no pressure loss until
 * {@link #setCombustorPressureLossFraction(double)} is called.
 * </p>
 *
 * @author asmund
 * @version $Id: $Id
 */
public class GasTurbine extends TwoPortEquipment implements CapacityConstrainedEquipment, AutoSizeable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Molar mass of CO2 in kg/mol. */
  private static final double CO2_MOLAR_MASS = 0.0440095;
  /** Lowest accepted air temperature in K (-60 C). */
  private static final double LOWEST_AIR_TEMPERATURE = 213.15;
  /** Highest accepted air temperature in K (60 C). */
  private static final double HIGHEST_AIR_TEMPERATURE = 333.15;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Compressor.class);

  public SystemInterface thermoSystem;
  public StreamInterface airStream;
  public Compressor airCompressor;
  public double combustionpressure = 2.5;
  /** Smallest mol air per mol fuel, before the oxygen demand of the fuel is known. */
  private static final double SMALLEST_AIR_GAS_RATIO = 2.8;
  double airGasRatio = SMALLEST_AIR_GAS_RATIO;
  /**
   * Excess-air factor applied on top of the stoichiometric air demand. Gas turbines run with large excess air
   * (typically 2-3x stoichiometric) to limit the turbine inlet temperature.
   */
  private double excessAirFactor = 2.5;
  /** Default isentropic efficiency of the expander, typical for an industrial gas turbine. */
  private static final double DEFAULT_EXPANDER_EFFICIENCY = 0.88;
  /** Isentropic efficiency of the expander in the detailed cycle; zero in a turbine saved before this field existed. */
  private double expanderIsentropicEfficiency = DEFAULT_EXPANDER_EFFICIENCY;
  /** Pressure loss in the combustor of the detailed cycle, as a fraction of the combustion pressure. */
  private double combustorPressureLossFraction = 0.0;
  double expanderPower = 0.0;
  double compressorPower = 0.0;
  private double heat = 0.0;

  /**
   * Optional simple-cycle thermal efficiency (net shaft power / fuel lower heating value). When set to a value in (0,
   * 1], {@link #run(UUID)} reports {@link #getPower()} directly from the fuel LHV, giving a realistic driver power for
   * screening studies independent of the detailed air-compressor / expander pressure-ratio assumptions. The default of
   * 0 keeps the detailed Brayton-cycle power balance.
   */
  private volatile double thermalEfficiency = 0.0;

  /** Last successful detailed-cycle result, kept separate from the simple-cycle input. */
  private volatile double calculatedThermalEfficiency;

  public double power = 0.0;

  /** Fuel lower heating value rate used by the current turbine calculation, in W. */
  private volatile double fuelEnergyInput;

  /**
   * Returns the fuel input on the same basis as the turbine efficiency, without another ISO 6976 calculation. The
   * detailed combustor uses the 0 C reference, while specified efficiency and power demand use 15.55 C.
   *
   * @return lower heating value rate in W
   */
  public double getFuelEnergyInput() {
    return fuelEnergyInput;
  }

  /**
   * Required net shaft/electric power in Watts for the inverse (power-demand) mode. When {@link #powerDemandMode} is
   * {@code true}, {@link #run(UUID)} sizes the fuel flow to deliver this power from the fuel lower heating value and
   * {@link #thermalEfficiency}, so the fuel-gas consumption always matches the driven load as the process solves.
   */
  private double requiredPower = 0.0;

  /** When {@code true} the turbine runs in inverse (power-demand) mode; see {@link #requiredPower}. */
  private boolean powerDemandMode = false;

  /**
   * Shaft loads (compressors) driven by this turbine. In power-demand mode their {@link Compressor#getPower()} is
   * summed with {@link #auxiliaryPowerW} to size the required power, so the fuel gas automatically tracks the driven
   * duty as the process solves. The loads must be run before this turbine.
   */
  private final List<Compressor> drivenLoads = new ArrayList<Compressor>();

  /** Fixed auxiliary (generator / utility / pump) load in Watts added to the driven-load sum. */
  private double auxiliaryPowerW = 0.0;

  /** Rated (maximum) power output in Watts. Used for capacity constraint calculations. */
  private double ratedPowerW = 0.0;

  /** Whether this equipment has been auto-sized. */
  private boolean autoSized = false;

  /** Storage for capacity constraints. */
  private final Map<String, CapacityConstraint> capacityConstraints = new LinkedHashMap<String, CapacityConstraint>();

  /**
   * Constructor for GasTurbine.
   */
  public GasTurbine() {
    this("GasTurbine");
  }

  /**
   * Constructor for GasTurbine.
   *
   * @param name a {@link java.lang.String} object
   */
  public GasTurbine(String name) {
    super(name);
    registerEnergyPort("shaftPower", EnergyType.SHAFT_WORK, EnergyPortDirection.OUTPUT, EnergyPortMode.CALCULATED);
    registerEnergyPort("exhaustHeat", EnergyType.HEAT, EnergyPortDirection.OUTPUT, EnergyPortMode.CALCULATED);
    SystemInterface airThermoSystem = new neqsim.thermo.Fluid().create("combustion air");
    airThermoSystem.createDatabase(true);
    // airThermoSystem.display();
    airStream = new Stream("airStream", airThermoSystem);
    airStream.setPressure(ThermodynamicConstantsInterface.referencePressure);
    airStream.setTemperature(288.15, "K");
    airCompressor = new Compressor("airCompressor", airStream);
  }

  /**
   * Constructor for GasTurbine.
   *
   * @param name a {@link java.lang.String} object
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public GasTurbine(String name, StreamInterface inletStream) {
    this(name);
    setInletStream(inletStream);
  }

  /** {@inheritDoc} */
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
      if (drivenLoads.isEmpty() && auxiliaryPowerW <= 0.0) {
        requiredPower = 0.0;
        powerDemandMode = false;
      }
    }
  }

  /**
   * Sets the temperature and humidity of the air that the turbine takes in. The default is air at 15 C with 1 mol%
   * water, which is about 60 % relative humidity.
   *
   * <p>
   * The water content is the relative humidity times the saturation pressure of water, divided by the air pressure of 1
   * atm. Below 0 C it is the saturation pressure over ice. The other components keep their relative amounts, so an air
   * composition that the user has given in {@link #airStream} is kept. Run the turbine afterwards. {@link #getHeat()}
   * still counts exhaust heat down to 15 C.
   * </p>
   *
   * @param temperature air temperature, from -60 to 60 C
   * @param unit temperature unit: "K", "C", "R" or "F"
   * @param relativeHumidity relative humidity from 0 (dry) to 1 (saturated)
   * @throws IllegalArgumentException if the temperature or the humidity is outside its range, or if the air has no
   * water component
   */
  public void setAmbientAir(double temperature, String unit, double relativeHumidity) {
    double temperatureK = new TemperatureUnit(temperature, unit).getValue("K");
    if (!(temperatureK >= LOWEST_AIR_TEMPERATURE && temperatureK <= HIGHEST_AIR_TEMPERATURE)) {
      throw new IllegalArgumentException(
          "GasTurbine " + getName() + ": air temperature must be from -60 to 60 C, but is " + temperature + " " + unit);
    }
    if (!(relativeHumidity >= 0.0 && relativeHumidity <= 1.0)) {
      throw new IllegalArgumentException(
          "GasTurbine " + getName() + ": relative humidity must be from 0 to 1, but is " + relativeHumidity);
    }
    SystemInterface air = airStream.getThermoSystem();
    if (!air.hasComponent("water")) {
      throw new IllegalArgumentException(
          "GasTurbine " + getName() + ": the air in airStream has no water component to hold the humidity");
    }
    double airPressurePa = ThermodynamicConstantsInterface.referencePressure * 1.0e5;
    double waterFraction = relativeHumidity * HumidAir.saturationPressureWater(temperatureK) / airPressurePa;
    air.setMolarComposition(withWaterFraction(air, waterFraction));
    airStream.setTemperature(temperatureK, "K");
    // The ratio only grows during runs, so a ratio sized for the earlier air must not stay.
    airGasRatio = SMALLEST_AIR_GAS_RATIO;
  }

  /**
   * Composition of an air fluid with another water content. The dry components keep their relative amounts.
   *
   * @param air air fluid with a water component
   * @param waterFraction wanted mole fraction of water
   * @return mole fractions in the component order of the fluid
   */
  private static double[] withWaterFraction(SystemInterface air, double waterFraction) {
    double dryScale = (1.0 - waterFraction) / (1.0 - air.getComponent("water").getz());
    double[] composition = new double[air.getNumberOfComponents()];
    for (int i = 0; i < composition.length; i++) {
      boolean isWater = "water".equals(air.getComponent(i).getComponentName());
      composition[i] = isWater ? waterFraction : air.getComponent(i).getz() * dryScale;
    }
    return composition;
  }

  private PowerGenerationMechanicalDesign turbineDesign;
  private CompressorMechanicalDesign compatibleDesign;

  /**
   * Returns the package calculation for the turbine and optional waste-heat recovery unit.
   *
   * @return retained gas turbine package design
   */
  public PowerGenerationMechanicalDesign getTurbineMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> turbineDesign,
        () -> turbineDesign = new PowerGenerationMechanicalDesign(this));
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    getMechanicalDesign();
  }

  /**
   * Returns the turbine package sizing through the original compressor-typed method signature.
   *
   * @return package design exposed through the legacy mechanical-design interface
   * @see #getTurbineMechanicalDesign()
   */
  @Override
  public CompressorMechanicalDesign getMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> compatibleDesign,
        () -> compatibleDesign = new TurbinePackageAdapter(this));
  }

  /**
   * Preserves the public return type of the legacy turbine method while routing normal mechanical design to its
   * package.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static class TurbinePackageAdapter extends CompressorMechanicalDesign {
    private static final long serialVersionUID = 1000L;

    /**
     * Links the legacy method to the turbine package.
     *
     * @param turbine owner of both mechanical design views
     */
    TurbinePackageAdapter(GasTurbine turbine) {
      super(turbine);
      costEstimate = turbine.getTurbineMechanicalDesign().getCostEstimate();
    }

    /**
     * Returns the turbine attached to the inherited design.
     *
     * @return owning gas turbine
     */
    private GasTurbine turbine() {
      return (GasTurbine) getProcessEquipment();
    }

    /** {@inheritDoc} */
    @Override
    public boolean equals(Object other) {
      return this == other;
    }

    /** {@inheritDoc} */
    @Override
    public int hashCode() {
      return System.identityHashCode(this);
    }

    /** {@inheritDoc} */
    @Override
    public void setMaxDesignPower(double powerKW) {
      turbine().getTurbineMechanicalDesign().setMaxDesignPower(powerKW);
      super.setMaxDesignPower(powerKW);
    }

    /** {@inheritDoc} */
    @Override
    public void calcDesign() {
      PowerGenerationMechanicalDesign design = turbine().getTurbineMechanicalDesign();
      design.calcDesign();
      super.setMaxDesignPower(design.getPower());
      setWeightTotal(design.getWeightTotal());
      setModuleLength(design.getModuleLength());
      setModuleWidth(design.getModuleWidth());
      setModuleHeight(design.getModuleHeight());
    }

    /** {@inheritDoc} */
    @Override
    public void setDesign() {
      calcDesign();
      if (getPower() > 0.0) {
        turbine().setRatedPower(getPower(), "kW");
      }
    }

    /** {@inheritDoc} */
    @Override
    public CompressorMechanicalDesignResponse getResponse() {
      CompressorMechanicalDesignResponse response = new CompressorMechanicalDesignResponse();
      response.populateFromMechanicalDesign(this);
      response.addSpecificParameter("turbineClass", turbine().getTurbineMechanicalDesign().getTurbineClass());
      response.addSpecificParameter("ratedShaftPower_kW", getPower());
      return response;
    }

    /** {@inheritDoc} */
    @Override
    public CompressorValidationResult validateDesign() {
      CompressorValidationResult result = new CompressorValidationResult();
      if (getPower() <= 0.0 || getWeightTotal() <= 0.0) {
        result.setValid(false);
        result.addIssue("No turbine package sizing result; calculate a case with fuel or a specified nameplate");
      }
      return result;
    }
  }

  /**
   * Getter for the field <code>heat</code>.
   *
   * <p>
   * Returns positive exhaust heat rejected by the turbine cooler (the energy a HRSG or bottoming cycle could recover).
   * </p>
   *
   * @return exhaust heat duty in watts (W)
   */
  public double getHeat() {
    return heat;
  }

  /**
   * Getter for the field <code>power</code>.
   *
   * <p>
   * Returns the net shaft power available to the load, computed as the expander work minus the internal air-compressor
   * work. A positive value means the turbine delivers net power.
   * </p>
   *
   * @return net shaft power in watts (W)
   */
  public double getPower() {
    return power;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Setter for the field <code>inletStream</code>.
   * </p>
   */
  @Override
  public void setInletStream(StreamInterface inletStream) {
    this.inStream = inletStream;
    try {
      this.outStream = inletStream.clone(this.getName() + " out stream");
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    calculatedThermalEfficiency = 0.0;
    fuelEnergyInput = 0.0;
    EnergyPort shaftPowerPort = getEnergyPort("shaftPower");
    if (shaftPowerPort.isConnected() && shaftPowerPort.getMode() == EnergyPortMode.SPECIFICATION) {
      requiredPower = shaftPowerPort.getPowerMagnitude();
      powerDemandMode = true;
    }
    if (powerDemandMode || !drivenLoads.isEmpty() || auxiliaryPowerW > 0.0) {
      runPowerDemand(id);
      return;
    }
    thermoSystem = inStream.getThermoSystem().clone();

    // Size the combustion-air flow from the fuel's stoichiometric oxygen demand plus excess air so
    // there is always enough oxygen for complete combustion. A fixed air/gas ratio (the legacy
    // default of 2.8) is sub-stoichiometric for methane and drives the oxygen inventory negative.
    double o2FractionInAir = getOxygenMoleFractionInAir();
    double o2PerMolFuel = calcStoichiometricOxygenDemand();
    if (o2FractionInAir > 0.0 && o2PerMolFuel > 0.0) {
      double requiredAirGasRatio = o2PerMolFuel / o2FractionInAir * excessAirFactor;
      this.airGasRatio = Math.max(this.airGasRatio, requiredAirGasRatio);
    }

    airStream.setFlowRate(thermoSystem.getFlowRate("mole/sec") * airGasRatio, "mole/sec");
    airStream.setPressure(ThermodynamicConstantsInterface.referencePressure);
    airStream.run(id);

    airCompressor.setInletStream(airStream);
    airCompressor.setOutletPressure(combustionpressure);
    airCompressor.run(id);
    compressorPower = airCompressor.getPower();
    StreamInterface outStreamAir = airCompressor.getOutletStream().clone();
    outStreamAir.getFluid().addFluid(thermoSystem);
    outStreamAir.run(id);

    // Use molar heating value so calorific-value and flow reference volumes cannot differ.
    // The 0 C combustion reference matches the EOS ideal-gas sensible-enthalpy reference.
    Standard_ISO6976 calorificValue = inStream.getISO6976("molar", 0.0, 0.0);
    calorificValue.calculate();
    double heatOfCombustion = calorificValue.getValue("InferiorCalorificValue") * 1000.0
        * inStream.getFlowRate("mole/sec");
    fuelEnergyInput = heatOfCombustion;
    thermoSystem.init(2);
    double targetEnthalpy = airCompressor.getOutletStream().getFluid().getEnthalpy() + thermoSystem.getEnthalpy()
        + heatOfCombustion;
    SystemInterface combustionProducts = outStreamAir.getFluid();
    combustionProducts.init(2);
    double temperatureEstimate = combustionProducts.getTemperature()
        + (targetEnthalpy - combustionProducts.getEnthalpy()) / combustionProducts.getCp();

    // Solve the products' enthalpy after changing composition. The Cp estimate avoids an
    // enormous first inverse-temperature step in PHflash for a cold combustor inlet.
    combustFuel(combustionProducts);
    if (!Double.isFinite(temperatureEstimate) || temperatureEstimate <= 0.0) {
      throw new IllegalStateException("GasTurbine combustion requires a finite positive temperature estimate");
    }
    combustionProducts.setTemperature(temperatureEstimate);
    combustionProducts.setPressure(getExpanderInletPressure());
    new ThermodynamicOperations(combustionProducts).PHflash(targetEnthalpy);
    combustionProducts.init(2);
    double enthalpyResidual = combustionProducts.getEnthalpy() - targetEnthalpy;
    if (!Double.isFinite(enthalpyResidual)
        || Math.abs(enthalpyResidual) > 1.0e-7 * Math.max(1.0, Math.abs(targetEnthalpy))) {
      throw new IllegalStateException(
          "GasTurbine combustion enthalpy did not converge: residual=" + enthalpyResidual + " W");
    }

    Expander expander = new Expander("expander", outStreamAir);
    expander.setOutletPressure(ThermodynamicConstantsInterface.referencePressure);
    expander.setIsentropicEfficiency(getExpanderIsentropicEfficiency());
    expander.run(id);

    Cooler cooler1 = new Cooler("cooler1", expander.getOutletStream());
    cooler1.setOutletTemperature(288.15);
    cooler1.run(id);

    expanderPower = expander.getPower();

    // Expander.getPower() follows the compressor work convention (dH = hout - hinn), so it is
    // negative for the work the hot gas delivers to the shaft. The net shaft power available to
    // the load is therefore the magnitude of the expander work minus the air-compressor work:
    // (-expanderPower) - compressorPower.
    power = -expanderPower - compressorPower;
    this.heat = -cooler1.getDuty();
    // The cooler measures recoverable heat; it is not an installed turbine cooler.
    // Publish hot combustion exhaust so a downstream HRSG can recover that energy.
    outStream.setThermoSystem(expander.getOutletStream().getThermoSystem());

    // Simple-cycle override: when a thermal efficiency (or heat rate) is set, report the net shaft
    // power directly from the fuel lower heating value and treat the remainder as exhaust heat. This
    // gives a realistic driver power out of the box for screening studies, independent of the
    // detailed air-compressor / expander pressure-ratio assumptions of the Brayton cycle above.
    // Use the legacy 15.55 C combustion reference on a molar basis.
    if (thermalEfficiency > 0.0) {
      double fuelHeat = getFuelMolarLCV() * inStream.getFlowRate("mole/sec");
      fuelEnergyInput = fuelHeat;
      power = thermalEfficiency * fuelHeat;
      this.heat = fuelHeat - power;
    }
    publishEnergyPorts();
    setCalculationIdentifier(id);
    if (thermalEfficiency == 0.0 && Double.isFinite(heatOfCombustion) && heatOfCombustion > 0.0
        && Double.isFinite(power)) {
      calculatedThermalEfficiency = power / heatOfCombustion;
    }
  }

  /**
   * Pressure of the hot gas that enters the expander.
   *
   * @return combustion pressure minus the combustor loss, in bara
   * @throws IllegalStateException if the loss leaves no pressure to expand from
   */
  private double getExpanderInletPressure() {
    double inletPressure = combustionpressure * (1.0 - combustorPressureLossFraction);
    if (combustorPressureLossFraction > 0.0 && inletPressure <= ThermodynamicConstantsInterface.referencePressure) {
      throw new IllegalStateException("GasTurbine " + getName() + ": the combustor pressure loss leaves "
          + inletPressure + " bara before the expander, which is not above the outlet pressure");
    }
    return inletPressure;
  }

  /**
   * Set the isentropic efficiency of the expander in the detailed cycle. The default is 0.88.
   *
   * <p>
   * A lower efficiency gives less power and a hotter exhaust, because the work that is not recovered stays in the gas.
   * The efficiency of the air compressor is separate: {@code airCompressor.setIsentropicEfficiency(...)}, with a
   * default of 1.0. The value is not used when a thermal efficiency is specified.
   * </p>
   *
   * @param efficiency isentropic efficiency, above 0 and up to 1
   * @throws IllegalArgumentException if the efficiency is outside its range
   */
  public void setExpanderIsentropicEfficiency(double efficiency) {
    if (!(efficiency > 0.0 && efficiency <= 1.0)) {
      throw new IllegalArgumentException("GasTurbine " + getName()
          + ": expander isentropic efficiency must be above 0 and up to 1, but is " + efficiency);
    }
    this.expanderIsentropicEfficiency = efficiency;
  }

  /**
   * Get the isentropic efficiency of the expander in the detailed cycle.
   *
   * @return isentropic efficiency, above 0 and up to 1
   */
  public double getExpanderIsentropicEfficiency() {
    return expanderIsentropicEfficiency > 0.0 ? expanderIsentropicEfficiency : DEFAULT_EXPANDER_EFFICIENCY;
  }

  /**
   * Set the pressure loss in the combustor of the detailed cycle. The default is no loss.
   *
   * @param fraction loss as a fraction of the combustion pressure, from 0 to below 1; 0.04 is a typical value
   * @throws IllegalArgumentException if the fraction is outside its range
   */
  public void setCombustorPressureLossFraction(double fraction) {
    if (!(fraction >= 0.0 && fraction < 1.0)) {
      throw new IllegalArgumentException("GasTurbine " + getName()
          + ": combustor pressure loss must be a fraction from 0 to below 1, but is " + fraction);
    }
    this.combustorPressureLossFraction = fraction;
  }

  /**
   * Get the pressure loss in the combustor of the detailed cycle.
   *
   * @return loss as a fraction of the combustion pressure
   */
  public double getCombustorPressureLossFraction() {
    return combustorPressureLossFraction;
  }

  /**
   * Inverse (power-demand) run: size the fuel flow so the turbine delivers {@link #requiredPower}.
   *
   * <p>
   * The fuel molar flow is computed from the ISO 6976:1995 lower heating value (J/mol, combustion at 15.55 C) and the
   * simple-cycle {@link #thermalEfficiency}: fuelHeat = requiredPower / efficiency and fuelFlow[mol/s] = fuelHeat /
   * LCV. The inlet fuel stream flow is set to this value, so the fuel consumption always matches the required load. The
   * remaining fuel heat is reported as exhaust heat.
   * </p>
   *
   * @param id the calculation identifier
   */
  private void runPowerDemand(UUID id) {
    if (thermalEfficiency <= 0.0) {
      throw new RuntimeException("GasTurbine " + getName()
          + ": power-demand mode requires a positive thermalEfficiency; call setThermalEfficiency.");
    }
    // When shaft loads are attached, the required power is the sum of their shaft power plus the
    // fixed auxiliary load, so the fuel gas automatically tracks the driven duty each solve.
    if (!drivenLoads.isEmpty() || auxiliaryPowerW > 0.0) {
      this.requiredPower = getAggregatedLoadPowerW();
    }
    if (inStream.getFlowRate("mole/sec") <= 0.0) {
      inStream.setFlowRate(1.0, "mole/sec");
    }
    inStream.run(id);
    double lcvMolar = getFuelMolarLCV(); // J/mol
    double fuelHeat = requiredPower / thermalEfficiency; // W
    fuelEnergyInput = fuelHeat;
    double requiredMolarFlow = lcvMolar > 0.0 ? fuelHeat / lcvMolar : 0.0; // mol/s
    inStream.setFlowRate(requiredMolarFlow, "mole/sec");
    inStream.run(id);
    thermoSystem = inStream.getThermoSystem().clone();
    power = requiredPower;
    heat = fuelHeat - requiredPower;
    outStream.setThermoSystem(buildExhaust(id));
    outStream.setCalculationIdentifier(id);
    publishEnergyPorts();
    setCalculationIdentifier(id);
  }

  /**
   * Calculate fuel LCV without imposing a metering-volume reference.
   *
   * @return ISO 6976:1995 lower calorific value in J/mol, combustion at 15.55 C
   */
  private double getFuelMolarLCV() {
    Standard_ISO6976 calorificValue = inStream.getISO6976("molar", 0.0, 15.55);
    calorificValue.calculate();
    return calorificValue.getValue("InferiorCalorificValue") * 1000.0;
  }

  /**
   * Build the combustion exhaust for the power-demand run.
   *
   * <p>
   * Without this the power-demand path left {@link #getOutletStream()} holding the unburned fuel, so an emission
   * calculation that read CO2 off the turbine outlet saw only the fuel's own CO2 content instead of the combustion
   * products. The exhaust is built the same way as in the Brayton path: stoichiometric air plus excess air is mixed
   * with the fuel, the exhaust heat is added, and the mixture is combusted.
   * </p>
   *
   * @param id the calculation identifier
   * @return the combustion exhaust fluid at reference pressure
   */
  private SystemInterface buildExhaust(UUID id) {
    double o2FractionInAir = getOxygenMoleFractionInAir();
    double o2PerMolFuel = calcStoichiometricOxygenDemand();
    double ratio = airGasRatio;
    if (o2FractionInAir > 0.0 && o2PerMolFuel > 0.0) {
      ratio = Math.max(ratio, o2PerMolFuel / o2FractionInAir * excessAirFactor);
    }
    airStream.setFlowRate(thermoSystem.getFlowRate("mole/sec") * ratio, "mole/sec");
    airStream.setPressure(ThermodynamicConstantsInterface.referencePressure);
    airStream.run(id);

    StreamInterface combustionStream = airStream.clone();
    combustionStream.getFluid().addFluid(thermoSystem);
    combustionStream.run(id);

    Heater exhaustHeater = new Heater("exhaustHeater", combustionStream);
    exhaustHeater.setEnergyInput(heat);
    exhaustHeater.run(id);

    SystemInterface exhaust = exhaustHeater.getOutletStream().getFluid();
    combustFuel(exhaust);
    exhaust.init(0);
    return exhaust;
  }

  /** Publishes calculated shaft power and recoverable exhaust heat to connected energy ports. */
  private void publishEnergyPorts() {
    EnergyPort shaftPowerPort = getEnergyPort("shaftPower");
    if (shaftPowerPort.isConnected() && shaftPowerPort.getMode() != EnergyPortMode.SPECIFICATION) {
      shaftPowerPort.setDuty(power);
    }
    EnergyPort exhaustHeatPort = getEnergyPort("exhaustHeat");
    if (exhaustHeatPort.isConnected()) {
      exhaustHeatPort.setDuty(heat);
    }
  }

  /**
   * Put the turbine in inverse (power-demand) mode and set the required net power. Requires a positive
   * {@link #setThermalEfficiency(double) thermal efficiency}. Set to zero to return to the normal fuel-to-power mode.
   *
   * @param requiredPowerValue required net shaft/electric power (must be &gt;= 0)
   * @param unit power unit: "W", "kW" or "MW"
   */
  public void setRequiredPower(double requiredPowerValue, String unit) {
    double factor;
    if ("W".equals(unit)) {
      factor = 1.0;
    } else if ("kW".equals(unit)) {
      factor = 1.0e3;
    } else if ("MW".equals(unit)) {
      factor = 1.0e6;
    } else {
      throw new RuntimeException(
          "GasTurbine " + getName() + ": unsupported power unit '" + unit + "' (use W, kW or MW).");
    }
    this.requiredPower = requiredPowerValue * factor;
    this.powerDemandMode = requiredPowerValue > 0.0;
  }

  /**
   * Get the required net power used in inverse (power-demand) mode.
   *
   * @return required net power in Watts
   */
  public double getRequiredPower() {
    return requiredPower;
  }

  /**
   * Check whether the turbine is running in inverse (power-demand) mode.
   *
   * @return {@code true} if in power-demand mode
   */
  public boolean isPowerDemandMode() {
    return powerDemandMode;
  }

  /**
   * Get the fuel-gas consumption computed by the turbine (the inlet fuel stream flow).
   *
   * @param unit flow-rate unit (e.g. "Sm3/sec", "Sm3/day", "kg/sec", "mole/sec")
   * @return fuel-gas flow rate in the requested unit
   */
  public double getFuelFlowRate(String unit) {
    return inStream.getFlowRate(unit);
  }

  /**
   * Get the CO2 in the exhaust from the fuel, for complete combustion.
   *
   * <p>
   * Each mole of carbon in the fuel leaves as one mole of CO2, also the CO2 that enters with the fuel. Heavy fractions
   * without a known formula get the same estimated carbon number as in the combustion calculation.
   * </p>
   *
   * @param unit "kg/sec" or "kg/hr"
   * @return CO2 mass flow, or zero when no fuel stream is connected
   * @throws IllegalArgumentException if the unit is unknown
   */
  public double getCO2Emission(String unit) {
    double secondsPerUnit;
    if ("kg/sec".equals(unit)) {
      secondsPerUnit = 1.0;
    } else if ("kg/hr".equals(unit)) {
      secondsPerUnit = 3600.0;
    } else {
      throw new IllegalArgumentException(
          "GasTurbine " + getName() + ": unsupported CO2 unit '" + unit + "' (use kg/sec or kg/hr).");
    }
    if (inStream == null) {
      return 0.0;
    }
    SystemInterface fuel = inStream.getThermoSystem();
    double carbonPerMolFuel = 0.0;
    for (int i = 0; i < fuel.getNumberOfComponents(); i++) {
      ComponentInterface component = fuel.getComponent(i);
      boolean knownFormula = component.getElements() != null && component.getElements().getElementNames() != null;
      // A gas without a formula in the database, that is not a hydrocarbon (such as a noble gas), has no carbon
      if (knownFormula || component.isHydrocarbon()) {
        carbonPerMolFuel += component.getz() * carbonAndHydrogen(component)[0];
      }
    }
    return inStream.getFlowRate("mole/sec") * carbonPerMolFuel * CO2_MOLAR_MASS * secondsPerUnit;
  }

  /**
   * Attach a shaft load (compressor) driven by this turbine. In power-demand mode the sum of all driven-load shaft
   * powers plus the auxiliary load sizes the fuel gas, so it automatically tracks the driven duty. The loads must be
   * run before this turbine each solve.
   *
   * @param load the driven compressor to add (must not be {@code null})
   */
  public void addDrivenLoad(Compressor load) {
    if (load == null) {
      throw new IllegalArgumentException("GasTurbine " + getName() + ": driven load must not be null.");
    }
    drivenLoads.add(load);
    powerDemandMode = true;
  }

  /**
   * Get the shaft loads driven by this turbine.
   *
   * @return the list of driven compressors (never {@code null})
   */
  public List<Compressor> getDrivenLoads() {
    return drivenLoads;
  }

  /**
   * Set a fixed auxiliary (generator / utility / pump) load added to the driven-load sum in power-demand mode.
   *
   * @param auxiliaryLoad the auxiliary load value (must be &gt;= 0)
   * @param unit power unit: "W", "kW" or "MW"
   */
  public void setAuxiliaryLoad(double auxiliaryLoad, String unit) {
    double factor;
    if ("W".equals(unit)) {
      factor = 1.0;
    } else if ("kW".equals(unit)) {
      factor = 1.0e3;
    } else if ("MW".equals(unit)) {
      factor = 1.0e6;
    } else {
      throw new RuntimeException(
          "GasTurbine " + getName() + ": unsupported power unit '" + unit + "' (use W, kW or MW).");
    }
    this.auxiliaryPowerW = auxiliaryLoad * factor;
    powerDemandMode = true;
  }

  /**
   * Get the fixed auxiliary load in Watts.
   *
   * @return auxiliary load in watts (W)
   */
  public double getAuxiliaryLoad() {
    return auxiliaryPowerW;
  }

  /**
   * Get the aggregated driven power: the sum of all driven-load shaft powers plus the auxiliary load.
   *
   * @return aggregated driven power in watts (W)
   */
  public double getAggregatedLoadPowerW() {
    double sum = auxiliaryPowerW;
    for (Compressor load : drivenLoads) {
      sum += load.getPower();
    }
    return sum;
  }

  /**
   * Get the oxygen mole fraction of the combustion-air fluid.
   *
   * @return oxygen mole fraction (0-1)
   */
  private double getOxygenMoleFractionInAir() {
    SystemInterface air = airStream.getThermoSystem();
    for (int i = 0; i < air.getNumberOfComponents(); i++) {
      if ("oxygen".equals(air.getComponent(i).getName())) {
        return air.getComponent(i).getz();
      }
    }
    return 0.0;
  }

  /**
   * Calculate the stoichiometric oxygen demand of the fuel for complete combustion.
   *
   * <p>
   * For each hydrocarbon with C carbon and H hydrogen atoms the demand is (C + H/4) mol O2 per mol of that component,
   * weighted by its mole fraction.
   * </p>
   *
   * @return stoichiometric oxygen demand in mol O2 per mol fuel
   */
  private double calcStoichiometricOxygenDemand() {
    double o2 = 0.0;
    for (int i = 0; i < thermoSystem.getNumberOfComponents(); i++) {
      if (thermoSystem.getComponent(i).isHydrocarbon()) {
        double[] atoms = carbonAndHydrogen(thermoSystem.getComponent(i));
        o2 += thermoSystem.getComponent(i).getz() * (atoms[0] + atoms[1] / 4.0);
      }
    }
    return o2;
  }

  /**
   * Carbon and hydrogen atom counts of one component.
   *
   * <p>
   * Pseudo-components of a characterised reservoir fluid are not in the element database, and asking them for an atom
   * count throws. Their atom counts are therefore estimated from the molar mass with the paraffinic relation C = (M -
   * 2.016) / 14.027 and H = 2C + 2, which lets a real reservoir or export gas be burned instead of aborting the run.
   * </p>
   *
   * @param component the component to describe
   * @return a two-element array holding the carbon and the hydrogen atom count
   */
  private double[] carbonAndHydrogen(neqsim.thermo.component.ComponentInterface component) {
    if (component.getElements() != null && component.getElements().getElementNames() != null) {
      return new double[] {component.getElements().getNumberOfElements("C"),
          component.getElements().getNumberOfElements("H")};
    }
    double molarMassGramPerMol = component.getMolarMass() * 1000.0;
    double carbon = Math.max(1.0, (molarMassGramPerMol - 2.016) / 14.027);
    return new double[] {carbon, 2.0 * carbon + 2.0};
  }

  /**
   * Apply combustion stoichiometry to a combined air + fuel fluid.
   *
   * <p>
   * Every hydrocarbon component is oxidised to CO2 and water, consuming oxygen. The burned fraction is limited by the
   * oxygen available in the fluid so the oxygen inventory never goes negative.
   * </p>
   *
   * @param fluid the combined combustion fluid to modify in place
   */
  private void combustFuel(SystemInterface fluid) {
    double requiredO2 = 0.0;
    double availableO2 = 0.0;
    int n = fluid.getNumberOfComponents();
    for (int i = 0; i < n; i++) {
      if ("oxygen".equals(fluid.getComponent(i).getName())) {
        availableO2 = fluid.getComponent(i).getNumberOfmoles();
      }
      if (fluid.getComponent(i).isHydrocarbon()) {
        double moles = fluid.getComponent(i).getNumberOfmoles();
        double[] atoms = carbonAndHydrogen(fluid.getComponent(i));
        requiredO2 += moles * (atoms[0] + atoms[1] / 4.0);
      }
    }
    if (requiredO2 <= 0.0) {
      return;
    }
    double burnFraction = Math.min(1.0, availableO2 / requiredO2);

    double totalCO2 = 0.0;
    double totalH2O = 0.0;
    double totalO2Consumed = 0.0;
    List<String> hcNames = new ArrayList<String>();
    List<Double> hcBurn = new ArrayList<Double>();
    for (int i = 0; i < n; i++) {
      if (fluid.getComponent(i).isHydrocarbon()) {
        double moles = fluid.getComponent(i).getNumberOfmoles();
        double[] atoms = carbonAndHydrogen(fluid.getComponent(i));
        double burned = moles * burnFraction;
        totalCO2 += burned * atoms[0];
        totalH2O += burned * atoms[1] / 2.0;
        totalO2Consumed += burned * (atoms[0] + atoms[1] / 4.0);
        hcNames.add(fluid.getComponent(i).getName());
        hcBurn.add(burned);
      }
    }
    for (int k = 0; k < hcNames.size(); k++) {
      fluid.addComponent(hcNames.get(k), -hcBurn.get(k));
    }
    fluid.addComponent("CO2", totalCO2);
    fluid.addComponent("water", totalH2O);
    fluid.addComponent("oxygen", -totalO2Consumed);
  }

  /**
   * Get the excess-air factor applied on top of the stoichiometric air demand.
   *
   * @return excess-air factor (1.0 = stoichiometric)
   */
  public double getExcessAirFactor() {
    return excessAirFactor;
  }

  /**
   * Set the excess-air factor applied on top of the stoichiometric air demand.
   *
   * @param excessAirFactor excess-air factor (must be &ge; 1.0 for complete combustion)
   */
  public void setExcessAirFactor(double excessAirFactor) {
    this.excessAirFactor = excessAirFactor;
  }

  /**
   * Returns the specified efficiency or the net shaft power divided by fuel LHV from the detailed run. Use
   * {@link #getSpecifiedThermalEfficiency()} to inspect the configuration.
   *
   * @return net thermal efficiency, or zero before a detailed result is available
   */
  public double getThermalEfficiency() {
    return thermalEfficiency > 0.0 ? thermalEfficiency : calculatedThermalEfficiency;
  }

  /**
   * Returns the simple-cycle input without substituting a calculated result.
   *
   * @return specified efficiency, or zero for detailed operation
   */
  public double getSpecifiedThermalEfficiency() {
    return thermalEfficiency;
  }

  /**
   * Set a simple-cycle thermal efficiency so {@link #getPower()} is reported directly from the fuel lower heating
   * value. Typical simple-cycle gas turbines are 0.30-0.42 (aeroderivative up to ~0.42). Set to 0 to restore the
   * detailed Brayton-cycle power balance.
   *
   * @param thermalEfficiency net shaft power divided by fuel lower heating value, in the range [0, 1]
   */
  public void setThermalEfficiency(double thermalEfficiency) {
    if (thermalEfficiency < 0.0 || thermalEfficiency > 1.0) {
      throw new IllegalArgumentException("thermal efficiency must be between 0 and 1");
    }
    calculatedThermalEfficiency = 0.0;
    this.thermalEfficiency = thermalEfficiency;
  }

  /**
   * Get the heat rate implied by the specified or calculated net thermal efficiency.
   *
   * @return heat rate in kJ of fuel (LHV) per kWh of net shaft power, or {@link Double#NaN} without positive efficiency
   */
  public double getHeatRate() {
    double efficiency = getThermalEfficiency();
    return efficiency > 0.0 ? 3600.0 / efficiency : Double.NaN;
  }

  /**
   * Set the simple-cycle heat rate. This is an alternative to {@link #setThermalEfficiency(double)}; the two are
   * related by efficiency = 3600 / heatRate. For example 10286 kJ/kWh corresponds to 35 % efficiency.
   *
   * @param heatRateKJperKWh heat rate in kJ of fuel (LHV) per kWh of net shaft power (must be positive)
   */
  public void setHeatRate(double heatRateKJperKWh) {
    if (heatRateKJperKWh <= 0.0) {
      throw new IllegalArgumentException("heat rate must be positive");
    }
    calculatedThermalEfficiency = 0.0;
    this.thermalEfficiency = 3600.0 / heatRateKJperKWh;
  }

  /**
   * Calculates ideal air fuel ratio [kg air/kg fuel].
   *
   * @return ideal air fuel ratio [kg air/kg fuel]
   */
  public double calcIdealAirFuelRatio() {
    thermoSystem = inStream.getThermoSystem().clone();
    double elementsH = 0.0;
    double elementsC = 0.0;
    double sumHC = 0.0;
    double molMassHC = 0.0;
    double wtFracHC = 0.0;
    for (int i = 0; i < thermoSystem.getNumberOfComponents(); i++) {
      if (thermoSystem.getComponent(i).isHydrocarbon()) {
        sumHC += thermoSystem.getComponent(i).getz();
        molMassHC += thermoSystem.getComponent(i).getz() * thermoSystem.getComponent(i).getMolarMass();
        elementsC += thermoSystem.getComponent(i).getz()
            * thermoSystem.getComponent(i).getElements().getNumberOfElements("C");
        elementsH += thermoSystem.getComponent(i).getz()
            * thermoSystem.getComponent(i).getElements().getNumberOfElements("H");
      }
    }

    if (sumHC < 1e-100) {
      return 0.0;
    } else {
      wtFracHC = molMassHC / thermoSystem.getMolarMass();
      molMassHC /= sumHC;
      elementsC /= sumHC;
      elementsH /= sumHC;
    }
    double A = elementsC + elementsH / 4;

    double AFR = A * (32.0 + 3.76 * 28.0) / 1000.0 / molMassHC * wtFracHC;
    return AFR;
  }

  /**
   * Get power output in specified unit.
   *
   * @param unit power unit ("W", "kW", "MW", "hp")
   * @return power output in specified unit
   */
  public double getPower(String unit) {
    switch (unit) {
    case "kW":
      return power / 1000.0;
    case "MW":
      return power / 1.0e6;
    case "hp":
      return power / 745.7;
    default:
      return power;
    }
  }

  /**
   * Get the rated (maximum) power output.
   *
   * @return rated power in Watts
   */
  public double getRatedPower() {
    return ratedPowerW;
  }

  /**
   * Get the rated (maximum) power output in specified unit.
   *
   * @param unit power unit ("W", "kW", "MW", "hp")
   * @return rated power in specified unit
   */
  public double getRatedPower(String unit) {
    switch (unit) {
    case "kW":
      return ratedPowerW / 1000.0;
    case "MW":
      return ratedPowerW / 1.0e6;
    case "hp":
      return ratedPowerW / 745.7;
    default:
      return ratedPowerW;
    }
  }

  /**
   * Set the rated (maximum) power output.
   *
   * @param ratedPower rated power in Watts
   */
  public void setRatedPower(double ratedPower) {
    this.ratedPowerW = ratedPower;
    initializeCapacityConstraints();
  }

  /**
   * Set the rated (maximum) power output with unit.
   *
   * @param ratedPower rated power value
   * @param unit power unit ("W", "kW", "MW", "hp")
   */
  public void setRatedPower(double ratedPower, String unit) {
    switch (unit) {
    case "kW":
      this.ratedPowerW = ratedPower * 1000.0;
      break;
    case "MW":
      this.ratedPowerW = ratedPower * 1.0e6;
      break;
    case "hp":
      this.ratedPowerW = ratedPower * 745.7;
      break;
    default:
      this.ratedPowerW = ratedPower;
    }
    initializeCapacityConstraints();
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityDuty() {
    return Math.abs(power);
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityMax() {
    return ratedPowerW > 0 ? ratedPowerW : Math.abs(power) * 1.2;
  }

  /**
   * Initialize capacity constraints for the gas turbine.
   */
  private void initializeCapacityConstraints() {
    capacityConstraints.clear();
    if (ratedPowerW > 0) {
      addCapacityConstraint(new CapacityConstraint("power", "kW", CapacityConstraint.ConstraintType.HARD)
          .setDesignValue(ratedPowerW / 1000.0).setMaxValue(ratedPowerW / 1000.0 * 1.1).setWarningThreshold(0.9)
          .setDescription("Gas turbine power output vs rated capacity")
          .setValueSupplier(() -> Math.abs(this.power) / 1000.0));
    }
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, CapacityConstraint> getCapacityConstraints() {
    return Collections.unmodifiableMap(capacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public CapacityConstraint getBottleneckConstraint() {
    CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (CapacityConstraint c : capacityConstraints.values()) {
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
    for (CapacityConstraint c : capacityConstraints.values()) {
      if (c.isEnabled() && c.isViolated()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (CapacityConstraint c : capacityConstraints.values()) {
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
    for (CapacityConstraint c : capacityConstraints.values()) {
      double util = c.getUtilization();
      if (c.isEnabled() && !Double.isNaN(util)) {
        maxUtil = Math.max(maxUtil, util);
      }
    }
    return maxUtil;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(CapacityConstraint constraint) {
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

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    if (power > 0) {
      this.ratedPowerW = Math.abs(power) * safetyFactor;
      initializeCapacityConstraints();
      autoSized = true;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Gas Turbine Auto-Sizing Report ===\n");
    sb.append("Equipment: ").append(getName()).append("\n");
    sb.append("Auto-sized: ").append(autoSized).append("\n");
    sb.append("\n--- Operating Conditions ---\n");
    sb.append("Power Output: ").append(String.format("%.2f kW", Math.abs(power) / 1000.0)).append("\n");
    if (ratedPowerW > 0) {
      sb.append("Rated Power: ").append(String.format("%.2f kW", ratedPowerW / 1000.0)).append("\n");
      sb.append("Utilization: ").append(String.format("%.1f%%", Math.abs(power) / ratedPowerW * 100)).append("\n");
    }
    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return autoSized;
  }
}
