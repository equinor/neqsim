package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;

/**
 * Checks that the study tools reject the same impossible solutions as runProcess (NeqSim-Colab issue 707).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SolvedProcessChecksTest {
  private static final String VALVE = "Suction valve.outletPressure";
  private static final String PRESSURE_RISE_50 = "Suction valve outlet pressure 50.0 bara exceeds inlet pressure 20.0 bara";
  private static final double POWER_AT_20_BARA_KW = 8388.64;

  /**
   * Builds 100 t/h gas at 20 bara, a suction valve and a compressor to 80 bara.
   *
   * @param valvePressure valve outlet pressure in bara
   * @return process definition
   */
  private static String model(double valvePressure) {
    return ("{'fluid':{'model':'SRK','temperature':303.15,'pressure':20.0,'mixingRule':'classic',"
        + "'components':{'methane':0.9,'ethane':0.1}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[100000.0,'kg/hr']}},"
        + "{'type':'ThrottlingValve','name':'Suction valve','inlet':'feed','properties':{'outletPressure':["
        + valvePressure + ",'bara']}},{'type':'Compressor','name':'K','inlet':'Suction valve.outlet',"
        + "'properties':{'outletPressure':[80.0,'bara'],'isentropicEfficiency':0.75}}]}").replace('\'', '"');
  }

  /**
   * Minimizes the compressor power over a grid of valve pressures.
   *
   * @param min lowest valve pressure in bara
   * @param max highest valve pressure in bara
   * @param points number of grid points
   * @return study response
   */
  private static JsonObject optimize(double min, double max, int points) {
    return parse(FlowsheetStudy.run(
        "{\"model\":" + model(20) + ",\"variables\":[{\"path\":\"" + VALVE + "\",\"min\":" + min + ",\"max\":" + max
            + ",\"points\":" + points + "}],\"objective\":[{\"path\":\"K\",\"method\":\"shaftKW\",\"weight\":1}]}"));
  }

  /**
   * Sweeps the valve pressure and reads the compressor power.
   *
   * @param values swept pressures in bara, separated by commas
   * @param options extra study fields that start with a comma, or an empty text
   * @return study response
   */
  private static JsonObject sweep(String values, String options) {
    return parse(ParametricStudyRunner.run(
        "{\"baseProcess\":" + model(20) + ",\"sweeps\":[{\"address\":\"" + VALVE + "\",\"unit\":\"bara\",\"values\":["
            + values + "]}],\"outputs\":[{\"address\":\"K.power\",\"unit\":\"kW\"}]" + options + "}"));
  }

  /**
   * Parses a response.
   *
   * @param json response text
   * @return response object
   */
  private static JsonObject parse(String json) {
    return JsonParser.parseString(json).getAsJsonObject();
  }

  /**
   * Reads the quality-gate verdict.
   *
   * @param response tool response
   * @return verdict
   */
  private static String verdict(JsonObject response) {
    return response.getAsJsonObject("qualityGate").get("verdict").getAsString();
  }

  /** The highest pressure is about 16 bara, so 60 bara is impossible although the ejector gives an outlet stream. */
  @Test
  void ejectorAboveItsHighestPressureFailsTheGate() {
    String model = ("{'fluid':{'model':'SRK','temperature':313.15,'pressure':100.0,'mixingRule':'classic',"
        + "'components':{'methane':1.0}},'process':["
        + "{'type':'Stream','name':'hp','properties':{'flowRate':[10000.0,'kg/hr']}},"
        + "{'type':'Stream','name':'lp','properties':{'flowRate':[3000.0,'kg/hr'],'pressure':[10.0,'bara']}},"
        + "{'type':'Ejector','name':'E1','inlets':['hp','lp'],'properties':{'dischargePressure':[14.0,'bara']}}]}")
        .replace('\'', '"');
    assertEquals("passed", verdict(parse(ProcessRunner.run(model))));
    JsonObject tooHigh = parse(ProcessRunner.run(model.replace("14.0", "60.0")));
    assertEquals("failed", verdict(tooHigh));
    assertTrue(tooHigh.toString().contains("EJECTOR_BREAKDOWN"), tooHigh.toString());
  }

  /**
   * Heats 100 t/h of water with one other component from 50 to 110 °C (NeqSim-Colab issue 843).
   *
   * @param model equation of state
   * @param mixingRule mixing rule
   * @param component name of the other component
   * @return response of runProcess
   */
  private static JsonObject heat(String model, String mixingRule, String component) {
    return parse(
        ProcessRunner.run(("{'fluid':{'model':'" + model + "','temperature':323.15,'pressure':5.0,'mixingRule':'"
            + mixingRule + "','components':{'water':0.8687,'" + component + "':0.1313}},'process':["
            + "{'type':'Stream','name':'feed','properties':{'flowRate':[100000.0,'kg/hr']}},"
            + "{'type':'Heater','name':'heater','inlet':'feed','properties':{'outTemperature':[383.15,'K']}}]}")
            .replace('\'', '"')));
  }

  /** The duty of the amine heater was 4,461 kW, because MDEA had no heat capacity. */
  @Test
  void amineHeaterGetsTheHeatOfTheAmine() {
    JsonObject response = heat("CPA", "10", "MDEA");
    assertEquals("passed", verdict(response));
    assertEquals(5769.0, response.getAsJsonObject("report").getAsJsonObject("heater").getAsJsonObject("data")
        .getAsJsonObject("duty").get("value").getAsDouble() / 1000.0, 30.0);
  }

  /** A component without heat capacity gives a warning in the gate, since the duty is too low. */
  @Test
  void componentWithoutHeatCapacityGivesAWarning() {
    JsonObject response = heat("SRK", "classic", "NH2SO3H");
    assertEquals("warning", verdict(response));
    assertTrue(response.getAsJsonObject("qualityGate").get("summary").getAsString().contains("NH2SO3H"),
        response::toString);
    assertTrue(response.toString().contains("MISSING_HEAT_CAPACITY"), response::toString);
    JsonObject flash = parse(FlashRunner.run(("{'model':'SRK','temperature':{'value':25.0,'unit':'C'},"
        + "'pressure':{'value':5.0,'unit':'bara'},'flashType':'TP','components':{'methane':0.9,'NH2SO3H':0.1}}")
        .replace('\'', '"')));
    assertEquals("warning", verdict(flash));
    assertTrue(flash.getAsJsonArray("warnings").toString().contains("No ideal gas heat capacity for NH2SO3H"));
  }

  /** The fully open valve is the best possible point. A higher pressure would be free compression. */
  @Test
  void optimizationDoesNotChooseAPressureRise() {
    JsonObject result = optimize(10, 50, 5);
    JsonObject best = result.getAsJsonObject("best");
    assertEquals("success", result.get("status").getAsString(), result::toString);
    assertEquals(20.0, best.getAsJsonObject("settings").getAsJsonArray(VALVE).get(0).getAsDouble(), 1e-9);
    assertEquals(POWER_AT_20_BARA_KW, best.get("objective").getAsDouble(), 0.01 * POWER_AT_20_BARA_KW);
    assertEquals(3, result.get("invalidTrialCount").getAsInt());
    JsonObject last = result.getAsJsonArray("history").get(4).getAsJsonObject();
    assertFalse(last.get("feasible").getAsBoolean());
    assertEquals(PRESSURE_RISE_50, last.get("error").getAsString());
    assertEquals("VALVE_PRESSURE_RISE",
        last.getAsJsonArray("issues").get(0).getAsJsonObject().get("code").getAsString());
  }

  /** A grid with only impossible points gives an error with the reason, and no best point. */
  @Test
  void optimizationExplainsWhyNoPointIsFeasible() {
    JsonObject result = optimize(50, 60, 2);
    assertEquals("error", result.get("status").getAsString());
    assertFalse(result.has("best"));
    assertEquals("No feasible evaluated point", result.get("error").getAsString());
    assertEquals(PRESSURE_RISE_50, result.get("reason").getAsString());
  }

  /** Points that are possible but miss a limit are explained as such, not as invalid. */
  @Test
  void missedConstraintIsNotAnInvalidTrial() {
    JsonObject result = parse(FlowsheetStudy
        .run("{\"model\":" + model(20) + ",\"constraints\":[{\"path\":\"K\",\"method\":\"shaftKW\",\"max\":1000}]}"));
    assertEquals("success", result.get("status").getAsString());
    assertFalse(result.get("onSpec").getAsBoolean());
    assertFalse(result.has("error"));
    assertEquals(0, result.get("invalidTrialCount").getAsInt());
    assertEquals("fail",
        result.getAsJsonArray("specificationTable").get(0).getAsJsonObject().get("result").getAsString());
  }

  /** The impossible case keeps its values, but does not change the statistics. */
  @Test
  void parametricStudyLeavesInvalidCasesOutOfTheSummary() {
    JsonObject result = sweep("10,20,50", "");
    assertEquals(3, result.get("convergedCases").getAsInt());
    assertEquals(1, result.get("invalidCases").getAsInt());
    JsonArray cases = result.getAsJsonArray("cases");
    assertTrue(cases.get(1).getAsJsonObject().get("valid").getAsBoolean());
    JsonObject invalid = cases.get(2).getAsJsonObject();
    assertFalse(invalid.get("valid").getAsBoolean());
    assertEquals(PRESSURE_RISE_50, invalid.get("invalidReason").getAsString());
    assertTrue(invalid.getAsJsonObject("outputs").has("K.power"));
    JsonObject power = result.getAsJsonObject("outputSummary").getAsJsonObject("K.power");
    assertEquals(2, power.get("sampleCount").getAsInt());
    assertEquals(POWER_AT_20_BARA_KW, power.get("min").getAsDouble(), 0.01 * POWER_AT_20_BARA_KW);
    assertEquals("warning", verdict(result));
    assertTrue(result.getAsJsonArray("warnings").get(0).getAsString().contains(PRESSURE_RISE_50));
  }

  /** A study fails when no case can be used, and is not changed when all can. */
  @Test
  void parametricStudyGateFollowsTheUsableCases() {
    JsonObject none = sweep("40,50", "");
    assertEquals("failed", verdict(none));
    assertFalse(none.getAsJsonObject("outputSummary").has("K.power"));
    JsonObject all = sweep("10,20", "");
    assertEquals(0, all.get("invalidCases").getAsInt());
    assertFalse(all.has("qualityGate"));
  }

  /** An impossible case can not be the highest value within the equipment limits. */
  @Test
  void capacityLimitSkipsInvalidCases() {
    JsonObject limit = parse(ParametricStudyRunner
        .run("{\"baseProcess\":" + model(20).replaceFirst("\\{", "{\"autoSizing\":{\"enabled\":true},")
            + ",\"sweeps\":[{\"address\":\"" + VALVE + "\",\"unit\":\"bara\",\"values\":[19,20,50]}]}"))
        .getAsJsonObject("capacityLimit");
    if (!limit.get("highestValueWithinLimits").isJsonNull()) {
      assertTrue(limit.get("highestValueWithinLimits").getAsDouble() <= 20.0, limit::toString);
    }
    assertEquals(50.0, limit.get("nextSampledValue").getAsDouble(), 1e-9, limit.toString());
    assertEquals(PRESSURE_RISE_50, limit.get("nextValueStoppedBy").getAsString());
  }

  /** The loop marks the impossible trial and goes on from it to a correct one. */
  @Test
  void processLoopMarksTheInvalidTrial() {
    JsonObject result = parse(AutomationRunner.runLoop(model(20),
        "[{\"" + VALVE + "\":50.0},{\"" + VALVE + "\":20.0},{\"feed.noSuchProperty\":10.0}]", "[\"K.power\"]", "bara",
        "kW"));
    assertEquals(1, result.get("feasibleCount").getAsInt(), result::toString);
    assertEquals(1, result.get("invalidCount").getAsInt());
    JsonArray trials = result.getAsJsonArray("trials");
    assertFalse(trials.get(0).getAsJsonObject().get("feasible").getAsBoolean());
    assertEquals(PRESSURE_RISE_50, trials.get(0).getAsJsonObject().get("infeasibleReason").getAsString());
    assertTrue(trials.get(1).getAsJsonObject().get("feasible").getAsBoolean());
    assertEquals(POWER_AT_20_BARA_KW,
        trials.get(1).getAsJsonObject().getAsJsonObject("readbacks").get("K.power").getAsDouble(),
        0.01 * POWER_AT_20_BARA_KW);
    JsonObject rejected = trials.get(2).getAsJsonObject();
    assertFalse(rejected.get("feasible").getAsBoolean());
    assertFalse(rejected.has("infeasibleReason"));
    assertEquals("warning", verdict(result));
    assertTrue(result.getAsJsonObject("data").has("invalidCount"));
  }

  /** Writing a variable gives the same quality gate as running the changed model. */
  @Test
  void variableWriteHasTheGateOfRunProcess() {
    for (double pressure : new double[] {10.0, 20.0, 50.0}) {
      JsonObject write = parse(AutomationRunner.setVariableAndRun(model(20), VALVE, pressure, "bara"));
      JsonObject run = parse(ProcessRunner.run(model(pressure)));
      assertEquals("success", write.get("status").getAsString());
      assertEquals(verdict(run), verdict(write), "at " + pressure + " bara");
      assertEquals(run.getAsJsonObject("validation").get("valid"), write.getAsJsonObject("validation").get("valid"));
      if (pressure > 20.0) {
        assertEquals(run.getAsJsonObject("qualityGate"), write.getAsJsonObject("qualityGate"));
      }
    }
  }

  /**
   * Builds an invented depropanizer. At 30 bara it falls back to estimated products.
   *
   * @param topPressure column top pressure in bara
   * @param refluxRatio condenser reflux ratio
   * @return process definition
   */
  private static String depropanizer(double topPressure, double refluxRatio) {
    return ("{'fluid':{'model':'PR','temperature':323.15,'pressure':17.0,'mixingRule':'classic',"
        + "'components':{'ethane':0.03,'propane':0.42,'i-butane':0.12,'n-butane':0.25,'n-pentane':0.18}},'process':["
        + "{'type':'Stream','name':'ngl','properties':{'flowRate':[50000,'kg/hr'],'temperature':[60,'C'],'pressure':["
        + (topPressure + 1.0) + ",'bara']}},"
        + "{'type':'DistillationColumn','name':'col','inlet':'ngl','properties':{'numberOfTrays':18,"
        + "'hasReboiler':true,'hasCondenser':true,'feedTray':9,'topPressure':" + topPressure + ",'bottomPressure':"
        + (topPressure + 0.5) + ",'refluxRatio':" + refluxRatio + ",'reboilerTemperature':[383.15,'K']}}]}")
        .replace('\'', '"');
  }

  /**
   * A column that stopped early gives a warning, as in runProcess, because its products can be close to the solution.
   */
  @Tag("slow")
  @Test
  void columnThatStoppedEarlyOnlyWarns() {
    ProcessSystem process = ProcessSystem.fromJsonAndRun(depropanizer(16.5, 5.0)).getProcessSystem();
    SolvedProcessChecks checks = SolvedProcessChecks.of(process);
    JsonObject trial = new JsonObject();
    trial.addProperty("feasible", true);
    checks.applyToTrial(trial);
    assertTrue(checks.isValid());
    assertEquals("warning", checks.getVerdict());
    assertTrue(checks.getSummary().contains("col"), checks.getSummary());
    assertTrue(trial.get("feasible").getAsBoolean());
    assertTrue(trial.has("unsolvedUnits"));
  }

  /** A write that leaves a column with estimated products says so in the gate, the warnings and the provenance. */
  @Test
  void variableWriteReportsEstimatedColumnProducts() {
    JsonObject write = parse(AutomationRunner.setVariableAndRun(depropanizer(30.0, 2.5), "ngl.temperature", 60.0, "C"));
    assertEquals("failed", verdict(write));
    assertFalse(write.getAsJsonObject("provenance").get("converged").getAsBoolean());
    assertEquals(1, write.getAsJsonArray("unsolvedUnits").size());
    assertTrue(write.getAsJsonArray("warnings").get(0).getAsString().startsWith("COLUMN_PRODUCTS_ESTIMATED: col"));
  }

  /** The evaluate action of a live session uses the same checks. */
  @Test
  void sessionEvaluationMarksTheInvalidPoint() {
    JsonObject created = parse(SessionRunner.run("{\"action\":\"create\",\"processJson\":" + model(20) + "}"));
    String session = created.get("sessionId").getAsString();
    for (double pressure : new double[] {50.0, 10.0}) {
      JsonObject evaluation = parse(SessionRunner.run("{\"action\":\"evaluate\",\"sessionId\":\"" + session
          + "\",\"setpointUnit\":\"bara\",\"setpoints\":{\"" + VALVE + "\":" + pressure + "}}"))
          .getAsJsonObject("evaluation");
      assertEquals(pressure <= 20.0, evaluation.get("feasible").getAsBoolean(), evaluation.toString());
      assertEquals(pressure > 20.0, evaluation.has("infeasibleReason"));
    }
  }

  /**
   * Builds oil at 60 bara that is let down to a low-pressure separator (NeqSim-Colab issue 1131).
   *
   * @param outletPressure valve outlet pressure as JSON, a number in bara or a value with its unit
   * @return process definition
   */
  private static String letdown(String outletPressure) {
    return ("{'fluid':{'model':'SRK','temperature':323.15,'pressure':60.0,'mixingRule':'classic',"
        + "'components':{'methane':0.3,'propane':0.1,'nC10':0.6}},'process':["
        + "{'type':'Stream','name':'oil','properties':{'flowRate':[50000.0,'kg/hr']}},"
        + "{'type':'ThrottlingValve','name':'LP valve','inlet':'oil','properties':{'outletPressure':" + outletPressure
        + "}},{'type':'Separator','name':'LP separator','inlet':'LP valve.outlet'}]}").replace('\'', '"');
  }

  /**
   * A valve pressure at or below absolute zero is refused before the run, with the valve and the value in the message.
   *
   * @param pressure valve outlet pressure as JSON
   * @param shown value and unit in the message
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {"-5.0 | -5.0 bara", "0 | 0.0 bara", "[-5.0,\"bara\"] | -5.0 bara",
      "[-2.0,\"barg\"] | -2.0 barg"})
  void valveOutletAtOrBelowAbsoluteZeroIsRefused(String pressure, String shown) {
    JsonObject validation = parse(Validator.validate(letdown(pressure)));
    assertFalse(validation.get("valid").getAsBoolean());
    JsonObject run = parse(ProcessRunner.run(letdown(pressure)));
    JsonObject checkedRun = parse(ProcessRunner.validateAndRun(letdown(pressure)));
    for (JsonObject response : new JsonObject[] {run, checkedRun}) {
      assertEquals("error", response.get("status").getAsString());
      assertEquals("failed", verdict(response));
      assertTrue(response.toString().contains("LP valve"), response::toString);
      assertTrue(response.toString().contains(shown), response::toString);
    }
  }

  /** A pressure between absolute zero and the atmosphere is possible, also as a negative gauge pressure. */
  @Test
  void valveOutletBelowAtmosphereIsAccepted() {
    for (String pressure : new String[] {"10.0", "[-0.5,\"barg\"]"}) {
      JsonObject response = parse(ProcessRunner.validateAndRun(letdown(pressure)));
      assertEquals("success", response.get("status").getAsString(), response::toString);
      assertEquals("passed", verdict(response), response::toString);
    }
  }

  /** Any other unit that leaves a stream without pressure fails the gate too. */
  @Test
  void pressureDropLargerThanTheInletPressureFailsTheGate() {
    String model = letdown("10.0").replace("\"type\":\"ThrottlingValve\"", "\"type\":\"Heater\"")
        .replace("\"outletPressure\":10.0", "\"pressureDrop\":65.0");
    JsonObject response = parse(ProcessRunner.run(model));
    assertEquals("failed", verdict(response), response::toString);
    assertFalse(response.getAsJsonObject("validation").get("valid").getAsBoolean());
    assertEquals("streamPressure", response.getAsJsonObject("validation").get("phase").getAsString());
    assertTrue(response.toString().contains(ProcessValidator.NON_POSITIVE_PRESSURE));
    SolvedProcessChecks checks = SolvedProcessChecks.of(ProcessSystem.fromJsonAndRun(model).getProcessSystem());
    assertFalse(checks.isValid());
    assertTrue(checks.getSummary().contains("LP valve"), checks.getSummary());
  }

  /** An open mass balance makes a point invalid, and all units are named in a fixed order. */
  @Test
  void openMassBalanceIsInvalid() {
    ProcessSystem process = new ProcessSystem() {
      private static final long serialVersionUID = 1L;

      @Override
      public Map<String, MassBalanceResult> getFailedMassBalance() {
        Map<String, MassBalanceResult> failed = new LinkedHashMap<String, MassBalanceResult>();
        failed.put("tank", new MassBalanceResult(2.0, 5.0, "kg/sec"));
        failed.put("mixer", new MassBalanceResult(1.0, 1.25, "kg/sec"));
        return failed;
      }
    };
    SolvedProcessChecks checks = SolvedProcessChecks.of(process);
    assertFalse(checks.isValid());
    assertEquals("failed", checks.getVerdict());
    assertTrue(checks.getSummary().endsWith("mixer (1.25 %), tank (5.00 %)"), checks.getSummary());
    JsonElement code = checks.issuesToJson().get(0).getAsJsonObject().get("code");
    assertEquals(SolvedProcessChecks.MASS_BALANCE_FAILED, code.getAsString());
  }

  /** Gas that leaves a separator 60 C warmer than the feed carries energy from nowhere (NeqSim-Colab issue 726). */
  @Test
  void openEnergyBalanceOfASeparatorIsInvalid() {
    ProcessSystem process = ProcessSystem.fromJsonAndRun((WET_FEED.replaceAll(",$", "") + "]}").replace('\'', '"'))
        .getProcessSystem();
    assertTrue(SolvedProcessChecks.of(process).isValid(), SolvedProcessChecks.of(process).getSummary());

    Separator scrubber = (Separator) process.getUnit("Scrubber");
    scrubber.getGasOutStream().setTemperature(100.0, "C");
    scrubber.getGasOutStream().run();
    SolvedProcessChecks checks = SolvedProcessChecks.of(process);
    assertEquals("failed", checks.getVerdict());
    assertTrue(checks.issuesToJson().toString().contains(ProcessValidator.SEPARATOR_ENERGY_BALANCE));
  }

  /** The separator finds the water that the feed was told not to look for, so runProcess gives a warning. */
  @Test
  void hiddenWaterInTheFeedOfASeparatorGivesAWarning() {
    String model = ("{'fluid':{'model':'SRK','temperature':313.15,'pressure':45.0,'mixingRule':'classic',"
        + "'multiPhaseCheck':false,'components':{'methane':0.6,'propane':0.2,'n-heptane':0.1,'water':0.1}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[10000.0,'kg/hr']}},"
        + "{'type':'ThreePhaseSeparator','name':'separator','inlet':'feed'}]}").replace('\'', '"');
    JsonObject hidden = parse(ProcessRunner.run(model));
    assertEquals("warning", verdict(hidden), hidden.getAsJsonObject("qualityGate")::toString);
    assertTrue(hidden.getAsJsonObject("validation").toString().contains(ProcessValidator.SEPARATOR_ENERGY_BALANCE));

    JsonObject found = parse(ProcessRunner.run(model.replace("\"multiPhaseCheck\":false,", "")));
    assertEquals("passed", verdict(found), found.getAsJsonObject("qualityGate")::toString);
  }

  /** A process without findings passes and adds nothing to a trial. */
  @Test
  void cleanProcessPasses() {
    SolvedProcessChecks checks = SolvedProcessChecks.of(new ProcessSystem());
    JsonObject trial = new JsonObject();
    trial.addProperty("feasible", true);
    checks.applyToTrial(trial);
    assertEquals("passed", checks.getVerdict());
    assertEquals(1, trial.size());
  }

  /** Gas with 33 mass% liquid at 70 bara and 40 C, and a scrubber (NeqSim-Colab issue 709). */
  private static final String WET_FEED = "{'fluid':{'model':'SRK','temperature':313.15,'pressure':70.0,"
      + "'mixingRule':'classic','components':{'methane':0.85,'propane':0.08,'n-heptane':0.07}},'process':["
      + "{'type':'Stream','name':'Feed','properties':{'flowRate':[100000.0,'kg/hr']}},"
      + "{'type':'Separator','name':'Scrubber','inlet':'Feed'},";

  /**
   * Runs one unit after the scrubber.
   *
   * @param unit unit definition in single quotes
   * @return process response
   */
  private static JsonObject withUnit(String unit) {
    return parse(ProcessRunner.run((WET_FEED + unit + "]}").replace('\'', '"')));
  }

  /**
   * Checks the finding for equipment that is used outside its duty.
   *
   * @param type equipment type
   * @param inlet inlet of the unit
   * @param properties properties in single quotes
   * @param code expected code, or "none"
   * @param verdict expected verdict of the quality gate
   */
  @ParameterizedTest
  @CsvSource(delimiter = ';', quoteCharacter = '`', value = {
      "Compressor; Scrubber.gasOut; 'outletPressure':[120,'bara'],'polytropicEfficiency':0.78; none; passed",
      "Compressor; Feed; 'outletPressure':[120,'bara'],'polytropicEfficiency':0.78; COMPRESSOR_LIQUID_INLET; failed",
      "Compressor; Feed; 'outletPressure':[120,'bara'],'polytropicEfficiency':0.78,'wetGas':true; none; passed",
      "Compressor; Scrubber.liquidOut; 'outletPressure':[120,'bara']; COMPRESSOR_LIQUID_INLET; failed",
      "Compressor; Scrubber.gasOut; 'outletPressure':[30,'bara']; COMPRESSOR_PRESSURE_DROP; failed",
      "Expander; Scrubber.gasOut; 'outletPressure':[120,'bara'],'isentropicEfficiency':0.85; EXPANDER_PRESSURE_RISE; failed",
      "Expander; Scrubber.gasOut; 'outletPressure':[30,'bara'],'isentropicEfficiency':0.85; none; passed",
      "Compressor; Scrubber.gasOut; 'outletPressure':[1000,'bara'],'polytropicEfficiency':0.78; COMPRESSOR_DISCHARGE_TEMPERATURE; warning",
      "Cooler; Scrubber.gasOut; 'outTemperature':[90,'C']; COOLER_HEATS; warning",
      "Heater; Scrubber.gasOut; 'outTemperature':[5,'C']; HEATER_COOLS; warning",
      "Cooler; Scrubber.gasOut; 'outTemperature':[20,'C']; none; passed"})
  void equipmentOutsideItsDutyIsReported(String type, String inlet, String properties, String code, String verdict) {
    JsonObject result = withUnit(
        "{'type':'" + type + "','name':'U','inlet':'" + inlet + "','properties':{" + properties + "}}");
    assertEquals(verdict, verdict(result), result.getAsJsonObject("qualityGate")::toString);
    String issues = result.getAsJsonObject("validation").toString();
    if ("none".equals(code)) {
      assertFalse(issues.contains("COMPRESSOR_") || issues.contains("EXPANDER_") || issues.contains("COOLER_")
          || issues.contains("HEATER_"), issues);
    } else {
      assertTrue(issues.contains(code), issues);
    }
  }

  /**
   * Gas compressor from 30 to 65 bara with a map and a surge line (NeqSim-Colab issue 717).
   *
   * @param flow feed flow in kg/hr
   * @return process definition
   */
  private static String mapped(double flow) {
    String efficiency = "[74,78,79,73]";
    return ("{'fluid':{'model':'SRK','temperature':303.15,'pressure':30.0,'mixingRule':'classic',"
        + "'components':{'methane':0.9,'ethane':0.07,'propane':0.03}},'process':[{'type':'Stream','name':'feed',"
        + "'properties':{'flowRate':[" + flow + ",'kg/hr']}},{'type':'Compressor','name':'K','inlet':'feed',"
        + "'properties':{'outletPressure':[65.0,'bara'],'usePolytropicCalc':true,'compressorChart':{"
        + "'useCompressorChart':true,'headUnit':'kJ/kg','speeds':[8000,9000,10000],'flows':[[2400,2900,3400,3900],"
        + "[2700,3262,3825,4387],[3000,3625,4250,4875]],'heads':[[96,90,80,64],[121.5,113.9,101.25,81],"
        + "[150,140.6,125,100]],'polytropicEfficiencies':[" + efficiency + "," + efficiency + "," + efficiency + "],"
        + "'surgeCurve':{'active':true,'flow':[2400,2700,3000],'head':[96,121.5,150]}},'solveSpeed':true}}]}")
        .replace('\'', '"');
  }

  @Test
  void compressorOutsideItsMapDoesNotPass() {
    assertEquals("passed", verdict(parse(ProcessRunner.run(mapped(85000)))));

    JsonObject near = parse(ProcessRunner.run(mapped(62000)));
    assertEquals("passed", verdict(near));
    assertTrue(near.toString().contains("above its surge flow"));

    for (double flow : new double[] {50000, 30000}) {
      JsonObject surge = parse(ProcessRunner.run(mapped(flow)));
      assertEquals("warning", verdict(surge));
      assertTrue(surge.getAsJsonObject("qualityGate").get("summary").getAsString().contains("below its surge flow"));
    }
  }

  /** With a map and a fixed speed, an outlet pressure that is not delivered must not pass (issue 958). */
  @Test
  void ignoredOutletPressureDoesNotPass() {
    String solved = mapped(85000);
    String fixed = solved.replace("\"solveSpeed\":true", "\"speed\":9000");
    for (String requested : new String[] {"65.0", "110.0"}) {
      JsonObject missed = parse(ProcessRunner.run(fixed.replace("65.0", requested)));
      assertEquals("warning", verdict(missed));
      assertTrue(missed.getAsJsonObject("qualityGate").get("summary").getAsString()
          .contains("not the requested " + requested + "00 bara"), missed.getAsJsonObject("qualityGate")::toString);
      String issues = missed.getAsJsonObject("validation").toString();
      assertTrue(issues.contains("COMPRESSOR_PRESSURE_NOT_MET") && issues.contains("solveSpeed"), issues);
      assertTrue(missed.toString().contains("requestedDischargePressure"));
    }

    JsonObject speedOnly = parse(ProcessRunner.run(fixed.replace("\"outletPressure\":[65.0,\"bara\"],", "")));
    assertEquals("passed", verdict(speedOnly), speedOnly.getAsJsonObject("qualityGate")::toString);
    assertFalse(parse(ProcessRunner.run(solved)).toString().contains("COMPRESSOR_PRESSURE_NOT_MET"));
  }

  @Test
  void processSchemaExplainsPressureAndSpeedOfAMappedCompressor() {
    JsonObject mappedCompressor = parse(neqsim.mcp.catalog.SchemaCatalog.processInputSchema())
        .getAsJsonObject("x-mappedCompressor");
    assertTrue(mappedCompressor.get("solveSpeed").getAsString().contains("COMPRESSOR_PRESSURE_NOT_MET"));
    assertTrue(mappedCompressor.has("speed") && mappedCompressor.has("compressorChart"));
  }

  /**
   * Builds an export compressor from 40 bara with a map for 8,550 to 10,000 rpm (NeqSim-Colab issue 1024).
   *
   * @param name compressor name
   * @param properties properties besides the map, each followed by a comma
   * @return compressor unit
   */
  private static String exportCompressor(String name, String properties) {
    return "{'type':'Compressor','name':'" + name + "','inlet':'feed','properties':{" + properties
        + "'compressorChart':{'chartType':'interpolate and extrapolate','headUnit':'kJ/kg','useCompressorChart':true,"
        + "'speeds':[8550,9500,10000],'flows':[[7000,9958,11452],[7745,11065,15491],[8000,11500,16000]],"
        + "'heads':[[91.3,83.0,74.7],[112.8,102.5,71.8],[125.0,113.0,80.0]],"
        + "'polytropicEfficiencies':[[69,78,74],[69,78,66],[69,78,65]]}}}";
  }

  /**
   * Connects units to 300 t/h of lean gas at 40 bara and 25 °C.
   *
   * @param units units with the inlet {@code feed}
   * @return process definition
   */
  private static String exportGas(String... units) {
    return ("{'fluid':{'model':'SRK','temperature':298.15,'pressure':40.0,'mixingRule':'classic',"
        + "'components':{'methane':0.9,'ethane':0.07,'propane':0.03}},'process':[{'type':'Stream','name':'feed',"
        + "'properties':{'flowRate':[300000.0,'kg/hr']}}," + String.join(",", units) + "]}").replace('\'', '"');
  }

  /**
   * Reads the summary of the quality gate.
   *
   * @param response runProcess response
   * @return summary text
   */
  private static String gateSummary(JsonObject response) {
    return response.getAsJsonObject("qualityGate").get("summary").getAsString();
  }

  /** The gate shows one finding, so a speed outside the map must not hide the missed pressure (issue 1024). */
  @ParameterizedTest
  @CsvSource({"55.0", "90.0", "140.0"})
  void speedOutsideTheMapDoesNotHideTheMissedPressure(double requested) {
    String target = "'outletPressure':[" + requested + ",'bara'],";
    JsonObject missed = parse(ProcessRunner.run(exportGas(exportCompressor("K-101", target))));
    assertEquals("warning", verdict(missed));
    String summary = gateSummary(missed);
    assertTrue(summary.contains("outside the speeds of its map"), summary);
    assertTrue(summary.contains("delivers 50.269 bara, not the requested " + requested + "00 bara"), summary);

    JsonObject solved = parse(ProcessRunner.run(exportGas(exportCompressor("K-101", target + "'solveSpeed':true,"))));
    assertFalse(solved.toString().contains("not the requested"), gateSummary(solved));
    double delivered = solved.getAsJsonObject("report").getAsJsonObject("K-101").get("dischargePressure").getAsDouble();
    assertEquals(requested, delivered, 0.001);
  }

  /**
   * Runs an export compressor with the speed solver and a map with one curve at 9,500 rpm.
   *
   * @param outletPressure requested outlet pressure in bara
   * @param surgeCurve surge curve of the map with a leading comma, or nothing
   * @return runProcess response with the operating report
   */
  private static JsonObject runSingleSpeedMap(double outletPressure, String surgeCurve) {
    String compressor = "{'type':'Compressor','name':'K-101','inlet':'feed','properties':{'usePolytropicCalc':true,"
        + "'solveSpeed':true,'outletPressure':[" + outletPressure + ",'bara'],'compressorChart':{"
        + "'chartType':'interpolate and extrapolate','headUnit':'kJ/kg','useCompressorChart':true,'speeds':[9500],"
        + "'flows':[[7745,11065,15491]],'heads':[[112.8,102.5,71.8]],'polytropicEfficiencies':[[69,78,66]]" + surgeCurve
        + "}}}";
    JsonObject input = parse(exportGas(compressor));
    input.addProperty("includeOperatingReport", true);
    return parse(ProcessRunner.run(input.toString()));
  }

  /** One curve is enough to know that a speed is outside the map, with and without a surge curve (issue 1149). */
  @ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"",
      ",'surgeCurve':{'active':true,'flow':[3000,3500,4000],'head':[91.3,112.8,125.0]}"})
  void speedOutsideASingleSpeedMapDoesNotPass(String surgeCurve) {
    JsonObject response = runSingleSpeedMap(140.0, surgeCurve);
    assertEquals("warning", verdict(response));
    assertTrue(gateSummary(response).contains("the only speed of its map, 9500 rpm"), gateSummary(response));

    JsonObject row = response.getAsJsonObject("operatingReport").getAsJsonObject("equipment").getAsJsonObject("K-101");
    assertTrue(row.get("speedExtrapolated").getAsBoolean(), row::toString);
    assertFalse(row.get("chartExtrapolated").getAsBoolean(), row::toString);
    assertEquals(!surgeCurve.isEmpty(), row.has("controlLineFlow_m3_h"), row::toString);
  }

  /** The report must not flag a speed inside the map, and has no flags without a map (issue 1149). */
  @Test
  void speedFlagIsFalseInsideTheMapAndAbsentWithoutAMap() {
    JsonObject inside = parse(mapped(85000));
    inside.addProperty("includeOperatingReport", true);
    JsonObject row = parse(ProcessRunner.run(inside.toString())).getAsJsonObject("operatingReport")
        .getAsJsonObject("equipment").getAsJsonObject("K");
    assertFalse(row.get("speedExtrapolated").getAsBoolean(), row::toString);
    assertFalse(row.get("chartExtrapolated").getAsBoolean(), row::toString);

    JsonObject plain = parse(
        exportGas("{'type':'Compressor','name':'K-101','inlet':'feed','properties':{'outletPressure':[90.0,'bara']}}"));
    plain.addProperty("includeOperatingReport", true);
    JsonObject unmapped = parse(ProcessRunner.run(plain.toString())).getAsJsonObject("operatingReport")
        .getAsJsonObject("equipment").getAsJsonObject("K-101");
    assertFalse(unmapped.has("speedExtrapolated") || unmapped.has("chartExtrapolated"), unmapped::toString);
  }

  /** Each message names the pressure of its own compressor, and a speed without a pressure target misses nothing. */
  @Test
  void missedPressureStaysWithItsCompressor() {
    String model = exportGas(exportCompressor("K-101", ""),
        exportCompressor("K-102", "'outletPressure':[90.0,'bara'],"));
    Map<String, String> outsideMap = new LinkedHashMap<>();
    for (JsonElement element : parse(ProcessRunner.run(model)).getAsJsonObject("validation").getAsJsonArray("issues")) {
      JsonObject issue = element.getAsJsonObject();
      if (ProcessValidator.COMPRESSOR_OUTSIDE_MAP.equals(issue.get("code").getAsString())) {
        String message = issue.get("message").getAsString();
        outsideMap.merge(message.split(" ")[1], message, String::concat);
      }
    }
    assertEquals(java.util.Set.of("K-101", "K-102"), outsideMap.keySet());
    assertFalse(outsideMap.get("K-101").contains("not the requested"), outsideMap::toString);
    String second = outsideMap.get("K-102");
    assertTrue(second.contains("Compressor K-102 delivers"), second);
    assertEquals(second.indexOf("not the requested"), second.lastIndexOf("not the requested"), second);
  }

  /** A client that reads only standard JSON Schema keywords must also find the inputs (issue 1024). */
  @Test
  void processSchemaDeclaresSolveSpeedAsEquipmentProperty() {
    JsonObject declared = parse(neqsim.mcp.catalog.SchemaCatalog.processInputSchema()).getAsJsonObject("properties")
        .getAsJsonObject("process").getAsJsonObject("items").getAsJsonObject("properties").getAsJsonObject("properties")
        .getAsJsonObject("properties");
    for (String name : new String[] {"outletPressure", "speed", "solveSpeed", "compressorChart"}) {
      assertTrue(declared.getAsJsonObject(name).has("description"), name);
    }
    assertTrue(declared.getAsJsonObject("outletPressure").get("description").getAsString().contains("solveSpeed"));

    // The declaration must not refuse other properties, or a pressure given as a plain number.
    for (String pressure : new String[] {"[90.0,'bara']", "90.0"}) {
      String model = exportGas(
          exportCompressor("K-101", "'usePolytropicCalc':true,'solveSpeed':true,'outletPressure':" + pressure + ","));
      JsonObject checked = parse(Validator.validate("{\"tool\":\"runProcess\",\"input\":" + model + "}"));
      assertTrue(checked.get("valid").getAsBoolean(), checked::toString);
      assertFalse(checked.toString().contains("UNKNOWN_FIELD"), checked::toString);
    }
  }

  /** A client that lists the tools and never calls getSchema must also learn about the flag (issue 1024). */
  @Test
  void runProcessArgumentMentionsSolveSpeed() throws NoSuchMethodException {
    String description = neqsim.mcp.server.NeqSimTools.class.getMethod("runProcess", String.class).getParameters()[0]
        .getAnnotation(io.quarkiverse.mcp.server.ToolArg.class).description();
    assertTrue(description.contains("solveSpeed=true"), description);
  }

  /** A sweep must not choose a point in surge, and a refused trial must not change the next one (issue 715). */
  @Test
  void loopRejectsSurgeAndRecoversFromARefusedTrial() {
    ProcessSystem process = ProcessSystem.fromJsonAndRun(mapped(85000)).getProcessSystem();
    JsonObject good = trial(process, "feed.flowRate", 85000, "kg/hr");
    assertTrue(good.get("feasible").getAsBoolean() && good.get("withinEquipmentLimits").getAsBoolean());
    JsonObject surge = trial(process, "feed.flowRate", 30000, "kg/hr");
    assertFalse(surge.get("feasible").getAsBoolean());
    assertTrue(surge.get("converged").getAsBoolean());
    assertTrue(surge.getAsJsonArray("limitsExceeded").toString().contains("below its surge flow"));

    ProcessSystem plain = ProcessSystem.fromJsonAndRun(model(20)).getProcessSystem();
    double power = trial(plain, "K.outletPressure", 80, "bara").getAsJsonObject("readbacks").get("K.power")
        .getAsDouble();
    for (double refused : new double[] {-5.0, Double.NaN}) {
      JsonObject bad = trial(plain, "K.outletPressure", refused, "bara");
      assertFalse(bad.get("feasible").getAsBoolean());
      assertEquals(0, bad.getAsJsonObject("readbacks").size());
      JsonObject again = trial(plain, "K.outletPressure", 80, "bara");
      assertTrue(again.get("feasible").getAsBoolean(), again::toString);
      assertEquals(power, again.getAsJsonObject("readbacks").get("K.power").getAsDouble(), 1e-6 * power);
    }
  }

  /** The optimization has the lowest power in surge, and must not choose it. */
  @Test
  void optimizationDoesNotChooseSurge() {
    JsonObject result = parse(FlowsheetStudy.run("{\"model\":" + mapped(85000)
        + ",\"variables\":[{\"path\":\"feed.flowRate\",\"min\":30000,\"max\":80000,\"points\":2,\"unit\":\"kg/hr\"}],"
        + "\"objective\":[{\"path\":\"K\",\"method\":\"shaftKW\",\"weight\":1}]}"));
    assertEquals("success", result.get("status").getAsString(), result::toString);
    assertEquals(80000.0,
        result.getAsJsonObject("best").getAsJsonObject("settings").getAsJsonArray("feed.flowRate").get(0).getAsDouble(),
        1.0);
    assertEquals(1, result.get("invalidTrialCount").getAsInt());
  }

  /**
   * Evaluates one trial and reads the compressor power.
   *
   * @param process process to change
   * @param address setpoint address
   * @param value setpoint
   * @param unit unit of the setpoint
   * @return trial result
   */
  private static JsonObject trial(ProcessSystem process, String address, double value, String unit) {
    return parse(process.getAutomation().evaluate(java.util.Collections.singletonMap(address, value), unit,
        java.util.Collections.singletonList("K.power"), "kW", 30, 5.0e-3));
  }

  /**
   * Builds an invented solvent loop, where the solvent is returned from a separator to the inlet of the mixer.
   *
   * @param gasRate rate of the wet gas in kg/hr
   * @return process definition
   */
  private static String solventLoop(double gasRate) {
    return ("{'fluids':{'gas':{'model':'SRK','temperature':303.15,'pressure':60.0,'mixingRule':'classic',"
        + "'components':{'methane':0.95,'propane':0.05,'nC10':0.0}},'oil':{'model':'SRK','temperature':303.15,"
        + "'pressure':60.0,'mixingRule':'classic','components':{'methane':0.0,'propane':0.0,'nC10':1.0}}},'process':["
        + "{'type':'Stream','name':'wet gas','fluidRef':'gas','properties':{'flowRate':[" + gasRate + ",'kg/hr']}},"
        + "{'type':'Stream','name':'makeup','fluidRef':'oil','properties':{'flowRate':[50.0,'kg/hr']}},"
        + "{'type':'Stream','name':'lean','fluidRef':'oil','properties':{'flowRate':[5000.0,'kg/hr']}},"
        + "{'type':'Mixer','name':'contact','inlets':['wet gas','makeup','lean']},"
        + "{'type':'Separator','name':'sep','inlet':'contact.outlet'},{'type':'Recycle','name':'lean recycle',"
        + "'inlet':'sep.liquidOut','outlet':'lean','properties':{'tolerance':1e-6}}]}").replace('\'', '"');
  }

  /**
   * Without gas the makeup collects in the loop, which never converges. The reply must name the feed and not only the
   * recycle (NeqSim-Colab issue 953).
   */
  @Test
  void openRecycleNamesTheFeedWithoutFlow() {
    JsonObject reply = parse(ProcessRunner.run(solventLoop(0.0)));
    assertEquals("warning", verdict(reply));
    JsonObject issue = reply.getAsJsonObject("validation").getAsJsonArray("issues").get(0).getAsJsonObject();
    assertEquals("EMPTY_FEED", issue.get("code").getAsString());
    assertTrue(issue.get("message").getAsString().contains("'wet gas'"), issue.toString());
    assertTrue(reply.getAsJsonArray("warnings").toString().contains("EMPTY_FEED: Feed stream 'wet gas'"));
    JsonObject withGas = parse(ProcessRunner.run(solventLoop(100000.0)));
    assertEquals("passed", verdict(withGas));
    assertFalse(withGas.toString().contains("EMPTY_FEED"));
  }

  /** The same loop with a negative rate is refused before anything is calculated. */
  @Test
  void negativeFeedRateIsRefused() {
    JsonObject reply = parse(ProcessRunner.run(solventLoop(-100000.0)));
    assertEquals("error", reply.get("status").getAsString());
    assertEquals("failed", verdict(reply));
    String error = reply.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
    assertTrue(error.contains("wet gas") && error.contains("-100000.0"), error);
  }

  /** A poor density of dense CO2 reaches the reply of a flash and of a pipeline, and GERG-2008 gives no warning. */
  @ParameterizedTest
  @CsvSource({"SRK,true", "PR,true", "CPA,true", "GERG2008,false"})
  void denseCo2DensityIsReportedByFlashAndPipeline(String model, boolean expected) {
    String state = ("{'model':'" + model + "','components':{'CO2':1.0},'temperature':{'value':25.0,'unit':'C'},"
        + "'pressure':{'value':100.0,'unit':'bara'}").replace('\'', '"');
    JsonObject flash = parse(FlashRunner.run(state + "}"));
    assertEquals(expected ? "warning" : "passed", verdict(flash), flash::toString);
    assertEquals(expected, flash.toString().contains("GERG-2008 (817.6 kg/m3)"), flash::toString);
    JsonObject pipe = parse(PipelineRunner.run(
        state + (",'flowRate':{'value':300000.0,'unit':'kg/hr'}," + "'pipe':{'length_m':10000.0,'diameter_m':0.3}}")
            .replace('\'', '"')));
    assertEquals("success", pipe.get("status").getAsString(), pipe::toString);
    assertEquals(expected, pipe.has("warnings"), pipe::toString);
    assertEquals(expected, pipe.toString().contains("lower than GERG-2008"), pipe::toString);
  }

  /** An amine reboiler above 125 degC gives a warning, and one below the rich amine temperature gives an error. */
  @ParameterizedTest
  @CsvSource({"120.0,success,passed", "300.0,success,warning", "-69.0,error,failed"})
  void amineReboilerTemperatureIsChecked(double reboilerC, String status, String expected) {
    JsonObject response = parse(ProcessRunner.run(("{'fluid':{'model':'SRK','temperature':333.15,'pressure':2.0,"
        + "'mixingRule':'classic','components':{'CO2':0.04,'water':0.78,'MDEA':0.18}},'process':["
        + "{'type':'Stream','name':'rich','properties':{'flowRate':[50000.0,'kg/hr']}},"
        + "{'type':'SimpleAmineRegenerator','name':'Regen','inlet':'rich','properties':{'reboilerTemperatureC':"
        + reboilerC + "}}]}").replace('\'', '"')));
    assertEquals(status, response.get("status").getAsString(), response::toString);
    assertEquals(expected, verdict(response), response::toString);
    assertEquals("warning".equals(expected), response.toString().contains("SOLVENT_DEGRADATION"), response::toString);
    assertEquals("error".equals(status), response.toString().contains("colder than the rich amine"),
        response::toString);
  }

  /**
   * NeqSim-Colab issue 1141: flue gas with 12 mol% CO2, treated with 30 wt% MEA. The removal is an input, so 90 per
   * cent comes out also with a third of the amine. The gate has to tell that this is impossible.
   *
   * @param amineMolPerSec MEA flow
   * @param expected expected quality gate
   */
  @ParameterizedTest
  @CsvSource({"450.0,passed", "150.0,warning"})
  void amineThatCannotHoldTheGasLowersTheGate(double amineMolPerSec, String expected) {
    double water = amineMolPerSec * 7.911;
    double co2 = amineMolPerSec * 0.20;
    JsonObject response = parse(ProcessRunner.run(("{'includeOperatingReport':true,'fluids':{"
        + "'gas':{'model':'SRK','temperature':313.15,'pressure':1.1,'mixingRule':'classic',"
        + "'components':{'CO2':0.12,'nitrogen':0.88}},"
        + "'lean':{'model':'SRK','temperature':313.15,'pressure':1.1,'mixingRule':'classic',"
        + "'forceSinglePhase':'aqueous','components':{'MEA':" + amineMolPerSec + ",'water':" + water + ",'CO2':" + co2
        + "}}},'process':[{'type':'Stream','name':'flue gas','fluidRef':'gas','properties':{'flowRate':[100000.0,'kg/hr']}},"
        + "{'type':'Stream','name':'lean amine','fluidRef':'lean','properties':{'flowRate':["
        + (amineMolPerSec + water + co2) + ",'mole/sec']}},"
        + "{'type':'SimpleAmineAbsorber','name':'Absorber','inlets':['flue gas','lean amine'],"
        + "'properties':{'amineType':'MEA','amineConcentrationWtPct':30.0,'CO2RemovalEfficiency':0.9}},"
        + "{'type':'SimpleAmineRegenerator','name':'Stripper','inlet':'Absorber.liquidOut','properties':{"
        + "'amineType':'MEA','amineConcentrationWtPct':30.0,'leanLoadingTarget':0.2,'regenerationEfficiency':1.0}}]}")
        .replace('\'', '"')));
    assertEquals("success", response.get("status").getAsString(), response::toString);
    assertEquals(expected, verdict(response), response::toString);
    assertEquals("warning".equals(expected), response.toString().contains("AMINE_LOADING"), response::toString);

    JsonObject units = response.getAsJsonObject("operatingReport").getAsJsonObject("equipment");
    JsonObject absorber = units.getAsJsonObject("Absorber");
    assertEquals(0.9, absorber.get("co2RemovalEfficiency").getAsDouble(), 1.0e-9);
    assertEquals("specified by the user", absorber.get("co2RemovalBasis").getAsString());
    assertEquals(0.20, absorber.get("leanLoading_molPerMol").getAsDouble(), 1.0e-6);
    // 100 t/h of this gas is 929 mol/s, so 100.3 mol/s of CO2 goes into the amine.
    double rich = 0.20 + 100.3 / amineMolPerSec;
    assertEquals(rich, absorber.get("richLoading_molPerMol").getAsDouble(), 0.002 * rich);
    assertEquals("passed".equals(expected), absorber.getAsJsonArray("loadingWarnings").isEmpty());

    JsonObject stripper = units.getAsJsonObject("Stripper");
    assertEquals(0.20, stripper.get("leanLoading_molPerMol").getAsDouble(), 1.0e-6);
    double duty = stripper.get("reboilerDuty_kW").getAsDouble();
    assertEquals(duty, stripper.get("desorptionDuty_kW").getAsDouble() + stripper.get("sensibleDuty_kW").getAsDouble()
        + stripper.get("strippingDuty_kW").getAsDouble(), 1.0e-6 * duty);
    assertEquals(duty / (100.3 * 0.04401) / 1000.0, stripper.get("specificReboilerDuty_MJPerKgCO2").getAsDouble(),
        0.02);
  }

  /** The feed is gas and only the outlet of the cooler is dense, so the outlets of the units must be checked. */
  @ParameterizedTest
  @CsvSource({"SRK,120.0,warning", "GERG2008,120.0,passed", "SRK,70.0,passed"})
  void denseCo2AfterCompressionIsReportedByTheProcess(String model, double pressure, String expected) {
    JsonObject response = parse(ProcessRunner.run(("{'fluid':{'model':'" + model + "','temperature':298.15,"
        + "'pressure':30.0,'mixingRule':'classic','components':{'CO2':0.97,'nitrogen':0.03}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[50000.0,'kg/hr']}},"
        + "{'type':'Compressor','name':'K1','inlet':'feed','properties':{'outletPressure':[" + pressure + ",'bara']}},"
        + "{'type':'Cooler','name':'E1','inlet':'K1','properties':{'outTemperature':[35.0,'C']}}]}")
        .replace('\'', '"')));
    assertEquals("success", response.get("status").getAsString(), response::toString);
    assertEquals(expected, verdict(response), response::toString);
    assertEquals("warning".equals(expected), response.toString().contains("DENSE_CO2_DENSITY"), response::toString);
    if ("warning".equals(expected)) {
      assertTrue(response.getAsJsonObject("qualityGate").get("summary").getAsString().startsWith("E1: SRK"),
          response::toString);
    }
  }

  /**
   * Dry ice after a valve is reported when the calculation leaves it out, and is calculated when it is asked for.
   *
   * @param temperature feed temperature in Celsius
   * @param pressure feed pressure in bara
   * @param solid true to look for dry ice
   * @param expected verdict of the quality gate
   * @param outletTemperature first digits of the temperature after the valve in Celsius
   */
  @ParameterizedTest
  @CsvSource({"15, 100, false, warning, -81.2", "15, 100, true, passed, -73.2", "40, 60, false, passed, -39.7"})
  void dryIceAfterAValveIsReported(double temperature, double pressure, boolean solid, String expected,
      double outletTemperature) {
    String field = solid ? "'solidPhaseCheck':'CO2'," : "";
    JsonObject response = parse(ProcessRunner.run(("{'fluid':{'model':'SRK','temperature':[" + temperature
        + ",'C'],'pressure':" + pressure + ",'mixingRule':'classic'," + field + "'components':{'CO2':1.0}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[10000.0,'kg/hr']}},"
        + "{'type':'ThrottlingValve','name':'vent','inlet':'feed','properties':{'outletPressure':[1.5,'bara']}}]}")
        .replace('\'', '"')));
    assertEquals("success", response.get("status").getAsString(), response::toString);
    boolean dense = response.toString().contains("DENSE_CO2_DENSITY");
    assertEquals("warning".equals(expected), response.toString().contains("SOLID_EXPECTED"), response::toString);
    boolean publicWarning = response.has("warnings")
        && response.getAsJsonArray("warnings").toString().contains("SOLID_EXPECTED");
    assertEquals("warning".equals(expected), publicWarning, response::toString);
    assertEquals(dense ? "warning" : expected, verdict(response), response::toString);
    assertTrue(response.toString().contains(String.valueOf(outletTemperature)), response::toString);
  }

  /** The power of an expander is higher when its dry ice is calculated. */
  @Test
  void expanderPowerIncludesDryIce() {
    double[] power = new double[2];
    for (int i = 0; i < 2; i++) {
      String field = i == 1 ? "'solidPhaseCheck':'CO2'," : "";
      ProcessSystem process = ProcessSystem.fromJsonAndRun(("{'fluid':{'model':'SRK','temperature':[15,'C'],"
          + "'pressure':100.0,'mixingRule':'classic'," + field + "'components':{'CO2':1.0}},'process':["
          + "{'type':'Stream','name':'feed','properties':{'flowRate':[1.0,'kg/sec']}},"
          + "{'type':'Expander','name':'expander','inlet':'feed','properties':{'outletPressure':[1.5,'bara'],"
          + "'isentropicEfficiency':0.85}}]}").replace('\'', '"')).getProcessSystem();
      power[i] = Math.abs(((Expander) process.getUnit("expander")).getPower("kW"));
    }
    assertEquals(40.26, power[0], 0.1);
    assertEquals(48.64, power[1], 0.1);
  }

  /** Missing dry ice remains prominent when another warning already determines the multi-area quality gate. */
  @Test
  void solidWarningIsExposedInMultiAreaProcess() {
    String model = ("{'fluid':{'model':'SRK','temperature':[15,'C'],'pressure':100.0,"
        + "'mixingRule':'classic','components':{'CO2':1.0}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[10000.0,'kg/hr']}},"
        + "{'type':'ThrottlingValve','name':'vent','inlet':'feed','properties':{'outletPressure':[1.5,'bara']}}]}")
        .replace('\'', '"');
    JsonObject response = parse(ProcessRunner.run("{\"areas\":{\"vent-area\":" + model + "}}"));
    assertEquals("success", response.get("status").getAsString(), response::toString);
    assertEquals("warning", verdict(response), response::toString);
    assertTrue(response.has("warnings"), response::toString);
    assertTrue(response.getAsJsonArray("warnings").toString().contains("vent-area: SOLID_EXPECTED"),
        response::toString);
  }

  /** A separator cannot separate a solid. The open mass balance must not pass. */
  @Test
  void solidIntoASeparatorDoesNotPass() {
    JsonObject response = parse(ProcessRunner.run(("{'fluid':{'model':'SRK','temperature':288.15,'pressure':100.0,"
        + "'mixingRule':'classic','solidPhaseCheck':'CO2','components':{'CO2':0.95,'nitrogen':0.05}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[10000.0,'kg/hr']}},"
        + "{'type':'ThrottlingValve','name':'V','inlet':'feed','properties':{'outletPressure':[1.5,'bara']}},"
        + "{'type':'Separator','name':'S','inlet':'V'}]}").replace('\'', '"')));
    assertEquals("failed", verdict(response), response::toString);
  }

  /** The message about an open mass balance names the empty feed too. */
  @Test
  void openMassBalanceNamesTheFeedWithoutFlow() {
    ProcessSystem loop = ProcessSystem.fromJsonAndRun(solventLoop(0.0)).getProcessSystem();
    ProcessSystem process = new ProcessSystem() {
      private static final long serialVersionUID = 1L;

      @Override
      public Map<String, MassBalanceResult> getFailedMassBalance() {
        Map<String, MassBalanceResult> failed = new LinkedHashMap<String, MassBalanceResult>();
        failed.put("contact", new MassBalanceResult(1.0, 1.25, "kg/sec"));
        return failed;
      }
    };
    loop.getUnitOperations().forEach(process::add);
    assertTrue(SolvedProcessChecks.of(process).getSummary()
        .endsWith("contact (1.25 %). Feed stream 'wet gas' has no flow, although other units carry flow"));
  }

  /**
   * Gas at 20 bara with a safety valve beside a heater (NeqSim-Colab issue 861).
   *
   * @param setPressure set pressure in bara
   * @param reliefCase relief case with single quotes
   * @return response
   */
  private static JsonObject safetyValveProcess(double setPressure, String reliefCase) {
    return parse(ProcessRunner.run(("{'fluid':{'model':'SRK','temperature':288.15,'pressure':20.0,"
        + "'mixingRule':'classic','components':{'methane':0.9,'ethane':0.1}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[10000.0,'kg/hr']}},"
        + "{'type':'SafetyValve','name':'PSV','inlet':'feed','properties':{'pressureSpec':" + setPressure
        + ",'reliefSizing':{'cases':[" + reliefCase + "]}}},"
        + "{'type':'Heater','name':'H','inlet':'feed','properties':{'outTemperature':[40.0,'C']}}],"
        + "'includeOperatingReport':true}").replace('\'', '"')));
  }

  /** The valve passed the whole stream at 10 bar below its set pressure, with an infinite coefficient. */
  @Test
  void safetyValveIsClosedBelowItsSetPressureAndHasAnOrifice() {
    JsonObject response = safetyValveProcess(30.0, "{'type':'blockedOutlet'}");
    assertEquals("passed", verdict(response), response::toString);
    JsonObject report = response.getAsJsonObject("operatingReport");
    JsonObject valve = report.getAsJsonObject("equipment").getAsJsonObject("PSV");
    assertTrue(valve.get("closedAtOperatingPressure").getAsBoolean());
    assertFalse(valve.has("cv"));
    assertEquals(0.0,
        report.getAsJsonObject("streams").getAsJsonObject("PSV.outlet").get("massFlow_kg_h").getAsDouble(), 1e-9);
    assertEquals(10000.0,
        report.getAsJsonObject("streams").getAsJsonObject("H.outlet").get("massFlow_kg_h").getAsDouble(), 1e-6);
    JsonObject sizing = valve.getAsJsonObject("reliefSizing");
    assertEquals("sized", sizing.get("status").getAsString());
    assertEquals("blockedOutlet", sizing.get("governingCase").getAsString());
    assertTrue(response.getAsJsonObject("designReport").toString().contains("requiredArea_mm2"));
  }

  /** An open valve and a case that cannot be sized lower the gate. */
  @Test
  void safetyValveFindingsLowerTheGate() {
    JsonObject open = safetyValveProcess(15.0, "{'type':'blockedOutlet'}");
    assertEquals("warning", verdict(open));
    assertTrue(open.toString().contains("SAFETY_VALVE"));
    JsonObject unsized = safetyValveProcess(30.0, "{'type':'thermalExpansion','heatInput_kW':10}");
    assertEquals("warning", verdict(unsized));
    assertTrue(unsized.toString().contains("is not a liquid at the operating pressure"));
    JsonObject misspelled = safetyValveProcess(30.0, "{'type':'blockedOutlet','rate':10}");
    assertEquals("error", misspelled.get("status").getAsString());
    assertTrue(misspelled.toString().contains("INVALID_RELIEF_SIZING"));
  }
}
