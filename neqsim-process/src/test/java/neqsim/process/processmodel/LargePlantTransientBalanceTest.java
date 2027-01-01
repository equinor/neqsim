package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pipeline.CompositionalLinePackPipe;
import neqsim.process.equipment.pipeline.CompositionalLinePackPipe.BalanceSnapshot;
import neqsim.process.equipment.pipeline.CompositionalLinePackPipe.ComponentBalance;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemSrkEos;

/** External balances for independent rich-gas trains in the #6764 reference case. */
class LargePlantTransientBalanceTest extends neqsim.NeqSimTest {
  /** Paired runs must use the same simulated interval and the same number of physical steps. */
  @Test
  @Tag("slow")
  void splitAreasPreserveWithdrawalsAndClocks() {
    double[] reference = simulate(2, false, 1.0, 18);
    double[] partitioned = simulate(2, true, 1.0, 18);
    for (int i = 0; i < reference.length; i++) {
      assertEquals(reference[i], partitioned[i], 1.0e-6);
    }
  }

  /** Full qualification uses the prescribed feed pulse and compares pressure at common times. */
  @Test
  @Tag("benchmark")
  void eightTrainRefinement() {
    double[] coarse = simulate(8, false, 1.0, 40);
    for (double dt : new double[] {0.5, 0.25}) {
      double[] fine = simulate(8, false, dt, 40);
      for (int i = 0; i < coarse.length; i++) {
        assertEquals(coarse[i], fine[2 * i + 1], 0.01 * coarse[i]);
      }
      coarse = fine;
    }
  }

  /**
   * Runs all branches through the same ProcessModel clock.
   *
   * @param count independent train count
   * @param splitAreas place each train in its own process area
   * @param dt step duration in seconds
   * @param duration simulation length in whole seconds
   * @return first train export pressure at accepted endpoints in bara
   */
  private double[] simulate(int count, boolean splitAreas, double dt, int duration) {
    ProcessModel plant = new ProcessModel();
    ProcessSystem[] areas = new ProcessSystem[splitAreas ? count : 1];
    Train[] trains = new Train[count];
    for (int i = 0; i < areas.length; i++) {
      areas[i] = new ProcessSystem();
      areas[i].setAutomaticInitialStateSnapshotEnabled(false);
    }
    for (int i = 0; i < count; i++) {
      trains[i] = new Train(areas[splitAreas ? i : 0], "train" + i + "-");
    }
    for (int i = 0; i < areas.length; i++) {
      plant.add("area" + i, areas[i]);
      areas[i].run();
      assertTrue(areas[i].solved());
    }
    for (Train train : trains) {
      train.vessel.setCalculateSteadyState(false);
    }
    double[] pressure = new double[(int) (duration / dt)];
    for (int step = 0; step < pressure.length; step++) {
      double start = step * dt;
      for (Train train : trains) {
        train.feed.setFlowRate(start >= 5.0 && start < 15.0 ? 10.5 : 10.0, "kg/sec");
        train.compressor.setOutletPressure(70.0 + 0.1 * (train.controller.getResponse() - 30.0));
      }
      plant.runTransient(dt, UUID.randomUUID());
      for (ProcessSystem area : areas) {
        assertEquals(start + dt, area.getTime(), 1.0e-10);
      }
      pressure[step] = trains[0].pipe.getOutletStream().getPressure();
      for (Train train : trains) {
        assertEquals(pressure[step], train.pipe.getOutletStream().getPressure(), 1.0e-6);
        train.audit(dt, start >= 1.0);
      }
    }
    return pressure;
  }

  /** Exercise pressurisation and restart downstream of the existing algebraic export line. */
  @Test
  @Tag("benchmark")
  void eightTrainsWithLinePack() {
    verifyLinePack(8, 1.0, 40);
  }

  /** Keep a shorter case available for focused checks of both transitions. */
  @Test
  @Tag("slow")
  void singleTrainWithLinePack() {
    verifyLinePack(1, 1.0, 18);
  }

