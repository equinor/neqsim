package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ProcessResult;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.readwrite.EclipseFluidReadWrite;

/**
 * Regression cases from NeqSim-Colab issues 231, 234 through 236, 271, 306, 669 and 713.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ColabProcessRegressionTest {
  private static final String PROCESS = "{'fluid':{'model':'SRK','temperature':323.15,'pressure':60,"
      + "'components':{'methane':0.8,'nC10':0.2},'mixingRule':'classic'},'process':["
      + "{'type':'Stream','name':'feed','properties':{'flowRate':[1000,'kg/hr'],'pressure':[60,'bara']}},"
      + "{'type':'Separator','name':'HP separator','inlet':'feed'},"
      + "{'type':'ThrottlingValve','name':'LP valve','inlet':'HP separator.liquidOut',"
      + "'properties':{'outletPressure':[8,'bara']}},"
      + "{'type':'Separator','name':'LP separator','inlet':'LP valve.outlet'}]}";

  private static final String COLLECTOR_FEEDS = "{'fluid':{'model':'SRK','components':{'nC10':1.0}},'process':["
      + "{'type':'Stream','name':'LP oil','properties':{'flowRate':[1000,'kg/hr'],'pressure':[4,'bara']}},"
      + "{'type':'Stream','name':'MP liquid','properties':{'flowRate':[300,'kg/hr'],'pressure':[20,'bara']}},"
      + "{'type':'Stream','name':'HP liquid','properties':{'flowRate':[100,'kg/hr'],'pressure':[70,'bara']}},";

  private static final String COLLECTOR = COLLECTOR_FEEDS
      + "{'type':'Mixer','name':'collector','inlets':['LP oil','MP liquid','HP liquid']}]}";

  /** Implicit letdown is visible on both API routes without failing the simulation. */
  @Test
  void mixerLetdownWarning() {
    String input = COLLECTOR.replace('\'', '"');
    JsonObject result = JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    assertEquals("passed", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(1, result.getAsJsonArray("warnings").size());
    String warning = result.getAsJsonArray("warnings").get(0).getAsString();
    for (String expected : new String[] {"MIXER_PRESSURE_MISMATCH", "collector", "LP oil", "MP liquid", "HP liquid",
        "4.0 bara", "20.0 bara", "70.0 bara", "letdown"}) {
      assertTrue(warning.contains(expected), warning);
    }
    assertTrue(ProcessRunner.runTyped(input).getWarnings().contains(warning));
  }

  /** Separator outlets share a Java name but need distinct process references in the warning. */
  @Test
  void collectorIdentifiesLiquidPorts() {
    String input = (COLLECTOR_FEEDS.replace("'nC10':1.0", "'methane':0.5,'nC10':0.5")
        + "{'type':'Separator','name':'LP separator','inlet':'LP oil'},"
        + "{'type':'Separator','name':'MP scrubber','inlet':'MP liquid'},"
        + "{'type':'Separator','name':'HP scrubber','inlet':'HP liquid'},"
        + "{'type':'Mixer','name':'collector','inlets':['HP scrubber.liquidOut',"
        + "'LP separator.liquidOut','MP scrubber.liquidOut']}]}").replace('\'', '"');
    JsonObject result = JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    String warning = result.getAsJsonArray("warnings").get(0).getAsString();
    assertTrue(warning.contains("HP scrubber.liquidOut (70.0 bara)"), warning);
    assertTrue(warning.contains("LP separator.liquidOut (4.0 bara)"), warning);
    assertTrue(warning.contains("MP scrubber.liquidOut (20.0 bara)"), warning);
    assertTrue(ProcessRunner.runTyped(input).getWarnings().contains(warning));
  }

  /** Qualify duplicate equipment names by process area in both response formats. */
  @Test
  void mixerAreaName() {
    String input = ("{'areas':{'recovery':" + COLLECTOR + "}}").replace('\'', '"');
    JsonObject result = JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    String warning = result.getAsJsonArray("warnings").get(0).getAsString();
    assertTrue(warning.startsWith("recovery: MIXER_PRESSURE_MISMATCH"), warning);
    assertTrue(ProcessRunner.runTyped(input).getWarnings().contains(warning));
  }

  /** Explicit pressure control replaces the default lowest-pressure rule. */
  @Test
  void specifiedHeaderPressure() {
    String input = COLLECTOR.replace("'inlets'", "'properties':{'outletPressure':[4,'bara']},'inlets'").replace('\'',
        '"');
    JsonObject result = JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    assertFalse(result.toString().contains("MIXER_PRESSURE_MISMATCH"));
  }

  /** A spread at the default tolerance should not flag a pressure mismatch. */
  @Test
  void mixerWithinTolerance() {
    String input = COLLECTOR.replace("[20,", "[4.5,").replace("[70,", "[4,").replace('\'', '"');
    JsonObject result = JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    assertFalse(result.toString().contains("MIXER_PRESSURE_MISMATCH"));
  }

  /** Checks the quality gate using actual pressures downstream of the separator. */
  @Test
  void valvePressure() {
    JsonObject failed = JsonParser.parseString(ProcessRunner.run(PROCESS.replace("[8,", "[80,").replace('\'', '"')))
        .getAsJsonObject();
    assertTrue(failed.has("validationIssues"), failed::toString);
    assertTrue(failed.get("validationIssues").toString().contains("VALVE_PRESSURE_RISE"));
    assertEquals("failed", failed.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject ok = JsonParser.parseString(ProcessRunner.run(PROCESS.replace('\'', '"'))).getAsJsonObject();
    assertEquals("passed", ok.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /**
   * Builds a flowline case for one pipe type.
   *
   * @param type equipment type in the process JSON
   * @param components component object with single quotes
   * @return process JSON
   */
  private static String flowline(String type, String components) {
    return ("{'fluid':{'model':'SRK','temperature':323.15,'pressure':60,'components':" + components
        + ",'mixingRule':'classic'},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[200000,'kg/hr']}},{'type':'" + type
        + "','name':'line','inlet':'feed','properties':{'length':5000,'diameter':0.3,'pipeWallRoughness':5e-5}}]}")
        .replace('\'', '"');
  }

  /** The short pipe names give a one-phase model, so gas and oil must fail the gate and name the right model. */
  @Test
  void onePhasePipeWithGasAndOilFailsTheGate() {
    String gasAndOil = "{'methane':0.70,'ethane':0.08,'propane':0.05,'n-heptane':0.17}";
    for (String type : new String[] {"pipe", "pipeline", "AdiabaticPipe"}) {
      JsonObject result = JsonParser.parseString(ProcessRunner.run(flowline(type, gasAndOil))).getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), result::toString);
      assertEquals("failed", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
      assertEquals("pipePhases", result.getAsJsonObject("validation").get("phase").getAsString());
      JsonObject issue = result.getAsJsonArray("validationIssues").get(0).getAsJsonObject();
      assertEquals("SINGLE_PHASE_PIPE_MODEL", issue.get("code").getAsString());
      assertTrue(issue.get("remediation").getAsString().contains("PipeBeggsAndBrills"));
    }
    assertEquals("SINGLE_PHASE_PIPE_MODEL",
        ProcessRunner.runTyped(flowline("pipeline", gasAndOil)).getErrors().get(0).getCode());

    JsonObject right = JsonParser.parseString(ProcessRunner.run(flowline("PipeBeggsAndBrills", gasAndOil)))
        .getAsJsonObject();
    assertEquals("passed", right.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** One phase passes without a message, and a trace of liquid gives a warning on both API routes. */
  @Test
  void onePhasePipeGateFollowsTheLiquidAmount() {
    JsonObject gas = JsonParser.parseString(ProcessRunner.run(flowline("pipeline", "{'methane':0.9,'ethane':0.1}")))
        .getAsJsonObject();
    assertEquals("passed", gas.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertFalse(gas.toString().contains("SINGLE_PHASE_PIPE_MODEL"));

    String trace = flowline("pipeline", "{'methane':0.9985,'nC10':0.0015}").replace("200000", "50000");
    JsonObject wet = JsonParser.parseString(ProcessRunner.run(trace)).getAsJsonObject();
    assertEquals("warning", wet.getAsJsonObject("qualityGate").get("verdict").getAsString(), wet::toString);
    assertTrue(wet.getAsJsonObject("qualityGate").get("summary").getAsString().contains("line"));
    ApiEnvelope<ProcessResult> typed = ProcessRunner.runTyped(trace);
    assertEquals("warning", typed.getQualityGate().get("verdict").getAsString());
    assertTrue(typed.getWarnings().get(0).startsWith("SINGLE_PHASE_PIPE_MODEL"));
  }

  /**
   * Builds two invented liquid streams, 40 t/h at 140 C and 50 t/h at 30 C, that meet in an exchanger.
   *
   * @param specification properties of the exchanger, with single quotes
   * @return process definition
   */
  private static String liquidExchanger(String specification) {
    return ("{'fluid':{'model':'SRK','temperature':413.15,'pressure':10.0,'mixingRule':'classic',"
        + "'components':{'nC10':1.0}},'process':["
        + "{'type':'Stream','name':'hot','properties':{'flowRate':[40000,'kg/hr'],'temperature':[140,'C']}},"
        + "{'type':'Stream','name':'cold','properties':{'flowRate':[50000,'kg/hr'],'temperature':[30,'C']}},"
        + "{'type':'HeatExchanger','name':'E1','inlets':['hot','cold'],'properties':{" + specification + "}}]}")
        .replace('\'', '"');
  }

  /** An approach temperature gives possible outlets and the UA that belongs to them. */
  @Test
  void exchangerApproachGivesPossibleTemperatures() {
    JsonObject result = JsonParser.parseString(ProcessRunner.run(liquidExchanger("'deltaT':10"))).getAsJsonObject();
    assertEquals("passed", result.getAsJsonObject("qualityGate").get("verdict").getAsString(), result::toString);
    JsonObject exchanger = result.getAsJsonObject("report").getAsJsonObject("E1");
    assertEquals(40.0, exchanger.get("dischargeTemperature1").getAsDouble(), 0.1);
    double coldOutlet = exchanger.get("dischargeTemperature2").getAsDouble();
    assertTrue(coldOutlet > 100.0 && coldOutlet < 130.0, "cold outlet " + coldOutlet);
    assertTrue(exchanger.get("UAvalue").getAsDouble() > 100000.0);
  }

  /** Outlets that no exchanger can give fail the gate on both API routes and in studies. */
  @Test
  void impossibleExchangerTemperaturesFailTheGate() {
    for (String specification : new String[] {"'outTemperature':[20,'C']", "'outTemperature':[150,'C']",
        "'deltaT':120"}) {
      String input = liquidExchanger(specification);
      JsonObject result = JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
      assertEquals("failed", result.getAsJsonObject("qualityGate").get("verdict").getAsString(), result::toString);
      assertEquals("exchangerTemperatures", result.getAsJsonObject("validation").get("phase").getAsString());
      JsonObject issue = result.getAsJsonArray("validationIssues").get(0).getAsJsonObject();
      assertEquals("HX_TEMPERATURE_CROSS", issue.get("code").getAsString());
      assertTrue(issue.get("message").getAsString().contains("E1"));
      assertEquals("HX_TEMPERATURE_CROSS", ProcessRunner.runTyped(input).getErrors().get(0).getCode());
      ProcessSystem process = ProcessSystem.fromJsonAndRun(input).getProcessSystem();
      assertEquals("failed", SolvedProcessChecks.of(process).getVerdict());
    }
  }

  /** Every area of a plant model is checked, and the message names the area. */
  @Test
  void onePhasePipeIsCheckedInEachArea() {
    String input = "{\"areas\":{\"subsea\":" + flowline("pipe", "{'methane':0.7,'n-heptane':0.3}") + "}}";
    JsonObject result = JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
    assertEquals("failed", result.getAsJsonObject("qualityGate").get("verdict").getAsString(), result::toString);
    assertTrue(result.getAsJsonObject("qualityGate").get("summary").getAsString().startsWith("subsea: Pipe 'line'"));
    assertEquals("SINGLE_PHASE_PIPE_MODEL", ProcessRunner.runTyped(input).getErrors().get(0).getCode());
  }

  /**
   * Executes a session action and checks the result.
   *
   * @param request action fields
   * @return response
   */
  private JsonObject session(String request) {
    JsonObject result = JsonParser.parseString(SessionRunner.run(("{" + request + "}").replace('\'', '"')))
        .getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    return result;
  }

  /** Checks repeated runs, setpoint retention and topology extension. */
  @Test
  void sessionRoundTrip() {
    JsonObject created = session("'action':'create','processJson':" + PROCESS);
    String id = "'sessionId':" + created.get("sessionId") + ",";
    try {
      session(id + "'action':'modify','address':'LP valve.outletPressure','value':5,'unit':'bara'");
      assertEquals(4, session(id + "'action':'run'").get("equipmentCount").getAsInt());
      String read = id + "'action':'getValues','addresses':['LP valve.outletPressure']";
      assertEquals(5.0, session(read).getAsJsonObject("values").get("LP valve.outletPressure").getAsDouble(), 1e-6);
      session(id + "'action':'setValues','updates':{'LP valve.outletPressure':6},'unit':'bara'");
      session(id + "'action':'run'");
      assertEquals(6.0, session(read).getAsJsonObject("values").get("LP valve.outletPressure").getAsDouble(), 1e-6);
      session(id + "'action':'evaluate','setpoints':{'LP valve.outletPressure':7},'setpointUnit':'bara',"
          + "'readbacks':['LP separator.liquidOut.flowRate']");
      assertEquals(7.0, session(read).getAsJsonObject("values").get("LP valve.outletPressure").getAsDouble(), 1e-6);
      assertEquals(5, session(id + "'action':'addEquipment','equipment':{'type':'Separator','name':'next',"
          + "'inlet':'LP separator.gasOut'}").get("equipmentCount").getAsInt());
      assertEquals(7.0, session(read).getAsJsonObject("values").get("LP valve.outletPressure").getAsDouble(), 1e-6);
    } finally {
      session(id + "'action':'close'");
    }
  }

  /** Checks a stream with a non-default identifier. */
  @Test
  void realStreamIds() {
    String input = "{'type':'flowsheet','equipment':[{'type':'Stream','name':'feed gas'}]}";
    String graph = JsonParser.parseString(VisualizationRunner.run(input.replace('\'', '"'))).getAsJsonObject()
        .get("mermaid").getAsString();
    assertTrue(graph.contains("n0([\"feed gas\"])"));
    assertTrue(graph.contains("style n0 "));
    assertFalse(graph.contains("style Feed "));
  }

  private static final String PACKED_DECK = "METRIC\nNCOMPS\n3 /\nCNAMES\n'C1' 'C2' 'H2O' /\nTCRIT\n190.56 305.32 647.1 /\n"
      + "PCRIT\n45.99 48.72 220.6 /\nACF\n0.011 0.099 0.344 /\nMW\n16.04 30.07 18.015 /\nZI\n0.8 0.15 0.05 /\n";

  /** Check portable fluid validation and execution for default and named E300 sources. */
  @Test
  void embeddedDeck() {
    JsonObject asset = new JsonObject();
    asset.addProperty("text", PACKED_DECK);
    asset.addProperty("sha256", "ec9a69bf87e20ecf7a00832002d98edc01f656350cb4499561eb92537ffe9c56");
    JsonObject fluid = new JsonObject();
    fluid.add("e300", asset);
    JsonObject request = JsonParser.parseString(PROCESS).getAsJsonObject();
    request.add("fluid", fluid);
    request.getAsJsonArray("process").remove(3);
    request.getAsJsonArray("process").remove(2);
    for (boolean named : new boolean[] {false, true}) {
      if (named) {
        JsonObject fluids = new JsonObject();
        fluids.add("oil", request.remove("fluid"));
        request.add("fluids", fluids);
        request.getAsJsonArray("process").get(0).getAsJsonObject().addProperty("fluidRef", "oil");
      }
      JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
      assertEquals("success", response.get("status").getAsString(), response::toString);
      asset.addProperty("text", PACKED_DECK + " ");
      String invalid = Validator.validate(request.toString());
      assertTrue(invalid.contains("INVALID_FLUID_SOURCE"), invalid);
      assertTrue(invalid.contains("sha256"), invalid);
      asset.addProperty("text", PACKED_DECK);
      fluid.addProperty("e300FilePath", "must-not-open.e300");
      String conflict = Validator.validate(request.toString());
      assertTrue(conflict.contains("choose one E300 source"), conflict);
      fluid.remove("e300FilePath");
      asset.addProperty("extra", "unexpected");
      String malformed = Validator.validate(request.toString());
      assertTrue(malformed.contains("INVALID_FLUID_SOURCE"), malformed);
      asset.remove("extra");
    }
  }

  /**
   * Checks packed records and invalid decks, including a warm cache.
   *
   * @param dir temporary directory
   * @throws Exception if the fixture cannot be written
   */
  @Test
  void packedDeck(@TempDir Path dir) throws Exception {
    String deck = PACKED_DECK;
    Path file = Files.write(dir.resolve("packed.e300"), deck.getBytes(StandardCharsets.UTF_8));
    SystemInterface fluid = EclipseFluidReadWrite.readForProcess(file.toString());
    assertEquals(3, fluid.getNumberOfComponents());
    assertEquals(0.05, fluid.getPhase(0).getComponent("water").getz(), 1e-8);
    JsonObject request = JsonParser.parseString(PROCESS).getAsJsonObject();
    JsonObject imported = new JsonObject();
    imported.addProperty("e300FilePath", file.toString());
    request.add("fluid", imported);
    request.getAsJsonArray("process").remove(3);
    request.getAsJsonArray("process").remove(2);
    JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response::toString);
    Path bad = Files.write(dir.resolve("count.e300"),
        deck.replace("3 /\nCNAMES", "4 /\nCNAMES").getBytes(StandardCharsets.UTF_8));
    assertTrue(assertThrows(IllegalArgumentException.class, () -> EclipseFluidReadWrite.readForProcess(bad.toString()))
        .getMessage().contains("NCOMPS"));
    Path sum = Files.write(dir.resolve("sum.e300"), deck.replace("0.05 /", "0.01 /").getBytes(StandardCharsets.UTF_8));
    EclipseFluidReadWrite.read(sum.toString());
    imported.addProperty("e300FilePath", sum.toString());
    String rejected = ProcessRunner.run(request.toString());
    assertTrue(rejected.contains("ZI sum"), rejected);
    assertTrue(assertThrows(IllegalArgumentException.class, () -> EclipseFluidReadWrite.readForProcess(sum.toString()))
        .getMessage().contains("ZI sum"));
  }

  /**
   * Builds an invented depropanizer. It converges at 16.5 bara. At 30 bara the feed has no vapor at the specified
   * reboiler temperature, so the column falls back to estimated products.
   *
   * @param topPressure column top pressure in bara
   * @param refluxRatio condenser reflux ratio
   * @return single-area process definition
   */
  private static JsonObject depropanizer(double topPressure, double refluxRatio) {
    String input = "{'fluid':{'model':'PR','temperature':323.15,'pressure':17.0,'mixingRule':'classic',"
        + "'components':{'ethane':0.03,'propane':0.42,'i-butane':0.12,'n-butane':0.25,'n-pentane':0.18}},'process':["
        + "{'type':'Stream','name':'ngl','properties':{'flowRate':[50000,'kg/hr'],'temperature':[60,'C'],'pressure':["
        + (topPressure + 1.0) + ",'bara']}},"
        + "{'type':'DistillationColumn','name':'col','inlet':'ngl','properties':{'numberOfTrays':18,"
        + "'hasReboiler':true,'hasCondenser':true,'feedTray':9,'topPressure':" + topPressure + ",'bottomPressure':"
        + (topPressure + 0.5) + ",'refluxRatio':" + refluxRatio + ",'reboilerTemperature':[383.15,'K']}}]}";
    return JsonParser.parseString(input).getAsJsonObject();
  }

  /**
   * Runs a process and checks its verdict and convergence flag.
   *
   * @param input process definition
   * @param verdict expected quality gate verdict
   * @return process response
   */
  private static JsonObject runWithVerdict(JsonObject input, String verdict) {
    JsonObject response = JsonParser.parseString(ProcessRunner.validateAndRun(input.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response::toString);
    assertEquals(verdict, response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals("passed".equals(verdict), response.getAsJsonObject("provenance").get("converged").getAsBoolean());
    return response;
  }

  /** Estimated column products conserve mass, so only the solve status can reveal them. */
  @Test
  void estimatedColumnProductsFailTheGate() {
    JsonObject input = depropanizer(30.0, 2.5);
    input.addProperty("includeStreamSummary", true);
    JsonObject response = runWithVerdict(input, "failed");
    assertFalse(response.getAsJsonObject("validation").get("valid").getAsBoolean());
    assertEquals(1, response.getAsJsonArray("warnings").size(), response.get("warnings").toString());
    String warning = response.getAsJsonArray("warnings").get(0).getAsString();
    assertTrue(warning.startsWith("COLUMN_PRODUCTS_ESTIMATED: col: "), warning);

    JsonObject unsolved = response.getAsJsonArray("unsolvedUnits").get(0).getAsJsonObject();
    assertEquals("col", unsolved.get("name").getAsString());
    assertEquals("FALLBACK_PRODUCTS", unsolved.get("solveStatus").getAsString());
    assertTrue(unsolved.get("productsEstimated").getAsBoolean());

    JsonObject column = response.getAsJsonObject("operatingReport").getAsJsonObject("equipment").getAsJsonObject("col");
    assertFalse(column.get("solved").getAsBoolean());
    assertEquals("FALLBACK_PRODUCTS", column.get("solveStatus").getAsString());
    assertTrue(column.has("reboilerDuty_kW") && column.has("condenserDuty_kW"), column.toString());

    ApiEnvelope<ProcessResult> typed = ProcessRunner.runTyped(input.toString());
    assertTrue(typed.getWarnings().contains(warning), typed.getWarnings().toString());
    assertFalse(typed.getProvenance().isConverged());
  }

  /** A converged column gives a clean reply, and a column that stopped early gives a warning, not a failure. */
  @Tag("slow")
  @Test
  void columnVerdictFollowsItsSolveStatus() {
    JsonObject converged = runWithVerdict(depropanizer(16.5, 2.5), "passed");
    assertEquals(0, converged.getAsJsonArray("warnings").size(), converged.get("warnings").toString());
    assertFalse(converged.has("unsolvedUnits"));

    JsonObject stopped = runWithVerdict(depropanizer(16.5, 5.0), "warning");
    assertTrue(stopped.getAsJsonObject("validation").get("valid").getAsBoolean());
    JsonObject unsolved = stopped.getAsJsonArray("unsolvedUnits").get(0).getAsJsonObject();
    assertEquals("FAILED", unsolved.get("solveStatus").getAsString());
    assertFalse(unsolved.get("productsEstimated").getAsBoolean());
    assertTrue(stopped.getAsJsonArray("warnings").get(0).getAsString().startsWith("UNIT_NOT_SOLVED: col "));
  }

  /** The unsolved column is named with its area. A model with one area is checked like a single process. */
  @Test
  void unsolvedColumnIsNamedWithItsArea() {
    JsonObject areas = new JsonObject();
    areas.add("NGL", depropanizer(30.0, 2.5));
    JsonObject input = new JsonObject();
    input.add("areas", areas);
    JsonObject response = runWithVerdict(input, "failed");
    assertEquals("NGL", response.getAsJsonArray("unsolvedUnits").get(0).getAsJsonObject().get("area").getAsString());
    assertTrue(response.getAsJsonArray("warnings").toString().contains("NGL: col"));
  }

  /** Studies and comparisons must not count a completed but unsolved case as converged. */
  @Test
  void studiesReportUnsolvedCases() {
    JsonObject study = JsonParser.parseString("{'sweeps':[{'address':'ngl.temperature','unit':'C','values':[60]}],"
        + "'outputs':[{'address':'ngl.temperature','unit':'C'}]}").getAsJsonObject();
    study.add("baseProcess", depropanizer(30.0, 2.5));
    JsonObject result = JsonParser.parseString(ParametricStudyRunner.run(study.toString())).getAsJsonObject();
    assertEquals(0, result.get("convergedCases").getAsInt(), result::toString);
    JsonObject studyCase = result.getAsJsonArray("cases").get(0).getAsJsonObject();
    assertFalse(studyCase.has("error"), studyCase::toString);
    assertEquals("col", studyCase.getAsJsonArray("unsolvedUnits").get(0).getAsJsonObject().get("name").getAsString());

    JsonArray cases = new JsonArray();
    for (double pressure : new double[] {30.0, 16.5}) {
      JsonObject entry = depropanizer(pressure, 2.5);
      entry.addProperty("name", "top " + pressure);
      cases.add(entry);
    }
    JsonObject comparison = new JsonObject();
    comparison.add("cases", cases);
    JsonArray compared = JsonParser.parseString(ProcessComparisonRunner.run(comparison.toString())).getAsJsonObject()
        .getAsJsonArray("cases");
    assertFalse(compared.get(0).getAsJsonObject().get("converged").getAsBoolean());
    assertTrue(compared.get(1).getAsJsonObject().get("converged").getAsBoolean());
  }

  /** An open recycle is listed with its residuals. A bypassed one is not part of the solution. */
  @Test
  void openRecycleIsListedUnlessBypassed() {
    Recycle recycle = new Recycle("loop");
    ProcessSystem process = new ProcessSystem();
    process.add(recycle);
    UnsolvedUnits open = UnsolvedUnits.of(process);
    assertFalse(open.isEmpty());
    assertFalse(open.hasEstimatedProducts());
    assertTrue(open.getWarnings().get(0).startsWith("UNIT_NOT_SOLVED: loop did not converge. The loop is still open"),
        open.getWarnings().get(0));

    recycle.setLockedInactive(true);
    assertTrue(UnsolvedUnits.of(process).isEmpty());
    assertTrue(UnsolvedUnits.of((ProcessSystem) null).isEmpty());
  }

  /**
   * Builds the depropanizer of NeqSim-Colab issue 727.
   *
   * @param top condenser specification in single quotes
   * @return process definition
   */
  private static String columnCase(String top) {
    return ("{'fluid':{'model':'SRK','temperature':330.0,'pressure':16.0,'mixingRule':'classic','components':{"
        + "'ethane':0.03,'propane':0.40,'i-butane':0.15,'n-butane':0.25,'n-pentane':0.17}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[50000.0,'kg/hr'],'temperature':[60.0,'C'],"
        + "'pressure':[16.0,'bara']}},{'type':'DistillationColumn','name':'col','inlet':'feed','properties':{"
        + "'numberOfTrays':14,'hasReboiler':true,'hasCondenser':true,'feedTray':7,'topPressure':14.0,"
        + "'bottomPressure':14.4,'reboilerTemperature':[390.0,'K']," + top + "}}]}").replace('\'', '"');
  }

  /** The report must have the duties of a column, and they must close its energy balance. */
  @Test
  void columnReportHasTheDuties() {
    JsonObject reply = JsonParser.parseString(ProcessRunner.run(columnCase("'refluxRatio':1.5"))).getAsJsonObject();
    JsonObject column = reply.getAsJsonObject("report").getAsJsonObject("col");
    assertEquals(7592.0, column.get("reboilerDuty_kW").getAsDouble(), 0.01 * 7592.0, column::toString);
    assertEquals(-4205.0, column.get("condenserDuty_kW").getAsDouble(), 0.01 * 4205.0);
    assertEquals(62.1, column.get("condenserTemperature_C").getAsDouble(), 0.3);
    assertEquals(116.85, column.get("reboilerTemperature_C").getAsDouble(), 0.01);
    assertEquals(16, column.get("numberOfTrays").getAsInt());
    assertEquals(1.5, column.get("specifiedRefluxRatio").getAsDouble(), 1.0e-9);
    assertFalse(reply.has("warnings") && reply.get("warnings").toString().contains("condenserTemperature"));

    ProcessSystem process = ProcessSystem.fromJsonAndRun(columnCase("'refluxRatio':1.5")).getProcessSystem();
    neqsim.process.equipment.distillation.DistillationColumn solved = (neqsim.process.equipment.distillation.DistillationColumn) process
        .getUnit("col");
    double products = solved.getGasOutStream().getFluid().getEnthalpy("J")
        + solved.getLiquidOutStream().getFluid().getEnthalpy("J");
    double feed = ((neqsim.process.equipment.stream.StreamInterface) process.getUnit("feed")).getFluid()
        .getEnthalpy("J");
    double duties = process.getAutomation().getVariableValue("col.reboilerDuty", "kW")
        + process.getAutomation().getVariableValue("col.condenserDuty", "kW");
    assertEquals((products - feed) / 1000.0, duties, 5.0);
  }

  /** Reflux ratio and condenser temperature together give a warning, and one of them alone does not. */
  @Test
  void unusedCondenserTemperatureIsTold() {
    String both = ProcessRunner.run(columnCase("'refluxRatio':1.5,'condenserTemperature':[280.0,'K']"));
    assertTrue(both.contains("condenserTemperature is not used, because refluxRatio is given"), both);
    ProcessSystem process = ProcessSystem.fromJsonAndRun(columnCase("'refluxRatio':1.5")).getProcessSystem();
    assertThrows(IllegalArgumentException.class,
        () -> process.getAutomation().setVariableValue("col.condenserTemperature", 300.0, "K"));
  }

  /** A sweep of the reflux ratio must give both duties. */
  @Tag("slow")
  @Test
  void refluxSweepGivesTheDuties() {
    JsonObject study = JsonParser.parseString(ParametricStudyRunner.run("{\"baseProcess\":"
        + columnCase("'refluxRatio':1.5") + ",\"sweeps\":[{\"address\":\"col.condenserRefluxRatio\",\"unit\":\"\","
        + "\"values\":[1.5,2.0]}],\"outputs\":[{\"address\":\"col.reboilerDuty\",\"unit\":\"kW\"},"
        + "{\"address\":\"col.condenserDuty\",\"unit\":\"kW\"}]}")).getAsJsonObject();
    JsonArray cases = study.getAsJsonArray("cases");
    double[] reboiler = new double[2];
    for (int i = 0; i < 2; i++) {
      JsonObject outputs = cases.get(i).getAsJsonObject().getAsJsonObject("outputs");
      reboiler[i] = outputs.get("col.reboilerDuty").getAsDouble();
      assertTrue(outputs.get("col.condenserDuty").getAsDouble() < -4000.0, study::toString);
    }
    assertTrue(reboiler[1] > reboiler[0] && reboiler[0] > 7000.0, study::toString);
  }

  /**
   * Runs the pump of NeqSim-Colab issue 729 on the liquid of a separator.
   *
   * @param properties more pump properties in single quotes
   * @return reply of runProcess
   */
  private static JsonObject pumpCase(String properties) {
    return JsonParser.parseString(ProcessRunner.run(("{'fluid':{'model':'SRK','temperature':318.15,'pressure':10.0,"
        + "'mixingRule':'classic','components':{'methane':0.05,'ethane':0.03,'propane':0.05,'n-butane':0.05,"
        + "'n-hexane':0.2,'n-heptane':0.3,'nC10':0.32}},'process':[{'type':'Stream','name':'feed','properties':{"
        + "'flowRate':[100000.0,'kg/hr'],'temperature':[45.0,'C'],'pressure':[10.0,'bara']}},"
        + "{'type':'ThrottlingValve','name':'V','inlet':'feed','properties':{'outletPressure':[3.0,'bara']}},"
        + "{'type':'Separator','name':'sep','inlet':'V.outlet'},{'type':'Pump','name':'P1','inlet':'sep.liquidOut',"
        + "'properties':{'outletPressure':[25.0,'bara'],'isentropicEfficiency':0.7" + properties + "}}]}")
        .replace('\'', '"'))).getAsJsonObject();
  }

  /** A pump on boiling liquid must be told, and the height of the vessel must count. */
  @Test
  void pumpWithoutSuctionHeadIsTold() {
    JsonObject checked = pumpCase(",'checkNPSH':true");
    assertEquals("warning", checked.getAsJsonObject("qualityGate").get("verdict").getAsString());
    String summary = checked.getAsJsonObject("qualityGate").get("summary").getAsString();
    assertTrue(summary.startsWith("Pump 'P1': NPSH available") && summary.contains("required 8.0 m (estimate)"),
        summary);

    // Since issue 965 the gate also tells this when checkNPSH is not given.
    JsonObject unchecked = pumpCase("");
    assertEquals("warning", unchecked.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(unchecked.get("warnings").toString().contains("Give suctionLiquidHeight in m"));

    JsonObject raised = pumpCase(",'checkNPSH':true,'suctionLiquidHeight':15.0");
    assertEquals("passed", raised.getAsJsonObject("qualityGate").get("verdict").getAsString(), raised::toString);
    assertFalse(raised.has("warnings") && raised.get("warnings").toString().contains("P1"));
  }

  /**
   * Builds the water pump of NeqSim-Colab issue 965.
   *
   * @param temperatureC water temperature in C
   * @param pressureBara suction pressure in bara
   * @param properties more pump properties in single quotes
   * @return fluid and process fields without the outer braces, in single quotes
   */
  private static String waterPump(double temperatureC, double pressureBara, String properties) {
    return "'fluid':{'model':'CPA','temperature':" + (temperatureC + 273.15) + ",'pressure':" + pressureBara
        + ",'mixingRule':'10','components':{'water':1.0}},'process':[{'type':'Stream','name':'feed','properties':{"
        + "'flowRate':[50000.0,'kg/hr'],'temperature':[" + temperatureC + ",'C'],'pressure':[" + pressureBara
        + ",'bara']}},{'type':'Pump','name':'booster','inlet':'feed','properties':{'outletPressure':[12.0,'bara'],"
        + "'isentropicEfficiency':0.72" + properties + "}}]";
  }

  /**
   * Runs a definition that is written with single quotes.
   *
   * @param fields fields of the definition without the outer braces
   * @return reply of runProcess
   */
  private static JsonObject runFields(String fields) {
    return JsonParser.parseString(ProcessRunner.run(("{" + fields + "}").replace('\'', '"'))).getAsJsonObject();
  }

  /**
   * Counts the entries of the top-level warnings that contain a text.
   *
   * @param reply reply of runProcess
   * @param text text to look for
   * @return number of warnings with the text
   */
  private static int warningCount(JsonObject reply, String text) {
    int count = 0;
    for (JsonElement warning : reply.has("warnings") ? reply.getAsJsonArray("warnings") : new JsonArray()) {
      count += warning.getAsString().contains(text) ? 1 : 0;
    }
    return count;
  }

  /** The gate and the warnings must tell the suction shortage once, with and without the operating report. */
  @Test
  void shortSuctionMarginReachesTheReply() {
    String pump = waterPump(80.0, 0.4736, "");
    for (String option : new String[] {"", "'includeOperatingReport':true,"}) {
      JsonObject reply = runFields(option + pump);
      JsonObject gate = reply.getAsJsonObject("qualityGate");
      assertEquals("warning", gate.get("verdict").getAsString(), reply::toString);
      assertTrue(gate.get("summary").getAsString().contains("which is 6.44 m short"), gate::toString);
      assertTrue(reply.get("validationIssues").toString().contains("PUMP_NPSH_MARGIN"), reply::toString);
      assertEquals(1, warningCount(reply, "booster"), () -> reply.get("warnings").toString());
    }
    JsonObject check = runFields("'includeOperatingReport':true," + pump).getAsJsonObject("operatingReport")
        .getAsJsonObject("equipment").getAsJsonObject("booster").getAsJsonObject("suctionCheck");
    assertEquals(-6.444, check.get("margin_m").getAsDouble(), 0.005);
  }

  /** A healthy margin and a sufficient liquid height must keep the gate, and an unknown margin must not. */
  @Test
  void suctionWarningFollowsTheMargin() {
    String raised = waterPump(80.0, 0.4736, ",'suctionLiquidHeight':8.0");
    for (String fields : new String[] {waterPump(20.0, 5.0, ""), raised}) {
      JsonObject reply = runFields("'includeOperatingReport':true," + fields);
      assertEquals("passed", reply.getAsJsonObject("qualityGate").get("verdict").getAsString(), reply::toString);
      assertEquals(0, warningCount(reply, "booster"));
    }
    JsonObject unknown = runFields(waterPump(20.0, 5.0, ",'NPSHMargin':0.0"));
    assertEquals("warning", unknown.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(1, warningCount(unknown, "suction margin is unknown"));
  }

  /** Dense gas has no boiling point, so only the gas at the inlet is told and not a suction head. */
  @Test
  void gasAtThePumpInletIsNotCalledShortSuction() {
    JsonObject reply = runFields(waterPump(40.0, 120.0, "").replace("'CPA'", "'SRK'").replace("'10'", "'classic'")
        .replace("'water'", "'CO2'").replace("[12.0,", "[200.0,"));
    String issues = reply.get("validationIssues").toString();
    assertTrue(issues.contains("PUMP_GAS_INLET") && !issues.contains("PUMP_NPSH_MARGIN"), issues);
    assertEquals(0, warningCount(reply, "NPSH"));
  }

  /** In a model with areas, the warning must name the area and the pump. */
  @Test
  void shortSuctionMarginIsToldForAnArea() {
    String pump = waterPump(80.0, 0.4736, "");
    JsonObject reply = runFields("'includeOperatingReport':true,'areas':{'utility':{" + pump + "}}");
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString(), reply::toString);
    assertEquals(1, warningCount(reply, "utility: Pump 'booster': NPSH available"), reply::toString);
    assertEquals(1, warningCount(reply, "booster"));
  }

  /** The other warnings of the operating report must also be at the reply level. */
  @Test
  void hotDischargeInTheOperatingReportReachesTheWarnings() {
    JsonObject reply = runFields("'includeOperatingReport':true,'maxDischargeTemperature_C':60.0,'fluid':{"
        + "'model':'SRK','temperature':303.15,'pressure':30.0,'mixingRule':'classic','components':{"
        + "'methane':1.0}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[50000.0,'kg/hr'],'temperature':[30.0,'C'],"
        + "'pressure':[30.0,'bara']}},{'type':'Compressor','name':'K1','inlet':'feed','properties':{"
        + "'outletPressure':[60.0,'bara'],'isentropicEfficiency':0.75}}]");
    assertEquals(1, warningCount(reply, "K1: High discharge temperature"), reply::toString);
  }
}
