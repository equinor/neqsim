package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.model.FieldUnits;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Software-contract tests for the paired reporting and task-workflow handoff surfaces.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ReportRunnerTest {

  @Test
  void structuredReportPreservesMetadataTablesChartsAndSummary() {
    String request = "{\"reportType\":\"custom\",\"title\":\"Compression review\","
        + "\"author\":\"Contract test\",\"includeValidation\":false,\"data\":{"
        + "\"temperature_C\":25.0,\"pressure_bar\":50.0,"
        + "\"curve\":[1.0,2.0,3.0],\"conclusions\":\"Synthetic evidence only.\"}}";

    JsonObject report = JsonParser.parseString(ReportRunner.run(request)).getAsJsonObject();

    assertFalse(report.has("status"));
    assertEquals("Compression review", report.get("title").getAsString());
    assertEquals("Contract test", report.get("author").getAsString());
    assertEquals("custom", report.get("reportType").getAsString());
    assertFalse(report.get("generatedAt").getAsString().isEmpty());
    assertTrue(report.get("markdown").getAsString().contains("# Compression review"));
    assertTrue(report.get("markdown").getAsString().contains("Synthetic evidence only."));
    assertEquals(1, report.getAsJsonArray("tables").size());
    assertEquals(1, report.getAsJsonArray("chartData").size());
    assertEquals("curve", report.getAsJsonArray("chartData").get(0).getAsJsonObject().get("name").getAsString());
    assertFalse(report.has("validation"));

    JsonObject summary = report.getAsJsonObject("summary");
    assertEquals(2, summary.get("numericFields").getAsInt());
    assertEquals(0, summary.get("objectFields").getAsInt());
    assertEquals(1, summary.get("arrayFields").getAsInt());
    assertEquals(4, summary.get("totalFields").getAsInt());

    JsonArray rows = report.getAsJsonArray("tables").get(0).getAsJsonObject().getAsJsonArray("rows");
    assertEquals("temperature_C", rows.get(0).getAsJsonArray().get(0).getAsString());
    assertEquals("C", rows.get(0).getAsJsonArray().get(2).getAsString());
    assertEquals("bar", rows.get(1).getAsJsonArray().get(2).getAsString());
    assertFalse(report.has("warnings"));
  }

  @Test
  void reportOptionalSectionsFollowRequestFlags() {
    JsonObject report = JsonParser
        .parseString(
            ReportRunner.run("{\"includeChartData\":false,\"includeValidation\":false,\"data\":{\"power_kW\":1}}"))
        .getAsJsonObject();

    assertFalse(report.has("chartData"));
    assertFalse(report.has("validation"));
    assertTrue(report.has("tables"));
    assertTrue(report.has("summary"));
  }

  /**
   * Reports the shipped examples from the reply of each tool, and from the results in it.
   *
   * @param runner runner that makes the reply
   * @param category example category
   * @param name example name
   * @param expected text that must be in the results
   */
  @ParameterizedTest
  @CsvSource({"process, simple-separation, '| HP Sep, gas | 25 | 50 | 10000 |'",
      "pvt, cme-oil, saturationPressure_bara | 207.97", "flash, tp-simple-gas, density | 43.4168 | kg/m3",
      "pipeline, multiphase-flow, pressureDropBar", "flow-assurance, hydrate-risk, overallRisk | CRITICAL",
      "standards, iso6976-gas, superiorCalorificValue_MJ_Sm3 | 40.1564", "economics, norwegian-ncs, npv_Musd",
      "reservoir, gas-depletion, reservoirPressure_bara", "batch, temperature-sweep, density",
      "water-hammer, valve-closure, maxPressure_bara"})
  void toolRepliesGiveResults(String category, String name, String expected) {
    String example = ExampleCatalog.getExample(category, name);
    String source;
    switch (category) {
    case "process":
      source = ProcessRunner.run(example);
      break;
    case "pvt":
      source = PVTRunner.run(example);
      break;
    case "flash":
      source = FlashRunner.run(example);
      break;
    case "pipeline":
      source = PipelineRunner.run(example);
      break;
    case "flow-assurance":
      source = FlowAssuranceRunner.run(example);
      break;
    case "standards":
      source = StandardsRunner.run(example);
      break;
    case "economics":
      source = FieldDevelopmentRunner.run(example);
      break;
    case "reservoir":
      source = ReservoirRunner.run(example);
      break;
    case "batch":
      source = BatchRunner.run(example);
      break;
    default:
      source = WaterHammerRunner.run(example);
      break;
    }
    JsonObject reply = JsonParser.parseString(source).getAsJsonObject();
    checkReport(reply, expected);
    if (reply.has("data")) {
      JsonObject payload = reply.getAsJsonObject("data");
      if ("batch".equals(category)) {
        assertFalse(payload.has("results"));
        checkReport(payload, "totalCases | 3");
      } else {
        checkReport(payload, expected);
      }
    }
  }

  /**
   * Makes a report and checks its result section.
   *
   * @param data data to report
   * @param expected text that must be in the results
   */
  private static void checkReport(JsonObject data, String expected) {
    JsonObject request = new JsonObject();
    request.add("data", data);
    JsonObject report = JsonParser.parseString(ReportRunner.run(request.toString())).getAsJsonObject();
    assertTrue(report.has("markdown"), report.toString());
    String text = report.get("markdown").getAsString();
    String results = text.substring(text.indexOf("## 2. Results"), text.indexOf("## 3. Checks"));
    assertTrue(results.contains(expected), results);
    assertFalse(text.contains("within expected ranges"));
    assertTrue(text.contains("No conclusions are given"));
  }

  @Test
  void failedOrEmptySourceGivesNoReport() {
    String failed = ReportRunner.run("{\"data\":{\"status\":\"error\",\"message\":\"did not converge\"}}");
    assertTrue(failed.contains("SOURCE_FAILED") && failed.contains("did not converge"), failed);
    assertTrue(ReportRunner.run("{\"data\":{}}").contains("NO_RESULTS"));
    assertTrue(ReportRunner.run("{\"data\":{\"status\":\"success\"}}").contains("NO_RESULTS"));
  }

  @Test
  void warningsOfTheSourceAreInTheReport() {
    JsonObject report = JsonParser
        .parseString(ReportRunner.run("{\"data\":{\"status\":\"success\",\"power_kW\":5,"
            + "\"warnings\":[\"outside the map\"],\"qualityGate\":{\"verdict\":\"failed\",\"summary\":\"surge\"}}}"))
        .getAsJsonObject();
    assertEquals("failed", report.getAsJsonObject("qualityGate").get("verdict").getAsString());
    String text = report.get("markdown").getAsString();
    assertTrue(text.contains("- outside the map") && text.contains("- Quality gate failed: surge"));
  }

  /** The unit column says what the field names say, and the text of the report says the same as the table. */
  @Test
  void unitsComeFromTheFieldNames() {
    JsonObject report = report("{\"data\":{\"gas_temperature_K\":310.0,\"pipe_diameter_mm\":254.0,"
        + "\"pressure_kPa\":4000.0,\"polytropic_efficiency\":0.78,\"duty_MW\":12.4,\"flow_kg_s\":35.2,"
        + "\"water_content_lb_per_MMscf\":7.5,\"dew_point_C\":-18.0,\"volume_m3\":48.0}}");
    String[][] expected = {{"gas_temperature_K", "K"}, {"pipe_diameter_mm", "mm"}, {"pressure_kPa", "kPa"},
        {"polytropic_efficiency", ""}, {"duty_MW", "MW"}, {"flow_kg_s", "kg/s"},
        {"water_content_lb_per_MMscf", "lb/MMscf"}, {"dew_point_C", "C"}, {"volume_m3", "m3"}};
    for (String[] field : expected) {
      assertEquals(field[1], unitInTable(report, field[0]), field[0]);
    }
    String text = report.get("markdown").getAsString();
    assertTrue(text.contains("| gas_temperature_K | 310 | K |"), text);
    assertTrue(text.contains("| flow_kg_s | 35.2 | kg/s |"), text);
    assertFalse(report.has("warnings"));
  }

  /**
   * Names with a plain unit, most of them from NeqSim replies.
   *
   * @param name field name
   * @param unit unit that the name states
   */
  @ParameterizedTest
  @CsvSource({"gas_temperature_K, K", "temperature_c, C", "outletTemperatureC, C", "pressure_kPa, kPa",
      "PRESSURE_BARA, bara", "pressureDropBar, bar", "designPressureBarg, barg", "pipe_diameter_mm, mm",
      "wallThicknessMm, mm", "diameter_in, inch", "pipeLengthM, m", "liquidInventoryM3, m3", "duty_MW, MW",
      "shaftPowerKW, kW", "power_mW, mW", "flow_kg_s, kg/s", "flow_kg_h, kg/hr", "flowRate_kg_hr, kg/hr",
      "sandRate_kgPerDay, kg/day", "peakMassFlowKgPerS, kg/s", "minimumFlowKgPerSec, kg/s", "flow_m3hr, m3/hr",
      "gasRate_Sm3_day, Sm3/day", "gasFlowMSm3PerDay, MSm3/day", "density_kgm3, kg/m3", "impliedUpperKgPerM3, kg/m3",
      "waveSpeed_m_s, m/s", "mixtureVelocityMS, m/s", "computation_time_ms, ms", "water_content_lb_per_MMscf, lb/MMscf",
      "superiorCalorificValue_MJ_Sm3, MJ/Sm3", "wobbeIndex_MJperNm3, MJ/Nm3", "specificHeat_J_kg_K, J/(kg·K)",
      "Cp_J_kgK, J/(kg·K)", "overallUValue_W_m2K, W/(m2·K)", "tubeSideHTC_Wpm2K, W/(m2·K)", "viscosity_Pa_s, Pa·s",
      "axialResistanceNPerM, N/m", "designTorque_Nm, N·m", "co2Purity_molPct, mol%", "nh3Concentration_wtPct, wt%",
      "utilizationPercent, %", "breakevenOilPrice_usdPerBbl, USD/bbl", "npv_Musd, MUSD", "time_hours, hr",
      "pressure_bara_max, bara", "pressure (bara), bara", "filmCoefficientMinWPerM2K, W/(m2·K)"})
  void readsTheUnitOfTheName(String name, String unit) {
    assertEquals(unit, FieldUnits.fromName(name));
  }

  /**
   * Names without a unit, with letters that only look like one, and with units that can be read in two ways.
   *
   * @param name field name
   */
  @ParameterizedTest
  @ValueSource(strings = {"", "_", "K", "m", "temperature", "pressure", "maxPressure", "pressure_min", "pressure_in",
      "gas_MW", "phaseS", "stateH", "fetkovichN", "sorbentPoreRadiusNm", "velocity_K", "sodiumChloride40C", "timeOfDay",
      "momentum_kg_m_s", "surfaceTension_N_m", "energy_kW_hr", "temperature_C_min", "carbonIntensity_kgCO2_per_kgH2",
      "initiatingEventFrequency_per_year", "gasCp", "numberOfPhases", "coatingPrice_USDm3"})
  void givesNoUnitWhenTheNameDoesNotSayIt(String name) {
    assertEquals("", FieldUnits.fromName(name));
  }

  /** Quantities need a unit, plain numbers and counts do not. */
  @Test
  void tellsWhichFieldsLackAUnit() {
    for (String name : new String[] {"temperature", "outletPressure", "mass flow", "duty", "PIPE_LENGTH",
        "pressure_min"}) {
      assertTrue(FieldUnits.lacksUnit(name, 5.0), name);
    }
    for (String name : new String[] {"temperature_K", "relativeDensity", "pressureRatio", "velocityMargin", "stages",
        "pressureImpulse_kg_m_s", "powerFactor"}) {
      assertFalse(FieldUnits.lacksUnit(name, 5.0), name);
    }
    assertFalse(FieldUnits.lacksUnit("polytropicEfficiency", 0.78));
    assertTrue(FieldUnits.lacksUnit("polytropicEfficiency", 78.0));
  }

  /** A quantity without a unit is marked and warned about. No unit is made up for it. */
  @Test
  void missingUnitIsToldAndNotGuessed() {
    JsonObject report = report(
        "{\"data\":{\"temperature\":310.0,\"efficiency\":78.0,\"relativeDensity\":0.62," + "\"stages\":3}}");
    assertEquals("not stated", unitInTable(report, "temperature"));
    assertEquals("not stated", unitInTable(report, "efficiency"));
    assertEquals("", unitInTable(report, "relativeDensity"));
    assertEquals("", unitInTable(report, "stages"));
    assertEquals("warning", report.getAsJsonObject("qualityGate").get("verdict").getAsString());
    String text = report.get("markdown").getAsString();
    assertTrue(text.contains("- The unit is not stated for temperature, efficiency."), text);
  }

  /** The units of the caller win over the names, for one field by its path and for all fields with a name. */
  @Test
  void unitsOfTheCallerWin() {
    JsonObject report = report("{\"units\":{\"trykk\":\"barg\",\"well.temperature\":\"K\",\"level_m\":\"m LAT\"},"
        + "\"data\":{\"trykk\":12.0,\"level_m\":3.0,\"well\":{\"trykk\":80.0,\"temperature\":350.0},"
        + "\"cases\":[{\"trykk\":1.0},{\"trykk\":2.0}]}}");
    assertEquals("barg", unitInTable(report, "trykk"));
    assertEquals("m LAT", unitInTable(report, "level_m"));
    assertEquals("barg", unitInTable(report, "well.trykk"));
    assertEquals("K", unitInTable(report, "well.temperature"));
    assertFalse(report.has("warnings"));
    String text = report.get("markdown").getAsString();
    assertTrue(text.contains("| temperature | 350 | K |"), text);
    assertTrue(text.contains("| trykk (barg) |"), text);
  }

  /** Caller units override a value/unit pair consistently in structured and Markdown reports. */
  @Test
  void callerUnitOverridesAnExplicitValueUnitPair() {
    JsonObject report = report("{\"units\":{\"level\":\"m\",\"well.pressure.value\":\"kPa\"},"
        + "\"data\":{\"level\":{\"value\":2.0,\"unit\":\"ft\"},"
        + "\"well\":{\"pressure\":{\"value\":4000.0,\"unit\":\"bara\"}}}}");
    assertEquals("m", unitInTable(report, "level.value"));
    assertEquals("kPa", unitInTable(report, "well.pressure.value"));
    assertFalse(report.has("warnings"), report.toString());
    String text = report.get("markdown").getAsString();
    assertTrue(text.contains("| level | 2 | m |"), text);
    assertTrue(text.contains("| pressure | 4000 | kPa |"), text);
  }

  /** Missing units are stated in both report formats, never replaced by a numerical conversion. */
  @Test
  void missingUnitAppearsInMarkdownAsWellAsTheTable() {
    JsonObject report = report("{\"data\":{\"pressure\":4000.0,\"polytropic_efficiency\":0.78}}");
    assertEquals("not stated", unitInTable(report, "pressure"));
    assertTrue(report.get("markdown").getAsString().contains("| pressure | 4000 | not stated |"));
    assertEquals("warning", report.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** SI prefixes are case-sensitive: milli and mega differ by nine orders of magnitude. */
  @Test
  void siPrefixCaseCannotSilentlyChangeTheMagnitude() {
    JsonObject report = report("{\"data\":{\"power_mW\":5.0,\"power_MW\":5.0,\"pressure_mPa\":5.0,"
        + "\"pressure_MPa\":5.0,\"power_mw\":5.0,\"pressure_mpa\":5.0}}");
    assertEquals("mW", unitInTable(report, "power_mW"));
    assertEquals("MW", unitInTable(report, "power_MW"));
    assertEquals("mPa", unitInTable(report, "pressure_mPa"));
    assertEquals("MPa", unitInTable(report, "pressure_MPa"));
    assertEquals("not stated", unitInTable(report, "power_mw"));
    assertEquals("not stated", unitInTable(report, "pressure_mpa"));
    assertEquals("warning", report.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** A misspelled name in the units is told, and units of another type are refused. */
  @Test
  void wrongUnitsOfTheCallerAreTold() {
    JsonObject report = report("{\"units\":{\"presure\":\"bara\"},\"data\":{\"pressure\":12.0}}");
    assertTrue(report.get("warnings").toString().contains("not in the results: presure"), report.toString());
    assertEquals("not stated", unitInTable(report, "pressure"));
    assertReportError(ReportRunner.run("{\"units\":[\"bara\"],\"data\":{\"pressure\":12.0}}"));
    assertReportError(ReportRunner.run("{\"units\":{\"pressure\":1},\"data\":{\"pressure\":12.0}}"));
    assertReportError(ReportRunner.run("{\"units\":{\"pressure\":\" \"},\"data\":{\"pressure\":12.0}}"));
  }

  /** Units in the data are used: beside a value, and for the plain numbers of a process definition. */
  @Test
  void unitsInTheDataAreUsed() {
    JsonObject report = report("{\"data\":{\"level\":{\"value\":2.0,\"unit\":\"ft\"},"
        + "\"group\":{\"pressure\":5.0,\"units\":{\"pressure\":\"psia\"}},"
        + "\"processDefinition\":{\"fluid\":{\"temperature\":298.15,\"pressure\":50.0}}}}");
    assertEquals("ft", unitInTable(report, "level.value"));
    assertEquals("psia", unitInTable(report, "group.pressure"));
    assertEquals("K", unitInTable(report, "processDefinition.fluid.temperature"));
    assertEquals("bara", unitInTable(report, "processDefinition.fluid.pressure"));
    assertFalse(report.has("warnings"));
  }

  /**
   * Makes a report.
   *
   * @param request report request
   * @return report
   */
  private static JsonObject report(String request) {
    return JsonParser.parseString(ReportRunner.run(request)).getAsJsonObject();
  }

  /**
   * Reads the unit column.
   *
   * @param report report
   * @param field path of the field
   * @return unit of the field
   */
  private static String unitInTable(JsonObject report, String field) {
    for (JsonElement row : report.getAsJsonArray("tables").get(0).getAsJsonObject().getAsJsonArray("rows")) {
      if (field.equals(row.getAsJsonArray().get(0).getAsString())) {
        return row.getAsJsonArray().get(2).getAsString();
      }
    }
    throw new AssertionError("No row for " + field + " in " + report);
  }

  @Test
  void shippedExampleRuns() {
    JsonObject arguments = JsonParser.parseString(ExampleCatalog.getToolExample("generate_report")).getAsJsonObject()
        .getAsJsonObject("arguments");
    JsonObject report = JsonParser.parseString(ReportRunner.run(arguments.get("reportJson").toString()))
        .getAsJsonObject();
    assertTrue(report.get("markdown").getAsString().contains("The power is below the 5 MW of the driver."));
  }

  @Test
  void reportInputFailuresAreStructuredAndFailClosed() {
    assertReportError(ReportRunner.run(null));
    assertReportError(ReportRunner.run("{bad json}"));
    assertReportError(ReportRunner.run("[]"));
  }

  @Test
  void taskWorkflowBridgeCreatesResultsJsonWithProvenance() {
    String request = "{\"action\":\"toResultsJson\",\"sourceRunner\":\"runFlash\","
        + "\"approach\":\"Synthetic SRK handoff\",\"conclusions\":\"Contract shape only\","
        + "\"toolOutput\":{\"status\":\"success\",\"fluid\":{"
        + "\"conditions\":{\"temperature_K\":300.0,\"pressure_bara\":42.0},"
        + "\"properties\":{\"density_kgm3\":10.5,\"molarMass_kgmol\":0.020}}," + "\"flash\":{\"numberOfPhases\":2}}}";

    JsonObject response = JsonParser.parseString(TaskWorkflowBridge.run(request)).getAsJsonObject();

    assertEquals("success", response.get("status").getAsString());
    JsonObject results = response.getAsJsonObject("resultsJson");
    JsonObject keyResults = results.getAsJsonObject("key_results");
    assertEquals(26.85, keyResults.get("temperature_C").getAsDouble(), 1.0e-10);
    assertEquals(42.0, keyResults.get("pressure_bar").getAsDouble(), 0.0);
    assertEquals(10.5, keyResults.get("density_kgm3").getAsDouble(), 0.0);
    assertEquals(2, keyResults.get("number_of_phases").getAsInt());
    assertEquals("success", results.getAsJsonObject("validation").get("status").getAsString());
    assertTrue(results.getAsJsonObject("validation").get("acceptance_criteria_met").getAsBoolean());
    assertEquals("Synthetic SRK handoff", results.get("approach").getAsString());
    assertEquals("Contract shape only", results.get("conclusions").getAsString());
    assertTrue(results.get("figure_captions").isJsonObject());
    assertTrue(results.get("figure_discussion").isJsonArray());
    assertTrue(results.get("equations").isJsonArray());
    assertTrue(results.get("tables").isJsonArray());
    assertTrue(results.get("references").isJsonArray());
    assertEquals("neqsim-mcp-server", results.getAsJsonObject("_meta").get("source").getAsString());
    assertEquals("runFlash", results.getAsJsonObject("_meta").get("tool").getAsString());
    assertEquals("TaskWorkflowBridge", results.getAsJsonObject("_meta").get("generated_by").getAsString());
  }

  @Test
  void taskWorkflowBridgePublishesSchemaAndRejectsInvalidRequests() {
    JsonObject schema = JsonParser.parseString(TaskWorkflowBridge.run("{\"action\":\"getSchema\"}")).getAsJsonObject();
    assertEquals("success", schema.get("status").getAsString());
    for (String field : new String[] {"key_results", "validation", "approach", "conclusions", "uncertainty",
        "risk_evaluation", "benchmark_validation"}) {
      assertTrue(schema.getAsJsonObject("fields").has(field), "Missing schema field " + field);
    }

    assertBridgeError(TaskWorkflowBridge.run(null));
    assertBridgeError(TaskWorkflowBridge.run("{bad json}"));
    assertBridgeError(TaskWorkflowBridge.run("{\"action\":\"unknown\"}"));
    assertBridgeError(TaskWorkflowBridge.run("{\"action\":\"toResultsJson\"}"));
  }

  private static void assertReportError(String result) {
    assertNotNull(result);
    JsonObject error = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", error.get("status").getAsString());
    assertEquals("REPORT_ERROR", error.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  private static void assertBridgeError(String result) {
    assertNotNull(result);
    JsonObject error = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", error.get("status").getAsString());
    assertFalse(error.get("message").getAsString().isEmpty());
  }
}
