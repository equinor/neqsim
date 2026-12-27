package neqsim.pvtsimulation.flowassurance;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionConcentrationBasis;
import neqsim.process.corrosion.NorsokM506CorrosionRate;
import neqsim.process.corrosion.NorsokM506Rev2Assessment;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Coupled CO2 corrosion analyzer using electrolyte CPA EOS for rigorous pH prediction and de Waard-Milliams model for
 * corrosion rate estimation.
 *
 * <p>
 * This class bridges NeqSim's thermodynamic engine with corrosion engineering by:
 * </p>
 * <ol>
 * <li>Running an electrolyte CPA flash to determine CO2 dissolution in the aqueous phase and the resulting pH from
 * carbonic acid speciation (CO2, HCO3-, CO3-2, H3O+) with molality-scale equilibrium constants.</li>
 * <li>Extracting the CO2 partial pressure from the gas/dense phase.</li>
 * <li>Feeding the rigorous pH and pCO2 into the de Waard-Milliams (1991) corrosion model.</li>
 * <li>Computing scale prediction (FeCO3, CaCO3) via the ScalePredictionCalculator.</li>
 * </ol>
 *
 * <p>
 * The electrolyte CPA EOS accounts for ion-specific interactions (Na+, Cl-, HCO3-, etc.) and yields thermodynamically
 * consistent pH values, which are more accurate than empirical pH correlations — particularly for CO2-rich CCS streams
 * where pH can be as low as 3.0.
 * </p>
 *
 * <p>
 * The pH is -log10 of the H3O+ activity on the molality standard state (see
 * {@link SystemElectrolyteCPAstatoil#setUseMolalCarbonateChemistry(boolean)}). The chemistry covers water, CO2 and
 * salt. Dissociation of H2S is not included; {@link #getWarnings()} says so when H2S is present.
 * </p>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * {@code
 * CO2CorrosionAnalyzer analyzer = new CO2CorrosionAnalyzer();
 * analyzer.setTemperatureCelsius(60.0);
 * analyzer.setPressureBara(100.0);
 * analyzer.setCO2MoleFractionInGas(0.95);
 * analyzer.setWaterMoleFractionInGas(0.05);
 * analyzer.run();
 *
 * double pH = analyzer.getAqueousPH();
 * double corrosionRate = analyzer.getCorrosionRate();
 * String severity = analyzer.getCorrosionSeverity();
 * String json = analyzer.toJson();
 * }
 * </pre>
 *
 * <p>
 * For brines, add ions:
 * </p>
 *
 * <pre>
 * {@code
 * analyzer.setSodiumMoleFraction(0.001);
 * analyzer.setChlorideMoleFraction(0.001);
 * analyzer.run();
 * }
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 * @see DeWaardMilliamsCorrosion
 * @see ScalePredictionCalculator
 * @see SystemElectrolyteCPAstatoil
 */
public class CO2CorrosionAnalyzer implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(CO2CorrosionAnalyzer.class);

  /**
   * Largest accepted charge error in the aqueous phase, relative to the H3O+ and HCO3- content. An error of 5 % moves
   * the pH by about 0.02.
   */
  private static final double MAX_RELATIVE_CHARGE_ERROR = 0.05;

  /** Largest accepted relative difference in CO2 or water fugacity between the aqueous phase and another phase. */
  private static final double MAX_RELATIVE_FUGACITY_ERROR = 0.05;

  /**
   * Largest share of the dissolved CO2 that may turn into HCO3- before the phase split has to be solved together with
   * the reactions.
   */
  private static final double MAX_CO2_CONVERSION = 0.1;

  /** Moles of water in 1 kg, the size of the sample used to solve the aqueous reactions. */
  private static final double MOLES_PER_KG_WATER = 55.508;

  /** Water activity of a saturated NaCl brine, the driest brine that can exist. */
  private static final double SATURATED_BRINE_WATER_ACTIVITY = 0.75;

  /** The two corrosion models agree when the higher rate is at most this many times the lower rate. */
  private static final double MODEL_AGREEMENT_FACTOR = 2.0;

  /** Rates up to this value (mm/yr) are in the lowest severity class, and a difference there does not matter. */
  private static final double NEGLIGIBLE_RATE = 0.1;

  /** Bounded number of repeated solves used to close the aqueous reactions. */
  private static final int MAX_REACTION_REFINEMENTS = 8;

  // --- Input: conditions ---

  /** Temperature in Celsius. */
  private double temperatureC = 60.0;

  /** Total pressure in bara. */
  private double pressureBara = 100.0;

  // --- Input: gas composition (mole fractions) ---

  /** CO2 mole fraction in the overall feed. */
  private double co2MoleFraction = 0.95;

  /** Water mole fraction in the overall feed. */
  private double waterMoleFraction = 0.05;

  /** Methane mole fraction in the overall feed. */
  private double methaneMoleFraction = 0.0;

  /** H2S mole fraction in the overall feed. */
  private double h2sMoleFraction = 0.0;

  /** N2 mole fraction in the overall feed. */
  private double n2MoleFraction = 0.0;

  // --- Input: ions (mole fractions for brine) ---

  /** Na+ mole fraction. */
  private double naPlusMoleFraction = 0.0;

  /** Cl- mole fraction. */
  private double clMinusMoleFraction = 0.0;

  // --- Input: flow / inhibitor ---

  /** Flow velocity in m/s. */
  private double flowVelocity = 2.0;

  /** Pipe internal diameter in metres. */
  private double pipeDiameter = 0.254;

  /** Chemical inhibitor efficiency (0 to 1). */
  private double inhibitorEfficiency = 0.0;

  /** Glycol weight fraction in aqueous phase (0 to 1). */
  private double glycolFraction = 0.0;

  // --- Results (populated by run()) ---

  /** Whether the analysis has been run. */
  private boolean hasRun = false;

  /** Aqueous phase pH from electrolyte CPA. */
  private double aqueousPH = Double.NaN;

  /** CO2 partial pressure in bar (from flash). */
  private double co2PartialPressure = Double.NaN;

  /** H2S partial pressure in bar (from flash). */
  private double h2sPartialPressure = Double.NaN;

  /** Whether free water is present. */
  private boolean freeWaterPresent = false;

  /** Number of phases from the flash. */
  private int numberOfPhases = 0;

  /** CO2 mole fraction dissolved in aqueous phase. */
  private double co2InAqueous = Double.NaN;

  /** Corrected corrosion rate (mm/yr). */
  private double corrosionRate = Double.NaN;

  /** Baseline (uncorrected) corrosion rate (mm/yr). */
  private double baselineCorrosionRate = Double.NaN;

  /** Corrosion severity. */
  private String corrosionSeverity = "";

  /** NORSOK M-506 Rev. 2 result for bare steel at the same conditions, null before the first run. */
  private NorsokM506Rev2Assessment norsokAssessment;

  /** NORSOK M-506 Rev. 2 rate with the inhibitor and glycol factors of the corrosion model (mm/yr). */
  private double norsokCorrosionRate = Double.NaN;

  /** The DeWaardMilliams model used internally. */
  private DeWaardMilliamsCorrosion corrosionModel;

  /** The ScalePredictionCalculator used internally. */
  private ScalePredictionCalculator scaleCalculator;

  /** The thermodynamic system created for the flash. */
  private transient SystemInterface thermoSystem;

  /** The aqueous phase with the ionic species that gave the pH. */
  private transient PhaseInterface aqueousPhase;

  /** How the pH that was given to the corrosion model was calculated. */
  private String pHMethod = "";

  /** Limitations that apply to the last run. */
  private List<String> warnings = new ArrayList<String>();

  /**
   * Creates a new CO2CorrosionAnalyzer with default parameters.
   */
  public CO2CorrosionAnalyzer() {
    this.corrosionModel = new DeWaardMilliamsCorrosion();
    this.scaleCalculator = new ScalePredictionCalculator();
  }

  /**
   * Creates a new CO2CorrosionAnalyzer with specified T and P.
   *
   * @param temperatureC temperature in Celsius
   * @param pressureBara total pressure in bara
   */
  public CO2CorrosionAnalyzer(double temperatureC, double pressureBara) {
    this();
    this.temperatureC = temperatureC;
    this.pressureBara = pressureBara;
  }

  // --- Setters for conditions ---

  /**
   * Sets the temperature.
   *
   * @param temperatureC temperature in Celsius
   */
  public void setTemperatureCelsius(double temperatureC) {
    this.temperatureC = temperatureC;
    this.hasRun = false;
  }

  /**
   * Sets the total pressure.
   *
   * @param pressureBara total pressure in bara
   */
  public void setPressureBara(double pressureBara) {
    this.pressureBara = pressureBara;
    this.hasRun = false;
  }

  /**
   * Sets the CO2 mole fraction in the overall feed.
   *
   * @param moleFraction CO2 mole fraction (0 to 1)
   */
  public void setCO2MoleFractionInGas(double moleFraction) {
    this.co2MoleFraction = moleFraction;
    this.hasRun = false;
  }

  /**
   * Sets the water mole fraction in the overall feed.
   *
   * @param moleFraction water mole fraction (0 to 1)
   */
  public void setWaterMoleFractionInGas(double moleFraction) {
    this.waterMoleFraction = moleFraction;
    this.hasRun = false;
  }

  /**
   * Sets the methane mole fraction in the overall feed.
   *
   * @param moleFraction methane mole fraction (0 to 1)
   */
  public void setMethaneMoleFractionInGas(double moleFraction) {
    this.methaneMoleFraction = moleFraction;
    this.hasRun = false;
  }

  /**
   * Sets the H2S mole fraction in the overall feed.
   *
   * @param moleFraction H2S mole fraction (0 to 1)
   */
  public void setH2SMoleFractionInGas(double moleFraction) {
    this.h2sMoleFraction = moleFraction;
    this.hasRun = false;
  }

  /**
   * Sets the N2 mole fraction in the overall feed.
   *
   * @param moleFraction N2 mole fraction (0 to 1)
   */
  public void setN2MoleFractionInGas(double moleFraction) {
    this.n2MoleFraction = moleFraction;
    this.hasRun = false;
  }

  /**
   * Sets the Na+ ion mole fraction for brine simulation.
   *
   * @param moleFraction Na+ mole fraction
   */
  public void setSodiumMoleFraction(double moleFraction) {
    this.naPlusMoleFraction = moleFraction;
    this.hasRun = false;
  }

  /**
   * Sets the Cl- ion mole fraction for brine simulation.
   *
   * @param moleFraction Cl- mole fraction
   */
  public void setChlorideMoleFraction(double moleFraction) {
    this.clMinusMoleFraction = moleFraction;
    this.hasRun = false;
  }

  /**
   * Sets the flow velocity.
   *
   * @param velocityMs flow velocity in m/s
   */
  public void setFlowVelocity(double velocityMs) {
    this.flowVelocity = velocityMs;
  }

  /**
   * Sets the pipe internal diameter.
   *
   * @param diameterM internal diameter in metres
   */
  public void setPipeDiameter(double diameterM) {
    this.pipeDiameter = diameterM;
  }

  /**
   * Sets the chemical inhibitor efficiency.
   *
   * @param efficiency inhibitor efficiency (0.0 = none, 1.0 = perfect)
   */
  public void setInhibitorEfficiency(double efficiency) {
    this.inhibitorEfficiency = Math.max(0.0, Math.min(1.0, efficiency));
  }

  /**
   * Sets the glycol weight fraction in the aqueous phase.
   *
   * @param fraction glycol weight fraction (0 to 1)
   */
  public void setGlycolFraction(double fraction) {
    this.glycolFraction = Math.max(0.0, Math.min(1.0, fraction));
  }

  /**
   * Runs the coupled analysis: electrolyte CPA phase equilibrium and speciation followed by corrosion rate calculation.
   *
   * <p>
   * This method:
   * </p>
   * <ol>
   * <li>Solves the phase split and the aqueous carbonate chemistry with {@link SystemElectrolyteCPAstatoil}.</li>
   * <li>Reads the pH from the H3O+ activity on the molality scale. A state that is not electrically neutral, or whose
   * phases are not in equilibrium, is rejected and solved by a second route.</li>
   * <li>Extracts CO2 and H2S partial pressures from the gas/dense phase.</li>
   * <li>Configures the {@link DeWaardMilliamsCorrosion} model with this pH and pCO2.</li>
   * <li>Calculates the corrected corrosion rate.</li>
   * </ol>
   *
   * <p>
   * If neither route gives a consistent aqueous phase, {@link #getAqueousPH()} is NaN, the corrosion model uses a
   * CO2-water pH correlation, and {@link #getWarnings()} reports it.
   * </p>
   */
  public void run() {
    warnings = new ArrayList<String>();
    solveAqueousEquilibrium();

    // Extract CO2 partial pressure from non-aqueous phase
    co2PartialPressure = extractCO2PartialPressure();
    h2sPartialPressure = extractH2SPartialPressure();

    // Configure the de Waard-Milliams model
    corrosionModel.setTemperatureCelsius(temperatureC);
    corrosionModel.setCO2PartialPressure(co2PartialPressure);
    corrosionModel.setTotalPressure(pressureBara);
    corrosionModel.setFlowVelocity(flowVelocity);
    corrosionModel.setPipeDiameter(pipeDiameter);
    corrosionModel.setInhibitorEfficiency(inhibitorEfficiency);
    corrosionModel.setGlycolFraction(glycolFraction);

    if (h2sPartialPressure > 0) {
      corrosionModel.setH2SPartialPressure(h2sPartialPressure);
    }

    // Use the electrolyte CPA pH when there is one (key coupling point), otherwise the CO2-water correlation
    double waterPH = Double.isNaN(aqueousPH) ? estimateEmpricalPH() : aqueousPH;
    corrosionModel.setPH(waterPH);

    baselineCorrosionRate = corrosionModel.calculateBaselineRate();
    corrosionRate = corrosionModel.calculateCorrosionRate();
    corrosionSeverity = corrosionModel.getCorrosionSeverity();
    compareWithNorsokM506(waterPH);

    // Configure scale prediction
    scaleCalculator.setTemperatureCelsius(temperatureC);
    scaleCalculator.setPressureBara(pressureBara);
    scaleCalculator.setCO2PartialPressure(co2PartialPressure);
    if (freeWaterPresent && !Double.isNaN(aqueousPH)) {
      scaleCalculator.setPH(aqueousPH);
    }

    hasRun = true;
  }

  /**
   * Calculates the NORSOK M-506 Rev. 2 rate for the same water and warns when the two models disagree.
   *
   * <p>
   * The two correlations were fitted to different tests, so a large difference shows that the rate is uncertain. The
   * inhibitor and glycol factors of the corrosion model are used for both rates. The comparison then shows only the
   * difference between the correlations. The wall shear stress is that of water that fills the pipe at the flow
   * velocity. The NORSOK rate changes with the shear stress to a power of about 0.15, so this estimate matters little.
   * </p>
   *
   * @param waterPH pH that the corrosion model used
   */
  private void compareWithNorsokM506(double waterPH) {
    NorsokM506CorrosionRate norsok = new NorsokM506CorrosionRate();
    norsok.setTemperatureCelsius(temperatureC);
    norsok.setTotalPressureBara(pressureBara);
    norsok.setCO2MoleFraction(Math.min(1.0, co2PartialPressure / pressureBara));
    norsok.setActualPH(waterPH);
    norsok.setFlowVelocityMs(flowVelocity);
    norsok.setPipeDiameterM(pipeDiameter);
    norsokAssessment = norsok.assessRev2();
    norsokCorrosionRate = norsokAssessment.getUnmitigatedRateMmPerYear() * corrosionModel.getGlycolCorrectionFactor()
        * (1.0 - inhibitorEfficiency);

    double lowest = Math.min(corrosionRate, norsokCorrosionRate);
    double highest = Math.max(corrosionRate, norsokCorrosionRate);
    if (highest > NEGLIGIBLE_RATE && highest > MODEL_AGREEMENT_FACTOR * lowest) {
      warnings.add(String.format(Locale.ROOT,
          "The CO2 corrosion rate is uncertain: de Waard-Milliams gives %.3g mm/yr and %s gives %.3g mm/yr. Use the "
              + "higher rate for screening, and check the case with a qualified corrosion model.",
          corrosionRate, norsokAssessment.getRateModel(), norsokCorrosionRate));
    }
  }

  /**
   * Solves the phase split and the aqueous speciation, and stores the pH and the dissolved CO2.
   *
   * <p>
   * There are two routes. The two-step route flashes the molecular fluid and then solves the reactions in the aqueous
   * phase alone. Only about 1 % or less of the dissolved CO2 ionizes in salt-free water, so the reactions do not move
   * the phase split. The coupled route solves reactions and phase split together, and is made for brines with a
   * dissolved salt. Each feed starts with the route that suits it. The other one is used when the first result fails
   * {@link #isConsistent}; the coupled flash can for example stop at a charged liquid in dense CO2 with little water.
   * </p>
   */
  private void solveAqueousEquilibrium() {
    aqueousPhase = null;
    aqueousPH = Double.NaN;
    co2InAqueous = 0.0;
    boolean saltPresent = naPlusMoleFraction > 0 || clMinusMoleFraction > 0;

    // A salt-free flash is fast and reliable, and shows first whether there is liquid water at all. The coupled flash
    // can
    // need minutes to find that there is none.
    SystemInterface molecularFluid = flashFeed(false, false, pressureBara);
    useFluid(molecularFluid);
    if (!freeWaterPresent) {
      pHMethod = "Empirical (no water)";
      if (saltPresent && isBrinePossible()) {
        warnings
            .add("The feed is dry without its salt, but so close to the water dew point that some concentrated brine"
                + " can exist. The corrosion rate uses a CO2-water pH correlation.");
      }
      return;
    }
    if (co2MoleFraction <= 0) {
      aqueousPhase = molecularFluid.getPhase(PhaseType.AQUEOUS);
      pHMethod = "Electrolyte CPA (no CO2 chemistry)";
      aqueousPH = aqueousPhase.getpH();
      return;
    }

    if (saltPresent) {
      solveCoupled();
      if (aqueousPhase == null) {
        solveInTwoSteps(flashFeed(false, true, pressureBara));
      }
    } else {
      solveInTwoSteps(molecularFluid);
      if (aqueousPhase == null) {
        solveCoupled();
      }
    }
    if (aqueousPhase == null) {
      pHMethod = "Empirical (electrolyte CPA not converged)";
      warnings.add("The electrolyte CPA calculation did not give a neutral aqueous phase in equilibrium with the other"
          + " phases. The corrosion rate uses a CO2-water pH correlation without salt effects.");
      return;
    }

    aqueousPH = aqueousPhase.getpH();
    co2InAqueous = aqueousPhase.getComponent("CO2").getx();
    pHMethod = "Electrolyte CPA (molality-scale carbonate chemistry)";
    if (h2sMoleFraction > 0) {
      warnings.add("The pH does not include the acidity of dissolved H2S. The real pH is lower, most of all when the"
          + " H2S content is high compared with CO2.");
    }
  }

  /**
   * Uses a flashed fluid for the phase results.
   *
   * @param fluid the flashed fluid
   */
  private void useFluid(SystemInterface fluid) {
    thermoSystem = fluid;
    numberOfPhases = fluid.getNumberOfPhases();
    freeWaterPresent = fluid.hasPhaseType(PhaseType.AQUEOUS);
  }

  /**
   * Checks whether a feed that is dry without its salt can hold a brine.
   *
   * <p>
   * Salt lowers the water activity to 0.75 at most, the value for saturated NaCl brine. No brine can exist if the
   * salt-free feed is dry also at P / 0.75, where the partial pressure of water is higher by the same factor.
   * </p>
   *
   * @return true if a concentrated brine can exist
   */
  private boolean isBrinePossible() {
    return flashFeed(false, false, pressureBara / SATURATED_BRINE_WATER_ACTIVITY).hasPhaseType(PhaseType.AQUEOUS);
  }

  /** Solves the reactions together with the phase split, and stores the aqueous phase if the state is consistent. */
  private void solveCoupled() {
    SystemInterface fluid;
    try {
      fluid = flashFeed(true, true, pressureBara);
    } catch (IllegalStateException ex) {
      // The reactive flash reports a lost aqueous phase or an unbalanced inventory this way
      logger.warn("Coupled reactive flash failed at {} C and {} bara", temperatureC, pressureBara, ex);
      return;
    }
    if (fluid.hasPhaseType(PhaseType.AQUEOUS)) {
      acceptIfConsistent(fluid, fluid.getPhase(PhaseType.AQUEOUS), 1.0);
    }
  }

  /**
   * Stores a solved state if it is consistent.
   *
   * @param fluid the flashed fluid
   * @param speciated the aqueous phase with ionic species
   * @param scale amount of the speciated phase relative to the aqueous phase of the feed
   */
  private void acceptIfConsistent(SystemInterface fluid, PhaseInterface speciated, double scale) {
    if (isConsistent(fluid, speciated, scale)) {
      useFluid(fluid);
      aqueousPhase = speciated;
    }
  }

  /**
   * Flashes the feed at the specified temperature.
   *
   * @param withReactions true to solve the carbonate reactions together with the phase split
   * @param withSalt true to include the Na+ and Cl- of the feed
   * @param flashPressure pressure in bara
   * @return the flashed fluid with initialized properties
   */
  private SystemInterface flashFeed(boolean withReactions, boolean withSalt, double flashPressure) {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(temperatureC + 273.15, flashPressure);
    // The default reaction data use molality-scale constants with mole fractions, which gives a pH about 0.9 too high.
    fluid.setUseMolalCarbonateChemistry(true);
    // Component order matters for proper initialization
    addIfPresent(fluid, "CO2", co2MoleFraction);
    addIfPresent(fluid, "water", waterMoleFraction);
    addIfPresent(fluid, "methane", methaneMoleFraction);
    addIfPresent(fluid, "H2S", h2sMoleFraction);
    addIfPresent(fluid, "nitrogen", n2MoleFraction);
    if (withSalt) {
      addIfPresent(fluid, "Na+", naPlusMoleFraction);
      addIfPresent(fluid, "Cl-", clMinusMoleFraction);
    }
    if (withReactions) {
      // Adds the ionic species (H3O+, OH-, HCO3-, CO3--) from the database reactions
      fluid.chemicalReactionInit();
    }
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.init(0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * Adds a component when its amount is positive.
   *
   * @param fluid the fluid to add to
   * @param name component name
   * @param moles amount in moles
   */
  private static void addIfPresent(SystemInterface fluid, String name, double moles) {
    if (moles > 0) {
      fluid.addComponent(name, moles);
    }
  }

  /**
   * Solves the carbonate reactions in the aqueous phase of a fluid that was flashed without reactions, and stores the
   * result if it is consistent. Nothing is stored if so much CO2 ionizes that the phase split has to be solved together
   * with the reactions.
   *
   * @param fluid fluid flashed without reactions
   */
  private void solveInTwoSteps(SystemInterface fluid) {
    if (!fluid.hasPhaseType(PhaseType.AQUEOUS)) {
      return;
    }
    PhaseInterface molecular = fluid.getPhase(PhaseType.AQUEOUS);
    SystemElectrolyteCPAstatoil water = new SystemElectrolyteCPAstatoil(fluid.getTemperature(), fluid.getPressure());
    water.setUseMolalCarbonateChemistry(true);
    // The reaction solver has absolute tolerances in moles, so a sample of fixed size gives the same accuracy for
    // traces of water as for a large aqueous phase.
    double scale = MOLES_PER_KG_WATER / molecular.getComponent("water").getNumberOfMolesInPhase();
    for (int i = 0; i < molecular.getNumberOfComponents(); i++) {
      ComponentInterface component = molecular.getComponent(i);
      water.addComponent(component.getComponentName(), component.getNumberOfMolesInPhase() * scale);
    }
    water.chemicalReactionInit();
    water.createDatabase(true);
    water.setMixingRule(10);
    // The sample is already the aqueous phase: keep it as one liquid while the reactions are solved.
    water.setMultiPhaseCheck(false);
    water.setNumberOfPhases(1);
    water.setForceSinglePhase(PhaseType.AQUEOUS);
    water.init(1);
    new ThermodynamicOperations(water).TPflash();
    boolean converged = false;
    for (int i = 0; i < MAX_REACTION_REFINEMENTS && !converged; i++) {
      converged = water.getChemicalReactionOperations().solveChemEq(1);
    }
    water.init(1);

    PhaseInterface speciated = water.getPhase(0);
    double bicarbonate = speciated.getComponent("HCO3-").getNumberOfMolesInPhase();
    double dissolvedCO2 = speciated.getComponent("CO2").getNumberOfMolesInPhase();
    boolean splitUnaffected = bicarbonate <= MAX_CO2_CONVERSION * (bicarbonate + dissolvedCO2);
    if (converged && splitUnaffected) {
      acceptIfConsistent(fluid, speciated, scale);
    }
  }

  /**
   * Checks a solved state against two conditions that every true equilibrium meets: the aqueous phase carries the same
   * net charge as the feed, and CO2 and water have the same fugacity in all phases. A finite pH alone proves neither.
   *
   * @param fluid the flashed fluid
   * @param speciated the aqueous phase with ionic species
   * @param scale amount of the speciated phase relative to the aqueous phase of the feed
   * @return true if the pH is finite and both conditions are met
   */
  private boolean isConsistent(SystemInterface fluid, PhaseInterface speciated, double scale) {
    if (!Double.isFinite(speciated.getpH())) {
      return false;
    }
    double charge = (clMinusMoleFraction - naPlusMoleFraction) * scale;
    for (int i = 0; i < speciated.getNumberOfComponents(); i++) {
      ComponentInterface component = speciated.getComponent(i);
      charge += component.getNumberOfMolesInPhase() * component.getIonicCharge();
    }
    double reactiveIons = speciated.getComponent("H3O+").getNumberOfMolesInPhase()
        + speciated.getComponent("HCO3-").getNumberOfMolesInPhase();
    return Math.abs(charge) <= MAX_RELATIVE_CHARGE_ERROR * reactiveIons && hasEqualFugacities(fluid, "CO2")
        && hasEqualFugacities(fluid, "water");
  }

  /**
   * Checks that a component has the same fugacity in the aqueous phase and in all other phases.
   *
   * @param fluid the flashed fluid, with an aqueous phase
   * @param name component name
   * @return true if the fugacities agree within the tolerance
   */
  private static boolean hasEqualFugacities(SystemInterface fluid, String name) {
    ComponentInterface aqueous = fluid.getPhase(PhaseType.AQUEOUS).getComponent(name);
    double reference = aqueous.getx() * aqueous.getFugacityCoefficient();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      // All phases have the same pressure, so x * phi can be compared directly.
      ComponentInterface component = fluid.getPhase(i).getComponent(name);
      double fugacity = component.getx() * component.getFugacityCoefficient();
      if (!(Math.abs(fugacity - reference) <= MAX_RELATIVE_FUGACITY_ERROR * reference)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Extracts the CO2 partial pressure from the gas or dense CO2 phase.
   *
   * @return CO2 partial pressure in bar
   */
  private double extractCO2PartialPressure() {
    if (co2MoleFraction <= 0) {
      return 0.0;
    }
    // Try gas phase first
    if (thermoSystem.hasPhaseType(PhaseType.GAS)) {
      double co2InGas = thermoSystem.getPhase(PhaseType.GAS).getComponent("CO2").getx();
      return co2InGas * pressureBara;
    }
    // If no gas phase, use the non-aqueous liquid phase (dense CO2)
    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      String phaseType = thermoSystem.getPhase(i).getPhaseTypeName();
      if (!phaseType.equals("aqueous")) {
        double co2Frac = thermoSystem.getPhase(i).getComponent("CO2").getx();
        // For dense CO2, the fugacity-based partial pressure is more appropriate
        // but for the empirical de Waard model, we use pCO2 = xCO2 * P
        return co2Frac * pressureBara;
      }
    }
    return co2MoleFraction * pressureBara;
  }

  /**
   * Extracts the H2S partial pressure from the gas phase.
   *
   * @return H2S partial pressure in bar, or 0 if no H2S
   */
  private double extractH2SPartialPressure() {
    if (h2sMoleFraction <= 0) {
      return 0.0;
    }
    if (thermoSystem.hasPhaseType(PhaseType.GAS)) {
      if (thermoSystem.getPhase(PhaseType.GAS).hasComponent("H2S")) {
        double h2sInGas = thermoSystem.getPhase(PhaseType.GAS).getComponent("H2S").getx();
        return h2sInGas * pressureBara;
      }
    }
    return h2sMoleFraction * pressureBara;
  }

  /**
   * Estimates the pH of CO2-saturated water when there is no electrolyte result.
   *
   * <p>
   * Uses the correlation of de Waard, Lotz and Milliams (1991): pH = 3.71 + 0.00417 T - 0.5 log10(pCO2), with T in
   * Celsius and pCO2 in bar.
   * </p>
   *
   * @return estimated pH
   */
  private double estimateEmpricalPH() {
    double pCO2 = co2MoleFraction * pressureBara;
    if (pCO2 <= 0) {
      return 7.0;
    }
    return 3.71 + 0.00417 * temperatureC - 0.5 * Math.log10(pCO2);
  }

  /**
   * Runs the analysis over a range of temperatures at constant pressure and composition.
   *
   * @param minTempC minimum temperature in Celsius
   * @param maxTempC maximum temperature in Celsius
   * @param steps number of temperature steps
   * @return list of result maps for each temperature point
   */
  public List<Map<String, Object>> runTemperatureSweep(double minTempC, double maxTempC, int steps) {
    List<Map<String, Object>> results = new ArrayList<Map<String, Object>>();
    double savedTemp = this.temperatureC;
    double dT = (maxTempC - minTempC) / Math.max(steps, 1);

    for (int i = 0; i <= steps; i++) {
      double T = minTempC + i * dT;
      this.temperatureC = T;
      this.hasRun = false;
      run();

      Map<String, Object> point = new LinkedHashMap<String, Object>();
      point.put("temperature_C", T);
      point.put("pH", aqueousPH);
      point.put("co2PartialPressure_bar", co2PartialPressure);
      point.put("corrosionRate_mmyr", corrosionRate);
      point.put("baselineRate_mmyr", baselineCorrosionRate);
      point.put("severity", corrosionSeverity);
      point.put("freeWaterPresent", freeWaterPresent);
      results.add(point);
    }

    this.temperatureC = savedTemp;
    this.hasRun = false;
    return results;
  }

  /**
   * Runs the analysis over a range of pressures at constant temperature and composition.
   *
   * @param minPressBar minimum pressure in bara
   * @param maxPressBar maximum pressure in bara
   * @param steps number of pressure steps
   * @return list of result maps for each pressure point
   */
  public List<Map<String, Object>> runPressureSweep(double minPressBar, double maxPressBar, int steps) {
    List<Map<String, Object>> results = new ArrayList<Map<String, Object>>();
    double savedPres = this.pressureBara;
    double dP = (maxPressBar - minPressBar) / Math.max(steps, 1);

    for (int i = 0; i <= steps; i++) {
      double P = minPressBar + i * dP;
      this.pressureBara = P;
      this.hasRun = false;
      run();

      Map<String, Object> point = new LinkedHashMap<String, Object>();
      point.put("pressure_bara", P);
      point.put("pH", aqueousPH);
      point.put("co2PartialPressure_bar", co2PartialPressure);
      point.put("corrosionRate_mmyr", corrosionRate);
      point.put("baselineRate_mmyr", baselineCorrosionRate);
      point.put("severity", corrosionSeverity);
      point.put("freeWaterPresent", freeWaterPresent);
      results.add(point);
    }

    this.pressureBara = savedPres;
    this.hasRun = false;
    return results;
  }

  // --- Getters ---

  /**
   * Returns the aqueous phase pH from the electrolyte CPA model: -log10 of the H3O+ activity on the molality scale.
   *
   * @return pH value, or NaN if no free water is present, the model did not converge or the analysis is not run
   */
  public double getAqueousPH() {
    return aqueousPH;
  }

  /**
   * Returns the limitations that apply to the last run.
   *
   * @return unmodifiable list of messages, empty if there are none
   */
  public List<String> getWarnings() {
    return Collections.unmodifiableList(warnings);
  }

  /**
   * Returns the aqueous phase with the ionic species behind {@link #getAqueousPH()}.
   *
   * @return the aqueous phase, or null if there is no accepted aqueous phase or the analysis is not run
   */
  public PhaseInterface getAqueousPhase() {
    return aqueousPhase;
  }

  /**
   * Returns the CO2 partial pressure from the flash.
   *
   * @return CO2 partial pressure in bar
   */
  public double getCO2PartialPressure() {
    return co2PartialPressure;
  }

  /**
   * Returns the H2S partial pressure from the flash.
   *
   * @return H2S partial pressure in bar
   */
  public double getH2SPartialPressure() {
    return h2sPartialPressure;
  }

  /**
   * Returns whether free water was detected in the flash.
   *
   * @return true if an aqueous phase is present
   */
  public boolean isFreeWaterPresent() {
    return freeWaterPresent;
  }

  /**
   * Returns the corrected corrosion rate.
   *
   * @return corrosion rate in mm/yr
   */
  public double getCorrosionRate() {
    return corrosionRate;
  }

  /**
   * Returns the baseline (uncorrected) corrosion rate.
   *
   * @return baseline rate in mm/yr
   */
  public double getBaselineCorrosionRate() {
    return baselineCorrosionRate;
  }

  /**
   * Returns the corrosion severity category per NORSOK M-001.
   *
   * @return severity string: Low, Medium, High, or Very High
   */
  public String getCorrosionSeverity() {
    return corrosionSeverity;
  }

  /**
   * Returns the CO2 mole fraction dissolved in the aqueous phase.
   *
   * @return CO2 mole fraction in aqueous phase
   */
  public double getCO2InAqueous() {
    return co2InAqueous;
  }

  /**
   * Returns the number of phases from the flash.
   *
   * @return number of phases
   */
  public int getNumberOfPhases() {
    return numberOfPhases;
  }

  /**
   * Returns the underlying de Waard-Milliams corrosion model.
   *
   * @return the corrosion model
   */
  public DeWaardMilliamsCorrosion getCorrosionModel() {
    return corrosionModel;
  }

  /**
   * Returns the NORSOK M-506 Rev. 2 rate at the same conditions, with the same inhibitor and glycol factors as
   * {@link #getCorrosionRate()}.
   *
   * @return corrosion rate in mm/yr, NaN before the first run
   */
  public double getNorsokM506CorrosionRate() {
    return norsokCorrosionRate;
  }

  /**
   * Returns the NORSOK M-506 Rev. 2 result for bare steel, with its inputs and range warnings.
   *
   * @return the assessment without inhibitor and glycol, or null before the first run
   */
  public NorsokM506Rev2Assessment getNorsokM506Assessment() {
    return norsokAssessment;
  }

  /**
   * Returns the underlying scale prediction calculator.
   *
   * @return the scale calculator
   */
  public ScalePredictionCalculator getScaleCalculator() {
    return scaleCalculator;
  }

  /**
   * Returns the thermodynamic system used for the phase split. May be null if not run yet.
   *
   * <p>
   * For feeds without salt it holds the molecular components only. Use {@link #getAqueousPhase()} for the ions.
   * </p>
   *
   * @return the thermodynamic system, or null
   */
  public SystemInterface getThermoSystem() {
    return thermoSystem;
  }

  /**
   * Estimates the required corrosion allowance for a given design life.
   *
   * @param designLifeYears pipeline design life in years
   * @return corrosion allowance in mm
   */
  public double estimateCorrosionAllowance(double designLifeYears) {
    return corrosionRate * designLifeYears;
  }

  /**
   * Returns a comprehensive JSON report of the analysis.
   *
   * @return JSON string with all input, flash results, and corrosion predictions
   */
  public String toJson() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();

    // Input conditions
    Map<String, Object> input = new LinkedHashMap<String, Object>();
    input.put("temperature_C", temperatureC);
    input.put("pressure_bara", pressureBara);
    input.put("co2MoleFraction", co2MoleFraction);
    input.put("waterMoleFraction", waterMoleFraction);
    input.put("methaneMoleFraction", methaneMoleFraction);
    input.put("h2sMoleFraction", h2sMoleFraction);
    input.put("n2MoleFraction", n2MoleFraction);
    input.put("naPlusMoleFraction", naPlusMoleFraction);
    input.put("clMinusMoleFraction", clMinusMoleFraction);
    input.put("flowVelocity_ms", flowVelocity);
    input.put("pipeDiameter_m", pipeDiameter);
    input.put("inhibitorEfficiency", inhibitorEfficiency);
    input.put("glycolFraction", glycolFraction);
    result.put("input", input);

    // Flash results
    Map<String, Object> flash = new LinkedHashMap<String, Object>();
    flash.put("numberOfPhases", numberOfPhases);
    flash.put("freeWaterPresent", freeWaterPresent);
    flash.put("aqueousPH", aqueousPH);
    flash.put("co2PartialPressure_bar", co2PartialPressure);
    flash.put("h2sPartialPressure_bar", h2sPartialPressure);
    flash.put("co2MoleFractionInAqueous", co2InAqueous);
    flash.put("pHMethod", pHMethod);
    if (aqueousPhase != null && aqueousPhase.hasComponent("H3O+")) {
      flash.put("aqueousPHBasis", ChemicalReactionConcentrationBasis.SOLUTE_MOLALITY.name());
    }
    result.put("flashResults", flash);
    result.put("warnings", warnings);

    // Corrosion results
    Map<String, Object> corrosion = new LinkedHashMap<String, Object>();
    corrosion.put("baselineRate_mmyr", baselineCorrosionRate);
    corrosion.put("correctedRate_mmyr", corrosionRate);
    corrosion.put("severity", corrosionSeverity);
    corrosion.put("corrosionAllowance_25yr_mm", estimateCorrosionAllowance(25.0));
    corrosion.put("isSourService", corrosionModel.isSourService());
    corrosion.put("pHCorrectionFactor", corrosionModel.getPHCorrectionFactor());
    corrosion.put("scaleCorrectionFactor", corrosionModel.getScaleCorrectionFactor());
    corrosion.put("flowCorrectionFactor", corrosionModel.getFlowCorrectionFactor());
    corrosion.put("glycolCorrectionFactor", corrosionModel.getGlycolCorrectionFactor());
    result.put("corrosionResults", corrosion);
    if (norsokAssessment != null) {
      result.put("norsokM506", norsokResults());
    }

    // Model info
    Map<String, Object> model = new LinkedHashMap<String, Object>();
    model.put("thermodynamicModel", "Electrolyte CPA (SystemElectrolyteCPAstatoil)");
    model.put("corrosionModel", "de Waard-Milliams (1991)");
    model.put("applicableStandards", "NACE SP0775");
    model.put("pHCalculation",
        "From H3O+ activity in aqueous phase (electrolyte CPA EOS, molality-scale carbonate chemistry)");
    result.put("modelInfo", model);

    Gson gson = new GsonBuilder().serializeSpecialFloatingPointValues().setPrettyPrinting().create();
    return gson.toJson(result);
  }

  /**
   * Collects the NORSOK M-506 Rev. 2 result for the report.
   *
   * @return ordered map with the rates, the model name, the inputs and the range warnings
   */
  private Map<String, Object> norsokResults() {
    Map<String, Object> norsok = new LinkedHashMap<String, Object>();
    norsok.put("rateModel", norsokAssessment.getRateModel());
    norsok.put("unmitigatedRate_mmyr", norsokAssessment.getUnmitigatedRateMmPerYear());
    norsok.put("correctedRate_mmyr", norsokCorrosionRate);
    norsok.put("co2Fugacity_bar", norsokAssessment.getCO2FugacityBar());
    norsok.put("pH", norsokAssessment.getInSituPH());
    norsok.put("wallShearStress_Pa", norsokAssessment.getWallShearStressPa());
    norsok.put("warnings", norsokAssessment.getWarnings());
    return norsok;
  }
}
