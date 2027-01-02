package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Checks that runDynamic explains a wrong JSON shape and names each block that it does not use (NeqSim-Colab issues 933
 * and 934).
 *
 * @author NeqSim
 * @version 1.0
 */
class DynamicInputTest {
  private static final String SCHEDULE = "'stream':'feed','time_seconds':[0,10,20],'massFlow_kg_h':[60000,50000,40000]";

  private static final String STAGE = "{'name':'Stage 1','compressor':'Comp','suctionMixer':'Suction Mixer',"
      + "'aftercooler':'Aftercooler','coldRecycleValve':'Cold ASV','coldRecycle':'Cold Recycle'}";

  private static final String SYSTEMS = "[{'name':'Export','stages':[" + STAGE + "]}]";

  private static final String SURGE_LOOP = "'controlPhilosophy':{'loops':[{'tag':'ASC','measurement':'surgeMargin',"
      + "'source':'Comp','actuator':'Cold ASV','setpoint':0.1,'reverseActing':true,'kp':30,'ti_seconds':5,"
      + "'minOutput':0,'maxOutput':100}]}";

  /**
   * Runs a request on a separator with a feed.
   *
   * @param extra request fields with single quotes, or an empty text
   * @return parsed reply
   */
  private static JsonObject separator(String extra) {
    return run(
        "'fluid':{'model':'SRK','temperature':303.15,'pressure':30.0,'components':{'methane':0.95,'ethane':0.05}},"
            + "'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[60000.0,'kg/hr']}},"
            + "{'type':'Separator','name':'V','inlet':'feed','properties':{'internalDiameter':2.0,'separatorLength':5.0}}]",
        extra);
  }

  /**
   * Runs a request on a compressor with a cold recycle.
   *
   * @param definition extra fields of the process definition, or an empty text
   * @param extra request fields, or an empty text
   * @return parsed reply
   */
  private static JsonObject compressor(String definition, String extra) {
    return run(compressorProcess(false) + (definition.isEmpty() ? "" : "," + definition), extra);
  }

  /**
   * Writes the compressor loop, with or without gas volume on the discharge side.
   *
   * <p>
   * Without volume nothing lowers the discharge pressure when the recycle valve opens, so at constant speed the map
   * flow stays where it is and an anti-surge loop cannot show any effect.
   *
   * @param dischargeVolume true for a discharge drum with an export valve
   * @return fluid and process fields of the process definition
   */
  private static String compressorProcess(boolean dischargeVolume) {
    // The synthetic chart includes the 3000 rpm transient and its suction flows,
    // while the surge boundary still lets the controller demonstrate recovery.
    String chart = "{'chartType':'interpolate and extrapolate','headUnit':'kJ/kg','speeds':[3000,3500],"
        + "'flows':[[2800,7000,9958,11452],[3100,7745,11065,15491]],'heads':[[35.6,32.0,29.1,26.2],[45.7,41.6,37.8,26.5]],"
        + "'polytropicEfficiencies':[[65,69,78,74],[65,69,78,66]],"
        + "'surgeCurve':{'active':true,'flow':[4780,5200],'head':[27.2,39.3]},"
        + "'stoneWallCurve':{'active':true,'flow':[11452,15491],'head':[26.2,26.5]},'useCompressorChart':true}";
    String drum = "{'type':'Separator','name':'Drum','inlet':'Aftercooler.out','properties':{'internalDiameter':4.0,"
        + "'separatorLength':16.0}},";
    String export = ",{'type':'ThrottlingValve','name':'Export','inlet':'Split.splitStream_0',"
        + "'properties':{'outletPressure':[22.0,'bara']}}";
    return "'fluid':{'model':'SRK','temperature':298.15,'pressure':20.0,'components':{'methane':0.9,'ethane':0.1}},"
        + "'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[60000.0,'kg/hr']}},"
        + "{'type':'Mixer','name':'Suction Mixer','inlets':['feed','Cold Recycle.out']},"
        + "{'type':'Compressor','name':'Comp','inlet':'Suction Mixer.out','properties':{'outletPressure':[40.0,'bara'],"
        + "'speed':3000,'compressorChart':" + chart + "}},"
        + "{'type':'Cooler','name':'Aftercooler','inlet':'Comp.out','properties':{'outTemperature':[303.15,'K']}},"
        + (dischargeVolume ? drum : "") + "{'type':'Splitter','name':'Split','inlet':'"
        + (dischargeVolume ? "Drum.gasOut" : "Aftercooler.out") + "','properties':{'splitFactors':[0.95,0.05]}},"
        + "{'type':'ThrottlingValve','name':'Cold ASV','inlet':'Split.splitStream_1',"
        + "'properties':{'outletPressure':[20.0,'bara'],'cv':" + (dischargeVolume ? "400.0" : "5000.0") + "}},"
        + "{'type':'Recycle','name':'Cold Recycle','inlet':'Cold ASV.out'}" + (dischargeVolume ? export : "") + "]";
  }

