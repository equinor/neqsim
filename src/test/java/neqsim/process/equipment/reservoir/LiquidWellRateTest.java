package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemSrkEos;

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
}
