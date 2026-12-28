package neqsim.process.operations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests how the water hammer study handles the valve schedule and boiling.
 *
 * @author ESOL
 */
class WaterHammerStudyTest {
  /**
   * Runs the oil line case: 600 t/h, 6 km, 0.3 m, wave speed 1050 m/s, design pressure 50 bara.
   *
   * @param extra JSON members that are added to the input
   * @return study result
   */
  private static JsonObject oilLine(String extra) {
    return run("{\"components\": {\"n-hexane\": 0.15, \"n-heptane\": 0.25, \"nC10\": 0.60}, \"model\": \"SRK\","
        + "\"temperature_C\": 30, \"pressure_bara\": 30, \"flowRate\": {\"value\": 600000, \"unit\": \"kg/hr\"},"
        + "\"designPressure_bara\": 50, \"pipe\": {\"length_m\": 6000, \"diameter_m\": 0.3,"
        + "\"wallThickness_m\": 0.0127, \"roughness_m\": 4.5e-5, \"numberOfNodes\": 121, \"waveSpeed_m_s\": 1050},"
        + extra + "}");
  }

  /**
   * Runs a study.
   *
   * @param json study input
   * @return study result
   */
  private static JsonObject run(String json) {
    return JsonParser.parseString(WaterHammerStudy.run(json)).getAsJsonObject();
  }

  /**
   * Writes a schedule with one valve closure.
   *
   * @param start start time in seconds
   * @param duration duration in seconds
   * @return JSON member
   */
  private static String closure(double start, double duration) {
    return "\"eventSchedule\": [{\"type\": \"VALVE_CLOSURE\", \"startTime_s\": " + start + ", \"duration_s\": "
        + duration + ", \"startOpening\": 1, \"endOpening\": 0}]";
  }

  /**
   * Reads the valve opening at the end of the study.
   *
   * @param result study result
   * @return opening fraction
   */
  private static double finalOpening(JsonObject result) {
    JsonArray opening = result.getAsJsonObject("timeSeries").getAsJsonArray("valveOpening");
    return opening.get(opening.size() - 1).getAsDouble();
  }

  @Test
  void shortTimeStepsGiveAWarning() {
    JsonObject normal = oilLine(closure(0.1, 0.1));
    JsonObject shortSteps = oilLine(closure(0.1, 0.1) + ", \"timeStep_s\": 0.01");

    assertEquals(0.9, normal.getAsJsonObject("validation").get("averageCourantNumber").getAsDouble(), 0.01);
    assertFalse(normal.get("warnings").toString().contains("smears the wave front"));
    assertEquals(0.21, shortSteps.getAsJsonObject("validation").get("averageCourantNumber").getAsDouble(), 0.005);
    assertTrue(shortSteps.get("warnings").toString().contains("smears the wave front"));
  }

  @Test
  void defaultSimulationTimeCoversALateClosure() {
    JsonObject result = oilLine(closure(50, 1));

    assertEquals(0.0, finalOpening(result));
    assertEquals(53.3, result.getAsJsonObject("keyResults").get("maxPressure_bara").getAsDouble(), 1.0);
    assertEquals("fast_closure", result.getAsJsonObject("keyResults").get("closureRegime").getAsString());
    assertTrue(result.getAsJsonObject("validation").get("designPressureExceeded").getAsBoolean());
    assertTrue(result.getAsJsonObject("validation").get("valveEventsCovered").getAsBoolean());
    assertFalse(result.has("qualityGate"));
  }

