package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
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
    assertFalse(obj.has("warnings"), result);
    JsonObject data = obj.getAsJsonObject("data");
    assertEquals(12.0, first(data, "gasInPlace_GSm3"), 1.0e-6);
    // The example is meant to show a depletion.
    assertEquals(200.0, first(data, "reservoirPressure_bara"), 1.0e-6);
    assertTrue(last(data, "reservoirPressure_bara") < 100.0, result);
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
    input.addProperty("waterVolume_m3", 1.0);
    assertEquals(true, ReservoirRunner.run(input.toString()).contains("MISSING_WATER"));
  }

  /** Check the stock-tank conversion independently of gas standard volume units. */
  @Test
  void stockTankRate() {
    String result = ReservoirRunner.run("{'components':{'methane':0.25,'nC10':0.75},'gasVolume_m3':0,"
        + "'oilVolume_m3':50000000,'producers':[{'type':'oil','name':'OP1',"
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
    String input = "{'components':{'methane':0.25,'ethane':0.01,'nC10':0.75},'gasVolume_m3':0,"
        + "'oilVolume_m3':50000000,'simulationYears':1,'producers':[{'type':'gasInjector','name':'GI1',COMPOSITION"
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
    String fields = "'oilVolume_m3':30000000,'waterVolume_m3':50000000,";
    JsonObject reply = runUndersaturatedOil(fields);
    JsonObject data = reply.getAsJsonObject("data");
    JsonObject corrected = runUndersaturatedOil("'volumeBasis':'corrected'," + fields).getAsJsonObject("data");
    assertEquals(corrected.get("reservoirPressure_bara"), data.get("reservoirPressure_bara"));
    assertEquals(227.5, data.getAsJsonArray("reservoirPressure_bara").get(1).getAsDouble(), 0.1);
    JsonObject eos = runUndersaturatedOil("'volumeBasis':'eos'," + fields).getAsJsonObject("data");
    assertEquals(218.8, eos.getAsJsonArray("reservoirPressure_bara").get(1).getAsDouble(), 0.1);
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
    String fields = "'gasVolume_m3':1e9,'oilVolume_m3':30000000,'waterVolume_m3':50000000,";
    JsonObject reply = runUndersaturatedOil(fields);
    assertEquals(227.5, reply.getAsJsonObject("data").getAsJsonArray("reservoirPressure_bara").get(1).getAsDouble(),
        0.1);
    JsonObject eos = runUndersaturatedOil("'volumeBasis':'eos'," + fields).getAsJsonObject("data");
    assertEquals(218.8, eos.getAsJsonArray("reservoirPressure_bara").get(1).getAsDouble(), 0.1);
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    String warning = reply.getAsJsonArray("warnings").get(0).getAsString();
    assertTrue(warning.startsWith("gasVolume_m3 of 1.000e+09 m3 is not used"), warning);
  }

  /** The default gas volume is only for an input without any volume, and is reported. */
  @Test
  void defaultVolumeGivesWarning() {
    JsonObject input = JsonParser.parseString(ExampleCatalog.reservoirDepletion()).getAsJsonObject();
    input.remove("gasInPlace_GSm3");
    input.addProperty("gasVolume_m3", 1.0e9);
    JsonObject given = JsonParser.parseString(ReservoirRunner.run(input.toString())).getAsJsonObject();
    assertFalse(given.has("qualityGate"));
    input.remove("gasVolume_m3");
    JsonObject reply = JsonParser.parseString(ReservoirRunner.run(input.toString())).getAsJsonObject();
    assertEquals(given.getAsJsonObject("data").get("reservoirPressure_bara"),
        reply.getAsJsonObject("data").get("reservoirPressure_bara"));
    assertTrue(reply.getAsJsonArray("warnings").get(0).getAsString().contains("default"));
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** A tank without fluid is an error and not a forecast. */
  @Test
  void emptyTankIsAnError() {
    for (String fields : new String[] {"", "'gasVolume_m3':1e8,", "'oilVolume_m3':0,"}) {
      JsonObject reply = runUndersaturatedOil(fields);
      assertEquals("error", reply.get("status").getAsString());
      assertTrue(reply.toString().contains("would be empty"), reply.toString());
    }
  }

  /**
   * Reads the first value of a time series.
   *
   * @param data data of the reply
   * @param name name of the series
   * @return the first value
   */
  private static double first(JsonObject data, String name) {
    return data.getAsJsonArray(name).get(0).getAsDouble();
  }

  /**
   * Reads the last value of a time series.
   *
   * @param data data of the reply
   * @param name name of the series
   * @return the last value
   */
  private static double last(JsonObject data, String name) {
    JsonArray series = data.getAsJsonArray(name);
    return series.get(series.size() - 1).getAsDouble();
  }

  /**
   * Runs the dry gas field of NeqSim-Colab issue 837: 265 bara, 92 C and 10 MSm3/day for eight years.
   *
   * @param volume volume field in JSON
   * @return the reply
   */
  private static JsonObject dryGasField(String volume) {
    return JsonParser.parseString(ReservoirRunner.run("{'model':'SRK','reservoirTemperature_C':92,"
        + "'reservoirPressure_bara':265,'components':{'nitrogen':0.012,'CO2':0.018,'methane':0.915,'ethane':0.035,"
        + "'propane':0.013,'n-butane':0.007}," + volume + ",'producers':[{'name':'Wells','flowRate':{'value':10,"
        + "'unit':'MSm3/day'}}],'simulationYears':8,'timeStepDays':30}")).getAsJsonObject();
  }

  /** Gas in place at standard conditions gives the right tank and the right pressure fall. */
  @Test
  void gasInPlaceAtStandardConditions() {
    JsonObject reply = dryGasField("'gasInPlace_GSm3':38");
    assertFalse(reply.has("warnings"), reply.toString());
    JsonObject data = reply.getAsJsonObject("data");
    assertEquals(38.0, first(data, "gasInPlace_GSm3"), 1.0e-6);
    assertEquals(1.8055e8, data.getAsJsonObject("initialPhaseVolumes_m3").get("gas").getAsDouble(), 2.0e4);
    assertEquals(61.1, last(data, "reservoirPressure_bara"), 0.1);
    assertEquals(0.0, first(data, "oilInPlace_MSm3"), 0.0);
    assertFalse(data.toString().contains("NaN"), data.toString());
  }

  /** The old field keeps its result, but tells how much gas the tank holds. */
  @Test
  void oldVolumeFieldGivesWarning() {
    JsonObject old = dryGasField("'gasVolume_Sm3':38e9");
    JsonObject renamed = dryGasField("'gasVolume_m3':38e9");
    assertEquals(renamed.getAsJsonObject("data").get("reservoirPressure_bara"),
        old.getAsJsonObject("data").get("reservoirPressure_bara"));
    assertEquals(263.8, last(old.getAsJsonObject("data"), "reservoirPressure_bara"), 0.1);
    assertFalse(renamed.has("warnings"));
    assertEquals("warning", old.getAsJsonObject("qualityGate").get("verdict").getAsString());
    String warning = old.getAsJsonArray("warnings").get(0).getAsString();
    assertTrue(
        warning.contains("not as standard m3") && warning.contains("7998 GSm3") && warning.contains("gasInPlace_GSm3"),
        warning);
  }

  /** Oil in place at standard conditions, next to water given in the reservoir. */
  @Tag("slow")
  @Test
  void oilInPlaceAtStandardConditions() {
    JsonObject data = runUndersaturatedOil("'oilInPlace_MSm3':40,").getAsJsonObject("data");
    assertEquals(40.0, first(data, "oilInPlace_MSm3"), 1.0e-6);
    assertTrue(data.getAsJsonObject("initialPhaseVolumes_m3").get("oil").getAsDouble() > 4.5e7, data.toString());
    JsonObject withWater = runUndersaturatedOil("'oilInPlace_MSm3':40,'waterVolume_m3':5e7,").getAsJsonObject("data");
    assertEquals(40.0, first(withWater, "oilInPlace_MSm3"), 0.02);
    JsonObject eos = runUndersaturatedOil("'volumeBasis':'eos','oilInPlace_MSm3':40,").getAsJsonObject("data");
    assertEquals(40.0, first(eos, "oilInPlace_MSm3"), 1.0e-6);
  }

  /** With both gas cap and oil, each input counts its own reservoir phase, and the reply counts everything. */
  @Test
  void gasCapAndOilInPlace() {
    String fluid = "{'reservoirPressure_bara':150,'reservoirTemperature_C':80,'components':{'methane':0.6,"
        + "'propane':0.1,'nC10':0.3},'producers':[{'name':'P','type':'oil','flowRate':{'value':1000,'unit':'Sm3/day'}}],";
    JsonObject both = JsonParser.parseString(ReservoirRunner.run(fluid + "'gasInPlace_GSm3':5,'oilInPlace_MSm3':20}"))
        .getAsJsonObject().getAsJsonObject("data");
    String gasWell = fluid.replace("'oil'", "'gas'").replace("'value':1000", "'value':10000");
    JsonObject gas = JsonParser.parseString(ReservoirRunner.run(gasWell + "'gasInPlace_GSm3':5}")).getAsJsonObject()
        .getAsJsonObject("data");
    JsonObject oil = JsonParser.parseString(ReservoirRunner.run(fluid + "'oilInPlace_MSm3':20}")).getAsJsonObject()
        .getAsJsonObject("data");
    assertEquals(5.0, gas.get("gasInPlace_GSm3").getAsDouble(), 1.0e-6);
    assertEquals(20.0, oil.get("oilInPlace_MSm3").getAsDouble(), 1.0e-6);
    double dissolvedGas = oil.get("gasInPlace_GSm3").getAsDouble();
    assertTrue(dissolvedGas > 0.5, oil.toString());
    assertEquals(5.0 + dissolvedGas, both.get("gasInPlace_GSm3").getAsDouble(), 0.05);
    assertTrue(both.get("volumeBasis").getAsString().contains("also counts gas dissolved"), both.toString());
  }

  /**
   * A volume that can not be used is an error that says what to do.
   *
   * @param fields volume fields in JSON
   * @param message text in the error
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', quoteCharacter = '"', value = {
      "'gasInPlace_GSm3':-1|zero or higher", "'gasInPlace_GSm3':'NaN'|zero or higher",
      "'gasInPlace_GSm3':'much'|must be a number", "'gasInPlace_GSm3':null|must be a number",
      "'oilInPlace_MSm3':40|has no oil phase", "'gasInPlace_GSm3':0|would be empty",
      "'gasInPlace_GSm3':38,'gasVolume_m3':1e8|Give only one of gasVolume_m3 and gasInPlace_GSm3",
      "'gasVolume_Sm3':38,'gasVolume_m3':1e8|Give only one of gasVolume_m3 and gasVolume_Sm3"})
  void unusableVolumesAreErrors(String fields, String message) {
    JsonObject reply = dryGasField(fields);
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.toString().contains(message), reply.toString());
  }

  /** Gas in place needs a gas phase. Gas dissolved in oil is part of the oil in place. */
  @Test
  void gasInPlaceNeedsReservoirGas() {
    String reply = runUndersaturatedOil("'gasInPlace_GSm3':5,").toString();
    assertTrue(reply.contains("has no gas phase") && reply.contains("oilInPlace_MSm3"), reply);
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
        + "'reservoirPressure_bara':300,'reservoirTemperature_C':95,'gasVolume_m3':4e7,'simulationYears':10,"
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

  /**
   * Reads the message of a refused subsea case.
   *
   * @param reply reply of the runner
   * @return message
   */
  private static String subseaError(JsonObject reply) {
    assertEquals("error", reply.get("status").getAsString(), reply::toString);
    return reply.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
  }

  /** A sign error in the depth or diameter was a result (NeqSim-Colab issue 995). Now the message names the input. */
  @Test
  void subseaRefusesImpossibleGeometry() {
    assertTrue(subseaError(subseaCase("MANIFOLD_CLUSTER", 4, -350, 14)).contains("nonnegative water depth in m"));
    for (double diameter : new double[] {-14, 0}) {
      String message = subseaError(subseaCase("MANIFOLD_CLUSTER", 4, 350, diameter));
      assertTrue(message.contains("positive flowline diameter in inches"), message);
    }
    String missing = subseaError(JsonParser
        .parseString(ReservoirRunner.run("{'action':'subsea','wellCount':4,'gasEquivalentSm3dPerWell':1.5e6}"))
        .getAsJsonObject());
    assertTrue(missing.contains("Give a number for wellhead_bara"), missing);
  }

  /** The riser has the head of the produced gas, and there is no riser at zero depth. */
  @Test
  void subseaRiserGivesThePressureAtTheHost() {
    JsonObject reply = subseaCase("MANIFOLD_CLUSTER", 4, 350, 14);
    assertTrue(!reply.has("warnings") && !reply.has("qualityGate"), reply::toString);
    JsonObject data = reply.getAsJsonObject("data");
    JsonObject line = data.getAsJsonArray("lines").get(0).getAsJsonObject();
    JsonObject riser = data.getAsJsonArray("risers").get(0).getAsJsonObject();
    double drop = line.get("pressure_bara").getAsDouble() - riser.get("pressure_bara").getAsDouble();
    // The density follows from the reported flow and velocity.
    double area = Math.PI * Math.pow(14 * 0.0254, 2) / 4.0;
    double density = riser.get("flow_kg_hr").getAsDouble() / 3600.0 / area
        / riser.get("inletVelocity_ms").getAsDouble();
    double head = density * 9.81 * 350.0 / 1.0e5;
    assertTrue(drop > 0.95 * head && drop < 1.5 * head, drop + " bar against a gas column of " + head);

    JsonObject shore = subseaCase("MANIFOLD_CLUSTER", 4, 0, 14);
    assertEquals("success", shore.get("status").getAsString(), shore::toString);
    assertEquals(0, shore.getAsJsonObject("data").getAsJsonArray("risers").size());
  }

  /**
   * The velocity shows a line that does not fit the flow.
   *
   * @param diameter line diameter in inches
   * @param text text that the warning must have
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"11811, days to pass", "100, days to pass", "9.5, erosional velocity"})
  void subseaWarnsWhenTheVelocityIsOutsideTheRange(double diameter, String text) {
    JsonObject reply = subseaCase("MANIFOLD_CLUSTER", 4, 350, diameter);
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    String warning = reply.getAsJsonArray("warnings").get(0).getAsString();
    assertTrue(warning.contains("SURF Trunk M1") && warning.contains(text), warning);
  }

  /** The schema must describe every input that the subsea screening requires. */
  @Test
  void subseaInputsAreInTheSchema() {
    JsonObject schema = JsonParser.parseString(neqsim.mcp.catalog.SchemaCatalog.reservoirInputSchema())
        .getAsJsonObject();
    JsonObject properties = schema.getAsJsonObject("properties");
    com.google.gson.JsonArray variants = schema.getAsJsonArray("oneOf");
    for (com.google.gson.JsonElement field : variants.get(variants.size() - 1).getAsJsonObject()
        .getAsJsonArray("required")) {
      assertTrue(properties.has(field.getAsString()), field.getAsString());
    }
    assertTrue(
        properties.getAsJsonObject("waterDepth_m").get("description").getAsString().contains("zero or positive"));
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
        + "'reservoirPressure_bara':280,'reservoirTemperature_C':85,'gasVolume_m3':0,'oilVolume_m3':9e7,"
        + "'waterVolume_m3':5e7,'simulationYears':5,'timeStepDays':30,'producers':[{'name':'P','type':'oil',"
        + "'flowRate':{'value':6000,'unit':'Sm3/day'}}" + water + "]" + more + "}")).getAsJsonObject();
  }

  @Tag("slow")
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

  /**
   * Runs a gas and water tank for 60 days.
   *
   * @param more more fields, with a comma after each
   * @return the reply
   */
  private static JsonObject shortRun(String more) {
    return JsonParser
        .parseString(ReservoirRunner.run("{" + more + "'components':{'methane':0.8,'nC10':0.1,'water':0.1},"
            + "'reservoirPressure_bara':200,'reservoirTemperature_C':100,'gasVolume_m3':1e8,"
            + "'producers':[{'flowRate':{'value':5,'unit':'MSm3/day'}}]}"))
        .getAsJsonObject();
  }

  /** CPA gave the result of SRK, and so did every name that the runner did not know. */
  @Test
  void modelIsTheOneThatWasAskedFor() {
    double srk = shortRun("").getAsJsonObject("data").get("gasInPlace_GSm3").getAsDouble();
    JsonObject cpa = shortRun("'model':'cpa',");
    assertEquals("success", cpa.get("status").getAsString(), cpa.toString());
    double difference = cpa.getAsJsonObject("data").get("gasInPlace_GSm3").getAsDouble() / srk - 1.0;
    assertTrue(Math.abs(difference) > 1.0e-4 && Math.abs(difference) < 0.05, "Difference to SRK " + difference);
    for (String model : new String[] {"GERG2008", "Peng-Robinson", ""}) {
      String refused = shortRun("'model':'" + model + "',").toString();
      assertTrue(refused.contains("Use SRK, PR or CPA for model"), refused);
    }
  }

  /** The number of steps was not read, so 2 steps gave 20 years. */
  @Test
  void timeStepsIsTheNumberOfSteps() {
    JsonArray years = shortRun("'timeSteps':2,").getAsJsonObject("data").getAsJsonArray("time_years");
    assertEquals(3, years.size());
    assertEquals(60.0 / 365.0, years.get(2).getAsDouble(), 1.0e-12);
    assertEquals(1, shortRun("'timeSteps':0,").getAsJsonObject("data").getAsJsonArray("time_years").size());
  }

  /** A time that can not be used is an error, and not another time. */
  @Test
  void unusableTimesAreErrors() {
    String[][] cases = {{"'timeSteps':2,'simulationYears':5,", "only one of simulationYears and timeSteps"},
        {"'simulationYears':2.5,", "simulationYears must be a whole number"},
        {"'timeSteps':-1,", "0 to 100000 simulation steps"}, {"'timeSteps':100001,", "0 to 100000 simulation steps"},
        {"'timeSteps':2,'timeStepDays':0,", "positive timeStepDays"},
        {"'simulationYears':0,'timeStepDays':0,", "positive timeStepDays"}};
    for (String[] example : cases) {
      JsonObject reply = shortRun(example[0]);
      assertEquals("error", reply.get("status").getAsString(), example[0]);
      assertTrue(reply.toString().contains(example[1]), reply.toString());
    }
  }
}
