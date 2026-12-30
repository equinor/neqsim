package neqsim.thermo.util.gerg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.netlib.util.doubleW;
import org.netlib.util.intW;
import org.netlib.util.StringW;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemInterface;

/** Regression tests for critical-property initialization in the EOS-CG mixture reducing functions. */
class EOSCGMixtureReducingTest {
  @ParameterizedTest
  @ValueSource(ints = {22, 23, 24, 25, 26, 27, 28})
  void addedComponentsHaveFiniteCriticalFactorsOnFirstSetup(int component) {
    EOSCGModel model = new EOSCGModel();
    model.SetupEOSCG();

    assertEquals(0.5 / Math.cbrt(model.Dc[component]), model.Vc3[component], 1.0e-14);
    assertEquals(Math.sqrt(model.Tc[component]), model.Tc2[component], 1.0e-14);
    double[] composition = new double[29];
    composition[3] = 0.95;
    composition[component] = 0.05;
    doubleW temperature = new doubleW(0.0);
    doubleW density = new doubleW(0.0);
    model.ReducingParametersGERG(composition, temperature, density);
    assertTrue(Double.isFinite(temperature.val) && temperature.val > 0.0);
    assertTrue(Double.isFinite(density.val) && density.val > 0.0);
  }

  @Test
  void co2So2ReducingFunctionsMatchBinaryMixingEquation() {
    EOSCGModel model = new EOSCGModel();
    model.SetupEOSCG();
    double[] composition = new double[29];
    composition[3] = 0.95;
    composition[22] = 0.05;
    doubleW temperature = new doubleW(0.0);
    doubleW density = new doubleW(0.0);
    model.ReducingParametersGERG(composition, temperature, density);

    // EOS-CG-2021 Table 4: CO2 + SO2, in that order; F_ij = 0.
    double expectedTemperature = 0.95 * 0.95 * 304.1282 + 0.05 * 0.05 * 430.64
        + 2.0 * 0.95 * 0.05 * 1.020063 * 1.007975 * Math.sqrt(304.1282 * 430.64) / (1.020063 * 1.020063 * 0.95 + 0.05);
    double expectedVolume = 0.95 * 0.95 / 10.624978698 + 0.05 * 0.05 / 8.195
        + 2.0 * 0.95 * 0.05 * 0.889865 * 1.005778 * Math.pow(1.0 / Math.cbrt(10.624978698) + 1.0 / Math.cbrt(8.195), 3)
            / 8.0 / (0.889865 * 0.889865 * 0.95 + 0.05);
    assertEquals(expectedTemperature, temperature.val, 1.0e-10);
    assertEquals(1.0 / expectedVolume, density.val, 1.0e-10);
  }

  @ParameterizedTest
  @EnumSource(value = PhaseType.class, names = {"GAS", "LIQUID"})
  void nonconvergedIdealGasFallbackRemainsRejected(PhaseType phaseType) {
    SystemInterface fluid = new SystemEOSCGEos(298.15, 50.0);
    fluid.addComponent("CO2", 0.95);
    fluid.addComponent("SO2", 0.05);
    fluid.init(0);
    NeqSimEOSCG eos = new NeqSimEOSCG(fluid.getPhase(0), new EOSCG() {
      @Override
      public void pressure(double temperature, double density, double[] composition, doubleW p, doubleW z) {
        p.val = Double.NaN;
        z.val = Double.NaN;
      }

      @Override
      public void density(int flag, double temperature, double pressure, double[] composition, doubleW density,
          intW error, StringW message) {
        density.val = pressure / (8.314462618 * temperature);
        error.val = 1;
        message.val = "Calculation failed to converge; ideal gas density returned.";
      }
    });
    IllegalStateException failure = assertThrows(IllegalStateException.class, () -> eos.getMolarDensity(phaseType));
    assertTrue(failure.getMessage().contains("ideal gas density returned"));
  }

  @Test
  void eoscgExtendsGergWithoutChangingGergConstantsOrSlotSizing() {
    GERG2008 gerg = new GERG2008();
    gerg.SetupGERG();
    EOSCGModel eoscg = new EOSCGModel();
    eoscg.SetupEOSCG();

    assertEquals(21, gerg.NcGERG);
    assertEquals(22, gerg.MaxFlds);
    assertEquals(23, gerg.xold.length);
    assertEquals(8.314472, gerg.RGERG, 0.0);

    assertEquals(28, eoscg.NcGERG);
    assertEquals(28, eoscg.MaxFlds);
    assertEquals(29, eoscg.xold.length);
    assertEquals(8.314462618, eoscg.RGERG, 0.0);
  }

