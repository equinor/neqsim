package neqsim.thermo.util.spanwagner;

import neqsim.thermo.phase.PhaseType;

/**
 * Utility class implementing the Span–Wagner reference equation of state for carbon dioxide. All properties are
 * returned on a molar basis in SI units.
 *
 * @author esol
 */
public final class NeqSimSpanWagner {
  private NeqSimSpanWagner() {
  }

  // Gas constant and critical parameters for CO2
  private static final double R = 8.31451; // J/mol/K
  private static final double TC = 304.1282; // K
  private static final double PC = 7.3773e6; // Pa
  private static final double RHOC = 10624.9063; // mol/m3

  // Ideal-gas coefficients
  private static final double LEAD_A1 = 8.37304456;
  private static final double LEAD_A2 = -3.70454304;
  private static final double LOGTAU_A = 2.5;
  private static final double OFFSET_A1 = -14.4979156224319;
  private static final double OFFSET_A2 = 8.82013935801453;
  private static final double[] N0 = {1.99427042, 0.62105248, 0.41195293, 1.04028922, 0.08327678};
  private static final double[] T0 = {3.15163, 6.1119, 6.77708, 11.32384, 27.08792};

  // Residual power-series terms (Span–Wagner n, d, t, c=l)
  private static final double[] N = {0.388568232032, 2.93854759427, -5.5867188535, -0.767531995925, 0.317290055804,
      0.548033158978, 0.122794112203, 2.16589615432, 1.58417351097, -0.231327054055, 0.0581169164314, -0.553691372054,
      0.489466159094, -0.0242757398435, 0.0624947905017, -0.121758602252, -0.370556852701, -0.0167758797004,
      -0.11960736638, -0.0456193625088, 0.0356127892703, -0.00744277271321, -0.00173957049024, -0.0218101212895,
      0.0243321665592, -0.0374401334235, 0.143387157569, -0.134919690833, -0.0231512250535, 0.0123631254929,
      0.00210583219729, -0.000339585190264, 0.00559936517716, -0.000303351180556};
  private static final double[] D = {1, 1, 1, 1, 2, 2, 3, 1, 2, 4, 5, 5, 5, 6, 6, 6, 1, 1, 4, 4, 4, 7, 8, 2, 3, 3, 5, 5,
      6, 7, 8, 10, 4, 8};
  private static final double[] T = {0, 0.75, 1, 2, 0.75, 2, 0.75, 1.5, 1.5, 2.5, 0, 1.5, 2, 0, 1, 2, 3, 6, 3, 6, 8, 6,
      0, 7, 12, 16, 22, 24, 16, 24, 8, 2, 28, 14};
  private static final double[] L = {0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 3, 3, 3, 4, 4,
      4, 4, 4, 4, 5, 6};

  // Gaussian terms
  private static final double[] GN = {-213.654886883, 26641.5691493, -24027.2122046, -283.41603424, 212.472844002};
  private static final double[] GD = {2, 2, 2, 3, 3};
  private static final double[] GT = {1, 0, 1, 3, 3};
  private static final double[] GBETA = {325, 300, 300, 275, 275};
  private static final double[] GGAMMA = {1.16, 1.19, 1.19, 1.25, 1.22};
  private static final double[] GEPS = {1, 1, 1, 1, 1};
  private static final double[] GETA = {25, 25, 25, 15, 20};

  /** Upper reduced density of the search, about 1870 kg/m3 and outside the fluid range of the equation. */
  private static final double MAXIMUM_DELTA = 4.0;
  /** Relative step size at which a density iteration has converged; the Newton error after the step is far smaller. */
  private static final double DENSITY_TOLERANCE = 1e-8;
  /** Largest relative change of density in one step towards the critical density. */
  private static final double MAXIMUM_INWARD_STEP = 0.1;
  /** Iteration limit; plain bisection of the widest bracket to the tolerance needs about 30 steps. */
  private static final int MAXIMUM_DENSITY_ITERATIONS = 100;

