package neqsim.mcp.catalog;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Names the input fields that each analysis of {@code runFlowAssurance} reads.
 *
 * <p>
 * The tool has one input schema for twelve analyses with very different input. A field that is right for one analysis
 * is ignored by another: erosion reads {@code wallThickness_mm}, and a shut-in reads {@code wallThickness_m}. The list
 * for the selected analysis is therefore needed to tell a caller that a field had no effect.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class FlowAssuranceFields {
  /**
   * The fluid and its state. Callers give them for every analysis, so they are accepted also where an analysis does not
   * need them, such as the temperature in an emulsion viscosity.
   */
  private static final List<String> FLUID = Arrays.asList("analysis", "model", "mixingRule", "components",
      "temperature_C", "pressure_bara");

  /** Other names for the temperature and the pressure, which only some of the analyses read. */
  private static final List<String> STATE_WITH_UNIT = Arrays.asList("temperature", "pressure");

  /** Thermal input of a pipeline cooldown, at the top level or in {@code analysisConfig}. */
  static final List<String> COOLDOWN = Collections.unmodifiableList(Arrays.asList("initialFluidTemperature_C",
      "ambientTemperature_C", "targetTemperature_C", "totalTimeHours", "internalDiameter_m", "wallThickness_m",
      "wallThickness_mm", "insulationThickness_m", "insulationThickness_mm", "insulationConductivity_W_mK",
      "overallUValue_W_m2K", "overallUValue_Wm2K", "fluidDensity_kg_m3", "fluidSpecificHeat_J_kgK"));

  /** Fields by analysis, in the order of the schema. */
  private static final Map<String, Set<String>> BY_ANALYSIS = createFields();

  /**
   * Utility class.
   */
  private FlowAssuranceFields() {
  }

  /**
   * Lists the fields that an analysis reads at the top level of its input.
   *
   * @param analysis value of the field {@code analysis}
   * @return field names, empty for an analysis that does not exist
   */
  static Set<String> of(String analysis) {
    return BY_ANALYSIS.getOrDefault(analysis, Collections.emptySet());
  }

  /**
   * Lists the analyses.
   *
   * @return names of the analyses
   */
  static Set<String> analyses() {
    return BY_ANALYSIS.keySet();
  }

  /**
   * Creates the lists. {@code temperature} and {@code pressure} are only in the lists of the analyses that use them.
   *
   * @return fields by analysis
   */
  private static Map<String, Set<String>> createFields() {
    Map<String, Set<String>> fields = new LinkedHashMap<>();
    add(fields, "hydrateRiskMap", "analysisConfig", "profilePoints");
    add(fields, "hydrateDose", "inhibitor", "waterBasis", "requiredMargin_C", "waterKgPerHour", "maxKgPerKgWater");
    add(fields, "waxAppearance", "tbpFractions", "plusFraction", "waxBasis", "waxModel", "waxParameters",
        "waxCalibration", "temperatureRange", "profilePoints", "hydrateFluid", "sensitivityFraction");
    add(fields, "asphalteneStability", "SARA", "reservoirPressure_bara", "saturationPressure_bara", "density_kg_m3");
    add(fields, "CO2Corrosion", "flowVelocity_m_s", "pipeDiameter_m", "inhibitorEfficiency", "CO2MoleFraction",
        "H2SMoleFraction");
    add(fields, "scalePrediction", "temperature_K", "calcium_mgL", "barium_mgL", "strontium_mgL", "magnesium_mgL",
        "sodium_mgL", "potassium_mgL", "iron_mgL", "chloride_mgL", "sulphate_mgL", "sulfate_mgL", "bicarbonate_mgL",
        "carbonate_mgL", "ca_mgL", "ba_mgL", "sr_mgL", "mg_mgL", "na_mgL", "k_mgL", "fe_mgL", "cl_mgL", "so4_mgL",
        "hco3_mgL", "co3_mgL", "co2_mgL", "TDS_mgL", "tds_mgL", "CO2PartialPressure_bara", "pCO2_bar", "pH");
    add(fields, "erosion", "mixtureVelocity_m_s", "mixtureDensity_kg_m3", "gasDensity_kg_m3", "liquidDensity_kg_m3",
        "sandRate_kg_day", "pipeDiameter_m", "wallThickness_mm", "geometry");
    add(fields, "pipelineCooldown", COOLDOWN.toArray(new String[0]));
    fields.get("pipelineCooldown").add("analysisConfig");
    add(fields, "shutInRestart", "flow_kg_s", "length_m", "internalDiameter_m", "sections", "ambientTemperature_C",
        "overallUValue_W_m2K", "wallThickness_m", "wallDensity_kg_m3", "wallHeatCapacity_J_kgK", "shutIn_s",
        "depressurizeTo_bara", "restart_s", "restart_kg_s", "restartPressure_bara", "sample_s", "wax_C", "hydrate_C",
        "diameter_m", "heatTransferCoefficient_W_m2K", "surfaceTemperature_C");
    add(fields, "emulsionViscosity", "oilViscosity_cP", "waterViscosity_cP", "waterCut", "inversionWaterCut",
        "emulsionModel");
    add(fields, "demulsifierDoseOptimization", "untreatedOIW_mgL", "waterRate_m3_h", "minimumDosePpm", "maximumDosePpm",
        "doseStepPpm", "safetyMarginMgL", "maxRemovalFraction", "halfEffectDosePpm", "hillCoefficient",
        "optimumDosePpm", "overdoseSensitivity", "minimumOIW_mgL", "holdUpVolume_m3", "waterDensity_kg_m3",
        "decayHalfLife_h", "currentEffectiveDosePpm", "optimizationHorizonHours", "analyzerZeroOffset_mgL",
        "analyzerSpanFactor", "zeroDrift_mgL_per_day", "spanDrift_fraction_per_day", "analyzerNoiseStd_mgL",
        "analyzerConfidenceMultiplier", "daysSinceAnalyzerCalibration", "monthlyLimit_mgL", "daysInMonth", "dayOfMonth",
        "projectedDailyWater_m3", "monthlySamples");
    add(fields, "waterPhaseBoundaries", "tbpFractions", "plusFraction");
    for (String analysis : Arrays.asList("asphalteneStability", "CO2Corrosion", "erosion", "pipelineCooldown")) {
      fields.get(analysis).addAll(STATE_WITH_UNIT);
    }
    return fields;
  }

  /**
   * Adds the list of one analysis, together with the fields of the fluid.
   *
   * @param fields lists to extend
   * @param analysis name of the analysis
   * @param names fields of this analysis
   */
  private static void add(Map<String, Set<String>> fields, String analysis, String... names) {
    Set<String> all = new LinkedHashSet<>(FLUID);
    Collections.addAll(all, names);
    fields.put(analysis, all);
  }
}
