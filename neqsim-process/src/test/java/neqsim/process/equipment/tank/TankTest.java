package neqsim.process.equipment.tank;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link Tank}, including the fixed-total-volume dynamic (pressure-building) mode used to represent a bounded
 * vessel such as an underground storage cavern: liquid (with dissolved gas) flows continuously into a vessel of fixed
 * total volume, and the vessel pressure is a RESULT of the material/energy balance (via a fixed-volume flash), not a
 * boundary condition.
 *
 * @author NeqSim
 */
class TankTest {
  private Stream createFeedStream(double flowKgPerHr) {
    SystemInterface fluid = new SystemSrkEos(288.15, 1.3);
    fluid.addComponent("methane", 0.02);
    fluid.addComponent("ethane", 0.03);
    fluid.addComponent("n-heptane", 0.95);
    fluid.setMixingRule(2);

    Stream feed = new Stream("cavern feed", fluid);
    feed.setFlowRate(flowKgPerHr, "kg/hr");
    feed.setTemperature(15.0, "C");
    feed.setPressure(1.3, "bara");
    feed.run();
    return feed;
  }

  @Test
  void testSetTotalVolumeConfiguresGeometryUsedByRun() {
    Stream feed = createFeedStream(1000.0);
    Tank tank = new Tank("cavern", feed);

    double totalVolume = 200000.0; // m3, representative rock-cavern order of magnitude
    tank.setTotalVolume(totalVolume, 20.0);
    assertEquals(20.0, tank.getSeparatorDiameter(), 1e-9);

    UUID id = UUID.randomUUID();
    tank.run(id);

    assertEquals(totalVolume, tank.getThermoSystem().getVolume("m3"), totalVolume * 1e-6);
  }

  /** Check the first fill and repeated withdrawals against the cylinder volume and feed molar density. */
  @Test
  void gasInventoryUsesConfiguredCylinderThroughoutWithdrawal() {
    SystemInterface fluid = new SystemPrEos(300.0, 50.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule(2);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100.0, "mol/sec");
    feed.run();
    double volume = 5.0 * Math.PI;
    double expectedMoles = volume / feed.getThermoSystem().getVolume("m3/mol");
    Tank tank = new Tank("tank", feed);
    Tank defaultTank = new Tank("default", feed);
    defaultTank.run(UUID.randomUUID());
    assertEquals(15.0, defaultTank.getThermoSystem().getVolume("m3"), 1e-7);
    tank.setSeparatorDiameter(2.0);
    tank.setSeparatorLength(5.0);
    tank.run(UUID.randomUUID());
    assertEquals(volume, tank.getThermoSystem().getVolume("m3"), 1e-7);
    assertEquals(expectedMoles, tank.getThermoSystem().getTotalNumberOfMoles(), 1e-4);

    tank.run(UUID.randomUUID());
    assertEquals(expectedMoles, tank.getThermoSystem().getTotalNumberOfMoles(), 1e-4);
    tank.setCalculateSteadyState(false);
    tank.getGasOutStream().setFlowRate(0.151, "mol/sec");
    tank.getGasOutStream().run();
    feed.setFlowRate(1.0e-12, "mol/sec");
    feed.run();
    double pressure = tank.getPressure("bara");
    for (int step = 0; step < 3; step++) {
      tank.runTransient(5.0, UUID.randomUUID());
      expectedMoles -= 5.0 * 0.151;
      assertEquals(expectedMoles, tank.getThermoSystem().getTotalNumberOfMoles(), 1e-4);
      assertEquals(volume, tank.getThermoSystem().getVolume("m3"), volume * 1e-6);
      assertTrue(tank.getPressure("bara") < pressure);
      pressure = tank.getPressure("bara");
    }
  }

