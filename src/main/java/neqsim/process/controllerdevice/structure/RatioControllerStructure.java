package neqsim.process.controllerdevice.structure;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.UUID;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import neqsim.process.ProcessElementInterface;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.measurementdevice.TransientMeasurementDevice;

/**
 * Ratio control structure adjusting a controller set-point such that the controlled variable maintains a specified
 * ratio to a reference measurement.
 *
 * @author esol
 */
public class RatioControllerStructure extends ControlStructureBaseClass
    implements TransientStateParticipant<RatioControllerStructure.RatioControllerState> {
  private static final long serialVersionUID = 1000L;
  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();

  private ControllerDeviceInterface controller;
  private MeasurementDeviceInterface ratioMeasurement;
  private double ratio = 1.0;
  private double output = 0.0;
  private boolean isActive = true;
  private UUID lastPhysicalStepIdentifier;

  /**
   * Create a ratio controller structure.
   *
   * @param controller feedback controller acting on the manipulated variable
   * @param ratioMeasurement measurement providing the base for the ratio
   */
  @SuppressFBWarnings(value = "CT_CONSTRUCTOR_THROW", justification = "Mandatory live process bindings are validated before the structure can be registered or published")
  public RatioControllerStructure(ControllerDeviceInterface controller, MeasurementDeviceInterface ratioMeasurement) {
    this("Ratio Controller Structure", controller, ratioMeasurement);
  }

  /**
   * Create a named ratio controller structure.
   *
   * @param name process identity shown in diagnostics and reports
   * @param controller feedback controller acting on the manipulated variable
   * @param ratioMeasurement measurement providing the base for the ratio
   */
  @SuppressFBWarnings(value = {"CT_CONSTRUCTOR_THROW",
      "EI_EXPOSE_REP2"}, justification = "The structure must retain the exact registered controller and measurement identities, and rejects missing mandatory bindings before publication")
  public RatioControllerStructure(String name, ControllerDeviceInterface controller,
      MeasurementDeviceInterface ratioMeasurement) {
    super(name);
    if (controller == null || ratioMeasurement == null) {
      throw new IllegalArgumentException("Ratio controller and reference measurement must be non-null");
    }
    this.controller = controller;
    this.ratioMeasurement = ratioMeasurement;
  }

  /**
   * Set desired ratio between controlled variable and reference measurement.
   *
   * @param ratio desired ratio
   */
  public void setRatio(double ratio) {
    this.ratio = ratio;
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt) {
    if (!isActive) {
      return;
    }

    double setpoint = ratio * ratioMeasurement.getMeasuredValue();
    controller.setControllerSetPoint(setpoint);
    controller.runTransient(controller.getResponse(), dt);
    output = controller.getResponse();
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID physicalStepIdentifier) {
    if (physicalStepIdentifier == null) {
      throw new IllegalArgumentException("Ratio-control physical-step identifier must not be null");
    }
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Ratio-control timestep must be finite and positive: " + dt);
    }
    if (physicalStepIdentifier.equals(lastPhysicalStepIdentifier)) {
      return;
    }
    if (!isActive) {
      lastPhysicalStepIdentifier = physicalStepIdentifier;
      return;
    }
    if (!Double.isFinite(ratio)) {
      throw new IllegalStateException("Ratio-control multiplier must be finite");
    }

    double measurementValue = readPhysicalStepMeasurement(physicalStepIdentifier);
    if (!Double.isFinite(measurementValue)) {
      throw new IllegalStateException("Ratio-control reference measurement must be finite");
    }
    double setpoint = ratio * measurementValue;
    if (!Double.isFinite(setpoint)) {
      throw new IllegalStateException("Ratio-control setpoint must be finite");
    }
    controller.setControllerSetPoint(setpoint);
    controller.runTransient(controller.getResponse(), dt, physicalStepIdentifier);
    output = controller.getResponse();
    if (!Double.isFinite(output)) {
      throw new IllegalStateException("Ratio controller produced a non-finite output");
    }
    lastPhysicalStepIdentifier = physicalStepIdentifier;
  }

  /**
   * Reads the held sample for this step when the reference device exposes one, otherwise preserves the direct-read
   * legacy path.
   *
   * @param physicalStepIdentifier current physical-step identity
   * @return reference signal used for the setpoint calculation
   */
  private double readPhysicalStepMeasurement(UUID physicalStepIdentifier) {
    if (ratioMeasurement instanceof TransientMeasurementDevice) {
      TransientMeasurementDevice sampled = (TransientMeasurementDevice) ratioMeasurement;
      if (sampled.hasTransientSample(physicalStepIdentifier)) {
        return sampled.getTransientSample();
      }
    }
    return ratioMeasurement.getMeasuredValue();
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasRunTransient(UUID physicalStepIdentifier) {
    return physicalStepIdentifier != null && physicalStepIdentifier.equals(lastPhysicalStepIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  public Collection<ProcessElementInterface> getManagedProcessElements() {
    return Collections.unmodifiableList(Arrays.<ProcessElementInterface>asList(ratioMeasurement, controller));
  }

  /** {@inheritDoc} */
  @Override
  public double getOutput() {
    return output;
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

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateParticipantId == null || transientStateParticipantId.trim().isEmpty()) {
      transientStateParticipantId = UUID.randomUUID().toString();
    }
    return "control-structure:ratio:" + transientStateParticipantId;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != RatioControllerStructure.class) {
      return "ratio-controller-structure subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public RatioControllerState captureTransientState() {
    return new RatioControllerState(getTransientStateIdentity(), getName(), getTagNumber(), controller,
        ratioMeasurement, ratio, output, isActive, lastPhysicalStepIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "Rollback must restore the exact registered controller and measurement identities captured by the transaction")
  public void restoreTransientState(RatioControllerState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Ratio-control transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException(
          "Ratio-control snapshot identity does not match " + getTransientStateIdentity());
    }
    setName(snapshot.name);
    setTagNumber(snapshot.tagNumber);
    controller = snapshot.controller;
    ratioMeasurement = snapshot.ratioMeasurement;
    ratio = snapshot.ratio;
    output = snapshot.output;
    isActive = snapshot.active;
    lastPhysicalStepIdentifier = snapshot.lastPhysicalStepIdentifier;
  }

  /** Immutable ratio-control rollback point. */
  public static final class RatioControllerState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final String name;
    private final String tagNumber;
    private final ControllerDeviceInterface controller;
    private final MeasurementDeviceInterface ratioMeasurement;
    private final double ratio;
    private final double output;
    private final boolean active;
    private final UUID lastPhysicalStepIdentifier;

    private RatioControllerState(String stateIdentity, String name, String tagNumber,
        ControllerDeviceInterface controller, MeasurementDeviceInterface ratioMeasurement, double ratio, double output,
        boolean active, UUID lastPhysicalStepIdentifier) {
      this.stateIdentity = stateIdentity;
      this.name = name;
      this.tagNumber = tagNumber;
      this.controller = controller;
      this.ratioMeasurement = ratioMeasurement;
      this.ratio = ratio;
      this.output = output;
      this.active = active;
      this.lastPhysicalStepIdentifier = lastPhysicalStepIdentifier;
    }
  }
}
