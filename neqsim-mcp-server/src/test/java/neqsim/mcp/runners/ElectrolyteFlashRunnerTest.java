package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.FlashRequest;
import neqsim.mcp.model.FlashResult;

/**
 * Regression against the nonreactive SystemElectrolyteCPAstatoil replay in EvenSol/NeqSim-Colab #308. The rounded
 * values check API parity, not agreement with experimental data.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ElectrolyteFlashRunnerTest {
  /**
   * Use 0.1 mol of water and 0.9 mol methane before adding dissociated NaCl.
   *
   * @param salt feed molality in mol per kilogram of water
   * @param type TP or hydrateTP
   * @return input in relative moles at 20 C and 100 bara
   */
  private JsonObject input(double salt, String type) {
    JsonObject request = JsonParser.parseString("{\"model\":\"ECPA\",\"temperature\":293.15,\"pressure\":100,"
        + "\"components\":{\"methane\":0.9,\"water\":0.1}}").getAsJsonObject();
    request.addProperty("flashType", type);
    if (salt > 0) {
      request.getAsJsonObject("components").addProperty("Na+", 0.0018015 * salt);
      request.getAsJsonObject("components").addProperty("Cl-", 0.0018015 * salt);
    }
    return request;
  }

  /**
   * Parse a successful flash and check that both envelope views agree.
   *
   * @param request flash input
   * @return fluid result
   */
  private JsonObject run(JsonObject request) {
    JsonObject root = JsonParser.parseString(FlashRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), () -> root.toString());
    assertEquals(root.get("fluid"), root.getAsJsonObject("data").get("fluid"));
    return root.getAsJsonObject("fluid");
  }

  /** The water denominator excludes methane and salt even when the feed is rescaled. */
  @Test
  void aqueousActivityAndWaterBasis() {
    JsonObject request = input(1, "TP");
    for (double scale : new double[] {1.0, 100.0}) {
      JsonObject feed = request.getAsJsonObject("components");
      feed.entrySet().forEach(e -> e.setValue(new com.google.gson.JsonPrimitive(scale * e.getValue().getAsDouble())));
      JsonObject fluid = run(request);
      JsonObject properties = fluid.getAsJsonObject("properties");
      JsonObject water = properties.getAsJsonObject("aqueous");
      assertFalse(properties.getAsJsonObject("gas").has("waterActivity"));
      assertEquals(0.96329, fluid.getAsJsonObject("composition").getAsJsonObject("aqueous").getAsJsonObject("water")
          .get("value").getAsDouble(), 0.0001);
      assertEquals(0.96562, water.getAsJsonObject("waterActivity").get("value").getAsDouble(), 0.0001);
      assertEquals(1.00242, water.getAsJsonObject("activityCoefficient.water").get("value").getAsDouble(), 0.0001);
      assertEquals(0.48833, water.getAsJsonObject("activityCoefficient.Na+").get("value").getAsDouble(), 0.0001);
      assertEquals(0.85028, water.getAsJsonObject("activityCoefficient.Cl-").get("value").getAsDouble(), 0.0001);
      assertEquals(0.62072, water.getAsJsonObject("meanMolalActivityCoefficient.Na+.Cl-").get("value").getAsDouble(),
          0.0001);
      for (String ion : new String[] {"Na+", "Cl-"}) {
        JsonObject m = water.getAsJsonObject("molality." + ion);
        assertEquals("mol/kg water", m.get("unit").getAsString());
        assertEquals(1.00304, m.get("value").getAsDouble(), 0.0001);
      }
    }
  }

  /** Check the three independent methane hydrate temperatures quoted in #308. */
  @Test
  void hydrateTemperatureTracksSaltDose() {
    double[] dose = {0, 1, 3};
    double[] celsius = {12.76, 10.30, 4.46};
    for (int i = 0; i < dose.length; i++) {
      JsonObject fluid = run(input(dose[i], "hydrateTP"));
      assertEquals(celsius[i] + 273.15, fluid.getAsJsonObject("conditions").get("temperature_K").getAsDouble(), 0.03);
      assertEquals(i > 0, fluid.getAsJsonObject("properties").getAsJsonObject("aqueous").has("molality.Na+"));
    }
  }

  /** The typed path must also select rule 10 and retain the same aqueous values. */
  @Test
  void typedAndCatalogAgree() {
    FlashRequest request = FlashRequest.fromJson(input(1, "TP"));
    ApiEnvelope<FlashResult> result = FlashRunner.runTyped(request);
    assertTrue(result.isSuccess());
    assertEquals(0.96562,
        Double.parseDouble(result.getData().getFluidResponse().properties.get("aqueous").get("waterActivity").value),
        0.0001);
    assertFalse(FlashRunner.runTyped(request.setMixingRule("classic")).isSuccess());
    assertTrue(JsonParser.parseString(Validator.validate(input(1, "TP").toString())).getAsJsonObject().get("valid")
        .getAsBoolean());
    assertFalse(JsonParser.parseString(Validator.validate(input(1, "PS").toString())).getAsJsonObject().get("valid")
        .getAsBoolean());
    assertTrue(SchemaCatalog.flashInputSchema().contains("\"ECPA\""));
    assertTrue(SchemaCatalog.flashOutputSchema().contains("waterActivity"));
  }

  /** Selecting ECPA changes only implicit defaults, regardless of builder call order. */
  @Test
  void explicitMixingRuleIsPreserved() {
    FlashRequest request = new FlashRequest().setModel("ECPA");
    assertEquals("CLASSIC_TX_CPA", request.getMixingRule());
    assertEquals("classic", request.setModel("SRK").getMixingRule());
    assertEquals("classic", request.setMixingRule("classic").setModel("ECPA").getMixingRule());
    org.junit.jupiter.api.Assertions.assertNull(request.setMixingRule(null).setModel("CPA").getMixingRule());
  }

  /** Check ionic equivalents, independent of species order, for a divalent cation. */
  @Test
  void divalentChloride() {
    JsonObject request = input(0, "TP");
    request.addProperty("mixingRule", "10");
    JsonObject feed = request.getAsJsonObject("components");
    feed.addProperty("Cl-", 0.002);
    feed.addProperty("Ca++", 0.001);
    feed.addProperty("Na+", 0);
    JsonObject water = run(request).getAsJsonObject("properties").getAsJsonObject("aqueous");
    assertFalse(water.has("molality.Na+"));
    assertTrue(water.getAsJsonObject("meanMolalActivityCoefficient.Ca++.Cl-").get("value").getAsDouble() > 0);
    assertEquals(2 * water.getAsJsonObject("molality.Ca++").get("value").getAsDouble(),
        water.getAsJsonObject("molality.Cl-").get("value").getAsDouble(), 1e-7);
  }

  /** A gas-only solution cannot establish aqueous ion activity, even for a balanced trace feed. */
  @Test
  void missingWaterPhaseIsAFlashFailure() {
    JsonObject request = input(0, "TP");
    JsonObject feed = request.getAsJsonObject("components");
    feed.addProperty("methane", 1.0);
    feed.addProperty("water", 1e-6);
    feed.addProperty("Na+", 1e-8);
    feed.addProperty("Cl-", 1e-8);
    JsonObject result = JsonParser.parseString(FlashRunner.run(request.toString())).getAsJsonObject();
    JsonObject error = result.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("FLASH_ERROR", error.get("code").getAsString());
    assertTrue(error.get("message").getAsString().contains("aqueous"));
    assertFalse(result.has("fluid"));
  }

  /** Reject ambiguous or physically invalid inputs before attempting a calculation. */
  @Test
  void rejectsInvalidBrines() {
    JsonObject unbalanced = input(1, "TP");
    unbalanced.getAsJsonObject("components").remove("Cl-");
    JsonObject dry = input(1, "TP");
    dry.getAsJsonObject("components").remove("water");
    JsonObject negative = input(1, "TP");
    negative.getAsJsonObject("components").addProperty("methane", -0.1);
    JsonObject rule = input(1, "TP");
    rule.addProperty("mixingRule", "classic");
    JsonObject noGuest = input(1, "hydrateTP");
    noGuest.getAsJsonObject("components").remove("methane");
    for (JsonObject bad : new JsonObject[] {unbalanced, dry, negative, rule, noGuest, input(1, "PH")}) {
      JsonObject result = JsonParser.parseString(FlashRunner.run(bad.toString())).getAsJsonObject();
      assertEquals("error", result.get("status").getAsString());
      assertEquals("FLUID_ERROR", result.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
    }
  }
}
