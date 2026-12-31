package neqsim.process.equipment.util;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.mixingrule.SoreideWhitsonParameterization;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSoreideWhitson;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

/**
 * High-level model for produced water degassing systems with emissions calculation.
 *
 * <p>
 * This class simplifies the setup of multi-stage degassing processes for produced water treatment, automatically
 * calculating greenhouse gas emissions at each stage. Based on the methodology from "Virtual Measurement of Emissions
 * from Produced Water Using an Online Process Simulator" (GFMW 2023).
 * </p>
 *
 * <h2>Thermodynamic Model and Scope</h2>
 *
 * <p>
 * By default uses SRK-CPA with mixing rule 10 and the current database interaction parameters. The inlet loading is an
 * assumed 95 mol% water and 5 mol% gas, not a fit to lab GWR. Salinity is reporting metadata only; no salt is added in
 * this mode. For an explicit gas contact and NaCl salting out, see {@link #setEquilibriumGasContact(double)}. This
 * screening builder does not reproduce the paper's field-calibrated model or establish its reported uncertainty or
 * regulatory suitability. Independent case-specific validation is required.
 * </p>
 *
 * <p>
 * Optional interaction tuning is unsupported: {@link #setTunedInteractionParameters(boolean)} rejects true before
 * changing model state. Use the default false setting. The paper's saline-water fit cannot be transferred without
 * reconciling the EOS, association, temperature reference, and salinity conventions.
 * </p>
 *
 * <h2>Typical Process</h2>
 *
 * <pre>
 * Water from Separator -&gt; Degasser (3-5 barg) -&gt; CFU (1 barg) -&gt; Caisson (atm) -&gt; Sea
 *                              |                    |               |
 *                         Gas to Flare         Gas to Vent     Gas to Atmosphere
 * </pre>
 *
 * @author ESOL
 * @version 1.2
 * @see EmissionsCalculator
 * @see <a href="https://lovdata.no/dokument/SF/forskrift/2010-04-29-613">Aktivitetsforskriften</a>
 */
public class ProducedWaterDegassingSystem implements Serializable {
  private static final long serialVersionUID = 1000L;
  // Screening discrepancy trigger, independent of the laboratory GWR tolerance.
  private static final double METHANE_HANDBOOK_WARNING_FACTOR = 5.0;

  private String name;
  private ProcessSystem process;

  // Configuration
  private double waterFlowRate_kghr = 100000.0; // 100 m³/hr ≈ 100,000 kg/hr
  private double waterTemperature_K = 273.15 + 80.0; // 80°C typical
  private double inletPressure_bara = 30.0;
  private double degasserPressure_bara = 4.0;
  private double cfuPressure_bara = 1.0;
  private double caissonPressure_bara = 1.01325; // Atmospheric

  // Zero also preserves the historical mode when deserializing an older configuration.
  private double contactGasPerWater;
  private static final double NACL_KG_PER_MOL = 0.05844;

  // Salinity
  private double salinity_wtpct = 10.0; // 10 wt% NaCl typical for high-salinity reservoirs

  // Dissolved gas composition (mole fractions in flash gas)
  private Map<String, Double> dissolvedGasComposition = new HashMap<>();

  // Retained for serialization compatibility with models that accepted the formerly inert option.
  // All build/run entry points reject a legacy true value before using a cached process.
  private boolean useTunedKijParameters = false;

  /**
   * Legacy water-CO2 reference value; never applied by this builder.
   *
   * @deprecated no supported tuned model is defined; use the database model with tuning disabled
   */
  @Deprecated
  public static final double KIJ_WATER_CO2_BASE = -0.24;
  /**
   * Legacy water-CO2 temperature coefficient; never applied by this builder.
   *
   * @deprecated no supported tuned model is defined; use the database model with tuning disabled
   */
  @Deprecated
  public static final double KIJ_WATER_CO2_TEMP = 0.001121;
  /**
   * Legacy water-methane reference value; never applied by this builder.
   *
   * @deprecated no supported tuned model is defined; use the database model with tuning disabled
   */
  @Deprecated
  public static final double KIJ_WATER_CH4_BASE = -0.72;
  /**
   * Legacy water-methane temperature coefficient; never applied by this builder.
   *
   * @deprecated no supported tuned model is defined; use the database model with tuning disabled
   */
  @Deprecated
  public static final double KIJ_WATER_CH4_TEMP = 0.002605;
  /**
   * Legacy water-ethane value; never applied by this builder.
   *
   * @deprecated no supported tuned model is defined; use the database model with tuning disabled
   */
  @Deprecated
  public static final double KIJ_WATER_C2H6 = 0.11;
  /**
   * Legacy water-propane value; never applied by this builder.
   *
   * @deprecated no supported tuned model is defined; use the database model with tuning disabled
   */
  @Deprecated
  public static final double KIJ_WATER_C3H8 = 0.205;

  // Lab validation data for calibration
  private Double labGWR = null; // Lab-measured Gas-Water Ratio
  private Map<String, Double> labGasComposition = null; // Lab gas composition (mole fractions)

  // Process equipment
  private Stream waterInletStream;
  private Heater degasserHeater;
  private ThreePhaseSeparator degasser;
  private Heater cfuHeater;
  private ThreePhaseSeparator cfu;
  private Heater caissonHeater;
  private ThreePhaseSeparator caisson;

  // Emissions calculators for each stage
  private EmissionsCalculator degasserEmissions;
  private EmissionsCalculator cfuEmissions;
  private EmissionsCalculator caissonEmissions;

  // Results
  private boolean hasRun = false;

