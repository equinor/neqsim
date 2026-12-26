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

  /**
   * Runs the subsea case of NeqSim-Colab issue 735.
   *
   * @param architecture layout
   * @param wells number of wells
   * @param depth water depth in m
   * @param diameter line diameter in inches
   * @return reply
   */
  private static JsonObject subseaCase(String architecture, int wells, double depth, double diameter) {
    return JsonParser.parseString(ReservoirRunner.run(
        "{'action':'subsea','model':'SRK','components':{'methane':0.85,'ethane':0.08,'propane':0.05,'CO2':0.02},'wellCount':"
            + wells + ",'gasEquivalentSm3dPerWell':1.5e6,'wellhead_bara':140,'wellhead_C':60,'tieback_km':25,"
            + "'waterDepth_m':" + depth + ",'seabed_C':4,'u_W_m2K':5,'diameter_in':" + diameter + ",'architecture':'"
            + architecture + "'}"))
        .getAsJsonObject();
  }

  /**
   * The lines to the host must carry the flow of all wells.
   *
   * @param architecture layout
   * @param wells number of wells
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"MANIFOLD_CLUSTER, 1", "MANIFOLD_CLUSTER, 4", "MANIFOLD_CLUSTER, 8",
      "TEMPLATE, 4", "DAISY_CHAIN, 1", "DAISY_CHAIN, 4", "DIRECT_TIEBACK, 4"})
  void subseaLinesCarryTheFlowOfAllWells(String architecture, int wells) {
    JsonObject reply = subseaCase(architecture, wells, 350, 20);
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    JsonObject data = reply.getAsJsonObject("data");
    assertEquals(50559.0 * wells, data.get("hostFlow_kg_hr").getAsDouble(), 50.0 * wells);
  }

  /**
   * Four wells keep the line much warmer than one, and the water depth does not change the pressure in a level line.
   */
  @Test
  void subseaArrivalConditionsFollowTheFlow() {
    JsonObject one = subseaCase("MANIFOLD_CLUSTER", 1, 350, 14).getAsJsonObject("data").getAsJsonArray("lines").get(0)
        .getAsJsonObject();
    JsonObject four = subseaCase("MANIFOLD_CLUSTER", 4, 350, 14).getAsJsonObject("data").getAsJsonArray("lines").get(0)
        .getAsJsonObject();
    // Hand calculation with CoolProp 8.0.0 and constant heat capacity: 5.84 and 23.26 C. With heat capacity and
    // expansion followed in 250 steps it is 6.80 and 21.84 C.
    assertEquals(5.84, one.get("outlet_C").getAsDouble(), 0.3);
    assertEquals(23.26, four.get("outlet_C").getAsDouble(), 0.3);
    assertTrue(one.get("pressure_bara").getAsDouble() > 130.0, one::toString);
    JsonObject deep = subseaCase("MANIFOLD_CLUSTER", 4, 1500, 14).getAsJsonObject("data").getAsJsonArray("lines").get(0)
        .getAsJsonObject();
    assertEquals(four.get("pressure_bara").getAsDouble(), deep.get("pressure_bara").getAsDouble(), 1.0e-6);
    String narrow = subseaCase("MANIFOLD_CLUSTER", 8, 350, 8).toString();
    assertTrue(narrow.contains("pressure is too low for the flow"), narrow);
  }
}
