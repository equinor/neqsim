package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.process.automation.ProcessAutomation;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Cross-validation runner that compares the same process model under different thermodynamic models (equations of
 * state) to quantify model-selection risk.
 *
 * <p>
 * This is a key enabler for UniSim–NeqSim cooperation: an engineer can export a UniSim model (typically Peng-Robinson),
 * convert it to NeqSim JSON, then run cross-validation against CPA, GERG-2008, or other EoS that UniSim does not offer
 * — all in a single MCP tool call.
 * </p>
 *
 * <h2>Input JSON Format:</h2>
 *
 * <pre>{@code { "baseProcess": { ... standard process JSON ... }, "models": ["SRK", "PR", "CPA",
 * "GERG2008"], "compareVariables": [ {"address": "HP Sep.gasOutStream.temperature", "unit": "C"},
 * {"address": "Compressor.power", "unit": "kW"}, {"address": "HP Sep.gasOutStream.density", "unit":
 * "kg/m3"} ], "tolerances": { "temperature": 2.0, "pressure": 0.5, "density": 5.0, "default": 10.0
 * }, "mixingRules": { "CPA": "10" } } }</pre>
 *
 * <p>
 * Each model gets its own standard mixing rule, unless {@code mixingRules} names one. A temperature is compared in
 * kelvin, so its tolerance is a temperature difference (2 K when not given). Other tolerances are in percent. A fluid
 * from an E300 file has its model in the file, so it can not be compared here.
 * </p>
 *
 * @author Even Solbraa @version 1.0
 */
public class CrossValidationRunner {

  /** JSON serializer used for cross-validation requests and results. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /** Maximum number of EoS models per comparison to prevent resource exhaustion. */
  private static final int MAX_MODELS = 10;

  /**
   * Creates no runner instance because all operations are static.
   */
  private CrossValidationRunner() {
  }

