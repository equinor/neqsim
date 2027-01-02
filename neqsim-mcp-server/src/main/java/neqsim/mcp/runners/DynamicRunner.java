package neqsim.mcp.runners;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import neqsim.mcp.catalog.InputFieldCheck;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.measurementdevice.WaterLevelTransmitter;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.DynamicProcessHelper;

/**
 * Stateless dynamic simulation runner for MCP integration.
 *
 * <p>
 * Takes a process JSON (same format as {@link ProcessRunner}), instruments it with controllers and measurement devices
 * using {@link DynamicProcessHelper}, then runs a transient simulation for a specified duration. Returns time-series
 * data from all transmitters and controllers.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class DynamicRunner {

  /** Maximum number of time steps accepted by the dynamic runner. */
  private static final int MAX_STEPS = 10000;

  /** Part of the mass in a vessel that the flows may miss before the result needs review. */
  private static final double MASS_BALANCE_LIMIT = 1.0e-3;

  /** Gson instance used to produce runner responses. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private DynamicRunner() {
  }

  /**
   * Screen measured excursions, allowing initially dry vessels to stay dry.
   *
   * @param tag transmitter name
   * @param device measurement source
   * @param values samples including the initial condition
   * @param warnings review findings
   */
  private static void checkTrend(String tag, MeasurementDeviceInterface device, JsonArray values, JsonArray warnings) {
    double initial = values.get(0).getAsDouble();
    for (JsonElement sample : values) {
      double value = sample.getAsDouble();
      if (!Double.isFinite(value)) {
        warnings.add(tag + ": non-finite measurement");
        return;
      }
      if (device instanceof PressureTransmitter && (value <= 0 || Math.abs(value - initial) > 0.5 * initial)) {
        warnings.add(tag + ": nonpositive pressure or excursion above 50% from initial pressure");
        return;
      }
      if (device instanceof LevelTransmitter && (value >= 0.9 || value < 0 || (initial > 0 && value == 0))) {
        warnings.add(tag + ": liquid level reached 90% or vessel emptied");
        return;
      }
      if (device instanceof WaterLevelTransmitter && initial > 0 && value == 0) {
        warnings.add(tag + ": the water layer is gone, so oil or gas can leave through the water outlet");
        return;
      }
    }
  }

  /**
   * Compares the mass in each separator with the start mass and all flow in and out.
   *
   * @param process process after the dynamic run
   * @param warnings review findings
   * @return error for each separator that had a dynamic calculation
   */
  private static JsonArray vesselMassBalances(ProcessSystem process, JsonArray warnings) {
    JsonArray balances = new JsonArray();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof Separator && !unit.getCalculateSteadyState()) {
        Separator separator = (Separator) unit;
        double fraction = separator.getTransientMassBalanceErrorFraction();
        JsonObject balance = new JsonObject();
        balance.addProperty("name", unit.getName());
        balance.addProperty("error_kg", separator.getTransientMassBalanceError());
        balance.addProperty("errorPartOfMass", fraction);
        balances.add(balance);
        if (!(fraction <= MASS_BALANCE_LIMIT)) {
          warnings.add(unit.getName() + ": the mass in the vessel differs from the flows in and out by "
              + String.format(java.util.Locale.ROOT, "%.2g", 100.0 * fraction) + " %. Use a shorter time step");
        }
      }
    }
    return balances;
  }

  /**
   * Check automatic loops against their declared bounds, excluding the initial null command.
   *
   * @param data recorded dynamic results
   * @param warnings review findings
   */
  static void checkControllerLimits(JsonObject data, JsonArray warnings) {
    JsonObject specification = data.getAsJsonObject("controlPhilosophy");
    if (specification == null || !specification.has("loops")) {
      return;
    }
    for (JsonElement element : specification.getAsJsonArray("loops")) {
      JsonObject loop = element.getAsJsonObject();
      if (!loop.has("minOutput") || (loop.has("mode") && "MANUAL".equals(loop.get("mode").getAsString()))) {
        continue;
      }
      String tag = loop.get("tag").getAsString();
      JsonArray samples = data.getAsJsonObject("controllerOutput").getAsJsonArray(tag);
      int limited = 0;
      for (int i = 1; i < samples.size(); i++) {
        double response = samples.get(i).getAsDouble();
        if (response <= loop.get("minOutput").getAsDouble() || response >= loop.get("maxOutput").getAsDouble()) {
          limited++;
        }
      }
      if (limited * 2 > samples.size() - 1) {
        warnings.add(tag + ": output at a limit for more than half the steps");
      }
    }
  }

  /**
   * Runs a dynamic (transient) simulation from a JSON input.
   *
   * <p>
   * Input JSON must include:
   * </p>
   * <ul>
   * <li>"processJson" — a process specification (same format as runProcess)</li>
   * <li>"duration_seconds" — total simulation duration</li>
   * <li>"timeStep_seconds" — time step for each transient step</li>
   * <li>"tuning" (optional) — controller tuning parameters</li>
   * <li>"boundarySchedule" (optional) — pressure or mass flow of a feed against time</li>
   * <li>"events" (optional) — list of valve commands</li>
   * <li>"initialLevels" (optional) — oil and interface level of three-phase separators at the start</li>
   * <li>"dynamicPreparation" (optional) — sizing before the run</li>
   * </ul>
   *
   * @param json the JSON dynamic simulation specification
   * @return a JSON string with time-series results
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide a valid JSON dynamic simulation specification");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (JsonParseException | IllegalStateException e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    long startTime = System.currentTimeMillis();
    // The simulated time that was reached, or a negative value before the transient starts.
    double reachedTime = -1.0;

    try {
      DynamicInput.normalize(input);
      // --- Build and run steady-state process first ---
      if (!input.has("processJson")) {
        return errorJson("MISSING_PROCESS", "No 'processJson' provided",
            "Provide a 'processJson' field with the process specification");
      }

      String processJsonStr = input.get("processJson").isJsonObject()
          ? GSON.toJson(input.getAsJsonObject("processJson"))
          : ModelRegistry.resolve(DynamicInput.string(input, "processJson", "processJson",
              "Give the process definition as an object, or the modelId of a registered model."));
      String normalizedProcessJson = checkDefinition(input, ProcessRunner.normalizeProcessJson(processJsonStr));

      java.util.concurrent.atomic.AtomicReference<ProcessSystem> initialized = new java.util.concurrent.atomic.AtomicReference<ProcessSystem>();
      java.util.concurrent.atomic.AtomicReference<ProcessModel> initializedModel = new java.util.concurrent.atomic.AtomicReference<ProcessModel>();
      String ssResult = ProcessRunner.validateAndRun(normalizedProcessJson, initialized::set, initializedModel::set);
      JsonObject ssResponse = JsonParser.parseString(ssResult).getAsJsonObject();
      JsonObject preparation = null;
      if (input.has("dynamicPreparation") && initialized.get() != null
          && "success".equals(ssResponse.get("status").getAsString())
          && ssResponse.getAsJsonObject("validation").get("valid").getAsBoolean()) {
        DynamicPreparation design = new DynamicPreparation(input.getAsJsonObject("dynamicPreparation"));
        preparation = design.prepare(initialized.getAndSet(null),
            JsonParser.parseString(normalizedProcessJson).getAsJsonObject());
        normalizedProcessJson = preparation.get("processJson").toString();
        ssResponse = JsonParser
            .parseString(ProcessRunner.validateAndRun(normalizedProcessJson, initialized::set, initializedModel::set))
            .getAsJsonObject();
      }
      if (!"success".equals(ssResponse.get("status").getAsString())
          || !ssResponse.getAsJsonObject("validation").get("valid").getAsBoolean()) {
        ssResponse.addProperty("status", "error");
        ssResponse.addProperty("tool", "runDynamic");
        ssResponse.addProperty("upstreamTool", "runProcess");
        ApiEnvelope.applyStandardFields(ssResponse, "runDynamic", null,
            ApiEnvelope.validationStatus(false, "steady-state",
                "Steady-state process simulation failed before dynamic run"),
            ApiEnvelope.qualityGate("failed", "Dynamic run blocked by steady-state process failure", true));
        return GSON.toJson(ssResponse);
      }

      java.util.List<String> fluidWarnings = InputFieldCheck
          .processFluidWarnings(JsonParser.parseString(normalizedProcessJson).getAsJsonObject());
      ProcessModel processModel = initializedModel.get();
      if (processModel != null) {
        JsonArray areaWarnings = new JsonArray();
        fluidWarnings.forEach(areaWarnings::add);
        DynamicInput.warnUnusedFields(input, JsonParser.parseString(normalizedProcessJson).getAsJsonObject(),
            areaWarnings);
        JsonObject areaResults = new JsonObject();
        DynamicAntiSurge.addResults(JsonParser.parseString(normalizedProcessJson).getAsJsonObject(), ssResponse, null,
            areaResults, areaWarnings);
        return runProcessModelDynamic(input, processModel, startTime, areaResults, areaWarnings);
      }

      ProcessSystem process = initialized.get();
      if (process == null) {
        return errorJson("DYNAMIC_MODEL_NOT_RETAINED", "runDynamic could not retain the initialized process",
            "Validate the process definition and retry.");
      }

      // --- Instrument with controllers ---
      double[] timeGrid;
      double timeStep;
      try {
        BigDecimal requestedStep = input.has("timeStep_seconds") ? input.get("timeStep_seconds").getAsBigDecimal()
            : BigDecimal.ONE;
        BigDecimal requestedDuration = input.has("duration_seconds") ? input.get("duration_seconds").getAsBigDecimal()
            : BigDecimal.valueOf(600);
        timeGrid = buildTimeGrid(requestedDuration, requestedStep);
        timeStep = requestedStep.doubleValue();
      } catch (IllegalArgumentException e) {
        return errorJson("INVALID_TIME_GRID", e.getMessage(),
            "Use positive finite values with at most 10000 distinct integration steps.");
      }

      DynamicLoops.requireOneValvePerStream(process);
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        if (unit instanceof Separator) {
          ((Separator) unit).prepareDryGasStartup();
        }
      }
      DynamicInitialLevels initialLevels = new DynamicInitialLevels(input, process);
      JsonArray startLevels = initialLevels.startLevels();
      DynamicProcessHelper helper = new DynamicProcessHelper(process);
      helper.setDefaultTimeStep(timeStep);

      // Apply optional tuning
      if (input.has("tuning")) {
        applyTuning(helper, input.getAsJsonObject("tuning"));
      }

      JsonObject definition = JsonParser.parseString(normalizedProcessJson).getAsJsonObject();
      DynamicBoundaryScenario scenario = new DynamicBoundaryScenario(input, definition, process);
      helper.instrumentAndControl(!definition.has("controlPhilosophy"));
      DynamicControlPhilosophy philosophy = new DynamicControlPhilosophy(process, helper, definition);
      DynamicLoops loops = new DynamicLoops(process, helper.getControllers(), definition);
      DynamicAntiSurgeLoops antiSurge = DynamicAntiSurge.connect(process, definition, ssResponse);
      DynamicRiserCoupling riser = DynamicRiserCoupling.connect(process, definition);
      DynamicValveEvents events = new DynamicValveEvents(process,
          input.has("events") ? input.getAsJsonArray("events") : new JsonArray(), timeGrid);
      timeGrid = events.times();
      philosophy.protection().sample(0.0);
      events.sample(0, philosophy.protection().latchedValves());
      scenario.sample(0.0);
      philosophy.record();
      loops.record();
      antiSurge.record(0.0);
      DynamicVesselHistory vessels = new DynamicVesselHistory(process, preparation != null || input.has("events"));
      vessels.record();
      if (riser != null) {
        riser.sampleState();
      }

      // --- Run transient ---
      int steps = timeGrid.length - 1;
      double previousTime = 0.0;
      reachedTime = 0.0;

      // Collect time-series for all transmitters
      java.util.Map<String, MeasurementDeviceInterface> transmitters = helper.getTransmitters();

      // Time-series arrays
      JsonArray timeArr = new JsonArray();
      java.util.Map<String, JsonArray> series = new java.util.LinkedHashMap<String, JsonArray>();
      for (String tag : transmitters.keySet()) {
        series.put(tag, new JsonArray());
      }

      // Record initial state
      timeArr.add(0.0);
      for (java.util.Map.Entry<String, MeasurementDeviceInterface> entry : transmitters.entrySet()) {
        series.get(entry.getKey()).add(entry.getValue().getMeasuredValue());
      }

      // Run transient steps
      for (int step = 1; step <= steps; step++) {
        double t = timeGrid[step];
        java.util.UUID stepId = java.util.UUID.randomUUID();
        if (riser != null) {
          riser.beforeStep();
        }
        process.runTransient(t - previousTime, stepId);
        if (!stepId.equals(process.getCalculationIdentifier())) {
          throw new IllegalStateException("Transient step was interrupted at " + previousTime + " s");
        }
        if (riser != null) {
          riser.afterStep(t - previousTime);
        }
        previousTime = t;
        reachedTime = t;
        philosophy.protection().sample(t);
        events.sample(t, philosophy.protection().latchedValves());
        scenario.sample(t);
        philosophy.record();
        loops.record();
        antiSurge.record(t);
        vessels.record();
        if (riser != null) {
          riser.sampleState();
        }
        timeArr.add(t);
        for (java.util.Map.Entry<String, MeasurementDeviceInterface> entry : transmitters.entrySet()) {
          series.get(entry.getKey()).add(entry.getValue().getMeasuredValue());
        }
      }

      // --- Build response ---
      JsonObject data = new JsonObject();
      data.addProperty("duration_seconds", timeGrid[steps]);
      data.addProperty("timeStep_seconds", timeStep);
      data.addProperty("totalSteps", steps);
      data.add("time_seconds", timeArr);
      scenario.addResults(data);
      if (input.has("initialLevels")) {
        data.add("initialLevels", startLevels);
      }
      philosophy.addResults(data);
      if (preparation != null) {
        data.add("dynamicPreparation", preparation);
      }
      if (input.has("events")) {
        data.add("events", input.get("events"));
        data.add("eventOpening_percent", events.openings());
      }
      if (preparation != null || input.has("events")) {
        data.add("vessels", vessels.results());
      }

      JsonObject seriesObj = new JsonObject();
      JsonArray warnings = philosophy.recycleWarnings();
      if (riser != null) {
        riser.addResults(data, warnings);
      }
      scenario.addWarnings(warnings);
      DynamicInput.warnUnusedFields(input, definition, warnings);
      fluidWarnings.forEach(warnings::add);
      DynamicAntiSurge.addResults(definition, ssResponse, antiSurge, data, warnings);
      JsonObject capabilities = new JsonObject();
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        capabilities.addProperty(unit.getName(), unit.getDynamicCapability().name());
      }
      data.add("dynamicCapabilities", capabilities);
      JsonArray massBalances = vesselMassBalances(process, warnings);
      if (massBalances.size() > 0) {
        data.add("separatorMassBalance", massBalances);
      }
      for (java.util.Map.Entry<String, JsonArray> entry : series.entrySet()) {
        checkTrend(entry.getKey(), transmitters.get(entry.getKey()), entry.getValue(), warnings);
        JsonObject tagData = new JsonObject();
        tagData.addProperty("unit", transmitters.get(entry.getKey()).getUnit());
        if (preparation != null) {
          tagData.addProperty("minimum", transmitters.get(entry.getKey()).getMinimumValue());
          tagData.addProperty("maximum", transmitters.get(entry.getKey()).getMaximumValue());
        }
        tagData.add("values", entry.getValue());
        seriesObj.add(entry.getKey(), tagData);
      }
      data.add("transmitters", seriesObj);
      checkControllerLimits(data, warnings);

      data.add("controllers", loops.results(warnings));

      JsonObject response = new JsonObject();
      response.addProperty("status", "success");
      response.add("data", data);
      response.add("warnings", warnings);

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("dynamic process simulation (transient)");
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runDynamic"));
      provenance.addValidationPassed("steady_state_process_completed");
      provenance.addValidationPassed("transient_steps_completed");
      response.add("provenance", GSON.toJsonTree(provenance));

      ApiEnvelope.applyStandardFields(response, "runDynamic", provenance,
          ApiEnvelope.validationStatus(true, "transient", "Dynamic simulation completed"),
          warnings.size() == 0 ? ApiEnvelope.qualityGate("passed", "Dynamic simulation completed", true)
              : ApiEnvelope.qualityGate("warning", "Dynamic trends require review", true));

      return GSON.toJson(response);
    } catch (DynamicInput.InvalidField e) {
      return errorJson("INPUT_ERROR", e.getMessage(), e.getRemediation());
    } catch (RuntimeException e) {
      String hint = failureHint(e, reachedTime);
      String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
      if (msg != null
          && (msg.contains("gasOutStream") || msg.contains("liquidOutStream") || msg.contains("no inlet stream"))) {
        hint = "A separator has no inlet stream wired — dynamic mode cannot initialize its gas/"
            + "liquid outlet streams. Add an 'inlet' field on every separator in the process JSON"
            + " (e.g. {\"type\":\"separator\",\"name\":\"sep\",\"inlet\":\"feed\"}). For pure"
            + " depressurization, use a low-flow feed stream to seed the separator inventory and"
            + " route the gas outlet to a throttling/blowdown valve.";
      }
      return errorJson("DYNAMIC_ERROR", "Dynamic simulation failed: " + msg, hint);
    }
  }

  /**
   * Checks the blocks of the process definition that only a dynamic run reads.
   *
   * @param input dynamic request
   * @param processJson normalized process definition
   * @return definition for the steady-state solve, with the anti-surge systems of the request
   */
  private static String checkDefinition(JsonObject input, String processJson) {
    JsonObject definition;
    try {
      definition = JsonParser.parseString(processJson).getAsJsonObject();
    } catch (JsonParseException | IllegalStateException e) {
      // The steady-state solve explains a definition that is not valid JSON.
      return processJson;
    }
    DynamicRiserCoupling.checkDefinition(input, definition);
    DynamicControlPhilosophy.checkShape(definition);
    if (definition.has("highPressureTrip")) {
      DynamicBoundaryScenario.checkTrip(definition);
    }
    return DynamicAntiSurge.moveIntoDefinition(input, definition) ? GSON.toJson(definition) : processJson;
  }

  /**
   * Applies the gains that the request gives for the automatic controllers.
   *
   * @param helper instrument registry
   * @param tuning checked tuning block
   */
  private static void applyTuning(DynamicProcessHelper helper, JsonObject tuning) {
    for (String type : DynamicInput.TUNING_FIELDS) {
      if (!tuning.has(type)) {
        continue;
      }
      double kp = tuning.getAsJsonObject(type).get("kp").getAsDouble();
      double ti = tuning.getAsJsonObject(type).get("ti").getAsDouble();
      if ("pressure".equals(type)) {
        helper.setPressureTuning(kp, ti);
      } else if ("level".equals(type)) {
        helper.setLevelTuning(kp, ti);
      } else if ("flow".equals(type)) {
        helper.setFlowTuning(kp, ti);
      } else {
        helper.setTemperatureTuning(kp, ti);
      }
    }
  }

  /**
   * Gives advice that fits the point where the run stopped. A failed steady state has its own reply, so the steady
   * state is not the cause of an error that reaches this method after the solve.
   *
   * @param error error that stopped the run
   * @param reachedTime simulated time in seconds, or a negative value before the transient starts
   * @return advice for the reply
   */
  private static String failureHint(RuntimeException error, double reachedTime) {
    if (reachedTime >= 0.0) {
      return "The steady state was solved. The dynamic run stopped after " + reachedTime
          + " s. Correct what the message names. For a numerical failure, use a shorter timeStep_seconds.";
    }
    if (error instanceof IllegalArgumentException) {
      return "Correct the field or the equipment that the message names.";
    }
    return "Ensure process is valid and converges in steady-state first";
  }

  /**
   * Runs coordinated native transient steps across every area in a ProcessModel.
   *
   * <p>
   * Multi-area execution deliberately accepts only the compact process definition and time-grid fields. Tool-level
   * preparation, events, tuning, and scenarios remain single-area features until their references are area-qualified.
   * Rejecting them prevents a request from appearing to succeed while silently ignoring engineering intent.
   * </p>
   *
   * @param input dynamic request
   * @param model initialized multi-area model retained from the steady-state build
   * @param startTime request start time in milliseconds
   * @param areaResults extra results for the reply
   * @param areaWarnings extra warnings for the reply
   * @return standard runDynamic response
   */
  private static String runProcessModelDynamic(JsonObject input, ProcessModel model, long startTime,
      JsonObject areaResults, JsonArray areaWarnings) {
    for (java.util.Map.Entry<String, JsonElement> field : input.entrySet()) {
      String name = field.getKey();
      if (!"processJson".equals(name) && !"duration_seconds".equals(name) && !"timeStep_seconds".equals(name)) {
        return errorJson("UNSUPPORTED_MULTI_AREA_DYNAMIC_OPTION",
            "Multi-area runDynamic does not yet support tool-level field '" + name + "'",
            "Remove the field, or use a single process area. Native controllers declared inside each area still run.");
      }
    }

    double[] timeGrid;
    double timeStep;
    try {
      BigDecimal requestedStep = input.has("timeStep_seconds") ? input.get("timeStep_seconds").getAsBigDecimal()
          : BigDecimal.ONE;
      BigDecimal requestedDuration = input.has("duration_seconds") ? input.get("duration_seconds").getAsBigDecimal()
          : BigDecimal.valueOf(600);
      timeGrid = buildTimeGrid(requestedDuration, requestedStep);
      timeStep = requestedStep.doubleValue();
    } catch (IllegalArgumentException e) {
      return errorJson("INVALID_TIME_GRID", e.getMessage(),
          "Use positive finite values with at most 10000 distinct integration steps.");
    }

    java.util.List<String> areaNames = model.getProcessSystemNames();
    JsonArray areas = new JsonArray();
    JsonObject areaTimes = new JsonObject();
    JsonObject capabilities = new JsonObject();
    for (String areaName : areaNames) {
      ProcessSystem area = model.get(areaName);
      areas.add(areaName);
      JsonArray times = new JsonArray();
      times.add(area.getTime());
      areaTimes.add(areaName, times);
      JsonObject areaCapabilities = new JsonObject();
      for (ProcessEquipmentInterface unit : area.getUnitOperations()) {
        if (unit instanceof Separator) {
          ((Separator) unit).prepareDryGasStartup();
        }
        areaCapabilities.addProperty(unit.getName(), unit.getDynamicCapability().name());
      }
      capabilities.add(areaName, areaCapabilities);
    }

    JsonArray time = new JsonArray();
    time.add(0.0);
    double previousTime = 0.0;
    int steps = timeGrid.length - 1;
    for (int step = 1; step <= steps; step++) {
      double currentTime = timeGrid[step];
      java.util.UUID stepId = java.util.UUID.randomUUID();
      model.runTransientTransactional(currentTime - previousTime, stepId);
      for (String areaName : areaNames) {
        ProcessSystem area = model.get(areaName);
        if (!stepId.equals(area.getCalculationIdentifier())) {
          throw new IllegalStateException(
              "Multi-area transient step was interrupted in area '" + areaName + "' at " + previousTime + " s");
        }
        areaTimes.getAsJsonArray(areaName).add(area.getTime());
      }
      previousTime = currentTime;
      time.add(currentTime);
    }

    JsonObject data = new JsonObject();
    data.addProperty("duration_seconds", timeGrid[steps]);
    data.addProperty("timeStep_seconds", timeStep);
    data.addProperty("totalSteps", steps);
    data.addProperty("multiArea", true);
    data.addProperty("areaCount", areaNames.size());
    data.add("areas", areas);
    data.add("time_seconds", time);
    data.add("areaTime_seconds", areaTimes);
    data.add("dynamicCapabilities", capabilities);

    JsonArray warnings = new JsonArray();
    warnings.add("Multi-area runDynamic uses native ProcessModel transactional stepping; automatic transmitter "
        + "instrumentation is currently single-area only.");
    warnings.add("Tool-level dynamicPreparation, events, tuning, and scenario fields require area-qualified "
        + "references and are rejected for multi-area requests.");
    warnings.addAll(areaWarnings);
    areaResults.entrySet().forEach(entry -> data.add(entry.getKey(), entry.getValue()));

    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    response.add("data", data);
    response.add("warnings", warnings);

    ResultProvenance provenance = new ResultProvenance();
    provenance.setCalculationType("multi-area dynamic process simulation (transactional transient)");
    provenance.setConverged(true);
    provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
    provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("runDynamic"));
    provenance.addValidationPassed("steady_state_process_model_completed");
    provenance.addValidationPassed("transactional_multi_area_transient_steps_completed");
    response.add("provenance", GSON.toJsonTree(provenance));

    ApiEnvelope.applyStandardFields(response, "runDynamic", provenance,
        ApiEnvelope.validationStatus(true, "transient", "Multi-area dynamic simulation completed"),
        ApiEnvelope.qualityGate("warning",
            "Transactional area stepping passed; area-qualified instrumentation and events remain pending", true));
    return GSON.toJson(response);
  }

  /**
   * Builds the integration and reporting grid using the submitted decimal values, rounding each sample to double only
   * once. The last sample is exactly the requested duration in double precision.
   *
   * @param duration the requested duration in seconds
   * @param timeStep the requested nominal step in seconds
   * @return strictly increasing sample times, including zero and the duration
   * @throws IllegalArgumentException if the grid exceeds the step limit or is not representable
   */
  static double[] buildTimeGrid(BigDecimal duration, BigDecimal timeStep) {
    double finalTime = duration.doubleValue();
    double nominalStep = timeStep.doubleValue();
    if (!Double.isFinite(finalTime) || finalTime <= 0.0 || !Double.isFinite(nominalStep) || nominalStep <= 0.0) {
      throw new IllegalArgumentException("Duration and time step must be positive finite numbers.");
    }
    if (duration.compareTo(timeStep.multiply(BigDecimal.valueOf(MAX_STEPS))) > 0) {
      throw new IllegalArgumentException("Time grid exceeds the 10000-step limit.");
    }
    int steps = duration.divide(timeStep, 0, RoundingMode.CEILING).intValueExact();
    double[] grid = new double[steps + 1];
    for (int step = 1; step <= steps; step++) {
      grid[step] = step == steps ? finalTime : timeStep.multiply(BigDecimal.valueOf(step)).doubleValue();
      if (grid[step] <= grid[step - 1]) {
        throw new IllegalArgumentException("Time samples are not distinct in double precision.");
      }
    }
    return grid;
  }

  /**
   * Creates a standard error JSON string.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @return the error JSON string
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    err.addProperty("remediation", remediation);
    errors.add(err);
    error.add("errors", errors);
    ApiEnvelope.applyStandardFields(error, "runDynamic", null,
        ApiEnvelope.validationStatus(false, "transient", message), ApiEnvelope.qualityGate("failed", message, true));
    return GSON.toJson(error);
  }
}
