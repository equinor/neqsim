package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;

/**
 * Tests for {@link ReservoirRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ReservoirRunnerTest {

  @Test
  void testGasDepletion() {
    String result = ReservoirRunner.run(ExampleCatalog.reservoirDepletion());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Reservoir failed: " + result);
  }

  @Test
  void testNullInput() {
    String result = ReservoirRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  /** Require explicit water and avoid a component-index failure. */
  @Test
  void missingWater() {
    JsonObject input = JsonParser.parseString(ExampleCatalog.reservoirDepletion()).getAsJsonObject();
    input.addProperty("waterVolume_Sm3", 1.0);
    assertEquals(true, ReservoirRunner.run(input.toString()).contains("MISSING_WATER"));
  }

  /** Check the stock-tank conversion independently of gas standard volume units. */
  @Test
  void stockTankRate() {
    String result = ReservoirRunner.run("{'components':{'methane':0.25,'nC10':0.75},'gasVolume_Sm3':0,"
        + "'oilVolume_Sm3':50000000,'producers':[{'type':'oil','name':'OP1',"
        + "'flowRate':{'value':20000,'unit':'Sm3/day'}}]}");
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), result);
    JsonObject well = obj.getAsJsonObject("data").getAsJsonArray("producers").get(0).getAsJsonObject();
    assertEquals("OP1", well.get("name").getAsString());
    assertEquals(20000.0, well.get("oil_Sm3_day").getAsDouble(), 0.01);
  }

  /** Inject lean gas into an undersaturated oil reservoir. */
  @Test
  void gasInjectionWithoutReservoirGas() {
    String input = "{'components':{'methane':0.25,'ethane':0.01,'nC10':0.75},'gasVolume_Sm3':0,"
        + "'oilVolume_Sm3':50000000,'simulationYears':1,'producers':[{'type':'gasInjector','name':'GI1',COMPOSITION"
        + "'flowRate':{'value':1.0,'unit':'MSm3/day'}}]}";
    String missing = ReservoirRunner.run(input.replace("COMPOSITION", ""));
    assertTrue(missing.contains("requires reservoir phase gas") && missing.contains("composition"), missing);

    String result = ReservoirRunner.run(input.replace("COMPOSITION", "'composition':{'methane':0.95,'ethane':0.05},"));
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), result);
    JsonObject well = obj.getAsJsonObject("data").getAsJsonArray("producers").get(0).getAsJsonObject();
    // The reported volume includes the real-gas factor at 15 C, about 0.998.
    assertEquals(1.0e6, well.get("gas_Sm3_day").getAsDouble(), 3.0e3);

    String unknown = ReservoirRunner.run(input.replace("COMPOSITION", "'composition':{'methane':0.95,'CO2':0.05},"));
    assertTrue(unknown.contains("add CO2 to the reservoir fluid"), unknown);
  }

  /** Oil above its bubble point, with no gas cap. FIELDS is replaced by the volumes. */
  private static final String UNDERSATURATED_OIL = "{'model':'SRK','reservoirTemperature_C':90,"
      + "'reservoirPressure_bara':250,FIELDS'simulationYears':1,'timeStepDays':30,'components':{'nitrogen':0.005,"
      + "'CO2':0.01,'methane':0.45,'ethane':0.07,'propane':0.05,'n-butane':0.04,'n-hexane':0.06,'n-heptane':0.06,"
      + "'nC10':0.10,'nC16':0.105,'water':0.05},'producers':[{'name':'P1','type':'oil',"
      + "'flowRate':{'value':300000,'unit':'kg/hr'}}]}";

  /**
   * Runs the undersaturated oil.
   *
   * @param fields volume fields in JSON, each followed by a comma
   * @return reply of the runner
   */
  private static JsonObject runUndersaturatedOil(String fields) {
    return JsonParser.parseString(ReservoirRunner.run(UNDERSATURATED_OIL.replace("FIELDS", fields))).getAsJsonObject();
  }

  /** A gas volume that is left out is zero when another volume is given. */
  @Test
  void oilReservoirHasNoDefaultGasVolume() {
    JsonObject reply = runUndersaturatedOil("'oilVolume_Sm3':30000000,'waterVolume_Sm3':50000000,");
    JsonObject data = reply.getAsJsonObject("data");
    assertEquals(218.8, data.getAsJsonArray("reservoirPressure_bara").get(1).getAsDouble(), 0.1);
    JsonObject volumes = data.getAsJsonObject("initialPhaseVolumes_m3");
    assertEquals(2, volumes.size());
    assertEquals(3.0e7, volumes.get("oil").getAsDouble(), 0.0);
    assertEquals(5.0e7, volumes.get("aqueous").getAsDouble(), 0.0);
    assertFalse(reply.has("warnings"));
    assertFalse(reply.has("qualityGate"));
  }

  /** A volume for a phase that the fluid does not have changes nothing and is reported. */
  @Test
  void unusedVolumeGivesWarning() {
    JsonObject reply = runUndersaturatedOil("'gasVolume_Sm3':1e9,'oilVolume_Sm3':30000000,'waterVolume_Sm3':50000000,");
    assertEquals(218.8, reply.getAsJsonObject("data").getAsJsonArray("reservoirPressure_bara").get(1).getAsDouble(),
        0.1);
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    String warning = reply.getAsJsonArray("warnings").get(0).getAsString();
    assertTrue(warning.startsWith("gasVolume_Sm3 of 1.000e+09 m3 is not used"), warning);
  }

  /** The default gas volume is only for an input without any volume, and is reported. */
  @Test
  void defaultVolumeGivesWarning() {
    JsonObject input = JsonParser.parseString(ExampleCatalog.reservoirDepletion()).getAsJsonObject();
    JsonObject given = JsonParser.parseString(ReservoirRunner.run(input.toString())).getAsJsonObject();
    assertFalse(given.has("qualityGate"));
    for (String field : new String[] {"gasVolume_Sm3", "oilVolume_Sm3", "waterVolume_Sm3"}) {
      input.remove(field);
    }
    JsonObject reply = JsonParser.parseString(ReservoirRunner.run(input.toString())).getAsJsonObject();
    assertEquals(given.getAsJsonObject("data").get("reservoirPressure_bara"),
        reply.getAsJsonObject("data").get("reservoirPressure_bara"));
    assertTrue(reply.getAsJsonArray("warnings").get(0).getAsString().contains("default"));
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** A tank without fluid is an error and not a forecast. */
  @Test
  void emptyTankIsAnError() {
    for (String fields : new String[] {"", "'gasVolume_Sm3':1e8,", "'oilVolume_Sm3':0,"}) {
      JsonObject reply = runUndersaturatedOil(fields);
      assertEquals("error", reply.get("status").getAsString());
      assertTrue(reply.toString().contains("would be empty"), reply.toString());
    }
  }
}
