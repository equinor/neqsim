package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.thermo.system.SystemInterface;

/** Regressions for the dissolved-salt model selection in Colab #844. */
class SalineHydrateMapTest {
  /**
   * Make the reported methane/water feed with salt as actual species on a common mole basis.
   *
   * @param model requested EOS
   * @param saltWtPercent salt weight percent of water plus salt
   * @param ions true for dissociated NaCl, false for molecular NaCl
   * @return request
   */
  private static JsonObject input(String model, double saltWtPercent, boolean ions) {
    JsonObject request = JsonParser
        .parseString("{analysis:'hydrateRiskMap',pressure_bara:100,temperature_C:4,components:{methane:0.6,water:0.4}}")
        .getAsJsonObject();
    request.addProperty("model", model);
    if (saltWtPercent > 0.0) {
      double salt = saltWtPercent / (100.0 - saltWtPercent) / 58.443 * 18.015 * 0.4;
      JsonObject feed = request.getAsJsonObject("components");
      if (ions) {
        feed.addProperty("Na+", salt);
        feed.addProperty("Cl-", salt);
      } else {
        feed.addProperty("NaCl", salt);
      }
    }
    return request;
  }

  /**
   * Execute the map through the public runner.
   *
   * @param request flow assurance request
   * @return result envelope
   */
  private static JsonObject map(JsonObject request) {
    return JsonParser.parseString(FlowAssuranceRunner.run(request.toString())).getAsJsonObject();
  }

  /**
   * Execute hydrateTP for the same feed and operating station.
   *
   * @param mapRequest flow assurance request
   * @return flash result envelope
   */
  private static JsonObject flash(JsonObject mapRequest) {
    JsonObject request = new JsonObject();
    request.add("model", mapRequest.get("model"));
    request.addProperty("pressure", 100.0);
    request.addProperty("temperature", 277.15);
    request.addProperty("flashType", "hydrateTP");
    request.add("components", mapRequest.get("components"));
    return JsonParser.parseString(FlashRunner.run(request.toString())).getAsJsonObject();
  }

  /** ECPA map and flash use the same electrolyte kernel; the reported hydrate temperature decreases with salt. */
  @Test
  void electrolyteHydrateMapMatchesFlashAndInhibitionTrend() {
    double previous = Double.POSITIVE_INFINITY;
    for (double dose : new double[] {0, 5, 10, 15, 20, 25}) {
      JsonObject request = input("ECPA", dose, true);
      JsonObject result = map(request);
      assertEquals("success", result.get("status").getAsString(), result.toString());
      JsonObject data = result.getAsJsonObject("data");
      assertTrue(data.get("model").getAsString().contains("Electrolyte"));
      assertEquals(10, data.get("mixingRule").getAsInt());
      double temperature = data.getAsJsonArray("profile").get(0).getAsJsonObject().get("hydrateTemperature_C")
          .getAsDouble();
      assertTrue(temperature < previous, "Hydrate trend at salt wt% " + dose);
      previous = temperature;
      if (dose == 0 || dose == 10 || dose == 20) {
        JsonObject flash = flash(request);
        assertEquals("success", flash.get("status").getAsString(), flash.toString());
        assertEquals(
            flash.getAsJsonObject("fluid").getAsJsonObject("conditions").get("temperature_K").getAsDouble() - 273.15,
            temperature, 0.05, "API parity at salt wt% " + dose);
      }
    }
  }

  /** The reported multicomponent natural gas must follow the same API and salinity trend. */
  @Tag("slow")
  @Test
  void naturalGasSalinityTrendMatchesFlash() {
    double previous = Double.POSITIVE_INFINITY;
    for (double dose : new double[] {0, 5, 10, 15, 20, 25}) {
      JsonObject request = input("ECPA", dose, true);
      JsonObject feed = request.getAsJsonObject("components");
      feed.addProperty("methane", 0.6 * 0.87);
      feed.addProperty("ethane", 0.6 * 0.07);
      feed.addProperty("propane", 0.6 * 0.03);
      feed.addProperty("CO2", 0.6 * 0.02);
      feed.addProperty("nitrogen", 0.6 * 0.01);
      JsonObject result = map(request);
      assertEquals("success", result.get("status").getAsString(), result.toString());
      double temperature = result.getAsJsonObject("data").getAsJsonArray("profile").get(0).getAsJsonObject()
          .get("hydrateTemperature_C").getAsDouble();
      assertTrue(temperature < previous, "Natural gas hydrate trend at salt wt% " + dose);
      previous = temperature;
      if (dose == 0 || dose == 10 || dose == 20) {
        JsonObject flash = flash(request);
        assertEquals("success", flash.get("status").getAsString(), flash.toString());
        assertEquals(
            flash.getAsJsonObject("fluid").getAsJsonObject("conditions").get("temperature_K").getAsDouble() - 273.15,
            temperature, 0.05, "Natural gas API parity at salt wt% " + dose);
      }
    }
  }

  /** Molecular salt and ions in CPA must not give a passed applicability gate. */
  @Test
  void nonElectrolyteMapAndFlashWarnAboutSalt() {
    for (boolean ions : new boolean[] {true, false}) {
      JsonObject request = input("CPA", 10, ions);
      for (JsonObject result : new JsonObject[] {map(request), flash(request)}) {
        assertEquals("success", result.get("status").getAsString(), result.toString());
        assertTrue(result.has("qualityGate"), result.toString());
        assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString(), result.toString());
        String warnings = result.get("warnings").toString();
        assertTrue(warnings.contains("ECPA") && warnings.contains(ions ? "Na+" : "NaCl"), warnings);
        if (ions) {
          assertTrue(warnings.contains("Cl-"), warnings);
        }
      }
    }
    JsonObject result = map(input("CPA", 0, true));
    assertEquals("success", result.get("status").getAsString());
    assertFalse(result.toString().contains("Salt species"));
  }

  /** The common warning is independent of the individual analysis runner. */
  @Test
  void saltWarningsForCubicModels() {
    for (String model : new String[] {"SRK", "PR", "CPA"}) {
      SystemInterface fluid = FlashRunner.createFluid(model, 300, 100);
      fluid.addComponent("water", 1.0);
      fluid.addComponent("methane", 1.0);
      assertFalse(FlashRunner.modelWarnings(fluid).toString().contains("Salt species"));
      fluid.addComponent("Na+", 0.1);
      fluid.addComponent("Cl-", 0.1);
      List<String> warnings = FlashRunner.modelWarnings(fluid);
      assertTrue(warnings.toString().contains("Na+") && warnings.toString().contains("Cl-"), warnings.toString());
    }
  }

  /** Reuse the charge balance and mixing-rule checks; do not guess salt dissociation. */
  @Test
  void invalidElectrolyteMapAndFlashAreRejected() {
    JsonObject molecular = input("ECPA", 10, false);
    assertEquals("error", map(molecular).get("status").getAsString());
    assertEquals("error", flash(molecular).get("status").getAsString());
    JsonObject unbalanced = input("ECPA", 10, true);
    unbalanced.getAsJsonObject("components").remove("Cl-");
    assertEquals("error", map(unbalanced).get("status").getAsString());
    JsonObject wrongRule = input("ECPA", 10, true);
    wrongRule.addProperty("mixingRule", "classic");
    assertEquals("error", map(wrongRule).get("status").getAsString());
    JsonObject other = input("ECPA", 10, true);
    other.addProperty("analysis", "waxAppearance");
    assertEquals("error", map(other).get("status").getAsString());
    assertTrue(SchemaCatalog.flowAssuranceInputSchema().contains("\"ECPA\""));
  }
}
