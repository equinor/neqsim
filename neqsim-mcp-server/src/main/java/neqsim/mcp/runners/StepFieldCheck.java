package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import neqsim.mcp.catalog.InputFieldCheck;
import neqsim.mcp.catalog.InputFieldCheck.UnusedField;

/**
 * Finds fields in a workflow or a task that no step reads, such as a misspelled name.
 *
 * <p>
 * A step gets its own input together with values that other steps need: the shared fluid, a solved stream or the
 * parameters of a task. A field that one runner does not know can therefore be right. Only the fields that the caller
 * wrote for one step are compared with the tool of that step. A field that is shared gives a warning only when no step
 * reads it.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class StepFieldCheck {
  /** Tool of each runner. The process and dynamic runners are not here, because they name unread fields themselves. */
  private static final Map<String, String> TOOL_OF_RUNNER = Map.of("flash", "run_flash", "pipeline", "run_pipeline",
      "pvt", "run_pvt", "flow_assurance", "run_flow_assurance", "reservoir", "run_reservoir", "economics",
      "run_field_economics", "standards", "calculate_standard", "bioprocess", "run_bioprocess");

  /** Fields of a process definition that are read, but that are not in the schema of the process tool. */
  private static final Set<String> MORE_PROCESS_FIELDS = Set.of("antiSurgeSystems", "autoSizing", "designCapacities",
      "equipment", "equipmentDesign", "runStep", "nodes", "elements");

  /** Fields at the top of a workflow. */
  private static final Set<String> WORKFLOW_FIELDS = new LinkedHashSet<>(List.of("workflow", "fluid", "steps"));

  /** Fields of a workflow step. */
  private static final Set<String> STEP_FIELDS = new LinkedHashSet<>(
      List.of("runner", "name", WorkflowStepInput.INLET_FROM, "input"));

  /** Fields at the top of a task, besides the names of its steps. */
  private static final List<String> TASK_FIELDS = List.of("task", "fluid", "parameters", "process", "validate");

  /** Name of the workflow tool in a message. */
  private static final String WORKFLOW = "compose_workflow";

  /** Name of the task tool in a message. */
  private static final String TASK = "solve_task";

  /**
   * Utility class.
   */
  private StepFieldCheck() {
  }

  /**
   * Adds a warning to the reply of a workflow step for each field of its own input that the runner does not read.
   *
   * @param runner runner name
   * @param step step definition as the caller wrote it
   * @param reply reply of the runner
   * @return reply with the warnings
   */
  static String checkWorkflowStep(String runner, JsonObject step, String reply) {
    String tool = TOOL_OF_RUNNER.get(runner);
    if (tool == null || !step.has("input") || !step.get("input").isJsonObject()) {
      return reply;
    }
    JsonObject input = step.getAsJsonObject("input").deepCopy();
    input.remove(WorkflowStepInput.INLET_FROM);
    JsonElement fluid = input.remove("fluid");
    // The step builder reads these names itself and hands them on in the spelling of the runner.
    Set<String> converted = "flow_assurance".equals(runner) ? Set.of("eos", "temperature", "pressure") : Set.of("eos");
    List<UnusedField> unused = new ArrayList<>(InputFieldCheck.findInRunnerInput(tool, input, converted));
    if (fluid != null && fluid.isJsonObject()) {
      unused.addAll(InputFieldCheck.findUnknown(fluid.getAsJsonObject(), "fluid", fluidFields(List.of(runner))));
    }
    return InputFieldCheck.addFieldWarnings(tool, unused, reply);
  }

  /**
   * Describes the unread fields outside the input of the steps: at the top of the workflow, beside {@code input} in a
   * step, and in the shared fluid.
   *
   * @param workflow workflow definition
   * @return one warning for each field
   */
  static List<String> workflowWarnings(JsonObject workflow) {
    List<UnusedField> unused = new ArrayList<>(InputFieldCheck.findUnknown(workflow, "", WORKFLOW_FIELDS));
    List<String> runners = new ArrayList<>();
    JsonArray steps = workflow.getAsJsonArray("steps");
    for (int i = 0; i < steps.size(); i++) {
      if (steps.get(i).isJsonObject()) {
        JsonObject step = steps.get(i).getAsJsonObject();
        unused.addAll(InputFieldCheck.findUnknown(step, "steps[" + i + "]", STEP_FIELDS));
        runners.add(step.has("runner") ? step.get("runner").getAsString() : "");
      }
    }
    unused.addAll(sharedFluidFields(workflow, runners));
    return describe(unused, WORKFLOW);
  }

  /**
   * Describes the unread fields of a task. A parameter goes to every step of the plan, so it is unread only when no
   * step reads it. The block of one step is compared with the tool of that step.
   *
   * @param task task definition
   * @param runnerOfStep runner of each step in the plan, by step name
   * @return one warning for each field
   */
  static List<String> taskWarnings(JsonObject task, Map<String, String> runnerOfStep) {
    Set<String> known = new LinkedHashSet<>(TASK_FIELDS);
    known.addAll(runnerOfStep.keySet());
    List<UnusedField> unused = new ArrayList<>(InputFieldCheck.findUnknown(task, "", known));
    unused.addAll(sharedFluidFields(task, runnerOfStep.values()));

    JsonObject parameters = objectOrEmpty(task, "parameters");
    List<List<UnusedField>> findings = new ArrayList<>();
    for (Map.Entry<String, String> step : runnerOfStep.entrySet()) {
      JsonObject own = objectOrEmpty(task, step.getKey());
      JsonObject input = parameters.deepCopy();
      own.entrySet().forEach(entry -> input.add(entry.getKey(), entry.getValue()));
      List<UnusedField> ofParameters = new ArrayList<>();
      for (UnusedField field : stepFields(step.getValue(), input)) {
        if (own.has(rootOf(field.path()))) {
          unused.add(
              new UnusedField(step.getKey() + "." + field.path(), field.name(), field.suggestion(), field.selected()));
        } else {
          ofParameters.add(field);
        }
      }
      if (namesItsFields(step.getValue())) {
        findings.add(ofParameters);
      }
    }
    for (UnusedField field : unreadByAll(findings)) {
      unused.add(new UnusedField("parameters." + field.path(), field.name(), field.suggestion()));
    }
    return describe(unused, TASK);
  }

  /**
   * Tells whether the fields of a runner are known here, so that its findings say something about the parameters.
   *
   * @param runner runner name
   * @return false for the dynamic runner, which names its unread fields itself, and for the validator
   */
  private static boolean namesItsFields(String runner) {
    return TOOL_OF_RUNNER.containsKey(runner) || "process".equals(runner);
  }

  /**
   * Finds the fields that one runner does not read.
   *
   * @param runner runner name
   * @param input input that the caller wrote for the runner
   * @return unused fields, empty for a runner that is not checked here
   */
  private static List<UnusedField> stepFields(String runner, JsonObject input) {
    if ("process".equals(runner)) {
      Set<String> known = new LinkedHashSet<>(InputFieldCheck.topLevelFields("run_process"));
      known.addAll(MORE_PROCESS_FIELDS);
      return InputFieldCheck.findUnknown(input, "", known);
    }
    String tool = TOOL_OF_RUNNER.get(runner);
    return tool == null ? List.of() : InputFieldCheck.findInRunnerInput(tool, input, Set.of());
  }

  /**
   * Keeps the fields that no step reads. A step that does not read {@code pipe} says nothing about
   * {@code pipe.roughnes_m}, but it does not read it either.
   *
   * @param findings unread parameters of each step
   * @return fields that are unread in every step, with a suggestion when one step has it
   */
  private static Collection<UnusedField> unreadByAll(List<List<UnusedField>> findings) {
    Map<String, UnusedField> unread = new LinkedHashMap<>();
    for (List<UnusedField> step : findings) {
      for (UnusedField field : step) {
        boolean everywhere = findings.stream().allMatch(other -> other.stream()
            .anyMatch(found -> found.path().equals(field.path()) || found.path().equals(rootOf(field.path()))));
        UnusedField earlier = unread.get(field.path());
        if (everywhere && (earlier == null || earlier.suggestion() == null)) {
          unread.put(field.path(), field);
        }
      }
    }
    return unread.values();
  }

  /**
   * Finds fields of the shared fluid that no step can read.
   *
   * @param request workflow or task
   * @param runners runners of the steps
   * @return unused fields
   */
  private static List<UnusedField> sharedFluidFields(JsonObject request, Collection<String> runners) {
    return InputFieldCheck.findUnknown(objectOrEmpty(request, "fluid"), "fluid", fluidFields(runners));
  }

  /**
   * Names the fields that a fluid can have. Most runners get the fields of the fluid at the top level of their input,
   * so the fields of these runners count too.
   *
   * @param runners runners that get the fluid
   * @return field names
   */
  private static Set<String> fluidFields(Collection<String> runners) {
    Set<String> known = new LinkedHashSet<>(InputFieldCheck.fluidFields());
    known.addAll(List.of("eos", "flowRate"));
    for (String runner : runners) {
      if (TOOL_OF_RUNNER.containsKey(runner)) {
        known.addAll(InputFieldCheck.topLevelFields(TOOL_OF_RUNNER.get(runner)));
      }
    }
    return known;
  }

  /**
   * Writes the warnings.
   *
   * @param unused unused fields
   * @param tool name of the tool
   * @return one text for each field
   */
  private static List<String> describe(List<UnusedField> unused, String tool) {
    List<String> warnings = new ArrayList<>();
    for (UnusedField field : unused) {
      warnings.add(InputFieldCheck.defaultWarning(field, tool));
    }
    return warnings;
  }

  /**
   * Reads an object of a request.
   *
   * @param request workflow or task
   * @param name field name
   * @return object, or an empty object when the field is missing or has another type
   */
  private static JsonObject objectOrEmpty(JsonObject request, String name) {
    JsonElement value = request.get(name);
    return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
  }

  /**
   * Gets the top-level field of a path.
   *
   * @param path path such as {@code pipe.roughness_m} or {@code stages[0].pressure}
   * @return name before the first dot or bracket
   */
  private static String rootOf(String path) {
    return path.split("[.\\[]", 2)[0];
  }
}
