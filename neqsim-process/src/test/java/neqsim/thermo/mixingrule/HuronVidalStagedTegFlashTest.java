package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import neqsim.thermo.ThermodynamicModelTest;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Qualifies complete flashes at independently computed staged TEG-water tie lines, not experimental accuracy.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HuronVidalStagedTegFlashTest {
  /** Staged glycol-to-water coefficient in kelvin; not a bundled parameter. */
  private static final double DIJ = 762.0814061431947;
  /** Staged water-to-glycol coefficient in kelvin; not a bundled parameter. */
  private static final double DJI = -1944.2853043343632;
  /** Shared fixed nonrandomness in the r81 fit. */
  private static final double ALPHA = 0.1967;

  /**
   * Checks a synthetic half-liquid/half-vapor feed at its independent predicted coexistence temperature.
   *
   * @param temperature independently predicted coexistence temperature in kelvin
   * @param pressure absolute pressure in bara
   * @param waterLiquid water liquid mole fraction defining the calibration coordinate
   * @param glycolGas independently predicted TEG vapor mole fraction
   */
  @Tag("slow")
  @ParameterizedTest
  @CsvFileSource(resources = "/neqsim/thermo/mixingrule/pr-hv-water-fit/teg-flash-tielines.csv", numLinesToSkip = 1)
  void completeFlashesPreserveIndependentEndpoints(double temperature, double pressure, double waterLiquid,
      double glycolGas) {
    double glycolLiquid = 1.0 - waterLiquid;
    double glycolFeed = (glycolLiquid + glycolGas) / 2.0;
    double[] expected = {glycolGas, glycolLiquid};
    for (boolean reversed : new boolean[] {false, true}) {
      SystemInterface retained = fluid(temperature, pressure, glycolFeed, reversed);
      ThermodynamicOperations operations = new ThermodynamicOperations(retained);
      operations.TPflash();
      checkCoexistence(retained, glycolFeed, expected);
      operations.TPflash();
      checkCoexistence(retained, glycolFeed, expected);
      retained.setTemperature(temperature + 0.1);
      operations.TPflash();
      retained.init(3);
      checkClosure(retained, glycolFeed);
      retained.setTemperature(temperature);
      operations.TPflash();
      checkCoexistence(retained, glycolFeed, expected);
      SystemInterface fresh = fluid(temperature, pressure, glycolFeed, reversed);
      new ThermodynamicOperations(fresh).TPflash();
      checkCoexistence(fresh, glycolFeed, expected);
      assertArrayEquals(endpoints(retained), endpoints(fresh), 1e-8, "Fresh versus retained full flash");
    }
  }

  /**
   * Constructs a local staged model without forced roots, global database edits or shared/SRK/CPA changes.
   *
   * @param temperature temperature in kelvin
   * @param pressure absolute pressure in bara
   * @param glycolFeed TEG feed mole fraction
   * @param reversed whether to insert water first
   * @return configured, unflashed ordinary PR-HV fluid
   */
  private static SystemInterface fluid(double temperature, double pressure, double glycolFeed, boolean reversed) {
    SystemInterface fluid = new SystemPrEos(temperature, pressure);
    fluid.addComponent(reversed ? "water" : "TEG", reversed ? 1.0 - glycolFeed : glycolFeed);
    fluid.addComponent(reversed ? "TEG" : "water", reversed ? glycolFeed : 1.0 - glycolFeed);
    fluid.setMixingRule(4);
    int first = reversed ? 1 : 0;
    int second = 1 - first;
    for (PhaseInterface phase : fluid.getPhases()) {
      if (phase == null || !(phase.getMixingRule() instanceof HVMixingRulesInterface)) {
        continue;
      }
      HVMixingRulesInterface rule = (HVMixingRulesInterface) phase.getMixingRule();
      rule.setHVDijParameter(first, second, DIJ);
      rule.setHVDijParameter(second, first, DJI);
      rule.setHVDijTParameter(first, second, 0.0);
      rule.setHVDijTParameter(second, first, 0.0);
      rule.setHValphaParameter(first, second, ALPHA);
      rule.setHValphaParameter(second, first, ALPHA);
    }
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Checks both independent endpoints and all six native diagnostics at an unforced coexistence solution.
   *
   * @param fluid flashed fluid
   * @param glycolFeed TEG feed mole fraction
   * @param expected independent vapor and liquid TEG fractions
   */
  private static void checkCoexistence(SystemInterface fluid, double glycolFeed, double[] expected) {
    fluid.init(3);
    assertEquals(2, fluid.getNumberOfPhases(), "Independent tie line must be recovered without a forced root");
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    checkClosure(fluid, glycolFeed);
    assertArrayEquals(expected, endpoints(fluid), 1e-8,
        "Endpoint accuracy is numerical, not an experimental acceptance tolerance");
    ThermodynamicModelTest checker = new ThermodynamicModelTest(fluid);
    assertTrue(checker.checkFugacityCoefficients());
    assertTrue(checker.checkFugacityCoefficientsDn());
    assertTrue(checker.checkFugacityCoefficientsDn2());
    assertTrue(checker.checkFugacityCoefficientsDP());
    assertTrue(checker.checkFugacityCoefficientsDT());
    checker.setMaxError(1e-6);
    assertTrue(checker.checkNumerically(), "Established HV finite-difference accuracy");
  }

  /**
   * Checks component inventory, composition/phase normalization and interphase fugacity independently.
   *
   * @param fluid initialized equilibrium fluid
   * @param glycolFeed TEG feed mole fraction
   */
  private static void checkClosure(SystemInterface fluid, double glycolFeed) {
    double betaSum = 0.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      betaSum += fluid.getBeta(phase);
      assertTrue(fluid.getBeta(phase) >= 0.0 && fluid.getBeta(phase) <= 1.0);
      double sum = 0.0;
      for (int component = 0; component < 2; component++) {
        double fraction = fluid.getPhase(phase).getComponent(component).getx();
        assertTrue(Double.isFinite(fraction) && fraction > 0.0 && fraction <= 1.0);
        sum += fraction;
        double first = fluid.getPhase(0).getComponent(component).getx()
            * fluid.getPhase(0).getComponent(component).getFugacityCoefficient();
        double current = fraction * fluid.getPhase(phase).getComponent(component).getFugacityCoefficient();
        assertEquals(0.0, Math.log(first / current), 1e-8, "Interphase log-fugacity equality");
      }
      assertEquals(1.0, sum, 1e-12);
    }
    assertEquals(1.0, betaSum, 1e-12);
    for (String name : new String[] {"TEG", "water"}) {
      double inventory = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        inventory += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent(name).getx();
      }
      assertEquals("TEG".equals(name) ? glycolFeed : 1.0 - glycolFeed, inventory, 1e-10);
    }
  }

  /**
   * Returns TEG vapor and liquid mole fractions in a fixed semantic order.
   *
   * @param fluid flashed two-phase fluid
   * @return TEG vapor and liquid fractions
   */
  private static double[] endpoints(SystemInterface fluid) {
    double gas = fluid.getPhase(PhaseType.GAS).getComponent("TEG").getx();
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      if (fluid.getPhase(phase).getType() != PhaseType.GAS) {
        return new double[] {gas, fluid.getPhase(phase).getComponent("TEG").getx()};
      }
    }
    throw new IllegalStateException("Missing liquid phase");
  }
}
