package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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
   * Runs the gas field of NeqSim-Colab issue 688: 300 bara, 95 C, 40 million m3 with gas.
   *
   * @param rate gas rate in MSm3/day
   * @param more more fields that start with a comma
   * @return the reply
   */
  private static JsonObject gasField(double rate, String more) {
    return JsonParser.parseString(ReservoirRunner.run("{'components':{'methane':0.90,'ethane':0.06,'propane':0.04},"
        + "'reservoirPressure_bara':300,'reservoirTemperature_C':95,'gasVolume_Sm3':4e7,'simulationYears':10,"
        + "'timeStepDays':30,'producers':[{'name':'P1','type':'gas','flowRate':{'value':" + rate
        + ",'unit':'MSm3/day'}}]" + more + "}")).getAsJsonObject();
  }

  /**
   * Adds the rates of a forecast.
   *
   * @param data data of the reply
   * @return produced gas in GSm3
   */
  private static double producedGas(JsonObject data) {
    double sum = 0.0;
    for (int i = 0; i < data.getAsJsonArray("gasRate_Sm3_day").size() - 1; i++) {
      sum += data.getAsJsonArray("gasRate_Sm3_day").get(i).getAsDouble() * 30.0 / 1.0e9;
    }
    return sum;
  }

  @Test
  void stopAtLowPressureIsReported() {
    JsonObject reply = gasField(5.0, "");
    JsonObject data = reply.getAsJsonObject("data");
    assertEquals(4.2, data.get("productionStopped_years").getAsDouble(), 0.1);
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(reply.getAsJsonArray("warnings").get(0).getAsString().contains("lowPressureLimit_bara 50.0"));
    int last = data.getAsJsonArray("gasRate_Sm3_day").size() - 1;
    assertEquals(0.0, data.getAsJsonArray("gasRate_Sm3_day").get(last).getAsDouble(), 0.0);
    JsonObject well = data.getAsJsonArray("producers").get(0).getAsJsonObject();
    assertEquals("stopped", well.get("status").getAsString());
    assertEquals(0.0, well.get("gas_Sm3_day").getAsDouble(), 0.0);
    double total = data.getAsJsonArray("cumulativeGasProduction_GSm3").get(last).getAsDouble();
    // CoolProp 8.0.0 (GERG-2008) gives 7.98 GSm3 from 300 to 49.16 bara at 95 C, and SRK has 4 % less gas in place.
    assertEquals(7.98, total, 0.05 * 7.98);
    JsonArray inPlace = data.getAsJsonArray("gasInPlace_GSm3");
    assertEquals(inPlace.get(0).getAsDouble() - inPlace.get(last).getAsDouble(), total, 1.0e-3 * total);
    assertEquals(total, producedGas(data), 1.0e-6 * total);
  }

  @Test
  void lowPressureLimitCanBeChanged() {
    JsonObject lower = gasField(5.0, ",'lowPressureLimit_bara':20").getAsJsonObject("data");
    assertTrue(lower.get("productionStopped_years").getAsDouble() > 4.6, lower.toString());
    assertTrue(producedGas(lower) > 8.3);

    JsonObject kept = gasField(1.0, "");
    assertTrue(!kept.has("warnings") && !kept.getAsJsonObject("data").has("productionStopped_years"));
    assertEquals("open",
        kept.getAsJsonObject("data").getAsJsonArray("producers").get(0).getAsJsonObject().get("status").getAsString());
    JsonObject refused = gasField(1.0, ",'lowPressureLimit_bara':310");
    assertTrue(refused.toString().contains("is below lowPressureLimit_bara 310"), refused.toString());
  }

  /**
   * Runs the oil field of NeqSim-Colab issue 786: 90 million m3 oil at 280 bara and 85 C, 6,000 Sm3/d oil for five
   * years.
   *
   * @param more more fields that start with a comma
   * @param injectionRate water injection in Sm3/d, or 0 for none
   * @return the reply
   */
  private static JsonObject oilField(String more, double injectionRate) {
    String water = injectionRate > 0.0
        ? ",{'name':'W','type':'waterInjector','flowRate':{'value':" + injectionRate + ",'unit':'Sm3/day'}}"
        : "";
    return JsonParser.parseString(ReservoirRunner.run("{'components':{'methane':0.4,'ethane':0.06,'propane':0.05,"
        + "'n-butane':0.04,'n-hexane':0.05,'n-heptane':0.08,'nC10':0.14,'nC16':0.13,'water':0.05},"
        + "'reservoirPressure_bara':280,'reservoirTemperature_C':85,'gasVolume_Sm3':0,'oilVolume_Sm3':9e7,"
        + "'waterVolume_Sm3':5e7,'simulationYears':5,'timeStepDays':30,'producers':[{'name':'P','type':'oil',"
        + "'flowRate':{'value':6000,'unit':'Sm3/day'}}" + water + "]" + more + "}")).getAsJsonObject();
  }

  @Test
  void balancedWaterInjectionHoldsThePressure() {
    JsonObject reply = oilField("", 6800.0);
    JsonArray pressures = reply.getAsJsonObject("data").getAsJsonArray("reservoirPressure_bara");
    // Steam tables: 6,763 Sm3/d replaces the oil. SRK water is still 3 % too light after the volume correction.
    for (JsonElement pressure : pressures) {
      assertEquals(290.0, pressure.getAsDouble(), 20.0, reply.toString());
    }
    JsonArray before = oilField(",'volumeBasis':'eos'", 6800.0).getAsJsonObject("data")
        .getAsJsonArray("reservoirPressure_bara");
    assertTrue(before.get(before.size() - 1).getAsDouble() > 370.0);
  }

  @Test
  void wellsInAnUnknownListAreRefused() {
    String reply = oilField(",'injectors':[{'name':'W','flowRate':{'value':6800,'unit':'Sm3/day'}}]", 0.0).toString();
    assertTrue(reply.contains("injectors") && reply.contains("waterInjector"), reply);
  }
}
