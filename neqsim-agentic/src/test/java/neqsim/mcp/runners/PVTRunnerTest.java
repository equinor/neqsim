package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.pvtsimulation.simulation.ConstantMassExpansion;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link PVTRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PVTRunnerTest {

  @Test
  void testCME() {
    String result = PVTRunner.run(ExampleCatalog.pvtCME());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "CME failed: " + result);
    assertTrue(obj.has("data"), "CME should return data");
    assertTrue(obj.has("apiVersion"));
    assertTrue(obj.has("tool"));
    assertTrue(obj.has("validation"));
    assertTrue(obj.has("qualityGate"));
    assertTrue(obj.has("warnings"));
    assertTrue(obj.getAsJsonObject("provenance").has("benchmarkTrustLevel"));
  }

  @Test
  void testSaturationPressure() {
    String result = PVTRunner.run(ExampleCatalog.pvtSaturationPressure());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Saturation pressure failed: " + result);
  }

  @Test
  void testMissingExperiment() {
    String json = "{\"components\": {\"methane\": 0.9, \"ethane\": 0.1}}";
    String result = PVTRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
    assertTrue(obj.has("apiVersion"));
    assertTrue(obj.has("validation"));
    assertTrue(obj.has("qualityGate"));
  }

  @Test
  void testUnknownExperiment() {
    String json = "{\"experiment\": \"UNKNOWN\", \"components\": {\"methane\": 0.9}}";
    String result = PVTRunner.run(json);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  @Test
  void testNullInput() {
    String result = PVTRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  /**
   * Execute a request and require a successful JSON response with no non-finite literals.
   *
   * @param request PVT input
   * @return experiment data
   */
  private static JsonObject data(JsonObject request) {
    String result = PVTRunner.run(request.toString());
    assertFalse(result.contains("NaN") || result.contains("Infinity"), result);
    JsonObject response = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), result);
    return response.getAsJsonObject("data");
  }

  /** A user-defined schedule must drive the solver and label every row in the same order. */
  @Test
  void customSchedule() {
    JsonObject request = JsonParser.parseString(ExampleCatalog.pvtCME()).getAsJsonObject();
    JsonArray pressures = JsonParser.parseString("[400,250,100,50]").getAsJsonArray();
    request.getAsJsonObject("experimentConfig").add("pressures_bara", pressures);
    request.addProperty("temperature_C", 90.0);
    request.addProperty("pressure_bara", 310.0);
    request.add("components", JsonParser.parseString("{methane:0.4,ethane:0.1,propane:0.1,'n-heptane':0.2,nC10:0.2}"));
    JsonObject result = data(request);
    assertEquals(363.15, result.get("initialTemperature_K").getAsDouble(), 1e-9);
    assertEquals(310.0, result.get("initialPressure_bara").getAsDouble());
    assertEquals(pressures, result.get("pressures_bara"));
    SystemInterface fluid = new SystemSrkEos(363.15, 310);
    fluid.addComponent("methane", 0.4);
    fluid.addComponent("ethane", 0.1);
    fluid.addComponent("propane", 0.1);
    fluid.addComponent("n-heptane", 0.2);
    fluid.addComponent("nC10", 0.2);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    ConstantMassExpansion cme = new ConstantMassExpansion(fluid);
    cme.setPressures(new double[] {400, 250, 100, 50});
    cme.runCalc();
    for (int i = 0; i < pressures.size(); i++) {
      assertEquals(cme.getRelativeVolume()[i], result.getAsJsonArray("relativeVolume").get(i).getAsDouble(), 1e-6);
    }
    assertTrue(result.getAsJsonArray("viscosity").get(3).isJsonNull());
    assertTrue(result.getAsJsonArray("isoThermalCompressibility").get(3).isJsonNull());
    request.addProperty("experiment", "viscosity");
    JsonObject visc = data(request);
    assertEquals(pressures, visc.get("pressures_bara"));
    assertEquals(1000 * cme.getOilViscosity()[3], visc.getAsJsonArray("oilViscosity_cP").get(3).getAsDouble(), 1e-6);
    assertTrue(visc.getAsJsonArray("aqueousViscosity_cP").get(3).isJsonNull());
    request.addProperty("experiment", "differentialLiberation");
    JsonObject dl = data(request);
    assertEquals(pressures, dl.get("pressures_bara"));
    assertEquals(4, dl.getAsJsonArray("Rs").size());
  }

  /** Reject missing stages, ambiguous temperatures and a reversed depletion sequence. */
  @Test
  void invalidSchedules() {
    JsonObject request = JsonParser.parseString(ExampleCatalog.getExample("pvt", "separator-test")).getAsJsonObject();
    request.remove("experimentConfig");
    assertTrue(PVTRunner.run(request.toString()).contains("requires experimentConfig.stages"));
    request.add("experimentConfig",
        JsonParser.parseString("{stages:[{pressure_bara:5,temperature_C:20,temperature_K:293}]}"));
    assertTrue(PVTRunner.run(request.toString()).contains("either temperature_C or temperature_K"));
    request.addProperty("experiment", "CVD");
    request.add("experimentConfig", JsonParser.parseString("{pressures_bara:[50,100]}"));
    assertTrue(PVTRunner.run(request.toString()).contains("strictly decreasing"));
  }

  /** Verify the example catalog and actual execution of stage, depletion and injection schedules. */
  @Test
  void publishedExamples() {
    for (String name : ExampleCatalog.getExampleNames("pvt")) {
      JsonObject request = JsonParser.parseString(ExampleCatalog.getExample("pvt", name)).getAsJsonObject();
      JsonObject result = data(request);
      if ("cvd".equals(name) || "cme-oil".equals(name)) {
        JsonArray grid = request.getAsJsonObject("experimentConfig").getAsJsonArray("pressures_bara");
        assertEquals(grid, result.get("pressures_bara"));
        assertEquals(grid.size(), result.getAsJsonArray("relativeVolume").size());
      } else if ("swelling".equals(name)) {
        assertFalse(result.get("multiPhaseCheck").getAsBoolean());
        JsonArray pressures = result.getAsJsonArray("saturationPressures_bara");
        assertEquals(3, pressures.size());
        assertTrue(pressures.get(2).getAsDouble() > pressures.get(0).getAsDouble());
      } else if ("separator-test".equals(name)) {
        assertEquals(JsonParser.parseString("[40,5]"), result.get("pressures_bara"));
        assertEquals(JsonParser.parseString("[318.15,300]"), result.get("temperatures_K"));
        assertEquals(2, result.getAsJsonArray("GOR").size());
        request.add("separatorConditions", request.remove("experimentConfig").getAsJsonObject().get("stages"));
        assertEquals(result, data(request));
      }
    }
  }

  /** No malformed or conflicting grid may silently select the default pressures. */
  @Test
  void gridAliasesAndErrors() {
    JsonObject request = JsonParser.parseString(ExampleCatalog.pvtCME()).getAsJsonObject();
    request.remove("experimentConfig");
    JsonArray defaults = data(request).getAsJsonArray("pressures_bara");
    for (int i = 1; i < defaults.size(); i++) {
      assertTrue(defaults.get(i).getAsDouble() < defaults.get(i - 1).getAsDouble());
    }
    JsonArray grid = JsonParser.parseString("[250,150,50]").getAsJsonArray();
    for (String key : new String[] {"pressures", "pressures_bara"}) {
      request.add(key, grid);
      assertEquals(grid, data(request).get("pressures_bara"));
      request.remove(key);
    }
    for (String key : new String[] {"pressures", "pressure_bara"}) {
      JsonObject config = new JsonObject();
      config.add(key, grid);
      request.add("experimentConfig", config);
      assertEquals(grid, data(request).get("pressures_bara"));
    }
    for (String config : new String[] {"{pressures_bara:[]}", "{pressures:[5,-1]}", "{pressure_bara:12}",
        "{pressures:[100],pressures_bara:[50]}", "{pressures_bara:[null]}", "{pressureGrid:[1]}"}) {
      request.add("experimentConfig", JsonParser.parseString(config));
      assertEquals("error",
          JsonParser.parseString(PVTRunner.run(request.toString())).getAsJsonObject().get("status").getAsString(),
          config);
    }
  }
}
