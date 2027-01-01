package neqsim.process.materials;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import neqsim.process.corrosion.AmmoniaCompatibility;
import neqsim.process.corrosion.ChlorideSCCAssessment;
import neqsim.process.corrosion.DensePhaseCO2Corrosion;
import neqsim.process.corrosion.HydrogenMaterialAssessment;
import neqsim.process.corrosion.NelsonCurveAssessment;
import neqsim.process.corrosion.NorsokM001MaterialSelection;
import neqsim.process.corrosion.NorsokM506CorrosionRate;
import neqsim.process.corrosion.NorsokM506Rev2Assessment;
import neqsim.process.corrosion.OxygenCorrosionAssessment;
import neqsim.process.corrosion.SourServiceAssessment;
import neqsim.process.mechanicaldesign.designstandards.CUIRiskAssessment;
import neqsim.process.mechanicaldesign.designstandards.CUIRiskAssessment.CUIRisk;
import neqsim.process.mechanicaldesign.designstandards.CUIRiskAssessment.InsulationType;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Process-wide materials selection, corrosion, degradation, and integrity review engine.
 *
 * <p>
 * The engine orchestrates NeqSim's existing point calculators into one review workflow for projects and assets. It
 * accepts normalized process/materials-register data, evaluates credible damage mechanisms, checks material
 * compatibility, estimates remaining life when inspection data is available, and returns an auditable JSON-ready
 * report.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class MaterialsReviewEngine {
  /** Input names of the yield strength in MPa. */
  private static final String[] YIELD_STRENGTH_KEYS = {"smysMPa", "yield_strength_MPa", "SMYS_MPa"};

  /** Yield strength in MPa when neither the input nor the grade gives one. */
  private static final double ASSUMED_YIELD_STRENGTH = 450.0;

  /** Ammonia above this content is treated as anhydrous when the service does not say, in wt%. */
  private static final double ANHYDROUS_AMMONIA_WT_PERCENT = 95.0;

  /** Standard atmospheric pressure in bar, used to convert gauge pressure to absolute pressure. */
  private static final double ATMOSPHERIC_PRESSURE_BAR = 1.01325;

  /** pH used when none is given and it can not be estimated because the service has no CO2. */
  private static final double ASSUMED_PH = 6.5;

  /** CO2 mole fraction below which the service is treated as free of CO2. */
  private static final double NEGLIGIBLE_CO2 = 1.0e-8;

  /** Input names for the temperature in degrees Celsius. */
  private static final String[] TEMPERATURE_KEYS = {"temperature_C", "operatingTemperatureC", "tempC"};

  /** Input names for the absolute pressure in bara. */
  private static final String[] PRESSURE_BARA_KEYS = {"pressure_bara", "operatingPressureBara", "pressureBar"};

  /** Input names for the gauge pressure in barg. */
  private static final String[] PRESSURE_BARG_KEYS = {"pressure_barg", "operatingPressureBarg"};

  /** Input names for the water pH. */
  private static final String[] PH_KEYS = {"pH", "ph", "aqueous_pH", "aqueousPH"};

  /** Input names for the CO2 mole fraction. */
  private static final String[] CO2_KEYS = {"co2_mole_fraction", "CO2", "co2", "co2MoleFraction"};

  /** Input names for the H2S mole fraction. */
  private static final String[] H2S_KEYS = {"h2s_mole_fraction", "H2S", "h2s", "h2sMoleFraction"};

  /** Input names for the hydrogen mole fraction. */
  private static final String[] H2_KEYS = {"h2_mole_fraction", "hydrogen_mole_fraction", "H2", "hydrogen",
      "h2MoleFraction"};

  /** Explicit hydrogen partial pressure in absolute bar. */
  private static final String H2_PARTIAL_PRESSURE = "hydrogen_partial_pressure_bara";

  /** Existing hydrogen screening activation boundary, in bar absolute. */
  private static final double H2_SCREENING_PRESSURE = 0.1;

  /**
   * Additional service inputs read by the mechanism-specific checks. Keep conditional inputs recognized even when the
   * mechanism is not applicable to the current item. The extracted water mole fraction is trace data; free_water
   * controls the wet corrosion assessment.
   */
  private static final Set<String> MECHANISM_SERVICE_KEYS = Set.of("design_temperature_C", "designTemperatureC",
      "max_design_temperature_C", "maxDesignTemperatureC", "design_life_years", "designLifeYears", "chloride_mg_per_l",
      "chloride_mg_L", "chloride_mg_l", "chloride_mg_per_L", "chlorideMgL", "chlorideConcentrationMgL", "free_water",
      "freeWater", "materialType", "water_mole_fraction", "bicarbonate_mg_per_l", "bicarbonateMgL",
      "ionic_strength_mol_per_l", "ionicStrengthMolL", "flow_velocity_m_per_s", "flowVelocityMS", "velocityMS",
      "pipe_diameter_m", "pipeDiameterM", "liquid_density_kg_per_m3", "liquidDensityKgM3", "liquid_viscosity_pa_s",
      "liquidViscosityPas", "hardness_HRC", "hardnessHRC", "pwht", "pwhtApplied", "elemental_sulfur", "stress_ratio",
      "stressRatio", "dissolved_o2_ppb", "dissolvedO2Ppb", "oxygenPpb", "oxygen_present", "oxygen_scavenger",
      "deaeration", "system_type", "water_ppmv", "waterContentPpmv", "o2_ppmv", "o2ContentPpmv", "so2_ppmv",
      "so2ContentPpmv", "nox_ppmv", "noxContentPpmv", "n2_mole_fraction", "N2", "ar_mole_fraction", "Ar",
      "nominal_wall_thickness_mm", "wallThicknessMm", "cyclic_service", "nh3_wt_percent", "nh3ConcentrationWtPct",
      "ammonia_wt_percent", "anhydrous", "water_wt_percent", "waterContentWtPct", "o2_inhibitor_wt_percent",
      "o2InhibitorWtPct", "dissolved_o2_ppm", "dissolvedO2Ppm", "insulated", "insulation_type", "insulationType",
      "coating_age_years", "coatingAgeYears", "marine_environment", "marineEnvironment", "sand_mg_per_l", "sandMgL",
      "stagnant", "dissimilar_metals", "coupled_material", "vibration", "originalThicknessMm", "nominalWallThicknessMm",
      "current_wall_thickness_mm", "currentThicknessMm", "minimum_required_thickness_mm", "minimumRequiredThicknessMm",
      "corrosion_rate_mm_per_year", "measuredCorrosionRateMmYr");

  /** Input names for the inhibitor efficiency as a fraction. */
  private static final String[] INHIBITOR_KEYS = {"inhibitor_efficiency", "inhibitorEfficiency"};

  /** Input names for the glycol weight fraction. */
  private static final String[] GLYCOL_KEYS = {"glycol_weight_fraction", "glycolWeightFraction"};

  /** All recognized service keys, including aliases used by the existing numeric input checks. */
  private static final Set<String> KNOWN_SERVICE_KEYS = knownServiceKeys();

  /**
   * Names of stainless steels, nickel alloys, titanium and copper-nickel. The chromium grades must not match low-alloy
   * steels such as 2.25Cr-1Mo, 13CrMo4-5 and 25CrMo4, which corrode like carbon steel in CO2 service.
   */
  private static final Pattern CORROSION_RESISTANT_ALLOY = Pattern
      .compile("stainless|duplex|inconel|incoloy|hastelloy|monel|titanium|cupro|cu-?ni|smo|\\b6mo\\b|\\bs?dss\\b"
          + "|(?<![0-9.])(13|15|17|22|25)\\s?-?cr(?!-?mo)|(?<![0-9])(304|316|317|321|347|904)(?![0-9])"
          + "|alloy\\s?(28|625|718|825|c-?276)|\\b(s3[0-9]{4}|s4[0-9]{4}|n0[0-9]{4}|n10276)\\b");

  /** Names of carbon steel, which decide when an alloy is mentioned as well. */
  private static final Pattern CARBON_STEEL = Pattern.compile("carbon\\s?steel|\\bcs\\b|\\bltcs\\b|\\bx[4-8][0-9]\\b");

  /** Words that tell that the alloy is the wetted surface of a carbon steel part. */
  private static final Pattern ALLOY_SURFACE = Pattern.compile("clad|lined|liner|overlay");

  /** Default constructor. */
  public MaterialsReviewEngine() {
  }

  /**
   * Evaluates a normalized materials review input.
   *
   * @param input normalized review input
   * @return materials review report
   * @throws IllegalArgumentException if an item has a service value that is not a number or not possible, such as a
   * temperature below absolute zero. The message names every such value.
   */
  public MaterialsReviewReport evaluate(MaterialsReviewInput input) {
    MaterialsReviewInput effectiveInput = input == null ? new MaterialsReviewInput() : input;
    refuseImpossibleValues(effectiveInput);
    MaterialsReviewReport report = new MaterialsReviewReport();
    report.setProjectName(effectiveInput.getProjectName());
    report.addLimitation("Screening-level review. Final material selection and integrity decisions "
        + "require discipline engineer approval and project-specific TR/STID evidence.");
    report.addLimitation("STID and technical database records are consumed as normalized JSON; "
        + "database retrieval and document OCR are handled outside the Java core.");
    for (MaterialReviewItem item : effectiveInput.getItems()) {
      MaterialReviewResult result = evaluateItem(item, effectiveInput.getDesignLifeYears());
      result.finalizeVerdict();
      report.addResult(result);
    }
    report.finalizeVerdict();
    return report;
  }

  /**
   * Extracts process conditions from a process system, overlays material-register data, and evaluates the result.
   *
   * @param process process system supplying temperatures, pressures, and stream compositions
   * @param input optional material register and defaults to overlay by tag
   * @return materials review report
   */
  public MaterialsReviewReport evaluate(ProcessSystem process, MaterialsReviewInput input) {
    MaterialsReviewInput processInput = MaterialsReviewInput.fromProcessSystem(process);
    processInput.mergeFrom(input);
    return evaluate(processInput);
  }

  /**
   * Evaluates one item.
   *
   * @param item material review item
   * @param defaultDesignLifeYears default design life in years
   * @return item review result
   */
  private MaterialReviewResult evaluateItem(MaterialReviewItem item, double defaultDesignLifeYears) {
    MaterialReviewResult result = new MaterialReviewResult(item);
    MaterialServiceEnvelope service = item.getServiceEnvelope();
    double temperatureC = value(service, 25.0, TEMPERATURE_KEYS);
    double designTemperatureC = value(service, temperatureC, "design_temperature_C", "designTemperatureC",
        "maxDesignTemperatureC");
    double pressureBara = pressureBara(service);
    double designLifeYears = value(service, defaultDesignLifeYears, "design_life_years", "designLifeYears");
    double co2MoleFraction = fractionValue(service, CO2_KEYS);
    double h2sMoleFraction = fractionValue(service, H2S_KEYS);
    // API 941 uses absolute hydrogen partial pressure. If provided, it is authoritative after input validation;
    // normalize the fraction from the same total pressure for the other mechanisms.
    double h2PartialPressure = value(service, pressureBara * fractionValue(service, H2_KEYS), H2_PARTIAL_PRESSURE);
    double h2MoleFraction = service.has(H2_PARTIAL_PRESSURE) ? h2PartialPressure / pressureBara
        : fractionValue(service, H2_KEYS);
    double chlorideMgL = value(service, 0.0, "chloride_mg_per_l", "chloride_mg_L", "chloride_mg_l", "chloride_mg_per_L",
        "chlorideMgL", "chlorideConcentrationMgL");
    boolean freeWater = service.getBoolean("free_water", service.getBoolean("freeWater", false));
    String material = item.getExistingMaterial().isEmpty() ? service.getString("materialType", "Carbon Steel")
        : item.getExistingMaterial();

    reportInputCoverage(service, result, h2PartialPressure);
    NorsokM506Rev2Assessment co2Corrosion = assessCo2Corrosion(service, temperatureC, pressureBara, co2MoleFraction,
        chlorideMgL);
    boolean wetCO2 = freeWater && co2MoleFraction > NEGLIGIBLE_CO2;
    double pH = wetCO2 ? co2Corrosion.getInSituPH() : value(service, ASSUMED_PH, PH_KEYS);
    // Dry steel does not corrode in CO2, so the wet rate must not reach the corrosion allowance or the remaining life.
    double wetCarbonSteelRate = freeWater ? co2Corrosion.getRateMmPerYear() : 0.0;
    boolean alloySurface = isCorrosionResistantAlloy(material);

    reportCo2Corrosion(service, result, co2Corrosion, pressureBara * co2MoleFraction, pressureBara * h2sMoleFraction,
        freeWater, alloySurface);
    runMaterialSelection(service, result, co2Corrosion, wetCarbonSteelRate, pressureBara * co2MoleFraction,
        pressureBara * h2sMoleFraction, designTemperatureC, designLifeYears, chlorideMgL, pH, freeWater,
        h2PartialPressure);
    runSourService(service, result, material, temperatureC, pressureBara, co2MoleFraction, h2sMoleFraction, chlorideMgL,
        pH, freeWater);
    runChlorideScc(service, result, material, temperatureC, chlorideMgL, pH);
    runOxygenCorrosion(service, result, material, temperatureC, chlorideMgL);
    runDenseCo2(service, result, material, temperatureC, pressureBara, co2MoleFraction, h2sMoleFraction,
        h2MoleFraction);
    runHydrogen(service, result, material, temperatureC, pressureBara, h2PartialPressure, h2sMoleFraction, chlorideMgL,
        freeWater, designLifeYears);
    runNelsonCurve(result, material, temperatureC, h2PartialPressure);
    runAmmonia(service, result, material, temperatureC, pressureBara);
    runCui(service, result, material, temperatureC);
    runScreeningMechanisms(service, result, material, temperatureC, chlorideMgL, freeWater);
    runIntegrityLife(service, result, alloySurface ? 0.0 : wetCarbonSteelRate);
    result.setConfidence(calculateConfidence(item));
    return result;
  }

  /**
   * Refuses service values that are not numbers or not possible. All items are checked before anything is calculated,
   * so that one message names every value to correct.
   *
   * @param input normalized review input
   * @throws IllegalArgumentException if at least one value is refused
   */
  private void refuseImpossibleValues(MaterialsReviewInput input) {
    List<String> problems = new ArrayList<String>();
    for (MaterialReviewItem item : input.getItems()) {
      collectOutside(problems, item, Math.nextUp(-273.15), Double.MAX_VALUE, TEMPERATURE_KEYS);
      collectOutside(problems, item, Double.MIN_VALUE, Double.MAX_VALUE, PRESSURE_BARA_KEYS);
      collectOutside(problems, item, Math.nextUp(-ATMOSPHERIC_PRESSURE_BAR), Double.MAX_VALUE, PRESSURE_BARG_KEYS);
      collectOutside(problems, item, Double.MIN_VALUE, 14.0, PH_KEYS);
      // Mole fractions above 1 are read as mole percent.
      collectOutside(problems, item, 0.0, 100.0, CO2_KEYS);
      collectOutside(problems, item, 0.0, 100.0, H2S_KEYS);
      collectOutside(problems, item, 0.0, 100.0, H2_KEYS);
      validateHydrogenInputs(problems, item);
      // An efficiency given in percent would otherwise be read as a perfect inhibitor and remove all corrosion.
      collectOutside(problems, item, 0.0, 1.0, INHIBITOR_KEYS);
      collectOutside(problems, item, 0.0, 1.0, GLYCOL_KEYS);
    }
    if (!problems.isEmpty()) {
      throw new IllegalArgumentException("Service values that are not possible: " + String.join("; ", problems));
    }
  }

  /**
   * Validates redundant hydrogen inputs before using the explicit pressure. Conflicting aliases must not silently
   * override an exposure; the tolerance only accommodates floating-point conversion between pressure and fraction.
   *
   * @param problems collected invalid input messages
   * @param item review item
   */
  private void validateHydrogenInputs(List<String> problems, MaterialReviewItem item) {
    MaterialServiceEnvelope service = item.getServiceEnvelope();
    String tag = item.getTag().isEmpty() ? "item without tag" : item.getTag();
    double totalPressure = pressureBara(service);
    collectOutside(problems, item, 0.0, totalPressure, H2_PARTIAL_PRESSURE);
    boolean hasPartial = service.has(H2_PARTIAL_PRESSURE);
    if (hasPartial && !hasAny(service, PRESSURE_BARA_KEYS) && !hasAny(service, PRESSURE_BARG_KEYS)) {
      problems.add(tag + ": " + H2_PARTIAL_PRESSURE + " requires total pressure_bara or pressure_barg");
      return;
    }
    double reference = hasPartial ? service.getDouble(H2_PARTIAL_PRESSURE, Double.NaN) / totalPressure
        : fractionValue(service, H2_KEYS);
    for (String key : H2_KEYS) {
      if (service.has(key) && Math.abs(fractionValue(service, key) - reference) > 1.0e-8) {
        problems.add(tag + ": " + key + " conflicts with the supplied hydrogen fraction or " + H2_PARTIAL_PRESSURE);
      }
    }
  }

  /**
   * Reports unrecognized service keys and missing conditions for hydrogen screening without dropping the raw register.
   *
   * @param service service envelope
   * @param result item review result
   * @param h2PartialPressure hydrogen partial pressure in absolute bar
   */
  private void reportInputCoverage(MaterialServiceEnvelope service, MaterialReviewResult result,
      double h2PartialPressure) {
    List<String> unknown = new ArrayList<>();
    List<String> warnings = new ArrayList<>();
    for (String key : service.getValues().keySet()) {
      if (!KNOWN_SERVICE_KEYS.contains(key)) {
        unknown.add(key);
        warnings.add("Unrecognized service input '" + key + "' was not used by a materials review check.");
      }
    }
    if (h2PartialPressure > H2_SCREENING_PRESSURE || fractionValue(service, H2_KEYS) > 0.0) {
      if (!hasAny(service, TEMPERATURE_KEYS)) {
        warnings.add("Hydrogen screening used the default temperature of 25 C; give temperature_C.");
      }
      if (!hasAny(service, PRESSURE_BARA_KEYS) && !hasAny(service, PRESSURE_BARG_KEYS)) {
        warnings.add("Hydrogen screening used atmospheric total pressure; give pressure_bara or pressure_barg.");
      }
    }
    if (!warnings.isEmpty()) {
      result.addAssessment(DamageMechanismAssessment
          .warning("Service input coverage", "NeqSim screening", "MEDIUM", String.join(" ", warnings),
              "Correct service keys or store trace-only data as item metadata; confirm the "
                  + "operating envelope before using the review.")
          .addDetail("unknownServiceKeys", unknown).addDetail(DamageMechanismAssessment.WARNINGS_DETAIL, warnings));
    }
  }

  /**
   * Builds the vocabulary of the service envelope once, independently of mechanism activation.
   *
   * @return immutable set of recognized names
   */
  private static Set<String> knownServiceKeys() {
    Set<String> keys = new HashSet<>(MECHANISM_SERVICE_KEYS);
    keys.add(H2_PARTIAL_PRESSURE);
    for (String[] aliases : new String[][] {TEMPERATURE_KEYS, PRESSURE_BARA_KEYS, PRESSURE_BARG_KEYS, PH_KEYS, CO2_KEYS,
        H2S_KEYS, H2_KEYS, YIELD_STRENGTH_KEYS, INHIBITOR_KEYS, GLYCOL_KEYS}) {
      keys.addAll(Arrays.asList(aliases));
    }
    return Collections.unmodifiableSet(keys);
  }

  /**
   * Adds a message for each supplied value that is not a number or is outside an inclusive range.
   *
   * @param problems messages collected so far
   * @param item review item
   * @param minimum lowest possible value
   * @param maximum highest possible value
   * @param keys input names to check
   */
  private void collectOutside(List<String> problems, MaterialReviewItem item, double minimum, double maximum,
      String... keys) {
    MaterialServiceEnvelope service = item.getServiceEnvelope();
    for (String key : keys) {
      if (service.has(key)) {
        double value = service.getDouble(key, Double.NaN);
        if (!(value >= minimum && value <= maximum)) {
          problems.add(
              (item.getTag().isEmpty() ? "item without tag" : item.getTag()) + ": " + key + " = " + service.get(key));
        }
      }
    }
  }

  /**
   * Reads the pressure and converts gauge pressure to absolute pressure.
   *
   * @param service service envelope
   * @return pressure in bara, atmospheric if none is given
   */
  private double pressureBara(MaterialServiceEnvelope service) {
    if (hasAny(service, PRESSURE_BARA_KEYS)) {
      return value(service, ATMOSPHERIC_PRESSURE_BAR, PRESSURE_BARA_KEYS);
    }
    return value(service, 0.0, PRESSURE_BARG_KEYS) + ATMOSPHERIC_PRESSURE_BAR;
  }

  /**
   * Calculates the CO2 corrosion rate of water-wet carbon steel in the service.
   *
   * @param service service envelope
   * @param temperatureC operating temperature in Celsius
   * @param pressureBara operating pressure in bara
   * @param co2MoleFraction CO2 mole fraction
   * @param chlorideMgL chloride concentration in mg/L
   * @return corrosion rate with model name, pH and warnings
   */
  private NorsokM506Rev2Assessment assessCo2Corrosion(MaterialServiceEnvelope service, double temperatureC,
      double pressureBara, double co2MoleFraction, double chlorideMgL) {
    NorsokM506CorrosionRate corrosion = new NorsokM506CorrosionRate(temperatureC, pressureBara,
        co2MoleFraction > NEGLIGIBLE_CO2 ? co2MoleFraction : 0.0);
    corrosion.setActualPH(value(service, -1.0, PH_KEYS));
    corrosion.setBicarbonateConcentrationMgL(value(service, 0.0, "bicarbonate_mg_per_l", "bicarbonateMgL"));
    corrosion.setIonicStrengthMolL(
        value(service, Math.max(0.0, chlorideMgL / 35450.0), "ionic_strength_mol_per_l", "ionicStrengthMolL"));
    corrosion.setFlowVelocityMs(value(service, 1.0, "flow_velocity_m_per_s", "flowVelocityMS", "velocityMS"));
    corrosion.setPipeDiameterM(value(service, 0.1, "pipe_diameter_m", "pipeDiameterM"));
    corrosion.setLiquidDensityKgM3(value(service, 1000.0, "liquid_density_kg_per_m3", "liquidDensityKgM3"));
    corrosion.setLiquidViscosityPas(value(service, 0.001, "liquid_viscosity_pa_s", "liquidViscosityPas"));
    corrosion.setInhibitorEfficiency(value(service, 0.0, INHIBITOR_KEYS));
    corrosion.setGlycolWeightFraction(value(service, 0.0, GLYCOL_KEYS));
    return corrosion.assessRev2();
  }

  /**
   * Adds the CO2 corrosion finding of one item.
   *
   * <p>
   * The rate is a carbon steel rate. It decides the status only when the wetted surface is carbon or low-alloy steel.
   * For a corrosion resistant alloy it is reported as information about the service.
   * </p>
   *
   * @param service service envelope
   * @param result item result
   * @param corrosion carbon steel corrosion rate in the service
   * @param co2PartialPressureBar CO2 partial pressure in bar
   * @param h2sPartialPressureBar H2S partial pressure in bar
   * @param freeWater true when free water is present
   * @param alloySurface true when the wetted surface is a corrosion resistant alloy
   */
  private void reportCo2Corrosion(MaterialServiceEnvelope service, MaterialReviewResult result,
      NorsokM506Rev2Assessment corrosion, double co2PartialPressureBar, double h2sPartialPressureBar, boolean freeWater,
      boolean alloySurface) {
    boolean hasCO2 = corrosion.getCO2FugacityBar() > 0.0;
    double rate = corrosion.getRateMmPerYear();
    if (!freeWater) {
      result.addAssessment(hasCO2
          ? DamageMechanismAssessment
              .pass("CO2 corrosion", "NORSOK M-506",
                  "CO2 is present but free water was not indicated in the supplied service envelope.",
                  "Confirm dry operation and water dew-point margin in the technical database.")
              .addDetail("co2PartialPressure_bar", co2PartialPressureBar).addDetail("calculatedRate_mm_per_year", rate)
              .addDetail("calculatedRateBasis", "carbon steel if free water is present")
          : DamageMechanismAssessment.info("CO2 corrosion", "NORSOK M-506",
              "No CO2/free-water corrosion driver was identified.", "No CO2 corrosion action from the supplied data."));
      return;
    }
    List<String> warnings = inputWarnings(service, hasCO2, h2sPartialPressureBar);
    warnings.addAll(corrosion.getWarnings());
    String severity = alloySurface ? "LOW" : normalizeSeverity(corrosion.getSeverity());
    String status = alloySurface ? "INFO" : co2CorrosionStatus(severity, !warnings.isEmpty());
    String message = alloySurface
        ? "The wetted surface is a corrosion resistant alloy. Carbon steel would corrode " + round(rate)
            + " mm/year in this service."
        : "Predicted CO2 corrosion rate is " + round(rate) + " mm/year.";
    DamageMechanismAssessment assessment = new DamageMechanismAssessment("CO2 corrosion",
        corrosion.isInsideStandardRange() ? "NORSOK M-506" : "NeqSim screening", status, severity, message,
        co2CorrosionAdvice(rate, alloySurface));
    assessment.addDetail(alloySurface ? "carbonSteelRate_mm_per_year" : "corrosionRate_mm_per_year", rate);
    assessment.addDetail("rateModel", corrosion.getRateModel());
    assessment.addDetail("unmitigatedRate_mm_per_year", corrosion.getUnmitigatedRateMmPerYear());
    assessment.addDetail("inhibitorFactor", corrosion.getInhibitorFactor());
    assessment.addDetail("glycolFactor", corrosion.getGlycolFactor());
    assessment.addDetail("co2Fugacity_bar", corrosion.getCO2FugacityBar());
    assessment.addDetail("co2PartialPressure_bar", co2PartialPressureBar);
    assessment.addDetail("h2sPartialPressure_bar", h2sPartialPressureBar);
    assessment.addDetail("wallShearStress_Pa", corrosion.getWallShearStressPa());
    if (hasCO2) {
      assessment.addDetail("effectivePH", corrosion.getInSituPH());
      assessment.addDetail("pHBasis", corrosion.getPHBasis());
    } else {
      assessment.addDetail("effectivePH", value(service, ASSUMED_PH, PH_KEYS));
      assessment.addDetail("pHBasis",
          hasAny(service, PH_KEYS) ? NorsokM506Rev2Assessment.PH_SUPPLIED : "assumed, no pH and no CO2 given");
    }
    assessment.addDetail("sourSeverity", sourSeverity(h2sPartialPressureBar));
    if (!warnings.isEmpty()) {
      assessment.addDetail(DamageMechanismAssessment.WARNINGS_DETAIL, warnings);
    }
    result.addAssessment(assessment);
  }

  /**
   * Lists the defaults that decide the corrosion result when the input is missing.
   *
   * @param service service envelope
   * @param hasCO2 true when the service has CO2
   * @param h2sPartialPressureBar H2S partial pressure in bar
   * @return modifiable list of warnings, empty if the input is complete
   */
  private List<String> inputWarnings(MaterialServiceEnvelope service, boolean hasCO2, double h2sPartialPressureBar) {
    List<String> warnings = new ArrayList<String>();
    if (hasCO2 && !hasAny(service, TEMPERATURE_KEYS)) {
      warnings.add("No temperature was given. 25 C was used.");
    }
    if (hasCO2 && !hasAny(service, PRESSURE_BARA_KEYS) && !hasAny(service, PRESSURE_BARG_KEYS)) {
      warnings.add("No pressure was given. Atmospheric pressure was used.");
    }
    if (!hasCO2 && h2sPartialPressureBar > 0.0 && !hasAny(service, PH_KEYS)) {
      warnings.add("No water pH was given. pH " + ASSUMED_PH + " was assumed. H2S can make the water more acidic.");
    }
    return warnings;
  }

  /**
   * Gives the status of a carbon steel rate. A rate with a warning behind it never passes without comment.
   *
   * @param severity normalized severity of the rate
   * @param hasWarnings true when the input or the range of the model needs attention
   * @return PASS, WARNING or FAIL
   */
  private String co2CorrosionStatus(String severity, boolean hasWarnings) {
    if ("LOW".equals(severity)) {
      return hasWarnings ? "WARNING" : "PASS";
    }
    return "MEDIUM".equals(severity) ? "WARNING" : "FAIL";
  }

  /**
   * Gives the advice that follows from the carbon steel rate.
   *
   * @param rateMmPerYear carbon steel rate in mm/year
   * @param alloySurface true when the wetted surface is a corrosion resistant alloy
   * @return recommendation text
   */
  private String co2CorrosionAdvice(double rateMmPerYear, boolean alloySurface) {
    if (alloySurface) {
      return "Check the temperature, chloride, H2S and pH limits of the alloy.";
    }
    return rateMmPerYear > 1.0
        ? "Consider corrosion-resistant alloy, cladding, inhibitor availability, or increased corrosion allowance."
        : "Track corrosion allowance and confirm inhibition/water handling assumptions.";
  }

  /**
   * Classifies the H2S partial pressure with the limits of the CO2 corrosion model.
   *
   * @param h2sPartialPressureBar H2S partial pressure in bar
   * @return sour severity text
   */
  private String sourSeverity(double h2sPartialPressureBar) {
    NorsokM506CorrosionRate classifier = new NorsokM506CorrosionRate();
    classifier.setTotalPressureBara(1.0);
    classifier.setH2SMoleFraction(h2sPartialPressureBar);
    return classifier.getSourSeverityClassification();
  }

  /**
   * Runs NORSOK M-001 material selection and stores the recommendation.
   *
   * @param service service envelope
   * @param result item result
   * @param co2Corrosion carbon steel corrosion rate in the service
   * @param carbonSteelRate rate for the selection in mm/year, zero without free water
   * @param co2PartialPressureBar CO2 partial pressure in bar
   * @param h2sPartialPressureBar H2S partial pressure in bar
   * @param designTemperatureC design temperature in Celsius
   * @param designLifeYears design life in years
   * @param chlorideMgL chloride concentration in mg/L
   * @param pH aqueous pH
   * @param freeWater true when free water is present
   * @param h2PartialPressure hydrogen partial pressure in absolute bar
   */
  private void runMaterialSelection(MaterialServiceEnvelope service, MaterialReviewResult result,
      NorsokM506Rev2Assessment co2Corrosion, double carbonSteelRate, double co2PartialPressureBar,
      double h2sPartialPressureBar, double designTemperatureC, double designLifeYears, double chlorideMgL, double pH,
      boolean freeWater, double h2PartialPressure) {
    NorsokM001MaterialSelection selection = new NorsokM001MaterialSelection();
    selection.setCO2CorrosionRateMmyr(carbonSteelRate);
    selection.setH2SPartialPressureBar(h2sPartialPressureBar);
    selection.setDesignTemperatureC(designTemperatureC);
    selection.setMaxDesignTemperatureC(
        value(service, designTemperatureC, "max_design_temperature_C", "maxDesignTemperatureC"));
    selection.setChlorideConcentrationMgL(chlorideMgL);
    selection.setDesignLifeYears(designLifeYears);
    selection.setAqueousPH(pH);
    selection.setCO2PartialPressureBar(co2PartialPressureBar);
    selection.setFreeWaterPresent(freeWater);
    selection.evaluate();
    MaterialRecommendation recommendation = new MaterialRecommendation();
    boolean hydrogenService = h2PartialPressure > H2_SCREENING_PRESSURE;
    recommendation.setRecommendedMaterial(hydrogenService ? "NOT_ASSESSED" : selection.getRecommendedMaterial());
    recommendation.setRecommendedCorrosionAllowanceMm(selection.getRecommendedCorrosionAllowanceMm());
    recommendation.setRationale("NORSOK M-001 service category " + selection.getServiceCategory() + ", sour class "
        + selection.getSourClassification() + ", chloride SCC risk " + selection.getChlorideSCCRisk() + "."
        + " This is a corrosion-only screening selection, not a hydrogen compatibility assessment.");
    if (hydrogenService) {
      recommendation.addAction("No consolidated material selected for hydrogen service. Check the separate hydrogen "
          + "and high-temperature hydrogen attack findings and qualify the material and design envelope.");
    } else {
      for (String alternative : selection.getAlternativeMaterials()) {
        recommendation.addAlternativeMaterial(alternative);
      }
    }
    for (String note : selection.getNotes()) {
      recommendation.addAction(note);
    }
    recommendation.addStandard("NORSOK M-001");
    if (co2Corrosion.isInsideStandardRange()) {
      recommendation.addStandard("NORSOK M-506");
    }
    result.setRecommendation(recommendation);
    String scope = "NORSOK M-001 corrosion screening only; hydrogen compatibility is not part of this selection.";
    String message = hydrogenService
        ? "No consolidated material recommended for hydrogen service. Corrosion-only candidate: "
            + selection.getRecommendedMaterial() + "."
        : "Recommended material: " + selection.getRecommendedMaterial() + ", corrosion allowance "
            + round(selection.getRecommendedCorrosionAllowanceMm()) + " mm.";
    DamageMechanismAssessment finding = hydrogenService
        ? DamageMechanismAssessment.warning("Material selection", "NORSOK M-001", "MEDIUM", message,
            "Verify hydrogen material compatibility and the operating/design envelope before selecting a grade.")
        : DamageMechanismAssessment.info("Material selection", "NORSOK M-001", message,
            "Verify selected MDS/material class against project TR and procurement constraints.");
    if (hydrogenService) {
      finding.addDetail(DamageMechanismAssessment.WARNINGS_DETAIL, Collections.singletonList(message));
    }
    result.addAssessment(finding.addDetail("serviceCategory", selection.getServiceCategory())
        .addDetail("selectionScope", scope).addDetail("recommendedMaterial", recommendation.getRecommendedMaterial())
        .addDetail("corrosionScreeningMaterial", selection.getRecommendedMaterial())
        .addDetail("recommendedCorrosionAllowance_mm", selection.getRecommendedCorrosionAllowanceMm()));
  }

  /**
   * Runs sour-service assessment.
   *
   * @param service service envelope
   * @param result item result
   * @param material material grade/type
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @param co2MoleFraction CO2 mole fraction
   * @param h2sMoleFraction H2S mole fraction
   * @param chlorideMgL chloride concentration in mg/L
   * @param pH aqueous pH
   * @param freeWater true when free water is present
   */
  private void runSourService(MaterialServiceEnvelope service, MaterialReviewResult result, String material,
      double temperatureC, double pressureBara, double co2MoleFraction, double h2sMoleFraction, double chlorideMgL,
      double pH, boolean freeWater) {
    double h2sPartialPressureBar = pressureBara * h2sMoleFraction;
    if (h2sPartialPressureBar <= 0.0003 && !freeWater) {
      result.addAssessment(DamageMechanismAssessment.info("Sour service", "ISO 15156 / NACE MR0175",
          "No sour-service driver was identified from the supplied H2S/free-water data.",
          "Confirm H2S units and free-water flag in the source register."));
      return;
    }
    SourServiceAssessment sour = new SourServiceAssessment();
    sour.setH2SPartialPressureBar(h2sPartialPressureBar);
    sour.setTotalPressureBar(pressureBara);
    sour.setCO2PartialPressureBar(pressureBara * co2MoleFraction);
    sour.setInSituPH(pH);
    sour.setTemperatureC(temperatureC);
    sour.setChlorideConcentrationMgL(chlorideMgL);
    sour.setMaterialGrade(material);
    sour.setYieldStrengthMPa(findYieldStrength(service, material));
    sour.setHardnessHRC(value(service, 22.0, "hardness_HRC", "hardnessHRC"));
    sour.setPWHTApplied(service.getBoolean("pwht", service.getBoolean("pwhtApplied", false)));
    sour.setFreeWaterPresent(freeWater);
    sour.setElementalSulfurPresent(service.getBoolean("elemental_sulfur", false));
    sour.evaluate();
    boolean acceptable = sour.isSSCAcceptable() && sour.isHICAcceptable() && sour.isSOHICAcceptable();
    String severity = normalizeSeverity(sour.getOverallRiskLevel());
    DamageMechanismAssessment assessment = !sour.isSSCEvaluated()
        ? new DamageMechanismAssessment("Sour service", "ISO 15156 / NACE MR0175", "WARNING", severity,
            "Sour service is not evaluated: no H2S limit is available for " + material + ".",
            "Check the material against the tables of ISO 15156-3.")
        : acceptable
            ? DamageMechanismAssessment.pass("Sour service", "ISO 15156 / NACE MR0175",
                "Sour-service check is acceptable with overall risk " + sour.getOverallRiskLevel() + ".",
                "Maintain hardness, PWHT, and material certificate controls.")
            : DamageMechanismAssessment.fail("Sour service", "ISO 15156 / NACE MR0175", severity,
                "Sour-service check is not acceptable with overall risk " + sour.getOverallRiskLevel() + ".",
                "Upgrade material or revise hardness/PWHT limits according to ISO 15156/NACE MR0175.");
    assessment.addDetail("h2sPartialPressure_bar", h2sPartialPressureBar);
    assessment.addDetail("sourRegion", sour.getSourRegion());
    assessment.addDetail("sscRisk", sour.getSSCRiskLevel());
    assessment.addDetail("hicRisk", sour.getHICRiskLevel());
    assessment.addDetail("recommendedMaterial", sour.getRecommendedMaterial());
    result.addAssessment(assessment);
  }

  /**
   * Runs chloride SCC assessment.
   *
   * @param service service envelope
   * @param result item result
   * @param material material grade/type
   * @param temperatureC temperature in Celsius
   * @param chlorideMgL chloride concentration in mg/L
   * @param pH aqueous pH
   */
  private void runChlorideScc(MaterialServiceEnvelope service, MaterialReviewResult result, String material,
      double temperatureC, double chlorideMgL, double pH) {
    if (chlorideMgL <= 0.0 && !looksStainless(material)) {
      return;
    }
    ChlorideSCCAssessment scc = new ChlorideSCCAssessment();
    scc.setTemperatureC(temperatureC);
    scc.setChlorideConcentrationMgL(chlorideMgL);
    scc.setMaterialType(material);
    scc.setStressRatio(value(service, 0.7, "stress_ratio", "stressRatio"));
    scc.setOxygenPresent(value(service, 0.0, "dissolved_o2_ppb", "dissolvedO2Ppb") > 10.0
        || service.getBoolean("oxygen_present", false));
    scc.setAqueousPH(pH);
    scc.evaluate();
    if (!scc.isAssessed()) {
      result.addAssessment(DamageMechanismAssessment
          .warning("Chloride SCC", "NORSOK M-001 / ISO 21457", "MEDIUM", String.join(" ", scc.getNotes()),
              "Give a known material name, or check the temperature limit of this alloy in the project standard.")
          .addDetail("assessed", Boolean.FALSE).addDetail(DamageMechanismAssessment.WARNINGS_DETAIL, scc.getNotes()));
      return;
    }
    DamageMechanismAssessment assessment = scc.isSCCAcceptable()
        ? DamageMechanismAssessment.pass("Chloride SCC", "NORSOK M-001 / ISO 21457",
            "Chloride SCC risk is " + scc.getRiskLevel() + ".",
            "Maintain chloride/temperature limits and oxygen control.")
        : DamageMechanismAssessment.fail("Chloride SCC", "NORSOK M-001 / ISO 21457",
            normalizeSeverity(scc.getRiskLevel()),
            "Chloride SCC risk is " + scc.getRiskLevel() + " for the supplied service.",
            "Use a higher alloy material or lower chloride, oxygen, stress, or temperature exposure.");
    assessment.addDetail("maxAllowableTemperature_C", scc.getMaxAllowableTemperatureC());
    assessment.addDetail("temperatureMargin_C", scc.getTemperatureMarginC());
    assessment.addDetail("recommendedUpgrade", scc.getRecommendedUpgrade());
    assessment.addDetail("notes", scc.getNotes());
    result.addAssessment(assessment);
  }

  /**
   * Runs dissolved oxygen corrosion assessment.
   *
   * @param service service envelope
   * @param result item result
   * @param material material grade/type
   * @param temperatureC temperature in Celsius
   * @param chlorideMgL chloride concentration in mg/L
   */
  private void runOxygenCorrosion(MaterialServiceEnvelope service, MaterialReviewResult result, String material,
      double temperatureC, double chlorideMgL) {
    double o2Ppb = value(service, 0.0, "dissolved_o2_ppb", "dissolvedO2Ppb", "oxygenPpb");
    if (o2Ppb <= 0.0) {
      return;
    }
    OxygenCorrosionAssessment oxygen = new OxygenCorrosionAssessment();
    oxygen.setDissolvedO2Ppb(o2Ppb);
    oxygen.setTemperatureC(temperatureC);
    oxygen.setChlorideMgL(chlorideMgL);
    oxygen.setVelocityMS(value(service, 1.0, "flow_velocity_m_per_s", "velocityMS"));
    oxygen.setMaterialType(material);
    oxygen.setScavengerApplied(service.getBoolean("oxygen_scavenger", false));
    oxygen.setDeaerationApplied(service.getBoolean("deaeration", false));
    oxygen.setSystemType(service.getString("system_type", "closed"));
    oxygen.evaluate();
    String severity = normalizeSeverity(oxygen.getRiskLevel());
    String status = oxygen.isMeetsO2Target() && !"HIGH".equals(severity) && oxygen.isMaterialRecognised() ? "PASS"
        : "WARNING";
    DamageMechanismAssessment assessment = new DamageMechanismAssessment("Oxygen corrosion", "NORSOK M-001", status,
        severity,
        "Dissolved oxygen risk is " + oxygen.getRiskLevel() + ", pitting rate " + round(oxygen.getPittingRateMmYr())
            + " mm/year.",
        oxygen.getRecommendedTreatment()).addDetail("dissolvedO2_ppb", o2Ppb)
        .addDetail("corrosionRate_mm_per_year", oxygen.getCorrosionRateMmYr())
        .addDetail("pittingRate_mm_per_year", oxygen.getPittingRateMmYr())
        .addDetail("targetO2_ppb", oxygen.getTargetO2Ppb());
    if (!oxygen.isMaterialRecognised()) {
      assessment.addDetail(DamageMechanismAssessment.WARNINGS_DETAIL, Collections.singletonList("The material name \""
          + material + "\" is not recognised, so the oxygen corrosion rate is for carbon steel."));
    }
    result.addAssessment(assessment);
  }

  /**
   * Runs dense-phase CO2 impurity and wet-corrosion assessment.
   *
   * @param service service envelope
   * @param result item result
   * @param material material grade/type
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @param co2MoleFraction CO2 mole fraction
   * @param h2sMoleFraction H2S mole fraction
   * @param h2MoleFraction H2 mole fraction
   */
  private void runDenseCo2(MaterialServiceEnvelope service, MaterialReviewResult result, String material,
      double temperatureC, double pressureBara, double co2MoleFraction, double h2sMoleFraction, double h2MoleFraction) {
    if (co2MoleFraction < 0.5 || pressureBara < 50.0) {
      return;
    }
    DensePhaseCO2Corrosion dense = new DensePhaseCO2Corrosion();
    dense.setTemperatureC(temperatureC);
    dense.setPressureBara(pressureBara);
    dense.setCo2PurityMolPct(co2MoleFraction * 100.0);
    dense.setWaterContentPpmv(value(service, 0.0, "water_ppmv", "waterContentPpmv"));
    dense.setO2ContentPpmv(value(service, 0.0, "o2_ppmv", "o2ContentPpmv"));
    dense.setSo2ContentPpmv(value(service, 0.0, "so2_ppmv", "so2ContentPpmv"));
    dense.setNoxContentPpmv(value(service, 0.0, "nox_ppmv", "noxContentPpmv"));
    dense.setH2sContentPpmv(h2sMoleFraction * 1.0e6);
    dense.setH2ContentMolPct(h2MoleFraction * 100.0);
    dense.setN2ContentMolPct(value(service, 0.0, "n2_mole_fraction", "N2") * 100.0);
    dense.setArContentMolPct(value(service, 0.0, "ar_mole_fraction", "Ar") * 100.0);
    dense.setMaterialType(material);
    dense.evaluate();
    String severity = normalizeSeverity(dense.getRiskLevel());
    String status = dense.isMeetsImpuritySpecs() && !dense.isFreeWaterRisk() ? "PASS" : "WARNING";
    result.addAssessment(
        new DamageMechanismAssessment("Dense CO2 corrosion", "Legacy heuristic; project criteria", status, severity,
            "Dense CO2 risk is " + dense.getRiskLevel() + ", phase state " + dense.getCo2PhaseState() + ".",
            dense.getRecommendation()).addDetail("wetCorrosionRate_mm_per_year", dense.getWetCorrosionRateMmYr())
            .addDetail("freeWaterRisk", Boolean.valueOf(dense.isFreeWaterRisk()))
            .addDetail("waterMargin_ppmv", dense.getWaterMarginPpmv()));
  }

  /**
   * Runs hydrogen service assessment.
   *
   * @param service service envelope
   * @param result item result
   * @param material material grade/type
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @param h2PartialPressure hydrogen partial pressure in absolute bar
   * @param h2sMoleFraction H2S mole fraction
   * @param chlorideMgL chloride concentration in mg/L
   * @param freeWater true when free water is present
   * @param designLifeYears design life in years
   */
  private void runHydrogen(MaterialServiceEnvelope service, MaterialReviewResult result, String material,
      double temperatureC, double pressureBara, double h2PartialPressure, double h2sMoleFraction, double chlorideMgL,
      boolean freeWater, double designLifeYears) {
    if (h2PartialPressure <= H2_SCREENING_PRESSURE && h2sMoleFraction <= 0.0) {
      return;
    }
    HydrogenMaterialAssessment hydrogen = new HydrogenMaterialAssessment();
    hydrogen.setTotalPressureBar(pressureBara);
    // The direct pressure setter also derives the fraction from the total pressure.
    hydrogen.setH2PartialPressureBar(h2PartialPressure);
    hydrogen.setH2SPartialPressureBar(pressureBara * h2sMoleFraction);
    hydrogen.setDesignTemperatureC(value(service, temperatureC, "design_temperature_C", "designTemperatureC"));
    hydrogen.setMaxOperatingTemperatureC(temperatureC);
    hydrogen.setMaterialGrade(material);
    hydrogen.setSmysMPa(findYieldStrength(service, material));
    hydrogen.setHardnessHRC(value(service, 22.0, "hardness_HRC", "hardnessHRC"));
    hydrogen.setWallThicknessMm(value(service, 10.0, "nominal_wall_thickness_mm", "wallThicknessMm"));
    hydrogen.setPwhtApplied(service.getBoolean("pwht", service.getBoolean("pwhtApplied", false)));
    hydrogen.setFreeWaterPresent(freeWater);
    hydrogen.setChlorideMgL(chlorideMgL);
    hydrogen.setDesignLifeYears(designLifeYears);
    hydrogen.setCyclicService(service.getBoolean("cyclic_service", false));
    hydrogen.evaluate();
    DamageMechanismAssessment assessment = createHydrogenFinding(hydrogen);
    assessment.addDetail("h2PartialPressure_bar", hydrogen.getH2PartialPressureBar());
    assessment.addDetail("embrittlementRisk", hydrogen.getHydrogenEmbrittlementRisk());
    assessment.addDetail("hthaRisk", hydrogen.getHTHARisk());
    assessment.addDetail("hydrogenDeratingFactor", hydrogen.getHydrogenDeratingFactor());
    assessment.addDetail("yieldStrength_MPa", findYieldStrength(service, material));
    assessment.addDetail("yieldStrengthSource", describeYieldStrengthSource(service, material));
    assessment.addDetail("recommendedMaterial", hydrogen.getRecommendedMaterial());
    result.addAssessment(assessment);
  }

  /**
   * Creates the hydrogen service finding. A failed check gives FAIL. When only the high-temperature hydrogen attack
   * check is missing, because the material has no Nelson curve, the finding is WARNING and not PASS.
   *
   * @param hydrogen evaluated hydrogen assessment
   * @return finding without details
   */
  private DamageMechanismAssessment createHydrogenFinding(HydrogenMaterialAssessment hydrogen) {
    String standard = "API 941 / ASME B31.12 / ISO 15156";
    String message = "Hydrogen material assessment risk is " + hydrogen.getOverallRiskLevel() + ".";
    boolean attackAcceptable = hydrogen.isHTHAAcceptable() || !hydrogen.isHTHAAssessed();
    if (!hydrogen.isHydrogenEmbrittlementAcceptable() || !attackAcceptable || !hydrogen.isSourServiceOk()) {
      return DamageMechanismAssessment.fail("Hydrogen service", standard,
          normalizeSeverity(hydrogen.getOverallRiskLevel()), message,
          "Review material upgrade, hardness limits, PWHT, and hydrogen derating.");
    }
    if (!hydrogen.isHTHAAssessed()) {
      return DamageMechanismAssessment.warning("Hydrogen service", standard,
          normalizeSeverity(hydrogen.getOverallRiskLevel()),
          message + " High-temperature hydrogen attack was not checked.",
          "Check high-temperature hydrogen attack for this material in API 941 or with the supplier.");
    }
    return DamageMechanismAssessment.pass("Hydrogen service", standard, message,
        "Track hydrogen derating and material certification for the selected material.");
  }

  /**
   * Finds the yield strength for the checks: the given value, else the value of the grade, else 450 MPa.
   *
   * @param service service envelope
   * @param material material grade/type
   * @return yield strength in MPa
   */
  private double findYieldStrength(MaterialServiceEnvelope service, String material) {
    double gradeStrength = HydrogenMaterialAssessment.findYieldStrength(material);
    return value(service, Double.isNaN(gradeStrength) ? ASSUMED_YIELD_STRENGTH : gradeStrength, YIELD_STRENGTH_KEYS);
  }

  /**
   * Tells where the yield strength comes from.
   *
   * @param service service envelope
   * @param material material grade/type
   * @return "input", "material grade", or a text that it was assumed
   */
  private String describeYieldStrengthSource(MaterialServiceEnvelope service, String material) {
    for (String key : YIELD_STRENGTH_KEYS) {
      if (service.has(key)) {
        return "input";
      }
    }
    return Double.isNaN(HydrogenMaterialAssessment.findYieldStrength(material))
        ? "assumed, the strength of '" + material + "' is not known. Give smysMPa"
        : "material grade";
  }

  /**
   * Runs API 941 Nelson curve screening when hydrogen and high temperature are relevant. Below 200°C that depends on
   * the curve of the steel, see {@link NelsonCurveAssessment#isAttackRelevant()}.
   *
   * @param result item result
   * @param material material grade/type
   * @param temperatureC temperature in Celsius
   * @param h2PartialPressure hydrogen partial pressure in absolute bar
   */
  private void runNelsonCurve(MaterialReviewResult result, String material, double temperatureC,
      double h2PartialPressure) {
    if (h2PartialPressure <= H2_SCREENING_PRESSURE) {
      return;
    }
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(temperatureC);
    nelson.setH2PartialPressureBar(h2PartialPressure);
    nelson.setMaterialType(material);
    nelson.evaluate();
    if (!nelson.isAttackRelevant()) {
      return;
    }
    if (!nelson.isAssessed()) {
      result.addAssessment(DamageMechanismAssessment
          .warning("High-temperature hydrogen attack", "API 941", "MEDIUM", String.join(" ", nelson.getNotes()),
              "Give a known steel name, or check the limit of this material in API 941 or with the supplier.")
          .addDetail("assessed", Boolean.FALSE)
          .addDetail(DamageMechanismAssessment.WARNINGS_DETAIL, nelson.getNotes()));
      return;
    }
    String curve = nelson.getCurveName();
    DamageMechanismAssessment assessment = nelson.isBelowNelsonCurve()
        ? DamageMechanismAssessment.pass("High-temperature hydrogen attack", "API 941",
            "Service is below the Nelson curve for " + curve + ".",
            "Maintain design temperature and hydrogen partial pressure envelope.")
        : DamageMechanismAssessment.fail("High-temperature hydrogen attack", "API 941",
            normalizeSeverity(nelson.getRiskLevel()), "Service exceeds the Nelson curve for " + curve + ".",
            nelson.getRecommendedUpgrade());
    assessment.addDetail("curve", curve);
    assessment.addDetail("h2PartialPressure_bar", h2PartialPressure);
    if (!nelson.getNotes().isEmpty()) {
      assessment.addDetail(DamageMechanismAssessment.WARNINGS_DETAIL, nelson.getNotes());
    }
    assessment.addDetail("temperatureMargin_C", nelson.getTemperatureMarginC());
    assessment.addDetail("maxAllowableTemperature_C", nelson.getMaxAllowableTemperatureC());
    assessment.addDetail("recommendedUpgrade", nelson.getRecommendedUpgrade());
    result.addAssessment(assessment);
  }

  /**
   * Runs ammonia compatibility screening.
   *
   * @param service service envelope
   * @param result item result
   * @param material material grade/type
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   */
  private void runAmmonia(MaterialServiceEnvelope service, MaterialReviewResult result, String material,
      double temperatureC, double pressureBara) {
    double nh3WtPct = value(service, 0.0, "nh3_wt_percent", "nh3ConcentrationWtPct", "ammonia_wt_percent");
    if (nh3WtPct <= 0.0) {
      return;
    }
    AmmoniaCompatibility ammonia = new AmmoniaCompatibility();
    ammonia.setTemperatureC(temperatureC);
    ammonia.setPressureBara(pressureBara);
    ammonia.setNh3ConcentrationWtPct(nh3WtPct);
    ammonia.setAnhydrous(service.getBoolean("anhydrous", nh3WtPct > ANHYDROUS_AMMONIA_WT_PERCENT));
    ammonia.setWaterContentWtPct(value(service, Double.NaN, "water_wt_percent", "waterContentWtPct"));
    // The older oxygen keys are in wt%.
    ammonia.setDissolvedO2Ppm(
        value(service, 1.0e4 * value(service, Double.NaN, "o2_inhibitor_wt_percent", "o2InhibitorWtPct"),
            "dissolved_o2_ppm", "dissolvedO2Ppm"));
    ammonia.setMaterialType(material);
    ammonia.setStressRatio(value(service, 0.7, "stress_ratio", "stressRatio"));
    ammonia.setPwhtApplied(service.getBoolean("pwht", service.getBoolean("pwhtApplied", false)));
    ammonia.setHardnessHRC(value(service, 22.0, "hardness_HRC", "hardnessHRC"));
    ammonia.evaluate();
    String mechanism = "Ammonia compatibility";
    String standard = "IGC Code 17.12 / 49 CFR 173.315";
    String message = "Ammonia compatibility risk is " + ammonia.getRiskLevel() + ". "
        + String.join(" ", ammonia.getNotes());
    boolean waterOrOxygenFails = !ammonia.isOxygenAcceptable()
        || !ammonia.isWaterInhibitorAdequate() && !ammonia.getMissingInputs().contains("water content");
    DamageMechanismAssessment assessment;
    if (!ammonia.getMissingInputs().isEmpty() && !waterOrOxygenFails) {
      assessment = DamageMechanismAssessment.warning(mechanism, standard, normalizeSeverity(ammonia.getRiskLevel()),
          message, "Not assessed fully. Give water_wt_percent and dissolved_o2_ppm. Missing: "
              + String.join(", ", ammonia.getMissingInputs()) + ".");
    } else if (ammonia.isCompatible()) {
      assessment = DamageMechanismAssessment.pass(mechanism, standard, message,
          "Keep the water content, the low oxygen content and the stress relief.");
    } else {
      assessment = DamageMechanismAssessment.fail(mechanism, standard, normalizeSeverity(ammonia.getRiskLevel()),
          message, "Review the water content, the dissolved oxygen, hardness, stress relief and material.");
    }
    assessment.addDetail("primaryMechanism", ammonia.getPrimaryMechanism());
    assessment.addDetail("recommendedMaterial", ammonia.getRecommendedMaterial());
    assessment.addDetail("requiredWater_wt_percent", ammonia.getRequiredWaterWtPct());
    assessment.addDetail("maxDissolvedO2_ppm", ammonia.getMaxDissolvedO2Ppm());
    result.addAssessment(assessment);
  }

  /**
   * Runs corrosion-under-insulation screening.
   *
   * @param service service envelope
   * @param result item result
   * @param material material grade/type
   * @param temperatureC temperature in Celsius
   */
  private void runCui(MaterialServiceEnvelope service, MaterialReviewResult result, String material,
      double temperatureC) {
    boolean insulated = service.getBoolean("insulated", false)
        || !service.getString("insulation_type", service.getString("insulationType", "")).isEmpty();
    if (!insulated) {
      return;
    }
    InsulationType insulation = parseInsulation(
        service.getString("insulation_type", service.getString("insulationType", "MINERAL_WOOL")));
    CUIRisk risk = CUIRiskAssessment.assessRisk(temperatureC, looksStainless(material), insulation,
        value(service, 0.0, "coating_age_years", "coatingAgeYears"),
        service.getBoolean("marine_environment", service.getBoolean("marineEnvironment", false)));
    String severity = risk == CUIRisk.VERY_HIGH ? "CRITICAL" : risk.name();
    String status = risk == CUIRisk.LOW ? "PASS" : (risk == CUIRisk.MEDIUM ? "WARNING" : "FAIL");
    result.addAssessment(new DamageMechanismAssessment("Corrosion under insulation", "API 581 / API 583 / NORSOK M-501",
        status, normalizeSeverity(severity), "CUI screening risk is " + risk.name() + ".",
        "Inspect every " + CUIRiskAssessment.recommendedInspectionIntervalYears(risk) + " years using "
            + CUIRiskAssessment.recommendedInspectionMethods(risk) + ".")
        .addDetail("cuiRisk", risk.name()).addDetail("insulationType", insulation.name())
        .addDetail("inspectionInterval_years", CUIRiskAssessment.recommendedInspectionIntervalYears(risk)).addDetail(
            "insulationSuitable", Boolean.valueOf(CUIRiskAssessment.isInsulationSuitable(insulation, temperatureC))));
  }

  /**
   * Runs direct screening checks for mechanisms that do not yet have dedicated calculators.
   *
   * @param service service envelope
   * @param result item result
   * @param material material grade/type
   * @param temperatureC temperature in Celsius
   * @param chlorideMgL chloride concentration in mg/L
   * @param freeWater true when free water is present
   */
  private void runScreeningMechanisms(MaterialServiceEnvelope service, MaterialReviewResult result, String material,
      double temperatureC, double chlorideMgL, boolean freeWater) {
    double velocity = value(service, 1.0, "flow_velocity_m_per_s", "velocityMS");
    double sand = value(service, 0.0, "sand_mg_per_l", "sandMgL");
    if (velocity > 12.0 || sand > 10.0) {
      result.addAssessment(DamageMechanismAssessment
          .warning("Erosion-corrosion", "API RP 14E", velocity > 20.0 ? "HIGH" : "MEDIUM",
              "Velocity or sand loading indicates erosion-corrosion screening risk.",
              "Check erosional velocity, solids management, bends, reducers, and inspection locations.")
          .addDetail("velocity_m_per_s", velocity).addDetail("sand_mg_per_l", sand));
    }
    boolean stagnant = velocity < 0.3 || service.getBoolean("stagnant", false);
    if (freeWater && stagnant && temperatureC >= 5.0 && temperatureC <= 80.0) {
      result.addAssessment(DamageMechanismAssessment
          .warning("Microbiologically influenced corrosion", "NORSOK M-001 / AMPP guidance", "MEDIUM",
              "Free water and stagnant/moderate temperature conditions are favourable for MIC.",
              "Review biocide program, pigging/flushing, dead-leg register, and microbiological sampling.")
          .addDetail("stagnant", Boolean.valueOf(stagnant)).addDetail("temperature_C", temperatureC));
    }
    if (service.getBoolean("dissimilar_metals", false)) {
      result.addAssessment(DamageMechanismAssessment
          .warning("Galvanic corrosion", "NORSOK M-001", "MEDIUM",
              "Dissimilar metals were identified in the supplied register.",
              "Verify electrical isolation, area ratio, coating continuity, and sacrificial protection.")
          .addDetail("baseMaterial", material)
          .addDetail("coupledMaterial", service.getString("coupled_material", "not specified")));
    }
    if (service.getBoolean("cyclic_service", false) || service.getBoolean("vibration", false)) {
      result.addAssessment(DamageMechanismAssessment.warning("Fatigue and vibration", "DNV-RP-C203",
          chlorideMgL > 0.0 ? "HIGH" : "MEDIUM", "Cyclic service or vibration was indicated in the material register.",
          "Perform fatigue/FIV assessment, review supports, small-bore connections, and weld details."));
    }
  }

  /**
   * Runs remaining-life screening from wall thickness and corrosion rate.
   *
   * @param service service envelope
   * @param result item result
   * @param predictedRate predicted CO2 corrosion rate of the wetted surface in mm/year, used without a measured rate
   */
  private void runIntegrityLife(MaterialServiceEnvelope service, MaterialReviewResult result, double predictedRate) {
    double nominal = value(service, Double.NaN, "nominal_wall_thickness_mm", "originalThicknessMm",
        "nominalWallThicknessMm");
    double current = value(service, Double.NaN, "current_wall_thickness_mm", "currentThicknessMm");
    double minimum = value(service, Double.NaN, "minimum_required_thickness_mm", "minimumRequiredThicknessMm");
    double rate = value(service, predictedRate, "corrosion_rate_mm_per_year", "measuredCorrosionRateMmYr");
    if (!Double.isNaN(nominal) && !Double.isNaN(current) && !Double.isNaN(minimum)) {
      result.setIntegrityLifeAssessment(IntegrityLifeAssessment.fromWallThickness(nominal, current, minimum, rate));
    } else {
      result.setIntegrityLifeAssessment(new IntegrityLifeAssessment().setVerdict("NOT_ASSESSED")
          .addNote("Wall thickness data were not sufficient for remaining-life calculation."));
    }
  }

  /**
   * Calculates confidence from supplied item data completeness.
   *
   * @param item review item
   * @return confidence score between 0 and 1
   */
  private double calculateConfidence(MaterialReviewItem item) {
    double score = 0.4;
    MaterialServiceEnvelope service = item.getServiceEnvelope();
    if (!item.getTag().isEmpty()) {
      score += 0.1;
    }
    if (!item.getExistingMaterial().isEmpty()) {
      score += 0.1;
    }
    if (hasAny(service, TEMPERATURE_KEYS)) {
      score += 0.1;
    }
    if (hasAny(service, PRESSURE_BARA_KEYS) || hasAny(service, PRESSURE_BARG_KEYS)) {
      score += 0.1;
    }
    if (service.has("free_water") || service.has("freeWater")) {
      score += 0.1;
    }
    if (!item.getSourceReferences().isEmpty()) {
      score += 0.1;
    }
    return Math.min(1.0, score);
  }

  /**
   * Reads the first available numeric value from an envelope.
   *
   * @param service service envelope
   * @param defaultValue default value
   * @param keys candidate keys
   * @return numeric value
   */
  private double value(MaterialServiceEnvelope service, double defaultValue, String... keys) {
    for (String key : keys) {
      if (service.has(key)) {
        return service.getDouble(key, defaultValue);
      }
    }
    return defaultValue;
  }

  /**
   * Tests if the envelope has at least one of the input names.
   *
   * @param service service envelope
   * @param keys candidate keys
   * @return true if one is present
   */
  private boolean hasAny(MaterialServiceEnvelope service, String... keys) {
    for (String key : keys) {
      if (service.has(key)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Reads a fraction from mole fraction or percent-style fields.
   *
   * @param service service envelope
   * @param keys candidate keys
   * @return value as fraction from 0 to 1
   */
  private double fractionValue(MaterialServiceEnvelope service, String... keys) {
    double value = value(service, 0.0, keys);
    if (value > 1.0 && value <= 100.0) {
      return value / 100.0;
    }
    return Math.max(0.0, Math.min(1.0, value));
  }

  /**
   * Normalizes severity text to LOW, MEDIUM, HIGH, or CRITICAL.
   *
   * @param severity source severity text
   * @return normalized severity
   */
  private String normalizeSeverity(String severity) {
    if (severity == null) {
      return "LOW";
    }
    String normalized = severity.trim().toUpperCase().replace('-', '_').replace(' ', '_');
    if (normalized.contains("VERY_HIGH") || normalized.contains("CRITICAL") || normalized.contains("SEVERE")) {
      return "CRITICAL";
    }
    if (normalized.contains("HIGH") || normalized.contains("FAIL") || normalized.contains("NOT")) {
      return "HIGH";
    }
    if (normalized.contains("MED") || normalized.contains("MODERATE") || normalized.contains("WARNING")) {
      return "MEDIUM";
    }
    return "LOW";
  }

  /**
   * Tests if a material string appears to represent stainless steel.
   *
   * @param material material text
   * @return true if stainless steel is likely
   */
  private boolean looksStainless(String material) {
    String text = material == null ? "" : material.toLowerCase();
    return text.contains("stainless") || text.contains("316") || text.contains("304") || text.contains("duplex")
        || text.contains("22cr") || text.contains("25cr");
  }

  /**
   * Tests if the wetted surface is a corrosion resistant alloy, for which a carbon steel corrosion rate does not apply.
   * A text that names both carbon steel and an alloy counts as an alloy surface only for clad or lined parts. An
   * unknown material is treated as carbon steel.
   *
   * @param material material text from the register
   * @return true for a corrosion resistant alloy surface
   */
  static boolean isCorrosionResistantAlloy(String material) {
    String text = material == null ? "" : material.toLowerCase(Locale.ROOT);
    if (!CORROSION_RESISTANT_ALLOY.matcher(text).find()) {
      return false;
    }
    return !CARBON_STEEL.matcher(text).find() || ALLOY_SURFACE.matcher(text).find();
  }

  /**
   * Parses insulation type text.
   *
   * @param insulation insulation text from a register
   * @return insulation type enum
   */
  private InsulationType parseInsulation(String insulation) {
    String text = insulation == null ? "" : insulation.trim().toUpperCase().replace('-', '_').replace(' ', '_');
    for (InsulationType type : InsulationType.values()) {
      if (type.name().equals(text)) {
        return type;
      }
    }
    if (text.contains("CELL") || text.contains("FOAMGLAS")) {
      return InsulationType.CELLULAR_GLASS;
    }
    if (text.contains("PIR")) {
      return InsulationType.PIR_FOAM;
    }
    if (text.contains("AEROGEL")) {
      return InsulationType.AEROGEL;
    }
    if (text.contains("PERLITE")) {
      return InsulationType.PERLITE;
    }
    if (text.contains("CALCIUM")) {
      return InsulationType.CALCIUM_SILICATE;
    }
    return InsulationType.MINERAL_WOOL;
  }

  /**
   * Rounds a value to three decimals for compact messages.
   *
   * @param value numeric value
   * @return rounded value
   */
  private double round(double value) {
    return Math.round(value * 1000.0) / 1000.0;
  }
}
