package neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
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
   * PFCT methane gas temperature series at 1 bar. Note: error increases above 400 K.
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
   * PFCT high-temperature methane - documents known degradation above 400 K.
   */
  @Test
  void testPFCTMethaneHighTemperature() {
    logger.info("\n=== PFCT Methane High Temperature (known limitation) ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-12s %-10s%n", "T(K)", "PFCT", "NIST", "Error%");

    double[][] cases = {{500.0, 1.0, 0.05722}, {600.0, 1.0, 0.06810}};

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

      // High-T: larger tolerance - known limitation of methane reference correlation
      assertEquals(nist, lambda, nist * 0.30, "CH4 high-T at " + c[0] + "K: PFCT=" + lambda + " vs NIST=" + nist);
    }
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
}
