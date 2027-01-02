package neqsim.process.operations;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import neqsim.process.equipment.pipeline.WaterHammerPipe;
import neqsim.process.equipment.pipeline.AcousticLiftCheckValve;
import neqsim.process.equipment.pipeline.AcousticValveBoundary;
import neqsim.process.equipment.pipeline.AcousticPumpBoundary;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Runs fast water-hammer and liquid-hammer screening studies from process, STID, and tag data.
 *
 * <p>
 * The study facade converts a compact JSON specification into a {@link WaterHammerPipe}, applies route geometry from a
 * pipe object or STID-style segment list, optionally overrides operating data from tagreader values, runs valve-closure
 * transients, and returns a structured JSON result for notebooks, agents, and MCP tools.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class WaterHammerStudy {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(WaterHammerStudy.class);
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
  private static final double DEFAULT_MINOR_LOSS_FRICTION_FACTOR = 0.02;
  private static final int MAX_TIME_STEPS = 100000;
  /** Smaller pressure rises are rounding in the conversion between head and pressure, bar. */
  private static final double PRESSURE_ROUNDING_BAR = 1.0e-9;
  /** Tells the reader what the surge fields are measured against. */
  private static final String PRESSURE_SURGE_BASIS = "largest rise at one location above the pressure there before "
      + "the event; pressureSurgeLocation_m is measured from the inlet";
  /** Valve closure time in seconds when the input gives neither events nor a closure time. */
  private static final double DEFAULT_CLOSURE_DURATION = 0.2;
  /** Fields read from an event, and free text fields that are accepted. */
  private static final List<String> EVENT_FIELDS = Arrays.asList("type", "startTime_s", "time_s", "duration_s",
      "startOpening", "startOpeningFraction", "endOpening", "endOpeningFraction", "name", "tag", "description",
      "source");

  /** Advice for a study without any input. */
  private static final String INPUT_REMEDIATION = "Provide components, temperature/pressure, flowRate, and pipe or route geometry.";

  /**
   * Largest accepted difference between the given start pressure and the pump curve, as a fraction of the pump head.
   */
  private static final double PUMP_START_TOLERANCE = 0.005;

  /** Gravity in m/s2, the same value as in the water-hammer pipe and the pump boundary. */
  private static final double GRAVITY = 9.81;

  /**
   * Private constructor for utility class.
   */
  private WaterHammerStudy() {
  }

  /**
   * Runs a water-hammer study from a JSON input specification.
   *
   * @param studyJson JSON study input with fluid, route, pipe, tagreader, and valve-event data
   * @return JSON result with pressure surge metrics, time series, envelopes, and warnings
   */
  public static String run(String studyJson) {
    if (studyJson == null || studyJson.trim().isEmpty()) {
      return GSON.toJson(errorResult("Water-hammer input JSON cannot be null or empty", INPUT_REMEDIATION));
    }
    JsonObject input;
    try {
      input = JsonParser.parseString(studyJson).getAsJsonObject();
    } catch (JsonParseException | IllegalStateException e) {
      return GSON.toJson(errorResult(e.getMessage(), "Give the input as one well-formed JSON object."));
    }
    try {
      return GSON.toJson(run(input));
    } catch (Exception e) {
      return GSON.toJson(errorResult(e.getMessage(), findRemediation(e, input)));
    }
  }

  /**
   * Builds the reply of a study that gave no result.
   *
   * @param message what went wrong
   * @param remediation what the user can do, or null when only the message is known to be right
   * @return error reply, without the remediation field when there is no advice
   */
  private static JsonObject errorResult(String message, String remediation) {
    JsonObject result = new JsonObject();
    result.addProperty("status", "error");
    result.addProperty("message", message);
    if (remediation != null) {
      result.addProperty("remediation", remediation);
    }
    return result;
  }

  /**
   * Finds advice that fits the failure.
   *
   * <p>
   * The pipe wraps a rejected time step in a second exception, so the causes are searched too. There is no general
   * advice for the other failures: a wrong one sends the user to inputs that are right, and the message says more.
   * </p>
   *
   * @param failure failure of the study
   * @param input parsed study input
   * @return advice, or null when the failure is of another kind
   */
  private static String findRemediation(Throwable failure, JsonObject input) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof PumpStartException) {
        return "Change pressure_bara, flowRate or suctionPressure_bara, or leave out pressure_bara.";
      }
      if (cause instanceof WaterHammerPipe.StartPressureException) {
        return describeStartPressure((WaterHammerPipe.StartPressureException) cause, input);
      }
      if (cause instanceof WaterHammerPipe.LowPressureException) {
        return describeLowPressure((WaterHammerPipe.LowPressureException) cause, input);
      }
    }
    return null;
  }

  /**
   * Explains which inlet pressure the line needs before the event.
   *
   * <p>
   * The needed pressure is static head plus friction plus the pressure behind the outlet valve. It is a lower limit:
   * the valve needs a pressure drop to pass the flow, and the event lowers the pressure further.
   * </p>
   *
   * @param failure failure with the pressure parts
   * @param input parsed study input
   * @return advice with pressures in bar
   */
  private static String describeStartPressure(WaterHammerPipe.StartPressureException failure, JsonObject input) {
    double staticHeadBar = failure.getStaticHead() / 1.0e5;
    double frictionBar = failure.getFrictionLoss() / 1.0e5;
    boolean endsInValve = "VALVE".equalsIgnoreCase(getString(input, "downstreamBoundary", "VALVE"));
    double receiverBar = endsInValve ? readValveBackPressure(input) : 0.0;
    String receiver = endsInValve
        ? String.format(Locale.ROOT, ", and the pressure behind the valve is %.4g bara", receiverBar)
        : "";
    return String.format(Locale.ROOT,
        "The flow cannot reach the outlet before the event: the static head is %.4g bar and the friction %.4g bar%s. "
            + "This needs more than %.4g bara at the inlet, which has %.4g bara. Raise %s, or reduce %s.",
        staticHeadBar, frictionBar, receiver, staticHeadBar + frictionBar + receiverBar,
        failure.getInletPressure() / 1.0e5,
        input.has("pumpBoundary") ? "the suction pressure or the pump head" : "the inlet pressure",
        staticHeadBar > frictionBar ? "the elevation" : "the flow rate or the friction");
  }

  /**
   * Explains a transient that stopped because the pressure fell to zero.
   *
   * @param failure failure with time and place
   * @param input parsed study input
   * @return advice that fits the source of the transient
   */
  private static String describeLowPressure(WaterHammerPipe.LowPressureException failure, JsonObject input) {
    String slower = input.has("pumpBoundary") ? "make the change of the pump speed or the valve slower"
        : "make the valve movement slower";
    boolean climbs = readGeometry(input, new ArrayList<String>()).elevationChangeMeters > 0.0;
    return String.format(Locale.ROOT,
        "The absolute pressure fell to zero %.0f m from the inlet at %.3g s. The liquid column separates there, which is "
            + "not modelled. Raise the inlet pressure, reduce the flow rate%s, or %s. If the line must run like this, "
            + "use a surge program with column separation.",
        failure.getPosition(), failure.getTime(), climbs ? " or the elevation" : "", slower);
  }

  /**
   * Runs a parsed water-hammer study input.
   *
   * @param input parsed JSON input object
   * @return JSON result object
   */
  private static JsonObject run(JsonObject input) {
    List<String> warnings = new ArrayList<String>();
    PipeGeometry geometry = readGeometry(input, warnings);
    SystemInterface fluid = createFluid(input);
    Stream feed = createFeedStream(input, fluid);
    feed.run();
    JsonObject pumpStart = matchPumpStartPressure(input, feed, warnings);

    WaterHammerPipe pipe = createPipe(input, geometry, feed);
    JsonArray events = getEventSchedule(input, pipe.getValveOpening(), warnings);
    double lastEventEnd = getLastEventEnd(events);
    double bubblePointBar = calculateBubblePoint(feed.getThermoSystem());
    UUID id = UUID.randomUUID();
    pipe.run(id);
    pipe.resetEnvelopes();
    double[] initialCellPressure = pipe.getCellPressureProfile();
    checkSoundSpeed(input, pipe, feed, warnings);

    double[] initialPressureBar = pipe.getPressureProfile("bar");
    double initialOutletPressureBar = last(initialPressureBar);
    double initialVelocity = last(pipe.getVelocityProfile());
    double stableTimeStep = pipe.getMaxStableTimeStep();
    double requestedTimeStep = getDoubleAny(input, stableTimeStep, "timeStep_s", "dt_s");
    if (!Double.isFinite(requestedTimeStep) || requestedTimeStep <= 0.0) {
      throw new IllegalArgumentException("timeStep_s must be finite and positive");
    }
    double timeStep = Math.min(requestedTimeStep, stableTimeStep);
    if (requestedTimeStep > stableTimeStep) {
      warnings.add("Requested time step exceeded the Courant limit and was reduced to " + stableTimeStep + " s");
    }

    double roundTripTime = pipe.getWaveRoundTripTime();
    double defaultDuration = Math.max(roundTripTime * 3.0, DEFAULT_CLOSURE_DURATION * 4.0) + lastEventEnd;
    double simulationTime = getDoubleAny(input, defaultDuration, "simulationTime_s", "duration_s");
    if (!Double.isFinite(simulationTime) || simulationTime <= 0.0) {
      throw new IllegalArgumentException("simulationTime_s must be finite and positive");
    }
    int numberOfSteps = (int) Math.ceil(simulationTime / timeStep);
    if (numberOfSteps > MAX_TIME_STEPS) {
      numberOfSteps = MAX_TIME_STEPS;
      simulationTime = numberOfSteps * timeStep;
      warnings.add("Simulation was capped at " + MAX_TIME_STEPS + " time steps for screening.");
    }
    boolean eventsCovered = events.size() == 0 || simulationTime >= lastEventEnd + roundTripTime * (1.0 - 1.0e-9);
    if (!eventsCovered) {
      warnings.add(String.format(Locale.ROOT,
          "The simulation ends at %.3g s, but the last valve event ends at %.3g s and "
              + "the pressure wave needs %.3g s to return. The highest pressure can be higher than reported. Use "
              + "simulationTime_s of at least %.3g s.",
          simulationTime, lastEventEnd, roundTripTime, lastEventEnd + 3.0 * roundTripTime));
    }
    double boilingTime = pipe.getMinPressure("bar") < bubblePointBar ? 0.0 : Double.NaN;
    int sampleInterval = Math.max(1, numberOfSteps / 500);

    JsonArray sampledTime = new JsonArray();
    JsonArray sampledOutletPressure = new JsonArray();
    JsonArray sampledValveOpening = new JsonArray();
    JsonArray sampledKv = new JsonArray();
    JsonArray sampledFlow = new JsonArray();
    JsonArray sampledPumpSpeed = new JsonArray();
    JsonArray sampledInletFlow = new JsonArray();
    JsonArray sampledInletPressure = new JsonArray();
    JsonArray sampledPumpWork = new JsonArray();
    JsonArray sampledLift = new JsonArray();
    addLiftSample(pipe, sampledLift);
    addPumpSample(pipe, sampledPumpSpeed, sampledInletFlow, sampledInletPressure, sampledPumpWork);
    if (pipe.getValveBoundary() != null) {
      sampledKv.add(pipe.getEffectiveValveKv());
      sampledFlow.add(last(pipe.getFlowProfile()));
    }
    addSample(sampledTime, sampledOutletPressure, sampledValveOpening, 0.0, initialOutletPressureBar,
        pipe.getValveOpening());

    for (int step = 1; step <= numberOfSteps; step++) {
      double previousTime = (step - 1) * timeStep;
      double time = Math.min(step * timeStep, simulationTime);
      applyValveEvents(pipe, events, time);
      try {
        pipe.runTransient(time - previousTime, id);
      } catch (IllegalStateException exception) {
        if (pipe.getPumpBoundary() == null && pipe.getLiftCheckValve() == null) {
          throw exception;
        }
        return failedBoundaryStudy(input, pipe, time, simulationTime, initialPressureBar, warnings, exception);
      }
      if (Double.isNaN(boilingTime) && pipe.getMinPressure("bar") < bubblePointBar) {
        boilingTime = time;
      }
      if (step % sampleInterval == 0 || step == numberOfSteps) {
        addLiftSample(pipe, sampledLift);
        addPumpSample(pipe, sampledPumpSpeed, sampledInletFlow, sampledInletPressure, sampledPumpWork);
        addSample(sampledTime, sampledOutletPressure, sampledValveOpening, time, last(pipe.getPressureProfile("bar")),
            pipe.getValveOpening());
        if (pipe.getValveBoundary() != null) {
          sampledKv.add(pipe.getEffectiveValveKv());
          sampledFlow.add(last(pipe.getFlowProfile()));
        }
      }
    }

    JsonObject result = new JsonObject();
    result.addProperty("status", "success");
    result.addProperty("studyType", "water_hammer_screening");
    result.addProperty("studyName", getString(input, "studyName", "Safety Shutdown water hammer screening"));
    result.addProperty("calculation", "Method of Characteristics single-line acoustic transient");
    result.add("inputSummary", buildInputSummary(events, geometry, pipe, feed));
    result.add("keyResults",
        buildKeyResults(input, events, pipe, initialPressureBar, initialVelocity, timeStep, simulationTime));
    result.add("timeSeries", buildTimeSeries(sampledTime, sampledOutletPressure, sampledValveOpening));
    if (pipe.getPumpBoundary() != null) {
      JsonObject series = result.getAsJsonObject("timeSeries");
      series.add("actualPumpSpeed_rpm", sampledPumpSpeed);
      series.add("inletFlow_m3_s", sampledInletFlow);
      series.add("inletPressure_bara", sampledInletPressure);
      series.add("pumpHydraulicWork_J", sampledPumpWork);
      result.getAsJsonObject("inputSummary").add("pumpBoundary", input.get("pumpBoundary").deepCopy());
      result.getAsJsonObject("inputSummary").add("pumpStart", pumpStart);
      warnings.add("Forward-only prescribed-speed pump curve: no stopped/reverse pump, shaft inertia, suction-line "
          + "storage, fluid corrections, cavitation or check-valve slam qualification. Endpoint-held hydraulic work "
          + "is not shaft/EOS energy closure. Refine space/time and qualify actual data independently.");
    }
    if (pipe.getLiftCheckValve() != null) {
      result.getAsJsonObject("timeSeries").add("liftCheckValve", sampledLift);
      result.getAsJsonObject("inputSummary").add("liftCheckValve", input.get("liftCheckValve").deepCopy());
      result.add("acceptedLiftIntervals", liftIntervals(pipe));
      warnings.add("EXPERIMENTAL ideal translating/equal-area inelastic check valve: signed jet plus swept flow, "
          + "backward Euler with previous-lift orifice area. Refine numerical contact/pressure histories. No vendor "
          + "flow-force, added mass, rebound, cavitation, full pump-trip or Safety Shutdown qualification.");
    }
    if (pipe.getValveBoundary() != null) {
      result.getAsJsonObject("timeSeries").add("effectiveValveKv", sampledKv);
      result.getAsJsonObject("timeSeries").add("outletFlow_m3_s", sampledFlow);
      result.getAsJsonObject("inputSummary").add("valveBoundary", input.get("valveBoundary").deepCopy());
      result.getAsJsonObject("inputSummary").addProperty("frozenDensity_kg_m3",
          feed.getThermoSystem().getDensity("kg/m3"));
      result.getAsJsonObject("inputSummary").addProperty("valveBoundaryMode", "PRESCRIBED_ACTUAL_TRAVEL");
      warnings.add("Prescribed travel/capacity uses first-order characteristic transport and endpoint-held boundary "
          + "forcing. Refine space/time; success does not establish Safety Shutdown or asset qualification.");
    }
    result.add("pressureEnvelope", buildPressureEnvelope(pipe));
    JsonObject cells = new JsonObject();
    cells.addProperty("basis", "PHYSICAL_CELL_MEANS");
    cells.addProperty("time_s", pipe.getCurrentTime());
    cells.addProperty("cellWidth_m", pipe.getLength() / (pipe.getNumberOfNodes() - 1));
    cells.addProperty("frozenDensity_kg_m3", feed.getThermoSystem().getDensity("kg/m3"));
    cells.add("centre_m", toJsonArray(pipe.getCellPositions()));
    cells.add("initialPressure_Pa", toJsonArray(initialCellPressure));
    cells.add("pressure_Pa", toJsonArray(pipe.getCellPressureProfile()));
    cells.add("flow_m3_s", toJsonArray(pipe.getCellFlowProfile()));
    result.add("finalCellState", cells);
    JsonObject vaporPressureCheck = buildVaporPressureCheck(pipe, bubblePointBar, boilingTime, warnings);
    checkTimeStepLength(pipe, warnings);
    JsonObject validation = buildValidation(input, pipe, warnings);
    validation.addProperty("valveEventsCovered", eventsCovered);
    validation.add("vaporPressureCheck", vaporPressureCheck);
    result.add("validation", validation);
    if (!eventsCovered || !Double.isNaN(boilingTime) || pipe.hasWaterVaporPressureCrossing()) {
      JsonObject gate = new JsonObject();
      gate.addProperty("verdict", "warning");
      gate.addProperty("summary", !eventsCovered ? "The simulation ends before the effect of the valve events is seen"
          : "The pressure falls below the bubble point; column separation is not modelled");
      gate.addProperty("engineeringReviewRequired", true);
      result.add("qualityGate", gate);
    }
    if (pipe.getValveBoundary() != null || pipe.getPumpBoundary() != null || pipe.getLiftCheckValve() != null) {
      result.getAsJsonObject("validation").addProperty("safetyShutdownQualification", "NOT_EVALUATED");
    }
    result.add("sourceReferences", getSourceReferences(input, geometry));
    result.add("warnings", toJsonArray(warnings));
    result.addProperty("screeningLimitations",
        "Equivalent single-line acoustic model. Validate high-risk cases with detailed surge "
            + "software, vendor valve curves, support loads, and as-built isometrics.");
    return result;
  }

  /**
   * Append the translating state at an existing study sample, sharing the pipe clock.
   *
   * @param pipe accepted pipe state
   * @param samples destination synchronized rows
   */
  private static void addLiftSample(WaterHammerPipe pipe, JsonArray samples) {
    if (pipe.getLiftCheckValve() != null) {
      samples.add(liftSample(pipe));
    }
  }

  /**
   * Describe accepted mechanical state and separate work/loss terms with explicit SI units.
   *
   * @param pipe accepted pipe state
   * @return named diagnostics, without inferring full EOS energy qualification
   */
  private static JsonObject liftSample(WaterHammerPipe pipe) {
    JsonObject row = new JsonObject();
    row.addProperty("time_s", pipe.getCurrentTime());
    row.addProperty("lift_m", pipe.getLiftPosition());
    row.addProperty("velocity_m_s", pipe.getLiftVelocity());
    row.addProperty("outletFlow_m3_s", last(pipe.getFlowProfile()));
    row.addProperty("mechanicalEnergy_J", pipe.getLiftMechanicalEnergy());
    row.addProperty("pressureWork_J", pipe.getLiftPressureWork());
    row.addProperty("orificeLoss_J", pipe.getLiftOrificeLoss());
    row.addProperty("dampingLoss_J", pipe.getLiftDampingLoss());
    row.addProperty("numericalLoss_J", pipe.getLiftNumericalLoss());
    row.addProperty("impactLoss_J", pipe.getLiftImpactLoss());
    row.addProperty("energyResidual_J", pipe.getLiftEnergyResidual());
    row.addProperty("contactCount", pipe.getLiftContactCount());
    if (Double.isFinite(pipe.getLastLiftContactTime())) {
      row.addProperty("lastContactTime_s", pipe.getLastLiftContactTime());
    }
    return row;
  }

  /**
   * Export every accepted internal disc interval, including localized contacts between external samples.
   *
   * @param pipe accepted pipe state
   * @return columns and rows; endpoint velocity follows contact, interval swept flow precedes impact
   */
  private static JsonObject liftIntervals(WaterHammerPipe pipe) {
    JsonObject result = new JsonObject();
    JsonArray columns = new JsonArray();
    for (String name : new String[] {"time_s", "lift_m", "velocity_m_s", "pressureWork_J", "orificeLoss_J",
        "dampingLoss_J", "numericalLoss_J", "impactLoss_J", "jetFlow_m3_s", "sweptFlow_m3_s", "pressureDifference_Pa",
        "contactEvent"}) {
      columns.add(name);
    }
    result.add("columns", columns);
    JsonArray rows = new JsonArray();
    for (double[] values : pipe.getLiftHistory()) {
      rows.add(toJsonArray(values));
    }
    result.add("rows", rows);
    return result;
  }

  /**
   * Append synchronized pump data at an existing study sample; no independent sample clock is introduced.
   *
   * @param pipe current acoustic pipe
   * @param speed actual speed samples, rpm
   * @param flow inlet actual flow samples, m3/s
   * @param pressure inlet absolute pressure samples, bara
   * @param work cumulative accepted hydraulic work samples, J
   */
  private static void addPumpSample(WaterHammerPipe pipe, JsonArray speed, JsonArray flow, JsonArray pressure,
      JsonArray work) {
    if (pipe.getPumpBoundary() != null) {
      speed.add(pipe.getPumpBoundary().getSpeed(pipe.getCurrentTime()));
      flow.add(pipe.getFlowProfile()[0]);
      pressure.add(pipe.getPressureProfile()[0] / 1.0e5);
      work.add(pipe.getPumpHydraulicWork());
    }
  }

  /**
   * Preserve rejected dynamic-boundary evidence and every accepted internal outlet sample instead of returning success
   * for a truncated trip. This reports local acceptance, not a global transaction rollback.
   *
   * @param input original public input
   * @param pipe last accepted acoustic state
   * @param requestedEnd rejected external request endpoint, s
   * @param simulationTime planned study duration, s
   * @param initialPressureBar pressure at each node at initialization, inlet first, bara
   * @param warnings diagnostics collected before the rejection
   * @param failure interval failure with physical endpoint in its message
   * @return explicit error with partial accepted state and unqualified physics flags
   */
  private static JsonObject failedBoundaryStudy(JsonObject input, WaterHammerPipe pipe, double requestedEnd,
      double simulationTime, double[] initialPressureBar, List<String> warnings, IllegalStateException failure) {
    double initialOutletPressureBar = last(initialPressureBar);
    JsonObject result = new JsonObject();
    result.addProperty("status", "error");
    result.addProperty("studyName", getString(input, "studyName", "Safety Shutdown dynamic acoustic boundary"));
    result.addProperty("message", failure.getMessage());
    result.addProperty("requestedEnd_s", requestedEnd);
    result.addProperty("lastAcceptedTime_s", pipe.getCurrentTime());
    result.add("input", input.deepCopy());
    // These getters return defensive copies. Snapshot once so reporting a long failed run is linear.
    List<Double> acceptedTimes = pipe.getTimeHistory();
    List<Double> acceptedPressures = pipe.getPressureHistory();
    JsonArray time = new JsonArray();
    JsonArray pressure = new JsonArray();
    JsonArray partialTime = new JsonArray();
    JsonArray partialPressure = new JsonArray();
    partialTime.add(0.0);
    partialPressure.add(initialOutletPressureBar);
    // Keep the chart series bounded for MCP. The original arrays retain every accepted endpoint.
    int sampleInterval = Math.max(1, (acceptedTimes.size() + 499) / 500);
    for (int i = 0; i < acceptedTimes.size(); i++) {
      double acceptedTime = acceptedTimes.get(i);
      double outletPressurePa = acceptedPressures.get(i);
      time.add(acceptedTime);
      pressure.add(outletPressurePa);
      if ((i + 1) % sampleInterval == 0 || i == acceptedTimes.size() - 1) {
        partialTime.add(acceptedTime);
        partialPressure.add(outletPressurePa / 1.0e5);
      }
    }
    result.add("acceptedInternalTime_s", time);
    result.add("acceptedOutletPressure_Pa", pressure);
    JsonObject partial = new JsonObject();
    partial.addProperty("coverage", "ACCEPTED_INTERVALS_ONLY");
    partial.addProperty("plannedDuration_s", simulationTime);
    partial.addProperty("coveredThrough_s", pipe.getCurrentTime());
    partial.addProperty("acceptedIntervals", acceptedTimes.size());
    JsonObject series = new JsonObject();
    series.add("time_s", partialTime);
    series.add("outletPressure_bara", partialPressure);
    partial.add("timeSeries", series);
    partial.add("pressureEnvelope", buildPressureEnvelope(pipe));
    JsonObject metrics = new JsonObject();
    metrics.addProperty("initialOutletPressure_bara", initialOutletPressureBar);
    metrics.addProperty("maxPressure_bara", pipe.getMaxPressure("bar"));
    metrics.addProperty("minPressure_bara", pipe.getMinPressure("bar"));
    addPressureSurge(metrics, pipe, initialPressureBar);
    partial.add("keyResults", metrics);
    result.add("partialResults", partial);
    JsonObject state = new JsonObject();
    state.addProperty("basis", "PHYSICAL_CELL_MEANS");
    state.addProperty("cellWidth_m", pipe.getLength() / (pipe.getNumberOfNodes() - 1));
    state.addProperty("frozenDensity_kg_m3", pipe.getInletStream().getThermoSystem().getDensity("kg/m3"));
    state.add("pressure_Pa", toJsonArray(pipe.getCellPressureProfile()));
    state.add("flow_m3_s", toJsonArray(pipe.getCellFlowProfile()));
    state.addProperty("pumpHydraulicWork_J", pipe.getPumpHydraulicWork());
    state.addProperty("integratedInletVolume_m3", pipe.getIntegratedInletVolume());
    state.addProperty("integratedOutletVolume_m3", pipe.getIntegratedOutletVolume());
    state.addProperty("acousticVolumeResidual_m3", pipe.getAcousticVolumeResidual());
    state.addProperty("momentumResidual_kg_m_s", pipe.getMomentumResidual());
    if (pipe.getLiftCheckValve() != null) {
      state.add("liftCheckValve", liftSample(pipe));
      result.add("acceptedLiftIntervals", liftIntervals(pipe));
    }
    result.add("lastAcceptedState", state);
    JsonObject validation = new JsonObject();
    validation.addProperty("requestedInterval", "FAIL");
    validation.addProperty("fullTripAndSlam", "NOT_EVALUATED");
    validation.addProperty("safetyShutdownQualification", "NOT_EVALUATED");
    validation.addProperty("physicalConservation", "NOT_EVALUATED");
    validation.addProperty("completeStudy", false);
    result.add("validation", validation);
    JsonObject gate = new JsonObject();
    gate.addProperty("verdict", "failed");
    gate.addProperty("summary", "The dynamic boundary rejected an interval. The pressure extrema cover only the "
        + "accepted part of the study.");
    gate.addProperty("engineeringReviewRequired", true);
    result.add("qualityGate", gate);
    if (pipe.getPumpBoundary() != null) {
      warnings.add("A speed within the pump curve's declared range can still have no forward operating point. "
          + "The pump curve must intersect the incoming line characteristic at each step. Stopped/reverse operation "
          + "and check-valve closure require a qualified boundary model.");
    }
    result.add("warnings", toJsonArray(warnings));
    String remediation = findRemediation(failure, input);
    result.addProperty("remediation",
        remediation != null ? remediation
            : "Inspect the rejected interval, refine within the declared physical domain and qualify any missing "
                + "continuation. Earlier accepted substeps remain accepted; this is not global rollback.");
    return result;
  }

  /**
   * Creates a thermodynamic fluid from the study input.
   *
   * @param input parsed JSON input
   * @return configured NeqSim thermodynamic system
   */
  private static SystemInterface createFluid(JsonObject input) {
    JsonObject fieldData = getObject(input, "fieldData", "tagreader", "tags");
    double temperatureC = getDoubleAny(fieldData, getDoubleAny(input, 20.0, "temperature_C", "inletTemperature_C"),
        "temperature_C", "inletTemperature_C");
    double pressureBara = getDoubleAny(fieldData, getDoubleAny(input, 10.0, "pressure_bara", "inletPressure_bara"),
        "pressure_bara", "inletPressure_bara");
    String model = getString(input, "model", "SRK").toUpperCase(Locale.ROOT);

    SystemInterface fluid;
    switch (model) {
    case "SRK":
      fluid = new SystemSrkEos(273.15 + temperatureC, pressureBara);
      break;
    case "PR":
      fluid = new SystemPrEos(273.15 + temperatureC, pressureBara);
      break;
    case "CPA":
      fluid = new SystemSrkCPAstatoil(273.15 + temperatureC, pressureBara);
      break;
    default:
      throw new IllegalArgumentException("Unknown model " + model + ". Use SRK, PR or CPA");
    }

    JsonObject components = getObject(input, "components", "composition");
    if (components == null || components.entrySet().isEmpty()) {
      fluid.addComponent("water", 1.0);
    } else {
      for (String component : components.keySet()) {
        fluid.addComponent(component, components.get(component).getAsDouble());
      }
    }
    fluid.createDatabase(true);
    if ("CPA".equals(model)) {
      fluid.setMixingRule(10);
    } else {
      fluid.setMixingRule("classic");
    }
    return fluid;
  }

  /**
   * Reads the wave speed of the input.
   *
   * @param input parsed JSON input
   * @return wave speed in m/s, NaN when it is not given
   */
  private static double readWaveSpeed(JsonObject input) {
    return getDoubleAny(getObject(input, "pipe", "pipeline"),
        getDoubleAny(input, Double.NaN, "waveSpeed_m_s", "waveSpeed"), "waveSpeed_m_s", "waveSpeed");
  }

  /**
   * Reads the pressure behind the outlet valve.
   *
   * @param input parsed JSON input
   * @return absolute pressure in bara, 1 when it is not given
   */
  private static double readValveBackPressure(JsonObject input) {
    return getDoubleAny(getObject(input, "fieldData", "tagreader", "tags"),
        getDoubleAny(input, 1.0, "valveBackPressure_bara"), "valveBackPressure_bara");
  }

  /**
   * Tells whether the input has a wave speed.
   *
   * @param input parsed JSON input
   * @return true when it is given
   */
  private static boolean hasWaveSpeed(JsonObject input) {
    return !Double.isNaN(readWaveSpeed(input));
  }

  /**
   * Warn when the time steps are so short that the wave front is smeared. The peak pressure is then often still right,
   * but forces from the pressure difference between two bends are too low.
   *
   * @param pipe pipe after the simulation
   * @param warnings list to extend
   */
  private static void checkTimeStepLength(WaterHammerPipe pipe, List<String> warnings) {
    if (pipe.isWaveFrontSmeared()) {
      warnings.add(String.format(Locale.ROOT,
          "The time steps move a wave only %.2g cells on average. This smears the wave front, and pipe forces from the "
              + "pressures come out too low. Leave out timeStep_s if it is given, and use more nodes for better "
              + "resolution.",
          pipe.getAverageCourantNumber()));
    }
  }

  /**
   * Warns when the sound speed of a liquid comes from an equation of state, which is not made for it.
   *
   * @param input parsed JSON input
   * @param pipe initialized pipe
   * @param feed feed stream
   * @param warnings list to extend
   */
  private static void checkSoundSpeed(JsonObject input, WaterHammerPipe pipe, Stream feed, List<String> warnings) {
    if (hasWaveSpeed(input) || WaterHammerPipe.REFERENCE_WATER.equals(pipe.getSoundSpeedSource())
        || !StateOfMatter.isLiquid(feed.getThermoSystem().getPhase(0).getType())) {
      return;
    }
    double speed = pipe.getFluidSoundSpeed();
    String advice = " Give pipe.waveSpeed_m_s from a measurement or a liquid correlation.";
    if (speed < 900.0 || speed > 1700.0) {
      warnings.add("The liquid sound speed from the equation of state is " + Math.round(speed)
          + " m/s, outside the usual 900 to 1700 m/s. Surge pressure is proportional to it." + advice);
    } else {
      warnings.add("The liquid sound speed is from the equation of state. For propane to n-decane it is up to 22 % too "
          + "low, and then the surge is too low too." + advice);
    }
  }

  /**
   * Creates the inlet stream and applies flow-rate input or tagreader override.
   *
   * @param input parsed JSON input
   * @param fluid configured fluid
   * @return feed stream for the transient pipe
   */
  private static Stream createFeedStream(JsonObject input, SystemInterface fluid) {
    Stream feed = new Stream("water hammer feed", fluid);
    JsonObject fieldData = getObject(input, "fieldData", "tagreader", "tags");
    double flowValue = 100000.0;
    String flowUnit = "kg/hr";
    if (input.has("flowRate") && !input.get("flowRate").isJsonNull()) {
      if (!input.get("flowRate").isJsonObject()) {
        // A plain number has no unit. Skipping it would run the study with the default flow.
        throw new IllegalArgumentException(
            "flowRate must be an object with value and unit, for example {\"value\": 120000, \"unit\": \"kg/hr\"}");
      }
      JsonObject flowRate = input.getAsJsonObject("flowRate");
      flowValue = getDoubleAny(flowRate, flowValue, "value", "amount");
      flowUnit = getString(flowRate, "unit", flowUnit);
    }
    double measuredFlow = getDoubleAny(fieldData, Double.NaN, "flowRate_kg_hr", "massFlow_kg_hr");
    if (!Double.isNaN(measuredFlow)) {
      // The measured flow has its own unit, whatever unit the design flow has.
      flowValue = measuredFlow;
      flowUnit = "kg/hr";
    }
    feed.setFlowRate(flowValue, flowUnit);
    return feed;
  }

  /** Tells that the given start pressure does not fit the pump curve. */
  private static final class PumpStartException extends IllegalArgumentException {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message message with the given pressure and the pressure from the pump curve
     */
    private PumpStartException(String message) {
      super(message);
    }
  }

  /**
   * Sets the start pressure of a pump study to the suction pressure plus the pump head at the given flow.
   *
   * <p>
   * The user can leave out the pressure. A given pressure may differ from the pump curve by 0.5 % of the pump head; the
   * pressure of the curve is then used, with a warning. The pressure is found by repeated flashes, since the density
   * and so the head in bar depend on it.
   * </p>
   *
   * @param input parsed JSON input
   * @param feed solved feed stream. Its pressure is changed
   * @param warnings warnings to add to
   * @return given and used pressure, flow and pump head, or null without a pump
   * @throws PumpStartException if the given pressure is too far from the pump curve
   */
  private static JsonObject matchPumpStartPressure(JsonObject input, Stream feed, List<String> warnings) {
    if (!input.has("pumpBoundary")) {
      return null;
    }
    AcousticPumpBoundary pump = createPumpBoundary(input.getAsJsonObject("pumpBoundary"));
    JsonObject fieldData = getObject(input, "fieldData", "tagreader", "tags");
    double given = getDoubleAny(fieldData, getDoubleAny(input, Double.NaN, "pressure_bara", "inletPressure_bara"),
        "pressure_bara", "inletPressure_bara");
    double massFlow = feed.getFlowRate("kg/sec");
    double pressure = feed.getPressure("bara");
    double flow = 0.0;
    double head = 0.0;
    for (int iteration = 0; iteration < 50; iteration++) {
      SystemInterface fluid = feed.getThermoSystem().clone();
      fluid.initProperties();
      double density = fluid.getDensity("kg/m3");
      flow = massFlow / density;
      head = pump.getHead(flow, 0.0);
      double next = (pump.getSuctionPressure() + density * GRAVITY * head) / 1.0e5;
      if (!(next > 0.0) || !Double.isFinite(next)) {
        throw new PumpStartException("The pump curve and the suction pressure give no positive start pressure");
      }
      boolean solved = Math.abs(next - pressure) <= 1.0e-13 * next;
      pressure = next;
      if (solved) {
        break;
      }
      feed.setPressure(pressure, "bara");
      feed.run();
    }
    double pumpHeadBar = pressure - pump.getSuctionPressure() / 1.0e5;
    String numbers = String.format(Locale.ROOT,
        "pressure_bara is %.6g, and suction pressure plus pump head is %.6g bara at %.5g m3/h, where the pump head is "
            + "%.5g m",
        given, pressure, flow * 3600.0, head);
    if (Double.isFinite(given) && Math.abs(given - pressure) > PUMP_START_TOLERANCE * pumpHeadBar) {
      throw new PumpStartException("The start pressure does not fit the pump: " + numbers);
    }
    if (Double.isFinite(given) && Math.abs(given - pressure) > 1.0e-6) {
      warnings.add("The start pressure is taken from the pump curve: " + numbers);
    }
    JsonObject start = new JsonObject();
    if (Double.isFinite(given)) {
      start.addProperty("givenPressure_bara", given);
    }
    start.addProperty("usedPressure_bara", pressure);
    start.addProperty("flow_m3_hr", flow * 3600.0);
    start.addProperty("pumpHead_m", head);
    return start;
  }

  /**
   * Creates the pump boundary from its JSON input.
   *
   * @param boundary the pumpBoundary object
   * @return pump boundary
   */
  private static AcousticPumpBoundary createPumpBoundary(JsonObject boundary) {
    return new AcousticPumpBoundary(boundary.get("referenceSpeed_rpm").getAsDouble(), readArray(boundary, "flow_m3_hr"),
        readArray(boundary, "head"), readArray(boundary, "efficiency_percent"), boundary.get("headUnit").getAsString(),
        boundary.get("minimumSpeed_rpm").getAsDouble(), boundary.get("maximumSpeed_rpm").getAsDouble(),
        readArray(boundary, "time_s"), readArray(boundary, "actualSpeed_rpm"),
        boundary.get("suctionPressure_bara").getAsDouble(), boundary.get("provenance").getAsString());
  }

  /**
   * Creates and configures the water-hammer pipe from normalized geometry and input options.
   *
   * @param input parsed JSON input
   * @param geometry normalized pipe geometry
   * @param feed feed stream
   * @return configured water-hammer pipe
   */
  private static WaterHammerPipe createPipe(JsonObject input, PipeGeometry geometry, Stream feed) {
    WaterHammerPipe pipe = new WaterHammerPipe(getString(input, "pipeName", "water hammer pipe"), feed);
    JsonObject pipeInput = getObject(input, "pipe", "pipeline");
    JsonObject fieldData = getObject(input, "fieldData", "tagreader", "tags");
    pipe.setLength(geometry.lengthMeters);
    pipe.setDiameter(geometry.diameterMeters);
    pipe.setElevationChange(geometry.elevationChangeMeters);
    pipe.setPipeWallRoughness(geometry.roughnessMeters);
    pipe.setWallThickness(geometry.wallThicknessMeters);
    pipe.setNumberOfNodes((int) Math
        .round(getDoubleAny(pipeInput, getDoubleAny(input, 80.0, "numberOfNodes", "nodes"), "numberOfNodes", "nodes")));
    pipe.setCourantNumber(getDoubleAny(pipeInput, getDoubleAny(input, 0.9, "courantNumber"), "courantNumber"));
    double waveSpeed = readWaveSpeed(input);
    if (hasWaveSpeed(input)) {
      pipe.setWaveSpeed(waveSpeed);
    }
    pipe.setUpstreamBoundary(getString(input, "upstreamBoundary", "RESERVOIR"));
    pipe.setDownstreamBoundary(getString(input, "downstreamBoundary", "VALVE"));
    pipe.setValveBackPressure(readValveBackPressure(input));
    pipe.setValveOpening(getDoubleAny(fieldData, getDoubleAny(input, 1.0, "valveOpening", "initialValveOpening"),
        "valveOpening", "initialValveOpening"));
    if (input.has("pumpBoundary")) {
      pipe.setPumpBoundary(createPumpBoundary(input.getAsJsonObject("pumpBoundary")));
    }
    if (input.has("valveBoundary")) {
      JsonObject boundary = input.getAsJsonObject("valveBoundary");
      pipe.setValveBoundary(
          new AcousticValveBoundary(readArray(boundary, "openingFraction"), readArray(boundary, "capacity"),
              AcousticValveBoundary.CapacityUnit.valueOf(boundary.get("capacityUnit").getAsString()),
              readArray(boundary, "travelTime_s"), readArray(boundary, "actualOpeningFraction"),
              getDoubleAny(boundary, 0.0, "commandTime_s"), getDoubleAny(boundary, 0.0, "delay_s")));
    }
    if (input.has("liftCheckValve")) {
      JsonObject valve = input.getAsJsonObject("liftCheckValve");
      pipe.setLiftCheckValve(
          new AcousticLiftCheckValve(valve.get("mass_kg").getAsDouble(), valve.get("damping_N_s_m").getAsDouble(),
              valve.get("stiffness_N_m").getAsDouble(), valve.get("preload_N").getAsDouble(),
              valve.get("pressureArea_m2").getAsDouble(), valve.get("dischargeCoefficient").getAsDouble(),
              valve.get("orificeWidth_m").getAsDouble(), valve.get("maximumLift_m").getAsDouble(),
              valve.get("initialLift_m").getAsDouble(), valve.get("provenance").getAsString()));
    }
    return pipe;
  }

  /**
   * Read an explicit finite numerical table; physical range checks belong to the boundary constructor.
   *
   * @param object input boundary object
   * @param name required array name
   * @return numerical array without fitting, filtering or unit conversion
   */
  private static double[] readArray(JsonObject object, String name) {
    if (!object.has(name) || !object.get(name).isJsonArray()) {
      throw new IllegalArgumentException("Prescribed valve requires array " + name);
    }
    JsonArray array = object.getAsJsonArray(name);
    double[] values = new double[array.size()];
    for (int i = 0; i < values.length; i++) {
      values[i] = array.get(i).getAsDouble();
    }
    return values;
  }

  /**
   * Reads pipe geometry from pipe fields or a STID-style route segment list.
   *
   * @param input parsed JSON input
   * @param warnings mutable warning list
   * @return normalized equivalent pipe geometry
   */
  private static PipeGeometry readGeometry(JsonObject input, List<String> warnings) {
    JsonObject pipe = getObject(input, "pipe", "pipeline");
    PipeGeometry geometry = new PipeGeometry();
    geometry.lengthMeters = getDoubleAny(pipe, getDoubleAny(input, 1000.0, "length_m"), "length_m", "lengthMeters",
        "length");
    geometry.diameterMeters = getDoubleAny(pipe, getDoubleAny(input, 0.2, "diameter_m"), "diameter_m",
        "internalDiameter_m", "diameterMeters", "diameter");
    geometry.wallThicknessMeters = getDoubleAny(pipe, getDoubleAny(input, 0.01, "wallThickness_m", "wallThickness"),
        "wallThickness_m", "wallThickness", "wall_thickness_m");
    geometry.roughnessMeters = getDoubleAny(pipe, getDoubleAny(input, 4.6e-5, "roughness_m", "pipeWallRoughness"),
        "roughness_m", "pipeWallRoughness", "roughness");
    geometry.elevationChangeMeters = getDoubleAny(pipe, getDoubleAny(input, 0.0, "elevation_m", "elevationChange_m"),
        "elevation_m", "elevationChange_m", "elevationChange");

    JsonObject route = getObject(input, "stidRoute", "route", "lineListRoute");
    if (route != null && route.has("segments") && route.get("segments").isJsonArray()) {
      applyRouteSegments(route.getAsJsonArray("segments"), geometry, warnings);
    }
    return geometry;
  }

  /**
   * Aggregates route segments into equivalent single-line geometry for fast screening.
   *
   * @param segments route segment array
   * @param geometry geometry object to update
   * @param warnings mutable warning list
   */
  private static void applyRouteSegments(JsonArray segments, PipeGeometry geometry, List<String> warnings) {
    double totalLength = 0.0;
    double totalElevation = 0.0;
    double firstDiameter = Double.NaN;
    double firstWallThickness = Double.NaN;
    double firstRoughness = Double.NaN;
    double equivalentMinorLossLength = 0.0;
    for (JsonElement element : segments) {
      JsonObject segment = element.getAsJsonObject();
      double segmentLength = getDoubleAny(segment, 0.0, "length_m", "lengthMeters", "length");
      double diameter = getDoubleAny(segment, geometry.diameterMeters, "diameter_m", "internalDiameter_m",
          "diameterMeters", "diameter");
      double wallThickness = getDoubleAny(segment, geometry.wallThicknessMeters, "wallThickness_m", "wallThickness",
          "wall_thickness_m");
      double roughness = getDoubleAny(segment, geometry.roughnessMeters, "roughness_m", "pipeWallRoughness",
          "roughness");
      if (Double.isNaN(firstDiameter)) {
        firstDiameter = diameter;
        firstWallThickness = wallThickness;
        firstRoughness = roughness;
      } else if (Math.abs(diameter - firstDiameter) > 1.0e-6) {
        warnings.add("Route has varying diameters; equivalent screening uses the first segment "
            + "diameter. Split into separate studies for final checks.");
      }
      totalLength += segmentLength;
      totalElevation += getDoubleAny(segment, 0.0, "elevation_m", "elevationChange_m", "elevationChange");
      equivalentMinorLossLength += estimateEquivalentMinorLossLength(segment, diameter);
    }
    if (totalLength > 0.0) {
      geometry.lengthMeters = totalLength + equivalentMinorLossLength;
      geometry.equivalentMinorLossLengthMeters = equivalentMinorLossLength;
      geometry.elevationChangeMeters = totalElevation;
      geometry.diameterMeters = firstDiameter;
      geometry.wallThicknessMeters = firstWallThickness;
      geometry.roughnessMeters = firstRoughness;
    }
  }

  /**
   * Estimates equivalent length for segment minor losses using a screening friction factor.
   *
   * @param segment route segment JSON object
   * @param diameter segment diameter in meters
   * @return equivalent length added by minor losses in meters
   */
  private static double estimateEquivalentMinorLossLength(JsonObject segment, double diameter) {
    double equivalentLength = 0.0;
    if (!segment.has("minorLosses") || !segment.get("minorLosses").isJsonArray()) {
      return equivalentLength;
    }
    for (JsonElement element : segment.getAsJsonArray("minorLosses")) {
      JsonObject loss = element.getAsJsonObject();
      double kValue = getDoubleAny(loss, 0.0, "kValue", "k_value", "K");
      equivalentLength += kValue * diameter / DEFAULT_MINOR_LOSS_FRICTION_FACTOR;
    }
    return equivalentLength;
  }

  /**
   * Returns the event schedule or creates a default valve closure event.
   *
   * <p>
   * The returned events are copies with a checked start time and duration, and with an explicit start opening: the end
   * opening of the previous event, or the initial opening for the first one.
   * </p>
   *
   * @param input parsed JSON input
   * @param initialOpening initial valve opening fraction
   * @param warnings mutable warning list
   * @return event schedule array
   * @throws IllegalArgumentException if the type, opening or timing is invalid or the events overlap
   */
  private static JsonArray getEventSchedule(JsonObject input, double initialOpening, List<String> warnings) {
    if (input.has("valveBoundary") || input.has("liftCheckValve")) {
      if (input.has("eventSchedule") && input.getAsJsonArray("eventSchedule").size() != 0) {
        throw new IllegalArgumentException(
            "Configured physical valve cannot be combined with commanded valve eventSchedule");
      }
      if (input.has("closureTime_s") || input.has("valveClosureTime_s") || input.has("closureDuration_s")
          || input.has("closureStart_s")) {
        throw new IllegalArgumentException("Configured physical valve cannot be combined with closure-time shortcuts");
      }
      return new JsonArray();
    }
    if (input.has("eventSchedule") && input.get("eventSchedule").isJsonArray()) {
      return checkEvents(input.getAsJsonArray("eventSchedule"), initialOpening, warnings);
    }
    JsonArray events = new JsonArray();
    JsonObject event = new JsonObject();
    event.addProperty("type", "VALVE_CLOSURE");
    event.addProperty("startTime_s", getDoubleAny(input, 0.0, "closureStart_s"));
    event.addProperty("duration_s", getDefaultClosureDuration(input));
    event.addProperty("startOpening", initialOpening);
    event.addProperty("endOpening", 0.0);
    events.add(event);
    return checkEvents(events, initialOpening, warnings);
  }

  /**
   * Checks and completes a valve event schedule.
   *
   * @param schedule events as given by the user, not changed
   * @param initialOpening initial valve opening fraction
   * @param warnings mutable warning list
   * @return completed copies of the events
   */
  private static JsonArray checkEvents(JsonArray schedule, double initialOpening, List<String> warnings) {
    JsonArray events = new JsonArray();
    double opening = initialOpening;
    double previousEnd = 0.0;
    for (JsonElement element : schedule) {
      JsonObject event = element.getAsJsonObject().deepCopy();
      for (String name : event.keySet()) {
        if (!EVENT_FIELDS.contains(name)) {
          warnings.add("Unknown field '" + name + "' in eventSchedule is ignored. Known fields: " + EVENT_FIELDS);
        }
      }
      String type = getString(event, "type", "VALVE_CLOSURE").toUpperCase(Locale.ROOT);
      if (!type.contains("VALVE")) {
        throw new IllegalArgumentException("Unsupported acoustic event: " + type);
      }
      double startTime = getDoubleAny(event, 0.0, "startTime_s", "time_s");
      double duration = getDoubleAny(event, Double.NaN, "duration_s");
      if (!Double.isFinite(startTime) || startTime < 0.0) {
        throw new IllegalArgumentException("startTime_s in eventSchedule must be zero or positive");
      }
      if (!Double.isFinite(duration) || duration < 0.0) {
        throw new IllegalArgumentException(
            "Every event in eventSchedule needs duration_s, zero or positive. Use 0 for an instantaneous event");
      }
      if (startTime < previousEnd - Math.ulp(previousEnd)) {
        throw new IllegalArgumentException("startTime_s must be at or after the previous event ends in eventSchedule");
      }
      previousEnd = startTime + duration;
      if (!Double.isFinite(previousEnd)) {
        throw new IllegalArgumentException("startTime_s plus duration_s must be finite in eventSchedule");
      }
      double startOpening = getDoubleAny(event, opening, "startOpening", "startOpeningFraction");
      opening = getDoubleAny(event, type.contains("OPEN") ? 1.0 : 0.0, "endOpening", "endOpeningFraction");
      if (!(startOpening >= 0.0 && startOpening <= 1.0 && opening >= 0.0 && opening <= 1.0)) {
        throw new IllegalArgumentException("Valve opening fractions in eventSchedule must be between 0 and 1");
      }
      event.addProperty("type", type);
      event.addProperty("startTime_s", startTime);
      event.addProperty("startOpening", startOpening);
      event.addProperty("endOpening", opening);
      events.add(event);
    }
    return events;
  }

  /**
   * Finds when the last valve event is finished.
   *
   * @param events checked events
   * @return end time in seconds, zero without events
   */
  private static double getLastEventEnd(JsonArray events) {
    double end = 0.0;
    for (JsonElement element : events) {
      JsonObject event = element.getAsJsonObject();
      end = Math.max(end, event.get("startTime_s").getAsDouble() + event.get("duration_s").getAsDouble());
    }
    return end;
  }

  /**
   * Compares the fastest valve closure with the wave round trip time.
   *
   * @param events checked events
   * @param roundTripTime wave round trip time in seconds
   * @return {@code fast_closure}, {@code slow_closure}, or {@code no_closure} when no event closes the valve
   */
  private static String getClosureRegime(JsonArray events, double roundTripTime) {
    double fastest = Double.POSITIVE_INFINITY;
    for (JsonElement element : events) {
      JsonObject event = element.getAsJsonObject();
      if (event.get("endOpening").getAsDouble() < event.get("startOpening").getAsDouble()) {
        fastest = Math.min(fastest, event.get("duration_s").getAsDouble());
      }
    }
    if (Double.isInfinite(fastest)) {
      return "no_closure";
    }
    return fastest <= roundTripTime ? "fast_closure" : "slow_closure";
  }

  /**
   * Calculates the bubble point pressure at the line temperature.
   *
   * <p>
   * Pure water is left out because {@link WaterHammerPipe} has its own check with a water property model. Mixtures with
   * water are left out because a single-liquid bubble point is far too high when the water is a separate phase.
   * </p>
   *
   * @param fluid flowing fluid
   * @return bubble point pressure in bara, or NaN when it is not available
   */
  private static double calculateBubblePoint(SystemInterface fluid) {
    if (fluid.hasComponent("water")) {
      return Double.NaN;
    }
    SystemInterface work = fluid.clone();
    try {
      new ThermodynamicOperations(work).bubblePointPressureFlash(false);
    } catch (Exception exception) {
      logger.warn("Bubble point pressure not available for the water hammer study: {}", exception.getMessage());
      return Double.NaN;
    }
    return work.getPressure();
  }

  /**
   * Reports whether the liquid would boil.
   *
   * @param pipe simulated pipe
   * @param bubblePointBar bubble point pressure in bara, or NaN when it is not available
   * @param boilingTime first time below the bubble point in seconds, or NaN
   * @param warnings mutable warning list
   * @return check with status PASS, FAIL or NOT_EVALUATED
   */
  private static JsonObject buildVaporPressureCheck(WaterHammerPipe pipe, double bubblePointBar, double boilingTime,
      List<String> warnings) {
    JsonObject check = new JsonObject();
    if (Double.isNaN(bubblePointBar)) {
      double waterVaporPressure = pipe.getWaterVaporPressurePa();
      if (Double.isNaN(waterVaporPressure)) {
        check.addProperty("status", "NOT_EVALUATED");
      } else {
        check.addProperty("status", pipe.hasWaterVaporPressureCrossing() ? "FAIL" : "PASS");
        check.addProperty("bubblePointPressure_bara", waterVaporPressure / 1.0e5);
      }
      return check;
    }
    check.addProperty("status", Double.isNaN(boilingTime) ? "PASS" : "FAIL");
    check.addProperty("bubblePointPressure_bara", bubblePointBar);
    if (!Double.isNaN(boilingTime)) {
      double[] lowest = pipe.getMinPressureEnvelope("bar");
      int node = 0;
      for (int i = 1; i < lowest.length; i++) {
        if (lowest[i] < lowest[node]) {
          node = i;
        }
      }
      double position = node * pipe.getLength() / (pipe.getNumberOfNodes() - 1);
      check.addProperty("firstTimeBelow_s", boilingTime);
      check.addProperty("lowestPressurePosition_m", position);
      warnings.add(String.format(Locale.ROOT,
          "The pressure falls to %.1f bara at %.0f m, below the bubble point of %.1f "
              + "bara, first at %.3g s. The liquid would boil. Column separation is not modelled, and the pressure when it "
              + "closes can be higher than reported.",
          lowest[node], position, bubblePointBar, boilingTime));
    }
    return check;
  }

  /**
   * Gets the default valve closure duration from input or a screening default.
   *
   * @param input parsed JSON input
   * @return closure duration in seconds
   */
  private static double getDefaultClosureDuration(JsonObject input) {
    return getDoubleAny(input, DEFAULT_CLOSURE_DURATION, "closureTime_s", "valveClosureTime_s", "closureDuration_s");
  }

  /**
   * Applies all active valve events at the current transient time.
   *
   * @param pipe transient pipe
   * @param events checked event schedule array
   * @param time current simulation time in seconds
   */
  private static void applyValveEvents(WaterHammerPipe pipe, JsonArray events, double time) {
    Double opening = null;
    for (JsonElement element : events) {
      JsonObject event = element.getAsJsonObject();
      double startTime = event.get("startTime_s").getAsDouble();
      double duration = event.get("duration_s").getAsDouble();
      double startOpening = event.get("startOpening").getAsDouble();
      double endOpening = event.get("endOpening").getAsDouble();
      if (time >= startTime + duration) {
        opening = endOpening;
      } else if (time >= startTime) {
        double fraction = (time - startTime) / duration;
        opening = startOpening + fraction * (endOpening - startOpening);
      }
    }
    if (opening != null) {
      pipe.setValveOpening(opening.doubleValue());
    }
  }

  /**
   * Adds a sampled transient point to the output arrays.
   *
   * @param timeArray time output array
   * @param pressureArray pressure output array
   * @param openingArray valve opening output array
   * @param time time in seconds
   * @param pressureBar outlet pressure in bar
   * @param valveOpening valve opening fraction
   */
  private static void addSample(JsonArray timeArray, JsonArray pressureArray, JsonArray openingArray, double time,
      double pressureBar, double valveOpening) {
    timeArray.add(time);
    pressureArray.add(pressureBar);
    openingArray.add(valveOpening);
  }

  /**
   * Builds the input summary for the JSON result.
   *
   * @param events checked events
   * @param geometry normalized geometry
   * @param pipe configured pipe
   * @param feed inlet stream
   * @return input summary JSON object
   */
  private static JsonObject buildInputSummary(JsonArray events, PipeGeometry geometry, WaterHammerPipe pipe,
      Stream feed) {
    JsonObject summary = new JsonObject();
    summary.addProperty("temperature_C", feed.getTemperature("C"));
    summary.addProperty("pressure_bara", feed.getPressure("bara"));
    summary.addProperty("flowRate_kg_hr", feed.getFlowRate("kg/hr"));
    summary.addProperty("length_m", geometry.lengthMeters);
    summary.addProperty("diameter_m", geometry.diameterMeters);
    summary.addProperty("wallThickness_m", geometry.wallThicknessMeters);
    summary.addProperty("roughness_m", geometry.roughnessMeters);
    summary.addProperty("elevationChange_m", geometry.elevationChangeMeters);
    summary.addProperty("equivalentMinorLossLength_m", geometry.equivalentMinorLossLengthMeters);
    summary.addProperty("numberOfNodes", pipe.getNumberOfNodes());
    summary.addProperty("upstreamBoundary", pipe.getUpstreamBoundaryName());
    summary.addProperty("downstreamBoundary", pipe.getDownstreamBoundaryName());
    summary.addProperty("valveBackPressure_bara", pipe.getValveBackPressure());
    summary.add("events", events);
    return summary;
  }

  /**
   * Builds key study results.
   *
   * @param input original study, including any prescribed wave speed
   * @param events checked events
   * @param pipe simulated pipe
   * @param initialPressureBar initial pressure at each node in bar, inlet first
   * @param initialVelocity initial pipe velocity in meters per second
   * @param timeStep time step used in seconds
   * @param simulationTime simulated duration in seconds
   * @return key results JSON object
   */
  private static JsonObject buildKeyResults(JsonObject input, JsonArray events, WaterHammerPipe pipe,
      double[] initialPressureBar, double initialVelocity, double timeStep, double simulationTime) {
    JsonObject key = new JsonObject();
    double maxPressureBar = pipe.getMaxPressure("bar");
    double minPressureBar = pipe.getMinPressure("bar");
    double joukowskyBar = pipe.calcJoukowskyPressureSurge(initialVelocity, "bar");
    key.addProperty("initialOutletPressure_bara", last(initialPressureBar));
    key.addProperty("maxPressure_bara", maxPressureBar);
    key.addProperty("minPressure_bara", minPressureBar);
    addPressureSurge(key, pipe, initialPressureBar);
    key.addProperty("joukowskySurgeEstimate_bar", joukowskyBar);
    key.addProperty("waveSpeed_m_s", pipe.getWaveSpeed());
    key.addProperty("fluidSoundSpeed_m_s", pipe.getFluidSoundSpeed());
    key.addProperty("fluidSoundSpeedSource", pipe.getSoundSpeedSource());
    key.addProperty("waveSpeedSource",
        hasWaveSpeed(input) ? "input" : "fluid sound speed and elasticity of the pipe wall");
    key.addProperty("waveRoundTripTime_s", pipe.getWaveRoundTripTime());
    key.addProperty("maxStableTimeStep_s", pipe.getMaxStableTimeStep());
    key.addProperty("timeStepUsed_s", timeStep);
    key.addProperty("simulationTime_s", simulationTime);
    key.addProperty("closureRegime", getClosureRegime(events, pipe.getWaveRoundTripTime()));
    return key;
  }

  /**
   * Adds the pressure surge, which is how far the pressure rose above its own starting value at one location.
   *
   * <p>
   * The starting pressure differs along the line by static head and friction. Each node is therefore compared with its
   * own start, and the largest of these rises is the surge. The place of the highest pressure is not used: in a line
   * that climbs, it is upstream of the outlet, where the pressure was higher before the event but rose less.
   * </p>
   *
   * @param metrics results that receive the surge fields
   * @param pipe simulated pipe
   * @param initialPressureBar pressure at each node before the event in bar, inlet first
   */
  private static void addPressureSurge(JsonObject metrics, WaterHammerPipe pipe, double[] initialPressureBar) {
    double[] highestPressureBar = pipe.getMaxPressureEnvelope("bar");
    int surgeNode = -1;
    double surgeBar = 0.0;
    for (int node = 0; node < initialPressureBar.length; node++) {
      double riseBar = highestPressureBar[node] - initialPressureBar[node];
      if (riseBar > Math.max(surgeBar, PRESSURE_ROUNDING_BAR)) {
        surgeBar = riseBar;
        surgeNode = node;
      }
    }
    metrics.addProperty("pressureSurge_bar", surgeBar);
    metrics.addProperty("pressureSurgeBasis", PRESSURE_SURGE_BASIS);
    if (surgeNode >= 0) {
      metrics.addProperty("pressureSurgeLocation_m", surgeNode * pipe.getLength() / (initialPressureBar.length - 1));
    }
    double outletRiseBar = last(highestPressureBar) - last(initialPressureBar);
    metrics.addProperty("outletPressureSurge_bar", outletRiseBar > PRESSURE_ROUNDING_BAR ? outletRiseBar : 0.0);
  }

  /**
   * Builds sampled transient time-series output.
   *
   * @param sampledTime sampled time array
   * @param sampledOutletPressure sampled outlet pressure array
   * @param sampledValveOpening sampled valve opening array
   * @return time-series JSON object
   */
  private static JsonObject buildTimeSeries(JsonArray sampledTime, JsonArray sampledOutletPressure,
      JsonArray sampledValveOpening) {
    JsonObject timeSeries = new JsonObject();
    timeSeries.add("time_s", sampledTime);
    timeSeries.add("outletPressure_bara", sampledOutletPressure);
    timeSeries.add("valveOpening", sampledValveOpening);
    return timeSeries;
  }

  /**
   * Builds pressure envelope arrays for the pipe nodes.
   *
   * @param pipe simulated pipe
   * @return pressure envelope JSON object
   */
  private static JsonObject buildPressureEnvelope(WaterHammerPipe pipe) {
    JsonObject envelope = new JsonObject();
    envelope.add("maxPressure_bara", toJsonArray(pipe.getMaxPressureEnvelope("bar")));
    envelope.add("minPressure_bara", toJsonArray(pipe.getMinPressureEnvelope("bar")));
    envelope.add("finalPressure_bara", toJsonArray(pipe.getPressureProfile("bar")));
    envelope.add("finalVelocity_m_s", toJsonArray(pipe.getVelocityProfile()));
    return envelope;
  }

  /**
   * Builds validation and design-margin output.
   *
   * @param input parsed JSON input
   * @param pipe simulated pipe
   * @param warnings warning list
   * @return validation JSON object
   */
  private static JsonObject buildValidation(JsonObject input, WaterHammerPipe pipe, List<String> warnings) {
    JsonObject validation = new JsonObject();
    validation.addProperty("method", "Conservative cell-integrated acoustic characteristics; first order");
    validation.addProperty("timeStepWithinCourantLimit", true);
    validation.addProperty("averageCourantNumber", pipe.getAverageCourantNumber());
    validation.addProperty("boundaryTimeQuadrature", "RIGHT_ENDPOINT_HOLD");
    if (pipe.getLiftCheckValve() != null) {
      validation.addProperty("liftTimeQuadrature", "PREVIOUS_ACCEPTED_LIFT_ORIFICE_WITH_BACKWARD_EULER_MECHANICS");
      validation.addProperty("liftContactModel", "PERFECTLY_INELASTIC_DISCRETE_EVENT_REQUIRES_REFINEMENT");
      validation.addProperty("vendorSlamQualification", "NOT_EVALUATED");
      validation.addProperty("liftEnergyResidual_J", pipe.getLiftEnergyResidual());
      validation.addProperty("liftDiscreteEnergyBalance",
          Math.abs(pipe.getLiftEnergyResidual()) <= 1e-10 ? "PASS" : "FAIL");
    }
    validation.addProperty("acousticStoredVolume_m3", pipe.getAcousticStoredVolume());
    validation.addProperty("integratedInletVolume_m3", pipe.getIntegratedInletVolume());
    validation.addProperty("integratedOutletVolume_m3", pipe.getIntegratedOutletVolume());
    validation.addProperty("acousticVolumeResidual_m3", pipe.getAcousticVolumeResidual());
    validation.addProperty("acousticVolumeTolerance_m3", 1.0e-9);
    validation.addProperty("acousticVolumeBalance",
        Math.abs(pipe.getAcousticVolumeResidual()) <= 1.0e-9 ? "PASS" : "FAIL");
    validation.addProperty("momentumChange_kg_m_s", pipe.getMomentumChange());
    validation.addProperty("pressureImpulse_kg_m_s", pipe.getIntegratedPressureImpulse());
    validation.addProperty("gravityImpulse_kg_m_s", pipe.getIntegratedGravityImpulse());
    validation.addProperty("frictionImpulse_kg_m_s", pipe.getIntegratedFrictionImpulse());
    validation.addProperty("momentumResidual_kg_m_s", pipe.getMomentumResidual());
    validation.addProperty("physicalConservation", "NOT_EVALUATED");
    double designPressure = getDoubleAny(input, Double.NaN, "designPressure_bara", "maxAllowablePressure_bara",
        "MAOP_bara");
    if (!Double.isNaN(designPressure)) {
      double maxPressure = pipe.getMaxPressure("bar");
      validation.addProperty("designPressure_bara", designPressure);
      validation.addProperty("maxPressureToDesignPressureRatio", maxPressure / designPressure);
      validation.addProperty("designPressureExceeded", maxPressure > designPressure);
      if (maxPressure > designPressure) {
        warnings.add("Calculated peak pressure exceeds the supplied design pressure.");
      }
    }
    validation.addProperty("requiresDetailedSurgeStudy",
        pipe.getMaxPressure("bar") - last(pipe.getPressureProfile("bar")) > 5.0 || warnings.size() > 0);
    return validation;
  }

  /**
   * Gets source references from top-level input and route geometry.
   *
   * @param input parsed JSON input
   * @param geometry normalized geometry
   * @return source reference JSON array
   */
  private static JsonArray getSourceReferences(JsonObject input, PipeGeometry geometry) {
    JsonArray references = new JsonArray();
    if (input.has("sourceReferences") && input.get("sourceReferences").isJsonArray()) {
      for (JsonElement element : input.getAsJsonArray("sourceReferences")) {
        references.add(element);
      }
    }
    for (String reference : geometry.sourceReferences) {
      references.add(reference);
    }
    return references;
  }

  /**
   * Gets the final array value or NaN for an empty array.
   *
   * @param values source array
   * @return final value or NaN
   */
  private static double last(double[] values) {
    if (values == null || values.length == 0) {
      return Double.NaN;
    }
    return values[values.length - 1];
  }

  /**
   * Gets one of several possible nested objects.
   *
   * @param input source JSON object
   * @param names accepted field names
   * @return first matching object or null
   */
  private static JsonObject getObject(JsonObject input, String... names) {
    if (input == null) {
      return null;
    }
    for (String name : names) {
      if (input.has(name) && input.get(name).isJsonObject()) {
        return input.getAsJsonObject(name);
      }
    }
    return null;
  }

  /**
   * Gets a string field with a default value.
   *
   * @param input source JSON object
   * @param name field name
   * @param defaultValue default value if missing
   * @return string value or default
   */
  private static String getString(JsonObject input, String name, String defaultValue) {
    if (input != null && input.has(name) && !input.get(name).isJsonNull()) {
      return input.get(name).getAsString();
    }
    return defaultValue;
  }

  /**
   * Gets the first matching finite double from a JSON object.
   *
   * @param input source JSON object
   * @param defaultValue default value if fields are missing
   * @param names accepted field names
   * @return field value or default
   */
  private static double getDoubleAny(JsonObject input, double defaultValue, String... names) {
    if (input == null) {
      return defaultValue;
    }
    for (String name : names) {
      if (input.has(name) && !input.get(name).isJsonNull()) {
        return input.get(name).getAsDouble();
      }
    }
    return defaultValue;
  }

  /**
   * Converts a double array to JSON.
   *
   * @param values values to convert
   * @return JSON array
   */
  private static JsonArray toJsonArray(double[] values) {
    JsonArray array = new JsonArray();
    for (double value : values) {
      array.add(value);
    }
    return array;
  }

  /**
   * Converts a string list to JSON.
   *
   * @param values values to convert
   * @return JSON array
   */
  private static JsonArray toJsonArray(List<String> values) {
    JsonArray array = new JsonArray();
    for (String value : values) {
      array.add(value);
    }
    return array;
  }

  /**
   * Normalized equivalent pipe geometry for a screening water-hammer study.
   */
  private static final class PipeGeometry {
    private double lengthMeters;
    private double diameterMeters;
    private double wallThicknessMeters;
    private double roughnessMeters;
    private double elevationChangeMeters;
    private double equivalentMinorLossLengthMeters;
    private List<String> sourceReferences = new ArrayList<String>();
  }
}