  /**
   * Creates a produced water degassing system.
   *
   * @param name system name
   */
  public ProducedWaterDegassingSystem(String name) {
    this.name = name;
    initializeDefaultComposition();
  }

  /** Initializes the illustrative dissolved-gas composition. */
  private void initializeDefaultComposition() {
    // Default composition based on Gudrun data
    dissolvedGasComposition.put("CO2", 0.51);
    dissolvedGasComposition.put("methane", 0.44);
    dissolvedGasComposition.put("ethane", 0.037);
    dissolvedGasComposition.put("propane", 0.010);
    dissolvedGasComposition.put("i-butane", 0.001);
    dissolvedGasComposition.put("n-butane", 0.002);
  }

  // ============================================================================
  // CONFIGURATION METHODS
  // ============================================================================

  /** Discard the calculated train when one of its physical inputs changes. */
  private void invalidateProcess() {
    process = null;
    hasRun = false;
  }

  /**
   * Select a finite dry gas contact before degassing. The specified gas composition now describes the contacting gas.
   * Only the equilibrated aqueous phase enters the train. The water rate refers to H2O in that phase. Salinity is NaCl
   * mass percent in the contacting brine before gas contact.
   *
   * @param molGasPerMolWater moles of dry gas contacted per mole of water, positive and finite
   * @throws IllegalArgumentException if the ratio is invalid
   */
  public void setEquilibriumGasContact(double molGasPerMolWater) {
    if (!Double.isFinite(molGasPerMolWater) || molGasPerMolWater <= 0.0) {
      throw new IllegalArgumentException("Gas contact requires positive finite mol gas per mol water");
    }
    contactGasPerWater = molGasPerMolWater;
    invalidateProcess();
  }

  /** Restore the illustrative SRK-CPA inlet with 5 mol% total gas and metadata-only salinity. */
  public void useFixedGasLoading() {
    contactGasPerWater = 0.0;
    invalidateProcess();
  }

  /**
   * Set nominal water flow. Equilibrium contact preserves this H2O rate. The legacy mode sets the total feed rate.
   *
   * @param flowRate flow rate value
   * @param unit "kg/hr", "m3/hr", "bbl/day"
   */
  public void setWaterFlowRate(double flowRate, String unit) {
    switch (unit.toLowerCase()) {
    case "kg/hr":
      waterFlowRate_kghr = flowRate;
      break;
    case "m3/hr":
      waterFlowRate_kghr = flowRate * 1000.0; // Assume water density ~1000 kg/m³
      break;
    case "bbl/day":
      waterFlowRate_kghr = flowRate * 0.159 * 1000.0 / 24.0; // bbl to m³, per hour
      break;
    default:
      waterFlowRate_kghr = flowRate;
    }
    invalidateProcess();
  }

  /**
   * Set water temperature.
   *
   * @param temperature temperature value
   * @param unit "C", "K", "F"
   */
  public void setWaterTemperature(double temperature, String unit) {
    waterTemperature_K = TemperatureUnit.convert(temperature, unit, "K");
    invalidateProcess();
  }

  /**
   * Set inlet pressure (from upstream separator).
   *
   * @param pressure pressure in bara
   * @param unit "bara", "barg", "psia"
   */
  public void setInletPressure(double pressure, String unit) {
    inletPressure_bara = PressureUnit.convert(pressure, unit, "bara");
    invalidateProcess();
  }

  /**
   * Set degasser pressure.
   *
   * @param pressure pressure value
   * @param unit "bara", "barg", "psia"
   */
  public void setDegasserPressure(double pressure, String unit) {
    degasserPressure_bara = PressureUnit.convert(pressure, unit, "bara");
    invalidateProcess();
  }

  /**
   * Set CFU pressure.
   *
   * @param pressure pressure value
   * @param unit "bara", "barg", "psia"
   */
  public void setCFUPressure(double pressure, String unit) {
    cfuPressure_bara = PressureUnit.convert(pressure, unit, "bara");
    invalidateProcess();
  }

  /**
   * Set caisson pressure (typically atmospheric).
   *
   * @param pressure pressure value
   * @param unit "bara", "barg", "psia"
   */
  public void setCaissonPressure(double pressure, String unit) {
    caissonPressure_bara = PressureUnit.convert(pressure, unit, "bara");
    invalidateProcess();
  }

  /**
   * Set NaCl-equivalent salinity of the contacting brine.
   *
   * <p>
   * The fixed-loading mode only reports this value. Equilibrium contact uses it in the Soreide-Whitson model.
   *
   * @param salinity nonnegative salinity value
   * @param unit "wt%", "ppm", "molal"
   */
  public void setSalinity(double salinity, String unit) {
    if (!Double.isFinite(salinity) || salinity < 0.0 || unit == null) {
      throw new IllegalArgumentException("Salinity must be finite and nonnegative");
    }
    switch (unit.toLowerCase()) {
    case "wt%":
      salinity_wtpct = salinity;
      break;
    case "ppm":
      salinity_wtpct = salinity / 10000.0;
      break;
    case "molal":
      // molal to wt%: wt% = molal * MW_NaCl / (1000 + molal * MW_NaCl) * 100
      salinity_wtpct = salinity * 58.44 / (1000.0 + salinity * 58.44) * 100.0;
      break;
    default:
      throw new IllegalArgumentException("Use wt%, ppm or molal for salinity");
    }
    invalidateProcess();
  }

