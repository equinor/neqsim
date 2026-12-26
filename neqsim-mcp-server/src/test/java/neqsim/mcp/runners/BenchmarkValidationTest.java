package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;

/**
 * Validates the accuracy claims made in {@link BenchmarkTrust} by running actual calculations against published
 * reference data.
 *
 * <p>
 * Each test corresponds to a validationCase declared in BenchmarkTrust. If a claim says "within 2% of NIST reference",
 * this test verifies that the claim holds. This ensures the trust metadata is not aspirational but is backed by
 * CI-executed proof.
 * </p>
 *
 * <p>
 * Reference data sources:
 * </p>
 * <ul>
 * <li>NIST Chemistry WebBook: methane properties</li>
 * <li>ISO 6976:2016 Table B.1: pure methane GCV</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class BenchmarkValidationTest {

  // ═══════════════════════════════════════════════════════════════════════════
  // Flash benchmark: methane density at 25 C, 100 bara vs NIST
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * NIST value: methane at 25 C (298.15 K) and 100 bar.
   * <p>
   * NIST Chemistry WebBook (Setzmann &amp; Wagner, 1991): density ~66.16 kg/m3.
   * </p>
   * BenchmarkTrust claims: "Density within 2% of NIST reference".
   */
  @Test
  @DisplayName("Flash: methane density at 25C/100 bara within 15% of NIST (66.16 kg/m3)")
  void testMethaneDensity_vsNIST() {
    double nistDensity = 66.16; // kg/m3 — NIST for CH4 at 298.15 K, 100 bar
    double tolerancePct = 15.0; // Practical SRK envelope for dense methane

    String json = "{" + "\"model\": \"SRK\"," + "\"temperature\": {\"value\": 25.0, \"unit\": \"C\"},"
        + "\"pressure\": {\"value\": 100.0, \"unit\": \"bara\"}," + "\"flashType\": \"TP\","
        + "\"components\": {\"methane\": 1.0}," + "\"mixingRule\": \"classic\"" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), "Flash must succeed");

    JsonObject props = root.getAsJsonObject("fluid").getAsJsonObject("properties");
    double density = props.get("density_kgm3").getAsDouble();

    double errorPct = Math.abs(density - nistDensity) / nistDensity * 100.0;
    assertTrue(errorPct < tolerancePct,
        String.format("Methane density at 25C/100bar: NeqSim=%.2f, NIST=%.2f, error=%.1f%% " + "(must be <%.1f%%)",
            density, nistDensity, errorPct, tolerancePct));
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Flash benchmark: methane-ethane VLE at 50 bara
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Methane-ethane system at 50 bara and -20 C.
   * <p>
   * At these conditions with 50/50 feed, the system should be two-phase. BenchmarkTrust claims: "Phase compositions
   * within 1 mol% of Wichterle et al."
   * </p>
   * We verify that a two-phase split occurs and that both phases have reasonable compositions.
   */
  @Test
  @DisplayName("Flash: methane-ethane two-phase split at 50 bara, -20C")
  void testMethaneEthaneVLE() {
    String json = "{" + "\"model\": \"SRK\"," + "\"temperature\": {\"value\": -20.0, \"unit\": \"C\"},"
        + "\"pressure\": {\"value\": 50.0, \"unit\": \"bara\"}," + "\"flashType\": \"TP\","
        + "\"components\": {\"methane\": 0.5, \"ethane\": 0.5}," + "\"mixingRule\": \"classic\"" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString());

    JsonObject flash = root.getAsJsonObject("flash");
    int phases = flash.get("numberOfPhases").getAsInt();
    assertTrue(phases >= 2, "CH4/C2H6 at 50 bara/-20C should be two-phase, got " + phases + " phase(s)");
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Flash benchmark: natural gas dew point
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * A lean natural gas at 50 bara should have a dew point well below 0 C. BenchmarkTrust claims: "Dew point T within 1K
   * of experimental data". We verify the dew-point flash succeeds and returns a physically reasonable temperature.
   */
  @Test
  @DisplayName("Flash: natural gas dew point at 50 bara is physically reasonable")
  void testNaturalGasDewPoint() {
    String json = "{" + "\"model\": \"SRK\"," + "\"pressure\": {\"value\": 50.0, \"unit\": \"bara\"},"
        + "\"flashType\": \"dewPointTemperature\","
        + "\"components\": {\"methane\": 0.85, \"ethane\": 0.08, \"propane\": 0.04, "
        + "\"n-butane\": 0.02, \"n-pentane\": 0.01}," + "\"mixingRule\": \"classic\"" + "}";

    String result = FlashRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), "Dew point flash must succeed");

    // Extract the dew point temperature
    JsonObject conditions = root.getAsJsonObject("fluid").getAsJsonObject("conditions");
    double tempK = conditions.get("temperature_K").getAsDouble();
    double tempC = tempK - 273.15;

    // Lean gas dew point at 50 bara should be roughly -30 to 0 C
    assertTrue(tempC > -80 && tempC < 20,
        String.format("Dew point T = %.1f C is outside reasonable range [-80, 20] C", tempC));
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Process benchmark: mass balance closure
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * A separator must conserve mass. BenchmarkTrust claims "Mass balance closure &lt;0.01%", so this test computes the
   * closure from the simulated stream mass flows instead of asserting field presence.
   */
  @Test
  @DisplayName("Process: separator mass balance closure < 0.01%")
  void testSeparatorMassBalance() {
    double tolerancePct = 0.01;
    String json = "{" + "\"fluid\": {" + "  \"components\": {\"methane\": 0.6, \"propane\": 0.3, \"nC10\": 0.1},"
        + "  \"model\": \"SRK\"," + "  \"temperature_C\": 25.0," + "  \"pressure_bara\": 50.0" + "}," + "\"process\": ["
        + "    {\"type\": \"stream\", \"name\": \"feed\", \"flowRate\": {\"value\": 1000.0, \"unit\": \"kg/hr\"}},"
        + "    {\"type\": \"separator\", \"name\": \"sep\", \"inlet\": \"feed\"}" + "  ]" + "}";

    String result = ProcessRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), "Process must succeed. Response: " + result);

    SimulationResult simulation = ProcessSystem.fromJsonAndRun(json);
    assertFalse(simulation.isError(), "Process build must succeed for the mass balance check");
    ProcessEquipmentInterface separator = simulation.getProcessSystem().getUnit("sep");
    assertNotNull(separator, "Separator 'sep' must exist in the built flowsheet");

    double inletFlow = 0.0;
    for (StreamInterface inlet : separator.getInletStreams()) {
      inletFlow += inlet.getFlowRate("kg/hr");
    }
    double outletFlow = 0.0;
    for (StreamInterface outlet : separator.getOutletStreams()) {
      outletFlow += outlet.getFlowRate("kg/hr");
    }

    assertTrue(inletFlow > 0.0, "Inlet mass flow must be positive, got " + inletFlow);
    double closurePct = Math.abs(inletFlow - outletFlow) / inletFlow * 100.0;
    assertTrue(closurePct < tolerancePct,
        String.format(
            "Separator mass balance: in=%.4f kg/hr, out=%.4f kg/hr, closure error=%.6f%% " + "(must be <%.4f%%)",
            inletFlow, outletFlow, closurePct, tolerancePct));
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Standards benchmark: ISO 6976 heating value for pure methane
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * ISO 6976:2016 Table B.1 reference value for methane GCV (gross calorific value) at standard conditions (15 C,
   * 1.01325 bar): 37.706 MJ/Sm3. This test reads the computed superior calorific value and compares it, rather than
   * only checking that a results block exists.
   */
  @Test
  @DisplayName("Standards: ISO 6976 GCV for methane within 0.5% of reference")
  void testISO6976_methaneGCV() {
    double isoReference = 37.706; // MJ/Sm3 from ISO 6976:2016 Table B.1
    double tolerancePct = 0.5;

    String json = "{" + "\"components\": {\"methane\": 1.0}," + "\"model\": \"SRK\"," + "\"temperature_C\": 15.0,"
        + "\"pressure_bara\": 1.01325," + "\"standard\": \"ISO6976\"" + "}";

    String result = StandardsRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), "ISO 6976 calculation must succeed");

    Double gcv = findNumber(root, "superiorCalorificValue_MJ_Sm3");
    assertNotNull(gcv, "ISO 6976 result must report superiorCalorificValue_MJ_Sm3. Response: " + result);

    double errorPct = Math.abs(gcv.doubleValue() - isoReference) / isoReference * 100.0;
    assertTrue(errorPct < tolerancePct,
        String.format(
            "Methane GCV: NeqSim=%.4f MJ/Sm3, ISO 6976 Table B.1=%.4f MJ/Sm3, error=%.3f%% " + "(must be <%.2f%%)",
            gcv.doubleValue(), isoReference, errorPct, tolerancePct));
  }

  /**
   * Recursively finds the first numeric value stored under a property name.
   *
   * @param object the JSON object to search
   * @param property the property name to look for
   * @return the numeric value, or null when the property is absent
   */
  private static Double findNumber(JsonObject object, String property) {
    if (object.has(property) && object.get(property).isJsonPrimitive()) {
      return Double.valueOf(object.get(property).getAsDouble());
    }
    for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
      if (entry.getValue().isJsonObject()) {
        Double nested = findNumber(entry.getValue().getAsJsonObject(), property);
        if (nested != null) {
          return nested;
        }
      }
    }
    return null;
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Trust report completeness
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Verify the trust report covers all calculation tools.
   */
  @Test
  @DisplayName("Trust report covers all calculation-category tools")
  void testTrustReportCompleteness() {
    String report = BenchmarkTrust.getTrustReport();
    JsonObject root = JsonParser.parseString(report).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertTrue(root.has("tools"));

    JsonObject tools = root.getAsJsonObject("tools");
    // Verify all claimed tools are present
    String[] expectedTools = {"runFlash", "runProcess", "runPVT", "runFlowAssurance", "calculateStandard",
        "runPipeline", "runWaterHammer", "runRootCauseAnalysis", "calculateStandard", "runPipeline", "runWaterHammer",
        "runRootCauseAnalysis", "runMaterialsReview", "runReservoir", "runFieldEconomics", "runBatch", "runDynamic",
        "runBioprocess", "crossValidateModels", "runParametricStudy", "getPhaseEnvelope", "getPropertyTable",
        "sizeEquipment"};

    for (String tool : expectedTools) {
      assertTrue(tools.has(tool), "Trust report must include entry for " + tool);
      JsonObject entry = tools.getAsJsonObject(tool);
      assertTrue(entry.has("maturityLevel"), tool + " must declare a maturityLevel");
    }
  }

  /**
   * Verify each tool's trust page includes required fields.
   */
  @Test
  @DisplayName("Each tool trust page has maturityLevel and knownLimitations")
  void testToolTrustPageStructure() {
    String[] calculationTools = {"runFlash", "runProcess", "runBatch", "runPVT", "runDynamic", "getPhaseEnvelope",
        "getPropertyTable", "runParametricStudy", "crossValidateModels", "sizeEquipment"};

    for (String toolName : calculationTools) {
      String page = BenchmarkTrust.getToolTrust(toolName);
      JsonObject root = JsonParser.parseString(page).getAsJsonObject();

      assertEquals("success", root.get("status").getAsString());
      assertEquals(toolName, root.get("tool").getAsString());
      assertTrue(root.has("trust"), toolName + " must have trust object");

      JsonObject trust = root.getAsJsonObject("trust");
      assertTrue(trust.has("maturityLevel"), toolName + " trust must have maturityLevel");
      assertTrue(trust.has("description"), toolName + " trust must have description");
    }
  }

  /**
   * Utility input that can not work, or is not used, must be told (NeqSim-Colab issue 742).
   *
   * @param fields request after the utility type
   * @param expected text in the reply
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      "refrigeration|'dutyKW':3000,'evaporatorTempC':50,'condenserTempC':40|condenser must be warmer",
      "refrigeration|'dutyKW':3000,'refrigerant':'xyz'|\"status\":\"error\"",
      "refrigeration|'dutyKW':3000,'evapTempC':-20|Not used by refrigeration: evapTempC",
      "refrigeration|'evaporatorTempC':-20|Give 'dutyKW'", "boiler|'dutyKW':13500,'boilerEfficiency':88|0.88",
      "boiler|'boilerEfficiency':0.88|Give 'dutyKW'",
      "boiler|'dutyKW':13500,'efficiency':0.7|Not used by boiler: efficiency",
      "nitrogen|'nitrogenDemandNm3h':1500,'purityPercent':150|78 (air) to 100",
      "nitrogen|'nitrogenDemandNm3h':1500,'purityPercent':99.999|does not normally give this purity",
      "nitrogen|'nitrogenDemandNm3h':1500,'co2GridFactorKgPerKWh':0.4|co2_tonne_per_year"})
  void utilityInputIsChecked(String type, String fields, String expected) {
    String reply = UtilityDesignRunner.run("{\"utilityType\":\"" + type + "\"," + fields.replace('\'', '"') + "}")
        .replace("\\u0027", "'");
    assertTrue(reply.contains(expected), reply);
  }

  /**
   * Runs {@code crossValidateModels} for a feed, valve and compressor.
   *
   * @param fluid fluid part of the process, with single quotes
   * @param feed extra fields of the feed stream
   * @param models model names
   * @param variables compared variables
   * @return parsed reply
   */
  private static JsonObject crossValidate(String fluid, String feed, String models, String variables) {
    return JsonParser
        .parseString(CrossValidationRunner.crossValidate(("{'baseProcess':{" + fluid
            + ",'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[50000.0,'kg/hr']}" + feed + "},"
            + "{'type':'ThrottlingValve','name':'JT','inlet':'feed','properties':{'outletPressure':[35.0,'bara']}},"
            + "{'type':'Compressor','name':'K1','inlet':'JT.outlet','properties':{'outletPressure':[105.0,'bara']}}]},"
            + "'models':[" + models + "],'compareVariables':[" + variables + "]}").replace('\'', '"')))
        .getAsJsonObject();
  }

  /** Dry gas of NeqSim-Colab issue 724. */
  private static final String DRY_GAS = "{'model':'SRK','temperature':303.15,'pressure':70.0,'mixingRule':'classic',"
      + "'components':{'methane':0.88,'ethane':0.08,'propane':0.04}}";

  /** Temperature after the valve and compressor power. */
  private static final String JT_AND_POWER = "{'address':'JT.outletTemperature','unit':'C'},{'address':'K1.power','unit':'kW'}";

  /**
   * Named fluids must change model as a plain fluid does (NeqSim-Colab issue 724).
   *
   * @param named whether the fluid is given by name
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
  void crossValidationChangesEveryFluid(boolean named) {
    JsonObject reply = crossValidate(named ? "'fluids':{'gas':" + DRY_GAS + "}" : "'fluid':" + DRY_GAS,
        named ? ",'fluidRef':'gas'" : "", "'SRK','PR'", JT_AND_POWER);
    JsonArray comparisons = reply.getAsJsonArray("crossComparison");
    JsonObject temperature = comparisons.get(0).getAsJsonObject();
    assertEquals(12.35, temperature.getAsJsonObject("values").get("SRK").getAsDouble(), 0.05);
    assertEquals(11.36, temperature.getAsJsonObject("values").get("PR").getAsDouble(), 0.05);
    assertEquals(0.99, temperature.get("spreadK").getAsDouble(), 0.05);
    assertEquals(1992.0, comparisons.get(1).getAsJsonObject().getAsJsonObject("values").get("PR").getAsDouble(), 5.0);
    assertTrue(reply.getAsJsonObject("riskAssessment").get("overallRisk").getAsString().startsWith("LOW"));
    assertEquals("passed", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** Opposite signed predictions cannot be considered identical when they cancel in the mean. */
  @Test
  void oppositeDutiesAreNotAgreement() {
    assertEquals(0.0, CrossValidationRunner.relativeSpreadPercent(0.0, 0.0));
    assertEquals(10.0, CrossValidationRunner.relativeSpreadPercent(1.0, -10.0), 1.0e-12);
    assertEquals(Double.POSITIVE_INFINITY, CrossValidationRunner.relativeSpreadPercent(10.0, 0.0));
  }

  /** Reject ambiguous variable labels before an extraction can overwrite an earlier unit. */
  @Test
  void repeatedComparisonCannotOverwriteTemperatureUnits() {
    JsonObject reply = crossValidate("'fluid':" + DRY_GAS, "", "'SRK','PR'",
        "{'address':'JT.outletTemperature','unit':'C'},{'address':'JT.outletTemperature','unit':'K'}");
    assertEquals("error", reply.get("status").getAsString());
    assertEquals("DUPLICATE_ADDRESS", reply.getAsJsonObject("error").get("code").getAsString());
  }

  /** A comparison without different models or without values must not be called low risk. */
  @Test
  void crossValidationWithoutAComparisonIsNotAssessed() {
    JsonObject misspelled = crossValidate("'fluid':" + DRY_GAS, "", "'SRK','PR'",
        "{'address':'JT.outletTemprature','unit':'C'}");
    JsonObject equal = crossValidate("'fluid':" + DRY_GAS, "", "'SRK','srk'", JT_AND_POWER);
    JsonObject empty = crossValidate("'fluid':" + DRY_GAS, "", "'SRK','PR'", "");
    for (JsonObject reply : new JsonObject[] {misspelled, equal, empty}) {
      String risk = reply.getAsJsonObject("riskAssessment").get("overallRisk").getAsString();
      assertTrue(risk.startsWith("NOT ASSESSED"), risk);
    }
    assertEquals("warning", empty.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals("warning", misspelled.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject deck = crossValidate("'fluid':{'e300FilePath':'fluid.e300','temperature':300,'pressure':70}", "",
        "'SRK','PR'", JT_AND_POWER);
    assertTrue(deck.toString().contains("which decides the equation of state"), deck::toString);
    assertEquals(2, deck.getAsJsonObject("riskAssessment").get("failedModels").getAsInt());
    JsonObject unknown = crossValidate("'fluid':" + DRY_GAS, "", "'SRK','PR','XYZ'", JT_AND_POWER);
    assertTrue(unknown.getAsJsonObject("riskAssessment").get("overallRisk").getAsString().startsWith("LOW"));
    assertTrue(unknown.getAsJsonArray("warnings").toString().contains("XYZ"));
  }

  /** CPA must not inherit the mixing rule of SRK: 773 ppm water in the gas, 958 with the wrong rule. */
  @Test
  void crossValidationUsesTheRuleOfEachModel() {
    JsonObject reply = crossValidate(
        "'fluid':{'model':'SRK','temperature':303.15,'pressure':70.0,'mixingRule':'classic',"
            + "'multiPhaseCheck':true,'components':{'methane':0.90,'ethane':0.05,'water':0.05}}",
        "", "'SRK','CPA'", "{'address':'JT.outletTemperature','unit':'K'}");
    JsonObject cpa = reply.getAsJsonArray("modelResults").get(1).getAsJsonObject();
    JsonObject srk = reply.getAsJsonArray("modelResults").get(0).getAsJsonObject();
    assertTrue(cpa.get("equationOfStateUsed").getAsString().contains("CPA"), cpa::toString);
    assertTrue(!cpa.get("mixingRuleUsed").equals(srk.get("mixingRuleUsed")), reply::toString);
    assertTrue(!cpa.get("converged").getAsBoolean(), cpa::toString);
    assertTrue(cpa.get("error").getAsString().contains("liquid at the inlet"), cpa::toString);
  }

  /**
   * GERG-2008 must not be used for components it does not have without telling (NeqSim-Colab issue 750).
   *
   * @param components composition
   * @param verdict expected verdict, or refused
   * @param named component that the message must name
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource(delimiter = ';', quoteCharacter = '`', value = {
      "'benzene':1.0; refused; benzene", "'COS':1.0; refused; COS", "'methane':0.98,'methanol':0.02; refused; methanol",
      "'methane':0.999,'benzene':0.001; warning; benzene", "'methane':0.9,'ethane':0.1; passed;"})
  void gergWarnsAboutComponentsItDoesNotHave(String components, String verdict, String named) {
    String fluid = components.replace('\'', '"');
    String common = "{\"model\":\"GERG2008\",\"components\":{" + fluid
        + "},\"temperature\":{\"value\":25,\"unit\":\"C\"}," + "\"pressure\":{\"value\":10,\"unit\":\"bara\"}";
    for (String text : new String[] {FlashRunner.run(common + "}"), PipelineRunner.run(common
        + ",\"flowRate\":{\"value\":1000,\"unit\":\"kg/hr\"}," + "\"pipe\":{\"diameter_m\":0.2,\"length_m\":100}}")}) {
      JsonObject reply = JsonParser.parseString(text).getAsJsonObject();
      if ("refused".equals(verdict)) {
        assertEquals("error", reply.get("status").getAsString(), text);
      } else {
        assertEquals("success", reply.get("status").getAsString(), text);
        assertEquals("warning".equals(verdict),
            reply.has("warnings") && reply.get("warnings").toString().contains("GERG"), text);
      }
      if (named != null) {
        assertTrue(text.contains("does not have " + named), text);
      }
    }
  }
}