  /**
   * Runs 20 s with steps of 1 s.
   *
   * @param definition fields of the process definition
   * @param extra other request fields, or an empty text
   * @return parsed reply
   */
  private static JsonObject run(String definition, String extra) {
    String request = "{'duration_seconds':20,'timeStep_seconds':1,'processJson':{" + definition + "}"
        + (extra.isEmpty() ? "" : "," + extra) + "}";
    return JsonParser.parseString(DynamicRunner.run(request.replace('\'', '"'))).getAsJsonObject();
  }

  private static String gate(JsonObject reply) {
    return reply.getAsJsonObject("qualityGate").get("verdict").getAsString();
  }

  private static String warnings(JsonObject reply) {
    return reply.getAsJsonArray("warnings").toString();
  }

  /**
   * A wrong shape names the field and gives the right shape. It never shows Java classes or blames the steady state.
   *
   * @param extra request fields
   * @param message expected start of the message
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      "'tuning':[{'pressure':{'kp':1,'ti':10}}] | tuning must be a JSON object; a list was given",
      "'tuning':{'pressure':5} | tuning.pressure must be a JSON object; a single value was given",
      "'tuning':{'pressure':{'kp':1}} | tuning.pressure.ti must be a finite number; it is missing",
      "'tuning':{'level':{'kp':'high','ti':10}} | tuning.level.kp must be a finite number",
      "'events':{'unit':'PV','time_seconds':10} | events must be a JSON list; an object was given",
      "'events':[5] | events entry must be a JSON object; a single value was given",
      "'events':[{'time_seconds':5,'action':'close'}] | events.unit must be a text; it is missing",
      "'dynamicPreparation':[] | dynamicPreparation must be a JSON object; a list was given",
      "'antiSurgeSystems':{'name':'A'} | antiSurgeSystems must be a JSON list; an object was given",
      "'timeStep_seconds':[1] | timeStep_seconds must be a finite number; a list was given",
      "'boundarySchedule':'ramp' | boundarySchedule must be a JSON object; a single value was given",
      "'boundarySchedule':[] | boundarySchedule has no points",
      "'boundarySchedule':[7] | boundarySchedule[0] must be a JSON object",
      "'boundarySchedule':{'time_seconds':[0]} | boundarySchedule.stream must be a text; it is missing",
      "'boundarySchedule':{'stream':'feed','time_seconds':0} | boundarySchedule.time_seconds must be a JSON list",
      "'boundarySchedule':{'stream':'feed','time_seconds':[0],'pressure_bara':[[30]]} | boundarySchedule.pressure_bara must be a finite number; a list was given"})
  void wrongShapeNamesTheField(String extra, String message) {
    JsonObject reply = separator(extra);
    assertEquals("error", reply.get("status").getAsString(), reply::toString);
    assertEquals("failed", gate(reply));
    JsonObject error = reply.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("INPUT_ERROR", error.get("code").getAsString());
    assertTrue(error.get("message").getAsString().startsWith(message), error::toString);
    assertTrue(error.get("remediation").getAsString().startsWith("Give "), error::toString);
    assertFalse(reply.toString().contains("com.google.gson"), reply::toString);
    assertFalse(reply.toString().contains("converges in steady-state"), reply::toString);
  }

  /**
   * The blocks inside the process definition get the same check.
   *
   * @param block block in the process definition
   * @param message expected start of the message
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      "'controlPhilosophy':[] | controlPhilosophy must be a JSON object; a list was given",
      "'controlPhilosophy':{'loops':{}} | controlPhilosophy.loops must be a JSON list; an object was given",
      "'controlPhilosophy':{'loops':[{'tag':'A'}]} | controlPhilosophy.loops.measurement must be a text",
      "'controlPhilosophy':{'pressureProtection':[{'valve':'X'}]} | controlPhilosophy.pressureProtection.sensors must be",
      "'controlPhilosophy':{'recordEquipment':'V'} | controlPhilosophy.recordEquipment must be a JSON list",
      "'controlPhilosophy':{'recordEquipment':[[]]} | controlPhilosophy.recordEquipment must hold names",
      "'highPressureTrip':[] | highPressureTrip must be a JSON object; a list was given",
      "'highPressureTrip':{'stream':'feed','esdValve':'X'} | highPressureTrip.setpoint_bara must be a finite number",
      "'antiSurgeSystems':{} | antiSurgeSystems must be a JSON list; an object was given"})
  void wrongShapeInTheProcessDefinitionNamesTheField(String block, String message) {
    JsonObject reply = compressor(block, "");
    JsonObject error = reply.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("INPUT_ERROR", error.get("code").getAsString());
    assertTrue(error.get("message").getAsString().startsWith(message), error::toString);
  }

  /** A list of points gives the same result as parallel lists. */
  @Test
  void scheduleAcceptsAListOfPoints() {
    JsonObject lists = separator("'boundarySchedule':{" + SCHEDULE + "}");
    JsonObject points = separator("'boundarySchedule':[{'stream':'feed','time_seconds':0,'massFlow_kg_h':60000},"
        + "{'time_seconds':10,'massFlow_kg_h':50000},{'stream':'feed','time_seconds':20,'massFlow_kg_h':40000}]");
    assertEquals("success", points.get("status").getAsString(), points::toString);
    assertEquals(lists.get("data"), points.get("data"));
    assertEquals(lists.get("warnings"), points.get("warnings"));
    JsonArray flows = points.getAsJsonObject("data").getAsJsonObject("boundarySchedule")
        .getAsJsonArray("massFlow_kg_h");
    assertEquals(55000.0, flows.get(5).getAsDouble(), 1.0e-6);
    assertEquals(40000.0, flows.get(20).getAsDouble(), 1.0e-6);
  }

