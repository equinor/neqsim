package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.amines.AmineSystem;

/**
 * Regression for the reaction-only final pass reported in issue #5950.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ReactiveAmineFlashTest {
  /**
   * Check both sets of equilibrium equations and the original feed inventory.
   *
   * @param concentration MDEA mass fraction on a CO2-free basis
   * @param loading moles of CO2 per mole of MDEA
   * @param phases expected number of phases
   */
  @ParameterizedTest
  @CsvSource({"0.50,0.40,2", "0.50,0.20,2", "0.30,0.10,2", "0.50,0.02,1"})
  void returnsCoupledEquilibrium(double concentration, double loading, int phases) {
    AmineSystem amine = new AmineSystem(AmineSystem.AmineType.MDEA, 313.15, 1.01325);
    amine.setAmineConcentration(concentration);
    amine.setCO2Loading(loading);
    Map<String, Double> feed = elements(amine.createSystem());
    SystemInterface fluid = amine.runTPflash();
    assertEquals(phases, fluid.getNumberOfPhases());
    PhaseInterface aqueous = fluid.getPhase(phases - 1);
    assertEquals(PhaseType.AQUEOUS, aqueous.getType());
    assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2.0e-6);
    assertEquals(0.0, fluid.getChemicalReactionOperations().getReactivePhaseChargeMoles(), 1.0e-10);
    Map<String, Double> product = elements(fluid);
    feed.forEach((name, amount) -> assertEquals(amount, product.get(name), 1.0e-9, name));
    double beta = 0.0;
    for (int phase = 0; phase < phases; phase++) {
      beta += fluid.getBeta(phase);
    }
    assertEquals(1.0, beta, 1.0e-12);
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface liquid = aqueous.getComponent(i);
      double amount = liquid.getNumberOfMolesInPhase();
      if (phases == 2) {
        PhaseInterface gas = fluid.getPhase(0);
        assertEquals(PhaseType.GAS, gas.getType());
        ComponentInterface vapor = gas.getComponent(i);
        amount += vapor.getNumberOfMolesInPhase();
        if (liquid.isIsIon()) {
          assertEquals(0.0, vapor.getx(), 1.0e-40);
        } else {
          double ratio = liquid.getFugacityCoefficient() / vapor.getFugacityCoefficient();
          assertEquals(0.0, Math.log(gas.getFugacity(i) / aqueous.getFugacity(i)), 1.0e-8, liquid.getName());
          assertEquals(0.0, Math.log(vapor.getK() / ratio), 1.0e-8);
          assertEquals(vapor.getK(), liquid.getK(), 0.0);
        }
      }
      assertEquals(amount, liquid.getNumberOfmoles(), 1.0e-10, liquid.getName());
      assertEquals(amount / fluid.getTotalNumberOfMoles(), liquid.getz(), 1.0e-10);
    }
  }

  /**
   * Count atoms from overall species amounts independently of the last aqueous reaction step.
   *
   * @param fluid feed or product
   * @return mol of each element
   */
  private static Map<String, Double> elements(SystemInterface fluid) {
    Map<String, Double> totals = new HashMap<>();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getPhase(0).getComponent(i);
      for (String name : component.getElements().getElementNames()) {
        double atoms = component.getElements().getNumberOfElements(name);
        totals.merge(name, atoms * component.getNumberOfmoles(), Double::sum);
      }
    }
    return totals;
  }
}
