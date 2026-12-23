package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
