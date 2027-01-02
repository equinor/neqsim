package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for the PhaseEnvelopeRunner.
 */
class PhaseEnvelopeRunnerTest {

  @Test
  void validatesAmountsBeforeTracing() {
    for (String composition : new String[] {"{\"methane\":0,\"ethane\":0}", "{\"methane\":1.01,\"ethane\":-0.01}",
        "{\"methane\":1,\"ethane\":1e999}", "{\"methane\":1,\"ethane\":null}", "[]"}) {
      JsonObject response = JsonParser.parseString(PhaseEnvelopeRunner.run("{\"components\":" + composition + "}"))
          .getAsJsonObject();
      assertEquals("INVALID_COMPOSITION", response.get("code").getAsString());
      assertFalse(response.getAsJsonObject("validation").get("valid").getAsBoolean());
      if (composition.contains("ethane") && !composition.endsWith(":0}")) {
        assertTrue(response.get("message").getAsString().contains("ethane"));
      }
    }
  }

  @Test
  void reportsEffectiveNaturalGasFeedAndPreservesEnvelope() {
    String components = "{\"methane\":850,\"ethane\":70,\"propane\":30,\"i-butane\":7,\"n-butane\":11,"
        + "\"i-pentane\":3,\"n-pentane\":3,\"n-hexane\":2.5,\"n-heptane\":1.5,\"CO2\":14,\"nitrogen\":8}";
    JsonObject amounts = JsonParser.parseString(components).getAsJsonObject();
    JsonObject normalized = new JsonObject();
    for (String name : amounts.keySet()) {
      normalized.addProperty(name, amounts.get(name).getAsDouble() / 1000.0);
    }
    String prefix = "{\"model\":\"PR\",\"components\":";
    JsonObject reference = JsonParser.parseString(PhaseEnvelopeRunner.run(prefix + normalized + "}")).getAsJsonObject();
    JsonObject data = JsonParser.parseString(PhaseEnvelopeRunner.run(prefix + components + "}")).getAsJsonObject()
        .getAsJsonObject("data");
    assertEquals("mole_fraction", data.getAsJsonObject("feed").get("basis").getAsString());
    JsonObject effective = data.getAsJsonObject("feed").getAsJsonObject("components");
    for (String name : normalized.keySet()) {
      assertEquals(normalized.get(name).getAsDouble(), effective.get(name).getAsDouble(), 1e-12);
    }
    assertEquals(reference.get("numberOfPoints"), data.get("numberOfPoints"));
    for (int i = 0; i < data.getAsJsonArray("envelope").size(); i++) {
      JsonObject actual = data.getAsJsonArray("envelope").get(i).getAsJsonObject();
      JsonObject expected = reference.getAsJsonArray("envelope").get(i).getAsJsonObject();
      assertEquals(expected.get("branch"), actual.get("branch"));
      for (String key : new String[] {"pressure_bara", "temperature_K"}) {
        assertEquals(expected.get(key).getAsDouble(), actual.get(key).getAsDouble(), 1e-3);
      }
    }
    normalized.addProperty("argon", 0);
    JsonObject withZero = JsonParser.parseString(PhaseEnvelopeRunner.run(prefix + normalized + "}")).getAsJsonObject();
    assertEquals(0.0, withZero.getAsJsonObject("data").getAsJsonObject("feed").getAsJsonObject("components")
        .get("argon").getAsDouble(), 0.0);
  }

