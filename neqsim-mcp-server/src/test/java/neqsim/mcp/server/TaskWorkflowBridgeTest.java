package neqsim.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.model.FieldUnits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Sends real replies of the calculation tools through {@code bridgeTaskWorkflow}. The replies are never written by
 * hand, so a change of a reply that would empty the key results is found here.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TaskWorkflowBridgeTest {
  private static final NeqSimTools TOOLS = new NeqSimTools();
  private static final String GAS = "{\"methane\":0.9,\"ethane\":0.1}";

  /** Feed of 50,000 kg/h at 25 C and 50 bara, and a compressor to 100 bara. */
  private static final String COMPRESSION = "\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":50.0,"
      + "\"mixingRule\":\"classic\",\"components\":" + GAS + "},\"process\":["
      + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[50000.0,\"kg/hr\"]}},"
      + "{\"type\":\"Compressor\",\"name\":\"K-1\",\"inlet\":\"feed\",\"properties\":{\"outletPressure\":[100.0,\"bara\"]}}]";

  /** Flowsheet with most forms of equipment report. */
  private static final String PLANT = "\"fluid\":{\"model\":\"SRK\",\"temperature\":313.15,\"pressure\":60.0,"
      + "\"mixingRule\":\"classic\",\"multiPhaseCheck\":true,\"components\":"
      + "{\"methane\":0.6,\"propane\":0.1,\"nC10\":0.2,\"water\":0.1}},\"process\":["
      + "{\"type\":\"Stream\",\"name\":\"well feed\",\"properties\":{\"flowRate\":[50000.0,\"kg/hr\"]}},"
      + "{\"type\":\"ThrottlingValve\",\"name\":\"V-1\",\"inlet\":\"well feed\",\"properties\":{\"outletPressure\":[30.0,\"bara\"]}},"
      + "{\"type\":\"ThreePhaseSeparator\",\"name\":\"HP Sep\",\"inlet\":\"V-1\"},"
      + "{\"type\":\"Compressor\",\"name\":\"K-1\",\"inlet\":\"HP Sep.gasOut\","
      + "\"properties\":{\"outletPressure\":[70.0,\"bara\"],\"isentropicEfficiency\":0.75}},"
      + "{\"type\":\"Cooler\",\"name\":\"E-1\",\"inlet\":\"K-1\",\"properties\":{\"outTemperature\":[303.15,\"K\"]}},"
      + "{\"type\":\"PipeBeggsAndBrills\",\"name\":\"line\",\"inlet\":\"E-1\",\"properties\":{\"length\":1000.0,\"diameter\":0.2}},"
      + "{\"type\":\"Pump\",\"name\":\"P-1\",\"inlet\":\"HP Sep.oilOut\",\"properties\":{\"outletPressure\":[50.0,\"bara\"]}},"
      + "{\"type\":\"Heater\",\"name\":\"H-1\",\"inlet\":\"P-1\",\"properties\":{\"outTemperature\":[343.15,\"K\"]}}]";

  /**
   * Bridges a reply.
   *
   * @param tool tool that made the reply
   * @param reply reply of the tool
   * @return reply of the bridge
   */
  private static JsonObject bridge(String tool, JsonObject reply) {
    JsonObject request = new JsonObject();
    request.addProperty("sourceRunner", tool);
    request.addProperty("taskTitle", "My title XYZ");
    request.add("toolOutput", reply);
    return parse(TOOLS.bridgeTaskWorkflow(request.toString()));
  }

  /**
   * Bridges a reply that must have succeeded, and checks what holds for all of them.
   *
   * @param tool tool that made the reply
   * @param reply reply of the tool
   * @return the results.json
   */
  private static JsonObject results(String tool, JsonObject reply) {
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    JsonObject response = bridge(tool, reply);
    assertFalse(response.get("warnings").toString().contains("no numerical results"), response.toString());
    assertEquals(reply.getAsJsonObject("qualityGate").get("verdict"),
        response.getAsJsonObject("qualityGate").get("verdict"));
    JsonObject results = response.getAsJsonObject("resultsJson");
    assertEquals("My title XYZ", results.get("task_title").getAsString());
    return results;
  }

  /**
   * Runs a flowsheet and bridges its reply.
   *
   * @param definition process JSON
   * @return key results
   */
  private static JsonObject processResults(String definition) {
    return results("runProcess", parse(TOOLS.runProcess(definition))).getAsJsonObject("key_results");
  }

  /**
   * Checks a number.
   *
   * @param expected expected value
   * @param results key results
   * @param name result name
   * @param tolerance absolute tolerance
   */
  private static void assertNumber(double expected, JsonObject results, String name, double tolerance) {
    assertTrue(results.has(name), name + " is not in " + results);
    assertEquals(expected, results.get(name).getAsDouble(), tolerance, name);
  }

  /**
   * Parses a JSON object.
   *
   * @param json JSON text
   * @return the object
   */
  private static JsonObject parse(String json) {
    return JsonParser.parseString(json).getAsJsonObject();
  }

  @Test
  void compressorReplyGivesFlowConditionsAndPower() {
    JsonObject reply = parse(TOOLS.runProcess("{" + COMPRESSION + "}"));
    JsonObject results = results("runProcess", reply).getAsJsonObject("key_results");
    JsonObject compressor = reply.getAsJsonObject("report").getAsJsonObject("K-1");
    assertNumber(50000.0, results, "feed.mass_flow_kg_hr", 1.0e-6);
    assertNumber(25.0, results, "feed.temperature_C", 1.0e-6);
    assertNumber(50.0, results, "feed.pressure_bara", 1.0e-9);
    assertNumber(compressor.get("power").getAsDouble(), results, "K-1.power_kW", 1.0e-9);
    assertNumber(compressor.get("dischargeTemperature").getAsDouble(), results, "K-1.discharge_temperature_C", 1.0e-9);
    assertNumber(100.0, results, "K-1.discharge_pressure_bara", 1.0e-9);
    assertFalse(results.toString().contains("massBalanceEvidence"));
  }

  @Test
  void everyFormOfEquipmentReportIsReadWithTheRightUnit() {
    JsonObject results = processResults("{" + PLANT + "}");
    // The report has the pump power in W and the compressor power in kW, both without a stated unit.
    double pumpPower = results.get("P-1.power_kW").getAsDouble();
    assertTrue(pumpPower > 10.0 && pumpPower < 100.0, "pump power " + pumpPower);
    assertTrue(results.get("K-1.power_kW").getAsDouble() > 100.0);
    assertTrue(results.get("E-1.duty_kW").getAsDouble() < -100.0);
    assertTrue(results.get("H-1.duty_kW").getAsDouble() > 100.0);
    assertNumber(70.0, results, "H-1.outlet_temperature_C", 1.0e-6);
    assertNumber(30.0, results, "V-1.outlet_pressure_bara", 1.0e-6);
    assertNumber(30.0, results, "HP Sep.gas.pressure_bara", 1.0e-6);
    assertTrue(results.has("HP Sep.oil.mass_flow_kg_hr") && results.has("HP Sep.water.mass_flow_kg_hr"));
    assertTrue(results.get("line.outlet_pressure_bara").getAsDouble() < 70.0);
    for (String name : results.keySet()) {
      assertFalse(FieldUnits.fromName(name).isEmpty(), "No unit in " + name);
      assertFalse(name.contains("inlet_") || name.contains(".feed."), "Inlet condition " + name);
    }
  }

  @Test
  void heatExchangerWithTwoStreamsGivesDutyInKilowatt() {
    String stream = "{\"type\":\"Stream\",\"name\":\"%s\",\"properties\":{\"flowRate\":[10000.0,\"kg/hr\"],"
        + "\"temperature\":[%s,\"C\"]}},";
    String definition = COMPRESSION.substring(0, COMPRESSION.indexOf("{\"type\":\"Stream\""))
        + String.format(stream, "hot", "80.0") + String.format(stream, "cold", "10.0")
        + "{\"type\":\"HeatExchanger\",\"name\":\"HX\",\"inlets\":[\"hot\",\"cold\"],\"properties\":{\"UAvalue\":5000.0}}]";
    JsonObject results = processResults("{" + definition + "}");
    // 10,000 kg/h with about 2.5 kJ/kgK and a change of some tens of degrees is of the order of 100 to 500 kW.
    double duty = Math.abs(results.get("HX.duty_kW").getAsDouble());
    assertTrue(duty > 50.0 && duty < 1000.0, "duty " + duty);
    double first = results.get("HX.discharge_temperature_1_C").getAsDouble();
    double second = results.get("HX.discharge_temperature_2_C").getAsDouble();
    assertTrue(first > 10.0 && first < 80.0 && second > 10.0 && second < 80.0, first + " and " + second);
  }

  @Test
  void compactReplyGivesTheSameLoads() {
    JsonObject full = processResults("{" + PLANT + "}");
    JsonObject compact = processResults("{\"includeStreamSummary\":true," + PLANT + "}");
    for (String name : new String[] {"P-1.power_kW", "K-1.power_kW", "E-1.duty_kW", "H-1.duty_kW"}) {
      assertNumber(full.get(name).getAsDouble(), compact, name, 1.0e-6);
    }
    assertNumber(70.0, compact, "H-1.outlet.temperature_C", 1.0e-6);
    assertNumber(full.get("HP Sep.gas.mass_flow_kg_hr").getAsDouble(), compact, "HP Sep.gasOut.mass_flow_kg_hr",
        1.0e-6);
  }

  @Test
  void plantAreasAreKeptApart() {
    String plant = "\"areas\":{\"A\":{" + COMPRESSION + "},\"B\":{" + COMPRESSION.replace("50000.0", "25000.0") + "}}}";
    for (String option : new String[] {"", "\"includeStreamSummary\":true,"}) {
      JsonObject results = processResults("{" + option + plant);
      double power = results.get("A.K-1.power_kW").getAsDouble();
      assertNumber(power / 2.0, results, "B.K-1.power_kW", 1.0e-6 * power);
      assertNumber(25000.0, results, "B.feed.mass_flow_kg_hr", 1.0e-6);
      assertFalse(results.has("K-1.power_kW"));
    }
  }

  @Test
  void networkReplyGivesNodesAndElements() {
    JsonObject reply = parse(TOOLS.runProcess(ExampleCatalog.getExample("well-network", "two-wells")));
    JsonObject results = results("runProcess", reply).getAsJsonObject("key_results");
    assertNumber(reply.get("netSourceRate_kg_s").getAsDouble(), results, "net_source_rate_kg_s", 0.0);
    JsonObject line = reply.getAsJsonArray("elements").get(0).getAsJsonObject();
    String name = line.get("name").getAsString();
    assertNumber(line.get("pressureDrop_bar").getAsDouble(), results, name + ".pressure_drop_bar", 0.0);
    assertNumber(line.get("flow_kg_s").getAsDouble(), results, name + ".mass_flow_kg_s", 0.0);
  }

  @Test
  void flashReplyGivesPressureAndMolarMass() {
    JsonObject results = results("runFlash",
        parse(TOOLS.runFlash(GAS, 25.0, "C", 50.0, "bara", "SRK", "TP", null, null, null)))
        .getAsJsonObject("key_results");
    assertNumber(25.0, results, "temperature_C", 1.0e-9);
    assertNumber(50.0, results, "pressure_bar", 1.0e-9);
    // 0.9 * 16.043 + 0.1 * 30.07 g/mol
    assertNumber(0.0174457, results, "molar_mass_kgmol", 1.0e-6);
    assertTrue(results.has("density_kgm3"));
    assertEquals(1, results.get("number_of_phases").getAsInt());
  }

  @ParameterizedTest
  @ValueSource(strings = {"CME", "CVD", "viscosity"})
  void pressureStepExperimentsGiveATable(String experiment) {
    JsonObject input = parse(ExampleCatalog.pvtCME());
    input.addProperty("experiment", experiment);
    JsonObject reply = parse(TOOLS.runPVT(input.toString()));
    JsonObject results = results("runPVT", reply);
    JsonObject table = results.getAsJsonArray("tables").get(0).getAsJsonObject();
    JsonArray headers = table.getAsJsonArray("headers");
    assertEquals("pressures_bara", headers.get(0).getAsString());
    assertFalse(headers.toString().contains("Yf actor"));
    assertEquals(6, table.getAsJsonArray("rows").size());
    for (JsonElement row : table.getAsJsonArray("rows")) {
      assertEquals(headers.size(), row.getAsJsonArray().size());
    }
    assertEquals(300.0, table.getAsJsonArray("rows").get(0).getAsJsonArray().get(0).getAsDouble());
    if ("CME".equals(experiment)) {
      assertTrue(headers.toString().contains("density [kg/m3]"), headers.toString());
      assertNumber(reply.getAsJsonObject("data").get("saturationPressure_bara").getAsDouble(),
          results.getAsJsonObject("key_results"), "saturation_pressure_bar", 0.0);
    }
  }

  @Test
  void separatorTestAndSaturationPressureGiveSingleValues() {
    JsonObject saturation = results("runPVT", parse(TOOLS.runPVT(ExampleCatalog.pvtSaturationPressure())))
        .getAsJsonObject("key_results");
    assertTrue(saturation.get("saturation_pressure_bar").getAsDouble() > 1.0);

    JsonObject input = parse(ExampleCatalog.pvtCME());
    input.addProperty("experiment", "separatorTest");
    input.add("experimentConfig", parse("{\"stages\":[{\"pressure_bara\":30,\"temperature_C\":40},"
        + "{\"pressure_bara\":1.01325,\"temperature_C\":15}]}"));
    JsonObject reply = parse(TOOLS.runPVT(input.toString()));
    JsonObject test = results("runPVT", reply).getAsJsonObject("key_results");
    assertNumber(reply.getAsJsonObject("data").get("totalGOR").getAsDouble(), test, "total_GOR_Sm3_m3", 0.0);
    assertTrue(test.has("stock_tank_oil_density_kg_m3"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"twoFluid", "beggsBrill"})
  void bothPipelineSolversGiveTheSameNames(String solver) {
    String pipe = "twoFluid".equals(solver) ? ExampleCatalog.pipelineMultiphase()
        : "{\"solver\":\"beggsBrill\",\"model\":\"SRK\",\"temperature_C\":40.0,\"pressure_bara\":80.0,\"components\":"
            + GAS + ",\"flowRate\":{\"value\":30000.0,\"unit\":\"kg/hr\"},"
            + "\"pipe\":{\"diameter_m\":0.254,\"length_m\":1000.0}}";
    JsonObject results = results("runPipeline", parse(TOOLS.runPipeline(pipe))).getAsJsonObject("key_results");
    assertNumber(80.0, results, "inlet_pressure_bar", 1.0e-6);
    assertNumber(80.0 - results.get("outlet_pressure_bar").getAsDouble(), results, "pressure_drop_bar", 1.0e-6);
    assertTrue(results.has("outlet_temperature_C"));
  }

  @Test
  void standardAndEconomicsRepliesGiveTheirResults() {
    JsonObject standard = results("calculateStandard", parse(TOOLS.calculateStandard(ExampleCatalog.standardISO6976())))
        .getAsJsonObject("key_results");
    assertTrue(standard.has("superiorCalorificValue_MJ_Sm3"));

    JsonObject reply = parse(TOOLS.runFieldEconomics(ExampleCatalog.economicsNorwegianNCS()));
    JsonObject economics = results("runFieldEconomics", reply).getAsJsonObject("key_results");
    JsonObject data = reply.getAsJsonObject("data");
    assertNumber(data.get("npv_Musd").getAsDouble(), economics, "npv_musd", 0.0);
    // The reply has the rate of return as a fraction.
    assertNumber(100.0 * data.get("irr").getAsDouble(), economics, "irr_pct", 1.0e-9);
    assertNumber(data.get("paybackYears").getAsDouble(), economics, "payback_years", 0.0);

    JsonObject decline = results("runFieldEconomics",
        parse(TOOLS.runFieldEconomics(ExampleCatalog.economicsDeclineCurve()))).getAsJsonObject("key_results");
    assertTrue(decline.get("total_volume_MMbbl").getAsDouble() > 1.0);
  }

  @Test
  void missingResultsAreAWarningAndAFailedSourceStaysFailed() {
    JsonObject empty = parse("{\"status\":\"success\",\"qualityGate\":{\"verdict\":\"passed\"}}");
    for (String tool : new String[] {"runProcess", "runPVT", "runPipeline", "runFieldEconomics", "runChemistry"}) {
      JsonObject response = bridge(tool, empty);
      assertEquals("warning", response.getAsJsonObject("qualityGate").get("verdict").getAsString(), tool);
      assertTrue(response.get("warnings").toString().contains("no numerical results in the output of " + tool));
      assertTrue(response.getAsJsonObject("resultsJson").get("conclusions").getAsString().contains("no numerical"));
    }
    JsonObject failed = bridge("runProcess", parse("{\"status\":\"error\",\"message\":\"No solution\"}"));
    assertEquals("failed", failed.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertFalse(failed.get("warnings").toString().contains("no numerical results"));
  }

  @Test
  void fieldsOfAnUnexpectedTypeDoNotStopTheConversion() {
    JsonObject reply = parse("{\"status\":\"success\",\"report\":\"text\",\"utilizationSnapshot\":[],\"fluid\":1,"
        + "\"data\":{\"report\":{\"S\":{\"name\":\"S\",\"conditions\":{\"overall\":{\"temperature\":"
        + "{\"value\":\"NaN\",\"unit\":\"C\"},\"pressure\":{\"value\":\"5\"}}}}}}}");
    for (String tool : new String[] {"runFlash", "runProcess", "runPVT", "runPipeline", "runFieldEconomics"}) {
      JsonObject response = bridge(tool, reply);
      assertEquals("success", response.get("status").getAsString(), response.toString());
      for (Map.Entry<String, JsonElement> result : response.getAsJsonObject("resultsJson")
          .getAsJsonObject("key_results").entrySet()) {
        assertFalse(result.getValue().toString().contains("NaN"));
      }
      assertEquals("warning", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    }
  }

  @Test
  void titleAndToolNameAreHandled() {
    JsonObject request = new JsonObject();
    request.add("toolOutput", parse(TOOLS.runProcess("{" + COMPRESSION + "}")));
    JsonObject results = parse(TOOLS.bridgeTaskWorkflow(request.toString())).getAsJsonObject("resultsJson");
    assertEquals("runProcess", results.getAsJsonObject("_meta").get("tool").getAsString());
    assertTrue(results.getAsJsonObject("key_results").has("K-1.power_kW"));
    assertFalse(results.has("task_title"));

    request.add("taskTitle", new JsonArray());
    assertEquals("error", parse(TOOLS.bridgeTaskWorkflow(request.toString())).get("status").getAsString());
  }
}
