package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;

/**
 * Tests for {@link StandardsRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class StandardsRunnerTest {
  private static final String GAS = "{\"standard\":\"ISO6976_2016\",\"model\":\"SRK\",\"components\":{"
      + "\"methane\":0.88,\"ethane\":0.06,\"propane\":0.025,\"n-butane\":0.007,\"i-butane\":0.005,"
      + "\"n-pentane\":0.002,\"nitrogen\":0.01,\"CO2\":0.011}";

  /** Compare the reported gas against direct ISO 6976 calculations at each reference basis. */
  @Test
  void isoReferenceConditions() {
    JsonObject defaults = JsonParser.parseString(StandardsRunner.run(GAS + "}")).getAsJsonObject()
        .getAsJsonObject("data");
    assertEquals(2016, defaults.get("edition").getAsInt());
    assertEquals(41361.44, defaults.get("superiorCalorificValue_kJ_Sm3").getAsDouble(), 0.01);
    assertEquals(51.51551, defaults.get("superiorWobbeIndex_MJ_Sm3").getAsDouble(), 1e-5);
    assertEquals(0.997330, defaults.get("compressionFactor").getAsDouble(), 1e-6);
    String refs = "\"volumeReferenceTemperature_C\":0,\"energyReferenceTemperature_C\":25";
    JsonObject normal = JsonParser.parseString(StandardsRunner.run(GAS + ",\"standardConfig\":{" + refs + "}}"))
        .getAsJsonObject().getAsJsonObject("data");
    assertEquals(43612.12, normal.get("superiorCalorificValue_kJ_Nm3").getAsDouble(), 0.01);
    assertFalse(normal.has("superiorCalorificValue_kJ_Sm3"));
    assertEquals(normal,
        JsonParser.parseString(StandardsRunner.run(GAS + "," + refs + "}")).getAsJsonObject().get("data"));
    JsonObject mass = JsonParser.parseString(StandardsRunner.run(GAS + ",\"calculationType\":\"mass\"}"))
        .getAsJsonObject().getAsJsonObject("data");
    assertEquals(52355.25, mass.get("superiorCalorificValue_kJ_kg").getAsDouble(), 0.01);
    assertEquals("kJ/kg", mass.get("energyUnit").getAsString());
    assertFalse(mass.has("superiorWobbeIndex_MJ_Sm3"));
    JsonObject older = JsonParser.parseString(StandardsRunner.run(GAS.replace("_2016", "") + "}")).getAsJsonObject()
        .getAsJsonObject("data");
    assertEquals(41364.12, older.get("superiorCalorificValue_kJ_Sm3").getAsDouble(), 0.01);
  }

  /** Components outside the standard give a warning, and ISO 6976 never claims that a specification is met. */
  @Test
  void isoComponentsOutsideTheStandardGiveWarnings() {
    String start = "{\"standard\":\"ISO6976\",\"model\":\"SRK\",\"components\":{";
    JsonObject listed = JsonParser.parseString(StandardsRunner.run(start + "\"CO\":0.0001,\"methane\":0.9999}}"))
        .getAsJsonObject();
    assertFalse(listed.has("warnings"));
    assertFalse(listed.has("qualityGate"));
    assertFalse(listed.getAsJsonObject("data").has("isOnSpec"));
    assertEquals(0, listed.getAsJsonObject("data").getAsJsonArray("componentsNotDefinedByStandard").size());

    JsonObject estimated = JsonParser.parseString(StandardsRunner.run(start + "\"MEG\":0.0001,\"methane\":0.9999}}"))
        .getAsJsonObject();
    assertEquals(1, estimated.getAsJsonArray("warnings").size());
    assertEquals("warning", estimated.getAsJsonObject("qualityGate").get("verdict").getAsString());

    JsonObject missing = JsonParser.parseString(StandardsRunner.run(start + "\"R134a\":0.01,\"methane\":0.99}}"))
        .getAsJsonObject();
    assertEquals(2, missing.getAsJsonArray("warnings").size());
    assertEquals("R134a",
        missing.getAsJsonObject("data").getAsJsonArray("componentsWithoutHeatingValue").get(0).getAsString());
  }

  /** Ambiguous or unsupported options must not silently fall back to volume at 15 C. */
  @Test
  void invalidIsoConfiguration() {
    for (String option : new String[] {"\"standardConfig\":{\"typo\":0}", "\"calculationType\":\"invalid\"",
        "\"calculationType\":\"mass\",\"standardConfig\":{\"calculationType\":\"volume\"}"}) {
      assertEquals("error", JsonParser.parseString(StandardsRunner.run(GAS + "," + option + "}")).getAsJsonObject()
          .get("status").getAsString());
    }
  }

  @Test
  void testISO6976() {
    String result = StandardsRunner.run(ExampleCatalog.standardISO6976());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "ISO6976 failed: " + result);
  }

  @Test
  void testNullInput() {
    String result = StandardsRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  /** Gas and oil of NeqSim-Colab issue 700. */
  private static final String ISSUE_GAS = "'components':{'methane':0.90,'ethane':0.065,'propane':0.022,'i-butane':0.004,"
      + "'n-butane':0.005,'nitrogen':0.004}";
  private static final String ISSUE_OIL = "'components':{'propane':0.01,'n-butane':0.03,'n-pentane':0.06,'n-hexane':0.10,"
      + "'n-heptane':0.20,'n-octane':0.25,'n-nonane':0.20,'nC10':0.15}";

  /**
   * Runs a standard.
   *
   * @param standard standard name
   * @param fluid components in single quotes
   * @param more more fields that start with a comma, in single quotes
   * @return the reply
   */
  private static JsonObject calculate(String standard, String fluid, String more) {
    return JsonParser
        .parseString(StandardsRunner.run(("{'standard':'" + standard + "'," + fluid + more + "}").replace('\'', '"')))
        .getAsJsonObject();
  }

  /** No standard may say success without a value. */
  @Test
  void everyStandardGivesAValueOrAnError() {
    for (String standard : StandardsRunner.getSupportedStandards()) {
      String fluid = standard.startsWith("ASTM") || standard.startsWith("BSW") ? ISSUE_OIL : ISSUE_GAS;
      JsonObject reply = calculate(standard, fluid, "");
      if ("error".equals(reply.get("status").getAsString())) {
        assertTrue(java.util.Arrays.asList("ISO18453", "ISO15112", "ISO6578", "AGA3", "AGA7", "ASTM_D2500", "ASTM_D97")
            .contains(standard), standard + ": " + reply);
        continue;
      }
      long values = reply.getAsJsonObject("data").entrySet().stream()
          .filter(entry -> entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber())
          .count();
      assertTrue(values > 0, standard);
      JsonObject wrong = calculate(standard, fluid, ",'standardConfig':{'typo':1}");
      assertEquals("error", wrong.get("status").getAsString(), standard);
    }
  }

  /**
   * Compares with values from other sources (GERG-2008 with CoolProp and hand calculations).
   *
   * @param standard standard name
   * @param more more input
   * @param field result field
   * @param expected expected value
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {"ISO12213|,'temperature_C':10,'pressure_bara':70|compressionFactor|0.81368",
      "ISO13443||volumeConversionFactor|0.94747", "ISO6578|,'temperature_C':-162|density_kg_m3|460.1",
      "GPA2172||idealGrossHeatingValue_BTU_ft3|1108.7", "GPA2172||C2PlusLiquids_gal_Mcf|2.626",
      "AGA3|,'temperature_C':15,'pressure_bara':70,'standardConfig':{'orificeDiameter_mm':100,'pipeDiameter_mm':200,"
          + "'differentialPressure_mbar':250}|massFlowRate_kg_s|8.72"})
  void valuesAgreeWithOtherSources(String standard, String more, String field, double expected) {
    JsonObject reply = calculate(standard, ISSUE_GAS, more == null ? "" : more);
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    assertEquals(expected, reply.getAsJsonObject("data").get(field).getAsDouble(), 0.01 * expected);
  }

  @Test
  void missingInputIsNamed() {
    String reply = calculate("AGA3", ISSUE_GAS, ",'standardConfig':{'pipeDiameter_mm':200}").toString();
    assertTrue(reply.contains("AGA3 needs standardConfig.orificeDiameter_mm"), reply);
    assertTrue(calculate("ISO6578", ISSUE_GAS, "").toString().contains("not liquid"));
    assertTrue(calculate("ISO18453", ISSUE_GAS, "").toString().contains("must have water"));
    assertEquals("error",
        calculate("ISO12213", ISSUE_GAS, ",'pressure':{'value':70,'unit':'psig'}").get("status").getAsString());
  }

  /** An unknown model gave the result of SRK, and a second temperature or pressure was ignored without a message. */
  @Test
  void unknownModelAndDoubleConditionsAreRefused() {
    String model = calculate("ISO12213", ISSUE_GAS, ",'model':'GERG'").toString();
    assertTrue(model.contains("Unknown model: GERG"), model);
    assertEquals("success", calculate("ISO12213", ISSUE_GAS, ",'model':'gerg2008'").get("status").getAsString());
    for (String twice : new String[] {",'temperature':300,'temperature_C':10", ",'pressure':70,'pressure_bara':60"}) {
      String reply = calculate("ISO12213", ISSUE_GAS, twice).toString();
      assertTrue(reply.contains("only once"), reply);
    }
    double psia = calculate("ISO12213", ISSUE_GAS, ",'temperature_C':10,'pressure':{'value':1015.264,'unit':'psia'}")
        .getAsJsonObject("data").get("compressionFactor").getAsDouble();
    double bara = calculate("ISO12213", ISSUE_GAS, ",'temperature_C':10,'pressure_bara':70").getAsJsonObject("data")
        .get("compressionFactor").getAsDouble();
    assertEquals(bara, psia, 1e-6);
  }

  @Test
  void limitThatFailsIsShown() {
    JsonObject data = calculate("EN16726", ISSUE_GAS, "").getAsJsonObject("data");
    assertFalse(data.get("isOnSpec").getAsBoolean());
    JsonObject wobbe = data.getAsJsonArray("specificationLimits").get(0).getAsJsonObject();
    assertEquals("superiorWobbeIndex", wobbe.get("property").getAsString());
    assertFalse(wobbe.get("pass").getAsBoolean());
    assertEquals(54.72, wobbe.get("maximum").getAsDouble(), 1e-9);
    assertTrue(data.getAsJsonArray("specificationLimits").get(1).getAsJsonObject().get("pass").getAsBoolean());
  }

  @Test
  void distillationCurveStartsAtTheInitialBoilingPoint() {
    JsonObject data = calculate("ASTM_D86", ISSUE_OIL, "").getAsJsonObject("data");
    JsonObject first = data.getAsJsonArray("distillationCurve").get(0).getAsJsonObject();
    assertEquals(data.get("IBP_C").getAsDouble(), first.get("temperature_C").getAsDouble(), 1e-6);
    assertEquals(first.get("temperature_C").getAsDouble() + 273.15, first.get("temperature_K").getAsDouble(), 1e-9);
  }
}