  @Test
  void testFixedVolumeDynamicallyBuildsPressureWhenAccumulating() {
    // Represents a bounded vessel (e.g. an underground storage cavern) that receives continuous
    // liquid feed containing light ends, with both outlets shut (a downstream stop, as during a
    // Sture-type SCUP outage): the fixed total volume forces the accumulating fluid onto a
    // rising-pressure path, since pressure here is a RESULT of the fixed-volume flash, not a
    // boundary condition.
    Stream feed = createFeedStream(6000.0);
    Tank cavern = new Tank("cavern", feed);
    cavern.run(UUID.randomUUID());
    cavern.setCalculateSteadyState(false);

    // Shut both outlets: nothing leaves the vessel, so every mole of feed accumulates.
    cavern.getGasOutStream().setFlowRate(1.0e-6, "kg/hr");
    cavern.getGasOutStream().run();
    cavern.getLiquidOutStream().setFlowRate(1.0e-6, "kg/hr");
    cavern.getLiquidOutStream().run();

    double dt = 0.02; // hours
    double startPressure = cavern.getPressure("bara");
    double startMoles = cavern.getThermoSystem().getTotalNumberOfMoles();
    double pressure = startPressure;
    double moles = startMoles;
    for (int i = 0; i < 15; i++) {
      cavern.runTransient(dt, UUID.randomUUID());
      pressure = cavern.getPressure("bara");
      moles = cavern.getThermoSystem().getTotalNumberOfMoles();
    }

    assertTrue(moles > startMoles, "Total moles in the closed vessel should increase as feed keeps arriving");
    assertTrue(pressure > startPressure,
        "Vessel pressure should rise as more fluid is packed into the fixed total volume " + "(start=" + startPressure
            + " bara, end=" + pressure + " bara)");
  }

  /** The volume that is reported must be the volume that the calculations use. */
  @Test
  void reportedVolumeIsTheVolumeOfTheCalculation() {
    Tank tank = new Tank("tank", createFeedStream(1000.0));
    tank.setTotalVolume(200.0, 5.0);
    assertEquals(200.0, tank.getVolume(), 1e-9);
    tank.setVolume(300.0);
    assertEquals(5.0, tank.getSeparatorDiameter(), 1e-9);
    tank.run();
    assertEquals(300.0, tank.getThermoSystem().getVolume("m3"), 1e-4);
    tank.setSeparatorLength(4.0);
    assertEquals(25.0 * Math.PI, tank.getVolume(), 1e-9);

    tank.setVolume(-1.0);
    assertThrows(IllegalStateException.class, tank::run);
  }

  /** Water, or oil and water together, must leave through the liquid outlet. */
  @Test
  void liquidOutletCarriesWaterAndOil() {
    for (Stream feed : new Stream[] {createWaterStream(50000.0), createOilWaterStream(50000.0)}) {
      Tank tank = new Tank("tank", feed);
      tank.run();
      assertEquals(0.0, tank.getMassBalance("kg/hr"), 1e-3);
      assertTrue(tank.getLiquidOutStream().getFlowRate("kg/hr") > 49000.0);
    }
  }

  /** A closed tank with equal inflow and outflow starts in balance, so nothing may change. */
  @Test
  void closedTankInBalanceStaysAtItsStartState() {
    SystemInterface wetGas = new SystemSrkEos(288.15, 1.01325);
    wetGas.addComponent("water", 0.99);
    wetGas.addComponent("nitrogen", 0.01);
    wetGas.setMixingRule(2);
    Stream waterAndNitrogen = new Stream("feed", wetGas);
    waterAndNitrogen.setFlowRate(50000.0, "kg/hr");
    waterAndNitrogen.run();
    for (Stream feed : new Stream[] {createWaterStream(50000.0), createOilWaterStream(50000.0), waterAndNitrogen}) {
      Tank tank = new Tank("tank", feed);
      tank.setTotalVolume(200.0, 5.0);
      tank.run();
      double temperature = tank.getThermoSystem().getTemperature();
      double pressure = tank.getPressure("bara");
      double level = tank.getLiquidLevel();
      tank.setCalculateSteadyState(false);
      for (int step = 0; step < 5; step++) {
        tank.runTransient(60.0, UUID.randomUUID());
      }
      assertEquals(temperature, tank.getThermoSystem().getTemperature(), 0.01);
      assertEquals(pressure, tank.getPressure("bara"), 0.01);
      assertEquals(level, tank.getLiquidLevel(), 1e-3);
    }
  }