  /**
   * Set dissolved gas composition.
   *
   * @param components array of component names
   * @param moleFractions array of mole fractions (should sum to 1.0)
   */
  public void setDissolvedGasComposition(String[] components, double[] moleFractions) {
    if (components.length != moleFractions.length) {
      throw new IllegalArgumentException("Components and mole fractions arrays must be same length");
    }
    dissolvedGasComposition.clear();
    for (int i = 0; i < components.length; i++) {
      dissolvedGasComposition.put(components[i], moleFractions[i]);
    }
    invalidateProcess();
  }

  /**
   * Set dissolved gas composition from a map.
   *
   * @param composition map of component name to mole fraction
   */
  public void setDissolvedGasComposition(Map<String, Double> composition) {
    dissolvedGasComposition.clear();
    dissolvedGasComposition.putAll(composition);
    invalidateProcess();
  }

  // ============================================================================
  // TUNED PARAMETERS AND VALIDATION
  // ============================================================================

  /**
   * Select the supported default interaction parameters.
   *
   * <p>
   * True is unsupported and throws before changing configuration or an existing process. Older versions silently
   * accepted true without applying coefficients. No optional model tuple or validity range has been validated for this
   * builder; the published saline-water calibration must not be substituted into the database model.
   * </p>
   *
   * @param useTuned false to retain the current database model; true is rejected
   * @throws UnsupportedOperationException if useTuned is true
   */
  public void setTunedInteractionParameters(boolean useTuned) {
    validateTunedInteractionParameters(useTuned);
    this.useTunedKijParameters = useTuned;
    hasRun = false;
  }

  /**
   * Set lab-measured Gas-Water Ratio for validation.
   *
   * <p>
   * The lab GWR should be measured from a representative water sample at standard conditions. This value is used to
   * validate the model predictions.
   * </p>
   *
   * @param gwr released wet gas at 15 C and 1.01325 bara (ideal) per nominal cubic metre of water
   */
  public void setLabGWR(double gwr) {
    this.labGWR = gwr;
  }

  /**
   * Set lab-measured gas composition for validation.
   *
   * <p>
   * The gas composition should be from analysis of gas released during lab degassing. Component names should match
   * NeqSim naming (e.g., "CO2", "methane", "ethane").
   * </p>
   *
   * @param composition map of component name to mole fraction
   */
  public void setLabGasComposition(Map<String, Double> composition) {
    this.labGasComposition = new HashMap<>(composition);
  }

  /**
   * Get loading and handbook diagnostics, plus comparisons to any supplied lab data.
   *
   * <p>
   * Returns deviation metrics for:
   * </p>
   * <ul>
   * <li>GWR: (model - lab) / lab × 100%</li>
   * <li>Component compositions: absolute deviation in mol%</li>
   * </ul>
   * <p>
   * The legacy passesRegulatoryCriteria key compares GWR deviation to a fixed 7.5% threshold only. This is not a
   * complete uncertainty assessment or evidence of regulatory compliance. Lab inputs do not tune the model.
   * </p>
   *
   * @return map of diagnostics and validation metrics, or null when neither is available
   */
  public Map<String, Object> getValidationResults() {
    boolean hasLabData = labGWR != null || labGasComposition != null;
    if (!hasLabData && !hasRun) {
      return null;
    }
    List<String> warnings = getWarnings();
    if (!hasLabData && warnings.isEmpty()) {
      return null;
    }

    Map<String, Object> validation = new HashMap<>();
    if (contactGasPerWater == 0.0) {
      validation.put("assumedGasLoadingMolPercent", 5.0);
    }
    if (!warnings.isEmpty()) {
      validation.put("warnings", warnings);
    }
    if (!hasLabData) {
      return validation;
    }

    // Calculate model GWR
    double modelGWR = calculateModelGWR();

    if (labGWR != null) {
      double gwrDeviation = (modelGWR - labGWR) / labGWR * 100.0;
      Map<String, Double> gwrResults = new HashMap<>();
      gwrResults.put("model_Sm3_Sm3", modelGWR);
      gwrResults.put("lab_Sm3_Sm3", labGWR);
      gwrResults.put("deviation_percent", gwrDeviation);
      gwrResults.put("within_tolerance", Math.abs(gwrDeviation) <= 7.5 ? 1.0 : 0.0);
      validation.put("GWR", gwrResults);
    }

    if (labGasComposition != null) {
      Map<String, Double> compositionDeviations = new HashMap<>();
      Map<String, Double> modelComposition = getModelGasComposition();

      for (Map.Entry<String, Double> labEntry : labGasComposition.entrySet()) {
        String component = labEntry.getKey();
        double labValue = labEntry.getValue() * 100.0; // Convert to mol%
        double modelValue = modelComposition.getOrDefault(component, 0.0) * 100.0;
        compositionDeviations.put(component + "_model_molpct", modelValue);
        compositionDeviations.put(component + "_lab_molpct", labValue);
        compositionDeviations.put(component + "_deviation_molpct", modelValue - labValue);
      }
      validation.put("gasComposition", compositionDeviations);
    }

    // Overall assessment
    boolean passesValidation = true;
    if (labGWR != null) {
      double gwrDev = Math.abs((modelGWR - labGWR) / labGWR * 100.0);
      passesValidation = passesValidation && (gwrDev <= 7.5);
    }
    validation.put("passesRegulatoryCriteria", passesValidation);
    validation.put("regulatoryTolerancePercent", 7.5);

    return validation;
  }