  /**
   * Withdraw at the initial delivery rate except during the four-second export shut-in. Each line is supplied by its
   * train without pressure feedback to the cooler or compressor.
   *
   * @param count number of independent trains
   * @param dt interval in seconds dividing all event times
   * @param seconds simulated duration in seconds
   */
  private void verifyLinePack(int count, double dt, int seconds) {
    ProcessSystem area = new ProcessSystem();
    area.setAutomaticInitialStateSnapshotEnabled(false);
    Train[] trains = new Train[count];
    for (int i = 0; i < count; i++) {
      trains[i] = new Train(area, "train" + i + "-");
    }
    area.run();
    assertTrue(area.solved());
    ExportAudit[] exports = new ExportAudit[count];
    for (int i = 0; i < count; i++) {
      trains[i].vessel.setCalculateSteadyState(false);
      exports[i] = new ExportAudit(trains[i], area, "delivery" + i);
    }
    for (int step = 0; step < seconds / dt; step++) {
      double start = step * dt;
      boolean closed = start >= 8.0 && start < 12.0;
      for (ExportAudit export : exports) {
        Train train = export.train;
        train.feed.setFlowRate(start >= 5.0 && start < 15.0 ? 10.5 : 10.0, "kg/sec");
        train.compressor.setOutletPressure(70.0 + 0.1 * (train.controller.getResponse() - 30.0));
        export.line.setOutletMassFlowRate(closed ? 0.0 : export.demand);
      }
      area.runTransient(dt, UUID.randomUUID());
      assertEquals(start + dt, area.getTime(), 1.0e-10);
      for (ExportAudit export : exports) {
        export.check(start, dt, closed);
      }
    }
  }

  /** External balance over the vessel and the finite-volume delivery line together. */
  private static final class ExportAudit {
    private final Train train;
    private final CompositionalLinePackPipe line;
    private final double demand;
    private BalanceSnapshot previous;
    private double massResidual;
    private double energyResidual;
    private double feedMass;
    private double shaftWork;
    private final double[] componentResidual = new double[4];
    private final double[] componentFeed = new double[4];

    /**
     * Adds a horizontal line with wall storage and heat loss to a converged train.
     *
     * @param train upstream train
     * @param area containing process
     * @param name delivery line tag
     */
    ExportAudit(Train train, ProcessSystem area, String name) {
      this.train = train;
      line = new CompositionalLinePackPipe(name, train.pipe.getOutletStream());
      line.setLength(10000.0);
      line.setDiameter(0.3);
      line.setNumberOfSections(4);
      line.setHeatTransferCoefficient(2.0);
      line.setConstantSurfaceTemperature(288.15);
      line.setMaxTimeStep(0.5);
      line.run();
      area.add(line);
      demand = line.getOutletMassFlowRate();
      previous = line.getBalanceSnapshot();
    }

    /**
     * Compare external transfers against changes in both inventories. The intermediate gas stream cancels.
     *
     * @param start start of the interval in seconds
     * @param dt interval duration in seconds
     * @param closed whether delivery was shut in
     */
    void check(double start, double dt, boolean closed) {
      BalanceSnapshot now = line.getBalanceSnapshot();
      assertEquals(start + dt, now.timeSeconds(), 1.0e-9);
      double delivered = now.outletMassKg() - previous.outletMassKg();
      assertEquals(closed ? 0.0 : demand * dt, delivered, 1.0e-8);
      assertTrue(now.heatJ() < previous.heatJ());
      if (closed) {
        assertTrue(now.storedMassKg() > previous.storedMassKg());
      }
      if (start >= 1.0) {
        checkExternalBalance(now, dt);
      }
      // Keep the original separator-only assertions and advance their common inventory reference exactly once.
      train.audit(dt, start >= 1.0);
      previous = now;
    }

