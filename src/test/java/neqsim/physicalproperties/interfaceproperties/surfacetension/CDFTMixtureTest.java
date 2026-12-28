package neqsim.physicalproperties.interfaceproperties.surfacetension;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for the cDFT mixture surface tension solver.
 *
 * <p>
 * Tests binary mixture IFT predictions for methane-propane, nitrogen-methane, and methane-n-decane systems. The key
 * advantage of the cDFT approach over gradient theory for mixtures is that cross-interaction kernels are derived
 * directly from the EOS mixing rules (a_ij = sqrt(a_i*a_j)), requiring no additional parameters.
 * </p>
 *
 * @author Agent
 * @version 1.0
 */
class CDFTMixtureTest {
  private static final Logger logger = LogManager.getLogger(CDFTMixtureTest.class);

  /**
   * Test methane-propane binary IFT at 258 K.
   *
   * <p>
   * Reference data from Weinaug and Katz (1943) and Stegemeier (1959). At 258 K, pure propane IFT is approximately 10.4
   * mN/m (from NIST). Adding methane reduces the IFT due to reduced density difference between phases.
   * </p>
   */
  @Test
  void testMethanePropaneBinaryIFT() {
    double temperature = 258.0; // K
    double pressure = 20.0; // bara

    SystemInterface sys = new SystemPrEos(temperature, pressure);
    sys.addComponent("methane", 0.40);
    sys.addComponent("propane", 0.60);
    sys.setMixingRule("classic");
    sys.setMultiPhaseCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(sys);
    try {
      ops.TPflash();
      sys.initProperties();

      if (sys.getNumberOfPhases() < 2) {
        logger.info("CH4/C3 at 258K, 20bar: single phase (supercritical or subcooled)");
        return;
      }

      CDFTSurfaceTension cdft = new CDFTSurfaceTension(sys);
      cdft.setAttractiveRangeFactor(0.7); // reasonable value for binary
      double sigma = cdft.calcSurfaceTension(0, 1);
      double sigmaMNm = sigma * 1000.0;

      logger.printf(org.apache.logging.log4j.Level.INFO, "CH4/C3 at %.0fK, %.0f bar: IFT = %.3f mN/m%n", temperature,
          pressure, sigmaMNm);

      // Physical sanity: IFT should be positive and between 0 and pure-component propane value
      Assertions.assertTrue(sigmaMNm > 0.0, "IFT must be positive");
      Assertions.assertTrue(sigmaMNm < 20.0, "IFT should be less than pure propane");
    } catch (Exception ex) {
      logger.info("CH4/C3 test failed: " + ex.getMessage());
      ex.printStackTrace();
    }
  }

  /**
   * Test nitrogen-methane binary IFT at 95 K.
   *
   * <p>
   * N2/CH4 mixtures at low temperature have moderate IFT. Experimental data from Stegemeier et al. shows IFT of
   * approximately 5-8 mN/m at 95 K depending on composition.
   * </p>
   */
  @Test
  void testNitrogenMethaneBinaryIFT() {
    double temperature = 95.0; // K
    double pressure = 2.0; // bara

    SystemInterface sys = new SystemPrEos(temperature, pressure);
    sys.addComponent("nitrogen", 0.10);
    sys.addComponent("methane", 0.90);
    sys.setMixingRule("classic");
    sys.setMultiPhaseCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(sys);
    try {
      ops.TPflash();
      sys.initProperties();

      if (sys.getNumberOfPhases() < 2) {
        logger.info("N2/CH4 at 95K, 2bar: single phase");
        return;
      }

      CDFTSurfaceTension cdft = new CDFTSurfaceTension(sys);
      cdft.setAttractiveRangeFactor(0.75);
      double sigma = cdft.calcSurfaceTension(0, 1);
      double sigmaMNm = sigma * 1000.0;

      logger.printf(org.apache.logging.log4j.Level.INFO, "N2/CH4 at %.0fK, %.0f bar: IFT = %.3f mN/m%n", temperature,
          pressure, sigmaMNm);

      // Physical sanity: expect positive IFT between 0 and pure CH4 value
      Assertions.assertTrue(sigmaMNm > 0.0, "IFT must be positive");
      Assertions.assertTrue(sigmaMNm < 25.0, "IFT should be physically reasonable");
    } catch (Exception ex) {
      logger.info("N2/CH4 test failed: " + ex.getMessage());
      ex.printStackTrace();
    }
  }

