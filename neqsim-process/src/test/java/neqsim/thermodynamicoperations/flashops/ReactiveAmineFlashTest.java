package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.ReactiveAmineFlash;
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
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param phases expected number of phases
   */
  @ParameterizedTest
  @CsvSource({"0.50,0.40,313.15,1.01325,2", "0.50,0.20,313.15,1.01325,2", "0.30,0.10,313.15,1.01325,2",
      "0.50,0.02,313.15,1.01325,1", "0.50,0.04,313.15,1.01325,1", "0.50,0.05,313.15,1.01325,2",
      "0.50,0.10,313.15,2.0,2", "0.50,0.40,303.15,1.01325,2", "0.50,0.40,323.15,1.01325,2"})
  void returnsCoupledEquilibrium(double concentration, double loading, double temperature, double pressure,
      int phases) {
    AmineSystem amine = new AmineSystem(AmineSystem.AmineType.MDEA, temperature, pressure);
    amine.setAmineConcentration(concentration);
    amine.setCO2Loading(loading);
    Map<String, Double> feed = elements(amine.createSystem());
    assertEquilibrium(amine.runTPflash(), phases, feed);
  }

  /**
   * Reuse the live system across a pressure cycle. At loading 0.05 the gas disappears and returns. At loading 0.02 even
   * a vanishing trial can select a dense root. Neither case may lose the original carbon inventory.
   *
   * @param loading mol CO2 per mol MDEA
   * @param initialPhases phase count at atmospheric pressure
   */
  @ParameterizedTest
  @CsvSource({"0.02,1", "0.05,2"})
  void pressureCyclePreservesFeed(double loading, int initialPhases) {
    AmineSystem amine = new AmineSystem(AmineSystem.AmineType.MDEA, 313.15, 1.01325);
    amine.setAmineConcentration(0.50);
    amine.setCO2Loading(loading);
    Map<String, Double> feed = elements(amine.createSystem());
    SystemInterface fluid = amine.runTPflash();
    assertEquilibrium(fluid, initialPhases, feed);
    double initialBeta = fluid.getBeta(0);
    assertEquilibrium(amine.runTPflash(), initialPhases, feed);
    fluid.setPressure(5.0);
    assertEquilibrium(amine.runTPflash(), 1, feed);
    fluid.setPressure(1.01325);
    assertEquilibrium(amine.runTPflash(), initialPhases, feed);
    assertEquals(initialBeta, fluid.getBeta(0), 1.0e-9);
  }

  /** The constrained K projection omits the pressure ratio and must not run at unequal phase pressures. */
  @Test
  void requiresEqualPhasePressures() {
    AmineSystem amine = new AmineSystem(AmineSystem.AmineType.MDEA, 313.15, 1.01325);
    amine.setAmineConcentration(0.50);
    amine.setCO2Loading(0.40);
    SystemInterface fluid = amine.runTPflash();
    assertTrue(ReactiveAmineFlash.appliesTo(fluid));
    fluid.getPhase(1).setPressure(1.05);
    assertFalse(ReactiveAmineFlash.appliesTo(fluid));
  }

  /**
   * Time fresh flashes, excluding system construction. Keep equilibrium checks outside the timer and report a median
   * instead of imposing hardware-dependent wall-clock limits.
   *
   * @param concentration CO2-free amine mass fraction
   * @param loading mol CO2 per mol MDEA
   * @param phases expected number of phases
   * @param reporter JUnit benchmark output
   */
  @Tag("benchmark")
  @ParameterizedTest
  @CsvSource({"0.50,0.40,2", "0.50,0.20,2", "0.30,0.10,2", "0.50,0.02,1"})
  void medianFlashTime(double concentration, double loading, int phases, TestReporter reporter) {
    long[] elapsed = new long[15];
    for (int sample = -8; sample < elapsed.length; sample++) {
      AmineSystem amine = new AmineSystem(AmineSystem.AmineType.MDEA, 313.15, 1.01325);
      amine.setAmineConcentration(concentration);
      amine.setCO2Loading(loading);
      Map<String, Double> feed = elements(amine.createSystem());
      long start = System.nanoTime();
      SystemInterface fluid = amine.runTPflash();
      long duration = System.nanoTime() - start;
      assertEquilibrium(fluid, phases, feed);
      if (sample >= 0) {
        elapsed[sample] = duration;
      }
    }
    Arrays.sort(elapsed);
    reporter.publishEntry("Median MDEA flash time (ms)", Double.toString(elapsed[elapsed.length / 2] * 1.0e-6));
  }

  /**
   * Verify both equilibria and the independent feed balance at the returned state.
   *
   * @param fluid flash result
   * @param phases expected number of phases
   * @param feed atomic inventories in mol before any flash
   */
  private static void assertEquilibrium(SystemInterface fluid, int phases, Map<String, Double> feed) {
    assertEquals(phases, fluid.getNumberOfPhases());
    PhaseInterface aqueous = fluid.getPhase(phases - 1);
    assertEquals(PhaseType.AQUEOUS, aqueous.getType());
    assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2.0e-6);
    assertEquals(0.0, fluid.getChemicalReactionOperations().getReactivePhaseChargeMoles(), 1.0e-10);
    assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteElementBalanceResidual() <= 1.0e-9);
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