    /**
     * Apply #6765 interval and cumulative tolerances relative to feed and shaft input. The additional line accounts for
     * internal and wall energy. Only the upstream algebraic pipe has a kinetic correction.
     *
     * @param now end-of-step inventory and integrated transfers
     * @param dt interval duration in seconds
     */
    private void checkExternalBalance(BalanceSnapshot now, double dt) {
      StreamInterface oil = train.split.getSplitStream(0);
      double supplied = dt * train.feed.getFlowRate("kg/sec");
      double massChange = train.vessel.getThermoSystem().getMass("kg") - train.previousMass
          + (now.storedMassKg() - previous.storedMassKg());
      double massError = supplied - dt * oil.getFlowRate("kg/sec") - (now.outletMassKg() - previous.outletMassKg())
          - massChange;
      massResidual += massError;
      feedMass += supplied;
      assertEquals(0.0, massError, 1.0e-5 * supplied);
      assertEquals(0.0, massResidual, 1.0e-5 * feedMass);

      double work = dt * (train.compressor.getPower() + train.pump.getPower());
      double kinetic = train.kineticPower(train.cooler.getOutletStream())
          - train.kineticPower(train.pipe.getOutletStream());
      double net = work
          + dt * (train.feed.getThermoSystem().getEnthalpy() + train.cooler.getDuty() + kinetic
              - oil.getThermoSystem().getEnthalpy())
          + (now.heatJ() - previous.heatJ()) - (now.outletEnergyJ() - previous.outletEnergyJ());
      double energyError = net - (train.vessel.getThermoSystem().getInternalEnergy() - train.previousEnergy)
          - (now.storedEnergyJ() - previous.storedEnergyJ());
      energyResidual += energyError;
      shaftWork += work;
      assertEquals(0.0, energyError, 1.0e-4 * work);
      assertEquals(0.0, energyResidual, 1.0e-4 * shaftWork);

      for (int k = 0; k < train.previousMoles.length; k++) {
        String name = train.feed.getThermoSystem().getComponent(k).getName();
        double molarMass = train.feed.getThermoSystem().getComponent(k).getMolarMass();
        double incoming = dt * molarMass * train.feed.getThermoSystem().getComponent(k).getNumberOfmoles();
        double liquid = dt * molarMass * oil.getThermoSystem().getComponent(name).getNumberOfmoles();
        double vesselChange = molarMass
            * (train.vessel.getThermoSystem().getComponent(name).getNumberOfmoles() - train.previousMoles[k]);
        ComponentBalance end = now.components().get(name);
        ComponentBalance begin = previous.components().get(name);
        double error = incoming - liquid - (end.outletKg() - begin.outletKg()) - vesselChange
            - (end.storedKg() - begin.storedKg());
        componentResidual[k] += error;
        componentFeed[k] += incoming;
        assertEquals(0.0, error, 1.0e-5 * incoming, name);
        assertEquals(0.0, componentResidual[k], 1.0e-5 * componentFeed[k], name);
      }
    }
  }

  /** One train with the separator as its only storage element. */
  private static final class Train {
    private final Stream feed;
    private final Separator vessel;
    private final Compressor compressor;
    private final Pump pump;
    private final Cooler cooler;
    private final AdiabaticPipe pipe;
    private final Splitter split;
    private final ControllerDeviceBaseClass controller;
    private final double[] previousMoles = new double[4];
    private double previousMass;
    private double previousEnergy;

    /**
     * Builds one SRK train with explicit same-interval liquid return.
     *
     * @param process receiving area
     * @param prefix unique equipment name prefix
     */
    Train(ProcessSystem process, String prefix) {
      SystemSrkEos fluid = new SystemSrkEos(303.15, 35.0);
      fluid.addComponent("methane", 0.78);
      fluid.addComponent("ethane", 0.08);
      fluid.addComponent("propane", 0.06);
      fluid.addComponent("n-heptane", 0.08);
      fluid.setMixingRule(2);
      feed = new Stream(prefix + "feed", fluid);
      feed.setFlowRate(10.0, "kg/sec");
      Stream back = feed.clone(prefix + "return");
      back.setFlowRate(0.1, "kg/sec");
      Mixer mixer = new Mixer(prefix + "mixer");
      mixer.addStream(feed);
      mixer.addStream(back);
      vessel = new Separator(prefix + "vessel", mixer.getOutletStream());
      vessel.setInternalDiameter(2.0);
      vessel.setSeparatorLength(6.0);
      vessel.setConservativeTransientEnergyIntegrationEnabled(true);
      vessel.setConservativeTransientEnergyTolerance(1.0e-9);

      compressor = new Compressor(prefix + "compressor", vessel.getGasOutStream());
      compressor.setOutletPressure(70.0);
      compressor.setIsentropicEfficiency(0.78);
      cooler = new Cooler(prefix + "cooler", compressor.getOutletStream());
      cooler.setOutTemperature(313.15);
      pipe = new AdiabaticPipe(prefix + "export", cooler.getOutletStream());
      pipe.setLength(5000.0);
      pipe.setDiameter(0.2);
      pipe.setPipeWallRoughness(1.0e-5);
      pump = new Pump(prefix + "pump", vessel.getLiquidOutStream());
      pump.setOutletPressure(60.0);
      pump.setIsentropicEfficiency(0.75);
      split = new Splitter(prefix + "split", pump.getOutletStream());
      split.setSplitFactors(new double[] {0.9, 0.1});
      ThrottlingValve valve = new ThrottlingValve(prefix + "letdown", split.getSplitStream(1));
      valve.setOutletPressure(35.0);
      Recycle recycle = new Recycle(prefix + "return loop");
      recycle.addStream(valve.getOutletStream());
      recycle.setOutletStream(back);
      recycle.setPreserveTransientInletState(true);
      recycle.setTolerance(1.0e-7);

      process.add(feed);
      // The vessel supplies start-of-step withdrawals. Return their recycle before integrating the vessel once.
      process.add(compressor);
      process.add(cooler);
      process.add(pipe);
      process.add(pump);
      process.add(split);
      process.add(valve);
      process.add(recycle);
      process.add(mixer);
      process.add(vessel);

      PressureTransmitter pt = new PressureTransmitter(prefix + "PT", pipe.getOutletStream());
      pt.setUnit("bara");
      pt.setMinimumValue(0.0);
      pt.setMaximumValue(100.0);
      process.add(pt);
      controller = new ControllerDeviceBaseClass(prefix + "PIC");
      controller.setTransmitter(pt);
      controller.setControllerSetPoint(69.5);
      controller.setControllerParameters(0.4, 10.0, 0.0);
      controller.setReverseActing(true);
      controller.setOutputLimits(0.0, 100.0);
      process.add(controller);
    }

