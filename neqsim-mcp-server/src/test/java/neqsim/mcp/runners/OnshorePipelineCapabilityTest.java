package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Executes the native onshore calculations through the existing bounded generic MCP route.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class OnshorePipelineCapabilityTest {
  /** Exact event geometry and known-development changes use the same scalar MCP route. */
  @Test
  void classLocationRoutePreservesTheDevelopmentReview() throws Exception {
    JsonObject output = invoke("ClassLocationScreening", "calculateJson", fixture("class-location-static.json"));
    assertEquals("GEOMETRY_SCREENING_REQUIRES_CODE_AND_SURVEY_REVIEW", output.get("status").getAsString());
    assertTrue(output.get("engineeringApprovalRequired").getAsBoolean());
    assertEquals("EXTERNAL_REVIEW_REQUIRED", output.get("codeTableVerification").getAsString());
    assertTrue(output.has("development"));
    assertEquals(4, output.getAsJsonArray("queryObservations").size());
  }

  /** Signed cold-case contraction and both friction bounds survive JSON execution. */
  @Test
  void buriedPipeRouteRetainsEveryIndependentLoadCase() throws Exception {
    JsonObject output = invoke("BuriedPipeRestraintAnalysis", "calculateJson", fixture("buried-restraint-static.json"));
    assertTrue(output.get("engineeringApprovalRequired").getAsBoolean());
    assertEquals("NOT_VERIFIED", output.get("codeConformityStatus").getAsString());
    assertEquals(4, output.getAsJsonArray("cases").size());
    assertTrue(output.getAsJsonArray("cases").get(3).getAsJsonObject().get("anchorForceN").getAsDouble() < 0.0);
    assertTrue(output.getAsJsonArray("referrals").size() > 0);
  }

  /** Checks b31 route retains signed stress provenance and review state. */
  @Test
  void b31RouteRetainsSignedStressProvenanceAndReviewState() throws Exception {
    JsonObject output = invoke("OnshorePipelineScreening", "calculateB318Json", fixture("onshore_project_basis.json"));
    assertEquals("CALCULATED_REVIEW_REQUIRED", output.get("status").getAsString());
    assertEquals(-20.294908341416101, output.getAsJsonObject("value").get("longitudinalStressMPa").getAsDouble(),
        1.0e-11);
    assertTrue(output.get("engineeringApprovalRequired").getAsBoolean());
    JsonObject check = output.getAsJsonObject("value").getAsJsonArray("checks").get(0).getAsJsonObject();
    assertTrue(check.has("utilization"), "Computed check fields must survive JSON serialization");
    assertTrue(check.has("passing"));
    assertEquals("PROJECT", output.getAsJsonObject("inputs").getAsJsonObject("designInput").getAsJsonObject("factors")
        .getAsJsonObject("DESIGN_FACTOR").get("origin").getAsString());
  }

  /** Tests the scalar route for the independently configured liquid-pipeline kernel. */
  @Test
  void b314RouteUsesItsOwnKernel() throws Exception {
    JsonObject output = invoke("OnshorePipelineScreening", "calculateB314Json", fixture("onshore_project_basis.json"));
    assertEquals("CALCULATED_REVIEW_REQUIRED", output.get("status").getAsString());
    assertTrue(output.getAsJsonObject("inputs").get("standard").getAsString().contains("B31.4"));
  }

  /** Tests actual mixed-type arguments and the endpoint page's array result through MCP. */
  @Test
  void hydrotestThermalAndEndpointRoutesPreserveTheirNativeResults() throws Exception {
    String input = fixture("hydrotest_hold.json");
    JsonObject page = request("OnshorePipelineScreening", "calculateHydrotestEndpointsJson", input);
    page.getAsJsonArray("arguments").add(0);
    page.getAsJsonArray("arguments").add(0);
    page.getAsJsonArray("arguments").add(1);
    JsonObject response = JsonParser.parseString(GeneralCapabilityRunner.run(page.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    JsonArray rows = JsonParser.parseString(response.get("result").getAsString()).getAsJsonArray();
    assertEquals(1, rows.size());
    assertEquals(8.0, rows.get(0).getAsJsonObject().get("pressureMPa").getAsDouble(), 0.0);
    JsonObject thermal = request("OnshorePipelineScreening", "calculateHydrotestThermalJson", input);
    JsonArray arguments = thermal.getAsJsonArray("arguments");
    arguments.add(0);
    for (double value : new double[] {12.0, 5.0, 210e-6, 4.5e-10, 200e9, 0.3, 12e-6}) {
      arguments.add(value);
    }
    arguments.add(true);
    arguments.add("Synthetic liquid/material reference");
    response = JsonParser.parseString(GeneralCapabilityRunner.run(thermal.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    JsonObject hold = JsonParser.parseString(response.get("result").getAsString()).getAsJsonObject();
    assertEquals(0.26391143911439114, hold.get("pressureRiseMPaPerK").getAsDouble(), 1.0e-14);
  }

  /** Both thermodynamic and fracture wrappers must respect the generic route's scalar return contract. */
  @ParameterizedTest
  @CsvSource({"calculateDecompressionJson,decompression-static.json,CALCULATED",
      "calculateFractureArrestJson,fracture-arrest-static.json,NUMERICAL_SCREENING_ONLY"})
  void fractureRoutesRetainReviewLimits(String method, String resource, String expectedStatus) throws Exception {
    JsonObject output = invoke("PipelineFractureScreening", method, fixture(resource));
    assertEquals(expectedStatus, output.get("status").getAsString());
    assertTrue(output.get("engineeringApprovalRequired").getAsBoolean());
    assertEquals("SUPPLIED_SINGLE_STATE_ONLY", output.get("initialStateSelection").getAsString());
  }

  /** Checks hydrotest route returns bounded summary and native pressure window. */
  @Test
  void hydrotestRouteReturnsBoundedSummaryAndNativePressureWindow() throws Exception {
    JsonObject output = invoke("OnshorePipelineScreening", "calculateHydrotestJson", fixture("hydrotest_hold.json"));
    assertEquals(1, output.get("minimumSectionCount").getAsInt());
    JsonObject section = output.getAsJsonArray("sections").get(0).getAsJsonObject();
    assertEquals(8.0, section.get("minimumPumpPressureMPa").getAsDouble(), 0.0);
    assertFalse(section.has("endpoints"));
    assertEquals(2, section.get("endpointRecordCount").getAsInt());
    assertTrue(output.get("engineeringApprovalRequired").getAsBoolean());
  }

  /** Checks route checks run through the same generic mcp contract. */
  @ParameterizedTest
  @CsvSource({"calculateCrossingJson,onshore_crossing.json", "calculateBuoyancyJson,onshore_buoyancy.json",
      "calculateUpheavalJson,onshore_upheaval.json"})
  void routeChecksRunThroughTheSameGenericMcpContract(String method, String resource) throws Exception {
    JsonObject output = invoke("OnshoreRouteScreening", method, fixture(resource));
    assertEquals("CALCULATED_REVIEW_REQUIRED", output.get("status").getAsString());
    assertTrue(output.get("engineeringApprovalRequired").getAsBoolean());
    assertTrue(output.toString().contains("reference"), "Factor and engineering basis must survive the MCP envelope");
  }

  /** Checks malformed engineering input does not become outer success. */
  @Test
  void malformedEngineeringInputDoesNotBecomeOuterSuccess() {
    JsonObject request = request("OnshorePipelineScreening", "calculateB318Json", "{\"edition\":\"2025\",\"typo\":1}");
    JsonObject response = JsonParser.parseString(GeneralCapabilityRunner.run(request.toString())).getAsJsonObject();
    assertEquals("error", response.get("status").getAsString(), response.toString());
  }

  /**
   * @param type native adapter
   * @param method static method
   * @param input fixture JSON
   * @return native result
   * @throws Exception if the route does not complete
   */
  private static JsonObject invoke(String type, String method, String input) throws Exception {
    JsonObject response = JsonParser.parseString(GeneralCapabilityRunner.run(request(type, method, input).toString()))
        .getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    assertEquals("static-json", response.get("executionMode").getAsString());
    assertEquals("bounded-static-json-v1", response.getAsJsonObject("provenance").get("safetyPolicy").getAsString());
    return JsonParser.parseString(response.get("result").getAsString()).getAsJsonObject();
  }

  /**
   * @param type adapter class
   * @param method method name
   * @param input JSON argument
   * @return generic MCP request
   */
  private static JsonObject request(String type, String method, String input) {
    JsonObject request = new JsonObject();
    request.addProperty("action", "invoke");
    request.addProperty("className", "neqsim.process.mechanicaldesign.pipeline." + type);
    request.addProperty("methodName", method);
    JsonArray arguments = new JsonArray();
    arguments.add(input);
    request.add("arguments", arguments);
    return request;
  }

  /**
   * @param name shared core/agentic fixture filename
   * @return UTF8 fixture text
   * @throws Exception if absent
   */
  private static String fixture(String name) throws Exception {
    return new String(Files.readAllBytes(Paths.get("neqsim-process/src/test/resources/pipeline", name)),
        StandardCharsets.UTF_8);
  }
}
