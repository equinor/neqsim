package neqsim.process.dynamics;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.PressureControlValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.measurementdevice.SensorFaultType;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Public synthetic separator and fixed-discharge compression acceptance fixture for campaign #2911.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SeparatorCompressionReferenceTrainTest {
  private static final double INITIAL_PRESSURE_BARA = 55.0;
  private static final double DISCHARGE_PRESSURE_BARA = 70.0;
  private static final double OUTLET_BLOCK_TIME_S = 5.0;
  private static final double STUDY_END_S = 30.0;

  /**
   * Compares the live pressure loop, a frozen sensor and a blocked gas path on the physical train.
   *
   * @param reporter JUnit reporter for numerical evidence
   */
  @Test
  void qualifiesPressureResponseAndFaults(TestReporter reporter) {
    Map<Scenario, Evidence> refined = new EnumMap<>(Scenario.class);
    for (Scenario scenario : Scenario.values()) {
      Evidence coarse = execute(scenario, 0.5);
      Evidence fine = execute(scenario, 0.25);
      refined.put(scenario, fine);
      reporter.publishEntry(scenario.name(), "0.5 s " + coarse + " | 0.25 s " + fine);
      assertEquals(fine.peakPressure, coarse.peakPressure, 0.5, scenario.name());
      assertEquals(fine.actualPressureIae, coarse.actualPressureIae, 5.0, scenario.name());
      if (scenario == Scenario.BLOCKED_GAS_PATH) {
        assertEquals(OUTLET_BLOCK_TIME_S + 0.5, coarse.firstNoExportSeconds, 0.0);
      }
    }
    Evidence healthy = refined.get(Scenario.HEALTHY);
    Evidence frozen = refined.get(Scenario.FROZEN_TRANSMITTER);
    Evidence blocked = refined.get(Scenario.BLOCKED_GAS_PATH);
    assertTrue(healthy.peakPressure > INITIAL_PRESSURE_BARA);
    assertTrue(healthy.peakPressure < frozen.peakPressure);
    assertTrue(healthy.actualPressureIae < frozen.actualPressureIae);
    assertTrue(blocked.peakPressure > healthy.peakPressure);
    assertEquals(OUTLET_BLOCK_TIME_S + 0.25, blocked.firstNoExportSeconds, 0.0);
    assertEquals(0.0, blocked.finalFlow, 0.0);
    assertEquals(0.0, blocked.finalPower, 0.0);
  }

  /**
   * Checks that rollback and restart preserve the fully connected physical state.
   *
   * @throws Exception if Java serialization or deserialization fails
   */
  @Test
  void rejectedTrialRestoresConnectedTrain() throws Exception {
    Train train = new Train();
    train.step(0.25, 0);
    double initialPressure = train.separator.getPressure("bara");
    double initialFlow = train.compressor.getOutletStream().getFlowRate("kg/sec");
    double initialPower = train.compressor.getPower();
    UUID id = stepId(1);
    double[] trial;
    try (TransientStepTransaction transaction = train.process.beginTransientStepTransaction()) {
      train.process.runTransient(0.25, id);
      trial = train.state();
      transaction.rollback();
    }
    assertEquals(0.25, train.process.getTime(), 0.0);
    assertEquals(initialPressure, train.separator.getPressure("bara"), 0.0);
    assertEquals(initialFlow, train.compressor.getOutletStream().getFlowRate("kg/sec"), 0.0);
    assertEquals(initialPower, train.compressor.getPower(), 0.0);
    train.process.runTransient(0.25, id);
    assertArrayEquals(trial, train.state(), 0.0);

    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(train.process);
    }
    ProcessSystem restarted;
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      restarted = (ProcessSystem) input.readObject();
    }
    train.process.runTransient(0.25, stepId(2));
    restarted.runTransient(0.25, stepId(2));
    assertEquals(train.process.getTime(), restarted.getTime(), 0.0);
    assertArrayEquals(train.state(), stateOf(restarted), 0.0);
  }

  /**
   * Advances a fresh train and measures the pressure and compressor response.
   *
   * @param scenario initiating event and sensor availability
   * @param timestep fixed physical interval in seconds
   * @return numerical evidence for the complete window
   */
  private static Evidence execute(Scenario scenario, double timestep) {
    Train train = new Train();
    Evidence evidence = new Evidence();
    long start = System.nanoTime();
    int steps = (int) Math.round(STUDY_END_S / timestep);
    double previousPressure = INITIAL_PRESSURE_BARA;
    for (int index = 0; index < steps; index++) {
      double time = index * timestep;
      if (time == OUTLET_BLOCK_TIME_S) {
        if (scenario == Scenario.BLOCKED_GAS_PATH) {
          // A hard isolation boundary. Do not model this as a failed or slow commanded valve stroke.
          train.controller.setActive(false);
          train.gasValve.setPercentValveOpening(0.0);
        } else {
          train.feed.setFlowRate(24.0, "kg/sec");
          train.feed.run();
          if (scenario == Scenario.FROZEN_TRANSMITTER) {
            train.transmitter.setFault(SensorFaultType.STUCK_AT_VALUE, INITIAL_PRESSURE_BARA);
          }
        }
      }
      train.step(timestep, index);
      double pressure = train.separator.getPressure("bara");
      evidence.peakPressure = Math.max(evidence.peakPressure, pressure);
      evidence.actualPressureIae += 0.5 * timestep
          * (Math.abs(previousPressure - INITIAL_PRESSURE_BARA) + Math.abs(pressure - INITIAL_PRESSURE_BARA));
      previousPressure = pressure;
      evidence.finalPressure = pressure;
      evidence.finalFlow = train.compressor.getOutletStream().getFlowRate("kg/sec");
      evidence.finalPower = train.compressor.getPower();
      if (evidence.finalFlow == 0.0 && Double.isNaN(evidence.firstNoExportSeconds)) {
        evidence.firstNoExportSeconds = train.process.getTime();
      }
      assertTrue(train.separator.getLiquidLevel() >= 0.0 && train.separator.getLiquidLevel() <= 1.0);
      assertTrue(pressure > 0.0 && train.separator.getTemperature("K") > 0.0);
      assertTrue(train.gasValve.getPercentValveOpening() >= 0.0 && train.gasValve.getPercentValveOpening() <= 100.0);
      if (scenario == Scenario.FROZEN_TRANSMITTER && time >= OUTLET_BLOCK_TIME_S) {
        assertEquals(INITIAL_PRESSURE_BARA, train.transmitter.getTransientSample("bara"), 0.0);
      }
    }
    evidence.wallSeconds = (System.nanoTime() - start) * 1e-9;
    evidence.componentResidual = train.maximumComponentResidual;
    evidence.energyResidual = train.maximumRelativeEnergyResidual;
    assertEquals(STUDY_END_S, train.process.getTime(), 0.0);
    return evidence;
  }

  /**
   * Reads a compact state vector from a live or deserialized process.
   *
   * @param process process containing the fixture tags
   * @return pressure, temperature, level, valve travel, held sample, compressor flow and work
   */
  private static double[] stateOf(ProcessSystem process) {
    Separator separator = (Separator) process.getUnit("V-101");
    PressureControlValve valve = (PressureControlValve) process.getUnit("PCV-101");
    PressureTransmitter transmitter = (PressureTransmitter) process.getMeasurementDevice("PT-101");
    Compressor compressor = (Compressor) process.getUnit("K-101");
    return new double[] {separator.getPressure("bara"), separator.getTemperature("K"), separator.getLiquidLevel(),
        valve.getPercentValveOpening(), transmitter.getTransientSample("bara"),
        compressor.getOutletStream().getFlowRate("kg/sec"), compressor.getPower()};
  }

  /**
   * Creates the identity of an accepted physical step.
   *
   * @param index zero-based physical step index
   * @return reproducible identity for the interval
   */
  private static UUID stepId(int index) {
    return TransientStepIdentifier.deterministicPhysicalStep("separator-compression-reference", index);
  }

  /**
   * Public synthetic disturbances for this fixture.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private enum Scenario {
    HEALTHY, FROZEN_TRANSMITTER, BLOCKED_GAS_PATH
  }

  /**
   * Measurements and residuals for one completed trajectory.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class Evidence {
    private double peakPressure = INITIAL_PRESSURE_BARA;
    private double finalPressure;
    private double actualPressureIae;
    private double finalFlow;
    private double finalPower;
    private double firstNoExportSeconds = Double.NaN;
    private double componentResidual;
    private double energyResidual;
    private double wallSeconds;

    /** {@inheritDoc} */
    @Override
    public String toString() {
      return String.format(Locale.ROOT,
          "peak=%.6f bara, final=%.6f bara, actual IAE=%.6f bar s, export=%.6f kg/s, work=%.3f W, "
              + "first zero export=%.2f s, component residual=%.3g mol, relative U residual=%.3g, runtime=%.3f s",
          peakPressure, finalPressure, actualPressureIae, finalFlow, finalPower, firstNoExportSeconds,
          componentResidual, energyResidual, wallSeconds);
    }
  }

  /**
   * Connected fixture with native process objects and an independent balance check.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class Train {
    private final Stream feed;
    private final Separator separator;
    private final PressureControlValve gasValve;
    private final PressureTransmitter transmitter;
    private final ControllerDeviceBaseClass controller;
    private final Compressor compressor;
    private final ProcessSystem process;
    private double maximumComponentResidual;
    private double maximumRelativeEnergyResidual;

    /** Builds and solves the reference feed, vessel, pressure loop and compressor. */
    private Train() {
      // Same public wet-gas SRK composition and pressure loop as SeparatorPressureControlChainTest.
      SystemInterface fluid = new SystemSrkEos(288.15, INITIAL_PRESSURE_BARA);
      fluid.addComponent("methane", 0.72);
      fluid.addComponent("ethane", 0.06);
      fluid.addComponent("propane", 0.05);
      fluid.addComponent("n-butane", 0.04);
      fluid.addComponent("n-pentane", 0.03);
      fluid.addComponent("n-hexane", 0.05);
      fluid.addComponent("n-heptane", 0.05);
      fluid.createDatabase(true);
      fluid.setMixingRule("classic");
      fluid.setMultiPhaseCheck(true);
      feed = new Stream("FEED-101", fluid);
      feed.setFlowRate(20.0, "kg/sec");
      feed.run();

      separator = new Separator("V-101", feed);
      separator.setInternalDiameter(2.2);
      separator.setSeparatorLength(7.0);
      separator.setLiquidLevel(0.5);
      separator.setCalculateSteadyState(false);

      ThrottlingValve liquidValve = new ThrottlingValve("LV-101", separator.getLiquidOutStream());
      liquidValve.setOutletPressure(40.0);
      liquidValve.setPercentValveOpening(50.0);
      liquidValve.setCalculateSteadyState(false);

      gasValve = new PressureControlValve("PCV-101", separator.getGasOutStream());
      gasValve.setOutletPressure(45.0);
      gasValve.setPercentValveOpening(50.0);
      gasValve.setTravelTimeConstant(4.0);
      gasValve.setPhysicalStepIdempotencyEnabled(true);
      gasValve.setAutoMode(false);
      gasValve.setCalculateSteadyState(false);

      transmitter = new PressureTransmitter("PT-101", separator.getGasOutStream());
      transmitter.setUnit("bara");
      transmitter.setMinimumValue(40.0);
      transmitter.setMaximumValue(70.0);
      transmitter.setTransientSamplingEnabled(true);
      controller = new ControllerDeviceBaseClass("PIC-101");
      controller.setTransmitter(transmitter);
      controller.setControllerSetPoint(INITIAL_PRESSURE_BARA, "bara");
      controller.setControllerParameters(6.0, 30.0, 0.0);
      controller.setReverseActing(false);
      controller.setOutputLimits(5.0, 95.0);
      gasValve.setController(controller);

      compressor = new Compressor("K-101", gasValve.getOutletStream());
      compressor.setOutletPressure(DISCHARGE_PRESSURE_BARA, "bara");
      compressor.setIsentropicEfficiency(0.75);
      process = new ProcessSystem("separator compression reference");
      process.add(feed);
      process.add(separator);
      process.add(liquidValve);
      process.add(gasValve);
      process.add(compressor);
      process.add(transmitter);
      process.run();
      process.setAutomaticTransientSubstepping(false);
      assertTrue(process.getTransientTransactionCoverage().isComplete());
    }

    /**
     * Takes one physical step and audits the vessel and compressor balances.
     *
     * @param timestep physical interval in seconds
     * @param index physical step index
     */
    private void step(double timestep, int index) {
      SystemInterface inventory = separator.getThermoSystem();
      SystemInterface inlet = feed.getThermoSystem();
      SystemInterface gasOutlet = separator.getGasOutStream().getThermoSystem();
      SystemInterface liquidOutlet = separator.getLiquidOutStream().getThermoSystem();
      // The separator update takes the port rates at the start of the single, explicit physical step.
      double expectedEnergy = inventory.getInternalEnergy()
          + timestep * (inlet.getEnthalpy() - gasOutlet.getEnthalpy() - liquidOutlet.getEnthalpy());
      double[] expectedMoles = new double[inventory.getNumberOfComponents()];
      for (int component = 0; component < expectedMoles.length; component++) {
        expectedMoles[component] = inventory.getComponent(component).getNumberOfmoles() + timestep
            * (inlet.getComponent(component).getNumberOfmoles() - gasOutlet.getComponent(component).getNumberOfmoles()
                - liquidOutlet.getComponent(component).getNumberOfmoles());
      }

      process.runTransient(timestep, stepId(index));

      inventory = separator.getThermoSystem();
      for (int component = 0; component < expectedMoles.length; component++) {
        double residual = Math.abs(inventory.getComponent(component).getNumberOfmoles() - expectedMoles[component]);
        maximumComponentResidual = Math.max(maximumComponentResidual, residual);
        assertTrue(residual <= 1e-8, "separator component inventory residual in mol: " + residual);
      }
      double diameter = separator.getInternalDiameter();
      double cylinderVolume = Math.PI * diameter * diameter * separator.getSeparatorLength() / 4.0;
      assertEquals(cylinderVolume, inventory.getVolume("m3"), cylinderVolume * 1e-6);
      double relativeEnergyResidual = Math.abs(inventory.getInternalEnergy() - expectedEnergy)
          / Math.max(Math.abs(expectedEnergy), 1.0);
      maximumRelativeEnergyResidual = Math.max(maximumRelativeEnergyResidual, relativeEnergyResidual);
      assertTrue(relativeEnergyResidual <= 5e-6,
          "separator relative internal energy residual: " + relativeEnergyResidual);

      SystemInterface suction = gasValve.getOutletStream().getThermoSystem();
      SystemInterface discharge = compressor.getOutletStream().getThermoSystem();
      for (int component = 0; component < suction.getNumberOfComponents(); component++) {
        assertEquals(suction.getComponent(component).getNumberOfmoles(),
            discharge.getComponent(component).getNumberOfmoles(), 1e-8);
      }
      if (suction.getFlowRate("kg/sec") > 0.0) {
        assertEquals(DISCHARGE_PRESSURE_BARA, compressor.getOutletStream().getPressure("bara"), 1e-8);
        assertTrue(compressor.getPower() > 0.0);
        assertEquals(discharge.getEnthalpy() - suction.getEnthalpy(), compressor.getPower(), 0.1);
      }
    }

    /**
     * Reads the linked equipment and held sensor state.
     *
     * @return current fixture state vector
     */
    private double[] state() {
      return stateOf(process);
    }
  }
}
