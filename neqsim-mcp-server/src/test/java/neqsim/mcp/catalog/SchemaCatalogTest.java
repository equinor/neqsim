package neqsim.mcp.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import neqsim.mcp.runners.FlowAssuranceRunner;
import neqsim.mcp.runners.Validator;
import neqsim.mcp.runners.VfpTableRunner;
import neqsim.mcp.server.NeqSimTools;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests for {@link SchemaCatalog}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SchemaCatalogTest {

  @Test
  void testFlashInputSchema_isValidJson() {
    String schema = SchemaCatalog.flashInputSchema();
    JsonObject root = JsonParser.parseString(schema).getAsJsonObject();

    assertEquals("FlashInput", root.get("title").getAsString());
    assertEquals("object", root.get("type").getAsString());
    assertTrue(root.has("properties"));

    JsonObject props = root.getAsJsonObject("properties");
    assertTrue(props.has("model"));
    assertTrue(props.has("temperature"));
    assertTrue(props.has("pressure"));
    assertTrue(props.has("flashType"));
    assertTrue(props.has("components"));
    assertTrue(props.has("mixingRule"));
  }

  @Test
  void testFlashOutputSchema_isValidJson() {
    String schema = SchemaCatalog.flashOutputSchema();
    JsonObject root = JsonParser.parseString(schema).getAsJsonObject();

    assertEquals("FlashOutput", root.get("title").getAsString());
    assertStandardOutputProps(schema);
    assertTrue(root.has("properties"));
    JsonObject props = root.getAsJsonObject("properties");
    assertTrue(props.has("apiVersion"));
    assertTrue(props.has("data"));
    assertTrue(props.has("provenance"));
    assertTrue(props.has("validation"));
    assertTrue(props.has("qualityGate"));
    assertTrue(props.has("status"));
    assertTrue(props.has("flash"));
    assertTrue(props.has("fluid"));
  }

  @Test
  void testProcessInputSchema_isValidJson() {
    String schema = SchemaCatalog.processInputSchema();
    JsonObject root = JsonParser.parseString(schema).getAsJsonObject();

    assertEquals("ProcessInput", root.get("title").getAsString());
    assertTrue(root.has("properties"));
    JsonObject props = root.getAsJsonObject("properties");
    assertTrue(props.has("fluid"));
    assertTrue(props.has("fluids"));
    assertTrue(props.has("process"));
    assertTrue(props.has("connections"));
    assertTrue(props.has("areas"));
    assertTrue(props.has("interAreaLinks"));
    JsonObject unitProps = props.getAsJsonObject("process").getAsJsonObject("items").getAsJsonObject("properties");
    assertTrue(unitProps.has("inlet"));
    assertTrue(unitProps.has("inlets"));
    assertEquals(
        new com.google.gson.Gson().toJsonTree(neqsim.process.equipment.EquipmentFactory.getSupportedEquipmentTypes()),
        unitProps.getAsJsonObject("type").get("enum"));
    assertTrue(unitProps.has("fluidRef"));
    assertTrue(root.getAsJsonArray("x-streamReferencePorts").toString().contains("splitStream_0"));
  }

  @Test
  void testProcessOutputSchema_isValidJson() {
    String schema = SchemaCatalog.processOutputSchema();
    JsonObject root = JsonParser.parseString(schema).getAsJsonObject();

    assertEquals("ProcessOutput", root.get("title").getAsString());
    assertStandardOutputProps(schema);
    assertTrue(root.has("properties"));
    JsonObject props = root.getAsJsonObject("properties");
    assertTrue(props.has("apiVersion"));
    assertTrue(props.has("data"));
    assertTrue(props.has("provenance"));
    assertTrue(props.has("validation"));
    assertTrue(props.has("qualityGate"));
  }

  @Test
  void testPipelineInputSchemaAdvertisesTwoFluidProfiles() {
    JsonObject root = JsonParser.parseString(SchemaCatalog.pipelineInputSchema()).getAsJsonObject();
    JsonObject properties = root.getAsJsonObject("properties");
    JsonObject pipeProperties = properties.getAsJsonObject("pipe").getAsJsonObject("properties");

    assertTrue(properties.getAsJsonObject("solver").getAsJsonArray("enum").toString().contains("twoFluid"));
    assertTrue(properties.getAsJsonObject("detailLevel").getAsJsonArray("enum").toString().contains("MINIMUM"));
    assertEquals("array", pipeProperties.getAsJsonObject("sectionLengths_m").get("type").getAsString());
    assertTrue(pipeProperties.has("elevationProfile_m"));
    assertTrue(pipeProperties.has("heatTransferProfile_W_m2K"));
    assertTrue(pipeProperties.has("surfaceTemperatureProfile_K"));
    assertTrue(pipeProperties.has("steadyStateMaxWallClockTime_s"));
  }

  @Test
  void testValidateInputSchema_isValidJson() {
    String schema = SchemaCatalog.validateInputSchema();
    JsonObject root = JsonParser.parseString(schema).getAsJsonObject();

    assertEquals("ValidateInput", root.get("title").getAsString());
  }

  @Test
  void testValidateOutputSchema_isValidJson() {
    String schema = SchemaCatalog.validateOutputSchema();
    JsonObject root = JsonParser.parseString(schema).getAsJsonObject();

    assertEquals("ValidateOutput", root.get("title").getAsString());
    assertTrue(root.has("properties"));

    JsonObject props = root.getAsJsonObject("properties");
    assertTrue(props.has("valid"));
    assertTrue(props.has("issues"));
  }

  @Test
  void testInspectApiSchemasAreDiscoverable() {
    JsonObject input = JsonParser.parseString(SchemaCatalog.getSchema("inspect_api", "input")).getAsJsonObject();
    JsonObject output = JsonParser.parseString(SchemaCatalog.getSchema("inspect_api", "output")).getAsJsonObject();

    assertEquals("InspectApiInput", input.get("title").getAsString());
    assertTrue(input.getAsJsonObject("properties").has("className"));
    assertEquals("InspectApiOutput", output.get("title").getAsString());
    assertTrue(output.getAsJsonObject("properties").has("methods"));
  }

  @Test
  void testRunCapabilitySchemasAreDiscoverable() {
    JsonObject input = JsonParser.parseString(SchemaCatalog.getSchema("run_capability", "input")).getAsJsonObject();
    JsonObject output = JsonParser.parseString(SchemaCatalog.getSchema("run_capability", "output")).getAsJsonObject();

    assertEquals("RunCapabilityInput", input.get("title").getAsString());
    assertTrue(input.getAsJsonObject("properties").has("query"));
    assertTrue(input.getAsJsonObject("properties").has("arguments"));
    assertEquals("string", input.getAsJsonObject("properties").getAsJsonObject("parameterTypes")
        .getAsJsonObject("items").get("type").getAsString());
    assertTrue(input.getAsJsonObject("properties").getAsJsonObject("arguments").getAsJsonObject("items").size() == 0);
    assertEquals(2, input.getAsJsonArray("allOf").size());
    assertEquals("RunCapabilityOutput", output.get("title").getAsString());
    assertTrue(output.getAsJsonObject("properties").has("matches"));
    assertTrue(output.getAsJsonObject("properties").has("result"));
    assertTrue(output.getAsJsonObject("properties").has("remediation"));
  }

  @Test
  void testComponentSearchOutputSchema_isValidJson() {
    String input = SchemaCatalog.componentSearchInputSchema();
    JsonObject inputRoot = JsonParser.parseString(input).getAsJsonObject();
    assertEquals("ComponentSearchInput", inputRoot.get("title").getAsString());

    String schema = SchemaCatalog.componentSearchOutputSchema();
    JsonObject root = JsonParser.parseString(schema).getAsJsonObject();

    assertEquals("ComponentSearchOutput", root.get("title").getAsString());
    assertTrue(root.has("properties"));
  }

  @Test
  void testGetToolNames() {
    List<String> tools = SchemaCatalog.getToolNames();

    assertTrue(tools.size() >= 63);
    assertTrue(tools.contains("run_flash"));
    assertTrue(tools.contains("run_process"));
    assertTrue(tools.contains("validate_input"));
    assertTrue(tools.contains("list_components"));
    assertTrue(tools.contains("run_batch"));
    assertTrue(tools.contains("get_property_table"));
    assertTrue(tools.contains("get_phase_envelope"));
    assertTrue(tools.contains("get_capabilities"));
    assertTrue(tools.contains("run_chemistry"));
    assertTrue(tools.contains("run_root_cause_analysis"));
    assertTrue(tools.contains("run_open_drain_review"));
    assertTrue(tools.contains("run_norsok_s001_clause10_review"));
    assertTrue(tools.contains("run_operational_study"));
    assertTrue(tools.contains("run_relief"));
    assertTrue(tools.contains("get_benchmark_trust"));
    assertTrue(tools.contains("check_tool_access"));
  }

  @Test
  void testGetSchema_flash() {
    String input = SchemaCatalog.getSchema("run_flash", "input");
    assertNotNull(input);
    assertTrue(input.contains("FlashInput"));

    String output = SchemaCatalog.getSchema("run_flash", "output");
    assertNotNull(output);
    assertTrue(output.contains("FlashOutput"));
  }

  @Test
  void testGetSchema_process() {
    String input = SchemaCatalog.getSchema("run_process", "input");
    assertNotNull(input);

    String output = SchemaCatalog.getSchema("run_process", "output");
    assertNotNull(output);
  }

  /** A client inspecting either schema should be able to find the stream table without opening a ZIP. */
  @Test
  void processSchemasExplainInlineStreamTables() {
    for (String direction : new String[] {"input", "output"}) {
      JsonObject properties = JsonParser.parseString(SchemaCatalog.getSchema("run_process", direction))
          .getAsJsonObject().getAsJsonObject("properties");
      String field = "input".equals(direction) ? "includeOperatingReport" : "operatingReport";
      String description = properties.getAsJsonObject(field).get("description").getAsString();
      assertTrue(description.contains("includeOperatingReport"), description);
      assertTrue(description.contains("includeStreamSummary"), description);
      if ("input".equals(direction)) {
        assertTrue(properties.has("includeDesignReport"));
        assertTrue(properties.has("includeStreamSummary"));
      }
      assertTrue(description.contains("operatingReport.streams"), description);
      assertTrue(description.contains("operatingReport[area].streams"), description);
      assertTrue(description.contains("truncation.omitted"), description);
    }
  }

  @Test
  void testGetSchema_unknown() {
    String result = SchemaCatalog.getSchema("unknown_tool", "input");
    assertNull(result);
  }

  @Test
  void testGetSchemaInvalidTypeReturnsNull() {
    assertNull(SchemaCatalog.getSchema("run_flash", "banana"));
    assertNull(SchemaCatalog.getSchema("run_process", null));
  }

  @Test
  void testRootCauseSchemas() {
    String input = SchemaCatalog.getSchema("run_root_cause_analysis", "input");
    assertNotNull(input);
    JsonObject inputRoot = JsonParser.parseString(input).getAsJsonObject();
    assertEquals("RootCauseAnalysisInput", inputRoot.get("title").getAsString());
    JsonObject props = inputRoot.getAsJsonObject("properties");
    assertTrue(props.has("equipmentName"));
    assertTrue(props.has("symptom"));
    assertTrue(props.has("processJson"));
    assertTrue(props.has("historianCsv"));
    assertTrue(props.has("diagnosisCase"));
    assertTrue(props.has("tagToEquipment"));
    assertFalse(inputRoot.getAsJsonArray("required").toString().contains("symptom"));
    assertTrue(props.getAsJsonObject("symptom").getAsJsonArray("enum").toString().contains("AUTO"));
    assertTrue(props.getAsJsonObject("symptom").getAsJsonArray("enum").toString().contains("AUTONOMOUS"));
    JsonObject diagnosisCase = props.getAsJsonObject("diagnosisCase");
    JsonObject caseFields = diagnosisCase.getAsJsonObject("properties");
    assertTrue(caseFields.has("caseId"));
    assertTrue(caseFields.has("windowStartEpochSeconds"));
    assertTrue(caseFields.has("windowEndEpochSeconds"));
    assertTrue(caseFields.has("processModelId"));
    assertTrue(caseFields.has("processModelRevision"));
    assertEquals("string",
        caseFields.getAsJsonObject("dataSources").getAsJsonObject("additionalProperties").get("type").getAsString());
    assertTrue(diagnosisCase.getAsJsonObject("dependentRequired").has("windowStartEpochSeconds"));
    assertEquals("string",
        props.getAsJsonObject("tagToEquipment").getAsJsonObject("additionalProperties").get("type").getAsString());

    String output = SchemaCatalog.getSchema("run_root_cause_analysis", "output");
    assertNotNull(output);
    JsonObject outputRoot = JsonParser.parseString(output).getAsJsonObject();
    assertEquals("RootCauseAnalysisOutput", outputRoot.get("title").getAsString());
    assertTrue(outputRoot.getAsJsonObject("properties").has("hypotheses"));
    assertTrue(outputRoot.getAsJsonObject("properties").has("diagnosisCase"));
    assertTrue(outputRoot.getAsJsonObject("properties").has("mode"));
    assertTrue(outputRoot.getAsJsonObject("properties").has("inferredSymptom"));
    assertTrue(outputRoot.getAsJsonObject("properties").has("causalEdges"));
  }

  @Test
  void testGetCatalogJson() {
    String json = SchemaCatalog.getCatalogJson();
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();

    assertTrue(root.has("run_flash"));
    assertTrue(root.has("run_process"));
    assertTrue(root.has("validate_input"));
    assertTrue(root.has("list_components"));
    assertTrue(root.has("run_batch"));
    assertTrue(root.has("get_property_table"));
    assertTrue(root.has("get_phase_envelope"));
    assertTrue(root.has("get_capabilities"));

    // Each tool should have input and output URIs
    JsonObject flash = root.getAsJsonObject("run_flash");
    assertEquals("neqsim://schemas/run_flash/input", flash.get("inputSchemaUri").getAsString());
    assertEquals("neqsim://schemas/run_flash/output", flash.get("outputSchemaUri").getAsString());
    assertTrue(root.has("run_chemistry"));
    assertTrue(root.has("run_operational_study"));
    assertTrue(root.has("run_root_cause_analysis"));
    assertTrue(root.has("run_open_drain_review"));
    assertTrue(root.has("run_norsok_s001_clause10_review"));
  }

  @Test
  void testBatchSchemas() {
    String input = SchemaCatalog.getSchema("run_batch", "input");
    assertNotNull(input);
    assertTrue(input.contains("BatchInput"));

    String output = SchemaCatalog.getSchema("run_batch", "output");
    assertNotNull(output);
    assertTrue(output.contains("BatchOutput"));
    assertStandardOutputProps(output);
  }

  @Test
  void testPropertyTableSchemas() {
    String input = SchemaCatalog.getSchema("get_property_table", "input");
    assertNotNull(input);
    assertTrue(input.contains("PropertyTableInput"));

    String output = SchemaCatalog.getSchema("get_property_table", "output");
    assertNotNull(output);
    assertTrue(output.contains("PropertyTableOutput"));
    assertStandardOutputProps(output);
  }

  @Test
  void testPhaseEnvelopeSchemas() {
    String input = SchemaCatalog.getSchema("get_phase_envelope", "input");
    assertNotNull(input);
    assertTrue(input.contains("PhaseEnvelopeInput"));

    String output = SchemaCatalog.getSchema("get_phase_envelope", "output");
    assertNotNull(output);
    assertTrue(output.contains("PhaseEnvelopeOutput"));
    assertStandardOutputProps(output);
  }

  @Test
  void testPvtAndDynamicOutputSchemas() {
    String pvtOutput = SchemaCatalog.getSchema("run_pvt", "output");
    assertNotNull(pvtOutput);
    assertTrue(pvtOutput.contains("PVTOutput"));
    assertStandardOutputProps(pvtOutput);

    String dynamicOutput = SchemaCatalog.getSchema("run_dynamic", "output");
    assertNotNull(dynamicOutput);
    assertTrue(dynamicOutput.contains("DynamicOutput"));
    assertStandardOutputProps(dynamicOutput);
  }

  @Test
  void testCapabilitiesSchema() {
    String input = SchemaCatalog.getSchema("get_capabilities", "input");
    assertNotNull(input);
    assertTrue(input.contains("CapabilitiesInput"));
    String output = SchemaCatalog.getSchema("get_capabilities", "output");
    assertNotNull(output);
    assertTrue(output.contains("CapabilitiesOutput"));
    assertTrue(output.contains("toolCapabilities"));
    assertTrue(output.contains("implementationInventory"));
    assertStandardOutputProps(output);
  }

  @Test
  void testEveryAdvertisedToolHasInputAndOutputSchema() {
    for (String toolName : SchemaCatalog.getToolNames()) {
      String input = SchemaCatalog.getSchema(toolName, "input");
      String output = SchemaCatalog.getSchema(toolName, "output");
      assertNotNull(input, "Missing input schema for " + toolName);
      assertNotNull(output, "Missing output schema for " + toolName);
      JsonParser.parseString(input).getAsJsonObject();
      JsonParser.parseString(output).getAsJsonObject();
    }
  }

  /**
   * Coverage lint: every calculation tool must expose a hand-written input schema that mirrors its runner. A generic
   * placeholder forces an agent to discover field names by trial and error, which is exactly what the MCP probe showed
   * for run_relief before this gate existed. Orchestration/meta tools are listed explicitly so a new run_* tool cannot
   * ship without a contract.
   */
  @Test
  void testEveryCalculationToolHasDetailedInputSchema() {
    java.util.Set<String> orchestrationTools = new java.util.HashSet<String>(java.util.Arrays.asList(
        "run_operational_study", "run_agentic_engineering", "run_plugin", "run_process_loop", "run_capability"));
    List<String> missing = new java.util.ArrayList<String>();
    for (String toolName : SchemaCatalog.getToolNames()) {
      boolean calculationTool = toolName.startsWith("run_") || "size_equipment".equals(toolName)
          || "design_utilities".equals(toolName) || "calculate_standard".equals(toolName);
      if (calculationTool && !orchestrationTools.contains(toolName)
          && !SchemaCatalog.hasDetailedInputSchema(toolName)) {
        missing.add(toolName);
      }
    }
    assertTrue(missing.isEmpty(), "Calculation tools without a tool-specific input schema: " + missing);
  }

  /** Tools with another catalog name, and tools that had a schema without their real fields. */
  @Test
  void schemasAreFoundByMcpNameWithTheRealFields() {
    String[][] expected = {
        {"generateVisualization", "labels", "values", "xValues", "series", "rows", "heads", "limits"},
        {"searchComponents", "query"}, {"generateReport", "reportType", "title", "data", "units", "conclusions"},
        {"crossValidateModels", "baseProcess", "models", "compareVariables", "tolerances", "mixingRules"}};
    for (String[] tool : expected) {
      assertTrue(SchemaCatalog.hasDetailedInputSchema(tool[0]), tool[0]);
      JsonObject fields = JsonParser.parseString(SchemaCatalog.getSchema(tool[0], "input")).getAsJsonObject()
          .getAsJsonObject("properties");
      for (int i = 1; i < tool.length; i++) {
        assertTrue(fields.has(tool[i]), tool[0] + " has no " + tool[i]);
      }
    }
    JsonObject chart = JsonParser.parseString("{\"type\":\"barChart\",\"values\":[1]}").getAsJsonObject();
    assertFalse(SchemaChecker.checkToolInput("visualize", chart).isEmpty());
  }

  @Test
  void visualizationSchemasAdvertiseChartDataProvenanceAndNullableCoordinates() {
    JsonObject chart = JsonParser.parseString("""
        {"type":"lineChart","xValues":[0,1,2],"yValues":[2,null,3],"footer":"Source dataset"}
        """).getAsJsonObject();
    assertTrue(SchemaChecker.checkToolInput("generateVisualization", chart).isEmpty());
    chart.getAsJsonArray("yValues").set(1, new com.google.gson.JsonPrimitive("not a number"));
    assertFalse(SchemaChecker.checkToolInput("generateVisualization", chart).isEmpty());
    JsonObject output = JsonParser.parseString(SchemaCatalog.getSchema("generateVisualization", "output"))
        .getAsJsonObject().getAsJsonObject("properties");
    assertTrue(output.has("chartData"));
    assertTrue(output.has("chartProvenance"));
  }

  @Test
  void testReliefSchemaMirrorsRunnerFieldNames() {
    JsonObject root = JsonParser.parseString(SchemaCatalog.reliefInputSchema()).getAsJsonObject();
    JsonObject props = root.getAsJsonObject("properties");
    for (String field : new String[] {"case", "massFlowRate_kg_s", "setPressure_bara", "temperature_K",
        "molecularWeight_kg_mol", "volumeFlowRate_m3_s", "liquidDensity_kg_m3", "gasMassFraction", "wettedArea_m2"}) {
      assertTrue(props.has(field), "run_relief schema missing " + field);
    }
    assertTrue(root.has("allOf"), "case-dependent required fields must be declared");
    assertTrue(root.has("examples"));
  }

  @Test
  void testSchemaCheckerAcceptsRunnerExampleAndRejectsGuess() {
    JsonObject good = JsonParser.parseString("{\"case\":\"gas\",\"massFlowRate_kg_s\":10.0,\"setPressure_bara\":20.0,"
        + "\"temperature_K\":320.0,\"molecularWeight_kg_mol\":0.0185}").getAsJsonObject();
    assertTrue(SchemaChecker.checkToolInput("run_relief", good).isEmpty());

    JsonObject guess = JsonParser.parseString("{\"case\":\"gas\",\"flowRate_kg_hr\":36000.0,\"setPressure_barg\":19.0}")
        .getAsJsonObject();
    List<String> violations = SchemaChecker.checkToolInput("run_relief", guess);
    assertTrue(violations.toString().contains("massFlowRate_kg_s"), violations.toString());
    assertTrue(violations.toString().contains("temperature_K"), violations.toString());

    JsonObject sil = JsonParser.parseString("{\"claimedSIL\":2,\"pfdAvg\":0.005,\"components\":[]}").getAsJsonObject();
    List<String> silViolations = SchemaChecker.checkToolInput("run_sil", sil);
    assertTrue(silViolations.toString().contains("exactly one of"), silViolations.toString());
  }

  /**
   * Verifies that a schema includes the standard MCP output envelope fields.
   *
   * @param schema schema JSON string to inspect
   */
  private static void assertStandardOutputProps(String schema) {
    JsonObject root = JsonParser.parseString(schema).getAsJsonObject();
    JsonObject props = root.getAsJsonObject("properties");
    assertTrue(props.has("apiVersion"));
    assertTrue(props.has("tool"));
    assertTrue(props.has("data"));
    assertTrue(props.has("provenance"));
    assertTrue(props.has("validation"));
    assertTrue(props.has("qualityGate"));
    assertTrue(props.has("warnings"));
  }

  @Test
  void testOpenDrainReviewSchemas() {
    String input = SchemaCatalog.getSchema("run_open_drain_review", "input");
    assertNotNull(input);
    JsonObject inputRoot = JsonParser.parseString(input).getAsJsonObject();
    assertEquals("OpenDrainReviewInput", inputRoot.get("title").getAsString());

    String output = SchemaCatalog.getSchema("run_open_drain_review", "output");
    assertNotNull(output);
    JsonObject outputRoot = JsonParser.parseString(output).getAsJsonObject();
    assertEquals("OpenDrainReviewOutput", outputRoot.get("title").getAsString());
  }

  @Test
  void testNorsokS001Clause10ReviewSchemas() {
    String input = SchemaCatalog.getSchema("run_norsok_s001_clause10_review", "input");
    assertNotNull(input);
    JsonObject inputRoot = JsonParser.parseString(input).getAsJsonObject();
    assertEquals("NorsokS001Clause10ReviewInput", inputRoot.get("title").getAsString());

    String output = SchemaCatalog.getSchema("run_norsok_s001_clause10_review", "output");
    assertNotNull(output);
    JsonObject outputRoot = JsonParser.parseString(output).getAsJsonObject();
    assertEquals("NorsokS001Clause10ReviewOutput", outputRoot.get("title").getAsString());
  }

  /** A misspelled input field is reported, before the calculation and in the reply of the tool. */
  @Nested
  class InputFields {
    /** Other source files that read the input of a covered tool. */
    private static final Map<String, List<Path>> MORE_SOURCES = Map.of("run_water_hammer",
        List.of(Path.of("neqsim-process/src/main/java/neqsim/process/operations/WaterHammerStudy.java")),
        "run_chemistry",
        List.of(Path.of("neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ScaleEquilibriumRequest.java"),
            Path.of("neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ScaleWaterInput.java"),
            Path.of("neqsim-mcp-server/src/main/java/neqsim/mcp/runners/WaterAnalysisInput.java")),
        "run_flow_assurance",
        List.of(Path.of("neqsim-mcp-server/src/main/java/neqsim/mcp/runners/PipeShutdownStudy.java"),
            Path.of("neqsim-mcp-server/src/main/java/neqsim/mcp/runners/WaterAnalysisInput.java")),
        "run_reservoir", List.of(Path.of("neqsim-mcp-server/src/main/java/neqsim/mcp/runners/VfpTableRunner.java")),
        "run_dynamic",
        Stream
            .of("DynamicInput", "DynamicPreparation", "DynamicValveEvents", "DynamicInitialLevels",
                "DynamicBoundaryScenario", "DynamicControlPhilosophy", "DynamicAlarmsAndTrips")
            .map(name -> Path.of("neqsim-mcp-server/src/main/java/neqsim/mcp/runners/" + name + ".java")).toList());

    /** Tools with sources that also read many of their own results, so only calls on input objects count. */
    private static final Set<String> READS_RESULTS = Set.of("run_water_hammer", "run_chemistry");

    /** Names that the sources of one tool read from their own results, and never from the tool input. */
    private static final Map<String, Set<String>> OWN_RESULTS = Map.of("run_pvt", Set.of("stockTankOilVolume_m3"),
        "run_dynamic", Set.of("name"), "calculate_standard",
        Set.of("componentsNotDefinedByStandard", "componentsWithoutHeatingValue", "density_kg_m3"), "run_reservoir",
        Set.of("data", "errors", "validation", "deckRoundTripMaxAbsError_bara", "providerFailures",
            "productionStopped_years"),
        "run_flow_assurance",
        Set.of("waxOnsetStatus", "waxOnsetMessage", "complete", "failedFlashCount", "failureReasons",
            "unknownPointCount", "totalPoints", "results", "valid", "invalidReason", "massFractions",
            "waxAppearanceTemperature_C", "temperatures_C", "rawWaxWeightFractions", "mixingRuleName", "explanation",
            "history", "sectionCrossings", "solventKgPerL", "formationWater", "injectionWater"));

    /** The tests run in the root of the repository. */
    private static final Path RUNNERS = Path.of("neqsim-mcp-server/src/main/java/neqsim/mcp/runners");

    /** Source file that reads the input of each covered tool. */
    private static final Map<String, String> RUNNER_OF_TOOL = Map.ofEntries(Map.entry("run_flash", "FlashRunner"),
        Map.entry("get_property_table", "PropertyTableRunner"), Map.entry("get_phase_envelope", "PhaseEnvelopeRunner"),
        Map.entry("run_pipeline", "PipelineRunner"), Map.entry("run_relief", "ReliefRunner"),
        Map.entry("design_utilities", "UtilityDesignRunner"),
        Map.entry("run_field_economics", "FieldDevelopmentRunner"), Map.entry("run_bioprocess", "BioprocessRunner"),
        Map.entry("run_sil", "SILRunner"), Map.entry("run_lopa", "LOPARunner"),
        Map.entry("run_flare_network", "FlareRadiationRunner"), Map.entry("run_water_hammer", "WaterHammerRunner"),
        Map.entry("run_chemistry", "ChemistryRunner"), Map.entry("run_flow_assurance", "FlowAssuranceRunner"),
        Map.entry("run_pvt", "PVTRunner"), Map.entry("calculate_standard", "StandardsRunner"),
        Map.entry("size_equipment", "EquipmentSizingRunner"), Map.entry("run_reservoir", "ReservoirRunner"),
        Map.entry("run_risk_matrix", "RiskMatrixRunner"), Map.entry("run_dynamic", "DynamicRunner"));

    /** Names that the runners read from their own reply or from a solved process, and never from the tool input. */
    private static final Set<String> NOT_INPUT = Set.of("status", "warnings", "properties", "conditions", "overall",
        "bubP", "bubT", "dewP", "dewT", "cricondenbar", "cricondentherm", "criticalPoint1", "vessel", "loadStream",
        "psv", "syngasComposition_molFrac", "surplus_kg_per_h", "headers", "pfdContribution", "liquidPeak_kg_s",
        "maximumPipeResidual_kg", "meanProduction_kg_s", "outletBoundaryMode", "OPEN");

    /** A call that reads a named field, such as has("x"), get("x") or readNumber(input, "x"). */
    private static final Pattern FIELD_READ = Pattern.compile(
        "\\b(?:(?:has|get|getAsJsonObject|getAsJsonArray)\\(|(?:(?:get|read|req|optional)\\w*|subseaNumber|array)\\(\\w+, )\"([A-Za-z]\\w*)\"");

    /**
     * A field read in the chemistry and water hammer sources, such as d(input, "x") or input.has("x"). These sources
     * also read their own results, so only calls on input objects count.
     */
    private static final Pattern INPUT_READ = Pattern
        .compile("(?:\\b(?:d|i|bool|hasValue|number|getString|readArray|requiredFinitePositive)\\(\\w+, "
            + "|\\b(?:input|boundary|valve|loss|segment|event)\\.(?:has|get|getAsJsonObject|getAsJsonArray)\\()\"(\\w+)\"");

    /**
     * A field read in the sources of the dynamic run, such as event.has("x") or number(event, "x"). These sources also
     * read equipment properties and results, so only the objects of the request and of its control blocks count.
     */
    private static final Pattern DYNAMIC_READ = Pattern.compile("\\b(?:\\w+\\()?"
        + "(?:config|design|entry|event|gains|input|loop|options|philosophy|point|schedule|system|trip)"
        + "(?:, |\\.(?:has|get|getAsJson\\w+)\\()\"(\\w+)\"");

    /** The names after the object and the default in getDoubleAny, which reads the first name that is present. */
    private static final Pattern FIRST_OF = Pattern.compile("\"(\\w+)\"(?=(?:,\\s*\"\\w+\")*\\))");

    /** A list of accepted names in the pipeline runner. */
    private static final Pattern NAME_LIST = Pattern.compile("String\\[\\] [A-Z_]+ = \\{([^}]*)}");

    private static final String RELIEF = "{\"case\":\"gas\",\"massFlowRate_kg_s\":10,\"setPressure_bara\":50,"
        + "\"temperature_K\":320,\"molecularWeight_kg_mol\":0.0185,\"compressibility\":0.88,"
        + "\"specificHeatRatio\":1.3,\"%s\":0.1}";
    private static final String GAS = "{\"components\":{\"methane\":0.9,\"ethane\":0.1},\"temperature_C\":25,"
        + "\"pressure_bara\":80,";

    private static List<InputFieldCheck.UnusedField> find(String tool, String json) {
      return InputFieldCheck.find(tool, JsonParser.parseString(json).getAsJsonObject());
    }

    private static JsonObject validate(String tool, String input) {
      return JsonParser.parseString(Validator.validate("{\"tool\":\"" + tool + "\",\"input\":" + input + "}"))
          .getAsJsonObject();
    }

    private static String issues(JsonObject validation, String code) {
      StringBuilder text = new StringBuilder();
      for (JsonElement issue : validation.getAsJsonArray("issues")) {
        if (code.equals(issue.getAsJsonObject().get("code").getAsString())) {
          text.append(issue.getAsJsonObject().get("message").getAsString()).append('\n');
        }
      }
      return text.toString();
    }

    static Set<String> coveredTools() {
      return InputFieldCheck.COMPLETE_SCHEMAS;
    }

    /**
     * An incomplete schema would give false warnings, so every field in the source of the runner must be in the schema.
     *
     * @param tool tool name
     * @throws IOException if the source can not be read
     */
    @ParameterizedTest
    @MethodSource("coveredTools")
    void schemaHasEveryFieldThatTheRunnerReads(String tool) throws IOException {
      String source = Files.readString(RUNNERS.resolve(RUNNER_OF_TOOL.get(tool) + ".java"));
      Set<String> read = new TreeSet<>();
      for (Path path : MORE_SOURCES.getOrDefault(tool, List.of())) {
        source += Files.readString(path);
      }
      if ("run_water_hammer".equals(tool)) {
        for (String call : source.split("(?=getDoubleAny\\(|getObject\\()")) {
          Matcher names = FIRST_OF.matcher(call.startsWith("get") ? call.split(";", 2)[0] : "");
          while (names.find()) {
            read.add(names.group(1));
          }
        }
      }
      boolean dynamic = "run_dynamic".equals(tool);
      Pattern pattern = dynamic ? DYNAMIC_READ : READS_RESULTS.contains(tool) ? INPUT_READ : FIELD_READ;
      Matcher matcher = pattern.matcher(source);
      while (matcher.find()) {
        read.add(matcher.group(1));
      }
      Matcher lists = NAME_LIST.matcher(source);
      while ("run_pipeline".equals(tool) && lists.find()) {
        for (String name : lists.group(1).split(",")) {
          read.add(name.trim().replace("\"", ""));
        }
      }
      assertTrue(read.size() > 3, "The pattern no longer fits the source: " + read);
      read.removeAll(NOT_INPUT);
      read.removeAll(OWN_RESULTS.getOrDefault(tool, Set.of()));
      Set<String> known = new TreeSet<>();
      collectNames(JsonParser.parseString(SchemaCatalog.getSchema(tool, "input")), known);
      if (dynamic) {
        // The control blocks are a part of the process definition.
        JsonObject process = JsonParser.parseString(SchemaCatalog.getSchema("run_process", "input")).getAsJsonObject()
            .getAsJsonObject("properties");
        for (String block : List.of("controlPhilosophy", "highPressureTrip")) {
          known.add(block);
          collectNames(process.get(block), known);
        }
      }
      read.removeAll(known);
      assertEquals(Set.of(), read, "Fields that " + tool + " reads, but that are not in its schema");
    }

    private static void collectNames(JsonElement schema, Set<String> names) {
      if (schema.isJsonArray()) {
        schema.getAsJsonArray().forEach(item -> collectNames(item, names));
      } else if (schema.isJsonObject()) {
        JsonObject object = schema.getAsJsonObject();
        if (object.has("properties") && object.get("properties").isJsonObject()) {
          names.addAll(object.getAsJsonObject("properties").keySet());
        }
        object.entrySet().forEach(entry -> collectNames(entry.getValue(), names));
      }
    }

    /**
     * The shipped examples are correct input, so they must pass without a warning.
     *
     * @param tool tool name
     */
    @ParameterizedTest
    @MethodSource("coveredTools")
    void shippedExampleHasNoUnusedField(String tool) {
      JsonObject call = JsonParser.parseString(ExampleCatalog.getToolExample(tool)).getAsJsonObject();
      JsonObject validation = JsonParser.parseString(Validator.validate(call.toString())).getAsJsonObject();
      assertTrue(validation.get("valid").getAsBoolean(), validation.toString());
      assertEquals("", issues(validation, "UNKNOWN_FIELD"));
      assertFalse(issues(validation, "SCHEMA_OK").isEmpty(), validation.toString());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "run_field_economics | {'mode':'cashflow','capexx':{'totalMusd':500,'year':2026}} | capexx | capex",
        "run_field_economics | {'mode':'cashflow','capex':{'totalMusd':500,'yeer':2026}} | capex.yeer | year",
        "run_pipeline | {'pipe':{'length_m':1,'roughnes_m':1e-5}} | pipe.roughnes_m | roughness_m",
        "run_pipeline | {'flow':{'value':1}} | flow | flowRate",
        "run_relief | {'overpressure':0.1} | overpressure | overpressureFraction",
        "design_utilities | {'utilityType':'boiler','duties':[{'dutyKW':1},{'dutykw':1}]} | duties[1].dutykw | dutyKW",
        "run_flash | {'components':{'methane':1},'presure':10} | presure | pressure",
        "run_water_hammer | {'designPressure_bar':95} | designPressure_bar | designPressure_bara",
        "run_water_hammer | {'pipe':{'length_':1200}} | pipe.length_ | length_m",
        "run_water_hammer | {'pipeline':{'diametr_m':0.2}} | pipeline.diametr_m | diameter_m",
        "run_water_hammer | {'fieldData':{'inletPressur_bara':46}} | fieldData.inletPressur_bara | inletPressure_bara",
        "run_water_hammer | {'stidRoute':{'segments':[{'minorLosses':[{'kvalu':1}]}]}} | stidRoute.segments[0].minorLosses[0].kvalu | kValue",
        "run_water_hammer | {'eventSchedule':[{'startTme_s':1}]} | eventSchedule[0].startTme_s | startTime_s",
        "run_pipeline | {'mode':'waterHammer','closureTim_s':1} | closureTim_s | closureTime_s",
        "run_chemistry | {'analysis':'electrolyteScale','ca_mg':4000} | ca_mg | ca_mgL",
        "run_chemistry | {'analysis':'electrolyteScale','sulfate_mg':500} | sulfate_mg | sulfate_mgL",
        "run_chemistry | {'analysis':'multiMineralScale','formationWater':{'ba_mg':90}} | formationWater.ba_mg | ba_mgL",
        "run_chemistry | {'profilePoints':[{'waterFlow_LPerDy':1}]} | profilePoints[0].waterFlow_LPerDy | waterFlow_LPerDay",
        "run_flow_assurance | {'analysis':'CO2Corrosion','components':{'CO2':1},'inhibitorEfficency':0.9} | inhibitorEfficency | inhibitorEfficiency",
        "run_flow_assurance | {'analysis':'waxAppearance','components':{'nC10':1},'pressure_bara':1,'temperatureRange':{'startC':0,'endC':40,'stpC':1}} | temperatureRange.stpC | stepC",
        "run_flow_assurance | {'analysis':'waxAppearance','components':{'nC10':1},'pressure':20} | pressure | pressure_bara",
        "run_flow_assurance | {'analysis':'erosion','wallThickness_m':0.01} | wallThickness_m | wallThickness_mm",
        "run_flow_assurance | {'analysis':'scalePrediction','so4_mg':500} | so4_mg | so4_mgL",
        "run_flow_assurance | {'analysis':'demulsifierDoseOptimization','monthlySamples':[{'oiw_mgL':20,'waterVolume':9}]} | monthlySamples[0].waterVolume | waterVolume_m3",
        "run_pvt | {'experiment':'CME','components':{'methane':1},'temperature_c':60} | temperature_c | temperature_C",
        "run_pvt | {'experiment':'separatorTest','components':{'methane':1},'experimentConfig':{'stages':[{'presure_bara':9}]}} | experimentConfig.stages[0].presure_bara | pressure_bara",
        "calculate_standard | {'standard':'ISO6976','components':{'methane':1},'calculationTyp':'mass'} | calculationTyp | calculationType",
        "calculate_standard | {'standard':'BSW','components':{'methane':1},'maxBSW_volPercent':1} | maxBSW_volPercent | standardConfig.maxBSW_volPercent",
        "size_equipment | {'equipmentType':'compressor','components':{'methane':1},'temperature_C':30,'pressure_bara':10,'flowRate':{'value':1,'unt':'kg/hr'}} | flowRate.unt | unit",
        "run_reservoir | {'components':{'methane':1},'reservoirPressure_bar':350} | reservoirPressure_bar | reservoirPressure_bara",
        "run_reservoir | {'components':{'methane':1},'producers':[{'flowrate':{'value':5}}]} | producers[0].flowrate | flowRate",
        "run_reservoir | {'components':{'methane':1},'producers':[{'flowRate':{'value':5,'units':'kg/hr'}}]} | producers[0].flowRate.units | unit",
        "run_reservoir | {'action':'vfp','axes':{'rates_Sm3d':[1],'waterRatio':[0]}} | axes.waterRatio | waterRatios",
        "run_reservoir | {'action':'vfp','axes':{},'flowline':{'segments':[{'elevation_m':9}]}} | flowline.segments[0].elevation_m |",
        "run_reservoir | {'action':'exportReservoirCoupling','producer':{'vfp':{'innerDiametr_m':0.1}}} | producer.vfp.innerDiametr_m | innerDiameter_m",
        "run_reservoir | {'action':'productionForecast','years':[{'liftHed_bar':20}]} | years[0].liftHed_bar | liftHead_bar",
        "run_risk_matrix | {'events':[{'probabilityLevel':3,'consequenceLevel':4,'mitigatin':'PSV'}]} | events[0].mitigatin | mitigation",
        "run_sil | {'proofTestInterval_hr':43800} | proofTestInterval_hr | proofTestInterval_hours"})
    void namesTheFieldThatWasMeant(String tool, String input, String path, String suggestion) {
      List<InputFieldCheck.UnusedField> unused = find(tool, input.replace('\'', '"'));
      assertEquals(1, unused.size(), unused.toString());
      assertEquals(path, unused.get(0).path());
      assertEquals(suggestion, unused.get(0).suggestion());
      String nameless = validate(tool, input.replace('\'', '"')).toString();
      assertTrue(nameless.contains("UNKNOWN_FIELD") && !nameless.contains("SCHEMA_OK"), nameless);
    }

    /** Two efficiencies fit, and a wrong guess is worse than none. A field that is already given is no suggestion. */
    @Test
    void givesNoSuggestionWhenItWouldBeAGuess() {
      assertNull(find("design_utilities", "{\"efficiency\":0.7}").get(0).suggestion());
      assertNull(find("run_relief", "{\"setPressure_bara\":50,\"setPresure_bara\":50}").get(0).suggestion());
      assertNull(find("run_relief", "{\"xyz\":1}").get(0).suggestion());
    }

    @Test
    void ambiguousFieldSuggestionsDoNotDependOnSchemaOrder() {
      for (List<String> names : List.of(List.of("pressure_bara", "pressure_barg"),
          List.of("pressure_barg", "pressure_bara"))) {
        assertNull(FieldNames.similar("pressure_ba", names));
        assertNull(FieldNames.similar("pressure_bars", names));
        assertNull(FieldNames.similar("pressure_Pa", names));
        assertEquals("pressure_bara", FieldNames.similar("PRESSURE_BARA", names));
      }
      List<InputFieldCheck.UnusedField> unused = find("run_pipeline", "{\"pressure_ba\":50}");
      assertEquals(1, unused.size());
      assertNull(unused.get(0).suggestion());
      assertFalse(unused.get(0).message("run_pipeline").contains("Did you mean"));
    }

    /** The pipeline tool hands the water hammer input over, so the fields of the water hammer tool count. */
    @Test
    void pipelineWaterHammerPreflightChecksTheWaterHammerFields() {
      String input = "{\"mode\":\"waterHammer\",\"components\":{\"water\":1},\"pipe\":{\"length_m\":100},"
          + "\"closureTime_s\":1}";
      JsonObject result = validate("run_pipeline", input);
      assertTrue(result.get("valid").getAsBoolean(), result.toString());
      assertFalse(issues(result, "SCHEMA_OK").isEmpty(), result.toString());
      assertFalse(issues(result, "SCHEMA_OK").contains("were not checked"), result.toString());
      assertEquals("", issues(result, "UNKNOWN_FIELD"));

      JsonObject invalid = validate("run_pipeline", input.replace("\"mode\"", "\"analysis\""));
      assertFalse(invalid.get("valid").getAsBoolean(), invalid.toString());
      assertFalse(issues(invalid, "SCHEMA_VIOLATION").isEmpty(), invalid.toString());
      assertEquals("", issues(invalid, "FIELD_CHECK_SKIPPED"));
      assertEquals("", issues(invalid, "SCHEMA_OK"));
    }

    @Test
    void acceptsMapsNotesAliasesAndFlatArguments() {
      assertEquals(List.of(), find("run_flash", "{\"components\":{\"anything\":1},\"eos\":\"SRK\",\"temperature\":25,"
          + "\"temperatureUnit\":\"C\",\"pressure\":50,\"pressureUnit\":\"bara\",\"description\":\"note\"}"));
      assertEquals(List.of(),
          find("get_property_table", "{\"components\":{\"methane\":1},\"sweep\":\"temperature\",\"sweepFrom\":0,"
              + "\"sweepFromUnit\":\"C\",\"sweepTo\":9,\"sweepToUnit\":\"C\",\"fixedValue\":50,\"fixedUnit\":\"bara\"}"));
      assertEquals(List.of(), find("run_pipeline", "{\"diameter\":0.4,\"pipe\":{\"U_value\":2,\"angle_deg\":1}}"));
      assertEquals(List.of(),
          find("run_field_economics", "{\"mode\":\"cashflow\",\"capex\":{\"schedule\":{\"2027\":5}}}"));
    }

    /** The unit is inside the object, so a second unit beside it has no effect. */
    @Test
    void reportsAUnitThatIsNotRead() {
      List<InputFieldCheck.UnusedField> unused = find("run_flash",
          "{\"components\":{\"methane\":1},\"temperature\":{\"value\":25},\"temperatureUnit\":\"C\",\"pressure\":1}");
      assertEquals(1, unused.size(), unused.toString());
      assertEquals("temperatureUnit", unused.get(0).path());
    }

    /** A field without an analysis would always give a warning, and a name outside the schema has no description. */
    @Test
    void everyFlowAssuranceFieldBelongsToAnAnalysis() {
      JsonObject properties = JsonParser.parseString(SchemaCatalog.flowAssuranceInputSchema()).getAsJsonObject()
          .getAsJsonObject("properties");
      Set<String> listed = new TreeSet<>();
      FlowAssuranceFields.analyses().forEach(analysis -> listed.addAll(FlowAssuranceFields.of(analysis)));
      assertEquals(new TreeSet<>(properties.keySet()), listed);
      Set<String> analyses = new TreeSet<>();
      properties.getAsJsonObject("analysis").getAsJsonArray("enum").forEach(name -> analyses.add(name.getAsString()));
      assertEquals(analyses, new TreeSet<>(FlowAssuranceFields.analyses()));
      assertEquals(new TreeSet<>(FlowAssuranceRunner.getSupportedAnalyses()), analyses);
    }

    /**
     * Every field that the method of an analysis reads must be in the list of that analysis.
     *
     * @param analysis analysis
     * @param methods methods that read the input of the analysis
     * @throws IOException if the source can not be read
     */
    @ParameterizedTest
    @CsvSource({"hydrateDose,hydrateDose", "waxAppearance,runWaxAppearance calibrateWax",
        "asphalteneStability,runAsphalteneStability addDeBoerScreening reservoirPressure suppliedPressure",
        "CO2Corrosion,runCO2Corrosion suppliedTemperature suppliedPressure", "scalePrediction,runScalePrediction",
        "erosion,runErosion flashSuppliedFluid suppliedTemperature suppliedPressure",
        "pipelineCooldown,normalizeCooldownInput runPipelineCooldown suppliedTemperature",
        "emulsionViscosity,runEmulsionViscosity", "waterPhaseBoundaries,runWaterPhaseBoundaries",
        "demulsifierDoseOptimization,runDemulsifierDoseOptimization configureDoseResponseModel configureLagModel "
            + "configureAnalyzerModel configureMonthlyMonitor"})
    void everyFieldOfAnAnalysisIsInItsList(String analysis, String methods) throws IOException {
      String source = Files.readString(RUNNERS.resolve("FlowAssuranceRunner.java"));
      Pattern fieldOfInput = Pattern.compile("(?:\\binput\\.(?:has|get|getAsJsonObject|getAsJsonArray)\\("
          + "|(?:getDouble|doseNumber|doseString)\\(input, )\"(\\w+)\"");
      Set<String> read = new TreeSet<>();
      for (String method : methods.split(" ")) {
        Matcher body = Pattern.compile("(?s)private static [\\w<>]+ " + method + "\\(.*?\\n  }\\n").matcher(source);
        assertTrue(body.find(), "No method " + method);
        Matcher field = fieldOfInput.matcher(body.group());
        while (field.find()) {
          read.add(field.group(1));
        }
      }
      assertFalse(read.isEmpty());
      read.removeAll(FlowAssuranceFields.of(analysis));
      assertEquals(Set.of(), read, "Fields that " + analysis + " reads, but that are not in its list");
    }

    /** The tool has the field, but for another analysis, so the message must say where it has no effect. */
    @Test
    void namesTheAnalysisThatIgnoresAKnownField() {
      List<InputFieldCheck.UnusedField> unused = find("run_flow_assurance",
          "{\"analysis\":\"erosion\",\"waterCut\":0.3,\"nonsense\":1}");
      assertEquals(2, unused.size(), unused.toString());
      assertEquals("Input 'waterCut' is not used by run_flow_assurance in the analysis erosion.",
          unused.get(0).message("run_flow_assurance"));
      assertEquals("Input 'nonsense' is not used by run_flow_assurance.", unused.get(1).message("run_flow_assurance"));
      assertEquals(1, find("run_flow_assurance", "{\"analysis\":\"erosio\",\"waterCut\":0.3,\"nonsense\":1}").size());
      assertEquals(1, find("run_flow_assurance", "{\"analysis\":[],\"waterCut\":0.3,\"nonsense\":1}").size());
    }

    /**
     * The inputs in an emulsion viscosity reply must be fields of the request, and a density, which the analysis does
     * not read, must give a warning. See NeqSim-Colab issue 1125.
     */
    @Test
    void emulsionReplyShowsOnlyFieldsOfTheRequestAsInputs() {
      String input = "{\"analysis\":\"emulsionViscosity\",\"oilViscosity_cP\":10,\"waterViscosity_cP\":0.5,"
          + "\"waterCut\":0.3,\"inversionWaterCut\":0.5,\"oilDensity_kgm3\":700,\"pressureBara\":20}";
      JsonObject reply = JsonParser.parseString(new NeqSimTools().runFlowAssurance(input)).getAsJsonObject();
      Set<String> shown = new TreeSet<>(reply.getAsJsonObject("data").getAsJsonObject("inputs").keySet());
      shown.removeAll(FlowAssuranceFields.of("emulsionViscosity"));
      assertEquals(Set.of(), shown);
      String warnings = reply.get("warnings").toString();
      assertTrue(warnings.contains("oilDensity_kgm3") && warnings.contains("pressureBara"), warnings);
    }

    /** The runner reads no unit beside a number and no "eos", so 25 would be 25 K and the model would be SRK. */
    @Test
    void flowAssuranceReportsTheFlatFormThatItDoesNotRead() {
      List<InputFieldCheck.UnusedField> unused = find("run_flow_assurance", "{\"analysis\":\"CO2Corrosion\","
          + "\"components\":{\"CO2\":1},\"eos\":\"CPA\",\"temperature\":25,\"temperatureUnit\":\"C\"}");
      assertEquals(List.of("eos", "temperatureUnit"), unused.stream().map(field -> field.path()).toList());
    }

    /**
     * A standard has its own options, and a compressor has no orientation. No option of another standard is suggested.
     */
    @Test
    void namesTheStandardOrEquipmentThatIgnoresAKnownField() {
      assertEquals("Input 'energyReferenceTemperature_C' is not used by calculate_standard with the standard ISO13443.",
          onlyMessage("calculate_standard", "{\"standard\":\"ISO13443\",\"energyReferenceTemperature_C\":0}"));
      assertEquals("Input 'grade' is not used by calculate_standard.",
          onlyMessage("calculate_standard", "{\"standard\":\"AGA3\",\"grade\":\"A\"}"));
      assertEquals("Input 'orientation' is not used by size_equipment for a compressor.",
          onlyMessage("size_equipment", "{\"equipmentType\":\"compressor\",\"orientation\":\"vertical\"}"));
      assertEquals("Input 'outletPressure_bara' is not used by size_equipment for a separator.",
          onlyMessage("size_equipment", "{\"equipmentType\":\"separator\",\"outletPressure_bara\":90}"));
      // A calculation that does not exist is refused by the runner. Until then, all fields of the tool are known.
      assertEquals(List.of(), find("calculate_standard", "{\"standard\":\"ISO1\",\"calculationType\":\"mass\"}"));
      assertEquals(List.of(), find("size_equipment", "{\"equipmentType\":[],\"orientation\":\"vertical\"}"));
      assertEquals(List.of(), find("calculate_standard",
          "{\"standard\":\"ISO6976_2016\",\"standardConfig\":{\"calculationType\":\"mass\"}}"));
    }

    /** A field of another reservoir calculation has no effect, and a water injector has no roughness. */
    @Test
    void namesTheReservoirCalculationThatIgnoresAKnownField() {
      assertEquals("Input 'host_bara' is not used by run_reservoir in the material balance, which has no action.",
          onlyMessage("run_reservoir", "{\"components\":{\"methane\":1},\"host_bara\":60}"));
      assertEquals("Input 'simulationYears' is not used by run_reservoir in the action subsea.",
          onlyMessage("run_reservoir", "{\"action\":\"subsea\",\"simulationYears\":5}"));
      assertEquals("Input 'roughness_m' is not used by run_reservoir in the action vfp for a waterInjector.",
          onlyMessage("run_reservoir", "{\"action\":\"vfp\",\"wellType\":\"waterInjector\",\"roughness_m\":1e-5}"));
      assertEquals(List.of(), find("run_reservoir", "{\"action\":\"vfp\",\"wellType\":\"oil\",\"roughness_m\":1e-5}"));
      // The runner refuses these actions. Until then, all fields of the tool are known.
      for (String action : List.of("\"vfpp\"", "\"\"", "[]", "null")) {
        assertEquals(List.of(), find("run_reservoir", "{\"action\":" + action + ",\"simulationYears\":5}"), action);
      }
    }

    /** A field without a calculation would always give a warning, and a name outside the schema has no description. */
    @Test
    void everyReservoirFieldBelongsToACalculation() {
      JsonObject properties = JsonParser.parseString(SchemaCatalog.reservoirInputSchema()).getAsJsonObject()
          .getAsJsonObject("properties");
      Set<String> listed = new TreeSet<>();
      ReservoirFields.calculations().forEach(name -> listed.addAll(ReservoirFields.of(name)));
      assertEquals(new TreeSet<>(properties.keySet()), listed);
      Set<String> actions = new TreeSet<>(ReservoirFields.calculations());
      actions.removeAll(Set.of(ReservoirFields.MATERIAL_BALANCE, ReservoirFields.INJECTION_TABLE));
      Set<String> inSchema = new TreeSet<>();
      properties.getAsJsonObject("action").getAsJsonArray("enum").forEach(name -> inSchema.add(name.getAsString()));
      assertEquals(inSchema, actions);
    }

    /**
     * Every field that the methods of a reservoir calculation read must be in its list.
     *
     * @param calculation calculation, empty for the material balance
     * @param runner source file
     * @param methods methods that read the input
     * @throws IOException if the source can not be read
     */
    @ParameterizedTest
    @CsvSource({"'',ReservoirRunner,run countSteps createFluidFromInput",
        "subsea,ReservoirRunner,runSubsea createFluidFromInput",
        "exportReservoirCoupling,ReservoirRunner,exportCoupling createFluidFromInput",
        "vfp,VfpTableRunner,run createFactory createLine createProvider",
        "productionForecast,VfpTableRunner,forecast createFactory createLine createProvider"})
    void everyFieldOfAReservoirCalculationIsInItsList(String calculation, String runner, String methods)
        throws IOException {
      String source = Files.readString(RUNNERS.resolve(runner + ".java"));
      Pattern fieldOfInput = Pattern.compile("(?:\\binput\\.(?:has|get|getAsJsonObject|getAsJsonArray)\\("
          + "|(?:getDouble|getString|subseaNumber)\\(input, )\"(\\w+)\"");
      Set<String> read = new TreeSet<>();
      for (String method : methods.split(" ")) {
        Matcher body = Pattern.compile("(?s) static [\\w<>]+ " + method + "\\(.*?\\n  }\\n").matcher(source);
        assertTrue(body.find(), "No method " + method);
        Matcher field = fieldOfInput.matcher(body.group());
        while (field.find()) {
          read.add(field.group(1));
        }
      }
      assertTrue(read.size() > 3, read.toString());
      read.removeAll(ReservoirFields.of(calculation));
      assertEquals(Set.of(), read);
    }

    /**
     * The documented requests are correct input for the other reservoir calculations.
     *
     * @param request name of the file
     * @throws IOException if the file can not be read
     */
    @ParameterizedTest
    @ValueSource(strings = {"metric-coupling", "forecast", "subsea"})
    void documentedReservoirRequestHasNoUnusedField(String request) throws IOException {
      String input = Files.readString(Path.of("neqsim-process/src/test/resources/reservoir", request + ".json"));
      assertEquals(List.of(), find("run_reservoir", input));
      JsonObject validation = validate("run_reservoir", input);
      assertTrue(validation.get("valid").getAsBoolean(), validation.toString());
    }

    /** An input must match one reservoir calculation: a material balance has components and no action. */
    @Test
    void anUnknownReservoirActionIsNoMaterialBalance() {
      assertTrue(validate("run_reservoir", "{\"components\":{\"methane\":1}}").get("valid").getAsBoolean());
      JsonObject unknown = validate("run_reservoir", "{\"action\":\"vfpp\",\"components\":{\"methane\":1}}");
      assertFalse(unknown.get("valid").getAsBoolean(), unknown.toString());
    }

    /** The reply of a forecast can be edited and sent back. Its results are not read, but they are no mistake. */
    @Test
    void forecastReplyCanBeSentBack() {
      JsonObject year = JsonParser.parseString("{\"year\":2027,\"oil_Sm3d\":0}").getAsJsonObject();
      VfpTableRunner.FORECAST_RESULTS.forEach(name -> year.addProperty(name, 1));
      assertEquals(List.of(), find("run_reservoir", "{\"action\":\"productionForecast\",\"years\":[" + year + "]}"));
    }

    private static String onlyMessage(String tool, String input) {
      List<InputFieldCheck.UnusedField> unused = find(tool, input);
      assertEquals(1, unused.size(), unused.toString());
      return unused.get(0).message(tool);
    }

    /** Settings of a PVT experiment can also be given at the top level, and two of them have a second name. */
    @Test
    void acceptsEveryNameOfAPvtSetting() {
      for (String setting : List.of("\"pressures\":[200,100]", "\"pressures_bara\":[200,100]",
          "\"experimentConfig\":{\"pressures\":[200,100]}", "\"experimentConfig\":{\"pressure_bara\":[200,100]}")) {
        assertPvtAccepts("CME", setting);
      }
      for (String name : List.of("stages", "separatorConditions")) {
        String setting = "\"" + name + "\":[{\"temperature_C\":15,\"pressure_bara\":1}]";
        assertPvtAccepts("GOR", setting);
        assertPvtAccepts("GOR", "\"experimentConfig\":{" + setting + "}");
      }
      assertPvtAccepts("swellingTest", "\"injectionGas\":{\"methane\":1},\"cumulativeMolePercInjected\":[0,10]");
    }

    private static void assertPvtAccepts(String experiment, String setting) {
      String input = "{\"components\":{\"methane\":0.4,\"n-heptane\":0.6},\"temperature_C\":60,\"pressure_bara\":200,"
          + "\"experiment\":\"" + experiment + "\"," + setting + "}";
      JsonObject preflight = validate("run_pvt", input);
      assertFalse(issues(preflight, "SCHEMA_OK").isEmpty(), setting + preflight);
      JsonObject reply = JsonParser.parseString(new NeqSimTools().runPVT(input)).getAsJsonObject();
      assertEquals("success", reply.get("status").getAsString(), setting + reply);
      assertFalse(reply.toString().contains("is not used by"), setting + reply);
    }

    /**
     * Each misspelled field gave a result for a default, with the gate "passed".
     *
     * @param tool tool name
     * @param input input with a misspelled field
     * @param suggestion field that was meant
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "pvt | {'components':{'methane':0.4,'n-heptane':0.6},'experiment':'saturationPressure','temperature_c':60} | temperature_C",
        "standard | {'components':{'methane':1},'standard':'ISO6976','calculationTyp':'mass'} | calculationType",
        "sizing | {'equipmentType':'compressor','components':{'methane':1},'temperature_C':30,'pressure_bara':10,'flowRate':{'value':20000},'outletPressure_bara':40,'polytropicEff':0.85} | polytropicEfficiency",
        "reservoir | {'components':{'methane':1},'reservoirPressure_bar':350,'gasVolume_m3':1e8} | reservoirPressure_bara",
        "risk | {'events':[{'probabilityLevel':3,'consequenceLevel':4,'mitigatin':'PSV'}]} | mitigation"})
    void replyWarnsAboutAMisspelledField(String tool, String input, String suggestion) {
      NeqSimTools tools = new NeqSimTools();
      String json = input.replace('\'', '"');
      String text = switch (tool) {
      case "pvt" -> tools.runPVT(json);
      case "standard" -> tools.calculateStandard(json);
      case "reservoir" -> tools.runReservoir(json);
      case "risk" -> tools.runRiskMatrix(json);
      default -> tools.sizeEquipment(json);
      };
      JsonObject reply = JsonParser.parseString(text).getAsJsonObject();
      assertEquals("success", reply.get("status").getAsString(), text);
      assertEquals("warning", verdict(reply), text);
      assertTrue(reply.get("warnings").toString().contains("Did you mean '" + suggestion + "'?"), text);
    }

    /** These inputs work in the tool, so the preflight must not ask for components or refuse a name. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{'analysis':'emulsionViscosity','oilViscosity_cP':10,'waterViscosity_cP':0.5,'waterCut':0.3}",
        "{'analysis':'demulsifierDoseOptimization','untreatedOIW_mgL':120,'monthlySamples':[{'oiw_mgL':20,'waterVolume_m3':900}]}",
        "{'analysis':'erosion','mixtureVelocity_m_s':10,'mixtureDensity_kg_m3':150}",
        "{'analysis':'CO2Corrosion','CO2MoleFraction':0.03,'flowVelocity_m_s':3,'temperature':{'value':60,'unit':'C'},'pressure':{'value':50,'unit':'bara'}}",
        "{'analysis':'CO2Corrosion','CO2MoleFraction':0.03,'flowVelocity_m_s':3,'temperature':{'value':599.67,'unit':'R'},'pressure':{'value':725.18840395,'unit':'psia'}}",
        "{'analysis':'scalePrediction','temperature_K':353.15,'ca_mgL':4000,'cl_mgL':35000,'sulfate_mgL':500,'pCO2_bar':1,'tds_mgL':60000,'pH':6}",
        "{'analysis':'asphalteneStability','reservoirPressure_bara':260,'saturationPressure_bara':144,'density_kg_m3':607,"
            + "'SARA':{'saturates':62,'aromatics':26,'resins':9,'asphaltenes':3}}",
        "{'analysis':'erosion','model':'GERG2008','components':{'methane':1},'temperature_C':20,'pressure_bara':50,'mixtureVelocity_m_s':9}"})
    void flowAssurancePreflightAcceptsWhatTheToolAccepts(String singleQuoted) {
      String input = singleQuoted.replace('\'', '"');
      JsonObject preflight = validate("runFlowAssurance", input);
      assertTrue(preflight.get("valid").getAsBoolean(), preflight.toString());
      assertEquals("", issues(preflight, "UNKNOWN_FIELD"));
      JsonObject reply = JsonParser.parseString(new NeqSimTools().runFlowAssurance(input)).getAsJsonObject();
      assertEquals("success", reply.get("status").getAsString(), reply.toString());
      assertFalse(reply.toString().contains("is not used by"), reply.toString());
    }

    @Test
    void flowAssuranceStillNeedsAFluidWhereTheAnalysisDoes() {
      for (String analysis : List.of("hydrateRiskMap", "hydrateDose", "waxAppearance", "shutInRestart",
          "waterPhaseBoundaries")) {
        JsonObject preflight = validate("runFlowAssurance", "{\"analysis\":\"" + analysis + "\"}");
        assertTrue(issues(preflight, "SCHEMA_VIOLATION").contains("'components'"), preflight.toString());
      }
    }

    /** Without the check, both replies have the gate "passed", and the second is for 100 mg/L. */
    @Test
    void flowAssuranceReplyWarnsAndKeepsTheResult() {
      NeqSimTools tools = new NeqSimTools();
      String input = "{\"analysis\":\"demulsifierDoseOptimization\",\"%s\":300}";
      JsonObject right = JsonParser.parseString(tools.runFlowAssurance(String.format(input, "untreatedOIW_mgL")))
          .getAsJsonObject();
      JsonObject wrong = JsonParser.parseString(tools.runFlowAssurance(String.format(input, "untreatedOiw_mg_L")))
          .getAsJsonObject();
      assertEquals("passed", verdict(right), right.toString());
      assertEquals("warning", verdict(wrong), wrong.toString());
      assertTrue(wrong.get("warnings").toString().contains("Did you mean 'untreatedOIW_mgL'?"), wrong.toString());
      assertFalse(right.get("data").equals(wrong.get("data")));
    }

    /** A partial result has fields without a value. They must stay when a warning is added. */
    @Test
    void partialReplyGetsTheWarningAndKeepsItsNulls() {
      String partial = "{\"status\":\"partial\",\"data\":{\"waxAppearanceTemperature_C\":null}}";
      JsonObject reply = JsonParser.parseString(InputFieldCheck.addWarnings("run_flow_assurance",
          "{\"analysis\":\"waxAppearance\",\"waxBasi\":\"stockOil\"}", partial)).getAsJsonObject();
      assertEquals("partial", reply.get("status").getAsString());
      assertEquals("warning", verdict(reply));
      assertTrue(reply.get("warnings").toString().contains("Did you mean 'waxBasis'?"), reply.toString());
      assertTrue(reply.getAsJsonObject("data").get("waxAppearanceTemperature_C").isJsonNull());
    }

    /**
     * The runner used SRK, kelvin or bara for a name that it does not know.
     *
     * @param change part of the input with a wrong name
     * @param message expected part of the error
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"{'model':'SRKK','temperature_C':60,'pressure_bara':50} | Unsupported model",
        "{'temperature':{'value':60,'unit':'degC'},'pressure_bara':50} | Invalid temperature value or unit",
        "{'temperature_C':60,'pressure':{'value':725,'unit':'psig'}} | Invalid pressure value or unit"})
    void flowAssuranceRefusesUnknownModelsAndUnits(String change, String message) {
      String input = "{'analysis':'erosion','mixtureVelocity_m_s':9,'components':{'methane':1.0},"
          + change.substring(1);
      JsonObject reply = JsonParser.parseString(FlowAssuranceRunner.run(input.replace('\'', '"'))).getAsJsonObject();
      assertEquals("error", reply.get("status").getAsString(), reply.toString());
      assertTrue(reply.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString().contains(message),
          reply.toString());
      if (change.contains("'degC'")) {
        assertTrue(reply.get("errors").toString().contains("degC"), reply.toString());
      }
      if (change.contains("'psig'")) {
        assertTrue(reply.get("errors").toString().contains("psig"), reply.toString());
      }
    }

    /**
     * validateInput finds a misspelled field in every block that only a dynamic run reads.
     *
     * @param block extra field of the request, or of the process definition when it starts with an exclamation mark
     * @param message expected part of the warning
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "'events':[{'time_seconds':4,'unit':'PCV','property':'percentValveOpening','value':0,'ramp_seconds':10}]"
            + " | 'events[0].ramp_seconds' is not used by run_dynamic. Did you mean 'rampSeconds'?",
        "'boundarySchedule':[{'stream':'feed','time_seconds':0,'massFlow_kg_hr':9}] | 'boundarySchedule[0].massFlow_kg_hr'",
        "!'controlPhilosophy':{'loops':[{'td_second':5}]} | 'processJson.controlPhilosophy.loops[0].td_second'",
        "!'controlPhilosophy':{'loops':[{'coolerDesign':{'coolant_C':5}}]} | loops[0].coolerDesign.coolant_C'",
        "!'controlPhilosophy':{'pressureProtection':[{'vote':'ONE_OUT_OF_TWO'}]} | pressureProtection[0].vote'",
        "!'highPressureTrip':{'blowdownValv':'BDV'} | Did you mean 'blowdownValve'?",
        "!'fluid':{'pressur':50} | 'processJson.fluid.pressur'"})
    void dynamicBlocksAreChecked(String block, String message) {
      boolean inProcess = block.startsWith("!");
      String json = ("{'processJson':{'process':[]" + (inProcess ? "," + block.substring(1) : "")
          + "},'duration_seconds':60,'timeStep_seconds':1" + (inProcess ? "" : "," + block) + "}").replace('\'', '"');
      String unknown = issues(validate("run_dynamic", json), "UNKNOWN_FIELD");
      assertTrue(unknown.contains(message), unknown);
      assertEquals(1, unknown.lines().count(), unknown);
    }

    /** A dynamic run also takes the modelId of a registered model, and a correct request has no remark. */
    @Test
    void correctDynamicRequestsAreValid() {
      String request = "{\"processJson\":\"model-1\",\"duration_seconds\":60,\"timeStep_seconds\":1,"
          + "\"boundarySchedule\":{\"stream\":\"feed\",\"time_seconds\":[0,60],\"massFlow_kg_h\":[100,50]},"
          + "\"dynamicPreparation\":{\"autoSize\":true,\"vesselBasis\":\"AUTO\"}}";
      JsonObject reply = validate("run_dynamic", request);
      assertTrue(reply.get("valid").getAsBoolean(), reply.toString());
      assertEquals("", issues(reply, "UNKNOWN_FIELD"));
      assertFalse(issues(reply, "SCHEMA_OK").isEmpty(), reply.toString());
    }

    /** A tool with an incomplete schema would get false warnings. */
    @Test
    void leavesOutInputThatItCanNotJudge() {
      assertEquals(List.of(), find("compare_processes", "{\"anything\":1}"));
      String message = issues(validate("compare_processes", "{\"components\":{\"methane\":1.0},\"anything\":1}"),
          "SCHEMA_OK");
      assertTrue(message.isEmpty() || message.contains("were not checked"), message);
    }

    @Test
    void validateInputFindsUnknownToolsLimitsAndComponents() {
      JsonObject tool = validate("runPipelin", "{\"components\":{\"methane\":1.0}}");
      assertFalse(tool.get("valid").getAsBoolean());
      assertTrue(issues(tool, "UNKNOWN_TOOL").contains("runPipeline"), tool.toString());

      String table = "{\"components\":{\"methane\":1.0},\"sweep\":\"temperature\",\"sweepFrom\":0,\"sweepTo\":9,"
          + "\"fixedPressure\":50,\"points\":%s}";
      assertTrue(
          issues(validate("getPropertyTable", String.format(table, 0)), "SCHEMA_VIOLATION").contains("at least 2"));
      assertTrue(issues(validate("getPropertyTable", String.format(table, 100000)), "SCHEMA_VIOLATION")
          .contains("at most 200"));
      assertTrue(validate("getPropertyTable", String.format(table, 200)).get("valid").getAsBoolean());

      JsonObject names = validate("runPipeline",
          "{\"components\":{\"metane\":0.9,\"ethane\":\"much\"},\"pipe\":{\"length_m\":1}}");
      assertTrue(issues(names, "UNKNOWN_COMPONENT").contains("methane"), names.toString());
      assertTrue(issues(names, "SCHEMA_VIOLATION").contains("$.components.ethane"), names.toString());
    }

    @Test
    void validateInputAsksForTheConditionsOfTheFlashType() {
      String flash = "{\"components\":{\"methane\":1.0},\"flashType\":\"%s\",\"%s\":{\"value\":50}}";
      assertTrue(issues(validate("runFlash", String.format(flash, "TP", "temperature")), "MISSING_CONDITION")
          .contains("'pressure'"));
      assertTrue(issues(validate("runFlash", String.format(flash, "dewPointP", "pressure")), "MISSING_CONDITION")
          .contains("'temperature'"));
      assertEquals("",
          issues(validate("runFlash", String.format(flash, "dewPointT", "pressure")), "MISSING_CONDITION"));
    }

    /** The reply of the tool must carry the warning, because many callers never use validateInput. */
    @Test
    void toolReplyWarnsAndKeepsTheResult() {
      NeqSimTools tools = new NeqSimTools();
      JsonObject wrong = JsonParser.parseString(tools.runRelief(String.format(RELIEF, "overpressure")))
          .getAsJsonObject();
      JsonObject right = JsonParser.parseString(tools.runRelief(String.format(RELIEF, "overpressureFraction")))
          .getAsJsonObject();
      assertEquals("warning", verdict(wrong), wrong.toString());
      assertTrue(wrong.get("warnings").toString().contains("Did you mean 'overpressureFraction'?"));
      assertEquals(906.07, wrong.getAsJsonObject("sizing").get("requiredArea_mm2").getAsDouble(), 0.01);
      assertEquals("passed", verdict(right), right.toString());
      assertEquals(995.0, right.getAsJsonObject("sizing").get("requiredArea_mm2").getAsDouble(), 0.01);
    }

    /** Without the check, the study runs with 1000 m pipe or without a pressure limit, and the gate says passed. */
    @ParameterizedTest
    @CsvSource({"designPressure_bara,designPressure_bar", "length_m,length_", "flowRate_kg_hr,flowRat_kg_hr"})
    void waterHammerReplyWarnsAndTheExampleIsClean(String field, String misspelled) {
      NeqSimTools tools = new NeqSimTools();
      String example = ExampleCatalog.waterHammerValveClosure();
      JsonObject right = JsonParser.parseString(tools.runWaterHammer(example)).getAsJsonObject();
      assertEquals("passed", verdict(right), right.toString());
      JsonObject wrong = JsonParser
          .parseString(tools.runWaterHammer(example.replace("\"" + field + "\"", "\"" + misspelled + "\"")))
          .getAsJsonObject();
      assertEquals("success", wrong.get("status").getAsString());
      assertEquals("warning", verdict(wrong), wrong.get("qualityGate").toString());
      assertTrue(wrong.get("warnings").toString().contains("Did you mean '" + field + "'?"),
          wrong.get("warnings").toString());
    }

    /** The study names a wrong event field itself, so the reply must not say it twice. */
    @Test
    void waterHammerEventFieldIsReportedOnce() {
      String input = ExampleCatalog.waterHammerValveClosure().replace("\"startOpening\"", "\"startOpenin\"");
      JsonObject reply = JsonParser.parseString(new NeqSimTools().runWaterHammer(input)).getAsJsonObject();
      assertEquals("warning", verdict(reply), reply.get("qualityGate").toString());
      assertEquals(1, reply.getAsJsonArray("warnings").size(), reply.get("warnings").toString());
    }

    @Test
    void waterHammerRouteWithoutPipePassesPreflight() {
      String flow = "{\"flowRate\":{\"value\":1,\"unit\":\"kg/hr\"}";
      String route = ",\"stidRoute\":{\"segments\":[{\"segmentId\":\"S1\",\"length_m\":120,\"sourceRef\":\"x\"}]}}";
      JsonObject withRoute = validate("run_water_hammer", flow + route);
      assertTrue(withRoute.get("valid").getAsBoolean(), withRoute.toString());
      assertEquals("", issues(withRoute, "UNKNOWN_FIELD"));
      assertFalse(validate("run_water_hammer", flow + "}").get("valid").getAsBoolean());
    }

    @ParameterizedTest
    @CsvSource({"pitzerQualification,auto,true", "pitzerQualification,legacy,true",
        "pitzerQualification,phreeqc-na-k-cl,true", "pitzerQualification,phreeqc-co2-na2so4,true",
        "pitzerQualification,phreeqc-catalog,true", "pitzerQualification,phreeqc-scale-sulfate,false",
        "pitzerQualification,phreeqc-ca-mg-cl-so4,false", "electrolyteScaleEquilibrium,phreeqc-catalog,true",
        "electrolyteScaleEquilibrium,phreeqc-ca-mg-cl-so4,true",
        "electrolyteMultiScaleEquilibrium,phreeqc-scale-sulfate,true",
        "electrolyteScaleEquilibrium,phreeqc-na-k-cl,false",
        "electrolyteMultiScaleEquilibrium,phreeqc-co2-na2so4,false", "electrolyteScaleEquilibrium,legacy,false",
        "pitzerQualification,unknown,false"})
    void chemistryDatasetDependsOnAnalysis(String analysis, String dataset, boolean expectedValid) {
      String input = "{\"analysis\":\"" + analysis + "\",\"dataset\":\"" + dataset
          + "\",\"temperature_K\":298.15,\"pressure_bara\":1.01325,"
          + "\"components\":{\"water\":55.508,\"Na+\":0.5,\"K+\":0.5,\"Cl-\":1.0},\"mineral\":\"NaCl\"}";
      JsonObject result = validate("run_chemistry", input);
      assertEquals(expectedValid, result.get("valid").getAsBoolean(), result.toString());
      if (!expectedValid) {
        assertTrue(issues(result, "SCHEMA_VIOLATION").contains("$.dataset"), result.toString());
      }
    }

    @Test
    void qualificationPreflightAgreesWithRunner() {
      String input = "{\"analysis\":\"pitzerQualification\",\"temperature_K\":298.15,"
          + "\"pressure_bara\":1.01325,\"dataset\":\"phreeqc-na-k-cl\","
          + "\"validationTarget\":\"AQUEOUS_ACTIVITY_COEFFICIENTS\","
          + "\"components\":{\"water\":55.508,\"Na+\":0.5,\"K+\":0.5,\"Cl-\":1.0}}";
      JsonObject preflight = validate("run_chemistry", input);
      assertTrue(preflight.get("valid").getAsBoolean(), preflight.toString());
      JsonObject data = JsonParser.parseString(new NeqSimTools().runChemistry(input)).getAsJsonObject()
          .getAsJsonObject("data");
      assertEquals("ACCEPTED", data.get("decision").getAsString());
      assertTrue(data.get("publicationReady").getAsBoolean());
    }

    @Test
    void chemistryReplyWarnsAndAcceptsBothNames() {
      NeqSimTools tools = new NeqSimTools();
      String water = "{\"analysis\":\"electrolyteScale\",\"temperature_C\":80,\"pressure_bara\":100,"
          + "\"calcium_mgL\":4000,\"%s\":500,\"na_mgL\":20000,\"cl_mgL\":35000}";
      JsonObject right = JsonParser.parseString(tools.runChemistry(String.format(water, "sulphate_mgL")))
          .getAsJsonObject();
      assertEquals("passed", verdict(right), right.toString());
      JsonObject wrong = JsonParser.parseString(tools.runChemistry(String.format(water, "so4_mg"))).getAsJsonObject();
      assertEquals("warning", verdict(wrong), wrong.toString());
      assertTrue(wrong.get("warnings").toString().contains("Did you mean 'so4_mgL'?"), wrong.toString());
    }

    @Test
    void pipelineReplyWarnsOnceForEachField() {
      JsonObject reply = JsonParser
          .parseString(new NeqSimTools().runPipeline(
              GAS + "\"flow\":{\"value\":2e5},\"pipe\":{\"diameter_m\":0.4,\"length_m\":5e3,\"roughnes_m\":1e-5}}"))
          .getAsJsonObject();
      assertEquals("warning", verdict(reply), reply.toString());
      JsonArray warnings = reply.getAsJsonArray("warnings");
      int roughness = 0;
      int flow = 0;
      for (JsonElement warning : warnings) {
        roughness += warning.getAsString().contains("Did you mean 'roughness_m'?") ? 1 : 0;
        flow += warning.getAsString().contains("Did you mean 'flowRate'?") ? 1 : 0;
      }
      assertEquals(1, roughness, warnings.toString());
      assertEquals(1, flow, warnings.toString());
    }

    private static String verdict(JsonObject reply) {
      return reply.getAsJsonObject("qualityGate").get("verdict").getAsString();
    }

    @Test
    void addWarningsLeavesErrorsWorseGatesAndGoodInputAlone() {
      String success = "{\"status\":\"success\"}";
      String error = "{\"status\":\"error\"}";
      assertSame(success, InputFieldCheck.addWarnings("run_lopa", "{\"scenario\":\"a\"}", success));
      assertSame(error, InputFieldCheck.addWarnings("run_lopa", "{\"scenari\":\"a\"}", error));
      assertSame(error, InputFieldCheck.addWarnings("run_lopa", "not json {", error));
      assertSame(error, InputFieldCheck.addWarnings("run_lopa", null, error));
      assertSame(error, InputFieldCheck.addWarnings("run_lopa", "[1]", error));
      String failed = "{\"status\":\"success\",\"qualityGate\":{\"verdict\":\"failed\"}}";
      JsonObject reply = JsonParser.parseString(InputFieldCheck.addWarnings("run_lopa", "{\"scenari\":\"a\"}", failed))
          .getAsJsonObject();
      assertEquals("failed", verdict(reply));
      assertEquals(1, reply.getAsJsonArray("warnings").size());
    }

    /**
     * Checks one keyword on both sides of its limit.
     *
     * @param schema schema with single quotes
     * @param instance instance with single quotes
     * @param violations expected number of violations
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"{'minimum':2} | 2 | 0", "{'minimum':2} | 1.99 | 1", "{'maximum':2} | 2 | 0",
        "{'maximum':2} | 3 | 1", "{'exclusiveMinimum':0} | 0 | 1", "{'exclusiveMinimum':0} | 1e-9 | 0",
        "{'exclusiveMaximum':1} | 1 | 1", "{'exclusiveMaximum':1} | 0.5 | 0", "{'minimum':2} | 'text' | 0",
        "{'maxItems':2} | [1,2] | 0", "{'maxItems':2} | [1,2,3] | 1",
        "{'additionalProperties':{'type':'number'}} | {'a':1,'b':'much'} | 1",
        "{'properties':{'a':{}},'additionalProperties':false} | {'a':1,'b':2} | 1",
        "{'properties':{'a':{}},'additionalProperties':true} | {'a':1,'b':2} | 0",
        "{'properties':{'a':{}}} | {'a':1,'b':2} | 0"})
    void checksLimitsAndUnlistedFields(String schema, String instance, int violations) {
      List<String> found = new ArrayList<>();
      SchemaChecker.check(JsonParser.parseString(schema.replace('\'', '"')),
          JsonParser.parseString(instance.replace('\'', '"')), "$", found);
      assertEquals(violations, found.size(), found.toString());
    }
  }
}
