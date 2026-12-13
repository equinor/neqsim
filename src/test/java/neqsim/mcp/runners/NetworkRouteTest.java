package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.catalog.SchemaCatalog;

/**
 * Check network discovery and reporting through the process entry point.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class NetworkRouteTest {
  /** Reject an incomplete topology before starting the hydraulic solve. */
  @Test
  void validateEmptyNetwork() {
    String result = Validator.validate("{'fluid':{},'nodes':[],'elements':[]}");
    assertTrue(result.contains("INVALID_WELL_NETWORK"), result);
  }

  /** Run every network example through the server's public runner. */
  @Test
  void networkExamples() {
    for (String kind : new String[] {"input", "output"}) {
      assertTrue(
          JsonParser.parseString(SchemaCatalog.getSchema("well_network", kind)).getAsJsonObject().has("properties"));
    }
    for (String name : new String[] {"two-wells", "tieback", "loop"}) {
      String json = ExampleCatalog.getExample("well-network", name);
      JsonObject validation = JsonParser.parseString(Validator.validate(json)).getAsJsonObject();
      assertTrue(validation.get("valid").getAsBoolean(), validation.toString());
      JsonObject result = JsonParser.parseString(ProcessRunner.validateAndRun(json)).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), result.toString());
      assertTrue(result.get("totalWellRate_kg_s").getAsDouble() > 0);
      JsonObject line = result.getAsJsonArray("elements").get(0).getAsJsonObject();
      double velocity = line.get("velocity_m_s").getAsDouble();
      assertTrue(velocity > 0 && velocity < 200, line.toString());
      assertEquals(line.get("flow_kg_s").getAsDouble(),
          velocity * Math.PI * 0.01 * line.get("mixtureDensity_kg_m3").getAsDouble(), 1.0e-7);
    }
  }
}
