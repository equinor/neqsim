package neqsim.mcp.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jboss.jandex.DotName;
import org.jboss.jandex.Index;
import org.jboss.jandex.MethodParameterInfo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import neqsim.mcp.runners.FlashRunner;
import neqsim.mcp.runners.NorsokS001Clause10ReviewRunner;
import neqsim.mcp.runners.OpenDrainReviewRunner;
import neqsim.mcp.runners.PipelineRunner;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.mcp.runners.RootCauseRunner;
import neqsim.mcp.runners.Validator;
import neqsim.mcp.server.NeqSimTools;

/**
 * Tests for {@link ExampleCatalog}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ExampleCatalogTest {

  @Test
  void testFlashTPSimpleGas_parsesAsJson() {
    String json = ExampleCatalog.flashTPSimpleGas();
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();

    assertEquals("SRK", root.get("model").getAsString());
    assertEquals("TP", root.get("flashType").getAsString());
    assertTrue(root.has("components"));
    assertEquals(3, root.getAsJsonObject("components").entrySet().size());
  }

  @Test
  void testFlashTPSimpleGas_runsSuccessfully() {
    String json = ExampleCatalog.flashTPSimpleGas();
    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
  }

  @Test
  void testFlashTPTwoPhase_runsSuccessfully() {
    String result = FlashRunner.run(ExampleCatalog.flashTPTwoPhase());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertTrue(root.getAsJsonObject("flash").get("numberOfPhases").getAsInt() >= 2);
  }

  @Test
  void testFlashDewPointT_runsSuccessfully() {
    String result = FlashRunner.run(ExampleCatalog.flashDewPointT());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
  }

  @Test
  void testFlashBubblePointP_runsSuccessfully() {
    String result = FlashRunner.run(ExampleCatalog.flashBubblePointP());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
  }

  @Test
  void testProcessSimpleSeparation_runsSuccessfully() {
    String result = ProcessRunner.run(ExampleCatalog.processSimpleSeparation());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
  }

  @Test
  void testProcessCompressionWithCooling_runsSuccessfully() {
    String result = ProcessRunner.run(ExampleCatalog.processCompressionWithCooling());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
  }

  @Test
  void testProcessMixerSplitterRecycle_runsSuccessfully() {
    String result = ProcessRunner.run(ExampleCatalog.processMixerSplitterRecycle());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString(), result);
  }

  @Test
  void testPipelineMultiphaseUsesTwoFluidProfilesAndRunsSuccessfully() {
    String example = ExampleCatalog.pipelineMultiphase();
    JsonObject input = JsonParser.parseString(example).getAsJsonObject();
    JsonObject pipe = input.getAsJsonObject("pipe");

    assertEquals("twoFluid", input.get("solver").getAsString());
    assertEquals(pipe.getAsJsonArray("sectionLengths_m").size(), pipe.getAsJsonArray("elevationProfile_m").size());
    assertEquals(pipe.getAsJsonArray("sectionLengths_m").size(),
        pipe.getAsJsonArray("heatTransferProfile_W_m2K").size());
    assertEquals("success",
        JsonParser.parseString(PipelineRunner.run(example)).getAsJsonObject().get("status").getAsString());
  }

  @Test
  void testValidationErrorFlash_hasErrors() {
    String result = Validator.validate(ExampleCatalog.validationErrorFlash());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertFalse(root.get("valid").getAsBoolean());
    assertTrue(root.getAsJsonArray("issues").size() > 0);
  }

  @Test
  void testGetCategories() {
    List<String> categories = ExampleCatalog.getCategories();

    assertTrue(categories.size() >= 6);
    assertTrue(categories.contains("flash"));
    assertTrue(categories.contains("process"));
    assertTrue(categories.contains("validation"));
    assertTrue(categories.contains("batch"));
    assertTrue(categories.contains("property-table"));
    assertTrue(categories.contains("phase-envelope"));
    assertTrue(categories.contains("root-cause"));
    assertTrue(categories.contains("open-drain-review"));
    assertTrue(categories.contains("process-safety-review"));
    assertTrue(categories.contains("tool"));
  }

  @Test
  void testGetExampleNames() {
    List<String> flashExamples = ExampleCatalog.getExampleNames("flash");
    assertEquals(5, flashExamples.size());
    assertTrue(flashExamples.contains("tp-simple-gas"));

    List<String> processExamples = ExampleCatalog.getExampleNames("process");
    assertEquals(3, processExamples.size());
    assertTrue(processExamples.contains("mixer-splitter-recycle"));
    assertTrue(ExampleCatalog.getExampleNames("root-cause").contains("compressor-high-vibration"));
    assertTrue(ExampleCatalog.getExampleNames("open-drain-review").contains("norsok-s001-stid"));
    assertTrue(ExampleCatalog.getExampleNames("process-safety-review").contains("norsok-s001-clause10"));

    List<String> unknown = ExampleCatalog.getExampleNames("unknown");
    assertTrue(unknown.isEmpty());
  }

  @Test
  void testGetExample_byName() {
    String example = ExampleCatalog.getExample("flash", "tp-simple-gas");
    assertNotNull(example);
    JsonObject arguments = JsonParser.parseString(example).getAsJsonObject();
    assertEquals(25.0, arguments.get("temperature").getAsDouble());
    assertEquals("C", arguments.get("temperatureUnit").getAsString());
    assertEquals("SRK", arguments.get("eos").getAsString());
    assertFalse(arguments.has("mixingRule"));
    // The same example in a runner must not be read as 25 K
    JsonObject result = JsonParser.parseString(FlashRunner.run(example)).getAsJsonObject();
    assertEquals(298.15,
        result.getAsJsonObject("fluid").getAsJsonObject("conditions").get("temperature_K").getAsDouble(), 1e-9);

    String process = ExampleCatalog.getExample("process", "simple-separation");
    assertNotNull(process);

    String notFound = ExampleCatalog.getExample("flash", "nonexistent");
    assertNull(notFound);
  }

  @Test
  void testGetCatalogJson() {
    String json = ExampleCatalog.getCatalogJson();
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();

    assertTrue(root.has("flash"));
    assertTrue(root.has("process"));
    assertTrue(root.has("validation"));
    assertTrue(root.has("batch"));
    assertTrue(root.has("property-table"));
    assertTrue(root.has("phase-envelope"));
    assertTrue(root.has("tool"));
  }

  @Test
  void testToolExamplesCoverAllSchemaTools() {
    List<String> toolExamples = ExampleCatalog.getExampleNames("tool");
    assertEquals(SchemaCatalog.getToolNames().size(), toolExamples.size());

    for (String toolName : SchemaCatalog.getToolNames()) {
      String example = ExampleCatalog.getExample("tool", toolName);
      assertNotNull(example, "Missing canonical tool example for " + toolName);
      JsonParser.parseString(example).getAsJsonObject();
    }
  }

  @Test
  void testBatchExamples() {
    List<String> names = ExampleCatalog.getExampleNames("batch");
    assertEquals(2, names.size());
    assertTrue(names.contains("temperature-sweep"));
    assertTrue(names.contains("pressure-sweep"));

    String example = ExampleCatalog.getExample("batch", "temperature-sweep");
    assertNotNull(example);
    JsonObject root = JsonParser.parseString(example).getAsJsonObject();
    assertTrue(root.has("cases"));
    assertTrue(root.has("components"));
  }

  @Test
  void testPropertyTableExamples() {
    List<String> names = ExampleCatalog.getExampleNames("property-table");
    assertEquals(2, names.size());

    String example = ExampleCatalog.getExample("property-table", "temperature-sweep");
    assertNotNull(example);
    JsonObject root = JsonParser.parseString(example).getAsJsonObject();
    assertTrue(root.has("sweep"));
    assertEquals("temperature", root.get("sweep").getAsString());
  }

  @Test
  void testPhaseEnvelopeExamples() {
    List<String> names = ExampleCatalog.getExampleNames("phase-envelope");
    assertEquals(1, names.size());
    assertTrue(names.contains("natural-gas"));

    String example = ExampleCatalog.getExample("phase-envelope", "natural-gas");
    assertNotNull(example);
    JsonObject root = JsonParser.parseString(example).getAsJsonObject();
    assertTrue(root.has("components"));
  }

  @Test
  void testRootCauseExample_runsSuccessfully() {
    String example = ExampleCatalog.getExample("root-cause", "compressor-high-vibration");
    assertNotNull(example);
    JsonObject input = JsonParser.parseString(example).getAsJsonObject();
    assertEquals("HIGH_VIBRATION", input.get("symptom").getAsString());
    assertTrue(input.has("processJson"));
    JsonObject processJson = JsonParser.parseString(input.get("processJson").getAsString()).getAsJsonObject();
    assertTrue(processJson.has("process"));

    String result = RootCauseRunner.run(example);
    JsonObject output = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", output.get("status").getAsString());
    assertTrue(output.has("hypotheses"));
  }

  @Test
  void testRootCauseAutonomous_infersSymptomAndFindings() {
    // Reuse the compressor example's process, but run in autonomous mode (symptom = AUTO) with a longer historian.
    String example = ExampleCatalog.getExample("root-cause", "compressor-high-vibration");
    JsonObject input = JsonParser.parseString(example).getAsJsonObject();
    input.addProperty("symptom", "AUTO");
    input.addProperty("simulationEnabled", false);
    input.addProperty("historianCsv", "time,vibration,bearingTemperature\n0,2.1,68.0\n10,2.4,69.0\n20,2.9,71.0\n"
        + "30,3.5,73.0\n40,4.2,76.0\n50,5.0,79.0\n60,6.1,82.0");

    String result = RootCauseRunner.run(input.toString());
    JsonObject output = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", output.get("status").getAsString());
    assertEquals("autonomous", output.get("mode").getAsString());
    assertEquals("HIGH_VIBRATION", output.get("inferredSymptom").getAsString());
    assertTrue(output.has("anomalies"));
    assertTrue(output.getAsJsonArray("anomalies").size() > 0);
    assertTrue(output.has("relationships"));
  }

  @Test
  void testRootCauseAutonomous_acceptsOmittedSymptomAndReproducibilityContext() {
    String example = ExampleCatalog.getExample("root-cause", "compressor-high-vibration");
    JsonObject input = JsonParser.parseString(example).getAsJsonObject();
    input.remove("symptom");
    input.addProperty("simulationEnabled", false);
    input.addProperty("historianCsv", "time,vibration,bearingTemperature\n0,2.1,68.0\n10,2.4,69.0\n"
        + "20,2.9,71.0\n30,3.5,73.0\n40,4.2,76.0\n50,5.0,79.0\n60,6.1,82.0");
    input.add("diagnosisCase",
        JsonParser.parseString("{\"caseId\":\"case-3153\",\"windowStartEpochSeconds\":0,"
            + "\"windowEndEpochSeconds\":60,\"processModelId\":\"canonical-compression\","
            + "\"processModelRevision\":\"rev-7\",\"dataSources\":{\"historian\":\"query-42\"},"
            + "\"operatingContext\":{\"mode\":\"recycle\"},\"dataQuality\":{\"coverage\":\"100%\"}}"));
    input.add("tagToEquipment",
        JsonParser.parseString("{\"vibration\":\"1st Stage\",\"bearingTemperature\":\"1st Stage\"}"));

    JsonObject output = JsonParser.parseString(RootCauseRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", output.get("status").getAsString(), output.toString());
    assertEquals("autonomous", output.get("mode").getAsString());
    JsonObject diagnosisCase = output.getAsJsonObject("diagnosisCase");
    assertEquals("case-3153", diagnosisCase.get("caseId").getAsString());
    assertEquals("canonical-compression", diagnosisCase.get("processModelId").getAsString());
    assertEquals("rev-7", diagnosisCase.get("processModelRevision").getAsString());
  }

  @Test
  void testRootCauseSeparatorLiquidCarryover_runsSuccessfully() {
    String example = ExampleCatalog.getExample("root-cause", "separator-liquid-carryover");
    assertNotNull(example);
    JsonObject input = JsonParser.parseString(example).getAsJsonObject();
    assertEquals("LIQUID_CARRYOVER", input.get("symptom").getAsString());
    assertTrue(input.has("historianCsv"));
    assertTrue(input.has("stidData"));
    assertTrue(input.getAsJsonObject("stidData").has("tagreaderSource"));

    String result = RootCauseRunner.run(example);
    JsonObject output = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", output.get("status").getAsString());
    assertTrue(output.has("hypotheses"));
  }

  @Test
  void testRootCauseHeatExchangerFouling_runsSuccessfully() {
    String example = ExampleCatalog.getExample("root-cause", "hx-fouling");
    assertNotNull(example);
    JsonObject input = JsonParser.parseString(example).getAsJsonObject();
    assertEquals("FOULING", input.get("symptom").getAsString());
    assertTrue(input.has("historianCsv"));
    assertTrue(input.has("stidData"));
    assertTrue(input.getAsJsonObject("stidData").has("tagreaderSource"));
    assertTrue(input.getAsJsonObject("stidData").has("designUA_W_K"));

    String result = RootCauseRunner.run(example);
    JsonObject output = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", output.get("status").getAsString());
    assertTrue(output.has("hypotheses"));
  }

  @Test
  void testRootCauseExampleNames() {
    List<String> names = ExampleCatalog.getExampleNames("root-cause");
    assertEquals(3, names.size());
    assertTrue(names.contains("compressor-high-vibration"));
    assertTrue(names.contains("separator-liquid-carryover"));
    assertTrue(names.contains("hx-fouling"));
  }

  @Test
  void testOpenDrainReviewExample_runsSuccessfully() {
    String example = ExampleCatalog.getExample("open-drain-review", "norsok-s001-stid");
    assertNotNull(example);
    JsonObject input = JsonParser.parseString(example).getAsJsonObject();
    assertTrue(input.has("stidData"));

    String result = OpenDrainReviewRunner.run(example);
    JsonObject output = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", output.get("status").getAsString());
    assertEquals("open_drain_review", output.get("reviewType").getAsString());
  }

  @Test
  void testNorsokS001Clause10ReviewExample_runsSuccessfully() {
    String example = ExampleCatalog.getExample("process-safety-review", "norsok-s001-clause10");
    assertNotNull(example);
    JsonObject input = JsonParser.parseString(example).getAsJsonObject();
    assertTrue(input.has("stidData"));

    String result = NorsokS001Clause10ReviewRunner.run(example);
    JsonObject output = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", output.get("status").getAsString());
    assertEquals("norsok_s001_clause10_review", output.get("reviewType").getAsString());
  }

  /** Tools that take several arguments, so that their own example category has the arguments themselves. */
  private static final Set<String> FLAT_CATEGORIES = Set.of("flash", "batch", "property-table", "phase-envelope");

  /** Example that is wrong on purpose, and example that needs the identity of an open session. */
  private static final Set<String> NOT_RUNNABLE = Set.of("validation/error-flash", "session/add-equipment");

  /**
   * Every published tool must accept its own example unchanged, with either form of its name. No tool is left out: the
   * tools with state start with an action that needs no earlier call.
   *
   * @throws Exception when a tool method cannot be called
   */
  @Tag("slow")
  @Test
  void everyToolRunsWithItsOwnExample() throws Exception {
    NeqSimTools tools = new NeqSimTools();
    List<String> failures = new ArrayList<String>();
    int count = 0;
    for (Method method : NeqSimTools.class.getDeclaredMethods()) {
      if (!method.isAnnotationPresent(Tool.class)) {
        continue;
      }
      count++;
      String tool = method.getName();
      String text = tools.getExample("tool", tool);
      JsonObject example = JsonParser.parseString(text).getAsJsonObject();
      assertTrue(example.has("arguments"), tool + ": " + text);
      assertEquals(tool, example.get("tool").getAsString());
      assertEquals(text, tools.getExample("tool", SchemaCatalog.normalizeToolName(tool)));
      assertNotNull(SchemaCatalog.getSchema(tool, "input"), tool);
      assertNotNull(SchemaCatalog.getSchema(tool, "output"), tool);
      check(tool, call(tools, tool, example.getAsJsonObject("arguments")), failures);

      JsonObject preflight = JsonParser.parseString(Validator.validate(text)).getAsJsonObject();
      if (!preflight.get("valid").getAsBoolean()) {
        failures.add(tool + " example does not fit its schema: " + preflight);
      }
    }
    assertEquals(SchemaCatalog.getToolNames().size(), count);
    assertTrue(failures.isEmpty(), String.join("\n", failures));
  }

  /**
   * The examples in the other categories must fit their tool as well.
   *
   * @throws Exception when a tool method cannot be called
   */
  @Tag("slow")
  @Test
  void everyCategoryExampleRunsInItsTool() throws Exception {
    Map<String, String> toolOf = new HashMap<String, String>();
    toolOf.put("flash", "runFlash");
    toolOf.put("process", "runProcess");
    toolOf.put("batch", "runBatch");
    toolOf.put("property-table", "getPropertyTable");
    toolOf.put("phase-envelope", "getPhaseEnvelope");
    toolOf.put("pvt", "runPVT");
    toolOf.put("flow-assurance", "runFlowAssurance");
    toolOf.put("standards", "calculateStandard");
    toolOf.put("pipeline", "runPipeline");
    toolOf.put("water-hammer", "runWaterHammer");
    toolOf.put("root-cause", "runRootCauseAnalysis");
    toolOf.put("well-network", "runProcess");
    toolOf.put("reservoir", "runReservoir");
    toolOf.put("economics", "runFieldEconomics");
    toolOf.put("materials-review", "runMaterialsReview");
    toolOf.put("bioprocess", "runBioprocess");
    toolOf.put("open-drain-review", "runOpenDrainReview");
    toolOf.put("process-safety-review", "runNorsokS001Clause10Review");
    toolOf.put("session", "manageSession");
    toolOf.put("visualization", "generateVisualization");
    toolOf.put("equipment-sizing", "sizeEquipment");
    toolOf.put("comparison", "compareProcesses");
    toolOf.put("safety/barrier-register", "runBarrierRegister");
    toolOf.put("safety/safety-system-performance", "runSafetySystemPerformance");
    toolOf.put("safety/hazop-study", "runHAZOP");
    toolOf.put("safety/hazop-scenario", "runHazopScenario");
    NeqSimTools tools = new NeqSimTools();
    List<String> failures = new ArrayList<String>();
    for (String category : ExampleCatalog.getCategories()) {
      if ("tool".equals(category)) {
        continue;
      }
      for (String name : ExampleCatalog.getExampleNames(category)) {
        String key = category + "/" + name;
        if (NOT_RUNNABLE.contains(key)) {
          continue;
        }
        String tool = toolOf.getOrDefault(category, toolOf.get(key));
        JsonObject arguments = JsonParser.parseString(ExampleCatalog.getExample(category, name)).getAsJsonObject();
        if (!FLAT_CATEGORIES.contains(category)) {
          JsonObject wrapped = new JsonObject();
          wrapped.add(parameterNames(tool).get(0), arguments);
          arguments = wrapped;
        }
        check(key, call(tools, tool, arguments), failures);
      }
    }
    assertTrue(failures.isEmpty(), String.join("\n", failures));
  }

  /** An unknown name must lead to a name that works, not to the category that was already used. */
  @Test
  void unknownNamesGiveTheClosestTools() {
    NeqSimTools tools = new NeqSimTools();
    for (String reply : List.of(tools.getExample("tool", "runPTV"), tools.getSchema("runPTV", "input"))) {
      JsonObject error = JsonParser.parseString(reply).getAsJsonObject();
      assertEquals("error", error.get("status").getAsString());
      String message = error.get("message").getAsString();
      assertTrue(message.contains("runPVT"), message);
      assertFalse(message.contains("categor"), message);
    }
    assertTrue(ExampleCatalog.notFoundMessage("tool", "relief").contains("runRelief"));
    assertTrue(ExampleCatalog.notFoundMessage("tool", null).contains("closest tool names"));
    assertTrue(ExampleCatalog.notFoundMessage("flash", "x").contains("tp-simple-gas"));
    assertTrue(ExampleCatalog.notFoundMessage("x", "x").contains("property-table"));
    assertTrue(SchemaCatalog.notFoundMessage("runPVT", "x").contains("input or output"));
  }

  /**
   * Records a reply that is not a good result. The normal status of diagnoseAutomation is diagnostic.
   *
   * @param label tool or example name
   * @param reply reply of the tool
   * @param failures list to extend
   */
  private static void check(String label, String reply, List<String> failures) {
    JsonObject result = JsonParser.parseString(reply).getAsJsonObject();
    JsonObject gate = result.getAsJsonObject("qualityGate");
    if (!result.has("status")) {
      // getExample and getSchema return the document itself
      assertTrue(result.has("arguments") || result.has("properties"), label + ": " + reply);
    } else if (!("diagnoseAutomation".equals(label) ? "diagnostic" : "success")
        .equals(result.get("status").getAsString()) || "failed".equals(gate.get("verdict").getAsString())) {
      failures.add(label + ": " + reply.substring(0, Math.min(1500, reply.length())));
    }
  }

  /**
   * Calls a tool in the same way as the MCP server, which sends an object or a list as text to the arguments that are
   * documented as JSON.
   *
   * @param tools tool instance
   * @param tool tool name
   * @param arguments arguments of the call
   * @return reply of the tool
   * @throws Exception when the method cannot be called
   */
  private static String call(NeqSimTools tools, String tool, JsonObject arguments) throws Exception {
    Method method = method(tool);
    List<String> names = parameterNames(tool);
    assertTrue(names.containsAll(arguments.keySet()), tool + " has arguments " + names + ", not " + arguments.keySet());
    Object[] values = new Object[names.size()];
    for (int i = 0; i < values.length; i++) {
      String name = names.get(i);
      JsonElement value = arguments.get(name);
      Class<?> type = method.getParameterTypes()[i];
      if (value == null) {
        assertFalse(method.getParameters()[i].getAnnotation(ToolArg.class).required(), tool + " needs " + name);
      } else if (type == double.class) {
        values[i] = value.getAsDouble();
      } else if (type == int.class) {
        values[i] = value.getAsInt();
      } else if (value.isJsonPrimitive()) {
        values[i] = value.getAsString();
      } else {
        boolean list = Set.of("cases", "trials", "readbacks").contains(name);
        assertTrue(value.isJsonArray() ? list : "components".equals(name) || name.matches(".*Json[12]?"),
            tool + " does not take JSON in " + name);
        values[i] = value.toString();
      }
    }
    String reply = (String) method.invoke(tools, values);
    JsonObject result = JsonParser.parseString(reply).getAsJsonObject();
    if (result.has("sessionId")) {
      tools.manageSession("{\"action\":\"close\",\"sessionId\":\"" + result.get("sessionId").getAsString() + "\"}");
    } else if (result.has("modelId")) {
      tools.manageModel("{\"action\":\"delete\",\"modelId\":\"" + result.get("modelId").getAsString() + "\"}");
    }
    return reply;
  }

  /**
   * Finds a tool method.
   *
   * @param tool tool name
   * @return method
   */
  private static Method method(String tool) {
    return Arrays.stream(NeqSimTools.class.getDeclaredMethods())
        .filter(item -> item.isAnnotationPresent(Tool.class) && item.getName().equals(tool)).findFirst().orElseThrow();
  }

  /**
   * Java compatibility overloads must not hide optional tool arguments.
   *
   * @throws IOException when the MCP tool class cannot be indexed
   */
  @Test
  void catalogUsesAnnotatedTransportToolSignatures() throws IOException {
    for (String tool : List.of("runFlash", "getPropertyTable")) {
      List<String> names = parameterNames(tool);
      assertEquals(method(tool).getParameterCount(), names.size(), tool);
      assertEquals(List.of("viscosityModel", "conductivityModel"), names.subList(names.size() - 2, names.size()), tool);
    }
  }

  /**
   * Reads the argument names in the same way as the MCP framework, which takes them from the compiled class.
   *
   * @param tool tool name
   * @return argument names
   * @throws IOException when the class file cannot be read
   */
  private static List<String> parameterNames(String tool) throws IOException {
    return Index.of(NeqSimTools.class).getClassByName(NeqSimTools.class).methods().stream()
        .filter(item -> item.name().equals(tool) && item.hasAnnotation(DotName.createSimple(Tool.class.getName())))
        .findFirst().orElseThrow().parameters().stream().map(MethodParameterInfo::name).toList();
  }
}
