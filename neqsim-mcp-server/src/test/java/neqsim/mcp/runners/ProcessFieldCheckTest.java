package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.catalog.InputFieldCheck.UnusedField;
import neqsim.mcp.catalog.ProcessFieldCheck;
import neqsim.mcp.catalog.SchemaCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks that a field outside the fluids and the units of a process can not be ignored without a word.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ProcessFieldCheckTest {
  private static final String FLUID = "'fluid':{'model':'SRK','temperature':300,'pressure':30,"
      + "'components':{'methane':0.9,'ethane':0.1}}";
  private static final String FEED = "{'type':'Stream','name':'feed','properties':{'flowRate':[10000,'kg/hr']}}";
  private static final String VESSEL = "{'type':'Separator','name':'V','inlet':'feed'}";
  private static final String STAGE = "'compressor':'K','suctionMixer':'M','coldRecycleValve':'ASV','coldRecycle':'R'";

  /**
   * Parses JSON that is written with single quotes.
   *
   * @param text JSON text
   * @return parsed object
   */
  private static JsonObject json(String text) {
    return JsonParser.parseString(text.replace('\'', '"')).getAsJsonObject();
  }

  /**
   * Writes a process with a feed and a separator.
   *
   * @param extra fields at the top, each followed by a comma
   * @return process definition
   */
  private static String single(String extra) {
    return "{" + extra + FLUID + ",'process':[" + FEED + "," + VESSEL + "]}";
  }

  /**
   * Writes a plant with one area.
   *
   * @param top fields beside {@code areas}, each followed by a comma
   * @param inArea fields in the area, each followed by a comma
   * @return process definition
   */
  private static String plant(String top, String inArea) {
    return "{" + top + "'areas':{'a':" + single(inArea) + "}}";
  }

  private static String verdict(JsonObject reply) {
    return reply.getAsJsonObject("qualityGate").get("verdict").getAsString();
  }

  /**
   * A misspelled name, and a right name at the wrong level, give the same warning before and after the calculation.
   *
   * @param top fields at the top
   * @param inArea fields in the area, or none for a single process
   * @param message expected text
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      "'includeOperatingReports':true, | | 'includeOperatingReports' is not used by run_process. Did you mean 'includeOperatingReport'?",
      "'autoSizing':{'enabled':true,'safetyFactr':1.5}, | | 'autoSizing.safetyFactr' is not used by run_process. Did you mean 'safetyFactor'?",
      "'maxIterations':3, | | 'maxIterations' is not used by run_process without 'areas'.",
      "'connections':[{'from':'feed','to':'V','targetPrt':'inlet'}], | | 'connections[0].targetPrt' is not used by run_process. Did you mean 'targetPort'?",
      "'flowTolerence':0.001, | `` | 'flowTolerence' is not used by run_process. Did you mean 'flowTolerance'?",
      "'interAreaLink':[], | `` | 'interAreaLink' is not used by run_process. Did you mean 'interAreaLinks'?",
      "'fluid':{}, | `` | 'fluid' is not used by run_process beside 'areas', only inside each area.",
      "`` | 'autoSizing':{'enabled':true}, | 'areas.a.autoSizing' is not used by run_process inside an area, only beside 'areas'.",
      "`` | 'designCapacitys':{}, | 'areas.a.designCapacitys' is not used by run_process. Did you mean 'designCapacities'?"})
  void validationAndRunNameTheField(String top, String inArea, String message) {
    String input = (inArea == null ? single(top) : plant(top, inArea)).replace('\'', '"');
    JsonObject preflight = json(Validator.validate(input));
    assertTrue(preflight.get("valid").getAsBoolean(), preflight::toString);
    assertTrue(preflight.toString().contains(message), preflight::toString);
    JsonObject reply = json2(ProcessRunner.run(input));
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("warning", verdict(reply));
    assertTrue(reply.get("warnings").toString().contains(message), reply.get("warnings")::toString);
  }

  /**
   * Parses a reply, which can have single quotes in its texts.
   *
   * @param reply reply of a tool
   * @return parsed reply
   */
  private static JsonObject json2(String reply) {
    return JsonParser.parseString(reply).getAsJsonObject();
  }

  /**
   * Every level of an anti-surge stage is checked.
   *
   * @param extra misspelled part of the stage
   * @param path path of the field in the stage
   * @param suggestion right name
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '`', value = {"'recycleDesing':{} | recycleDesing | recycleDesign",
      "'recycleDesign':{'controlMargn':0.2} | recycleDesign.controlMargn | controlMargin",
      "'valveStrokeTime':{} | valveStrokeTime | valveStrokeTimes",
      "'speedControl':{'minimunSpeed':4000} | speedControl.minimunSpeed | minimumSpeed",
      "'generateScreeningMaps':true | generateScreeningMaps | generateScreeningMap"})
  void antiSurgeStagesAreChecked(String extra, String path, String suggestion) {
    JsonObject definition = json(single("'antiSurgeSystems':[{'name':'S','stages':[{" + STAGE + "," + extra + "}]}],"));
    List<UnusedField> unused = ProcessFieldCheck.find(definition);
    assertEquals(1, unused.size(), unused::toString);
    assertEquals("antiSurgeSystems[0].stages[0]." + path, unused.get(0).path());
    assertEquals(suggestion, unused.get(0).suggestion());
  }

  /** An input with an unread field is not said to satisfy the schema, and a right one is. */
  @Test
  void schemaIsOnlyOkWithoutUnreadFields() {
    String call = "{\"tool\":\"runProcess\",\"input\":%s}";
    String wrong = Validator.validate(String.format(call, single("'autoSizeing':{},").replace('\'', '"')));
    assertTrue(wrong.contains(Validator.UNKNOWN_PROCESS_FIELD), wrong);
    assertFalse(wrong.contains("SCHEMA_OK"), wrong);
    String right = Validator.validate(String.format(call, single("'autoSizing':{'enabled':true},").replace('\'', '"')));
    assertTrue(right.contains("SCHEMA_OK"), right);
    assertFalse(right.contains(Validator.UNKNOWN_PROCESS_FIELD), right);
  }

  /** Notes, names with an underscore, advisory data and the definition of an exported plant give no warning. */
  @Test
  void acceptsNotesAndExportedDefinitions() {
    assertTrue(ProcessFieldCheck.find(json(single("'name':'n','description':'d','_source':'x','metadata':{'a':1},")))
        .isEmpty());
    JsonObject reply = json2(ProcessRunner.run(plant("'maxIterations':10,'runStep':false,", "").replace('\'', '"')));
    assertEquals("passed", verdict(reply), reply.get("warnings")::toString);
    assertTrue(ProcessFieldCheck.find(reply.getAsJsonObject("processDefinition")).isEmpty());
    neqsim.process.processmodel.ProcessModel model = new neqsim.process.processmodel.ProcessModel();
    model.add("a",
        neqsim.process.processmodel.ProcessSystem.fromJsonAndRun(single("").replace('\'', '"')).getProcessSystem());
    JsonObject exported = json2(model.toJson());
    assertTrue(exported.has("useFlashWarmStart"), exported.keySet()::toString);
    assertTrue(ProcessFieldCheck.find(exported).isEmpty(), () -> ProcessFieldCheck.find(exported).toString());
  }

  /**
   * Blocks with the wrong type are left to the checks that explain the type.
   *
   * @param definition definition with a wrong type
   */
  @ParameterizedTest
  @ValueSource(strings = {"{'areas':{'a':5},'interAreaLinks':7,'antiSurgeSystems':'x','autoSizing':[1]}",
      "{'areas':[],'connections':null}", "{'antiSurgeSystems':[1,null,{'stages':{}}],'process':3}", "{}"})
  void wrongTypesAreNoFailure(String definition) {
    assertEquals(List.of(),
        ProcessFieldCheck.find(json(definition)).stream().filter(field -> field.selected() == null).toList());
  }

  /** The process examples of the server have only fields that are read. */
  @Test
  void shippedProcessExamplesAreClean() {
    int checked = 0;
    for (String name : ExampleCatalog.getExampleNames("process")) {
      JsonObject example = json2(ExampleCatalog.getExample("process", name));
      if (example.has("process") || example.has("areas")) {
        assertEquals(List.of(), ProcessFieldCheck.find(example), name);
        checked++;
      }
    }
    assertTrue(checked > 2, "only " + checked + " examples were checked");
  }

  /**
   * The dynamic run names a field of its process definition once, also when the block stands beside the definition.
   *
   * @param place where the block stands
   */
  @ParameterizedTest
  @ValueSource(strings = {"inside", "beside"})
  void dynamicRunNamesTheFieldOnce(String place) {
    String block = "'antiSurgeSystems':[{'name':'S','stages':[{" + STAGE + ",'recycleDesing':{}}]}],";
    boolean inside = "inside".equals(place);
    String request = "{" + (inside ? "" : block) + "'duration_seconds':1,'timeStep_seconds':1,'processJson':"
        + single(inside ? block : "") + "}";
    JsonObject reply = json2(DynamicRunner.run(request.replace('\'', '"')));
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("warning", verdict(reply));
    assertEquals(1, count(reply.getAsJsonArray("warnings"), "recycleDesing"), reply.get("warnings")::toString);
  }

  /** A dynamic run of a plant repeats the warnings, since its reply does not show those of the first solution. */
  @Test
  void dynamicRunOfAPlantNamesTheField() {
    String request = "{'duration_seconds':1,'timeStep_seconds':1,'processJson':" + plant("'flowTolerence':0.1,", "")
        + "}";
    JsonObject reply = json2(DynamicRunner.run(request.replace('\'', '"')));
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals(1, count(reply.getAsJsonArray("warnings"), "'flowTolerence'"), reply.get("warnings")::toString);
  }

  /** A workflow step gives the warning, and a task parameter of another step gives none for the process. */
  @Test
  void workflowsAndTasksNameOnlyUnreadFields() {
    JsonObject workflow = json2(TaskSolverRunner.composeWorkflow(
        ("{'workflow':'w','steps':[{'runner':'process','name':'plant','input':" + single("'autoSizeing':{},") + "}]}")
            .replace('\'', '"')));
    assertEquals("warning", verdict(workflow));
    assertTrue(workflow.get("warnings").toString().contains("Did you mean 'autoSizing'?"));

    JsonObject task = json2(TaskSolverRunner.solveTask(
        ("{'task':'separation train'," + "'parameters':{'autoSizing':{'enabled':true,'safetyFactr':2},'foo_bar':3},"
            + single("").substring(1)).replace('\'', '"')));
    JsonArray warnings = task.getAsJsonArray("warnings");
    assertTrue(count(warnings, "'autoSizing.safetyFactr'") > 0, warnings::toString);
    assertEquals(1, count(warnings, "foo_bar"), warnings::toString);
    assertEquals(0, count(warnings, "'components'"), warnings::toString);
  }

  /**
   * Counts the warnings that contain a text.
   *
   * @param warnings warnings of a reply
   * @param text text to find
   * @return number of warnings
   */
  private static long count(JsonArray warnings, String text) {
    return warnings.asList().stream().filter(warning -> warning.toString().contains(text)).count();
  }

  /**
   * Every field that the code reads at the top of a definition is known to the check. A new field that is missing here
   * would give a false warning.
   *
   * @throws IOException if a source can not be read
   */
  @Test
  void everyFieldThatIsReadIsKnown() throws IOException {
    String core = "neqsim-process/src/main/java/neqsim/process/processmodel/";
    Set<String> read = fieldsIn(Files.readString(source(core + "JsonProcessBuilder.java")), "root");
    String runner = Files.readString(source("neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ProcessRunner.java"));
    read.addAll(fieldsIn(runner, "root|request"));
    assertTrue(read.containsAll(Set.of("designCapacities", "interAreaLinks", "antiSurgeSystems")), read::toString);
    // Nodes and elements are a well network, which has its own schema. Equipment is only counted, for older requests.
    read.removeAll(Set.of("nodes", "elements", "equipment"));
    for (String name : read) {
      JsonObject definition = new JsonObject();
      definition.addProperty(name, 1);
      List<UnusedField> unused = ProcessFieldCheck.find(definition);
      assertTrue(unused.isEmpty() || unused.get(0).selected() != null, name);
    }
  }

  /**
   * The schema of an anti-surge stage has the same fields as the code that reads it.
   *
   * @throws IOException if the source can not be read
   */
  @Test
  void antiSurgeSchemaMatchesTheRunner() throws IOException {
    String source = Files.readString(source("neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ProcessRunner.java"));
    Set<String> read = new TreeSet<>();
    for (String method : List.of("JsonObject applyAntiSurgeSystems(", "JsonObject bindAntiSurgeStage(",
        "void configureAntiSurgeStage(")) {
      int start = source.indexOf(method);
      assertTrue(start > 0, method);
      String body = source.substring(start, source.indexOf("\n  }\n", start));
      read.addAll(fieldsIn(body, "definition|systemDefinition|stageDefinition|design|recycle|strokes|speedControl"));
    }
    Set<String> described = new TreeSet<>();
    collectNames(JsonParser.parseString(SchemaCatalog.processInputSchema()).getAsJsonObject()
        .getAsJsonObject("properties").getAsJsonObject("antiSurgeSystems"), described);
    assertEquals(read, described);
  }

  /**
   * Finds the field names that Java code reads from some variables.
   *
   * @param code Java source
   * @param variables names of the variables, separated by a bar
   * @return field names
   */
  private static Set<String> fieldsIn(String code, String variables) {
    Matcher matcher = Pattern.compile("\\b(?:" + variables + ")(?:\\.(?:has|get|getAs\\w+)\\(|,\\s*)\"(\\w+)\"")
        .matcher(code);
    Set<String> names = new TreeSet<>();
    while (matcher.find()) {
      names.add(matcher.group(1));
    }
    return names;
  }

  /**
   * Collects the field names of a schema at all levels.
   *
   * @param schema schema
   * @param names receives the names
   */
  private static void collectNames(JsonObject schema, Set<String> names) {
    if (schema.has("items")) {
      collectNames(schema.getAsJsonObject("items"), names);
    }
    if (schema.has("properties")) {
      for (java.util.Map.Entry<String, JsonElement> field : schema.getAsJsonObject("properties").entrySet()) {
        names.add(field.getKey());
        collectNames(field.getValue().getAsJsonObject(), names);
      }
    }
  }

  /**
   * Finds a source file from the repository root or from the module.
   *
   * @param path path from the repository root
   * @return existing path
   */
  private static Path source(String path) {
    Path fromRoot = Path.of(path);
    return Files.exists(fromRoot) ? fromRoot : Path.of("..").resolve(path);
  }
}
