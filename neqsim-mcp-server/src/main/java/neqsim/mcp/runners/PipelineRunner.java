package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.FieldNames;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.WellToTopsideSlugControlStudy;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.monitor.TwoFluidPipeResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;

/**
 * Stateless pipeline simulation runner for MCP integration.
 *
 * <p>
 * Supports multiphase pipeline flow calculations using either the Beggs and Brill correlation or the finite-volume
 * two-fluid solver, including pressure drop, liquid holdup, flow regime, and temperature profiles.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PipelineRunner {

  /** Time for the search of the largest flow in a line that can not deliver the given flow. */
  private static final long LARGEST_FLOW_SEARCH_MS = 15000L;

  /** JSON serializer used for pipeline requests and results. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /** Conversion from kelvin to degrees Celsius. */
  private static final double KELVIN_OFFSET = 273.15;

  // Accepted names of each pipe setting, in priority order. The readers and the check for ignored settings share these
  // arrays, so a name cannot be read without also being known to the check.
  /** Accepted request names for pipe length, in metres. */
  private static final String[] LENGTH = {"length_m", "length"};
  /** Accepted request names for the lengths of individual sections, in metres. */
  private static final String[] SECTION_LENGTHS = {"sectionLengths_m", "lengthProfile_m", "sectionLengths"};
  /** Accepted request names for pipe internal diameter, in metres. */
  private static final String[] DIAMETER = {"diameter_m", "diameter"};
  /** Accepted request names for pipe-wall roughness, in metres. */
  private static final String[] ROUGHNESS = {"pipeWallRoughness_m", "roughness_m", "roughness"};
  /** Accepted request names for the number of pipe sections. */
  private static final String[] SECTIONS = {"numberOfSections", "numberOfSegments", "numberOfIncrements",
      "numberOfNodes"};
  /** Accepted request names for the number of solver increments. */
  private static final String[] INCREMENTS = {"numberOfSegments", "numberOfIncrements", "numberOfNodes"};
  /** Accepted request names for the net elevation change, in metres. */
  private static final String[] ELEVATION_CHANGE = {"elevation_m", "elevationChange_m"};
  /** Accepted request name for inlet elevation, in metres. */
  private static final String[] INLET_ELEVATION = {"inletElevation_m"};
  /** Accepted request name for outlet elevation, in metres. */
  private static final String[] OUTLET_ELEVATION = {"outletElevation_m"};
  /** Accepted request names for elevations at pipe nodes, in metres. */
  private static final String[] ELEVATION_PROFILE = {"elevationProfile_m", "heightProfile_m", "elevationProfile"};
  /** Accepted request name for elevations at two-fluid cell faces, in metres. */
  private static final String[] FACE_ELEVATION_PROFILE = {"cellFaceElevationProfile_m"};
  /** Accepted request names for pipe inclination, in degrees. */
  private static final String[] ANGLE = {"angle_degrees", "angle_deg"};
  /** Accepted request names for the overall heat-transfer coefficient, in W/(m2 K). */
  private static final String[] HEAT_TRANSFER_COEFFICIENT = {"heatTransferCoefficient_W_m2K", "uValue_W_m2K",
      "heatTransferCoefficient", "U_value"};
  /** Accepted request names for the heat-transfer coefficient profile, in W/(m2 K). */
  private static final String[] HEAT_TRANSFER_PROFILE = {"heatTransferProfile_W_m2K", "uValueProfile_W_m2K",
      "heatTransferProfile"};
  /** Accepted request names for the pipe surroundings temperature profile, in degrees Celsius. */
  private static final String[] SURFACE_TEMPERATURE_C = {"surfaceTemperature_C", "ambientTemperature_C"};
  /** Accepted request names for the pipe surroundings temperature profile, in kelvin. */
  private static final String[] SURFACE_TEMPERATURE_K = {"surfaceTemperature_K", "ambientTemperature_K"};
  /** Accepted request names for surroundings temperature profiles, in degrees Celsius. */
  private static final String[] SURFACE_TEMPERATURE_PROFILE_C = {"surfaceTemperatureProfile_C",
      "ambientTemperatureProfile_C"};
  /** Accepted request names for surroundings temperature profiles, in kelvin. */
  private static final String[] SURFACE_TEMPERATURE_PROFILE_K = {"surfaceTemperatureProfile_K",
      "ambientTemperatureProfile_K"};
  /** Accepted request name for the maximum steady-state solver wall-clock time, in seconds. */
  private static final String[] WALL_CLOCK_LIMIT = {"steadyStateMaxWallClockTime_s"};

  /** Accepted request names for hydrate-formation temperature, in degrees Celsius. */
  private static final String[] HYDRATE_TEMPERATURE_C = {"hydrateFormationTemperature_C"};
  /** Accepted request names for hydrate-formation temperature, in kelvin. */
  private static final String[] HYDRATE_TEMPERATURE_K = {"hydrateFormationTemperature_K"};
  /** Accepted request names for wax-appearance temperature, in degrees Celsius. */
  private static final String[] WAX_TEMPERATURE_C = {"waxAppearanceTemperature_C"};
  /** Accepted request names for wax-appearance temperature, in kelvin. */
  private static final String[] WAX_TEMPERATURE_K = {"waxAppearanceTemperature_K"};

  /**
   * Range in kelvin for hydrate and wax temperatures. It is wide enough for every fluid, and refuses both a Celsius
   * value in a kelvin field and a kelvin value in a Celsius field.
   */
  private static final double[] THRESHOLD_RANGE_K = {100.0, 500.0};

  /** Molar mass in kg/mol of n-heptane, rounded down. A fluid without heavier components has no wax warning. */
  private static final double WAX_MOLAR_MASS = 0.100;

  /** Pipe settings that the Beggs and Brill route uses. */
  private static final Set<String> BEGGS_AND_BRILL_SETTINGS = settingNames(LENGTH, DIAMETER, ROUGHNESS, INCREMENTS,
      ELEVATION_CHANGE, INLET_ELEVATION, OUTLET_ELEVATION, ANGLE, HEAT_TRANSFER_COEFFICIENT, SURFACE_TEMPERATURE_C,
      SURFACE_TEMPERATURE_K);

  /** Pipe settings that the two-fluid route uses. */
  private static final Set<String> TWO_FLUID_SETTINGS = settingNames(LENGTH, SECTION_LENGTHS, DIAMETER, ROUGHNESS,
      SECTIONS, ELEVATION_CHANGE, INLET_ELEVATION, OUTLET_ELEVATION, ELEVATION_PROFILE, FACE_ELEVATION_PROFILE,
      HEAT_TRANSFER_COEFFICIENT, HEAT_TRANSFER_PROFILE, SURFACE_TEMPERATURE_C, SURFACE_TEMPERATURE_K,
      SURFACE_TEMPERATURE_PROFILE_C, SURFACE_TEMPERATURE_PROFILE_K, WALL_CLOCK_LIMIT, HYDRATE_TEMPERATURE_C,
      HYDRATE_TEMPERATURE_K, WAX_TEMPERATURE_C, WAX_TEMPERATURE_K);

  /** Heat transfer settings, which the isothermal severe-slugging calculation refuses. */
  private static final String[][] ISOTHERMAL_CONFLICTS = {HEAT_TRANSFER_COEFFICIENT, HEAT_TRANSFER_PROFILE,
      SURFACE_TEMPERATURE_C, SURFACE_TEMPERATURE_K, SURFACE_TEMPERATURE_PROFILE_C, SURFACE_TEMPERATURE_PROFILE_K};

  /** Descriptive entries of a pipe object that never affect a calculation. */
  private static final Set<String> DESCRIPTIVE_ENTRIES = settingNames(
      new String[] {"name", "id", "tag", "description", "comment"});

  /**
   * Private constructor — all methods are static.
   */
  private PipelineRunner() {
  }

  /**
   * Runs a pipeline simulation from a JSON input string.
   *
   * @param json the JSON pipeline specification
   * @return a JSON string with status and pipeline results
   */
  public static String run(String json) {
    return run(json, null);
  }

  /**
   * Runs a pipeline simulation, and optionally keeps the solved outlet stream for a next calculation.
   *
   * @param json the JSON pipeline specification
   * @param solvedOutlet receiver for the solved outlet stream, or {@code null}
   * @return a JSON string with status and pipeline results
   */
  static String run(String json, Consumer<StreamInterface> solvedOutlet) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty", "Provide a valid JSON pipeline specification");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    String analysis = getString(input, "analysis", getString(input, "mode", "beggsAndBrill"));
    if ("waterHammer".equalsIgnoreCase(analysis) || "liquidHammer".equalsIgnoreCase(analysis)
        || "hydraulicTransient".equalsIgnoreCase(analysis)) {
      return WaterHammerRunner.run(json);
    }
    if ("wellToTopsideSlugControl".equalsIgnoreCase(analysis)) {
      return runWellToTopsideSlugControl(input);
    }
    String solver = getString(input, "solver", analysis);
    if (!isTwoFluidSolver(solver) && !isBeggsAndBrillSolver(solver)) {
      return errorJson("UNKNOWN_PIPELINE_SOLVER", "Unsupported pipeline solver: " + solver,
          "Use beggsBrill (default) or twoFluid");
    }

    long startTime = System.currentTimeMillis();

    // --- Create fluid ---
    if (!input.has("components")) {
      return errorJson("MISSING_COMPONENTS", "No 'components' specified", "Provide a components map for the fluid");
    }

    try {
      String wrongInput = wrongPipeInput(input);
      if (wrongInput != null) {
        return errorJson("INPUT_ERROR", wrongInput, "Correct the value and run again");
      }
      PipelineStudy study = readStudy(input, isTwoFluidSolver(solver));
      SystemInterface fluid = createFluidFromInput(input);

      // --- Create feed stream ---
      Stream feed = new Stream("Pipeline Feed", fluid);
      if (input.has("flowRate")) {
        JsonObject fr = input.getAsJsonObject("flowRate");
        feed.setFlowRate(fr.get("value").getAsDouble(), fr.has("unit") ? fr.get("unit").getAsString() : "kg/hr");
      }
      if (study != null) {
        study.prepareFeed(feed, input.has("flowRate"));
      }

      if (isTwoFluidSolver(solver)) {
        return runTwoFluid(input, feed, startTime, solvedOutlet, study);
      }

      // --- Create pipeline ---
      DetailLevel detailLevel = parseDetailLevel(input);
      List<String> warnings = ignoredSettingWarnings(input, BEGGS_AND_BRILL_SETTINGS, TWO_FLUID_SETTINGS, "beggsBrill",
          "twoFluid");
      warnings.addAll(FlashRunner.modelWarnings(fluid));
      PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("Pipeline", feed);
      applyPipeConfiguration(pipe, input);
      UniformThermalInput thermalInput = UniformThermalInput.read(input);
      applyThermalConfiguration(pipe, thermalInput);
      warnings.addAll(thermalInputWarnings(thermalInput, thermalInput.coefficient, false,
          pipe.getConstantSurfaceTemperature(), "isothermal"));

      // --- Run simulation ---
      ProcessSystem process = new ProcessSystem();
      process.add(feed);
      process.add(pipe);
      process.run();
      warnings.addAll(denseCo2Warnings(process));
      if (solvedOutlet != null) {
        solvedOutlet.accept(pipe.getOutletStream());
      }

      // --- Collect results ---
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");

      JsonObject data = new JsonObject();
      data.addProperty("inletPressure_bara", feed.getPressure());
      data.addProperty("outletPressure_bara", pipe.getOutletStream().getPressure());
      data.addProperty("pressureDrop_bara", feed.getPressure() - pipe.getOutletStream().getPressure());
      data.addProperty("inletTemperature_C", feed.getTemperature() - 273.15);
      data.addProperty("outletTemperature_C", pipe.getOutletStream().getTemperature() - 273.15);
      JsonObject pipeInput = getPipeInput(input);
      Double length = getOptionalDouble(input, pipeInput, LENGTH);
      Double diameter = getOptionalDouble(input, pipeInput, DIAMETER);
      data.addProperty("length_m", length == null ? 0.0 : length.doubleValue());
      data.addProperty("diameter_m", diameter == null ? 0.0 : diameter.doubleValue());

      data.add("thermal", describeThermalModel(beggsAndBrillThermalModel(pipe), thermalInput.coefficient,
          pipe.getConstantSurfaceTemperature()));
      if (detailLevel == DetailLevel.FULL) {
        data.add("profile", GSON.toJsonTree(new BeggsAndBrillProfile(pipe)));
      }
      if (pipe.getAnalyticalTemperatureFallbackCount() > 0) {
        warnings.add("The energy balance did not converge in " + pipe.getAnalyticalTemperatureFallbackCount()
            + " pipe increments. Their temperature is an estimate from a constant heat capacity.");
      }

      result.add("data", data);

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("pipeline simulation (Beggs & Brill)");
      String model = input.has("model") ? input.get("model").getAsString() : "SRK";
      provenance.setThermodynamicModel(model);
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      publishWarnings(result, warnings, provenance);
      result.add("provenance", GSON.toJsonTree(provenance));

      return GSON.toJson(result);
    } catch (DynamicInput.InvalidField e) {
      return errorJson("INPUT_ERROR", e.getMessage(), e.getRemediation());
    } catch (Exception e) {
      Throwable cause = e;
      while (cause.getCause() != null && cause.getCause() != cause && cause.getCause().getMessage() != null) {
        if (String.valueOf(cause.getMessage()).startsWith("Non-positive pipeline pressure")) {
          return errorJson(Validator.PIPE_NO_PRESSURE_LEFT, "Pipeline can not deliver the flow. " + cause.getMessage(),
              "Reduce the flow, raise the inlet pressure or use a larger diameter");
        }
        cause = cause.getCause();
      }
      return errorJson("PIPELINE_ERROR", "Pipeline simulation failed: " + cause.getMessage(),
          "Check fluid definition and pipeline parameters");
    }
  }

  /**
   * Reads the calculation over time. A request that cannot be run in time is refused, because the steady result would
   * otherwise look like the answer.
   *
   * @param input pipeline input
   * @param twoFluid true when the two-fluid solver is chosen
   * @return the study, or null for a steady state
   * @throws DynamicInput.InvalidField if the settings are wrong or the solver has no such calculation
   */
  private static PipelineStudy readStudy(JsonObject input, boolean twoFluid) {
    JsonObject pipeInput = getPipeInput(input);
    for (String field : new String[] {PipelineRateChange.FIELD, PipelineSevereSlugging.FIELD}) {
      if (pipeInput != input && isGiven(pipeInput, field)) {
        throw new DynamicInput.InvalidField(field + " is inside pipe, where it is not read",
            "Put " + field + " beside pipe, at the top level of the request");
      }
      if (isGiven(input, field) && !twoFluid) {
        throw new DynamicInput.InvalidField("The solver beggsBrill has no " + field + ". It only gives a steady state",
            "Use solver twoFluid, or leave out " + field);
      }
    }
    if (!isGiven(input, PipelineSevereSlugging.FIELD)) {
      return PipelineRateChange.read(input);
    }
    if (isGiven(input, PipelineRateChange.FIELD)) {
      throw new DynamicInput.InvalidField("severeSlugging and transient can not be used in one request",
          "Cycle statistics need a constant feed rate. Make one request for each");
    }
    for (String[] names : ISOTHERMAL_CONFLICTS) {
      if (getOptionalElement(input, names) != null || getOptionalElement(pipeInput, names) != null) {
        throw new DynamicInput.InvalidField(names[0] + " can not be used with severeSlugging",
            "The severe-slugging calculation has no heat transfer. Leave the field out, and give the temperature of the "
                + "line as the feed temperature");
      }
    }
    return PipelineSevereSlugging.read(input);
  }

  /**
   * Tells if a field has a value.
   *
   * @param input object with the field
   * @param field field name
   * @return true when the field is given and is not null
   */
  private static boolean isGiven(JsonObject input, String field) {
    return input.has(field) && !input.get(field).isJsonNull();
  }

  /**
   * Checks the size of the pipe and the flow before the calculation.
   *
   * @param input pipeline input
   * @return message about the first value that is not possible, or null
   */
  private static String wrongPipeInput(JsonObject input) {
    JsonObject pipeInput = getPipeInput(input);
    for (String[] names : new String[][] {LENGTH, DIAMETER}) {
      Double value = getOptionalDouble(input, pipeInput, names);
      if (value != null && !(value > 0.0)) {
        return names[0] + " must be above zero, but is " + value;
      }
    }
    Double roughness = getOptionalDouble(input, pipeInput, ROUGHNESS);
    if (roughness != null && !(roughness >= 0.0)) {
      return ROUGHNESS[0] + " can not be negative, but is " + roughness;
    }
    Integer increments = getOptionalInt(input, pipeInput, SECTIONS);
    if (increments != null && increments < 1) {
      return SECTIONS[0] + " must be at least 1, but is " + increments;
    }
    if (input.has("flowRate")) {
      double flow = input.getAsJsonObject("flowRate").get("value").getAsDouble();
      if (!(flow >= 0.0)) {
        return "flowRate can not be negative, but is " + flow;
      }
    }
    for (String[] names : new String[][] {HYDRATE_TEMPERATURE_C, HYDRATE_TEMPERATURE_K, WAX_TEMPERATURE_C,
        WAX_TEMPERATURE_K}) {
      Double value = getOptionalDouble(input, pipeInput, names);
      double offset = names[0].endsWith("_C") ? KELVIN_OFFSET : 0.0;
      if (value != null && !(value + offset >= THRESHOLD_RANGE_K[0] && value + offset <= THRESHOLD_RANGE_K[1])) {
        return String.format(Locale.ROOT, "%s must be between %.0f and %.0f, but is %s. Check the unit", names[0],
            THRESHOLD_RANGE_K[0] - offset, THRESHOLD_RANGE_K[1] - offset, value);
      }
    }
    return null;
  }

  /**
   * Reads a temperature that can be given in Celsius or in kelvin. The value in Celsius has priority.
   *
   * @param input runner input with top-level or nested pipe settings
   * @param celsiusNames accepted names of the value in Celsius
   * @param kelvinNames accepted names of the value in kelvin
   * @return temperature in kelvin, or {@code null} when it is not given
   */
  private static Double temperatureInKelvin(JsonObject input, String[] celsiusNames, String[] kelvinNames) {
    JsonObject pipeInput = getPipeInput(input);
    Double celsius = getOptionalDouble(input, pipeInput, celsiusNames);
    return celsius == null ? getOptionalDouble(input, pipeInput, kelvinNames)
        : Double.valueOf(celsius.doubleValue() + KELVIN_OFFSET);
  }

  /**
   * Finds about the largest flow that the line can carry with the given inlet pressure.
   *
   * @param input pipeline input for the two-fluid solver
   * @param tooHigh flow in kg/hr that the line can not carry
   * @return flow in kg/hr that the line can carry, within 3 % of the largest, or zero when none was found in time
   */
  private static double largestFlow(JsonObject input, double tooHigh) {
    long stop = System.currentTimeMillis() + LARGEST_FLOW_SEARCH_MS;
    double low = 0.0;
    double high = tooHigh;
    while (high - low > 0.03 * high && high > 1.0e-3 * tooHigh && System.currentTimeMillis() < stop) {
      double flow = 0.5 * (low + high);
      Stream feed = new Stream("trial", createFluidFromInput(input));
      feed.setFlowRate(flow, "kg/hr");
      feed.run();
      TwoFluidPipe pipe = new TwoFluidPipe("trial pipe", feed);
      applyTwoFluidConfiguration(pipe, input);
      pipe.run();
      if (pipe.isSteadyStatePressureFloorLimited()) {
        high = flow;
      } else {
        low = flow;
      }
    }
    return low;
  }

  /**
   * Answers for a line that can not deliver the flow. The profile up to the point without pressure is a partial result.
   *
   * @param input pipeline input
   * @param pipe pipe after the calculation
   * @return error response
   */
  private static String noPressureLeft(JsonObject input, TwoFluidPipe pipe) {
    double flow = pipe.getInletStream().getFlowRate("kg/hr");
    double largest = largestFlow(input, flow);
    JsonObject response = JsonParser
        .parseString(errorJson(Validator.PIPE_NO_PRESSURE_LEFT, pipe.getPressureFloorMessage(),
            "Reduce the flow, raise the inlet pressure or use a larger diameter" + (largest > 0.0
                ? String.format(java.util.Locale.ROOT, ". The line carries about %.3g kg/hr from this inlet pressure",
                    largest)
                : "")))
        .getAsJsonObject();
    JsonObject partial = new JsonObject();
    partial.addProperty("noPressureLeftAfter_m", pipe.getPressureFloorPosition());
    if (largest > 0.0) {
      partial.addProperty("largestFlow_kg_hr", largest);
    }
    double[] positions = pipe.getPositionProfile();
    double[] pressures = pipe.getPressureProfile();
    com.google.gson.JsonArray profile = new com.google.gson.JsonArray();
    for (int i = 0; i < positions.length && positions[i] < pipe.getPressureFloorPosition(); i++) {
      JsonObject point = new JsonObject();
      point.addProperty("position_m", positions[i]);
      point.addProperty("pressure_bara", pressures[i] / 1.0e5);
      profile.add(point);
    }
    partial.add("profile", profile);
    response.add("partialResult", partial);
    return GSON.toJson(response);
  }

  /**
   * Warns about a flow that is too fast.
   *
   * @param pipe pipe after the calculation
   * @param response results of the pipe
   * @param warnings list to add to
   */
  private static void addVelocityWarnings(TwoFluidPipe pipe, TwoFluidPipeResponse response, List<String> warnings) {
    if (response.erosionalVelocityRatio != null && response.erosionalVelocityRatio > 1.0) {
      warnings.add(String.format(java.util.Locale.ROOT,
          "The velocity is %.2f times the erosional velocity limit (API RP 14E, C = 122)",
          response.erosionalVelocityRatio));
    }
    double fastest = 0.0;
    for (double velocity : pipe.getGasVelocityProfile()) {
      fastest = Math.max(fastest, Math.abs(velocity));
    }
    SystemInterface outlet = pipe.getOutletStream().getFluid();
    if (outlet.hasPhaseType("gas")) {
      double sound = outlet.getPhase("gas").getSoundSpeed();
      if (sound > 0.0 && fastest > sound) {
        warnings.add(String.format(java.util.Locale.ROOT,
            "The gas velocity of %.0f m/s is above the speed of sound of %.0f m/s. The flow is choked before this, so the "
                + "result is not possible",
            fastest, sound));
      }
    }
  }

  /**
   * Reports the hydrate and wax assessment of a two-fluid pipe.
   *
   * <p>
   * A threshold that was not given is reported, because the reply then has no answer about that risk. The message is
   * left out when the fluid cannot form the solid at all: hydrate needs water, and wax needs heavy hydrocarbons.
   * </p>
   *
   * @param pipe pipe after the calculation
   * @param response complete results of the pipe
   * @param warnings list to add to
   */
  private static void addHydrateAndWaxWarnings(TwoFluidPipe pipe, TwoFluidPipeResponse response,
      List<String> warnings) {
    SystemInterface fluid = pipe.getInletStream().getFluid();
    if (!response.hydrateRiskAssessed) {
      if (fluid.hasComponent("water")) {
        warnings.add("Hydrate risk is not assessed, because no hydrate formation temperature is given. Give "
            + "hydrateFormationTemperature_C in pipe. runFlash with flashType hydrateTP calculates it. Use the highest "
            + "pressure in the line");
      }
    } else if (response.hydrateRiskSectionCount > 0) {
      warnings.add(String.format(Locale.ROOT,
          "%d of %d sections are below the hydrate formation temperature of %.1f C, the first at %.0f m",
          response.hydrateRiskSectionCount, pipe.getTemperatureProfile().length, response.hydrateFormationTemperatureC,
          response.distanceToHydrateRiskM));
    }
    if (!response.waxRiskAssessed) {
      if (hasHeavyComponent(fluid)) {
        warnings.add("Wax risk is not assessed, because no wax appearance temperature is given. Give "
            + "waxAppearanceTemperature_C in pipe. runFlowAssurance with analysis waxAppearance calculates it");
      }
    } else if (response.hasWaxRisk) {
      warnings.add(String.format(Locale.ROOT, "The line is below the wax appearance temperature of %.1f C",
          response.waxAppearanceTemperatureC));
    }
  }

  /**
   * Checks for hydrocarbons from C7, which can stand for a heavy end that forms wax.
   *
   * @param fluid fluid in the pipe
   * @return true when the fluid has such a component
   */
  private static boolean hasHeavyComponent(SystemInterface fluid) {
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getComponent(i);
      if (component.getz() > 0.0 && component.isHydrocarbon() && component.getMolarMass() >= WAX_MOLAR_MASS) {
        return true;
      }
    }
    return false;
  }

  /**
   * Runs the finite-volume two-fluid pipeline solver and serializes its typed response.
   *
   * @param input parsed pipeline input
   * @param feed configured inlet stream
   * @param startTime calculation start time in epoch milliseconds
   * @param solvedOutlet receiver for the solved outlet stream, or {@code null}
   * @param study calculation over time to run after the steady state, or {@code null}
   * @return response envelope containing a {@link TwoFluidPipeResponse}, for the end of the run with a study
   */
  private static String runTwoFluid(JsonObject input, Stream feed, long startTime,
      Consumer<StreamInterface> solvedOutlet, PipelineStudy study) {
    TwoFluidPipe pipe = new TwoFluidPipe("Pipeline", feed);
    applyTwoFluidConfiguration(pipe, input);
    if (study != null) {
      study.configure(pipe);
    }
    List<String> warnings = twoFluidInputWarnings(pipe, input);
    warnings.addAll(FlashRunner.modelWarnings(feed.getFluid()));

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(pipe);
    process.run();

    if (pipe.isSteadyStatePressureFloorLimited()) {
      return noPressureLeft(input, pipe);
    }
    List<String> failures = new ArrayList<String>();
    if (study != null) {
      if (!pipe.isSteadyStateConverged()) {
        warnings.add("The steady state at the start did not converge. Part of the change over time comes from that");
      }
      study.run(pipe, startTime);
      warnings.addAll(study.warnings(pipe));
      failures.addAll(study.failures(pipe));
    }
    warnings.addAll(denseCo2Warnings(process));
    if (solvedOutlet != null && failures.isEmpty() && (study == null || study.hasRepresentativeOutlet())) {
      solvedOutlet.accept(pipe.getOutletStream());
    }

    TwoFluidPipeResponse response = new TwoFluidPipeResponse(pipe);
    addVelocityWarnings(pipe, response, warnings);
    addHydrateAndWaxWarnings(pipe, response, warnings);
    DetailLevel detailLevel = parseDetailLevel(input);
    response.applyConfig(new ReportConfig(detailLevel));

    JsonObject result = new JsonObject();
    result.addProperty("status", "success");
    JsonObject data = GSON.toJsonTree(response).getAsJsonObject();
    if (detailLevel != DetailLevel.HIDE) {
      data.add("thermal", describeTwoFluidThermalModel(pipe));
    }
    if (study != null) {
      data.add(study.field(), study.results(pipe, detailLevel == DetailLevel.FULL));
    }
    result.add("data", data);

    ResultProvenance provenance = new ResultProvenance();
    provenance.setCalculationType("pipeline simulation (finite-volume two-fluid model)");
    provenance.setThermodynamicModel(getString(input, "model", "SRK"));
    provenance.setConverged(pipe.isSteadyStateConverged() && failures.isEmpty());
    provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
    if (study != null) {
      study.describe(provenance);
    }
    failures.addAll(warnings);
    publishWarnings(result, failures, provenance);
    if (failures.size() > warnings.size()) {
      result.add("qualityGate", ApiEnvelope.qualityGate("failed", failures.get(0), true));
    }
    result.add("provenance", GSON.toJsonTree(provenance));
    return GSON.toJson(result);
  }

  /**
   * Runs the deterministic {@code #5036} well-to-topside open-loop and regulated replay.
   *
   * @param input parsed pipeline runner input
   * @return response envelope with comparison metrics and sampled time series
   */
  private static String runWellToTopsideSlugControl(JsonObject input) {
    long startTime = System.currentTimeMillis();
    double duration = input.has("durationSeconds") ? input.get("durationSeconds").getAsDouble()
        : WellToTopsideSlugControlStudy.DEFAULT_DURATION_SECONDS;
    double timeStep = input.has("timeStepSeconds") ? input.get("timeStepSeconds").getAsDouble()
        : WellToTopsideSlugControlStudy.DEFAULT_TIME_STEP_SECONDS;
    double sampleInterval = input.has("sampleIntervalSeconds") ? input.get("sampleIntervalSeconds").getAsDouble() : 1.0;
    int meshRefinement = input.has("meshRefinement") ? input.get("meshRefinement").getAsInt() : 1;
    try {
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      JsonObject data = GSON
          .toJsonTree(WellToTopsideSlugControlStudy.runComparison(duration, timeStep, meshRefinement, sampleInterval))
          .getAsJsonObject();
      result.add("data", data);
      JsonObject evidence = new JsonObject();
      evidence.addProperty("benchmark", "neqsim-5036-well-to-topside");
      evidence.addProperty("boundary", data.get("outletBoundaryMode").getAsString());
      evidence.addProperty("meshCells", 60 * meshRefinement);
      evidence.addProperty("timeStepSeconds", timeStep);
      evidence.addProperty("independentFieldComparison", false);
      evidence.addProperty("pairedRefinementExecuted", false);
      evidence.addProperty("suppliedWellPressureDisturbance", true);
      for (String mode : new String[] {"openLoop", "regulated"}) {
        JsonObject replay = data.getAsJsonObject(mode);
        JsonObject quantities = new JsonObject();
        quantities.add("pipePhaseResidualKg", replay.get("maximumPipeResidual_kg"));
        quantities.add("peakRiserLiquidKgPerSecond", replay.get("liquidPeak_kg_s"));
        quantities.add("meanInletProductionKgPerSecond", replay.get("meanProduction_kg_s"));
        evidence.add(mode, quantities);
      }
      result.add("quantityEvidence", evidence);
      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("well-to-topside slug-control replay");
      provenance.setThermodynamicModel("SRK");
      provenance.setMixingRule("classic");
      provenance.addAssumption("The riser outlet pressure is prescribed independently of the separator.");
      provenance.addLimitation("Phase inventory residuals measure numerical balance. Assess liquid peaks and "
          + "control rankings on independent meshes, time steps and observed trajectories.");
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      result.add("provenance", GSON.toJsonTree(provenance));
      return GSON.toJson(result);
    } catch (IllegalArgumentException exception) {
      return errorJson("INPUT_ERROR", exception.getMessage(),
          "Use positive duration/time step, meshRefinement 1 or 2, and sample interval at least the time step");
    } catch (RuntimeException exception) {
      return errorJson("WELL_TO_TOPSIDE_REPLAY_ERROR", exception.getMessage(),
          "Run the fixed-boundary #5036 regression and inspect the coupled solver diagnostics");
    }
  }

  /**
   * Applies geometry, mesh, and thermal profiles to a two-fluid pipe.
   *
   * @param pipe two-fluid pipe to configure
   * @param input runner input containing top-level or nested pipe settings
   */
  private static void applyTwoFluidConfiguration(TwoFluidPipe pipe, JsonObject input) {
    JsonObject pipeInput = getPipeInput(input);

    Double length = getOptionalDouble(input, pipeInput, LENGTH);
    double[] sectionLengths = getOptionalDoubleArray(input, pipeInput, SECTION_LENGTHS);
    if (length == null && sectionLengths != null) {
      length = Double.valueOf(sum(sectionLengths));
    }
    if (length != null) {
      pipe.setLength(length.doubleValue());
    }
    if (sectionLengths != null) {
      double expectedLength = length == null ? sum(sectionLengths) : length.doubleValue();
      double tolerance = Math.max(1.0e-8, Math.abs(expectedLength) * 1.0e-8);
      if (Math.abs(sum(sectionLengths) - expectedLength) > tolerance) {
        throw new IllegalArgumentException("sectionLengths_m must sum to length_m");
      }
      pipe.setSectionLengths(sectionLengths);
    }

    Double diameter = getOptionalDouble(input, pipeInput, DIAMETER);
    if (diameter != null) {
      pipe.setDiameter(diameter.doubleValue());
    }
    Double roughness = getOptionalDouble(input, pipeInput, ROUGHNESS);
    if (roughness != null) {
      pipe.setRoughness(roughness.doubleValue());
    }

    Integer sections = getOptionalInt(input, pipeInput, SECTIONS);
    if (sectionLengths == null && sections != null) {
      pipe.setNumberOfSections(sections.intValue());
    }
    int numberOfSections = sectionLengths == null ? (sections == null ? 50 : sections.intValue())
        : sectionLengths.length;

    double[] elevations = getOptionalDoubleArray(input, pipeInput, ELEVATION_PROFILE);
    double[] faceElevations = getOptionalDoubleArray(input, pipeInput, FACE_ELEVATION_PROFILE);
    if (faceElevations != null) {
      if (elevations != null || getOptionalElement(input, ELEVATION_CHANGE) != null
          || getOptionalElement(pipeInput, ELEVATION_CHANGE) != null) {
        throw new IllegalArgumentException(
            "Give cellFaceElevationProfile_m alone, without elevationProfile_m or elevation_m");
      }
      validateProfileLength("cellFaceElevationProfile_m", faceElevations, numberOfSections + 1);
      if (sectionLengths == null) {
        pipe.setNumberOfSections(numberOfSections);
      }
      pipe.setCellFaceElevationProfile(faceElevations);
    } else if (elevations == null) {
      elevations = linearElevationProfile(input, pipeInput, numberOfSections);
    }
    if (elevations != null) {
      validateProfileLength("elevationProfile_m", elevations, numberOfSections);
      pipe.setElevationProfile(elevations);
    }

    UniformThermalInput thermalInput = UniformThermalInput.read(input);
    if (thermalInput.coefficient != null) {
      pipe.setHeatTransferCoefficient(thermalInput.coefficient.doubleValue());
    }
    double[] heatTransferProfile = getOptionalDoubleArray(input, pipeInput, HEAT_TRANSFER_PROFILE);
    if (heatTransferProfile != null) {
      validateProfileLength("heatTransferProfile_W_m2K", heatTransferProfile, numberOfSections);
      pipe.setHeatTransferProfile(heatTransferProfile);
    }

    if (thermalInput.surfaceTemperatureK != null) {
      pipe.setSurfaceTemperature(thermalInput.surfaceTemperatureK.doubleValue(), "K");
    }
    double[] surfaceTemperatureProfileC = getOptionalDoubleArray(input, pipeInput, SURFACE_TEMPERATURE_PROFILE_C);
    if (surfaceTemperatureProfileC != null) {
      validateProfileLength("surfaceTemperatureProfile_C", surfaceTemperatureProfileC, numberOfSections);
      pipe.setSurfaceTemperatureProfile(addOffset(surfaceTemperatureProfileC, KELVIN_OFFSET));
    } else {
      double[] surfaceTemperatureProfileK = getOptionalDoubleArray(input, pipeInput, SURFACE_TEMPERATURE_PROFILE_K);
      if (surfaceTemperatureProfileK != null) {
        validateProfileLength("surfaceTemperatureProfile_K", surfaceTemperatureProfileK, numberOfSections);
        pipe.setSurfaceTemperatureProfile(surfaceTemperatureProfileK);
      }
    }

    Double wallClockLimit = getOptionalDouble(input, pipeInput, WALL_CLOCK_LIMIT);
    if (wallClockLimit != null) {
      pipe.setSteadyStateMaxWallClockTime(wallClockLimit.doubleValue());
    }

    Double hydrateTemperature = temperatureInKelvin(input, HYDRATE_TEMPERATURE_C, HYDRATE_TEMPERATURE_K);
    if (hydrateTemperature != null) {
      pipe.setHydrateFormationTemperature(hydrateTemperature.doubleValue(), "K");
    }
    Double waxTemperature = temperatureInKelvin(input, WAX_TEMPERATURE_C, WAX_TEMPERATURE_K);
    if (waxTemperature != null) {
      pipe.setWaxAppearanceTemperature(waxTemperature.doubleValue(), "K");
    }
  }

  /**
   * Returns whether the requested solver denotes the finite-volume two-fluid model.
   *
   * @param solver requested solver name
   * @return true for accepted two-fluid solver aliases
   */
  private static boolean isTwoFluidSolver(String solver) {
    return "twoFluid".equalsIgnoreCase(solver) || "two-fluid".equalsIgnoreCase(solver)
        || "finiteVolumeTwoFluid".equalsIgnoreCase(solver);
  }

  /**
   * Returns whether the requested solver denotes the Beggs and Brill correlation.
   *
   * @param solver requested solver name
   * @return true for accepted Beggs and Brill solver aliases
   */
  private static boolean isBeggsAndBrillSolver(String solver) {
    return "beggsAndBrill".equalsIgnoreCase(solver) || "beggsBrill".equalsIgnoreCase(solver)
        || "beggs-and-brill".equalsIgnoreCase(solver);
  }

  /**
   * Creates a fluid system from the JSON input.
   *
   * @param input the JSON object containing components, model, temperature, pressure
   * @return the configured fluid system
   */
  private static SystemInterface createFluidFromInput(JsonObject input) {
    String model = input.has("model") ? input.get("model").getAsString().toUpperCase() : "SRK";
    double tempK = 288.15;
    if (input.has("temperature")) {
      tempK = parseTemperature(input.get("temperature"));
    } else if (input.has("temperature_C")) {
      tempK = input.get("temperature_C").getAsDouble() + 273.15;
    } else if (input.has("temperature_K")) {
      tempK = input.get("temperature_K").getAsDouble();
    }
    double pBara = 50.0;
    if (input.has("pressure")) {
      pBara = parsePressure(input.get("pressure"));
    } else if (input.has("pressure_bara")) {
      pBara = input.get("pressure_bara").getAsDouble();
    } else if (input.has("pressure_bar")) {
      pBara = input.get("pressure_bar").getAsDouble();
    } else if (input.has("pressure_barg")) {
      pBara = input.get("pressure_barg").getAsDouble() + 1.01325;
    }
    SystemInterface fluid = createFluid(model, tempK, pBara);
    if (input.has("components")) {
      JsonObject comps = input.getAsJsonObject("components");
      for (Map.Entry<String, JsonElement> entry : comps.entrySet()) {
        fluid.addComponent(entry.getKey(), entry.getValue().getAsDouble());
      }
    }
    String mixingRule = FluidDefaults.resolveMixingRule(input, model);
    fluid.setMixingRule(mixingRule);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Applies pipe geometry and solver settings from either top-level JSON fields or a nested {@code pipe} object.
   *
   * @param pipe the pipeline object to configure
   * @param input the runner input JSON containing optional pipe settings
   */
  private static void applyPipeConfiguration(PipeBeggsAndBrills pipe, JsonObject input) {
    JsonObject pipeInput = getPipeInput(input);

    Double length = getOptionalDouble(input, pipeInput, LENGTH);
    if (length != null) {
      pipe.setLength(length.doubleValue());
    }

    Double diameter = getOptionalDouble(input, pipeInput, DIAMETER);
    if (diameter != null) {
      pipe.setDiameter(diameter.doubleValue());
    }

    Double roughness = getOptionalDouble(input, pipeInput, ROUGHNESS);
    if (roughness != null) {
      pipe.setPipeWallRoughness(roughness.doubleValue());
    }

    Double elevation = getOptionalDouble(input, pipeInput, ELEVATION_CHANGE);
    Double inletElevation = getOptionalDouble(input, pipeInput, INLET_ELEVATION);
    Double outletElevation = getOptionalDouble(input, pipeInput, OUTLET_ELEVATION);
    if (elevation != null) {
      pipe.setElevation(elevation.doubleValue());
    } else if (inletElevation != null && outletElevation != null) {
      pipe.setInletElevation(inletElevation.doubleValue());
      pipe.setOutletElevation(outletElevation.doubleValue());
      pipe.setElevation(outletElevation.doubleValue() - inletElevation.doubleValue());
    }

    Double angle = getOptionalDouble(input, pipeInput, ANGLE);
    if (angle != null) {
      pipe.setAngle(angle.doubleValue());
    }

    Integer numberOfSegments = getOptionalInt(input, pipeInput, INCREMENTS);
    if (numberOfSegments != null) {
      pipe.setNumberOfIncrements(numberOfSegments.intValue());
    }
  }

  /**
   * Collects setting names in one read-only set.
   *
   * @param groups name groups to combine
   * @return all names of the groups
   */
  private static Set<String> settingNames(String[]... groups) {
    Set<String> names = new HashSet<String>();
    for (String[] group : groups) {
      names.addAll(Arrays.asList(group));
    }
    return Collections.unmodifiableSet(names);
  }

  /**
   * Applies uniform heat exchange with the surroundings to a Beggs and Brill pipe.
   *
   * <p>
   * Without a coefficient the pipe keeps its isothermal default. A surface temperature alone does not start heat
   * exchange: the pipe class would then use the inner film coefficient as the overall coefficient, which ignores
   * insulation, soil and water. A coefficient of zero gives an adiabatic pipe that still cools on expansion.
   * </p>
   *
   * @param pipe pipe to configure
   * @param thermalInput validated thermal input
   */
  private static void applyThermalConfiguration(PipeBeggsAndBrills pipe, UniformThermalInput thermalInput) {
    if (thermalInput.coefficient == null) {
      return;
    }
    if (thermalInput.surfaceTemperatureK != null) {
      pipe.setConstantSurfaceTemperature(thermalInput.surfaceTemperatureK.doubleValue(), "K");
    }
    // Set the coefficient last: it selects between heat exchange and the adiabatic mode.
    pipe.setHeatTransferCoefficient(thermalInput.coefficient.doubleValue());
  }

  /**
   * Names the thermal model that a configured Beggs and Brill pipe uses.
   *
   * @param pipe configured pipe
   * @return isothermal, adiabatic or heatTransferToSurroundings
   */
  private static String beggsAndBrillThermalModel(PipeBeggsAndBrills pipe) {
    if (pipe.getHeatTransferMode() != PipeBeggsAndBrills.HeatTransferMode.SPECIFIED_U) {
      return "isothermal";
    }
    return pipe.getHeatTransferCoefficient() > 0.0 ? "heatTransferToSurroundings" : "adiabatic";
  }

  /**
   * Describes the thermal model of a two-fluid pipe. Uniform values are left out when a profile replaces them.
   *
   * @param pipe configured pipe
   * @return thermal block of the reply
   */
  private static JsonObject describeTwoFluidThermalModel(TwoFluidPipe pipe) {
    if (!pipe.isHeatTransferEnabled()) {
      return describeThermalModel("adiabatic", null, Double.NaN);
    }
    Double coefficient = pipe.getHeatTransferProfile() == null ? Double.valueOf(pipe.getHeatTransferCoefficient())
        : null;
    double surfaceTemperatureK = pipe.getSurfaceTemperatureProfile() == null ? pipe.getSurfaceTemperature()
        : Double.NaN;
    return describeThermalModel("heatTransferToSurroundings", coefficient, surfaceTemperatureK);
  }

  /**
   * Builds the thermal block of a reply, so that the reader can see whether the temperature was calculated or held.
   *
   * @param model name of the thermal model
   * @param coefficient uniform overall coefficient in W/(m2 K), or {@code null}
   * @param surfaceTemperatureK uniform temperature of the surroundings in kelvin, or NaN when it is not uniform
   * @return thermal block
   */
  private static JsonObject describeThermalModel(String model, Double coefficient, double surfaceTemperatureK) {
    JsonObject thermal = new JsonObject();
    thermal.addProperty("model", model);
    if ("heatTransferToSurroundings".equals(model)) {
      if (coefficient != null) {
        thermal.addProperty("heatTransferCoefficient_W_m2K", coefficient);
      }
      if (Double.isFinite(surfaceTemperatureK)) {
        thermal.addProperty("surfaceTemperature_C", surfaceTemperatureK - KELVIN_OFFSET);
      }
    }
    return thermal;
  }

  /**
   * Collects the input warnings of the two-fluid route.
   *
   * @param pipe configured pipe
   * @param input runner input
   * @return warnings, empty when all settings are used
   */
  private static List<String> twoFluidInputWarnings(TwoFluidPipe pipe, JsonObject input) {
    List<String> warnings = ignoredSettingWarnings(input, TWO_FLUID_SETTINGS, BEGGS_AND_BRILL_SETTINGS, "twoFluid",
        "beggsBrill");
    // A coefficient profile sets the uniform coefficient of the pipe to its mean value.
    Double coefficient = pipe.getHeatTransferProfile() == null ? UniformThermalInput.read(input).coefficient
        : Double.valueOf(pipe.getHeatTransferCoefficient());
    warnings.addAll(thermalInputWarnings(UniformThermalInput.read(input), coefficient,
        pipe.getSurfaceTemperatureProfile() != null, pipe.getSurfaceTemperature(), "adiabatic"));
    return warnings;
  }

  /**
   * Warns when only one half of the thermal boundary is given.
   *
   * @param thermalInput uniform thermal input
   * @param coefficient coefficient in use in W/(m2 K), or {@code null} when none is given
   * @param hasSurfaceTemperatureProfile whether the surroundings are given as a profile
   * @param surfaceTemperatureK surface temperature that the pipe uses in kelvin
   * @param modelWithoutCoefficient thermal model that the solver uses when no coefficient is given
   * @return warnings, empty for a complete or an absent thermal boundary
   */
  private static List<String> thermalInputWarnings(UniformThermalInput thermalInput, Double coefficient,
      boolean hasSurfaceTemperatureProfile, double surfaceTemperatureK, String modelWithoutCoefficient) {
    List<String> warnings = new ArrayList<String>();
    boolean hasSurfaceTemperature = thermalInput.surfaceTemperatureK != null || hasSurfaceTemperatureProfile;
    if (coefficient == null && hasSurfaceTemperature) {
      warnings.add("The surface temperature has no effect, because no heat transfer coefficient is given. The pipe is "
          + "calculated as " + modelWithoutCoefficient + ". Give heatTransferCoefficient_W_m2K.");
    } else if (coefficient != null && coefficient.doubleValue() > 0.0 && !hasSurfaceTemperature) {
      warnings.add(String.format(Locale.ROOT,
          "No surface temperature is given. The surroundings are assumed to be at %.1f C. Give surfaceTemperature_C.",
          surfaceTemperatureK - KELVIN_OFFSET));
    }
    return warnings;
  }

  /**
   * Names every pipe setting in the input that the chosen solver does not use.
   *
   * <p>
   * All entries of a nested {@code pipe} object are pipe settings, so an unknown or misspelled name is reported too.
   * The top level also holds fluid and study fields, so only names that one of the solvers knows are checked there.
   * </p>
   *
   * @param input runner input
   * @param used settings of the chosen solver
   * @param usedByOther settings of the other solver
   * @param solver name of the chosen solver
   * @param otherSolver name of the other solver
   * @return one warning for each ignored setting
   */
  private static List<String> ignoredSettingWarnings(JsonObject input, Set<String> used, Set<String> usedByOther,
      String solver, String otherSolver) {
    Set<String> ignored = new LinkedHashSet<String>();
    for (Map.Entry<String, JsonElement> entry : input.entrySet()) {
      if (!entry.getValue().isJsonNull() && usedByOther.contains(entry.getKey()) && !used.contains(entry.getKey())) {
        ignored.add(entry.getKey());
      }
    }
    JsonObject pipeInput = getPipeInput(input);
    if (pipeInput != input) {
      for (Map.Entry<String, JsonElement> entry : pipeInput.entrySet()) {
        if (!entry.getValue().isJsonNull() && !used.contains(entry.getKey())
            && !DESCRIPTIVE_ENTRIES.contains(entry.getKey())) {
          ignored.add(entry.getKey());
        }
      }
    }
    List<String> warnings = new ArrayList<String>();
    for (String name : ignored) {
      warnings.add("Pipe setting '" + name + "' is ignored by solver " + solver + "."
          + (usedByOther.contains(name) ? " Use solver " + otherSolver + " to apply it."
              : " It is not a known pipe setting." + suggestSetting(name, used)));
    }
    return warnings;
  }

  /**
   * Suggests the pipe setting that was probably meant.
   *
   * @param name unknown name in the pipe object
   * @param known settings that the solver uses
   * @return question with a leading space, or an empty text when no setting is similar
   */
  private static String suggestSetting(String name, Set<String> known) {
    String similar = FieldNames.similar(name, known);
    return similar == null ? "" : " Did you mean '" + similar + "'?";
  }

  /**
   * Warns when the model gives a poor density for dense CO2 at the inlet or the outlet of the pipe.
   *
   * @param process solved feed and pipe
   * @return one warning for the end with the largest difference, or an empty list
   */
  private static List<String> denseCo2Warnings(ProcessSystem process) {
    List<String> warnings = new ArrayList<String>();
    for (Validator.Issue issue : Validator.denseCo2DensityIssues(process)) {
      warnings.add(issue.message + ". " + issue.remediation);
    }
    return warnings;
  }

  /**
   * Adds warnings to the reply and lowers the quality gate. A reply without warnings is left unchanged.
   *
   * @param result reply to extend
   * @param warnings warnings to publish
   * @param provenance provenance of the reply
   */
  private static void publishWarnings(JsonObject result, List<String> warnings, ResultProvenance provenance) {
    if (warnings.isEmpty()) {
      return;
    }
    JsonArray published = new JsonArray();
    for (String warning : warnings) {
      published.add(warning);
      provenance.addApplicabilityWarning(warning);
    }
    result.add("warnings", published);
    result.add("qualityGate", ApiEnvelope.qualityGate("warning", "Calculation completed with warnings", true));
  }

  /**
   * Returns the nested pipe object when present, otherwise the original input object.
   *
   * @param input the runner input JSON
   * @return nested pipe settings or the input object when no nested object exists
   */
  private static JsonObject getPipeInput(JsonObject input) {
    if (input.has("pipe") && input.get("pipe").isJsonObject()) {
      return input.getAsJsonObject("pipe");
    }
    return input;
  }

  /**
   * Reads the first matching double value from a primary or secondary JSON object.
   *
   * @param primary the JSON object checked first
   * @param secondary the JSON object checked when the primary has no matching field
   * @param names accepted field names in priority order
   * @return the parsed double value, or {@code null} when no field is present
   */
  private static Double getOptionalDouble(JsonObject primary, JsonObject secondary, String... names) {
    JsonElement element = getOptionalElement(primary, names);
    if (element == null && secondary != primary) {
      element = getOptionalElement(secondary, names);
    }
    return element == null ? null : Double.valueOf(element.getAsDouble());
  }

  /**
   * Reads the first matching integer value from a primary or secondary JSON object.
   *
   * @param primary the JSON object checked first
   * @param secondary the JSON object checked when the primary has no matching field
   * @param names accepted field names in priority order
   * @return the parsed integer value, or {@code null} when no field is present
   */
  private static Integer getOptionalInt(JsonObject primary, JsonObject secondary, String... names) {
    JsonElement element = getOptionalElement(primary, names);
    if (element == null && secondary != primary) {
      element = getOptionalElement(secondary, names);
    }
    return element == null ? null : Integer.valueOf(element.getAsInt());
  }

  /**
   * Reads the first matching numeric array from a primary or secondary JSON object.
   *
   * @param primary the JSON object checked first
   * @param secondary the JSON object checked when the primary has no matching field
   * @param names accepted field names in priority order
   * @return parsed array, or {@code null} when no field is present
   */
  private static double[] getOptionalDoubleArray(JsonObject primary, JsonObject secondary, String... names) {
    JsonElement element = getOptionalElement(primary, names);
    if (element == null && secondary != primary) {
      element = getOptionalElement(secondary, names);
    }
    if (element == null) {
      return null;
    }
    JsonArray values = element.getAsJsonArray();
    double[] result = new double[values.size()];
    for (int i = 0; i < values.size(); i++) {
      result[i] = values.get(i).getAsDouble();
    }
    return result;
  }

  /**
   * Creates a linear elevation profile from scalar elevation inputs.
   *
   * @param input top-level runner input
   * @param pipeInput nested pipe input
   * @param numberOfSections number of profile values to create
   * @return elevation profile, or {@code null} when no elevation is specified
   */
  private static double[] linearElevationProfile(JsonObject input, JsonObject pipeInput, int numberOfSections) {
    Double elevationChange = getOptionalDouble(input, pipeInput, ELEVATION_CHANGE);
    Double inletElevation = getOptionalDouble(input, pipeInput, INLET_ELEVATION);
    Double outletElevation = getOptionalDouble(input, pipeInput, OUTLET_ELEVATION);
    if (elevationChange == null && (inletElevation == null || outletElevation == null)) {
      return null;
    }
    double start = inletElevation == null ? 0.0 : inletElevation.doubleValue();
    double end = outletElevation == null ? start + elevationChange.doubleValue() : outletElevation.doubleValue();
    double[] profile = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      profile[i] = numberOfSections == 1 ? end : start + (end - start) * i / (numberOfSections - 1.0);
    }
    return profile;
  }

  /**
   * Validates that a spatial profile matches the configured mesh.
   *
   * @param name profile field name
   * @param profile profile values
   * @param expectedLength required number of values
   */
  private static void validateProfileLength(String name, double[] profile, int expectedLength) {
    if (profile.length != expectedLength) {
      throw new IllegalArgumentException(name + " must contain " + expectedLength + " values");
    }
  }

  /**
   * Sums an array of section lengths.
   *
   * @param values values to sum
   * @return sum of all values
   */
  private static double sum(double[] values) {
    double sum = 0.0;
    for (double value : values) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalArgumentException("Section lengths must be positive and finite");
      }
      sum += value;
    }
    return sum;
  }

  /**
   * Returns a copy of an array with a constant offset applied.
   *
   * @param values source values
   * @param offset offset added to every value
   * @return converted values
   */
  private static double[] addOffset(double[] values, double offset) {
    double[] result = new double[values.length];
    for (int i = 0; i < values.length; i++) {
      result[i] = values[i] + offset;
    }
    return result;
  }

  /**
   * Parses the requested response detail level.
   *
   * @param input runner input
   * @return detail level, defaulting to full profiles
   */
  private static DetailLevel parseDetailLevel(JsonObject input) {
    String requested = getString(input, "detailLevel", getString(input, "reportDetail", "FULL")).toUpperCase();
    try {
      return DetailLevel.valueOf(requested);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("detailLevel must be FULL, SUMMARY, MINIMUM, or HIDE");
    }
  }

  /**
   * Finds the first non-null JSON field matching one of the supplied names.
   *
   * @param object the JSON object to inspect
   * @param names accepted field names in priority order
   * @return the matching JSON element, or {@code null} when no field is present
   */
  private static JsonElement getOptionalElement(JsonObject object, String... names) {
    if (object == null) {
      return null;
    }
    for (String name : names) {
      if (object.has(name) && !object.get(name).isJsonNull()) {
        return object.get(name);
      }
    }
    return null;
  }

  /**
   * Creates a fluid system for the given EOS model.
   *
   * @param model EOS model name
   * @param tempK temperature in Kelvin
   * @param pBara pressure in bara
   * @return the fluid system
   */
  private static SystemInterface createFluid(String model, double tempK, double pBara) {
    switch (model.toUpperCase()) {
    case "PR":
      return new SystemPrEos(tempK, pBara);
    case "CPA":
      return new SystemSrkCPAstatoil(tempK, pBara);
    case "GERG2008":
      return new SystemGERG2008Eos(tempK, pBara);
    case "PCSAFT":
      return new SystemPCSAFT(tempK, pBara);
    case "UMRPRU":
      return new SystemUMRPRUMCEos(tempK, pBara);
    default:
      return new SystemSrkEos(tempK, pBara);
    }
  }

  /**
   * Parses an inlet temperature using the same units as the flash runner and the pipeline schema.
   *
   * @param element the JSON temperature element
   * @return temperature in Kelvin
   * @throws DynamicInput.InvalidField if the value or explicit unit is invalid
   */
  static double parseTemperature(JsonElement element) {
    double temperature = FlashRunner.parseTemperature(element);
    if (!Double.isFinite(temperature)) {
      throw new DynamicInput.InvalidField("Invalid inlet temperature: " + element,
          "Use a finite number in K, or a value with unit K, C, F or R");
    }
    return temperature;
  }

  /**
   * Parses an inlet pressure using the flash runner's absolute-pressure conversion. In particular, psi and psia are
   * absolute and are converted directly to bar, not to atmospheres.
   *
   * @param element the JSON pressure element
   * @return pressure in bara
   * @throws DynamicInput.InvalidField if the value or explicit unit is invalid
   */
  static double parsePressure(JsonElement element) {
    double pressure = FlashRunner.parsePressure(element);
    if (!Double.isFinite(pressure)) {
      throw new DynamicInput.InvalidField("Invalid inlet pressure: " + element,
          "Use a finite number in bara, or a value with unit bara, barg, Pa, kPa, MPa, psi, psia or atm");
    }
    return pressure;
  }

  /**
   * Gets a string field from a JSON object with a fallback value.
   *
   * @param input source JSON object
   * @param name field name
   * @param defaultValue fallback value when the field is missing
   * @return string field value or fallback value
   */
  private static String getString(JsonObject input, String name, String defaultValue) {
    if (input != null && input.has(name) && !input.get(name).isJsonNull()) {
      return input.get(name).getAsString();
    }
    return defaultValue;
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
    return GSON.toJson(error);
  }

  /** Uniform heat exchange input, shared by both solvers. */
  private static final class UniformThermalInput {
    /** Overall heat transfer coefficient in W/(m2 K), or {@code null} when it is not given. */
    private final Double coefficient;

    /** Temperature of the surroundings in kelvin, or {@code null} when it is not given. */
    private final Double surfaceTemperatureK;

    /**
     * Creates a validated input.
     *
     * @param coefficient overall heat transfer coefficient in W/(m2 K), or {@code null}
     * @param surfaceTemperatureK temperature of the surroundings in kelvin, or {@code null}
     */
    private UniformThermalInput(Double coefficient, Double surfaceTemperatureK) {
      this.coefficient = coefficient;
      this.surfaceTemperatureK = surfaceTemperatureK;
    }

    /**
     * Reads the uniform thermal input. A value in Celsius has priority over one in kelvin.
     *
     * @param input runner input with top-level or nested pipe settings
     * @return validated input
     * @throws IllegalArgumentException if a value is not physical
     */
    private static UniformThermalInput read(JsonObject input) {
      JsonObject pipeInput = getPipeInput(input);
      Double coefficient = getOptionalDouble(input, pipeInput, HEAT_TRANSFER_COEFFICIENT);
      if (coefficient != null && !(coefficient.doubleValue() >= 0.0 && Double.isFinite(coefficient.doubleValue()))) {
        throw new IllegalArgumentException(
            "heatTransferCoefficient_W_m2K must be finite and non-negative: " + coefficient);
      }
      Double celsius = getOptionalDouble(input, pipeInput, SURFACE_TEMPERATURE_C);
      Double kelvin = celsius == null ? getOptionalDouble(input, pipeInput, SURFACE_TEMPERATURE_K)
          : Double.valueOf(celsius.doubleValue() + KELVIN_OFFSET);
      if (kelvin != null && !(kelvin.doubleValue() > 0.0 && Double.isFinite(kelvin.doubleValue()))) {
        throw new IllegalArgumentException(
            "The surface temperature must be finite and above absolute zero: " + kelvin + " K");
      }
      return new UniformThermalInput(coefficient, kelvin);
    }
  }

  /**
   * Results along a Beggs and Brill pipe, at the inlet and at the end of each increment.
   *
   * <p>
   * The field names are those of {@link TwoFluidPipeResponse.Profile}, so a client can read both solvers in the same
   * way. The names of the flow regimes differ, because each solver has its own flow-regime map.
   * </p>
   */
  private static final class BeggsAndBrillProfile {
    /** Axial positions at the profile nodes, in metres. */
    private final double[] positionM;
    /** Elevations at the profile nodes, in metres. */
    private final double[] elevationM;
    /** Pressures at the profile nodes, in bara. */
    private final double[] pressureBara;
    /** Temperatures at the profile nodes, in degrees Celsius. */
    private final double[] temperatureC;
    /** Liquid holdup at the profile nodes as a fraction. */
    private final double[] liquidHoldup;
    /** Superficial gas velocity at the profile nodes, in m/s. */
    private final double[] gasVelocityMS;
    /** Superficial liquid velocity at the profile nodes, in m/s. */
    private final double[] liquidVelocityMS;
    /** Flow-regime name at each profile node. */
    private final String[] flowRegime;

    /**
     * Copies the profile of a solved pipe.
     *
     * @param pipe solved pipe
     */
    private BeggsAndBrillProfile(PipeBeggsAndBrills pipe) {
      pressureBara = pipe.getPressureProfile();
      liquidHoldup = pipe.getLiquidHoldupProfile();
      int nodes = pressureBara.length;
      positionM = new double[nodes];
      elevationM = new double[nodes];
      temperatureC = new double[nodes];
      gasVelocityMS = new double[nodes];
      liquidVelocityMS = new double[nodes];
      flowRegime = new String[nodes];
      double[] temperatureK = pipe.getTemperatureProfile();
      List<Double> position = pipe.getLengthProfile();
      List<Double> elevation = pipe.getElevationProfile();
      List<Double> gasSuperficialVelocity = pipe.getGasSuperficialVelocityProfile();
      List<Double> liquidSuperficialVelocity = pipe.getLiquidSuperficialVelocityProfile();
      List<PipeBeggsAndBrills.FlowRegime> regimes = pipe.getFlowRegimeProfileList();
      for (int node = 0; node < nodes; node++) {
        positionM[node] = position.get(node);
        elevationM[node] = elevation.get(node);
        // An isothermal pipe stores only the inlet temperature.
        temperatureC[node] = temperatureK[temperatureK.length == 1 ? 0 : node] - KELVIN_OFFSET;
        gasVelocityMS[node] = phaseVelocity(gasSuperficialVelocity.get(node), 1.0 - liquidHoldup[node]);
        liquidVelocityMS[node] = phaseVelocity(liquidSuperficialVelocity.get(node), liquidHoldup[node]);
        flowRegime[node] = regimes.get(node).name();
      }
    }

    /**
     * Converts a superficial velocity to the mean velocity of the phase.
     *
     * @param superficialVelocity superficial velocity in m/s
     * @param phaseFraction part of the cross section that the phase fills
     * @return phase velocity in m/s, or zero for an absent phase
     */
    private static double phaseVelocity(double superficialVelocity, double phaseFraction) {
      return phaseFraction > 0.0 ? superficialVelocity / phaseFraction : 0.0;
    }
  }
}
