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
   * Exercise both inverse hydraulics and read back cP, Bg, water and saturation values.
   *
   * @throws Exception on IO failure
   */
  @Test
  void roundTrip() throws Exception {
    String request = new String(
        java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/test/resources/reservoir/metric-coupling.json")),
        java.nio.charset.StandardCharsets.UTF_8);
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
    assertEquals(202.74, neqsim.process.fielddevelopment.reservoir.VfpDeckReader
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
    String forecast = java.nio.file.Files
        .readString(java.nio.file.Paths.get("src/test/resources/reservoir/forecast.json"));
    JsonObject result = JsonParser.parseString(ReservoirRunner.run(forecast)).getAsJsonObject();
    JsonObject first = result.getAsJsonArray("years").get(0).getAsJsonObject();
    JsonObject last = result.getAsJsonArray("years").get(1).getAsJsonObject();
    assertEquals("feasible", first.get("status").getAsString());
    assertEquals(60, first.get("arrival_bara").getAsDouble(), 0.05);
    assertEquals("infeasible", last.get("status").getAsString());
    assertTrue(last.get("pressureMargin_bar").getAsDouble() < 0);
    String subsea = java.nio.file.Files.readString(java.nio.file.Paths.get("src/test/resources/reservoir/subsea.json"));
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
    String request = java.nio.file.Files
        .readString(java.nio.file.Paths.get("src/test/resources/reservoir/shutdown.json"));
    JsonObject result = JsonParser.parseString(neqsim.mcp.runners.FlowAssuranceRunner.run(request)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    assertEquals(0, data.getAsJsonObject("waxCrossing").get("time_s").getAsDouble());
    assertEquals(5, data.getAsJsonArray("history").size());
    JsonObject end = data.getAsJsonArray("history").get(4).getAsJsonObject();
    assertEquals("restart", end.get("stage").getAsString());
    assertEquals(0.4, end.get("time_s").getAsDouble(), 1e-8);
  }
}
