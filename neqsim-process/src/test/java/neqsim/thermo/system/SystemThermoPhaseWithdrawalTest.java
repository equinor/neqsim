package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Material balances for changes to one phase of an existing component.
 *
 * @author NeqSim
 * @version 1.0
 */
class SystemThermoPhaseWithdrawalTest {
  /** Reproduce the gas-water overdraw in issue #6001 without assuming a particular equilibrium split. */
  @Test
  void waterWithdrawalStopsAtGasInventory() {
    SystemInterface fluid = new SystemSrkCPAstatoil(303.15, 70.0);
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("ethane", 0.03);
    fluid.addComponent("propane", 0.02);
    fluid.addComponent("CO2", 0.02);
    fluid.addComponent("nitrogen", 0.01);
    fluid.addComponent("water", 0.005);
    fluid.addComponent("TEG", 0.115);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(2);

    assertEquals(2, fluid.getNumberOfPhases());
    PhaseInterface gas = fluid.getPhase("gas");
    PhaseInterface liquid = fluid.getPhase("aqueous");
    double gasWater = gas.getComponent("water").getNumberOfMolesInPhase();
    double liquidWater = liquid.getComponent("water").getNumberOfMolesInPhase();
    double gasMoles = gas.getNumberOfMolesInPhase();
    double liquidMoles = liquid.getNumberOfMolesInPhase();
    double total = fluid.getTotalNumberOfMoles();
    assertTrue(gasWater > 0.0 && gasWater < 1.0e-4 && liquidWater > 1.0e-4);

    fluid.addComponent("water", -1.0e-4, fluid.getPhaseNumberOfPhase("gas"));

    assertEquals(0.0, gas.getComponent("water").getNumberOfMolesInPhase());
    assertEquals(liquidWater, liquid.getComponent("water").getNumberOfMolesInPhase());
    assertEquals(gasMoles - gasWater, gas.getNumberOfMolesInPhase());
    assertEquals(liquidMoles, liquid.getNumberOfMolesInPhase());
    assertEquals(total - gasWater, fluid.getTotalNumberOfMoles());
    for (int slot = 0; slot < fluid.getMaxNumberOfPhases(); slot++) {
      assertEquals(liquidWater, fluid.getPhases()[slot].getComponent("water").getNumberOfmoles(), 1.0e-12);
    }
  }

  /** Partial, exact and repeated withdrawals follow logical phase order and preserve the other phase. */
  @Test
  void indexAndRateOverloadsRespectRemappedPhase() {
    SystemInterface fluid = new SystemSrkEos(298.15, 1.0);
    fluid.addComponent("water", 0.25, 1);
    fluid.addComponent("water", 0.75, 0);
    fluid.setMixingRule(2);
    fluid.setPhaseIndex(0, 1);
    fluid.setPhaseIndex(1, 0);

    fluid.addComponent(0, -0.125, 0);
    assertEquals(0.125, fluid.getPhase(0).getComponent(0).getNumberOfMolesInPhase());
    assertEquals(0.875, fluid.getTotalNumberOfMoles());
    fluid.addComponent("water", -450.0, "mol/hr", 0);
    assertEquals(0.0, fluid.getPhase(0).getComponent(0).getNumberOfMolesInPhase());
    fluid.addComponent(0, -1.0, 0);
    assertEquals(0.75, fluid.getPhase(1).getComponent(0).getNumberOfMolesInPhase());
    assertEquals(0.75, fluid.getComponent(0).getNumberOfmoles());
    assertEquals(0.75, fluid.getTotalNumberOfMoles());
  }