  /** Holder for Helmholtz energy derivatives. */
  private static class Derivs {
    double a0; // ideal part
    double a0_t;
    double a0_tt;
    double ar; // residual part
    double ar_d;
    double ar_dd;
    double ar_t;
    double ar_tt;
    double ar_dt;
  }

  /**
   * Evaluate ideal-gas contribution and derivatives.
   *
   * @param delta reduced density (rho / rhoc)
   * @param tau inverse reduced temperature (Tc / T)
   * @param d holder for derivative terms that will be populated
   */
  private static void alpha0(double delta, double tau, Derivs d) {
    d.a0 = Math.log(delta) + LEAD_A1 + LEAD_A2 * tau + OFFSET_A1 + OFFSET_A2 * tau + LOGTAU_A * Math.log(tau);
    d.a0_t = LEAD_A2 + OFFSET_A2 + LOGTAU_A / tau;
    d.a0_tt = -LOGTAU_A / (tau * tau);
    for (int i = 0; i < N0.length; i++) {
      double ei = Math.exp(-T0[i] * tau);
      double denom = 1.0 - ei;
      d.a0 += N0[i] * Math.log(denom);
      d.a0_t += N0[i] * T0[i] * ei / denom;
      d.a0_tt -= N0[i] * T0[i] * T0[i] * ei / (denom * denom);
    }
  }

  /**
   * Evaluate residual contribution and derivatives (power + gaussian terms).
   *
   * @param delta reduced density (rho / rhoc)
   * @param tau inverse reduced temperature (Tc / T)
   * @param d holder for derivative terms that will be populated
   */
  private static void alphar(double delta, double tau, Derivs d) {
    for (int i = 0; i < N.length; i++) {
      double expc = L[i] == 0 ? 1.0 : Math.exp(-Math.pow(delta, L[i]));
      double deltaPow = Math.pow(delta, D[i]);
      double tauPow = Math.pow(tau, T[i]);
      double common = N[i] * deltaPow * tauPow * expc;
      d.ar += common;
      double dterm = D[i] / delta - (L[i] == 0 ? 0.0 : L[i] * Math.pow(delta, L[i] - 1));
      d.ar_d += common * dterm;
      d.ar_dd += common * (dterm * dterm
          + (-D[i] / (delta * delta) - (L[i] == 0 ? 0.0 : L[i] * (L[i] - 1) * Math.pow(delta, L[i] - 2))));
      double tterm = T[i] / tau;
      d.ar_t += common * tterm;
      d.ar_tt += common * tterm * (tterm - 1.0 / tau);
      d.ar_dt += common * dterm * tterm;
    }
    for (int i = 0; i < GN.length; i++) {
      double dr = delta - GEPS[i];
      double tr = tau - GGAMMA[i];
      double exp = Math.exp(-GETA[i] * dr * dr - GBETA[i] * tr * tr);
      double deltaPow = Math.pow(delta, GD[i]);
      double tauPow = Math.pow(tau, GT[i]);
      double common = GN[i] * deltaPow * tauPow * exp;
      d.ar += common;
      double dterm = GD[i] / delta - 2 * GETA[i] * dr;
      d.ar_d += common * dterm;
      d.ar_dd += common * (dterm * dterm + (-GD[i] / (delta * delta) - 2 * GETA[i]));
      double tterm = GT[i] / tau - 2 * GBETA[i] * tr;
      d.ar_t += common * tterm;
      d.ar_tt += common * (tterm * tterm + (-GT[i] / (tau * tau) - 2 * GBETA[i]));
      d.ar_dt += common * dterm * tterm;
    }
  }

