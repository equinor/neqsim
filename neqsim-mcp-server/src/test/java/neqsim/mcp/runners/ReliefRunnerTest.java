package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Contract tests for {@link ReliefRunner}.
 */
class ReliefRunnerTest {

  private static JsonObject run(String json) {
    return JsonParser.parseString(ReliefRunner.run(json)).getAsJsonObject();
  }

  private static void assertScreeningBoundary(JsonObject obj) {
    assertTrue(obj.get("screeningOnly").getAsBoolean());
    assertEquals(false, obj.get("standardConformanceClaimed").getAsBoolean());
    assertTrue(obj.get("advisoryBoundary").getAsString().contains("qualified pressure-relief"));
    assertTrue(obj.get("advisoryBoundary").getAsString().contains("not certification"));
  }

  @Test
  void testGasPSVContract() {
    JsonObject obj = run("{" + "\"case\":\"gas\"," + "\"massFlowRate_kg_s\":10.0," + "\"setPressure_bara\":20.0,"
        + "\"temperature_K\":350.0," + "\"molecularWeight_kg_mol\":0.020," + "\"compressibility\":0.95,"
        + "\"specificHeatRatio\":1.3" + "}");
    assertEquals("success", obj.get("status").getAsString());
    assertEquals("gas", obj.get("case").getAsString());
    JsonObject sizing = obj.getAsJsonObject("sizing");
    assertTrue(Double.isFinite(sizing.get("requiredArea_mm2").getAsDouble()));
    assertTrue(sizing.get("requiredArea_mm2").getAsDouble() > 0.0);
    assertTrue(sizing.get("selectedArea_mm2").getAsDouble() >= sizing.get("requiredArea_mm2").getAsDouble());
    assertTrue(sizing.has("recommendedOrifice"));
    assertScreeningBoundary(obj);
  }

