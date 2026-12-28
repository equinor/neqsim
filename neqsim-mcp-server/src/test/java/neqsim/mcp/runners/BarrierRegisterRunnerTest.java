package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.catalog.SchemaCatalog;

/**
 * Tests for {@link BarrierRegisterRunner}.
 */
class BarrierRegisterRunnerTest {

  /**
   * Verifies that the catalog example produces a valid audit result.
   */
  @Test
  void testCatalogExampleCreatesSafetyHandoffs() {
    String result = BarrierRegisterRunner.run(ExampleCatalog.getExample("safety", "barrier-register"));
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", obj.get("status").getAsString());
    JsonObject summary = obj.getAsJsonObject("summary");
    assertEquals(1, summary.get("sceCount").getAsInt());
    assertEquals(2, summary.get("barrierCount").getAsInt());
    assertEquals(2, summary.get("availableBarrierCount").getAsInt());

    JsonObject validation = obj.getAsJsonObject("validation");
    assertTrue(validation.get("valid").getAsBoolean());

    JsonArray layers = obj.getAsJsonObject("lopaHandoff").getAsJsonArray("layers");
    assertEquals(2, layers.size());
    assertTrue(obj.getAsJsonObject("silHandoff").getAsJsonArray("candidates").size() >= 1);
    assertEquals(2, obj.getAsJsonObject("bowTieHandoff").getAsJsonArray("barriers").size());
  }

  /**
   * Verifies that the compact documentation example runs and validates.
   */
  @Test
  void testDocumentationExampleRuns() {
    String json = "{\"action\":\"audit\",\"register\":{" + "\"registerId\":\"BR-HP-SEP-001\","
        + "\"name\":\"HP separator overpressure barrier register\"," + "\"evidence\":[{\"evidenceId\":\"EV-SRS-001\","
        + "\"documentId\":\"SRS-HP-101\"," + "\"documentTitle\":\"HIPPS safety requirements specification\","
        + "\"revision\":\"1\",\"section\":\"Performance requirements\","
        + "\"page\":12,\"sourceReference\":\"SIF-HIPPS-101 table\","
        + "\"excerpt\":\"SIF-HIPPS-101 shall achieve PFDavg <= 1E-3.\"," + "\"confidence\":0.95}],"
        + "\"performanceStandards\":[{\"id\":\"PS-HIPPS-101\"," + "\"title\":\"HIPPS overpressure protection\","
        + "\"safetyFunction\":\"Prevent HP separator overpressure from blocked outlet\","
        + "\"demandMode\":\"LOW_DEMAND\",\"targetPfd\":0.001,"
        + "\"requiredAvailability\":0.99,\"proofTestIntervalHours\":8760," + "\"responseTimeSeconds\":2.0,"
        + "\"acceptanceCriteria\":[\"Close inlet ESD valve before separator MAWP is exceeded\"],"
        + "\"evidenceRefs\":[\"EV-SRS-001\"]}]," + "\"barriers\":[{\"id\":\"B-HIPPS-101\","
        + "\"name\":\"HIPPS inlet shutdown\",\"type\":\"PREVENTION\"," + "\"status\":\"AVAILABLE\",\"pfd\":0.001,"
        + "\"performanceStandardId\":\"PS-HIPPS-101\"," + "\"equipmentTags\":[\"V-101\",\"ESDV-101\"],"
        + "\"hazardIds\":[\"HAZ-OP-001\"],\"evidenceRefs\":[\"EV-SRS-001\"]}],"
        + "\"safetyCriticalElements\":[{\"id\":\"SCE-V-101\",\"tag\":\"V-101\","
        + "\"name\":\"HP separator pressure protection\",\"type\":\"PROCESS_EQUIPMENT\","
        + "\"equipmentTags\":[\"V-101\"],\"barrierRefs\":[\"B-HIPPS-101\"]," + "\"evidenceRefs\":[\"EV-SRS-001\"]}]}}";
    JsonObject obj = JsonParser.parseString(BarrierRegisterRunner.run(json)).getAsJsonObject();

    assertEquals("success", obj.get("status").getAsString());
    assertTrue(obj.getAsJsonObject("validation").get("valid").getAsBoolean());
    assertEquals(1, obj.getAsJsonObject("lopaHandoff").getAsJsonArray("layers").size());
  }

