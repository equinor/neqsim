package neqsim.thermo.util.referenceequations;

import org.netlib.util.doubleW;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;

/**
 * Utility class implementing the Ammonia2023 reference equation of state. The implementation evaluates Helmholtz energy
 * and its derivatives for a single ammonia component and derives a limited set of thermodynamic properties. The
 * equations are implemented in a compact form and only provide the properties required by {@code PhaseAmmoniaEos}.
 *
 * @author esol
 * @version 1.0
 */
public class Ammonia2023 {
  /** Thermodynamic phase whose state is evaluated by this reference equation. */
  private PhaseInterface phase;

  /** Universal gas constant [J/(mol*K)]. */
  private static final double R = 8.31446261815324;
  /** Molar mass of ammonia [kg/mol]. */
  private static final double MOLAR_MASS = 0.01703052;
  /** Critical temperature [K]. */
  private static final double T_CRIT = 405.56;
  /** Critical molar density [mol/m^3]. */
  private static final double RHO_CRIT = 13696.0;

  // --- Ideal part parameters -------------------------------------------------
  /** Constant coefficient for the ideal Helmholtz-energy expression. */
  private static final double A1 = -6.59406093943886;
  /** Logarithmic coefficient for the ideal Helmholtz-energy expression. */
  private static final double A2 = 5.601011519879;
  /** Constant ideal-gas heat-capacity contribution. */
  private static final double C0 = 3.0;
  /** Amplitudes of the ideal-gas temperature-dependent terms. */
  private static final double[] IDEAL_N = {2.224, 3.148, 0.9579};
  /** Exponents of the ideal-gas temperature-dependent terms. */
  private static final double[] IDEAL_T = {4.0585856593352405, 9.776605187888352, 17.829667620080876};

  // --- Residual part parameters ---------------------------------------------
  // coefficients for polynomial/exponential/gaussian terms
  /** Amplitudes of the polynomial, exponential, and Gaussian residual terms. */
  private static final double[] N = {0.006132232, 1.7395866, -2.2261792, -0.30127553, 0.08967023, -0.076387037,
      -0.84063963, -0.27026327, 6.212578, -5.7844357, 2.4817542, -2.3739168, 0.01493697, -3.7749264, 0.0006254348,
      -1.7359e-05, -0.13462033, 0.07749072839};
  /** Temperature exponents for the residual terms. */
  private static final double[] T = {1.0, 0.382, 1.0, 1.0, 0.677, 2.915, 3.51, 1.063, 0.655, 1.3, 3.1, 1.4395, 1.623,
      0.643, 1.13, 4.5, 1.0, 4.0};
  /** Density exponents for the residual terms. */
  private static final double[] D = {4, 1, 1, 2, 3, 3, 2, 3, 1, 1, 1, 2, 2, 1, 3, 3, 1, 1};
  // exponential terms c_i and g_i
  /** Density damping exponents for the exponential residual terms. */
  private static final double[] L = {2, 2, 1};
  /** Additional damping exponents for the exponential residual terms. */
  private static final double[] G = {1, 1, 1};
  // gaussian terms parameters
  /** Density locations for the Gaussian residual terms. */
  private static final double[] ETA = {0.42776, 0.6424, 0.8175, 0.7995, 0.91, 0.3574, 1.21, 4.14, 22.56, 22.68};
  /** Temperature locations for the Gaussian residual terms. */
  private static final double[] BETA = {1.708, 1.4865, 2.0915, 2.43, 0.488, 1.1, 0.85, 1.14, 945.64, 993.85};
  /** Density widths for the Gaussian residual terms. */
  private static final double[] GAMMA = {1.036, 1.2777, 1.083, 1.2906, 0.928, 0.934, 0.919, 1.852, 1.05897, 1.05277};
  /** Temperature widths for the Gaussian residual terms. */
  private static final double[] EPS = {-0.0726, -0.1274, 0.7527, 0.57, 2.2, -0.243, 2.96, 3.02, 0.9574, 0.9576};
  // Gao-B terms
  /** Amplitudes of the Gao-B residual terms. */
  private static final double[] GAOB_N = {-1.6909858, 0.93739074};
  /** Temperature exponents of the Gao-B residual terms. */
  private static final double[] GAOB_T = {4.3315, 4.015};
  /** Density exponents of the Gao-B residual terms. */
  private static final double[] GAOB_D = {1.0, 1.0};
  /** Density locations of the Gao-B residual terms. */
  private static final double[] GAOB_ETA = {-2.8452, -2.8342};
  /** Temperature locations of the Gao-B residual terms. */
  private static final double[] GAOB_BETA = {0.3696, 0.2962};
  /** Density widths of the Gao-B residual terms. */
  private static final double[] GAOB_GAMMA = {1.108, 1.313};
  /** Temperature widths of the Gao-B residual terms. */
  private static final double[] GAOB_EPS = {0.4478, 0.44689};
  /** Exponential density dampings of the Gao-B residual terms. */
  private static final double[] GAOB_B = {1.244, 0.6826};