  @Test
  void testNaturalGasEnvelope() {
    String json = "{" + "\"model\": \"SRK\","
        + "\"components\": {\"methane\": 0.80, \"ethane\": 0.10, \"propane\": 0.05, \"n-butane\": 0.03, \"n-pentane\": 0.02}"
        + "}";

    String result = PhaseEnvelopeRunner.run(json);
    assertNotNull(result);

    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue("success".equals(obj.get("status").getAsString()), "Expected success but got: " + result);
    assertTrue(obj.has("envelope"));
    assertTrue(obj.has("apiVersion"));
    assertTrue(obj.has("tool"));
    assertTrue(obj.has("data"));
    assertTrue(obj.has("validation"));
    assertTrue(obj.has("qualityGate"));
    assertTrue(obj.has("warnings"));
    assertTrue(obj.getAsJsonArray("envelope").size() > 0, "Envelope should have data points");
    assertTrue(obj.has("provenance"), "Response should include provenance metadata");
    assertTrue(obj.getAsJsonObject("provenance").has("benchmarkTrustLevel"));
    assertTrue(obj.has("model"));

    // Regression: getPoints(0) is {dewT, dewP, bubT, bubP}; reading it as {P, T} gave T ~ 1 K.
    boolean sawDew = false;
    boolean sawBubble = false;
    for (JsonElement el : obj.getAsJsonArray("envelope")) {
      JsonObject pt = el.getAsJsonObject();
      double tC = pt.get("temperature_C").getAsDouble();
      double p = pt.get("pressure_bara").getAsDouble();
      assertTrue(tC > -180.0 && tC < 100.0, "Unphysical envelope temperature " + tC + " C");
      assertTrue(p > 0.0 && p < 500.0, "Unphysical envelope pressure " + p + " bara");
      String branch = pt.get("branch").getAsString();
      sawDew |= "dew".equals(branch);
      sawBubble |= "bubble".equals(branch);
    }
    assertTrue(sawDew && sawBubble, "Envelope should contain both dew and bubble branches");

    JsonObject crit = obj.getAsJsonObject("criticalPoints");
    assertTrue(crit.has("cricondenbar") && crit.has("cricondentherm"));
    double ccbT = crit.getAsJsonObject("cricondenbar").get("temperature_C").getAsDouble();
    double cctT = crit.getAsJsonObject("cricondentherm").get("temperature_C").getAsDouble();
    assertTrue(ccbT > -120.0 && ccbT < 60.0, "Cricondenbar T unphysical: " + ccbT);
    assertTrue(cctT >= ccbT - 1.0, "Cricondentherm T should not be below cricondenbar T");
  }

