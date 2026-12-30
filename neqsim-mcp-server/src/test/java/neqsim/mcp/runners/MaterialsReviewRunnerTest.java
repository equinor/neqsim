package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonElement;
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
   * Every supported description of the same hydrogen exposure must run both screens.
   */
  @Test
  void testEquivalentHydrogenInputs() {
    for (String fields : new String[] {"\"hydrogen_partial_pressure_bara\": 48.0", "\"hydrogen_mole_fraction\": 0.6",
        "\"h2_mole_fraction\": 0.6", "\"H2\": 60.0", "\"hydrogen\": 0.6", "\"h2MoleFraction\": 0.6",
        "\"hydrogen_partial_pressure_bara\": 48.0, \"hydrogen_mole_fraction\": 0.6"}) {
      JsonObject report = hotHydrogen(fields);
      assertEquals("FAIL", report.get("overallVerdict").getAsString(), fields);
      JsonObject item = report.getAsJsonArray("items").get(0).getAsJsonObject();
      assertEquals(48.0,
          mechanism(item, "Hydrogen service").getAsJsonObject("details").get("h2PartialPressure_bar").getAsDouble(),
          1.0e-10, fields);
      assertEquals(48.0, mechanism(item, "High-temperature hydrogen attack").getAsJsonObject("details")
          .get("h2PartialPressure_bar").getAsDouble(), 1.0e-10, fields);
      assertEquals("NOT_ASSESSED", item.getAsJsonObject("recommendation").get("recommendedMaterial").getAsString(),
          fields);
      JsonObject selection = mechanism(item, "Material selection");
      assertEquals("WARNING", selection.get("status").getAsString(), fields);
      assertTrue(
          selection.getAsJsonObject("details").get("selectionScope").getAsString().contains("hydrogen compatibility"),
          fields);
    }
  }

  /**
   * Unknown values cannot disappear into an otherwise passing assessment.
   */
  @Test
  void testUnknownServiceKeyWarns() {
    JsonObject report = hotHydrogen("\"hydrogen_partal_pressure_bara\": 48.0");
    assertEquals("PASS_WITH_WARNINGS", report.get("overallVerdict").getAsString());
    assertEquals("warning", report.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(report.getAsJsonArray("warnings").toString().contains("hydrogen_partal_pressure_bara"));
  }

  /**
   * Explicit pressure and fraction are validated together, before any damage assessment.
   */
  @Test
  void testInvalidHydrogenPressureRefused() {
    for (String fields : new String[] {"\"hydrogen_partial_pressure_bara\": 81.0",
        "\"hydrogen_partial_pressure_bara\": -1.0", "\"hydrogen_partial_pressure_bara\": \"NaN\"",
        "\"hydrogen_partial_pressure_bara\": 48.0, \"h2_mole_fraction\": 0.1",
        "\"hydrogen_mole_fraction\": 0.6, \"H2\": 0.1", "\"hydrogen_mole_fraction\": -0.1"}) {
      JsonObject report = hotHydrogen(fields);
      assertEquals("error", report.get("status").getAsString(), fields);
      assertEquals("INPUT_ERROR", report.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
    }
  }

  /**
   * Explicit partial pressure is based on absolute (not gauge) total pressure.
   */
  @Test
  void testHydrogenGaugePressureAndMissingTotal() {
    String input = "{\"materialsRegister\":[{\"tag\":\"H2\",\"existingMaterial\":\"2.25Cr-1Mo\",\"service\":{"
        + "\"temperature_C\":400,\"pressure_barg\":78.98675,\"hydrogen_partial_pressure_bara\":48}}]}";
    JsonObject report = JsonParser.parseString(MaterialsReviewRunner.run(input)).getAsJsonObject();
    JsonObject item = report.getAsJsonArray("items").get(0).getAsJsonObject();
    assertEquals(48.0,
        mechanism(item, "Hydrogen service").getAsJsonObject("details").get("h2PartialPressure_bar").getAsDouble(),
        1.0e-10);
    JsonObject error = JsonParser
        .parseString(MaterialsReviewRunner.run(input.replace("\"pressure_barg\":78.98675,", ""))).getAsJsonObject();
    assertEquals("error", error.get("status").getAsString());
    assertTrue(error.toString().contains("hydrogen_partial_pressure_bara"));
  }

  /**
   * Non-hydrogen dry service keeps its previous verdict and recommendation.
   */
  @Test
  void testDryServiceWithoutHydrogen() {
    JsonObject report = hotHydrogen("\"hydrogen_mole_fraction\": 0.0");
    assertEquals("PASS", report.get("overallVerdict").getAsString());
    assertFalse(report.toString().contains("\"mechanism\":\"Hydrogen service\""));
    assertTrue(report.getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonObject("recommendation")
        .get("recommendedMaterial").getAsString().contains("Carbon steel"));
  }

  /**
   * A supported conditional alias must not be flagged as unknown and must activate its mechanism.
   */
  @Test
  void testInsulationAlias() {
    JsonObject report = hotHydrogen("\"insulationType\": \"MINERAL_WOOL\"");
    JsonObject item = report.getAsJsonArray("items").get(0).getAsJsonObject();
    assertEquals("MINERAL_WOOL",
        mechanism(item, "Corrosion under insulation").getAsJsonObject("details").get("insulationType").getAsString());
    assertFalse(report.getAsJsonArray("warnings").toString().contains("Unrecognized service input"));
  }

  /**
   * Builds the synthetic 80 bara, 400 C service from the report.
   *
   * @param fields hydrogen input members
   * @return parsed materials review
   */
  private static JsonObject hotHydrogen(String fields) {
    return JsonParser.parseString(MaterialsReviewRunner
        .run("{\"materialsRegister\":[{\"tag\":\"H2-LINE-001\",\"existingMaterial\":\"2.25Cr-1Mo\",\"service\":{"
            + "\"temperature_C\":400,\"pressure_bara\":80,\"free_water\":false," + "\"nominal_wall_thickness_mm\":18,"
            + fields + "}}]}"))
        .getAsJsonObject();
  }

  /**
   * Locates a damage mechanism by its exact name.
   *
   * @param item item to search
   * @param name mechanism name
   * @return matching finding
   */
  private static JsonObject mechanism(JsonObject item, String name) {
    for (JsonElement element : item.getAsJsonArray("damageMechanisms")) {
      JsonObject finding = element.getAsJsonObject();
      if (name.equals(finding.get("mechanism").getAsString())) {
        return finding;
      }
    }
    throw new AssertionError("Missing mechanism " + name);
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
