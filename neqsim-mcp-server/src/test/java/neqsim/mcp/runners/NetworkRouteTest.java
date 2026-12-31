package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.catalog.SchemaCatalog;

/**
 * Check network discovery and reporting through the process entry point.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class NetworkRouteTest {
  /** Reject an incomplete topology before starting the hydraulic solve. */
  @Test
  void validateEmptyNetwork() {
    String result = Validator.validate("{'fluid':{},'nodes':[],'elements':[]}");
    assertTrue(result.contains("INVALID_WELL_NETWORK"), result);
  }

  /** A network where an element did not use its selected model is not reported as passed (NeqSim-Colab issue 676). */
  @Test
  void hydraulicFallbackGivesAWarningVerdict() {
    // Lift gas is taken from the produced gas, and this oil has none at the injection point.
    String input = JsonParser.parseString("{'fluid':{'temperature_C':80,'pressure_bara':100,"
        + "'components':{'n-heptane':0.4,'nC10':0.6}},'settings':{'maxIterations':200},'nodes':["
        + "{'name':'R','type':'source','pressure_bara':300},{'name':'BH','type':'junction'},"
        + "{'name':'WH','type':'sink','pressure_bara':20}],'elements':["
        + "{'name':'ipr','type':'wellIPR','from':'R','to':'BH','productivityIndex_kg_s_bar':0.2},"
        + "{'name':'tub','type':'tubing','from':'BH','to':'WH','length_m':2500,'diameter_m':0.1,"
        + "'model':'BEGGS_BRILL','gasLiftRate_kg_hr':1000}]}").toString();
    String result = ProcessRunner.validateAndRun(input);
    JsonObject reply = JsonParser.parseString(result).getAsJsonObject();
    assertTrue(result.contains("TUBING_BEGGS_BRILL_FALLBACK_SIMPLIFIED"), result);
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString(), result);
  }

  /** The tubing fields are in the input schema. */
  @Test
  void schemaDescribesTheTubingFields() {
    JsonObject fields = JsonParser.parseString(SchemaCatalog.getSchema("well_network", "input")).getAsJsonObject()
        .getAsJsonObject("properties").getAsJsonObject("elements").getAsJsonObject("items")
        .getAsJsonObject("properties");
    assertEquals(6, fields.getAsJsonObject("model").getAsJsonArray("enum").size());
    for (String name : new String[] {"model", "inclination_deg", "vfpTable", "gasLiftRate_kg_hr", "gasLiftRate_Sm3_day",
        "gasLiftDepth_m"}) {
      assertTrue(fields.getAsJsonObject(name).has("description"), name);
    }
  }

  /** Run every network example through the server's public runner. */
  @Test
  void networkExamples() {
    for (String kind : new String[] {"input", "output"}) {
      assertTrue(
          JsonParser.parseString(SchemaCatalog.getSchema("well_network", kind)).getAsJsonObject().has("properties"));
    }
    for (String name : new String[] {"two-wells", "tieback", "loop"}) {
      String json = ExampleCatalog.getExample("well-network", name);
      JsonObject validation = JsonParser.parseString(Validator.validate(json)).getAsJsonObject();
      assertTrue(validation.get("valid").getAsBoolean(), validation.toString());
      JsonObject result = JsonParser.parseString(ProcessRunner.validateAndRun(json)).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), result.toString());
      assertTrue(result.get("totalWellRate_kg_s").getAsDouble() > 0);
      JsonObject line = result.getAsJsonArray("elements").get(0).getAsJsonObject();
      double velocity = line.get("velocity_m_s").getAsDouble();
      assertTrue(velocity > 0 && velocity < 200, line.toString());
      assertEquals(line.get("flow_kg_s").getAsDouble(),
          velocity * Math.PI * 0.01 * line.get("mixtureDensity_kg_m3").getAsDouble(), 1.0e-7);
    }
  }

  /** The flow of the shipped example follows the declared fluid temperature (NeqSim-Colab issue 1044). */
  @Test
  void fluidTemperatureReachesTheHydraulics() {
    double[] flow = new double[2];
    double[] temperatures = {5.0, 90.0};
    for (int i = 0; i < 2; i++) {
      JsonObject input = JsonParser.parseString(ExampleCatalog.getExample("well-network", "two-wells"))
          .getAsJsonObject();
      input.getAsJsonObject("fluid").addProperty("temperature_C", temperatures[i]);
      JsonObject result = JsonParser.parseString(ProcessRunner.validateAndRun(input.toString())).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), result.toString());
      assertEquals(temperatures[i],
          result.getAsJsonArray("nodes").get(2).getAsJsonObject().get("temperature_C").getAsDouble(), 1.0e-9);
      flow[i] = result.getAsJsonArray("elements").get(0).getAsJsonObject().get("flow_kg_s").getAsDouble();
    }
    assertTrue(flow[1] < 0.85 * flow[0], flow[0] + " and " + flow[1] + " kg/s");
  }
}
