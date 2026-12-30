package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for the stateless closed-loop automation methods on {@link AutomationRunner} — {@code runLoop} (build-once /
 * sweep-many) and {@code getAdjustableParameters}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class AutomationLoopRunnerTest {

  /** A small compressor process with an adjustable discharge pressure. */
  private static String compressorProcessJson() {
    return "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15," + "  \"pressure\": 50.0,"
        + "  \"mixingRule\": \"classic\","
        + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Compressor\", \"name\": \"Compressor\", \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": [100.0, \"bara\"]}}" + "]" + "}";
  }

  @Test
  void testRunLoopSweepsAllTrials() {
    String trials = "[{\"Compressor.outletPressure\": 90.0}," + "{\"Compressor.outletPressure\": 110.0},"
        + "{\"Compressor.outletPressure\": 130.0}]";
    String readbacks = "[\"Compressor.power\"]";

    String result = AutomationRunner.runLoop(compressorProcessJson(), trials, readbacks, "bara", "kW");
    assertNotNull(result);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), "runLoop failed: " + result);

    JsonObject data = root.getAsJsonObject("data");
    assertEquals(3, data.get("trialCount").getAsInt());
    assertTrue(data.has("feasibleCount"));
    JsonArray trialResults = data.getAsJsonArray("trials");
    assertEquals(3, trialResults.size());

    // Each trial carries its index and a feasible flag from evaluate().
    for (int i = 0; i < trialResults.size(); i++) {
      JsonObject trial = trialResults.get(i).getAsJsonObject();
      assertEquals(i, trial.get("trialIndex").getAsInt());
      assertTrue(trial.has("feasible"), "Trial should expose feasible flag");
    }
  }

  @Test
  void testRunLoopBadAddressDegradesSingleTrial() {
    // One good trial, one with an unknown address — the bad one must not crash the sweep.
    String trials = "[{\"Compressor.outletPressure\": 110.0}," + "{\"NoSuchUnit.outletPressure\": 120.0}]";
    String result = AutomationRunner.runLoop(compressorProcessJson(), trials, "[]", "bara", null);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString());
    JsonArray trialResults = root.getAsJsonObject("data").getAsJsonArray("trials");
    assertEquals(2, trialResults.size());
    // The second trial should have rejected the bad setpoint rather than throwing.
    JsonObject badTrial = trialResults.get(1).getAsJsonObject();
    assertTrue(badTrial.has("setpointsRejected"));
  }

  @Test
  void testRunLoopNullProcessIsError() {
    String result = AutomationRunner.runLoop(null, "[]", "[]", null, null);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", root.get("status").getAsString());
  }

  @Test
  void testRunLoopNullTrialsIsError() {
    String result = AutomationRunner.runLoop(compressorProcessJson(), null, "[]", null, null);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", root.get("status").getAsString());
  }

  @Test
  void testGetAdjustableParameters() {
    String result = AutomationRunner.getAdjustableParameters(compressorProcessJson());
    assertNotNull(result);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), "getAdjustableParameters failed: " + result);
    JsonObject data = root.getAsJsonObject("data");
    JsonArray parameters = data.getAsJsonArray("parameters");
    assertEquals(parameters.size(), data.get("count").getAsInt());
    assertTrue(parameters.size() > 0, "Should expose at least one adjustable parameter");

    JsonObject compressorPressure = null;
    for (int index = 0; index < parameters.size(); index++) {
      JsonObject parameter = parameters.get(index).getAsJsonObject();
      if ("Compressor.outletPressure".equals(parameter.get("address").getAsString())) {
        compressorPressure = parameter;
        break;
      }
    }
    assertNotNull(compressorPressure, "Should expose the canonical compressor pressure address");
    assertEquals("bara", compressorPressure.get("unit").getAsString());
    assertTrue(compressorPressure.has("lowerBound"));
    assertTrue(compressorPressure.has("upperBound"));
    assertEquals("Compressor", compressorPressure.get("targetUnitName").getAsString());
    assertEquals("outletPressure", compressorPressure.get("targetProperty").getAsString());
    assertEquals("INPUT_VARIABLE", compressorPressure.get("source").getAsString());
  }

  @Test
  void testGetAdjustableParametersNullIsError() {
    String result = AutomationRunner.getAdjustableParameters(null);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", root.get("status").getAsString());
  }

  /** An unknown unit name is refused and never replaced by the name of other equipment. */
  @Nested
  class UnknownUnitName {
    private static final String MODEL = "{'fluid':{'model':'SRK','temperature':303.15,'pressure':5.0,"
        + "'mixingRule':'classic','components':{'methane':0.9,'ethane':0.07,'propane':0.03}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[20000.0,'kg/hr']}},"
        + "{'type':'Compressor','name':'LP compressor','inlet':'feed','properties':{'outletPressure':[20.0,'bara']}},"
        + "{'type':'Cooler','name':'cooler','inlet':'LP compressor.outlet','properties':{'outTemperature':[35.0,'C']}},"
        + "{'type':'Compressor','name':'MP compressor','inlet':'cooler.outlet',"
        + "'properties':{'outletPressure':[80.0,'bara']}}]}";

    private static JsonObject parse(String json) {
      return JsonParser.parseString(json).getAsJsonObject();
    }

    private static JsonObject study(String address, String values, String output) {
      return parse(ParametricStudyRunner
          .run(("{'baseProcess':" + MODEL + ",'sweeps':[{'address':'" + address + "','unit':'bara','values':[" + values
              + "]}],'outputs':[{'address':'" + output + "','unit':'kW'}]}").replace('\'', '"')));
    }

    private static String verdict(JsonObject response) {
      return response.getAsJsonObject("qualityGate").get("verdict").getAsString();
    }

    @Test
    void readAndWriteNeedTheRightUnit() {
      String model = MODEL.replace('\'', '"');
      JsonObject read = parse(AutomationRunner.getVariable(model, "HP compressor.power", "kW"));
      assertEquals("failed", verdict(read), read.toString());
      assertTrue(read.toString().contains("LP compressor"), read.toString());
      JsonObject write = parse(
          AutomationRunner.setVariableAndRun(model, "HP compressor.outletPressure", 100.0, "bara"));
      assertEquals("failed", verdict(write), write.toString());
      assertFalse(write.has("simulationReport"));
      assertEquals("passed", verdict(parse(AutomationRunner.getVariable(model, "lp  compressor.power", "kW"))));
    }

    @Test
    void sweepAcceptsAnEquipmentObject() {
      JsonObject response = parse(ParametricStudyRunner.run((MODEL.replace("'process':[", "'process':{'equipment':[")
          .replaceAll("]}$", "]}}").replaceAll("^", "{'baseProcess':")
          + ",'sweeps':[{'address':'LP compressor.outletPressure','unit':'bara','values':[20,30]}],"
          + "'outputs':[{'address':'LP compressor.power','unit':'kW'}]}").replace('\'', '"')));
      assertEquals("success", response.get("status").getAsString(), response.toString());
    }

    @Test
    void loopReportsTheRefusedSetpoint() {
      JsonObject loop = parse(AutomationRunner.runLoop(MODEL.replace('\'', '"'),
          "[{\"HP compressor.outletPressure\":30},{\"LP compressor.outletPressure\":30}]", "[\"MP compressor.power\"]",
          "bara", "kW"));
      assertEquals(1, loop.get("feasibleCount").getAsInt());
      assertEquals("warning", verdict(loop));
      assertTrue(loop.get("warnings").toString().contains("HP compressor.outletPressure: "));
    }

    @Test
    void studyStopsBeforeTheFirstCase() {
      JsonObject sweep = study("HP compressor.outletPressure", "15,30", "LP compressor.power");
      assertEquals("UNKNOWN_ADDRESS", sweep.getAsJsonObject("error").get("code").getAsString());
      assertTrue(sweep.toString().contains("Did you mean"), sweep.toString());
      JsonObject output = study("LP compressor.outletPressure", "15,30", "HP compressor.power");
      assertEquals("UNKNOWN_ADDRESS", output.getAsJsonObject("error").get("code").getAsString());
    }

    @Test
    void studyWithoutResultsIsNotPassed() {
      JsonObject wrongProperty = study("LP compressor.outletPresure", "15,30", "LP compressor.power");
      assertEquals("error", wrongProperty.get("status").getAsString());
      assertEquals("NO_CASE_CONVERGED", wrongProperty.get("code").getAsString());
      assertEquals("failed", verdict(wrongProperty));

      JsonObject wrongOutput = study("LP compressor.outletPressure", "15,30", "LP compressor.powr");
      assertEquals(2, wrongOutput.get("convergedCases").getAsInt());
      assertEquals("OUTPUT_NOT_READABLE", wrongOutput.get("code").getAsString());
      assertEquals("failed", verdict(wrongOutput));

      JsonObject right = study("LP compressor.outletPressure", "15,30", "LP compressor.power");
      assertEquals("success", right.get("status").getAsString());
      assertFalse(right.has("code"));
    }
  }

  /** The cases decide the status of a parametric study. One wrong output name is a warning (NeqSim-Colab issue 947). */
  @Nested
  class StudyStatus {
    private static final String POWER = "{'address':'K.power','unit':'kW'}";
    private static final String UNKNOWN = "{'address':'K.outTemperature','unit':'C'}";

    /** Runs a study of one compressor with a feed rate in kg/hr. */
    private static JsonObject study(double feedRate, String address, String unit, String values, String outputs) {
      String model = "{'fluid':{'model':'SRK','temperature':298.15,'pressure':20.0,'mixingRule':'classic',"
          + "'components':{'methane':0.9,'ethane':0.1}},'process':[{'type':'Stream','name':'feed','properties':{"
          + "'flowRate':[" + feedRate + ",'kg/hr']}},{'type':'Compressor','name':'K','inlet':'feed',"
          + "'properties':{'outletPressure':[60.0,'bara'],'isentropicEfficiency':0.78}}]}";
      String json = "{'baseProcess':" + model + ",'sweeps':[{'address':'" + address + "','unit':'" + unit
          + "','values':[" + values + "]}],'outputs':[" + outputs + "]}";
      return JsonParser.parseString(ParametricStudyRunner.run(json.replace('\'', '"'))).getAsJsonObject();
    }

    private static JsonObject caseOf(JsonObject study, int index) {
      return study.getAsJsonArray("cases").get(index).getAsJsonObject();
    }

    private static String verdict(JsonObject study) {
      return study.getAsJsonObject("qualityGate").get("verdict").getAsString();
    }

    @Test
    void unknownOutputIsAWarningAndKeepsTheOtherOutputs() {
      JsonObject right = study(250000.0, "K.outletPressure", "bara", "60,80", POWER);
      JsonObject study = study(250000.0, "K.outletPressure", "bara", "60,80", POWER + "," + UNKNOWN);
      assertEquals("success", study.get("status").getAsString(), study.toString());
      assertFalse(study.has("code"));
      assertEquals("warning", verdict(study));
      assertEquals(1, study.getAsJsonArray("warnings").size(), "one warning for the study, not one for each case");
      assertTrue(study.get("warnings").toString().contains("Did you mean 'K.outletTemperature'?"), study.toString());
      for (int i = 0; i < 2; i++) {
        assertEquals(caseOf(right, i).get("outputs"), caseOf(study, i).get("outputs"));
        assertTrue(caseOf(study, i).getAsJsonObject("outputErrors").has("K.outTemperature"));
      }
      assertEquals(right.get("outputSummary"), study.get("outputSummary"));

      JsonObject unread = study.getAsJsonArray("unreadOutputs").get(0).getAsJsonObject();
      assertEquals("K.outTemperature", unread.get("address").getAsString());
      assertEquals(2, unread.get("casesWithoutValue").getAsInt());
      assertTrue(unread.get("unitAddresses").toString().contains("\"K.power\""), unread.toString());
      assertFalse(right.has("unreadOutputs") || right.has("warnings") || caseOf(right, 0).has("outputErrors"));
    }

    /** A power in bar was given in W under the label bar, with a passed gate (NeqSim-Colab issue 1016). */
    @Test
    void outputUnitOfAnotherQuantityStopsTheStudy() {
      for (String unit : new String[] {"bar", "C", "m3/hr", "banana"}) {
        JsonObject study = study(250000.0, "K.outletPressure", "bara", "60,80",
            "{'address':'K.outletTemperature','unit':'C'},{'address':'K.power','unit':'" + unit + "'}");
        assertEquals("error", study.get("status").getAsString(), study.toString());
        JsonObject error = study.getAsJsonObject("error");
        assertEquals("UNSUPPORTED_UNIT", error.get("code").getAsString());
        String message = error.get("message").getAsString();
        assertTrue(message.contains("K.power") && message.contains("'" + unit + "' is not a power unit"), message);
        assertFalse(study.has("cases"), "no numbers under a wrong unit");
      }
    }

    @Test
    void sweepUnitOfAnotherQuantityStopsTheStudy() {
      JsonObject study = study(250000.0, "K.outletPressure", "kW", "60,80", POWER);
      JsonObject error = study.getAsJsonObject("error");
      assertEquals("UNSUPPORTED_UNIT", error.get("code").getAsString(), study.toString());
      assertTrue(error.get("message").getAsString().contains("Input 'K.outletPressure'"), study.toString());
    }

    @Test
    void unitsOfTheOutputsAreNamed() {
      double kilowatt = powerIn("kW", "kW");
      assertEquals(1000.0 * kilowatt, powerIn("W", "W"), 1.0e-6 * kilowatt);
      assertEquals(0.001 * kilowatt, powerIn("MW", "MW"), 1.0e-9 * kilowatt);
      assertEquals(1000.0 * kilowatt, powerIn("", "W"), 1.0e-6 * kilowatt);
    }

    /** A sweep in percent is physically the same as one in fractional efficiency. */
    @Test
    void percentEfficiencySweepMatchesFraction() {
      JsonObject percent = study(250000.0, "K.isentropicEfficiency", "%", "80,120", POWER);
      JsonObject fraction = study(250000.0, "K.isentropicEfficiency", "fraction", "0.8,1.2", POWER);
      assertTrue(caseOf(percent, 0).get("converged").getAsBoolean(), percent.toString());
      assertFalse(caseOf(percent, 1).get("converged").getAsBoolean(), percent.toString());
      assertEquals(caseOf(fraction, 0).getAsJsonObject("outputs"), caseOf(percent, 0).getAsJsonObject("outputs"));
      assertEquals(1,
          percent.getAsJsonObject("outputSummary").getAsJsonObject("K.power").get("sampleCount").getAsInt());
    }

    /** Runs a study with a power output and checks the unit that the reply names. */
    private static double powerIn(String unit, String expectedUnit) {
      JsonObject study = study(250000.0, "K.outletPressure", "bara", "60",
          "{'address':'K.power','unit':'" + unit + "'}");
      assertEquals("success", study.get("status").getAsString(), study.toString());
      assertEquals(expectedUnit, study.getAsJsonObject("outputUnits").get("K.power").getAsString());
      assertEquals(expectedUnit,
          study.getAsJsonObject("outputSummary").getAsJsonObject("K.power").get("unit").getAsString());
      return caseOf(study, 0).getAsJsonObject("outputs").get("K.power").getAsDouble();
    }

    @Test
    void studyWithoutAnyOutputValueFails() {
      JsonObject study = study(250000.0, "K.outletPressure", "bara", "60", UNKNOWN + ",{'address':'K.powr'}");
      assertEquals("OUTPUT_NOT_READABLE", study.get("code").getAsString(), study.toString());
      assertEquals("failed", verdict(study));
      assertTrue(study.get("message").getAsString().contains("K.powr"), study.toString());
      assertTrue(study.get("message").getAsString().contains("K.outTemperature"), study.toString());
    }

    @Test
    void impossibleSweepValuesAreRefusedAndTold() {
      JsonObject flow = study(1000.0, "feed.flowRate", "kg/hr", "-1000,0,1000", POWER);
      assertEquals("success", flow.get("status").getAsString(), flow.toString());
      assertEquals("warning", verdict(flow));
      assertEquals(1, flow.get("failedCases").getAsInt());
      assertFalse(caseOf(flow, 0).get("converged").getAsBoolean());
      assertTrue(caseOf(flow, 0).get("error").getAsString().contains("physical limits"), flow.toString());
      assertEquals(0.0, caseOf(flow, 1).getAsJsonObject("outputs").get("K.power").getAsDouble(), 1.0e-9);
      assertEquals(2, flow.getAsJsonObject("outputSummary").getAsJsonObject("K.power").get("sampleCount").getAsInt());

      JsonObject efficiency = study(1000.0, "K.isentropicEfficiency", "", "0.7,1.2", POWER);
      assertTrue(caseOf(efficiency, 0).get("converged").getAsBoolean(), efficiency.toString());
      assertFalse(caseOf(efficiency, 1).get("converged").getAsBoolean(), efficiency.toString());
    }

    @Test
    void negativeFeedInTheBaseProcessIsRefused() {
      JsonObject study = study(-250000.0, "K.outletPressure", "bara", "60,80", POWER);
      assertEquals("NO_CASE_CONVERGED", study.get("code").getAsString(), study.toString());
      assertTrue(study.get("message").getAsString().contains("NEGATIVE_FLOW_RATE"), study.toString());
      assertEquals("success", study(0.0, "K.outletPressure", "bara", "60", POWER).get("status").getAsString());
    }

    @Test
    void processJsonNameInASweepGetsTheAddressName() {
      JsonObject study = study(1000.0, "K.outPressure", "bara", "60", POWER);
      assertEquals("NO_CASE_CONVERGED", study.get("code").getAsString());
      assertTrue(study.get("message").getAsString().contains("Did you mean 'K.outletPressure'?"), study.toString());
    }
  }
}
