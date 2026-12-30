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
import neqsim.process.dynamics.TransientStepIdentifier;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.dynamics.TransientTransactionCoverage;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.FlowRatioMeter;
import neqsim.process.measurementdevice.FlowRatioMeter.FlowBasis;
import neqsim.process.measurementdevice.SensorFaultType;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Quantitative physical-step, scheduling, rollback, and restart qualification for ratio-control orchestration.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class RatioControllerStructurePhysicalStepTest extends neqsim.NeqSimTest {
  /** Mass, molar, and actual-volume reference signals produce the same declared ratio setpoint. */
  @Test
  void allFlowBasesDriveDimensionlessSetpoint() {
    assertBasisSetpoint(FlowBasis.MASS, "kg/hr", 800.0, 200.0);
    assertBasisSetpoint(FlowBasis.MOLE, "mole/sec", 8.0, 2.0);
    assertBasisSetpoint(FlowBasis.VOLUME, "m3/hr", 80.0, 20.0);
  }

  /** The structure phase uses one held signal and prevents a second standalone PID scan. */
  @Test
  void processScanSharesUuidSignalAndRunsControllerOnce() {
    Study study = createStudy("scan", FlowBasis.MASS, "kg/hr", 40.0, 10.0);
    study.meter.setFault(SensorFaultType.LINEAR_DRIFT, 0.2);
    UUID stepId = step("scan", 0L);

    study.process.runTransient(0.5, stepId);

    double held = study.meter.getTransientSample("");
    double setpoint = 1.5 * held;
    assertEquals(4.1, held, 1.0e-12);
    assertEquals(setpoint, study.controller.getControllerSetPoint(), 1.0e-12);
    assertEquals(1, study.controller.getEventLog().size());
    assertEquals(held, study.controller.getEventLog().get(0).getMeasuredValue(), 0.0);
    assertEquals(setpoint, study.controller.getEventLog().get(0).getSetPoint(), 0.0);
    assertEquals(held, Double.parseDouble(study.process.getHistorySnapshot()[0][2]), 0.0);
    assertEquals(Math.abs(held - setpoint) * 0.5, study.controller.getIntegralAbsoluteError(), 1.0e-12);
    assertEquals(study.controller.getResponse(), study.structure.getOutput(), 0.0);

    double output = study.structure.getOutput();
    double iae = study.controller.getIntegralAbsoluteError();
    study.structure.runTransient(9.0, stepId);
    assertEquals(1, study.controller.getEventLog().size());
    assertEquals(iae, study.controller.getIntegralAbsoluteError(), 0.0);
    assertEquals(output, study.structure.getOutput(), 0.0);
  }

  /** Managed dependencies are covered once by identity even when only the structure is explicitly registered. */
  @Test
  void transactionPreflightIncludesManagedDependencies() {
    Study study = createStudy("dependencies", FlowBasis.MASS, "kg/hr", 40.0, 10.0, false);
    study.process.add(study.structure);

    TransientTransactionCoverage coverage = study.process.getTransientTransactionCoverage();

    assertEquals(3, coverage.getProcessElementCount());
    assertEquals(3, coverage.getParticipantCount());
    assertTrue(coverage.isComplete());
  }

  /** Rejected physical steps restore signal, PID, structure, process clock, and deterministic replay state. */
  @Test
  void transactionRollbackReplaysBitIdentically() {
    Study study = createStudy("rollback", FlowBasis.MASS, "kg/hr", 40.0, 10.0);
    study.meter.setNoiseStdDev(0.02);
    study.meter.setRandomSeed(2911L);
    study.meter.setFirstOrderTimeConstant(1.25);
    study.meter.setFault(SensorFaultType.LINEAR_DRIFT, 0.01);
    UUID stepId = step("rollback", 0L);

    TransientStepTransaction transaction = study.process.beginTransientStepTransaction();
    study.process.runTransient(0.5, stepId);
    double trialSample = study.meter.getTransientSample("");
    double trialSetpoint = study.controller.getControllerSetPoint();
    double trialOutput = study.structure.getOutput();
    double trialIae = study.controller.getIntegralAbsoluteError();
    String trialHistory = study.process.getHistorySnapshot()[0][2];
    transaction.rollback();

    assertEquals(0.0, study.process.getTime(), 0.0);
    assertEquals(0, study.process.getHistorySize());
    assertFalse(study.structure.hasRunTransient(stepId));
    assertFalse(study.controller.hasRunTransient(stepId));
    assertEquals(0, study.controller.getEventLog().size());

    study.process.runTransient(0.5, stepId);
    assertEquals(trialSample, study.meter.getTransientSample(""), 0.0);
    assertEquals(trialSetpoint, study.controller.getControllerSetPoint(), 0.0);
    assertEquals(trialOutput, study.structure.getOutput(), 0.0);
    assertEquals(trialIae, study.controller.getIntegralAbsoluteError(), 0.0);
    assertEquals(trialHistory, study.process.getHistorySnapshot()[0][2]);
  }

  /** Full process serialization preserves stable identities, shared bindings, and UUID continuation. */
  @Test
  void serializedRestartPreservesBindingsAndContinuation() throws Exception {
    Study study = createStudy("restart", FlowBasis.MASS, "kg/hr", 40.0, 10.0);
    UUID accepted = step("restart", 0L);
    study.process.runTransient(0.5, accepted);
    String structureIdentity = study.structure.getTransientStateIdentity();

    ProcessSystem restored = roundTrip(study.process);
    FlowRatioMeter restoredMeter = (FlowRatioMeter) restored.getMeasurementDevices().get(0);
    ControllerDeviceBaseClass restoredController = (ControllerDeviceBaseClass) restored.getControllerDevices().get(0);
    RatioControllerStructure restoredStructure = (RatioControllerStructure) restored.getControlStructures().get(0);

    assertEquals(structureIdentity, restoredStructure.getTransientStateIdentity());
    assertTrue(restoredStructure.hasRunTransient(accepted));
    assertSame(restoredMeter, restoredStructure.getManagedProcessElements().iterator().next());
    assertSame(restoredController, restoredStructure.getManagedProcessElements().toArray()[1]);
    UUID next = step("restart", 1L);
    restored.runTransient(0.5, next);
    assertTrue(restoredStructure.hasRunTransient(next));
    assertEquals(2, restoredController.getEventLog().size());
  }

  /** Unqualified control structures remain usable in legacy mode but fail closed for transactions. */
  @Test
  void unqualifiedStructureReportsIncompleteCoverage() {
    Study study = createStudy("coverage", FlowBasis.MASS, "kg/hr", 40.0, 10.0, false);
    LegacyControlStructure unqualified = new LegacyControlStructure();
    study.process.add(unqualified);

    TransientTransactionCoverage coverage = study.process.getTransientTransactionCoverage();

    assertFalse(coverage.isComplete());
    assertTrue(coverage.getBlockingIssues().get(0).contains("does not implement TransientStateParticipant"));
    assertThrows(IllegalStateException.class, study.process::beginTransientStepTransaction);
    unqualified.runTransient(0.5);
  }

  /** Invalid timing and non-finite policies fail before publishing a completed physical-step identity. */
  @Test
  void invalidPhysicalStepInputsFailLoudly() {
    Study study = createStudy("invalid", FlowBasis.MASS, "kg/hr", 40.0, 10.0, false);
    assertThrows(IllegalArgumentException.class, () -> study.structure.runTransient(0.5, null));
    assertThrows(IllegalArgumentException.class, () -> study.structure.runTransient(0.0, step("invalid", 0L)));
    study.structure.setRatio(Double.NaN);
    UUID rejected = step("invalid", 1L);
    assertThrows(IllegalStateException.class, () -> study.structure.runTransient(0.5, rejected));
    assertFalse(study.structure.hasRunTransient(rejected));
  }

  /** Verifies one reference-flow basis through the public process scheduler. */
  private static void assertBasisSetpoint(FlowBasis basis, String unit, double numerator, double denominator) {
    Study study = createStudy(basis.name(), basis, unit, numerator, denominator);
    UUID stepId = step(basis.name(), 0L);
    study.process.runTransient(1.0, stepId);
    assertEquals(4.0, study.meter.getTransientSample("dimensionless"), 1.0e-10);
    assertEquals(6.0, study.controller.getControllerSetPoint(), 1.0e-10);
    assertEquals(4.0, study.controller.getEventLog().get(0).getMeasuredValue(), 1.0e-10);
    assertEquals(6.0, study.controller.getEventLog().get(0).getSetPoint(), 1.0e-10);
    assertEquals(2.0, study.controller.getIntegralAbsoluteError(), 1.0e-10);
  }

  /** Creates a completely registered ratio-control study. */
  private static Study createStudy(String name, FlowBasis basis, String unit, double numerator, double denominator) {
    return createStudy(name, basis, unit, numerator, denominator, true);
  }

  /** Creates a ratio-control study with optional process registration. */
  private static Study createStudy(String name, FlowBasis basis, String unit, double numerator, double denominator,
      boolean register) {
    Stream numeratorStream = createStream(name + " numerator");
    Stream denominatorStream = createStream(name + " denominator");
    numeratorStream.setFlowRate(numerator, unit);
    denominatorStream.setFlowRate(denominator, unit);
    numeratorStream.run();
    denominatorStream.run();
    FlowRatioMeter meter = new FlowRatioMeter("FIT-" + name, numeratorStream, denominatorStream, basis);
    meter.setTransientSamplingEnabled(true);
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("RIC-" + name);
    controller.setTransmitter(meter);
    controller.setUnit("dimensionless");
    controller.setControllerParameters(1.0, 10.0, 0.0);
    controller.setOutputLimits(-100.0, 100.0);
    RatioControllerStructure structure = new RatioControllerStructure("RATIO-" + name, controller, meter);
    structure.setRatio(1.5);
    ProcessSystem process = new ProcessSystem("ratio-control-" + name);
    if (register) {
      process.add(meter);
      process.add(controller);
      process.add(structure);
    }
    return new Study(process, meter, controller, structure);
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
    return TransientStepIdentifier.deterministicPhysicalStep("ratio-control-" + scope, index);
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

  /** Legacy control structure without physical-step transaction participation. */
  private static final class LegacyControlStructure extends ControlStructureBaseClass {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    private boolean active = true;

    /** {@inheritDoc} */
    @Override
    public void runTransient(double dt) {
    }

    /** {@inheritDoc} */
    @Override
    public double getOutput() {
      return 0.0;
    }

    /** {@inheritDoc} */
    @Override
    public void setActive(boolean isActive) {
      active = isActive;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isActive() {
      return active;
    }
  }

  /** Immutable local references for one test study. */
  private static final class Study {
    private final ProcessSystem process;
    private final FlowRatioMeter meter;
    private final ControllerDeviceBaseClass controller;
    private final RatioControllerStructure structure;

    private Study(ProcessSystem process, FlowRatioMeter meter, ControllerDeviceBaseClass controller,
        RatioControllerStructure structure) {
      this.process = process;
      this.meter = meter;
      this.controller = controller;
      this.structure = structure;
    }
  }
}
