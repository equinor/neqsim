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
}