  // Saturated-liquid density ancillary used only to select the dense EOS root.
  /** Amplitudes in the saturated-liquid density ancillary correlation. */
  private static final double[] SAT_LIQ_N = {2.447, 5.8341, -25.944, 53.383, -54.411, 22.771};
  /** Temperature exponents in the saturated-liquid density ancillary correlation. */
  private static final double[] SAT_LIQ_T = {0.384, 1.65, 2.2, 2.75, 3.35, 4.0};

  /** Collision diameter in nm, Monogenidou et al. (2018), Table 2. */
  private static final double SIGMA_NM = 0.2957;

  // state holder for density evaluation
  /** Molar density currently used by the reference-equation evaluation [mol/m^3]. */
  private double rhoMolar; // mol/m3

  /**
   * Constructor for Ammonia2023.
   */
  public Ammonia2023() {
  }

  /**
   * Constructor for Ammonia2023.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public Ammonia2023(PhaseInterface phase) {
    this.phase = phase;
  }

  /**
   * Setter for the field <code>phase</code>.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public void setPhase(PhaseInterface phase) {
    this.phase = phase;
  }

  /**
   * Return the critical temperature of the reference equation of state.
   *
   * @return critical temperature in Kelvin
   */
  public static double getCriticalTemperature() {
    return T_CRIT;
  }

  /**
   * Return the critical molar density of the reference equation of state.
   *
   * @return critical molar density in mol/m<sup>3</sup>
   */
  public static double getCriticalMolarDensity() {
    return RHO_CRIT;
  }

  /**
   * Solve for molar density given temperature (K) and pressure (Pa).
   *
   * <p>
   * The root on the branch requested by the phase type is bracketed on a mechanically stable part of the isotherm and
   * refined with a bracketed Newton iteration. Below the critical temperature the vapour root is searched upwards from
   * the ideal-gas limit and the liquid root from the saturated-liquid ancillary density. If the requested branch has no
   * root at the specified pressure, the root of the other branch is returned, so the result is always a physical
   * density that reproduces the pressure. At and above the critical temperature the isotherm has a single root.
   * </p>
   *
   * @param T temperature in Kelvin
   * @param p pressure in Pascal
   * @return molar density in mol/m<sup>3</sup>, or NaN if the temperature or pressure is not a positive finite number
   */
  private double solveDensity(double T, double p) {
    if (!(T > 0.0) || !(p > 0.0) || Double.isInfinite(T) || Double.isInfinite(p)) {
      return Double.NaN;
    }
    if (T >= T_CRIT) {
      return solveSupercriticalDensity(T, p);
    }
    boolean liquidGuess = phase != null && (phase.getType() == PhaseType.LIQUID || phase.getType() == PhaseType.OIL);
    double rho = liquidGuess ? solveLiquidDensity(T, p) : solveVapourDensity(T, p);
    if (Double.isNaN(rho)) {
      rho = liquidGuess ? solveVapourDensity(T, p) : solveLiquidDensity(T, p);
    }
    return rho;
  }

  /**
   * Solve the single density root of an isotherm at or above the critical temperature.
   *
   * @param T temperature in Kelvin, at or above the critical temperature
   * @param p pressure in Pascal
   * @return molar density in mol/m<sup>3</sup>, or NaN if no bracket was found
   */
  private double solveSupercriticalDensity(double T, double p) {
    double rhoLow = 0.0;
    double rhoHigh = p / (R * T);
    for (int i = 0; i < 200; i++) {
      if (pressureFromDensity(rhoHigh, T) >= p) {
        return refineDensity(T, p, rhoLow, rhoHigh);
      }
      rhoLow = rhoHigh;
      rhoHigh *= 1.25;
    }
    return Double.NaN;
  }