  /**
   * Solve for reduced density delta given temperature and pressure.
   *
   * @param tau inverse reduced temperature (Tc / T)
   * @param pressure system pressure in Pascal
   * @param type phase type used for the initial guess
   * @return reduced density
   */
  private static double density(double tau, double pressure, PhaseType type) {
    double delta;
    // Above Tc and below Pc, pure CO2 has one gas root. A TP stability trial may still
    // request liquid. Starting at three times the critical density can then send Newton
    // through zero into the nonphysical region of the Span-Wagner (1996) Helmholtz EOS.
    if (type == PhaseType.LIQUID && (tau > 1.0 || pressure >= PC)) {
      delta = 3.0; // improved high-density initial guess
    } else {
      delta = pressure / (R * (TC / tau)) / RHOC; // gas-like guess
    }
    for (int iter = 0; iter < 100; iter++) {
      Derivs d = new Derivs();
      alphar(delta, tau, d);
      double f = R * (TC / tau) * RHOC * delta * (1 + delta * d.ar_d) - pressure;
      double df = R * (TC / tau) * RHOC * (1 + 2 * delta * d.ar_d + delta * delta * d.ar_dd);
      double deltaNew = delta - f / df;
      if (Math.abs(deltaNew - delta) < 1e-12) {
        return deltaNew;
      }
      delta = deltaNew;
    }
    return delta;
  }

  /**
   * Solve for the molar density of the fluid root that lies on the same side of the critical density as a guess.
   *
   * <p>
   * Above the critical temperature there is one root, and it is returned for any guess. Below the critical temperature
   * the pressure curve P(rho) can have a gas root and a liquid root. The guess selects one of them, so a saturated gas
   * and a saturated liquid keep different densities also when another equation of state puts the saturation pressure at
   * a slightly different place. If that root does not exist at this pressure, the only remaining root is returned.
   * </p>
   *
   * @param temperature temperature in K
   * @param pressure pressure in Pa
   * @param densityGuess approximate molar density in mol/m3; only its size compared with the critical density matters
   * for the selected root
   * @return molar density in mol/m3 at a mechanically stable root, or NaN for invalid input or when no root is found
   */
  public static double getDensityNear(double temperature, double pressure, double densityGuess) {
    if (!Double.isFinite(temperature) || temperature <= 0.0 || !Double.isFinite(pressure) || pressure <= 0.0
        || !Double.isFinite(densityGuess) || densityGuess <= 0.0) {
      return Double.NaN;
    }
    double tau = TC / temperature;
    if (temperature >= TC) {
      return RHOC * solveSingleRoot(tau, pressure, densityGuess / RHOC);
    }
    boolean dense = densityGuess > RHOC;
    double delta = solveBranch(tau, pressure, dense);
    if (Double.isNaN(delta)) {
      delta = solveBranch(tau, pressure, !dense);
    }
    return RHOC * delta;
  }

  /**
   * Finds the gas or the liquid root below the critical temperature with Newton steps from the outer side.
   *
   * <p>
   * The gas isotherm starts as an ideal gas and bends downwards, and the liquid isotherm bends upwards. Newton steps
   * from the ideal-gas density therefore move towards the gas root without passing it. The liquid search starts at the
   * saturated liquid density: a root at lower pressure is approached in the same way, and for a root at higher pressure
   * the first step goes to the denser side of it. This matters because the reference equation has extra roots without
   * physical meaning between the two branches, which a start near the critical density can hit. A step that reaches the
   * unstable region, where the pressure falls with density, or the other side of the critical density shows that the
   * branch has no root. Steps towards the critical density are limited, so that they do not jump over that region.
   * </p>
   *
   * @param tau inverse reduced temperature (Tc / T), above 1
   * @param pressure pressure in Pa
   * @param dense true for the liquid branch, false for the gas branch
   * @return reduced density, or NaN if the branch has no root at this pressure
   */
  private static double solveBranch(double tau, double pressure, boolean dense) {
    double pressureScale = R * TC / tau * RHOC;
    double delta = dense ? saturatedLiquidDelta(tau) : Math.min(pressure / pressureScale, 1.0);
    for (int iteration = 0; iteration < MAXIMUM_DENSITY_ITERATIONS; iteration++) {
      Derivs d = new Derivs();
      alphar(delta, tau, d);
      double error = pressureScale * delta * (1.0 + delta * d.ar_d) - pressure;
      double slope = pressureScale * (1.0 + 2.0 * delta * d.ar_d + delta * delta * d.ar_dd);
      double next = delta - error / slope;
      if (dense) {
        next = Math.max(next, (1.0 - MAXIMUM_INWARD_STEP) * delta);
      } else {
        next = Math.min(next, (1.0 + MAXIMUM_INWARD_STEP) * delta);
      }
      if (!(slope > 0.0) || !(next > 0.0) || next > 1.0 != dense) {
        return Double.NaN;
      }
      if (Math.abs(next - delta) <= DENSITY_TOLERANCE * delta) {
        return next;
      }
      delta = next;
    }
    return Double.NaN;
  }

