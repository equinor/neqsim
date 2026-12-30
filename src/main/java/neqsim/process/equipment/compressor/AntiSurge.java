package neqsim.process.equipment.compressor;

import java.util.Objects;

/**
 * AntiSurge class for compressor surge protection in dynamic simulations.
 *
 * <p>
 * This class models anti-surge control systems including recycle valve control, surge detection, and various control
 * strategies used to protect centrifugal compressors from surge.
 * </p>
 *
 * @author asmund
 * @version $Id: $Id
 */
public class AntiSurge implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001;

  /**
   * Enum for anti-surge control strategies.
   */
  public enum ControlStrategy {
    /** Simple on/off control based on surge line proximity. */
    ON_OFF,
    /** Proportional control based on distance to surge. */
    PROPORTIONAL,
    /** PID control for smooth valve positioning. */
    PID,
    /** Predictive control using rate of change. */
    PREDICTIVE,
    /** Compatibility option using proportional control only. No secondary capacity loop. */
    DUAL_LOOP
  }

  /** Whether anti-surge control is enabled. */
  private boolean isActive = false;
  /** Whether the compressor is currently in surge. */
  private boolean isSurge = false;
  /**
   * Dimensionless multiplier on {@link #surgeControlLineOffset} for proportional control. At a surge margin equal to
   * their product, the controller requests 50% valve opening. On/off control opens at or below the unscaled offset.
   * {@link Compressor} also multiplies chart surge flow by this factor to calculate the safety-corrected flow.
   */
  private double surgeControlFactor = 1.05;
  /** Current dimensionless surge margin. */
  private double currentSurgeFraction = 0.0;

  // Enhanced dynamic simulation fields
  /** Selected anti-surge control strategy. */
  private ControlStrategy controlStrategy = ControlStrategy.PROPORTIONAL;
  /** Minimum recycle flow in m3/h. */
  private double minimumRecycleFlow = 0.0; // Minimum recycle flow in m³/hr
  /** Maximum recycle flow in m3/h. */
  private double maximumRecycleFlow = Double.MAX_VALUE; // Maximum recycle flow
  /** Current recycle-valve position as a fraction from zero to one. */
  private double valvePosition = 0.0; // Current valve position (0-1)
  /** First-order valve response time in seconds. */
  private double valveResponseTime = 2.0; // Valve response time in seconds
  /** Maximum valve-position change per second. */
  private double valveRateLimit = 0.5; // Maximum valve movement per second (0-1 scale)
  /** Requested recycle-valve position as a fraction from zero to one. */
  private double targetValvePosition = 0.0; // Target valve position

  // PID controller parameters
  /** Proportional gain. */
  private double pidKp = 2.0; // Proportional gain
  /** Integral gain. */
  private double pidKi = 0.5; // Integral gain
  /** Derivative gain. */
  private double pidKd = 0.1; // Derivative gain
  /** Accumulated integral error. */
  private double pidIntegral = 0.0; // Integral accumulator
  /** Error from the previous controller evaluation. */
  private double pidLastError = 0.0; // Last error for derivative
  /** Target surge margin for the PID controller. */
  private double pidSetpoint = 0.10; // Setpoint surge margin

  // Predictive control parameters
  /** Rate of change of the surge margin. */
  private double surgeApproachRate = 0.0; // Rate of change of surge margin
  /** Surge margin from the previous evaluation. */
  private double previousMargin;
  /** Whether a prior controller sample is available. */
  private boolean hasPreviousMargin;
  /** Prediction horizon in seconds. */
  private double predictiveHorizon = 5.0; // Prediction horizon in seconds
  /** Gain applied to the predicted surge approach. */
  private double predictionGain = 1.5; // Gain for predictive action

  // Control line parameters
  /** Fractional offset of the control line from the surge line. */
  private double surgeControlLineOffset = 0.10; // Offset from surge line (10%)
  /** Slope multiplier for the surge control line. */
  private double surgeControlLineSlope = 1.0; // Slope factor for control line

  // Alarm and trip settings
  /** Surge-margin threshold for a warning. */
  private double surgeWarningMargin = 0.08; // Warning at 8% margin
  /** Surge-margin threshold for a trip. */
  private double surgeTripMargin = 0.0; // Trip at surge line
  /** Number of detected surge cycles in the current window. */
  private int surgeCycleCount = 0; // Number of surge cycles detected
  /** Number of surge cycles allowed before trip. */
  private int maxSurgeCyclesBeforeTrip = 3; // Trip after this many surge cycles
  /** Interval in seconds after which the surge-cycle count resets. */
  private double surgeCycleResetTime = 60.0; // Reset cycle count after this time
  /** Elapsed time in seconds since the last surge. */
  private double timeSinceLastSurge = 0.0;

  // Hot gas bypass option
  /** Whether the optional hot-gas bypass is enabled. */
  private boolean useHotGasBypass = false;
  /** Hot-gas bypass flow. */
  private double hotGasBypassFlow = 0.0;

  /**
   * Default constructor.
   */
  public AntiSurge() {
  }

  /**
   * Constructor with control strategy.
   *
   * @param strategy the control strategy to use
   */
  public AntiSurge(ControlStrategy strategy) {
    this.controlStrategy = strategy;
  }

  /**
   * Check if anti-surge is active.
   *
   * @return true if active
   */
  public boolean isActive() {
    return isActive;
  }

  /**
   * Set anti-surge active state.
   *
   * @param isActive true to activate
   */
  public void setActive(boolean isActive) {
    this.isActive = isActive;
  }

  /**
   * Check if compressor is in surge.
   *
   * @return true if in surge
   */
  public boolean isSurge() {
    return isSurge;
  }

  /**
   * Set surge state.
   *
   * @param isSurge true if in surge
   */
  public void setSurge(boolean isSurge) {
    if (isSurge && !this.isSurge) {
      // Entering surge
      surgeCycleCount++;
      timeSinceLastSurge = 0.0;
    }
    this.isSurge = isSurge;
  }

  /**
   * Get the surge control factor.
   *
   * @return the surge control factor
   */
  public double getSurgeControlFactor() {
    return surgeControlFactor;
  }

  /**
   * Set the surge control factor.
   *
   * @param antiSurgeSafetyFactor the safety factor
   */
  public void setSurgeControlFactor(double antiSurgeSafetyFactor) {
    this.surgeControlFactor = antiSurgeSafetyFactor;
  }

  /**
   * Get the current surge fraction.
   *
   * @return the surge fraction
   */
  public double getCurrentSurgeFraction() {
    return currentSurgeFraction;
  }

  /**
   * Set the current surge fraction.
   *
   * @param currentSurgeFraction the surge fraction
   */
  public void setCurrentSurgeFraction(double currentSurgeFraction) {
    this.currentSurgeFraction = currentSurgeFraction;
  }

  /**
   * Get the control strategy.
   *
   * @return the control strategy
   */
  public ControlStrategy getControlStrategy() {
    return controlStrategy;
  }

  /**
   * Set the control strategy.
   *
   * @param strategy the control strategy
   */
  public void setControlStrategy(ControlStrategy strategy) {
    this.controlStrategy = strategy;
  }

  /**
   * Get the minimum recycle flow.
   *
   * @return minimum flow in m³/hr
   */
  public double getMinimumRecycleFlow() {
    return minimumRecycleFlow;
  }

  /**
   * Set the minimum recycle flow.
   *
   * @param flow minimum flow in m³/hr
   */
  public void setMinimumRecycleFlow(double flow) {
    this.minimumRecycleFlow = flow;
  }

  /**
   * Get the maximum recycle flow.
   *
   * @return maximum flow in m³/hr
   */
  public double getMaximumRecycleFlow() {
    return maximumRecycleFlow;
  }

  /**
   * Set the maximum recycle flow.
   *
   * @param flow maximum flow in m³/hr
   */
  public void setMaximumRecycleFlow(double flow) {
    this.maximumRecycleFlow = flow;
  }

  /**
   * Get the current valve position.
   *
   * @return valve position (0-1)
   */
  public double getValvePosition() {
    return valvePosition;
  }

  /**
   * Set the valve position directly.
   *
   * @param position valve position (0-1)
   */
  public void setValvePosition(double position) {
    this.valvePosition = Math.max(0.0, Math.min(1.0, position));
  }

  /**
   * Get the valve response time.
   *
   * @return response time in seconds
   */
  public double getValveResponseTime() {
    return valveResponseTime;
  }

  /**
   * Set the valve response time.
   *
   * @param time response time in seconds
   */
  public void setValveResponseTime(double time) {
    this.valveResponseTime = time;
  }

  /**
   * Get the valve rate limit.
   *
   * @return rate limit per second
   */
  public double getValveRateLimit() {
    return valveRateLimit;
  }

  /**
   * Set the valve rate limit.
   *
   * @param rateLimit rate limit per second
   */
  public void setValveRateLimit(double rateLimit) {
    if (!Double.isFinite(rateLimit) || rateLimit < 0) {
      throw new IllegalArgumentException("Valve travel rate must be finite and nonnegative");
    }
    this.valveRateLimit = rateLimit;
  }

  /**
   * Get the target valve position.
   *
   * @return target position (0-1)
   */
  public double getTargetValvePosition() {
    return targetValvePosition;
  }

  /**
   * Set the target valve position.
   *
   * @param position target position (0-1)
   */
  public void setTargetValvePosition(double position) {
    this.targetValvePosition = Math.max(0.0, Math.min(1.0, position));
  }

  /**
   * Update the anti-surge controller.
   *
   * @param surgeMargin current distance to surge
   * @param timeStep time step in seconds
   * @return the calculated valve position
   */
  public double updateController(double surgeMargin, double timeStep) {
    if (!Double.isFinite(timeStep) || timeStep <= 0.0 || !Double.isFinite(surgeMargin)) {
      throw new IllegalArgumentException("Expected a finite surge margin and a positive finite time step");
    }
    // Update surge cycle tracking
    timeSinceLastSurge += timeStep;
    if (timeSinceLastSurge > surgeCycleResetTime) {
      surgeCycleCount = 0;
    }

    // Calculate surge approach rate
    surgeApproachRate = hasPreviousMargin ? (surgeMargin - previousMargin) / timeStep : 0.0;
    previousMargin = surgeMargin;
    hasPreviousMargin = true;

    // Calculate target valve position based on control strategy
    switch (controlStrategy) {
    case ON_OFF:
      targetValvePosition = calculateOnOffControl(surgeMargin);
      break;
    case PROPORTIONAL:
      targetValvePosition = calculateProportionalControl(surgeMargin);
      break;
    case PID:
      targetValvePosition = calculatePIDControl(surgeMargin, timeStep);
      break;
    case PREDICTIVE:
      targetValvePosition = calculatePredictiveControl(surgeMargin, timeStep);
      break;
    case DUAL_LOOP:
      targetValvePosition = calculateDualLoopControl(surgeMargin, timeStep);
      break;
    default:
      targetValvePosition = calculateProportionalControl(surgeMargin);
      break;
    }

    // Apply valve rate limiting
    updateValvePosition(timeStep);

    return valvePosition;
  }

  /**
   * Calculate on/off control output.
   *
   * @param surgeMargin current surge margin
   * @return valve position (0 or 1)
   */
  private double calculateOnOffControl(double surgeMargin) {
    if (surgeMargin <= surgeControlLineOffset) {
      return 1.0; // Full open
    }
    return 0.0; // Closed
  }

  /**
   * Calculate proportional control output.
   *
   * @param surgeMargin current surge margin
   * @return valve position (0-1)
   */
  private double calculateProportionalControl(double surgeMargin) {
    double controlLineMargin = surgeControlLineOffset * surgeControlFactor;

    if (surgeMargin >= controlLineMargin * 2) {
      return 0.0; // Far from surge, close valve
    } else if (surgeMargin <= 0) {
      return 1.0; // In surge, full open
    } else {
      // Linear interpolation
      return 1.0 - (surgeMargin / (controlLineMargin * 2));
    }
  }

  /**
   * Calculate PID control output.
   *
   * @param surgeMargin current surge margin
   * @param timeStep time step in seconds
   * @return valve position (0-1)
   */
  private double calculatePIDControl(double surgeMargin, double timeStep) {
    double error = pidSetpoint - surgeMargin;

    // Proportional term
    double pTerm = pidKp * error;

    // Integral term with anti-windup
    if (valvePosition > 0.01 && valvePosition < 0.99) {
      pidIntegral += error * timeStep;
    }
    double iTerm = pidKi * pidIntegral;

    // Derivative term
    double dTerm = pidKd * (error - pidLastError) / timeStep;
    pidLastError = error;

    // Combine and clamp
    double output = pTerm + iTerm + dTerm;
    return Math.max(0.0, Math.min(1.0, output));
  }

  /**
   * Calculate predictive control output.
   *
   * @param surgeMargin current surge margin
   * @param timeStep time step in seconds
   * @return valve position (0-1)
   */
  private double calculatePredictiveControl(double surgeMargin, double timeStep) {
    // Predict future surge margin
    double predictedMargin = surgeMargin + surgeApproachRate * predictiveHorizon;

    // Use proportional control on predicted margin
    double predictiveAction = calculateProportionalControl(predictedMargin);

    // Blend with current margin control
    double currentAction = calculateProportionalControl(surgeMargin);

    return currentAction * (1.0 - predictionGain * 0.5) + predictiveAction * predictionGain * 0.5;
  }

  /**
   * Calculate dual-loop control output.
   *
   * @param surgeMargin current surge margin
   * @param timeStep time step in seconds
   * @return valve position (0-1)
   */
  private double calculateDualLoopControl(double surgeMargin, double timeStep) {
    // Primary loop: surge protection (fast)
    double surgeControl = calculateProportionalControl(surgeMargin);

    // Secondary loop: capacity control (slower)
    // For now, just use the primary loop
    // In a full implementation, this would coordinate with process capacity needs

    return surgeControl;
  }

  /**
   * Update valve position with rate limiting and response time.
   *
   * @param timeStep time step in seconds
   */
  private void updateValvePosition(double timeStep) {
    double positionError = targetValvePosition - valvePosition;

    double maxChange = valveRateLimit * timeStep;
    double alpha = valveResponseTime > 0 ? timeStep / (valveResponseTime + timeStep) : 1.0;
    double actualChange = Math.max(-maxChange, Math.min(maxChange, alpha * positionError));

    valvePosition = Math.max(0.0, Math.min(1.0, valvePosition + actualChange));
  }

  /**
   * Get the recycle flow rate based on valve position.
   *
   * @param maxFlow maximum possible recycle flow
   * @return calculated recycle flow
   */
  public double getRecycleFlow(double maxFlow) {
    double flow = valvePosition * maxFlow;
    flow = Math.max(minimumRecycleFlow, flow);
    flow = Math.min(maximumRecycleFlow, flow);
    return flow;
  }

  /**
   * Check if the compressor should trip due to repeated surge cycles.
   *
   * @return true if trip is required
   */
  public boolean shouldTrip() {
    return surgeCycleCount >= maxSurgeCyclesBeforeTrip;
  }

  /**
   * Get the number of surge cycles.
   *
   * @return surge cycle count
   */
  public int getSurgeCycleCount() {
    return surgeCycleCount;
  }

  /**
   * Get the configured number of surge cycles that demands a compressor trip.
   *
   * @return maximum allowed surge cycles before trip
   */
  public int getMaxSurgeCyclesBeforeTrip() {
    return maxSurgeCyclesBeforeTrip;
  }

  /**
   * Reset the surge cycle counter.
   */
  public void resetSurgeCycleCount() {
    surgeCycleCount = 0;
  }

  /**
   * Get the surge approach rate.
   *
   * @return rate of change of surge margin per second
   */
  public double getSurgeApproachRate() {
    return surgeApproachRate;
  }

  /**
   * Set PID controller parameters.
   *
   * @param kp proportional gain
   * @param ki integral gain
   * @param kd derivative gain
   */
  public void setPIDParameters(double kp, double ki, double kd) {
    this.pidKp = kp;
    this.pidKi = ki;
    this.pidKd = kd;
  }

  /**
   * Set PID setpoint.
   *
   * @param setpoint target surge margin
   */
  public void setPIDSetpoint(double setpoint) {
    this.pidSetpoint = setpoint;
  }

  /**
   * Reset the PID controller state.
   */
  public void resetPID() {
    pidIntegral = 0.0;
    pidLastError = 0.0;
  }

  /**
   * Set the surge control line offset.
   *
   * @param offset offset from surge line (e.g., 0.10 for 10%)
   */
  public void setSurgeControlLineOffset(double offset) {
    this.surgeControlLineOffset = offset;
  }

  /**
   * Get the surge control line offset.
   *
   * @return offset from surge line
   */
  public double getSurgeControlLineOffset() {
    return surgeControlLineOffset;
  }

  /**
   * Set the maximum surge cycles before trip.
   *
   * @param maxCycles maximum cycles
   */
  public void setMaxSurgeCyclesBeforeTrip(int maxCycles) {
    if (maxCycles <= 0) {
      throw new IllegalArgumentException("maxCycles must be positive");
    }
    this.maxSurgeCyclesBeforeTrip = maxCycles;
  }

  /**
   * Check if hot gas bypass is enabled.
   *
   * @return true if enabled
   */
  public boolean isUseHotGasBypass() {
    return useHotGasBypass;
  }

  /**
   * Enable or disable hot gas bypass.
   *
   * @param use true to enable
   */
  public void setUseHotGasBypass(boolean use) {
    this.useHotGasBypass = use;
  }

  /**
   * Get hot gas bypass flow.
   *
   * @return bypass flow in m³/hr
   */
  public double getHotGasBypassFlow() {
    return hotGasBypassFlow;
  }

  /**
   * Set hot gas bypass flow.
   *
   * @param flow bypass flow in m³/hr
   */
  public void setHotGasBypassFlow(double flow) {
    this.hotGasBypassFlow = flow;
  }

  /**
   * Get the surge warning margin.
   *
   * @return warning margin
   */
  public double getSurgeWarningMargin() {
    return surgeWarningMargin;
  }

  /**
   * Set the surge warning margin.
   *
   * @param margin warning margin
   */
  public void setSurgeWarningMargin(double margin) {
    this.surgeWarningMargin = margin;
  }

  /**
   * Get the predictive horizon.
   *
   * @return prediction horizon in seconds
   */
  public double getPredictiveHorizon() {
    return predictiveHorizon;
  }

  /**
   * Set the predictive horizon.
   *
   * @param horizon prediction horizon in seconds
   */
  public void setPredictiveHorizon(double horizon) {
    this.predictiveHorizon = horizon;
  }

  /** {@inheritDoc} */
  @Override
  public int hashCode() {
    return Objects.hash(currentSurgeFraction, isActive, isSurge, surgeControlFactor, controlStrategy, valvePosition);
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null) {
      return false;
    }
    if (getClass() != obj.getClass()) {
      return false;
    }
    AntiSurge other = (AntiSurge) obj;
    return Double.doubleToLongBits(currentSurgeFraction) == Double.doubleToLongBits(other.currentSurgeFraction)
        && isActive == other.isActive && isSurge == other.isSurge
        && Double.doubleToLongBits(surgeControlFactor) == Double.doubleToLongBits(other.surgeControlFactor)
        && controlStrategy == other.controlStrategy
        && Double.doubleToLongBits(valvePosition) == Double.doubleToLongBits(other.valvePosition);
  }

  /**
   * Generate a summary of the anti-surge controller state.
   *
   * @return multi-line summary string
   */
  public String getSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Anti-Surge Controller Summary ===\n");
    sb.append(String.format("Active: %s\n", isActive));
    sb.append(String.format("In Surge: %s\n", isSurge));
    sb.append(String.format("Control Strategy: %s\n", controlStrategy));
    sb.append(String.format("Surge Fraction: %.2f%%\n", currentSurgeFraction * 100));
    sb.append(String.format("Valve Position: %.1f%%\n", valvePosition * 100));
    sb.append(String.format("Target Position: %.1f%%\n", targetValvePosition * 100));
    sb.append(String.format("Surge Cycles: %d\n", surgeCycleCount));
    sb.append(String.format("Approach Rate: %.4f/s\n", surgeApproachRate));
    return sb.toString();
  }
}
