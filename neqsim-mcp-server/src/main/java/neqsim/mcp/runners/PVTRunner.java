package neqsim.mcp.runners;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.pvtsimulation.simulation.BasePVTsimulation;
import neqsim.pvtsimulation.simulation.ConstantMassExpansion;
import neqsim.pvtsimulation.simulation.ConstantVolumeDepletion;
import neqsim.pvtsimulation.simulation.DifferentialLiberation;
import neqsim.pvtsimulation.simulation.GOR;
import neqsim.pvtsimulation.simulation.SaturationPointType;
import neqsim.pvtsimulation.simulation.SaturationPressure;
import neqsim.pvtsimulation.simulation.SaturationTemperature;
import neqsim.pvtsimulation.simulation.SeparatorTest;
import neqsim.pvtsimulation.simulation.SwellingTest;
import neqsim.pvtsimulation.simulation.ViscositySim;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermo.util.readwrite.EclipseFluidReadWrite;

/**
 * Stateless PVT simulation runner for MCP integration.
 *
 * <p>
 * Supports all standard PVT laboratory experiments: CME, CVD, differential liberation, saturation point, separator
 * test, swelling test, GOR, and viscosity. Returns results in the standard JSON envelope format with provenance
 * metadata.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PVTRunner {

  /** JSON serializer configured for readable output. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

  /** Experiment types supported by the PVT runner. */
  private static final List<String> SUPPORTED_EXPERIMENTS = Collections
      .unmodifiableList(Arrays.asList("CME", "CVD", "differentialLiberation", "saturationPressure",
          "saturationTemperature", "separatorTest", "swellingTest", "GOR", "viscosity"));

  /** Accepted values of the 'model' field. */
  private static final List<String> SUPPORTED_MODELS = Collections
      .unmodifiableList(Arrays.asList("SRK", "PR", "CPA", "GERG2008", "PCSAFT", "UMRPRU"));

  /** Results that must be present and finite in every row before an experiment may be reported as completed. */
  private static final Map<String, List<String>> REQUIRED_RESULTS = requiredResults();

  /**
   * Private constructor — all methods are static.
   */
  private PVTRunner() {
  }

  /**
   * Lists the results without which an experiment has no answer. Results that may be missing for a physical reason,
   * such as oil properties where there is no oil, are not listed.
   *
   * @return result names for each experiment
   */
  private static Map<String, List<String>> requiredResults() {
    Map<String, List<String>> required = new HashMap<>();
    required.put("CME", Arrays.asList("density", "Zgas"));
    required.put("CVD", Arrays.asList("Zmix", "cummulativeMolePercDepleted"));
    required.put("differentialLiberation", Arrays.asList("Bo", "Rs", "oilDensity"));
    required.put("saturationPressure", Arrays.asList("saturationPressure_bara"));
    required.put("saturationTemperature", Arrays.asList("saturationTemperature_K"));
    required.put("separatorTest", Arrays.asList("GOR", "Bo", "totalGOR", "stockTankOilDensity"));
    required.put("swellingTest", Arrays.asList("saturationPressures_bara", "relativeOilVolume"));
    required.put("GOR", Arrays.asList("GOR", "Bo"));
    return Collections.unmodifiableMap(required);
  }

  /**
   * Returns the list of supported PVT experiment types.
   *
   * @return unmodifiable list of experiment type names
   */
  public static List<String> getSupportedExperiments() {
    return SUPPORTED_EXPERIMENTS;
  }

  /**
   * Runs a PVT simulation from a JSON input string.
   *
   * @param json the JSON PVT specification
   * @return a JSON string with status and PVT results
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide experiment and either components or an inline E300 deck as e300");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    try {
      return evaluate(input);
    } catch (RuntimeException ex) {
      return errorJson("INPUT_ERROR", "Invalid PVT input: " + ex.getMessage(),
          "Check temperature_C, pressure_bara and experimentConfig against getSchema(run_pvt,input)");
    }
  }

  /**
   * Interpret the documented request before allocating the fluid.
   *
   * @param input parsed PVT request
   * @return response envelope
   */
  private static String evaluate(JsonObject input) {
    long startTime = System.currentTimeMillis();

    // --- Parse experiment type ---
    if (!input.has("experiment")) {
      return errorJson("MISSING_EXPERIMENT", "No 'experiment' field specified",
          "Provide 'experiment': one of " + SUPPORTED_EXPERIMENTS);
    }
    String experiment = input.get("experiment").getAsString();
    if (!SUPPORTED_EXPERIMENTS.contains(experiment)) {
      return errorJson("UNKNOWN_EXPERIMENT", "Unknown experiment type: " + experiment,
          "Use one of: " + SUPPORTED_EXPERIMENTS);
    }

    boolean useE300 = input.has("e300");
    if (useE300 && (input.has("components") || input.has("model") || input.has("mixingRule"))) {
      throw new IllegalArgumentException("Use an inline E300 deck or components with model and mixingRule");
    }

    // The deck branch replaces these component-map defaults with the imported fluid metadata.
    String model = input.has("model") ? input.get("model").getAsString().trim().toUpperCase(Locale.ROOT) : "SRK";
    if (!SUPPORTED_MODELS.contains(model)) {
      return errorJson("UNKNOWN_MODEL", "Unknown thermodynamic model: " + model, "Use one of: " + SUPPORTED_MODELS);
    }

    // --- Parse mixing rule ---
    String mixingRule = FluidDefaults.resolveMixingRule(input, model);

    if (input.has("temperature") && input.has("temperature_C") || input.has("pressure") && input.has("pressure_bara")) {
      throw new IllegalArgumentException("Specify each reservoir condition once");
    }
    double temperatureK = input.has("temperature_C") ? number(input.get("temperature_C"), "temperature_C") + 273.15
        : input.has("temperature") ? parseTemperature(input.get("temperature")) : 373.15;
    double pressureBara = input.has("pressure_bara") ? number(input.get("pressure_bara"), "pressure_bara")
        : input.has("pressure") ? parsePressure(input.get("pressure")) : 100.0;
    if (!Double.isFinite(temperatureK) || temperatureK <= 0 || !Double.isFinite(pressureBara) || pressureBara <= 0) {
      throw new IllegalArgumentException("Expected positive absolute temperature and pressure");
    }
    JsonObject config = configuration(input, experiment);
    double[] pressures = pressureGrid(config, experiment, pressureBara);

    if (!useE300 && !input.has("components")) {
      return errorJson("MISSING_COMPONENTS", "No fluid was specified",
          "Provide a components mole-fraction map or an inline E300 deck as e300");
    }

    Map<String, Double> components = new HashMap<>();
    if (!useE300) {
      JsonObject componentsJson = input.getAsJsonObject("components");
      for (Map.Entry<String, JsonElement> entry : componentsJson.entrySet()) {
        if (entry.getKey().toUpperCase(Locale.ROOT).endsWith("_PC")) {
          return errorJson("PSEUDOCOMPONENT_REQUIRES_DECK",
              "Cannot reconstruct the characterized cut " + entry.getKey() + " from its name and amount",
              "Pass the E300 deck from characterizeFluid as e300 and omit components, model and mixingRule");
        }
        components.put(entry.getKey(), entry.getValue().getAsDouble());
      }
    }

    SystemInterface fluid;
    List<String> warnings = new ArrayList<>();
    try {
      if (useE300) {
        fluid = readEmbeddedDeck(input.get("e300"), temperatureK, pressureBara);
        model = fluid.getModelName();
        mixingRule = fluid.getMixingRuleName();
        warnings.addAll(FlashRunner.modelWarnings(fluid));
      } else {
        fluid = createFluid(model, temperatureK, pressureBara);
        for (Map.Entry<String, Double> comp : components.entrySet()) {
          fluid.addComponent(comp.getKey(), comp.getValue());
        }
        warnings.addAll(FlashRunner.modelWarnings(fluid));
        fluid.setMixingRule(mixingRule);
      }
      fluid.setMultiPhaseCheck(!"swellingTest".equals(experiment));
    } catch (Exception e) {
      return useE300
          ? errorJson("FLUID_ERROR", "Failed to create fluid from E300: " + e.getMessage(),
              "Pass a complete inline E300 deck from characterizeFluid as e300")
          : errorJson("FLUID_ERROR", "Failed to create fluid: " + e.getMessage(),
              "Check component names and compositions");
    }

    try {
      // The experiments change the fluid they receive.
      SystemInterface reservoirFluid = fluid.clone();
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("experiment", experiment);

      JsonObject data;
      int modelWarnings = warnings.size();
      switch (experiment) {
      case "CME":
        data = runCME(fluid, temperatureK, pressures, warnings);
        break;
      case "CVD":
        data = runCVD(fluid, temperatureK, pressures, warnings);
        break;
      case "differentialLiberation":
        data = runDL(fluid, temperatureK, pressures, warnings);
        break;
      case "saturationPressure":
        data = runSaturationPressure(fluid);
        break;
      case "saturationTemperature":
        data = runSaturationTemperature(fluid);
        break;
      case "separatorTest":
        data = runStages(fluid, config, true);
        if (input.has("temperature") || input.has("temperature_C")) {
          addSaturationOil(data, reservoirFluid, warnings);
        }
        break;
      case "swellingTest":
        data = runSwellingTest(fluid, config);
        break;
      case "GOR":
        data = runStages(fluid, config, false);
        break;
      case "viscosity":
        data = runViscosity(fluid, temperatureK, pressures);
        break;
      default:
        return errorJson("UNKNOWN_EXPERIMENT", "Not implemented: " + experiment, "");
      }

      data.addProperty("initialTemperature_K", temperatureK);
      data.addProperty("initialPressure_bara", pressureBara);
      if (pressures != null) {
        data.add("pressures_bara", toJsonArray(pressures));
      }
      requireResults(data, experiment);
      result.add("data", data);
      result.add("warnings", GSON.toJsonTree(warnings));

      // Provenance
      ResultProvenance provenance = new ResultProvenance();
      provenance.setThermodynamicModel(model);
      provenance.setMixingRule(mixingRule);
      provenance.setCalculationType("PVT " + experiment);
      provenance.setConverged(warnings.size() == modelWarnings);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runPVT"));
      provenance.addValidationPassed("pvt_experiment_completed");
      result.add("provenance", GSON.toJsonTree(provenance));

      ApiEnvelope.applyStandardFields(result, "runPVT", provenance,
          ApiEnvelope.validationStatus(true, "calculation", "PVT experiment completed"),
          warnings.isEmpty() ? ApiEnvelope.qualityGate("passed", "PVT experiment completed", true)
              : ApiEnvelope.qualityGate("warning", String.join(" ", warnings), true));

      return GSON.toJson(result);
    } catch (NoSaturationPointException e) {
      return errorJson("NO_SATURATION_POINT", e.getMessage(),
          "Check the composition, the fixed temperature or pressure, and the phase envelope (getPhaseEnvelope)");
    } catch (Exception e) {
      return errorJson("PVT_ERROR", "PVT calculation failed: " + e.getMessage(),
          "Check fluid definition and experiment parameters");
    }
  }

  /** Signals that a saturation point was the requested answer and does not exist in the searched range. */
  private static final class NoSaturationPointException extends RuntimeException {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what was searched
     */
    private NoSaturationPointException(String message) {
      super(message);
    }
  }

  /**
   * Stops an experiment whose main results are missing or not finite, so that it can not pass the quality gate.
   *
   * @param data experiment results
   * @param experiment experiment name
   * @throws IllegalStateException if a required result is missing
   */
  private static void requireResults(JsonObject data, String experiment) {
    for (String name : REQUIRED_RESULTS.getOrDefault(experiment, Collections.emptyList())) {
      JsonElement value = data.get(name);
      boolean complete = value != null && !value.isJsonNull();
      if (complete && value.isJsonArray()) {
        complete = value.getAsJsonArray().size() > 0;
        for (JsonElement row : value.getAsJsonArray()) {
          complete &= !row.isJsonNull();
        }
      }
      if (!complete) {
        throw new IllegalStateException(experiment + " gave no finite value for " + name);
      }
    }
  }

  /**
   * Adds a number, or null when it is not finite. JSON has no NaN.
   *
   * @param data target object
   * @param name result name
   * @param value result value
   */
  private static void addNumber(JsonObject data, String name, double value) {
    data.addProperty(name, Double.isFinite(value) ? Double.valueOf(value) : null);
  }

  /**
   * Adds the saturation pressure and its type, with a warning when the fluid has none.
   *
   * @param data experiment results
   * @param simulation completed experiment
   * @param warnings collected warnings
   */
  private static void addSaturation(JsonObject data, BasePVTsimulation simulation, List<String> warnings) {
    data.addProperty("saturationPointType", simulation.getSaturationPointType().name());
    if (simulation.isSaturationPointFound()) {
      addNumber(data, "saturationPressure_bara", simulation.getSaturationPressure());
    } else {
      warnings.add("No saturation pressure was found between 1 and 1000 bara at the experiment temperature. "
          + "Volumes relative to the saturation volume are null.");
    }
  }

  /**
   * States the units of the results.
   *
   * @param data experiment results
   * @param namesAndUnits result names, each followed by its unit
   */
  private static void addUnits(JsonObject data, String... namesAndUnits) {
    JsonObject units = new JsonObject();
    for (int i = 0; i < namesAndUnits.length; i += 2) {
      units.addProperty(namesAndUnits[i], namesAndUnits[i + 1]);
    }
    data.add("units", units);
  }

  /**
   * Normalizes legacy flat settings without allowing two sources to specify the same physical input.
   *
   * @param input complete request
   * @param experiment supported experiment name
   * @return experiment-specific options
   */
  private static JsonObject configuration(JsonObject input, String experiment) {
    JsonObject config = input.has("experimentConfig") ? input.getAsJsonObject("experimentConfig") : new JsonObject();
    JsonObject normalized = new JsonObject();
    for (String key : new String[] {"pressures", "pressures_bara", "stages", "separatorConditions", "injectionGas",
        "cumulativeMolePercInjected"}) {
      if (input.has(key)) {
        addOption(normalized, key, input.get(key));
      }
    }
    for (Map.Entry<String, JsonElement> item : config.entrySet()) {
      addOption(normalized, item.getKey(), item.getValue());
    }
    for (String key : normalized.keySet()) {
      boolean supported;
      switch (experiment) {
      case "CME":
      case "CVD":
      case "differentialLiberation":
      case "viscosity":
        supported = "pressures_bara".equals(key);
        break;
      case "separatorTest":
      case "GOR":
        supported = "stages".equals(key);
        break;
      case "swellingTest":
        supported = "injectionGas".equals(key) || "cumulativeMolePercInjected".equals(key);
        break;
      default:
        supported = false;
      }
      if (!supported) {
        throw new IllegalArgumentException("Unsupported " + experiment + " option: " + key);
      }
    }
    return normalized;
  }

  /**
   * Collects one option under its canonical name.
   *
   * @param options target settings
   * @param key input name
   * @param value supplied value
   */
  private static void addOption(JsonObject options, String key, JsonElement value) {
    if ("pressures".equals(key) || "pressure_bara".equals(key)) {
      key = "pressures_bara";
    } else if ("separatorConditions".equals(key)) {
      key = "stages";
    }
    if (options.has(key)) {
      throw new IllegalArgumentException("Specify " + key + " only once");
    }
    options.add(key, value);
  }

  /**
   * Reads the simulation pressures without sorting or discarding requested rows.
   *
   * @param config normalized settings
   * @param experiment experiment name
   * @param initial initial pressure in bara
   * @return absolute pressure grid or null for experiments without a pressure scan
   */
  private static double[] pressureGrid(JsonObject config, String experiment, double initial) {
    boolean depletion = "CVD".equals(experiment) || "differentialLiberation".equals(experiment);
    if (!config.has("pressures_bara")) {
      if ("viscosity".equals(experiment)) {
        return new double[] {initial};
      }
      // Historical scan with the repeated 145.8 bara row removed.
      return depletion || "CME".equals(experiment) ? new double[] {381.5, 338.9, 290.6, 242.3, 194.1, 145.8, 97.5, 49.3}
          : null;
    }
    JsonElement grid = config.get("pressures_bara");
    if (!grid.isJsonArray() || grid.getAsJsonArray().size() == 0) {
      throw new IllegalArgumentException("pressures_bara must be a nonempty array");
    }
    JsonArray values = grid.getAsJsonArray();
    double[] result = new double[values.size()];
    for (int i = 0; i < result.length; i++) {
      result[i] = number(values.get(i), "pressures_bara");
      if (result[i] <= 0 || depletion && i > 0 && result[i] >= result[i - 1]) {
        throw new IllegalArgumentException("Use positive pressures in bara, strictly decreasing for depletion");
      }
    }
    return result;
  }

  /**
   * Reads a finite numeric field.
   *
   * @param value input value
   * @param field name for diagnostics
   * @return numeric value
   */
  private static double number(JsonElement value, String field) {
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
        || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException("Expected a finite number for " + field);
    }
    return value.getAsDouble();
  }

  /**
   * Converts dynamic viscosity from Pa s to cP, preserving absent phases as missing values.
   *
   * @param values dynamic viscosities
   * @param present phase presence at each grid point
   * @return aligned array in cP
   */
  private static JsonArray viscosityCp(double[] values, boolean[] present) {
    JsonArray result = new JsonArray();
    for (int i = 0; i < values.length; i++) {
      double cp = 1000.0 * values[i];
      result.add(present[i] && Double.isFinite(cp) ? Double.valueOf(cp) : null);
    }
    return result;
  }

  /**
   * Runs a Constant Mass Expansion experiment.
   *
   * @param fluid the thermodynamic system
   * @param temperatureK temperature in Kelvin
   * @param pressures pressure points in bara
   * @param warnings collected warnings
   * @return JSON object with CME results
   */
  private static JsonObject runCME(SystemInterface fluid, double temperatureK, double[] pressures,
      List<String> warnings) {
    ConstantMassExpansion cme = new ConstantMassExpansion(fluid);
    double[] temps = new double[pressures.length];
    Arrays.fill(temps, temperatureK);
    cme.setTemperaturesAndPressures(temps, pressures);
    cme.runCalc();

    JsonObject data = new JsonObject();
    addSaturation(data, cme, warnings);
    data.add("relativeVolume", toJsonArray(cme.getRelativeVolume()));
    data.add("liquidRelativeVolume", toJsonArray(cme.getLiquidRelativeVolume()));
    data.add("Yf actor", toJsonArray(cme.getYfactor()));
    data.add("Yfactor", data.get("Yf actor"));
    data.add("oilDensity_kg_m3", toJsonArray(cme.getOilDensity()));
    data.add("oilViscosity_Pa_s", toJsonArray(cme.getOilViscosity()));
    addUnits(data, "saturationPressure_bara", "bara", "relativeVolume", "m3/m3 at saturation", "liquidRelativeVolume",
        "%", "Yfactor", "-", "oilDensity_kg_m3", "kg/m3", "oilViscosity_Pa_s", "Pa s", "Zgas", "-", "density", "kg/m3",
        "viscosity", "Pa s", "isoThermalCompressibility", "1/bar", "Bg", "m3/Sm3");
    data.add("Zgas", toJsonArray(cme.getZgas()));
    data.add("density", toJsonArray(cme.getDensity()));
    data.add("viscosity", toJsonArray(cme.getViscosity()));
    data.add("isoThermalCompressibility", toJsonArray(cme.getIsoThermalCompressibility()));
    data.add("Bg", toJsonArray(cme.getBg()));
    return data;
  }

  /**
   * Runs a Constant Volume Depletion experiment.
   *
   * @param fluid the thermodynamic system
   * @param temperatureK temperature in Kelvin
   * @param pressures pressure points in bara
   * @param warnings collected warnings
   * @return JSON object with CVD results
   */
  private static JsonObject runCVD(SystemInterface fluid, double temperatureK, double[] pressures,
      List<String> warnings) {
    ConstantVolumeDepletion cvd = new ConstantVolumeDepletion(fluid);
    double[] temps = new double[pressures.length];
    Arrays.fill(temps, temperatureK);
    cvd.setTemperaturesAndPressures(temps, pressures);
    cvd.runCalc();

    JsonObject data = new JsonObject();
    addSaturation(data, cvd, warnings);
    data.add("relativeVolume", toJsonArray(cvd.getRelativeVolume()));
    data.add("liquidRelativeVolume", toJsonArray(cvd.getLiquidRelativeVolume()));
    data.add("Zmix", toJsonArray(cvd.getZmix()));
    data.add("Zgas", toJsonArray(cvd.getZgas()));
    data.add("cummulativeMolePercDepleted", toJsonArray(cvd.getCummulativeMolePercDepleted()));
    data.add("liquidDropoutCurve", toJsonArray(cvd.getLiquidDropoutCurve()));
    addUnits(data, "saturationPressure_bara", "bara", "relativeVolume", "m3/m3 at saturation", "liquidRelativeVolume",
        "% of saturation volume", "Zmix", "-", "Zgas", "-", "cummulativeMolePercDepleted", "mol% of initial fluid",
        "liquidDropoutCurve", "% of saturation volume");
    return data;
  }

  /**
   * Runs a Differential Liberation experiment.
   *
   * @param fluid the thermodynamic system
   * @param temperatureK temperature in Kelvin
   * @param pressures pressure points in bara
   * @param warnings collected warnings
   * @return JSON object with DL results
   */
  private static JsonObject runDL(SystemInterface fluid, double temperatureK, double[] pressures,
      List<String> warnings) {
    DifferentialLiberation dl = new DifferentialLiberation(fluid);
    dl.setPressures(pressures);
    dl.setTemperature(temperatureK);
    dl.runCalc();

    JsonObject data = new JsonObject();
    addSaturation(data, dl, warnings);
    data.add("Bo", toJsonArray(dl.getBo()));
    data.add("Bg", toJsonArray(dl.getBg()));
    data.add("Rs", toJsonArray(dl.getRs()));
    data.add("Zgas", toJsonArray(dl.getZgas()));
    data.add("relGasGravity", toJsonArray(dl.getRelGasGravity()));
    data.add("oilDensity", toJsonArray(dl.getOilDensity()));
    data.add("shrinkage", toJsonArray(dl.getShrinkage()));
    addUnits(data, "saturationPressure_bara", "bara", "Bo", "m3/m3 stock-tank oil", "Bg", "m3/Sm3", "Rs",
        "Sm3/m3 stock-tank oil", "Zgas", "-", "relGasGravity", "- (air = 1)", "oilDensity", "kg/m3", "shrinkage",
        "Bo/Bo at the first pressure");
    return data;
  }

  /**
   * Runs a saturation pressure calculation.
   *
   * @param fluid the thermodynamic system
   * @return JSON object with saturation pressure
   */
  private static JsonObject runSaturationPressure(SystemInterface fluid) {
    SaturationPressure satP = new SaturationPressure(fluid);
    satP.run();
    if (!satP.isSaturationPointFound()) {
      throw new NoSaturationPointException(String.format(Locale.ROOT,
          "No saturation pressure between 1 and 1000 bara at %.2f K", fluid.getTemperature()));
    }
    JsonObject data = new JsonObject();
    addNumber(data, "saturationPressure_bara", satP.getSaturationPressure());
    data.addProperty("saturationPointType", satP.getSaturationPointType().name());
    addUnits(data, "saturationPressure_bara", "bara");
    return data;
  }

  /**
   * Runs a saturation temperature calculation.
   *
   * @param fluid the thermodynamic system
   * @return JSON object with saturation temperature
   */
  private static JsonObject runSaturationTemperature(SystemInterface fluid) {
    SaturationTemperature satT = new SaturationTemperature(fluid);
    satT.run();
    if (!satT.isSaturationPointFound()) {
      throw new NoSaturationPointException(String.format(Locale.ROOT,
          "No saturation temperature between 30 and 1200 K at %.4f bara", fluid.getPressure()));
    }
    JsonObject data = new JsonObject();
    addNumber(data, "saturationTemperature_K", satT.getSaturationTemperature());
    addNumber(data, "saturationTemperature_C", satT.getSaturationTemperature() - 273.15);
    data.addProperty("saturationPointType", satT.getSaturationPointType().name());
    addUnits(data, "saturationTemperature_K", "K", "saturationTemperature_C", "C");
    return data;
  }

  /**
   * Runs sequential separation or independent GOR flashes at the specified stage conditions.
   *
   * @param fluid reservoir fluid
   * @param config normalized experiment settings
   * @param sequential true to remove gas between stages
   * @return stage conditions and results
   */
  private static JsonObject runStages(SystemInterface fluid, JsonObject config, boolean sequential) {
    double[] temps = {fluid.getTemperature()};
    double[] presses = {fluid.getPressure()};
    if (config.has("stages")) {
      JsonArray stages = config.getAsJsonArray("stages");
      if (stages.size() == 0) {
        throw new IllegalArgumentException("Expected nonempty stages");
      }
      temps = new double[stages.size()];
      presses = new double[stages.size()];
      for (int i = 0; i < stages.size(); i++) {
        JsonObject stage = stages.get(i).getAsJsonObject();
        if (stage.has("temperature_C") == stage.has("temperature_K")) {
          throw new IllegalArgumentException("Each stage needs either temperature_C or temperature_K");
        }
        temps[i] = stage.has("temperature_C") ? number(stage.get("temperature_C"), "temperature_C") + 273.15
            : number(stage.get("temperature_K"), "temperature_K");
        presses[i] = number(stage.get("pressure_bara"), "pressure_bara");
        if (temps[i] <= 0 || presses[i] <= 0) {
          throw new IllegalArgumentException("Expected positive stage pressure and absolute temperature");
        }
      }
    } else if (sequential) {
      throw new IllegalArgumentException("separatorTest requires experimentConfig.stages");
    }
    JsonObject data = new JsonObject();
    data.add("pressures_bara", toJsonArray(presses));
    data.add("temperatures_K", toJsonArray(temps));
    if (sequential) {
      SeparatorTest test = new SeparatorTest(fluid);
      test.setSeparatorConditions(temps, presses);
      test.runCalc();
      data.add("GOR", toJsonArray(test.getGOR()));
      data.add("Bo", toJsonArray(test.getBofactor()));
      addNumber(data, "stockTankGOR", test.getStockTankGOR());
      addNumber(data, "totalGOR", test.getTotalGOR());
      addNumber(data, "stockTankOilDensity", test.getStockTankOilDensity());
      addNumber(data, "stockTankGasGravity", test.getStockTankGasGravity());
      addNumber(data, "stockTankOilVolume_m3", test.getStockTankOilVolume());
      addUnits(data, "pressures_bara", "bara", "temperatures_K", "K", "GOR",
          "Sm3 gas from the stage/m3 stock-tank oil, without stock-tank gas", "Bo", "m3 stage oil/m3 stock-tank oil",
          "stockTankGOR", "Sm3/m3 stock-tank oil", "totalGOR", "Sm3/m3 stock-tank oil, all stages and stock tank",
          "stockTankOilDensity", "kg/m3", "stockTankGasGravity", "- (air = 1)", "stockTankOilVolume_m3",
          "m3 for the given moles", "BoAtBubblePoint", "m3 reservoir oil at the bubble point/m3 stock-tank oil",
          "saturationPressure_bara", "bara");
    } else {
      GOR gor = new GOR(fluid);
      gor.setTemperaturesAndPressures(temps, presses);
      gor.runCalc();
      data.add("GOR", toJsonArray(gor.getGOR()));
      data.add("Bo", toJsonArray(gor.getBofactor()));
      addUnits(data, "pressures_bara", "bara", "temperatures_K", "K", "GOR",
          "Sm3 gas dissolved in the oil/m3 stock-tank oil, without free gas", "Bo",
          "m3 oil at the stage/m3 stock-tank oil from it");
    }
    return data;
  }

  /**
   * Adds the oil formation volume factor from the bubble point at reservoir temperature to the stock tank.
   *
   * @param data separator test results, with the stock-tank oil volume
   * @param reservoirFluid the same amount of fluid at reservoir temperature
   * @param warnings collected warnings
   */
  private static void addSaturationOil(JsonObject data, SystemInterface reservoirFluid, List<String> warnings) {
    SaturationPressure saturation = new SaturationPressure(reservoirFluid);
    saturation.run();
    data.addProperty("saturationPointType", saturation.getSaturationPointType().name());
    if (!saturation.isSaturationPointFound()) {
      warnings.add("No saturation pressure was found between 1 and 1000 bara at reservoir temperature, so "
          + "BoAtBubblePoint is missing. The separator stages are not affected.");
      return;
    }
    addNumber(data, "saturationPressure_bara", saturation.getSaturationPressure());
    if (saturation.getSaturationPointType() == SaturationPointType.BUBBLE_POINT) {
      reservoirFluid.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      addNumber(data, "BoAtBubblePoint",
          reservoirFluid.getCorrectedVolume() / data.get("stockTankOilVolume_m3").getAsDouble());
    }
  }

  /**
   * Runs a swelling test.
   *
   * @param fluid the thermodynamic system
   * @param input the JSON input with injection gas definition
   * @return JSON object with swelling test results
   */
  private static JsonObject runSwellingTest(SystemInterface fluid, JsonObject input) {
    if (!input.has("cumulativeMolePercInjected")) {
      throw new IllegalArgumentException("swellingTest requires cumulativeMolePercInjected");
    }
    SwellingTest swelling = new SwellingTest(fluid);
    if (input.has("injectionGas")) {
      JsonObject gasJson = input.getAsJsonObject("injectionGas");
      SystemInterface injGas = fluid.clone();
      injGas.reset();
      for (Map.Entry<String, JsonElement> entry : gasJson.entrySet()) {
        double amount = number(entry.getValue(), "injectionGas");
        if (amount < 0) {
          throw new IllegalArgumentException("Negative injection gas amount");
        }
        injGas.addComponent(entry.getKey(), amount);
      }
      swelling.setInjectionGas(injGas);
    }
    JsonArray molArr = input.getAsJsonArray("cumulativeMolePercInjected");
    double[] mols = new double[molArr.size()];
    for (int i = 0; i < molArr.size(); i++) {
      mols[i] = number(molArr.get(i), "cumulativeMolePercInjected");
    }
    swelling.setCummulativeMolePercentGasInjected(mols);
    swelling.runCalc();
    JsonObject data = new JsonObject();
    data.add("cumulativeMolePercInjected", input.get("cumulativeMolePercInjected"));
    data.addProperty("multiPhaseCheck", false);
    data.add("saturationPressures_bara", toJsonArray(swelling.getPressures()));
    data.add("relativeOilVolume", toJsonArray(swelling.getRelativeOilVolume()));
    addUnits(data, "cumulativeMolePercInjected", "mol% of initial oil", "saturationPressures_bara", "bara",
        "relativeOilVolume", "m3/m3 initial oil at its saturation pressure");
    return data;
  }

  /**
   * Runs a viscosity simulation.
   *
   * @param fluid the thermodynamic system
   * @param temperatureK temperature in Kelvin
   * @param pressures pressure points in bara
   * @return JSON object with viscosity results
   */
  private static JsonObject runViscosity(SystemInterface fluid, double temperatureK, double[] pressures) {
    ViscositySim visc = new ViscositySim(fluid);
    double[] temps = new double[pressures.length];
    Arrays.fill(temps, temperatureK);
    visc.setTemperaturesAndPressures(temps, pressures);
    visc.runCalc();
    JsonObject data = new JsonObject();
    data.add("gasViscosity_cP", viscosityCp(visc.getGasViscosity(), visc.getGasPhaseAvailable()));
    data.add("oilViscosity_cP", viscosityCp(visc.getOilViscosity(), visc.getOilPhaseAvailable()));
    data.add("aqueousViscosity_cP", viscosityCp(visc.getAqueousViscosity(), visc.getAqueousPhaseAvailable()));
    addUnits(data, "gasViscosity_cP", "cP", "oilViscosity_cP", "cP", "aqueousViscosity_cP", "cP");
    return data;
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Utility methods
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Imports the deck in memory using the bounded process-fluid reader and applies the experiment conditions.
   *
   * @param value inline deck string
   * @param temperatureK experiment starting temperature in kelvin
   * @param pressureBara experiment starting pressure in bara
   * @return independent fluid with the deck EOS and binary interactions
   */
  private static SystemInterface readEmbeddedDeck(JsonElement value, double temperatureK, double pressureBara) {
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || value.getAsString().isBlank()) {
      throw new IllegalArgumentException("Expected a nonempty E300 deck string");
    }
    String deck = value.getAsString();
    if (deck.length() > EclipseFluidReadWrite.MAX_PROCESS_DECK_BYTES) {
      throw new IllegalArgumentException("E300 deck exceeds the process deck size limit");
    }
    SystemInterface fluid = EclipseFluidReadWrite.readForProcess(deck.getBytes(StandardCharsets.UTF_8));
    fluid.setTemperature(temperatureK);
    fluid.setPressure(pressureBara);
    return fluid;
  }

  /**
   * Creates a fluid system for the given EOS model.
   *
   * @param model one of the supported model names, in upper case
   * @param tempK temperature in Kelvin
   * @param pBara pressure in bara
   * @return the fluid system
   */
  private static SystemInterface createFluid(String model, double tempK, double pBara) {
    switch (model) {
    case "SRK":
      return new SystemSrkEos(tempK, pBara);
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
      throw new IllegalArgumentException("Unknown thermodynamic model: " + model);
    }
  }

  /**
   * Parses a temperature specification from JSON.
   *
   * @param element the JSON element (number in K or object with value/unit)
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
    default:
      return value;
    }
  }

  /**
   * Parses a pressure specification from JSON.
   *
   * @param element the JSON element (number in bara or object with value/unit)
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
      return value / 14.696;
    case "atm":
      return value * 1.01325;
    default:
      return value;
    }
  }

  /**
   * Converts a double array to a JSON array.
   *
   * @param arr the double array
   * @return the JSON array
   */
  private static JsonArray toJsonArray(double[] arr) {
    JsonArray ja = new JsonArray();
    if (arr != null) {
      for (double v : arr) {
        ja.add(Double.isFinite(v) ? Double.valueOf(v) : null);
      }
    }
    return ja;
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
    ApiEnvelope.applyStandardFields(error, "runPVT", null, ApiEnvelope.validationStatus(false, "input", message),
        ApiEnvelope.qualityGate("failed", message, true));
    return GSON.toJson(error);
  }
}
