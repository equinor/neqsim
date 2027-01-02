package neqsim.mcp.server;

import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolGuardrails;
import jakarta.enterprise.context.ApplicationScoped;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.catalog.InputFieldCheck;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.runners.BioprocessRunner;
import neqsim.mcp.runners.ComponentQuery;
import neqsim.mcp.runners.DynamicRunner;
import neqsim.mcp.runners.FieldDevelopmentRunner;
import neqsim.mcp.runners.FlashRunner;
import neqsim.mcp.runners.FlowAssuranceRunner;
import neqsim.mcp.runners.ChemistryRunner;
import neqsim.mcp.runners.PVTRunner;
import neqsim.mcp.runners.PipelineRunner;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.mcp.runners.ReservoirRunner;
import neqsim.mcp.runners.AgenticEngineeringRunner;
import neqsim.mcp.runners.AutomationRunner;
import neqsim.mcp.runners.BarrierRegisterRunner;
import neqsim.mcp.runners.BatchRunner;
import neqsim.mcp.runners.CapabilitiesRunner;
import neqsim.mcp.runners.CrossValidationRunner;
import neqsim.mcp.runners.EngineeringValidator;
import neqsim.mcp.runners.ParametricStudyRunner;
import neqsim.mcp.runners.PhaseEnvelopeRunner;
import neqsim.mcp.runners.PluginRegistry;
import neqsim.mcp.runners.ProgressTracker;
import neqsim.mcp.runners.PropertyTableRunner;
import neqsim.mcp.runners.OperationalStudyRunner;
import neqsim.mcp.runners.ReportRunner;
import neqsim.mcp.runners.SecurityRunner;
import neqsim.mcp.runners.SessionRunner;
import neqsim.mcp.runners.StatePersistenceRunner;
import neqsim.mcp.runners.StreamingRunner;
import neqsim.mcp.runners.TaskSolverRunner;
import neqsim.mcp.runners.TaskWorkflowBridge;
import neqsim.mcp.runners.UtilityDesignRunner;
import neqsim.mcp.runners.ValidationProfileRunner;
import neqsim.mcp.runners.VisualizationRunner;
import neqsim.mcp.runners.WaterHammerRunner;
import neqsim.mcp.runners.BenchmarkTrust;
import neqsim.mcp.runners.CompositionRunner;
import neqsim.mcp.runners.DataCatalogRunner;
import neqsim.mcp.runners.ApiKnowledgeRunner;
import neqsim.mcp.runners.GeneralCapabilityRunner;
import neqsim.mcp.runners.EquipmentSizingRunner;
import neqsim.mcp.runners.FlareRadiationRunner;
import neqsim.mcp.runners.HAZOPStudyRunner;
import neqsim.mcp.runners.HazopScenarioRunner;
import neqsim.mcp.runners.IndustrialProfile;
import neqsim.mcp.runners.LOPARunner;
import neqsim.mcp.runners.MaterialsReviewRunner;
import neqsim.mcp.runners.McpRequestContext;
import neqsim.mcp.runners.ModelRegistry;
import neqsim.mcp.runners.NorsokS001Clause10ReviewRunner;
import neqsim.mcp.runners.OpenDrainReviewRunner;
import neqsim.mcp.runners.ProcessComparisonRunner;
import neqsim.mcp.runners.ReliefRunner;
import neqsim.mcp.runners.RiskMatrixRunner;
import neqsim.mcp.runners.RootCauseRunner;
import neqsim.mcp.runners.SafetySystemPerformanceRunner;
import neqsim.mcp.runners.SILRunner;
import neqsim.mcp.runners.StandardsRunner;
import neqsim.mcp.runners.Validator;

/**
 * MCP tools for NeqSim thermodynamic calculations and process simulation.
 *
 * <p>
 * Each method annotated with {@code @Tool} is exposed as an MCP tool that LLM clients can discover and invoke via the
 * Model Context Protocol. The tools delegate to the stateless runner layer in {@code neqsim.mcp.runners}.
 * </p>
 *
 * <p>
 * Tools are classified into four categories by the {@link IndustrialProfile} system:
 * </p>
 * <ul>
 * <li><b>ADVISORY</b> — read-only discovery and validation (always allowed)</li>
 * <li><b>CALCULATION</b> — stateless engineering calculations</li>
 * <li><b>EXECUTION</b> — state-modifying operations (may require approval)</li>
 * <li><b>PLATFORM</b> — security, persistence, multi-server (restricted in production)</li>
 * </ul>
 *
 * <p>
 * When auto-validation is enabled (default), every CALCULATION tool automatically runs
 * {@link EngineeringValidator#validate(String, String)} on its output and appends a {@code "validation"} block to the
 * response.
 * </p>
 */
@ApplicationScoped
public class NeqSimTools {

  /** Resolves the caller identity from the transport for each tool invocation. */
  @jakarta.inject.Inject
  McpIdentityResolver identityResolver;

  /**
   * Run a thermodynamic flash calculation on a fluid mixture.
   *
   * @param components fluid composition as JSON object
   * @param temperature temperature value
   * @param temperatureUnit temperature unit
   * @param pressure pressure value
   * @param pressureUnit pressure unit
   * @param eos equation of state model
   * @param flashType type of flash calculation
   * @param enthalpy PH target as a number in J/mol or a value and unit object
   * @param entropy PS target as a number in J/molK or a value and unit object
   * @param volume TV target as a number in m3/mol or a value and unit object
   * @param solidPhaseCheck optional name of one component that may freeze as a pure solid
   * @param viscosityModel optional phase viscosity model
   * @param conductivityModel optional phase thermal conductivity model
   * @return JSON string with phase equilibrium results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a thermodynamic flash calculation on a fluid mixture. "
      + "Computes phase equilibrium, densities, viscosities, heat capacities, "
      + "and component compositions for each phase present. "
      + "Supports multiple equations of state and flash types.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run flash", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runFlash(
      @ToolArg(description = "Fluid composition as JSON object mapping component names "
          + "to mole fractions, e.g. {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}. "
          + "Use searchComponents tool to find valid names.") String components,
      @ToolArg(description = "Temperature value (number)") double temperature,
      @ToolArg(description = "Temperature unit: C, K, or F") String temperatureUnit,
      @ToolArg(description = "Pressure value (number)") double pressure,
      @ToolArg(description = "Pressure unit: bara, barg, Pa, kPa, MPa, psi, or atm") String pressureUnit,
      @ToolArg(description = "Equation of state: SRK (Soave-Redlich-Kwong, general purpose), "
          + "PR (Peng-Robinson), CPA (CPA-SRK for associating fluids like water/methanol/glycol), "
          + "GERG2008 (high-accuracy natural gas and dense-phase CO2, only for its 21 components: C1 to nC10, N2, CO2, H2, O2, CO, water, H2S, He, Ar), PCSAFT (PC-SAFT), "
          + "UMRPRU (UMR-PRU with Mathias-Copeman), ECPA (nonreactive TP or hydrateTP only, "
          + "water and charge-balanced ions such as Na+ and Cl-, rule 10). "
          + "See fluid.properties.aqueous for activities and molality per kg water.") String eos,
      @ToolArg(description = "Flash type: TP (temperature-pressure, most common), "
          + "PH (pressure-enthalpy), PS (pressure-entropy), " + "TV (temperature-volume), "
          + "dewPointT (dew point T at given P), dewPointP (dew point P at given T), "
          + "bubblePointT (bubble point T at given P), bubblePointP (bubble point P at given T), "
          + "hydrateTP (hydrate equilibrium T at given P)") String flashType,
      @ToolArg(required = false, description = "PH: number in J/mol or {value, unit} (J/mol, J/kg, kJ/kg, J)") String enthalpy,
      @ToolArg(required = false, description = "PS: number in J/molK or {value, unit} (J/molK, J/kgK, kJ/kgK, J/K)") String entropy,
      @ToolArg(required = false, description = "TV: real volume (mass / density) as number in m3/mol or {value, unit} (m3/mol, m3, L, cm3)") String volume,
      @ToolArg(required = false, description = "TP and PH: one component that may freeze as a pure solid, CO2 for dry ice or water for ice. Omit for fluid phases only.") String solidPhaseCheck,
      @ToolArg(required = false, description = "Case-sensitive viscosity model: PFCT, PFCT-Heavy-Oil, LBC, friction theory, Muzny, Muzny_mod or CO2Model. Omit to retain the phase default.") String viscosityModel,
      @ToolArg(required = false, description = "Case-sensitive conductivity model: PFCT, Chung, Chung-dense, friction theory, CO2Model, WaterModel or H2Model. Omit to retain the phase default.") String conductivityModel) {
    String policyBlocked = enforceToolAccess("runFlash");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      JsonObject json = new JsonObject();
      json.add("components", JsonParser.parseString(components));

      JsonObject temp = new JsonObject();
      temp.addProperty("value", temperature);
      temp.addProperty("unit", temperatureUnit);
      json.add("temperature", temp);

      JsonObject press = new JsonObject();
      press.addProperty("value", pressure);
      press.addProperty("unit", pressureUnit);
      json.add("pressure", press);

      json.addProperty("model", eos);
      json.addProperty("flashType", flashType);
      if (enthalpy != null) {
        json.add("enthalpy", flashTarget("enthalpy", enthalpy, "J/mol", "J/kg", "kJ/kg", "J"));
      }
      if (entropy != null) {
        json.add("entropy", flashTarget("entropy", entropy, "J/molK", "J/kgK", "kJ/kgK", "J/K"));
      }
      if (volume != null) {
        json.add("volume", flashTarget("volume", volume, "m3/mol", "m3", "L", "cm3"));
      }

      if (viscosityModel != null) {
        json.addProperty("viscosityModel", viscosityModel);
      }
      if (conductivityModel != null) {
        json.addProperty("conductivityModel", conductivityModel);
      }
      if (solidPhaseCheck != null) {
        json.addProperty("solidPhaseCheck", solidPhaseCheck);
      }

      return standardizeResponse("runFlash", withAutoValidation(FlashRunner.run(json.toString()), "flash"), "general");
    } catch (Exception e) {
      return errorJson("Flash calculation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Runs a flash with default transport methods.
   *
   * @param components fluid composition as JSON
   * @param temperature temperature value
   * @param temperatureUnit temperature unit
   * @param pressure pressure value
   * @param pressureUnit pressure unit
   * @param eos equation of state
   * @param flashType flash type
   * @param enthalpy optional PH target
   * @param entropy optional PS target
   * @param volume optional TV target
   * @return JSON string with phase equilibrium results
   */
  public String runFlash(String components, double temperature, String temperatureUnit, double pressure,
      String pressureUnit, String eos, String flashType, String enthalpy, String entropy, String volume) {
    return runFlash(components, temperature, temperatureUnit, pressure, pressureUnit, eos, flashType, enthalpy, entropy,
        volume, null, null, null);
  }

