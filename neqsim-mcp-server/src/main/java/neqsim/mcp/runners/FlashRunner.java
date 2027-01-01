package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.FlashRequest;
import neqsim.mcp.model.FlashResult;
import neqsim.mcp.model.ResultProvenance;
import neqsim.mcp.model.ValueWithUnit;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.util.readwrite.FluidResponse;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermo.util.DenseCo2DensityCheck;
import neqsim.thermo.util.DensePhaseClassifier;
import neqsim.thermo.util.IdealGasHeatCapacityCheck;
import neqsim.thermo.util.SolidFormationCheck;
import neqsim.thermo.util.gerg.ReferenceFluidMapping;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.NoDewPointException;

/**
 * Stateless flash calculation runner for MCP integration.
 *
 * <p>
 * Accepts a JSON string describing a fluid and flash specification, performs the flash calculation, and returns a JSON
 * string with the results including per-phase properties, compositions, and conditions. Uses the same standard response
 * envelope as the process simulation pipeline.
 * </p>
 *
 * <h2>Supported Flash Types:</h2>
 * <ul>
 * <li>{@code TP} — Temperature-Pressure flash (default)</li>
 * <li>{@code PH} — Pressure-Enthalpy flash</li>
 * <li>{@code PS} — Pressure-Entropy flash</li>
 * <li>{@code TV} — Temperature-Volume flash</li>
 * <li>{@code dewPointT} — Dew point temperature at given pressure</li>
 * <li>{@code dewPointP} — Dew point pressure at given temperature</li>
 * <li>{@code bubblePointT} — Bubble point temperature at given pressure</li>
 * <li>{@code
 * bubblePointP} — Bubble point pressure at given temperature</li>
 * <li>{@code hydrateTP} — Hydrate equilibrium temperature at given pressure</li>
 * </ul>
 *
 * <h2>Input JSON Format:</h2>
 *
 * <pre>{@code { "model": "SRK", "temperature": {"value": 25.0, "unit": "C"}, "pressure": {"value":
 * 50.0, "unit": "bara"}, "flashType": "TP", "components": {"methane": 0.85, "ethane": 0.10,
 * "propane": 0.05}, "mixingRule": "classic", "enthalpy": {"value": -5000.0, "unit": "J/mol"},
 * "entropy": {"value": 100.0, "unit": "J/molK"}, "volume": {"value": 0.001, "unit": "m3/mol"} }
 * }</pre>
 *
 * @author Even Solbraa @version 1.0
 */
public class FlashRunner {

  /** Default temperature used when the request omits a temperature, in kelvin. */
  private static final double DEFAULT_TEMPERATURE_K = 288.15;

  /** Default pressure used when the request omits a pressure, in bara. */
  private static final double DEFAULT_PRESSURE_BARA = 1.01325;

  /** Flash types where the temperature is given, and not only a start value for the solution. */
  private static final List<String> NEEDS_TEMPERATURE = List.of("TP", "TV", "dewPointP", "bubblePointP");

  /** Flash types where the pressure is given, and not only a start value for the solution. */
  private static final List<String> NEEDS_PRESSURE = List.of("TP", "PH", "PS", "dewPointT", "bubblePointT",
      "hydrateTP");

  /** Volume convention used when interpreting a TV flash result. */
  private static final String TV_VOLUME_BASIS = "volume with volume correction: mass divided by the reported density";

  /** JSON serializer used for flash requests and responses. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /** Flash type names accepted by the runner, including long-form aliases. */
  private static final List<String> SUPPORTED_FLASH_TYPES = Collections
      .unmodifiableList(Arrays.asList("TP", "PH", "PS", "TV", "dewPointT", "dewPointP", "bubblePointT", "bubblePointP",
          "hydrateTP", "dewPointTemperature", "dewPointPressure", "bubblePointTemperature", "bubblePointPressure"));

  /** Thermodynamic model names accepted by the runner. */
  private static final List<String> SUPPORTED_MODELS = Collections
      .unmodifiableList(Arrays.asList("SRK", "PR", "CPA", "ECPA", "GERG2008", "PCSAFT", "UMRPRU"));

  /** What to do when the density of dense CO2 is poor. A CPA user needs the other model for the water. */
  static final String DENSE_CO2_ADVICE = "Use GERG2008 for the density of dense CO2. With water, keep CPA for the "
      + "water content and the phases";

  /** What to do when ice or dry ice is missing in a result. */
  static final String SOLID_ADVICE = "Set solidPhaseCheck to \"water\" for ice or \"CO2\" for dry ice in the fluid to "
      + "calculate the solid";

  /** Flash types that can look for a solid. */
  private static final List<String> SOLID_FLASH_TYPES = List.of("TP", "PH", "PS");

  /** Flash types that find the stable phases at a given state, where a third phase can exist. */
  private static final List<String> STATE_FLASH_TYPES = Collections
      .unmodifiableList(Arrays.asList("TP", "PH", "PS", "TV"));

  /** Mole fraction of water and of hydrocarbons that can not both be exceeded in one real liquid. */
  private static final double MAX_MUTUAL_SOLUBILITY = 0.1;

  /** Highest temperature in K where water and liquid hydrocarbons are treated as immiscible. */
  private static final double MAX_IMMISCIBLE_TEMPERATURE_K = 473.15;

  /** Largest accepted difference from a PH target in J/mol. It is at most about 0.05 K. */
  private static final double ENTHALPY_TOLERANCE_J_PER_MOL = 1.0;

  /** Largest accepted difference from a PS target in J/molK. It is about 1 J/mol at 300 K. */
  private static final double ENTROPY_TOLERANCE_J_PER_MOL_K = 0.003;

  /** Extra accepted difference relative to a PH or PS target, for targets with a large absolute value. */
  private static final double RELATIVE_TARGET_TOLERANCE = 1.0e-6;

  /**
   * Private constructor — all methods are static.
   */
  private FlashRunner() {
  }

  /**
   * Explains which default conditions a flash uses because the input does not give them.
   *
   * @param input flash input in the form of the runner
   * @return one warning for each missing condition that the flash type needs
   */
  static List<String> missingConditionWarnings(JsonObject input) {
    String flashType = normalizeFlashType(input.has("flashType") ? input.get("flashType").getAsString() : "TP");
    List<String> missing = new ArrayList<>();
    if (NEEDS_TEMPERATURE.contains(flashType) && !input.has("temperature")) {
      missing.add("No 'temperature' was given, so the " + flashType + " flash uses " + DEFAULT_TEMPERATURE_K + " K.");
    }
    if (NEEDS_PRESSURE.contains(flashType) && !input.has("pressure")) {
      missing.add("No 'pressure' was given, so the " + flashType + " flash uses " + DEFAULT_PRESSURE_BARA + " bara.");
    }
    return missing;
  }

