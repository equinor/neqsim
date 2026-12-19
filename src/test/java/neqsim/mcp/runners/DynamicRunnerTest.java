package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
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

  /** Gas-only inventory must fill the vessel from the first sample. */
  @Test
  void drySeparatorMaintainsPressure() {
    String json = "{\"fluid\":{\"model\":\"SRK\",\"pressure\":30,\"temperature\":303.15,"
        + "\"components\":{\"methane\":0.95,\"ethane\":0.05}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[100000,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"KO\",\"inlet\":\"feed\","
        + "\"properties\":{\"internalDiameter\":2,\"separatorLength\":5}}]}";
    JsonObject input = new JsonObject();
    input.addProperty("processJson", json);
    input.addProperty("duration_seconds", 1);
    input.addProperty("timeStep_seconds", 0.5);
    JsonObject result = JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    JsonObject data = result.getAsJsonObject("data");
    assertTrue(data.getAsJsonObject("dynamicCapabilities").has("KO"));
    JsonObject tags = data.getAsJsonObject("transmitters");
    assertEquals(0, tags.getAsJsonObject("LT-KO").getAsJsonArray("values").get(0).getAsDouble(), 1e-9);
    assertEquals(30, tags.getAsJsonObject("PT-KO").getAsJsonArray("values").get(1).getAsDouble(), 0.1);
    assertEquals("passed", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** A sustained limit is distinct from touching the bound on half the steps. */
  @Test
  void checksDeclaredControllerBounds() {
    JsonObject data = JsonParser
        .parseString("{\"controlPhilosophy\":{\"loops\":["
            + "{\"tag\":\"LIC\",\"minOutput\":10,\"maxOutput\":80}]},\"controllerOutput\":{\"LIC\":[null,80,60]}}")
        .getAsJsonObject();
    JsonArray warnings = new JsonArray();
    DynamicRunner.checkControllerLimits(data, warnings);
    assertEquals(0, warnings.size());
    data.getAsJsonObject("controllerOutput").getAsJsonArray("LIC").add(80);
    DynamicRunner.checkControllerLimits(data, warnings);
    assertEquals(1, warnings.size());
  }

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
   * A registered process definition is reusable by the dynamic runner without resending the full JSON. This is the same
   * principal-scoped model handle accepted by {@code runProcess}.
   */
  @Test
  void testRun_registeredModelHandle() {
    ModelRegistry.resetForTests();
    try {
      String processJson = "{" + "\"fluid\": {\"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 50.0,"
          + "  \"mixingRule\": \"classic\"," + "  \"components\": {\"methane\": 0.9, \"nC10\": 0.1}},"
          + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
          + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"]}},"
          + "  {\"type\": \"Separator\", \"name\": \"HP Sep\", \"inlet\": \"feed\"}" + "]}";

      JsonObject registration = new JsonObject();
      registration.addProperty("action", "register");
      registration.add("processJson", JsonParser.parseString(processJson));
      JsonObject registered = JsonParser.parseString(ModelRegistry.run(registration.toString())).getAsJsonObject();
      assertEquals("success", registered.get("status").getAsString(), registered.toString());

      JsonObject input = new JsonObject();
      input.addProperty("processJson", registered.get("modelId").getAsString());
      input.addProperty("duration_seconds", 2.0);
      input.addProperty("timeStep_seconds", 1.0);

      JsonObject result = JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), result.toString());
      assertEquals(2, result.getAsJsonObject("data").get("totalSteps").getAsInt());
      assertTrue(result.getAsJsonObject("data").getAsJsonObject("transmitters").has("PT-HP Sep"));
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

  /**
   * Verifies that compact multi-area process JSON advances every native process-area clock transactionally.
   */
  @Test
  void testRun_multiAreaProcessModelTransient() {
    JsonObject input = new JsonObject();
    input.addProperty("processJson", multiAreaProcessJson());
    input.addProperty("duration_seconds", 2.0);
    input.addProperty("timeStep_seconds", 1.0);

    JsonObject result = JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    assertTrue(data.get("multiArea").getAsBoolean());
    assertEquals(2, data.get("areaCount").getAsInt());
    assertEquals(2, data.get("totalSteps").getAsInt());
    assertEquals(3, data.getAsJsonObject("areaTime_seconds").getAsJsonArray("separation").size());
    assertEquals(2.0,
        data.getAsJsonObject("areaTime_seconds").getAsJsonArray("compression").get(2).getAsDouble(), 1.0e-12);
    assertTrue(data.getAsJsonObject("dynamicCapabilities").getAsJsonObject("separation").has("Sep"));
  }

  /**
   * Verifies that a registered persistent model handle retains the same multi-area dynamic behavior as inline JSON.
   */
  @Test
  void testRun_registeredMultiAreaModelHandle() {
    ModelRegistry.resetForTests();
    try {
      JsonObject registration = new JsonObject();
      registration.addProperty("action", "register");
      registration.add("processJson", JsonParser.parseString(multiAreaProcessJson()));
      JsonObject registered = JsonParser.parseString(ModelRegistry.run(registration.toString())).getAsJsonObject();
      assertEquals("success", registered.get("status").getAsString(), registered.toString());

      JsonObject input = new JsonObject();
      input.addProperty("processJson", registered.get("modelId").getAsString());
      input.addProperty("duration_seconds", 1.0);
      input.addProperty("timeStep_seconds", 1.0);

      JsonObject result = JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), result.toString());
      assertTrue(result.getAsJsonObject("data").get("multiArea").getAsBoolean());
      assertEquals(2, result.getAsJsonObject("data").get("areaCount").getAsInt());
    } finally {
      ModelRegistry.resetForTests();
    }
  }

  /**
   * Verifies that options without area-qualified semantics fail closed instead of being silently ignored.
   */
  @Test
  void testRun_multiAreaRejectsUnsupportedToolOptions() {
    JsonObject input = new JsonObject();
    input.addProperty("processJson", multiAreaProcessJson());
    input.addProperty("duration_seconds", 1.0);
    input.addProperty("timeStep_seconds", 1.0);
    input.add("events", new JsonArray());

    JsonObject result = JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString(), result.toString());
    assertTrue(result.toString().contains("UNSUPPORTED_MULTI_AREA_DYNAMIC_OPTION"), result.toString());
  }

  /**
   * Builds a compact two-area definition with deliberately repeated equipment types and distinct names.
   *
   * @return multi-area process JSON
   */
  private static String multiAreaProcessJson() {
    String fluid = "\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":50.0,"
        + "\"components\":{\"methane\":0.9,\"ethane\":0.1}}";
    String separation = "{" + fluid + ",\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"sepFeed\","
        + "\"properties\":{\"flowRate\":[10000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"Sep\",\"inlet\":\"sepFeed\"}]}";
    String compression = "{" + fluid + ",\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"compFeed\","
        + "\"properties\":{\"flowRate\":[8000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"KO Drum\",\"inlet\":\"compFeed\"}]}";
    return "{\"areas\":{\"separation\":" + separation + ",\"compression\":" + compression + "}}";
  }

}
