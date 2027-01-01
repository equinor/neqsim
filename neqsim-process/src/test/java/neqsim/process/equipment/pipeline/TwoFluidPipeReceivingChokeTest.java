package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.apache.commons.lang3.SerializationUtils;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.SeparatorTransientEnergyBalanceReport;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.CheckValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Topside choke between a severe-slugging S-riser and a controlled separator. Pipe and choke must share one flow and
 * one pressure. All data are invented (EvenSol/NeqSim-Colab#1120).
 *
 * @author NeqSim
 * @version 1.0
 */
class TwoFluidPipeReceivingChokeTest {
  private static final double GAS_SPACE_M3 = 0.0784;
  private static final double CHOKE_KV = 23.93468761;

  /** Riser, choke, separator and product valves, with the sums that a balance over the plant boundary needs. */
  private static final class Rig {
    private final Stream feed;
    private final TwoFluidPipe pipe;
    private final ThrottlingValve choke;
    private final Separator separator;
    private final ThrottlingValve gasValve;
    private final ThrottlingValve liquidValve;
    private final double startMassKg;
    private double seconds;
    private double exportKg;
    private double returnedKg;
    private double largestErrorKg;
    private double lowestInletBara = Double.POSITIVE_INFINITY;
    private double highestInletBara;

    /**
     * Builds and initializes the rig.
     *
     * @param flowCoefficient Kv of the choke in m3/h
     * @param opening choke opening in percent
     * @param connected true to connect pipe, choke and separator
     */
    Rig(double flowCoefficient, double opening, boolean connected) {
      feed = feed();
      var riser = new RiserConfiguration(RiserConfiguration.RiserType.LAZY_S).setWaterDepth(12.6).setArchDepth(6.2)
          .setArchRadius(0.5).setSagDepth(7.9).setInnerDiameter(0.0762);
      pipe = riser.createTwoFluidPipe("S-riser", feed, 19.81, -3.0, 1.0, 1.0);
      pipe.setRoughness(1.5e-6);
      pipe.setOutletPressure(1.5, "bara");
      pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
      pipe.configureSevereSlugging(GAS_SPACE_M3);
      pipe.run();
      choke = new ThrottlingValve("choke", pipe.getOutletStream());
      choke.setOutletPressure(1.2, "bara");
      choke.setKv(flowCoefficient);
      choke.setPercentValveOpening(opening);
      choke.run();
      separator = new Separator("receiver", choke.getOutletStream());
      separator.setInternalDiameter(0.5);
      separator.setSeparatorLength(3.0);
      separator.setLiquidLevel(0.5);
      separator.run();
      gasValve = valve("gas valve", separator.getGasOutStream(), 8.333);
      liquidValve = valve("liquid valve", separator.getLiquidOutStream(), 20.0);
      addControllers();
      choke.setCalculateSteadyState(false);
      separator.setCalculateSteadyState(false);
      gasValve.setCalculateSteadyState(false);
      liquidValve.setCalculateSteadyState(false);
      separator.setConservativeTransientEnergyIntegrationEnabled(true);
      separator.setTransientEnergyBalanceTrackingEnabled(true);
      separator.initializeTransientCalculation();
      if (connected) {
        pipe.connectReceivingSeparator(choke, separator);
      }
      startMassKg = plantMassKg();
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
    private static ThrottlingValve valve(String name, StreamInterface inlet, double opening) {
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
     * Advances all units in flow order and keeps the balance over the plant boundary.
     *
     * @param duration simulated time in s
     * @param dt step in s
     */
    void advance(double duration, double dt) {
      int steps = (int) Math.round(duration / dt);
      for (int step = 0; step < steps; step++) {
        UUID id = UUID.randomUUID();
        pipe.runTransient(dt, id);
        returnedKg += pipe.getReturnGasRate() * dt;
        choke.runTransient(dt, id);
        exportKg += dt * (separator.getGasOutStream().getFlowRate("kg/sec")
            + separator.getLiquidOutStream().getFlowRate("kg/sec"));
        separator.runTransient(dt, id);
        gasValve.runTransient(dt, id);
        liquidValve.runTransient(dt, id);
        seconds += dt;
        largestErrorKg = Math.max(largestErrorKg, Math.abs(massErrorKg()));
        lowestInletBara = Math.min(lowestInletBara, pipe.getInletPressure());
        highestInletBara = Math.max(highestInletBara, pipe.getInletPressure());
      }
    }

    /** Forgets the pressure range, so that the next calls give the range after a warm-up. */
    void resetPressureRange() {
      lowestInletBara = Double.POSITIVE_INFINITY;
      highestInletBara = 0.0;
    }

    /** @return mass in the gas space, riser and separator in kg */
    private double plantMassKg() {
      var vessel = separator.getThermoSystem();
      return pipe.getTotalMassInventory() + GAS_SPACE_M3 * pipe.getSectionSnapshots()[0].getGasDensity()
          + vessel.getTotalNumberOfMoles() * vessel.getMolarMass();
    }

    /** @return mass that appeared without crossing the plant boundary in kg */
    double massErrorKg() {
      return plantMassKg() + exportKg - startMassKg - feed.getFlowRate("kg/sec") * seconds;
    }

    /** @return all units in flow order in a process system */
    ProcessSystem process() {
      var process = new ProcessSystem();
      process.add(feed);
      process.add(pipe);
      process.add(choke);
      process.add(separator);
      process.add(gasValve);
      process.add(liquidValve);
      return process;
    }
  }

  /** Without the connection a third of the feed disappears between pipe and choke. With it, nothing does. */
  @Test
  void connectionClosesTheMassBalanceWhenTheOpeningChanges() {
    Rig plain = new Rig(CHOKE_KV, 50.0, false);
    plain.advance(100.0, 0.5);
    assertTrue(plain.massErrorKg() < -20.0,
        "the unconnected case must lose mass, but the error is " + plain.massErrorKg() + " kg");

    for (double dt : new double[] {0.5, 0.25}) {
      Rig rig = new Rig(CHOKE_KV, 50.0, true);
      double feedKg = 150.0 * rig.feed.getFlowRate("kg/sec");
      for (double opening : new double[] {50.0, 35.0, 50.0}) {
        rig.choke.setPercentValveOpening(opening);
        rig.advance(50.0, dt);
      }
      assertTrue(rig.largestErrorKg < 1.0e-9 * feedKg, "mass error " + rig.largestErrorKg);
      assertEquals(SeparatorTransientEnergyBalanceReport.EnergyVerdict.PASS,
          rig.separator.assessTransientEnergyBalance(1.0e-5));
      assertEquals(150.0, rig.choke.getTime(), 1.0e-9);
    }
  }

  /** The lost mass of an unconnected choke is reported once, and a connected one gives no warning. */
  @Test
  void unconnectedChokeGivesOneWarning() {
    List<String> messages = new ArrayList<>();
    AbstractAppender appender = new AbstractAppender("plant-mass", null, null, true, Property.EMPTY_ARRAY) {
      @Override
      public void append(LogEvent event) {
        messages.add(event.getMessage().getFormattedMessage());
      }
    };
    appender.start();
    Logger logger = (Logger) LogManager.getLogger(TwoFluidPipe.class.getName() + ".plantMass");
    Level level = logger.getLevel();
    logger.addAppender(appender);
    logger.setLevel(Level.WARN);
    try {
      new Rig(CHOKE_KV, 50.0, true).advance(2.0, 0.5);
      assertTrue(messages.isEmpty(), messages.toString());
      new Rig(CHOKE_KV, 50.0, false).advance(2.0, 0.5);
    } finally {
      logger.removeAppender(appender);
      logger.setLevel(level);
    }
    assertEquals(1, messages.size());
    assertTrue(messages.get(0).contains("connectReceivingSeparator(choke, separator)"), messages.get(0));
  }

  /**
   * NeqSim logging is off by default, so the warning needs its own entry in the shipped configuration.
   *
   * @throws IOException if the configuration cannot be read
   */
  @Test
  void warningIsEnabledInShippedConfiguration() throws IOException {
    Properties configuration = new Properties();
    try (InputStream stream = TwoFluidPipe.class.getResourceAsStream("/log4j2.properties")) {
      configuration.load(stream);
    }
    assertEquals(TwoFluidPipe.class.getName() + ".plantMass", configuration.getProperty("logger.pipeplantmass.name"));
    assertEquals("WARN", configuration.getProperty("logger.pipeplantmass.level"));
  }

  /** The choke passes the flow of the pipe with each component and with its enthalpy, and does not change its inlet. */
  @Test
  void chokePassesTheFlowOfThePipe() {
    Rig rig = new Rig(CHOKE_KV, 50.0, true);
    for (int step = 0; step < 20; step++) {
      rig.advance(0.5, 0.5);
      UUID id = UUID.randomUUID();
      rig.pipe.runTransient(0.5, id);
      SystemInterface before = rig.pipe.getOutletStream().getFluid().clone();
      rig.choke.runTransient(0.5, id);
      SystemInterface after = rig.choke.getOutletStream().getFluid();
      assertEquals(rig.pipe.getLastMassBalanceReport().getOutletMassKg(Phase.TOTAL),
          0.5 * rig.choke.getOutletStream().getFlowRate("kg/sec"), 1.0e-10);
      for (int i = 0; i < before.getNumberOfComponents(); i++) {
        assertEquals(before.getComponent(i).getNumberOfmoles(), after.getComponent(i).getNumberOfmoles(), 1.0e-10);
      }
      before.init(2);
      assertEquals(before.getEnthalpy(), after.getEnthalpy(), 1.0e-3 * before.getFlowRate("kg/sec"));
      assertEquals(rig.separator.getPressure(), after.getPressure(), 1.0e-9);
      assertTrue(rig.pipe.getOutletPressure("bara") > after.getPressure());
    }
  }

  /**
   * The riser feels the opening. A smaller opening gives a higher pressure, and a large one lets the cycles return.
   * This is a check of the coupling on 1 m cells. On 0.25 m cells the flow still cycles at 50 %.
   */
  @Test
  void openingControlsThePressureAndTheSluggingOfTheRiser() {
    Rig half = new Rig(CHOKE_KV, 50.0, true);
    Rig smaller = new Rig(CHOKE_KV, 50.0, true);
    half.advance(50.0, 0.5);
    smaller.advance(50.0, 0.5);
    assertEquals(half.pipe.getInletPressure(), smaller.pipe.getInletPressure(), 1.0e-12);
    smaller.choke.setPercentValveOpening(35.0);
    half.resetPressureRange();
    half.advance(100.0, 0.5);
    smaller.advance(100.0, 0.5);
    assertTrue(smaller.pipe.getInletPressure() > half.pipe.getInletPressure() + 0.2);
    assertTrue(smaller.pipe.getOutletPressure("bara") > half.pipe.getOutletPressure("bara") + 0.2);

    Rig open = new Rig(300.0, 100.0, true);
    open.advance(50.0, 0.5);
    open.resetPressureRange();
    open.advance(100.0, 0.5);
    double openSwing = open.highestInletBara - open.lowestInletBara;
    double halfSwing = half.highestInletBara - half.lowestInletBara;
    assertTrue(openSwing > 0.3 && halfSwing < 0.1, "swings " + openSwing + " and " + halfSwing + " bar");
  }

  /** Gas can return from the separator through an open choke, and the separator gives the same mass. */
  @Test
  void separatorSuppliesGasThatReturnsThroughTheChoke() {
    Rig rig = new Rig(300.0, 100.0, true);
    rig.advance(150.0, 0.5);
    assertTrue(rig.returnedKg > 0.005, "returned gas " + rig.returnedKg);
    assertEquals(rig.returnedKg, rig.separator.getReturnGasLedger().getMassKg(), 1.0e-12);
    assertTrue(rig.largestErrorKg < 1.0e-9 * 150.0 * rig.feed.getFlowRate("kg/sec"));
  }

  /** A closed choke stops all flow while the riser fills, and flow comes back after it opens. */
  @Test
  void chokeCanCloseAndOpenAgain() {
    Rig rig = new Rig(CHOKE_KV, 50.0, true);
    rig.advance(20.0, 0.5);
    double pressure = rig.pipe.getOutletPressure("bara");
    rig.choke.setPercentValveOpening(0.0);
    rig.advance(0.5, 0.5);
    double pipeMass = rig.pipe.getTotalMassInventory();
    for (int step = 0; step < 30; step++) {
      rig.advance(0.5, 0.5);
      assertEquals(0.0, rig.pipe.getLastMassBalanceReport().getOutletMassKg(Phase.TOTAL));
      assertEquals(0.0, rig.pipe.getReturnGasRate());
    }
    assertTrue(rig.pipe.getTotalMassInventory() > pipeMass + 10.0);
    assertTrue(rig.pipe.getOutletPressure("bara") > pressure);
    rig.choke.setPercentValveOpening(50.0);
    rig.advance(30.0, 0.5);
    assertTrue(rig.choke.getOutletStream().getFlowRate("kg/sec") > 0.1);
    assertTrue(rig.largestErrorKg < 1.0e-9 * rig.seconds * rig.feed.getFlowRate("kg/sec"));
  }

  /** Automatic substeps of a process system keep the balance, also for a stored copy. */
  @Test
  void processSystemAndItsCopyKeepTheConnection() {
    ProcessSystem process = new Rig(CHOKE_KV, 50.0, true).process();
    for (ProcessSystem system : new ProcessSystem[] {process, SerializationUtils.clone(process)}) {
      var pipe = (TwoFluidPipe) system.getUnit("S-riser");
      var separator = (Separator) system.getUnit("receiver");
      var choke = (ThrottlingValve) system.getUnit("choke");
      assertSame(pipe, separator.getReturnGasSource());
      system.setTimeStep(0.5);
      for (int step = 0; step < 20; step++) {
        system.runTransient();
        assertEquals(pipe.getOutletStream().getFlowRate("kg/sec"), choke.getOutletStream().getFlowRate("kg/sec"),
            1.0e-10);
      }
      assertEquals(0.0, separator.getTransientMassBalanceError(), 1.0e-9);
      assertEquals(10.0, pipe.getSimulationTime(), 1.0e-9);
    }
  }

  /** A pipe that works on a private copy of itself gives the same result. */
  @Test
  void transactionalPipeGivesTheSameResult() {
    Rig ordinary = new Rig(CHOKE_KV, 50.0, true);
    Rig transactional = new Rig(CHOKE_KV, 50.0, true);
    transactional.pipe.setTransactionalTransientEnabled(true);
    ordinary.advance(5.0, 0.5);
    transactional.advance(5.0, 0.5);
    assertArrayEquals(ordinary.pipe.getPressureProfile(), transactional.pipe.getPressureProfile(), 1.0e-6);
    assertEquals(ordinary.pipe.getOutletPressure("bara"), transactional.pipe.getOutletPressure("bara"), 1.0e-9);
    assertTrue(transactional.largestErrorKg < 1.0e-9);
  }

  /** For one phase, the pressure drop is that of the native valve, with and without the limit for critical gas flow. */
  @Test
  void pressureDropAgreesWithTheValveForOnePhase() {
    for (String component : new String[] {"nitrogen", "water"}) {
      boolean gas = component.equals("nitrogen");
      for (boolean limited : new boolean[] {false, true}) {
        for (double downstream : new double[] {9.5, 8.0, 4.0}) {
          var fluid = new SystemSrkEos(298.15, 10.0);
          fluid.addComponent(component, 1.0);
          fluid.setMixingRule("classic");
          var inlet = new Stream("inlet", fluid);
          inlet.run();
          var valve = new ThrottlingValve("valve", inlet);
          valve.setOutletPressure(downstream);
          valve.setKv(20.0);
          valve.setPercentValveOpening(40.0);
          valve.setAllowChoked(limited);
          valve.run();
          double massRate = valve.calculateMolarFlow() * inlet.getFluid().getMolarMass();
          double volumeRate = massRate / inlet.getFluid().getDensity("kg/m3");
          double criticalRatio = valve.getMechanicalDesign().getValveSizingMethod().getxT()
              * inlet.getFluid().getGamma2() / 1.4;
          var law = new OutletChoke(downstream * 1.0e5, OutletChoke.conductanceOf(valve.getKvAtPresentOpening()),
              criticalRatio, limited);
          double available = law.conductance() * (10.0 - downstream) * 1.0e5;
          double imbalance = law.imbalance(10.0e5, massRate, gas ? volumeRate : 0.0, gas ? 0.0 : volumeRate);
          assertEquals(0.0, imbalance / available, 0.005, component + " to " + downstream + " bara, " + limited);
        }
      }
    }
  }

  /** The pressure drop changes sign with the flow, and a closed choke has no conductance. */
  @Test
  void pressureDropLawIsSymmetricAndKnowsAClosedChoke() {
    var law = new OutletChoke(2.0e5, OutletChoke.conductanceOf(10.0), 0.137, false);
    assertEquals(0.0, law.imbalance(2.0e5, 0.0, 0.0, 0.0));
    assertTrue(law.imbalance(2.1e5, 0.0, 0.0, 0.0) > 0.0);
    assertTrue(law.imbalance(1.9e5, 0.0, 0.0, 0.0) < 0.0);
    assertTrue(law.imbalance(2.0e5, 0.1, 0.01, 0.0) < 0.0);
    assertTrue(law.imbalance(2.0e5, 0.1, -0.01, 0.0) > 0.0);
    assertFalse(law.isClosed());
    assertTrue(new OutletChoke(2.0e5, OutletChoke.conductanceOf(0.0), 0.137, false).isClosed());
  }

  /** Connections and valves that the pipe cannot represent stop with a message. */
  @Test
  void wrongConnectionsAreRejected() {
    Rig rig = new Rig(CHOKE_KV, 50.0, false);
    TwoFluidPipe pipe = rig.pipe;
    assertThrows(IllegalArgumentException.class, () -> pipe.connectReceivingSeparator(rig.separator));
    assertThrows(IllegalArgumentException.class, () -> pipe.connectReceivingSeparator(null, rig.separator));
    assertThrows(IllegalArgumentException.class, () -> pipe.connectReceivingSeparator(rig.choke, null));
    assertThrows(IllegalArgumentException.class, () -> pipe.connectReceivingSeparator(rig.gasValve, rig.separator));

    var other = new ThrottlingValve("other", rig.feed);
    var otherSeparator = new Separator("other separator", other.getOutletStream());
    assertThrows(IllegalArgumentException.class, () -> pipe.connectReceivingSeparator(other, otherSeparator));

    var check = new CheckValve("check", pipe.getOutletStream());
    var checkSeparator = new Separator("check separator", check.getOutletStream());
    assertThrows(IllegalArgumentException.class, () -> pipe.connectReceivingSeparator(check, checkSeparator));

    var unsized = new ThrottlingValve("unsized", pipe.getOutletStream());
    var unsizedSeparator = new Separator("unsized separator", unsized.getOutletStream());
    assertThrows(IllegalArgumentException.class, () -> pipe.connectReceivingSeparator(unsized, unsizedSeparator));

    rig.choke.setIsCalcOutPressure(true);
    assertThrows(IllegalArgumentException.class, () -> pipe.connectReceivingSeparator(rig.choke, rig.separator));
    rig.choke.setIsCalcOutPressure(false);
    rig.choke.getMechanicalDesign().setValveSizingStandard("Sachdeva");
    assertThrows(IllegalArgumentException.class, () -> pipe.connectReceivingSeparator(rig.choke, rig.separator));
    assertFalse(rig.choke.isFlowGivenByInlet());
    assertNull(rig.separator.getReturnGasSource());
  }

  /** A choke in steady state is refused in a step, and a removed connection gives the normal valve back. */
  @Test
  void stateOfTheChokeIsCheckedInEachStep() {
    Rig rig = new Rig(CHOKE_KV, 50.0, true);
    rig.advance(1.0, 0.5);
    rig.choke.setCalculateSteadyState(true);
    assertThrows(IllegalStateException.class, () -> rig.pipe.runTransient(0.5, UUID.randomUUID()));
    rig.choke.setCalculateSteadyState(false);
    rig.choke.setFlowGivenByInlet(false);
    assertThrows(IllegalStateException.class, () -> rig.pipe.runTransient(0.5, UUID.randomUUID()));
    assertEquals(1.0, rig.pipe.getSimulationTime(), 1.0e-12);

    rig.pipe.connectReceivingSeparator(rig.choke, rig.separator);
    rig.advance(1.0, 0.5);
    rig.pipe.connectReceivingSeparator(null);
    assertFalse(rig.choke.isFlowGivenByInlet());
    assertNull(rig.separator.getReturnGasSource());
    double pressure = rig.pipe.getOutletPressure("bara");
    rig.pipe.runTransient(0.5, UUID.randomUUID());
    assertEquals(pressure, rig.pipe.getOutletPressure("bara"), 1.0e-12);
  }

  /** The example in TWOFLUIDPIPE_MODEL.md. */
  @Test
  void documentedExampleRuns() {
    TwoFluidPipe pipe = new Rig(CHOKE_KV, 50.0, false).pipe;
    ThrottlingValve choke = new ThrottlingValve("topside choke", pipe.getOutletStream());
    choke.setOutletPressure(1.2, "bara");
    choke.setKv(23.9);
    choke.setPercentValveOpening(50.0);
    choke.run();
    Separator separator = new Separator("receiver", choke.getOutletStream());
    separator.run();
    choke.setCalculateSteadyState(false);
    separator.setCalculateSteadyState(false);
    pipe.connectReceivingSeparator(choke, separator);
    for (int step = 0; step < 200; step++) {
      if (step == 100) {
        choke.setPercentValveOpening(35.0);
      }
      java.util.UUID id = java.util.UUID.randomUUID();
      pipe.runTransient(0.5, id);
      choke.runTransient(0.5, id);
      separator.runTransient(0.5, id);
    }
    double pressureBeforeChokeBara = pipe.getOutletPressure("bara");
    assertTrue(pressureBeforeChokeBara > separator.getPressure());
  }
}
