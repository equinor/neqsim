package neqsim.process.corrosion;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReaction;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionConcentrationBasis;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Couples a rigorous electrolyte thermodynamic model into the {@link NorsokM506CorrosionRate} legacy de Waard-Milliams
 * screening model.
 *
 * <p>
 * The bare {@link NorsokM506CorrosionRate} model estimates the in-situ pH of the water phase from a correlation
 * (Henry's law constant plus the apparent first dissociation constant of carbonic acid) and needs the user to supply
 * bicarbonate concentration and ionic strength separately. That correlation is a screening approximation. When a
 * calibrated electrolyte equation of state is available (for example {@code SystemElectrolyteCPAstatoil} with chemical
 * reaction equilibrium), the aqueous speciation — and therefore the in-situ pH — is known rigorously and consistently
 * with the phase behaviour.
 * </p>
 *
 * <p>
 * This bridge takes an electrolyte fluid, runs an isolated TP flash on a clone (so the caller's fluid is not mutated),
 * extracts the operating state, and feeds it into a {@link NorsokM506CorrosionRate} instance:
 * </p>
 * <ul>
 * <li>temperature and total pressure from the fluid state,</li>
 * <li>CO2 (and H2S) mole fraction from the non-aqueous phase,</li>
 * <li>the rigorous in-situ pH from the aqueous phase via {@link SystemInterface#getpH()} — this is passed as an
 * explicit override so it takes precedence over the model's own pH correlation,</li>
 * <li>the bicarbonate concentration extracted from the aqueous HCO3- speciation (informational; the pH override already
 * embeds its effect).</li>
 * </ul>
 *
 * <p>
 * This is the NORSOK M-506 analogue of {@link neqsim.pvtsimulation.flowassurance.CO2CorrosionAnalyzer}, which performs
 * the same electrolyte-to-corrosion coupling for the de Waard-Milliams model. It lets an investigation compute an
 * EOS-consistent CO2 corrosion rate directly from a produced-water brine composition, rather than from hand-entered pH.
 * </p>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * {@code
 * SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 + 60.0, 100.0);
 * fluid.addComponent("CO2", 0.02);
 * fluid.addComponent("water", 0.5);
 * fluid.addComponent("methane", 0.48);
 * fluid.addComponent("Na+", 0.01);
 * fluid.addComponent("Cl-", 0.01);
 * fluid.chemicalReactionInit();
 * fluid.createDatabase(true);
 * fluid.setMixingRule(10);
 * fluid.setMultiPhaseCheck(true);
 *
 * NorsokM506ElectrolyteBridge bridge = new NorsokM506ElectrolyteBridge(fluid);
 * bridge.setFlowVelocityMs(3.0);
 * bridge.setPipeDiameterM(0.254);
 * bridge.run();
 *
 * double rate = bridge.getModel().getCorrectedCorrosionRate(); // mm/yr
 * double pH = bridge.getInSituPH();
 * boolean rigorous = bridge.isPHFromElectrolyteModel();
 * String json = bridge.toJson();
 * }
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 * @see NorsokM506CorrosionRate
 * @see neqsim.pvtsimulation.flowassurance.CO2CorrosionAnalyzer
 */
public class NorsokM506ElectrolyteBridge implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Molar mass of the bicarbonate ion in g/mol, used to report HCO3- in mg/L. */
  private static final double MM_HCO3_G_MOL = 61.02;

  /** Aqueous water density assumption in kg/L used to convert aqueous mole fractions to mg/L. */
  private static final double WATER_DENSITY_KG_L = 1.0;

  /** Molar mass of water in g/mol, used to estimate aqueous solvent moles per litre. */
  private static final double MM_WATER_G_MOL = 18.015;

  // --- Inputs ---

  /** The electrolyte fluid to analyse (not mutated; a clone is flashed internally). */
  private transient SystemInterface fluid;

  /** Flow velocity in m/s (passed through to the corrosion model). */
  private double flowVelocityMs = 2.0;

  /** Pipe internal diameter in metres (passed through to the corrosion model). */
  private double pipeDiameterM = 0.254;

  /** Chemical inhibitor efficiency (0.0 = none, 1.0 = perfect). */
  private double inhibitorEfficiency = 0.0;

  /** Glycol (MEG/DEG) weight fraction in the aqueous phase (0.0 to 1.0). */
  private double glycolWeightFraction = 0.0;

  // --- Extracted state ---

  /** Temperature extracted from the fluid, in degrees Celsius. */
  private double temperatureC = Double.NaN;

  /** Total pressure extracted from the fluid, in bara. */
  private double totalPressureBara = Double.NaN;

  /** CO2 mole fraction in the non-aqueous phase. */
  private double co2MoleFraction = 0.0;

  /** H2S mole fraction in the non-aqueous phase. */
  private double h2sMoleFraction = 0.0;

  /** Rigorous in-situ pH of the aqueous phase (NaN if no free water). */
  private double inSituPH = Double.NaN;

  /** Bicarbonate concentration extracted from aqueous speciation, in mg/L. */
  private double bicarbonateMgL = 0.0;

  /** FeCO3 supersaturation ratio (IAP/Ksp) extracted from aqueous speciation, or -1 if not available. */
  private double feCO3SaturationRatio = -1.0;

  /** Whether a free aqueous (water) phase was found in the flashed fluid. */
  private boolean freeWaterPresent = false;

  /** Whether the pH fed to the corrosion model came from the electrolyte model (true) or the correlation. */
  private boolean pHFromElectrolyteModel = false;

  /** True when the electrolyte flash gave an implausible aqueous phase and the pH correlation was used. */
  private boolean electrolytePhaseSuspect = false;

  /** Lowest water mole fraction accepted for a credible aqueous (brine) phase. */
  private static final double MIN_AQUEOUS_WATER_FRACTION = 0.7;

  /** Water mole fraction above which a non-aqueous liquid is taken to hold free water. */
  private static final double FREE_WATER_IN_OTHER_PHASE = 0.3;

  /** Plausible in-situ pH window for produced and condensed waters. */
  private static final double MIN_PLAUSIBLE_PH = 2.5;

  /** Plausible in-situ pH window for produced and condensed waters. */
  private static final double MAX_PLAUSIBLE_PH = 10.0;

  // --- Result ---

  /** The configured and calculated corrosion model. */
  private NorsokM506CorrosionRate model;

  /** Whether the pH and the speciation use equilibrium constants on the molality scale. */
  private boolean molalityBasis = false;

  /** Limitations that apply to the last run. */
  private List<String> warnings = new ArrayList<String>();

  /** Whether {@link #run()} has completed. */
  private boolean hasBeenRun = false;

  /**
   * Constructs a bridge for the supplied electrolyte fluid.
   *
   * @param fluid an electrolyte thermodynamic system (for example {@code SystemElectrolyteCPAstatoil}); must not be
   * null
   */
  public NorsokM506ElectrolyteBridge(SystemInterface fluid) {
    if (fluid == null) {
      throw new IllegalArgumentException("fluid must not be null");
    }
    this.fluid = fluid;
  }

  /**
   * Sets the flow velocity forwarded to the corrosion model.
   *
   * @param velocityMs flow velocity in m/s (valid range: 0 to 30)
   */
  public void setFlowVelocityMs(double velocityMs) {
    this.flowVelocityMs = Math.max(0.0, velocityMs);
    this.hasBeenRun = false;
  }

  /**
   * Sets the pipe internal diameter forwarded to the corrosion model.
   *
   * @param diameterM pipe inner diameter in metres (valid range: 0.01 to 2.0)
   */
  public void setPipeDiameterM(double diameterM) {
    this.pipeDiameterM = Math.max(0.001, diameterM);
    this.hasBeenRun = false;
  }

  /**
   * Sets the chemical inhibitor efficiency forwarded to the corrosion model.
   *
   * @param efficiency inhibitor efficiency factor (0.0 = no inhibitor, 1.0 = perfect)
   */
  public void setInhibitorEfficiency(double efficiency) {
    this.inhibitorEfficiency = Math.max(0.0, Math.min(1.0, efficiency));
    this.hasBeenRun = false;
  }

  /**
   * Sets the glycol (MEG/DEG) weight fraction forwarded to the corrosion model.
   *
   * @param weightFraction glycol weight fraction (0.0 to 1.0)
   */
  public void setGlycolWeightFraction(double weightFraction) {
    this.glycolWeightFraction = Math.max(0.0, Math.min(1.0, weightFraction));
    this.hasBeenRun = false;
  }

  /**
   * Runs the coupled analysis: flashes a clone of the electrolyte fluid, extracts the in-situ pH and gas composition,
   * and calculates the legacy screening corrosion rate with the electrolyte pH.
   *
   * <p>
   * The caller's fluid object is not modified; the flash is performed on {@link SystemInterface#clone()}. For a
   * {@link SystemElectrolyteCPAstatoil} fluid with only water and carbonate reactions the clone uses the molality-scale
   * carbonate chemistry, also when the caller's fluid does not. The default reaction data give a pH that is about 0.9
   * too high. Fluids with other reactions, such as H2S or amines, keep the default data and get a warning.
   * </p>
   */
  public void run() {
    SystemInterface work = fluid.clone();
    // Re-initialise chemical reaction equilibrium on the clone. clone() does not always carry the
    // chemical reaction operations, and without them the aqueous carbonic-acid dissociation is not
    // solved, which yields an unphysically high (basic) pH for a CO2 brine.
    boolean waterPresent = work.getPhase(0).hasComponent("water");
    boolean acidGasPresent = work.getPhase(0).hasComponent("CO2") || work.getPhase(0).hasComponent("H2S");
    if (waterPresent && acidGasPresent) {
      work.chemicalReactionInit();
      selectMolalCarbonateChemistry(work);
    }
    molalityBasis = work.getChemicalReactionConcentrationBasis() == ChemicalReactionConcentrationBasis.SOLUTE_MOLALITY;
    warnings = new ArrayList<String>();
    work.init(0);
    ThermodynamicOperations ops = new ThermodynamicOperations(work);
    ops.TPflash();
    work.initProperties();

    temperatureC = work.getTemperature() - 273.15;
    totalPressureBara = work.getPressure();

    co2MoleFraction = extractGasMoleFraction(work, "CO2");
    h2sMoleFraction = extractGasMoleFraction(work, "H2S");

    freeWaterPresent = work.hasPhaseType(PhaseType.AQUEOUS);
    electrolytePhaseSuspect = false;
    if (!freeWaterPresent && waterRichNonAqueousPhase(work)) {
      // The electrolyte flash can return the water in a phase typed as oil; water is still present.
      freeWaterPresent = true;
      electrolytePhaseSuspect = true;
    }
    if (freeWaterPresent && !electrolytePhaseSuspect) {
      PhaseInterface aqueous = work.getPhase(PhaseType.AQUEOUS);
      double waterFraction = aqueous.hasComponent("water") ? aqueous.getComponent("water").getx() : 0.0;
      inSituPH = aqueous.getpH();
      if (waterFraction < MIN_AQUEOUS_WATER_FRACTION
          || !(inSituPH >= MIN_PLAUSIBLE_PH && inSituPH <= MAX_PLAUSIBLE_PH)) {
        electrolytePhaseSuspect = true;
      }
    }
    if (freeWaterPresent && !electrolytePhaseSuspect) {
      bicarbonateMgL = extractBicarbonateMgL(work);
      feCO3SaturationRatio = computeFeCO3SaturationRatio(work);
    } else {
      // No free water, or an implausible aqueous phase: do not use its pH or speciation; the
      // correlation pH is used below.
      inSituPH = Double.NaN;
      bicarbonateMgL = 0.0;
      feCO3SaturationRatio = -1.0;
    }

    model = new NorsokM506CorrosionRate();
    model.setTemperatureCelsius(temperatureC);
    model.setTotalPressureBara(totalPressureBara);
    model.setCO2MoleFraction(co2MoleFraction);
    model.setH2SMoleFraction(h2sMoleFraction);
    model.setFlowVelocityMs(flowVelocityMs);
    model.setPipeDiameterM(pipeDiameterM);
    model.setInhibitorEfficiency(inhibitorEfficiency);
    model.setGlycolWeightFraction(glycolWeightFraction);
    model.setBicarbonateConcentrationMgL(bicarbonateMgL);

    // Close the corrosion-scaling loop: a supersaturated aqueous phase forms a protective FeCO3 film.
    if (feCO3SaturationRatio > 1.0) {
      model.setFeCO3SaturationRatio(feCO3SaturationRatio);
    }

    if (freeWaterPresent && !Double.isNaN(inSituPH) && inSituPH > 0.0) {
      // Rigorous in-situ pH overrides the model's own correlation.
      model.setActualPH(inSituPH);
      pHFromElectrolyteModel = true;
    } else {
      // Fall back to the model's built-in equilibrium pH correlation.
      model.setActualPH(-1.0);
      pHFromElectrolyteModel = false;
    }

    if (pHFromElectrolyteModel && !molalityBasis) {
      warnings.add("The electrolyte pH uses the default mole-fraction reaction data, which gave a pH about 0.9 too high"
          + " for CO2 and water. The corrosion rate can be too low. Compare with the correlation pH.");
    }

    model.calculate();
    hasBeenRun = true;
  }

  /**
   * Switches an electrolyte CPA fluid to the molality-scale carbonate chemistry when that set covers all its reactions.
   *
   * @param work fluid with initialized reactions; changed in place
   */
  private static void selectMolalCarbonateChemistry(SystemInterface work) {
    if (!(work instanceof SystemElectrolyteCPAstatoil)
        || work.getChemicalReactionDataSource() == ChemicalReactionDataSource.MOLAL_CARBONATE) {
      return;
    }
    for (ChemicalReaction reaction : work.getChemicalReactionOperations().getReactionList().getChemicalReactionList()) {
      if (!ChemicalReactionDataSource.isCarbonateReaction(reaction.getName())) {
        return;
      }
    }
    ((SystemElectrolyteCPAstatoil) work).setUseMolalCarbonateChemistry(true);
    // New reaction data require a rebuild of the chemistry, the component database and the mixing rule.
    work.chemicalReactionInit();
    work.createDatabase(true);
    work.setMixingRule(work.getMixingRule());
  }

  /**
   * Extracts the mole fraction of a component in the first non-aqueous phase (gas or oil/dense).
   *
   * @param system the flashed fluid
   * @param componentName the component name to look up (for example "CO2")
   * @return the mole fraction in the non-aqueous phase, or 0.0 if absent
   */
  /**
   * Checks for a liquid phase that is not typed aqueous but holds a large water fraction.
   *
   * @param system flashed system
   * @return true if such a phase exists
   */
  private boolean waterRichNonAqueousPhase(SystemInterface system) {
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      PhaseInterface phase = system.getPhase(i);
      if (phase.getType() == PhaseType.GAS || !phase.hasComponent("water")) {
        continue;
      }
      if (phase.getComponent("water").getx() > FREE_WATER_IN_OTHER_PHASE) {
        return true;
      }
    }
    return false;
  }

  private double extractGasMoleFraction(SystemInterface system, String componentName) {
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      if (system.getPhase(i).getType() == PhaseType.AQUEOUS) {
        continue;
      }
      if (system.getPhase(i).hasComponent(componentName)) {
        return system.getPhase(i).getComponent(componentName).getx();
      }
    }
    return 0.0;
  }

  /**
   * Estimates the bicarbonate concentration in the aqueous phase in mg/L from the HCO3- mole fraction.
   *
   * <p>
   * The estimate uses the aqueous water mole fraction to approximate the solvent mass per litre, then converts the
   * HCO3- mole fraction to a mass concentration. This is an informational output; the pH override already embeds the
   * rigorous carbonate speciation.
   * </p>
   *
   * @param system the flashed fluid
   * @return bicarbonate concentration in mg/L, or 0.0 if HCO3- or water is absent
   */
  private double extractBicarbonateMgL(SystemInterface system) {
    if (!system.hasPhaseType(PhaseType.AQUEOUS)) {
      return 0.0;
    }
    if (!system.getPhase(PhaseType.AQUEOUS).hasComponent("HCO3-")
        || !system.getPhase(PhaseType.AQUEOUS).hasComponent("water")) {
      return 0.0;
    }
    double xHco3 = system.getPhase(PhaseType.AQUEOUS).getComponent("HCO3-").getx();
    double xWater = system.getPhase(PhaseType.AQUEOUS).getComponent("water").getx();
    if (xWater <= 0.0) {
      return 0.0;
    }
    // Moles of water solvent per litre of aqueous phase (approximate, dilute-brine assumption).
    double waterMolPerL = WATER_DENSITY_KG_L * 1000.0 / MM_WATER_G_MOL;
    double hco3MolPerL = waterMolPerL * (xHco3 / xWater);
    return hco3MolPerL * MM_HCO3_G_MOL * 1000.0; // mol/L -> mg/L
  }

  /**
   * Computes the FeCO3 (siderite) supersaturation ratio SR = IAP / Ksp from aqueous Fe2+ and CO3-- molarities.
   *
   * <p>
   * The temperature-dependent siderite solubility product uses the Sun, Nesic and Woollam (2009) correlation, DOI:
   * 10.1016/j.corsci.2009.03.009, Eq. (15). The source defines Ksp in mol^2/L^2 and ionic strength in mol/L:
   * </p>
   *
   * <pre>
   * {@code
   * log10(Ksp) = -59.3498 - 0.041377 * T - 2.1963 / T + 24.5724 * log10(T) + 2.518 * sqrt(I) - 0.657 * I
   * }
   * </pre>
   *
   * <p>
   * where T is in Kelvin and I is the ionic strength in mol/L. The concentration product uses Fe2+ and CO3-- in mol/L;
   * neither water-basis molality nor moles per kilogram of solution matches this empirical correlation. Returns -1 when
   * the aqueous phase or either ion is absent, so the caller leaves the FeCO3 film feedback disabled.
   * </p>
   *
   * @param system the flashed fluid
   * @return the FeCO3 supersaturation ratio, or -1 if it cannot be computed
   */
  private double computeFeCO3SaturationRatio(SystemInterface system) {
    if (!system.hasPhaseType(PhaseType.AQUEOUS)) {
      return -1.0;
    }
    PhaseInterface aq = system.getPhase(PhaseType.AQUEOUS);
    if (!aq.hasComponent("Fe++") || !aq.hasComponent("CO3--")) {
      return -1.0;
    }
    double cFe = aq.getComponent("Fe++").getMolarity(aq);
    double cCO3 = aq.getComponent("CO3--").getMolarity(aq);
    if (cFe <= 0.0 || cCO3 <= 0.0) {
      return -1.0;
    }

    // Source Eq. (3): I = 0.5 * sum(c_i * z_i^2), with every concentration in mol/L.
    double ionicStrength = 0.0;
    for (int i = 0; i < aq.getNumberOfComponents(); i++) {
      double z = aq.getComponent(i).getIonicCharge();
      if (z != 0.0) {
        double concentration = aq.getComponent(i).getMolarity(aq);
        if (concentration > 0.0) {
          ionicStrength += 0.5 * concentration * z * z;
        }
      }
    }

    double tempK = system.getTemperature();
    double log10Ksp = -59.3498 - 0.041377 * tempK - 2.1963 / tempK + 24.5724 * Math.log10(tempK)
        + 2.518 * Math.sqrt(ionicStrength) - 0.657 * ionicStrength;
    double ksp = Math.pow(10.0, log10Ksp);
    if (ksp <= 0.0) {
      return -1.0;
    }
    return (cFe * cCO3) / ksp;
  }

  /**
   * Gets the configured and calculated corrosion model.
   *
   * @return the {@link NorsokM506CorrosionRate} instance (null until {@link #run()} is called)
   */
  public NorsokM506CorrosionRate getModel() {
    return model;
  }

  /**
   * Gets the rigorous in-situ pH extracted from the aqueous phase.
   *
   * @return in-situ pH, or NaN if no free water phase was present
   */
  public double getInSituPH() {
    return inSituPH;
  }

  /**
   * Gets the CO2 mole fraction extracted from the non-aqueous phase.
   *
   * @return CO2 mole fraction (0 to 1)
   */
  public double getCo2MoleFraction() {
    return co2MoleFraction;
  }

  /**
   * Gets the H2S mole fraction extracted from the non-aqueous phase.
   *
   * @return H2S mole fraction (0 to 1)
   */
  public double getH2sMoleFraction() {
    return h2sMoleFraction;
  }

  /**
   * Gets the bicarbonate concentration extracted from aqueous speciation.
   *
   * @return bicarbonate concentration in mg/L
   */
  public double getBicarbonateMgL() {
    return bicarbonateMgL;
  }

  /**
   * Gets the FeCO3 (siderite) supersaturation ratio extracted from the aqueous speciation.
   *
   * @return FeCO3 supersaturation ratio (IAP/Ksp), or -1 if it could not be computed
   */
  public double getFeCO3SaturationRatio() {
    return feCO3SaturationRatio;
  }

  /**
   * Indicates whether a free aqueous (water) phase was present in the flashed fluid.
   *
   * @return true if free water was present, false otherwise
   */
  public boolean isFreeWaterPresent() {
    return freeWaterPresent;
  }

  /**
   * Indicates whether the pH fed to the corrosion model came from the electrolyte model.
   *
   * @return true if the rigorous in-situ pH was used, false if the built-in correlation was used
   */
  public boolean isPHFromElectrolyteModel() {
    return pHFromElectrolyteModel;
  }

  /**
   * Indicates that the electrolyte flash returned an implausible aqueous phase (water fraction below 0.7, water held in
   * a phase typed as oil, or a pH outside 2.5 to 10) so its pH and speciation were not used.
   *
   * @return true if the correlation pH replaced an implausible electrolyte result
   */
  public boolean isElectrolytePhaseSuspect() {
    return electrolytePhaseSuspect;
  }

  /**
   * Indicates whether the pH and the speciation use equilibrium constants on the molality scale.
   *
   * @return true for the molality scale, false for the default mole-fraction reaction data
   */
  public boolean isMolalityBasis() {
    return molalityBasis;
  }

  /**
   * Gets the limitations that apply to the last run.
   *
   * @return unmodifiable list of messages, empty if there are none
   */
  public List<String> getWarnings() {
    return Collections.unmodifiableList(warnings);
  }

  /**
   * Serialises the extracted state and the corrosion result to a JSON string.
   *
   * @return a pretty-printed JSON representation of the bridge result
   */
  public String toJson() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("hasBeenRun", hasBeenRun);
    map.put("freeWaterPresent", freeWaterPresent);
    map.put("pHFromElectrolyteModel", pHFromElectrolyteModel);
    map.put("electrolytePhaseSuspect", electrolytePhaseSuspect);
    map.put("temperatureC", temperatureC);
    map.put("totalPressureBara", totalPressureBara);
    map.put("co2MoleFraction", co2MoleFraction);
    map.put("h2sMoleFraction", h2sMoleFraction);
    map.put("inSituPH", inSituPH);
    map.put("pHMolalityBasis", molalityBasis);
    map.put("bicarbonateMgL", bicarbonateMgL);
    map.put("feCO3SaturationRatio", feCO3SaturationRatio);
    if (model != null) {
      map.put("correctedCorrosionRateMmYr", model.getCorrectedCorrosionRate());
    }
    map.put("warnings", warnings);
    Gson gson = new GsonBuilder().serializeSpecialFloatingPointValues().setPrettyPrinting().create();
    return gson.toJson(map);
  }
}
