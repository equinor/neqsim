package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Tag;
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
        phase.getMmin1SAFT();
        double aHS = phase.getAHSSAFT();
        phase.getNumberOfMolesInPhase();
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
    phase.dFdT();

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
  @Tag("slow")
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