  /**
   * Returns the assumed-loading and handbook-comparison warnings for an executed model.
   *
   * @return immutable list of warnings, empty when no screening warning applies
   * @throws IllegalStateException if the model has not run
   */
  public List<String> getWarnings() {
    checkRun();
    List<String> warnings = new ArrayList<>();
    if (contactGasPerWater == 0.0) {
      warnings.add("Assumed 5 mol% inlet gas loading can substantially overstate dissolved gas emissions. "
          + "For a gas/brine equilibrium screening, supply an explicit dry-gas/water mole ratio using "
          + "setEquilibriumGasContact.");
    }
    double handbookMethane = conventionalMethaneTonnesPerYear();
    double modeledMethane = getTotalMethaneEmissionRate("tonnes/year");
    if (handbookMethane > 0.0 && modeledMethane > 0.0 && Math.max(modeledMethane / handbookMethane,
        handbookMethane / modeledMethane) > METHANE_HANDBOOK_WARNING_FACTOR) {
      warnings.add(String.format(Locale.ROOT,
          "Modeled methane (%.1f tonnes/year) and the handbook screening estimate (%.1f tonnes/year) "
              + "differ by more than a factor of %.0f. Check the inlet gas loading and comparison basis.",
          modeledMethane, handbookMethane, METHANE_HANDBOOK_WARNING_FACTOR));
    }
    return List.copyOf(warnings);
  }

  /**
   * Estimates annual methane from the water volume and pressure drop used in the comparison report.
   *
   * @return handbook methane estimate in tonnes/year
   */
  private double conventionalMethaneTonnesPerYear() {
    return EmissionsCalculator.calculateConventionalCH4(waterFlowRate_kghr / 1000.0 * 8760.0,
        inletPressure_bara - caissonPressure_bara);
  }

  /**
   * Calculate model Gas-Water Ratio.
   *
   * @return GWR in Sm³/Sm³
   */
  private double calculateModelGWR() {
    // Stream mole rates are mol/s. Use NeqSim's ideal standard gas conversion for all three wet outlets.
    double gasSm3PerHour = degasser.getGasOutStream().getFluid().getFlowRate("Sm3/hr")
        + cfu.getGasOutStream().getFluid().getFlowRate("Sm3/hr")
        + caisson.getGasOutStream().getFluid().getFlowRate("Sm3/hr");
    double waterM3PerHour = waterFlowRate_kghr / 1000.0;
    return waterM3PerHour > 0.0 ? gasSm3PerHour / waterM3PerHour : 0.0;
  }

  /**
   * Get model gas composition (combined from all stages).
   *
   * @return mole fractions by component
   */
  private Map<String, Double> getModelGasComposition() {
    Map<String, Double> composition = new HashMap<>();

    // Get emissions calculator for the first stage with gas
    if (degasserEmissions != null) {
      composition = degasserEmissions.getGasCompositionMole();
    }

    return composition;
  }

  // ============================================================================
  // BUILD AND RUN
  // ============================================================================

  /**
   * Flash a one-mole water basis with the specified dry gas. The Soreide-Whitson salt amount is a model parameter, not
   * a transported component. Keep all salt with the separated water and scale it with the same factor as the aqueous
   * inventory. Uses the coupled-equilibrium refit documented in {@code SoreideWhitson2026ParameterSet} (Burgoyne and
   * Nielsen, doi:10.1016/j.fluid.2026.114824).
   *
   * @return water-only phase with dissolved gas at the requested water mass rate
   * @throws IllegalArgumentException for invalid feed specifications
   * @throws IllegalStateException if the flash does not establish gas and aqueous phases
   */
  private SystemSoreideWhitson equilibratedInlet() {
    if (!Double.isFinite(salinity_wtpct) || salinity_wtpct < 0.0 || salinity_wtpct >= 100.0
        || !Double.isFinite(waterFlowRate_kghr) || waterFlowRate_kghr <= 0.0) {
      throw new IllegalArgumentException("Gas contact requires positive water flow and NaCl in [0, 100) wt%");
    }
    SystemSoreideWhitson contact = new SystemSoreideWhitson(waterTemperature_K, inletPressure_bara);
    double sum = 0.0;
    for (Map.Entry<String, Double> entry : dissolvedGasComposition.entrySet()) {
      Double fraction = entry.getValue();
      if (fraction == null || !Double.isFinite(fraction) || fraction < 0.0 || entry.getKey() == null
          || "water".equalsIgnoreCase(entry.getKey())) {
        throw new IllegalArgumentException("Contact gas requires nonnegative finite dry fractions");
      }
      sum += fraction;
      if (fraction > 0.0) {
        contact.addComponent(entry.getKey(), fraction * contactGasPerWater);
      }
    }
    if (Math.abs(sum - 1.0) > 1e-8) {
      throw new IllegalArgumentException("Dry gas mole fractions must sum to one");
    }
    contact.addComponent("water", 1.0);
    // Initialize the flow basis before selecting mixing rule 11 and evaluating the contact flash.
    contact.setTotalFlowRate(1.0 + sum * contactGasPerWater, "mole/sec");
    double waterMass = contact.getPhase(0).getComponent("water").getMolarMass();
    if (Math.abs(contact.getPhase(0).getComponent("water").getNumberOfmoles() - 1.0) > 1e-8) {
      throw new IllegalArgumentException("Use dry gas without added water");
    }
    double saltMoles = waterMass * salinity_wtpct / (100.0 - salinity_wtpct) / NACL_KG_PER_MOL;
    contact.setSalinity(saltMoles, "mole/sec");
    contact.setSoreideWhitsonParameterization(SoreideWhitsonParameterization.BURGOYNE_NIELSEN_2026);
    contact.setMixingRule(11);
    new ThermodynamicOperations(contact).TPflash();
    if (contact.getNumberOfPhases() != 2 || !contact.hasPhaseType("gas") || !contact.hasPhaseType("aqueous")
        || contact.calcSalinity()) {
      throw new IllegalStateException("Gas contact requires converged gas and aqueous phases");
    }
    PhaseInterface aqueous = contact.getPhase("aqueous");
    PhaseInterface gas = contact.getPhase("gas");
    // A phase count alone cannot distinguish a converged contact from a stopped iteration.
    // Pressure cancels in ln(f_gas/f_aqueous). The 1e-6 limit is a numerical acceptance tolerance.
    for (int i = 0; i < contact.getNumberOfComponents(); i++) {
      double gasActivity = gas.getComponent(i).getx() * gas.getComponent(i).getFugacityCoefficient();
      double aqueousActivity = aqueous.getComponent(i).getx() * aqueous.getComponent(i).getFugacityCoefficient();
      double residual = Math.log(gasActivity) - Math.log(aqueousActivity);
      if (!Double.isFinite(residual) || Math.abs(residual) > 1e-6) {
        throw new IllegalStateException("Gas contact did not equilibrate " + gas.getComponent(i).getComponentName());
      }
    }
    double retainedWater = aqueous.getNumberOfMolesInPhase() * aqueous.getComponent("water").getx();
    if (!(retainedWater > 0.0) || !Double.isFinite(retainedWater)) {
      throw new IllegalStateException("Gas contact did not retain water");
    }
    // Scale the recovered water, not the combined mass of water, dissolved gas and free gas.
    double scale = waterFlowRate_kghr / 3600.0 / (retainedWater * waterMass);
    SystemSoreideWhitson inlet = (SystemSoreideWhitson) contact.phaseToSystem(contact.getPhaseNumberOfPhase("aqueous"));
    inlet.setTotalFlowRate(aqueous.getNumberOfMolesInPhase() * scale, "mole/sec");
    inlet.setSalinity(saltMoles * scale, "mole/sec");
    return inlet;
  }

