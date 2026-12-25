package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The validator acts on the replies that the tools give, and does not approve what it has not checked. */
class ResultValidationTest {
  private static final String FEED = "{'fluid':{'model':'SRK','temperature':300.0,'pressure':5.0,"
      + "'mixingRule':'classic','components':{'methane':0.85,'ethane':0.10,'propane':0.05}},'process':["
      + "{'type':'Stream','name':'feed','properties':{'flowRate':[100000.0,'kg/hr']}}";

  private static JsonObject validate(String result, String context) {
    return JsonParser.parseString(EngineeringValidator.validate(result, context)).getAsJsonObject();
  }

  private static String process(String units) {
    return ProcessRunner.run((FEED + units + "]}").replace('\'', '"'));
  }

  private static String flash(double temperature, double pressure) {
    return FlashRunner.run(
        ("{'components':{'methane':0.85,'propane':0.15},'model':'SRK','flashType':'TP'," + "'temperature':{'value':"
            + temperature + ",'unit':'C'},'pressure':{'value':" + pressure + ",'unit':'bara'}}").replace('\'', '"'));
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
      "'ThrottlingValve','name':'V1','inlet':'feed','properties':{'outletPressure':50.0} | VALVE_NO_DP | false",
      "'Compressor','name':'K1','inlet':'feed','properties':{'outletPressure':3.0} | PRESSURE_DECREASE | false",
      "'Compressor','name':'K1','inlet':'feed','properties':{'outletPressure':100.0} | HIGH_DISCHARGE_TEMP | true",
      "'Compressor','name':'K1','inlet':'feed','properties':{'outletPressure':100.0} | HIGH_COMPRESSION_RATIO | true",
      "'Cooler','name':'E1','inlet':'feed','properties':{'outletTemperature':193.15} | LOW_TEMPERATURE | true",
      "'Cooler','name':'E1','inlet':'feed','properties':{'outletTemperature':350.0} | COOLER_ADDS_HEAT | true"})
  void rulesActOnRealProcessReplies(String unit, String code, boolean passed) {
    JsonObject report = validate(process(",{'type':" + unit + "}"), "process");
    assertTrue(report.get("findings").toString().contains(code), report.toString());
    assertEquals(passed, report.get("passed").getAsBoolean());
  }

  @Test
  void rulesActOnFlashAndPipelineReplies() {
    assertTrue(validate(flash(-80.0, 60.0), "general").toString().contains("LOW_TEMPERATURE"));
    assertTrue(validate(flash(25.0, 1500.0), "general").toString().contains("VERY_HIGH_PRESSURE"));
    String pipe = PipelineRunner.run(("{'model':'SRK','temperature_C':20.0,'pressure_bara':40.0,"
        + "'components':{'methane':0.9,'ethane':0.1},'flowRate':{'value':9000.0,'unit':'kg/hr'},"
        + "'pipe':{'diameter_m':0.1,'length_m':8000.0,'elevation_m':0.0}}").replace('\'', '"'));
    assertTrue(validate(pipe, "pipeline").toString().contains("HIGH_DP_RATIO"));
  }

  @Test
  void aNormalProcessPassesWithTheNumberOfChecks() {
    JsonObject report = validate(
        process(",{'type':'Separator','name':'S1','inlet':'feed'},{'type':'Compressor','name':'K1','inlet':'S1.gasOut',"
            + "'properties':{'outletPressure':12.0,'polytropicEfficiency':0.78}},{'type':'Cooler','name':'E1',"
            + "'inlet':'K1.outlet','properties':{'outletTemperature':300.0}},{'type':'ThrottlingValve','name':'V1',"
            + "'inlet':'E1.outlet','properties':{'outletPressure':10.0}}"),
        "process");
    assertEquals("[]", report.get("findings").toString());
    assertTrue(report.get("passed").getAsBoolean());
    assertEquals(report.getAsJsonArray("checks").size(), report.get("checksRun").getAsInt());
    for (String check : new String[] {"TEMPERATURE_RANGE", "PRESSURE_RANGE", "COMPRESSOR_PRESSURES", "VALVE_PRESSURES",
        "DUTY_SIGN", "MASS_BALANCE"}) {
      assertTrue(report.get("checks").toString().contains(check), check);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{'status':'success','converged':true}", "{'status':'error','errors':[{'code':'X'}]}",
      "{'qualityGate':{'verdict':'failed'}}", "{'data':{'converged':false}}", "{'massBalanceError':0.009}"})
  void neverApprovesWhatWasNotCheckedOrFailed(String result) {
    JsonObject report = validate(result.replace('\'', '"'), "process");
    assertFalse(report.get("passed").getAsBoolean());
    assertFalse(report.get("verdict").getAsString().startsWith("PASS"));
  }

  @Test
  void unitsAreConverted() {
    assertTrue(validate("{\"temperature_K\":193.15}", "general").toString().contains("LOW_TEMPERATURE"));
    assertFalse(validate("{\"temperature_K\":300.0}", "general").toString().contains("HIGH_DISCHARGE_TEMP"));
    assertTrue(validate("{\"pressure\":{\"value\":\"150\",\"unit\":\"MPa\"}}", "general").toString()
        .contains("VERY_HIGH_PRESSURE"));
  }
}
