package neqsim.mcp.runners;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;

/**
 * Runs bounded process cases through the canonical {@link ProcessRunner} and compares their reports.
 *
 * @author Even Solbraa
 * @version 1.1
 */
public final class ProcessComparisonRunner {
  /** Maximum serialized comparison request size in bytes. */
  static final int MAX_REQUEST_BYTES = 1024 * 1024;
  /** Maximum number of process cases accepted in one request. */
  static final int MAX_CASES = 32;
  /** Maximum trimmed case-name length. */
  static final int MAX_NAME_LENGTH = 256;
  /** JSON serializer configured for readable output and special floating-point values. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /** Private constructor for utility class. */
  private ProcessComparisonRunner() {
  }

  /**
   * Executes admitted cases sequentially in request order.
   *
   * @param json object containing two to 32 process cases
   * @return comparison with canonical per-case results and completion accounting
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("JSON input is null or empty");
    }
    if (json.getBytes(StandardCharsets.UTF_8).length > MAX_REQUEST_BYTES) {
      return errorJson("Process comparison request exceeds " + MAX_REQUEST_BYTES + " UTF-8 bytes");
    }
    try {
      JsonElement parsed = JsonParser.parseString(json);
      if (!parsed.isJsonObject()) {
        return errorJson("Process comparison input must be a JSON object");
      }
      JsonObject input = parsed.getAsJsonObject();
      if (!input.has("cases") || !input.get("cases").isJsonArray()) {
        return errorJson("Missing 'cases' array. Provide at least 2 process cases to compare.");
      }
      JsonArray cases = input.getAsJsonArray("cases");
      if (cases.size() < 2) {
        return errorJson("Need at least 2 cases to compare. Got " + cases.size());
      }
      if (cases.size() > MAX_CASES) {
        return errorJson("Process comparison supports at most " + MAX_CASES + " cases");
      }

      List<JsonObject> admittedCases = new ArrayList<JsonObject>();
      List<String> caseNames = new ArrayList<String>();
      Set<String> uniqueNames = new LinkedHashSet<String>();
      for (int index = 0; index < cases.size(); index++) {
        JsonElement caseElement = cases.get(index);
        if (!caseElement.isJsonObject()) {
          return errorJson("Case " + (index + 1) + " must be a JSON object");
        }
        JsonObject caseObject = caseElement.getAsJsonObject();
        if (!caseObject.has("fluid") || !caseObject.get("fluid").isJsonObject()) {
          return errorJson("Case " + (index + 1) + " must contain a 'fluid' object");
        }
        if (!caseObject.has("process") || !caseObject.get("process").isJsonArray()) {
          return errorJson("Case " + (index + 1) + " must contain a 'process' array");
        }
        String caseName = caseName(caseObject, index);
        if (caseName == null) {
          return errorJson(
              "Case " + (index + 1) + " name must be a non-blank string of at most " + MAX_NAME_LENGTH + " characters");
        }
        if (!uniqueNames.add(caseName)) {
          return errorJson("Case names must be unique. Duplicate: " + caseName);
        }
        admittedCases.add(caseObject);
        caseNames.add(caseName);
      }

      List<JsonObject> caseResults = new ArrayList<JsonObject>();
      List<String> errors = new ArrayList<String>();
      int successfulCaseCount = 0;
      for (int index = 0; index < admittedCases.size(); index++) {
        JsonObject caseObject = admittedCases.get(index);
        JsonObject processJson = new JsonObject();
        processJson.add("fluid", caseObject.get("fluid"));
        processJson.add("process", caseObject.get("process"));
        JsonObject caseResult;
        try {
          caseResult = JsonParser.parseString(ProcessRunner.run(GSON.toJson(processJson))).getAsJsonObject();
        } catch (Exception exception) {
          caseResult = new JsonObject();
          caseResult.addProperty("status", "error");
          caseResult.addProperty("message", "Canonical process execution failed");
        }
        if (hasError(caseResult)) {
          errors.add(caseNames.get(index) + ": " + errorMessage(caseResult));
        } else {
          successfulCaseCount++;
        }
        caseResults.add(caseResult);
      }

      int failedCaseCount = cases.size() - successfulCaseCount;
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("caseCount", cases.size());
      result.addProperty("successfulCaseCount", successfulCaseCount);
      result.addProperty("failedCaseCount", failedCaseCount);
      result.addProperty("complete", failedCaseCount == 0);

      JsonArray names = new JsonArray();
      for (String name : caseNames) {
        names.add(name);
      }
      result.add("caseNames", names);

      JsonArray individualResults = new JsonArray();
      for (int index = 0; index < caseResults.size(); index++) {
        JsonObject entry = new JsonObject();
        JsonObject caseResult = caseResults.get(index);
        boolean failed = hasError(caseResult);
        entry.addProperty("name", caseNames.get(index));
        entry.addProperty("converged", !failed && isConverged(caseResult));
        entry.add("result", caseResult);
        if (failed) {
          entry.addProperty("error", errorMessage(caseResult));
        }
        individualResults.add(entry);
      }
      result.add("cases", individualResults);
      result.add("comparison", comparison(caseNames, caseResults));

      if (!errors.isEmpty()) {
        JsonArray errorArray = new JsonArray();
        for (String error : errors) {
          errorArray.add(error);
        }
        result.add("errors", errorArray);
      }
      addGate(result, caseNames, caseResults);
      result.addProperty("executionBoundary",
          "Each case uses canonical ProcessRunner; completeness does not establish case comparability or engineering validity");
      return GSON.toJson(result);
    } catch (Exception exception) {
      return errorJson("Process comparison input is invalid");
    }
  }

  /**
   * Gives the comparison the worst quality gate of its cases, and repeats the warnings with the name of the case. A
   * comparison is not better than the case with the most doubtful numbers.
   *
   * @param result reply to extend
   * @param names case names
   * @param caseResults process replies in the same order
   */
  private static void addGate(JsonObject result, List<String> names, List<JsonObject> caseResults) {
    JsonArray warnings = new JsonArray();
    List<String> warned = new ArrayList<String>();
    List<String> failed = new ArrayList<String>();
    for (int index = 0; index < caseResults.size(); index++) {
      JsonObject caseResult = caseResults.get(index);
      String verdict = hasError(caseResult) ? "failed" : verdict(caseResult);
      if ("failed".equals(verdict)) {
        failed.add(names.get(index));
      } else if (!"passed".equals(verdict)) {
        warned.add(names.get(index));
      }
      if (caseResult.has("warnings") && caseResult.get("warnings").isJsonArray()) {
        for (JsonElement warning : caseResult.getAsJsonArray("warnings")) {
          warnings.add(names.get(index) + ": " + (warning.isJsonPrimitive() ? warning.getAsString() : warning));
        }
      }
    }
    result.add("warnings", warnings);
    if (!failed.isEmpty()) {
      result.add("qualityGate",
          ApiEnvelope.qualityGate("failed", "Cases that failed: " + String.join(", ", failed), true));
    } else if (!warned.isEmpty()) {
      result.add("qualityGate",
          ApiEnvelope.qualityGate("warning", "Cases with warnings: " + String.join(", ", warned), true));
    }
  }