  /**
   * Runs a flash calculation from a JSON input string.
   *
   * @param json the JSON flash specification
   * @return a JSON string with status, fluid properties, or errors
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty", "Provide a valid JSON flash specification");
    }

    JsonObject input;
    try {
      input = FlatArguments.toRunnerInput(JsonParser.parseString(json).getAsJsonObject());
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    long startTime = System.currentTimeMillis();
    List<String> warnings = new ArrayList<>();

    TransportModels transport;
    try {
      transport = TransportModels.parse(input);
    } catch (IllegalArgumentException e) {
      return errorJson("TRANSPORT_MODEL_ERROR", e.getMessage(), "Use a supported transport model or omit the field.");
    }

    // --- Parse model ---
    String model = "SRK";
    if (input.has("model")) {
      model = input.get("model").getAsString().toUpperCase();
    }
    if (!SUPPORTED_MODELS.contains(model)) {
      return errorJson("UNKNOWN_MODEL", "Unknown thermodynamic model: " + model, "Use one of: " + SUPPORTED_MODELS);
    }

    // --- Parse temperature ---
    double temperatureK = DEFAULT_TEMPERATURE_K;
    if (input.has("temperature")) {
      temperatureK = parseTemperature(input.get("temperature"));
      if (Double.isNaN(temperatureK)) {
        return errorJson("TEMPERATURE_ERROR", "Invalid temperature specification",
            "Provide {\"value\": 25.0, \"unit\": \"C\"} or a number (Kelvin)");
      }
    }

    // --- Parse pressure ---
    double pressureBara = DEFAULT_PRESSURE_BARA;
    if (input.has("pressure")) {
      pressureBara = parsePressure(input.get("pressure"));
      if (Double.isNaN(pressureBara)) {
        return errorJson("PRESSURE_ERROR", "Invalid pressure specification",
            "Provide {\"value\": 50.0, \"unit\": \"bara\"} or a number (bara)");
      }
    }

    // --- Parse flash type ---
    String flashType = "TP";
    if (input.has("flashType")) {
      flashType = input.get("flashType").getAsString();
    }
    if (!SUPPORTED_FLASH_TYPES.contains(flashType)) {
      return errorJson("UNKNOWN_FLASH_TYPE", "Unknown flash type: " + flashType,
          "Use one of: " + SUPPORTED_FLASH_TYPES);
    }
    flashType = normalizeFlashType(flashType);
    warnings.addAll(missingConditionWarnings(input));

    // --- Parse components ---
    if (!input.has("components")) {
      return errorJson("MISSING_COMPONENTS", "No 'components' specified",
          "Provide a components map, e.g. {\"methane\": 0.85, \"ethane\": 0.15}");
    }
    JsonObject componentsJson = input.getAsJsonObject("components");
    Map<String, Double> components = new HashMap<>();
    for (Map.Entry<String, JsonElement> entry : componentsJson.entrySet()) {
      String name = entry.getKey();
      if (!ComponentQuery.isValid(name)) {
        return errorJson("UNKNOWN_COMPONENT", ComponentQuery.unknownMessage(name),
            "Use searchComponents to find valid component names");
      }
      components.put(name, entry.getValue().getAsDouble());
    }
    if (components.isEmpty()) {
      return errorJson("MISSING_COMPONENTS", "Components map is empty", "Provide at least one component");
    }

    // --- Parse mixing rule ---
    String mixingRule = FluidDefaults.resolveMixingRule(input, model);
    addApplicabilityWarnings(warnings, model, pressureBara, components);

    // --- Parse optional flash specs ---
    double enthalpySpec = Double.NaN;
    String enthalpyUnit = "J/mol";
    if (input.has("enthalpy")) {
      JsonElement enthEl = input.get("enthalpy");
      if (enthEl.isJsonObject()) {
        JsonObject enthObj = enthEl.getAsJsonObject();
        enthalpySpec = enthObj.get("value").getAsDouble();
        if (enthObj.has("unit")) {
          enthalpyUnit = enthObj.get("unit").getAsString();
        }
      } else {
        enthalpySpec = enthEl.getAsDouble();
      }
    }

    double entropySpec = Double.NaN;
    String entropyUnit = "J/molK";
    if (input.has("entropy")) {
      JsonElement entEl = input.get("entropy");
      if (entEl.isJsonObject()) {
        JsonObject entObj = entEl.getAsJsonObject();
        entropySpec = entObj.get("value").getAsDouble();
        if (entObj.has("unit")) {
          entropyUnit = entObj.get("unit").getAsString();
        }
      } else {
        entropySpec = entEl.getAsDouble();
      }
    }

    double volumeSpec = Double.NaN;
    String volumeUnit = "m3/mol";
    if (input.has("volume")) {
      JsonElement volEl = input.get("volume");
      if (volEl.isJsonObject()) {
        JsonObject volObj = volEl.getAsJsonObject();
        volumeSpec = volObj.get("value").getAsDouble();
        if (volObj.has("unit")) {
          volumeUnit = volObj.get("unit").getAsString();
        }
      } else {
        volumeSpec = volEl.getAsDouble();
      }
    }

    // --- Create fluid ---
    SystemInterface fluid;
    try {
      fluid = prepareFlash(model, temperatureK, pressureBara, flashType, mixingRule, components);
      if (input.has("solidPhaseCheck") && !input.get("solidPhaseCheck").isJsonNull()) {
        selectSolid(fluid, input.get("solidPhaseCheck").getAsString(), flashType);
      }
      warnings.addAll(modelWarnings(fluid));
    } catch (Exception e) {
      return errorJson("FLUID_ERROR", "Failed to create fluid: " + e.getMessage(),
          "Check component names and fluid parameters");
    }

    // --- Run flash ---
    try {
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);

      switch (flashType) {
      case "TP":
        ops.TPflash();
        break;
      case "PH":
        if (Double.isNaN(enthalpySpec)) {
          return errorJson("MISSING_SPEC", "PH flash requires 'enthalpy' specification",
              "Provide enthalpy as {\"value\": -5000.0, \"unit\": \"J/mol\"} or a number");
        }
        ops.PHflash(enthalpySpec, enthalpyUnit);
        break;
      case "PS":
        if (Double.isNaN(entropySpec)) {
          return errorJson("MISSING_SPEC", "PS flash requires 'entropy' specification",
              "Provide entropy as {\"value\": 100.0, \"unit\": \"J/molK\"} or a number");
        }
        ops.PSflash(entropySpec, entropyUnit);
        break;
      case "TV":
        if (Double.isNaN(volumeSpec)) {
          return errorJson("MISSING_SPEC", "TV flash requires 'volume' specification",
              "Provide volume as {\"value\": 0.001, \"unit\": \"m3/mol\"} or a number");
        }
        ops.TVflashCorrectedVolume(volumeSpec, volumeUnit);
        break;
      case "dewPointT":
        ops.dewPointTemperatureFlash();
        break;
      case "dewPointP":
        ops.dewPointPressureFlash();
        break;
      case "bubblePointT":
        ops.bubblePointTemperatureFlash();
        break;
      case "bubblePointP":
        ops.bubblePointPressureFlash();
        break;
      case "hydrateTP":
        fluid.setHydrateCheck(true);
        ops.hydrateFormationTemperature();
        break;
      default:
        return errorJson("UNKNOWN_FLASH_TYPE", "Unknown flash type: " + flashType,
            "Use one of: " + SUPPORTED_FLASH_TYPES);
      }

      // Initialize all properties (thermo + transport)
      if ("ECPA".equals(model)) {
        ElectrolyteFlash.checkPhase(fluid);
      }
      fluid.initProperties();
      transport.apply(fluid);
      if ("PH".equals(flashType)) {
        requireEnthalpy(fluid, enthalpySpec, enthalpyUnit);
      } else if ("PS".equals(flashType)) {
        requireEntropy(fluid, entropySpec, entropyUnit);
      }
      addUnsplitWaterWarning(warnings, fluid, flashType);
      denseCo2DensityWarning(fluid).ifPresent(warnings::add);
      if (STATE_FLASH_TYPES.contains(flashType)) {
        warnings.addAll(missingSolidWarnings(fluid));
      }
    } catch (Exception e) {
      return errorJson("FLASH_ERROR", "Flash calculation failed (" + flashType + "): " + e.getMessage(),
          flashRemediation(e, "Check that inputs are physically reasonable. "
              + "For PH/PS flashes, ensure spec values are reachable for this fluid."));
    }

    // --- Build response ---
    try {
      FluidResponse fluidResponse = new FluidResponse("flash-result", fluid);
      if ("ECPA".equals(model)) {
        ElectrolyteFlash.report(fluid, fluidResponse);
      }
      String fluidJson = GSON.toJson(fluidResponse);

      JsonObject result = new JsonObject();
      result.addProperty("status", "success");

      // Flash metadata
      JsonObject meta = new JsonObject();
      meta.addProperty("model", model);
      meta.addProperty("flashType", flashType);
      meta.addProperty("numberOfPhases", fluid.getNumberOfPhases());
      meta.addProperty("multiPhaseCheck", fluid.doMultiPhaseCheck());
      meta.addProperty("solidPhaseCheck", fluid.doSolidPhaseCheck());
      if ("TV".equals(flashType)) {
        meta.addProperty("volumeBasis", TV_VOLUME_BASIS);
      }
      JsonArray phaseNames = new JsonArray();
      for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
        phaseNames.add(fluid.getPhase(i).getPhaseTypeName());
      }
      meta.add("phases", phaseNames);
      meta.add("denseFluid", GSON.toJsonTree(denseFluidFlags(fluid)));
      meta.add("transportModels", transport.describe(fluid, warnings));
      result.add("flash", meta);

      // Fluid data
      JsonObject fluidObj = JsonParser.parseString(fluidJson).getAsJsonObject();
      addCompatibilityFields(fluidObj, fluid);
      result.add("fluid", fluidObj);

      // Provenance (trust metadata)
      ResultProvenance provenance = ResultProvenance.forFlash(model, flashType, mixingRule);
      provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runFlash"));
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      provenance.addValidationPassed("component_names_verified");
      provenance.addValidationPassed("flash_converged");
      for (String warning : warnings) {
        provenance.addApplicabilityWarning(warning);
      }
      result.add("provenance", GSON.toJsonTree(provenance));

      JsonObject data = new JsonObject();
      data.add("flash", meta);
      data.add("fluid", fluidObj);
      result.add("data", data);

      // Warnings
      if (!warnings.isEmpty()) {
        JsonArray warnArray = new JsonArray();
        for (String w : warnings) {
          warnArray.add(w);
        }
        result.add("warnings", warnArray);
      }

      ApiEnvelope.applyStandardFields(result, "runFlash", provenance,
          ApiEnvelope.validationStatus(true, "input_and_flash",
              "Component names, units, and flash convergence checks passed"),
          ApiEnvelope.qualityGate(warnings.isEmpty() ? "passed" : "warning",
              warnings.isEmpty() ? "Flash calculation completed"
                  : "Flash calculation completed with applicability warnings",
              true));

      return GSON.toJson(result);
    } catch (Exception e) {
      return errorJson("RESPONSE_ERROR", "Failed to build response: " + e.getMessage(),
          "This is an internal error — please report it");
    }
  }

  /**
   * Returns the list of supported flash types.
   *
   * @return unmodifiable list of flash type names
   */
  public static List<String> getSupportedFlashTypes() {
    return SUPPORTED_FLASH_TYPES;
  }

