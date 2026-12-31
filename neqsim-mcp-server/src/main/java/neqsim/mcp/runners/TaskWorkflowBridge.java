package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.mcp.model.ApiEnvelope;

/**
 * Bridges MCP tool outputs to the task_solve results.json format used by the NeqSim engineering task-solving workflow.
 *
 * <p>
 * The task_solve workflow (docs/development/TASK_SOLVING_GUIDE.md) expects a results.json file with specific keys:
 * key_results, validation, approach, conclusions, figure_captions, figure_discussion, equations, tables, references,
 * uncertainty, risk_evaluation.
 * </p>
 *
 * <p>
 * This class takes raw MCP tool outputs (flash results, process results, PVT data, etc.) and transforms them into the
 * task_solve results.json schema so that the report generator (step3_report/generate_report.py) can produce
 * professional engineering reports.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class TaskWorkflowBridge {

  /** Shared Gson mapper used to convert MCP results to task workflow JSON. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — utility class.
   */
  private TaskWorkflowBridge() {
  }

  /**
   * Converts MCP tool output into task_solve results.json format.
   *
   * <p>
   * Input JSON format:
   * </p>
   *
   * <pre>
   * {
   *   "action": "toResultsJson",
   *   "toolOutput": { ... },        // Raw output from any MCP tool, as an object or as its JSON text
   *   "sourceRunner": "runFlash",    // Which tool produced this
   *   "taskTitle": "Methane density analysis",
   *   "approach": "Used SRK EOS with classic mixing rule",
   *   "conclusions": "Density matches NIST within 2%"
   * }
   * </pre>
   *
   * <p>
   * The quality gate of the reply is never better than the one of {@code toolOutput}. A failed calculation is still
   * converted, so that it can be recorded, but its gate is {@code failed} and the conclusion says that it failed. An
   * output without numerical results gives a {@code warning}. {@link TaskKeyResults} lists the supported tools.
   * </p>
   *
   * @param json the bridge request JSON
   * @return JSON in task_solve results.json format
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("Bridge input JSON is null or empty");
    }

    try {
      JsonObject input = ToolReplyArgument.parseObject(json, "bridgeJson");
      String action = input.has("action") ? input.get("action").getAsString() : "toResultsJson";

      switch (action) {
      case "toResultsJson":
        ToolReplyArgument.parseInPlace(input, "toolOutput");
        return convertToResultsJson(input);
      case "getSchema":
        return getResultsJsonSchema();
      default:
        return errorJson("Unknown action: " + action + ". Use toResultsJson or getSchema.");
      }
    } catch (Exception e) {
      return errorJson("Bridge operation failed: " + ToolReplyArgument.reasonOf(e));
    }
  }

  /**
   * Converts tool output to the task_solve results.json format.
   *
   * @param input the bridge request with toolOutput, sourceRunner, etc.
   * @return complete results.json content
   */
  private static String convertToResultsJson(JsonObject input) {
    JsonObject results = new JsonObject();

    JsonObject toolOutput = input.has("toolOutput") ? input.getAsJsonObject("toolOutput") : null;

    if (toolOutput == null) {
      return errorJson("No toolOutput provided. Pass the raw output from an MCP tool.");
    }
    JsonElement taskTitle = input.get("taskTitle");
    if (taskTitle != null && !taskTitle.isJsonNull()) {
      if (!taskTitle.isJsonPrimitive()) {
        return errorJson("taskTitle must be a text");
      }
      if (!taskTitle.getAsString().isBlank()) {
        results.addProperty("task_title", taskTitle.getAsString().trim());
      }
    }
    String sourceRunner = sourceRunner(input, toolOutput);

    // key_results — extract the most important numerical values
    TaskKeyResults keyResults = TaskKeyResults.read(toolOutput, sourceRunner);
    results.add("key_results", keyResults.getKeyResults());

    // What the source says about itself decides the validation, the conclusion and the quality gate below
    JsonObject sourceGate = judgeSource(toolOutput, sourceRunner);

    String missingResults = findMissingResults(sourceGate, keyResults, sourceRunner);
    boolean onlyResultsMissing = missingResults != null && "passed".equals(verdictOf(sourceGate));
    JsonObject handoffGate = onlyResultsMissing ? ApiEnvelope.qualityGate("warning", missingResults, true) : sourceGate;

    // validation — extract validation status
    JsonObject validation = extractValidation(toolOutput, sourceGate);
    results.add("validation", validation);

    // approach
    String approach = input.has("approach") ? input.get("approach").getAsString()
        : "Calculated using NeqSim MCP server (" + sourceRunner + ")";
    results.addProperty("approach", approach);

    // conclusions
    String outcome = onlyResultsMissing ? missingResults : describeOutcome(toolOutput, sourceRunner, sourceGate);
    results.addProperty("conclusions",
        isText(input.get("conclusions")) ? input.get("conclusions").getAsString() : outcome);

    // Empty placeholders for optional fields
    results.add("figure_captions", new JsonObject());
    results.add("figure_discussion", new JsonArray());
    results.add("equations", new JsonArray());
    results.add("tables", keyResults.getTables());
    results.add("references", new JsonArray());

    // Add source metadata
    JsonObject meta = new JsonObject();
    meta.addProperty("source", "neqsim-mcp-server");
    meta.addProperty("tool", sourceRunner);
    meta.addProperty("generated_by", "TaskWorkflowBridge");
    results.add("_meta", meta);

    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    response.add("resultsJson", results);
    String summary = handoffGate.get("summary").getAsString();
    response.add("validation",
        ApiEnvelope.validationStatus(!"failed".equals(verdictOf(sourceGate)), "source_calculation", summary));
    response.add("qualityGate", handoffGate);
    List<String> warnings = new ArrayList<>(ReportRunner.findWarnings(toolOutput));
    if (missingResults != null) {
      warnings.add(missingResults);
    }
    response.add("warnings", GSON.toJsonTree(warnings));

    return GSON.toJson(response);
  }

  /**
   * Reads the name of the tool that made the output.
   *
   * @param input the bridge request
   * @param toolOutput raw tool output
   * @return the {@code sourceRunner} of the request, else the name that the output states, else {@code unknown}
   */
  private static String sourceRunner(JsonObject input, JsonObject toolOutput) {
    if (input.has("sourceRunner")) {
      return input.get("sourceRunner").getAsString();
    }
    return isText(toolOutput.get("tool")) ? toolOutput.get("tool").getAsString() : "unknown";
  }

  /**
   * Checks that numbers were taken from the output. A report made without them would have no results, although the
   * calculation itself passed.
   *
   * @param sourceGate verdict and reason from {@link #judgeSource(JsonObject, String)}
   * @param keyResults results taken from the output
   * @param runner the source runner name
   * @return what is missing, or null when there are results or when the calculation failed and cannot have any
   */
  private static String findMissingResults(JsonObject sourceGate, TaskKeyResults keyResults, String runner) {
    if (keyResults.hasNumbers() || "failed".equals(verdictOf(sourceGate))) {
      return null;
    }
    return "The bridge found no numerical results in the output of " + runner
        + ". Add them to key_results before a report is made.";
  }

  /**
   * Judges the source calculation from what its reply says.
   *
   * <p>
   * The checks run from the most to the least serious one, and the first that applies decides: a failed status, a
   * failed quality gate, and then the signs that the numbers need a review. A reply without any status, quality gate or
   * validation is not taken as a success.
   * </p>
   *
   * @param output raw tool output
   * @param runner the source runner name
   * @return quality gate with the verdict {@code passed}, {@code warning} or {@code failed}, and the reason
   */
  private static JsonObject judgeSource(JsonObject output, String runner) {
    String failure = ReportRunner.findFailure(output);
    if (failure != null) {
      return ApiEnvelope.qualityGate("failed", "The " + runner + " calculation failed: " + failure, true);
    }

    JsonObject gate = objectOrEmpty(output, "qualityGate");
    String verdict = ReportRunner.verdict(output);
    boolean gatePassed = Arrays.asList("passed", "pass", "approved").contains(verdict);
    String gateReason = isText(gate.get("summary")) ? ": " + gate.get("summary").getAsString() : "";
    if (Arrays.asList("failed", "fail", "blocked", "rejected").contains(verdict)) {
      return ApiEnvelope.qualityGate("failed", "The quality gate of " + runner + " is " + verdict + gateReason, true);
    }
    if (!gatePassed) {
      return ApiEnvelope.qualityGate("warning", "The quality gate of " + runner + " is " + verdict + gateReason, true);
    }

    String doubt = findDoubt(output, runner);
    return doubt != null ? ApiEnvelope.qualityGate("warning", doubt, true)
        : ApiEnvelope.qualityGate("passed",
            runner + " reported no failure. The bridge converted its results and did not check them", true);
  }

  /**
   * Looks for signs that the results need a review although the status and the quality gate report no problem.
   *
   * @param output raw tool output
   * @param runner the source runner name
   * @return reason for the doubt, or null when there is none
   */
  private static String findDoubt(JsonObject output, String runner) {
    JsonObject validation = objectOrEmpty(output, "validation");
    if (isFalse(validation, "valid") || isFalse(validation, "acceptance_criteria_met")) {
      return "The validation of " + runner + " did not pass"
          + (isText(validation.get("message")) ? ": " + validation.get("message").getAsString() : "");
    }
    if (isFalse(objectOrEmpty(output, "provenance"), "converged")) {
      return "The " + runner + " calculation has not converged";
    }
    if (isText(output.get("status"))) {
      String status = output.get("status").getAsString();
      return Arrays.asList("success", "ok").contains(status) ? null : runner + " returned the status " + status;
    }
    boolean stated = isText(objectOrEmpty(output, "qualityGate").get("verdict")) || !validation.isEmpty();
    return stated ? null : "The " + runner + " output does not say whether the calculation succeeded";
  }

  /**
   * Writes the conclusion that is used when the caller gives none.
   *
   * @param output raw tool output
   * @param runner the source runner name
   * @param sourceGate verdict and reason from {@link #judgeSource(JsonObject, String)}
   * @return conclusion that says what happened, not only which tool was used
   */
  private static String describeOutcome(JsonObject output, String runner, JsonObject sourceGate) {
    if ("passed".equals(verdictOf(sourceGate))) {
      return "Results generated via " + runner + " tool.";
    }
    String reason = sourceGate.get("summary").getAsString().trim();
    if (!reason.endsWith(".") && !reason.endsWith("?") && !reason.endsWith("!")) {
      reason += ".";
    }
    return ReportRunner.findFailure(output) != null ? reason + " There are no results to conclude from."
        : "Results generated via " + runner + " tool, but they are not accepted. " + reason;
  }

  /**
   * Extracts validation information from tool output.
   *
   * <p>
   * The fields of the source are kept. {@code acceptance_criteria_met} is always added, because every reply of the MCP
   * server has its own validation block without that key. It is true only when the source has passed.
   * </p>
   *
   * @param output raw tool output
   * @param sourceGate verdict and reason from {@link #judgeSource(JsonObject, String)}
   * @return validation object with {@code acceptance_criteria_met}, and {@code acceptance_note} when it is false
   */
  private static JsonObject extractValidation(JsonObject output, JsonObject sourceGate) {
    JsonObject validation = objectOrEmpty(output, "validation").deepCopy();
    if (output.has("validation") && !output.get("validation").isJsonObject()) {
      validation.add("source_validation", output.get("validation"));
    }
    if (!output.has("validation") && isText(output.get("status"))) {
      validation.addProperty("status", output.get("status").getAsString());
    }
    boolean accepted = "passed".equals(verdictOf(sourceGate));
    validation.addProperty("acceptance_criteria_met", accepted);
    if (!accepted) {
      validation.addProperty("acceptance_note", sourceGate.get("summary").getAsString());
    }
    return validation;
  }

  /**
   * Reads the verdict of a quality gate made by this class.
   *
   * @param gate quality gate
   * @return verdict
   */
  private static String verdictOf(JsonObject gate) {
    return gate.get("verdict").getAsString();
  }

  /**
   * Reads an object field.
   *
   * @param source JSON object
   * @param field field name
   * @return the object, or an empty one when the field is absent or is not an object
   */
  private static JsonObject objectOrEmpty(JsonObject source, String field) {
    return source.has(field) && source.get(field).isJsonObject() ? source.getAsJsonObject(field) : new JsonObject();
  }

  /**
   * Checks for a flag that is present and false.
   *
   * @param source JSON object
   * @param field field name
   * @return true only for the boolean value false
   */
  private static boolean isFalse(JsonObject source, String field) {
    JsonElement value = source.get(field);
    return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && !value.getAsBoolean();
  }

  /**
   * Checks for text that is not blank.
   *
   * @param element JSON element, or null
   * @return true for text
   */
  private static boolean isText(JsonElement element) {
    return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
        && !element.getAsString().trim().isEmpty();
  }

  /**
   * Returns the results.json schema documentation.
   *
   * @return JSON describing the task_solve results.json schema
   */
  private static String getResultsJsonSchema() {
    JsonObject schema = new JsonObject();
    schema.addProperty("status", "success");
    schema.addProperty("description", "Schema for task_solve results.json — the standard output format "
        + "for engineering task deliverables. Feed this to generate_report.py.");

    JsonObject fields = new JsonObject();
    fields.addProperty("key_results",
        "Object with labeled numerical results. Use suffixes like _C, _bar, _kg for auto-unit detection. "
            + "toResultsJson writes the results of a flowsheet as unit.quantity_unit, for example K-101.power_kW.");
    fields.addProperty("task_title",
        "Title given as taskTitle. The report itself takes its title from study.title in study_config.yaml.");
    fields.addProperty("validation", "Object with pass/fail checks. Include 'acceptance_criteria_met': true/false. "
        + "toResultsJson always sets it: true only when the source calculation passed, otherwise with the reason in "
        + "'acceptance_note'.");
    fields.addProperty("approach", "String describing the methodology.");
    fields.addProperty("conclusions",
        "String with key conclusions. When the caller gives none, toResultsJson only states which tool was "
            + "used and whether it failed or needs review.");
    fields.addProperty("figure_captions", "Object mapping filename.png to caption string.");
    fields.addProperty("figure_discussion",
        "Array of discussion objects with observation, mechanism, implication, recommendation.");
    fields.addProperty("equations", "Array of {label, latex} objects.");
    fields.addProperty("tables", "Array of {title, headers, rows} objects.");
    fields.addProperty("references", "Array of {id, text} objects.");
    fields.addProperty("uncertainty", "Object with method, n_simulations, P10/P50/P90, tornado data.");
    fields.addProperty("risk_evaluation",
        "Object with risks array (id, description, category, likelihood, consequence, "
            + "risk_level, mitigation), overall_risk_level, and risk_matrix_used.");
    fields.addProperty("benchmark_validation", "Array of {test, expected, actual, tolerance, pass} objects.");

    schema.add("fields", fields);
    schema.add("schema", fields.deepCopy());
    return GSON.toJson(schema);
  }

  /**
   * Formats an error response. All errors of the bridge are about the request. A failed source calculation is not one
   * of them, because it is converted.
   *
   * @param message the error message
   * @return JSON error string
   */
  private static String errorJson(String message) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    error.addProperty("message", message);
    ToolReplyArgument.addRefusal(error, message);
    return GSON.toJson(error);
  }
}
