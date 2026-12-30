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
import neqsim.process.controllerdevice.structure.OverrideControllerStructure.SelectionType;
import neqsim.process.dynamics.TransientStepIdentifier;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.dynamics.TransientTransactionCoverage;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.FlowRatioMeter;
import neqsim.process.measurementdevice.FlowRatioMeter.FlowBasis;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Quantitative physical-step, selector, rollback, and restart qualification for override-control orchestration.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class OverrideControllerStructurePhysicalStepTest extends neqsim.NeqSimTest {
  /** HIGH, LOW, and equal demands select the declared normalized output without duplicate execution. */
  @Test
  void selectorUsesSharedUuidAndPrimaryWinsTie() {
    Study high = createStudy("high", SelectionType.HIGH_SELECT, 40.0, 70.0, true);
    UUID highStep = step("high", 0L);
    high.process.runTransient(0.5, highStep);
    assertEquals(70.0, high.structure.getOutput(), 0.0);
    assertTrue(high.structure.isOverrideActive());
    assertTrue(high.primary.hasRunTransient(highStep));
    assertTrue(high.overrideController.hasRunTransient(highStep));

    int primaryEvents = high.primary.getEventLog().size();
    int overrideEvents = high.overrideController.getEventLog().size();
    high.structure.runTransient(9.0, highStep);
    assertEquals(primaryEvents, high.primary.getEventLog().size());
    assertEquals(overrideEvents, high.overrideController.getEventLog().size());
    assertEquals(70.0, high.structure.getOutput(), 0.0);

    Study low = createStudy("low", SelectionType.LOW_SELECT, 70.0, 40.0, true);
    low.process.runTransient(0.5, step("low", 0L));
    assertEquals(40.0, low.structure.getOutput(), 0.0);
    assertTrue(low.structure.isOverrideActive());

    Study tie = createStudy("tie", SelectionType.HIGH_SELECT, 50.0, 50.0, true);
    tie.process.runTransient(0.5, step("tie", 0L));
    assertEquals(50.0, tie.structure.getOutput(), 0.0);
    assertFalse(tie.structure.isOverrideActive());
  }

  /** Managed dependencies include both controllers and coalesce their shared transmitter by identity. */
  @Test
  void transactionPreflightIncludesSharedTransmitterOnce() {
    Study study = createStudy("dependencies", SelectionType.HIGH_SELECT, 40.0, 70.0, false);
    study.process.add(study.structure);

    TransientTransactionCoverage coverage = study.process.getTransientTransactionCoverage();

    assertEquals(4, coverage.getProcessElementCount());
    assertEquals(4, coverage.getParticipantCount());
    assertTrue(coverage.isComplete());
    Object[] dependencies = study.structure.getManagedProcessElements().toArray();
    assertEquals(3, dependencies.length);
    assertSame(study.meter, dependencies[0]);
    assertSame(study.primary, dependencies[1]);
    assertSame(study.overrideController, dependencies[2]);
  }

  /** Rejected steps restore both controllers, selector state, clock, and deterministic replay state. */
  @Test
  void transactionRollbackReplaysBitIdentically() {
    Study study = createStudy("rollback", SelectionType.HIGH_SELECT, 40.0, 70.0, true);
    UUID stepId = step("rollback", 0L);

    TransientStepTransaction transaction = study.process.beginTransientStepTransaction();
    study.process.runTransient(0.5, stepId);
    double trialOutput = study.structure.getOutput();
    boolean trialOverrideActive = study.structure.isOverrideActive();
    transaction.rollback();

    assertEquals(0.0, study.process.getTime(), 0.0);
    assertFalse(study.structure.hasRunTransient(stepId));
    assertFalse(study.primary.hasRunTransient(stepId));
    assertFalse(study.overrideController.hasRunTransient(stepId));
    assertEquals(0, study.primary.getEventLog().size());
    assertEquals(0, study.overrideController.getEventLog().size());

    study.process.runTransient(0.5, stepId);
    assertEquals(trialOutput, study.structure.getOutput(), 0.0);
    assertEquals(trialOverrideActive, study.structure.isOverrideActive());
  }

  /** Serialization preserves stable identity, exact bindings, accepted UUID, and next-step continuation. */
  @Test
  void serializedRestartPreservesBindingsAndContinuation() throws Exception {
    Study study = createStudy("restart", SelectionType.LOW_SELECT, 70.0, 40.0, true);
    UUID accepted = step("restart", 0L);
    study.process.runTransient(0.5, accepted);
    String structureIdentity = study.structure.getTransientStateIdentity();

    ProcessSystem restored = roundTrip(study.process);
    FlowRatioMeter restoredMeter = (FlowRatioMeter) restored.getMeasurementDevices().get(0);
    ControllerDeviceBaseClass restoredPrimary = (ControllerDeviceBaseClass) restored.getControllerDevices().get(0);
    ControllerDeviceBaseClass restoredOverride = (ControllerDeviceBaseClass) restored.getControllerDevices().get(1);
    OverrideControllerStructure restoredStructure = (OverrideControllerStructure) restored.getControlStructures()
        .get(0);
    Object[] dependencies = restoredStructure.getManagedProcessElements().toArray();

    assertEquals(structureIdentity, restoredStructure.getTransientStateIdentity());
    assertTrue(restoredStructure.hasRunTransient(accepted));
    assertEquals(SelectionType.LOW_SELECT, restoredStructure.getSelectionType());
    assertSame(restoredMeter, dependencies[0]);
    assertSame(restoredPrimary, dependencies[1]);
    assertSame(restoredOverride, dependencies[2]);

    UUID next = step("restart", 1L);
    restored.runTransient(0.5, next);
    assertEquals(40.0, restoredStructure.getOutput(), 0.0);
    assertTrue(restoredStructure.isOverrideActive());
    assertEquals(2, restoredPrimary.getEventLog().size());
    assertEquals(2, restoredOverride.getEventLog().size());
  }

  /** Invalid bindings, timing, non-finite outputs, and subclasses fail closed before structure completion. */
  @Test
  void invalidPhysicalStepInputsFailLoudly() {
    Study study = createStudy("invalid", SelectionType.HIGH_SELECT, 40.0, 70.0, false);
    assertThrows(IllegalArgumentException.class,
        () -> new OverrideControllerStructure(null, study.overrideController, SelectionType.HIGH_SELECT));
    assertThrows(IllegalArgumentException.class,
        () -> new OverrideControllerStructure(study.primary, null, SelectionType.HIGH_SELECT));
    assertThrows(IllegalArgumentException.class,
        () -> new OverrideControllerStructure(study.primary, study.primary, SelectionType.HIGH_SELECT));
    assertThrows(IllegalArgumentException.class,
        () -> new OverrideControllerStructure(study.primary, study.overrideController, null));
    assertThrows(IllegalArgumentException.class, () -> study.structure.runTransient(0.5, null));
    assertThrows(IllegalArgumentException.class,
        () -> study.structure.runTransient(Double.POSITIVE_INFINITY, step("invalid", 0L)));

    UUID rejected = step("invalid", 1L);
    study.overrideController.setManualOutput(Double.NaN);
    assertThrows(IllegalStateException.class, () -> study.structure.runTransient(0.5, rejected));
    assertFalse(study.structure.hasRunTransient(rejected));

    DerivedOverrideControllerStructure derived = new DerivedOverrideControllerStructure(study.primary,
        study.overrideController, SelectionType.HIGH_SELECT);
    assertNotNull(derived.getTransientStateCoverageIssue());
  }

  /** The original no-UUID entry point remains available and advances both controllers per call. */
  @Test
  void legacyEntryPointRemainsAvailable() {
    Study study = createStudy("legacy", SelectionType.HIGH_SELECT, 40.0, 70.0, false);

    study.structure.runTransient(0.5);
    study.structure.runTransient(0.5);

    assertEquals(2, study.primary.getEventLog().size());
    assertEquals(2, study.overrideController.getEventLog().size());
    assertEquals(70.0, study.structure.getOutput(), 0.0);
  }

  /** Creates one override-control study with a shared non-null transmitter. */
  private static Study createStudy(String name, SelectionType selectionType, double primaryOutput,
      double overrideOutput, boolean register) {
    Stream numerator = createStream(name + " numerator");
    Stream denominator = createStream(name + " denominator");
    numerator.setFlowRate(40.0, "kg/hr");
    denominator.setFlowRate(10.0, "kg/hr");
    numerator.run();
    denominator.run();
    FlowRatioMeter meter = new FlowRatioMeter("FIT-" + name, numerator, denominator, FlowBasis.MASS);
    meter.setTransientSamplingEnabled(true);

    ControllerDeviceBaseClass primary = manualController("PIC-" + name, meter, primaryOutput);
    ControllerDeviceBaseClass overrideController = manualController("OIC-" + name, meter, overrideOutput);
    OverrideControllerStructure structure = new OverrideControllerStructure("OVERRIDE-" + name, primary,
        overrideController, selectionType);
    ProcessSystem process = new ProcessSystem("override-control-" + name);
    if (register) {
      process.add(meter);
      process.add(primary);
      process.add(overrideController);
      process.add(structure);
    }
    return new Study(process, meter, primary, overrideController, structure);
  }

  /** Creates one manual controller using the shared dimensionless transmitter. */
  private static ControllerDeviceBaseClass manualController(String name, FlowRatioMeter meter, double output) {
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass(name);
    controller.setTransmitter(meter);
    controller.setUnit("dimensionless");
    controller.setMode(ControllerMode.MANUAL);
    controller.setManualOutput(output);
    return controller;
  }

  /** Creates a deterministic methane stream. */
  private static Stream createStream(String name) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    return new Stream(name, fluid);
  }

  /** Creates a deterministic physical-step identity. */
  private static UUID step(String scope, long index) {
    return TransientStepIdentifier.deterministicPhysicalStep("override-control-" + scope, index);
  }

  /** Serializes and restores a process system. */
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

  /** Derived type used to prove fail-closed snapshot coverage. */
  private static final class DerivedOverrideControllerStructure extends OverrideControllerStructure {
    private static final long serialVersionUID = 1000L;

    /** Creates one derived selector with the supplied bindings. */
    private DerivedOverrideControllerStructure(ControllerDeviceBaseClass primary,
        ControllerDeviceBaseClass overrideController, SelectionType selectionType) {
      super(primary, overrideController, selectionType);
    }
  }

  /** Immutable local references for one test study. */
  private static final class Study {
    private final ProcessSystem process;
    private final FlowRatioMeter meter;
    private final ControllerDeviceBaseClass primary;
    private final ControllerDeviceBaseClass overrideController;
    private final OverrideControllerStructure structure;

    /** Creates one immutable test-reference bundle. */
    private Study(ProcessSystem process, FlowRatioMeter meter, ControllerDeviceBaseClass primary,
        ControllerDeviceBaseClass overrideController, OverrideControllerStructure structure) {
      this.process = process;
      this.meter = meter;
      this.primary = primary;
      this.overrideController = overrideController;
      this.structure = structure;
    }
  }
}