  /**
   * Solve the vapour-branch density root below the critical temperature.
   *
   * <p>
   * The search starts at zero density and moves up the vapour branch until the pressure is bracketed or the vapour
   * spinodal is reached. The search never passes the critical density.
   * </p>
   *
   * @param T temperature in Kelvin, below the critical temperature
   * @param p pressure in Pascal
   * @return molar density in mol/m<sup>3</sup>, or NaN if the pressure is above the vapour spinodal pressure
   */
  private double solveVapourDensity(double T, double p) {
    double rhoLow = 0.0;
    double rhoHigh = Math.min(p / (R * T), 0.05 * RHO_CRIT);
    while (rhoLow < RHO_CRIT) {
      rhoHigh = Math.min(rhoHigh, RHO_CRIT);
      double[] state = pressureAndDerivative(rhoHigh, T);
      if (state[1] <= 0.0) {
        // Passed the vapour spinodal: the last candidate is the pressure maximum.
        rhoHigh = findSpinodalDensity(T, rhoLow, rhoHigh);
        return pressureFromDensity(rhoHigh, T) >= p ? refineDensity(T, p, rhoLow, rhoHigh) : Double.NaN;
      }
      if (state[0] >= p) {
        return refineDensity(T, p, rhoLow, rhoHigh);
      }
      rhoLow = rhoHigh;
      rhoHigh *= 1.1;
    }
    return Double.NaN;
  }

  /**
   * Solve the liquid-branch density root below the critical temperature.
   *
   * <p>
   * The search starts at the saturated-liquid ancillary density. It moves to higher density for compressed liquid and
   * to lower density, at most down to the liquid spinodal, for metastable liquid.
   * </p>
   *
   * @param T temperature in Kelvin, below the critical temperature
   * @param p pressure in Pascal
   * @return molar density in mol/m<sup>3</sup>, or NaN if the pressure is below the liquid spinodal pressure
   */
  private double solveLiquidDensity(double T, double p) {
    double rho = Math.max(saturatedLiquidDensityGuess(T), RHO_CRIT);
    // Near the critical point the ancillary guess can fall inside the unstable region.
    double[] state = pressureAndDerivative(rho, T);
    for (int i = 0; i < 200 && state[1] <= 0.0; i++) {
      rho *= 1.01;
      state = pressureAndDerivative(rho, T);
    }
    if (state[0] < p) {
      double rhoLow = rho;
      double rhoHigh = rho * 1.02;
      for (int i = 0; i < 400; i++) {
        if (pressureFromDensity(rhoHigh, T) >= p) {
          return refineDensity(T, p, rhoLow, rhoHigh);
        }
        rhoLow = rhoHigh;
        rhoHigh *= 1.02;
      }
      return Double.NaN;
    }
    double rhoHigh = rho;
    double rhoLow = rho * 0.99;
    while (rhoLow > 0.5 * RHO_CRIT) {
      state = pressureAndDerivative(rhoLow, T);
      if (state[1] <= 0.0) {
        // Passed the liquid spinodal: the last candidate is the pressure minimum.
        rhoLow = findSpinodalDensity(T, rhoLow, rhoHigh);
        return pressureFromDensity(rhoLow, T) <= p ? refineDensity(T, p, rhoLow, rhoHigh) : Double.NaN;
      }
      if (state[0] <= p) {
        return refineDensity(T, p, rhoLow, rhoHigh);
      }
      rhoHigh = rhoLow;
      rhoLow *= 0.99;
    }
    return Double.NaN;
  }