  /**
   * Points that do not describe one complete series are refused, because a guess would change the disturbance.
   *
   * @param points points after the first one
   * @param message expected start of the message
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "{\"stream\":\"other\",\"time_seconds\":10,\"massFlow_kg_h\":1} | boundarySchedule[1].stream differs",
      "{\"time_seconds\":10} | boundarySchedule[1].massFlow_kg_h must be a finite number; it is missing",
      "{\"time_seconds\":10,\"massFlow_kg_h\":1,\"pressure_bara\":3} | boundarySchedule[1].pressure_bara is missing in"})
  void incompletePointsAreRefused(String points, String message) {
    JsonObject reply = separator(
        "'boundarySchedule':[{'stream':'feed','time_seconds':0,'massFlow_kg_h':60000}," + points + "]");
    String text = reply.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
    assertTrue(text.startsWith(message), text);
  }

  /** A block with the value null counts as left out. */
  @Test
  void nullBlocksAreLeftOut() {
    JsonObject reply = separator("'tuning':null,'events':null,'boundarySchedule':null");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("passed", gate(reply));
  }

  /** The gains still reach the automatic loops. */
  @Test
  void tuningIsApplied() {
    JsonObject reply = separator("'tuning':{'pressure':{'kp':2,'ti':20},'level':{'kp':'1.5','ti':100}}");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("passed", gate(reply));
  }

  /**
   * A field that is not read gives a warning, and the text says where a known field belongs.
   *
   * @param extra request field
   * @param warning expected part of the warning
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      "'setpoints':{} | Input 'setpoints' is not used by run_dynamic",
      "'controlPhilosophy':{} | Put it inside processJson",
      "'tuning':{'presure':{'kp':1,'ti':1}} | Input 'tuning.presure' is not used by run_dynamic. Did you mean 'pressure'?",
      "'tuning':{'pressure':{'kp':1,'ti':50,'td':5}} | 'tuning.pressure.td' is not used",
      "'dynamicPreparation':{'autoSize':true,'designFlowfactor':2.0} | Did you mean 'designFlowFactor'?",
      "'boundarySchedule':{'stream':'feed','time_seconds':[0],'massFlow_kg_h':[60000],'temperature_C':[20]} | 'boundarySchedule.temperature_C' is not used"})
  void unusedFieldGivesAWarning(String extra, String warning) {
    JsonObject reply = separator(extra);
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("warning", gate(reply));
    assertTrue(warnings(reply).contains(warning), warnings(reply));
  }

  /** A misspelled field in the process definition is named too, although only the dynamic run reads the block. */
  @Test
  void unusedFieldInTheControlPhilosophyGivesAWarning() {
    JsonObject reply = compressor(SURGE_LOOP.replace("'kp':30", "'kp':30,'td_second':5"), "");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("warning", gate(reply));
    assertTrue(
        warnings(reply).contains(
            "'controlPhilosophy.loops[0].td_second' is not used by run_dynamic." + " Did you mean 'td_seconds'?"),
        warnings(reply));
  }

