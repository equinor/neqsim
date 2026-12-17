package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos1978;

/**
 * Checks liquid inventories when two distinct phases have the same type.
 *
 * @author NeqSim
 * @version 1.0
 */
class SeparatorLiquidLiquidTest {
  /** Reproduces the two-liquid PR78 feed in issue #6014 without enabling a third phase. */
  @Test
  void routesBothLiquidsWithoutGas() {
    checkLiquidBalance(11.393, false);
  }

  /** A lower pressure gives the same two liquids in equilibrium with gas. */
  @Test
  void routesBothLiquidsWithGas() {
    checkLiquidBalance(1.0, true);
  }

  /**
   * Verifies the equilibrium split and each component balance for the composition reported in #6014.
   *
   * @param pressure feed pressure in bara
   * @param expectGas enable the three-phase calculation and require a gas phase
   */
  private static void checkLiquidBalance(double pressure, boolean expectGas) {
    SystemInterface fluid = new SystemPrEos1978(166.54, pressure);
    fluid.addComponent("methane", 0.046607104);
    fluid.addComponent("n-pentane", 0.19628609);
    fluid.addComponent("CO2", 0.51280337);
    fluid.addComponent("i-butane", 0.24430344);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(expectGas);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(5000.0, "kg/hr");
    feed.run();

    SystemInterface inlet = feed.getFluid();
    int firstLiquid = expectGas ? 1 : 0;
    assertEquals(firstLiquid + 2, inlet.getNumberOfPhases());
    assertEquals(PhaseType.OIL, inlet.getPhase(firstLiquid).getType());
    assertEquals(PhaseType.OIL, inlet.getPhase(firstLiquid + 1).getType());

    Separator separator = new Separator("separator", feed);
    separator.run();
    SystemInterface gas = separator.getGasOutStream().getFluid();
    SystemInterface liquid = separator.getLiquidOutStream().getFluid();
    assertEquals(expectGas ? inlet.getPhase("gas").getFlowRate("kg/hr") : 0.0, gas.getFlowRate("kg/hr"), 1e-6);
    assertEquals(5000.0, liquid.getFlowRate("kg/hr") + gas.getFlowRate("kg/hr"), 1e-6);
    assertEquals(2, liquid.getNumberOfPhases());
    assertNotSame(separator.getFluid(), liquid);
    assertEquals(inlet.getEnthalpy(), liquid.getEnthalpy() + (expectGas ? gas.getEnthalpy() : 0.0), 1e-3);

    // Reinitializing a downstream unit may reactivate the original gas storage slot.
    Stream downstream = new Stream("liquid product", liquid.clone());
    downstream.getFluid().init(0);
    downstream.run();
    assertEquals(liquid.getFlowRate("kg/hr"), downstream.getFlowRate("kg/hr"), 1e-6);
    for (int i = 0; i < inlet.getNumberOfComponents(); i++) {
      double expected = inlet.getPhase(firstLiquid).getComponent(i).getNumberOfMolesInPhase()
          + inlet.getPhase(firstLiquid + 1).getComponent(i).getNumberOfMolesInPhase();
      assertEquals(expected, liquid.getComponent(i).getNumberOfmoles(), 1e-8, inlet.getComponent(i).getName());
      assertEquals(expected, downstream.getFluid().getComponent(i).getNumberOfmoles(), 1e-8,
          inlet.getComponent(i).getName());
    }
  }
}
