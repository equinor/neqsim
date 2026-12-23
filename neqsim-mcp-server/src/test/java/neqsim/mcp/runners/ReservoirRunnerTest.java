package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