  /**
   * Reads the quality gate of one case.
   *
   * @param caseResult process reply
   * @return verdict, or {@code passed} when the reply has no gate
   */
  private static String verdict(JsonObject caseResult) {
    if (!caseResult.has("qualityGate") || !caseResult.get("qualityGate").isJsonObject()) {
      return "passed";
    }
    JsonElement verdict = caseResult.getAsJsonObject("qualityGate").get("verdict");
    return verdict == null || !verdict.isJsonPrimitive() ? "passed" : verdict.getAsString();
  }

  /**
   * Reads and validates a case name, or generates a default name when it is absent.
   *
   * @param caseObject JSON object for the case
   * @param index zero-based case index
   * @return valid case name, or null when the supplied name is invalid
   */
  private static String caseName(JsonObject caseObject, int index) {
    if (!caseObject.has("name")) {
      return "Case " + (index + 1);
    }
    JsonElement element = caseObject.get("name");
    if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
      return null;
    }
    String name = element.getAsString().trim();
    return name.isEmpty() || name.length() > MAX_NAME_LENGTH ? null : name;
  }

  /**
   * Builds the bounded comparison summary for completed case results.
   *
   * @param names case names in request order
   * @param results canonical process results in request order
   * @return JSON object containing per-case metrics and comparison guidance
   */
  private static JsonObject comparison(List<String> names, List<JsonObject> results) {
    JsonObject comparison = new JsonObject();
    JsonArray metrics = new JsonArray();
    for (int index = 0; index < results.size(); index++) {
      JsonObject metric = new JsonObject();
      metric.addProperty("case", names.get(index));
      JsonObject caseResult = results.get(index);
      if (!hasError(caseResult) && caseResult.has("report") && caseResult.get("report").isJsonObject()) {
        JsonObject report = caseResult.getAsJsonObject("report");
        if (report.has("equipment") && report.get("equipment").isJsonArray()) {
          JsonArray equipment = report.getAsJsonArray("equipment");
          metric.addProperty("equipmentCount", equipment.size());
          JsonArray equipmentSummary = new JsonArray();
          for (JsonElement element : equipment) {
            if (!element.isJsonObject()) {
              continue;
            }
            JsonObject equipmentObject = element.getAsJsonObject();
            JsonObject summary = new JsonObject();
            if (equipmentObject.has("name")) {
              summary.add("name", equipmentObject.get("name"));
            }
            if (equipmentObject.has("type")) {
              summary.add("type", equipmentObject.get("type"));
            }
            equipmentSummary.add(summary);
          }
          metric.add("equipment", equipmentSummary);
        }
        if (report.has("streams")) {
          metric.add("streams", report.get("streams"));
        }
      } else {
        metric.addProperty("equipmentCount", 0);
        metric.addProperty("note",
            hasError(caseResult) ? "Canonical process execution failed" : "Simulation did not produce a report");
      }
      metrics.add(metric);
    }
    comparison.add("caseMetrics", metrics);
    comparison.addProperty("comparisonNote",
        "Compare cases[i].result.report only after confirming complete=true and compatible case bases");
    return comparison;
  }

  /**
   * Reads whether every unit of a completed case is solved.
   *
   * @param result process response
   * @return the convergence flag of the process run, or true when the response has none
   */
  private static boolean isConverged(JsonObject result) {
    if (!result.has("provenance") || !result.get("provenance").isJsonObject()) {
      return true;
    }
    JsonObject provenance = result.getAsJsonObject("provenance");
    return !provenance.has("converged") || provenance.get("converged").getAsBoolean();
  }

  /**
   * Checks whether a canonical process response reports an execution error.
   *
   * @param result canonical process response
   * @return true when the response is null or reports an error
   */
  private static boolean hasError(JsonObject result) {
    if (result == null) {
      return true;
    }
    if (result.has("status") && result.get("status").isJsonPrimitive()) {
      return "error".equals(result.get("status").getAsString());
    }
    return result.has("errors");
  }

  /**
   * Extracts a message from an error response, with a stable fallback.
   *
   * @param result canonical process response
   * @return error message
   */
  private static String errorMessage(JsonObject result) {
    if (result != null && result.has("message") && result.get("message").isJsonPrimitive()) {
      return result.get("message").getAsString();
    }
    return "Canonical process execution returned an error";
  }

  /**
   * Creates a compact JSON error response.
   *
   * @param message error message
   * @return JSON error response
   */
  private static String errorJson(String message) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    error.addProperty("message", message);
    return error.toString();
  }
}