  @ParameterizedTest
  @ValueSource(doubles = {40.0, 55.0})
  void tooShortSimulationDoesNotPass(double simulationTime) {
    JsonObject result = oilLine(closure(50, 1) + ", \"simulationTime_s\": " + simulationTime);

    assertFalse(result.getAsJsonObject("validation").get("valveEventsCovered").getAsBoolean());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.get("warnings").toString().contains("The highest pressure can be higher"));
  }

  @Test
  void slowClosureIsTheSameForBothInputs() {
    JsonObject event = oilLine(closure(0, 60));
    JsonObject shortcut = oilLine("\"closureTime_s\": 60");

    for (JsonObject result : new JsonObject[] {event, shortcut}) {
      assertEquals("slow_closure", result.getAsJsonObject("keyResults").get("closureRegime").getAsString());
      assertEquals(33.3, result.getAsJsonObject("keyResults").get("maxPressure_bara").getAsDouble(), 0.5);
      assertEquals(0.0, finalOpening(result));
    }
  }

  @Test
  void startOpeningDefaultsToTheOpeningBeforeTheEvent() {
    JsonObject explicit = oilLine(closure(0, 30));
    JsonObject implicit = oilLine("\"eventSchedule\": [{\"duration_s\": 30}]");

    assertEquals(explicit.getAsJsonObject("timeSeries").get("valveOpening"),
        implicit.getAsJsonObject("timeSeries").get("valveOpening"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"\"closureTime_s\": 30", "\"duration_s\": -5"})
  void missingOrNegativeDurationIsRefused(String duration) {
    JsonObject result = oilLine("\"eventSchedule\": [{" + duration + "}]");

    assertEquals("error", result.get("status").getAsString());
    assertTrue(result.get("message").getAsString().contains("duration_s"));
  }

  /**
   * Checks that earlier events cannot override a later command.
   *
   * @param start second start time, before the first event or during it
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.0, 6.0})
  void ambiguousValveSchedulesAreRefused(double start) {
    JsonObject result = oilLine("\"eventSchedule\":[{\"type\":\"VALVE_OPENING\",\"startTime_s\":5,\"duration_s\":2},"
        + "{\"startTime_s\":" + start + ",\"duration_s\":1}]");
    assertEquals("error", result.get("status").getAsString());
    assertTrue(result.get("message").getAsString().contains("startTime_s"));
  }

  /**
   * Checks both opening fields including their fraction aliases.
   *
   * @param opening invalid opening member
   */
  @ParameterizedTest
  @ValueSource(strings = {"\"startOpening\":-0.1", "\"endOpeningFraction\":1.1"})
  void invalidValveOpeningsAreRefused(String opening) {
    JsonObject result = oilLine("\"eventSchedule\":[{\"duration_s\":1," + opening + "}]");
    assertEquals("error", result.get("status").getAsString());
    assertTrue(result.get("message").getAsString().contains("opening"));
  }

  @Test
  void unknownEventFieldGivesAWarning() {
    JsonObject result = oilLine("\"eventSchedule\": [{\"duration_s\": 5, \"delay_s\": 3}]");

    assertTrue(result.get("warnings").toString().contains("Unknown field 'delay_s'"));
  }

  @Test
  void boilingPropaneIsReported() {
    String line = "{\"components\": {\"propane\": 1.0}, \"temperature_C\": 20, \"pressure_bara\": %s,"
        + "\"flowRate\": {\"value\": 200000, \"unit\": \"kg/hr\"}, \"pipe\": {\"length_m\": 2000, "
        + "\"diameter_m\": 0.25, \"wallThickness_m\": 0.0127, \"numberOfNodes\": 81, \"waveSpeed_m_s\": 800},"
        + "\"valveBackPressure_bara\": 9.0, " + closure(1, 1) + "}";
    JsonObject low = run(String.format(line, "12.5"));
    JsonObject high = run(String.format(line, "20"));

    JsonObject check = low.getAsJsonObject("validation").getAsJsonObject("vaporPressureCheck");
    assertEquals("FAIL", check.get("status").getAsString());
    // Propane at 20 C: 8.36 bara (CoolProp).
    assertEquals(8.36, check.get("bubblePointPressure_bara").getAsDouble(), 0.2);
    assertTrue(check.get("firstTimeBelow_s").getAsDouble() > 1.0);
    assertTrue(low.get("warnings").toString().contains("The liquid would boil"));
    assertEquals("warning", low.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals("PASS",
        high.getAsJsonObject("validation").getAsJsonObject("vaporPressureCheck").get("status").getAsString());
  }
}
