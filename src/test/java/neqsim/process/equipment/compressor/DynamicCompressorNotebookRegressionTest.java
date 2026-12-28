package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.scenario.AntiSurgeDynamicBenchmark;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression tests for the dynamic compressor scenarios demonstrated in the public {@code dynamiccompressor.ipynb}
 * notebook.
 *
 * @author NeqSim
 * @version 1.0
 */
class DynamicCompressorNotebookRegressionTest {
  private static final double TIME_STEP_SECONDS = 1.0;

  /**
   * A notebook-style speed increase should increase compressor head at the same flow.
   *
   * <p>
   * The uncontrolled separator inventories exhibit a sustained, platform-dependent limit cycle. Comparing their
   * long-horizon pressures therefore tests the phase of that cycle rather than the compressor response. The
   * deterministic compressor-map invariant is used instead: at the same flow, the higher speed must produce more
   * polytropic head.
   * </p>
   */
  @Test
  void compressorSpeedUpRaisesMapHeadAtSameFlow() {
    DynamicCompressorProcess model = createNotebookStyleProcess(false);
    double baselineSpeed = model.compressor.getSpeed();
    double speedUp = 11000.0;
    double referenceFlow = model.compressor.getInletStream().getFlowRate("m3/hr");
    double baselineHead = model.compressor.getCompressorChart().getPolytropicHead(referenceFlow, baselineSpeed);
    double speedUpHead = model.compressor.getCompressorChart().getPolytropicHead(referenceFlow, speedUp);

    assertTrue(speedUpHead > baselineHead * 1.01,
        "higher compressor speed should increase map head at the same flow: baseline=" + baselineHead + " at "
            + baselineSpeed + " rpm, speed-up=" + speedUpHead + " at " + speedUp + " rpm");
  }

  /**
   * The reverse-acting discharge-pressure controller must move compressor speed in the physically correct direction: a
   * high pressure demand saturates at the upper speed limit and low demand saturates at the lower limit.
   *
   * <p>
   * Exact tracking of an arbitrary discharge-pressure set point is <em>not</em> asserted, because the two dynamic
   * separator inventories on either side of the machine are slow, hysteretic integrators: at a fixed compressor speed
   * the discharge volume can settle on more than one packed/de-packed operating branch, so the pressure that a fixed
   * speed produces depends on the approach path. Which branch the loop lands on therefore depends on the exact
   * controller trajectory (this is the same limit-cycle / path-dependence pathology handled by
   * {@link #compressorSpeedUpRaisesMapHeadAtSameFlow()}). The deterministic, platform-robust invariant that a
   * regression test can rely on is the controller's manipulated-variable response: the compressor speed moves toward
   * its high limit when more discharge pressure is demanded and toward its low limit when less is demanded. Reachable
   * set-point tracking is checked separately with a fixed inlet, without these inventory dynamics.
   * </p>
   */
  @Test
  void pressureControllerDrivesSpeedTowardDemandedPressure() {
    // This low demand is below the discharge pressure reached within the observation window. It must drive speed
    // to the lower actuator bound; it is not evidence of a reachable equilibrium pressure.
    DynamicCompressorProcess low = createNotebookStyleProcess(true);
    double lowSetpoint = 10.2;
    addDischargePressureController(low, lowSetpoint);
    runTransientSteps(low.process, 400);
    double lowDemandSpeed = low.compressor.getSpeed();
    assertTrue(lowDemandSpeed <= 8600.0 + 1.0,
        "low discharge-pressure demand should saturate at the minimum speed: " + lowDemandSpeed);

    // A set point above the compressor's achievable discharge pressure: the controller must drive the speed up toward
    // its maximum output limit in the attempt.
    DynamicCompressorProcess high = createNotebookStyleProcess(true);
    double aggressiveSetpoint = 22.0;
    addDischargePressureController(high, aggressiveSetpoint);
    runTransientSteps(high.process, 400);
    double highDemandSpeed = high.compressor.getSpeed();

    assertTrue(highDemandSpeed > lowDemandSpeed + 500.0,
        "a higher discharge-pressure set point must command a higher compressor speed: lowDemandSpeed=" + lowDemandSpeed
            + ", highDemandSpeed=" + highDemandSpeed);
    assertTrue(highDemandSpeed >= 12200.0 - 1.0,
        "an unreachable discharge-pressure set point should saturate the compressor at its maximum output limit: speed="
            + highDemandSpeed);
  }

