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
 * Biomass gasifier reactor for thermochemical conversion of solid biomass to syngas.
 *
 * <p>
 * The converted carbon, the hydrogen, oxygen, nitrogen and sulfur of the biomass, its moisture and the gasification
 * agent are brought to gas-phase equilibrium (see {@link GibbsReactor}). The carbon that is not converted leaves with
 * the ash. The carbon conversion is an input. The gasifier type is stored for reporting and does not change the result.
 * </p>
 *
 * <p>
 * Limits: tar and solid carbon are not product species, and equilibrium gives less methane than most real gasifiers
 * below about 900 C. The syngas volume and heating value include the water vapour.
 * </p>
 *
 * <h2>Gasifier Types</h2>
 * <ul>
 * <li><b>DOWNDRAFT</b> — co-current flow, low tar, typical for small-scale power</li>
 * <li><b>UPDRAFT</b> — counter-current flow, high tar, high thermal efficiency</li>
 * <li><b>FLUIDIZED_BED</b> — bubbling/circulating, good for large-scale and varied feedstocks</li>
 * </ul>
 *
 * <h2>Gasification Agents</h2>
 * <ul>
 * <li>Air (default) — produces N2-diluted syngas</li>
 * <li>Oxygen — higher quality syngas</li>
 * <li>Steam — hydrogen-rich syngas</li>
 * <li>Air + steam combinations</li>
 * </ul>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");
 *
 * BiomassGasifier gasifier = new BiomassGasifier("Gasifier");
 * gasifier.setBiomass(wood, 1000.0); // 1000 kg/hr
 * gasifier.setGasifierType(BiomassGasifier.GasifierType.DOWNDRAFT);
 * gasifier.setEquivalenceRatio(0.25);
 * gasifier.setGasificationTemperature(1073.15); // 800 C
 * gasifier.run();
 *
 * StreamInterface syngas = gasifier.getSyngasOutStream();
 * StreamInterface charAsh = gasifier.getCharAshOutStream();
 * </pre>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class BiomassGasifier extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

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

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(BiomassGasifier.class);

  /** Gasifier type enumeration. */
  public enum GasifierType {
    /** Co-current downdraft gasifier, low tar. */
    DOWNDRAFT,
    /** Counter-current updraft gasifier, high tar. */
    UPDRAFT,
    /** Bubbling or circulating fluidized bed gasifier. */
    FLUIDIZED_BED
  }

  /** Gasification agent type. */
  public enum AgentType {
    /** Air gasification (default). */
    AIR,
    /** Pure oxygen gasification. */
    OXYGEN,
    /** Steam gasification. */
    STEAM,
    /** Combined air and steam gasification. */
    AIR_STEAM
  }

  // ── Configuration ──
  /** The biomass feedstock characterization. */
  private BiomassCharacterization biomass;
  /** Biomass feed rate in kg/hr (dry basis). */
  private double biomassFeedRateKgPerHr = 0.0;
  /** Gasifier type. */
  private GasifierType gasifierType = GasifierType.DOWNDRAFT;
  /** Gasification agent. */
  private AgentType agentType = AgentType.AIR;
  /** Equivalence ratio (actual air / stoichiometric air). Typically 0.2-0.4. */
  private double equivalenceRatio = 0.25;
  /** Steam-to-biomass mass ratio (for STEAM and AIR_STEAM agents). */
  private double steamToBiomassRatio = 0.0;
  /** Gasification temperature in Kelvin. If NaN, it is calculated from an energy balance without heat loss. */
  private double gasificationTemperature = Double.NaN;
  /** Gasification pressure in bara. */
  private double gasificationPressure = 1.01325;
  /** Carbon conversion efficiency (0-1). Fraction of feed carbon converted to gas. */
  private double carbonConversionEfficiency = 0.95;

  // ── Output streams ──
  /** Syngas (product gas) outlet stream. */
  private StreamInterface syngasOutStream;
  /** Char and ash residue outlet stream. */
  private StreamInterface charAshOutStream;
  /** Optional external gasification agent inlet stream. */
  private StreamInterface agentInletStream;

  // ── Results ──
  /** Cold gas efficiency (LHV syngas / LHV feed, 0-1). */
  private double coldGasEfficiency = Double.NaN;
  /** Syngas yield in Nm3 per kg dry biomass. */
  private double syngasYieldNm3PerKg = Double.NaN;
  /** Syngas LHV in MJ/Nm3. */
  private double syngasLHVMjPerNm3 = Double.NaN;
  /** Char yield as fraction of dry biomass feed (0-1). */
  private double charYieldFraction = Double.NaN;
  /** Whether the gasifier has been run. */
  private boolean hasRun = false;
  /** Warnings of the last run. */
  private List<String> warnings = new ArrayList<String>();

  // ── Atomic masses ──
  private static final double MW_C = 12.011;
  private static final double MW_H = 1.008;
  private static final double MW_O = 15.999;
  private static final double MW_N = 14.007;
  private static final double MW_S = 32.065;
  private static final double MW_WATER = 18.015;
  /** Grams per kilogram. Molar masses are in g/mol, so mass flows must be in g/hr to give mol/hr. */
  private static final double GRAMS_PER_KG = 1000.0;
  /** Moles of nitrogen per mole of oxygen in air. */
  private static final double AIR_N2_PER_O2 = 0.79 / 0.21;

  // ── Enthalpies of formation at 25 C in J/mol ──
  private static final double CO2_FORMATION_ENTHALPY = -393510.0;
  private static final double LIQUID_WATER_FORMATION_ENTHALPY = -285830.0;
  private static final double WATER_VAPOUR_FORMATION_ENTHALPY = -241830.0;
  private static final double SO2_FORMATION_ENTHALPY = -296800.0;

  // ── Adiabatic energy balance ──
  /** Mean heat capacity of carbon between 25 C and gasification temperature in J/(mol K). */
  private static final double CHAR_HEAT_CAPACITY = 18.0;
  /** Mean heat capacity of ash in J/(g K). */
  private static final double ASH_HEAT_CAPACITY = 1.0;
  /** Lowest temperature of the adiabatic search in K. */
  private static final double MINIMUM_ADIABATIC_TEMPERATURE = 700.0;
  /** Highest temperature of the adiabatic search in K. */
  private static final double MAXIMUM_ADIABATIC_TEMPERATURE = 2500.0;
  /** Tolerance of the adiabatic temperature in K. */
  private static final double ADIABATIC_TOLERANCE_K = 0.01;

  /** Cold gas efficiency below which a warning is given. */
  private static final double MINIMUM_PLAUSIBLE_EFFICIENCY = 0.1;

  /**
   * Creates a biomass gasifier with the given name.
   *
   * @param name equipment name
   */
  public BiomassGasifier(String name) {
    super(name);
  }

  /**
   * Sets the biomass feedstock and feed rate.
   *
   * @param biomass the biomass characterization
   * @param feedRateKgPerHr dry biomass feed rate in kg/hr
   */
  public void setBiomass(BiomassCharacterization biomass, double feedRateKgPerHr) {
    this.biomass = biomass;
    this.biomassFeedRateKgPerHr = feedRateKgPerHr;
  }

  /**
   * Sets the gasifier type.
   *
   * @param type the gasifier type
   */
  public void setGasifierType(GasifierType type) {
    this.gasifierType = type;
  }

  /**
   * Gets the gasifier type.
   *
   * @return gasifier type
   */
  public GasifierType getGasifierType() {
    return gasifierType;
  }

  /**
   * Sets the gasification agent type.
   *
   * @param agent the gasification agent
   */
  public void setAgentType(AgentType agent) {
    this.agentType = agent;
  }

  /**
   * Gets the gasification agent type.
   *
   * @return agent type
   */
  public AgentType getAgentType() {
    return agentType;
  }

  /**
   * Sets the equivalence ratio (ER = actual air / stoichiometric air). Typical range: 0.2 to 0.4.
   *
   * @param er equivalence ratio
   */
  public void setEquivalenceRatio(double er) {
    this.equivalenceRatio = Math.max(0.0, Math.min(1.0, er));
  }

  /**
   * Gets the equivalence ratio.
   *
   * @return equivalence ratio
   */
  public double getEquivalenceRatio() {
    return equivalenceRatio;
  }

  /**
   * Sets the steam-to-biomass mass ratio for steam or air-steam gasification.
   *
   * @param ratio steam-to-biomass ratio (kg steam / kg dry biomass)
   */
  public void setSteamToBiomassRatio(double ratio) {
    this.steamToBiomassRatio = Math.max(0.0, ratio);
  }

  /**
   * Gets the steam-to-biomass ratio.
   *
   * @return steam-to-biomass ratio
   */
  public double getSteamToBiomassRatio() {
    return steamToBiomassRatio;
  }

  /**
   * Sets the gasification temperature in Kelvin. If not set, it is calculated from an energy balance without heat loss.
   *
   * @param temperatureK temperature in Kelvin
   */
  public void setGasificationTemperature(double temperatureK) {
    this.gasificationTemperature = temperatureK;
  }

  /**
   * Sets the gasification temperature with unit specification.
   *
   * @param temperature temperature value
   * @param unit unit string ("K", "C", "F")
   */
  public void setGasificationTemperature(double temperature, String unit) {
    if ("C".equalsIgnoreCase(unit)) {
      this.gasificationTemperature = temperature + 273.15;
    } else if ("F".equalsIgnoreCase(unit)) {
      this.gasificationTemperature = (temperature - 32.0) * 5.0 / 9.0 + 273.15;
    } else {
      this.gasificationTemperature = temperature;
    }
  }

  /**
   * Gets the gasification temperature in Kelvin.
   *
   * @return gasification temperature in K
   */
  public double getGasificationTemperature() {
    return gasificationTemperature;
  }

  /**
   * Sets the gasification pressure in bara.
   *
   * @param pressureBara pressure in bara
   */
  public void setGasificationPressure(double pressureBara) {
    this.gasificationPressure = pressureBara;
  }

  /**
   * Gets the gasification pressure in bara.
   *
   * @return pressure in bara
   */
  public double getGasificationPressure() {
    return gasificationPressure;
  }

  /**
   * Sets the carbon conversion efficiency (0 to 1).
   *
   * @param efficiency carbon conversion efficiency
   */
  public void setCarbonConversionEfficiency(double efficiency) {
    this.carbonConversionEfficiency = Math.max(0.0, Math.min(1.0, efficiency));
  }

  /**
   * Gets the carbon conversion efficiency.
   *
   * @return carbon conversion efficiency (0-1)
   */
  public double getCarbonConversionEfficiency() {
    return carbonConversionEfficiency;
  }

  /**
   * Sets an optional external gasification agent inlet stream. The stream is listed as an inlet, but it is not used in
   * the calculation: the agent always follows from the agent type and its ratios. {@link #getWarnings()} reports this.
   *
   * @param stream the gasification agent stream
   */
  public void setAgentInletStream(StreamInterface stream) {
    this.agentInletStream = stream;
  }

  /**
   * Returns the syngas outlet stream.
   *
   * @return syngas outlet stream, or null if not yet run
   */
  public StreamInterface getSyngasOutStream() {
    return syngasOutStream;
  }

  /**
   * Returns the char/ash residue outlet stream.
   *
   * @return char/ash outlet stream, or null if not yet run
   */
  public StreamInterface getCharAshOutStream() {
    return charAshOutStream;
  }

  /**
   * Returns the cold gas efficiency (LHV_syngas / LHV_feed).
   *
   * @return cold gas efficiency (0-1)
   */
  public double getColdGasEfficiency() {
    return coldGasEfficiency;
  }

  /**
   * Returns the syngas yield in Nm3 per kg dry biomass.
   *
   * @return syngas yield
   */
  public double getSyngasYieldNm3PerKg() {
    return syngasYieldNm3PerKg;
  }

  /**
   * Returns the syngas lower heating value in MJ/Nm3.
   *
   * @return syngas LHV
   */
  public double getSyngasLHVMjPerNm3() {
    return syngasLHVMjPerNm3;
  }

  /**
   * Returns the char yield as a fraction of dry biomass feed.
   *
   * @return char yield fraction (0-1)
   */
  public double getCharYieldFraction() {
    return charYieldFraction;
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> outlets = new ArrayList<StreamInterface>();
    if (syngasOutStream != null) {
      outlets.add(syngasOutStream);
    }
    if (charAshOutStream != null) {
      outlets.add(charAshOutStream);
    }
    return Collections.unmodifiableList(outlets);
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    List<StreamInterface> inlets = new ArrayList<StreamInterface>();
    if (agentInletStream != null) {
      inlets.add(agentInletStream);
    }
    return Collections.unmodifiableList(inlets);
  }

  /**
   * Runs the biomass gasifier simulation.
   *
   * <p>
   * The calculation has four steps. First, the biomass, its moisture and the gasification agent are converted to
   * element flows in mol/hr. Then the unconverted carbon and the ash are set aside as char. The remaining elements are
   * brought to gas-phase equilibrium at the gasification temperature. If no temperature is set, it is found from an
   * energy balance without heat loss. Finally, the performance figures are calculated.
   * </p>
   *
   * @param id UUID for this run
   * @throws IllegalStateException if the biomass is missing or invalid, or if the equilibrium does not converge
   */
  @Override
  public void run(UUID id) {
    clearResults();
    validateInputs();
    if (!biomass.isCalculated()) {
      biomass.calculate();
    }

    ElementFlows feed = calculateElementFlows();
    double charCarbon = feed.biomassCarbon * (1.0 - carbonConversionEfficiency);
    SyngasEquilibrium equilibrium = new SyngasEquilibrium(feed.biomassCarbon - charCarbon, feed.hydrogen, feed.oxygen,
        feed.nitrogenGas, feed.sulfur);

    String syngasName = getName() + " syngas";
    Stream syngas = Double.isNaN(gasificationTemperature)
        ? solveAdiabatic(equilibrium, syngasName, calculateFeedEnthalpy(feed), charCarbon, id)
        : equilibrium.solve(syngasName, gasificationTemperature, gasificationPressure, id);
    Stream charAsh = createCharAshStream(charCarbon, id);

    syngasOutStream = syngas;
    charAshOutStream = charAsh;
    charYieldFraction = charCarbon * MW_C / GRAMS_PER_KG / biomassFeedRateKgPerHr + biomass.getAsh() / 100.0;
    calculatePerformanceMetrics();
    addAgentWarnings();
    hasRun = true;
    setCalculationIdentifier(id);
  }

  /** Clears the results, so that a failed run cannot leave the figures of an earlier run behind. */
  private void clearResults() {
    hasRun = false;
    syngasOutStream = null;
    charAshOutStream = null;
    coldGasEfficiency = Double.NaN;
    syngasYieldNm3PerKg = Double.NaN;
    syngasLHVMjPerNm3 = Double.NaN;
    charYieldFraction = Double.NaN;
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
    if (!(biomass.getCarbonWt() > 0.0)) {
      throw new IllegalStateException("The ultimate analysis of the biomass must contain carbon");
    }
    if (!(biomass.getMoisture() >= 0.0 && biomass.getMoisture() < 100.0)) {
      throw new IllegalStateException("Biomass moisture must be at least 0 and below 100 wt%");
    }
    if (!(biomass.getAsh() >= 0.0 && biomass.getAsh() < 100.0)) {
      throw new IllegalStateException("Biomass ash must be at least 0 and below 100 wt%");
    }
    if (!Double.isFinite(gasificationPressure) || gasificationPressure <= 0.0) {
      throw new IllegalStateException("Gasification pressure must be positive");
    }
    if (!Double.isNaN(gasificationTemperature)
        && (Double.isInfinite(gasificationTemperature) || gasificationTemperature <= 0.0)) {
      throw new IllegalStateException("Gasification temperature must be positive");
    }
  }

  /** Molar flows into the gasifier. All flows are in mol/hr. */
  private static final class ElementFlows {
    /** Carbon atoms in the biomass. */
    private double biomassCarbon;
    /** Hydrogen atoms in biomass, moisture and steam. */
    private double hydrogen;
    /** Oxygen atoms in biomass, moisture, steam and agent. */
    private double oxygen;
    /** Nitrogen gas from biomass and air. */
    private double nitrogenGas;
    /** Sulfur atoms in the biomass. */
    private double sulfur;
    /** Moisture in the biomass. */
    private double moisture;
    /** Steam from the agent. */
    private double steam;
  }

  /**
   * Converts the biomass, its moisture and the gasification agent to element flows.
   *
   * <p>
   * The equivalence ratio is applied to the oxygen needed to burn the dry biomass completely to CO2, H2O and SO2: C +
   * H/4 + S - O/2 in mol O2.
   * </p>
   *
   * @return element flows in mol/hr
   */
  private ElementFlows calculateElementFlows() {
    double dryAshFreeGrams = biomassFeedRateKgPerHr * dryAshFreeFraction() * GRAMS_PER_KG;
    double biomassHydrogen = dryAshFreeGrams * biomass.getHydrogenWt() / 100.0 / MW_H;
    double biomassOxygen = dryAshFreeGrams * biomass.getOxygenWt() / 100.0 / MW_O;

    ElementFlows flows = new ElementFlows();
    flows.biomassCarbon = dryAshFreeGrams * biomass.getCarbonWt() / 100.0 / MW_C;
    flows.sulfur = dryAshFreeGrams * biomass.getSulfurWt() / 100.0 / MW_S;
    double moistureFraction = biomass.getMoisture() / 100.0;
    double moistureKgPerHr = biomassFeedRateKgPerHr * moistureFraction / (1.0 - moistureFraction);
    flows.moisture = moistureKgPerHr * GRAMS_PER_KG / MW_WATER;

    double stoichiometricO2 = Math.max(0.0,
        flows.biomassCarbon + biomassHydrogen / 4.0 + flows.sulfur - biomassOxygen / 2.0);
    double agentO2 = agentType == AgentType.STEAM ? 0.0 : equivalenceRatio * stoichiometricO2;
    boolean usesAir = agentType == AgentType.AIR || agentType == AgentType.AIR_STEAM;
    if (agentType == AgentType.STEAM || agentType == AgentType.AIR_STEAM) {
      flows.steam = steamToBiomassRatio * biomassFeedRateKgPerHr * GRAMS_PER_KG / MW_WATER;
    }

    double water = flows.moisture + flows.steam;
    flows.hydrogen = biomassHydrogen + 2.0 * water;
    flows.oxygen = biomassOxygen + water + 2.0 * agentO2;
    flows.nitrogenGas = dryAshFreeGrams * biomass.getNitrogenWt() / 100.0 / MW_N / 2.0
        + (usesAir ? agentO2 * AIR_N2_PER_O2 : 0.0);
    return flows;
  }

  /**
   * Returns the dry-ash-free part of the dry biomass.
   *
   * @return mass fraction
   */
  private double dryAshFreeFraction() {
    return 1.0 - biomass.getAsh() / 100.0;
  }

  /**
   * Calculates the enthalpy of everything that enters the gasifier at 25 C, with the elements at 25 C as reference.
   *
   * <p>
   * The heat of formation of the biomass follows from its higher heating value: it equals the heat of formation of the
   * combustion products (CO2, liquid water and SO2) plus the heating value. Air and oxygen are elements and count as
   * zero. Moisture enters as liquid and agent steam as vapour. Preheating of the agent is not included.
   * </p>
   *
   * @param feed element flows
   * @return enthalpy flow in J/hr
   */
  private double calculateFeedEnthalpy(ElementFlows feed) {
    double biomassHydrogen = feed.hydrogen - 2.0 * (feed.moisture + feed.steam);
    double heatingValue = biomass.getHHV() * 1.0e6 * biomassFeedRateKgPerHr * dryAshFreeFraction();
    double combustionProducts = feed.biomassCarbon * CO2_FORMATION_ENTHALPY
        + biomassHydrogen / 2.0 * LIQUID_WATER_FORMATION_ENTHALPY + feed.sulfur * SO2_FORMATION_ENTHALPY;
    return combustionProducts + heatingValue + feed.moisture * LIQUID_WATER_FORMATION_ENTHALPY
        + feed.steam * WATER_VAPOUR_FORMATION_ENTHALPY;
  }

  /**
   * Finds the temperature where the products carry the same enthalpy as the feed.
   *
   * <p>
   * The enthalpy of an equilibrium gas always increases with temperature, so there is one solution. It is bracketed and
   * then found with the Illinois variant of the false-position method. This keeps the bracket and normally needs fewer
   * than ten equilibrium calculations.
   * </p>
   *
   * @param equilibrium gas-phase equilibrium of the feed
   * @param syngasName name of the syngas stream
   * @param feedEnthalpy enthalpy flow of the feed in J/hr
   * @param charCarbon unconverted carbon in mol/hr
   * @param id calculation identifier
   * @return syngas stream at the adiabatic temperature
   * @throws IllegalStateException if the balance has no solution in the valid temperature range
   */
  private Stream solveAdiabatic(SyngasEquilibrium equilibrium, String syngasName, double feedEnthalpy,
      double charCarbon, UUID id) {
    double lower = MINIMUM_ADIABATIC_TEMPERATURE;
    double upper = MAXIMUM_ADIABATIC_TEMPERATURE;
    double lowerError = productEnthalpy(equilibrium.solve(syngasName, lower, gasificationPressure, id), charCarbon)
        - feedEnthalpy;
    double upperError = productEnthalpy(equilibrium.solve(syngasName, upper, gasificationPressure, id), charCarbon)
        - feedEnthalpy;
    if (lowerError > 0.0 || upperError < 0.0) {
      String limit = lowerError > 0.0 ? "below " + lower : "above " + upper;
      throw new IllegalStateException("The adiabatic gasification temperature is " + limit
          + " K. Change the equivalence ratio or the steam rate, or set a gasification temperature");
    }

    double enthalpyTolerance = (upperError - lowerError) / (upper - lower) * ADIABATIC_TOLERANCE_K;
    int previousSide = 0;
    for (int iteration = 0; iteration < 50; iteration++) {
      double temperature = (lower * upperError - upper * lowerError) / (upperError - lowerError);
      Stream syngas = equilibrium.solve(syngasName, temperature, gasificationPressure, id);
      double error = productEnthalpy(syngas, charCarbon) - feedEnthalpy;
      if (Math.abs(error) <= enthalpyTolerance) {
        return syngas;
      }
      int side = error < 0.0 ? -1 : 1;
      // Halving the error of an end point that stays twice in a row stops it from slowing down the search.
      if (side < 0) {
        lower = temperature;
        lowerError = error;
        upperError = previousSide == side ? upperError / 2.0 : upperError;
      } else {
        upper = temperature;
        upperError = error;
        lowerError = previousSide == side ? lowerError / 2.0 : lowerError;
      }
      previousSide = side;
    }
    throw new IllegalStateException("The adiabatic energy balance of the gasifier did not converge");
  }

  /**
   * Calculates the enthalpy of the products, with the elements at 25 C as reference.
   *
   * @param syngas syngas at the gasification temperature
   * @param charCarbon unconverted carbon in mol/hr
   * @return enthalpy flow of syngas, char and ash in J/hr
   */
  private double productEnthalpy(Stream syngas, double charCarbon) {
    double heating = syngas.getTemperature("K") - 298.15;
    double ashGrams = biomassFeedRateKgPerHr * biomass.getAsh() / 100.0 * GRAMS_PER_KG;
    return SyngasEquilibrium.formationEnthalpyPerHour(syngas)
        + (charCarbon * CHAR_HEAT_CAPACITY + ashGrams * ASH_HEAT_CAPACITY) * heating;
  }

  /**
   * Creates the char and ash stream. The carbon is represented by the same molar flow of methane, because the fluid has
   * no solid carbon component. Use {@link #getCharYieldFraction()} for the mass of char and ash.
   *
   * @param charCarbon unconverted carbon in mol/hr
   * @param id calculation identifier
   * @return char and ash stream
   */
  private Stream createCharAshStream(double charCarbon, UUID id) {
    SystemInterface charSystem = new SystemSrkEos(273.15 + 25.0, gasificationPressure);
    charSystem.addComponent("methane", Math.max(1e-10, charCarbon), "mole/hr");
    charSystem.setMixingRule("classic");
    charSystem.init(0);
    Stream charAsh = new Stream(getName() + " char/ash", charSystem);
    charAsh.run(id);
    return charAsh;
  }

  /**
   * Calculates syngas quality and efficiency metrics after simulation. Volumes include the water vapour in the syngas.
   */
  private void calculatePerformanceMetrics() {
    SystemInterface syngas = syngasOutStream.getThermoSystem();

    // Nm3/hr at 0 C and 1 atm: 1 mole = 22.414 L
    double syngasNm3PerHr = syngas.getFlowRate("mole/hr") * 22.414 / 1000.0;
    syngasYieldNm3PerKg = syngasNm3PerHr / biomassFeedRateKgPerHr;

    // LHV contributions in MJ/Nm3: CO=12.63, H2=10.78, CH4=35.88
    syngasLHVMjPerNm3 = getMoleFraction(syngas, "CO") * 12.63 + getMoleFraction(syngas, "hydrogen") * 10.78
        + getMoleFraction(syngas, "methane") * 35.88;

    // The heating value of the biomass is per kg dry-ash-free material.
    double feedEnergyMjPerHr = biomass.getLHV() * biomassFeedRateKgPerHr * dryAshFreeFraction();
    coldGasEfficiency = syngasLHVMjPerNm3 * syngasNm3PerHr / feedEnergyMjPerHr;
    if (!(coldGasEfficiency >= MINIMUM_PLAUSIBLE_EFFICIENCY && coldGasEfficiency <= 1.0)) {
      warnings.add("Cold gas efficiency " + String.format(Locale.ROOT, "%.3f", coldGasEfficiency)
          + " is outside 0.1 to 1. Below 0.1 most of the biomass is burned. Above 1 the set temperature needs external "
          + "heat that is not part of the efficiency.");
    }
  }

  /** Reports agent settings that have no effect on the result. */
  private void addAgentWarnings() {
    if (agentInletStream != null) {
      warnings.add("The agent inlet stream is not used. The agent is calculated from the agent type, the equivalence "
          + "ratio and the steam-to-biomass ratio.");
    }
    boolean usesSteam = agentType == AgentType.STEAM || agentType == AgentType.AIR_STEAM;
    if (usesSteam && steamToBiomassRatio <= 0.0) {
      warnings.add(
          "Agent type " + agentType + " was selected with a steam-to-biomass ratio of zero, so no steam is added.");
    } else if (!usesSteam && steamToBiomassRatio > 0.0) {
      warnings.add("The steam-to-biomass ratio is not used with agent type " + agentType + ".");
    }
  }

  /**
   * Returns the warnings of the last run, for example an efficiency outside the plausible range or a setting that was
   * not used.
   *
   * @return copy of the warnings, empty if there are none
   */
  public List<String> getWarnings() {
    return warnings == null ? new ArrayList<String>() : new ArrayList<String>(warnings);
  }

  /**
   * Returns the mole fraction of a component in a system, or 0 if not present.
   *
   * @param system the thermo system
   * @param componentName component name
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
   * Returns a map of key results from the gasifier simulation.
   *
   * @return map of result name to value
   */
  public Map<String, Object> getResults() {
    Map<String, Object> results = new LinkedHashMap<String, Object>();
    results.put("gasifierType", gasifierType.name());
    results.put("agentType", agentType.name());
    results.put("equivalenceRatio", equivalenceRatio);
    results.put("carbonConversionEfficiency", carbonConversionEfficiency);
    results.put("coldGasEfficiency", coldGasEfficiency);
    results.put("syngasYieldNm3PerKg", syngasYieldNm3PerKg);
    results.put("syngasLHVMjPerNm3", syngasLHVMjPerNm3);
    results.put("charYieldFraction", charYieldFraction);
    results.put("warnings", getWarnings());

    if (syngasOutStream != null) {
      results.put("syngasTemperature_K", syngasOutStream.getTemperature("K"));
      SystemInterface syngas = syngasOutStream.getThermoSystem();
      if (syngas != null) {
        Map<String, Double> composition = new LinkedHashMap<String, Double>();
        for (int i = 0; i < syngas.getPhase(0).getNumberOfComponents(); i++) {
          String name = syngas.getPhase(0).getComponent(i).getComponentName();
          double z = syngas.getPhase(0).getComponent(i).getz();
          if (z > 1e-10) {
            composition.put(name, z);
          }
        }
        results.put("syngasComposition_molFrac", composition);
      }
    }
    return results;
  }

  /**
   * Returns a JSON string with the gasifier results.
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
      return "BiomassGasifier '" + getName() + "' (not yet run)";
    }
    StringBuilder sb = new StringBuilder();
    sb.append("BiomassGasifier '").append(getName()).append("'\n");
    sb.append(String.format("  Type: %s, Agent: %s%n", gasifierType, agentType));
    sb.append(String.format("  ER = %.3f, CCE = %.3f%n", equivalenceRatio, carbonConversionEfficiency));
    sb.append(String.format("  Cold gas efficiency = %.3f%n", coldGasEfficiency));
    sb.append(String.format("  Syngas yield = %.2f Nm3/kg%n", syngasYieldNm3PerKg));
    sb.append(String.format("  Syngas LHV = %.2f MJ/Nm3%n", syngasLHVMjPerNm3));
    sb.append(String.format("  Char yield = %.3f%n", charYieldFraction));
    return sb.toString();
  }
}