  /**
   * Returns the list of supported thermodynamic models.
   *
   * @return unmodifiable list of model names
   */
  public static List<String> getSupportedModels() {
    return SUPPORTED_MODELS;
  }

  /**
   * Normalizes legacy flash-type aliases to canonical names.
   *
   * @param flashType requested flash type string
   * @return canonical flash type name used internally
   */
  private static String normalizeFlashType(String flashType) {
    if ("dewPointTemperature".equals(flashType)) {
      return "dewPointT";
    }
    if ("dewPointPressure".equals(flashType)) {
      return "dewPointP";
    }
    if ("bubblePointTemperature".equals(flashType)) {
      return "bubblePointT";
    }
    if ("bubblePointPressure".equals(flashType)) {
      return "bubblePointP";
    }
    return flashType;
  }

  /**
   * Adds backward-compatible flattened fields used by older clients and tests.
   *
   * @param fluidObj fluid response JSON object
   * @param fluid flashed fluid used to populate fields with fixed units
   */
  private static void addCompatibilityFields(JsonObject fluidObj, SystemInterface fluid) {
    if (fluidObj == null) {
      return;
    }

    if (fluidObj.has("properties") && fluidObj.get("properties").isJsonObject()) {
      JsonObject properties = fluidObj.getAsJsonObject("properties");
      try {
        properties.addProperty("density_kgm3", fluid.getDensity("kg/m3"));
      } catch (Exception ignored) {
      }
    }

    if (fluidObj.has("conditions") && fluidObj.get("conditions").isJsonObject()) {
      JsonObject conditions = fluidObj.getAsJsonObject("conditions");
      if (conditions.has("overall") && conditions.get("overall").isJsonObject()) {
        JsonObject overall = conditions.getAsJsonObject("overall");
        if (overall.has("temperature") && overall.get("temperature").isJsonObject()) {
          JsonObject temperature = overall.getAsJsonObject("temperature");
          if (temperature.has("value")) {
            try {
              double temperatureValue = temperature.get("value").getAsDouble();
              String temperatureUnit = temperature.has("unit") ? temperature.get("unit").getAsString() : "K";
              if ("C".equalsIgnoreCase(temperatureUnit)) {
                temperatureValue += 273.15;
              } else if ("F".equalsIgnoreCase(temperatureUnit)) {
                temperatureValue = (temperatureValue - 32.0) * 5.0 / 9.0 + 273.15;
              }
              conditions.addProperty("temperature_K", temperatureValue);
            } catch (Exception ignored) {
            }
          }
        }
      }
    }
  }

