package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;

/**
 * Tests for the MCP materials review runner.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class MaterialsReviewRunnerTest {

  /**
   * Verifies the catalog example runs and returns materials review content.
   */
  @Test
  void testExampleMaterialsReviewRuns() {
    String result = MaterialsReviewRunner.run(ExampleCatalog.materialsReviewStidRegister());
    JsonObject json = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", json.get("status").getAsString());
    assertEquals("materials_integrity_review", json.get("reviewType").getAsString());
    assertTrue(json.get("itemCount").getAsInt() >= 2);
    assertTrue(result.contains("CO2 corrosion"));
    assertTrue(result.contains("provenance"));
  }

  /**
   * Verifies invalid input returns a structured MCP error.
   */
  @Test
  void testMissingMaterialsDataReturnsError() {
    String result = MaterialsReviewRunner.run("{\"projectName\":\"empty\"}");
    JsonObject json = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", json.get("status").getAsString());
    assertTrue(result.contains("MISSING_MATERIALS_DATA"));
  }

  /**
   * Verifies that an estimated pH reaches the warnings and the quality gate.
   */
  @Test
  void testEstimatedPHGivesQualityGateWarning() {
    JsonObject json = JsonParser.parseString(MaterialsReviewRunner.run(singleItem("\"pressure_bara\": 100.0")))
        .getAsJsonObject();

    assertEquals("success", json.get("status").getAsString());
    assertEquals("warning", json.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(json.getAsJsonArray("warnings").get(0).getAsString().contains("No water pH was given"));
  }

  /**
   * Verifies that a value that is not possible is refused with its name.
   */
  @Test
  void testImpossibleValueIsRefused() {
    String result = MaterialsReviewRunner.run(singleItem("\"pressure_bara\": -5.0"));
    JsonObject json = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", json.get("status").getAsString());
    JsonObject error = json.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("INPUT_ERROR", error.get("code").getAsString());
    assertTrue(error.get("message").getAsString().contains("DEMO-1: pressure_bara = -5.0"));
  }

  /**
   * Creates a wet carbon steel item without a pH.
   *
   * @param pressure pressure as a JSON member
   * @return review input
   */
  private static String singleItem(String pressure) {
    return "{\"materialsRegister\": [{\"tag\": \"DEMO-1\", \"existingMaterial\": \"Carbon Steel\", \"service\": {"
        + "\"temperature_C\": 60.0, \"co2_mole_fraction\": 0.02, \"free_water\": true, " + pressure + "}}]}";
  }
}
