package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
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

  /**
   * Runs the documented three-phase separator, which starts at 1.2 m oil level and 0.6 m interface.
   *
   * @param change edits the process definition before the run
   * @param extra request fields with single quotes, with a trailing comma
   * @return parsed reply
   */
  private static JsonObject threePhase(java.util.function.UnaryOperator<String> change, String extra) {
    String process;
    try {
      process = new String(java.nio.file.Files
          .readAllBytes(java.nio.file.Paths.get("examples/process-json/three-phase-separator-control.json")));
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
    return JsonParser.parseString(DynamicRunner.run(
        ("{" + extra + "'initialLevels':[{'separator':'V-101','oilLevel_m':1.2,'interfaceLevel_m':0.6}],'processJson':")
            .replace('\'', '"') + change.apply(process) + "}"))
        .getAsJsonObject();
  }

  /**
   * Gives the samples of a transmitter.
   *
   * @param reply dynamic reply
   * @param tag transmitter tag
   * @return samples on the time grid
   */
  private static double[] samples(JsonObject reply, String tag) {
    JsonArray values = reply.getAsJsonObject("data").getAsJsonObject("transmitters").getAsJsonObject(tag)
        .getAsJsonArray("values");
    double[] samples = new double[values.size()];
    for (int i = 0; i < samples.length; i++) {
      samples[i] = values.get(i).getAsDouble();
    }
    return samples;
  }

  /** Separate oil and interface loops hold both levels through a feed disturbance (NeqSim-Colab issue 972). */
  @Tag("slow")
  @Test
  void oilAndInterfaceLoopsHoldBothLevels() {
    String schedule = "'boundarySchedule':{'stream':'Feed','time_seconds':[0,20,60,120],"
        + "'pressure_bara':[60,60,64,57]},'duration_seconds':200,";
    JsonObject reply = threePhase(process -> process, schedule + "'timeStep_seconds':1,");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("passed", reply.getAsJsonObject("qualityGate").get("verdict").getAsString(), reply::toString);
    double[] oil = samples(reply, "LIC-101-PV");
    double[] water = samples(reply, "LIC-102-PV");
    double[] pressure = samples(reply, "PIC-101-PV");
    assertEquals(1.2, oil[0], 1.0e-3);
    assertEquals(0.6, water[0], 1.0e-3);
    double movement = 0.0;
    for (int i = 0; i < oil.length; i++) {
      assertEquals(1.2, oil[i], 0.08);
      assertEquals(0.6, water[i], 0.02);
      assertEquals(50.0, pressure[i], 2.0);
      movement = Math.max(movement, Math.abs(oil[i] - 1.2));
    }
    assertTrue(movement > 0.01, "the disturbance must reach the vessel");
    assertEquals(0, reply.getAsJsonObject("data").getAsJsonObject("alarms").getAsJsonArray("events").size());

    // Half the time step must give the same trend.
    double[] fine = samples(threePhase(process -> process, schedule + "'timeStep_seconds':0.5,"), "LIC-101-PV");
    for (int i = 0; i < oil.length; i++) {
      assertEquals(fine[2 * i], oil[i], 2.0e-3);
    }
  }

  /** A blocked oil outlet raises the alarms in order and then trips the inlet valve, which stays closed. */
  @Test
  void highOilLevelRaisesAlarmsAndTripsTheInlet() {
    JsonObject reply = threePhase(
        process -> process.replace("\"high\": 1.5, \"highHigh\": 1.7", "\"high\": 1.25, \"highHigh\": 1.3")
            .replace("\"high\": 1.8", "\"high\": 1.35"),
        "'duration_seconds':150,'timeStep_seconds':1,"
            + "'events':[{'time_seconds':10,'unit':'LV-101','property':'percentValveOpening','value':0}],");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    JsonObject data = reply.getAsJsonObject("data");
    double[] oil = samples(reply, "LT-101");
    JsonArray events = data.getAsJsonObject("alarms").getAsJsonArray("events");
    assertEquals("high", events.get(0).getAsJsonObject().get("level").getAsString());
    int raised = (int) events.get(0).getAsJsonObject().get("time_seconds").getAsDouble();
    // The native alarm counts the step in which the limit is passed, so a delay of 2 s is two samples past the limit.
    assertTrue(oil[raised] >= 1.25 && oil[raised - 1] >= 1.25 && oil[raised - 2] < 1.25, events::toString);
    assertEquals("highHigh", data.getAsJsonObject("alarms").getAsJsonArray("activeAtEnd").get(0).getAsJsonObject()
        .get("level").getAsString());

    JsonObject trip = data.getAsJsonArray("trips").get(0).getAsJsonObject();
    assertTrue(trip.get("tripped").getAsBoolean(), trip::toString);
    int reached = (int) trip.get("limitReached_seconds").getAsDouble();
    int tripped = (int) trip.get("tripTime_seconds").getAsDouble();
    assertEquals(3, tripped - reached);
    assertTrue(oil[reached] >= 1.35 && oil[reached - 1] < 1.35);
    assertEquals(oil[tripped], trip.get("valueAtTrip").getAsDouble(), 1.0e-9);
    JsonArray opening = trip.getAsJsonObject("opening_percent").getAsJsonArray("XV-101");
    assertEquals(100.0, opening.get(tripped).getAsDouble(), 1.0e-9);
    assertEquals(60.0, opening.get(tripped + 2).getAsDouble(), 1.0e-9);
    for (int i = tripped + 5; i < opening.size(); i++) {
      assertEquals(0.0, opening.get(i).getAsDouble(), 1.0e-9);
    }
    assertTrue(!data.getAsJsonArray("trips").get(1).getAsJsonObject().get("tripped").getAsBoolean());
  }

  /** A low interface trip takes the water valve from its controller, and a later command cannot open it again. */
  @Test
  void lowInterfaceTripKeepsTheWaterValveClosed() {
    JsonObject reply = threePhase(process -> process.replace("\"low\": 0.2", "\"low\": 0.58"),
        "'duration_seconds':160,'timeStep_seconds':1,"
            + "'events':[{'time_seconds':5,'unit':'LV-102','property':'percentValveOpening','value':100},"
            + "{'time_seconds':150,'unit':'LV-102','property':'percentValveOpening','value':80}],");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    JsonObject trip = reply.getAsJsonObject("data").getAsJsonArray("trips").get(1).getAsJsonObject();
    assertTrue(trip.get("tripped").getAsBoolean(), trip::toString);
    int tripped = (int) trip.get("tripTime_seconds").getAsDouble();
    assertTrue(tripped < 145, trip::toString);
    JsonArray opening = trip.getAsJsonObject("opening_percent").getAsJsonArray("LV-102");
    for (int i = tripped; i < opening.size(); i++) {
      assertEquals(0.0, opening.get(i).getAsDouble(), 0.0);
    }
    assertEquals(opening.get(155),
        reply.getAsJsonObject("data").getAsJsonObject("eventOpening_percent").getAsJsonArray("LV-102").get(155));
    double[] water = samples(reply, "LT-102");
    assertTrue(water[water.length - 1] > water[tripped], "the interface must rise after the trip");
  }

  /** A trip on a valve that fails open would not protect anything, so it is refused. */
  @Test
  void tripOnAValveThatCannotCloseIsRefused() {
    JsonObject reply = threePhase(
        process -> process.replace("\"strokeTime\": 5.0", "\"strokeTime\": 5.0, \"failSafePosition\": 100.0"),
        "'duration_seconds':5,'timeStep_seconds':1,");
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.toString().contains("A trip cannot close XV-101"), reply::toString);
  }

  /** A loop on the fraction gives the same run as a loop in metres with the gains scaled by the diameter. */
  @Tag("slow")
  @Test
  void levelFractionsMatchMetres() {
    String run = "'duration_seconds':60,'timeStep_seconds':1,"
        + "'boundarySchedule':{'stream':'Feed','time_seconds':[0,20],'pressure_bara':[60,64]},";
    JsonObject metres = threePhase(process -> process, run);
    JsonObject fraction = threePhase(process -> process
        .replaceFirst("oilLevel_m(\"[^}]*\"setpoint\": )1.2, \"kp\": 100.0", "oilLevelFraction$10.5, \"kp\": 240.0")
        .replaceFirst("interfaceLevel_m(\"[^}]*\"setpoint\": )0.6, \"kp\": 100.0",
            "interfaceLevelFraction$10.25, \"kp\": 240.0"),
        run);
    double[] oil = samples(metres, "LIC-101-PV");
    double[] oilFraction = samples(fraction, "LIC-101-PV");
    double[] water = samples(metres, "LIC-102-PV");
    double[] waterFraction = samples(fraction, "LIC-102-PV");
    for (int i = 0; i < oil.length; i++) {
      assertEquals(oil[i], 2.4 * oilFraction[i], 1.0e-6);
      assertEquals(water[i], 2.4 * waterFraction[i], 1.0e-6);
    }
  }

  /** The automatic interface loop holds the interface of the start, and not zero. */
  @Test
  void automaticInterfaceLoopStartsAtTheRealInterface() {
    JsonObject reply = train("",
        "'multiPhaseCheck':true,'temperature':313.15,'pressure':50.0,"
            + "'components':{'methane':0.6,'propane':0.1,'nC10':0.15,'water':0.15}",
        "{'type':'Stream','name':'feed','properties':{'flowRate':[100000.0,'kg/hr']}},{'type':'ThreePhaseSeparator',"
            + "'name':'V','inlet':'feed','properties':{'internalDiameter':2.4,'separatorLength':12.0}}"
            + valve("PV", "V.gasOut", "'outletPressure':40.0") + valve("LV", "V.oilOut", "'outletPressure':15.0")
            + valve("WV", "V.waterOut", "'outletPressure':5.0"),
        "");
    assertEquals("passed", reply.getAsJsonObject("qualityGate").get("verdict").getAsString(), reply::toString);
    double[] water = samples(reply, "WLT-V");
    JsonObject loop = reply.getAsJsonObject("data").getAsJsonArray("controllers").get(2).getAsJsonObject();
    assertEquals("WLC-V", loop.get("tag").getAsString());
    assertTrue(water[0] > 0.1, "interface at the start: " + water[0]);
    assertEquals(water[0], loop.get("setPoint").getAsDouble(), 1.0e-9);
    assertEquals(water[0], water[water.length - 1], 0.01);
  }

  /** The run starts from 1.01325 bara when the pressure is misspelled, so the reply must say it. */
  @Test
  void reportsAFluidFieldThatIsNotRead() {
    String request = "{\"duration_seconds\":2,\"timeStep_seconds\":1,\"processJson\":{\"fluid\":"
        + "{\"model\":\"SRK\",\"temperature\":298.15,\"%s\":50.0,\"mixingRule\":\"classic\","
        + "\"components\":{\"methane\":0.9,\"ethane\":0.1}}"
        + ",\"process\":[{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[1000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"sep\",\"inlet\":\"feed\"}]}}";
    JsonObject right = JsonParser.parseString(DynamicRunner.run(String.format(request, "pressure"))).getAsJsonObject();
    JsonObject wrong = JsonParser.parseString(DynamicRunner.run(String.format(request, "pressur"))).getAsJsonObject();
    assertFalse(right.get("warnings").toString().contains("is not used by"), right.get("warnings").toString());
    assertEquals("success", wrong.get("status").getAsString());
    assertEquals("warning", wrong.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(wrong.get("warnings").toString().contains("Did you mean 'pressure'?"), wrong.get("warnings").toString());
  }
}
