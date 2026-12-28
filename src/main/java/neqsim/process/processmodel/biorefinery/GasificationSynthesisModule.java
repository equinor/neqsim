package neqsim.process.processmodel.biorefinery;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.reactor.BiomassGasifier;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessModule;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.characterization.BiomassCharacterization;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Pre-built biorefinery module for biomass gasification and Fischer-Tropsch synthesis.
 *
 * <p>
 * Composes a {@link BiomassGasifier}, syngas cleanup (tar removal, cooling), and a simplified Fischer-Tropsch (FT)
 * reactor into a complete biomass-to-liquids process. The module takes a biomass feed stream and produces a synthetic
 * liquid product and tail gas.
 * </p>
 *
 * <p>
 * The internal process is:
 * </p>
 * <ol>
 * <li>Biomass gasification to produce syngas (CO, H2, CO2)</li>
 * <li>Syngas cooling and tar/particulate removal</li>
 * <li>Fischer-Tropsch synthesis to normal paraffins: n CO + (2n+1) H2 &rarr; CnH2n+2 + n H2O</li>
 * <li>Product separation (liquid hydrocarbons + tail gas)</li>
 * </ol>
 *
 * <p>
 * The chain growth probability alpha sets the products with the Anderson-Schulz-Flory distribution. Paraffins with 1 to
 * 19 carbon atoms are separate components, and all heavier paraffins are lumped as nC30. The FT liquid holds the
 * products with five or more carbon atoms (C5+), as with an ideal product recovery. A flash at the reactor conditions
 * gives another liquid, because naphtha and diesel are mostly vapour there. The tail gas holds everything else: the
 * syngas that did not react (with its nitrogen, CO2, H2S and water), the C1 to C4 products and the water made by the
 * synthesis. The two outlets together have the mass of the syngas.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class GasificationSynthesisModule extends ProcessModule {
  private static final long serialVersionUID = 1005L;
  private static final Logger logger = LogManager.getLogger(GasificationSynthesisModule.class);

  /** Database names of the normal paraffins with 1 to 19 carbon atoms, in order of carbon number. */
  private static final String[] PARAFFIN_NAMES = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-hexane",
      "n-heptane", "n-octane", "n-nonane", "nC10", "nC11", "nC12", "nC13", "nC14", "nC15", "nC16", "nC17", "nC18",
      "nC19"};
  /** Component that represents all paraffins heavier than those in {@link #PARAFFIN_NAMES}. */
  private static final String WAX_NAME = "nC30";
  /** Carbon number of {@link #WAX_NAME}. */
  private static final int WAX_CARBON_NUMBER = 30;
  /** Smallest carbon number that is recovered in the FT liquid. */
  private static final int FIRST_LIQUID_CARBON_NUMBER = 5;
  /** Trace amount in mol/s that keeps a component in a fluid when nothing is left of it. */
  private static final double TRACE_MOLES = 1.0e-10;
  /** Largest accepted difference between the mass into and out of the synthesis step, as a fraction. */
  private static final double MASS_BALANCE_TOLERANCE = 0.01;

  // ── Configuration ──
  /** Gasifier type. */
  private BiomassGasifier.GasifierType gasifierType = BiomassGasifier.GasifierType.FLUIDIZED_BED;
  /** Gasifier temperature in Celsius. */
  private double gasifierTemperatureC = 850.0;
  /** Equivalence ratio for gasifier. */
  private double equivalenceRatio = 0.25;
  /** Steam-to-biomass ratio. */
  private double steamToBiomassRatio = 0.0;
  /** Syngas cooling target temperature in Celsius. */
  private double syngasCoolingTemperatureC = 200.0;
  /** FT reactor temperature in Celsius. */
  private double ftReactorTemperatureC = 230.0;
  /** FT reactor pressure in bara. */
  private double ftReactorPressureBara = 25.0;
  /** CO single-pass conversion in FT reactor (fraction, 0-1). */
  private double ftConversion = 0.40;
  /** Alpha chain-growth probability for FT product distribution. */
  private double ftAlpha = 0.85;

  // ── Internal equipment ──
  private transient BiomassGasifier gasifier;
  private transient BiomassCharacterization biomass;
  private transient StreamInterface ftLiquidStream;
  private transient StreamInterface tailGasStream;

  /** Biomass feed rate in kg/hr (dry basis). */
  private double biomassFeedRateKgPerHr = 1000.0;

  // ── Results ──
  private double syngasFlowKgPerHr = 0.0;
  private double ftLiquidFlowKgPerHr = 0.0;
  private double tailGasFlowKgPerHr = 0.0;
  private double syngasH2COmolRatio = 0.0;
  /** CO conversion that the last run used, which is below the requested one when hydrogen runs out. */
  private double actualFtConversion = 0.0;
  /** True when the hydrogen in the syngas did not allow the requested CO conversion. */
  private boolean hydrogenLimited = false;
  /** Relative mass balance error of the synthesis step in the last run, in percent of the syngas. */
  private double massBalanceErrorPercent = 0.0;
  private boolean hasRun = false;

  /**
   * Creates a gasification-synthesis module with the given name.
   *
   * @param name module name
   */
  public GasificationSynthesisModule(String name) {
    super(name);
  }

  /**
   * Sets the biomass feedstock and feed rate.
   *
   * @param biomassChar the biomass characterization
   * @param feedRateKgPerHr dry biomass feed rate in kg/hr
   */
  public void setBiomass(BiomassCharacterization biomassChar, double feedRateKgPerHr) {
    this.biomass = biomassChar;
    this.biomassFeedRateKgPerHr = feedRateKgPerHr;
  }

  /**
   * Sets the biomass feed rate.
   *
   * @param feedRateKgPerHr dry biomass feed rate in kg/hr
   */
  public void setBiomassFeedRateKgPerHr(double feedRateKgPerHr) {
    this.biomassFeedRateKgPerHr = feedRateKgPerHr;
  }

  /**
   * Sets the gasifier type.
   *
   * @param type gasifier type
   */
  public void setGasifierType(BiomassGasifier.GasifierType type) {
    this.gasifierType = type;
  }

  /**
   * Sets the gasifier temperature.
   *
   * @param temperatureC gasifier temperature in Celsius
   */
  public void setGasifierTemperatureC(double temperatureC) {
    this.gasifierTemperatureC = temperatureC;
  }

  /**
   * Sets the equivalence ratio.
   *
   * @param ratio equivalence ratio (0-1)
   */
  public void setEquivalenceRatio(double ratio) {
    this.equivalenceRatio = ratio;
  }

  /**
   * Sets the steam-to-biomass ratio.
   *
   * @param ratio steam to biomass mass ratio
   */
  public void setSteamToBiomassRatio(double ratio) {
    this.steamToBiomassRatio = ratio;
  }

  /**
   * Sets the FT reactor temperature.
   *
   * @param temperatureC FT reactor temperature in Celsius
   */
  public void setFtReactorTemperatureC(double temperatureC) {
    this.ftReactorTemperatureC = temperatureC;
  }

  /**
   * Sets the FT reactor pressure.
   *
   * @param pressureBara FT reactor pressure in bara
   */
  public void setFtReactorPressureBara(double pressureBara) {
    this.ftReactorPressureBara = pressureBara;
  }

  /**
   * Sets the requested FT CO conversion. A run uses a lower value when the syngas has too little hydrogen, see
   * {@link #getActualFtConversion()}.
   *
   * @param conversion CO single-pass conversion (0-1); values outside the range are set to the nearest limit
   * @throws IllegalArgumentException if the conversion is not a number
   */
  public void setFtConversion(double conversion) {
    this.ftConversion = limitToFraction("FT conversion", conversion);
  }

  /**
   * Sets the FT alpha chain-growth probability. A higher value gives heavier products: 0 gives methane only, and 1
   * gives wax only.
   *
   * @param alpha alpha parameter (0-1); values outside the range are set to the nearest limit
   * @throws IllegalArgumentException if alpha is not a number
   */
  public void setFtAlpha(double alpha) {
    this.ftAlpha = limitToFraction("FT alpha", alpha);
  }

  /**
   * Limits an input to the range from 0 to 1, and tells the user when the value is changed.
   *
   * @param name name of the input, used in messages
   * @param value the value given by the user
   * @return the value, or the nearest limit when it is outside the range
   * @throws IllegalArgumentException if the value is not a number
   */
  private static double limitToFraction(String name, double value) {
    if (Double.isNaN(value)) {
      throw new IllegalArgumentException(name + " must be a number between 0 and 1");
    }
    double limited = Math.max(0.0, Math.min(1.0, value));
    if (limited != value) {
      logger.warn("{} must be between 0 and 1. {} was given, and {} is used", name, value, limited);
    }
    return limited;
  }

  /**
   * Returns the FT liquid product stream.
   *
   * @return liquid product stream
   */
  public StreamInterface getFtLiquidStream() {
    return ftLiquidStream;
  }

  /**
   * Returns the tail gas stream.
   *
   * @return tail gas stream
   */
  public StreamInterface getTailGasStream() {
    return tailGasStream;
  }

  /**
   * Returns the syngas H2/CO ratio.
   *
   * @return H2/CO molar ratio
   */
  public double getSyngasH2COmolRatio() {
    return syngasH2COmolRatio;
  }

  /**
   * Returns the FT liquid flow rate.
   *
   * @return FT liquid flow in kg/hr
   */
  public double getFtLiquidFlowKgPerHr() {
    return ftLiquidFlowKgPerHr;
  }

  /**
   * Returns the CO conversion that the last run used.
   *
   * @return fraction of the CO that reacted; below the requested conversion when the hydrogen ran out
   */
  public double getActualFtConversion() {
    return actualFtConversion;
  }

  /**
   * Tells whether the hydrogen in the syngas limited the CO conversion in the last run.
   *
   * @return true if the requested conversion was not reached
   */
  public boolean isHydrogenLimited() {
    return hydrogenLimited;
  }

  /**
   * Builds and runs the gasification + FT synthesis process.
   *
   * @param id calculation identifier
   */
  @Override
  public void run(UUID id) {
    logger.info("Running GasificationSynthesisModule: " + getName());
    // A run that stops with an error must not leave the results of an earlier run marked as valid.
    hasRun = false;

    // Create default biomass if not set
    if (biomass == null) {
      biomass = BiomassCharacterization.library("wood_chips");
    }

    // ── Step 1: Biomass Gasification ──
    gasifier = new BiomassGasifier(getName() + "_gasifier");
    gasifier.setBiomass(biomass, biomassFeedRateKgPerHr);
    gasifier.setGasifierType(gasifierType);
    gasifier.setGasificationTemperature(gasifierTemperatureC + 273.15);
    gasifier.setEquivalenceRatio(equivalenceRatio);
    if (steamToBiomassRatio > 0) {
      gasifier.setAgentType(BiomassGasifier.AgentType.AIR_STEAM);
      gasifier.setSteamToBiomassRatio(steamToBiomassRatio);
    }

    ProcessSystem gasificationSystem = new ProcessSystem();
    gasificationSystem.add(gasifier);
    gasificationSystem.run(id);

    StreamInterface syngasStream = gasifier.getSyngasOutStream();
    syngasFlowKgPerHr = syngasStream.getFlowRate("kg/hr");

    // ── Step 2: Syngas Cooling ──
    Cooler syngasCooler = new Cooler(getName() + "_syngasCooler", syngasStream);
    syngasCooler.setOutletTemperature(273.15 + syngasCoolingTemperatureC);

    ProcessSystem coolingSystem = new ProcessSystem();
    coolingSystem.add(syngasCooler);
    coolingSystem.run(id);

    // ── Step 3: Fischer-Tropsch synthesis and product separation ──
    runFischerTropsch(syngasCooler.getOutletStream().getFluid(), id);

    hasRun = true;
    setCalculationIdentifier(id);
    logger.info("GasificationSynthesisModule completed: " + getName());
  }

  /**
   * Converts the syngas to paraffins and water, and makes the two outlet streams.
   *
   * <p>
   * The amounts are in mol/s. Only hydrogen and CO are consumed; every other syngas component goes to the tail gas
   * unchanged. That is why the mass balance closes for any syngas composition.
   * </p>
   *
   * @param syngas the cooled syngas
   * @param id calculation identifier
   */
  private void runFischerTropsch(SystemInterface syngas, UUID id) {
    double hydrogen = molesOf(syngas, "hydrogen");
    double carbonMonoxide = molesOf(syngas, "CO");
    syngasH2COmolRatio = carbonMonoxide > 0.0 ? hydrogen / carbonMonoxide : 0.0;

    double[] carbonFractions = productCarbonFractions(ftAlpha);
    double hydrogenPerCO = hydrogenDemandPerCO(carbonFractions);
    double reactedCO = carbonMonoxide * ftConversion;
    hydrogenLimited = reactedCO * hydrogenPerCO > hydrogen;
    if (hydrogenLimited) {
      reactedCO = hydrogen / hydrogenPerCO;
    }
    actualFtConversion = carbonMonoxide > 0.0 ? reactedCO / carbonMonoxide : 0.0;
    if (hydrogenLimited) {
      logger.warn("{}: the hydrogen in the syngas allows a CO conversion of {}, not the requested {}", getName(),
          actualFtConversion, ftConversion);
    }

    Map<String, Double> liquidMoles = new LinkedHashMap<String, Double>();
    Map<String, Double> tailGasMoles = new LinkedHashMap<String, Double>();
    for (int i = 0; i < syngas.getNumberOfComponents(); i++) {
      tailGasMoles.put(syngas.getComponent(i).getComponentName(), syngas.getComponent(i).getNumberOfmoles());
    }
    addMoles(tailGasMoles, "hydrogen", -reactedCO * hydrogenPerCO);
    addMoles(tailGasMoles, "CO", -reactedCO);
    addMoles(tailGasMoles, "water", reactedCO);
    for (int i = 0; i < carbonFractions.length; i++) {
      int carbonNumber = carbonNumberOfProduct(i);
      Map<String, Double> outlet = carbonNumber < FIRST_LIQUID_CARBON_NUMBER ? tailGasMoles : liquidMoles;
      addMoles(outlet, nameOfProduct(i), reactedCO * carbonFractions[i] / carbonNumber);
    }

    ftLiquidStream = createProductStream("_FTliquid", liquidMoles, id);
    tailGasStream = createProductStream("_tailGas", tailGasMoles, id);
    ftLiquidFlowKgPerHr = ftLiquidStream.getFlowRate("kg/hr");
    tailGasFlowKgPerHr = tailGasStream.getFlowRate("kg/hr");
    verifySynthesisMassBalance();
  }

  /**
   * Calculates how the reacted carbon is spread over the products with the Anderson-Schulz-Flory distribution.
   *
   * <p>
   * A chain on the catalyst grows by one carbon atom with probability alpha, and leaves the catalyst with probability
   * (1 - alpha). The share of the carbon that ends in chains with n atoms is then n (1 - alpha)^2 alpha^(n-1). The sum
   * of this series from n = N and up is alpha^(N-1) (N (1 - alpha) + alpha), which is the share of the wax lump. The
   * shares add up to 1, also for alpha 0 and 1.
   * </p>
   *
   * @param alpha chain growth probability (0-1)
   * @return fraction of the reacted carbon in each paraffin of {@link #PARAFFIN_NAMES}, followed by the wax lump
   */
  private static double[] productCarbonFractions(double alpha) {
    double[] fractions = new double[PARAFFIN_NAMES.length + 1];
    double alphaPower = 1.0;
    for (int i = 0; i < PARAFFIN_NAMES.length; i++) {
      fractions[i] = (i + 1) * (1.0 - alpha) * (1.0 - alpha) * alphaPower;
      alphaPower *= alpha;
    }
    int firstWaxCarbonNumber = PARAFFIN_NAMES.length + 1;
    fractions[PARAFFIN_NAMES.length] = alphaPower * (firstWaxCarbonNumber * (1.0 - alpha) + alpha);
    return fractions;
  }

  /**
   * Calculates the hydrogen that reacts for each CO.
   *
   * <p>
   * A paraffin with n carbon atoms takes 2 + 1/n hydrogen molecules per CO: one for the water, one for the CH2 group,
   * and one per paraffin molecule for the two chain ends.
   * </p>
   *
   * @param carbonFractions fraction of the reacted carbon in each product
   * @return mol hydrogen per mol CO, from about 2 for wax to 3 for methane
   */
  private static double hydrogenDemandPerCO(double[] carbonFractions) {
    double demand = 2.0;
    for (int i = 0; i < carbonFractions.length; i++) {
      demand += carbonFractions[i] / carbonNumberOfProduct(i);
    }
    return demand;
  }

  /**
   * Returns the carbon number of a product.
   *
   * @param index position in the array from {@link #productCarbonFractions(double)}
   * @return number of carbon atoms in the molecule
   */
  private static int carbonNumberOfProduct(int index) {
    return index < PARAFFIN_NAMES.length ? index + 1 : WAX_CARBON_NUMBER;
  }

  /**
   * Returns the database name of a product.
   *
   * @param index position in the array from {@link #productCarbonFractions(double)}
   * @return component name
   */
  private static String nameOfProduct(int index) {
    return index < PARAFFIN_NAMES.length ? PARAFFIN_NAMES[index] : WAX_NAME;
  }

  /**
   * Returns the amount of a component in all phases of a fluid.
   *
   * @param fluid the fluid to read
   * @param componentName component name
   * @return amount in mol/s, or 0 when the fluid does not have the component
   */
  private static double molesOf(SystemInterface fluid, String componentName) {
    return fluid.hasComponent(componentName) ? fluid.getComponent(componentName).getNumberOfmoles() : 0.0;
  }

  /**
   * Adds an amount to a component in a composition.
   *
   * @param composition amounts in mol/s by component name
   * @param componentName component name; it is added to the composition when it is missing
   * @param moles amount to add in mol/s, negative for a component that is consumed
   */
  private static void addMoles(Map<String, Double> composition, String componentName, double moles) {
    Double present = composition.get(componentName);
    composition.put(componentName, (present == null ? 0.0 : present) + moles);
  }

  /**
   * Makes an outlet stream at the reactor temperature and pressure.
   *
   * @param nameSuffix text after the module name in the stream name
   * @param composition amounts in mol/s by component name
   * @param id calculation identifier
   * @return the solved stream
   */
  private StreamInterface createProductStream(String nameSuffix, Map<String, Double> composition, UUID id) {
    SystemInterface fluid = new SystemSrkEos(273.15 + ftReactorTemperatureC, ftReactorPressureBara);
    for (Map.Entry<String, Double> entry : composition.entrySet()) {
      fluid.addComponent(entry.getKey(), Math.max(entry.getValue(), TRACE_MOLES));
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream(getName() + nameSuffix, fluid);
    stream.run(id);
    return stream;
  }

  /**
   * Compares the mass of the two outlets with the mass of the syngas.
   *
   * @throws IllegalStateException if the difference is above {@link #MASS_BALANCE_TOLERANCE}
   */
  private void verifySynthesisMassBalance() {
    double difference = ftLiquidFlowKgPerHr + tailGasFlowKgPerHr - syngasFlowKgPerHr;
    massBalanceErrorPercent = syngasFlowKgPerHr > 0.0 ? 100.0 * difference / syngasFlowKgPerHr : 0.0;
    // The negated test also catches a result that is not a number.
    if (!(Math.abs(massBalanceErrorPercent) <= 100.0 * MASS_BALANCE_TOLERANCE)) {
      throw new IllegalStateException(getName() + ": the products of the Fischer-Tropsch step differ from the syngas"
          + " by " + massBalanceErrorPercent + " % of its mass");
    }
  }

  /**
   * Returns a results map. {@code ftConversion} is the conversion that the run used, and {@code ftConversionRequested}
   * the one that was asked for.
   *
   * @return map of result names to values
   */
  public Map<String, Object> getResults() {
    Map<String, Object> results = new LinkedHashMap<String, Object>();
    results.put("moduleName", getName());
    results.put("processType", "Gasification + Fischer-Tropsch");
    results.put("gasifierType", gasifierType.name());
    results.put("gasifierTemperature_C", gasifierTemperatureC);
    results.put("equivalenceRatio", equivalenceRatio);
    results.put("ftConversion", hasRun ? actualFtConversion : ftConversion);
    results.put("ftConversionRequested", ftConversion);
    results.put("ftHydrogenLimited", hydrogenLimited);
    results.put("ftAlpha", ftAlpha);
    results.put("ftReactorTemperature_C", ftReactorTemperatureC);
    results.put("ftReactorPressure_bara", ftReactorPressureBara);
    results.put("syngasFlow_kg_per_hr", syngasFlowKgPerHr);
    results.put("syngasH2COratio", syngasH2COmolRatio);
    results.put("ftLiquidFlow_kg_per_hr", ftLiquidFlowKgPerHr);
    results.put("tailGasFlow_kg_per_hr", tailGasFlowKgPerHr);
    results.put("massBalanceError_percent", massBalanceErrorPercent);
    results.put("hasRun", hasRun);
    return results;
  }

  /**
   * Returns a JSON string of results.
   *
   * @return JSON string
   */
  public String toJson() {
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(getResults());
  }
}
