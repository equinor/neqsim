package neqsim.mcp.runners;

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
import neqsim.pvtsimulation.simulation.ConstantMassExpansion;
import neqsim.pvtsimulation.simulation.ConstantVolumeDepletion;
import neqsim.pvtsimulation.simulation.DifferentialLiberation;
import neqsim.pvtsimulation.simulation.GOR;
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

  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

  private static final List<String> SUPPORTED_EXPERIMENTS = Collections
      .unmodifiableList(Arrays.asList("CME", "CVD", "differentialLiberation", "saturationPressure",
          "saturationTemperature", "separatorTest", "swellingTest", "GOR", "viscosity"));

  /**
   * Private constructor — all methods are static.
   */
  private PVTRunner() {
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
          "Provide a valid JSON PVT specification with 'experiment', 'components', etc.");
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

    // --- Parse model ---
    String model = input.has("model") ? input.get("model").getAsString().toUpperCase() : "SRK";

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

    // --- Parse components ---
    if (!input.has("components")) {
      return errorJson("MISSING_COMPONENTS", "No 'components' specified",
          "Provide a components map, e.g. {\"methane\": 0.85, \"ethane\": 0.15}");
    }
    JsonObject componentsJson = input.getAsJsonObject("components");
    Map<String, Double> components = new HashMap<>();
    for (Map.Entry<String, JsonElement> entry : componentsJson.entrySet()) {
      components.put(entry.getKey(), entry.getValue().getAsDouble());
    }

    // --- Create fluid ---
    SystemInterface fluid;
    try {
      fluid = createFluid(model, temperatureK, pressureBara);
      for (Map.Entry<String, Double> comp : components.entrySet()) {
        fluid.addComponent(comp.getKey(), comp.getValue());
      }
      fluid.setMixingRule(mixingRule);
      fluid.setMultiPhaseCheck(!"swellingTest".equals(experiment));
    } catch (Exception e) {
      return errorJson("FLUID_ERROR", "Failed to create fluid: " + e.getMessage(),
          "Check component names and compositions");
    }

    try {
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("experiment", experiment);

      JsonObject data;
      switch (experiment) {
      case "CME":
        data = runCME(fluid, temperatureK, pressures);
        break;
      case "CVD":
        data = runCVD(fluid, temperatureK, pressures);
        break;
      case "differentialLiberation":
        data = runDL(fluid, temperatureK, pressures);
        break;
      case "saturationPressure":
        data = runSaturationPressure(fluid);
        break;
      case "saturationTemperature":
        data = runSaturationTemperature(fluid);
        break;
      case "separatorTest":
        data = runStages(fluid, config, true);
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
      result.add("data", data);

      // Provenance
      ResultProvenance provenance = new ResultProvenance();
      provenance.setThermodynamicModel(model);
      provenance.setMixingRule(mixingRule);
      provenance.setCalculationType("PVT " + experiment);
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runPVT"));
      provenance.addValidationPassed("pvt_experiment_completed");
      result.add("provenance", GSON.toJsonTree(provenance));

      ApiEnvelope.applyStandardFields(result, "runPVT", provenance,
          ApiEnvelope.validationStatus(true, "calculation", "PVT experiment completed"),
          ApiEnvelope.qualityGate("passed", "PVT experiment completed", true));

      return GSON.toJson(result);
    } catch (Exception e) {
      return errorJson("PVT_ERROR", "PVT calculation failed: " + e.getMessage(),
          "Check fluid definition and experiment parameters");
    }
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
   * @return JSON object with CME results
   */
  private static JsonObject runCME(SystemInterface fluid, double temperatureK, double[] pressures) {
    ConstantMassExpansion cme = new ConstantMassExpansion(fluid);
    double[] temps = new double[pressures.length];
    Arrays.fill(temps, temperatureK);
    cme.setTemperaturesAndPressures(temps, pressures);
    cme.runCalc();

    JsonObject data = new JsonObject();
    data.addProperty("saturationPressure_bara", cme.getSaturationPressure());
    data.add("relativeVolume", toJsonArray(cme.getRelativeVolume()));
    data.add("liquidRelativeVolume", toJsonArray(cme.getLiquidRelativeVolume()));
    data.add("Yf actor", toJsonArray(cme.getYfactor()));
    data.add("Yfactor", data.get("Yf actor"));
    data.add("oilDensity_kg_m3", toJsonArray(cme.getOilDensity()));
    data.add("oilViscosity_Pa_s", toJsonArray(cme.getOilViscosity()));
    JsonObject units = new JsonObject();
    units.addProperty("density", "kg/m3");
    units.addProperty("viscosity", "Pa s");
    units.addProperty("isoThermalCompressibility", "1/bar");
    units.addProperty("liquidRelativeVolume", "%");
    data.add("units", units);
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
   * @return JSON object with CVD results
   */
  private static JsonObject runCVD(SystemInterface fluid, double temperatureK, double[] pressures) {
    ConstantVolumeDepletion cvd = new ConstantVolumeDepletion(fluid);
    double[] temps = new double[pressures.length];
    Arrays.fill(temps, temperatureK);
    cvd.setTemperaturesAndPressures(temps, pressures);
    cvd.runCalc();

    JsonObject data = new JsonObject();
    data.addProperty("saturationPressure_bara", cvd.getSaturationPressure());
    data.add("relativeVolume", toJsonArray(cvd.getRelativeVolume()));
    data.add("liquidRelativeVolume", toJsonArray(cvd.getLiquidRelativeVolume()));
    data.add("Zmix", toJsonArray(cvd.getZmix()));
    data.add("Zgas", toJsonArray(cvd.getZgas()));
    data.add("cummulativeMolePercDepleted", toJsonArray(cvd.getCummulativeMolePercDepleted()));
    data.add("liquidDropoutCurve", toJsonArray(cvd.getLiquidDropoutCurve()));
    return data;
  }

  /**
   * Runs a Differential Liberation experiment.
   *
   * @param fluid the thermodynamic system
   * @param temperatureK temperature in Kelvin
   * @param pressures pressure points in bara
   * @return JSON object with DL results
   */
  private static JsonObject runDL(SystemInterface fluid, double temperatureK, double[] pressures) {
    DifferentialLiberation dl = new DifferentialLiberation(fluid);
    dl.setPressures(pressures);
    dl.setTemperature(temperatureK);
    dl.runCalc();

    JsonObject data = new JsonObject();
    data.addProperty("saturationPressure_bara", dl.getSaturationPressure());
    data.add("Bo", toJsonArray(dl.getBo()));
    data.add("Bg", toJsonArray(dl.getBg()));
    data.add("Rs", toJsonArray(dl.getRs()));
    data.add("Zgas", toJsonArray(dl.getZgas()));
    data.add("relGasGravity", toJsonArray(dl.getRelGasGravity()));
    data.add("oilDensity", toJsonArray(dl.getOilDensity()));
    data.add("shrinkage", toJsonArray(dl.getShrinkage()));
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
    JsonObject data = new JsonObject();
    data.addProperty("saturationPressure_bara", satP.getSaturationPressure());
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
    JsonObject data = new JsonObject();
    data.addProperty("saturationTemperature_K", satT.getTemperature());
    data.addProperty("saturationTemperature_C", satT.getTemperature() - 273.15);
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
    } else {
      GOR gor = new GOR(fluid);
      gor.setTemperaturesAndPressures(temps, presses);
      gor.runCalc();
      data.add("GOR", toJsonArray(gor.getGOR()));
      data.add("Bo", toJsonArray(gor.getBofactor()));
    }
    return data;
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
    return data;
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Utility methods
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
