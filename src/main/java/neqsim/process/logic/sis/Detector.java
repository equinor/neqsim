package neqsim.process.logic.sis;

import neqsim.util.unit.PressureUnit;

/**
 * Represents a fire or gas detector in a Safety Instrumented System.
 *
 * <p>
 * Detectors monitor process conditions and can trigger safety actions when thresholds are exceeded. Each detector has:
 * <ul>
 * <li>Alarm level (L, H, HH) indicating severity</li>
 * <li>Trip status (normal or tripped)</li>
 * <li>Measured value and setpoint</li>
 * <li>Bypass capability for maintenance</li>
 * <li>Fault detection</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.0
 */
public class Detector implements java.io.Serializable {
  private static final long serialVersionUID = 1L;
  private final String name;
  private final DetectorType type;
  private final AlarmLevel alarmLevel;
  private double setpoint;
  private String unit;

  private boolean isTripped = false;
  private boolean isBypassed = false;
  private boolean isFaulty = false;
  private double measuredValue = 0.0;
  private long tripTime = 0;

  /**
   * Creates a detector.
   *
   * @param name detector tag/name
   * @param type detector type (FIRE, GAS, PRESSURE, etc.)
   * @param alarmLevel alarm level (L, H, HH)
   * @param setpoint trip setpoint
   * @param unit engineering unit
   * @throws IllegalArgumentException if a pressure setpoint is nonfinite or negative on an absolute scale
   */
  public Detector(String name, DetectorType type, AlarmLevel alarmLevel, double setpoint, String unit) {
    this.name = name;
    this.type = type;
    this.alarmLevel = alarmLevel;
    this.unit = unit;
    validateSetpoint(setpoint);
    this.setpoint = setpoint;
  }

  /**
   * Updates the detector with a new measured value and evaluates trip condition.
   *
   * @param measuredValue current measured value
   */
  public void update(double measuredValue) {
    this.measuredValue = measuredValue;

    if (isDemandPresent() && !isTripped) {
      isTripped = true;
      tripTime = System.currentTimeMillis();
    }
  }

  /**
   * Evaluates the current healthy sample against the configured limit, independently of the event latch.
   *
   * @return true while the current sample is beyond the trip limit
   */
  public boolean isDemandPresent() {
    if (isBypassed || isFaulty || !Double.isFinite(measuredValue)) {
      return false;
    }
    return alarmLevel == AlarmLevel.LOW || alarmLevel == AlarmLevel.LOW_LOW ? measuredValue < setpoint
        : measuredValue > setpoint;
  }

  /**
   * Manually trips the detector (for testing).
   */
  public void trip() {
    if (!isBypassed && !isFaulty) {
      isTripped = true;
      tripTime = System.currentTimeMillis();
    }
  }

  /**
   * Resets the detector after acknowledgment.
   *
   * <p>
   * In safety systems, reset typically requires operator action and may have permissive conditions.
   * </p>
   */
  public void reset() {
    if (!isBypassed && !isFaulty && Double.isFinite(measuredValue) && !isDemandPresent()) {
      isTripped = false;
      tripTime = 0;
    }
  }

  /**
   * Bypasses the detector for maintenance.
   *
   * @param bypass true to bypass, false to restore
   */
  public void setBypass(boolean bypass) {
    this.isBypassed = bypass;
    if (bypass) {
      isTripped = false; // Clear trip when bypassed
    }
  }

  /**
   * Sets the fault status of the detector.
   *
   * @param faulty true if detector has a fault
   */
  public void setFaulty(boolean faulty) {
    this.isFaulty = faulty;
  }

  /**
   * Gets the detector name.
   *
   * @return detector name
   */
  public String getName() {
    return name;
  }

  /**
   * Gets the detector type.
   *
   * @return detector type
   */
  public DetectorType getType() {
    return type;
  }

  /**
   * Gets the alarm level.
   *
   * @return alarm level
   */
  public AlarmLevel getAlarmLevel() {
    return alarmLevel;
  }

  /**
   * Checks if detector is tripped.
   *
   * @return true if tripped
   */
  public boolean isTripped() {
    return isTripped && !isBypassed && !isFaulty;
  }

  /**
   * Checks if detector is bypassed.
   *
   * @return true if bypassed
   */
  public boolean isBypassed() {
    return isBypassed;
  }

  /**
   * Checks if detector is faulty.
   *
   * @return true if faulty
   */
  public boolean isFaulty() {
    return isFaulty;
  }

  /**
   * Gets the measured value.
   *
   * @return measured value
   */
  public double getMeasuredValue() {
    return measuredValue;
  }

  /**
   * Gets the setpoint.
   *
   * @return setpoint value
   */
  public double getSetpoint() {
    return setpoint;
  }

  /**
   * Sets a new setpoint.
   *
   * @param setpoint new setpoint value
   * @throws IllegalArgumentException if a pressure setpoint is nonfinite or negative on an absolute scale
   */
  public void setSetpoint(double setpoint) {
    validateSetpoint(setpoint);
    this.setpoint = setpoint;
  }

  /**
   * Gets the engineering unit used for the setpoint and input values.
   *
   * @return detector engineering unit
   */
  public String getUnit() {
    return unit;
  }

  /**
   * Rejects nonphysical absolute pressure while allowing subatmospheric gauge readings.
   *
   * @param value candidate setpoint in the detector engineering unit
   */
  private void validateSetpoint(double value) {
    if (type == DetectorType.PRESSURE) {
      double absolutePressure = PressureUnit.convert(value, unit, "bara");
      if (!Double.isFinite(absolutePressure) || absolutePressure < 0.0) {
        throw new IllegalArgumentException(
            "Pressure setpoint for detector " + name + " must be finite and nonnegative in absolute units");
      }
    }
  }

  /**
   * Gets the time when detector tripped (milliseconds since epoch).
   *
   * @return trip time, or 0 if not tripped
   */
  public long getTripTime() {
    return tripTime;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append(name).append(" [").append(type).append(" ").append(alarmLevel).append("] - ");
    sb.append("Setpoint: ").append(setpoint).append(" ").append(unit);
    sb.append(", Value: ").append(String.format("%.2f", measuredValue)).append(" ").append(unit);
    sb.append(", Status: ");
    if (isBypassed) {
      sb.append("BYPASSED");
    } else if (isFaulty) {
      sb.append("FAULTY");
    } else if (isTripped) {
      sb.append("TRIPPED");
    } else {
      sb.append("NORMAL");
    }
    return sb.toString();
  }

  /**
   * Detector type enumeration.
   */
  public enum DetectorType {
    FIRE("Fire Detector"), GAS("Gas Detector"), PRESSURE("Pressure Transmitter"),
    TEMPERATURE("Temperature Transmitter"), LEVEL("Level Transmitter"), FLOW("Flow Transmitter");

    private final String description;

    DetectorType(String description) {
      this.description = description;
    }

    public String getDescription() {
      return description;
    }
  }

  /**
   * Alarm level enumeration.
   */
  public enum AlarmLevel {
    LOW_LOW("LL"), LOW("L"), HIGH("H"), HIGH_HIGH("HH");

    private final String notation;

    AlarmLevel(String notation) {
      this.notation = notation;
    }

    public String getNotation() {
      return notation;
    }
  }
}
