package neqsim.process.controllerdevice.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * Quantitative physical-step, scheduling, rollback, and restart qualification for cascade-control orchestration.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CascadeControllerStructurePhysicalStepTest extends neqsim.NeqSimTest {
  /** The outer response becomes the inner setpoint and both controllers execute once on the shared UUID. */
  @Test
  void processScanUsesSharedUuidAndAnalyticalInnerPi() {
    Study study = createStudy("scan", true);
    UUID stepId = step("scan", 0L);

    study.process.runTransient(0.5, stepId);

    assertEquals(4.0, study.meter.getTransientSample("dimensionless"), 1.0e-12);
    assertEquals(6.0, study.primary.getResponse(), 0.0);
    assertEquals(6.0, study.secondary.getControllerSetPoint(), 0.0);
    assertEquals(-0.2, study.secondary.getResponse(), 1.0e-12);
    assertEquals(-0.2, study.structure.getOutput(), 1.0e-12);
    assertEquals(1.0, study.secondary.getIntegralAbsoluteError(), 1.0e-12);
    assertEquals(1, study.primary.getEventLog().size());
    assertEquals(1, study.secondary.getEventLog().size());
    assertTrue(study.primary.hasRunTransient(stepId));
    assertTrue(study.secondary.hasRunTransient(stepId));
    assertTrue(study.structure.hasRunTransient(stepId));
    double acceptedIae = study.secondary.getIntegralAbsoluteError();

    study.structure.runTransient(9.0, stepId);
    assertEquals(1, study.primary.getEventLog().size());
    assertEquals(1, study.secondary.getEventLog().size());
    assertEquals(acceptedIae, study.secondary.getIntegralAbsoluteError(), 0.0);
    assertEquals(-0.2, study.structure.getOutput(), 1.0e-12);
  }

  /** Managed dependencies include both controllers and coalesce their shared transmitter by identity. */
  @Test
  void transactionPreflightIncludesSharedTransmitterOnce() {
    Study study = createStudy("dependencies", false);
    study.process.add(study.structure);

    TransientTransactionCoverage coverage = study.process.getTransientTransactionCoverage();

    assertEquals(4, coverage.getProcessElementCount());
    assertEquals(4, coverage.getParticipantCount());
    assertTrue(coverage.isComplete());
    Object[] dependencies = study.structure.getManagedProcessElements().toArray();
    assertEquals(3, dependencies.length);
    assertSame(study.meter, dependencies[0]);
    assertSame(study.primary, dependencies[1]);
    assertSame(study.secondary, dependencies[2]);
  }

  /** Rejected steps restore both PIDs, the structure, held signal, clock, and deterministic replay state. */
  @Test
  void transactionRollbackReplaysBitIdentically() {
    Study study = createStudy("rollback", true);
    UUID stepId = step("rollback", 0L);

    TransientStepTransaction transaction = study.process.beginTransientStepTransaction();
    study.process.runTransient(0.5, stepId);
    double trialSample = study.meter.getTransientSample("dimensionless");
    double trialSetpoint = study.secondary.getControllerSetPoint();
    double trialOutput = study.structure.getOutput();
    double trialIae = study.secondary.getIntegralAbsoluteError();
    transaction.rollback();

    assertEquals(0.0, study.process.getTime(), 0.0);
    assertFalse(study.structure.hasRunTransient(stepId));
    assertFalse(study.primary.hasRunTransient(stepId));
    assertFalse(study.secondary.hasRunTransient(stepId));
    assertEquals(0, study.primary.getEventLog().size());
    assertEquals(0, study.secondary.getEventLog().size());

    study.process.runTransient(0.5, stepId);
    assertEquals(trialSample, study.meter.getTransientSample("dimensionless"), 0.0);
    assertEquals(trialSetpoint, study.secondary.getControllerSetPoint(), 0.0);
    assertEquals(trialOutput, study.structure.getOutput(), 0.0);
    assertEquals(trialIae, study.secondary.getIntegralAbsoluteError(), 0.0);
  }

  /** Serialization preserves stable identity, exact bindings, accepted UUID, and next-step continuation. */
  @Test
  void serializedRestartPreservesBindingsAndContinuation() throws Exception {
    Study study = createStudy("restart", true);
    UUID accepted = step("restart", 0L);
    study.process.runTransient(0.5, accepted);
    String structureIdentity = study.structure.getTransientStateIdentity();

    ProcessSystem restored = roundTrip(study.process);
    FlowRatioMeter restoredMeter = (FlowRatioMeter) restored.getMeasurementDevices().get(0);
    ControllerDeviceBaseClass restoredPrimary = (ControllerDeviceBaseClass) restored.getControllerDevices().get(0);
    ControllerDeviceBaseClass restoredSecondary = (ControllerDeviceBaseClass) restored.getControllerDevices().get(1);
    CascadeControllerStructure restoredStructure = (CascadeControllerStructure) restored.getControlStructures().get(0);
    Object[] dependencies = restoredStructure.getManagedProcessElements().toArray();

    assertEquals(structureIdentity, restoredStructure.getTransientStateIdentity());
    assertTrue(restoredStructure.hasRunTransient(accepted));
    assertSame(restoredMeter, dependencies[0]);
    assertSame(restoredPrimary, dependencies[1]);
    assertSame(restoredSecondary, dependencies[2]);

    UUID next = step("restart", 1L);
    restored.runTransient(0.5, next);
    assertEquals(-0.4, restoredStructure.getOutput(), 1.0e-12);
    assertEquals(2.0, restoredSecondary.getIntegralAbsoluteError(), 1.0e-12);
    assertEquals(2, restoredPrimary.getEventLog().size());
    assertEquals(2, restoredSecondary.getEventLog().size());
  }

  /** Invalid bindings, timing, and non-finite outputs fail without completing the structure UUID. */
  @Test
  void invalidPhysicalStepInputsFailLoudly() {
    Study study = createStudy("invalid", false);
    assertThrows(IllegalArgumentException.class, () -> new CascadeControllerStructure(null, study.secondary));
    assertThrows(IllegalArgumentException.class, () -> new CascadeControllerStructure(study.primary, null));
    assertThrows(IllegalArgumentException.class, () -> new CascadeControllerStructure(study.primary, study.primary));
    assertThrows(IllegalArgumentException.class, () -> study.structure.runTransient(0.5, null));
    assertThrows(IllegalArgumentException.class, () -> study.structure.runTransient(0.0, step("invalid", 0L)));

    UUID rejected = step("invalid", 1L);
    study.primary.setManualOutput(Double.NaN);
    assertThrows(IllegalStateException.class, () -> study.structure.runTransient(0.5, rejected));
    assertFalse(study.structure.hasRunTransient(rejected));
  }

  /** The original no-UUID entry point remains available and advances both controllers per call. */
  @Test
  void legacyEntryPointRemainsAvailable() {
    Study study = createStudy("legacy", false);

    study.structure.runTransient(0.5);
    study.structure.runTransient(0.5);

    assertEquals(2, study.primary.getEventLog().size());
    assertEquals(2, study.secondary.getEventLog().size());
    assertEquals(-0.4, study.structure.getOutput(), 1.0e-12);
  }

  /** Creates one cascade-control study with a shared sampled ratio transmitter. */
  private static Study createStudy(String name, boolean register) {
    Stream numerator = createStream(name + " numerator");
    Stream denominator = createStream(name + " denominator");
    numerator.setFlowRate(40.0, "kg/hr");
    denominator.setFlowRate(10.0, "kg/hr");
    numerator.run();
    denominator.run();
    FlowRatioMeter meter = new FlowRatioMeter("FIT-" + name, numerator, denominator, FlowBasis.MASS);
    meter.setTransientSamplingEnabled(true);

    ControllerDeviceBaseClass primary = new ControllerDeviceBaseClass("PIC-" + name);
    primary.setTransmitter(meter);
    primary.setUnit("dimensionless");
    primary.setMode(ControllerMode.MANUAL);
    primary.setManualOutput(6.0);

    ControllerDeviceBaseClass secondary = new ControllerDeviceBaseClass("FIC-" + name);
    secondary.setTransmitter(meter);
    secondary.setUnit("dimensionless");
    secondary.setControllerParameters(2.0, 10.0, 0.0);
    secondary.setOutputLimits(-100.0, 100.0);
    secondary.setMode(ControllerMode.MANUAL);
    secondary.setManualOutput(0.0);
    secondary.setMode(ControllerMode.AUTO);

    CascadeControllerStructure structure = new CascadeControllerStructure("CASCADE-" + name, primary, secondary);
    ProcessSystem process = new ProcessSystem("cascade-control-" + name);
    if (register) {
      process.add(meter);
      process.add(primary);
      process.add(secondary);
      process.add(structure);
    }
    return new Study(process, meter, primary, secondary, structure);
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
    return TransientStepIdentifier.deterministicPhysicalStep("cascade-control-" + scope, index);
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

  /** Immutable local references for one test study. */
  private static final class Study {
    private final ProcessSystem process;
    private final FlowRatioMeter meter;
    private final ControllerDeviceBaseClass primary;
    private final ControllerDeviceBaseClass secondary;
    private final CascadeControllerStructure structure;

    private Study(ProcessSystem process, FlowRatioMeter meter, ControllerDeviceBaseClass primary,
        ControllerDeviceBaseClass secondary, CascadeControllerStructure structure) {
      this.process = process;
      this.meter = meter;
      this.primary = primary;
      this.secondary = secondary;
      this.structure = structure;
    }
  }
}
