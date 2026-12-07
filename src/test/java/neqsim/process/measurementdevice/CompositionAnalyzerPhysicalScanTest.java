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
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.dynamics.TransientStepIdentifier;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.CompositionAnalyzer.AnalyzerPhase;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Quantitative physical-scan qualification for opt-in composition-analyser signal dynamics.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CompositionAnalyzerPhysicalScanTest extends neqsim.NeqSimTest {
  /** Analytical first-order response uses physical time and a duplicate identifier is idempotent. */
  @Test
  void firstOrderFilterUsesPhysicalTimestepAndDuplicateIdIsIdempotent() {
    CompositionAnalyzer analyser = createAnalyser(0.10);
    analyser.setTransientSamplingEnabled(true);
    analyser.setFirstOrderTimeConstant(2.0);
    UUID first = step("filter", 0);
    UUID second = step("filter", 1);

    analyser.sampleTransient(0.5, first);
    assertEquals(0.10, analyser.getTransientSample("mole/mole"), 1.0e-12);
    analyser.setStream(createStream("filter step", 0.20));
    analyser.sampleTransient(0.5, second);

    double expected = 0.10 + (1.0 - Math.exp(-0.5 / 2.0)) * 0.10;
    assertEquals(expected, analyser.getTransientSample("mole/mole"), 1.0e-12);
    analyser.sampleTransient(9.0, second);
    assertEquals(expected, analyser.getTransientSample("mole/mole"), 1.0e-12);
  }

  /** Exact exponential filtering gives the same endpoint for one or two constant-input samples. */
  @Test
  void firstOrderFilterIsInvariantToConstantInputRefinement() {
    CompositionAnalyzer coarse = createAnalyser(0.10);
    CompositionAnalyzer refined = createAnalyser(0.10);
    coarse.setTransientSamplingEnabled(true);
    refined.setTransientSamplingEnabled(true);
    coarse.setFirstOrderTimeConstant(2.0);
    refined.setFirstOrderTimeConstant(2.0);
    coarse.sampleTransient(0.25, step("coarse-initial", 0));
    refined.sampleTransient(0.25, step("refined-initial", 0));
    coarse.setStream(createStream("coarse step", 0.20));
    refined.setStream(createStream("refined step", 0.20));

    coarse.sampleTransient(1.0, step("coarse", 0));
    refined.sampleTransient(0.5, step("refined", 1));
    refined.sampleTransient(0.5, step("refined", 2));

    assertEquals(coarse.getTransientSample("mole/mole"), refined.getTransientSample("mole/mole"), 1.0e-12);
  }

  /** Linear drift advances in configured concentration units per second, independently of consumer reads. */
  @Test
  void linearDriftAdvancesOncePerPhysicalDuration() {
    CompositionAnalyzer analyser = createAnalyser(0.10);
    analyser.setTransientSamplingEnabled(true);
    analyser.setFault(SensorFaultType.LINEAR_DRIFT, 0.02);

    analyser.sampleTransient(0.25, step("drift", 0));
    assertEquals(0.105, analyser.getTransientSample("mole/mole"), 1.0e-12);
    assertEquals(10.5, analyser.getTransientSample("mol%"), 1.0e-12);
    analyser.sampleTransient(1.5, step("drift", 1));
    assertEquals(0.135, analyser.getTransientSample("mole/mole"), 1.0e-12);
  }

  /** Discrete delay consumes one buffer position per unique physical step, not per consumer. */
  @Test
  void sampleDelayAdvancesOncePerPhysicalIdentifier() {
    CompositionAnalyzer analyser = createAnalyser(0.10);
    analyser.setTransientSamplingEnabled(true);
    analyser.setDelaySteps(1);

    analyser.sampleTransient(1.0, step("delay", 0));
    analyser.setStream(createStream("delay second", 0.20));
    analyser.sampleTransient(1.0, step("delay", 1));
    assertEquals(0.10, analyser.getTransientSample("mole/mole"), 1.0e-12);
    analyser.setStream(createStream("delay third", 0.30));
    UUID third = step("delay", 2);
    analyser.sampleTransient(1.0, third);
    assertEquals(0.20, analyser.getTransientSample("mole/mole"), 1.0e-12);
    analyser.sampleTransient(1.0, third);
    assertEquals(0.20, analyser.getTransientSample("mole/mole"), 1.0e-12);
  }

  /** Held composition converts linearly among mole fraction, mol percent and ppm. */
  @Test
  void heldSampleConvertsAcrossConcentrationUnits() {
    CompositionAnalyzer analyser = createAnalyser(0.20);
    analyser.setUnit("mol%");
    analyser.setTransientSamplingEnabled(true);
    analyser.sampleTransient(0.5, step("units", 0));

    assertEquals(20.0, analyser.getTransientSample("mol%"), 1.0e-12);
    assertEquals(0.20, analyser.getTransientSample("mole/mole"), 1.0e-12);
    assertEquals(200000.0, analyser.getTransientSample("ppm"), 1.0e-8);
  }

  /** Process controller and history consumers observe the exact same held start-of-step sample. */
  @Test
  void processControllerAndHistoryShareOnePhysicalSample() {
    CompositionAnalyzer analyser = createAnalyser(0.10);
    analyser.setTransientSamplingEnabled(true);
    analyser.setFault(SensorFaultType.LINEAR_DRIFT, 0.02);
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("AIC-101");
    controller.setTransmitter(analyser);
    controller.setUnit("mole/mole");
    controller.setControllerSetPoint(0.12);
    controller.setControllerParameters(1.0, 10.0, 0.0);

    ProcessSystem process = new ProcessSystem("sampled composition control");
    process.add(analyser);
    process.add(controller);
    UUID id = step("process-scan", 0);
    process.runTransient(0.25, id);

    double sample = analyser.getTransientSample("mole/mole");
    double controllerValue = controller.getEventLog().get(0).getMeasuredValue();
    String[][] history = process.getHistorySnapshot();
    assertEquals(0.105, sample, 1.0e-12);
    assertEquals(sample, controllerValue, 0.0);
    assertEquals(sample, Double.parseDouble(history[0][2]), 0.0);
  }

  /** Transaction rollback restores held samples, signal state and exact deterministic replay. */
  @Test
  void transactionRollbackReplaysSampleControllerAndHistory() {
    CompositionAnalyzer analyser = createAnalyser(0.10);
    analyser.setTransientSamplingEnabled(true);
    analyser.setNoiseStdDev(0.002);
    analyser.setRandomSeed(991L);
    analyser.setFirstOrderTimeConstant(1.5);
    analyser.setFault(SensorFaultType.LINEAR_DRIFT, 0.001);
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("AIC-201");
    controller.setTransmitter(analyser);
    controller.setUnit("mole/mole");
    controller.setControllerSetPoint(0.12);

    ProcessSystem process = new ProcessSystem("composition scan transaction");
    process.add(analyser);
    process.add(controller);
    UUID id = step("rollback", 0);
    TransientStepTransaction transaction = process.beginTransientStepTransaction();
    process.runTransient(0.5, id);
    double trialSample = analyser.getTransientSample("mole/mole");
    double trialResponse = controller.getResponse();
    String trialHistory = process.getHistorySnapshot()[0][2];
    transaction.rollback();

    assertEquals(0, process.getHistorySize());
    process.runTransient(0.5, id);
    assertEquals(trialSample, analyser.getTransientSample("mole/mole"), 0.0);
    assertEquals(trialResponse, controller.getResponse(), 0.0);
    assertEquals(trialHistory, process.getHistorySnapshot()[0][2]);
  }

  /** Java serialization preserves the held physical sample, unit and provenance. */
  @Test
  void serializationPreservesHeldSample() throws Exception {
    CompositionAnalyzer analyser = createAnalyser(0.20);
    analyser.setUnit("ppm");
    analyser.setTransientSamplingEnabled(true);
    UUID id = step("serialization", 0);
    analyser.sampleTransient(0.5, id);

    CompositionAnalyzer restored = roundTrip(analyser);

    assertTrue(restored.hasTransientSample(id));
    assertEquals(20.0, restored.getTransientSample("mol%"), 0.0);
  }

  /** Disabled sampling leaves legacy direct-read mutation in place and holds no physical sample. */
  @Test
  void disabledSamplingPreservesLegacyDirectReadBehaviour() {
    CompositionAnalyzer analyser = createAnalyser(0.10);
    UUID id = step("legacy", 0);
    analyser.setTransientSamplingEnabled(true);
    analyser.sampleTransient(0.25, id);
    assertTrue(analyser.hasTransientSample(id));

    analyser.setTransientSamplingEnabled(false);
    analyser.setFault(SensorFaultType.LINEAR_DRIFT, 0.01);
    analyser.sampleTransient(0.25, step("legacy-disabled", 1));

    assertFalse(analyser.hasTransientSample(id));
    assertEquals(0.11, analyser.getMeasuredValue("mole/mole"), 1.0e-12);
    assertEquals(0.12, analyser.getMeasuredValue("mole/mole"), 1.0e-12);
  }

  /** Invalid intervals, units and unavailable bindings reject without publishing a held sample. */
  @Test
  void invalidPhysicalSampleInputsAndBindingsFailBeforePublication() {
    CompositionAnalyzer analyser = createAnalyser(0.10);
    analyser.setTransientSamplingEnabled(true);

    assertThrows(IllegalArgumentException.class, () -> analyser.sampleTransient(1.0, null));
    assertThrows(IllegalArgumentException.class, () -> analyser.sampleTransient(Double.NaN, step("invalid", 0)));
    assertThrows(IllegalArgumentException.class, () -> analyser.sampleTransient(0.0, step("invalid", 1)));
    analyser.setUnit("mass%");
    assertThrows(IllegalArgumentException.class, () -> analyser.sampleTransient(1.0, step("invalid", 2)));
    assertThrows(IllegalStateException.class, () -> analyser.getTransientSample("mole/mole"));

    CompositionAnalyzer missing = new CompositionAnalyzer("AIT-MISSING", createStream("missing component", 0.10),
        "propane", AnalyzerPhase.OVERALL);
    missing.setTransientSamplingEnabled(true);
    assertThrows(IllegalStateException.class, () -> missing.sampleTransient(1.0, step("missing", 0)));

    CompositionAnalyzer absentPhase = new CompositionAnalyzer("AIT-LIQUID", createSinglePhaseStream("methane"),
        "methane", AnalyzerPhase.LIQUID);
    absentPhase.setTransientSamplingEnabled(true);
    assertThrows(IllegalStateException.class, () -> absentPhase.sampleTransient(1.0, step("phase", 0)));
  }

  /** Phase selection follows the liquid type even when it occupies the first and only phase slot. */
  @Test
  void singleLiquidStreamCanOnlySupplyTheLiquidPickup() {
    Stream stream = createSinglePhaseStream("nC10");
    assertEquals(1, stream.getThermoSystem().getNumberOfPhases());
    CompositionAnalyzer liquid = new CompositionAnalyzer(stream, "nC10", AnalyzerPhase.LIQUID);
    CompositionAnalyzer gas = new CompositionAnalyzer(stream, "nC10", AnalyzerPhase.GAS);
    liquid.setTransientSamplingEnabled(true);
    gas.setTransientSamplingEnabled(true);
    UUID id = step("liquid", 0);
    liquid.sampleTransient(1.0, id);
    assertEquals(1.0, liquid.getTransientSample("mole/mole"), 1.0e-12);
    assertThrows(IllegalStateException.class, () -> gas.sampleTransient(1.0, id));
    assertFalse(gas.hasTransientSample(id));
  }

  /**
   * Creates a deterministic overall-composition analyser.
   *
   * @param methaneMoleFraction methane mole fraction
   * @return configured analyser
   */
  private static CompositionAnalyzer createAnalyser(double methaneMoleFraction) {
    return new CompositionAnalyzer("AIT-101", createStream("composition source", methaneMoleFraction), "methane",
        AnalyzerPhase.OVERALL);
  }

  /**
   * Creates a deterministic methane/ethane stream.
   *
   * @param name stream name
   * @param methaneMoleFraction methane mole fraction
   * @return configured stream
   */
  private static Stream createStream(String name, double methaneMoleFraction) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", methaneMoleFraction);
    fluid.addComponent("ethane", 1.0 - methaneMoleFraction);
    fluid.setMixingRule("classic");
    return new Stream(name, fluid);
  }

  /**
   * Creates an equilibrated pure-component stream.
   *
   * @param component component name
   *
   * @return configured stream
   */
  private static Stream createSinglePhaseStream(String component) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 1.2);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("single-phase source", fluid);
    stream.run();
    return stream;
  }

  /**
   * Creates a deterministic physical-step identity.
   *
   * @param scope test scope
   * @param index physical-step index
   * @return deterministic identifier
   */
  private static UUID step(String scope, long index) {
    return TransientStepIdentifier.deterministicPhysicalStep("composition-analyser-" + scope, index);
  }

  /**
   * Serializes and restores an analyser.
   *
   * @param analyser source analyser
   * @return restored analyser
   * @throws Exception if Java serialization fails
   */
  private static CompositionAnalyzer roundTrip(CompositionAnalyzer analyser) throws Exception {
    byte[] serialized;
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(analyser);
      output.flush();
      serialized = bytes.toByteArray();
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(serialized))) {
      return (CompositionAnalyzer) input.readObject();
    }
  }
}
