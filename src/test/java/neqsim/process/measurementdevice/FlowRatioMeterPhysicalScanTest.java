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
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.FlowRatioMeter.FlowBasis;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Quantitative physical-scan qualification for opt-in flow-ratio signal dynamics.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class FlowRatioMeterPhysicalScanTest extends neqsim.NeqSimTest {
  /** Mass, mole and actual-volume bases preserve an explicitly dimensionless ratio. */
  @Test
  void allFlowBasesProduceDimensionlessHeldRatios() {
    assertBasisRatio(FlowBasis.MASS, "kg/hr", 800.0, 200.0);
    assertBasisRatio(FlowBasis.MOLE, "mole/sec", 8.0, 2.0);
    assertBasisRatio(FlowBasis.VOLUME, "m3/hr", 80.0, 20.0);
  }

  /** Exact first-order response uses physical time and is invariant to constant-input refinement. */
  @Test
  void firstOrderFilterUsesPhysicalTimeAndRefinesExactly() {
    FlowRatioMeter coarse = createMeter("coarse", 20.0, 10.0);
    FlowRatioMeter refined = createMeter("refined", 20.0, 10.0);
    configureFilter(coarse);
    configureFilter(refined);
    coarse.sampleTransient(0.25, step("coarse-initial", 0));
    refined.sampleTransient(0.25, step("refined-initial", 0));
    setMassFlow(coarse.getNumeratorStream(), 40.0);
    setMassFlow(refined.getNumeratorStream(), 40.0);

    UUID coarseStep = step("coarse", 1);
    coarse.sampleTransient(1.0, coarseStep);
    refined.sampleTransient(0.5, step("refined", 1));
    refined.sampleTransient(0.5, step("refined", 2));

    double expected = 2.0 + (1.0 - Math.exp(-1.0 / 2.0)) * 2.0;
    assertEquals(expected, coarse.getTransientSample("1"), 1.0e-12);
    assertEquals(coarse.getTransientSample(""), refined.getTransientSample("dimensionless"), 1.0e-12);
    coarse.sampleTransient(9.0, coarseStep);
    assertEquals(expected, coarse.getTransientSample(""), 1.0e-12);
  }

  /** Drift and discrete delay advance once per unique physical-step identity. */
  @Test
  void modifiersAdvanceOncePerPhysicalStep() {
    FlowRatioMeter meter = createMeter("modifiers", 20.0, 10.0);
    meter.setTransientSamplingEnabled(true);
    meter.setFault(SensorFaultType.LINEAR_DRIFT, 0.2);
    meter.setDelaySteps(1);

    meter.sampleTransient(0.5, step("modifiers", 0));
    setMassFlow(meter.getNumeratorStream(), 40.0);
    UUID second = step("modifiers", 1);
    meter.sampleTransient(1.0, second);
    assertEquals(2.1, meter.getTransientSample(""), 1.0e-12);
    meter.sampleTransient(7.0, second);
    assertEquals(2.1, meter.getTransientSample(""), 1.0e-12);
    meter.sampleTransient(1.0, step("modifiers", 2));
    assertEquals(4.3, meter.getTransientSample(""), 1.0e-12);
  }

  /** Controller, history and alarm scan observe the same held start-of-step value. */
  @Test
  void processControllerAndHistoryShareOnePhysicalSample() {
    FlowRatioMeter meter = createMeter("process", 20.0, 10.0);
    meter.setTransientSamplingEnabled(true);
    meter.setFault(SensorFaultType.LINEAR_DRIFT, 0.2);
    meter.setAlarmConfig(AlarmConfig.builder().highLimit(2.05).unit("").build());
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("RIC-101");
    controller.setTransmitter(meter);
    controller.setUnit("");
    controller.setControllerSetPoint(2.5);

    ProcessSystem process = new ProcessSystem("sampled flow-ratio control");
    process.add(meter);
    process.add(controller);
    UUID id = step("process", 0);
    process.runTransient(0.5, id);

    double held = meter.getTransientSample("");
    assertEquals(2.1, held, 1.0e-12);
    assertEquals(held, controller.getEventLog().get(0).getMeasuredValue(), 0.0);
    assertEquals(held, Double.parseDouble(process.getHistorySnapshot()[0][2]), 0.0);
    assertEquals(held, meter.getAlarmState().getLastValue(), 0.0);
    assertTrue(meter.getAlarmState().isActive());
  }

  /** Rejected trials restore held output, random continuation and deterministic replay. */
  @Test
  void transactionRollbackReplaysSampleControllerAndHistory() {
    FlowRatioMeter meter = createMeter("rollback", 20.0, 10.0);
    meter.setTransientSamplingEnabled(true);
    meter.setNoiseStdDev(0.02);
    meter.setRandomSeed(991L);
    meter.setFirstOrderTimeConstant(1.5);
    meter.setFault(SensorFaultType.LINEAR_DRIFT, 0.01);
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("RIC-201");
    controller.setTransmitter(meter);
    controller.setControllerSetPoint(2.5);

    ProcessSystem process = new ProcessSystem("flow-ratio transaction");
    process.add(meter);
    process.add(controller);
    UUID id = step("rollback", 0);
    TransientStepTransaction transaction = process.beginTransientStepTransaction();
    process.runTransient(0.5, id);
    double trialSample = meter.getTransientSample("");
    double trialResponse = controller.getResponse();
    String trialHistory = process.getHistorySnapshot()[0][2];
    transaction.rollback();

    assertEquals(0, process.getHistorySize());
    process.runTransient(0.5, id);
    assertEquals(trialSample, meter.getTransientSample(""), 0.0);
    assertEquals(trialResponse, controller.getResponse(), 0.0);
    assertEquals(trialHistory, process.getHistorySnapshot()[0][2]);
  }

  /** Serialization preserves the held dimensionless value and physical-step provenance. */
  @Test
  void serializationPreservesHeldSample() throws Exception {
    FlowRatioMeter meter = createMeter("serialization", 20.0, 10.0);
    meter.setUnit("dimensionless");
    meter.setTransientSamplingEnabled(true);
    UUID id = step("serialization", 0);
    meter.sampleTransient(0.5, id);
    double accepted = meter.getTransientSample("");

    FlowRatioMeter restored = roundTrip(meter);

    assertTrue(restored.hasTransientSample(id));
    assertEquals(accepted, restored.getTransientSample("dimensionless"), 0.0);
  }

  /** Disabled sampling keeps the historical read-count-dependent modifier path. */
  @Test
  void disabledSamplingPreservesLegacyDirectReadBehaviour() {
    FlowRatioMeter meter = createMeter("legacy", 20.0, 10.0);
    meter.setTransientSamplingEnabled(true);
    UUID id = step("legacy", 0);
    meter.sampleTransient(0.25, id);
    assertTrue(meter.hasTransientSample(id));

    meter.setTransientSamplingEnabled(false);
    meter.setFault(SensorFaultType.LINEAR_DRIFT, 0.1);
    meter.sampleTransient(0.25, step("legacy", 1));

    assertFalse(meter.hasTransientSample(id));
    assertEquals(2.1, meter.getMeasuredValue(""), 1.0e-12);
    assertEquals(2.2, meter.getMeasuredValue(""), 1.0e-12);
  }

  /** Invalid timing, units and flow bindings reject without replacing the accepted held sample. */
  @Test
  void invalidInputsFailBeforeHeldSamplePublication() {
    FlowRatioMeter meter = createMeter("invalid", 20.0, 10.0);
    meter.setTransientSamplingEnabled(true);
    meter.setFault(SensorFaultType.LINEAR_DRIFT, 0.2);
    UUID accepted = step("invalid", 0);
    meter.sampleTransient(0.5, accepted);
    double acceptedValue = meter.getTransientSample("");

    assertThrows(IllegalArgumentException.class, () -> meter.sampleTransient(1.0, null));
    assertThrows(IllegalArgumentException.class, () -> meter.sampleTransient(0.0, step("invalid", 1)));
    assertThrows(IllegalArgumentException.class, () -> meter.getTransientSample("kg/hr"));
    setMassFlow(meter.getDenominatorStream(), 0.0);
    assertThrows(IllegalStateException.class, () -> meter.sampleTransient(1.0, step("invalid", 2)));
    assertTrue(meter.hasTransientSample(accepted));
    assertEquals(acceptedValue, meter.getTransientSample("1"), 0.0);
    setMassFlow(meter.getDenominatorStream(), 10.0);
    meter.sampleTransient(1.0, step("invalid", 3));
    assertEquals(2.3, meter.getTransientSample(""), 1.0e-12);
  }

  /** Configures an enabled exact first-order signal filter. */
  private static void configureFilter(FlowRatioMeter meter) {
    meter.setTransientSamplingEnabled(true);
    meter.setFirstOrderTimeConstant(2.0);
  }

  /** Verifies one flow basis and its dimensionless held output. */
  private static void assertBasisRatio(FlowBasis basis, String unit, double numerator, double denominator) {
    Stream numeratorStream = createStream(basis + " numerator");
    Stream denominatorStream = createStream(basis + " denominator");
    numeratorStream.setFlowRate(numerator, unit);
    denominatorStream.setFlowRate(denominator, unit);
    numeratorStream.run();
    denominatorStream.run();
    FlowRatioMeter meter = new FlowRatioMeter("FIT-" + basis, numeratorStream, denominatorStream, basis);
    meter.setTransientSamplingEnabled(true);
    meter.sampleTransient(0.25, step(basis.name(), 0));
    assertEquals(4.0, meter.getTransientSample("1"), 1.0e-10);
  }

  /** Creates a mass-basis meter with deterministic methane streams. */
  private static FlowRatioMeter createMeter(String name, double numerator, double denominator) {
    Stream numeratorStream = createStream(name + " numerator");
    Stream denominatorStream = createStream(name + " denominator");
    setMassFlow(numeratorStream, numerator);
    setMassFlow(denominatorStream, denominator);
    return new FlowRatioMeter("FIT-" + name, numeratorStream, denominatorStream, FlowBasis.MASS);
  }

  /** Sets and resolves a stream mass flow. */
  private static void setMassFlow(neqsim.process.equipment.stream.StreamInterface stream, double flow) {
    stream.setFlowRate(flow, "kg/hr");
    stream.run();
  }

  /** Creates a deterministic methane stream. */
  private static Stream createStream(String name) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    return new Stream(name, fluid);
  }

  /** Creates a deterministic physical-step identifier. */
  private static UUID step(String scope, long index) {
    return TransientStepIdentifier.deterministicPhysicalStep("flow-ratio-" + scope, index);
  }

  /** Serializes and restores a meter. */
  private static FlowRatioMeter roundTrip(FlowRatioMeter meter) throws Exception {
    byte[] serialized;
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(meter);
      output.flush();
      serialized = bytes.toByteArray();
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(serialized))) {
      return (FlowRatioMeter) input.readObject();
    }
  }
}
