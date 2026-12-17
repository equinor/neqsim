package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.mixingrule.EosMixingRulesInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Check binary vapor recovery against tie lines from separate bubble point calculations.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class AmmoniaWaterStabilityTest {

  /**
   * Configure the reported binary with explicit, model-specific interaction parameters.
   *
   * @param pr true for PR, false for SRK
   * @param temperature temperature in K
   * @param reverse true to load water first
   * @return feed with 40 mol% ammonia at 15 bara
   */
  private SystemInterface feed(boolean pr, double temperature, boolean reverse) {
    SystemInterface fluid = pr ? new SystemPrEos(temperature, 15.0) : new SystemSrkEos(temperature, 15.0);
    fluid.addComponent(reverse ? "water" : "ammonia", reverse ? 0.6 : 0.4);
    fluid.addComponent(reverse ? "ammonia" : "water", reverse ? 0.4 : 0.6);
    fluid.setMixingRule("classic");
    double interaction = pr ? -0.27 : -0.29;
    for (int i = 0; i < fluid.getMaxNumberOfPhases(); i++) {
      EosMixingRulesInterface rule = (EosMixingRulesInterface) fluid.getPhase(i).getMixingRule();
      rule.setBinaryInteractionParameter(0, 1, interaction);
      rule.setBinaryInteractionParameter(1, 0, interaction);
    }
    return fluid;
  }

  /**
   * Compare the vapor fraction to the lever rule and verify both equilibrium and material closure.
   *
   * @param fluid configured feed
   * @param expected independent vapor fraction
   */
  private void checkSplit(SystemInterface fluid, double expected) {
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType("gas"));
    PhaseInterface vapor = fluid.getPhase("gas");
    PhaseInterface liquid = fluid.getPhase(1);
    double beta = vapor.getBeta();
    assertEquals(expected, beta, 2e-5);
    for (String name : new String[] {"water", "ammonia"}) {
      double x = liquid.getComponent(name).getx();
      double y = vapor.getComponent(name).getx();
      assertEquals("water".equals(name) ? 0.6 : 0.4, beta * y + (1.0 - beta) * x, 1e-8);
      assertEquals(0.0, Math.log(y / x) + vapor.getComponent(name).getLogFugacityCoefficient()
          - liquid.getComponent(name).getLogFugacityCoefficient(), 1e-6);
    }
  }

  /** Cover the missed band and the adjacent two-phase region with multiphase checking enabled. */
  @Test
  void recoversPrVaporAboveBubblePoint() {
    double[] temperatures = {375, 385, 395, 398, 400, 410};
    double[] fractions = {0.027277, 0.102515, 0.170160, 0.190039, 0.203358, 0.273001};
    for (int i = 0; i < temperatures.length; i++) {
      SystemInterface fluid = feed(true, temperatures[i], false);
      fluid.setMultiPhaseCheck(true);
      checkSplit(fluid, fractions[i]);
    }
  }

  /** Check reversed order, ordinary and enhanced checks, and a warm restart from the vapor region. */
  @Test
  void recoversVaporAcrossStabilityModes() {
    checkSplit(feed(true, 385, true), 0.102515);
    SystemInterface srk = feed(false, 410, false);
    srk.setEnhancedMultiPhaseCheck(true);
    checkSplit(srk, 0.274431);
    srk.setTemperature(385);
    checkSplit(srk, 0.104905);
    checkSplit(feed(false, 375, true), 0.030320);
  }

  /** A directional stability test must leave subcooled liquid intact. */
  @Test
  void retainsSingleLiquidBelowBubblePoint() {
    for (boolean pr : new boolean[] {true, false}) {
      SystemInterface fluid = feed(pr, 365, false);
      new ThermodynamicOperations(fluid).TPflash();
      assertEquals(1, fluid.getNumberOfPhases());
      assertFalse(fluid.hasPhaseType("gas"));
    }
  }
}
