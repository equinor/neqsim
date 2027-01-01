package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link EngineeringValidator}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class EngineeringValidatorTest {

  @Test
  void testValidateProcessResults() {
    // Simulate a process result with some values
    String resultsJson = "{" + "\"status\": \"success\"," + "\"report\": {"
        + "  \"feed\": {\"temperature_C\": 25.0, \"pressure_bara\": 50.0},"
        + "  \"HP Sep\": {\"temperature_C\": 25.0, \"pressure_bara\": 50.0}" + "}" + "}";

    String result = EngineeringValidator.validate(resultsJson, "process");
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue(obj.has("verdict"), "Should return a verdict");
    assertTrue(obj.has("findings"), "Should return findings array");
    assertTrue(obj.get("passed").getAsBoolean());
    assertEquals("process", obj.get("validationContext").getAsString());
    assertEquals(0, obj.get("errors").getAsInt());
  }

  @Test
  void testValidateCompressor() {
    String compressorJson = "{" + "\"efficiency\": 0.82," + "\"compressionRatio\": 3.5,"
        + "\"inletTemperature_C\": 25.0," + "\"outletTemperature_C\": 150.0," + "\"power_kW\": 1500.0" + "}";

    String result = EngineeringValidator.validateEquipment(compressorJson, "compressor");
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue(obj.has("verdict"));
  }

  @Test
  void testInvalidJson() {
    String result = EngineeringValidator.validate("not json", "general");
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertFalse(obj.get("passed").getAsBoolean());
    assertEquals(1, obj.get("errors").getAsInt());
    assertEquals("PARSE_ERROR", obj.getAsJsonArray("findings").get(0).getAsJsonObject().get("code").getAsString());
    assertEquals("ERROR", obj.getAsJsonArray("findings").get(0).getAsJsonObject().get("severity").getAsString());
  }

  @Test
  void testWarningsRemainNonBlocking() {
    String result = EngineeringValidator.validate("{\"converged\":true,\"polytropicEfficiency\":0.40}", "compressor");
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();

    assertTrue(obj.get("passed").getAsBoolean());
    assertEquals(0, obj.get("errors").getAsInt());
    assertEquals(1, obj.get("warnings").getAsInt());
    assertTrue(obj.get("verdict").getAsString().startsWith("PASS_WITH_WARNINGS"));
    assertEquals("LOW_EFFICIENCY", obj.getAsJsonArray("findings").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testBlockingPhysicalAndConvergenceFindingsFail() {
    String result = EngineeringValidator.validate("{\"converged\":false,\"pressure\":-1.0,\"massBalanceError\":0.02}",
        "process");
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();

    assertFalse(obj.get("passed").getAsBoolean());
    assertEquals(3, obj.get("errors").getAsInt());
    String findings = obj.getAsJsonArray("findings").toString();
    assertTrue(findings.contains("NEGATIVE_PRESSURE"));
    assertTrue(findings.contains("MASS_BALANCE"));
    assertTrue(findings.contains("NOT_CONVERGED"));
  }

  @Test
  void testNestedEquipmentFieldsAreValidatedDeterministically() {
    String input = "{\"equipment\":{\"compressor\":{\"outletTemperature\":220.0," + "\"compressionRatio\":5.0}}}";
    JsonObject first = JsonParser.parseString(EngineeringValidator.validate(input, "process")).getAsJsonObject();
    JsonObject second = JsonParser.parseString(EngineeringValidator.validate(input, "process")).getAsJsonObject();

    assertEquals(first, second);
    assertTrue(first.get("passed").getAsBoolean());
    assertEquals(2, first.get("warnings").getAsInt());
    String findings = first.getAsJsonArray("findings").toString();
    assertTrue(findings.contains("HIGH_DISCHARGE_TEMP"));
    assertTrue(findings.contains("HIGH_COMPRESSION_RATIO"));
  }

  /**
   * Verifies that a pump, which reports its power in W, is not read as a compressor in kW (EvenSol/NeqSim-Colab#618).
   */
  @Test
  void testPumpPowerIsNotReportedAsCompressorPower() {
    String process = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":303.15,\"pressure\":20.0,"
        + "\"mixingRule\":\"classic\",\"components\":{\"methane\":0.80,\"nC10\":0.20}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[200000,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"sep\",\"inlet\":\"feed\"},"
        + "{\"type\":\"Pump\",\"name\":\"export pump\",\"inlet\":\"sep.liquidOut\","
        + "\"properties\":{\"outletPressure\":[60,\"bara\"]}}]}";
    String results = ProcessRunner.run(process);
    JsonObject pump = JsonParser.parseString(results).getAsJsonObject().getAsJsonObject("report")
        .getAsJsonObject("export pump");
    assertTrue(pump.get("power").getAsDouble() > 50000.0, "The pump must report its power in W for this test");

    String report = EngineeringValidator.validate(results, "process");

    assertFalse(report.contains("HIGH_POWER"), report);
  }

  /**
   * Verifies that every compressor is checked on its own and that the finding names the unit.
   */
  @Test
  void testCompressorsAreCheckedPerUnit() {
    String input = "{\"report\":{\"export pump\":{\"name\":\"export pump\",\"power\":152847.0},"
        + "\"K-1\":{\"name\":\"K-1\",\"power\":4000.0,\"polytropicEfficiency\":0.78},"
        + "\"K-2\":{\"name\":\"K-2\",\"power\":60000.0,\"polytropicEfficiency\":0.40}},"
        + "\"designReport\":{\"equipment\":[{\"name\":\"export pump\",\"type\":\"Pump\"},"
        + "{\"name\":\"K-1\",\"type\":\"Compressor\",\"sizingData\":{\"power_kW\":4000.0,\"compressionRatio\":5.0}},"
        + "{\"name\":\"K-2\",\"type\":\"Compressor\",\"sizingData\":{"
        + "\"power_kW\":60000.0,\"compressionRatio\":3.0}}]}}";

    JsonObject report = JsonParser.parseString(EngineeringValidator.validate(input, "process")).getAsJsonObject();
    assertEquals(3, report.get("totalFindings").getAsInt(), report.toString());
    assertTrue(messageOf(report, "HIGH_COMPRESSION_RATIO").startsWith("Compressor 'K-1'"));
    assertTrue(messageOf(report, "LOW_EFFICIENCY").startsWith("Compressor 'K-2'"));
    assertTrue(messageOf(report, "HIGH_POWER").startsWith("Compressor 'K-2' power 60000 kW"));
  }

  /**
   * Verifies the unit conversion of power values and the context rule for JSON without equipment types.
   */
  @Test
  void testCompressorPowerUnits() {
    String megawatt = "{\"power\":{\"value\":\"60\",\"unit\":\"MW\"}}";
    String watt = "{\"power\":{\"value\":\"152847\",\"unit\":\"W\"}}";
    assertTrue(EngineeringValidator.validateEquipment(megawatt, "compressor").contains("power 60000 kW"));
    assertFalse(EngineeringValidator.validateEquipment(watt, "compressor").contains("HIGH_POWER"));
    assertTrue(EngineeringValidator.validateEquipment("{\"power_kW\":60000}", "compressor").contains("HIGH_POWER"));
    assertTrue(EngineeringValidator
        .validateEquipment("{\"name\":\"K-1\",\"type\":\"centrifugal\",\"power\":60000}", "compressor")
        .contains("HIGH_POWER"));
    assertFalse(EngineeringValidator.validate("{\"power\":152847}", "process").contains("HIGH_POWER"));
    assertFalse(EngineeringValidator.validate("{\"pump\":{\"power\":152847}}", "compressor").contains("HIGH_POWER"));
    assertTrue(
        EngineeringValidator.validate("{\"export compressor\":{\"power\":60000}}", "process").contains("HIGH_POWER"));
  }

  /**
   * Finds the message of the first finding with a given code.
   *
   * @param report the validation report
   * @param code the finding code
   * @return the message, or an empty string if there is no such finding
   */
  private static String messageOf(JsonObject report, String code) {
    for (com.google.gson.JsonElement finding : report.getAsJsonArray("findings")) {
      if (code.equals(finding.getAsJsonObject().get("code").getAsString())) {
        return finding.getAsJsonObject().get("message").getAsString();
      }
    }
    return "";
  }

  /** The validator acts on the replies that the tools give, and does not approve what it has not checked. */
  @Nested
  class ResultValidation {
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
      JsonObject report = validate(process(
          ",{'type':'Separator','name':'S1','inlet':'feed'},{'type':'Compressor','name':'K1','inlet':'S1.gasOut',"
              + "'properties':{'outletPressure':12.0,'polytropicEfficiency':0.78}},{'type':'Cooler','name':'E1',"
              + "'inlet':'K1.outlet','properties':{'outletTemperature':300.0}},{'type':'ThrottlingValve','name':'V1',"
              + "'inlet':'E1.outlet','properties':{'outletPressure':10.0}}"),
          "process");
      assertEquals("[]", report.get("findings").toString());
      assertTrue(report.get("passed").getAsBoolean());
      assertEquals(report.getAsJsonArray("checks").size(), report.get("checksRun").getAsInt());
      for (String check : new String[] {"TEMPERATURE_RANGE", "PRESSURE_RANGE", "COMPRESSOR_PRESSURES",
          "VALVE_PRESSURES", "DUTY_SIGN", "MASS_BALANCE"}) {
        assertTrue(report.get("checks").toString().contains(check), check);
      }
    }

    /**
     * A negative outlet pressure is always below the inlet pressure, so it needs a check of its own.
     *
     * @param outletPressure valve outlet pressure in bara
     * @param found whether the pressure is reported
     */
    @ParameterizedTest
    @CsvSource({"-5.0, true", "0.0, true", "40.0, false"})
    void valveOutletPressureMustBeAboveAbsoluteZero(double outletPressure, boolean found) {
      JsonObject report = JsonParser
          .parseString(EngineeringValidator
              .validateEquipment("{\"inletPressure\":60.0,\"outletPressure\":" + outletPressure + "}", "valve"))
          .getAsJsonObject();
      assertEquals(found, report.get("findings").toString().contains("VALVE_OUTLET_PRESSURE"), report.toString());
      assertEquals(!found, report.get("passed").getAsBoolean(), report.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{'status':'success','converged':true}", "{'status':'error','errors':[{'code':'X'}]}",
        "{'qualityGate':{'verdict':'failed'}}", "{'data':{'converged':false}}", "{'massBalanceError':0.009}"})
    void neverApprovesWhatWasNotCheckedOrFailed(String result) {
      JsonObject report = validate(result.replace('\'', '"'), "process");
      assertFalse(report.get("passed").getAsBoolean());
      assertFalse(report.get("verdict").getAsString().startsWith("PASS"));
    }

    /** Partial duplication of data must not hide invalid results. */
    @Test
    void keepsDistinctNestedResults() {
      JsonObject report = validate(
          "{\"status\":\"success\",\"temperature_C\":20," + "\"data\":{\"temperature_C\":20,\"pressure_bara\":-5}}",
          "general");
      assertFalse(report.get("passed").getAsBoolean());
      assertTrue(report.toString().contains("NEGATIVE_PRESSURE"));
    }

    @Test
    void unitsAreConverted() {
      assertTrue(validate("{\"temperature_K\":193.15}", "general").toString().contains("LOW_TEMPERATURE"));
      assertFalse(validate("{\"temperature_K\":300.0}", "general").toString().contains("HIGH_DISCHARGE_TEMP"));
      assertTrue(validate("{\"pressure\":{\"value\":\"150\",\"unit\":\"MPa\"}}", "general").toString()
          .contains("VERY_HIGH_PRESSURE"));
    }
  }
}
