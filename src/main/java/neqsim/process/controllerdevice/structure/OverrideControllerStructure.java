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
 * Override (selector) control structure that selects the output of one of two controllers using a HIGH-select or
 * LOW-select strategy. This is commonly used for safety overrides where a temperature or pressure controller can take
 * over from a flow controller when limits are approached.
 *
 * <p>
 * In {@link SelectionType#HIGH_SELECT} mode, the controller with the highest output wins. In
 * {@link SelectionType#LOW_SELECT} mode, the controller with the lowest output wins.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class OverrideControllerStructure extends ControlStructureBaseClass
    implements TransientStateParticipant<OverrideControllerStructure.OverrideControllerState> {
  private static final long serialVersionUID = 1000L;

  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();

  /**
   * Selection strategy for the override structure.
   */
  public enum SelectionType {
    /** Select the controller output with the highest value. */
    HIGH_SELECT,
    /** Select the controller output with the lowest value. */
    LOW_SELECT
  }

  private ControllerDeviceInterface primaryController;
  private ControllerDeviceInterface overrideController;
  private SelectionType selectionType;
  private double output = 0.0;
  private boolean overrideActive = false;
  private boolean isActive = true;
  private UUID lastPhysicalStepIdentifier;

  /**
   * Create an override control structure.
   *
   * @param primaryController the normal-operation controller
   * @param overrideController the safety/override controller
   * @param selectionType HIGH_SELECT or LOW_SELECT
   */
  @SuppressFBWarnings(value = "CT_CONSTRUCTOR_THROW", justification = "This convenience constructor delegates mandatory controller-binding validation to the named constructor")
  public OverrideControllerStructure(ControllerDeviceInterface primaryController,
      ControllerDeviceInterface overrideController, SelectionType selectionType) {
    this("Override Controller Structure", primaryController, overrideController, selectionType);
  }

  /**
   * Create a named override control structure.
   *
   * @param name process identity shown in diagnostics and reports
   * @param primaryController the normal-operation controller
   * @param overrideController the safety/override controller
   * @param selectionType HIGH_SELECT or LOW_SELECT
   */
  @SuppressFBWarnings(value = {"CT_CONSTRUCTOR_THROW",
      "EI_EXPOSE_REP2"}, justification = "The structure must retain the exact registered controller identities and rejects missing or aliased mandatory bindings before publication")
  public OverrideControllerStructure(String name, ControllerDeviceInterface primaryController,
      ControllerDeviceInterface overrideController, SelectionType selectionType) {
    super(name);
    if (primaryController == null || overrideController == null || selectionType == null) {
      throw new IllegalArgumentException(
          "Override primary controller, override controller, and selection type must be non-null");
    }
    if (primaryController == overrideController) {
      throw new IllegalArgumentException("Override primary and override controllers must be distinct objects");
    }
    this.primaryController = primaryController;
    this.overrideController = overrideController;
    this.selectionType = selectionType;
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt) {
    if (!isActive) {
      return;
    }
    primaryController.runTransient(primaryController.getResponse(), dt);
    overrideController.runTransient(overrideController.getResponse(), dt);

    double primaryOut = primaryController.getResponse();
    double overrideOut = overrideController.getResponse();

    if (selectionType == SelectionType.HIGH_SELECT) {
      overrideActive = overrideOut > primaryOut;
      output = Math.max(primaryOut, overrideOut);
    } else {
      overrideActive = overrideOut < primaryOut;
      output = Math.min(primaryOut, overrideOut);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID physicalStepIdentifier) {
    if (physicalStepIdentifier == null) {
      throw new IllegalArgumentException("Override-control physical-step identifier must not be null");
    }
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Override-control timestep must be finite and positive: " + dt);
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
      throw new IllegalStateException("Override primary controller produced a non-finite output");
    }
    overrideController.runTransient(overrideController.getResponse(), dt, physicalStepIdentifier);
    double candidateOverrideOutput = overrideController.getResponse();
    if (!Double.isFinite(candidateOverrideOutput)) {
      throw new IllegalStateException("Override controller produced a non-finite output");
    }

    if (selectionType == SelectionType.HIGH_SELECT) {
      overrideActive = candidateOverrideOutput > primaryOutput;
      output = Math.max(primaryOutput, candidateOverrideOutput);
    } else {
      overrideActive = candidateOverrideOutput < primaryOutput;
      output = Math.min(primaryOutput, candidateOverrideOutput);
    }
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
    addManagedDependency(dependencies, seen, overrideController.getTransmitter());
    addManagedDependency(dependencies, seen, overrideController);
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

  /**
   * Check whether the override controller is currently dominating the output.
   *
   * @return {@code true} if the override controller output was selected, {@code false} if the primary controller is in
   * control
   */
  public boolean isOverrideActive() {
    return overrideActive;
  }

  /**
   * Get the selection type of this override structure.
   *
   * @return the selection type
   */
  public SelectionType getSelectionType() {
    return selectionType;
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
    return "control-structure:override:" + transientStateParticipantId;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != OverrideControllerStructure.class) {
      return "override-controller-structure subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public OverrideControllerState captureTransientState() {
    return new OverrideControllerState(getTransientStateIdentity(), getName(), getTagNumber(), primaryController,
        overrideController, selectionType, output, overrideActive, isActive, lastPhysicalStepIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "Rollback must restore the exact registered controller identities captured by the transaction")
  public void restoreTransientState(OverrideControllerState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Override-control transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException(
          "Override-control snapshot identity does not match " + getTransientStateIdentity());
    }
    setName(snapshot.name);
    setTagNumber(snapshot.tagNumber);
    primaryController = snapshot.primaryController;
    overrideController = snapshot.overrideController;
    selectionType = snapshot.selectionType;
    output = snapshot.output;
    overrideActive = snapshot.overrideActive;
    isActive = snapshot.active;
    lastPhysicalStepIdentifier = snapshot.lastPhysicalStepIdentifier;
  }

  /** Immutable override-control rollback point. */
  public static final class OverrideControllerState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final String name;
    private final String tagNumber;
    private final ControllerDeviceInterface primaryController;
    private final ControllerDeviceInterface overrideController;
    private final SelectionType selectionType;
    private final double output;
    private final boolean overrideActive;
    private final boolean active;
    private final UUID lastPhysicalStepIdentifier;

    private OverrideControllerState(String stateIdentity, String name, String tagNumber,
        ControllerDeviceInterface primaryController, ControllerDeviceInterface overrideController,
        SelectionType selectionType, double output, boolean overrideActive, boolean active,
        UUID lastPhysicalStepIdentifier) {
      this.stateIdentity = stateIdentity;
      this.name = name;
      this.tagNumber = tagNumber;
      this.primaryController = primaryController;
      this.overrideController = overrideController;
      this.selectionType = selectionType;
      this.output = output;
      this.overrideActive = overrideActive;
      this.active = active;
      this.lastPhysicalStepIdentifier = lastPhysicalStepIdentifier;
    }
  }
}
