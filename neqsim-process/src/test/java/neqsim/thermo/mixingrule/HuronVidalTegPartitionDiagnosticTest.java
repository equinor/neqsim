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

/**
 * Reproduces ordinary PR-HV chemical potentials at retained water-TEG phase coordinates.
 *
 * <p>
 * The existing transcription of Mostafazadeh et al. (2009), DOI 10.1021/je800675u, reports both water mole fractions at
 * 85 kPa. Its primary images and measurement uncertainties remain unadmitted. These cases check native equations
 * against independent calculations, not experimental acceptance. Nonzero measured-state fugacity differences must
 * remain visible; no flash moves the reported coordinates to hide that discrepancy. The staged candidate is local to
 * each test fluid and never added to the interaction database.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HuronVidalTegPartitionDiagnosticTest {
  /**
   * Checks independent phase coefficients and the signed model/data discrepancy in both insertion orders.
   *
   * @param sourceRow one-based retained measurement row
   * @param candidate whether to install the staged two-D candidate locally
   * @param temperature reported temperature in kelvin
   * @param pressure reported absolute pressure in bara
   * @param waterLiquid reported liquid water mole fraction
   * @param waterVapor reported vapor water mole fraction
   * @param dij TEG-to-water coefficient in kelvin
   * @param dji water-to-TEG coefficient in kelvin
   * @param alpha symmetric nonrandomness coefficient
   * @param liquidTeg independent liquid TEG log fugacity coefficient
   * @param liquidWater independent liquid water log fugacity coefficient
   * @param vaporTeg independent vapor TEG log fugacity coefficient
   * @param vaporWater independent vapor water log fugacity coefficient
   * @param ratioTeg independent signed TEG log fugacity ratio
   * @param ratioWater independent signed water log fugacity ratio
   */
  @Tag("slow")
  @ParameterizedTest
  @CsvFileSource(resources = "/neqsim/thermo/mixingrule/pr-hv-water-fit/teg-partition-native.csv", numLinesToSkip = 1)
  void retainedCoordinatesExposePartitionDiscrepancy(int sourceRow, boolean candidate, double temperature,
      double pressure, double waterLiquid, double waterVapor, double dij, double dji, double alpha, double liquidTeg,
      double liquidWater, double vaporTeg, double vaporWater, double ratioTeg, double ratioWater) {
    assertTrue(sourceRow >= 1 && sourceRow <= 18);
    assertEquals(0.85, pressure, 0.0);
    for (boolean reversed : new boolean[] {false, true}) {
      double[] liquid = phase(candidate, temperature, pressure, waterLiquid, dij, dji, alpha, false, reversed);
      double[] vapor = phase(candidate, temperature, pressure, waterVapor, dij, dji, alpha, true, reversed);
      assertArrayEquals(new double[] {liquidTeg, liquidWater}, liquid, 1e-10, "Independent liquid equation");
      assertArrayEquals(new double[] {vaporTeg, vaporWater}, vapor, 1e-10, "Independent vapor equation");
      assertEquals(ratioTeg, Math.log((1.0 - waterLiquid) / (1.0 - waterVapor)) + liquid[0] - vapor[0], 1e-10,
          "Signed TEG model/data residual, not a solved-flash residual");
      assertEquals(ratioWater, Math.log(waterLiquid / waterVapor) + liquid[1] - vapor[1], 1e-10,
          "Signed water model/data residual, not an accuracy pass");
    }
  }

  /**
   * Evaluates a reported phase and checks fresh, repeated and changed-state initialization.
   *
   * @param candidate whether to use the local staged coefficients
   * @param temperature reported temperature in kelvin
   * @param pressure reported absolute pressure in bara
   * @param water water mole fraction of this phase
   * @param dij TEG-to-water coefficient in kelvin
   * @param dji water-to-TEG coefficient in kelvin
   * @param alpha symmetric nonrandomness coefficient
   * @param gas whether to retain the vapor root
   * @param reversed whether to insert water first
   * @return TEG and water log fugacity coefficients in fixed semantic order
   */
  private static double[] phase(boolean candidate, double temperature, double pressure, double water, double dij,
      double dji, double alpha, boolean gas, boolean reversed) {
    SystemInterface retained = fluid(candidate, temperature, pressure, water, dij, dji, alpha, gas, reversed);
    retained.init(3);
    diagnostics(retained);
    double[] initial = values(retained);
    retained.init(1);
    retained.init(3);
    assertArrayEquals(initial, values(retained), 1e-12, "Repeated initialization");
    retained.setTemperature(temperature + 0.1);
    retained.init(3);
    diagnostics(retained);
    SystemInterface fresh = fluid(candidate, temperature + 0.1, pressure, water, dij, dji, alpha, gas, reversed);
    fresh.init(3);
    assertArrayEquals(values(fresh), values(retained), 1e-12, "Changed state versus fresh fluid");
    retained.setTemperature(temperature);
    retained.init(3);
    assertArrayEquals(initial, values(retained), 1e-12, "Restored state");
    return initial;
  }

  /**
   * Constructs an ordinary PR fixed-root binary without mutating shared database records.
   *
   * @param candidate whether to use the staged tuple
   * @param temperature temperature in kelvin
   * @param pressure absolute pressure in bara
   * @param water phase water mole fraction
   * @param dij TEG-to-water coefficient in kelvin
   * @param dji water-to-TEG coefficient in kelvin
   * @param alpha symmetric nonrandomness coefficient
   * @param gas whether to retain a gas root
   * @param reversed whether to insert water first
   * @return configured uninitialized fixed-root fluid
   */
  private static SystemInterface fluid(boolean candidate, double temperature, double pressure, double water, double dij,
      double dji, double alpha, boolean gas, boolean reversed) {
    SystemInterface fluid = new SystemPrEos(temperature, pressure);
    fluid.addComponent(reversed ? "water" : "TEG", reversed ? water : 1.0 - water);
    fluid.addComponent(reversed ? "TEG" : "water", reversed ? 1.0 - water : water);
    fluid.setMixingRule(4);
    int first = reversed ? 1 : 0;
    int second = 1 - first;
    for (PhaseInterface phase : fluid.getPhases()) {
      if (phase == null || !(phase.getMixingRule() instanceof HVMixingRulesInterface)) {
        continue;
      }
      HVMixingRulesInterface rule = (HVMixingRulesInterface) phase.getMixingRule();
      if (candidate) {
        rule.setHVDijParameter(first, second, dij);
        rule.setHVDijParameter(second, first, dji);
        rule.setHVDijTParameter(first, second, 0.0);
        rule.setHVDijTParameter(second, first, 0.0);
        rule.setHValphaParameter(first, second, alpha);
        rule.setHValphaParameter(second, first, alpha);
      }
      assertEquals(dij, rule.getHVDijParameter(first, second), 0.0);
      assertEquals(dji, rule.getHVDijParameter(second, first), 0.0);
      assertEquals(alpha, rule.getHValphaParameter(first, second), 0.0);
    }
    fluid.setForceSinglePhase(gas ? PhaseType.GAS : PhaseType.OIL);
    return fluid;
  }

  /**
   * Asserts returned native checks at the existing HV diagnostic accuracies.
   *
   * @param fluid initialized single-phase fluid
   */
  private static void diagnostics(SystemInterface fluid) {
    assertEquals(1, fluid.getNumberOfPhases());
    ThermodynamicModelTest checker = new ThermodynamicModelTest(fluid);
    assertTrue(checker.checkFugacityCoefficients());
    assertTrue(checker.checkFugacityCoefficientsDn());
    assertTrue(checker.checkFugacityCoefficientsDn2());
    assertTrue(checker.checkFugacityCoefficientsDP());
    assertTrue(checker.checkFugacityCoefficientsDT());
    checker.setMaxError(1e-6);
    assertTrue(checker.checkNumerically(), "Refined native T/P/mole differences");
  }

  /**
   * Returns phase coefficients in TEG/water order independently of insertion order.
   *
   * @param fluid initialized fixed-root fluid
   * @return logarithmic TEG and water fugacity coefficients
   */
  private static double[] values(SystemInterface fluid) {
    return new double[] {fluid.getPhase(0).getComponent("TEG").getLogFugacityCoefficient(),
        fluid.getPhase(0).getComponent("water").getLogFugacityCoefficient()};
  }
}