  /**
   * Locate a spinodal density, where the isothermal density derivative of pressure changes sign, by bisection.
   *
   * @param T temperature in Kelvin
   * @param rhoA molar density in mol/m<sup>3</sup> at one end of the interval
   * @param rhoB molar density in mol/m<sup>3</sup> at the other end of the interval; the derivative has opposite sign
   * at the two ends
   * @return molar density in mol/m<sup>3</sup> on the stable side of the spinodal, within the interval
   */
  private double findSpinodalDensity(double T, double rhoA, double rhoB) {
    boolean stableAtA = pressureDerivativeDensity(rhoA, T) > 0.0;
    double stable = stableAtA ? rhoA : rhoB;
    double unstable = stableAtA ? rhoB : rhoA;
    for (int i = 0; i < 60; i++) {
      double mid = 0.5 * (stable + unstable);
      if (pressureDerivativeDensity(mid, T) > 0.0) {
        stable = mid;
      } else {
        unstable = mid;
      }
    }
    return stable;
  }

  /**
   * Refine a bracketed density root with Newton steps that fall back to bisection when a step leaves the bracket.
   *
   * @param T temperature in Kelvin
   * @param p pressure in Pascal
   * @param rhoLow molar density in mol/m<sup>3</sup> where the pressure is at or below the specification
   * @param rhoHigh molar density in mol/m<sup>3</sup> where the pressure is at or above the specification
   * @return molar density in mol/m<sup>3</sup> that reproduces the specified pressure
   */
  private double refineDensity(double T, double p, double rhoLow, double rhoHigh) {
    double low = rhoLow;
    double high = rhoHigh;
    double rho = 0.5 * (low + high);
    for (int i = 0; i < 200; i++) {
      double[] state = pressureAndDerivative(rho, T);
      double diff = state[0] - p;
      if (diff > 0.0) {
        high = rho;
      } else {
        low = rho;
      }
      double dpdrho = state[1];
      double next = dpdrho > 0.0 ? rho - diff / dpdrho : Double.NaN;
      if (!(next > low && next < high)) {
        next = 0.5 * (low + high);
      }
      if (Math.abs(next - rho) <= 1.0e-13 * rho || high - low <= 1.0e-13 * high) {
        return next;
      }
      rho = next;
    }
    return rho;
  }

  /**
   * Evaluate pressure and its isothermal density derivative from one evaluation of the residual Helmholtz energy.
   *
   * @param rho molar density in mol/m<sup>3</sup>
   * @param T temperature in Kelvin
   * @return pressure in Pa and dP/drho in Pa m<sup>3</sup>/mol
   */
  private static double[] pressureAndDerivative(double rho, double T) {
    double delta = rho / RHO_CRIT;
    ResidualDerivs res = residual(delta, T_CRIT / T);
    return new double[] {rho * R * T * (1.0 + delta * res.dalpha_dDelta),
        R * T * (1.0 + 2.0 * delta * res.dalpha_dDelta + delta * delta * res.d2alpha_dDelta2)};
  }

  /**
   * Estimate the saturated-liquid molar density from the ancillary equation.
   *
   * @param temperature temperature in Kelvin
   * @return saturated-liquid molar density in mol/m<sup>3</sup>; the critical density at or above the critical
   * temperature
   */
  private static double saturatedLiquidDensityGuess(double temperature) {
    if (temperature >= T_CRIT) {
      return RHO_CRIT;
    }

    double theta = 1.0 - temperature / T_CRIT;
    double reducedDensity = 1.0;
    for (int i = 0; i < SAT_LIQ_N.length; i++) {
      reducedDensity += SAT_LIQ_N[i] * Math.pow(theta, SAT_LIQ_T[i]);
    }
    return RHO_CRIT * reducedDensity;
  }

  /**
   * Evaluate pressure at a specified density without solving a pressure-specified state.
   *
   * @param rho molar density in mol/m3
   * @param T temperature in K
   * @return pressure in Pa
   */
  public double pressureFromDensity(double rho, double T) {
    double delta = rho / RHO_CRIT;
    double tau = T_CRIT / T;
    ResidualDerivs res = residual(delta, tau);
    return rho * R * T * (1.0 + delta * res.dalpha_dDelta);
  }

  /**
   * Evaluate the isothermal density derivative of pressure.
   *
   * @param rho molar density in mol/m3
   * @param temperature temperature in K
   * @return dP/drho in Pa m3/mol
   */
  public double pressureDerivativeDensity(double rho, double temperature) {
    double delta = rho / RHO_CRIT;
    ResidualDerivs res = residual(delta, T_CRIT / temperature);
    return R * temperature * (1.0 + 2.0 * delta * res.dalpha_dDelta + delta * delta * res.d2alpha_dDelta2);
  }

