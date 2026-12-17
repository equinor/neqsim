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
 * Split-range control structure where one normalized controller output drives two or more final-element demands.
 *
 * <p>
 * Each element has a caller-declared lower and upper bound on the common 0-100% controller-output basis. The element
 * demand is 0% at or below its lower bound, 100% at or above its upper bound, and linear between them. Overlaps and
 * gaps are allowed and remain explicit design choices. The structure does not model actuator travel, stiction, fail
 * action, or final-element flow.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class SplitRangeControllerStructure extends ControlStructureBaseClass
    implements TransientStateParticipant<SplitRangeControllerStructure.SplitRangeControllerState> {
  private static final long serialVersionUID = 1000L;

  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();

  private ControllerDeviceInterface controller;
  private double[] rangeLow;
  private double[] rangeHigh;
  private double[] elementOutputs;
  private double rawOutput = 0.0;
  private boolean isActive = true;
  private UUID lastPhysicalStepIdentifier;

  /**
   * Create a split-range structure with equal-width ranges.
   *
   * @param controller controller providing a normalized 0-100% output
   * @param numberOfElements number of final-element demands
   */
  @SuppressFBWarnings(value = "CT_CONSTRUCTOR_THROW", justification = "This convenience constructor delegates mandatory live-binding and range validation to the named constructor")
  public SplitRangeControllerStructure(ControllerDeviceInterface controller, int numberOfElements) {
    this("Split-Range Controller Structure", controller, numberOfElements);
  }

  /**
   * Create a named split-range structure with equal-width ranges.
   *
   * @param name process identity shown in diagnostics and reports
   * @param controller controller providing a normalized 0-100% output
   * @param numberOfElements number of final-element demands
   */
  @SuppressFBWarnings(value = {"CT_CONSTRUCTOR_THROW",
      "EI_EXPOSE_REP2"}, justification = "The structure must retain the exact registered controller identity and rejects invalid mandatory configuration before publication")
  public SplitRangeControllerStructure(String name, ControllerDeviceInterface controller, int numberOfElements) {
    super(name);
    if (controller == null) {
      throw new IllegalArgumentException("Split-range controller must be non-null");
    }
    if (numberOfElements < 2) {
      throw new IllegalArgumentException("Split-range requires at least 2 elements");
    }
    this.controller = controller;
    this.rangeLow = new double[numberOfElements];
    this.rangeHigh = new double[numberOfElements];
    this.elementOutputs = new double[numberOfElements];
    double width = 100.0 / numberOfElements;
    for (int i = 0; i < numberOfElements; i++) {
      rangeLow[i] = i * width;
      rangeHigh[i] = (i + 1) * width;
    }
  }

  /**
   * Create a split-range structure with custom ranges.
   *
   * @param controller controller providing a normalized 0-100% output
   * @param rangeLow lower bound for each element on the normalized controller-output basis
   * @param rangeHigh upper bound for each element on the normalized controller-output basis
   */
  @SuppressFBWarnings(value = "CT_CONSTRUCTOR_THROW", justification = "This convenience constructor delegates mandatory live-binding and range validation to the named constructor")
  public SplitRangeControllerStructure(ControllerDeviceInterface controller, double[] rangeLow, double[] rangeHigh) {
    this("Split-Range Controller Structure", controller, rangeLow, rangeHigh);
  }

  /**
   * Create a named split-range structure with custom ranges.
   *
   * @param name process identity shown in diagnostics and reports
   * @param controller controller providing a normalized 0-100% output
   * @param rangeLow lower bound for each element on the normalized controller-output basis
   * @param rangeHigh upper bound for each element on the normalized controller-output basis
   */
  @SuppressFBWarnings(value = {"CT_CONSTRUCTOR_THROW",
      "EI_EXPOSE_REP2"}, justification = "The structure retains the exact registered controller identity, defensively copies ranges, and rejects invalid mandatory configuration before publication")
  public SplitRangeControllerStructure(String name, ControllerDeviceInterface controller, double[] rangeLow,
      double[] rangeHigh) {
    super(name);
    if (controller == null) {
      throw new IllegalArgumentException("Split-range controller must be non-null");
    }
    validateRanges(rangeLow, rangeHigh);
    this.controller = controller;
    this.rangeLow = rangeLow.clone();
    this.rangeHigh = rangeHigh.clone();
    this.elementOutputs = new double[rangeLow.length];
  }

  /**
   * Validate custom ranges without silently sorting, clipping, or filling gaps.
   *
   * @param rangeLow lower bounds
   * @param rangeHigh upper bounds
   */
  private static void validateRanges(double[] rangeLow, double[] rangeHigh) {
    if (rangeLow == null || rangeHigh == null || rangeLow.length != rangeHigh.length || rangeLow.length < 2) {
      throw new IllegalArgumentException(
          "Split-range bounds must be non-null, equal length, and contain at least 2 elements");
    }
    for (int i = 0; i < rangeLow.length; i++) {
      if (!Double.isFinite(rangeLow[i]) || !Double.isFinite(rangeHigh[i]) || rangeLow[i] < 0.0
          || rangeLow[i] >= rangeHigh[i] || rangeHigh[i] > 100.0) {
        throw new IllegalArgumentException("Split-range element " + i + " must satisfy finite 0 <= low < high <= 100");
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt) {
    if (!isActive) {
      return;
    }
    controller.runTransient(controller.getResponse(), dt);
    rawOutput = controller.getResponse();
    updateElementOutputs(rawOutput);
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID physicalStepIdentifier) {
    if (physicalStepIdentifier == null) {
      throw new IllegalArgumentException("Split-range physical-step identifier must not be null");
    }
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Split-range timestep must be finite and positive: " + dt);
    }
    if (physicalStepIdentifier.equals(lastPhysicalStepIdentifier)) {
      return;
    }
    if (!isActive) {
      lastPhysicalStepIdentifier = physicalStepIdentifier;
      return;
    }

    controller.runTransient(controller.getResponse(), dt, physicalStepIdentifier);
    double controllerOutput = controller.getResponse();
    if (!Double.isFinite(controllerOutput)) {
      throw new IllegalStateException("Split-range controller produced a non-finite output");
    }
    updateElementOutputs(controllerOutput);
    rawOutput = controllerOutput;
    lastPhysicalStepIdentifier = physicalStepIdentifier;
  }

  /**
   * Map one raw normalized controller output to every configured element demand.
   *
   * @param controllerOutput normalized controller output in percent
   */
  private void updateElementOutputs(double controllerOutput) {
    for (int i = 0; i < elementOutputs.length; i++) {
      if (controllerOutput <= rangeLow[i]) {
        elementOutputs[i] = 0.0;
      } else if (controllerOutput >= rangeHigh[i]) {
        elementOutputs[i] = 100.0;
      } else {
        elementOutputs[i] = (controllerOutput - rangeLow[i]) / (rangeHigh[i] - rangeLow[i]) * 100.0;
      }
    }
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
    addManagedDependency(dependencies, seen, controller.getTransmitter());
    addManagedDependency(dependencies, seen, controller);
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

  /**
   * Get the scaled demand for one final element.
   *
   * @param elementIndex zero-based final-element index
   * @return element demand on a 0-100% basis
   */
  public double getOutput(int elementIndex) {
    if (elementIndex < 0 || elementIndex >= elementOutputs.length) {
      throw new IndexOutOfBoundsException("Element index out of range: " + elementIndex);
    }
    return elementOutputs[elementIndex];
  }

  /**
   * Get the number of final-element demands.
   *
   * @return number of configured elements
   */
  public int getNumberOfElements() {
    return elementOutputs.length;
  }

  /** {@inheritDoc} */
  @Override
  public double getOutput() {
    return rawOutput;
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
    return "control-structure:split-range:" + transientStateParticipantId;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != SplitRangeControllerStructure.class) {
      return "split-range-controller-structure subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public SplitRangeControllerState captureTransientState() {
    return new SplitRangeControllerState(getTransientStateIdentity(), getName(), getTagNumber(), controller, rangeLow,
        rangeHigh, elementOutputs, rawOutput, isActive, lastPhysicalStepIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "Rollback must restore the exact registered controller identity captured by the transaction while range and output arrays are copied")
  public void restoreTransientState(SplitRangeControllerState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Split-range transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException("Split-range snapshot identity does not match " + getTransientStateIdentity());
    }
    setName(snapshot.name);
    setTagNumber(snapshot.tagNumber);
    controller = snapshot.controller;
    rangeLow = snapshot.rangeLow.clone();
    rangeHigh = snapshot.rangeHigh.clone();
    elementOutputs = snapshot.elementOutputs.clone();
    rawOutput = snapshot.rawOutput;
    isActive = snapshot.active;
    lastPhysicalStepIdentifier = snapshot.lastPhysicalStepIdentifier;
  }

  /**
   * Immutable split-range rollback point.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class SplitRangeControllerState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final String name;
    private final String tagNumber;
    private final ControllerDeviceInterface controller;
    private final double[] rangeLow;
    private final double[] rangeHigh;
    private final double[] elementOutputs;
    private final double rawOutput;
    private final boolean active;
    private final UUID lastPhysicalStepIdentifier;

    /**
     * Create an immutable split-range rollback point.
     *
     * @param stateIdentity stable participant identity
     * @param name structure name
     * @param tagNumber structure tag
     * @param controller exact controller binding
     * @param rangeLow lower bounds
     * @param rangeHigh upper bounds
     * @param elementOutputs mapped element demands
     * @param rawOutput raw controller output
     * @param active active flag
     * @param lastPhysicalStepIdentifier last completed physical step
     */
    private SplitRangeControllerState(String stateIdentity, String name, String tagNumber,
        ControllerDeviceInterface controller, double[] rangeLow, double[] rangeHigh, double[] elementOutputs,
        double rawOutput, boolean active, UUID lastPhysicalStepIdentifier) {
      this.stateIdentity = stateIdentity;
      this.name = name;
      this.tagNumber = tagNumber;
      this.controller = controller;
      this.rangeLow = rangeLow.clone();
      this.rangeHigh = rangeHigh.clone();
      this.elementOutputs = elementOutputs.clone();
      this.rawOutput = rawOutput;
      this.active = active;
      this.lastPhysicalStepIdentifier = lastPhysicalStepIdentifier;
    }
  }
}
