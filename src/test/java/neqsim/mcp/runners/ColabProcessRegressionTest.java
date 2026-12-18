package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.readwrite.EclipseFluidReadWrite;

/**
 * Regression cases from NeqSim-Colab issues 231, 234 through 236, 271 and 306.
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
    assertTrue(graph.contains("style feed_gas "));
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
}
