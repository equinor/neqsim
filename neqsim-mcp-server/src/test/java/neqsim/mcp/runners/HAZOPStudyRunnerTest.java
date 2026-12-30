package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.catalog.SchemaCatalog;

/**
 * Tests for {@link HAZOPStudyRunner}.
 */
class HAZOPStudyRunnerTest {

  /**
   * Verifies that the catalog example produces simulation-backed HAZOP rows.
   */
  @Test
  void testCatalogExampleCreatesHazopRowsAndSimulationEvidence() {
    String result = HAZOPStudyRunner.run(ExampleCatalog.getExample("safety", "hazop-study"));
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", obj.get("status").getAsString());
    JsonObject summary = obj.getAsJsonObject("summary");
    assertTrue(summary.get("hazopRowCount").getAsInt() >= 2);
    assertTrue(summary.get("simulatedCount").getAsInt() >= 1);
    assertTrue(summary.get("notSimulatedCount").getAsInt() >= 1);
    assertEquals("warning", obj.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(obj.getAsJsonArray("hazopRows").size() >= 2);
    assertTrue(obj.getAsJsonArray("scenarioResults").size() >= 2);
    assertTrue(obj.getAsJsonObject("qualityGates").get("humanReviewRequired").getAsBoolean());
    assertTrue(obj.get("reportMarkdown").getAsString().contains("Simulation-backed HAZOP"));
    assertNotNull(obj.get("barrierRegisterHandoff"));
  }

  /**
   * Verifies the compact top-level process input form.
   */
  @Test
  void testTopLevelProcessInputRuns() {
    String json = "{\"studyId\":\"HAZOP-SIMPLE\"," + "\"runSimulations\":false,"
        + "\"failureModes\":[\"BLOCKED_OUTLET\"],"
        + "\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":50.0,"
        + "\"mixingRule\":\"classic\",\"components\":{\"methane\":0.85," + "\"ethane\":0.10,\"propane\":0.05}},"
        + "\"process\":[{\"type\":\"Stream\",\"name\":\"feed\"," + "\"properties\":{\"flowRate\":[10000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"HP Sep\",\"inlet\":\"feed\"}]}";
    JsonObject obj = JsonParser.parseString(HAZOPStudyRunner.run(json)).getAsJsonObject();

    assertEquals("success", obj.get("status").getAsString());
    assertTrue(obj.getAsJsonObject("summary").get("hazopRowCount").getAsInt() >= 1);
    assertEquals(0, obj.getAsJsonObject("summary").get("simulationRunCount").getAsInt());
  }

  /** Plant of NeqSim-Colab issue 710. */
  private static final String PLANT = "{'studyId':'TEST','runSimulations':true,"
      + "'failureModes':['COMPRESSOR_TRIP','BLOCKED_OUTLET','VALVE_STUCK_CLOSED','COOLING_LOSS'],"
      + "'processDefinition':{'fluid':{'model':'SRK','temperature':308.15,'pressure':60.0,'mixingRule':'classic',"
      + "'components':{'methane':0.85,'ethane':0.06,'propane':0.04,'n-heptane':0.05}},'process':["
      + "{'type':'Stream','name':'feed','properties':{'flowRate':[80000.0,'kg/hr']}},"
      + "{'type':'ThrottlingValve','name':'Inlet valve','inlet':'feed','properties':{'outletPressure':[30.0,'bara']}},"
      + "{'type':'Separator','name':'Separator','inlet':'Inlet valve.outlet'},"
      + "{'type':'Compressor','name':'Compressor 1','inlet':'Separator.gasOut',"
      + "'properties':{'outletPressure':[80.0,'bara'],'polytropicEfficiency':0.78}},"
      + "{'type':'Cooler','name':'Aftercooler','inlet':'Compressor 1.outlet',"
      + "'properties':{'outletTemperature':[35.0,'C']}},"
      + "{'type':'Compressor','name':'Compressor 2','inlet':'Aftercooler.outlet',"
      + "'properties':{'outletPressure':[180.0,'bara'],'polytropicEfficiency':0.78}}]}}";

  /**
   * Runs a study.
   *
   * @param json input with single quotes
   * @return parsed response
   */
  private static JsonObject run(String json) {
    return JsonParser.parseString(HAZOPStudyRunner.run(json.replace('\'', '"'))).getAsJsonObject();
  }

  /** Only loss of cooling changes a steady model, and its row gives the temperature after the next compressor. */
  @Test
  void failuresThatAreNotCalculatedAreNotReportedAsSuccess() {
    JsonObject result = run(PLANT);

    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    for (com.google.gson.JsonElement element : result.getAsJsonArray("hazopRows")) {
      JsonObject row = element.getAsJsonObject();
      String status = row.getAsJsonObject("simulation").get("status").getAsString();
      if ("COOLING_LOSS".equals(row.get("failureMode").getAsString())) {
        assertEquals("success", status);
        assertEquals("MORE", row.get("guideWord").getAsString());
        assertEquals("TEMPERATURE", row.get("parameter").getAsString());
        String consequence = row.get("consequence").getAsString();
        assertTrue(consequence.contains("Compressor 2 outlet temperature rises from 109"), consequence);
        assertTrue(consequence.contains("to 197"), consequence);
      } else {
        assertTrue("not_simulated".equals(status) || "no_effect".equals(status), row.toString());
        assertTrue(row.getAsJsonObject("simulation").has("reason"));
      }
    }
    String blocked = result.getAsJsonArray("hazopRows").toString();
    assertTrue(blocked.contains("can rise to 60"), blocked);
  }

  /** Mistyped names must not run all failure modes or give an empty worksheet. */
  @Test
  void unknownNamesAreErrors() {
    JsonObject mode = run(PLANT.replace("'COMPRESSOR_TRIP'", "'COMPRESOR_TRIP'"));
    assertEquals("error", mode.get("status").getAsString());
    assertTrue(mode.get("message").getAsString().contains("COMPRESSOR_TRIP"));

    JsonObject unit = run(
        PLANT.replace("{'studyId'", "{'nodes':[{'nodeId':'N1','equipment':['Seperator']}],'studyId'"));
    assertEquals("error", unit.get("status").getAsString());
    assertTrue(unit.get("message").getAsString().contains("Separator"));
  }

  /**
   * Verifies that invalid input returns an error envelope.
   */
  @Test
  void testInvalidInputReturnsError() {
    JsonObject obj = JsonParser.parseString(HAZOPStudyRunner.run("not-json")).getAsJsonObject();

    assertEquals("error", obj.get("status").getAsString());
  }

  /**
   * Verifies that schemas and examples are discoverable through catalogs.
   */
  @Test
  void testCatalogDiscovery() {
    assertTrue(ExampleCatalog.getExampleNames("safety").contains("hazop-study"));
    assertNotNull(ExampleCatalog.getExample("safety", "hazop-study"));
    assertTrue(SchemaCatalog.getToolNames().contains("run_hazop"));
    assertNotNull(SchemaCatalog.getSchema("run_hazop", "input"));
    assertNotNull(SchemaCatalog.getSchema("run_hazop", "output"));
  }
}
