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
 * Checks that the antiSurgeSystems block controls the recycle valve in runDynamic (NeqSim-Colab issue 933).
 *
 * <p>
 * The model is an invented export compressor at constant speed with a discharge drum. The export valve closes to 40 %
 * in 30 s, which pushes the compressor towards surge.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
class DynamicAntiSurgeLoopsTest {
  private static final String STAGE = "{'name':'Stage 1','compressor':'Comp','suctionMixer':'Suction Mixer',"
      + "'aftercooler':'Aftercooler','coldRecycleValve':'Cold ASV','coldRecycle':'Cold Recycle'}";

  private static final String TURNDOWN = ",'events':[{'time_seconds':30,'unit':'Export',"
      + "'property':'percentValveOpening','value':40,'rampSeconds':30}]";

  /**
   * Writes the process definition.
   *
   * @param cv flow coefficient of the recycle valve
   * @param extra extra fields of the definition, or an empty text
   * @return process definition with single quotes
   */
  private static String model(double cv, String extra) {
    return "{'fluid':{'model':'SRK','temperature':298.15,'pressure':20.0,'components':{'methane':0.9,'ethane':0.1}},"
        + "'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[90000.0,'kg/hr']}},"
        + "{'type':'Mixer','name':'Suction Mixer','inlets':['feed','Cold Recycle.out']},"
        + "{'type':'Compressor','name':'Comp','inlet':'Suction Mixer.out','properties':{"
        + "'outletPressure':[40.0,'bara'],'speed':3000,'compressorChart':{"
        + "'chartType':'interpolate and extrapolate','headUnit':'kJ/kg','speeds':[3000,3500],"
        + "'flows':[[2800,7000,9958,11452],[3100,7745,11065,15491]],"
        + "'heads':[[35.6,32.0,29.1,26.2],[45.7,41.6,37.8,26.5]],"
        + "'polytropicEfficiencies':[[65,69,78,74],[65,69,78,66]],"
        + "'surgeCurve':{'active':true,'flow':[4780,5200],'head':[27.2,39.3]},"
        + "'stoneWallCurve':{'active':true,'flow':[11452,15491],'head':[26.2,26.5]},'useCompressorChart':true}}},"
        + "{'type':'Cooler','name':'Aftercooler','inlet':'Comp.out','properties':{'outTemperature':[303.15,'K']}},"
        + "{'type':'Separator','name':'Drum','inlet':'Aftercooler.out',"
        + "'properties':{'internalDiameter':4.0,'separatorLength':16.0}},"
        + "{'type':'Splitter','name':'Split','inlet':'Drum.gasOut','properties':{'splitFactors':[0.95,0.05]}},"
        + "{'type':'ThrottlingValve','name':'Cold ASV','inlet':'Split.splitStream_1',"
        + "'properties':{'outletPressure':[20.0,'bara'],'cv':" + cv + "}},"
        + "{'type':'Recycle','name':'Cold Recycle','inlet':'Cold ASV.out'},"
        + "{'type':'ThrottlingValve','name':'Export','inlet':'Split.splitStream_0',"
        + "'properties':{'outletPressure':[22.0,'bara']}}]" + extra + "}";
  }

  /**
   * Writes the anti-surge block with one stage.
   *
   * @param stageExtra extra fields of the stage, or an empty text
   * @return block with its name
   */
  private static String block(String stageExtra) {
    return ",'antiSurgeSystems':[{'name':'Export','stages':[" + STAGE.replace("}", stageExtra + "}") + "]}]";
  }

  /**
   * Runs a request.
   *
   * @param model process definition
   * @param duration simulated time in seconds
   * @param step time step in seconds
   * @param extra other request fields, or an empty text
   * @return parsed reply
   */
  private static JsonObject run(String model, double duration, double step, String extra) {
    String request = "{'duration_seconds':" + duration + ",'timeStep_seconds':" + step + ",'processJson':" + model
        + extra + "}";
    return JsonParser.parseString(DynamicRunner.run(request.replace('\'', '"'))).getAsJsonObject();
  }

  private static JsonObject system(JsonObject reply) {
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    return reply.getAsJsonObject("data").getAsJsonObject("antiSurgeSystems");
  }

  private static JsonObject loop(JsonObject reply) {
    return system(reply).getAsJsonArray("loops").get(0).getAsJsonObject();
  }

  private static double last(JsonObject loop, String key) {
    JsonArray values = loop.getAsJsonArray(key);
    return values.get(values.size() - 1).getAsDouble();
  }

  private static String gate(JsonObject reply) {
    return reply.getAsJsonObject("qualityGate").get("verdict").getAsString();
  }

