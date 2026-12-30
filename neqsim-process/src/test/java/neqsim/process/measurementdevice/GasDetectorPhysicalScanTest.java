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
import neqsim.process.measurementdevice.GasDetector.GasType;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Quantitative physical-scan qualification for opt-in gas-detector response dynamics.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class GasDetectorPhysicalScanTest extends neqsim.NeqSimTest {
  /** T90 maps to the exact first-order time constant and duplicate identifiers are idempotent. */
  @Test
  void t90ResponseMatchesAnalyticalSolutionAndDuplicateIdIsIdempotent() {
    GasDetector detector = combustibleDetector(0.0);
    detector.setResponseTime(10.0);
    detector.setTransientSamplingEnabled(true);
    detector.sampleTransient(0.25, step("t90-initial", 0));
    detector.setGasConcentration(100.0);

    UUID responseStep = step("t90-response", 0);
    detector.sampleTransient(10.0, responseStep);

    assertEquals(90.0, detector.getTransientSample("% LEL"), 1.0e-12);
    detector.setGasConcentration(0.0);
    detector.sampleTransient(100.0, responseStep);
    assertEquals(90.0, detector.getTransientSample("% LEL"), 0.0);
  }

  /** One full interval and two half intervals reach the same constant-input endpoint. */
  @Test
  void responseIsInvariantToConstantInputRefinement() {
    GasDetector coarse = combustibleDetector(0.0);
    GasDetector refined = combustibleDetector(0.0);
    coarse.setResponseTime(10.0);
    refined.setResponseTime(10.0);
    coarse.setTransientSamplingEnabled(true);
    refined.setTransientSamplingEnabled(true);
    coarse.sampleTransient(0.25, step("coarse-initial", 0));
    refined.sampleTransient(0.25, step("refined-initial", 0));
    coarse.setGasConcentration(100.0);
    refined.setGasConcentration(100.0);

    coarse.sampleTransient(1.0, step("coarse", 0));
    refined.sampleTransient(0.5, step("refined", 0));
    refined.sampleTransient(0.5, step("refined", 1));

    double analytical = 100.0 * (1.0 - Math.exp(-Math.log(10.0) / 10.0));
    assertEquals(analytical, coarse.getTransientSample("%LEL"), 1.0e-12);
    assertEquals(coarse.getTransientSample("%LEL"), refined.getTransientSample("%LEL"), 1.0e-12);
  }

  /** Combustible held values convert explicitly between percent LEL and ppm. */
  @Test
  void combustibleHeldSampleConvertsToPpm() {
    GasDetector detector = combustibleDetector(50.0);
    detector.setLowerExplosiveLimit(50000.0);
    detector.setResponseTime(0.0);
    detector.setTransientSamplingEnabled(true);
    detector.sampleTransient(0.5, step("units", 0));

    assertEquals(50.0, detector.getTransientSample("%LEL"), 0.0);
    assertEquals(25000.0, detector.getTransientSample("ppm"), 0.0);
    assertThrows(IllegalArgumentException.class, () -> detector.getTransientSample("mg/m3"));
  }

  /** Toxic and oxygen detectors retain their declared engineering units. */
  @Test
  void toxicAndOxygenHeldSamplesRetainDeclaredUnits() {
    GasDetector toxic = new GasDetector("GD-H2S", GasType.TOXIC);
    toxic.setGasConcentration(25.0);
    toxic.setResponseTime(0.0);
    toxic.setTransientSamplingEnabled(true);
    toxic.sampleTransient(0.5, step("toxic", 0));

    GasDetector oxygen = new GasDetector("GD-O2", GasType.OXYGEN);
    oxygen.setGasConcentration(20.9);
    oxygen.setResponseTime(0.0);
    oxygen.setTransientSamplingEnabled(true);
    oxygen.sampleTransient(0.5, step("oxygen", 0));

    assertEquals(25.0, toxic.getTransientSample("ppm"), 0.0);
    assertEquals(20.9, oxygen.getTransientSample("%O2"), 0.0);
    assertThrows(IllegalArgumentException.class, () -> toxic.getTransientSample("%LEL"));
    assertThrows(IllegalArgumentException.class, () -> oxygen.getTransientSample("ppm"));
  }

  /** Inherited drift advances once per physical duration after the intrinsic detector response. */
  @Test
  void inheritedSignalModifiersAdvanceOncePerPhysicalStep() {
    GasDetector detector = combustibleDetector(10.0);
    detector.setResponseTime(0.0);
    detector.setFault(SensorFaultType.LINEAR_DRIFT, 2.0);
    detector.setTransientSamplingEnabled(true);
    UUID id = step("drift", 0);

    detector.sampleTransient(0.25, id);
    assertEquals(10.5, detector.getTransientSample("%LEL"), 1.0e-12);
    detector.sampleTransient(9.0, id);
    assertEquals(10.5, detector.getTransientSample("%LEL"), 0.0);
  }

  /** Process controller, history and alarm evaluation consume one identical held sample. */
  @Test
  void processControllerHistoryAndAlarmShareOneHeldSample() {
    GasDetector detector = combustibleDetector(25.0);
    detector.setResponseTime(0.0);
    detector.setTransientSamplingEnabled(true);
    detector.setAlarmConfig(AlarmConfig.builder().highLimit(20.0).unit("% LEL").build());

    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("AIC-GD-101");
    controller.setTransmitter(detector);
    controller.setUnit("% LEL");
    controller.setControllerSetPoint(20.0);
    controller.setControllerParameters(1.0, 10.0, 0.0);

    ProcessSystem process = new ProcessSystem("sampled gas detection");
    process.add(detector);
    process.add(controller);
    UUID id = step("process", 0);
    process.runTransient(0.25, id);

    double sample = detector.getTransientSample("%LEL");
    double controllerValue = controller.getEventLog().get(0).getMeasuredValue();
    double historyValue = Double.parseDouble(process.getHistorySnapshot()[0][2]);
    assertEquals(25.0, sample, 0.0);
    assertEquals(sample, controllerValue, 0.0);
    assertEquals(sample, historyValue, 0.0);
    assertEquals(sample, detector.getAlarmState().getLastValue(), 0.0);
    assertTrue(detector.getAlarmState().isActive());
  }

  /** Transaction rollback restores response, signal state and deterministic replay. */
  @Test
  void transactionRollbackReplaysSampleControllerAndHistory() {
    GasDetector detector = combustibleDetector(0.0);
    detector.setResponseTime(10.0);
    detector.setNoiseStdDev(0.2);
    detector.setRandomSeed(991L);
    detector.setFirstOrderTimeConstant(1.5);
    detector.setFault(SensorFaultType.LINEAR_DRIFT, 0.1);
    detector.setTransientSamplingEnabled(true);
    detector.sampleTransient(0.25, step("rollback-initial", 0));
    detector.setGasConcentration(100.0);

    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("AIC-GD-201");
    controller.setTransmitter(detector);
    controller.setUnit("% LEL");
    controller.setControllerSetPoint(20.0);

    ProcessSystem process = new ProcessSystem("gas-detector transaction");
    process.add(detector);
    process.add(controller);
    UUID id = step("rollback", 0);
    TransientStepTransaction transaction = process.beginTransientStepTransaction();
    process.runTransient(0.5, id);
    double trialSample = detector.getTransientSample("%LEL");
    double trialResponse = controller.getResponse();
    String trialHistory = process.getHistorySnapshot()[0][2];
    transaction.rollback();

    assertEquals(0, process.getHistorySize());
    process.runTransient(0.5, id);
    assertEquals(trialSample, detector.getTransientSample("%LEL"), 0.0);
    assertEquals(trialResponse, controller.getResponse(), 0.0);
    assertEquals(trialHistory, process.getHistorySnapshot()[0][2]);
  }

  /** Java serialization preserves the intrinsic and held detector response. */
  @Test
  void serializationPreservesHeldResponse() throws Exception {
    GasDetector detector = combustibleDetector(0.0);
    detector.setResponseTime(10.0);
    detector.setTransientSamplingEnabled(true);
    detector.sampleTransient(0.25, step("serialization-initial", 0));
    detector.setGasConcentration(100.0);
    UUID id = step("serialization", 0);
    detector.sampleTransient(1.0, id);

    GasDetector restored = roundTrip(detector);

    assertTrue(restored.hasTransientSample(id));
    assertEquals(detector.getTransientSample("%LEL"), restored.getTransientSample("%LEL"), 0.0);
    restored.sampleTransient(1.0, step("serialization", 1));
    detector.sampleTransient(1.0, step("serialization", 1));
    assertEquals(detector.getTransientSample("%LEL"), restored.getTransientSample("%LEL"), 0.0);
  }

  /** Invalid intervals and configurations reject before a held sample is published. */
  @Test
  void invalidPhysicalSampleInputsFailBeforePublication() {
    GasDetector detector = combustibleDetector(10.0);
    detector.setTransientSamplingEnabled(true);

    assertThrows(IllegalArgumentException.class, () -> detector.sampleTransient(1.0, null));
    assertThrows(IllegalArgumentException.class, () -> detector.sampleTransient(Double.NaN, step("invalid", 0)));
    assertThrows(IllegalArgumentException.class, () -> detector.sampleTransient(0.0, step("invalid", 1)));

    detector.setResponseTime(Double.NaN);
    assertThrows(IllegalStateException.class, () -> detector.sampleTransient(1.0, step("invalid", 2)));
    detector.setResponseTime(10.0);
    detector.setGasConcentration(Double.NaN);
    assertThrows(IllegalStateException.class, () -> detector.sampleTransient(1.0, step("invalid", 3)));
    detector.setGasConcentration(10.0);
    detector.setLowerExplosiveLimit(0.0);
    assertThrows(IllegalStateException.class, () -> detector.sampleTransient(1.0, step("invalid", 4)));
    detector.setLowerExplosiveLimit(50000.0);
    detector.setUnit("mg/m3");
    assertThrows(IllegalStateException.class, () -> detector.sampleTransient(1.0, step("invalid", 5)));
    assertThrows(IllegalStateException.class, () -> detector.getTransientSample("%LEL"));
  }

  /** Disabled sampling keeps immediate legacy reads and clears held response state. */
  @Test
  void disabledSamplingPreservesLegacyDirectReadBehaviour() {
    GasDetector detector = combustibleDetector(10.0);
    detector.setResponseTime(10.0);
    detector.setTransientSamplingEnabled(true);
    UUID sampledId = step("legacy", 0);
    detector.sampleTransient(0.5, sampledId);
    assertTrue(detector.hasTransientSample(sampledId));

    detector.setTransientSamplingEnabled(false);
    detector.setGasConcentration(80.0);
    detector.sampleTransient(10.0, step("legacy-disabled", 0));

    assertFalse(detector.hasTransientSample(sampledId));
    assertEquals(80.0, detector.getMeasuredValue("%LEL"), 0.0);
  }

  /**
   * Creates a combustible gas detector with declared raw exposure.
   *
   * @param concentration concentration in percent LEL
   * @return configured detector
   */
  private static GasDetector combustibleDetector(double concentration) {
    GasDetector detector = new GasDetector("GD-101", GasType.COMBUSTIBLE, "separator module");
    detector.setGasConcentration(concentration);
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
    return TransientStepIdentifier.deterministicPhysicalStep("gas-detector-" + scope, index);
  }

  /**
   * Serializes and restores a detector.
   *
   * @param detector source detector
   * @return restored detector
   * @throws Exception if Java serialization fails
   */
  private static GasDetector roundTrip(GasDetector detector) throws Exception {
    byte[] serialized;
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(detector);
      output.flush();
      serialized = bytes.toByteArray();
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(serialized))) {
      return (GasDetector) input.readObject();
    }
  }
}