  @Test
  void rejectsGasMolarMassInGramsPerMole() {
    JsonObject reply = run(gasBasis().replace("0.018", "18"));
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.get("message").getAsString().contains("molecularWeight_kg_mol"));
    assertTrue(reply.get("message").getAsString().contains("kg/mol"));
    assertFalse(reply.has("sizing"));
  }

  @ParameterizedTest
  @CsvSource({"molecularWeight_kg_mol, 0.5", "temperature_K, 25", "temperature_K, 1500", "compressibility, 0.02",
      "compressibility, 5", "specificHeatRatio, 3.5"})
  void unusualGasInputsLowerTheQualityGate(String field, double value) {
    JsonObject input = JsonParser.parseString(gasBasis()).getAsJsonObject();
    input.addProperty(field, value);
    JsonObject reply = run(input.toString());
    assertEquals("success", reply.get("status").getAsString());
    assertTrue(reply.has("warnings"), reply::toString);
    assertTrue(reply.getAsJsonArray("warnings").get(0).getAsString().contains(field));
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertScreeningBoundary(reply);
  }

  @Test
  void typicalGasInputKeepsNumericalSizing() {
    JsonObject reply = run(gasBasis());
    assertEquals("success", reply.get("status").getAsString());
    assertEquals(1048.9, reply.getAsJsonObject("sizing").get("requiredArea_mm2").getAsDouble(), 0.1);
    assertFalse(reply.has("warnings"));
  }

  @Test
  void twoPhaseTemperatureOutsideScreeningRangeRequestsReview() {
    JsonObject reply = run(boilingPropane("0.05", 1.5).replace("325.0", "25.0"));
    assertEquals("success", reply.get("status").getAsString());
    assertTrue(reply.has("warnings"), reply::toString);
    assertTrue(reply.getAsJsonArray("warnings").get(0).getAsString().contains("temperature_K"));
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  private static String gasBasis() {
    return """
        {"case":"gas","massFlowRate_kg_s":2,"setPressure_bara":10,"overpressureFraction":0.1,"temperature_K":300,
         "molecularWeight_kg_mol":0.018,"compressibility":1.0,"specificHeatRatio":1.3}
        """;
  }

  @Test
  void testLiquidPSVContract() {
    JsonObject obj = run("{" + "\"case\":\"liquid\"," + "\"volumeFlowRate_m3_s\":0.01,"
        + "\"liquidDensity_kg_m3\":850.0," + "\"setPressure_bara\":15.0" + "}");
    assertEquals("success", obj.get("status").getAsString());
    assertEquals("liquid", obj.get("case").getAsString());
    assertTrue(obj.getAsJsonObject("sizing").get("requiredArea_mm2").getAsDouble() > 0.0);
    assertScreeningBoundary(obj);
  }

  @Test
  void testTwoPhasePSVContract() {
    JsonObject obj = run("{" + "\"case\":\"twoPhase\"," + "\"massFlowRate_kg_s\":4.0," + "\"setPressure_bara\":12.0,"
        + "\"temperature_K\":330.0," + "\"gasMassFraction\":0.25," + "\"gasDensity_kg_m3\":12.0,"
        + "\"liquidDensity_kg_m3\":780.0," + "\"latentHeat_J_kg\":300000.0," + "\"liquidCp_J_kgK\":2200.0" + "}");
    assertEquals("success", obj.get("status").getAsString());
    assertEquals("twoPhase", obj.get("case").getAsString());
    assertTrue(obj.getAsJsonObject("sizing").get("requiredArea_mm2").getAsDouble() > 0.0);
    assertScreeningBoundary(obj);
  }

  /** The reply gives the right area and the values needed to check it by hand. */
  @Test
  void twoPhaseReplyShowsTheNozzleFlow() {
    JsonObject reply = run(boilingPropane("0.05", 1.5));
    assertEquals(6338.67, reply.getAsJsonObject("sizing").get("requiredArea_mm2").getAsDouble(), 0.01);
    JsonObject nozzle = reply.getAsJsonObject("nozzleFlow");
    assertEquals(3.5364, nozzle.get("omega").getAsDouble(), 1.0e-4);
    assertEquals(0.7557, nozzle.get("criticalPressureRatio").getAsDouble(), 1.0e-4);
    assertEquals(9280.11, nozzle.get("massFlux_kg_m2_s").getAsDouble(), 0.01);
    assertEquals("critical", nozzle.get("flowRegime").getAsString());

    JsonObject highBackPressure = run(boilingPropane("0.05", 16.0)).getAsJsonObject("nozzleFlow");
    assertEquals("subcritical", highBackPressure.get("flowRegime").getAsString());
    assertTrue(highBackPressure.get("throatPressureRatio").getAsDouble() > 0.7557);
  }

  /** Liquid at its boiling point (no gas at the inlet) is a valid case. A missing gas fraction is not. */
  @Test
  void twoPhaseAcceptsBoilingLiquidWithoutGas() {
    JsonObject reply = run(boilingPropane("0.0", 1.5));
    assertEquals("success", reply.get("status").getAsString());
    assertTrue(reply.getAsJsonObject("sizing").get("requiredArea_mm2").getAsDouble() > 5000.0);

    JsonObject missing = run(boilingPropane("0.0", 1.5).replace("gasMassFraction", "gasFraction"));
    assertEquals("error", missing.get("status").getAsString());
    assertTrue(missing.get("message").getAsString().contains("gasMassFraction"));
  }

  /**
   * Builds a two-phase case with propane, 50 kg/s and 16.5 bara set pressure.
   *
   * @param gasMassFraction gas mass fraction as JSON number
   * @param backPressureBara back pressure [bara]
   * @return JSON input
   */
  private static String boilingPropane(String gasMassFraction, double backPressureBara) {
    return "{\"case\":\"twoPhase\",\"massFlowRate_kg_s\":50.0,\"setPressure_bara\":16.5,"
        + "\"overpressureFraction\":0.10,\"temperature_K\":325.0,\"gasDensity_kg_m3\":40.0,"
        + "\"liquidDensity_kg_m3\":445.0,\"latentHeat_J_kg\":290000.0,\"liquidCp_J_kgK\":3000.0,"
        + "\"gasMassFraction\":" + gasMassFraction + ",\"backPressure_bara\":" + backPressureBara + "}";
  }

  @Test
  void testFireHeatInputContract() {
    JsonObject obj = run("{" + "\"case\":\"fireHeatInput\"," + "\"wettedArea_m2\":50.0," + "\"hasDrainage\":true,"
        + "\"hasFireFighting\":false" + "}");
    assertEquals("success", obj.get("status").getAsString());
    JsonObject q = obj.getAsJsonObject("fireHeatInput");
    assertTrue(q.get("heatInput_W").getAsDouble() > 0.0);
    assertTrue(q.get("heatInput_kW").getAsDouble() > 0.0);
    assertScreeningBoundary(obj);
  }

  @Test
  void testInvalidEngineeringInputsFailClosed() {
    assertEquals("error",
        run("{\"case\":\"gas\",\"massFlowRate_kg_s\":-1," + "\"setPressure_bara\":20,\"temperature_K\":350,"
            + "\"molecularWeight_kg_mol\":0.02}").get("status").getAsString());
    assertEquals("error",
        run("{\"case\":\"twoPhase\",\"massFlowRate_kg_s\":4,"
            + "\"setPressure_bara\":12,\"temperature_K\":330,\"gasMassFraction\":1.1,"
            + "\"gasDensity_kg_m3\":12,\"liquidDensity_kg_m3\":780,"
            + "\"latentHeat_J_kg\":300000,\"liquidCp_J_kgK\":2200}").get("status").getAsString());
    assertEquals("error",
        run("{\"case\":\"liquid\",\"volumeFlowRate_m3_s\":0.01,"
            + "\"liquidDensity_kg_m3\":850,\"setPressure_bara\":10,"
            + "\"backPressure_bara\":11,\"overpressureFraction\":0.1}").get("status").getAsString());
  }

  @Test
  void testMalformedUnknownAndOversizedInputsFailClosed() {
    assertEquals("error", run("{not-json").get("status").getAsString());
    assertEquals("error", run("{\"case\":\"plasma\"}").get("status").getAsString());
    assertEquals("error", run(null).get("status").getAsString());
    String oversized = "{\"case\":\"gas\",\"padding\":\""
        + new String(new char[ReliefRunner.MAX_INPUT_BYTES]).replace('\0', 'x') + "\"}";
    JsonObject result = run(oversized);
    assertEquals("error", result.get("status").getAsString());
    assertTrue(result.get("message").getAsString().contains("maximum size"));
    assertScreeningBoundary(result);
  }

  /**
   * Sizes a gas valve with 50 bara set pressure and 10% overpressure.
   *
   * @param extraFields JSON fields to add, starting with a comma
   * @return reply of the runner
   */
  private static JsonObject runGasWithBackPressure(String extraFields) {
    return run("{\"case\":\"gas\",\"massFlowRate_kg_s\":10,\"setPressure_bara\":50,\"overpressureFraction\":0.1,"
        + "\"temperature_K\":320,\"molecularWeight_kg_mol\":0.0185,\"compressibility\":0.88,"
        + "\"specificHeatRatio\":1.3" + extraFields + "}");
  }

  /** Expected area from a hand calculation with the isentropic nozzle equation (EvenSol/NeqSim-Colab#743). */
  @Test
  void highBackPressureGivesNozzleAreaAndWarning() {
    JsonObject reply = runGasWithBackPressure(",\"backPressure_bara\":40");
    assertEquals(1085.0, reply.getAsJsonObject("sizing").get("requiredArea_mm2").getAsDouble(), 3.0);
    assertEquals("subcritical", reply.getAsJsonObject("backPressure").get("flowRegime").getAsString());
    assertTrue(reply.getAsJsonArray("warnings").get(0).getAsString().contains("lose"));
    assertEquals(1, reply.getAsJsonArray("warnings").size());
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** Both the lift risk and the multiple-valve finding must reach the client. */
  @Test
  void highBackPressureWithParallelValves() {
    JsonObject reply = run("{\"case\":\"gas\",\"massFlowRate_kg_s\":1000,\"setPressure_bara\":50,"
        + "\"backPressure_bara\":40,\"temperature_K\":320,\"molecularWeight_kg_mol\":0.0185,"
        + "\"compressibility\":0.88,\"specificHeatRatio\":1.3}");
    assertTrue(reply.getAsJsonObject("sizing").get("numberOfValves").getAsInt() > 1);
    assertEquals(2, reply.getAsJsonArray("warnings").size(), reply::toString);
    assertTrue(reply.get("warnings").toString().contains("lose"));
  }

  @Test
  void lowOrConstantBackPressureGivesNoWarning() {
    JsonObject low = runGasWithBackPressure(",\"backPressure_bara\":3");
    assertEquals("critical", low.getAsJsonObject("backPressure").get("flowRegime").getAsString());
    assertEquals(false, low.has("warnings"));
    assertEquals(false, low.has("qualityGate"));
    assertEquals(false,
        runGasWithBackPressure(",\"backPressure_bara\":20,\"builtUpBackPressure_bar\":2").has("warnings"));
  }

  @Test
  void suppliedBellowsFactorIsUsedAndNamed() {
    JsonObject reply = runGasWithBackPressure(
        ",\"backPressure_bara\":25,\"balancedBellows\":true,\"bellowsBackPressureFactor\":0.8");
    assertEquals(0.8, reply.getAsJsonObject("correctionFactors").get("Kb_backPressureCorrection").getAsDouble(), 1e-9);
    assertTrue(reply.getAsJsonObject("backPressure").get("KbBasis").getAsString().contains("from the input"));
    assertEquals(false, reply.has("warnings"));
    assertTrue(runGasWithBackPressure(",\"backPressure_bara\":25,\"balancedBellows\":true").has("warnings"));
  }

  @Test
  void inconsistentBackPressureInputFailsClosed() {
    for (String fields : new String[] {",\"bellowsBackPressureFactor\":0.8",
        ",\"balancedBellows\":true,\"bellowsBackPressureFactor\":1.2", ",\"builtUpBackPressure_bar\":5",
        ",\"backPressure_bara\":10,\"builtUpBackPressure_bar\":-1"}) {
      assertEquals("error", runGasWithBackPressure(fields).get("status").getAsString(), fields);
    }
  }

  /**
   * Runs a lean gas case with default overpressure and back pressure.
   *
   * @param massFlow required relief rate [kg/s]
   * @param setPressure set pressure [bara]
   * @return tool reply
   */
  private static JsonObject runGas(double massFlow, double setPressure) {
    return run("{'case':'gas','massFlowRate_kg_s':" + massFlow + ",'setPressure_bara':" + setPressure
        + ",'temperature_K':350,'molecularWeight_kg_mol':0.020,'compressibility':0.95,'specificHeatRatio':1.3}");
  }

  /**
   * Checks that a reply shows a demand above one orifice in every place where a client can look.
   *
   * @param reply tool reply
   * @param arrangement expected number of valves and orifice, for example "3 x T"
   */
  private static void assertNeedsSeveralValves(JsonObject reply, String arrangement) {
    assertEquals("success", reply.get("status").getAsString());
    JsonObject sizing = reply.getAsJsonObject("sizing");
    assertFalse(sizing.get("singleOrificeAdequate").getAsBoolean());
    assertEquals(arrangement, sizing.get("valveArrangement").getAsString());
    assertTrue(arrangement.startsWith(sizing.get("numberOfValves").getAsInt() + " x "));
    assertTrue(sizing.get("massFlowCapacity_kg_s").getAsDouble() < sizing.get("requiredMassFlow_kg_s").getAsDouble());
    assertTrue(
        sizing.get("totalMassFlowCapacity_kg_s").getAsDouble() >= sizing.get("requiredMassFlow_kg_s").getAsDouble());
    assertTrue(reply.getAsJsonArray("warnings").get(0).getAsString().contains(arrangement));
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** One T orifice takes 70 of 200 kg/s, so the reply must not pass without a warning. */
  @Test
  void largeGasDemandGivesNumberOfValvesAndWarning() {
    JsonObject reply = runGas(200, 20);
    assertNeedsSeveralValves(reply, "3 x T");
    JsonObject sizing = reply.getAsJsonObject("sizing");
    assertEquals("T", sizing.get("recommendedOrifice").getAsString());
    assertEquals(70.5, sizing.get("massFlowCapacity_kg_s").getAsDouble(), 0.1);
    assertEquals(200.0, sizing.get("requiredMassFlow_kg_s").getAsDouble(), 1e-9);
  }

  /**
   * Kv, its Reynolds number and the selected orifice belong together, and a liquid that is too thick gives a warning.
   */
  @Test
  void viscousLiquidShowsBasisOfKv() {
    JsonObject reply = run("{'case':'liquid','volumeFlowRate_m3_s':0.012,'liquidDensity_kg_m3':900,"
        + "'setPressure_bara':10,'backPressure_bara':1.013,'viscosity_Pa_s':5}");
    JsonObject sizing = reply.getAsJsonObject("sizing");
    assertEquals("J", sizing.get("recommendedOrifice").getAsString());
    assertEquals(688.0, sizing.get("requiredArea_mm2").getAsDouble(), 0.5);
    JsonObject factors = reply.getAsJsonObject("correctionFactors");
    assertEquals(0.572, factors.get("Kv_viscosityCorrection").getAsDouble(), 1.0e-9);
    double diameter = Math.sqrt(4.0 * sizing.get("selectedArea_mm2").getAsDouble() * 1.0e-6 / Math.PI);
    assertEquals(4.0 * 0.012 * 900.0 / (Math.PI * diameter * 5.0), factors.get("Re_selectedOrifice").getAsDouble(),
        0.1);
    assertFalse(reply.has("warnings"));

    JsonObject tooThick = run("{'case':'liquid','volumeFlowRate_m3_s':0.0012,'liquidDensity_kg_m3':900,"
        + "'setPressure_bara':10,'viscosity_Pa_s':20}");
    assertTrue(tooThick.getAsJsonArray("warnings").get(0).getAsString().contains("too viscous"));
    assertEquals("warning", tooThick.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  @Test
  void largeLiquidDemandGivesNumberOfValvesAndWarning() {
    assertNeedsSeveralValves(
        run("{'case':'liquid','volumeFlowRate_m3_s':2,'liquidDensity_kg_m3':800,'setPressure_bara':10}"), "4 x T");
  }

  @Test
  void twoPhaseReplyHasOrificeAndNumberOfValves() {
    String input = "{'case':'twoPhase','massFlowRate_kg_s':%s,'setPressure_bara':12,'temperature_K':330,"
        + "'gasMassFraction':0.25,'gasDensity_kg_m3':12,'liquidDensity_kg_m3':780,'latentHeat_J_kg':300000,"
        + "'liquidCp_J_kgK':2200}";
    JsonObject small = run(String.format(input, "4.0"));
    JsonObject sizing = small.getAsJsonObject("sizing");
    assertTrue(sizing.get("selectedArea_in2").getAsDouble() >= sizing.get("requiredArea_in2").getAsDouble());
    assertTrue(sizing.get("singleOrificeAdequate").getAsBoolean());
    assertFalse(small.has("warnings"));
    JsonObject large = run(String.format(input, "600.0"));
    int valves = (int) Math.ceil(large.getAsJsonObject("sizing").get("requiredArea_in2").getAsDouble() / 26.0);
    assertNeedsSeveralValves(large, valves + " x T");
  }

  /** The capacity is that of the selected orifice, not the flow from the input. */
  @Test
  void adequateGasCaseReportsRealCapacityWithoutWarning() {
    JsonObject reply = runGas(13.9, 50);
    JsonObject sizing = reply.getAsJsonObject("sizing");
    assertEquals("L", sizing.get("recommendedOrifice").getAsString());
    assertEquals(19.4, sizing.get("massFlowCapacity_kg_s").getAsDouble(), 0.05);
    assertEquals(1, sizing.get("numberOfValves").getAsInt());
    assertFalse(reply.has("warnings"));
    assertFalse(reply.has("qualityGate"));
  }

  /** A flow in the wrong unit must fail and not give thousands of valves. */
  @Test
  void unrealisticDemandFails() {
    JsonObject reply = runGas(1e6, 20);
    assertEquals("error", reply.get("status").getAsString());
    assertTrue(reply.get("message").getAsString().contains("units"));
  }
}