  /**
   * Return molar density for the current phase, using the reference EOS root.
   *
   * @return molar density in mol/m3
   */
  public double getMolarDensity() {
    return solveDensity(phase.getTemperature(), phase.getPressure() * 1e5);
  }

  /**
   * Return density in kg/m3.
   *
   * @return a double
   */
  public double getDensity() {
    double pPa = phase.getPressure() * 1e5;
    double T = phase.getTemperature();
    rhoMolar = solveDensity(T, pPa);
    return rhoMolar * MOLAR_MASS;
  }

  /**
   * Return reduced ideal Helmholtz energy and derivatives.
   *
   * @return an array of {@link org.netlib.util.doubleW} objects
   */
  public doubleW[] getAlpha0() {
    double pPa = phase.getPressure() * 1e5;
    double T = phase.getTemperature();
    rhoMolar = solveDensity(T, pPa);
    double delta = rhoMolar / RHO_CRIT;
    double tau = T_CRIT / T;
    IdealDerivs id = ideal(delta, tau);
    doubleW[] a0 = new doubleW[4];
    a0[0] = new doubleW(id.alpha0);
    a0[1] = new doubleW(tau * id.dalpha_dTau);
    a0[2] = new doubleW(tau * tau * id.d2alpha_dTau2);
    a0[3] = new doubleW(0.0);
    return a0;
  }

  /**
   * Return reduced residual Helmholtz energy and derivatives.
   *
   * @return an array of {@link org.netlib.util.doubleW} objects
   */
  public doubleW[][] getAlphaRes() {
    double pPa = phase.getPressure() * 1e5;
    double T = phase.getTemperature();
    rhoMolar = solveDensity(T, pPa);
    double delta = rhoMolar / RHO_CRIT;
    double tau = T_CRIT / T;
    ResidualDerivs r = residual(delta, tau);
    doubleW[][] ar = new doubleW[4][4];
    for (int i = 0; i < 4; i++) {
      for (int j = 0; j < 4; j++) {
        ar[i][j] = new doubleW(0.0);
      }
    }
    ar[0][0].val = r.alpha;
    ar[0][1].val = delta * r.dalpha_dDelta;
    ar[0][2].val = delta * delta * r.d2alpha_dDelta2;
    ar[1][0].val = tau * r.dalpha_dTau;
    ar[1][1].val = tau * delta * r.d2alpha_dDelta_dTau;
    ar[2][0].val = tau * tau * r.d2alpha_dTau2;
    return ar;
  }

  /**
   * Container for residual Helmholtz derivatives.
   *
   * @author NeqSim Team
   * @version 1.0
   */
  private static class ResidualDerivs {
    /** Residual dimensionless Helmholtz energy. */
    double alpha;
    /** First derivative of residual energy with respect to reduced density. */
    double dalpha_dDelta;
    /** Second derivative of residual energy with respect to reduced density. */
    double d2alpha_dDelta2;
    /** First derivative of residual energy with respect to inverse reduced temperature. */
    double dalpha_dTau;
    /** Second derivative of residual energy with respect to inverse reduced temperature. */
    double d2alpha_dTau2;
    /** Mixed second derivative of residual energy with respect to reduced density and inverse temperature. */
    double d2alpha_dDelta_dTau;

    /**
     * Creates an empty derivative container.
     */
    private ResidualDerivs() {
    }
  }

