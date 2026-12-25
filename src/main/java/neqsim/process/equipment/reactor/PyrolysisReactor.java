package neqsim.process.equipment.reactor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.mechanicaldesign.reactor.SolidsReactorMechanicalDesign;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.characterization.BiomassCharacterization;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Pyrolysis reactor for thermal decomposition of biomass in the absence of oxygen.
 *
 * <p>
 * Models slow, fast, and flash pyrolysis by combining empirical product yields with an element balance and Gibbs
 * equilibrium for the gas. Char and bio-oil get an assumed composition, and the gas gets the elements that are left.
 * The reactor accepts a {@link BiomassCharacterization} feedstock and produces three product streams, whose mass adds
 * up to the dry feed plus its moisture:
 * </p>
 * <ul>
 * <li><b>Pyrolysis gas</b> — CO, CO2, H2, CH4 and water vapour, including the moisture of the biomass</li>
 * <li><b>Bio-oil</b> — water and n-pentane with the mass of the bio-oil. n-Pentane stands for the organic part and has
 * no oxygen, so use the stream for its mass and not for its composition</li>
 * <li><b>Biochar</b> — methane with the mass of char and ash, because the fluid has no solid carbon component</li>
 * </ul>
 *
 * <h2>Pyrolysis Modes</h2>
 *
 * <table>
 * <caption>Pyrolysis mode characteristics</caption>
 * <tr>
 * <th>Mode</th>
 * <th>Temperature</th>
 * <th>Heating Rate</th>
 * <th>Residence Time</th>
 * <th>Main Product</th>
 * </tr>
 * <tr>
 * <td>SLOW</td>
 * <td>300-500 C</td>
 * <td>low</td>
 * <td>minutes-hours</td>
 * <td>Biochar</td>
 * </tr>
 * <tr>
 * <td>FAST</td>
 * <td>400-600 C</td>
 * <td>high</td>
 * <td>seconds</td>
 * <td>Bio-oil</td>
 * </tr>
 * <tr>
 * <td>FLASH</td>
 * <td>450-650 C</td>
 * <td>very high</td>
 * <td>milliseconds</td>
 * <td>Bio-oil/Gas</td>
 * </tr>
 * </table>
 *
 * <p>
 * Product distribution is set by empirical yield fractions that the user can override. Default yields are estimated
 * from published correlations based on pyrolysis mode and biomass volatile matter content.
 * </p>
 *
 * <p>
 * Real pyrolysis gas is not at equilibrium, and tar and light olefins are not included. The gas composition is a
 * screening estimate.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PyrolysisReactor extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001L;

  /**
   * Returns the dry feed rate supplied to the conversion model.
   *
   * @return dry feed in kg/h
   */
  public double getDryBiomassFeedKgH() {
    return biomassFeedRateKgPerHr;
  }

  /** Mechanical design basis and latest result. */
  private SolidsReactorMechanicalDesign mechanicalDesign;

  /** {@inheritDoc} */
  @Override
  public SolidsReactorMechanicalDesign getMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> mechanicalDesign,
        () -> mechanicalDesign = new SolidsReactorMechanicalDesign(this));
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    getMechanicalDesign();
  }

  /** Logger instance. */
  private static final Logger logger = LogManager.getLogger(PyrolysisReactor.class);

  /**
   * Pyrolysis mode enumeration.
   */
  public enum PyrolysisMode {
    /** Slow pyrolysis — low heating rate, char-dominant. */
    SLOW,
    /** Fast pyrolysis — high heating rate, bio-oil dominant. */
    FAST,
    /** Flash pyrolysis — very high heating rate, bio-oil/gas dominant. */
    FLASH
  }

  // ── Configuration ──
  /** The biomass feedstock characterization. */
  private BiomassCharacterization biomass;
  /** Biomass feed rate in kg/hr (dry basis). */
  private double biomassFeedRateKgPerHr = 0.0;
  /** Pyrolysis mode. */
  private PyrolysisMode pyrolysisMode = PyrolysisMode.FAST;
  /** Pyrolysis temperature in Kelvin. */
  private double pyrolysisTemperature = 273.15 + 500.0;
  /** Reactor pressure in bara. */
  private double reactorPressure = 1.01325;
  /** Heating rate in K/s (informational, affects default product yields). */
  private double heatingRate = 100.0;
  /** Vapour residence time in seconds. */
  private double vapourResidenceTime = 2.0;

  // ── Product yield fractions (mass basis, dry biomass) ──
  /** Char yield fraction (0-1). Overrides automatic estimate if set. */
  private double charYield = Double.NaN;
  /** Bio-oil yield fraction (0-1). Overrides automatic estimate if set. */
  private double bioOilYield = Double.NaN;
  /** Gas yield fraction (0-1). Overrides automatic estimate if set. */
  private double gasYield = Double.NaN;
  /** Whether user-supplied yields should be used. */
  private boolean userYieldsSet = false;

  // ── Output streams ──
  /** Product gas outlet stream (non-condensable gases). */
  private StreamInterface gasOutStream;
  /** Bio-oil outlet stream (condensable vapours). */
  private StreamInterface bioOilOutStream;
  /** Biochar outlet stream (solid residue). */
  private StreamInterface biocharOutStream;

  // ── Results ──
  /** Actual char yield used in last simulation (0-1). */
  private double actualCharYield = Double.NaN;
  /** Actual bio-oil yield used in last simulation (0-1). */
  private double actualBioOilYield = Double.NaN;
  /** Actual gas yield used in last simulation (0-1). */
  private double actualGasYield = Double.NaN;
  /** Bio-oil HHV in MJ/kg. */
  private double bioOilHHV = Double.NaN;
  /** Biochar HHV in MJ/kg. */
  private double biocharHHV = Double.NaN;
  /** Gas LHV in MJ/Nm3. */
  private double gasLHVMjPerNm3 = Double.NaN;
  /** Energy yield as fraction of feed energy in products. */
  private double energyYield = Double.NaN;
  /** Whether the reactor has been run. */
  private boolean hasRun = false;

  /** Warnings from the last run. */
  private List<String> warnings = new ArrayList<String>();

  /** Molar mass of water in g/mol. */
  private static final double MW_WATER = 18.015;
  /** Molar mass of methane in g/mol. */
  private static final double MW_METHANE = 16.043;
  /** Molar mass of n-pentane in g/mol. */
  private static final double MW_PENTANE = 72.15;
  /** Grams per kilogram. */
  private static final double GRAMS_PER_KG = 1000.0;
  /** Temperature of the bio-oil and char streams in K. */
  private static final double PRODUCT_TEMPERATURE = 298.15;
  /** Smallest component flow in mol/hr, used when a product has no mass. */
  private static final double TRACE_FLOW = 1.0e-10;
  /** Largest accepted difference between the sum of the yields and one. */
  private static final double YIELD_SUM_TOLERANCE = 0.01;
  /** Largest accepted sum of the ultimate analysis in wt%, with room for rounding. */
  private static final double MAXIMUM_ANALYSIS_SUM = 101.0;
  /** Highest carbon content that is normal for dry bio-oil, as a mass fraction. */
  private static final double HIGH_OIL_CARBON = 0.65;

  /**
   * Creates a pyrolysis reactor with the given name.
   *
   * @param name equipment name
   */
  public PyrolysisReactor(String name) {
    super(name);
  }

  /**
   * Sets the biomass feedstock and feed rate.
   *
   * @param biomass biomass characterization
   * @param feedRateKgPerHr dry biomass feed rate in kg/hr
   */
  public void setBiomass(BiomassCharacterization biomass, double feedRateKgPerHr) {
    this.biomass = biomass;
    this.biomassFeedRateKgPerHr = feedRateKgPerHr;
  }

  /**
   * Sets the pyrolysis mode.
   *
   * @param mode the pyrolysis mode
   */
  public void setPyrolysisMode(PyrolysisMode mode) {
    this.pyrolysisMode = mode;
  }

  /**
   * Gets the pyrolysis mode.
   *
   * @return pyrolysis mode
   */
  public PyrolysisMode getPyrolysisMode() {
    return pyrolysisMode;
  }

  /**
   * Sets the pyrolysis temperature in Kelvin.
   *
   * @param temperatureK temperature in Kelvin
   */
  public void setPyrolysisTemperature(double temperatureK) {
    this.pyrolysisTemperature = temperatureK;
  }

  /**
   * Sets the pyrolysis temperature with unit specification.
   *
   * @param temperature temperature value
   * @param unit unit string ("K", "C", "F")
   */
  public void setPyrolysisTemperature(double temperature, String unit) {
    if ("C".equalsIgnoreCase(unit)) {
      this.pyrolysisTemperature = temperature + 273.15;
    } else if ("F".equalsIgnoreCase(unit)) {
      this.pyrolysisTemperature = (temperature - 32.0) * 5.0 / 9.0 + 273.15;
    } else {
      this.pyrolysisTemperature = temperature;
    }
  }

  /**
   * Gets the pyrolysis temperature in Kelvin.
   *
   * @return pyrolysis temperature in K
   */
  public double getPyrolysisTemperature() {
    return pyrolysisTemperature;
  }

  /**
   * Sets the reactor pressure in bara.
   *
   * @param pressureBara reactor pressure
   */
  public void setReactorPressure(double pressureBara) {
    this.reactorPressure = pressureBara;
  }

  /**
   * Gets the reactor pressure in bara.
   *
   * @return reactor pressure
   */
  public double getReactorPressure() {
    return reactorPressure;
  }

  /**
   * Sets the heating rate in K/s.
   *
   * @param heatingRateKPerS heating rate
   */
  public void setHeatingRate(double heatingRateKPerS) {
    this.heatingRate = heatingRateKPerS;
  }

  /**
   * Gets the heating rate in K/s.
   *
   * @return heating rate
   */
  public double getHeatingRate() {
    return heatingRate;
  }

  /**
   * Sets the vapour residence time in seconds.
   *
   * @param seconds vapour residence time
   */
  public void setVapourResidenceTime(double seconds) {
    this.vapourResidenceTime = seconds;
  }

  /**
   * Gets the vapour residence time in seconds.
   *
   * @return vapour residence time in seconds
   */
  public double getVapourResidenceTime() {
    return vapourResidenceTime;
  }

  /**
   * Sets product yields manually, as mass fractions of the dry biomass. They must sum to 1.0 within 0.01; the gas takes
   * a remaining difference.
   *
   * @param charYieldFrac char yield including all ash of the biomass (0-1)
   * @param bioOilYieldFrac bio-oil yield including the water formed by the reactions (0-1)
   * @param gasYieldFrac gas yield without the moisture of the biomass (0-1)
   */
  public void setProductYields(double charYieldFrac, double bioOilYieldFrac, double gasYieldFrac) {
    this.charYield = charYieldFrac;
    this.bioOilYield = bioOilYieldFrac;
    this.gasYield = gasYieldFrac;
    this.userYieldsSet = true;
  }

  /**
   * Returns the gas outlet stream.
   *
   * @return gas outlet stream, or null if not yet run
   */
  public StreamInterface getGasOutStream() {
    return gasOutStream;
  }

  /**
   * Returns the bio-oil outlet stream.
   *
   * @return bio-oil outlet stream, or null if not yet run
   */
  public StreamInterface getBioOilOutStream() {
    return bioOilOutStream;
  }

  /**
   * Returns the biochar outlet stream.
   *
   * @return biochar outlet stream, or null if not yet run
   */
  public StreamInterface getBiocharOutStream() {
    return biocharOutStream;
  }

  /**
   * Returns the actual char yield from the last run.
   *
   * @return char yield fraction (0-1)
   */
  public double getActualCharYield() {
    return actualCharYield;
  }

  /**
   * Returns the actual bio-oil yield from the last run.
   *
   * @return bio-oil yield fraction (0-1)
   */
  public double getActualBioOilYield() {
    return actualBioOilYield;
  }

  /**
   * Returns the actual gas yield from the last run.
   *
   * @return gas yield fraction (0-1)
   */
  public double getActualGasYield() {
    return actualGasYield;
  }

  /**
   * Returns the bio-oil HHV in MJ/kg, including the water in the oil.
   *
   * @return bio-oil HHV
   */
  public double getBioOilHHV() {
    return bioOilHHV;
  }

  /**
   * Returns the biochar HHV in MJ/kg, including the ash.
   *
   * @return biochar HHV
   */
  public double getBiocharHHV() {
    return biocharHHV;
  }

  /**
   * Returns the gas LHV in MJ/Nm3. The volume includes the water vapour in the gas.
   *
   * @return gas LHV
   */
  public double getGasLHVMjPerNm3() {
    return gasLHVMjPerNm3;
  }

  /**
   * Returns the energy yield as the fraction of feed energy recovered in all products. Feed, char and bio-oil count
   * with their higher heating value and the gas with its lower heating value.
   *
   * @return energy yield (0-1)
   */
  public double getEnergyYield() {
    return energyYield;
  }

  /**
   * Returns the warnings from the last run.
   *
   * @return unmodifiable list, empty if there are no warnings
   */
  public List<String> getWarnings() {
    return Collections.unmodifiableList(warnings);
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> outlets = new ArrayList<StreamInterface>();
    if (gasOutStream != null) {
      outlets.add(gasOutStream);
    }
    if (bioOilOutStream != null) {
      outlets.add(bioOilOutStream);
    }
    if (biocharOutStream != null) {
      outlets.add(biocharOutStream);
    }
    return Collections.unmodifiableList(outlets);
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    return Collections.unmodifiableList(new ArrayList<StreamInterface>());
  }

  /**
   * Runs the pyrolysis reactor simulation.
   *
   * <p>
   * First the yields are set or estimated. Then the elements of the biomass are distributed over char, bio-oil and gas.
   * The elements in the gas and the moisture of the biomass are brought to equilibrium at the pyrolysis temperature.
   * Finally, the three streams and the performance figures are calculated.
   * </p>
   *
   * @param id UUID for this run
   * @throws IllegalStateException if the input is missing or invalid, if the yields do not fit the composition of the
   * biomass, or if the equilibrium does not converge
   */
  @Override
  public void run(UUID id) {
    clearResults();
    validateInputs();
    if (!biomass.isCalculated()) {
      biomass.calculate();
    }
    estimateProductYields();
    validateYields();

    PyrolysisElementBalance balance = new PyrolysisElementBalance(biomass, biomassFeedRateKgPerHr, actualCharYield,
        actualBioOilYield);
    Stream gas = solveGas(balance, id);
    Stream bioOil = createBioOilStream(id);
    Stream biochar = createBiocharStream(id);

    gasOutStream = gas;
    bioOilOutStream = bioOil;
    biocharOutStream = biochar;
    calculatePerformanceMetrics(balance);
    addWarnings(balance);
    hasRun = true;
    setCalculationIdentifier(id);
  }

  /** Clears the results, so that a failed run cannot leave the figures of an earlier run behind. */
  private void clearResults() {
    hasRun = false;
    gasOutStream = null;
    bioOilOutStream = null;
    biocharOutStream = null;
    actualCharYield = Double.NaN;
    actualBioOilYield = Double.NaN;
    actualGasYield = Double.NaN;
    bioOilHHV = Double.NaN;
    biocharHHV = Double.NaN;
    gasLHVMjPerNm3 = Double.NaN;
    energyYield = Double.NaN;
    warnings = new ArrayList<String>();
  }

  /**
   * Checks the feed and the operating conditions.
   *
   * @throws IllegalStateException if an input is missing or outside its physical range
   */
  private void validateInputs() {
    if (biomass == null) {
      throw new IllegalStateException("Biomass characterization must be set before running");
    }
    if (!Double.isFinite(biomassFeedRateKgPerHr) || biomassFeedRateKgPerHr <= 0.0) {
      throw new IllegalStateException("Biomass feed rate must be positive");
    }
    if (!(biomass.getCarbonWt() > 0.0 && biomass.getHydrogenWt() > 0.0 && biomass.getOxygenWt() > 0.0
        && biomass.getNitrogenWt() >= 0.0 && biomass.getSulfurWt() >= 0.0)) {
      throw new IllegalStateException(
          "The ultimate analysis of the biomass must contain carbon, hydrogen and oxygen, and no negative values");
    }
    if (PyrolysisElementBalance.analysisSum(biomass) > MAXIMUM_ANALYSIS_SUM) {
      throw new IllegalStateException("The ultimate analysis of the biomass adds up to more than 100 wt%");
    }
    if (!(biomass.getMoisture() >= 0.0 && biomass.getMoisture() < 100.0)) {
      throw new IllegalStateException("Biomass moisture must be at least 0 and below 100 wt%");
    }
    if (!(biomass.getAsh() >= 0.0 && biomass.getAsh() < 100.0)) {
      throw new IllegalStateException("Biomass ash must be at least 0 and below 100 wt%");
    }
    if (!Double.isFinite(reactorPressure) || reactorPressure <= 0.0) {
      throw new IllegalStateException("Reactor pressure must be positive");
    }
    if (!Double.isFinite(pyrolysisTemperature) || pyrolysisTemperature <= 0.0) {
      throw new IllegalStateException("Pyrolysis temperature must be positive");
    }
  }

  /**
   * Checks the yields. Estimated yields always pass.
   *
   * @throws IllegalStateException if a yield is negative or if the yields do not add up to one
   */
  private void validateYields() {
    double sum = actualCharYield + actualBioOilYield + actualGasYield;
    if (!(Math.min(actualCharYield, Math.min(actualBioOilYield, actualGasYield)) >= 0.0)
        || Math.abs(sum - 1.0) > YIELD_SUM_TOLERANCE) {
      throw new IllegalStateException(
          "The char, bio-oil and gas yields must be non-negative and add up to 1, but the sum is " + sum);
    }
  }

  /**
   * Calculates the pyrolysis gas. The moisture of the biomass evaporates in the reactor and takes part in the
   * equilibrium.
   *
   * @param balance distribution of the elements
   * @param id calculation identifier
   * @return gas stream at the pyrolysis temperature
   */
  private Stream solveGas(PyrolysisElementBalance balance, UUID id) {
    double moistureFraction = biomass.getMoisture() / 100.0;
    double moisture = biomassFeedRateKgPerHr * moistureFraction / (1.0 - moistureFraction) * GRAMS_PER_KG / MW_WATER;
    SyngasEquilibrium equilibrium = new SyngasEquilibrium(balance.getGasCarbon(),
        balance.getGasHydrogen() + 2.0 * moisture, balance.getGasOxygen() + moisture, balance.getGasNitrogen(),
        balance.getGasSulfur());
    return equilibrium.solve(getName() + " gas", pyrolysisTemperature, reactorPressure, id);
  }

  /**
   * Creates the bio-oil stream at 25 C. It has the mass and the water of the bio-oil. n-Pentane stands for the organic
   * part.
   *
   * @param id calculation identifier
   * @return bio-oil stream
   */
  private Stream createBioOilStream(UUID id) {
    double oilGrams = biomassFeedRateKgPerHr * actualBioOilYield * GRAMS_PER_KG;
    double water = oilGrams * PyrolysisElementBalance.OIL_WATER_FRACTION / MW_WATER;
    double organic = oilGrams * (1.0 - PyrolysisElementBalance.OIL_WATER_FRACTION) / MW_PENTANE;

    SystemInterface oilFluid = new SystemSrkEos(PRODUCT_TEMPERATURE, reactorPressure);
    oilFluid.addComponent("water", Math.max(TRACE_FLOW, water), "mole/hr");
    oilFluid.addComponent("n-pentane", Math.max(TRACE_FLOW, organic), "mole/hr");
    return createProductStream("bio-oil", oilFluid, id);
  }

  /**
   * Creates the char stream at 25 C. The fluid has no solid carbon component, so methane carries the mass of char and
   * ash.
   *
   * @param id calculation identifier
   * @return char stream
   */
  private Stream createBiocharStream(UUID id) {
    double charGrams = biomassFeedRateKgPerHr * actualCharYield * GRAMS_PER_KG;
    SystemInterface charFluid = new SystemSrkEos(PRODUCT_TEMPERATURE, reactorPressure);
    charFluid.addComponent("methane", Math.max(TRACE_FLOW, charGrams / MW_METHANE), "mole/hr");
    return createProductStream("biochar", charFluid, id);
  }

  /**
   * Creates and runs a product stream.
   *
   * @param product product name, added to the name of the reactor
   * @param fluid fluid with its components
   * @param id calculation identifier
   * @return product stream
   */
  private Stream createProductStream(String product, SystemInterface fluid, UUID id) {
    fluid.setMixingRule("classic");
    fluid.init(0);
    Stream stream = new Stream(getName() + " " + product, fluid);
    stream.run(id);
    return stream;
  }

  /**
   * Adds a warning when the element balance needs a bio-oil that is unusually rich in carbon.
   *
   * @param balance distribution of the elements
   */
  private void addWarnings(PyrolysisElementBalance balance) {
    double oilCarbon = balance.getDryOilCarbonFraction();
    if (oilCarbon > HIGH_OIL_CARBON) {
      warnings.add(String.format(Locale.ROOT,
          "The yields leave little oxygen for the gas. The element balance then needs a dry bio-oil with %.0f %% "
              + "carbon, above the normal 50 to 65 %%. Check the yields against data for this feed and temperature",
          100.0 * oilCarbon));
    }
  }

  /**
   * Estimates product yields based on pyrolysis mode and biomass properties when user values are not set.
   *
   * <p>
   * Default correlations are derived from published literature averages:
   * </p>
   * <ul>
   * <li>Slow: char ~ 35%, oil ~ 30%, gas ~ 35%</li>
   * <li>Fast: char ~ 15-20%, oil ~ 50-65%, gas ~ 15-25%</li>
   * <li>Flash: char ~ 10-15%, oil ~ 55-70%, gas ~ 15-25%</li>
   * </ul>
   *
   * <p>
   * Temperature adjustments: higher temperature shifts yield from char toward gas. These averages are for feeds with
   * little ash, so they are applied to the ash-free part of the biomass. The ash is added to the char.
   * </p>
   */
  private void estimateProductYields() {
    if (userYieldsSet && !Double.isNaN(charYield) && !Double.isNaN(bioOilYield) && !Double.isNaN(gasYield)) {
      actualCharYield = charYield;
      actualBioOilYield = bioOilYield;
      actualGasYield = gasYield;
      return;
    }

    double tempC = pyrolysisTemperature - 273.15;
    double vm = biomass.getVolatileMatter(); // volatile matter %

    switch (pyrolysisMode) {
    case SLOW:
      actualCharYield = 0.35;
      actualBioOilYield = 0.30;
      actualGasYield = 0.35;
      break;
    case FAST:
      actualCharYield = 0.18;
      actualBioOilYield = 0.60;
      actualGasYield = 0.22;
      break;
    case FLASH:
      actualCharYield = 0.12;
      actualBioOilYield = 0.65;
      actualGasYield = 0.23;
      break;
    default:
      actualCharYield = 0.20;
      actualBioOilYield = 0.55;
      actualGasYield = 0.25;
      break;
    }

    // Temperature correction: higher T shifts char to gas
    if (tempC > 500.0) {
      double shift = Math.min(0.10, (tempC - 500.0) / 1000.0);
      actualCharYield = Math.max(0.05, actualCharYield - shift);
      actualGasYield = actualGasYield + shift;
    } else if (tempC < 400.0) {
      double shift = Math.min(0.10, (400.0 - tempC) / 1000.0);
      actualCharYield = actualCharYield + shift;
      actualBioOilYield = Math.max(0.10, actualBioOilYield - shift);
    }

    // Volatile matter correction: high VM favours oil + gas over char
    if (vm > 80.0) {
      double shift = (vm - 80.0) / 200.0;
      actualCharYield = Math.max(0.05, actualCharYield - shift);
      actualBioOilYield = actualBioOilYield + shift * 0.6;
      actualGasYield = actualGasYield + shift * 0.4;
    }

    // Normalise to sum to 1.0
    double total = actualCharYield + actualBioOilYield + actualGasYield;
    if (total > 0.0) {
      actualCharYield /= total;
      actualBioOilYield /= total;
      actualGasYield /= total;
    }

    double ashFraction = biomass.getAsh() / 100.0;
    actualCharYield = actualCharYield * (1.0 - ashFraction) + ashFraction;
    actualBioOilYield *= 1.0 - ashFraction;
    actualGasYield *= 1.0 - ashFraction;
  }

  /**
   * Calculates heating values and energy yield after simulation.
   *
   * @param balance distribution of the elements
   */
  private void calculatePerformanceMetrics(PyrolysisElementBalance balance) {
    SystemInterface gas = gasOutStream.getThermoSystem();
    // LHV contributions in MJ/Nm3: CO=12.63, H2=10.78, CH4=35.88
    gasLHVMjPerNm3 = getMoleFraction(gas, "CO") * 12.63 + getMoleFraction(gas, "hydrogen") * 10.78
        + getMoleFraction(gas, "methane") * 35.88;
    bioOilHHV = balance.getOilHHV();
    biocharHHV = balance.getCharHHV();

    // All energies are in MJ per kg dry biomass. The heating value of the biomass is per kg dry-ash-free material and
    // follows the analysis as given, so it is scaled to 100 % in the same way as the elements.
    double feedEnergy = biomass.getHHV() * 100.0 / PyrolysisElementBalance.analysisSum(biomass)
        * (1.0 - biomass.getAsh() / 100.0);
    // Nm3 at 0 C and 1 atm: 1 mole = 22.414 L
    double gasNm3PerKg = gas.getFlowRate("mole/hr") * 22.414 / 1000.0 / biomassFeedRateKgPerHr;
    double productEnergy = biocharHHV * actualCharYield + bioOilHHV * actualBioOilYield + gasLHVMjPerNm3 * gasNm3PerKg;
    energyYield = feedEnergy > 0.0 ? productEnergy / feedEnergy : Double.NaN;
  }

  /**
   * Returns the mole fraction of a component in a system, or 0 if not present.
   *
   * @param system the thermo system
   * @param componentName the component name
   * @return mole fraction
   */
  private double getMoleFraction(SystemInterface system, String componentName) {
    try {
      if (system.hasComponent(componentName)) {
        return system.getPhase(0).getComponent(componentName).getz();
      }
    } catch (Exception e) {
      logger.debug("Could not get mole fraction for {}: {}", componentName, e.getMessage());
    }
    return 0.0;
  }

  /**
   * Returns a map of key results from the pyrolysis simulation.
   *
   * @return map of result name to value
   */
  public Map<String, Object> getResults() {
    Map<String, Object> results = new LinkedHashMap<String, Object>();
    results.put("pyrolysisMode", pyrolysisMode.name());
    results.put("pyrolysisTemperature_C", pyrolysisTemperature - 273.15);
    results.put("reactorPressure_bara", reactorPressure);
    results.put("charYield", actualCharYield);
    results.put("bioOilYield", actualBioOilYield);
    results.put("gasYield", actualGasYield);
    results.put("bioOilHHV_MJperKg", bioOilHHV);
    results.put("biocharHHV_MJperKg", biocharHHV);
    results.put("gasLHV_MJperNm3", gasLHVMjPerNm3);
    results.put("energyYield", energyYield);
    results.put("warnings", new ArrayList<String>(warnings));

    if (gasOutStream != null) {
      SystemInterface gas = gasOutStream.getThermoSystem();
      if (gas != null) {
        results.put("gasFlow_kgPerHr", gasOutStream.getFlowRate("kg/hr"));
        results.put("bioOilFlow_kgPerHr", bioOilOutStream.getFlowRate("kg/hr"));
        results.put("biocharFlow_kgPerHr", biocharOutStream.getFlowRate("kg/hr"));
        Map<String, Double> composition = new LinkedHashMap<String, Double>();
        for (int i = 0; i < gas.getPhase(0).getNumberOfComponents(); i++) {
          String cname = gas.getPhase(0).getComponent(i).getComponentName();
          double z = gas.getPhase(0).getComponent(i).getz();
          if (z > 1e-10) {
            composition.put(cname, z);
          }
        }
        results.put("gasComposition_molFrac", composition);
      }
    }
    return results;
  }

  /**
   * Returns a JSON string with the pyrolysis results.
   *
   * @return JSON results string
   */
  @Override
  public String toJson() {
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(getResults());
  }

  /** {@inheritDoc} */
  @Override
  public String toString() {
    if (!hasRun) {
      return "PyrolysisReactor '" + getName() + "' (not yet run)";
    }
    StringBuilder sb = new StringBuilder();
    sb.append("PyrolysisReactor '").append(getName()).append("'\n");
    sb.append(String.format("  Mode: %s, T = %.0f C%n", pyrolysisMode, pyrolysisTemperature - 273.15));
    sb.append(String.format("  Yields: char = %.1f%%, oil = %.1f%%, gas = %.1f%%%n", actualCharYield * 100,
        actualBioOilYield * 100, actualGasYield * 100));
    sb.append(String.format("  Gas LHV = %.2f MJ/Nm3%n", gasLHVMjPerNm3));
    sb.append(String.format("  Energy yield = %.3f%n", energyYield));
    return sb.toString();
  }
}
