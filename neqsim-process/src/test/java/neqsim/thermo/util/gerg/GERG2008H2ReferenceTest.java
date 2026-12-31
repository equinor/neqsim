package neqsim.thermo.util.gerg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.netlib.util.doubleW;
import neqsim.thermo.system.SystemGERG2008Eos;

/**
 * Main-paper verification for Beckmüller et al. (2021), doi:10.1063/5.0040533.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class GERG2008H2ReferenceTest {
  // Table 12: partner, T (K), density (mol/m3), p (MPa), Cp (J/mol/K), w (m/s), h (J/mol), s (J/mol/K), a (J/mol).
  private static final double[][] STATES = {
      {1, 150, 500, 0.600550622, 31.8336323, 398.9928799, -1633.134091, 11.69136117, -4587.939512},
      {1, 150, 30000, 68.34769157, 40.81884953, 1321.412632, -4362.150985, -39.98963321, -641.9623887},
      {1, 250, 20000, 54.33554554, 43.16071594, 949.346793, -284.0511141, -16.39113026, 1096.954174},
      {1, 400, 2000, 6.726785283, 37.47080034, 662.291453, 6471.618216, 23.25696443, -6194.560198},
      {2, 90, 500, 0.356514001, 28.52201762, 243.6801703, -2776.388493, 4.122689122, -3860.458515},
      {2, 90, 30000, 29.14078901, 41.26186557, 844.8178239, -5236.548963, -48.26292398, -1864.245439},
      {2, 250, 20000, 65.60743718, 35.76072868, 759.5176811, 1446.925315, -14.65720406, 1830.854471},
      {2, 400, 2000, 6.865680124, 30.05858535, 536.1024574, 6103.777267, 21.79889992, -6048.622763},
      {17, 100, 500, 0.398173739, 28.35826877, 257.1794601, -2511.716106, 6.07077138, -3915.140721},
      {17, 100, 30000, 26.39999072, 44.10307693, 743.0206545, -5188.540727, -44.96285504, -1572.254913},
      {17, 250, 20000, 62.38126662, 37.09940012, 727.5828052, 1188.425584, -14.71186292, 1747.327983},
      {17, 400, 2000, 6.854666627, 30.18671768, 535.5658729, 6089.34335, 21.79152997, -6054.601952},
      {3, 260, 500, 1.046937897, 34.88944665, 322.0787443, 1650.155143, 23.96225465, -6673.906858},
      {3, 260, 28000, 85.16586337, 51.96649829, 803.7532831, -3460.609571, -26.90699251, 493.5705035},
      {3, 350, 20000, 69.13317365, 52.29572509, 639.9155282, 1167.536878, -9.433365339, 1012.556064},
      {3, 400, 2000, 6.489091224, 39.90481656, 400.6261921, 6191.312059, 23.18812645, -6328.484133}};

  /** Check all six properties, reusing the same kernel across compositions and densities. */
  @Test
  void matchesTable12() {
    GERG2008H2 model = new GERG2008H2();
    model.SetupGERG();
    doubleW[] v = new doubleW[16];
    for (int i = 0; i < v.length; i++) {
      v[i] = new doubleW(0);
    }
    String[] names = {"pressure", "Cp", "sound speed", "enthalpy", "entropy", "Helmholtz energy"};
    for (double[] row : STATES) {
      double[] x = new double[22];
      x[(int) row[0]] = 0.6;
      x[15] = 0.4;
      model.PropertiesGERG(row[1], row[2] / 1000, x, v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10],
          v[11], v[12], v[13], v[14], v[15]);
      double[] actual = {v[0].val / 1000, v[10].val, v[11].val, v[7].val, v[8].val, v[15].val};
      for (int i = 0; i < actual.length; i++) {
        double expected = row[i + 3];
        assertEquals(expected, actual[i], Math.abs(expected) * 1e-7,
            names[i] + " for partner " + row[0] + " at " + row[1] + " K and " + row[2] + " mol/m3");
      }
    }
  }

  /** Check the public pressure-to-density path for the last state in Table 12. */
  @Test
  void solvesCarbonDioxideHydrogenDensity() {
    SystemGERG2008Eos system = new SystemGERG2008Eos(400.0, 64.89091224);
    system.addComponent("CO2", 0.6);
    system.addComponent("hydrogen", 0.4);
    system.useHydrogenEnhancedModel();
    system.setNumberOfPhases(1);
    system.setForceSinglePhase("GAS");
    system.init(0);
    system.init(3);
    assertEquals(2000, system.getPhase(0).getDensity("mol/m3"), 2e-5);
  }

  /** Check departure discovery for composition derivatives and unaffected binary parameters. */
  @Test
  void limitsBinaryChangesToPublishedPairs() {
    GERG2008 standard = new GERG2008();
    standard.SetupGERG();
    GERG2008H2 model = new GERG2008H2();
    model.SetupGERG();
    for (int i : new int[] {1, 2, 3, 17}) {
      assertTrue(model.hasDepartureFunction(Math.min(i, 15), Math.max(i, 15)));
    }
    for (int i : new int[] {4, 5}) {
      assertEquals(standard.btij[i][15], model.btij[i][15]);
      assertEquals(standard.bvij[i][15], model.bvij[i][15]);
      assertEquals(standard.gtij[i][15] / standard.Tc2[15], model.gtij[i][15] / model.Tc2[15], 1e-12);
      assertEquals(standard.gvij[i][15] / Math.pow(standard.Vc3[i] + standard.Vc3[15], 3),
          model.gvij[i][15] / Math.pow(model.Vc3[i] + model.Vc3[15], 3), 1e-12);
    }
  }
}
