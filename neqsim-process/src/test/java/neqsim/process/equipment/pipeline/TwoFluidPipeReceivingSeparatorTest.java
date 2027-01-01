package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.separator.ReturnGasSource;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.SeparatorTransientEnergyBalanceReport;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Mass, component and energy balance over a severe-slugging S-riser and the separator it feeds, where gas flows back
 * from the separator into the riser. All data are invented (EvenSol/NeqSim-Colab#1110).
 *
 * @author NeqSim
 * @version 1.0
 */
class TwoFluidPipeReceivingSeparatorTest {
  private static final double GAS_SPACE_M3 = 0.0784;

  /** Riser, separator, two product valves and the sums that a balance over the plant boundary needs. */
  private static final class Rig {
    private final Stream feed;
    private final TwoFluidPipe pipe;
    private final Separator separator;
    private final ThrottlingValve gasValve;
    private final ThrottlingValve liquidValve;
    private double startMassKg;
    private double[] startComponentKg;
    private double exportKg;
    private double[] exportComponentKg;
    private double returnedKg;
    private int returnSteps;
    private int counterCurrentSteps;

    /**
     * Builds and initializes the rig.
     *
     * @param connected true to let the separator supply returned gas
     * @param threePhase true for a three-phase separator
     */
    Rig(boolean connected, boolean threePhase) {
      feed = feed();
      var riser = new RiserConfiguration(RiserConfiguration.RiserType.LAZY_S).setWaterDepth(12.6).setArchDepth(6.2)
          .setArchRadius(0.5).setSagDepth(7.9).setInnerDiameter(0.0762);
      pipe = riser.createTwoFluidPipe("S-riser", feed, 19.81, -3.0, 1.0, 1.0);
      pipe.setRoughness(1.5e-6);
      pipe.setOutletPressure(1.2, "bara");
      pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
      pipe.configureSevereSlugging(GAS_SPACE_M3);
      pipe.run();
      separator = threePhase ? new ThreePhaseSeparator("receiver", pipe.getOutletStream())
          : new Separator("receiver", pipe.getOutletStream());
      separator.setInternalDiameter(0.5);
      separator.setSeparatorLength(3.0);
      separator.setLiquidLevel(0.5);
      separator.run();
      gasValve = valve("gas valve", separator.getGasOutStream(), 8.333);
      liquidValve = valve("liquid valve", separator.getLiquidOutStream(), 20.0);
      addControllers();
      separator.setCalculateSteadyState(false);
      gasValve.setCalculateSteadyState(false);
      liquidValve.setCalculateSteadyState(false);
      if (!threePhase) {
        separator.setConservativeTransientEnergyIntegrationEnabled(true);
        separator.setTransientEnergyBalanceTrackingEnabled(true);
      }
      separator.initializeTransientCalculation();
      if (connected) {
        pipe.connectReceivingSeparator(separator);
      }
      startMassKg = riserMassKg() + vesselMassKg();
      startComponentKg = vesselComponentKg();
      exportComponentKg = new double[startComponentKg.length];
    }

    /**
     * Makes the flashed nitrogen and oil feed with invented rates.
     *
     * @return feed stream
     */
    private static Stream feed() {
      double area = Math.PI * 0.0762 * 0.0762 / 4.0;
      double gasRate = 0.5 * area * 1.204;
      double oilRate = 0.3 * area * 856.0;
      var fluid = new SystemSrkEos(298.15, 2.3);
      fluid.addComponent("nitrogen", gasRate / 0.0280134);
      fluid.addTBPfraction("Oil", oilRate / 0.220, 0.220, 0.856);
      fluid.setMixingRule("classic");
      Stream stream = new Stream("feed", fluid);
      stream.setFlowRate(gasRate + oilRate, "kg/sec");
      stream.run();
      return stream;
    }

    /**
     * Makes a product valve to atmospheric pressure.
     *
     * @param name valve name
     * @param inlet separator outlet
     * @param opening start opening in percent
     * @return solved valve
     */
    private static ThrottlingValve valve(String name, neqsim.process.equipment.stream.StreamInterface inlet,
        double opening) {
      var valve = new ThrottlingValve(name, inlet);
      valve.setOutletPressure(1.01325);
      valve.setPercentValveOpening(opening);
      valve.run();
      return valve;
    }

    /** Adds the pressure and level controllers of the issue. */
    private void addControllers() {
      var pressure = new PressureTransmitter("PT", separator.getGasOutStream());
      pressure.setUnit("bara");
      pressure.setMaximumValue(2.0);
      pressure.setMinimumValue(0.9);
      var pressureController = new ControllerDeviceBaseClass("PC");
      pressureController.setTransmitter(pressure);
      pressureController.setReverseActing(false);
      pressureController.setControllerSetPoint(1.2);
      pressureController.setControllerParameters(1.0, 20.0, 0.0);
      gasValve.addController("PC", pressureController);
      var level = new LevelTransmitter("LT", separator);
      level.setMaximumValue(1.0);
      level.setMinimumValue(0.0);
      var levelController = new ControllerDeviceBaseClass("LC");
      levelController.setTransmitter(level);
      levelController.setReverseActing(false);
      levelController.setControllerSetPoint(0.5);
      levelController.setControllerParameters(1.5, 70.0, 0.0);
      liquidValve.addController("LC", levelController);
    }

    /**
     * Advances riser, separator and valves in flow order.
     *
     * @param steps number of steps
     * @param dt step in s
     * @param connected whether the pipe reads the vessel pressure itself
     */
    void advance(int steps, double dt, boolean connected) {
      for (int step = 0; step < steps; step++) {
        UUID id = UUID.randomUUID();
        if (!connected) {
          pipe.setOutletPressure(separator.getPressure(), "bara");
        }
        pipe.runTransient(dt, id);
        countReturn(dt);
        addExport(separator.getGasOutStream(), dt);
        addExport(separator.getLiquidOutStream(), dt);
        separator.runTransient(dt, id);
        gasValve.runTransient(dt, id);
        liquidValve.runTransient(dt, id);
      }
    }

    /**
     * Counts the steps with gas going back, and those where liquid flowed out at the same time.
     *
     * @param dt step in s
     */
    private void countReturn(double dt) {
      var report = pipe.getLastMassBalanceReport();
      if (report.getOutletMassKg(Phase.GAS) < 0.0) {
        returnSteps++;
        returnedKg += pipe.getReturnGasRate() * dt;
        assertEquals(-report.getOutletMassKg(Phase.GAS), pipe.getReturnGasRate() * dt, 1.0e-15);
        if (report.getOutletMassKg(Phase.LIQUID) > 0.0) {
          counterCurrentSteps++;
        }
      }
    }

    /**
     * Adds what the vessel gives to one outlet in the next step.
     *
     * @param outlet vessel outlet
     * @param dt step in s
     */
    private void addExport(neqsim.process.equipment.stream.StreamInterface outlet, double dt) {
      var fluid = outlet.getFluid();
      for (int i = 0; i < exportComponentKg.length; i++) {
        double mass = fluid.getComponent(i).getNumberOfmoles() * fluid.getComponent(i).getMolarMass() * dt;
        exportComponentKg[i] += mass;
        exportKg += mass;
      }
    }

    /** @return gas and liquid in the riser and in the gas space upstream of it in kg */
    private double riserMassKg() {
      return pipe.getTotalMassInventory() + GAS_SPACE_M3 * pipe.getSectionSnapshots()[0].getGasDensity();
    }

    /** @return mass of each component in the vessel in kg */
    private double[] vesselComponentKg() {
      var vessel = separator.getThermoSystem();
      double[] mass = new double[vessel.getNumberOfComponents()];
      for (int i = 0; i < mass.length; i++) {
        mass[i] = vessel.getComponent(i).getNumberOfmoles() * vessel.getComponent(i).getMolarMass();
      }
      return mass;
    }

    /** @return mass in the vessel in kg */
    private double vesselMassKg() {
      double mass = 0.0;
      for (double component : vesselComponentKg()) {
        mass += component;
      }
      return mass;
    }

    /**
     * Gives the mass that appears without having crossed the plant boundary.
     *
     * @param seconds elapsed time in s
     * @return final minus start minus feed plus export in kg
     */
    double massErrorKg(double seconds) {
      return riserMassKg() + vesselMassKg() + exportKg - startMassKg - feed.getFlowRate("kg/sec") * seconds;
    }
  }

  /** The mass error of a plain stream is the returned gas. The connection removes it, at two time steps. */
  @Test
  void connectionClosesTheMassBalanceOverRiserAndSeparator() {
    Rig plain = new Rig(false, false);
    plain.advance(200, 0.5, false);
    assertTrue(plain.returnSteps > 10, "the case must have returned gas");
    assertEquals(plain.returnedKg, plain.massErrorKg(100.0), 0.01 * plain.returnedKg);

    for (double dt : new double[] {0.5, 0.25}) {
      Rig rig = new Rig(true, false);
      rig.advance((int) Math.round(100.0 / dt), dt, true);
      double feedKg = 100.0 * rig.feed.getFlowRate("kg/sec");
      assertTrue(rig.returnSteps > 10);
      assertEquals(0.0, rig.massErrorKg(100.0), 1.0e-9 * feedKg);
      assertEquals(0.0, rig.separator.getTransientMassBalanceError(), 1.0e-9 * feedKg);
      checkComponentsAndEnergy(rig);
    }
  }

  /**
   * Checks the returned components and the energy balance of the vessel.
   *
   * @param rig rig after a dynamic run with returned gas
   */
  private static void checkComponentsAndEnergy(Rig rig) {
    var ledger = rig.separator.getReturnGasLedger();
    assertEquals(rig.returnedKg, ledger.getMassKg(), 1.0e-12);
    double[] taken = ledger.getComponentMassKg();
    double[] difference = ledger.getCompositionDifferenceKg();
    assertEquals(ledger.getMassKg(), taken[0] + taken[1], 1.0e-12);
    assertEquals(0.0, difference[0] + difference[1], 1.0e-12);
    assertTrue(Math.abs(difference[0]) < 1.0e-4 * taken[0], "frozen and real gas differ by " + difference[0]);
    assertEquals(SeparatorTransientEnergyBalanceReport.TrackingStatus.COMPLETE,
        rig.separator.getTransientEnergyBalanceTrackingStatus());
    assertEquals(SeparatorTransientEnergyBalanceReport.EnergyVerdict.PASS,
        rig.separator.assessTransientEnergyBalance(1.0e-5));
  }

  /** Oil that flows out while gas comes back keeps its full rate and has no share of the returned gas. */
  @Test
  void outletStreamKeepsTheLiquidWhenGasComesBackAtTheSameTime() {
    Rig rig = new Rig(true, false);
    boolean found = false;
    for (int step = 0; step < 100 && !found; step++) {
      rig.advance(1, 2.0, true);
      found = rig.counterCurrentSteps > 0;
    }
    assertTrue(found, "the case must have oil out and gas back in the same call");
    var report = rig.pipe.getLastMassBalanceReport();
    assertEquals(report.getOutletMassKg(Phase.LIQUID), 2.0 * rig.pipe.getOutletStream().getFlowRate("kg/sec"), 1.0e-9);
    assertTrue(report.getOutletMassKg(Phase.TOTAL) < report.getOutletMassKg(Phase.LIQUID));
  }

  /** The three-phase separator has its own transient step and must give the same closure. */
  @Test
  void threePhaseSeparatorSuppliesReturnedGas() {
    Rig rig = new Rig(true, true);
    rig.advance(100, 0.5, true);
    assertTrue(rig.returnSteps > 5);
    assertEquals(0.0, rig.massErrorKg(50.0), 1.0e-9 * 50.0 * rig.feed.getFlowRate("kg/sec"));
    assertEquals(rig.returnedKg, rig.separator.getReturnGasLedger().getMassKg(), 1.0e-12);
    rig.separator.initializeTransientCalculation();
    assertNull(rig.separator.getReturnGasLedger());
  }

  /** A process system advances the connected units with its own substeps, and a copy of it stays connected. */
  @Test
  void processSystemAndItsCopyKeepTheConnection() {
    Rig rig = new Rig(true, false);
    var process = new ProcessSystem();
    process.add(rig.feed);
    process.add(rig.pipe);
    process.add(rig.separator);
    process.add(rig.gasValve);
    process.add(rig.liquidValve);
    var copy = SerializationUtils.clone(process);
    for (ProcessSystem system : new ProcessSystem[] {process, copy}) {
      system.setTimeStep(0.5);
      for (int step = 0; step < 100; step++) {
        system.runTransient();
      }
      var separator = (Separator) system.getUnit("receiver");
      assertNotNull(separator.getReturnGasLedger());
      assertTrue(separator.getReturnGasLedger().getMassKg() > 0.001);
      assertEquals(system.getUnit("S-riser"), separator.getReturnGasSource());
      assertEquals(0.0, separator.getTransientMassBalanceError(), 1.0e-9);
    }
  }

  /**
   * One process step is divided into many sub-steps, and the balance must cover all of them
   * (EvenSol/NeqSim-Colab#1119).
   */
  @Test
  void processStepReportCoversAllSubsteps() {
    Rig rig = new Rig(true, false);
    var process = new ProcessSystem();
    process.add(rig.feed);
    process.add(rig.pipe);
    process.add(rig.separator);
    process.add(rig.gasValve);
    process.add(rig.liquidValve);
    double outletKg = 0.0;
    double startKg = rig.pipe.getTotalMassInventory();
    double inletKg = 0.0;
    for (int step = 0; step < 40; step++) {
      double before = rig.pipe.getTotalMassInventory();
      process.runTransient(0.5, UUID.randomUUID());
      var report = rig.pipe.getProcessStepMassBalanceReport();
      assertTrue(process.getLastTransientSubstepCount() > 1, "the case must have sub-steps");
      assertEquals(0.5 * (step + 1), rig.pipe.getTime(), 1.0e-9);
      assertEquals(rig.pipe.getSimulationTime(), rig.pipe.getTime(), 1.0e-9);
      assertTrue(rig.pipe.getLastMassBalanceReport().getElapsedTimeSeconds() < 0.3);
      assertEquals(0.5, report.getElapsedTimeSeconds(), 1.0e-9);
      assertEquals(before, report.getInitialMassKg(Phase.TOTAL), 1.0e-9);
      assertEquals(rig.pipe.getTotalMassInventory(), report.getFinalMassKg(Phase.TOTAL), 1.0e-9);
      assertEquals(0.0, report.getResidualKg(Phase.TOTAL), 1.0e-9);
      inletKg += report.getInletMassKg(Phase.TOTAL);
      outletKg += report.getOutletMassKg(Phase.TOTAL);
    }
    assertEquals(rig.pipe.getTotalMassInventory() - startKg, inletKg - outletKg, 1.0e-8);

    // A call outside a process is a step of its own, also for a stored copy.
    var copy = (TwoFluidPipe) SerializationUtils.clone(process).getUnit("S-riser");
    for (TwoFluidPipe pipe : new TwoFluidPipe[] {rig.pipe, copy}) {
      pipe.connectReceivingSeparator(null);
      pipe.runTransient(0.1, UUID.randomUUID());
      pipe.runTransient(0.1, UUID.randomUUID());
      assertEquals(pipe.getLastMassBalanceReport(), pipe.getProcessStepMassBalanceReport());
    }
    rig.pipe.run();
    assertNull(rig.pipe.getProcessStepMassBalanceReport());
  }

  /** A locked pipe does not advance, so the process step has no balance to report. */
  @Test
  void lockedPipeHasNoProcessStepReport() {
    Rig rig = new Rig(false, false);
    var process = new ProcessSystem();
    process.add(rig.feed);
    process.add(rig.pipe);
    process.runTransient(0.5, UUID.randomUUID());
    assertNotNull(rig.pipe.getProcessStepMassBalanceReport());
    rig.pipe.setLockedInactive(true);
    process.runTransient(0.5, UUID.randomUUID());
    assertNull(rig.pipe.getProcessStepMassBalanceReport());
    assertEquals(0.5, rig.pipe.getSimulationTime(), 1.0e-9);
    assertEquals(1.0, rig.pipe.getTime(), 1.0e-9);
  }

  /** The example in TWOFLUIDPIPE_MODEL.md, with a separator that has no outlet valves. */
  @Test
  void documentedExampleRuns() {
    TwoFluidPipe pipe = new Rig(false, false).pipe;
    Separator separator = new Separator("receiver", pipe.getOutletStream());
    separator.run();
    separator.setCalculateSteadyState(false);
    pipe.connectReceivingSeparator(separator);
    for (int step = 0; step < 200; step++) {
      UUID id = UUID.randomUUID();
      pipe.runTransient(0.5, id);
      separator.runTransient(0.5, id);
    }
    double returnedGasKg = separator.getReturnGasLedger().getMassKg();
    assertTrue(returnedGasKg > 0.0);
    pipe.setAccumulateSevereSluggingHistory(true);
    pipe.runTransient(0.5, UUID.randomUUID());
    separator.runTransient(0.5, UUID.randomUUID());
    pipe.runTransient(0.5, UUID.randomUUID());
    assertThrows(IllegalStateException.class, () -> pipe.analyzeSevereSlugging(0.0));
  }

  /** Wrong connections stop with a message instead of losing gas. */
  @Test
  void wrongConnectionsAreRejected() {
    Rig rig = new Rig(true, false);
    var other = new Separator("other", rig.feed);
    assertThrows(IllegalArgumentException.class, () -> rig.pipe.connectReceivingSeparator(other));
    assertEquals(rig.pipe, rig.separator.getReturnGasSource());

    rig.separator.setCalculateSteadyState(true);
    assertThrows(IllegalStateException.class, () -> rig.pipe.runTransient(0.5, UUID.randomUUID()));
    rig.separator.setCalculateSteadyState(false);

    rig.separator.setReturnGasSource(null);
    assertThrows(IllegalStateException.class, () -> rig.pipe.runTransient(0.5, UUID.randomUUID()));

    rig.pipe.connectReceivingSeparator(null);
    rig.pipe.runTransient(0.5, UUID.randomUUID());
    assertNull(rig.separator.getReturnGasSource());

    var ordinary = new TwoFluidPipe("ordinary", rig.feed);
    var vessel = new Separator("vessel", ordinary.getOutletStream());
    assertThrows(IllegalStateException.class, () -> ordinary.connectReceivingSeparator(vessel));
  }

  /** A rejected separator step changes neither the vessel nor the returned gas. */
  @Test
  void separatorChecksTheReturnedRateAndRestoresItsStateAfterFailure() {
    Rig rig = new Rig(false, false);
    rig.separator.setReturnGasSource(new FixedReturn(0.002));
    double stableStep = rig.separator.getMaxStableTransientTimeStep();
    rig.separator.runTransient(0.5, UUID.randomUUID());
    assertEquals(0.001, rig.separator.getReturnGasLedger().getMassKg(), 1.0e-15);
    // The source knows no component, so all of the gas is reported as a difference.
    assertEquals(0.001, java.util.Arrays.stream(rig.separator.getReturnGasLedger().getCompositionDifferenceKg()).sum(),
        1.0e-15);
    rig.separator.setReturnGasSource(new FixedReturn(1.0));
    assertTrue(rig.separator.getMaxStableTransientTimeStep() < stableStep);

    double mass = rig.vesselMassKg();
    for (double rate : new double[] {-1.0e-3, Double.NaN, Double.POSITIVE_INFINITY}) {
      rig.separator.setReturnGasSource(new FixedReturn(rate));
      assertThrows(IllegalStateException.class, () -> rig.separator.runTransient(0.5, UUID.randomUUID()));
      assertEquals(mass, rig.vesselMassKg(), 1.0e-12);
      assertEquals(0.001, rig.separator.getReturnGasLedger().getMassKg(), 1.0e-15);
    }
  }

  /**
   * Source with a fixed rate and no known components.
   *
   * @param rate returned gas in kg/s
   */
  private record FixedReturn(double rate) implements ReturnGasSource {
    private static final long serialVersionUID = 1L;

    @Override
    public double getReturnGasRate() {
      return rate;
    }

    @Override
    public double getReturnGasMassFraction(String componentName) {
      return 0.0;
    }
  }
}
