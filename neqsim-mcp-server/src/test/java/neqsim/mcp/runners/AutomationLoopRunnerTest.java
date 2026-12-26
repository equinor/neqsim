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
}