  /**
   * Build the process model from current configuration.
   *
   * @throws UnsupportedOperationException if a legacy serialized model has tuning enabled
   */
  public void build() {
    validateTunedInteractionParameters(useTunedKijParameters);
    invalidateProcess();
    SystemInterface waterFluid;
    if (contactGasPerWater > 0.0) {
      waterFluid = equilibratedInlet();
    } else {
      waterFluid = new SystemSrkCPAstatoil(waterTemperature_K, inletPressure_bara);
      waterFluid.addComponent("water", 0.95);
      for (Map.Entry<String, Double> entry : dissolvedGasComposition.entrySet()) {
        waterFluid.addComponent(entry.getKey(), entry.getValue() * 0.05);
      }
      waterFluid.setMixingRule(10);
      waterFluid.setMultiPhaseCheck(true);
    }

    // Create inlet stream
    waterInletStream = new Stream(name + "_Inlet", waterFluid);
    if (contactGasPerWater == 0.0) {
      waterInletStream.setFlowRate(waterFlowRate_kghr, "kg/hr");
    }
    waterInletStream.setTemperature(waterTemperature_K - 273.15, "C");
    waterInletStream.setPressure(inletPressure_bara, "bara");

    // Degasser stage
    degasserHeater = new Heater(name + "_DegasserHeater", waterInletStream);
    degasserHeater.setOutPressure(degasserPressure_bara, "bara");

    degasser = new ThreePhaseSeparator(name + "_Degasser", degasserHeater.getOutletStream());

    // CFU stage
    cfuHeater = new Heater(name + "_CFUHeater", degasser.getWaterOutStream());
    cfuHeater.setOutPressure(cfuPressure_bara, "bara");

    cfu = new ThreePhaseSeparator(name + "_CFU", cfuHeater.getOutletStream());

    // Caisson stage
    caissonHeater = new Heater(name + "_CaissonHeater", cfu.getWaterOutStream());
    caissonHeater.setOutPressure(caissonPressure_bara, "bara");

    caisson = new ThreePhaseSeparator(name + "_Caisson", caissonHeater.getOutletStream());

    // Build process system
    process = new ProcessSystem();
    process.add(waterInletStream);
    process.add(degasserHeater);
    process.add(degasser);
    process.add(cfuHeater);
    process.add(cfu);
    process.add(caissonHeater);
    process.add(caisson);

    // Create emissions calculators
    degasserEmissions = new EmissionsCalculator(degasser);
    cfuEmissions = new EmissionsCalculator(cfu);
    caissonEmissions = new EmissionsCalculator(caisson);

    // The same water passes all stages, so a comparison of one stage can be checked against its rate.
    double waterRate_m3hr = waterFlowRate_kghr / 1000.0;
    if (waterRate_m3hr > 0.0) {
      degasserEmissions.setProducedWaterRate(waterRate_m3hr);
      cfuEmissions.setProducedWaterRate(waterRate_m3hr);
      caissonEmissions.setProducedWaterRate(waterRate_m3hr);
    }
  }

  /**
   * Run the simulation, building the process if absent.
   *
   * @throws UnsupportedOperationException if a legacy serialized model has tuning enabled
   */
  public void run() {
    validateTunedInteractionParameters(useTunedKijParameters);
    if (process == null) {
      build();
    }

    process.run();

    // Calculate emissions
    degasserEmissions.calculate();
    cfuEmissions.calculate();
    caissonEmissions.calculate();

    hasRun = true;
  }