  /**
   * Evaluates the ancillary equation for the saturated liquid density, Span and Wagner (1996). The deviation from the
   * equation of state is below 0.1 % up to 303 K.
   *
   * @param tau inverse reduced temperature (Tc / T), above 1
   * @return reduced saturated liquid density
   */
  private static double saturatedLiquidDelta(double tau) {
    double theta = 1.0 - 1.0 / tau;
    return Math.exp(1.9245108 * Math.pow(theta, 0.34) - 0.62385555 * Math.sqrt(theta)
        - 0.32731127 * Math.pow(theta, 10.0 / 6.0) + 0.39245142 * Math.pow(theta, 11.0 / 6.0));
  }

  /**
   * Finds the only root at and above the critical temperature with Newton steps that are kept inside a bracket.
   *
   * <p>
   * The pressure rises with density along the whole isotherm. Every evaluated point narrows the bracket: a pressure
   * that is too low moves the lower limit up, one that is too high moves the upper limit down. Close to the critical
   * point the isotherm is almost flat and a Newton step can jump far away; a step that leaves the bracket is replaced
   * by the midpoint.
   * </p>
   *
   * @param tau inverse reduced temperature (Tc / T), at most 1
   * @param pressure pressure in Pa
   * @param start approximate reduced density
   * @return reduced density, or NaN if the pressure is outside the density range of the search
   */
  private static double solveSingleRoot(double tau, double pressure, double start) {
    double pressureScale = R * TC / tau * RHOC;
    double low = 0.0;
    double high = MAXIMUM_DELTA;
    double delta = start < high ? start : 0.5 * high;
    for (int iteration = 0; iteration < MAXIMUM_DENSITY_ITERATIONS; iteration++) {
      Derivs d = new Derivs();
      alphar(delta, tau, d);
      double error = pressureScale * delta * (1.0 + delta * d.ar_d) - pressure;
      double slope = pressureScale * (1.0 + 2.0 * delta * d.ar_d + delta * delta * d.ar_dd);
      if (error < 0.0) {
        low = delta;
      } else {
        high = delta;
      }
      double next = delta - error / slope;
      if (!(slope > 0.0) || !(next > low && next < high)) {
        next = 0.5 * (low + high);
      }
      if (Math.abs(next - delta) <= DENSITY_TOLERANCE * delta) {
        // Bisection against the upper limit means that no density in the range gives this pressure.
        return next < MAXIMUM_DELTA * (1.0 - 1e-6) ? next : Double.NaN;
      }
      delta = next;
    }
    return Double.NaN;
  }

