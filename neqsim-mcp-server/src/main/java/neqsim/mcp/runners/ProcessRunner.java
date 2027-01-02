package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ProcessResult;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.costestimation.equipmentlist.EquipmentList;
import neqsim.process.design.AutoSizeable;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.CommissioningCheck;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.CommissioningReport;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.StageApplication;
import neqsim.process.equipment.heatexchanger.AirCooler;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.FiredHeater;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchangerInterface;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;
import neqsim.process.processmodel.SimulationResult;
import neqsim.process.processmodel.diagram.DrawioPfdExporter;
import neqsim.process.mechanicaldesign.compressor.CompressorMechanicalDesign;

/**
 * Stateless process simulation runner for MCP integration.
 *
 * <p>
 * Accepts a JSON process definition, optionally pre-validates it using {@link Validator}, then builds and runs either a
 * {@link ProcessSystem} using {@link ProcessSystem#fromJsonAndRun(String)} or a multi-area {@link ProcessModel} when
 * the JSON contains a top-level {@code areas} object. Returns the simulation result as a JSON string in the standard
 * envelope format.
 * </p>
 *
 * <h2>Input JSON Format:</h2>
 *
 * <pre>{@code { "fluid": { "model": "SRK", "temperature": 298.15, "pressure": 50.0, "mixingRule":
 * "classic", "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05} }, "process": [
 * {"type": "Stream", "name": "feed", "properties": {"flowRate": [50000.0, "kg/hr"]}}, {"type":
 * "Separator", "name": "HP Sep", "inlet": "feed"}, {"type": "Compressor", "name": "Comp", "inlet":
 * "HP Sep.gasOut", "properties": {"outletPressure": [80.0, "bara"]}} ] } }</pre>
 *
 * @author Even Solbraa @version 1.0
 */
public class ProcessRunner {

  /** JSON serializer configured for readable output and special floating-point values. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Issue codes that are found in the solved process and decide the quality gate, with the validation phase that is
   * reported for each.
   */
  private static final Map<String, String> SOLVED_PROCESS_PHASES = Map.ofEntries(
      Map.entry(ProcessValidator.NON_POSITIVE_PRESSURE, "streamPressure"),
      Map.entry("VALVE_PRESSURE_RISE", "valvePressure"), Map.entry("EJECTOR_BREAKDOWN", "ejectorPressure"),
      Map.entry(Validator.SINGLE_PHASE_PIPE_MODEL, "pipePhases"),
      Map.entry(Validator.HX_TEMPERATURE_CROSS, "exchangerTemperatures"),
      Map.entry(ProcessValidator.PUMP_CAVITATION, "pumpSuction"),
      Map.entry(ProcessValidator.PUMP_NPSH_MARGIN, "pumpSuction"),
      Map.entry(Validator.PIPE_NO_PRESSURE_LEFT, "pipePressure"),
      Map.entry(Validator.PIPE_NOT_CONVERGED, "pipeConvergence"),
      Map.entry(ProcessValidator.MISSING_HEAT_CAPACITY, "heatCapacity"),
      Map.entry(ProcessValidator.DENSE_CO2_DENSITY, "denseCo2Density"),
      Map.entry(ProcessValidator.SOLVENT_DEGRADATION, "solventTemperature"),
      Map.entry(ProcessValidator.AMINE_LOADING, "amineLoading"),
      Map.entry(ProcessValidator.SAFETY_VALVE, "safetyValve"),
      Map.entry(ProcessValidator.ELECTROLYZER_NEEDS_HEAT, "electrolyzerVoltage"),
      Map.entry(ProcessValidator.SOLID_EXPECTED, "solidFormation"));

  /**
   * Private constructor — all methods are static.
   */
  private ProcessRunner() {
  }

  /**
   * Runs a process simulation from a JSON definition string.
   *
   * <p>
   * Delegates to {@link ProcessSystem#fromJsonAndRun(String)} and returns the result in the standard JSON envelope
   * format with status, report, and any warnings or errors.
   * </p>
   *
   * @param json the JSON process definition
   * @return a JSON string with the simulation result
   */
  public static String run(String json) {
    return validateAndRun(json);
  }

  /**
   * Validates and then runs a process simulation.
   *
   * <p>
   * First performs pre-flight validation using {@link Validator}. If validation finds errors, returns them without
   * running the simulation. If only warnings are found, proceeds with the simulation and includes the validation
   * warnings in the response.
   * </p>
   *
   * @param json the JSON process definition
   * @return a JSON string with validation issues and/or simulation results
   */
  public static String validateAndRun(String json) {
    return validateAndRun(json, null, null);
  }

  /**
   * Runs the public validation and sizing path, optionally retaining the live single-area process for transient use.
   *
   * @param json process request
   * @param solvedProcess receiver for the live initialized flowsheet
   * @return standard response envelope
   */
  static String validateAndRun(String json, Consumer<ProcessSystem> solvedProcess) {
    return validateAndRun(json, solvedProcess, null);
  }

