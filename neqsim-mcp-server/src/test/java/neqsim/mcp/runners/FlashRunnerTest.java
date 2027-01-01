package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.mcp.server.NeqSimTools;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.FlashRequest;
import neqsim.mcp.model.FlashResult;
import neqsim.mcp.model.ValueWithUnit;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.Units;

/**
 * Tests for {@link FlashRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class FlashRunnerTest {

  // --- TP flash tests ---

  @Test
  void testTPFlash_simpleGas() {
    String json = "{" + "\"model\": \"SRK\"," + "\"temperature\": {\"value\": 25.0, \"unit\": \"C\"},"
        + "\"pressure\": {\"value\": 50.0, \"unit\": \"bara\"}," + "\"flashType\": \"TP\","
        + "\"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}," + "\"mixingRule\": \"classic\""
        + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertEquals("1.0", root.get("apiVersion").getAsString());
    assertTrue(root.has("flash"));
    assertTrue(root.has("fluid"));
    assertTrue(root.has("data"));
    JsonObject data = root.getAsJsonObject("data");
    assertTrue(data.getAsJsonObject("flash").get("numberOfPhases").getAsInt() >= 1);
    assertTrue(root.has("provenance"));
    assertTrue(root.has("validation"));
    assertTrue(root.has("qualityGate"));
    assertTrue(root.has("warnings"));
    assertTrue(root.getAsJsonObject("validation").get("valid").getAsBoolean());
    assertEquals("VALIDATED", root.getAsJsonObject("provenance").get("benchmarkTrustLevel").getAsString());

    // Check flash metadata
    JsonObject flash = root.getAsJsonObject("flash");
    assertEquals("SRK", flash.get("model").getAsString());
    assertEquals("TP", flash.get("flashType").getAsString());
    assertTrue(flash.get("numberOfPhases").getAsInt() >= 1);

    // Check fluid has properties
    JsonObject fluid = root.getAsJsonObject("fluid");
    assertTrue(fluid.has("properties"));
    assertTrue(fluid.has("conditions"));
    assertTrue(fluid.has("composition"));
  }

  @Test
  void testTPFlash_defaultValues() {
    // Minimal input — only components
    String json = "{\"components\": {\"methane\": 0.9, \"ethane\": 0.1}}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    // Should use defaults: SRK, TP flash, 15C, 1 atm, classic mixing rule
  }

  @Test
  void testTPFlash_prModel() {
    String json = "{" + "\"model\": \"PR\"," + "\"temperature\": 300.0," + "\"pressure\": 10.0,"
        + "\"components\": {\"methane\": 0.7, \"propane\": 0.3}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    JsonObject flash = root.getAsJsonObject("flash");
    assertEquals("PR", flash.get("model").getAsString());
  }

  @Test
  void testTPFlash_twoPhase() {
    // Low pressure, near bubble - CH4/C3 should split into two phases at 10 bara, -20C
    String json = "{" + "\"model\": \"SRK\"," + "\"temperature\": {\"value\": -20.0, \"unit\": \"C\"},"
        + "\"pressure\": {\"value\": 10.0, \"unit\": \"bara\"},"
        + "\"components\": {\"methane\": 0.5, \"propane\": 0.5}," + "\"mixingRule\": \"classic\"" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    JsonObject flash = root.getAsJsonObject("flash");
    assertTrue(flash.get("numberOfPhases").getAsInt() >= 2, "Expected two-phase result");
  }

  @Test
  void testTPFlash_hasTransportProperties() {
    String json = "{" + "\"model\": \"SRK\"," + "\"temperature\": {\"value\": 25.0, \"unit\": \"C\"},"
        + "\"pressure\": {\"value\": 50.0, \"unit\": \"bara\"}," + "\"components\": {\"methane\": 0.9, \"ethane\": 0.1}"
        + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    JsonObject fluid = root.getAsJsonObject("fluid");
    JsonObject properties = fluid.getAsJsonObject("properties");

    // Should have phase-level properties with transport properties
    assertTrue(properties.size() >= 2, "Expected overall + at least one phase");
    // Check that at least one phase has viscosity
    boolean hasViscosity = false;
    for (String key : properties.keySet()) {
      if (!"overall".equals(key)) {
        JsonObject phaseProps = properties.getAsJsonObject(key);
        if (phaseProps.has("viscosity")) {
          hasViscosity = true;
          break;
        }
      }
    }
    assertTrue(hasViscosity, "Expected transport properties in phase data");
  }

  @Test
  void testTPFlash_compatibilityDensityUsesKgPerCubicMeter() {
    String json = "{" + "\"model\": \"SRK\"," + "\"temperature\": {\"value\": 25.0, \"unit\": \"C\"},"
        + "\"pressure\": {\"value\": 100.0, \"unit\": \"bara\"}," + "\"components\": {\"methane\": 1.0}" + "}";

    Units.activateFieldUnits();
    try {
      String result = FlashRunner.run(json);
      JsonObject root = JsonParser.parseString(result).getAsJsonObject();

      assertEquals("success", root.get("status").getAsString());
      JsonObject properties = root.getAsJsonObject("fluid").getAsJsonObject("properties");
      JsonObject reportedDensity = properties.getAsJsonObject("overall").getAsJsonObject("density");
      assertEquals("lb/ft3", reportedDensity.get("unit").getAsString());

      double densityLbPerFt3 = reportedDensity.get("value").getAsDouble();
      double densityKgPerM3 = properties.get("density_kgm3").getAsDouble();
      assertEquals(densityLbPerFt3 * 16.01846337396, densityKgPerM3, 1.0e-6);
    } finally {
      Units.activateDefaultUnits();
    }
  }

  // --- PH flash tests ---

  @Test
  void testPHFlash() {
    // First do a TP flash to get a valid enthalpy, then use it
    String json = "{" + "\"model\": \"SRK\"," + "\"flashType\": \"PH\","
        + "\"pressure\": {\"value\": 50.0, \"unit\": \"bara\"},"
        + "\"temperature\": {\"value\": 25.0, \"unit\": \"C\"},"
        + "\"components\": {\"methane\": 0.9, \"ethane\": 0.1},"
        + "\"enthalpy\": {\"value\": -5000.0, \"unit\": \"J/mol\"}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    JsonObject flash = root.getAsJsonObject("flash");
    assertEquals("PH", flash.get("flashType").getAsString());
  }

  @Test
  void testPHFlash_missingEnthalpy() {
    String json = "{" + "\"flashType\": \"PH\"," + "\"pressure\": 50.0,"
        + "\"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    JsonArray errors = root.getAsJsonArray("errors");
    assertEquals("MISSING_SPEC", errors.get(0).getAsJsonObject().get("code").getAsString());
  }

  /**
   * PH and PS flashes with a target per mole, per kg or per 1000 kg go back to the TP state that gave the target.
   *
   * @param type PH or PS
   * @param field name of the target in the request
   * @param unit unit of the target
   */
  @ParameterizedTest
  @CsvSource({"PH,enthalpy,J/mol", "PH,enthalpy,J/kg", "PH,enthalpy,kJ/kg", "PS,entropy,J/molK", "PS,entropy,J/kgK",
      "PS,entropy,kJ/kgK"})
  void stateFlashReachesTargetInEveryUnit(String type, String field, String unit) {
    SystemInterface reference = new SystemSrkEos(243.15, 20.0);
    reference.addComponent("methane", 0.75);
    reference.addComponent("ethane", 0.10);
    reference.addComponent("propane", 0.08);
    reference.addComponent("n-butane", 0.07);
    reference.setMixingRule("classic");
    new ThermodynamicOperations(reference).TPflash();
    reference.init(3);
    double target = "PH".equals(type) ? reference.getEnthalpy(unit) : reference.getEntropy(unit);
    String json = "{\"model\": \"SRK\", \"flashType\": \"" + type + "\", \"temperature\": {\"value\": 10.0,"
        + " \"unit\": \"C\"}, \"pressure\": {\"value\": 20.0, \"unit\": \"bara\"}, \"components\": {\"methane\": 0.75,"
        + " \"ethane\": 0.10, \"propane\": 0.08, \"n-butane\": 0.07}, \"" + field + "\": {\"value\": " + target
        + ", \"unit\": \"" + unit + "\"}}";

    JsonObject reply = JsonParser.parseString(FlashRunner.run(json)).getAsJsonObject();
    assertEquals("success", reply.get("status").getAsString());
    assertEquals("passed", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    double temperature = reply.getAsJsonObject("fluid").getAsJsonObject("conditions").getAsJsonObject("overall")
        .getAsJsonObject("temperature").get("value").getAsDouble();
    assertEquals(-30.0, temperature, 0.01);

    ApiEnvelope<FlashResult> typed = FlashRunner
        .runTyped(FlashRequest.fromJson(JsonParser.parseString(json).getAsJsonObject()));
    assertTrue(typed.isSuccess());
  }

  /** A unit that the flash does not know gives an error, and is not read as a total in J. */
  @Test
  void unknownEnthalpyUnitGivesError() {
    String json = "{\"flashType\": \"PH\", \"pressure\": 50.0, \"components\": {\"methane\": 1.0},"
        + " \"enthalpy\": {\"value\": -5.0, \"unit\": \"kJ/mol\"}}";
    JsonObject reply = JsonParser.parseString(FlashRunner.run(json)).getAsJsonObject();
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.toString().contains("kJ/mol"));
  }

  /** The last check before a result is reported refuses a state that is not at the target. */
  @Test
  void stateAwayFromTargetIsRefused() {
    FlashRunner.requireTarget("enthalpy", -203243.8, -203243.0, "J/kg", 1.0);
    IllegalStateException failure = assertThrows(IllegalStateException.class,
        () -> FlashRunner.requireTarget("enthalpy", -203243.8, 0.0, "J/kg", 44.0));
    assertTrue(failure.getMessage().contains("-203243.8"));
    assertThrows(IllegalStateException.class,
        () -> FlashRunner.requireTarget("entropy", 1.0, Double.NaN, "J/kgK", 1.0));
  }

  // --- PS flash tests ---

  @Test
  void testPSFlash() {
    String json = "{" + "\"model\": \"SRK\"," + "\"flashType\": \"PS\","
        + "\"pressure\": {\"value\": 50.0, \"unit\": \"bara\"},"
        + "\"temperature\": {\"value\": 25.0, \"unit\": \"C\"},"
        + "\"components\": {\"methane\": 0.9, \"ethane\": 0.1},"
        + "\"entropy\": {\"value\": -30.0, \"unit\": \"J/molK\"}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertEquals("PS", root.getAsJsonObject("flash").get("flashType").getAsString());
  }

  @Test
  void testPSFlash_missingEntropy() {
    String json = "{" + "\"flashType\": \"PS\"," + "\"pressure\": 50.0,"
        + "\"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("MISSING_SPEC", root.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  // --- Dew/Bubble point tests ---

  @Test
  void testDewPointTemperature() {
    String json = "{" + "\"flashType\": \"dewPointT\"," + "\"pressure\": {\"value\": 50.0, \"unit\": \"bara\"},"
        + "\"temperature\": {\"value\": 25.0, \"unit\": \"C\"},"
        + "\"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertEquals("dewPointT", root.getAsJsonObject("flash").get("flashType").getAsString());
  }

  /** A missing dew point is reported with its limit, and not as an input to check or a solver to tune. */
  @Test
  void testDewPointPressureAboveCricondenthermGivesTheReason() {
    String json = "{\"flashType\": \"dewPointP\", \"temperature\": {\"value\": -17.46, \"unit\": \"C\"},"
        + "\"pressure\": {\"value\": 10.0, \"unit\": \"bara\"},"
        + "\"components\": {\"methane\": 0.90, \"ethane\": 0.06, \"propane\": 0.04}}";

    JsonObject root = JsonParser.parseString(FlashRunner.run(json)).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    JsonObject error = root.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals("FLASH_ERROR", error.get("code").getAsString());
    assertTrue(error.get("message").getAsString().contains("above the cricondentherm of 235.69 K (-37.46 C)"));
    assertTrue(error.get("remediation").getAsString().startsWith("Do not retry"));
  }

  @Test
  void testBubblePointPressure() {
    String json = "{" + "\"flashType\": \"bubblePointP\"," + "\"temperature\": {\"value\": -50.0, \"unit\": \"C\"},"
        + "\"pressure\": {\"value\": 30.0, \"unit\": \"bara\"},"
        + "\"components\": {\"methane\": 0.5, \"ethane\": 0.3, \"propane\": 0.2}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertEquals("bubblePointP", root.getAsJsonObject("flash").get("flashType").getAsString());
  }

  // --- Error handling tests ---

  @Test
  void testNullInput() {
    String result = FlashRunner.run(null);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("1.0", root.get("apiVersion").getAsString());
    assertTrue(root.has("validation"));
    assertTrue(root.has("qualityGate"));
    assertEquals("INPUT_ERROR", root.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testEmptyInput() {
    String result = FlashRunner.run("");
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
  }

  @Test
  void testMalformedJson() {
    String result = FlashRunner.run("{not valid json}");
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("JSON_PARSE_ERROR", root.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testMissingComponents() {
    String json = "{\"model\": \"SRK\", \"temperature\": 300.0, \"pressure\": 50.0}";
    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("MISSING_COMPONENTS",
        root.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testUnknownModel() {
    String json = "{" + "\"model\": \"NONEXISTENT\"," + "\"components\": {\"methane\": 1.0}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("UNKNOWN_MODEL", root.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testUnknownFlashType() {
    String json = "{" + "\"flashType\": \"XYZ\"," + "\"components\": {\"methane\": 1.0}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("UNKNOWN_FLASH_TYPE",
        root.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testUnknownComponent_withSuggestion() {
    String json = "{\"components\": {\"metane\": 1.0}}"; // typo

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    String message = root.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
    assertTrue(message.contains("metane"), "Error should mention the bad name");
    assertTrue(message.contains("methane"), "Error should suggest the correct name");
  }

  // --- Unit conversion tests ---

  @Test
  void testTemperatureParsing_kelvin() {
    assertEquals(300.0, FlashRunner.parseTemperature(JsonParser.parseString("300.0")), 0.01);
  }

  @Test
  void testTemperatureParsing_celsius() {
    assertEquals(298.15, FlashRunner.parseTemperature(JsonParser.parseString("{\"value\": 25.0, \"unit\": \"C\"}")),
        0.01);
  }

  @Test
  void testTemperatureParsing_fahrenheit() {
    assertEquals(373.15, FlashRunner.parseTemperature(JsonParser.parseString("{\"value\": 212.0, \"unit\": \"F\"}")),
        0.1);
  }

  @Test
  void testPressureParsing_bara() {
    assertEquals(50.0, FlashRunner.parsePressure(JsonParser.parseString("50.0")), 0.01);
  }

  @Test
  void testPressureParsing_psi() {
    assertEquals(6.89476, FlashRunner.parsePressure(JsonParser.parseString("{\"value\": 100.0, \"unit\": \"psi\"}")),
        0.01);
  }

  @Test
  void testPressureParsing_MPa() {
    assertEquals(10.0, FlashRunner.parsePressure(JsonParser.parseString("{\"value\": 1.0, \"unit\": \"MPa\"}")), 0.01);
  }

  // --- Utility method tests ---

  @Test
  void testGetSupportedFlashTypes() {
    assertNotNull(FlashRunner.getSupportedFlashTypes());
    assertTrue(FlashRunner.getSupportedFlashTypes().contains("TP"));
    assertTrue(FlashRunner.getSupportedFlashTypes().contains("PH"));
    assertTrue(FlashRunner.getSupportedFlashTypes().contains("dewPointT"));
    assertFalse(FlashRunner.getSupportedFlashTypes().contains("XYZ"));
  }

  @Test
  void testGetSupportedModels() {
    assertNotNull(FlashRunner.getSupportedModels());
    assertTrue(FlashRunner.getSupportedModels().contains("SRK"));
    assertTrue(FlashRunner.getSupportedModels().contains("PR"));
    assertTrue(FlashRunner.getSupportedModels().contains("CPA"));
  }

  // --- TV flash test ---

  @Test
  void testTVFlash_missingVolume() {
    String json = "{" + "\"flashType\": \"TV\"," + "\"temperature\": 300.0,"
        + "\"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("MISSING_SPEC", root.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  /**
   * The volume from the density in a TP reply gives the pressure of that reply back.
   *
   * @param model thermodynamic model
   * @param components components as JSON
   * @param molarMass molar mass in kg/mol
   */
  @ParameterizedTest
  @CsvSource(delimiter = ';', value = {"SRK;{\"propane\":1.0};0.0440962", "SRK;{\"CO2\":1.0};0.04401",
      "CPA;{\"water\":1.0};0.018015", "SRK;{\"n-pentane\":0.5,\"n-heptane\":0.5};0.0861765"})
  void tvFlashUsesTheVolumeOfTheReportedDensity(String model, String components, double molarMass) {
    String state = "{\"model\":\"" + model + "\",\"components\":" + components
        + ",\"temperature\":{\"value\":25,\"unit\":\"C\"},\"pressure\":{\"value\":";
    JsonObject first = JsonParser.parseString(FlashRunner.run(state + "100,\"unit\":\"bara\"},\"flashType\":\"TP\"}"))
        .getAsJsonObject();
    double density = first.getAsJsonObject("fluid").getAsJsonObject("properties").get("density_kgm3").getAsDouble();
    JsonObject reply = JsonParser.parseString(FlashRunner.run(state + "20,\"unit\":\"bara\"},\"flashType\":\"TV\","
        + "\"volume\":{\"value\":" + molarMass / density + ",\"unit\":\"m3/mol\"}}")).getAsJsonObject();
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    double pressure = reply.getAsJsonObject("fluid").getAsJsonObject("conditions").getAsJsonObject("overall")
        .getAsJsonObject("pressure").get("value").getAsDouble();
    assertEquals(100.0, pressure, 1.0);
    assertTrue(reply.getAsJsonObject("flash").get("volumeBasis").getAsString().contains("density"));
    assertFalse(first.getAsJsonObject("flash").has("volumeBasis"));
  }

  /** Boiling propane in a vessel has gas and liquid with the volume that was asked for. */
  @Test
  void tvFlashOfBoilingPropaneHasTwoPhases() {
    JsonObject reply = JsonParser.parseString(FlashRunner.run("{\"model\":\"SRK\",\"flashType\":\"TV\","
        + "\"components\":{\"propane\":1.0},\"temperature\":{\"value\":25,\"unit\":\"C\"},"
        + "\"volume\":{\"value\":0.000440962,\"unit\":\"m3/mol\"}}")).getAsJsonObject();
    assertEquals(2, reply.getAsJsonObject("flash").get("numberOfPhases").getAsInt(), reply::toString);
    assertEquals(100.0, reply.getAsJsonObject("fluid").getAsJsonObject("properties").get("density_kgm3").getAsDouble(),
        0.01);
  }

  /**
   * PC-SAFT without association warns for water, but not for hydrocarbons and CO2.
   */
  @Test
  void pcSaftWarnsForAssociatingComponents() {
    String request = "{\"model\":\"PCSAFT\",\"temperature\":{\"value\":20,\"unit\":\"C\"},"
        + "\"pressure\":{\"value\":10,\"unit\":\"bara\"},\"components\":";
    JsonObject wet = JsonParser.parseString(FlashRunner.run(request + "{\"methane\":0.9,\"water\":0.1}}"))
        .getAsJsonObject();
    assertEquals("warning", wet.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(wet.getAsJsonArray("warnings").toString().contains("water"));
    JsonObject dry = JsonParser.parseString(FlashRunner.run(request + "{\"methane\":0.9,\"CO2\":0.1}}"))
        .getAsJsonObject();
    assertEquals("passed", dry.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /**
   * A component without PC-SAFT parameters gives an error that names it.
   */
  @Test
  void pcSaftRefusesComponentWithoutParameters() {
    JsonObject root = JsonParser.parseString(FlashRunner.run("{\"model\":\"PCSAFT\",\"temperature\":298.15,"
        + "\"pressure\":10,\"components\":{\"n-hexane\":0.9,\"cumene\":0.1}}")).getAsJsonObject();
    assertEquals("error", root.get("status").getAsString());
    assertTrue(root.toString().contains("cumene"));
  }

  /**
   * The selected and default methods agree with the reference at the reported high-pressure hydrogen state.
   */
  @Test
  void hydrogenFlashReportsReferenceViscosityAndModels() {
    NeqSimTools tools = new NeqSimTools();
    JsonObject chosen = json(tools.runFlash("{\"hydrogen\":1}", 25, "C", 900, "bara", "SRK", "TP", null, null, null,
        null, "Muzny_mod", "H2Model"));
    assertEquals("success", chosen.get("status").getAsString(), chosen.toString());
    assertEquals(11.873e-6, gasViscosity(chosen), 0.12e-6);
    JsonObject models = modelAt(chosen.getAsJsonObject("flash"));
    assertEquals("Muzny_mod", models.get("viscosityModel").getAsString());
    assertEquals("H2Model", models.get("conductivityModel").getAsString());

    JsonObject defaults = json(tools.runFlash("{\"hydrogen\":1}", 25, "C", 900, "bara", "SRK", "TP", null, null, null));
    assertEquals(gasViscosity(chosen), gasViscosity(defaults), 1e-10);
    assertEquals("HydrogenDefaultViscosityMethod",
        modelAt(defaults.getAsJsonObject("flash")).get("viscosityModel").getAsString());
  }

  /**
   * Friction-theory calls return a numerical estimate with a visible applicability warning.
   */
  @Test
  void hydrogenFrictionTheoryDoesNotPassSilently() {
    JsonObject result = json(new NeqSimTools().runFlash("{\"hydrogen\":1}", 25, "C", 900, "bara", "SRK", "TP", null,
        null, null, null, "friction theory", null));
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").toString().contains("not fitted for hydrogen and helium"));
    assertTrue(gasViscosity(result) > 30e-6);
  }

  /**
   * A pressure sweep returns dense-CO2 transport values and the methods at every row.
   */
  @Test
  void denseCarbonDioxideSweepExposesConductivityAndViscosity() {
    JsonObject result = json(new NeqSimTools().getPropertyTable("{\"CO2\":1}", "pressure", 80, "bara", 100, "bara", 10,
        "C", 2, "SRK", "CO2Model", "CO2Model"));
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals(2, result.get("pointsConverged").getAsInt(), result.toString());
    JsonObject row = result.getAsJsonArray("table").get(1).getAsJsonObject();
    assertEquals("CO2Model", modelAt(row).get("viscosityModel").getAsString());
    assertEquals("CO2Model", modelAt(row).get("conductivityModel").getAsString());
    assertEquals(0.0982, row.get("liquidViscosity_cP").getAsDouble(), 0.001);
    assertTrue(row.get("liquidThermalConductivity_W_mK").getAsDouble() > 0.05);
  }

  /**
   * Unsupported names and incompatible mixtures do not return a default viscosity under the requested label.
   */
  @Test
  void unknownAndIncompatibleSelectionsFailClearly() {
    JsonObject unknown = json(FlashRunner.run("{\"components\":{\"hydrogen\":1},\"viscosityModel\":\"muzny\"}"));
    assertEquals("TRANSPORT_MODEL_ERROR",
        unknown.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
    assertFalse(unknown.has("fluid"));

    JsonObject invalidType = json(PropertyTableRunner.run("{\"components\":{\"CO2\":1},\"conductivityModel\":false}"));
    assertEquals("TRANSPORT_MODEL_ERROR", invalidType.get("code").getAsString());

    JsonObject mixture = json(
        FlashRunner.run("{\"components\":{\"hydrogen\":0.2,\"methane\":0.8},\"viscosityModel\":\"Muzny_mod\"}"));
    assertEquals("error", mixture.get("status").getAsString());
    assertTrue(mixture.toString().contains("supports pure hydrogen only"));

    JsonObject incompatibleSweep = json(PropertyTableRunner.run("{\"components\":{\"methane\":1},"
        + "\"conductivityModel\":\"CO2Model\",\"sweep\":\"pressure\",\"sweepFrom\":80,\"sweepTo\":100,"
        + "\"points\":2,\"fixedTemperature\":283.15}"));
    assertEquals("error", incompatibleSweep.get("status").getAsString());
    assertTrue(incompatibleSweep.toString().contains("supports pure CO2 only"));
  }

  /**
   * Both runner schemas advertise optional case-sensitive transport model choices.
   */
  @Test
  void schemasAdvertiseOptionalChoices() {
    for (String schemaText : new String[] {SchemaCatalog.flashInputSchema(),
        SchemaCatalog.propertyTableInputSchema()}) {
      JsonObject schema = json(schemaText);
      JsonObject props = schema.getAsJsonObject("properties");
      assertTrue(props.getAsJsonObject("viscosityModel").getAsJsonArray("enum").toString().contains("\"Muzny_mod\""));
      assertTrue(props.getAsJsonObject("conductivityModel").getAsJsonArray("enum").toString().contains("\"CO2Model\""));
      assertFalse(schema.getAsJsonArray("required").toString().contains("viscosityModel"));
    }
  }

  @Test
  void denseFluidFollowsTheDensityWhenTheNameOfCo2ChangesToGas() {
    // Name and density of pure CO2 at 100 bara: liquid 818, gas 756 and gas 189 kg/m3
    String[][] cases = {{"25.0", "liquid", "true"}, {"31.5", "gas", "true"}, {"100.0", "gas", "false"}};
    for (String[] state : cases) {
      JsonObject result = json(FlashRunner
          .run("{\"model\":\"GERG2008\",\"components\":{\"CO2\":1.0}," + "\"temperature\":{\"value\":" + state[0]
              + ",\"unit\":\"C\"}," + "\"pressure\":{\"value\":100.0,\"unit\":\"bara\"},\"flashType\":\"TP\"}"));
      JsonObject flash = result.getAsJsonObject("flash");
      assertEquals("[\"" + state[1] + "\"]", flash.get("phases").toString());
      assertEquals("[" + state[2] + "]", flash.get("denseFluid").toString());
      // The flag is information. It does not change the verdict.
      assertEquals("passed", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    }
    assertTrue(SchemaCatalog.flashOutputSchema().contains("denseFluid"));
    assertTrue(SchemaCatalog.propertyTableOutputSchema().contains("denseFluid"));
  }

  @Test
  void typedFlashAndPropertyTableHaveTheSameFlag() {
    FlashRequest request = new FlashRequest().setModel("GERG2008").setComponents(Collections.singletonMap("CO2", 1.0))
        .setTemperature(new ValueWithUnit(40.0, "C")).setPressure(new ValueWithUnit(100.0, "bara")).setFlashType("TP");
    assertEquals(Collections.singletonList(true), FlashRunner.runTyped(request).getData().getDenseFluid());

    JsonObject table = json(PropertyTableRunner.run("{\"model\":\"GERG2008\",\"components\":{\"CO2\":1.0},"
        + "\"sweep\":\"temperature\",\"sweepFrom\":{\"value\":25.0,\"unit\":\"C\"},"
        + "\"sweepTo\":{\"value\":100.0,\"unit\":\"C\"},\"points\":2,"
        + "\"fixedPressure\":{\"value\":100.0,\"unit\":\"bara\"},\"properties\":[\"density\"]}"));
    assertEquals("[true]", table.getAsJsonArray("table").get(0).getAsJsonObject().get("denseFluid").toString());
    assertEquals("[false]", table.getAsJsonArray("table").get(1).getAsJsonObject().get("denseFluid").toString());
  }

  /**
   * Gets the first phase's transport-method description.
   *
   * @param container flash metadata or table row
   * @return methods attached to the first phase
   */
  private static JsonObject modelAt(JsonObject container) {
    return container.getAsJsonArray("transportModels").get(0).getAsJsonObject();
  }

  /**
   * Reads the gas viscosity from a flash result.
   *
   * @param result flash result
   * @return gas viscosity in Pa s
   */
  private static double gasViscosity(JsonObject result) {
    return result.getAsJsonObject("fluid").getAsJsonObject("properties").getAsJsonObject("gas")
        .getAsJsonObject("viscosity").get("value").getAsDouble();
  }

  /**
   * Parses an object from a runner response or schema.
   *
   * @param source JSON string
   * @return parsed object
   */
  private static JsonObject json(String source) {
    return JsonParser.parseString(source).getAsJsonObject();
  }

  /** A misspelled pressure gives the density at 1 atm, so the reply must say which pressure was used. */
  @Test
  void testMissingPressureIsReported() {
    String input = "{\"components\":{\"methane\":1.0},\"temperature\":{\"value\":25,\"unit\":\"C\"},"
        + "\"%s\":{\"value\":100,\"unit\":\"bara\"}}";
    JsonObject wrong = JsonParser.parseString(FlashRunner.run(String.format(input, "presure"))).getAsJsonObject();
    assertEquals("warning", wrong.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(wrong.get("warnings").toString().contains("1.01325 bara"), wrong.get("warnings").toString());
    JsonObject right = JsonParser.parseString(FlashRunner.run(String.format(input, "pressure"))).getAsJsonObject();
    assertEquals("passed", right.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /**
   * Ice and dry ice that are missing give a warning, and the solid check puts them in the result.
   *
   * @param component component that freezes
   * @param model equation of state
   * @param temperature temperature in Celsius
   * @param pressure pressure in bara
   */
  @ParameterizedTest
  @CsvSource({"CO2, SRK, -70, 4", "CO2, PR, -90, 1.013", "water, CPA, -20, 1.013"})
  void missingSolidIsReportedAndCanBeCalculated(String component, String model, double temperature, double pressure) {
    String input = "{\"model\":\"" + model + "\",\"components\":{\"" + component + "\":1.0},\"temperature\":{\"value\":"
        + temperature + ",\"unit\":\"C\"},\"pressure\":{\"value\":" + pressure + ",\"unit\":\"bara\"}";
    JsonObject fluidOnly = json(FlashRunner.run(input + "}"));
    assertEquals("warning", fluidOnly.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(fluidOnly.getAsJsonArray("warnings").toString().toLowerCase(Locale.ROOT).contains("ice would form"),
        fluidOnly.toString());

    String withSolid = input + ",\"solidPhaseCheck\":\"" + component + "\"}";
    JsonObject solid = json(FlashRunner.run(withSolid));
    assertEquals("success", solid.get("status").getAsString(), solid.toString());
    assertEquals("passed", solid.getAsJsonObject("qualityGate").get("verdict").getAsString(), solid.toString());
    assertEquals("[\"solid\"]", solid.getAsJsonObject("flash").getAsJsonArray("phases").toString());

    ApiEnvelope<FlashResult> typed = FlashRunner.runTyped(FlashRequest.fromJson(json(withSolid)));
    assertEquals(Collections.singletonList("solid"), typed.getData().getPhases());
  }

  /** An entropy flash gives dry ice when it is asked for, and a warning when it is not. */
  @Test
  void entropyFlashCalculatesDryIce() {
    String input = "{\"components\":{\"CO2\":1.0},\"flashType\":\"PS\",\"entropy\":{\"value\":-30.0,\"unit\":\"J/molK\"},"
        + "\"temperature\":250.0,\"pressure\":1.5";
    JsonObject solid = json(FlashRunner.run(input + ",\"solidPhaseCheck\":\"CO2\"}"));
    assertEquals("success", solid.get("status").getAsString(), solid.toString());
    assertEquals("passed", solid.getAsJsonObject("qualityGate").get("verdict").getAsString(), solid.toString());
    assertTrue(solid.getAsJsonObject("flash").getAsJsonArray("phases").toString().contains("solid"), solid.toString());

    JsonObject fluidOnly = json(FlashRunner.run(input + "}"));
    assertEquals("warning", fluidOnly.getAsJsonObject("qualityGate").get("verdict").getAsString(),
        fluidOnly.toString());
  }

  /**
   * A solid check that cannot be used is an error and is not ignored.
   *
   * @param flashType flash type
   * @param solid value of the field
   * @param expected part of the message
   */
  @ParameterizedTest
  @CsvSource({"TV, CO2, not with TV", "bubblePointT, CO2, not with bubblePointT", "TP, water, one component"})
  void solidCheckThatCanNotBeUsedIsRefused(String flashType, String solid, String expected) {
    JsonObject reply = json(FlashRunner.run("{\"components\":{\"CO2\":1.0},\"flashType\":\"" + flashType
        + "\",\"entropy\":100.0,\"temperature\":250.0," + "\"pressure\":10.0,\"solidPhaseCheck\":\"" + solid + "\"}"));
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.toString().contains(expected), reply.toString());
  }
}
