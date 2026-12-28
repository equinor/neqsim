package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Test the actual stock-tank volume removed by liquid producers.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class LiquidWellRateTest {
  /** One day at a constant initial rate should remove the requested stock-tank volume. */
  @Test
  void depletion() {
    SystemSrkEos fluid = new SystemSrkEos(379.15, 300);
    fluid.addComponent("methane", 0.25);
    fluid.addComponent("nC10", 0.75);
    fluid.setMixingRule("classic");
    SimpleReservoir tank = new SimpleReservoir("test");
    tank.setReservoirFluid(fluid, 0, 5e7, 0);
    double before = tank.getOilInPlace("Sm3");
    StreamInterface well = tank.addOilProducer("OP1");
    well.setFlowRate(20000, "Sm3/day");
    well.run();
    assertEquals(20000, well.getFlowRate("Sm3/day"), 0.01);
    assertEquals(20000, tank.getOilProdution("Sm3/day"), 0.01);
    assertTrue(well.getFlowRate("kg/hr") > 400000);
    tank.runTransient(86400, java.util.UUID.randomUUID());
    assertEquals(20000, tank.getOilProductionTotal("Sm3"), 0.01);
    assertEquals(20000, before - tank.getOilInPlace("Sm3"), 0.1);
  }

  /** Water injection uses liquid rather than standard gas density. */
  @Test
  void injector() {
    SystemSrkEos fluid = new SystemSrkEos(350, 200);
    fluid.addComponent("methane", 0.75);
    fluid.addComponent("water", 0.25);
    fluid.setMultiPhaseCheck(true);
    fluid.setMixingRule("classic");
    SimpleReservoir tank = new SimpleReservoir("test");
    tank.setReservoirFluid(fluid, 1e6, 0, 1e6);
    StreamInterface water = tank.addWaterInjector("WI1");
    water.setFlowRate(2400, "Sm3/day");
    assertEquals(100, water.getFlowRate("Sm3/hr"), 1e-5);
    assertEquals(2400, tank.getWaterInjector(0).getStdWaterProduction() * 86400.0, 1e-4);
    assertTrue(water.getFlowRate("kg/hr") > 80000);
  }

  /**
   * Three-phase PR tank from NeqSim-Colab issues 420 and 421.
   *
   * @return reservoir with one oil and one gas producer before the first withdrawal
   */
  private SimpleReservoir producingTank() {
    SystemInterface feed = new SystemPrEos(363.15, 180.0);
    String[] names = {"water", "nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane", "i-pentane",
        "n-pentane", "n-hexane", "n-heptane", "n-nonane", "nC10"};
    double[] amounts = {3, 0.5, 1, 60, 8, 5, 2, 2, 1, 1, 2, 5, 5, 4.5};
    for (int i = 0; i < names.length; i++) {
      feed.addComponent(names[i], amounts[i]);
    }
    feed.setMixingRule(2);
    feed.setMultiPhaseCheck(true);
    new ThermodynamicOperations(feed).TPflash();
    SimpleReservoir tank = new SimpleReservoir("tank");
    tank.setReservoirFluid(feed, 2e6, 20e6, 5e6);
    tank.addOilProducer("OP").setFlowRate(600.0, "m3/day");
    tank.addGasProducer("GP").setFlowRate(0.1, "MSm3/day");
    return tank;
  }

  /**
   * Rebuild the fluid using only the well inventory so no tank phase history enters the reference flash.
   *
   * @param well extracted production stream
   * @return equilibrium fluid at 15 C and one atmosphere
   */
  private SystemInterface stockTankReference(Well well) {
    SystemInterface source = well.getStream().getFluid();
    SystemInterface sample = new SystemPrEos(288.15, 1.01325);
    for (String name : source.getComponentNames()) {
      sample.addComponent(name, source.getComponent(name).getNumberOfmoles());
    }
    sample.setMixingRule(2);
    sample.setMultiPhaseCheck(true);
    new ThermodynamicOperations(sample).TPflash();
    return sample;
  }

  /** Recover both stock-tank oil and gas from each well, including the first interval. */
  @Test
  void firstWithdrawalMatchesFreshStockTankFlashes() {
    SimpleReservoir tank = producingTank();
    tank.run();
    double seconds = 365.25 * 86400.0;
    double expectedOil = 0.0;
    double expectedGas = 0.0;
    for (Well well : new Well[] {tank.getOilProducer(0), tank.getGasProducer(0)}) {
      assertTrue(well.getStream().getFluid().doMultiPhaseCheck());
      SystemInterface reference = stockTankReference(well);
      double oil = reference.getPhase("oil").getVolume("m3");
      double gas = reference.getPhase("gas").getVolume("m3");
      assertEquals(oil, well.getStdOilProduction(), 1e-9);
      assertEquals(gas, well.getStdGasProduction(), 1e-7);
      expectedOil += oil * seconds;
      expectedGas += gas * seconds;
    }
    assertEquals(95766.46, expectedOil, 0.1);
    tank.runTransient(seconds);
    assertEquals(expectedOil, tank.getOilProductionTotal("Sm3"), 0.1);
    assertEquals(expectedGas, tank.getGasProductionTotal("Sm3"), 5.0);
  }

  /** Match injection to the EOS volumes used by the constant-volume balance, including the first step. */
  @Test
  void matchingEosVoidageMaintainsTankPressure() {
    SimpleReservoir tank = producingTank();
    StreamInterface water = tank.addWaterInjector("WI");
    water.setFlowRate(1.0, "m3/day");
    tank.run();
    SystemInterface fluid = tank.getReservoirFluid();
    assertEquals(5e6, fluid.getPhase("aqueous").getVolume("m3"), 1.0);
    assertTrue(fluid.getPhase("aqueous").getCorrectedVolume() < 4.5e6);
    for (int i = 0; i < 3; i++) {
      double voidage = tank.getOilProducer(0).getStream().getFluid().getVolume("m3")
          + tank.getGasProducer(0).getStream().getFluid().getVolume("m3");
      double ratio = voidage / water.getFluid().getVolume("m3");
      water.setFlowRate(water.getFlowRate("kg/sec") * ratio, "kg/sec");
      tank.runTransient(30.4375 * 86400.0);
      assertEquals(180.0, tank.getReservoirFluid().getPressure("bara"), 1e-6);
    }
  }

  /**
   * Stock-tank production queried directly after {@code addOilProducer(...).setFlowRate(..., "Sm3/day")}, before the
   * first {@code tank.run()}, must match the value after {@code tank.run()} and deliver the requested oil rate.
   */
  @Test
  void producerStockTankProductionBeforeFirstRunMatchesAfterRun() {
    SystemInterface oil = new SystemSrkEos(373.15, 250.0);
    oil.addComponent("methane", 30.0);
    oil.addComponent("propane", 5.0);
    oil.addComponent("n-heptane", 20.0);
    oil.addComponent("nC10", 40.0);
    oil.addComponent("water", 10.0);
    oil.setMixingRule("classic");
    oil.setMultiPhaseCheck(true);

    SimpleReservoir tank = new SimpleReservoir("Oil");
    tank.setReservoirFluid(oil, 0.0, 5.0e7, 1.0e6);
    tank.addOilProducer("O-1").setFlowRate(5000.0, "Sm3/day");

    Well producer = tank.getOilProducer(0);
    double oilBeforeRun = producer.getStdOilProduction() * 86400.0;
    double gasBeforeRun = producer.getStdGasProduction() * 86400.0;
    assertEquals(5000.0, oilBeforeRun, 1.0e-4);

    tank.run();
    double oilAfterRun = producer.getStdOilProduction() * 86400.0;
    double gasAfterRun = producer.getStdGasProduction() * 86400.0;
    assertEquals(oilAfterRun, oilBeforeRun, 1.0e-6 * oilAfterRun);
    assertEquals(gasAfterRun, gasBeforeRun, 1.0e-6 * gasAfterRun);
  }
}
