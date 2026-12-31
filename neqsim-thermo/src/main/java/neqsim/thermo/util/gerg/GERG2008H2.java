package neqsim.thermo.util.gerg;

import java.util.Arrays;
import org.netlib.util.doubleW;

/**
 * GERG with normal hydrogen and the four binaries of Beckmüller et al., J. Phys. Chem. Ref. Data 50, 013102 (2021),
 * doi:10.1063/5.0040533, Tables 1-3 (main paper).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class GERG2008H2 extends GERG2008 {
  private static final int H2 = 15;
  private static final int[] PARTNERS = {1, 2, 17, 3};
  // Leachman et al. (2009), normal hydrogen. Columns n, t, d, l, eta, beta, gamma, epsilon.
  private static final double[][] NORMAL = {{-6.93643, 0.6844, 1}, {0.01, 1, 4}, {2.1101, 0.989, 1},
      {4.52059, 0.489, 1}, {0.732564, 0.803, 2}, {-1.34086, 1.1444, 2}, {0.130985, 1.409, 3}, {-0.777414, 1.754, 1, 1},
      {0.351944, 1.311, 3, 1}, {-0.0211716, 4.187, 2, 0, 1.685, 0.171, 0.7164, 1.506},
      {0.0226312, 5.646, 1, 0, 0.489, 0.2245, 1.3444, 0.156}, {0.032187, 0.791, 3, 0, 0.103, 0.1304, 1.4517, 1.736},
      {-0.0231752, 7.249, 1, 0, 2.506, 0.2785, 0.7204, 0.67}, {0.0557346, 2.986, 1, 0, 1.607, 0.3967, 1.5445, 1.662}};
  private static final double[] IDEAL = {1.616, -0.4117, -0.792, 0.758, 1.217};
  private static final double[] THETA = {531, 751, 1989, 2484, 6859};

  // Table 3 in PARTNERS order. Three columns for powers, four for damped powers, eight for Gaussians.
  private static final double[][][] BINARY = {
      {{1.690, 0.269, 1}, {-1.240, 0.410, 2}, {4.630, 1.550, 1, 1}, {2.900, 2.120, 2, 1},
          {-3.620, 0.039, 1, 0, 0.2080, 0.640, 1.224, 1.59}, {5.613, 0.320, 2, 0, 0.0327, 0.369, 1.603, 0.13},
          {-1.040, 0.414, 3, 0, 0.0770, 0.359, 1.655, 1.70}, {-8.670, 0.774, 1, 0, 0.1540, 0.374, 2.270, 0.08}},
      {{-1.812, 0.924, 1, 1}, {-0.612, 0.411, 2, 1}, {-0.485, 2.846, 1, 2}, {0.157, 3.565, 2, 2},
          {2.762, 3.186, 1, 0, 1.83, 1.08, 1.37, 2.50}, {5.195, 0.748, 1, 0, 0.07, 0.31, 0.89, 1.45},
          {-3.751, 2.532, 1, 0, 1.82, 1.14, 1.55, 2.50}, {-5.506, 1.114, 1, 0, 0.17, 0.21, 0.21, 1.55}},
      {{-0.521, 2.250, 1}, {-0.387, 0.473, 2}, {-2.590, 0.585, 1, 0, 0.647, 0.751, 1.86, 1.380},
          {4.350, 0.091, 2, 0, 0.344, 0.660, 2.23, 0.773}},
      {{3.56, 1.40, 1}, {-0.97, 1.12, 2}, {-4.56, 1.87, 1, 0, 0.575, 0.510, 0.22, 0.52},
          {12.12, 0.25, 2, 0, 0.210, 0.826, 2.12, 0.15}, {-2.43, 1.53, 3, 0, 0.295, 0.410, 1.44, 0.23},
          {-3.17, 2.28, 1, 0, 0.135, 1, 1.70, 0.14}}};

  /** {@inheritDoc} */
  @Override
  void configureMixture() {
    Tc[H2] = 33.145;
    Dc[H2] = 15.508;
    kpol[H2] = 0;
    kexp[H2] = 0;
    // Replace the old methane departure. The four new functions are evaluated in AlpharGERG.
    mNumb[1][H2] = -1;
    setPair(1, H2, 1.033, 1.335, 1.001, 1.075);
    setPair(2, H2, 1.022, 1.250, 0.986, 0.783);
    // Table 2 gives CO first. Reverse both asymmetric coefficients for GERG index order.
    setPair(H2, 17, 1 / 1.078, 1.105, 1 / 1.037, 1.040);
    setPair(3, H2, 0.964, 2.014, 1.200, 0.825);
  }

  /**
   * Stores Table 2 parameters in GERG order.
   *
   * @param i lower index
   * @param j higher index
   * @param bt temperature asymmetry
   * @param gt temperature factor
   * @param bv volume asymmetry
   * @param gv volume factor
   */
  private void setPair(int i, int j, double bt, double gt, double bv, double gv) {
    btij[i][j] = bt;
    gtij[i][j] = gt;
    bvij[i][j] = bv;
    gvij[i][j] = gv;
    fij[i][j] = 1;
    fij[j][i] = 1;
  }

  /** {@inheritDoc} */
  @Override
  boolean hasDepartureFunction(int lower, int higher) {
    if (lower == H2 || higher == H2) {
      return fij[lower][higher] != 0;
    }
    return super.hasDepartureFunction(lower, higher);
  }

  /** {@inheritDoc} */
  @Override
  public void SetupGERG() {
    super.SetupGERG();
    // Retain log(x D) from the base ideal term. Supply the Leachman reference and temperature dependence below.
    Arrays.fill(th0i[H2], 0);
    Arrays.fill(n0i[H2], 0);
    n0i[H2][1] = -1.4579856475 - Math.log(Dc[H2]) + 1.5 * Math.log(Tc[H2]);
    n0i[H2][2] = 1.888076782 * Tc[H2];
    n0i[H2][3] = 1.5;
  }

  /** {@inheritDoc} */
  @Override
  void Alpha0GERG(double temperature, double density, double[] x, doubleW[] a0) {
    super.Alpha0GERG(temperature, density, x, a0);
    if (x[H2] > epsilon) {
      for (int i = 0; i < IDEAL.length; i++) {
        double u = THETA[i] / temperature;
        double e = Math.exp(-u);
        double denominator = -Math.expm1(-u);
        double weight = x[H2] * IDEAL[i];
        a0[0].val += weight * Math.log(denominator);
        a0[1].val += weight * u * e / denominator;
        a0[2].val -= weight * u * u * e / (denominator * denominator);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  void AlpharGERG(int itau, int idelta, double temperature, double density, double[] x, doubleW[][] ar) {
    super.AlpharGERG(itau, idelta, temperature, density, x, ar);
    if (x[H2] <= epsilon) {
      return;
    }
    // The base evaluation has cached the reducing point for this exact composition.
    double delta = density / Drold;
    double tau = Trold / temperature;
    double logTau = Math.log(tau);
    addTerms(NORMAL, x[H2], delta, tau, logTau, itau, ar);
    for (int i = 0; i < PARTNERS.length; i++) {
      double partner = x[PARTNERS[i]];
      if (partner > epsilon) {
        addTerms(BINARY[i], x[H2] * partner, delta, tau, logTau, itau, ar);
      }
    }
  }

  /**
   * Adds scaled derivatives using logarithmic derivatives of each separable term.
   *
   * @param terms coefficient rows
   * @param weight mole fraction or pair product
   * @param delta reduced density
   * @param tau inverse reduced temperature
   * @param logTau logarithm of tau
   * @param itau zero for pressure and slope only
   * @param ar scaled residual derivatives
   */
  private static void addTerms(double[][] terms, double weight, double delta, double tau, double logTau, int itau,
      doubleW[][] ar) {
    for (double[] term : terms) {
      double t = term[1];
      double d = term[2];
      double power = delta;
      for (int i = 1; i < d; i++) {
        power *= delta;
      }
      double exponent = t * logTau;
      // First, second and third log derivatives scaled by delta^k or tau^k.
      double d1 = d;
      double d2 = -d;
      double t1 = t;
      double t2 = -t;
      if (term.length == 4) {
        double l = term[3];
        double decay = l == 1 ? delta : delta * delta;
        exponent -= decay;
        d1 -= l * decay;
        d2 -= l * (l - 1) * decay;
      } else if (term.length == 8) {
        double dx = delta - term[7];
        double tx = tau - term[6];
        exponent -= term[4] * dx * dx + term[5] * tx * tx;
        d1 -= 2 * term[4] * delta * dx;
        d2 -= 2 * term[4] * delta * delta;
        t1 -= 2 * term[5] * tau * tx;
        t2 -= 2 * term[5] * tau * tau;
      }
      double value = weight * term[0] * power * Math.exp(exponent);
      double second = d1 * d1 + d2;
      ar[0][1].val += value * d1;
      ar[0][2].val += value * second;
      if (itau > 0) {
        ar[0][0].val += value;
        ar[1][0].val += value * t1;
        ar[2][0].val += value * (t1 * t1 + t2);
        ar[1][1].val += value * t1 * d1;
        ar[1][2].val += value * t1 * second;
        // All damping exponents are at most quadratic, leaving only d log(delta) at third order.
        ar[0][3].val += value * (d1 * (d1 * d1 + 3 * d2) + 2 * d);
      }
    }
  }
}
