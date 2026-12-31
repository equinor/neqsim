package neqsim.process.alarm;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Mutable alarm state tracking activation, acknowledgement and pending transitions.
 *
 * @author NeqSim
 * @version 1.0
 */
public class AlarmState implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Current active alarm level, or {@code null} when no alarm is active. */
  private AlarmLevel activeLevel;
  /** Whether the active alarm has been acknowledged. */
  private boolean acknowledged;
  /** Candidate alarm level currently accumulating its activation delay. */
  private AlarmLevel pendingLevel;
  /** Elapsed time accumulated toward activation of the pending level. */
  private double pendingTimer;
  /** Most recently evaluated measurement value. */
  private double lastValue = Double.NaN;
  /** Simulation time of the most recently evaluated measurement. */
  private double lastUpdateTime = Double.NaN;

  /** Whether this alarm point is shelved (suppressed). */
  private boolean shelved;
  /** Simulation time when shelving expires (Double.NaN if indefinite). */
  private double shelveExpiry = Double.NaN;
  /** Reason recorded when alarm was shelved. */
  private String shelveReason = "";

  /**
   * Creates an alarm state in its initial normal condition.
   */
  public AlarmState() {
  }

  /**
   * Evaluates the alarm state using the supplied configuration and measurement.
   *
   * @param config alarm configuration
   * @param value measured value
   * @param dt simulation time step
   * @param currentTime simulation time of the evaluation
   * @param source originating measurement name
   * @return list of events produced during the evaluation
   */
  public List<AlarmEvent> evaluate(AlarmConfig config, double value, double dt, double currentTime, String source) {
    updateLast(value, currentTime);

    // Check shelve expiry
    if (shelved && !Double.isNaN(shelveExpiry) && currentTime >= shelveExpiry) {
      shelved = false;
      shelveExpiry = Double.NaN;
      shelveReason = "";
    }

    // When shelved, suppress alarm evaluation — no new alarms fire
    if (shelved) {
      return Collections.emptyList();
    }

    if (config == null) {
      reset();
      return Collections.emptyList();
    }

    List<AlarmEvent> events = new ArrayList<>();
    AlarmLevel candidate = determineCandidate(config, value);

    if (candidate == null) {
      pendingLevel = null;
      pendingTimer = 0.0;
      if (activeLevel != null && isClearedByValue(config, value, activeLevel)) {
        events.add(AlarmEvent.cleared(source, activeLevel, currentTime, value));
        clearActiveInternal();
      }
      return events;
    }

    if (activeLevel == null) {
      handlePending(config, candidate, dt, currentTime, source, events);
      return events;
    }

    if (candidate == activeLevel) {
      pendingLevel = null;
      pendingTimer = 0.0;
      return events;
    }

    // AlarmLevel uses the sign for direction and the magnitude for severity. Compare severity
    // within one direction only, preserving the existing ordering for jumps across the normal band.
    boolean escalating = candidate.getDirection() == activeLevel.getDirection()
        ? Math.abs(candidate.getPriority()) > Math.abs(activeLevel.getPriority())
        : candidate.getPriority() > activeLevel.getPriority();
    if (escalating) {
      // Escalating to a more severe level
      handlePending(config, candidate, dt, currentTime, source, events);
    } else if (isClearedByValue(config, value, activeLevel)) {
      events.add(AlarmEvent.cleared(source, activeLevel, currentTime, value));
      clearActiveInternal();
      handlePending(config, candidate, dt, currentTime, source, events);
    } else {
      pendingLevel = null;
      pendingTimer = 0.0;
    }

    return events;
  }

  /**
   * Accumulates the pending alarm delay and activates the candidate when the delay is met.
   *
   * @param config alarm configuration
   * @param candidate alarm level being considered
   * @param dt simulation time step
   * @param currentTime simulation time of the evaluation
   * @param source originating measurement name
   * @param events events produced by the evaluation
   */
  private void handlePending(AlarmConfig config, AlarmLevel candidate, double dt, double currentTime, String source,
      List<AlarmEvent> events) {
    if (pendingLevel != candidate) {
      pendingLevel = candidate;
      pendingTimer = 0.0;
    }
    pendingTimer += Math.max(0.0, dt);
    if (pendingTimer >= config.getDelay()) {
      if (activeLevel != null) {
        events.add(AlarmEvent.cleared(source, activeLevel, currentTime, lastValue));
      }
      activeLevel = candidate;
      acknowledged = false;
      events.add(AlarmEvent.activated(source, candidate, currentTime, lastValue));
      pendingLevel = null;
      pendingTimer = 0.0;
    }
  }

  /**
   * Determines the most severe configured level exceeded by a measurement.
   *
   * @param config alarm configuration
   * @param value measured value
   * @return exceeded alarm level, or {@code null} when no limit is exceeded
   */
  private AlarmLevel determineCandidate(AlarmConfig config, double value) {
    if (config.getHighHighLimit() != null && value >= config.getHighHighLimit()) {
      return AlarmLevel.HIHI;
    }
    if (config.getHighLimit() != null && value >= config.getHighLimit()) {
      return AlarmLevel.HI;
    }
    if (config.getLowLowLimit() != null && value <= config.getLowLowLimit()) {
      return AlarmLevel.LOLO;
    }
    if (config.getLowLimit() != null && value <= config.getLowLimit()) {
      return AlarmLevel.LO;
    }
    return null;
  }

  /**
   * Checks whether a measurement has crossed the active level's limit by its deadband.
   *
   * @param config alarm configuration
   * @param value measured value
   * @param level active alarm level
   * @return {@code true} if the active alarm should clear
   */
  private boolean isClearedByValue(AlarmConfig config, double value, AlarmLevel level) {
    double deadband = config.getDeadband();
    switch (level) {
    case HIHI:
      return config.getHighHighLimit() == null || value <= config.getHighHighLimit() - deadband;
    case HI:
      return config.getHighLimit() == null || value <= config.getHighLimit() - deadband;
    case LOLO:
      return config.getLowLowLimit() == null || value >= config.getLowLowLimit() + deadband;
    case LO:
      return config.getLowLimit() == null || value >= config.getLowLimit() + deadband;
    default:
      return true;
    }
  }

  /**
   * Clears active and pending alarm state without changing the last measurement.
   */
  private void clearActiveInternal() {
    activeLevel = null;
    acknowledged = false;
    pendingLevel = null;
    pendingTimer = 0.0;
  }

  /**
   * Stores the most recently evaluated value and its simulation time.
   *
   * @param value measured value
   * @param time simulation time of the measurement
   */
  private void updateLast(double value, double time) {
    lastValue = value;
    lastUpdateTime = time;
  }

  /**
   * Resets the alarm state to its initial normal condition.
   */
  public void reset() {
    clearActiveInternal();
    lastValue = Double.NaN;
    lastUpdateTime = Double.NaN;
  }

  /**
   * Returns the currently active alarm level, or {@code null} if no alarm is active.
   *
   * @return active alarm level
   */
  public AlarmLevel getActiveLevel() {
    return activeLevel;
  }

  /**
   * Indicates whether an alarm is currently active.
   *
   * @return {@code true} if an alarm is active
   */
  public boolean isActive() {
    return activeLevel != null;
  }

  /**
   * Indicates whether the active alarm has been acknowledged.
   *
   * @return {@code true} if the alarm is acknowledged
   */
  public boolean isAcknowledged() {
    return acknowledged;
  }

  /**
   * Returns the last measured value supplied to {@link #evaluate(AlarmConfig, double, double, double, String)}.
   *
   * @return last measured value
   */
  public double getLastValue() {
    return lastValue;
  }

  /**
   * Returns the simulation time of the last evaluation.
   *
   * @return time of last update
   */
  public double getLastUpdateTime() {
    return lastUpdateTime;
  }

  /**
   * Acknowledges the active alarm if one exists.
   *
   * @param source name of the originating measurement
   * @param currentTime simulation time
   * @return acknowledgement event, or {@code null} if nothing was acknowledged
   */
  public AlarmEvent acknowledge(String source, double currentTime) {
    if (activeLevel != null && !acknowledged) {
      acknowledged = true;
      return AlarmEvent.acknowledged(source, activeLevel, currentTime, lastValue);
    }
    return null;
  }

  /**
   * Creates a snapshot description of the currently active alarm, or {@code null} if there is no active alarm.
   *
   * @param source name of originating measurement
   * @return snapshot or {@code null}
   */
  public AlarmStatusSnapshot snapshot(String source) {
    if (!isActive()) {
      return null;
    }
    return new AlarmStatusSnapshot(source, activeLevel, acknowledged, lastValue, lastUpdateTime);
  }

  /**
   * Shelves (suppresses) this alarm point indefinitely. While shelved, no alarm events are generated during evaluation.
   * The underlying measurement continues to be tracked.
   *
   * @param reason operator-provided reason for shelving
   */
  public void shelve(String reason) {
    this.shelved = true;
    this.shelveExpiry = Double.NaN;
    this.shelveReason = reason == null ? "" : reason;
  }

  /**
   * Shelves this alarm point until the specified simulation time. After expiry, normal alarm evaluation resumes
   * automatically.
   *
   * @param reason operator-provided reason for shelving
   * @param expiryTime simulation time when shelving expires
   */
  public void shelve(String reason, double expiryTime) {
    this.shelved = true;
    this.shelveExpiry = expiryTime;
    this.shelveReason = reason == null ? "" : reason;
  }

  /**
   * Removes the alarm shelve, resuming normal alarm evaluation.
   */
  public void unshelve() {
    this.shelved = false;
    this.shelveExpiry = Double.NaN;
    this.shelveReason = "";
  }

  /**
   * Returns whether this alarm point is currently shelved.
   *
   * @return {@code true} if shelved
   */
  public boolean isShelved() {
    return shelved;
  }

  /**
   * Returns the reason given when the alarm was shelved.
   *
   * @return shelve reason or empty string
   */
  public String getShelveReason() {
    return shelveReason;
  }

  /**
   * Returns the simulation time when the shelve expires, or {@code Double.NaN} if indefinite.
   *
   * @return shelve expiry time
   */
  public double getShelveExpiry() {
    return shelveExpiry;
  }

  /**
   * Creates an independent value copy for transient rollback.
   *
   * @return copy containing all alarm transition and shelving state
   */
  public AlarmState copy() {
    AlarmState copy = new AlarmState();
    copy.activeLevel = activeLevel;
    copy.acknowledged = acknowledged;
    copy.pendingLevel = pendingLevel;
    copy.pendingTimer = pendingTimer;
    copy.lastValue = lastValue;
    copy.lastUpdateTime = lastUpdateTime;
    copy.shelved = shelved;
    copy.shelveExpiry = shelveExpiry;
    copy.shelveReason = shelveReason;
    return copy;
  }

  /**
   * Restores a previously captured alarm value to this same object instance.
   *
   * @param snapshot alarm state returned by {@link #copy()}
   */
  public void restore(AlarmState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Alarm state snapshot cannot be null");
    }
    activeLevel = snapshot.activeLevel;
    acknowledged = snapshot.acknowledged;
    pendingLevel = snapshot.pendingLevel;
    pendingTimer = snapshot.pendingTimer;
    lastValue = snapshot.lastValue;
    lastUpdateTime = snapshot.lastUpdateTime;
    shelved = snapshot.shelved;
    shelveExpiry = snapshot.shelveExpiry;
    shelveReason = snapshot.shelveReason;
  }

}