  /**
   * Run the simulation with a specific UUID.
   *
   * @param id calculation UUID
   * @throws UnsupportedOperationException if a legacy serialized model has tuning enabled
   */
  public void run(UUID id) {
    validateTunedInteractionParameters(useTunedKijParameters);
    if (process == null) {
      build();
    }

    process.run(id);

    degasserEmissions.calculate();
    cfuEmissions.calculate();
    caissonEmissions.calculate();

    hasRun = true;
  }

  // ============================================================================
  // RESULTS GETTERS
  // ============================================================================

  /**
   * Get total CO2 emission rate from all stages.
   *
   * @param unit "kg/hr", "tonnes/year", etc.
   * @return total CO2 emission rate
   */
  public double getTotalCO2EmissionRate(String unit) {
    checkRun();
    return degasserEmissions.getCO2EmissionRate(unit) + cfuEmissions.getCO2EmissionRate(unit)
        + caissonEmissions.getCO2EmissionRate(unit);
  }

  /**
   * Get total methane emission rate from all stages.
   *
   * @param unit "kg/hr", "tonnes/year", etc.
   * @return total methane emission rate
   */
  public double getTotalMethaneEmissionRate(String unit) {
    checkRun();
    return degasserEmissions.getMethaneEmissionRate(unit) + cfuEmissions.getMethaneEmissionRate(unit)
        + caissonEmissions.getMethaneEmissionRate(unit);
  }

  /**
   * Get total nmVOC emission rate from all stages.
   *
   * @param unit "kg/hr", "tonnes/year", etc.
   * @return total nmVOC emission rate
   */
  public double getTotalNMVOCEmissionRate(String unit) {
    checkRun();
    return degasserEmissions.getNMVOCEmissionRate(unit) + cfuEmissions.getNMVOCEmissionRate(unit)
        + caissonEmissions.getNMVOCEmissionRate(unit);
  }

  /**
   * Get total CO2 equivalents from all stages.
   *
   * @param unit "kg/hr", "tonnes/year", etc.
   * @return total CO2 equivalent emission rate
   */
  public double getTotalCO2Equivalents(String unit) {
    checkRun();
    return degasserEmissions.getCO2Equivalents(unit) + cfuEmissions.getCO2Equivalents(unit)
        + caissonEmissions.getCO2Equivalents(unit);
  }

  /**
   * Get emissions calculator for degasser.
   *
   * @return degasser emissions calculator
   */
  public EmissionsCalculator getDegasserEmissions() {
    return degasserEmissions;
  }

  /**
   * Get emissions calculator for CFU.
   *
   * @return CFU emissions calculator
   */
  public EmissionsCalculator getCFUEmissions() {
    return cfuEmissions;
  }

  /**
   * Get emissions calculator for caisson.
   *
   * @return caisson emissions calculator
   */
  public EmissionsCalculator getCaissonEmissions() {
    return caissonEmissions;
  }

  /**
   * Get the underlying process system.
   *
   * @return process system
   */
  public ProcessSystem getProcessSystem() {
    return process;
  }

  // ============================================================================
  // REPORTING
  // ============================================================================

  /**
   * Generate comprehensive emissions report.
   *
   * @return formatted report string
   */
  public String getEmissionsReport() {
    checkRun();

    StringBuilder sb = new StringBuilder();
    sb.append("╔══════════════════════════════════════════════════════════════╗\n");
    sb.append("║       PRODUCED WATER EMISSIONS REPORT                         ║\n");
    sb.append("║       ").append(String.format("%-56s", name)).append("║\n");
    sb.append("╠══════════════════════════════════════════════════════════════╣\n");

    sb.append("\n  PROCESS CONDITIONS:\n");
    sb.append(String.format("    Water flow rate:    %.1f m³/hr%n", waterFlowRate_kghr / 1000.0));
    sb.append(String.format("    Temperature:        %.1f °C%n", waterTemperature_K - 273.15));
    sb.append(String.format("    Inlet pressure:     %.1f bara%n", inletPressure_bara));
    sb.append(String.format("    Degasser pressure:  %.1f bara%n", degasserPressure_bara));
    sb.append(String.format("    CFU pressure:       %.1f bara%n", cfuPressure_bara));
    sb.append(contactGasPerWater > 0.0
        ? String.format("    Gas contact:        %.6g mol/mol H2O (Soreide-Whitson BN 2026)%n", contactGasPerWater)
        : "    Fixed 5 mol% gas (SRK-CPA), salinity is metadata only\n");
    sb.append(String.format("    Salinity:           %.1f wt%% NaCl%n", salinity_wtpct));
    appendWarnings(sb);

    sb.append("\n  EMISSIONS BY STAGE (kg/hr):\n");
    sb.append("    ─────────────────────────────────────────────────\n");
    sb.append("    Stage        Total Gas    CO2      CH4      nmVOC\n");
    sb.append("    ─────────────────────────────────────────────────\n");

    sb.append(String.format("    Degasser     %8.2f  %8.2f  %7.2f  %7.2f%n", degasserEmissions.getTotalGasRate("kg/hr"),
        degasserEmissions.getCO2EmissionRate("kg/hr"), degasserEmissions.getMethaneEmissionRate("kg/hr"),
        degasserEmissions.getNMVOCEmissionRate("kg/hr")));

    sb.append(String.format("    CFU          %8.2f  %8.2f  %7.2f  %7.2f%n", cfuEmissions.getTotalGasRate("kg/hr"),
        cfuEmissions.getCO2EmissionRate("kg/hr"), cfuEmissions.getMethaneEmissionRate("kg/hr"),
        cfuEmissions.getNMVOCEmissionRate("kg/hr")));

    sb.append(String.format("    Caisson      %8.2f  %8.2f  %7.2f  %7.2f%n", caissonEmissions.getTotalGasRate("kg/hr"),
        caissonEmissions.getCO2EmissionRate("kg/hr"), caissonEmissions.getMethaneEmissionRate("kg/hr"),
        caissonEmissions.getNMVOCEmissionRate("kg/hr")));

    sb.append("    ─────────────────────────────────────────────────\n");

    double totalGas = degasserEmissions.getTotalGasRate("kg/hr") + cfuEmissions.getTotalGasRate("kg/hr")
        + caissonEmissions.getTotalGasRate("kg/hr");

    sb.append(String.format("    TOTAL        %8.2f  %8.2f  %7.2f  %7.2f%n", totalGas, getTotalCO2EmissionRate("kg/hr"),
        getTotalMethaneEmissionRate("kg/hr"), getTotalNMVOCEmissionRate("kg/hr")));

    sb.append("\n  ANNUAL EMISSIONS (tonnes/year, assuming 8760 hrs):\n");
    sb.append(String.format("    CO2:              %.1f tonnes/year%n", getTotalCO2EmissionRate("tonnes/year")));
    sb.append(String.format("    Methane:          %.1f tonnes/year%n", getTotalMethaneEmissionRate("tonnes/year")));
    sb.append(String.format("    nmVOC:            %.1f tonnes/year%n", getTotalNMVOCEmissionRate("tonnes/year")));

    sb.append("\n  CO2 EQUIVALENTS (GWP-100: CH4=28, nmVOC=2.2):\n");
    sb.append(String.format("    Annual CO2eq:     %.1f tonnes CO2eq/year%n", getTotalCO2Equivalents("tonnes/year")));

    // Composition breakdown
    double totalCO2 = getTotalCO2EmissionRate("kg/hr");
    double totalCH4 = getTotalMethaneEmissionRate("kg/hr");
    double totalNMVOC = getTotalNMVOCEmissionRate("kg/hr");
    double total = totalCO2 + totalCH4 + totalNMVOC;

    if (total > 0) {
      sb.append("\n  EMISSION COMPOSITION:\n");
      sb.append(String.format("    CO2:     %.1f%% by mass%n", totalCO2 / total * 100));
      sb.append(String.format("    Methane: %.1f%% by mass%n", totalCH4 / total * 100));
      sb.append(String.format("    nmVOC:   %.1f%% by mass%n", totalNMVOC / total * 100));
    }

    sb.append("\n╚══════════════════════════════════════════════════════════════╝\n");

    return sb.toString();
  }

