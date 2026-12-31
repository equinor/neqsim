package neqsim.process.alarm;

import java.io.Serializable;

/**
 * Immutable snapshot of an alarm currently active in the system.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AlarmStatusSnapshot implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Name of the originating measurement. */
  private final String source;
  /** Active alarm level. */
  private final AlarmLevel level;
  /** Whether the active alarm has been acknowledged. */
  private final boolean acknowledged;
  /** Last measured value associated with the alarm. */
  private final double value;
  /** Simulation time of the last measurement update. */
  private final double timestamp;

  /**
   * Creates an immutable snapshot of an active alarm.
   *
   * @param source originating measurement name
   * @param level active alarm level
   * @param acknowledged whether the alarm has been acknowledged
   * @param value last measured value
   * @param timestamp time of the last measurement update
   */
  public AlarmStatusSnapshot(String source, AlarmLevel level, boolean acknowledged, double value, double timestamp) {
    this.source = source;
    this.level = level;
    this.acknowledged = acknowledged;
    this.value = value;
    this.timestamp = timestamp;
  }

  /**
   * Returns the originating measurement name.
   *
   * @return measurement name
   */
  public String getSource() {
    return source;
  }

  /**
   * Returns the active alarm level.
   *
   * @return alarm level
   */
  public AlarmLevel getLevel() {
    return level;
  }

  /**
   * Returns whether the alarm has been acknowledged.
   *
   * @return {@code true} if acknowledged
   */
  public boolean isAcknowledged() {
    return acknowledged;
  }

  /**
   * Returns the last measured value associated with the alarm.
   *
   * @return measured value
   */
  public double getValue() {
    return value;
  }

  /**
   * Returns the simulation time of the last measurement update.
   *
   * @return update time
   */
  public double getTimestamp() {
    return timestamp;
  }
}
