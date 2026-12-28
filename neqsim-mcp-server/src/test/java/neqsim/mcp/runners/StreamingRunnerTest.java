package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Contract tests for {@link StreamingRunner}.
 *
 * @author Even Solbraa
 * @version 1.1
 */
class StreamingRunnerTest {

  private JsonObject run(String json) {
    return JsonParser.parseString(StreamingRunner.run(json)).getAsJsonObject();
  }

  private String errorCode(JsonObject response) {
    JsonArray errors = response.getAsJsonArray("errors");
    return errors.get(0).getAsJsonObject().get("code").getAsString();
  }

  @Test
  void testListOperationsReportsBounds() {
    JsonObject result = run("{\"action\": \"list\"}");
    assertTrue(result.has("operations"), result.toString());
    JsonObject limits = result.getAsJsonObject("requestLimits");
    assertEquals(StreamingRunner.MAX_SWEEP_POINTS, limits.get("maxSweepPoints").getAsInt());
    assertEquals(StreamingRunner.MAX_DYNAMIC_STEPS, limits.get("maxDynamicSteps").getAsInt());
    assertEquals(StreamingRunner.MAX_MONTE_CARLO_ITERATIONS, limits.get("maxMonteCarloIterations").getAsInt());
    assertEquals(StreamingRunner.MAX_RESULTS_PER_POLL, limits.get("maxResultsPerPoll").getAsInt());
  }

  @Test
  void testPollAndCancelNonexistentOperation() {
    JsonObject poll = run("{\"action\": \"poll\", \"operationId\": \"nonexistent-id\"," + " \"lastIndex\": 0}");
    assertEquals("error", poll.get("status").getAsString());
    assertEquals("NOT_FOUND", errorCode(poll));

    JsonObject cancel = run("{\"action\": \"cancel\", \"operationId\": \"nonexistent-id\"}");
    assertEquals("error", cancel.get("status").getAsString());
    assertEquals("NOT_FOUND", errorCode(cancel));
  }

  @Test
  void testNullMalformedAndUnknownInputFailClosed() {
    assertEquals("STREAMING_ERROR", errorCode(run(null)));
    assertEquals("STREAMING_ERROR", errorCode(run("{")));
    assertEquals("UNKNOWN_ACTION", errorCode(run("{\"action\": \"deleteEverything\"}")));
  }

  @Test
  void testSweepRequiresBoundedPointsAndComposition() {
    JsonObject missing = run("{\"action\": \"startSweep\", \"points\": 2}");
    assertEquals("MISSING_COMPONENTS", errorCode(missing));

    String prefix = "{\"action\":\"startSweep\",\"components\":{\"methane\":1.0},";
    assertEquals("INVALID_POINTS", errorCode(run(prefix + "\"points\":0}")));
    assertEquals("INVALID_POINTS",
        errorCode(run(prefix + "\"points\":" + (StreamingRunner.MAX_SWEEP_POINTS + 1) + "}")));
  }

  @Test
  void testSweepRejectsAmbiguousVariableUnitAndRange() {
    String prefix = "{\"action\":\"startSweep\",\"components\":{\"methane\":1.0},";
    assertEquals("INVALID_SWEEP_VARIABLE", errorCode(run(prefix + "\"sweepVariable\":\"enthalpy\",\"points\":2}")));
    assertEquals("INVALID_UNIT",
        errorCode(run(prefix + "\"sweepVariable\":\"temperature\",\"unit\":\"rankine\"," + "\"points\":2}")));
    assertEquals("INVALID_RANGE", errorCode(
        run(prefix + "\"sweepVariable\":\"pressure\",\"unit\":\"bara\"," + "\"from\":0,\"to\":10,\"points\":2}")));
  }

  private void assertUnknownField(String request, String field, String allowedField) {
    JsonObject result = run(request);
    // Cancel only if the old implementation admitted the malformed operation.
    if (result.has("operationId")) {
      run("{\"action\":\"cancel\",\"operationId\":\"" + result.get("operationId").getAsString() + "\"}");
    }
    assertEquals("error", result.get("status").getAsString(), result.toString());
    assertEquals("UNKNOWN_FIELD", errorCode(result));
    assertTrue(result.toString().contains("'" + field + "'"), result.toString());
    assertTrue(result.toString().contains("Allowed fields:"), result.toString());
    assertTrue(result.toString().contains(allowedField), result.toString());
    assertFalse(result.has("operationId"), result.toString());
  }

