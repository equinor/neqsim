package neqsim.process.measurementdevice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.dynamics.TransientStepIdentifier;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Quantitative physical-scan qualification for three-phase total-liquid and water-interface level signals.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ThreePhaseInterfaceLevelTransmitterPhysicalScanTest extends neqsim.NeqSimTest {
  /** Analytical filtering uses physical time for both independent level signals. */
  @Test
  void firstOrderFiltersMatchAnalyticalStepAndConstantInputRefinement() {
    LevelPair coarse = createPair(0.4, 1.2);
    LevelPair refined = createPair(0.4, 1.2);
    configureFilter(coarse, 2.0);
    configureFilter(refined, 2.0);
    sample(coarse, 0.25, step("coarse-initial", 0));
    sample(refined, 0.25, step("refined-initial", 0));
    coarse.separator.setWaterLevel(0.8);
    coarse.separator.setOilLevel(1.8);
    refined.separator.setWaterLevel(0.8);
    refined.separator.setOilLevel(1.8);

    sample(coarse, 1.0, step("coarse", 0));
    sample(refined, 0.5, step("refined", 0));
    sample(refined, 0.5, step("refined", 1));

    double alpha = 1.0 - Math.exp(-0.5);
    assertEquals(0.4 + alpha * 0.4, coarse.water.getTransientSample("m"), 1.0e-12);
    assertEquals(1.2 + alpha * 0.6, coarse.oil.getTransientSample("m"), 1.0e-12);
    assertEquals(coarse.water.getTransientSample(), refined.water.getTransientSample(), 1.0e-12);
    assertEquals(coarse.oil.getTransientSample(), refined.oil.getTransientSample(), 1.0e-12);

    UUID duplicate = step("duplicate", 0);
    sample(coarse, 0.25, duplicate);
    double heldWater = coarse.water.getTransientSample();
    double heldOil = coarse.oil.getTransientSample();
    coarse.separator.setWaterLevel(0.1);
    coarse.separator.setOilLevel(0.2);
    sample(coarse, 9.0, duplicate);
    assertEquals(heldWater, coarse.water.getTransientSample(), 0.0);
    assertEquals(heldOil, coarse.oil.getTransientSample(), 0.0);
  }

  /** Process scans expose one held start-of-step value for each physical interface. */
  @Test
  void processSystemSamplesBothInterfacesOncePerPhysicalStep() {
    LevelPair pair = createPair(0.35, 1.10);
    pair.water.setTransientSamplingEnabled(true);
    pair.oil.setTransientSamplingEnabled(true);
    pair.water.setFault(SensorFaultType.LINEAR_DRIFT, 0.02);
    pair.oil.setFault(SensorFaultType.LINEAR_DRIFT, -0.01);
    ProcessSystem process = new ProcessSystem("three-phase level scan");
    process.add(pair.water);
    process.add(pair.oil);
    UUID id = step("process", 0);

    process.runTransient(0.5, id);

    assertTrue(pair.water.hasTransientSample(id));
    assertTrue(pair.oil.hasTransientSample(id));
    assertEquals(0.36, pair.water.getTransientSample(), 1.0e-12);
    assertEquals(1.095, pair.oil.getTransientSample(), 1.0e-12);
    assertEquals(2, process.getTransientTransactionCoverage().getParticipantCount());
    assertTrue(process.getTransientTransactionCoverage().isComplete());
    assertEquals(id, process.getCalculationIdentifier());
    assertEquals(0.5, process.getTime(), 0.0);
  }

  /** Multi-area rollback restores noise, filter, drift, delay and held samples for exact replay. */
  @Test
  void coordinatedRollbackReplaysBothSignalsExactly() {
    LevelPair pair = createPair(0.4, 1.2);
    configureNoisySignal(pair.water, 2911L);
    configureNoisySignal(pair.oil, 2912L);
    ProcessSystem waterArea = new ProcessSystem("water interface area");
    waterArea.add(pair.water);
    ProcessSystem oilArea = new ProcessSystem("total liquid area");
    oilArea.add(pair.oil);
    ProcessModel model = new ProcessModel();
    model.add("water", waterArea);
    model.add("oil", oilArea);
    assertTrue(model.getTransientTransactionCoverage().isComplete());
    UUID id = step("rollback", 0);

    TransientStepTransaction transaction = model.beginTransientStepTransaction();
    pair.water.sampleTransient(0.5, id);
    pair.oil.sampleTransient(0.5, id);
    double trialWater = pair.water.getTransientSample();
    double trialOil = pair.oil.getTransientSample();
    transaction.rollback();

    assertFalse(pair.water.hasTransientSample(id));
    assertFalse(pair.oil.hasTransientSample(id));
    pair.water.sampleTransient(0.5, id);
    pair.oil.sampleTransient(0.5, id);
    assertEquals(trialWater, pair.water.getTransientSample(), 0.0);
    assertEquals(trialOil, pair.oil.getTransientSample(), 0.0);
  }

  /** Java restart preserves shared separator binding, sample identity and next-step continuation. */
  @Test
  void serializationPreservesBindingsAndContinuation() throws Exception {
    LevelPair pair = createPair(0.4, 1.2);
    configureFilter(pair, 3.0);
    UUID initialId = step("restart", 0);
    sample(pair, 0.5, initialId);
    String waterIdentity = pair.water.getTransientStateIdentity();
    String oilIdentity = pair.oil.getTransientStateIdentity();

    LevelPair restored = roundTrip(pair);

    assertSame(restored.water.getSeparator(), restored.oil.getSeparator());
    assertEquals(waterIdentity, restored.water.getTransientStateIdentity());
    assertEquals(oilIdentity, restored.oil.getTransientStateIdentity());
    assertTrue(restored.water.hasTransientSample(initialId));
    assertTrue(restored.oil.hasTransientSample(initialId));
    pair.separator.setWaterLevel(0.7);
    pair.separator.setOilLevel(1.6);
    restored.separator.setWaterLevel(0.7);
    restored.separator.setOilLevel(1.6);
    UUID nextId = step("restart", 1);
    sample(pair, 0.5, nextId);
    sample(restored, 0.5, nextId);
    assertEquals(pair.water.getTransientSample(), restored.water.getTransientSample(), 0.0);
    assertEquals(pair.oil.getTransientSample(), restored.oil.getTransientSample(), 0.0);
  }

  /** Legacy direct reads stay raw while invalid and foreign transaction inputs fail before mutation. */
  @Test
  void compatibilityAndInvalidInputsAreExplicit() {
    LevelPair pair = createPair(0.4, 1.2);
    pair.water.setFault(SensorFaultType.LINEAR_DRIFT, 0.5);
    pair.oil.setFault(SensorFaultType.LINEAR_DRIFT, 0.5);
    assertEquals(0.4, pair.water.getMeasuredValue("m"), 0.0);
    assertEquals(1.2, pair.oil.getMeasuredValue(""), 0.0);
    assertEquals(0.8, pair.oil.getOilThickness(), 1.0e-12);
    assertFalse(pair.water.isTransientSamplingEnabled());
    assertFalse(pair.oil.isTransientSamplingEnabled());

    pair.water.setTransientSamplingEnabled(true);
    pair.oil.setTransientSamplingEnabled(true);
    assertThrows(IllegalArgumentException.class, () -> pair.water.sampleTransient(1.0, null));
    assertThrows(IllegalArgumentException.class, () -> pair.oil.sampleTransient(Double.NaN, step("invalid", 0)));
    assertThrows(IllegalStateException.class, pair.water::getTransientSample);
    assertThrows(IllegalStateException.class, pair.oil::getTransientSample);
    assertThrows(RuntimeException.class, () -> pair.water.getTransientSample("ft"));
    assertThrows(RuntimeException.class, () -> pair.oil.getTransientSample("ft"));

    LevelPair other = createPair(0.2, 0.6);
    assertNotEquals(pair.water.getTransientStateIdentity(), other.water.getTransientStateIdentity());
    assertThrows(IllegalArgumentException.class,
        () -> other.water.restoreTransientState(pair.water.captureTransientState()));
    assertThrows(IllegalArgumentException.class,
        () -> other.oil.restoreTransientState(pair.oil.captureTransientState()));

    WaterLevelTransmitter waterSubclass = new WaterLevelTransmitter("custom LIT", pair.separator) {
      private static final long serialVersionUID = 1000L;
    };
    OilLevelTransmitter oilSubclass = new OilLevelTransmitter("custom LT", pair.separator) {
      private static final long serialVersionUID = 1000L;
    };
    assertTrue(waterSubclass.getTransientStateCoverageIssue().contains("subclass"));
    assertTrue(oilSubclass.getTransientStateCoverageIssue().contains("subclass"));
    assertThrows(IllegalStateException.class, waterSubclass::captureTransientState);
    assertThrows(IllegalStateException.class, oilSubclass::captureTransientState);
  }

  /**
   * Creates two transmitters bound to one physically shared three-phase vessel.
   *
   * @param waterLevel water-oil interface height in metres
   * @param oilLevel total-liquid height in metres
   * @return configured transmitter pair
   */
  private static LevelPair createPair(double waterLevel, double oilLevel) {
    ThreePhaseSeparator separator = new ThreePhaseSeparator("V-101");
    separator.setInternalDiameter(2.4);
    separator.setSeparatorLength(6.0);
    separator.setWaterLevel(waterLevel);
    separator.setOilLevel(oilLevel);
    return new LevelPair(separator, new WaterLevelTransmitter("LIT-101B", separator),
        new OilLevelTransmitter("LIT-101A", separator));
  }

  /**
   * Enables equal first-order filters on both signals.
   *
   * @param pair transmitter pair
   * @param timeConstant filter time constant in seconds
   */
  private static void configureFilter(LevelPair pair, double timeConstant) {
    pair.water.setTransientSamplingEnabled(true);
    pair.oil.setTransientSamplingEnabled(true);
    pair.water.setFirstOrderTimeConstant(timeConstant);
    pair.oil.setFirstOrderTimeConstant(timeConstant);
  }

  /**
   * Enables deterministic fault, noise, filter and delay state.
   *
   * @param transmitter transmitter to configure
   * @param seed random seed
   */
  private static void configureNoisySignal(MeasurementDeviceBaseClass transmitter, long seed) {
    TransientMeasurementDevice transientDevice = (TransientMeasurementDevice) transmitter;
    transientDevice.setTransientSamplingEnabled(true);
    transmitter.setNoiseStdDev(0.01);
    transmitter.setRandomSeed(seed);
    transmitter.setFirstOrderTimeConstant(1.5);
    transmitter.setDelaySteps(1);
    transmitter.setFault(SensorFaultType.LINEAR_DRIFT, 0.01);
  }

  /**
   * Samples both physical signals with one shared physical-step identity.
   *
   * @param pair transmitter pair
   * @param dt sample interval in seconds
   * @param id physical-step identity
   */
  private static void sample(LevelPair pair, double dt, UUID id) {
    pair.water.sampleTransient(dt, id);
    pair.oil.sampleTransient(dt, id);
  }

  /**
   * Creates a deterministic physical-step identity.
   *
   * @param scope test scope
   * @param index physical-step index
   * @return deterministic identifier
   */
  private static UUID step(String scope, long index) {
    return TransientStepIdentifier.deterministicPhysicalStep("three-phase-level-" + scope, index);
  }

  /**
   * Serializes and restores both instruments in one object graph.
   *
   * @param pair source pair
   * @return restored pair
   * @throws Exception if Java serialization fails
   */
  private static LevelPair roundTrip(LevelPair pair) throws Exception {
    byte[] serialized;
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(pair);
      output.flush();
      serialized = bytes.toByteArray();
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(serialized))) {
      return (LevelPair) input.readObject();
    }
  }

  /** Shared serializable vessel/instrument graph used by the restart checks. */
  private static final class LevelPair implements java.io.Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    private final ThreePhaseSeparator separator;
    private final WaterLevelTransmitter water;
    private final OilLevelTransmitter oil;

    /**
     * Creates one shared vessel/instrument graph.
     *
     * @param separator three-phase separator
     * @param water water-interface transmitter
     * @param oil total-liquid transmitter
     */
    private LevelPair(ThreePhaseSeparator separator, WaterLevelTransmitter water, OilLevelTransmitter oil) {
      this.separator = separator;
      this.water = water;
      this.oil = oil;
    }
  }

  /** The fraction is the height divided by the maximum liquid height, for direct and held values. */
  @Test
  void fractionIsThePartOfTheMaximumLiquidHeight() {
    LevelPair pair = createPair(0.4, 1.2);
    double top = pair.separator.getMaxLiquidHeight();
    pair.water.setUnit("fraction");
    pair.oil.setUnit("fraction");
    assertEquals(0.4 / top, pair.water.getMeasuredValue(), 1.0e-12);
    assertEquals(1.2 / top, pair.oil.getMeasuredValue(), 1.0e-12);
    assertEquals(0.4, pair.water.getMeasuredValue("m"), 0.0);
    pair.water.setTransientSamplingEnabled(true);
    pair.oil.setTransientSamplingEnabled(true);
    sample(pair, 1.0, step("fraction", 0));
    assertEquals(0.4 / top, pair.water.getTransientSample(), 1.0e-12);
    assertEquals(1.2, pair.oil.getTransientSample("m"), 0.0);
    assertThrows(RuntimeException.class, () -> pair.oil.getMeasuredValue("%"));
  }
}