  /**
   * Verifies that validation findings are returned for incomplete registers.
   */
  @Test
  void testMissingEvidenceReturnsValidationFindings() {
    String json = "{\"register\":{\"registerId\":\"BR-X\",\"barriers\":[{"
        + "\"id\":\"B-X\",\"name\":\"Manual isolation\",\"status\":\"AVAILABLE\","
        + "\"type\":\"PREVENTION\",\"pfd\":0.1}]}}";
    String result = BarrierRegisterRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", obj.get("status").getAsString());
    JsonObject validation = obj.getAsJsonObject("validation");
    assertEquals(false, validation.get("valid").getAsBoolean());
    assertTrue(validation.getAsJsonArray("findings").size() > 0);
    assertEquals(0, obj.getAsJsonObject("lopaHandoff").getAsJsonArray("layers").size());
  }

  /**
   * Verifies that invalid input reports an error envelope.
   */
  @Test
  void testInvalidJsonReturnsError() {
    String result = BarrierRegisterRunner.run("not-json");
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  /**
   * Verifies that schemas and examples are discoverable through the catalogs.
   */
  @Test
  void testCatalogDiscovery() {
    assertTrue(ExampleCatalog.getCategories().contains("safety"));
    assertNotNull(ExampleCatalog.getExample("safety", "barrier-register"));
    assertTrue(SchemaCatalog.getToolNames().contains("run_barrier_register"));
    assertNotNull(SchemaCatalog.getSchema("run_barrier_register", "input"));
    assertNotNull(SchemaCatalog.getSchema("run_barrier_register", "output"));
  }

  /** Verifies deterministic advisory fields and exclusion of impaired barriers. */
  @Test
  void testScreeningBoundaryAndImpairedBarrierExclusion() {
    String json = "{\"registerId\":\"BR-1\",\"barriers\":["
        + "{\"id\":\"B-1\",\"name\":\"Available but unqualified\",\"status\":\"AVAILABLE\",\"pfd\":0.01},"
        + "{\"id\":\"B-2\",\"name\":\"Impaired\",\"status\":\"IMPAIRED\",\"pfd\":0.01}]}";
    JsonObject first = JsonParser.parseString(BarrierRegisterRunner.run(json)).getAsJsonObject();
    JsonObject second = JsonParser.parseString(BarrierRegisterRunner.run(json)).getAsJsonObject();

    assertEquals(first, second);
    assertTrue(first.get("screeningOnly").getAsBoolean());
    assertFalse(first.get("standardConformanceClaimed").getAsBoolean());
    assertEquals(0, first.getAsJsonObject("lopaHandoff").getAsJsonArray("layers").size());
    assertEquals(2, first.getAsJsonObject("lopaHandoff").getAsJsonArray("excluded").size());
    assertEquals(1, first.getAsJsonArray("impairedBarriers").size());
  }

  /** Verifies fail-closed type, count, text, numeric, nesting, and request bounds. */
  @Test
  void testBoundedAdmissionFailsClosed() {
    assertError("[]", "INVALID_INPUT");
    assertError("{\"register\":\"not-an-object\"}", "INVALID_INPUT");
    assertError("{\"barriers\":\"not-an-array\"}", "INVALID_INPUT");
    assertError("{\"barriers\":[1]}", "INVALID_INPUT");
    assertError("{\"barriers\":[{\"pfd\":\"NaN\"}]}", "INVALID_INPUT");

    StringBuilder barriers = new StringBuilder("{\"barriers\":[");
    for (int i = 0; i < 101; i++) {
      if (i > 0) {
        barriers.append(',');
      }
      barriers.append("{\"id\":\"B-").append(i).append("\"}");
    }
    barriers.append("]}");
    assertError(barriers.toString(), "INVALID_INPUT");
    assertError("{\"name\":\"" + repeat('x', 4097) + "\"}", "INVALID_INPUT");
    assertError("{\"padding\":\"" + repeat('x', 65536) + "\"}", "REQUEST_TOO_LARGE");
  }

  /** Reports every malformed barrier value and prevents all quantitative handoffs. */
  @Test
  void testInvalidBarrierFieldsFailAdmissionTogether() {
    String request = "{\"registerId\":\"BR-1\",\"barriers\":["
        + "{\"id\":\"B-1\",\"pfd\":0.01,\"type\":\"PREVENTION\",\"status\":\"AVAILABLE\"},"
        + "{\"id\":\"B-3\",\"pfd\":5.0},{\"id\":\"B-4\",\"type\":\"banana\"},"
        + "{\"id\":\"B-5\",\"pfd\":-0.2},{\"id\":\"B-6\",\"status\":\"VERIFIED\"}]}";
    JsonObject result = JsonParser.parseString(BarrierRegisterRunner.run(request)).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertEquals("INVALID_INPUT", result.get("code").getAsString());
    JsonObject validation = result.getAsJsonObject("validation");
    assertFalse(validation.get("valid").getAsBoolean());
    JsonArray findings = validation.getAsJsonArray("findings");
    assertEquals(4, findings.size());
    String[] ids = {"B-3", "B-4", "B-5", "B-6"};
    String[] fields = {"pfd", "type", "pfd", "status"};
    String[] values = {"5.0", "banana", "-0.2", "VERIFIED"};
    for (int i = 0; i < findings.size(); i++) {
      JsonObject finding = findings.get(i).getAsJsonObject();
      assertEquals("error", finding.get("severity").getAsString());
      String message = finding.get("message").getAsString();
      assertTrue(message.contains(ids[i]) && message.contains(fields[i]) && message.contains(values[i]), message);
    }
    assertFalse(result.has("lopaHandoff"));
    assertFalse(result.has("silHandoff"));
    assertFalse(result.has("bowTieHandoff"));
    assertFalse(result.has("qraHandoff"));
  }

  /** Applies the same admission gate to embedded SCE definitions and explicit zero PFD. */
  @Test
  void testEmbeddedBarrierCannotBypassAdmission() {
    String request = "{\"register\":{\"registerId\":\"BR-X\",\"safetyCriticalElements\":["
        + "{\"id\":\"SCE-1\",\"barriers\":[{\"id\":\"BAD\",\"pfd\":0,\"status\":42}]}]}}";
    JsonObject result = JsonParser.parseString(BarrierRegisterRunner.run(request)).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertEquals(2, result.getAsJsonObject("validation").getAsJsonArray("findings").size());
    String message = result.get("message").getAsString();
    assertTrue(message.contains("safetyCriticalElements[0].barriers[0]") && message.contains("BAD"), message);
    assertTrue(message.contains("pfd 0") && message.contains("status 42"), message);
  }

  /** Distinguishes invalid explicit fields from an intentionally incomplete evidence register. */
  @Test
  void testValidBoundaryAndOmittedValuesRemainAdvisory() {
    String request = "{\"registerId\":\"BR-X\",\"barriers\":["
        + "{\"id\":\"B-1\",\"pfd\":1,\"type\":\" mitigation \",\"status\":\"out-of-service\"},"
        + "{\"id\":\"B-2\",\"pfd\":null}]}";
    JsonObject result = JsonParser.parseString(BarrierRegisterRunner.run(request)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString());
    assertFalse(result.getAsJsonObject("validation").get("valid").getAsBoolean());
    assertEquals(0, result.getAsJsonObject("lopaHandoff").getAsJsonArray("layers").size());
    assertEquals(2, result.getAsJsonObject("lopaHandoff").getAsJsonArray("excluded").size());
    assertTrue(result.toString().contains("OUT_OF_SERVICE"));
  }

  /** Requires the stable bounded advisory error envelope. */
  private static void assertError(String request, String code) {
    JsonObject result = JsonParser.parseString(BarrierRegisterRunner.run(request)).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString(), result.toString());
    assertEquals(code, result.get("code").getAsString(), result.toString());
    assertTrue(result.get("screeningOnly").getAsBoolean());
    assertFalse(result.get("standardConformanceClaimed").getAsBoolean());
  }

  /** Java 8-compatible character repetition for admission fixtures. */
  private static String repeat(char value, int count) {
    char[] chars = new char[count];
    java.util.Arrays.fill(chars, value);
    return new String(chars);
  }
}