  @Test
  void testSweepRejectsUnrecognisedStateFields() {
    String prefix = "{\"action\":\"startSweep\",\"components\":{\"methane\":0.85,\"ethane\":0.10,"
        + "\"propane\":0.05},\"from\":260,\"to\":340,\"points\":5,";
    assertUnknownField(prefix + "\"pressure_bara\":60,\"temperature_K\":300}", "pressure_bara", "fixedPressure");
    assertUnknownField(prefix + "\"temperature_K\":300}", "temperature_K", "fixedTemperature");
  }

  @Test
  void testBothSweepAliasesRejectMisspelledVariableBeforeUnitValidation() {
    for (String action : new String[] {"startSweep", "startParametricSweep"}) {
      for (String unit : new String[] {"C", "bara"}) {
        assertUnknownField("{\"action\":\"" + action + "\",\"components\":{\"methane\":1},"
            + "\"sweepVariabel\":\"pressure\",\"from\":10,\"to\":90,\"points\":5,\"unit\":\"" + unit
            + "\",\"fixedPressure\":60}", "sweepVariabel", "sweepVariable");
      }
    }
  }

  @Test
  void testOtherStreamingStartsRejectUnknownFields() {
    assertUnknownField(
        "{\"action\":\"startMonteCarlo\",\"components\":{\"methane\":1}," + "\"iterations\":1,\"pressureMen\":60}",
        "pressureMen", "pressureMean");
    for (String action : new String[] {"startDynamic", "startDynamicStreaming"}) {
      assertUnknownField("{\"action\":\"" + action + "\",\"processJson\":{},\"totalTime\":2," + "\"timeStepp\":1}",
          "timeStepp", "timeStep");
    }
  }

  @Test
  void testDocumentedTemperatureSweepEchoesConditionsAndMatchesDirectFlashes() throws InterruptedException {
    JsonObject started = run("{\"action\":\"startSweep\",\"components\":{\"methane\":0.85,"
        + "\"ethane\":0.10,\"propane\":0.05},\"sweepVariable\":\"temperature\",\"from\":260,"
        + "\"to\":340,\"points\":5,\"unit\":\"K\",\"fixedPressure\":60,\"fixedPressureUnit\":\"bara\"}");
    assertEquals("success", started.get("status").getAsString(), started.toString());
    assertEquals("temperature", started.get("sweepVariable").getAsString());
    assertEquals("K", started.get("sweepUnit").getAsString());
    assertEquals(260.0, started.get("from").getAsDouble());
    assertEquals(340.0, started.get("to").getAsDouble());
    assertEquals(60.0, started.get("fixedPressure_bara").getAsDouble());
    assertFalse(started.has("fixedTemperature_K"));
    String operationId = started.get("operationId").getAsString();
    JsonObject poll = null;
    for (int attempt = 0; attempt < 200; attempt++) {
      poll = run("{\"action\":\"poll\",\"operationId\":\"" + operationId + "\",\"lastIndex\":0}");
      if ("completed".equals(poll.get("operationStatus").getAsString())) {
        break;
      }
      Thread.sleep(25L);
    }
    assertNotNull(poll);
    assertEquals("completed", poll.get("operationStatus").getAsString(), poll.toString());
    JsonArray rows = poll.getAsJsonArray("newResults");
    assertEquals(5, rows.size());
    for (int i = 0; i < rows.size(); i++) {
      JsonObject row = rows.get(i).getAsJsonObject();
      double temperature = 260.0 + 20.0 * i;
      assertEquals(temperature, row.get("temperature_K").getAsDouble(), 1e-10);
      assertEquals(60.0, row.get("pressure_bara").getAsDouble(), 1e-10);
      SystemSrkEos fluid = new SystemSrkEos(temperature, 60.0);
      fluid.addComponent("methane", 0.85);
      fluid.addComponent("ethane", 0.10);
      fluid.addComponent("propane", 0.05);
      fluid.setMixingRule(2);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.initProperties();
      assertEquals(fluid.getDensity("kg/m3"), row.get("density_kg_m3").getAsDouble(), 1e-8);
      assertEquals(fluid.getZ(), row.get("compressibilityZ").getAsDouble(), 1e-10);
    }
  }

