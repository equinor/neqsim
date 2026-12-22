package neqsim.thermo.util.steam;

import java.util.Arrays;

/**
 * IAPWS R7-97(2012), Eq. 28 and Tables 30-32. Density in kg/m³, pressure in MPa, energy in kJ/kg. Each thread reuses
 * one polynomial workspace and one exact state across the six property calls.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class If97Region3 {
  private static final double R = 0.461526;
  private static final double RHOC = 322.0;
  private static final double LOG = 1.0658070028513;
  private static final ThreadLocal<If97Region3> LOCAL = ThreadLocal.withInitial(If97Region3::new);
  private static final int[] I = {0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 3, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5,
      6, 6, 6, 7, 8, 9, 9, 10, 10, 11};
  private static final int[] J = {0, 1, 2, 7, 10, 12, 23, 2, 6, 15, 17, 0, 2, 6, 7, 22, 26, 0, 2, 4, 16, 26, 0, 2, 4,
      26, 1, 3, 26, 0, 2, 26, 2, 26, 2, 26, 0, 1, 26};
  private static final double[] N = {-15.732845290239, 20.944396974307, -7.6867707878716, 2.6185947787954,
      -2.808078114862, 1.2053369696517, -0.0084566812812502, -1.2654315477714, -1.1524407806681, 0.88521043984318,
      -0.64207765181607, 0.38493460186671, -0.85214708824206, 4.8972281541877, -3.0502617256965, 0.039420536879154,
      0.12558408424308, -0.2799932969871, 1.389979956946, -2.018991502357, -0.0082147637173963, -0.47596035734923,
      0.0439840744735, -0.44476435428739, 0.90572070719733, 0.70522450087967, 0.10770512626332, -0.32913623258954,
      -0.50871062041158, -0.022175400873096, 0.094260751665092, 0.16436278447961, -0.013503372241348,
      -0.014834345352472, 0.00057922953628084, 0.0032308904703711, 8.0964802996215e-05, -0.00016557679795037,
      -4.4923899061815e-05};

  // Coefficients in delta for phi, tau * phi_tau and tau² * phi_tautau.
  private final double[] a = new double[12];
  private final double[] b = new double[12];
  private final double[] c = new double[12];
  private final double[] powers = new double[27];
  private double temperature = Double.NaN;
  private double pressure = Double.NaN;
  private boolean liquid;
  private double slope;
  double v;
  double h;
  double s;
  double cp;
  double cv;
  double w;

  /**
   * Test Eq. 5 (B23). Lower temperatures go directly to the existing Gibbs equations.
   *
   * @param p pressure in MPa
   * @param t temperature in K
   * @return whether the dense-fluid equation applies
   */
  static boolean contains(double p, double t) {
    return t > 623.15 && t <= 863.15 && p <= Iapws_if97.MAX_PRESSURE
        && p > 348.05185628969 + t * (-1.1671859879975 + t * 0.0010192970039326);
  }

  /**
   * Evaluate a stable state. Only saturation requires a branch choice.
   *
   * @param p pressure in MPa
   * @param t temperature in K
   * @param liquid select saturated liquid rather than vapor
   * @return thread-local result for immediate scalar access
   */
  static If97Region3 at(double p, double t, boolean liquid) {
    If97Region3 state = LOCAL.get();
    if (p != state.pressure || t != state.temperature || liquid != state.liquid) {
      state.pressure = Double.NaN;
      if (t != state.temperature) {
        state.prepare(t);
      }
      state.evaluate(state.density(p, liquid));
      state.liquid = liquid;
      state.pressure = p;
    }
    return state;
  }

  /**
   * Direct density evaluation for volume-based callers. No pressure inversion is needed.
   *
   * @param rho density in kg/m³
   * @param t temperature in K
   * @param derivative select the isothermal derivative instead of pressure
   * @return pressure in MPa or its derivative with respect to density
   */
  static double direct(double rho, double t, boolean derivative) {
    If97Region3 state = LOCAL.get();
    if (t != state.temperature) {
      state.pressure = Double.NaN;
      state.prepare(t);
    }
    double p = state.pressureAt(rho);
    return derivative ? state.slope : p;
  }

  /**
   * Collect equal powers of density once, outside the pressure iteration.
   *
   * @param t temperature in K
   */
  private void prepare(double t) {
    temperature = t;
    double tau = Iapws_if97.TC / t;
    powers[0] = 1;
    for (int k = 1; k < powers.length; k++) {
      powers[k] = powers[k - 1] * tau;
    }
    Arrays.fill(a, 0);
    Arrays.fill(b, 0);
    Arrays.fill(c, 0);
    for (int k = 0; k < N.length; k++) {
      int i = I[k];
      int j = J[k];
      double term = N[k] * powers[j];
      a[i] += term;
      b[i] += j * term;
      c[i] += j * (j - 1) * term;
    }
  }

  /**
   * Horner evaluation of the pressure and its isothermal density derivative.
   *
   * @param rho density in kg/m³
   * @return pressure in MPa
   */
  private double pressureAt(double rho) {
    double d = rho / RHOC;
    double z = 0;
    double k = 0;
    for (int i = a.length - 1; i > 0; i--) {
      double term = i * a[i];
      z = z * d + term;
      k = k * d + (i + 1) * term;
    }
    double scale = R * temperature / 1000;
    slope = scale * (LOG + d * k);
    return rho * scale * (LOG + d * z);
  }

  /**
   * Safeguarded Newton from the outer stable branch. Below the critical temperature, shrink the bracket away from
   * negative compressibility instead of accepting a spinodal or an unstable root.
   *
   * @param p pressure in MPa
   * @param dense saturation branch
   * @return stable density in kg/m³
   */
  private double density(double p, boolean dense) {
    double t = temperature;
    if (Math.abs(t - Iapws_if97.TC) < 1e-9 && Math.abs(p - Iapws_if97.PC) < 1e-9) {
      return RHOC;
    }
    double lo = 0;
    double hi = 800;
    if (t < Iapws_if97.TC) {
      double ps = Iapws_if97.p4_T(t);
      // Very close to Tc the independent Region 4 fit can lie outside the two-root
      // interval of Eq. 28. Match its pressure origin to the critical isochore,
      // fading out over 0.1 mK. The shift is below 2e-8 MPa and vanishes 1 Pa away.
      double distance = Math.abs(p - ps);
      double weight = 1 - (Iapws_if97.TC - t) / 1e-4;
      if (weight > 0 && distance < 1e-6) {
        p += weight * (1 - distance / 1e-6) * (pressureAt(RHOC) - ps);
      }
      if (distance > 1e-10) {
        dense = p > ps;
      }
      if (dense) {
        lo = RHOC;
      } else {
        hi = RHOC;
      }
    }
    double rho = lo > 0 ? hi : p * 1000 / (R * t);
    for (int iter = 0; iter < 80; iter++) {
      double error = pressureAt(rho) - p;
      if (slope > 0 && Math.abs(error) < 2e-11) {
        return rho;
      }
      if (slope <= 0 ? dense : error < 0) {
        lo = rho;
      } else {
        hi = rho;
      }
      double next = slope > 0 ? rho - error / slope : Double.NaN;
      rho = next > lo && next < hi ? next : 0.5 * (lo + hi);
    }
    throw new IllegalStateException("IF97 Region 3 density failed at " + p + " MPa, " + t + " K");
  }

  /**
   * Evaluate scaled Helmholtz derivatives at the converged density (Table 31).
   *
   * @param rho density in kg/m³
   */
  private void evaluate(double rho) {
    double d = rho / RHOC;
    double phi = LOG * Math.log(d);
    double z = LOG;
    double u = 0;
    double cross = 0;
    double curvature = 0;
    double power = 1;
    for (int i = 0; i < a.length; i++) {
      phi += power * a[i];
      z += i * power * a[i];
      u += power * b[i];
      cross += i * power * b[i];
      curvature += power * c[i];
      power *= d;
    }
    double rt = R * temperature;
    double stiffness = rho == RHOC && Math.abs(temperature - Iapws_if97.TC) < 1e-9 ? 0 : slope * 1000 / rt;
    double coupling = (z - cross) * (z - cross);
    v = 1 / rho;
    h = rt * (u + z);
    s = R * (u - phi);
    cv = -R * curvature;
    cp = stiffness == 0 ? Double.POSITIVE_INFINITY : cv + R * coupling / stiffness;
    w = Math.sqrt(1000 * rt * (stiffness - coupling / curvature));
  }
}
