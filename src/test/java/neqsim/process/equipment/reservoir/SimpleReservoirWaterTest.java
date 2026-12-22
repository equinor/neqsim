package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression for adding reservoir water after configuring an oil mixture (NeqSim-Colab issue 606).
 *
 * @author NeqSim
 * @version 1.0
 */
class SimpleReservoirWaterTest {
  private SystemInterface oil(boolean includeWater) {
    SystemInterface fluid = new SystemSrkEos(358.15, 235.0);
    fluid.addComponent("methane", 30.0);
    fluid.addComponent("n-heptane", 70.0);
    if (includeWater) {
      fluid.addComponent("water", 1.0e-6);
    }
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    fluid.useVolumeCorrection(true);
    return fluid;
  }

  @Test
  void implicitWaterMatchesPredeclaredWater() {
    SimpleReservoir reference = new SimpleReservoir("reference");
    reference.setReservoirFluid(oil(true), 0.0, 1.0e6, 2.0e5);
    SimpleReservoir tank = new SimpleReservoir("tank");
    SystemInterface dry = oil(false);
    Object rule = dry.getMixingRule();
    tank.setReservoirFluid(dry, 0.0, 1.0e6, 2.0e5);
    SystemInterface actual = tank.getReservoirFluid();
    assertEquals(rule, actual.getMixingRule());
    assertEquals(3, actual.getNumberOfComponents());
    assertTrue(actual.hasPhaseType("aqueous"));
    // The input volumes are untranslated EOS volumes even with density correction enabled.
    assertEquals(2.0e5, actual.getPhase("aqueous").getVolume("m3"), 0.1);
    assertEquals(1.0e6, actual.getPhase("oil").getVolume("m3"), 0.1);
    for (String phase : new String[] {"oil", "aqueous"}) {
      assertEquals(reference.getReservoirFluid().getPhase(phase).getDensity("kg/m3"),
          actual.getPhase(phase).getDensity("kg/m3"), 1.0e-5);
    }
  }

  @Test
  void zeroWaterVolumeKeepsDryComponentList() {
    SimpleReservoir tank = new SimpleReservoir("dry tank");
    tank.setReservoirFluid(oil(false), 0.0, 1.0e6, 0.0);
    assertFalse(tank.getReservoirFluid().hasComponent("water"));
  }
}
