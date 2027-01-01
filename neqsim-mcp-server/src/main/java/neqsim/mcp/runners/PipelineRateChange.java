package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TimeIntegrator;
import neqsim.process.equipment.stream.Stream;

/**
 * Runs a two-fluid pipe through a feed rate that changes over time, such as a ramp-up or a turndown.
 *
 * <p>
 * The line starts from its steady state at the first scheduled rate. It is then advanced in equal reporting steps with
 * a constant outlet pressure. The solver divides each reporting step further, down to its own stable time step. The
 * rate between two schedule points is linear, and every step gets the mean rate of that step, so the mass fed to the
 * line is that of the schedule for any step length.
 * </p>
 *
 * <p>
 * Outlet flows come from the mass balance of the solver and not from the state at the sample time. A sample is
 * therefore the mean flow since the sample before it, and a short slug between two samples is not lost from the total.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class PipelineRateChange implements PipelineStudy {
  /** Input field that holds the settings. */
  static final String FIELD = "transient";

  /** Request field for the total simulation duration, in seconds. */
  private static final String DURATION = "duration_s";
  /** Request field for the maximum reporting step, in seconds. */
  private static final String TIME_STEP = "timeStep_s";
  /** Request field for the interval between time-series samples, in seconds. */
  private static final String SAMPLE_INTERVAL = "sampleInterval_s";
  /** Request field for the interval between pipe profiles, in seconds. */
  private static final String PROFILE_INTERVAL = "profileInterval_s";
  /** Request field containing the inlet rate schedule. */
  private static final String SCHEDULE = "boundarySchedule";
  /** Request field for a fixed outlet pressure, in bara. */
  private static final String OUTLET_PRESSURE = "outletPressure_bara";
  /** Request field for the wall-clock limit, in seconds. */
  private static final String WALL_CLOCK_LIMIT = "maxWallClockTime_s";
  /** Name of the time coordinate in each returned sample, in seconds. */
  private static final String TIME = "time_s";
  /** Name of the scheduled mass-flow rate, in kg/h. */
  private static final String MASS_FLOW = "massFlow_kg_h";

  /** Recognized fields in the rate-change request. */
  private static final List<String> FIELDS = Collections.unmodifiableList(Arrays.asList(DURATION, TIME_STEP,
      SAMPLE_INTERVAL, PROFILE_INTERVAL, SCHEDULE, OUTLET_PRESSURE, WALL_CLOCK_LIMIT));
  /** Recognized fields in each point of the inlet-rate schedule. */
  private static final List<String> POINT_FIELDS = Collections.unmodifiableList(Arrays.asList(TIME, MASS_FLOW));

  /** Example request showing the expected rate-schedule structure. */
  private static final String SHAPE = "Give for example {\"duration_s\": 3600, \"timeStep_s\": 1, "
      + "\"sampleInterval_s\": 30, \"boundarySchedule\": [{\"time_s\": 0, \"massFlow_kg_h\": 125000}, "
      + "{\"time_s\": 600, \"massFlow_kg_h\": 175000}], \"outletPressure_bara\": 98}.";

  /** Default maximum reporting step, in seconds. */
  private static final double DEFAULT_TIME_STEP = 1.0;
  /** Below the 120 s after which common MCP clients give up, so that the finished part still reaches the caller. */
  private static final double DEFAULT_WALL_CLOCK_LIMIT = 90.0;
  /** Target number of samples when no sample interval is given. */
  private static final int DEFAULT_SAMPLES = 100;
  /** Maximum number of time-series samples retained in a result. */
  private static final int MAXIMUM_SAMPLES = 2000;
  /** Maximum number of pipe profiles retained in a result. */
  private static final int MAXIMUM_PROFILES = 200;
  /** Maximum number of reporting steps in one calculation. */
  private static final int MAXIMUM_STEPS = 1_000_000;
  /** Number of seconds in one hour. */
  private static final double SECONDS_PER_HOUR = 3600.0;
  /** Relative tolerance used when dividing intervals into steps. */
  private static final double RATIO_TOLERANCE = 1.0e-6;

  /** Mass error relative to the larger of the start inventory and the throughput. */
  private static final double MASS_RESIDUAL_WARNING = 1.0e-6;
  /** Relative mass-balance residual above which the run is marked failed. */
  private static final double MASS_RESIDUAL_FAILURE = 1.0e-3;

  /** Change of the outlet liquid before the rate changes, relative to the total rate, that gives a warning. */
  private static final double START_DRIFT_WARNING = 0.05;

  /** Mesh-sensitivity warning attached to rate-change results. */
  private static final String MESH_CHECK = "The peak outflow depends on the mesh. Repeat the run with about 1.5 times as "
      + "many sections, and use the peak only when it stays the same. A shorter time step does not replace this check.";

  /** Total simulation duration, in seconds. */
  private final double duration;
  /** Maximum reporting step, in seconds. */
  private final double timeStep;
  /** Number of reporting steps in the requested duration. */
  private final int steps;
  /** Number of reporting steps between time-series samples. */
  private final int stepsPerSample;
  /** Steps between two profiles, or zero when no interval is given. */
  private final int stepsPerProfile;
  /** Maximum elapsed wall-clock time for the calculation, in seconds. */
  private final double wallClockLimit;
  /** Outlet pressure in bara, or null to keep the outlet pressure of the steady state. */
  private final Double outletPressure;
  /** Times of the inlet-rate schedule points, in seconds. */
  private final double[] scheduleTimes;
  /** Inlet mass-flow rates at the schedule points, in kg/h. */
  private final double[] scheduleFlows;

  /** Returned time-series values. */
  private final JsonObject series = new JsonObject();
  /** Returned pipe profiles at the requested profile interval. */
  private final JsonArray profiles = new JsonArray();
  /** Outlet phase mass accumulated since the previous sample, in kg. */
  private final double[] outletSinceSample = new double[3];
  /** Inlet mass accumulated since the previous sample, in kg. */
  private double inletSinceSample;
  /** Time at the start of the current sampling interval, in seconds. */
  private double sampleStart;
  /** Total inlet mass over the calculation, in kg. */
  private double inletMass;
  /** Total outlet mass over the calculation, in kg. */
  private double outletMass;
  /** Outlet liquid in kg while the rate is still the steady rate. */
  private double liquidBeforeChange;
  /** Steady outlet liquid flow before the schedule changes, in kg/s. */
  private double steadyLiquidFlow;
  /** End of the last step before the rate changes. */
  private double settlingTime;
  /** Initial line inventory, in kg. */
  private double initialMass;
  /** Last simulated time, in seconds. */
  private double reachedTime;
  /** Highest observed outlet liquid flow, in kg/s. */
  private double peakLiquidFlow;
  /** Time of the highest observed outlet liquid flow, in seconds. */
  private double peakLiquidTime;
  /** Number of accepted solver substeps. */
  private int acceptedSubsteps;
  /** Explanation for an early stop, if one occurred. */
  private String stopReason;
  /** First invalid state detected during the calculation, if any. */
  private String firstInvalidState;

  /**
   * Reads and checks the settings, so that a wrong value costs no calculation time.
   *
   * @param settings value of the {@code transient} field
   * @throws DynamicInput.InvalidField if a value is missing, unknown or not possible
   */
  private PipelineRateChange(JsonObject settings) {
    DynamicInput.requireKnownFields(settings, FIELD, FIELDS, SHAPE);
    duration = positive(settings, DURATION, null);
    timeStep = positive(settings, TIME_STEP, Math.min(DEFAULT_TIME_STEP, duration));
    require(timeStep <= duration, TIME_STEP, "can not be longer than " + DURATION);
    double count = Math.ceil(duration / timeStep * (1.0 - 1.0e-12));
    require(count <= MAXIMUM_STEPS, TIME_STEP, "gives more than " + MAXIMUM_STEPS + " steps. Use a longer step");
    steps = (int) count;

    int defaultStepsPerSample = (steps + DEFAULT_SAMPLES - 1) / DEFAULT_SAMPLES;
    stepsPerSample = settings.has(SAMPLE_INTERVAL) ? stepsIn(settings, SAMPLE_INTERVAL) : defaultStepsPerSample;
    require(steps / stepsPerSample <= MAXIMUM_SAMPLES, SAMPLE_INTERVAL,
        "gives more than " + MAXIMUM_SAMPLES + " samples. Use a longer interval");
    stepsPerProfile = settings.has(PROFILE_INTERVAL) ? stepsIn(settings, PROFILE_INTERVAL) : 0;
    require(stepsPerProfile == 0 || steps / stepsPerProfile <= MAXIMUM_PROFILES, PROFILE_INTERVAL,
        "gives more than " + MAXIMUM_PROFILES + " profiles. Use a longer interval");
    wallClockLimit = positive(settings, WALL_CLOCK_LIMIT, DEFAULT_WALL_CLOCK_LIMIT);
    outletPressure = settings.has(OUTLET_PRESSURE) ? Double.valueOf(positive(settings, OUTLET_PRESSURE, null)) : null;

    JsonArray points = DynamicInput.array(settings, SCHEDULE, label(SCHEDULE), SHAPE);
    require(points.size() > 0, SCHEDULE, "must have at least one point");
    scheduleTimes = new double[points.size()];
    scheduleFlows = new double[points.size()];
    readSchedule(points);
  }

  /**
   * Reads the settings of a request.
   *
   * @param input pipeline request
   * @return settings, or null when the request asks for a steady state
   * @throws DynamicInput.InvalidField if a value is missing, unknown or not possible
   */
  static PipelineRateChange read(JsonObject input) {
    if (!isRequested(input)) {
      return null;
    }
    JsonObject settings = DynamicInput.object(input, FIELD, FIELD, SHAPE).deepCopy();
    settings.entrySet().removeIf(entry -> entry.getValue().isJsonNull());
    return new PipelineRateChange(settings);
  }

  /**
   * Tells if a request asks for a rate change.
   *
   * @param input pipeline request
   * @return true when the field is given
   */
  static boolean isRequested(JsonObject input) {
    return input.has(FIELD) && !input.get(FIELD).isJsonNull();
  }

  /**
   * Reads the schedule. Two points with the same time make a step.
   *
   * @param points schedule entries
   */
  private void readSchedule(JsonArray points) {
    for (int i = 0; i < points.size(); i++) {
      String name = SCHEDULE + "[" + i + "]";
      JsonObject point = DynamicInput.requireObject(points.get(i), label(name), SHAPE);
      DynamicInput.requireKnownFields(point, label(name), POINT_FIELDS, SHAPE);
      scheduleTimes[i] = DynamicInput.number(point, TIME, label(name + "." + TIME), SHAPE);
      scheduleFlows[i] = DynamicInput.number(point, MASS_FLOW, label(name + "." + MASS_FLOW), SHAPE);
      require(i > 0 || scheduleTimes[0] == 0.0, name + "." + TIME,
          "must be 0. The run starts from the steady state there");
      require(i == 0 || scheduleTimes[i] >= scheduleTimes[i - 1], name + "." + TIME, "is before the point above it");
      require(scheduleFlows[i] >= 0.0, name + "." + MASS_FLOW, "can not be negative");
    }
    require(scheduleFlows[0] > 0.0, SCHEDULE + "[0]." + MASS_FLOW,
        "must be above zero, because the steady start needs flow");
  }

  /**
   * Gets the rate of the steady state that the run starts from.
   *
   * @return flow in kg/h
   */
  double initialFlow() {
    return scheduleFlows[0];
  }

  /**
   * Refuses a feed flow that contradicts the start of the schedule.
   *
   * @param feedFlow flow of the request in kg/h
   * @throws DynamicInput.InvalidField if the two rates differ
   */
  void checkFeedFlow(double feedFlow) {
    if (Math.abs(feedFlow - initialFlow()) > RATIO_TOLERANCE * initialFlow()) {
      throw new DynamicInput.InvalidField(
          String.format(Locale.ROOT, "flowRate is %s kg/h, but the schedule starts at %s kg/h", text(feedFlow),
              text(initialFlow())),
          "Leave out flowRate, or make both equal. For a step at the start, give two points with time_s 0: the steady "
              + "rate first and then the new rate");
    }
  }

  /**
   * Selects the solver settings of a rate change. Call before the steady solve.
   *
   * <p>
   * Pressure and momentum are solved together, because the default pressure split only follows the steady friction
   * profile. The outlet cannot take fluid back, because nothing is known about the fluid behind it.
   * </p>
   *
   * @param pipe configured pipe
   */
  @Override
  public void configure(TwoFluidPipe pipe) {
    pipe.setAllowOutletPhaseBackflow(false);
    pipe.setEnableCoupledPressureMomentum(true);
    pipe.setEnableInterfacialPressure(true);
    pipe.setTimeIntegrationMethod(TimeIntegrator.Method.EULER);
    pipe.setEnableAdaptiveTimestepping(true);
    if (outletPressure != null) {
      pipe.setOutletPressure(outletPressure.doubleValue(), "bara");
    }
  }

  /**
   * Advances the pipe from its steady state. A solver failure or the time limit ends the run early, and the accepted
   * part is kept.
   *
   * @param pipe pipe after the steady solve
   * @param requestStart start of the request in epoch milliseconds
   */
  @Override
  public void run(TwoFluidPipe pipe, long requestStart) {
    if (outletPressure == null) {
      pipe.setOutletPressure(pipe.getOutletPressure(), "bara");
    }
    double[][] steadyFlows = {pipe.getGasMassFlowProfile(), pipe.getOilMassFlowProfile(),
        pipe.getWaterMassFlowProfile()};
    double[] outletFlows = new double[3];
    for (int phase = 0; phase < outletFlows.length; phase++) {
      outletFlows[phase] = steadyFlows[phase][steadyFlows[phase].length - 1] * SECONDS_PER_HOUR;
    }
    initialMass = pipe.getTotalMassInventory();
    steadyLiquidFlow = outletFlows[1] + outletFlows[2];
    peakLiquidFlow = steadyLiquidFlow;
    addSample(pipe, initialFlow(), outletFlows);
    addProfile(pipe);
    pipe.setInletBoundaryCondition(TwoFluidPipe.BoundaryCondition.CONSTANT_FLOW);

    for (int step = 1; step <= steps && stopReason == null; step++) {
      advance(pipe, step);
      boolean last = step == steps || stopReason != null;
      if (step % stepsPerSample == 0 || last) {
        addMeanSample(pipe);
      }
      if (last || stepsPerProfile > 0 && step % stepsPerProfile == 0) {
        addProfile(pipe);
      }
      if (!last && System.currentTimeMillis() - requestStart > 1000.0 * wallClockLimit) {
        stopReason = String.format(Locale.ROOT, "The calculation time reached %s of %s s", label(WALL_CLOCK_LIMIT),
            text(wallClockLimit));
        addMeanSample(pipe);
        addProfile(pipe);
      }
    }
  }

  /**
   * Runs one reporting step and adds its mass balance to the totals.
   *
   * @param pipe pipe to advance
   * @param step number of the step, from one
   */
  private void advance(TwoFluidPipe pipe, int step) {
    double start = (step - 1) * timeStep;
    double end = step == steps ? duration : step * timeStep;
    pipe.setInletMassFlow(meanFlow(start, end) / SECONDS_PER_HOUR);
    try {
      pipe.runTransient(end - start, UUID.randomUUID());
    } catch (IllegalStateException | IllegalArgumentException | ArithmeticException error) {
      stopReason = "The solver stopped: " + error.getMessage();
    }
    TwoFluidMassBalanceReport balance = pipe.getLastMassBalanceReport();
    // A step can stop halfway. Its report then covers the substeps that the pipe has kept.
    if (balance != null && balance.getElapsedTimeSeconds() > 0.0) {
      record(balance, start);
    }
    if (firstInvalidState == null && stopReason == null && !pipe.isSimulationValid()) {
      firstInvalidState = String.format(Locale.ROOT, "First at %s s: %s", text(reachedTime),
          String.join("; ", pipe.getSimulationValidationErrors()));
    }
  }

  /**
   * Adds an accepted mass balance to the totals.
   *
   * @param balance balance of the accepted time
   * @param start start of the step in seconds
   */
  private void record(TwoFluidMassBalanceReport balance, double start) {
    double elapsed = balance.getElapsedTimeSeconds();
    reachedTime = start + elapsed;
    acceptedSubsteps += balance.getAcceptedSubsteps();
    double inlet = balance.getInletMassKg(Phase.TOTAL);
    inletMass += inlet;
    inletSinceSample += inlet;
    outletMass += balance.getOutletMassKg(Phase.TOTAL);
    outletSinceSample[0] += balance.getOutletMassKg(Phase.GAS);
    outletSinceSample[1] += balance.getOutletMassKg(Phase.OIL);
    outletSinceSample[2] += balance.getOutletMassKg(Phase.WATER);
    double liquidMass = balance.getOutletMassKg(Phase.LIQUID);
    if (reachedTime <= constantPeriod()) {
      liquidBeforeChange += liquidMass;
      settlingTime = reachedTime;
    }
    double liquidFlow = liquidMass / elapsed * SECONDS_PER_HOUR;
    if (liquidFlow > peakLiquidFlow) {
      peakLiquidFlow = liquidFlow;
      peakLiquidTime = reachedTime;
    }
  }

  /**
   * Finds how long the schedule keeps the steady rate.
   *
   * @return time of the last point before the first change in seconds, or infinity without a change
   */
  private double constantPeriod() {
    for (int i = 1; i < scheduleFlows.length; i++) {
      if (scheduleFlows[i] != scheduleFlows[0]) {
        return scheduleTimes[i - 1];
      }
    }
    return Double.POSITIVE_INFINITY;
  }

  /**
   * Compares the outlet liquid before the rate changes with the steady start. The steady solve and the time-dependent
   * equations use different closures, so a line can move although nothing at its ends has changed.
   *
   * @return mean liquid flow before the change minus the steady flow in kg/h, or zero without a constant period
   */
  private double startDrift() {
    return settlingTime > 0.0 ? liquidBeforeChange / settlingTime * SECONDS_PER_HOUR - steadyLiquidFlow : 0.0;
  }

  /**
   * Calculates the mean scheduled rate of an interval, which is exact for a piecewise linear schedule.
   *
   * @param start start in seconds
   * @param end end in seconds, after the start
   * @return mean flow in kg/h
   */
  double meanFlow(double start, double end) {
    int last = scheduleTimes.length - 1;
    // The last rate holds after the last point.
    double area = scheduleFlows[last] * Math.max(0.0, end - Math.max(start, scheduleTimes[last]));
    for (int i = 0; i < last; i++) {
      double from = Math.max(start, scheduleTimes[i]);
      double to = Math.min(end, scheduleTimes[i + 1]);
      if (to > from) {
        double slope = (scheduleFlows[i + 1] - scheduleFlows[i]) / (scheduleTimes[i + 1] - scheduleTimes[i]);
        area += (to - from) * (scheduleFlows[i] + slope * (0.5 * (from + to) - scheduleTimes[i]));
      }
    }
    return area / (end - start);
  }

  /**
   * Adds the mean flows since the previous sample. Nothing is added when no time has passed.
   *
   * @param pipe pipe at the sample time
   */
  private void addMeanSample(TwoFluidPipe pipe) {
    double elapsed = reachedTime - sampleStart;
    if (!(elapsed > 0.0)) {
      return;
    }
    double[] flows = new double[outletSinceSample.length];
    for (int phase = 0; phase < flows.length; phase++) {
      flows[phase] = outletSinceSample[phase] / elapsed * SECONDS_PER_HOUR;
      outletSinceSample[phase] = 0.0;
    }
    double inletFlow = inletSinceSample / elapsed * SECONDS_PER_HOUR;
    inletSinceSample = 0.0;
    sampleStart = reachedTime;
    addSample(pipe, inletFlow, flows);
  }

  /**
   * Appends one value to each time series.
   *
   * @param pipe pipe at the sample time
   * @param inletFlow inlet flow in kg/h
   * @param outletFlows gas, oil and water flow at the outlet in kg/h
   */
  private void addSample(TwoFluidPipe pipe, double inletFlow, double[] outletFlows) {
    append(TIME, reachedTime);
    append("inletMassFlow_kg_h", inletFlow);
    append("outletGasMassFlow_kg_h", outletFlows[0]);
    append("outletOilMassFlow_kg_h", outletFlows[1]);
    append("outletWaterMassFlow_kg_h", outletFlows[2]);
    append("inletPressure_bara", pipe.getInletPressure());
    append("liquidInventory_m3", pipe.getLiquidInventory("m3"));
    append("liquidInventory_kg", pipe.getLiquidInventory("kg"));
  }

  /**
   * Appends a value to a time series.
   *
   * @param name name of the series
   * @param value value to add
   */
  private void append(String name, double value) {
    if (!series.has(name)) {
      series.add(name, new JsonArray());
    }
    addRounded(series.getAsJsonArray(name), value);
  }

  /**
   * Stores holdup and pressure along the line.
   *
   * @param pipe pipe at the current time
   */
  private void addProfile(TwoFluidPipe pipe) {
    JsonObject profile = new JsonObject();
    profile.addProperty(TIME, reachedTime);
    profile.add("liquidHoldup", rounded(pipe.getLiquidHoldupProfile(), 1.0));
    profile.add("waterHoldup", rounded(pipe.getWaterHoldupProfile(), 1.0));
    profile.add("pressure_bara", rounded(pipe.getPressureProfile(), 1.0e-5));
    profiles.add(profile);
  }

  /**
   * Converts values to a JSON list.
   *
   * @param values values
   * @param factor unit conversion factor
   * @return list with rounded values
   */
  static JsonArray rounded(double[] values, double factor) {
    JsonArray list = new JsonArray();
    for (double value : values) {
      addRounded(list, value * factor);
    }
    return list;
  }

  /**
   * Adds a value with seven significant digits, which keeps long series small. A value that is not finite becomes null,
   * because JSON has no such number.
   *
   * @param list list to extend
   * @param value value to add
   */
  static void addRounded(JsonArray list, double value) {
    list.add(Double.isFinite(value) ? BigDecimal.valueOf(value).round(new MathContext(7)).doubleValue() : null);
  }

  /**
   * Writes a number with at most six significant digits and without trailing zeros.
   *
   * @param value finite number
   * @return text for a message
   */
  static String text(double value) {
    return BigDecimal.valueOf(value).round(new MathContext(6)).stripTrailingZeros().toPlainString();
  }

  /**
   * Builds the reply block.
   *
   * @param pipe pipe at the end of the run
   * @param alwaysProfiles true to return the first and last profile also when no profile interval is given
   * @return results of the run
   */
  @Override
  public JsonObject results(TwoFluidPipe pipe, boolean alwaysProfiles) {
    JsonObject results = new JsonObject();
    results.addProperty("completed", stopReason == null);
    results.addProperty("requestedDuration_s", duration);
    results.addProperty("reachedTime_s", reachedTime);
    if (stopReason != null) {
      results.addProperty("stopReason", stopReason);
    }
    results.addProperty(TIME_STEP, timeStep);
    results.addProperty(SAMPLE_INTERVAL, stepsPerSample * timeStep);
    results.addProperty(OUTLET_PRESSURE, pipe.getOutletPressure());
    results.add("timeSeries", series);
    results.addProperty("timeSeriesBasis",
        "Flows are means since the previous sample. The first sample is the steady start. Pressure and inventory are "
            + "values at the sample time.");
    if (alwaysProfiles || stepsPerProfile > 0) {
      results.add("position_m", rounded(pipe.getPositionProfile(), 1.0));
      results.add("profiles", profiles);
    }
    JsonObject peak = new JsonObject();
    peak.addProperty("massFlow_kg_h", peakLiquidFlow);
    peak.addProperty(TIME, peakLiquidTime);
    peak.addProperty("averagedOver_s", timeStep);
    peak.addProperty("numberOfSections", pipe.getPositionProfile().length);
    peak.addProperty("meshCheck", MESH_CHECK);
    results.add("peakOutletLiquid", peak);
    results.add("checks", checks(pipe));
    return results;
  }

  /**
   * Collects the solver diagnostics.
   *
   * @param pipe pipe at the end of the run
   * @return diagnostics
   */
  private JsonObject checks(TwoFluidPipe pipe) {
    JsonObject checks = new JsonObject();
    checks.addProperty("outletBackflowClamped", pipe.isTransientOutletBackflowClamped());
    checks.addProperty("pressureCorrectionLimited", pipe.isTransientCoupledPressureMomentumCorrectionLimited());
    checks.addProperty("rejectedPressureSubsteps", pipe.getTransientCoupledPressureMomentumRejectedSubsteps());
    checks.addProperty("rejectedVelocitySubsteps", pipe.getTransientVelocityLimiterRejectionCount());
    checks.addProperty("acceptedSubsteps", acceptedSubsteps);
    checks.addProperty("outletLiquidDriftBeforeChange_kg_h", settlingTime > 0.0 ? startDrift() : null);
    checks.addProperty("massResidual_kg", massResidual(pipe));
    checks.addProperty("relativeMassResidual", relativeMassResidual(pipe));
    return checks;
  }

  /**
   * Compares the change of the mass in the line with the flows over its ends for the whole run. Mass that the solver
   * adds or removes as a source counts as an error too, because a pipe has no such source.
   *
   * @param pipe pipe at the end of the run
   * @return mass that is not explained in kg
   */
  private double massResidual(TwoFluidPipe pipe) {
    return pipe.getTotalMassInventory() - initialMass - inletMass + outletMass;
  }

  /**
   * Scales the mass residual with the larger of the start inventory and the throughput.
   *
   * @param pipe pipe at the end of the run
   * @return relative residual
   */
  private double relativeMassResidual(TwoFluidPipe pipe) {
    double scale = Math.max(initialMass, Math.max(Math.abs(inletMass), Math.abs(outletMass)));
    return Math.abs(massResidual(pipe)) / scale;
  }

  /**
   * Lists the reasons for which the run must not be used as it is.
   *
   * @param pipe pipe at the end of the run
   * @return reasons, empty for a run that passed
   */
  @Override
  public List<String> failures(TwoFluidPipe pipe) {
    List<String> failures = new ArrayList<String>();
    if (stopReason != null) {
      failures
          .add(String.format(Locale.ROOT, "The run stopped at %s of %s s. The results cover the part before that. %s",
              text(reachedTime), text(duration), stopReason));
    }
    if (pipe.isTransientOutletBackflowClamped()) {
      failures.add("A phase wanted to flow back into the outlet and was held at zero. The liquid inventory and the "
          + "outflow are then not a solution. This also happens when the feed stops. Keep some "
          + "flow, move the outlet to a place without backflow, or change the mesh");
    }
    if (firstInvalidState != null) {
      failures.add("The state of the line failed the checks of the solver. " + firstInvalidState);
    }
    if (!(relativeMassResidual(pipe) <= MASS_RESIDUAL_FAILURE)) {
      failures.add(massMessage(pipe));
    }
    return failures;
  }

  /**
   * Lists the diagnostics that need a review.
   *
   * @param pipe pipe at the end of the run
   * @return warnings, empty for a clean run
   */
  @Override
  public List<String> warnings(TwoFluidPipe pipe) {
    List<String> warnings = new ArrayList<String>();
    double residual = relativeMassResidual(pipe);
    if (residual > MASS_RESIDUAL_WARNING && residual <= MASS_RESIDUAL_FAILURE) {
      warnings.add(massMessage(pipe));
    }
    if (pipe.isTransientCoupledPressureMomentumCorrectionLimited()) {
      warnings.add("The pressure correction was limited in at least one substep. Compare with a run with a shorter "
          + label(TIME_STEP));
    }
    long rejected = pipe.getTransientCoupledPressureMomentumRejectedSubsteps()
        + pipe.getTransientVelocityLimiterRejectionCount();
    if (rejected > 0) {
      warnings
          .add(rejected + " substeps were rejected and repeated with a shorter step. Compare with a run with a shorter "
              + label(TIME_STEP));
    }
    if (Math.abs(startDrift()) > START_DRIFT_WARNING * initialFlow()) {
      warnings.add(String.format(Locale.ROOT,
          "The line moved before the rate changed: the outlet liquid was %.0f kg/h on average in the first %s s and "
              + "%.0f kg/h at the steady start. Part of the later change does not come from the rate. Keep the first rate "
              + "constant until the outflow has settled",
          startDrift() + steadyLiquidFlow, text(settlingTime), steadyLiquidFlow));
    }
    if (scheduleTimes[scheduleTimes.length - 1] > duration) {
      warnings.add(label(SCHEDULE) + " continues after " + DURATION + ". The points after " + text(duration)
          + " s are not reached");
    }
    return warnings;
  }

  /**
   * Describes the mass residual.
   *
   * @param pipe pipe at the end of the run
   * @return message
   */
  private String massMessage(TwoFluidPipe pipe) {
    return String.format(Locale.ROOT, "The mass balance of the run is open by %.3g kg (%.2g relative)",
        massResidual(pipe), relativeMassResidual(pipe));
  }

  @Override
  public String field() {
    return FIELD;
  }

  @Override
  public void prepareFeed(Stream feed, boolean flowRateGiven) {
    if (flowRateGiven) {
      checkFeedFlow(feed.getFlowRate("kg/hr"));
    }
    feed.setFlowRate(initialFlow(), "kg/hr");
  }

  @Override
  public boolean hasRepresentativeOutlet() {
    return true;
  }

  @Override
  public void describe(ResultProvenance provenance) {
    provenance.setCalculationType("pipeline rate change over time (finite-volume two-fluid model)");
    provenance.addAssumption("The outlet pressure is constant, and the composition and temperature of the feed do not "
        + "change with the rate.");
    provenance.addLimitation(MESH_CHECK);
  }

  /**
   * Reads a number above zero.
   *
   * @param settings settings
   * @param name field name
   * @param defaultValue value when the field is missing, or null when it is required
   * @return the number
   */
  private static double positive(JsonObject settings, String name, Double defaultValue) {
    if (!settings.has(name) && defaultValue != null) {
      return defaultValue.doubleValue();
    }
    double value = DynamicInput.number(settings, name, label(name), SHAPE);
    require(value > 0.0, name, "must be above zero");
    return value;
  }

  /**
   * Converts an interval to a number of time steps.
   *
   * @param settings settings
   * @param name field name of the interval
   * @return number of steps, at least one
   */
  private int stepsIn(JsonObject settings, String name) {
    double ratio = positive(settings, name, null) / timeStep;
    long count = Math.round(ratio);
    require(count >= 1 && Math.abs(ratio - count) <= RATIO_TOLERANCE * count, name,
        "must be a multiple of " + TIME_STEP);
    return (int) Math.min(count, steps);
  }

  /**
   * Refuses a wrong value.
   *
   * @param valid result of the check
   * @param name field name
   * @param problem what is wrong
   */
  private static void require(boolean valid, String name, String problem) {
    if (!valid) {
      throw new DynamicInput.InvalidField(label(name) + " " + problem, SHAPE);
    }
  }

  /**
   * Adds the path to a field name.
   *
   * @param name field name
   * @return name with path
   */
  private static String label(String name) {
    return FIELD + "." + name;
  }
}