  /**
   * A trace limit preserves finite points for diagnosis while withholding global extrema.
   *
   * @param input gas mixture and equation of state
   */
  @ParameterizedTest
  @ValueSource(strings = {"""
      {"model":"SRK","components":{"nitrogen":0.50,"methane":0.43,"ethane":0.04,"propane":0.02,"n-hexane":0.01}}
      """})
  void returnsDiagnosticPointsForTruncatedEnvelope(String input) {
    JsonObject response = JsonParser.parseString(PhaseEnvelopeRunner.run(input)).getAsJsonObject();
    assertEquals("error", response.get("status").getAsString());
    assertEquals("CALCULATION_ERROR", response.get("code").getAsString());
    assertEquals("failed", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertFalse(response.has("criticalPoints"));
    JsonObject data = response.getAsJsonObject("data");
    assertNotNull(data, response::toString);
    assertTrue(data.has("traceComplete"), response::toString);
    assertFalse(data.get("traceComplete").getAsBoolean());
    assertFalse(data.has("criticalPoints"));
    assertEquals(data.getAsJsonArray("envelope").size(), data.get("numberOfPoints").getAsInt());

    int dewPoints = 0;
    for (JsonElement element : data.getAsJsonArray("envelope")) {
      JsonObject point = element.getAsJsonObject();
      double temperature = point.get("temperature_K").getAsDouble();
      double pressure = point.get("pressure_bara").getAsDouble();
      assertTrue(Double.isFinite(temperature) && temperature > 0.0);
      assertTrue(Double.isFinite(pressure) && pressure > 0.0);
      if ("dew".equals(point.get("branch").getAsString())) {
        dewPoints++;
      }
    }
    assertTrue(dewPoints >= 50, "The initial dew branch should remain available for diagnosis");
  }

  /**
   * Runs the lean gas of NeqSim-Colab issue 937 with one more component.
   *
   * @param model equation of state
   * @param component added component
   * @param amount moles of it compared with one mole of dry gas, or zero for the dry gas
   * @return response of the tool
   */
  private static JsonObject runLeanGasWith(String model, String component, double amount) {
    JsonObject components = JsonParser
        .parseString("{\"methane\":0.90,\"ethane\":0.06,\"propane\":0.03,\"nitrogen\":0.01}").getAsJsonObject();
    if (amount > 0.0) {
      components.addProperty(component, amount);
    }
    JsonObject input = new JsonObject();
    input.addProperty("model", model);
    input.add("components", components);
    return JsonParser.parseString(PhaseEnvelopeRunner.run(input.toString())).getAsJsonObject();
  }

  /**
   * A gas with water, methanol or glycol gives the envelope of the gas without it, the aqueous dew line on its own, and
   * a warning that says so.
   *
   * @param model equation of state
   * @param component added component
   * @param amount moles of it compared with one mole of dry gas
   * @param aqueousMaximumC highest temperature of the aqueous dew line in degrees Celsius
   * @param cricondenthermC cricondentherm of the dry gas in degrees Celsius
   */
  @ParameterizedTest
  @CsvSource({"SRK, MEG, 1e-5, 28.75, -43.59", "SRK, water, 0.01, 133.32, -43.59", "PR, water, 0.01, 156.12, -44.45",
      "CPA, water, 0.01, 148.78, -44.28", "SRK, methanol, 0.005, 22.67, -43.59"})
  void aqueousDewLineIsGivenApartFromTheEnvelope(String model, String component, double amount, double aqueousMaximumC,
      double cricondenthermC) {
    JsonObject response = runLeanGasWith(model, component, amount);
    assertEquals("success", response.get("status").getAsString(), response::toString);
    assertEquals("warning", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    String warning = response.getAsJsonArray("warnings").get(0).getAsString();
    assertTrue(warning.contains("without " + component), warning);
    assertEquals(!"CPA".equals(model), warning.contains("CPA is the recommended model"), warning);
    assertEquals(cricondenthermC,
        response.getAsJsonObject("criticalPoints").getAsJsonObject("cricondentherm").get("temperature_C").getAsDouble(),
        0.05);

    JsonObject data = response.getAsJsonObject("data");
    assertEquals(1, data.getAsJsonArray("separatedComponents").size());
    assertEquals(component, data.getAsJsonArray("separatedComponents").get(0).getAsString());
    double highestPressure = 0.0;
    double highestTemperature = Double.NEGATIVE_INFINITY;
    for (JsonElement element : data.getAsJsonArray("aqueousDewLine")) {
      JsonObject point = element.getAsJsonObject();
      assertEquals("aqueousDew", point.get("branch").getAsString());
      highestPressure = Math.max(highestPressure, point.get("pressure_bara").getAsDouble());
      highestTemperature = Math.max(highestTemperature, point.get("temperature_C").getAsDouble());
    }
    assertTrue(highestPressure > 980.0 && highestPressure <= 1000.0);
    assertEquals(aqueousMaximumC, highestTemperature, 1.0);
    for (JsonElement element : data.getAsJsonArray("envelope")) {
      assertTrue(element.getAsJsonObject().get("temperature_C").getAsDouble() < cricondenthermC + 0.1);
    }
  }

  /**
   * The dry lean gas passes without a warning and without fields for an aqueous liquid.
   *
   * @param model equation of state
   * @param cricondenthermC cricondentherm in degrees Celsius
   */
  @ParameterizedTest
  @CsvSource({"SRK, -43.59", "PR, -44.45", "CPA, -44.28"})
  void dryGasHasNoAqueousDewLine(String model, double cricondenthermC) {
    JsonObject response = runLeanGasWith(model, "water", 0.0);
    assertEquals("success", response.get("status").getAsString(), response::toString);
    assertEquals("passed", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(0, response.getAsJsonArray("warnings").size());
    assertFalse(response.getAsJsonObject("data").has("aqueousDewLine"));
    assertFalse(response.getAsJsonObject("data").has("separatedComponents"));
    assertEquals(cricondenthermC,
        response.getAsJsonObject("criticalPoints").getAsJsonObject("cricondentherm").get("temperature_C").getAsDouble(),
        0.05);
  }

  /** Before, CPA gave -46.59 °C with a passed gate here, because the dew line was lost at 63 bara. */
  @Test
  void traceOfGlycolDoesNotMoveTheCricondentherm() {
    JsonObject response = runLeanGasWith("CPA", "MEG", 1e-5);
    assertEquals("success", response.get("status").getAsString(), response::toString);
    assertEquals("warning", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(-44.28,
        response.getAsJsonObject("criticalPoints").getAsJsonObject("cricondentherm").get("temperature_C").getAsDouble(),
        0.05);
  }

  /** When the gas itself has no closed envelope, the error keeps the aqueous dew line beside the diagnostic points. */
  @Test
  void failedEnvelopeKeepsTheAqueousDewLine() {
    JsonObject response = JsonParser
        .parseString(PhaseEnvelopeRunner.run("{\"model\":\"SRK\",\"components\":{\"nitrogen\":0.50,\"methane\":0.43,"
            + "\"ethane\":0.04,\"propane\":0.02,\"n-hexane\":0.01,\"water\":0.01}}"))
        .getAsJsonObject();
    assertEquals("error", response.get("status").getAsString());
    assertEquals("failed", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject data = response.getAsJsonObject("data");
    assertFalse(data.get("traceComplete").getAsBoolean());
    assertEquals("water", data.getAsJsonArray("separatedComponents").get(0).getAsString());
    assertTrue(data.getAsJsonArray("aqueousDewLine").size() > 50);
  }

  @Test
  void testMissingComponents() {
    String json = "{\"model\": \"SRK\"}";
    String result = PhaseEnvelopeRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue("error".equals(obj.get("status").getAsString()));
    assertTrue(obj.has("apiVersion"));
    assertTrue(obj.has("validation"));
    assertTrue(obj.has("qualityGate"));
  }

  @Test
  void testNullInput() {
    String result = PhaseEnvelopeRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertTrue("error".equals(obj.get("status").getAsString()));
  }

  /** A split into two liquids opens the bubble line of methane and n-decane. The critical point is still returned. */
  @Test
  void liquidLiquidSplitGivesPointsWithAWarning() {
    JsonObject result = JsonParser
        .parseString(PhaseEnvelopeRunner.run("{\"model\":\"SRK\",\"components\":{\"methane\":0.7,\"nC10\":0.3}}"))
        .getAsJsonObject();

    assertEquals("success", result.get("status").getAsString(), result::toString);
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").get(0).getAsString().contains("two liquids"));
    assertTrue(result.getAsJsonObject("data").get("bubbleLineOpen").getAsBoolean());
    JsonObject points = result.getAsJsonObject("criticalPoints");
    assertEquals(548.17, points.getAsJsonObject("criticalPoint").get("temperature_K").getAsDouble(), 0.01);
    assertEquals(166.47, points.getAsJsonObject("criticalPoint").get("pressure_bara").getAsDouble(), 0.01);
    assertEquals(298.6, points.getAsJsonObject("cricondenbar").get("pressure_bara").getAsDouble(), 0.1);
  }

  /** The envelope of a mixture with an azeotrope goes on to the critical point (NeqSim-Colab issue 918). */
  @Test
  void azeotropeIsNotTheTopOfTheEnvelope() {
    JsonObject result = JsonParser
        .parseString(PhaseEnvelopeRunner.run("{\"model\":\"PR\",\"components\":{\"CO2\":0.7,\"ethane\":0.3}}"))
        .getAsJsonObject();

    assertEquals("passed", result.getAsJsonObject("qualityGate").get("verdict").getAsString(), result::toString);
    JsonObject points = result.getAsJsonObject("criticalPoints");
    assertEquals(291.72, points.getAsJsonObject("criticalPoint").get("temperature_K").getAsDouble(), 0.01);
    assertEquals(61.24, points.getAsJsonObject("criticalPoint").get("pressure_bara").getAsDouble(), 0.01);
    assertEquals(291.72, points.getAsJsonObject("cricondentherm").get("temperature_K").getAsDouble(), 0.01);
  }

  /** An envelope without a critical point has points but no reliable maxima, and does not pass the quality gate. */
  @Test
  void missingTopGivesPointsWithAWarning() {
    JsonObject result = JsonParser
        .parseString(PhaseEnvelopeRunner.run("{\"model\":\"SRK\",\"components\":{\"nC20\":0.02,\"methane\":0.98}}"))
        .getAsJsonObject();

    assertEquals("success", result.get("status").getAsString(), result::toString);
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").get(0).getAsString().contains("No critical point was found"));
    assertFalse(result.getAsJsonObject("criticalPoints").has("criticalPoint"));
  }

  /**
   * With much hydrogen the dew line itself rises to the pressure limit (NeqSim-Colab issue 839). The points and the
   * cricondentherm are returned with a warning, and no cricondenbar or critical point is claimed.
   *
   * @param components gas composition as JSON
   * @param cricondentherm expected cricondentherm in degrees Celsius, from the issue
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "{'hydrogen':0.60,'methane':0.20,'ethane':0.10,'propane':0.07,'n-butane':0.03} | 29.4",
      "{'hydrogen':0.55,'methane':0.25,'CO':0.08,'nitrogen':0.05,'ethylene':0.04,'CO2':0.03} | -77.7"}, quoteCharacter = '`')
  void muchHydrogenGivesTheOpenDewLineWithAWarning(String components, double cricondentherm) {
    JsonObject result = JsonParser
        .parseString(PhaseEnvelopeRunner.run("{'model':'SRK','components':" + components + "}")).getAsJsonObject();

    assertEquals("success", result.get("status").getAsString(), result::toString);
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").get(0).getAsString().contains("no critical point"));
    JsonObject data = result.getAsJsonObject("data");
    assertTrue(data.get("dewLineOpen").getAsBoolean());
    assertFalse(data.get("bubbleLineOpen").getAsBoolean());
    assertTrue(data.get("numberOfPoints").getAsInt() > 50);
    JsonObject points = result.getAsJsonObject("criticalPoints");
    assertEquals(cricondentherm, points.getAsJsonObject("cricondentherm").get("temperature_C").getAsDouble(), 0.1);
    assertFalse(points.has("cricondenbar"));
    assertFalse(points.has("criticalPoint"));
  }

  /** Hydrogen opens the bubble line: the points are returned with a warning. */
  @org.junit.jupiter.api.Test
  void hydrogenGivesPointsWithAWarning() {
    com.google.gson.JsonObject result = com.google.gson.JsonParser
        .parseString(PhaseEnvelopeRunner.run("{\"model\":\"SRK\",\"components\":{\"hydrogen\":0.001,"
            + "\"methane\":0.899,\"ethane\":0.06,\"propane\":0.03,\"n-butane\":0.01}}"))
        .getAsJsonObject();

    org.junit.jupiter.api.Assertions.assertEquals("success", result.get("status").getAsString());
    org.junit.jupiter.api.Assertions.assertEquals("warning",
        result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    org.junit.jupiter.api.Assertions
        .assertTrue(result.getAsJsonArray("warnings").get(0).getAsString().contains("does not close"));
    com.google.gson.JsonObject points = result.getAsJsonObject("criticalPoints");
    org.junit.jupiter.api.Assertions.assertEquals(248.5,
        points.getAsJsonObject("cricondentherm").get("temperature_K").getAsDouble(), 0.2);
    org.junit.jupiter.api.Assertions.assertEquals(77.1,
        points.getAsJsonObject("cricondenbar").get("pressure_bara").getAsDouble(), 0.3);
  }
}