  @Test
  void testPressureSweepEchoesConvertedFixedTemperatureAndLegacyDefaults() {
    JsonObject pressure = run("{\"action\":\"startParametricSweep\",\"components\":{\"methane\":1},"
        + "\"sweepVariable\":\"pressure\",\"from\":10,\"to\":20,\"points\":1,\"unit\":\"bara\","
        + "\"fixedTemperature\":25,\"fixedTemperatureUnit\":\"C\"}");
    assertEquals("success", pressure.get("status").getAsString(), pressure.toString());
    assertEquals("pressure", pressure.get("sweepVariable").getAsString());
    assertEquals(298.15, pressure.get("fixedTemperature_K").getAsDouble(), 1e-10);
    assertFalse(pressure.has("fixedPressure_bara"));
    run("{\"action\":\"cancel\",\"operationId\":\"" + pressure.get("operationId").getAsString() + "\"}");
    JsonObject defaults = run("{\"action\":\"startSweep\",\"components\":{\"methane\":1},\"points\":1}");
    assertEquals("C", defaults.get("sweepUnit").getAsString());
    assertEquals(1.0, defaults.get("fixedPressure_bara").getAsDouble());
    run("{\"action\":\"cancel\",\"operationId\":\"" + defaults.get("operationId").getAsString() + "\"}");
  }

  @Test
  void testMonteCarloRequiresBoundedFiniteDistribution() {
    String prefix = "{\"action\":\"startMonteCarlo\",\"components\":{\"methane\":1.0},";
    assertEquals("INVALID_ITERATIONS", errorCode(run(prefix + "\"iterations\":0}")));
    assertEquals("INVALID_ITERATIONS",
        errorCode(run(prefix + "\"iterations\":" + (StreamingRunner.MAX_MONTE_CARLO_ITERATIONS + 1) + "}")));
    assertEquals("INVALID_DISTRIBUTION", errorCode(run(prefix + "\"iterations\":1,\"temperatureStd\":-1}")));
  }

  @Test
  void testDynamicRequiresProcessAndBoundedTiming() {
    assertEquals("MISSING_PROCESS", errorCode(run("{\"action\":\"startDynamic\"}")));
    String prefix = "{\"action\":\"startDynamic\",\"processJson\":{},";
    assertEquals("INVALID_TIME_RANGE", errorCode(run(prefix + "\"totalTime\":1,\"timeStep\":0}")));
    assertEquals("INVALID_STEP_COUNT",
        errorCode(run(prefix + "\"totalTime\":" + (StreamingRunner.MAX_DYNAMIC_STEPS + 1) + ",\"timeStep\":1}")));
  }

  @Test
  void testNegativePollCursorFailsClosed() {
    JsonObject started = run("{\"action\":\"startSweep\",\"components\":{\"methane\":1.0},"
        + "\"sweepVariable\":\"temperature\",\"from\":20,\"to\":20,\"points\":1}");
    assertEquals("success", started.get("status").getAsString(), started.toString());
    assertEquals("started", started.get("operationStatus").getAsString(), started.toString());
    String operationId = started.get("operationId").getAsString();
    JsonObject poll = run("{\"action\":\"poll\",\"operationId\":\"" + operationId + "\",\"lastIndex\":-1}");
    assertEquals("INVALID_CURSOR", errorCode(poll));
    run("{\"action\":\"cancel\",\"operationId\":\"" + operationId + "\"}");
  }

  @Test
  void testBoundedSweepLifecycleAndPollMetadata() throws InterruptedException {
    JsonObject started = run("{\"action\":\"startSweep\",\"components\":{\"methane\":1.0},"
        + "\"sweepVariable\":\"temperature\",\"from\":20,\"to\":21,\"points\":2}");
    assertEquals("success", started.get("status").getAsString(), started.toString());
    assertEquals("started", started.get("operationStatus").getAsString(), started.toString());
    String operationId = started.get("operationId").getAsString();

    JsonObject poll = null;
    for (int attempt = 0; attempt < 200; attempt++) {
      poll = run("{\"action\":\"poll\",\"operationId\":\"" + operationId + "\",\"lastIndex\":0}");
      if ("completed".equals(poll.get("operationStatus").getAsString())) {
        break;
      }
      Thread.sleep(25L);
    }

    assertNotNull(poll);
    assertEquals("success", poll.get("status").getAsString(), poll.toString());
    assertEquals("completed", poll.get("operationStatus").getAsString(), poll.toString());
    assertEquals(2, poll.get("completedSteps").getAsInt());
    assertEquals(2, poll.get("totalResultCount").getAsInt());
    assertEquals(StreamingRunner.MAX_RESULTS_PER_POLL, poll.get("maxResultsPerPoll").getAsInt());
    assertFalse(poll.get("hasMoreResults").getAsBoolean());

    JsonObject cancelledAfterCompletion = run("{\"action\":\"cancel\",\"operationId\":\"" + operationId + "\"}");
    assertEquals("completed", cancelledAfterCompletion.get("operationStatus").getAsString(),
        "Cancellation must not overwrite a terminal outcome");
  }
}
