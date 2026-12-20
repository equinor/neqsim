package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests that a process which was not built as requested is reported as a failed run.
 *
 * <p>
 * The JSON builder downgrades unit-creation, wiring and property problems to warnings. The runner used to return
 * {@code success} with a passed quality gate for such a process, for example a pipe whose length was ignored and
 * therefore had no pressure drop.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ProcessRunnerBuildFailureTest {
  /** Fluid block shared by the cases. */
  private static final String FLUID = "'fluid':{'model':'SRK','temperature':333.15,'pressure':82.0,"
      + "'mixingRule':'classic','components':{'methane':0.6,'n-heptane':0.3,'water':0.1}}";

  /** Feed stream shared by the cases. */
  private static final String FEED = "{'type':'Stream','name':'feed','properties':{'flowRate':[180000.0,'kg/hr']}}";

  /**
   * Run a process with the shared fluid and feed and one more unit.
   *
   * @param fluid fluid block
   * @param unit JSON of the unit downstream of the feed
   * @return parsed runner response
   */
  private JsonObject run(String fluid, String unit) {
    String json = ("{" + fluid + ",'process':[" + FEED + "," + unit + "]}").replace('\'', '"');
    return JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
  }

  /**
   * Read the first error code of a failed response.
   *
   * @param response runner response
   * @return first error code
   */
  private String firstErrorCode(JsonObject response) {
    assertEquals("error", response.get("status").getAsString(), response.toString());
    assertEquals("failed", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    return response.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString();
  }

  /**
   * Read the outlet pressure of the pipe named FL from a successful response.
   *
   * @param response runner response
   * @return outlet pressure in bara
   */
  private double pipeOutletPressure(JsonObject response) {
    assertEquals("success", response.get("status").getAsString(), response.toString());
    return response.getAsJsonObject("report").getAsJsonObject("FL").get("outletPressure").getAsDouble();
  }

  /** Pipe geometry given with units must give the same result as plain numbers in metres. */
  @Test
  void pipeGeometryAcceptsValueUnitPairs() {
    double plain = pipeOutletPressure(run(FLUID, "{'type':'PipeBeggsAndBrills','name':'FL','inlet':'feed',"
        + "'properties':{'length':6000.0,'diameter':0.2032,'elevation':5.0,'pipeWallRoughness':4.6e-5}}"));
    double metres = pipeOutletPressure(run(FLUID,
        "{'type':'PipeBeggsAndBrills','name':'FL','inlet':'feed',"
            + "'properties':{'length':[6000.0,'m'],'diameter':[0.2032,'m'],'elevation':[5.0,'m'],"
            + "'pipeWallRoughness':[4.6e-5,'m']}}"));
    double mixedUnits = pipeOutletPressure(run(FLUID,
        "{'type':'PipeBeggsAndBrills','name':'FL','inlet':'feed',"
            + "'properties':{'length':[6.0,'km'],'diameter':[8.0,'inch'],'elevation':[500.0,'cm'],"
            + "'pipeWallRoughness':[0.046,'mm']}}"));

    assertTrue(plain < 82.0 - 1.0, "the pipe must have a pressure drop, outlet " + plain + " bara");
    assertEquals(plain, metres, 1.0e-9);
    assertEquals(plain, mixedUnits, 1.0e-6);
  }

  /** A unit that cannot be created, wired or configured must fail the run with a specific code. */
  @Test
  void reportsUnitsThatWereNotBuiltAsRequested() {
    assertEquals("UNIT_NOT_CREATED",
        firstErrorCode(run(FLUID, "{'type':'UnknownTestUnit','name':'FL','inlet':'feed'}")));
    assertEquals("INLET_NOT_WIRED",
        firstErrorCode(run(FLUID, "{'type':'LoopedPipeNetwork','name':'FL','inlet':'feed'}")));
    assertEquals("PROPERTY_NOT_APPLIED", firstErrorCode(run(FLUID, "{'type':'PipeBeggsAndBrills','name':'FL',"
        + "'inlet':'feed','properties':{'lenght':6000.0,'diameter':0.2032}}")));
    assertEquals("PROPERTY_NOT_APPLIED", firstErrorCode(run(FLUID, "{'type':'PipeBeggsAndBrills','name':'FL',"
        + "'inlet':'feed','properties':{'length':[6000.0,'bar'],'diameter':0.2032}}")));
  }

  /** A fraction/unit pair lacks the direction required for entrainment. */
  @Test
  void rejectsUnappliedEntrainment() {
    for (String value : new String[] {"[0.01,'mole']", "[{}]",
        "[{'value':0.01,'phaseFrom':'oil','phaseTo':'water'}]"}) {
      assertEquals("PROPERTY_NOT_APPLIED", firstErrorCode(run(FLUID,
          "{'type':'ThreePhaseSeparator','name':'HP'," + "'inlet':'feed','properties':{'entrainment':" + value + "}}")),
          value);
    }
  }

  /** Malformed geometry must fail before default dimensions can produce a plausible result. */
  @Test
  void rejectsMalformedGeometryValues() {
    for (String value : new String[] {"[]", "['m']", "[6000.0,'m',10.0]", "{}", "null"}) {
      JsonObject response = run(FLUID, "{'type':'PipeBeggsAndBrills','name':'FL','inlet':'feed',"
          + "'properties':{'length':" + value + ",'diameter':0.2032}}");
      assertEquals("PROPERTY_NOT_APPLIED", firstErrorCode(response), value);
    }
  }

  /** A bad unit property has the same diagnostic in a single system, a named area and the typed Java API. */
  @Test
  void rejectsIncompleteAreasAndTypedResults() {
    String invalid = ("{" + FLUID + ",'process':[" + FEED + ",{'type':'Separator','name':'sep','inlet':'feed',"
        + "'properties':{'unknownProperty':1}}]}").replace((char) 39, '"');
    String areas = "{\"areas\":{\"separation\":" + invalid + "}}";
    for (String input : new String[] {invalid, areas}) {
      assertEquals("PROPERTY_NOT_APPLIED",
          firstErrorCode(JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject()));
      assertEquals("PROPERTY_NOT_APPLIED", ProcessRunner.runTyped(input).getErrors().get(0).getCode());
    }
  }

  /** A declared cross-area link must connect before a typed multi-area model is accepted. */
  @Test
  void rejectsUnwiredAreaLink() {
    String single = ("{" + FLUID + ",'process':[" + FEED + "]}").replace((char) 39, '"');
    String input = "{\"areas\":{\"A\":" + single + ",\"B\":" + single
        + "},\"interAreaLinks\":[{\"sourceArea\":\"A\",\"source\":\"feed\",\"targetArea\":\"B\",\"targetUnit\":\"missing\"}]}";
    assertEquals("INLET_NOT_WIRED", ProcessRunner.runTyped(input).getErrors().get(0).getCode());
    assertEquals("error",
        JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject().get("status").getAsString());
  }

  /** Fluid temperature and pressure accept units, and a fluid error is reported as the cause. */
  @Test
  void fluidStateAcceptsUnitsAndFluidErrorsAreReportedFirst() {
    String pipe = "{'type':'PipeBeggsAndBrills','name':'FL','inlet':'feed',"
        + "'properties':{'length':6000.0,'diameter':0.2032}}";
    String withUnits = FLUID.replace("'temperature':333.15", "'temperature':[60.0,'C']").replace("'pressure':82.0",
        "'pressure':[8200.0,'kPa']");

    assertEquals(pipeOutletPressure(run(FLUID, pipe)), pipeOutletPressure(run(withUnits, pipe)), 1.0e-6);
    assertEquals("FLUID_ERROR",
        firstErrorCode(run(FLUID.replace("'temperature':333.15", "'temperature':[60.0,'furlong']"), pipe)));
  }

  /** The two-fluid pipe must run as a process unit. */
  @Test
  void twoFluidPipeRunsAsProcessUnit() {
    JsonObject response = run(FLUID,
        "{'type':'TwoFluidPipe','name':'FL','inlet':'feed','properties':{'length':3000.0,'diameter':0.2032}}");

    assertEquals("success", response.get("status").getAsString(), response.toString());
    double outlet = response.getAsJsonObject("report").getAsJsonObject("FL").get("outletPressureBara").getAsDouble();
    assertTrue(outlet > 1.0 && outlet < 82.0, "outlet pressure " + outlet + " bara");
  }

  /** Synthetic methane control with the tubing geometry from NeqSim-Colab #301. */
  private String tubingCase(int increments, int rate, double diameter) {
    return ("{'fluid':{'model':'SRK','temperature':363.15,'pressure':280.0,'mixingRule':'classic',"
        + "'components':{'methane':1.0}},'process':[" + FEED.replace("180000.0", Integer.toString(rate))
        + ",{'type':'PipeBeggsAndBrills','name':'tubing','inlet':'feed','properties':{'length':2800.0," + "'diameter':"
        + diameter + ",'elevation':2500.0,'numberOfIncrements':" + increments + "}}]}").replace('\'', '"');
  }

  /** Only accepted pressures may appear in the diagnostic, and the quality gate must remain failed. */
  @Test
  void nonPositivePressureReportsLastGoodIncrement() {
    String input = tubingCase(20, 180000, 0.1);
    JsonObject response = JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
    assertEquals("PROCESS_EXECUTION_FAILED", firstErrorCode(response));
    assertTrue(!response.has("report"));
    JsonObject error = response.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertTrue(error.get("message").getAsString().contains("Non-positive pipeline pressure"));
    assertEquals("tubing", error.get("unit").getAsString());
    JsonObject partial = error.getAsJsonObject("partialResults");
    assertEquals(8, partial.get("failedIncrement").getAsInt());
    assertEquals(20, partial.get("totalIncrements").getAsInt());
    assertEquals(7, partial.get("lastValidIncrement").getAsInt());
    assertEquals(4.40, partial.get("lastValidPressureBara").getAsDouble(), 0.1);
    assertEquals(0, partial.get("firstReportedIncrement").getAsInt());
    assertEquals(8, partial.getAsJsonArray("pressureBara").size());
    for (com.google.gson.JsonElement value : partial.getAsJsonArray("pressureBara")) {
      double pressure = value.getAsDouble();
      assertTrue(Double.isFinite(pressure) && pressure > 0.0);
    }
    assertEquals(error.get("message").getAsString(), ProcessRunner.runTyped(input).getErrors().get(0).getMessage());
  }

  /** The inlet is the only available point when the first increment fails. */
  @Test
  void firstFailedIncrementRetainsOnlyInlet() {
    JsonObject response = JsonParser.parseString(ProcessRunner.run(tubingCase(1, 180000, 0.1))).getAsJsonObject();
    assertEquals("PROCESS_EXECUTION_FAILED", firstErrorCode(response));
    JsonObject partial = response.getAsJsonArray("errors").get(0).getAsJsonObject().getAsJsonObject("partialResults");
    assertEquals(1, partial.get("failedIncrement").getAsInt());
    assertEquals(0, partial.get("lastValidIncrement").getAsInt());
    assertEquals(1, partial.getAsJsonArray("pressureBara").size());
    assertEquals(280.0, partial.get("lastValidPressureBara").getAsDouble(), 1.0e-6);
  }

  /** Bound the diagnostic size and preserve the original increment numbering. */
  @Test
  void longPressureTraceKeepsTheLastValidPoint() {
    JsonObject response = JsonParser.parseString(ProcessRunner.run(tubingCase(160, 180000, 0.1))).getAsJsonObject();
    assertEquals("PROCESS_EXECUTION_FAILED", firstErrorCode(response));
    JsonObject partial = response.getAsJsonArray("errors").get(0).getAsJsonObject().getAsJsonObject("partialResults");
    int failed = partial.get("failedIncrement").getAsInt();
    assertTrue(failed > 32);
    assertEquals(failed - 32, partial.get("firstReportedIncrement").getAsInt());
    assertEquals(32, partial.getAsJsonArray("pressureBara").size());
    assertEquals(partial.get("lastValidPressureBara").getAsDouble(),
        partial.getAsJsonArray("pressureBara").get(31).getAsDouble(), 1.0e-9);
  }

  /** Feasible tubing still returns the normal outlet report. */
  @Test
  void feasibleTubingHasNoFailureDiagnostic() {
    JsonObject response = JsonParser.parseString(ProcessRunner.run(tubingCase(20, 60000, 0.1))).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString());
    assertEquals(188.29,
        response.getAsJsonObject("report").getAsJsonObject("tubing").get("outletPressure").getAsDouble(), 0.2);
  }
}