  /**
   * Validates a flash target before invoking overloads that otherwise treat unknown units as totals.
   *
   * @param name target name
   * @param text encoded target
   * @param units supported units
   * @return numeric or structured target
   */
  private static JsonElement flashTarget(String name, String text, String... units) {
    JsonElement target = JsonParser.parseString(text);
    JsonElement value = target;
    if (target.isJsonObject()) {
      JsonObject object = target.getAsJsonObject();
      value = object.get("value");
      if (object.has("unit") && !java.util.Arrays.asList(units).contains(object.get("unit").getAsString())) {
        throw new IllegalArgumentException("Unsupported " + name + " unit; use " + java.util.Arrays.toString(units));
      }
    }
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
        || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException(name + " requires a finite number or {value, unit}");
    }
    return target;
  }

  /**
   * Characterize a PR or SRK lab oil with Pedersen TBP cuts, optional bounded GOR and bubble point fit and E300 export.
   *
   * @param reportJson fluid characterization report
   * @return characterized fluid and laboratory residuals
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Characterize one PR or SRK laboratory bottle with Pedersen TBP/plus cuts, an optional bounded two-target GOR and bubble-pressure fit, same-bottle holdout residuals, and E300 export. Screening only: the public Volve fixture and deck replay do not establish general fluid accuracy, measurement uncertainty, extrapolation validity, facility applicability, or accountable engineering approval.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "characterizeFluid", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String characterizeFluid(
      @ToolArg(description = "Recombined mol%, TBP and plus cuts in g/mol and g/cm3, temperatureC, groups (1 to 40, 8 to 12 is a good choice), eos, optional lab and fit. Unknown fields and densities that no hydrocarbon cut of that molar mass has are refused") String reportJson) {
    String blocked = enforceToolAccess("characterizeFluid");
    if (blocked != null) {
      return blocked;
    }
    try {
      return standardizeResponse("characterizeFluid", neqsim.mcp.runners.FluidCharacterizationRunner.run(reportJson),
          "general");
    } catch (Exception ex) {
      return errorJson("Invalid fluid characterization: " + ex.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Evaluate a process model with constraints [{path: unit name, outletIndex, method, min, max, unit}]. A constraint
   * needs min or max, or readOnly to only read the value. Methods TVP37_8Bara, VPCR4_37_8Bara, CCT_C, CCB_bara,
   * CO2_molPct, ISO6976_WI_MJ_m3_0_15, HCdew_C and waterDew_C. Dew points require pressureBara.
   *
   * @param studyJson single-area study definition
   * @return screened points and feasibility
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Evaluate a canonical single-area process model with constraints [{path: unit name, outletIndex, method, min and/or max as numbers, optional unit such as kPa}]. Limits are in the given unit, otherwise in the unit of the method. Use readOnly: true instead of a limit to only read a value. Unknown fields are refused. Methods TVP37_8Bara, VPCR4_37_8Bara, CCT_C, CCB_bara, CO2_molPct, ISO6976_WI_MJ_m3_0_15, HCdew_C and waterDew_C. Dew points require pressureBara. Published limits can be selected with specification: {set: easeeGasH or northDakotaCrude, path: unit name}. The reply has onSpec and specificationTable with pass, fail, screening only or not calculated for each limit. TVP37_8Bara and VPCR4_37_8Bara use the selected whole stream composition (VPCR4 is not ASTM D6377). The source phase count and sample basis are reported; with gas present the pressure is screening only, not a liquid-product specification check. onSpec is left out when no limit is broken but one could not be checked. status is error only when the process or every limit could not be calculated. Bounded screening only: this does not validate model or property accuracy, contractual specifications, safe operating limits, plant authority, or accountable engineering approval.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "checkProductSpecs", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = true))
  public String checkProductSpecs(
      @ToolArg(description = "JSON object containing model and study parameters") String studyJson) {
    String blocked = enforceToolAccess("checkProductSpecs");
    if (blocked != null) {
      return blocked;
    }
    try {
      return standardizeResponse("checkProductSpecs", neqsim.mcp.runners.FlowsheetStudy.run(studyJson), "general");
    } catch (Exception ex) {
      return errorJson("Invalid flowsheet study: " + ex.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Minimize weighted objective terms over a bounded grid. Supply model, variables [{path: unit.property, min, max,
   * points}], objective [{path, method, weight or priceKey}], optional utilities and constraints. Use existing [value,
   * unit] settings. Maximum 256 trials.
   *
   * @param studyJson single-area study definition
   * @return screened points and feasibility
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Minimize weighted objective terms over a bounded grid of independent canonical single-area process trials. Supply model, variables [{path: unit.property, min, max, points}], objective [{path, method, weight or priceKey}], optional utilities and constraints [{path, method, outletIndex, min and/or max as numbers, optional unit such as kPa}]. Limits are in the given unit, otherwise in the unit of the method. Unknown fields are refused. Use existing [value, unit] settings. Maximum 256 trials. Screening only: this does not establish a local or global optimum, engineering or economic accuracy, safe operating limits, plant control, or accountable approval.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "runOptimization", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = true))
  public String runOptimization(
      @ToolArg(description = "JSON object containing model and study parameters") String studyJson) {
    String blocked = enforceToolAccess("runOptimization");
    if (blocked != null) {
      return blocked;
    }
    try {
      return standardizeResponse("runOptimization", neqsim.mcp.runners.FlowsheetStudy.run(studyJson), "general");
    } catch (Exception ex) {
      return errorJson("Invalid flowsheet study: " + ex.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run a process simulation from a JSON definition.
   *
   * @param processJson complete process definition as JSON
   * @return JSON string with simulation results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a process simulation from a JSON definition. "
      + "Build flowsheets with streams, separators, compressors, heat exchangers, "
      + "valves, mixers with plural inlets, splitters, recycle loops, distillation columns, "
      + "pipelines, and other factory-backed process equipment. Stream references accept "
      + "unit.port aliases such as gasOut, liquidOut, out, and splitStream_0; forward references "
      + "support recycle topology. Also accepts ProcessModel JSON with top-level areas, "
      + "interAreaLinks, and convergence settings. Before constructing unfamiliar JSON, call "
      + "getCapabilities, getSchema(run_process,input), and getExample. Set includeFullReport=true for an offline process report and includeEquipmentList=true for a professional mechanical and cost register in Excel, HTML and JSON. Then validateInput, run, "
      + "repair any diagnostics, and verify convergence plus mass/energy balance evidence. "
      + "Set includeOperatingReport=true inside processJson to read operatingReport.streams without a ZIP. "
      + "Alternatively set includeStreamSummary=true for compact operatingReport rows with vaporMoleFraction. "
      + "In compact mode set includeDesignReport=true to retain the inline design report. "
      + "Check truncation.omitted for large results. "
      + "Set includeDrawio=true for strict editable sheets. Add allowDrawioWarnings=true to permit "
      + "a WARN review copy. FAIL and UNAVAILABLE withhold XML.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run process", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = true))
  public String runProcess(
      @ToolArg(description = "Complete process definition as JSON string, OR a modelId returned by "
          + "manageModel(action='register') to reuse a registered model without resending it, "
          + "OR an absolute path to a "
          + "readable UTF-8 .json file (name ending in .json, <= 25 MB) containing that JSON. "
          + "The JSON must include either 'fluid' with components and model plus a 'process' array, "
          + "top-level 'areas' containing named process-area JSON objects, or fluid, nodes and elements for a network. "
          + "See getSchema(well_network,input) and getExample(category='well-network', name='two-wells'). "
          + "Use getExample(category='process', name='simple-separation') for a basic template or "
          + "name='mixer-splitter-recycle' for plural inlets, ports, forward references, and recycle wiring. "
          + "For a Compressor with a compressorChart, outletPressure is a target only with solveSpeed=true in its "
          + "properties. Without it the speed is fixed and the map sets the pressure.") String processJson) {
    String policyBlocked = enforceToolAccess("runProcess");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runProcess",
          withAutoValidation(ProcessRunner.validateAndRun(resolveModel(processJson)), "process"), "general");
    } catch (Exception e) {
      return errorJson("Process simulation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Validate flash or process JSON input before running.
   *
   * @param inputJson the JSON string to validate
   * @return JSON string with validation results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Validate a tool input before running it. Flash and process JSON are auto-detected and "
      + "checked for component names, T/P ranges, EOS compatibility, unresolved inlet references and equipment "
      + "parameters placed outside 'properties'. Any other tool input is validated against its catalog schema by "
      + "wrapping it: {\"tool\": \"runRelief\", \"input\": {...}} (camelCase or snake_case tool name). "
      + "Returns issues with severity and fix suggestions. UNKNOWN_FIELD means that the tool ignores a field and uses "
      + "a default, so correct it before running. Validation is pre-flight only; a successful run must still "
      + "be checked for convergence, warnings, and mass/energy balance closure.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Validate input", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = true))
  public String validateInput(@ToolArg(description = "JSON string to validate: a flash input, a process definition, or "
      + "{\"tool\": <toolName>, \"input\": <toolInput>} for schema-based validation of any tool.") String inputJson) {
    String policyBlocked = enforceToolAccess("validateInput");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("validateInput", Validator.validate(resolveModel(inputJson)), "general");
    } catch (Exception e) {
      return errorJson("Validation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Search the NeqSim component database.
   *
   * @param query search term for component lookup
   * @return JSON string with matching components
   */
  @Tool(description = "Search the NeqSim thermodynamic component database by name. "
      + "Returns matching component names for use in flash calculations and process simulations. "
      + "Supports partial matching (e.g. 'meth' finds 'methane', 'methanol').", annotations = @Tool.Annotations(title = "Search components", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String searchComponents(@ToolArg(description = "Component name or partial name to search for. "
      + "Examples: 'methane', 'C3', 'water', 'hydro'. " + "Empty string returns all components.") String query) {
    String policyBlocked = enforceToolAccess("searchComponents");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("searchComponents", ComponentQuery.search(query), "general");
    } catch (Exception e) {
      return errorJson("Component search failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Get an example JSON template.
   *
   * @param category the example category
   * @param name the example name
   * @return JSON example string
   */
  @Tool(description = "Get an example input for a NeqSim tool. For any tool, use category 'tool' and the tool name "
      + "(runPVT or run_pvt): the reply has the arguments object to send unchanged in tools/call, and a note when "
      + "another call must come first or next. More examples by category: flash (tp-simple-gas, tp-two-phase, dew-point-t, "
      + "bubble-point-p, cpa-with-water), process (simple-separation, "
      + "compression-with-cooling, mixer-splitter-recycle), validation (error-flash), "
      + "batch (temperature-sweep, pressure-sweep), " + "property-table (temperature-sweep, pressure-sweep), "
      + "phase-envelope (natural-gas), safety (barrier-register, hazop-study). Examples in flash, batch, "
      + "property-table and phase-envelope are the arguments of their tool. Others are the value of its one JSON "
      + "argument, such as processJson. See neqsim://example-catalog for all examples.", annotations = @Tool.Annotations(title = "Get example", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getExample(
      @ToolArg(description = "Example category: flash, process, validation, safety, "
          + "tool, etc.") final String category,
      @ToolArg(description = "Example name, e.g. 'tp-simple-gas', "
          + "'simple-separation', 'hazop-study', or a tool name such as 'runPVT' or 'run_pvt' "
          + "when category is 'tool'") final String name) {
    String policyBlocked = enforceToolAccess("getExample");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      String example = ExampleCatalog.getExample(category, name);
      if (example != null) {
        return example;
      }
      return errorJson(ExampleCatalog.notFoundMessage(category, name));
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Get a JSON schema for a tool's input or output.
   *
   * @param toolName the tool name
   * @param schemaType input or output
   * @return JSON schema string
   */
  @Tool(description = "Get the JSON schema for a NeqSim tool's input or output format. Both name forms work "
      + "(runRelief or run_relief). For run_process, the input schema is the authoritative discoverable grammar for "
      + "ProcessSystem and ProcessModel JSON, including equipment types, inlet/inlets wiring, "
      + "port aliases, named fluids, connections, areas, interAreaLinks, and convergence settings. "
      + "Every calculation tool (run_flash, run_process, run_pvt, run_flow_assurance, run_chemistry, "
      + "calculate_standard, run_pipeline, run_water_hammer, run_reservoir, run_field_economics, run_dynamic, "
      + "run_bioprocess, size_equipment, design_utilities, run_relief, run_flare_network, run_lopa, run_sil, "
      + "run_risk_matrix, run_hazop, run_hazop_scenario, run_barrier_register, run_safety_system_performance, "
      + "run_materials_review, run_root_cause_analysis, run_parametric_study, compare_processes, ...) has an "
      + "input schema whose field names and units mirror the runner exactly; pass the same JSON to validateInput "
      + "as {tool, input} to check it before running. Types: input, output.", annotations = @Tool.Annotations(title = "Get schema", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getSchema(@ToolArg(description = "Tool name, such as runFlash or run_flash") final String toolName,
      @ToolArg(description = "Schema type: input or output") final String schemaType) {
    String policyBlocked = enforceToolAccess("getSchema");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      String schema = SchemaCatalog.getSchema(toolName, schemaType);
      if (schema != null) {
        return schema;
      }
      return errorJson(SchemaCatalog.notFoundMessage(toolName, schemaType));
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * List all equipment units in a process simulation with their types.
   *
   * @param processJson complete process definition as JSON
   * @return JSON string with list of unit names and equipment types
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a process simulation and list all addressable equipment units. "
      + "Reuses the solved snapshot for a registered model. Returns unit names and types for listUnitVariables, "
      + "getSimulationVariable, and setSimulationVariable tools.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "List simulation units", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String listSimulationUnits(
      @ToolArg(description = "Complete process definition as JSON string, OR a modelId returned by "
          + "manageModel(action='register'). Same format as runProcess.") String processJson) {
    String policyBlocked = enforceToolAccess("listSimulationUnits");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("listSimulationUnits", AutomationRunner.listUnits(processJson), "general");
    } catch (Exception e) {
      return errorJson("Failed to list units: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * List all readable/writable variables for a specific equipment unit.
   *
   * @param processJson complete process definition as JSON
   * @param unitName the equipment unit name to query
   * @return JSON string with list of variables and their metadata
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a process simulation and list all variables for a specific "
      + "equipment unit. Each variable has an address (for reading/writing), type "
      + "(INPUT = writable, OUTPUT = read-only), default unit, and description. "
      + "Use listSimulationUnits first. Pass the same modelId to reuse the solved snapshot.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "List unit variables", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String listUnitVariables(
      @ToolArg(description = "Complete process definition as JSON string, OR a modelId returned by manageModel(action=''register'') to reuse a registered model without resending it.") String processJson,
      @ToolArg(description = "Equipment unit name to list variables for, "
          + "e.g. 'HP Separator', 'Compressor Stage 1'. "
          + "Use listSimulationUnits to find valid names.") String unitName) {
    String policyBlocked = enforceToolAccess("listUnitVariables");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("listUnitVariables", AutomationRunner.listVariables(processJson, unitName), "general");
    } catch (Exception e) {
      return errorJson("Failed to list variables: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Read a specific simulation variable value by dot-notation address.
   *
   * @param processJson inline JSON, registered modelId or absolute path to a process JSON file on the server
   * @param address dot-notation variable address
   * @param unit desired unit of measurement
   * @return JSON string with the variable value
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a process simulation and read a specific variable value "
      + "using dot-notation addressing. Example addresses: " + "'HP Sep.gasOutStream.temperature', 'Compressor.power', "
      + "'Feed.flowRate'. Use listUnitVariables to discover valid addresses. "
      + "For one solved snapshot send address as JSON text containing 1-64 objects with address "
      + "and optional unit. Check status and data.readings for individual errors.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Get simulation variable", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getSimulationVariable(
      @ToolArg(description = "Complete process definition as JSON string, a modelId from manageModel(action='register'), "
          + "or an absolute path to a readable UTF-8 .json process file on the server (<= 25 MB).") String processJson,
      @ToolArg(description = "Dot-notation variable address, e.g. "
          + "'HP Sep.gasOutStream.temperature' or 'Compressor.power'. "
          + "For a batch, pass JSON array text such as [{\"address\":\"Feed.pressure\",\"unit\":\"bara\"}]. "
          + "Each item defaults to the unit argument.") String address,
      @ToolArg(description = "Desired unit of measurement: "
          + "Temperature: C, K, F | Pressure: bara, barg, Pa, kPa, MPa, psi | "
          + "Flow: kg/hr, m3/hr, MSm3/day | Power: kW, MW, hp") String unit) {
    String policyBlocked = enforceToolAccess("getSimulationVariable");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("getSimulationVariable", AutomationRunner.getVariable(processJson, address, unit),
          "general");
    } catch (Exception e) {
      return errorJson("Failed to get variable: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Modify a simulation variable and re-run the process.
   *
   * @param processJson complete process definition as JSON
   * @param address dot-notation variable address to modify
   * @param value new value to set
   * @param unit unit of the value
   * @return JSON string with updated simulation results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a process, modify an INPUT variable, re-run, and return "
      + "updated results. Use this for sensitivity analysis or optimization. "
      + "Only INPUT-type variables can be modified (use listUnitVariables to check). "
      + "Example: change compressor outlet pressure and see effect on power.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Set simulation variable", readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false))
  public String setSimulationVariable(
      @ToolArg(description = "Complete process definition as JSON string, OR a modelId returned by manageModel(action=''register'') to reuse a registered model without resending it.") String processJson,
      @ToolArg(description = "Dot-notation address of the INPUT variable to modify, "
          + "e.g. 'Compressor.outletPressure'.") String address,
      @ToolArg(description = "New value for the variable.") double value,
      @ToolArg(description = "Unit of measurement for the value, " + "e.g. 'C', 'bara', 'kg/hr'.") String unit) {
    String policyBlocked = enforceToolAccess("setSimulationVariable");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("setSimulationVariable",
          AutomationRunner.setVariableAndRun(resolveModel(processJson), address, value, unit), "general");
    } catch (Exception e) {
      return errorJson("Failed to set variable: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Save a process simulation state as a lifecycle snapshot.
   *
   * @param processJson complete process definition as JSON
   * @param stateName name for the snapshot
   * @param stateVersion version string
   * @return JSON string with the serialized state
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a process simulation and save its complete state as a "
      + "JSON lifecycle snapshot. Use for reproducibility, version tracking, "
      + "and comparing design iterations. The returned state can be passed to "
      + "compareSimulationStates to find differences between versions.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Save simulation state", readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false))
  public String saveSimulationState(
      @ToolArg(description = "Complete process definition as JSON string, OR a modelId returned by manageModel(action=''register'') to reuse a registered model without resending it.") String processJson,
      @ToolArg(description = "Name for the state snapshot, " + "e.g. 'Gas Processing Base Case'.") String stateName,
      @ToolArg(description = "Version string, e.g. '1.0.0'.") String stateVersion) {
    String policyBlocked = enforceToolAccess("saveSimulationState");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("saveSimulationState",
          AutomationRunner.saveState(resolveModel(processJson), stateName, stateVersion), "general");
    } catch (Exception e) {
      return errorJson("Failed to save state: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Compare two simulation state snapshots and return differences.
   *
   * @param stateJson1 first state JSON from saveSimulationState
   * @param stateJson2 second state JSON from saveSimulationState
   * @return JSON string with differences between the two states
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Compare two simulation state snapshots and return the differences. "
      + "Shows modified parameters, added/removed equipment, and changed stream conditions. "
      + "Use after saveSimulationState to track design changes between iterations.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Compare simulation states", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String compareSimulationStates(
      @ToolArg(description = "First state JSON (from saveSimulationState 'state' field)") String stateJson1,
      @ToolArg(description = "Second state JSON (from saveSimulationState 'state' field)") String stateJson2) {
    String policyBlocked = enforceToolAccess("compareSimulationStates");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("compareSimulationStates", AutomationRunner.compareStates(stateJson1, stateJson2),
          "general");
    } catch (Exception e) {
      return errorJson("Failed to compare states: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Diagnose a failed automation operation and get suggestions for fixing it. Call this when getSimulationVariable or
   * setSimulationVariable returns an error to get actionable remediation hints including fuzzy name matches and
   * auto-corrections.
   *
   * @param processJson process definition as JSON
   * @param failedAddress the address that failed
   * @param operation the operation that failed
   * @return JSON diagnostic result with suggestions
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Diagnose a failed automation operation and get suggestions for fixing it. "
      + "Call this when getSimulationVariable or setSimulationVariable returns an error. "
      + "Returns fuzzy name matches, auto-corrections, and actionable remediation hints. "
      + "Use this tool to self-correct and retry with the corrected address.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Diagnose automation", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String diagnoseAutomation(
      @ToolArg(description = "Process definition as JSON string, OR a modelId returned by manageModel(action=''register'') to reuse a registered model without resending it") String processJson,
      @ToolArg(description = "The address that failed, e.g. 'HP separator.gasOut.temp'") String failedAddress,
      @ToolArg(description = "The operation that failed: 'get', 'set', or 'list'") String operation) {
    String policyBlocked = enforceToolAccess("diagnoseAutomation");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("diagnoseAutomation",
          AutomationRunner.diagnose(resolveModel(processJson), failedAddress, operation), "general");
    } catch (Exception e) {
      return errorJson("Failed to diagnose: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Get the automation learning report showing operation history, success rates, error patterns, and learned
   * corrections.
   *
   * @param processJson process definition as JSON
   * @return JSON learning report
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Get the automation learning report showing operation history statistics, "
      + "success rates, error patterns, learned auto-corrections, and recommendations. "
      + "Use this after multiple automation operations to understand what went wrong "
      + "and improve future calls.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Get automation learning report", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getAutomationLearningReport(
      @ToolArg(description = "Process definition as JSON string, OR a modelId returned by manageModel(action=''register'') to reuse a registered model without resending it") String processJson) {
    String policyBlocked = enforceToolAccess("getAutomationLearningReport");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("getAutomationLearningReport",
          AutomationRunner.getLearningReport(resolveModel(processJson)), "general");
    } catch (Exception e) {
      return errorJson("Failed to get learning report: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run P&amp;ID-derived operational tag, scenario, and controller-response studies.
   *
   * @param operationalJson JSON specification with action and study inputs
   * @return JSON string with operational study results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run plant-agnostic operational studies from P&ID semantics, plant-data "
      + "tag bindings, NeqSim automation addresses, valve actions, and controller time series. "
      + "Actions: getSchema, validateTagMap, applyFieldData, runScenario, "
      + "runEvidencePackage, evaluateControllerResponse, analyzePipeSections, and "
      + "evaluateOperatingEnvelope. Requests are bounded to 1048576 UTF-8 bytes. Use this for "
      + "questions like what happens if a valve closes, how to bind private historian tags to "
      + "logical model variables, whether a level/pressure controller response is stable, or "
      + "which operating margins are closest to trip. This operates on a local simulation copy "
      + "only, does not write to plant systems, does not establish causality or controller/safety "
      + "adequacy, and requires qualified engineering review.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run operational study", readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false))
  public String runOperationalStudy(
      @ToolArg(description = "JSON with 'action'. For validateTagMap/applyFieldData/runScenario: "
          + "include 'processJson' plus optional 'tagBindings' and 'fieldData'. Scenario actions "
          + "support SET_VARIABLE, SET_VALVE_OPENING (add sizeCvFromBaseCase true for a valve that has a "
          + "given outlet pressure and no Cv), APPLY_FIELD_INPUTS, RUN_STEADY_STATE, and "
          + "RUN_TRANSIENT. For runEvidencePackage, include optional scenarios, evidenceReferences, "
          + "assumptions, and benchmarkToleranceFraction. For controller response: include setPoint, "
          + "timeSeconds, processValue, controllerOutput, outputMin, outputMax, and "
          + "settlingTolerance. For evaluateOperatingEnvelope, include optional designCapacities, "
          + "tagBindings, fieldData, marginHistory, and predictionHorizonSeconds. Use "
          + "action=getSchema for the full input guide.") String operationalJson) {
    String policyBlocked = enforceToolAccess("runOperationalStudy");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runOperationalStudy", OperationalStudyRunner.run(operationalJson), "general");
    } catch (Exception e) {
      return errorJson("Operational study failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }
  // ═══════════════════════════════════════════════════════════════════════════
  // Quick engineering calculation tools (no process flowsheet required)
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Calculate a property table by sweeping temperature or pressure.
   *
   * @param components fluid composition as JSON
   * @param sweep sweep variable (temperature or pressure)
   * @param sweepFrom start value
   * @param sweepFromUnit unit for start value
   * @param sweepTo end value
   * @param sweepToUnit unit for end value
   * @param fixedValue the fixed condition value
   * @param fixedUnit the fixed condition unit
   * @param points number of data points
   * @param eos equation of state
   * @param viscosityModel optional phase viscosity model
   * @param conductivityModel optional phase thermal conductivity model
   * @return JSON property table
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Calculate a table of thermodynamic properties by sweeping temperature "
      + "or pressure over a range. Returns density, viscosity, Cp, Z-factor, enthalpy, "
      + "and more at each point. This is the 'quick engineering answer' tool — no process "
      + "flowsheet needed. Includes provenance metadata for trust assessment.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Get property table", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getPropertyTable(
      @ToolArg(description = "Fluid composition as JSON object mapping component names "
          + "to mole fractions, e.g. {\"methane\": 0.85, \"ethane\": 0.10}") String components,
      @ToolArg(description = "Variable to sweep: 'temperature' (vary T at fixed P) "
          + "or 'pressure' (vary P at fixed T)") String sweep,
      @ToolArg(description = "Start of sweep range (number)") double sweepFrom,
      @ToolArg(description = "Unit for start value: C, K, F (temperature) "
          + "or bara, barg, Pa, kPa, MPa, psi (pressure)") String sweepFromUnit,
      @ToolArg(description = "End of sweep range (number)") double sweepTo,
      @ToolArg(description = "Unit for end value (same type as sweepFromUnit)") String sweepToUnit,
      @ToolArg(description = "Fixed condition value: pressure if sweeping temperature, "
          + "or temperature if sweeping pressure") double fixedValue,
      @ToolArg(description = "Unit for fixed condition: bara/barg/Pa/kPa/MPa/psi "
          + "(if fixed pressure) or C/K/F (if fixed temperature)") String fixedUnit,
      @ToolArg(description = "Number of data points (2-200, default 20)") int points,
      @ToolArg(description = "Equation of state: SRK, PR, CPA, GERG2008, " + "PCSAFT, UMRPRU") String eos,
      @ToolArg(required = false, description = "Case-sensitive viscosity model: PFCT, PFCT-Heavy-Oil, LBC, friction theory, Muzny, Muzny_mod or CO2Model. Omit to retain the phase default.") String viscosityModel,
      @ToolArg(required = false, description = "Case-sensitive conductivity model: PFCT, Chung, Chung-dense, friction theory, CO2Model, WaterModel or H2Model. Omit to retain the phase default.") String conductivityModel) {
    String policyBlocked = enforceToolAccess("getPropertyTable");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      com.google.gson.JsonObject json = new com.google.gson.JsonObject();
      json.add("components", com.google.gson.JsonParser.parseString(components));
      json.addProperty("model", eos);
      json.addProperty("sweep", sweep);

      com.google.gson.JsonObject from = new com.google.gson.JsonObject();
      from.addProperty("value", sweepFrom);
      from.addProperty("unit", sweepFromUnit);
      json.add("sweepFrom", from);

      com.google.gson.JsonObject to = new com.google.gson.JsonObject();
      to.addProperty("value", sweepTo);
      to.addProperty("unit", sweepToUnit);
      json.add("sweepTo", to);

      json.addProperty("points", points);

      if ("temperature".equalsIgnoreCase(sweep)) {
        com.google.gson.JsonObject fixedP = new com.google.gson.JsonObject();
        fixedP.addProperty("value", fixedValue);
        fixedP.addProperty("unit", fixedUnit);
        json.add("fixedPressure", fixedP);
      } else {
        com.google.gson.JsonObject fixedT = new com.google.gson.JsonObject();
        fixedT.addProperty("value", fixedValue);
        fixedT.addProperty("unit", fixedUnit);
        json.add("fixedTemperature", fixedT);
      }

      if (viscosityModel != null) {
        json.addProperty("viscosityModel", viscosityModel);
      }
      if (conductivityModel != null) {
        json.addProperty("conductivityModel", conductivityModel);
      }

      return standardizeResponse("getPropertyTable", PropertyTableRunner.run(json.toString()), "general");
    } catch (Exception e) {
      return errorJson("Property table calculation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Gets a property table with default transport methods.
   *
   * @param components fluid composition as JSON
   * @param sweep sweep variable
   * @param sweepFrom start value
   * @param sweepFromUnit start unit
   * @param sweepTo end value
   * @param sweepToUnit end unit
   * @param fixedValue fixed condition value
   * @param fixedUnit fixed condition unit
   * @param points number of points
   * @param eos equation of state
   * @return JSON property table
   */
  public String getPropertyTable(String components, String sweep, double sweepFrom, String sweepFromUnit,
      double sweepTo, String sweepToUnit, double fixedValue, String fixedUnit, int points, String eos) {
    return getPropertyTable(components, sweep, sweepFrom, sweepFromUnit, sweepTo, sweepToUnit, fixedValue, fixedUnit,
        points, eos, null, null);
  }

  /**
   * Calculate the PT phase envelope for a fluid mixture.
   *
   * @param components fluid composition as JSON
   * @param eos equation of state
   * @return JSON with phase envelope data
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Calculate the PT phase envelope (bubble/dew point curves) for a "
      + "fluid mixture. Returns pressure-temperature points along the phase boundary, "
      + "plus cricondenbar and cricondentherm if available. Essential for flow assurance "
      + "and pipeline design. Includes provenance metadata.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Get phase envelope", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getPhaseEnvelope(
      @ToolArg(description = "Fluid composition as JSON object mapping component names "
          + "to mole fractions, e.g. {\"methane\": 0.85, \"ethane\": 0.10}") String components,
      @ToolArg(description = "Equation of state: SRK, PR, CPA, GERG2008, " + "PCSAFT, UMRPRU") String eos) {
    String policyBlocked = enforceToolAccess("getPhaseEnvelope");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      com.google.gson.JsonObject json = new com.google.gson.JsonObject();
      json.add("components", com.google.gson.JsonParser.parseString(components));
      json.addProperty("model", eos);
      return standardizeResponse("getPhaseEnvelope", PhaseEnvelopeRunner.run(json.toString()), "general");
    } catch (Exception e) {
      return errorJson("Phase envelope calculation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Discover NeqSim capabilities, supported models, equipment types, and calculation modes.
   *
   * @return JSON capabilities manifest
   */
  @Tool(description = "Discover what NeqSim can calculate. Returns a structured manifest "
      + "of supported thermodynamic models, flash types, equipment types, engineering "
      + "domains, and calculation modes. Call this first to understand available "
      + "capabilities before deciding which tool to use. Also describes the trust "
      + "model and provenance metadata included in every response, schema-backed "
      + "tool descriptors, setup templates, process JSON contracts, validation "
      + "coverage, and response-contract coverage.", annotations = @Tool.Annotations(title = "Get capabilities", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getCapabilities() {
    String policyBlocked = enforceToolAccess("getCapabilities");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("getCapabilities", CapabilitiesRunner.getCapabilities(), "general");
    } catch (Exception e) {
      return errorJson("Failed to get capabilities: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run a batch of flash calculations in a single call.
   *
   * @param components base fluid composition as JSON
   * @param eos equation of state
   * @param flashType flash type for all cases (can be overridden per case)
   * @param cases JSON array of case specifications
   * @return JSON string with batch results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run multiple flash calculations in a single call for sensitivity "
      + "studies and parameter sweeps. Define a base fluid, then provide an array of cases "
      + "each varying temperature, pressure, or composition. Much more efficient than "
      + "calling runFlash repeatedly. Returns per-case results with a summary. "
      + "Max 500 cases per batch, but the default 307200-byte reply limit is reached earlier: "
      + "about 20 to 55 TP flashes fit, fewer with more components. Then status is partial, results holds "
      + "the first cases, and truncation.omitted names the dropped case indices to send again in "
      + "smaller batches.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run batch", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runBatch(
      @ToolArg(description = "Base fluid composition as JSON object mapping component names "
          + "to mole fractions, e.g. {\"methane\": 0.85, \"ethane\": 0.10}. "
          + "Individual cases can override components.") String components,
      @ToolArg(description = "Equation of state: SRK, PR, CPA, GERG2008, " + "PCSAFT, UMRPRU") String eos,
      @ToolArg(description = "Flash type for all cases (unless overridden per case): "
          + "TP, PH, PS, TV, dewPointT, dewPointP, bubblePointT, bubblePointP, " + "hydrateTP") String flashType,
      @ToolArg(description = "JSON array of case objects. Each case can have: "
          + "'temperature' (e.g. {\"value\": 25.0, \"unit\": \"C\"}), "
          + "'pressure' (e.g. {\"value\": 50.0, \"unit\": \"bara\"}), "
          + "'components' (override), 'flashType' (override). "
          + "Example: [{\"temperature\": {\"value\": 0, \"unit\": \"C\"}, "
          + "\"pressure\": {\"value\": 50, \"unit\": \"bara\"}}, "
          + "{\"temperature\": {\"value\": 25, \"unit\": \"C\"}, "
          + "\"pressure\": {\"value\": 50, \"unit\": \"bara\"}}]") String cases) {
    String policyBlocked = enforceToolAccess("runBatch");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      com.google.gson.JsonObject json = new com.google.gson.JsonObject();
      json.add("components", com.google.gson.JsonParser.parseString(components));
      json.addProperty("model", eos);
      json.addProperty("flashType", flashType);
      json.add("cases", com.google.gson.JsonParser.parseString(cases));
      return standardizeResponse("runBatch", BatchRunner.run(json.toString()), "general");
    } catch (Exception e) {
      return errorJson("Batch calculation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  private static String errorJson(String message) {
    String toolName = currentToolName();
    JsonObject error = new JsonObject();
    error.addProperty("apiVersion", ApiEnvelope.API_VERSION);
    error.addProperty("status", "error");
    error.addProperty("tool", toolName);
    error.addProperty("message", message);
    error.add("data", new JsonObject());
    error.add("validation", ApiEnvelope.validationStatus(false, "server", message));
    error.add("qualityGate", ApiEnvelope.qualityGate("failed", message, true));
    error.add("warnings", new JsonArray());
    return GSON_PRETTY.toJson(error);
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // UniSim cooperation tools — cross-validation and parametric studies
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Cross-validate a process model across multiple thermodynamic models.
   *
   * @param crossValidationJson JSON specification with baseProcess, models, and compareVariables
   * @return JSON with per-model results, deviations, and risk flags
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Cross-validate a process model by running it under multiple equations "
      + "of state (e.g. SRK, PR, CPA, GERG2008) and comparing key output variables. "
      + "Quantifies model-selection risk for UniSim-to-NeqSim conversions or any design "
      + "where EoS choice matters. Returns per-model values, spread, tolerance flags, "
      + "and an overall risk assessment with recommendations.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Cross-validate models", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String crossValidateModels(
      @ToolArg(description = "JSON specification with: 'baseProcess' (standard process JSON), "
          + "'models' (array of EoS names, e.g. [\"SRK\",\"PR\",\"CPA\",\"GERG2008\"]), "
          + "'compareVariables' (array of {address, unit} to track across models), and "
          + "optional 'tolerances' ({\"temperature\": 2.0, \"density\": 5.0, \"default\": 10.0}: "
          + "temperature in K, others in percent). Each model gets its own mixing rule, unless "
          + "'mixingRules' ({\"CPA\": \"10\"}) gives one. Not for fluids from E300 files, where the file "
          + "decides the model.") String crossValidationJson) {
    String policyBlocked = enforceToolAccess("crossValidateModels");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("crossValidateModels", CrossValidationRunner.crossValidate(crossValidationJson),
          "general");
    } catch (Exception e) {
      return errorJson("Cross-validation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run a parametric study sweeping input variables and recording outputs.
   *
   * @param studyJson JSON specification with baseProcess, sweeps, and outputs
   * @return JSON with all case results and summary statistics
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a parametric study by sweeping one or more input variables and "
      + "recording output variables for each case. Supports full-factorial (all combinations) "
      + "and one-at-a-time (vary one while others at midpoint) modes. Ideal for license-free "
      + "optimization of models converted from UniSim — run hundreds of cases without "
      + "commercial license constraints. Max 5000 cases per study.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run parametric study", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runParametricStudy(
      @ToolArg(description = "JSON specification with: 'baseProcess' (standard process JSON), "
          + "'sweeps' (array of sweep definitions with 'address', 'unit', and either "
          + "'values' array or 'from'/'to'/'steps' range), 'outputs' (array of {address, unit} "
          + "to extract from each case, e.g. 'Compressor.power' or 'Compressor.outletTemperature'; listUnitVariables "
          + "gives the names, and an unknown one gives a warning; a unit of another quantity, such as bar for a power, "
          + "gives an error), and optional 'mode' ('one_at_a_time' or "
          + "'full_factorial', default one_at_a_time). For capacity studies set baseProcess.autoSizing.enabled=true: "
          + "equipment is sized at the base case, held through the sweep, and each case reports utilization and the "
          + "bottleneck. Optional 'includeUtilization' reports the same for supplied dimensions.") String studyJson) {
    String policyBlocked = enforceToolAccess("runParametricStudy");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runParametricStudy", ParametricStudyRunner.run(studyJson), "general");
    } catch (Exception e) {
      return errorJson("Parametric study failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // PVT laboratory simulation tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Run a PVT laboratory experiment simulation.
   *
   * @param pvtJson JSON specification with fluid, experiment type, and conditions
   * @return JSON with PVT experiment results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a PVT laboratory experiment simulation on a fluid. "
      + "Supports: CME (constant mass expansion), CVD (constant volume depletion), "
      + "differentialLiberation, saturationPressure, saturationTemperature, "
      + "separatorTest, swellingTest, GOR (gas-oil ratio), and viscosity measurements. "
      + "Requires fluid composition, experiment type, and conditions.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run PVT", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runPVT(@ToolArg(description = "JSON specification with 'components' (composition map) "
      + "or 'e300' (inline deck from characterizeFluid, with no components, model or mixingRule overrides), "
      + "optional 'model' (SRK/PR/CPA) for a component map, 'temperature_C' and 'pressure_bara' for the reservoir "
      + "conditions, 'experiment' (CME, CVD, differentialLiberation, saturationPressure, "
      + "saturationTemperature, separatorTest, swellingTest, GOR, viscosity), and "
      + "'experimentConfig' with experiment-specific parameters like 'pressures_bara' "
      + "array, separator stages, or injection gas composition.") String pvtJson) {
    String policyBlocked = enforceToolAccess("runPVT");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runPVT",
          withAutoValidation(InputFieldCheck.addWarnings("run_pvt", pvtJson, PVTRunner.run(pvtJson)), "general"),
          "general");
    } catch (Exception e) {
      return errorJson("PVT simulation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Flow assurance tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Run a flow assurance analysis on a fluid.
   *
   * @param flowAssuranceJson JSON specification with fluid and analysis type
   * @return JSON with flow assurance analysis results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a flow assurance analysis on a fluid mixture. "
      + "Supports: hydrateRiskMap (hydrate onset and margin at each station), "
      + "hydrateDose (free-water CPA), waxAppearance (WAT), asphalteneStability (De Boer and SARA screening), "
      + "CO2Corrosion (corrosion rate), scalePrediction, erosion, "
      + "pipelineCooldown (temperature profile during shutdown), "
      + "shutInRestart (transient shut-in and restart of a pipe, with wax and hydrate crossings), "
      + "waterPhaseBoundaries (temperatures where liquid water, ice and hydrate form), demulsifierDoseOptimization and "
      + "emulsionViscosity calculation. Essential for pipeline design and operation.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run flow assurance", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runFlowAssurance(@ToolArg(description = "JSON specification with: 'components' (composition map), "
      + "'model' (SRK/PR/CPA; ECPA for hydrateRiskMap with explicit charge-balanced ions), "
      + "'temperature_C', 'pressure_bara', "
      + "'analysis' (hydrateRiskMap, hydrateDose, waxAppearance, asphalteneStability, CO2Corrosion, "
      + "scalePrediction, erosion, pipelineCooldown, shutInRestart, emulsionViscosity, "
      + "demulsifierDoseOptimization, waterPhaseBoundaries). For hydrateRiskMap use a single pressure_bara and temperature_C "
      + "or ordered profilePoints with km, pressure_bara and temperature_C. Include water and any "
      + "inhibitor in components on the same mole basis. Do not use analysisConfig for this map. "
      + "Verify the returned feed, model and mixingRule before comparing margins. "
      + "For hydrateDose supply inhibitor (MEG, methanol or ethanol), waterBasis=freeWater, pressure_bara, "
      + "temperature_C, requiredMargin_C, waterKgPerHour (total feed water) and maxKgPerKgWater "
      + "(total pure inhibitor, initial plus added, greater than 0 and at most 2 kg/kg total water). "
      + "Include wet feed and any existing selected inhibitor in components. The reported injection is additional "
      + "pure inhibitor; aqueous concentration and partition are total inhibitor. "
      + "If the margin is not met at that limit, the error DOSE_LIMIT_TOO_LOW gives the temperature reached and the "
      + "shortfall_C in partialData. "
      + "For waxAppearance, temperatureRange is an object with startC, endC and optional stepC. "
      + "A range without a bracket can return partial results with waxOnsetStatus and boundary wax fractions. "
      + "CO2Corrosion needs flowVelocity_m_s, erosion needs mixtureVelocity_m_s, and asphalteneStability needs SARA "
      + "or the oil with temperature_C and pressure_bara of the reservoir; "
      + "deBoerBasis shows the numbers used. For pipelineCooldown supply internalDiameter_m, wallThickness_m, "
      + "insulationThickness_m, overallUValue_W_m2K (or insulationConductivity_W_mK with thickness), "
      + "ambientTemperature_C and optional targetTemperature_C at the top level or in thermal-only analysisConfig; "
      + "Aliases overallUValue_Wm2K, wallThickness_mm and insulationThickness_mm are accepted; duplicates and unknown thermal fields are refused. "
      + "The model is a lumped screening curve; use a resolved model if its time constant is below five minutes. "
      + "For shutInRestart supply components, temperature_C and pressure_bara of the inlet, flow_kg_s, length_m, "
      + "internalDiameter_m, sections (3 to 100), ambientTemperature_C, overallUValue_W_m2K, shutIn_s, restart_s, "
      + "restart_kg_s, restartPressure_bara, sample_s and wax_C at the top level, not in a pipe object. Optional are "
      + "hydrate_C (without it the hydrate temperature is calculated at each section), depressurizeTo_bara, "
      + "wallThickness_m, wallDensity_kg_m3 and wallHeatCapacity_J_kgK. All missing fields are named in one error. "
      + "For waterPhaseBoundaries supply components with water and pressure_bara, and optionally tbpFractions and "
      + "plusFraction; the model is CPA with mixing rule 10. "
      + "Assumed input is listed in warnings.") String flowAssuranceJson) {
    String policyBlocked = enforceToolAccess("runFlowAssurance");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runFlowAssurance",
          withAutoValidation(InputFieldCheck.addWarnings("run_flow_assurance", flowAssuranceJson,
              FlowAssuranceRunner.run(flowAssuranceJson)), "pipeline"),
          "general");
    } catch (Exception e) {
      return errorJson("Flow assurance analysis failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run an open standards-traceable chemistry / integrity analysis.
   *
   * @param chemistryJson JSON specification with analysis type and parameters
   * @return JSON with chemistry analysis results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run an open, standards-traceable chemistry/integrity analysis. "
      + "Supports: electrolyteScale (Davies activity-coefficient saturation indices for "
      + "CaCO3/BaSO4/CaSO4/SrSO4), mechanisticCorrosion (NORSOK M-506 + Nesic mass-transfer "
      + "+ Langmuir inhibitor), langmuirInhibitor (adsorption isotherm and dose-for-efficiency), "
      + "packedBedScavenger (1D plug-flow H2S scavenger breakthrough curve), "
      + "multiMineralScale (all scale minerals of a produced water, from mg/L), "
      + "electrolyteScaleEquilibrium and electrolyteMultiScaleEquilibrium (scale from mg/L or mol: sulfate "
      + "minerals in a water with Na, K, Ca, Mg, Ba, Sr, Cl, SO4 and HCO3, or calcite, gypsum and anhydrite in a "
      + "water without Ba and Sr), pitzerQualification, and amineCO2Solubility (CO2 pressure or loading of MEA, DEA "
      + "and MDEA solvents; for CO2 removal and reboiler duty use runProcess with SimpleAmineAbsorber and "
      + "SimpleAmineRegenerator). "
      + "Designed for chemical-integrity digital twins and inhibitor selection.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run chemistry", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runChemistry(@ToolArg(description = "JSON specification with 'analysis' field "
      + "(one of: electrolyteScale, multiMineralScale, electrolyteScaleEquilibrium, "
      + "electrolyteMultiScaleEquilibrium, pitzerQualification, mechanisticCorrosion, langmuirInhibitor, "
      + "packedBedScavenger, amineCO2Solubility). The four scale analyses take the same water in mg/L, such as "
      + "na_mgL and cl_mgL, with "
      + "temperature_C and pressure_bara; electrolyteScaleEquilibrium also needs 'mineral'. getSchema for "
      + "run_chemistry names the analyses that read each field.") String chemistryJson) {
    String policyBlocked = enforceToolAccess("runChemistry");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runChemistry",
          InputFieldCheck.addWarnings("run_chemistry", chemistryJson, ChemistryRunner.run(chemistryJson)), "general");
    } catch (Exception e) {
      return errorJson("Chemistry analysis failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run a process-wide materials, degradation, and integrity review.
   *
   * @param materialsReviewJson JSON specification with optional process JSON and material register
   * @return JSON with materials review recommendations and integrity findings
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a process-wide materials selection, corrosion/degradation, "
      + "and integrity lifetime review. Consumes optional runProcess-style processJson plus "
      + "materialsRegister/items or normalized stidData from technical databases. Evaluates "
      + "CO2 corrosion, sour service, chloride SCC, oxygen corrosion, dense CO2, hydrogen "
      + "service, ammonia compatibility, CUI, erosion-corrosion, MIC, galvanic corrosion, "
      + "fatigue/vibration, remaining life, and material recommendations.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run materials review", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runMaterialsReview(
      @ToolArg(description = "JSON with optional 'processJson' (same format as runProcess), "
          + "'materialsRegister' or 'items' array, optional 'stidData' normalized extract, "
          + "and optional 'projectName' and 'designLifeYears'. In each item service, give temperature_C, "
          + "total pressure_bara or pressure_barg, and hydrogen_partial_pressure_bara or hydrogen_mole_fraction "
          + "(also h2_mole_fraction). Redundant hydrogen inputs must agree; unknown service keys warn. "
          + "Hydrogen material selection is screening, not certification.") String materialsReviewJson) {
    String policyBlocked = enforceToolAccess("runMaterialsReview");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runMaterialsReview",
          withAutoValidation(MaterialsReviewRunner.run(materialsReviewJson), "general"), "general");
    } catch (Exception e) {
      return errorJson("Materials review failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run a NORSOK S-001 open-drain review from normalized STID and optional tagreader evidence.
   *
   * @param openDrainReviewJson JSON specification with open-drain areas or normalized STID data
   * @return JSON with open-drain review findings and provenance
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run an open-drain review against NORSOK S-001 Clause 9. "
      + "Consumes normalized STID/P&ID evidence such as openDrainAreas, drainAreas, "
      + "drainSystems, helideckDrains, temporaryStorageAreas, or stidData. Optional "
      + "tagreader/historian evidence can document observed sump levels, backpressure, "
      + "backflow events, pump status, and valve status, but the Java tool does not connect "
      + "directly to STID or tagreader.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run open drain review", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runOpenDrainReview(@ToolArg(description = "JSON with 'items', 'openDrainAreas', "
      + "'drainAreas', or 'stidData'. Key fields include areaId, areaType, drainSystemType, "
      + "standards, drainageCapacityKgPerS, fireWaterCapacityKgPerS, liquidLeakRateKgPerS, "
      + "backflowPrevented, closedOpenDrainInteractionPrevented, hazardous/non-hazardous "
      + "segregation, seal/vent evidence, and optional tagreader evidence.") String openDrainReviewJson) {
    String policyBlocked = enforceToolAccess("runOpenDrainReview");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runOpenDrainReview",
          withAutoValidation(OpenDrainReviewRunner.run(openDrainReviewJson), "general"), "general");
    } catch (Exception e) {
      return errorJson("Open-drain review failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run a NORSOK S-001 Clause 10 process safety system review.
   *
   * @param clause10ReviewJson JSON specification with normalized C&amp;E, SRS, PSV, STID/P&amp;ID, instrument, and
   * tagreader evidence
   * @return JSON with Clause 10 review findings and provenance
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a NORSOK S-001 Clause 10 process safety system review. "
      + "Consumes normalized C&E, SRS, PSV list, STID/P&ID, instrument-data, and tagreader "
      + "evidence for PSD valves, PSVs, alarms/actions, response time, logic solver, "
      + "instrumented secondary pressure protection, utilities, PSD principles, and survivability. "
      + "Optional safetySystemPerformanceInput, operationalStudyInput, and dynamicSimulationInput "
      + "are embedded as calculated and transient simulation evidence.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run NORSOK S-001 Clause 10 review", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runNorsokS001Clause10Review(
      @ToolArg(description = "JSON with 'items', 'processSafetyFunctions', 'stidData', or "
          + "'tagreaderData'. Key fields include functionId, functionType, equipmentTag, "
          + "sourceReferences, design/response/logic/utility/survivability booleans, "
          + "PSV capacity fields, secondary pressure protection pressures/frequencies, and "
          + "instrument data such as bypassActive, overrideActive, proofTestOverdue, or "
          + "tripDemandFailures.") String clause10ReviewJson) {
    String policyBlocked = enforceToolAccess("runNorsokS001Clause10Review");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runNorsokS001Clause10Review",
          withAutoValidation(NorsokS001Clause10ReviewRunner.run(clause10ReviewJson), "general"), "general");
    } catch (Exception e) {
      return errorJson("NORSOK S-001 Clause 10 review failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Gas/oil quality standards tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Calculate gas or oil quality per industry standards.
   *
   * @param standardJson JSON specification with fluid and standard to apply
   * @return JSON with standard calculation results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Calculate gas or oil properties per industry standards. "
      + "Supports 22 standards: ISO 6976 (calorific value, Wobbe index), "
      + "ISO 12213 (compressibility), ISO 13443 (volume conversion), ISO 18453 (water dew point), "
      + "ISO 14687 (hydrogen fuel), ISO 15112 (energy determination), "
      + "ISO 6578 (LNG custody), AGA 3 (flow measurement), AGA 7 (ultrasonic), "
      + "GPA 2145/2172 (physical constants), EN 16723/16726 (gas quality), "
      + "ASTM D86/D445/D2500/D4052/D4294/D6377/D97/BSW (oil testing). "
      + "Essential for custody transfer and sales gas specification compliance.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Calculate standard", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String calculateStandard(@ToolArg(description = "JSON specification with: 'components' (composition map), "
      + "'model' (SRK/PR), 'temperature_C', 'pressure_bara', and "
      + "'standard' (ISO6976, ISO12213, AGA3, ASTM_D86, etc.). "
      + "'standardConfig' has the options. AGA3 needs orificeDiameter_mm, pipeDiameter_mm and "
      + "differentialPressure_mbar, AGA7 needs pipeDiameter_mm and velocity_m_s, and ISO15112 needs "
      + "volumeFlowRate_Sm3_h. Unknown options are refused.") String standardJson) {
    String policyBlocked = enforceToolAccess("calculateStandard");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("calculateStandard",
          withAutoValidation(
              InputFieldCheck.addWarnings("calculate_standard", standardJson, StandardsRunner.run(standardJson)),
              "general"),
          "general");
    } catch (Exception e) {
      return errorJson("Standard calculation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Pipeline flow simulation tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Simulate multiphase pipeline flow using Beggs and Brill or the finite-volume two-fluid solver.
   *
   * @param pipelineJson JSON specification with fluid, pipe geometry, and flow conditions
   * @return JSON with pressure drop, temperature profile, and flow regime
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Simulate multiphase pipeline flow using Beggs & Brill (default) or the "
      + "finite-volume two-fluid solver. Calculates pressure, temperature, liquid holdup, flow regime, "
      + "phase velocities, inventory, erosion margin, and flow-assurance/slug indicators. Both solvers accept "
      + "a uniform heat-transfer coefficient and surface temperature and return a profile along the pipe. "
      + "Without a coefficient Beggs & Brill is isothermal and two-fluid is adiabatic; data.thermal states the "
      + "model used. Only the two-fluid solver accepts nonuniform length, elevation, heat-transfer, and "
      + "ambient-temperature profiles. With 'transient' it also runs a rate change over time (ramp-up, turndown) and "
      + "returns time series of outlet flow, inlet pressure and liquid inventory. With 'severeSlugging' it finds out if a "
      + "flowline and riser cycle by severe slugging, and returns period, pressure swing and liquid surge. "
      + "Settings that the solver ignores are named in 'warnings'.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run pipeline", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runPipeline(@ToolArg(description = "JSON specification with: 'components' (composition map), "
      + "'model' (SRK/PR), 'temperature_C', 'pressure_bara', "
      + "'flowRate' ({value, unit}), optional 'solver' (beggsBrill/twoFluid), "
      + "optional 'detailLevel' (FULL/SUMMARY/MINIMUM/HIDE), and 'pipe' ({diameter_m, length_m, "
      + "elevation_m, elevationProfile_m or cellFaceElevationProfile_m, roughness_m, "
      + "numberOfIncrements or sectionLengths_m, "
      + "heatTransferCoefficient_W_m2K and surfaceTemperature_C/K (both solvers), or "
      + "heatTransferProfile_W_m2K and surfaceTemperatureProfile_C/K (twoFluid only)}), "
      + "optional 'transient' (twoFluid only: {duration_s, timeStep_s, sampleInterval_s, outletPressure_bara, "
      + "boundarySchedule: [{time_s, massFlow_kg_h}, ...]}), "
      + "optional 'severeSlugging' (twoFluid only: {upstreamGasVolume_m3, outletPressure_bara, duration_s, warmUp_s, "
      + "sampleInterval_s, profileInterval_s}).") String pipelineJson) {
    String policyBlocked = enforceToolAccess("runPipeline");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runPipeline",
          withAutoValidation(
              InputFieldCheck.addWarnings("run_pipeline", pipelineJson, PipelineRunner.run(pipelineJson)), "pipeline"),
          "general");
    } catch (Exception e) {
      return errorJson("Pipeline simulation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run a water-hammer or liquid-hammer transient screening study.
   *
   * @param waterHammerJson JSON specification with fluid, pipe or STID route, tag data, and events
   * @return JSON with surge metrics, pressure envelopes, time series, warnings, and evidence
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a water-hammer / liquid-hammer screening study for fast valve closure, "
      + "pump trip, or check-valve slam scenarios. Accepts NeqSim fluid composition, pipe geometry, "
      + "STID/E3D route segments, tagreader field data, design pressure, and valve event schedule. "
      + "Returns wave speed, Joukowsky estimate, pressure envelopes, peak/minimum pressure, "
      + "design-pressure margin, sampled time series, source references, and screening limitations.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run water hammer", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runWaterHammer(@ToolArg(description = "JSON specification with: 'components' or 'composition', 'model' "
      + "(SRK/PR), 'temperature_C', 'pressure_bara', 'flowRate' ({value, unit}), "
      + "'pipe' ({length_m, diameter_m, wallThickness_m, roughness_m, elevation_m}), "
      + "optional 'stidRoute' ({segments:[...]}), 'fieldData' tagreader overrides, "
      + "'eventSchedule' valve events, 'simulationTime_s', 'timeStep_s', and "
      + "'designPressure_bara'.") String waterHammerJson) {
    String policyBlocked = enforceToolAccess("runWaterHammer");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runWaterHammer",
          withAutoValidation(
              InputFieldCheck.addWarnings("run_water_hammer", waterHammerJson, WaterHammerRunner.run(waterHammerJson)),
              "pipeline"),
          "general");
    } catch (Exception e) {
      return errorJson("Water-hammer study failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Reservoir simulation tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Simulate a reservoir using material balance (tank model).
   *
   * @param reservoirJson JSON specification with fluid, reservoir volumes, and producers
   * @return JSON with reservoir pressure decline and production data
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Simulate a reservoir using material balance (tank model). "
      + "Creates a SimpleReservoir with gas/oil/water volumes, adds producer and "
      + "injector wells, and optionally runs transient depletion over multiple years. "
      + "Returns reservoir pressure, volumes in place, and cumulative production. "
      + "Ideal for resource estimation and production forecasting.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run reservoir", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runReservoir(
      @ToolArg(description = "Use action=subsea for SURF screening, productionForecast for annual targets. For METRIC live oil use action=exportReservoirCoupling with components, "
          + "reservoirTemperature_C, pressures_bara, waterPvt and optional producer and injector controls. "
          + "For VFPINJ use action=vfp and wellType=waterInjector. For VFPPROD use action=vfp with gasComposition, optional liquidComposition, "
          + "wellType, survey and axes. For material balance use JSON with: 'components' (composition map), "
          + "'model' (SRK, PR or CPA), 'reservoirTemperature_C', 'reservoirPressure_bara', "
          + "'gasInPlace_GSm3' or 'oilInPlace_MSm3' (volume in place at standard conditions), "
          + "or 'gasVolume_m3', 'oilVolume_m3', 'waterVolume_m3', "
          + "volumes in reservoir m3 for phases that the fluid has at the start (a volume for another phase is not used and gives a warning), "
          + "types gas (default), oil, water, waterInjector or gasInjector, "
          + "'producers' (array of {name, type, flowRate: {value, unit}}, with composition for a gasInjector), "
          + "'volumeBasis' (optional, corrected or eos), "
          + "'simulationYears' or 'timeSteps' (optional), 'timeStepDays' (optional), 'lowPressureLimit_bara' (optional, all wells "
          + "stop below this reservoir pressure, default 50).") String reservoirJson) {
    String policyBlocked = enforceToolAccess("runReservoir");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runReservoir",
          InputFieldCheck.addWarnings("run_reservoir", reservoirJson, ReservoirRunner.run(reservoirJson)), "general");
    } catch (Exception e) {
      return errorJson("Reservoir simulation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Field development economics tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Run field development economics (NPV, IRR, cash flow analysis).
   *
   * @param economicsJson JSON specification with CAPEX, OPEX, production, prices, and fiscal regime
   * @return JSON with NPV, IRR, payback, and annual cash flows
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run field development economics analysis. Calculates NPV, IRR, "
      + "payback period, and annual cash flows with detailed tax breakdown. "
      + "Supports multiple fiscal regimes: Norwegian NCS (78% marginal rate with "
      + "uplift/depreciation), UK (40% ring-fence + 35% supplementary), Brazil, "
      + "US-GOM. Also generates production profiles with exponential/hyperbolic/"
      + "harmonic decline curves. Two modes: 'cashflow' (full NPV/IRR) or "
      + "'productionProfile' (decline curve generation).", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run field economics", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runFieldEconomics(
      @ToolArg(description = "JSON specification with 'mode' ('cashflow' or 'productionProfile'). "
          + "For cashflow: 'country' (NO/UK/BR/US-GOM), 'capex' ({totalMusd, year} or "
          + "{schedule: {year: musd}}), 'opex' ({percentOfCapex, fixedPerYearMusd, variablePerBoe}), "
          + "'oilPrice_usdPerBbl', 'gasPrice_usdPerSm3', 'production' ({oil: {year: bbl}, "
          + "gas: {year: sm3}}), 'discountRate'. For productionProfile: 'declineType' "
          + "(EXPONENTIAL/HYPERBOLIC/HARMONIC), 'initialRate_bblPerDay', 'annualDeclineRate', "
          + "'startYear', 'totalYears', 'plateauYears' (optional).") String economicsJson) {
    String policyBlocked = enforceToolAccess("runFieldEconomics");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runFieldEconomics",
          InputFieldCheck.addWarnings("run_field_economics", economicsJson, FieldDevelopmentRunner.run(economicsJson)),
          "general");
    } catch (Exception e) {
      return errorJson("Field economics calculation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Dynamic simulation tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Run a dynamic (transient) process simulation with controllers.
   *
   * @param dynamicJson JSON specification with process, duration, and optional tuning
   * @return JSON with time-series results from all transmitters
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a dynamic (transient) process simulation. Takes a standard "
      + "process JSON or registered model handle, automatically instruments it with PID "
      + "controllers and measurement devices (pressure, level, temperature, flow transmitters), "
      + "then runs a transient simulation for the specified duration. "
      + "Returns time-series data from all transmitters. Use for startup/shutdown "
      + "analysis, controller tuning, and dynamic response studies.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run dynamic", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runDynamic(@ToolArg(description = "JSON specification with: 'processJson' (standard process "
      + "definition or a modelId returned by manageModel), 'duration_seconds' "
      + "(simulation length), 'timeStep_seconds' (step size, default 1.0), and optional "
      + "'tuning' ({pressure: {kp, ti}, level: {kp, ti}, flow: {kp, ti}, temperature: {kp, ti}}), "
      + "'boundarySchedule' (feed disturbance, one object with lists of equal length: {stream: 'feed', "
      + "time_seconds: [0, 120], massFlow_kg_h: [60000, 30000]} and/or pressure_bara; a list of points is also read), "
      + "'events' (list of valve commands: [{time_seconds: 30, unit: 'XV', action: 'close'}, {time_seconds: 20, "
      + "unit: 'PCV', property: 'percentValveOpening', value: 0, rampSeconds: 5}]), 'initialLevels' for three-phase "
      + "separators ([{separator: 'V-101', oilLevel_m: 1.2, interfaceLevel_m: 0.6}]) and 'dynamicPreparation' "
      + "({autoSize, proposeControls, ...}). Put controlPhilosophy (loops, alarms, trips, pressureProtection) and "
      + "highPressureTrip inside processJson. "
      + "antiSurgeSystems (as in runProcess) controls the recycle valves during the run; use a step of about 0.25 s "
      + "and read data.antiSurgeSystems.loops. A field that is not read gives a warning.") String dynamicJson) {
    String policyBlocked = enforceToolAccess("runDynamic");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runDynamic", DynamicRunner.run(dynamicJson), "general");
    } catch (Exception e) {
      return errorJson("Dynamic simulation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Bioprocessing tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Run a bioprocess reactor simulation.
   *
   * @param bioprocessJson JSON specification with reactor type and parameters
   * @return JSON with bioprocess results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a bioprocessing reactor simulation. Supports: "
      + "anaerobicDigester (biogas from organic waste — food waste, manure, sewage sludge), "
      + "fermentation (ethanol, biochemicals — Monod, Contois kinetics), "
      + "gasifier (thermochemical biomass gasification — downdraft, updraft, fluidized bed), "
      + "pyrolysis (thermal decomposition — slow, fast, flash modes producing char, "
      + "bio-oil, and gas). Each reactor returns product yields, energy balances, "
      + "and conversion efficiencies.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run bioprocess", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runBioprocess(@ToolArg(description = "JSON specification with: 'reactorType' (anaerobicDigester, "
      + "fermentation, gasifier, pyrolysis). For anaerobicDigester: 'substrateType' "
      + "(FOOD_WASTE, MANURE, SEWAGE_SLUDGE, etc.), 'feedRate_kgPerHr', "
      + "'totalSolidsFraction' (0.08 for 8 %), 'volume_m3', 'temperature_C'. The default yield does not change with "
      + "temperature; 'digestionModel' FIRST_ORDER_HYDROLYSIS does and needs 'volume_m3'. For fermentation: 'kineticModel' "
      + "(MONOD, CONTOIS), 'maxSpecificGrowthRate', 'yieldBiomass', 'yieldProduct'. "
      + "For gasifier: 'biomass' ({carbon, hydrogen, oxygen, nitrogen, sulfur, ash} in wt%, moisture as fraction), "
      + "'agentType' (AIR, OXYGEN, STEAM, AIR_STEAM), 'equivalenceRatio', 'steamToBiomassRatio', "
      + "'temperature_C' (omit for a balance without heat loss). "
      + "For pyrolysis: 'biomass' (same), 'mode' (SLOW, FAST, FLASH), " + "'temperature_C'.") String bioprocessJson) {
    String policyBlocked = enforceToolAccess("runBioprocess");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runBioprocess",
          InputFieldCheck.addWarnings("run_bioprocess", bioprocessJson, BioprocessRunner.run(bioprocessJson)),
          "general");
    } catch (Exception e) {
      return errorJson("Bioprocess simulation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Session management tools (stateful)
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Manage a persistent simulation session for incremental flowsheet construction.
   *
   * @param sessionJson JSON with action and session parameters
   * @return JSON with session state or results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Manage a persistent simulation session. Enables incremental process "
      + "construction: create a session with a fluid, add equipment one-by-one, modify "
      + "parameters, and re-run — all without resending the entire JSON each time. "
      + "Sessions persist across multiple calls with automatic 30-minute TTL. "
      + "Actions: 'create' (new session with fluid), 'addEquipment' (add equipment to "
      + "session), 'run' (execute simulation), 'modify' (change a parameter and re-run), "
      + "'evaluate' (closed-loop optimization step: apply a batch of setpoints, re-converge "
      + "the cached process in place, and read back objectives with a feasible flag — no "
      + "rebuild), 'getValues' (batch-read variables), 'setValues' (batch-write inputs, "
      + "optional re-run), 'adjustables' (enumerate the bounded decision space), "
      + "'getState' (inspect session), 'list' (all sessions), 'close' (delete session).", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Manage session", readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false))
  public String manageSession(@ToolArg(description = "JSON with 'action' (create|addEquipment|run|modify|evaluate|"
      + "getValues|setValues|adjustables|getState|list|close). For create: 'fluid' "
      + "(composition) or 'processJson' (full process). "
      + "For addEquipment: 'sessionId', 'equipment' ({type, name, inlet, properties}). "
      + "For modify: 'sessionId', 'address' (e.g. 'Compressor.outletPressure'), "
      + "'value', 'unit'. For evaluate: 'sessionId', 'setpoints' (object of address->value), "
      + "optional 'readbacks' (array), 'setpointUnit', 'readbackUnit', 'maxIterations', "
      + "'tolerance'. For getValues: 'sessionId', 'addresses' (array), optional 'unit'. "
      + "For setValues: 'sessionId', 'updates' (object), optional 'unit', 'runAfter'. "
      + "For run/getState/close/adjustables: 'sessionId'.") String sessionJson) {
    String policyBlocked = enforceToolAccess("manageSession");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("manageSession", SessionRunner.run(sessionJson), "general");
    } catch (Exception e) {
      return errorJson("Session operation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Enumerate the bounded decision space (adjustable parameters and adjusters) of a process.
   *
   * @param processJson JSON process definition
   * @return JSON with the adjustable-parameter registry (address, bounds, unit, source)
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Enumerate the bounded decision space of a process flowsheet — the "
      + "adjustable parameters and adjusters an optimizer may perturb. Builds and runs the "
      + "process once, then returns each parameter's address, lower/upper bounds, unit, and "
      + "source. Use this to discover decision variables before driving a runProcessLoop sweep.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Get adjustable parameters", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getAdjustableParameters(
      @ToolArg(description = "JSON process definition (same schema as runProcess), OR a modelId returned by manageModel(action=''register'') to reuse a registered model without resending it.") String processJson) {
    String policyBlocked = enforceToolAccess("getAdjustableParameters");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("getAdjustableParameters",
          AutomationRunner.getAdjustableParameters(resolveModel(processJson)), "general");
    } catch (Exception e) {
      return errorJson("Adjustable-parameter enumeration failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run a build-once / sweep-many closed-loop parametric study on a process.
   *
   * @param processJson JSON process definition
   * @param trials JSON array of setpoint batches (each an address-&gt;value object)
   * @param readbacks JSON array of objective/constraint addresses to read after each trial
   * @param setpointUnit unit applied to every setpoint, or empty for per-variable defaults
   * @param readbackUnit unit applied to every read-back, or empty for per-variable defaults
   * @return JSON with one schema-versioned trial result per batch and a feasible-trial count
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a closed-loop parametric / optimization sweep on a process. The "
      + "flowsheet is built and run exactly once, then each trial batch of setpoints is applied "
      + "in place and re-converged (reusing the previous converged state) — far cheaper than "
      + "one setSimulationVariable-and-run call per trial. Each trial returns a schema-versioned "
      + "result with a 'feasible' flag, rejected setpoints, and read-back errors, so a malformed "
      + "candidate degrades one trial instead of crashing the sweep. Pair with "
      + "getAdjustableParameters to discover decision variables.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run process loop", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runProcessLoop(
      @ToolArg(description = "JSON process definition (same schema as runProcess), OR a modelId returned by manageModel(action=''register'') to reuse a registered model without resending it.") String processJson,
      @ToolArg(description = "JSON array of setpoint batches; each batch is an object mapping a "
          + "dot-notation address to a numeric value, e.g. "
          + "[{\"Compressor.outletPressure\":150},{\"Compressor.outletPressure\":160}].") String trials,
      @ToolArg(description = "JSON array of objective/constraint addresses to read after each "
          + "trial, e.g. [\"Compressor.power\"]. May be empty.") String readbacks,
      @ToolArg(description = "Unit applied to every setpoint (e.g. 'bara'), or empty for "
          + "per-variable defaults.") String setpointUnit,
      @ToolArg(description = "Unit applied to every read-back (e.g. 'kW'), or empty for "
          + "per-variable defaults.") String readbackUnit) {
    String policyBlocked = enforceToolAccess("runProcessLoop");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runProcessLoop",
          AutomationRunner.runLoop(resolveModel(processJson), trials, readbacks, setpointUnit, readbackUnit),
          "general");
    } catch (Exception e) {
      return errorJson("Process loop failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Task solver and workflow composition
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Route a supported engineering task to a bounded fixed plan of existing runners.
   *
   * @param taskJson JSON with task description and parameters
   * @return JSON with keyword classification, fixed plan, step results, validation, and report
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "[EXPERIMENTAL — Tier 3] Route a supported engineering task through "
      + "a deterministic fixed plan of existing NeqSim runners. Keyword families cover "
      + "compression, separation, dehydration, pipeline, PVT, flow assurance, reservoir, "
      + "economics, and dynamic studies. The caller supplies the fluid and runner parameters; "
      + "unsupported task descriptions fail closed. Results are collected for review, not "
      + "semantically transformed between steps. Limited validation — results require "
      + "independent engineering review. Not available in STUDY_TEAM, DIGITAL_TWIN, "
      + "or ENTERPRISE modes.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Solve task", readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = true))
  public String solveTask(@ToolArg(description = "JSON with: required non-blank 'task' (keyword-based description), "
      + "'fluid' (canonical model and composition), 'parameters' (runner-specific values), "
      + "optional 'process' (equipment definitions), and optional 'validate' "
      + "(true/false, default true). A field that no step reads gives a warning.") String taskJson) {
    String policyBlocked = enforceToolAccess("solveTask");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("solveTask", TaskSolverRunner.solveTask(taskJson), "general");
    } catch (Exception e) {
      return errorJson("Task solving failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Compose a multi-domain workflow by chaining runners in sequence.
   *
   * @param workflowJson JSON with workflow steps
   * @return JSON with all step results and combined output
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Compose a multi-domain workflow by chaining simulation steps. "
      + "Define a sequence of runners (flash, process, pipeline, pvt, flow_assurance, "
      + "reservoir, economics, dynamic, standards, bioprocess). A step starts from a solved stream of an "
      + "earlier process or pipeline step only when it names it, for example 'inletFrom': 'plant.cooler'. "
      + "Otherwise it uses its own input and the shared fluid.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Compose workflow", readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = true))
  public String composeWorkflow(@ToolArg(description = "JSON with: 'workflow' (name), 'fluid' (shared fluid), "
      + "'steps' array of {runner, name, inletFrom, input} objects. Runners: flash, process, "
      + "pipeline, pvt, flow_assurance, reservoir, economics, dynamic, standards, "
      + "bioprocess. 'inletFrom' is '<step>.<unit>' or '<step>.<unit>.gasOut' and gives composition, "
      + "temperature, pressure and flow to a process, flash, pipeline, pvt, flow_assurance or standards step. "
      + "Values in the step's own input always win. A field that is not read gives a warning.") String workflowJson) {
    String policyBlocked = enforceToolAccess("composeWorkflow");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("composeWorkflow", TaskSolverRunner.composeWorkflow(workflowJson), "general");
    } catch (Exception e) {
      return errorJson("Workflow composition failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Runs agentic engineering planning, evidence trust, or autonomous study ranking.
   *
   * @param agenticJson JSON with action plan, trust, or study
   * @return JSON with standardized agentic engineering result
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run the agentic engineering kernel. Actions: 'plan' builds an Engineering "
      + "Intent Graph and reviewable Workflow Plan; 'trust' builds an Evidence Graph and trust "
      + "score for a result package; 'study' ranks candidate designs against objectives and "
      + "constraints. Deterministic and side-effect free; simulations still run through explicit "
      + "NeqSim calculation tools.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run agentic engineering", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runAgenticEngineering(
      @ToolArg(description = "JSON with action: plan|trust|study. For plan provide task, optional "
          + "fluid, objectives, constraints, standards, and deliverables. For trust provide result, "
          + "provenance, validation, qualityGate, benchmarkTrust, evidence, assumptions, and "
          + "limitations. For study provide candidates with metrics, objectives, and constraints.") String agenticJson) {
    String policyBlocked = enforceToolAccess("runAgenticEngineering");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runAgenticEngineering", AgenticEngineeringRunner.run(agenticJson), "general");
    } catch (Exception e) {
      return errorJson("Agentic engineering failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Engineering validation
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Validate simulation results against engineering design rules and industry standards.
   *
   * @param resultsJson JSON with simulation results
   * @param context the validation context
   * @return JSON with validation findings
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Validate simulation results against engineering design rules. "
      + "Checks: temperature/pressure physical limits, compressor efficiency (75-88%) and "
      + "compression ratio (<4.5 per stage per API 617), separator residence time "
      + "(>60s per NORSOK P-001), heat exchanger approach temperature (>3C per TEMA), "
      + "pipeline erosional velocity (<25 m/s per API RP 14E), mass/energy balance closure, "
      + "convergence status, and temperatures below -40 C. "
      + "Returns PASS / PASS_WITH_WARNINGS / FAIL verdict with remediation hints and the list of checks that ran, "
      + "or NOT_CHECKED when no rule covers the result.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Validate results", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String validateResults(
      @ToolArg(description = "JSON with simulation results to validate. Can be output "
          + "from any runner (flash, process, pipeline, etc.).") String resultsJson,
      @ToolArg(description = "Validation context: 'process', 'compressor', 'separator', "
          + "'heatExchanger', 'pipeline', 'valve', or 'general'.") String context) {
    String policyBlocked = enforceToolAccess("validateResults");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("validateResults", EngineeringValidator.validate(resultsJson, context), "general");
    } catch (Exception e) {
      return errorJson("Validation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Report generation
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Generate a structured engineering report from simulation results.
   *
   * @param reportJson JSON with report type, title, and data
   * @return JSON with Markdown report, tables, chart data, and validation
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Generate a structured engineering report from simulation results. "
      + "Produces a professional Markdown report with tables, chart-ready data arrays "
      + "(for plotting by AI agents), summary statistics, and optional engineering "
      + "validation. Report types: process_summary, pvt_study, parametric_sweep, "
      + "flow_assurance, equipment_design, custom.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Generate report", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String generateReport(@ToolArg(description = "JSON with: 'reportType' (process_summary|pvt_study|"
      + "parametric_sweep|flow_assurance|equipment_design|custom), 'title' (report "
      + "title), 'data' (the whole reply of runProcess, runPVT, runFlash or another NeqSim tool, as a "
      + "JSON object or as its JSON text), optional 'units' (field name to unit; else the unit is read from the end of the field name, "
      + "such as _K, _bara or _kg_s, and is never guessed), 'inputs', 'conclusions', 'author', "
      + "'includeValidation' (true/false), 'includeChartData' (true/false).") String reportJson) {
    String policyBlocked = enforceToolAccess("generateReport");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("generateReport", ReportRunner.run(reportJson), "general");
    } catch (Exception e) {
      return errorJson("Report generation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Task workflow bridge (task_solve integration)
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Convert MCP tool output to the task_solve results.json format.
   *
   * @param bridgeJson JSON with tool output and metadata
   * @return JSON in task_solve results.json schema
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Convert any MCP tool output into the task_solve results.json format "
      + "for professional engineering report generation. Takes raw output, as a JSON object or as its JSON text, from any tool "
      + "(runFlash, runProcess, runPVT, runPipeline, calculateStandard, runFieldEconomics, etc.), "
      + "extracts key results, validation status, and produces the results.json schema "
      + "consumed by generate_report.py. Use action 'getSchema' for the full schema reference. "
      + "This bridges MCP simulations to the NeqSim task-solving workflow that produces "
      + "Word/HTML engineering reports.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Bridge task workflow", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String bridgeTaskWorkflow(@ToolArg(description = "JSON with: 'action' ('toResultsJson' or 'getSchema'). "
      + "For toResultsJson: 'toolOutput' (raw output from any MCP tool), "
      + "'sourceRunner' (tool name, e.g. 'runFlash'), optional 'taskTitle' (written to task_title), "
      + "'approach' (methodology description), 'conclusions'. Give your own conclusions: without them the text "
      + "only names the tool and says whether it failed or needs review. The qualityGate of the reply repeats the "
      + "verdict of toolOutput; the bridge itself checks no results. It is a warning when no numbers were found, as for "
      + "tools other than runFlash, runProcess, runPVT, runPipeline, calculateStandard and runFieldEconomics.") String bridgeJson) {
    String policyBlocked = enforceToolAccess("bridgeTaskWorkflow");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("bridgeTaskWorkflow", TaskWorkflowBridge.run(bridgeJson), "general");
    } catch (Exception e) {
      return errorJson("Task workflow bridge failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Plugin system
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Run a registered plugin by name, or list all available plugins.
   *
   * @param pluginJson JSON with plugin name and input
   * @return JSON with plugin output or plugin list
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run a registered plugin or list available plugins. "
      + "Plugins extend NeqSim MCP with domain-specific calculations. "
      + "Use action 'list' to discover available plugins, or 'run' to execute one.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run plugin", readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = true))
  public String runPlugin(@ToolArg(description = "JSON with: 'action' ('list' or 'run'). For 'run': "
      + "'pluginName' (registered plugin name), 'input' (plugin-specific JSON). "
      + "For 'list': no additional fields needed.") String pluginJson) {
    String policyBlocked = enforceToolAccess("runPlugin");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      JsonObject input = JsonParser.parseString(pluginJson).getAsJsonObject();
      String action = input.has("action") ? input.get("action").getAsString() : "list";

      if ("list".equals(action)) {
        return standardizeResponse("runPlugin", PluginRegistry.listPlugins(), "general");
      } else if ("run".equals(action)) {
        String pluginName = input.has("pluginName") ? input.get("pluginName").getAsString() : "";
        String pluginInput = input.has("input") ? input.get("input").toString() : "{}";
        return standardizeResponse("runPlugin", PluginRegistry.runPlugin(pluginName, pluginInput), "general");
      } else {
        return errorJson("Unknown plugin action: " + action + ". Use 'list' or 'run'.");
      }
    } catch (Exception e) {
      return errorJson("Plugin operation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Progress tracking
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Check progress of long-running simulations.
   *
   * @param progressJson JSON with operation ID or action
   * @return JSON with progress details
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Check progress of long-running simulations. "
      + "Use 'listActive' to see all running operations, or provide an 'operationId' "
      + "to get detailed progress (percentage, current step, milestones).", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Get progress", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getProgress(@ToolArg(description = "JSON with: 'action' ('get' or 'listActive'). For 'get': "
      + "'operationId' (ID returned when starting a long simulation).") String progressJson) {
    String policyBlocked = enforceToolAccess("getProgress");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      JsonObject input = JsonParser.parseString(progressJson).getAsJsonObject();
      String action = input.has("action") ? input.get("action").getAsString() : "listActive";

      if ("listActive".equals(action)) {
        return standardizeResponse("getProgress", ProgressTracker.listActive(), "general");
      } else if ("get".equals(action) && input.has("operationId")) {
        return standardizeResponse("getProgress", ProgressTracker.getProgress(input.get("operationId").getAsString()),
            "general");
      } else {
        return standardizeResponse("getProgress", ProgressTracker.listActive(), "general");
      }
    } catch (Exception e) {
      return errorJson("Progress query failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Streaming simulations
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Run long-running simulations with streaming/polling results.
   *
   * @param streamJson JSON with streaming action and parameters
   * @return JSON with operation ID or polled results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run bounded in-process simulations with incremental polling. "
      + "Starts canonical NeqSim parametric sweeps, dynamic simulations, or deterministic "
      + "Monte Carlo studies. Requests are capped at 1000 sweep points, 10000 dynamic "
      + "steps, or 1000 iterations; polls return at most 100 records. Operations are "
      + "principal-scoped, retained in process for 30 minutes, and not durable or distributed. "
      + "Results require independent engineering review. Actions: startParametricSweep, "
      + "startWellNetwork, startDynamicStreaming, startMonteCarlo, pollResults, cancelOperation, listOperations.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Stream simulation", readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false))
  public String streamSimulation(
      @ToolArg(description = "JSON with action. startWellNetwork takes a network object with fluid, nodes and elements. Sweep: components, sweepVariable "
          + "(temperature|pressure, default temperature), model (SRK), mixingRule (model default), "
          + "from (0), to (100), points (20), unit (C by default; for pressure choose an explicit pressure unit), "
          + "fixedPressure (1), fixedPressureUnit (bara), fixedTemperature (25), fixedTemperatureUnit (C). "
          + "Sweep, dynamic and Monte Carlo starts reject unknown top-level fields. Dynamic: processJson, "
          + "totalTime and timeStep (seconds). Monte Carlo: components, model, mixingRule, iterations, "
          + "temperatureMean and temperatureStd (C), pressureMean and pressureStd (bara). "
          + "Poll: operationId and non-negative lastIndex. List reports active "
          + "execution and fixed request limits.") String streamJson) {
    String policyBlocked = enforceToolAccess("streamSimulation");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("streamSimulation", StreamingRunner.run(streamJson), "general");
    } catch (Exception e) {
      return errorJson("Streaming operation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Visualization
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Generate inline visualizations (SVG charts, diagrams, styled tables).
   *
   * @param vizJson JSON with visualization type and data
   * @return JSON with SVG/Mermaid/HTML content
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Generate inline visualizations for simulation results. "
      + "Produces SVG charts, Mermaid flowsheet diagrams, and styled HTML tables. "
      + "Types: phaseEnvelope, flowsheet, compressorMap, propertyTable, barChart, pieChart, "
      + "lineChart. Aliases: flowsheetDiagram, styledTable, table.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Generate visualization", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String generateVisualization(@ToolArg(description = "JSON with 'type'. Chart inputs: barChart and pieChart "
      + "labels/values, lineChart xValues/yValues or series [{name, x, y}]. phaseEnvelope takes components "
      + "and model. compressorMap needs speeds, flows and heads (or compressorChart), or inletFlow and "
      + "pressureRatio. Line, envelope and map also take points [{label, x, y}] and limits "
      + "[{label, axis, value}]. Flowsheet accepts equipment and "
      + "connections. propertyTable accepts headers, rows, and title or caption. "
      + "Aliases: flowsheetDiagram, styledTable, table.") String vizJson) {
    String policyBlocked = enforceToolAccess("generateVisualization");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("generateVisualization", VisualizationRunner.run(vizJson), "general");
    } catch (Exception e) {
      return errorJson("Visualization failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Multi-server composition
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Compose multi-server engineering workflows.
   *
   * @param compositionJson JSON with composition action and parameters
   * @return JSON with workflow plan or server info
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Plan bounded multi-server workflow metadata only; this tool does not connect to "
      + "or execute external servers. Browse external-server metadata, inspect fixed workflow templates, "
      + "and create deterministic host-execution plans. Requests are capped at 16384 bytes and reject "
      + "connection, execution, or credential material. The host remains responsible for identity, "
      + "authorization, transport security, data handling, execution, step compatibility, "
      + "and independent engineering review. Actions: listServers, registerServer, removeServer, "
      + "listWorkflows, getWorkflow, planComposition, describeCapabilities.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Compose multi-server workflow", readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false))
  public String composeMultiServerWorkflow(@ToolArg(description = "Bounded metadata-only JSON with: 'action' "
      + "(listServers|registerServer|removeServer|listWorkflows|getWorkflow|planComposition|"
      + "describeCapabilities). For registerServer: 'name' plus optional description, domain, transport, "
      + "version, tools, and dataFormats; do not provide endpoints, commands, headers, credentials, or tokens. "
      + "For planComposition: non-blank 'task' up to 4096 characters. For getWorkflow: 'workflowId' "
      + "(digital-twin|feed-study|vendor-evaluation|safety-study).") String compositionJson) {
    String policyBlocked = enforceToolAccess("composeMultiServerWorkflow");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("composeMultiServerWorkflow", CompositionRunner.run(compositionJson), "general");
    } catch (Exception e) {
      return errorJson("Composition failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Security & audit
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Manage API keys, audit logging, rate limiting, and security configuration.
   *
   * @param securityJson JSON with security action and parameters
   * @return JSON with security status or audit entries
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Manage MCP server security: API key management, audit logging, "
      + "rate limiting, and access control configuration. "
      + "Actions: createApiKey, revokeApiKey, authenticate, getAuditLog, "
      + "getRateLimits, setConfig, getStatus.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Manage security", readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false))
  public String manageSecurity(@ToolArg(description = "JSON with: 'action' (createApiKey|revokeApiKey|authenticate|"
      + "getAuditLog|getRateLimits|setConfig|getStatus). "
      + "For createApiKey: 'userId', 'project', 'role', 'rateLimit'. "
      + "For getAuditLog: optional 'userId', 'tool', 'limit' filters.") String securityJson) {
    String policyBlocked = enforceToolAccess("manageSecurity");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("manageSecurity", SecurityRunner.run(securityJson), "general");
    } catch (Exception e) {
      return errorJson("Security operation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // State persistence
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Save, load, compare, and export simulation states.
   *
   * @param persistJson JSON with persistence action and parameters
   * @return JSON with save confirmation, loaded state, or comparison
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Persist simulation states across server restarts. "
      + "Save sessions to versioned JSON files, load saved states to create new sessions, "
      + "compare versions, and export for sharing. "
      + "Actions: save, load, list, delete, compare, export, setStorageDir, getInfo.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Manage state", readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = true))
  public String manageState(@ToolArg(description = "JSON with: 'action' (save|load|list|delete|compare|export|"
      + "setStorageDir|getInfo). " + "For save: 'sessionId', 'name', 'version', 'description'. "
      + "For load: 'filename' or 'filePath'. " + "For compare: 'file1', 'file2'.") String persistJson) {
    String policyBlocked = enforceToolAccess("manageState");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("manageState", StatePersistenceRunner.run(persistJson), "general");
    } catch (Exception e) {
      return errorJson("State persistence failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Validation profiles
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Manage domain-specific validation profiles for different jurisdictions.
   *
   * @param profileJson JSON with profile action and parameters
   * @return JSON with profile details or validation results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Manage domain-specific validation profiles for different jurisdictions. "
      + "Built-in profiles: ncs (Norway), ukcs (UK), gom (Gulf of Mexico), brazil, generic. "
      + "Create custom profiles with operator-specific overrides. "
      + "Actions: listProfiles, getProfile, setActiveProfile, createProfile, "
      + "deleteProfile, validateWithProfile, getActiveProfile, getStandardsForEquipment.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Manage validation profile", readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false))
  public String manageValidationProfile(
      @ToolArg(description = "JSON with: 'action' (listProfiles|getProfile|setActiveProfile|"
          + "createProfile|deleteProfile|validateWithProfile|getActiveProfile|" + "getStandardsForEquipment). "
          + "For setActiveProfile: 'profileName'. "
          + "For createProfile: 'profileName', optional 'basedOn', 'overrides'. "
          + "For getStandardsForEquipment: 'equipmentType'.") String profileJson) {
    String policyBlocked = enforceToolAccess("manageValidationProfile");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("manageValidationProfile", ValidationProfileRunner.run(profileJson), "general");
    } catch (Exception e) {
      return errorJson("Validation profile operation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Data catalog
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Browse the NeqSim data catalog — components, EOS models, materials, standards.
   *
   * @param catalogJson JSON with catalog query
   * @return JSON with catalog data
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Browse the NeqSim data catalog. Query thermodynamic component properties, "
      + "equation-of-state models, pipe/plate/casing materials, design standards, and database "
      + "tables. Actions: listComponentFamilies, getComponentProperties, listEOSModels, "
      + "listMaterials, listDesignStandards, queryStandard, listDataTables.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Query data catalog", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String queryDataCatalog(
      @ToolArg(description = "JSON with: 'action' (listComponentFamilies|getComponentProperties|"
          + "listEOSModels|listMaterials|listDesignStandards|queryStandard|listDataTables). "
          + "For getComponentProperties: 'componentName'. "
          + "For listMaterials: 'materialType' (pipe|plate|casing|compressor|heatExchanger). "
          + "For queryStandard: 'code', optional 'equipmentType'.") String catalogJson) {
    String policyBlocked = enforceToolAccess("queryDataCatalog");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("queryDataCatalog", DataCatalogRunner.run(catalogJson), "general");
    } catch (Exception e) {
      return errorJson("Data catalog query failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Inspect the public API of a class from the running NeqSim version.
   *
   * @param className fully qualified class, common class name, or JSON equipment alias
   * @param memberFilter optional method-name filter
   * @return JSON with runtime-derived constructors, methods, and knowledge pointers
   */
  @Tool(description = "Inspect the exact public Java API available in the running NeqSim artifact. "
      + "Accepts a fully qualified neqsim.* class, common classes such as ProcessSystem or "
      + "ProcessModel, and JSON equipment aliases such as Mixer, Recycle, or Compressor. "
      + "Returns constructors, public methods, declaring classes, source paths, and documentation "
      + "entry points. Use this to verify code/API assumptions; use getSchema and getExample for "
      + "the process JSON grammar.", annotations = @Tool.Annotations(title = "Inspect API", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String inspectApi(
      @ToolArg(description = "Fully qualified neqsim.* class, common class name, or equipment alias") String className,
      @ToolArg(description = "Optional case-insensitive method-name substring; empty returns up to 100 methods") String memberFilter) {
    String policyBlocked = enforceToolAccess("inspectApi");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("inspectApi", ApiKnowledgeRunner.inspect(className, memberFilter), "general");
    } catch (Exception e) {
      return errorJson("API inspection failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Discover runtime NeqSim functionality and invoke bounded static calculations.
   *
   * @param capabilityJson JSON search or invocation request
   * @return JSON with capability matches or a calculation result
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Discover calculation methods and process equipment from the running NeqSim artifact, "
      + "then invoke JSON-safe public static calculations without a domain-specific MCP tool. "
      + "Use action='coverage' for paginated agent/skill/API mappings and explicit evidence gaps. "
      + "Use action='search' with a free-text query first. Matches labelled static-json can be passed back with "
      + "action='invoke'; matches labelled process-json must be configured and run through runProcess. "
      + "Execution is restricted to bounded neqsim.* methods and has a fixed timeout.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run capability", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runCapability(
      @ToolArg(description = "JSON with action='search', query, optional limit; or action='invoke', exact "
          + "className, methodName, optional parameterTypes, and arguments from a static-json search match; "
          + "or action='coverage', view='capabilities' or 'apis', optional query, domain, offset, limit (1-50), catalogDigest") String capabilityJson) {
    String policyBlocked = enforceToolAccess("runCapability");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runCapability", GeneralCapabilityRunner.run(capabilityJson), "general");
    } catch (Exception e) {
      return errorJson("General capability operation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Perform quick equipment sizing for separators and compressors.
   *
   * @param sizingJson JSON with equipmentType, fluid, and sizing parameters
   * @return JSON string with sizing results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Perform quick equipment sizing for separators and compressors. "
      + "For separators: calculates vessel diameter and length using Souders-Brown approach. "
      + "For compressors: calculates power, outlet temperature, and recommended stages. "
      + "Use getExample with category 'equipment-sizing' for templates.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Size equipment", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String sizeEquipment(@ToolArg(description = "JSON with: 'equipmentType' (separator|compressor), "
      + "'model', 'temperature_C', 'pressure_bara', 'components', 'flowRate'. "
      + "For separator: 'orientation', 'liquidRetentionTime_min'. "
      + "For compressor: 'outletPressure_bara', 'polytropicEfficiency'.") String sizingJson) {
    String policyBlocked = enforceToolAccess("sizeEquipment");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("sizeEquipment",
          InputFieldCheck.addWarnings("size_equipment", sizingJson, EquipmentSizingRunner.run(sizingJson)), "general");
    } catch (Exception e) {
      return errorJson("Equipment sizing failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Perform screening-level utility-system design.
   *
   * @param utilityJson JSON with utilityType and design-basis parameters
   * @return JSON string with utility design results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Perform screening-level utility-system design (boiler, deaerator, "
      + "refrigeration cycle, nitrogen generation, or multi-pressure steam network). "
      + "Sizes duties, flows, power, CO2 emissions, and operating cost from a design basis. "
      + "Use getExample with category 'tool' and name 'designUtilities' for a template.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Design utilities", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String designUtilities(@ToolArg(description = "JSON with: 'utilityType' "
      + "(boiler|deaerator|refrigeration|nitrogen|steamNetwork) and the matching parameters. "
      + "boiler: 'duties' [{name,dutyKW}] or 'dutyKW', 'boilerEfficiency'. "
      + "deaerator: 'feedwaterFlowKgh', 'feedwaterInletTempC', 'operatingPressureBara'. "
      + "refrigeration: 'duties' or 'dutyKW', 'evaporatorTempC', 'condenserTempC', 'refrigerant'. "
      + "nitrogen: 'nitrogenDemandNm3h', 'purityPercent', 'generationMethod', 'deliveryPressureBarg'. "
      + "Both: 'co2GridFactorKgPerKWh'. "
      + "steamNetwork: 'levels', 'demands', 'localGeneration'.") String utilityJson) {
    String policyBlocked = enforceToolAccess("designUtilities");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("designUtilities", UtilityDesignRunner.run(utilityJson), "general");
    } catch (Exception e) {
      return errorJson("Utility design failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Compare two or more process configurations side by side.
   *
   * @param comparisonJson JSON with cases array
   * @return JSON string with comparison results
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Compare two to 32 process configurations in deterministic request order. "
      + "Requests are limited to 1 MiB UTF-8; optional unique names are limited to 256 characters. "
      + "Each case is delegated to canonical ProcessRunner and partial failures remain visible with "
      + "explicit completion counts. Comparison does not establish compatible bases, accuracy, "
      + "convergence, facility fidelity, or engineering approval. Use getExample with category "
      + "'comparison' for templates.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Compare processes", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String compareProcesses(
      @ToolArg(description = "JSON object with a 'cases' array of 2 to 32 entries. Each case has "
          + "'fluid' and 'process' in runProcess format and may have a unique bounded 'name'.") String comparisonJson) {
    String policyBlocked = enforceToolAccess("compareProcesses");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("compareProcesses", ProcessComparisonRunner.run(comparisonJson), "general");
    } catch (Exception e) {
      return errorJson("Process comparison failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Process safety tools (API 520/521, IEC 61508/61511, ISO 31000)
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Size a Pressure Safety Valve (PSV) per API 520 / API 521.
   *
   * @param reliefJson JSON spec with relief case and inputs
   * @return JSON string with sizing result
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run bounded pressure-relief sizing screening (maximum 16384 UTF-8 bytes) "
      + "using NeqSim's canonical API 520/API 521-oriented equations. Supports gas, liquid, "
      + "twoPhase, and fireHeatInput cases. When one standard orifice is not enough, numberOfValves gives the "
      + "number of valves, and the reply has a warning. Returns sizing evidence and explicit advisory "
      + "boundaries; it does not establish scenario completeness, certify standard-edition "
      + "conformance or installation acceptability, authorize plant action, or replace "
      + "qualified pressure-relief/process-safety review.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run relief", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runRelief(@ToolArg(description = "JSON with: 'case' (gas|liquid|twoPhase|fireHeatInput). "
      + "For gas: 'massFlowRate_kg_s', 'setPressure_bara', 'temperature_K', "
      + "'molecularWeight_kg_mol', optional 'overpressureFraction' (default 0.21), "
      + "'backPressure_bara', 'compressibility', 'specificHeatRatio', " + "'balancedBellows', 'ruptureDisk', "
      + "'builtUpBackPressure_bar', 'bellowsBackPressureFactor'. "
      + "For liquid: 'volumeFlowRate_m3_s', 'liquidDensity_kg_m3', 'setPressure_bara', " + "optional 'viscosity_Pa_s'. "
      + "For twoPhase: 'massFlowRate_kg_s', 'gasMassFraction', 'gasDensity_kg_m3', "
      + "'liquidDensity_kg_m3', 'latentHeat_J_kg', 'liquidCp_J_kgK', 'temperature_K'. "
      + "For fireHeatInput: 'wettedArea_m2', 'hasDrainage', 'hasFireFighting'.") String reliefJson) {
    String policyBlocked = enforceToolAccess("runRelief");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runRelief",
          InputFieldCheck.addWarnings("run_relief", reliefJson, ReliefRunner.run(reliefJson)), "general");
    } catch (Exception e) {
      return errorJson("Relief sizing failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Run a bounded Layer of Protection Analysis (LOPA) screening calculation.
   *
   * @param lopaJson JSON spec with scenario, frequencies, and layers
   * @return JSON string with LOPA result and gap analysis
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run bounded caller-supplied LOPA screening (maximum 16384 UTF-8 bytes and 100 layers). "
      + "Uses NeqSim's canonical LOPA result to multiply ordered layer PFDs and compare the mitigated "
      + "frequency with a caller-supplied target. IEC 61511 and CCPS are context only: this tool does not "
      + "identify hazards, establish IPL independence, verify SIL or safeguards, determine risk acceptance, "
      + "claim standards compliance, authorize plant action, or replace qualified process-safety review.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run LOPA", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runLOPA(@ToolArg(description = "JSON with: 'scenario' (name), 'initiatingEventFrequency_per_year', "
      + "'targetFrequency_per_year', and a non-empty 'layers' array (maximum 100). Frequencies must be "
      + "finite and greater than zero. Each layer has a non-blank 'name' and finite 'pfd' "
      + "(probability of failure on demand, greater than 0 and at most 1). Example: "
      + "{\"scenario\":\"HP separator overpressure\",\"initiatingEventFrequency_per_year\":0.1,"
      + "\"targetFrequency_per_year\":1e-5,\"layers\":[{\"name\":\"BPCS\",\"pfd\":0.1},"
      + "{\"name\":\"PSV\",\"pfd\":0.01}]}") String lopaJson) {
    String policyBlocked = enforceToolAccess("runLOPA");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runLOPA", InputFieldCheck.addWarnings("run_lopa", lopaJson, LOPARunner.run(lopaJson)),
          "general");
    } catch (Exception e) {
      return errorJson("LOPA calculation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Screen caller-supplied SIF reliability inputs against a claimed PFD-based SIL band.
   *
   * @param silJson JSON spec with SIF metadata and component reliability data
   * @return JSON string with bounded SIF PFD screening evidence
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Bounded caller-supplied Safety Instrumented Function PFD screening. "
      + "Accepts at most 16384 UTF-8 bytes and 100 components, using canonical NeqSim formulae "
      + "for 1oo1, 1oo2, and 2oo3. The PFD-based SIL band is indicative only: this does not "
      + "select or approve SIL, establish IEC 61508/61511 conformance, or replace independent "
      + "functional-safety assessment and accountable approval.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run SIL", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runSIL(@ToolArg(description = "JSON with: 'name', 'claimedSIL' (1-4), 'architecture' "
      + "(1oo1|1oo2|2oo3), 'proofTestInterval_hours', and EITHER 'pfdAvg' (direct) OR "
      + "'components' array with each component having 'name', 'type' (sensor|logic|finalElement), "
      + "and either 'pfd' or 'lambdaDU_per_hr' (dangerous undetected failure rate).") String silJson) {
    String policyBlocked = enforceToolAccess("runSIL");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runSIL", InputFieldCheck.addWarnings("run_sil", silJson, SILRunner.run(silJson)),
          "general");
    } catch (Exception e) {
      return errorJson("SIL screening could not be processed");
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Score caller-supplied risk events on a bounded generic 5x5 screening matrix.
   *
   * @param riskJson JSON spec with risk events
   * @return JSON string with scored matrix
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Score caller-supplied events on a bounded generic 5x5 screening matrix. "
      + "The request is capped at 16384 UTF-8 bytes and 100 events. Each event uses exactly one "
      + "input mode: integer probability/consequence levels from 1 to 5, or non-negative "
      + "failures/year plus production loss from 0 to 100 percent. Returns deterministic scores, "
      + "levels, display colours, input basis, and an advisory boundary. This does not identify "
      + "hazards, validate safeguards or risk acceptance, establish ISO 31000 or NORSOK Z-013 "
      + "compliance, authorize plant action, or replace project-specific qualified review.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run risk matrix", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runRiskMatrix(
      @ToolArg(description = "Bounded JSON with an 'events' array of 1 to 100 records. Each event has an optional "
          + "name (maximum 256 characters) and exactly one complete mode: integer 'probabilityLevel' 1-5 plus "
          + "integer 'consequenceLevel' 1-5, or non-negative 'failuresPerYear' plus "
          + "'productionLossPercent' from 0 to 100. Optional 'mitigation' is a string of at most 2048 characters. "
          + "The caller owns the category basis and engineering review.") String riskJson) {
    String policyBlocked = enforceToolAccess("runRiskMatrix");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runRiskMatrix",
          InputFieldCheck.addWarnings("run_risk_matrix", riskJson, RiskMatrixRunner.run(riskJson)), "general");
    } catch (Exception e) {
      return errorJson("Risk matrix scoring failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Compute flare-tip thermal radiation per API 521 §6 / API 537.
   *
   * @param flareJson JSON spec with heat duty and radiation parameters
   * @return JSON string with radiation profile and safe-distance contour
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Compute bounded flare-tip thermal-radiation screening with the canonical "
      + "NeqSim Flare model. Requests are capped at 16384 UTF-8 bytes and exactly one positive "
      + "finite heat duty. Accepts 1 to 200 positive finite distances plus bounded flame height "
      + "and radiant fraction. Returns deterministic profiles and reference-threshold contours "
      + "for screening only; it does not claim standards conformance, safe siting, mechanical "
      + "design, plant authority, or replace qualified engineering review.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run flare network", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runFlareNetwork(@ToolArg(description = "JSON with: 'heatDuty_MW' (or 'heatDuty_W'), optional "
      + "'flameHeight_m' (default 30), 'radiantFraction' (default 0.18), and "
      + "'distances_m' array (default 15-200 m grid).") String flareJson) {
    String policyBlocked = enforceToolAccess("runFlareNetwork");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runFlareNetwork",
          InputFieldCheck.addWarnings("run_flare_network", flareJson, FlareRadiationRunner.run(flareJson)), "general");
    } catch (Exception e) {
      return errorJson("Flare radiation calculation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Generate a simulation-backed HAZOP worksheet from a process definition and optional document extraction context.
   *
   * @param hazopJson JSON spec with process definition, nodes, failure modes, and optional barrier register
   * @return JSON string with HAZOP rows, scenario simulations, and report markdown
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Generate a simulation-backed HAZOP worksheet from a NeqSim process "
      + "definition. Accepts STID/P&ID-extracted nodes, safeguards, evidence references, "
      + "failure modes, and an optional barrier register. Runs generated safety scenarios "
      + "against copied ProcessSystem models and returns IEC 61882 rows, simulation evidence, "
      + "quality gates, barrier handoff, and report markdown. This is first-pass preparation: "
      + "it does not establish hazard or scenario completeness, standards conformance, safe "
      + "operating limits, or accountable HAZOP/process-safety approval.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run HAZOP", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runHAZOP(@ToolArg(description = "JSON with 'processDefinition' (standard runProcess JSON), optional "
      + "'nodes' array with nodeId/designIntent/equipment/safeguards/evidenceRefs, optional "
      + "'failureModes' array (e.g. COOLING_LOSS, VALVE_STUCK_CLOSED), optional "
      + "'barrierRegister', and 'runSimulations' boolean. Use getExample with category "
      + "'safety' and name 'hazop-study' for a template.") String hazopJson) {
    String policyBlocked = enforceToolAccess("runHAZOP");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runHAZOP", HAZOPStudyRunner.run(hazopJson), "general");
    } catch (Exception e) {
      return errorJson("HAZOP study generation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Quantify a single HAZOP deviation for a node against a NeqSim process simulation.
   *
   * @param scenarioJson JSON spec with a process definition and optional node and deviation filters and design limits
   * @return JSON string with the matching quantified consequence findings
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Quantify a single HAZOP deviation for a P&ID node against a NeqSim "
      + "process simulation. Where runHAZOP builds a whole worksheet, this answers the focused "
      + "question an interactive P&ID Safety Analyser asks: for this node and this "
      + "guide-word/parameter deviation, what does the simulation say the consequence is? "
      + "Builds and runs the ProcessSystem, evaluates the deviation, and returns the computed "
      + "value, design limit, verdict, governing standard, and the auditable basis for the limit.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run HAZOP scenario", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runHazopScenario(@ToolArg(description = "JSON with 'process' (standard runProcess "
      + "JSON), optional 'nodeTag' (unit name or node-id fragment), optional 'guideWord' (e.g. "
      + "MORE, LESS), optional 'parameter' (e.g. TEMPERATURE, PRESSURE), and optional 'limits' "
      + "policy with maxDischargeTemperatureC, minDesignMetalTemperatureC, and per-unit override "
      + "maps. Use getExample with category 'safety' and name 'hazop-scenario' for a "
      + "template.") String scenarioJson) {
    String policyBlocked = enforceToolAccess("runHazopScenario");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      String runnerResult = HazopScenarioRunner.run(scenarioJson);
      JsonObject runner = JsonParser.parseString(runnerResult).getAsJsonObject();
      if (runner.has("status") && "ok".equals(runner.get("status").getAsString())) {
        // The runner's "ok" is its own result status; the MCP envelope uses "success".
        // Retain legacy top-level finding fields and the complete runner result in data.
        JsonObject envelope = runner.deepCopy();
        envelope.addProperty("status", "success");
        envelope.add("data", runner);
        return standardizeResponse("runHazopScenario", envelope.toString(), "general");
      }
      return standardizeResponse("runHazopScenario", runnerResult, "general");
    } catch (Exception e) {
      return errorJson("HAZOP scenario evaluation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Validate and transform an evidence-linked barrier register.
   *
   * @param barrierJson JSON spec with evidence, performance standards, barriers, and SCEs
   * @return JSON string with validation findings and safety-analysis handoffs
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Validate and transform an evidence-linked safety barrier register. "
      + "Accepts at most 65536 UTF-8 bytes, 100 items per collection, 256 object members, "
      + "4096 characters per text value, and 12 nested levels. Returns advisory validation "
      + "findings and screening handoffs for LOPA, SIL, bow-tie, and QRA. The quality gate follows "
      + "the findings: passed only without findings. Every barrier needs a type. It does not identify "
      + "hazards, verify barrier independence/effectiveness, establish standards compliance, "
      + "authorize plant action, or replace qualified process-safety review.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run barrier register", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runBarrierRegister(@ToolArg(description = "JSON with 'register' containing registerId, evidence, "
      + "performanceStandards, barriers, and safetyCriticalElements. Use getExample "
      + "with category 'safety' and name 'barrier-register' for a template.") String barrierJson) {
    String policyBlocked = enforceToolAccess("runBarrierRegister");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runBarrierRegister", BarrierRegisterRunner.run(barrierJson), "general");
    } catch (Exception e) {
      return errorJson("Barrier register analysis failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Analyze active and passive safety-system barrier performance from STID and NeqSim evidence.
   *
   * @param safetySystemJson JSON with register, demands, detector data, and optional SIF data
   * @return JSON string with safety-system performance report
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Analyze active and passive safety-system barrier performance from STID, "
      + "C&E, SRS, firewater, detector-layout, PFP, and optional quantitative SIL/PFD data. "
      + "Returns a SafetySystemPerformanceReport plus NORSOK S-001, ISO 13702, and "
      + "TR1055-style performance-standard templates.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run safety system performance", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runSafetySystemPerformance(
      @ToolArg(description = "JSON with 'register' (or barrierRegister), optional 'demands', "
          + "'measurementDevices', 'logicSifs', and 'quantitativeSifs'. Use getExample with "
          + "category 'safety' and name 'safety-system-performance' for a template.") String safetySystemJson) {
    String policyBlocked = enforceToolAccess("runSafetySystemPerformance");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runSafetySystemPerformance", SafetySystemPerformanceRunner.run(safetySystemJson),
          "general");
    } catch (Exception e) {
      return errorJson("Safety-system performance analysis failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Root cause analysis tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Run root cause analysis on process equipment using Bayesian-inspired diagnosis.
   *
   * @param rcaJson JSON with process definition, equipment name, optional symptom, and optional evidence
   * @return JSON with ranked failure hypotheses, evidence, and recommended actions
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Run root cause analysis on process equipment integrating OREDA failure "
      + "data, plant historian time-series, STID design conditions, and NeqSim process "
      + "simulation. Returns ranked failure hypotheses with Bayesian confidence scoring. "
      + "Supports compressors, pumps, separators, heat exchangers, and valves.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Run root cause analysis", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String runRootCauseAnalysis(@ToolArg(description = "JSON with: 'processJson' (standard process definition), "
      + "'equipmentName' (name of equipment to diagnose), "
      + "optional 'symptom' (omit it, or use AUTO or AUTONOMOUS, for historian-driven inference; "
      + "otherwise use TRIP, HIGH_VIBRATION, SEAL_FAILURE, HIGH_TEMPERATURE, "
      + "LOW_EFFICIENCY, PRESSURE_DEVIATION, FLOW_DEVIATION, HIGH_POWER, "
      + "SURGE_EVENT, FOULING, ABNORMAL_NOISE, LIQUID_CARRYOVER), "
      + "optional 'historianCsv' (CSV with timestamp,param1,param2,...), "
      + "optional 'designLimits' ({param: [min, max]}), " + "optional 'stidData' ({param: value}), "
      + "optional 'diagnosisCase' (caseId, paired windowStartEpochSeconds/windowEndEpochSeconds, "
      + "processModelId, processModelRevision, and string-valued dataSources, operatingContext and dataQuality), "
      + "optional 'tagToEquipment' ({historianTag: processEquipmentName}) for autonomous causal topology, "
      + "optional 'massBalance' (synchronized signals, sampleIntervalSeconds, inventoryChangeBoundsKg and directed meters), "
      + "optional 'simulationEnabled' (true/false, default true).") String rcaJson) {
    String policyBlocked = enforceToolAccess("runRootCauseAnalysis");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("runRootCauseAnalysis", RootCauseRunner.run(rcaJson), "general");
    } catch (Exception e) {
      return errorJson("Root cause analysis failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Industrial governance & trust tools
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * List deployment profiles and manage the active industrial mode.
   *
   * <p>
   * The industrial profile system controls which tools are exposed, whether human-approval gates are required, and
   * which validation level is enforced. Four profiles cover the range from full-access desktop engineering to
   * restricted enterprise deployment.
   * </p>
   *
   * @param profileJson JSON with action and optional parameters
   * @return JSON with profile information or confirmation
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Manage industrial deployment profiles that control tool access, "
      + "validation enforcement, and approval gates. "
      + "Profiles: DESKTOP_ENGINEER (all tools), STUDY_TEAM (collaborative), "
      + "DIGITAL_TWIN (read-heavy advisory), ENTERPRISE (restricted industrial core). "
      + "Actions: describe (list all profiles), getActive (current mode), "
      + "setActive (admin-gated mode change), approveTool (one-shot approval), "
      + "classifyTool (check a tool's category).", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Manage industrial profile", readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false))
  public String manageIndustrialProfile(
      @ToolArg(description = "JSON with: 'action' (describe|getActive|setActive|approveTool|" + "classifyTool). "
          + "For setActive: 'mode' (DESKTOP_ENGINEER|STUDY_TEAM|DIGITAL_TWIN|ENTERPRISE). "
          + "For setActive/approveTool: 'adminToken'. "
          + "For classifyTool: 'toolName' (name of tool to classify).") String profileJson) {
    String policyBlocked = enforceToolAccess("manageIndustrialProfile");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      JsonObject input = JsonParser.parseString(profileJson).getAsJsonObject();
      String action = input.has("action") ? input.get("action").getAsString() : "describe";

      switch (action) {
      case "describe":
        return standardizeResponse("manageIndustrialProfile", IndustrialProfile.describeProfiles(), "general");
      case "getActive": {
        JsonObject result = new JsonObject();
        result.addProperty("status", "success");
        result.addProperty("activeMode", IndustrialProfile.getActiveMode().name());
        result.addProperty("autoValidation", IndustrialProfile.isAutoValidationEnabled());
        result.addProperty("adminConfigured", IndustrialProfile.isAdminConfigured());
        return standardizeResponse("manageIndustrialProfile", GSON_PRETTY.toJson(result), "general");
      }
      case "setActive": {
        String modeName = input.has("mode") ? input.get("mode").getAsString() : "";
        String adminToken = input.has("adminToken") ? input.get("adminToken").getAsString() : "";
        if (!IndustrialProfile.isAdminAuthorized(adminToken)) {
          JsonObject result = new JsonObject();
          result.addProperty("status", "blocked");
          result.addProperty("message", "Admin token required to change the active profile at runtime.");
          result.addProperty("remediation",
              "Set NEQSIM_MCP_ADMIN_TOKEN and pass adminToken, or configure NEQSIM_MCP_PROFILE at startup.");
          result.addProperty("adminConfigured", IndustrialProfile.isAdminConfigured());
          return standardizeResponse("manageIndustrialProfile", GSON_PRETTY.toJson(result), "policy");
        }
        try {
          IndustrialProfile.DeploymentMode mode = IndustrialProfile.DeploymentMode.valueOf(modeName);
          IndustrialProfile.setActiveMode(mode);
          JsonObject result = new JsonObject();
          result.addProperty("status", "success");
          result.addProperty("activeMode", mode.name());
          result.addProperty("message", "Deployment mode set to " + mode.name() + ". Tool access updated.");
          return standardizeResponse("manageIndustrialProfile", GSON_PRETTY.toJson(result), "general");
        } catch (IllegalArgumentException e) {
          return errorJson(
              "Invalid mode: " + modeName + ". Use DESKTOP_ENGINEER, STUDY_TEAM, DIGITAL_TWIN, or ENTERPRISE.");
        }
      }
      case "approveTool": {
        String toolName = input.has("toolName") ? input.get("toolName").getAsString() : "";
        String adminToken = input.has("adminToken") ? input.get("adminToken").getAsString() : "";
        return standardizeResponse("manageIndustrialProfile",
            IndustrialProfile.approveNextInvocation(toolName, adminToken), "policy");
      }
      case "classifyTool": {
        String toolName = input.has("toolName") ? input.get("toolName").getAsString() : "";
        IndustrialProfile.ToolCategory cat = IndustrialProfile.getToolCategory(toolName);
        IndustrialProfile.ToolTier tier = IndustrialProfile.getToolTier(toolName);
        JsonObject result = new JsonObject();
        result.addProperty("status", "success");
        result.addProperty("tool", toolName);
        result.addProperty("category", tier != null ? tier.name() : "UNKNOWN");
        result.addProperty("toolCategory", cat != null ? cat.name() : "UNKNOWN");
        result.addProperty("tier", tier != null ? tier.name() : "UNKNOWN");
        result.addProperty("allowed", IndustrialProfile.isToolAllowed(toolName));
        result.addProperty("requiresApproval", IndustrialProfile.requiresApproval(toolName));
        result.addProperty("inIndustrialCore", IndustrialProfile.getIndustrialCore().contains(toolName));
        return standardizeResponse("manageIndustrialProfile", GSON_PRETTY.toJson(result), "general");
      }
      default:
        return errorJson(
            "Unknown action: " + action + ". Use describe, getActive, setActive, approveTool, or classifyTool.");
      }
    } catch (Exception e) {
      return errorJson("Industrial profile operation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Get benchmark trust metadata for tools — validation cases, accuracy bounds, known limitations, and maturity levels.
   *
   * <p>
   * Industrial users should review this before relying on results for design decisions or safety-critical applications.
   * </p>
   *
   * @param trustJson JSON with action and optional tool name
   * @return JSON with trust metadata
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Get benchmark trust metadata for NeqSim MCP tools. "
      + "Shows validation status (VALIDATED/TESTED/EXPERIMENTAL), reference validation "
      + "cases with accuracy bounds, known limitations, and unsupported conditions. "
      + "Industrial users should review this before relying on results. "
      + "Actions: getAll (full trust report), getTool (single tool trust page).", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Get benchmark trust", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String getBenchmarkTrust(@ToolArg(description = "JSON with: 'action' (getAll|getTool). "
      + "For getTool: 'toolName' (e.g. 'runFlash', 'runProcess', 'runPVT').") String trustJson) {
    String policyBlocked = enforceToolAccess("getBenchmarkTrust");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      JsonObject input = JsonParser.parseString(trustJson).getAsJsonObject();
      String action = input.has("action") ? input.get("action").getAsString() : "getAll";

      if ("getTool".equals(action)) {
        String toolName = input.has("toolName") ? input.get("toolName").getAsString() : "";
        return standardizeResponse("getBenchmarkTrust", BenchmarkTrust.getToolTrust(toolName), "general");
      } else {
        return standardizeResponse("getBenchmarkTrust", BenchmarkTrust.getTrustReport(), "general");
      }
    } catch (Exception e) {
      return errorJson("Benchmark trust query failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Check whether the current deployment profile allows a tool and whether it requires human approval. Use this before
   * invoking tools in governed deployments.
   *
   * @param toolName the tool name to check
   * @return JSON with access decision
   */
  @Tool(description = "Check if a tool is allowed in the current industrial deployment mode "
      + "and whether it requires human approval before execution. "
      + "Use this in governed deployments (DIGITAL_TWIN, ENTERPRISE) to verify "
      + "access before calling a tool. Returns: allowed, requiresApproval, category, "
      + "and active deployment mode.", annotations = @Tool.Annotations(title = "Check tool access", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
  public String checkToolAccess(@ToolArg(description = "Tool name to check, e.g. 'runProcess', "
      + "'setSimulationVariable', 'manageSecurity'.") String toolName) {
    String policyBlocked = enforceToolAccess("checkToolAccess");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("tool", toolName);
      result.addProperty("activeMode", IndustrialProfile.getActiveMode().name());

      IndustrialProfile.ToolCategory cat = IndustrialProfile.getToolCategory(toolName);
      result.addProperty("category", cat != null ? cat.name() : "UNKNOWN");
      result.addProperty("allowed", IndustrialProfile.isToolAllowed(toolName));
      result.addProperty("requiresApproval", IndustrialProfile.requiresApproval(toolName));
      result.addProperty("inIndustrialCore", IndustrialProfile.getIndustrialCore().contains(toolName));
      result.addProperty("autoValidation", IndustrialProfile.isAutoValidationEnabled());

      if (!IndustrialProfile.isToolAllowed(toolName)) {
        result.addProperty("message",
            "Tool '" + toolName + "' is not allowed in " + IndustrialProfile.getActiveMode().name()
                + " mode. Switch to a less restrictive profile or use an alternative tool.");
      } else if (IndustrialProfile.requiresApproval(toolName)) {
        result.addProperty("message",
            "Tool '" + toolName + "' requires human approval in " + IndustrialProfile.getActiveMode().name()
                + " mode. Present the planned action to the engineer for confirmation.");
      }

      return standardizeResponse("checkToolAccess", GSON_PRETTY.toJson(result), "general");
    } catch (Exception e) {
      return errorJson("Tool access check failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Register, revise, inspect, list, and delete reusable process-model definitions.
   *
   * @param modelJson JSON with the model action and parameters
   * @return JSON with the model handle or requested model data
   */
  @ToolGuardrails(input = JsonArgumentGuardrail.class)
  @Tool(description = "Register a process model once and address it by a stable modelId instead of "
      + "resending the full flowsheet JSON on every call. The returned modelId can be passed "
      + "wherever a tool expects processJson (runProcess, listSimulationUnits, listUnitVariables, "
      + "getSimulationVariable, setSimulationVariable, saveSimulationState, getAdjustableParameters, "
      + "runProcessLoop, validateInput, diagnoseAutomation). Use this to keep a conversation anchored "
      + "to one model, avoid re-parsing large flowsheets, and cite a model revision in results. "
      + "Actions: register, revise, patch, compare, clone, export, import, cancelImport, saveProject, openProject, listProjects, get, list, inspect, delete.", inputSchema = @Tool.InputSchema(generator = JsonTextInputSchemaGenerator.class), annotations = @Tool.Annotations(title = "Manage model", readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false))
  public String manageModel(
      @ToolArg(description = "JSON with: 'action' (register|revise|patch|compare|clone|export|import|cancelImport|saveProject|openProject|listProjects|get|list|inspect|delete). "
          + "For register: 'processJson' (the process definition, as a JSON string or a nested JSON "
          + "object) plus optional 'name' and 'version'. " + "For revise: 'modelId' and the updated 'processJson'. "
          + "For patch: modelId, baseRevision, optional preview boolean and 1-100 changes with "
          + "unit, property, value and area for multi-area models. Keep existing property units. "
          + "Preview returns before and after values. Run runProcess after committing. "
          + "For compare or clone: modelId and fromRevision between earliestRevision and revision. "
          + "Compare returns net changes to the current revision. Clone creates a separate scenario at revision 1. "
          + "For export: modelId and baseRevision. Concatenate chunk values until complete. "
          + "Continue with offset=nextOffset and definitionSha256. Optional maxChars 2-16384. "
          + "Register the exact saved processJson string with definitionSha256 to verify it. "
          + "For import: chunk, totalChars, definitionSha256, offset (start at zero, then nextOffset) "
          + "and uploadId after the first page. Use UTF-16 lengths, up to 16384 per page and 2097152 total. "
          + "Use modelId only when complete. For cancelImport: uploadId. "
          + "Optional storage: saveProject with modelId and baseRevision. To append include projectId and "
          + "expected projectRevision. listProjects returns heads. openProject with projectId and projectRevision "
          + "returns an independent working model. Definitions only. External E300 files require a portable case. "
          + "For get/inspect/delete: 'modelId'.") String modelJson) {
    String policyBlocked = enforceToolAccess("manageModel");
    if (policyBlocked != null) {
      return policyBlocked;
    }
    try {
      return standardizeResponse("manageModel", ModelRegistry.run(modelJson), "general");
    } catch (Exception e) {
      return errorJson("Model registry operation failed: " + e.getMessage());
    } finally {
      McpRequestContext.clear();
    }
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Helpers
  // ═══════════════════════════════════════════════════════════════════════════

  private static final com.google.gson.Gson GSON_PRETTY = new com.google.gson.GsonBuilder().setPrettyPrinting()
      .serializeSpecialFloatingPointValues().create();

  /** Contract fields that should not be duplicated into the canonical data block. */
  private static final java.util.Set<String> CONTRACT_FIELDS = new java.util.HashSet<String>(java.util.Arrays
      .asList("apiVersion", "status", "tool", "data", "provenance", "validation", "qualityGate", "warnings", "errors"));

  /**
   * Enforces shared MCP server policy for a tool invocation.
   *
   * <p>
   * This is the single choke point every {@code @Tool} method calls first, so it is also where the transport-resolved
   * caller identity is bound to {@link neqsim.mcp.runners.McpRequestContext}. Governance then evaluates a real
   * principal instead of a null credential.
   * </p>
   *
   * <p>
   * The binding is thread-local, so every caller must release it again. Tool methods do that in a {@code finally} block
   * around their body; when access is denied the body never runs, so the binding is released here instead. Without this
   * a pooled HTTP worker thread would keep the previous caller's credential and subject resident between requests.
   * </p>
   *
   * @param toolName the MCP tool name
   * @return null if execution may continue, otherwise a standardized blocked response
   */
  private String enforceToolAccess(String toolName) {
    if (identityResolver != null) {
      identityResolver.bindCurrentPrincipal();
    }
    String blocked = IndustrialProfile.enforceAccess(toolName);
    if (blocked == null) {
      return null;
    }
    try {
      return standardizeResponse(toolName, blocked, "policy");
    } finally {
      McpRequestContext.clear();
    }
  }

  /**
   * Resolves a process-definition argument that may be a registered model handle.
   *
   * @param processJsonOrModelId inline process JSON, or a modelId from {@code manageModel}
   * @return the process definition JSON
   */
  private static String resolveModel(String processJsonOrModelId) {
    return ModelRegistry.resolve(processJsonOrModelId);
  }

  /**
   * Converts any runner response into the standard MCP response envelope while preserving legacy top-level fields for
   * backwards compatibility.
   *
   * @param toolName the MCP tool name
   * @param resultJson raw JSON returned by a runner
   * @param context engineering validation context
   * @return standardized response JSON
   */
  static String standardizeResponse(String toolName, String resultJson, String context) {
    try {
      JsonElement parsed = JsonParser.parseString(resultJson);
      JsonObject result;
      if (parsed.isJsonObject()) {
        result = parsed.getAsJsonObject();
      } else {
        result = new JsonObject();
        result.addProperty("status", "success");
        result.add("data", parsed);
      }

      if (!result.has("status")) {
        result.addProperty("status", "success");
      }
      if ("validateInput".equals(toolName) && result.has("valid")) {
        boolean valid = result.get("valid").getAsBoolean();
        boolean hasIssues = result.has("issues") && result.getAsJsonArray("issues").size() > 0;
        String verdict = valid ? (hasIssues ? "warning" : "passed") : "failed";
        String summary = valid ? (hasIssues ? "Input passed preflight with warnings" : "Input passed preflight")
            : "Input rejected during preflight";
        result.add("validation", ApiEnvelope.validationStatus(valid, "preflight", summary));
        result.add("qualityGate", ApiEnvelope.qualityGate(verdict, summary, true));
      }
      normalizeValidationField(result, context);
      ensureDataBlock(result);
      ApiEnvelope.applyStandardFields(result, toolName, null, null, null);
      ensureWarningsArray(result);
      if (neqsim.mcp.runners.ResponseSizeGuard.enforce(result, toolName) || result.has("fullReport")
          || result.has("drawio")) {
        return neqsim.mcp.runners.ResponseSizeGuard.compactJson(result);
      }
      // Preserve explicit null oil properties when only the component split is available.
      if ("characterizeFluid".equals(toolName)) {
        return result.toString();
      }
      String pretty = GSON_PRETTY.toJson(result);
      int maxBytes = neqsim.mcp.runners.ResponseSizeGuard.getMaxBytes();
      return maxBytes > 0 && pretty.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > maxBytes
          ? neqsim.mcp.runners.ResponseSizeGuard.compactJson(result)
          : pretty;
    } catch (Exception e) {
      JsonObject error = new JsonObject();
      error.addProperty("apiVersion", ApiEnvelope.API_VERSION);
      error.addProperty("status", "error");
      error.addProperty("tool", toolName);
      error.addProperty("message", "Failed to standardize tool response: " + e.getMessage());
      error.addProperty("rawResponse", resultJson);
      error.add("data", new JsonObject());
      error.add("validation",
          ApiEnvelope.validationStatus(false, "server", "Failed to standardize tool response: " + e.getMessage()));
      error.add("qualityGate", ApiEnvelope.qualityGate("failed", "Response standardization failed", true));
      error.add("warnings", new JsonArray());
      neqsim.mcp.runners.ResponseSizeGuard.enforce(error, toolName);
      return neqsim.mcp.runners.ResponseSizeGuard.compactJson(error);
    }
  }

  /**
   * Moves legacy primitive validation fields aside so the standard validation object can be added.
   *
   * @param result response object to normalize
   * @param context engineering validation context
   */
  private static void normalizeValidationField(JsonObject result, String context) {
    if (result.has("validation") && !result.get("validation").isJsonObject()) {
      result.add("legacyValidation", result.get("validation"));
      result.remove("validation");
    }
    if (!result.has("validation")) {
      boolean success = result.has("status") && "success".equals(result.get("status").getAsString());
      result.add("validation", ApiEnvelope.validationStatus(success, context,
          success ? "Server response normalized" : "Tool returned a non-success status"));
    }
  }

  /**
   * Ensures every response has a canonical data block.
   *
   * @param result response object to update
   */
  private static void ensureDataBlock(JsonObject result) {
    if (result.has("data")) {
      return;
    }
    JsonObject data = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : result.entrySet()) {
      if (!CONTRACT_FIELDS.contains(entry.getKey())) {
        data.add(entry.getKey(), entry.getValue().deepCopy());
      }
    }
    result.add("data", data);
  }

  /**
   * Ensures the warnings field is always an array.
   *
   * @param result response object to update
   */
  private static void ensureWarningsArray(JsonObject result) {
    if (!result.has("warnings") || !result.get("warnings").isJsonArray()) {
      result.add("warnings", new JsonArray());
    }
  }

  /**
   * Finds the public MCP tool method that called a helper.
   *
   * @return inferred tool method name, or {@code unknown}
   */
  private static String currentToolName() {
    StackTraceElement[] stack = Thread.currentThread().getStackTrace();
    for (StackTraceElement element : stack) {
      if (NeqSimTools.class.getName().equals(element.getClassName()) && !isHelperMethod(element.getMethodName())) {
        return element.getMethodName();
      }
    }
    return "unknown";
  }

  /**
   * Checks if a stack-trace method belongs to the helper layer.
   *
   * @param methodName method name from a stack trace
   * @return true if the method is an internal helper
   */
  private static boolean isHelperMethod(String methodName) {
    return "currentToolName".equals(methodName) || "isHelperMethod".equals(methodName) || "errorJson".equals(methodName)
        || "withAutoValidation".equals(methodName) || "appendAutoValidationFailure".equals(methodName)
        || "standardizeResponse".equals(methodName) || "normalizeValidationField".equals(methodName)
        || "ensureDataBlock".equals(methodName) || "ensureWarningsArray".equals(methodName)
        || "enforceToolAccess".equals(methodName);
  }

  /**
   * Wraps a calculation result with automatic engineering validation when enabled.
   *
   * <p>
   * If {@link IndustrialProfile#isAutoValidationEnabled()} is true, this method appends a {@code "validation"} block to
   * the result JSON. This enforces the review's requirement that validation be unavoidable, not optional.
   * </p>
   *
   * @param resultJson the raw calculation result JSON
   * @param context the validation context (process, compressor, pipeline, etc.)
   * @return the original JSON with validation appended, or unchanged if validation is off
   */
  static String withAutoValidation(String resultJson, String context) {
    if (!IndustrialProfile.isAutoValidationEnabled()) {
      return resultJson;
    }
    try {
      JsonObject result = JsonParser.parseString(resultJson).getAsJsonObject();
      // Only validate successful results
      if (result.has("status") && "success".equals(result.get("status").getAsString())) {
        String validationJson = EngineeringValidator.validate(resultJson, context);
        JsonObject validation = JsonParser.parseString(validationJson).getAsJsonObject();
        result.add("autoValidation", validation);
      }
      return GSON_PRETTY.toJson(result);
    } catch (Exception e) {
      return appendAutoValidationFailure(resultJson, e.getMessage());
    }
  }

  /**
   * Adds an auto-validation failure block to a calculation result.
   *
   * @param resultJson the calculation response JSON
   * @param message the validation failure message
   * @return result JSON with an {@code autoValidation} failure block where possible
   */
  private static String appendAutoValidationFailure(String resultJson, String message) {
    try {
      JsonObject result = JsonParser.parseString(resultJson).getAsJsonObject();
      JsonObject validation = ApiEnvelope.validationStatus(false, "auto_validation",
          "Automatic engineering validation failed: " + message);
      result.add("autoValidation", validation);
      return GSON_PRETTY.toJson(result);
    } catch (Exception ignored) {
      return resultJson;
    }
  }
}
