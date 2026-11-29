package neqsim.thermo.util.accelerator;

/**
 * Allocation-free numerical kernels for batches of two-parameter cubic equation-of-state calculations.
 *
 * <p>
 * The methods evaluate the same operations that dominate the CPU time of a NeqSim process simulation (the classic
 * mixing-rule double sums, the cubic volume root and the fugacity coefficients), but for one point of a batch stored in
 * flat primitive arrays. Each method only reads and writes the array slice that belongs to its own point index, so the
 * points of a batch can be evaluated in any order or concurrently.
 * </p>
 *
 * <p>
 * The code is deliberately restricted to primitive arrays, static methods, plain loops and {@link java.lang.Math}
 * calls, so that a batch runs without object allocation and the points can be spread over threads. Do not add object
 * allocation, logging, exceptions or recursion here.
 * </p>
 *
 * <p>
 * Parameter array layout for a mixture with {@code n} components (length {@code PAR_BLOCKS * n + 2}): critical
 * temperature [K], critical pressure [bara], acentric factor, attractive parameter at the critical point, co-volume and
 * the alpha-function slope {@code m}, each as a block of {@code n} values, followed by the two EOS constants
 * {@code delta1} and {@code delta2}. The work array needs {@code WORK_BLOCKS * n} values per point.
 * </p>
 *
 * <p>
 * The property kernels additionally use a caloric parameter array of {@code CAL_BLOCKS * n} values: the five
 * coefficients of the ideal-gas heat capacity polynomial, the integration constant of the ideal-gas enthalpy, the molar
 * mass and the two volume-translation parameters, each as a block of {@code n} values. They write
 * {@code PROP_PER_PHASE} values for the liquid and then for the vapour phase of every point.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class CubicEosKernels {
  /** Gas constant used by the NeqSim cubic equations of state [J/(mol K)]. */
  public static final double R = 8.3144621;

  /** Number of per-component parameter blocks in the parameter array. */
  public static final int PAR_BLOCKS = 6;

  /** Number of work-array blocks of {@code n} values needed per batch point. */
  public static final int WORK_BLOCKS = 5;

  /** Parameter block index of the critical temperature [K]. */
  public static final int PAR_TC = 0;

  /** Parameter block index of the critical pressure [bara]. */
  public static final int PAR_PC = 1;

  /** Parameter block index of the acentric factor. */
  public static final int PAR_OMEGA = 2;

  /** Parameter block index of the attractive parameter at the critical point. */
  public static final int PAR_AC = 3;

  /** Parameter block index of the co-volume. */
  public static final int PAR_B = 4;

  /** Parameter block index of the alpha-function slope. */
  public static final int PAR_M = 5;

  /** Number of per-component blocks in the caloric parameter array. */
  public static final int CAL_BLOCKS = 9;

  /** Caloric block index of the constant term of the ideal-gas heat capacity polynomial [J/(mol K)]. */
  public static final int CAL_CPA = 0;

  /** Caloric block index of the linear ideal-gas heat capacity coefficient. */
  public static final int CAL_CPB = 1;

  /** Caloric block index of the quadratic ideal-gas heat capacity coefficient. */
  public static final int CAL_CPC = 2;

  /** Caloric block index of the cubic ideal-gas heat capacity coefficient. */
  public static final int CAL_CPD = 3;

  /** Caloric block index of the quartic ideal-gas heat capacity coefficient. */
  public static final int CAL_CPE = 4;

  /** Caloric block index of the integration constant of the ideal-gas enthalpy [J/mol]. */
  public static final int CAL_HREF = 5;

  /** Caloric block index of the molar mass [kg/mol]. */
  public static final int CAL_MOLAR_MASS = 6;

  /** Caloric block index of the volume translation at 288.15 K, in the molar-volume unit of the EOS. */
  public static final int CAL_VOLUME_SHIFT = 7;

  /** Caloric block index of the temperature slope of the volume translation. */
  public static final int CAL_VOLUME_SHIFT_T = 8;

  /** Number of property values stored per phase. */
  public static final int PROP_PER_PHASE = 6;

  /** Property index of the mass density with volume translation [kg/m3]. */
  public static final int PROP_DENSITY = 0;

  /** Property index of the specific enthalpy [J/kg]. */
  public static final int PROP_ENTHALPY = 1;

  /** Property index of the speed of sound [m/s]. */
  public static final int PROP_SOUND_SPEED = 2;

  /** Property index of the molar mass [kg/mol]. */
  public static final int PROP_MOLAR_MASS = 3;

  /** Property index of the isobaric heat capacity [J/(kg K)]. */
  public static final int PROP_CP = 4;

  /** Property index of the isochoric heat capacity [J/(kg K)]. */
  public static final int PROP_CV = 5;

  /** Root selector: smallest physical compressibility factor (liquid-like). */
  public static final int ROOT_LIQUID = 0;

  /** Root selector: largest compressibility factor (vapour-like). */
  public static final int ROOT_VAPOUR = 1;

  /** Root selector: the root with the lowest Gibbs energy. */
  public static final int ROOT_STABLE = 2;

  /** Status: the feed is stable as a single phase. */
  public static final int STATUS_SINGLE_PHASE = 0;

  /** Status: a converged vapour-liquid split was found. */
  public static final int STATUS_TWO_PHASE = 1;

  /** Status: the iteration limit was reached; the point should be recalculated rigorously. */
  public static final int STATUS_NOT_CONVERGED = 2;

  /** Status: temperature, pressure or composition was not a usable positive finite number. */
  public static final int STATUS_INVALID_INPUT = 3;

  /** Mole fractions below this value are treated as absent. */
  private static final double TINY = 1.0e-100;

  /** Maximum number of successive-substitution iterations of one stability trial. */
  private static final int STABILITY_ITERATIONS = 200;

  /** Convergence limit on the squared logarithmic update of trial compositions and K-values. */
  private static final double TOLERANCE = 1.0e-20;

  /** Squared logarithmic distance below which a trial phase or split equals the feed. */
  private static final double TRIVIAL = 1.0e-8;

  /** Tangent-plane distance below which the feed is reported unstable. */
  private static final double UNSTABLE = -1.0e-10;

  /** Largest dominant-eigenvalue estimate for which a successive-substitution step is extrapolated. */
  private static final double ACCELERATION_LIMIT = 0.98;

  /** Volume to co-volume ratio above which a single phase is reported as vapour, as in {@code PhaseEos}. */
  private static final double GAS_VOLUME_RATIO = 1.75;

  /**
   * Hidden constructor of the static kernel collection.
   */
  private CubicEosKernels() {
  }

  /**
   * Real cube root that also accepts negative arguments.
   *
   * @param value the value to take the cube root of
   * @return the real cube root
   */
  static double cubeRoot(double value) {
    double root = Math.pow(Math.abs(value), 1.0 / 3.0);
    if (value < 0.0) {
      root = -root;
    }
    return root;
  }

  /**
   * Improve a root of the cubic compressibility polynomial with Newton steps.
   *
   * @param z the starting compressibility factor
   * @param c2 the quadratic coefficient
   * @param c1 the linear coefficient
   * @param c0 the constant coefficient
   * @return the polished root
   */
  static double polishRoot(double z, double c2, double c1, double c0) {
    double root = z;
    for (int iter = 0; iter < 3; iter++) {
      double f = ((root + c2) * root + c1) * root + c0;
      double df = (3.0 * root + 2.0 * c2) * root + c1;
      if (Math.abs(df) > 1.0e-14) {
        root = root - f / df;
      }
    }
    return root;
  }

  /**
   * Reduced residual Gibbs energy of a root, up to terms that are equal for all roots of the same mixture.
   *
   * @param z the compressibility factor
   * @param a the dimensionless attractive parameter
   * @param b the dimensionless co-volume
   * @param d1 the first EOS constant
   * @param d2 the second EOS constant
   * @return the reduced Gibbs energy measure
   */
  static double rootGibbs(double z, double a, double b, double d1, double d2) {
    return z - Math.log(z - b) - a / (b * (d1 - d2)) * Math.log((z + d1 * b) / (z + d2 * b));
  }

  /**
   * Solve the cubic equation of state for the compressibility factor.
   *
   * @param a the dimensionless attractive parameter {@code a P / (R T)^2}
   * @param b the dimensionless co-volume {@code b P / (R T)}
   * @param d1 the first EOS constant (1 for SRK, 1 + sqrt(2) for PR)
   * @param d2 the second EOS constant (0 for SRK, 1 - sqrt(2) for PR)
   * @param root one of {@link #ROOT_LIQUID}, {@link #ROOT_VAPOUR} and {@link #ROOT_STABLE}
   * @return the selected compressibility factor
   */
  public static double compressibility(double a, double b, double d1, double d2, int root) {
    double c2 = (d1 + d2 - 1.0) * b - 1.0;
    double c1 = a + d1 * d2 * b * b - (d1 + d2) * b * (b + 1.0);
    double c0 = -(a * b + d1 * d2 * b * b * (b + 1.0));
    double pp = c1 - c2 * c2 / 3.0;
    double qq = 2.0 * c2 * c2 * c2 / 27.0 - c2 * c1 / 3.0 + c0;
    double disc = qq * qq / 4.0 + pp * pp * pp / 27.0;
    double zmax;
    double zmin;
    if (disc > 0.0 || pp >= 0.0) {
      double sq = Math.sqrt(Math.max(disc, 0.0));
      zmax = cubeRoot(-0.5 * qq + sq) + cubeRoot(-0.5 * qq - sq) - c2 / 3.0;
      zmax = polishRoot(zmax, c2, c1, c0);
      zmin = zmax;
    } else {
      double mm = 2.0 * Math.sqrt(-pp / 3.0);
      double arg = Math.max(-1.0, Math.min(1.0, 3.0 * qq / (pp * mm)));
      double theta = Math.acos(arg) / 3.0;
      zmax = polishRoot(mm * Math.cos(theta) - c2 / 3.0, c2, c1, c0);
      zmin = polishRoot(mm * Math.cos(theta + 2.0 * Math.PI / 3.0) - c2 / 3.0, c2, c1, c0);
      if (zmin <= b) {
        zmin = zmax;
      }
    }
    double z = zmax;
    if (root == ROOT_LIQUID) {
      z = zmin;
    } else if (root == ROOT_STABLE && zmin < zmax && rootGibbs(zmin, a, b, d1, d2) < rootGibbs(zmax, a, b, d1, d2)) {
      z = zmin;
    }
    return z;
  }

  /**
   * Store the square root of the temperature-dependent attractive parameter of every component.
   *
   * @param n the number of components
   * @param temperature the temperature [K]
   * @param par the mixture parameter array
   * @param work the work array
   * @param sa the offset of the square-root block in the work array
   */
  public static void initSqrtA(int n, double temperature, double[] par, double[] work, int sa) {
    for (int k = 0; k < n; k++) {
      double alpha = 1.0 + par[PAR_M * n + k] * (1.0 - Math.sqrt(temperature / par[PAR_TC * n + k]));
      work[sa + k] = Math.sqrt(par[PAR_AC * n + k]) * Math.abs(alpha);
    }
  }

  /**
   * Calculate the logarithm of the fugacity coefficients of a phase with the classic one-fluid mixing rule.
   *
   * @param n the number of components
   * @param temperature the temperature [K]
   * @param pressure the pressure [bara]
   * @param root the volume root selector
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param comp the array holding the normalised mole fractions
   * @param co the offset of the mole fractions in {@code comp}
   * @param work the work array holding the square-root attractive parameters
   * @param sa the offset of the square-root block in the work array
   * @param out the array receiving the logarithmic fugacity coefficients
   * @param oo the offset of the result in {@code out}
   * @return the compressibility factor of the phase
   */
  public static double lnPhi(int n, double temperature, double pressure, int root, double[] par, double[] kij,
      double[] comp, int co, double[] work, int sa, double[] out, int oo) {
    double d1 = par[PAR_BLOCKS * n];
    double d2 = par[PAR_BLOCKS * n + 1];
    double amix = 0.0;
    double bmix = 0.0;
    for (int i = 0; i < n; i++) {
      double sum = 0.0;
      for (int j = 0; j < n; j++) {
        sum += comp[co + j] * work[sa + j] * (1.0 - kij[i * n + j]);
      }
      sum = sum * work[sa + i];
      out[oo + i] = sum;
      amix += comp[co + i] * sum;
      bmix += comp[co + i] * par[PAR_B * n + i];
    }
    double rt = R * temperature;
    double a = amix * pressure / (rt * rt);
    double b = bmix * pressure / rt;
    double z = compressibility(a, b, d1, d2, root);
    double lnzb = Math.log(z - b);
    double q = a / (b * (d1 - d2)) * Math.log((z + d1 * b) / (z + d2 * b));
    for (int i = 0; i < n; i++) {
      double bi = par[PAR_B * n + i] / bmix;
      out[oo + i] = bi * (z - 1.0) - lnzb - q * (2.0 * out[oo + i] / amix - bi);
    }
    return z;
  }

  /**
   * Wilson estimate of the logarithm of an equilibrium ratio.
   *
   * @param n the number of components
   * @param k the component index
   * @param temperature the temperature [K]
   * @param pressure the pressure [bara]
   * @param par the mixture parameter array
   * @return the logarithm of the Wilson K-value
   */
  static double lnWilsonK(int n, int k, double temperature, double pressure, double[] par) {
    return Math.log(par[PAR_PC * n + k] / pressure)
        + 5.373 * (1.0 + par[PAR_OMEGA * n + k]) * (1.0 - par[PAR_TC * n + k] / temperature);
  }

  /**
   * Solve the Rachford-Rice equation for the vapour mole fraction between zero and one.
   *
   * @param n the number of components
   * @param z the array holding the feed mole fractions
   * @param zo the offset of the feed in {@code z}
   * @param km1 the array holding the equilibrium ratios minus one
   * @param ko the offset of the equilibrium ratios in {@code km1}
   * @param start the starting value of the vapour fraction
   * @return the vapour mole fraction, 0 for a bubble-point or subcooled feed and 1 for a dew-point or superheated feed
   */
  static double rachfordRice(int n, double[] z, int zo, double[] km1, int ko, double start) {
    double f0 = 0.0;
    double f1 = 0.0;
    for (int k = 0; k < n; k++) {
      double value = km1[ko + k];
      f0 += z[zo + k] * value;
      f1 += z[zo + k] * value / (value + 1.0);
    }
    double beta = start;
    if (f0 <= 0.0) {
      beta = 0.0;
    } else if (f1 >= 0.0) {
      beta = 1.0;
    } else {
      double lo = 0.0;
      double hi = 1.0;
      if (beta <= lo || beta >= hi) {
        beta = 0.5;
      }
      double step = 1.0;
      int iter = 0;
      while (iter < 60 && Math.abs(step) > 1.0e-15) {
        double f = 0.0;
        double df = 0.0;
        for (int k = 0; k < n; k++) {
          double term = km1[ko + k] / (1.0 + beta * km1[ko + k]);
          f += z[zo + k] * term;
          df -= z[zo + k] * term * term;
        }
        if (f > 0.0) {
          lo = beta;
        } else {
          hi = beta;
        }
        // A converged Newton step lands on the bracket end it started from, so the ends are accepted.
        double next = beta - f / df;
        if (!(next >= lo && next <= hi)) {
          next = 0.5 * (lo + hi);
        }
        step = next - beta;
        beta = next;
        iter++;
      }
    }
    return beta;
  }

  /**
   * Evaluate the compressibility factor and logarithmic fugacity coefficients of one batch point.
   *
   * @param i the point index
   * @param n the number of components
   * @param zStride {@code n} when every point has its own composition, 0 when all points share one composition
   * @param root the volume root selector
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param temperature the temperatures of the batch [K]
   * @param pressure the pressures of the batch [bara]
   * @param z the normalised mole fractions (length {@code n} or {@code n} per point)
   * @param lnphi the array receiving {@code n} logarithmic fugacity coefficients per point
   * @param work the work array with at least {@code n} values per point
   * @return the compressibility factor, or NaN for unusable input
   */
  public static double fugacityPoint(int i, int n, int zStride, int root, double[] par, double[] kij,
      double[] temperature, double[] pressure, double[] z, double[] lnphi, double[] work) {
    double t = temperature[i];
    double p = pressure[i];
    double zfac = Double.NaN;
    if (t > 0.0 && p > 0.0) {
      int sa = i * n;
      initSqrtA(n, t, par, work, sa);
      zfac = lnPhi(n, t, p, root, par, kij, z, i * zStride, work, sa, lnphi, i * n);
    } else {
      for (int k = 0; k < n; k++) {
        lnphi[i * n + k] = Double.NaN;
      }
    }
    return zfac;
  }

  /**
   * Run one Michelsen tangent-plane stability trial by successive substitution.
   *
   * <p>
   * On entry the work block at {@code d} holds {@code ln z + ln phi(z)} of the feed. The trial composition is kept in
   * the work block at {@code w}; the normalised trial composition is written to the scratch array. Every fifth
   * iteration is extrapolated with the dominant-eigenvalue method.
   * </p>
   *
   * @param n the number of components
   * @param sign +1 for a vapour-like trial, -1 for a liquid-like trial
   * @param t the temperature [K]
   * @param p the pressure [bara]
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param z the array holding the feed mole fractions
   * @param zo the offset of the feed in {@code z}
   * @param scratch the array used for the normalised trial composition
   * @param so the offset of the scratch blocks
   * @param step the array used for the previous logarithmic update, at the same offset as {@code scratch}
   * @param work the work array
   * @param d the offset of the feed reference block
   * @param lp the offset of the block receiving the trial fugacity coefficients
   * @param w the offset of the trial composition block
   * @param sa the offset of the square-root attractive parameter block
   * @return the modified tangent-plane distance; 1.0 for a trivial trial and 2.0 when the trial did not converge
   */
  static double stabilityTrial(int n, double sign, double t, double p, double[] par, double[] kij, double[] z, int zo,
      double[] scratch, int so, double[] step, double[] work, int d, int lp, int w, int sa) {
    for (int k = 0; k < n; k++) {
      work[w + k] = z[zo + k] * Math.exp(sign * lnWilsonK(n, k, t, p, par));
      step[so + k] = 0.0;
    }
    double tm = 2.0;
    double err = 1.0;
    double trivial = 1.0;
    int iter = 0;
    while (iter < STABILITY_ITERATIONS && err > TOLERANCE && trivial > TRIVIAL) {
      double sumW = 0.0;
      for (int k = 0; k < n; k++) {
        sumW += work[w + k];
      }
      for (int k = 0; k < n; k++) {
        scratch[so + k] = work[w + k] / sumW;
      }
      lnPhi(n, t, p, ROOT_STABLE, par, kij, scratch, so, work, sa, work, lp);
      err = 0.0;
      trivial = 0.0;
      double dist = 1.0;
      double num = 0.0;
      double den = 0.0;
      for (int k = 0; k < n; k++) {
        double zk = z[zo + k];
        if (zk > TINY) {
          double lnNew = work[d + k] - work[lp + k];
          double delta = lnNew - Math.log(work[w + k]);
          double shift = lnNew - Math.log(zk);
          dist -= work[w + k] * (1.0 + delta);
          err += delta * delta;
          trivial += shift * shift;
          num += delta * step[so + k];
          den += step[so + k] * step[so + k];
          step[so + k] = delta;
          work[w + k] = Math.exp(lnNew);
        }
      }
      tm = dist;
      if (iter % 5 == 4 && den > 0.0 && err > TOLERANCE && trivial > TRIVIAL) {
        double lambda = num / den;
        if (lambda > 0.0 && lambda < ACCELERATION_LIMIT) {
          double factor = lambda / (1.0 - lambda);
          for (int k = 0; k < n; k++) {
            work[w + k] = work[w + k] * Math.exp(factor * step[so + k]);
          }
        }
      }
      iter++;
    }
    if (!Double.isFinite(tm) || !Double.isFinite(err) || !Double.isFinite(trivial)) {
      tm = 2.0;
    } else if (trivial <= TRIVIAL) {
      tm = 1.0;
    } else if (err > TOLERANCE && tm >= UNSTABLE) {
      tm = 2.0;
    }
    return tm;
  }

  /**
   * Calculate the vapour-liquid equilibrium of one batch point at given temperature and pressure.
   *
   * <p>
   * The feed is first tested with a vapour-like and a liquid-like tangent-plane stability trial. An unstable feed is
   * split by successive substitution on the K-values with dominant-eigenvalue acceleration every fifth iteration.
   * Points that reach an iteration limit get {@link #STATUS_NOT_CONVERGED} and should be recalculated with the rigorous
   * NeqSim flash.
   * </p>
   *
   * @param i the point index
   * @param n the number of components
   * @param zStride {@code n} when every point has its own feed composition, 0 when all points share one feed
   * @param maxIter the maximum number of phase-split iterations
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param temperature the temperatures of the batch [K]
   * @param pressure the pressures of the batch [bara]
   * @param z the normalised feed mole fractions (length {@code n} or {@code n} per point)
   * @param beta the array receiving the vapour mole fraction of every point
   * @param x the array receiving {@code n} liquid mole fractions per point
   * @param y the array receiving {@code n} vapour mole fractions per point
   * @param zfac the array receiving the liquid and vapour compressibility factors of every point
   * @param work the work array with {@code WORK_BLOCKS * n} values per point
   * @return the status code of the point
   */
  public static int flashPoint(int i, int n, int zStride, int maxIter, double[] par, double[] kij, double[] temperature,
      double[] pressure, double[] z, double[] beta, double[] x, double[] y, double[] zfac, double[] work) {
    double t = temperature[i];
    double p = pressure[i];
    int zo = i * zStride;
    int xo = i * n;
    int lk = i * WORK_BLOCKS * n;
    int s1 = lk + n;
    int s2 = lk + 2 * n;
    int s3 = lk + 3 * n;
    int sa = lk + 4 * n;
    int status = STATUS_INVALID_INPUT;
    boolean valid = Double.isFinite(t) && t > 0.0 && Double.isFinite(p) && p > 0.0;
    double total = 0.0;
    for (int k = 0; k < n; k++) {
      double amount = z[zo + k];
      if (!Double.isFinite(amount) || amount < 0.0) {
        valid = false;
      }
      total += amount;
    }
    if (valid && Double.isFinite(total) && total > 0.0) {
      initSqrtA(n, t, par, work, sa);
      double zFeed = lnPhi(n, t, p, ROOT_STABLE, par, kij, z, zo, work, sa, work, s1);
      double bFeed = 0.0;
      double feedGibbs = 0.0;
      for (int k = 0; k < n; k++) {
        double zk = z[zo + k];
        bFeed += zk * par[PAR_B * n + k];
        work[lk + k] = lnWilsonK(n, k, t, p, par);
        if (zk > 0.0) {
          work[s1 + k] += Math.log(zk);
          feedGibbs += zk * work[s1 + k];
        }
      }
      double singleBeta = 0.0;
      if (zFeed * R * t / (p * bFeed) > GAS_VOLUME_RATIO) {
        singleBeta = 1.0;
      }

      // Stability analysis: the trial with the most negative tangent-plane distance provides the K-values.
      double best = UNSTABLE;
      int unresolved = 0;
      double tmVapour = stabilityTrial(n, 1.0, t, p, par, kij, z, zo, x, xo, y, work, s1, s2, s3, sa);
      if (tmVapour > 1.5) {
        unresolved = 1;
      } else if (tmVapour < best) {
        best = tmVapour;
        for (int k = 0; k < n; k++) {
          if (z[zo + k] > TINY) {
            work[lk + k] = Math.log(work[s3 + k] / z[zo + k]);
          }
        }
      }
      double tmLiquid = stabilityTrial(n, -1.0, t, p, par, kij, z, zo, x, xo, y, work, s1, s2, s3, sa);
      if (tmLiquid > 1.5) {
        unresolved = 1;
      } else if (tmLiquid < best) {
        best = tmLiquid;
        for (int k = 0; k < n; k++) {
          if (z[zo + k] > TINY) {
            work[lk + k] = Math.log(z[zo + k] / work[s3 + k]);
          }
        }
      }

      double b = singleBeta;
      double zLiquid = zFeed;
      double zVapour = zFeed;
      status = STATUS_SINGLE_PHASE;
      if (best < UNSTABLE) {
        status = STATUS_NOT_CONVERGED;
        b = 0.5;
        for (int k = 0; k < n; k++) {
          work[s3 + k] = 0.0;
        }
        int iter = 0;
        while (iter < maxIter && status == STATUS_NOT_CONVERGED) {
          // The vapour array holds K - 1 while the Rachford-Rice equation is solved.
          for (int k = 0; k < n; k++) {
            y[xo + k] = Math.exp(work[lk + k]) - 1.0;
          }
          b = rachfordRice(n, z, zo, y, xo, b);
          double sumX = 0.0;
          double sumY = 0.0;
          for (int k = 0; k < n; k++) {
            double kval = y[xo + k] + 1.0;
            double xk = z[zo + k] / (1.0 + b * (kval - 1.0));
            x[xo + k] = xk;
            y[xo + k] = kval * xk;
            sumX += xk;
            sumY += kval * xk;
          }
          for (int k = 0; k < n; k++) {
            x[xo + k] = x[xo + k] / sumX;
            y[xo + k] = y[xo + k] / sumY;
          }
          zLiquid = lnPhi(n, t, p, ROOT_LIQUID, par, kij, x, xo, work, sa, work, s1);
          zVapour = lnPhi(n, t, p, ROOT_VAPOUR, par, kij, y, xo, work, sa, work, s2);
          double err = 0.0;
          double num = 0.0;
          double den = 0.0;
          double size = 0.0;
          for (int k = 0; k < n; k++) {
            if (z[zo + k] > TINY) {
              double lnNew = work[s1 + k] - work[s2 + k];
              double delta = lnNew - work[lk + k];
              err += delta * delta;
              num += delta * work[s3 + k];
              den += work[s3 + k] * work[s3 + k];
              size += lnNew * lnNew;
              work[s3 + k] = delta;
              work[lk + k] = lnNew;
            }
          }
          if (size < TRIVIAL) {
            // The stability trial already found a negative tangent-plane distance. A trivial split does not resolve it.
            break;
          } else if (err < TOLERANCE) {
            if (b > 0.0 && b < 1.0 && zLiquid > 0.0 && Double.isFinite(zLiquid) && zVapour > 0.0
                && Double.isFinite(zVapour) && splitCloses(n, z, zo, b, x, y, xo, work, s1, s2, feedGibbs)) {
              status = STATUS_TWO_PHASE;
            }
            break;
          } else if (iter % 5 == 4 && den > 0.0) {
            double lambda = num / den;
            if (lambda > 0.0 && lambda < ACCELERATION_LIMIT) {
              double factor = lambda / (1.0 - lambda);
              for (int k = 0; k < n; k++) {
                work[lk + k] += factor * work[s3 + k];
              }
            }
          }
          iter++;
        }
      } else if (unresolved == 1 || !(zFeed > 0.0) || !Double.isFinite(zFeed) || !Double.isFinite(feedGibbs)) {
        status = STATUS_NOT_CONVERGED;
      }
      if (status != STATUS_TWO_PHASE) {
        for (int k = 0; k < n; k++) {
          x[xo + k] = z[zo + k];
          y[xo + k] = z[zo + k];
        }
        if (status == STATUS_SINGLE_PHASE) {
          zLiquid = zFeed;
          zVapour = zFeed;
        }
      }
      beta[i] = b;
      zfac[2 * i] = zLiquid;
      zfac[2 * i + 1] = zVapour;
    } else {
      beta[i] = Double.NaN;
      zfac[2 * i] = Double.NaN;
      zfac[2 * i + 1] = Double.NaN;
      for (int k = 0; k < n; k++) {
        x[xo + k] = Double.NaN;
        y[xo + k] = Double.NaN;
      }
    }
    return status;
  }

  /**
   * Verify the returned split with the fugacity coefficients of the selected roots.
   *
   * @param n component count
   * @param z normalized feeds
   * @param zo offset of this feed
   * @param beta vapour mole fraction
   * @param x liquid mole fractions
   * @param y vapour mole fractions
   * @param offset phase composition offset
   * @param work logarithmic fugacity coefficients on the liquid and vapour roots
   * @param liquidPhi offset of liquid coefficients
   * @param vapourPhi offset of vapour coefficients
   * @param feedGibbs reduced molar Gibbs energy on the lowest-energy homogeneous feed root
   * @return true for a lower-energy split satisfying balance, normalization and chemical equilibrium
   */
  private static boolean splitCloses(int n, double[] z, int zo, double beta, double[] x, double[] y, int offset,
      double[] work, int liquidPhi, int vapourPhi, double feedGibbs) {
    double sumX = 0.0;
    double sumY = 0.0;
    double splitGibbs = 0.0;
    for (int k = 0; k < n; k++) {
      double xk = x[offset + k];
      double yk = y[offset + k];
      double zk = z[zo + k];
      double balance = (1.0 - beta) * xk + beta * yk - zk;
      if (!(xk >= 0.0 && yk >= 0.0 && Math.abs(balance) <= 1.0e-10)) {
        return false;
      }
      if (zk > 0.0) {
        double liquidPotential = Math.log(xk) + work[liquidPhi + k];
        double vapourPotential = Math.log(yk) + work[vapourPhi + k];
        if (!(Math.abs(liquidPotential - vapourPotential) <= 1.0e-8)) {
          return false;
        }
        splitGibbs += (1.0 - beta) * xk * liquidPotential + beta * yk * vapourPotential;
      }
      sumX += xk;
      sumY += yk;
    }
    return Math.abs(sumX - 1.0) <= 1.0e-12 && Math.abs(sumY - 1.0) <= 1.0e-12 && splitGibbs < feedGibbs;
  }

  /**
   * Store the first and second temperature derivative of the square-root attractive parameter of every component.
   *
   * @param n the number of components
   * @param temperature the temperature [K]
   * @param par the mixture parameter array
   * @param work the work array
   * @param sd the offset of the block receiving the first derivatives
   * @param sdd the offset of the block receiving the second derivatives
   */
  public static void initSqrtADerivatives(int n, double temperature, double[] par, double[] work, int sd, int sdd) {
    for (int k = 0; k < n; k++) {
      double tc = par[PAR_TC * n + k];
      double m = par[PAR_M * n + k];
      double root = Math.sqrt(par[PAR_AC * n + k]);
      if (1.0 + m * (1.0 - Math.sqrt(temperature / tc)) < 0.0) {
        root = -root;
      }
      double rootTtc = Math.sqrt(temperature * tc);
      work[sd + k] = -0.5 * root * m / rootTtc;
      work[sdd + k] = 0.25 * root * m / (temperature * rootTtc);
    }
  }

  /**
   * Calculate density, enthalpy, heat capacities and speed of sound of one phase.
   *
   * <p>
   * The residual properties follow from the cubic equation of state with the classic mixing rule; the ideal-gas part
   * uses the heat capacity polynomial of the components. The density includes the volume translation, all other
   * properties use the untranslated volume, as in the NeqSim phase classes.
   * </p>
   *
   * @param n the number of components
   * @param temperature the temperature [K]
   * @param pressure the pressure [bara]
   * @param zfac the compressibility factor of the phase
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param cal the caloric parameter array
   * @param comp the array holding the normalised mole fractions of the phase
   * @param co the offset of the mole fractions in {@code comp}
   * @param work the work array
   * @param sa the offset of the square-root attractive parameters
   * @param sd the offset of their first temperature derivatives
   * @param sdd the offset of their second temperature derivatives
   * @param prop the array receiving {@code PROP_PER_PHASE} property values
   * @param po the offset of the result in {@code prop}
   */
  public static void phaseProperties(int n, double temperature, double pressure, double zfac, double[] par,
      double[] kij, double[] cal, double[] comp, int co, double[] work, int sa, int sd, int sdd, double[] prop,
      int po) {
    double d1 = par[PAR_BLOCKS * n];
    double d2 = par[PAR_BLOCKS * n + 1];
    double a = 0.0;
    double at = 0.0;
    double att = 0.0;
    double b = 0.0;
    double molarMass = 0.0;
    double shift = 0.0;
    double cp0 = 0.0;
    double hid = 0.0;
    for (int i = 0; i < n; i++) {
      double q0 = 0.0;
      double q1 = 0.0;
      double q2 = 0.0;
      for (int j = 0; j < n; j++) {
        double weight = comp[co + j] * (1.0 - kij[i * n + j]);
        q0 += weight * work[sa + j];
        q1 += weight * work[sd + j];
        q2 += weight * work[sdd + j];
      }
      double xi = comp[co + i];
      a += xi * work[sa + i] * q0;
      at += xi * (work[sd + i] * q0 + work[sa + i] * q1);
      att += xi * (work[sdd + i] * q0 + 2.0 * work[sd + i] * q1 + work[sa + i] * q2);
      b += xi * par[PAR_B * n + i];
      molarMass += xi * cal[CAL_MOLAR_MASS * n + i];
      shift += xi * (cal[CAL_VOLUME_SHIFT * n + i] + cal[CAL_VOLUME_SHIFT_T * n + i] * (temperature - 288.15));
      double cpa = cal[CAL_CPA * n + i];
      double cpb = cal[CAL_CPB * n + i];
      double cpc = cal[CAL_CPC * n + i];
      double cpd = cal[CAL_CPD * n + i];
      double cpe = cal[CAL_CPE * n + i];
      cp0 += xi * (cpa + temperature * (cpb + temperature * (cpc + temperature * (cpd + temperature * cpe))));
      hid += xi * (cal[CAL_HREF * n + i] + temperature * (cpa + temperature
          * (cpb / 2.0 + temperature * (cpc / 3.0 + temperature * (cpd / 4.0 + temperature * cpe / 5.0)))));
    }
    double volume = zfac * R * temperature / pressure;
    double den = (volume + d1 * b) * (volume + d2 * b);
    double logTerm = Math.log((volume + d1 * b) / (volume + d2 * b)) / (b * (d1 - d2));
    double hres = (temperature * at - a) * logTerm + pressure * volume - R * temperature;
    double dpdt = R / (volume - b) - at / den;
    double dpdv = -R * temperature / ((volume - b) * (volume - b)) + a * (2.0 * volume + (d1 + d2) * b) / (den * den);
    double cv = cp0 - R + temperature * att * logTerm;
    double cp = cv - temperature * dpdt * dpdt / dpdv;
    prop[po + PROP_DENSITY] = molarMass * 1.0e5 / (volume - shift);
    prop[po + PROP_ENTHALPY] = (hid + hres) / molarMass;
    prop[po + PROP_SOUND_SPEED] = Math.sqrt(-volume * volume * cp / cv * dpdv / molarMass);
    prop[po + PROP_MOLAR_MASS] = molarMass;
    prop[po + PROP_CP] = cp / molarMass;
    prop[po + PROP_CV] = cv / molarMass;
  }

  /**
   * Calculate the vapour-liquid equilibrium of one batch point together with the properties of its phases.
   *
   * <p>
   * The phase split is that of
   * {@link #flashPoint(int, int, int, int, double[], double[], double[], double[], double[], double[], double[], double[], double[], double[])}.
   * For a single-phase point the liquid and the vapour property slots both hold the properties of that phase.
   * </p>
   *
   * @param i the point index
   * @param n the number of components
   * @param zStride {@code n} when every point has its own feed composition, 0 when all points share one feed
   * @param maxIter the maximum number of phase-split iterations
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param cal the caloric parameter array
   * @param temperature the temperatures of the batch [K]
   * @param pressure the pressures of the batch [bara]
   * @param z the normalised feed mole fractions (length {@code n} or {@code n} per point)
   * @param beta the array receiving the vapour mole fraction of every point
   * @param x the array receiving {@code n} liquid mole fractions per point
   * @param y the array receiving {@code n} vapour mole fractions per point
   * @param zfac the array receiving the liquid and vapour compressibility factors of every point
   * @param prop the array receiving {@code 2 * PROP_PER_PHASE} property values per point, liquid first
   * @param work the work array with {@code WORK_BLOCKS * n} values per point
   * @return the status code of the point
   */
  public static int flashPropertiesPoint(int i, int n, int zStride, int maxIter, double[] par, double[] kij,
      double[] cal, double[] temperature, double[] pressure, double[] z, double[] beta, double[] x, double[] y,
      double[] zfac, double[] prop, double[] work) {
    int status = flashPoint(i, n, zStride, maxIter, par, kij, temperature, pressure, z, beta, x, y, zfac, work);
    int po = i * 2 * PROP_PER_PHASE;
    if (status == STATUS_INVALID_INPUT) {
      for (int k = 0; k < 2 * PROP_PER_PHASE; k++) {
        prop[po + k] = Double.NaN;
      }
    } else {
      double t = temperature[i];
      double p = pressure[i];
      int xo = i * n;
      int base = i * WORK_BLOCKS * n;
      int sd = base + n;
      int sdd = base + 2 * n;
      int sa = base + 4 * n;
      initSqrtADerivatives(n, t, par, work, sd, sdd);
      phaseProperties(n, t, p, zfac[2 * i], par, kij, cal, x, xo, work, sa, sd, sdd, prop, po);
      if (status == STATUS_TWO_PHASE) {
        phaseProperties(n, t, p, zfac[2 * i + 1], par, kij, cal, y, xo, work, sa, sd, sdd, prop, po + PROP_PER_PHASE);
      } else {
        for (int k = 0; k < PROP_PER_PHASE; k++) {
          prop[po + PROP_PER_PHASE + k] = prop[po + k];
        }
      }
    }
    return status;
  }
}
