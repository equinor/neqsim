package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import neqsim.thermo.ThermodynamicModelTest;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/**
 * Checks staged water-glycol fits on native PR roots without activating bundled parameters.
 *
 * <p>
 * These are numerical consistency and equation-projection tests, not experimental accuracy acceptance. The candidate
 * tuples remain local to independently constructed test fluids.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HuronVidalStagedWaterGlycolTest {
  /** Existing HV finite-difference accuracy; analytic identities retain the checker default. */
  private static final double NUMERICAL_ACCURACY = 1e-6;

  /**
   * Asserts native diagnostics and independent fugacities across order, repeat and changed-state controls.
   *
   * @param glycol glycol name
   * @param candidate whether to install the staged fit in this test fluid only
   * @param gas whether to retain the gas root rather than the liquid root
   * @param fraction glycol mole fraction
   * @param dij glycol-to-water coefficient in kelvin
   * @param dji water-to-glycol coefficient in kelvin
   * @param alpha symmetric nonrandomness coefficient
   * @param expectedGlycol independently calculated initial glycol log fugacity coefficient
   * @param expectedWater independently calculated initial water log fugacity coefficient
   */
  @ParameterizedTest
  @CsvFileSource(resources = "/neqsim/thermo/mixingrule/pr-hv-water-fit/native-projection.csv", numLinesToSkip = 1)
  void stagedRootsRetainNativeConsistency(String glycol, boolean candidate, boolean gas, double fraction, double dij,
      double dji, double alpha, double expectedGlycol, double expectedWater) {
    double[] initial = {expectedGlycol, expectedWater};
    for (boolean reversed : new boolean[] {false, true}) {
      SystemInterface retained = fluid(glycol, candidate, gas, fraction, dij, dji, alpha, reversed);
      for (double[] state : new double[][] {{380.0, 0.7}, {390.0, 0.8}, {380.0, 0.7}}) {
        retained.setTemperature(state[0]);
        retained.setPressure(state[1]);
        retained.init(3);
        assertDiagnostics(retained);
        assertParameters(retained, glycol, dij, dji, alpha);
        double[] values = values(retained, glycol);
        if (state[0] == 380.0) {
          assertArrayEquals(initial, values, 1e-10, "Independent cubic-HV equation projection");
        }
        retained.init(1);
        retained.init(3);
        assertArrayEquals(values, values(retained, glycol), 1e-12, "Repeated initialization");
        SystemInterface fresh = fluid(glycol, candidate, gas, fraction, dij, dji, alpha, reversed);
        fresh.setTemperature(state[0]);
        fresh.setPressure(state[1]);
        fresh.init(3);
        assertArrayEquals(values, values(fresh, glycol), 1e-12, "Fresh versus retained state");
      }
    }
  }

  /**
   * Constructs an ordinary PR binary with an explicitly retained root and no global parameter mutation.
   *
   * @param glycol glycol name
   * @param candidate whether to use the staged local candidate
   * @param gas whether to force the gas root
   * @param fraction glycol mole fraction
   * @param dij glycol-to-water coefficient in kelvin
   * @param dji water-to-glycol coefficient in kelvin
   * @param alpha symmetric nonrandomness coefficient
   * @param reversed whether to insert water first
   * @return configured fluid without initialized derivative caches
   */
  private static SystemInterface fluid(String glycol, boolean candidate, boolean gas, double fraction, double dij,
      double dji, double alpha, boolean reversed) {
    SystemInterface fluid = new SystemPrEos(380.0, 0.7);
    fluid.addComponent(reversed ? "water" : glycol, reversed ? 1.0 - fraction : fraction);
    fluid.addComponent(reversed ? glycol : "water", reversed ? fraction : 1.0 - fraction);
    fluid.setMixingRule(4);
    if (candidate) {
      int first = reversed ? 1 : 0;
      int second = 1 - first;
      for (PhaseInterface phase : fluid.getPhases()) {
        if (phase == null || !(phase.getMixingRule() instanceof HVMixingRulesInterface)) {
          continue;
        }
        HVMixingRulesInterface rule = (HVMixingRulesInterface) phase.getMixingRule();
        rule.setHVDijParameter(first, second, dij);
        rule.setHVDijParameter(second, first, dji);
        rule.setHVDijTParameter(first, second, 0.0);
        rule.setHVDijTParameter(second, first, 0.0);
        rule.setHValphaParameter(first, second, alpha);
        rule.setHValphaParameter(second, first, alpha);
      }
    }
    fluid.setForceSinglePhase(gas ? PhaseType.GAS : PhaseType.OIL);
    return fluid;
  }

  /**
   * Checks the directed coefficients, including the unchanged database-loading baseline without setters.
   *
   * @param fluid initialized binary
   * @param glycol glycol name
   * @param dij expected glycol-to-water coefficient
   * @param dji expected water-to-glycol coefficient
   * @param alpha expected nonrandomness coefficient
   */
  private static void assertParameters(SystemInterface fluid, String glycol, double dij, double dji, double alpha) {
    PhaseInterface phase = fluid.getPhase(0);
    int first = phase.getComponent(glycol).getComponentNumber();
    int second = phase.getComponent("water").getComponentNumber();
    HVMixingRulesInterface rule = (HVMixingRulesInterface) phase.getMixingRule();
    assertEquals(dij, rule.getHVDijParameter(first, second), 0.0);
    assertEquals(dji, rule.getHVDijParameter(second, first), 0.0);
    assertEquals(0.0, rule.getHVDijTParameter(first, second), 0.0);
    assertEquals(0.0, rule.getHVDijTParameter(second, first), 0.0);
    assertEquals(alpha, rule.getHValphaParameter(first, second), 0.0);
  }

  /**
   * Requires returned results from all six existing native checks without changing the checker implementation.
   *
   * @param fluid initialized one-phase fluid
   */
  private static void assertDiagnostics(SystemInterface fluid) {
    assertEquals(1, fluid.getNumberOfPhases());
    ThermodynamicModelTest checker = new ThermodynamicModelTest(fluid);
    assertTrue(checker.checkFugacityCoefficients(), "Residual Gibbs identity");
    assertTrue(checker.checkFugacityCoefficientsDn(), "Gibbs-Duhem identity");
    assertTrue(checker.checkFugacityCoefficientsDn2(), "Symmetric composition Hessian");
    assertTrue(checker.checkFugacityCoefficientsDP(), "Pressure derivative identity");
    assertTrue(checker.checkFugacityCoefficientsDT(), "Temperature derivative identity");
    byte[] snapshot = SerializationUtils.serialize(fluid);
    checker.setMaxError(NUMERICAL_ACCURACY);
    assertTrue(checker.checkNumerically(), "Step-refined independent T/P/mole differences");
    assertArrayEquals(snapshot, SerializationUtils.serialize(fluid), "Checker must preserve its input");
  }

  /**
   * Returns logarithmic coefficients in species order, independent of the fluid insertion order.
   *
   * @param fluid initialized binary
   * @param glycol glycol name
   * @return glycol and water log fugacity coefficients
   */
  private static double[] values(SystemInterface fluid, String glycol) {
    return new double[] {Math.log(fluid.getPhase(0).getComponent(glycol).getFugacityCoefficient()),
        Math.log(fluid.getPhase(0).getComponent("water").getFugacityCoefficient())};
  }
}
