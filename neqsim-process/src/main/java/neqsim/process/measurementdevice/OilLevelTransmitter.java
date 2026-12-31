package neqsim.process.measurementdevice;

import java.io.Serializable;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * OilLevelTransmitter class for measuring oil level in three-phase separators.
 *
 * <p>
 * This transmitter measures the total liquid level (water + oil) from the bottom of the separator. In a three-phase
 * separator, the oil phase floats on top of the water phase. The oil level represents the interface between the oil and
 * gas phases.
 * </p>
 *
 * <p>
 * To get the oil layer thickness, subtract the water level from the oil level: oilThickness = oilLevel - waterLevel
 * </p>
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class OilLevelTransmitter extends MeasurementDeviceBaseClass
    implements TransientMeasurementDevice, TransientStateParticipant<OilLevelTransmitter.OilLevelTransmitterState> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Class logger. */
  private static final Logger logger = LogManager.getLogger(OilLevelTransmitter.class);

  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();
  /** Whether process transient execution samples and holds one value per physical step. */
  private boolean transientSamplingEnabled = false;
  /** Physical-step identity associated with the held sample. */
  private UUID lastTransientSampleIdentifier;
  /** Held total-liquid height in metres. */
  private double transientSampleValue = Double.NaN;

  /** Three-phase separator carrying the measured total-liquid height. */
  protected ThreePhaseSeparator separator = null;

  /**
   * Constructor for OilLevelTransmitter.
   *
   * @param separator a {@link neqsim.process.equipment.separator.ThreePhaseSeparator} object
   */
  public OilLevelTransmitter(ThreePhaseSeparator separator) {
    this("OilLevelTransmitter", separator);
  }

  /**
   * Constructor for OilLevelTransmitter.
   *
   * @param name Name of OilLevelTransmitter
   * @param separator a {@link neqsim.process.equipment.separator.ThreePhaseSeparator} object
   */
  public OilLevelTransmitter(String name, ThreePhaseSeparator separator) {
    super(name, "m");
    if (separator == null) {
      throw new IllegalArgumentException("Oil level transmitter requires a three-phase separator");
    }
    this.separator = separator;
    this.setMaximumValue(separator.getMaxLiquidHeight());
    this.setMinimumValue(0.0);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    logger.info("measured oil level {} m", separator.getOilLevel());
  }

  /** {@inheritDoc} */
  @Override
  public double getMeasuredValue(String unit) {
    return convertHeight(separator.getOilLevel(), unit, "getMeasuredValue");
  }

  /** {@inheritDoc} */
  @Override
  public void setTransientSamplingEnabled(boolean enabled) {
    transientSamplingEnabled = enabled;
    if (!enabled) {
      lastTransientSampleIdentifier = null;
      transientSampleValue = Double.NaN;
    }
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
      throw new IllegalArgumentException("Oil-level physical-step identifier must not be null");
    }
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Oil-level sample interval must be finite and positive: " + dt);
    }
    if (physicalStepIdentifier.equals(lastTransientSampleIdentifier)) {
      return;
    }
    transientSampleValue = applySignalModifiers(separator.getOilLevel(), dt);
    lastTransientSampleIdentifier = physicalStepIdentifier;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasTransientSample(UUID physicalStepIdentifier) {
    return transientSamplingEnabled && physicalStepIdentifier != null
        && physicalStepIdentifier.equals(lastTransientSampleIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  public double getTransientSample(String unit) {
    if (lastTransientSampleIdentifier == null || !Double.isFinite(transientSampleValue)) {
      throw new IllegalStateException("Oil level transmitter has no held physical-step sample");
    }
    return convertHeight(transientSampleValue, unit, "getTransientSample");
  }

  /**
   * Returns the three-phase separator whose oil level is measured.
   *
   * @return associated separator
   */
  public ThreePhaseSeparator getSeparator() {
    return separator;
  }

  /**
   * Get the thickness of the oil layer.
   *
   * @return oil layer thickness in meters (oilLevel - waterLevel)
   */
  public double getOilThickness() {
    return separator.getOilLevel() - separator.getWaterLevel();
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateParticipantId == null || transientStateParticipantId.trim().isEmpty()) {
      transientStateParticipantId = UUID.randomUUID().toString();
    }
    return "measurement:oil-level:" + transientStateParticipantId;
  }

  /**
   * The snapshot is complete only for the concrete local oil-level transmitter.
   *
   * @return blocking diagnostic for subclasses, invalid bindings or external operation, otherwise {@code null}
   */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != OilLevelTransmitter.class) {
      return "oil-level transmitter subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    if (separator == null) {
      return "oil-level transmitter must reference a ThreePhaseSeparator";
    }
    return getMeasurementTransientStateCoverageIssue();
  }

  /** {@inheritDoc} */
  @Override
  public OilLevelTransmitterState captureTransientState() {
    String coverageIssue = getTransientStateCoverageIssue();
    if (coverageIssue != null) {
      throw new IllegalStateException("Cannot capture oil-level transmitter '" + getName() + "': " + coverageIssue);
    }
    return new OilLevelTransmitterState(getTransientStateIdentity(), separator,
        captureMeasurementDeviceTransientState(), transientSamplingEnabled, lastTransientSampleIdentifier,
        transientSampleValue);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(OilLevelTransmitterState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Oil-level transmitter transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException(
          "Oil-level transmitter snapshot identity does not match " + getTransientStateIdentity());
    }
    separator = snapshot.separator;
    restoreMeasurementDeviceTransientState(snapshot.measurementState);
    transientSamplingEnabled = snapshot.transientSamplingEnabled;
    lastTransientSampleIdentifier = snapshot.lastTransientSampleIdentifier;
    transientSampleValue = snapshot.transientSampleValue;
  }

  /**
   * Converts a height to the requested unit.
   *
   * @param heightM height above the vessel bottom in metres
   * @param unit "m" or an empty text for metres, or "fraction" for the part of the maximum liquid height of the vessel
   * @param method method name for diagnostics
   * @return converted height
   */
  private double convertHeight(double heightM, String unit, String method) {
    if (unit != null && (unit.equalsIgnoreCase("m") || unit.isEmpty())) {
      return heightM;
    }
    if (unit != null && unit.equalsIgnoreCase("fraction")) {
      return heightM / separator.getMaxLiquidHeight();
    }
    throw new RuntimeException(
        new neqsim.util.exception.InvalidInputException(this, method, "unit", "supports \"m\", \"\" or \"fraction\""));
  }

  /** Immutable oil-level-transmitter rollback point. */
  public static final class OilLevelTransmitterState implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    private final String stateIdentity;
    private final ThreePhaseSeparator separator;
    private final MeasurementDeviceTransientState measurementState;
    private final boolean transientSamplingEnabled;
    private final UUID lastTransientSampleIdentifier;
    private final double transientSampleValue;

    /**
     * Creates an immutable rollback snapshot.
     *
     * @param stateIdentity stable participant identity
     * @param separator associated three-phase separator
     * @param measurementState base measurement-device state
     * @param transientSamplingEnabled whether physical-step sampling is enabled
     * @param lastTransientSampleIdentifier held-sample physical-step identity
     * @param transientSampleValue held total-liquid height in metres
     */
    private OilLevelTransmitterState(String stateIdentity, ThreePhaseSeparator separator,
        MeasurementDeviceTransientState measurementState, boolean transientSamplingEnabled,
        UUID lastTransientSampleIdentifier, double transientSampleValue) {
      this.stateIdentity = stateIdentity;
      this.separator = separator;
      this.measurementState = measurementState;
      this.transientSamplingEnabled = transientSamplingEnabled;
      this.lastTransientSampleIdentifier = lastTransientSampleIdentifier;
      this.transientSampleValue = transientSampleValue;
    }
  }
}
