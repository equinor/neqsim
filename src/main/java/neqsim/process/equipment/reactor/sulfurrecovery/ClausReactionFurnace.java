package neqsim.process.equipment.reactor.sulfurrecovery;

import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.mechanicaldesign.reactor.ReactionChamberMechanicalDesign;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.sulfur.ClausGasEquilibrium;
import neqsim.thermo.util.sulfur.ClausGasSpecies;

/**
 * Claus reaction furnace with selectable equilibrium or reduced-kinetic calculation.
 *
 * <p>
 * The reduced mechanism resolves ammonia and methane destruction, H2S oxidation, the thermal Claus reaction, H2S
 * dissociation, and balanced COS/CS2 side reactions. Model coefficients are public configuration inputs so a
 * plant-specific calibration can be fitted without changing the material-balance implementation.
 * </p>
 *
 * <p>
 * The outlet temperature comes from an enthalpy balance with heats of formation, where sulfur vapour is an equilibrium
 * of S2 to S8. The equilibrium of the Claus reaction limits its conversion, and both depend on the outlet temperature,
 * so they are solved together.
 * </p>
 */
public class ClausReactionFurnace extends TwoPortEquipment {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Logger. */
  private static final Logger logger = LogManager.getLogger(ClausReactionFurnace.class);
  /** Lowest outlet temperature in the energy balance with reduced kinetics [K]. */
  private static final double MINIMUM_TEMPERATURE_K = 200.0;
  /** Lowest outlet temperature in the energy balance at equilibrium, where the gas reactions have stopped [K]. */
  private static final double MINIMUM_EQUILIBRIUM_TEMPERATURE_K = 500.0;
  /** Below this temperature, 900 &deg;C, a real furnace has no stable flame [K]. */
  private static final double LOWEST_CREDIBLE_TEMPERATURE_K = 1173.15;
  /** Above this temperature, 1600 &deg;C, the lining of a normal furnace is damaged [K]. */
  private static final double HIGHEST_CREDIBLE_TEMPERATURE_K = 1873.15;
  /** Fraction of the feed that gives a warning when it is a component without reactions. */
  private static final double OTHER_COMPONENT_WARNING_FRACTION = 1.0e-3;
  /** Mechanical design basis and latest result. */
  private ReactionChamberMechanicalDesign mechanicalDesign;

