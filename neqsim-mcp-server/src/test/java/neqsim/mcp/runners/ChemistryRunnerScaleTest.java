package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests the {@code multiMineralScale} analysis exposed by {@link ChemistryRunner} for agentic use, and that all scale
 * analyses read the same water in either temperature unit and with either ion names.
 */
public class ChemistryRunnerScaleTest {

  @Test
  void testMultiMineralScaleIsSupported() {
    assertTrue(ChemistryRunner.getSupportedAnalyses().contains("multiMineralScale"),
        "multiMineralScale must be an advertised analysis");
  }

  @Test
  void testMultiMineralScalePrecipitatesBarite() {
    String json = "{" + "\"analysis\":\"multiMineralScale\"," + "\"temperature_C\":70,\"pressure_bara\":100,"
        + "\"ca_mgL\":500,\"ba_mgL\":300,\"so4_mgL\":2000,\"hco3_mgL\":300,"
        + "\"tds_mgL\":60000,\"pCO2_bar\":1.0,\"waterFlow_LPerDay\":100000}";
    String out = ChemistryRunner.run(json);
    JsonObject result = JsonParser.parseString(out).getAsJsonObject();

    assertEquals("success", result.get("status").getAsString(), "Analysis should succeed: " + out);
    JsonObject data = result.getAsJsonObject("data");
    assertTrue(data.has("minerals"), "Result must list minerals");
    assertTrue(data.get("totalScaleMass_mgL").getAsDouble() > 0.0, "Barite brine should precipitate scale");
    assertTrue(data.has("scaleRates_kgPerDay"), "A kg/day rate must be returned when water flow is supplied");
    double totalRate = data.getAsJsonObject("scaleRates_kgPerDay").get("total").getAsDouble();
    assertTrue(totalRate > 0.0, "Total scaling rate must be positive");
    assertTrue(data.getAsJsonObject("minerals").getAsJsonObject("BaSO4").get("precipitated_mgL").getAsDouble() > 0.0,
        "Barite must be reported as precipitating");
  }

