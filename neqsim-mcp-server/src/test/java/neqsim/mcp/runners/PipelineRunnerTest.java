package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.catalog.InputFieldCheck;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TimeIntegrator;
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

  /** A line that is too high for its inlet pressure has all inputs, so the advice must name the pressure. */
  @Test
  void waterHammerRemediationNamesTheStaticHead() {
    JsonObject input = JsonParser.parseString(ExampleCatalog.waterHammerValveClosure()).getAsJsonObject();
    input.getAsJsonObject("pipe").addProperty("elevation_m", 2000.0);

    JsonObject reply = JsonParser.parseString(WaterHammerRunner.run(input.toString())).getAsJsonObject();

    assertEquals("error", reply.get("status").getAsString());
    String remediation = reply.get("remediation").getAsString();
    assertTrue(remediation.contains("static head"), remediation);
    assertTrue(remediation.contains("Raise the inlet pressure"), remediation);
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

  /**
   * Tests for a rate change over time in runPipeline, from EvenSol/NeqSim-Colab#1053. All lines are invented.
   */
  @Nested
  class RateChange {
    /** The example in neqsim-mcp-server/docs/API_REFERENCE.md. */
    private static final String DOCUMENTED_REQUEST = """
        {
          "solver": "twoFluid",
          "model": "SRK",
          "components": {"methane": 0.85, "propane": 0.07, "n-heptane": 0.08},
          "temperature_C": 60.0,
          "pressure_bara": 110.0,
          "pipe": {
            "diameter_m": 0.30,
            "length_m": 2400.0,
            "roughness_m": 4.5e-5,
            "numberOfSections": 8,
            "cellFaceElevationProfile_m": [0, 7, 10, 7, 0, -7, -10, -7, 0]
          },
          "transient": {
            "duration_s": 900,
            "timeStep_s": 1.0,
            "sampleInterval_s": 30,
            "boundarySchedule": [
              {"time_s": 0, "massFlow_kg_h": 125000},
              {"time_s": 300, "massFlow_kg_h": 125000},
              {"time_s": 600, "massFlow_kg_h": 175000}
            ],
            "outletPressure_bara": 98
          }
        }""";

    /**
     * A 1 km gas line that goes from 125 to 175 t/h in one step after 60 s, as in the comment on the issue.
     *
     * @return request
     */
    private static JsonObject gasLine() {
      return parse("{'solver':'twoFluid','components':{'methane':0.92,'ethane':0.08},'temperature_C':30,"
          + "'pressure_bara':110,'flowRate':{'value':125000,'unit':'kg/hr'},"
          + "'pipe':{'length_m':1000,'diameter_m':0.30,'numberOfSections':10},"
          + "'transient':{'duration_s':120,'timeStep_s':1,'sampleInterval_s':30,'outletPressure_bara':98,"
          + "'boundarySchedule':[{'time_s':0,'massFlow_kg_h':125000},{'time_s':60,'massFlow_kg_h':125000},"
          + "{'time_s':60,'massFlow_kg_h':175000}]}}");
    }

    private static JsonObject parse(String json) {
      return JsonParser.parseString(json).getAsJsonObject();
    }

    private static JsonObject solve(JsonObject request) {
      return parse(PipelineRunner.run(request.toString()));
    }

    private static JsonObject settings(JsonObject request) {
      return request.getAsJsonObject("transient");
    }

    private static JsonObject transientResult(JsonObject reply) {
      assertEquals("success", reply.get("status").getAsString(), reply.toString());
      return reply.getAsJsonObject("data").getAsJsonObject("transient");
    }

    private static double[] series(JsonObject result, String name) {
      JsonArray values = result.getAsJsonObject("timeSeries").getAsJsonArray(name);
      double[] numbers = new double[values.size()];
      for (int i = 0; i < numbers.length; i++) {
        numbers[i] = values.get(i).getAsDouble();
      }
      return numbers;
    }

    private static String verdict(JsonObject reply) {
      return reply.has("qualityGate") ? reply.getAsJsonObject("qualityGate").get("verdict").getAsString() : "passed";
    }

    private static void assertRefused(JsonObject request, String text) {
      JsonObject reply = solve(request);
      assertEquals("error", reply.get("status").getAsString(), text);
      assertTrue(reply.toString().contains(text), text + " is not in " + reply);
      assertTrue(reply.toString().contains("INPUT_ERROR"), reply.toString());
    }

    /** Before, the field was ignored and the steady state at 125 t/h came back as a success. */
    @Test
    void rateChangeRunsAndEndsInTheNewSteadyState() {
      JsonObject reply = solve(gasLine());
      JsonObject result = transientResult(reply);
      assertEquals("passed", verdict(reply), reply.toString());
      assertTrue(result.get("completed").getAsBoolean());
      assertEquals(120.0, reply.getAsJsonObject("data").get("simulationTimeSeconds").getAsDouble(), 1.0e-6);

      double[] times = series(result, "time_s");
      assertEquals(5, times.length);
      assertEquals(30.0, times[1], 1.0e-9);
      double[] inlet = series(result, "inletMassFlow_kg_h");
      assertEquals(125000.0, inlet[2], 1.0);
      assertEquals(175000.0, inlet[3], 1.0);
      assertEquals(175000.0, series(result, "outletGasMassFlow_kg_h")[4], 100.0);
      assertTrue(result.getAsJsonObject("peakOutletLiquid").get("meshCheck").getAsString().contains("mesh"));

      // Independent end point: the steady solve at the new rate and the same outlet pressure.
      SystemSrkEos fluid = new SystemSrkEos(303.15, 110.0);
      fluid.addComponent("methane", 0.92);
      fluid.addComponent("ethane", 0.08);
      fluid.setMixingRule("classic");
      Stream feed = new Stream("feed", fluid);
      feed.setFlowRate(175000.0, "kg/hr");
      feed.run();
      TwoFluidPipe steady = new TwoFluidPipe("steady", feed);
      steady.setLength(1000.0);
      steady.setDiameter(0.30);
      steady.setNumberOfSections(10);
      steady.setOutletPressure(98.0, "bara");
      steady.run();
      assertEquals(steady.getInletPressure(), series(result, "inletPressure_bara")[4], 0.10);
    }

    /** The JSON route is the Java route: the same numerics, step by step. */
    @Test
    void agreesWithTheJavaApi() {
      JsonObject request = parse(DOCUMENTED_REQUEST);
      settings(request).addProperty("duration_s", 60);
      settings(request).addProperty("sampleInterval_s", 20);
      settings(request).add("boundarySchedule",
          JsonParser.parseString("[{'time_s':0,'massFlow_kg_h':125000},{'time_s':0,'massFlow_kg_h':150000}]"));
      JsonObject result = transientResult(solve(request));

      SystemSrkEos fluid = new SystemSrkEos(333.15, 110.0);
      fluid.addComponent("methane", 0.85);
      fluid.addComponent("propane", 0.07);
      fluid.addComponent("n-heptane", 0.08);
      fluid.setMixingRule("classic");
      fluid.setMultiPhaseCheck(true);
      Stream feed = new Stream("feed", fluid);
      feed.setFlowRate(125000.0, "kg/hr");
      feed.run();
      TwoFluidPipe pipe = new TwoFluidPipe("pipe", feed);
      pipe.setLength(2400.0);
      pipe.setDiameter(0.30);
      pipe.setRoughness(4.5e-5);
      pipe.setNumberOfSections(8);
      pipe.setCellFaceElevationProfile(new double[] {0, 7, 10, 7, 0, -7, -10, -7, 0});
      pipe.setOutletPressure(98.0, "bara");
      pipe.setAllowOutletPhaseBackflow(false);
      pipe.setEnableCoupledPressureMomentum(true);
      pipe.setEnableInterfacialPressure(true);
      pipe.setTimeIntegrationMethod(TimeIntegrator.Method.EULER);
      pipe.setEnableAdaptiveTimestepping(true);
      pipe.run();
      pipe.setInletBoundaryCondition(TwoFluidPipe.BoundaryCondition.CONSTANT_FLOW);
      pipe.setInletMassFlow(150000.0, "kg/hr");
      double outletOil = 0.0;
      for (int second = 1; second <= 60; second++) {
        pipe.runTransient(1.0, UUID.randomUUID());
        outletOil += second > 40 ? pipe.getLastMassBalanceReport().getOutletMassKg(Phase.OIL) : 0.0;
      }
      double expected = outletOil / 20.0 * 3600.0;
      assertEquals(expected, series(result, "outletOilMassFlow_kg_h")[3], 1.0e-5 * expected);
      assertEquals(pipe.getInletPressure(), series(result, "inletPressure_bara")[3], 1.0e-4);
      assertEquals(pipe.getLiquidInventory("m3"), series(result, "liquidInventory_m3")[3], 1.0e-4);
    }

    /** The documented request, with a clean run and a closed mass balance that is calculated here from the reply. */
    @Test
    void documentedRequestPassesTheChecks() {
      JsonObject reply = solve(parse(DOCUMENTED_REQUEST));
      JsonObject result = transientResult(reply);
      JsonObject checks = result.getAsJsonObject("checks");
      assertFalse(checks.get("outletBackflowClamped").getAsBoolean(), reply.toString());
      assertFalse(checks.get("pressureCorrectionLimited").getAsBoolean());
      assertEquals(0, checks.get("rejectedPressureSubsteps").getAsInt());
      assertEquals(0, checks.get("rejectedVelocitySubsteps").getAsInt());
      assertTrue(checks.get("relativeMassResidual").getAsDouble() < 1.0e-9);
      assertEquals(98.0, reply.getAsJsonObject("data").get("outletPressureBara").getAsDouble(), 1.0e-6);

      double[] inlet = series(result, "inletMassFlow_kg_h");
      double fed = 0.0;
      for (int i = 1; i < inlet.length; i++) {
        fed += inlet[i] * 30.0 / 3600.0;
      }
      // 300 s at 125, a ramp with the mean 150 and 300 s at 175 t/h.
      assertEquals((125000.0 + 150000.0 + 175000.0) * 300.0 / 3600.0, fed, 0.1);
      assertEquals(8, result.getAsJsonArray("position_m").size());
      assertEquals(2, result.getAsJsonArray("profiles").size());
      assertTrue(reply.getAsJsonObject("provenance").getAsJsonArray("limitations").toString().contains("mesh"));
    }

    @Test
    void profilesFollowTheirIntervalAndDetailLevel() {
      JsonObject request = gasLine();
      request.addProperty("detailLevel", "SUMMARY");
      assertFalse(transientResult(solve(request)).has("profiles"));

      settings(request).addProperty("profileInterval_s", 50);
      JsonArray profiles = transientResult(solve(request)).getAsJsonArray("profiles");
      assertEquals(4, profiles.size());
      assertEquals(50.0, profiles.get(1).getAsJsonObject().get("time_s").getAsDouble(), 1.0e-9);
      assertEquals(120.0, profiles.get(3).getAsJsonObject().get("time_s").getAsDouble(), 1.0e-9);
      assertEquals(10, profiles.get(3).getAsJsonObject().getAsJsonArray("liquidHoldup").size());
    }

    /** The last step is shorter when the duration is not a multiple of the step. */
    @Test
    void lastStepEndsAtTheDuration() {
      JsonObject request = gasLine();
      settings(request).addProperty("duration_s", 10.5);
      settings(request).addProperty("sampleInterval_s", 4);
      settings(request).remove("outletPressure_bara");
      JsonObject reply = solve(request);
      JsonObject result = transientResult(reply);
      double[] times = series(result, "time_s");
      assertEquals(4, times.length);
      assertEquals(10.5, times[3], 1.0e-9);
      // Without a given outlet pressure the line keeps the outlet pressure of its steady state, below the 110 bara
      // feed.
      double[] pressures = series(result, "inletPressure_bara");
      assertEquals(110.0, pressures[0], 0.1);
      assertEquals(pressures[0], pressures[3], 0.1);
      assertTrue(result.get("outletPressure_bara").getAsDouble() < 110.0);
      assertTrue(reply.get("warnings").toString().contains("are not reached"), reply.toString());
    }

    /**
     * The mean rate keeps the scheduled mass, also when a step holds a whole ramp, a jump or the end of the schedule.
     */
    @Test
    void meanFlowIsExactForAnyStep() {
      PipelineRateChange change = PipelineRateChange.read(parse("{'transient':{'duration_s':100,'boundarySchedule':["
          + "{'time_s':0,'massFlow_kg_h':100},{'time_s':10,'massFlow_kg_h':100},{'time_s':20,'massFlow_kg_h':200},"
          + "{'time_s':40,'massFlow_kg_h':200},{'time_s':40,'massFlow_kg_h':50}]}}"));
      assertEquals(100.0, change.meanFlow(0.0, 10.0), 1.0e-10);
      assertEquals(150.0, change.meanFlow(10.0, 20.0), 1.0e-10);
      assertEquals(105.0, change.meanFlow(10.0, 11.0), 1.0e-10);
      assertEquals(125.0, change.meanFlow(39.0, 41.0), 1.0e-10);
      assertEquals(50.0, change.meanFlow(60.0, 100.0), 1.0e-10);
      assertEquals((1000.0 + 1500.0 + 4000.0 + 3000.0) / 100.0, change.meanFlow(0.0, 100.0), 1.0e-10);
    }

    /**
     * The time limit ends the run with the finished part, a failed gate and no outlet stream for a next calculation.
     */
    @Test
    void timeLimitReturnsTheFinishedPart() {
      JsonObject request = gasLine();
      settings(request).addProperty("maxWallClockTime_s", 1.0e-6);
      AtomicInteger outlets = new AtomicInteger();
      JsonObject reply = parse(PipelineRunner.run(request.toString(), outlet -> outlets.incrementAndGet()));
      JsonObject result = transientResult(reply);
      assertFalse(result.get("completed").getAsBoolean());
      assertEquals(1.0, result.get("reachedTime_s").getAsDouble(), 1.0e-9);
      assertEquals(2, series(result, "time_s").length);
      assertTrue(result.get("stopReason").getAsString().contains("maxWallClockTime_s"));
      assertEquals("failed", verdict(reply));
      assertFalse(reply.getAsJsonObject("provenance").get("converged").getAsBoolean());
      assertEquals(0, outlets.get());

      parse(PipelineRunner.run(gasLine().toString(), outlet -> outlets.incrementAndGet()));
      assertEquals(1, outlets.get());
    }

    /** A solver that stops inside a step keeps the accepted substeps, and the balance covers them. */
    @Test
    void solverFailureReturnsTheAcceptedPart() {
      PipelineRateChange change = PipelineRateChange.read(gasLine());
      SystemSrkEos fluid = new SystemSrkEos(303.15, 110.0);
      fluid.addComponent("methane", 0.92);
      fluid.addComponent("ethane", 0.08);
      fluid.setMixingRule("classic");
      Stream feed = new Stream("feed", fluid);
      feed.setFlowRate(change.initialFlow(), "kg/hr");
      feed.run();
      TwoFluidPipe pipe = new TwoFluidPipe("pipe", feed);
      pipe.setLength(1000.0);
      pipe.setDiameter(0.30);
      pipe.setNumberOfSections(10);
      change.configure(pipe);
      pipe.run();
      pipe.setMaximumTransientSubsteps(3);
      change.run(pipe, System.currentTimeMillis());

      JsonObject result = change.results(pipe, true);
      double reached = result.get("reachedTime_s").getAsDouble();
      assertFalse(result.get("completed").getAsBoolean());
      assertTrue(reached > 0.0 && reached < 1.0, "reached " + reached);
      assertEquals(pipe.getSimulationTime(), reached, 1.0e-9);
      double[] times = series(result, "time_s");
      assertEquals(reached, times[times.length - 1], 1.0e-6);
      assertTrue(result.getAsJsonObject("checks").get("relativeMassResidual").getAsDouble() < 1.0e-9);
      assertTrue(change.failures(pipe).get(0).contains("The solver stopped"), change.failures(pipe).toString());
    }

    /** Without feed the liquid falls back at the outlet, where nothing is known about the fluid outside. */
    @Test
    void backflowAtTheOutletFailsTheGate() {
      JsonObject request = parse(DOCUMENTED_REQUEST);
      request.getAsJsonObject("pipe").add("cellFaceElevationProfile_m",
          JsonParser.parseString("[0, 40, 80, 120, 160, 200, 240, 280, 320]"));
      settings(request).add("boundarySchedule",
          JsonParser.parseString("[{'time_s':0,'massFlow_kg_h':125000},{'time_s':60,'massFlow_kg_h':0}]"));
      settings(request).addProperty("duration_s", 300);
      JsonObject reply = solve(request);
      JsonObject result = transientResult(reply);
      assertTrue(result.getAsJsonObject("checks").get("outletBackflowClamped").getAsBoolean(), reply.toString());
      assertEquals("failed", verdict(reply));
      assertTrue(reply.get("warnings").toString().contains("flow back into the outlet"));
    }

    /** In this cooled riser the steady holdup is too low for the transient equations, so the line fills first. */
    @Test
    void movementBeforeTheRateChangeIsReported() {
      JsonObject request = parse(DOCUMENTED_REQUEST);
      JsonObject riser = request.getAsJsonObject("pipe");
      riser.add("cellFaceElevationProfile_m", JsonParser.parseString("[0, -7, -10, -7, 0, 60, 120, 180, 240]"));
      riser.addProperty("heatTransferCoefficient_W_m2K", 30.0);
      riser.addProperty("surfaceTemperature_C", 5.0);
      settings(request).addProperty("duration_s", 120);
      settings(request).add("boundarySchedule",
          JsonParser.parseString("[{'time_s':0,'massFlow_kg_h':125000},{'time_s':100,'massFlow_kg_h':125000},"
              + "{'time_s':120,'massFlow_kg_h':130000}]"));
      JsonObject reply = solve(request);
      double drift = transientResult(reply).getAsJsonObject("checks").get("outletLiquidDriftBeforeChange_kg_h")
          .getAsDouble();
      assertTrue(Math.abs(drift) > 0.05 * 125000.0, "drift " + drift);
      assertTrue(reply.get("warnings").toString().contains("The line moved before the rate changed"), reply.toString());
    }

    @Test
    void otherSolverAndWrongPlaceAreRefused() {
      JsonObject request = gasLine();
      request.remove("solver");
      assertRefused(request, "beggsBrill has no transient");

      request = gasLine();
      request.getAsJsonObject("pipe").add("transient", request.remove("transient"));
      assertRefused(request, "transient is inside pipe");

      request = gasLine();
      request.add("transient", JsonNull.INSTANCE);
      JsonObject steady = solve(request);
      assertEquals("success", steady.get("status").getAsString());
      assertFalse(steady.getAsJsonObject("data").has("transient"));
    }

    @Test
    void wrongSettingsAreRefused() {
      String[][] cases = {{"duration_s", "null", "transient.duration_s must be a finite number"},
          {"duration_s", "0", "duration_s must be above zero"}, {"duration_s", "'long'", "duration_s must be a finite"},
          {"duration_s", "1e9", "more than 1000000 steps"}, {"timeStep_s", "-1", "timeStep_s must be above zero"},
          {"timeStep_s", "500", "can not be longer than duration_s"},
          {"sampleInterval_s", "1.5", "must be a multiple of timeStep_s"},
          {"sampleInterval_s", "0.2", "must be a multiple of timeStep_s"},
          {"profileInterval_s", "0", "profileInterval_s must be above zero"},
          {"outletPressure_bara", "-5", "outletPressure_bara must be above zero"},
          {"maxWallClockTime_s", "0", "maxWallClockTime_s must be above zero"},
          {"outletPresure_bara", "98", "outletPresure_bara is not a known field"},
          {"boundarySchedule", "null", "boundarySchedule must be a JSON list"},
          {"boundarySchedule", "{}", "boundarySchedule must be a JSON list"},
          {"boundarySchedule", "[]", "at least one point"}, {"boundarySchedule", "[5]", "[0] must be a JSON object"},
          {"boundarySchedule", "[{'time_s':0}]", "massFlow_kg_h must be a finite number"},
          {"boundarySchedule", "[{'time_s':0,'massFlow_kg_s':5}]", "massFlow_kg_s is not a known field"},
          {"boundarySchedule", "[{'time_s':5,'massFlow_kg_h':125000}]", "must be 0"},
          {"boundarySchedule", "[{'time_s':0,'massFlow_kg_h':0}]", "must be above zero"},
          {"boundarySchedule", "[{'time_s':0,'massFlow_kg_h':125000},{'time_s':9,'massFlow_kg_h':-1}]", "be negative"},
          {"boundarySchedule",
              "[{'time_s':0,'massFlow_kg_h':125000},{'time_s':9,'massFlow_kg_h':1},"
                  + "{'time_s':8,'massFlow_kg_h':1}]",
              "before the point above"},
          {"boundarySchedule", "[{'time_s':0,'massFlow_kg_h':120000}]", "the schedule starts at 120000 kg/h"}};
      for (String[] wrong : cases) {
        JsonObject request = gasLine();
        settings(request).add(wrong[0], JsonParser.parseString(wrong[1]));
        assertRefused(request, wrong[2]);
      }
      JsonObject request = gasLine();
      request.addProperty("transient", 60);
      assertRefused(request, "transient must be a JSON object");
    }

    /** The elevations at the section ends also work for a steady state. */
    @Test
    void faceElevationsAreUsedAndChecked() {
      JsonObject request = parse(DOCUMENTED_REQUEST);
      request.remove("transient");
      request.add("flowRate", parse("{'value':125000,'unit':'kg/hr'}"));
      JsonObject reply = solve(request);
      JsonArray elevations = reply.getAsJsonObject("data").getAsJsonObject("profile").getAsJsonArray("elevationM");
      assertEquals(3.5, elevations.get(0).getAsDouble(), 1.0e-9);
      assertEquals(-3.5, elevations.get(7).getAsDouble(), 1.0e-9);

      JsonObject pipe = request.getAsJsonObject("pipe");
      pipe.addProperty("elevation_m", 10.0);
      assertTrue(solve(request).toString().contains("Give cellFaceElevationProfile_m alone"));
      pipe.remove("elevation_m");
      pipe.add("cellFaceElevationProfile_m", JsonParser.parseString("[0, 1, 2]"));
      assertTrue(solve(request).toString().contains("cellFaceElevationProfile_m must contain 9 values"));
    }

    @Test
    void schemaKnowsEveryField() {
      JsonObject fields = parse(SchemaCatalog.pipelineInputSchema()).getAsJsonObject("properties");
      assertTrue(fields.getAsJsonObject("pipe").getAsJsonObject("properties").has("cellFaceElevationProfile_m"));
      JsonObject change = fields.getAsJsonObject("transient").getAsJsonObject("properties");
      for (String name : new String[] {"duration_s", "timeStep_s", "sampleInterval_s", "profileInterval_s",
          "boundarySchedule", "outletPressure_bara", "maxWallClockTime_s"}) {
        assertTrue(change.has(name), name);
      }
      assertEquals(7, change.size());
      String reply = InputFieldCheck.addWarnings("run_pipeline", DOCUMENTED_REQUEST, "{\"status\":\"success\"}");
      assertFalse(reply.contains("warnings"), reply);
    }
  }

  /**
   * Tests for severe slugging in runPipeline, from EvenSol/NeqSim-Colab#1088. The dimensions are those of a laboratory
   * riser. The oil is n-hexadecane, so the results are not a comparison with its measurements.
   */
  @Nested
  class SevereSlugging {
    /** The example in neqsim-mcp-server/docs/API_REFERENCE.md. */
    private static final String DOCUMENTED_REQUEST = """
        {
          "solver": "twoFluid",
          "model": "SRK",
          "components": {"nitrogen": 0.022, "nC16": 0.978},
          "temperature_C": 25.0,
          "pressure_bara": 1.8,
          "flowRate": {"value": 7000, "unit": "kg/hr"},
          "pipe": {
            "diameter_m": 0.0762,
            "roughness_m": 1.5e-6,
            "sectionLengths_m": [2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5],
            "cellFaceElevationProfile_m": [0, -0.125, -0.25, -0.375, -0.5, -0.625, -0.75, -0.875, -1,
              1.5, 4, 6.5, 9, 11.5, 14]
          },
          "severeSlugging": {
            "upstreamGasVolume_m3": 0.08,
            "outletPressure_bara": 1.01325,
            "duration_s": 600,
            "warmUp_s": 60
          }
        }""";

    private static JsonObject request() {
      return JsonParser.parseString(DOCUMENTED_REQUEST).getAsJsonObject();
    }

    private static JsonObject settings(JsonObject request) {
      return request.getAsJsonObject("severeSlugging");
    }

    private static JsonObject solve(JsonObject request) {
      return JsonParser.parseString(PipelineRunner.run(request.toString())).getAsJsonObject();
    }

    private static JsonObject result(JsonObject reply) {
      assertEquals("success", reply.get("status").getAsString(), reply.toString());
      return reply.getAsJsonObject("data").getAsJsonObject("severeSlugging");
    }

    private static double number(JsonObject object, String name) {
      return object.get(name).getAsDouble();
    }

    private static void assertRefused(JsonObject request, String text) {
      JsonObject reply = solve(request);
      assertEquals("error", reply.get("status").getAsString(), text);
      assertTrue(reply.toString().contains("INPUT_ERROR"), reply.toString());
      assertTrue(reply.toString().contains(text), text + " is not in " + reply);
    }

    /** The riser fills and blows out again and again, and all mass is accounted for. */
    @Test
    void documentedRequestCyclesAndConservesMass() {
      JsonObject request = request();
      request.getAsJsonObject("pipe").addProperty("waxAppearanceTemperature_C", 0.0);
      JsonObject reply = solve(request);
      JsonObject result = result(reply);
      assertFalse(reply.has("qualityGate") && !"passed".equals(verdict(reply)), reply.get("warnings") + "");
      assertTrue(result.get("completed").getAsBoolean());

      JsonObject cycles = result.getAsJsonObject("cycles");
      assertTrue(cycles.get("repeatedUnloading").getAsBoolean(), cycles.toString());
      assertTrue(number(cycles, "completedCycles") >= 5);
      assertTrue(number(cycles, "swingToRiserHead") > 0.5, cycles.toString());
      assertTrue(number(cycles, "minimumOutletLiquid_kg_h") < 0.1 * 7000.0);
      assertTrue(number(cycles, "maximumOutletLiquid_kg_h") > 2.0 * 7000.0);

      // Recalculated here from the reply: feed = outflow + change in the line + change in the gas space.
      JsonObject balance = result.getAsJsonObject("massBalance");
      double explained = number(balance, "upstreamGasChange_kg");
      for (String phase : new String[] {"gas", "oil", "water"}) {
        JsonObject masses = balance.getAsJsonObject(phase);
        explained += number(masses, "outlet_kg") + number(masses, "final_kg") - number(masses, "initial_kg");
      }
      assertEquals(7000.0 / 6.0, explained, 1.0e-6);
      assertTrue(number(balance, "largestRelativeResidual") < 1.0e-9);

      // The samples hold the whole outflow, although they are much longer than a solver step.
      JsonArray oil = result.getAsJsonObject("timeSeries").getAsJsonArray("outletOilMassFlow_kg_h");
      assertEquals(200, oil.size());
      double produced = 0.0;
      for (JsonElement sample : oil) {
        produced += sample.getAsDouble() * 3.0 / 3600.0;
      }
      assertEquals(number(balance.getAsJsonObject("oil"), "outlet_kg"), produced, 1.0e-2);
      assertFalse(result.has("profiles"));
      assertTrue(reply.getAsJsonObject("provenance").getAsJsonArray("limitations").toString().contains("mesh"));
    }

    /** A level run from the riser top to the choke is left out of the screening, and the reply says so. */
    @Test
    void screeningTellsWhichTopsidePipingIsLeftOut() {
      JsonObject request = request();
      settings(request).addProperty("duration_s", 120);
      assertFalse(result(solve(request)).getAsJsonObject("screening").has("topsideSectionsLeftOut"));

      JsonObject pipe = request.getAsJsonObject("pipe");
      pipe.getAsJsonArray("sectionLengths_m").add(2.5);
      pipe.getAsJsonArray("cellFaceElevationProfile_m").add(14);
      JsonObject screening = result(solve(request)).getAsJsonObject("screening");
      assertTrue(screening.get("applicable").getAsBoolean(), screening.toString());
      assertEquals(1, screening.get("risingLimbs").getAsInt());
      assertEquals(15.0, number(screening, "netRiserHeight_m"), 1.0e-9);
      assertEquals(1, screening.get("topsideSectionsLeftOut").getAsInt());
      assertEquals(2.5, number(screening, "topsideLengthLeftOut_m"), 1.0e-9);
    }

    /** One long call of the Java API gives the same cycle as the short calls of the JSON route. */
    @Test
    void agreesWithTheJavaApi() {
      JsonObject cycles = result(solve(request())).getAsJsonObject("cycles");

      SystemSrkEos fluid = new SystemSrkEos(298.15, 1.8);
      fluid.addComponent("nitrogen", 0.022);
      fluid.addComponent("nC16", 0.978);
      fluid.setMixingRule("classic");
      fluid.setMultiPhaseCheck(true);
      Stream feed = new Stream("feed", fluid);
      feed.setFlowRate(7000.0, "kg/hr");
      feed.run();
      TwoFluidPipe pipe = new TwoFluidPipe("pipe", feed);
      pipe.setLength(35.0);
      pipe.setDiameter(0.0762);
      pipe.setRoughness(1.5e-6);
      double[] lengths = new double[14];
      java.util.Arrays.fill(lengths, 2.5);
      pipe.setSectionLengths(lengths);
      pipe.setCellFaceElevationProfile(
          new double[] {0, -0.125, -0.25, -0.375, -0.5, -0.625, -0.75, -0.875, -1, 1.5, 4, 6.5, 9, 11.5, 14});
      pipe.setOutletPressure(1.01325, "bara");
      pipe.configureSevereSlugging(0.08);
      pipe.run();
      pipe.runTransient(600.0, UUID.randomUUID());
      TwoFluidPipe.SluggingCycleReport expected = pipe.analyzeSevereSlugging(60.0);

      double period = expected.inletPressure().getPeriodSeconds();
      double swing = expected.inletPressure().getMedianCyclePeakToPeak() / 1.0e5;
      assertEquals(period, number(cycles, "period_s"), 0.02 * period);
      assertEquals(swing, number(cycles, "medianPeakToPeakInletPressure_bar"), 0.02 * swing);
      assertEquals(expected.peakLiquidSurgeKg(), number(cycles, "peakLiquidSurge_kg"),
          0.05 * expected.peakLiquidSurgeKg());

      JsonArray averages = cycles.getAsJsonArray("peakOutletLiquidAverages");
      assertEquals(4, averages.size());
      double shorterWindow = number(cycles, "maximumOutletLiquid_kg_h");
      for (JsonElement element : averages) {
        JsonObject average = element.getAsJsonObject();
        double rate = number(average, "massFlow_kg_h");
        double javaRate = pipe.getSevereSluggingPeakLiquidRate(60.0, number(average, "window_s")) * 3600.0;
        assertEquals(javaRate, rate, 0.05 * javaRate);
        assertTrue(rate <= shorterWindow * (1.0 + 1.0e-9), averages.toString());
        shorterWindow = rate;
      }
    }

    /** An averaging time that is longer than the history after the warm-up is left out. */
    @Test
    void shortHistoryHasOnlyTheAveragesThatFit() {
      JsonObject request = request();
      settings(request).addProperty("duration_s", 67);
      settings(request).addProperty("warmUp_s", 60);
      JsonArray averages = result(solve(request)).getAsJsonObject("cycles").getAsJsonArray("peakOutletLiquidAverages");
      assertEquals(2, averages.size(), averages.toString());
      assertEquals(5.0, number(averages.get(1).getAsJsonObject(), "window_s"));
    }

    /** Without gas behind the liquid there is nothing to blow the riser out, and small waves are not called slugs. */
    @Test
    void lineWithoutUpstreamGasSettles() {
      JsonObject request = request();
      settings(request).addProperty("upstreamGasVolume_m3", 0);
      JsonObject cycles = result(solve(request)).getAsJsonObject("cycles");
      assertFalse(cycles.get("repeatedUnloading").getAsBoolean(), cycles.toString());
      assertEquals(0, cycles.get("liquidBlowouts").getAsInt());
      assertFalse(cycles.has("period_s"), cycles.toString());
      assertTrue(!cycles.has("swingToRiserHead") || number(cycles, "swingToRiserHead") < 0.05, cycles.toString());
    }

    /** The statistics come from the solver steps, so one long sample does not hide the cycle. */
    @Test
    void sampleIntervalDoesNotChangeTheCycle() {
      JsonObject request = request();
      double period = number(result(solve(request)).getAsJsonObject("cycles"), "period_s");
      settings(request).addProperty("sampleInterval_s", 1000);
      JsonObject result = result(solve(request));
      assertEquals(1, result.getAsJsonObject("timeSeries").getAsJsonArray("time_s").size());
      assertEquals(period, number(result.getAsJsonObject("cycles"), "period_s"), 1.0e-6 * period);
    }

    @Test
    void profilesAreAtTheirInterval() {
      JsonObject request = request();
      settings(request).addProperty("duration_s", 25);
      settings(request).addProperty("warmUp_s", 0);
      settings(request).addProperty("profileInterval_s", 10);
      JsonObject result = result(solve(request));
      JsonArray profiles = result.getAsJsonArray("profiles");
      double[] times = {0.0, 10.0, 20.0, 25.0};
      assertEquals(times.length, profiles.size());
      for (int i = 0; i < times.length; i++) {
        JsonObject profile = profiles.get(i).getAsJsonObject();
        assertEquals(times[i], number(profile, "time_s"), 1.0e-6);
        assertEquals(14, profile.getAsJsonArray("liquidHoldup").size());
        assertEquals(14, profile.getAsJsonArray("pressure_bara").size());
      }
      assertEquals(14, result.getAsJsonArray("position_m").size());
    }

    /** Two or fewer cycles are not enough to say that they repeat. */
    @Test
    void shortRunSaysThatTheCycleIsNotKnown() {
      JsonObject request = request();
      settings(request).addProperty("duration_s", 100);
      settings(request).addProperty("warmUp_s", 10);
      JsonObject reply = solve(request);
      assertFalse(result(reply).getAsJsonObject("cycles").get("repeatedUnloading").getAsBoolean());
      assertTrue(reply.get("warnings").toString().contains("Use a longer severeSlugging.duration_s"), reply + "");
      assertEquals("warning", verdict(reply));
    }

    /** The time limit gives the finished part, a failed gate and no invented statistics. */
    @Test
    void timeLimitReturnsTheFinishedPart() {
      JsonObject request = request();
      settings(request).addProperty("maxWallClockTime_s", 1.0e-6);
      JsonObject reply = solve(request);
      JsonObject result = result(reply);
      assertFalse(result.get("completed").getAsBoolean());
      assertEquals(3.0, number(result, "reachedTime_s"), 1.0e-9);
      assertTrue(result.get("stopReason").getAsString().contains("maxWallClockTime_s"));
      assertTrue(result.getAsJsonObject("cycles").has("notAvailable"));
      assertFalse(result.getAsJsonObject("cycles").has("period_s"));
      assertEquals("failed", verdict(reply));
      assertFalse(reply.getAsJsonObject("provenance").get("converged").getAsBoolean());
    }

    /** A solver that stops inside a call keeps the accepted steps, and the balance covers them. */
    @Test
    void solverFailureReturnsTheAcceptedPart() {
      PipelineSevereSlugging study = PipelineSevereSlugging.read(request());
      SystemSrkEos fluid = new SystemSrkEos(298.15, 1.8);
      fluid.addComponent("nitrogen", 0.022);
      fluid.addComponent("nC16", 0.978);
      fluid.setMixingRule("classic");
      Stream feed = new Stream("feed", fluid);
      feed.setFlowRate(7000.0, "kg/hr");
      study.prepareFeed(feed, true);
      TwoFluidPipe pipe = new TwoFluidPipe("pipe", feed);
      pipe.setLength(35.0);
      pipe.setDiameter(0.0762);
      pipe.setNumberOfSections(14);
      pipe.setCellFaceElevationProfile(
          new double[] {0, -0.125, -0.25, -0.375, -0.5, -0.625, -0.75, -0.875, -1, 1.5, 4, 6.5, 9, 11.5, 14});
      study.configure(pipe);
      pipe.run();
      pipe.setMaximumTransientSubsteps(3);
      study.run(pipe, System.currentTimeMillis());

      JsonObject result = study.results(pipe, true);
      double reached = number(result, "reachedTime_s");
      assertTrue(reached > 0.0 && reached < 3.0, "reached " + reached);
      assertEquals(pipe.getSimulationTime(), reached, 1.0e-9);
      assertTrue(number(result.getAsJsonObject("massBalance"), "largestRelativeResidual") < 1.0e-9);
      assertTrue(study.failures(pipe).get(0).contains("The solver stopped"), study.failures(pipe).toString());
    }

    /** The outlet at the end is one moment of the cycle, so no next calculation can start from it. */
    @Test
    void outletIsNotHandedToTheNextStep() {
      JsonObject request = request();
      settings(request).addProperty("duration_s", 10);
      settings(request).remove("warmUp_s");
      AtomicInteger outlets = new AtomicInteger();
      String reply = PipelineRunner.run(request.toString(), outlet -> outlets.incrementAndGet());
      assertTrue(result(JsonParser.parseString(reply).getAsJsonObject()).get("completed").getAsBoolean());
      assertEquals(0, outlets.get());
    }

    /** The gas amount is fixed at the feed pressure, so a feed pressure far from the line pressure is reported. */
    @Test
    void feedPressureFarFromTheLinePressureIsReported() {
      JsonObject request = request();
      request.add("components", JsonParser.parseString("{'methane':0.1,'propane':0.3,'nC16':0.6}"));
      settings(request).addProperty("duration_s", 10);
      settings(request).remove("warmUp_s");
      request.addProperty("pressure_bara", 4.0);
      JsonObject reply = solve(request);
      assertTrue(result(reply).get("completed").getAsBoolean());
      assertTrue(reply.get("warnings").toString().contains("keeps the phase split of the feed at 4 bara"), reply + "");
      assertFalse(solve(request()).toString().contains("keeps the phase split of the feed at"));
    }

    @Test
    void otherSolverWrongPlaceAndMixedStudiesAreRefused() {
      JsonObject request = request();
      request.remove("solver");
      assertRefused(request, "beggsBrill has no severeSlugging");

      request = request();
      request.getAsJsonObject("pipe").add("severeSlugging", request.remove("severeSlugging"));
      assertRefused(request, "severeSlugging is inside pipe");

      request = request();
      request.add("transient", JsonParser.parseString("{'duration_s':10}"));
      assertRefused(request, "can not be used in one request");
    }

    @Test
    void feedAndHeatTransferThatDoNotFitAreRefused() {
      JsonObject request = request();
      request.remove("flowRate");
      assertRefused(request, "needs a flowRate above zero");

      request = request();
      request.getAsJsonObject("flowRate").addProperty("value", 0);
      assertRefused(request, "needs a flowRate above zero");

      request = request();
      request.add("components", JsonParser.parseString("{'nitrogen':1.0}"));
      assertRefused(request, "The feed is not gas with liquid at 1.8 bara");

      request = request();
      request.add("components", JsonParser.parseString("{'nC16':1.0}"));
      assertRefused(request, "The feed is not gas with liquid");

      for (String name : new String[] {"heatTransferCoefficient_W_m2K", "uValue_W_m2K", "surfaceTemperature_C"}) {
        request = request();
        request.getAsJsonObject("pipe").addProperty(name, 5.0);
        assertRefused(request, "can not be used with severeSlugging");
      }
    }

    @Test
    void wrongSettingsAreRefused() {
      String[][] cases = {{"upstreamGasVolume_m3", null, "it is missing"},
          {"upstreamGasVolume_m3", "-1", "can not be negative"}, {"outletPressure_bara", null, "it is missing"},
          {"outletPressure_bara", "0", "must be above zero"}, {"duration_s", null, "it is missing"},
          {"duration_s", "-5", "must be above zero"}, {"duration_s", "'long'", "a finite number"},
          {"warmUp_s", "600", "must be between 0 and duration_s"},
          {"warmUp_s", "-1", "must be between 0 and duration_s"}, {"sampleInterval_s", "0", "must be above zero"},
          {"sampleInterval_s", "0.1", "more than 2000 samples"}, {"profileInterval_s", "0.1", "more than 2000 samples"},
          {"profileInterval_s", "1", "more than 200 profiles"}, {"maxWallClockTime_s", "0", "must be above zero"},
          {"duration_seconds", "600", "duration_seconds"}};
      for (String[] wrong : cases) {
        JsonObject request = request();
        settings(request).remove(wrong[0]);
        if (wrong[1] != null) {
          settings(request).add(wrong[0], JsonParser.parseString(wrong[1]));
        }
        assertRefused(request, wrong[2]);
      }
      JsonObject request = request();
      settings(request).addProperty("sampleInterval_s", 4);
      settings(request).addProperty("profileInterval_s", 10);
      assertRefused(request, "must be a multiple of sampleInterval_s");

      request = request();
      request.addProperty("severeSlugging", true);
      assertRefused(request, "severeSlugging");
    }

    /** The published schema knows every field that the runner reads. */
    @Test
    void schemaHasTheFields() {
      String checked = InputFieldCheck.addWarnings("run_pipeline", DOCUMENTED_REQUEST, "{\"status\":\"success\"}");
      assertFalse(checked.contains("severeSlugging"), checked);
      JsonObject schema = JsonParser.parseString(SchemaCatalog.pipelineInputSchema()).getAsJsonObject();
      JsonObject fields = schema.getAsJsonObject("properties").getAsJsonObject("severeSlugging")
          .getAsJsonObject("properties");
      assertEquals(7, fields.size());
      for (String name : settings(request()).keySet()) {
        assertTrue(fields.has(name), name);
      }
    }
  }
}