  /** The valve opens in the turndown, the compressor stays out of surge, and the margin returns to the set point. */
  @Test
  void theBlockKeepsTheCompressorOutOfSurge() {
    JsonObject reply = run(model(400.0, block("")), 240, 0.25, TURNDOWN);
    JsonObject loop = loop(reply);
    assertTrue(system(reply).get("appliedInTransient").getAsBoolean());
    assertEquals("passed", gate(reply), () -> reply.get("warnings").toString());
    assertTrue(loop.get("minimumSurgeMargin").getAsDouble() > 0.0, loop::toString);
    assertEquals(0.10, last(loop, "surgeMargin"), 0.005);
    assertTrue(last(loop, "recycleValveOpening_percent") > 20.0);
    assertTrue(last(loop, "recycleFlow_kg_h") > 10000.0);
    int samples = reply.getAsJsonObject("data").getAsJsonArray("time_seconds").size();
    for (String key : new String[] {"surgeMargin", "recycleValveOpening_percent", "recycleFlow_kg_h"}) {
      assertEquals(samples, loop.getAsJsonArray(key).size(), key);
    }
  }

  /** The block gives the same result beside and inside the process definition. */
  @Test
  void theBlockCanStandBesideTheProcess() {
    JsonObject inside = run(model(400.0, block("")), 20, 0.25, "");
    JsonObject beside = run(model(400.0, ""), 20, 0.25, block(""));
    assertEquals(system(inside), system(beside));
    assertTrue(system(beside).get("appliedInTransient").getAsBoolean());
  }

  /** The control margin and the stroke time of the stage are used. */
  @Test
  void theStageSettingsAreUsed() {
    JsonObject reply = run(
        model(400.0,
            block(",'recycleDesign':{'controlMargin':0.2,'valvePressureDrop':10,"
                + "'pipingVolume':1,'requiredResponseTime':5},'valveStrokeTimes':{'hot':2,'cold':20}")),
        240, 0.25, TURNDOWN);
    JsonObject loop = loop(reply);
    assertEquals(0.2, loop.get("surgeMarginSetPoint").getAsDouble());
    assertEquals(0.2, last(loop, "surgeMargin"), 0.01);
    JsonArray opening = loop.getAsJsonArray("recycleValveOpening_percent");
    for (int i = 1; i < opening.size(); i++) {
      double move = Math.abs(opening.get(i).getAsDouble() - opening.get(i - 1).getAsDouble());
      assertTrue(move <= 100.0 / 20.0 * 0.25 + 1.0e-9, "moved " + move + " % in one step");
    }
  }

  /** A step that is too long makes the valve hunt. The reply must say so, because the margin is then not a result. */
  @Test
  void aLongStepIsReported() {
    JsonObject reply = run(model(400.0, block("")), 240, 1.0, TURNDOWN);
    String warnings = reply.get("warnings").toString();
    assertEquals("warning", gate(reply));
    assertTrue(warnings.contains("Cold ASV is hunting"), warnings);
    assertTrue(warnings.contains("shorter timeStep_seconds"), warnings);
  }

  /** A valve that is too small is reported, with the margin that was reached. */
  @Test
  void aSmallValveIsReported() {
    JsonObject reply = run(model(150.0, block("")), 240, 0.25, TURNDOWN);
    String warnings = reply.get("warnings").toString();
    assertEquals("warning", gate(reply));
    assertTrue(warnings.contains("at or below the surge line"), warnings);
    assertTrue(warnings.contains("Cold ASV is fully open at the end"), warnings);
    assertEquals(100.0, last(loop(reply), "recycleValveOpening_percent"), 1.0e-6);
  }

  /** A declared surgeMargin loop has its own tuning, so it replaces the loop of the block. */
  @Test
  void aDeclaredSurgeLoopReplacesTheBlock() {
    JsonObject reply = run(model(400.0,
        block("") + ",'controlPhilosophy':{'loops':[{'tag':'ASC','measurement':'surgeMargin','source':'Comp',"
            + "'actuator':'Cold ASV','setpoint':0.1,'reverseActing':true,'kp':30,'ti_seconds':5,'minOutput':0,"
            + "'maxOutput':100}]}"),
        10, 0.25, "");
    assertFalse(system(reply).has("loops"));
    assertFalse(reply.get("warnings").toString().contains("no surge protection"), reply::toString);
  }