  /**
   * Parses a temperature value from JSON. Accepts a number (Kelvin) or an object with value and unit.
   *
   * @param element the JSON element
   * @return temperature in Kelvin, or NaN on error
   */
  static double parseTemperature(JsonElement element) {
    try {
      if (element.isJsonPrimitive()) {
        return element.getAsDouble(); // assume Kelvin
      }
      JsonObject obj = element.getAsJsonObject();
      double value = obj.get("value").getAsDouble();
      String unit = obj.has("unit") ? obj.get("unit").getAsString() : "K";
      switch (unit) {
      case "K":
        return value;
      case "C":
        return value + 273.15;
      case "F":
        return (value - 32.0) * 5.0 / 9.0 + 273.15;
      case "R":
        return value * 5.0 / 9.0;
      default:
        return Double.NaN;
      }
    } catch (Exception e) {
      return Double.NaN;
    }
  }

  /**
   * Parses a pressure value from JSON. Accepts a number (bara) or an object with value and unit.
   *
   * @param element the JSON element
   * @return pressure in bara, or NaN on error
   */
  static double parsePressure(JsonElement element) {
    try {
      if (element.isJsonPrimitive()) {
        return element.getAsDouble(); // assume bara
      }
      JsonObject obj = element.getAsJsonObject();
      double value = obj.get("value").getAsDouble();
      String unit = obj.has("unit") ? obj.get("unit").getAsString() : "bara";
      switch (unit) {
      case "bara":
        return value;
      case "barg":
        return value + 1.01325;
      case "Pa":
        return value / 1.0e5;
      case "kPa":
        return value / 100.0;
      case "MPa":
        return value * 10.0;
      case "psi":
      case "psia":
        return value * 0.0689476;
      case "atm":
        return value * 1.01325;
      default:
        return Double.NaN;
      }
    } catch (Exception e) {
      return Double.NaN;
    }
  }

  /**
   * Adds model applicability warnings for common agent-facing mistakes.
   *
   * @param warnings warning list to append to
   * @param model thermodynamic model name
   * @param pressureBara pressure in bara
   * @param components validated component map
   */
  private static void addApplicabilityWarnings(List<String> warnings, String model, double pressureBara,
      Map<String, Double> components) {
    if (isCubicModel(model) && pressureBara > 500.0) {
      warnings.add("SRK/PR cubic EOS results above 500 bara should be benchmarked against "
          + "GERG-2008 or reference data for high-pressure gas service.");
    }
    if (isCubicModel(model) && containsAssociatingComponent(components)) {
      warnings.add("Water, glycol, alcohol, or acid-gas systems are outside the most reliable "
          + "SRK/PR envelope. Use CPA or an electrolyte model when phase behavior or water "
          + "content is decision-critical.");
    }
    String missingAssociation = missingAssociationWarning(model, components);
    if (missingAssociation != null) {
      warnings.add(missingAssociation);
    }
  }

  /**
   * Gives a warning when the model has no association term for the polar components in the fluid.
   *
   * @param model thermodynamic model name
   * @param components component amounts by name
   * @return a warning text, or {@code null} when the model covers the components
   */
  static String missingAssociationWarning(String model, Map<String, Double> components) {
    if (!"PCSAFT".equalsIgnoreCase(model) || !containsAssociatingComponent(components)) {
      return null;
    }
    return "PCSAFT has no association term for water, alcohols or glycols here. It keeps far too much of them in the "
        + "gas and in the oil, and can miss the water phase. Use CPA for this fluid.";
  }

  /**
   * Warns when the model gives a poor density for a dense CO2-rich phase.
   *
   * @param fluid fluid after the flash, with calculated physical properties
   * @return warning with the density of the model and of GERG-2008, or empty
   */
  static Optional<String> denseCo2DensityWarning(SystemInterface fluid) {
    return DenseCo2DensityCheck.findSignificant(fluid)
        .map(comparison -> comparison.describe() + ". " + DENSE_CO2_ADVICE);
  }

  /**
   * Warns when ice or dry ice would form although the result has no solid phase.
   *
   * @param fluid fluid after the flash
   * @return one warning for each of water and CO2 that would freeze, or an empty list
   */
  static List<String> missingSolidWarnings(SystemInterface fluid) {
    List<String> warnings = new ArrayList<>();
    for (SolidFormationCheck.Finding finding : SolidFormationCheck.findExpected(fluid)) {
      warnings.add(finding.describe() + ". " + SOLID_ADVICE);
    }
    return warnings;
  }

