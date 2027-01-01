package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.standards.SpecificationLimit;
import neqsim.standards.StandardInterface;
import neqsim.standards.gasquality.Standard_AGA3;
import neqsim.standards.gasquality.Standard_AGA7;
import neqsim.standards.gasquality.Standard_EN16723;
import neqsim.standards.gasquality.Standard_EN16726;
import neqsim.standards.gasquality.Standard_ISO13443;
import neqsim.standards.gasquality.Standard_ISO14687;
import neqsim.standards.gasquality.Standard_ISO15112;
import neqsim.standards.gasquality.Standard_ISO18453;
import neqsim.standards.oilquality.Standard_ASTM_D6377;
import neqsim.standards.oilquality.Standard_BSW;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Stateless standards calculation runner for MCP integration.
 *
 * <p>
 * Supports gas quality standards (ISO 6976, AGA, GPA, EN) and oil quality standards (ASTM, BSW). Each standard returns
 * its results (heating value, Wobbe index, density, distillation curve, etc.) in the standard JSON envelope format.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class StandardsRunner {

  /** JSON serializer used for standards results. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /** Standard identifiers supported by this runner. */
  private static final List<String> SUPPORTED_STANDARDS = Collections
      .unmodifiableList(Arrays.asList("ISO6976", "ISO6976_2016", "ISO12213", "ISO13443", "ISO18453", "ISO14687",
          "ISO15112", "ISO6578", "AGA3", "AGA7", "GPA2145", "GPA2172", "EN16723", "EN16726", "ASTM_D86", "ASTM_D445",
          "ASTM_D2500", "ASTM_D4052", "ASTM_D4294", "ASTM_D6377", "ASTM_D97", "BSW"));

  /**
   * Result fields of the standards that are read with {@code getValue}: field name and parameter of the class. All must
   * be finite, except those that end with a question mark.
   */
  private static final Map<String, String[][]> RESULT_FIELDS = createResultFields();

  /** Fields of {@code standardConfig} for each standard. Those that end with an exclamation mark are required. */
  private static final Map<String, List<String>> CONFIG_FIELDS = createConfigFields();

  /**
   * Private constructor — all methods are static.
   */
  private StandardsRunner() {
  }

  /**
   * Lists the result fields.
   *
   * @return pairs of field name and parameter by standard
   */
  private static Map<String, String[][]> createResultFields() {
    Map<String, String[][]> fields = new HashMap<>();
    fields.put("ISO12213", new String[][] {{"compressionFactor", "Z"}, {"density_kg_m3", "density"},
        {"molarDensity_mol_m3", "molarDensity"}, {"molarMass_g_mol", "molarMass"}});
    fields.put("ISO13443",
        new String[][] {{"volumeConversionFactor", "volumeConversionFactor"}, {"fromTemperature_K", "refTemp1"},
            {"toTemperature_K", "refTemp2"}, {"fromCompressionFactor", "Z1"}, {"toCompressionFactor", "Z2"},
            {"fromMolarVolume_m3_mol", "molarVolume1"}, {"toMolarVolume_m3_mol", "molarVolume2"}});
    fields.put("ISO18453", new String[][] {{"waterDewPoint_C", "dewPointTemperature"}, {"pressure_bara", "pressure"}});
    fields.put("ISO14687",
        new String[][] {{"hydrogenPurity_molPercent", "purity"}, {"totalNonHydrogen_umol_mol", "totalNonH2"},
            {"water_umol_mol", "water"}, {"totalHydrocarbons_umol_mol", "totalHC"}, {"oxygen_umol_mol", "O2"},
            {"nitrogen_umol_mol", "N2"}, {"CO2_umol_mol", "CO2"}, {"CO_umol_mol", "CO"},
            {"totalSulfur_umol_mol", "totalSulfur"}});
    fields.put("ISO15112",
        new String[][] {{"energyFlowRate_MJ_h", "energyFlowRate"}, {"accumulatedEnergy_GJ", "accumulatedEnergy"},
            {"grossCalorificValue_MJ_m3", "GCV"}, {"netCalorificValue_MJ_m3", "NCV"},
            {"standardVolumeFlowRate_Sm3_h", "standardVolumeFlowRate"}});
    fields.put("ISO6578", new String[][] {{"density_kg_m3", "density"}});
    fields.put("AGA3",
        new String[][] {{"massFlowRate_kg_s", "massFlowRate"},
            {"standardVolumeFlowRate_Sm3_h", "standardVolumeFlowRate"}, {"dischargeCoefficient", "Cd"},
            {"expansionFactor", "Y"}, {"diameterRatio", "betaRatio"}, {"reynoldsNumber", "Re"},
            {"flowingDensity_kg_m3", "flowingDensity"}, {"isentropicExponent", "isentropicExponent"}});
    fields.put("AGA7",
        new String[][] {{"massFlowRate_kg_h", "massFlowRate"}, {"lineVolumeFlowRate_m3_h", "lineVolumeFlowRate"},
            {"standardVolumeFlowRate_Sm3_h", "standardVolumeFlowRate"}, {"flowingDensity_kg_m3", "flowingDensity"},
            {"standardDensity_kg_m3", "standardDensity"}, {"speedOfSound_m_s", "SOS"}, {"reynoldsNumber", "Re"},
            {"speedOfSoundDeviation_percent", "sosDeviation"}});
    fields.put("GPA2145",
        new String[][] {{"idealGrossHeatingValue_BTU_ft3", "idealGrossHV"},
            {"idealNetHeatingValue_BTU_ft3", "idealNetHV"}, {"molarMass_g_mol", "molarMass"},
            {"relativeDensity", "relativeDensity"}, {"componentsInTable", "matchedComponents"}});
    fields.put("GPA2172",
        new String[][] {{"idealGrossHeatingValue_BTU_ft3", "idealGrossHV"},
            {"realGrossHeatingValue_BTU_ft3", "realGrossHV"}, {"relativeDensity", "relativeDensity"},
            {"compressionFactor", "Z"}, {"molarMass_g_mol", "molarMass"}, {"C2PlusLiquids_gal_Mcf", "GPMC2Plus"},
            {"C3PlusLiquids_gal_Mcf", "GPMC3Plus"}});
    fields.put("EN16723",
        new String[][] {{"superiorWobbeIndex_MJ_m3", "WI"}, {"methane_molPercent", "methane"},
            {"CO2_molPercent", "CO2"}, {"oxygen_molPercent", "O2"}, {"hydrogen_molPercent", "H2"},
            {"totalInerts_molPercent", "totalInerts"}});
    fields.put("EN16726",
        new String[][] {{"superiorWobbeIndex_MJ_m3", "WI"}, {"grossCalorificValue_MJ_m3", "GCV"},
            {"relativeDensity", "relativeDensity"}, {"CO2_molPercent", "CO2"}, {"oxygen_molPercent", "O2"},
            {"hydrogen_molPercent", "H2"}, {"H2S_mg_m3", "H2S"}, {"totalSulfur_mg_m3", "totalSulfur"},
            {"water_mg_m3", "water"}});
    fields.put("ASTM_D445",
        new String[][] {{"kinematicViscosity40C_mm2_s", "KV40"}, {"kinematicViscosity100C_mm2_s", "KV100"},
            {"dynamicViscosity40C_mPas", "dynamicViscosity40C"}, {"dynamicViscosity100C_mPas", "dynamicViscosity100C"},
            {"density40C_kg_m3", "density40C"}, {"density100C_kg_m3", "density100C"}, {"viscosityIndex?", "VI"}});
    fields.put("ASTM_D2500", new String[][] {{"cloudPoint_C", "cloudPoint"}});
    fields.put("ASTM_D4052", new String[][] {{"density15C_kg_m3", "density15C"}, {"density60F_kg_m3", "density60F"},
        {"specificGravity", "SG"}, {"apiGravity", "API"}});
    fields.put("ASTM_D4294", new String[][] {{"totalSulfur_wtPercent", "sulfur"}, {"H2SSulfur_wtPercent", "H2S_sulfur"},
        {"mercaptanSulfur_wtPercent", "mercaptanSulfur"}});
    fields.put("ASTM_D6377", new String[][] {{"TVP_bara", "TVP"}, {"RVP_bara", "RVP"}});
    fields.put("ASTM_D97", new String[][] {{"pourPoint_C", "pourPoint"}});
    fields.put("BSW", new String[][] {{"BSW_volPercent", "BSW"}});
    return fields;
  }

  /**
   * Lists the fields that {@code standardConfig} can have.
   *
   * @return field names by standard
   */
  private static Map<String, List<String>> createConfigFields() {
    Map<String, List<String>> fields = new HashMap<>();
    fields.put("ISO13443", Arrays.asList("fromTemperature_C", "toTemperature_C"));
    fields.put("ISO18453", Arrays.asList("maxWaterDewPoint_C"));
    fields.put("ISO14687", Arrays.asList("grade"));
    fields.put("ISO15112", Arrays.asList("volumeFlowRate_Sm3_h!", "accumulationPeriod_h"));
    fields.put("AGA3",
        Arrays.asList("orificeDiameter_mm!", "pipeDiameter_mm!", "differentialPressure_mbar!", "tapType"));
    fields.put("AGA7", Arrays.asList("pipeDiameter_mm!", "velocity_m_s!", "measuredSpeedOfSound_m_s",
        "maxSpeedOfSoundDeviation_percent"));
    fields.put("EN16723", Arrays.asList("part"));
    fields.put("EN16726", Arrays.asList("networkType", "maxHydrogen_molPercent"));
    fields.put("ASTM_D6377", Arrays.asList("referenceTemperature_C"));
    fields.put("BSW", Arrays.asList("maxBSW_volPercent", "measurementTemperature_C"));
    return fields;
  }

  /**
   * Returns the fields of {@code standardConfig} for a standard.
   *
   * @param standard standard name
   * @return field names, where required fields end with an exclamation mark
   */
  public static List<String> getConfigFields(String standard) {
    return CONFIG_FIELDS.getOrDefault(standard, Collections.emptyList());
  }

  /**
   * Returns the list of supported standard calculation types.
   *
   * @return unmodifiable list of standard names
   */
  public static List<String> getSupportedStandards() {
    return SUPPORTED_STANDARDS;
  }

  /**
   * Runs a standards calculation from a JSON input string.
   *
   * @param json the JSON specification with fluid and standard selection
   * @return a JSON string with status and calculations per the selected standard
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide a valid JSON with 'standard', 'components', etc.");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    long startTime = System.currentTimeMillis();

    if (!input.has("standard")) {
      return errorJson("MISSING_STANDARD", "No 'standard' field specified",
          "Provide 'standard': one of " + SUPPORTED_STANDARDS);
    }
    String standard = input.get("standard").getAsString();
    if (!SUPPORTED_STANDARDS.contains(standard)) {
      return errorJson("UNKNOWN_STANDARD", "Unknown standard: " + standard, "Use one of: " + SUPPORTED_STANDARDS);
    }

    // --- Create fluid ---
    if (!input.has("components")) {
      return errorJson("MISSING_COMPONENTS", "No 'components' specified", "Provide a components map for the fluid");
    }

    SystemInterface fluid;
    try {
      String model = input.has("model") ? input.get("model").getAsString().toUpperCase() : "SRK";
      double tempK = 288.15;
      double pBara = 1.01325;
      if (input.has("temperature")) {
        tempK = parseTemperature(input.get("temperature"));
      } else if (input.has("temperature_C")) {
        tempK = input.get("temperature_C").getAsDouble() + 273.15;
      }
      if (input.has("pressure")) {
        pBara = parsePressure(input.get("pressure"));
      } else if (input.has("pressure_bara")) {
        pBara = input.get("pressure_bara").getAsDouble();
      }
      fluid = createFluid(model, tempK, pBara);
      JsonObject comps = input.getAsJsonObject("components");
      for (Map.Entry<String, JsonElement> entry : comps.entrySet()) {
        fluid.addComponent(entry.getKey(), entry.getValue().getAsDouble());
      }
      String mixingRule = FluidDefaults.resolveMixingRule(input, model);
      fluid.setMixingRule(mixingRule);
    } catch (Exception e) {
      return errorJson("FLUID_ERROR", "Failed to create fluid: " + e.getMessage(),
          "Check component names and compositions");
    }

    try {
      java.util.List<String> modelWarnings = FlashRunner.modelWarnings(fluid);
      // Run flash to initialize the fluid
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      ops.TPflash();
      fluid.initProperties();

      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("standard", standard);

      JsonObject data = runStandard(fluid, standard, input);
      result.add("data", data);
      result.add("results", data);
      addComponentWarnings(result, data);
      if (!modelWarnings.isEmpty()) {
        JsonArray warnings = result.has("warnings") ? result.getAsJsonArray("warnings") : new JsonArray();
        modelWarnings.forEach(warnings::add);
        result.add("warnings", warnings);
        result.add("qualityGate", ApiEnvelope.qualityGate("warning", modelWarnings.get(0), true));
      }

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("standards: " + standard);
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      result.add("provenance", GSON.toJsonTree(provenance));

      return GSON.toJson(result);
    } catch (Exception e) {
      return errorJson("STANDARDS_ERROR", "Standards calculation failed: " + e.getMessage(),
          "Check fluid definition and standard-specific parameters");
    }
  }

  /**
   * Routes to the appropriate standard calculation.
   *
   * @param fluid the initialized fluid system
   * @param standard the standard name
   * @param input the full JSON input for standard-specific parameters
   * @return JSON object with standard results
   */
  private static JsonObject runStandard(SystemInterface fluid, String standard, JsonObject input) {
    switch (standard) {
    case "ISO6976":
      return runISO6976(fluid, input, false);
    case "ISO6976_2016":
      return runISO6976(fluid, input, true);
    case "ASTM_D86":
      readConfig(standard, input);
      return runASTM_D86(fluid);
    default:
      return runWithFields(fluid, standard, input);
    }
  }

  /**
   * Runs a standard and reads its result fields.
   *
   * @param fluid the initialized fluid
   * @param standard the standard name
   * @param input the full JSON input
   * @return named values, and the limits of the specification when the standard has any
   */
  private static JsonObject runWithFields(SystemInterface fluid, String standard, JsonObject input) {
    JsonObject config = readConfig(standard, input);
    StandardInterface calculation = createStandard(standard, fluid);
    configure(calculation, fluid, config, input.has("pressure") || input.has("pressure_bara"));
    calculation.calculate();

    JsonObject data = new JsonObject();
    List<String> missing = new ArrayList<>();
    for (String[] field : RESULT_FIELDS.get(standard)) {
      double value = calculation.getValue(field[1]);
      boolean optional = field[0].endsWith("?");
      String name = optional ? field[0].substring(0, field[0].length() - 1) : field[0];
      if (Double.isFinite(value)) {
        data.addProperty(name, value);
      } else if (!optional) {
        missing.add(name);
      }
    }
    if (!missing.isEmpty()) {
      throw new IllegalArgumentException(
          standard + " gave no value for " + String.join(", ", missing) + ". " + adviceForMissingValue(standard));
    }
    if ("ISO6578".equals(standard) && data.get("density_kg_m3").getAsDouble() < 350.0) {
      throw new IllegalArgumentException("ISO 6578 is for LNG, and the fluid is not liquid at "
          + (fluid.getTemperature() - 273.15) + " C. Give the temperature of the LNG, for example -162 C");
    }
    addLimits(data, calculation, standard);
    return data;
  }

  /**
   * Explains why a standard can lack a value.
   *
   * @param standard the standard name
   * @return advice for the user
   */
  private static String adviceForMissingValue(String standard) {
    switch (standard) {
    case "ISO18453":
      return "The gas must have water";
    case "ASTM_D2500":
    case "ASTM_D97":
      return "The oil must have wax-forming components";
    default:
      return "Check the composition and the conditions";
    }
  }

  /**
   * Adds the result of the specification check.
   *
   * @param data result to extend
   * @param calculation calculated standard
   * @param standard the standard name
   */
  private static void addLimits(JsonObject data, StandardInterface calculation, String standard) {
    List<SpecificationLimit> limits = calculation.getSpecificationLimits();
    if (limits.isEmpty()) {
      data.addProperty("specificationCheck", "not evaluated: " + standard + " has no specification limits");
      if (standard.startsWith("AGA")) {
        data.addProperty("withinMethodRange", calculation.isOnSpec());
      }
      return;
    }
    JsonArray rows = new JsonArray();
    for (SpecificationLimit limit : limits) {
      JsonObject row = new JsonObject();
      row.addProperty("property", limit.getProperty());
      row.addProperty("value", limit.getValue());
      row.addProperty("unit", limit.getUnit());
      if (!Double.isNaN(limit.getMinimum())) {
        row.addProperty("minimum", limit.getMinimum());
      }
      if (!Double.isNaN(limit.getMaximum())) {
        row.addProperty("maximum", limit.getMaximum());
      }
      row.addProperty("pass", limit.isMet());
      rows.add(row);
    }
    data.addProperty("isOnSpec", calculation.isOnSpec());
    data.add("specificationLimits", rows);
  }

  /**
   * Reads {@code standardConfig} and refuses unknown and missing fields.
   *
   * @param standard the standard name
   * @param input the full JSON input
   * @return configuration, empty when it is not given
   */
  private static JsonObject readConfig(String standard, JsonObject input) {
    if (input.has("standardConfig") && !input.get("standardConfig").isJsonObject()) {
      throw new IllegalArgumentException(standard + " standardConfig must be an object");
    }
    JsonObject config = input.has("standardConfig") ? input.getAsJsonObject("standardConfig") : new JsonObject();
    List<String> known = new ArrayList<>();
    for (String field : getConfigFields(standard)) {
      boolean required = field.endsWith("!");
      String name = required ? field.substring(0, field.length() - 1) : field;
      known.add(name);
      if (required && !config.has(name)) {
        throw new IllegalArgumentException(standard + " needs standardConfig." + name);
      }
    }
    for (String field : config.keySet()) {
      if (!known.contains(field)) {
        throw new IllegalArgumentException("Unknown " + standard + " standardConfig field: " + field + ". "
            + (known.isEmpty() ? "This standard has no options" : "Use " + String.join(", ", known)));
      }
    }
    return config;
  }

  /**
   * Reads a number that must be above zero.
   *
   * @param config configuration
   * @param field field name
   * @return value
   */
  private static double positive(JsonObject config, String field) {
    double value = config.get(field).getAsDouble();
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException("standardConfig." + field + " must be above zero, was " + value);
    }
    return value;
  }

  /**
   * Sets the options of a standard.
   *
   * @param calculation standard to configure
   * @param fluid fluid at the conditions of the request
   * @param config checked configuration
   * @param pressureGiven true when the request has a pressure
   */
  private static void configure(StandardInterface calculation, SystemInterface fluid, JsonObject config,
      boolean pressureGiven) {
    if (calculation instanceof Standard_AGA3) {
      Standard_AGA3 meter = (Standard_AGA3) calculation;
      meter.setOrificeDimensions(positive(config, "orificeDiameter_mm") / 1000.0,
          positive(config, "pipeDiameter_mm") / 1000.0);
      meter.setDifferentialPressure(positive(config, "differentialPressure_mbar") * 100.0);
      meter.setStaticPressure(fluid.getPressure() * 1.0e5);
      meter.setFlowingTemperature(fluid.getTemperature());
      if (config.has("tapType")) {
        meter.setTapType(choice(config, "tapType", "flange", "corner", "D-D/2"));
      }
    } else if (calculation instanceof Standard_AGA7) {
      Standard_AGA7 meter = (Standard_AGA7) calculation;
      meter.setPipeDiameter(positive(config, "pipeDiameter_mm") / 1000.0);
      meter.setMeasuredVelocity(positive(config, "velocity_m_s"));
      meter.setFlowingConditions(fluid.getPressure(), fluid.getTemperature());
      if (config.has("measuredSpeedOfSound_m_s")) {
        meter.setMeasuredSpeedOfSound(positive(config, "measuredSpeedOfSound_m_s"));
      }
      if (config.has("maxSpeedOfSoundDeviation_percent")) {
        meter.setSOSDeviationLimit(positive(config, "maxSpeedOfSoundDeviation_percent"));
      }
    } else if (calculation instanceof Standard_ISO15112) {
      Standard_ISO15112 energy = (Standard_ISO15112) calculation;
      energy.setVolumeFlowRate(positive(config, "volumeFlowRate_Sm3_h"));
      if (config.has("accumulationPeriod_h")) {
        energy.setAccumulationPeriod(positive(config, "accumulationPeriod_h"));
      }
    } else if (calculation instanceof Standard_ISO13443) {
      double from = config.has("fromTemperature_C") ? config.get("fromTemperature_C").getAsDouble() : 15.0;
      double to = config.has("toTemperature_C") ? config.get("toTemperature_C").getAsDouble() : 0.0;
      ((Standard_ISO13443) calculation).setConversionConditions(from + 273.15, 101.325, to + 273.15, 101.325);
    } else if (calculation instanceof Standard_ISO18453) {
      Standard_ISO18453 dewPoint = (Standard_ISO18453) calculation;
      if (pressureGiven) {
        dewPoint.setPressure(fluid.getPressure());
      }
      if (config.has("maxWaterDewPoint_C")) {
        dewPoint.setDewPointTemperatureSpec(config.get("maxWaterDewPoint_C").getAsDouble());
      }
    } else if (calculation instanceof Standard_ISO14687 && config.has("grade")) {
      ((Standard_ISO14687) calculation).setGrade(choice(config, "grade", "A", "B", "C", "D", "E"));
    } else if (calculation instanceof Standard_EN16723 && config.has("part")) {
      ((Standard_EN16723) calculation).setPart(Integer.parseInt(choice(config, "part", "1", "2")));
    } else if (calculation instanceof Standard_EN16726) {
      if (config.has("networkType")) {
        ((Standard_EN16726) calculation).setNetworkType(choice(config, "networkType", "transmission", "distribution"));
      }
      if (config.has("maxHydrogen_molPercent")) {
        ((Standard_EN16726) calculation).setH2Limit(config.get("maxHydrogen_molPercent").getAsDouble());
      }
    } else if (calculation instanceof Standard_ASTM_D6377 && config.has("referenceTemperature_C")) {
      ((Standard_ASTM_D6377) calculation).setReferenceTemperature(config.get("referenceTemperature_C").getAsDouble(),
          "C");
    } else if (calculation instanceof Standard_BSW) {
      if (config.has("maxBSW_volPercent")) {
        ((Standard_BSW) calculation).setMaxBSW(config.get("maxBSW_volPercent").getAsDouble());
      }
      if (config.has("measurementTemperature_C")) {
        ((Standard_BSW) calculation).setMeasurementTemperatureC(config.get("measurementTemperature_C").getAsDouble());
      }
    }
  }

  /**
   * Reads a text that must be one of a few.
   *
   * @param config configuration
   * @param field field name
   * @param allowed accepted values
   * @return value
   */
  private static String choice(JsonObject config, String field, String... allowed) {
    String value = config.get(field).getAsString();
    if (!Arrays.asList(allowed).contains(value)) {
      throw new IllegalArgumentException(
          "standardConfig." + field + " must be one of " + String.join(", ", allowed) + ", was " + value);
    }
    return value;
  }

  /**
   * Runs ISO 6976 gas quality calculation.
   *
   * @param fluid the initialized fluid
   * @param input the JSON input with optional reference conditions
   * @param use2016 whether to use the 2016 edition
   * @return JSON with calorific values, Wobbe index, density
   */
  private static JsonObject runISO6976(SystemInterface fluid, JsonObject input, boolean use2016) {
    if (input.has("standardConfig")) {
      if (!input.get("standardConfig").isJsonObject()) {
        throw new IllegalArgumentException("ISO 6976 standardConfig must be an object");
      }
      JsonObject config = input.getAsJsonObject("standardConfig");
      for (String key : config.keySet()) {
        if (!"volumeReferenceTemperature_C".equals(key) && !"energyReferenceTemperature_C".equals(key)
            && !"calculationType".equals(key)) {
          throw new IllegalArgumentException("Unknown ISO 6976 standardConfig field: " + key);
        }
        if (input.has(key) && !input.get(key).equals(config.get(key))) {
          throw new IllegalArgumentException("Conflicting ISO 6976 values for " + key);
        }
        input.add(key, config.get(key));
      }
    }
    double volRefT = input.has("volumeReferenceTemperature_C") ? input.get("volumeReferenceTemperature_C").getAsDouble()
        : 15.0;
    double energyRefT = input.has("energyReferenceTemperature_C")
        ? input.get("energyReferenceTemperature_C").getAsDouble()
        : 15.0;
    String calcType = input.has("calculationType") ? input.get("calculationType").getAsString() : "volume";
    if (!"volume".equals(calcType) && !"mass".equals(calcType) && !"molar".equals(calcType)) {
      throw new IllegalArgumentException("ISO 6976 calculationType must be volume, mass or molar");
    }

    neqsim.standards.gasquality.Standard_ISO6976 iso;
    if (use2016) {
      iso = new neqsim.standards.gasquality.Standard_ISO6976_2016(fluid, volRefT, energyRefT, calcType);
    } else {
      iso = new neqsim.standards.gasquality.Standard_ISO6976(fluid, volRefT, energyRefT, calcType);
    }
    iso.calculate();

    JsonObject data = new JsonObject();
    String unit = iso.getUnit("SuperiorCalorificValue");
    String basis = unit.substring(unit.indexOf('/') + 1);
    data.addProperty("edition", use2016 ? 2016 : 1995);
    data.addProperty("calculationType", iso.getReferenceType());
    data.addProperty("energyUnit", unit);
    double superiorCalorific = iso.getValue("SuperiorCalorificValue");
    double inferiorCalorific = iso.getValue("InferiorCalorificValue");
    double superiorWobbe = iso.getValue("SuperiorWobbeIndex");
    double inferiorWobbe = iso.getValue("InferiorWobbeIndex");
    data.addProperty("superiorCalorificValue_MJ_" + basis, superiorCalorific / 1000.0);
    data.addProperty("inferiorCalorificValue_MJ_" + basis, inferiorCalorific / 1000.0);
    data.addProperty("superiorCalorificValue_kJ_" + basis, superiorCalorific);
    data.addProperty("inferiorCalorificValue_kJ_" + basis, inferiorCalorific);
    data.addProperty("superiorWobbeIndex_MJ_" + basis, superiorWobbe / 1000.0);
    data.addProperty("inferiorWobbeIndex_MJ_" + basis, inferiorWobbe / 1000.0);
    data.addProperty("superiorWobbeIndex", superiorWobbe);
    data.addProperty("inferiorWobbeIndex", inferiorWobbe);
    data.addProperty("relativeDensity", iso.getValue("RelativeDensity"));
    data.addProperty("molarMass_kg_kmol", iso.getValue("MolarMass"));
    data.addProperty("compressionFactor", iso.getValue("CompressionFactor"));
    // ISO 6976 is a calculation method without limits, so there is no specification to be on or off.
    data.addProperty("specificationCheck", "not evaluated: ISO 6976 has no specification limits");
    data.add("componentsNotDefinedByStandard", GSON.toJsonTree(iso.getComponentsNotDefinedByStandard()));
    data.add("componentsWithoutHeatingValue", GSON.toJsonTree(iso.getComponentsWithoutHeatingValue()));
    data.addProperty("volumeReferenceTemperature_C", iso.getVolRefT());
    data.addProperty("energyReferenceTemperature_C", iso.getEnergyRefT());
    return data;
  }

  /**
   * Adds warnings and a quality gate when the ISO 6976 result has components that the standard does not list. The reply
   * is unchanged for other results.
   *
   * @param result the reply to extend
   * @param data the calculated values, with the component lists of ISO 6976
   */
  private static void addComponentWarnings(JsonObject result, JsonObject data) {
    if (!data.has("componentsNotDefinedByStandard")
        || data.getAsJsonArray("componentsNotDefinedByStandard").size() == 0) {
      return;
    }
    JsonArray warnings = new JsonArray();
    warnings.add("Not listed in ISO 6976, so their contribution is estimated (zero heating value when they can not "
        + "burn): " + joinNames(data.getAsJsonArray("componentsNotDefinedByStandard")));
    JsonArray missing = data.getAsJsonArray("componentsWithoutHeatingValue");
    if (missing.size() > 0) {
      warnings.add("No heating value found, counted as zero, so calorific values and Wobbe index can be too low: "
          + joinNames(missing));
    }
    result.add("warnings", warnings);
    result.add("qualityGate",
        ApiEnvelope.qualityGate("warning", "ISO 6976 calculated with components outside the standard", true));
  }

  /**
   * Joins component names for a message.
   *
   * @param names array of names
   * @return the names separated by commas
   */
  private static String joinNames(JsonArray names) {
    StringBuilder text = new StringBuilder();
    for (JsonElement name : names) {
      text.append(text.length() == 0 ? "" : ", ").append(name.getAsString());
    }
    return text.toString();
  }

  /**
   * Runs ASTM D86 distillation curve calculation.
   *
   * @param fluid the initialized fluid
   * @return JSON with distillation curve and temperatures
   */
  private static JsonObject runASTM_D86(SystemInterface fluid) {
    neqsim.standards.oilquality.Standard_ASTM_D86 d86 = new neqsim.standards.oilquality.Standard_ASTM_D86(fluid);
    d86.calculate();
    JsonObject data = new JsonObject();
    data.addProperty("IBP_C", d86.getValue("IBP", "C"));
    data.addProperty("T10_C", d86.getValue("T10", "C"));
    data.addProperty("T50_C", d86.getValue("T50", "C"));
    data.addProperty("T90_C", d86.getValue("T90", "C"));
    data.addProperty("FBP_C", d86.getValue("FBP", "C"));
    // Distillation curve
    double[][] curve = d86.getDistillationCurve();
    if (curve != null) {
      JsonArray curveArr = new JsonArray();
      for (int i = 0; i < curve.length; i++) {
        JsonObject pt = new JsonObject();
        pt.addProperty("volumePercent", curve[i][0]);
        pt.addProperty("temperature_K", curve[i][1] + 273.15);
        pt.addProperty("temperature_C", curve[i][1]);
        curveArr.add(pt);
      }
      data.add("distillationCurve", curveArr);
    }
    return data;
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Utility methods (same as other runners)
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Creates a fluid system for the given EOS model.
   *
   * @param model EOS model name
   * @param tempK temperature in Kelvin
   * @param pBara pressure in bara
   * @return the fluid system
   */
  private static SystemInterface createFluid(String model, double tempK, double pBara) {
    switch (model.toUpperCase()) {
    case "PR":
      return new SystemPrEos(tempK, pBara);
    case "CPA":
      return new SystemSrkCPAstatoil(tempK, pBara);
    case "GERG2008":
      return new SystemGERG2008Eos(tempK, pBara);
    case "PCSAFT":
      return new SystemPCSAFT(tempK, pBara);
    case "UMRPRU":
      return new SystemUMRPRUMCEos(tempK, pBara);
    default:
      return new SystemSrkEos(tempK, pBara);
    }
  }

  /**
   * Parses temperature from JSON element.
   *
   * @param element the JSON element
   * @return temperature in Kelvin
   */
  private static double parseTemperature(JsonElement element) {
    if (element.isJsonPrimitive()) {
      return element.getAsDouble();
    }
    JsonObject obj = element.getAsJsonObject();
    double value = obj.get("value").getAsDouble();
    String unit = obj.has("unit") ? obj.get("unit").getAsString() : "K";
    switch (unit) {
    case "C":
      return value + 273.15;
    case "F":
      return (value - 32.0) * 5.0 / 9.0 + 273.15;
    case "K":
      return value;
    default:
      throw new IllegalArgumentException("Unknown temperature unit " + unit + ". Use K, C or F");
    }
  }

  /**
   * Parses pressure from JSON element.
   *
   * @param element the JSON element
   * @return pressure in bara
   */
  private static double parsePressure(JsonElement element) {
    if (element.isJsonPrimitive()) {
      return element.getAsDouble();
    }
    JsonObject obj = element.getAsJsonObject();
    double value = obj.get("value").getAsDouble();
    String unit = obj.has("unit") ? obj.get("unit").getAsString() : "bara";
    switch (unit) {
    case "barg":
      return value + 1.01325;
    case "Pa":
      return value / 100000.0;
    case "kPa":
      return value / 100.0;
    case "MPa":
      return value * 10.0;
    case "psi":
      return value / 14.503774;
    case "atm":
      return value * 1.01325;
    case "bara":
      return value;
    default:
      throw new IllegalArgumentException(
          "Unknown pressure unit " + unit + ". Use bara, barg, Pa, kPa, MPa, psi or atm");
    }
  }

  /**
   * Creates a standard error JSON string.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @return the error JSON string
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    err.addProperty("remediation", remediation);
    errors.add(err);
    error.add("errors", errors);
    return GSON.toJson(error);
  }

  /**
   * Creates a standard by name.
   *
   * @param name the standard name (e.g. "AGA3" or "ASTM_D445")
   * @param fluid the fluid system
   * @return the standard
   */
  private static StandardInterface createStandard(String name, SystemInterface fluid) {
    switch (name) {
    case "ISO12213":
      return new neqsim.standards.gasquality.Standard_ISO12213(fluid);
    case "ISO13443":
      return new Standard_ISO13443(fluid);
    case "ISO18453":
      return new Standard_ISO18453(fluid);
    case "ISO14687":
      return new Standard_ISO14687(fluid);
    case "ISO15112":
      return new Standard_ISO15112(fluid);
    case "ISO6578":
      return new neqsim.standards.gasquality.Standard_ISO6578(fluid);
    case "AGA3":
      return new Standard_AGA3(fluid);
    case "AGA7":
      return new Standard_AGA7(fluid);
    case "GPA2145":
      return new neqsim.standards.gasquality.Standard_GPA2145(fluid);
    case "GPA2172":
      return new neqsim.standards.gasquality.Standard_GPA2172(fluid);
    case "EN16723":
      return new Standard_EN16723(fluid);
    case "EN16726":
      return new Standard_EN16726(fluid);
    case "ASTM_D445":
      return new neqsim.standards.oilquality.Standard_ASTM_D445(fluid);
    case "ASTM_D2500":
      return new neqsim.standards.oilquality.Standard_ASTM_D2500(fluid);
    case "ASTM_D4052":
      return new neqsim.standards.oilquality.Standard_ASTM_D4052(fluid);
    case "ASTM_D4294":
      return new neqsim.standards.oilquality.Standard_ASTM_D4294(fluid);
    case "ASTM_D6377":
      return new Standard_ASTM_D6377(fluid);
    case "ASTM_D97":
      return new neqsim.standards.oilquality.Standard_ASTM_D97(fluid);
    case "BSW":
      return new Standard_BSW(fluid);
    default:
      throw new IllegalArgumentException("Unknown standard: " + name);
    }
  }
}
