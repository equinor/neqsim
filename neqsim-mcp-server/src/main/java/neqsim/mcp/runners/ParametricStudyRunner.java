package neqsim.mcp.runners;

import java.nio.charset.StandardCharsets;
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
import neqsim.process.automation.AutomationDiagnostics;
import neqsim.process.automation.ProcessAutomation;
import neqsim.process.automation.SimulationVariable;
import neqsim.process.automation.UnsupportedUnitException;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;

/**
 * Parametric study runner for sensitivity analysis and optimization sweeps.
 *
 * <p>
 * Enables license-free batch exploration of a process design space. A typical cooperative UniSim–NeqSim workflow:
 * </p>
 * <ol>
 * <li>Engineer builds the base case in UniSim (industry-accepted model)</li>
 * <li>Convert to NeqSim JSON via {@code unisim_reader.py}</li>
 * <li>Run a parametric study with this runner (hundreds of cases, no license)</li>
 * <li>Identify optimal operating point</li>
 * <li>Write the optimal case back to UniSim via {@code unisim_writer.py}</li>
 * </ol>
 *
 * <h2>Input JSON Format:</h2>
 *
 * <pre>{@code { "baseProcess": { ... standard process JSON ... }, "sweeps": [ { "address":
 * "Feed.temperature", "unit": "C", "values": [10.0, 20.0, 30.0, 40.0, 50.0] }, { "address":
 * "Feed.pressure", "unit": "bara", "from": 30.0, "to": 80.0, "steps": 6 } ], "outputs": [
 * {"address": "HP Sep.gasOutStream.flowRate", "unit": "MSm3/day"}, {"address": "Compressor.power",
 * "unit": "kW"} ], "mode": "full_factorial" } }</pre>
 *
 * <p>
 * With {@code "autoSizing": {"enabled": true}} in {@code baseProcess}, equipment is sized at the base case and the
 * sizes are held while the inputs are swept. Each case then reports the utilization of every unit and its bottleneck.
 * Set {@code "includeUtilization": true} to get the same report for equipment with supplied dimensions only.
 * </p>
 *
 * <p>
 * The cases decide the status of a study. An output that cannot be read is left out of {@code outputs}, named in
 * {@code outputErrors} of the case and in {@code unreadOutputs} of the study, and gives a warning. The study fails only
 * when no case converged, no case passed its checks, or none of the requested outputs could be read.
 * </p>
 *
 * <p>
 * A unit that does not belong to its variable, such as a power in bar, is a mistake in the request and not a property
 * of a case. The study then stops at the first case with {@code UNSUPPORTED_UNIT}. {@code outputUnits} names the unit
 * of each output that was read.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class ParametricStudyRunner {

  /** Gson serializer used for parametric-study responses. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /** Maximum total cases to prevent resource exhaustion. */
  private static final int MAX_TOTAL_CASES = 5000;

  /** Cumulative budget for the optional tag reports, measured as individually serialized UTF-8 documents. */
  private static final int MAX_TAG_REPORT_BYTES = 512 * 1024;

  /** Number of similar addresses that are named for an output that cannot be read. */
  private static final int MAX_CLOSEST_ADDRESSES = 5;

  /**
   * Prevents construction of this utility class.
   */
  private ParametricStudyRunner() {
  }

  /**
   * Runs a parametric study by sweeping input variables and recording outputs.
   *
   * <p>
   * Supports two modes:
   * <ul>
   * <li>{@code full_factorial} — all combinations of sweep values (N1 × N2 × ...)</li>
   * <li>{@code one_at_a_time} — vary one parameter while keeping others at base (default)</li>
   * </ul>
   *
   * @param json the parametric study specification
   * @return JSON with all case results and summary statistics
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide JSON with 'baseProcess', 'sweeps', and 'outputs'");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse: " + e.getMessage(), "Ensure well-formed JSON");
    }

    if (!input.has("baseProcess")) {
      return errorJson("MISSING_FIELD", "'baseProcess' is required", "Include full process JSON");
    }
    if (!input.has("sweeps") || !input.get("sweeps").isJsonArray()) {
      return errorJson("MISSING_FIELD", "'sweeps' array is required", "Define at least one sweep variable");
    }

    JsonObject baseProcess = input.getAsJsonObject("baseProcess");
    String mode = input.has("mode") ? input.get("mode").getAsString() : "one_at_a_time";

    // Parse sweep definitions
    List<SweepDef> sweeps = new ArrayList<>();
    for (JsonElement elem : input.getAsJsonArray("sweeps")) {
      JsonObject sw = elem.getAsJsonObject();
      SweepDef def = new SweepDef();
      def.address = sw.get("address").getAsString();
      def.unit = sw.has("unit") ? sw.get("unit").getAsString() : "";

      if (sw.has("values") && sw.get("values").isJsonArray()) {
        for (JsonElement v : sw.getAsJsonArray("values")) {
          def.values.add(v.getAsDouble());
        }
      } else if (sw.has("from") && sw.has("to") && sw.has("steps")) {
        double from = sw.get("from").getAsDouble();
        double to = sw.get("to").getAsDouble();
        int steps = sw.get("steps").getAsInt();
        if (steps < 2) {
          steps = 2;
        }
        for (int i = 0; i < steps; i++) {
          def.values.add(from + (to - from) * i / (steps - 1));
        }
      } else {
        return errorJson("INVALID_SWEEP", "Sweep for '" + def.address + "' needs 'values' array or 'from'/'to'/'steps'",
            "Provide either explicit values or a range specification");
      }
      sweeps.add(def);
    }

    // Parse output definitions
    List<OutputDef> outputs = new ArrayList<>();
    if (input.has("outputs") && input.get("outputs").isJsonArray()) {
      for (JsonElement elem : input.getAsJsonArray("outputs")) {
        JsonObject out = elem.getAsJsonObject();
        outputs
            .add(new OutputDef(out.get("address").getAsString(), out.has("unit") ? out.get("unit").getAsString() : ""));
      }
    }

    boolean includeUtilization = input.has("includeUtilization") ? input.get("includeUtilization").getAsBoolean()
        : ProcessRunner.isAutoSizingEnabled(baseProcess);

    // Generate case list
    List<Map<String, Double>> cases;
    if ("full_factorial".equalsIgnoreCase(mode)) {
      cases = generateFullFactorialCases(sweeps);
    } else {
      cases = generateOneAtATimeCases(sweeps);
    }

    if (cases.size() > MAX_TOTAL_CASES) {
      return errorJson("TOO_MANY_CASES",
          "Parametric study generates " + cases.size() + " cases (max " + MAX_TOTAL_CASES + ")",
          "Reduce sweep resolution or use one_at_a_time mode");
    }

    // Run all cases
    long totalStart = System.currentTimeMillis();
    JsonArray caseResults = new JsonArray();
    int convergedCount = 0;
    int invalidCount = 0;
    int usableCount = 0;
    int remainingTagBytes = MAX_TAG_REPORT_BYTES;

    for (int i = 0; i < cases.size(); i++) {
      Map<String, Double> inputValues = cases.get(i);
      JsonObject caseResult = runCase(baseProcess, sweeps, inputValues, outputs, includeUtilization, i,
          remainingTagBytes > 0);
      remainingTagBytes = limitTagReport(caseResult, remainingTagBytes);
      if (caseResult.has("unknownAddress")) {
        return errorJson("UNKNOWN_ADDRESS", caseResult.get("unknownAddress").getAsString(),
            "No case was run. Use listSimulationUnits and listUnitVariables to find the addresses");
      }
      if (caseResult.has("unsupportedUnit")) {
        return errorJson("UNSUPPORTED_UNIT", caseResult.get("unsupportedUnit").getAsString(),
            "Correct the 'unit', or leave it out to get the value in the unit that 'outputUnits' names");
      }
      caseResults.add(caseResult);
      if (caseResult.has("converged") && caseResult.get("converged").getAsBoolean()) {
        convergedCount++;
      }
      if (isInvalid(caseResult)) {
        invalidCount++;
      }
      if (isUsable(caseResult)) {
        usableCount++;
      }
    }

    // Build response
    JsonObject result = new JsonObject();
    result.addProperty("status", "success");
    result.addProperty("mode", mode);
    result.addProperty("totalCases", cases.size());
    result.addProperty("convergedCases", convergedCount);
    result.addProperty("failedCases", cases.size() - convergedCount);
    result.addProperty("invalidCases", invalidCount);
    result.addProperty("computationTimeMs", System.currentTimeMillis() - totalStart);
    result.add("cases", caseResults);

    // Summary statistics for each output variable
    if (!outputs.isEmpty()) {
      result.add("outputUnits", buildOutputUnits(outputs));
      result.add("outputSummary", buildOutputSummary(outputs, caseResults));
    }

    if (includeUtilization) {
      result.addProperty("capacityBasis",
          "Equipment sizes are fixed at the base case and held in every case. Utilization above 100 % exceeds a limit.");
      if (sweeps.size() == 1) {
        result.add("capacityLimit", buildCapacityLimit(sweeps.get(0), caseResults));
      }
    }

    if (invalidCount > 0) {
      addInvalidCaseGate(result, caseResults, invalidCount, usableCount);
    }
    if (convergedCount == 0) {
      addFailure(result, "NO_CASE_CONVERGED",
          "None of the " + cases.size() + " cases converged. " + firstError(caseResults));
    } else {
      if (convergedCount < cases.size()) {
        addStudyWarning(result, (cases.size() - convergedCount) + " of " + cases.size()
            + " cases failed or did not converge and are left out of outputSummary. " + firstError(caseResults));
      }
      addUnreadableOutputs(result, outputs, caseResults, convergedCount);
    }

    return GSON.toJson(result);
  }

  /**
   * Tells whether a case ran to the end but failed a check, for example a valve that raises the pressure.
   *
   * @param caseResult result of one case
   * @return true when a check of the solved process failed
   */
  private static boolean isInvalid(JsonObject caseResult) {
    return caseResult.has("valid") && !caseResult.get("valid").getAsBoolean();
  }

  /**
   * Tells whether the outputs of a case can be used in statistics and limits.
   *
   * @param caseResult result of one case
   * @return true for a converged and physically possible case
   */
  private static boolean isUsable(JsonObject caseResult) {
    return caseResult.has("converged") && caseResult.get("converged").getAsBoolean() && !isInvalid(caseResult);
  }

  /**
   * Reports cases that failed a check in the quality gate. The study fails only when no case can be used.
   *
   * @param result study response
   * @param caseResults results of all cases
   * @param invalidCount number of cases that failed a check, above zero
   * @param usableCount number of converged and possible cases
   */
  private static void addInvalidCaseGate(JsonObject result, JsonArray caseResults, int invalidCount, int usableCount) {
    String reason = "";
    for (JsonElement element : caseResults) {
      if (isInvalid(element.getAsJsonObject())) {
        reason = element.getAsJsonObject().get("invalidReason").getAsString();
        break;
      }
    }
    String summary = invalidCount + " of " + caseResults.size()
        + " cases failed the result checks of runProcess and are left out of outputSummary. First: " + reason;
    result.add("qualityGate", ApiEnvelope.qualityGate(usableCount > 0 ? "warning" : "failed", summary, true));
    addStudyWarning(result, summary);
  }

  /**
   * Adds a warning to the study. The first warning also sets the quality gate, and a stricter gate is kept.
   *
   * @param result study response
   * @param message what the user must know before using the numbers
   */
  private static void addStudyWarning(JsonObject result, String message) {
    if (!result.has("qualityGate")) {
      result.add("qualityGate", ApiEnvelope.qualityGate("warning", message, true));
    }
    if (!result.has("warnings")) {
      result.add("warnings", new JsonArray());
    }
    result.getAsJsonArray("warnings").add(message);
  }

  /**
   * Marks the study as failed. The case results stay in the response.
   *
   * @param result study response
   * @param code error code
   * @param message what is wrong
   */
  private static void addFailure(JsonObject result, String code, String message) {
    result.addProperty("status", "error");
    result.addProperty("code", code);
    result.addProperty("message", message);
    result.add("qualityGate", ApiEnvelope.qualityGate("failed", message, true));
  }

  /**
   * Finds the reason why the first case failed.
   *
   * @param caseResults results of all cases
   * @return reason, or an empty text when no case has one
   */
  private static String firstError(JsonArray caseResults) {
    for (JsonElement element : caseResults) {
      JsonObject caseResult = element.getAsJsonObject();
      for (String field : new String[] {"error", "invalidReason"}) {
        if (caseResult.has(field) && !caseResult.get(field).isJsonNull()) {
          return "First: " + caseResult.get(field).getAsString();
        }
      }
    }
    return "";
  }

  /**
   * Reports outputs that could not be read, once for the study instead of once for each case.
   *
   * <p>
   * The solved cases and the other outputs are still right, so this is a warning. The study fails only when it has no
   * output value at all, because it then does not answer the request.
   * </p>
   *
   * @param result study response
   * @param outputs requested outputs
   * @param caseResults results of all cases
   * @param convergedCount number of converged cases, above zero
   */
  private static void addUnreadableOutputs(JsonObject result, List<OutputDef> outputs, JsonArray caseResults,
      int convergedCount) {
    JsonArray unread = new JsonArray();
    List<String> messages = new ArrayList<>();
    boolean anyValue = false;
    for (OutputDef output : outputs) {
      int missing = 0;
      String reason = "";
      for (JsonElement element : caseResults) {
        JsonObject caseResult = element.getAsJsonObject();
        if (!caseResult.get("converged").getAsBoolean()) {
          continue;
        }
        if (caseResult.getAsJsonObject("outputs").has(output.address)) {
          anyValue = true;
        } else {
          reason = missing == 0 ? caseResult.getAsJsonObject("outputErrors").get(output.address).getAsString() : reason;
          missing++;
        }
      }
      if (missing == 0) {
        continue;
      }
      JsonObject row = new JsonObject();
      row.addProperty("address", output.address);
      row.addProperty("reason", reason);
      row.addProperty("casesWithoutValue", missing);
      row.add("closestAddresses", output.help.closest);
      row.add("unitAddresses", output.help.ofUnit);
      unread.add(row);
      messages.add("Output '" + output.address + "' could not be read in " + missing + " of " + convergedCount
          + " converged cases: " + reason + "." + output.help.suggestion());
    }
    if (messages.isEmpty()) {
      return;
    }
    result.add("unreadOutputs", unread);
    if (anyValue) {
      messages.forEach(message -> addStudyWarning(result, message));
    } else {
      addFailure(result, "OUTPUT_NOT_READABLE", String.join(" ", messages));
    }
  }

  /**
   * Finds the addresses that can be used instead of one that could not be set or read.
   *
   * <p>
   * Process JSON calls an outlet specification {@code outPressure} or {@code outTemperature}, while an address uses
   * {@code outletPressure} or {@code outletTemperature}. That name is tried first and is the only suggestion when it
   * works. Otherwise the names with the closest spelling are taken from the variable list of the unit.
   * </p>
   *
   * @param auto automation facade for the process
   * @param address address that failed
   * @param forInput true for a swept input, false for an output
   * @return similar addresses and all addresses of the unit, empty when the unit has no variable list
   */
  private static AddressHelp findUsableAddresses(ProcessAutomation auto, String address, boolean forInput) {
    AddressHelp help = new AddressHelp();
    // An area prefix "area::" can hold dots, so the unit name ends at the first dot after it.
    int unitEnd = address.indexOf('.', Math.max(0, address.indexOf("::")));
    int propertyStart = address.lastIndexOf('.') + 1;
    if (unitEnd < 0) {
      return help;
    }
    String unit = address.substring(0, unitEnd);
    String property = address.substring(propertyStart);
    try {
      List<SimulationVariable> variables = forInput ? auto.getInputVariables(unit) : auto.getVariableList(unit);
      variables.forEach(variable -> help.ofUnit.add(variable.getAddress()));
      if (property.matches("out[A-Z].*")) {
        String outletAddress = address.substring(0, propertyStart) + "outlet" + property.substring("out".length());
        if (forInput ? auto.isWritableAddress(outletAddress) : isReadable(auto, outletAddress)) {
          help.closest.add(outletAddress);
          return help;
        }
      }
      List<String> closestNames = auto.getDiagnostics().diagnosePropertyNotFound(address, unit, property, variables)
          .getSuggestions();
      for (SimulationVariable variable : variables) {
        if (closestNames.contains(variable.getName()) && help.closest.size() < MAX_CLOSEST_ADDRESSES) {
          help.closest.add(variable.getAddress());
        }
      }
    } catch (RuntimeException unavailable) {
      // The help is optional. Without it, the message still names the address that failed.
      return new AddressHelp();
    }
    return help;
  }

  /**
   * Tells whether an address has a value.
   *
   * @param auto automation facade for the solved process
   * @param address address to read
   * @return true when it can be read
   */
  private static boolean isReadable(ProcessAutomation auto, String address) {
    try {
      auto.getVariableValue(address, "");
      return true;
    } catch (RuntimeException unreadable) {
      return false;
    }
  }

  /**
   * Checks that the units and ports of all addresses exist in the solved base process.
   *
   * @param auto automation facade for the base process
   * @param sweeps the sweep parameter definitions
   * @param outputs the output definitions
   * @return description of the first unknown address, or null
   */
  private static String findUnknownAddress(ProcessAutomation auto, List<SweepDef> sweeps, List<OutputDef> outputs) {
    List<String> addresses = new ArrayList<>();
    for (SweepDef sweep : sweeps) {
      addresses.add(sweep.address);
    }
    for (OutputDef output : outputs) {
      addresses.add(output.address);
    }
    for (String address : addresses) {
      AutomationDiagnostics.DiagnosticResult diagnosis = auto.validateAddress(address);
      if (diagnosis != null) {
        return "Address '" + address + "': " + diagnosis.getErrorMessage() + ". " + diagnosis.getRemediation();
      }
    }
    return null;
  }

  /**
   * Runs a single parametric case.
   *
   * @param baseProcess the base process JSON definition
   * @param sweeps the sweep parameter definitions
   * @param inputValues the input values for this case
   * @param outputs the output definitions to collect
   * @param includeUtilization true to report the utilization of each unit
   * @param caseIndex the index of this case
   * @param includeTags whether the study still has capacity for a tag report
   * @return a JsonObject containing the case results
   */
  private static JsonObject runCase(JsonObject baseProcess, List<SweepDef> sweeps, Map<String, Double> inputValues,
      List<OutputDef> outputs, boolean includeUtilization, int caseIndex, boolean includeTags) {
    JsonObject caseResult = new JsonObject();
    caseResult.addProperty("caseIndex", caseIndex);
    if (includeUtilization) {
      caseResult.addProperty("tagReportStatus", "not_evaluated");
    }

    // Record input values
    JsonObject inputs = new JsonObject();
    for (SweepDef sweep : sweeps) {
      inputs.addProperty(sweep.address, inputValues.get(sweep.address));
    }
    caseResult.add("inputs", inputs);

    try {
      // Build and run base process
      String jsonStr = ProcessRunner.normalizeProcessJson(GSON.toJson(baseProcess));
      SimulationResult simResult = ProcessSystem.fromJsonAndRun(jsonStr);

      if (simResult.isError()) {
        caseResult.addProperty("converged", false);
        caseResult.addProperty("error", simResult.getErrors().toString());
        return caseResult;
      }

      ProcessSystem process = simResult.getProcessSystem();
      ProcessAutomation auto = process.getAutomation();

      if (caseIndex == 0) {
        String unknown = findUnknownAddress(auto, sweeps, outputs);
        if (unknown != null) {
          caseResult.addProperty("unknownAddress", unknown);
          return caseResult;
        }
      }

      // Size at the base case, before the swept values are applied, so that every case has the same equipment.
      JsonObject autoSizing = ProcessRunner.applyAutoSizing(process, jsonStr);
      if (autoSizing != null && autoSizing.get("failedCount").getAsInt() > 0) {
        caseResult.addProperty("converged", false);
        caseResult.addProperty("error", "Equipment sizing failed: " + autoSizing.get("equipment"));
        return caseResult;
      }
      if (autoSizing != null && autoSizing.get("sizedCount").getAsInt() > 0) {
        process.run();
      }
      if (includeUtilization) {
        process.applyMechanicalDesignCapacityConstraints();
        auto.enableCapacityConstraints(true);
      }

      // Set sweep variables
      for (SweepDef sweep : sweeps) {
        double value = inputValues.get(sweep.address);
        requirePossibleValue(auto, sweep, value);
        try {
          auto.setVariableValue(sweep.address, value, sweep.unit);
        } catch (UnsupportedUnitException wrongUnit) {
          caseResult.addProperty("unsupportedUnit", "Input '" + sweep.address + "': " + wrongUnit.getMessage());
          return caseResult;
        } catch (IllegalArgumentException refused) {
          throw new IllegalArgumentException(
              refused.getMessage() + "." + findUsableAddresses(auto, sweep.address, true).suggestion(), refused);
        }
      }

      // Re-run the process
      process.run();

      // Completing without an exception does not mean solved: a column can return estimated products.
      SolvedProcessChecks checks = SolvedProcessChecks.of(process);
      caseResult.addProperty("converged", checks.getUnsolvedUnits().isEmpty());
      checks.addUnsolvedUnits(caseResult);
      // A converged case can still be impossible, such as a valve that raises the pressure. Keep its values, marked.
      caseResult.addProperty("valid", checks.isValid());
      if (!checks.isValid()) {
        caseResult.addProperty("invalidReason", checks.getSummary());
        caseResult.add("issues", checks.issuesToJson());
      }

      // Extract outputs
      if (!outputs.isEmpty()) {
        // Errors are kept apart, so that every key in "outputs" is an address that was asked for and has a value.
        JsonObject outputVals = new JsonObject();
        JsonObject outputErrors = new JsonObject();
        for (OutputDef out : outputs) {
          try {
            double val = auto.getVariableValue(out.address, out.unit);
            outputVals.addProperty(out.address, val);
            if (out.unitUsed == null) {
              out.unitUsed = out.unit.trim().isEmpty() ? auto.getUnitWhenNoneGiven(out.address) : out.unit;
            }
          } catch (UnsupportedUnitException wrongUnit) {
            caseResult.addProperty("unsupportedUnit", "Output '" + out.address + "': " + wrongUnit.getMessage());
            return caseResult;
          } catch (Exception e) {
            outputErrors.addProperty(out.address, String.valueOf(e.getMessage()));
            if (out.help == null) {
              out.help = findUsableAddresses(auto, out.address, false);
            }
          }
        }
        caseResult.add("outputs", outputVals);
        if (outputErrors.size() > 0) {
          caseResult.add("outputErrors", outputErrors);
        }
      }
      if (includeUtilization) {
        JsonObject snapshot = JsonParser.parseString(auto.getUtilizationSnapshot()).getAsJsonObject();
        caseResult.add("utilization", summarizeUtilization(snapshot));
        if (includeTags) {
          addTagReport(caseResult, snapshot, process);
        } else {
          caseResult.addProperty("tagReportStatus", "omitted_size_limit");
        }
      }
    } catch (Exception e) {
      caseResult.addProperty("converged", false);
      caseResult.addProperty("error", e.getMessage());
    }

    return caseResult;
  }

  /**
   * Refuses a swept value that is physically impossible, such as a negative flow or an efficiency of 1.2. The limits
   * are those of {@link ProcessAutomation#setVariableValueSafe}, which {@code runProcessLoop} uses. An unusual but
   * possible value is accepted.
   *
   * @param auto automation facade with the limits
   * @param sweep swept input
   * @param value value for this case
   * @throws IllegalArgumentException if the value is outside the limits
   */
  private static void requirePossibleValue(ProcessAutomation auto, SweepDef sweep, double value) {
    String property = sweep.address.substring(sweep.address.lastIndexOf('.') + 1);
    AutomationDiagnostics.DiagnosticResult diagnosis = auto.getDiagnostics().validatePhysicalBounds(property, value,
        sweep.unit);
    if (diagnosis != null && !"WARNING".equals(diagnosis.getContext().get("severity"))) {
      throw new IllegalArgumentException(
          "Input '" + sweep.address + "': " + (value + " " + sweep.unit).trim() + " is outside the physical limits "
              + diagnosis.getContext().get("hardMin") + " to " + diagnosis.getContext().get("hardMax") + ".");
    }
  }

  /**
   * Reduces a utilization snapshot to one line per unit and the unit closest to, or furthest above, its limit.
   *
   * @param snapshot snapshot from {@link ProcessAutomation#getUtilizationSnapshot()}
   * @return bottleneck, limiting constraint and utilization in percent per unit
   */
  private static JsonObject summarizeUtilization(JsonObject snapshot) {
    JsonObject summary = new JsonObject();
    JsonObject units = new JsonObject();
    double highest = 0.0;
    for (JsonElement element : snapshot.getAsJsonArray("units")) {
      JsonObject unit = element.getAsJsonObject();
      // Units without a limiting constraint have nothing to be measured against, so 0 % would be misleading.
      if (!unit.has("limitingConstraint") || unit.get("limitingConstraint").isJsonNull()) {
        continue;
      }
      double percent = unit.get("maxUtilizationPercent").getAsDouble();
      JsonObject row = new JsonObject();
      row.addProperty("utilizationPercent", percent);
      row.add("limitingConstraint", unit.get("limitingConstraint"));
      units.add(unit.get("name").getAsString(), row);
      if (percent > highest) {
        highest = percent;
        summary.add("bottleneck", unit.get("name"));
        summary.add("limitingConstraint", unit.get("limitingConstraint"));
      }
    }
    summary.addProperty("bottleneckUtilizationPercent", highest);
    summary.addProperty("withinLimits", highest <= 100.0 && units.size() > 0);
    summary.addProperty("anyHardLimitExceeded", snapshot.get("anyHardLimitExceeded").getAsBoolean());
    summary.add("units", units);
    return summary;
  }

  /**
   * Keeps complete case reports in sweep order, never a partial set of equipment.
   *
   * @param result one case response
   * @param remaining remaining UTF-8 bytes across this study
   * @return remaining budget, zero after the first omission
   */
  static int limitTagReport(JsonObject result, int remaining) {
    if (!result.has("byTag")) {
      return remaining;
    }
    int bytes = GSON.toJson(result.get("byTag")).getBytes(StandardCharsets.UTF_8).length;
    if (bytes > remaining) {
      result.remove("byTag");
      result.remove("massBalanceStatus");
      result.remove("energyBalanceStatus");
      result.addProperty("tagReportStatus", "omitted_size_limit");
      return 0;
    }
    return remaining - bytes;
  }

  /**
   * Joins post-sweep capacity and mass-balance evidence without changing the original capacity ranking. Multiple units
   * can share a tag, including a tag equal to another unit's fallback name.
   *
   * @param result case response
   * @param snapshot capacity snapshot from this solved case
   * @param process process after applying this case's setpoints
   */
  private static void addTagReport(JsonObject result, JsonObject snapshot, ProcessSystem process) {
    try {
      JsonObject evidence = SimulationResult.buildMassBalanceEvidence(process);
      JsonObject balances = evidence.getAsJsonObject("units");
      JsonObject byTag = new JsonObject();
      for (JsonElement entry : snapshot.getAsJsonArray("units")) {
        JsonObject unit = entry.getAsJsonObject();
        String name = unit.get("name").getAsString();
        ProcessEquipmentInterface equipment = process.getUnit(name);
        String tag = equipment == null ? null : equipment.getTagName();
        boolean tagged = tag != null && !tag.isBlank();
        String key = tagged ? tag : name;
        JsonObject row = new JsonObject();
        row.addProperty("name", name);
        row.addProperty("keySource", tagged ? "tagName" : "name");
        row.add("type", unit.get("type"));
        if (finite(unit, "power_kW")) {
          row.add("power_kW", unit.get("power_kW"));
        }
        if (balances.has(name)) {
          row.add("massBalance", balances.get(name));
        } else {
          JsonObject missing = new JsonObject();
          missing.addProperty("evaluated", false);
          row.add("massBalance", missing);
        }
        boolean enabled = unit.get("capacityAnalysisEnabled").getAsBoolean() && equipment != null
            && equipment.isActive() && !equipment.isLockedInactive();
        JsonArray constraints = new JsonArray();
        boolean evaluated = false;
        for (JsonElement item : unit.getAsJsonArray("constraints")) {
          JsonObject constraint = constraintReport(item.getAsJsonObject(), enabled);
          evaluated |= constraint.has("utilizationPercent");
          constraints.add(constraint);
        }
        row.addProperty("capacityStatus", evaluated ? "evaluated" : "not_evaluated");
        row.add("constraints", constraints);
        if (!byTag.has(key)) {
          byTag.add(key, new JsonArray());
        }
        byTag.getAsJsonArray(key).add(row);
      }
      result.add("byTag", byTag);
      result.addProperty("tagReportStatus", "reported");
      result.add("massBalanceStatus", evidence.get("status"));
      result.addProperty("energyBalanceStatus", "not_evaluated");
    } catch (RuntimeException unavailable) {
      // Reporting must not turn a valid calculation into a failed solve.
      result.addProperty("tagReportStatus", "unavailable");
    }
  }

  /**
   * Keeps the native limit provenance even for disabled checks, without presenting an inactive value as a reading.
   *
   * @param constraint snapshot row
   * @param active whether the unit participates in capacity analysis
   * @return compact per-constraint report
   */
  private static JsonObject constraintReport(JsonObject constraint, boolean active) {
    JsonObject row = new JsonObject();
    for (String field : List.of("name", "unit", "enabled", "basis", "applicableLimitRole", "applicableLimitSource")) {
      if (constraint.has(field)) {
        row.add(field, constraint.get(field));
      }
    }
    if (finite(constraint, "applicableLimit")) {
      row.add("applicableLimit", constraint.get("applicableLimit"));
    }
    boolean evaluated = active && constraint.get("enabled").getAsBoolean() && row.has("applicableLimit")
        && finite(constraint, "current") && finite(constraint, "utilizationPercent");
    row.addProperty("status", evaluated ? "evaluated" : "not_evaluated");
    if (evaluated) {
      row.add("current", constraint.get("current"));
      row.add("utilizationPercent", constraint.get("utilizationPercent"));
    }
    return row;
  }

  /**
   * Checks that a numeric snapshot field can be transported as a JSON number.
   *
   * @param row snapshot row
   * @param field field name
   * @return true for a finite number
   */
  private static boolean finite(JsonObject row, String field) {
    JsonElement value = row.get(field);
    return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
        && Double.isFinite(value.getAsDouble());
  }

  /**
   * Finds the highest swept value with all units within their limits, and what stops the next sampled value.
   *
   * @param sweep the only swept input
   * @param caseResults results of all cases
   * @return capacity limit at the resolution of the sweep; values are not interpolated
   */
  private static JsonObject buildCapacityLimit(SweepDef sweep, JsonArray caseResults) {
    java.util.TreeMap<Double, JsonObject> casesByValue = new java.util.TreeMap<>();
    for (JsonElement element : caseResults) {
      JsonObject caseResult = element.getAsJsonObject();
      casesByValue.put(caseResult.getAsJsonObject("inputs").get(sweep.address).getAsDouble(), caseResult);
    }
    Double highestWithin = null;
    for (Map.Entry<Double, JsonObject> entry : casesByValue.entrySet()) {
      JsonObject utilization = entry.getValue().getAsJsonObject("utilization");
      if (utilization != null && !isInvalid(entry.getValue()) && utilization.get("withinLimits").getAsBoolean()) {
        highestWithin = entry.getKey();
      }
    }
    JsonObject limit = new JsonObject();
    limit.addProperty("address", sweep.address);
    limit.addProperty("unit", sweep.unit);
    limit.addProperty("highestValueWithinLimits", highestWithin);
    Map.Entry<Double, JsonObject> next = highestWithin == null ? casesByValue.firstEntry()
        : casesByValue.higherEntry(highestWithin);
    if (next != null) {
      limit.addProperty("nextSampledValue", next.getKey());
      JsonObject utilization = next.getValue().getAsJsonObject("utilization");
      if (utilization == null) {
        limit.addProperty("nextValueStoppedBy", "case did not converge");
      } else if (isInvalid(next.getValue())) {
        limit.add("nextValueStoppedBy", next.getValue().get("invalidReason"));
        limit.add("utilizationPercent", utilization.get("bottleneckUtilizationPercent"));
      } else {
        limit.add("nextValueStoppedBy", utilization.get("bottleneck"));
        limit.add("limitingConstraint", utilization.get("limitingConstraint"));
        limit.add("utilizationPercent", utilization.get("bottleneckUtilizationPercent"));
      }
    }
    return limit;
  }

  /**
   * Generates all combinations for full-factorial design.
   *
   * @param sweeps the sweep parameter definitions
   * @return a list of maps, each representing one factorial case
   */
  private static List<Map<String, Double>> generateFullFactorialCases(List<SweepDef> sweeps) {
    List<Map<String, Double>> cases = new ArrayList<>();
    generateFactorialRecursive(sweeps, 0, new LinkedHashMap<>(), cases);
    return cases;
  }

  /**
   * Recursively builds full-factorial cases from the sweep definitions.
   *
   * @param sweeps sweep definitions
   * @param depth index of the next sweep to expand
   * @param current values selected for the current partial case
   * @param cases output list receiving completed cases
   */
  private static void generateFactorialRecursive(List<SweepDef> sweeps, int depth, Map<String, Double> current,
      List<Map<String, Double>> cases) {
    if (depth == sweeps.size()) {
      cases.add(new LinkedHashMap<>(current));
      return;
    }
    SweepDef sweep = sweeps.get(depth);
    for (double val : sweep.values) {
      current.put(sweep.address, val);
      generateFactorialRecursive(sweeps, depth + 1, current, cases);
    }
  }

  /**
   * Generates one-at-a-time cases: vary one parameter while keeping others at midpoint.
   *
   * @param sweeps the sweep definitions for each parameter
   * @return list of parameter cases, each mapping address to value
   */
  private static List<Map<String, Double>> generateOneAtATimeCases(List<SweepDef> sweeps) {
    List<Map<String, Double>> cases = new ArrayList<>();

    // Compute midpoint for each sweep
    Map<String, Double> midpoints = new LinkedHashMap<>();
    for (SweepDef sweep : sweeps) {
      int midIdx = sweep.values.size() / 2;
      midpoints.put(sweep.address, sweep.values.get(midIdx));
    }

    // For each sweep, vary it while keeping all others at midpoint
    for (SweepDef sweep : sweeps) {
      for (double val : sweep.values) {
        Map<String, Double> caseMap = new LinkedHashMap<>(midpoints);
        caseMap.put(sweep.address, val);
        cases.add(caseMap);
      }
    }

    return cases;
  }

  /**
   * Names the unit of each output that was read in at least one case.
   *
   * @param outputs the output variable definitions
   * @return unit for each address, "-" for a number without unit
   */
  private static JsonObject buildOutputUnits(List<OutputDef> outputs) {
    JsonObject units = new JsonObject();
    for (OutputDef output : outputs) {
      if (output.unitUsed != null) {
        units.addProperty(output.address, output.unitUsed);
      }
    }
    return units;
  }

  /**
   * Builds summary statistics for each output variable across all converged and physically possible cases.
   *
   * @param outputs the output variable definitions
   * @param caseResults the JSON array of individual case results
   * @return JSON object containing min, max, mean, and std for each output
   */
  private static JsonObject buildOutputSummary(List<OutputDef> outputs, JsonArray caseResults) {
    JsonObject summary = new JsonObject();

    for (OutputDef out : outputs) {
      List<Double> values = new ArrayList<>();
      for (JsonElement elem : caseResults) {
        JsonObject c = elem.getAsJsonObject();
        if (isUsable(c) && c.has("outputs") && c.getAsJsonObject("outputs").has(out.address)) {
          values.add(c.getAsJsonObject("outputs").get(out.address).getAsDouble());
        }
      }

      if (!values.isEmpty()) {
        JsonObject stats = new JsonObject();
        double min = values.stream().mapToDouble(Double::doubleValue).min().orElse(0);
        double max = values.stream().mapToDouble(Double::doubleValue).max().orElse(0);
        double mean = values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        stats.addProperty("min", min);
        stats.addProperty("max", max);
        stats.addProperty("mean", mean);
        stats.addProperty("range", max - min);
        stats.addProperty("rangePct", mean != 0 ? Math.round(((max - min) / Math.abs(mean)) * 10000.0) / 100.0 : 0);
        stats.addProperty("sampleCount", values.size());
        stats.addProperty("unit", out.unitUsed);
        summary.add(out.address, stats);
      }
    }

    return summary;
  }

  // --- Helper classes ---

  /**
   * Definition of one input-variable sweep.
   *
   * @author NeqSim Team
   * @version 1.0
   */
  private static class SweepDef {
    /** Automation address of the variable being swept. */
    String address;

    /** Unit used for the sweep values. */
    String unit;

    /** Candidate values for this sweep. */
    List<Double> values = new ArrayList<>();

    /**
     * Creates an empty sweep definition.
     */
    private SweepDef() {
    }
  }

  /**
   * Definition of one requested output variable and its readback state.
   *
   * @author NeqSim Team
   * @version 1.0
   */
  private static class OutputDef {
    /** Automation address of the output variable. */
    final String address;

    /** Requested unit for the output variable. */
    final String unit;
    /** Unit of the recorded values, null until a value has been read. */
    String unitUsed;
    /** Addresses to use instead, null until the output could not be read. */
    AddressHelp help;

    /**
     * Creates an output definition.
     *
     * @param address automation address of the output variable
     * @param unit requested output unit
     */
    OutputDef(String address, String unit) {
      this.address = address;
      this.unit = unit;
    }
  }

  /** Addresses that can be used instead of one that failed. */
  private static class AddressHelp {
    /** Addresses with a similar name. */
    final JsonArray closest = new JsonArray();
    /** All addresses of the unit. */
    final JsonArray ofUnit = new JsonArray();

    /**
     * Creates an empty address-help result.
     */
    private AddressHelp() {
    }

    /**
     * Names the similar addresses.
     *
     * @return sentence that starts with a space, or an empty text when no address is similar
     */
    String suggestion() {
      List<String> names = new ArrayList<>();
      closest.forEach(name -> names.add("'" + name.getAsString() + "'"));
      return names.isEmpty() ? "" : " Did you mean " + String.join(" or ", names) + "?";
    }
  }

  /**
   * Builds a JSON error response for an invalid parametric-study request.
   *
   * @param code error code
   * @param message explanation of the error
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
