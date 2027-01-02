package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.mcp.catalog.InputFieldCheck;
import neqsim.mcp.catalog.ProcessFieldCheck;
import neqsim.mcp.catalog.SchemaChecker;
import neqsim.process.equipment.EquipmentFactory;
import neqsim.process.equipment.util.StreamTransition;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.JsonRefrigerationSystem;
import neqsim.process.processmodel.JsonStreamConnections;
import neqsim.process.processmodel.ProcessJsonValidator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.process.util.report.ProcessValidator;
import neqsim.util.unit.PressureUnit;

/**
 * Pre-flight validator for NeqSim JSON inputs (flash or process definitions).
 *
 * <p>
 * Checks the JSON structure and values <em>before</em> running any simulation. Returns a structured JSON response
 * listing all issues found — each with severity, code, message, and remediation hint. This is designed as a "dry-run"
 * MCP tool that catches configuration errors before they cause cryptic simulation failures.
 * </p>
 *
 * <h2>Checks performed:</h2>
 * <ul>
 * <li>Well-formed JSON</li>
 * <li>Required fields present (components for flash; fluid + process for process)</li>
 * <li>Component names valid (via {@link ComponentQuery})</li>
 * <li>Thermodynamic model recognized</li>
 * <li>Flash type recognized (for flash inputs)</li>
 * <li>Temperature and pressure in physically reasonable ranges</li>
 * <li>Composition sums are reasonable (warn if far from 1.0)</li>
 * <li>Equipment types recognized (for process inputs)</li>
 * <li>Required flash specs present (enthalpy for PH, entropy for PS, volume for TV)</li>
 * <li>Fields that the tool does not read, such as a misspelled name (via {@link InputFieldCheck})</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class Validator {
  /** Issue code for a one-phase pipe model that holds both gas and liquid. */
  static final String SINGLE_PHASE_PIPE_MODEL = "SINGLE_PHASE_PIPE_MODEL";
  /** Issue code for a heat exchanger where the cold stream gets warmer than the hot stream. */
  static final String HX_TEMPERATURE_CROSS = "HX_TEMPERATURE_CROSS";
  /** Issue code for a pipe that has no pressure left before its end. */
  static final String PIPE_NO_PRESSURE_LEFT = "PIPE_NO_PRESSURE_LEFT";
  /** Issue code for a two-fluid pipe that did not converge. */
  static final String PIPE_NOT_CONVERGED = "PIPE_NOT_CONVERGED";

  /** How to correct equipment that is used outside its duty, by code. */
  static final Map<String, String> DUTY_REMEDIATION = dutyRemediation();

  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /** Minimum physically reasonable temperature in Kelvin. */
  private static final double MIN_TEMP_K = 1.0;

  /** Maximum physically reasonable temperature in Kelvin. */
  private static final double MAX_TEMP_K = 2000.0;

  /** Minimum physically reasonable pressure in bara. */
  private static final double MIN_PRESS_BARA = 1e-6;

  /** Maximum physically reasonable pressure in bara. */
  private static final double MAX_PRESS_BARA = 10000.0;

  /** Composition sum tolerance for warnings. */
  private static final double COMP_SUM_TOLERANCE = 0.01;

  private static final Set<String> KNOWN_MODELS = Collections
      .unmodifiableSet(new HashSet<String>(Arrays.asList("SRK", "PR", "CPA", "GERG2008", "PCSAFT", "UMRPRU")));

  private static final Set<String> KNOWN_FLASH_TYPES = Collections.unmodifiableSet(new HashSet<String>(
      Arrays.asList("TP", "PH", "PS", "TV", "dewPointT", "dewPointP", "bubblePointT", "bubblePointP", "hydrateTP")));

  /**
   * Private constructor — all methods are static.
   */
  private Validator() {
  }

  /**
   * Lists how to correct equipment that is used outside its duty.
   *
   * @return unmodifiable map from issue code to advice
   */
  private static Map<String, String> dutyRemediation() {
    Map<String, String> advice = new HashMap<>();
    advice.put(ProcessValidator.COMPRESSOR_LIQUID_INLET,
        "Put a scrubber before the compressor and use its gas outlet, or set wetGas to true for a wet gas compressor");
    advice.put(ProcessValidator.COMPRESSOR_PRESSURE_DROP, "Raise the outlet pressure, or use an Expander or a valve");
    advice.put(ProcessValidator.EXPANDER_PRESSURE_RISE, "Lower the outlet pressure, or use a Compressor");
    advice.put(ProcessValidator.COMPRESSOR_DISCHARGE_TEMPERATURE,
        "Use more stages with cooling, or check the outlet pressure");
    advice.put(ProcessValidator.COMPRESSOR_PRESSURE_NOT_MET,
        "Set solveSpeed to true to find the speed for the outlet pressure, or leave out the outlet pressure to use the "
            + "one from the map");
    advice.put(ProcessValidator.COMPRESSOR_OUTSIDE_MAP,
        "Change flow, recycle, pressure or the map. Head, efficiency and power are extended outside the data");
    advice.put(ProcessValidator.COMPRESSOR_NEAR_SURGE,
        "Check the surge control margin, and use recycle if it is needed");
    advice.put(ProcessValidator.COOLER_HEATS, "Check the outlet temperature, or use a Heater");
    advice.put(ProcessValidator.HEATER_COOLS, "Check the outlet temperature, or use a Cooler");
    advice.put(ProcessValidator.PUMP_GAS_INLET,
        "Use the liquid outlet of a separator, or cool the liquid before the pump");
    advice.put(ProcessValidator.COOLER_NEEDS_COLD_UTILITY,
        "Specify a colder utility and check both terminal approaches");
    advice.put(ProcessValidator.COOLER_CRITICAL_REGION,
        "Check the phase envelope and consider a cascade or another refrigerant");
    advice.put(ProcessValidator.SEPARATOR_ENERGY_BALANCE,
        "Do not use the products. Set multiPhaseCheck to true on the feed when it can hold water, or use another "
            + "equation of state");
    advice.put(ProcessValidator.VALVE_XT_DEFAULT,
        "Supply the trim-specific xT in mechanicalDesign when the vendor data is available");
    return Collections.unmodifiableMap(advice);
  }

  /**
   * Validates a JSON input (flash or process definition) without running any simulation.
   *
   * <p>
   * Accepts the same input forms as {@code runProcess}: inline JSON or a path to a readable {@code .json} file, so a
   * caller can validate exactly what it intends to run.
   * </p>
   *
   * @param json the JSON string to validate, or a path to a {@code .json} file containing it
   * @return a JSON string with validation results: {@code {"valid": true/false, "issues": [...]}}
   */
  public static String validate(String json) {
    String resolved = ProcessRunner.resolveJsonInput(json);
    List<Issue> issues = new ArrayList<Issue>();

    if (resolved == null || resolved.trim().isEmpty()) {
      issues.add(Issue.error("INPUT_ERROR", "JSON input is null or empty",
          "Provide a valid JSON flash or process definition"));
      return buildResponse(issues);
    }

    JsonObject root;
    try {
      root = JsonParser.parseString(resolved).getAsJsonObject();
    } catch (Exception e) {
      issues.add(
          Issue.error("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed"));
      return buildResponse(issues);
    }

    // Detect input type: "areas" object -> ProcessModel, "process" array -> ProcessSystem,
    // otherwise flash.
    String toolScope = resolveToolScope(root);
    if (toolScope == null && namesTool(root)) {
      issues.add(Issue.error("UNKNOWN_TOOL", SchemaCatalog.notFoundMessage(root.get("tool").getAsString(), "input"),
          "Use the name of an MCP tool, such as runPipeline"));
      return buildResponse(issues);
    }
    JsonObject arguments = unwrapEnvelope(root, issues);
    root = FlatArguments.toRunnerInput(arguments);
    if (toolScope != null) {
      validateAgainstToolSchema(toolScope, root, arguments, issues);
      if (!"run_process".equals(toolScope) && !"run_flash".equals(toolScope) && !"validate_input".equals(toolScope)) {
        return buildResponse(issues);
      }
    }
    boolean isProcessModel = root.has("areas");
    boolean isProcess = root.has("process");
    if (isProcess || isProcessModel) {
      validateReportOptions(root, issues);
      warnUnusedProcessFields(root, issues);
    }
    if (isProcessModel) {
      validateProcessModelDefinition(root, issues);
    } else if (isProcess) {
      validateProcessDefinition(root, issues);
    } else if (root.has("nodes") || root.has("elements") && root.has("fluid")) {
      try {
        if (neqsim.process.equipment.network.WellNetworkJsonSolver.validateAndCheckThermal(root)) {
          issues.add(Issue.warning("THERMAL_NETWORK_COST",
              "Thermal coupling repeats local flashes across " + root.getAsJsonArray("elements").size()
                  + " elements; schema validity does not predict convergence or runtime.",
              "Use streamSimulation startWellNetwork and pollResults, or set settings.timeout_ms below the client timeout."));
        }
      } catch (RuntimeException ex) {
        issues.add(Issue.error("INVALID_WELL_NETWORK", String.valueOf(ex.getMessage()),
            "Use getSchema(well_network,input) and getExample(well-network,two-wells)"));
      }
    } else if (!root.has("components") && looksLikeProcessAttempt(root)) {
      issues.add(Issue.error("UNRECOGNIZED_INPUT_SHAPE",
          "Input has " + describeKeys(root) + " but neither a 'process' array (ProcessSystem), an 'areas' object "
              + "(ProcessModel) nor a top-level 'components' map (flash)",
          "For a process use {\"fluid\": {...}, \"process\": [{\"type\": \"Stream\", \"name\": \"feed\", "
              + "\"properties\": {\"flowRate\": [v, \"kg/hr\"]}}, {\"type\": \"Compressor\", \"inlet\": \"feed\", "
              + "\"properties\": {\"outletPressure\": 50.0}}]}; see getExample(process, simple-separation). "
              + "For a flash pass components, model, temperature and pressure at the top level."));
    } else {
      validateFlashDefinition(root, issues);
    }

    return buildResponse(issues);
  }

  /**
   * Warns about each field outside the fluids and the units that the process tool does not read.
   *
   * @param root process definition
   * @param issues validation findings
   */
  private static void warnUnusedProcessFields(JsonObject root, List<Issue> issues) {
    for (InputFieldCheck.UnusedField field : ProcessFieldCheck.find(root)) {
      issues.add(Issue.warning(UNKNOWN_PROCESS_FIELD, field.message("run_process"),
          "Compare with getSchema('run_process', 'input'). The process runs without this field."));
    }
  }

  /**
   * Validates the optional process artifacts before starting the simulation.
   *
   * @param root process request
   * @param issues validation findings
   */
  private static void validateReportOptions(JsonObject root, List<Issue> issues) {
    for (String key : Arrays.asList("includeFullReport", "includeEquipmentList", "includeDrawio", "allowDrawioWarnings",
        "includeOperatingReport", "includeStreamSummary", "includeDesignReport")) {
      if (root.has(key) && !(root.get(key).isJsonPrimitive() && root.getAsJsonPrimitive(key).isBoolean())) {
        issues.add(Issue.error("INVALID_REPORT_OPTION", key + " must be boolean", "Use true or false."));
      }
    }
    if (OperatingReport.enabled(root, "includeOperatingReport")
        && OperatingReport.enabled(root, "includeStreamSummary")) {
      issues.add(Issue.error("INVALID_REPORT_OPTION", "Two stream table formats requested",
          "Choose either includeStreamSummary or includeOperatingReport."));
    }
    if (root.has("maxDischargeTemperature_C")) {
      JsonElement limit = root.get("maxDischargeTemperature_C");
      if (!limit.isJsonPrimitive() || !limit.getAsJsonPrimitive().isNumber() || !Double.isFinite(limit.getAsDouble())
          || limit.getAsDouble() <= -273.15) {
        issues.add(Issue.error("INVALID_REPORT_OPTION", "Invalid maxDischargeTemperature_C",
            "Use a finite Celsius limit above absolute zero"));
      }
    }
    if (!root.has("equipmentListOptions")) {
      return;
    }
    if (!root.get("equipmentListOptions").isJsonObject()) {
      issues
          .add(Issue.error("INVALID_REPORT_OPTION", "equipmentListOptions must be an object", "Provide named options"));
      return;
    }
    JsonElement enabled = root.get("includeEquipmentList");
    if (enabled == null || !enabled.isJsonPrimitive() || !enabled.getAsJsonPrimitive().isBoolean()
        || !enabled.getAsBoolean()) {
      issues.add(Issue.error("INVALID_REPORT_OPTION", "equipmentListOptions requires includeEquipmentList",
          "Set includeEquipmentList to true when configuring the physical register"));
      return;
    }
    Set<String> unitNames = new HashSet<String>();
    Set<String> columnUtilities = new HashSet<String>();
    if (root.has("process") && root.get("process").isJsonArray()) {
      unitNames.addAll(collectUnitNames(root.getAsJsonArray("process")));
      collectRegisterUtilities(root.getAsJsonArray("process"), columnUtilities);
    }
    if (root.has("areas") && root.get("areas").isJsonObject()) {
      for (Map.Entry<String, JsonElement> area : root.getAsJsonObject("areas").entrySet()) {
        if (area.getValue().isJsonObject() && area.getValue().getAsJsonObject().has("process")
            && area.getValue().getAsJsonObject().get("process").isJsonArray()) {
          JsonArray units = area.getValue().getAsJsonObject().getAsJsonArray("process");
          unitNames.addAll(collectUnitNames(units));
          collectRegisterUtilities(units, columnUtilities);
        }
      }
    }
    JsonObject options = root.getAsJsonObject("equipmentListOptions");
    for (Map.Entry<String, JsonElement> field : options.entrySet()) {
      String key = field.getKey();
      JsonElement value = field.getValue();
      if ("costBasis".equals(key)) {
        try {
          JsonObject basis = value.getAsJsonObject();
          for (String label : new String[] {"cepci", "year", "locationFactor", "perUSD"}) {
            if (!(basis.getAsJsonPrimitive(label).isNumber() && basis.get(label).getAsDouble() > 0
                && Double.isFinite(basis.get(label).getAsDouble())))
              throw new IllegalArgumentException(label);
          }
          if (basis.get("year").getAsDouble() != basis.get("year").getAsInt()
              || !basis.get("currency").getAsString().matches("[A-Z]{3}")
              || !basis.getAsJsonPrimitive("location").isString()
              || basis.get("location").getAsString().trim().isEmpty()
              || !basis.get("status").getAsString().matches("assumed|confirmed"))
            throw new IllegalArgumentException("Invalid cost basis");
        } catch (RuntimeException ex) {
          issues.add(Issue.error("INVALID_REPORT_OPTION", "Invalid costBasis",
              "Supply positive cepci, year, locationFactor, perUSD, location name, three-letter currency and assumed or confirmed status"));
        }
        continue;
      }
      if ("packedColumns".equals(key)) {
        try {
          PackedColumnOptions.read(root);
        } catch (IllegalArgumentException error) {
          issues.add(Issue.error("INVALID_PACKED_COLUMN", error.getMessage(),
              "Use one physical column with ordered stages and an explicit, positive hydraulic design basis"));
        }
        continue;
      }
      if ("projectName".equals(key) && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
        continue;
      }
      if (("tags".equals(key) || "excludeUnits".equals(key)) && value.isJsonObject()) {
        for (Map.Entry<String, JsonElement> entry : value.getAsJsonObject().entrySet()) {
          JsonElement text = entry.getValue();
          if (entry.getKey().trim().isEmpty() || !text.isJsonPrimitive() || !text.getAsJsonPrimitive().isString()
              || text.getAsString().trim().isEmpty()) {
            issues.add(Issue.error("INVALID_REPORT_OPTION", key + " requires nonempty names and text values",
                "Map each model name to its project tag or exclusion reason"));
          } else if (!unitNames.contains(entry.getKey())
              && !("tags".equals(key) && columnUtilities.contains(entry.getKey()))) {
            issues.add(Issue.error("UNKNOWN_EQUIPMENT_NAME", "Unknown unit in " + key + ": " + entry.getKey(),
                "Use the exact name of an equipment item in the process definition"));
          }
        }
      } else {
        issues.add(Issue.error("INVALID_REPORT_OPTION", "Invalid equipment list option: " + key,
            "Use projectName, costBasis, tags, excludeUnits or packedColumns"));
      }
    }
  }

  /**
   * Adds the names available for tagging the separately estimated integral condensers and reboilers.
   *
   * @param units units in one process area
   * @param names names of physical column utility items available in the equipment list
   */
  private static void collectRegisterUtilities(JsonArray units, Set<String> names) {
    for (JsonElement element : units) {
      if (!element.isJsonObject()) {
        continue;
      }
      JsonObject unit = element.getAsJsonObject();
      if (!unit.has("type") || !unit.get("type").isJsonPrimitive() || !unit.has("name")
          || !unit.get("name").isJsonPrimitive()) {
        continue;
      }
      String type = unit.get("type").getAsString();
      if (!"DistillationColumn".equalsIgnoreCase(type) && !"Column".equalsIgnoreCase(type)) {
        continue;
      }
      JsonObject props = unit.has("properties") && unit.get("properties").isJsonObject()
          ? unit.getAsJsonObject("properties")
          : new JsonObject();
      for (String role : Arrays.asList("Reboiler", "Condenser")) {
        JsonElement enabled = props.get("has" + role);
        if (enabled == null || (enabled.isJsonPrimitive() && enabled.getAsBoolean())) {
          names.add(unit.get("name").getAsString() + " " + role.toLowerCase(java.util.Locale.ROOT));
        }
      }
    }
  }

  /**
   * Unit-level keys that JsonProcessBuilder reads (plus the legacy flowRate/temperature/pressure shorthand that
   * ProcessRunner normalizes into properties); anything else on a unit is silently ignored by the builder.
   */
  private static final Set<String> UNIT_LEVEL_KEYS = Collections
      .unmodifiableSet(new HashSet<String>(Arrays.asList("type", "name", "tagName", "inlet", "inlets", "properties",
          "fluidRef", "composition", "description", "comment", "flowRate", "temperature", "pressure")));

  /** Configuration read directly by JsonProcessBuilder for a catalogue gas turbine only. */
  static final Set<String> TURBINE_KEYS = Set.of("catalogModel", "compressors", "shaft");

  /** Code for a field of a process definition, outside the fluids and the units, that is not read. */
  static final String UNKNOWN_PROCESS_FIELD = "UNKNOWN_PROCESS_FIELD";

  /** Wrapper keys under which callers sometimes nest the actual definition. */
  private static final List<String> WRAPPER_KEYS = Collections
      .unmodifiableList(Arrays.asList("input", "inputJson", "processJson", "flashJson", "definition", "payload"));

  /**
   * Unwraps a definition nested under a wrapper key such as {@code {"tool": "run_process", "input": {...}}}, or an MCP
   * call such as {@code {"tool": "runProcess", "arguments": {"processJson": {...}}}}.
   *
   * @param root parsed root object
   * @param issues issue list; receives a warning when an envelope was unwrapped
   * @return the definition object to validate
   */
  private static JsonObject unwrapEnvelope(JsonObject root, List<Issue> issues) {
    if (root.has("process") || root.has("areas") || root.has("components")) {
      return root;
    }
    boolean toolScoped = root.has("tool");
    if (toolScoped && root.has("arguments") && root.get("arguments").isJsonObject()) {
      return callInput(root.get("tool").getAsString(), root.getAsJsonObject("arguments"));
    }
    for (String key : WRAPPER_KEYS) {
      if (root.has(key) && root.get(key).isJsonObject()) {
        JsonObject inner = root.getAsJsonObject(key);
        if (toolScoped || inner.has("process") || inner.has("areas") || inner.has("components")) {
          if (!toolScoped) {
            issues.add(
                Issue.warning("WRAPPED_INPUT", "Definition was nested under '" + key + "'; validated the inner object",
                    "Pass the flash or process JSON directly as the tool argument, without a wrapper object"));
          }
          return inner;
        }
      }
    }
    return root;
  }

  /**
   * Finds the input that the schema of a tool describes in the arguments of an MCP call. This is the value of the one
   * JSON argument, except for the tools with a schema that names this argument.
   *
   * @param toolName name of the tool
   * @param arguments arguments of the call
   * @return object to validate
   */
  private static JsonObject callInput(String toolName, JsonObject arguments) {
    if (arguments.size() != 1) {
      return arguments;
    }
    String name = arguments.keySet().iterator().next();
    String schema = SchemaCatalog.getSchema(toolName, "input");
    boolean inSchema = schema != null
        && JsonParser.parseString(schema).getAsJsonObject().getAsJsonObject("properties").has(name);
    return arguments.get(name).isJsonObject() && !inSchema ? arguments.getAsJsonObject(name) : arguments;
  }

  /**
   * Heuristic for a caller that intended a process definition but used the wrong top-level grammar.
   *
   * @param root parsed root object
   * @return true when the object carries process-like keys
   */
  private static boolean looksLikeProcessAttempt(JsonObject root) {
    for (String key : Arrays.asList("fluid", "fluids", "units", "equipment", "flowsheet", "streams", "unitOperations",
        "operations", "tool", "input")) {
      if (root.has(key)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Lists the top-level keys of an object for diagnostics.
   *
   * @param root object to describe
   * @return quoted, comma-separated key list
   */
  private static String describeKeys(JsonObject root) {
    List<String> keys = new ArrayList<String>();
    for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
      keys.add("'" + entry.getKey() + "'");
    }
    return "keys " + keys;
  }

  /**
   * Tells whether the caller names a tool. A flash or process definition has no such field.
   *
   * @param root parsed root object
   * @return true when there is a tool name
   */
  private static boolean namesTool(JsonObject root) {
    return root.has("tool") && root.get("tool").isJsonPrimitive();
  }

  /**
   * Resolves the tool a caller wants to validate against from a {@code {"tool": "...", "input": {...}}} envelope.
   *
   * @param root parsed root object
   * @return snake_case tool name known to {@link SchemaCatalog}, or null when the input is not tool-scoped
   */
  private static String resolveToolScope(JsonObject root) {
    if (!namesTool(root)) {
      return null;
    }
    String snake = SchemaCatalog.normalizeToolName(root.get("tool").getAsString());
    return SchemaCatalog.getToolNames().contains(snake) ? snake : null;
  }

  /**
   * Validates a tool input against its catalog schema. Each violation is an error, and each field that the tool does
   * not read is a warning, because the tool still runs, but with a default value.
   *
   * @param toolName snake_case tool name
   * @param input the (unwrapped) tool input object
   * @param arguments the same input as the caller wrote it, which can be flat MCP arguments
   * @param issues issue list to populate
   */
  private static void validateAgainstToolSchema(String toolName, JsonObject input, JsonObject arguments,
      List<Issue> issues) {
    if (!SchemaCatalog.hasDetailedInputSchema(toolName)) {
      issues.add(Issue.warning("NO_DETAILED_SCHEMA",
          "Tool '" + toolName + "' has only a generic schema; field names could not be checked",
          "Call getExample(category='tool', name='" + toolName + "') for a working template"));
      return;
    }
    List<String> violations = SchemaChecker.checkToolInput(toolName, input);
    for (String violation : violations) {
      issues.add(Issue.error("SCHEMA_VIOLATION", violation,
          "Compare with getSchema('" + toolName + "', 'input'); field names and units are listed per property"));
    }
    boolean fieldCheckCovered = InputFieldCheck.covers(toolName);
    List<InputFieldCheck.UnusedField> unusedFields = InputFieldCheck.find(toolName, arguments);
    for (InputFieldCheck.UnusedField field : unusedFields) {
      issues.add(Issue.warning("UNKNOWN_FIELD", field.message(toolName),
          "Compare with getSchema('" + toolName + "', 'input'). The tool uses a default for a field it can not find"));
    }
    // Flash input gets the component check together with the other checks of a flash definition.
    if (!"run_flash".equals(toolName) && input.has("components") && input.get("components").isJsonObject()) {
      checkComponentNames(input.getAsJsonObject("components"), issues);
    }
    String skippedFieldCheck = "Fields that are not in the schema were not checked for this request; "
        + "compare the spelling with getSchema";
    if ("run_process".equals(toolName) && InputFieldCheck.hasUnusedProcessFields(input)) {
      // The checks of the process definition name these fields, so the input is not called satisfactory here.
      return;
    }
    if (violations.isEmpty() && unusedFields.isEmpty()) {
      issues.add(Issue.info("SCHEMA_OK",
          "Input satisfies the " + toolName + " input schema" + (fieldCheckCovered ? "" : ". " + skippedFieldCheck),
          "Run the tool; still inspect convergence and warnings in the result"));
    } else if (!fieldCheckCovered) {
      issues.add(Issue.info("FIELD_CHECK_SKIPPED", skippedFieldCheck,
          "Use the schema of the actual calculation route; schema violations still need correction"));
    }
  }

  /**
   * Reports component names that are not in the database.
   *
   * @param components component map of a tool input
   * @param issues issue list to populate
   */
  private static void checkComponentNames(JsonObject components, List<Issue> issues) {
    for (String name : components.keySet()) {
      if (!ComponentQuery.isValid(name)) {
        issues.add(Issue.error("UNKNOWN_COMPONENT", ComponentQuery.unknownMessage(name),
            "Use searchComponents to find valid component names"));
      }
    }
  }

  /**
   * Validates a flash definition JSON.
   *
   * @param root the parsed JSON
   * @param issues the issue list to populate
   */
  private static void validateFlashDefinition(JsonObject root, List<Issue> issues) {
    // Model
    if (root.has("model")) {
      String model = root.get("model").getAsString().toUpperCase();
      if (!FlashRunner.getSupportedModels().contains(model)) {
        issues.add(Issue.error("UNKNOWN_MODEL", "Unknown thermodynamic model: " + root.get("model").getAsString(),
            "Use one of: " + FlashRunner.getSupportedModels()));
      } else if ("ECPA".equals(model)) {
        String operation = root.has("flashType") ? root.get("flashType").getAsString() : "TP";
        try {
          ElectrolyteFlash.validateOptions(operation, FluidDefaults.resolveMixingRule(root, model));
        } catch (IllegalArgumentException e) {
          issues.add(Issue.error("INVALID_ECPA_OPTIONS", e.getMessage(), "Use TP or hydrateTP and mixing rule 10"));
        }
      }
    }

    // Flash type
    if (root.has("flashType")) {
      String flashType = root.get("flashType").getAsString();
      if (!KNOWN_FLASH_TYPES.contains(flashType)) {
        issues.add(
            Issue.error("UNKNOWN_FLASH_TYPE", "Unknown flash type: " + flashType, "Use one of: " + KNOWN_FLASH_TYPES));
      } else {
        // Check required specs for specific flash types
        if ("PH".equals(flashType) && !root.has("enthalpy")) {
          issues.add(Issue.error("MISSING_SPEC", "PH flash requires 'enthalpy' specification",
              "Add: \"enthalpy\": {\"value\": -5000.0, \"unit\": \"J/mol\"}"));
        }
        if ("PS".equals(flashType) && !root.has("entropy")) {
          issues.add(Issue.error("MISSING_SPEC", "PS flash requires 'entropy' specification",
              "Add: \"entropy\": {\"value\": -30.0, \"unit\": \"J/molK\"}"));
        }
        if ("TV".equals(flashType) && !root.has("volume")) {
          issues.add(Issue.error("MISSING_SPEC", "TV flash requires 'volume' specification",
              "Add: \"volume\": {\"value\": 0.001, \"unit\": \"m3/mol\"}"));
        }
      }
    }

    // Temperature
    validateTemperature(root, issues);

    // Pressure
    validatePressure(root, issues);

    // Components (required for flash)
    if (!root.has("components")) {
      issues.add(Issue.error("MISSING_COMPONENTS", "No 'components' specified",
          "Provide a components map, e.g. {\"methane\": 0.85, \"ethane\": 0.15}"));
    } else {
      validateComponents(root.getAsJsonObject("components"), issues);
    }
    for (String missing : FlashRunner.missingConditionWarnings(root)) {
      issues.add(Issue.warning("MISSING_CONDITION", missing, "Give the condition with a value and a unit"));
    }
  }

  /**
   * Validates a process definition JSON.
   *
   * @param root the parsed JSON
   * @param issues the issue list to populate
   */
  private static void validateProcessDefinition(JsonObject root, List<Issue> issues) {
    validateProcessDefinition(root, issues, Collections.<String>emptySet());
    warnUnusedFeeds(root.get("process"), root, issues);
  }

  /**
   * Checks whether every unit carries a native refrigerant instead of a common process fluid.
   *
   * @param units process array
   * @return true for a non-empty refrigeration-only process
   */
  private static boolean isRefrigerationOnly(JsonElement units) {
    if (units == null || !units.isJsonArray() || units.getAsJsonArray().isEmpty()) {
      return false;
    }
    for (JsonElement unit : units.getAsJsonArray()) {
      if (!unit.isJsonObject() || !unit.getAsJsonObject().has("type")
          || !unit.getAsJsonObject().get("type").isJsonPrimitive()
          || !JsonRefrigerationSystem.isRefrigerationType(unit.getAsJsonObject().get("type").getAsString())) {
        return false;
      }
    }
    return true;
  }

  /**
   * Validates a process definition JSON, exempting units whose inlet is supplied from outside the area.
   *
   * @param root the parsed JSON
   * @param issues the issue list to populate
   * @param externallyFedUnits unit names whose inlets are wired by interAreaLinks and may be unresolved locally
   */
  private static void validateProcessDefinition(JsonObject root, List<Issue> issues, Set<String> externallyFedUnits) {
    // Use the same source checks as the process builder before probing any stream transitions.
    ProcessJsonValidator.ValidationReport sources = ProcessJsonValidator.validateFluidSources(root);
    if (!sources.isValid()) {
      for (String error : sources.getErrors()) {
        issues.add(Issue.error("INVALID_FLUID_SOURCE", error,
            "Use a fluid object and only one E300 source. Check the digest against the exact UTF-8 deck text."));
      }
      return;
    }
    for (InputFieldCheck.UnusedField field : InputFieldCheck.findProcessFluidFields(root)) {
      issues.add(Issue.warning("UNKNOWN_PROCESS_FLUID_FIELD", field.message("run_process"),
          "Check the fluid definition; a default value may be used instead."));
    }
    if (root.has("fluid")) {
      validateFluidBlock(root.getAsJsonObject("fluid"), issues);
    } else if (!root.has("fluids") && !isRefrigerationOnly(root.get("process"))) {
      issues.add(Issue.warning("NO_FLUID", "No 'fluid' or 'fluids' block defined",
          "Most process definitions need a fluid. Add a 'fluid' block with model, " + "components, etc."));
    }

    // Process array
    if (!root.has("process")) {
      issues.add(Issue.error("MISSING_PROCESS", "No 'process' array defined",
          "Add a 'process' array with equipment definitions"));
      return;
    }

    JsonElement processEl = root.get("process");
    if (!processEl.isJsonArray()) {
      issues.add(Issue.error("INVALID_PROCESS", "'process' must be a JSON array",
          "Change 'process' to an array of equipment objects"));
      return;
    }

    JsonArray processArray = processEl.getAsJsonArray();
    if (processArray.size() == 0) {
      issues.add(
          Issue.warning("EMPTY_PROCESS", "Process array is empty", "Add equipment definitions to the process array"));
      return;
    }

    Set<String> definedNames = new HashSet<String>();
    Set<String> allNames = collectUnitNames(processArray);
    for (int i = 0; i < processArray.size(); i++) {
      JsonObject unit = processArray.get(i).getAsJsonObject();
      validateProcessUnit(unit, i, definedNames, issues);
      if (unit.has("type") && "StreamTransition".equalsIgnoreCase(unit.get("type").getAsString())) {
        String ref = unit.has("fluidRef") && unit.get("fluidRef").isJsonPrimitive() ? unit.get("fluidRef").getAsString()
            : "";
        JsonObject target = transitionFluid(root, ref);
        if (target == null) {
          issues.add(Issue.error("UNKNOWN_TRANSITION_FLUID", "Unknown destination fluid '" + ref + "'",
              "Set fluidRef to the name of the receiving fluid, including all flowing components"));
        } else if (!target.has("e300FilePath")) {
          List<Issue> fluidIssues = new ArrayList<Issue>();
          if (target.has("components") && !target.get("components").isJsonObject()) {
            fluidIssues.add(Issue.error("INVALID_COMPONENTS", "Expected an object of component amounts",
                "Supply a component-to-amount map for the receiving fluid"));
          } else {
            validateFluidBlock(target, fluidIssues);
          }
          for (Issue issue : fluidIssues) {
            issues.add(issue.withPrefix("Destination fluid '" + ref + "': "));
          }
          if (fluidIssues.stream().noneMatch(issue -> "error".equals(issue.severity))) {
            validateDirectTransition(root, unit, ref, target, externallyFedUnits, issues);
          }
        }
        if ((!unit.has("inlet") && !externallyFedUnits.contains(unit.has("name") ? unit.get("name").getAsString() : ""))
            || unit.has("inlets")) {
          issues.add(Issue.error("INVALID_TRANSITION_INLET", "StreamTransition needs exactly one feed",
              "Use a single inlet reference or an inter-area link"));
        }
      }
      if (unit.has("type") && "GasTurbineUnit".equalsIgnoreCase(unit.get("type").getAsString())) {
        String name = unit.has("name") ? unit.get("name").getAsString() : "GasTurbineUnit_" + (i + 1);
        if (unit.has("properties") && unit.get("properties").isJsonObject()
            && !Collections.disjoint(unit.getAsJsonObject("properties").keySet(), TURBINE_KEYS)) {
          issues.add(Issue.error("MISPLACED_TURBINE_CONFIGURATION", "Turbine '" + name + "' has nested configuration",
              "Put catalogModel, compressors and shaft beside type and name, outside properties."));
        }
        if (unit.has("compressors") && unit.get("compressors").isJsonArray()
            && !unit.getAsJsonArray("compressors").isEmpty() && !unit.has("inlet") && !unit.has("inlets")
            && !externallyFedUnits.contains(name)) {
          issues.add(Issue.error("MISSING_TURBINE_FUEL", "Loaded turbine '" + name + "' needs a fuel stream",
              "Set inlet to a fuel stream with a positive lower heating value. The compressors list supplies shaft demand."));
        }
      }
      validateInletReferences(unit, i, allNames, externallyFedUnits, issues);
    }
    for (SimulationResult.ErrorDetail problem : JsonRefrigerationSystem.validateDefinitions(processArray)) {
      issues.add(Issue.error(problem.getCode(), problem.getMessage(), problem.getRemediation()));
    }
    for (SimulationResult.ErrorDetail problem : JsonStreamConnections.check(processArray)) {
      issues.add(Issue.error(problem.getCode(), problem.getMessage(), problem.getRemediation()));
    }
  }

  /**
   * Warns about feed streams that nothing uses. The balance of each unit cannot show that their flow is missing.
   *
   * @param process process array with the feeds
   * @param definition whole request, so that a use in another area or section counts
   * @param issues issue list to populate
   */
  private static void warnUnusedFeeds(JsonElement process, JsonObject definition, List<Issue> issues) {
    if (process == null || !process.isJsonArray()) {
      return;
    }
    for (String feed : JsonStreamConnections.findUnusedFeeds(process.getAsJsonArray(), definition)) {
      issues.add(Issue.warning("UNUSED_FEED", "Feed stream '" + feed + "' is not used by any unit",
          "Use it as the inlet of a unit, or remove it"));
    }
  }

  /**
   * Resolves the explicitly named receiving or source template using the builder's precedence.
   *
   * @param root process definition
   * @param ref fluid name
   * @return the template, or null when it is unavailable
   */
  private static JsonObject transitionFluid(JsonObject root, String ref) {
    JsonElement named = root.get("fluids");
    JsonElement fluid = named != null && named.isJsonObject() ? named.getAsJsonObject().get(ref) : null;
    if (fluid == null && "default".equals(ref)) {
      fluid = root.get("fluid");
    }
    return fluid != null && fluid.isJsonObject() ? fluid.getAsJsonObject() : null;
  }

  /**
   * Checks a direct, independent feed using the same fluid, stream-property and mapping logic as execution. A process
   * outlet or recycle stream gets its actual inventory during execution.
   *
   * @param root process definition
   * @param transition transition declaration
   * @param ref receiving template name
   * @param target receiving template
   * @param externallyFedUnits inter-area inlet names
   * @param issues validation issues
   */
  private static void validateDirectTransition(JsonObject root, JsonObject transition, String ref, JsonObject target,
      Set<String> externallyFedUnits, List<Issue> issues) {
    if (!transition.has("name") || !transition.has("inlet") || transition.has("inlets")) {
      return;
    }
    String inlet = transition.get("inlet").getAsString();
    String sourceName = inlet.endsWith(".out") ? inlet.substring(0, inlet.length() - 4) : inlet;
    if (externallyFedUnits.contains(sourceName)) {
      return;
    }
    JsonObject source = null;
    for (JsonElement element : root.getAsJsonArray("process")) {
      JsonObject unit = element.getAsJsonObject();
      if (unit.has("outlet") && unit.get("outlet").isJsonPrimitive()
          && sourceName.equals(unit.get("outlet").getAsString())) {
        return;
      }
      if (unit.has("name") && sourceName.equals(unit.get("name").getAsString()) && unit.has("type")
          && "Stream".equalsIgnoreCase(unit.get("type").getAsString()) && !unit.has("inlet") && !unit.has("outletOf")
          && !unit.has("inlets")) {
        source = unit;
      }
    }
    if (source == null) {
      return;
    }
    JsonObject templates = new JsonObject();
    JsonObject probe = new JsonObject();
    JsonObject feed = source.has("fluidRef") ? transitionFluid(root, source.get("fluidRef").getAsString())
        : root.getAsJsonObject("fluid");
    if (feed == null || feed.has("e300FilePath")) {
      return;
    }
    if (source.has("fluidRef")) {
      templates.add(source.get("fluidRef").getAsString(), feed);
    } else {
      probe.add("fluid", feed);
    }
    templates.add(ref, target);
    probe.add("fluids", templates);
    JsonArray units = new JsonArray();
    units.add(source);
    units.add(transition);
    probe.add("process", units);
    // The builder defaults to build-only. No process run or transition flash is needed.
    SimulationResult built = new JsonProcessBuilder().build(probe.toString());
    if (built.isError()) {
      for (SimulationResult.ErrorDetail error : built.getErrors()) {
        issues.add(Issue.error(error.getCode(), error.getMessage(), error.getRemediation()));
      }
      return;
    }
    StreamTransition boundary = (StreamTransition) built.getProcessSystem()
        .getUnit(transition.get("name").getAsString());
    String error = boundary.getMappingError();
    if (error != null) {
      issues.add(Issue.error("INVALID_TRANSITION_MAPPING", error,
          "Include every flowing inlet component in the receiving fluid"));
    }
  }

  /**
   * Collects every unit name in a process array (explicit or generated), so forward references resolve.
   *
   * @param processArray process unit array
   * @return set of unit names
   */
  private static Set<String> collectUnitNames(JsonArray processArray) {
    Set<String> names = new HashSet<String>();
    for (int i = 0; i < processArray.size(); i++) {
      JsonElement el = processArray.get(i);
      if (!el.isJsonObject()) {
        continue;
      }
      JsonObject unit = el.getAsJsonObject();
      String type = unit.has("type") ? unit.get("type").getAsString() : "";
      names.add(unit.has("name") ? unit.get("name").getAsString() : type + "_" + (i + 1));
    }
    return names;
  }

  /**
   * Checks that every {@code inlet}/{@code inlets} reference names a unit in the same process array. The builder only
   * warns and then runs the disconnected flowsheet, so this is promoted to a pre-flight error.
   *
   * @param unit unit definition
   * @param index unit index
   * @param allNames every unit name in the array
   * @param externallyFedUnits units whose inlets are supplied by interAreaLinks
   * @param issues issue list to populate
   */
  private static void validateInletReferences(JsonObject unit, int index, Set<String> allNames,
      Set<String> externallyFedUnits, List<Issue> issues) {
    String type = unit.has("type") ? unit.get("type").getAsString() : "";
    String name = unit.has("name") ? unit.get("name").getAsString() : type + "_" + (index + 1);
    if (externallyFedUnits.contains(name)) {
      return;
    }
    List<String> refs = new ArrayList<String>();
    if (unit.has("inlets") && unit.get("inlets").isJsonArray()) {
      for (JsonElement el : unit.getAsJsonArray("inlets")) {
        if (el.isJsonPrimitive()) {
          refs.add(el.getAsString());
        }
      }
    } else if (unit.has("inlet") && unit.get("inlet").isJsonPrimitive()) {
      refs.add(unit.get("inlet").getAsString());
    }
    for (String ref : refs) {
      String trimmed = ref.trim();
      if (trimmed.isEmpty()) {
        continue;
      }
      String unitPart = trimmed.contains(".") ? trimmed.substring(0, trimmed.indexOf('.')) : trimmed;
      if (!allNames.contains(unitPart) && !allNames.contains(trimmed)) {
        issues.add(Issue.error("UNRESOLVED_INLET",
            "Equipment '" + name + "' references inlet '" + ref + "' but no unit with that name is defined",
            "Define the source as a unit in the 'process' array (feeds are units of type 'Stream', e.g. "
                + "{\"type\": \"Stream\", \"name\": \"" + unitPart
                + "\", \"properties\": {\"flowRate\": [v, \"kg/hr\"]}}), "
                + "or reference an existing unit's port as 'unitName.port' (gasOut, liquidOut, out, splitStream_0). "
                + "Defined units: " + allNames));
      }
    }
  }

  /**
   * Validates a multi-area ProcessModel JSON definition.
   *
   * @param root the parsed root JSON object
   * @param issues the issue list to populate
   */
  private static void validateProcessModelDefinition(JsonObject root, List<Issue> issues) {
    if (!root.get("areas").isJsonObject()) {
      issues.add(Issue.error("INVALID_AREAS", "'areas' must be a JSON object",
          "Use {\"areas\": {\"areaName\": {\"fluid\": {...}, \"process\": [...]}}}"));
      return;
    }

    JsonObject areas = root.getAsJsonObject("areas");
    if (areas.entrySet().isEmpty()) {
      issues.add(Issue.error("EMPTY_AREAS", "ProcessModel contains no process areas",
          "Add at least one named process area under the 'areas' object"));
      return;
    }

    Map<String, Set<String>> linkTargets = collectInterAreaLinkTargets(root);

    for (Map.Entry<String, JsonElement> entry : areas.entrySet()) {
      String areaName = entry.getKey();
      if (!entry.getValue().isJsonObject()) {
        issues.add(Issue.error("INVALID_AREA", "Area '" + areaName + "' must be a JSON object",
            "Provide each area as a standard process JSON object"));
        continue;
      }
      List<Issue> areaIssues = new ArrayList<Issue>();
      Set<String> fed = linkTargets.containsKey(areaName) ? linkTargets.get(areaName) : Collections.<String>emptySet();
      validateProcessDefinition(entry.getValue().getAsJsonObject(), areaIssues, fed);
      warnUnusedFeeds(entry.getValue().getAsJsonObject().get("process"), root, areaIssues);
      for (Issue issue : areaIssues) {
        issues.add(issue.withPrefix("Area '" + areaName + "': "));
      }
    }
  }

  /**
   * Collects, per area, the unit names that receive an inlet through {@code interAreaLinks}.
   *
   * @param root ProcessModel root object
   * @return map of area name to externally fed unit names
   */
  private static Map<String, Set<String>> collectInterAreaLinkTargets(JsonObject root) {
    Map<String, Set<String>> targets = new java.util.HashMap<String, Set<String>>();
    if (!root.has("interAreaLinks") || !root.get("interAreaLinks").isJsonArray()) {
      return targets;
    }
    for (JsonElement el : root.getAsJsonArray("interAreaLinks")) {
      if (!el.isJsonObject()) {
        continue;
      }
      JsonObject link = el.getAsJsonObject();
      if (link.has("targetArea") && link.has("targetUnit")) {
        String area = link.get("targetArea").getAsString();
        if (!targets.containsKey(area)) {
          targets.put(area, new HashSet<String>());
        }
        targets.get(area).add(link.get("targetUnit").getAsString());
      }
    }
    return targets;
  }

  /**
   * Validates a fluid block (used in process definitions).
   *
   * @param fluidDef the fluid JSON object
   * @param issues the issue list to populate
   */
  private static void validateFluidBlock(JsonObject fluidDef, List<Issue> issues) {
    if (fluidDef.has("model")) {
      String model = fluidDef.get("model").getAsString().toUpperCase();
      if (!KNOWN_MODELS.contains(model) && !Arrays.asList("PRLK", "PR-LK", "PR_LK").contains(model)) {
        issues.add(
            Issue.error("UNKNOWN_MODEL", "Unknown thermodynamic model in fluid: " + fluidDef.get("model").getAsString(),
                "Use PR_LK or one of: " + KNOWN_MODELS));
      }
    }

    boolean characterized = fluidDef.has("characterizedComponents");
    if (fluidDef.has("components") || characterized) {
      double cuts;
      try {
        cuts = petroleumMoleFraction(fluidDef, characterized);
      } catch (RuntimeException ex) {
        issues.add(Issue.error("INVALID_CUT", "Invalid petroleum fraction definition",
            "Use either characterizedComponents or inline cuts, with finite non-negative moleFraction values"));
        return;
      }
      JsonObject components = fluidDef.has("components") ? fluidDef.getAsJsonObject("components") : new JsonObject();
      validateComponents(components, issues, cuts);
    } else if (!fluidDef.has("e300FilePath") && !fluidDef.has("e300")) {
      issues.add(Issue.error("MISSING_COMPONENTS",
          "Fluid block has no 'components', 'characterizedComponents', 'e300FilePath' or 'e300'",
          "Supply components, characterized components, an E300 path or a checksum-verified e300 object"));
    }
  }

  /**
   * Counts either the exported pseudo-components or the original cuts. Component properties only describe existing
   * components and do not contribute additional moles.
   *
   * @param fluid process fluid definition
   * @param characterized whether the fluid contains already characterized fractions
   * @return total mole fraction outside the database component map
   */
  private static double petroleumMoleFraction(JsonObject fluid, boolean characterized) {
    if (characterized && (fluid.has("tbpFractions") || fluid.has("plusFraction"))) {
      throw new IllegalArgumentException("Conflicting petroleum bases");
    }
    String key = characterized ? "characterizedComponents" : "tbpFractions";
    double total = 0;
    if (fluid.has(key)) {
      for (JsonElement item : fluid.getAsJsonArray(key)) {
        total += cutFraction(item);
      }
    }
    if (fluid.has("plusFraction")) {
      total += cutFraction(fluid.get("plusFraction"));
    }
    if (!Double.isFinite(total)) {
      throw new IllegalArgumentException("Non-finite petroleum fraction sum");
    }
    return total;
  }

  /**
   * Reads a mole fraction from an individual petroleum record.
   *
   * @param cut petroleum record
   * @return finite non-negative mole fraction
   */
  private static double cutFraction(JsonElement cut) {
    double value = cut.getAsJsonObject().get("moleFraction").getAsDouble();
    if (!Double.isFinite(value) || value < 0) {
      throw new IllegalArgumentException("Invalid petroleum mole fraction");
    }
    return value;
  }

  /**
   * Validates a single process unit definition.
   *
   * @param unit the unit JSON object
   * @param index the unit index in the process array
   * @param definedNames set of equipment names defined so far
   * @param issues the issue list to populate
   */
  private static void validateProcessUnit(JsonObject unit, int index, Set<String> definedNames, List<Issue> issues) {
    if (!unit.has("type")) {
      issues.add(Issue.error("MISSING_TYPE", "Unit at index " + index + " has no 'type' field",
          "Add a 'type' field (e.g., 'Stream', 'Separator', 'Compressor')"));
      return;
    }

    String type = unit.get("type").getAsString();

    if (!EquipmentFactory.supportsEquipmentType(type)) {
      issues.add(Issue.warning("UNKNOWN_EQUIPMENT_TYPE", "Unknown equipment type '" + type + "' at index " + index,
          "Known types include: Stream, Separator, Compressor, Heater, Cooler, Mixer, "
              + "Splitter, Valve, Pump, Recycle, HeatExchanger, DistillationColumn, Pipe, "
              + "Expander, Tank, Flare, SimpleReservoir, and power equipment"));
    }

    // Name uniqueness
    String name = unit.has("name") ? unit.get("name").getAsString() : type + "_" + (index + 1);
    if (definedNames.contains(name)) {
      issues.add(Issue.warning("DUPLICATE_NAME", "Duplicate equipment name '" + name + "' at index " + index,
          "Use unique names for each equipment to avoid confusion"));
    }
    definedNames.add(name);

    // Inlet reference format check (not resolving, just checking format)
    if (unit.has("inlet")) {
      String inlet = unit.get("inlet").getAsString();
      if (inlet.trim().isEmpty()) {
        issues.add(Issue.warning("EMPTY_INLET", "Equipment '" + name + "' has empty 'inlet' reference",
            "Provide a valid inlet reference (equipment name or name.portName)"));
      }
    }

    checkOutletPressure(unit, name, issues);

    // Parameters placed beside 'properties' are ignored by the builder, so the unit silently runs on defaults.
    List<String> misplaced = new ArrayList<String>();
    for (Map.Entry<String, JsonElement> entry : unit.entrySet()) {
      String key = entry.getKey();
      boolean recycleOutlet = "outlet".equals(key) && "Recycle".equalsIgnoreCase(type);
      boolean turbineSetting = "GasTurbineUnit".equalsIgnoreCase(type) && TURBINE_KEYS.contains(key);
      if (!UNIT_LEVEL_KEYS.contains(key) && !key.startsWith("_") && !recycleOutlet && !turbineSetting) {
        misplaced.add(key);
      }
    }
    if (!misplaced.isEmpty()) {
      issues.add(Issue.error("MISPLACED_UNIT_PARAMETERS",
          "Equipment '" + name + "' has parameters " + misplaced
              + " at unit level; the builder ignores them and the unit would run with defaults",
          "Move equipment parameters under \"properties\", e.g. {\"type\": \"" + type + "\", \"name\": \"" + name
              + "\", \"inlet\": \"...\", \"properties\": {\"outletPressure\": 50.0, \"outTemperature\": [35.0, \"C\"]}}. "
              + "Property names are unit-free (outletPressure in bara, or a [value, unit] pair); see "
              + "getSchema(run_process, input) for the per-equipment property list."));
    }
  }

  /**
   * Reports an outlet pressure of absolute zero or less. An unknown unit is left to the setter of the equipment, which
   * names the supported units.
   *
   * @param unit process unit definition
   * @param name name of the unit
   * @param issues the issue list to populate
   */
  private static void checkOutletPressure(JsonObject unit, String name, List<Issue> issues) {
    JsonElement properties = unit.get("properties");
    JsonElement given = properties != null && properties.isJsonObject()
        ? properties.getAsJsonObject().get("outletPressure")
        : null;
    boolean withUnit = given != null && given.isJsonArray() && given.getAsJsonArray().size() == 2;
    JsonElement value = withUnit ? given.getAsJsonArray().get(0) : given;
    JsonElement pressureUnit = withUnit ? given.getAsJsonArray().get(1) : new JsonPrimitive("bara");
    if (!isNumber(value) || !pressureUnit.isJsonPrimitive()) {
      return;
    }
    double pressureBara;
    try {
      pressureBara = PressureUnit.convert(value.getAsDouble(), pressureUnit.getAsString(), "bara");
    } catch (IllegalArgumentException e) {
      return;
    }
    if (pressureBara <= 0.0) {
      issues.add(Issue.error(ProcessValidator.NON_POSITIVE_PRESSURE,
          "Equipment '" + name + "' has an outlet pressure of " + value.getAsDouble() + " " + pressureUnit.getAsString()
              + ", which is not above absolute zero",
          "Give a positive absolute pressure, or a gauge pressure with its unit, e.g. [-0.5, \"barg\"]"));
    }
  }

  /**
   * Tells whether a JSON value is a number.
   *
   * @param value JSON value, or null
   * @return true for a number
   */
  private static boolean isNumber(JsonElement value) {
    return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber();
  }

  /**
   * Validates a components map — checks names and composition sum.
   *
   * @param components the components JSON object
   * @param issues the issue list to populate
   */
  private static void validateComponents(JsonObject components, List<Issue> issues) {
    validateComponents(components, issues, 0.0);
  }

  /**
   * Check a composition including any independently characterized petroleum fractions.
   *
   * @param components named database components
   * @param issues accumulated findings
   * @param cuts sum of petroleum mole fractions
   */
  private static void validateComponents(JsonObject components, List<Issue> issues, double cuts) {
    if (components.entrySet().isEmpty() && cuts == 0.0) {
      issues.add(Issue.error("EMPTY_COMPONENTS", "Components map is empty", "Provide at least one component"));
      return;
    }

    double sum = cuts;
    for (Map.Entry<String, JsonElement> entry : components.entrySet()) {
      String name = entry.getKey();

      // Validate component name
      if (!ComponentQuery.isValid(name)) {
        issues.add(Issue.error("UNKNOWN_COMPONENT", ComponentQuery.unknownMessage(name),
            "Use searchComponents to find valid component names"));
      }

      // Validate value
      try {
        double value = entry.getValue().getAsDouble();
        if (value < 0.0) {
          issues.add(Issue.error("NEGATIVE_FRACTION", "Component '" + name + "' has negative mole fraction: " + value,
              "Mole fractions must be non-negative"));
        }
        sum += value;
      } catch (Exception e) {
        issues.add(Issue.error("INVALID_FRACTION", "Component '" + name + "' has invalid mole fraction value",
            "Mole fractions must be numbers"));
      }
    }

    // Check composition sum
    if (sum > 0 && Math.abs(sum - 1.0) > COMP_SUM_TOLERANCE) {
      issues.add(Issue.warning("COMPOSITION_SUM",
          "Component mole fractions sum to " + String.format("%.4f", sum) + " (expected ~1.0)",
          "NeqSim will normalize but this may indicate an error"));
    }
  }

  /**
   * Validates temperature if present.
   *
   * @param root the root JSON
   * @param issues the issue list to populate
   */
  private static void validateTemperature(JsonObject root, List<Issue> issues) {
    if (!root.has("temperature")) {
      return;
    }

    double tempK = FlashRunner.parseTemperature(root.get("temperature"));
    if (Double.isNaN(tempK)) {
      issues.add(Issue.error("INVALID_TEMPERATURE", "Cannot parse temperature specification",
          "Provide {\"value\": 25.0, \"unit\": \"C\"} or a number (Kelvin)"));
    } else if (tempK < MIN_TEMP_K || tempK > MAX_TEMP_K) {
      issues.add(Issue.warning(
          "TEMPERATURE_RANGE", "Temperature " + String.format("%.1f", tempK) + " K is outside typical range ("
              + MIN_TEMP_K + " - " + MAX_TEMP_K + " K)",
          "Check units — NeqSim expects Kelvin if no unit is specified"));
    }
  }

  /**
   * Validates pressure if present.
   *
   * @param root the root JSON
   * @param issues the issue list to populate
   */
  private static void validatePressure(JsonObject root, List<Issue> issues) {
    if (!root.has("pressure")) {
      return;
    }

    double pressBara = FlashRunner.parsePressure(root.get("pressure"));
    if (Double.isNaN(pressBara)) {
      issues.add(Issue.error("INVALID_PRESSURE", "Cannot parse pressure specification",
          "Provide {\"value\": 50.0, \"unit\": \"bara\"} or a number (bara)"));
    } else if (pressBara < MIN_PRESS_BARA || pressBara > MAX_PRESS_BARA) {
      issues.add(Issue.warning(
          "PRESSURE_RANGE", "Pressure " + String.format("%.4f", pressBara) + " bara is outside typical range ("
              + MIN_PRESS_BARA + " - " + MAX_PRESS_BARA + " bara)",
          "Check units — NeqSim expects bara if no unit is specified"));
    }
  }

  /**
   * Builds the JSON response from the list of issues.
   *
   * @param issues the collected issues
   * @return JSON string with validation results
   */
  private static String buildResponse(List<Issue> issues) {
    JsonObject result = new JsonObject();

    boolean hasErrors = false;
    for (Issue issue : issues) {
      if ("error".equals(issue.severity)) {
        hasErrors = true;
        break;
      }
    }

    result.addProperty("valid", !hasErrors);

    JsonArray issueArray = new JsonArray();
    for (Issue issue : issues) {
      issueArray.add(issue.toJson());
    }
    result.add("issues", issueArray);

    return GSON.toJson(result);
  }

  /**
   * Finds streams with an absolute pressure of zero or less after a run.
   *
   * @param process flowsheet after its last run
   * @return one error for each stream with an impossible pressure
   */
  static List<Issue> nonPositivePressureIssues(ProcessSystem process) {
    List<Issue> issues = new ArrayList<>();
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.nonPositivePressureIssues(process)) {
      issues.add(Issue.error(issue.code, issue.message,
          "Correct the pressure specification of this unit. A pressure without a unit is in bara"));
    }
    return issues;
  }

  /**
   * Checks after solving that no valve raises the pressure and that each ejector can reach its discharge pressure.
   *
   * @param process solved process
   * @return errors for the public validation envelope
   */
  static List<Issue> valvePressureIssues(ProcessSystem process) {
    List<Issue> issues = new ArrayList<>();
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.valvePressureIssues(process)) {
      issues.add(Issue.error("VALVE_PRESSURE_RISE", issue.message,
          "Lower the outlet pressure or use a pump or compressor for pressure gain"));
    }
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.ejectorPressureIssues(process)) {
      issues.add(Issue.error("EJECTOR_BREAKDOWN", issue.message,
          "Lower the discharge pressure or the suction flow, or use more motive gas or a higher motive pressure"));
    }
    return issues;
  }

  /**
   * Runs every check of a solved flowsheet that decides the quality gate. Errors come before warnings.
   *
   * @param process solved process
   * @return issues for the public validation envelope
   */
  static List<Issue> solvedProcessIssues(ProcessSystem process) {
    // An impossible pressure comes first, because it also disturbs the other checks.
    List<Issue> issues = nonPositivePressureIssues(process);
    issues.addAll(valvePressureIssues(process));
    issues.addAll(singlePhasePipeIssues(process));
    issues.addAll(twoFluidPipeIssues(process));
    issues.addAll(temperatureCrossIssues(process));
    issues.addAll(equipmentDutyIssues(process));
    issues.addAll(heatCapacityIssues(process));
    issues.addAll(denseCo2DensityIssues(process));
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.solventDegradationIssues(process)) {
      issues.add(Issue.warning(issue.code, issue.message,
          "Lower the reboiler temperature, for example with a lower pressure or more stripping gas"));
    }
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.amineLoadingIssues(process)) {
      issues.add(Issue.warning(issue.code, issue.message,
          "Use more amine, a lower lean loading or less removal, or let usePitzerEquilibrium calculate the removal"));
    }
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.electrolyzerVoltageIssues(process)) {
      issues.add(Issue.warning(issue.code, issue.message,
          "Set cellVoltage to the operating voltage of the stack, or supply the heat outside the model"));
    }
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.safetyValveIssues(process)) {
      issues.add(Issue.warning(issue.code, issue.message,
          "Check pressureSpec, reliefSizing and the inlet connection. Set closedBelowSetPressure to false when the "
              + "inlet stream is a relief load"));
    }
    issues.addAll(solidFormationIssues(process));
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.pumpSuctionIssues(process)) {
      issues.add(Issue.warning(issue.code, issue.message,
          "Give suctionLiquidHeight and suctionLinePressureDrop when they are known"));
    }
    issues.sort(Comparator.comparing(issue -> !"error".equals(issue.severity)));
    return issues;
  }

  /**
   * Checks the solved process for equipment outside its duty and compressors outside their map.
   *
   * @param process solved process
   * @return an error or a warning for each finding
   */
  static List<Issue> equipmentDutyIssues(ProcessSystem process) {
    // Outside the map, head and temperature are extended values, so that finding comes first.
    List<ProcessValidator.ValidationIssue> found = ProcessValidator.compressorMapIssues(process);
    List<ProcessValidator.ValidationIssue> duty = ProcessValidator.equipmentDutyIssues(process);
    Map<String, String> missedPressures = missedPressures(duty);
    found.addAll(duty);
    List<Issue> issues = new ArrayList<>();
    for (ProcessValidator.ValidationIssue issue : found) {
      String severity = issue.severity == ProcessValidator.Severity.ERROR ? "error"
          : issue.severity == ProcessValidator.Severity.INFO ? "info" : "warning";
      // A summary shows only the first finding of a unit, so that one also has to tell about the missed pressure.
      String missed = ProcessValidator.COMPRESSOR_OUTSIDE_MAP.equals(issue.code)
          ? missedPressures.remove(issue.location)
          : null;
      String message = missed == null ? issue.message : issue.message + ". " + missed;
      issues.add(new Issue(severity, issue.code, message, DUTY_REMEDIATION.get(issue.code)));
    }
    return issues;
  }

  /**
   * Collects the compressors that do not deliver the outlet pressure that was asked for.
   *
   * @param duty findings from the duty check
   * @return modifiable map from compressor name to the message with the requested and the delivered pressure
   */
  private static Map<String, String> missedPressures(List<ProcessValidator.ValidationIssue> duty) {
    Map<String, String> missed = new HashMap<>();
    for (ProcessValidator.ValidationIssue issue : duty) {
      if (ProcessValidator.COMPRESSOR_PRESSURE_NOT_MET.equals(issue.code)) {
        missed.put(issue.location, issue.message);
      }
    }
    return missed;
  }

  /**
   * Checks the solved process for components without ideal gas heat capacity.
   *
   * @param process solved process
   * @return a warning for each such component
   */
  static List<Issue> heatCapacityIssues(ProcessSystem process) {
    List<Issue> issues = new ArrayList<>();
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.heatCapacityIssues(process)) {
      issues.add(Issue.warning(issue.code, issue.message,
          "Do not use the duties or energy balances. Use a similar component that has the data"));
    }
    return issues;
  }

  /**
   * Checks the solved process for dense CO2 where the equation of state has a poor density.
   *
   * @param process solved process
   * @return one warning for the stream with the largest difference from GERG-2008, or an empty list
   */
  static List<Issue> denseCo2DensityIssues(ProcessSystem process) {
    List<Issue> issues = new ArrayList<>();
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.denseCo2DensityIssues(process)) {
      issues.add(Issue.warning(issue.code, issue.message, FlashRunner.DENSE_CO2_ADVICE));
    }
    return issues;
  }

  /**
   * Checks the solved process for streams where ice or dry ice would form although the calculation has no solid.
   *
   * @param process solved process
   * @return at most one warning for each of water and CO2, or an empty list
   */
  static List<Issue> solidFormationIssues(ProcessSystem process) {
    List<Issue> issues = new ArrayList<>();
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.solidFormationIssues(process)) {
      issues.add(Issue.warning(issue.code, issue.message, FlashRunner.SOLID_ADVICE));
    }
    return issues;
  }

  /**
   * Names the feed streams without flow, as the likely cause of an open mass balance or an open recycle.
   *
   * @param process solved process
   * @return a warning for each such feed
   */
  static List<Issue> emptyFeedIssues(ProcessSystem process) {
    List<Issue> issues = new ArrayList<>();
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.emptyFeedIssues(process)) {
      issues.add(Issue.warning(issue.code, issue.message,
          "Check the flowRate of this stream before the recycles and the unit specifications"));
    }
    return issues;
  }

  /**
   * Checks the solved process for heat exchangers with impossible temperatures.
   *
   * @param process solved process
   * @return an error for each such exchanger
   */
  static List<Issue> temperatureCrossIssues(ProcessSystem process) {
    List<Issue> issues = new ArrayList<>();
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.temperatureCrossIssues(process)) {
      issues.add(Issue.error(HX_TEMPERATURE_CROSS, issue.message,
          "Change the specified outlet or approach temperature (deltaT), or give UAvalue instead"));
    }
    return issues;
  }

  /**
   * Checks the solved process for two-fluid pipes that can not deliver the flow or did not converge.
   *
   * @param process solved process
   * @return an error for a pipe without pressure before its end, and a warning for one that did not converge
   */
  static List<Issue> twoFluidPipeIssues(ProcessSystem process) {
    List<Issue> issues = new ArrayList<>();
    for (neqsim.process.equipment.ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!(unit instanceof neqsim.process.equipment.pipeline.TwoFluidPipe) || !unit.isActive()
          || !unit.getCalculateSteadyState()) {
        continue;
      }
      neqsim.process.equipment.pipeline.TwoFluidPipe pipe = (neqsim.process.equipment.pipeline.TwoFluidPipe) unit;
      if (pipe.isSteadyStatePressureFloorLimited()) {
        issues.add(Issue.error(PIPE_NO_PRESSURE_LEFT, pipe.getPressureFloorMessage(),
            "Do not use the outlet of the pipe, or the units after it"));
      } else if (!pipe.isSteadyStateConverged()) {
        issues.add(Issue.warning(PIPE_NOT_CONVERGED, pipe.getName() + " did not converge",
            "Use more or fewer sections, or compare with the Beggs and Brill pipe"));
      }
    }
    return issues;
  }

  /**
   * Checks the solved process for one-phase pipe models that hold both gas and liquid.
   *
   * @param process solved process
   * @return an error for each such pipe, or a warning when the second phase is only a trace
   */
  static List<Issue> singlePhasePipeIssues(ProcessSystem process) {
    String remediation = "Set the equipment type to PipeBeggsAndBrills. It calculates both one and two phases";
    List<Issue> issues = new ArrayList<>();
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.singlePhasePipeIssues(process)) {
      issues.add(issue.severity == ProcessValidator.Severity.ERROR
          ? Issue.error(SINGLE_PHASE_PIPE_MODEL, issue.message, remediation)
          : Issue.warning(SINGLE_PHASE_PIPE_MODEL, issue.message, remediation));
    }
    return issues;
  }

  /**
   * Represents a single validation issue.
   */
  static class Issue {
    final String severity;
    final String code;
    final String message;
    final String remediation;

    /**
     * Creates an issue.
     *
     * @param severity "error" or "warning"
     * @param code machine-readable issue code
     * @param message human-readable description
     * @param remediation how to fix the issue
     */
    Issue(String severity, String code, String message, String remediation) {
      this.severity = severity;
      this.code = code;
      this.message = message;
      this.remediation = remediation;
    }

    /**
     * Creates an error-level issue.
     *
     * @param code the issue code
     * @param message the description
     * @param remediation how to fix
     * @return the issue
     */
    static Issue error(String code, String message, String remediation) {
      return new Issue("error", code, message, remediation);
    }

    /**
     * Creates a warning-level issue.
     *
     * @param code the issue code
     * @param message the description
     * @param remediation how to fix
     * @return the issue
     */
    static Issue warning(String code, String message, String remediation) {
      return new Issue("warning", code, message, remediation);
    }

    /**
     * Creates an informational issue that never affects validity.
     *
     * @param code the issue code
     * @param message the description
     * @param remediation next step
     * @return the issue
     */
    static Issue info(String code, String message, String remediation) {
      return new Issue("info", code, message, remediation);
    }

    /**
     * Creates a copy of this issue with a prefixed message.
     *
     * @param prefix text to prepend to the message
     * @return the prefixed issue
     */
    Issue withPrefix(String prefix) {
      return new Issue(severity, code, prefix + message, remediation);
    }

    /**
     * Converts this issue to a JsonObject.
     *
     * @return JSON representation
     */
    JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("severity", severity);
      obj.addProperty("code", code);
      obj.addProperty("message", message);
      if (remediation != null) {
        obj.addProperty("remediation", remediation);
      }
      return obj;
    }
  }
}