  @Test
  void repeatedSetupPreservesSo2IdealAndAddedPureFluidProperties() {
    EOSCGModel first = new EOSCGModel();
    first.SetupEOSCG();
    EOSCGModel repeated = new EOSCGModel();
    repeated.SetupEOSCG();
    repeated.SetupEOSCG();

    double[] so2 = new double[29];
    so2[22] = 1.0;
    doubleW[] a0First = {new doubleW(0.0), new doubleW(0.0), new doubleW(0.0)};
    doubleW[] a0Repeated = {new doubleW(0.0), new doubleW(0.0), new doubleW(0.0)};
    first.Alpha0EOSCG(450.0, 3.0, so2, a0First);
    repeated.Alpha0EOSCG(450.0, 3.0, so2, a0Repeated);
    for (int i = 0; i < 3; i++) {
      assertEquals(a0First[i].val, a0Repeated[i].val, 0.0);
    }

    // Verify SO2 special ideal-gas term matches finite-difference tau derivative of a0[0].
    double t = 450.0;
    double dt = 1.0e-4;
    doubleW[] a0Plus = {new doubleW(0.0), new doubleW(0.0), new doubleW(0.0)};
    doubleW[] a0Minus = {new doubleW(0.0), new doubleW(0.0), new doubleW(0.0)};
    first.Alpha0EOSCG(t + dt, 3.0, so2, a0Plus);
    first.Alpha0EOSCG(t - dt, 3.0, so2, a0Minus);
    double numericTauDerivative = -t * (a0Plus[0].val - a0Minus[0].val) / (2.0 * dt);
    assertEquals(numericTauDerivative, a0First[1].val, 1.0e-7);

    // Verify repeated setup preserves pressure for all added pure fluids (slots 22-28).
    for (int slot = 22; slot <= 28; slot++) {
      double[] pure = new double[29];
      pure[slot] = 1.0;
      doubleW pFirst = new doubleW(0.0);
      doubleW zFirst = new doubleW(0.0);
      doubleW pRepeated = new doubleW(0.0);
      doubleW zRepeated = new doubleW(0.0);
      double temperature = 1.1 * first.Tc[slot];
      double density = 0.5 * first.Dc[slot];
      first.PressureEOSCG(temperature, density, pure, pFirst, zFirst);
      repeated.PressureEOSCG(temperature, density, pure, pRepeated, zRepeated);
      assertTrue(Double.isFinite(pFirst.val) && pFirst.val > 0.0);
      assertEquals(pFirst.val, pRepeated.val, 0.0);
      assertEquals(zFirst.val, zRepeated.val, 0.0);
    }
  }

  @Test
  void addedPureFluidTablesPopulateExpectedTermCountsAndFiniteProperties() {
    EOSCGModel model = new EOSCGModel();
    model.SetupEOSCG();

    int[][] expectedCounts = {
        // slot, kpol, kexp, kgauss
        {22, 5, 5, 6}, {23, 5, 3, 10}, {24, 5, 5, 5}, {25, 5, 5, 5}, {26, 5, 5, 4}, {27, 5, 5, 5}, {28, 5, 5, 5}};
    for (int[] row : expectedCounts) {
      int slot = row[0];
      assertEquals(row[1], model.kpol[slot]);
      assertEquals(row[2], model.kexp[slot]);
      assertEquals(row[3], model.kgauss[slot]);
      assertTrue(model.MMiGERG[slot] > 0.0);
      assertTrue(model.Dc[slot] > 0.0);
      assertTrue(model.Tc[slot] > 0.0);

      if (slot == 22) {
        assertEquals(-0.0159272204, model.n0i[slot][7], 0.0);
        assertEquals(-1.0, model.th0i[slot][7], 0.0);
        // Verify normalized SO2 Gaussian column mapping: {n, d, t, eta, beta, gamma, epsilon}.
        assertEquals(1.061, model.eta_pure[22][11], 0.0);
        assertEquals(0.967, model.beta_pure[22][11], 0.0);
        assertEquals(1.276, model.gamma_pure[22][11], 0.0);
        assertEquals(0.832, model.epsilon_pure[22][11], 0.0);
      } else {
        assertEquals(0.0, model.n0i[slot][7], 0.0);
        assertEquals(0.0, model.th0i[slot][7], 0.0);
      }

      double[] pure = new double[29];
      pure[slot] = 1.0;
      doubleW p = new doubleW(0.0);
      doubleW z = new doubleW(0.0);
      doubleW dPdD = new doubleW(0.0);
      doubleW d2PdD2 = new doubleW(0.0);
      doubleW d2PdTD = new doubleW(0.0);
      doubleW dPdT = new doubleW(0.0);
      doubleW u = new doubleW(0.0);
      doubleW h = new doubleW(0.0);
      doubleW s = new doubleW(0.0);
      doubleW cv = new doubleW(0.0);
      doubleW cp = new doubleW(0.0);
      doubleW w = new doubleW(0.0);
      doubleW g = new doubleW(0.0);
      doubleW jt = new doubleW(0.0);
      doubleW kappa = new doubleW(0.0);
      doubleW a = new doubleW(0.0);
      model.PropertiesEOSCG(1.15 * model.Tc[slot], 0.5 * model.Dc[slot], pure, p, z, dPdD, d2PdD2, d2PdTD, dPdT, u, h,
          s, cv, cp, w, g, jt, kappa, a);
      for (double val : new double[] {p.val, z.val, dPdD.val, d2PdD2.val, d2PdTD.val, dPdT.val, u.val, h.val, s.val,
          cv.val, cp.val, w.val, g.val, jt.val, kappa.val, a.val}) {
        assertTrue(Double.isFinite(val));
      }
      assertTrue(p.val > 0.0 && cv.val > 0.0 && cp.val > 0.0 && w.val > 0.0);
    }
  }
}
