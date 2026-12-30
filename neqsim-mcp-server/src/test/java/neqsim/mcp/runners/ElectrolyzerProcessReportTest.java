package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * MCP regression for the two electrolyzer product ports and report (Colab #979).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ElectrolyzerProcessReportTest {
  /** Synthetic, power-driven electrolyzer and both real product streams. */
  private static final String DEFINITION = """
      {"includeOperatingReport":true,"fluid":{"model":"SRK","components":{"water":1},
      "temperature":298.15,"pressure":10,"mixingRule":"classic"},"process":[
      {"type":"Stream","name":"feed","properties":{"flowRate":[1000,"kg/hr"]}},
      {"type":"Electrolyzer","name":"PEM unit","inlet":"feed","properties":{
      "technology":"PEM","availablePower":5000000,"stackActiveArea":1388888.8888888889}},
      {"type":"Stream","name":"hydrogen out","inlet":"PEM unit.hydrogen"},
      {"type":"Stream","name":"oxygen out","inlet":"PEM unit.oxygen"}]}
      """;

  /** Both product rates and the independently checked stack power and specific energy are reported. */
  @Test
  void reportIncludesTheTwoProductsAndStackPower() {
    JsonObject response = JsonParser.parseString(ProcessRunner.run(DEFINITION)).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response::toString);
    assertFalse("failed".equals(response.getAsJsonObject("qualityGate").get("verdict").getAsString()),
        response::toString);
    JsonObject report = response.getAsJsonObject("operatingReport");
    JsonObject stack = report.getAsJsonObject("equipment").getAsJsonObject("PEM unit");
    assertEquals(5000.0, stack.get("stackPower_kW").getAsDouble(), 1e-6);
    assertEquals(67.9067, stack.get("hydrogenFlow_kg_h").getAsDouble(), 0.001);
    assertEquals(538.9252, stack.get("oxygenFlow_kg_h").getAsDouble(), 0.001);
    assertEquals(73.63, stack.get("specificEnergy_kWh_per_kg_H2").getAsDouble(), 0.01);
    JsonObject streams = report.getAsJsonObject("streams");
    assertTrue(streams.has("PEM unit.outlet"), report::toString);
    assertTrue(streams.has("PEM unit.oxygenOut"), report::toString);
  }

  /**
   * A voltage that cannot split water fails the run, and one below the thermoneutral voltage gives a warning.
   *
   * @param voltage cell voltage in V
   * @param status expected status
   * @param verdict expected quality gate
   */
  @ParameterizedTest
  @CsvSource({"1.8,success,passed", "1.3,success,warning", "0.9,error,failed", "-1.8,error,failed"})
  void cellVoltageDecidesTheQualityGate(double voltage, String status, String verdict) {
    String definition = DEFINITION.replace("\"technology\":\"PEM\",",
        "\"technology\":\"PEM\",\"cellVoltage\":" + voltage + ",");
    JsonObject response = JsonParser.parseString(ProcessRunner.run(definition)).getAsJsonObject();
    assertEquals(status, response.get("status").getAsString(), response::toString);
    assertEquals(verdict, response.getAsJsonObject("qualityGate").get("verdict").getAsString(), response::toString);
    assertEquals("warning".equals(verdict), response.toString().contains("ELECTROLYZER_NEEDS_HEAT"),
        response::toString);
    if (voltage == 0.9) {
      assertTrue(response.toString().contains("reversible voltage of 1.229 V"), response::toString);
    }
    if ("success".equals(status)) {
      JsonObject stack = response.getAsJsonObject("operatingReport").getAsJsonObject("equipment")
          .getAsJsonObject("PEM unit");
      assertEquals(voltage, stack.get("cellVoltage_V").getAsDouble(), 1e-9);
      assertEquals(65.0 * 1.481 / voltage, stack.get("stackEfficiencyHHV_percent").getAsDouble(), 1e-6);
    }
  }

  /** An invalid port remains a failed MCP run, not an alternate stream. */
  @Test
  void unknownPortFailsQualityGate() {
    JsonObject response = JsonParser
        .parseString(ProcessRunner.run(DEFINITION.replace("PEM unit.oxygen", "PEM unit.methane"))).getAsJsonObject();
    assertEquals("error", response.get("status").getAsString(), response::toString);
    assertEquals("failed", response.getAsJsonObject("qualityGate").get("verdict").getAsString(), response::toString);
  }
}
