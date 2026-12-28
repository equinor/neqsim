package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Dynamic start of a two-phase separator that holds both oil and free water (EvenSol/NeqSim-Colab#874).
 *
 * @author esol
 * @version 1.0
 */
class SeparatorTwoLiquidStartupTest {
  /** Inner diameter in m. */
  private static final double DIAMETER = 2.0;
  /** Length between the tangent lines in m. */
  private static final double LENGTH = 4.0;
  /** Vessel volume in m3. */
  private static final double VESSEL_VOLUME = Math.PI * DIAMETER * DIAMETER / 4.0 * LENGTH;

  /** Separator with a gas valve and a liquid valve, solved in steady state and then switched to dynamic mode. */
  private static final class Case {
    /** Separator under test. */
    private final Separator separator;
    /** Valve on the liquid outlet. */
    private final ThrottlingValve liquidValve;
    /** Flowsheet with the separator and its valves. */
    private final ProcessSystem process = new ProcessSystem();

    /**
     * Builds and solves the case.
     *
     * @param orientation vertical or horizontal
     * @param level liquid level as a fraction of the available height
     * @param heptane relative molar amount of n-heptane in the feed
     * @param water relative molar amount of water in the feed
     */
    private Case(String orientation, double level, double heptane, double water) {
      SystemInterface fluid = new SystemSrkEos(303.15, 60.0);
      fluid.addComponent("methane", 0.85);
      fluid.addComponent("ethane", 0.05);
      fluid.addComponent("propane", 0.03);
      if (heptane > 0.0) {
        fluid.addComponent("n-heptane", heptane);
      }
      if (water > 0.0) {
        fluid.addComponent("water", water);
      }
      fluid.setMixingRule(2);
      fluid.setMultiPhaseCheck(true);
      Stream feed = new Stream("feed", fluid);
      feed.setFlowRate(2.0, "MSm3/day");
      separator = new Separator("separator", feed);
      separator.setOrientation(orientation);
      separator.setInternalDiameter(DIAMETER);
      separator.setSeparatorLength(LENGTH);
      separator.setLiquidLevel(level);
      ThrottlingValve gasValve = new ThrottlingValve("gas valve", separator.getGasOutStream());
      gasValve.setOutletPressure(55.0);
      gasValve.setPercentValveOpening(50.0);
      liquidValve = new ThrottlingValve("liquid valve", separator.getLiquidOutStream());
      liquidValve.setOutletPressure(20.0);
      liquidValve.setPercentValveOpening(50.0);
      process.add(feed);
      process.add(separator);
      process.add(gasValve);
      process.add(liquidValve);
      process.run();
      separator.setCalculateSteadyState(false);
      gasValve.setCalculateSteadyState(false);
      liquidValve.setCalculateSteadyState(false);
      process.setTimeStep(1.0);
    }

    /**
     * Runs time steps of one second.
     *
     * @param steps number of steps
     */
    private void runSteps(int steps) {
      for (int step = 0; step < steps; step++) {
        process.runTransient(1.0);
      }
    }

    /**
     * Gets the volume of a phase in the vessel.
     *
     * @param phase gas, oil or aqueous
     * @return volume in m3
     */
    private double volume(String phase) {
      return separator.getThermoSystem().getPhase(phase).getVolume("m3");
    }

    /**
     * Gets the water content of the liquid outlet.
     *
     * @return mole fraction of water
     */
    private double waterInLiquidOutlet() {
      return separator.getLiquidOutStream().getFluid().getComponent("water").getz();
    }
  }

  /** The oil and water together fill the set level, and the first step does not move level or pressure. */
  @Test
  void verticalVesselStartsAtTheSetLevelAndPressure() {
    Case vessel = new Case("vertical", 0.2, 0.07, 0.003);
    vessel.runSteps(1);
    assertEquals(3, vessel.separator.getThermoSystem().getNumberOfPhases());
    assertEquals(0.2 * VESSEL_VOLUME, vessel.volume("oil") + vessel.volume("aqueous"), 1.0e-3);
    assertEquals(0.8 * VESSEL_VOLUME, vessel.volume("gas"), 1.0e-3);
    assertEquals(0.2, vessel.separator.getLiquidLevel(), 1.0e-4);
    assertEquals(60.0, vessel.separator.getPressure(), 1.0e-2);
  }

  /** The level is not proportional to the volume in a horizontal vessel. */
  @Test
  void horizontalVesselStartsAtTheSetLevelAndPressure() {
    Case vessel = new Case("horizontal", 0.2, 0.07, 0.003);
    vessel.runSteps(1);
    assertEquals(0.2, vessel.separator.getLiquidLevel(), 1.0e-4);
    assertEquals(60.0, vessel.separator.getPressure(), 1.0e-2);
  }

  /** With a level above half, counting the liquid twice left no room for gas and stopped the first step. */
  @Test
  void highLevelLeavesRoomForGas() {
    Case vessel = new Case("vertical", 0.6, 0.07, 0.003);
    vessel.runSteps(5);
    assertEquals(0.6, vessel.separator.getLiquidLevel(), 1.0e-4);
    assertEquals(60.0, vessel.separator.getPressure(), 1.0e-2);
  }

  /** Water leaves with the oil through the only liquid outlet, so a balanced vessel does not collect water. */
  @Test
  void waterLeavesThroughTheLiquidOutlet() {
    Case vessel = new Case("vertical", 0.2, 0.07, 0.05);
    double steadyWaterFraction = vessel.waterInLiquidOutlet();
    assertTrue(steadyWaterFraction > 0.3, "the case needs much water in the liquid outlet");
    vessel.runSteps(1);
    double startWaterVolume = vessel.volume("aqueous");
    vessel.runSteps(60);
    assertEquals(steadyWaterFraction, vessel.waterInLiquidOutlet(), 1.0e-3);
    assertEquals(startWaterVolume, vessel.volume("aqueous"), 1.0e-3 * startWaterVolume);
    assertEquals(0.0, vessel.separator.getTransientMassBalanceError(), 1.0e-6);
  }

  /** A closed liquid valve collects both liquids. The level then shows the sum of the two volumes. */
  @Test
  void levelFollowsBothLiquidsWhenTheOutletIsClosed() {
    Case vessel = new Case("vertical", 0.2, 0.07, 0.05);
    vessel.runSteps(1);
    double startOil = vessel.volume("oil");
    double startWater = vessel.volume("aqueous");
    vessel.liquidValve.setPercentValveOpening(0.0);
    vessel.runSteps(20);
    assertTrue(vessel.volume("oil") > startOil);
    assertTrue(vessel.volume("aqueous") > startWater);
    assertEquals((vessel.volume("oil") + vessel.volume("aqueous")) / VESSEL_VOLUME, vessel.separator.getLiquidLevel(),
        1.0e-6);
    assertEquals(0.0, vessel.separator.getTransientMassBalanceError(), 1.0e-6);
  }

  /** Gas that blows by an almost empty vessel mixes with both liquids, not only with the oil. */
  @Test
  void blowByTakesTheLastWaterWithTheOil() {
    Case vessel = new Case("vertical", 0.002, 0.07, 0.05);
    vessel.liquidValve.setPercentValveOpening(100.0);
    vessel.runSteps(20);
    assertTrue(vessel.separator.getLiquidOutStream().getFluid().hasPhaseType("gas"), "the case needs gas blow-by");
    SystemInterface outlet = vessel.separator.getLiquidOutStream().getFluid();
    double waterToHeptane = outlet.getComponent("water").getz() / outlet.getComponent("n-heptane").getz();
    assertTrue(waterToHeptane > 0.3, "water to n-heptane ratio " + waterToHeptane);
    assertEquals(0.0, vessel.separator.getTransientMassBalanceError(), 1.0e-6);
  }

  /** One liquid phase gives the same start as before. */
  @Test
  void singleLiquidPhaseKeepsLevelAndPressure() {
    for (Case vessel : new Case[] {new Case("vertical", 0.2, 0.07, 0.0), new Case("vertical", 0.2, 0.0, 0.05)}) {
      vessel.runSteps(5);
      assertEquals(2, vessel.separator.getThermoSystem().getNumberOfPhases());
      assertEquals(0.2, vessel.separator.getLiquidLevel(), 1.0e-4);
      assertEquals(60.0, vessel.separator.getPressure(), 1.0e-2);
    }
  }
}
