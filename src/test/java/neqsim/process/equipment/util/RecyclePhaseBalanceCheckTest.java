package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

class RecyclePhaseBalanceCheckTest extends neqsim.NeqSimTest {
  private static SystemInterface flashedFluid(double temperature) {
    SystemInterface fluid = new SystemSrkEos(temperature, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("n-heptane", 0.02);
    fluid.setMixingRule(2);
    new ThermodynamicOperations(fluid).TPflash();
    return fluid;
  }

  @Test
  void appearingAndDisappearingLiquidRequireAStablePass() {
    SystemInterface hot = flashedFluid(350.0);
    SystemInterface cold = flashedFluid(200.0);
    assertEquals(1, hot.getNumberOfPhases());
    assertEquals(2, cold.getNumberOfPhases());
    Stream feed = new Stream("feed", hot);
    feed.run();
    Recycle recycle = new Recycle("recycle");
    recycle.addStream(feed);
    recycle.setOutletStream(new Stream("out", hot.clone()));
    // Make both numeric temperature changes acceptable: the phase change alone must block convergence.
    recycle.setTemperatureTolerance(100.0);
    recycle.run();
    feed.setThermoSystem(cold);
    feed.run();
    recycle.run();
    assertEquals(100.0 * 150.0 / 350.0, recycle.getErrorTemperature(), 1e-9);
    assertEquals(0.0, recycle.getErrorPressure(), 1e-9);
    assertFalse(recycle.solved());
    recycle.run();
    assertTrue(recycle.solved());
    feed.setThermoSystem(hot);
    feed.run();
    recycle.run();
    assertEquals(75.0, recycle.getErrorTemperature(), 1e-9);
    assertFalse(recycle.solved());
    recycle.run();
    assertTrue(recycle.solved());
  }

  @Test
  void reorderedPhasesUseTypeInsteadOfArrayPosition() {
    SystemInterface previous = flashedFluid(200.0);
    assertEquals(2, previous.getNumberOfPhases());
    // Distinct values make an incorrect index-based comparison observable; do not reflash them.
    previous.getPhase(1).setTemperature(220.0);
    previous.getPhase(1).setPressure(12.0);
    SystemInterface current = previous.clone();
    int first = current.getPhaseIndex(0);
    current.setPhaseIndex(0, current.getPhaseIndex(1));
    current.setPhaseIndex(1, first);
    assertEquals(previous.getPhase(1).getType(), current.getPhase(0).getType());
    Recycle recycle = new Recycle("reordered");
    recycle.lastIterationStream = new Stream("previous", previous);
    recycle.mixedStream = new Stream("current", current);
    assertEquals(0.0, recycle.temperatureBalanceCheck(), 1e-9);
    assertEquals(0.0, recycle.pressureBalanceCheck(), 1e-9);
  }
}
