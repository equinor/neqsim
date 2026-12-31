package neqsim.physicalproperties.mixingrule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests loading tabulated liquid-viscosity interactions.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PhysicalPropertyMixingRuleDatabaseTest {
  /** Verifies that a symmetric interaction is found in either phase order. */
  @Test
  void loadsWaterTegInteractionInEitherComponentOrder() {
    for (boolean reverse : new boolean[] {false, true}) {
      SystemInterface fluid = new SystemSrkEos(298.15, 1.0);
      fluid.addComponent(reverse ? "TEG" : "water", 1.0);
      fluid.addComponent(reverse ? "water" : "TEG", 1.0);
      fluid.init(0);
      PhysicalPropertyMixingRule rule = new PhysicalPropertyMixingRule();
      rule.initMixingRules(fluid.getPhase(0));
      assertEquals(0.8, rule.getViscosityGij(0, 1), 1e-12);
      assertEquals(rule.getViscosityGij(0, 1), rule.getViscosityGij(1, 0), 0.0);
      assertEquals(0.0, rule.getViscosityGij(0, 0), 0.0);
    }
  }

  /** Verifies temperature decay and zero defaults when some species or pairs are excluded. */
  @Test
  void loadsTemperatureDecayAfterExcludedComponents() {
    SystemInterface fluid = new SystemSrkEos(298.15, 1.0);
    for (String name : new String[] {"Na+", "methane", "water", "MEG", "TEG", "ethylene"}) {
      fluid.addComponent(name, 1.0);
    }
    PhaseInterface phase = fluid.getPhase(0);
    // The table has a nonzero methane-TEG interaction, which a TBP fraction must not pick up.
    phase.getComponent(1).setIsTBPfraction(true);
    PhysicalPropertyMixingRule rule = new PhysicalPropertyMixingRule();
    rule.initMixingRules(phase);

    double temperature = 323.15;
    double waterMeg = -0.36259993 * Math.exp(-0.00871077 * (temperature - 298.15));
    assertEquals(waterMeg, rule.getViscosityGij(2, 3, temperature), 1e-12);
    assertEquals(waterMeg, rule.getViscosityGij(3, 2, temperature), 1e-12);
    assertEquals(0.8, rule.getViscosityGij(2, 4, temperature), 1e-12);
    assertEquals(0.0, rule.getViscosityGij(0, 4, temperature), 0.0);
    assertEquals(0.0, rule.getViscosityGij(1, 4, temperature), 0.0);
    assertEquals(0.0, rule.getViscosityGij(2, 5, temperature), 0.0);
  }
}
