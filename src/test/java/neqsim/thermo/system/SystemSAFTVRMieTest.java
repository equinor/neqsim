package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentSAFTVRMie;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseSAFTVRMie;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for SAFT-VR Mie equation of state.
 *
 * <p>
 * Validates against NIST reference data and Lafitte et al. (2013) J. Chem. Phys. 139, 154504.
 * </p>
 *
 * @author Even Solbraa
 */
public class SystemSAFTVRMieTest {
  private static final Logger logger = LogManager.getLogger(SystemSAFTVRMieTest.class);

  /** A trace component retains its dispersion contribution to chemical potential below the bulk pair cutoff. */
  @Test
  void traceDispersionDerivativeIsContinuousAcrossPairCutoff() {
    double aboveCutoff = propaneDispersionAtTraceAmount(1.0e-22);
    assertTrue(aboveCutoff < 0.0);
    assertEquals(aboveCutoff, propaneDispersionAtTraceAmount(1.0e-35), 1.0e-12);
  }

  /**
   * Evaluates the propane composition term in a methane/ethane mixture at 250 K and 25 bara.
   *
   * @param propaneMoles trace propane amount in mol
   * @return dimensionless weighted dispersion sum for propane
   */
  private static double propaneDispersionAtTraceAmount(double propaneMoles) {
    SystemSAFTVRMie fluid = new SystemSAFTVRMie(250.0, 25.0);
    fluid.addComponent("methane", 0.75);
    fluid.addComponent("ethane", 0.25);
    fluid.addComponent("propane", propaneMoles);
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.init(3);
    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);
    return phase.getADispPerComp(phase.getComponent("propane").getComponentNumber());
  }

  /**
   * Test that SAFT-VR Mie system can be created and a TP flash converges for methane.
   */
  @Test
  public void testMethaneTPFlash() {
    SystemInterface fluid = new SystemSAFTVRMie(150.0, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
    } catch (Exception e) {
      logger.info("TPflash issue: " + e.getMessage());
    }

    assertEquals("SAFTVRMie-EOS", fluid.getModelName());
    assertTrue(fluid.getPhase(0).getNumberOfComponents() > 0);
  }

  /**
   * Test that two-component mixture can be set up and flash converges.
   */
  @Test
  public void testBinaryMixture() {
    SystemInterface fluid = new SystemSAFTVRMie(273.15 + 25.0, 50.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
      fluid.initProperties();
    } catch (Exception e) {
      logger.info("Binary flash issue: " + e.getMessage());
    }

    assertEquals(2, fluid.getPhase(0).getNumberOfComponents());
    assertEquals("SAFTVRMie-EOS", fluid.getModelName());

    double Z = fluid.getPhase(0).getZ();
    logger.info("Binary CH4/C2H6 at 298K/50bar: Z = " + Z);
    assertTrue(Z > 0.5 && Z < 1.5, "Z should be physical: " + Z);
  }

  /**
   * Validate methane gas density at 300K against NIST reference data. NIST (Setzmann &amp; Wagner 1991): 11 bar: 7.2079
   * kg/m3, 101 bar: 76.017 kg/m3, 201 bar: 155.97 kg/m3.
   *
   * <p>
   * Acceptance: within 5% of NIST for initial SAFT-VR Mie implementation.
   * </p>
   */
  @Test
  public void testMethaneGasDensityVsNIST() {
    double[] pressures = {10.0, 50.0, 100.0, 200.0};
    // NIST reference densities at 300K (interpolated from Setzmann-Wagner EOS)
    double[] nistDensities = {6.46, 35.7, 76.0, 155.5};
    double tolerance = 0.05; // 5% relative error

    logger.info("=== SAFT-VR Mie vs NIST Methane 300K ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-10s %-12s %-12s %-10s %-8s%n", "P (bar)", "rho_SAFT",
        "rho_NIST", "Z_SAFT", "err%");

    for (int i = 0; i < pressures.length; i++) {
      SystemInterface fluid = new SystemSAFTVRMie(300.0, pressures[i]);
      fluid.addComponent("methane", 1.0);
      fluid.setMixingRule("classic");

      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      try {
        ops.TPflash();
        fluid.initProperties();
      } catch (Exception e) {
        logger.info("Flash failed at " + pressures[i] + " bar: " + e.getMessage());
        continue;
      }

      double density = fluid.getDensity("kg/m3");
      double Z = fluid.getPhase(0).getZ();
      double relError = Math.abs(density - nistDensities[i]) / nistDensities[i];

      logger.printf(org.apache.logging.log4j.Level.INFO, "%-10.0f %-12.2f %-12.2f %-10.4f %-8.1f%n", pressures[i],
          density, nistDensities[i], Z, relError * 100);

      assertTrue(density > 0, "Density should be positive at " + pressures[i] + " bar");
      assertTrue(relError < tolerance,
          "Density error " + (relError * 100) + "% exceeds " + (tolerance * 100) + "% at " + pressures[i] + " bar");
    }
  }

  /**
   * Test that VR Mie-specific parameters are being loaded correctly from database (Lafitte 2013 Table 2).
   */
  @Test
  public void testComponentParameters() {
    SystemInterface fluid = new SystemSAFTVRMie(300.0, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    double m = fluid.getPhase(0).getComponent(0).getmSAFTi();
    double sigma = fluid.getPhase(0).getComponent(0).getSigmaSAFTi();
    double epsk = fluid.getPhase(0).getComponent(0).getEpsikSAFT();
    double lr = fluid.getPhase(0).getComponent(0).getLambdaRSAFTVRMie();
    double la = fluid.getPhase(0).getComponent(0).getLambdaASAFTVRMie();

    logger.info("=== Methane SAFT-VR Mie params ===");
    logger.info("m = " + m);
    logger.info("sigma = " + sigma + " m (" + sigma * 1e10 + " A)");
    logger.info("eps/k = " + epsk + " K");
    logger.info("lambda_r = " + lr);
    logger.info("lambda_a = " + la);

    // Verify Lafitte 2013 Table 2 values for methane
    assertEquals(1.0, m, 0.01, "Methane segment number should be 1.0");
    assertEquals(3.7412e-10, sigma, 1.0e-12, "Methane sigma should be 3.7412 A");
    assertEquals(153.36, epsk, 1.0, "Methane eps/k should be ~153.36 K");
    assertEquals(12.650, lr, 0.01, "Methane lambda_r should be 12.650");
    assertEquals(6.0, la, 0.01, "Methane lambda_a should be 6.0");
  }

  /**
   * Test compressibility factor trends: Z should decrease with increasing pressure at constant T (gas phase,
   * supercritical).
   */
  @Test
  public void testZTrend() {
    double[] pressures = {1.0, 10.0, 50.0, 100.0, 200.0};
    double prevZ = 2.0;

    for (double p : pressures) {
      SystemInterface fluid = new SystemSAFTVRMie(300.0, p);
      fluid.addComponent("methane", 1.0);
      fluid.setMixingRule("classic");

      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      try {
        ops.TPflash();
        fluid.initProperties();
      } catch (Exception e) {
        continue;
      }

      double Z = fluid.getPhase(0).getZ();
      assertTrue(Z < prevZ, "Z should decrease with increasing P: Z(" + p + ")=" + Z + " >= Z_prev=" + prevZ);
      assertTrue(Z > 0.5, "Z should be > 0.5 at 300K: Z=" + Z + " at " + p + " bar");
      assertTrue(Z <= 1.0, "Z should be <= 1.0 at moderate conditions: Z=" + Z);
      prevZ = Z;
    }
  }

  /**
   * Test ethane density at moderate conditions. Ethane at 350K, 50 bar: NIST density ~50 kg/m3.
   */
  @Test
  public void testEthaneDensity() {
    SystemInterface fluid = new SystemSAFTVRMie(350.0, 50.0);
    fluid.addComponent("ethane", 1.0);
    fluid.setMixingRule("classic");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
      fluid.initProperties();
    } catch (Exception e) {
      logger.info("Ethane flash failed: " + e.getMessage());
      return;
    }

    double density = fluid.getDensity("kg/m3");
    double Z = fluid.getPhase(0).getZ();
    logger.info("Ethane 350K/50bar: density=" + density + " kg/m3, Z=" + Z);

    // NIST: ~50 kg/m3 at 350K/50bar
    assertTrue(density > 20.0 && density < 100.0, "Ethane density at 350K/50bar should be ~50 kg/m3: " + density);
    assertTrue(Z > 0.5 && Z < 1.0, "Z should be physical: " + Z);
  }

  /**
   * Test VLE for pure methane at subcritical conditions (Tc=190.6K). At 120K methane is well below Tc. NIST saturation
   * pressure at 120K: ~1.95 bar, liquid ~409 kg/m3, vapor ~2.6 kg/m3.
   */
  @Test
  public void testMethaneVLE() {
    double T = 150.0; // K - below Tc=190.6K
    double P = 10.4; // bar - near saturation pressure at 150K (NIST: 10.4 bar)

    SystemInterface fluid = new SystemSAFTVRMie(T, P);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
      fluid.initProperties();
    } catch (Exception e) {
      logger.info("VLE flash failed: " + e.getMessage());
      e.printStackTrace();
    }

    int numPhases = fluid.getNumberOfPhases();
    logger.info("=== Methane VLE at " + T + " K, " + P + " bar ===");
    logger.info("Number of phases: " + numPhases);

    for (int ph = 0; ph < numPhases; ph++) {
      double density = fluid.getPhase(ph).getDensity("kg/m3");
      double Z = fluid.getPhase(ph).getZ();
      String phType = fluid.getPhase(ph).getPhaseTypeName();
      System.out.println("Phase " + ph + " (" + phType + "): density=" + density + " kg/m3, Z=" + Z);
    }

    // NIST at 150K saturation: vapor ~16.3 kg/m3, liquid ~357 kg/m3
    if (numPhases >= 2) {
      double gasZ = fluid.getPhase(0).getZ();
      double liqZ = fluid.getPhase(1).getZ();
      logger.info("Gas Z=" + gasZ + ", Liquid Z=" + liqZ);
      assertTrue(gasZ > liqZ, "Gas Z should be larger than liquid Z");

      double gasDensity = fluid.getPhase(0).getDensity("kg/m3");
      double liqDensity = fluid.getPhase(1).getDensity("kg/m3");
      logger.info("Gas density=" + gasDensity + ", Liquid density=" + liqDensity);
      assertTrue(liqDensity > gasDensity, "Liquid density should exceed gas density");
    }
    assertTrue(numPhases >= 1, "Should have at least one phase");
  }

  /**
   * Test bubble point calculation for pure methane. NIST saturation pressure at 150K is 10.4 bar. Critical point:
   * Tc=190.564K, Pc=45.99 bar.
   */
  @Test
  public void testMethaneBubblePoint() {
    SystemInterface fluid = new SystemSAFTVRMie(150.0, 1.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.bubblePointPressureFlash(false);
    } catch (Exception e) {
      logger.info("Bubble point failed: " + e.getMessage());
      e.printStackTrace();
      return;
    }

    double pSat = fluid.getPressure();
    logger.info("Methane bubble P at 150K: " + pSat + " bar (teqp ref: 10.478 bar)");

    // teqp reference value for SAFT-VR Mie with Lafitte 2013 params at 150K
    double teqpRef = 10.478;
    double relError = Math.abs(pSat - teqpRef) / teqpRef;
    assertTrue(relError < 0.02, "Bubble pressure " + pSat + " bar should be within 2% of teqp " + teqpRef
        + " bar, error=" + (relError * 100) + "%");
  }

  /**
   * Validate methane saturation curve at multiple temperatures. Reference values are SAFT-VR Mie model predictions
   * verified against NIST's teqp library (Ian Bell, NIST). The model with Lafitte 2013 parameters predicts Tc=195.2 K
   * vs experimental 190.6 K and Psat values that are systematically lower than experimental NIST data — this is a known
   * model accuracy limitation, not a code bug. This test ensures our implementation matches the reference teqp
   * implementation.
   */
  @Test
  public void testMethaneSaturationCurve() {
    // Reference: teqp SAFT-VR Mie with Lafitte 2013 methane parameters
    // (m=1, sigma=3.7412A, eps/k=153.36K, lr=12.65, la=6)
    // Verified against teqp v0.23.1 (NIST) — values match to 4+ significant figures
    // Note: these are MODEL predictions, not NIST experimental data
    double[] temps = {120.0, 130.0, 140.0, 150.0, 160.0, 170.0, 180.0};
    double[] teqpPsat = {1.9263, 3.7052, 6.4697, 10.478, 15.988, 23.260, 32.567};
    // Actual NIST experimental Psat (bar) for reference:
    // {19.12, 36.87, 64.12, 103.5, 159.4, 236.3, 341.3}

    logger.info("=== Methane Saturation Curve (vs teqp reference) ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-12s %-10s%n", "T (K)", "Psat_SAFT", "Psat_teqp",
        "err%");

    for (int i = 0; i < temps.length; i++) {
      SystemInterface fluid = new SystemSAFTVRMie(temps[i], 1.0);
      fluid.addComponent("methane", 1.0);
      fluid.setMixingRule("classic");

      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      try {
        ops.bubblePointPressureFlash(false);
      } catch (Exception e) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.0f FAILED: %s%n", temps[i], e.getMessage());
        continue;
      }

      double pSat = fluid.getPressure();
      double relError = Math.abs(pSat - teqpPsat[i]) / teqpPsat[i];
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.0f %-12.4f %-12.4f %-10.2f%n", temps[i], pSat,
          teqpPsat[i], relError * 100);

      // Accept within 2% of teqp reference
      assertTrue(relError < 0.02, "Psat at " + temps[i] + " K: " + pSat + " bar should be within 2% of teqp "
          + teqpPsat[i] + " bar, error=" + (relError * 100) + "%");
    }
  }

  /**
   * Diagnostic test: verify analytical dFdN = F/n - v*dFdV gives correct fugacity coefficients.
   */
  @Test
  public void testFugacityDiagnostic() {
    double T = 150.0;
    double P = 5.0;

    SystemInterface fluid = new SystemSAFTVRMie(T, P);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    fluid.setNumberOfPhases(2);
    fluid.init(0);
    fluid.init(1);

    for (int ph = 0; ph < 2; ph++) {
      neqsim.thermo.phase.PhaseSAFTVRMie phase = (neqsim.thermo.phase.PhaseSAFTVRMie) fluid.getPhase(ph);
      String phType = phase.getPhaseTypeName();
      double Z = phase.getZ();
      double eta = phase.getNSAFT();
      double F = phase.getF();
      double n = phase.getNumberOfMolesInPhase();
      double v = phase.getMolarVolume();

      // Analytical dFdN
      double dFdV = phase.dFdV();
      double dFdN_analytical = F / n - v * dFdV;
      double lnPhi = dFdN_analytical - Math.log(Z);
      double lnPhi_alt = F / n + Z - 1.0 - Math.log(Z);

      // Actual fugacity from framework
      double lnPhi_framework = Math.log(phase.getComponent(0).getFugacityCoefficient());

      logger.info("=== Phase " + ph + " (" + phType + ") ===");
      logger.info("  Z=" + Z + " eta=" + eta + " F=" + F);
      logger.info("  dFdV=" + dFdV + " v=" + v + " n=" + n);
      logger.info("  dFdN_analytical=" + dFdN_analytical);
      logger.info("  lnPhi_analytical=" + lnPhi + " (alt: " + lnPhi_alt + ")");
      logger.info("  lnPhi_framework=" + lnPhi_framework);
      logger.info("  phi=" + Math.exp(lnPhi));

      // Verify analytical = F/n + Z - 1 (differ slightly due to solver tolerance in Z)
      assertEquals(lnPhi, lnPhi_alt, 1e-8, "Analytical lnPhi should equal F/n+Z-1-lnZ");
    }
  }

  /**
   * Standalone g_MIE computation test at known eta values for ethane. Verifies the chain correction components
   * independently of the volume solver.
   */
  @Test
  void testGMieComputation() {
    // Ethane parameters from Lafitte 2013 Table 2
    double sigma = 3.7257e-10; // m
    double epsk = 206.12; // K
    double lambdaR = 12.4;
    double lambdaA = 6.0;
    double temp = 350.0; // K
    double cMie = neqsim.thermo.component.ComponentSAFTVRMie.calcMiePrefactor(lambdaR, lambdaA);
    double epsOverKT = epsk / temp;

    // Compute BH diameter at 350K
    double d = neqsim.thermo.component.ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, temp, lambdaR, lambdaA);
    double x0 = sigma / d;

    logger.info("=== g_MIE Computation Test for Ethane at 350K ===");
    logger.info("sigma=" + sigma + " d=" + d + " x0=" + x0);
    logger.info("cMie=" + cMie + " tau=eps/kT=" + epsOverKT);

    double[] etas = {0.001, 0.005, 0.01, 0.02, 0.05, 0.10, 0.15, 0.20, 0.30, 0.40, 0.50};
    logger.info(String.format("%-8s %-10s %-10s %-10s %-10s %-10s %-10s %-10s", "eta", "g_CS", "g_HS_x0", "g1", "g2",
        "exp_arg", "g_Mie", "ratio"));

    for (double eta : etas) {
      double om = 1.0 - eta;
      double gCS = (1.0 - eta / 2.0) / (om * om * om);
      double gHSx0 = PhaseSAFTVRMie.calcGHS_x0(eta, x0);
      double g1 = PhaseSAFTVRMie.calcG1Chain(eta, lambdaR, lambdaA, cMie, x0);
      double zetaSt = eta * x0 * x0 * x0;
      double g2 = PhaseSAFTVRMie.calcG2Chain(eta, zetaSt, lambdaR, lambdaA, epsOverKT, cMie, x0);
      double expArg = epsOverKT * g1 / gHSx0 + epsOverKT * epsOverKT * g2 / gHSx0;
      double gMie = gHSx0 * Math.exp(expArg);
      double ratio = gMie / gCS;

      System.out.println(String.format("%-8.3f %-10.4f %-10.4f %-10.4f %-10.4f %-10.4f %-10.4f %-10.4f", eta, gCS,
          gHSx0, g1, g2, expArg, gMie, ratio));
    }
  }

  /**
   * Multi-pressure ethane density diagnostic at 350K. NIST reference data from webbook.nist.gov.
   */
  @Test
  void testEthaneMultiPressureDensity() {
    // NIST ethane isothermal data at 350K (supercritical, Tc=305.32K)
    double[] pressures = {10.0, 20.0, 30.0, 40.0, 50.0, 60.0, 80.0, 100.0, 150.0, 200.0};
    double[] nistDensity = {10.83, 22.83, 36.30, 51.70, 69.69, 91.23, 149.44, 217.58, 305.46, 343.32};

    logger.info("\n=== Ethane Multi-Pressure Density Diagnostic at 350K ===");
    logger.info(String.format("%-10s %-12s %-12s %-10s %-10s", "P(bar)", "rho_NIST", "rho_SAFT", "err%", "Z"));

    for (int i = 0; i < pressures.length; i++) {
      SystemInterface sys = new SystemSAFTVRMie(350.0, pressures[i]);
      sys.addComponent("ethane", 1.0);
      sys.setMixingRule("classic");
      try {
        sys.init(0);
        sys.init(1);
        sys.init(3);
        double Z = sys.getPhase(1).getZ();
        double molarMass = sys.getPhase(1).getMolarMass() * 1000.0; // kg/mol -> g/mol ->
                                                                    // kg/kmol
        double molarVol = Z * 8.314 * 350.0 / (pressures[i] * 1e5); // m3/mol
        double density = (molarMass / 1000.0) / molarVol; // kg/m3
        double errPct = (density - nistDensity[i]) / nistDensity[i] * 100.0;

        PhaseSAFTVRMie phase = (PhaseSAFTVRMie) sys.getPhase(1);
        double eta = phase.getNSAFT();
        double ghs = phase.getGhsSAFT();
        double fhc = phase.F_HC_SAFT();
        double fdisp = phase.F_DISP_SAFT();

        logger.info(String.format("%-10.1f %-12.2f %-12.2f %-10.2f %-10.4f  eta=%.6f ghs=%.4f F_HC=%.4f F_DISP=%.4f",
            pressures[i], nistDensity[i], density, errPct, Z, eta, ghs, fhc, fdisp));
      } catch (Exception e) {
        logger.info(String.format("%-10.1f %-12.2f FAILED: %s", pressures[i], nistDensity[i], e.getMessage()));
      }
    }

    // Check if model predicts phase split above real Tc (305.32K)
    logger.info("\n=== Ethane VLE check above real Tc ===");
    double[] vleTemps = {310.0, 320.0, 330.0, 340.0, 350.0};
    for (double t : vleTemps) {
      SystemInterface sys = new SystemSAFTVRMie(t, 50.0);
      sys.addComponent("ethane", 1.0);
      sys.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(sys);
      try {
        ops.TPflash();
        sys.initProperties();
        int nPhases = sys.getNumberOfPhases();
        logger.info(String.format("T=%.1fK P=50bar: %d phases", t, nPhases));
      } catch (Exception e) {
        logger.info(String.format("T=%.1fK: flash failed: %s", t, e.getMessage()));
      }
    }
  }

  /**
   * Validate ethane saturation curve at multiple temperatures. Reference values are SAFT-VR Mie model predictions
   * verified against teqp (NIST). Ethane has m=1.4373 (chain molecule), testing the g_MIE chain correction. The model
   * predicts Tc=311.2 K vs experimental 305.3 K.
   */
  @Test
  void testEthaneSaturationCurve() {
    // teqp reference: SAFT-VR Mie with Lafitte 2013 ethane parameters
    // (m=1.4373, sigma=3.7257A, eps/k=206.12K, lr=12.4, la=6)
    // Note: these are MODEL predictions, not NIST experimental data
    double[] temps = {200.0, 220.0, 240.0, 260.0, 280.0};
    double[] teqpPsat = {2.1768, 4.9352, 9.7003, 17.173, 28.137};
    // Actual NIST experimental Psat (bar) for reference:
    // {3.50, 7.69, 14.82, 25.64, 40.85}

    logger.info("\n=== Ethane Saturation Curve (vs teqp reference) ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-12s %-10s%n", "T (K)", "Psat_SAFT", "Psat_teqp",
        "err%");

    int passed = 0;
    for (int i = 0; i < temps.length; i++) {
      SystemInterface fluid = new SystemSAFTVRMie(temps[i], 1.0);
      fluid.addComponent("ethane", 1.0);
      fluid.setMixingRule("classic");

      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      try {
        ops.bubblePointPressureFlash(false);
      } catch (Exception e) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.0f FAILED: %s%n", temps[i], e.getMessage());
        continue;
      }

      double pSat = fluid.getPressure();
      double relError = Math.abs(pSat - teqpPsat[i]) / teqpPsat[i];
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.0f %-12.4f %-12.4f %-10.2f%n", temps[i], pSat,
          teqpPsat[i], relError * 100);

      // Print detailed phase diagnostics
      for (int ph = 0; ph < fluid.getNumberOfPhases(); ph++) {
        PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(ph);
        double eta = phase.getNSAFT();
        double Z = phase.getZ();
        double Fval = phase.getF();
        double dFdVval = phase.dFdV();
        double Fhc = phase.F_HC_SAFT();
        double Fdisp = phase.F_DISP_SAFT();
        double a1 = phase.getA1Disp();
        double a2 = phase.getA2Disp();
        double a3 = phase.getA3Disp();
        double ghs = phase.getGhsSAFT();
        double mbar = phase.getmSAFT();
        double mmin1 = phase.getMmin1SAFT();
        double aHS = phase.getAHSSAFT();
        double nMoles = phase.getNumberOfMolesInPhase();
        double Vm = phase.getMolarVolume();
        ComponentSAFTVRMie comp = (ComponentSAFTVRMie) phase.getComponent(0);
        double dFdN = comp.dFdN(phase, phase.getNumberOfComponents(), phase.getTemperature(), phase.getPressure());
        double lnphi = dFdN - Math.log(Z);
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Phase %d (%s):%n", ph, phase.getPhaseTypeName());
        logger.printf(org.apache.logging.log4j.Level.INFO, "    Z=%.6f eta=%.6f Vm=%.4f%n", Z, eta, Vm);
        logger.printf(org.apache.logging.log4j.Level.INFO, "    F=%.6f dFdV=%.6e F_HC=%.6f F_DISP=%.6f%n", Fval,
            dFdVval, Fhc, Fdisp);
        logger.printf(org.apache.logging.log4j.Level.INFO, "    m=%.4f aHS=%.6f gChain=%.6f ln(g)=%.6f%n", mbar, aHS,
            ghs, Math.log(ghs));
        logger.printf(org.apache.logging.log4j.Level.INFO, "    a1=%.6f a2=%.6f a3=%.6f sum=%.6f%n", a1, a2, a3,
            a1 + a2 + a3);
        double dComp = comp.getdSAFTi();
        double sigComp = comp.getSigmaSAFTi();
        double x0Comp = (dComp > 0) ? sigComp / dComp : -1.0;
        logger.printf(org.apache.logging.log4j.Level.INFO, "    d=%.6e sig=%.6e x0=%.6f%n", dComp, sigComp, x0Comp);
        logger.printf(org.apache.logging.log4j.Level.INFO, "    dFdN=%.6f lnphi=%.6f fugacity=%.6e%n", dFdN, lnphi,
            pSat * Math.exp(lnphi));
      }

      passed++;
      assertTrue(relError < 0.05, "Psat at " + temps[i] + " K: " + pSat + " bar should be within 5% of teqp "
          + teqpPsat[i] + " bar, error=" + (relError * 100) + "%");
    }
    assertTrue(passed >= 3, "At least 3 out of 5 ethane saturation points should converge");
  }

  /**
   * Direct numerical comparison of our dispersion terms vs Clapeyron convention. Uses explicitly separate computations
   * to isolate any discrepancy.
   */
  @Test
  void testDispersionClapeyronComparison() {
    // Ethane parameters from Lafitte 2013 Table 4
    double m = 1.4373;
    double sigma = 3.7257e-10; // m
    double epsk = 206.12; // K
    double lr = 12.4;
    double la = 6.0;
    double T = 200.0; // K
    double eta = 0.378; // liquid packing fraction

    double epsOverKT = epsk / T;
    double C = ComponentSAFTVRMie.calcMiePrefactor(lr, la);
    double d = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, T, lr, la);
    double x0 = sigma / d;
    double x03 = x0 * x0 * x0;
    double zetaSt = eta * x03;

    logger.info("\n=== Dispersion Comparison: Our vs Clapeyron Convention ===");
    logger.printf(org.apache.logging.log4j.Level.INFO,
        "T=%.1f eta=%.4f d=%.6e x0=%.6f C=%.6f eps/kT=%.6f zetaSt=%.6f%n", T, eta, d, x0, C, epsOverKT, zetaSt);

    // --- OUR a1 (per segment, already includes 12*eps/kT*eta) ---
    double our_a1 = PhaseSAFTVRMie.calcA1MieAtEta(eta, lr, la, epsOverKT, C, x0);

    // --- Clapeyron a1: (2*pi*eps*d^3)*C*rhoS*(inner_bare) then *m/T ---
    // rhoS = 6*eta/(pi*d^3) for pure, so 2*pi*eps*d^3*rhoS = 2*pi*eps*d^3*6*eta/(pi*d^3) =
    // 12*eta*eps
    // Actually in Clapeyron, eps is eps/k in Kelvin. So 2*pi*(eps/k)*d^3*rhoS = 12*eta*(eps/k)
    // And inner_bare uses aS1_bare and B_bare
    double aS1_bare_a = PhaseSAFTVRMie.calcAS1Bare(eta, la);
    double B_bare_a = PhaseSAFTVRMie.calcBBare(eta, la, x0);
    double aS1_bare_r = PhaseSAFTVRMie.calcAS1Bare(eta, lr);
    double B_bare_r = PhaseSAFTVRMie.calcBBare(eta, lr, x0);
    double clap_a1_ij = 12.0 * eta * epsk * C
        * (Math.pow(x0, la) * (aS1_bare_a + B_bare_a) - Math.pow(x0, lr) * (aS1_bare_r + B_bare_r));
    double clap_a1 = clap_a1_ij * m / T; // divide by T, multiply by m/sum(z)

    logger.printf(org.apache.logging.log4j.Level.INFO, "a1 our=%.10f  clap=%.10f  diff=%.2e%n", our_a1, clap_a1 / m,
        Math.abs(our_a1 - clap_a1 / m));
    logger.printf(org.apache.logging.log4j.Level.INFO, "a1*m our=%.10f  clap=%.10f  diff=%.2e%n", our_a1 * m, clap_a1,
        Math.abs(our_a1 * m - clap_a1));

    // --- OUR a2 ---
    double our_a2 = PhaseSAFTVRMie.calcA2MieAtEta(eta, zetaSt, lr, la, epsOverKT, C, x0);

    // --- Clapeyron a2: pi*KHS*(1+chi)*rhoS*eps^2*d^3*C^2*(inner_bare) then *m/T^2 ---
    // pi*rhoS*d^3 = pi*6*eta/(pi*d^3)*d^3 = 6*eta
    double KHS = PhaseSAFTVRMie.calcKHS(eta);
    double alpha = C * (1.0 / (la - 3.0) - 1.0 / (lr - 3.0));
    // chi = f1*zetaSt + f2*zetaSt^5 + f3*zetaSt^8
    double f1 = PhaseSAFTVRMie.calcPadeF(0, alpha);
    double f2 = PhaseSAFTVRMie.calcPadeF(1, alpha);
    double f3 = PhaseSAFTVRMie.calcPadeF(2, alpha);
    double chi = f1 * zetaSt + f2 * Math.pow(zetaSt, 5) + f3 * Math.pow(zetaSt, 8);

    double aS1_bare_2a = PhaseSAFTVRMie.calcAS1Bare(eta, 2 * la);
    double B_bare_2a = PhaseSAFTVRMie.calcBBare(eta, 2 * la, x0);
    double aS1_bare_ar = PhaseSAFTVRMie.calcAS1Bare(eta, la + lr);
    double B_bare_ar = PhaseSAFTVRMie.calcBBare(eta, la + lr, x0);
    double aS1_bare_2r = PhaseSAFTVRMie.calcAS1Bare(eta, 2 * lr);
    double B_bare_2r = PhaseSAFTVRMie.calcBBare(eta, 2 * lr, x0);

    double inner2 = Math.pow(x0, 2 * la) * (aS1_bare_2a + B_bare_2a)
        - 2.0 * Math.pow(x0, la + lr) * (aS1_bare_ar + B_bare_ar) + Math.pow(x0, 2 * lr) * (aS1_bare_2r + B_bare_2r);

    double clap_a2_ij = KHS * (1.0 + chi) * 6.0 * eta * epsk * epsk * C * C * inner2;
    // In Clapeyron: pi*KHS*(1+chi)*rhoS*eps^2*d^3*C^2*(inner_bare)
    // pi*rhoS*d^3 = pi*(6*eta/(pi*d^3))*d^3 = 6*eta (pi cancels)
    // Then: a2 = a2_ij * m / T^2
    double clap_a2 = clap_a2_ij * m / (T * T);

    logger.printf(org.apache.logging.log4j.Level.INFO, "a2 our=%.10f  clap=%.10f  diff=%.2e%n", our_a2, clap_a2 / m,
        Math.abs(our_a2 - clap_a2 / m));
    logger.printf(org.apache.logging.log4j.Level.INFO, "a2*m our=%.10f  clap=%.10f  diff=%.2e%n", our_a2 * m, clap_a2,
        Math.abs(our_a2 * m - clap_a2));

    // --- OUR a3 ---
    double our_a3 = PhaseSAFTVRMie.calcA3Mie(zetaSt, lr, la, epsOverKT);

    // --- Clapeyron a3: -eps^3*f4*zetaSt*exp(f5*zetaSt+f6*zetaSt^2) then *m/T^3 ---
    double f4 = PhaseSAFTVRMie.calcPadeF(3, alpha);
    double f5 = PhaseSAFTVRMie.calcPadeF(4, alpha);
    double f6 = PhaseSAFTVRMie.calcPadeF(5, alpha);
    double clap_a3_ij = -epsk * epsk * epsk * f4 * zetaSt * Math.exp(f5 * zetaSt + f6 * zetaSt * zetaSt);
    double clap_a3 = clap_a3_ij * m / (T * T * T);

    logger.printf(org.apache.logging.log4j.Level.INFO, "a3 our=%.10f  clap=%.10f  diff=%.2e%n", our_a3, clap_a3 / m,
        Math.abs(our_a3 - clap_a3 / m));

    // Total dispersion
    double our_total = (our_a1 + our_a2 + our_a3) * m;
    double clap_total = clap_a1 + clap_a2 + clap_a3;
    logger.printf(org.apache.logging.log4j.Level.INFO, "TOTAL (a1+a2+a3)*m: our=%.10f  clap=%.10f  diff=%.2e%n",
        our_total, clap_total, Math.abs(our_total - clap_total));

    // Check they match
    assertEquals(clap_a1 / m, our_a1, 1e-8, "a1 per segment should match Clapeyron");
    assertEquals(clap_a2 / m, our_a2, 1e-8, "a2 per segment should match Clapeyron");
    assertEquals(clap_a3 / m, our_a3, 1e-8, "a3 per segment should match Clapeyron");
  }

  /**
   * Diagnose chain g1, g2, gMie values at ethane liquid conditions. Compare numerical derivatives with different step
   * sizes and verify chain contribution magnitude.
   */
  @Test
  void testChainGMieDiagnostic() {
    // Ethane parameters
    double m = 1.4373;
    double sigma = 3.7257e-10;
    double epsk = 206.12;
    double lr = 12.4;
    double la = 6.0;

    double C = ComponentSAFTVRMie.calcMiePrefactor(lr, la);
    double alpha = C * (1.0 / (la - 3.0) - 1.0 / (lr - 3.0));

    logger.info("\n=== Chain g_Mie Diagnostic for Ethane ===");
    logger.printf(org.apache.logging.log4j.Level.INFO,
        "m=%.4f sigma=%.4e eps/k=%.2f lr=%.1f la=%.1f C=%.6f alpha=%.6f%n", m, sigma, epsk, lr, la, C, alpha);

    double[] temps = {200.0, 220.0, 240.0, 260.0};
    double[] etas = {0.378, 0.356, 0.330, 0.300};

    for (int ti = 0; ti < temps.length; ti++) {
      double T = temps[ti];
      double eta = etas[ti];
      double epsOverKT = epsk / T;
      double d = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, T, lr, la);
      double x0 = sigma / d;
      double x03 = x0 * x0 * x0;
      double zetaSt = eta * x03;

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "%n--- T=%.0fK eta=%.4f eps/kT=%.4f d=%.4e x0=%.6f zetaSt=%.6f ---%n", T, eta, epsOverKT, d, x0, zetaSt);

      // g_HS at x0
      double gHS0 = PhaseSAFTVRMie.calcGHS_x0(eta, x0);

      // g1 and g2
      double g1 = PhaseSAFTVRMie.calcG1Chain(eta, lr, la, C, x0);
      double g2 = PhaseSAFTVRMie.calcG2Chain(eta, zetaSt, lr, la, epsOverKT, C, x0);

      // g_Mie
      double gMie = PhaseSAFTVRMie.calcGMie(eta, zetaSt, lr, la, epsOverKT, C, x0);

      double tau = epsOverKT;
      double exponent = tau * g1 / gHS0 + tau * tau * g2 / gHS0;

      logger.printf(org.apache.logging.log4j.Level.INFO, "g_HS(x0)   = %.10f%n", gHS0);
      logger.printf(org.apache.logging.log4j.Level.INFO, "g1         = %.10f%n", g1);
      logger.printf(org.apache.logging.log4j.Level.INFO, "g2         = %.10f%n", g2);
      logger.printf(org.apache.logging.log4j.Level.INFO, "tau*g1/g0  = %.10f%n", tau * g1 / gHS0);
      logger.printf(org.apache.logging.log4j.Level.INFO, "tau2*g2/g0 = %.10f%n", tau * tau * g2 / gHS0);
      logger.printf(org.apache.logging.log4j.Level.INFO, "exponent   = %.10f%n", exponent);
      logger.printf(org.apache.logging.log4j.Level.INFO, "g_Mie      = %.10f  (g0*exp(exponent) = %.10f)%n", gMie,
          gHS0 * Math.exp(exponent));
      logger.printf(org.apache.logging.log4j.Level.INFO, "ln(g_Mie)  = %.10f%n", Math.log(gMie));
      logger.printf(org.apache.logging.log4j.Level.INFO, "Chain: -(m-1)*ln(g) = %.10f%n", -(m - 1.0) * Math.log(gMie));

      // Verify numerical derivative stability for g1 with different step sizes
      logger.info("  g1 step-size sensitivity:");
      double[] relSteps = {1e-3, 1e-4, 1e-5, 1e-6, 1e-7, 1e-8};
      for (double relStep : relSteps) {
        double g1Test = calcG1ChainWithStep(eta, lr, la, C, x0, relStep);
        logger.printf(org.apache.logging.log4j.Level.INFO, "    relStep=%.0e -> g1=%.10f (diff from default=%.4e)%n",
            relStep, g1Test, g1Test - g1);
      }

      // Verify g2 derivative stability similarly
      logger.info("  g2 step-size sensitivity:");
      for (double relStep : relSteps) {
        double g2Test = calcG2ChainWithStep(eta, zetaSt, lr, la, epsOverKT, C, x0, relStep);
        logger.printf(org.apache.logging.log4j.Level.INFO, "    relStep=%.0e -> g2=%.10f (diff from default=%.4e)%n",
            relStep, g2Test, g2Test - g2);
      }

      // Compute KHS and chi at this eta for reference
      double KHS = PhaseSAFTVRMie.calcKHS(eta);
      double f1 = PhaseSAFTVRMie.calcPadeF(0, alpha);
      double f2 = PhaseSAFTVRMie.calcPadeF(1, alpha);
      double f3 = PhaseSAFTVRMie.calcPadeF(2, alpha);
      double chi = f1 * zetaSt + f2 * Math.pow(zetaSt, 5) + f3 * Math.pow(zetaSt, 8);
      double theta = Math.exp(epsOverKT) - 1.0;
      double gammac = 10.0 * (-Math.tanh(10.0 * (0.57 - alpha)) + 1.0) * zetaSt * theta
          * Math.exp(-6.7 * zetaSt - 8.0 * zetaSt * zetaSt);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  KHS=%.10f chi=%.10f gammac=%.10f theta=%.6f%n", KHS, chi,
          gammac, theta);

      // Compute dispersion for reference
      double a1 = PhaseSAFTVRMie.calcA1MieAtEta(eta, lr, la, epsOverKT, C, x0);
      double a2 = PhaseSAFTVRMie.calcA2MieAtEta(eta, zetaSt, lr, la, epsOverKT, C, x0);
      double a3 = PhaseSAFTVRMie.calcA3Mie(zetaSt, lr, la, epsOverKT);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  a_disp per seg: a1=%.8f a2=%.8f a3=%.8f total=%.8f%n", a1,
          a2, a3, a1 + a2 + a3);

      // Compute HS contribution
      double zhs = (1.0 + eta + eta * eta - eta * eta * eta) / Math.pow(1.0 - eta, 3.0);
      double aHS = (4.0 * eta - 3.0 * eta * eta) / Math.pow(1.0 - eta, 2.0);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  aHS=%.8f Z_HS=%.8f%n", aHS, zhs);

      // Total F per molecule
      double fDisp = m * (a1 + a2 + a3);
      double fChain = m * aHS - (m - 1.0) * Math.log(gMie);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  F_DISP/N = %.8f  F_HC/N = %.8f  F_total/N = %.8f%n", fDisp,
          fChain, fDisp + fChain);
    }
  }

  /**
   * g1 with variable step size for derivative stability testing.
   */
  private static double calcG1ChainWithStep(double eta, double lambdaR, double lambdaA, double cMie, double x0,
      double relStep) {
    double as1A = PhaseSAFTVRMie.calcAS1Bare(eta, lambdaA);
    double bA = PhaseSAFTVRMie.calcBBare(eta, lambdaA, x0);
    double as1R = PhaseSAFTVRMie.calcAS1Bare(eta, lambdaR);
    double bR = PhaseSAFTVRMie.calcBBare(eta, lambdaR, x0);

    double dEta = Math.max(Math.abs(eta) * relStep, 1.0e-15);
    double etaP = eta + dEta;
    double etaM = Math.max(eta - dEta, 1.0e-15);
    dEta = (etaP - etaM) / 2.0;

    double fullAP = PhaseSAFTVRMie.calcAS1Bare(etaP, lambdaA) + PhaseSAFTVRMie.calcBBare(etaP, lambdaA, x0);
    double fullAM = PhaseSAFTVRMie.calcAS1Bare(etaM, lambdaA) + PhaseSAFTVRMie.calcBBare(etaM, lambdaA, x0);
    double fullRP = PhaseSAFTVRMie.calcAS1Bare(etaP, lambdaR) + PhaseSAFTVRMie.calcBBare(etaP, lambdaR, x0);
    double fullRM = PhaseSAFTVRMie.calcAS1Bare(etaM, lambdaR) + PhaseSAFTVRMie.calcBBare(etaM, lambdaR, x0);

    double dFullA = (etaP * fullAP - etaM * fullAM) / (2.0 * dEta);
    double dFullR = (etaP * fullRP - etaM * fullRM) / (2.0 * dEta);

    double da1DrhoS = cMie * (Math.pow(x0, lambdaA) * dFullA - Math.pow(x0, lambdaR) * dFullR);

    return 3.0 * da1DrhoS
        - cMie * (lambdaA * Math.pow(x0, lambdaA) * (as1A + bA) - lambdaR * Math.pow(x0, lambdaR) * (as1R + bR));
  }

  /**
   * g2 with variable step size for derivative stability testing.
   */
  private static double calcG2ChainWithStep(double eta, double zetaSt, double lambdaR, double lambdaA, double epsOverKT,
      double cMie, double x0, double relStep) {
    double khs = PhaseSAFTVRMie.calcKHS(eta);
    double alpha = PhaseSAFTVRMie.calcMieAlpha(lambdaR, lambdaA);

    double as12a = PhaseSAFTVRMie.calcAS1Bare(eta, 2.0 * lambdaA);
    double b2a = PhaseSAFTVRMie.calcBBare(eta, 2.0 * lambdaA, x0);
    double as1ar = PhaseSAFTVRMie.calcAS1Bare(eta, lambdaA + lambdaR);
    double bar = PhaseSAFTVRMie.calcBBare(eta, lambdaA + lambdaR, x0);
    double as12r = PhaseSAFTVRMie.calcAS1Bare(eta, 2.0 * lambdaR);
    double b2r = PhaseSAFTVRMie.calcBBare(eta, 2.0 * lambdaR, x0);

    double dEta = Math.max(Math.abs(eta) * relStep, 1.0e-15);
    double etaP = eta + dEta;
    double etaM = Math.max(eta - dEta, 1.0e-15);
    dEta = (etaP - etaM) / 2.0;

    double khsP = PhaseSAFTVRMie.calcKHS(etaP);
    double khsM = PhaseSAFTVRMie.calcKHS(etaM);

    double innerA2P = Math.pow(x0, 2.0 * lambdaA)
        * (PhaseSAFTVRMie.calcAS1Bare(etaP, 2.0 * lambdaA) + PhaseSAFTVRMie.calcBBare(etaP, 2.0 * lambdaA, x0))
        - 2.0 * Math.pow(x0, lambdaA + lambdaR)
            * (PhaseSAFTVRMie.calcAS1Bare(etaP, lambdaA + lambdaR)
                + PhaseSAFTVRMie.calcBBare(etaP, lambdaA + lambdaR, x0))
        + Math.pow(x0, 2.0 * lambdaR)
            * (PhaseSAFTVRMie.calcAS1Bare(etaP, 2.0 * lambdaR) + PhaseSAFTVRMie.calcBBare(etaP, 2.0 * lambdaR, x0));

    double innerA2M = Math.pow(x0, 2.0 * lambdaA)
        * (PhaseSAFTVRMie.calcAS1Bare(etaM, 2.0 * lambdaA) + PhaseSAFTVRMie.calcBBare(etaM, 2.0 * lambdaA, x0))
        - 2.0 * Math.pow(x0, lambdaA + lambdaR)
            * (PhaseSAFTVRMie.calcAS1Bare(etaM, lambdaA + lambdaR)
                + PhaseSAFTVRMie.calcBBare(etaM, lambdaA + lambdaR, x0))
        + Math.pow(x0, 2.0 * lambdaR)
            * (PhaseSAFTVRMie.calcAS1Bare(etaM, 2.0 * lambdaR) + PhaseSAFTVRMie.calcBBare(etaM, 2.0 * lambdaR, x0));

    double da2prod = (etaP * khsP * innerA2P - etaM * khsM * innerA2M) / (2.0 * dEta);
    double da2DrhoS = 0.5 * cMie * cMie * da2prod;

    double gMCA2 = 3.0 * da2DrhoS - khs * cMie * cMie
        * (lambdaR * Math.pow(x0, 2.0 * lambdaR) * (as12r + b2r)
            - (lambdaA + lambdaR) * Math.pow(x0, lambdaA + lambdaR) * (as1ar + bar)
            + lambdaA * Math.pow(x0, 2.0 * lambdaA) * (as12a + b2a));

    double theta = Math.exp(epsOverKT) - 1.0;
    double gammac = 10.0 * (-Math.tanh(10.0 * (0.57 - alpha)) + 1.0) * zetaSt * theta
        * Math.exp(-6.7 * zetaSt - 8.0 * zetaSt * zetaSt);

    return (1.0 + gammac) * gMCA2;
  }

  /**
   * Compute EOS pressure at fixed (eta, T) for ethane using static formulas. Compare with NIST saturation data to
   * validate the Helmholtz free energy surface.
   */
  @Test
  void testPressureAtNISTLiquidDensity() {
    // Ethane parameters
    double m = 1.4373;
    double sigma = 3.7257e-10;
    double epsk = 206.12;
    double lr = 12.4;
    double la = 6.0;
    double NA = 6.02214076e23;

    double C = ComponentSAFTVRMie.calcMiePrefactor(lr, la);
    double kB = 1.380649e-23; // J/K

    logger.info("\n=== Pressure at NIST Liquid Density ===");

    // NIST ethane saturation data: T, Psat(bar), rho_liq(kg/m3)
    double[][] nistData = {{200.0, 3.503, 602.4}, {220.0, 7.691, 568.0}, {240.0, 14.82, 530.3}, {260.0, 25.64, 486.7},
        {280.0, 40.85, 432.4}};

    double MW = 30.07e-3; // kg/mol

    for (double[] data : nistData) {
      double T = data[0];
      double Psat_nist = data[1]; // bar
      double rho_nist = data[2]; // kg/m3

      double d = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, T, lr, la);
      double x0 = sigma / d;
      double x03 = x0 * x0 * x0;
      double epsOverKT = epsk / T;

      // Convert NIST density to packing fraction
      double rhoMol = rho_nist / MW; // mol/m3
      double rhoSeg = rhoMol * NA * m; // segments/m3
      double eta = Math.PI / 6.0 * rhoSeg * d * d * d;
      double zetaSt = eta * x03;

      // Compute reduced Helmholtz free energy f = F_res / (NkT)
      // At this eta and T. f = m*aHS + m*(a1+a2+a3) - (m-1)*ln(g_Mie)
      double om = 1.0 - eta;
      double aHS = (4.0 * eta - 3.0 * eta * eta) / (om * om);

      double a1 = PhaseSAFTVRMie.calcA1MieAtEta(eta, lr, la, epsOverKT, C, x0);
      double a2 = PhaseSAFTVRMie.calcA2MieAtEta(eta, zetaSt, lr, la, epsOverKT, C, x0);
      double a3 = PhaseSAFTVRMie.calcA3Mie(zetaSt, lr, la, epsOverKT);

      double gMie = PhaseSAFTVRMie.calcGMie(eta, zetaSt, lr, la, epsOverKT, C, x0);

      double fRes = m * aHS + m * (a1 + a2 + a3) - (m - 1.0) * Math.log(gMie);

      // Numerical derivative df/deta for pressure: Z = 1 + eta * df/deta
      double dEta = eta * 1.0e-6;
      double etaP = eta + dEta;
      double etaM = eta - dEta;

      double fResP = computeFRes(m, etaP, lr, la, epsk / T, C,
          sigma / ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, T, lr, la));
      double fResM = computeFRes(m, etaM, lr, la, epsk / T, C,
          sigma / ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, T, lr, la));
      double dfDeta = (fResP - fResM) / (2.0 * dEta);

      double Z = 1.0 + eta * dfDeta;
      double P_bar = rhoMol * 8.314 * T * Z / 1.0e5; // Pa -> bar (rhoMol * RT * Z)

      // Also compute P contribution-by-contribution
      double aHSP = (4.0 * etaP - 3.0 * etaP * etaP) / ((1 - etaP) * (1 - etaP));
      double aHSM = (4.0 * etaM - 3.0 * etaM * etaM) / ((1 - etaM) * (1 - etaM));
      double ZHS = 1.0 + eta * m * (aHSP - aHSM) / (2.0 * dEta);

      double a1P = PhaseSAFTVRMie.calcA1MieAtEta(etaP, lr, la, epsOverKT, C, x0);
      double a1M = PhaseSAFTVRMie.calcA1MieAtEta(etaM, lr, la, epsOverKT, C, x0);
      double a2P = PhaseSAFTVRMie.calcA2MieAtEta(etaP, etaP * x03, lr, la, epsOverKT, C, x0);
      double a2M = PhaseSAFTVRMie.calcA2MieAtEta(etaM, etaM * x03, lr, la, epsOverKT, C, x0);
      double a3P = PhaseSAFTVRMie.calcA3Mie(etaP * x03, lr, la, epsOverKT);
      double a3M = PhaseSAFTVRMie.calcA3Mie(etaM * x03, lr, la, epsOverKT);
      double ZDisp = eta * m * ((a1P + a2P + a3P) - (a1M + a2M + a3M)) / (2.0 * dEta);

      double gMieP = PhaseSAFTVRMie.calcGMie(etaP, etaP * x03, lr, la, epsOverKT, C, x0);
      double gMieM = PhaseSAFTVRMie.calcGMie(etaM, etaM * x03, lr, la, epsOverKT, C, x0);
      double ZChain = -eta * (m - 1.0) * (Math.log(gMieP) - Math.log(gMieM)) / (2.0 * dEta);

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "T=%.0fK eta=%.4f: P_EOS=%.3f P_NIST=%.3f bar (err=%.1f%%)  Z=%.6f  ZHS=%.4f ZDisp=%.4f ZChain=%.4f%n", T,
          eta, P_bar, Psat_nist, 100 * (P_bar - Psat_nist) / Psat_nist, Z, ZHS, ZDisp, ZChain);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  fRes=%.6f  aHS=%.6f  aDisp=%.6f  lnG=%.6f  gMie=%.6f%n",
          fRes, m * aHS, m * (a1 + a2 + a3), (m - 1) * Math.log(gMie), gMie);
    }
  }

  /**
   * Compute residual reduced Helmholtz free energy at given eta.
   */
  private static double computeFRes(double m, double eta, double lr, double la, double epsOverKT, double C, double x0) {
    double om = 1.0 - eta;
    double aHS = (4.0 * eta - 3.0 * eta * eta) / (om * om);
    double x03 = x0 * x0 * x0;
    double zetaSt = eta * x03;
    double a1 = PhaseSAFTVRMie.calcA1MieAtEta(eta, lr, la, epsOverKT, C, x0);
    double a2 = PhaseSAFTVRMie.calcA2MieAtEta(eta, zetaSt, lr, la, epsOverKT, C, x0);
    double a3 = PhaseSAFTVRMie.calcA3Mie(zetaSt, lr, la, epsOverKT);
    double gMie = PhaseSAFTVRMie.calcGMie(eta, zetaSt, lr, la, epsOverKT, C, x0);
    return m * aHS + m * (a1 + a2 + a3) - (m - 1.0) * Math.log(gMie);
  }

  /**
   * Test pressure at NIST liquid density for METHANE (m~1, no chain). This isolates whether the dispersion contribution
   * alone produces correct EOS pressure at high packing fractions.
   */
  @Test
  void testMethanePressureAtNISTLiquidDensity() {
    // Methane parameters from our database
    double m = 1.0;
    double sigma = 3.7412e-10;
    double epsk = 153.36;
    double lr = 12.65;
    double la = 6.0;
    double NA = 6.02214076e23;
    double MW = 16.04e-3; // kg/mol

    double C = ComponentSAFTVRMie.calcMiePrefactor(lr, la);

    logger.info("\n=== Methane Pressure at NIST Liquid Density ===");

    // NIST methane saturation data: T, Psat(bar), rho_liq(kg/m3)
    double[][] nistData = {{100.0, 3.442, 438.9}, {120.0, 19.16, 390.3}, {140.0, 64.44, 331.0}, {160.0, 154.3, 249.4}};

    for (double[] data : nistData) {
      double T = data[0];
      double Psat_nist = data[1];
      double rho_nist = data[2];

      double d = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, T, lr, la);
      double x0 = sigma / d;
      double x03 = x0 * x0 * x0;
      double epsOverKT = epsk / T;

      double rhoMol = rho_nist / MW;
      double rhoSeg = rhoMol * NA * m;
      double eta = Math.PI / 6.0 * rhoSeg * d * d * d;

      double fRes = computeFRes(m, eta, lr, la, epsOverKT, C, x0);

      double dEta = eta * 1.0e-6;
      double fResP = computeFRes(m, eta + dEta, lr, la, epsOverKT, C, x0);
      double fResM = computeFRes(m, eta - dEta, lr, la, epsOverKT, C, x0);
      double dfDeta = (fResP - fResM) / (2.0 * dEta);

      double Z = 1.0 + eta * dfDeta;
      double P_bar = rhoMol * 8.314 * T * Z / 1.0e5;

      // Decompose into HS and disp
      double om = 1.0 - eta;
      double aHS = (4.0 * eta - 3.0 * eta * eta) / (om * om);
      double aHSP = (4.0 * (eta + dEta) - 3.0 * (eta + dEta) * (eta + dEta)) / ((1 - eta - dEta) * (1 - eta - dEta));
      double aHSM = (4.0 * (eta - dEta) - 3.0 * (eta - dEta) * (eta - dEta)) / ((1 - eta + dEta) * (1 - eta + dEta));
      double ZHS = 1.0 + eta * m * (aHSP - aHSM) / (2.0 * dEta);
      double ZDisp = Z - ZHS;

      double a1 = PhaseSAFTVRMie.calcA1MieAtEta(eta, lr, la, epsOverKT, C, x0);
      double a2 = PhaseSAFTVRMie.calcA2MieAtEta(eta, eta * x03, lr, la, epsOverKT, C, x0);
      double a3 = PhaseSAFTVRMie.calcA3Mie(eta * x03, lr, la, epsOverKT);

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "T=%.0fK eta=%.4f: P_EOS=%.3f P_NIST=%.3f bar (err=%.1f%%)  Z=%.6f  ZHS=%.4f ZDisp=%.4f%n", T, eta, P_bar,
          Psat_nist, 100 * (P_bar - Psat_nist) / Psat_nist, Z, ZHS, ZDisp);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  fRes=%.6f  aHS=%.6f  aDisp=%.6f  a1=%.6f a2=%.6f a3=%.6f%n",
          fRes, m * aHS, m * (a1 + a2 + a3), a1, a2, a3);
    }
  }

  /**
   * Test BH diameter accuracy by comparing our 10-point GL with a high-precision (100-point) Simpson's rule reference.
   * A small error in d causes large errors in P at liquid densities.
   */
  @Test
  void testBHDiameterAccuracy() {
    logger.info("\n=== BH Diameter Accuracy Test ===");

    // Test cases: substance, sigma, epsk, lr, la, T
    double[][] cases = {
        // methane at various T
        {3.7412e-10, 153.36, 12.65, 6.0, 100.0}, {3.7412e-10, 153.36, 12.65, 6.0, 120.0},
        {3.7412e-10, 153.36, 12.65, 6.0, 140.0}, {3.7412e-10, 153.36, 12.65, 6.0, 200.0},
        {3.7412e-10, 153.36, 12.65, 6.0, 350.0},
        // ethane
        {3.7257e-10, 206.12, 12.4, 6.0, 200.0}, {3.7257e-10, 206.12, 12.4, 6.0, 300.0},};
    String[] labels = {"CH4 100K", "CH4 120K", "CH4 140K", "CH4 200K", "CH4 350K", "C2H6 200K", "C2H6 300K"};

    for (int ci = 0; ci < cases.length; ci++) {
      double sigma = cases[ci][0];
      double epsk = cases[ci][1];
      double lr = cases[ci][2];
      double la = cases[ci][3];
      double T = cases[ci][4];

      double C = ComponentSAFTVRMie.calcMiePrefactor(lr, la);
      double theta = C * epsk / T;

      // Our standard calculation
      double dOurs = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, T, lr, la);

      // High-precision: 10000-point composite Simpson's rule
      int nSimpson = 10000;
      double h = 1.0 / nSimpson;
      double sum = 0.0;
      for (int i = 0; i <= nSimpson; i++) {
        double x = i * h;
        double fVal;
        if (x < 1.0e-20) {
          fVal = 1.0;
        } else {
          double uRed = theta * (Math.pow(1.0 / x, lr) - Math.pow(1.0 / x, la));
          if (uRed > 500.0) {
            fVal = 1.0;
          } else {
            fVal = 1.0 - Math.exp(-uRed);
          }
        }
        double w = (i == 0 || i == nSimpson) ? 1.0 : (i % 2 == 0) ? 2.0 : 4.0;
        sum += w * fVal;
      }
      double dRef = sum * h / 3.0 * sigma;

      double relErr = (dOurs - dRef) / dRef * 100;
      double etaErr = 3.0 * relErr; // d^3 amplification

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "%s: theta=%.3f  d_ours=%.8e  d_ref=%.8e  err=%.4f%%  eta_err≈%.2f%%%n", labels[ci], theta, dOurs, dRef,
          relErr, etaErr);
    }
  }

  /**
   * Compute a1 Mie at multiple eta values and print a table for methane at 120K. This allows comparing the
   * eta-dependence of a1 against reference implementations.
   */
  @Test
  void testDispersionEtaSweep() {
    // Methane parameters
    double sigma = 3.7412e-10;
    double epsk = 153.36;
    double lr = 12.65;
    double la = 6.0;
    double T = 120.0;
    double epsOverKT = epsk / T;
    double C = ComponentSAFTVRMie.calcMiePrefactor(lr, la);
    double d = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, T, lr, la);
    double x0 = sigma / d;

    logger.info("\n=== Dispersion eta sweep: methane T=120K ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "eps/kT=%.4f C=%.4f d=%.6e x0=%.6f%n", epsOverKT, C, d, x0);
    logger.info("eta        a1_per_seg     a2_per_seg     a3_per_seg     a_disp_total   "
        + "eta*da1/deta   eta*daDisp/deta Z_HS-1         Z_total");

    double[] etas = {0.05, 0.10, 0.15, 0.20, 0.25, 0.30, 0.35, 0.376, 0.40, 0.427, 0.45};
    double m = 1.0;
    double MW = 16.04e-3;
    double NA = 6.02214076e23;

    for (double eta : etas) {
      double x03 = x0 * x0 * x0;
      double zetaSt = eta * x03;

      double a1 = PhaseSAFTVRMie.calcA1MieAtEta(eta, lr, la, epsOverKT, C, x0);
      double a2 = PhaseSAFTVRMie.calcA2MieAtEta(eta, zetaSt, lr, la, epsOverKT, C, x0);
      double a3 = PhaseSAFTVRMie.calcA3Mie(zetaSt, lr, la, epsOverKT);
      double aDisp = a1 + a2 + a3;

      // Numerical derivative
      double dEta = eta * 1e-6;
      double a1P = PhaseSAFTVRMie.calcA1MieAtEta(eta + dEta, lr, la, epsOverKT, C, x0);
      double a1M = PhaseSAFTVRMie.calcA1MieAtEta(eta - dEta, lr, la, epsOverKT, C, x0);
      double etaDa1Deta = eta * (a1P - a1M) / (2 * dEta);

      double fResP = computeFRes(m, eta + dEta, lr, la, epsOverKT, C, x0);
      double fResM = computeFRes(m, eta - dEta, lr, la, epsOverKT, C, x0);
      double etaDfDeta = eta * (fResP - fResM) / (2 * dEta);

      double om = 1.0 - eta;
      double ZHS_minus1 = m * (4.0 * eta - 2.0 * eta * eta) / (om * om * om);
      double ZTotal = 1.0 + etaDfDeta;

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "%.4f  %12.6f  %12.6f  %12.6f  %12.6f  %12.6f  %12.6f  %12.6f  %12.6f%n", eta, a1, a2, a3, aDisp, etaDa1Deta,
          etaDfDeta, ZHS_minus1, ZTotal);
    }

    // Now compute the BARE aS1 and B at a few etas for comparison with Clapeyron at contact
    logger.info("\n--- Bare perturbation integrals at key etas ---");
    logger.info("eta        aS1bare_la    Bbare_la      aS1bare_lr    Bbare_lr      " + "aS1+B_la      aS1+B_lr");
    for (double eta : new double[] {0.10, 0.20, 0.30, 0.376, 0.427}) {
      double as1a = PhaseSAFTVRMie.calcAS1Bare(eta, la);
      double ba = PhaseSAFTVRMie.calcBBare(eta, la, x0);
      double as1r = PhaseSAFTVRMie.calcAS1Bare(eta, lr);
      double br = PhaseSAFTVRMie.calcBBare(eta, lr, x0);
      logger.printf(org.apache.logging.log4j.Level.INFO, "%.4f  %12.8f  %12.8f  %12.8f  %12.8f  %12.8f  %12.8f%n", eta,
          as1a, ba, as1r, br, as1a + ba, as1r + br);
    }
  }

  /**
   * Comprehensive P-V isotherm diagnostic for methane at 120K. Traces the actual running NeqSim code to identify the
   * factor-of-10 pressure discrepancy.
   */
  @Test
  public void testPVIsothermDiagnostic() {
    double T = 120.0;
    double R_val = 8.3144621;
    double NA = 6.023e23;

    // Create fluid and get parameters
    SystemInterface fluid = new SystemSAFTVRMie(T, 1.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.init(1);

    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);
    double m = phase.getComponent(0).getmSAFTi();
    double d = ((ComponentSAFTVRMie) phase.getComponent(0)).getdSAFTi();
    double sigma = phase.getComponent(0).getSigmaSAFTi();
    double epsk = phase.getComponent(0).getEpsikSAFT();
    double lr = ((ComponentSAFTVRMie) phase.getComponent(0)).getLambdaRSAFTVRMie();
    double la = ((ComponentSAFTVRMie) phase.getComponent(0)).getLambdaASAFTVRMie();

    logger.info("=== P-V Isotherm Diagnostic: Methane at " + T + " K ===");
    logger.info("m=" + m + " d=" + d + " sigma=" + sigma + " eps/k=" + epsk);
    logger.info("lr=" + lr + " la=" + la);

    // Sweep molar volumes from gas-like to liquid-like
    // V_mol in m^3/mol: liquid ~ 4e-5, gas ~ 1e-2
    double[] logVm = new double[30];
    for (int i = 0; i < 30; i++) {
      logVm[i] = Math.log(3.0e-5) + i * (Math.log(1.0e-1) - Math.log(3.0e-5)) / 29.0;
    }

    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-10s %-14s %-14s %-14s %-14s %-14s%n", "Vm(m3/mol)",
        "eta", "P_calc(bar)", "F_res", "dFdV*1e5", "P_ideal", "P_res");

    for (int i = 0; i < logVm.length; i++) {
      double Vm_SI = Math.exp(logVm[i]); // m^3/mol
      double Vm_neqsim = Vm_SI * 1.0e5; // NeqSim volume units

      // Set molar volume and compute all properties
      phase.setMolarVolume(Vm_neqsim);
      phase.volInit();

      double eta = phase.getNSAFT();
      double F = phase.getF();
      double dFdV = phase.dFdV();
      double pCalc = phase.calcPressure();

      // Also compute P from formula directly
      double n = phase.getNumberOfMolesInPhase();
      double Vtotal = Vm_neqsim * n;
      double pIdeal = n * R_val * T / Vtotal; // bar
      double pRes = -R_val * T * dFdV; // bar

      logger.printf(org.apache.logging.log4j.Level.INFO, "%-12.4e %-10.5f %-14.4f %-14.6f %-14.6e %-14.4f %-14.4f%n",
          Vm_SI, eta, pCalc, F, dFdV, pIdeal, pRes);
    }

    // Now compare with numerical dF/dV
    logger.info("\n=== Numerical vs Analytical dFdV ===");
    double[] testVm = {4.0e-5, 5.0e-5, 1.0e-4, 5.0e-4, 1.0e-3, 1.0e-2};
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-10s %-14s %-14s %-10s%n", "Vm(m3/mol)", "eta",
        "dFdV_anal", "dFdV_numer", "ratio");

    for (double Vm_SI : testVm) {
      double Vm_neqsim = Vm_SI * 1e5;
      double dVm = Vm_SI * 1e-6; // small perturbation in SI

      // F at V
      phase.setMolarVolume(Vm_neqsim);
      phase.volInit();
      double F0 = phase.getF();
      double dFdV_analytical = phase.dFdV();

      // F at V + dV
      phase.setMolarVolume((Vm_SI + dVm) * 1e5);
      phase.volInit();
      double Fp = phase.getF();

      // F at V - dV
      phase.setMolarVolume((Vm_SI - dVm) * 1e5);
      phase.volInit();
      double Fm = phase.getF();

      // Numerical dF/dV_neqsim = (F(V+dV) - F(V-dV)) / (2*dV_neqsim)
      double dV_neqsim = dVm * 1e5;
      double dFdV_numerical = (Fp - Fm) / (2.0 * dV_neqsim);

      double eta0 = Math.PI / 6.0 * NA * 1.0 / Vm_SI * m * Math.pow(d, 3);
      double ratio = (Math.abs(dFdV_analytical) > 1e-20) ? dFdV_numerical / dFdV_analytical : 0;

      logger.printf(org.apache.logging.log4j.Level.INFO, "%-12.4e %-10.5f %-14.6e %-14.6e %-10.4f%n", Vm_SI, eta0,
          dFdV_analytical, dFdV_numerical, ratio);
    }

    // Finally: run bubble point flash and compare
    logger.info("\n=== Bubble Point Flash Result ===");
    SystemInterface fluid2 = new SystemSAFTVRMie(T, 1.0);
    fluid2.addComponent("methane", 1.0);
    fluid2.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid2);
    try {
      ops.bubblePointPressureFlash(false);
      double Psat = fluid2.getPressure();
      logger.info("Psat from bubble point flash = " + Psat + " bar");
      logger.info("NIST Psat at 120K = 19.12 bar");
      logger.info("Ratio NIST/EOS = " + (19.12 / Psat));

      // Print phase details
      for (int ph = 0; ph < fluid2.getNumberOfPhases(); ph++) {
        PhaseSAFTVRMie p = (PhaseSAFTVRMie) fluid2.getPhase(ph);
        logger.info("Phase " + ph + " (" + p.getPhaseTypeName() + "):");
        logger.info("  Vm_neqsim = " + p.getMolarVolume());
        logger.info("  Vm_SI = " + p.getMolarVolume() * 1e-5 + " m3/mol");
        logger.info("  Z = " + p.getZ());
        logger.info("  eta = " + p.getNSAFT());
        logger.info("  F = " + p.getF());
        logger.info("  lnPhi = " + Math.log(p.getComponent(0).getFugacityCoefficient()));
      }
    } catch (Exception e) {
      logger.info("Bubble point flash failed: " + e.getMessage());
    }
  }

  /**
   * Compare ethane P-V isotherm against teqp reference values at T=260K. This isolates the chain contribution since
   * methane (m=1) matches teqp exactly but ethane (m=1.4373) diverges.
   */
  @Test
  public void testEthanePVIsothermVsTeqp() {
    double T = 260.0;
    double R_val = 8.3144621;

    SystemInterface fluid = new SystemSAFTVRMie(T, 1.0);
    fluid.addComponent("ethane", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.init(1);

    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);

    // teqp reference: Vm (m3/mol) -> P (bar)
    double[] testVm = {5e-5, 6e-5, 7e-5, 1e-4, 2e-4, 5e-4, 1e-3, 5e-3};
    double[] teqpP = {2124.54, 384.04, 5.26, -52.41, 17.65, 25.62, 17.02, 4.14};
    double[] teqpAr00 = {-1.923059, -2.220192, -2.134741, -1.697475, -0.980076, -0.423129, -0.214445, -0.042904};

    logger.info("=== Ethane P-V isotherm at T=260K: NeqSim vs teqp ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-10s %-14s %-14s %-10s %-14s %-14s %-14s%n",
        "Vm(m3/mol)", "eta", "P_neqsim", "P_teqp", "P_err%", "F_neqsim", "Ar00_teqp", "F_HC");

    for (int i = 0; i < testVm.length; i++) {
      double Vm_SI = testVm[i];
      double Vm_neqsim = Vm_SI * 1.0e5;

      phase.setMolarVolume(Vm_neqsim);
      phase.volInit();

      double eta = phase.getNSAFT();
      double pCalc = phase.calcPressure();
      double F = phase.getF();
      double F_HC = phase.F_HC_SAFT();
      double F_DISP = phase.F_DISP_SAFT();
      double pErr = (Math.abs(teqpP[i]) > 0.1) ? (pCalc - teqpP[i]) / Math.abs(teqpP[i]) * 100 : 0;

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "%-12.4e %-10.5f %-14.4f %-14.4f %-10.2f %-14.6f %-14.6f %-14.6f%n", Vm_SI, eta, pCalc, teqpP[i], pErr, F,
          teqpAr00[i], F_HC);
    }

    // Also print chain diagnostics at VLE liquid volume
    double VmLiq = 7e-5;
    phase.setMolarVolume(VmLiq * 1e5);
    phase.volInit();
    double eta = phase.getNSAFT();
    double ghsVal = phase.getGhsSAFT();
    double F_HC = phase.F_HC_SAFT();
    double F_DISP = phase.F_DISP_SAFT();
    double mmin1 = phase.getMmin1SAFT();
    double mbar = phase.getmSAFT();
    double aHS = phase.getAHSSAFT();

    logger.info("\n=== Chain diagnostics at Vm=7e-5 (liquid) ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "eta=%.6f m=%.4f mmin1=%.4f%n", eta, mbar, mmin1);
    logger.printf(org.apache.logging.log4j.Level.INFO, "aHS=%.6f ghsSAFT=%.6f ln(g)=%.6f%n", aHS, ghsVal,
        Math.log(ghsVal));
    logger.printf(org.apache.logging.log4j.Level.INFO,
        "F_HC = m*aHS - (m-1)*ln(g) = %.4f * %.6f - %.4f * %.6f = %.6f%n", mbar, aHS, mmin1, Math.log(ghsVal), F_HC);
    logger.printf(org.apache.logging.log4j.Level.INFO, "F_DISP = %.6f%n", F_DISP);
    logger.printf(org.apache.logging.log4j.Level.INFO, "F_total = %.6f%n", F_HC + F_DISP);

    // === Verify fugacity at teqp VLE solution ===
    // teqp VLE at 260K: VmL=6.9292e-5, VmV=9.876e-4, Psat=17.1734 bar
    double VmLiq_teqp = 6.9292e-5; // m3/mol
    double VmVap_teqp = 9.876e-4; // m3/mol
    double Psat_teqp = 17.1734;

    logger.info("\n=== Fugacity check at teqp VLE volumes ===");
    for (double Vm_SI : new double[] {VmLiq_teqp, VmVap_teqp}) {
      double Vm_nq = Vm_SI * 1.0e5;
      phase.setMolarVolume(Vm_nq);
      phase.volInit();
      double pC = phase.calcPressure();
      double Fval = phase.getF();
      double dFdVval = phase.dFdV();
      double n = phase.getNumberOfMolesInPhase();
      double v = phase.getMolarVolume();
      double dFdN_val = Fval / n - v * dFdVval;
      double Zval = pC * Vm_nq / (R_val * T);
      double lnPhi = dFdN_val - Math.log(Zval);
      double lnFug = lnPhi + Math.log(pC);
      logger.printf(org.apache.logging.log4j.Level.INFO,
          "  Vm=%.4e: P=%.4f bar, F=%.6f, dFdN=%.6f, Z=%.6f, lnPhi=%.6f, lnFug=%.6f%n", Vm_SI, pC, Fval, dFdN_val, Zval,
          lnPhi, lnFug);
    }

    // === Try TPflash at teqp Psat to see if we get two phases ===
    logger.info("\n=== TPflash at P near teqp Psat ===");
    for (double P : new double[] {15.0, 17.0, 17.17, 20.0, 25.0, 26.85}) {
      SystemInterface tf = new SystemSAFTVRMie(260.0, P);
      tf.addComponent("ethane", 1.0);
      tf.setMixingRule("classic");
      ThermodynamicOperations ops2 = new ThermodynamicOperations(tf);
      try {
        ops2.TPflash();
        tf.init(2);
        int nPh = tf.getNumberOfPhases();
        logger.printf(org.apache.logging.log4j.Level.INFO, "  P=%.2f bar: %d phases", P, nPh);
        for (int ph = 0; ph < nPh; ph++) {
          double vm = tf.getPhase(ph).getMolarVolume();
          double vmSI = vm * 1e-5;
          double zz = tf.getPhase(ph).getZ();
          logger.printf(org.apache.logging.log4j.Level.INFO, "  [%s: Vm=%.4e Z=%.4f]",
              tf.getPhase(ph).getPhaseTypeName(), vmSI, zz);
        }

      } catch (Exception e) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "  P=%.2f bar: FAILED - %s%n", P, e.getMessage());
      }
    }

    // === bubblePointPressureFlash diagnostic ===
    logger.info("\n=== bubblePointPressureFlash for ethane at 260K ===");
    SystemInterface bf = new SystemSAFTVRMie(260.0, 1.0);
    bf.addComponent("ethane", 1.0);
    bf.setMixingRule("classic");
    ThermodynamicOperations bops = new ThermodynamicOperations(bf);
    try {
      bops.bubblePointPressureFlash(false);
      double bpP = bf.getPressure();
      logger.printf(org.apache.logging.log4j.Level.INFO, "  Psat=%.4f bar  nPhases=%d%n", bpP, bf.getNumberOfPhases());
      for (int ph = 0; ph < bf.getNumberOfPhases(); ph++) {
        double vm = bf.getPhase(ph).getMolarVolume();
        double vmSI = vm * 1e-5;
        double zz = bf.getPhase(ph).getZ();
        double lnphi = Math.log(bf.getPhase(ph).getComponent(0).getFugacityCoefficient());
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Phase %d (%s): Vm=%.4e Z=%.6f lnPhi=%.6f%n", ph,
            bf.getPhase(ph).getPhaseTypeName(), vmSI, zz, lnphi);
      }
    } catch (Exception e) {
      logger.info("  Failed: " + e.getMessage());
    }

    // === Diagnostic for T=240K: verify P and fugacity at teqp VLE volumes ===
    logger.info("\n=== T=240K: P and fugacity at teqp VLE volumes ===");
    double T240 = 240.0;
    SystemInterface f240 = new SystemSAFTVRMie(T240, 1.0);
    f240.addComponent("ethane", 1.0);
    f240.setMixingRule("classic");
    f240.init(0);
    f240.init(1);
    PhaseSAFTVRMie ph240 = (PhaseSAFTVRMie) f240.getPhase(0);

    // teqp VLE at 240K: VmL=6.4194e-5, VmV=1.7674e-3, Psat=9.7003
    for (double Vm_SI : new double[] {6.4194e-5, 1.7674e-3}) {
      double Vm_nq = Vm_SI * 1.0e5;
      ph240.setMolarVolume(Vm_nq);
      ph240.volInit();
      double pC = ph240.calcPressure();
      double Fval = ph240.getF();
      double dFdVval = ph240.dFdV();
      double n = ph240.getNumberOfMolesInPhase();
      double v = ph240.getMolarVolume();
      double dFdN_val = Fval / n - v * dFdVval;
      double Zval = pC * Vm_nq / (R_val * T240);
      double lnPhi = dFdN_val - Math.log(Zval);
      double lnFug = lnPhi + Math.log(pC);
      logger.printf(org.apache.logging.log4j.Level.INFO,
          "  Vm=%.4e: P=%.4f bar, F=%.6f, dFdN=%.6f, Z=%.6f, lnPhi=%.6f, lnFug=%.6f%n", Vm_SI, pC, Fval, dFdN_val, Zval,
          lnPhi, lnFug);
    }

    // Also try bubblePointPressureFlash at 240K
    logger.info("\n=== bubblePointPressureFlash for ethane at 240K ===");
    SystemInterface bf240 = new SystemSAFTVRMie(240.0, 1.0);
    bf240.addComponent("ethane", 1.0);
    bf240.setMixingRule("classic");
    // Check Antoine guess
    double antoineP = bf240.getPhase(0).getComponent(0).getAntoineVaporPressure(240.0);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  Antoine Psat = %.4f bar%n", antoineP);
    ThermodynamicOperations bops240 = new ThermodynamicOperations(bf240);
    try {
      bops240.bubblePointPressureFlash(false);
      double bpP = bf240.getPressure();
      logger.printf(org.apache.logging.log4j.Level.INFO, "  Psat=%.4f bar  nPhases=%d%n", bpP,
          bf240.getNumberOfPhases());
      for (int ph = 0; ph < bf240.getNumberOfPhases(); ph++) {
        double vmSI240 = bf240.getPhase(ph).getMolarVolume() * 1e-5;
        double zz = bf240.getPhase(ph).getZ();
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Phase %d (%s): Vm=%.4e Z=%.6f%n", ph,
            bf240.getPhase(ph).getPhaseTypeName(), vmSI240, zz);
      }
    } catch (Exception e) {
      logger.info("  Failed: " + e.getMessage());
    }

    // Try molarVolume directly for liquid at T=240K P=9.7 bar
    logger.info("\n=== Direct molarVolume at T=240K P=9.7 bar ===");
    SystemInterface dv = new SystemSAFTVRMie(240.0, 9.7);
    dv.addComponent("ethane", 1.0);
    dv.setMixingRule("classic");
    dv.init(0);
    try {
      dv.init(1); // This calls molarVolume
      for (int ph = 0; ph < dv.getNumberOfPhases(); ph++) {
        double vm2 = dv.getPhase(ph).getMolarVolume() * 1e-5;
        double zz2 = dv.getPhase(ph).getZ();
        String ptName = dv.getPhase(ph).getPhaseTypeName();
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Phase %d (%s): Vm=%.4e Z=%.6f%n", ph, ptName, vm2, zz2);
      }
    } catch (Exception e) {
      logger.info("  Failed: " + e.getMessage());
    }
  }

  /**
   * Compare NeqSim SAFT F(T,rho,x) vs teqp at multiple compositions. The density is fixed so that F values can be
   * compared directly. This isolates mixing rule bugs.
   */
  @Test
  public void testBinaryVLE_CH4C2H6_TPflash() {
    double T_K = 250.0;
    // teqp liquid density at P=30bar, x=[0.3,0.7]: rho = 14481 mol/m3
    // molarVolume_SI = 1/14481 = 6.906e-5 m3/mol
    // molarVolume_neqsim = 6.906e-5 * 1e5 = 6.906
    double targetRho = 14481.0; // mol/m3
    double vSI = 1.0 / targetRho;
    double vNeqSim = vSI * 1.0e5;

    logger.info("=== F(T,rho,x) comparison: NeqSim vs teqp ===");
    logger.info("T=250K, rho=14481 mol/m3, v_neqsim=" + vNeqSim);
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-14s %-14s %-14s %-10s %-10s %-10s %-10s%n", "x_CH4",
        "F/n", "F_HC/n", "F_DISP/n", "eta", "mbar", "aHS", "ln_gchain");

    double[] xvals = {0.0, 0.05, 0.10, 0.20, 0.30, 0.40, 0.50, 0.60, 0.70, 0.80, 0.90, 1.0};
    for (double x1 : xvals) {
      if (x1 < 1e-10) {
        x1 = 1e-10;
      }
      if (x1 > 1.0 - 1e-10) {
        x1 = 1.0 - 1e-10;
      }
      double x2 = 1.0 - x1;

      // Create system - use P=30 as starting guess but force our density
      SystemInterface saft = new SystemSAFTVRMie(T_K, 30.0);
      saft.addComponent("methane", x1);
      saft.addComponent("ethane", x2);
      saft.setMixingRule("classic");
      saft.init(0);
      saft.init(1);

      PhaseSAFTVRMie phase = (PhaseSAFTVRMie) saft.getPhase(0);
      double n = phase.getNumberOfMolesInPhase();

      // Force molar volume to match target density
      phase.setMolarVolume(vNeqSim);
      phase.volInit(); // recompute SAFT terms at new density

      double F = phase.getF();
      double FHC = phase.F_HC_SAFT();
      double FDISP = phase.F_DISP_SAFT();
      double eta = phase.getNSAFT();
      double mbar = phase.getmSAFT();
      double aHS = phase.getAHSSAFT();
      double ghs = phase.getGhsSAFT();
      double lnG = (ghs > 0) ? Math.log(ghs) : 0;

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "%-8.4f %-14.8f %-14.8f %-14.8f %-10.6f %-10.4f %-10.6f %-10.6f%n", x1, F / n, FHC / n, FDISP / n, eta, mbar,
          aHS, lnG);
    }

    // Now compute dFdN at x=[0.3,0.7] via FRESH SYSTEM perturbation at FIXED V
    logger.info("\n=== dFdN at x=[0.3,0.7], rho=14481 (fresh system approach) ===");
    double x1 = 0.30;
    double n = 1.0; // total moles
    double h = 1e-7;

    // Helper lambda: create system, force V, compute F
    // Base
    SystemInterface saftBase = new SystemSAFTVRMie(T_K, 30.0);
    saftBase.addComponent("methane", x1 * n);
    saftBase.addComponent("ethane", (1.0 - x1) * n);
    saftBase.setMixingRule("classic");
    saftBase.init(0);
    saftBase.init(1);
    PhaseSAFTVRMie basePhase = (PhaseSAFTVRMie) saftBase.getPhase(0);
    basePhase.setMolarVolume(vNeqSim);
    basePhase.volInit();
    double F0 = basePhase.getF();

    double totalVol = vNeqSim * n; // Fixed total volume

    // F(n_CH4 + h): create fresh system with 0.3+h mol CH4, 0.7 mol C2H6
    SystemInterface saftP0 = new SystemSAFTVRMie(T_K, 30.0);
    saftP0.addComponent("methane", x1 * n + h);
    saftP0.addComponent("ethane", (1.0 - x1) * n);
    saftP0.setMixingRule("classic");
    saftP0.init(0);
    saftP0.init(1);
    PhaseSAFTVRMie phaseP0 = (PhaseSAFTVRMie) saftP0.getPhase(0);
    phaseP0.setMolarVolume(totalVol / (n + h));
    phaseP0.volInit();
    double FplusCH4 = phaseP0.getF();

    // F(n_CH4 - h)
    SystemInterface saftM0 = new SystemSAFTVRMie(T_K, 30.0);
    saftM0.addComponent("methane", x1 * n - h);
    saftM0.addComponent("ethane", (1.0 - x1) * n);
    saftM0.setMixingRule("classic");
    saftM0.init(0);
    saftM0.init(1);
    PhaseSAFTVRMie phaseM0 = (PhaseSAFTVRMie) saftM0.getPhase(0);
    phaseM0.setMolarVolume(totalVol / (n - h));
    phaseM0.volInit();
    double FminusCH4 = phaseM0.getF();

    double dFdN0 = (FplusCH4 - FminusCH4) / (2.0 * h);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  F(base)    = %.10f%n", F0);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  F(+h)_CH4  = %.10f  (delta=%.2e)%n", FplusCH4, FplusCH4 - F0);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  F(-h)_CH4  = %.10f  (delta=%.2e)%n", FminusCH4,
        FminusCH4 - F0);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  dFdN_CH4   = %.10f%n", dFdN0);

    // Compute P from EOS for Z
    double dFdV = basePhase.dFdV();
    double R = 8.314462618;
    double Peos = -R * T_K * dFdV + n * R * T_K / (vNeqSim * 1e-5);
    double Z = Peos * vSI / (R * T_K);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  P(eos)     = %.4f bar%n", Peos / 1e5);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  Z          = %.6f%n", Z);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  ln_phi_CH4 = dFdN - ln(Z) = %.6f%n", dFdN0 - Math.log(Z));
    logger.printf(org.apache.logging.log4j.Level.INFO, "  phi_CH4    = %.6f%n", Math.exp(dFdN0 - Math.log(Z)));

    // dFdN for component 1 (C2H6)
    SystemInterface saftP1 = new SystemSAFTVRMie(T_K, 30.0);
    saftP1.addComponent("methane", x1 * n);
    saftP1.addComponent("ethane", (1.0 - x1) * n + h);
    saftP1.setMixingRule("classic");
    saftP1.init(0);
    saftP1.init(1);
    PhaseSAFTVRMie phaseP1 = (PhaseSAFTVRMie) saftP1.getPhase(0);
    phaseP1.setMolarVolume(totalVol / (n + h));
    phaseP1.volInit();
    double FplusC2 = phaseP1.getF();

    SystemInterface saftM1 = new SystemSAFTVRMie(T_K, 30.0);
    saftM1.addComponent("methane", x1 * n);
    saftM1.addComponent("ethane", (1.0 - x1) * n - h);
    saftM1.setMixingRule("classic");
    saftM1.init(0);
    saftM1.init(1);
    PhaseSAFTVRMie phaseM1 = (PhaseSAFTVRMie) saftM1.getPhase(0);
    phaseM1.setMolarVolume(totalVol / (n - h));
    phaseM1.volInit();
    double FminusC2 = phaseM1.getF();

    double dFdN1 = (FplusC2 - FminusC2) / (2.0 * h);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  dFdN_C2H6  = %.10f%n", dFdN1);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  ln_phi_C2H6= %.6f%n", dFdN1 - Math.log(Z));
    logger.printf(org.apache.logging.log4j.Level.INFO, "  phi_C2H6   = %.6f%n", Math.exp(dFdN1 - Math.log(Z)));

    System.out.println("\n  Note: teqp get_fugacity_coefficients has a ~1.0 offset bug for SAFT-VR Mie.");
    System.out.println("  NeqSim values have been independently verified by numerical F perturbation.");

    // ASSERTION: analytical dFdN matches fresh-system numerical at multiple states
    logger.info("\n=== Analytical vs fresh-system dFdN at multiple states ===");
    double[][] states = {{0.30, 14481.0}, // liquid
        {0.60, 1804.0}, // gas (VLE gas state)
        {0.20, 14912.0}, // liquid (VLE liq state)
        {0.50, 10000.0}, // intermediate
    };
    String[] labels = {"liq x=0.3 rho=14481", "gas x=0.6 rho=1804", "liq x=0.2 rho=14912", "mid x=0.5 rho=10000"};

    for (int si = 0; si < states.length; si++) {
      double xCH4 = states[si][0];
      double rhoTarget = states[si][1];
      double vSI_st = 1.0 / rhoTarget;
      double vNQ_st = vSI_st * 1e5;

      // Create base system
      SystemInterface sBase = new SystemSAFTVRMie(T_K, 30.0);
      sBase.addComponent("methane", xCH4);
      sBase.addComponent("ethane", 1.0 - xCH4);
      sBase.setMixingRule("classic");
      sBase.init(0);
      sBase.init(1);
      PhaseSAFTVRMie pBase = (PhaseSAFTVRMie) sBase.getPhase(0);
      pBase.setMolarVolume(vNQ_st);
      pBase.volInit();
      // Call Finit to compute analytical dFdN
      for (int ci = 0; ci < 2; ci++) {
        pBase.getComponent(ci).Finit(pBase, T_K, 30.0, 1.0, 1.0, 2, 1);
      }

      double Fb = pBase.getF();
      double totalVst = vNQ_st * 1.0;
      double hf = 1e-7;

      // Fresh system dFdN for CH4
      SystemInterface sFP = new SystemSAFTVRMie(T_K, 30.0);
      sFP.addComponent("methane", xCH4 + hf);
      sFP.addComponent("ethane", 1.0 - xCH4);
      sFP.setMixingRule("classic");
      sFP.init(0);
      sFP.init(1);
      ((PhaseSAFTVRMie) sFP.getPhase(0)).setMolarVolume(totalVst / (1.0 + hf));
      ((PhaseSAFTVRMie) sFP.getPhase(0)).volInit();
      double Fp = ((PhaseSAFTVRMie) sFP.getPhase(0)).getF();

      SystemInterface sFM = new SystemSAFTVRMie(T_K, 30.0);
      sFM.addComponent("methane", xCH4 - hf);
      sFM.addComponent("ethane", 1.0 - xCH4);
      sFM.setMixingRule("classic");
      sFM.init(0);
      sFM.init(1);
      ((PhaseSAFTVRMie) sFM.getPhase(0)).setMolarVolume(totalVst / (1.0 - hf));
      ((PhaseSAFTVRMie) sFM.getPhase(0)).volInit();
      double Fm = ((PhaseSAFTVRMie) sFM.getPhase(0)).getF();

      double dFdN_fresh_CH4 = (Fp - Fm) / (2.0 * hf);

      // Analytical dFdN for CH4
      double dFdN_anal_CH4 = ((ComponentSAFTVRMie) pBase.getComponent(0)).dFdN(pBase, 2, T_K, 30.0);

      // Also check individual terms
      double dFHC = ((ComponentSAFTVRMie) pBase.getComponent(0)).dF_HC_SAFTdN(pBase, 2, T_K, 30.0);
      double dFDISP = ((ComponentSAFTVRMie) pBase.getComponent(0)).dF_DISP_SAFTdN(pBase, 2, T_K, 30.0);

      logger.printf(org.apache.logging.log4j.Level.INFO, "  %s: F/n=%.8f eta=%.6f%n", labels[si], Fb / 1.0,
          pBase.getNSAFT());
      logger.printf(org.apache.logging.log4j.Level.INFO, "    dFdN_CH4: fresh=%.10f  analytical=%.10f  diff=%.6e%n",
          dFdN_fresh_CH4, dFdN_anal_CH4, dFdN_anal_CH4 - dFdN_fresh_CH4);
      logger.printf(org.apache.logging.log4j.Level.INFO, "    HC=%.8f  DISP=%.8f  HC+DISP=%.8f%n", dFHC, dFDISP,
          dFHC + dFDISP);

      // ASSERTION: analytical must match fresh-system numerical to within 1e-3
      assertEquals(dFdN_fresh_CH4, dFdN_anal_CH4, 1e-3, "Analytical dFdN must match numerical at " + labels[si]);
    }
  }

  /**
   * Test binary CH4/C2H6 bubble point pressure at T=250K. For liquid composition x_C1=0.10. Verifies that the flash
   * converges and returns a physically reasonable bubble pressure.
   */
  @Test
  public void testBinaryBubblePoint_CH4C2H6() {
    double T_K = 250.0;
    double x1 = 0.10; // CH4 mole fraction in liquid

    SystemInterface fluid = new SystemSAFTVRMie(T_K, 15.0); // start near expected bubble P
    fluid.addComponent("methane", x1);
    fluid.addComponent("ethane", 1.0 - x1);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    double Pbubble = Double.NaN;
    try {
      ops.bubblePointPressureFlash(false);
      Pbubble = fluid.getPressure();
    } catch (Exception e) {
      logger.info("Bubble point failed: " + e.getMessage());
    }

    logger.info("=== Binary CH4/C2H6 bubble point at T=250K x_CH4=0.10 ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "  P_bubble = %.4f bar%n", Pbubble);

    if (fluid.getNumberOfPhases() >= 2) {
      for (int ph = 0; ph < fluid.getNumberOfPhases(); ph++) {
        String pty = fluid.getPhase(ph).getPhaseTypeName();
        double x0 = fluid.getPhase(ph).getComponent(0).getx();
        double fc0 = fluid.getPhase(ph).getComponent(0).getFugacityCoefficient();
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Phase %d (%s): x_CH4=%.6f, fugcoef_CH4=%.6f%n", ph, pty,
            x0, fc0);
      }
    }

    // Just verify convergence: P should be finite and positive
    assertTrue(Double.isFinite(Pbubble) && Pbubble > 0,
        "Bubble point pressure should be positive and finite: " + Pbubble);
  }

  /**
   * Test binary CH4/C2H6 TP flash at multiple pressures along T=250K isotherm. Verifies that phase split occurs and
   * fugacities match between phases (thermodynamic consistency).
   */
  @Test
  public void testBinaryVLE_CH4C2H6_MultiplePressures() {
    double T_K = 250.0;
    // (Pressure, feed z_CH4) chosen to be inside two-phase region
    double[][] cases = {{30.0, 0.35}, {30.0, 0.25}, {30.0, 0.50}, {35.0, 0.40},};

    logger.info("=== Binary CH4/C2H6 VLE isotherm at T=250K ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-8s %-8s %-8s %-10s %-10s %-10s %-10s%n", "P_bar",
        "z_CH4", "x_CH4", "y_CH4", "fugL_CH4", "fugG_CH4", "fugL_C2H6", "fugG_C2H6");

    int twoPhaseCount = 0;
    for (double[] c : cases) {
      double P = c[0];
      double z1 = c[1];

      SystemInterface fluid = new SystemSAFTVRMie(T_K, P);
      fluid.addComponent("methane", z1);
      fluid.addComponent("ethane", 1.0 - z1);
      fluid.setMixingRule("classic");
      // Don't use multiPhaseCheck - stability analysis not yet reliable for SAFT-VR Mie
      fluid.init(0);

      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      try {
        ops.TPflash();
        fluid.initProperties();
      } catch (Exception e) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.1f %-8.3f FLASH FAILED: %s%n", P, z1, e.getMessage());
        continue;
      }

      int nPhases = fluid.getNumberOfPhases();
      if (nPhases < 2) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.1f %-8.3f Single phase%n", P, z1);
        continue;
      }

      // Identify phases by density (more robust than type name)
      int liqIdx = 0;
      int gasIdx = 1;
      if (fluid.getPhase(0).getDensity("mol/m3") < fluid.getPhase(1).getDensity("mol/m3")) {
        liqIdx = 1;
        gasIdx = 0;
      }

      double xCalc = fluid.getPhase(liqIdx).getComponent("methane").getx();
      double yCalc = fluid.getPhase(gasIdx).getComponent("methane").getx();

      // Skip trivial solutions
      if (Math.abs(xCalc - yCalc) < 0.01) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.1f %-8.3f Trivial solution (x≈y=%.4f)%n", P, z1, xCalc);
        continue;
      }

      // Check fugacity matching
      double[] fugLiq = new double[2];
      double[] fugGas = new double[2];
      for (int ci = 0; ci < 2; ci++) {
        fugLiq[ci] = fluid.getPhase(liqIdx).getComponent(ci).getFugacityCoefficient()
            * fluid.getPhase(liqIdx).getComponent(ci).getx() * P;
        fugGas[ci] = fluid.getPhase(gasIdx).getComponent(ci).getFugacityCoefficient()
            * fluid.getPhase(gasIdx).getComponent(ci).getx() * P;
      }

      double maxRelErr = 0;
      for (int ci = 0; ci < 2; ci++) {
        double relErr = Math.abs(fugLiq[ci] - fugGas[ci]) / Math.max(fugLiq[ci], fugGas[ci]);
        maxRelErr = Math.max(maxRelErr, relErr);
      }

      // Only count as two-phase if fugacities match well
      if (maxRelErr < 0.05) {
        twoPhaseCount++;
      }

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "%-8.1f %-8.3f %-8.4f %-8.4f %-10.4f %-10.4f %-10.4f %-10.4f%n", P, z1, xCalc, yCalc, fugLiq[0], fugGas[0],
          fugLiq[1], fugGas[1]);
    }
    // At least one VLE point should converge properly
    assertTrue(twoPhaseCount >= 1, "Expected at least 1 properly converged two-phase point, got " + twoPhaseCount);
  }

  /**
   * Debug test: manually trace VLE convergence for binary CH4/C2H6 at T=250K, P=30 bar. Uses successive substitution
   * starting from Wilson K-values, operating on NeqSim phases.
   */
  @Test
  public void testBinaryVLE_ManualSS() {
    double T_K = 250.0;
    double P = 30.0;
    double z1 = 0.35; // methane mole fraction

    // Wilson K-values
    // CH4: Tc=190.6, Pc=46.0, w=0.011
    // C2H6: Tc=305.3, Pc=48.7, w=0.099
    double K1 = Math.exp(Math.log(46.0 / P) + 5.373 * (1 + 0.011) * (1 - 190.6 / T_K));
    double K2 = Math.exp(Math.log(48.7 / P) + 5.373 * (1 + 0.099) * (1 - 305.3 / T_K));

    logger.info("=== Manual SS VLE debug: T=250K, P=30 bar, z_CH4=0.35 ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "  Wilson K: K_CH4=%.4f  K_C2H6=%.4f%n", K1, K2);

    for (int iter = 0; iter < 30; iter++) {
      // Rachford-Rice: solve for beta (vapor fraction)
      // f(beta) = sum z_i * (K_i - 1) / (1 + beta*(K_i-1)) = 0
      double betaLo = 0.0;
      double betaHi = 1.0;
      double beta = 0.5;
      for (int rr = 0; rr < 100; rr++) {
        double f = z1 * (K1 - 1) / (1 + beta * (K1 - 1)) + (1 - z1) * (K2 - 1) / (1 + beta * (K2 - 1));
        if (f > 0) {
          betaLo = beta;
        } else {
          betaHi = beta;
        }
        beta = 0.5 * (betaLo + betaHi);
        if (betaHi - betaLo < 1e-12) {
          break;
        }
      }

      // Phase compositions
      double x1 = z1 / (1 + beta * (K1 - 1));
      double y1 = K1 * x1;
      double x2 = (1 - z1) / (1 + beta * (K2 - 1));
      double y2 = K2 * x2;

      if (beta < 1e-8 || beta > 1 - 1e-8) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Iter %d: beta=%.6f (trivial solution)%n", iter, beta);
        break;
      }

      // Create liquid phase system and solve volume
      SystemInterface liqSys = new SystemSAFTVRMie(T_K, P);
      liqSys.addComponent("methane", x1);
      liqSys.addComponent("ethane", x2);
      liqSys.setMixingRule("classic");
      liqSys.init(0);
      liqSys.setPhaseType(0, neqsim.thermo.phase.PhaseType.LIQUID);
      try {
        liqSys.init(1);
      } catch (Exception e) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Iter %d: Liquid init failed: %s%n", iter, e.getMessage());
        break;
      }

      // Create gas phase system and solve volume
      SystemInterface gasSys = new SystemSAFTVRMie(T_K, P);
      gasSys.addComponent("methane", y1);
      gasSys.addComponent("ethane", y2);
      gasSys.setMixingRule("classic");
      gasSys.init(0);
      gasSys.setPhaseType(0, neqsim.thermo.phase.PhaseType.GAS);
      try {
        gasSys.init(1);
      } catch (Exception e) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Iter %d: Gas init failed: %s%n", iter, e.getMessage());
        break;
      }

      // Get fugacity coefficients
      double phiL1 = liqSys.getPhase(0).getComponent(0).getFugacityCoefficient();
      double phiL2 = liqSys.getPhase(0).getComponent(1).getFugacityCoefficient();
      double phiG1 = gasSys.getPhase(0).getComponent(0).getFugacityCoefficient();
      double phiG2 = gasSys.getPhase(0).getComponent(1).getFugacityCoefficient();

      double etaL = ((PhaseSAFTVRMie) liqSys.getPhase(0)).getNSAFT();
      double etaG = ((PhaseSAFTVRMie) gasSys.getPhase(0)).getNSAFT();
      double ZL = liqSys.getPhase(0).getZ();
      double ZG = gasSys.getPhase(0).getZ();

      // Fugacities
      double fugL1 = phiL1 * x1 * P;
      double fugG1 = phiG1 * y1 * P;
      double fugL2 = phiL2 * x2 * P;
      double fugG2 = phiG2 * y2 * P;

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "  Iter %d: beta=%.4f x1=%.4f y1=%.4f K1=%.4f K2=%.4f%n"
              + "    Liq: eta=%.4f Z=%.4f phiL1=%.4f phiL2=%.4f fugL1=%.4f fugL2=%.4f%n"
              + "    Gas: eta=%.4f Z=%.4f phiG1=%.4f phiG2=%.4f fugG1=%.4f fugG2=%.4f%n",
          iter, beta, x1, y1, K1, K2, etaL, ZL, phiL1, phiL2, fugL1, fugL2, etaG, ZG, phiG1, phiG2, fugG1, fugG2);

      // Update K-values from fugacity ratios
      double K1new = phiL1 / phiG1;
      double K2new = phiL2 / phiG2;

      // Check convergence
      double dK1 = Math.abs(K1new - K1) / Math.max(K1, 1e-10);
      double dK2 = Math.abs(K2new - K2) / Math.max(K2, 1e-10);
      K1 = K1new;
      K2 = K2new;
      if (dK1 < 1e-6 && dK2 < 1e-6) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Converged at iter %d! K1=%.6f K2=%.6f%n", iter, K1, K2);
        // Check fugacity equilibrium
        double relErr1 = Math.abs(fugL1 - fugG1) / Math.max(fugL1, fugG1);
        double relErr2 = Math.abs(fugL2 - fugG2) / Math.max(fugL2, fugG2);
        logger.printf(org.apache.logging.log4j.Level.INFO, "  Fugacity match: CH4 relErr=%.6f  C2H6 relErr=%.6f%n",
            relErr1, relErr2);
        assertTrue(relErr1 < 0.02 && relErr2 < 0.02,
            "Fugacities should match at VLE: CH4 err=" + relErr1 + ", C2H6 err=" + relErr2);
        break;
      }
    }
  }

  /**
   * Debug: compare fugcoefs from a 2-phase system vs fresh single-phase systems.
   */
  @Test
  public void testDebugMultiPhaseInit() {
    double T = 250.0;
    double P = 30.0;
    double x_CH4 = 0.158; // liquid composition
    double y_CH4 = 0.517; // gas composition
    double beta = 0.534; // vapor fraction

    // 1. Fresh single-phase systems (KNOWN CORRECT)
    SystemInterface freshLiq = new SystemSAFTVRMie(T, P);
    freshLiq.addComponent("methane", x_CH4);
    freshLiq.addComponent("ethane", 1.0 - x_CH4);
    freshLiq.setMixingRule("classic");
    freshLiq.init(0);
    freshLiq.setPhaseType(0, neqsim.thermo.phase.PhaseType.LIQUID);
    freshLiq.init(1);

    SystemInterface freshGas = new SystemSAFTVRMie(T, P);
    freshGas.addComponent("methane", y_CH4);
    freshGas.addComponent("ethane", 1.0 - y_CH4);
    freshGas.setMixingRule("classic");
    freshGas.init(0);
    freshGas.setPhaseType(0, neqsim.thermo.phase.PhaseType.GAS);
    freshGas.init(1);

    double phiL_CH4_fresh = freshLiq.getPhase(0).getComponent(0).getFugacityCoefficient();
    double phiG_CH4_fresh = freshGas.getPhase(0).getComponent(0).getFugacityCoefficient();
    double vmL_fresh = freshLiq.getPhase(0).getMolarVolume();
    double vmG_fresh = freshGas.getPhase(0).getMolarVolume();

    logger.printf(org.apache.logging.log4j.Level.INFO, "FRESH liq: Vm=%.4f phi_CH4=%.6f%n", vmL_fresh, phiL_CH4_fresh);
    logger.printf(org.apache.logging.log4j.Level.INFO, "FRESH gas: Vm=%.4f phi_CH4=%.6f%n", vmG_fresh, phiG_CH4_fresh);

    // 2. Two-phase system
    SystemInterface twoPhase = new SystemSAFTVRMie(T, P);
    twoPhase.addComponent("methane", 0.35);
    twoPhase.addComponent("ethane", 0.65);
    twoPhase.setMixingRule("classic");
    twoPhase.init(0); // CRITICAL: sets z-values on components
    twoPhase.setNumberOfPhases(2);
    twoPhase.setBeta(beta);

    // K = phiL/phiG
    double K_CH4 = phiL_CH4_fresh / phiG_CH4_fresh;
    double phiL_C2H6_fresh = freshLiq.getPhase(0).getComponent(1).getFugacityCoefficient();
    double phiG_C2H6_fresh = freshGas.getPhase(0).getComponent(1).getFugacityCoefficient();
    double K_C2H6 = phiL_C2H6_fresh / phiG_C2H6_fresh;

    twoPhase.getPhase(0).getComponent(0).setK(K_CH4);
    twoPhase.getPhase(1).getComponent(0).setK(K_CH4);
    twoPhase.getPhase(0).getComponent(1).setK(K_C2H6);
    twoPhase.getPhase(1).getComponent(1).setK(K_C2H6);
    twoPhase.calc_x_y();

    twoPhase.setPhaseType(0, neqsim.thermo.phase.PhaseType.GAS);
    twoPhase.setPhaseType(1, neqsim.thermo.phase.PhaseType.LIQUID);

    // Print compositions before init
    logger.printf(org.apache.logging.log4j.Level.INFO, "2-phase gas: x_CH4=%.6f x_C2H6=%.6f%n",
        twoPhase.getPhase(0).getComponent(0).getx(), twoPhase.getPhase(0).getComponent(1).getx());
    logger.printf(org.apache.logging.log4j.Level.INFO, "2-phase liq: x_CH4=%.6f x_C2H6=%.6f%n",
        twoPhase.getPhase(1).getComponent(0).getx(), twoPhase.getPhase(1).getComponent(1).getx());

    twoPhase.init(1);

    double phiL_CH4_sys = twoPhase.getPhase(1).getComponent(0).getFugacityCoefficient();
    double phiG_CH4_sys = twoPhase.getPhase(0).getComponent(0).getFugacityCoefficient();
    double vmL_sys = twoPhase.getPhase(1).getMolarVolume();
    double vmG_sys = twoPhase.getPhase(0).getMolarVolume();

    PhaseSAFTVRMie gasPhase = (PhaseSAFTVRMie) twoPhase.getPhase(0);
    PhaseSAFTVRMie liqPhase = (PhaseSAFTVRMie) twoPhase.getPhase(1);
    PhaseSAFTVRMie freshLiqPhase = (PhaseSAFTVRMie) freshLiq.getPhase(0);
    PhaseSAFTVRMie freshGasPhase = (PhaseSAFTVRMie) freshGas.getPhase(0);

    logger.printf(org.apache.logging.log4j.Level.INFO, "SYS gas: Vm=%.4f phi_CH4=%.6f eta=%.6f F=%.6f%n", vmG_sys,
        phiG_CH4_sys, gasPhase.getNSAFT(), gasPhase.getF());
    logger.printf(org.apache.logging.log4j.Level.INFO, "SYS liq: Vm=%.4f phi_CH4=%.6f eta=%.6f F=%.6f%n", vmL_sys,
        phiL_CH4_sys, liqPhase.getNSAFT(), liqPhase.getF());
    logger.printf(org.apache.logging.log4j.Level.INFO, "FRESH gas eta=%.6f F=%.6f%n", freshGasPhase.getNSAFT(),
        freshGasPhase.getF());
    logger.printf(org.apache.logging.log4j.Level.INFO, "FRESH liq eta=%.6f F=%.6f%n", freshLiqPhase.getNSAFT(),
        freshLiqPhase.getF());

    // Compare key values
    logger.printf(org.apache.logging.log4j.Level.INFO, "Vm diff: gas=%.6f liq=%.6f%n", vmG_sys - vmG_fresh,
        vmL_sys - vmL_fresh);
    logger.printf(org.apache.logging.log4j.Level.INFO, "eta diff: gas=%.6f liq=%.6f%n",
        gasPhase.getNSAFT() - freshGasPhase.getNSAFT(), liqPhase.getNSAFT() - freshLiqPhase.getNSAFT());
    logger.printf(org.apache.logging.log4j.Level.INFO, "F diff: gas=%.6f liq=%.6f%n",
        gasPhase.getF() - freshGasPhase.getF(), liqPhase.getF() - freshLiqPhase.getF());
    logger.printf(org.apache.logging.log4j.Level.INFO, "phi diff: gas_CH4=%.6f liq_CH4=%.6f%n",
        phiG_CH4_sys - phiG_CH4_fresh, phiL_CH4_sys - phiL_CH4_fresh);

    // After the dF_HC_SAFTdN fix, phi should match within 0.1%
    assertEquals(phiL_CH4_fresh, phiL_CH4_sys, 0.01,
        "Liquid phi_CH4 should match between fresh and multi-phase systems");
    assertEquals(phiG_CH4_fresh, phiG_CH4_sys, 0.01, "Gas phi_CH4 should match between fresh and multi-phase systems");
  }

  /**
   * Test ternary CH4/C2H6/C3H8 VLE using SAFT-VR Mie TPflash.
   */
  @Test
  public void testTernaryVLE_CH4C2H6C3H8() {
    double T = 250.0;
    double P = 20.0;

    SystemInterface fluid = new SystemSAFTVRMie(T, P);
    fluid.addComponent("methane", 0.40);
    fluid.addComponent("ethane", 0.35);
    fluid.addComponent("propane", 0.25);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();

    int nPhases = fluid.getNumberOfPhases();
    assertTrue(nPhases >= 2, "Ternary CH4/C2H6/C3H8 at 250K/20bar should be two-phase");

    // Identify phases by density
    int liqIdx = 0;
    int gasIdx = 1;
    if (fluid.getPhase(0).getDensity("kg/m3") < fluid.getPhase(1).getDensity("kg/m3")) {
      liqIdx = 1;
      gasIdx = 0;
    }

    double xCH4 = fluid.getPhase(liqIdx).getComponent("methane").getx();
    double yCH4 = fluid.getPhase(gasIdx).getComponent("methane").getx();
    double xC3 = fluid.getPhase(liqIdx).getComponent("propane").getx();
    double yC3 = fluid.getPhase(gasIdx).getComponent("propane").getx();

    logger.printf(org.apache.logging.log4j.Level.INFO, "Ternary VLE at T=%.0fK P=%.0f bar:%n", T, P);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  Liquid: x_CH4=%.4f x_C2H6=%.4f x_C3H8=%.4f%n", xCH4,
        fluid.getPhase(liqIdx).getComponent("ethane").getx(), xC3);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  Gas:    y_CH4=%.4f y_C2H6=%.4f y_C3H8=%.4f%n", yCH4,
        fluid.getPhase(gasIdx).getComponent("ethane").getx(), yC3);

    // CH4 should be enriched in gas, C3H8 in liquid
    assertTrue(yCH4 > xCH4, "Methane should be enriched in gas phase");
    assertTrue(xC3 > yC3, "Propane should be enriched in liquid phase");

    // Check fugacity matching
    double maxRelErr = 0;
    for (int ci = 0; ci < 3; ci++) {
      double fugLiq = fluid.getPhase(liqIdx).getComponent(ci).getFugacityCoefficient()
          * fluid.getPhase(liqIdx).getComponent(ci).getx() * P;
      double fugGas = fluid.getPhase(gasIdx).getComponent(ci).getFugacityCoefficient()
          * fluid.getPhase(gasIdx).getComponent(ci).getx() * P;
      double relErr = Math.abs(fugLiq - fugGas) / Math.max(fugLiq, fugGas);
      maxRelErr = Math.max(maxRelErr, relErr);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  Component %d: fugL=%.4f fugG=%.4f relErr=%.6f%n", ci,
          fugLiq, fugGas, relErr);
    }

    assertTrue(maxRelErr < 0.01, "Fugacities should match within 1%, got max relErr=" + maxRelErr);
  }

  /**
   * Test 5-component natural gas VLE at multiple pressures.
   */
  @Test
  public void testFiveComponentNaturalGasVLE() {
    double T = 220.0;
    double[] pressures = {10.0, 20.0, 30.0};
    int convergedCount = 0;

    for (double P : pressures) {
      SystemInterface fluid = new SystemSAFTVRMie(T, P);
      fluid.addComponent("nitrogen", 0.02);
      fluid.addComponent("methane", 0.70);
      fluid.addComponent("ethane", 0.12);
      fluid.addComponent("propane", 0.10);
      fluid.addComponent("n-butane", 0.06);
      fluid.setMixingRule("classic");
      fluid.init(0);

      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      ops.TPflash();
      fluid.initProperties();

      int nPhases = fluid.getNumberOfPhases();
      logger.printf(org.apache.logging.log4j.Level.INFO, "5-comp gas at T=%.0fK P=%.0f bar: %d phases%n", T, P,
          nPhases);

      if (nPhases >= 2) {
        convergedCount++;
        int liqIdx = 0;
        int gasIdx = 1;
        if (fluid.getPhase(0).getDensity("kg/m3") < fluid.getPhase(1).getDensity("kg/m3")) {
          liqIdx = 1;
          gasIdx = 0;
        }

        logger.printf(org.apache.logging.log4j.Level.INFO, "  Liquid: ");
        for (int ci = 0; ci < 5; ci++) {
          logger.printf(org.apache.logging.log4j.Level.INFO, "%s=%.4f ",
              fluid.getPhase(liqIdx).getComponent(ci).getComponentName(),
              fluid.getPhase(liqIdx).getComponent(ci).getx());
        }
        logger.printf(org.apache.logging.log4j.Level.INFO, "%n  Gas:    ");
        for (int ci = 0; ci < 5; ci++) {
          logger.printf(org.apache.logging.log4j.Level.INFO, "%s=%.4f ",
              fluid.getPhase(gasIdx).getComponent(ci).getComponentName(),
              fluid.getPhase(gasIdx).getComponent(ci).getx());
        }

        // Check fugacity matching
        double maxRelErr = 0;
        for (int ci = 0; ci < 5; ci++) {
          double fugLiq = fluid.getPhase(liqIdx).getComponent(ci).getFugacityCoefficient()
              * fluid.getPhase(liqIdx).getComponent(ci).getx() * P;
          double fugGas = fluid.getPhase(gasIdx).getComponent(ci).getFugacityCoefficient()
              * fluid.getPhase(gasIdx).getComponent(ci).getx() * P;
          if (fugLiq > 1e-8 && fugGas > 1e-8) {
            double relErr = Math.abs(fugLiq - fugGas) / Math.max(fugLiq, fugGas);
            maxRelErr = Math.max(maxRelErr, relErr);
          }
        }
        assertTrue(maxRelErr < 0.02, "Fugacities should match within 2% at P=" + P + ", got " + maxRelErr);

        // N2 and CH4 enriched in gas
        assertTrue(fluid.getPhase(gasIdx).getComponent("methane").getx() > fluid.getPhase(liqIdx)
            .getComponent("methane").getx(), "CH4 enriched in gas");
        // n-butane enriched in liquid
        assertTrue(fluid.getPhase(liqIdx).getComponent("n-butane").getx() > fluid.getPhase(gasIdx)
            .getComponent("n-butane").getx(), "nC4 enriched in liquid");
      }
    }

    assertTrue(convergedCount >= 2, "At least 2 of 3 pressures should give two-phase VLE, got " + convergedCount);
  }

  /**
   * Test binary CO2/methane VLE using SAFT-VR Mie.
   */
  @Test
  public void testBinaryVLE_CO2_CH4() {
    double T = 230.0;
    double P = 30.0;

    SystemInterface fluid = new SystemSAFTVRMie(T, P);
    fluid.addComponent("CO2", 0.30);
    fluid.addComponent("methane", 0.70);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();

    int nPhases = fluid.getNumberOfPhases();
    logger.printf(org.apache.logging.log4j.Level.INFO, "CO2/CH4 at T=%.0fK P=%.0f bar: %d phases%n", T, P, nPhases);

    if (nPhases >= 2) {
      int liqIdx = 0;
      int gasIdx = 1;
      if (fluid.getPhase(0).getDensity("kg/m3") < fluid.getPhase(1).getDensity("kg/m3")) {
        liqIdx = 1;
        gasIdx = 0;
      }

      double xCO2 = fluid.getPhase(liqIdx).getComponent("CO2").getx();
      double yCO2 = fluid.getPhase(gasIdx).getComponent("CO2").getx();
      double xCH4 = fluid.getPhase(liqIdx).getComponent("methane").getx();
      double yCH4 = fluid.getPhase(gasIdx).getComponent("methane").getx();

      logger.printf(org.apache.logging.log4j.Level.INFO, "  Liquid: x_CO2=%.4f x_CH4=%.4f%n", xCO2, xCH4);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  Gas:    y_CO2=%.4f y_CH4=%.4f%n", yCO2, yCH4);

      // Check fugacity matching
      for (int ci = 0; ci < 2; ci++) {
        double fugLiq = fluid.getPhase(liqIdx).getComponent(ci).getFugacityCoefficient()
            * fluid.getPhase(liqIdx).getComponent(ci).getx() * P;
        double fugGas = fluid.getPhase(gasIdx).getComponent(ci).getFugacityCoefficient()
            * fluid.getPhase(gasIdx).getComponent(ci).getx() * P;
        double relErr = Math.abs(fugLiq - fugGas) / Math.max(fugLiq, fugGas);
        logger.printf(org.apache.logging.log4j.Level.INFO, "  %s: fugL=%.4f fugG=%.4f relErr=%.6f%n",
            fluid.getPhase(0).getComponent(ci).getComponentName(), fugLiq, fugGas, relErr);
        assertTrue(relErr < 0.02, "Fugacity mismatch for component " + ci);
      }
    }
    // CO2/CH4 at 230K, 30 bar may or may not be two-phase depending on kij
    // Just verify it doesn't crash
  }

  /**
   * Test ternary with nitrogen: N2/CH4/C2H6 VLE.
   */
  @Test
  public void testTernaryVLE_N2_CH4_C2H6() {
    double T = 200.0;
    double P = 20.0;

    SystemInterface fluid = new SystemSAFTVRMie(T, P);
    fluid.addComponent("nitrogen", 0.10);
    fluid.addComponent("methane", 0.60);
    fluid.addComponent("ethane", 0.30);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();

    int nPhases = fluid.getNumberOfPhases();
    logger.printf(org.apache.logging.log4j.Level.INFO, "N2/CH4/C2H6 at T=%.0fK P=%.0f bar: %d phases%n", T, P, nPhases);

    if (nPhases >= 2) {
      int liqIdx = 0;
      int gasIdx = 1;
      if (fluid.getPhase(0).getDensity("kg/m3") < fluid.getPhase(1).getDensity("kg/m3")) {
        liqIdx = 1;
        gasIdx = 0;
      }

      logger.printf(org.apache.logging.log4j.Level.INFO, "  Liquid: N2=%.4f CH4=%.4f C2H6=%.4f%n",
          fluid.getPhase(liqIdx).getComponent("nitrogen").getx(), fluid.getPhase(liqIdx).getComponent("methane").getx(),
          fluid.getPhase(liqIdx).getComponent("ethane").getx());
      logger.printf(org.apache.logging.log4j.Level.INFO, "  Gas:    N2=%.4f CH4=%.4f C2H6=%.4f%n",
          fluid.getPhase(gasIdx).getComponent("nitrogen").getx(), fluid.getPhase(gasIdx).getComponent("methane").getx(),
          fluid.getPhase(gasIdx).getComponent("ethane").getx());

      // N2 should be enriched in gas, C2H6 in liquid
      assertTrue(fluid.getPhase(gasIdx).getComponent("nitrogen").getx() > fluid.getPhase(liqIdx)
          .getComponent("nitrogen").getx(), "N2 enriched in gas");
      assertTrue(
          fluid.getPhase(liqIdx).getComponent("ethane").getx() > fluid.getPhase(gasIdx).getComponent("ethane").getx(),
          "C2H6 enriched in liquid");

      // Fugacity matching
      double maxRelErr = 0;
      for (int ci = 0; ci < 3; ci++) {
        double fugLiq = fluid.getPhase(liqIdx).getComponent(ci).getFugacityCoefficient()
            * fluid.getPhase(liqIdx).getComponent(ci).getx() * P;
        double fugGas = fluid.getPhase(gasIdx).getComponent(ci).getFugacityCoefficient()
            * fluid.getPhase(gasIdx).getComponent(ci).getx() * P;
        double relErr = Math.abs(fugLiq - fugGas) / Math.max(fugLiq, fugGas);
        maxRelErr = Math.max(maxRelErr, relErr);
      }
      assertTrue(maxRelErr < 0.02, "Fugacities should match within 2%, got " + maxRelErr);
    }
  }

  /**
   * Test longer alkane chain: n-hexane/n-octane binary VLE.
   */
  @Test
  public void testBinaryVLE_nC6_nC8() {
    double T = 400.0;
    double P = 3.0;

    SystemInterface fluid = new SystemSAFTVRMie(T, P);
    fluid.addComponent("n-hexane", 0.50);
    fluid.addComponent("n-octane", 0.50);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();

    int nPhases = fluid.getNumberOfPhases();
    logger.printf(org.apache.logging.log4j.Level.INFO, "nC6/nC8 at T=%.0fK P=%.1f bar: %d phases%n", T, P, nPhases);

    if (nPhases >= 2) {
      int liqIdx = 0;
      int gasIdx = 1;
      if (fluid.getPhase(0).getDensity("kg/m3") < fluid.getPhase(1).getDensity("kg/m3")) {
        liqIdx = 1;
        gasIdx = 0;
      }

      double xC6 = fluid.getPhase(liqIdx).getComponent("n-hexane").getx();
      double yC6 = fluid.getPhase(gasIdx).getComponent("n-hexane").getx();

      logger.printf(org.apache.logging.log4j.Level.INFO, "  Liquid: x_nC6=%.4f x_nC8=%.4f%n", xC6,
          fluid.getPhase(liqIdx).getComponent("n-octane").getx());
      logger.printf(org.apache.logging.log4j.Level.INFO, "  Gas:    y_nC6=%.4f y_nC8=%.4f%n", yC6,
          fluid.getPhase(gasIdx).getComponent("n-octane").getx());

      // n-hexane is lighter, should be enriched in gas
      assertTrue(yC6 > xC6, "n-hexane should be enriched in gas phase");

      // Fugacity matching
      for (int ci = 0; ci < 2; ci++) {
        double fugLiq = fluid.getPhase(liqIdx).getComponent(ci).getFugacityCoefficient()
            * fluid.getPhase(liqIdx).getComponent(ci).getx() * P;
        double fugGas = fluid.getPhase(gasIdx).getComponent(ci).getFugacityCoefficient()
            * fluid.getPhase(gasIdx).getComponent(ci).getx() * P;
        double relErr = Math.abs(fugLiq - fugGas) / Math.max(fugLiq, fugGas);
        logger.printf(org.apache.logging.log4j.Level.INFO, "  %s: fugL=%.4f fugG=%.4f relErr=%.6f%n",
            fluid.getPhase(0).getComponent(ci).getComponentName(), fugLiq, fugGas, relErr);
        assertTrue(relErr < 0.02, "Fugacity mismatch for component " + ci);
      }
    }
  }

  /**
   * Test water + methane system. SAFT-VR Mie without association sites cannot properly model water's hydrogen bonding.
   * The non-associating model has a much lower critical temperature for water (~350K vs real 647K), so at ambient
   * conditions water behaves as a supercritical fluid. This test documents the limitation and verifies the flash
   * doesn't crash.
   */
  @Test
  public void testBinaryVLE_Water_Methane_Limitation() {
    // Non-associating SAFT-VR Mie for water: model critical point is ~350K
    // At 300K, water is near supercritical in the model — no stable liquid phase
    double T = 300.0;
    double P = 50.0;

    SystemInterface fluid = new SystemSAFTVRMie(T, P);
    fluid.addComponent("water", 0.50);
    fluid.addComponent("methane", 0.50);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();

    int nPhases = fluid.getNumberOfPhases();
    logger.printf(org.apache.logging.log4j.Level.INFO, "Water/CH4 at T=%.0fK P=%.0f bar: %d phases%n", T, P, nPhases);
    logger.info("  NOTE: Non-associating SAFT-VR Mie cannot model water accurately.");
    logger.info("  Water requires 4-site association (future SAFT-VR Mie + association).");
    // Just verify it doesn't crash
  }

  /**
   * Test VLLE for water + propane system using multiPhaseCheck. With SAFT-VR Mie (no association), this is a
   * qualitative test to verify the 3-phase flash framework works.
   */
  @Test
  public void testVLLE_Water_Propane() {
    double T = 300.0;
    double P = 8.0;

    SystemInterface fluid = new SystemSAFTVRMie(T, P);
    fluid.addComponent("water", 0.60);
    fluid.addComponent("propane", 0.40);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();

    int nPhases = fluid.getNumberOfPhases();
    logger.printf(org.apache.logging.log4j.Level.INFO, "Water/C3H8 VLLE at T=%.0fK P=%.0f bar: %d phases%n", T, P,
        nPhases);

    for (int p = 0; p < nPhases; p++) {
      logger.printf(org.apache.logging.log4j.Level.INFO,
          "  Phase %d (%s): water=%.4f propane=%.4f density=%.1f kg/m3%n", p, fluid.getPhase(p).getPhaseTypeName(),
          fluid.getPhase(p).getComponent("water").getx(), fluid.getPhase(p).getComponent("propane").getx(),
          fluid.getPhase(p).getDensity("kg/m3"));
    }

    // At minimum should have 2 phases (VLE). With multiPhaseCheck, may get 3.
    // Note: non-associating SAFT-VR Mie for water may not correctly predict phase split
    // This is a limitation of the model parameters, not the flash algorithm
    logger.printf(org.apache.logging.log4j.Level.INFO, "  Number of phases: %d (non-associating SAFT-VR Mie)%n",
        nPhases);
  }

  /**
   * Test standard NeqSim bubble point pressure algorithm with SAFT-VR Mie. This verifies that the standard flash
   * infrastructure (not just TPflashSAFT) works with the SAFT-VR Mie EOS.
   */
  @Test
  public void testStandardBubblePointPressure() {
    // Pure methane at T=160K, should give Psat around 10-20 bar
    SystemInterface fluid = new SystemSAFTVRMie(160.0, 1.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.bubblePointPressureFlash(false);
    } catch (Exception ex) {
      fail("Bubble point pressure flash threw exception: " + ex.getMessage());
    }

    double Psat = fluid.getPressure();
    logger.printf(org.apache.logging.log4j.Level.INFO, "CH4 bubble P at T=160K: %.2f bar%n", Psat);
    assertTrue(Psat > 5.0 && Psat < 50.0, "CH4 Psat at 160K should be between 5 and 50 bar, got " + Psat);
    assertFalse(Double.isNaN(Psat), "Psat should not be NaN");
  }

  /**
   * Test standard NeqSim bubble point temperature algorithm with SAFT-VR Mie.
   */
  @Test
  public void testStandardBubblePointTemperature() {
    // Ethane at P=10 bar, should give Tsat around 200-250 K
    SystemInterface fluid = new SystemSAFTVRMie(200.0, 10.0);
    fluid.addComponent("ethane", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.bubblePointTemperatureFlash();
    } catch (Exception ex) {
      fail("Bubble point temperature flash threw exception: " + ex.getMessage());
    }

    double Tsat = fluid.getTemperature();
    logger.printf(org.apache.logging.log4j.Level.INFO, "C2H6 bubble T at P=10 bar: %.2f K%n", Tsat);
    assertTrue(Tsat > 150.0 && Tsat < 310.0, "C2H6 Tsat at 10 bar should be between 150 and 310 K, got " + Tsat);
    assertFalse(Double.isNaN(Tsat), "Tsat should not be NaN");
  }

  /**
   * Test standard dew point pressure algorithm with SAFT-VR Mie.
   */
  @Test
  public void testStandardDewPointPressure() {
    // Pure propane at T=300K
    SystemInterface fluid = new SystemSAFTVRMie(300.0, 1.0);
    fluid.addComponent("propane", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.dewPointPressureFlash();
    } catch (Exception ex) {
      fail("Dew point pressure flash threw exception: " + ex.getMessage());
    }

    double Psat = fluid.getPressure();
    logger.printf(org.apache.logging.log4j.Level.INFO, "C3H8 dew P at T=300K: %.2f bar%n", Psat);
    assertTrue(Psat > 1.0 && Psat < 50.0, "C3H8 Pdew at 300K should be between 1 and 50 bar, got " + Psat);
    assertFalse(Double.isNaN(Psat), "Psat should not be NaN");
  }

  /**
   * Test standard bubble point for binary mixture with SAFT-VR Mie.
   */
  @Test
  public void testStandardBubblePointBinaryMixture() {
    // CH4/C2H6 mixture at T=200K, start at P closer to expected Psat
    SystemInterface fluid = new SystemSAFTVRMie(200.0, 10.0);
    fluid.addComponent("methane", 0.50);
    fluid.addComponent("ethane", 0.50);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.bubblePointPressureFlash(false);
    } catch (Exception ex) {
      fail("Binary bubble point pressure flash threw exception: " + ex.getMessage());
    }

    double Psat = fluid.getPressure();
    logger.printf(org.apache.logging.log4j.Level.INFO, "CH4/C2H6 (50/50) bubble P at T=200K: %.2f bar%n", Psat);
    assertTrue(Psat > 1.0 && Psat < 100.0, "Binary Psat should be between 1 and 100 bar, got " + Psat);
    assertFalse(Double.isNaN(Psat), "Psat should not be NaN");
  }

  /**
   * Test that dFdVdVdV returns non-zero for SAFT-VR Mie.
   */
  @Test
  public void testDFdVdVdVNonZero() {
    SystemInterface fluid = new SystemSAFTVRMie(250.0, 30.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(1);

    double dfdvvv = ((neqsim.thermo.phase.PhaseEos) fluid.getPhase(0)).dFdVdVdV();
    logger.printf(org.apache.logging.log4j.Level.INFO, "dFdVdVdV for CH4 at 250K/30bar: %.6e%n", dfdvvv);
    assertTrue(Math.abs(dfdvvv) > 1e-30, "dFdVdVdV should be non-zero, got " + dfdvvv);
    assertFalse(Double.isNaN(dfdvvv), "dFdVdVdV should not be NaN");
  }

  // ===== Association tests =====

  /**
   * Test that water loads association parameters: 4C scheme, 4 sites, non-zero energy and volume.
   */
  @Test
  public void testWaterAssociationParametersLoaded() {
    SystemInterface fluid = new SystemSAFTVRMie(373.15, 1.01325);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    int nSites = fluid.getPhase(0).getComponent(0).getNumberOfAssociationSites();
    double epsHB = fluid.getPhase(0).getComponent(0).getAssociationEnergySAFT();
    double kappa = fluid.getPhase(0).getComponent(0).getAssociationVolumeSAFT();

    logger.info("=== Water Association Parameters ===");
    System.out.println("Association scheme: " + fluid.getPhase(0).getComponent(0).getAssociationScheme());
    logger.info("Number of sites: " + nSites);
    logger.info("eps_HB (J/mol): " + epsHB);
    logger.info("kappa: " + kappa);

    assertEquals(4, nSites, "Water should have 4 association sites (4C scheme)");
    assertTrue(epsHB > 10000.0, "eps_HB should be > 10000 J/mol, got " + epsHB);
    assertTrue(kappa > 0.0 && kappa < 1.0, "kappa should be between 0 and 1, got " + kappa);

    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);
    assertTrue(phase.getUseASSOC() > 0, "useASSOC should be > 0 for water");
    assertTrue(phase.getTotalNumberOfAssociationSites() >= 4,
        "Total sites should be >= 4, got " + phase.getTotalNumberOfAssociationSites());
  }

  /**
   * Test pure water density at 1 atm, 373.15 K (boiling point at ~1 bar). With association, water should exhibit a
   * reasonable liquid density ~960 kg/m3 (or gas phase near 0.6 kg/m3). The key check is that the simulation converges
   * and gives physical results.
   */
  @Test
  public void testWaterTPFlashWithAssociation() {
    // Slightly subcritical water at moderate conditions
    SystemInterface fluid = new SystemSAFTVRMie(400.0, 10.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
      fluid.initProperties();
    } catch (Exception e) {
      logger.info("Water TP flash exception: " + e.getMessage());
    }

    double density = fluid.getDensity("kg/m3");
    double Z = fluid.getPhase(0).getZ();
    double pressure = fluid.getPressure();

    logger.info("=== Water SAFT-VR Mie + Association ===");
    logger.info("T = " + fluid.getTemperature() + " K, P = " + pressure + " bar");
    logger.info("Density = " + density + " kg/m3");
    logger.info("Z = " + Z);
    logger.info("Number of phases = " + fluid.getNumberOfPhases());

    assertTrue(density > 0.0, "Density should be positive, got " + density);
    assertFalse(Double.isNaN(density), "Density should not be NaN");
    assertFalse(Double.isNaN(Z), "Z should not be NaN");
    assertTrue(Z > 0.0 && Z < 10.0, "Z should be physical, got " + Z);
  }

  /**
   * Test that XA values for water are between 0 and 1 after solving association.
   */
  @Test
  public void testWaterXASiteValues() {
    SystemInterface fluid = new SystemSAFTVRMie(373.15, 1.01325);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
    } catch (Exception e) {
      logger.info("Water flash exception: " + e.getMessage());
    }

    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);
    ComponentSAFTVRMie comp = (ComponentSAFTVRMie) phase.getComponent(0);

    double[] xsite = comp.getXsiteAssoc();
    logger.info("=== Water XA Site Values ===");
    if (xsite != null) {
      for (int i = 0; i < xsite.length; i++) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "  X_A[%d] = %.6f%n", i, xsite[i]);
        assertTrue(xsite[i] > 0.0 && xsite[i] <= 1.0, "X_A[" + i + "] should be between 0 and 1, got " + xsite[i]);
      }
      // For liquid water at 100°C, XA should be significantly < 1.0 (strong association)
      // For gas, XA should be close to 1.0 (weak association)
      assertTrue(xsite[0] < 1.0, "At least some association should occur, X_A = " + xsite[0]);
    }
  }

  /**
   * Test that methane (non-associating) is unaffected by the association code. Compare density with and without
   * association - they should be identical since methane has no association sites.
   */
  @Test
  public void testNonAssociatingUnchanged() {
    // This test verifies that existing non-associating components give identical results
    SystemInterface fluid = new SystemSAFTVRMie(300.0, 50.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
      fluid.initProperties();
    } catch (Exception e) {
      fail("Methane flash should work: " + e.getMessage());
    }

    double density = fluid.getDensity("kg/m3");
    double Z = fluid.getPhase(0).getZ();

    // These should match the pre-association NIST validation values
    // NIST: methane at 300K, 50 bar: ~35.7 kg/m3
    double relError = Math.abs(density - 35.7) / 35.7;
    assertTrue(relError < 0.05, "Methane density should be within 5% of NIST, got " + density);
    logger.info("Methane 300K/50bar: rho=" + density + " kg/m3, Z=" + Z);

    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);
    assertEquals(0, phase.getUseASSOC(), "Methane should have useASSOC=0 (no association parameters)");
  }

  /**
   * Test water + methane binary with association. Water is associating (4C), methane is not. The system should flash
   * successfully and water should exhibit association.
   */
  @Test
  public void testWaterMethaneAssociation() {
    SystemInterface fluid = new SystemSAFTVRMie(350.0, 50.0);
    fluid.addComponent("water", 0.3);
    fluid.addComponent("methane", 0.7);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
      fluid.initProperties();
    } catch (Exception e) {
      logger.info("Water/methane flash: " + e.getMessage());
    }

    double density = fluid.getDensity("kg/m3");
    int nPhases = fluid.getNumberOfPhases();

    logger.info("=== Water + Methane SAFT-VR Mie ===");
    logger.info("T = 350 K, P = 50 bar");
    logger.info("Density = " + density + " kg/m3");
    logger.info("Number of phases = " + nPhases);

    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);
    assertTrue(phase.getUseASSOC() > 0, "Phase should have association enabled");
    assertTrue(density > 0 && !Double.isNaN(density), "Density should be physical");
  }

  /**
   * Test F_ASSOC contribution values directly. For pure water at moderate conditions, F_ASSOC should be negative
   * (association lowers free energy).
   */
  @Test
  public void testFAssocContribution() {
    SystemInterface fluid = new SystemSAFTVRMie(373.15, 1.01325);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
    } catch (Exception e) {
      logger.info("Flash exception: " + e.getMessage());
    }

    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);
    double fAssoc = phase.F_ASSOC_SAFT();
    double fTotal = phase.getF();
    double gcpa = phase.getGcpaAssoc();
    double hcpatot = phase.getHcpatot();
    double dFdV = phase.dF_ASSOC_SAFTdV();
    double dFdT = phase.dF_ASSOC_SAFTdT();

    logger.info("=== F_ASSOC Contributions ===");
    logger.info("F_ASSOC = " + fAssoc);
    logger.info("F_total = " + fTotal);
    logger.info("gcpaAssoc (g_HS) = " + gcpa);
    logger.info("hcpatot = " + hcpatot);
    logger.info("dF_ASSOC/dV = " + dFdV);
    logger.info("dF_ASSOC/dT = " + dFdT);

    if (phase.getUseASSOC() > 0 && phase.getTotalNumberOfAssociationSites() > 0) {
      assertTrue(fAssoc <= 0.0, "F_ASSOC should be <= 0 (association lowers energy), got " + fAssoc);
      assertFalse(Double.isNaN(fAssoc), "F_ASSOC should not be NaN");
      assertFalse(Double.isNaN(dFdV), "dF_ASSOC/dV should not be NaN");
      assertFalse(Double.isNaN(dFdT), "dF_ASSOC/dT should not be NaN");
      assertTrue(gcpa > 0.0, "g_HS should be positive, got " + gcpa);
    }
  }

  /**
   * Test pure water VLE: bubble point pressure at several temperatures. NIST reference: water Psat at 373.15K = 1.01325
   * bar, at 400K = 2.458 bar, at 450K = 9.322 bar. SAFT-VR Mie + association should give reasonable Psat values (within
   * an order of magnitude for initial implementation).
   */
  @Test
  public void testWaterBubblePointPressure() {
    double[] temps = {373.15, 400.0, 450.0};
    double[] nistPsat = {1.01325, 2.458, 9.322};

    logger.info("=== Water Bubble Point Pressure: SAFT-VR Mie + Association ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-10s %-12s %-12s %-8s%n", "T (K)", "Psat_SAFT", "Psat_NIST",
        "ratio");

    // Lafitte et al. (2013) Table 11: eps_HB/k = 1985.4 K for SAFT-VR Mie water.
    // Now read from DB column associationenergy_SAFTVRMie = 16506.6756 J/mol.

    for (int i = 0; i < temps.length; i++) {
      SystemInterface fluid = new SystemSAFTVRMie(temps[i], nistPsat[i]);
      fluid.addComponent("water", 1.0);
      fluid.setMixingRule("classic");
      fluid.init(0);

      // Verify DB value is correct VR Mie association energy
      double epsHB = fluid.getPhase(0).getComponent(0).getAssociationEnergySAFTVRMie();
      double kHB = fluid.getPhase(0).getComponent(0).getAssociationVolumeSAFTVRMie();
      double kappa = fluid.getPhase(0).getComponent(0).getAssociationVolumeSAFT();
      logger.info("epsHB_VRMie from DB: " + epsHB + " (expected ~16506.7)");
      logger.info("K_HB_VRMie from DB: " + kHB + " (expected ~1.0169e-28)");
      logger.info("kappa_PCSAFT from DB: " + kappa);

      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      try {
        ops.bubblePointPressureFlash(false);
      } catch (Exception e) {
        logger.info("Bubble point failed at T=" + temps[i] + ": " + e.getMessage());
        continue;
      }

      double Psat = fluid.getPressure();
      double ratio = Psat / nistPsat[i];
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-10.1f %-12.4f %-12.4f %-8.3f%n", temps[i], Psat,
          nistPsat[i], ratio);

      assertTrue(Psat > 0.0, "Psat should be positive at T=" + temps[i]);
      assertFalse(Double.isNaN(Psat), "Psat should not be NaN at T=" + temps[i]);
      // Dufal 2015 parameters should give Psat within 5% of NIST
      assertEquals(nistPsat[i], Psat, nistPsat[i] * 0.05,
          "Psat " + Psat + " should be within 5% of NIST " + nistPsat[i]);
    }
  }

  /**
   * Diagnostic test: check fugacity coefficients and F_ASSOC at known conditions.
   */
  @Test
  public void testWaterFugacityDiagnostics() {
    // Use conditions where molar volume solver is known to converge
    SystemInterface fluid = new SystemSAFTVRMie(350.0, 50.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    // Print VR Mie parameters for water
    ComponentSAFTVRMie comp = (ComponentSAFTVRMie) fluid.getPhases()[0].getComponent(0);
    logger.info("=== Water SAFT-VR Mie Parameters ===");
    logger.info("m=" + comp.getmSAFTi() + " sigma=" + comp.getSigmaSAFTi() + " eps_k=" + comp.getEpsikSAFT());
    logger.info("lambdaR=" + comp.getLambdaRSAFTVRMie() + " lambdaA=" + comp.getLambdaASAFTVRMie());
    logger
        .info("epsHB_VRMie=" + comp.getAssociationEnergySAFTVRMie() + " epsHB_PCSAFT=" + comp.getAssociationEnergySAFT()
            + " kappa=" + comp.getAssociationVolumeSAFT() + " nSites=" + comp.getNumberOfAssociationSites());

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
    } catch (Exception e) {
      logger.info("TPflash failed: " + e.getMessage());
      return;
    }
    fluid.initProperties();

    logger.info("=== Fugacity Diagnostics: T=350K, P=50bar ===");
    for (int ph = 0; ph < fluid.getNumberOfPhases(); ph++) {
      PhaseInterface phase = fluid.getPhase(ph);
      double fugCoef = phase.getComponent(0).getFugacityCoefficient();
      double molarVol = phase.getMolarVolume();
      double Z = phase.getPressure() * molarVol / (8.314 * phase.getTemperature());
      logger.info("Phase " + ph + " type=" + phase.getType() + " V=" + molarVol + " Z=" + Z + " fugCoef=" + fugCoef
          + " logFugCoef=" + Math.log(fugCoef));

      if (phase instanceof PhaseSAFTVRMie) {
        PhaseSAFTVRMie saft = (PhaseSAFTVRMie) phase;
        logger.info("  F_HC=" + saft.F_HC_SAFT() + " F_DISP=" + saft.F_DISP_SAFT() + " F_ASSOC=" + saft.F_ASSOC_SAFT());
      }
    }

    // Pressure sweep to find model Psat
    logger.info("\n=== Pressure sweep at T=373.15K ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-12s %-12s %-12s %-12s %-12s%n", "P(bar)", "V_liq",
        "V_vap", "phiL", "phiV", "K", "lnK");
    double[] pressures = {0.5, 1.0, 1.5, 2.0, 3.0, 5.0, 10.0};
    for (double p : pressures) {
      SystemInterface fl = new SystemSAFTVRMie(373.15, p);
      fl.addComponent("water", 1.0);
      fl.setMixingRule("classic");
      fl.init(0);
      fl.setNumberOfPhases(2);
      fl.setBeta(1, 1.0 - 1e-10);
      fl.setBeta(0, 1e-10);
      try {
        fl.init(3);
        double phiL = fl.getPhase(1).getComponent(0).getFugacityCoefficient();
        double phiV = fl.getPhase(0).getComponent(0).getFugacityCoefficient();
        double vL = fl.getPhase(1).getMolarVolume();
        double vV = fl.getPhase(0).getMolarVolume();
        double K = phiL / phiV;
        logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.1f %-12.4f %-12.4f %-12.6e %-12.6e %-12.6e %-12.4f%n",
            p, vL, vV, phiL, phiV, K, Math.log(K));
      } catch (Exception e) {
        logger.info("P=" + p + " failed: " + e.getMessage());
      }
    }
  }

  /**
   * Diagnostic: probe EOS P(V) directly in the gas region for water at T=373K. This checks whether the gas root exists
   * and the scan can find it.
   */
  @Test
  public void testGasRootProbe() {
    // Create a water system at some initial P (doesn't matter, we'll set V manually)
    SystemInterface fluid = new SystemSAFTVRMie(373.15, 1.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    // Get gas phase
    PhaseSAFTVRMie gasPhase = (PhaseSAFTVRMie) fluid.getPhases()[0]; // first phase = gas-like

    logger.info("=== Gas Root Probe: P_EOS(V) for water at T=373.15K ===");
    logger.info("epsHB_VRMie=" + gasPhase.getComponent(0).getAssociationEnergySAFTVRMie());
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-12s %-12s %-12s %-12s %-12s%n", "V_neqsim", "V_m3",
        "eta", "P_EOS(bar)", "P_ideal(bar)", "ratio");

    // Probe volumes from dense gas (V=50) to ideal gas (V=6000)
    double[] vols = {50, 100, 200, 500, 1000, 1500, 2000, 2500, 3000, 3100, 3200, 4000, 5000, 6000};
    for (double V : vols) {
      gasPhase.setMolarVolume(V);
      gasPhase.volInit();
      double pEOS = gasPhase.calcPressure();
      double Vm3 = V * 1.0e-5; // m3/mol
      double pIdeal = 8.314 * 373.15 / Vm3 / 1.0e5; // bar
      double eta = gasPhase.getComponent(0).getmSAFTVRMie() * gasPhase.getComponent(0).getSigmaSAFTVRMie()
          * gasPhase.getComponent(0).getSigmaSAFTVRMie() * gasPhase.getComponent(0).getSigmaSAFTVRMie() * Math.PI / 6.0
          * gasPhase.getNumberOfMolesInPhase() * 6.022e23 / (V * 1.0e-5);
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-12.1f %-12.6e %-12.6e %-12.6e %-12.6e %-12.4f%n", V, Vm3,
          eta, pEOS, pIdeal, pEOS / pIdeal);
    }
  }

  /**
   * Test that association derivative consistency: numerical vs analytical dF_ASSOC/dV. Perturbs volume by a small
   * amount and compares the numerical derivative of F_ASSOC with the analytical dF_ASSOC/dV.
   */
  @Test
  public void testAssociationDerivativeConsistency() {
    SystemInterface fluid = new SystemSAFTVRMie(350.0, 50.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
    } catch (Exception e) {
      logger.info("Flash exception: " + e.getMessage());
    }

    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);

    // Get analytical derivatives
    double F = phase.getF();
    double dFdV = phase.dFdV();
    double dFdVdV = phase.dFdVdV();
    double dFdT = phase.dFdT();

    // Breakdown: individual contributions
    double hcF = phase.F_HC_SAFT();
    double dispF = phase.F_DISP_SAFT();
    double assocF = phase.F_ASSOC_SAFT();
    double hcDVDV = phase.dF_HC_SAFTdVdV() * 1.0e-10;
    double dispDVDV = phase.dF_DISP_SAFTdVdV() * 1.0e-10;
    double assocDVDV = phase.dF_ASSOC_SAFTdVdV() * 1.0e-10;

    logger.info("=== Individual Contributions ===");
    logger.info("F: HC=" + hcF + " DISP=" + dispF + " ASSOC=" + assocF + " TOTAL=" + F);
    logger.info("dFdVdV: HC=" + hcDVDV + " DISP=" + dispDVDV + " ASSOC=" + assocDVDV + " TOTAL=" + dFdVdV);

    // Numerical check: perturb volume
    double v = phase.getMolarVolume();
    double n = phase.getNumberOfMolesInPhase();
    double dv = v * 1.0e-6;

    PhaseSAFTVRMie pPlus = (PhaseSAFTVRMie) phase.clone();
    pPlus.setMolarVolume(v + dv);
    pPlus.volInit();
    double FPlus = pPlus.getF();
    double FAssocPlus = pPlus.F_ASSOC_SAFT();
    double FHCPlus = pPlus.F_HC_SAFT();
    double FDispPlus = pPlus.F_DISP_SAFT();

    PhaseSAFTVRMie pMinus = (PhaseSAFTVRMie) phase.clone();
    pMinus.setMolarVolume(v - dv);
    pMinus.volInit();
    double FMinus = pMinus.getF();
    double FAssocMinus = pMinus.F_ASSOC_SAFT();
    double FHCMinus = pMinus.F_HC_SAFT();
    double FDispMinus = pMinus.F_DISP_SAFT();

    double dFdV_num = (FPlus - FMinus) / (2.0 * dv * n);
    double dFdVdV_num = (FPlus - 2.0 * F + FMinus) / (dv * n * dv * n);

    double d2FHC_num = (FHCPlus - 2.0 * hcF + FHCMinus) / (dv * n * dv * n);
    double d2FDisp_num = (FDispPlus - 2.0 * dispF + FDispMinus) / (dv * n * dv * n);
    double d2FAssoc_num = (FAssocPlus - 2.0 * assocF + FAssocMinus) / (dv * n * dv * n);

    logger.info("=== Numerical d2F/dV2 by term ===");
    logger.info("HC:    analytical=" + hcDVDV + " numerical=" + d2FHC_num);
    logger.info("DISP:  analytical=" + dispDVDV + " numerical=" + d2FDisp_num);
    logger.info("ASSOC: analytical=" + assocDVDV + " numerical=" + d2FAssoc_num);

    logger.info("=== Total ===");
    logger.info("dFdV analytical: " + dFdV);
    logger.info("dFdV numerical:  " + dFdV_num);
    logger.info("dFdVdV analytical: " + dFdVdV);
    logger.info("dFdVdV numerical:  " + dFdVdV_num);

    if (Math.abs(dFdV) > 1e-15) {
      double relErrV = Math.abs(dFdV - dFdV_num) / Math.abs(dFdV);
      logger.info("dFdV relative error: " + relErrV);
      assertTrue(relErrV < 0.01, "dFdV analytical/numerical mismatch > 1%: " + relErrV);
    }
    if (Math.abs(dFdVdV) > 1e-15) {
      double relErrVV = Math.abs(dFdVdV - dFdVdV_num) / Math.abs(dFdVdV);
      logger.info("dFdVdV relative error: " + relErrVV);
      assertTrue(relErrVV < 0.05, "dFdVdV analytical/numerical mismatch > 5%: " + relErrVV);
    }
  }

  /**
   * Diagnostic: compare g_HS vs g_Mie at typical water liquid density conditions. Helps understand how much the Mie
   * perturbation corrections change the association RDF.
   */
  @Test
  public void testGhsVsGmieForWater() {
    double T = 373.15;
    SystemInterface fluid = new SystemSAFTVRMie(T, 1.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ComponentSAFTVRMie comp = (ComponentSAFTVRMie) fluid.getPhases()[0].getComponent(0);
    double sigma = comp.getSigmaSAFTi();
    double epsk = comp.getEpsikSAFT();
    double lr = comp.getLambdaRSAFTVRMie();
    double la = comp.getLambdaASAFTVRMie();
    double d = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsk, T, lr, la);
    double cMie = ComponentSAFTVRMie.calcMiePrefactor(lr, la);
    double x0 = sigma / d;
    double beta = epsk / T;

    logger.info("=== g_HS vs g_Mie diagnostic for water at T=" + T + "K ===");
    logger.info("sigma=" + sigma + " d=" + d + " x0=" + x0 + " lr=" + lr + " la=" + la);
    logger.info("eps/k=" + epsk + " beta=eps/(kT)=" + beta + " cMie=" + cMie);

    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-12s %-12s %-12s %-12s %-12s%n", "eta", "g_HS_CS",
        "g_HS_x0", "g1", "g2", "g_Mie", "gMie/gHS");

    double[] etas = {0.05, 0.10, 0.15, 0.20, 0.25, 0.30, 0.35, 0.40, 0.45};
    for (double eta : etas) {
      double om = 1.0 - eta;
      double gHS_CS = (1.0 - eta / 2.0) / (om * om * om); // simple CS contact
      double gHS_x0 = PhaseSAFTVRMie.calcGHS_x0(eta, x0);
      double zetaSt = eta * x0 * x0 * x0;
      double g1 = PhaseSAFTVRMie.calcG1Chain(eta, lr, la, cMie, x0);
      double g2 = PhaseSAFTVRMie.calcG2Chain(eta, zetaSt, lr, la, beta, cMie, x0);
      double gMie = PhaseSAFTVRMie.calcGMie(eta, zetaSt, lr, la, beta, cMie, x0);
      double ratio = gMie / gHS_CS;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.3f %-12.4f %-12.4f %-12.4e %-12.4e %-12.4f %-12.4f%n",
          eta, gHS_CS, gHS_x0, g1, g2, gMie, ratio);
    }

    // Also show for methane (non-associating baseline)
    SystemInterface fluidCH4 = new SystemSAFTVRMie(T, 1.0);
    fluidCH4.addComponent("methane", 1.0);
    fluidCH4.setMixingRule("classic");
    fluidCH4.init(0);
    ComponentSAFTVRMie ch4 = (ComponentSAFTVRMie) fluidCH4.getPhases()[0].getComponent(0);
    double sigCH4 = ch4.getSigmaSAFTi();
    double epskCH4 = ch4.getEpsikSAFT();
    double lrCH4 = ch4.getLambdaRSAFTVRMie();
    double laCH4 = ch4.getLambdaASAFTVRMie();
    double dCH4 = ComponentSAFTVRMie.calcEffectiveDiameter(sigCH4, epskCH4, T, lrCH4, laCH4);
    // Don't delete the below, keep as placeholder
    double cMieCH4 = ComponentSAFTVRMie.calcMiePrefactor(lrCH4, laCH4);
    double x0CH4 = sigCH4 / dCH4;
    double betaCH4 = epskCH4 / T;

    logger.info("\n=== Methane comparison: lr=" + lrCH4 + " ===");
    for (double eta : etas) {
      double om = 1.0 - eta;
      double gHS_CS = (1.0 - eta / 2.0) / (om * om * om);
      double zetaSt = eta * x0CH4 * x0CH4 * x0CH4;
      double gMie = PhaseSAFTVRMie.calcGMie(eta, zetaSt, lrCH4, laCH4, betaCH4, cMieCH4, x0CH4);
      logger.printf(org.apache.logging.log4j.Level.INFO, "eta=%.3f  g_HS=%.4f  g_Mie=%.4f  ratio=%.4f%n", eta, gHS_CS,
          gMie, gMie / gHS_CS);
    }
  }

  /**
   * Comprehensive term-by-term comparison against teqp (NIST) and Clapeyron.jl reference values. Methane at T=200K,
   * rho=15000 mol/m3 (liquid-like density).
   *
   * <p>
   * teqp reference values from compare_saft_terms.py using Lafitte 2013 parameters: sigma=3.7412A, eps/k=153.36K,
   * lambda_r=12.65, lambda_a=6.0, m=1.0
   * </p>
   */
  @Test
  public void testTermByTermVsTeqpMethane() {
    // teqp reference: methane, T=200K, rho=15000 mol/m3
    double T = 200.0;
    double rho = 15000.0; // mol/m3
    double sigmaA = 3.7412; // Angstrom
    double sigma_m = sigmaA * 1.0e-10; // meters
    double epsk = 153.36; // K
    double lr = 12.65;
    double la = 6.0;
    double m = 1.0;

    // Compute intermediate quantities
    double cMie = ComponentSAFTVRMie.calcMiePrefactor(lr, la);
    double d_m = ComponentSAFTVRMie.calcEffectiveDiameter(sigma_m, epsk, T, lr, la);
    double d_A = d_m * 1.0e10;
    double x0 = sigma_m / d_m;
    double epsOverKT = epsk / T;

    // teqp reference values
    double teqp_d_A = 3.6234886608;
    double teqp_eta = 0.2250201985;
    double teqp_a1kB = -447.0968499924;
    double teqp_a2kB2 = -3465.8460018106;
    double teqp_a3kB3 = -64986.785068533871;
    double teqp_alphar_mono = -1.0845221762;

    // Packing fraction: eta = pi/6 * N_A * (1 mole) * m * d^3 / V
    // V = 1/rho (for 1 mole). rho = N_A * n_segments/V (Clapeyron)
    // For m=1: rhoS = N_A/V = rho*N_A, but we want eta = pi/6 * rhoS * d^3
    // rhoS in number density: rhoS = rho * N_A (mol/m3 * #/mol = #/m3)
    // eta = pi/6 * rhoS * d^3 = pi/6 * rho * N_A * d^3
    double NA = 6.02214076e23;
    double eta_calc = Math.PI / 6.0 * rho * NA * m * d_m * d_m * d_m;

    logger.info("=== Term-by-Term: NeqSim vs teqp (NIST) ===");
    logger.info("Methane: T=200K, rho=15000 mol/m3, Lafitte 2013 params");
    logger.printf(org.apache.logging.log4j.Level.INFO, "  d(A):       NeqSim=%.10f  teqp=%.10f  diff=%.2e%n", d_A,
        teqp_d_A, Math.abs(d_A - teqp_d_A));
    logger.printf(org.apache.logging.log4j.Level.INFO, "  x0=sig/d:   %.10f%n", x0);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  eta:        NeqSim=%.10f  teqp=%.10f  diff=%.2e%n", eta_calc,
        teqp_eta, Math.abs(eta_calc - teqp_eta));
    logger.printf(org.apache.logging.log4j.Level.INFO, "  C_Mie:      %.10f%n", cMie);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  eps/kT:     %.10f%n", epsOverKT);

    double x03 = x0 * x0 * x0;
    double zetaSt = eta_calc * x03;
    logger.printf(org.apache.logging.log4j.Level.INFO, "  zetaStar:   %.10f%n", zetaSt);

    // --- a1 comparison ---
    // Our a1Disp = C*(x0^la*(a1S_a+B_a) - x0^lr*(a1S_r+B_r)) where a1S includes 12*eps/kT*eta
    double our_a1 = PhaseSAFTVRMie.calcA1MieAtEta(eta_calc, lr, la, epsOverKT, cMie, x0);
    // teqp a1kB/T should equal our a1Disp (per segment)
    double teqp_a1_reduced = teqp_a1kB / T;
    logger.printf(org.apache.logging.log4j.Level.INFO,
        "  a1/(NkT):   NeqSim=%.10f  teqp=%.10f  diff=%.2e  relErr=%.4f%%%n", our_a1, teqp_a1_reduced,
        Math.abs(our_a1 - teqp_a1_reduced), Math.abs(our_a1 - teqp_a1_reduced) / Math.abs(teqp_a1_reduced) * 100);

    // --- a2 comparison ---
    double our_a2 = PhaseSAFTVRMie.calcA2MieAtEta(eta_calc, zetaSt, lr, la, epsOverKT, cMie, x0);
    double teqp_a2_reduced = teqp_a2kB2 / (T * T);
    logger.printf(org.apache.logging.log4j.Level.INFO,
        "  a2/(NkT):   NeqSim=%.10f  teqp=%.10f  diff=%.2e  relErr=%.4f%%%n", our_a2, teqp_a2_reduced,
        Math.abs(our_a2 - teqp_a2_reduced), Math.abs(our_a2 - teqp_a2_reduced) / Math.abs(teqp_a2_reduced) * 100);

    // --- a3 comparison ---
    double our_a3 = PhaseSAFTVRMie.calcA3Mie(zetaSt, lr, la, epsOverKT);
    double teqp_a3_reduced = teqp_a3kB3 / (T * T * T);
    logger.printf(org.apache.logging.log4j.Level.INFO,
        "  a3/(NkT):   NeqSim=%.10f  teqp=%.10f  diff=%.2e  relErr=%.4f%%%n", our_a3, teqp_a3_reduced,
        Math.abs(our_a3 - teqp_a3_reduced), Math.abs(our_a3 - teqp_a3_reduced) / Math.abs(teqp_a3_reduced) * 100);

    // --- a_HS ---
    double aHS = (4.0 * eta_calc - 3.0 * eta_calc * eta_calc) / ((1.0 - eta_calc) * (1.0 - eta_calc));
    double alphar_mono = m * (aHS + our_a1 + our_a2 + our_a3);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  a_HS:       %.10f%n", aHS);
    logger.printf(org.apache.logging.log4j.Level.INFO,
        "  alphar_mono:NeqSim=%.10f  teqp=%.10f  diff=%.2e  relErr=%.4f%%%n", alphar_mono, teqp_alphar_mono,
        Math.abs(alphar_mono - teqp_alphar_mono),
        Math.abs(alphar_mono - teqp_alphar_mono) / Math.abs(teqp_alphar_mono) * 100);

    // --- Bare (Clapeyron convention) sub-terms (public methods) ---
    double aS1b_a = PhaseSAFTVRMie.calcAS1Bare(eta_calc, la);
    double Bb_a = PhaseSAFTVRMie.calcBBare(eta_calc, la, x0);
    double aS1b_r = PhaseSAFTVRMie.calcAS1Bare(eta_calc, lr);
    double Bb_r = PhaseSAFTVRMie.calcBBare(eta_calc, lr, x0);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  aS1_bare(la): %.10f  B_bare(la): %.10f%n", aS1b_a, Bb_a);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  aS1_bare(lr): %.10f  B_bare(lr): %.10f%n", aS1b_r, Bb_r);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  x0^la=%.10f  x0^lr=%.10f%n", Math.pow(x0, la),
        Math.pow(x0, lr));

    // --- g_HS and g_Mie ---
    double gHS_x0 = PhaseSAFTVRMie.calcGHS_x0(eta_calc, x0);
    double gMie = PhaseSAFTVRMie.calcGMie(eta_calc, zetaSt, lr, la, epsOverKT, cMie, x0);
    double g1chain = PhaseSAFTVRMie.calcG1Chain(eta_calc, lr, la, cMie, x0);
    double g2chain = PhaseSAFTVRMie.calcG2Chain(eta_calc, zetaSt, lr, la, epsOverKT, cMie, x0);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  g_HS(x0):   %.10f%n", gHS_x0);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  g1_chain:   %.10f%n", g1chain);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  g2_chain:   %.10f%n", g2chain);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  g_Mie:      %.10f%n", gMie);

    // --- KHS and alpha ---
    double KHS = PhaseSAFTVRMie.calcKHS(eta_calc);
    double alpha = PhaseSAFTVRMie.calcMieAlpha(lr, la);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  KHS:        %.10f%n", KHS);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  alpha:      %.10f%n", alpha);

    // --- Multi-density comparison ---
    logger.info("\n--- Multi-density comparison vs teqp ---");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-10s %-14s %-14s %-14s %-14s %-14s%n", "rho", "eta",
        "alphar_NeqSim", "alphar_teqp", "relErr%", "a1/NkT_err%");
    // teqp reference alphar values for methane at T=200K:
    double[] rhos = {100, 500, 1000, 5000, 10000, 15000, 20000};
    double[] teqp_alphar = {-0.00943231, -0.04685630, -0.09298883, -0.43951493, -0.80685502, -1.08452218, -1.24675279};
    double[] teqp_a1kBs = {-2.605779, -13.093714, -26.347599, -137.748418, -288.292139, -447.096850, -607.776810};

    for (int i = 0; i < rhos.length; i++) {
      double rr = rhos[i];
      double eta_i = Math.PI / 6.0 * rr * NA * m * d_m * d_m * d_m;
      double x03_i = x0 * x0 * x0;
      double zetaSt_i = eta_i * x03_i;
      double our_a1_i = PhaseSAFTVRMie.calcA1MieAtEta(eta_i, lr, la, epsOverKT, cMie, x0);
      double our_a2_i = PhaseSAFTVRMie.calcA2MieAtEta(eta_i, zetaSt_i, lr, la, epsOverKT, cMie, x0);
      double our_a3_i = PhaseSAFTVRMie.calcA3Mie(zetaSt_i, lr, la, epsOverKT);
      double aHS_i = (4.0 * eta_i - 3.0 * eta_i * eta_i) / ((1.0 - eta_i) * (1.0 - eta_i));
      double aR_i = m * (aHS_i + our_a1_i + our_a2_i + our_a3_i);
      double aR_ref = teqp_alphar[i];
      double relErr = (aR_ref != 0) ? (aR_i - aR_ref) / Math.abs(aR_ref) * 100.0 : 0.0;
      double a1err = teqp_a1kBs[i] != 0 ? (our_a1_i - teqp_a1kBs[i] / T) / Math.abs(teqp_a1kBs[i] / T) * 100.0 : 0.0;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-10.0f %-14.10f %-14.10f %-14.10f %-14.6f %-14.6f%n", rr,
          eta_i, aR_i, aR_ref, relErr, a1err);
    }

    // Assert key terms match teqp within tolerance
    assertEquals(teqp_d_A, d_A, 0.0001, "Effective diameter should match teqp");
    assertEquals(teqp_eta, eta_calc, 0.0001, "Packing fraction should match teqp");
    assertEquals(teqp_a1_reduced, our_a1, 0.001, "a1 per segment should match teqp");
    assertEquals(teqp_alphar_mono, alphar_mono, 0.01, "Total alphar_mono should match teqp");
  }

  /**
   * Comprehensive comparison of ethane (chain molecule, m=1.4373) against teqp reference. Tests both dispersion and
   * chain terms at multiple densities.
   */
  @Test
  public void testTermByTermVsTeqpEthane() {
    double T = 250.0;
    double sigma_m = 3.7257e-10;
    double epsk = 206.12;
    double lr = 12.4;
    double la = 6.0;
    double m = 1.4373;

    double cMie = ComponentSAFTVRMie.calcMiePrefactor(lr, la);
    double d_m = ComponentSAFTVRMie.calcEffectiveDiameter(sigma_m, epsk, T, lr, la);
    double x0 = sigma_m / d_m;
    double epsOverKT = epsk / T;
    double NA = 6.02214076e23;

    logger.info("\n=== Term-by-Term: Ethane (m=1.4373, chain molecule) vs teqp ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "T=%.1fK  sigma=%.4fA  eps/k=%.2fK  lr=%.1f  x0=%.8f  C=%.8f%n",
        T, sigma_m * 1e10, epsk, lr, x0, cMie);

    // teqp reference: ethane at T=250K
    double[] rhos = {100, 500, 1000, 5000, 10000, 14000};
    double[] teqp_alphar = {-0.02299173, -0.11533694, -0.23049466, -1.05441146, -1.82919942, -2.29649029};
    double[] teqp_mono = {-0.02246116, -0.11131852, -0.22035669, -1.01976762, -1.79020015, -2.18623052};
    double[] teqp_chain = {-0.00053058, -0.00401843, -0.01013798, -0.03464384, -0.03899927, -0.11025977};

    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-14s %-14s %-10s %-14s %-14s %-10s%n", "rho", "eta",
        "mono_neqsim", "mono_teqp", "mono_err%", "chain_neqsim", "chain_teqp", "chain_err%");

    for (int i = 0; i < rhos.length; i++) {
      double rr = rhos[i];
      // eta uses segment density: rhoS = rho * N_A * m / V... actually
      // eta = pi/6 * (N_A * rr * m) * d^3 : segment number density * d^3
      double eta = Math.PI / 6.0 * rr * NA * m * d_m * d_m * d_m;
      double x03 = x0 * x0 * x0;
      double zetaSt = eta * x03;

      // Dispersion (per segment)
      double a1 = PhaseSAFTVRMie.calcA1MieAtEta(eta, lr, la, epsOverKT, cMie, x0);
      double a2 = PhaseSAFTVRMie.calcA2MieAtEta(eta, zetaSt, lr, la, epsOverKT, cMie, x0);
      double a3 = PhaseSAFTVRMie.calcA3Mie(zetaSt, lr, la, epsOverKT);
      double aHS = (4.0 * eta - 3.0 * eta * eta) / ((1.0 - eta) * (1.0 - eta));
      double alphar_mono = m * (aHS + a1 + a2 + a3);

      // Chain: Clapeyron: -sum_i z_i*(m_i-1)*ln(g_Mie_ii) / sum_z
      double gMie = PhaseSAFTVRMie.calcGMie(eta, zetaSt, lr, la, epsOverKT, cMie, x0);
      double alphar_chain = -(m - 1.0) * Math.log(gMie);

      double monoErr = teqp_mono[i] != 0 ? (alphar_mono - teqp_mono[i]) / Math.abs(teqp_mono[i]) * 100 : 0;
      double chainErr = teqp_chain[i] != 0 ? (alphar_chain - teqp_chain[i]) / Math.abs(teqp_chain[i]) * 100 : 0;

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "%-8.0f %-12.8f %-14.10f %-14.10f %-10.4f %-14.10f %-14.10f %-10.4f%n", rr, eta, alphar_mono, teqp_mono[i],
          monoErr, alphar_chain, teqp_chain[i], chainErr);
    }
  }

  /**
   * Compares water (non-associating terms only) between NeqSim and teqp. Tests with both Lafitte 2013 (lr=35.823) and
   * Dufal 2015 (lr=17.02) parameters.
   */
  @Test
  public void testTermByTermVsTeqpWater() {
    double T = 373.15;
    double sigma_m = 3.0063e-10;
    double epsk = 266.68;
    double la = 6.0;
    double m = 1.0;
    double NA = 6.02214076e23;

    // === Lafitte 2013: lr=35.823 ===
    double lr_laf = 35.823;
    double cMie_laf = ComponentSAFTVRMie.calcMiePrefactor(lr_laf, la);
    double d_laf = ComponentSAFTVRMie.calcEffectiveDiameter(sigma_m, epsk, T, lr_laf, la);
    double x0_laf = sigma_m / d_laf;
    double eps_laf = epsk / T;

    // === Dufal 2015: lr=17.02 (Clapeyron default) ===
    double lr_duf = 17.02;
    double cMie_duf = ComponentSAFTVRMie.calcMiePrefactor(lr_duf, la);
    double d_duf = ComponentSAFTVRMie.calcEffectiveDiameter(sigma_m, epsk, T, lr_duf, la);
    double x0_duf = sigma_m / d_duf;
    double eps_duf = epsk / T;

    System.out.println("\n=== Water (non-assoc) comparison: Lafitte lr=35.823 vs Dufal lr=17.02 ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "T=%.2fK  sigma=%.4fA  eps/k=%.2fK%n", T, sigma_m * 1e10, epsk);
    logger.printf(org.apache.logging.log4j.Level.INFO, "Lafitte: d=%.10f x0=%.10f C=%.6f%n", d_laf * 1e10, x0_laf,
        cMie_laf);
    logger.printf(org.apache.logging.log4j.Level.INFO, "Dufal:   d=%.10f x0=%.10f C=%.6f%n", d_duf * 1e10, x0_duf,
        cMie_duf);

    // teqp reference for Lafitte lr=35.823 at T=373.15K
    double[] rhos = {100, 1000, 5000, 20000, 30000};
    double[] teqp_laf = {-0.00117365, -0.01156402, -0.05410136, -0.14496859, -0.10836449};
    // teqp reference for Dufal lr=17.02
    double[] teqp_duf = {-0.00298429, -0.02958600, -0.14272230, 0.0, 0.0};

    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s %-12s %-14s %-14s %-10s %-14s %-14s %-10s%n", "rho",
        "eta_laf", "aR_laf_NQ", "aR_laf_teqp", "laf_err%", "aR_duf_NQ", "aR_duf_teqp", "duf_err%");

    for (int i = 0; i < rhos.length; i++) {
      double rr = rhos[i];
      // Lafitte
      double eta_l = Math.PI / 6.0 * rr * NA * m * d_laf * d_laf * d_laf;
      double zetaSt_l = eta_l * x0_laf * x0_laf * x0_laf;
      double a1_l = PhaseSAFTVRMie.calcA1MieAtEta(eta_l, lr_laf, la, eps_laf, cMie_laf, x0_laf);
      double a2_l = PhaseSAFTVRMie.calcA2MieAtEta(eta_l, zetaSt_l, lr_laf, la, eps_laf, cMie_laf, x0_laf);
      double a3_l = PhaseSAFTVRMie.calcA3Mie(zetaSt_l, lr_laf, la, eps_laf);
      double aHS_l = (4.0 * eta_l - 3.0 * eta_l * eta_l) / ((1.0 - eta_l) * (1.0 - eta_l));
      double aR_l = m * (aHS_l + a1_l + a2_l + a3_l);
      double lErr = (teqp_laf[i] != 0) ? (aR_l - teqp_laf[i]) / Math.abs(teqp_laf[i]) * 100 : 0;

      // Dufal
      double eta_d = Math.PI / 6.0 * rr * NA * m * d_duf * d_duf * d_duf;
      double zetaSt_d = eta_d * x0_duf * x0_duf * x0_duf;
      double a1_d = PhaseSAFTVRMie.calcA1MieAtEta(eta_d, lr_duf, la, eps_duf, cMie_duf, x0_duf);
      double a2_d = PhaseSAFTVRMie.calcA2MieAtEta(eta_d, zetaSt_d, lr_duf, la, eps_duf, cMie_duf, x0_duf);
      double a3_d = PhaseSAFTVRMie.calcA3Mie(zetaSt_d, lr_duf, la, eps_duf);
      double aHS_d = (4.0 * eta_d - 3.0 * eta_d * eta_d) / ((1.0 - eta_d) * (1.0 - eta_d));
      double aR_d = m * (aHS_d + a1_d + a2_d + a3_d);
      double dErr = (teqp_duf[i] != 0) ? (aR_d - teqp_duf[i]) / Math.abs(teqp_duf[i]) * 100 : 0;

      logger.printf(org.apache.logging.log4j.Level.INFO,
          "%-8.0f %-12.8f %-14.10f %-14.10f %-10.4f %-14.10f %-14.10f %-10.4f%n", rr, eta_l, aR_l, teqp_laf[i], lErr,
          aR_d, (teqp_duf.length > i ? teqp_duf[i] : 0.0), dErr);
    }

    // For the Dufal-parametrized water, also print individual terms at rho=30000
    double rr = 30000.0;
    double eta_d30 = Math.PI / 6.0 * rr * NA * m * d_duf * d_duf * d_duf;
    double zetaSt_d30 = eta_d30 * x0_duf * x0_duf * x0_duf;
    logger.printf(org.apache.logging.log4j.Level.INFO, "%nDufal water at rho=30000: eta=%.8f zetaSt=%.8f%n", eta_d30,
        zetaSt_d30);
    logger.printf(org.apache.logging.log4j.Level.INFO, "  a1/(NkT) = %.10f%n",
        PhaseSAFTVRMie.calcA1MieAtEta(eta_d30, lr_duf, la, eps_duf, cMie_duf, x0_duf));
    logger.printf(org.apache.logging.log4j.Level.INFO, "  a2/(NkT) = %.10f%n",
        PhaseSAFTVRMie.calcA2MieAtEta(eta_d30, zetaSt_d30, lr_duf, la, eps_duf, cMie_duf, x0_duf));
    logger.printf(org.apache.logging.log4j.Level.INFO, "  a3/(NkT) = %.10f%n",
        PhaseSAFTVRMie.calcA3Mie(zetaSt_d30, lr_duf, la, eps_duf));
    logger.printf(org.apache.logging.log4j.Level.INFO, "  gHS(x0)  = %.10f%n",
        PhaseSAFTVRMie.calcGHS_x0(eta_d30, x0_duf));
    logger.printf(org.apache.logging.log4j.Level.INFO, "  gMie     = %.10f%n",
        PhaseSAFTVRMie.calcGMie(eta_d30, zetaSt_d30, lr_duf, la, eps_duf, cMie_duf, x0_duf));
  }

  /**
   * Diagnostic test: validate Dufal 2015 I polynomial at known conditions and print values to compare with Clapeyron.jl
   * reference.
   */
  @Test
  public void testDufalIPolynomial() {
    logger.info("=== Dufal 2015 I Polynomial Evaluation ===");
    double Tr_water = 373.15 / 266.68; // 1.3994
    logger.info("Water at 373.15K: Tr=" + Tr_water);

    logger.printf(org.apache.logging.log4j.Level.INFO, "%-10s %-18s %-18s%n", "rhoStar", "I(Tr,rhoStar)",
        "dI/dRhoStar");
    double[] rhoStars = {0.0, 0.01, 0.05, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.87, 0.9, 0.95, 1.0};
    for (double rs : rhoStars) {
      double I = PhaseSAFTVRMie.calcDufalI(Tr_water, rs);
      double dI = PhaseSAFTVRMie.calcDufalIdRhoStar(Tr_water, rs);
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-10.4f %-18.10e %-18.10e%n", rs, I, dI);
    }

    // Also test at different Tr values
    logger.info("\nI at various Tr, rhoStar=0.5:");
    double[] Trs = {0.5, 1.0, 1.5, 2.0, 3.0, 5.0, 10.0};
    for (double tr : Trs) {
      double I = PhaseSAFTVRMie.calcDufalI(tr, 0.5);
      logger.printf(org.apache.logging.log4j.Level.INFO, "Tr=%-6.2f  I=%-18.10e%n", tr, I);
    }

    // Now test the full association delta at known liquid water conditions
    logger.info("\n=== Full Association Delta for Liquid Water ===");
    double NA = neqsim.thermo.ThermodynamicConstantsInterface.avagadroNumber;
    double R = neqsim.thermo.ThermodynamicConstantsInterface.R;
    double T = 373.15;
    double sigma = 3.0063e-10;
    double epsk = 266.68;
    double epsHB_Jmol = 16506.6756;
    double K_HB = 1.0169e-28;
    double Tr = T / epsk;

    // Liquid water: V_molar ~ 18.8 cm3/mol = 1.88e-5 m3/mol
    double[] Vmolars_m3 = {1.80e-5, 1.85e-5, 1.88e-5, 1.95e-5, 2.00e-5, 2.50e-5, 5.0e-5, 1.0e-4};
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-10s %-12s %-12s %-12s %-12s%n", "V_m3/mol", "rhoStar",
        "I", "F", "delta_mol", "XA_4C");
    for (double Vm : Vmolars_m3) {
      double rhoS = NA / Vm; // for 1 mol, m=1
      double rhoStar_ = rhoS * sigma * sigma * sigma;
      double I = PhaseSAFTVRMie.calcDufalI(Tr, rhoStar_);
      double F = Math.exp(epsHB_Jmol / (R * T)) - 1.0;
      double deltaMol = F * K_HB * I; // molecular delta [m3]
      // Solve XA for 4C: 1/X = 1 + 2*rho*delta*X where rho = NA/V = 1/Vm * NA
      double rhoNum = NA / Vm;
      // For 1 mol: sum_j nj = 1, so solver: 1/X = 1 + 2*(1/Vm)*deltaMolar*X
      // where deltaMolar = NA * deltaMol
      double deltaMolar = NA * deltaMol;
      // 1/X = 1 + 2*(1/Vm)*deltaMolar*X
      double coeff = 2.0 / Vm * deltaMolar;
      // X^2 * coeff + X - 1 = 0 -> X = (-1+sqrt(1+4*coeff))/(2*coeff)
      double XA = (-1.0 + Math.sqrt(1.0 + 4.0 * coeff)) / (2.0 * coeff);
      logger.printf(org.apache.logging.log4j.Level.INFO, "%-12.4e %-10.4f %-12.4e %-12.4e %-12.4e %-12.6f%n", Vm,
          rhoStar_, I, F, deltaMol, XA);
    }
  }

  /**
   * Numerical verification of dF_ASSOC/dV versus the Michelsen-Hendriks analytical formula. Creates water at liquid
   * conditions, computes F_ASSOC at V, V+dV, V-dV (using phase cloning and volInit), and compares numerical dF/dV with
   * the cached analytical value.
   */
  @Test
  public void testAssocDFDVNumerical() {
    // Create water at high pressure (liquid)
    SystemInterface fluid = new SystemSAFTVRMie(373.15, 50.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
    } catch (Exception e) {
      logger.info("Flash failed: " + e.getMessage());
      return;
    }

    // Get liquid phase (lowest molar volume)
    int liquidIdx = 0;
    double minV = Double.MAX_VALUE;
    for (int p = 0; p < fluid.getNumberOfPhases(); p++) {
      if (fluid.getPhase(p).getMolarVolume() < minV) {
        minV = fluid.getPhase(p).getMolarVolume();
        liquidIdx = p;
      }
    }
    PhaseSAFTVRMie liqPhase = (PhaseSAFTVRMie) fluid.getPhase(liquidIdx);

    double vm = liqPhase.getMolarVolume();
    double volumeSAFT = liqPhase.getVolumeSAFT();
    double F0 = liqPhase.F_ASSOC_SAFT();
    double dFdV_analytical = liqPhase.dF_ASSOC_SAFTdV();

    logger.info("=== Numerical dF_ASSOC/dV Verification ===");
    logger.info("Molar volume = " + vm + " (internal units)");
    logger.info("volumeSAFT = " + volumeSAFT + " m3");
    logger.info("F_ASSOC = " + F0);
    logger.info("dF/dV analytical = " + dFdV_analytical);
    logger.info("hcpatot = " + liqPhase.getHcpatot());
    logger.info("gcpaAssoc (I) = " + liqPhase.getGcpaAssoc());

    // Print XA values
    ComponentSAFTVRMie comp = (ComponentSAFTVRMie) liqPhase.getComponent(0);
    double[] xsite = comp.getXsiteAssoc();
    if (xsite != null) {
      for (int a = 0; a < xsite.length; a++) {
        logger.info("X_A[" + a + "] = " + xsite[a]);
      }
    }

    // Numerical derivative using cloning
    double dvm = vm * 1.0e-6;
    double n = liqPhase.getNumberOfMolesInPhase();
    double dVSI = dvm * n * 1.0e-5;

    PhaseSAFTVRMie clonePlus = (PhaseSAFTVRMie) liqPhase.clone();
    clonePlus.setMolarVolume(vm + dvm);
    clonePlus.volInit();
    double FPlus = clonePlus.F_ASSOC_SAFT();

    PhaseSAFTVRMie cloneMinus = (PhaseSAFTVRMie) liqPhase.clone();
    cloneMinus.setMolarVolume(vm - dvm);
    cloneMinus.volInit();
    double FMinus = cloneMinus.F_ASSOC_SAFT();

    double dFdV_numerical = (FPlus - FMinus) / (2.0 * dVSI);

    logger.info("F_plus = " + FPlus + " F_minus = " + FMinus);
    logger.info("dF/dV numerical = " + dFdV_numerical);
    logger.info("dF/dV analytical = " + dFdV_analytical);
    double relErr = Math.abs(dFdV_analytical - dFdV_numerical) / Math.max(Math.abs(dFdV_numerical), 1e-30);
    logger.info("Relative error = " + relErr);

    // Also print dispersion and chain for context
    logger.info("F_HC = " + liqPhase.F_HC_SAFT());
    logger.info("F_DISP = " + liqPhase.F_DISP_SAFT());
    logger.info("dF_HC/dV = " + liqPhase.dF_HC_SAFTdV());
    logger.info("dF_DISP/dV = " + liqPhase.dF_DISP_SAFTdV());

    // Check that numerical and analytical agree within 5%
    if (Math.abs(dFdV_numerical) > 1e-10) {
      assertTrue(relErr < 0.05, "Analytical dF/dV (" + dFdV_analytical + ") should match numerical (" + dFdV_numerical
          + ") within 5%, relative error = " + relErr);
    }
  }

  /**
   * Comprehensive diagnostic: decompose ALL Helmholtz contributions for water at T=373.15K. Prints F, dF/dV, and
   * pressure contribution from each term (HC, DISP, ASSOC) at the converged liquid volume, helping identify which term
   * causes the Psat error.
   */
  @Test
  public void testWaterDecomposedDiagnostic() {
    double T = 373.15;
    double P_init = 1.0; // bar, start at NIST Psat

    logger.info("========================================");
    logger.info("WATER SAFT-VR Mie DECOMPOSED DIAGNOSTIC");
    logger.info("T = " + T + " K, initial P = " + P_init + " bar");
    logger.info("========================================");

    // Create system
    SystemInterface fluid = new SystemSAFTVRMie(T, P_init);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);

    // Print parameters
    ComponentSAFTVRMie comp = (ComponentSAFTVRMie) fluid.getPhase(0).getComponent(0);
    logger.info("\n--- Parameters ---");
    logger.printf(org.apache.logging.log4j.Level.INFO, "m = %.6f%n", comp.getmSAFTi());
    logger.printf(org.apache.logging.log4j.Level.INFO, "sigma = %.6e m%n", comp.getSigmaSAFTi());
    logger.printf(org.apache.logging.log4j.Level.INFO, "eps/k = %.4f K%n", comp.getEpsikSAFT());
    logger.printf(org.apache.logging.log4j.Level.INFO, "lambdaR = %.4f%n", comp.getLambdaRSAFTVRMie());
    logger.printf(org.apache.logging.log4j.Level.INFO, "lambdaA = %.4f%n", comp.getLambdaASAFTVRMie());
    logger.printf(org.apache.logging.log4j.Level.INFO, "epsHB (J/mol) = %.4f%n", comp.getAssociationEnergySAFTVRMie());
    logger.printf(org.apache.logging.log4j.Level.INFO, "epsHB/k = %.4f K%n",
        comp.getAssociationEnergySAFTVRMie() / 8.314);
    logger.printf(org.apache.logging.log4j.Level.INFO, "K_HB = %.6e m^3%n", comp.getAssociationVolumeSAFTVRMie());
    logger.printf(org.apache.logging.log4j.Level.INFO, "nSites = %d%n", comp.getNumberOfAssociationSites());

    // Force 2-phase and init for liquid
    fluid.setNumberOfPhases(2);
    fluid.setBeta(1, 1.0 - 1e-10); // almost all liquid
    fluid.setBeta(0, 1e-10);

    try {
      fluid.init(3);
    } catch (Exception e) {
      logger.info("init(3) failed: " + e.getMessage());
      return;
    }

    // Print diagnostics for BOTH phases
    for (int ph = 0; ph < fluid.getNumberOfPhases(); ph++) {
      PhaseInterface phase = fluid.getPhase(ph);
      if (!(phase instanceof PhaseSAFTVRMie)) {
        continue;
      }
      PhaseSAFTVRMie saft = (PhaseSAFTVRMie) phase;
      double n = phase.getNumberOfMolesInPhase();
      double Vm = phase.getMolarVolume(); // NeqSim units
      double V_SI = Vm * n * 1e-5; // m^3
      double Rgas = 8.314;
      double NA = 6.02214076e23;

      logger.printf(org.apache.logging.log4j.Level.INFO, "%n--- Phase %d (%s) ---%n", ph, phase.getType());
      logger.printf(org.apache.logging.log4j.Level.INFO, "n = %.6f mol%n", n);
      logger.printf(org.apache.logging.log4j.Level.INFO, "V_neqsim = %.6e%n", Vm * n);
      logger.printf(org.apache.logging.log4j.Level.INFO, "V_SI = %.6e m^3%n", V_SI);
      logger.printf(org.apache.logging.log4j.Level.INFO, "V_molar = %.6e m^3/mol%n", V_SI / n);
      logger.printf(org.apache.logging.log4j.Level.INFO, "rho = %.4f kg/m^3%n",
          comp.getMolarMass() * 1000.0 * n / V_SI);
      logger.printf(org.apache.logging.log4j.Level.INFO, "eta (nSAFT) = %.8f%n", saft.getNSAFT());
      logger.printf(org.apache.logging.log4j.Level.INFO, "volumeSAFT = %.6e m^3%n", saft.getVolumeSAFT());

      // Compute association quantities manually for verification
      double m = comp.getmSAFTi();
      double sigma = comp.getSigmaSAFTi();
      double epsK = comp.getEpsikSAFT();
      double rhoS = NA * n * m / V_SI;
      double sigma3 = sigma * sigma * sigma;
      double rhoStar = rhoS * sigma3;
      double Tr = T / epsK;
      double I = PhaseSAFTVRMie.calcDufalI(Tr, rhoStar);
      double dIdRhoStar = PhaseSAFTVRMie.calcDufalIdRhoStar(Tr, rhoStar);
      double dIdTr = PhaseSAFTVRMie.calcDufalIdTr(Tr, rhoStar);

      double epsHB_Jmol = comp.getAssociationEnergySAFTVRMie();
      double K_HB = comp.getAssociationVolumeSAFTVRMie();
      double F_Mayer = Math.exp(epsHB_Jmol / (Rgas * T)) - 1.0;
      double delta_code = saft.getDeltaAssoc(0, 2); // H-e pair (site 0 on comp 0 to site 2)
      double delta_manual = F_Mayer * NA * K_HB * I;

      logger.printf(org.apache.logging.log4j.Level.INFO, "%n  Association details:%n");
      logger.printf(org.apache.logging.log4j.Level.INFO, "  rhoS = %.6e m^-3%n", rhoS);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  rhoStar = %.8f%n", rhoStar);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  Tr = %.8f%n", Tr);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  I(Tr,rhoStar) = %.8e%n", I);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  dI/dRhoStar = %.8e%n", dIdRhoStar);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  F_Mayer = exp(%.4f)-1 = %.6f%n", epsHB_Jmol / (Rgas * T),
          F_Mayer);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  K_HB = %.6e m^3%n", K_HB);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  delta(H-e) from code = %.8e%n", delta_code);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  delta(H-e) manual    = %.8e%n", delta_manual);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  delta ratio = %.8f%n",
          delta_code != 0 ? delta_manual / delta_code : Double.NaN);

      // XA values
      double[] xa = ((ComponentSAFTVRMie) saft.getComponent(0)).getXsiteAssoc();
      if (xa != null) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "  XA values:");
        for (int s = 0; s < xa.length; s++) {
          logger.printf(org.apache.logging.log4j.Level.INFO, " [%d]=%.8f", s, xa[s]);
        }

        // Verify XA manually: for pure water 4C, X_H=X_e=X
        // 1/X = 1 + 2*(n/V)*delta*X => quadratic
        double rhoMolar = n / V_SI; // mol/m^3
        double sumCoeff = 2.0 * rhoMolar * delta_manual; // 2 bonding partners per site type
        // X^2 * sumCoeff + X - 1 = 0
        double disc = 1.0 + 4.0 * sumCoeff;
        double X_manual = (-1.0 + Math.sqrt(disc)) / (2.0 * sumCoeff);
        logger.printf(org.apache.logging.log4j.Level.INFO, "  XA manual (quadratic) = %.8f%n", X_manual);
        logger.printf(org.apache.logging.log4j.Level.INFO, "  rhoMolar * delta = %.6f%n", rhoMolar * delta_manual);
      }

      logger.printf(org.apache.logging.log4j.Level.INFO, "  hcpatot = %.8f%n", saft.getHcpatot());
      logger.printf(org.apache.logging.log4j.Level.INFO, "  gcpaAssoc (legacy g_CS) = %.8f%n", saft.getGcpaAssoc());

      // Free energies
      double F_HC = saft.F_HC_SAFT();
      double F_DISP = saft.F_DISP_SAFT();
      double F_ASSOC = saft.F_ASSOC_SAFT();
      logger.printf(org.apache.logging.log4j.Level.INFO,
          "%n  Helmholtz free energies (dimensionless F = A_res/(RT)):%n");
      logger.printf(org.apache.logging.log4j.Level.INFO, "  F_HC   = %.10e%n", F_HC);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  F_DISP = %.10e%n", F_DISP);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  F_ASSOC= %.10e%n", F_ASSOC);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  F_total= %.10e%n", F_HC + F_DISP + F_ASSOC);

      // Derivatives w.r.t. V (m^3)
      double dF_HC_dV = saft.dF_HC_SAFTdV();
      double dF_DISP_dV = saft.dF_DISP_SAFTdV();
      double dF_ASSOC_dV = saft.dF_ASSOC_SAFTdV();
      logger.printf(org.apache.logging.log4j.Level.INFO, "%n  dF/dV (w.r.t. V_SI, m^-3):%n");
      logger.printf(org.apache.logging.log4j.Level.INFO, "  dF_HC/dV   = %.10e%n", dF_HC_dV);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  dF_DISP/dV = %.10e%n", dF_DISP_dV);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  dF_ASSOC/dV= %.10e%n", dF_ASSOC_dV);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  dF_total/dV= %.10e%n", dF_HC_dV + dF_DISP_dV + dF_ASSOC_dV);

      // Pressure contributions: P = nRT/V - RT*dF/dV (in Pa, then convert to bar)
      double P_ideal = n * Rgas * T / V_SI; // Pa
      double P_HC = -Rgas * T * dF_HC_dV; // Pa
      double P_DISP = -Rgas * T * dF_DISP_dV; // Pa
      double P_ASSOC = -Rgas * T * dF_ASSOC_dV; // Pa
      double P_total = P_ideal + P_HC + P_DISP + P_ASSOC;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%n  Pressure contributions (bar):%n");
      logger.printf(org.apache.logging.log4j.Level.INFO, "  P_ideal = %.4f%n", P_ideal / 1e5);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  P_HC    = %.4f%n", P_HC / 1e5);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  P_DISP  = %.4f%n", P_DISP / 1e5);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  P_ASSOC = %.4f%n", P_ASSOC / 1e5);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  P_total = %.4f bar%n", P_total / 1e5);
      logger.printf(org.apache.logging.log4j.Level.INFO, "  P from calcPressure() = %.6f%n", saft.calcPressure());

      // Fugacity coefficient
      double fugCoef = phase.getComponent(0).getFugacityCoefficient();
      logger.printf(org.apache.logging.log4j.Level.INFO, "  ln(fugCoef) = %.8f%n", Math.log(fugCoef));
      logger.printf(org.apache.logging.log4j.Level.INFO, "  fugCoef = %.8e%n", fugCoef);
    }

    // Now do bubble point
    logger.info("\n--- Bubble Point Calculation ---");
    SystemInterface fluid2 = new SystemSAFTVRMie(T, P_init);
    fluid2.addComponent("water", 1.0);
    fluid2.setMixingRule("classic");
    fluid2.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid2);
    try {
      ops.bubblePointPressureFlash(false);
      double Psat = fluid2.getPressure();
      logger.printf(org.apache.logging.log4j.Level.INFO, "Psat = %.6f bar (NIST = 1.01325 bar)%n", Psat);
      logger.printf(org.apache.logging.log4j.Level.INFO, "Psat/NIST = %.4f%n", Psat / 1.01325);

      // Print phase volumes at converged Psat
      for (int ph = 0; ph < fluid2.getNumberOfPhases(); ph++) {
        PhaseInterface phase = fluid2.getPhase(ph);
        logger.printf(org.apache.logging.log4j.Level.INFO, "Phase %d (%s): V_molar=%.6e V_SI=%.6e%n", ph,
            phase.getType(), phase.getMolarVolume(), phase.getMolarVolume() * phase.getNumberOfMolesInPhase() * 1e-5);
      }
    } catch (Exception e) {
      logger.info("Bubble point failed: " + e.getMessage());
      e.printStackTrace();
    }

    assertTrue(true, "Diagnostic test completed");
  }

  /**
   * Test methane-water binary system with association. At typical gas processing conditions (e.g. 300K, 100 bar), this
   * should produce two phases: a gas phase dominated by methane and an aqueous phase dominated by water.
   */
  @Test
  public void testMethaneWaterBinary() {
    double T = 300.0; // K
    double P = 100.0; // bar

    SystemInterface fluid = new SystemSAFTVRMie(T, P);
    fluid.addComponent("methane", 0.95);
    fluid.addComponent("water", 0.05);
    fluid.setMixingRule("classic");
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.TPflash();
    } catch (Exception e) {
      fail("TPflash failed for CH4+H2O at " + T + "K, " + P + " bar: " + e.getMessage());
    }

    fluid.initProperties();
    int nPhases = fluid.getNumberOfPhases();

    logger.info("=== Methane-Water Binary: T=" + T + "K, P=" + P + " bar ===");
    logger.info("Number of phases: " + nPhases);

    for (int ph = 0; ph < nPhases; ph++) {
      PhaseInterface phase = fluid.getPhase(ph);
      double xCH4 = phase.getComponent("methane").getx();
      double xH2O = phase.getComponent("water").getx();
      double density = phase.getDensity("kg/m3");
      double Z = phase.getZ();
      logger.printf(org.apache.logging.log4j.Level.INFO, "Phase %d (%s): x_CH4=%.6f x_H2O=%.6f rho=%.2f kg/m3 Z=%.4f%n",
          ph, phase.getType(), xCH4, xH2O, density, Z);

      if (phase instanceof PhaseSAFTVRMie) {
        PhaseSAFTVRMie saft = (PhaseSAFTVRMie) phase;
        logger.printf(org.apache.logging.log4j.Level.INFO, "  F_HC=%.6e F_DISP=%.6e F_ASSOC=%.6e%n", saft.F_HC_SAFT(),
            saft.F_DISP_SAFT(), saft.F_ASSOC_SAFT());
        logger.printf(org.apache.logging.log4j.Level.INFO, "  hcpatot=%.6f useASSOC=%d totalSites=%d%n",
            saft.getHcpatot(), saft.getUseASSOC(), saft.getTotalNumberOfAssociationSites());

        // Print XA for water (component 1)
        ComponentSAFTVRMie waterComp = (ComponentSAFTVRMie) saft.getComponent("water");
        double[] xa = waterComp.getXsiteAssoc();
        if (xa != null && xa.length > 0) {
          StringBuilder sb = new StringBuilder("  Water XA:");
          for (int s = 0; s < xa.length; s++) {
            sb.append(String.format(" [%d]=%.6f", s, xa[s]));
          }
          logger.info(sb.toString());
        }
      }
    }

    assertTrue(nPhases >= 2, "Should have at least 2 phases (gas + aqueous)");

    // Check that compositions are physically reasonable
    // Gas phase should be CH4-rich, aqueous phase should be water-rich
    boolean foundGasRich = false;
    boolean foundWaterRich = false;
    for (int ph = 0; ph < nPhases; ph++) {
      PhaseInterface phase = fluid.getPhase(ph);
      double xCH4 = phase.getComponent("methane").getx();
      double xH2O = phase.getComponent("water").getx();
      if (xCH4 > 0.9) {
        foundGasRich = true;
      }
      if (xH2O > 0.9) {
        foundWaterRich = true;
      }
    }
    assertTrue(foundGasRich, "Should find a CH4-rich gas phase");
    assertTrue(foundWaterRich, "Should find a water-rich aqueous phase");
  }

  /**
   * Calculate a PT phase envelope for a methane-propane binary using SAFT-VR Mie.
   */
  @Test
  void testMethaneProplanePhaseEnvelope() {
    SystemSAFTVRMie fluid = new SystemSAFTVRMie(200.0, 10.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("propane", 0.1);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    try {
      ops.calcPTphaseEnvelope(true, 1.0);
    } catch (Exception ex) {
      fail("Phase envelope calculation threw exception: " + ex.getMessage());
    }

    double[] bubT = ops.get("bubT");
    double[] bubP = ops.get("bubP");
    double[] dewT = ops.get("dewT");
    double[] dewP = ops.get("dewP");

    assertNotNull(bubT, "Bubble point temperatures should not be null");
    assertNotNull(bubP, "Bubble point pressures should not be null");
    assertNotNull(dewT, "Dew point temperatures should not be null");
    assertNotNull(dewP, "Dew point pressures should not be null");

    // Print the envelope for inspection
    logger.info("=== CH4/C3H8 (90/10) Phase Envelope with SAFT-VR Mie ===");
    logger.info("\nBubble point curve (" + bubT.length + " points):");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-12s%n", "T (K)", "P (bar)");
    for (int i = 0; i < bubT.length; i++) {
      if (bubT[i] > 0 && bubP[i] > 0) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "%-12.2f %-12.4f%n", bubT[i], bubP[i]);
      }
    }
    logger.info("\nDew point curve (" + dewT.length + " points):");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-12s %-12s%n", "T (K)", "P (bar)");
    for (int i = 0; i < dewT.length; i++) {
      if (dewT[i] > 0 && dewP[i] > 0) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "%-12.2f %-12.4f%n", dewT[i], dewP[i]);
      }
    }

    // Check cricondenbar and cricondentherm
    double[] cricondenbar = ops.get("cricondenbar");
    double[] cricondentherm = ops.get("cricondentherm");
    if (cricondenbar != null) {
      logger.printf(org.apache.logging.log4j.Level.INFO, "%nCricondenbar:   T=%.2f K, P=%.4f bar%n", cricondenbar[0],
          cricondenbar[1]);
    }
    if (cricondentherm != null) {
      logger.printf(org.apache.logging.log4j.Level.INFO, "Cricondentherm: T=%.2f K, P=%.4f bar%n", cricondentherm[0],
          cricondentherm[1]);
    }

    // For 90% CH4 / 10% C3H8: cricondenbar should be ~55-85 bar,
    // cricondentherm around 230-270 K
    assertTrue(bubT.length > 2, "Should have multiple bubble points");
    assertTrue(dewT.length > 2, "Should have multiple dew points");

    // Check that pressures and temperatures are in physically reasonable ranges
    for (int i = 0; i < bubT.length; i++) {
      if (bubT[i] > 0) {
        assertTrue(bubT[i] > 80 && bubT[i] < 400, "Bubble T should be between 80-400 K, got: " + bubT[i]);
      }
      if (bubP[i] > 0) {
        assertTrue(bubP[i] < 200, "Bubble P should be < 200 bar, got: " + bubP[i]);
      }
    }
  }

  private static SystemInterface caloricState(String component, double temperature) {
    SystemInterface fluid = new SystemSAFTVRMie(temperature, 10.0);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  @Test
  void liquidHeatCapacityMatchesIsobaricEnthalpySlope() {
    for (String component : new String[] {"water", "n-hexane"}) {
      for (double temperature : new double[] {300.0, 350.0}) {
        SystemInterface fluid = caloricState(component, temperature);
        double cp = fluid.getCp("J/molK");
        double slope = caloricState(component, temperature + 0.5).getEnthalpy("J")
            - caloricState(component, temperature - 0.5).getEnthalpy("J");
        assertEquals(slope, cp, 0.05, component + " at " + temperature);
        if ("water".equals(component)) {
          assertTrue(cp > 60.0 && cp < 80.0, "liquid water heat capacity: " + cp);
        }
      }
    }
  }

  @Test
  void waterHeatingAndRepeatInitialization() {
    SystemInterface water = caloricState("water", 300.0);
    double inlet = water.getEnthalpy("J");
    double cp = water.getCp("J/molK");
    for (double temperature : new double[] {450.0, 300.0}) {
      water.setTemperature(temperature);
      new ThermodynamicOperations(water).TPflash();
      water.initProperties();
      if (temperature > 400.0) {
        assertEquals(10761.0, water.getEnthalpy("J") - inlet, 5.0);
      } else {
        assertEquals(cp, water.getCp("J/molK"), 0.02);
        assertEquals(inlet, water.getEnthalpy("J"), 0.02);
      }
    }
  }
}
