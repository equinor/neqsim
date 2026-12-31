package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import neqsim.process.automation.AutomationDiagnostics;
import neqsim.process.automation.ProcessAutomation;
import neqsim.process.automation.SimulationVariable;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.process.processmodel.lifecycle.ProcessModelState;
import neqsim.process.processmodel.lifecycle.ProcessSystemState;

/**
 * Stateless automation and lifecycle runner for MCP integration.
 *
 * <p>
 * Provides string-addressable variable access via {@link ProcessAutomation} and lifecycle state management via
 * {@link ProcessSystemState}. Designed for agentic workflows where LLMs need to discover, read, and write simulation
 * variables without navigating Java class hierarchies.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class AutomationRunner {

  /** Strict JSON parser used for batched automation requests. */
  private static final Gson BATCH_JSON = new GsonBuilder().setStrictness(com.google.gson.Strictness.STRICT).create();

  /** JSON serializer used for automation responses. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private AutomationRunner() {
  }

  /**
   * Resolves a process definition to a solved process system.
   *
   * <p>
   * A registered model handle is served from the solved-model cache, so repeated reads against the same model answer
   * immediately instead of rebuilding and re-solving a flowsheet that can take minutes. Inline JSON is built and run as
   * before.
   * </p>
   *
   * @param processJsonOrModelId inline process JSON, or a model handle from {@code manageModel}
   * @return the solved process system
   * @throws IllegalStateException if the process fails to build or solve
   */
  private static ProcessSystem solvedProcess(String processJsonOrModelId) {
    if (ModelRegistry.isModelHandle(processJsonOrModelId)) {
      return ModelRegistry.solvedProcess(processJsonOrModelId);
    }
    SimulationResult simResult = ProcessSystem.fromJsonAndRun(processJsonOrModelId);
    if (simResult.isError()) {
      throw new IllegalStateException("Process failed: " + simResult.getErrors());
    }
    return simResult.getProcessSystem();
  }

  /**
   * Returns equipment names from an inline process or a registered model's solved snapshot.
   *
   * <p>
   * Builds and runs the process, then queries {@link ProcessAutomation#getUnitList()} to discover all addressable
   * equipment.
   * </p>
   *
   * @param processJson inline JSON or a registered model handle
   * @return JSON string with list of unit names and their types
   */
  public static String listUnits(String processJson) {
    if (processJson == null || processJson.trim().isEmpty()) {
      return errorJson("listSimulationUnits", "INPUT_ERROR", "JSON input is null or empty");
    }
    try {
      ProcessSystem process = solvedProcess(processJson);
      ProcessAutomation auto = process.getAutomation();
      List<String> units = auto.getUnitList();

      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      JsonArray unitsArray = new JsonArray();
      for (String unit : units) {
        JsonObject unitObj = new JsonObject();
        unitObj.addProperty("name", unit);
        unitObj.addProperty("type", auto.getEquipmentType(unit));
        unitsArray.add(unitObj);
      }
      result.add("units", unitsArray);
      result.addProperty("count", units.size());
      return standardResponse(result, "listSimulationUnits", "automation unit discovery", "Unit discovery completed");
    } catch (Exception e) {
      return errorJson("listSimulationUnits", "ERROR", "Failed to list units: " + e.getMessage());
    }
  }

  /**
   * Lists variables for one unit in an inline process or a registered model. If the unit name is incorrect, returns
   * suggestions.
   *
   * @param processJson inline JSON or a registered model handle
   * @param unitName the equipment unit name to query variables for
   * @return JSON string with list of variables including address, type, unit, and description
   */
  public static String listVariables(String processJson, String unitName) {
    if (processJson == null || processJson.trim().isEmpty()) {
      return errorJson("listUnitVariables", "INPUT_ERROR", "JSON input is null or empty");
    }
    if (unitName == null || unitName.trim().isEmpty()) {
      return errorJson("listUnitVariables", "INPUT_ERROR", "Unit name is null or empty");
    }
    try {
      ProcessAutomation auto;
      if (ModelRegistry.isModelHandle(processJson)) {
        // Share the solved flowsheet with inventory and batch reads, but keep diagnostics local.
        auto = new ProcessAutomation(ModelRegistry.solvedProcess(processJson));
      } else {
        SimulationResult simResult = ProcessSystem.fromJsonAndRun(processJson);
        if (simResult.isError()) {
          return errorJson("listUnitVariables", "SIMULATION_ERROR",
              "Process failed: " + simResult.getErrors().toString());
        }
        auto = simResult.getProcessSystem().getAutomation();
      }

      // Try direct access first; if it fails, use diagnostics
      List<SimulationVariable> vars;
      String resolvedName = unitName;
      String autoCorrection = null;
      try {
        vars = auto.getVariableList(unitName);
      } catch (IllegalArgumentException e) {
        // Accept other case and spacing, otherwise return suggestions
        List<String> validUnits = auto.getUnitList();
        AutomationDiagnostics diag = auto.getDiagnostics();
        String corrected = diag.autoCorrectName(unitName, validUnits);
        if (corrected != null) {
          vars = auto.getVariableList(corrected);
          resolvedName = corrected;
          autoCorrection = corrected;
          diag.recordFailure("list", unitName, AutomationDiagnostics.ErrorCategory.UNIT_NOT_FOUND, corrected);
        } else {
          // Return diagnostic with suggestions
          AutomationDiagnostics.DiagnosticResult diagResult = diag.diagnoseUnitNotFound(unitName, validUnits);
          diag.recordFailure("list", unitName, AutomationDiagnostics.ErrorCategory.UNIT_NOT_FOUND, null);
          return standardResponse(diagResult.toJson(), "listUnitVariables", "automation variable discovery",
              "Variable discovery failed");
        }
      }

      JsonObject result = new JsonObject();
      result.addProperty("status", autoCorrection != null ? "auto_corrected" : "success");
      result.addProperty("unitName", resolvedName);
      if (autoCorrection != null) {
        result.addProperty("originalName", unitName);
        result.addProperty("autoCorrection", autoCorrection);
        result.addProperty("remediation", "Unit name auto-corrected from '" + unitName + "' to '" + autoCorrection
            + "'. Use the corrected name in future calls.");
      }
      result.addProperty("equipmentType", auto.getEquipmentType(resolvedName));
      JsonArray varsArray = new JsonArray();
      for (SimulationVariable v : vars) {
        JsonObject varObj = new JsonObject();
        varObj.addProperty("address", v.getAddress());
        varObj.addProperty("name", v.getName());
        varObj.addProperty("type", v.getType().name());
        varObj.addProperty("defaultUnit", v.getDefaultUnit());
        varObj.addProperty("description", v.getDescription());
        addVariableMetadata(varObj, v);
        varsArray.add(varObj);
      }
      result.add("variables", varsArray);
      result.addProperty("count", vars.size());
      return standardResponse(result, "listUnitVariables", "automation variable discovery",
          "Variable discovery completed");
    } catch (Exception e) {
      return errorJson("listUnitVariables", "ERROR", "Failed to list variables: " + e.getMessage());
    }
  }

  /**
   * Validate the entire read plan before resolving a model or running a simulation. Bound the mirrored response as well
   * as the work. A batch contains only addresses and optional units.
   *
   * @param text JSON array of read requests
   * @param defaultUnit unit when a row has no override
   * @return validated requests in input order, or null for malformed input
   */
  private static JsonArray parseReadBatch(String text, String defaultUnit) {
    if (text.length() > 32768) {
      return null;
    }
    JsonArray requests;
    try {
      requests = BATCH_JSON.fromJson(text, JsonArray.class);
    } catch (com.google.gson.JsonParseException invalid) {
      return null;
    }
    if (requests == null || requests.size() == 0 || requests.size() > 64) {
      return null;
    }
    for (JsonElement item : requests) {
      if (!item.isJsonObject()) {
        return null;
      }
      JsonObject request = item.getAsJsonObject();
      if (!request.has("unit")) {
        request.addProperty("unit", defaultUnit);
      }
      if (request.size() != 2 || !validReadField(request.get("address"), 256)
          || !validReadField(request.get("unit"), 32)) {
        return null;
      }
    }
    return requests;
  }

  /**
   * Checks that a read-request field is a non-empty string within its length limit.
   *
   * @param field JSON value to validate
   * @param limit maximum allowed string length
   * @return {@code true} if the field is a non-empty string within the limit
   */
  private static boolean validReadField(JsonElement field, int limit) {
    return field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString()
        && field.getAsString().length() <= limit && !field.getAsString().trim().isEmpty();
  }

  /**
   * Read every requested quantity from the same solved snapshot. Use direct lookup so a misspelled tag cannot silently
   * substitute another stream in a material balance.
   *
   * @param auto automation facade for the solved process
   * @param requests validated addresses and units
   * @return standard response with one result per request, including failed lookups
   */
  private static String readBatch(ProcessAutomation auto, JsonArray requests) {
    JsonObject result = new JsonObject();
    JsonArray readings = new JsonArray();
    int failures = 0;
    for (JsonElement item : requests) {
      JsonObject row = item.getAsJsonObject();
      // The value is in this unit: a unit of another quantity gives an error row instead.
      row.add("requestedUnit", row.remove("unit"));
      readings.add(row);
      try {
        double value = auto.getVariableValue(row.get("address").getAsString(), row.get("requestedUnit").getAsString());
        if (Double.isFinite(value)) {
          row.addProperty("status", "success");
          row.addProperty("value", value);
          continue;
        }
        row.addProperty("code", "NON_FINITE_VALUE");
      } catch (IllegalArgumentException invalid) {
        row.addProperty("code", "INVALID_ADDRESS_OR_UNIT");
      } catch (RuntimeException unavailable) {
        row.addProperty("code", "READ_FAILED");
      }
      row.addProperty("status", "error");
      failures++;
    }
    result.add("readings", readings);
    result.addProperty("failedCount", failures);
    if (failures > 0) {
      result.addProperty("status", "error");
      result.addProperty("code", "BATCH_READ_FAILED");
      result.addProperty("message", failures + " variable reads failed. Check addresses with listUnitVariables.");
    }
    return standardResponse(result, "getSimulationVariable", "automation batch read", "Variable reads completed");
  }

  /**
   * Runs a process from JSON and reads a specific variable value. A spelling error in the property name is corrected
   * and reported. An unknown unit name gives an error with suggestions.
   *
   * @param processJson inline process JSON, a registered model handle or an absolute server-side JSON file path
   * @param address one dot-notation address or a JSON array of 1-64 exact address and unit requests
   * @param unit the desired unit of measurement (e.g., "C", "bara", "kg/hr")
   * @return JSON string with the variable value, auto-correction info, or diagnostic suggestions
   */
  public static String getVariable(String processJson, String address, String unit) {
    if (processJson == null || processJson.trim().isEmpty()) {
      return errorJson("getSimulationVariable", "INPUT_ERROR", "JSON input is null or empty");
    }
    if (address == null || address.trim().isEmpty()) {
      return errorJson("getSimulationVariable", "INPUT_ERROR", "Variable address is null or empty");
    }
    JsonArray batch = null;
    String trimmed = address.trim();
    if (trimmed.startsWith("[") && (trimmed.endsWith("]") || trimmed.startsWith("[{"))) {
      batch = parseReadBatch(trimmed, unit);
      if (batch == null) {
        return errorJson("getSimulationVariable", "INPUT_ERROR",
            "Expected 1-64 objects with an address and optional unit. Supply a default unit for omitted units.");
      }
    }
    try {
      String input = processJson.trim();
      if (!ModelRegistry.isModelHandle(input) && !input.startsWith("{") && !input.startsWith("[")) {
        if (!new java.io.File(input).isAbsolute()) {
          return errorJson("getSimulationVariable", "INPUT_ERROR",
              "Supply inline JSON, a modelId or an absolute .json path");
        }
        input = ProcessRunner.resolveJsonInput(input).trim();
        if (!input.startsWith("{")) {
          return errorJson("getSimulationVariable", "INPUT_ERROR",
              "Expected a readable UTF-8 .json process object on the server (at most 25 MB)");
        }
        input = ProcessRunner.normalizeProcessJson(input);
      }
      ProcessSystem process = solvedProcess(input);
      ProcessAutomation auto = process.getAutomation();

      if (batch != null) {
        return readBatch(auto, batch);
      }

      // Use safe accessor with self-healing
      return standardResponse(auto.getVariableValueSafe(address, unit), "getSimulationVariable",
          "automation variable read", "Variable read completed");
    } catch (Exception e) {
      return errorJson("getSimulationVariable", "ERROR", "Failed to get variable: " + e.getMessage());
    }
  }

  /**
   * Runs a process from JSON, modifies a variable, re-runs, and returns the updated results. If the address is
   * incorrect, no value is set and the response has suggestions. Also validates values against physical bounds before
   * setting.
   *
   * @param processJson the JSON process definition
   * @param address the dot-notation variable address to modify
   * @param value the new value to set
   * @param unit the unit of the value
   * @return JSON string with the updated simulation results or diagnostic info
   */
  public static String setVariableAndRun(String processJson, String address, double value, String unit) {
    if (processJson == null || processJson.trim().isEmpty()) {
      return errorJson("setSimulationVariable", "INPUT_ERROR", "JSON input is null or empty");
    }
    if (address == null || address.trim().isEmpty()) {
      return errorJson("setSimulationVariable", "INPUT_ERROR", "Variable address is null or empty");
    }
    try {
      SimulationResult simResult = ProcessSystem.fromJsonAndRun(processJson);
      if (simResult.isError()) {
        return errorJson("setSimulationVariable", "SIMULATION_ERROR",
            "Initial run failed: " + simResult.getErrors().toString());
      }
      ProcessSystem process = simResult.getProcessSystem();
      ProcessAutomation auto = process.getAutomation();

      // Use safe accessor with self-healing and bounds validation
      String safeResult = auto.setVariableValueSafe(address, value, unit);
      JsonObject safeObj = JsonParser.parseString(safeResult).getAsJsonObject();
      String status = safeObj.has("status") ? safeObj.get("status").getAsString() : "";

      // If set failed (diagnostic returned), return the diagnostic
      if (!"success".equals(status) && !"auto_corrected".equals(status)) {
        return standardResponse(safeObj, "setSimulationVariable", "automation variable write", "Variable write failed");
      }

      // Re-run the process after modification
      process.run();

      SolvedProcessChecks checks = SolvedProcessChecks.of(process);
      applyChecksToWrite(safeObj, checks);

      // Augment result with simulation report
      String report = process.getReport_json();
      if (report != null && !report.isEmpty()) {
        safeObj.add("simulationReport", JsonParser.parseString(report));
      }

      return standardResponse(safeObj, "setSimulationVariable", "automation variable write",
          "Variable write completed and process reran");
    } catch (Exception e) {
      return errorJson("setSimulationVariable", "ERROR", "Failed to set variable: " + e.getMessage());
    }
  }

  /**
   * Runs a process from JSON and saves its state as a lifecycle snapshot.
   *
   * @param processJson the JSON process definition
   * @param stateName name for the snapshot
   * @param stateVersion version string for the snapshot
   * @return JSON string with the serialized process state
   */
  public static String saveState(String processJson, String stateName, String stateVersion) {
    if (processJson == null || processJson.trim().isEmpty()) {
      return errorJson("saveSimulationState", "INPUT_ERROR", "JSON input is null or empty");
    }
    try {
      ProcessSystem process = solvedProcess(processJson);
      ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
      if (stateName != null && !stateName.trim().isEmpty()) {
        state.setName(stateName);
      }
      if (stateVersion != null && !stateVersion.trim().isEmpty()) {
        state.setVersion(stateVersion);
      }

      String stateJson = state.toJson();

      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("stateName", state.getName());
      result.addProperty("stateVersion", state.getVersion());
      result.add("state", JsonParser.parseString(stateJson));
      return standardResponse(result, "saveSimulationState", "simulation state save", "Simulation state saved");
    } catch (Exception e) {
      return errorJson("saveSimulationState", "ERROR", "Failed to save state: " + e.getMessage());
    }
  }

  /**
   * Compares two process states and returns the differences.
   *
   * @param stateJson1 the first process state as JSON
   * @param stateJson2 the second process state as JSON
   * @return JSON string with the differences between the two states
   */
  public static String compareStates(String stateJson1, String stateJson2) {
    if (stateJson1 == null || stateJson1.trim().isEmpty()) {
      return errorJson("compareSimulationStates", "INPUT_ERROR", "First state JSON is null or empty");
    }
    if (stateJson2 == null || stateJson2.trim().isEmpty()) {
      return errorJson("compareSimulationStates", "INPUT_ERROR", "Second state JSON is null or empty");
    }
    try {
      String kind = stateKind(stateJson1);
      if (kind == null || !kind.equals(stateKind(stateJson2))) {
        return errorJson("compareSimulationStates", "INPUT_ERROR",
            "Supply two states of the same kind, both with 'equipmentStates' or both with 'processStates'. "
                + "Use the 'state' field from saveSimulationState");
      }
      ProcessModelState.ModelDiff diff = "processStates".equals(kind)
          ? ProcessModelState.compare(ProcessModelState.fromJson(stateJson1), ProcessModelState.fromJson(stateJson2))
          : ProcessSystemState.compare(ProcessSystemState.fromJson(stateJson1),
              ProcessSystemState.fromJson(stateJson2));

      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("hasChanges", diff.hasChanges());
      JsonObject diffObj = new JsonObject();
      JsonArray added = new JsonArray();
      for (String name : diff.getAddedEquipment()) {
        added.add(name);
      }
      diffObj.add("addedEquipment", added);
      JsonArray removed = new JsonArray();
      for (String name : diff.getRemovedEquipment()) {
        removed.add(name);
      }
      diffObj.add("removedEquipment", removed);
      JsonObject modified = new JsonObject();
      for (Map.Entry<String, String> entry : diff.getModifiedParameters().entrySet()) {
        modified.addProperty(entry.getKey(), entry.getValue());
      }
      diffObj.add("modifiedParameters", modified);
      diffObj.add("changes", GSON.toJsonTree(diff.getChanges()));
      result.add("diff", diffObj);
      return standardResponse(result, "compareSimulationStates", "simulation state comparison",
          "Simulation states compared");
    } catch (Exception e) {
      return errorJson("compareSimulationStates", "ERROR", "Failed to compare states: " + e.getMessage());
    }
  }

  /**
   * Finds out what a saved state describes.
   *
   * @param stateJson state as JSON
   * @return {@code equipmentStates} for one process, {@code processStates} for a plant model, or null for other JSON
   */
  private static String stateKind(String stateJson) {
    JsonElement state = JsonParser.parseString(stateJson);
    if (state.isJsonObject()) {
      for (String kind : new String[] {"equipmentStates", "processStates"}) {
        if (state.getAsJsonObject().has(kind) && !state.getAsJsonObject().get(kind).isJsonNull()) {
          return kind;
        }
      }
    }
    return null;
  }

  /**
   * Diagnoses a failed automation operation and returns suggestions for fixing it. This is the entry point agents
   * should call when an automation operation returns an error to get actionable remediation hints.
   *
   * @param processJson the JSON process definition
   * @param failedAddress the address that failed (e.g., "HP separator.gasOut.temp")
   * @param operation the operation that failed ("get", "set", or "list")
   * @return JSON string with diagnostic information including suggestions and auto-corrections
   */
  public static String diagnose(String processJson, String failedAddress, String operation) {
    if (processJson == null || processJson.trim().isEmpty()) {
      return errorJson("diagnoseAutomation", "INPUT_ERROR", "JSON input is null or empty");
    }
    if (failedAddress == null || failedAddress.trim().isEmpty()) {
      return errorJson("diagnoseAutomation", "INPUT_ERROR", "Failed address is null or empty");
    }
    try {
      ProcessSystem process = solvedProcess(processJson);
      ProcessAutomation auto = process.getAutomation();
      AutomationDiagnostics diag = auto.getDiagnostics();

      // Parse the address to determine what kind of resolution failed
      String localAddress = failedAddress;
      int areaSepIdx = failedAddress.indexOf(ProcessAutomation.AREA_SEPARATOR);
      if (areaSepIdx >= 0) {
        localAddress = failedAddress.substring(areaSepIdx + ProcessAutomation.AREA_SEPARATOR.length());
      }
      String[] parts = localAddress.split("\\.", 3);
      String unitName = parts.length > 0 ? parts[0] : "";

      // Try to resolve the unit name
      List<String> validUnits = auto.getUnitList();
      String correctedUnit = diag.autoCorrectName(unitName, validUnits);
      boolean unitResolved = validUnits.contains(unitName) || correctedUnit != null;

      JsonObject result = new JsonObject();
      result.addProperty("status", "diagnostic");
      result.addProperty("failedAddress", failedAddress);
      result.addProperty("operation", operation != null ? operation : "unknown");

      if (!unitResolved) {
        // Unit-level failure
        AutomationDiagnostics.DiagnosticResult unitDiag = diag.diagnoseUnitNotFound(unitName, validUnits);
        result.add("diagnosis", JsonParser.parseString(unitDiag.toJson()));
      } else {
        // Unit is fine, check property/port level
        String resolvedUnit = correctedUnit != null ? correctedUnit : unitName;
        List<SimulationVariable> vars = auto.getVariableList(resolvedUnit);

        if (parts.length >= 2) {
          String property = parts[parts.length - 1];
          AutomationDiagnostics.DiagnosticResult propDiag = diag.diagnosePropertyNotFound(failedAddress, resolvedUnit,
              property, vars);
          result.add("diagnosis", JsonParser.parseString(propDiag.toJson()));
        } else {
          // Just provide the list of valid variables as guidance
          JsonArray varsArray = new JsonArray();
          for (SimulationVariable v : vars) {
            JsonObject varObj = new JsonObject();
            varObj.addProperty("address", v.getAddress());
            varObj.addProperty("name", v.getName());
            varObj.addProperty("type", v.getType().name());
            addVariableMetadata(varObj, v);
            varsArray.add(varObj);
          }
          result.add("availableVariables", varsArray);
          result.addProperty("remediation",
              "Use one of the available variable addresses for unit '" + resolvedUnit + "'.");
        }

        if (correctedUnit != null) {
          result.addProperty("unitAutoCorrection", correctedUnit);
          result.addProperty("unitRemediaton",
              "Unit name '" + unitName + "' was auto-corrected to '" + correctedUnit + "'.");
        }
      }

      // Include the learning report
      result.addProperty("learningReport", diag.getLearningReport());

      return standardResponse(result, "diagnoseAutomation", "automation diagnostic", "Automation diagnostic completed");
    } catch (Exception e) {
      return errorJson("diagnoseAutomation", "ERROR", "Failed to diagnose: " + e.getMessage());
    }
  }

  /**
   * Returns the learning report from operation history, summarizing success rates, error patterns, learned corrections,
   * and recommendations.
   *
   * @param processJson the JSON process definition (used to initialize the automation)
   * @return JSON string with learning statistics and recommendations
   */
  public static String getLearningReport(String processJson) {
    if (processJson == null || processJson.trim().isEmpty()) {
      return errorJson("getAutomationLearningReport", "INPUT_ERROR", "JSON input is null or empty");
    }
    try {
      ProcessSystem process = solvedProcess(processJson);
      ProcessAutomation auto = process.getAutomation();
      return standardResponse(auto.getDiagnostics().getLearningReport(), "getAutomationLearningReport",
          "automation learning report", "Automation learning report generated");
    } catch (Exception e) {
      return errorJson("getAutomationLearningReport", "ERROR", "Failed to get learning report: " + e.getMessage());
    }
  }

  /**
   * Runs a closed-loop parametric / optimization sweep on a process. The flowsheet is built and run exactly once, then
   * each trial batch of setpoints is applied in place and the process is re-converged via
   * {@link ProcessAutomation#evaluate(Map, String, List, String, int, double)}, reusing the converged state from the
   * previous trial. This is far cheaper than issuing one {@code setVariableAndRun} call per trial (which rebuilds and
   * re-runs the whole flowsheet every time).
   *
   * @param processJson the JSON process definition
   * @param trialsJson JSON array of setpoint batches; each batch is a JSON object mapping a dot-notation address to a
   * numeric value, e.g. {@code [{"Comp.outletPressure":150},{"Comp.outletPressure":160}]}
   * @param readbacksJson JSON array of objective / constraint addresses to read after each trial; may be null or empty
   * @param setpointUnit unit applied to every setpoint, or null/empty for per-variable defaults
   * @param readbackUnit unit applied to every read-back, or null/empty for per-variable defaults
   * @return JSON string with one schema-versioned trial result per batch and a feasible-trial count
   */
  public static String runLoop(String processJson, String trialsJson, String readbacksJson, String setpointUnit,
      String readbackUnit) {
    if (processJson == null || processJson.trim().isEmpty()) {
      return errorJson("runProcessLoop", "INPUT_ERROR", "JSON input is null or empty");
    }
    if (trialsJson == null || trialsJson.trim().isEmpty()) {
      return errorJson("runProcessLoop", "INPUT_ERROR", "Trials JSON is null or empty");
    }
    try {
      SimulationResult simResult = ProcessSystem.fromJsonAndRun(processJson);
      if (simResult.isError()) {
        return errorJson("runProcessLoop", "SIMULATION_ERROR",
            "Initial run failed: " + simResult.getErrors().toString());
      }
      ProcessSystem process = simResult.getProcessSystem();
      ProcessAutomation auto = process.getAutomation();

      JsonArray trials = JsonParser.parseString(trialsJson).getAsJsonArray();
      List<String> readbacks = parseStringArray(readbacksJson);
      String spUnit = emptyToNull(setpointUnit);
      String rbUnit = emptyToNull(readbackUnit);

      JsonArray trialResults = new JsonArray();
      int feasibleCount = 0;
      int invalidCount = 0;
      String firstInvalidReason = null;
      int addressErrorCount = 0;
      String firstAddressError = null;
      for (int i = 0; i < trials.size(); i++) {
        JsonObject batch = trials.get(i).getAsJsonObject();
        Map<String, Double> setpoints = new LinkedHashMap<String, Double>();
        for (Map.Entry<String, JsonElement> e : batch.entrySet()) {
          setpoints.put(e.getKey(), e.getValue().getAsDouble());
        }
        // evaluate(...) never throws and returns schema-versioned JSON with a 'feasible' flag.
        String evalJson = auto.evaluate(setpoints, spUnit, readbacks, rbUnit, 30, 5.0e-3);
        JsonObject trialResult = JsonParser.parseString(evalJson).getAsJsonObject();
        trialResult.addProperty("trialIndex", i);
        // A trial that failed or was rejected is already infeasible, and can lack the streams the checks read.
        if (trialResult.get("feasible").getAsBoolean()) {
          SolvedProcessChecks checks = SolvedProcessChecks.of(process);
          checks.applyToTrial(trialResult);
          if (!checks.isValid()) {
            invalidCount++;
            if (firstInvalidReason == null) {
              firstInvalidReason = checks.getSummary();
            }
          }
        }
        if (trialResult.has("feasible") && trialResult.get("feasible").getAsBoolean()) {
          feasibleCount++;
        }
        String addressError = firstAddressError(trialResult);
        if (addressError != null) {
          addressErrorCount++;
          firstAddressError = firstAddressError == null ? addressError : firstAddressError;
        }
        trialResults.add(trialResult);
      }

      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("schemaVersion", ProcessAutomation.SCHEMA_VERSION);
      result.addProperty("trialCount", trials.size());
      result.addProperty("feasibleCount", feasibleCount);
      result.addProperty("invalidCount", invalidCount);
      result.add("trials", trialResults);
      if (invalidCount > 0) {
        String summary = invalidCount + " of " + trials.size()
            + " trials failed the result checks of runProcess and are not feasible. First: " + firstInvalidReason;
        result.add("qualityGate", ApiEnvelope.qualityGate("warning", summary, true));
        addWarning(result, summary);
      }
      if (addressErrorCount > 0) {
        String summary = addressErrorCount + " of " + trials.size()
            + " trials had a value that could not be set or read. First: " + firstAddressError;
        result.add("qualityGate", ApiEnvelope.qualityGate("warning", summary, true));
        addWarning(result, summary);
      }
      return standardResponse(result, "runProcessLoop", "automation optimization loop",
          "Process loop completed with " + feasibleCount + "/" + trials.size() + " feasible trials");
    } catch (Exception e) {
      return errorJson("runProcessLoop", "ERROR", "Process loop failed: " + e.getMessage());
    }
  }

  /**
   * Finds the first value of a trial that was not set or not read.
   *
   * @param trialResult result from {@link ProcessAutomation#evaluate(Map, String, List, String, int, double)}
   * @return address and reason, or null
   */
  private static String firstAddressError(JsonObject trialResult) {
    for (String field : new String[] {"setpointsRejected", "readbackErrors"}) {
      if (trialResult.has(field)) {
        for (Map.Entry<String, JsonElement> entry : trialResult.getAsJsonObject(field).entrySet()) {
          return entry.getKey() + ": " + entry.getValue();
        }
      }
    }
    return null;
  }

  /**
   * Runs a process from JSON and enumerates the bounded decision space (adjustable parameters and adjusters) via
   * {@link ProcessAutomation#getAdjustableParametersJson()}. Agents use this to discover what they may perturb before
   * driving a {@code runProcessLoop} sweep.
   *
   * @param processJson the JSON process definition
   * @return JSON string with the adjustable-parameter registry (address, bounds, unit, source)
   */
  public static String getAdjustableParameters(String processJson) {
    if (processJson == null || processJson.trim().isEmpty()) {
      return errorJson("getAdjustableParameters", "INPUT_ERROR", "JSON input is null or empty");
    }
    try {
      ProcessSystem process = solvedProcess(processJson);
      ProcessAutomation auto = process.getAutomation();
      return standardResponse(auto.getAdjustableParametersJson(), "getAdjustableParameters",
          "automation decision space", "Adjustable parameters enumerated");
    } catch (Exception e) {
      return errorJson("getAdjustableParameters", "ERROR",
          "Failed to enumerate adjustable parameters: " + e.getMessage());
    }
  }

  /**
   * Parses a JSON array string into a list of strings. Null or blank input yields an empty list.
   *
   * @param jsonArray the JSON array string, e.g. {@code ["Comp.power","Sep.pressure"]}
   * @return list of string values (never null)
   */
  private static List<String> parseStringArray(String jsonArray) {
    List<String> out = new ArrayList<String>();
    if (jsonArray == null || jsonArray.trim().isEmpty()) {
      return out;
    }
    JsonArray arr = JsonParser.parseString(jsonArray).getAsJsonArray();
    for (int i = 0; i < arr.size(); i++) {
      out.add(arr.get(i).getAsString());
    }
    return out;
  }

  /**
   * Returns {@code null} for a null or blank string, otherwise the trimmed original.
   *
   * @param s the string to normalize
   * @return {@code null} if blank, otherwise {@code s}
   */
  private static String emptyToNull(String s) {
    return (s == null || s.trim().isEmpty()) ? null : s;
  }

  /**
   * Adds agent-facing metadata from a simulation variable to JSON.
   *
   * @param varObj mutable variable JSON object
   * @param variable simulation variable descriptor
   */
  private static void addVariableMetadata(JsonObject varObj, SimulationVariable variable) {
    varObj.addProperty("category", variable.getCategory());
    varObj.addProperty("source", variable.getSource());
    varObj.addProperty("unitFamily", variable.getUnitFamily());
    if (variable.getMinimumValue() != null) {
      varObj.addProperty("minimumValue", variable.getMinimumValue());
    }
    if (variable.getMaximumValue() != null) {
      varObj.addProperty("maximumValue", variable.getMaximumValue());
    }
    JsonArray allowedValues = new JsonArray();
    for (String allowedValue : variable.getAllowedValues()) {
      allowedValues.add(allowedValue);
    }
    varObj.add("allowedValues", allowedValues);
    varObj.addProperty("writable", variable.isWritable());
    varObj.addProperty("invalidatesProcess", variable.isInvalidatesProcess());
    varObj.addProperty("applicability", variable.getApplicability());
  }

  /**
   * Gives a variable write the same quality gate as {@code runProcess} gives the changed process. The {@code status} is
   * kept, because the write itself was carried out. A corrected address still gives at least a warning.
   *
   * @param result response of the variable write
   * @param checks checks of the process after the rerun
   */
  private static void applyChecksToWrite(JsonObject result, SolvedProcessChecks checks) {
    checks.getUnsolvedUnits().getWarnings().forEach(warning -> addWarning(result, warning));
    checks.addUnsolvedUnits(result);
    if (!"passed".equals(checks.getVerdict())) {
      result.add("qualityGate", ApiEnvelope.qualityGate(checks.getVerdict(), checks.getSummary(), true));
      result.add("validation", checks.toValidation("Variable write completed and process reran"));
      result.add("provenance", GSON.toJsonTree(automationProvenance("setSimulationVariable",
          "automation variable write", checks.getUnsolvedUnits().isEmpty())));
    }
  }

  /**
   * Adds a warning to a response and creates the list when it is missing.
   *
   * @param result response to extend
   * @param warning warning text
   */
  private static void addWarning(JsonObject result, String warning) {
    if (!result.has("warnings")) {
      result.add("warnings", new JsonArray());
    }
    result.getAsJsonArray("warnings").add(warning);
  }

  /**
   * Wraps a raw automation JSON string with the standard MCP response fields.
   *
   * @param rawJson raw JSON response from an automation helper
   * @param toolName MCP tool name that produced the response
   * @param calculationType provenance calculation type
   * @param successMessage validation message for successful responses
   * @return JSON string with standard MCP response fields
   */
  private static String standardResponse(String rawJson, String toolName, String calculationType,
      String successMessage) {
    try {
      JsonElement parsed = JsonParser.parseString(rawJson);
      if (parsed != null && parsed.isJsonObject()) {
        return standardResponse(parsed.getAsJsonObject(), toolName, calculationType, successMessage);
      }
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      if (parsed != null && !parsed.isJsonNull()) {
        result.add("value", parsed);
      }
      return standardResponse(result, toolName, calculationType, successMessage);
    } catch (Exception e) {
      return errorJson(toolName, "RESPONSE_ERROR", "Failed to standardize automation response: " + e.getMessage());
    }
  }

  /**
   * Wraps an automation JSON object with the standard MCP response fields while preserving legacy top-level fields for
   * backwards compatibility.
   *
   * @param result mutable raw response object
   * @param toolName MCP tool name that produced the response
   * @param calculationType provenance calculation type
   * @param successMessage validation message for successful responses
   * @return JSON string with standard MCP response fields
   */
  private static String standardResponse(JsonObject result, String toolName, String calculationType,
      String successMessage) {
    boolean errorResponse = isErrorResponse(result);
    if (!result.has("status")) {
      result.addProperty("status", errorResponse ? "error" : "success");
    }
    if (!result.has("data")) {
      result.add("data", dataCopy(result));
    }

    ResultProvenance provenance = automationProvenance(toolName, calculationType, !errorResponse);
    JsonObject validation = ApiEnvelope.validationStatus(!errorResponse, "automation",
        errorResponse ? responseMessage(result, "Automation operation failed") : successMessage);
    JsonObject qualityGate = ApiEnvelope.qualityGate(qualityGateVerdict(result, errorResponse),
        responseMessage(result, errorResponse ? "Automation operation failed" : successMessage), true);
    ApiEnvelope.applyStandardFields(result, toolName, provenance, validation, qualityGate);
    return GSON.toJson(result);
  }

  /**
   * Builds a provenance block for automation and lifecycle tools.
   *
   * @param toolName MCP tool name
   * @param calculationType calculation type description
   * @param converged true when the operation completed without an error response
   * @return provenance metadata
   */
  private static ResultProvenance automationProvenance(String toolName, String calculationType, boolean converged) {
    ResultProvenance provenance = new ResultProvenance();
    provenance.setCalculationType(calculationType);
    provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel(toolName));
    provenance.setConverged(converged);
    provenance.addAssumption("Process JSON is executed before automation metadata is read");
    provenance.addValidationPassed("Automation response contract applied");
    return provenance;
  }

  /**
   * Copies non-contract payload fields into the canonical {@code data} block.
   *
   * @param result response object to copy from
   * @return copied data payload
   */
  private static JsonObject dataCopy(JsonObject result) {
    JsonObject data = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : result.entrySet()) {
      if (!isStandardField(entry.getKey())) {
        data.add(entry.getKey(), entry.getValue());
      }
    }
    return data;
  }

  /**
   * Checks whether a field is part of the standard MCP envelope.
   *
   * @param fieldName field name to check
   * @return true if the field is a standard envelope field
   */
  private static boolean isStandardField(String fieldName) {
    return "apiVersion".equals(fieldName) || "status".equals(fieldName) || "tool".equals(fieldName)
        || "data".equals(fieldName) || "provenance".equals(fieldName) || "validation".equals(fieldName)
        || "qualityGate".equals(fieldName) || "warnings".equals(fieldName) || "errors".equals(fieldName);
  }

  /**
   * Determines whether a response represents an error.
   *
   * @param result response object to inspect
   * @return true if the response is an error
   */
  private static boolean isErrorResponse(JsonObject result) {
    if (result.has("status")) {
      String status = result.get("status").getAsString();
      return "error".equals(status) || "failed".equals(status);
    }
    return result.has("category") && result.has("errorMessage");
  }

  /**
   * Determines the quality-gate verdict for an automation response.
   *
   * @param result response object to inspect
   * @param errorResponse true if the response is an error
   * @return quality-gate verdict
   */
  private static String qualityGateVerdict(JsonObject result, boolean errorResponse) {
    if (errorResponse) {
      return "failed";
    }
    if (result.has("status")) {
      String status = result.get("status").getAsString();
      if ("auto_corrected".equals(status) || "diagnostic".equals(status)) {
        return "warning";
      }
    }
    return "passed";
  }

  /**
   * Extracts a human-readable response message.
   *
   * @param result response object to inspect
   * @param fallback fallback message
   * @return response message
   */
  private static String responseMessage(JsonObject result, String fallback) {
    if (result.has("message")) {
      return result.get("message").getAsString();
    }
    if (result.has("errorMessage")) {
      return result.get("errorMessage").getAsString();
    }
    if (result.has("remediation")) {
      return result.get("remediation").getAsString();
    }
    return fallback;
  }

  /**
   * Builds a standard error JSON response.
   *
   * @param toolName MCP tool name that produced the response
   * @param code the error code
   * @param message the error message
   * @return JSON error string
   */
  private static String errorJson(String toolName, String code, String message) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    error.addProperty("code", code);
    error.addProperty("message", message);
    return standardResponse(error, toolName, "automation error", message);
  }
}
