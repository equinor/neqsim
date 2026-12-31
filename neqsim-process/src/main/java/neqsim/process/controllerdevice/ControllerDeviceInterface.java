package neqsim.process.controllerdevice;

import java.util.List;
import java.util.UUID;
import neqsim.process.ProcessElementInterface;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;

/**
 * General contract for feedback controllers operating on measurement devices in NeqSim. Implementations typically
 * provide proportional-integral-derivative (PID) control but the API is prepared for other regulators. The interface
 * exposes unit-aware set points and measurements, tuning parameters, auto tuning hooks, gain scheduling and performance
 * logging features.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public interface ControllerDeviceInterface extends ProcessElementInterface {
  /**
   * getMeasuredValue.
   *
   * @return a double
   */
  public double getMeasuredValue();

  /**
   * getMeasuredValue.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public default double getMeasuredValue(String unit) {
    return getMeasuredValue();
  }

  /**
   * setControllerSetPoint.
   *
   * @param signal a double
   */
  public void setControllerSetPoint(double signal);

  /**
   * setControllerSetPoint.
   *
   * @param signal a double
   * @param unit a {@link java.lang.String} object
   */
  public default void setControllerSetPoint(double signal, String unit) {
    setUnit(unit);
    setControllerSetPoint(signal);
  }

  /**
   * getControllerSetPoint.
   *
   * @return current controller set point
   */
  public double getControllerSetPoint();

  /**
   * getUnit.
   *
   * @return a {@link java.lang.String} object
   */
  public String getUnit();

  /**
   * setUnit.
   *
   * @param unit a {@link java.lang.String} object
   */
  public void setUnit(String unit);

  /**
   * setTransmitter.
   *
   * @param device a {@link neqsim.process.measurementdevice.MeasurementDeviceInterface} object
   */
  public void setTransmitter(MeasurementDeviceInterface device);

  /**
   * Returns the measurement providing this controller's input when exposed by the implementation.
   *
   * <p>
   * A null result means that input wiring is unconfigured or not exposed; it must not be interpreted as verified
   * sensor-to-controller connectivity. Existing controller implementations remain source compatible.
   * </p>
   *
   * @return associated measurement, or null when unavailable
   */
  public default MeasurementDeviceInterface getTransmitter() {
    return null;
  }

  /**
   * runTransient. Calculates controller output. Sets calc identifier UUID.
   *
   * @param initResponse Init value for response calculation
   * @param dt Delta time [s]
   */
  public default void runTransient(double initResponse, double dt) {
    runTransient(initResponse, dt, UUID.randomUUID());
  }

  /**
   * runTransient. Calculates controller output. Sets calc identifier UUID.
   *
   * @param initResponse Init value for response calculation
   * @param dt Delta time [s]
   * @param id Calculation identifier
   */
  public void runTransient(double initResponse, double dt, UUID id);

  /**
   * Reports whether this controller has already completed the transient update identified by {@code id}.
   *
   * <p>
   * Equipment that integrates a controller inside its own {@code runTransient} implementation passes through the
   * process timestep identifier. The process-level standalone controller phase uses this method to avoid advancing the
   * same controller state twice. Implementations that do not track calculation identifiers retain the conservative
   * default and are executed by the standalone phase.
   * </p>
   *
   * @param id calculation identifier for the current process timestep
   * @return {@code true} only when this controller completed a transient update with the same identifier
   */
  public default boolean hasRunTransient(UUID id) {
    return false;
  }

  /**
   * getResponse.
   *
   * @return a double
   */
  public double getResponse();

  /**
   * isReverseActing.
   *
   * @return a boolean
   */
  public boolean isReverseActing();

  /**
   * setReverseActing.
   *
   * @param reverseActing a boolean
   */
  public void setReverseActing(boolean reverseActing);

  /**
   * Set PID tuning parameters.
   *
   * @param Kp Proportional gain
   * @param Ti Integral time in seconds
   * @param Td Derivative time in seconds
   */
  public void setControllerParameters(double Kp, double Ti, double Td);

  /**
   * Set minimum and maximum controller output for anti-windup handling.
   *
   * @param min Minimum controller response
   * @param max Maximum controller response
   */
  public default void setOutputLimits(double min, double max) {
  }

  /**
   * Set derivative filter time constant. Set to zero to disable filtering.
   *
   * @param timeConstant Filter time constant in seconds
   */
  public default void setDerivativeFilterTime(double timeConstant) {
  }

  /**
   * Auto tune controller using ultimate gain and period from a closed-loop test.
   *
   * @param ultimateGain Ultimate gain where oscillations start
   * @param ultimatePeriod Ultimate period of sustained oscillations [s]
   */
  public default void autoTune(double ultimateGain, double ultimatePeriod) {
  }

  /**
   * Auto tune controller using ultimate gain and period from a closed-loop test with optional derivative tuning.
   *
   * @param ultimateGain Ultimate gain where oscillations start
   * @param ultimatePeriod Ultimate period of sustained oscillations [s]
   * @param tuneDerivative true to tune derivative action, false to tune PI only
   */
  public default void autoTune(double ultimateGain, double ultimatePeriod, boolean tuneDerivative) {
    autoTune(ultimateGain, ultimatePeriod);
  }

  /**
   * Operating modes for a feedback controller. These mirror the standard modes found in commercial DCS and simulator
   * products (AUTO, MANUAL, CASCADE).
   */
  public static enum ControllerMode {
    /** Controller output is computed by the PID algorithm. */
    AUTO,
    /** Controller output is set manually by the operator; PID computation is bypassed. */
    MANUAL,
    /**
     * Controller receives its set-point from an upstream (primary) controller rather than from a fixed value.
     */
    CASCADE
  }

  /**
   * Get the current operating mode of the controller.
   *
   * @return the controller mode
   */
  public default ControllerMode getMode() {
    return ControllerMode.AUTO;
  }

  /**
   * Switch the controller to a new operating mode. Implementations should perform bumpless transfer when transitioning
   * between modes so that the controller output does not jump.
   *
   * @param mode the desired controller mode
   */
  public default void setMode(ControllerMode mode) {
  }

  /**
   * Set the 2-DOF PID setpoint weight for the proportional term. A value of 1.0 gives standard PID (setpoint changes
   * cause full proportional kick). A value of 0.0 removes setpoint from the proportional term entirely
   * (derivative-on-measurement behaviour). Typical values are 0.0 to 1.0.
   *
   * @param b the setpoint weight (0.0 to 1.0, default 1.0)
   */
  public default void setSetpointWeight(double b) {
  }

  /**
   * Get the 2-DOF PID setpoint weight for the proportional term.
   *
   * @return the setpoint weight (0.0 to 1.0)
   */
  public default double getSetpointWeight() {
    return 1.0;
  }

  /**
   * Set the controller deadband. While the absolute control error (measurement minus setpoint) stays within this
   * deadband the controller output is frozen (the last valve position is held) and the integral term does not
   * accumulate. This reproduces the DCS deadband (SP-PV) that is often used on averaging level loops to avoid valve
   * cycling. Set to 0.0 (default) to disable. The deadband is expressed in the controller error unit: percent when the
   * controller runs in the default percent mode, or the configured engineering unit otherwise.
   *
   * @param deadBand the deadband half-width in the controller error unit (0.0 disables, negative values are clamped to
   * 0.0)
   */
  public default void setDeadBand(double deadBand) {
  }

  /**
   * Get the controller deadband half-width.
   *
   * @return the deadband in the controller error unit (0.0 when disabled)
   */
  public default double getDeadBand() {
    return 0.0;
  }

  /**
   * Get the manual output value used when the controller is in MANUAL mode.
   *
   * @return the manual output value in engineering units
   */
  public default double getManualOutput() {
    return getResponse();
  }

  /**
   * Set the manual output value. This value is used as the controller response when the controller is in MANUAL mode.
   *
   * @param output the desired manual output in engineering units
   */
  public default void setManualOutput(double output) {
  }

  /** Available tuning rules for step-response based auto-tuning. */
  public static enum StepResponseTuningMethod {
    /** Ziegler-Nichols correlations. They act fast and give a large overshoot after a setpoint step. */
    CLASSIC,
    /** Skogestad Internal Model Control (SIMC) correlations. */
    SIMC
  }

  /**
   * Select the tuning correlations that should be used when calling one of the step response auto-tuning helpers.
   *
   * @param method tuning rule to use
   */
  public default void setStepResponseTuningMethod(StepResponseTuningMethod method) {
  }

  /**
   * Retrieve the currently selected step-response tuning correlations.
   *
   * @return the active tuning method
   */
  public default StepResponseTuningMethod getStepResponseTuningMethod() {
    return StepResponseTuningMethod.CLASSIC;
  }

  /**
   * Auto tune controller from an open-loop step response using process gain, time constant and dead time.
   *
   * @param processGain Process gain from step response, negative when the measured value falls as the output rises. The
   * sign sets the direction of the controller
   * @param timeConstant Process time constant [s]
   * @param deadTime Process dead time [s]
   */
  public default void autoTuneStepResponse(double processGain, double timeConstant, double deadTime) {
  }

  /**
   * Auto tune controller from an open-loop step response using process gain, time constant and dead time with optional
   * derivative tuning.
   *
   * @param processGain Process gain from step response, negative when the measured value falls as the output rises. The
   * sign sets the direction of the controller
   * @param timeConstant Process time constant [s]
   * @param deadTime Process dead time [s]
   * @param tuneDerivative true to tune derivative action, false to tune PI only
   */
  public default void autoTuneStepResponse(double processGain, double timeConstant, double deadTime,
      boolean tuneDerivative) {
    autoTuneStepResponse(processGain, timeConstant, deadTime);
  }

  /**
   * Automatically tune the controller parameters using the recorded controller event log. The implementation typically
   * analyses a previously executed step test and estimates the process dynamics before calculating PID settings.
   *
   * @return {@code true} if tuning succeeded, otherwise {@code false}
   */
  public default boolean autoTuneFromEventLog() {
    return false;
  }

  /**
   * Automatically tune the controller parameters using the recorded controller event log with the option to omit
   * derivative tuning.
   *
   * @param tuneDerivative true to tune derivative action, false to tune PI only
   * @return {@code true} if tuning succeeded, otherwise {@code false}
   */
  public default boolean autoTuneFromEventLog(boolean tuneDerivative) {
    return autoTuneFromEventLog();
  }

  /**
   * Add a gain schedule point that switches controller parameters when the measured value exceeds the specified
   * threshold.
   *
   * @param processValue Measurement threshold for parameter set
   * @param Kp Proportional gain at this operating point
   * @param Ti Integral time [s] at this operating point
   * @param Td Derivative time [s] at this operating point
   */
  public default void addGainSchedulePoint(double processValue, double Kp, double Ti, double Td) {
  }

  /**
   * Retrieve the controller event log.
   *
   * @return list of controller events
   */
  public default List<ControllerEvent> getEventLog() {
    return java.util.Collections.emptyList();
  }

  /**
   * Reset the controller event log.
   */
  public default void resetEventLog() {
  }

  /**
   * Compute loop-tuning key performance indicators (IAE, ISE, ITAE, process-value variability, valve travel and
   * reversals, settling time) from the recorded controller event log.
   *
   * @return computed performance metrics; empty metrics if the event log is empty
   */
  public default ControllerPerformanceMetrics getPerformanceMetrics() {
    return ControllerPerformanceMetrics.fromEventLog(getEventLog());
  }

  /**
   * Get the integral of absolute error accumulated during the simulation.
   *
   * @return integral of absolute error
   */
  public default double getIntegralAbsoluteError() {
    return 0.0;
  }

  /**
   * Get the settling time computed from the event log.
   *
   * @return settling time in seconds
   */
  public default double getSettlingTime() {
    return 0.0;
  }

  /**
   * Reset accumulated performance metrics.
   */
  public default void resetPerformanceMetrics() {
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object o);

  /** {@inheritDoc} */
  @Override
  public int hashCode();

  /**
   * setActive. Set if controller is active
   *
   * @param isActive Set true to make controller active.
   */
  public void setActive(boolean isActive);

  /**
   * isActive. Specifies if controller is active
   *
   * @return a boolean
   */
  public boolean isActive();
}
