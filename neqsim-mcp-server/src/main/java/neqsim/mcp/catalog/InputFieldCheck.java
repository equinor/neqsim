package neqsim.mcp.catalog;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.runners.FlatArguments;

/**
 * Finds input fields that a tool does not read, such as a misspelled name.
 *
 * <p>
 * A runner uses its default when a field is missing. A misspelled field therefore gives a result for another case than
 * the caller asked for. This check walks through the input and the input schema of the tool side by side, and reports
 * every field that the schema does not have, with a similar known name when the suggestion is unambiguous.
 * </p>
 *
 * <p>
 * The answer is only right when the schema lists every field that the runner reads. The check is therefore limited to
 * the tools in {@link #COMPLETE_SCHEMAS}. A test compares these schemas with the source code of the runners.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class InputFieldCheck {
  /** Name of the dynamic simulation tool. */
  private static final String DYNAMIC = "run_dynamic";

  /** Field of the dynamic simulation tool that holds the process definition. */
  private static final String PROCESS_JSON = "processJson";

  /** Blocks of a process definition that only a dynamic run reads. */
  private static final List<String> DYNAMIC_BLOCKS = List.of("controlPhilosophy", "highPressureTrip");

  /** Names of a fluid field that a process definition reads besides the ones in its schema. */
  private static final Set<String> FLUID_ALIASES = Set.of("temperature_C", "pressure_bara");

  /** Tools with an input schema that lists every field the runner reads. */
  static final Set<String> COMPLETE_SCHEMAS = Set.of("run_flash", "get_property_table", "get_phase_envelope",
      "run_pipeline", "run_water_hammer", "run_chemistry", "run_relief", "design_utilities", "run_field_economics",
      "run_bioprocess", "run_sil", "run_lopa", "run_flare_network", "run_flow_assurance", "run_pvt",
      "calculate_standard", "size_equipment", "run_reservoir", "run_risk_matrix", DYNAMIC);

  /** Notes that callers add for themselves. They never change a calculation, so they give no warning. */
  private static final Set<String> NOTES = Set.of("name", "id", "tag", "description", "comment", "title", "note",
      "notes", "$schema");

  /** Values of the pipeline analysis that hand the input over to the water hammer tool, in lower case. */
  private static final Set<String> WATER_HAMMER = Set.of("waterhammer", "liquidhammer", "hydraulictransient");

  /** Name of the pipeline runner. */
  private static final String PIPELINE = "run_pipeline";

  /** Name of the water-hammer runner. */
  private static final String HAMMER = "run_water_hammer";

  /** JSON serializer for replies. A null in a reply means that there is no value, so it must not disappear. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues()
      .serializeNulls().create();

  /** Parsed schemas by tool name. Building the text of a schema again for every call would be a waste of time. */
  private static final Map<String, JsonObject> SCHEMAS = new ConcurrentHashMap<>();

  /**
   * Utility class.
   */
  private InputFieldCheck() {
  }

  /**
   * One input field that the tool does not read.
   *
   * @param path path in the input, such as {@code pipe.roughnes_m}
   * @param name name of the field
   * @param suggestion known field that was probably meant, or null
   * @param selected calculation that does not read the field although the tool has it for another one, such as
   * {@code in the analysis erosion}, or null
   */
  public record UnusedField(String path, String name, String suggestion, String selected) {

    /**
     * Creates a finding that holds for every use of the tool.
     *
     * @param path path in the input
     * @param name name of the field
     * @param suggestion known field that was probably meant, or null
     */
    public UnusedField(String path, String name, String suggestion) {
      this(path, name, suggestion, null);
    }

    /**
     * Explains the finding to the caller.
     *
     * @param toolName name of the tool
     * @return message with the suggestion, when there is one
     */
    public String message(String toolName) {
      return "Input '" + path + "' is not used by " + toolName + (selected == null ? "." : " " + selected + ".")
          + (suggestion == null ? "" : " Did you mean '" + suggestion + "'?");
    }
  }

  /**
   * Tells whether unknown fields can be found for a tool.
   *
   * @param toolName snake_case tool name
   * @return true when the schema of the tool lists every field that the runner reads
   */
  public static boolean covers(String toolName) {
    return COMPLETE_SCHEMAS.contains(toolName);
  }

  /**
   * Finds the fields that a tool does not read.
   *
   * @param toolName snake_case tool name
   * @param arguments input of the tool, as runner input or as flat MCP arguments
   * @return unused fields in the order of the input, empty when there are none or when the tool is not covered
   */
  public static List<UnusedField> find(String toolName, JsonObject arguments) {
    return find(toolName, arguments, FlatArguments.toRunnerInput(arguments), Collections.emptySet());
  }

  /**
   * Finds the fields that the runner of a tool does not read when it gets this input directly, without the conversion
   * of flat MCP arguments. A separate unit, such as {@code temperatureUnit}, is then not read.
   *
   * @param toolName snake_case tool name
   * @param input runner input
   * @param alsoKnown top-level fields that the caller of the runner reads itself
   * @return unused fields in the order of the input, empty when there are none or when the tool is not covered
   */
  public static List<UnusedField> findInRunnerInput(String toolName, JsonObject input, Set<String> alsoKnown) {
    List<UnusedField> unused = new ArrayList<>(find(toolName, input, input, alsoKnown));
    unused.removeIf(field -> field.path().equals(field.name()) && alsoKnown.contains(field.name()));
    return unused;
  }

  /**
   * Finds the fields that a tool does not read.
   *
   * @param toolName snake_case tool name
   * @param arguments input as the caller sent it
   * @param runnerInput the same input in the form that the runner gets
   * @param suggested top-level fields that can be suggested besides the ones in the schema
   * @return unused fields in the order of the input
   */
  private static List<UnusedField> find(String toolName, JsonObject arguments, JsonObject runnerInput,
      Set<String> suggested) {
    if (!covers(toolName)) {
      return Collections.emptyList();
    }
    List<UnusedField> unused = new ArrayList<>();
    if (DYNAMIC.equals(toolName)) {
      return findDynamicFields(arguments);
    }
    if (HAMMER.equals(toolName) || PIPELINE.equals(toolName) && isWaterHammer(arguments)) {
      // The pipeline tool hands this input over, so the fields of the water hammer tool count. The field that selects
      // the analysis has done its work by then.
      Set<String> selector = isWaterHammer(arguments) ? Set.of("analysis", "mode") : Collections.emptySet();
      collect(schemaOf(HAMMER), arguments, "", selector, unused);
      return unused;
    }
    if (SelectedFields.covers(toolName)) {
      return findSelectedFields(toolName, arguments);
    }
    JsonObject schema = schemaOf(toolName);
    JsonObject input = withoutUsedUnits(arguments, runnerInput);
    Set<String> alsoKnown = new LinkedHashSet<>(suggested);
    if (PIPELINE.equals(toolName)) {
      alsoKnown
          .addAll(schema.getAsJsonObject("properties").getAsJsonObject("pipe").getAsJsonObject("properties").keySet());
    }
    collect(schema, input, "", alsoKnown, unused);
    return unused;
  }

  /**
   * Finds the fields that a dynamic run does not read, in the request and in a process definition inside it. The units
   * of the process are not checked here, because the process builder refuses an unknown equipment property.
   *
   * @param request input of the dynamic tool
   * @return unused fields with their path in the request
   */
  private static List<UnusedField> findDynamicFields(JsonObject request) {
    List<UnusedField> unused = new ArrayList<>();
    collect(schemaOf(DYNAMIC), request, "", Collections.emptySet(), unused);
    JsonElement definition = request.get(PROCESS_JSON);
    if (definition != null && definition.isJsonObject()) {
      JsonObject process = definition.getAsJsonObject();
      List<UnusedField> inside = new ArrayList<>(findDefinitionFluidFields(process));
      inside.addAll(findDynamicBlockFields(process));
      for (UnusedField field : inside) {
        unused.add(new UnusedField(PROCESS_JSON + "." + field.path(), field.name(), field.suggestion()));
      }
    }
    return unused;
  }

  /**
   * Finds unread fields in the blocks of a process definition that only a dynamic run reads.
   *
   * @param definition process definition
   * @return unused fields in the control philosophy and in the high-pressure trip
   */
  private static List<UnusedField> findDynamicBlockFields(JsonObject definition) {
    JsonObject blocks = schemaOf("run_process").getAsJsonObject("properties");
    List<UnusedField> unused = new ArrayList<>();
    for (String block : DYNAMIC_BLOCKS) {
      if (definition.has(block)) {
        collect(blocks.getAsJsonObject(block), definition.get(block), block, Collections.emptySet(), unused);
      }
    }
    return unused;
  }

  /**
   * Describes the unread fields of a request and of its process definition for the reply of a dynamic run. The
   * definition is a separate argument, because a request can also name a registered model.
   *
   * @param request input of the dynamic tool
   * @param definition process definition that the run uses
   * @return one warning for each field, empty when all are read
   */
  public static List<String> dynamicWarnings(JsonObject request, JsonObject definition) {
    List<UnusedField> unused = new ArrayList<>();
    collect(schemaOf(DYNAMIC), request, "", Collections.emptySet(), unused);
    unused.addAll(findDynamicBlockFields(definition));
    List<String> warnings = new ArrayList<>();
    for (UnusedField field : unused) {
      warnings.add(defaultWarning(field, DYNAMIC));
    }
    return warnings;
  }

  /**
   * Finds unknown fields at one level of a request that has no schema of its own, such as the step of a workflow.
   *
   * @param input object to check
   * @param path path of the object in the request, empty at the top
   * @param known fields that are read
   * @return unknown fields, without free notes such as {@code description}
   */
  public static List<UnusedField> findUnknown(JsonObject input, String path, Set<String> known) {
    List<UnusedField> unused = new ArrayList<>();
    for (String name : input.keySet()) {
      if (!known.contains(name) && !NOTES.contains(name)) {
        unused.add(new UnusedField(path.isEmpty() ? name : path + "." + name, name,
            suggest(name, new JsonObject(), known, input)));
      }
    }
    return unused;
  }

  /**
   * Names the fields at the top level of a tool input.
   *
   * @param toolName snake_case tool name
   * @return field names in the schema
   */
  public static Set<String> topLevelFields(String toolName) {
    return schemaOf(toolName).getAsJsonObject("properties").keySet();
  }

  /**
   * Names the fields of a fluid definition.
   *
   * @return field names in the schema of a process, and the other names that are read
   */
  public static Set<String> fluidFields() {
    Set<String> names = new LinkedHashSet<>(schemaOf("run_process").getAsJsonObject("properties")
        .getAsJsonObject("fluid").getAsJsonObject("properties").keySet());
    names.addAll(FLUID_ALIASES);
    return names;
  }

  /**
   * Finds the fields that a tool with one schema for several calculations does not read. The input is compared with the
   * part of the schema that belongs to the selected calculation. These tools read their input as it is written: they
   * have no flat form, so a unit beside a number is not read.
   *
   * @param toolName snake_case tool name, one of {@link SelectedFields#covers(String)}
   * @param input input of the tool
   * @return unused fields, compared with the whole schema when the selection is missing or does not exist
   */
  private static List<UnusedField> findSelectedFields(String toolName, JsonObject input) {
    JsonObject schema = schemaOf(toolName);
    JsonObject all = schema.getAsJsonObject("properties");
    SelectedFields.Selection selection = SelectedFields.of(toolName, input, all);
    List<UnusedField> unused = new ArrayList<>();
    if (selection == null) {
      collect(schema, input, "", Collections.emptySet(), unused);
      return unused;
    }
    JsonObject part = new JsonObject();
    part.add("properties", selection.properties());
    List<UnusedField> found = new ArrayList<>();
    collect(part, input, "", Collections.emptySet(), found);
    for (UnusedField field : found) {
      boolean ofOtherCalculation = field.path().equals(field.name()) && all.has(field.name());
      unused.add(
          ofOtherCalculation ? new UnusedField(field.path(), field.name(), field.suggestion(), selection.description())
              : field);
    }
    return unused;
  }

  /**
   * Returns the parsed input schema of a tool.
   *
   * @param toolName snake_case tool name
   * @return input schema
   */
  private static JsonObject schemaOf(String toolName) {
    return SCHEMAS.computeIfAbsent(toolName,
        name -> JsonParser.parseString(SchemaCatalog.getSchema(name, "input")).getAsJsonObject());
  }

  /**
   * Describes every unread field in the fluids of a process definition, for tools that solve a process as a part of
   * their work. Such a tool must repeat the warning, since its reply does not show the reply of the process run.
   *
   * @param definition process definition, with one area or with {@code areas}
   * @return one warning for each field, empty when all are read
   */
  public static List<String> processFluidWarnings(JsonObject definition) {
    List<String> warnings = new ArrayList<>();
    for (UnusedField field : findDefinitionFluidFields(definition)) {
      warnings.add(defaultWarning(field, "run_process"));
    }
    return warnings;
  }

  /**
   * Finds every unread field in the fluids of a process definition.
   *
   * @param definition process definition, with one area or with {@code areas}
   * @return unused fields with their path in the definition
   */
  private static List<UnusedField> findDefinitionFluidFields(JsonObject definition) {
    if (!definition.has("areas") || !definition.get("areas").isJsonObject()) {
      return findProcessFluidFields(definition);
    }
    List<UnusedField> unused = new ArrayList<>();
    for (Map.Entry<String, JsonElement> area : definition.getAsJsonObject("areas").entrySet()) {
      if (area.getValue().isJsonObject()) {
        for (UnusedField field : findProcessFluidFields(area.getValue().getAsJsonObject())) {
          unused.add(new UnusedField("areas." + area.getKey() + "." + field.path(), field.name(), field.suggestion()));
        }
      }
    }
    return unused;
  }

  /**
   * Writes the warning for the reply of a tool.
   *
   * @param field field that was not read
   * @param toolName name of the tool
   * @return warning text
   */
  public static String defaultWarning(UnusedField field, String toolName) {
    return field.message(toolName) + " A default value may be used instead.";
  }

  /**
   * Checks only the named fields of fluid definitions in a single process area. Component names, cut data and other
   * nested objects are not field names at this level. The rest of the process input is not a complete schema.
   *
   * @param process single-area process definition
   * @return unused top-level fluid fields, qualified by their input path
   */
  public static List<UnusedField> findProcessFluidFields(JsonObject process) {
    JsonObject properties = schemaOf("run_process").getAsJsonObject("properties").getAsJsonObject("fluid")
        .getAsJsonObject("properties");
    List<UnusedField> unused = new ArrayList<>();
    collectFluidFields(process.get("fluid"), "fluid", properties, FLUID_ALIASES, unused);
    if (process.has("fluids") && process.get("fluids").isJsonObject()) {
      for (Map.Entry<String, JsonElement> named : process.getAsJsonObject("fluids").entrySet()) {
        collectFluidFields(named.getValue(), "fluids." + named.getKey(), properties, Collections.emptySet(), unused);
      }
    }
    return unused;
  }

  /**
   * Checks the fields at one fluid definition level without inspecting its data-valued keys.
   *
   * @param definition fluid input
   * @param path path to the definition
   * @param properties advertised builder fields
   * @param aliases additional accepted fields
   * @param unused findings to append
   */
  private static void collectFluidFields(JsonElement definition, String path, JsonObject properties,
      Set<String> aliases, List<UnusedField> unused) {
    if (definition == null || !definition.isJsonObject()) {
      return;
    }
    JsonObject input = definition.getAsJsonObject();
    for (String name : input.keySet()) {
      if (!properties.has(name) && !aliases.contains(name) && !NOTES.contains(name)) {
        unused.add(new UnusedField(path + "." + name, name, suggest(name, properties, Collections.emptySet(), input)));
      }
    }
  }

  /**
   * Adds a warning for every unused field to the reply of a tool, and lowers a passed quality gate to a warning. A
   * reply with an error is not changed, a partial result is treated as a result, and a field that the runner has
   * already named is not reported twice.
   *
   * @param toolName snake_case tool name
   * @param inputJson input that the caller sent
   * @param reply reply of the runner
   * @return reply with warnings, or the same text when there is nothing to add
   */
  public static String addWarnings(String toolName, String inputJson, String reply) {
    return addFieldWarnings(toolName, findInText(toolName, inputJson), reply);
  }

  /**
   * Adds a warning for fields that are already found to the reply of a tool, in the same way as
   * {@link #addWarnings(String, String, String)}.
   *
   * @param toolName snake_case tool name
   * @param unused fields that were not read
   * @param reply reply of the runner
   * @return reply with warnings, or the same text when there is nothing to add
   */
  public static String addFieldWarnings(String toolName, List<UnusedField> unused, String reply) {
    if (unused.isEmpty()) {
      return reply;
    }
    JsonObject result = JsonParser.parseString(reply).getAsJsonObject();
    if (!result.has("status") || !Set.of("success", "partial").contains(result.get("status").getAsString())) {
      return reply;
    }
    JsonArray warnings = result.has("warnings") && result.get("warnings").isJsonArray()
        ? result.getAsJsonArray("warnings")
        : new JsonArray();
    String reported = warnings.toString();
    for (UnusedField field : unused) {
      if (!reported.contains("'" + field.name() + "'") && !reported.contains("'" + field.path() + "'")) {
        warnings.add(defaultWarning(field, toolName));
      }
    }
    result.add("warnings", warnings);
    // The gate is lowered for a field that the runner has named too: its default was still used.
    if (!hasGateBelowPassed(result)) {
      result.add("qualityGate",
          ApiEnvelope.qualityGate("warning", "Calculation completed, but some of the input was not used", true));
    }
    return GSON.toJson(result);
  }

  /**
   * Finds unused fields in JSON text. The runner has the task of explaining text that is not a JSON object.
   *
   * @param toolName snake_case tool name
   * @param inputJson input that the caller sent
   * @return unused fields, empty when the text is not a JSON object
   */
  private static List<UnusedField> findInText(String toolName, String inputJson) {
    try {
      JsonElement input = inputJson == null ? null : JsonParser.parseString(inputJson);
      return input != null && input.isJsonObject() ? find(toolName, input.getAsJsonObject()) : Collections.emptyList();
    } catch (JsonParseException e) {
      return Collections.emptyList();
    }
  }

  /**
   * Tells whether the runner has already given a quality gate that is not passed. Such a gate is kept, because it can
   * be worse than a warning.
   *
   * @param result reply of the runner
   * @return true for a warning or a failed gate
   */
  private static boolean hasGateBelowPassed(JsonObject result) {
    if (!result.has("qualityGate") || !result.get("qualityGate").isJsonObject()) {
      return false;
    }
    JsonElement verdict = result.getAsJsonObject("qualityGate").get("verdict");
    return verdict != null && verdict.isJsonPrimitive() && !"passed".equals(verdict.getAsString());
  }

  /**
   * Tells whether the pipeline tool hands this input over to the water hammer tool, which has other fields.
   *
   * @param input pipeline input
   * @return true for a water hammer analysis
   */
  private static boolean isWaterHammer(JsonObject input) {
    JsonElement analysis = input.has("analysis") ? input.get("analysis") : input.get("mode");
    return analysis != null && analysis.isJsonPrimitive()
        && WATER_HAMMER.contains(analysis.getAsString().toLowerCase(java.util.Locale.ROOT));
  }

  /**
   * Removes the unit arguments that belong to a flat value, such as {@code temperatureUnit} beside a number in
   * {@code temperature}. A unit beside a {value, unit} object stays, since it is not read.
   *
   * @param arguments input as the caller sent it
   * @param runnerInput the same input in the form of the runner
   * @return runner input without the units that were read
   */
  private static JsonObject withoutUsedUnits(JsonObject arguments, JsonObject runnerInput) {
    if (runnerInput == arguments) {
      return arguments;
    }
    JsonObject input = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : runnerInput.entrySet()) {
      String name = entry.getKey();
      String quantity = "fixedUnit".equals(name) ? "fixedValue" : name.replaceFirst("Unit$", "");
      boolean usedUnit = !quantity.equals(name) && arguments.has(quantity) && arguments.get(quantity).isJsonPrimitive();
      if (!usedUnit) {
        input.add(name, entry.getValue());
      }
    }
    return input;
  }

  /**
   * Compares one level of the input with the schema, and continues with the levels below it.
   *
   * @param schema schema of this level
   * @param instance input at this level
   * @param path path of this level, empty at the top
   * @param alsoKnown fields that the runner reads here, besides the ones in the schema
   * @param unused list that receives the findings
   */
  private static void collect(JsonObject schema, JsonElement instance, String path, Set<String> alsoKnown,
      List<UnusedField> unused) {
    if (instance.isJsonArray() && schema.has("items") && schema.get("items").isJsonObject()) {
      JsonArray items = instance.getAsJsonArray();
      for (int i = 0; i < items.size(); i++) {
        collect(schema.getAsJsonObject("items"), items.get(i), path + "[" + i + "]", Collections.emptySet(), unused);
      }
      return;
    }
    // A level without named properties is a map, for example of components or years, where every key is data.
    if (!instance.isJsonObject() || !schema.has("properties")) {
      return;
    }
    JsonObject input = instance.getAsJsonObject();
    JsonObject properties = schema.getAsJsonObject("properties");
    for (Map.Entry<String, JsonElement> entry : input.entrySet()) {
      String name = entry.getKey();
      String fieldPath = path.isEmpty() ? name : path + "." + name;
      if (properties.has(name)) {
        collect(properties.getAsJsonObject(name), entry.getValue(), fieldPath, Collections.emptySet(), unused);
      } else if (!alsoKnown.contains(name) && !NOTES.contains(name)) {
        unused.add(new UnusedField(fieldPath, name, suggest(name, properties, alsoKnown, input)));
      }
    }
  }

  /**
   * Finds the known field that was probably meant. Fields that the input already has are left out, because the caller
   * did not misspell those.
   *
   * @param name unknown field name
   * @param properties fields in the schema
   * @param alsoKnown other fields that the runner reads
   * @param input input at this level
   * @return similar field name, or null
   */
  private static String suggest(String name, JsonObject properties, Set<String> alsoKnown, JsonObject input) {
    Set<String> candidates = new LinkedHashSet<>(properties.keySet());
    candidates.addAll(alsoKnown);
    candidates.removeAll(input.keySet());
    String similar = FieldNames.similar(name, candidates);
    if (similar == null) {
      // Several names of one quantity, such as length and length_m, are no real ambiguity. Suggest the main name.
      candidates.removeIf(candidate -> isOtherName(properties.get(candidate)));
      similar = FieldNames.similar(name, candidates);
    }
    return similar == null ? oneLevelBelow(name, properties) : similar;
  }

  /**
   * Finds a field with exactly this name inside one of the objects of this level, for an option that the caller wrote
   * one level too high.
   *
   * @param name unknown field name
   * @param properties fields in the schema at this level
   * @return path such as {@code standardConfig.grade}, or null when there is none or more than one
   */
  private static String oneLevelBelow(String name, JsonObject properties) {
    String match = null;
    for (Map.Entry<String, JsonElement> property : properties.entrySet()) {
      JsonObject below = property.getValue().getAsJsonObject().getAsJsonObject("properties");
      if (below != null && below.has(name)) {
        if (match != null) {
          return null;
        }
        match = property.getKey() + "." + name;
      }
    }
    return match;
  }

  /**
   * Tells whether a field is only another name for a field of the schema.
   *
   * @param field property schema, or null for a field outside the schema
   * @return true when the description points to the main name
   */
  private static boolean isOtherName(JsonElement field) {
    return field != null && field.getAsJsonObject().has("description")
        && field.getAsJsonObject().get("description").getAsString().startsWith("Same as ");
  }
}
