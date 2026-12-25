package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

/** An unknown unit name is refused and never replaced by the name of other equipment. */
class UnknownUnitNameTest {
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
    JsonObject write = parse(AutomationRunner.setVariableAndRun(model, "HP compressor.outletPressure", 100.0, "bara"));
    assertEquals("failed", verdict(write), write.toString());
    assertFalse(write.has("simulationReport"));
    assertEquals("passed", verdict(parse(AutomationRunner.getVariable(model, "lp  compressor.power", "kW"))));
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
