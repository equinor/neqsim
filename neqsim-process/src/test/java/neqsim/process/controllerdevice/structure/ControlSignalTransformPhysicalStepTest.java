package neqsim.process.controllerdevice.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.controllerdevice.ControllerDeviceInterface.ControllerMode;
import neqsim.process.dynamics.TransientStepIdentifier;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.dynamics.TransientTransactionCoverage;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.FlowRatioMeter;
import neqsim.process.measurementdevice.FlowRatioMeter.FlowBasis;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Quantitative physical-step qualification for feed-forward and split-range signal transformations.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ControlSignalTransformPhysicalStepTest extends neqsim.NeqSimTest {
  /** A held disturbance is added once to the feedback output on the shared physical-step UUID. */
  @Test
  void feedForwardUsesHeldDisturbanceOnce() {
    FeedForwardStudy study = createFeedForwardStudy("feed", true);
    UUID stepId = step("feed", 0L);

    study.process.runTransient(0.5, stepId);

    assertEquals(40.0 + 2.0 * 5.0, study.structure.getOutput(), 0.0);
    assertEquals(1, study.controller.getEventLog().size());
    assertTrue(study.disturbance.hasTransientSample(stepId));
    study.structure.runTransient(9.0, stepId);
    assertEquals(1, study.controller.getEventLog().size());
    assertEquals(50.0, study.structure.getOutput(), 0.0);
  }

  /** Equal and caller-declared ranges reproduce their analytical piecewise-linear mappings. */
  @Test
  void splitRangeMapsEqualAndGappedRanges() {
    SplitRangeStudy equal = createSplitRangeStudy("equal", 75.0, null, null, true);
    UUID equalStep = step("equal", 0L);
    equal.process.runTransient(0.5, equalStep);
    assertEquals(75.0, equal.structure.getOutput(), 0.0);
    assertEquals(100.0, equal.structure.getOutput(0), 0.0);
    assertEquals(50.0, equal.structure.getOutput(1), 0.0);
    assertEquals(1, equal.controller.getEventLog().size());
    equal.structure.runTransient(7.0, equalStep);
    assertEquals(1, equal.controller.getEventLog().size());

    SplitRangeStudy gap = createSplitRangeStudy("gap", 50.0, new double[] {0.0, 60.0}, new double[] {40.0, 100.0},
        true);
    gap.process.runTransient(0.5, step("gap", 0L));
    assertEquals(100.0, gap.structure.getOutput(0), 0.0);
    assertEquals(0.0, gap.structure.getOutput(1), 0.0);
  }

  /** Transaction preflight discovers each controller and measurement exactly once by Java identity. */
  @Test
  void managedDependenciesAreCompleteAndOrdered() {
    FeedForwardStudy feedForward = createFeedForwardStudy("feed-dependencies", false);
    feedForward.process.add(feedForward.structure);
    TransientTransactionCoverage feedCoverage = feedForward.process.getTransientTransactionCoverage();
    Object[] feedDependencies = feedForward.structure.getManagedProcessElements().toArray();
    assertTrue(feedCoverage.isComplete());
    assertEquals(4, feedCoverage.getProcessElementCount());
    assertEquals(4, feedCoverage.getParticipantCount());
    assertEquals(3, feedDependencies.length);
    assertSame(feedForward.controlled, feedDependencies[0]);
    assertSame(feedForward.controller, feedDependencies[1]);
    assertSame(feedForward.disturbance, feedDependencies[2]);

    SplitRangeStudy splitRange = createSplitRangeStudy("split-dependencies", 75.0, null, null, false);
    splitRange.process.add(splitRange.structure);
    TransientTransactionCoverage splitCoverage = splitRange.process.getTransientTransactionCoverage();
    Object[] splitDependencies = splitRange.structure.getManagedProcessElements().toArray();
    assertTrue(splitCoverage.isComplete());
    assertEquals(3, splitCoverage.getProcessElementCount());
    assertEquals(3, splitCoverage.getParticipantCount());
    assertEquals(2, splitDependencies.length);
    assertSame(splitRange.measurement, splitDependencies[0]);
    assertSame(splitRange.controller, splitDependencies[1]);
  }

  /** Rejected trials restore transform, controller, measurement, clock, and replay state exactly. */
  @Test
  void rollbackReplaysBothTransformsBitIdentically() {
    FeedForwardStudy feedForward = createFeedForwardStudy("feed-rollback", true);
    UUID feedStep = step("feed-rollback", 0L);
    TransientStepTransaction feedTransaction = feedForward.process.beginTransientStepTransaction();
    feedForward.process.runTransient(0.5, feedStep);
    double feedTrial = feedForward.structure.getOutput();
    feedTransaction.rollback();
    assertEquals(0.0, feedForward.process.getTime(), 0.0);
    assertFalse(feedForward.structure.hasRunTransient(feedStep));
    assertFalse(feedForward.controller.hasRunTransient(feedStep));
    assertEquals(0, feedForward.controller.getEventLog().size());
    feedForward.process.runTransient(0.5, feedStep);
    assertEquals(feedTrial, feedForward.structure.getOutput(), 0.0);

    SplitRangeStudy splitRange = createSplitRangeStudy("split-rollback", 75.0, null, null, true);
    UUID splitStep = step("split-rollback", 0L);
    TransientStepTransaction splitTransaction = splitRange.process.beginTransientStepTransaction();
    splitRange.process.runTransient(0.5, splitStep);
    double firstTrial = splitRange.structure.getOutput(0);
    double secondTrial = splitRange.structure.getOutput(1);
    splitTransaction.rollback();
    assertEquals(0.0, splitRange.process.getTime(), 0.0);
    assertFalse(splitRange.structure.hasRunTransient(splitStep));
    assertFalse(splitRange.controller.hasRunTransient(splitStep));
    splitRange.process.runTransient(0.5, splitStep);
    assertEquals(firstTrial, splitRange.structure.getOutput(0), 0.0);
    assertEquals(secondTrial, splitRange.structure.getOutput(1), 0.0);
  }

  /** Java restart preserves stable identities, exact bindings, mappings, and next-step continuation. */
  @Test
  void serializationPreservesBothTransformContinuations() throws Exception {
    FeedForwardStudy feedForward = createFeedForwardStudy("feed-restart", true);
    UUID feedAccepted = step("feed-restart", 0L);
    feedForward.process.runTransient(0.5, feedAccepted);
    String feedIdentity = feedForward.structure.getTransientStateIdentity();
    ProcessSystem restoredFeed = roundTrip(feedForward.process);
    FlowRatioMeter restoredControlled = (FlowRatioMeter) restoredFeed.getMeasurementDevices().get(0);
    FlowRatioMeter restoredDisturbance = (FlowRatioMeter) restoredFeed.getMeasurementDevices().get(1);
    ControllerDeviceBaseClass restoredFeedController = (ControllerDeviceBaseClass) restoredFeed.getControllerDevices()
        .get(0);
    FeedForwardControllerStructure restoredFeedStructure = (FeedForwardControllerStructure) restoredFeed
        .getControlStructures().get(0);
    Object[] feedDependencies = restoredFeedStructure.getManagedProcessElements().toArray();
    assertEquals(feedIdentity, restoredFeedStructure.getTransientStateIdentity());
    assertTrue(restoredFeedStructure.hasRunTransient(feedAccepted));
    assertSame(restoredControlled, feedDependencies[0]);
    assertSame(restoredFeedController, feedDependencies[1]);
    assertSame(restoredDisturbance, feedDependencies[2]);
    restoredFeed.runTransient(0.5, step("feed-restart", 1L));
    assertEquals(50.0, restoredFeedStructure.getOutput(), 0.0);
    assertEquals(2, restoredFeedController.getEventLog().size());

    SplitRangeStudy splitRange = createSplitRangeStudy("split-restart", 75.0, null, null, true);
    UUID splitAccepted = step("split-restart", 0L);
    splitRange.process.runTransient(0.5, splitAccepted);
    String splitIdentity = splitRange.structure.getTransientStateIdentity();
    ProcessSystem restoredSplit = roundTrip(splitRange.process);
    FlowRatioMeter restoredMeasurement = (FlowRatioMeter) restoredSplit.getMeasurementDevices().get(0);
    ControllerDeviceBaseClass restoredSplitController = (ControllerDeviceBaseClass) restoredSplit.getControllerDevices()
        .get(0);
    SplitRangeControllerStructure restoredSplitStructure = (SplitRangeControllerStructure) restoredSplit
        .getControlStructures().get(0);
    Object[] splitDependencies = restoredSplitStructure.getManagedProcessElements().toArray();
    assertEquals(splitIdentity, restoredSplitStructure.getTransientStateIdentity());
    assertTrue(restoredSplitStructure.hasRunTransient(splitAccepted));
    assertSame(restoredMeasurement, splitDependencies[0]);
    assertSame(restoredSplitController, splitDependencies[1]);
    restoredSplit.runTransient(0.5, step("split-restart", 1L));
    assertEquals(100.0, restoredSplitStructure.getOutput(0), 0.0);
    assertEquals(50.0, restoredSplitStructure.getOutput(1), 0.0);
    assertEquals(2, restoredSplitController.getEventLog().size());
  }

  /** Invalid bindings, ranges, timing, finite values, and subclasses fail closed. */
  @Test
  void invalidPhysicalStepInputsFailLoudly() {
    FeedForwardStudy feedForward = createFeedForwardStudy("feed-invalid", false);
    assertThrows(IllegalArgumentException.class,
        () -> new FeedForwardControllerStructure(null, feedForward.disturbance));
    assertThrows(IllegalArgumentException.class,
        () -> new FeedForwardControllerStructure(feedForward.controller, null));
    assertThrows(IllegalArgumentException.class, () -> feedForward.structure.runTransient(0.5, null));
    assertThrows(IllegalArgumentException.class,
        () -> feedForward.structure.runTransient(Double.POSITIVE_INFINITY, step("feed-invalid", 0L)));
    feedForward.structure.setFeedForwardGain(Double.NaN);
    UUID feedRejected = step("feed-invalid", 1L);
    assertThrows(IllegalStateException.class, () -> feedForward.structure.runTransient(0.5, feedRejected));
    assertFalse(feedForward.structure.hasRunTransient(feedRejected));
    assertNotNull(new DerivedFeedForwardControllerStructure(feedForward.controller, feedForward.disturbance)
        .getTransientStateCoverageIssue());

    SplitRangeStudy splitRange = createSplitRangeStudy("split-invalid", 75.0, null, null, false);
    assertThrows(IllegalArgumentException.class, () -> new SplitRangeControllerStructure(null, 2));
    assertThrows(IllegalArgumentException.class, () -> new SplitRangeControllerStructure(splitRange.controller, 1));
    assertThrows(IllegalArgumentException.class,
        () -> new SplitRangeControllerStructure(splitRange.controller, null, new double[] {40.0, 100.0}));
    assertThrows(IllegalArgumentException.class,
        () -> new SplitRangeControllerStructure(splitRange.controller, new double[] {0.0, 60.0}, new double[] {40.0}));
    assertThrows(IllegalArgumentException.class, () -> new SplitRangeControllerStructure(splitRange.controller,
        new double[] {0.0, 60.0}, new double[] {0.0, 100.0}));
    assertThrows(IllegalArgumentException.class, () -> new SplitRangeControllerStructure(splitRange.controller,
        new double[] {0.0, 60.0}, new double[] {40.0, Double.NaN}));
    assertThrows(IllegalArgumentException.class, () -> splitRange.structure.runTransient(0.5, null));
    assertThrows(IllegalArgumentException.class,
        () -> splitRange.structure.runTransient(0.0, step("split-invalid", 0L)));
    splitRange.controller.setManualOutput(Double.NaN);
    UUID splitRejected = step("split-invalid", 1L);
    assertThrows(IllegalStateException.class, () -> splitRange.structure.runTransient(0.5, splitRejected));
    assertFalse(splitRange.structure.hasRunTransient(splitRejected));
    assertNotNull(new DerivedSplitRangeControllerStructure(splitRange.controller).getTransientStateCoverageIssue());
  }

  /** Historical no-UUID entry points remain available and advance their controllers per call. */
  @Test
  void legacyEntryPointsRemainAvailable() {
    FeedForwardStudy feedForward = createFeedForwardStudy("feed-legacy", false);
    feedForward.structure.runTransient(0.5);
    feedForward.structure.runTransient(0.5);
    assertEquals(2, feedForward.controller.getEventLog().size());
    assertEquals(50.0, feedForward.structure.getOutput(), 0.0);

    SplitRangeStudy splitRange = createSplitRangeStudy("split-legacy", 75.0, null, null, false);
    splitRange.structure.runTransient(0.5);
    splitRange.structure.runTransient(0.5);
    assertEquals(2, splitRange.controller.getEventLog().size());
    assertEquals(100.0, splitRange.structure.getOutput(0), 0.0);
    assertEquals(50.0, splitRange.structure.getOutput(1), 0.0);
  }

  /**
   * Create one feed-forward study with separate control and disturbance measurements.
   *
   * @param name study identity
   * @param register whether to register every element explicitly
   * @return study references
   */
  private static FeedForwardStudy createFeedForwardStudy(String name, boolean register) {
    FlowRatioMeter controlled = createRatioMeter(name + " controlled", 40.0, 10.0);
    FlowRatioMeter disturbance = createRatioMeter(name + " disturbance", 50.0, 10.0);
    ControllerDeviceBaseClass controller = manualController("FIC-" + name, controlled, 40.0);
    FeedForwardControllerStructure structure = new FeedForwardControllerStructure("FF-" + name, controller,
        disturbance);
    structure.setFeedForwardGain(2.0);
    ProcessSystem process = new ProcessSystem("feed-forward-" + name);
    if (register) {
      process.add(controlled);
      process.add(disturbance);
      process.add(controller);
      process.add(structure);
    }
    return new FeedForwardStudy(process, controlled, disturbance, controller, structure);
  }

  /**
   * Create one split-range study.
   *
   * @param name study identity
   * @param controllerOutput normalized manual controller output
   * @param rangeLow optional custom lower bounds
   * @param rangeHigh optional custom upper bounds
   * @param register whether to register every element explicitly
   * @return study references
   */
  private static SplitRangeStudy createSplitRangeStudy(String name, double controllerOutput, double[] rangeLow,
      double[] rangeHigh, boolean register) {
    FlowRatioMeter measurement = createRatioMeter(name + " measured", 40.0, 10.0);
    ControllerDeviceBaseClass controller = manualController("PIC-" + name, measurement, controllerOutput);
    SplitRangeControllerStructure structure = rangeLow == null
        ? new SplitRangeControllerStructure("SPLIT-" + name, controller, 2)
        : new SplitRangeControllerStructure("SPLIT-" + name, controller, rangeLow, rangeHigh);
    ProcessSystem process = new ProcessSystem("split-range-" + name);
    if (register) {
      process.add(measurement);
      process.add(controller);
      process.add(structure);
    }
    return new SplitRangeStudy(process, measurement, controller, structure);
  }

  /**
   * Create a sampled dimensionless flow-ratio measurement.
   *
   * @param name measurement identity
   * @param numeratorFlow numerator mass flow in kg/h
   * @param denominatorFlow denominator mass flow in kg/h
   * @return initialized meter
   */
  private static FlowRatioMeter createRatioMeter(String name, double numeratorFlow, double denominatorFlow) {
    Stream numerator = createStream(name + " numerator");
    Stream denominator = createStream(name + " denominator");
    numerator.setFlowRate(numeratorFlow, "kg/hr");
    denominator.setFlowRate(denominatorFlow, "kg/hr");
    numerator.run();
    denominator.run();
    FlowRatioMeter meter = new FlowRatioMeter("FIT-" + name, numerator, denominator, FlowBasis.MASS);
    meter.setTransientSamplingEnabled(true);
    return meter;
  }

  /**
   * Create one manual controller.
   *
   * @param name controller identity
   * @param meter controller measurement
   * @param output normalized manual output
   * @return configured controller
   */
  private static ControllerDeviceBaseClass manualController(String name, FlowRatioMeter meter, double output) {
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass(name);
    controller.setTransmitter(meter);
    controller.setUnit("dimensionless");
    controller.setMode(ControllerMode.MANUAL);
    controller.setManualOutput(output);
    return controller;
  }

  /**
   * Create a deterministic methane stream.
   *
   * @param name stream identity
   * @return initialized stream
   */
  private static Stream createStream(String name) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    return new Stream(name, fluid);
  }

  /**
   * Create a deterministic physical-step identity.
   *
   * @param scope step scope
   * @param index step index
   * @return deterministic UUID
   */
  private static UUID step(String scope, long index) {
    return TransientStepIdentifier.deterministicPhysicalStep("control-transform-" + scope, index);
  }

  /**
   * Serialize and restore a process system.
   *
   * @param process process to copy through Java serialization
   * @return restored process
   * @throws Exception if serialization fails
   */
  private static ProcessSystem roundTrip(ProcessSystem process) throws Exception {
    byte[] serialized;
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(process);
      output.flush();
      serialized = bytes.toByteArray();
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(serialized))) {
      return (ProcessSystem) input.readObject();
    }
  }

  /**
   * Derived feed-forward type used to prove fail-closed snapshot coverage.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class DerivedFeedForwardControllerStructure extends FeedForwardControllerStructure {
    private static final long serialVersionUID = 1000L;

    /**
     * Create one derived feed-forward structure.
     *
     * @param controller feedback controller
     * @param disturbance disturbance measurement
     */
    private DerivedFeedForwardControllerStructure(ControllerDeviceBaseClass controller, FlowRatioMeter disturbance) {
      super(controller, disturbance);
    }
  }

  /**
   * Derived split-range type used to prove fail-closed snapshot coverage.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class DerivedSplitRangeControllerStructure extends SplitRangeControllerStructure {
    private static final long serialVersionUID = 1000L;

    /**
     * Create one derived split-range structure.
     *
     * @param controller source controller
     */
    private DerivedSplitRangeControllerStructure(ControllerDeviceBaseClass controller) {
      super(controller, 2);
    }
  }

  /**
   * Immutable references for one feed-forward study.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class FeedForwardStudy {
    private final ProcessSystem process;
    private final FlowRatioMeter controlled;
    private final FlowRatioMeter disturbance;
    private final ControllerDeviceBaseClass controller;
    private final FeedForwardControllerStructure structure;

    /**
     * Create one feed-forward reference bundle.
     *
     * @param process owning process
     * @param controlled controller measurement
     * @param disturbance disturbance measurement
     * @param controller feedback controller
     * @param structure feed-forward structure
     */
    private FeedForwardStudy(ProcessSystem process, FlowRatioMeter controlled, FlowRatioMeter disturbance,
        ControllerDeviceBaseClass controller, FeedForwardControllerStructure structure) {
      this.process = process;
      this.controlled = controlled;
      this.disturbance = disturbance;
      this.controller = controller;
      this.structure = structure;
    }
  }

  /**
   * Immutable references for one split-range study.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class SplitRangeStudy {
    private final ProcessSystem process;
    private final FlowRatioMeter measurement;
    private final ControllerDeviceBaseClass controller;
    private final SplitRangeControllerStructure structure;

    /**
     * Create one split-range reference bundle.
     *
     * @param process owning process
     * @param measurement controller measurement
     * @param controller source controller
     * @param structure split-range structure
     */
    private SplitRangeStudy(ProcessSystem process, FlowRatioMeter measurement, ControllerDeviceBaseClass controller,
        SplitRangeControllerStructure structure) {
      this.process = process;
      this.measurement = measurement;
      this.controller = controller;
      this.structure = structure;
    }
  }
}
