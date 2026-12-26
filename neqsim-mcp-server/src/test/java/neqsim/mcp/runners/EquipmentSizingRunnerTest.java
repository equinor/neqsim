package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;

/**
 * Tests for {@link EquipmentSizingRunner}.
 */
class EquipmentSizingRunnerTest {

  @Test
  void testSizeSeparator() {
    String json = ExampleCatalog.getExample("equipment-sizing", "separator");
    String result = EquipmentSizingRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString());
    assertEquals("separator", obj.get("equipmentType").getAsString());
    assertTrue(obj.has("sizing"));
    assertTrue(obj.has("designBasis"));
    assertTrue(obj.getAsJsonObject("sizing").has("vesselDiameter_m"));
  }

  @Test
  void testSizeCompressor() {
    String json = ExampleCatalog.getExample("equipment-sizing", "compressor");
    String result = EquipmentSizingRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString());
    assertEquals("compressor", obj.get("equipmentType").getAsString());
    assertTrue(obj.has("sizing"));
    assertTrue(obj.getAsJsonObject("sizing").has("power_kW"));
    assertTrue(obj.getAsJsonObject("sizing").get("power_kW").getAsDouble() > 0);
  }

  @Test
  void testUnknownEquipmentType() {
    String json = "{\"equipmentType\": \"boiler\", \"components\": {\"methane\": 1.0}}";
    String result = EquipmentSizingRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  @Test
  void testNullInput() {
    String result = EquipmentSizingRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  private static final String COMPRESSOR = "{'equipmentType':'compressor','model':'SRK','temperature_C':30,"
      + "'pressure_bara':60,'outletPressure_bara':150,'polytropicEfficiency':0.78,'components':{'methane':1.0},"
      + "'flowRate':{'value':200000,'unit':'kg/hr'}}";
  private static final String SEPARATOR = "{'equipmentType':'separator','model':'SRK','temperature_C':30,"
      + "'pressure_bara':60,'components':{'methane':0.8,'propane':0.1,'n-heptane':0.1},"
      + "'flowRate':{'value':200000,'unit':'kg/hr'}}";

  private static JsonObject size(String json, String text, String replacement) {
    assertTrue(json.contains(text), text);
    return JsonParser.parseString(EquipmentSizingRunner.run(json.replace(text, replacement).replace('\'', '"')))
        .getAsJsonObject();
  }

  private static double sizing(JsonObject reply, String field) {
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    return reply.getAsJsonObject("sizing").get(field).getAsDouble();
  }

  @Test
  void compressorPowerFollowsTheEfficiency() {
    double power = sizing(size(COMPRESSOR, "0.78", "0.78"), "power_kW");
    JsonObject process = JsonParser.parseString(ProcessRunner
        .run(("{'fluid':{'model':'SRK','temperature':303.15,'pressure':60.0,'mixingRule':'classic','components':"
            + "{'methane':1.0}},'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[200000.0,'kg/hr']}},"
            + "{'type':'Compressor','name':'K1','inlet':'feed','properties':{'outletPressure':150.0,"
            + "'polytropicEfficiency':0.78}}]}").replace('\'', '"')))
        .getAsJsonObject();
    double reference = process.getAsJsonObject("report").getAsJsonObject("K1").get("power").getAsDouble();
    assertEquals(reference, power, 1e-3 * reference);
    // Stepwise calculation with CoolProp
    assertEquals(10976.0, power, 0.03 * power);
    assertTrue(sizing(size(COMPRESSOR, "0.78", "0.50"), "power_kW") > 1.4 * power);
  }

  @ParameterizedTest
  @ValueSource(strings = {"'value':200,'unit':'tonnes/hr'", "'value':55.5555556,'unit':'kg/sec'"})
  void flowUnitIsUsed(String sameFlow) {
    String flow = "'value':200000,'unit':'kg/hr'";
    for (String[] item : new String[][] {{COMPRESSOR, "power_kW"}, {SEPARATOR, "vesselDiameter_m"}}) {
      assertEquals(sizing(size(item[0], flow, flow), item[1]), sizing(size(item[0], flow, sameFlow), item[1]), 1e-3);
    }
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '~', value = {"'kg/hr' | 'nonsense' | nonsense",
      "0.78 | 78 | polytropicEfficiency", "'outletPressure_bara':150 | 'outletPressure_bara':50 | inlet pressure",
      "200000 | -5 | flowRate", "'flowRate' | 'flow' | flowRate is required", "'SRK' | 'SRKK' | SRKK",
      "'compressor' | 'heatExchanger' | heatExchanger"})
  void wrongCompressorInputIsRefused(String text, String replacement, String message) {
    JsonObject reply = size(COMPRESSOR, text, replacement);
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.get("message").getAsString().replace("with value and unit ", "").contains(message),
        reply.toString());
  }

  @Test
  void separatorNeedsGasAndAKnownOrientation() {
    String heptane = "{'equipmentType':'separator','temperature_C':30,'pressure_bara':60,'components':{'n-heptane':1},"
        + "'flowRate':{'value':200000,'unit':'kg/hr'}}";
    assertTrue(size(heptane, "200000", "200000").get("message").getAsString().contains("no gas"));
    assertTrue(size(SEPARATOR, "'model'", "'orientation':'diagonal','model'").get("message").getAsString()
        .contains("diagonal"));
    JsonObject dry = size(COMPRESSOR, "'compressor'", "'separator'");
    assertTrue(dry.get("warnings").toString().contains("no liquid"), dry.toString());
    JsonObject wet = size(SEPARATOR, "200000", "200000");
    assertEquals("[]", wet.get("warnings").toString());
    assertTrue(wet.get("assumptions").toString().contains("liquidRetentionTime_min"));
    assertEquals(1.5, wet.getAsJsonObject("designBasis").get("diameterMargin").getAsDouble(), 0.0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"SRK", "PR", "CPA", "GERG2008"})
  void everyModelInTheSchemaIsUsed(String model) {
    double srk = sizing(size(COMPRESSOR, "SRK", "SRK"), "power_kW");
    double power = sizing(size(COMPRESSOR, "SRK", model), "power_kW");
    assertEquals(srk, power, 0.05 * srk);
    assertEquals("SRK".equals(model), srk == power);
  }
}
