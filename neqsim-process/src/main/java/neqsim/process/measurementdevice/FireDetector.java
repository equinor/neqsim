package neqsim.process.measurementdevice;

import java.io.Serializable;
import java.util.UUID;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Fire Detector instrument for fire detection and alarm systems.
 *
 * <p>
 * A fire detector is a binary sensor that detects the presence of fire. It can be used in emergency shutdown (ESD)
 * systems where multiple fire detectors may need to activate before triggering an ESD response (voting logic).
 *
 * <p>
 * Key features:
 * <ul>
 * <li>Binary state: fire detected (active) or no fire detected (inactive)</li>
 * <li>Can be configured with detection threshold and delay</li>
 * <li>Measured value: 1.0 when fire detected, 0.0 when no fire</li>
 * <li>Supports alarm configuration for logging and escalation</li>
 * <li>Reset capability for testing and normal operation restoration</li>
 * </ul>
 *
 * <p>
 * Typical usage in ESD system with voting logic:
 *
 * <pre>
 * // Create fire detectors
 * FireDetector fireDetector1 = new FireDetector("FD-101");
 * FireDetector fireDetector2 = new FireDetector("FD-102");
 *
 * // Configure alarm thresholds
 * AlarmConfig alarmConfig = AlarmConfig.builder().highLimit(0.5).delay(1.0).unit("binary").build();
 * fireDetector1.setAlarmConfig(alarmConfig);
 * fireDetector2.setAlarmConfig(alarmConfig);
 *
 * // Simulate fire detection
 * fireDetector1.detectFire();
 * fireDetector2.detectFire();
 *
 * // Check detector states
 * if (fireDetector1.isFireDetected() &amp;&amp; fireDetector2.isFireDetected()) {
 *   // Two fire alarms - activate ESD
 *   esdSystem.activate();
 * }
 *
 * // After emergency is resolved
 * fireDetector1.reset();
 * fireDetector2.reset();
 * </pre>
 *
 * <p>
 * A concrete local detector registered in a process participates in transient-step transactions. Rollback restores the
 * fire latch, signal/configuration and inherited alarm/measurement state. Subclasses and online-signal bindings remain
 * fail-closed.
 *
 * <p>
 * Physical-step sampling is additive and disabled by default. When enabled, each unique physical-step identifier
 * advances consecutive above-threshold confirmation time once. The detector latches when that time reaches the declared
 * detection delay and remains latched until {@link #reset()}. The latched binary state then passes through inherited
 * fault, noise, filter and discrete-delay processing. The signal level is an external or synthetic local input; this
 * class does not calculate fire growth, transport or detector coverage.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class FireDetector extends MeasurementDeviceBaseClass
    implements TransientMeasurementDevice, TransientStateParticipant<FireDetector.FireDetectorState> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();
  /** Whether process transient execution samples this detector once per physical step. */
  private boolean transientSamplingEnabled = false;
  /** Physical-step identity associated with the held sample. */
  private UUID lastTransientSampleIdentifier;
  /** Held conditioned detector output in {@link #transientSampleUnit}. */
  private double transientSampleValue = Double.NaN;
  /** Unit associated with the held detector output. */
  private String transientSampleUnit = "";
  /** Consecutive above-threshold physical duration accumulated before latching, in seconds. */
  private double transientConfirmationElapsed = 0.0;

  /** Indicates if fire is currently detected. */
  private boolean fireDetected = false;

  /** Detection threshold (0.0 to 1.0, where 1.0 means fire confirmed). */
  private double detectionThreshold = 0.5;

  /** Detection delay in seconds (time to confirm fire before alarm). */
  private double detectionDelay = 0.0;

  /** Current signal level (simulates IR/UV sensor reading). */
  private double signalLevel = 0.0;

  /** Detector location/zone identifier. */
  private String location = "";

  /**
   * Constructor for FireDetector.
   *
   * @param name name of fire detector
   */
  public FireDetector(String name) {
    super(name, "binary"); // Unit is "binary" (0 or 1)
    setMaximumValue(1.0);
    setMinimumValue(0.0);
  }

  /**
   * Constructor for FireDetector with location.
   *
   * @param name name of fire detector
   * @param location location or zone where detector is installed
   */
  public FireDetector(String name, String location) {
    this(name);
    this.location = location;
  }

  /**
   * Simulates fire detection - activates the detector.
   *
   * <p>
   * In real applications, this would be triggered by actual sensor readings (IR, UV, heat, smoke). For simulation
   * purposes, this method directly sets the fire detected state.
   * </p>
   */
  public void detectFire() {
    this.signalLevel = 1.0;
    if (!transientSamplingEnabled) {
      this.fireDetected = true;
    }
  }

  /**
   * Sets a partial signal level (for testing gradual detection).
   *
   * <p>
   * If signal level exceeds detection threshold, fire is considered detected.
   * </p>
   *
   * @param level signal level between 0.0 (no fire) and 1.0 (confirmed fire)
   */
  public void setSignalLevel(double level) {
    this.signalLevel = Math.max(0.0, Math.min(1.0, level));
    if (!transientSamplingEnabled) {
      this.fireDetected = (this.signalLevel >= this.detectionThreshold);
    }
  }

  /**
   * Resets the detector to inactive (no fire detected) state.
   *
   * <p>
   * This simulates detector reset after emergency is resolved or for testing purposes.
   * </p>
   */
  public void reset() {
    this.fireDetected = false;
    this.signalLevel = 0.0;
    clearTransientSample();
  }

  /**
   * Checks if fire is currently detected.
   *
   * @return true if fire is detected
   */
  public boolean isFireDetected() {
    return fireDetected;
  }

  /**
   * Gets the current signal level.
   *
   * @return signal level between 0.0 and 1.0
   */
  public double getSignalLevel() {
    return signalLevel;
  }

  /**
   * Sets the detection threshold.
   *
   * @param threshold threshold level (0.0 to 1.0) above which fire is confirmed
   */
  public void setDetectionThreshold(double threshold) {
    this.detectionThreshold = Math.max(0.0, Math.min(1.0, threshold));
  }

  /**
   * Gets the detection threshold.
   *
   * @return detection threshold level
   */
  public double getDetectionThreshold() {
    return detectionThreshold;
  }

  /**
   * Sets the detection delay.
   *
   * @param delay delay in seconds before confirming fire alarm
   */
  public void setDetectionDelay(double delay) {
    this.detectionDelay = Math.max(0.0, delay);
  }

  /**
   * Gets the detection delay.
   *
   * @return detection delay in seconds
   */
  public double getDetectionDelay() {
    return detectionDelay;
  }

  /** {@inheritDoc} */
  @Override
  public void setTransientSamplingEnabled(boolean enabled) {
    if (enabled != transientSamplingEnabled) {
      clearTransientSample();
      if (enabled) {
        fireDetected = false;
      } else {
        fireDetected = Double.isFinite(signalLevel) && signalLevel >= detectionThreshold;
      }
    }
    transientSamplingEnabled = enabled;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isTransientSamplingEnabled() {
    return transientSamplingEnabled;
  }

  /** {@inheritDoc} */
  @Override
  public void sampleTransient(double dt, UUID physicalStepIdentifier) {
    if (!transientSamplingEnabled) {
      return;
    }
    if (physicalStepIdentifier == null) {
      throw new IllegalArgumentException("Fire-detector physical-step identifier must not be null");
    }
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Fire-detector sample interval must be finite and positive: " + dt);
    }
    if (physicalStepIdentifier.equals(lastTransientSampleIdentifier)) {
      return;
    }
    validateTransientConfiguration();

    boolean nextFireDetected = fireDetected;
    double nextConfirmationElapsed = transientConfirmationElapsed;
    if (!nextFireDetected) {
      if (signalLevel >= detectionThreshold) {
        nextConfirmationElapsed += dt;
        nextFireDetected = nextConfirmationElapsed >= detectionDelay;
      } else {
        nextConfirmationElapsed = 0.0;
      }
    }
    double nextSample = applySignalModifiers(nextFireDetected ? 1.0 : 0.0, dt);

    fireDetected = nextFireDetected;
    transientConfirmationElapsed = nextConfirmationElapsed;
    transientSampleValue = nextSample;
    transientSampleUnit = "binary";
    lastTransientSampleIdentifier = physicalStepIdentifier;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasTransientSample(UUID physicalStepIdentifier) {
    return physicalStepIdentifier != null && physicalStepIdentifier.equals(lastTransientSampleIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  public double getTransientSample(String requestedUnit) {
    if (lastTransientSampleIdentifier == null || !Double.isFinite(transientSampleValue)) {
      throw new IllegalStateException("Fire detector has no held physical-step sample");
    }
    if (requestedUnit == null || requestedUnit.trim().isEmpty() || "binary".equalsIgnoreCase(requestedUnit.trim())) {
      return transientSampleValue;
    }
    throw new IllegalArgumentException(
        "Fire detector " + getName() + " does not support held-sample unit '" + requestedUnit + "'");
  }

  /**
   * Returns consecutive above-threshold physical duration accumulated before confirmation.
   *
   * @return confirmation duration in seconds
   */
  public double getTransientConfirmationElapsed() {
    return transientConfirmationElapsed;
  }

  /**
   * Validates the opt-in physical-scan configuration before publishing a new sample.
   */
  private void validateTransientConfiguration() {
    if (!Double.isFinite(signalLevel) || signalLevel < 0.0 || signalLevel > 1.0) {
      throw new IllegalStateException("Fire-detector input signal must be finite and within [0, 1]");
    }
    if (!Double.isFinite(detectionThreshold) || detectionThreshold < 0.0 || detectionThreshold > 1.0) {
      throw new IllegalStateException("Fire-detector threshold must be finite and within [0, 1]");
    }
    if (!Double.isFinite(detectionDelay) || detectionDelay < 0.0) {
      throw new IllegalStateException("Fire-detector confirmation delay must be finite and non-negative");
    }
    if (getUnit() == null || !"binary".equalsIgnoreCase(getUnit().trim())) {
      throw new IllegalStateException("Fire-detector configured unit must be 'binary'");
    }
  }

  /**
   * Clears confirmation and held physical-scan state.
   */
  private void clearTransientSample() {
    lastTransientSampleIdentifier = null;
    transientSampleValue = Double.NaN;
    transientSampleUnit = "";
    transientConfirmationElapsed = 0.0;
  }

  /**
   * Sets the detector location.
   *
   * @param location location or zone identifier
   */
  public void setLocation(String location) {
    this.location = location;
  }

  /**
   * Gets the detector location.
   *
   * @return location or zone identifier
   */
  public String getLocation() {
    return location;
  }

  /**
   * Gets the measured value of the fire detector.
   *
   * <p>
   * Returns 1.0 if fire is detected, 0.0 if no fire detected.
   * </p>
   *
   * @return 1.0 if fire detected, 0.0 otherwise
   */
  @Override
  public double getMeasuredValue() {
    return fireDetected ? 1.0 : 0.0;
  }

  /**
   * Gets the measured value in the specified unit.
   *
   * <p>
   * Fire detector only supports "binary" unit. Returns 1.0 if fire detected, 0.0 otherwise.
   * </p>
   *
   * @param unit engineering unit (only "binary" or "" supported)
   * @return 1.0 if fire detected, 0.0 otherwise
   */
  @Override
  public double getMeasuredValue(String unit) {
    if (unit == null || unit.isEmpty() || unit.equalsIgnoreCase("binary")) {
      return getMeasuredValue();
    }
    throw new RuntimeException(new neqsim.util.exception.InvalidInputException(this, "getMeasuredValue", "unit",
        "FireDetector only supports 'binary' unit"));
  }

  /**
   * Displays the current state of the fire detector.
   */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    System.out.println("Fire Detector: " + getName());
    if (!location.isEmpty()) {
      System.out.println("  Location: " + location);
    }
    System.out.println("  State: " + (fireDetected ? "FIRE DETECTED" : "NO FIRE"));
    System.out.println("  Signal Level: " + String.format("%.2f", signalLevel));
    System.out.println("  Detection Threshold: " + String.format("%.2f", detectionThreshold));
    System.out.println("  Measured Value: " + getMeasuredValue());
  }

  /**
   * Gets a string representation of the fire detector state.
   *
   * @return string describing detector state
   */
  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append(getName()).append(" [Fire Detector");
    if (!location.isEmpty()) {
      sb.append(" @ ").append(location);
    }
    sb.append("] - State: ").append(fireDetected ? "FIRE DETECTED" : "NO FIRE");
    sb.append(", Signal: ").append(String.format("%.2f", signalLevel));
    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateParticipantId == null || transientStateParticipantId.trim().isEmpty()) {
      transientStateParticipantId = UUID.randomUUID().toString();
    }
    return "measurement:fire-detector:" + transientStateParticipantId;
  }

  /**
   * The snapshot is complete only for the concrete local fire detector.
   *
   * @return blocking diagnostic for descendants or external online-signal operation, otherwise {@code null}
   */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != FireDetector.class) {
      return "fire-detector subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    return getMeasurementTransientStateCoverageIssue();
  }

  /** {@inheritDoc} */
  @Override
  public FireDetectorState captureTransientState() {
    return new FireDetectorState(getTransientStateIdentity(), fireDetected, detectionThreshold, detectionDelay,
        signalLevel, location, transientSamplingEnabled, lastTransientSampleIdentifier, transientSampleValue,
        transientSampleUnit, transientConfirmationElapsed, captureMeasurementDeviceTransientState());
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(FireDetectorState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Fire-detector transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException(
          "Fire-detector snapshot identity does not match " + getTransientStateIdentity());
    }
    fireDetected = snapshot.fireDetected;
    detectionThreshold = snapshot.detectionThreshold;
    detectionDelay = snapshot.detectionDelay;
    signalLevel = snapshot.signalLevel;
    location = snapshot.location;
    transientSamplingEnabled = snapshot.transientSamplingEnabled;
    lastTransientSampleIdentifier = snapshot.lastTransientSampleIdentifier;
    transientSampleValue = snapshot.transientSampleValue;
    transientSampleUnit = snapshot.transientSampleUnit;
    transientConfirmationElapsed = snapshot.transientConfirmationElapsed;
    restoreMeasurementDeviceTransientState(snapshot.measurementState);
  }

  /** Immutable fire-detector rollback point. */
  public static final class FireDetectorState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final boolean fireDetected;
    private final double detectionThreshold;
    private final double detectionDelay;
    private final double signalLevel;
    private final String location;
    private final boolean transientSamplingEnabled;
    private final UUID lastTransientSampleIdentifier;
    private final double transientSampleValue;
    private final String transientSampleUnit;
    private final double transientConfirmationElapsed;
    private final MeasurementDeviceTransientState measurementState;

    private FireDetectorState(String stateIdentity, boolean fireDetected, double detectionThreshold,
        double detectionDelay, double signalLevel, String location, boolean transientSamplingEnabled,
        UUID lastTransientSampleIdentifier, double transientSampleValue, String transientSampleUnit,
        double transientConfirmationElapsed, MeasurementDeviceTransientState measurementState) {
      this.stateIdentity = stateIdentity;
      this.fireDetected = fireDetected;
      this.detectionThreshold = detectionThreshold;
      this.detectionDelay = detectionDelay;
      this.signalLevel = signalLevel;
      this.location = location;
      this.transientSamplingEnabled = transientSamplingEnabled;
      this.lastTransientSampleIdentifier = lastTransientSampleIdentifier;
      this.transientSampleValue = transientSampleValue;
      this.transientSampleUnit = transientSampleUnit;
      this.transientConfirmationElapsed = transientConfirmationElapsed;
      this.measurementState = measurementState;
    }
  }
}
