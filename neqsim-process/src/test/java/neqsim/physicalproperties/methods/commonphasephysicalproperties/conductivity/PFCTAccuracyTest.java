package neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Comprehensive accuracy test for PFCT thermal conductivity method. Compares against NIST WebBook reference data (Huber
 * et al. correlations).
 *
 * <p>
 * Expected accuracy for PFCT corresponding states method:
 * </p>
 * <ul>
 * <li>Methane (reference substance): 2-8% for gas, 6-8% for liquid</li>
 * <li>Light HC gases (ethane, propane): 10-17% overprediction (known limitation)</li>
 * <li>Liquid alkanes: 10-12% underprediction (EOS density effects)</li>
 * <li>Non-hydrocarbons (N2, CO2): 4-12%</li>
 * </ul>
 *
 * @author esol
 */
public class PFCTAccuracyTest {
  private static final Logger logger = LogManager.getLogger(PFCTAccuracyTest.class);

  private double getConductivity(SystemInterface system, int phaseIdx) {
    return system.getPhase(phaseIdx).getPhysicalProperties().getConductivity();
  }

  private int findLiquidPhase(SystemInterface system) {
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      String phType = system.getPhase(i).getType().toString();
      if (phType.contains("LIQUID") || phType.contains("OIL")) {
        return i;
      }
    }
    return -1;
  }

  /**
   * PFCT methane gas at 300 K, various pressures. Since methane is the reference substance, PFCT should be most
   * accurate here.
   */
  @Test
  void testPFCTMethaneGasPressureSeries() {
    double[][] cases = {{300.0, 1.0, 0.03437}, {300.0, 10.0, 0.03530}, {300.0, 50.0, 0.03823}, {300.0, 100.0, 0.04436},
        {300.0, 200.0, 0.05915}};

    logger.info("\n=== PFCT Methane Gas at 300 K ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-12s %-10s%n", "P(bar)", "PFCT", "NIST", "Error%");

    for (double[] c : cases) {
      SystemInterface system = new SystemSrkEos(c[0], c[1]);
      system.addComponent("methane", 1.0);
      system.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(system);
      ops.TPflash();
      system.initProperties();

      double lambda = getConductivity(system, 0);
      double nist = c[2];
      double errPct = (lambda - nist) / nist * 100.0;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.0f %-12.5f %-12.5f %-10.1f%n", c[1], lambda, nist,
          errPct);

      assertEquals(nist, lambda, nist * 0.10, "CH4 at 300K/" + c[1] + "bar: PFCT=" + lambda + " vs NIST=" + nist);
    }
  }

  /**
   * PFCT methane gas temperature series at 1 bar.
   */
  @Test
  void testPFCTMethaneGasTemperatureSeries() {
    double[][] cases = {{200.0, 1.0, 0.02168}, {250.0, 1.0, 0.02809}, {300.0, 1.0, 0.03437}, {350.0, 1.0, 0.04042},
        {400.0, 1.0, 0.04624}};

    logger.info("\n=== PFCT Methane Gas Temperature Series at 1 bar ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-12s %-10s%n", "T(K)", "PFCT", "NIST", "Error%");

    for (double[] c : cases) {
      SystemInterface system = new SystemSrkEos(c[0], c[1]);
      system.addComponent("methane", 1.0);
      system.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(system);
      ops.TPflash();
      system.initProperties();

      double lambda = getConductivity(system, 0);
      double nist = c[2];
      double errPct = (lambda - nist) / nist * 100.0;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.0f %-12.5f %-12.5f %-10.1f%n", c[0], lambda, nist,
          errPct);

      assertEquals(nist, lambda, nist * 0.10, "CH4 at " + c[0] + "K/1bar: PFCT=" + lambda + " vs NIST=" + nist);
    }
  }

  /**
   * PFCT methane liquid at cryogenic conditions.
   */
  @Test
  void testPFCTMethaneLiquid() {
    logger.info("\n=== PFCT Methane Liquid ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-8s %-12s %-12s %-10s%n", "T(K)", "P(bar)", "PFCT",
        "NIST", "Error%");

    double[][] cases = {{120.0, 10.0, 0.1857}, {120.0, 50.0, 0.1890}, {110.0, 10.0, 0.1996}};

    for (double[] c : cases) {
      SystemInterface system = new SystemSrkEos(c[0], c[1]);
      system.addComponent("methane", 1.0);
      system.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(system);
      ops.TPflash();
      system.initProperties();

      int liqIdx = findLiquidPhase(system);
      assertTrue(liqIdx >= 0, "Should find liquid phase for CH4 at " + c[0] + "K/" + c[1] + "bar");

      double lambda = getConductivity(system, liqIdx);
      double nist = c[2];
      double errPct = (lambda - nist) / nist * 100.0;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.0f %-8.0f %-12.5f %-12.5f %-10.1f%n", c[0], c[1], lambda,
          nist, errPct);

      assertEquals(nist, lambda, nist * 0.15,
          "CH4 liquid at " + c[0] + "K/" + c[1] + "bar: PFCT=" + lambda + " vs NIST=" + nist);
    }
  }

  /**
   * PFCT pure HC gases at 300 K, 1 bar. Known systematic overprediction that increases with molecular weight: ethane
   * ~16%, propane ~22%, n-butane ~30%. This is a fundamental limitation of corresponding states with methane reference
   * for dilute gas conductivity.
   */
  @Test
  void testPFCTPureGases() {
    logger.info("\n=== PFCT Pure Gases at 300 K, 1 bar ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-12s %-12s %-10s%n", "Component", "PFCT", "NIST",
        "Error%");

    String[] names = {"ethane", "propane", "n-butane"};
    double[] nistValues = {0.02122, 0.01787, 0.01589};
    // Tolerance increases with MW: ethane 20%, propane 25%, butane 35%
    double[] tolerances = {0.20, 0.25, 0.35};

    for (int k = 0; k < names.length; k++) {
      SystemInterface system = new SystemSrkEos(300.0, 1.0);
      system.addComponent(names[k], 1.0);
      system.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(system);
      ops.TPflash();
      system.initProperties();

      double lambda = getConductivity(system, 0);
      double nist = nistValues[k];
      double errPct = (lambda - nist) / nist * 100.0;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-12.5f %-12.5f %-10.1f%n", names[k], lambda, nist,
          errPct);

      assertEquals(nist, lambda, nist * tolerances[k], names[k] + " at 300K/1bar: PFCT=" + lambda + " vs NIST=" + nist);
    }
  }

  /**
   * PFCT non-hydrocarbon gases at 300 K, 1 bar.
   */
  @Test
  void testPFCTNonHydrocarbonGases() {
    logger.info("\n=== PFCT Non-hydrocarbon Gases at 300 K, 1 bar ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-12s %-12s %-10s%n", "Component", "PFCT", "NIST",
        "Error%");

    String[] names = {"nitrogen", "CO2"};
    double[] nistValues = {0.02583, 0.01662};

    for (int k = 0; k < names.length; k++) {
      SystemInterface system = new SystemSrkEos(300.0, 1.0);
      system.addComponent(names[k], 1.0);
      system.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(system);
      ops.TPflash();
      system.initProperties();

      double lambda = getConductivity(system, 0);
      double nist = nistValues[k];
      double errPct = (lambda - nist) / nist * 100.0;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-12.5f %-12.5f %-10.1f%n", names[k], lambda, nist,
          errPct);

      assertEquals(nist, lambda, nist * 0.15, names[k] + " at 300K/1bar: PFCT=" + lambda + " vs NIST=" + nist);
    }
  }

  /**
   * PFCT liquid alkanes at 300 K, 10 bar. Known systematic underprediction (~10-12%).
   */
  @Test
  void testPFCTLiquidAlkanes() {
    logger.info("\n=== PFCT Liquid Alkanes at 300 K, 10 bar ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-12s %-12s %-10s%n", "Component", "PFCT", "NIST",
        "Error%");

    String[] names = {"n-pentane", "n-hexane", "n-heptane", "n-octane"};
    double[] nistValues = {0.1127, 0.1191, 0.1232, 0.1274};

    for (int k = 0; k < names.length; k++) {
      SystemInterface system = new SystemSrkEos(300.0, 10.0);
      system.addComponent(names[k], 1.0);
      system.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(system);
      ops.TPflash();
      system.initProperties();

      int liqIdx = findLiquidPhase(system);
      assertTrue(liqIdx >= 0, "Should find liquid phase for " + names[k]);

      double lambda = getConductivity(system, liqIdx);
      double nist = nistValues[k];
      double errPct = (lambda - nist) / nist * 100.0;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-12.5f %-12.5f %-10.1f%n", names[k], lambda, nist,
          errPct);

      assertEquals(nist, lambda, nist * 0.15, names[k] + " liquid at 300K/10bar: PFCT=" + lambda + " vs NIST=" + nist);
    }
  }

  /**
   * PFCT for natural gas mixture. Checks monotonic increase with pressure.
   */
  @Test
  void testPFCTNaturalGasMixturePressureSeries() {
    logger.info("\n=== PFCT Natural Gas Mixture at 300 K ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s%n", "P(bar)", "PFCT");

    double[] pressures = {1.0, 10.0, 50.0, 100.0, 200.0};
    double prevLambda = 0;

    for (double p : pressures) {
      SystemInterface system = new SystemSrkEos(300.0, p);
      system.addComponent("methane", 0.85);
      system.addComponent("ethane", 0.07);
      system.addComponent("propane", 0.03);
      system.addComponent("n-butane", 0.01);
      system.addComponent("nitrogen", 0.03);
      system.addComponent("CO2", 0.01);
      system.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(system);
      ops.TPflash();
      system.initProperties();

      double lambda = getConductivity(system, 0);
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.0f %-12.5f%n", p, lambda);

      assertTrue(lambda > 0.01 && lambda < 0.15, "Conductivity out of range at P=" + p + ": " + lambda);

      if (p > 1.0) {
        assertTrue(lambda >= prevLambda * 0.98, "Conductivity should not decrease with pressure: P=" + p);
      }
      prevLambda = lambda;
    }
  }

  /**
   * PFCT high-temperature methane against CoolProp (Friend, Ely and Ingham 1989).
   */
  @Test
  void testPFCTMethaneHighTemperature() {
    logger.info("\n=== PFCT Methane High Temperature ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-12s %-10s%n", "T(K)", "PFCT", "NIST", "Error%");

    double[][] cases = {{500.0, 1.0, 0.0685}, {600.0, 1.0, 0.0889}};

    for (double[] c : cases) {
      SystemInterface system = new SystemSrkEos(c[0], c[1]);
      system.addComponent("methane", 1.0);
      system.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(system);
      ops.TPflash();
      system.initProperties();

      double lambda = getConductivity(system, 0);
      double nist = c[2];
      double errPct = (lambda - nist) / nist * 100.0;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.0f %-12.5f %-12.5f %-10.1f%n", c[0], lambda, nist,
          errPct);

      assertEquals(nist, lambda, nist * 0.07, "CH4 high-T at " + c[0] + "K: PFCT=" + lambda + " vs NIST=" + nist);
    }
  }

  /**
   * NeqSim-Colab issue 789: light gases are scaled to methane far above its critical temperature. References from
   * CoolProp, for mixtures combined with the Wassiljewa equation.
   */
  @Test
  void lightAndHotGasesFollowTheReference() {
    assertGas(0.0258, 0.05, 25.0, 1.0, "nitrogen", 1.0);
    assertGas(0.0373, 0.05, 200.0, 1.0, "nitrogen", 1.0);
    assertGas(0.0489, 0.05, 400.0, 1.0, "nitrogen", 1.0);
    assertGas(0.0437, 0.05, 200.0, 200.0, "nitrogen", 1.0);
    assertGas(0.0530, 0.05, 400.0, 200.0, "nitrogen", 1.0);
    assertGas(0.0496, 0.05, 400.0, 1.0, "nitrogen", 0.79, "oxygen", 0.21);
    assertGas(0.0497, 0.06, 400.0, 1.0, "nitrogen", 0.76, "CO2", 0.04, "water", 0.08, "oxygen", 0.12);
    assertGas(0.0515, 0.05, 25.0, 1.0, "hydrogen", 0.2, "methane", 0.8);
    assertGas(0.0861, 0.05, 25.0, 1.0, "hydrogen", 0.5, "methane", 0.5);
    assertGas(0.1596, 0.10, 25.0, 1.0, "hydrogen", 0.9, "methane", 0.1);
    assertGas(0.1722, 0.10, 25.0, 1.0, "hydrogen", 0.95, "methane", 0.05);
    assertGas(0.1804, 0.10, 200.0, 1.0, "hydrogen", 0.75, "nitrogen", 0.25);
  }

  /** The dilute part changes method between 400 and 500 K for methane, and with the hydrogen content. */
  @Test
  void theChangeOfMethodIsGradual() {
    double previous = 0.0;
    for (double celsius = 20.0; celsius <= 500.0; celsius += 5.0) {
      double value = gas(celsius, 1.0, "nitrogen", 1.0);
      assertTrue(value > previous, "nitrogen at " + celsius + " C");
      assertTrue(previous == 0.0 || value < 1.05 * previous, "nitrogen at " + celsius + " C");
      previous = value;
    }
    previous = 0.0;
    for (double hydrogen = 0.01; hydrogen < 0.99; hydrogen += 0.02) {
      double value = gas(25.0, 50.0, "hydrogen", hydrogen, "methane", 1.0 - hydrogen);
      assertTrue(value > previous, "hydrogen fraction " + hydrogen);
      assertTrue(previous == 0.0 || value < 1.07 * previous, "hydrogen fraction " + hydrogen);
      previous = value;
    }
  }

  private static void assertGas(double reference, double tolerance, double celsius, double bara, Object... gas) {
    assertEquals(reference, gas(celsius, bara, gas), tolerance * reference,
        java.util.Arrays.toString(gas) + " at " + celsius + " C and " + bara + " bara");
  }

  private static double gas(double celsius, double bara, Object... gas) {
    SystemInterface system = new SystemSrkEos(celsius + 273.15, bara);
    for (int i = 0; i < gas.length; i += 2) {
      system.addComponent((String) gas[i], (Double) gas[i + 1]);
    }
    system.setMixingRule("classic");
    new ThermodynamicOperations(system).TPflash();
    system.initProperties();
    return system.getPhase(0).getThermalConductivity("W/mK");
  }

  /** Verify both default and explicitly selected PFCT models across the 20 bara propane boiling point. */
  @Test
  void propaneTransportFollowsTheSolvedVolumeAcrossBoiling() {
    // SRK bubble point at 20 bara is about 56.57 C. Branch identity comes from density, not the phase label.
    double previousK = Double.NaN;
    double previousMu = Double.NaN;
    for (double celsius : new double[] {50.0, 52.0, 53.0, 54.0, 55.0, 56.0, 56.5, 57.0}) {
      SystemInterface system = new SystemSrkEos(celsius + 273.15, 20.0);
      system.addComponent("propane", 1.0);
      system.setMixingRule("classic");
      new ThermodynamicOperations(system).TPflash();
      system.initProperties();
      assertEquals(1, system.getNumberOfPhases());
      double density = system.getPhase(0).getDensity("kg/m3");
      double k = system.getPhase(0).getThermalConductivity("W/mK");
      double mu = system.getPhase(0).getViscosity("cP");
      String state = "Propane at " + celsius + " C, density " + density + " kg/m3";
      system.getPhase(0).getPhysicalProperties().setViscosityModel("PFCT");
      system.getPhase(0).initPhysicalProperties();
      assertEquals(mu, system.getPhase(0).getViscosity("cP"), 0.001, state + " explicit PFCT");
      if (celsius == 57.0) {
        assertTrue(density > 40.0 && density < 50.0, state);
        assertEquals(0.028, k, 0.003, state);
        assertEquals(0.0106, mu, 0.002, state);
      } else {
        assertTrue(density > 390.0 && density < 430.0, state);
        assertEquals(0.073, k, 0.007, state);
        assertEquals(0.060, mu, 0.008, state);
        if (Double.isFinite(previousK)) {
          assertEquals(previousK, k, 0.003, state);
          assertEquals(previousMu, mu, 0.004, state);
        }
        previousK = k;
        previousMu = mu;
      }
    }
  }

  /**
   * Makes a flashed fluid with physical properties.
   *
   * @param model SRK, PR or UMR
   * @param celsius temperature in °C
   * @param pressure pressure in bara
   * @param components names and mole fractions in turn
   * @return fluid
   */
  private static SystemInterface flashed(String model, double celsius, double pressure, Object... components) {
    SystemInterface system = "SRK".equals(model) ? new SystemSrkEos(celsius + 273.15, pressure)
        : "PR".equals(model) ? new neqsim.thermo.system.SystemPrEos(celsius + 273.15, pressure)
            : new neqsim.thermo.system.SystemUMRPRUMCEos(celsius + 273.15, pressure);
    for (int i = 0; i < components.length; i += 2) {
      system.addComponent((String) components[i], (Double) components[i + 1]);
    }
    system.setMixingRule("classic");
    new ThermodynamicOperations(system).TPflash();
    system.initProperties();
    return system;
  }

  /**
   * Liquid n-hexane at 2 bara boils at 92 °C, and must have the viscosity of a liquid up to there. The references are
   * from CoolProp.
   *
   * @param model equation of state
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"SRK", "PR", "UMR"})
  void liquidHexaneKeepsItsViscosityUpToBoiling(String model) {
    double[][] references = {{60.0, 0.216}, {70.0, 0.198}, {90.0, 0.168}};
    for (double[] reference : references) {
      SystemInterface system = flashed(model, reference[0], 2.0, "n-hexane", 1.0);
      assertTrue(system.getPhase(0).getDensity("kg/m3") > 500.0);
      assertEquals(reference[1], system.getPhase(0).getViscosity("cP"), 0.2 * reference[1], model + " " + reference[0]);
    }
    SystemInterface gas = flashed(model, 100.0, 2.0, "n-hexane", 1.0);
    assertEquals(0.0083, gas.getPhase(0).getViscosity("cP"), 0.001);
  }

  /**
   * The liquid of a mixture must change smoothly through its bubble point, and the gas next to it must stay a gas.
   *
   * @param model equation of state
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"SRK", "PR", "UMR"})
  void liquidMixturesChangeSmoothlyThroughBoiling(String model) {
    Object[][] fluids = {{"propane", 0.6, "n-butane", 0.4},
        {"n-pentane", 0.3, "n-hexane", 0.3, "n-heptane", 0.2, "n-octane", 0.2}, {"CO2", 0.95, "methane", 0.05}};
    double[][] conditions = {{40.0, 58.0, 12.0}, {105.0, 140.0, 5.0}, {-25.0, -10.0, 30.0}};
    for (int i = 0; i < fluids.length; i++) {
      double previousViscosity = Double.NaN;
      double previousConductivity = Double.NaN;
      boolean gasSeen = false;
      for (double celsius = conditions[i][0]; celsius <= conditions[i][1]; celsius += 1.0) {
        SystemInterface system = flashed(model, celsius, conditions[i][2], fluids[i]);
        for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
          double viscosity = system.getPhase(phase).getViscosity("cP");
          double conductivity = system.getPhase(phase).getThermalConductivity("W/mK");
          String state = model + " " + fluids[i][0] + " " + celsius + " C";
          if (system.getPhase(phase).getDensity("kg/m3") < 200.0) {
            assertTrue(viscosity < 0.02, state + " gas " + viscosity);
            gasSeen = true;
          } else {
            assertTrue(viscosity > 0.04, state + " liquid " + viscosity);
            if (!Double.isNaN(previousViscosity)) {
              assertEquals(previousViscosity, viscosity, 0.1 * previousViscosity, state);
              assertEquals(previousConductivity, conductivity, 0.1 * previousConductivity, state);
            }
            previousViscosity = viscosity;
            previousConductivity = conductivity;
          }
        }
      }
      assertTrue(gasSeen, "the range must include the bubble point");
    }
  }

  /**
   * Compares saturated ethane gas with CoolProp 8.0.0. From 22 to 29 C the scaled methane state used to be a liquid.
   *
   * @param temperature temperature in C
   * @param viscosity reference viscosity in kg/ms
   */
  @ParameterizedTest
  @CsvSource({"0, 9.77e-6", "20, 1.22e-5", "23.2, 1.29e-5", "26, 1.37e-5", "28, 1.45e-5"})
  void saturatedEthaneGasKeepsGasViscosity(double temperature, double viscosity) throws Exception {
    neqsim.thermo.system.SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(273.15 + temperature, 20.0);
    fluid.addComponent("ethane", 1.0);
    fluid.setMixingRule(2);
    new neqsim.thermodynamicoperations.ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    fluid.initProperties();
    assertEquals(viscosity, fluid.getPhase(0).getViscosity("kg/msec"), 0.05 * viscosity);
  }
}
