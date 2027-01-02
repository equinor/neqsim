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

  /**
   * Replays the characterized overall feed from Colab #942 through the PVT tool.
   *
   * @throws Exception if the characterization fails
   */
  @Test
  void characterizedOilDeckReplaysBubblePressure() throws Exception {
    JsonObject characterization = JsonParser.parseString(FluidCharacterizationRunner.run("""
        {
          "componentsMolPct":{"nitrogen":0.45,"CO2":1.20,"methane":52.10,"ethane":8.40,
              "propane":5.60,"i-butane":1.10,"n-butane":2.40,"i-pentane":0.95,"n-pentane":1.25},
          "tbp":[{"name":"C6","molPct":1.70,"gMol":84.0,"densityGcm3":0.685},
                 {"name":"C7","molPct":2.60,"gMol":96.0,"densityGcm3":0.722},
                 {"name":"C8","molPct":2.45,"gMol":107.0,"densityGcm3":0.745},
                 {"name":"C9","molPct":1.80,"gMol":121.0,"densityGcm3":0.764}],
          "plus":{"name":"C10+","molPct":18.00,"gMol":255.0,"densityGcm3":0.862},
          "temperatureC":95.0,"eos":"PR","groups":12
        }
        """)).getAsJsonObject();
    assertEquals("success", characterization.get("status").getAsString(), characterization::toString);
    double reference = characterization.getAsJsonObject("after").get("pbBara").getAsDouble();
    assertEquals(269.97, reference, 0.1);
    JsonObject request = JsonParser.parseString("""
        {"experiment":"saturationPressure","temperature_C":95.0,"pressure_bara":300.0}
        """).getAsJsonObject();
    request.add("e300", characterization.get("e300"));
    JsonObject reply = JsonParser.parseString(PVTRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("BUBBLE_POINT", reply.getAsJsonObject("data").get("saturationPointType").getAsString());
    assertEquals(reference, reply.getAsJsonObject("data").get("saturationPressure_bara").getAsDouble(), 0.1);
    request.addProperty("experiment", "CME");
    request.add("experimentConfig", JsonParser.parseString("{\"pressures_bara\":[300.0,250.0]}"));
    JsonObject cme = JsonParser.parseString(PVTRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", cme.get("status").getAsString(), cme::toString);
    JsonArray densities = cme.getAsJsonObject("data").getAsJsonArray("density");
    assertEquals(2, densities.size());
    for (com.google.gson.JsonElement density : densities) {
      assertTrue(density.getAsDouble() > 0.0 && Double.isFinite(density.getAsDouble()));
    }
  }

  /** Rejects conflicting or malformed E300 requests and gives cut-specific remediation. */
  @Test
  void validatesPvtFluidSource() {
    for (String fields : new String[] {"\"e300\":null", "\"e300\":42", "\"e300\":\"   \"", "\"e300\":\"bad deck\"",
        "\"e300\":\"bad deck\",\"components\":{\"methane\":1}", "\"e300\":\"bad deck\",\"model\":\"PR\"",
        "\"e300\":\"bad deck\",\"mixingRule\":\"classic\""}) {
      JsonObject reply = JsonParser.parseString(PVTRunner.run("{\"experiment\":\"saturationPressure\"," + fields + "}"))
          .getAsJsonObject();
      assertEquals("error", reply.get("status").getAsString(), reply::toString);
      assertTrue(reply.toString().contains("E300"), reply::toString);
    }
    String cut = PVTRunner.run("""
        {"experiment":"saturationPressure","components":{"methane":0.8,"C10-11_PC":0.2}}
        """);
    assertEquals("error", JsonParser.parseString(cut).getAsJsonObject().get("status").getAsString());
    assertTrue(cut.contains("characterizeFluid") && cut.contains("e300"), cut);
  }

  /** Keeps the database-component control from Colab #942 at its original bubble pressure. */
  @Test
  void databaseComponentOilRetainsBubblePressure() {
    JsonObject reply = JsonParser.parseString(PVTRunner.run("""
        {"experiment":"saturationPressure","temperature_C":95.0,"pressure_bara":300.0,"model":"PR",
         "components":{"methane":0.521,"ethane":0.084,"propane":0.056,"n-butane":0.024,
           "n-pentane":0.0125,"n-hexane":0.017,"n-heptane":0.026,"n-octane":0.0245,
           "n-nonane":0.018,"nC10":0.18,"nitrogen":0.0045,"CO2":0.012}}
        """)).getAsJsonObject();
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals(207.30389, reply.getAsJsonObject("data").get("saturationPressure_bara").getAsDouble(), 0.002);
  }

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

  /** The GOR experiment counts the gas dissolved in the oil, so it is constant above the bubble point. */
  @Test
  void gorIsDissolvedGasAndRefusesFluidWithoutOil() {
    JsonObject request = JsonParser.parseString(ExampleCatalog.pvtCME()).getAsJsonObject();
    request.addProperty("experiment", "GOR");
    request.add("experimentConfig",
        JsonParser.parseString("{\"stages\":[{\"pressure_bara\":600,\"temperature_C\":100},"
            + "{\"pressure_bara\":500,\"temperature_C\":100},{\"pressure_bara\":50,\"temperature_C\":100},"
            + "{\"pressure_bara\":10,\"temperature_C\":100}]}"));
    JsonObject result = data(request);
    JsonArray gor = result.getAsJsonArray("GOR");
    JsonArray bo = result.getAsJsonArray("Bo");
    assertEquals(gor.get(0).getAsDouble(), gor.get(1).getAsDouble(), 1e-3 * gor.get(0).getAsDouble());
    assertTrue(gor.get(1).getAsDouble() > gor.get(2).getAsDouble());
    assertTrue(gor.get(2).getAsDouble() > gor.get(3).getAsDouble());
    assertTrue(gor.get(3).getAsDouble() > 0.0);
    assertTrue(bo.get(0).getAsDouble() > 1.0);

    request.add("components", JsonParser.parseString("{\"methane\":1.0}"));
    JsonObject refused = JsonParser.parseString(PVTRunner.run(request.toString())).getAsJsonObject();
    assertEquals("error", refused.get("status").getAsString());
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

  private static final String OIL = "{nitrogen:0.002,CO2:0.008,methane:0.35,ethane:0.06,propane:0.05,'n-butane':0.04,"
      + "'n-pentane':0.03,'n-hexane':0.04,'n-heptane':0.08,'n-octane':0.09,'n-nonane':0.10,nC10:0.15}";
  private static final String LOW_GAS_OIL = "{methane:0.01,propane:0.04,'n-butane':0.05,'n-pentane':0.10,"
      + "'n-heptane':0.30,nC10:0.50}";
  private static final String DRY_GAS = "{methane:0.95,ethane:0.05}";
  private static final String LEAN_GAS = "{methane:0.93,ethane:0.04,propane:0.02,'n-pentane':0.007,'n-heptane':0.003}";
  private static final String CONDENSATE = "{nitrogen:0.004,CO2:0.02,methane:0.75,ethane:0.08,propane:0.045,"
      + "'n-butane':0.025,'n-pentane':0.016,'n-heptane':0.03,nC10:0.03}";

  /**
   * Runs one experiment on an invented fluid with Peng-Robinson.
   *
   * @param experiment experiment name
   * @param components composition as relaxed JSON
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @param config experiment settings as relaxed JSON
   * @return complete response
   */
  private static JsonObject response(String experiment, String components, double temperatureC, double pressureBara,
      String config) {
    JsonObject request = new JsonObject();
    request.addProperty("model", "PR");
    request.addProperty("experiment", experiment);
    request.addProperty("temperature_C", temperatureC);
    request.addProperty("pressure_bara", pressureBara);
    request.add("components", JsonParser.parseString(components));
    request.add("experimentConfig", JsonParser.parseString(config));
    String result = PVTRunner.run(request.toString());
    assertFalse(result.contains("NaN"), result);
    return JsonParser.parseString(result).getAsJsonObject();
  }

  /**
   * Checks the status and the quality gate together.
   *
   * @param response complete response
   * @param status expected status
   * @param verdict expected quality gate
   */
  private static void assertOutcome(JsonObject response, String status, String verdict) {
    assertEquals(status, response.get("status").getAsString(), response.toString());
    assertEquals(verdict, response.getAsJsonObject("qualityGate").get("verdict").getAsString(), response.toString());
  }

  /** The saturation temperature was read from an input field and was always NaN. */
  @Test
  void saturationTemperature() {
    JsonObject lean = response("saturationTemperature", LEAN_GAS, 50.0, 40.0, "{}");
    assertOutcome(lean, "success", "passed");
    assertEquals(23.3, lean.getAsJsonObject("data").get("saturationTemperature_C").getAsDouble(), 0.05);
    assertEquals("DEW_POINT", lean.getAsJsonObject("data").get("saturationPointType").getAsString());
    JsonObject oil = response("saturationTemperature", OIL, 50.0, 100.0, "{}");
    assertEquals(248.1, oil.getAsJsonObject("data").get("saturationTemperature_C").getAsDouble(), 0.05);
    assertOutcome(response("saturationTemperature", DRY_GAS, 50.0, 900.0, "{}"), "error", "failed");
  }

  /** The end of the search range is never an answer. */
  @Test
  void missingSaturationPointIsVisible() {
    JsonObject none = response("saturationPressure", DRY_GAS, 90.0, 100.0, "{}");
    assertOutcome(none, "error", "failed");
    assertTrue(none.toString().contains("NO_SATURATION_POINT"));
    for (String experiment : new String[] {"CME", "CVD"}) {
      JsonObject expansion = response(experiment, DRY_GAS, 90.0, 100.0, "{pressures_bara:[300,100]}");
      assertOutcome(expansion, "success", "warning");
      assertEquals(1, expansion.getAsJsonArray("warnings").size());
      JsonObject convergence = expansion.getAsJsonObject("provenance").getAsJsonObject("convergence");
      assertFalse(convergence.get("converged").getAsBoolean());
      JsonObject data = expansion.getAsJsonObject("data");
      assertFalse(data.has("saturationPressure_bara"));
      assertEquals("NOT_FOUND", data.get("saturationPointType").getAsString());
      assertTrue(data.getAsJsonArray("relativeVolume").get(0).isJsonNull());
      assertTrue(data.getAsJsonArray("CME".equals(experiment) ? "Zgas" : "Zmix").get(1).getAsDouble() > 0.8);
    }
  }

  /** All experiments give the same low bubble point. */
  @Test
  void lowBubblePoint() {
    String grid = "{pressures_bara:[50,20,3,1.01325]}";
    double expected = response("saturationPressure", LOW_GAS_OIL, 60.0, 100.0, "{}").getAsJsonObject("data")
        .get("saturationPressure_bara").getAsDouble();
    assertEquals(3.54, expected, 0.01);
    for (String experiment : new String[] {"CME", "CVD", "differentialLiberation"}) {
      JsonObject response = response(experiment, LOW_GAS_OIL, 60.0, 100.0, grid);
      assertOutcome(response, "success", "passed");
      assertEquals(expected, response.getAsJsonObject("data").get("saturationPressure_bara").getAsDouble(), 1e-4);
    }
  }

  /** Liberation is an oil experiment, and an unknown model must not become SRK. */
  @Test
  void unsuitableRequestsAreRefused() {
    JsonObject gas = response("differentialLiberation", CONDENSATE, 110.0, 400.0, "{pressures_bara:[400,200,100]}");
    assertOutcome(gas, "error", "failed");
    assertTrue(gas.toString().contains("constant volume depletion"));
    JsonObject request = JsonParser.parseString(ExampleCatalog.pvtCME()).getAsJsonObject();
    request.addProperty("model", "PENGROB");
    JsonObject unknown = JsonParser.parseString(PVTRunner.run(request.toString())).getAsJsonObject();
    assertOutcome(unknown, "error", "failed");
    assertTrue(unknown.toString().contains("UNKNOWN_MODEL") && unknown.toString().contains("GERG2008"));
  }

  /** One state in several units. An unknown unit was read as kelvin or bara, and psia as bara. */
  @Test
  void conditionsWithAUnitAreConvertedOrRefused() {
    String request = "{'experiment':'viscosity','components':{'n-heptane':1.0},'temperature':%s,'pressure':%s}"
        .replace('\'', '"');
    String celsius = "{\"value\":60,\"unit\":\"C\"}";
    String bara = "{\"value\":100,\"unit\":\"bara\"}";
    for (String temperature : new String[] {celsius, "333.15", "{\"value\":140,\"unit\":\"F\"}",
        "{\"value\":599.67,\"unit\":\"R\"}"}) {
      JsonObject state = data(JsonParser.parseString(String.format(request, temperature, bara)).getAsJsonObject());
      assertEquals(333.15, state.get("initialTemperature_K").getAsDouble(), 1e-6, temperature);
    }
    for (String pressure : new String[] {"100", "{\"value\":1450.3774,\"unit\":\"psi\"}",
        "{\"value\":1450.3774,\"unit\":\"psia\"}", "{\"value\":98.98675,\"unit\":\"barg\"}",
        "{\"value\":10,\"unit\":\"MPa\"}"}) {
      JsonObject state = data(JsonParser.parseString(String.format(request, celsius, pressure)).getAsJsonObject());
      assertEquals(100.0, state.get("initialPressure_bara").getAsDouble(), 1e-3, pressure);
    }
    String unknownTemperature = PVTRunner.run(String.format(request, "{\"value\":60,\"unit\":\"degC\"}", bara));
    String unknownPressure = PVTRunner.run(String.format(request, celsius, "{\"value\":1450,\"unit\":\"psig\"}"));
    assertTrue(unknownTemperature.contains("Use a finite value in K, C, F or R"), unknownTemperature);
    assertTrue(unknownPressure.contains("Use a finite value in bara, barg"), unknownPressure);
    String misspelledUnit = PVTRunner.run(String.format(request, "{\"value\":60,\"unitt\":\"C\"}", bara));
    assertTrue(misspelledUnit.contains("Invalid temperature value or unit"), misspelledUnit);
  }

  /** The stages alone are not the total GOR. */
  @Test
  void separatorTestTotals() {
    JsonObject data = response("separatorTest", OIL, 90.0, 300.0,
        "{stages:[{pressure_bara:40,temperature_C:60},{pressure_bara:8,temperature_C:40}]}").getAsJsonObject("data");
    assertEquals(11.8, data.get("stockTankGOR").getAsDouble(), 0.05);
    assertEquals(126.1, data.get("totalGOR").getAsDouble(), 0.05);
    assertEquals(695.6, data.get("stockTankOilDensity").getAsDouble(), 0.1);
    assertEquals(119.05, data.get("saturationPressure_bara").getAsDouble(), 0.01);
    assertTrue(data.get("BoAtBubblePoint").getAsDouble() > data.getAsJsonArray("Bo").get(0).getAsDouble());
  }

  /** Every numeric array in every experiment has a unit. */
  @Test
  void unitsAreStated() {
    for (String name : ExampleCatalog.getExampleNames("pvt")) {
      JsonObject result = data(JsonParser.parseString(ExampleCatalog.getExample("pvt", name)).getAsJsonObject());
      JsonObject units = result.getAsJsonObject("units");
      for (String key : result.keySet()) {
        if (result.get(key).isJsonArray() && !"Yf actor".equals(key) && !"pressures_bara".equals(key)) {
          assertTrue(units.has(key), name + ": " + key);
        }
      }
    }
  }
}
