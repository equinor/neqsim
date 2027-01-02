package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link TaskSolverRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TaskSolverRunnerTest {

  @Test
  void testSolvePvtTaskRoutesSharedFluid() {
    JsonObject fluid = new JsonObject();
    fluid.addProperty("model", "PR");
    JsonObject components = new JsonObject();
    components.addProperty("methane", 0.70);
    components.addProperty("ethane", 0.10);
    components.addProperty("propane", 0.05);
    components.addProperty("n-heptane", 0.15);
    fluid.add("components", components);

    JsonObject parameters = new JsonObject();
    parameters.addProperty("experiment", "saturationPressure");

    JsonObject request = new JsonObject();
    request.addProperty("task", "Run a PVT saturation pressure analysis");
    request.add("fluid", fluid);
    request.add("parameters", parameters);
    request.addProperty("validate", false);

    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask(request.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertTrue(result.get("success").getAsBoolean());
    assertEquals("pvt", result.get("taskType").getAsString());
    assertEquals(1, result.get("totalSteps").getAsInt());
    assertEquals(1, result.get("completedSteps").getAsInt());

    JsonObject step = result.getAsJsonArray("stepResults").get(0).getAsJsonObject();
    assertEquals("pvt_study", step.get("step").getAsString());
    assertEquals("pvt", step.get("runner").getAsString());
    assertTrue(step.get("success").getAsBoolean());
    assertEquals("success", step.getAsJsonObject("output").get("status").getAsString());
    assertTrue(
        result.getAsJsonObject("combinedData").getAsJsonObject("fluid").getAsJsonObject("components").has("methane"));
    assertTrue(result.getAsJsonObject("combinedData").has("pvt_study_result"));
  }

  @Test
  void testSolveCompressionTaskStopsOnRequiredFailure() {
    JsonObject request = new JsonObject();
    request.addProperty("task", "Design two-stage compression");
    request.add("parameters", new JsonObject());

    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask(request.toString())).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertFalse(result.get("success").getAsBoolean());
    assertEquals("compression", result.get("taskType").getAsString());
    assertEquals(3, result.get("totalSteps").getAsInt());
    assertEquals(1, result.get("attemptedSteps").getAsInt());
    assertEquals("flash_feed", result.getAsJsonArray("stepResults").get(0).getAsJsonObject().get("step").getAsString());
  }

  @Test
  void testSolveRejectsMissingTask() {
    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask("{}")).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertEquals("MISSING_TASK", result.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testSolveRejectsBlankOrMalformedTask() {
    JsonObject blank = JsonParser.parseString(TaskSolverRunner.solveTask("{\"task\":\"   \"}")).getAsJsonObject();
    assertEquals("MISSING_TASK", blank.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());

    JsonObject malformed = JsonParser.parseString(TaskSolverRunner.solveTask("{")).getAsJsonObject();
    assertEquals("TASK_ERROR", malformed.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testSolveRejectsUnsupportedTask() {
    JsonObject request = new JsonObject();
    request.addProperty("task", "Write a poem about offshore weather");

    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask(request.toString())).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertEquals("UNSUPPORTED_TASK",
        result.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testSolveFailureUsesErrorEnvelope() {
    JsonObject request = new JsonObject();
    request.addProperty("task", "Run a PVT analysis");
    request.addProperty("validate", false);

    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask(request.toString())).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertFalse(result.get("success").getAsBoolean());
    assertEquals("TASK_STEP_FAILED",
        result.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
    assertEquals("MISSING_EXPERIMENT",
        result.getAsJsonArray("errors").get(0).getAsJsonObject().get("causeCode").getAsString());
  }

  @Test
  void testComposeWorkflow() {
    String json = "{" + "\"workflow\": \"simple-flash-test\"," + "\"fluid\": {" + "  \"model\": \"SRK\","
        + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "}," + "\"steps\": ["
        + "  {\"runner\": \"flash\", \"name\": \"base-flash\", \"input\": {"
        + "    \"temperature\": {\"value\": 25.0, \"unit\": \"C\"},"
        + "    \"pressure\": {\"value\": 50.0, \"unit\": \"bara\"}," + "    \"flashType\": \"TP\"" + "  }}" + "]" + "}";

    String result = TaskSolverRunner.composeWorkflow(json);
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue(obj.has("workflow") || obj.has("status"), "Should have workflow or status field: " + result);
  }

  @Test
  void testComposeWorkflowRunsSharedFluidFlash() {
    JsonObject fluid = new JsonObject();
    fluid.addProperty("model", "SRK");
    JsonObject components = new JsonObject();
    components.addProperty("methane", 1.0);
    fluid.add("components", components);

    JsonObject stepInput = new JsonObject();
    JsonObject temperature = new JsonObject();
    temperature.addProperty("value", 25.0);
    temperature.addProperty("unit", "C");
    stepInput.add("temperature", temperature);
    JsonObject pressure = new JsonObject();
    pressure.addProperty("value", 50.0);
    pressure.addProperty("unit", "bara");
    stepInput.add("pressure", pressure);

    JsonObject step = new JsonObject();
    step.addProperty("runner", "flash");
    step.addProperty("name", "feed_flash");
    step.add("input", stepInput);
    JsonArray steps = new JsonArray();
    steps.add(step);

    JsonObject request = new JsonObject();
    request.addProperty("workflow", "bounded-flash");
    request.add("fluid", fluid);
    request.add("steps", steps);

    JsonObject result = JsonParser.parseString(TaskSolverRunner.composeWorkflow(request.toString())).getAsJsonObject();
    assertEquals("bounded-flash", result.get("workflow").getAsString());
    assertEquals(1, result.get("totalSteps").getAsInt());
    assertEquals(1, result.get("completedSteps").getAsInt());
    assertTrue(result.get("success").getAsBoolean());

    JsonObject completed = result.getAsJsonArray("steps").get(0).getAsJsonObject();
    assertEquals("feed_flash", completed.get("step").getAsString());
    assertEquals("flash", completed.get("runner").getAsString());
    assertTrue(completed.get("success").getAsBoolean());
    assertEquals("success", completed.getAsJsonObject("output").get("status").getAsString());
    assertTrue(result.getAsJsonObject("combinedData").has("fluid"));
    assertTrue(result.getAsJsonObject("combinedData").has("feed_flash_result"));
  }

  @Test
  void testComposeWorkflowStopsOnUnknownRunner() {
    JsonArray steps = new JsonArray();
    JsonObject blocked = new JsonObject();
    blocked.addProperty("runner", "arbitrary");
    blocked.addProperty("name", "blocked");
    blocked.add("input", new JsonObject());
    steps.add(blocked);

    JsonObject skipped = new JsonObject();
    skipped.addProperty("runner", "flash");
    skipped.addProperty("name", "skipped");
    skipped.add("input", new JsonObject());
    steps.add(skipped);

    JsonObject request = new JsonObject();
    request.addProperty("workflow", "fail-closed");
    request.add("steps", steps);

    JsonObject result = JsonParser.parseString(TaskSolverRunner.composeWorkflow(request.toString())).getAsJsonObject();
    assertEquals(2, result.get("totalSteps").getAsInt());
    assertEquals(1, result.get("attemptedSteps").getAsInt());
    assertEquals(0, result.get("completedSteps").getAsInt());
    assertEquals("error", result.get("status").getAsString());
    assertFalse(result.get("success").getAsBoolean());

    JsonObject completed = result.getAsJsonArray("steps").get(0).getAsJsonObject();
    assertFalse(completed.get("success").getAsBoolean());
    JsonObject output = completed.getAsJsonObject("output");
    assertEquals("error", output.get("status").getAsString());
    assertEquals("UNKNOWN_RUNNER", output.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
    assertFalse(result.getAsJsonObject("combinedData").has("skipped_result"));
  }

  @Test
  void testComposeWorkflowRejectsMissingSteps() {
    JsonObject request = new JsonObject();
    request.addProperty("workflow", "missing-steps");

    JsonObject result = JsonParser.parseString(TaskSolverRunner.composeWorkflow(request.toString())).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertEquals("MISSING_STEPS", result.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testComposeWorkflowRejectsMalformedStepInput() {
    JsonObject step = new JsonObject();
    step.addProperty("runner", "flash");
    step.addProperty("name", "malformed");
    step.addProperty("input", "not-an-object");
    JsonArray steps = new JsonArray();
    steps.add(step);

    JsonObject request = new JsonObject();
    request.addProperty("workflow", "malformed-step");
    request.add("steps", steps);

    JsonObject result = JsonParser.parseString(TaskSolverRunner.composeWorkflow(request.toString())).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertEquals("WORKFLOW_ERROR", result.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  /** Plant of NeqSim-Colab issue 644: feed, scrubber, compressor to 90 bara and cooler to 30 °C. */
  private static final String PLANT = "{'runner':'process','name':'plant','input':{'process':["
      + "{'type':'Stream','name':'feed','properties':{'flowRate':[50000.0,'kg/hr']}},"
      + "{'type':'Separator','name':'scrubber','inlet':'feed'},"
      + "{'type':'Compressor','name':'comp','inlet':'scrubber.gasOut','properties':{'outletPressure':[90.0,'bara']}},"
      + "{'type':'Cooler','name':'cooler','inlet':'comp','properties':{'outTemperature':[30.0,'C']}}]}}";
  /** Shared fluid of the plant. */
  private static final String PLANT_FLUID = "{'model':'SRK','mixingRule':'classic','temperature':303.15,"
      + "'pressure':30.0,'components':{'nitrogen':0.01,'CO2':0.02,'methane':0.80,'ethane':0.08,'propane':0.05,"
      + "'n-butane':0.02,'n-hexane':0.02}}";

  /**
   * Runs a workflow.
   *
   * @param fluid shared fluid
   * @param steps steps
   * @return parsed response
   */
  private static JsonObject workflow(String fluid, String steps) {
    String json = "{'workflow':'test','fluid':" + fluid + ",'steps':[" + steps + "]}";
    return JsonParser.parseString(TaskSolverRunner.composeWorkflow(json.replace('\'', '"'))).getAsJsonObject();
  }

  /**
   * Gets the results of a step.
   *
   * @param workflow workflow response
   * @param index step number from 0
   * @return the data block of the step
   */
  private static JsonObject data(JsonObject workflow, int index) {
    return workflow.getAsJsonArray("steps").get(index).getAsJsonObject().getAsJsonObject("output")
        .getAsJsonObject("data");
  }

  @Test
  void pipelineStartsFromTheNamedStream() {
    JsonObject result = workflow(PLANT_FLUID,
        PLANT + ",{'runner':'pipeline','name':'export','inletFrom':'plant.cooler',"
            + "'input':{'length_m':1000,'diameter_m':0.25}}");

    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals(2, result.get("completedSteps").getAsInt());
    assertEquals(90.0, data(result, 1).get("inletPressure_bara").getAsDouble(), 1e-6);
    assertEquals(30.0, data(result, 1).get("inletTemperature_C").getAsDouble(), 1e-6);
    JsonObject step = result.getAsJsonArray("steps").get(1).getAsJsonObject();
    JsonObject inlet = step.getAsJsonObject("inlet");
    double hexane = inlet.getAsJsonObject("components").get("n-hexane").getAsDouble();
    assertTrue(hexane > 0.0 && hexane < 0.019, "the scrubber takes out hexane: " + hexane);
    double flow = inlet.get("flowRate_kg_hr").getAsDouble();
    assertTrue(flow > 40000.0 && flow < 49500.0, "gas flow without the scrubber liquid: " + flow);
    assertEquals("plant.cooler", step.getAsJsonObject("inputSources").get("pressure").getAsString());

    JsonObject direct = new JsonObject();
    direct.addProperty("model", "SRK");
    direct.addProperty("length_m", 1000);
    direct.addProperty("diameter_m", 0.25);
    direct.addProperty("temperature_C", 30.0);
    direct.addProperty("pressure_bara", 90.0);
    direct.add("components", inlet.getAsJsonObject("components"));
    JsonObject flowRate = new JsonObject();
    flowRate.addProperty("value", flow);
    flowRate.addProperty("unit", "kg/hr");
    direct.add("flowRate", flowRate);
    JsonObject expected = JsonParser.parseString(PipelineRunner.run(direct.toString())).getAsJsonObject()
        .getAsJsonObject("data");
    assertEquals(expected.get("outletPressure_bara").getAsDouble(),
        data(result, 1).get("outletPressure_bara").getAsDouble(), 1e-4);
  }

  @Test
  void stepsCanBeChainedAndOwnValuesWin() {
    JsonObject result = workflow(PLANT_FLUID,
        PLANT + ",{'runner':'pipeline','name':'export','inletFrom':'plant.cooler',"
            + "'input':{'length_m':1000,'diameter_m':0.25,'temperature_C':40}},"
            + "{'runner':'process','name':'shore','inletFrom':'export','input':{'process':["
            + "{'type':'Stream','name':'arrival'},{'type':'Heater','name':'heater','inlet':'arrival',"
            + "'properties':{'outTemperature':[60.0,'C']}}]}},"
            + "{'runner':'flash','name':'check','inletFrom':'shore.arrival','input':{}}");

    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals(40.0, data(result, 1).get("inletTemperature_C").getAsDouble(), 1e-6);
    assertEquals(90.0, data(result, 1).get("inletPressure_bara").getAsDouble(), 1e-6);
    JsonObject export = result.getAsJsonArray("steps").get(1).getAsJsonObject().getAsJsonObject("inlet");
    JsonObject check = result.getAsJsonArray("steps").get(3).getAsJsonObject().getAsJsonObject("inlet");
    assertEquals(data(result, 1).get("outletPressure_bara").getAsDouble(), check.get("pressure_bara").getAsDouble(),
        1e-6);
    assertEquals(export.get("flowRate_kg_hr").getAsDouble(), check.get("flowRate_kg_hr").getAsDouble(), 1.0);
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"303.15, 90", "350, 150", "303.15, 30"})
  void ownConditionsWinOverTheSharedFluid(double temperature, double pressure) {
    JsonObject result = workflow(
        "{'model':'SRK','temperature':" + temperature + ",'pressure':" + pressure
            + ",'components':{'methane':0.9,'ethane':0.06,'propane':0.03,'CO2':0.01}}",
        "{'runner':'pipeline','name':'line','input':{'temperature_C':30,'pressure_bara':90,'length_m':20000,"
            + "'diameter_m':0.25,'roughness_m':4.6e-5,'flowRate':{'value':50000,'unit':'kg/hr'}}}");

    assertEquals("passed", result.getAsJsonObject("qualityGate").get("verdict").getAsString(), result.toString());
    assertEquals(90.0, data(result, 0).get("inletPressure_bara").getAsDouble(), 1e-6);
    assertEquals(30.0, data(result, 0).get("inletTemperature_C").getAsDouble(), 1e-6);
    assertEquals(84.09, data(result, 0).get("outletPressure_bara").getAsDouble(), 0.02);
  }

  @Test
  void failedStepIsNotReportedAsPassed() {
    JsonObject result = workflow("{'model':'SRK','components':{'methane':1.0}}",
        "{'runner':'pipeline','name':'line','input':{'temperature_C':30,'pressure_bara':30,'length_m':20000,"
            + "'diameter_m':0.25,'flowRate':{'value':200000,'unit':'kg/hr'}}}");

    assertEquals("error", result.get("status").getAsString());
    assertEquals("failed", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(0, result.get("completedSteps").getAsInt());
    JsonObject error = result.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("WORKFLOW_STEP_FAILED", error.get("code").getAsString());
    assertEquals("line", error.get("step").getAsString());
    assertTrue(error.has("causeMessage"));
  }

  @Test
  void sharedFluidAfterASolvedPlantGivesAWarning() {
    JsonObject result = workflow(PLANT_FLUID,
        PLANT + ",{'runner':'pipeline','name':'export','input':{'length_m':1000,'diameter_m':0.25,"
            + "'flowRate':{'value':50000,'unit':'kg/hr'}}}");

    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").toString().contains("inletFrom"));
    assertEquals(30.0, data(result, 1).get("inletPressure_bara").getAsDouble(), 1e-6);
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"pipeline, plant.nothing", "pipeline, factory.cooler",
      "reservoir, plant.cooler"})
  void unusableInletIsAnError(String runner, String reference) {
    JsonObject result = workflow(PLANT_FLUID,
        PLANT + ",{'runner':'" + runner + "','name':'next','inletFrom':'" + reference + "','input':{}}");

    assertEquals("error", result.get("status").getAsString());
    assertEquals(1, result.get("completedSteps").getAsInt());
    assertEquals("INLET_FROM_ERROR",
        result.getAsJsonArray("errors").get(0).getAsJsonObject().get("causeCode").getAsString());
  }

  @Test
  void flowAssuranceGetsTheConditionsOfTheStream() {
    JsonObject result = workflow(PLANT_FLUID.replace("'n-hexane':0.02", "'n-hexane':0.01,'water':0.01"),
        PLANT + ",{'runner':'flow_assurance','name':'corrosion','inletFrom':'plant.cooler',"
            + "'input':{'analysis':'CO2Corrosion','flowVelocity_m_s':2.0}},"
            + "{'runner':'flow_assurance','name':'hydrate','inletFrom':'plant.cooler',"
            + "'input':{'analysis':'hydrateRiskMap'}}");

    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertTrue(data(result, 1).toString().contains("90.0"), data(result, 1).toString());
    assertTrue(data(result, 2).toString().contains("90.0"), data(result, 2).toString());
  }

  @Test
  void testNullInput() {
    String result = TaskSolverRunner.solveTask(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  @Test
  void compressorPressureDropFailsTask() {
    String input = """
        {
          "task": "Export gas compressor",
          "fluid": {
            "model": "SRK",
            "temperature": 303.15,
            "pressure": 30,
            "components": {
              "methane": 0.9,
              "ethane": 0.1
            }
          },
          "process": [
            {
              "type": "Stream",
              "name": "feed",
              "properties": {
                "flowRate": [
                  50000,
                  "kg/hr"
                ]
              }
            },
            {
              "type": "Compressor",
              "name": "K1",
              "inlet": "feed",
              "properties": {
                "outletPressure": [
                  20,
                  "bara"
                ]
              }
            }
          ]
        }
        """;
    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask(input)).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertEquals("failed", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject error = result.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("process_simulation", error.get("step").getAsString());
    assertTrue(error.get("causeMessage").getAsString().contains("K1"));
  }

  @Test
  void valvePressureRiseFailsTask() {
    String input = """
        {
          "task": "Feed gas separation",
          "fluid": {
            "model": "SRK",
            "temperature": 303.15,
            "pressure": 30,
            "components": {
              "methane": 0.9,
              "ethane": 0.1
            }
          },
          "process": [
            {
              "type": "Stream",
              "name": "feed",
              "properties": {
                "flowRate": [
                  50000,
                  "kg/hr"
                ]
              }
            },
            {
              "type": "ThrottlingValve",
              "name": "V1",
              "inlet": "feed",
              "properties": {
                "outletPressure": [
                  60,
                  "bara"
                ]
              }
            }
          ]
        }
        """;
    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask(input)).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertEquals("failed", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject error = result.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("process_simulation", error.get("step").getAsString());
    assertTrue(error.get("causeMessage").getAsString().contains("V1"));
  }

  @Test
  void optionalHydrateFailureWarns() {
    String input = """
        {
          "task": "Pipeline pressure drop",
          "fluid": {
            "model": "SRK",
            "components": {
              "methane": 0.95,
              "ethane": 0.05
            }
          },
          "parameters": {
            "temperature_C": 30,
            "pressure_bara": 100,
            "flowRate": {
              "value": 100000,
              "unit": "kg/hr"
            },
            "pipe": {
              "diameter_m": 0.3,
              "length_m": 20000,
              "elevation_m": 0
            }
          }
        }
        """;
    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").toString().contains("flow_assurance_check"));
    assertEquals(2, result.get("completedSteps").getAsInt());
    assertFalse(result.has("errors"));
  }

  @Test
  void composedWorkflowReportsWhichInputWasAssumed() {
    JsonObject result = workflow("{}",
        "{'runner':'flow_assurance','name':'emulsion'," + "'input':{'analysis':'emulsionViscosity'}}");

    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").toString().contains("Step 'emulsion': oilViscosity_cP"),
        result.toString());
  }

  @Test
  void composedWorkflowReportsMisspelledProcessFluidField() {
    String fluid = "{'model':'SRK','temperature':298.15,'pressur':50.0,'components':{'methane':1.0}}";
    String stream = "{'type':'Stream','name':'feed','properties':{'flowRate':[100.0,'kg/hr']}}";
    JsonObject result = workflow(fluid, "{'runner':'process','name':'plant','input':{'process':[" + stream + "]}}");

    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").toString().contains("fluid.pressur"), result.toString());
  }

  @Test
  void solvedTaskReportsWhichInputWasAssumed() {
    String input = """
        {
          "task": "Flow assurance emulsion viscosity assessment",
          "fluid": {
            "model": "SRK",
            "components": {"methane": 1.0},
            "temperature": 303.15,
            "pressure": 50.0
          },
          "flow_assurance": {"analysis": "emulsionViscosity"}
        }
        """;
    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").toString().contains("Step 'flow_assurance': oilViscosity_cP"),
        result.toString());
  }

  @Test
  void embeddedTegDoesNotSelectDehydration() {
    String input = """
        {
          "task": "NPV for an integrated field strategy"
        }
        """;
    JsonObject result = JsonParser.parseString(TaskSolverRunner.solveTask(input)).getAsJsonObject();
    assertEquals("economics", result.get("taskType").getAsString());
    JsonObject teg = JsonParser.parseString(TaskSolverRunner.solveTask("{\"task\":\"TEG dehydration\"}"))
        .getAsJsonObject();
    assertEquals("dehydration", teg.get("taskType").getAsString());
  }

  /** Shared fluid of the cases with a misspelled field. */
  private static final String DRY_GAS = "{'model':'SRK','temperature':300.0,'pressure':80.0,"
      + "'components':{'methane':0.9,'ethane':0.1}}";
  /** Pipeline input, in the form of a step or of task parameters. */
  private static final String LINE = "'length_m':50000,'diameter_m':0.3,'flowRate':{'value':100000,'unit':'kg/hr'}";

  /**
   * Runs a task.
   *
   * @param fields fields of the task with single quotes
   * @return parsed response
   */
  private static JsonObject task(String fields) {
    return JsonParser.parseString(TaskSolverRunner.solveTask(("{" + fields + "}").replace('\'', '"')))
        .getAsJsonObject();
  }

  private static String verdict(JsonObject reply) {
    return reply.getAsJsonObject("qualityGate").get("verdict").getAsString();
  }

  /**
   * A misspelled field gives a warning with its place, also outside the input of a step.
   *
   * @param fluid shared fluid
   * @param step step that reads a default instead
   * @param message expected part of the warnings
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      DRY_GAS + "|{'runner':'pipeline','name':'s','input':{" + LINE
          + ",'roughnes_m':0.0005}}|Input 'roughnes_m' is not used by run_pipeline. Did you mean 'roughness_m'?",
      DRY_GAS + "|{'runner':'flash','name':'s','input':{'temperature':250,'temperatureUnit':'C'}}|'temperatureUnit'",
      DRY_GAS + "|{'runner':'flash','name':'s','input':{'fluid':{'pressur':50}}}|'fluid.pressur' is not used",
      DRY_GAS + "|{'runner':'flash','name':'s','inputs':{}}|'steps[0].inputs' is not used by compose_workflow",
      DRY_GAS + "|{'runner':'flash','name':'s','inlet_from':'x','input':{}}|Did you mean 'inletFrom'?",
      "{'temperature':300,'pressur':80,'components':{'methane':1.0}}|{'runner':'flash','name':'s'}|'fluid.pressur'"})
  void composedWorkflowNamesMisspelledFields(String fluid, String step, String message) {
    JsonObject result = workflow(fluid, step);
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("warning", verdict(result));
    assertTrue(result.getAsJsonArray("warnings").toString().contains(message), result.get("warnings").toString());
  }

  /** The shared fluid has no place in a dynamic step, so it must not give a warning there. */
  @Test
  void sharedFluidGivesNoWarningInADynamicStep() {
    String request = "{'duration_seconds':4,'timeStep_seconds':2,'processJson':{'fluid':" + DRY_GAS
        + ",'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[60000.0,'kg/hr']}},"
        + "{'type':'Separator','name':'V','inlet':'feed','properties':{'internalDiameter':2.0,'separatorLength':5.0}}]}}";
    JsonObject result = workflow(DRY_GAS,
        "{'runner':'flash','name':'feed'},{'runner':'dynamic','name':'run','input':" + request + "}");
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("passed", verdict(result), result.get("warnings").toString());
    JsonObject misspelled = workflow(DRY_GAS,
        "{'runner':'dynamic','name':'run','input':" + request.replace("'timeStep_seconds'", "'timeStep_second'") + "}");
    String warnings = misspelled.getAsJsonArray("warnings").toString();
    assertTrue(warnings.contains("'timeStep_second' is not used by run_dynamic"), warnings);
    assertEquals(2, misspelled.getAsJsonArray("warnings").size(), warnings);
  }

  /** The equation of state can be given as eos in every step, as in the shared fluid. */
  @Test
  void eosOfAStepReplacesTheSharedModel() {
    String line = "{'runner':'pipeline','name':'line','input':{" + LINE + ",'%s':'PR'}}";
    JsonObject eos = workflow(DRY_GAS, String.format(line, "eos"));
    JsonObject model = workflow(DRY_GAS, String.format(line, "model"));
    assertEquals("passed", verdict(eos), eos.get("warnings").toString());
    assertEquals(data(model, 0).get("outletPressure_bara").getAsDouble(),
        data(eos, 0).get("outletPressure_bara").getAsDouble(), 1e-9);
  }

  /** A parameter goes to all steps of the plan, so only a name that no step reads is a mistake. */
  @Test
  void solvedTaskNamesParametersThatNoStepReads() {
    String start = "'task':'Pipeline pressure drop','fluid':" + DRY_GAS + ",'parameters':{" + LINE;
    String right = task(start + ",'roughness_m':0.0005}").getAsJsonArray("warnings").toString();
    assertFalse(right.contains("is not used"), right);

    String parameter = task(start + ",'roughnes_m':0.0005}").getAsJsonArray("warnings").toString();
    assertTrue(parameter.contains("'parameters.roughnes_m' is not used by solve_task. Did you mean 'roughness_m'?"),
        parameter);
    String nested = task(start + ",'pipe':{'roughnes_m':0.0005}}").getAsJsonArray("warnings").toString();
    assertTrue(nested.contains("roughnes_m"), nested);
    String ownBlock = task(start + "},'pipeline_simulation':{'roughnes_m':0.0005}").getAsJsonArray("warnings")
        .toString();
    assertTrue(ownBlock.contains("'pipeline_simulation.roughnes_m' is not used"), ownBlock);
  }

  /** The warning is also there when the misspelled name makes the task fail. */
  @Test
  void failedTaskNamesAMisspelledBlock() {
    JsonObject reply = task("'task':'PVT study','fluid':" + DRY_GAS + ",'paramters':{'experiment':'CCE'}");
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.getAsJsonArray("warnings").toString().contains("Did you mean 'parameters'?"), reply.toString());
  }

  /**
   * The documented switch has the name of a step in the compression plan, which stopped the task with a cast error.
   *
   * @param validate value of the switch
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
  void validateSwitchWorksForAPlanWithAValidationStep(boolean validate) {
    JsonObject reply = task("'task':'Compress gas','validate':" + validate + ",'fluid':" + DRY_GAS
        + ",'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[60000.0,'kg/hr']}},"
        + "{'type':'Compressor','name':'K','inlet':'feed','properties':{'outletPressure':120.0}}]");
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    assertFalse(reply.getAsJsonArray("warnings").toString().contains("is not used"), reply.get("warnings").toString());
    assertEquals(validate, reply.has("validation"));
  }
}
