/*
 * ControllerDeviceBaseClass.java
 *
 * Created on 10. oktober 2006, 19:59
 */

package neqsim.process.controllerdevice;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.ToDoubleFunction;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.measurementdevice.TransientMeasurementDevice;
import neqsim.util.NamedBaseClass;

/**
 * Discrete PID controller implementation providing common features for process control in NeqSim. The class supports
 * anti-windup clamping, derivative filtering, gain scheduling, event logging and performance metrics as well as
 * auto-tuning utilities.
 *
 * <p>
 * The controller operates on a {@link neqsim.process.measurementdevice.MeasurementDeviceInterface} transmitter and
 * exposes a standard PID API through {@link neqsim.process.controllerdevice.ControllerDeviceInterface}.
 * </p>
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class ControllerDeviceBaseClass extends NamedBaseClass implements ControllerDeviceInterface,
    TransientStateParticipant<ControllerDeviceBaseClass.ControllerTransientState> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ControllerDeviceBaseClass.class);

  /**
   * Unique identifier of which solve/run call was last called successfully.
   */
  protected UUID calcIdentifier;

  private String unit = "[?]";
  private MeasurementDeviceInterface transmitter = null;
  private double controllerSetPoint = 0.0;
  private double oldError = 0.0;
  private double oldoldError = 0.0;
  private double error = 0.0;
  private double response = 30.0;
  int propConstant = 1;
  private boolean reverseActing = false;
  private double Kp = 1.0;
  private double Ti = 300.0;
  private double Td = 0.0;
  private StepResponseTuningMethod stepResponseTuningMethod = StepResponseTuningMethod.CLASSIC;
  // Internal state of integration contribution
  private double TintValue = 0.0;
  private double derivativeState = 0.0;
  // Previous measurement and setpoint, used by the engineering-unit 2-DOF velocity form so a
  // setpoint step produces only the weighted (b) proportional kick. NaN until the first step.
  private double oldMeasurement = Double.NaN;
  private double oldControllerSetPoint = Double.NaN;
  private double derivativeFilterTime = 0.0;
  private double minResponse = Double.NEGATIVE_INFINITY;
  private double maxResponse = Double.POSITIVE_INFINITY;
  boolean isActive = true;
  private ControllerMode mode = ControllerMode.AUTO;
  private double manualOutput = 30.0;
  private boolean bumplessTransferPending = false;
  private NavigableMap<Double, double[]> gainSchedule = new TreeMap<>();
  private java.util.List<ControllerEvent> eventLog = new java.util.ArrayList<>();
  private double totalTime = 0.0;
  private double integralAbsoluteError = 0.0;
  private double lastTimeOutsideBand = 0.0;
  private double settlingTolerance = 0.02;
  private double setpointWeight = 1.0;
  private double deadBand = 0.0;
  private neqsim.process.equipment.iec81346.ReferenceDesignation referenceDesignation = new neqsim.process.equipment.iec81346.ReferenceDesignation();
  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();

  /**
   * Constructor for ControllerDeviceBaseClass.
   */
  public ControllerDeviceBaseClass() {
    this("controller");
  }

  /** {@inheritDoc} */
  @Override
  public void setActive(boolean isActive) {
    this.isActive = isActive;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isActive() {
    return isActive;
  }

  /**
   * Constructor for ControllerDeviceBaseClass.
   *
   * @param name Name of PID controller object
   */
  public ControllerDeviceBaseClass(String name) {
    super(name);
  }

  /** {@inheritDoc} */
  @Override
  public void setTransmitter(MeasurementDeviceInterface device) {
    this.transmitter = device;
  }

  /** {@inheritDoc} */
  @Override
  public MeasurementDeviceInterface getTransmitter() {
    return transmitter;
  }

  /** {@inheritDoc} */
  @Override
  public double getMeasuredValue() {
    return this.transmitter.getMeasuredValue();
  }

  /** {@inheritDoc} */
  @Override
  public double getMeasuredValue(String unit) {
    if (unit == null || unit.isEmpty() || unit.equals("[?]")) {
      return this.transmitter.getMeasuredValue();
    }
    return this.transmitter.getMeasuredValue(unit);
  }

  /**
   * Reads a physical-step sample when the transmitter has one, otherwise retaining legacy direct-read behaviour.
   *
   * @param requestedUnit controller engineering unit
   * @param physicalStepIdentifier current physical-step identifier
   * @return measurement for this controller execution
   */
  private double getTransientMeasuredValue(String requestedUnit, UUID physicalStepIdentifier) {
    if (transmitter instanceof TransientMeasurementDevice) {
      TransientMeasurementDevice sampled = (TransientMeasurementDevice) transmitter;
      if (sampled.hasTransientSample(physicalStepIdentifier)) {
        if (requestedUnit == null || requestedUnit.isEmpty() || requestedUnit.equals("[?]")) {
          return sampled.getTransientSample();
        }
        return sampled.getTransientSample(requestedUnit);
      }
    }
    return getMeasuredValue(requestedUnit);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * With an engineering unit, the error is the measurement minus the setpoint in that unit. Without a unit, the error
   * is in percent of the transmitter range. Everything else is the same in both cases: the output limits, the
   * anti-windup and a first step without a jump.
   * </p>
   */
  @Override
  public void runTransient(double initResponse, double dt, UUID id) {
    if (hasRunTransient(id)) {
      return;
    }
    if (!isActive) {
      totalTime += dt;
      response = initResponse;
      calcIdentifier = id;
      return;
    }

    double errorScale = getErrorScale();

    // Handle MANUAL mode: bypass PID, use manual output, track errors for future transfer
    if (mode == ControllerMode.MANUAL) {
      totalTime += dt;
      response = manualOutput;
      double measurement = getTransientMeasuredValue(unit, id);
      oldoldError = oldError;
      oldError = error;
      error = errorScale * (measurement - controllerSetPoint);
      // Track measurement/setpoint in MANUAL so the return to AUTO is bumpless in the velocity form.
      oldMeasurement = measurement;
      oldControllerSetPoint = controllerSetPoint;
      eventLog.add(new ControllerEvent(totalTime, measurement, controllerSetPoint, error, response));
      calcIdentifier = id;
      return;
    }

    totalTime += dt;
    propConstant = isReverseActing() ? -1 : 1;
    double measurement = getTransientMeasuredValue(unit, id);
    applyGainSchedule(measurement);
    oldoldError = oldError;
    oldError = error;
    double bumplessOffset = 0.0;

    error = errorScale * (measurement - controllerSetPoint);

    // Perform bumpless transfer back-calculation when switching from MANUAL to AUTO
    if (bumplessTransferPending) {
      oldError = error;
      oldoldError = error;
      derivativeState = 0.0;
      if (propConstant != 0) {
        bumplessOffset = (manualOutput - initResponse) / propConstant;
      }
      TintValue = 0.0;
      bumplessTransferPending = false;
    }

    // 2-DOF velocity-form PID: the proportional term acts on the increment of
    // (measurement - b * setpoint) while the integral acts on the full error. Storing the
    // previous measurement and setpoint means a pure setpoint step contributes only
    // -b * Kp * dSetpoint to the proportional kick (b = 0 removes the kick entirely).
    if (Double.isNaN(oldMeasurement)) {
      // First step: there is no earlier value, so an error that is already there must not look like a sudden change.
      oldMeasurement = measurement;
      oldControllerSetPoint = controllerSetPoint;
      oldError = error;
      oldoldError = error;
    }
    double propStep = errorScale
        * ((measurement - oldMeasurement) - setpointWeight * (controllerSetPoint - oldControllerSetPoint));
    // The performance values are in the unit of the measurement, also when the error is in percent.
    double deviation = Math.abs(measurement - controllerSetPoint);
    integralAbsoluteError += deviation * dt;
    double band = settlingTolerance * Math.max(Math.abs(controllerSetPoint), 1.0);
    if (deviation > band) {
      lastTimeOutsideBand = totalTime;
    }
    if (deadBand > 0.0 && Math.abs(error) <= deadBand) {
      // Within deadband: freeze controller output and integral (hold last valve position).
      response = initResponse;
    } else {
      double TintIncrement = 0.0;
      if (Ti > 0) {
        TintIncrement = Kp / Ti * error * dt;
        TintValue += TintIncrement;
      } else {
        TintValue = 0.0;
      }

      double previousDerivativeState = derivativeState;
      double derivative = (error - oldError) / dt;
      if (Td > 0) {
        if (derivativeFilterTime > 0) {
          derivativeState += dt / (derivativeFilterTime + dt) * (derivative - derivativeState);
        } else {
          derivativeState = derivative;
        }
      } else {
        derivativeState = 0.0;
      }

      // Velocity-form PI/PID adds only this step's integral increment to the
      // previous manipulated output. Adding the accumulated integral state here
      // integrates the error twice and causes accelerating drift.
      // The derivative is also an absolute contribution: add its change so it
      // decays out of the output when the error stops changing.
      double delta = bumplessOffset + Kp * propStep + TintIncrement
          + Kp * Td * (derivativeState - previousDerivativeState);

      response = initResponse + propConstant * delta;

      if (response > maxResponse) {
        response = maxResponse;
        if (Ti > 0) {
          TintValue -= TintIncrement;
        }
      } else if (response < minResponse) {
        response = minResponse;
        if (Ti > 0) {
          TintValue -= TintIncrement;
        }
      }
    }
    // Advance the velocity-form history for the next step (also after a frozen deadband step).
    oldMeasurement = measurement;
    oldControllerSetPoint = controllerSetPoint;

    eventLog.add(new ControllerEvent(totalTime, measurement, controllerSetPoint, error, response));
    calcIdentifier = id;
  }

  /**
   * Gets the factor from a difference in measured value to the error that the controller works with.
   *
   * @return 1 with an engineering unit; without one, percent of the transmitter range per measured unit, or zero when
   * the transmitter has no range
   */
  private double getErrorScale() {
    boolean hasEngineeringUnit = unit != null && !unit.isEmpty() && !unit.equals("[?]");
    if (hasEngineeringUnit) {
      return 1.0;
    }
    double measurementRange = transmitter.getMaximumValue() - transmitter.getMinimumValue();
    return measurementRange == 0.0 ? 0.0 : 100.0 / measurementRange;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasRunTransient(UUID id) {
    return id != null && id.equals(calcIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  public void setControllerSetPoint(double signal) {
    this.controllerSetPoint = signal;
  }

  /** {@inheritDoc} */
  @Override
  public void setControllerSetPoint(double signal, String unit) {
    this.controllerSetPoint = signal;
    this.unit = unit;
  }

  /** {@inheritDoc} */
  @Override
  public double getControllerSetPoint() {
    return controllerSetPoint;
  }

  /** {@inheritDoc} */
  @Override
  public String getUnit() {
    return unit;
  }

  /** {@inheritDoc} */
  @Override
  public void setUnit(String unit) {
    this.unit = unit;
  }

  /**
   * Gets the IEC 81346 reference designation for this controller.
   *
   * @return the reference designation object
   */
  public neqsim.process.equipment.iec81346.ReferenceDesignation getReferenceDesignation() {
    return referenceDesignation;
  }

  /**
   * Sets the IEC 81346 reference designation for this controller.
   *
   * @param referenceDesignation the reference designation to set
   */
  public void setReferenceDesignation(neqsim.process.equipment.iec81346.ReferenceDesignation referenceDesignation) {
    this.referenceDesignation = referenceDesignation != null ? referenceDesignation
        : new neqsim.process.equipment.iec81346.ReferenceDesignation();
  }

  /**
   * Gets the IEC 81346 reference designation string for this controller. Returns an empty string if no designation has
   * been set.
   *
   * @return the reference designation string (e.g. "=A1.S1")
   */
  public String getReferenceDesignationString() {
    if (referenceDesignation == null) {
      return "";
    }
    return referenceDesignation.toReferenceDesignationString();
  }

  /** {@inheritDoc} */
  @Override
  public double getResponse() {
    return response;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isReverseActing() {
    return reverseActing;
  }

  /** {@inheritDoc} */
  @Override
  public void setReverseActing(boolean reverseActing) {
    this.reverseActing = reverseActing;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Set minimum and maximum controller output for anti-windup handling.
   * </p>
   */
  @Override
  public void setOutputLimits(double min, double max) {
    this.minResponse = min;
    this.maxResponse = max;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Set derivative filter time constant. Set to zero to disable filtering.
   * </p>
   */
  @Override
  public void setDerivativeFilterTime(double timeConstant) {
    if (timeConstant >= 0) {
      this.derivativeFilterTime = timeConstant;
    } else {
      logger.warn("Negative filter time is not allowed.");
    }
  }

  /**
   * Get proportional gain of PID controller.
   *
   * @return Proportional gain of PID controller
   */
  public double getKp() {
    return Kp;
  }

  /**
   * Set proportional gain of PID controller.
   *
   * @param Kp Proportional gain of PID controller
   */
  public void setKp(double Kp) {
    if (Kp >= 0) {
      this.Kp = Kp;
    } else {
      logger.warn("Negative Kp is not allowed. Use setReverseActing.");
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setControllerParameters(double Kp, double Ti, double Td) {
    this.setKp(Kp);
    this.setTi(Ti);
    this.setTd(Td);
  }

  /**
   * Get integral time of PID controller.
   *
   * @return Integral time in seconds
   */
  public double getTi() {
    return Ti;
  }

  /**
   * Set integral time of PID controller.
   *
   * @param Ti Integral time in seconds
   */
  public void setTi(double Ti) {
    if (Ti >= 0) {
      this.Ti = Ti;
    } else {
      logger.warn("Negative Ti is not allowed.");
    }
  }

  /**
   * Get derivative time of PID controller.
   *
   * @return Derivative time of controller
   */
  public double getTd() {
    return Td;
  }

  /**
   * Set derivative time of PID controller.
   *
   * @param Td Derivative time in seconds
   */
  public void setTd(double Td) {
    if (Td >= 0) {
      this.Td = Td;
    } else {
      logger.warn("Negative Td is not allowed.");
    }
  }

  @Override
  public void setStepResponseTuningMethod(StepResponseTuningMethod method) {
    if (method == null) {
      this.stepResponseTuningMethod = StepResponseTuningMethod.CLASSIC;
    } else {
      this.stepResponseTuningMethod = method;
    }
  }

  @Override
  public StepResponseTuningMethod getStepResponseTuningMethod() {
    return stepResponseTuningMethod;
  }

  /** {@inheritDoc} */
  @Override
  public void autoTune(double ultimateGain, double ultimatePeriod) {
    autoTune(ultimateGain, ultimatePeriod, true);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Uses the closed-loop rules of Ziegler and Nichols (Trans. ASME 64, 1942). PI control has its own values: without
   * the stabilizing derivative action, the gain must be lower and the integral time longer than for PID control.
   * </p>
   */
  @Override
  public void autoTune(double ultimateGain, double ultimatePeriod, boolean tuneDerivative) {
    if (ultimateGain > 0 && ultimatePeriod > 0) {
      if (tuneDerivative) {
        setControllerParameters(0.6 * ultimateGain, 0.5 * ultimatePeriod, 0.125 * ultimatePeriod);
      } else {
        setControllerParameters(0.45 * ultimateGain, ultimatePeriod / 1.2, 0.0);
      }
    } else {
      logger.warn("Invalid ultimate gain or period for auto tune.");
    }
  }

  /** {@inheritDoc} */
  @Override
  public void autoTuneStepResponse(double processGain, double timeConstant, double deadTime) {
    autoTuneStepResponse(processGain, timeConstant, deadTime, true);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The classic method uses the step-response rules of Ziegler and Nichols (Trans. ASME 64, 1942), with separate values
   * for PI and PID control. The size of the process gain decides the controller gain, and its sign decides the
   * direction: when the measured value rises with the output (positive gain), the controller is set to reverse acting,
   * otherwise to direct acting.
   * </p>
   */
  @Override
  public void autoTuneStepResponse(double processGain, double timeConstant, double deadTime, boolean tuneDerivative) {
    boolean finiteInput = Double.isFinite(processGain) && Double.isFinite(timeConstant) && Double.isFinite(deadTime);
    if (!finiteInput || processGain == 0.0 || timeConstant <= 0.0) {
      logger.warn("Invalid step response parameters for auto tune.");
      return;
    }

    double gainSize = Math.abs(processGain);
    double kp;
    double ti;
    double td = 0.0;

    if (stepResponseTuningMethod == StepResponseTuningMethod.SIMC) {
      double theta = Math.max(deadTime, 1.0e-6);
      double lambda = Math.max(theta, timeConstant / 4.0);

      if (tuneDerivative) {
        double halfTheta = 0.5 * theta;
        kp = (timeConstant + halfTheta) / (lambda + halfTheta) / gainSize;
        ti = timeConstant + halfTheta;
        double denominator = 2.0 * timeConstant + theta;
        td = denominator > 0.0 ? timeConstant * theta / denominator : 0.0;
      } else {
        kp = timeConstant / (lambda + theta) / gainSize;
        ti = Math.min(timeConstant, 4.0 * (lambda + theta));
      }
    } else {
      double theta = deadTime;
      if (theta <= 0.0) {
        logger.warn("Invalid dead time for classic step response auto tune.");
        return;
      }
      if (tuneDerivative) {
        kp = 1.2 / gainSize * (timeConstant / theta);
        ti = 2.0 * theta;
        td = 0.5 * theta;
      } else {
        kp = 0.9 / gainSize * (timeConstant / theta);
        ti = theta / 0.3;
      }
    }

    setControllerParameters(kp, ti, td);
    setDirectionFromProcessGain(processGain);
  }

  /**
   * Sets the direction of the controller so that it counteracts the error for a process with the given gain.
   *
   * @param processGain change in measured value per change in controller output, not zero
   */
  private void setDirectionFromProcessGain(double processGain) {
    boolean needsReverseActing = processGain > 0.0;
    if (needsReverseActing != reverseActing) {
      logger.info("Controller {} is set to {} acting, because the process gain is {}", getName(),
          needsReverseActing ? "reverse" : "direct", processGain);
    }
    setReverseActing(needsReverseActing);
  }

  /** {@inheritDoc} */
  @Override
  public boolean autoTuneFromEventLog() {
    return autoTuneFromEventLog(true);
  }

  /** {@inheritDoc} */
  @Override
  public boolean autoTuneFromEventLog(boolean tuneDerivative) {
    if (eventLog.size() < 5) {
      logger.warn("Insufficient controller events for auto tuning.");
      return false;
    }

    ControllerEvent first = eventLog.get(0);
    double initialMeasurement = first.getMeasuredValue();
    double initialResponse = first.getResponse();
    double initialTime = first.getTime();

    int sampleCount = Math.min(5, eventLog.size());
    double finalMeasurement = averageOfLast(sampleCount, ControllerEvent::getMeasuredValue);
    double finalResponse = averageOfLast(sampleCount, ControllerEvent::getResponse);

    double measurementChange = finalMeasurement - initialMeasurement;
    double responseChange = finalResponse - initialResponse;

    if (Math.abs(measurementChange) < 1e-9) {
      logger.warn("Measured value change too small for auto tuning.");
      return false;
    }

    if (Math.abs(responseChange) < 1e-9) {
      logger.warn("Controller output change too small for auto tuning.");
      return false;
    }

    double processGain = measurementChange / responseChange;
    if (!Double.isFinite(processGain) || processGain == 0.0) {
      logger.warn("Invalid process gain estimated from event log.");
      return false;
    }

    boolean positiveChange = measurementChange >= 0.0;
    double startThreshold = initialMeasurement + 0.02 * measurementChange;
    double threshold63 = initialMeasurement + 0.632 * measurementChange;

    double tStart = Double.NaN;
    double t63 = Double.NaN;

    for (ControllerEvent event : eventLog) {
      double value = event.getMeasuredValue();
      if (Double.isNaN(tStart)) {
        if ((positiveChange && value >= startThreshold) || (!positiveChange && value <= startThreshold)) {
          tStart = event.getTime();
        }
      }
      if (Double.isNaN(t63)) {
        if ((positiveChange && value >= threshold63) || (!positiveChange && value <= threshold63)) {
          t63 = event.getTime();
        }
      }
      if (!Double.isNaN(tStart) && !Double.isNaN(t63)) {
        break;
      }
    }

    if (Double.isNaN(tStart)) {
      logger.warn("Unable to determine response start time for auto tuning.");
      return false;
    }

    if (Double.isNaN(t63) || t63 <= tStart) {
      logger.warn("Unable to determine process time constant for auto tuning.");
      return false;
    }

    double deadTime = Math.max(0.0, tStart - initialTime);
    double timeConstant = Math.max(t63 - tStart, 1e-6);

    double adjustedDeadTime = deadTime;
    if (adjustedDeadTime < 1e-6) {
      adjustedDeadTime = 1e-6;
    }

    autoTuneStepResponse(processGain, timeConstant, adjustedDeadTime, tuneDerivative);
    TintValue = 0.0;
    derivativeState = 0.0;
    logger.info("Auto tuned PID from event log: Kp={}, Ti={}, Td={}", Kp, Ti, Td);
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public void addGainSchedulePoint(double processValue, double Kp, double Ti, double Td) {
    gainSchedule.put(processValue, new double[] {Kp, Ti, Td});
  }

  /** {@inheritDoc} */
  @Override
  public java.util.List<ControllerEvent> getEventLog() {
    return eventLog;
  }

  /** {@inheritDoc} */
  @Override
  public void resetEventLog() {
    eventLog.clear();
    totalTime = 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getIntegralAbsoluteError() {
    return integralAbsoluteError;
  }

  /** {@inheritDoc} */
  @Override
  public double getSettlingTime() {
    return lastTimeOutsideBand;
  }

  /** {@inheritDoc} */
  @Override
  public void resetPerformanceMetrics() {
    integralAbsoluteError = 0.0;
    lastTimeOutsideBand = 0.0;
    totalTime = 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public ControllerMode getMode() {
    return mode;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * When switching from MANUAL to AUTO, a bumpless transfer is scheduled so that the controller output does not jump on
   * the next {@code runTransient} call. The integral state is back-calculated to match the current manual output. When
   * switching from AUTO to MANUAL, the current PID output is captured as the manual output value.
   * </p>
   */
  @Override
  public void setMode(ControllerMode newMode) {
    if (newMode == null || newMode == mode) {
      return;
    }
    if (newMode == ControllerMode.AUTO && mode == ControllerMode.MANUAL) {
      bumplessTransferPending = true;
    }
    if (newMode == ControllerMode.MANUAL) {
      manualOutput = response;
    }
    this.mode = newMode;
  }

  /** {@inheritDoc} */
  @Override
  public double getManualOutput() {
    return manualOutput;
  }

  /** {@inheritDoc} */
  @Override
  public void setManualOutput(double output) {
    this.manualOutput = output;
    if (mode == ControllerMode.MANUAL) {
      response = output;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setSetpointWeight(double b) {
    this.setpointWeight = Math.max(0.0, Math.min(1.0, b));
  }

  /** {@inheritDoc} */
  @Override
  public double getSetpointWeight() {
    return setpointWeight;
  }

  /** {@inheritDoc} */
  @Override
  public void setDeadBand(double deadBand) {
    this.deadBand = Math.max(0.0, deadBand);
  }

  /** {@inheritDoc} */
  @Override
  public double getDeadBand() {
    return deadBand;
  }

  /**
   * Apply gain-scheduled controller parameters based on the current measurement value. The schedule selects the
   * parameter set with the highest threshold not exceeding the measurement.
   *
   * @param measurement current process value
   */
  private void applyGainSchedule(double measurement) {
    if (gainSchedule.isEmpty()) {
      return;
    }
    Map.Entry<Double, double[]> entry = gainSchedule.floorEntry(measurement);
    if (entry != null) {
      double[] params = entry.getValue();
      this.Kp = params[0];
      this.Ti = params[1];
      this.Td = params[2];
    }
  }

  /**
   * Calculate the average value of the {@link ControllerEvent} properties for the last entries in the event log.
   *
   * @param count number of samples to include in the average
   * @param extractor function returning the value to average from the event
   * @return average of the selected event property
   */
  private double averageOfLast(int count, ToDoubleFunction<ControllerEvent> extractor) {
    if (eventLog.isEmpty()) {
      return 0.0;
    }
    int startIndex = Math.max(0, eventLog.size() - count);
    double sum = 0.0;
    int actualCount = 0;
    for (int i = startIndex; i < eventLog.size(); i++) {
      sum += extractor.applyAsDouble(eventLog.get(i));
      actualCount++;
    }
    return actualCount > 0 ? sum / actualCount : 0.0;
  }

  /**
   * Returns detached complete static PID policy without historical errors, samples or integrator state.
   *
   * @return supported native policy; the UNBOUNDED limit policy denotes an unlimited output
   */
  public Map<String, Object> getControlConfiguration() {
    Map<String, Object> values = new java.util.LinkedHashMap<String, Object>();
    values.put("schemaVersion", "neqsim.pid_control_configuration.v1");
    values.put("nativeClass", getClass().getName());
    values.put("unit", unit);
    values.put("setpoint", Double.valueOf(controllerSetPoint));
    values.put("Kp", Double.valueOf(Kp));
    values.put("TiSeconds", Double.valueOf(Ti));
    values.put("TdSeconds", Double.valueOf(Td));
    values.put("reverseActing", Boolean.valueOf(reverseActing));
    values.put("active", Boolean.valueOf(isActive));
    values.put("mode", mode.name());
    values.put("manualOutput", Double.valueOf(manualOutput));
    values.put("derivativeFilterSeconds", Double.valueOf(derivativeFilterTime));
    values.put("minimumOutput", Double.isInfinite(minResponse) ? "UNBOUNDED" : Double.valueOf(minResponse));
    values.put("maximumOutput", Double.isInfinite(maxResponse) ? "UNBOUNDED" : Double.valueOf(maxResponse));
    values.put("setpointWeight", Double.valueOf(setpointWeight));
    values.put("deadBand", Double.valueOf(deadBand));
    java.util.List<Map<String, Object>> schedule = new ArrayList<Map<String, Object>>();
    for (Map.Entry<Double, double[]> entry : gainSchedule.entrySet()) {
      Map<String, Object> row = new java.util.LinkedHashMap<String, Object>();
      row.put("processValue", entry.getKey());
      row.put("Kp", Double.valueOf(entry.getValue()[0]));
      row.put("TiSeconds", Double.valueOf(entry.getValue()[1]));
      row.put("TdSeconds", Double.valueOf(entry.getValue()[2]));
      schedule.add(row);
    }
    values.put("gainSchedule", schedule);
    return values;
  }

  /**
   * Applies a complete governed static policy while retaining actual measurement and historical dynamic state.
   *
   * @param values supported complete PID policy
   * @throws IllegalArgumentException if fields, class, bounds or values are invalid
   */
  public void applyControlConfiguration(Map<String, Object> values) {
    if (values == null || !values.keySet().equals(getControlConfiguration().keySet())
        || !"neqsim.pid_control_configuration.v1".equals(values.get("schemaVersion"))
        || !getClass().getName().equals(values.get("nativeClass")) || !(values.get("unit") instanceof String)
        || ((String) values.get("unit")).trim().isEmpty() || !(values.get("gainSchedule") instanceof java.util.List)) {
      throw new IllegalArgumentException("Complete supported native PID configuration is required");
    }
    double setpoint = configurationNumber(values, "setpoint");
    double gain = configurationNumber(values, "Kp");
    double integral = configurationNumber(values, "TiSeconds");
    double derivative = configurationNumber(values, "TdSeconds");
    double filter = configurationNumber(values, "derivativeFilterSeconds");
    double minimum = "UNBOUNDED".equals(values.get("minimumOutput")) ? Double.NEGATIVE_INFINITY
        : configurationNumber(values, "minimumOutput");
    double maximum = "UNBOUNDED".equals(values.get("maximumOutput")) ? Double.POSITIVE_INFINITY
        : configurationNumber(values, "maximumOutput");
    double weight = configurationNumber(values, "setpointWeight");
    double band = configurationNumber(values, "deadBand");
    double manual = configurationNumber(values, "manualOutput");
    if (gain < 0 || integral < 0 || derivative < 0 || filter < 0 || minimum > maximum || weight < 0 || weight > 1
        || band < 0 || !(values.get("active") instanceof Boolean)
        || !(values.get("reverseActing") instanceof Boolean)) {
      throw new IllegalArgumentException("Invalid bounded native PID policy");
    }
    ControllerMode declaredMode = ControllerMode.valueOf(String.valueOf(values.get("mode")));
    NavigableMap<Double, double[]> declaredSchedule = new TreeMap<Double, double[]>();
    for (Object item : (java.util.List<?>) values.get("gainSchedule")) {
      if (!(item instanceof Map)) {
        throw new IllegalArgumentException("PID gain-schedule entries must be maps");
      }
      @SuppressWarnings("unchecked")
      Map<String, Object> row = (Map<String, Object>) item;
      if (row.size() != 4
          || !row.keySet().containsAll(java.util.Arrays.asList("processValue", "Kp", "TiSeconds", "TdSeconds"))) {
        throw new IllegalArgumentException("Unsupported PID gain-schedule entry");
      }
      double threshold = configurationNumber(row, "processValue");
      double scheduledGain = configurationNumber(row, "Kp");
      double scheduledIntegral = configurationNumber(row, "TiSeconds");
      double scheduledDerivative = configurationNumber(row, "TdSeconds");
      if (scheduledGain < 0 || scheduledIntegral < 0 || scheduledDerivative < 0
          || declaredSchedule.put(Double.valueOf(threshold),
              new double[] {scheduledGain, scheduledIntegral, scheduledDerivative}) != null) {
        throw new IllegalArgumentException("Invalid or duplicate PID gain-schedule entry");
      }
    }
    setControllerSetPoint(setpoint, (String) values.get("unit"));
    setControllerParameters(gain, integral, derivative);
    setDerivativeFilterTime(filter);
    setOutputLimits(minimum, maximum);
    setSetpointWeight(weight);
    setDeadBand(band);
    setReverseActing(((Boolean) values.get("reverseActing")).booleanValue());
    setActive(((Boolean) values.get("active")).booleanValue());
    setMode(declaredMode);
    setManualOutput(manual);
    gainSchedule = declaredSchedule;
  }

  /**
   * Reads a required finite scalar without permissive numerical defaults.
   *
   * @param values static policy
   * @param key required scalar name
   * @return finite scalar
   * @throws IllegalArgumentException if absent, non-numeric or non-finite
   */
  private static double configurationNumber(Map<String, Object> values, String key) {
    Object value = values.get(key);
    if (!(value instanceof Number) || !Double.isFinite(((Number) value).doubleValue())) {
      throw new IllegalArgumentException("A finite native PID setting is required: " + key);
    }
    return ((Number) value).doubleValue();
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateParticipantId == null || transientStateParticipantId.trim().isEmpty()) {
      transientStateParticipantId = UUID.randomUUID().toString();
    }
    return "controller:" + transientStateParticipantId;
  }

  /**
   * The base snapshot is complete only when the concrete controller explicitly qualifies all subclass-owned state.
   *
   * @return blocking diagnostic for an unqualified subclass, otherwise {@code null}
   */
  @Override
  public String getTransientStateCoverageIssue() {
    if (!hasCompleteControllerTransientStateCoverage()) {
      return "controller subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    return null;
  }

  /**
   * Reports whether this concrete controller extends the base snapshot for all subclass-owned mutable state.
   *
   * <p>
   * Subclasses remain fail-closed unless they override this method together with
   * {@link #captureControllerSubclassTransientState()} and
   * {@link #restoreControllerSubclassTransientState(Serializable)}.
   * </p>
   *
   * @return {@code true} only when the concrete class has complete transaction coverage
   */
  protected boolean hasCompleteControllerTransientStateCoverage() {
    return getClass() == ControllerDeviceBaseClass.class;
  }

  /**
   * Captures controller-specific state appended to the base PID snapshot.
   *
   * @return serializable subclass state, or {@code null} for the concrete base controller
   */
  protected Serializable captureControllerSubclassTransientState() {
    return null;
  }

  /**
   * Restores controller-specific state after the base PID fields have been restored.
   *
   * @param state captured subclass state
   */
  protected void restoreControllerSubclassTransientState(Serializable state) {
    if (state != null) {
      throw new IllegalArgumentException("Concrete base controller cannot restore non-null subclass transient state");
    }
  }

  /** {@inheritDoc} */
  @Override
  public ControllerTransientState captureTransientState() {
    return new ControllerTransientState(getTransientStateIdentity(), getName(), calcIdentifier, unit, transmitter,
        controllerSetPoint, oldError, oldoldError, error, response, propConstant, reverseActing, Kp, Ti, Td,
        stepResponseTuningMethod, TintValue, derivativeState, oldMeasurement, oldControllerSetPoint,
        derivativeFilterTime, minResponse, maxResponse, isActive, mode, manualOutput, bumplessTransferPending,
        copyGainSchedule(gainSchedule), new ArrayList<ControllerEvent>(eventLog), totalTime, integralAbsoluteError,
        lastTimeOutsideBand, settlingTolerance, setpointWeight, deadBand, referenceDesignation,
        copyReferenceDesignation(referenceDesignation), captureControllerSubclassTransientState());
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(ControllerTransientState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Controller transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException(
          "Controller transient snapshot identity does not match " + getTransientStateIdentity());
    }
    setName(snapshot.name);
    calcIdentifier = snapshot.calcIdentifier;
    unit = snapshot.unit;
    transmitter = snapshot.transmitter;
    controllerSetPoint = snapshot.controllerSetPoint;
    oldError = snapshot.oldError;
    oldoldError = snapshot.oldoldError;
    error = snapshot.error;
    response = snapshot.response;
    propConstant = snapshot.propConstant;
    reverseActing = snapshot.reverseActing;
    Kp = snapshot.kp;
    Ti = snapshot.ti;
    Td = snapshot.td;
    stepResponseTuningMethod = snapshot.stepResponseTuningMethod;
    TintValue = snapshot.tintValue;
    derivativeState = snapshot.derivativeState;
    oldMeasurement = snapshot.oldMeasurement;
    oldControllerSetPoint = snapshot.oldControllerSetPoint;
    derivativeFilterTime = snapshot.derivativeFilterTime;
    minResponse = snapshot.minResponse;
    maxResponse = snapshot.maxResponse;
    isActive = snapshot.active;
    mode = snapshot.mode;
    manualOutput = snapshot.manualOutput;
    bumplessTransferPending = snapshot.bumplessTransferPending;
    gainSchedule = copyGainSchedule(snapshot.gainSchedule);
    eventLog = new ArrayList<ControllerEvent>(snapshot.eventLog);
    totalTime = snapshot.totalTime;
    integralAbsoluteError = snapshot.integralAbsoluteError;
    lastTimeOutsideBand = snapshot.lastTimeOutsideBand;
    settlingTolerance = snapshot.settlingTolerance;
    setpointWeight = snapshot.setpointWeight;
    deadBand = snapshot.deadBand;
    referenceDesignation = snapshot.referenceDesignation;
    restoreReferenceDesignation(referenceDesignation, snapshot.referenceDesignationState);
    restoreControllerSubclassTransientState(snapshot.subclassState);
  }

  /**
   * Copies gain-schedule arrays so later tuning changes cannot mutate a captured rollback point.
   *
   * @param source source schedule
   * @return independent schedule copy
   */
  private static NavigableMap<Double, double[]> copyGainSchedule(NavigableMap<Double, double[]> source) {
    NavigableMap<Double, double[]> copy = new TreeMap<Double, double[]>();
    for (Map.Entry<Double, double[]> entry : source.entrySet()) {
      copy.put(entry.getKey(), entry.getValue() == null ? null : entry.getValue().clone());
    }
    return copy;
  }

  /**
   * Copies the mutable IEC 81346 designation value while keeping its original binding separately.
   *
   * @param source designation to copy
   * @return independent value copy, or {@code null}
   */
  private static neqsim.process.equipment.iec81346.ReferenceDesignation copyReferenceDesignation(
      neqsim.process.equipment.iec81346.ReferenceDesignation source) {
    if (source == null) {
      return null;
    }
    return new neqsim.process.equipment.iec81346.ReferenceDesignation(source.getFunctionDesignation(),
        source.getProductDesignation(), source.getLocationDesignation(), source.getLetterCode(),
        source.getSequenceNumber());
  }

  /**
   * Restores a designation in place so rollback retains the pre-trial binding identity.
   *
   * @param target original bound designation
   * @param state captured designation value
   */
  private static void restoreReferenceDesignation(neqsim.process.equipment.iec81346.ReferenceDesignation target,
      neqsim.process.equipment.iec81346.ReferenceDesignation state) {
    if (target == null || state == null) {
      return;
    }
    target.setFunctionDesignation(state.getFunctionDesignation());
    target.setProductDesignation(state.getProductDesignation());
    target.setLocationDesignation(state.getLocationDesignation());
    target.setLetterCode(state.getLetterCode());
    target.setSequenceNumber(state.getSequenceNumber());
  }

  /** Immutable snapshot of every base PID field mutated by stepping or supported operational setters. */
  public static final class ControllerTransientState implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final String stateIdentity;
    private final String name;
    private final UUID calcIdentifier;
    private final String unit;
    private final MeasurementDeviceInterface transmitter;
    private final double controllerSetPoint;
    private final double oldError;
    private final double oldoldError;
    private final double error;
    private final double response;
    private final int propConstant;
    private final boolean reverseActing;
    private final double kp;
    private final double ti;
    private final double td;
    private final StepResponseTuningMethod stepResponseTuningMethod;
    private final double tintValue;
    private final double derivativeState;
    private final double oldMeasurement;
    private final double oldControllerSetPoint;
    private final double derivativeFilterTime;
    private final double minResponse;
    private final double maxResponse;
    private final boolean active;
    private final ControllerMode mode;
    private final double manualOutput;
    private final boolean bumplessTransferPending;
    private final NavigableMap<Double, double[]> gainSchedule;
    private final java.util.List<ControllerEvent> eventLog;
    private final double totalTime;
    private final double integralAbsoluteError;
    private final double lastTimeOutsideBand;
    private final double settlingTolerance;
    private final double setpointWeight;
    private final double deadBand;
    private final neqsim.process.equipment.iec81346.ReferenceDesignation referenceDesignation;
    private final neqsim.process.equipment.iec81346.ReferenceDesignation referenceDesignationState;
    private final Serializable subclassState;

    private ControllerTransientState(String stateIdentity, String name, UUID calcIdentifier, String unit,
        MeasurementDeviceInterface transmitter, double controllerSetPoint, double oldError, double oldoldError,
        double error, double response, int propConstant, boolean reverseActing, double kp, double ti, double td,
        StepResponseTuningMethod stepResponseTuningMethod, double tintValue, double derivativeState,
        double oldMeasurement, double oldControllerSetPoint, double derivativeFilterTime, double minResponse,
        double maxResponse, boolean active, ControllerMode mode, double manualOutput, boolean bumplessTransferPending,
        NavigableMap<Double, double[]> gainSchedule, java.util.List<ControllerEvent> eventLog, double totalTime,
        double integralAbsoluteError, double lastTimeOutsideBand, double settlingTolerance, double setpointWeight,
        double deadBand, neqsim.process.equipment.iec81346.ReferenceDesignation referenceDesignation,
        neqsim.process.equipment.iec81346.ReferenceDesignation referenceDesignationState, Serializable subclassState) {
      this.stateIdentity = stateIdentity;
      this.name = name;
      this.calcIdentifier = calcIdentifier;
      this.unit = unit;
      this.transmitter = transmitter;
      this.controllerSetPoint = controllerSetPoint;
      this.oldError = oldError;
      this.oldoldError = oldoldError;
      this.error = error;
      this.response = response;
      this.propConstant = propConstant;
      this.reverseActing = reverseActing;
      this.kp = kp;
      this.ti = ti;
      this.td = td;
      this.stepResponseTuningMethod = stepResponseTuningMethod;
      this.tintValue = tintValue;
      this.derivativeState = derivativeState;
      this.oldMeasurement = oldMeasurement;
      this.oldControllerSetPoint = oldControllerSetPoint;
      this.derivativeFilterTime = derivativeFilterTime;
      this.minResponse = minResponse;
      this.maxResponse = maxResponse;
      this.active = active;
      this.mode = mode;
      this.manualOutput = manualOutput;
      this.bumplessTransferPending = bumplessTransferPending;
      this.gainSchedule = gainSchedule;
      this.eventLog = eventLog;
      this.totalTime = totalTime;
      this.integralAbsoluteError = integralAbsoluteError;
      this.lastTimeOutsideBand = lastTimeOutsideBand;
      this.settlingTolerance = settlingTolerance;
      this.setpointWeight = setpointWeight;
      this.deadBand = deadBand;
      this.referenceDesignation = referenceDesignation;
      this.referenceDesignationState = referenceDesignationState;
      this.subclassState = subclassState;
    }
  }

}