    /**
     * Computes the kinetic energy flux at the constant 0.2 m pipe bore.
     *
     * @param stream pipe boundary
     * @return kinetic power in watts
     */
    private double kineticPower(StreamInterface stream) {
      double velocity = stream.getFlowRate("m3/sec") / (Math.PI * 0.01);
      return 0.5 * stream.getFlowRate("kg/sec") * velocity * velocity;
    }

    /**
     * Compares storage changes to external fluxes only. Recycle is internal to the control volume.
     *
     * @param dt physical interval in seconds
     * @param check skip the initial second while converting steady flows to inventories
     */
    void audit(double dt, boolean check) {
      StreamInterface gas = pipe.getOutletStream();
      StreamInterface oil = split.getSplitStream(0);
      double mass = vessel.getThermoSystem().getMass("kg");
      double energy = vessel.getThermoSystem().getInternalEnergy();
      double work = compressor.getPower() + pump.getPower();
      double level = vessel.getLiquidLevel();
      assertTrue(level >= 0.0 && level <= 1.0);
      assertTrue(work > 0.0 && cooler.getDuty() < 0.0);
      if (check) {
        double inlet = feed.getFlowRate("kg/sec");
        double rate = inlet - gas.getFlowRate("kg/sec") - oil.getFlowRate("kg/sec");
        // #6765 limits scale with interval throughput and shaft work, not total vessel holdup.
        assertEquals(dt * rate, mass - previousMass, 1.0e-5 * dt * inlet);
        double pipeKinetic = kineticPower(cooler.getOutletStream()) - kineticPower(gas);
        double net = feed.getThermoSystem().getEnthalpy() + work + cooler.getDuty() + pipeKinetic
            - gas.getThermoSystem().getEnthalpy() - oil.getThermoSystem().getEnthalpy();
        assertEquals(dt * net, energy - previousEnergy, 1.0e-4 * dt * work);
      }
      for (int k = 0; k < previousMoles.length; k++) {
        double moles = vessel.getThermoSystem().getComponent(k).getNumberOfmoles();
        if (check) {
          String name = feed.getThermoSystem().getComponent(k).getName();
          double supplied = feed.getThermoSystem().getComponent(k).getNumberOfmoles();
          double exported = gas.getThermoSystem().getComponent(name).getNumberOfmoles()
              + oil.getThermoSystem().getComponent(name).getNumberOfmoles();
          assertEquals(dt * (supplied - exported), moles - previousMoles[k], 1.0e-5 * dt * supplied, name);
        }
        previousMoles[k] = moles;
      }
      previousMass = mass;
      previousEnergy = energy;
    }
  }
}