  @Test
  void testMultiMineralScaleBdotModel() {
    String json = "{" + "\"analysis\":\"multiMineralScale\",\"activityModel\":\"BDOT\","
        + "\"temperature_C\":90,\"pressure_bara\":200,"
        + "\"ca_mgL\":15000,\"ba_mgL\":400,\"sr_mgL\":800,\"so4_mgL\":600,\"hco3_mgL\":200,"
        + "\"tds_mgL\":200000,\"pCO2_bar\":2.0}";
    String out = ChemistryRunner.run(json);
    JsonObject result = JsonParser.parseString(out).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), "B-dot analysis should succeed: " + out);
    JsonObject data = result.getAsJsonObject("data");
    assertEquals("BDOT", data.getAsJsonObject("conditions").get("activityModel").getAsString());
  }

  /** An unmixed zero-sulfate endpoint must remain distinct from the supersaturated mixture. */
  @Test
  void mixingProfile() {
    String water = "{ca_mgL:1500,ba_mgL:80,sr_mgL:200,fe_mgL:0,mg_mgL:0,na_mgL:4000,hco3_mgL:120,so4_mgL:0,tds_mgL:15000}";
    String request = "{analysis:'multiMineralScale',formationWater:" + water + ",injectionWater:"
        + water.replace("so4_mgL:0", "so4_mgL:2700")
        + ",mixingFractions:[0,0.3],profilePoints:[{temperature_C:20,pressure_bara:100,pH:6.5}],waterFlow_LPerDay:1000000,inhibitorDose_mgL:5}";
    JsonObject response = JsonParser.parseString(ChemistryRunner.run(request)).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    com.google.gson.JsonArray rows = response.getAsJsonObject("data").getAsJsonArray("points");
    assertEquals(2, rows.size());
    assertTrue(rows.get(0).getAsJsonObject().getAsJsonObject("screening").getAsJsonObject("saturationIndices")
        .getAsJsonObject("BaSO4_barite").get("ionAbsent").getAsBoolean());
    assertTrue(rows.get(1).getAsJsonObject().getAsJsonObject("scaleRates_kgPerDay").get("BaSO4").getAsDouble() > 0);
    assertTrue(rows.get(1).getAsJsonObject().getAsJsonObject("phosphonateScreen").has("BaSO4"));
  }

  /** Invented produced water of NeqSim-Colab issue 1014, in mg/L. */
  private static final String WATER = "\"na_mgL\":28000,\"cl_mgL\":46000,\"so4_mgL\":180,\"hco3_mgL\":320,"
      + "\"ba_mgL\":120,\"ca_mgL\":1800";

  /** The same water without barium and bicarbonate. */
  private static final String SULFATE_WATER = "\"na_mgL\":28000,\"cl_mgL\":46000,\"so4_mgL\":1800,\"ca_mgL\":1800";

  /**
   * Runs an analysis at 100 bara.
   *
   * @param analysis name of the analysis
   * @param fields more JSON fields
   * @return reply
   */
  private static JsonObject run(String analysis, String fields) {
    return JsonParser
        .parseString(ChemistryRunner.run("{\"analysis\":\"" + analysis + "\",\"pressure_bara\":100," + fields + "}"))
        .getAsJsonObject();
  }

  /**
   * Runs an analysis that must succeed.
   *
   * @param analysis name of the analysis
   * @param fields more JSON fields
   * @return data of the reply
   */
  private static JsonObject data(String analysis, String fields) {
    JsonObject reply = run(analysis, fields);
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    return reply.getAsJsonObject("data");
  }

  /**
   * Runs an analysis that must be refused.
   *
   * @param analysis name of the analysis
   * @param fields more JSON fields
   * @return message of the only error
   */
  private static String refusal(String analysis, String fields) {
    JsonObject reply = run(analysis, fields);
    assertEquals("error", reply.get("status").getAsString(), reply.toString());
    assertEquals(1, reply.getAsJsonArray("errors").size());
    return reply.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
  }

  /** Kelvin was ignored before, and the default of 60 °C was used without a message. */
  @ParameterizedTest
  @ValueSource(strings = {"electrolyteScale", "multiMineralScale", "mechanisticCorrosion", "langmuirInhibitor"})
  void kelvinAndCelsiusGiveTheSameResult(String analysis) {
    String celsius = data(analysis, "\"temperature_C\":80," + WATER).toString();
    assertEquals(celsius, data(analysis, "\"temperature_K\":353.15," + WATER).toString());
    assertFalse(celsius.equals(data(analysis, "\"temperature_C\":60," + WATER).toString()));
  }

  /** The two units also give the same result in the equilibrium analyses, which need no default. */
  @Test
  void equilibriumReadsBothTemperatureUnits() {
    String mineral = "\"mineral\":\"BaSO4\"," + WATER;
    JsonObject celsius = data("electrolyteScaleEquilibrium", "\"temperature_C\":80," + mineral);
    JsonObject kelvin = data("electrolyteScaleEquilibrium", "\"temperature_K\":353.15," + mineral);
    assertEquals(353.15, celsius.get("temperature_K").getAsDouble(), 1.0e-9);
    assertEquals(kelvin.get("precipitatedMass_g").getAsDouble(), celsius.get("precipitatedMass_g").getAsDouble(),
        1.0e-9);
  }

  /** The shipped example runs with each scale analysis when only the name of the analysis is changed. */
  @Test
  void shippedExampleRunsWithEachScaleAnalysis() {
    String example = neqsim.mcp.catalog.ExampleCatalog.getExample("tool", "runChemistry");
    JsonObject arguments = findChemistryJson(JsonParser.parseString(example).getAsJsonObject());
    for (String analysis : new String[] {"electrolyteScale", "multiMineralScale", "electrolyteMultiScaleEquilibrium"}) {
      arguments.addProperty("analysis", analysis);
      JsonObject reply = JsonParser.parseString(ChemistryRunner.run(arguments.toString())).getAsJsonObject();
      assertEquals("success", reply.get("status").getAsString(), analysis + ": " + reply);
    }
    arguments.addProperty("analysis", "electrolyteScaleEquilibrium");
    String message = JsonParser.parseString(ChemistryRunner.run(arguments.toString())).getAsJsonObject()
        .getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
    assertTrue(message.contains("'mineral'") && message.contains("BaSO4, CaSO4_A, CaSO4_G"), message);
    arguments.addProperty("mineral", "BaSO4");
    assertEquals("success", JsonParser.parseString(ChemistryRunner.run(arguments.toString())).getAsJsonObject()
        .get("status").getAsString());
  }

  /**
   * Finds the input of the tool in its example.
   *
   * @param example example from the catalog
   * @return chemistry input
   */
  private static JsonObject findChemistryJson(JsonObject example) {
    JsonObject arguments = example.has("arguments") ? example.getAsJsonObject("arguments") : example;
    com.google.gson.JsonElement json = arguments.has("chemistryJson") ? arguments.get("chemistryJson") : arguments;
    return json.isJsonObject() ? json.getAsJsonObject() : JsonParser.parseString(json.getAsString()).getAsJsonObject();
  }

  /** A litre of brine in mg/L is the same water as the mol amounts that the reply gives. */
  @Test
  void milligramGivesTheSameAsMol() {
    JsonObject fromMilligram = data("electrolyteMultiScaleEquilibrium",
        "\"temperature_C\":80,\"minerals\":[\"BaSO4\",\"CaSO4_A\"]," + WATER);
    JsonObject water = fromMilligram.getAsJsonObject("waterAnalysis");
    // 28 g/L sodium is 1.2179 mol/L. Handbook density of a NaCl brine with 7.2 wt% salt is 1.050 kg/L at 20 °C, so
    // a litre has 1.050 - 0.076 = 0.974 kg water.
    assertEquals(1.21793, water.getAsJsonObject("components_mol").get("Na+").getAsDouble(), 1.0e-4);
    assertEquals(0.974, water.get("waterKgPerL").getAsDouble(), 0.004);
    JsonObject fromMol = data("electrolyteMultiScaleEquilibrium",
        "\"temperature_C\":80,\"minerals\":[\"BaSO4\",\"CaSO4_A\"],\"chargeBalanceIon\":\"Cl-\",\"components\":"
            + water.get("components_mol"));
    assertEquals(fromMol.get("mineralResults"), fromMilligram.get("mineralResults"));
    assertFalse(fromMol.has("waterAnalysis"));
    double barite = fromMilligram.getAsJsonObject("mineralResults").getAsJsonObject("BaSO4").get("precipitatedMass_g")
        .getAsDouble();
    // All the barium would give 0.204 g barite in a litre.
    assertTrue(barite > 0.15 && barite < 0.204, "barite " + barite);
  }

  /** The screening and the equilibrium analyses agree on barite. These are the values in docs/chemistry/mcp.md. */
  @Test
  void scaleAnalysesAgreeOnBarite() {
    String fields = "\"temperature_C\":80,\"pH\":6.4,\"mineral\":\"BaSO4\"," + WATER;
    JsonObject screened = data("multiMineralScale", fields).getAsJsonObject("minerals").getAsJsonObject("BaSO4");
    assertEquals(1.549, screened.get("initialSI").getAsDouble(), 0.001);
    assertEquals(193.6, screened.get("precipitated_mgL").getAsDouble(), 0.1);
    assertEquals(1.549, data("electrolyteScale", fields).get("baso4SaturationIndex").getAsDouble(), 0.001);
    JsonObject single = data("electrolyteScaleEquilibrium", fields);
    assertEquals(1.554, Math.log10(single.get("initialSaturationRatio").getAsDouble()), 0.001);
    assertEquals(0.1938, single.get("precipitatedMass_g").getAsDouble(), 0.0001);
    JsonObject several = data("electrolyteMultiScaleEquilibrium", fields).getAsJsonObject("mineralResults")
        .getAsJsonObject("BaSO4");
    assertEquals(0.1938, several.get("precipitatedMass_g").getAsDouble(), 0.0001);
  }

  /** Without names, the minerals are those of the ions. The reply says that calcite needs its own call. */
  @Test
  void mineralsFollowFromTheIons() {
    JsonObject reply = run("electrolyteMultiScaleEquilibrium", "\"temperature_C\":80,\"pH\":6.4," + WATER);
    JsonObject minerals = reply.getAsJsonObject("data").getAsJsonObject("mineralResults");
    assertEquals("[BaSO4, CaSO4_A, CaSO4_G]", minerals.keySet().toString());
    String warnings = reply.get("warnings").toString();
    assertTrue(warnings.contains("CaCO3 can also form"), warnings);
    assertTrue(warnings.contains("'pH' is not used"), warnings);
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());

    JsonObject clean = run("electrolyteMultiScaleEquilibrium", "\"temperature_C\":80," + SULFATE_WATER);
    assertFalse(clean.has("warnings"), clean.toString());
    String none = refusal("electrolyteMultiScaleEquilibrium", "\"temperature_C\":80,\"na_mgL\":1000,\"cl_mgL\":1542");
    assertTrue(none.contains("None of BaSO4"), none);
  }

  /** The advice in the calcite warning works, and a missing CO2 is seen from the pH. */
  @Test
  void calciteRunsInASecondCallAndComparesThePH() {
    String fields = "\"temperature_C\":80,\"pH\":6.4,\"ignoreIons\":[\"Ba++\",\"Sr++\"],\"sr_mgL\":10," + WATER;
    JsonObject reply = run("electrolyteMultiScaleEquilibrium", fields);
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    JsonObject data = reply.getAsJsonObject("data");
    assertTrue(data.getAsJsonObject("mineralResults").has("CaCO3"));
    double alone = data.get("initialPH").getAsDouble();
    assertTrue(alone > 6.5, "pH " + alone);
    assertTrue(reply.get("warnings").toString().contains("Add 'co2_mgL'"), reply.get("warnings").toString());
    double withCarbonDioxide = data("electrolyteMultiScaleEquilibrium", fields + ",\"co2_mgL\":200").get("initialPH")
        .getAsDouble();
    assertTrue(withCarbonDioxide < alone - 0.3, withCarbonDioxide + " and " + alone);
  }

  /** One error names every field that is missing, and shows an input that works. */
  @Test
  void oneErrorNamesAllMissingFields() {
    JsonObject reply = JsonParser.parseString(ChemistryRunner.run("{\"analysis\":\"electrolyteScaleEquilibrium\"}"))
        .getAsJsonObject();
    String message = reply.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
    for (String field : new String[] {"4 problems", "'temperature_K' or 'temperature_C'", "'pressure_bara'",
        "'components'", "'na_mgL'", "'mineral'"}) {
      assertTrue(message.contains(field), field + " in " + message);
    }
    for (String analysis : new String[] {"electrolyteScaleEquilibrium", "electrolyteMultiScaleEquilibrium"}) {
      String text = JsonParser.parseString(ChemistryRunner.run("{\"analysis\":\"" + analysis + "\"}")).getAsJsonObject()
          .getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
      JsonObject example = JsonParser.parseString(text.substring(text.indexOf("Example: ") + 9)).getAsJsonObject();
      assertEquals(analysis, example.get("analysis").getAsString());
      assertEquals("success",
          JsonParser.parseString(ChemistryRunner.run(example.toString())).getAsJsonObject().get("status").getAsString(),
          "the example in the error must run");
    }
  }

  /** Values that contradict each other or cannot be right are refused instead of one being ignored. */
  @Test
  void contradictionsAndImpossibleValuesAreRefused() {
    String scale = "multiMineralScale";
    assertTrue(
        refusal(scale, "\"temperature_C\":80,\"temperature_K\":333.15," + WATER).contains("different temperatures"));
    assertEquals("success",
        run(scale, "\"temperature_C\":80,\"temperature_K\":353.15," + WATER).get("status").getAsString());
    assertTrue(refusal(scale, "\"temperature_K\":80," + WATER).contains("Use 'temperature_C'"));
    assertTrue(refusal(scale, "\"temperature_C\":80,\"calcium_mgL\":5," + WATER).contains("same quantity"));
    assertTrue(refusal(scale, "\"temperature_C\":80,\"ca_mgL\":-1").contains("zero or more"));
    assertTrue(refusal(scale, "\"temperature_C\":80,\"ca_mgL\":\"much\"").contains("must be a number"));
    String equilibrium = "electrolyteMultiScaleEquilibrium";
    assertTrue(refusal(equilibrium, "\"temperature_C\":-300," + WATER).contains("above 0 K"));
    assertTrue(
        refusal(equilibrium, "\"temperature_C\":80,\"na_mgL\":280000,\"cl_mgL\":460000,\"ca_mgL\":1,\"so4_mgL\":1")
            .contains("g/L of dissolved salt"));
    assertTrue(refusal(equilibrium, "\"temperature_C\":80,\"solventKgPerL\":0.1," + WATER).contains("solventKgPerL"));
  }

  /** The water in mol is used when both are given, and the reply says so. */
  @Test
  void componentsReplaceTheAnalysisWithAWarning() {
    JsonObject reply = run("electrolyteScaleEquilibrium",
        "\"temperature_C\":80,\"mineral\":\"CaSO4_A\",\"na_mgL\":5,\"components\":{\"water\":55.508,\"Na+\":1.0,"
            + "\"Ca++\":0.1,\"Cl-\":1.0,\"SO4--\":0.1}");
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    assertTrue(reply.get("warnings").toString().contains("mg/L are not used"));
  }

  /** A water can move between runChemistry and runFlowAssurance without new field names. */
  @Test
  void bothToolsAcceptBothSpellings() {
    String longNames = "\"temperature_C\":80,\"calcium_mgL\":1800,\"barium_mgL\":120,\"sodium_mgL\":28000,"
        + "\"bicarbonate_mgL\":320,\"sulphate_mgL\":180,\"TDS_mgL\":76000,\"CO2PartialPressure_bara\":1,\"pH\":6.4";
    String shortNames = "\"temperature_K\":353.15,\"ca_mgL\":1800,\"ba_mgL\":120,\"na_mgL\":28000,"
        + "\"hco3_mgL\":320,\"so4_mgL\":180,\"tds_mgL\":76000,\"pCO2_bar\":1,\"pH\":6.4";
    assertEquals(data("multiMineralScale", longNames), data("multiMineralScale", shortNames));
    String request = "{\"analysis\":\"scalePrediction\",\"pressure_bara\":100,";
    JsonObject expected = JsonParser.parseString(FlowAssuranceRunner.run(request + longNames + "}")).getAsJsonObject();
    JsonObject actual = JsonParser.parseString(FlowAssuranceRunner.run(request + shortNames + "}")).getAsJsonObject();
    assertEquals("success", expected.get("status").getAsString(), expected.toString());
    assertEquals(expected.get("data"), actual.get("data"));
    assertEquals(expected.get("warnings"), actual.get("warnings"));
  }

  /** The waters and stations of a profile are read in the same way. */
  @Test
  void profileReadsKelvinAndLongNames() {
    String shortWater = "{\"ca_mgL\":1500,\"ba_mgL\":80,\"sr_mgL\":200,\"fe_mgL\":0,\"mg_mgL\":0,\"na_mgL\":4000,"
        + "\"hco3_mgL\":120,\"so4_mgL\":270,\"tds_mgL\":15000}";
    String longWater = shortWater.replace("ca_", "calcium_").replace("ba_", "barium_").replace("tds_", "TDS_");
    String station = ",\"profilePoints\":[{\"pressure_bara\":100,\"pH\":6.5,";
    JsonObject celsius = data("multiMineralScale",
        "\"formationWater\":" + shortWater + station + "\"temperature_C\":80}]");
    JsonObject kelvin = data("multiMineralScale",
        "\"formationWater\":" + longWater + station + "\"temperature_K\":353.15}]");
    assertEquals(celsius.getAsJsonArray("points").get(0).getAsJsonObject().get("minerals"),
        kelvin.getAsJsonArray("points").get(0).getAsJsonObject().get("minerals"));
  }
}