  /** A note in the request does not change the quality gate. */
  @Test
  void descriptionGivesNoWarning() {
    assertEquals("passed", gate(separator("'description':'Turndown study'")));
  }

  /** An error after the steady-state solve does not send the user back to the steady state. */
  @Test
  void adviceFitsTheFailure() {
    JsonObject reply = separator("'boundarySchedule':{" + SCHEDULE.replace("feed", "V") + "}");
    JsonObject error = reply.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("DYNAMIC_ERROR", error.get("code").getAsString());
    assertTrue(error.get("message").getAsString().contains("must name an independent feed stream"), error::toString);
    assertTrue(error.get("remediation").getAsString().startsWith("Correct the field"), error::toString);
  }

  /** A valve name that does not exist is reported, as runProcess does. */
  @Test
  void unknownAntiSurgeValveIsReported() {
    JsonObject reply = compressor("", "'antiSurgeSystems':" + SYSTEMS.replace("Cold ASV", "No such valve"));
    assertEquals("warning", gate(reply));
    assertTrue(warnings(reply).contains("Required unit 'No such valve' was not found"), warnings(reply));
    assertTrue(warnings(reply).contains("no surge protection for Comp"), warnings(reply));
    assertFalse(
        reply.getAsJsonObject("data").getAsJsonObject("antiSurgeSystems").get("appliedInTransient").getAsBoolean());
  }