  /**
   * Compute residual Helmholtz energy and derivatives.
   *
   * @param delta reduced density (rho / rhoCrit)
   * @param tau inverse reduced temperature (Tcrit / T)
   * @return container with residual Helmholtz energy derivatives
   */
  private static ResidualDerivs residual(double delta, double tau) {
    ResidualDerivs r = new ResidualDerivs();

    // polynomial terms (1..5)
    for (int i = 0; i < 5; i++) {
      double delPow = Math.pow(delta, D[i]);
      double tauPow = Math.pow(tau, T[i]);
      double term = N[i] * delPow * tauPow;
      r.alpha += term;
      r.dalpha_dDelta += term * D[i] / delta;
      r.d2alpha_dDelta2 += term * D[i] * (D[i] - 1.0) / (delta * delta);
      r.dalpha_dTau += term * T[i] / tau;
      r.d2alpha_dTau2 += term * T[i] * (T[i] - 1.0) / (tau * tau);
      r.d2alpha_dDelta_dTau += term * D[i] * T[i] / (delta * tau);
    }

    // exponential terms (6..8)
    for (int i = 5; i < 8; i++) {
      int li = i - 5;
      double delPow = Math.pow(delta, D[i]);
      double tauPow = Math.pow(tau, T[i]);
      double expTerm = Math.exp(-G[li] * Math.pow(delta, L[li]));
      double term = N[i] * delPow * tauPow * expTerm;
      double B = D[i] / delta - G[li] * L[li] * Math.pow(delta, L[li] - 1.0);
      r.alpha += term;
      r.dalpha_dDelta += term * B;
      r.d2alpha_dDelta2 += term
          * (B * B - D[i] / (delta * delta) - G[li] * L[li] * (L[li] - 1.0) * Math.pow(delta, L[li] - 2.0));
      r.dalpha_dTau += term * T[i] / tau;
      r.d2alpha_dTau2 += term * T[i] * (T[i] - 1.0) / (tau * tau);
      r.d2alpha_dDelta_dTau += term * B * T[i] / tau;
    }

    // gaussian terms (9..18)
    for (int i = 8; i < 18; i++) {
      int gi = i - 8;
      double delPow = Math.pow(delta, D[i]);
      double tauPow = Math.pow(tau, T[i]);
      double a = delta - EPS[gi];
      double b = tau - GAMMA[gi];
      double expo = Math.exp(-ETA[gi] * a * a - BETA[gi] * b * b);
      double term = N[i] * delPow * tauPow * expo;
      double Bdelta = D[i] / delta - 2.0 * ETA[gi] * a;
      double Btau = T[i] / tau - 2.0 * BETA[gi] * b;
      r.alpha += term;
      r.dalpha_dDelta += term * Bdelta;
      r.d2alpha_dDelta2 += term * (Bdelta * Bdelta - D[i] / (delta * delta) - 2.0 * ETA[gi]);
      r.dalpha_dTau += term * Btau;
      r.d2alpha_dTau2 += term * (Btau * Btau - T[i] / (tau * tau) - 2.0 * BETA[gi]);
      r.d2alpha_dDelta_dTau += term * Bdelta * Btau;
    }

    // Gao-B terms (19..20) indexes -> arrays length 2
    for (int i = 0; i < GAOB_N.length; i++) {
      double delPow = Math.pow(delta, GAOB_D[i]);
      double tauPow = Math.pow(tau, GAOB_T[i]);
      double a = delta - GAOB_EPS[i];
      double Y = GAOB_BETA[i] * Math.pow(tau - GAOB_GAMMA[i], 2.0) + GAOB_B[i];
      double expo = Math.exp(GAOB_ETA[i] * a * a + 1.0 / Y);
      double term = GAOB_N[i] * delPow * tauPow * expo;
      double Bdelta = GAOB_D[i] / delta + 2.0 * GAOB_ETA[i] * a;
      double Bt = GAOB_T[i] / tau - (2.0 * GAOB_BETA[i] * (tau - GAOB_GAMMA[i])) / (Y * Y);
      r.alpha += term;
      r.dalpha_dDelta += term * Bdelta;
      r.d2alpha_dDelta2 += term * (Bdelta * Bdelta - GAOB_D[i] / (delta * delta) + 2.0 * GAOB_ETA[i]);
      r.dalpha_dTau += term * Bt;
      double tauOffset = tau - GAOB_GAMMA[i];
      r.d2alpha_dTau2 += term * (Bt * Bt - GAOB_T[i] / (tau * tau) - 2.0 * GAOB_BETA[i] / (Y * Y)
          + 8.0 * GAOB_BETA[i] * GAOB_BETA[i] * tauOffset * tauOffset / (Y * Y * Y));
      r.d2alpha_dDelta_dTau += term * Bdelta * Bt;
    }

    return r;
  }