  /**
   * Generate comparison report between thermodynamic and conventional methods.
   *
   * <p>
   * Shows how the NeqSim thermodynamic calculation compares to the conventional Norwegian handbook method. Highlights
   * CO2 that the conventional method misses.
   * </p>
   *
   * @return formatted comparison report
   */
  public String getMethodComparisonReport() {
    checkRun();

    // Calculate annual volumes
    double annualWaterVolume_m3 = (waterFlowRate_kghr / 1000.0) * 8760.0; // m³/year
    double pressureDrop_bar = inletPressure_bara - caissonPressure_bara;

    // Conventional method calculations
    double convCH4 = conventionalMethaneTonnesPerYear();
    double convNMVOC = EmissionsCalculator.calculateConventionalNMVOC(annualWaterVolume_m3, pressureDrop_bar);
    double convCO2eq = convCH4 * EmissionsCalculator.GWP_METHANE + convNMVOC * EmissionsCalculator.GWP_NMVOC;

    // Thermodynamic method results
    double thermoCO2 = getTotalCO2EmissionRate("tonnes/year");
    double thermoCH4 = getTotalMethaneEmissionRate("tonnes/year");
    double thermoNMVOC = getTotalNMVOCEmissionRate("tonnes/year");
    double thermoCO2eq = getTotalCO2Equivalents("tonnes/year");

    StringBuilder sb = new StringBuilder();
    sb.append("\n╔════════════════════════════════════════════════════════════════╗\n");
    sb.append("║   METHOD COMPARISON: Thermodynamic vs Conventional Handbook     ║\n");
    sb.append("╠════════════════════════════════════════════════════════════════╣\n");

    sb.append("\n  BASIS:\n");
    sb.append(String.format("    Annual water volume:   %.0f m³/year%n", annualWaterVolume_m3));
    sb.append(String.format("    Pressure drop:         %.1f bar%n", pressureDrop_bar));
    sb.append(String.format("    Handbook factors:      f_CH4=%.1f, f_nmVOC=%.1f g/m³/bar%n",
        EmissionsCalculator.HANDBOOK_F_CH4, EmissionsCalculator.HANDBOOK_F_NMVOC));
    appendWarnings(sb);

    sb.append("\n  ANNUAL EMISSIONS (tonnes/year):\n");
    sb.append("    ─────────────────────────────────────────────────────────────\n");
    sb.append("    Component       Thermodynamic     Conventional     Difference\n");
    sb.append("    ─────────────────────────────────────────────────────────────\n");

    sb.append(String.format("    CO2             %10.1f       %10.1f       %+.1f%%%n", thermoCO2, 0.0,
        thermoCO2 > 0 ? 100.0 : 0.0)); // Conv misses CO2
    sb.append(String.format("    Methane (CH4)   %10.1f       %10.1f       %+.1f%%%n", thermoCH4, convCH4,
        convCH4 > 0 ? ((thermoCH4 - convCH4) / convCH4 * 100) : 0.0));
    sb.append(String.format("    nmVOC (C2+)     %10.1f       %10.1f       %+.1f%%%n", thermoNMVOC, convNMVOC,
        convNMVOC > 0 ? ((thermoNMVOC - convNMVOC) / convNMVOC * 100) : 0.0));

    sb.append("    ─────────────────────────────────────────────────────────────\n");
    sb.append(String.format("    CO2 Equivalents %10.1f       %10.1f       %+.1f%%%n", thermoCO2eq, convCO2eq,
        convCO2eq > 0 ? ((thermoCO2eq - convCO2eq) / convCO2eq * 100) : 0.0));

    sb.append("\n  KEY FINDINGS:\n");
    if (thermoCO2 > 0) {
      double co2Fraction = thermoCO2 / (thermoCO2 + thermoCH4 + thermoNMVOC) * 100;
      sb.append(String.format("    • CO2 represents %.0f%% of total gas emissions%n", co2Fraction));
      sb.append("    • Conventional method COMPLETELY MISSES this CO2!\n");
    }

    double co2eqReduction = convCO2eq > 0 ? ((convCO2eq - thermoCO2eq) / convCO2eq * 100) : 0;
    if (co2eqReduction > 0) {
      sb.append(String.format("    • CO2eq reduced by %.0f%% using thermodynamic method%n", co2eqReduction));
    }

    sb.append("\n  REGULATORY NOTE:\n");
    sb.append("    Aktivitetsforskriften §70 reporting requires case-specific\n");
    sb.append("    validation and uncertainty assessment. This screening model\n");
    sb.append("    does not establish regulatory compliance or field accuracy.\n");

    sb.append("\n╚════════════════════════════════════════════════════════════════╝\n");

    return sb.toString();
  }