  /** Fill an empty atmospheric tank through a pump: the height is flow times time divided by area. */
  @Test
  void ventedTankFillsWithTheInletVolume() {
    Stream feed = createWaterStream(50000.0);
    Pump pump = new Pump("pump", feed);
    pump.setOutletPressure(2.2, "bara");
    Tank tank = createVentedTank(pump.getOutletStream(), 0.0);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(pump);
    process.add(tank);
    process.run();
    assertEquals(0.0, tank.getLiquidLevel(), 0.0);
    feed.setCalculateSteadyState(false);
    pump.setCalculateSteadyState(false);
    tank.setCalculateSteadyState(false);
    tank.getLiquidOutStream().setFlowRate(0.0, "kg/hr");
    for (int step = 0; step < 60; step++) {
      process.runTransient(60.0, UUID.randomUUID());
    }
    double expectedHeight = feed.getFlowRate("m3/hr") / 20.0;
    assertEquals(expectedHeight, tank.getLiquidHeight(), 1e-3 * expectedHeight);
    assertEquals(50000.0, contentMass(tank), 1e-3);
    assertEquals(1.01325, tank.getPressure("bara"), 1e-9);
  }

  /** Vapour that leaves the feed goes to the vent, and the mass balance closes for oil, water and gas. */
  @Test
  void ventedTankClosesTheMassBalanceWithThreePhases() {
    Stream feed = createOilWaterStream(50000.0);
    Tank tank = createVentedTank(feed, 0.3);
    tank.run();
    assertEquals(0.3, tank.getLiquidLevel(), 1e-9);
    double start = contentMass(tank);
    tank.setCalculateSteadyState(false);
    tank.getLiquidOutStream().setFlowRate(20000.0, "kg/hr");
    double vented = 0.0;
    for (int step = 0; step < 6; step++) {
      tank.runTransient(600.0, UUID.randomUUID());
      vented += tank.getGasOutStream().getFlowRate("kg/hr") / 6.0;
    }
    assertTrue(vented > 100.0);
    assertEquals(start + 30000.0 - vented, contentMass(tank), 1e-2);
  }

  /** Hot feed into cold liquid without a wall gives the mixing temperature, for short and long time steps. */
  @Test
  void ventedTankClosesTheEnergyBalance() {
    for (int steps : new int[] {1, 20}) {
      Stream feed = createWaterStream(50000.0);
      Tank tank = createVentedTank(feed, 0.5);
      tank.setHeatTransferNumber(0.0);
      tank.run();
      tank.setCalculateSteadyState(false);
      tank.getLiquidOutStream().setFlowRate(0.0, "kg/hr");
      SystemInterface content = tank.getThermoSystem();
      content.init(3);
      double start = content.getEnthalpy();
      feed.setTemperature(80.0, "C");
      feed.run();
      feed.getThermoSystem().init(3);
      for (int step = 0; step < steps; step++) {
        tank.runTransient(3600.0 / steps, UUID.randomUUID());
      }
      content = tank.getThermoSystem();
      content.init(3);
      double expected = start + 3600.0 * feed.getThermoSystem().getEnthalpy();
      assertEquals(expected, content.getEnthalpy(), 1e-6 * Math.abs(expected));
      assertTrue(content.getTemperature("C") > 25.0 && content.getTemperature("C") < 45.0);
    }
  }

  /** A warm wall heats the liquid, but never above the wall temperature, also with a very long time step. */
  @Test
  void ventedTankWallDoesNotOvershoot() {
    Stream feed = createWaterStream(1000.0);
    feed.setTemperature(40.0, "C");
    feed.run();
    Tank tank = createVentedTank(feed, 0.01);
    tank.run();
    tank.setCalculateSteadyState(false);
    tank.getLiquidOutStream().setFlowRate(0.0, "kg/hr");
    feed.setTemperature(15.0, "C");
    feed.run();
    for (int step = 0; step < 5; step++) {
      tank.runTransient(36000.0, UUID.randomUUID());
      double temperature = tank.getThermoSystem().getTemperature("C");
      assertTrue(temperature > 14.9 && temperature < 40.1, "Liquid temperature in C was " + temperature);
    }
  }