  /**
   * Lets the flash look for one component as a pure solid.
   *
   * @param fluid fluid with all components
   * @param name component name or alias
   * @param flashType normalized flash type
   * @throws IllegalArgumentException if the component is not in the fluid, or the flash or the model has no solid
   */
  private static void selectSolid(SystemInterface fluid, String name, String flashType) {
    String component = ComponentInterface.getComponentNameFromAlias(name);
    if (!fluid.hasComponent(component)) {
      throw new IllegalArgumentException(
          "solidPhaseCheck must be the name of one component of the fluid, but is '" + name + "'");
    }
    if (!SOLID_FLASH_TYPES.contains(flashType)) {
      throw new IllegalArgumentException("solidPhaseCheck can be used with flash type "
          + String.join(", ", SOLID_FLASH_TYPES) + ", not with " + flashType);
    }
    if (fluid.hasIons() || fluid instanceof SystemPCSAFT) {
      throw new IllegalArgumentException("solidPhaseCheck can not be used with ions or with PCSAFT");
    }
    fluid.setSolidPhaseCheck(component);
  }

  /**
   * Adds a warning when the flash left water and oil in one liquid.
   *
   * @param warnings warning list to append to
   * @param fluid fluid after the flash
   * @param flashType flash type; saturation points are left out because their second phase has no amount
   */
  private static void addUnsplitWaterWarning(List<String> warnings, SystemInterface fluid, String flashType) {
    String warning = STATE_FLASH_TYPES.contains(flashType) ? unsplitWaterWarning(fluid) : null;
    if (warning != null) {
      warnings.add(warning);
    }
  }

  /**
   * Warns when the selected model does not describe some of the components, or when they have no heat capacity.
   *
   * @param fluid fluid with all components added
   * @return warnings that name the components, or an empty list
   * @throws IllegalArgumentException when more than 1 mol% is not covered by GERG-2008
   */
  static List<String> modelWarnings(SystemInterface fluid) {
    List<String> warnings = associationWarnings(fluid);
    warnings.addAll(salinityWarnings(fluid));
    String mixingRuleWarning = EosMixingRuleType.cpaCompatibilityWarning(fluid.getModelName(), fluid.getMixingRule());
    if (mixingRuleWarning != null) {
      warnings.add(mixingRuleWarning);
    }
    if (fluid instanceof SystemGERG2008Eos) {
      warnings.addAll(ReferenceFluidMapping.checkGergCoverage(fluid, ((SystemGERG2008Eos) fluid).getGergModelType()));
    }
    List<String> withoutHeatCapacity = IdealGasHeatCapacityCheck.findMissing(fluid);
    if (!withoutHeatCapacity.isEmpty()) {
      warnings.add(IdealGasHeatCapacityCheck.describe(withoutHeatCapacity) + ".");
    }
    return warnings;
  }

