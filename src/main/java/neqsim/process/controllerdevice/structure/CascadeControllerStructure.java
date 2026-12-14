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

/**
 * Cascade control structure where a primary controller sets the set-point of a secondary controller. The output from
 * the secondary controller becomes the final control signal applied to the process.
 *
 * @author esol
 * @version 1.0
 */
public class CascadeControllerStructure extends ControlStructureBaseClass
    implements TransientStateParticipant<CascadeControllerStructure.CascadeControllerState> {
  private static final long serialVersionUID = 1000L;

  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();

  private ControllerDeviceInterface primaryController;
  private ControllerDeviceInterface secondaryController;
  private double output = 0.0;
  private boolean isActive = true;
  private UUID lastPhysicalStepIdentifier;

  /**
   * Create a cascade control structure.
   *
   * @param primaryController outer loop controller
   * @param secondaryController inner loop controller
   */
  @SuppressFBWarnings(value = {"CT_CONSTRUCTOR_THROW",
      "EI_EXPOSE_REP2"}, justification = "The structure must retain the exact registered controller identities and rejects missing or aliased mandatory bindings before publication")
  public CascadeControllerStructure(ControllerDeviceInterface primaryController,
      ControllerDeviceInterface secondaryController) {
    this("Cascade Controller Structure", primaryController, secondaryController);
  }

  /**
   * Create a named cascade control structure.
   *
   * @param name process identity shown in diagnostics and reports
   * @param primaryController outer loop controller
   * @param secondaryController inner loop controller
   */
  @SuppressFBWarnings(value = {"CT_CONSTRUCTOR_THROW",
      "EI_EXPOSE_REP2"}, justification = "The structure must retain the exact registered controller identities and rejects missing or aliased mandatory bindings before publication")
  public CascadeControllerStructure(String name, ControllerDeviceInterface primaryController,
      ControllerDeviceInterface secondaryController) {
    super(name);
    if (primaryController == null || secondaryController == null) {
      throw new IllegalArgumentException("Cascade primary and secondary controllers must be non-null");
    }
    if (primaryController == secondaryController) {
      throw new IllegalArgumentException("Cascade primary and secondary controllers must be distinct objects");
    }
    this.primaryController = primaryController;
    this.secondaryController = secondaryController;
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt) {
    if (!isActive) {
      return;
    }

    // Run primary controller first
    primaryController.runTransient(primaryController.getResponse(), dt);

    // Use primary response as set-point for the secondary controller
    secondaryController.setControllerSetPoint(primaryController.getResponse());

    // Run secondary controller to obtain final output
    secondaryController.runTransient(secondaryController.getResponse(), dt);
    output = secondaryController.getResponse();
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID physicalStepIdentifier) {
    if (physicalStepIdentifier == null) {
      throw new IllegalArgumentException("Cascade-control physical-step identifier must not be null");
    }
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Cascade-control timestep must be finite and positive: " + dt);
    }
    if (physicalStepIdentifier.equals(lastPhysicalStepIdentifier)) {
      return;
    }
    if (!isActive) {
      lastPhysicalStepIdentifier = physicalStepIdentifier;
      return;
    }

    primaryController.runTransient(primaryController.getResponse(), dt, physicalStepIdentifier);
    double primaryOutput = primaryController.getResponse();
    if (!Double.isFinite(primaryOutput)) {
      throw new IllegalStateException("Cascade primary controller produced a non-finite output");
    }
    secondaryController.setControllerSetPoint(primaryOutput);
    if (!Double.isFinite(secondaryController.getControllerSetPoint())) {
      throw new IllegalStateException("Cascade secondary setpoint must be finite");
    }
    secondaryController.runTransient(secondaryController.getResponse(), dt, physicalStepIdentifier);
    double secondaryOutput = secondaryController.getResponse();
    if (!Double.isFinite(secondaryOutput)) {
      throw new IllegalStateException("Cascade secondary controller produced a non-finite output");
    }
    output = secondaryOutput;
    lastPhysicalStepIdentifier = physicalStepIdentifier;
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
    addManagedDependency(dependencies, seen, primaryController.getTransmitter());
    addManagedDependency(dependencies, seen, primaryController);
    addManagedDependency(dependencies, seen, secondaryController.getTransmitter());
    addManagedDependency(dependencies, seen, secondaryController);
    return Collections.unmodifiableList(dependencies);
  }

  /**
   * Adds one non-null dependency once by Java identity.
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
    return "control-structure:cascade:" + transientStateParticipantId;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != CascadeControllerStructure.class) {
      return "cascade-controller-structure subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public CascadeControllerState captureTransientState() {
    return new CascadeControllerState(getTransientStateIdentity(), getName(), getTagNumber(), primaryController,
        secondaryController, output, isActive, lastPhysicalStepIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "Rollback must restore the exact registered controller identities captured by the transaction")
  public void restoreTransientState(CascadeControllerState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Cascade-control transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException(
          "Cascade-control snapshot identity does not match " + getTransientStateIdentity());
    }
    setName(snapshot.name);
    setTagNumber(snapshot.tagNumber);
    primaryController = snapshot.primaryController;
    secondaryController = snapshot.secondaryController;
    output = snapshot.output;
    isActive = snapshot.active;
    lastPhysicalStepIdentifier = snapshot.lastPhysicalStepIdentifier;
  }

  /** Immutable cascade-control rollback point. */
  public static final class CascadeControllerState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final String name;
    private final String tagNumber;
    private final ControllerDeviceInterface primaryController;
    private final ControllerDeviceInterface secondaryController;
    private final double output;
    private final boolean active;
    private final UUID lastPhysicalStepIdentifier;

    private CascadeControllerState(String stateIdentity, String name, String tagNumber,
        ControllerDeviceInterface primaryController, ControllerDeviceInterface secondaryController, double output,
        boolean active, UUID lastPhysicalStepIdentifier) {
      this.stateIdentity = stateIdentity;
      this.name = name;
      this.tagNumber = tagNumber;
      this.primaryController = primaryController;
      this.secondaryController = secondaryController;
      this.output = output;
      this.active = active;
      this.lastPhysicalStepIdentifier = lastPhysicalStepIdentifier;
    }
  }
}
