package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.dynamics.AdaptiveTransientOptions;
import neqsim.process.dynamics.AdaptiveTransientResult;
import neqsim.process.dynamics.EventScheduler;
import neqsim.process.dynamics.TransientErrorStateBinding;
import neqsim.process.dynamics.TransientErrorStateVariable;
import neqsim.process.dynamics.TransientStateParticipant;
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

  /** A pressure pulse must survive rejected trials exactly once in both process areas. */
  @Test
  @Tag("slow")
  void adaptivePressurePulseMatchesFreshHalfSteps() {
    verifyRetry(2, false);
  }

  /** Exercise the same adaptive decision with all eight independent trains on one coordinated clock. */
  @Test
  @Tag("benchmark")
  void eightTrainAdaptiveRetry() {
    verifyRetry(8, false);
  }

  /** Repeat the pressure event with distributed storage, closed delivery and a subsequent restart. */
  @Test
  @Tag("benchmark")
  void eightTrainLinePackRetry() {
    verifyRetry(8, true);
  }

  /**
   * Compares an adaptive multi-area step against two independently audited steps in a single area. The controller
   * remains sampled in both plants. Hold the pressure target during the trial to isolate time integration error.
   *
   * @param count number of independently owned train areas
   * @param withDelivery whether to include the four-section delivery line on each train
   */
  private void verifyRetry(int count, boolean withDelivery) {
    ExportAudit[] exports = new ExportAudit[count];
    ProcessModel model = new ProcessModel();
    ProcessSystem[] areas = new ProcessSystem[count];
    Train[] trains = new Train[count];
    List<TransientErrorStateBinding> bindings = new ArrayList<>();
    EventScheduler scheduler = new EventScheduler();
    for (int i = 0; i < count; i++) {
      ProcessSystem area = new ProcessSystem("area" + i);
      areas[i] = area;
      area.setAutomaticInitialStateSnapshotEnabled(false);
      Train train = new Train(area, "train" + i + "-");
      trains[i] = train;
      model.add("area" + i, area);
      area.run();
      assertTrue(area.solved());
      train.vessel.setCalculateSteadyState(false);
      if (withDelivery) {
        exports[i] = new ExportAudit(train, area, "line" + i);
        CompositionalLinePackPipe line = exports[i].line;
        bindings.add(train.signal(line, "bara", 0.001, () -> line.getOutletStream().getPressure()));
        scheduler.scheduleTransactionalEvent(1.0, "stop delivery " + i, () -> line.setOutletMassFlowRate(0.0),
            line.getTransientStateIdentity());
      }
      area.runTransient(1.0, UUID.randomUUID());
      train.feed.setFlowRate(10.5, "kg/sec");
      train.bind(bindings);
      // Increment the live target so a command leaked from a rejected trial produces an observable extra 2 bar.
      scheduler.scheduleTransactionalEvent(1.0, "raise pressure " + i,
          () -> train.compressor.setOutletPressure(train.compressor.getRequestedOutletPressure("bara") + 2.0),
          train.compressor.getTransientStateIdentity());
    }
    model.setEventScheduler(scheduler);
    model.getTransientTransactionCoverage().assertComplete();
    AdaptiveTransientOptions options = new AdaptiveTransientOptions(0.001, 2.0, 12, 1, bindings);
    AdaptiveTransientResult result = model.runTransientAdaptive(2.0, UUID.randomUUID(), options);
    double dt = result.getAcceptedStepSeconds();
    assertTrue(result.getRejectedAttempts() > 0);
    assertTrue(result.getNormalizedError() <= 1.0);
    assertTrue(dt >= 0.001 && dt < 2.0);
    assertEquals(withDelivery ? 2 * count : count, scheduler.getFiredEvents().size());

    ProcessSystem serial = new ProcessSystem("reference");
    serial.setAutomaticInitialStateSnapshotEnabled(false);
    Train reference = new Train(serial, "reference-");
    serial.run();
    reference.vessel.setCalculateSteadyState(false);
    ExportAudit delivery = withDelivery ? new ExportAudit(reference, serial, "reference-line") : null;
    serial.runTransient(1.0, UUID.randomUUID());
    if (delivery == null) {
      reference.audit(1.0, false);
    } else {
      delivery.check(0.0, 1.0, false);
      delivery.line.setOutletMassFlowRate(0.0);
    }
    reference.feed.setFlowRate(10.5, "kg/sec");
    reference.compressor.setOutletPressure(72.0);
    for (int i = 0; i < 2; i++) {
      serial.runTransient(dt / 2.0, UUID.randomUUID());
      if (delivery == null) {
        reference.audit(dt / 2.0, true);
      } else {
        delivery.check(1.0 + i * dt / 2.0, dt / 2.0, true);
      }
    }
    for (int i = 0; i < count; i++) {
      Train train = trains[i];
      assertEquals(1.0 + dt, areas[i].getTime(), 1.0e-12);
      assertEquals(serial.getTime(), train.compressor.getTime(), 1.0e-12);
      assertEquals(serial.getTime(), train.pump.getTime(), 1.0e-12);
      assertEquals(serial.getTime(), train.pipe.getTime(), 1.0e-12);
      assertEquals(72.0, train.compressor.getRequestedOutletPressure("bara"), 1.0e-9);
      assertEquals(reference.compressor.getPower(), train.compressor.getPower(), 1.0e-4);
      assertEquals(reference.cooler.getDuty(), train.cooler.getDuty(), 1.0e-4);
      assertEquals(reference.pipe.getOutletPressure(), train.pipe.getOutletPressure(), 1.0e-7);
      assertEquals(reference.controller.getResponse(), train.controller.getResponse(), 1.0e-7);
      assertEquals(reference.vessel.getLiquidLevel(), train.vessel.getLiquidLevel(), 1.0e-9);
      assertEquals(reference.previousMass, train.vessel.getThermoSystem().getMass("kg"), 1.0e-7);
      assertEquals(reference.previousEnergy, train.vessel.getThermoSystem().getInternalEnergy(), 1.0e-3);
      assertEquals(reference.recycle.getOutletStream().getFlowRate("kg/sec"),
          train.recycle.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
      if (delivery != null) {
        compareDelivery(delivery.line, exports[i].line);
      }
    }
    if (delivery != null) {
      // A leaked closed boundary or stale momentum may first become observable when delivery resumes.
      delivery.line.setOutletMassFlowRate(delivery.demand);
      serial.runTransient(0.5, UUID.randomUUID());
      delivery.check(1.0 + dt, 0.5, false);
      for (ExportAudit export : exports) {
        export.line.setOutletMassFlowRate(export.demand);
      }
      model.runTransient(0.5, UUID.randomUUID());
      assertEquals(2 * count, scheduler.getFiredEvents().size());
      for (int i = 0; i < count; i++) {
        assertEquals(serial.getTime(), areas[i].getTime(), 1.0e-12);
        compareDelivery(delivery.line, exports[i].line);
      }
    }
  }

  /**
   * Compare spatial fields as well as integrated transfers so compensating cell errors cannot cancel.
   *
   * @param reference independently advanced serial line
   * @param actual line in a coordinated area
   */
  private void compareDelivery(CompositionalLinePackPipe reference, CompositionalLinePackPipe actual) {
    assertEquals(reference.getSimulationTime(), actual.getSimulationTime(), 1.0e-12);
    assertEquals(reference.getOutletMassFlowRate(), actual.getOutletMassFlowRate(), 1.0e-9);
    assertEquals(reference.getFlashCount(), actual.getFlashCount());
    assertArrayEquals(reference.getPressureProfile(), actual.getPressureProfile(), 1.0e-7);
    assertArrayEquals(reference.getTemperatureProfile(), actual.getTemperatureProfile(), 1.0e-7);
    for (int i = 0; i < reference.getNumberOfSections(); i++) {
      assertArrayEquals(reference.getSectionComposition(i), actual.getSectionComposition(i), 1.0e-10);
    }
    BalanceSnapshot expected = reference.getBalanceSnapshot();
    BalanceSnapshot observed = actual.getBalanceSnapshot();
    assertEquals(expected.storedMassKg(), observed.storedMassKg(), 1.0e-7);
    assertEquals(expected.storedEnergyJ(), observed.storedEnergyJ(), 1.0e-3);
    assertEquals(expected.heatJ(), observed.heatJ(), 1.0e-3);
    assertEquals(expected.inletEnergyJ(), observed.inletEnergyJ(), 1.0e-3);
    assertEquals(expected.outletEnergyJ(), observed.outletEnergyJ(), 1.0e-3);
    for (String name : expected.components().keySet()) {
      ComponentBalance a = expected.components().get(name);
      ComponentBalance b = observed.components().get(name);
      assertEquals(a.storedKg(), b.storedKg(), 1.0e-8);
      assertEquals(a.inletKg(), b.inletKg(), 1.0e-8);
      assertEquals(a.outletKg(), b.outletKg(), 1.0e-8);
    }
  }

  /** One train with the separator as its only storage element. */
  private static final class Train {
    private final Mixer mixer;
    private final Recycle recycle;
    private final ThrottlingValve valve;
    private final PressureTransmitter pt;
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
      mixer = new Mixer(prefix + "mixer");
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
      valve = new ThrottlingValve(prefix + "letdown", split.getSplitStream(1));
      valve.setOutletPressure(35.0);
      recycle = new Recycle(prefix + "return loop");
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

      pt = new PressureTransmitter(prefix + "PT", pipe.getOutletStream());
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
     * Monitor the actual boundary, machine and feedback signals. The absolute floors resolve 0.01% of nominal feed, a
     * millibar of pressure, 100 W of duty and a hundredth of a percentage point of controller output.
     *
     * @param bindings numerical observers for all areas
     */
    void bind(List<TransientErrorStateBinding> bindings) {
      bindings.add(signal(feed, "kg/sec", 0.001, () -> feed.getFlowRate("kg/sec")));
      bindings.add(signal(mixer, "kg/sec", 0.001, () -> mixer.getOutletStream().getFlowRate("kg/sec")));
      bindings.add(signal(vessel, "kg", 0.001, () -> vessel.getThermoSystem().getMass("kg")));
      bindings.add(signal(compressor, "W", 100.0, compressor::getPower));
      bindings.add(signal(cooler, "W", 100.0, cooler::getDuty));
      bindings.add(signal(pipe, "bara", 0.001, pipe::getOutletPressure));
      bindings.add(signal(pump, "W", 100.0, pump::getPower));
      bindings.add(signal(split, "kg/sec", 0.001, () -> split.getSplitStream(0).getFlowRate("kg/sec")));
      bindings.add(signal(valve, "bara", 0.001, () -> valve.getOutletStream().getPressure()));
      bindings.add(signal(recycle, "kg/sec", 0.001, () -> recycle.getOutletStream().getFlowRate("kg/sec")));
      bindings.add(signal(pt, "bara", 0.001, () -> pt.getMeasuredValue("bara")));
      bindings.add(signal(controller, "%", 0.01, controller::getResponse));
    }

    /**
     * Observes one scalar per participant. A small relative tolerance keeps the absolute scales dominant.
     *
     * @param owner equipment or instrument owning the signal
     * @param unit engineering unit
     * @param tolerance absolute full-step versus half-step difference
     * @param read instantaneous measured value
     * @return numerical binding for the adaptive solver
     */
    private TransientErrorStateBinding signal(TransientStateParticipant<?> owner, String unit, double tolerance,
        DoubleSupplier read) {
      return new TransientErrorStateBinding(owner,
          () -> List.of(new TransientErrorStateVariable(owner.getTransientStateIdentity(), owner.getName(), unit,
              read.getAsDouble(), tolerance, 1.0e-9)));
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
