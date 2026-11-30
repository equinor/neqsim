package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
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
   * The full Newton step of the restored-ion refinement also applies to three-phase splits; the converged split must
   * still have equal fugacities of every molecular component in the gas, oil and aqueous phases.
   */
  @Test
  @DisplayName("gas, oil and brine reach equal fugacities of the molecular components")
  public void gasOilBrineIsEquilibrated() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(313.15, 50.0);
    double sodiumChloride = 10.0 / 90.0 / 0.05844;
    fluid.addComponent("methane", 40.0);
    fluid.addComponent("ethane", 4.0);
    fluid.addComponent("propane", 2.0);
    fluid.addComponent("n-heptane", 4.0);
    fluid.addComponent("nC10", 4.0);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Na+", sodiumChloride);
    fluid.addComponent("Cl-", sodiumChloride);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);

    assertEquals(3, fluid.getNumberOfPhases());
    for (String component : new String[] {"methane", "ethane", "propane", "n-heptane", "water"}) {
      double reference = fluid.getPhase(0).getFugacity(component);
      for (int phase = 1; phase < 3; phase++) {
        assertEquals(reference, fluid.getPhase(phase).getFugacity(component), 1.0e-6 * reference,
            "fugacity of " + component + " in phase " + phase);
      }
    }
  }

  /**
   * Checks the low-pressure trial for He and Morse state HM348-KCL0100 used in the KCl solubility assessment.
   */
  @Test
  void diluteKclFlashRetainsGasPhaseAndConservesEachSpecies() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(348.15, 0.9957685393074743);
    String[] components = {"CO2", "water", "K+", "Cl-"};
    double[] feedMoles = {1.0, 56.13390917313891, 0.100, 0.100};
    for (int component = 0; component < components.length; component++) {
      fluid.addComponent(components[component], feedMoles[component]);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);

    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
    PhaseInterface gas = fluid.getPhase(PhaseType.GAS);
    PhaseInterface aqueous = fluid.getPhase(PhaseType.AQUEOUS);
    assertEquals(1.0, gas.getBeta() + aqueous.getBeta(), 1.0e-12);
    double gasMoleFractionSum = 0.0;
    double aqueousMoleFractionSum = 0.0;
    for (int component = 0; component < components.length; component++) {
      String name = components[component];
      double gasMoles = gas.getComponent(name).getNumberOfMolesInPhase();
      double aqueousMoles = aqueous.getComponent(name).getNumberOfMolesInPhase();
      assertEquals(feedMoles[component], gasMoles + aqueousMoles, 1.0e-10, name + " inventory");
      gasMoleFractionSum += gas.getComponent(name).getx();
      aqueousMoleFractionSum += aqueous.getComponent(name).getx();
      if (gas.getComponent(name).getIonicCharge() == 0) {
        double logFugacityRatio = Math.log(gas.getFugacity(name) / aqueous.getFugacity(name));
        assertEquals(0.0, logFugacityRatio, 1.0e-8, name + " fugacity equilibrium");
      } else {
        assertEquals(0.0, gasMoles, 1.0e-40, name + " in gas");
      }
    }
    assertEquals(1.0, gasMoleFractionSum, 1.0e-12);
    assertEquals(1.0, aqueousMoleFractionSum, 1.0e-12);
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
