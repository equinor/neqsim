package neqsim.process.measurementdevice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.alarm.AlarmConfig;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.dynamics.TransientStepIdentifier;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Quantitative physical-scan qualification for fire-detector confirmation and latching.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class FireDetectorPhysicalScanTest extends neqsim.NeqSimTest {
  /** A continuous above-threshold signal confirms exactly at the declared delay boundary. */
  @Test
  void confirmationActivatesAtDeclaredPhysicalDelay() {
    FireDetector detector = detector(2.0);
    detector.detectFire();

    detector.sampleTransient(0.75, step("boundary", 0));
    assertFalse(detector.isFireDetected());
    assertEquals(0.75, detector.getTransientConfirmationElapsed(), 0.0);
    assertEquals(0.0, detector.getTransientSample("binary"), 0.0);

    detector.sampleTransient(1.25, step("boundary", 1));
    assertTrue(detector.isFireDetected());
    assertEquals(2.0, detector.getTransientConfirmationElapsed(), 0.0);
    assertEquals(1.0, detector.getTransientSample("binary"), 0.0);
  }

  /** One full confirmation interval and four quarter intervals produce the same state. */
  @Test
  void confirmationIsInvariantToConstantInputRefinement() {
    FireDetector coarse = detector(2.0);
    FireDetector refined = detector(2.0);
    coarse.detectFire();
    refined.detectFire();

    coarse.sampleTransient(2.0, step("coarse", 0));
    for (int index = 0; index < 4; index++) {
      refined.sampleTransient(0.5, step("refined", index));
    }

    assertTrue(coarse.isFireDetected());
    assertTrue(refined.isFireDetected());
    assertEquals(coarse.getTransientConfirmationElapsed(), refined.getTransientConfirmationElapsed(), 0.0);
    assertEquals(coarse.getTransientSample(), refined.getTransientSample(), 0.0);
  }

  /** Clearing the input before confirmation resets consecutive exposure duration. */
  @Test
  void belowThresholdInterruptionResetsConfirmationDuration() {
    FireDetector detector = detector(2.0);
    detector.detectFire();
    detector.sampleTransient(0.75, step("interrupt", 0));

    detector.setSignalLevel(0.2);
    detector.sampleTransient(0.25, step("interrupt", 1));
    assertEquals(0.0, detector.getTransientConfirmationElapsed(), 0.0);

    detector.setSignalLevel(0.8);
    detector.sampleTransient(1.25, step("interrupt", 2));
    assertFalse(detector.isFireDetected());
    detector.sampleTransient(0.75, step("interrupt", 3));
    assertTrue(detector.isFireDetected());
  }

  /** Confirmation latches through signal recovery and explicit reset clears all held state. */
  @Test
  void confirmedFireLatchesUntilExplicitReset() {
    FireDetector detector = detector(1.0);
    detector.detectFire();
    detector.sampleTransient(1.0, step("latch", 0));
    assertTrue(detector.isFireDetected());

    detector.setSignalLevel(0.0);
    detector.sampleTransient(0.5, step("latch", 1));
    assertTrue(detector.isFireDetected());
    assertEquals(1.0, detector.getTransientSample(), 0.0);
    assertThrows(IllegalArgumentException.class, () -> detector.getTransientSample("percent"));

    detector.reset();
    assertFalse(detector.isFireDetected());
    assertFalse(detector.hasTransientSample(step("latch", 1)));
    assertThrows(IllegalStateException.class, detector::getTransientSample);
    detector.sampleTransient(0.25, step("latch", 2));
    assertEquals(0.0, detector.getTransientSample(), 0.0);
  }

  /** Duplicate UUIDs cannot advance confirmation time or inherited signal state twice. */
  @Test
  void duplicatePhysicalIdentifierIsBitIdempotent() {
    FireDetector detector = detector(1.0);
    detector.detectFire();
    detector.setFault(SensorFaultType.LINEAR_DRIFT, 2.0);
    UUID id = step("duplicate", 0);

    detector.sampleTransient(0.25, id);
    double first = detector.getTransientSample();
    detector.sampleTransient(10.0, id);

    assertEquals(0.25, detector.getTransientConfirmationElapsed(), 0.0);
    assertEquals(first, detector.getTransientSample(), 0.0);
  }

  /** The inherited physical signal chain advances once for the declared sample duration. */
  @Test
  void inheritedSignalModifiersAdvanceOncePerPhysicalStep() {
    FireDetector detector = detector(0.0);
    detector.detectFire();
    detector.setFault(SensorFaultType.LINEAR_DRIFT, 2.0);
    UUID id = step("drift", 0);

    detector.sampleTransient(0.25, id);
    assertEquals(1.5, detector.getTransientSample(), 1.0e-12);
    detector.sampleTransient(9.0, id);
    assertEquals(1.5, detector.getTransientSample(), 0.0);
  }

  /** Process controller, history and alarm evaluation consume the identical held value. */
  @Test
  void processControllerHistoryAndAlarmShareOneHeldSample() {
    FireDetector detector = detector(0.0);
    detector.detectFire();
    detector.setAlarmConfig(AlarmConfig.builder().highLimit(0.5).unit("binary").build());

    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("AIC-FD-101");
    controller.setTransmitter(detector);
    controller.setUnit("binary");
    controller.setControllerSetPoint(0.5);

    ProcessSystem process = new ProcessSystem("sampled fire detection");
    process.add(detector);
    process.add(controller);
    UUID id = step("process", 0);
    process.runTransient(0.25, id);

    double sample = detector.getTransientSample();
    assertEquals(1.0, sample, 0.0);
    assertEquals(sample, controller.getEventLog().get(0).getMeasuredValue(), 0.0);
    assertEquals(sample, Double.parseDouble(process.getHistorySnapshot()[0][2]), 0.0);
    assertEquals(sample, detector.getAlarmState().getLastValue(), 0.0);
    assertTrue(detector.getAlarmState().isActive());
  }

  /** Transaction rollback restores confirmation, signal state and deterministic replay. */
  @Test
  void transactionRollbackReplaysConfirmationControllerAndHistory() {
    FireDetector detector = detector(1.0);
    detector.detectFire();
    detector.setNoiseStdDev(0.2);
    detector.setRandomSeed(991L);
    detector.setFirstOrderTimeConstant(0.3);
    detector.setFault(SensorFaultType.LINEAR_DRIFT, 0.1);
    detector.sampleTransient(0.5, step("rollback-initial", 0));

    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("AIC-FD-201");
    controller.setTransmitter(detector);
    controller.setUnit("binary");
    controller.setControllerSetPoint(0.5);

    ProcessSystem process = new ProcessSystem("fire-detector transaction");
    process.add(detector);
    process.add(controller);
    UUID id = step("rollback", 0);
    TransientStepTransaction transaction = process.beginTransientStepTransaction();
    process.runTransient(0.5, id);
    double trialSample = detector.getTransientSample();
    double trialResponse = controller.getResponse();
    String trialHistory = process.getHistorySnapshot()[0][2];
    transaction.rollback();

    assertEquals(0, process.getHistorySize());
    assertFalse(detector.isFireDetected());
    assertEquals(0.5, detector.getTransientConfirmationElapsed(), 0.0);
    process.runTransient(0.5, id);
    assertTrue(detector.isFireDetected());
    assertEquals(trialSample, detector.getTransientSample(), 0.0);
    assertEquals(trialResponse, controller.getResponse(), 0.0);
    assertEquals(trialHistory, process.getHistorySnapshot()[0][2]);
  }

  /** Java serialization preserves partial confirmation and deterministic continuation. */
  @Test
  void serializationPreservesConfirmationContinuation() throws Exception {
    FireDetector detector = detector(1.0);
    detector.detectFire();
    detector.sampleTransient(0.4, step("serialization", 0));

    FireDetector restored = roundTrip(detector);
    UUID next = step("serialization", 1);
    detector.sampleTransient(0.6, next);
    restored.sampleTransient(0.6, next);

    assertTrue(restored.isFireDetected());
    assertTrue(restored.hasTransientSample(next));
    assertEquals(detector.getTransientConfirmationElapsed(), restored.getTransientConfirmationElapsed(), 0.0);
    assertEquals(detector.getTransientSample(), restored.getTransientSample(), 0.0);
  }

  /** Invalid intervals and configurations reject before a held sample is published. */
  @Test
  void invalidPhysicalSampleInputsFailBeforePublication() {
    FireDetector detector = detector(1.0);
    detector.detectFire();

    assertThrows(IllegalArgumentException.class, () -> detector.sampleTransient(1.0, null));
    assertThrows(IllegalArgumentException.class, () -> detector.sampleTransient(Double.NaN, step("invalid", 0)));
    assertThrows(IllegalArgumentException.class, () -> detector.sampleTransient(0.0, step("invalid", 1)));

    detector.setDetectionDelay(Double.NaN);
    assertThrows(IllegalStateException.class, () -> detector.sampleTransient(1.0, step("invalid", 2)));
    detector.setDetectionDelay(1.0);
    detector.setDetectionThreshold(Double.NaN);
    assertThrows(IllegalStateException.class, () -> detector.sampleTransient(1.0, step("invalid", 3)));
    detector.setDetectionThreshold(0.5);
    detector.setSignalLevel(Double.NaN);
    assertThrows(IllegalStateException.class, () -> detector.sampleTransient(1.0, step("invalid", 4)));
    detector.setSignalLevel(1.0);
    detector.setUnit("percent");
    assertThrows(IllegalStateException.class, () -> detector.sampleTransient(1.0, step("invalid", 5)));
    assertThrows(IllegalStateException.class, detector::getTransientSample);
  }

  /** Disabled sampling preserves immediate legacy reads and enabling makes the delay explicit. */
  @Test
  void disabledSamplingPreservesLegacyDirectReadBehaviour() {
    FireDetector detector = new FireDetector("FD-101");
    detector.setDetectionThreshold(0.5);
    detector.setDetectionDelay(5.0);
    detector.setSignalLevel(0.8);
    assertTrue(detector.isFireDetected());

    detector.reset();
    detector.detectFire();
    assertTrue(detector.isFireDetected());

    detector.setTransientSamplingEnabled(true);
    assertFalse(detector.isFireDetected());
    detector.detectFire();
    assertFalse(detector.isFireDetected());
    detector.sampleTransient(1.0, step("legacy-enabled", 0));
    assertFalse(detector.isFireDetected());

    detector.setTransientSamplingEnabled(false);
    assertTrue(detector.isFireDetected());
    assertThrows(IllegalStateException.class, detector::getTransientSample);
  }

  /**
   * Creates an enabled detector with a normalized 0.5 threshold.
   *
   * @param delay confirmation delay in seconds
   * @return configured detector
   */
  private static FireDetector detector(double delay) {
    FireDetector detector = new FireDetector("FD-101", "separator module");
    detector.setDetectionThreshold(0.5);
    detector.setDetectionDelay(delay);
    detector.setTransientSamplingEnabled(true);
    return detector;
  }

  /**
   * Creates a deterministic physical-step identity.
   *
   * @param scope test scope
   * @param index physical-step index
   * @return deterministic identifier
   */
  private static UUID step(String scope, long index) {
    return TransientStepIdentifier.deterministicPhysicalStep("fire-detector-" + scope, index);
  }

  /**
   * Serializes and restores a detector.
   *
   * @param detector source detector
   * @return restored detector
   * @throws Exception if Java serialization fails
   */
  private static FireDetector roundTrip(FireDetector detector) throws Exception {
    byte[] serialized;
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(detector);
      output.flush();
      serialized = bytes.toByteArray();
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(serialized))) {
      return (FireDetector) input.readObject();
    }
  }
}