  /**
   * Container for ideal Helmholtz derivatives.
   *
   * @author NeqSim Team
   * @version 1.0
   */
  private static class IdealDerivs {
    /** Ideal dimensionless Helmholtz energy. */
    double alpha0;
    /** First derivative of ideal energy with respect to inverse reduced temperature. */
    double dalpha_dTau;
    /** Second derivative of ideal energy with respect to inverse reduced temperature. */
    double d2alpha_dTau2;

    /**
     * Creates an empty derivative container.
     */
    private IdealDerivs() {
    }
  }

  /**
   * Compute ideal-gas Helmholtz energy and derivatives.
   *
   * @param delta reduced density (rho / rhoCrit)
   * @param tau inverse reduced temperature (Tcrit / T)
   * @return container with ideal Helmholtz derivatives
   */
  private static IdealDerivs ideal(double delta, double tau) {
    IdealDerivs id = new IdealDerivs();
    id.alpha0 = Math.log(delta) + A1 + A2 * tau + C0 * Math.log(tau);
    id.dalpha_dTau = A2 + C0 / tau;
    id.d2alpha_dTau2 = -C0 / (tau * tau);
    for (int i = 0; i < IDEAL_N.length; i++) {
      double expT = Math.exp(-IDEAL_T[i] * tau);
      double denom = 1.0 - expT;
      id.alpha0 += IDEAL_N[i] * Math.log(denom);
      id.dalpha_dTau += IDEAL_N[i] * IDEAL_T[i] * expT / denom;
      id.d2alpha_dTau2 -= IDEAL_N[i] * IDEAL_T[i] * IDEAL_T[i] * expT / (denom * denom);
    }
    return id;
  }

  /**
   * Evaluate thermodynamic properties and return an array following the same layout as the GERG2008 utility class.
   *
   * @return an array of double objects
   */
  public double[] properties() {
    double T = phase.getTemperature();
    double pPa = phase.getPressure() * 1e5;
    rhoMolar = solveDensity(T, pPa);
    double delta = rhoMolar / RHO_CRIT;
    double tau = T_CRIT / T;

    ResidualDerivs r = residual(delta, tau);
    IdealDerivs id = ideal(delta, tau);

    double cv = -R * tau * tau * (id.d2alpha_dTau2 + r.d2alpha_dTau2);
    double numer = 1.0 + delta * r.dalpha_dDelta - delta * tau * r.d2alpha_dDelta_dTau;
    double denom = 1.0 + 2.0 * delta * r.dalpha_dDelta + delta * delta * r.d2alpha_dDelta2;
    double cp = cv + R * numer * numer / denom;

    double u = R * T * tau * (id.dalpha_dTau + r.dalpha_dTau);
    double h = R * T * (1.0 + tau * (id.dalpha_dTau + r.dalpha_dTau) + delta * r.dalpha_dDelta);
    double s = R * (tau * (id.dalpha_dTau + r.dalpha_dTau) - (id.alpha0 + r.alpha));
    // For a Helmholtz EOS, g/(RT) = 1 + alpha0 + alphar + delta * alphar_delta.
    // The temperature derivatives cancel between h and T*s.
    double g = R * T * (1.0 + id.alpha0 + r.alpha + delta * r.dalpha_dDelta);

    double dpdrho = R * T * (1.0 + 2.0 * delta * r.dalpha_dDelta + delta * delta * r.d2alpha_dDelta2);
    double dpdT = rhoMolar * R * (1.0 + delta * r.dalpha_dDelta - delta * tau * r.d2alpha_dDelta_dTau);
    double kappa = 1.0 / (rhoMolar * dpdrho);
    double dv_dT_p = (dpdT / dpdrho) / (rhoMolar * rhoMolar);
    double muJT = (T * dv_dT_p - 1.0 / rhoMolar) / cp;

    double sound = Math.sqrt(Math.max(0.0, R * T / MOLAR_MASS * (1.0 + 2.0 * delta * r.dalpha_dDelta
        + delta * delta * r.d2alpha_dDelta2 - numer * numer / (tau * tau * (id.d2alpha_dTau2 + r.d2alpha_dTau2)))));

    double pCalc = rhoMolar * R * T * (1.0 + delta * r.dalpha_dDelta);
    double Z = pCalc / (rhoMolar * R * T);

    double[] res = new double[15];
    res[0] = pCalc / 1000.0; // kPa
    res[1] = Z;
    res[6] = u;
    res[7] = h;
    res[8] = s;
    res[9] = cv;
    res[10] = cp;
    res[11] = sound;
    res[12] = g;
    res[13] = muJT * 1000.0; // K/kPa
    res[14] = kappa;
    return res;
  }

