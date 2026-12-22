package neqsim.thermo.util.steam;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Independent verification points from IAPWS R7-97(2012), Table 33.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class If97Region3Test {
  /**
   * Invert the rounded tabulated pressure and check all tabulated properties.
   *
   * @param t temperature in K
   * @param rho density in kg/m³
   * @param p pressure in MPa
   * @param h enthalpy in kJ/kg
   * @param u internal energy in kJ/kg
   * @param s entropy in kJ/(kg K)
   * @param cp isobaric heat capacity in kJ/(kg K)
   * @param w speed of sound in m/s
   */
  @ParameterizedTest
  @CsvSource({"650,500,25.5837018,1863.43019,1812.26279,4.05427273,13.8935717,502.005554",
      "650,200,22.2930643,2375.12401,2263.65868,4.85438792,44.6579342,383.444594",
      "750,500,78.3095639,2258.68845,2102.06932,4.46971906,6.34165359,760.696041"})
  void table33(double t, double rho, double p, double h, double u, double s, double cp, double w) {
    assertEquals(p, Iapws_if97.region3Pressure(rho, t), 5e-8);
    double v = Iapws_if97.v_pt(p, t);
    assertEquals(rho, 1 / v, 5e-6);
    assertEquals(h, Iapws_if97.h_pt(p, t), 2e-5);
    assertEquals(u, Iapws_if97.h_pt(p, t) - 1000 * p * v, 2e-5);
    assertEquals(s, Iapws_if97.s_pt(p, t), 2e-8);
    assertEquals(cp, Iapws_if97.cp_pt(p, t), 4e-6);
    assertEquals(w, Iapws_if97.w_pt(p, t), 4e-6);
    // Independent isothermal compressibility identity: cv = cp / (rho * w² * kappaT).
    double drho = 1 / Iapws_if97.v_pt(p + 1e-5, t) - 1 / Iapws_if97.v_pt(p - 1e-5, t);
    assertEquals(2e-5 / drho, Iapws_if97.region3PressureDerivative(1 / v, t), 2e-7);
    assertEquals(cp * 20 / (drho * w * w), Iapws_if97.cv_pt(p, t), 2e-5);
  }

  /** Alternate branches at identical p and T to exercise the state cache and critical limit. */
  @Test
  void saturationClosesAtCriticalPoint() {
    double previous = Double.POSITIVE_INFINITY;
    for (double t : new double[] {623.16, 630, 640, 647, 647.095, 647.0959, 647.09599, 647.095999, 647.0959999}) {
      double p = Iapws_if97.p4_T(t);
      double sf = Iapws_if97.s_pt(p, t, true);
      double sg = Iapws_if97.s_pt(p, t, false);
      assertEquals(sf, Iapws_if97.s_pt(p, t), 1e-10);
      assertTrue(sg > sf && sg - sf < previous);
      assertTrue(Iapws_if97.v_pt(p, t, true) < 1.0 / 322);
      assertTrue(Iapws_if97.v_pt(p, t, false) > 1.0 / 322);
      previous = sg - sf;
    }
    for (boolean liquid : new boolean[] {true, false}) {
      assertEquals(4.412021482, Iapws_if97.s_pt(22.064, 647.096, liquid), 1e-9);
      assertEquals(322, 1 / Iapws_if97.v_pt(22.064, 647.096, liquid), 1e-10);
      assertEquals(Double.POSITIVE_INFINITY, Iapws_if97.cp_pt(22.064, 647.096, liquid));
    }
  }

  /** The independently fitted Gibbs and Helmholtz equations have small boundary differences. */
  @Test
  void regionBoundaries() {
    double p = 348.05185628969 + 700 * (-1.1671859879975 + 700 * 0.0010192970039326);
    assertTrue(!If97Region3.contains(p - 1e-6, 700));
    assertTrue(If97Region3.contains(p + 1e-6, 700));
    assertEquals(Iapws_if97.h_pt(p - 1e-6, 700), Iapws_if97.h_pt(p + 1e-6, 700), 0.2);
    assertEquals(Iapws_if97.s_pt(25, 623.15), Iapws_if97.s_pt(25, 623.150001), 0.001);
    assertEquals(523.507519, Iapws_if97.tsat_p(4), 1e-6);
  }
}
