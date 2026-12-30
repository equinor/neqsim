package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link SessionRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SessionRunnerTest {

  @Test
  void testCreateSession() {
    String json = "{\"action\": \"create\", \"fluid\": {"
        + "\"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 50.0,"
        + "\"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}," + "\"mixingRule\": \"classic\"}}";

    String result = SessionRunner.run(json);
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Session create failed: " + result);
    assertTrue(obj.has("sessionId"), "Should return sessionId");
  }

  @Test
  void testListSessions() {
    String json = "{\"action\": \"list\"}";
    String result = SessionRunner.run(json);
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Session list failed: " + result);
  }

  @Test
  void testInvalidAction() {
    String json = "{\"action\": \"INVALID_ACTION\"}";
    String result = SessionRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  @Test
  void testNullInput() {
    String result = SessionRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  /**
   * Creates a session containing a small compressor process and returns its session ID.
   *
   * @return the new session ID
   */
  private static String createCompressorSession() {
    String createJson = "{\"action\": \"create\", \"processJson\": {" + "\"fluid\": {"
        + "  \"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 50.0," + "  \"mixingRule\": \"classic\","
        + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Compressor\", \"name\": \"Compressor\", \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": [100.0, \"bara\"]}}]}}";
    String createResult = SessionRunner.run(createJson);
    JsonObject obj = JsonParser.parseString(createResult).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Session create failed: " + createResult);
    return obj.get("sessionId").getAsString();
  }

  /** A refused compressor run must identify retained inputs and allow a subsequent valid run. */
  @Test
  void failedUpdatesDiscloseRetainedSetpointsAndSuppressStaleResults() {
    String sessionId = createCompressorSession();
    String args = "{'sessionId':'" + sessionId + "','unit':'bara',";
    String modify = args + "'action':'modify','address':'Compressor.outletPressure','value':";
    String valid = modify + "90}";
    try {
      assertEquals("success",
          JsonParser.parseString(SessionRunner.run(valid)).getAsJsonObject().get("status").getAsString());
      for (String invalid : new String[] {modify + "-5}",
          args + "'action':'setValues','updates':{'Compressor.outletPressure':-5}}"}) {
        JsonObject failed = JsonParser.parseString(SessionRunner.run(invalid)).getAsJsonObject();
        assertEquals("error", failed.get("status").getAsString(), failed.toString());
        assertFalse(failed.has("results"));
        JsonObject error = failed.getAsJsonArray("errors").get(0).getAsJsonObject();
        assertEquals("RUN_ERROR", error.get("code").getAsString());
        assertTrue(error.get("message").getAsString().contains("retains the applied setpoints"));
        JsonObject recovered = JsonParser.parseString(SessionRunner.run(valid)).getAsJsonObject();
        assertEquals("success", recovered.get("status").getAsString(), recovered.toString());
        assertTrue(recovered.has("results"));
      }
    } finally {
      SessionRunner.run(args + "'action':'close'}");
    }
  }

  @Test
  void testSessionEvaluate() {
    String sessionId = createCompressorSession();
    String json = "{\"action\": \"evaluate\", \"sessionId\": \"" + sessionId + "\","
        + "\"setpoints\": {\"Compressor.outletPressure\": 120.0}," + "\"readbacks\": [\"Compressor.power\"],"
        + "\"setpointUnit\": \"bara\", \"readbackUnit\": \"kW\"}";
    String result = SessionRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "evaluate failed: " + result);
    assertTrue(obj.has("evaluation"), "Should return evaluation block");
    JsonObject eval = obj.getAsJsonObject("evaluation");
    assertTrue(eval.has("feasible"), "evaluation should expose feasible flag");
    assertTrue(eval.has("readbacks"), "evaluation should expose readbacks");
  }

  @Test
  void testSessionGetValues() {
    String sessionId = createCompressorSession();
    String json = "{\"action\": \"getValues\", \"sessionId\": \"" + sessionId + "\","
        + "\"addresses\": [\"Compressor.outletPressure\"], \"unit\": \"bara\"}";
    String result = SessionRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "getValues failed: " + result);
    assertTrue(obj.has("values"), "Should return values block");
    assertEquals(1, obj.get("requested").getAsInt());
  }

  @Test
  void testSessionSetValues() {
    String sessionId = createCompressorSession();
    String json = "{\"action\": \"setValues\", \"sessionId\": \"" + sessionId + "\","
        + "\"updates\": {\"Compressor.outletPressure\": 115.0}, \"unit\": \"bara\"," + "\"runAfter\": true}";
    String result = SessionRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "setValues failed: " + result);
    assertEquals(1, obj.get("requested").getAsInt());
    assertTrue(obj.get("reRan").getAsBoolean());
  }

  @Test
  void testSessionAdjustables() {
    String sessionId = createCompressorSession();
    String json = "{\"action\": \"adjustables\", \"sessionId\": \"" + sessionId + "\"}";
    String result = SessionRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "adjustables failed: " + result);
    assertTrue(obj.has("adjustableParameters"), "Should return adjustableParameters block");
  }

  /** Every number of a session depends on the fluid, so each reply repeats the warning. */
  @Test
  void repeatsTheWarningAboutAFluidFieldThatIsNotRead() {
    JsonObject created = fluidSession("pressur");
    assertTrue(created.get("warnings").toString().contains("Did you mean 'pressure'?"), created.toString());
    assertEquals("warning", created.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject added = addFeed(created);
    assertTrue(added.get("warnings").toString().contains("Did you mean 'pressure'?"), added.toString());
    assertEquals("warning", added.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(1.01325, feedPressure(created), 1e-6);
  }

  /** These names work in runProcess. The session used 1.01325 bara for them without a message. */
  @Test
  void readsThePressureWithItsUnitInTheName() {
    JsonObject created = fluidSession("pressure_bara");
    assertFalse(created.has("warnings"), created.toString());
    assertFalse(addFeed(created).has("qualityGate"));
    assertEquals(50.0, feedPressure(created), 1e-6);
  }

  private static JsonObject fluidSession(String pressureField) {
    return JsonParser.parseString(SessionRunner.run("{\"action\":\"create\",\"fluid\":"
        + String.format("{\"model\":\"SRK\",\"temperature\":298.15,\"%s\":50.0,\"mixingRule\":\"classic\","
            + "\"components\":{\"methane\":0.9,\"ethane\":0.1}}", pressureField)
        + "}")).getAsJsonObject();
  }

  private static JsonObject addFeed(JsonObject session) {
    return JsonParser.parseString(SessionRunner.run("{\"action\":\"addEquipment\",\"sessionId\":"
        + session.get("sessionId") + ",\"equipment\":{\"type\":\"Stream\",\"name\":\"feed\","
        + "\"properties\":{\"flowRate\":[1000.0,\"kg/hr\"]}}}")).getAsJsonObject();
  }

  private static double feedPressure(JsonObject session) {
    JsonObject reply = JsonParser.parseString(SessionRunner.run(
        "{\"action\":\"getValues\",\"sessionId\":" + session.get("sessionId") + ",\"addresses\":[\"feed.pressure\"]}"))
        .getAsJsonObject();
    return reply.getAsJsonObject("values").get("feed.pressure").getAsDouble();
  }
}