  /**
   * Runs the public validation and sizing path, optionally retaining the live single-area process or multi-area model
   * for transient use.
   *
   * @param json process request
   * @param solvedProcess receiver for the live initialized single-area flowsheet
   * @param solvedModel receiver for the live initialized multi-area model
   * @return standard response envelope
   */
  static String validateAndRun(String json, Consumer<ProcessSystem> solvedProcess, Consumer<ProcessModel> solvedModel) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide a valid JSON process definition with 'fluid' and 'process' blocks");
    }

    String resolved = resolveJsonInput(json);
    String resolvedTrim = resolved == null ? "" : resolved.trim();
    if (resolvedTrim.isEmpty() || (resolvedTrim.charAt(0) != '{' && resolvedTrim.charAt(0) != '[')) {
      return errorJson("INPUT_ERROR", "Process input is neither valid JSON nor a readable .json file",
          "Pass inline process JSON, or an absolute path to an existing UTF-8 .json file "
              + "(<= 25 MB, name ending in .json) containing the process definition.");
    }

    long startTime = System.currentTimeMillis();
    String normalizedJson = normalizeProcessJson(resolved);

    if (solvedProcess == null && solvedModel == null && resolvedTrim.contains("\"nodes\"")
        && resolvedTrim.contains("\"elements\"")) {
      try {
        JsonObject input = JsonParser.parseString(resolvedTrim).getAsJsonObject();
        if (input.has("nodes") && input.has("elements") && !input.has("process") && !input.has("areas")) {
          JsonObject report = JsonParser
              .parseString(neqsim.process.equipment.network.WellNetworkJsonSolver.solve(resolvedTrim))
              .getAsJsonObject();
          boolean ok = "success".equals(report.get("status").getAsString());
          boolean fallback = false;
          if (ok) {
            for (com.google.gson.JsonElement element : report.getAsJsonArray("elements")) {
              fallback = fallback || element.getAsJsonObject().has("fallbackReason");
            }
          }
          ApiEnvelope.applyStandardFields(report, "runProcess", null, null,
              fallback ? ApiEnvelope.qualityGate("warning", "An element did not use its selected hydraulic model", true)
                  : ApiEnvelope.qualityGate(ok ? "passed" : "failed", ok ? "Network converged" : "Network solve failed",
                      true));
          return GSON.toJson(report);
        }
      } catch (RuntimeException ex) {
        return errorJson("NETWORK_INPUT_ERROR", ex.getMessage(), "Check the well-network example");
      }
    }
    // Pre-validate
    String validationJson = Validator.validate(normalizedJson);
    JsonObject validation = JsonParser.parseString(validationJson).getAsJsonObject();

    if (!validation.get("valid").getAsBoolean()) {
      // Return validation errors without running
      JsonObject result = new JsonObject();
      result.addProperty("status", "error");
      result.addProperty("phase", "validation");
      result.add("validation", validation);
      addProcessDefinition(result, normalizedJson);
      ApiEnvelope.applyStandardFields(result, "runProcess", null, validation,
          ApiEnvelope.qualityGate("failed", "Pre-flight validation failed", true));
      return GSON.toJson(result);
    }

    // Run simulation
    try {
      JsonArray valIssues = validation.getAsJsonArray("issues");
      JsonObject definition = JsonParser.parseString(normalizedJson).getAsJsonObject();
      if (definition.has("areas") && definition.get("areas").isJsonObject()) {
        return runProcessModel(normalizedJson, startTime, true, valIssues, definition, solvedModel);
      }
      return runProcessSystem(normalizedJson, startTime, true, valIssues, definition, solvedProcess);
    } catch (Exception e) {
      return errorJson("SIMULATION_ERROR", "Process simulation failed: " + e.getMessage(),
          "Retrieve getSchema(run_process,input) and a matching process example, then check plural 'inlets', "
              + "unit.port references, forward recycle references, named fluidRef values, and area/interAreaLinks wiring. "
              + "After repair, validateInput and rerun; inspect convergence warnings and balance evidence.");
    }
  }

  /**
   * Expose the solved mixer's active-inlet check without treating intentional letdown as a build failure.
   *
   * @param process solved process
   * @param prefix optional area name and separator
   * @param warnings destination for non-blocking warnings
   */
  private static void warnMixerLetdown(ProcessSystem process, String prefix, Consumer<String> warnings) {
    if (process == null) {
      return;
    }
    Map<StreamInterface, String> portNames = null;
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!(unit instanceof Mixer)) {
        continue;
      }
      Mixer mixer = (Mixer) unit;
      if (!mixer.isPressureMismatch()) {
        continue;
      }
      // Different separators may all call their outlet "liquidOutStream". Resolve by identity
      // only when a warning is needed, once per process even if several mixers are affected.
      if (portNames == null) {
        Map<StreamInterface, String> names = new IdentityHashMap<>();
        JsonProcessExporter.indexStreams(process).forEach((ref, stream) -> names.put(stream, ref));
        portNames = names;
      }
      List<String> inlets = new ArrayList<>();
      for (StreamInterface inlet : mixer.getInletStreams()) {
        if (inlet.getFlowRate("kg/hr") > mixer.getMinimumFlow()) {
          inlets.add(portNames.getOrDefault(inlet, inlet.getName()) + " (" + inlet.getPressure("bara") + " bara)");
        }
      }
      warnings.accept(prefix + "MIXER_PRESSURE_MISMATCH: " + mixer.getName() + " mixes " + String.join(", ", inlets)
          + " at the lowest inlet pressure of " + mixer.getMinInletPressure() + " bara (tolerance "
          + mixer.getPressureMismatchTolerance() + " bar). Check upstream pressures or add explicit letdown valves.");
    }
  }

  /**
   * Runs a process simulation and returns a typed result.
   *
   * <p>
   * This is the typed counterpart to {@link #run(String)}. It accepts a JSON string (same format) but returns a typed
   * {@link ApiEnvelope} with a {@link ProcessResult} payload for direct Java consumers.
   * </p>
   *
   * @param json the JSON process definition
   * @return an ApiEnvelope containing the ProcessResult on success, or errors on failure
   */
  public static ApiEnvelope<ProcessResult> runTyped(String json) {
    if (json == null || json.trim().isEmpty()) {
      return typedError("INPUT_ERROR", "JSON input is null or empty",
          "Provide a valid JSON process definition with 'fluid' and 'process' blocks");
    }

    try {
      String normalizedJson = normalizeProcessJson(resolveJsonInput(json));
      if (isProcessModelJson(normalizedJson)) {
        return runTypedProcessModel(normalizedJson);
      }

      SimulationResult simResult = ProcessSystem.fromJsonAndRun(normalizedJson);

      if (simResult.isError()) {
        java.util.List<neqsim.mcp.model.DiagnosticIssue> issues = new java.util.ArrayList<neqsim.mcp.model.DiagnosticIssue>();
        for (SimulationResult.ErrorDetail err : simResult.getErrors()) {
          issues.add(neqsim.mcp.model.DiagnosticIssue.error(err.getCode(), err.getMessage(), err.getRemediation()));
        }
        return ApiEnvelope.<ProcessResult>errors(issues).withTool("runProcess");
      }

      SimulationResult.ErrorDetail blocking = firstBlockingBuildWarning(simResult);
      if (blocking != null) {
        return typedError(blocking.getCode(), blocking.getMessage(), blocking.getRemediation());
      }

      ProcessSystem process = simResult.getProcessSystem();
      List<Validator.Issue> solvedIssues = Validator.solvedProcessIssues(process);
      if (!solvedIssues.isEmpty() && "error".equals(solvedIssues.get(0).severity)) {
        Validator.Issue issue = solvedIssues.get(0);
        return typedError(issue.code, issue.message, issue.remediation);
      }
      String name = process != null ? process.getName() : "unknown";
      String reportJson = simResult.getReportJson();

      ProcessResult result = new ProcessResult(name, process, reportJson);
      ResultProvenance provenance = ResultProvenance.forProcess(extractModel(normalizedJson),
          extractMixingRule(normalizedJson), extractEquipmentCount(normalizedJson));
      provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runProcess"));
      provenance.addValidationPassed("Process simulation completed");
      UnsolvedUnits unsolved = UnsolvedUnits.of(process);
      provenance.setConverged(unsolved.isEmpty());

      ApiEnvelope<ProcessResult> envelope = ApiEnvelope.success(result).withProvenance(provenance)
          .withTool("runProcess").withValidation(typedValidation(unsolved, "Typed process execution completed"))
          .withQualityGate(typedQualityGate(unsolved, solvedIssues, "Process simulation completed"));

      for (String warning : simResult.getWarnings()) {
        envelope.addWarning(warning);
      }

      warnMixerLetdown(process, "", envelope::addWarning);
      unsolved.getWarnings().forEach(envelope::addWarning);
      solvedIssues.forEach(issue -> envelope.addWarning(issue.code + ": " + issue.message));
      return envelope;
    } catch (Exception e) {
      return typedError("SIMULATION_ERROR", "Process simulation failed: " + e.getMessage(),
          "Use Validator.validate() first, then compare the definition with getSchema(run_process,input) and "
              + "the mixer-splitter-recycle example. Check inlet ports, forward references, named fluids, and area links.");
    }
  }

  /**
   * Builds the validation block of a typed result. Estimated column products are not valid results.
   *
   * @param unsolved units that did not converge
   * @param completedMessage message for a usable result
   * @return validation block
   */
  private static JsonObject typedValidation(UnsolvedUnits unsolved, String completedMessage) {
    return unsolved.hasEstimatedProducts() ? ApiEnvelope.validationStatus(false, "convergence", unsolved.getSummary())
        : ApiEnvelope.validationStatus(true, "simulation", completedMessage);
  }

  /**
   * Builds the quality gate of a typed result with the same verdicts as the JSON response.
   *
   * @param unsolved units that did not converge
   * @param solvedWarnings warnings from the checks of the solved process
   * @param completedSummary summary when every unit converged
   * @return quality gate block
   */
  private static JsonObject typedQualityGate(UnsolvedUnits unsolved, List<Validator.Issue> solvedWarnings,
      String completedSummary) {
    if (unsolved.isEmpty()) {
      for (Validator.Issue issue : solvedWarnings) {
        if (solvedPhase(issue.code) != null) {
          return ApiEnvelope.qualityGate("warning", issue.message, true);
        }
      }
    }
    if (unsolved.isEmpty()) {
      return ApiEnvelope.qualityGate("passed", completedSummary, true);
    }
    return ApiEnvelope.qualityGate(unsolved.hasEstimatedProducts() ? "failed" : "warning", unsolved.getSummary(), true);
  }

  /**
   * Creates a typed process error envelope with tool metadata.
   *
   * @param code the diagnostic code
   * @param message the diagnostic message
   * @param remediation the remediation hint
   * @return typed process error envelope
   */
  private static ApiEnvelope<ProcessResult> typedError(String code, String message, String remediation) {
    return ApiEnvelope.<ProcessResult>error(code, message, remediation).withTool("runProcess");
  }

  /**
   * Runs a normalized single-area process-system JSON definition.
   *
   * @param normalizedJson the normalized JSON process definition
   * @param startTime the wall-clock start time in milliseconds
   * @param preValidationPassed true if {@link Validator} was already run successfully
   * @param validationIssues optional validation issues to include in the response
   * @param request normalized process request with optional output selection
   * @param solvedProcess optional receiver for the initialized single-area process
   * @return JSON response containing simulation status, report, warnings, and provenance
   */
  private static String runProcessSystem(String normalizedJson, long startTime, boolean preValidationPassed,
      JsonArray validationIssues, JsonObject request, Consumer<ProcessSystem> solvedProcess) {
    SimulationResult result = ProcessSystem.fromJsonAndRun(normalizedJson);
    SimulationResult.ErrorDetail blocking = firstBlockingBuildWarning(result);
    if (blocking instanceof PipePressureFailure) {
      return errorJson(java.util.Collections.singletonList(blocking), null);
    }
    if (blocking != null) {
      return errorJson(blocking.getCode(), blocking.getMessage(), blocking.getRemediation());
    }
    String simJson = result.toJson();

    String model = extractModel(normalizedJson);
    String mixingRule = extractMixingRule(normalizedJson);
    int equipCount = extractEquipmentCount(normalizedJson);
    ResultProvenance provenance = ResultProvenance.forProcess(model, mixingRule, equipCount);
    provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runProcess"));
    provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
    provenance.setConverged(!result.isError());

    if (preValidationPassed) {
      provenance.addValidationPassed("Pre-flight validation passed");
    }
    if (!result.isError()) {
      provenance.addValidationPassed("Process simulation completed");
    }
    for (String warning : result.getWarnings()) {
      provenance.addLimitation("Warning: " + warning);
    }
    addValidationIssueLimitations(provenance, validationIssues);

    JsonObject simObj = JsonParser.parseString(simJson).getAsJsonObject();
    String responseProcessJson = normalizedJson;
    UnsolvedUnits unsolved = null;
    if (!result.isError() && result.getProcessSystem() != null) {
      ProcessSystem process = result.getProcessSystem();
      JsonObject autoSizing = applyAutoSizing(process, normalizedJson);
      if (autoSizing != null) {
        simObj.add("autoSizing", autoSizing);
        if (autoSizing.get("sizedCount").getAsInt() > 0) {
          process.run();
          refreshProcessReport(simObj, process);
        }
      }
      JsonObject antiSurgeSystems = applyAntiSurgeSystems(process, normalizedJson, null);
      if (antiSurgeSystems != null) {
        simObj.add("antiSurgeSystems", antiSurgeSystems);
        if (antiSurgeSystems.get("generatedScreeningMapCount").getAsInt() > 0) {
          process.run();
          refreshProcessReport(simObj, process);
        }
      }
      Consumer<String> addWarning = warning -> {
        if (!simObj.has("warnings")) {
          simObj.add("warnings", new JsonArray());
        }
        simObj.getAsJsonArray("warnings").add(warning);
        provenance.addLimitation(warning);
      };
      warnMixerLetdown(process, "", addWarning);
      // Autosizing and anti-surge maps rerun the process above, so convergence is read only now.
      unsolved = UnsolvedUnits.of(process);
      provenance.setConverged(unsolved.isEmpty());
      unsolved.getWarnings().forEach(addWarning);
      addUnsolvedUnits(simObj, unsolved);
      for (Validator.Issue issue : Validator.solvedProcessIssues(process)) {
        validationIssues.add(issue.toJson());
        if (ProcessValidator.VALVE_XT_DEFAULT.equals(issue.code)
            || ProcessValidator.SOLID_EXPECTED.equals(issue.code)) {
          addWarning.accept(issue.code + ": " + issue.message);
        } else {
          provenance.addLimitation(issue.message);
        }
      }
      if (!unsolved.isEmpty() || !process.getFailedMassBalance().isEmpty()) {
        for (Validator.Issue issue : Validator.emptyFeedIssues(process)) {
          validationIssues.add(issue.toJson());
          addWarning.accept(issue.code + ": " + issue.message);
        }
      }
      if (request.has("reliefCases")) {
        simObj.add("reliefCases", processReliefCases(request, process, null));
        copyReliefWarnings(simObj);
      }
      attachProcessDesignData(simObj, process, request);
      if (request.has("includeDrawio") && request.get("includeDrawio").getAsBoolean()) {
        simObj.add("drawio",
            ProcessDrawing.export(new DrawioPfdExporter(process),
                process.solved() && process.getRunStatus().isCompleted() && process.getRunStatus().isSuccess(),
                readBoolean(request, "allowDrawioWarnings", false)));
      }
      JsonProcessExporter exporter = new JsonProcessExporter();
      responseProcessJson = exportCanonicalProcess(exporter, process, normalizedJson);
      if (solvedProcess != null) {
        solvedProcess.accept(process);
      }
      if (OperatingReport.requested(request)) {
        JsonObject report = OperatingReport.build(process, exporter, request);
        simObj.add("operatingReport", report);
        copyOperatingWarnings(simObj, report, "");
      }
    }
    addValidationIssues(simObj, validationIssues);
    simObj.add("provenance", GSON.toJsonTree(provenance));
    addProcessDefinition(simObj, responseProcessJson);
    ensureProcessDataBlock(simObj);
    applyProcessValidation(simObj, provenance, preValidationPassed, validationIssues, result.isError(), unsolved);
    FullProcessReport.attachIfRequested(request, simObj,
        FullProcessReport.wantsEquipment(request) && result.isSuccess() && result.getProcessSystem() != null
            ? new EquipmentList(result.getProcessSystem())
            : null);
    return GSON.toJson(simObj);
  }

  /**
   * Checks convergence of a multi-area model. A model with one area has no boundary streams to iterate on, so its units
   * decide alone.
   *
   * @param model model after its last run
   * @param unsolved units that did not converge
   * @return true when the units and the area boundaries converged
   */
  private static boolean isModelSolved(ProcessModel model, UnsolvedUnits unsolved) {
    return unsolved.isEmpty() && (model.isModelConverged() || model.size() <= 1);
  }

  /**
   * Lists unsolved units in the response. The field is left out when every unit converged.
   *
   * @param response process response to extend
   * @param unsolved units that did not converge
   */
  private static void addUnsolvedUnits(JsonObject response, UnsolvedUnits unsolved) {
    if (!unsolved.isEmpty()) {
      response.add("unsolvedUnits", unsolved.toJson());
    }
  }

  /**
   * Reports execution and the configured unit mass-balance checks in the public response.
   *
   * @param simObj response containing the unit report
   * @param provenance simulation provenance
   * @param preValidationPassed whether preflight passed
   * @param validationIssues preflight issues
   * @param simulationFailed whether execution failed
   */
  static void applyProcessValidation(JsonObject simObj, ResultProvenance provenance, boolean preValidationPassed,
      JsonArray validationIssues, boolean simulationFailed) {
    applyProcessValidation(simObj, provenance, preValidationPassed, validationIssues, simulationFailed, null);
  }

  /**
   * Reports execution, unit convergence and the configured unit mass-balance checks in the public response.
   *
   * <p>
   * Estimated column products fail the gate, because they are not a separation result. Any other unsolved unit gives
   * the verdict {@code warning}: its numbers can be close to the solution, but the caller has to check them.
   * </p>
   *
   * @param simObj response containing the unit report
   * @param provenance simulation provenance
   * @param preValidationPassed whether preflight passed
   * @param validationIssues preflight issues
   * @param simulationFailed whether execution failed
   * @param unsolved units that did not converge, or {@code null} when convergence was not checked
   */
  private static void applyProcessValidation(JsonObject simObj, ResultProvenance provenance,
      boolean preValidationPassed, JsonArray validationIssues, boolean simulationFailed, UnsolvedUnits unsolved) {
    JsonObject validation = buildProcessValidationBlock(preValidationPassed, validationIssues);
    JsonObject report = simObj.has("report") && simObj.get("report").isJsonObject() ? simObj.getAsJsonObject("report")
        : null;
    boolean balanceFailed = report != null && report.has("massBalanceEvidence")
        && report.getAsJsonObject("massBalanceEvidence").get("failedUnitCount").getAsInt() > 0;
    String summary = simulationFailed ? "Process simulation returned errors" : "Process simulation completed";
    boolean unitsUnsolved = unsolved != null && !unsolved.isEmpty();
    boolean productsEstimated = unitsUnsolved && unsolved.hasEstimatedProducts();
    if (unitsUnsolved && !simulationFailed) {
      summary = unsolved.getSummary();
      if (productsEstimated) {
        validation = ApiEnvelope.validationStatus(false, "convergence", summary);
        validation.add("issues", validationIssues != null ? validationIssues : new JsonArray());
      }
    }
    if (balanceFailed) {
      summary = "One or more units failed the configured mass-balance threshold" + describeEmptyFeeds(validationIssues);
      validation = ApiEnvelope.validationStatus(false, "massBalance", summary);
      validation.add("issues", validationIssues != null ? validationIssues : new JsonArray());
    }
    JsonObject solvedIssue = firstSolvedProcessIssue(validationIssues);
    boolean solvedIssueFailed = solvedIssue != null && "error".equals(solvedIssue.get("severity").getAsString());
    if (solvedIssueFailed) {
      summary = solvedIssue.get("message").getAsString();
      validation = ApiEnvelope.validationStatus(false, solvedPhase(solvedIssue.get("code").getAsString()), summary);
      validation.add("issues", validationIssues);
    } else if (solvedIssue != null && !simulationFailed && !balanceFailed && !unitsUnsolved) {
      summary = solvedIssue.get("message").getAsString();
    }
    JsonObject unusedField = firstUnusedField(validationIssues);
    if (unusedField != null && solvedIssue == null && !simulationFailed && !balanceFailed && !unitsUnsolved) {
      summary = unusedField.get("message").getAsString();
    }
    boolean failed = simulationFailed || balanceFailed || solvedIssueFailed || productsEstimated;
    String verdict = failed ? "failed"
        : unitsUnsolved || solvedIssue != null || unusedField != null ? "warning" : "passed";
    ApiEnvelope.applyStandardFields(simObj, "runProcess", provenance, validation,
        ApiEnvelope.qualityGate(verdict, summary, true));
  }

  /**
   * Finds the first warning about a field that was ignored before the calculation.
   *
   * @param validationIssues all validation findings
   * @return the first issue about an unused field, or null
   */
  private static JsonObject firstUnusedField(JsonArray validationIssues) {
    if (validationIssues != null) {
      for (JsonElement element : validationIssues) {
        JsonObject issue = element.getAsJsonObject();
        if (isUnusedField(issue)) {
          return issue;
        }
      }
    }
    return null;
  }

  /**
   * Identifies a pre-flight warning about an unused field that should lower a passed gate.
   *
   * @param issue validation finding
   * @return true for an unknown field of a fluid, a block, an area or the top of the definition
   */
  private static boolean isUnusedField(JsonObject issue) {
    return issue.has("code") && Set.of("UNKNOWN_PROCESS_FLUID_FIELD", Validator.UNKNOWN_PROCESS_FIELD)
        .contains(issue.get("code").getAsString());
  }

  /**
   * Adds the feeds without flow to the summary of an open mass balance, because they are the likely cause.
   *
   * @param validationIssues all issues of the response, or {@code null}
   * @return text to append, empty when every feed has flow
   */
  private static String describeEmptyFeeds(JsonArray validationIssues) {
    StringBuilder text = new StringBuilder();
    if (validationIssues != null) {
      for (JsonElement element : validationIssues) {
        JsonObject issue = element.getAsJsonObject();
        if (issue.has("code") && ProcessValidator.EMPTY_FEED.equals(issue.get("code").getAsString())) {
          text.append(". ").append(issue.get("message").getAsString());
        }
      }
    }
    return text.toString();
  }

  /**
   * Finds the check of the solved process that an issue belongs to.
   *
   * @param code issue code
   * @return name of the check, or {@code null} when the issue does not decide the quality gate
   */
  private static String solvedPhase(String code) {
    if (ProcessValidator.COMPRESSOR_NEAR_SURGE.equals(code)) {
      return null;
    }
    return Validator.DUTY_REMEDIATION.containsKey(code) ? "equipmentDuty" : SOLVED_PROCESS_PHASES.get(code);
  }

  /**
   * Finds the most serious issue that was found in the solved process. Issues from the check of the input are skipped,
   * because they do not decide the quality gate.
   *
   * @param validationIssues all issues of the response, or {@code null}
   * @return the first error, else the first warning, or {@code null} when the solved process has no issue
   */
  private static JsonObject firstSolvedProcessIssue(JsonArray validationIssues) {
    JsonObject firstWarning = null;
    if (validationIssues != null) {
      for (JsonElement element : validationIssues) {
        JsonObject issue = element.getAsJsonObject();
        if (issue.has("code") && solvedPhase(issue.get("code").getAsString()) != null) {
          if ("error".equals(issue.get("severity").getAsString())) {
            return issue;
          }
          firstWarning = firstWarning == null ? issue : firstWarning;
        }
      }
    }
    return firstWarning;
  }

  /**
   * Refreshes the physical report and its mass-balance evidence after a design rerun.
   *
   * @param response simulation result
   * @param process rerun process
   */
  private static void refreshProcessReport(JsonObject response, ProcessSystem process) {
    JsonElement report = parseJsonOrString(process.getReport_json());
    if (report.isJsonObject()) {
      report.getAsJsonObject().add("massBalanceEvidence", SimulationResult.buildMassBalanceEvidence(process));
    }
    response.add("report", report);
  }

  /**
   * Attaches design, capacity-utilization, and bottleneck reports for a completed process run.
   *
   * @param response process response object to mutate
   * @param process live process system after its final run
   * @param request normalized process definition
   */
  private static void attachProcessDesignData(JsonObject response, ProcessSystem process, JsonObject request) {
    response.add("designReport", designReport(process));
    process.applyMechanicalDesignCapacityConstraints();
    process.getAutomation().enableCapacityConstraints(true);
    response.addProperty("capacityBasis",
        "Enabled design gas volume flow where available, otherwise separator gas-load checks. Explicit checks remain active. Compressor power constraint is percent of available power.");
    response.add("utilizationSnapshot", parseJsonOrString(process.getAutomation().getUtilizationSnapshot()));
    response.add("bottleneckRanking",
        parseJsonOrString(process.getAutomation().getBottleneckRankingJson(process.getUnitOperations().size())));
    warnUnsizedEquipment(response, findUnsizedEquipment(process, request));
  }

  /**
   * Exports the live process and preserves request-level execution options that are not part of the flowsheet model.
   *
   * @param process live process system to export
   * @param exporter exporter retaining the stream identities
   * @param requestJson normalized request JSON
   * @return canonical, replayable process JSON
   */
  private static String exportCanonicalProcess(JsonProcessExporter exporter, ProcessSystem process,
      String requestJson) {
    JsonObject exported = exporter.toJsonObject(process);
    JsonObject request = JsonParser.parseString(requestJson).getAsJsonObject();
    retainTurbineConfiguration(request, exported);
    if (request.has("autoSizing")) {
      exported.add("autoSizing", request.get("autoSizing"));
    }
    if (request.has("antiSurgeSystems")) {
      exported.add("antiSurgeSystems", request.get("antiSurgeSystems"));
    }
    for (String key : new String[] {"controlPhilosophy", "highPressureTrip", "includeOperatingReport",
        "includeStreamSummary", "includeDesignReport", "maxDischargeTemperature_C", "reliefCases"}) {
      if (request.has(key)) {
        exported.add(key, request.get(key));
      }
    }
    return GSON.toJson(exported);
  }

  /**
   * Keep the builder-only turbine wiring in the replay definition. The generic exporter knows only its fuel inlet.
   *
   * @param request validated process definition
   * @param exported live process definition
   */
  private static void retainTurbineConfiguration(JsonObject request, JsonObject exported) {
    if (!request.has("process") || !exported.has("process")) {
      return;
    }
    for (JsonElement element : request.getAsJsonArray("process")) {
      JsonObject source = element.getAsJsonObject();
      if (!"GasTurbineUnit".equalsIgnoreCase(source.get("type").getAsString()) || !source.has("name")) {
        continue;
      }
      for (JsonElement item : exported.getAsJsonArray("process")) {
        JsonObject target = item.getAsJsonObject();
        if (source.get("name").equals(target.get("name"))
            && "GasTurbineUnit".equals(target.get("type").getAsString())) {
          for (String key : Validator.TURBINE_KEYS) {
            if (source.has(key)) {
              target.add(key, source.get(key));
            }
          }
          break;
        }
      }
    }
  }

  /**
   * Resolves relief screening inputs against the final solved area.
   *
   * @param request process request
   * @param system single-area process, if applicable
   * @param model multi-area process, if applicable
   * @return case results in the supplied order
   */
  private static JsonArray processReliefCases(JsonObject request, ProcessSystem system, ProcessModel model) {
    JsonArray results = new JsonArray();
    for (JsonElement entry : request.getAsJsonArray("reliefCases")) {
      JsonObject definition = entry.getAsJsonObject();
      ProcessSystem area = model == null ? system : model.get(requireString(definition, "area"));
      if (area == null || !area.solved() || !area.getRunStatus().isSuccess()
          || SimulationResult.buildMassBalanceEvidence(area).get("failedUnitCount").getAsInt() != 0) {
        throw new IllegalArgumentException("Relief case requires a solved, balanced process area");
      }
      results.add(ReliefRunner.fromProcess(area, definition));
    }
    return results;
  }

  /**
   * Copies the warnings of the relief cases to the reply level, with the load stream or vessel in front.
   *
   * @param response process response that contains the relief cases
   */
  private static void copyReliefWarnings(JsonObject response) {
    for (JsonElement element : response.getAsJsonArray("reliefCases")) {
      JsonObject reliefCase = element.getAsJsonObject();
      if (!reliefCase.has("warnings")) {
        continue;
      }
      if (!response.has("warnings")) {
        response.add("warnings", new JsonArray());
      }
      for (JsonElement warning : reliefCase.getAsJsonArray("warnings")) {
        response.getAsJsonArray("warnings")
            .add("Relief case " + reliefCase.get("source").getAsString() + ": " + warning.getAsString());
      }
    }
  }

  /**
   * Copies the warnings of the operating report to the reply level, so that they are seen without opening the report. A
   * pump that already has a warning with its suction head is not repeated.
   *
   * @param response process response to extend
   * @param report operating report of one flowsheet
   * @param prefix text before each warning, such as the area name, or an empty string
   */
  private static void copyOperatingWarnings(JsonObject response, JsonObject report, String prefix) {
    JsonArray found = report.getAsJsonArray("warnings");
    if (found.size() == 0) {
      return;
    }
    if (!response.has("warnings")) {
      response.add("warnings", new JsonArray());
    }
    JsonArray warnings = response.getAsJsonArray("warnings");
    List<String> present = new ArrayList<>();
    warnings.forEach(warning -> present.add(warning.getAsString()));
    for (JsonElement element : found) {
      String text = element.getAsString();
      // The report writes "name: reason", and the suction check writes "Pump 'name': reason".
      String detailed = prefix + "Pump '" + text.substring(0, text.lastIndexOf(": ")) + "': ";
      if (present.stream().noneMatch(warning -> warning.startsWith(detailed))) {
        warnings.add(prefix + text);
      }
    }
  }

  /**
   * Binds root anti-surge system definitions to physical units in one process area.
   *
   * @param process live process system containing the referenced topology
   * @param requestJson normalized root or area request JSON
   * @param areaName optional area name used for filtering and reporting
   * @return anti-surge configuration report, or {@code null} when no systems are requested for this area
   */
  private static JsonObject applyAntiSurgeSystems(ProcessSystem process, String requestJson, String areaName) {
    JsonObject root = JsonParser.parseString(requestJson).getAsJsonObject();
    if (!root.has("antiSurgeSystems") || !root.get("antiSurgeSystems").isJsonArray()) {
      return null;
    }
    JsonArray requestedSystems = root.getAsJsonArray("antiSurgeSystems");
    JsonArray systemReports = new JsonArray();
    int configuredCount = 0;
    int failedCount = 0;
    int generatedScreeningMapCount = 0;
    for (int systemIndex = 0; systemIndex < requestedSystems.size(); systemIndex++) {
      if (!requestedSystems.get(systemIndex).isJsonObject()) {
        failedCount++;
        systemReports.add(
            antiSurgeError("anti-surge system " + systemIndex, "System definition must be a JSON object", areaName));
        continue;
      }
      JsonObject systemDefinition = requestedSystems.get(systemIndex).getAsJsonObject();
      String configuredArea = getOptionalString(systemDefinition, "area", null);
      if (areaName != null) {
        if (configuredArea == null) {
          continue;
        }
        if (!areaName.equals(configuredArea)) {
          continue;
        }
      }
      String systemName = getOptionalString(systemDefinition, "name", "anti-surge system " + (systemIndex + 1));
      JsonObject systemReport = new JsonObject();
      systemReport.addProperty("name", systemName);
      if (areaName != null) {
        systemReport.addProperty("area", areaName);
      }
      systemReport.addProperty("certificationStatus", "NOT_CERTIFIED_FOR_PROTECTION");
      CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication(systemName);
      JsonArray stageReports = new JsonArray();
      int systemFailures = 0;
      if (!systemDefinition.has("stages") || !systemDefinition.get("stages").isJsonArray()
          || systemDefinition.getAsJsonArray("stages").size() == 0) {
        systemFailures++;
        stageReports.add(antiSurgeError(systemName, "A non-empty 'stages' array is required", areaName));
      } else {
        JsonArray stages = systemDefinition.getAsJsonArray("stages");
        for (int stageIndex = 0; stageIndex < stages.size(); stageIndex++) {
          JsonObject stageReport;
          try {
            JsonObject stageDefinition = stages.get(stageIndex).getAsJsonObject();
            stageReport = bindAntiSurgeStage(process, application, stageDefinition, areaName,
                hasSubmittedActiveSurgeMap(root, getOptionalString(stageDefinition, "compressor", null)));
            if (stageReport.get("screeningGradeMap").getAsBoolean()) {
              generatedScreeningMapCount++;
            }
          } catch (RuntimeException exception) {
            systemFailures++;
            stageReport = antiSurgeError(systemName + " stage " + (stageIndex + 1), exception.getMessage(), areaName);
          }
          stageReports.add(stageReport);
        }
      }
      systemReport.add("stages", stageReports);
      CommissioningReport commissioning = application.runCommissioningChecks();
      systemReport.add("commissioning", commissioningToJson(commissioning));
      systemReport.addProperty("certificationStatement", commissioning.getCertificationStatement());
      if (systemFailures == 0) {
        systemReport.addProperty("status", "configured");
        configuredCount++;
      } else {
        systemReport.addProperty("status", "failed");
        failedCount++;
      }
      systemReports.add(systemReport);
    }
    if (systemReports.size() == 0) {
      return null;
    }
    JsonObject report = new JsonObject();
    report.addProperty("configuredCount", configuredCount);
    report.addProperty("failedCount", failedCount);
    report.addProperty("generatedScreeningMapCount", generatedScreeningMapCount);
    report.addProperty("certificationStatus", "NOT_CERTIFIED_FOR_PROTECTION");
    report.add("systems", systemReports);
    return report;
  }

  /**
   * Resolves and binds one anti-surge stage to a complete physical recycle path.
   *
   * @param process process system containing the named units
   * @param application anti-surge application receiving the stage
   * @param definition stage definition
   * @param areaName optional area label
   * @param submittedMap true when the request explicitly supplied the compressor map
   * @return stage binding report
   */
  private static JsonObject bindAntiSurgeStage(ProcessSystem process, CompressorAntiSurgeApplication application,
      JsonObject definition, String areaName, boolean submittedMap) {
    String compressorName = requireString(definition, "compressor");
    Compressor compressor = requireUnit(process, compressorName, Compressor.class);
    boolean generateScreeningMap = readBoolean(definition, "generateScreeningMap", false);
    boolean generatedMap = false;
    if (!hasActiveSurgeMap(compressor)) {
      if (!generateScreeningMap) {
        throw new IllegalArgumentException("Compressor '" + compressorName
            + "' requires an active compressor chart and surge curve; supply a vendor map, enable autoSizing, "
            + "or set generateScreeningMap=true");
      }
      double safetyFactor = definition.has("screeningMapSafetyFactor")
          ? definition.get("screeningMapSafetyFactor").getAsDouble()
          : 1.2;
      compressor.autoSize(safetyFactor);
      generatedMap = true;
      if (!hasActiveSurgeMap(compressor)) {
        throw new IllegalArgumentException(
            "Screening map generation did not create an active surge curve for '" + compressorName + "'");
      }
    }

    String hotValveName = getOptionalString(definition, "hotRecycleValve", null);
    String coldValveName = getOptionalString(definition, "coldRecycleValve", null);
    String hotRecycleName = getOptionalString(definition, "hotRecycle", null);
    String coldRecycleName = getOptionalString(definition, "coldRecycle", null);
    if ((hotValveName == null || hotRecycleName == null) && (coldValveName == null || coldRecycleName == null)) {
      throw new IllegalArgumentException("Stage '" + compressorName
          + "' requires a complete hot or cold recycle path with both valve and Recycle unit names");
    }
    ThrottlingValve hotValve = optionalUnit(process, hotValveName, ThrottlingValve.class);
    ThrottlingValve coldValve = optionalUnit(process, coldValveName, ThrottlingValve.class);
    Recycle hotRecycle = optionalUnit(process, hotRecycleName, Recycle.class);
    Recycle coldRecycle = optionalUnit(process, coldRecycleName, Recycle.class);
    Mixer suctionMixer = requireUnit(process, requireString(definition, "suctionMixer"), Mixer.class);
    Cooler aftercooler = optionalUnit(process, getOptionalString(definition, "aftercooler", null), Cooler.class);

    String stageName = getOptionalString(definition, "name", compressorName);
    StageApplication stage = application.addStage(stageName, compressor);
    stage.bindTopology(process, compressor, hotValve, coldValve, aftercooler, suctionMixer, hotRecycle, coldRecycle);
    configureAntiSurgeStage(stage, definition);

    JsonObject report = new JsonObject();
    report.addProperty("name", stageName);
    if (areaName != null) {
      report.addProperty("area", areaName);
    }
    report.addProperty("status", "bound");
    report.addProperty("physicalTopologyBound", true);
    report.addProperty("compressor", compressorName);
    report.addProperty("suctionMixer", suctionMixer.getName());
    addOptionalProperty(report, "hotRecycleValve", hotValveName);
    addOptionalProperty(report, "coldRecycleValve", coldValveName);
    addOptionalProperty(report, "aftercooler", aftercooler == null ? null : aftercooler.getName());
    addOptionalProperty(report, "hotRecycle", hotRecycleName);
    addOptionalProperty(report, "coldRecycle", coldRecycleName);
    report.addProperty("generatedScreeningMap", generatedMap);
    boolean screeningGradeMap = generatedMap || !submittedMap;
    report.addProperty("screeningGradeMap", screeningGradeMap);
    report.addProperty("mapProvenance",
        generatedMap ? "stage_generated_screening" : submittedMap ? "submitted" : "auto_sized_screening");
    report.addProperty("speedControlEnabled", stage.getTopologyBinding().isSpeedControlEnabled());
    if (screeningGradeMap) {
      report.addProperty("warning", "Generated compressor map is a screening estimate, not vendor-certified.");
    }
    return report;
  }

  /**
   * Checks whether a compressor map was explicitly submitted in a process definition.
   *
   * @param root request or area JSON object
   * @param compressorName compressor unit name
   * @return true when the compressor properties contain a compressor chart
   */
  private static boolean hasSubmittedActiveSurgeMap(JsonObject root, String compressorName) {
    if (compressorName == null || !root.has("process") || !root.get("process").isJsonArray()) {
      return false;
    }
    for (com.google.gson.JsonElement element : root.getAsJsonArray("process")) {
      if (!element.isJsonObject()) {
        continue;
      }
      JsonObject unit = element.getAsJsonObject();
      if (!compressorName.equals(getOptionalString(unit, "name", null)) || !unit.has("properties")
          || !unit.get("properties").isJsonObject()) {
        continue;
      }
      JsonObject properties = unit.getAsJsonObject("properties");
      if (!properties.has("compressorChart") || !properties.get("compressorChart").isJsonObject()) {
        return false;
      }
      JsonObject chart = properties.getAsJsonObject("compressorChart");
      if (chart.has("useCompressorChart") && !chart.get("useCompressorChart").getAsBoolean()) {
        return false;
      }
      return chart.has("surgeCurve") && chart.get("surgeCurve").isJsonObject()
          && readBoolean(chart.getAsJsonObject("surgeCurve"), "active", false);
    }
    return false;
  }

  /**
   * Applies optional design and response settings to an anti-surge stage.
   *
   * @param stage stage to configure
   * @param definition stage JSON definition
   */
  private static void configureAntiSurgeStage(StageApplication stage, JsonObject definition) {
    if (definition.has("designBasis") && definition.get("designBasis").isJsonObject()) {
      JsonObject design = definition.getAsJsonObject("designBasis");
      stage.setDesignBasis(requireDouble(design, "inletFlow"), requireDouble(design, "surgeFlow"),
          requireDouble(design, "suctionDensity"));
    }
    if (definition.has("recycleDesign") && definition.get("recycleDesign").isJsonObject()) {
      JsonObject recycle = definition.getAsJsonObject("recycleDesign");
      stage.setRecycleDesign(requireDouble(recycle, "controlMargin"), requireDouble(recycle, "valvePressureDrop"),
          requireDouble(recycle, "pipingVolume"), requireDouble(recycle, "requiredResponseTime"));
    }
    if (definition.has("valveStrokeTimes") && definition.get("valveStrokeTimes").isJsonObject()) {
      JsonObject strokes = definition.getAsJsonObject("valveStrokeTimes");
      stage.setValveStrokeTimes(requireDouble(strokes, "hot"), requireDouble(strokes, "cold"));
    }
    if (definition.has("speedControl") && definition.get("speedControl").isJsonObject()) {
      JsonObject speedControl = definition.getAsJsonObject("speedControl");
      if (!readBoolean(speedControl, "enabled", true)) {
        stage.getTopologyBinding().disableSpeedControl();
        return;
      }
      Compressor compressor = stage.getCompressor();
      double currentSpeed = compressor.getSpeed();
      double minimumSpeed = readFiniteDouble(speedControl, "minimumSpeed", Math.max(0.0, currentSpeed * 0.5));
      double maximumSpeed = readFiniteDouble(speedControl, "maximumSpeed",
          Math.max(currentSpeed * 1.5, minimumSpeed + 1.0));
      if (minimumSpeed < 0.0 || maximumSpeed < minimumSpeed) {
        throw new IllegalArgumentException("speedControl requires 0 <= minimumSpeed <= maximumSpeed");
      }
      stage.getTopologyBinding().enableSpeedControl(requireDouble(speedControl, "dischargePressureSetPoint"),
          readFiniteDouble(speedControl, "speedGain", 50.0), minimumSpeed, maximumSpeed,
          readFiniteDouble(speedControl, "recycleRunbackRate", 100.0));
    }
  }

  /**
   * Checks that a compressor has an enabled chart with an active surge boundary.
   *
   * @param compressor compressor to inspect
   * @return true when the map can support anti-surge calculations
   */
  private static boolean hasActiveSurgeMap(Compressor compressor) {
    return compressor.getCompressorChart() != null && compressor.getCompressorChart().isUseCompressorChart()
        && compressor.getCompressorChart().getSurgeCurve() != null
        && compressor.getCompressorChart().getSurgeCurve().isActive();
  }

  /**
   * Resolves a required named unit and checks its concrete type.
   *
   * @param process process system to search
   * @param name required unit name
   * @param type required concrete type
   * @param <T> process equipment type
   * @return resolved typed unit
   */
  private static <T extends ProcessEquipmentInterface> T requireUnit(ProcessSystem process, String name,
      Class<T> type) {
    ProcessEquipmentInterface unit = process.getUnit(name);
    if (unit == null) {
      throw new IllegalArgumentException("Required unit '" + name + "' was not found");
    }
    if (!type.isInstance(unit)) {
      throw new IllegalArgumentException(
          "Unit '" + name + "' must be " + type.getSimpleName() + " but is " + unit.getClass().getSimpleName());
    }
    return type.cast(unit);
  }

  /**
   * Resolves an optional named unit and checks its concrete type.
   *
   * @param process process system to search
   * @param name optional unit name
   * @param type required concrete type when named
   * @param <T> process equipment type
   * @return resolved unit, or {@code null} when no name was supplied
   */
  private static <T extends ProcessEquipmentInterface> T optionalUnit(ProcessSystem process, String name,
      Class<T> type) {
    return name == null ? null : requireUnit(process, name, type);
  }

  /**
   * Converts an anti-surge commissioning report to stable response JSON.
   *
   * @param commissioning commissioning report
   * @return JSON commissioning evidence
   */
  private static JsonObject commissioningToJson(CommissioningReport commissioning) {
    JsonObject result = new JsonObject();
    result.addProperty("allPassed", commissioning.allPassed());
    result.addProperty("certificationStatus", commissioning.getCertificationStatus().name());
    result.addProperty("certificationStatement", commissioning.getCertificationStatement());
    JsonArray checks = new JsonArray();
    for (CommissioningCheck check : commissioning.getChecks()) {
      JsonObject item = new JsonObject();
      item.addProperty("name", check.getName());
      item.addProperty("status", check.getStatus().name());
      item.addProperty("evidence", check.getEvidence());
      item.addProperty("recommendation", check.getRecommendation());
      checks.add(item);
    }
    result.add("checks", checks);
    return result;
  }

  /**
   * Creates a bounded anti-surge configuration error.
   *
   * @param name system or stage name
   * @param message actionable error message
   * @param areaName optional area label
   * @return error report
   */
  private static JsonObject antiSurgeError(String name, String message, String areaName) {
    JsonObject error = new JsonObject();
    error.addProperty("name", name);
    error.addProperty("status", "failed");
    error.addProperty("error", message == null ? "Unknown anti-surge configuration error" : message);
    if (areaName != null) {
      error.addProperty("area", areaName);
    }
    return error;
  }

  /**
   * Reads a required string property.
   *
   * @param object JSON object
   * @param name property name
   * @return non-empty string value
   */
  private static String requireString(JsonObject object, String name) {
    String value = getOptionalString(object, name, null);
    if (value == null) {
      throw new IllegalArgumentException("Required string property '" + name + "' is missing");
    }
    return value;
  }

  /**
   * Reads an optional string property.
   *
   * @param object JSON object
   * @param name property name
   * @param defaultValue fallback value
   * @return property value or fallback
   */
  private static String getOptionalString(JsonObject object, String name, String defaultValue) {
    if (!object.has(name) || object.get(name).isJsonNull()) {
      return defaultValue;
    }
    String value = object.get(name).getAsString().trim();
    return value.isEmpty() ? defaultValue : value;
  }

  /**
   * Reads a required finite double property.
   *
   * @param object JSON object
   * @param name property name
   * @return finite property value
   */
  private static double requireDouble(JsonObject object, String name) {
    if (!object.has(name)) {
      throw new IllegalArgumentException("Required numeric property '" + name + "' is missing");
    }
    double value = object.get(name).getAsDouble();
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("Numeric property '" + name + "' must be finite");
    }
    return value;
  }

  /**
   * Reads an optional finite double property.
   *
   * @param object JSON object
   * @param name property name
   * @param defaultValue fallback value
   * @return finite property value or fallback
   */
  private static double readFiniteDouble(JsonObject object, String name, double defaultValue) {
    if (!object.has(name)) {
      return defaultValue;
    }
    return requireDouble(object, name);
  }

  /**
   * Adds a non-null string property.
   *
   * @param object JSON object to mutate
   * @param name property name
   * @param value optional value
   */
  private static void addOptionalProperty(JsonObject object, String name, String value) {
    if (value != null) {
      object.addProperty(name, value);
    }
  }

  /**
   * Reads the design report of a process and adds the orifice of each safety valve with relief cases.
   *
   * @param process solved process
   * @return design report
   */
  private static JsonElement designReport(ProcessSystem process) {
    JsonElement report = parseJsonOrString(process.getDesignReportJson());
    if (report.isJsonObject() && report.getAsJsonObject().has("equipment")) {
      for (JsonElement entry : report.getAsJsonObject().getAsJsonArray("equipment")) {
        ProcessEquipmentInterface unit = process.getUnit(entry.getAsJsonObject().get("name").getAsString());
        if (unit instanceof SafetyValve) {
          OperatingReport.addReliefSizing(entry.getAsJsonObject(), (SafetyValve) unit);
        }
      }
    }
    return report;
  }

  /**
   * Parses JSON text, falling back to a JSON string value when the text is not valid JSON.
   *
   * @param value JSON text or plain text
   * @return parsed JSON element represented as an object-compatible value
   */
  private static com.google.gson.JsonElement parseJsonOrString(String value) {
    try {
      return JsonParser.parseString(value);
    } catch (RuntimeException exception) {
      return GSON.toJsonTree(value);
    }
  }

  /**
   * Applies optional selective equipment autosizing to a successfully run process.
   *
   * <p>
   * Explicit compressor maps and valve {@code Cv} values are preserved by default. Set
   * {@code autoSizing.overwriteExplicit=true} (or {@code preserveExplicit=false}) to replace them. Generated compressor
   * maps are marked as screening estimates and are not vendor-certified.
   * </p>
   *
   * @param process live process system after its initial successful run
   * @param normalizedJson canonical request JSON containing the optional {@code autoSizing} object
   * @return sizing result JSON, or {@code null} when autosizing is not requested
   */
  static JsonObject applyAutoSizing(ProcessSystem process, String normalizedJson) {
    JsonObject root = JsonParser.parseString(normalizedJson).getAsJsonObject();
    if (!isAutoSizingEnabled(root)) {
      return null;
    }
    JsonObject options = root.getAsJsonObject("autoSizing");

    double safetyFactor = options.has("safetyFactor") ? options.get("safetyFactor").getAsDouble() : 1.2;
    if (!Double.isFinite(safetyFactor) || safetyFactor <= 0.0) {
      safetyFactor = 1.2;
    }
    boolean overwriteExplicit = readBoolean(options, "overwriteExplicit", false)
        || !readBoolean(options, "preserveExplicit", true);

    JsonObject report = new JsonObject();
    JsonArray equipment = new JsonArray();
    int sizedCount = 0;
    int preservedCount = 0;
    int failedCount = 0;
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!(unit instanceof AutoSizeable)) {
        continue;
      }
      JsonObject item = new JsonObject();
      item.addProperty("name", unit.getName());
      item.addProperty("type", unit.getClass().getSimpleName());
      String explicitEvidence = getExplicitSizingEvidence(unit, root);
      if (!overwriteExplicit && explicitEvidence != null) {
        item.addProperty("status", "preserved");
        item.addProperty("provenance", "supplied");
        item.addProperty("evidence", explicitEvidence);
        preservedCount++;
      } else {
        try {
          ((AutoSizeable) unit).autoSize(safetyFactor);
          item.addProperty("status", "sized");
          item.addProperty("provenance", "generated_screening");
          if (unit instanceof Compressor) {
            describeCompressorSizing((Compressor) unit, item);
          }
          if (hasSingleProcessStream(unit)) {
            item.add("thermalDesign", GSON.toJsonTree(((Heater) unit).getMechanicalDesign().getThermalDesignSummary()));
          }
          sizedCount++;
        } catch (RuntimeException exception) {
          item.addProperty("status", "failed");
          item.addProperty("error", exception.getClass().getSimpleName() + ": " + exception.getMessage());
          failedCount++;
        }
      }
      equipment.add(item);
    }

    report.addProperty("enabled", true);
    report.addProperty("safetyFactor", safetyFactor);
    report.addProperty("preserveExplicit", !overwriteExplicit);
    report.addProperty("sizedCount", sizedCount);
    report.addProperty("preservedCount", preservedCount);
    report.addProperty("failedCount", failedCount);
    report.add("equipment", equipment);
    return report;
  }

  /**
   * Adds the result of compressor auto-sizing: the selected type and size, and what the sizing does not qualify.
   *
   * @param compressor sized compressor
   * @param item report entry of the compressor
   */
  private static void describeCompressorSizing(Compressor compressor, JsonObject item) {
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    if (compressor.getCompressorType() != null) {
      item.addProperty("compressorType", design.getDesignedType().getLabel());
      item.addProperty("compressorTypeReason", design.getCompressorTypeReason());
    }
    if (design.getPositiveDisplacementSizing() == null) {
      item.addProperty("warning", "Generated compressor map is a screening estimate, not vendor-certified.");
      return;
    }
    item.add("compressorDesign", GSON.toJsonTree(design.getPositiveDisplacementSizing().toMap()));
    if (!design.isGeometryAndWeightValid()) {
      item.addProperty("warning", design.getImpellerSizingWarning());
      return;
    }
    item.addProperty("driverPower_kW", design.getDriverPower());
    item.addProperty("packageWeight_kg", design.getWeightTotal());
    item.addProperty("packageLength_m", design.getModuleLength());
    item.addProperty("packageWidth_m", design.getModuleWidth());
    item.addProperty("packageHeight_m", design.getModuleHeight());
    item.addProperty("warning", "Size, weight and footprint are screening estimates, not a vendor selection.");
  }

  /**
   * Reports whether a unit is a heater or cooler whose other side is a utility, so that the thermal design summary of
   * its mechanical design applies.
   *
   * @param unit process equipment
   * @return false for exchangers between process streams, fired heaters and air coolers with their own thermal model
   */
  private static boolean hasSingleProcessStream(ProcessEquipmentInterface unit) {
    return unit instanceof Heater && !(unit instanceof HeatExchanger)
        && !(unit instanceof MultiStreamHeatExchangerInterface) && !(unit instanceof FiredHeater)
        && !(unit instanceof AirCooler);
  }

  /**
   * Reports whether a process definition asks for equipment sizing.
   *
   * @param root process definition
   * @return true when {@code autoSizing.enabled} is true
   */
  static boolean isAutoSizingEnabled(JsonObject root) {
    return root.has("autoSizing") && root.get("autoSizing").isJsonObject()
        && readBoolean(root.getAsJsonObject("autoSizing"), "enabled", false);
  }

  /**
   * Lists separators and compressors whose utilization has no design basis.
   *
   * <p>
   * A separator always has a diameter in NeqSim, so a default is recognized by the request not supplying a size.
   * </p>
   *
   * @param process solved process
   * @param request process or process-area definition
   * @return names of units that are neither sized, supplied with dimensions nor limited by a design value
   */
  private static java.util.List<String> findUnsizedEquipment(ProcessSystem process, JsonObject request) {
    java.util.List<String> unsized = new java.util.ArrayList<>();
    String equipmentDesign = request.has("equipmentDesign") ? request.get("equipmentDesign").toString() : "";
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!(unit instanceof Separator || unit instanceof Compressor) || ((AutoSizeable) unit).isAutoSized()
          || getExplicitSizingEvidence(unit, request) != null
          || equipmentDesign.contains(GSON.toJson(unit.getName()))) {
        continue;
      }
      // A compressor without a chart still has a design basis when a driver or design power limits it.
      if (unit instanceof Compressor && ((Compressor) unit).getBottleneckConstraint() != null) {
        continue;
      }
      unsized.add(unit.getName());
    }
    return unsized;
  }

  /**
   * Warns that the utilization of the listed units means nothing until they have a size.
   *
   * @param response response receiving the warning
   * @param unsized names of units without a design basis
   */
  private static void warnUnsizedEquipment(JsonObject response, java.util.List<String> unsized) {
    if (unsized.isEmpty()) {
      return;
    }
    if (!response.has("warnings")) {
      response.add("warnings", new JsonArray());
    }
    response.getAsJsonArray("warnings")
        .add("EQUIPMENT_NOT_SIZED: utilization and bottleneck ranking are not meaningful for "
            + String.join(", ", unsized) + ". Supply dimensions, a compressor chart or a design power, or set "
            + "autoSizing.enabled to true to size the equipment at the submitted conditions.");
  }

  /**
   * Returns recognized explicit sizing evidence that should not be overwritten by default.
   *
   * @param unit process equipment to inspect
   * @param requestRoot normalized request containing the submitted process units
   * @return evidence label, or {@code null} when no recognized explicit sizing evidence exists
   */
  private static String getExplicitSizingEvidence(ProcessEquipmentInterface unit, JsonObject requestRoot) {
    if (unit instanceof Compressor) {
      Compressor compressor = (Compressor) unit;
      if (compressor.getCompressorChart() != null && compressor.getCompressorChart().isUseCompressorChart()) {
        return "compressorChart";
      }
    }
    if (unit instanceof ThrottlingValve && ((ThrottlingValve) unit).isValveKvSet()) {
      return "cv";
    }
    JsonObject properties = findSubmittedProperties(requestRoot, unit.getName());
    if (properties == null) {
      return null;
    }
    if (properties.has("mechanicalDesign")) {
      return "mechanicalDesign";
    }
    String[] designProperties = {"compressorChart", "cv", "internalDiameter", "separatorLength", "diameter",
        "pipeWallThickness", "maxDesignDuty", "designDuty", "maxDesignPower", "maxDesignVolumeFlow"};
    for (String designProperty : designProperties) {
      if (properties.has(designProperty)) {
        return designProperty;
      }
    }
    return null;
  }

  /**
   * Finds the submitted property object for a named single-area process unit.
   *
   * @param requestRoot normalized request JSON
   * @param unitName process unit name
   * @return submitted properties, or {@code null} when the unit or properties are absent
   */
  private static JsonObject findSubmittedProperties(JsonObject requestRoot, String unitName) {
    if (!requestRoot.has("process") || !requestRoot.get("process").isJsonArray()) {
      return null;
    }
    JsonArray units = requestRoot.getAsJsonArray("process");
    for (int i = 0; i < units.size(); i++) {
      if (!units.get(i).isJsonObject()) {
        continue;
      }
      JsonObject submittedUnit = units.get(i).getAsJsonObject();
      if (submittedUnit.has("name") && unitName.equals(submittedUnit.get("name").getAsString())
          && submittedUnit.has("properties") && submittedUnit.get("properties").isJsonObject()) {
        return submittedUnit.getAsJsonObject("properties");
      }
    }
    return null;
  }

  /**
   * Reads an optional Boolean property.
   *
   * @param object JSON object containing the property
   * @param name property name
   * @param defaultValue value returned when the property is absent
   * @return parsed property or the supplied default
   */
  private static boolean readBoolean(JsonObject object, String name, boolean defaultValue) {
    return object.has(name) ? object.get(name).getAsBoolean() : defaultValue;
  }

  /**
   * Runs a normalized multi-area process-model JSON definition.
   *
   * @param normalizedJson the normalized JSON containing a top-level {@code areas} object
   * @param startTime the wall-clock start time in milliseconds
   * @param preValidationPassed true if {@link Validator} was already run successfully
   * @param validationIssues optional validation issues to include in the response
   * @param request normalized process request with optional output selection
   * @param solvedModel receiver for the initialized multi-area model
   * @return JSON response containing model status, area metadata, report, warnings, and provenance
   */
  private static String runProcessModel(String normalizedJson, long startTime, boolean preValidationPassed,
      JsonArray validationIssues, JsonObject request, Consumer<ProcessModel> solvedModel) {
    ProcessModelBuildResult buildResult = buildProcessModel(normalizedJson);
    if (!buildResult.errors.isEmpty()) {
      return errorJson(buildResult.errors, buildResult.warnings);
    }

    try {
      buildResult.model.run();
    } catch (Exception e) {
      return errorJson("SIMULATION_ERROR", "Process model simulation failed: " + e.getMessage(),
          "Check area wiring, recycle settings, and equipment parameters in the 'areas' object.");
    }

    JsonObject autoSizing = applyProcessModelAutoSizing(buildResult.model, normalizedJson);
    if (autoSizing != null && autoSizing.get("sizedCount").getAsInt() > 0) {
      try {
        buildResult.model.run();
      } catch (Exception e) {
        return errorJson("SIMULATION_ERROR", "Post-sizing process model simulation failed: " + e.getMessage(),
            "Review the generated screening sizes or disable autoSizing for supplied equipment design.");
      }
    }

    JsonObject antiSurgeSystems = applyProcessModelAntiSurgeSystems(buildResult.model, normalizedJson);
    if (antiSurgeSystems != null && antiSurgeSystems.get("generatedScreeningMapCount").getAsInt() > 0) {
      try {
        buildResult.model.run();
      } catch (Exception e) {
        return errorJson("SIMULATION_ERROR", "Post anti-surge map process model simulation failed: " + e.getMessage(),
            "Review generated screening maps or provide validated vendor compressor maps.");
      }
    }

    if (solvedModel != null) {
      solvedModel.accept(buildResult.model);
    }

    JsonObject result = new JsonObject();
    result.addProperty("status", "success");
    result.addProperty("processModelName", "json-process-model");
    result.addProperty("areaCount", buildResult.model.size());
    result.add("areas", toJsonArray(buildResult.model.getProcessSystemNames()));

    for (String area : buildResult.model.getProcessSystemNames()) {
      warnMixerLetdown(buildResult.model.get(area), area + ": ", buildResult.warnings::add);
      for (ProcessValidator.ValidationIssue issue : ProcessValidator.pumpSuctionIssues(buildResult.model.get(area))) {
        buildResult.warnings.add(area + ": " + issue.message);
      }
    }
    UnsolvedUnits unsolved = UnsolvedUnits.of(buildResult.model);
    buildResult.warnings.addAll(unsolved.getWarnings());
    addUnsolvedUnits(result, unsolved);
    if (!buildResult.warnings.isEmpty()) {
      JsonArray warnings = new JsonArray();
      for (String warning : buildResult.warnings) {
        warnings.add(warning);
      }
      result.add("warnings", warnings);
    }

    String reportJson = null;
    try {
      reportJson = buildResult.model.getReport_json();
    } catch (Exception e) {
      buildResult.warnings.add("ProcessModel report generation failed: " + e.getMessage());
    }
    if (reportJson != null) {
      try {
        result.add("report", JsonParser.parseString(reportJson));
      } catch (Exception e) {
        result.addProperty("report", reportJson);
      }
    }
    result.addProperty("convergenceSummary", buildResult.model.getConvergenceSummary());
    result.add("convergenceReport", JsonParser.parseString(buildResult.model.getConvergenceReportJson()));
    if (autoSizing != null) {
      result.add("autoSizing", autoSizing);
    }
    if (antiSurgeSystems != null) {
      result.add("antiSurgeSystems", antiSurgeSystems);
    }
    if (OperatingReport.requested(request)) {
      JsonObject areas = new JsonObject();
      for (String area : buildResult.model.getProcessSystemNames()) {
        ProcessSystem system = buildResult.model.get(area);
        JsonProcessExporter exporter = new JsonProcessExporter();
        exporter.toJsonObject(system);
        JsonObject areaReport = OperatingReport.build(system, exporter, request);
        areas.add(area, areaReport);
        copyOperatingWarnings(result, areaReport, area + ": ");
      }
      result.add("operatingReport", areas);
    }
    if (request.has("reliefCases")) {
      result.add("reliefCases", processReliefCases(request, null, buildResult.model));
      copyReliefWarnings(result);
    }
    attachProcessModelDesignData(result, buildResult.model, JsonParser.parseString(normalizedJson).getAsJsonObject());
    if (request.has("includeDrawio") && request.get("includeDrawio").getAsBoolean()) {
      result.add("drawio", ProcessDrawing.export(new DrawioPfdExporter(buildResult.model),
          buildResult.model.isModelConverged(), readBoolean(request, "allowDrawioWarnings", false)));
    }

    ResultProvenance provenance = ResultProvenance.forProcess(extractModel(normalizedJson),
        extractMixingRule(normalizedJson), extractEquipmentCount(normalizedJson));
    provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runProcess"));
    provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
    provenance.setConverged(isModelSolved(buildResult.model, unsolved));
    provenance.addAssumption("Multi-area ProcessModel executed from top-level JSON areas");
    provenance.addLimitation("ProcessModel contains " + buildResult.model.size()
        + " areas - verify inter-area stream references and convergence summary");
    if (preValidationPassed) {
      provenance.addValidationPassed("Pre-flight validation passed");
    }
    provenance.addValidationPassed("ProcessModel simulation completed");
    for (String warning : buildResult.warnings) {
      provenance.addLimitation("Warning: " + warning);
    }
    for (String area : buildResult.model.getProcessSystemNames()) {
      for (Validator.Issue issue : Validator.solvedProcessIssues(buildResult.model.get(area))) {
        validationIssues.add(issue.withPrefix(area + ": ").toJson());
        if (ProcessValidator.VALVE_XT_DEFAULT.equals(issue.code)
            || ProcessValidator.SOLID_EXPECTED.equals(issue.code)) {
          if (!result.has("warnings")) {
            result.add("warnings", new JsonArray());
          }
          result.getAsJsonArray("warnings").add(area + ": " + issue.code + ": " + issue.message);
        }
      }
    }
    addValidationIssueLimitations(provenance, validationIssues);
    addValidationIssues(result, validationIssues);
    result.add("provenance", GSON.toJsonTree(provenance));
    addProcessDefinition(result, exportCanonicalProcessModel(buildResult.model, normalizedJson));
    ensureProcessDataBlock(result);
    applyProcessValidation(result, provenance, preValidationPassed, validationIssues, false, unsolved);

    FullProcessReport.attachIfRequested(request, result,
        FullProcessReport.wantsEquipment(request) ? new EquipmentList(buildResult.model) : null);
    return GSON.toJson(result);
  }

  /**
   * Applies the root autosizing policy independently to every process-model area.
   *
   * @param model live multi-area process model
   * @param normalizedJson normalized root request JSON
   * @return aggregate sizing report, or {@code null} when autosizing is not enabled
   */
  private static JsonObject applyProcessModelAutoSizing(ProcessModel model, String normalizedJson) {
    JsonObject root = JsonParser.parseString(normalizedJson).getAsJsonObject();
    if (!root.has("autoSizing") || !root.get("autoSizing").isJsonObject()
        || !readBoolean(root.getAsJsonObject("autoSizing"), "enabled", false)) {
      return null;
    }
    JsonObject report = new JsonObject();
    JsonArray equipment = new JsonArray();
    int sizedCount = 0;
    int preservedCount = 0;
    int failedCount = 0;
    for (String areaName : model.getProcessSystemNames()) {
      JsonObject areaRequest = root.getAsJsonObject("areas").getAsJsonObject(areaName).deepCopy();
      areaRequest.add("autoSizing", root.get("autoSizing").deepCopy());
      JsonObject areaReport = applyAutoSizing(model.get(areaName), GSON.toJson(areaRequest));
      sizedCount += areaReport.get("sizedCount").getAsInt();
      preservedCount += areaReport.get("preservedCount").getAsInt();
      failedCount += areaReport.get("failedCount").getAsInt();
      for (com.google.gson.JsonElement element : areaReport.getAsJsonArray("equipment")) {
        JsonObject item = element.getAsJsonObject();
        item.addProperty("area", areaName);
        equipment.add(item);
      }
    }
    JsonObject options = root.getAsJsonObject("autoSizing");
    boolean overwriteExplicit = readBoolean(options, "overwriteExplicit", false)
        || !readBoolean(options, "preserveExplicit", true);
    double safetyFactor = options.has("safetyFactor") ? options.get("safetyFactor").getAsDouble() : 1.2;
    report.addProperty("enabled", true);
    report.addProperty("safetyFactor", safetyFactor);
    report.addProperty("preserveExplicit", !overwriteExplicit);
    report.addProperty("sizedCount", sizedCount);
    report.addProperty("preservedCount", preservedCount);
    report.addProperty("failedCount", failedCount);
    report.add("equipment", equipment);
    return report;
  }

  /**
   * Applies area-qualified anti-surge systems across a multi-area process model.
   *
   * @param model live process model
   * @param normalizedJson normalized root request JSON
   * @return aggregate anti-surge report, or {@code null} when none are configured
   */
  private static JsonObject applyProcessModelAntiSurgeSystems(ProcessModel model, String normalizedJson) {
    JsonObject root = JsonParser.parseString(normalizedJson).getAsJsonObject();
    if (!root.has("antiSurgeSystems") || !root.get("antiSurgeSystems").isJsonArray()) {
      return null;
    }
    JsonArray systems = new JsonArray();
    int configuredCount = 0;
    int failedCount = 0;
    int generatedScreeningMapCount = 0;
    List<String> areaNames = model.getProcessSystemNames();
    for (com.google.gson.JsonElement element : root.getAsJsonArray("antiSurgeSystems")) {
      if (!element.isJsonObject()) {
        JsonObject failure = antiSurgeAreaFailure(null, "Each antiSurgeSystems entry must be an object");
        systems.add(failure);
        failedCount++;
        continue;
      }
      JsonObject definition = element.getAsJsonObject();
      String configuredArea = getOptionalString(definition, "area", null);
      if (configuredArea == null) {
        systems.add(antiSurgeAreaFailure(definition,
            "Multi-area anti-surge system requires an explicit 'area' matching a process-model area"));
        failedCount++;
      } else if (!areaNames.contains(configuredArea)) {
        systems.add(antiSurgeAreaFailure(definition,
            "Anti-surge system area '" + configuredArea + "' does not exist in the process model"));
        failedCount++;
      }
    }
    for (String areaName : areaNames) {
      JsonObject areaRequest = new JsonObject();
      areaRequest.add("antiSurgeSystems", root.get("antiSurgeSystems").deepCopy());
      JsonObject areaDefinition = root.getAsJsonObject("areas").getAsJsonObject(areaName);
      if (areaDefinition.has("process")) {
        areaRequest.add("process", areaDefinition.get("process").deepCopy());
      }
      JsonObject areaReport = applyAntiSurgeSystems(model.get(areaName), GSON.toJson(areaRequest), areaName);
      if (areaReport == null) {
        continue;
      }
      configuredCount += areaReport.get("configuredCount").getAsInt();
      failedCount += areaReport.get("failedCount").getAsInt();
      generatedScreeningMapCount += areaReport.get("generatedScreeningMapCount").getAsInt();
      for (com.google.gson.JsonElement system : areaReport.getAsJsonArray("systems")) {
        systems.add(system);
      }
    }
    JsonObject report = new JsonObject();
    report.addProperty("configuredCount", configuredCount);
    report.addProperty("failedCount", failedCount);
    report.addProperty("generatedScreeningMapCount", generatedScreeningMapCount);
    report.addProperty("certificationStatus", "NOT_CERTIFIED_FOR_PROTECTION");
    report.add("systems", systems);
    return report;
  }

  /**
   * Creates a bounded multi-area anti-surge routing failure.
   *
   * @param definition optional anti-surge system definition
   * @param message failure description
   * @return failed system report
   */
  private static JsonObject antiSurgeAreaFailure(JsonObject definition, String message) {
    JsonObject failure = new JsonObject();
    failure.addProperty("name",
        definition == null ? "anti-surge system" : getOptionalString(definition, "name", "anti-surge system"));
    if (definition != null) {
      addOptionalProperty(failure, "area", getOptionalString(definition, "area", null));
    }
    failure.addProperty("status", "failed");
    failure.addProperty("error", message);
    failure.addProperty("certificationStatus", "NOT_CERTIFIED_FOR_PROTECTION");
    return failure;
  }

  /**
   * Attaches area design reports and plant-wide capacity reports after the final model run.
   *
   * @param response process-model response object to mutate
   * @param model live process model after its final run
   * @param request normalized process-model definition
   */
  private static void attachProcessModelDesignData(JsonObject response, ProcessModel model, JsonObject request) {
    JsonObject designReport = new JsonObject();
    JsonObject areas = new JsonObject();
    int unitCount = 0;
    for (String areaName : model.getProcessSystemNames()) {
      ProcessSystem area = model.get(areaName);
      areas.add(areaName, designReport(area));
      unitCount += area.getUnitOperations().size();
    }
    designReport.add("areas", areas);
    response.add("designReport", designReport);
    model.applyMechanicalDesignCapacityConstraints();
    model.getAutomation().enableCapacityConstraints(true);
    response.addProperty("capacityBasis",
        "Enabled design gas volume flow where available, otherwise separator gas-load checks. Explicit checks remain active. Compressor power constraint is percent of available power.");
    response.add("utilizationSnapshot", parseJsonOrString(model.getAutomation().getUtilizationSnapshot()));
    response.add("bottleneckRanking", parseJsonOrString(model.getAutomation().getBottleneckRankingJson(unitCount)));
    java.util.List<String> unsized = new java.util.ArrayList<>();
    for (String areaName : model.getProcessSystemNames()) {
      for (String name : findUnsizedEquipment(model.get(areaName),
          request.getAsJsonObject("areas").getAsJsonObject(areaName))) {
        unsized.add(areaName + "::" + name);
      }
    }
    warnUnsizedEquipment(response, unsized);
  }

  /**
   * Exports every live area while retaining model-level execution controls and inter-area links.
   *
   * @param model live process model to export
   * @param requestJson normalized request JSON
   * @return canonical replayable multi-area JSON
   */
  private static String exportCanonicalProcessModel(ProcessModel model, String requestJson) {
    JsonObject exported = JsonParser.parseString(requestJson).getAsJsonObject().deepCopy();
    JsonObject areas = new JsonObject();
    JsonProcessExporter exporter = new JsonProcessExporter();
    for (String areaName : model.getProcessSystemNames()) {
      areas.add(areaName, exporter.toJsonObject(model.get(areaName)));
    }
    exported.add("areas", areas);
    return GSON.toJson(exported);
  }

  /**
   * Runs a normalized process-model JSON definition and returns a typed MCP envelope.
   *
   * @param normalizedJson the normalized JSON containing a top-level {@code areas} object
   * @return typed process result containing the built {@link ProcessModel}, or errors on failure
   */
  private static ApiEnvelope<ProcessResult> runTypedProcessModel(String normalizedJson) {
    ProcessModelBuildResult buildResult = buildProcessModel(normalizedJson);
    if (!buildResult.errors.isEmpty()) {
      java.util.List<neqsim.mcp.model.DiagnosticIssue> issues = new java.util.ArrayList<neqsim.mcp.model.DiagnosticIssue>();
      for (SimulationResult.ErrorDetail err : buildResult.errors) {
        issues.add(neqsim.mcp.model.DiagnosticIssue.error(err.getCode(), err.getMessage(), err.getRemediation()));
      }
      return ApiEnvelope.<ProcessResult>errors(issues).withTool("runProcess");
    }

    try {
      buildResult.model.run();
      List<Validator.Issue> solvedWarnings = new java.util.ArrayList<>();
      for (String area : buildResult.model.getProcessSystemNames()) {
        warnMixerLetdown(buildResult.model.get(area), area + ": ", buildResult.warnings::add);
        for (Validator.Issue found : Validator.solvedProcessIssues(buildResult.model.get(area))) {
          Validator.Issue issue = found.withPrefix(area + ": ");
          if ("error".equals(issue.severity)) {
            return typedError(issue.code, issue.message, issue.remediation);
          }
          solvedWarnings.add(issue);
          buildResult.warnings.add(issue.code + ": " + issue.message);
        }
      }
      ProcessResult result = new ProcessResult("json-process-model", buildResult.model,
          buildResult.model.getReport_json(), buildResult.model.getProcessSystemNames());
      ApiEnvelope<ProcessResult> envelope = ApiEnvelope.success(result).withTool("runProcess");
      ResultProvenance provenance = ResultProvenance.forProcess(extractModel(normalizedJson),
          extractMixingRule(normalizedJson), extractEquipmentCount(normalizedJson));
      provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runProcess"));
      provenance.addAssumption("Multi-area ProcessModel executed from top-level JSON areas");
      UnsolvedUnits unsolved = UnsolvedUnits.of(buildResult.model);
      provenance.setConverged(isModelSolved(buildResult.model, unsolved));
      buildResult.warnings.addAll(unsolved.getWarnings());
      envelope.withProvenance(provenance)
          .withValidation(typedValidation(unsolved, "Typed ProcessModel execution completed"))
          .withQualityGate(typedQualityGate(unsolved, solvedWarnings, "ProcessModel simulation completed"));
      for (String warning : buildResult.warnings) {
        envelope.addWarning(warning);
      }
      return envelope;
    } catch (Exception e) {
      return typedError("SIMULATION_ERROR", "Process model simulation failed: " + e.getMessage(),
          "Check area wiring, recycle settings, and equipment parameters in the 'areas' object.");
    }
  }

  /**
   * Builds a {@link ProcessModel} from top-level {@code areas} JSON while preserving area-level build errors for MCP
   * responses.
   *
   * @param normalizedJson normalized JSON containing named process areas
   * @return build result containing the model, errors, and warnings
   */
  private static ProcessModelBuildResult buildProcessModel(String normalizedJson) {
    ProcessModelBuildResult result = new ProcessModelBuildResult();
    try {
      JsonObject root = JsonParser.parseString(normalizedJson).getAsJsonObject();
      if (!root.has("areas") || !root.get("areas").isJsonObject()) {
        result.errors
            .add(new SimulationResult.ErrorDetail("MISSING_AREAS", "ProcessModel JSON must contain an 'areas' object",
                null, "Use {\"areas\": {\"areaName\": {\"fluid\": {...}, \"process\": [...]}}}"));
        return result;
      }

      JsonObject areas = root.getAsJsonObject("areas");
      if (areas.entrySet().isEmpty()) {
        result.errors.add(new SimulationResult.ErrorDetail("EMPTY_AREAS", "ProcessModel JSON contains no process areas",
            null, "Add at least one named area under the 'areas' object"));
        return result;
      }

      applyProcessModelExecutionSettings(root, result.model);

      for (Map.Entry<String, com.google.gson.JsonElement> entry : areas.entrySet()) {
        String areaName = entry.getKey();
        if (!entry.getValue().isJsonObject()) {
          result.errors
              .add(new SimulationResult.ErrorDetail("INVALID_AREA", "Area '" + areaName + "' must be a JSON object",
                  areaName, "Provide each area as a standard ProcessSystem JSON object"));
          continue;
        }
        SimulationResult areaResult = new JsonProcessBuilder().build(entry.getValue().toString());
        if (areaResult.isSuccess() && areaResult.getProcessSystem() != null) {
          SimulationResult.ErrorDetail blocking = firstBlockingBuildWarning(areaResult);
          if (blocking == null) {
            result.model.add(areaName, areaResult.getProcessSystem());
          } else {
            result.errors.add(new SimulationResult.ErrorDetail(blocking.getCode(),
                "Area '" + areaName + "': " + blocking.getMessage(), areaName, blocking.getRemediation()));
          }
        } else {
          for (SimulationResult.ErrorDetail error : areaResult.getErrors()) {
            result.errors.add(new SimulationResult.ErrorDetail(error.getCode(),
                "Area '" + areaName + "': " + error.getMessage(), areaName, error.getRemediation()));
          }
        }
        for (String warning : areaResult.getWarnings()) {
          result.warnings.add("Area '" + areaName + "': " + warning);
        }
      }
      if (result.errors.isEmpty() && root.has("interAreaLinks") && root.get("interAreaLinks").isJsonArray()) {
        for (String failure : result.model.applyInterAreaLinks(root.getAsJsonArray("interAreaLinks"))) {
          result.errors.add(new SimulationResult.ErrorDetail("INLET_NOT_WIRED", failure, null,
              "Check sourceArea, source, targetArea, targetUnit and targetInletIndex in interAreaLinks."));
        }
      }
    } catch (Exception e) {
      result.errors.add(new SimulationResult.ErrorDetail("PROCESS_MODEL_PARSE_ERROR",
          "Failed to parse ProcessModel JSON: " + e.getMessage(), null,
          "Ensure the JSON has a top-level 'areas' object with valid area definitions"));
    }
    return result;
  }

  /**
   * Applies top-level execution controls from ProcessModel JSON.
   *
   * @param root root JSON object containing optional execution settings
   * @param model process model to configure before running
   */
  private static void applyProcessModelExecutionSettings(JsonObject root, ProcessModel model) {
    if (root.has("runStep")) {
      model.setRunStep(root.get("runStep").getAsBoolean());
    }
    if (root.has("maxIterations")) {
      model.setMaxIterations(root.get("maxIterations").getAsInt());
    }
    if (root.has("flowTolerance")) {
      model.setFlowTolerance(root.get("flowTolerance").getAsDouble());
    }
    if (root.has("temperatureTolerance")) {
      model.setTemperatureTolerance(root.get("temperatureTolerance").getAsDouble());
    }
    if (root.has("pressureTolerance")) {
      model.setPressureTolerance(root.get("pressureTolerance").getAsDouble());
    }
  }

  /**
   * Extracts the EOS model name from the input JSON.
   *
   * @param json the input JSON string
   * @return the model name, or "SRK" as default
   */
  private static String extractModel(String json) {
    try {
      JsonObject root = JsonParser.parseString(json).getAsJsonObject();
      if (root.has("areas") && root.get("areas").isJsonObject()) {
        return extractAreaSummary(root.getAsJsonObject("areas"), "model", "SRK");
      }
      if (root.has("fluid") && root.getAsJsonObject("fluid").has("model")) {
        return root.getAsJsonObject("fluid").get("model").getAsString();
      }
    } catch (Exception ignored) {
    }
    return "SRK";
  }

  /**
   * Extracts the mixing rule from the input JSON.
   *
   * @param json the input JSON string
   * @return the mixing rule, or "classic" as default
   */
  private static String extractMixingRule(String json) {
    try {
      JsonObject root = JsonParser.parseString(json).getAsJsonObject();
      if (root.has("areas") && root.get("areas").isJsonObject()) {
        return extractAreaSummary(root.getAsJsonObject("areas"), "mixingRule", "classic");
      }
      if (root.has("fluid") && root.getAsJsonObject("fluid").has("mixingRule")) {
        return root.getAsJsonObject("fluid").get("mixingRule").getAsString();
      }
    } catch (Exception ignored) {
    }
    return "classic";
  }

  /**
   * Counts the number of equipment entries in the process definition.
   *
   * @param json the input JSON string
   * @return the equipment count, or 0 if not parseable
   */
  private static int extractEquipmentCount(String json) {
    try {
      JsonObject root = JsonParser.parseString(json).getAsJsonObject();
      if (root.has("areas") && root.get("areas").isJsonObject()) {
        int count = 0;
        for (Map.Entry<String, com.google.gson.JsonElement> entry : root.getAsJsonObject("areas").entrySet()) {
          count += extractEquipmentCount(entry.getValue().toString());
        }
        return count;
      }
      if (root.has("process") && root.get("process").isJsonArray()) {
        return root.getAsJsonArray("process").size();
      }
      if (root.has("equipment") && root.get("equipment").isJsonArray()) {
        return root.getAsJsonArray("equipment").size();
      }
    } catch (Exception ignored) {
    }
    return 0;
  }

  /**
   * Resolves the process-definition input, accepting either inline JSON or a path to a {@code .json} file.
   *
   * <p>
   * If the trimmed input begins with <code>{</code> or <code>[</code> it is treated as inline JSON and returned
   * unchanged. Otherwise, if it names an existing, readable, regular file whose name ends in {@code .json} (path length
   * &lt;= 4096, file size &gt; 0 and &lt;= 25 MB), the file contents are read as UTF-8 and returned. In all other cases
   * the original input is returned unchanged so the caller can report a clear error.
   * </p>
   *
   * @param input inline process JSON or a filesystem path to a {@code .json} file
   * @return the JSON content to parse, or the original input if it is not a resolvable file
   */
  static String resolveJsonInput(String input) {
    if (input == null) {
      return null;
    }
    String trimmed = input.trim();
    if (trimmed.isEmpty() || trimmed.charAt(0) == '{' || trimmed.charAt(0) == '[') {
      return input;
    }
    try {
      if (trimmed.length() <= 4096 && trimmed.toLowerCase(java.util.Locale.ROOT).endsWith(".json")) {
        java.nio.file.Path path = java.nio.file.Paths.get(trimmed);
        if (java.nio.file.Files.isRegularFile(path) && java.nio.file.Files.isReadable(path)) {
          long size = java.nio.file.Files.size(path);
          if (size > 0 && size <= 25L * 1024L * 1024L) {
            return new String(java.nio.file.Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8);
          }
        }
      }
    } catch (Exception ignored) {
      // Fall through and return the original input; downstream validation reports the error.
    }
    return input;
  }

  /**
   * Normalizes accepted process JSON variants to the canonical schema.
   *
   * <p>
   * Canonical schema expects {@code process} to be an array. Some legacy clients send {@code {"process": {"equipment":
   * [...]}}}. This method converts the legacy shape to the canonical one while preserving all other fields.
   * </p>
   *
   * @param json raw process JSON
   * @return canonical JSON string (or original input if not parseable)
   */
  static String normalizeProcessJson(String json) {
    try {
      JsonObject root = JsonParser.parseString(json).getAsJsonObject();

      if (root.has("areas") && root.get("areas").isJsonObject()) {
        JsonObject areas = root.getAsJsonObject("areas");
        JsonObject normalizedAreas = new JsonObject();
        for (Map.Entry<String, com.google.gson.JsonElement> entry : areas.entrySet()) {
          if (entry.getValue().isJsonObject()) {
            normalizedAreas.add(entry.getKey(),
                JsonParser.parseString(normalizeProcessJson(entry.getValue().toString())).getAsJsonObject());
          } else {
            normalizedAreas.add(entry.getKey(), entry.getValue());
          }
        }
        root.add("areas", normalizedAreas);
        return root.toString();
      }

      if (root.has("fluid") && root.get("fluid").isJsonObject()) {
        JsonObject fluid = root.getAsJsonObject("fluid");
        if (!fluid.has("temperature") && fluid.has("temperature_C")) {
          fluid.addProperty("temperature", fluid.get("temperature_C").getAsDouble() + 273.15);
        }
        if (!fluid.has("pressure") && fluid.has("pressure_bara")) {
          fluid.addProperty("pressure", fluid.get("pressure_bara").getAsDouble());
        }
      }

      if (root.has("process") && root.get("process").isJsonObject()) {
        JsonObject processObj = root.getAsJsonObject("process");
        if (processObj.has("equipment") && processObj.get("equipment").isJsonArray()) {
          root.add("process", processObj.getAsJsonArray("equipment"));
        }
      }

      if (root.has("process") && root.get("process").isJsonArray()) {
        JsonArray processArr = root.getAsJsonArray("process");
        for (int i = 0; i < processArr.size(); i++) {
          JsonObject unit = processArr.get(i).getAsJsonObject();
          JsonObject properties = unit.has("properties") && unit.get("properties").isJsonObject()
              ? unit.getAsJsonObject("properties")
              : new JsonObject();

          if (!properties.has("flowRate") && unit.has("flowRate")) {
            properties.add("flowRate", unit.get("flowRate"));
          }
          if (!properties.has("temperature") && unit.has("temperature")) {
            properties.add("temperature", unit.get("temperature"));
          }
          if (!properties.has("pressure") && unit.has("pressure")) {
            properties.add("pressure", unit.get("pressure"));
          }

          if (properties.size() > 0) {
            normalizeLegacyPropertyObjects(properties);
            unit.add("properties", properties);
          }
        }
      }

      return root.toString();
    } catch (Exception ignored) {
    }
    return json;
  }

  /**
   * Checks whether a JSON string represents a multi-area ProcessModel.
   *
   * @param json the JSON string to inspect
   * @return true if the root object has a JSON object named {@code areas}
   */
  private static boolean isProcessModelJson(String json) {
    try {
      JsonObject root = JsonParser.parseString(json).getAsJsonObject();
      return root.has("areas") && root.get("areas").isJsonObject();
    } catch (Exception e) {
      return false;
    }
  }

  /**
   * Extracts a comma-separated summary of a fluid field across all process-model areas.
   *
   * @param areas the areas object from a ProcessModel JSON document
   * @param fluidField the field to extract from each area's fluid block
   * @param defaultValue fallback value when an area omits the field
   * @return one value, or comma-separated values when areas differ
   */
  private static String extractAreaSummary(JsonObject areas, String fluidField, String defaultValue) {
    List<String> values = new ArrayList<String>();
    for (Map.Entry<String, com.google.gson.JsonElement> entry : areas.entrySet()) {
      if (!entry.getValue().isJsonObject()) {
        continue;
      }
      JsonObject area = entry.getValue().getAsJsonObject();
      String value = defaultValue;
      if (area.has("fluid") && area.get("fluid").isJsonObject() && area.getAsJsonObject("fluid").has(fluidField)) {
        value = area.getAsJsonObject("fluid").get(fluidField).getAsString();
      }
      if (!values.contains(value)) {
        values.add(value);
      }
    }
    if (values.isEmpty()) {
      return defaultValue;
    }
    return join(values, ", ");
  }

  /**
   * Adds validation warnings to a response object.
   *
   * @param response the response object to mutate
   * @param validationIssues validation issues returned by {@link Validator}
   */
  private static void addValidationIssues(JsonObject response, JsonArray validationIssues) {
    if (validationIssues != null && validationIssues.size() > 0) {
      response.add("validationIssues", validationIssues);
      for (JsonElement element : validationIssues) {
        JsonObject issue = element.getAsJsonObject();
        if (isUnusedField(issue)) {
          if (!response.has("warnings")) {
            response.add("warnings", new JsonArray());
          }
          response.getAsJsonArray("warnings").add(issue.get("message").getAsString() + " A default value may be used.");
        }
      }
    }
  }

  /**
   * Builds a validation block for process runner responses.
   *
   * @param preValidationPassed true when pre-flight validation was executed and passed
   * @param validationIssues validation issues from {@link Validator}
   * @return validation JSON block
   */
  private static JsonObject buildProcessValidationBlock(boolean preValidationPassed, JsonArray validationIssues) {
    JsonObject validation = ApiEnvelope.validationStatus(preValidationPassed,
        preValidationPassed ? "preflight" : "not_run", preValidationPassed ? "Pre-flight validation passed"
            : "Pre-flight validation was not run on this internal path");
    validation.add("issues", validationIssues != null ? validationIssues : new JsonArray());
    return validation;
  }

  /**
   * Adds a strict data block while keeping legacy top-level fields.
   *
   * @param response process response object to mutate
   */
  private static void ensureProcessDataBlock(JsonObject response) {
    if (response.has("data")) {
      return;
    }
    JsonObject data = new JsonObject();
    String[] fields = {"processSystemName", "processModelName", "areaCount", "areas", "report", "operatingReport",
        "reliefCases", "convergenceSummary", "convergenceReport", "autoSizing", "designReport", "utilizationSnapshot",
        "bottleneckRanking", "processDefinition", "pythonScript"};
    for (String field : fields) {
      if (response.has(field)) {
        data.add(field, response.get(field));
      }
    }
    if (data.size() > 0) {
      response.add("data", data);
    }
  }

  /**
   * Adds the canonical process definition to a response so clients can inspect, edit, and submit it again.
   *
   * @param response process response object to mutate
   * @param normalizedJson normalized process JSON
   */
  private static void addProcessDefinition(JsonObject response, String normalizedJson) {
    try {
      response.add("processDefinition", JsonParser.parseString(normalizedJson));
      response.addProperty("pythonScript", renderPythonScript(normalizedJson));
    } catch (RuntimeException exception) {
      response.addProperty("processDefinition", normalizedJson);
    }
  }

  /**
   * Renders a standalone Python script that executes the canonical process JSON.
   *
   * <p>
   * Single-area definitions use {@link ProcessSystem#fromJsonAndRun(String)} directly and retain the live process in a
   * {@code process} variable. Multi-area definitions use this runner because it owns the JSON-to-{@link ProcessModel}
   * construction contract, including inter-area links and convergence settings.
   * </p>
   *
   * @param normalizedJson canonical process JSON to embed
   * @return deterministic Python source code
   */
  static String renderPythonScript(String normalizedJson) {
    String processLiteral = GSON.toJson(GSON.toJson(JsonParser.parseString(normalizedJson)));
    StringBuilder script = new StringBuilder();
    script.append("import json\n");
    script.append("from neqsim import jneqsim\n\n");
    script.append("PROCESS_JSON = ").append(processLiteral).append("\n\n");
    if (isProcessModelJson(normalizedJson)) {
      script.append("ProcessRunner = jneqsim.mcp.runners.ProcessRunner\n");
      script.append("response = json.loads(str(ProcessRunner.validateAndRun(PROCESS_JSON)))\n");
      script.append("if response.get(\"status\") != \"success\":\n");
      script.append("    raise RuntimeError(json.dumps(response, indent=2))\n");
      script.append("print(json.dumps(response, indent=2))\n");
    } else {
      script.append("ProcessSystem = jneqsim.process.processmodel.ProcessSystem\n");
      script.append("result = ProcessSystem.fromJsonAndRun(PROCESS_JSON)\n");
      script.append("if result.isError():\n");
      script.append("    raise RuntimeError(str(result.toJson()))\n");
      script.append("process = result.getProcessSystem()\n");
      script.append("print(str(result.toJson()))\n");
    }
    return script.toString();
  }

  /**
   * Adds validation warnings to provenance limitations.
   *
   * @param provenance the provenance object to mutate
   * @param validationIssues validation issues returned by {@link Validator}
   */
  private static void addValidationIssueLimitations(ResultProvenance provenance, JsonArray validationIssues) {
    if (validationIssues == null) {
      return;
    }
    for (int i = 0; i < validationIssues.size(); i++) {
      JsonObject issue = validationIssues.get(i).getAsJsonObject();
      if (issue.has("message")) {
        provenance.addLimitation("Validation warning: " + issue.get("message").getAsString());
      }
    }
  }

  /**
   * Converts a string list to a JSON array.
   *
   * @param values values to convert
   * @return JSON array containing the string values
   */
  private static JsonArray toJsonArray(List<String> values) {
    JsonArray array = new JsonArray();
    for (String value : values) {
      array.add(value);
    }
    return array;
  }

  /**
   * Joins string values with a delimiter.
   *
   * @param values values to join
   * @param delimiter delimiter between values
   * @return joined string
   */
  private static String join(List<String> values, String delimiter) {
    StringBuilder builder = new StringBuilder();
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        builder.append(delimiter);
      }
      builder.append(values.get(i));
    }
    return builder.toString();
  }

  /**
   * Converts legacy {value, unit} property objects to [value, unit] arrays expected by the JsonProcessBuilder
   * reflection setter logic.
   *
   * @param properties mutable properties object
   */
  private static void normalizeLegacyPropertyObjects(JsonObject properties) {
    String[] unitAwareKeys = {"flowRate", "temperature", "pressure"};
    for (String key : unitAwareKeys) {
      if (properties.has(key) && properties.get(key).isJsonObject()) {
        JsonObject obj = properties.getAsJsonObject(key);
        if (obj.has("value") && obj.has("unit")) {
          JsonArray arr = new JsonArray();
          arr.add(obj.get("value"));
          arr.add(obj.get("unit"));
          properties.add(key, arr);
        }
      }
    }
  }

  /** A bounded diagnostic snapshot, independent of the failed pipe's mutable state. */
  private static final class PipePressureFailure extends SimulationResult.ErrorDetail {
    /** Maximum number of pressure values retained in the diagnostic snapshot. */
    private static final int MAX_POINTS = 32;
    /** Index of the first failed pipe increment. */
    private final int failedIncrement;
    /** Total number of pipe increments. */
    private final int totalIncrements;
    /** Bounded copy of the valid pressure profile before failure. */
    private final double[] pressures;

    /**
     * Creates a bounded diagnostic snapshot for a failed pipe pressure profile.
     *
     * @param unit failed pipe unit name
     * @param reason failure description
     * @param total total number of pipe increments
     * @param profile pressure profile including the failed increment
     */
    private PipePressureFailure(String unit, String reason, int total, double[] profile) {
      super("PROCESS_EXECUTION_FAILED",
          reason + " in " + unit + " at increment " + (profile.length - 1) + " of " + total + ". Last valid pressure "
              + profile[profile.length - 2] + " bara at increment " + (profile.length - 2) + ".",
          unit, "Check inlet pressure, flow, diameter and elevation. Partial pressures are diagnostic only.");
      failedIncrement = profile.length - 1;
      totalIncrements = total;
      pressures = java.util.Arrays.copyOfRange(profile, Math.max(0, failedIncrement - MAX_POINTS), failedIncrement);
    }

    @Override
    public JsonObject toJsonObject() {
      JsonObject error = super.toJsonObject();
      JsonObject partial = new JsonObject();
      partial.addProperty("failedIncrement", failedIncrement);
      partial.addProperty("totalIncrements", totalIncrements);
      partial.addProperty("lastValidIncrement", failedIncrement - 1);
      partial.addProperty("lastValidPressureBara", pressures[pressures.length - 1]);
      partial.addProperty("firstReportedIncrement", failedIncrement - pressures.length);
      partial.add("pressureBara", GSON.toJsonTree(pressures));
      error.add("partialResults", partial);
      return error;
    }
  }

  /**
   * Recover the pressure prefix only for the failed forward calculation. The inlet is point zero, and the last profile
   * entry is the rejected trial. Inverse solves can leave a probe profile that is not a physical result.
   *
   * @param process failed process
   * @param fallback original execution warning
   * @return the pressure diagnostic when available, otherwise the original warning
   */
  private static SimulationResult.ErrorDetail pipePressureFailure(ProcessSystem process,
      SimulationResult.ErrorDetail fallback) {
    if (process == null) {
      return fallback;
    }
    String name = process.getRunStatus().getFailedUnitName();
    String cause = process.getRunStatus().getFailedUnitError();
    if (name == null || cause == null || !(cause.startsWith("Non-positive pipeline pressure:")
        || cause.equals("Non-finite pipeline outlet pressure"))) {
      return fallback;
    }
    ProcessEquipmentInterface unit = process.getUnit(name);
    if (!(unit instanceof PipeBeggsAndBrills)) {
      return fallback;
    }
    PipeBeggsAndBrills pipe = (PipeBeggsAndBrills) unit;
    if (pipe.getCalculationMode() != PipeBeggsAndBrills.CalculationMode.CALCULATE_OUTLET_PRESSURE) {
      return fallback;
    }
    double[] profile = pipe.getPressureProfile();
    int failed = profile.length - 1;
    if (failed < 1 || failed > pipe.getNumberOfIncrements()) {
      return fallback;
    }
    for (int i = 0; i < failed; i++) {
      if (!Double.isFinite(profile[i]) || profile[i] <= 0.0) {
        return fallback;
      }
    }
    if (Double.isFinite(profile[failed]) && profile[failed] > 0.0) {
      return fallback;
    }
    String reason = Double.isFinite(profile[failed]) ? "Non-positive pipeline pressure"
        : "Non-finite pipeline pressure";
    return new PipePressureFailure(name, reason, pipe.getNumberOfIncrements(), profile);
  }

  /**
   * Finds the first builder warning that means the flowsheet that ran is not the flowsheet that was requested.
   *
   * <p>
   * The builder downgrades unit-creation, wiring and property problems to warnings so a partial flowsheet can still be
   * inspected. For the tool these are failed runs: an unknown equipment type is dropped, an unwired unit never receives
   * its feed, and a property that was not applied leaves a default such as zero pipe length.
   * </p>
   *
   * @param result simulation result whose warnings are inspected
   * @return the blocking diagnostic, or null if the build succeeded or already has a primary error
   */
  private static SimulationResult.ErrorDetail firstBlockingBuildWarning(SimulationResult result) {
    if (result.isError()) {
      return null;
    }
    SimulationResult.ErrorDetail executionFailure = null;
    for (String warning : result.getWarnings()) {
      if (warning.startsWith("Unresolved inlet")) {
        return new SimulationResult.ErrorDetail("UNRESOLVED_INLET",
            "Process ran with disconnected equipment: " + warning, null,
            "Use a defined unit name or unit.port reference. Call validateInput to list unresolved inlets.");
      }
      if (warning.startsWith("[UNIT_ERROR]")) {
        return new SimulationResult.ErrorDetail("UNIT_NOT_CREATED", warning, null,
            "Use an equipment type from getSchema(run_process, input). For well networks use WellNetworkJsonSolver.solve.");
      }
      if (warning.startsWith("Cannot set inlet stream on") || warning.startsWith("Error wiring inlet")) {
        return new SimulationResult.ErrorDetail("INLET_NOT_WIRED", warning, null,
            "Check the inlet reference and use an equipment type that accepts a process inlet stream.");
      }
      if (warning.startsWith("Property '") || warning.startsWith("Error setting '")) {
        return new SimulationResult.ErrorDetail("PROPERTY_NOT_APPLIED", warning, null,
            "Check the property and setter with inspectApi. Supply the documented value and unit.");
      }
      if (executionFailure == null && warning.startsWith("process.run() threw")) {
        executionFailure = new SimulationResult.ErrorDetail("PROCESS_EXECUTION_FAILED", warning, null,
            "Check the equipment specifications and retry the run.");
      }
    }
    return executionFailure == null ? null : pipePressureFailure(result.getProcessSystem(), executionFailure);
  }

  /**
   * Creates a standard error JSON response.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @return JSON error string
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject result = new JsonObject();
    result.addProperty("status", "error");

    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    if (remediation != null) {
      err.addProperty("remediation", remediation);
    }
    errors.add(err);
    result.add("errors", errors);

    ApiEnvelope.applyStandardFields(result, "runProcess", null,
        ApiEnvelope.validationStatus(false, "input_or_simulation", message),
        ApiEnvelope.qualityGate("failed", message, true));

    return GSON.toJson(result);
  }

  /**
   * Creates a standard error JSON response from detailed simulation errors.
   *
   * @param errors simulation errors to expose
   * @param warnings non-fatal warnings to expose
   * @return JSON error string
   */
  private static String errorJson(List<SimulationResult.ErrorDetail> errors, List<String> warnings) {
    JsonObject result = new JsonObject();
    result.addProperty("status", "error");

    JsonArray errorArray = new JsonArray();
    for (SimulationResult.ErrorDetail error : errors) {
      errorArray.add(error.toJsonObject());
    }
    result.add("errors", errorArray);

    if (warnings != null && !warnings.isEmpty()) {
      JsonArray warningArray = new JsonArray();
      for (String warning : warnings) {
        warningArray.add(warning);
      }
      result.add("warnings", warningArray);
    }

    ApiEnvelope.applyStandardFields(result, "runProcess", null,
        ApiEnvelope.validationStatus(false, "build_or_simulation", "Process build or simulation returned errors"),
        ApiEnvelope.qualityGate("failed", "Process build or simulation returned errors", true));

    return GSON.toJson(result);
  }

  /**
   * Mutable container for ProcessModel build results.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class ProcessModelBuildResult {
    /** Built multi-area process model. */
    private final ProcessModel model = new ProcessModel();
    /** Build errors that prevent execution. */
    private final List<SimulationResult.ErrorDetail> errors = new ArrayList<SimulationResult.ErrorDetail>();
    /** Non-blocking build warnings. */
    private final List<String> warnings = new ArrayList<String>();

    /**
     * Creates an empty multi-area build result.
     */
    private ProcessModelBuildResult() {
    }
  }
}
