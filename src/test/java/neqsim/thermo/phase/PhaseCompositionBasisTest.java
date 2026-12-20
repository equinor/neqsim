package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the units and inventory dependence of the phase composition vectors.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PhaseCompositionBasisTest {
  /**
   * Flash a gas at a specified feed scale.
   *
   * @param scale multiplier for the component rates
   * @return initialized gas phase
   */
  private PhaseInterface gas(double scale) {
    SystemInterface fluid = new SystemSrkEos(300.0, 1.0);
    fluid.addComponent("methane", 3.0 * scale);
    fluid.addComponent("ethane", 2.0 * scale);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    assertEquals(1, fluid.getNumberOfPhases());
    return fluid.getPhase(0);
  }

  /** Rates scale with feed while both mass and mole fractions remain unchanged. */
  @Test
  void molarRatesAreExtensive() {
    PhaseInterface gas = gas(1.0);
    PhaseInterface scaled = gas(10.0);
    assertArrayEquals(new double[] {3.0, 2.0}, gas.getComposition("molespersec"), 1e-10);
    assertArrayEquals(new double[] {30.0, 20.0}, scaled.getComposition("molespersec"), 1e-10);
    assertArrayEquals(new double[] {0.6, 0.4}, gas.getComposition("molefraction"), 1e-12);
    assertArrayEquals(gas.getComposition("wtfraction"), scaled.getComposition("wtfraction"), 1e-12);
  }

  /** Partial volume contributions sum to unity and are independent of feed size. */
  @Test
  void volumeFractionsAreIntensive() {
    double[] fractions = gas(1.0).getComposition("volumefraction");
    assertEquals(1.0, fractions[0] + fractions[1], 1e-10);
    assertArrayEquals(fractions, gas(10.0).getComposition("volumefraction"), 1e-10);
  }

  /** A pure component accounts for the whole volume at any positive flow rate. */
  @Test
  void pureComponentFillsThePhase() {
    SystemInterface fluid = new SystemSrkEos(300.0, 1.0);
    fluid.addComponent("methane", 5.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    assertEquals(1.0, fluid.getPhase(0).getComposition("volumefraction")[0], 1e-10);
  }

  /** Summing both phases must recover each component flow, including the split of each component. */
  @Test
  void twoPhaseMolarRatesRecoverFeed() {
    SystemInterface fluid = new SystemSrkEos(260.0, 20.0);
    fluid.addComponent("methane", 3.0);
    fluid.addComponent("n-butane", 2.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    assertEquals(2, fluid.getNumberOfPhases());
    double[] gas = fluid.getPhase(0).getComposition("molespersec");
    double[] oil = fluid.getPhase(1).getComposition("molespersec");
    assertEquals(3.0, gas[0] + oil[0], 1e-9);
    assertEquals(2.0, gas[1] + oil[1], 1e-9);
    for (int i = 0; i < 2; i++) {
      double[] v = fluid.getPhase(i).getComposition("volumefraction");
      assertEquals(1.0, v[0] + v[1], 1e-9);
    }
  }
}
