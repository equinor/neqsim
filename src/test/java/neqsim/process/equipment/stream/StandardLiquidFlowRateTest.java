package neqsim.process.equipment.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

class StandardLiquidFlowRateTest {
  private static Stream feed(double methane, double oil, double water) {
    SystemInterface fluid = new SystemSrkEos(343.15, 45.0);
    fluid.addComponent("methane", methane);
    if (oil > 0) {
      fluid.addComponent("n-heptane", oil);
    }
    if (water > 0) {
      fluid.addComponent("water", water);
    }
    fluid.setMixingRule(2);
    fluid.useVolumeCorrection(true);
    fluid.setMultiPhaseCheck(true);
    Stream stream = new Stream("export", fluid);
    stream.setFlowRate(10000.0, "kg/hr");
    stream.run();
    return stream;
  }

  @Test
  void wetOilMatchesIndependentStockTankFlashAndLeavesLiveStreamUntouched() {
    StreamInterface stream = feed(0.30, 0.60, 0.10);
    SystemInterface live = stream.getFluid();
    double standardGas = stream.getFlowRate("Sm3/day");
    int phases = live.getNumberOfPhases();
    SystemInterface tank = live.clone();
    tank.setTemperature(15.0, "C");
    tank.setPressure(1.01325, "bara");
    new ThermodynamicOperations(tank).TPflash();
    tank.initPhysicalProperties("density");
    assertEquals(3, tank.getNumberOfPhases());
    PhaseInterface oil = tank.getPhase("oil");
    PhaseInterface water = tank.getPhase("aqueous");
    double dailyOil = oil.getCorrectedVolume() * 86400.0;
    assertTrue(dailyOil > 0 && standardGas > 50 * dailyOil);
    assertEquals(dailyOil, stream.getStandardLiquidFlowRate("oil", "Sm3/day"), 1e-6);
    assertEquals(water.getCorrectedVolume() * 3600, stream.getStandardLiquidFlowRate("aqueous", "Sm3/hr"), 1e-8);
    assertEquals(standardGas, stream.getFlowRate("Sm3/day"), 1e-8);
    assertSame(live, stream.getFluid());
    assertEquals(343.15, live.getTemperature(), 1e-10);
    assertEquals(45.0, live.getPressure(), 1e-10);
    assertEquals(phases, live.getNumberOfPhases());
    assertEquals(10000.0, stream.getFlowRate("kg/hr"), 1e-6);
  }

  @Test
  void absentLiquidsAndZeroFlowHaveZeroRates() {
    Stream gas = feed(1.0, 0.0, 0.0);
    assertEquals(0.0, gas.getStandardLiquidFlowRate("oil", "Sm3/day"));
    Stream dry = feed(0.02, 0.98, 0.0);
    assertEquals(0.0, dry.getStandardLiquidFlowRate("aqueous", "Sm3/sec"));
    double rate = dry.getStandardLiquidFlowRate("oil", "Sm3/sec");
    assertTrue(rate > 0.0);
    assertEquals(60.0 * rate, dry.getStandardLiquidFlowRate("oil", "Sm3/min"), 1e-10);
    dry.setFlowRate(0.0, "kg/hr");
    assertEquals(0.0, dry.getStandardLiquidFlowRate("oil", "Sm3/day"));
  }

  @Test
  void ambiguousUnitsAndUnsupportedPhasesAreRejected() {
    Stream stream = feed(0.30, 0.70, 0);
    assertThrows(IllegalArgumentException.class, () -> stream.getStandardLiquidFlowRate("gas", "Sm3/day"));
    assertThrows(IllegalArgumentException.class, () -> stream.getStandardLiquidFlowRate("oil", "m3/day"));
    assertThrows(IllegalArgumentException.class, () -> stream.getStandardLiquidFlowRate("oil", null));
  }
}
