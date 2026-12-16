package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link DynamicRunner}.
 *
 * <p>
 * Covers the runDynamic JSON \u2192 transient simulation path used by the MCP server, with focus on the
 * depressurization / blowdown scenario that previously NPE'd inside {@code Separator.runTransient} because
 * {@code gasOutStream} was null.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class DynamicRunnerTest {

  /** Malformed JSON and a valid non-object document both retain the public parse-error code. */
  @Test
  void invalidRequestsReturnParseErrors() {
    for (String input : new String[] {"{", "[]", "null"}) {
      JsonObject result = JsonParser.parseString(DynamicRunner.run(input)).getAsJsonObject();
      assertEquals("error", result.get("status").getAsString());
      assertEquals("JSON_PARSE_ERROR",
          result.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
    }
  }

  /**
   * Minimal methane / n-decane separator with continuous feed, dynamically time-stepped. This is the canonical happy
   * path \u2014 the MCP server's runDynamic tool must succeed end-to-end.
   */
  @Test
  void testRun_methaneDecaneSeparatorTransient() {
    String processJson = "{" + "\"fluid\": {\"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 50.0,"
        + "  \"mixingRule\": \"classic\"," + "  \"components\": {\"methane\": 0.9, \"nC10\": 0.1}}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"HP Sep\", \"inlet\": \"feed\"}" + "]}";

    JsonObject input = new JsonObject();
    input.addProperty("processJson", processJson);
    input.addProperty("duration_seconds", 5.0);
    input.addProperty("timeStep_seconds", 1.0);

    String result = DynamicRunner.run(input.toString());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString(),
        "runDynamic must succeed for a wired separator: " + result);
    assertTrue(root.has("apiVersion"));
    assertTrue(root.has("tool"));
    assertTrue(root.has("validation"));
    assertTrue(root.has("qualityGate"));
    assertTrue(root.has("warnings"));
    assertTrue(root.getAsJsonObject("provenance").has("benchmarkTrustLevel"));
    JsonObject data = root.getAsJsonObject("data");
    assertNotNull(data);
    assertTrue(data.has("transmitters"));
    JsonObject transmitters = data.getAsJsonObject("transmitters");
    assertTrue(transmitters.has("PT-HP Sep"),
        "Pressure transmitter must be auto-instrumented on the separator gas outlet");
  }

  /**
   * A registered process definition is reusable by the dynamic runner without resending the full
   * JSON. This is the same principal-scoped model handle accepted by {@code runProcess}.
   */
  @Test
  void testRun_registeredModelHandle() {
    ModelRegistry.resetForTests();
    try {
      String processJson = "{"
          + "\"fluid\": {\"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 50.0,"
          + "  \"mixingRule\": \"classic\","
          + "  \"components\": {\"methane\": 0.9, \"nC10\": 0.1}},"
          + "\"process\": ["
          + "  {\"type\": \"Stream\", \"name\": \"feed\","
          + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"]}},"
          + "  {\"type\": \"Separator\", \"name\": \"HP Sep\", \"inlet\": \"feed\"}"
          + "]}";

      JsonObject registration = new JsonObject();
      registration.addProperty("action", "register");
      registration.add("processJson", JsonParser.parseString(processJson));
      JsonObject registered =
          JsonParser.parseString(ModelRegistry.run(registration.toString())).getAsJsonObject();
      assertEquals("success", registered.get("status").getAsString(), registered.toString());

      JsonObject input = new JsonObject();
      input.addProperty("processJson", registered.get("modelId").getAsString());
      input.addProperty("duration_seconds", 2.0);
      input.addProperty("timeStep_seconds", 1.0);

      JsonObject result =
          JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), result.toString());
      assertEquals(2, result.getAsJsonObject("data").get("totalSteps").getAsInt());
      assertTrue(
          result.getAsJsonObject("data").getAsJsonObject("transmitters").has("PT-HP Sep"));
    } finally {
      ModelRegistry.resetForTests();
    }
  }

  /**
   * Regression for the gasOutStream NPE: a separator without an inlet must not produce a raw NullPointerException. The
   * runner must surface a clear, actionable diagnostic instead.
   */
  @Test
  void testRun_orphanSeparatorGivesClearError() {
    // Separator declared with no 'inlet' \u2014 previously NPE'd at the first time step.
    String processJson = "{" + "\"fluid\": {\"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 50.0,"
        + "  \"mixingRule\": \"classic\"," + "  \"components\": {\"methane\": 0.9, \"nC10\": 0.1}}," + "\"process\": ["
        + "  {\"type\": \"Separator\", \"name\": \"OrphanSep\"}" + "]}";

    JsonObject input = new JsonObject();
    input.addProperty("processJson", processJson);
    input.addProperty("duration_seconds", 2.0);
    input.addProperty("timeStep_seconds", 1.0);

    String result = DynamicRunner.run(input.toString());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    // The build may already error out at steady state; either way the response must NOT be
    // a raw NPE \u2014 it must be a structured error JSON the MCP client can parse.
    assertEquals("error", root.get("status").getAsString(), result);
    assertTrue(root.has("apiVersion"));
    assertTrue(root.has("validation"));
    assertTrue(root.has("qualityGate"));
    String body = result.toLowerCase();
    assertTrue(!body.contains("nullpointerexception"), "Response must not leak a raw NullPointerException: " + result);
  }
}
