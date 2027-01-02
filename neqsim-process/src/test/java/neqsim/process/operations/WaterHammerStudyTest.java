package neqsim.process.operations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

  /**
   * Synthetic forward-pump coastdown reported in EvenSol/NeqSim-Colab#969.
   *
   * @param speed final prescribed speed in rpm
   * @param duration planned duration in seconds
   * @return study result
   */
  private static JsonObject pumpCoastdown(double speed, double duration) {
    return run("""
        {"studyName":"synthetic pump coastdown","temperature_C":20,
         "flowRate":{"value":40.0,"unit":"kg/sec"},
         "pipe":{"length_m":1500,"diameter_m":0.25,"numberOfNodes":101,"waveSpeed_m_s":1200},
         "upstreamBoundary":"PUMP","downstreamBoundary":"RESERVOIR","eventSchedule":[],
         "simulationTime_s":%s,"timeStep_s":0.004,
         "pumpBoundary":{"referenceSpeed_rpm":1500,"flow_m3_hr":[0,72,144,216],"head":[180,170,140,90],
           "efficiency_percent":[60,75,78,70],"headUnit":"meter","minimumSpeed_rpm":150,"maximumSpeed_rpm":1650,
           "time_s":[0,2,%s],"actualSpeed_rpm":[1500,%s,%s],"suctionPressure_bara":8.0,
           "provenance":"synthetic curve from Colab issue 969"}}
        """.formatted(duration, duration, speed, speed));
  }

  /**
   * The water line of EvenSol/NeqSim-Colab#1029: 1500 m of 0.25 m with 200 m3/hr from 30 bara.
   *
   * @param elevation outlet elevation above the inlet in m
   * @param events JSON list of valve events
   * @return study result
   */
  private static JsonObject waterLine(double elevation, String events) {
    return run("""
        {"components":{"water":1.0},"model":"SRK","temperature_C":20,"pressure_bara":30,
         "flowRate":{"value":200,"unit":"m3/hr"},"designPressure_bara":80,
         "pipe":{"length_m":1500,"diameter_m":0.25,"wallThickness_m":0.012,"roughness_m":4.5e-5,"elevation_m":%s},
         "eventSchedule":%s,"simulationTime_s":20,"timeStep_s":0.002}
        """.formatted(elevation, events));
  }

  /**
   * The static head of a climbing line must not be counted as surge.
   *
   * @param elevation outlet elevation above the inlet in m
   */
  @ParameterizedTest
  @ValueSource(doubles = {-120.0, 0.0, 30.0, 60.0, 120.0})
  void surgeDoesNotDependOnTheElevationOfTheOutlet(double elevation) {
    JsonObject result = waterLine(elevation, "[{\"startTime_s\":1,\"duration_s\":2}]");
    JsonObject key = result.getAsJsonObject("keyResults");
    double surge = key.get("pressureSurge_bar").getAsDouble();

    assertEquals(15.56, surge, 0.02);
    assertEquals(15.2755, key.get("joukowskySurgeEstimate_bar").getAsDouble(), 0.001);
    assertEquals(surge, key.get("outletPressureSurge_bar").getAsDouble(), 0.01);
    assertTrue(key.get("pressureSurgeLocation_m").getAsDouble() > 1400.0);
    assertTrue(key.get("pressureSurgeBasis").getAsString().contains("before the event"));

    double highestOutlet = Double.NEGATIVE_INFINITY;
    for (JsonElement sample : result.getAsJsonObject("timeSeries").getAsJsonArray("outletPressure_bara")) {
      highestOutlet = Math.max(highestOutlet, sample.getAsDouble());
    }
    assertEquals(highestOutlet - key.get("initialOutletPressure_bara").getAsDouble(),
        key.get("outletPressureSurge_bar").getAsDouble(), 0.01);
  }

  @Test
  void lineWithoutAnEventHasNoSurge() {
    JsonObject key = waterLine(120.0, "[]").getAsJsonObject("keyResults");

    assertTrue(key.get("maxPressure_bara").getAsDouble() > key.get("initialOutletPressure_bara").getAsDouble() + 10.0);
    assertEquals(0.0, key.get("pressureSurge_bar").getAsDouble(), 0.0);
    assertFalse(key.has("pressureSurgeLocation_m"));
    assertEquals(0.0, key.get("outletPressureSurge_bar").getAsDouble(), 0.0);
  }

  @ParameterizedTest
  @ValueSource(doubles = {5.0, 6.0})
  void rejectedCoastdownReportsOnlyAcceptedResults(double duration) {
    JsonObject result = pumpCoastdown(1200.0, duration);
    assertEquals("error", result.get("status").getAsString());
    assertEquals("failed", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertFalse(result.getAsJsonObject("validation").get("completeStudy").getAsBoolean());
    assertEquals("FAIL", result.getAsJsonObject("validation").get("requestedInterval").getAsString());
    assertTrue(result.get("message").getAsString().contains("No admissible forward pump root"));
    assertTrue(result.get("warnings").toString().contains("incoming line characteristic"));
    assertFalse(result.has("keyResults"));
    JsonObject partial = result.getAsJsonObject("partialResults");
    assertEquals("ACCEPTED_INTERVALS_ONLY", partial.get("coverage").getAsString());
    assertEquals(duration, partial.get("plannedDuration_s").getAsDouble(), 0.0);
    assertEquals(4.996, partial.get("coveredThrough_s").getAsDouble(), 1.0e-9);
    assertEquals(result.get("lastAcceptedTime_s"), partial.get("coveredThrough_s"));
    JsonObject series = partial.getAsJsonObject("timeSeries");
    JsonArray time = series.getAsJsonArray("time_s");
    JsonArray pressure = series.getAsJsonArray("outletPressure_bara");
    JsonArray rawTime = result.getAsJsonArray("acceptedInternalTime_s");
    JsonArray rawPressure = result.getAsJsonArray("acceptedOutletPressure_Pa");
    assertEquals(1249, rawTime.size());
    assertEquals(rawTime.size(), partial.get("acceptedIntervals").getAsInt());
    assertTrue(time.size() > 1 && time.size() <= 501);
    assertEquals(time.size(), pressure.size());
    assertEquals(0.0, time.get(0).getAsDouble(), 0.0);
    int rawIndex = 0;
    for (int i = 1; i < time.size(); i++) {
      assertTrue(time.get(i).getAsDouble() > time.get(i - 1).getAsDouble());
      while (rawIndex < rawTime.size() && rawTime.get(rawIndex).getAsDouble() < time.get(i).getAsDouble()) {
        rawIndex++;
      }
      assertTrue(rawIndex < rawTime.size());
      assertEquals(rawTime.get(rawIndex), time.get(i));
      assertEquals(rawPressure.get(rawIndex).getAsDouble() / 1.0e5, pressure.get(i).getAsDouble(), 1.0e-12);
    }
    assertEquals(partial.get("coveredThrough_s"), time.get(time.size() - 1));
    JsonObject metrics = partial.getAsJsonObject("keyResults");
    assertEquals(21.8790, metrics.get("maxPressure_bara").getAsDouble(), 0.01);
    // A slowing pump raises the pressure nowhere. The 0.331 bar between inlet and outlet at the start is friction.
    assertEquals(0.33105,
        metrics.get("maxPressure_bara").getAsDouble() - metrics.get("initialOutletPressure_bara").getAsDouble(), 0.01);
    assertEquals(0.0, metrics.get("pressureSurge_bar").getAsDouble(), 0.0);
    assertFalse(metrics.has("pressureSurgeLocation_m"));
    JsonObject envelope = partial.getAsJsonObject("pressureEnvelope");
    JsonArray maximum = envelope.getAsJsonArray("maxPressure_bara");
    JsonArray minimum = envelope.getAsJsonArray("minPressure_bara");
    JsonArray finalPressure = envelope.getAsJsonArray("finalPressure_bara");
    assertEquals(101, maximum.size());
    assertEquals(maximum.size(), minimum.size());
    assertEquals(maximum.size(), finalPressure.size());
    for (int i = 0; i < maximum.size(); i++) {
      assertTrue(minimum.get(i).getAsDouble() <= finalPressure.get(i).getAsDouble());
      assertTrue(maximum.get(i).getAsDouble() >= finalPressure.get(i).getAsDouble());
    }
    assertEquals(pressure.get(pressure.size() - 1).getAsDouble(),
        finalPressure.get(finalPressure.size() - 1).getAsDouble(), 1.0e-12);
  }

  @Test
  void completedCoastdownKeepsTheNormalResultContract() {
    for (JsonObject result : new JsonObject[] {pumpCoastdown(1200.0, 4.99), pumpCoastdown(1225.0, 5.0)}) {
      assertEquals("success", result.get("status").getAsString());
      assertEquals(0.0, result.getAsJsonObject("keyResults").get("pressureSurge_bar").getAsDouble(), 0.0);
      assertFalse(result.has("partialResults"));
      assertTrue(result.getAsJsonObject("timeSeries").has("inletFlow_m3_s"));
    }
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

  /** A plain number has no unit. The study used its default of 100 t/h instead, without a message. */
  @Test
  void flowRateWithoutUnitIsRefused() {
    JsonObject result = run("{\"flowRate\": 600000, \"pipe\": {\"length_m\": 100}}");

    assertEquals("error", result.get("status").getAsString());
    assertTrue(result.get("message").getAsString().contains("value and unit"));
  }

  /** The unit of the design flow must not be used for the measured flow, which is in kg/hr. */
  @Test
  void measuredFlowKeepsItsOwnUnit() {
    String input = "{\"flowRate\": {\"value\": 120, \"unit\": \"%s\"}, \"fieldData\": {\"flowRate_kg_hr\": 118000},"
        + "\"pipe\": {\"length_m\": 100}}";
    for (String unit : new String[] {"kg/hr", "kg/sec", "m3/hr"}) {
      JsonObject summary = run(String.format(input, unit)).getAsJsonObject("inputSummary");
      assertEquals(118000.0, summary.get("flowRate_kg_hr").getAsDouble(), 0.1, unit);
    }
  }

  /**
   * The water line of EvenSol/NeqSim-Colab#1152: 2000 m of 0.25 m with 144 t/h.
   *
   * @param pressure inlet pressure in bara
   * @param elevation outlet elevation above the inlet in m
   * @param extra JSON members that are added to the input, each with a comma in front
   * @return study result
   */
  private static JsonObject climbingLine(double pressure, double elevation, String extra) {
    return run("""
        {"components":{"water":1.0},"temperature_C":20,"pressure_bara":%s,
         "flowRate":{"value":144000,"unit":"kg/hr"},"designPressure_bara":40,
         "pipe":{"length_m":2000,"diameter_m":0.25,"wallThickness_m":0.008,"roughness_m":4.5e-5,"elevation_m":%s},
         "simulationTime_s":20%s}
        """.formatted(pressure, elevation, extra));
  }

  /**
   * Reads the advice of a failed study.
   *
   * @param result study result
   * @return remediation text
   */
  private static String remediation(JsonObject result) {
    assertEquals("error", result.get("status").getAsString());
    String text = result.get("remediation").getAsString();
    assertFalse(text.contains("Provide components"), text);
    return text;
  }

  /**
   * Reads the needed inlet pressure from the advice.
   *
   * @param text remediation text
   * @return pressure in bara
   */
  private static double neededPressure(String text) {
    Matcher matcher = Pattern.compile("needs more than ([0-9.]+) bara").matcher(text);
    assertTrue(matcher.find(), text);
    return Double.parseDouble(matcher.group(1));
  }

  @Test
  void tooMuchStaticHeadGivesTheNeededInletPressure() {
    String text = remediation(climbingLine(20.0, 300.0, ""));

    // 998.2 kg/m3 * 9.81 m/s2 * 300 m = 29.38 bar. The density of SRK water is a little different.
    Matcher head = Pattern.compile("static head is ([0-9.]+) bar").matcher(text);
    assertTrue(head.find(), text);
    assertEquals(29.38, Double.parseDouble(head.group(1)), 0.5);
    assertTrue(text.contains("which has 20.00 bara"), text);
    assertTrue(text.contains("Raise the inlet pressure, or reduce the elevation"), text);

    // The advice is right: the same line without an event starts just above this pressure and not just below it.
    double needed = neededPressure(text);
    assertEquals("success", climbingLine(needed + 0.1, 300.0, ",\"eventSchedule\":[]").get("status").getAsString());
    assertEquals("error", climbingLine(needed - 0.1, 300.0, ",\"eventSchedule\":[]").get("status").getAsString());
  }

  /** The outlet is above zero pressure but below the pressure behind the valve, so the flow cannot pass the valve. */
  @Test
  void pressureBehindTheValveIsPartOfTheNeededPressure() {
    JsonObject result = climbingLine(20.0, 100.0, ",\"fieldData\":{\"valveBackPressure_bara\":15}");
    String text = remediation(result);

    assertTrue(result.get("message").getAsString().contains("above receiver pressure"));
    assertTrue(text.contains("behind the valve is 15.00 bara"), text);
    assertEquals("success",
        climbingLine(neededPressure(text) + 0.1, 100.0, ",\"valveBackPressure_bara\":15,\"eventSchedule\":[]")
            .get("status").getAsString());
  }

  @Test
  void tooMuchFrictionIsNotBlamedOnTheElevation() {
    String text = remediation(climbingLine(3.0, 0.0, ",\"flowRate\":{\"value\":900000,\"unit\":\"kg/hr\"}"));

    assertTrue(text.contains("static head is 0.000 bar"), text);
    assertTrue(text.contains("reduce the flow rate or the friction"), text);
  }

  @Test
  void columnSeparationIsExplainedWithTimeAndPlace() {
    JsonObject result = climbingLine(20.0, 120.0, "");
    String text = remediation(result);

    assertTrue(result.get("message").getAsString().contains("absolute pressure=-"));
    assertTrue(text.contains("column separates"), text);
    assertTrue(text.contains("1987 m from the inlet at 3.38 s"), text);
    assertTrue(text.contains("the elevation"), text);
    // Two of the proposed changes: a higher inlet pressure and a slower valve.
    assertEquals("success", climbingLine(35.0, 120.0, "").get("status").getAsString());
    assertEquals("success", climbingLine(20.0, 120.0, ",\"closureTime_s\":15").get("status").getAsString());
  }

  @Test
  void columnSeparationInALevelLineIsNotBlamedOnTheElevation() {
    String text = remediation(climbingLine(8.0, 0.0, ""));

    assertTrue(text.contains("column separates"), text);
    assertFalse(text.contains("elevation"), text);
  }

  /** A pump study keeps its accepted results, and its advice names the pump and not the valve alone. */
  @Test
  void columnSeparationAfterAPumpSlowdownNamesThePump() {
    JsonObject result = run("""
        {"temperature_C":20,"flowRate":{"value":40.0,"unit":"kg/sec"},
         "pipe":{"length_m":1500,"diameter_m":0.25,"numberOfNodes":101,"waveSpeed_m_s":1200,"elevation_m":%s},
         "upstreamBoundary":"PUMP","downstreamBoundary":"RESERVOIR","eventSchedule":[],"simulationTime_s":4,
         "pumpBoundary":{"referenceSpeed_rpm":1500,"flow_m3_hr":[0,72,144,216],"head":[180,170,140,90],
           "efficiency_percent":[60,75,78,70],"headUnit":"meter","minimumSpeed_rpm":150,"maximumSpeed_rpm":1650,
           "time_s":[0,0.2,4],"actualSpeed_rpm":[1500,1000,1000],"suctionPressure_bara":8.0,
           "provenance":"synthetic"}}
        """.formatted(215.0));
    String text = remediation(result);

    assertTrue(result.has("partialResults"));
    assertTrue(text.contains("pump speed"), text);
  }

  @Test
  void pumpThatCannotLiftTheLiquidNamesThePump() {
    JsonObject result = JsonParser.parseString(WaterHammerStudy.run("""
        {"temperature_C":20,"flowRate":{"value":40.0,"unit":"kg/sec"},
         "pipe":{"length_m":1500,"diameter_m":0.25,"waveSpeed_m_s":1200,"elevation_m":400},
         "upstreamBoundary":"PUMP","downstreamBoundary":"RESERVOIR","eventSchedule":[],"simulationTime_s":1,
         "pumpBoundary":{"referenceSpeed_rpm":1500,"flow_m3_hr":[0,72,144,216],"head":[180,170,140,90],
           "efficiency_percent":[60,75,78,70],"headUnit":"meter","minimumSpeed_rpm":150,"maximumSpeed_rpm":1650,
           "time_s":[0,1],"actualSpeed_rpm":[1500,1500],"suctionPressure_bara":8.0,"provenance":"synthetic"}}
        """)).getAsJsonObject();
    String text = remediation(result);

    assertTrue(text.contains("Raise the suction pressure or the pump head"), text);
    assertFalse(text.contains("behind the valve"), text);
  }

  /** Without advice that fits, the message stands alone. */
  @Test
  void otherFailuresGiveNoRemediation() {
    JsonObject result = climbingLine(20.0, 0.0, ",\"model\":\"UNKNOWN\"");

    assertEquals("error", result.get("status").getAsString());
    assertTrue(result.get("message").getAsString().contains("Unknown model"));
    assertFalse(result.has("remediation"));
  }

  @Test
  void emptyAndMalformedInputSayWhatToGive() {
    for (String empty : new String[] {null, " "}) {
      assertTrue(JsonParser.parseString(WaterHammerStudy.run(empty)).getAsJsonObject().get("remediation").getAsString()
          .startsWith("Provide components"));
    }
    for (String malformed : new String[] {"[1]", "{\"pipe\":"}) {
      assertTrue(remediation(run(malformed)).contains("well-formed JSON object"));
    }
  }
}