  /**
   * A stage that cannot be controlled is reported with the reason, and the valve keeps its opening.
   *
   * @param stage extra fields of the stage, or an empty text
   * @param definition extra fields of the definition, or an empty text
   * @param message reason in the warning
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      ",'recycleDesign':{'controlMargin':-0.1,'valvePressureDrop':10,'pipingVolume':1,'requiredResponseTime':5} | `` | controlMargin must be a positive number",
      "`` | ,'controlPhilosophy':{'loops':[{'tag':'PC','measurement':'pressure_bara','source':'Drum.gasOut','actuator':'Cold ASV','setpoint':25,'reverseActing':false,'kp':1,'ti_seconds':50}]} | Cold ASV already has another controller"})
  void aStageWithoutControlIsReported(String stage, String definition, String message) {
    JsonObject reply = run(model(400.0, block(stage) + definition), 5, 0.25, "");
    String warnings = reply.get("warnings").toString();
    assertFalse(system(reply).get("appliedInTransient").getAsBoolean());
    assertFalse(system(reply).has("loops"));
    assertEquals("warning", gate(reply));
    assertTrue(warnings.contains("no surge protection for Comp") && warnings.contains(message), warnings);
  }

  /** A splitter with a prescribed split gives the recycle flow itself, so the valve cannot protect the compressor. */
  @Test
  void aPrescribedSplitIsReported() {
    String model = model(400.0, block("")).replace("[0.95,0.05]",
        "[0.95,0.05],'transientSplitMode':'PRESCRIBED_SPLIT'");
    JsonObject reply = run(model, 5, 0.25, "");
    String warnings = reply.get("warnings").toString();
    assertFalse(system(reply).get("appliedInTransient").getAsBoolean());
    assertTrue(warnings.contains("Split prescribes the split, so Cold ASV cannot set"), warnings);
  }

  /** Empty cold equipment names must not hide a complete hot path. */
  @Test
  void blankColdNamesUseBoundHotPath() {
    String stage = block("").replace("coldRecycle", "hotRecycle").replace("'hotRecycleValve'",
        "'coldRecycleValve':'  ','coldRecycle':'','hotRecycleValve'");
    JsonObject reply = run(model(400.0, stage), 5, 0.25, "");
    assertTrue(system(reply).get("appliedInTransient").getAsBoolean());
    JsonArray opening = loop(reply).getAsJsonArray("recycleValveOpening_percent");
    assertEquals(12.5, opening.get(0).getAsDouble() - opening.get(1).getAsDouble(), 1.0e-9);
  }

  /** A hot recycle valve is used when the stage has no cold recycle path. */
  @Test
  void aHotRecycleValveIsUsedAlone() {
    JsonObject reply = run(model(400.0, block("").replace("coldRecycle", "hotRecycle")), 5, 0.25, "");
    assertTrue(system(reply).get("appliedInTransient").getAsBoolean());
    JsonArray opening = loop(reply).getAsJsonArray("recycleValveOpening_percent");
    assertEquals(100.0 / 2.0 * 0.25, opening.get(0).getAsDouble() - opening.get(1).getAsDouble(), 1.0e-9,
        "the hot valve moves with its default stroke time of 2 s");
  }

  /** A padded name must report the same applied controller as the steady-state binding. */
  @Test
  void whitespaceInCompressorNameKeepsAppliedStatus() {
    String stage = block("").replace("coldRecycle", "hotRecycle");
    JsonObject expected = run(model(400.0, stage), 5, 0.25, "");
    JsonObject padded = run(model(400.0, stage.replace("'compressor':'Comp'", "'compressor':' Comp '")), 5, 0.25, "");
    assertTrue(system(padded).get("appliedInTransient").getAsBoolean());
    assertEquals(gate(expected), gate(padded));
    assertEquals(loop(expected), loop(padded));
    assertEquals(expected.get("warnings"), padded.get("warnings"));
  }

  /** An event on the recycle valve holds its opening, also in surge, and ends the control with a warning. */
  @Test
  void anEventOnTheRecycleValveEndsTheControl() {
    String events = TURNDOWN.replace("[{'time_seconds':30",
        "[{'time_seconds':1,'unit':'Cold ASV','property':'percentValveOpening','value':30},{'time_seconds':30");
    JsonObject reply = run(model(400.0, block("")), 240, 0.25, events);
    String warnings = reply.get("warnings").toString();
    assertEquals(30.0, last(loop(reply), "recycleValveOpening_percent"), 1.0e-9);
    assertTrue(last(loop(reply), "surgeMargin") < 0.0, "the compressor is in surge without the control");
    assertTrue(warnings.contains("set Cold ASV by hand at 1.0 s"), warnings);
    assertTrue(warnings.contains("at or below the surge line"), warnings);
  }

  /** Two stages for one compressor cannot both control it, and the reply says which one counts. */
  @Test
  void aSecondStageForTheCompressorIsReported() {
    String second = STAGE.replace("Cold ASV", "Export");
    JsonObject reply = run(model(400.0, block("").replace("}]}]", "}," + second + "]}]")), 5, 0.25, "");
    assertEquals(1, system(reply).getAsJsonArray("loops").size());
    assertTrue(reply.get("warnings").toString().contains("only the first of its stages"), reply::toString);
  }

  /** The speed control of the block does not act in the transient, and the reply says so. */
  @Test
  void speedControlIsReportedAsNotUsed() {
    JsonObject reply = run(model(400.0, block(",'speedControl':{'dischargePressureSetPoint':26}")), 5, 0.25, "");
    assertTrue(reply.get("warnings").toString().contains("speedControl of antiSurgeSystems does not act"));
  }
}