  /**
   * Dynamic viscosity from Monogenidou, Assael and Huber, J. Phys. Chem. Ref. Data 47, 023102 (2018),
   * doi:10.1063/1.5036724, Eqs. (1)–(8) and Tables 2–3. The published range is the triple point to 725 K and pressures
   * up to 50 MPa. Values beyond it are extrapolations.
   *
   * @return dynamic viscosity in Pa·s
   */
  public double getViscosity() {
    return viscosity(phase.getTemperature(), getMolarDensity());
  }

  /**
   * Evaluate gas, initial-density and residual contributions in microPa·s at a specified state.
   *
   * @param temperature absolute temperature in K
   * @param molarDensity density in mol/m³
   * @return dynamic viscosity in Pa·s
   */
  static double viscosity(double temperature, double molarDensity) {
    // Eqs. (2)–(4). The kinetic prefactor includes the square root of molar mass in g/mol.
    double reducedTemperature = temperature / 386.0;
    double logT = Math.log(reducedTemperature);
    double logCrossSection = 0.39175 + logT * (-0.59918 + logT * (-0.00022 + logT * (0.19871 - 0.06942 * logT)));
    double dilute = 0.0881362 * Math.sqrt(temperature) / (SIGMA_NM * SIGMA_NM * Math.exp(logCrossSection));

    // Rainwater–Friend second viscosity virial coefficient, Eqs. (5)–(7).
    // With sigma in nm, N_A sigma^3 = 0.015570573 L/mol. Convert mol/m³ to mol/L once.
    double q = 1.0 / Math.sqrt(Math.sqrt(reducedTemperature));
    double q2 = q * q;
    double q4 = q2 * q2;
    double q10 = q4 * q4 * q2;
    double virial = -19.572881
        + q * (219.73999 + q * (-1015.3226 + q * (2471.0125 + q * (-3375.1717 + q * (2491.6597 - 787.26086 * q)))))
        + 14.085455 * q10 - 0.34664158 * q10 * q10 * q2;
    double initialDensity = dilute * virial * 0.015570573 * molarDensity / 1000.0;

    // Eq. (8) uses T/Tc, the reciprocal of the Helmholtz temperature variable.
    double tr = temperature / T_CRIT;
    double delta = molarDensity / RHO_CRIT;
    double delta2 = delta * delta;
    double delta4 = delta2 * delta2;
    double residual = Math.cbrt(delta2) * Math.sqrt(tr) * (0.0393308 + 16.724735 * delta + 1.1975934 * delta4
        + 0.0016995 * delta4 * delta4 / (tr * tr * tr * tr) - 4.2399794 * tr * delta2);
    return 1.0e-6 * (dilute + initialDensity + residual);
  }

  /**
   * Thermal conductivity of ammonia in W/(m·K).
   *
   * <p>
   * Implementation of the dilute-gas and residual polynomial terms defined for ammonia in CoolProp's transport property
   * database. The critical enhancement is neglected as it is insignificant away from the critical region.
   * </p>
   *
   * @return thermal conductivity in W/(m·K)
   */
  public double getThermalConductivity() {
    double T = phase.getTemperature();
    double rho = getDensity(); // kg/m3

    // Dilute-gas contribution: ratio of polynomials in temperature
    double[] A = {0.03589, -0.000175, 4.551e-7, 1.685e-10, -4.828e-13};
    double num = 0.0;
    for (int i = 0; i < A.length; i++) {
      num += A[i] * Math.pow(T, i);
    }
    double lambda0 = num; // denominator is 1.0

    // Residual part: polynomial in reduced density
    double[] Br = {0.03808645, 0.06647986, -0.0300295, 0.00998779};
    int[] d = {1, 2, 3, 4};
    double rhoRed = rho / 235.0; // kg/m3 reducing value
    double lambdaR = 0.0;
    for (int i = 0; i < Br.length; i++) {
      lambdaR += Br[i] * Math.pow(rhoRed, d[i]);
    }

    return lambda0 + lambdaR;
  }
}
