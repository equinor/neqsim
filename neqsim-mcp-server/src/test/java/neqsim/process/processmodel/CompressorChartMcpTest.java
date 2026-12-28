package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.process.equipment.compressor.Compressor;

/**
 * Tests compressor chart handling through the MCP process runner.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CompressorChartMcpTest {
  /**
   * Builds a process definition with a compressor chart.
   *
   * @param chart chart definition
   * @param solveSpeed whether to solve compressor speed
   * @return process definition
   */
  private static String chartProcess(String chart, boolean solveSpeed) {
    return "{\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":40.0,"
        + "\"components\":{\"methane\":0.95,\"ethane\":0.05}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[5000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Compressor\",\"name\":\"K1\",\"inlet\":\"feed\",\"properties\":{"
        + "\"outletPressure\":[60,\"bara\"],\"polytropicEfficiency\":0.8,\"solveSpeed\":" + solveSpeed
        + ",\"compressorChart\":" + chart + "}}]}";
  }

  /** Verifies that a generated chart survives an MCP export and replay. */
  @Test
  void generatedScreeningChartSurvivesMcpExportAndReplay() {
    String chart = "{\"generate\":{\"ratedSpeed\":9000,\"designPoint\":\"operating\","
        + "\"numberOfSpeeds\":7,\"option\":\"normal curves\"}}";
    JsonObject response = JsonParser.parseString(ProcessRunner.run(chartProcess(chart, true))).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), () -> response.toString());
    JsonObject definition = response.getAsJsonObject("processDefinition");
    JsonObject map = definition.getAsJsonArray("process").get(1).getAsJsonObject().getAsJsonObject("properties")
        .getAsJsonObject("compressorChart");
    assertTrue(map.get("useCompressorChart").getAsBoolean());
    assertFalse(map.has("generate"));
    assertEquals(7, map.getAsJsonArray("speeds").size());
    assertEquals(6750.0, map.getAsJsonArray("speeds").get(0).getAsDouble(), 1e-6);
    assertEquals(9450.0, map.getAsJsonArray("speeds").get(6).getAsDouble(), 1e-6);
    SimulationResult replay = ProcessSystem.fromJsonAndRun(definition.toString());
    assertTrue(replay.isSuccess(), replay.getErrors().toString());
    Compressor compressor = (Compressor) replay.getProcessSystem().getUnit("K1");
    assertTrue(compressor.isSpeedSolveConverged());
    assertEquals(60.0, compressor.getOutletStream().getPressure("bara"), 0.001);
  }

  /** Rejects a generated chart outside machine limits through MCP. */
  @Test
  void mcpRejectsGenerationOutsideMachineLimits() {
    String input = chartProcess("{\"generate\":{\"ratedSpeed\":9000}}", true).replace("\"solveSpeed\"",
        "\"maximumSpeed\":8000,\"solveSpeed\"");
    JsonObject response = JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
    assertEquals("error", response.get("status").getAsString());
    JsonObject error = response.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("INVALID_COMPRESSOR_CHART", error.get("code").getAsString());
    assertEquals("K1", error.get("unit").getAsString());
  }
}