  /**
   * Compute thermodynamic properties for given temperature and pressure.
   *
   * @param temperature Kelvin
   * @param pressure Pascal
   * @param type phase type for which properties are calculated
   * @return array [rho, Z, h, s, cp, cv, u, g, w, phi, muJT], with muJT in K/Pa
   */
  public static double[] getProperties(double temperature, double pressure, PhaseType type) {
    double tau = TC / temperature;
    double delta = density(tau, pressure, type);
    double rho = delta * RHOC;

    Derivs d = new Derivs();
    alpha0(delta, tau, d);
    alphar(delta, tau, d);

    double Z = 1 + delta * d.ar_d;
    double at = d.a0_t + d.ar_t;
    double att = d.a0_tt + d.ar_tt;
    double h = R * temperature * (1 + tau * at + delta * d.ar_d);
    double s = R * (tau * at - (d.a0 + d.ar));
    double cv = R * (-tau * tau * att);
    double cp = cv + R * Math.pow(1 + delta * d.ar_d - delta * tau * d.ar_dt, 2)
        / (1 + 2 * delta * d.ar_d + delta * delta * d.ar_dd);
    double u = R * temperature * tau * at;
    double g = R * temperature * (d.a0 + d.ar + 1 + delta * d.ar_d);
    double dPdrho = R * temperature * (1 + 2 * delta * d.ar_d + delta * delta * d.ar_dd);
    double w2 = cp / cv * dPdrho / 0.0440098; // molar mass kg/mol
    double w = Math.sqrt(w2);
    double dPdT = R * rho * (1 + delta * d.ar_d - delta * tau * d.ar_dt);
    double muJT = 1.0 / cp * (temperature / (rho * rho) * (dPdT / dPdrho) - 1.0 / rho);
    double lnPhi = d.ar + delta * d.ar_d - Math.log(Z);
    double phi = Math.exp(lnPhi);

    return new double[] {rho, Z, h, s, cp, cv, u, g, w, phi, muJT};
  }

  /**
   * Evaluate analytic pressure derivatives at a known reference-EOS density. This reuses the Helmholtz derivatives
   * without repeating the density solve.
   *
   * @param temperature temperature in Kelvin
   * @param molarDensity molar density in mol/m3
   * @return array [dP/dT at fixed density in Pa/K, dP/drho at fixed temperature in Pa/(mol/m3)]
   */
  public static double[] getPressureDerivatives(double temperature, double molarDensity) {
    double tau = TC / temperature;
    double delta = molarDensity / RHOC;
    Derivs d = new Derivs();
    alphar(delta, tau, d);
    double dPdT = R * molarDensity * (1 + delta * d.ar_d - delta * tau * d.ar_dt);
    double dPdrho = R * temperature * (1 + 2 * delta * d.ar_d + delta * delta * d.ar_dd);
    return new double[] {dPdT, dPdrho};
  }

  /**
   * Calculate the saturation pressure for CO2 at a given temperature using the Span-Wagner ancillary equation. Valid
   * for temperatures from triple point (216.592 K) to critical point (304.1282 K).
   *
   * @param temperature Temperature in Kelvin
   * @return Saturation pressure in Pascal
   */
  public static double getSaturationPressure(double temperature) {
    // CO2 triple point: 216.592 K, 0.51795 MPa
    // CO2 critical point: 304.1282 K, 7.3773 MPa
    if (temperature < 216.592) {
      // Below triple point - solid region, return triple point pressure
      return 0.51795e6;
    }
    if (temperature >= TC) {
      // At or above critical point
      return PC;
    }

    // Span-Wagner saturation pressure correlation (Eq. 3.14 in the paper)
    // ln(P/Pc) = Tc/T * sum(a_i * theta^t_i)
    // where theta = 1 - T/Tc
    double theta = 1.0 - temperature / TC;

    // Coefficients from Span-Wagner paper Table 34
    double[] a = {-7.0602087, 1.9391218, -1.6463597, -3.2995634};
    double[] t = {1.0, 1.5, 2.0, 4.0};

    double sum = 0.0;
    for (int i = 0; i < a.length; i++) {
      sum += a[i] * Math.pow(theta, t[i]);
    }

    double lnPratio = (TC / temperature) * sum;
    return PC * Math.exp(lnPratio);
  }
}
