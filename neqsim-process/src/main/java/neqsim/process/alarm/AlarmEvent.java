package neqsim.process.alarm;

import java.io.Serializable;
import java.util.Objects;

/**
 * Represents an alarm life-cycle event such as activation, acknowledgement or clearance.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AlarmEvent implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Name of the measurement that originated the event. */
  private final String source;
  /** Alarm severity level associated with the event. */
  private final AlarmLevel level;
  /** Kind of alarm life-cycle event. */
  private final AlarmEventType type;
  /** Simulation time when the event occurred. */
  private final double timestamp;
  /** Measurement value associated with the event. */
  private final double value;

  /**
   * Creates an alarm event.
   *
   * @param source name of the originating measurement
   * @param level alarm level
   * @param type event type
   * @param timestamp simulation time of the event
   * @param value measured value associated with the event
   */
  private AlarmEvent(String source, AlarmLevel level, AlarmEventType type, double timestamp, double value) {
    this.source = Objects.requireNonNull(source, "source");
    this.level = Objects.requireNonNull(level, "level");
    this.type = Objects.requireNonNull(type, "type");
    this.timestamp = timestamp;
    this.value = value;
  }

  /**
   * Creates an alarm activation event.
   *
   * @param source name of the originating measurement
   * @param level alarm level becoming active
   * @param timestamp simulation time of the event
   * @param value measured value triggering the event
   * @return activation event
   */
  public static AlarmEvent activated(String source, AlarmLevel level, double timestamp, double value) {
    return new AlarmEvent(source, level, AlarmEventType.ACTIVATED, timestamp, value);
  }

  /**
   * Creates an alarm clearance event.
   *
   * @param source name of the originating measurement
   * @param level alarm level being cleared
   * @param timestamp simulation time of the event
   * @param value measured value when the alarm cleared
   * @return clearance event
   */
  public static AlarmEvent cleared(String source, AlarmLevel level, double timestamp, double value) {
    return new AlarmEvent(source, level, AlarmEventType.CLEARED, timestamp, value);
  }

  /**
   * Creates an alarm acknowledgement event.
   *
   * @param source name of the originating measurement
   * @param level alarm level being acknowledged
   * @param timestamp simulation time of the acknowledgement
   * @param value measured value at acknowledgement time
   * @return acknowledgement event
   */
  public static AlarmEvent acknowledged(String source, AlarmLevel level, double timestamp, double value) {
    return new AlarmEvent(source, level, AlarmEventType.ACKNOWLEDGED, timestamp, value);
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
   * Returns the alarm level.
   *
   * @return alarm level
   */
  public AlarmLevel getLevel() {
    return level;
  }

  /**
   * Returns the event type.
   *
   * @return event type
   */
  public AlarmEventType getType() {
    return type;
  }

  /**
   * Returns the simulation time when the event occurred.
   *
   * @return event time
   */
  public double getTimestamp() {
    return timestamp;
  }

  /**
   * Returns the measurement value associated with the event.
   *
   * @return measured value
   */
  public double getValue() {
    return value;
  }

  /**
   * Returns a concise representation of this event.
   *
   * @return event text
   */
  @Override
  public String toString() {
    return "AlarmEvent{" + "source='" + source + '\'' + ", level=" + level + ", type=" + type + ", timestamp="
        + timestamp + ", value=" + value + '}';
  }
}
