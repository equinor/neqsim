package neqsim.thermo.util.steam;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the {@link Iapws_if97} steam table implementation.
 *
 * <p>
 * All numeric literals include units explicitly in comments. Input pressure values are given in MPa and temperatures in
 * Kelvin. Output values are documented with their units alongside the assertions.
 * </p>
 */
public class Iapws_if97Test {
  @Test
  public void testSaturation() {
    // input pressure in MPa, result is saturation temperature in Kelvin
    double tSat = Iapws_if97.tsat_p(1.0); // MPa -> K
    Assertions.assertEquals(453.0356, tSat, 1e-3); // Kelvin

    // input temperature in Kelvin, result is saturation pressure in MPa
    double pSat = Iapws_if97.psat_t(373.15); // K -> MPa
    Assertions.assertEquals(0.10142, pSat, 1e-5); // MPa
  }

  @Test
  public void testProperties() {
    // properties at 1 MPa and 773.15 K (500 °C)
    double h = Iapws_if97.h_pt(1.0, 773.15); // MPa, K -> kJ/kg
    Assertions.assertEquals(3479.00, h, 1e-2); // kJ/kg

    double s = Iapws_if97.s_pt(1.0, 773.15); // MPa, K -> kJ/(kg*K)
    Assertions.assertEquals(7.76397, s, 1e-5); // kJ/(kg*K)

    double v = Iapws_if97.v_pt(1.0, 773.15); // MPa, K -> m^3/kg
    Assertions.assertEquals(0.35411, v, 1e-5); // m^3/kg
  }

  /** Enthalpy from pressure and entropy, compared with the Python package iapws. */
  @Test
  public void testEnthalpyFromPressureAndEntropy() {
    // pressure in MPa, entropy in kJ/(kg K), enthalpy in kJ/kg: wet, superheated and dense steam
    double[][] cases = {{1.0, 6.0, 2512.104}, {0.01, 8.0, 2536.396}, {0.1, 7.0, 2541.202}, {4.0, 7.5, 3791.215},
        {20.0, 5.0, 2456.211}, {21.0, 4.8, 2333.530}};
    for (double[] c : cases) {
      Assertions.assertEquals(c[2], Iapws_if97.h_ps(c[0], c[1]), 0.05, c[0] + " MPa");
    }
  }

  /** The inverse returns the enthalpy of known states over the whole range of superheated steam. */
  @Test
  public void testEnthalpyFromEntropyIsInverse() {
    for (double p = 0.001; p < Iapws_if97.PC; p *= 1.4) {
      double tSat = Iapws_if97.tsat_p(p);
      for (int i = 0; i <= 20; i++) {
        double t = tSat + (Iapws_if97.MAX_STEAM_TEMPERATURE - tSat) * i / 20.0;
        double s = Iapws_if97.s_pt(p, t, false);
        Assertions.assertEquals(Iapws_if97.h_pt(p, t, false), Iapws_if97.h_ps(p, s), 1e-5, p + " MPa, " + t + " K");
      }
    }
  }

  /** Pressures and entropies outside wet and superheated steam are refused. */
  @Test
  public void testEnthalpyFromEntropyRange() {
    double[][] cases = {{0.0, 7.0}, {22.1, 7.0}, {1.0, 1.0}, {1.0, 12.0}, {Double.NaN, 7.0}, {1.0, Double.NaN}};
    for (double[] c : cases) {
      Assertions.assertThrows(IllegalArgumentException.class, () -> Iapws_if97.h_ps(c[0], c[1]));
    }
  }
}