  /**
   * Appends the same screening warnings to either formatted report.
   *
   * @param report target report
   */
  private void appendWarnings(StringBuilder report) {
    List<String> warnings = getWarnings();
    if (!warnings.isEmpty()) {
      report.append("\n  WARNINGS:\n");
      for (String warning : warnings) {
        report.append("    ").append(warning).append('\n');
      }
    }
  }

  /**
   * Get all results as a map for JSON export.
   *
   * @return map of results
   */
  public Map<String, Object> toMap() {
    checkRun();

    Map<String, Object> data = new HashMap<>();

    // Process conditions
    Map<String, Object> conditions = new HashMap<>();
    conditions.put("name", name);
    conditions.put("waterFlowRate_m3hr", waterFlowRate_kghr / 1000.0);
    conditions.put("temperature_C", waterTemperature_K - 273.15);
    conditions.put("inletPressure_bara", inletPressure_bara);
    conditions.put("degasserPressure_bara", degasserPressure_bara);
    conditions.put("cfuPressure_bara", cfuPressure_bara);
    conditions.put("salinity_wtpct", salinity_wtpct);
    conditions.put("gasLoading", contactGasPerWater > 0.0 ? "equilibrium_BN_2026" : "fixed_5_mol_percent");
    if (contactGasPerWater > 0.0) {
      conditions.put("contactGasMolPerMolWater", contactGasPerWater);
    }
    conditions.put("useTunedKijParameters", useTunedKijParameters);
    data.put("processConditions", conditions);

    // Stage emissions
    data.put("degasserEmissions", degasserEmissions.toMap());
    data.put("cfuEmissions", cfuEmissions.toMap());
    data.put("caissonEmissions", caissonEmissions.toMap());

    // Totals
    Map<String, Object> totals = new HashMap<>();
    totals.put("CO2_kghr", getTotalCO2EmissionRate("kg/hr"));
    totals.put("methane_kghr", getTotalMethaneEmissionRate("kg/hr"));
    totals.put("nmVOC_kghr", getTotalNMVOCEmissionRate("kg/hr"));
    totals.put("CO2_tonnesperyear", getTotalCO2EmissionRate("tonnes/year"));
    totals.put("methane_tonnesperyear", getTotalMethaneEmissionRate("tonnes/year"));
    totals.put("nmVOC_tonnesperyear", getTotalNMVOCEmissionRate("tonnes/year"));
    totals.put("CO2eq_tonnesperyear", getTotalCO2Equivalents("tonnes/year"));
    data.put("totalEmissions", totals);

    // Retain screening diagnostics even when laboratory data were not supplied.
    Map<String, Object> validation = getValidationResults();
    if (validation != null) {
      data.put("validation", validation);
    }

    // Add method comparison
    double annualWaterVolume = (waterFlowRate_kghr / 1000.0) * 8760.0;
    double pressureDrop = inletPressure_bara - caissonPressure_bara;
    data.put("conventionalMethodComparison",
        EmissionsCalculator.calculateConventionalEmissions(annualWaterVolume, pressureDrop));

    return data;
  }

  // ============================================================================
  // PRIVATE HELPERS
  // ============================================================================

  /**
   * Reject unsupported tuning before model construction or execution.
   *
   * @param useTuned requested or deserialized tuning flag
   * @throws UnsupportedOperationException if useTuned is true
   */
  private static void validateTunedInteractionParameters(boolean useTuned) {
    if (useTuned) {
      throw new UnsupportedOperationException("Produced-water interaction tuning has no validated model; "
          + "use setTunedInteractionParameters(false) for the default database model.");
    }
  }

  /**
   * Require an executed model before accessing results.
   *
   * @throws UnsupportedOperationException if a legacy model has tuning enabled
   * @throws IllegalStateException if the model has not run
   */
  private void checkRun() {
    validateTunedInteractionParameters(useTunedKijParameters);
    if (!hasRun) {
      throw new IllegalStateException("Must call run() before getting results");
    }
  }

}