  /**
   * Runs the same process definition under multiple thermodynamic models and compares key output variables across all
   * models.
   *
   * @param json JSON specification with baseProcess, models, and compareVariables
   * @return JSON string with per-model results, deviations, and risk flags
   */
  public static String crossValidate(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide a JSON with 'baseProcess', 'models' array, and 'compareVariables' array");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure well-formed JSON");
    }

    // --- Validate required fields ---
    if (!input.has("baseProcess")) {
      return errorJson("MISSING_FIELD", "'baseProcess' is required",
          "Include the standard NeqSim process JSON under 'baseProcess'");
    }
    if (!input.has("models") || !input.get("models").isJsonArray()) {
      return errorJson("MISSING_FIELD", "'models' array is required",
          "Provide an array of EoS names, e.g. [\"SRK\", \"PR\", \"CPA\"]");
    }

    JsonObject baseProcess = input.getAsJsonObject("baseProcess");
    JsonArray modelsArray = input.getAsJsonArray("models");

    if (modelsArray.size() < 2) {
      return errorJson("INSUFFICIENT_MODELS", "Need at least 2 models for cross-validation",
          "Provide 2+ model names in the 'models' array");
    }
    if (modelsArray.size() > MAX_MODELS) {
      return errorJson("TOO_MANY_MODELS", "Maximum " + MAX_MODELS + " models per cross-validation",
          "Reduce the number of models");
    }

    // Parse compare variables
    List<CompareSpec> compareSpecs = new ArrayList<>();
    Set<String> addresses = new TreeSet<>();
    if (input.has("compareVariables") && input.get("compareVariables").isJsonArray()) {
      for (JsonElement elem : input.getAsJsonArray("compareVariables")) {
        JsonObject spec = elem.getAsJsonObject();
        String address = spec.get("address").getAsString();
        if (!addresses.add(address)) {
          return errorJson("DUPLICATE_ADDRESS", "Repeated comparison address: " + address,
              "Use one entry and one unit per address in compareVariables");
        }
        compareSpecs.add(new CompareSpec(address, spec.has("unit") ? spec.get("unit").getAsString() : ""));
      }
    }

    // Parse tolerances
    Map<String, Double> tolerances = new LinkedHashMap<>();
    if (input.has("tolerances") && input.get("tolerances").isJsonObject()) {
      for (Map.Entry<String, JsonElement> entry : input.getAsJsonObject("tolerances").entrySet()) {
        tolerances.put(entry.getKey().toLowerCase(), entry.getValue().getAsDouble());
      }
    }
    double defaultTolerance = tolerances.getOrDefault("default", 10.0);

    // --- Run each model ---
    long totalStart = System.currentTimeMillis();
    List<ModelRun> modelRuns = new ArrayList<>();

    for (JsonElement modelElem : modelsArray) {
      String modelName = modelElem.getAsString();
      ModelRun run = runWithModel(baseProcess, modelName, compareSpecs,
          input.has("mixingRules") ? input.getAsJsonObject("mixingRules") : new JsonObject());
      modelRuns.add(run);
    }

    // --- Compute cross-model statistics ---
    JsonObject result = new JsonObject();
    result.addProperty("status", "success");
    result.addProperty("modelsCompared", modelsArray.size());
    result.addProperty("computationTimeMs", System.currentTimeMillis() - totalStart);

    // Per-model results
    JsonArray modelResults = new JsonArray();
    for (ModelRun run : modelRuns) {
      modelResults.add(run.toJson());
    }
    result.add("modelResults", modelResults);

    JsonArray comparisons = new JsonArray();
    for (CompareSpec spec : compareSpecs) {
      comparisons.add(compare(spec, modelRuns, tolerances, defaultTolerance));
    }
    result.add("crossComparison", comparisons);
    addRiskAssessment(result, comparisons, modelRuns);

    return GSON.toJson(result);
  }

  /**
   * Runs the process with a specific EoS model, extracting the requested variables.
   *
   * @param baseProcess the base process JSON definition
   * @param modelName the EoS model name to use
   * @param compareSpecs list of variables to extract after simulation
   * @param mixingRules mixing rules that the user has given for some of the models
   * @return a ModelRun containing extracted values and convergence status
   */
  private static ModelRun runWithModel(JsonObject baseProcess, String modelName, List<CompareSpec> compareSpecs,
      JsonObject mixingRules) {
    ModelRun run = new ModelRun(modelName);
    long start = System.currentTimeMillis();

    try {
      JsonObject processJson = baseProcess.deepCopy();
      JsonElement rule = mixingRules.get(modelName);
      if (setModel(processJson, modelName, rule == null ? null : rule.getAsString(), run) == 0) {
        throw new IllegalArgumentException("No fluid with 'components' was found in baseProcess");
      }
      AtomicReference<ProcessSystem> system = new AtomicReference<>();
      AtomicReference<ProcessModel> plant = new AtomicReference<>();
      JsonObject reply = JsonParser
          .parseString(ProcessRunner.validateAndRun(GSON.toJson(processJson), system::set, plant::set))
          .getAsJsonObject();
      JsonObject gate = reply.has("qualityGate") ? reply.getAsJsonObject("qualityGate") : new JsonObject();
      String verdict = gate.has("verdict") ? gate.get("verdict").getAsString() : "";
      if (!"success".equals(reply.get("status").getAsString())) {
        run.error = "Simulation failed: " + (reply.has("errors") ? reply.get("errors").toString() : reply.toString());
      } else if ("failed".equals(verdict)) {
        // Identify the actual models even when the process failed its physical checks. Do not compare its values.
        if (system.get() != null || plant.get() != null) {
          run.useProcess(system.get(), plant.get());
        }
        run.error = "The process is not solved with this model: " + gate.get("summary").getAsString();
      } else {
        run.converged = true;
        run.useProcess(system.get(), plant.get());
        ProcessAutomation auto = plant.get() == null ? system.get().getAutomation() : plant.get().getAutomation();
        for (CompareSpec spec : compareSpecs) {
          try {
            double value = auto.getVariableValue(spec.address, spec.unit);
            if (Double.isFinite(value)) {
              run.values.put(spec.address, value);
            } else {
              run.extractionErrors.put(spec.address, "The value is not a number");
            }
          } catch (Exception e) {
            run.extractionErrors.put(spec.address, e.getMessage());
          }
        }
        if (reply.has("warnings") && reply.get("warnings").isJsonArray()) {
          for (JsonElement warning : reply.getAsJsonArray("warnings")) {
            run.warnings.add(warning.isJsonPrimitive() ? warning.getAsString() : warning.toString());
          }
        }
      }
    } catch (Exception e) {
      run.error = e.getMessage();
      run.converged = false;
    }

    run.computationTimeMs = System.currentTimeMillis() - start;
    return run;
  }

  /**
   * Changes the model of every fluid in a process definition.
   *
   * @param element part of the process definition
   * @param modelName model to use
   * @param mixingRule mixing rule, or null for the standard rule of the model
   * @param run result of this model, for warnings
   * @return number of changed fluids
   * @throws IllegalArgumentException for a fluid from an E300 file
   */
  private static int setModel(JsonElement element, String modelName, String mixingRule, ModelRun run) {
    int changed = 0;
    if (element.isJsonArray()) {
      for (JsonElement item : element.getAsJsonArray()) {
        changed += setModel(item, modelName, mixingRule, run);
      }
      return changed;
    }
    if (!element.isJsonObject()) {
      return 0;
    }
    JsonObject object = element.getAsJsonObject();
    if (object.has("e300") || object.has("e300FilePath")) {
      throw new IllegalArgumentException("The fluid comes from an E300 file, which decides the equation of state. "
          + "Give the fluid with 'components' or 'characterizedComponents' to compare models");
    }
    if (object.has("components") || object.has("characterizedComponents") || object.has("tbpFractions")) {
      object.addProperty("model", modelName);
      object.remove("mixingRule");
      if (mixingRule != null) {
        object.addProperty("mixingRule", mixingRule);
      }
      for (String tuned : new String[] {"binaryInteractionParameters", "characterizedComponents"}) {
        if (object.has(tuned)) {
          run.warnings
              .add("The values in '" + tuned + "' are used unchanged. They are often tuned for one model only.");
        }
      }
      return 1;
    }
    for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
      changed += setModel(entry.getValue(), modelName, mixingRule, run);
    }
    return changed;
  }

  /**
   * Compares one variable between the solved models.
   *
   * @param spec variable to compare
   * @param runs results of all models
   * @param tolerances tolerances by part of the variable name
   * @param defaultTol tolerance in percent for other variables
   * @return comparison, without {@code riskLevel} when fewer than two models gave a value
   */
  private static JsonObject compare(CompareSpec spec, List<ModelRun> runs, Map<String, Double> tolerances,
      double defaultTol) {
    JsonObject comp = new JsonObject();
    comp.addProperty("address", spec.address);
    comp.addProperty("unit", spec.unit);
    JsonObject perModel = new JsonObject();
    java.util.DoubleSummaryStatistics values = new java.util.DoubleSummaryStatistics();
    for (ModelRun run : runs) {
      if (run.converged && run.values.containsKey(spec.address)) {
        values.accept(run.values.get(spec.address));
        perModel.addProperty(run.modelName, run.values.get(spec.address));
      }
    }
    comp.add("values", perModel);
    if (values.getCount() < 2) {
      return comp;
    }
    String address = spec.address.toLowerCase(Locale.ROOT);
    boolean temperature = address.contains("temperature");
    double spread = values.getMax() - values.getMin();
    comp.addProperty("min", values.getMin());
    comp.addProperty("max", values.getMax());
    comp.addProperty("mean", values.getAverage());
    comp.addProperty("spread", spread);
    double tolerance = temperature ? 2.0 : defaultTol;
    for (Map.Entry<String, Double> entry : tolerances.entrySet()) {
      if (address.contains(entry.getKey())) {
        tolerance = entry.getValue();
        break;
      }
    }
    double size;
    if (temperature) {
      size = spec.unit.endsWith("F") || spec.unit.endsWith("R") ? spread / 1.8 : spread;
      comp.addProperty("spreadK", size);
      comp.addProperty("toleranceK", tolerance);
    } else {
      size = relativeSpreadPercent(spread, values.getAverage());
      if (Double.isFinite(size)) {
        comp.addProperty("spreadPercent", Math.round(size * 100.0) / 100.0);
      } else {
        comp.addProperty("spreadPercentStatus", "Undefined because nonidentical values have zero mean");
      }
      comp.addProperty("tolerancePercent", tolerance);
    }
    comp.addProperty("withinTolerance", size <= tolerance);
    comp.addProperty("riskLevel", size <= tolerance ? "LOW" : size <= 2.0 * tolerance ? "MEDIUM" : "HIGH");
    return comp;
  }

  /**
   * Measures the spread relative to the magnitude of the mean.
   *
   * @param spread maximum minus minimum
   * @param mean arithmetic mean
   * @return spread in percent, zero for agreement and positive infinity for unequal values with zero mean
   */
  static double relativeSpreadPercent(double spread, double mean) {
    return spread == 0.0 ? 0.0 : 100.0 * (spread / Math.abs(mean));
  }

  /**
   * Finds solved models that ended with the same equation of state and mixing rule.
   *
   * @param runs results of all models
   * @return pairs of model names, empty when all are different
   */
  private static List<String> sameModels(List<ModelRun> runs) {
    List<String> same = new ArrayList<>();
    Map<String, String> used = new LinkedHashMap<>();
    for (ModelRun run : runs) {
      if (run.converged) {
        String other = used.putIfAbsent(run.modelUsed + run.mixingRuleUsed, run.modelName);
        if (other != null) {
          same.add(other + " and " + run.modelName);
        }
      }
    }
    return same;
  }

  /**
   * Builds the overall risk assessment and the quality gate.
   *
   * @param result reply that gets the assessment, warnings and quality gate
   * @param comparisons comparison of each variable
   * @param runs list of model run results
   */
  private static void addRiskAssessment(JsonObject result, JsonArray comparisons, List<ModelRun> runs) {
    Map<String, Integer> levels = new LinkedHashMap<>();
    JsonArray warnings = new JsonArray();
    if (comparisons.isEmpty()) {
      warnings.add("No variables were supplied in compareVariables");
    }
    for (JsonElement element : comparisons) {
      JsonObject comparison = element.getAsJsonObject();
      if (comparison.has("riskLevel")) {
        levels.merge(comparison.get("riskLevel").getAsString(), 1, Integer::sum);
      } else {
        warnings.add("Not compared: " + comparison.get("address").getAsString()
            + ". Fewer than two models gave a value, see extractionErrors in modelResults.");
      }
    }
    int failed = 0;
    for (ModelRun run : runs) {
      if (!run.converged) {
        failed++;
        warnings.add("Model " + run.modelName + " gave no result: " + run.error);
      }
    }
    List<String> same = sameModels(runs);
    if (!same.isEmpty()) {
      warnings.add("These models gave the same equation of state and mixing rule, so they say nothing about the choice "
          + "of model: " + String.join(", ", same));
    }
    int compared = levels.values().stream().mapToInt(Integer::intValue).sum();
    int high = levels.getOrDefault("HIGH", 0);
    int medium = levels.getOrDefault("MEDIUM", 0);
    String overall;
    if (compared == 0 || !same.isEmpty()) {
      overall = "NOT ASSESSED — " + (same.isEmpty() ? "no variable was compared" : "some models were equal");
    } else if (high > 0) {
      overall = "HIGH — significant model-selection sensitivity detected";
    } else if (medium > 0) {
      overall = "MEDIUM — moderate sensitivity, review flagged variables";
    } else if (compared < comparisons.size()) {
      overall = "NOT ASSESSED — only " + compared + " of " + comparisons.size() + " variables were compared";
    } else {
      overall = "LOW — results consistent across the " + (runs.size() - failed) + " models that solved";
    }
    JsonObject assessment = new JsonObject();
    assessment.addProperty("totalVariables", comparisons.size());
    assessment.addProperty("comparedVariables", compared);
    assessment.addProperty("lowRisk", levels.getOrDefault("LOW", 0));
    assessment.addProperty("mediumRisk", medium);
    assessment.addProperty("highRisk", high);
    assessment.addProperty("failedModels", failed);
    assessment.addProperty("overallRisk", overall);
    JsonArray recommendations = new JsonArray();
    if (high > 0) {
      recommendations.add("High-risk variables show >2x tolerance spread across EoS models. "
          + "Validate against experimental data before finalizing design.");
    }
    if (failed > 0) {
      recommendations.add(failed + " model(s) gave no result. Check if the fluid is compatible with those EoS.");
    }
    if (overall.startsWith("LOW") && failed == 0) {
      recommendations.add("All variables consistent across models. Model selection has low impact on these results.");
    }
    assessment.add("recommendations", recommendations);
    result.add("riskAssessment", assessment);
    result.add("warnings", warnings);
    result.add("qualityGate",
        warnings.size() == 0 ? ApiEnvelope.qualityGate("passed", "All models solved and all variables compared", true)
            : ApiEnvelope.qualityGate("warning", warnings.get(0).getAsString(), true));
  }

  // --- Helper classes ---

  /**
   * Requested output variable and unit for a model comparison.
   */
  private static class CompareSpec {
    /** Automation address of the variable to compare. */
    final String address;
    /** Unit requested for the comparison output. */
    final String unit;

    /**
     * Creates a comparison specification.
     *
     * @param address automation address of the variable
     * @param unit requested output unit
     */
    CompareSpec(String address, String unit) {
      this.address = address;
      this.unit = unit;
    }
  }

  /**
   * Outcome and extracted values for one thermodynamic model run.
   */
  private static class ModelRun {
    /** Name of the requested thermodynamic model. */
    final String modelName;
    /** Whether the process model converged. */
    boolean converged;
    /** Name of the model used in the completed run. */
    String modelUsed = "";
    /** Mixing rule used in the completed run. */
    String mixingRuleUsed = "";
    /** Error message from the run, if it failed. */
    String error;
    /** Wall-clock computation time in milliseconds. */
    long computationTimeMs;
    /** Extracted values indexed by comparison address. */
    final Map<String, Double> values = new LinkedHashMap<>();
    /** Errors encountered while extracting values. */
    final Map<String, String> extractionErrors = new LinkedHashMap<>();
    /** Warnings produced during the run. */
    final List<String> warnings = new ArrayList<>();

    /**
     * Creates an outcome for the requested thermodynamic model.
     *
     * @param modelName requested model name
     */
    ModelRun(String modelName) {
      this.modelName = modelName;
    }

    /**
     * Reads back the equation of state and mixing rule of the solved streams.
     *
     * @param system solved process, or null for a plant
     * @param plant solved plant, or null for one process
     */
    void useProcess(ProcessSystem system, ProcessModel plant) {
      Set<String> models = new TreeSet<>();
      Set<String> rules = new TreeSet<>();
      for (ProcessSystem area : plant == null ? Collections.singletonList(system) : plant.getAllProcesses()) {
        for (ProcessEquipmentInterface unit : area.getUnitOperations()) {
          if (unit instanceof StreamInterface) {
            models.add(((StreamInterface) unit).getFluid().getModelName());
            rules.add(String.valueOf(((StreamInterface) unit).getFluid().getMixingRuleName()));
          }
        }
      }
      modelUsed = String.join(", ", models);
      mixingRuleUsed = String.join(", ", rules);
    }

    /**
     * Gives the result of this model.
     *
     * @return JSON object for the reply
     */
    JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("model", modelName);
      obj.addProperty("equationOfStateUsed", modelUsed);
      obj.addProperty("mixingRuleUsed", mixingRuleUsed);
      obj.addProperty("converged", converged);
      obj.addProperty("computationTimeMs", computationTimeMs);
      if (error != null) {
        obj.addProperty("error", error);
      }
      if (!values.isEmpty()) {
        JsonObject vals = new JsonObject();
        for (Map.Entry<String, Double> entry : values.entrySet()) {
          vals.addProperty(entry.getKey(), entry.getValue());
        }
        obj.add("values", vals);
      }
      if (!extractionErrors.isEmpty()) {
        JsonObject errs = new JsonObject();
        for (Map.Entry<String, String> entry : extractionErrors.entrySet()) {
          errs.addProperty(entry.getKey(), entry.getValue());
        }
        obj.add("extractionErrors", errs);
      }
      if (!warnings.isEmpty()) {
        JsonArray warnsArr = new JsonArray();
        for (String w : warnings) {
          warnsArr.add(w);
        }
        obj.add("warnings", warnsArr);
      }
      return obj;
    }
  }

  /**
   * Encodes a structured error response.
   *
   * @param code machine-readable error code
   * @param message human-readable error message
   * @param remediation suggested corrective action
   * @return serialized JSON error response
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject obj = new JsonObject();
    obj.addProperty("status", "error");
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    err.addProperty("remediation", remediation);
    obj.add("error", err);
    return GSON.toJson(obj);
  }
}
