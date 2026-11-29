package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * The multiphase flash must leave the molecular components at equal fugacity after the ions are returned to the aqueous
 * phase, also with divalent ions and with the hydrate check enabled.
 */
public class TPmultiflashConfinedIonTest extends neqsim.NeqSimTest {
  /**
   * The aqueous fugacity coefficient of Ca2+ is 1e-200 to 1e-305. Its reciprocal squared overflowed in the
   * phase-fraction Hessian and the flash kept the salt-free split (CO2: 40.5 bara in the CO2 phase, 70.5 bara in the
   * brine for CPA-MM).
   */
  @Test
  @DisplayName("brine with calcium and liquid CO2 reaches equal fugacities")
  public void divalentIonBrineIsEquilibrated() {
    SystemInterface[] fluids = {new SystemElectrolyteCPAMM(275.0, 200.0),
        new SystemElectrolyteCPAstatoil(275.0, 200.0)};
    for (SystemInterface fluid : fluids) {
      fluid.addComponent("CO2", 8.8);
      fluid.addComponent("water", 48.9);
      fluid.addComponent("Na+", 1.487);
      fluid.addComponent("Ca++", 0.2334);
      fluid.addComponent("Mg++", 0.04);
      fluid.addComponent("Cl-", 1.487 + 2.0 * 0.2334 + 2.0 * 0.04);
      fluid.setMixingRule(10);
      fluid.setMultiPhaseCheck(true);
      new ThermodynamicOperations(fluid).TPflash();
      assertEqualFugacities(fluid, fluid.getModelName());
    }
  }

  /**
   * With the hydrate check enabled the flash skipped the re-equilibration (CO2: 30.7 against 59.9 bara for CPA-MM),
   * which lowered the hydrate temperature of brines with a liquid CO2 phase by 2 to 4 K.
   */
  @Test
  @DisplayName("hydrate-check flash of brine with liquid CO2 reaches equal fugacities")
  public void hydrateCheckFlashIsEquilibrated() {
    SystemInterface[] fluids = {new SystemElectrolyteCPAMM(272.0, 100.0),
        new SystemElectrolyteCPAstatoil(272.0, 100.0)};
    for (SystemInterface fluid : fluids) {
      double sodiumChloride = 15.0 / 85.0 / 0.05844;
      fluid.addComponent("CO2", 10.0);
      fluid.addComponent("water", 55.508);
      fluid.addComponent("Na+", sodiumChloride);
      fluid.addComponent("Cl-", sodiumChloride);
      fluid.setMixingRule(10);
      fluid.setMultiPhaseCheck(true);
      fluid.setHydrateCheck(true);
      new ThermodynamicOperations(fluid).TPflash();
      assertEqualFugacities(fluid, fluid.getModelName() + " with hydrate check");
    }
  }

  /**
   * Assert a two-phase split with an aqueous phase, equal CO2 and water fugacities and conserved sodium.
   *
   * @param fluid flashed fluid
   * @param label text for the failure message
   */
  private static void assertEqualFugacities(SystemInterface fluid, String label) {
    assertEquals(2, fluid.getNumberOfPhases(), label);
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS), label);
    for (String component : new String[] {"CO2", "water"}) {
      double first = fluid.getPhase(0).getFugacity(component);
      double second = fluid.getPhase(1).getFugacity(component);
      assertEquals(first, second, 1.0e-6 * first, label + ": fugacity of " + component);
    }
    double sodium = 0.0;
    for (int phase = 0; phase < 2; phase++) {
      sodium += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent("Na+").getx();
    }
    assertEquals(fluid.getPhase(0).getComponent("Na+").getz(), sodium, 1.0e-9, label + ": sodium balance");
  }
}
