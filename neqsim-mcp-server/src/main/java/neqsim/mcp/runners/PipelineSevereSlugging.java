package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.equipment.pipeline.TwoFluidBenchmarkMetrics.LimitCycleMetrics;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.TwoFluidPipe.SluggingCycleReport;
import neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic;
import neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic.Status;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Finds out if a flowline and riser cycle by severe slugging at a constant feed rate, and how large the cycle is.
 *
 * <p>
 * The steady line is screened first. The line is then advanced over time with the severe-slugging mode of
 * {@link TwoFluidPipe}, which lets liquid block the riser base, gas pressure build up behind it and gas return at the
 * outlet. The run is split into short calls, so that the time limit works and samples can be stored. All calls share
 * one history of accepted solver steps, and the cycle statistics come from that history and not from the samples. A
 * long sample interval therefore does not hide a cycle.
 * </p>
 *
 * <p>
 * The mass balance is checked in two ways. For each phase, the change of the mass in the line is compared with the
 * flows over its ends. For the total, the feed rate is compared with the outflow and the change of the mass in the line
 * and in the gas space upstream of it.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class PipelineSevereSlugging implements PipelineStudy {
  /** Input field that holds the settings. */
  static final String FIELD = "severeSlugging";

  /** Request field for the inlet-connected upstream gas space, in m3. */
  private static final String GAS_VOLUME = "upstreamGasVolume_m3";
  /** Request field for the fixed outlet pressure, in bara. */
  private static final String OUTLET_PRESSURE = "outletPressure_bara";
  /** Request field for the total simulation duration, in seconds. */
  private static final String DURATION = "duration_s";
  /** Request field for the warm-up duration excluded from cycle statistics, in seconds. */
  private static final String WARM_UP = "warmUp_s";
  /** Request field for the interval between time-series samples, in seconds. */
  private static final String SAMPLE_INTERVAL = "sampleInterval_s";
  /** Request field for the interval between pipe profiles, in seconds. */
  private static final String PROFILE_INTERVAL = "profileInterval_s";
  /** Request field for the wall-clock limit, in seconds. */
  private static final String WALL_CLOCK_LIMIT = "maxWallClockTime_s";
  /** Name of the time coordinate in each returned sample, in seconds. */
  private static final String TIME = "time_s";

  /** Recognized fields in the severe-slugging request. */
  private static final List<String> FIELDS = Collections.unmodifiableList(Arrays.asList(GAS_VOLUME, OUTLET_PRESSURE,
      DURATION, WARM_UP, SAMPLE_INTERVAL, PROFILE_INTERVAL, WALL_CLOCK_LIMIT));

  /** Example request and explanation of the upstream gas-space input. */
  private static final String SHAPE = "Give for example {\"upstreamGasVolume_m3\": 0.0784, "
      + "\"outletPressure_bara\": 1.01325, \"duration_s\": 600, \"warmUp_s\": 60}. upstreamGasVolume_m3 is gas space "
      + "that is connected to the inlet and is not part of the pipe, 0 for none.";

  /** Phases that are balanced one by one. */
  private static final Phase[] PHASES = {Phase.GAS, Phase.OIL, Phase.WATER};

  /** Part of the run that is left out of the statistics when no warm-up is given. */
  private static final double DEFAULT_WARM_UP_FRACTION = 0.2;
  /** Below the 120 s after which common MCP clients give up, so that the finished part still reaches the caller. */
  private static final double DEFAULT_WALL_CLOCK_LIMIT = 90.0;
  /** The run has at least this many solver calls, because the time limit is only checked between calls. */
  private static final int MINIMUM_CALLS = 200;
  /** Maximum number of time-series samples retained in a result. */
  private static final int MAXIMUM_SAMPLES = 2000;
  /** Maximum number of pipe profiles retained in a result. */
  private static final int MAXIMUM_PROFILES = 200;
  /** Number of seconds in one hour. */
  private static final double SECONDS_PER_HOUR = 3600.0;
  /** Number of pascals in one bar. */
  private static final double PASCAL_PER_BAR = 1.0e5;
  /** Gravitational acceleration, in m/s2. */
  private static final double GRAVITY = 9.80665;
  /** Relative tolerance used when dividing intervals into solver calls. */
  private static final double RATIO_TOLERANCE = 1.0e-6;

  /** Mass error relative to the larger of the start inventory and the throughput. */
  private static final double MASS_RESIDUAL_WARNING = 1.0e-6;
  /** Relative mass-balance residual above which the run is marked failed. */
  private static final double MASS_RESIDUAL_FAILURE = 1.0e-3;

  /** Cycles needed before the period and the swing are called repeated. */
  private static final int REPEATED_CYCLES = 3;
  /** Relative change of the gas mass flow between feed and line pressure that gives a warning. */
  private static final double PHASE_SPLIT_WARNING = 0.10;

  /** Averaging times of the outlet liquid in s, from the response of a control valve to that of a small vessel. */
  private static final double[] PEAK_WINDOWS_S = {1.0, 5.0, 10.0, 20.0};

  /** Mesh-sensitivity warning attached to the severe-slugging result. */
  private static final String MESH_CHECK = "The cycle depends on the mesh, and the largest liquid rate most of all. "
      + "Repeat the run with about 1.5 times as many sections, with a section end at each bend, before using the values.";

  /** Inlet-connected upstream gas volume, in m3. */
  private final double upstreamGasVolume;
  /** Fixed outlet pressure, in bara. */
  private final double outletPressure;
  /** Total simulated duration, in seconds. */
  private final double duration;
  /** Warm-up duration excluded from cycle statistics, in seconds. */
  private final double warmUp;
  /** Interval between returned time-series samples, in seconds. */
  private final double sampleInterval;
  /** Number of time-series samples in the run. */
  private final int samples;
  /** Number of solver calls made for each sample interval. */
  private final int callsPerSample;
  /** Samples between two profiles, or zero when no profiles are asked for. */
  private final int samplesPerProfile;
  /** Maximum elapsed wall-clock time for the calculation, in seconds. */
  private final double wallClockLimit;

  /** Returned time-series values. */
  private final JsonObject series = new JsonObject();
  /** Returned pipe profiles at the requested profile interval. */
  private final JsonArray profiles = new JsonArray();
  /** Outlet phase mass accumulated since the previous sample, in kg. */
  private final double[] outletSinceSample = new double[PHASES.length];
  /** Initial line inventory for each phase, in kg. */
  private final double[] initialMass = new double[PHASES.length];
  /** Final line inventory for each phase, in kg. */
  private final double[] finalMass = new double[PHASES.length];
  /** Inlet phase mass accumulated over the calculation, in kg. */
  private final double[] inletMass = new double[PHASES.length];
  /** Outlet phase mass accumulated over the calculation, in kg. */
  private final double[] outletMass = new double[PHASES.length];
  /** Constant feed rate applied at the inlet, in kg/s. */
  private double feedRate;
  /** Initial gas mass in the upstream volume, in kg. */
  private double initialStoredGas;
  /** Time at the start of the current sampling interval, in seconds. */
  private double sampleStart;
  /** Last simulated time, in seconds. */
  private double reachedTime;
  /** Number of accepted solver substeps. */
  private long acceptedSubsteps;
  /** Number of rejected solver substeps. */
  private long rejectedSubsteps;
  /** Explanation for an early stop, if one occurred. */
  private String stopReason;
  /** First invalid state detected during the calculation, if any. */
  private String invalidState;
  /** Steady-state severe-slugging screen performed before the transient run. */
  private SevereSluggingSystemDiagnostic.Result screening;
  /** Cycle statistics derived from accepted solver steps. */
  private SluggingCycleReport cycles;
  /** Explanation when the calculation did not capture enough cycles for statistics. */
  private String missingCycles;

  /**
   * Reads and checks the settings, so that a wrong value costs no calculation time.
   *
   * @param settings value of the {@code severeSlugging} field
   * @throws DynamicInput.InvalidField if a value is missing, unknown or not possible
   */
  private PipelineSevereSlugging(JsonObject settings) {
    DynamicInput.requireKnownFields(settings, FIELD, FIELDS, SHAPE);
    upstreamGasVolume = DynamicInput.number(settings, GAS_VOLUME, label(GAS_VOLUME), SHAPE);
    require(upstreamGasVolume >= 0.0, GAS_VOLUME, "can not be negative");
    outletPressure = positive(settings, OUTLET_PRESSURE, null);
    duration = positive(settings, DURATION, null);
    warmUp = settings.has(WARM_UP) ? DynamicInput.number(settings, WARM_UP, label(WARM_UP), SHAPE)
        : DEFAULT_WARM_UP_FRACTION * duration;
    require(warmUp >= 0.0 && warmUp < duration, WARM_UP, "must be between 0 and " + DURATION);
    wallClockLimit = positive(settings, WALL_CLOCK_LIMIT, DEFAULT_WALL_CLOCK_LIMIT);

    double shortestDefault = duration / MINIMUM_CALLS;
    double profileInterval = settings.has(PROFILE_INTERVAL) ? positive(settings, PROFILE_INTERVAL, null) : 0.0;
    // The default sample interval divides the profile interval, so that a profile is always at a sample.
    double defaultInterval = profileInterval > 0.0
        ? profileInterval / Math.ceil(profileInterval / shortestDefault * (1.0 - RATIO_TOLERANCE))
        : shortestDefault;
    sampleInterval = Math.min(positive(settings, SAMPLE_INTERVAL, defaultInterval), duration);
    double sampleCount = Math.ceil(duration / sampleInterval * (1.0 - 1.0e-12));
    require(sampleCount <= MAXIMUM_SAMPLES, settings.has(SAMPLE_INTERVAL) ? SAMPLE_INTERVAL : PROFILE_INTERVAL,
        "gives more than " + MAXIMUM_SAMPLES + " samples. Use a longer interval");
    samples = (int) sampleCount;
    callsPerSample = (int) Math.ceil(sampleInterval / shortestDefault * (1.0 - RATIO_TOLERANCE));
    samplesPerProfile = profileInterval > 0.0 ? samplesIn(profileInterval) : 0;
    require(samplesPerProfile == 0 || samples / samplesPerProfile <= MAXIMUM_PROFILES, PROFILE_INTERVAL,
        "gives more than " + MAXIMUM_PROFILES + " profiles. Use a longer interval");
  }

  /**
   * Reads the settings of a request.
   *
   * @param input pipeline request with the field
   * @return settings
   * @throws DynamicInput.InvalidField if a value is missing, unknown or not possible
   */
  static PipelineSevereSlugging read(JsonObject input) {
    JsonObject settings = DynamicInput.object(input, FIELD, FIELD, SHAPE).deepCopy();
    settings.entrySet().removeIf(entry -> entry.getValue().isJsonNull());
    return new PipelineSevereSlugging(settings);
  }

  @Override
  public String field() {
    return FIELD;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Severe slugging needs gas and liquid. The phase split of the feed stays the same during the run, so a feed with one
   * phase can never give a cycle.
   * </p>
   */
  @Override
  public void prepareFeed(Stream feed, boolean flowRateGiven) {
    if (!flowRateGiven || !(feed.getFlowRate("kg/hr") > 0.0)) {
      throw new DynamicInput.InvalidField("severeSlugging needs a flowRate above zero",
          "Give the constant feed rate, for example \"flowRate\": {\"value\": 7000, \"unit\": \"kg/hr\"}");
    }
    feed.run();
    SystemInterface fluid = feed.getFluid();
    if (!fluid.hasPhaseType("gas") || !fluid.hasPhaseType("oil") && !fluid.hasPhaseType("aqueous")) {
      throw new DynamicInput.InvalidField(
          String.format(Locale.ROOT, "The feed is not gas with liquid at %s bara and %s C",
              PipelineRateChange.text(feed.getPressure("bara")), PipelineRateChange.text(feed.getTemperature("C"))),
          "severeSlugging keeps the phase split of the feed. Give a pressure close to that of the flowline");
    }
  }

  @Override
  public void configure(TwoFluidPipe pipe) {
    pipe.setOutletPressure(outletPressure, "bara");
    pipe.configureSevereSlugging(upstreamGasVolume);
    pipe.setAccumulateSevereSluggingHistory(true);
  }

  @Override
  public void run(TwoFluidPipe pipe, long requestStart) {
    screening = pipe.evaluateSevereSluggingSystem();
    feedRate = pipe.getInletStream().getFlowRate("kg/sec");
    initialStoredGas = storedGas(pipe);
    addProfile(pipe);
    for (int sample = 1; sample <= samples && stopReason == null; sample++) {
      double start = (sample - 1) * sampleInterval;
      double end = Math.min(duration, sample * sampleInterval);
      advance(pipe, start, end, requestStart);
      addSample(pipe);
      if (samplesPerProfile > 0 && sample % samplesPerProfile == 0 || sample == samples || stopReason != null) {
        addProfile(pipe);
      }
    }
    analyze(pipe);
  }

  /**
   * Runs one sample interval in equal calls, and stops at a solver failure or at the time limit.
   *
   * @param pipe pipe to advance
   * @param start start of the interval in seconds
   * @param end end of the interval in seconds
   * @param requestStart start of the request in epoch milliseconds
   */
  private void advance(TwoFluidPipe pipe, double start, double end, long requestStart) {
    double callTime = (end - start) / callsPerSample;
    for (int call = 0; call < callsPerSample && stopReason == null; call++) {
      double callStart = start + call * callTime;
      TwoFluidMassBalanceReport previous = pipe.getLastMassBalanceReport();
      try {
        pipe.runTransient(callTime, UUID.randomUUID());
      } catch (IllegalStateException | IllegalArgumentException | ArithmeticException error) {
        stopReason = "The solver stopped: " + error.getMessage();
      }
      TwoFluidMassBalanceReport balance = pipe.getLastMassBalanceReport();
      // A call can stop halfway. Its report then covers the solver steps that the pipe has kept.
      if (balance != null && balance != previous) {
        record(balance);
        reachedTime = callStart + balance.getElapsedTimeSeconds();
      }
      if (stopReason == null && invalidState == null && !pipe.isSimulationValid()) {
        invalidState = String.format(Locale.ROOT, "First at %s s: %s", PipelineRateChange.text(reachedTime),
            String.join("; ", pipe.getSimulationValidationErrors()));
      }
      boolean finished = end >= duration && call == callsPerSample - 1;
      if (stopReason == null && !finished && System.currentTimeMillis() - requestStart > 1000.0 * wallClockLimit) {
        stopReason = String.format(Locale.ROOT, "The calculation time reached %s of %s s", label(WALL_CLOCK_LIMIT),
            PipelineRateChange.text(wallClockLimit));
      }
    }
  }

  /**
   * Adds an accepted mass balance to the totals.
   *
   * @param balance balance of one solver call
   */
  private void record(TwoFluidMassBalanceReport balance) {
    boolean first = acceptedSubsteps == 0;
    acceptedSubsteps += balance.getAcceptedSubsteps();
    rejectedSubsteps += balance.getRejectedAttempts();
    for (int i = 0; i < PHASES.length; i++) {
      if (first) {
        initialMass[i] = balance.getInitialMassKg(PHASES[i]);
      }
      finalMass[i] = balance.getFinalMassKg(PHASES[i]);
      inletMass[i] += balance.getInletMassKg(PHASES[i]);
      outletMass[i] += balance.getOutletMassKg(PHASES[i]);
      outletSinceSample[i] += balance.getOutletMassKg(PHASES[i]);
    }
  }

  /**
   * Calculates the gas mass in the space upstream of the pipe, which has the pressure of the first section.
   *
   * @param pipe pipe at the current time
   * @return mass in kg
   */
  private double storedGas(TwoFluidPipe pipe) {
    return upstreamGasVolume == 0.0 ? 0.0 : upstreamGasVolume * pipe.getSectionSnapshots()[0].getGasDensity();
  }

  /**
   * Adds the mean outlet flows since the previous sample and the state at the sample time.
   *
   * @param pipe pipe at the sample time
   */
  private void addSample(TwoFluidPipe pipe) {
    double elapsed = reachedTime - sampleStart;
    if (!(elapsed > 0.0)) {
      return;
    }
    append(TIME, reachedTime);
    append("inletPressure_bara", pipe.getInletPressure());
    append("outletGasMassFlow_kg_h", outletSinceSample[0] / elapsed * SECONDS_PER_HOUR);
    append("outletOilMassFlow_kg_h", outletSinceSample[1] / elapsed * SECONDS_PER_HOUR);
    append("outletWaterMassFlow_kg_h", outletSinceSample[2] / elapsed * SECONDS_PER_HOUR);
    append("liquidInventory_kg", pipe.getLiquidInventory("kg"));
    Arrays.fill(outletSinceSample, 0.0);
    sampleStart = reachedTime;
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
    PipelineRateChange.addRounded(series.getAsJsonArray(name), value);
  }

  /**
   * Stores liquid holdup and pressure along the line, when profiles are asked for.
   *
   * @param pipe pipe at the current time
   */
  private void addProfile(TwoFluidPipe pipe) {
    if (samplesPerProfile == 0) {
      return;
    }
    JsonObject profile = new JsonObject();
    profile.addProperty(TIME, reachedTime);
    profile.add("liquidHoldup", PipelineRateChange.rounded(pipe.getLiquidHoldupProfile(), 1.0));
    profile.add("pressure_bara", PipelineRateChange.rounded(pipe.getPressureProfile(), 1.0 / PASCAL_PER_BAR));
    profiles.add(profile);
  }

  /**
   * Calculates the cycle statistics of the part after the warm-up. A run that stopped too early has none.
   *
   * @param pipe pipe at the end of the run
   */
  private void analyze(TwoFluidPipe pipe) {
    if (!(reachedTime > warmUp)) {
      missingCycles = "The run ended before the warm-up was over";
      return;
    }
    try {
      cycles = pipe.analyzeSevereSlugging(warmUp);
    } catch (IllegalStateException | IllegalArgumentException error) {
      missingCycles = "There are no cycle statistics: " + error.getMessage();
    }
  }

  @Override
  public JsonObject results(TwoFluidPipe pipe, boolean fullDetail) {
    JsonObject results = new JsonObject();
    results.addProperty("completed", stopReason == null);
    results.addProperty("requestedDuration_s", duration);
    results.addProperty("reachedTime_s", reachedTime);
    if (stopReason != null) {
      results.addProperty("stopReason", stopReason);
    }
    results.addProperty(WARM_UP, warmUp);
    results.addProperty(GAS_VOLUME, upstreamGasVolume);
    results.addProperty(OUTLET_PRESSURE, outletPressure);
    results.add("screening", screeningResults());
    results.add("cycles", cycleResults(pipe));
    results.add("massBalance", massBalance(pipe));
    results.add("timeSeries", series);
    results.addProperty("timeSeriesBasis",
        "Outlet flows are means since the previous sample, negative for gas that returns. Pressure and inventory are "
            + "values at the sample time. The values in cycles come from every solver step and not from these samples.");
    if (samplesPerProfile > 0) {
      results.add("position_m", PipelineRateChange.rounded(pipe.getPositionProfile(), 1.0));
      results.add("profiles", profiles);
    }
    return results;
  }

  /**
   * Collects the screening of the steady state.
   *
   * @return screening metrics that apply
   */
  private JsonObject screeningResults() {
    JsonObject result = new JsonObject();
    if (screening == null) {
      return result;
    }
    result.addProperty("status", screening.getStatus().name());
    result.addProperty("applicable", screening.isApplicable());
    if (screening.getStatus() == Status.NOT_VALIDATED_THREE_PHASE) {
      result.addProperty("threePhaseBound", screening.getThreePhaseBound().name());
    }
    add(result, "pressureMargin_bar", screening.getPressureMarginPa() / PASCAL_PER_BAR);
    add(result, "criticalOutletPressure_bara", screening.getCriticalTopPressurePa() / PASCAL_PER_BAR);
    add(result, "pressureBuildUpRatio", screening.getPressureBuildUpRatio());
    add(result, "firstLimbPressureBuildUpRatio", screening.getFirstLimbPressureBuildUpRatio());
    add(result, "riserFillingTime_s", screening.getRiserFillingTimeSeconds());
    result.addProperty("risingLimbs", screening.getRisingLimbCount());
    add(result, "netRiserHeight_m", screening.getNetRiserHeightM());
    result.addProperty("basis",
        "Quick check of the steady start. It does not decide if the line cycles; cycles does. A build-up ratio below 1 "
            + "means that the liquid head can grow faster than the gas pressure.");
    return result;
  }

  /**
   * Collects the cycle statistics.
   *
   * @param pipe pipe at the end of the run
   * @return statistics, or the reason why there are none
   */
  private JsonObject cycleResults(TwoFluidPipe pipe) {
    JsonObject result = new JsonObject();
    if (cycles == null) {
      result.addProperty("notAvailable", missingCycles);
      return result;
    }
    LimitCycleMetrics pressure = cycles.inletPressure();
    result.addProperty("repeatedUnloading", isRepeated());
    result.addProperty("repeatedUnloadingBasis", "At least " + REPEATED_CYCLES + " complete pressure cycles and "
        + REPEATED_CYCLES
        + " blowouts after the warm-up. A blowout is a rise of the outlet liquid from at most 75 % to at least 125 % "
        + "of the liquid feed. Without a blowout there is no period, because small pressure waves are not slugs.");
    boolean unloads = cycles.liquidBlowouts() > 0;
    add(result, "period_s", unloads ? pressure.getPeriodSeconds() : Double.NaN);
    result.addProperty("completedCycles", pressure.getCompletedCycleCount());
    result.addProperty("liquidBlowouts", cycles.liquidBlowouts());
    add(result, "medianPeakToPeakInletPressure_bar", pressure.getMedianCyclePeakToPeak() / PASCAL_PER_BAR);
    add(result, "swingToRiserHead", pressure.getMedianCyclePeakToPeak() / riserHead(pipe));
    result.addProperty("swingToRiserHeadBasis",
        "Median peak-to-peak inlet pressure over the head of a riser full of liquid, from the lowest point to the outlet. "
            + "Severe slugging fills a large part of the riser. A small value means short slugs or small waves.");
    add(result, "inletPressureP10_bara", pressure.getP10() / PASCAL_PER_BAR);
    add(result, "inletPressureMedian_bara", pressure.getMedian() / PASCAL_PER_BAR);
    add(result, "inletPressureP90_bara", pressure.getP90() / PASCAL_PER_BAR);
    add(result, "relativePeriodSpread", unloads ? pressure.getRelativeCyclePeriodSpread() : Double.NaN);
    add(result, "relativeSwingSpread", unloads ? pressure.getRelativeCycleAmplitudeSpread() : Double.NaN);
    add(result, "minimumOutletLiquid_kg_h", cycles.minimumLiquidRateKgPerS() * SECONDS_PER_HOUR);
    add(result, "maximumOutletLiquid_kg_h", cycles.maximumLiquidRateKgPerS() * SECONDS_PER_HOUR);
    result.add("peakOutletLiquidAverages", peakLiquidAverages(pipe));
    result.addProperty("peakOutletLiquidAveragesBasis",
        "Highest outlet liquid rate averaged over window_s. maximumOutletLiquid_kg_h is the rate of one solver step; it "
            + "grows with a finer mesh and is not a sizing value. Use a window that fits the response of the equipment, "
            + "and check that its value does not change with the mesh.");
    add(result, "peakLiquidSurge_kg", cycles.peakLiquidSurgeKg());
    result.addProperty("peakLiquidSurgeBasis",
        "Largest liquid mass in a receiver that starts empty and drains at the liquid feed rate");
    result.addProperty("windowStart_s", pressure.getWindowStartSeconds());
    result.addProperty("windowEnd_s", pressure.getWindowEndSeconds());
    result.addProperty("meshCheck", MESH_CHECK);
    return result;
  }

  /**
   * Collects the highest outlet liquid rates over the standard averaging times.
   *
   * @param pipe pipe at the end of the run
   * @return one entry for each averaging time that fits in the history after the warm-up
   */
  private JsonArray peakLiquidAverages(TwoFluidPipe pipe) {
    JsonArray averages = new JsonArray();
    for (double window : PEAK_WINDOWS_S) {
      if (window > reachedTime - warmUp) {
        break;
      }
      JsonObject average = new JsonObject();
      average.addProperty("window_s", window);
      add(average, "massFlow_kg_h", pipe.getSevereSluggingPeakLiquidRate(warmUp, window) * SECONDS_PER_HOUR);
      averages.add(average);
    }
    return averages;
  }

  /**
   * Calculates the head of liquid from the lowest point of the line to its outlet.
   *
   * @param pipe pipe at the end of the run
   * @return head in Pa, or NaN for a line without a rise to the outlet
   */
  private static double riserHead(TwoFluidPipe pipe) {
    double[] faces = pipe.getCellFaceElevationProfile();
    double[] elevations = faces == null || faces.length == 0 ? pipe.getElevationProfile() : faces;
    if (elevations == null) {
      return Double.NaN;
    }
    double height = elevations[elevations.length - 1] - Arrays.stream(elevations).min().getAsDouble();
    double density = pipe.getLiquidInventory("kg") / pipe.getLiquidInventory("m3");
    return height > 0.0 ? density * GRAVITY * height : Double.NaN;
  }

  /**
   * Checks for a cycle that repeats. Small pressure waves can also cross the median, so blowouts are needed too.
   *
   * @return true for repeated pressure cycles with repeated blowouts
   */
  private boolean isRepeated() {
    return cycles.inletPressure().getCompletedCycleCount() >= REPEATED_CYCLES
        && cycles.liquidBlowouts() >= REPEATED_CYCLES;
  }

  /**
   * Collects the mass balance of the whole run.
   *
   * @param pipe pipe at the end of the run
   * @return masses and residuals
   */
  private JsonObject massBalance(TwoFluidPipe pipe) {
    JsonObject result = new JsonObject();
    for (int i = 0; i < PHASES.length; i++) {
      JsonObject phase = new JsonObject();
      phase.addProperty("initial_kg", initialMass[i]);
      phase.addProperty("final_kg", finalMass[i]);
      phase.addProperty("inlet_kg", inletMass[i]);
      phase.addProperty("outlet_kg", outletMass[i]);
      phase.addProperty("residual_kg", phaseResidual(i));
      result.add(PHASES[i].name().toLowerCase(Locale.ROOT), phase);
    }
    result.addProperty("feed_kg", feedRate * reachedTime);
    result.addProperty("upstreamGasChange_kg", storedGas(pipe) - initialStoredGas);
    result.addProperty("feedResidual_kg", feedResidual(pipe));
    result.addProperty("largestRelativeResidual", relativeResidual(pipe));
    result.addProperty("acceptedSubsteps", acceptedSubsteps);
    result.addProperty("rejectedSubsteps", rejectedSubsteps);
    result.addProperty("basis", "Inlet and outlet are flows over the ends of the pipe. Gas can also be stored in the "
        + "upstream gas space, so the gas inlet differs from the gas feed.");
    return result;
  }

  /**
   * Compares the change of a phase in the line with its flows over the ends.
   *
   * @param i number of the phase
   * @return mass that is not explained in kg
   */
  private double phaseResidual(int i) {
    return finalMass[i] - initialMass[i] - inletMass[i] + outletMass[i];
  }

  /**
   * Compares the total feed with the outflow and the change of the stored mass, in the line and upstream of it.
   *
   * @param pipe pipe at the end of the run
   * @return mass that is not explained in kg
   */
  private double feedResidual(TwoFluidPipe pipe) {
    double explained = storedGas(pipe) - initialStoredGas;
    for (int i = 0; i < PHASES.length; i++) {
      explained += finalMass[i] - initialMass[i] + outletMass[i];
    }
    return explained - feedRate * reachedTime;
  }

  /**
   * Scales the largest residual with the larger of the start inventory and the feed.
   *
   * @param pipe pipe at the end of the run
   * @return relative residual
   */
  private double relativeResidual(TwoFluidPipe pipe) {
    double largest = Math.abs(feedResidual(pipe));
    double inventory = 0.0;
    for (int i = 0; i < PHASES.length; i++) {
      largest = Math.max(largest, Math.abs(phaseResidual(i)));
      inventory += initialMass[i];
    }
    double scale = Math.max(inventory, feedRate * reachedTime);
    return scale > 0.0 ? largest / scale : 0.0;
  }

  @Override
  public List<String> failures(TwoFluidPipe pipe) {
    List<String> failures = new ArrayList<String>();
    if (stopReason != null) {
      failures
          .add(String.format(Locale.ROOT, "The run stopped at %s of %s s. The results cover the part before that. %s",
              PipelineRateChange.text(reachedTime), PipelineRateChange.text(duration), stopReason));
    }
    if (invalidState != null) {
      failures.add("The state of the line failed the checks of the solver. " + invalidState);
    }
    if (!(relativeResidual(pipe) <= MASS_RESIDUAL_FAILURE)) {
      failures.add(massMessage(pipe));
    }
    return failures;
  }

  @Override
  public List<String> warnings(TwoFluidPipe pipe) {
    List<String> warnings = new ArrayList<String>();
    double residual = relativeResidual(pipe);
    if (residual > MASS_RESIDUAL_WARNING && residual <= MASS_RESIDUAL_FAILURE) {
      warnings.add(massMessage(pipe));
    }
    if (cycles == null) {
      warnings.add(missingCycles);
    } else if (cycles.liquidBlowouts() > 0 && !isRepeated()) {
      warnings.add(String.format(Locale.ROOT,
          "Only %d complete cycles and %d blowouts are in the %s s after the warm-up, so it is not known if the cycle "
              + "repeats. Use a longer %s",
          cycles.inletPressure().getCompletedCycleCount(), cycles.liquidBlowouts(),
          PipelineRateChange.text(reachedTime - warmUp), label(DURATION)));
    }
    addPhaseSplitWarning(pipe, warnings);
    return warnings;
  }

  /**
   * Warns when the fixed phase split does not fit the pressure in the line. The run keeps the gas and liquid of the
   * feed, so a feed pressure far from the line pressure gives the wrong amount of gas.
   *
   * @param pipe pipe at the end of the run
   * @param warnings list to add to
   */
  private void addPhaseSplitWarning(TwoFluidPipe pipe, List<String> warnings) {
    double linePressure = cycles == null ? pipe.getInletPressure()
        : cycles.inletPressure().getMedian() / PASCAL_PER_BAR;
    SystemInterface feed = pipe.getInletStream().getFluid();
    SystemInterface atLine = feed.clone();
    atLine.setPressure(linePressure, "bara");
    try {
      new ThermodynamicOperations(atLine).TPflash();
    } catch (RuntimeException error) {
      warnings.add("The phase split at the line pressure of " + PipelineRateChange.text(linePressure)
          + " bara could not be checked: " + error.getMessage());
      return;
    }
    atLine.initProperties();
    double used = gasMassFraction(feed);
    double expected = gasMassFraction(atLine);
    if (Math.abs(expected - used) > PHASE_SPLIT_WARNING * used) {
      warnings.add(String.format(Locale.ROOT,
          "The run keeps the phase split of the feed at %s bara, with %.3g %% gas by mass. At the median inlet pressure of "
              + "%s bara it is %.3g %%. Give a feed pressure close to that",
          PipelineRateChange.text(feed.getPressure("bara")), 100.0 * used, PipelineRateChange.text(linePressure),
          100.0 * expected));
    }
  }

  /**
   * Gets the gas mass fraction.
   *
   * @param fluid flashed fluid
   * @return gas mass over total mass
   */
  private static double gasMassFraction(SystemInterface fluid) {
    return fluid.hasPhaseType("gas") ? fluid.getPhase("gas").getMass() / fluid.getMass("kg") : 0.0;
  }

  /**
   * Describes the mass residual.
   *
   * @param pipe pipe at the end of the run
   * @return message
   */
  private String massMessage(TwoFluidPipe pipe) {
    return String.format(Locale.ROOT, "The mass balance of the run is open by %.2g of the throughput",
        relativeResidual(pipe));
  }

  /** {@inheritDoc} The outlet at the end is one moment of a cycle, so it must not feed a next calculation. */
  @Override
  public boolean hasRepresentativeOutlet() {
    return false;
  }

  @Override
  public void describe(ResultProvenance provenance) {
    provenance.setCalculationType("severe slugging of a flowline and riser (staggered two-fluid model)");
    provenance.addAssumption("Constant feed rate and outlet pressure, no heat transfer, and the phase split of the "
        + "feed. Liquid does not return from the separator.");
    provenance.addLimitation(MESH_CHECK);
    provenance.addLimitation("The model was compared with three cycles measured on a 15 m laboratory riser near "
        + "atmospheric pressure, with a fitted upstream gas volume. It is not qualified for field scale or for gas, oil "
        + "and water together.");
  }

  /**
   * Adds a number. One that does not apply becomes null, which the reply leaves out. Adding zero turns -0.0 into 0.0.
   *
   * @param object object to extend
   * @param name field name
   * @param value value to add
   */
  private static void add(JsonObject object, String name, double value) {
    object.addProperty(name, Double.isFinite(value) ? Double.valueOf(value + 0.0) : null);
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
   * Converts the profile interval to a number of samples.
   *
   * @param interval profile interval in seconds
   * @return number of samples, at least one
   */
  private int samplesIn(double interval) {
    double ratio = interval / sampleInterval;
    long count = Math.round(ratio);
    require(count >= 1 && Math.abs(ratio - count) <= RATIO_TOLERANCE * count, PROFILE_INTERVAL,
        "must be a multiple of " + SAMPLE_INTERVAL);
    return (int) Math.min(count, samples);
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
