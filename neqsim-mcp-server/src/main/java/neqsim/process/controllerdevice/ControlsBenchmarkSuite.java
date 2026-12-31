package neqsim.process.controllerdevice;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import neqsim.process.controllerdevice.ControllerDeviceInterface.ControllerMode;
import neqsim.process.controllerdevice.structure.CascadeControllerStructure;
import neqsim.process.controllerdevice.structure.MinimumSpeedRecycleControllerStructure;
import neqsim.process.controllerdevice.structure.SplitRangeControllerStructure;
import neqsim.process.measurementdevice.MeasurementDeviceBaseClass;
import neqsim.process.util.scenario.AntiSurgeDynamicBenchmark;
import neqsim.util.agentic.AgentBenchmarkSuite;
import neqsim.util.agentic.AgentBenchmarkSuite.BenchmarkReport;

/**
 * Deterministic, CI-run qualification suite for canonical NeqSim control structures.
 *
 * <p>
 * The suite exercises six loops requested by the dynamics roadmap: integrating level control, pressure disturbance
 * rejection, cascade temperature control, sequential split-range capacity control, anti-surge recycle, and coordinated
 * compressor minimum-speed/recycle control. Every case records the same time, process-value, set-point and output
 * vectors and evaluates them through {@link ControllerPerformanceMetrics}.
 * </p>
 *
 * <p>
 * The transparent plant models are deliberately small. Self-regulating cases use {@code tau * dy/dt = target - y}; the
 * level case uses an inventory balance {@code capacity * dy/dt = inflow - outflow}. They qualify NeqSim controller
 * execution and metric reporting, not a field tuning, vendor compressor model, safety instrumented function, or
 * commissioning study.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ControlsBenchmarkSuite {
  /** Fixed integration timestep used by the canonical benchmark cases, in seconds. */
  private static final double TIME_STEP_SECONDS = 1.0;

  /**
   * Creates no instances because all benchmark operations are static.
   */
  private ControlsBenchmarkSuite() {
  }

  /** Type of challenge applied to a benchmark case. */
  public enum ChallengeType {
    /** The controlled set point changes during the run. */
    SET_POINT,
    /** An external process disturbance changes during the run. */
    DISTURBANCE,
    /** Both set point and disturbance changes are applied. */
    SET_POINT_AND_DISTURBANCE,
    /** Machinery protection is compared with a disabled-controller reference. */
    PROTECTION
  }

  /** Immutable result for one canonical control case. */
  public static final class CaseResult implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;

    /** Stable benchmark problem identifier. */
    private final String id;
    /** Human-readable control-loop name. */
    private final String name;
    /** Challenge applied during the case. */
    private final ChallengeType challengeType;
    /** Simulation time trace, in seconds. */
    private final double[] timeSeconds;
    /** Process-value trace. */
    private final double[] processValue;
    /** Set-point trace. */
    private final double[] setPoint;
    /** Controller or coordinated demand output trace, in percent. */
    private final double[] controllerOutput;
    /** Standard controller performance metrics. */
    private final ControllerPerformanceMetrics metrics;
    /** Final absolute control error relative to the final set point, in percent. */
    private final double finalRelativeErrorPercent;
    /** Largest positive process-value excursion above the set point, in percent. */
    private final double overshootPercent;
    /** Minimum process value in the trace. */
    private final double minimumProcessValue;
    /** Maximum process value in the trace. */
    private final double maximumProcessValue;
    /** Non-negative metric submitted to the agent benchmark suite. */
    private final double agentMetric;
    /** Whether all physical and numerical acceptance checks passed. */
    private final boolean passed;
    /** Concise evidence explaining the acceptance result. */
    private final String acceptanceDetail;

    /**
     * Creates an immutable result and derives its performance metrics from the traces.
     *
     * @param id stable benchmark problem identifier
     * @param name human-readable control-loop name
     * @param challengeType challenge applied during the case
     * @param timeSeconds simulation time samples, in seconds
     * @param processValue process-value samples
     * @param setPoint set-point samples
     * @param controllerOutput controller-output samples, in percent
     * @param agentMetric metric submitted to the agent benchmark suite
     * @param passed whether all acceptance checks passed
     * @param acceptanceDetail concise acceptance evidence
     */
    private CaseResult(String id, String name, ChallengeType challengeType, double[] timeSeconds, double[] processValue,
        double[] setPoint, double[] controllerOutput, double agentMetric, boolean passed, String acceptanceDetail) {
      this.id = id;
      this.name = name;
      this.challengeType = challengeType;
      this.timeSeconds = timeSeconds.clone();
      this.processValue = processValue.clone();
      this.setPoint = setPoint.clone();
      this.controllerOutput = controllerOutput.clone();
      this.metrics = ControllerPerformanceMetrics.fromArrays(timeSeconds, processValue, setPoint, controllerOutput);
      this.finalRelativeErrorPercent = relativeErrorPercent(processValue[processValue.length - 1],
          setPoint[setPoint.length - 1]);
      this.overshootPercent = calculateOvershootPercent(processValue, setPoint);
      this.minimumProcessValue = minimum(processValue);
      this.maximumProcessValue = maximum(processValue);
      this.agentMetric = agentMetric;
      this.passed = passed;
      this.acceptanceDetail = acceptanceDetail;
    }

    /**
     * Returns the stable benchmark problem identifier.
     *
     * @return benchmark problem identifier
     */
    public String getId() {
      return id;
    }

    /**
     * Returns the human-readable control-loop name.
     *
     * @return control-loop name
     */
    public String getName() {
      return name;
    }

    /**
     * Returns the challenge applied during the case.
     *
     * @return challenge type
     */
    public ChallengeType getChallengeType() {
      return challengeType;
    }

    /**
     * Returns a copy of the simulation-time trace.
     *
     * @return time samples in seconds
     */
    public double[] getTimeSeconds() {
      return timeSeconds.clone();
    }

    /**
     * Returns a copy of the process-value trace.
     *
     * @return process-value samples
     */
    public double[] getProcessValue() {
      return processValue.clone();
    }

    /**
     * Returns a copy of the set-point trace.
     *
     * @return set-point samples
     */
    public double[] getSetPoint() {
      return setPoint.clone();
    }

    /**
     * Returns a copy of the controller-output trace.
     *
     * @return controller or coordinated demand samples, in percent
     */
    public double[] getControllerOutput() {
      return controllerOutput.clone();
    }

    /**
     * Returns the calculated controller performance metrics.
     *
     * @return controller performance metrics
     */
    public ControllerPerformanceMetrics getMetrics() {
      return metrics;
    }

    /**
     * Returns the final absolute control error relative to the final set point.
     *
     * @return final relative error in percent
     */
    public double getFinalRelativeErrorPercent() {
      return finalRelativeErrorPercent;
    }

    /**
     * Returns the largest positive process-value excursion above the instantaneous set point.
     *
     * @return overshoot in percent
     */
    public double getOvershootPercent() {
      return overshootPercent;
    }

    /**
     * Returns the minimum process value in the trace.
     *
     * @return minimum process value
     */
    public double getMinimumProcessValue() {
      return minimumProcessValue;
    }

    /**
     * Returns the maximum process value in the trace.
     *
     * @return maximum process value
     */
    public double getMaximumProcessValue() {
      return maximumProcessValue;
    }

    /**
     * Returns the metric submitted to the agent benchmark suite.
     *
     * @return non-negative agent benchmark metric
     */
    public double getAgentMetric() {
      return agentMetric;
    }

    /**
     * Returns whether the case passed all physical and numerical acceptance checks.
     *
     * @return {@code true} when the case passed
     */
    public boolean isPassed() {
      return passed;
    }

    /**
     * Returns the concise evidence supporting the acceptance result.
     *
     * @return acceptance details
     */
    public String getAcceptanceDetail() {
      return acceptanceDetail;
    }
  }

  /** Aggregate immutable report for all canonical cases. */
  public static final class Report implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;

    /** Canonical case results in execution order. */
    private final List<CaseResult> cases;
    /** Report from the common agent benchmark infrastructure. */
    private final BenchmarkReport agentBenchmarkReport;

    /**
     * Creates the aggregate report.
     *
     * @param cases canonical case results
     * @param agentBenchmarkReport common agent benchmark report
     */
    private Report(List<CaseResult> cases, BenchmarkReport agentBenchmarkReport) {
      this.cases = new ArrayList<CaseResult>(cases);
      this.agentBenchmarkReport = agentBenchmarkReport;
    }

    /**
     * Returns the canonical case results in execution order.
     *
     * @return unmodifiable list of case results
     */
    public List<CaseResult> getCases() {
      return Collections.unmodifiableList(cases);
    }

    /**
     * Finds a case result by its identifier.
     *
     * @param id benchmark problem identifier
     * @return matching case result, or {@code null} when absent
     */
    public CaseResult getCase(String id) {
      for (CaseResult result : cases) {
        if (result.getId().equals(id)) {
          return result;
        }
      }
      return null;
    }

    /**
     * Returns the report from the common agent benchmark infrastructure.
     *
     * @return common agent benchmark report
     */
    public BenchmarkReport getAgentBenchmarkReport() {
      return agentBenchmarkReport;
    }

    /**
     * Returns whether every case and agent benchmark comparison passed.
     *
     * @return {@code true} when the full suite passed
     */
    public boolean isPassed() {
      for (CaseResult result : cases) {
        if (!result.isPassed()) {
          return false;
        }
      }
      return agentBenchmarkReport.getFailed() == 0 && agentBenchmarkReport.getNotAttempted() == 0;
    }
  }

  /**
   * Runs all six canonical cases and submits their acceptance metrics to the common agent benchmark suite.
   *
   * @return immutable controls benchmark report
   */
  public static Report runCanonicalSuite() {
    List<CaseResult> results = new ArrayList<CaseResult>();
    results.add(runLevelCase());
    results.add(runPressureCase());
    results.add(runCascadeTemperatureCase());
    results.add(runSplitRangeCase());
    results.add(runAntiSurgeCase());
    results.add(runSpeedRecycleCoordinationCase());

    AgentBenchmarkSuite agentSuite = AgentBenchmarkSuite.createControlsSuite();
    for (CaseResult result : results) {
      agentSuite.addResult(result.getId(), result.getAgentMetric());
      agentSuite.addConvergenceResult(result.getId(), result.isPassed());
    }
    return new Report(results, agentSuite.evaluate());
  }

  /**
   * Runs the integrating separator-level set-point and inflow-disturbance case.
   *
   * @return result of the level-control case
   */
  private static CaseResult runLevelCase() {
    int steps = 240;
    Trace trace = new Trace(steps);
    MutableMeasurement measurement = new MutableMeasurement("LT-100", 50.0);
    ControllerDeviceBaseClass controller = createController("LIC-100", measurement, 50.0, 50.0, 10.0, 0.0, false);
    double level = 50.0;
    double inflow = 50.0;
    trace.record(0, 0.0, level, 50.0, controller.getResponse());
    for (int step = 1; step <= steps; step++) {
      double time = step * TIME_STEP_SECONDS;
      if (time >= 30.0) {
        controller.setControllerSetPoint(55.0, "percent");
      }
      if (time >= 130.0) {
        inflow = 55.0;
      }
      measurement.setValue(level);
      controller.runTransient(controller.getResponse(), TIME_STEP_SECONDS, UUID.randomUUID());
      double outflow = controller.getResponse();
      level += TIME_STEP_SECONDS * (inflow - outflow) / 25.0;
      trace.record(step, time, level, controller.getControllerSetPoint(), outflow);
    }
    double finalError = relativeErrorPercent(level, controller.getControllerSetPoint());
    boolean passed = finalError <= 1.0 && minimum(trace.processValue) >= 0.0
        && maximum(trace.controllerOutput) <= 100.0;
    return trace.result("control_level_setpoint", "Integrating separator level",
        ChallengeType.SET_POINT_AND_DISTURBANCE, finalError, passed,
        "final relative error <= 1%; non-negative level and bounded valve output");
  }

  /**
   * Runs the pressure-control case with positive and negative load disturbances.
   *
   * @return result of the pressure-control case
   */
  private static CaseResult runPressureCase() {
    int steps = 220;
    Trace trace = new Trace(steps);
    MutableMeasurement measurement = new MutableMeasurement("PT-200", 50.0);
    ControllerDeviceBaseClass controller = createController("PIC-200", measurement, 50.0, 50.0, 8.0, 0.0, true);
    double pressure = 50.0;
    double load = 0.0;
    trace.record(0, 0.0, pressure, 50.0, controller.getResponse());
    for (int step = 1; step <= steps; step++) {
      double time = step * TIME_STEP_SECONDS;
      if (time >= 50.0 && time < 140.0) {
        load = 10.0;
      } else if (time >= 140.0) {
        load = -5.0;
      }
      measurement.setValue(pressure);
      controller.runTransient(controller.getResponse(), TIME_STEP_SECONDS, UUID.randomUUID());
      double valve = controller.getResponse();
      pressure += TIME_STEP_SECONDS / 15.0 * (valve + load - pressure);
      trace.record(step, time, pressure, controller.getControllerSetPoint(), valve);
    }
    double finalError = relativeErrorPercent(pressure, controller.getControllerSetPoint());
    boolean passed = finalError <= 1.5 && maximum(trace.controllerOutput) <= 100.0
        && minimum(trace.controllerOutput) >= 0.0;
    return trace.result("control_pressure_disturbance", "Pressure disturbance rejection", ChallengeType.DISTURBANCE,
        finalError, passed,
        "final relative error <= 1.5%; bounded valve output after positive and negative load steps");
  }

  /**
   * Runs the cascade temperature-control and utility-flow case.
   *
   * @return result of the cascade-control case
   */
  private static CaseResult runCascadeTemperatureCase() {
    int steps = 260;
    Trace trace = new Trace(steps);
    MutableMeasurement temperatureMeasurement = new MutableMeasurement("TT-300", 50.0);
    MutableMeasurement flowMeasurement = new MutableMeasurement("FT-301", 50.0);
    ControllerDeviceBaseClass primary = createController("TIC-300", temperatureMeasurement, 50.0, 50.0, 8.0, 0.0, true);
    ControllerDeviceBaseClass secondary = createController("FIC-301", flowMeasurement, 50.0, 50.0, 2.0, 0.0, true);
    CascadeControllerStructure cascade = new CascadeControllerStructure(primary, secondary);
    double utilityFlow = 50.0;
    double temperature = 50.0;
    double disturbance = 0.0;
    trace.record(0, 0.0, temperature, 50.0, secondary.getResponse());
    for (int step = 1; step <= steps; step++) {
      double time = step * TIME_STEP_SECONDS;
      if (time >= 30.0) {
        primary.setControllerSetPoint(52.0, "percent");
      }
      if (time >= 150.0) {
        disturbance = -2.0;
      }
      temperatureMeasurement.setValue(temperature);
      flowMeasurement.setValue(utilityFlow);
      cascade.runTransient(TIME_STEP_SECONDS);
      double valve = cascade.getOutput();
      utilityFlow += TIME_STEP_SECONDS / 5.0 * (valve - utilityFlow);
      temperature += TIME_STEP_SECONDS / 35.0 * (utilityFlow + disturbance - temperature);
      trace.record(step, time, temperature, primary.getControllerSetPoint(), valve);
    }
    double finalError = relativeErrorPercent(temperature, primary.getControllerSetPoint());
    boolean passed = finalError <= 2.0 && maximum(trace.controllerOutput) <= 100.0
        && minimum(trace.controllerOutput) >= 0.0;
    return trace.result("control_cascade_temperature", "Cascade temperature and utility flow",
        ChallengeType.SET_POINT_AND_DISTURBANCE, finalError, passed,
        "final relative error <= 2%; inner-loop valve remains bounded");
  }

  /**
   * Runs the sequential split-range capacity-control case.
   *
   * @return result of the split-range case
   */
  private static CaseResult runSplitRangeCase() {
    int steps = 240;
    Trace trace = new Trace(steps);
    MutableMeasurement measurement = new MutableMeasurement("PT-400", 50.0);
    ControllerDeviceBaseClass controller = createController("PIC-400", measurement, 50.0, 50.0, 20.0, 0.0, true);
    SplitRangeControllerStructure splitRange = new SplitRangeControllerStructure(controller, 2);
    double processValue = 50.0;
    double disturbance = 0.0;
    boolean secondElementOpened = false;
    trace.record(0, 0.0, processValue, 50.0, controller.getResponse());
    for (int step = 1; step <= steps; step++) {
      double time = step * TIME_STEP_SECONDS;
      if (time >= 40.0 && time < 150.0) {
        disturbance = -20.0;
      }
      if (time >= 150.0) {
        disturbance = -10.0;
      }
      measurement.setValue(processValue);
      splitRange.runTransient(TIME_STEP_SECONDS);
      double firstElement = splitRange.getOutput(0);
      double secondElement = splitRange.getOutput(1);
      secondElementOpened |= secondElement > 1.0;
      double capacity = 0.5 * firstElement + 0.5 * secondElement;
      processValue += TIME_STEP_SECONDS / 20.0 * (capacity + disturbance - processValue);
      trace.record(step, time, processValue, controller.getControllerSetPoint(), splitRange.getOutput());
    }
    double finalError = relativeErrorPercent(processValue, controller.getControllerSetPoint());
    boolean passed = finalError <= 2.0 && secondElementOpened && maximum(trace.controllerOutput) <= 100.0;
    return trace.result("control_split_range", "Sequential split-range capacity", ChallengeType.DISTURBANCE, finalError,
        passed, "final relative error <= 2%; second final element is exercised");
  }

  /**
   * Runs the anti-surge recycle case and compares it with an open-loop reference.
   *
   * @return result of the anti-surge case
   */
  private static CaseResult runAntiSurgeCase() {
    AntiSurgeDynamicBenchmark closedLoop = new AntiSurgeDynamicBenchmark();
    closedLoop.run(true);
    AntiSurgeDynamicBenchmark openLoop = new AntiSurgeDynamicBenchmark();
    openLoop.run(false);
    double[] margin = closedLoop.getSurgeMarginTrace();
    double[] valve = closedLoop.getValveOpeningTrace();
    double[] time = new double[margin.length];
    double[] setPoint = new double[margin.length];
    for (int i = 0; i < margin.length; i++) {
      time[i] = i * TIME_STEP_SECONDS;
      setPoint[i] = 0.10;
    }
    double marginShortfallPercent = Math.max(0.0, 0.01 - closedLoop.getMinimumSurgeMargin()) * 100.0;
    boolean passed = closedLoop.isSurgeAvoided() && openLoop.getMinimumSurgeMargin() < 0.0
        && closedLoop.getMaximumValveOpening() > 5.0;
    return new CaseResult("control_anti_surge", "Anti-surge recycle protection", ChallengeType.PROTECTION, time, margin,
        setPoint, valve, marginShortfallPercent, passed,
        "closed loop keeps positive margin while the controller-disabled reference crosses surge");
  }

  /**
   * Runs compressor speed and recycle coordination at minimum speed.
   *
   * @return result of the speed-recycle coordination case
   */
  private static CaseResult runSpeedRecycleCoordinationCase() {
    int steps = 360;
    Trace trace = new Trace(steps);
    double initialPressure = 81.25;
    MutableMeasurement pressureMeasurement = new MutableMeasurement("PT-500", initialPressure);
    ControllerDeviceBaseClass pressureController = createController("PIC-500", pressureMeasurement, initialPressure,
        75.0, 6.0, 0.0, true);
    MutableMeasurement protectionMeasurement = new MutableMeasurement("PROTECTION", 0.0);
    ControllerDeviceBaseClass antiSurge = createManualController("ASC-500", protectionMeasurement, 0.0);
    ControllerDeviceBaseClass suctionPressure = createManualController("PSL-500", protectionMeasurement, 0.0);
    MinimumSpeedRecycleControllerStructure coordination = new MinimumSpeedRecycleControllerStructure(pressureController,
        antiSurge, suctionPressure, 60.0, 100.0, 70.0, 100.0);
    double pressure = initialPressure;
    double disturbance = 0.0;
    boolean recycleRangeEntered = false;
    boolean speedRangeEntered = false;
    boolean protectionSelected = false;
    trace.record(0, 0.0, pressure, initialPressure, pressureController.getResponse());
    for (int step = 1; step <= steps; step++) {
      double time = step * TIME_STEP_SECONDS;
      if (time >= 50.0 && time < 140.0) {
        disturbance = -12.0;
      } else if (time >= 140.0) {
        disturbance = 18.0;
      }
      if (time >= 210.0) {
        antiSurge.setManualOutput(35.0);
      }
      pressureMeasurement.setValue(pressure);
      coordination.runTransient(TIME_STEP_SECONDS);
      recycleRangeEntered |= coordination.isRecycleControlActive();
      speedRangeEntered |= coordination.getSpeedOutput() > 70.5;
      protectionSelected |= time >= 210.0 && coordination.getOutput() >= 35.0;
      double processTarget = coordination.getSpeedOutput() - 0.45 * coordination.getOutput() + disturbance;
      pressure += TIME_STEP_SECONDS / 20.0 * (processTarget - pressure);
      trace.record(step, time, pressure, pressureController.getControllerSetPoint(), pressureController.getResponse());
    }
    double finalError = relativeErrorPercent(pressure, pressureController.getControllerSetPoint());
    boolean passed = finalError <= 2.0 && recycleRangeEntered && speedRangeEntered && protectionSelected;
    return trace.result("control_speed_recycle_coordination", "Compressor minimum-speed and recycle coordination",
        ChallengeType.DISTURBANCE, finalError, passed,
        "final relative error <= 2%; speed, pressure-recycle and independent protection ranges are selected");
  }

  /**
   * Creates and initializes an automatic PID controller for a benchmark case.
   *
   * @param name controller name
   * @param measurement measurement device supplying process value
   * @param setPoint initial controller set point
   * @param initialOutput initial manual output
   * @param proportionalGain proportional gain
   * @param integralTime integral time
   * @param reverseActing whether the controller is reverse acting
   * @return initialized automatic controller
   */
  private static ControllerDeviceBaseClass createController(String name, MutableMeasurement measurement,
      double setPoint, double initialOutput, double proportionalGain, double integralTime, boolean reverseActing) {
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass(name);
    controller.setTransmitter(measurement);
    controller.setUnit(measurement.getUnit());
    controller.setControllerSetPoint(setPoint, measurement.getUnit());
    controller.setControllerParameters(proportionalGain, integralTime, 0.0);
    controller.setReverseActing(reverseActing);
    controller.setOutputLimits(0.0, 100.0);
    controller.setMode(ControllerMode.MANUAL);
    controller.setManualOutput(initialOutput);
    controller.runTransient(initialOutput, TIME_STEP_SECONDS, UUID.randomUUID());
    controller.resetEventLog();
    controller.resetPerformanceMetrics();
    controller.setMode(ControllerMode.AUTO);
    return controller;
  }

  /**
   * Creates a manual controller for a benchmark case.
   *
   * @param name controller name
   * @param measurement measurement device supplying process value
   * @param output initial manual output
   * @return initialized manual controller
   */
  private static ControllerDeviceBaseClass createManualController(String name, MutableMeasurement measurement,
      double output) {
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass(name);
    controller.setTransmitter(measurement);
    controller.setUnit(measurement.getUnit());
    controller.setMode(ControllerMode.MANUAL);
    controller.setManualOutput(output);
    return controller;
  }

  /**
   * Calculates absolute process-value error relative to the set point.
   *
   * @param processValue process value
   * @param setPoint target set point
   * @return relative error in percent
   */
  private static double relativeErrorPercent(double processValue, double setPoint) {
    return Math.abs(processValue - setPoint) / Math.max(Math.abs(setPoint), 1.0) * 100.0;
  }

  /**
   * Calculates the largest positive excursion above the set point in a trace.
   *
   * @param processValue process-value trace
   * @param setPoint set-point trace
   * @return largest overshoot in percent
   */
  private static double calculateOvershootPercent(double[] processValue, double[] setPoint) {
    double maximumOvershoot = 0.0;
    for (int i = 0; i < processValue.length; i++) {
      maximumOvershoot = Math.max(maximumOvershoot,
          (processValue[i] - setPoint[i]) / Math.max(Math.abs(setPoint[i]), 1.0) * 100.0);
    }
    return maximumOvershoot;
  }

  /**
   * Returns the minimum value in an array.
   *
   * @param values input values
   * @return minimum value
   */
  private static double minimum(double[] values) {
    double result = Double.POSITIVE_INFINITY;
    for (double value : values) {
      result = Math.min(result, value);
    }
    return result;
  }

  /**
   * Returns the maximum value in an array.
   *
   * @param values input values
   * @return maximum value
   */
  private static double maximum(double[] values) {
    double result = Double.NEGATIVE_INFINITY;
    for (double value : values) {
      result = Math.max(result, value);
    }
    return result;
  }

  /**
   * Holds sampled process values and controller outputs for one benchmark case.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class Trace {
    /** Simulation time samples, in seconds. */
    private final double[] timeSeconds;
    /** Process-value samples. */
    private final double[] processValue;
    /** Set-point samples. */
    private final double[] setPoint;
    /** Controller-output samples, in percent. */
    private final double[] controllerOutput;

    /**
     * Allocates trace arrays for the specified number of simulation steps.
     *
     * @param steps number of steps, excluding the initial sample
     */
    private Trace(int steps) {
      this.timeSeconds = new double[steps + 1];
      this.processValue = new double[steps + 1];
      this.setPoint = new double[steps + 1];
      this.controllerOutput = new double[steps + 1];
    }

    /**
     * Records one sample in each trace.
     *
     * @param index sample index
     * @param time simulation time in seconds
     * @param pv process value
     * @param sp set point
     * @param output controller output
     */
    private void record(int index, double time, double pv, double sp, double output) {
      timeSeconds[index] = time;
      processValue[index] = pv;
      setPoint[index] = sp;
      controllerOutput[index] = output;
    }

    /**
     * Creates a result object from the accumulated traces.
     *
     * @param id stable benchmark problem identifier
     * @param name human-readable control-loop name
     * @param challengeType challenge applied during the case
     * @param agentMetric metric submitted to the agent benchmark suite
     * @param passed whether all acceptance checks passed
     * @param acceptanceDetail concise acceptance evidence
     * @return immutable case result
     */
    private CaseResult result(String id, String name, ChallengeType challengeType, double agentMetric, boolean passed,
        String acceptanceDetail) {
      return new CaseResult(id, name, challengeType, timeSeconds, processValue, setPoint, controllerOutput, agentMetric,
          passed, acceptanceDetail);
    }
  }

  /**
   * Measurement device whose value can be updated by a benchmark case.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class MutableMeasurement extends MeasurementDeviceBaseClass {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;

    /** Current measured value. */
    private double value;

    /**
     * Creates a measurement device with its initial value.
     *
     * @param name measurement-device name
     * @param value initial measurement in percent
     */
    private MutableMeasurement(String name, double value) {
      super(name, "percent");
      this.value = value;
      setMinimumValue(0.0);
      setMaximumValue(100.0);
    }

    /**
     * Updates the current measurement.
     *
     * @param value new measured value in percent
     */
    private void setValue(double value) {
      this.value = value;
    }

    /** {@inheritDoc} */
    @Override
    public double getMeasuredValue(String unit) {
      return value;
    }
  }
}
