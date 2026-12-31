package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;

/**
 * Tests for {@link BioprocessRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class BioprocessRunnerTest {

  @Test
  void testAnaerobicDigestion() {
    String result = BioprocessRunner.run(ExampleCatalog.bioprocessAnaerobicDigestion());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Anaerobic digestion failed: " + result);
  }

  @Test
  void testGasification() {
    String result = BioprocessRunner.run(ExampleCatalog.bioprocessGasification());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Gasification failed: " + result);
  }

  @Test
  void testNullInput() {
    String result = BioprocessRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  /**
   * Runs a gasifier case that differs from the shipped example in one property.
   *
   * @param name property name
   * @param value new value, or null to remove the property
   * @return reply
   */
  private static JsonObject runGasifier(String name, Object value) {
    JsonObject input = JsonParser.parseString(ExampleCatalog.bioprocessGasification()).getAsJsonObject();
    input.remove(name);
    if (value instanceof Number) {
      input.addProperty(name, (Number) value);
    } else if (value instanceof JsonObject) {
      input.add(name, (JsonObject) value);
    }
    return JsonParser.parseString(BioprocessRunner.run(input.toString())).getAsJsonObject();
  }

  /** The shipped example gives a realistic syngas and passes without warnings. */
  @Test
  void testGasificationExampleIsRealistic() {
    JsonObject reply = JsonParser.parseString(BioprocessRunner.run(ExampleCatalog.bioprocessGasification()))
        .getAsJsonObject();
    JsonObject data = reply.getAsJsonObject("data");
    assertEquals(0.79, data.get("coldGasEfficiency").getAsDouble(), 0.03);
    assertEquals(2.9, data.get("syngasYield_Nm3PerKg").getAsDouble(), 0.15);
    assertEquals(850.0, data.get("syngasTemperature_C").getAsDouble(), 0.01);
    assertTrue(data.getAsJsonObject("syngasComposition_molFrac").get("hydrogen").getAsDouble() > 0.1);
    assertFalse(reply.has("qualityGate"));
  }

  /** A cold gas efficiency outside 0.1 to 1 does not pass the quality gate. */
  @Test
  void testImplausibleGasificationDoesNotPass() {
    JsonObject reply = runGasifier("equivalenceRatio", 1.0);
    assertTrue(reply.getAsJsonObject("data").get("coldGasEfficiency").getAsDouble() < 0.1);
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(1, reply.getAsJsonArray("warnings").size());
  }

  /** A dry-basis composition with ash and the same material on a dry-ash-free basis give the same result. */
  @Tag("slow")
  @Test
  void testCompositionBasisDoesNotChangeResult() {
    JsonObject biomass = new JsonObject();
    double[] dryBasis = {50.0, 6.0, 42.0, 0.5, 0.1};
    String[] names = {"carbon", "hydrogen", "oxygen", "nitrogen", "sulfur"};
    for (int i = 0; i < names.length; i++) {
      biomass.addProperty(names[i], dryBasis[i] / 0.986);
    }
    biomass.addProperty("ash", 1.4);
    biomass.addProperty("moisture", 0.15);
    double expected = runGasifier("unused", null).getAsJsonObject("data").get("coldGasEfficiency").getAsDouble();
    double actual = runGasifier("biomass", biomass).getAsJsonObject("data").get("coldGasEfficiency").getAsDouble();
    assertEquals(expected, actual, 1.0e-6);
  }

  /** Missing or invalid biomass data gives an error reply. */
  @Test
  void testInvalidBiomassIsRejected() {
    assertEquals("error", runGasifier("biomass", null).get("status").getAsString());
    assertEquals("error", runGasifier("biomass", new JsonObject()).get("status").getAsString());
    JsonObject moistureInPercent = new JsonObject();
    moistureInPercent.addProperty("carbon", 50.0);
    moistureInPercent.addProperty("moisture", 15.0);
    assertEquals("error", runGasifier("biomass", moistureInPercent).get("status").getAsString());
  }

  /**
   * Runs fast pyrolysis of 1000 kg/hr dry wood with 15 % moisture.
   *
   * @param temperature temperature in C
   * @param mode pyrolysis mode
   * @return reply
   */
  private static JsonObject runPyrolysis(double temperature, String mode) {
    return JsonParser
        .parseString(BioprocessRunner.run("{\"reactorType\":\"pyrolysis\",\"mode\":\"" + mode + "\",\"temperature_C\":"
            + temperature + ",\"feedRate_kgPerHr\":1000,\"biomass\":{\"carbon\":50,\"hydrogen\":6,\"oxygen\":42,"
            + "\"nitrogen\":0.5,\"sulfur\":0.1,\"ash\":1,\"moisture\":0.15}}"))
        .getAsJsonObject();
  }

  /** The product flows add up to the dry feed and its moisture, and the gas is a fuel. */
  @Test
  void testPyrolysisProductsAddUpToFeed() {
    JsonObject reply = runPyrolysis(500.0, "FAST");
    assertEquals("success", reply.get("status").getAsString());
    JsonObject data = reply.getAsJsonObject("data");
    double products = data.get("gasFlow_kgPerHr").getAsDouble() + data.get("bioOilFlow_kgPerHr").getAsDouble()
        + data.get("biocharFlow_kgPerHr").getAsDouble();
    assertEquals(1000.0 / 0.85, products, 1.0);
    assertTrue(data.get("gasLHV_MjPerNm3").getAsDouble() > 5.0);
    assertFalse(data.getAsJsonObject("gasComposition_molFrac").has("oxygen"));
    assertFalse(reply.has("qualityGate"));
  }

  /** Yields that need an unusual bio-oil lower the quality gate. */
  @Test
  void testPyrolysisWarningLowersQualityGate() {
    JsonObject reply = runPyrolysis(600.0, "FLASH");
    assertEquals("success", reply.get("status").getAsString());
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(1, reply.getAsJsonArray("warnings").size());
  }

  /** Pyrolysis without a biomass composition gives an error reply. */
  @Test
  void testPyrolysisNeedsBiomass() {
    JsonObject reply = JsonParser.parseString(BioprocessRunner.run("{\"reactorType\":\"pyrolysis\"}"))
        .getAsJsonObject();
    assertEquals("error", reply.get("status").getAsString());
  }

  /** The schema calls the reactor fermenter. That name used to run the anaerobic digester. */
  @Test
  void testFermenterIsTheFermentationReactor() {
    String input = "{\"reactorType\":\"%s\",\"kineticModel\":\"MONOD\",\"residenceTime_hr\":20.0}";
    JsonObject fermenter = JsonParser.parseString(BioprocessRunner.run(String.format(input, "fermenter")))
        .getAsJsonObject();
    JsonObject fermentation = JsonParser.parseString(BioprocessRunner.run(String.format(input, "fermentation")))
        .getAsJsonObject();
    assertEquals("success", fermenter.get("status").getAsString(), fermenter.toString());
    assertEquals(fermentation.get("data"), fermenter.get("data"));
  }

  /** An unknown reactor must not give the result of another reactor. */
  @Test
  void testUnknownReactorTypeIsRefused() {
    String reply = BioprocessRunner
        .run("{\"reactorType\":\"fermentor\",\"feedRate_kgPerHr\":5000,\"totalSolidsFraction\":0.25}");
    assertTrue(reply.contains("UNKNOWN_REACTOR_TYPE"), reply);
  }

  /** One of the two feed values alone would be dropped, so the reply names both. */
  @Test
  void testDigesterNeedsFeedAndSolids() {
    String reply = BioprocessRunner.run("{\"reactorType\":\"anaerobicDigester\",\"feedRate_kgPerHr\":5000}");
    assertTrue(reply.contains("INPUT_ERROR") && reply.contains("totalSolidsFraction"), reply);
  }

  /**
   * Runs the shipped digester example with other values.
   *
   * @param changes JSON object with the properties to replace
   * @return reply
   */
  private static JsonObject runDigester(String changes) {
    JsonObject input = JsonParser.parseString(ExampleCatalog.bioprocessAnaerobicDigestion()).getAsJsonObject();
    JsonParser.parseString(changes).getAsJsonObject().entrySet().forEach(e -> input.add(e.getKey(), e.getValue()));
    return JsonParser.parseString(BioprocessRunner.run(input.toString())).getAsJsonObject();
  }

  /** The shipped digester example names its model and limits, and passes without warnings. */
  @Test
  void testDigesterReplyNamesModel() {
    JsonObject reply = runDigester("{}");
    JsonObject data = reply.getAsJsonObject("data");
    assertEquals("anaerobic-digestion-empirical-yield-v1", data.get("digestionModel").getAsString());
    assertTrue(data.getAsJsonArray("modelLimitations").toString().contains("do not change with digester temperature"));
    assertEquals(500.0 / 48.0, data.get("hydraulicRetentionTime_days").getAsDouble(), 1.0e-9);
    assertFalse(reply.has("qualityGate"));
  }

  /** Solids in percent give an error that states the fraction. */
  @Test
  void testDigesterSolidsInPercentAreRefused() {
    JsonObject reply = runDigester("{\"totalSolidsFraction\": 8.0}");
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.toString().contains("For 8.0 % give 0.08"), reply.toString());
  }

  /** A temperature that the default yield does not cover lowers the gate; the first-order model responds to it. */
  @Test
  void testDigesterTemperature() {
    JsonObject cold = runDigester("{\"temperature_C\": 20.0}");
    assertEquals("warning", cold.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(1, cold.getAsJsonArray("warnings").size());
    String firstOrder = "\"digestionModel\": \"FIRST_ORDER_HYDROLYSIS\"}";
    double warmFlow = runDigester("{" + firstOrder).getAsJsonObject("data").get("biogasFlowRate_Nm3PerDay")
        .getAsDouble();
    JsonObject coldKinetic = runDigester("{\"temperature_C\": 20.0, " + firstOrder);
    assertTrue(coldKinetic.getAsJsonObject("data").get("biogasFlowRate_Nm3PerDay").getAsDouble() < 0.5 * warmFlow);
    assertFalse(coldKinetic.has("qualityGate"));
  }

  /** The first-order model needs the volume, and an unknown model name is refused. */
  @Test
  void testDigesterModelSelectionIsChecked() {
    JsonObject noVolume = JsonParser
        .parseString(BioprocessRunner.run("{\"reactorType\":\"anaerobicDigester\",\"feedRate_kgPerHr\":2000,"
            + "\"totalSolidsFraction\":0.08,\"digestionModel\":\"FIRST_ORDER_HYDROLYSIS\"}"))
        .getAsJsonObject();
    assertEquals("error", noVolume.get("status").getAsString());
    assertTrue(noVolume.toString().contains("volume_m3"));
    assertEquals("error", runDigester("{\"digestionModel\": \"ADM1\"}").get("status").getAsString());
    assertEquals("success", runDigester("{\"digestionModel\": \"PRESCRIBED_YIELD\"}").get("status").getAsString());
  }
}
