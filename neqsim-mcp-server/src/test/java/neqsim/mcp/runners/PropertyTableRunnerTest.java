package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for the PropertyTableRunner.
 */
class PropertyTableRunnerTest {

  @Test
  void testTemperatureSweep() {
    String json = "{" + "\"model\": \"SRK\","
        + "\"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}," + "\"sweep\": \"temperature\","
        + "\"sweepFrom\": {\"value\": -20.0, \"unit\": \"C\"}," + "\"sweepTo\": {\"value\": 60.0, \"unit\": \"C\"},"
        + "\"points\": 10," + "\"fixedPressure\": {\"value\": 50.0, \"unit\": \"bara\"},"
        + "\"properties\": [\"density\", \"viscosity\", \"Cp\", \"Z\"]" + "}";

    String result = PropertyTableRunner.run(json);
    assertNotNull(result);

    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue(obj.has("status"));
    assertTrue("success".equals(obj.get("status").getAsString()), "Expected success but got: " + result);
    assertTrue(obj.has("table"));
    assertTrue(obj.has("apiVersion"));
    assertTrue(obj.has("tool"));
    assertTrue(obj.has("data"));
    assertTrue(obj.has("validation"));
    assertTrue(obj.has("qualityGate"));
    assertTrue(obj.has("warnings"));
    assertTrue(obj.getAsJsonArray("table").size() > 0, "Table should have data points");
    assertTrue(obj.has("provenance"), "Response should include provenance metadata");

    // Check provenance has required fields
    JsonObject provenance = obj.getAsJsonObject("provenance");
    assertTrue(provenance.has("thermodynamicModel"));
    assertTrue(provenance.has("benchmarkTrustLevel"));
    assertTrue(provenance.has("calculationType"));
    assertTrue(provenance.has("assumptions"));
    assertTrue(provenance.has("limitations"));
  }

  @Test
  void testPressureSweep() {
    String json = "{" + "\"model\": \"PR\"," + "\"components\": {\"methane\": 0.90, \"CO2\": 0.10},"
        + "\"sweep\": \"pressure\"," + "\"sweepFrom\": {\"value\": 10.0, \"unit\": \"bara\"},"
        + "\"sweepTo\": {\"value\": 100.0, \"unit\": \"bara\"}," + "\"points\": 5,"
        + "\"fixedTemperature\": {\"value\": 25.0, \"unit\": \"C\"}" + "}";

    String result = PropertyTableRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue("success".equals(obj.get("status").getAsString()), "Expected success but got: " + result);
    assertTrue(obj.getAsJsonArray("table").size() == 5);
  }

  @Test
  void testMissingComponents() {
    String json = "{\"sweep\": \"temperature\"}";
    String result = PropertyTableRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue("error".equals(obj.get("status").getAsString()));
    assertTrue(obj.get("code").getAsString().contains("MISSING"));
    assertTrue(obj.has("apiVersion"));
    assertTrue(obj.has("validation"));
    assertTrue(obj.has("qualityGate"));
  }

  @Test
  void testNullInput() {
    String result = PropertyTableRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue("error".equals(obj.get("status").getAsString()));
  }

  /**
   * The reply tells which component PC-SAFT has no parameters for, and warns when association is left out.
   */
  @Test
  void pcSaftLimitsAreReported() {
    String request = "{\"model\":\"PCSAFT\",\"sweep\":\"pressure\",\"points\":2,\"fixedTemperature\":298.15,"
        + "\"sweepFrom\":10,\"sweepTo\":20,\"properties\":[\"density\"],\"components\":";
    JsonObject missing = JsonParser.parseString(PropertyTableRunner.run(request + "{\"n-hexane\":0.9,\"cumene\":0.1}}"))
        .getAsJsonObject();
    assertEquals(0, missing.get("pointsConverged").getAsInt());
    assertTrue(missing.getAsJsonArray("warnings").toString().contains("cumene"));
    JsonObject wet = JsonParser.parseString(PropertyTableRunner.run(request + "{\"methane\":0.9,\"methanol\":0.1}}"))
        .getAsJsonObject();
    assertEquals("warning", wet.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(wet.getAsJsonArray("warnings").toString().contains("methanol"));
  }

  /** One warning covers the whole table and gives the number of points and the largest difference. */
  @Test
  void poorDensityOfDenseCo2IsReportedOnce() {
    String request = "\"sweep\":\"pressure\",\"points\":4,\"fixedTemperature\":298.15,\"sweepFrom\":20,"
        + "\"sweepTo\":200,\"properties\":[\"density\"],\"components\":{\"CO2\":1.0}}";
    JsonObject table = JsonParser.parseString(PropertyTableRunner.run("{\"model\":\"SRK\"," + request))
        .getAsJsonObject();
    assertEquals("warning", table.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(1, table.getAsJsonArray("warnings").size());
    String warning = table.getAsJsonArray("warnings").get(0).getAsString();
    assertTrue(warning.startsWith("3 of 4 points") && warning.contains("80.0 bara"), warning);
    JsonObject reference = JsonParser.parseString(PropertyTableRunner.run("{\"model\":\"GERG2008\"," + request))
        .getAsJsonObject();
    assertEquals(0, reference.getAsJsonArray("warnings").size());
  }
}
