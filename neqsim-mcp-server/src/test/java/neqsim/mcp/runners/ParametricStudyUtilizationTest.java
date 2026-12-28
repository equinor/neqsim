package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

/** Capacity studies hold the equipment size while the rate changes. */
class ParametricStudyUtilizationTest {
  private static final String PROCESS = "'fluid':{'model':'SRK','temperature':303.15,'pressure':20.0,"
      + "'mixingRule':'classic','components':{'methane':0.9,'ethane':0.07,'propane':0.03}},'process':["
      + "{'type':'Stream','name':'feed','properties':{'flowRate':[100000.0,'kg/hr']}},"
      + "{'type':'Separator','name':'scrubber','inlet':'feed'},"
      + "{'type':'Compressor','name':'export','inlet':'scrubber.gasOut',"
      + "'properties':{'outletPressure':[60.0,'bara'],'polytropicEfficiency':0.78}},"
      + "{'type':'Cooler','name':'cooler','inlet':'export.outlet','properties':{'outTemperature':[40.0,'C']}}]";

  private static JsonObject study(String options, String values) {
    String json = "{'baseProcess':{" + options + PROCESS + "},'sweeps':[{'address':'feed.flowRate','unit':'kg/hr',"
        + "'values':[" + values + "]}],'outputs':[{'address':'export.power','unit':'kW'}]}";
    return JsonParser.parseString(ParametricStudyRunner.run(json.replace('\'', '"'))).getAsJsonObject();
  }

  private static double utilization(JsonObject study, int index, String unit) {
    return study.getAsJsonArray("cases").get(index).getAsJsonObject().getAsJsonObject("utilization")
        .getAsJsonObject("units").getAsJsonObject(unit).get("utilizationPercent").getAsDouble();
  }

  /** The scrubber gas load follows the rate, which it only does when the vessel size is held. */
  @Test
  void sizesAreHeldThroughTheSweep() {
    JsonObject study = study("'autoSizing':{'enabled':true},", "80000,100000,130000");
    assertEquals(3, study.get("convergedCases").getAsInt(), study.toString());
    double design = utilization(study, 1, "scrubber");
    assertTrue(design > 50.0 && design <= 100.0, "at the design rate: " + design);
    assertEquals(0.8 * design, utilization(study, 0, "scrubber"), 0.01 * design);
    assertEquals(1.3 * design, utilization(study, 2, "scrubber"), 0.01 * design);
  }

  /** The rate limit is the highest sampled value without an exceeded limit. */
  @Test
  void reportsHighestRateAndWhatStopsTheNext() {
    JsonObject study = study("'autoSizing':{'enabled':true},", "90000,100000,130000");
    JsonObject limit = study.getAsJsonObject("capacityLimit");
    assertEquals(100000.0, limit.get("highestValueWithinLimits").getAsDouble(), 1e-6, study.toString());
    assertEquals(130000.0, limit.get("nextSampledValue").getAsDouble(), 1e-6);
    assertTrue(limit.get("utilizationPercent").getAsDouble() > 100.0);
    assertFalse(limit.get("nextValueStoppedBy").getAsString().isEmpty());
  }

  /** Studies without sizing keep their earlier response. */
  @Test
  void utilizationIsOptIn() {
    JsonObject study = study("", "90000,100000");
    assertFalse(study.has("capacityLimit"));
    assertFalse(study.getAsJsonArray("cases").get(0).getAsJsonObject().has("utilization"));
    assertFalse(study.getAsJsonArray("cases").get(0).getAsJsonObject().has("byTag"));
  }

  /** Runs two cases with a tagged vessel and supplied dimensions. */
  private static JsonObject taggedStudy(String tag) {
    String model = PROCESS.replace("'name':'scrubber','inlet':'feed'",
        "'name':'scrubber','tagName':'" + tag + "','inlet':'feed','properties':{'internalDiameter':4.0}");
    String json = "{'baseProcess':{" + model + "},'includeUtilization':true,'sweeps':[{'address':'feed.flowRate',"
        + "'unit':'kg/hr','values':[70000,90000]}]}";
    return JsonParser.parseString(ParametricStudyRunner.run(json.replace('\'', '"'))).getAsJsonObject();
  }

