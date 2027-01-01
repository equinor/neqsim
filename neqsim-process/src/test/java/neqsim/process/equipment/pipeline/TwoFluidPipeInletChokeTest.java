package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.separator.Separator;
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
 * Choke before a severe-slugging S-riser that ends in a controlled separator. Choke and pipe must share one flow and
 * one pressure. All data are invented (EvenSol/NeqSim-Colab#1118).
 *
 * @author NeqSim
 * @version 1.0
 */
class TwoFluidPipeInletChokeTest {
  private static final double GAS_SPACE_M3 = 0.0784;
  private static final double SOURCE_BARA = 3.5;
  /** Flow coefficient of the issue. The valve alone passes 1.17 kg/s at 50 % opening from 3.5 to 2.3 bara. */
  private static final double CHOKE_KV = 9.814337;

  /** Source, choke, riser, separator and product valves, with the sums that a balance over the plant needs. */
  private static final class Rig {
    private final Stream feed;
    private final ThrottlingValve choke;
    private final TwoFluidPipe pipe;
    private final Separator separator;
    private final ThrottlingValve gasValve;
    private final ThrottlingValve liquidValve;
    private final double gasSpaceM3;
    private final double startMassKg;
    private double feedKg;
    private double exportKg;
    private double largestErrorKg;
    private double largestPressureGapBar;
    private double largestFlowGap;
    private double lowestInletBara = Double.POSITIVE_INFINITY;
    private double highestInletBara;
    private double lowestFeedRate = Double.POSITIVE_INFINITY;
    private double highestFeedRate;

    /**
     * Builds and initializes the plant.
     *
     * @param connected true to connect the choke to the pipe
     * @param gasSpaceM3 gas space at the pipe inlet in m3
     */
    Rig(boolean connected, double gasSpaceM3) {
      this.gasSpaceM3 = gasSpaceM3;
      feed = source();
      choke = new ThrottlingValve("inlet choke", feed);
      choke.setOutletPressure(2.3, "bara");
      choke.setKv(CHOKE_KV);
      choke.setPercentValveOpening(50.0);
      choke.run();
      var riser = new RiserConfiguration(RiserConfiguration.RiserType.LAZY_S).setWaterDepth(12.6).setArchDepth(6.2)
          .setArchRadius(0.5).setSagDepth(7.9).setInnerDiameter(0.0762);
      pipe = riser.createTwoFluidPipe("S-riser", choke.getOutletStream(), 19.81, -3.0, 1.0, 1.0);
      pipe.setRoughness(1.5e-6);
      pipe.setOutletPressure(1.2, "bara");
      pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
      pipe.configureSevereSlugging(gasSpaceM3);
      pipe.run();
      separator = new Separator("receiver", pipe.getOutletStream());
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
      separator.initializeTransientCalculation();
      pipe.connectReceivingSeparator(separator);
      if (connected) {
        pipe.connectInletChoke(choke);
      }
      startMassKg = plantMassKg();
    }

    /**
     * Makes the flashed nitrogen and oil source at constant pressure.
     *
     * @return source stream
     */
    private static Stream source() {
      double area = Math.PI * 0.0762 * 0.0762 / 4.0;
      double gasRate = 0.5 * area * 1.204;
      double oilRate = 0.3 * area * 856.0;
      var fluid = new SystemSrkEos(298.15, SOURCE_BARA);
      fluid.addComponent("nitrogen", gasRate / 0.0280134);
      fluid.addTBPfraction("Oil", oilRate / 0.220, 0.220, 0.856);
      fluid.setMixingRule("classic");
      Stream stream = new Stream("source", fluid);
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

    /** Adds pressure and level control to the separator. */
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
        choke.runTransient(dt, id);
        pipe.runTransient(dt, id);
        exportKg += dt * (separator.getGasOutStream().getFlowRate("kg/sec")
            + separator.getLiquidOutStream().getFlowRate("kg/sec"));
        separator.runTransient(dt, id);
        gasValve.runTransient(dt, id);
        liquidValve.runTransient(dt, id);
        double rate = feed.getFlowRate("kg/sec");
        feedKg += dt * rate;
        largestErrorKg = Math.max(largestErrorKg, Math.abs(plantMassKg() + exportKg - startMassKg - feedKg));
        largestPressureGapBar = Math.max(largestPressureGapBar,
            Math.abs(choke.getOutletStream().getPressure("bara") - pipe.getInletPressure()));
        largestFlowGap = Math.max(largestFlowGap, Math.abs(rate - choke.getOutletStream().getFlowRate("kg/sec")));
        lowestInletBara = Math.min(lowestInletBara, pipe.getInletPressure());
        highestInletBara = Math.max(highestInletBara, pipe.getInletPressure());
        lowestFeedRate = Math.min(lowestFeedRate, rate);
        highestFeedRate = Math.max(highestFeedRate, rate);
      }
    }

    /** Forgets the ranges, so that the next calls give the ranges after a warm-up. */
    void resetRanges() {
      lowestInletBara = Double.POSITIVE_INFINITY;
      highestInletBara = 0.0;
      lowestFeedRate = Double.POSITIVE_INFINITY;
      highestFeedRate = 0.0;
    }

    /** @return mass in the gas space, riser and separator in kg */
    private double plantMassKg() {
      var vessel = separator.getThermoSystem();
      return plantPipeMassKg() + vessel.getTotalNumberOfMoles() * vessel.getMolarMass();
    }

    /** @return mass in the gas space and the riser in kg */
    private double plantPipeMassKg() {
      return pipe.getTotalMassInventory() + gasSpaceM3 * pipe.getSectionSnapshots()[0].getGasDensity();
    }

    /** @return all units in flow order in a process system */
    ProcessSystem process() {
      var process = new ProcessSystem();
      process.add(feed);
      process.add(choke);
      process.add(pipe);
      process.add(separator);
      process.add(gasValve);
      process.add(liquidValve);
      return process;
    }
  }

  /** Without the connection the two pressures differ by half a bar. With it they are one, and no mass is lost. */
  @Test
  void chokeAndPipeShareOneFlowAndOnePressure() {
    Rig plain = new Rig(false, GAS_SPACE_M3);
    plain.advance(50.0, 0.5);
    assertTrue(plain.largestPressureGapBar > 0.3, "gap " + plain.largestPressureGapBar);
    assertEquals(plain.lowestFeedRate, plain.highestFeedRate, 1.0e-9);

    for (double dt : new double[] {0.5, 0.25}) {
      Rig rig = new Rig(true, GAS_SPACE_M3);
      for (double opening : new double[] {50.0, 35.0, 50.0}) {
        rig.choke.setPercentValveOpening(opening);
        rig.advance(50.0, dt);
      }
      assertTrue(rig.largestErrorKg < 1.0e-9 * rig.feedKg, "mass error " + rig.largestErrorKg);
      assertEquals(0.0, rig.largestPressureGapBar, 1.0e-9);
      assertEquals(0.0, rig.largestFlowGap, 1.0e-9);
      assertTrue(rig.highestFeedRate > 1.05 * rig.lowestFeedRate);
      assertEquals(150.0, rig.choke.getTime(), 1.0e-9);
      assertEquals(150.0, rig.pipe.getSimulationTime(), 1.0e-9);
    }
  }

  /** In a very short step, the published flow is the one that the choke law gives at the published pressure. */
  @Test
  void flowFitsThePressureAfterEachStep() {
    Rig rig = new Rig(true, GAS_SPACE_M3);
    rig.advance(20.0, 0.5);
    SystemInterface source = rig.feed.getFluid();
    double gasVolume = source.getPhase("gas").getMass() / source.getPhase("gas").getDensity("kg/m3");
    double liquidVolume = source.getPhase("oil").getMass() / source.getPhase("oil").getDensity("kg/m3");
    double mass = source.getPhase("gas").getMass() + source.getPhase("oil").getMass();
    double criticalRatio = rig.choke.getMechanicalDesign().getValveSizingMethod().getxT()
        * rig.choke.getOutletStream().getFluid().getPhase("gas").getGamma2() / 1.4;
    for (double opening : new double[] {50.0, 20.0, 80.0}) {
      rig.choke.setPercentValveOpening(opening);
      var law = new InletChoke(SOURCE_BARA * 1.0e5, OutletChoke.conductanceOf(rig.choke.getKvAtPresentOpening()),
          criticalRatio, false, gasVolume / mass, liquidVolume / mass, 0.0, 1.0, 0.0);
      for (int step = 0; step < 50; step++) {
        rig.advance(0.01, 0.01);
        double expected = law.massRate((SOURCE_BARA - rig.pipe.getInletPressure()) * 1.0e5);
        assertEquals(expected, rig.feed.getFlowRate("kg/sec"), 2.0e-3 * expected);
      }
    }
  }

  /** The choke keeps each component and the enthalpy, and the composition entering the pipe is that of the source. */
  @Test
  void chokeKeepsComponentsAndEnthalpy() {
    Rig rig = new Rig(true, GAS_SPACE_M3);
    for (int step = 0; step < 40; step++) {
      rig.advance(0.5, 0.5);
      SystemInterface before = rig.feed.getFluid().clone();
      SystemInterface after = rig.choke.getOutletStream().getFluid();
      for (int i = 0; i < before.getNumberOfComponents(); i++) {
        assertEquals(before.getComponent(i).getNumberOfmoles(), after.getComponent(i).getNumberOfmoles(), 1.0e-10);
      }
      before.init(2);
      assertEquals(before.getEnthalpy(), after.getEnthalpy(), 1.0e-3 * before.getFlowRate("kg/sec"));
      assertEquals(SOURCE_BARA, rig.feed.getPressure("bara"), 1.0e-12);
    }
  }

  /** A smaller opening gives less feed, and the feed falls while the riser builds up pressure. */
  @Test
  void feedFollowsOpeningAndRiserPressure() {
    Rig rig = new Rig(true, GAS_SPACE_M3);
    rig.advance(60.0, 0.5);
    rig.resetRanges();
    double previousPressure = rig.pipe.getInletPressure();
    double previousRate = rig.feed.getFlowRate("kg/sec");
    for (int step = 0; step < 80; step++) {
      rig.advance(0.5, 0.5);
      double pressureChange = rig.pipe.getInletPressure() - previousPressure;
      double rateChange = rig.feed.getFlowRate("kg/sec") - previousRate;
      // The rate is the average of a step and the pressure its end value, so only clear changes are compared.
      if (Math.abs(pressureChange) > 0.01) {
        assertTrue(rateChange * pressureChange < 0.0, "step " + step + ": " + pressureChange + ", " + rateChange);
      }
      previousPressure += pressureChange;
      previousRate += rateChange;
    }
    double lowestAtHalf = rig.lowestFeedRate;
    rig.choke.setPercentValveOpening(25.0);
    rig.advance(1.0, 0.5);
    rig.resetRanges();
    rig.advance(20.0, 0.5);
    assertTrue(rig.highestFeedRate < 0.7 * lowestAtHalf);
  }

  /** A closed choke stops the feed while the riser unloads, and the feed comes back when it opens. */
  @Test
  void chokeCanCloseAndOpenAgain() {
    Rig rig = new Rig(true, GAS_SPACE_M3);
    rig.advance(20.0, 0.5);
    rig.choke.setPercentValveOpening(0.0);
    for (int step = 0; step < 40; step++) {
      rig.advance(0.5, 0.5);
      assertEquals(0.0, rig.feed.getFlowRate("kg/sec"));
      assertEquals(0.0, rig.choke.getOutletStream().getFlowRate("kg/sec"));
      assertEquals(rig.pipe.getInletPressure(), rig.choke.getOutletStream().getPressure("bara"), 1.0e-9);
    }
    double before = rig.feedKg;
    rig.choke.setPercentValveOpening(50.0);
    rig.advance(30.0, 0.5);
    assertTrue(rig.feedKg > before + 20.0);
    assertTrue(rig.largestErrorKg < 1.0e-9 * rig.feedKg);
    assertEquals(298.15, rig.feed.getTemperature(), 1.0e-9);
  }

  /** A source with less pressure than the pipe gives no flow, and no flow goes back. */
  @Test
  void pipeWithHigherPressureGivesNoReturnFlow() {
    Rig rig = new Rig(true, GAS_SPACE_M3);
    rig.advance(20.0, 0.5);
    rig.feed.setPressure(1.3, "bara");
    rig.feed.run();
    rig.advance(0.5, 0.5);
    assertEquals(0.0, rig.feed.getFlowRate("kg/sec"));
    assertTrue(rig.pipe.getInletPressure() > 1.3);
    rig.advance(5.0, 0.5);
    assertEquals(0.0, rig.feed.getFlowRate("kg/sec"));
    rig.feed.setPressure(SOURCE_BARA, "bara");
    rig.advance(5.0, 0.5);
    assertTrue(rig.feed.getFlowRate("kg/sec") > 0.5);
    assertTrue(rig.largestErrorKg < 1.0e-9 * rig.feedKg);
  }

  /** A source just above the pipe pressure, where the choke curve is steepest, gives small finite flows. */
  @Test
  void smallPressureDropIsSolved() {
    for (double gasSpace : new double[] {GAS_SPACE_M3, 0.0}) {
      Rig rig = new Rig(true, gasSpace);
      rig.choke.setKv(300.0);
      rig.choke.setPercentValveOpening(100.0);
      rig.feed.setPressure(rig.pipe.getInletPressure() + 1.0e-3, "bara");
      rig.feed.run();
      rig.advance(20.0, 0.5);
      assertTrue(rig.lowestFeedRate >= 0.0 && rig.highestFeedRate < 20.0);
      assertTrue(rig.feedKg > 0.0);
      assertEquals(0, rig.pipe.getLastMassBalanceReport().getRejectedAttempts());
      assertTrue(rig.largestErrorKg < 1.0e-9 * rig.feedKg, "mass error " + rig.largestErrorKg);
    }
  }

  /** A process system with automatic substeps, and a stored copy of it, keep the connection and the balance. */
  @Test
  void processSystemAndItsCopyKeepTheConnection() {
    ProcessSystem process = new Rig(true, GAS_SPACE_M3).process();
    for (ProcessSystem system : new ProcessSystem[] {process, SerializationUtils.clone(process)}) {
      var source = (Stream) system.getUnit("source");
      var choke = (ThrottlingValve) system.getUnit("inlet choke");
      var pipe = (TwoFluidPipe) system.getUnit("S-riser");
      assertTrue(choke.isFlowGivenByOutlet());
      system.setTimeStep(0.5);
      for (int step = 0; step < 20; step++) {
        system.runTransient();
        assertEquals(source.getFlowRate("kg/sec"), choke.getOutletStream().getFlowRate("kg/sec"), 1.0e-10);
        assertEquals(pipe.getInletPressure(), choke.getOutletStream().getPressure("bara"), 1.0e-9);
      }
      assertEquals(10.0, pipe.getSimulationTime(), 1.0e-9);
      assertEquals(10.0, choke.getTime(), 1.0e-9);
      assertTrue(Math.abs(pipe.getProcessStepMassBalanceReport().getResidualKg(Phase.TOTAL)) < 1.0e-9);
    }
  }

  /** A pipe that works on a private copy of itself gives the same flow and pressure. */
  @Test
  void transactionalPipeGivesTheSameResult() {
    Rig ordinary = new Rig(true, GAS_SPACE_M3);
    Rig transactional = new Rig(true, GAS_SPACE_M3);
    transactional.pipe.setTransactionalTransientEnabled(true);
    ordinary.advance(5.0, 0.5);
    transactional.advance(5.0, 0.5);
    assertArrayEquals(ordinary.pipe.getPressureProfile(), transactional.pipe.getPressureProfile(), 1.0e-6);
    assertEquals(ordinary.feedKg, transactional.feedKg, 1.0e-8);
    assertEquals(0.0, transactional.largestPressureGapBar, 1.0e-9);
    assertTrue(transactional.largestErrorKg < 1.0e-9);
  }

  /** Chokes at both ends are solved together. */
  @Test
  void inletAndTopsideChokeWorkTogether() {
    Rig rig = new Rig(true, GAS_SPACE_M3);
    rig.pipe.connectReceivingSeparator(null);
    var topside = new ThrottlingValve("topside choke", rig.pipe.getOutletStream());
    topside.setOutletPressure(1.2, "bara");
    topside.setKv(23.9);
    topside.setPercentValveOpening(50.0);
    topside.run();
    var vessel = new Separator("second receiver", topside.getOutletStream());
    vessel.setInternalDiameter(1.5);
    vessel.setSeparatorLength(4.0);
    vessel.run();
    topside.setCalculateSteadyState(false);
    vessel.setCalculateSteadyState(false);
    vessel.initializeTransientCalculation();
    rig.pipe.connectReceivingSeparator(topside, vessel);
    double stored = rig.plantPipeMassKg();
    double fed = 0.0;
    double passed = 0.0;
    double lowestRate = Double.POSITIVE_INFINITY;
    for (int step = 0; step < 100; step++) {
      UUID id = UUID.randomUUID();
      rig.choke.runTransient(0.5, id);
      rig.pipe.runTransient(0.5, id);
      topside.runTransient(0.5, id);
      fed += 0.5 * rig.feed.getFlowRate("kg/sec");
      passed += 0.5 * topside.getOutletStream().getFlowRate("kg/sec") - 0.5 * rig.pipe.getReturnGasRate();
      lowestRate = Math.min(lowestRate, rig.feed.getFlowRate("kg/sec"));
      assertEquals(rig.pipe.getInletPressure(), rig.choke.getOutletStream().getPressure("bara"), 1.0e-9);
      assertTrue(rig.pipe.getOutletPressure("bara") > 1.2);
    }
    assertTrue(lowestRate > 0.3);
    assertEquals(stored + fed - passed, rig.plantPipeMassKg(), 1.0e-9 * fed);
  }

  /** For one phase, the flow is that of the native valve, with and without the limit for critical gas flow. */
  @Test
  void flowAgreesWithTheValveForOnePhase() {
    for (String component : new String[] {"nitrogen", "water"}) {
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
          double nativeRate = valve.calculateMolarFlow() * inlet.getFluid().getMolarMass();
          double volume = 1.0 / inlet.getFluid().getDensity("kg/m3");
          double criticalRatio = valve.getMechanicalDesign().getValveSizingMethod().getxT()
              * inlet.getFluid().getGamma2() / 1.4;
          boolean gas = component.equals("nitrogen");
          var law = new InletChoke(10.0e5, OutletChoke.conductanceOf(valve.getKvAtPresentOpening()), criticalRatio,
              limited, gas ? volume : 0.0, gas ? 0.0 : volume, gas ? 1.0 : 0.0, 0.0, gas ? 0.0 : 1.0);
          assertEquals(nativeRate, law.massRate((10.0 - downstream) * 1.0e5), 0.005 * nativeRate,
              component + " to " + downstream + " bara, " + limited);
          assertEquals(0.0, law.massRate(-1.0));
          assertFalse(law.isClosed());
        }
      }
    }
  }

  /** Cycle statistics compare the liquid with one feed rate, so they are refused when the choked feed changes. */
  @Test
  void cycleStatisticsAreRefusedForAChangingFeed() {
    Rig rig = new Rig(true, GAS_SPACE_M3);
    rig.advance(20.0, 20.0);
    var error = assertThrows(IllegalStateException.class, () -> rig.pipe.analyzeSevereSlugging(0.0));
    assertTrue(error.getMessage().contains("feed rate"), error.getMessage());
  }

  /** The phases of the pipe are frozen, so another feed composition needs a new initialization. */
  @Test
  void changedFeedCompositionIsRefused() {
    Rig rig = new Rig(true, GAS_SPACE_M3);
    rig.advance(1.0, 0.5);
    rig.feed.getFluid().addComponent("nitrogen", 1.0);
    rig.feed.run();
    var error = assertThrows(IllegalStateException.class, () -> rig.pipe.runTransient(0.5, UUID.randomUUID()));
    assertTrue(error.getMessage().contains("composition before inlet choke"), error.getMessage());
    assertEquals(1.0, rig.pipe.getSimulationTime(), 1.0e-12);
  }

  /** Connections and valves that the pipe cannot represent stop with a message and change nothing. */
  @Test
  void wrongConnectionsAreRejected() {
    Rig rig = new Rig(false, GAS_SPACE_M3);
    TwoFluidPipe pipe = rig.pipe;
    assertThrows(IllegalArgumentException.class, () -> pipe.connectInletChoke(rig.gasValve));

    var check = new CheckValve("check", rig.feed);
    var behindCheck = new TwoFluidPipe("behind check", check.getOutletStream());
    assertThrows(IllegalStateException.class, () -> behindCheck.connectInletChoke(check));
    behindCheck.configureSevereSlugging();
    assertThrows(IllegalArgumentException.class, () -> behindCheck.connectInletChoke(check));

    rig.choke.setIsCalcOutPressure(true);
    assertThrows(IllegalArgumentException.class, () -> pipe.connectInletChoke(rig.choke));
    rig.choke.setIsCalcOutPressure(false);
    rig.choke.setKv(0.0);
    assertThrows(IllegalArgumentException.class, () -> pipe.connectInletChoke(rig.choke));
    rig.choke.setKv(CHOKE_KV);
    rig.choke.setFlowGivenByInlet(true);
    assertThrows(IllegalStateException.class, () -> pipe.connectInletChoke(rig.choke));
    rig.choke.setFlowGivenByInlet(false);
    assertFalse(rig.choke.isFlowGivenByOutlet());
    rig.advance(1.0, 0.5);

    pipe.connectInletChoke(rig.choke);
    assertThrows(IllegalStateException.class, () -> rig.choke.setFlowGivenByInlet(true));
    SystemInterface source = rig.feed.getFluid();
    UUID id = UUID.randomUUID();
    assertThrows(IllegalArgumentException.class, () -> rig.choke.passFlowFromOutlet(source, -1.0, 2.0, id));
    assertThrows(IllegalArgumentException.class, () -> rig.choke.passFlowFromOutlet(source, Double.NaN, 2.0, id));
    assertThrows(IllegalArgumentException.class, () -> rig.choke.passFlowFromOutlet(source, 1.0, 0.0, id));
    assertThrows(IllegalStateException.class, () -> rig.gasValve.passFlowFromOutlet(source, 1.0, 1.0, id));
  }

  /** A choke in steady state is refused in a step, and a removed connection gives the normal valve back. */
  @Test
  void stateOfTheChokeIsCheckedInEachStep() {
    Rig rig = new Rig(true, GAS_SPACE_M3);
    rig.advance(1.0, 0.5);
    rig.choke.setCalculateSteadyState(true);
    assertThrows(IllegalStateException.class, () -> rig.pipe.runTransient(0.5, UUID.randomUUID()));
    rig.choke.setCalculateSteadyState(false);
    assertEquals(1.0, rig.pipe.getSimulationTime(), 1.0e-12);

    rig.pipe.connectInletChoke(null);
    assertFalse(rig.choke.isFlowGivenByOutlet());
    rig.pipe.run();
    rig.advance(1.0, 0.5);
    assertTrue(rig.feed.getFlowRate("kg/sec") > 0.5);
  }

  /** The example in TWOFLUIDPIPE_MODEL.md. */
  @Test
  void documentedExampleRuns() {
    Rig rig = new Rig(false, GAS_SPACE_M3);
    TwoFluidPipe pipe = rig.pipe;
    ThrottlingValve choke = rig.choke;
    choke.setCalculateSteadyState(false);
    pipe.connectInletChoke(choke);
    for (int step = 0; step < 200; step++) {
      if (step == 100) {
        choke.setPercentValveOpening(35.0);
      }
      java.util.UUID id = java.util.UUID.randomUUID();
      choke.runTransient(0.5, id);
      pipe.runTransient(0.5, id);
    }
    double feedRate = choke.getInletStream().getFlowRate("kg/sec");
    double pressureAfterChokeBara = choke.getOutletStream().getPressure("bara");
    assertTrue(feedRate > 0.0);
    assertEquals(pipe.getInletPressure(), pressureAfterChokeBara, 1.0e-9);
  }
}
