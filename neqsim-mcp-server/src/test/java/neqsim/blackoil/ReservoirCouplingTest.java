package neqsim.blackoil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.blackoil.io.EclipseBlackOilImporter;
import neqsim.mcp.runners.ReservoirRunner;

/**
 * Reproduce the metric coupling include from the public JSON example.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ReservoirCouplingTest {
  /**
   * Read a reservoir request as UTF-8.
   *
   * @param name fixture file name
   * @return JSON request
   * @throws java.io.IOException if the fixture cannot be read
   */
  private static String fixture(String name) throws java.io.IOException {
    java.nio.file.Path path = java.nio.file.Paths.get("neqsim-process/src/test/resources/reservoir", name);
    return new String(java.nio.file.Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8);
  }

  /**
   * Exercise both inverse hydraulics and read back cP, Bg, water and saturation values.
   *
   * @throws Exception on IO failure
   */
  @Test
  void roundTrip() throws Exception {
    String request = fixture("metric-coupling.json");
    JsonObject result = JsonParser.parseString(ReservoirRunner.run(request)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    String deck = data.get("pvtInclude").getAsString();
    EclipseBlackOilImporter.Result parsed = EclipseBlackOilImporter.fromReader(new java.io.StringReader(deck));
    assertEquals(146.68, parsed.bubblePoint, 0.15);
    assertEquals(1.124, parsed.rho_g_sc, 0.01);
    assertEquals(0.011936, parsed.pvt.Bg(100), 1e-5);
    assertEquals(0.0005, parsed.pvt.mu_w(100), 1e-10);
    assertEquals(0.00014354, parsed.pvt.mu_o(100), 1e-6);
    assertTrue(parsed.pvt.Rs(100) > parsed.pvt.Rs(50));
    assertTrue(parsed.pvt.Bo(300) < parsed.pvt.Bo(200));
    JsonObject production = data.getAsJsonObject("producer");
    assertTrue(production.get("control").getAsString().contains("WCONPROD"));
    assertTrue(data.getAsJsonObject("injector").get("deck").getAsString().contains("VFPINJ"));
    // Gray lift curve with the tubing cooling linearly from 106 to 70 C
    assertEquals(210.04, neqsim.process.fielddevelopment.reservoir.VfpDeckReader
        .parse(production.get("deck").getAsString()).getBhp()[1][1][0][0][0], 0.1);
    assertEquals(0, production.get("failedFlowlineTrials").getAsInt());
  }

  /**
   * Verify the same delivery constraint with a declining reservoir and rising water cut.
   * 
   * @throws Exception when a fixture is missing
   */
  @Test
  void pressureLimitsAndHeatLoss() throws Exception {
    String forecast = fixture("forecast.json");
    JsonObject result = JsonParser.parseString(ReservoirRunner.run(forecast)).getAsJsonObject();
    JsonObject first = result.getAsJsonArray("years").get(0).getAsJsonObject();
    JsonObject last = result.getAsJsonArray("years").get(1).getAsJsonObject();
    assertEquals("feasible", first.get("status").getAsString());
    assertEquals(60, first.get("arrival_bara").getAsDouble(), 0.05);
    assertEquals("infeasible", last.get("status").getAsString());
    assertTrue(last.get("pressureMargin_bar").getAsDouble() < 0);
    JsonObject replay = JsonParser.parseString(forecast).getAsJsonObject();
    first.addProperty("oil_Sm3d", 0);
    replay.add("years", result.get("years"));
    JsonObject repeated = JsonParser.parseString(ReservoirRunner.run(replay.toString())).getAsJsonObject();
    JsonObject stopped = repeated.getAsJsonArray("years").get(0).getAsJsonObject();
    assertEquals("shut_in", stopped.get("status").getAsString());
    org.junit.jupiter.api.Assertions.assertFalse(stopped.has("arrival_bara"));
    org.junit.jupiter.api.Assertions.assertFalse(stopped.has("pressureMargin_bar"));
    String subsea = fixture("subsea.json");
    JsonObject line = JsonParser.parseString(ReservoirRunner.run(subsea)).getAsJsonObject().getAsJsonObject("data")
        .getAsJsonArray("lines").get(0).getAsJsonObject();
    assertTrue(line.get("outlet_C").getAsDouble() > 4);
    assertTrue(line.get("outlet_C").getAsDouble() < line.get("inlet_C").getAsDouble());
  }

  /**
   * Verify that inventory advances through restart, with a wax crossing at the initial state.
   * 
   * @throws Exception when a fixture is missing
   */
  @Test
  void transientHistory() throws Exception {
    String request = fixture("shutdown.json");
    JsonObject result = JsonParser.parseString(neqsim.mcp.runners.FlowAssuranceRunner.run(request)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    assertEquals(0, data.getAsJsonObject("waxCrossing").get("time_s").getAsDouble());
    assertEquals("default", data.getAsJsonObject("pipeWall").get("thicknessSource").getAsString());
    JsonObject thinWall = JsonParser.parseString(request).getAsJsonObject();
    thinWall.addProperty("wallThickness_m", 0.01);
    JsonObject thinData = JsonParser.parseString(neqsim.mcp.runners.FlowAssuranceRunner.run(thinWall.toString()))
        .getAsJsonObject().getAsJsonObject("data");
    assertEquals(0.01, thinData.getAsJsonObject("pipeWall").get("wallThickness_m").getAsDouble());
    assertEquals(5, data.getAsJsonArray("history").size());
    assertEquals(5, data.getAsJsonArray("sectionCrossings").size());
    JsonObject first = data.getAsJsonObject("waxCrossing");
    JsonObject section = data.getAsJsonArray("sectionCrossings").get(first.get("sectionIndex").getAsInt())
        .getAsJsonObject();
    assertEquals(0, section.get("waxTime_s").getAsDouble());
    assertEquals("flowing", section.get("waxStage").getAsString());
    JsonObject end = data.getAsJsonArray("history").get(4).getAsJsonObject();
    assertEquals("restart", end.get("stage").getAsString());
    double fraction = end.getAsJsonArray("sections").get(0).getAsJsonObject().get("liquidHoldup").getAsDouble();
    assertTrue(fraction >= 0 && fraction <= 1);
    assertEquals(0.4, end.get("time_s").getAsDouble(), 1e-8);
  }
}