  /** {@inheritDoc} */
  @Override
  public ReactionChamberMechanicalDesign getMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> mechanicalDesign,
        () -> mechanicalDesign = new ReactionChamberMechanicalDesign(this));
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    getMechanicalDesign();
  }

  /** Furnace chemistry mode. */
  public enum ModelMode {
    /** Full gas equilibrium of the Claus species and S2 to S8 by Gibbs energy minimization. */
    EQUILIBRIUM,
    /** Public reduced mechanism with finite residence-time effects. */
    REDUCED_KINETIC,
    /** Reduced mechanism with user-supplied calibration factors. */
    EMPIRICAL_PLANT_CALIBRATED
  }

  /** Furnace energy mode. */
  public enum EnergyMode {
    /** Calculate the temperature from an enthalpy balance with the specified heat loss. */
    ADIABATIC,
    /** Hold the specified outlet temperature. */
    ISOTHERMAL
  }

  private ModelMode modelMode = ModelMode.REDUCED_KINETIC;
  private EnergyMode energyMode = EnergyMode.ADIABATIC;
  private double residenceTimeSeconds = 1.2;
  private double heatLossFraction = 0.05;
  private double specifiedOutletTemperatureK = 1473.15;
  private double thermalClausApproach = 1.0;
  private double h2sDissociationFraction = 0.015;
  private double cosFormationFraction = 0.02;
  private double cs2FormationFraction = 0.01;
  private double kineticCalibrationFactor = 1.0;
  private double furnaceTemperatureK;
  private double h2sOxidizedMoles;
  private double methaneConversion;
  private double ammoniaConversion;
  private double sulfurBalanceError;
  private double sulfurConversion;
  private double heatDutyW;

  /** Create an unconnected furnace. */
  public ClausReactionFurnace(String name) {
    super(name);
  }

  /** Create a furnace connected to a premixed acid-gas/oxidant stream. */
  public ClausReactionFurnace(String name, StreamInterface inletStream) {
    super(name, inletStream);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    SystemInterface system = SulfurProcessUtil.prepareSystem(inStream.getThermoSystem());
    ClausGasInventory feed = new ClausGasInventory(system);
    warnAboutOtherComponents(feed);
    double inletSulfurAtoms = SulfurProcessUtil.sulfurAtomMoles(system);
    double inletTemperatureK = system.getTemperature();
    double pressureBar = system.getPressure();
    double inletEnthalpyJ = feed.enthalpyJ(inletTemperatureK, pressureBar)
        + departureEnthalpyJ(inStream.getThermoSystem());

    // The outlet composition depends on the outlet temperature, which depends on the heat of the reactions.
    ReactionModel reactions = modelMode == ModelMode.EQUILIBRIUM
        ? temperature -> equilibriumProducts(feed, temperature, pressureBar)
        : reducedMechanism(feed, inletTemperatureK, pressureBar);
    furnaceTemperatureK = energyMode == EnergyMode.ADIABATIC
        ? solveOutletTemperature(reactions, inletTemperatureK, inletEnthalpyJ, pressureBar)
        : specifiedOutletTemperatureK;
    ClausGasInventory products = reactions.productsAt(furnaceTemperatureK);
    heatDutyW = products.enthalpyJ(furnaceTemperatureK, pressureBar) - inletEnthalpyJ;

    products.applyTo(system);
    system.setTemperature(furnaceTemperatureK);
    SulfurProcessUtil.flash(system, getName());
    SulfurProcessUtil.updateOutlet(outStream, system, id);
    updateResults(feed, products);
    sulfurBalanceError = inletSulfurAtoms <= 1.0e-20 ? 0.0
        : (SulfurProcessUtil.sulfurAtomMoles(system) - inletSulfurAtoms) / inletSulfurAtoms;
    warnAboutTemperature();
    setCalculationIdentifier(id);
  }

  /** Composition of the outlet gas as a function of its temperature. */
  @FunctionalInterface
  private interface ReactionModel {
    /**
     * Calculate the outlet gas.
     *
     * @param temperatureK outlet temperature [K]
     * @return amounts of all species
     */
    ClausGasInventory productsAt(double temperatureK);
  }

  /**
   * Set up the reduced mechanism.
   *
   * <p>
   * Ammonia, methane and H2S use the oxygen in this order, and do not depend on the outlet temperature. The other
   * reactions follow for each trial temperature.
   * </p>
   *
   * @param feed inlet gas
   * @param inletTemperatureK inlet temperature [K]
   * @param pressureBar pressure [bar]
   * @return outlet gas as a function of temperature
   */
  private ReactionModel reducedMechanism(ClausGasInventory feed, double inletTemperatureK, double pressureBar) {
    ClausGasInventory burned = new ClausGasInventory(feed);
    burnAmmonia(burned, inletTemperatureK);
    burnMethane(burned, inletTemperatureK);
    h2sOxidizedMoles = Math.min(burned.get(ClausGasSpecies.H2S), burned.get(ClausGasSpecies.OXYGEN) / 1.5);
    burned.add(ClausGasSpecies.H2S, -h2sOxidizedMoles);
    burned.add(ClausGasSpecies.OXYGEN, -1.5 * h2sOxidizedMoles);
    burned.add(ClausGasSpecies.SO2, h2sOxidizedMoles);
    burned.add(ClausGasSpecies.WATER, h2sOxidizedMoles);
    return temperature -> {
      ClausGasInventory products = new ClausGasInventory(burned);
      reactThermalClaus(products, temperature, pressureBar);
      reactSideReactions(products);
      return products;
    };
  }

  /**
   * Burn ammonia to nitrogen and water: NH3 + 0.75 O2 = 0.5 N2 + 1.5 H2O.
   *
   * @param gas gas to change
   * @param inletTemperatureK inlet temperature [K]
   */
  private void burnAmmonia(ClausGasInventory gas, double inletTemperatureK) {
    double rate = 8.0 * kineticCalibrationFactor
        * Math.exp(-25000.0 / (8.314462618 * Math.max(inletTemperatureK, 700.0)));
    double extent = gas.get(ClausGasSpecies.AMMONIA) * (1.0 - Math.exp(-rate * residenceTimeSeconds));
    extent = Math.min(extent, gas.get(ClausGasSpecies.OXYGEN) / 0.75);
    gas.add(ClausGasSpecies.AMMONIA, -extent);
    gas.add(ClausGasSpecies.OXYGEN, -0.75 * extent);
    gas.add(ClausGasSpecies.NITROGEN, 0.5 * extent);
    gas.add(ClausGasSpecies.WATER, 1.5 * extent);
  }

  /**
   * Burn methane: CH4 + 2 O2 = CO2 + 2 H2O.
   *
   * @param gas gas to change
   * @param inletTemperatureK inlet temperature [K]
   */
  private void burnMethane(ClausGasInventory gas, double inletTemperatureK) {
    double rate = 5.0 * kineticCalibrationFactor
        * Math.exp(-30000.0 / (8.314462618 * Math.max(inletTemperatureK, 700.0)));
    double extent = gas.get(ClausGasSpecies.METHANE) * (1.0 - Math.exp(-rate * residenceTimeSeconds));
    extent = Math.min(extent, gas.get(ClausGasSpecies.OXYGEN) / 2.0);
    gas.add(ClausGasSpecies.METHANE, -extent);
    gas.add(ClausGasSpecies.OXYGEN, -2.0 * extent);
    gas.add(ClausGasSpecies.CO2, extent);
    gas.add(ClausGasSpecies.WATER, 2.0 * extent);
  }

  /**
   * Carry out the thermal Claus reaction as far as the approach to its equilibrium at the outlet temperature.
   *
   * @param gas gas to change
   * @param temperatureK outlet temperature [K]
   * @param pressureBar pressure [bar]
   */
  private void reactThermalClaus(ClausGasInventory gas, double temperatureK, double pressureBar) {
    double h2s = gas.get(ClausGasSpecies.H2S);
    double so2 = gas.get(ClausGasSpecies.SO2);
    double water = gas.get(ClausGasSpecies.WATER);
    double equilibriumExtent = ClausGasEquilibrium.calculateClausExtent(temperatureK, pressureBar, h2s, so2, water,
        Math.max(0.0, gas.getNonSulfurMoles() - h2s - so2 - water), gas.getSulfurAtomMoles());
    double approach = thermalClausApproach * kineticCalibrationFactor * (1.0 - Math.exp(-residenceTimeSeconds / 0.5));
    gas.reactClaus(equilibriumExtent * SulfurProcessUtil.clamp(approach, 0.0, 1.0));
  }

  /**
   * Split some H2S to hydrogen and sulfur, and form COS and CS2.
   *
   * @param gas gas to change
   */
  private void reactSideReactions(ClausGasInventory gas) {
    double dissociated = gas.get(ClausGasSpecies.H2S)
        * SulfurProcessUtil.clamp(h2sDissociationFraction * kineticCalibrationFactor, 0.0, 0.2);
    gas.add(ClausGasSpecies.H2S, -dissociated);
    gas.add(ClausGasSpecies.HYDROGEN, dissociated);
    gas.addSulfurAtoms(dissociated);

    double cos = Math.min(gas.get(ClausGasSpecies.CO), gas.get(ClausGasSpecies.H2S))
        * SulfurProcessUtil.clamp(cosFormationFraction * kineticCalibrationFactor, 0.0, 0.2);
    gas.add(ClausGasSpecies.CO, -cos);
    gas.add(ClausGasSpecies.H2S, -cos);
    gas.add(ClausGasSpecies.COS, cos);
    gas.add(ClausGasSpecies.HYDROGEN, cos);

    double cs2 = Math.min(gas.get(ClausGasSpecies.METHANE), gas.get(ClausGasSpecies.H2S) / 2.0)
        * SulfurProcessUtil.clamp(cs2FormationFraction * kineticCalibrationFactor, 0.0, 0.1);
    gas.add(ClausGasSpecies.METHANE, -cs2);
    gas.add(ClausGasSpecies.H2S, -2.0 * cs2);
    gas.add(ClausGasSpecies.CS2, cs2);
    gas.add(ClausGasSpecies.HYDROGEN, 4.0 * cs2);
  }

  /**
   * Calculate the full gas equilibrium.
   *
   * @param feed inlet gas
   * @param temperatureK temperature [K]
   * @param pressureBar pressure [bar]
   * @return equilibrium gas
   */
  private ClausGasInventory equilibriumProducts(ClausGasInventory feed, double temperatureK, double pressureBar) {
    h2sOxidizedMoles = Double.NaN;
    ClausGasInventory products = new ClausGasInventory(feed);
    products.setEquilibriumMoles(ClausGasEquilibrium.calculateFullEquilibrium(temperatureK, pressureBar,
        feed.getSpeciesMoles(), feed.getSulfurAtomMoles(), feed.getOtherMoles()));
    return products;
  }

  /**
   * Solve the enthalpy balance.
   *
   * <p>
   * The heat released is the enthalpy of the feed minus that of the products at the inlet temperature. The specified
   * fraction of it is lost, and the rest heats the products to the outlet temperature.
   * </p>
   *
   * @param reactions outlet gas as a function of temperature
   * @param inletTemperatureK inlet temperature [K]
   * @param inletEnthalpyJ enthalpy of the feed [J]
   * @param pressureBar pressure [bar]
   * @return outlet temperature [K]
   */
  private double solveOutletTemperature(ReactionModel reactions, double inletTemperatureK, double inletEnthalpyJ,
      double pressureBar) {
    double lossFraction = SulfurProcessUtil.clamp(heatLossFraction, 0.0, 0.95);
    double minimum = modelMode == ModelMode.EQUILIBRIUM ? MINIMUM_EQUILIBRIUM_TEMPERATURE_K : MINIMUM_TEMPERATURE_K;
    return ClausGasInventory.solveTemperature(temperature -> {
      ClausGasInventory products = reactions.productsAt(temperature);
      double releasedJ = inletEnthalpyJ - products.enthalpyJ(inletTemperatureK, pressureBar);
      return products.enthalpyJ(temperature, pressureBar) + lossFraction * Math.max(0.0, releasedJ) - inletEnthalpyJ;
    }, minimum, getName());
  }

  /**
   * Calculate how much lower the enthalpy of the feed is than that of an ideal gas. This is mainly the heat needed to
   * evaporate liquid water in the feed.
   *
   * @param system solved feed
   * @return departure enthalpy, normally negative [J]
   */
  private static double departureEnthalpyJ(SystemInterface system) {
    SystemInterface solved = system.clone();
    solved.init(3);
    double sum = 0.0;
    for (int i = 0; i < solved.getNumberOfPhases(); i++) {
      PhaseInterface phase = solved.getPhase(i);
      sum += phase.getHresTP();
    }
    return sum;
  }

  /**
   * Store conversions.
   *
   * @param feed inlet gas
   * @param products outlet gas
   */
  private void updateResults(ClausGasInventory feed, ClausGasInventory products) {
    methaneConversion = conversion(feed, products, ClausGasSpecies.METHANE);
    ammoniaConversion = conversion(feed, products, ClausGasSpecies.AMMONIA);
    double sulfurAtoms = feed.get(ClausGasSpecies.H2S) + feed.get(ClausGasSpecies.SO2) + feed.get(ClausGasSpecies.COS)
        + 2.0 * feed.get(ClausGasSpecies.CS2);
    sulfurConversion = sulfurAtoms <= 1.0e-20 ? 0.0
        : (products.getSulfurAtomMoles() - feed.getSulfurAtomMoles()) / sulfurAtoms;
  }

  /**
   * Calculate the conversion of one species.
   *
   * @param feed inlet gas
   * @param products outlet gas
   * @param species species
   * @return conversion, 1 when the feed has none of it
   */
  private static double conversion(ClausGasInventory feed, ClausGasInventory products, ClausGasSpecies species) {
    return feed.get(species) <= 1.0e-20 ? 1.0 : 1.0 - products.get(species) / feed.get(species);
  }

  /**
   * Warn when the feed has components that pass the furnace without burning.
   *
   * @param feed inlet gas
   */
  private void warnAboutOtherComponents(ClausGasInventory feed) {
    double total = feed.getNonSulfurMoles();
    for (ComponentInterface component : feed.getOtherComponents()) {
      if (component.getNumberOfmoles() > OTHER_COMPONENT_WARNING_FRACTION * total) {
        logger.warn("{}: {} has no reactions in the furnace model and leaves unburned", getName(),
            component.getComponentName());
      }
    }
  }

  /** Warn when the outlet temperature is not possible in a real furnace. */
  private void warnAboutTemperature() {
    if (furnaceTemperatureK < LOWEST_CREDIBLE_TEMPERATURE_K || furnaceTemperatureK > HIGHEST_CREDIBLE_TEMPERATURE_K) {
      logger.warn("{}: the furnace temperature is {} K, outside the normal range of {} to {} K", getName(),
          furnaceTemperatureK, LOWEST_CREDIBLE_TEMPERATURE_K, HIGHEST_CREDIBLE_TEMPERATURE_K);
    }
  }

  /** Set furnace chemistry mode. */
  public void setModelMode(ModelMode modelMode) {
    if (modelMode == null) {
      throw new IllegalArgumentException("modelMode cannot be null");
    }
    this.modelMode = modelMode;
  }

  /** Return furnace chemistry mode. */
  public ModelMode getModelMode() {
    return modelMode;
  }

  /** Set adiabatic or isothermal energy mode. */
  public void setEnergyMode(EnergyMode energyMode) {
    if (energyMode == null) {
      throw new IllegalArgumentException("energyMode cannot be null");
    }
    this.energyMode = energyMode;
  }

  /** Set furnace residence time [s]. */
  public void setResidenceTime(double seconds) {
    this.residenceTimeSeconds = Math.max(seconds, 0.0);
  }

  /** Set fraction of reaction heat lost to the surroundings. */
  public void setHeatLossFraction(double fraction) {
    this.heatLossFraction = SulfurProcessUtil.clamp(fraction, 0.0, 0.95);
  }

  /** Set isothermal outlet temperature. */
  public void setSpecifiedOutletTemperature(double value, String unit) {
    specifiedOutletTemperatureK = "C".equalsIgnoreCase(unit) ? value + 273.15 : value;
  }

  /**
   * Set how close the thermal Claus reaction comes to its equilibrium after a long residence time.
   *
   * @param approach fraction of the equilibrium conversion, from 0 to 1
   */
  public void setThermalClausApproach(double approach) {
    thermalClausApproach = SulfurProcessUtil.clamp(approach, 0.0, 1.0);
  }

  /** Set common finite-rate calibration multiplier. */
  public void setKineticCalibrationFactor(double factor) {
    kineticCalibrationFactor = Math.max(factor, 0.0);
  }

  /** Return latest furnace outlet temperature [K]. */
  public double getFurnaceTemperature() {
    return furnaceTemperatureK;
  }

  /** Return H2S oxidation extent, or NaN in elemental-equilibrium mode. */
  public double getH2SOxidizedMoles() {
    return h2sOxidizedMoles;
  }

  /** Return latest methane conversion. */
  public double getMethaneConversion() {
    return methaneConversion;
  }

  /** Return latest ammonia conversion. */
  public double getAmmoniaConversion() {
    return ammoniaConversion;
  }

  /**
   * Return the fraction of the sulfur in the feed that leaves as elemental sulfur.
   *
   * @return conversion to elemental sulfur
   */
  public double getSulfurConversion() {
    return sulfurConversion;
  }

  /**
   * Return the heat added to the gas. It is negative for heat loss and for cooling in isothermal mode.
   *
   * @param unit W, kW or MW
   * @return heat duty in the requested unit
   */
  public double getHeatDuty(String unit) {
    if ("kW".equalsIgnoreCase(unit)) {
      return heatDutyW / 1000.0;
    }
    return "MW".equalsIgnoreCase(unit) ? heatDutyW / 1.0e6 : heatDutyW;
  }

  /** Return relative sulfur-atom closure error. */
  public double getSulfurBalanceError() {
    return sulfurBalanceError;
  }
}
