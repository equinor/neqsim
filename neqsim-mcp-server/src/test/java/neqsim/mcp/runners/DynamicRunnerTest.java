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
    assertEquals(2.0, data.getAsJsonObject("areaTime_seconds").getAsJsonArray("compression").get(2).getAsDouble(),
        1.0e-12);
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
    String separation = "{" + fluid + ",\"process\":[" + "{\"type\":\"Stream\",\"name\":\"sepFeed\","
        + "\"properties\":{\"flowRate\":[10000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"Sep\",\"inlet\":\"sepFeed\"}]}";
    String compression = "{" + fluid + ",\"process\":[" + "{\"type\":\"Stream\",\"name\":\"compFeed\","
        + "\"properties\":{\"flowRate\":[8000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"KO Drum\",\"inlet\":\"compFeed\"}]}";
    return "{\"areas\":{\"separation\":" + separation + ",\"compression\":" + compression + "}}";
  }

  /**
   * Runs an SRK train with separator V for 300 s.
   *
   * @param extra fields of the request before the process
   * @param feed temperature, pressure and composition of the fluid
   * @param units units after the feed
   * @param more extra fields of the process definition
   * @return parsed reply
   */
  private static JsonObject train(String extra, String feed, String units, String more) {
    return JsonParser.parseString(DynamicRunner.run(("{'duration_seconds':300,'timeStep_seconds':1," + extra
        + "'processJson':{'fluid':{'model':'SRK','mixingRule':'classic'," + feed + "},'process':[" + units + "]" + more
        + "}}").replace('\'', '"'))).getAsJsonObject();
  }

  /**
   * Gives a valve in the process definition.
   *
   * @param name valve name
   * @param inlet inlet stream
   * @param properties JSON properties
   * @return unit with a leading comma
   */
  private static String valve(String name, String inlet, String properties) {
    return ",{'type':'ThrottlingValve','name':'" + name + "','inlet':'" + inlet + "','properties':{" + properties
        + "}}";
  }

  /**
   * An automatic pressure loop must hold 60 bara after a feed increase, and say so when it cannot (NeqSim-Colab issue
   * 649).
   *
   * @param flow feed flow after 60 s in kg/h
   * @param opening given valve opening, or empty
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"45000,", "52000,", "60000,", "60000, 100"})
  void automaticLoopHasRoomToOpen(double flow, Double opening) {
    String given = opening == null ? "" : ",'percentValveOpening':" + opening;
    JsonObject reply = train(
        "'boundarySchedule':{'stream':'feed','time_seconds':[0,30,60],'massFlow_kg_h':[50000,50000," + flow + "]},",
        "'temperature':303.15,'pressure':60.0,'components':{'methane':0.8,'ethane':0.1,'n-heptane':0.1}",
        "{'type':'Stream','name':'feed','properties':{'flowRate':[50000.0,'kg/hr']}},"
            + "{'type':'Separator','name':'V','inlet':'feed','properties':{'internalDiameter':1.5,'separatorLength':5.0}}"
            + valve("PV", "V.gasOut", "'outletPressure':30.0" + given)
            + valve("LV", "V.liquidOut", "'outletPressure':10.0" + given),
        "");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    JsonObject loop = reply.getAsJsonObject("data").getAsJsonArray("controllers").get(0).getAsJsonObject();
    assertEquals("PC-V", loop.get("tag").getAsString());
    assertEquals("PV", loop.get("valve").getAsString());
    assertEquals(60.0, loop.get("setPoint").getAsDouble(), 0.01);
    double end = loop.getAsJsonObject("measured").get("end").getAsDouble();
    String warnings = reply.getAsJsonArray("warnings").toString();
    if (opening == null) {
      assertEquals(60.0, end, 0.1);
      assertEquals(50.0, loop.getAsJsonObject("opening_percent").get("start").getAsDouble(), 0.5);
      assertTrue(!warnings.contains("PC-V"), warnings);
      assertTrue(loop.get("sizing").getAsString().contains("50 %"));
    } else {
      assertEquals(67.75, end, 0.3);
      assertTrue(warnings.contains("fully open") && warnings.contains("PC-V: ends at 67."), warnings);
      assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    }
  }

  /**
   * A feed flow that the inlet valve overrides must not be reported as used (NeqSim-Colab issue 694).
   *
   * @param inletValve whether there is a valve after the feed
   * @param boundary scheduled quantity and values
   * @param warned whether the reply must warn
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"true, 'massFlow_kg_h;50000,50000,10000', true",
      "false, 'massFlow_kg_h;50000,50000,40000', false", "true, 'pressure_bara;60,60,58', false"})
  void scheduledFlowIsCheckedAgainstActualFlow(boolean inletValve, String boundary, boolean warned) {
    String[] schedule = boundary.split(";");
    JsonObject reply = train(
        "'boundarySchedule':{'stream':'feed','time_seconds':[0,30,60],'" + schedule[0] + "':[" + schedule[1] + "]},",
        "'temperature':303.15,'pressure':60.0,'components':{'methane':0.8,'ethane':0.07,'propane':0.05,'n-heptane':0.08}",
        "{'type':'Stream','name':'feed','properties':{'flowRate':[50000.0,'kg/hr']}}"
            + (inletValve ? valve("IV", "feed", "'outletPressure':50.0") : "")
            + ",{'type':'Separator','name':'V','inlet':'" + (inletValve ? "IV.outlet" : "feed")
            + "','properties':{'internalDiameter':1.5,'separatorLength':4.0}}"
            + valve("PV", "V.gasOut", "'outletPressure':30.0") + valve("LV", "V.liquidOut", "'outletPressure':20.0"),
        "");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    JsonArray actual = reply.getAsJsonObject("data").getAsJsonObject("boundarySchedule")
        .getAsJsonArray("actualMassFlow_kg_h");
    assertEquals(301, actual.size());
    double last = actual.get(300).getAsDouble();
    if (!inletValve) {
      assertEquals(40000.0, last, 1.0);
    } else if (warned) {
      assertEquals(50000.0, last, 500.0);
    } else {
      assertTrue(last < 49500.0, () -> "flow follows the pressure: " + last);
    }
    String warnings = reply.getAsJsonArray("warnings").toString();
    assertEquals(warned, warnings.contains("decided by valve IV"), warnings);
  }

  /**
   * A blowdown valve that starts closed must empty the vessel (NeqSim-Colab issue 679).
   *
   * @param split start split to the blowdown branch
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(doubles = {0.0, 0.01})
  void blowdownFromClosedValveEmptiesTheVessel(double split) {
    JsonObject reply = train(
        "'boundarySchedule':{'stream':'feed','time_seconds':[0,10,20],'pressure_bara':[60,60,66]},",
        "'temperature':300.0,'pressure':60.0,'components':{'methane':1.0}",
        "{'type':'Stream','name':'feed','properties':{'flowRate':[20000.0,'kg/hr']}},"
            + "{'type':'ESDValve','name':'XV','inlet':'feed','properties':{'strokeTime':5.0,'outletPressure':58.0}},"
            + "{'type':'Separator','name':'V','inlet':'XV.outlet','properties':{'internalDiameter':1.5,'separatorLength':5.0}},"
            + "{'type':'Splitter','name':'SP','inlet':'V.gasOut','properties':{'splitFactors':[" + (1.0 - split) + ","
            + split + "]}}" + valve("PV", "SP.split0", "'outletPressure':30.0")
            + ",{'type':'BlowdownValve','name':'BDV','inlet':'SP.split1','properties':{'outletPressure':1.5,'cv':60.0,'openingTime':2.0}}",
        ",'highPressureTrip':{'stream':'feed','setpoint_bara':63.0,'esdValve':'XV','blowdownValve':'BDV'},"
            + "'controlPhilosophy':{'recordEquipment':['V']}");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    JsonObject data = reply.getAsJsonObject("data");
    JsonArray vessel = data.getAsJsonObject("equipmentHistory").getAsJsonArray("V");
    java.util.function.IntToDoubleFunction pressure = second -> data.getAsJsonObject("transmitters")
        .getAsJsonObject("PT-V").getAsJsonArray("values").get(second).getAsDouble();
    assertEquals(301, vessel.size());
    assertEquals(6.5, pressure.applyAsDouble(60), 0.15);
    assertEquals(1.5, pressure.applyAsDouble(300), 0.05);
    JsonObject trip = data.getAsJsonObject("highPressureTrip");
    assertEquals(0.0, trip.getAsJsonArray("blowdownFlow_kg_h").get(10).getAsDouble(), split == 0.0 ? 0.0 : 210.0);
    assertEquals(53471.0, trip.get("blowdownPeakFlow_kg_h").getAsDouble(), 6000.0);
    // 8.84 m3 of methane is 383 kg at 58 bara and 300 K (45.5 kg/m3), and about 10 kg at 1.5 bara.
    assertTrue(trip.get("blowdownMass_kg").getAsDouble() > 250.0, trip::toString);
    assertTrue(!reply.getAsJsonArray("warnings").toString().contains("had no flow"));
  }

  /** Two valves on one outlet cannot both count, so the run must stop. */
  @Test
  void twoValvesOnOneOutletAreRefused() {
    JsonObject reply = train("", "'temperature':300.0,'pressure':60.0,'components':{'methane':1.0}",
        "{'type':'Stream','name':'feed','properties':{'flowRate':[20000.0,'kg/hr']}},"
            + "{'type':'Separator','name':'V','inlet':'feed'}" + valve("PV", "V.gasOut", "'outletPressure':30.0")
            + valve("XX", "V.gasOut", "'outletPressure':1.5"),
        "");
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.toString().contains("Add a Splitter"), reply::toString);
  }
}