  /** A single liquid phase can leave the inactive logical index pointing to the active storage slot. */
  @Test
  void repeatedPhaseIndexUpdatesEachPhysicalSlotOnce() {
    SystemInterface fluid = new SystemSrkEos(298.15, 1.0);
    fluid.addComponent("water", 1.0, 1);
    fluid.setMixingRule(2);
    fluid.setNumberOfPhases(1);
    fluid.setPhaseIndex(0, 1);
    fluid.setPhaseIndex(1, 1);

    // Neither direction may read an inactive slot as a second inventory.
    fluid.addLiquidToGas(0.1);
    fluid.addGasToLiquid(0.1);
    fluid.addComponent(0, -0.25, 0);
    assertThrows(IllegalArgumentException.class, () -> fluid.addComponent("water", -0.1, 1));
    assertThrows(IllegalArgumentException.class, () -> fluid.addComponent(0, -0.1, -1));
    assertThrows(IllegalArgumentException.class, () -> fluid.addComponent(0, Double.NaN, 0));
    assertThrows(IllegalArgumentException.class, () -> fluid.addComponent("methane", 1.0, 2));
    assertEquals(1, fluid.getNumberOfComponents());
    assertEquals(0.75, fluid.getTotalNumberOfMoles());
    assertEquals(0.75, fluid.getPhase(0).getComponent(0).getNumberOfMolesInPhase());
    for (int slot = 0; slot < fluid.getMaxNumberOfPhases(); slot++) {
      assertEquals(0.75, fluid.getPhases()[slot].getComponent(0).getNumberOfmoles());
    }

    // A new trace species must also be registered once per slot, even with the repeated mapping.
    fluid.addComponent("methane", 1.0e-16, 0);
    fluid.addComponent("methane", -1.0e-12, 0);
    assertEquals(0.0, fluid.getPhase(0).getComponent("methane").getNumberOfMolesInPhase());
    assertEquals(0.75, fluid.getTotalNumberOfMoles());
    for (int slot = 0; slot < fluid.getMaxNumberOfPhases(); slot++) {
      assertEquals(0.0, fluid.getPhases()[slot].getComponent("methane").getNumberOfmoles());
    }
  }

  /** Numeric mole perturbations must stay in active phases and leave zero and trace inventories intact. */
  @Test
  void numericalDerivativesRestoreSinglePhaseInventory() {
    for (double ethane : new double[] {0.0, 1.0e-16, 0.05}) {
      SystemSrkEos fluid = new SystemSrkEos(310.0, 6.0);
      fluid.addComponent("methane", 1.0);
      fluid.addComponent("ethane", ethane);
      fluid.setMixingRule(2);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.init(1);
      assertEquals(1, fluid.getNumberOfPhases());
      for (int pass = 0; pass < 2; pass++) {
        if (pass == 0) {
          fluid.initNumeric();
        } else {
          fluid.initNumeric(3);
        }
        assertEquals(1.0 + ethane, fluid.getTotalNumberOfMoles(), 1.0e-14);
        assertEquals(ethane, fluid.getComponent("ethane").getNumberOfMolesInPhase(), 1.0e-24 + ethane * 1.0e-12);
        assertTrue(Double.isFinite(fluid.getComponent("ethane").getdfugdn(1)));
      }
    }
  }

  /** An active liquid can reside in storage slot one even though its logical phase number is zero. */
  @Test
  void numericalDerivativeIsStoredOnThePerturbedLiquid() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 1.0);
    fluid.addComponent("n-heptane", 1.0, 1);
    fluid.addComponent("methane", 0.0, 1);
    fluid.setMixingRule(2);
    fluid.setNumberOfPhases(1);
    fluid.setPhaseIndex(0, 1);
    fluid.setPhaseIndex(1, 0);
    fluid.initBeta();
    fluid.init_x_y();
    fluid.init(1);
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(1, fluid.getPhaseIndex(0));
    fluid.getPhase(0).getComponent("methane").setdfugdn(1, Double.NaN);
    fluid.initNumeric();
    assertTrue(Double.isFinite(fluid.getPhase(0).getComponent("methane").getdfugdn(1)));
    assertEquals(0.0, fluid.getPhase(0).getComponent("methane").getNumberOfMolesInPhase(), 1.0e-24);
  }
}
