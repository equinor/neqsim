package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.mcp.runners.StreamingRunner;
import neqsim.mcp.runners.Validator;

/**
 * Tests well-network integration with MCP runners.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class WellNetworkMcpTest {
  /** Warns about the cost of a thermal network without rejecting it. */
  @Test
  void validatesThermalNetworkCost() {
    JsonObject network = definition();
    JsonObject settings = network.getAsJsonObject("settings");
    settings.addProperty("thermal", true);
    settings.addProperty("timeout_ms", 1);
    JsonObject validation = JsonParser.parseString(Validator.validate(network.toString())).getAsJsonObject();
    assertTrue(validation.get("valid").getAsBoolean(), validation::toString);
    assertTrue(validation.get("issues").toString().contains("THERMAL_NETWORK_COST"));
  }

  /**
   * Creates the two-well network used by the streaming regression.
   *
   * @return network definition
   */
  private JsonObject definition() {
    String json = "{'name':'two well template','fluid':{'model':'SRK','temperature_C':80.0,'pressure_bara':250.0,"
        + "'components':{'methane':0.45,'propane':0.10,'n-heptane':0.20,'nC10':0.25}},"
        + "'settings':{'tolerance_Pa':10.0,'maxIterations':60},'nodes':["
        + "{'name':'W1_res','type':'source','pressure_bara':260.0,'elevation_m':-2850.0},"
        + "{'name':'W1_bh','type':'junction','elevation_m':-2850.0},"
        + "{'name':'W1_wh','type':'junction','elevation_m':-350.0},"
        + "{'name':'W2_res','type':'source','pressure_bara':250.0,'elevation_m':-2850.0},"
        + "{'name':'W2_bh','type':'junction','elevation_m':-2850.0},"
        + "{'name':'W2_wh','type':'junction','elevation_m':-350.0},"
        + "{'name':'template','type':'junction','elevation_m':-350.0},"
        + "{'name':'riser base','type':'junction','elevation_m':-345.0},"
        + "{'name':'host','type':'sink','pressure_bara':30.0,'elevation_m':25.0}],'elements':["
        + "{'name':'W1_ipr','type':'wellIPR','from':'W1_res','to':'W1_bh','productivityIndex_kg_s_bar':1.2},"
        + "{'name':'W1_tubing','type':'tubing','from':'W1_bh','to':'W1_wh','length_m':2800.0,'diameter_m':0.124,"
        + "'inclination_deg':63.0},{'name':'W1_choke','type':'choke','from':'W1_wh','to':'template','kv':120.0},"
        + "{'name':'W2_ipr','type':'wellIPR','from':'W2_res','to':'W2_bh','productivityIndex_kg_s_bar':0.6},"
        + "{'name':'W2_tubing','type':'tubing','from':'W2_bh','to':'W2_wh','length_m':2800.0,'diameter_m':0.124,"
        + "'inclination_deg':63.0},"
        + "{'name':'W2_choke','type':'choke','from':'W2_wh','to':'template','kv':120.0,'opening_percent':100.0},"
        + "{'name':'flowline','type':'pipe','from':'template','to':'riser base','length_m':8000.0,"
        + "'diameter_m':0.2032,'hydraulicModel':'DARCY_WEISBACH'},"
        + "{'name':'riser','type':'pipe','from':'riser base','to':'host','length_m':500.0,'diameter_m':0.2032,"
        + "'hydraulicModel':'DARCY_WEISBACH'}]}";
    return JsonParser.parseString(json).getAsJsonObject();
  }

  /**
   * Exercises submission, polling and cooperative cancellation.
   *
   * @throws InterruptedException if polling is interrupted
   */
  @Test
  void networkWorker() throws InterruptedException {
    JsonObject request = new JsonObject();
    request.addProperty("action", "startWellNetwork");
    JsonObject network = definition();
    request.add("network", network);
    JsonObject started = JsonParser.parseString(StreamingRunner.run(request.toString())).getAsJsonObject();
    JsonObject poll = new JsonObject();
    poll.addProperty("action", "pollResults");
    poll.add("operationId", started.get("operationId"));
    for (int i = 0; i < 600; i++) {
      JsonObject result = JsonParser.parseString(StreamingRunner.run(poll.toString())).getAsJsonObject();
      if (result.get("newResultCount").getAsInt() > 0) {
        assertTrue(result.get("iterationChecks").getAsInt() > 0);
        assertTrue(result.getAsJsonArray("newResults").get(0).getAsJsonObject().get("converged").getAsBoolean(),
            result::toString);
        String cancelled = WellNetworkJsonSolver.solveWithProgress(network.toString(), () -> true);
        assertTrue(cancelled.contains("cancelled"), cancelled);
        return;
      }
      Thread.sleep(50);
    }
    org.junit.jupiter.api.Assertions.fail("Network result was not published");
  }

  /** Reuses an exported thermal-network arrival in the MCP process runner. */
  @Test
  void exportThermalSinkToProcessRunner() {
    String input = "{'exportArrivals':true,'fluid':{'components':{'methane':1}},"
        + "'nodes':[{'name':'well','type':'source','pressure_bara':65,'temperature_C':45},"
        + "{'name':'T','type':'template'},{'name':'host','type':'sink','pressure_bara':60}],"
        + "'elements':[{'name':'a','type':'pipe','from':'well','to':'T','length_m':2000,'diameter_m':0.15},"
        + "{'name':'b','type':'pipe','from':'T','to':'host','length_m':2000,'diameter_m':0.15,'hydrate_C':12}]}";
    JsonObject result = JsonParser.parseString(WellNetworkJsonSolver.solve(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    JsonObject host = result.getAsJsonArray("nodes").asList().stream().map(e -> e.getAsJsonObject())
        .filter(node -> "host".equals(node.get("name").getAsString())).findFirst().get();
    JsonObject topside = JsonParser.parseString(ProcessRunner.run(host.getAsJsonObject("arrivalProcess").toString()))
        .getAsJsonObject();
    assertEquals("success", topside.get("status").getAsString(), topside::toString);
  }
}