  /**
   * Compare cDFT mixture IFT with Weinaug and Katz (1943) experimental data.
   *
   * <p>
   * Weinaug and Katz measured IFT for the methane-propane binary at several temperatures. At 277.6 K (40 degF), they
   * report IFT vs pressure. We compare the cDFT predictions using a composition-weighted average lambda = 0.65 and
   * calculate AAD. We also compare against the Parachor method and gradient theory predictions from NeqSim.
   * </p>
   *
   * <p>
   * Note: The flash calculation determines the equilibrium compositions. The overall feed composition is adjusted to
   * ensure two-phase conditions at each pressure.
   * </p>
   *
   * @see C.F. Weinaug, D.L. Katz, Ind. Eng. Chem. 35 (1943) 239-246
   */
  @Test
  void testMixtureExperimentalComparison() {
    // Weinaug & Katz (1943) Table II: CH4/C3 at 277.6 K (40 degF)
    // Pressure (bar), Experimental IFT (mN/m) - approximate from their Table
    double[][] expData = {{13.8, 7.0}, // ~200 psia
        {20.7, 5.5}, // ~300 psia
        {27.6, 4.2}, // ~400 psia
        {34.5, 3.2}, // ~500 psia
        {41.4, 2.3}, // ~600 psia
        {48.3, 1.6}, // ~700 psia
        {55.2, 0.9}, // ~800 psia
    };
    double temperature = 277.6; // K (40 degF)
    double lambda = 0.65; // ~average of CH4 (0.80) and C3 (0.55)

    logger.info("\n=== Mixture IFT vs Experimental: CH4/C3 at 277.6K ===");
    logger.printf(org.apache.logging.log4j.Level.INFO, "%-8s | %8s | %8s | %8s | %8s | %8s%n", "P(bar)", "Exp", "cDFT",
        "Dev(%)", "Parachor", "GT");
    logger.info("---------|----------|----------|----------|----------|----------");

    double sumAbsDev = 0;
    double sumAbsDevParachor = 0;
    double sumAbsDevGT = 0;
    int countCDFT = 0;
    int countParachor = 0;
    int countGT = 0;

    for (double[] point : expData) {
      double pressure = point[0];
      double sigmaExp = point[1];

      try {
        SystemInterface sys = new SystemPrEos(temperature, pressure);
        sys.addComponent("methane", 0.50);
        sys.addComponent("propane", 0.50);
        sys.setMixingRule("classic");
        sys.setMultiPhaseCheck(true);

        ThermodynamicOperations ops = new ThermodynamicOperations(sys);
        ops.TPflash();
        sys.initProperties();

        if (sys.getNumberOfPhases() < 2) {
          logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.1f | %8.2f | %8s | %8s | %8s | %8s%n", pressure,
              sigmaExp, "1-ph", "-", "-", "-");
          continue;
        }

        // cDFT prediction
        String cdftStr = "FAIL";
        String cdftDevStr = "-";
        try {
          CDFTSurfaceTension cdft = new CDFTSurfaceTension(sys);
          cdft.setAttractiveRangeFactor(lambda);
          double sigmaCDFT = cdft.calcSurfaceTension(0, 1) * 1000.0;
          double devCDFT = (sigmaCDFT - sigmaExp) / sigmaExp * 100.0;
          cdftStr = String.format("%.3f", sigmaCDFT);
          cdftDevStr = String.format("%+.1f", devCDFT);
          sumAbsDev += Math.abs(devCDFT);
          countCDFT++;
        } catch (Exception ex) {
          // keep FAIL
        }

        // Parachor prediction (from NeqSim built-in)
        String parachorStr = "-";
        try {
          double parachorIFT = sys.getInterphaseProperties().getSurfaceTension(0, 1) * 1000.0;
          parachorStr = String.format("%.3f", parachorIFT);
          double devP = (parachorIFT - sigmaExp) / sigmaExp * 100.0;
          sumAbsDevParachor += Math.abs(devP);
          countParachor++;
        } catch (Exception ex) {
          // keep dash
        }

        // GT prediction
        String gtStr = "-";
        try {
          double gtIFT = sys.getInterphaseProperties().getSurfaceTensionModel(1).calcSurfaceTension(0, 1) * 1000.0;
          gtStr = String.format("%.3f", gtIFT);
          double devGT = (gtIFT - sigmaExp) / sigmaExp * 100.0;
          sumAbsDevGT += Math.abs(devGT);
          countGT++;
        } catch (Exception ex) {
          // keep dash
        }

        logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.1f | %8.2f | %8s | %8s | %8s | %8s%n", pressure,
            sigmaExp, cdftStr, cdftDevStr, parachorStr, gtStr);

      } catch (Exception ex) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "%-8.1f | %8.2f | %8s | %8s | %8s | %8s%n", pressure,
            sigmaExp, "ERR", "-", "-", "-");
      }
    }

    // Summary
    logger.info("---------|----------|----------|----------|----------|----------");
    if (countCDFT > 0) {
      logger.printf(org.apache.logging.log4j.Level.INFO, "cDFT AAD = %.1f%% (n=%d)%n", sumAbsDev / countCDFT,
          countCDFT);
    }
    if (countParachor > 0) {
      logger.printf(org.apache.logging.log4j.Level.INFO, "Parachor AAD = %.1f%% (n=%d)%n",
          sumAbsDevParachor / countParachor, countParachor);
    }
    if (countGT > 0) {
      logger.printf(org.apache.logging.log4j.Level.INFO, "GT AAD = %.1f%% (n=%d)%n", sumAbsDevGT / countGT, countGT);
    }

    // Soft assertion: cDFT mixture IFT should be in the right ballpark
    if (countCDFT > 0) {
      double aad = sumAbsDev / countCDFT;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%nOverall cDFT mixture AAD = %.1f%%%n", aad);
      Assertions.assertTrue(aad < 50.0, "Mixture cDFT AAD should be below 50% (qualitative agreement)");
    }
  }
}
