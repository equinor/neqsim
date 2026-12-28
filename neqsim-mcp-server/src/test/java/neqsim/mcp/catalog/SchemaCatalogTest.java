package neqsim.mcp.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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
}
