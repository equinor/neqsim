package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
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
    assertEquals(1, reply.getAsJsonArray("warnings").size());
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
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
}