  /** Finds a named constraint without depending on map iteration order. */
  private static JsonObject constraint(JsonObject row, String name) {
    for (JsonElement item : row.getAsJsonArray("constraints")) {
      if (name.equals(item.getAsJsonObject().get("name").getAsString())) {
        return item.getAsJsonObject();
      }
    }
    throw new AssertionError("Missing constraint " + name);
  }

  @Test
  void tagsLinkCaseSpecificReadingsToNativeLimitsAndBalanceEvidence() {
    JsonObject result = taggedStudy("V-101");
    double prior = 0.0;
    for (JsonElement entry : result.getAsJsonArray("cases")) {
      JsonObject point = entry.getAsJsonObject();
      assertTrue(point.get("converged").getAsBoolean(), point::toString);
      assertEquals("reported", point.get("tagReportStatus").getAsString());
      JsonObject byTag = point.getAsJsonObject("byTag");
      JsonObject vessel = byTag.getAsJsonArray("V-101").get(0).getAsJsonObject();
      assertEquals("scrubber", vessel.get("name").getAsString());
      assertEquals("tagName", vessel.get("keySource").getAsString());
      assertTrue(point.getAsJsonObject("utilization").getAsJsonObject("units").has("scrubber"));
      JsonObject load = constraint(vessel, "gasLoadFactor");
      assertEquals("evaluated", load.get("status").getAsString());
      assertEquals("m/s", load.get("unit").getAsString());
      assertTrue(load.get("applicableLimit").getAsDouble() > 0.0);
      assertTrue(load.has("basis") && load.has("applicableLimitSource"));
      assertTrue(load.get("current").getAsDouble() > prior);
      prior = load.get("current").getAsDouble();
      JsonObject inactive = constraint(vessel, "oilRetentionTime");
      assertEquals("not_evaluated", inactive.get("status").getAsString());
      assertFalse(inactive.has("current") || inactive.has("utilizationPercent"));
      assertEquals("kg/sec", vessel.getAsJsonObject("massBalance").get("unit").getAsString());
      assertEquals(0.0, vessel.getAsJsonObject("massBalance").get("absoluteError").getAsDouble(), 1e-7);
      assertEquals("not_evaluated", point.get("energyBalanceStatus").getAsString());
      JsonObject stream = byTag.getAsJsonArray("feed").get(0).getAsJsonObject();
      assertEquals("name", stream.get("keySource").getAsString());
      assertEquals("not_evaluated", stream.get("capacityStatus").getAsString());
    }
  }

  @Test
  void tagAndFallbackNameCollisionKeepBothUnits() {
    JsonObject result = taggedStudy("feed");
    JsonArray rows = result.getAsJsonArray("cases").get(0).getAsJsonObject().getAsJsonObject("byTag")
        .getAsJsonArray("feed");
    assertEquals(2, rows.size());
    assertEquals("feed", rows.get(0).getAsJsonObject().get("name").getAsString());
    assertEquals("scrubber", rows.get(1).getAsJsonObject().get("name").getAsString());
  }

  @Test
  void omittedDetailNeverChangesSummaryOrCaseValidity() {
    JsonObject point = taggedStudy("V-101").getAsJsonArray("cases").get(0).getAsJsonObject();
    JsonObject summary = point.getAsJsonObject("utilization").deepCopy();
    boolean valid = point.get("valid").getAsBoolean();
    assertEquals(0, ParametricStudyRunner.limitTagReport(point, 1));
    assertEquals("omitted_size_limit", point.get("tagReportStatus").getAsString());
    assertFalse(point.has("byTag"));
    assertEquals(summary, point.getAsJsonObject("utilization"));
    assertEquals(valid, point.get("valid").getAsBoolean());
  }

  /** Utilization of equipment without dimensions is flagged, and sizing removes the warning. */
  @Test
  void processRunWarnsWhenEquipmentIsNotSized() {
    String unsized = ProcessRunner.run(("{" + PROCESS + "}").replace('\'', '"'));
    assertTrue(unsized.contains("not meaningful for scrubber, export."), unsized);
    String supplied = ProcessRunner.run(("{" + PROCESS + "}")
        .replace("'inlet':'feed'}", "'inlet':'feed','properties':{'internalDiameter':1.5}}").replace('\'', '"'));
    assertTrue(supplied.contains("not meaningful for export."), supplied);
    String sized = ProcessRunner.run(("{'autoSizing':{'enabled':true}," + PROCESS + "}").replace('\'', '"'));
    assertFalse(sized.contains("EQUIPMENT_NOT_SIZED"), sized);
  }
}
