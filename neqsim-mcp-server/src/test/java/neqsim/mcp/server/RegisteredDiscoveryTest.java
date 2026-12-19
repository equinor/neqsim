package neqsim.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.runners.ModelRegistry;

/**
 * Check the actual tool entry points so converting a handle to raw JSON cannot silently bypass reuse.
 */
class RegisteredDiscoveryTest {
  /** Preserve unavailable oil fields in the standardized tool response. */
  @Test
  void preservesUnavailableBubblePoint() {
    String response = NeqSimTools.standardizeResponse("characterizeFluid",
        "{\"status\":\"success\",\"before\":{\"pbBara\":null,\"gor\":null}}", "general");
    JsonObject before = JsonParser.parseString(response).getAsJsonObject().getAsJsonObject("before");
    assertTrue(before.get("pbBara").isJsonNull());
    assertTrue(before.get("gor").isJsonNull());
  }

  /** Discover the two outlet addresses and read them without rebuilding the separator model. */
  @Test
  void discoveryAndReadsReuseTheSameRegisteredSolve() {
    NeqSimTools tools = new NeqSimTools();
    JsonObject input = new JsonObject();
    input.addProperty("action", "register");
    input.addProperty("processJson", ExampleCatalog.processSimpleSeparation());
    JsonObject registered = JsonParser.parseString(tools.manageModel(input.toString())).getAsJsonObject();
    String id = registered.get("modelId").getAsString();
    try {
      assertTrue(tools.listSimulationUnits(id).contains("HP Sep"));
      assertEquals(0, ModelRegistry.solvedHits(id));
      String inventory = tools.listUnitVariables(id, "HP Sep");
      assertTrue(inventory.contains("HP Sep.gasOutStream.pressure"));
      assertTrue(inventory.contains("HP Sep.liquidOutStream.flowRate"));
      assertEquals(1, ModelRegistry.solvedHits(id));
      String batch = "[{\"address\":\"HP Sep.gasOutStream.pressure\"},"
          + "{\"address\":\"HP Sep.liquidOutStream.flowRate\",\"unit\":\"kg/hr\"}]";
      JsonObject result = JsonParser.parseString(tools.getSimulationVariable(id, batch, "bara")).getAsJsonObject();
      assertEquals(0, result.getAsJsonObject("data").get("failedCount").getAsInt());
      assertEquals(2, ModelRegistry.solvedHits(id));
    } finally {
      JsonObject delete = new JsonObject();
      delete.addProperty("action", "delete");
      delete.addProperty("modelId", id);
      tools.manageModel(delete.toString());
    }
  }
}