  /** Checks pressure tracking at a map-qualified target without the dynamic separator inventories. */
  @Test
  void pressureControllerTracksReachableSetpointWithFixedInlet() {
    SystemInterface gas = new SystemSrkEos(298.15, 10.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    Stream feed = new Stream("fixed inlet", gas);
    feed.setFlowRate(12000.0, "kg/hr");
    feed.run();
    Compressor compressor = new Compressor("pressure-controlled compressor", feed);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    compressor.setOutletPressure(18.0, "bara");
    compressor.setSpeed(9800.0);
    compressor.run();
    compressor.generateCompressorChart("normal curves", new double[] {8000.0, 9000.0, 9800.0, 11000.0, 12200.0});
    compressor.setMaximumSpeed(12200.0);
    compressor.setMinimumSpeed(8600.0);
    compressor.setSpeed(11000.0);
    compressor.run();
    double targetPressure = compressor.getOutletStream().getPressure("bara");
    compressor.setSpeed(9800.0);
    compressor.run();
    double initialPressure = compressor.getOutletStream().getPressure("bara");
    assertTrue(targetPressure > initialPressure + 0.1, "Target must require a measurable speed response");

    PressureTransmitter transmitter = new PressureTransmitter("PT fixed inlet", compressor.getOutletStream());
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PC fixed inlet");
    controller.setTransmitter(transmitter);
    controller.setControllerSetPoint(targetPressure, "bara");
    controller.setReverseActing(true);
    controller.setOutputLimits(8600.0, 12200.0);
    controller.setControllerParameters(300.0, 25.0, 0.0);
    compressor.addController("PC fixed inlet", controller);
    for (int step = 0; step < 400; step++) {
      compressor.runController(TIME_STEP_SECONDS, UUID.randomUUID());
      compressor.run();
    }
    double controlledPressure = compressor.getOutletStream().getPressure("bara");
    assertTrue(Math.abs(controlledPressure - targetPressure) < 0.01,
        "Reachable fixed-inlet target must be tracked: target=" + targetPressure + ", actual=" + controlledPressure);
  }

  /**
   * Adds a reverse-acting discharge-pressure controller that manipulates compressor speed.
   *
   * @param model process model to instrument
   * @param pressureSetpoint discharge-pressure set point in bara
   */
  private static void addDischargePressureController(DynamicCompressorProcess model, double pressureSetpoint) {
    // The dynamic suction separator owns flow, so evaluate the map at the commanded speed.
    model.compressor.setTransientCalculationMode(Compressor.TransientCalculationMode.QUASI_STEADY);
    PressureTransmitter dischargePressureTransmitter = new PressureTransmitter("PT discharge",
        model.dischargeSeparator.getGasOutStream());
    ControllerDeviceBaseClass pressureController = new ControllerDeviceBaseClass("PC discharge");
    pressureController.setTransmitter(dischargePressureTransmitter);
    pressureController.setControllerSetPoint(pressureSetpoint, "bara");
    pressureController.setReverseActing(true);
    pressureController.setOutputLimits(8600.0, 12200.0);
    pressureController.setControllerParameters(300.0, 25.0, 0.0);
    model.compressor.addController("PC discharge", pressureController);
  }

  /**
   * During the notebook flow-reduction disturbance the production anti-surge controller should open the recycle valve.
   */
  @Test
  void antiSurgeOpensRecycleValveDuringFlowReduction() {
    AntiSurgeDynamicBenchmark benchmark = new AntiSurgeDynamicBenchmark();
    benchmark.run(true);

    assertTrue(benchmark.getMaximumValveOpening() > 5.0,
        "anti-surge valve should open during flow reduction; max opening = " + benchmark.getMaximumValveOpening());
    assertTrue(benchmark.isSurgeAvoided(),
        "anti-surge controller should keep the compressor out of surge; min margin = "
            + benchmark.getMinimumSurgeMargin());
  }

  /**
   * Creates a compact dynamic compressor process with feed and discharge valves, suction and discharge separator
   * inventories, and a generated compressor map.
   *
   * @param dynamicValvePressureCalculation true to calculate valve outlet pressures from Cv during transient runs
   * @return configured process model and key units
   */
  private static DynamicCompressorProcess createNotebookStyleProcess(boolean dynamicValvePressureCalculation) {
    SystemInterface gas = new SystemSrkEos(273.15 + 25.0, 35.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.03);
    gas.setMixingRule("classic");

    Stream feed = new Stream("compressor feed", gas);
    feed.setFlowRate(12000.0, "kg/hr");
    feed.setPressure(35.0, "bara");
    feed.setTemperature(25.0, "C");

    ThrottlingValve feedValve = new ThrottlingValve("feed valve", feed);
    feedValve.setOutletPressure(10.0, "bara");
    feedValve.setCv(2600.0);
    feedValve.setPercentValveOpening(75.0);
    feedValve.setIsCalcOutPressure(dynamicValvePressureCalculation);

    Separator suctionSeparator = new Separator("suction separator", feedValve.getOutletStream());
    suctionSeparator.setInternalDiameter(1.0);
    suctionSeparator.setSeparatorLength(2.0);

    Compressor compressor = new Compressor("dynamic compressor", suctionSeparator.getGasOutStream());
    compressor.setCompressorChartType("interpolate and extrapolate");
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    compressor.setOutletPressure(18.0, "bara");
    compressor.setSpeed(9800.0);
    compressor.setMinimumSpeed(8200.0);
    compressor.setMaximumSpeed(12500.0);

    Separator dischargeSeparator = new Separator("discharge separator", compressor.getOutletStream());
    dischargeSeparator.setInternalDiameter(1.0);
    dischargeSeparator.setSeparatorLength(2.0);

    ThrottlingValve dischargeValve = new ThrottlingValve("discharge valve", dischargeSeparator.getGasOutStream());
    dischargeValve.setOutletPressure(15.0, "bara");
    dischargeValve.setCv(dynamicValvePressureCalculation ? 2000.0 : 1200.0);
    dischargeValve.setPercentValveOpening(55.0);
    dischargeValve.setIsCalcOutPressure(dynamicValvePressureCalculation);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(feedValve);
    process.add(suctionSeparator);
    process.add(compressor);
    process.add(dischargeSeparator);
    process.add(dischargeValve);
    process.run();

    if (dynamicValvePressureCalculation) {
      compressor.generateCompressorCurves();
    } else {
      // The fixed-pressure variant has a different inlet flow from the dynamic-Cv
      // example. Anchor its map at its own physical flow and pressure rise.
      compressor.generateCompressorChart("normal curves", 5);
    }
    compressor.getCompressorChart().setUseCompressorChart(true);
    process.run();

    feedValve.setCalculateSteadyState(false);
    suctionSeparator.setCalculateSteadyState(false);
    compressor.setCalculateSteadyState(false);
    dischargeSeparator.setCalculateSteadyState(false);
    dischargeValve.setCalculateSteadyState(false);

    return new DynamicCompressorProcess(process, suctionSeparator, compressor, dischargeSeparator);
  }

  /**
   * Runs a fixed number of dynamic process steps.
   *
   * @param process process to run
   * @param steps number of transient steps
   */
  private static void runTransientSteps(ProcessSystem process, int steps) {
    for (int step = 0; step < steps; step++) {
      process.runTransient(TIME_STEP_SECONDS, UUID.randomUUID());
    }
  }

  /**
   * Small holder for the units inspected by the regression tests.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class DynamicCompressorProcess {
    private final ProcessSystem process;
    private final Separator suctionSeparator;
    private final Compressor compressor;
    private final Separator dischargeSeparator;

    /**
     * Creates a holder for the process and selected units.
     *
     * @param process process model
     * @param suctionSeparator suction separator inventory
     * @param compressor dynamic compressor
     * @param dischargeSeparator discharge separator inventory
     */
    private DynamicCompressorProcess(ProcessSystem process, Separator suctionSeparator, Compressor compressor,
        Separator dischargeSeparator) {
      this.process = process;
      this.suctionSeparator = suctionSeparator;
      this.compressor = compressor;
      this.dischargeSeparator = dischargeSeparator;
    }
  }
}