  /** An empty tank cannot deliver more than the feed, and delivers the wanted flow again when it has liquid. */
  @Test
  void ventedTankLimitsTheOutletWhenItRunsEmpty() {
    Stream feed = createWaterStream(10000.0);
    Tank tank = createVentedTank(feed, 0.05);
    tank.run();
    tank.setCalculateSteadyState(false);
    tank.getLiquidOutStream().setFlowRate(30000.0, "kg/hr");
    for (int step = 0; step < 60; step++) {
      tank.runTransient(60.0, UUID.randomUUID());
    }
    assertEquals(0.0, tank.getLiquidLevel(), 1e-9);
    assertEquals(10000.0, tank.getLiquidOutStream().getFlowRate("kg/hr"), 1e-3);

    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    tank.runTransient(60.0, UUID.randomUUID());
    assertEquals(30000.0, tank.getLiquidOutStream().getFlowRate("kg/hr"), 1e-3);
    assertEquals(20000.0 / 60.0, contentMass(tank), 1e-3);
  }

  /** Liquid that does not fit is counted. The level stops at the top and the pressure does not rise. */
  @Test
  void ventedTankCountsTheOverflow() {
    Stream feed = createWaterStream(50000.0);
    Tank tank = createVentedTank(feed, 1.0);
    tank.run();
    double start = contentMass(tank);
    tank.setCalculateSteadyState(false);
    tank.getLiquidOutStream().setFlowRate(0.0, "kg/hr");
    tank.runTransient(3600.0, UUID.randomUUID());
    assertEquals(1.0, tank.getLiquidLevel(), 1e-9);
    assertEquals(50000.0, tank.getOverflowMass() + contentMass(tank) - start, 1e-3);
    assertEquals(1.01325, tank.getPressure("bara"), 1e-9);
  }

  /** Wrong settings and a missing start state are refused with a message. */
  @Test
  void ventedTankRefusesWrongInput() {
    Stream feed = createWaterStream(50000.0);
    Tank tank = new Tank("tank", feed);
    assertFalse(tank.isVented());
    for (double value : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> tank.setVentPressure(value));
    }
    for (double value : new double[] {-0.1, 1.1, Double.NaN}) {
      assertThrows(IllegalArgumentException.class, () -> tank.setInitialLiquidLevel(value));
    }
    tank.setVentPressure(1.01325);
    assertTrue(tank.isVented());
    tank.setCalculateSteadyState(false);
    assertThrows(IllegalStateException.class, () -> tank.runTransient(1.0, UUID.randomUUID()));
  }

  /** A feed that is all gas at the vent pressure passes through an empty tank. */
  @Test
  void ventedTankWithoutLiquidIsEmpty() {
    SystemInterface gas = new SystemSrkEos(288.15, 1.01325);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule(2);
    Stream feed = new Stream("gas", gas);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    Tank tank = createVentedTank(feed, 0.5);
    tank.run();
    tank.setCalculateSteadyState(false);
    tank.runTransient(60.0, UUID.randomUUID());
    assertEquals(0.0, tank.getLiquidLevel(), 0.0);
    assertEquals(1000.0, tank.getGasOutStream().getFlowRate("kg/hr"), 1e-6);
  }

  private static Tank createVentedTank(StreamInterface feed, double level) {
    Tank tank = new Tank("tank", feed);
    tank.setTotalVolume(200.0, Math.sqrt(4.0 * 20.0 / Math.PI)); // 20 m2 and 10 m high
    tank.setVentPressure(1.01325);
    tank.setInitialLiquidLevel(level);
    return tank;
  }

  private static double contentMass(Tank tank) {
    return tank.getThermoSystem().getTotalNumberOfMoles() * tank.getThermoSystem().getMolarMass();
  }

  private static Stream createWaterStream(double flowKgPerHr) {
    SystemInterface fluid = new SystemSrkCPAstatoil(288.15, 1.01325);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule(10);
    Stream feed = new Stream("water", fluid);
    feed.setFlowRate(flowKgPerHr, "kg/hr");
    feed.run();
    return feed;
  }

  private static Stream createOilWaterStream(double flowKgPerHr) {
    SystemInterface fluid = new SystemSrkEos(288.15, 1.01325);
    fluid.addComponent("methane", 0.02);
    fluid.addComponent("n-heptane", 0.5);
    fluid.addComponent("water", 0.48);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("oil and water", fluid);
    feed.setFlowRate(flowKgPerHr, "kg/hr");
    feed.run();
    return feed;
  }
}
