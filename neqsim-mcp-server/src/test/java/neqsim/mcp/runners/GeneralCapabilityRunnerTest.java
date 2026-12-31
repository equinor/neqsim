package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link GeneralCapabilityRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class GeneralCapabilityRunnerTest {

  /** A pressure-balanced network invoked through MCP returns the inner solver result and its physical units. */
  @Test
  void invokesWellNetworkSolver() {
    String definition = "{\"fluid\":{\"model\":\"SRK\",\"components\":{\"methane\":1.0}},"
        + "\"nodes\":[{\"name\":\"reservoir\",\"type\":\"source\",\"pressure_bara\":60},"
        + "{\"name\":\"host\",\"type\":\"sink\",\"pressure_bara\":50}],"
        + "\"elements\":[{\"name\":\"well\",\"type\":\"wellIPR\",\"from\":\"reservoir\",\"to\":\"host\",\"productivityIndex_kg_s_bar\":1.2}]}";
    JsonObject request = new JsonObject();
    request.addProperty("action", "invoke");
    request.addProperty("className", "neqsim.process.equipment.network.WellNetworkJsonSolver");
    request.addProperty("methodName", "solve");
    JsonArray arguments = new JsonArray();
    arguments.add(definition);
    request.add("arguments", arguments);

    JsonObject response = JsonParser.parseString(GeneralCapabilityRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    JsonObject network = JsonParser.parseString(response.get("result").getAsString()).getAsJsonObject();
    assertEquals("success", network.get("status").getAsString(), network.toString());
    assertEquals(12.0, network.get("totalWellRate_kg_s").getAsDouble(), 0.001);
  }

  /** Catalog pages must be bounded, stable and explicit about their evidence boundary. */
  @Test
  void testCoveragePaginationAndIsolation() {
    JsonObject first = JsonParser
        .parseString(GeneralCapabilityRunner.run("{\"action\":\"coverage\",\"view\":\"apis\",\"limit\":2}"))
        .getAsJsonObject();
    assertEquals("success", first.get("status").getAsString());
    assertEquals(2, first.getAsJsonArray("entries").size());
    assertTrue(first.get("total").getAsInt() > 100);
    assertEquals(2, first.get("nextOffset").getAsInt());
    assertEquals(false, first.get("complete").getAsBoolean());
    String digest = first.get("catalogDigest").getAsString();
    JsonObject next = JsonParser.parseString(GeneralCapabilityRunner.run(
        "{\"action\":\"coverage\",\"view\":\"apis\",\"offset\":2,\"limit\":2,\"catalogDigest\":\"" + digest + "\"}"))
        .getAsJsonObject();
    assertEquals(digest, next.get("catalogDigest").getAsString());
    assertTrue(!first.getAsJsonArray("entries").get(0).equals(next.getAsJsonArray("entries").get(0)));
    EngineeringCoverageCatalog.summary().addProperty("publicTypes", -1);
    assertTrue(EngineeringCoverageCatalog.summary().get("publicTypes").getAsInt() > 100);
  }

  /** Source test references must not be presented as executed tests or engineering qualification. */
  @Test
  void testCoverageDiscoveryLeadsToKnownCalculation() {
    JsonObject page = JsonParser
        .parseString(GeneralCapabilityRunner.run("{\"action\":\"coverage\",\"query\":\"sulfur-vapour-pressure\"}"))
        .getAsJsonObject();
    JsonObject row = page.getAsJsonArray("entries").get(0).getAsJsonObject();
    assertEquals("runCapability", row.get("tool").getAsString());
    assertEquals("not_recorded", row.getAsJsonObject("evidence").get("execution").getAsString());
    assertEquals("not_assessed", row.getAsJsonObject("evidence").get("engineeringQualification").getAsString());
    String className = row.getAsJsonArray("apis").get(0).getAsString();
    JsonObject value = JsonParser.parseString(GeneralCapabilityRunner.run("{\"action\":\"invoke\",\"className\":\""
        + className
        + "\",\"methodName\":\"calculateVapourPressureBar\",\"parameterTypes\":[\"double\"],\"arguments\":[717.76]}"))
        .getAsJsonObject();
    assertEquals(1.01325, value.get("result").getAsDouble(), 1.0e-10);
  }

  /** Invalid pages and stale catalog identities fail explicitly, rather than silently truncating numbers. */
  @Test
  void testCoverageRejectsInvalidRequests() {
    for (String fields : new String[] {"\"offset\":-1", "\"limit\":51", "\"limit\":0", "\"offset\":1.5",
        "\"offset\":2147483648", "\"view\":\"unknown\"", "\"catalogDigest\":\"stale\"", "\"query\":null"}) {
      JsonObject result = JsonParser
          .parseString(GeneralCapabilityRunner.run("{\"action\":\"coverage\"," + fields + "}")).getAsJsonObject();
      assertEquals("error", result.get("status").getAsString(), fields);
    }
    JsonObject empty = JsonParser
        .parseString(GeneralCapabilityRunner.run("{\"action\":\"coverage\",\"query\":\"no-such-capability\"}"))
        .getAsJsonObject();
    assertEquals(0, empty.get("total").getAsInt());
    assertEquals(false, empty.get("hasMore").getAsBoolean());
  }

  @Test
  void testSearchFindsStaticAndStatefulSulfurCapabilities() {
    JsonObject result = JsonParser.parseString(GeneralCapabilityRunner.search("sulfur vapour pressure", 25))
        .getAsJsonObject();

    assertEquals("success", result.get("status").getAsString());
    JsonArray matches = result.getAsJsonArray("matches");
    assertTrue(matches.toString().contains("SulfurThermodynamics"));
    assertTrue(matches.toString().contains("calculateVapourPressureBar"));
    assertTrue(matches.toString().contains("static-json"));

    JsonObject solubility = JsonParser.parseString(GeneralCapabilityRunner.search("sulfur solubility", 50))
        .getAsJsonObject();
    assertTrue(solubility.getAsJsonArray("matches").toString().contains("SulfurDepositionAnalyser"),
        solubility.toString());
    assertTrue(solubility.getAsJsonArray("matches").toString().contains("process-json"));
  }

  @Test
  void testInvokeRunsDiscoveredSulfurCalculation() {
    String request = "{\"action\":\"invoke\"," + "\"className\":\"neqsim.thermo.util.sulfur.SulfurThermodynamics\","
        + "\"methodName\":\"calculateVapourPressureBar\"," + "\"parameterTypes\":[\"double\"],\"arguments\":[717.76]}";

    JsonObject result = JsonParser.parseString(GeneralCapabilityRunner.run(request)).getAsJsonObject();

    assertEquals("success", result.get("status").getAsString());
    assertEquals("static-json", result.get("executionMode").getAsString());
    assertEquals(1.01325, result.get("result").getAsDouble(), 1.0e-10);
  }

  /** Catalogued slug-impact methods must remain executable through the bounded static route. */
  @Test
  void testInvokeRunsCataloguedSlugImpactCalculations() {
    String[] methods = {"effectiveSlugDensity", "momentumForce", "bendForce", "designForce", "areaFromDiameter"};
    String[] parameterTypes = {"[\"double\",\"double\",\"double\"]", "[\"double\",\"double\",\"double\"]",
        "[\"double\",\"double\",\"double\",\"double\"]",
        "[\"double\",\"double\",\"double\",\"double\",\"double\",\"double\"]", "[\"double\"]"};
    String[] arguments = {"[1000,40,0.25]", "[1000,0.031415926535897934,5]", "[1000,0.031415926535897934,5,90]",
        "[1000,40,0.031415926535897934,5,0.25,2]", "[0.2]"};
    double[] expected = {760.0, 785.3981633974483, 1110.7207345395916, 1193.8052083641214, 0.031415926535897934};

    for (int i = 0; i < methods.length; i++) {
      String request = "{\"action\":\"invoke\","
          + "\"className\":\"neqsim.process.equipment.pipeline.SlugImpactForce\"," + "\"methodName\":\"" + methods[i]
          + "\",\"parameterTypes\":" + parameterTypes[i] + ",\"arguments\":" + arguments[i] + "}";
      JsonObject result = JsonParser.parseString(GeneralCapabilityRunner.run(request)).getAsJsonObject();

      assertEquals("success", result.get("status").getAsString(), methods[i]);
      assertEquals(expected[i], result.get("result").getAsDouble(), 1.0e-9, methods[i]);
    }
  }

  /** Catalogued exponential-decline operations must remain executable and fail closed outside their domain. */
  @Test
  void testInvokeRunsCataloguedExponentialDeclineCalculations() {
    String[] methods = {"rateExponential", "cumulativeExponential", "nominalToEffectiveAnnual",
        "effectiveAnnualToNominal", "estimateExponentialDecline"};
    String[] parameterTypes = {"[\"double\",\"double\",\"double\"]", "[\"double\",\"double\",\"double\"]",
        "[\"double\"]", "[\"double\"]", "[\"double\",\"double\",\"double\",\"double\"]"};
    String[] arguments = {"[1000,0.001,365.25]", "[1000,0.001,365.25]", "[0.001]", "[0.30597687659290307]",
        "[1000,0,500,365.25]"};
    double[] expected = {694.0231234070969, 305976.87659290305, 0.30597687659290307, 0.001, 0.0018977335538944429};

    for (int i = 0; i < methods.length; i++) {
      String request = "{\"action\":\"invoke\"," + "\"className\":\"neqsim.pvtsimulation.util.DeclineCurveAnalysis\","
          + "\"methodName\":\"" + methods[i] + "\",\"parameterTypes\":" + parameterTypes[i] + ",\"arguments\":"
          + arguments[i] + "}";
      JsonObject result = JsonParser.parseString(GeneralCapabilityRunner.run(request)).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), methods[i]);
      assertEquals(expected[i], result.get("result").getAsDouble(), 1.0e-9, methods[i]);
    }

    JsonObject invalid = JsonParser.parseString(GeneralCapabilityRunner
        .run("{\"action\":\"invoke\",\"className\":\"neqsim.pvtsimulation.util.DeclineCurveAnalysis\","
            + "\"methodName\":\"rateExponential\",\"parameterTypes\":[\"double\",\"double\",\"double\"],"
            + "\"arguments\":[-1,0.001,365.25]}"))
        .getAsJsonObject();
    assertEquals("INVOCATION_ERROR", invalid.get("code").getAsString());
  }

  /** Catalogued sweet-gas pseudocritical operations must remain executable and range bounded. */
  @Test
  void testInvokeRunsCataloguedSweetGasPseudocriticalCalculations() {
    String[] methods = {"pseudoCriticalTemperatureStanding", "pseudoCriticalPressureStanding",
        "pseudoCriticalTemperatureSutton", "pseudoCriticalPressureSutton"};
    double[] expected = {224.84375, 45.99872102483487, 216.5, 45.26572346557454};

    for (int i = 0; i < methods.length; i++) {
      String request = "{\"action\":\"invoke\","
          + "\"className\":\"neqsim.pvtsimulation.util.GasPseudoCriticalProperties\"," + "\"methodName\":\""
          + methods[i] + "\",\"parameterTypes\":[\"double\"],\"arguments\":[0.75]}";
      JsonObject result = JsonParser.parseString(GeneralCapabilityRunner.run(request)).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), methods[i]);
      assertEquals(expected[i], result.get("result").getAsDouble(), 1.0e-12, methods[i]);
    }

    JsonObject invalid = JsonParser.parseString(GeneralCapabilityRunner
        .run("{\"action\":\"invoke\"," + "\"className\":\"neqsim.pvtsimulation.util.GasPseudoCriticalProperties\","
            + "\"methodName\":\"pseudoCriticalTemperatureSutton\",\"parameterTypes\":[\"double\"],"
            + "\"arguments\":[0.55]}"))
        .getAsJsonObject();
    assertEquals("INVOCATION_ERROR", invalid.get("code").getAsString());
  }

  /** Catalogued gas-pseudopressure operations must remain executable and fail closed outside their domain. */
  @Test
  void testInvokeRunsCataloguedGasPseudoPressureCalculations() {
    String[] methods = {"calculateFromCorrelation", "deltaPseudoPressure"};
    String[] arguments = {"[206.84,1.01325,366.48,0.65,16.04]", "[206.84,68.95,366.48,0.65,16.04]"};
    double[] expected = {2865418.4358585374, 2520842.0799756097};

    for (int i = 0; i < methods.length; i++) {
      String request = "{\"action\":\"invoke\"," + "\"className\":\"neqsim.pvtsimulation.util.GasPseudoPressure\","
          + "\"methodName\":\"" + methods[i]
          + "\",\"parameterTypes\":[\"double\",\"double\",\"double\",\"double\",\"double\"]," + "\"arguments\":"
          + arguments[i] + "}";
      JsonObject result = JsonParser.parseString(GeneralCapabilityRunner.run(request)).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), methods[i]);
      assertEquals(expected[i], result.get("result").getAsDouble(), 1.0e-6, methods[i]);
    }

    JsonObject invalid = JsonParser.parseString(GeneralCapabilityRunner
        .run("{\"action\":\"invoke\",\"className\":\"neqsim.pvtsimulation.util.GasPseudoPressure\","
            + "\"methodName\":\"calculateFromCorrelation\","
            + "\"parameterTypes\":[\"double\",\"double\",\"double\",\"double\",\"double\"],"
            + "\"arguments\":[206.84,1.01325,366.48,0.5,16.04]}"))
        .getAsJsonObject();
    assertEquals("INVOCATION_ERROR", invalid.get("code").getAsString());
  }

  @Test
  void testInvokeRejectsInstanceMethodAndExternalClass() {
    String instanceRequest = "{\"action\":\"invoke\","
        + "\"className\":\"neqsim.process.equipment.reactor.SulfurDepositionAnalyser\","
        + "\"methodName\":\"getSulfurSolubilityMgSm3\",\"arguments\":[]}";
    JsonObject instanceResult = JsonParser.parseString(GeneralCapabilityRunner.run(instanceRequest)).getAsJsonObject();
    assertEquals("METHOD_NOT_EXECUTABLE", instanceResult.get("code").getAsString());
    assertTrue(instanceResult.get("remediation").getAsString().contains("runProcess"));

    String externalRequest = "{\"action\":\"invoke\",\"className\":\"java.lang.Runtime\","
        + "\"methodName\":\"getRuntime\",\"arguments\":[]}";
    JsonObject externalResult = JsonParser.parseString(GeneralCapabilityRunner.run(externalRequest)).getAsJsonObject();
    assertEquals("CLASS_NOT_ALLOWED", externalResult.get("code").getAsString());
  }

  @Test
  void testInvokeRejectsMcpRunnerAndRawGenericContainerSignatures() {
    String runnerRequest = "{\"action\":\"invoke\"," + "\"className\":\"neqsim.mcp.runners.ProcessRunner\","
        + "\"methodName\":\"validateAndRun\",\"arguments\":[\"{}\"]}";
    JsonObject runnerResult = JsonParser.parseString(GeneralCapabilityRunner.run(runnerRequest)).getAsJsonObject();
    assertEquals("METHOD_NOT_EXECUTABLE", runnerResult.get("code").getAsString());

    String genericRequest = "{\"action\":\"invoke\","
        + "\"className\":\"neqsim.process.fielddevelopment.economics.ProductionProfileGenerator\","
        + "\"methodName\":\"getProfileSummary\",\"arguments\":[{}]}";
    JsonObject genericResult = JsonParser.parseString(GeneralCapabilityRunner.run(genericRequest)).getAsJsonObject();
    assertEquals("METHOD_NOT_EXECUTABLE", genericResult.get("code").getAsString());
  }

  @Test
  @Tag("slow")
  void testSearchClampsLimitAndReturnsDeterministicRoutingMetadata() {
    JsonObject first = JsonParser.parseString(GeneralCapabilityRunner.search("sulfur", 1000)).getAsJsonObject();
    JsonObject second = JsonParser.parseString(GeneralCapabilityRunner.search("sulfur", 1000)).getAsJsonObject();

    assertTrue(first.get("returnedCount").getAsInt() <= 100);
    assertEquals(first.getAsJsonArray("matches"), second.getAsJsonArray("matches"));
    for (JsonElement match : first.getAsJsonArray("matches")) {
      JsonObject capability = match.getAsJsonObject();
      assertTrue(capability.has("executionMode"));
      assertTrue(capability.get("sourcePath").getAsString().startsWith("neqsim-process/src/main/java/neqsim/"));
    }
  }

  @Test
  void testRunRejectsUnknownActionAndMalformedInput() {
    JsonObject unknown = JsonParser.parseString(GeneralCapabilityRunner.run("{\"action\":\"install\"}"))
        .getAsJsonObject();
    assertEquals("UNKNOWN_ACTION", unknown.get("code").getAsString());

    JsonObject malformed = JsonParser.parseString(GeneralCapabilityRunner.run("{")).getAsJsonObject();
    assertEquals("INPUT_ERROR", malformed.get("code").getAsString());
  }

  @Test
  void testRunRejectsOversizedRequestBeforeReflection() {
    StringBuilder query = new StringBuilder(70000);
    for (int i = 0; i < 70000; i++) {
      query.append('x');
    }
    String request = "{\"action\":\"search\",\"query\":\"" + query + "\"}";

    JsonObject result = JsonParser.parseString(GeneralCapabilityRunner.run(request)).getAsJsonObject();

    assertEquals("INPUT_TOO_LARGE", result.get("code").getAsString());
  }

  /** Every deduction is in the reply, so that the cash flow of a year adds up, and defaults are listed. */
  @Test
  void fieldEconomicsShowsAllDeductions() {
    JsonObject response = JsonParser
        .parseString(FieldDevelopmentRunner.run("{\"mode\":\"cashflow\",\"country\":\"BR-PSA\","
            + "\"capex\":{\"totalMusd\":600,\"year\":2027},\"oilPrice_usdPerBbl\":75,\"opex\":{\"startYear\":2028},"
            + "\"production\":{\"oil\":{\"2028\":5e6,\"2029\":5e6,\"2030\":5e6}}}"))
        .getAsJsonObject();
    JsonObject data = response.getAsJsonObject("data");
    for (com.google.gson.JsonElement element : data.getAsJsonArray("annualCashFlows")) {
      JsonObject row = element.getAsJsonObject();
      double sum = row.get("grossRevenue_Musd").getAsDouble();
      for (String cost : new String[] {"tariff_Musd", "capex_Musd", "opex_Musd", "royalty_Musd",
          "stateProfitShare_Musd", "totalTax_Musd"}) {
        sum -= row.get(cost).getAsDouble();
      }
      assertEquals(sum, row.get("afterTaxCashFlow_Musd").getAsDouble(), 1e-9);
    }
    assertTrue(data.get("totalRoyalty_Musd").getAsDouble() > 0.0);
    assertTrue(data.get("totalStateProfitShare_Musd").getAsDouble() > 0.0);
    JsonObject assumptions = data.getAsJsonObject("assumptions");
    assertEquals(2.0, assumptions.get("oilTariff_usdPerBbl").getAsDouble());
    assertEquals(0.04, assumptions.get("opex.percentOfCapex").getAsDouble());
    assertTrue(!assumptions.has("oilPrice_usdPerBbl"));
    assertEquals("BR-PSA", data.getAsJsonObject("fiscalRegime").get("code").getAsString());
    assertTrue(response.get("warnings").toString().contains("30 %"));
  }
}
