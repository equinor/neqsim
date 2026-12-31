package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link PipelineRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PipelineRunnerTest {
  private static final String WET_GAS = "{\"nitrogen\":0.6,\"CO2\":2.0,\"methane\":76.0,\"ethane\":7.5,\"propane\":4.0,"
      + "\"i-butane\":0.8,\"n-butane\":1.6,\"n-pentane\":1.1,\"n-hexane\":0.9,\"n-heptane\":1.3,\"n-octane\":1.2,"
      + "\"nC10\":1.0,\"water\":2.0}";
  private static final String DRY_GAS = "{\"methane\":0.95,\"ethane\":0.05}";

  @Test
  void testMultiphaseFlow() {
    String result = PipelineRunner.run(ExampleCatalog.pipelineMultiphase());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Pipeline failed: " + result);
  }

  private static String oilAndGasLine(String solver, double flow, String pipe) {
    return "{\"solver\":\"" + solver + "\",\"detailLevel\":\"SUMMARY\",\"model\":\"SRK\","
        + "\"components\":{\"methane\":0.70,\"ethane\":0.08,\"propane\":0.05,\"n-heptane\":0.17},"
        + "\"temperature_C\":50,\"pressure_bara\":60,\"flowRate\":{\"value\":" + flow + ",\"unit\":\"kg/hr\"},"
        + "\"pipe\":{\"diameter_m\":0.3,\"length_m\":5000,\"roughness_m\":5e-5,\"numberOfIncrements\":25" + pipe + "}}";
  }

  private static JsonObject solve(String json) {
    return JsonParser.parseString(PipelineRunner.run(json)).getAsJsonObject();
  }

  /** NeqSim-Colab issue 712: a line that can not deliver the flow is an error with the position and a possible flow. */
  @Test
  void tellsThatTheLineCanNotDeliverTheFlow() {
    assertEquals("success", solve(oilAndGasLine("twoFluid", 200000.0, "")).get("status").getAsString());
    JsonObject result = solve(oilAndGasLine("twoFluid", 400000.0, ""));
    assertEquals("error", result.get("status").getAsString(), result.toString());
    String text = result.toString();
    assertTrue(text.contains("PIPE_NO_PRESSURE_LEFT") && text.contains("of 5.00 km"), text);
    JsonObject partial = result.getAsJsonObject("partialResult");
    double position = partial.get("noPressureLeftAfter_m").getAsDouble();
    assertTrue(position > 1000.0 && position < 5000.0, text);
    assertTrue(partial.getAsJsonArray("profile").size() > 3, text);
    double largest = partial.get("largestFlow_kg_hr").getAsDouble();
    assertTrue(largest > 300000.0 && largest < 400000.0, "largest flow " + largest);
    assertTrue(solve(oilAndGasLine("beggsBrill", 400000.0, "")).toString().contains("PIPE_NO_PRESSURE_LEFT"));
  }

  /** A size or flow that is not possible is refused by both solvers. */
  @Test
  void refusesImpossibleSizesAndFlow() {
    for (String solver : new String[] {"twoFluid", "beggsBrill"}) {
      assertTrue(
          solve(oilAndGasLine(solver, 1.0e5, "").replace(":5000", ":-5000")).toString().contains("length_m must"));
      assertTrue(
          solve(oilAndGasLine(solver, 1.0e5, "").replace(":0.3", ":-0.3")).toString().contains("diameter_m must"));
      assertTrue(solve(oilAndGasLine(solver, 1.0e5, "").replace(":25", ":0")).toString().contains("at least 1"));
      assertTrue(solve(oilAndGasLine(solver, -1.0e5, "")).toString().contains("flowRate can not"));
    }
  }

  /** The ratio to the erosional limit has a clear name, and a value above one gives a warning. */
  @Test
  void warnsAboveTheErosionalVelocity() {
    JsonObject result = solve(oilAndGasLine("twoFluid", 300000.0, ""));
    JsonObject data = result.getAsJsonObject("data");
    double ratio = data.get("erosionalVelocityRatio").getAsDouble();
    assertEquals(data.get("maximumMixtureVelocityMS").getAsDouble(),
        ratio * data.get("erosionalVelocityLimitMS").getAsDouble(), 1.0e-6);
    assertEquals(ratio > 1.0, result.toString().contains("erosional velocity limit"), result.toString());
    assertTrue(ratio > 1.0, "ratio " + ratio);
  }

  /** A response that did not converge never passes the quality gate. */
  @Test
  void notConvergedIsNotPassed() {
    JsonObject response = JsonParser.parseString("{\"status\":\"success\",\"provenance\":{\"converged\":false}}")
        .getAsJsonObject();
    neqsim.mcp.model.ApiEnvelope.applyStandardFields(response, "runPipeline", null, null, null);
    assertEquals("warning", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** A pipe without pressure in a flowsheet fails the quality gate of runProcess. */
  @Test
  void flowsheetWithABlockedPipeIsNotPassed() {
    String process = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":323.15,\"pressure\":60,"
        + "\"mixingRule\":\"classic\",\"components\":{\"methane\":0.70,\"ethane\":0.08,\"propane\":0.05,"
        + "\"n-heptane\":0.17}},\"process\":[{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":"
        + "{\"flowRate\":[800000,\"kg/hr\"]}},{\"type\":\"TwoFluidPipe\",\"name\":\"line\",\"inlet\":\"feed\","
        + "\"properties\":{\"length\":5000,\"diameter\":0.3}},{\"type\":\"Separator\",\"name\":\"sep\","
        + "\"inlet\":\"line\"}]}";
    JsonObject result = JsonParser.parseString(ProcessRunner.run(process)).getAsJsonObject();
    assertEquals("failed", result.getAsJsonObject("qualityGate").get("verdict").getAsString(), result.toString());
    assertTrue(result.toString().contains("line can not deliver"), result.toString());
  }

  @Test
  void testNullInput() {
    String result = PipelineRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  @Test
  void testWaterHammerRunnerExample() {
    String result = WaterHammerRunner.run(ExampleCatalog.waterHammerValveClosure());
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Water hammer failed: " + result);
    JsonObject keyResults = obj.getAsJsonObject("keyResults");
    assertTrue(
        keyResults.get("maxPressure_bara").getAsDouble() >= keyResults.get("initialOutletPressure_bara").getAsDouble());
  }

  @Test
  void testPipelineRunnerDispatchesWaterHammerMode() {
    JsonObject input = JsonParser.parseString(ExampleCatalog.waterHammerValveClosure()).getAsJsonObject();
    input.addProperty("mode", "waterHammer");

    String result = PipelineRunner.run(input.toString());
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Water hammer failed: " + result);
    assertEquals("water_hammer_screening", obj.get("studyType").getAsString());
  }

  @Test
  void testTwoFluidReturnsTypedFullProfile() {
    JsonObject input = twoFluidInput();

    String result = PipelineRunner.run(input.toString());
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Two-fluid pipeline failed: " + result);

    JsonObject data = obj.getAsJsonObject("data");
    assertTrue(data.has("outletPressureBara"));
    assertTrue(data.has("averageLiquidHoldup"));
    assertTrue(data.has("dominantFlowRegime"));
    JsonObject profile = data.getAsJsonObject("profile");
    assertEquals(5, profile.getAsJsonArray("positionM").size());
    assertEquals(5, profile.getAsJsonArray("pressureBara").size());
    assertEquals(5, profile.getAsJsonArray("temperatureC").size());
    assertEquals(5, profile.getAsJsonArray("liquidHoldup").size());
  }

  @Test
  void testTwoFluidSummaryOmitsProfile() {
    JsonObject input = twoFluidInput();
    input.addProperty("detailLevel", "SUMMARY");

    String result = PipelineRunner.run(input.toString());
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Two-fluid pipeline failed: " + result);

    JsonObject data = obj.getAsJsonObject("data");
    assertTrue(data.has("outletPressureBara"));
    assertTrue(data.has("averageLiquidHoldup"));
    assertFalse(data.has("profile"));
  }

  @Test
  void testTwoFluidAcceptsKelvinProfileAndReportDetailAlias() {
    JsonObject input = twoFluidInput();
    JsonObject pipe = input.getAsJsonObject("pipe");
    pipe.remove("surfaceTemperatureProfile_C");
    pipe.add("surfaceTemperatureProfile_K",
        JsonParser.parseString("[283.15,282.15,281.15,280.15,279.15]").getAsJsonArray());
    input.addProperty("reportDetail", "MINIMUM");

    String result = PipelineRunner.run(input.toString());
    JsonObject data = JsonParser.parseString(result).getAsJsonObject().getAsJsonObject("data");
    assertTrue(data.has("outletPressureBara"));
    assertTrue(data.has("averageLiquidHoldup"));
    assertFalse(data.has("profile"));
    assertFalse(data.has("outletTemperatureC"));
  }

  @Test
  void testUnknownPipelineSolverIsRejected() {
    JsonObject input = twoFluidInput();
    input.addProperty("solver", "unknownSolver");

    JsonObject result = JsonParser.parseString(PipelineRunner.run(input.toString())).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertEquals("UNKNOWN_PIPELINE_SOLVER",
        result.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  /** The default solver must exchange heat like the direct class and agree with the two-fluid solver. */
  @Test
  void testBeggsBrillAppliesHeatTransferLikeDirectClassAndTwoFluid() {
    JsonObject input = longGasLine();
    addHeatTransfer(input, 5.0, 4.0);
    JsonObject reply = run(input);
    JsonObject data = reply.getAsJsonObject("data");
    double outletTemperature = data.get("outletTemperature_C").getAsDouble();

    PipeBeggsAndBrills direct = directLongGasLine(5.0, 4.0);
    assertEquals(direct.getOutletStream().getTemperature("C"), outletTemperature, 1.0e-6);
    assertEquals(direct.getOutletStream().getPressure("bara"), data.get("outletPressure_bara").getAsDouble(), 1.0e-6);

    input.addProperty("solver", "twoFluid");
    JsonObject twoFluid = run(input).getAsJsonObject("data");
    assertEquals(twoFluid.get("outletTemperatureC").getAsDouble(), outletTemperature, 1.0);
    // Hand calculation without expansion cooling: 4 + 36 exp(-UA/(m cp)) with cp = 2.5 kJ/(kg K) is about 8 C.
    assertEquals(8.0, outletTemperature, 1.0);

    assertFalse(reply.has("warnings"), "All settings are used: " + reply.get("warnings"));
    for (JsonObject solverData : new JsonObject[] {data, twoFluid}) {
      JsonObject thermal = solverData.getAsJsonObject("thermal");
      assertEquals("heatTransferToSurroundings", thermal.get("model").getAsString());
      assertEquals(5.0, thermal.get("heatTransferCoefficient_W_m2K").getAsDouble(), 0.0);
      assertEquals(4.0, thermal.get("surfaceTemperature_C").getAsDouble(), 1.0e-9);
    }
  }

  /** Top-level names, aliases and kelvin must give the same result as the documented nested keys. */
  @Test
  void testBeggsBrillHeatTransferAliasesAndKelvin() {
    JsonObject nested = longGasLine();
    addHeatTransfer(nested, 5.0, 4.0);
    JsonObject alias = longGasLine();
    alias.addProperty("uValue_W_m2K", 5.0);
    alias.addProperty("ambientTemperature_K", 277.15);
    assertEquals(outletTemperature(nested), outletTemperature(alias), 1.0e-9);
  }

  /** Without a coefficient the default solver is isothermal, and the reply says so. */
  @Test
  void testBeggsBrillWithoutHeatTransferReportsIsothermal() {
    JsonObject reply = run(longGasLine());
    JsonObject data = reply.getAsJsonObject("data");
    assertEquals(40.0, data.get("outletTemperature_C").getAsDouble(), 1.0e-9);
    assertEquals("isothermal", data.getAsJsonObject("thermal").get("model").getAsString());
    assertFalse(reply.has("warnings"));
    JsonArray temperature = data.getAsJsonObject("profile").getAsJsonArray("temperatureC");
    assertEquals(41, temperature.size());
    assertEquals(40.0, temperature.get(40).getAsDouble(), 1.0e-9);
  }

  /** A coefficient of zero is adiabatic, so expansion still cools the gas. */
  @Test
  void testBeggsBrillZeroCoefficientIsAdiabatic() {
    JsonObject input = longGasLine();
    addHeatTransfer(input, 0.0, 4.0);
    JsonObject data = run(input).getAsJsonObject("data");
    assertEquals("adiabatic", data.getAsJsonObject("thermal").get("model").getAsString());
    double outletTemperature = data.get("outletTemperature_C").getAsDouble();
    assertTrue(outletTemperature < 39.0 && outletTemperature > 36.0, "Expansion cooling only: " + outletTemperature);
  }

  /** Half a thermal boundary gives a warning with both solvers. */
  @Test
  void testIncompleteThermalBoundaryIsReported() {
    for (String solver : new String[] {"beggsBrill", "twoFluid"}) {
      JsonObject coefficientOnly = longGasLine();
      coefficientOnly.addProperty("solver", solver);
      coefficientOnly.getAsJsonObject("pipe").addProperty("heatTransferCoefficient_W_m2K", 5.0);
      assertWarning(run(coefficientOnly), "assumed to be at 15.0 C");

      JsonObject temperatureOnly = longGasLine();
      temperatureOnly.addProperty("solver", solver);
      temperatureOnly.getAsJsonObject("pipe").addProperty("surfaceTemperature_C", 4.0);
      assertWarning(run(temperatureOnly), "surface temperature has no effect");
    }
  }

  /** Every setting that the solver drops, known or misspelled, is named in the reply. */
  @Test
  void testIgnoredPipeSettingsAreNamed() {
    JsonObject input = longGasLine();
    JsonObject pipe = input.getAsJsonObject("pipe");
    pipe.add("heatTransferProfile_W_m2K", JsonParser.parseString("[5.0, 5.0]"));
    pipe.addProperty("heatTransferCoeficient", 5.0);
    pipe.addProperty("name", "Export line");
    pipe.add("angle_deg", JsonNull.INSTANCE);
    input.add("elevationProfile_m", JsonParser.parseString("[0.0, 10.0]"));
    JsonObject reply = run(input);
    assertEquals(3, reply.getAsJsonArray("warnings").size(), reply.get("warnings").toString());
    assertWarning(reply, "'heatTransferProfile_W_m2K' is ignored by solver beggsBrill. Use solver twoFluid");
    assertWarning(reply, "'heatTransferCoeficient' is ignored");
    assertWarning(reply, "'elevationProfile_m' is ignored");
    assertEquals("isothermal", reply.getAsJsonObject("data").getAsJsonObject("thermal").get("model").getAsString());
    assertEquals(3, reply.getAsJsonObject("provenance").getAsJsonArray("applicabilityWarnings").size());

    JsonObject twoFluid = twoFluidInput();
    twoFluid.getAsJsonObject("pipe").addProperty("angle_deg", 1.0);
    assertWarning(run(twoFluid), "'angle_deg' is ignored by solver twoFluid. Use solver beggsBrill");
  }

  /** Values without physical meaning are rejected for both solvers. */
  @Test
  void testUnphysicalThermalInputIsRejected() {
    for (String solver : new String[] {"beggsBrill", "twoFluid"}) {
      JsonObject negativeCoefficient = longGasLine();
      negativeCoefficient.addProperty("solver", solver);
      addHeatTransfer(negativeCoefficient, -5.0, 4.0);
      assertEquals("error", run(negativeCoefficient).get("status").getAsString());

      JsonObject belowAbsoluteZero = longGasLine();
      belowAbsoluteZero.addProperty("solver", solver);
      addHeatTransfer(belowAbsoluteZero, 5.0, -300.0);
      assertEquals("error", run(belowAbsoluteZero).get("status").getAsString());
    }
  }

  /** Both solvers return the common profile names, also for a two-phase line with an elevation change. */
  @Test
  void testBothSolversReturnCommonProfile() {
    JsonObject input = twoFluidInput();
    input.add("pipe",
        JsonParser.parseString("{\"length_m\":1000.0,\"diameter_m\":0.254,\"roughness_m\":4.6e-5,"
            + "\"numberOfIncrements\":10,\"elevation_m\":20.0,\"heatTransferCoefficient_W_m2K\":5.0,"
            + "\"surfaceTemperature_C\":4.0}"));
    JsonObject twoFluid = run(input).getAsJsonObject("data").getAsJsonObject("profile");
    input.addProperty("solver", "beggsBrill");
    JsonObject data = run(input).getAsJsonObject("data");
    JsonObject profile = data.getAsJsonObject("profile");
    for (String field : new String[] {"positionM", "elevationM", "pressureBara", "temperatureC", "liquidHoldup",
        "gasVelocityMS", "liquidVelocityMS", "flowRegime"}) {
      assertEquals(11, profile.getAsJsonArray(field).size(), field);
      assertEquals(10, twoFluid.getAsJsonArray(field).size(), field);
    }
    assertEquals(1000.0, last(profile, "positionM"), 1.0e-6);
    assertEquals(20.0, last(profile, "elevationM"), 1.0e-6);
    assertEquals(20.0, last(twoFluid, "elevationM"), 1.0e-6);
    assertEquals(data.get("outletPressure_bara").getAsDouble(), last(profile, "pressureBara"), 1.0e-6);
    assertEquals(data.get("outletTemperature_C").getAsDouble(), last(profile, "temperatureC"), 1.0e-6);
    double holdup = last(profile, "liquidHoldup");
    assertTrue(holdup > 0.0 && holdup < 1.0, "Two-phase holdup: " + holdup);
    assertTrue(last(profile, "gasVelocityMS") >= last(profile, "liquidVelocityMS"), "Gas is not slower than liquid");
  }

  /** The profile can be left out, and an unknown detail level is an error. */
  @Test
  void testBeggsBrillDetailLevel() {
    JsonObject input = longGasLine();
    input.addProperty("detailLevel", "SUMMARY");
    JsonObject data = run(input).getAsJsonObject("data");
    assertFalse(data.has("profile"));
    assertTrue(data.has("outletTemperature_C"));
    input.addProperty("detailLevel", "EVERYTHING");
    assertEquals("error", run(input).get("status").getAsString());
  }

  /**
   * Runs the runner and parses the reply.
   *
   * @param input runner input
   * @return parsed reply
   */
  private static JsonObject run(JsonObject input) {
    return JsonParser.parseString(PipelineRunner.run(input.toString())).getAsJsonObject();
  }

  /**
   * Returns the outlet temperature of a default-solver run.
   *
   * @param input runner input
   * @return outlet temperature in Celsius
   */
  private static double outletTemperature(JsonObject input) {
    return run(input).getAsJsonObject("data").get("outletTemperature_C").getAsDouble();
  }

  /**
   * Returns the last value of a profile field.
   *
   * @param profile profile object
   * @param field field name
   * @return last value
   */
  private static double last(JsonObject profile, String field) {
    JsonArray values = profile.getAsJsonArray(field);
    return values.get(values.size() - 1).getAsDouble();
  }

  /**
   * Checks that a successful reply holds a warning and has a lowered quality gate.
   *
   * @param reply runner reply
   * @param text expected part of one warning
   */
  private static void assertWarning(JsonObject reply, String text) {
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    assertTrue(reply.has("warnings"), "Expected a warning with: " + text);
    boolean found = false;
    for (JsonElement warning : reply.getAsJsonArray("warnings")) {
      found = found || warning.getAsString().contains(text);
    }
    assertTrue(found, text + " not in " + reply.get("warnings"));
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /**
   * Adds a uniform thermal boundary to the pipe.
   *
   * @param input runner input
   * @param coefficient overall heat transfer coefficient in W/(m2 K)
   * @param surfaceTemperatureC temperature of the surroundings in Celsius
   */
  private static void addHeatTransfer(JsonObject input, double coefficient, double surfaceTemperatureC) {
    JsonObject pipe = input.getAsJsonObject("pipe");
    pipe.addProperty("heatTransferCoefficient_W_m2K", coefficient);
    pipe.addProperty("surfaceTemperature_C", surfaceTemperatureC);
  }

  /**
   * Creates the invented 20 km gas line.
   *
   * @return runner input without heat transfer
   */
  private static JsonObject longGasLine() {
    return JsonParser
        .parseString("{\"model\":\"SRK\","
            + "\"components\":{\"methane\":0.90,\"ethane\":0.06,\"propane\":0.03,\"CO2\":0.01},"
            + "\"temperature_C\":40.0,\"pressure_bara\":90.0,\"flowRate\":{\"value\":50000.0,\"unit\":\"kg/hr\"},"
            + "\"pipe\":{\"length_m\":20000.0,\"diameter_m\":0.25,\"roughness_m\":4.5e-5,\"numberOfIncrements\":40}}")
        .getAsJsonObject();
  }

  /**
   * Runs the same line directly with the process equipment.
   *
   * @param coefficient overall heat transfer coefficient in W/(m2 K)
   * @param surfaceTemperatureC temperature of the surroundings in Celsius
   * @return solved pipe
   */
  private static PipeBeggsAndBrills directLongGasLine(double coefficient, double surfaceTemperatureC) {
    SystemInterface fluid = new SystemSrkEos(313.15, 90.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.06);
    fluid.addComponent("propane", 0.03);
    fluid.addComponent("CO2", 0.01);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", feed);
    pipe.setLength(20000.0);
    pipe.setDiameter(0.25);
    pipe.setPipeWallRoughness(4.5e-5);
    pipe.setNumberOfIncrements(40);
    pipe.setConstantSurfaceTemperature(surfaceTemperatureC, "C");
    pipe.setHeatTransferCoefficient(coefficient);
    pipe.run();
    return pipe;
  }

  private JsonObject twoFluidInput() {
    return JsonParser.parseString("{\"solver\":\"twoFluid\",\"model\":\"SRK\","
        + "\"components\":{\"methane\":0.90,\"ethane\":0.04,\"propane\":0.02,\"n-heptane\":0.04},"
        + "\"temperature_C\":40.0,\"pressure_bara\":80.0,"
        + "\"flowRate\":{\"value\":30000.0,\"unit\":\"kg/hr\"},\"pipe\":{"
        + "\"length_m\":1000.0,\"diameter_m\":0.254,\"roughness_m\":4.6e-5,"
        + "\"sectionLengths_m\":[100.0,150.0,200.0,250.0,300.0]," + "\"elevationProfile_m\":[0.0,-5.0,-10.0,-4.0,2.0],"
        + "\"heatTransferProfile_W_m2K\":[5.0,5.0,4.0,3.0,3.0],"
        + "\"surfaceTemperatureProfile_C\":[10.0,9.0,8.0,7.0,6.0]}}").getAsJsonObject();
  }

  /** NeqSim-Colab issue 1047: without thresholds nothing is assessed, and the reply says so instead of "no risk". */
  @Test
  void missingThresholdsAreNotAssessed() {
    JsonObject unset = solve(hydrateLine(WET_GAS, "FULL", ""));
    JsonObject data = unset.getAsJsonObject("data");
    for (String name : new String[] {"hydrateRiskSectionCount", "distanceToHydrateRiskM", "hasWaxRisk"}) {
      assertFalse(data.has(name) && !data.get(name).isJsonNull(), name + " must have no value: " + data.get(name));
    }
    assertFalse(data.get("hydrateRiskAssessed").getAsBoolean());
    assertFalse(data.get("waxRiskAssessed").getAsBoolean());
    assertTrue(hasWarning(unset, "Hydrate risk is not assessed"), unset.get("warnings").toString());
    assertTrue(hasWarning(unset, "Wax risk is not assessed"), unset.get("warnings").toString());
    assertEquals("warning", verdict(unset));
  }

  /** Crossed thresholds are counted from the reported temperatures. The hydraulic results do not change. */
  @Test
  void crossedThresholdsAreCounted() {
    JsonObject reply = solve(
        hydrateLine(WET_GAS, "FULL", ",\"hydrateFormationTemperature_C\":20.8,\"waxAppearanceTemperature_K\":303.15"));
    JsonObject data = reply.getAsJsonObject("data");
    JsonArray temperatures = data.getAsJsonObject("profile").getAsJsonArray("temperatureC");
    int colder = 0;
    double first = -1.0;
    for (int i = 0; i < temperatures.size(); i++) {
      if (temperatures.get(i).getAsDouble() < 20.8) {
        colder++;
        first = first < 0.0 ? data.getAsJsonObject("profile").getAsJsonArray("positionM").get(i).getAsDouble() : first;
      }
    }
    assertTrue(colder > 0 && colder < temperatures.size(), "sections below the threshold: " + colder);
    assertEquals(colder, data.get("hydrateRiskSectionCount").getAsInt());
    assertEquals(first, data.get("distanceToHydrateRiskM").getAsDouble(), 1.0e-9);
    assertTrue(data.get("hydrateRiskAssessed").getAsBoolean());
    assertEquals(20.8, data.get("hydrateFormationTemperatureC").getAsDouble(), 1.0e-9);
    assertTrue(data.get("hasWaxRisk").getAsBoolean());
    assertEquals(30.0, data.get("waxAppearanceTemperatureC").getAsDouble(), 1.0e-9);
    assertTrue(hasWarning(reply, "below the hydrate formation temperature of 20.8 C"), reply.toString());
    assertTrue(hasWarning(reply, "below the wax appearance temperature of 30.0 C"), reply.toString());
    assertFalse(hasWarning(reply, "not assessed"));
    assertFalse(hasWarning(reply, "ignored"));
    JsonObject reference = solve(hydrateLine(WET_GAS, "FULL", "")).getAsJsonObject("data");
    for (String name : new String[] {"outletPressureBara", "outletTemperatureC", "averageLiquidHoldup"}) {
      assertEquals(reference.get(name).getAsDouble(), data.get(name).getAsDouble(), 0.0, name);
    }
  }

  /** A line that stays warmer than both thresholds has an assessed zero and passes. */
  @Test
  void uncrossedThresholdsGiveNoRisk() {
    JsonObject reply = solve(
        hydrateLine(WET_GAS, "SUMMARY", ",\"hydrateFormationTemperature_C\":5.0,\"waxAppearanceTemperature_C\":5.0"));
    JsonObject data = reply.getAsJsonObject("data");
    assertTrue(data.get("hydrateRiskAssessed").getAsBoolean());
    assertEquals(0, data.get("hydrateRiskSectionCount").getAsInt());
    assertEquals(-1.0, data.get("distanceToHydrateRiskM").getAsDouble());
    assertTrue(data.get("waxRiskAssessed").getAsBoolean());
    assertFalse(data.get("hasWaxRisk").getAsBoolean());
    assertFalse(reply.has("warnings"), String.valueOf(reply.get("warnings")));
  }

  /** One threshold does not stand in for the other. */
  @Test
  void onlyTheMissingThresholdIsReported() {
    JsonObject reply = solve(hydrateLine(WET_GAS, "MINIMUM", ",\"hydrateFormationTemperature_C\":5.0"));
    assertFalse(hasWarning(reply, "Hydrate risk is not assessed"));
    assertTrue(hasWarning(reply, "Wax risk is not assessed"));
    assertFalse(reply.getAsJsonObject("data").has("waxRiskAssessed"), "MINIMUM has only the hydraulic results");
  }

  /** Dry, light gas can form neither hydrate nor wax, so there is no warning, but still no claim of an assessment. */
  @Test
  void dryLightGasGivesNoWarning() {
    JsonObject reply = solve(hydrateLine(DRY_GAS, "SUMMARY", ""));
    assertFalse(reply.has("warnings"), String.valueOf(reply.get("warnings")));
    assertFalse(reply.getAsJsonObject("data").get("hydrateRiskAssessed").getAsBoolean());
    assertFalse(reply.getAsJsonObject("data").has("hydrateRiskSectionCount"));
  }

  /** A value in the wrong unit would silently give no risk, or risk everywhere. */
  @Test
  void impossibleThresholdsAreRefused() {
    for (String wrong : new String[] {"\"hydrateFormationTemperature_K\":20.8",
        "\"hydrateFormationTemperature_C\":293.95", "\"hydrateFormationTemperature_C\":\"NaN\"",
        "\"waxAppearanceTemperature_C\":-300.0", "\"waxAppearanceTemperature_K\":\"Infinity\""}) {
      JsonObject reply = solve(hydrateLine(WET_GAS, "SUMMARY", "," + wrong));
      assertEquals("error", reply.get("status").getAsString(), wrong);
      assertTrue(reply.toString().contains(wrong.substring(1, wrong.indexOf(':') - 1)), reply.toString());
    }
  }

  /** The correlation has no such check, so it names both settings and the solver that uses them. */
  @Test
  void beggsBrillNamesTheIgnoredThresholds() {
    JsonObject reply = solve(
        hydrateLine(WET_GAS, "SUMMARY", ",\"hydrateFormationTemperature_C\":20.8").replace("twoFluid", "beggsBrill"));
    assertTrue(hasWarning(reply, "'hydrateFormationTemperature_C' is ignored by solver beggsBrill"), reply.toString());
  }

  /** The flowsheet route gives the same distinction, and accepts the threshold as a property. */
  @Test
  void flowsheetPipeGivesTheSameAnswer() {
    String process = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":333.15,\"pressure\":110.0,\"mixingRule\":\"classic\","
        + "\"components\":{\"methane\":0.98,\"water\":0.02}},\"process\":[{\"type\":\"Stream\",\"name\":\"feed\","
        + "\"properties\":{\"flowRate\":[20000,\"kg/hr\"]}},{\"type\":\"TwoFluidPipe\",\"name\":\"line\","
        + "\"inlet\":\"feed\",\"properties\":{\"length\":12000,\"diameter\":0.3,\"numberOfSections\":20,"
        + "\"heatTransferCoefficient\":3.0,\"surfaceTemperature\":[5.0,\"C\"]THRESHOLD}}]}";
    String without = ProcessRunner.run(process.replace("THRESHOLD", ""));
    assertTrue(without.contains("\"hydrateRiskAssessed\": false"), without);
    assertFalse(without.contains("hydrateRiskSectionCount"), without);
    String with = ProcessRunner.run(process.replace("THRESHOLD", ",\"hydrateFormationTemperature\":[20.8,\"C\"]"));
    assertTrue(with.contains("\"hydrateRiskAssessed\": true"), with);
    assertTrue(with.contains("hydrateRiskSectionCount"), with);
  }

  /** Clients find the settings in the published schema. */
  @Test
  void schemaHasTheThresholds() {
    JsonObject pipe = JsonParser.parseString(SchemaCatalog.pipelineInputSchema()).getAsJsonObject()
        .getAsJsonObject("properties").getAsJsonObject("pipe").getAsJsonObject("properties");
    for (String name : new String[] {"hydrateFormationTemperature_C", "hydrateFormationTemperature_K",
        "waxAppearanceTemperature_C", "waxAppearanceTemperature_K"}) {
      assertTrue(pipe.has(name), name);
    }
  }

  /**
   * Builds the 12 km line of the issue.
   *
   * @param components component map as JSON
   * @param detail detail level of the reply
   * @param settings further pipe settings, starting with a comma
   * @return pipeline input
   */
  private static String hydrateLine(String components, String detail, String settings) {
    return "{\"components\":" + components + ",\"model\":\"SRK\",\"temperature_C\":60.0,\"pressure_bara\":110.0,"
        + "\"flowRate\":{\"value\":20000,\"unit\":\"kg/hr\"},\"solver\":\"twoFluid\",\"detailLevel\":\"" + detail
        + "\",\"pipe\":{\"diameter_m\":0.3,\"length_m\":12000,\"roughness_m\":4.5e-05,"
        + "\"heatTransferCoefficient_W_m2K\":3.0,\"surfaceTemperature_C\":5.0,\"elevation_m\":0,"
        + "\"numberOfIncrements\":60" + settings + "}}";
  }

  /**
   * Searches the warnings of a reply.
   *
   * @param reply reply of the runner
   * @param text text to find
   * @return true when one warning contains the text
   */
  private static boolean hasWarning(JsonObject reply, String text) {
    if (reply.has("warnings")) {
      for (JsonElement warning : reply.getAsJsonArray("warnings")) {
        if (warning.getAsString().contains(text)) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Reads the verdict of the quality gate.
   *
   * @param reply reply of the runner
   * @return verdict, or an empty text without a gate
   */
  private static String verdict(JsonObject reply) {
    return reply.has("qualityGate") ? reply.getAsJsonObject("qualityGate").get("verdict").getAsString() : "";
  }
}