  /** The block cannot be given twice, because it would be unclear which one counts. */
  @Test
  void antiSurgeSystemsGivenTwiceAreRefused() {
    JsonObject reply = compressor("'antiSurgeSystems':" + SYSTEMS, "'antiSurgeSystems':" + SYSTEMS);
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.toString().contains("both beside and inside processJson"), reply::toString);
  }

  /** A model with several areas gives the same warning. */
  @Test
  void antiSurgeSystemsInAreasAreReportedAsNotApplied() {
    String area = "{'fluid':{'model':'SRK','temperature':298.15,'pressure':50.0,'components':{'methane':1.0}},'process':"
        + "[{'type':'Stream','name':'feed','properties':{'flowRate':[1000.0,'kg/hr']}},"
        + "{'type':'Separator','name':'V','inlet':'feed'}]}";
    JsonObject reply = run("'areas':{'A':" + area + ",'B':" + area.replace("feed", "feed2").replace("'V'", "'W'") + "},"
        + "'antiSurgeSystems':[{'name':'Export','area':'A','stages':[" + STAGE + "]}]", "");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertTrue(warnings(reply).contains("no surge protection for Comp. Use a single process area"), warnings(reply));
    assertTrue(warnings(reply).contains("Required unit 'Comp' was not found"), warnings(reply));
    assertFalse(
        reply.getAsJsonObject("data").getAsJsonObject("antiSurgeSystems").get("appliedInTransient").getAsBoolean());
  }

  /** A surgeMargin loop does protect the compressor, so the warning about missing protection must not appear. */
  @Test
  void surgeMarginLoopReplacesTheWarning() {
    JsonObject reply = run(compressorProcess(true) + "," + SURGE_LOOP + ",'antiSurgeSystems':" + SYSTEMS, "");
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertFalse(warnings(reply).contains("no surge protection"), warnings(reply));
    JsonArray margin = reply.getAsJsonObject("data").getAsJsonObject("transmitters").getAsJsonObject("ASC-PV")
        .getAsJsonArray("values");
    assertTrue(margin.get(20).getAsDouble() > margin.get(0).getAsDouble() + 0.1, margin::toString);
    JsonObject manual = run(compressorProcess(true) + ","
        + SURGE_LOOP.replace("'maxOutput':100", "'maxOutput':100,'mode':'MANUAL','manualOutput':0")
        + ",'antiSurgeSystems':" + SYSTEMS, "");
    assertEquals("success", manual.get("status").getAsString(), manual::toString);
    assertTrue(warnings(manual).contains("no surge protection for Comp"), manual::toString);
    JsonArray manualMargin = manual.getAsJsonObject("data").getAsJsonObject("transmitters").getAsJsonObject("ASC-PV")
        .getAsJsonArray("values");
    assertEquals(margin.get(0).getAsDouble(), manualMargin.get(0).getAsDouble(), 1.0e-8);
    assertTrue(margin.get(20).getAsDouble() > manualMargin.get(20).getAsDouble() + 0.1, manualMargin::toString);
  }

  /**
   * A wrong alarm, trip or start level stops the run with the reason, because a study without it would look protected.
   *
   * @param definition field of the process definition, or an empty text
   * @param extra request field, or an empty text
   * @param message part of the message
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
      "'alarms':[{'tag':'A','measurement':'levelFraction','source':'V','highhigh':0.8}] | '' | highhigh is not a known",
      "'alarms':[{'tag':'A','measurement':'levelFraction','source':'V'}] | '' | A has no limit",
      "'alarms':[{'tag':'A','measurement':'levelFraction','source':'V','low':0.8,'high':0.2}] | '' | must rise",
      "'alarms':[{'tag':'A','measurement':'levelFraction','source':'V','low':0.4,'high':0.5,'deadband':0.1}] | '' | deadband",
      "'alarms':[{'tag':'A','measurement':'levelFraction','source':'V','high':0.8,'delay_seconds':-1}] | '' | negative",
      "'alarms':[{'tag':'A','measurement':'levelFraction','source':'feed','high':0.8}] | '' | needs a separator",
      "'alarms':[{'tag':'A','measurement':'level','source':'V','high':0.8}] | '' | Unknown controlled measurement: level",
      "'alarms':{'tag':'A'} | '' | must be a JSON list",
      "'trips':[{'tag':'T','measurement':'levelFraction','source':'V','low':0.1,'high':0.8,'close':['X']}] | '' | either low or high",
      "'trips':[{'tag':'T','measurement':'levelFraction','source':'V','high':0.8}] | '' | close must be a JSON list",
      "'trips':[{'tag':'T','measurement':'levelFraction','source':'V','high':0.8,'close':[]}] | '' | has no valve",
      "'trips':[{'tag':'T','measurement':'levelFraction','source':'V','high':0.8,'close':['V']}] | '' | but not: V",
      "'trips':[{'tag':'T','measurement':'oilLevel_m','source':'V','high':0.8,'close':['V']}] | '' | ThreePhaseSeparator",
      "'' | 'initialLevels':[{'separator':'V','oilLevel_m':1,'interfaceLevel_m':0.5}] | must name a ThreePhaseSeparator",
      "'' | 'initialLevels':[{'separator':'V','oilLevel_m':0.4,'interfaceLevel_m':0.5}] | interfaceLevel_m <= oilLevel_m",
      "'' | 'initialLevels':[{'separator':'V','oilLevel_m':0.4}] | interfaceLevel_m must be a finite number",
      "'' | 'initialLevels':{'separator':'V'} | must be a JSON list"})
  void wrongProtectionOrStartLevelIsRefused(String definition, String extra, String message) {
    JsonObject reply = run(
        "'fluid':{'model':'SRK','temperature':303.15,'pressure':30.0,'components':{'methane':1.0}},"
            + "'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[60000.0,'kg/hr']}},"
            + "{'type':'Separator','name':'V','inlet':'feed'}]"
            + ("''".equals(definition) ? "" : ",'controlPhilosophy':{" + definition + "}"),
        "''".equals(extra) ? "" : extra);
    assertEquals("error", reply.get("status").getAsString(), reply::toString);
    assertTrue(reply.getAsJsonArray("errors").toString().replace("\\u003c", "<").contains(message), reply::toString);
  }

  /** Start levels above the vessel or without the phase in the feed are refused with the vessel name. */
  @ParameterizedTest
  @CsvSource({"2.5, 0.5, Initial levels must satisfy", "2.39, 0.5, minimum gas space", "1.0, 0.5, requested nonempty"})
  void startLevelsMustFitTheVesselAndTheFeed(double oil, double water, String message) {
    JsonObject reply = run(
        "'fluid':{'model':'SRK','temperature':303.15,'pressure':30.0,'components':{'methane':1.0}},"
            + "'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[60000.0,'kg/hr']}},"
            + "{'type':'ThreePhaseSeparator','name':'V','inlet':'feed',"
            + "'properties':{'internalDiameter':2.4,'separatorLength':12.0}}]",
        "'initialLevels':[{'separator':'V','oilLevel_m':" + oil + ",'interfaceLevel_m':" + water + "}]");
    assertEquals("INPUT_ERROR", reply.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString(),
        reply::toString);
    assertTrue(reply.toString().contains(message), reply::toString);
  }
}
