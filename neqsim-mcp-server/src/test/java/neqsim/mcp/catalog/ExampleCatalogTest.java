package neqsim.mcp.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.FlashRunner;
import neqsim.mcp.runners.NorsokS001Clause10ReviewRunner;
import neqsim.mcp.runners.OpenDrainReviewRunner;
import neqsim.mcp.runners.PipelineRunner;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.mcp.runners.RootCauseRunner;
import neqsim.mcp.runners.Validator;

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
    assertEquals(ExampleCatalog.flashTPSimpleGas(), example);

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

  /** Study duration and unsupported events have explicit execution semantics. */
  @Test
  void studyDurationAndEventValidation() {
    JsonObject input = JsonParser.parseString(ExampleCatalog.waterHammerValveClosure()).getAsJsonObject();
    input.addProperty("simulationTime_s", 0.037);
    input.addProperty("timeStep_s", 0.01);
    input.add("eventSchedule", new JsonArray());
    JsonObject result = JsonParser.parseString(neqsim.process.operations.WaterHammerStudy.run(input.toString()))
        .getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonArray times = result.getAsJsonObject("timeSeries").getAsJsonArray("time_s");
    assertEquals(0.037, times.get(times.size() - 1).getAsDouble(), 1.0e-15);
    JsonObject event = new JsonObject();
    event.addProperty("type", "PUMP_TRIP");
    input.getAsJsonArray("eventSchedule").add(event);
    result = JsonParser.parseString(neqsim.process.operations.WaterHammerStudy.run(input.toString())).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
  }
}
