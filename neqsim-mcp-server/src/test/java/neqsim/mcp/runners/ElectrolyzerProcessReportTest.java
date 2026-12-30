package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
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

  /** An invalid port remains a failed MCP run, not an alternate stream. */
  @Test
  void unknownPortFailsQualityGate() {
    JsonObject response = JsonParser
        .parseString(ProcessRunner.run(DEFINITION.replace("PEM unit.oxygen", "PEM unit.methane"))).getAsJsonObject();
    assertEquals("error", response.get("status").getAsString(), response::toString);
    assertEquals("failed", response.getAsJsonObject("qualityGate").get("verdict").getAsString(), response::toString);
  }
}
