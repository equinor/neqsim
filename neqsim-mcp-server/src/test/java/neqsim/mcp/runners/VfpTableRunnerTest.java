package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.pipeline.VfpDeckReader;

/**
 * Tests of {@link VfpTableRunner} on a synthetic gas well.
 *
 * @author ESOL
 * @version 1.0
 */
class VfpTableRunnerTest {
  private static String request() {
    return "{\"wellType\":\"gas\",\"tableNumber\":4,\"datumDepth_m\":2500,\"unitSystem\":\"METRIC\","
        + "\"model\":\"SRK\",\"gasComposition\":{\"methane\":0.90,\"ethane\":0.06,\"propane\":0.03,"
        + "\"n-butane\":0.01},\"liquidComposition\":{\"n-hexane\":0.6,\"n-octane\":0.4},\"includeWater\":true,"
        + "\"survey\":{\"md_m\":[0,1500,3200],\"tvd_m\":[0,1450,2500],\"innerDiameter_m\":[0.15,0.15]},"
        + "\"correlation\":\"GRAY\",\"numberOfSegments\":4,\"bottomholeTemperature_C\":95,"
        + "\"wellheadTemperature_C\":40,\"axes\":{\"rates_Sm3d\":[300000,600000,900000],"
        + "\"outletPressures_bara\":[40,60,80],\"waterRatios\":[1e-6,1e-4],\"gasRatios\":[1e-5,1e-4]},"
        + "\"provenance\":[\"synthetic test well\"]}";
  }

  @Test
  void gasWellRequestReturnsDeckAndTable() {
    JsonObject input = JsonParser.parseString(request()).getAsJsonObject();
    input.addProperty("action", "vfp");
    String response = ReservoirRunner.run(input.toString());
    JsonObject out = JsonParser.parseString(response).getAsJsonObject();
    assertEquals("success", out.get("status").getAsString(), response);
    JsonObject data = out.getAsJsonObject("data");
    String deck = data.get("deck").getAsString();
    assertTrue(deck.contains("VFPPROD"));
    assertTrue(deck.contains("synthetic test well"));
    VfpDeckReader.ParsedTable parsed = VfpDeckReader.parse(deck);
    assertEquals(4, parsed.getTableNumber());
    assertEquals(3, parsed.getAxes()[0].length);
    JsonArray bhp = data.getAsJsonArray("bhp_bara");
    assertEquals(3, bhp.size());
    double first = bhp.get(0).getAsJsonArray().get(0).getAsJsonArray().get(0).getAsJsonArray().get(0).getAsJsonArray()
        .get(0).getAsDouble();
    assertTrue(first > 40.0 && first < 200.0, "BHP " + first);
    JsonObject validation = data.getAsJsonObject("validation");
    assertEquals(0, validation.get("providerFailures").getAsInt());
    assertEquals(0.0, validation.get("deckRoundTripMaxAbsError_bara").getAsDouble(), 1e-9);
  }

  @Test
  void missingAxesGivesStructuredError() {
    JsonObject out = JsonParser.parseString(VfpTableRunner.run("{\"gasComposition\":{\"methane\":1.0}}"))
        .getAsJsonObject();
    assertEquals("error", out.get("status").getAsString());
    assertNotNull(out.getAsJsonArray("errors"));
    assertEquals("MISSING_AXES", out.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  /** Another word than gas or oil gave a gas well, and another model than PR gave SRK. */
  @Test
  void unknownWellTypeAndModelAreErrors() {
    String wellType = VfpTableRunner.run(request().replace("\"wellType\":\"gas\"", "\"wellType\":\"producer\""));
    assertTrue(wellType.contains("Use gas, oil or waterInjector for wellType, not producer"), wellType);
    String model = VfpTableRunner.run(request().replace("\"SRK\"", "\"CPA\""));
    assertTrue(model.contains("Use SRK or PR for model, not CPA"), model);
  }

  /** A forecast always calculates oil wells, so it must not accept a gas well. */
  @Test
  void forecastRefusesAGasWell() {
    String reply = ReservoirRunner.run("{\"action\":\"productionForecast\",\"wellType\":\"gas\",\"wellCount\":1,"
        + "\"oilPI_Sm3d_bar\":60,\"host_bara\":60,\"years\":[{\"year\":2027}]}");
    assertTrue(reply.contains("productionForecast is only for oil wells"), reply);
  }

  /**
   * Build the water injector case from Colab #1163, with the legacy roughness omitted.
   *
   * @return request for the public reservoir VFP action
   */
  private static JsonObject injectorRequest() {
    return JsonParser.parseString("""
        {"action":"vfp","wellType":"waterInjector","unitSystem":"METRIC","tableNumber":1,
         "tvd_m":2500,"innerDiameter_m":0.1,"wellheadTemperature_C":30,"bottomholeTemperature_C":85,
         "axes":{"rates_Sm3d":[1000,3000,6000],"outletPressures_bara":[150,250]}}
        """).getAsJsonObject();
  }

  /**
   * Run the reservoir entry point and read the generated VFPINJ deck.
   *
   * @param input injector request
   * @return parsed table
   */
  private static VfpDeckReader.ParsedTable injectorDeck(JsonObject input) {
    String response = ReservoirRunner.run(input.toString());
    JsonObject output = JsonParser.parseString(response).getAsJsonObject();
    assertEquals("success", output.get("status").getAsString(), response);
    String deck = output.getAsJsonObject("data").get("deck").getAsString();
    assertTrue(deck.contains("VFPINJ"), deck);
    return VfpDeckReader.parse(deck);
  }

  /** Friction must follow the requested roughness at 6,000 Sm3/day and 150 bara THP. */
  @Test
  void waterInjectorDeckUsesRequestedRoughness() {
    JsonObject input = injectorRequest();
    double fallback = injectorDeck(input).getBhp()[2][0][0][0][0];
    input.addProperty("roughness_m", 4.5e-5);
    assertEquals(fallback, injectorDeck(input).getBhp()[2][0][0][0][0], 1e-9);
    assertEquals(218.534135, fallback, 1e-5);

    input.addProperty("roughness_m", 1e-6);
    assertEquals(278.366364, injectorDeck(input).getBhp()[2][0][0][0][0], 1e-5);

    input.addProperty("roughness_m", 5e-4);
    assertEquals(75.401411, injectorDeck(input).getBhp()[2][0][0][0][0], 1e-5);
  }

  /** Invalid roughness must be rejected, and an infeasible grid must not yield a deck. */
  @Test
  void waterInjectorRejectsInvalidRoughnessAndInfeasibleGrid() {
    JsonObject input = injectorRequest();
    input.addProperty("roughness_m", -1e-6);
    String response = ReservoirRunner.run(input.toString());
    JsonObject output = JsonParser.parseString(response).getAsJsonObject();
    assertEquals("error", output.get("status").getAsString(), response);
    assertTrue(response.contains("roughness_m must be finite and nonnegative"), response);

    input.addProperty("roughness_m", "NaN");
    response = ReservoirRunner.run(input.toString());
    output = JsonParser.parseString(response).getAsJsonObject();
    assertEquals("error", output.get("status").getAsString(), response);
    assertTrue(response.contains("roughness_m must be finite and nonnegative"), response);

    input.addProperty("roughness_m", 0.005);
    response = ReservoirRunner.run(input.toString());
    output = JsonParser.parseString(response).getAsJsonObject();
    assertEquals("error", output.get("status").getAsString(), response);
    assertTrue(response.contains("Infeasible VFP coordinate"), response);
  }
}
