package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.InputFieldCheck;
import neqsim.mcp.catalog.ProcessFieldCheck;
import neqsim.mcp.model.ApiEnvelope;

/**
 * Task solver and multi-domain composition runner.
 *
 * <p>
 * Two capabilities in one class:
 * </p>
 * <ul>
 * <li><b>solve_task</b> — Takes a high-level engineering task description and structured parameters, classifies
 * supported keywords into a fixed plan of existing runners, executes each step with shared caller input, optionally
 * validates the collected output, and returns a structured engineering report.</li>
 * <li><b>compose_workflow</b> — Runs several domain runners in sequence. A step starts from a solved stream of an
 * earlier step when it names that stream in {@code inletFrom}; otherwise it uses its own input and the shared
 * fluid.</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class TaskSolverRunner {

  /** Shared Gson mapper used for task and workflow JSON conversion. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private TaskSolverRunner() {
  }

  /**
   * Solves a high-level engineering task by planning and executing a sequence of runner steps.
   *
   * <p>
   * Input JSON format:
   * </p>
   *
   * <pre>
   * {
   *   "task": "Design a 3-stage compression system from 5 to 150 bara",
   *   "fluid": { "components": {...}, "eos": "srk", "temperature": 298.15, "pressure": 5.0 },
   *   "parameters": { "stages": 3, "outletPressure": 150.0, "intercoolerTemp": 40.0 },
   *   "validate": true
   * }
   * </pre>
   *
   * @param json the task description JSON
   * @return JSON with classification, plan, step results, validation, and summary
   */
  public static String solveTask(String json) {
    long startTime = System.currentTimeMillis();

    if (json == null || json.trim().isEmpty()) {
      return errorJson("TASK_ERROR", "Task JSON is null or empty");
    }

    try {
      JsonObject input = JsonParser.parseString(json).getAsJsonObject();
      if (!input.has("task") || input.get("task").isJsonNull() || !input.get("task").isJsonPrimitive()
          || !input.get("task").getAsJsonPrimitive().isString() || input.get("task").getAsString().trim().isEmpty()) {
        return errorJson("MISSING_TASK", "Provide a non-blank string 'task' description");
      }
      String task = input.get("task").getAsString().trim();

      // Step 1: Classify only the keyword families backed by explicit fixed plans.
      String taskType = classifyTask(task);
      if (taskType == null) {
        return errorJson("UNSUPPORTED_TASK", "Task description does not match a supported fixed-plan keyword family");
      }

      // Step 2: Build execution plan
      List<PlanStep> plan = buildPlan(taskType);

      Map<String, String> runnerOfStep = new LinkedHashMap<String, String>();
      plan.forEach(step -> runnerOfStep.put(step.name, step.runner));
      List<String> fieldWarnings = StepFieldCheck.taskWarnings(input, runnerOfStep);

      // Step 3: Execute each step
      List<StepResult> stepResults = new ArrayList<StepResult>();
      JsonObject carryForward = new JsonObject();

      // Pass through the original fluid and parameters as base context
      if (input.has("fluid")) {
        carryForward.add("fluid", input.get("fluid"));
      }
      if (input.has("parameters")) {
        carryForward.add("parameters", input.get("parameters"));
      }

      for (PlanStep step : plan) {
        long stepStart = System.currentTimeMillis();
        String stepInput = buildStepInput(step, input, carryForward);
        String stepOutput = executeStep(step, stepInput);
        long stepTime = System.currentTimeMillis() - stepStart;

        StepResult result = new StepResult(step.name, step.runner, stepOutput, stepTime);

        // Parse output and carry forward key results
        try {
          JsonObject parsed = JsonParser.parseString(stepOutput).getAsJsonObject();
          if (parsed.has("data")) {
            carryForward.add(step.name + "_result", parsed.get("data"));
          } else {
            carryForward.add(step.name + "_result", parsed);
          }
          String verdict = gateVerdict(parsed);
          result.success = isSuccessfulResponse(parsed) && !"failed".equals(verdict);
          if ("warning".equals(verdict) || "failed".equals(verdict)) {
            JsonElement summary = parsed.getAsJsonObject("qualityGate").get("summary");
            result.gateSummary = summary != null && summary.isJsonPrimitive() ? summary.getAsString() : verdict;
          }
          if ("warning".equals(verdict)) {
            result.readWarningDetails(parsed);
          }
        } catch (Exception e) {
          result.success = false;
          result.errorMessage = e.getMessage();
        }

        stepResults.add(result);

        // Stop on error unless the step is optional
        if (!result.success && !step.optional) {
          break;
        }
      }

      // Step 4: Validate combined results
      boolean shouldValidate = !input.has("validate") || input.get("validate").getAsBoolean();
      String validationReport = null;
      if (shouldValidate) {
        validationReport = EngineeringValidator.validate(GSON.toJson(carryForward), taskType);
      }

      // Step 5: Build structured report
      return buildTaskReport(task, taskType, plan, stepResults, fieldWarnings, carryForward, validationReport,
          System.currentTimeMillis() - startTime);

    } catch (Exception e) {
      return errorJson("TASK_ERROR", "Task solving failed: " + e.getMessage());
    }
  }

  /**
   * Composes a multi-domain workflow by running specified runners in sequence.
   *
   * <p>
   * The input of a step always wins over the shared fluid. With {@code inletFrom} the step gets composition,
   * temperature, pressure and flow from a solved stream of an earlier process or pipeline step: the step name, then a
   * dot and the stream, for example {@code plant.cooler} or {@code plant.scrubber.gasOut}. Input JSON format:
   * </p>
   *
   * <pre>
   * {
   *   "workflow": "reservoir-to-economics",
   *   "fluid": { ... },
   *   "steps": [
   *     { "runner": "process", "name": "plant", "input": { "process": [...] } },
   *     { "runner": "pipeline", "name": "export", "inletFrom": "plant.cooler",
   *       "input": { "length_m": 50000, "diameter_m": 0.3 } }
   *   ]
   * }
   * </pre>
   *
   * @param json the workflow JSON
   * @return JSON with all step results and combined output
   */
  public static String composeWorkflow(String json) {
    long startTime = System.currentTimeMillis();

    if (json == null || json.trim().isEmpty()) {
      return errorJson("WORKFLOW_ERROR", "Workflow JSON is null or empty");
    }

    try {
      JsonObject input = JsonParser.parseString(json).getAsJsonObject();
      String workflowName = input.has("workflow") ? input.get("workflow").getAsString() : "custom";

      if (!input.has("steps") || !input.get("steps").isJsonArray()) {
        return errorJson("MISSING_STEPS", "No 'steps' array in workflow. Provide [{runner, input}, ...]");
      }

      JsonArray steps = input.getAsJsonArray("steps");
      List<StepResult> results = new ArrayList<StepResult>();
      JsonObject carryForward = new JsonObject();
      Map<String, WorkflowStepInput.Solved> solved = new LinkedHashMap<String, WorkflowStepInput.Solved>();
      JsonArray warnings = new JsonArray();
      List<String> fieldWarnings = StepFieldCheck.workflowWarnings(input);
      boolean gateWarning = !fieldWarnings.isEmpty();

      if (input.has("fluid")) {
        carryForward.add("fluid", input.get("fluid"));
      }

      for (int i = 0; i < steps.size(); i++) {
        JsonObject stepDef = steps.get(i).getAsJsonObject();
        String runnerName = stepDef.has("runner") ? stepDef.get("runner").getAsString() : "";
        String stepName = stepDef.has("name") ? stepDef.get("name").getAsString() : "step_" + (i + 1);

        long stepStart = System.currentTimeMillis();
        PlanStep ps = new PlanStep(stepName, runnerName, "User-defined step", false);
        WorkflowStepInput stepInput = null;
        String output;
        try {
          stepInput = new WorkflowStepInput(runnerName, stepDef, input.get("fluid"), solved);
          String shared = stepInput.getSharedQuantities();
          if (!solved.isEmpty() && !shared.isEmpty()) {
            warnings.add("Step '" + stepName + "' takes " + shared + " from the shared fluid, not from the results of "
                + "earlier steps " + solved.keySet() + ". Use 'inletFrom' to start from one of their streams.");
            gateWarning = true;
          }
          output = StepFieldCheck.checkWorkflowStep(runnerName, stepDef,
              executeWorkflowStep(ps, stepInput.getInput(), solved));
        } catch (IllegalArgumentException ex) {
          output = errorJson("INLET_FROM_ERROR", ex.getMessage());
        }
        long stepTime = System.currentTimeMillis() - stepStart;

        StepResult sr = new StepResult(stepName, runnerName, output, stepTime);
        sr.input = stepInput;
        try {
          JsonObject parsed = JsonParser.parseString(output).getAsJsonObject();
          carryForward.add(stepName + "_result", parsed);
          String verdict = gateVerdict(parsed);
          sr.success = isSuccessfulResponse(parsed) && !"failed".equals(verdict);
          if ("warning".equals(verdict)) {
            JsonElement summary = parsed.getAsJsonObject("qualityGate").get("summary");
            sr.gateSummary = summary != null && summary.isJsonPrimitive() ? summary.getAsString() : verdict;
            sr.readWarningDetails(parsed);
            sr.appendWarnings(warnings);
            gateWarning = true;
          }
        } catch (Exception e) {
          sr.success = false;
          sr.errorMessage = e.getMessage();
        }
        results.add(sr);

        if (!sr.success) {
          break;
        }
      }

      addUnreported(fieldWarnings, warnings);

      // Build response
      JsonObject response = new JsonObject();
      response.addProperty("workflow", workflowName);
      response.addProperty("totalSteps", steps.size());
      response.addProperty("attemptedSteps", results.size());
      response.addProperty("completedSteps", countSuccessful(results));
      response.addProperty("totalTimeMs", System.currentTimeMillis() - startTime);
      boolean success = !results.isEmpty() && countSuccessful(results) == steps.size();
      response.addProperty("status", success ? "success" : "error");
      response.addProperty("success", success);
      if (!success) {
        response.add("errors", stepErrors("WORKFLOW_STEP_FAILED",
            results.isEmpty() ? "The workflow has no steps" : "A workflow step failed", results));
      }
      response.add("warnings", warnings);
      String summary = !success ? "The workflow stopped before all steps were completed"
          : gateWarning ? "All steps were completed, with warnings" : "All steps were completed";
      response.add("validation", ApiEnvelope.validationStatus(success, "workflow", summary));
      response.add("qualityGate",
          ApiEnvelope.qualityGate(!success ? "failed" : gateWarning ? "warning" : "passed", summary, true));

      JsonArray stepsArray = new JsonArray();
      for (StepResult sr : results) {
        stepsArray.add(sr.toJson());
      }
      response.add("steps", stepsArray);
      response.add("combinedData", carryForward);

      return GSON.toJson(response);

    } catch (Exception e) {
      return errorJson("WORKFLOW_ERROR", "Workflow execution failed: " + e.getMessage());
    }
  }

  /**
   * Adds the warnings about unread fields of the whole request. A field that the runner of a step has already named is
   * left out, since a misspelled field of the shared fluid is also seen by a process step.
   *
   * @param fieldWarnings warnings about unread fields, each with the quoted path of the field
   * @param warnings warnings of the reply
   */
  private static void addUnreported(List<String> fieldWarnings, JsonArray warnings) {
    String reported = warnings.toString();
    for (String warning : fieldWarnings) {
      String path = warning.substring(warning.indexOf('\''), warning.indexOf('\'', warning.indexOf('\'') + 1) + 1);
      if (!reported.contains(path)) {
        warnings.add(warning);
      }
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Task classification
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Classifies a task description into a category.
   *
   * @param task the task description
   * @return the task category, or {@code null} when no fixed plan is supported
   */
  private static String classifyTask(String task) {
    String lower = task.toLowerCase(Locale.ROOT);

    if (lower.contains("compress") || lower.contains("compressor")) {
      return "compression";
    }
    if (lower.contains("separat")) {
      return "separation";
    }
    if (lower.contains("dehydra") || lower.matches("(?s).*\\bteg\\b.*") || lower.contains("glycol")) {
      return "dehydration";
    }
    if (lower.contains("pipeline") || lower.contains("flowline") || lower.contains("pipe")) {
      return "pipeline";
    }
    if (lower.contains("pvt") || lower.contains("phase envelope") || lower.contains("flash")) {
      return "pvt";
    }
    if (lower.contains("hydrate") || lower.contains("wax") || lower.contains("flow assurance")) {
      return "flow_assurance";
    }
    if (lower.contains("reservoir") || lower.contains("depletion")) {
      return "reservoir";
    }
    if (lower.contains("economic") || lower.contains("npv") || lower.contains("cost")) {
      return "economics";
    }
    if (lower.contains("dynamic") || lower.contains("transient") || lower.contains("blowdown")) {
      return "dynamic";
    }
    return null;
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Plan building
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Builds an execution plan based on task type.
   *
   * @param taskType the classified task type
   * @return list of plan steps
   */
  private static List<PlanStep> buildPlan(String taskType) {
    List<PlanStep> plan = new ArrayList<PlanStep>();

    switch (taskType) {
    case "compression":
      plan.add(new PlanStep("flash_feed", "flash", "Flash the feed fluid to establish inlet conditions", false));
      plan.add(
          new PlanStep("process_simulation", "process", "Build and run compression process with intercooling", false));
      plan.add(new PlanStep("validate", "validate", "Validate compressor design parameters", true));
      break;

    case "separation":
      plan.add(new PlanStep("flash_feed", "flash", "Flash the feed to establish phase split", false));
      plan.add(new PlanStep("process_simulation", "process", "Build and run separation train", false));
      plan.add(new PlanStep("validate", "validate", "Validate separator design parameters", true));
      break;

    case "dehydration":
      plan.add(new PlanStep("flash_feed", "flash", "Flash wet gas feed", false));
      plan.add(new PlanStep("water_content", "flow_assurance", "Calculate water content and dew point", false));
      plan.add(new PlanStep("process_simulation", "process", "Build TEG dehydration process", false));
      break;

    case "pipeline":
      plan.add(new PlanStep("flash_feed", "flash", "Flash fluid at pipeline inlet conditions", false));
      plan.add(new PlanStep("pipeline_simulation", "pipeline", "Run pipeline hydraulics", false));
      plan.add(new PlanStep("flow_assurance_check", "flow_assurance", "Check hydrate and wax risk", true));
      break;

    case "pvt":
      plan.add(new PlanStep("pvt_study", "pvt", "Run PVT analysis", false));
      break;

    case "flow_assurance":
      plan.add(new PlanStep("flash_feed", "flash", "Flash fluid at operating conditions", false));
      plan.add(new PlanStep("flow_assurance", "flow_assurance", "Run flow assurance analysis", false));
      break;

    case "economics":
      plan.add(new PlanStep("economics", "economics", "Run field development economics", false));
      break;

    case "reservoir":
      plan.add(new PlanStep("reservoir_sim", "reservoir", "Run reservoir simulation", false));
      break;

    case "dynamic":
      plan.add(new PlanStep("dynamic_sim", "dynamic", "Run dynamic simulation", false));
      break;

    default:
      plan.add(new PlanStep("flash_feed", "flash", "Flash the feed fluid", false));
      plan.add(new PlanStep("process_simulation", "process", "Build and run process", false));
      break;
    }

    return plan;
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Step execution
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Builds input JSON for a specific step.
   *
   * @param step the plan step
   * @param originalInput the original task input
   * @param carryForward data carried from previous steps
   * @return JSON input for the step runner
   */
  private static String buildStepInput(PlanStep step, JsonObject originalInput, JsonObject carryForward) {
    JsonObject stepInput = new JsonObject();

    // Preserve the shared fluid and expose its canonical model/components to
    // runners whose native JSON contract uses top-level fields.
    JsonElement fluid = null;
    if (originalInput.has("fluid")) {
      fluid = originalInput.get("fluid");
    } else if (carryForward.has("fluid")) {
      fluid = carryForward.get("fluid");
    }
    if (fluid != null) {
      stepInput.add("fluid", fluid.deepCopy());
      // The fluid of a dynamic run is in its process definition, so its fields have no place in the request.
      if (fluid.isJsonObject() && !"dynamic".equals(step.runner)) {
        for (Map.Entry<String, JsonElement> entry : fluid.getAsJsonObject().entrySet()) {
          stepInput.add(entry.getKey(), entry.getValue().deepCopy());
        }
      }
    }

    // Include parameters
    if (originalInput.has("parameters")) {
      JsonObject params = originalInput.getAsJsonObject("parameters");
      for (Map.Entry<String, JsonElement> entry : params.entrySet()) {
        stepInput.add(entry.getKey(), entry.getValue());
      }
    }

    // Include step-specific overrides. The switch 'validate' has the same name as the validation step.
    if (originalInput.has(step.name) && !originalInput.get(step.name).isJsonPrimitive()) {
      JsonObject overrides = originalInput.getAsJsonObject(step.name);
      for (Map.Entry<String, JsonElement> entry : overrides.entrySet()) {
        stepInput.add(entry.getKey(), entry.getValue());
      }
    }

    // Include process definition if available
    if (originalInput.has("process")) {
      stepInput.add("process", originalInput.get("process"));
    }
    if ("process".equals(step.runner)) {
      // The fluid and the parameters are for all steps. StepFieldCheck names the fields that no step reads, so the
      // process runner gets only its own fields and does not warn about those of another step.
      for (InputFieldCheck.UnusedField field : ProcessFieldCheck.findAtTop(stepInput)) {
        stepInput.remove(field.name());
      }
    }

    // Include previous results for context
    if (step.name.contains("validate")) {
      stepInput = carryForward.deepCopy();
    }

    return GSON.toJson(stepInput);
  }

  /**
   * Executes a single step by routing to the appropriate runner.
   *
   * @param step the plan step
   * @param inputJson the step input JSON
   * @return the runner output JSON
   */
  private static String executeStep(PlanStep step, String inputJson) {
    try {
      switch (step.runner) {
      case "flash":
        return FlashRunner.run(inputJson);
      case "process":
        return ProcessRunner.run(inputJson);
      case "pvt":
        return PVTRunner.run(inputJson);
      case "flow_assurance":
        return FlowAssuranceRunner.run(inputJson);
      case "pipeline":
        return PipelineRunner.run(inputJson);
      case "reservoir":
        return ReservoirRunner.run(inputJson);
      case "economics":
        return FieldDevelopmentRunner.run(inputJson);
      case "dynamic":
        return DynamicRunner.run(inputJson);
      case "standards":
        return StandardsRunner.run(inputJson);
      case "bioprocess":
        return BioprocessRunner.run(inputJson);
      case "validate":
        return EngineeringValidator.validate(inputJson, "task");
      default:
        return errorJson("UNKNOWN_RUNNER", "Unknown runner: " + step.runner);
      }
    } catch (Exception e) {
      return errorJson("STEP_ERROR", "Step '" + step.name + "' failed: " + e.getMessage());
    }
  }

  /**
   * Runs a workflow step, and keeps the solved streams that later steps can start from.
   *
   * @param step step to run
   * @param input complete runner input
   * @param solved solved streams by step name
   * @return the runner output JSON
   */
  private static String executeWorkflowStep(PlanStep step, JsonObject input,
      Map<String, WorkflowStepInput.Solved> solved) {
    String json = GSON.toJson(input);
    solved.remove(step.name);
    try {
      if ("process".equals(step.runner)) {
        return ProcessRunner.validateAndRun(json,
            process -> solved.put(step.name, new WorkflowStepInput.Solved(process::resolveStreamReference, input)),
            model -> solved.put(step.name, new WorkflowStepInput.Solved(model::resolveStreamReference, input)));
      }
      if ("pipeline".equals(step.runner)) {
        return PipelineRunner.run(json, outlet -> solved.put(step.name, new WorkflowStepInput.Solved(
            name -> name.isEmpty() || "outlet".equalsIgnoreCase(name) || "out".equalsIgnoreCase(name) ? outlet : null,
            input)));
      }
    } catch (Exception e) {
      return errorJson("STEP_ERROR", "Step '" + step.name + "' failed: " + e.getMessage());
    }
    return executeStep(step, json);
  }

  /**
   * Reads the verdict of the quality gate.
   *
   * @param response parsed runner response
   * @return verdict, or an empty string when the runner gives none
   */
  private static String gateVerdict(JsonObject response) {
    if (response.has("qualityGate") && response.get("qualityGate").isJsonObject()
        && response.getAsJsonObject("qualityGate").has("verdict")) {
      return response.getAsJsonObject("qualityGate").get("verdict").getAsString();
    }
    return "";
  }

  /**
   * Counts the steps that succeeded.
   *
   * @param results results of all steps that were started
   * @return number of successful steps
   */
  private static int countSuccessful(List<StepResult> results) {
    int count = 0;
    for (StepResult result : results) {
      count += result.success ? 1 : 0;
    }
    return count;
  }

  /**
   * Determines whether a runner response represents a successful step.
   *
   * @param response parsed runner response
   * @return true only when no explicit error, blocked status, or false success is present
   */
  private static boolean isSuccessfulResponse(JsonObject response) {
    if (response.has("errors") && response.get("errors").isJsonArray()
        && response.getAsJsonArray("errors").size() > 0) {
      return false;
    }
    if (response.has("status") && response.get("status").isJsonPrimitive()) {
      String status = response.get("status").getAsString();
      if ("error".equalsIgnoreCase(status) || "blocked".equalsIgnoreCase(status)) {
        return false;
      }
    }
    return !response.has("success") || !response.get("success").isJsonPrimitive()
        || response.get("success").getAsBoolean();
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Report building
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Builds the final task report.
   *
   * @param task the original task description
   * @param taskType the classified type
   * @param plan the execution plan
   * @param results the step results
   * @param fieldWarnings warnings about fields that no step reads
   * @param carryForward the combined data
   * @param validationReport the validation report JSON, or null
   * @param totalTimeMs total execution time
   * @return the complete report JSON
   */
  private static String buildTaskReport(String task, String taskType, List<PlanStep> plan, List<StepResult> results,
      List<String> fieldWarnings, JsonObject carryForward, String validationReport, long totalTimeMs) {

    JsonObject report = new JsonObject();
    report.addProperty("task", task);
    report.addProperty("taskType", taskType);
    report.addProperty("totalTimeMs", totalTimeMs);
    report.addProperty("totalSteps", plan.size());
    report.addProperty("attemptedSteps", results.size());
    report.addProperty("completedSteps", countSuccessful(results));

    JsonArray warnings = new JsonArray();
    StepResult failure = null;
    for (int i = 0; i < results.size(); i++) {
      StepResult result = results.get(i);
      if (!result.success && !plan.get(i).optional) {
        failure = result;
        break;
      }
      if (!result.success || result.gateSummary != null) {
        result.appendWarnings(warnings);
      }
    }
    addUnreported(fieldWarnings, warnings);
    report.addProperty("status", failure == null ? "success" : "error");
    report.addProperty("success", failure == null);
    report.add("warnings", warnings);
    if (failure != null) {
      String reason = failure.gateSummary == null ? "A required task step failed" : failure.gateSummary;
      report.add("errors", stepErrors("TASK_STEP_FAILED", reason, List.of(failure)));
      report.add("qualityGate", ApiEnvelope.qualityGate("failed", reason, true));
    } else if (warnings.size() > 0) {
      report.add("qualityGate", ApiEnvelope.qualityGate("warning", warnings.get(0).getAsString(), true));
    } else {
      report.add("qualityGate", ApiEnvelope.qualityGate("passed", "All task steps completed", true));
    }

    // Plan
    JsonArray planArray = new JsonArray();
    for (PlanStep ps : plan) {
      JsonObject p = new JsonObject();
      p.addProperty("step", ps.name);
      p.addProperty("runner", ps.runner);
      p.addProperty("description", ps.description);
      p.addProperty("optional", ps.optional);
      planArray.add(p);
    }
    report.add("plan", planArray);

    // Step results
    JsonArray stepsArray = new JsonArray();
    for (StepResult sr : results) {
      stepsArray.add(sr.toJson());
    }
    report.add("stepResults", stepsArray);

    // Validation
    if (validationReport != null) {
      try {
        report.add("validation", JsonParser.parseString(validationReport));
      } catch (Exception e) {
        report.addProperty("validationError", e.getMessage());
      }
    }

    // Combined data summary
    report.add("combinedData", carryForward);

    return GSON.toJson(report);
  }

  /**
   * Describes the first failed step, with the cause that its runner gives.
   *
   * @param code error code
   * @param message error message
   * @param results results of all steps that were started
   * @return array with one error
   */
  private static JsonArray stepErrors(String code, String message, List<StepResult> results) {
    JsonObject error = new JsonObject();
    error.addProperty("code", code);
    error.addProperty("message", message);
    for (StepResult result : results) {
      if (!result.success) {
        error.addProperty("step", result.stepName);
        try {
          JsonObject output = JsonParser.parseString(result.output).getAsJsonObject();
          if (output.has("errors") && output.get("errors").isJsonArray()
              && output.getAsJsonArray("errors").size() > 0) {
            JsonObject nested = output.getAsJsonArray("errors").get(0).getAsJsonObject();
            if (nested.has("code")) {
              error.addProperty("causeCode", nested.get("code").getAsString());
            }
            if (nested.has("message")) {
              error.addProperty("causeMessage", nested.get("message").getAsString());
            }
          } else if (!gateVerdict(output).isEmpty()) {
            error.addProperty("causeMessage", output.getAsJsonObject("qualityGate").get("summary").getAsString());
          }
        } catch (Exception ignored) {
          // Keep the stable step-level diagnostic when a runner returned non-JSON.
        }
        break;
      }
    }
    JsonArray errors = new JsonArray();
    errors.add(error);
    return errors;
  }

  /**
   * Creates a standard error JSON.
   *
   * @param code the error code
   * @param message the error message
   * @return error JSON string
   */
  private static String errorJson(String code, String message) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    errors.add(err);
    error.add("errors", errors);
    return GSON.toJson(error);
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Inner types
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * A step in an execution plan.
   */
  static class PlanStep {
    /** Step name/identifier. */
    final String name;
    /** Runner to execute. */
    final String runner;
    /** Description of what this step does. */
    final String description;
    /** Whether the step is optional (failure doesn't stop the plan). */
    final boolean optional;

    /**
     * Creates a plan step.
     *
     * @param name the step name
     * @param runner the runner name
     * @param description the description
     * @param optional whether optional
     */
    PlanStep(String name, String runner, String description, boolean optional) {
      this.name = name;
      this.runner = runner;
      this.description = description;
      this.optional = optional;
    }
  }

  /**
   * Result of executing a step.
   */
  static class StepResult {
    /** Step name. */
    final String stepName;
    /** Runner used. */
    final String runner;
    /** Raw output JSON. */
    final String output;
    /** Execution time in milliseconds. */
    final long timeMs;
    /** Whether the step succeeded. */
    boolean success = true;
    /** Summary of a warning or failed gate on the task step. */
    String gateSummary;
    /** Actionable warning messages supplied by the calculation. */
    final List<String> warningDetails = new ArrayList<>();
    /** Error message if failed. */
    String errorMessage;
    /** Workflow input with the origin of its values, or {@code null}. */
    WorkflowStepInput input;

    /**
     * Creates a step result.
     *
     * @param stepName the step name
     * @param runner the runner name
     * @param output the raw output
     * @param timeMs the time in ms
     */
    StepResult(String stepName, String runner, String output, long timeMs) {
      this.stepName = stepName;
      this.runner = runner;
      this.output = output;
      this.timeMs = timeMs;
    }

    /**
     * Reads warning text from either the plain or structured warning format.
     *
     * @param response parsed runner response
     */
    void readWarningDetails(JsonObject response) {
      JsonElement warnings = response.get("warnings");
      if (warnings == null || !warnings.isJsonArray()) {
        return;
      }
      for (JsonElement warning : warnings.getAsJsonArray()) {
        JsonElement message = warning.isJsonObject() ? warning.getAsJsonObject().get("message") : warning;
        if (message != null && message.isJsonPrimitive() && message.getAsJsonPrimitive().isString()) {
          String text = message.getAsString();
          if (!text.isBlank() && !text.equals(gateSummary) && !warningDetails.contains(text)) {
            warningDetails.add(text);
          }
        }
      }
    }

    /**
     * Adds the existing step summary and its actionable details to the workflow warnings.
     *
     * @param warnings warnings in the enclosing response
     */
    void appendWarnings(JsonArray warnings) {
      String prefix = "Step '" + stepName + "': ";
      warnings.add(prefix + (gateSummary == null ? "optional step failed" : gateSummary));
      for (String detail : warningDetails) {
        warnings.add(prefix + detail);
      }
    }

    /**
     * Converts to JSON representation.
     *
     * @return JsonObject
     */
    JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("step", stepName);
      obj.addProperty("runner", runner);
      obj.addProperty("success", success);
      obj.addProperty("timeMs", timeMs);
      if (errorMessage != null) {
        obj.addProperty("error", errorMessage);
      }
      if (input != null) {
        input.addTo(obj);
      }
      try {
        obj.add("output", JsonParser.parseString(output));
      } catch (Exception e) {
        obj.addProperty("rawOutput", output);
      }
      return obj;
    }
  }
}
