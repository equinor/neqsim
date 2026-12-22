package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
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
    assertTrue(EngineeringValidator.validate("{\"export compressor\":{\"power\":60000}}", "process")
        .contains("HIGH_POWER"));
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
}
