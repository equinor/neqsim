package neqsim.process.controllerdevice.structure;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import neqsim.process.ProcessElementInterface;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.measurementdevice.TransientMeasurementDevice;

/**
 * Feed-forward control structure combining a feedback-controller response with a measured disturbance contribution.
 *
 * <p>
 * The feed-forward gain is caller-declared in controller-output units per disturbance-measurement unit. This structure
 * performs no unit conversion, clamping, actuator travel, or safety-function logic.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public class FeedForwardControllerStructure extends ControlStructureBaseClass
    implements TransientStateParticipant<FeedForwardControllerStructure.FeedForwardControllerState> {
  private static final long serialVersionUID = 1000L;

  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();

  private ControllerDeviceInterface feedbackController;
  private MeasurementDeviceInterface disturbanceMeasurement;
  private double feedForwardGain = 0.0;
  private double output = 0.0;
  private boolean isActive = true;
  private UUID lastPhysicalStepIdentifier;

  /**
   * Create a feed-forward control structure.
   *
   * @param feedbackController feedback controller
   * @param disturbanceMeasurement measurement providing disturbance signal
   */
  @SuppressFBWarnings(value = "CT_CONSTRUCTOR_THROW", justification = "This convenience constructor delegates mandatory live-binding validation to the named constructor")
  public FeedForwardControllerStructure(ControllerDeviceInterface feedbackController,
      MeasurementDeviceInterface disturbanceMeasurement) {
    this("Feed-Forward Controller Structure", feedbackController, disturbanceMeasurement);
  }

  /**
   * Create a named feed-forward control structure.
   *
   * @param name process identity shown in diagnostics and reports
   * @param feedbackController feedback controller
   * @param disturbanceMeasurement measurement providing disturbance signal
   */
  @SuppressFBWarnings(value = {"CT_CONSTRUCTOR_THROW",
      "EI_EXPOSE_REP2"}, justification = "The structure must retain the exact registered controller and measurement identities and rejects missing mandatory bindings before publication")
  public FeedForwardControllerStructure(String name, ControllerDeviceInterface feedbackController,
      MeasurementDeviceInterface disturbanceMeasurement) {
    super(name);
    if (feedbackController == null || disturbanceMeasurement == null) {
      throw new IllegalArgumentException("Feed-forward controller and disturbance measurement must be non-null");
    }
    this.feedbackController = feedbackController;
    this.disturbanceMeasurement = disturbanceMeasurement;
  }

  /**
   * Set the disturbance gain in controller-output units per declared disturbance-measurement unit.
   *
   * <p>
   * The legacy direct-execution path retains historical permissiveness. The UUID-aware physical-step path rejects a
   * non-finite gain before publishing a completed step.
   * </p>
   *
   * @param gain feed-forward gain
   */
  public void setFeedForwardGain(double gain) {
    this.feedForwardGain = gain;
  }

  /**
   * Get the configured disturbance gain.
   *
   * @return gain in controller-output units per disturbance-measurement unit
   */
  public double getFeedForwardGain() {
    return feedForwardGain;
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt) {
    if (!isActive) {
      return;
    }

    feedbackController.runTransient(feedbackController.getResponse(), dt);
    output = feedbackController.getResponse() + feedForwardGain * disturbanceMeasurement.getMeasuredValue();
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID physicalStepIdentifier) {
    if (physicalStepIdentifier == null) {
      throw new IllegalArgumentException("Feed-forward physical-step identifier must not be null");
    }
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Feed-forward timestep must be finite and positive: " + dt);
    }
    if (physicalStepIdentifier.equals(lastPhysicalStepIdentifier)) {
      return;
    }
    if (!isActive) {
      lastPhysicalStepIdentifier = physicalStepIdentifier;
      return;
    }
    if (!Double.isFinite(feedForwardGain)) {
      throw new IllegalStateException("Feed-forward gain must be finite");
    }

    feedbackController.runTransient(feedbackController.getResponse(), dt, physicalStepIdentifier);
    double feedbackOutput = feedbackController.getResponse();
    if (!Double.isFinite(feedbackOutput)) {
      throw new IllegalStateException("Feed-forward feedback controller produced a non-finite output");
    }
    double disturbanceValue = readPhysicalStepMeasurement(physicalStepIdentifier);
    if (!Double.isFinite(disturbanceValue)) {
      throw new IllegalStateException("Feed-forward disturbance measurement must be finite");
    }
    double combinedOutput = feedbackOutput + feedForwardGain * disturbanceValue;
    if (!Double.isFinite(combinedOutput)) {
      throw new IllegalStateException("Feed-forward combined output must be finite");
    }
    output = combinedOutput;
    lastPhysicalStepIdentifier = physicalStepIdentifier;
  }

  /**
   * Read the scan-held disturbance when available, otherwise preserve the direct measurement path.
   *
   * @param physicalStepIdentifier current physical-step identity
   * @return disturbance value used for this scan
   */
  private double readPhysicalStepMeasurement(UUID physicalStepIdentifier) {
    if (disturbanceMeasurement instanceof TransientMeasurementDevice) {
      TransientMeasurementDevice sampled = (TransientMeasurementDevice) disturbanceMeasurement;
      if (sampled.hasTransientSample(physicalStepIdentifier)) {
        return sampled.getTransientSample();
      }
    }
    return disturbanceMeasurement.getMeasuredValue();
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasRunTransient(UUID physicalStepIdentifier) {
    return physicalStepIdentifier != null && physicalStepIdentifier.equals(lastPhysicalStepIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  public Collection<ProcessElementInterface> getManagedProcessElements() {
    List<ProcessElementInterface> dependencies = new ArrayList<ProcessElementInterface>();
    Set<ProcessElementInterface> seen = Collections
        .newSetFromMap(new IdentityHashMap<ProcessElementInterface, Boolean>());
    addManagedDependency(dependencies, seen, feedbackController.getTransmitter());
    addManagedDependency(dependencies, seen, feedbackController);
    addManagedDependency(dependencies, seen, disturbanceMeasurement);
    return Collections.unmodifiableList(dependencies);
  }

  /**
   * Add one non-null managed dependency once by Java identity.
   *
   * @param dependencies ordered destination collection
   * @param seen identity set used for coalescing
   * @param dependency candidate dependency
   */
  private static void addManagedDependency(List<ProcessElementInterface> dependencies,
      Set<ProcessElementInterface> seen, ProcessElementInterface dependency) {
    if (dependency != null && seen.add(dependency)) {
      dependencies.add(dependency);
    }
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
    return "control-structure:feed-forward:" + transientStateParticipantId;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != FeedForwardControllerStructure.class) {
      return "feed-forward-controller-structure subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public FeedForwardControllerState captureTransientState() {
    return new FeedForwardControllerState(getTransientStateIdentity(), getName(), getTagNumber(), feedbackController,
        disturbanceMeasurement, feedForwardGain, output, isActive, lastPhysicalStepIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "Rollback must restore the exact registered controller and measurement identities captured by the transaction")
  public void restoreTransientState(FeedForwardControllerState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Feed-forward transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException(
          "Feed-forward snapshot identity does not match " + getTransientStateIdentity());
    }
    setName(snapshot.name);
    setTagNumber(snapshot.tagNumber);
    feedbackController = snapshot.feedbackController;
    disturbanceMeasurement = snapshot.disturbanceMeasurement;
    feedForwardGain = snapshot.feedForwardGain;
    output = snapshot.output;
    isActive = snapshot.active;
    lastPhysicalStepIdentifier = snapshot.lastPhysicalStepIdentifier;
  }

  /**
   * Immutable feed-forward rollback point.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class FeedForwardControllerState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final String name;
    private final String tagNumber;
    private final ControllerDeviceInterface feedbackController;
    private final MeasurementDeviceInterface disturbanceMeasurement;
    private final double feedForwardGain;
    private final double output;
    private final boolean active;
    private final UUID lastPhysicalStepIdentifier;

    /**
     * Create an immutable feed-forward rollback point.
     *
     * @param stateIdentity stable participant identity
     * @param name structure name
     * @param tagNumber structure tag
     * @param feedbackController exact feedback-controller binding
     * @param disturbanceMeasurement exact disturbance-measurement binding
     * @param feedForwardGain configured gain
     * @param output published combined output
     * @param active active flag
     * @param lastPhysicalStepIdentifier last completed physical step
     */
    private FeedForwardControllerState(String stateIdentity, String name, String tagNumber,
        ControllerDeviceInterface feedbackController, MeasurementDeviceInterface disturbanceMeasurement,
        double feedForwardGain, double output, boolean active, UUID lastPhysicalStepIdentifier) {
      this.stateIdentity = stateIdentity;
      this.name = name;
      this.tagNumber = tagNumber;
      this.feedbackController = feedbackController;
      this.disturbanceMeasurement = disturbanceMeasurement;
      this.feedForwardGain = feedForwardGain;
      this.output = output;
      this.active = active;
      this.lastPhysicalStepIdentifier = lastPhysicalStepIdentifier;
    }
  }
}