  /**
   * Warn when salt species are used without an ionic model, or when molecular salt was not dissociated.
   *
   * @param fluid fluid on its original molar basis
   * @return warnings naming the unsupported species
   */
  private static List<String> salinityWarnings(SystemInterface fluid) {
    boolean electrolyte = fluid instanceof SystemFurstElectrolyteEos || fluid instanceof SystemElectrolyteCPAMM
        || fluid instanceof SystemPitzer;
    List<String> unsupported = new ArrayList<>();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getComponent(i);
      if (component.getNumberOfmoles() > 0.0 && (ElectrolyteFlash.isMolecularSalt(component.getComponentName())
          || (!electrolyte && component.getIonicCharge() != 0))) {
        unsupported.add(component.getComponentName());
      }
    }
    if (unsupported.isEmpty()) {
      return Collections.emptyList();
    }
    return Collections.singletonList("Salt species " + String.join(", ", unsupported)
        + " are not represented as dissolved ions by this model/input. Salinity and hydrate inhibition can be wrong. "
        + "Use ECPA with explicit charge-balanced ions for supported TP or hydrate calculations.");
  }

  /**
   * Warns when PC-SAFT without association is used for components that need the association term.
   *
   * <p>
   * The parameters of water, alcohols, glycols, amines and acids were fitted together with an association energy and
   * volume. {@link SystemPCSAFT} leaves that term out, so these molecules attract each other too weakly.
   * </p>
   *
   * @param fluid fluid with all components added
   * @return one warning that names the components, or an empty list
   */
  static List<String> associationWarnings(SystemInterface fluid) {
    List<String> associating = new ArrayList<>();
    if (fluid instanceof SystemPCSAFT) {
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        if (fluid.getComponent(i).getAssociationEnergySAFT() > 0.0) {
          associating.add(fluid.getComponent(i).getComponentName());
        }
      }
    }
    if (associating.isEmpty()) {
      return new ArrayList<>();
    }
    return new ArrayList<>(Arrays.asList("PCSAFT leaves out the association (hydrogen bonding) that the parameters of "
        + String.join(", ", associating) + " were made for. Phase, density and phase split can be wrong: water at "
        + "20 °C and 1 bara becomes a gas. Use CPA for these components."));
  }

  /**
   * Checks if a model is a cubic EOS with common association limitations.
   *
   * @param model thermodynamic model name
   * @return true for SRK or PR
   */
  private static boolean isCubicModel(String model) {
    return "SRK".equalsIgnoreCase(model) || "PR".equalsIgnoreCase(model);
  }

  /**
   * Checks if a composition contains associating or strongly polar components.
   *
   * @param components component mole fractions by name
   * @return true if a polar or associating component is present
   */
  private static boolean containsAssociatingComponent(Map<String, Double> components) {
    for (String componentName : components.keySet()) {
      if (isAssociatingName(componentName)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks if a component name is water, an alcohol or a glycol.
   *
   * @param componentName component name
   * @return true for an associating or strongly polar component
   */
  private static boolean isAssociatingName(String componentName) {
    String normalized = componentName.toLowerCase(Locale.ROOT);
    return normalized.contains("water") || normalized.contains("h2o") || normalized.contains("methanol")
        || normalized.contains("ethanol") || normalized.contains("meg") || normalized.contains("deg")
        || normalized.contains("teg") || normalized.contains("glycol");
  }

  /**
   * Prepare the two runFlash entry points without enabling electrolyte requests in unrelated fluid consumers.
   *
   * @param model requested EOS
   * @param temperatureK absolute temperature in K
   * @param pressureBara absolute pressure in bar
   * @param type flash operation
   * @param rule mixing rule
   * @param components relative molar amounts
   * @return configured system before equilibrium
   */
  private static SystemInterface prepareFlash(String model, double temperatureK, double pressureBara, String type,
      String rule, Map<String, Double> components) {
    if ("ECPA".equals(model)) {
      return ElectrolyteFlash.create(temperatureK, pressureBara, type, rule, components);
    }
    SystemInterface fluid = createMixture(model, temperatureK, pressureBara, rule, components);
    if (!STATE_FLASH_TYPES.contains(type)) {
      // Dew, bubble and hydrate point routines do not use the check, so the reply must not claim it.
      fluid.setMultiPhaseCheck(false);
    }
    return fluid;
  }

  /**
   * Creates a fluid that is ready for a flash, with the search for a third phase switched on.
   *
   * <p>
   * Without the multiphase check a flash stops at two phases. A fluid with gas, oil and water then gets one liquid with
   * the water dissolved in the oil, which is not the stable state, and too much water in the gas. The check tests the
   * two-phase answer for a further phase and keeps the state with the lowest Gibbs energy. A pure component has no
   * second liquid, so the check stays off for it.
   * </p>
   *
   * @param model equation of state name, see {@link #getSupportedModels()}
   * @param temperatureK absolute temperature in K
   * @param pressureBara absolute pressure in bar
   * @param rule mixing rule name or number
   * @param components relative molar amounts by component name
   * @return fluid with components and mixing rule set, before the flash
   */
  static SystemInterface createMixture(String model, double temperatureK, double pressureBara, String rule,
      Map<String, Double> components) {
    SystemInterface fluid = createFluid(model, temperatureK, pressureBara);
    for (Map.Entry<String, Double> component : components.entrySet()) {
      fluid.addComponent(component.getKey(), component.getValue());
    }
    fluid.setMixingRule(rule);
    fluid.setMultiPhaseCheck(components.size() > 1);
    return fluid;
  }

  /**
   * Finds a liquid that holds both water and hydrocarbons, which real fluids do not form.
   *
   * <p>
   * Water and liquid hydrocarbons dissolve less than a few mol% in each other at normal process temperatures. A liquid
   * with more than {@value #MAX_MUTUAL_SOLUBILITY} of both means that the model or its flash could not split them.
   * Alcohols and glycols can keep the two together, and near the critical point of water they do mix, so these cases
   * are left out.
   * </p>
   *
   * @param fluid fluid after the flash
   * @return a warning text, or {@code null} when every liquid is plausible
   */
  static String unsplitWaterWarning(SystemInterface fluid) {
    if (!fluid.hasComponent("water") || fluid.getTemperature() > MAX_IMMISCIBLE_TEMPERATURE_K) {
      return null;
    }
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface phase = fluid.getPhase(i);
      if (phase.getType() == PhaseType.GAS) {
        continue;
      }
      double hydrocarbons = 0.0;
      double solvents = 0.0;
      for (int j = 0; j < phase.getNumberOfComponents(); j++) {
        ComponentInterface component = phase.getComponent(j);
        if (component.isHydrocarbon()) {
          hydrocarbons += component.getx();
        } else if (isAssociatingName(component.getComponentName())
            && !"water".equalsIgnoreCase(component.getComponentName())) {
          solvents += component.getx();
        }
      }
      double water = phase.getComponent("water").getx();
      if (water > MAX_MUTUAL_SOLUBILITY && hydrocarbons > MAX_MUTUAL_SOLUBILITY && solvents < 0.01) {
        return String.format(Locale.ROOT,
            "The %s phase holds %.0f mol%% water together with %.0f mol%% hydrocarbons. Water and oil do not mix like "
                + "this, so the water phase is missing. Use %s for this fluid.",
            phase.getPhaseTypeName(), 100.0 * water, 100.0 * hydrocarbons, otherWaterModels(fluid));
      }
    }
    return null;
  }

  /**
   * Lists the models that normally split water from oil, without the one that just failed to do so.
   *
   * <p>
   * The exact class is compared, because CPA and PC-SAFT extend the SRK class and UMR-PRU extends the PR class.
   * </p>
   *
   * @param fluid fluid that was calculated
   * @return model names as text, for example {@code SRK, PR or UMRPRU}
   */
  private static String otherWaterModels(SystemInterface fluid) {
    Map<String, Class<?>> modelClasses = new LinkedHashMap<>();
    modelClasses.put("CPA", SystemSrkCPAstatoil.class);
    modelClasses.put("SRK", SystemSrkEos.class);
    modelClasses.put("PR", SystemPrEos.class);
    modelClasses.put("UMRPRU", SystemUMRPRUMCEos.class);
    modelClasses.values().remove(fluid.getClass());
    List<String> models = new ArrayList<>(modelClasses.keySet());
    String last = models.remove(models.size() - 1);
    return String.join(", ", models) + " or " + last;
  }

  /**
   * Creates a SystemInterface based on the model type string.
   *
   * @param model the model name (e.g., "SRK", "PR", "CPA")
   * @param temperatureK temperature in Kelvin
   * @param pressureBara pressure in bara
   * @return the created fluid system
   * @throws IllegalArgumentException if model is not recognized
   */
  static SystemInterface createFluid(String model, double temperatureK, double pressureBara) {
    switch (model) {
    case "SRK":
      return new SystemSrkEos(temperatureK, pressureBara);
    case "PR":
      return new SystemPrEos(temperatureK, pressureBara);
    case "CPA":
      return new SystemSrkCPAstatoil(temperatureK, pressureBara);
    case "GERG2008":
      return new SystemGERG2008Eos(temperatureK, pressureBara);
    case "PCSAFT":
      return new SystemPCSAFT(temperatureK, pressureBara);
    case "UMRPRU":
      return new SystemUMRPRUMCEos(temperatureK, pressureBara);
    default:
      throw new IllegalArgumentException("Unknown model: " + model);
    }
  }

  /**
   * Runs a flash calculation from a typed request object.
   *
   * <p>
   * This is the typed counterpart to {@link #run(String)}. It accepts a {@link FlashRequest} POJO and returns a typed
   * {@link ApiEnvelope} with a {@link FlashResult} payload. For direct Java consumers this avoids JSON parsing overhead
   * and provides compile-time type safety.
   * </p>
   *
   * @param request the flash request
   * @return an ApiEnvelope containing the FlashResult on success, or errors on failure
   */
  public static ApiEnvelope<FlashResult> runTyped(FlashRequest request) {
    if (request == null) {
      return typedError("INPUT_ERROR", "FlashRequest is null", "Provide a valid FlashRequest object");
    }

    List<String> warnings = new ArrayList<>();

    // --- Validate model ---
    String model = request.getModel() != null ? request.getModel().toUpperCase() : "SRK";
    if (!SUPPORTED_MODELS.contains(model)) {
      return typedError("UNKNOWN_MODEL", "Unknown thermodynamic model: " + model, "Use one of: " + SUPPORTED_MODELS);
    }

    // --- Convert temperature to Kelvin ---
    double temperatureK = convertTemperatureToKelvin(request.getTemperature());
    if (Double.isNaN(temperatureK)) {
      return typedError("TEMPERATURE_ERROR", "Invalid temperature specification",
          "Provide a ValueWithUnit with a supported unit (K, C, F, R)");
    }

    // --- Convert pressure to bara ---
    double pressureBara = convertPressureToBara(request.getPressure());
    if (Double.isNaN(pressureBara)) {
      return typedError("PRESSURE_ERROR", "Invalid pressure specification",
          "Provide a ValueWithUnit with a supported unit (bara, barg, Pa, kPa, MPa, psi, atm)");
    }

    // --- Validate flash type ---
    String flashType = request.getFlashType() != null ? request.getFlashType() : "TP";
    if (!SUPPORTED_FLASH_TYPES.contains(flashType)) {
      return typedError("UNKNOWN_FLASH_TYPE", "Unknown flash type: " + flashType,
          "Use one of: " + SUPPORTED_FLASH_TYPES);
    }

    // --- Validate components ---
    Map<String, Double> components = request.getComponents();
    if (components == null || components.isEmpty()) {
      return typedError("MISSING_COMPONENTS", "No components specified",
          "Add at least one component via addComponent()");
    }
    for (Map.Entry<String, Double> entry : components.entrySet()) {
      if (!ComponentQuery.isValid(entry.getKey())) {
        return typedError("UNKNOWN_COMPONENT", ComponentQuery.unknownMessage(entry.getKey()),
            "Use searchComponents to find valid component names");
      }
    }

    // --- Parse mixing rule ---
    String mixingRule = request.getMixingRule() != null ? request.getMixingRule()
        : FluidDefaults.defaultMixingRule(model);
    addApplicabilityWarnings(warnings, model, pressureBara, components);

    // --- Validate flash specs ---
    ValueWithUnit enthalpySpec = request.getEnthalpy();
    ValueWithUnit entropySpec = request.getEntropy();
    ValueWithUnit volumeSpec = request.getVolume();

    // --- Create fluid ---
    SystemInterface fluid;
    try {
      fluid = prepareFlash(model, temperatureK, pressureBara, flashType, mixingRule, components);
      if (request.getSolidPhaseCheck() != null) {
        selectSolid(fluid, request.getSolidPhaseCheck(), flashType);
      }
      warnings.addAll(modelWarnings(fluid));
    } catch (Exception e) {
      return typedError("FLUID_ERROR", "Failed to create fluid: " + e.getMessage(),
          "Check component names and fluid parameters");
    }

    // --- Run flash ---
    try {
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);

      switch (flashType) {
      case "TP":
        ops.TPflash();
        break;
      case "PH":
        if (enthalpySpec == null) {
          return typedError("MISSING_SPEC", "PH flash requires enthalpy specification",
              "Set enthalpy via setEnthalpy()");
        }
        ops.PHflash(enthalpySpec.getValue(), enthalpySpec.getUnit());
        break;
      case "PS":
        if (entropySpec == null) {
          return typedError("MISSING_SPEC", "PS flash requires entropy specification", "Set entropy via setEntropy()");
        }
        ops.PSflash(entropySpec.getValue(), entropySpec.getUnit());
        break;
      case "TV":
        if (volumeSpec == null) {
          return typedError("MISSING_SPEC", "TV flash requires volume specification", "Set volume via setVolume()");
        }
        ops.TVflashCorrectedVolume(volumeSpec.getValue(), volumeSpec.getUnit());
        break;
      case "dewPointT":
        ops.dewPointTemperatureFlash();
        break;
      case "dewPointP":
        ops.dewPointPressureFlash();
        break;
      case "bubblePointT":
        ops.bubblePointTemperatureFlash();
        break;
      case "bubblePointP":
        ops.bubblePointPressureFlash();
        break;
      case "hydrateTP":
        fluid.setHydrateCheck(true);
        ops.hydrateFormationTemperature();
        break;
      default:
        return typedError("UNKNOWN_FLASH_TYPE", "Unknown flash type: " + flashType,
            "Use one of: " + SUPPORTED_FLASH_TYPES);
      }

      if ("ECPA".equals(model)) {
        ElectrolyteFlash.checkPhase(fluid);
      }
      fluid.initProperties();
      if ("PH".equals(flashType)) {
        requireEnthalpy(fluid, enthalpySpec.getValue(), enthalpySpec.getUnit());
      } else if ("PS".equals(flashType)) {
        requireEntropy(fluid, entropySpec.getValue(), entropySpec.getUnit());
      }
      addUnsplitWaterWarning(warnings, fluid, flashType);
      denseCo2DensityWarning(fluid).ifPresent(warnings::add);
      if (STATE_FLASH_TYPES.contains(flashType)) {
        warnings.addAll(missingSolidWarnings(fluid));
      }
    } catch (Exception e) {
      return typedError("FLASH_ERROR", "Flash calculation failed (" + flashType + "): " + e.getMessage(),
          flashRemediation(e, "Check that inputs are physically reasonable."));
    }

    // --- Build typed result ---
    try {
      FluidResponse fluidResponse = new FluidResponse("flash-result", fluid);
      if ("ECPA".equals(model)) {
        ElectrolyteFlash.report(fluid, fluidResponse);
      }

      List<String> phaseNames = new ArrayList<>();
      for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
        phaseNames.add(fluid.getPhase(i).getPhaseTypeName());
      }

      FlashResult result = new FlashResult(model, flashType, fluid.getNumberOfPhases(), phaseNames, fluidResponse,
          fluid.doMultiPhaseCheck(), denseFluidFlags(fluid));

      ResultProvenance provenance = ResultProvenance.forFlash(model, flashType, mixingRule);
      provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runFlash"));
      provenance.addValidationPassed("component_names_verified");
      provenance.addValidationPassed("flash_converged");
      for (String warning : warnings) {
        provenance.addApplicabilityWarning(warning);
      }

      return ApiEnvelope.success(result, warnings).withTool("runFlash").withProvenance(provenance)
          .withValidation(ApiEnvelope.validationStatus(true, "input_and_flash",
              "Component names, units, and flash convergence checks passed"))
          .withQualityGate(ApiEnvelope.qualityGate(warnings.isEmpty() ? "passed" : "warning",
              warnings.isEmpty() ? "Flash calculation completed"
                  : "Flash calculation completed with applicability warnings",
              true));
    } catch (Exception e) {
      return typedError("RESPONSE_ERROR", "Failed to build response: " + e.getMessage(),
          "This is an internal error — please report it");
    }
  }

  /**
   * Tells for each phase whether it is dense like a liquid. Above the critical temperature a single phase is named gas,
   * also when it is as heavy as a liquid, so the name alone can be misleading for dense CO2.
   *
   * @param fluid fluid after the flash
   * @return one flag per phase, in the same order as the phase names
   */
  static List<Boolean> denseFluidFlags(SystemInterface fluid) {
    List<Boolean> flags = new ArrayList<>();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      flags.add(DensePhaseClassifier.isDense(fluid.getPhase(i)));
    }
    return flags;
  }

  /**
   * Checks that a PH or PS flash ended at the requested enthalpy or entropy, before the result is reported as passed.
   *
   * @param quantity enthalpy or entropy, for the message
   * @param target requested value
   * @param reached value of the solved fluid in the same unit
   * @param unit unit of both values
   * @param tolerance largest accepted difference in the same unit
   * @throws IllegalStateException if the difference is too large or not a number
   */
  static void requireTarget(String quantity, double target, double reached, String unit, double tolerance) {
    if (!(Math.abs(reached - target) <= tolerance + RELATIVE_TARGET_TOLERANCE * Math.abs(target))) {
      throw new IllegalStateException(
          "The flash ended at " + quantity + " " + reached + " " + unit + ", but the target is " + target + " " + unit);
    }
  }

  /**
   * Converts a tolerance per mole to the unit of a flash target.
   *
   * @param fluid solved fluid
   * @param molarTolerance tolerance in J/mol or J/molK
   * @param unit unit of the target, for example J/kg, kJ/kgK or J
   * @return tolerance in the unit of the target
   */
  private static double toleranceIn(SystemInterface fluid, double molarTolerance, String unit) {
    if (unit.contains("/mol")) {
      return molarTolerance;
    }
    double perKg = molarTolerance / fluid.getMolarMass();
    if (unit.startsWith("kJ/kg")) {
      return perKg / 1000.0;
    }
    return unit.startsWith("J/kg") ? perKg : molarTolerance * fluid.getTotalNumberOfMoles();
  }

  /**
   * Checks that the solved fluid has the requested enthalpy.
   *
   * @param fluid solved fluid with calculated properties
   * @param target requested enthalpy
   * @param unit J, J/mol, J/kg or kJ/kg
   * @throws IllegalStateException if the enthalpy differs from the target
   */
  private static void requireEnthalpy(SystemInterface fluid, double target, String unit) {
    requireTarget("enthalpy", target, fluid.getEnthalpy(unit), unit,
        toleranceIn(fluid, ENTHALPY_TOLERANCE_J_PER_MOL, unit));
  }

  /**
   * Checks that the solved fluid has the requested entropy.
   *
   * @param fluid solved fluid with calculated properties
   * @param target requested entropy
   * @param unit J/K, J/molK, J/kgK or kJ/kgK
   * @throws IllegalStateException if the entropy differs from the target
   */
  private static void requireEntropy(SystemInterface fluid, double target, String unit) {
    requireTarget("entropy", target, fluid.getEntropy(unit), unit,
        toleranceIn(fluid, ENTROPY_TOLERANCE_J_PER_MOL_K, unit));
  }

  /**
   * Choose the advice for a failed flash. General advice to check the input does not help when the fluid has no dew
   * point at the requested condition.
   *
   * @param failure reason that the flash stopped
   * @param generalAdvice advice for all other failures
   * @return remediation hint
   */
  private static String flashRemediation(Exception failure, String generalAdvice) {
    return failure instanceof NoDewPointException noDewPoint ? noDewPoint.getRemediation() : generalAdvice;
  }

  /**
   * Creates a typed flash error envelope with tool metadata.
   *
   * @param code the diagnostic code
   * @param message the diagnostic message
   * @param remediation the remediation hint
   * @return typed flash error envelope
   */
  private static ApiEnvelope<FlashResult> typedError(String code, String message, String remediation) {
    return ApiEnvelope.<FlashResult>error(code, message, remediation).withTool("runFlash");
  }

  /**
   * Converts a temperature ValueWithUnit to Kelvin.
   *
   * @param temp the temperature with unit
   * @return temperature in Kelvin, or NaN on error
   */
  static double convertTemperatureToKelvin(ValueWithUnit temp) {
    if (temp == null) {
      return 288.15; // default 15C
    }
    double value = temp.getValue();
    String unit = temp.getUnit() != null ? temp.getUnit() : "K";
    switch (unit) {
    case "K":
      return value;
    case "C":
      return value + 273.15;
    case "F":
      return (value - 32.0) * 5.0 / 9.0 + 273.15;
    case "R":
      return value * 5.0 / 9.0;
    default:
      return Double.NaN;
    }
  }

  /**
   * Converts a pressure ValueWithUnit to bara.
   *
   * @param pres the pressure with unit
   * @return pressure in bara, or NaN on error
   */
  static double convertPressureToBara(ValueWithUnit pres) {
    if (pres == null) {
      return 1.01325; // default 1 atm
    }
    double value = pres.getValue();
    String unit = pres.getUnit() != null ? pres.getUnit() : "bara";
    switch (unit) {
    case "bara":
      return value;
    case "barg":
      return value + 1.01325;
    case "Pa":
      return value / 1.0e5;
    case "kPa":
      return value / 100.0;
    case "MPa":
      return value * 10.0;
    case "psi":
    case "psia":
      return value * 0.0689476;
    case "atm":
      return value * 1.01325;
    default:
      return Double.NaN;
    }
  }

  /**
   * Creates a standard error JSON response.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @return JSON error string
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject result = new JsonObject();
    result.addProperty("status", "error");

    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    if (remediation != null) {
      err.addProperty("remediation", remediation);
    }
    errors.add(err);
    result.add("errors", errors);

    ApiEnvelope.applyStandardFields(result, "runFlash", null,
        ApiEnvelope.validationStatus(false, "input_or_flash", message),
        ApiEnvelope.qualityGate("failed", message, true));

    return GSON.toJson(result);
  }
}
