package neqsim.process.fielddevelopment.reservoir;

/**
 * Dimensionless pressure drop at a well that starts to produce at constant rate in the centre of a circular reservoir.
 *
 * <p>
 * The well is a line source without skin. The functions take the dimensionless time {@code tD = eta t / rw^2} and the
 * ratio of the outer radius to the well radius, {@code reD = re / rw}. They return the dimensionless pressure
 * {@code pD}, which is multiplied by {@code q mu / (2 pi k h)} to get the pressure drop.
 * </p>
 *
 * <p>
 * <b>How it works.</b> The pressure disturbance needs some time to reach the outer boundary and to come back. Until
 * {@code tDe = tD / reD^2} is 0.05 the well can not see the boundary, and the infinite solution is used. After that the
 * exact series for a bounded circle is used: the late-time solution plus terms that die out as
 * {@code exp(-root^2 tDe)}, where the roots are zeros of a Bessel function. Earlier the series would need many terms,
 * but at {@code tDe = 0.05} the tenth term is already below 1e-20. The two parts therefore meet without a step that
 * matters.
 * </p>
 *
 * <p>
 * Reference: Matthews and Russell, Pressure Buildup and Flow Tests in Wells, SPE Monograph 1 (1967).
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class RadialFlowPressure {
  /** Euler-Mascheroni constant. */
  private static final double EULER_GAMMA = 0.5772156649015329;

  /** The boundary can not be seen at the well before this time, given as eta t / re^2. */
  static final double BOUNDARY_ARRIVAL_TIME = 0.05;

  /** Zeros of J1, which give zero flow through the outer boundary. */
  private static final double[] CLOSED_ROOTS = {3.8317059702075123, 7.0155866698156188, 10.173468135062722,
      13.323691936314223, 16.470630050877633, 19.615858510468242, 22.760084380592772, 25.903672087618383,
      29.046828534916855, 32.189679910974404};

  /** Zeros of J0, which give an unchanged pressure at the outer boundary. */
  private static final double[] CONSTANT_PRESSURE_ROOTS = {2.4048255576957728, 5.5200781102863106, 8.6537279129110122,
      11.791534439014282, 14.930917708487786, 18.071063967910923, 21.211636629879259, 24.352471530749303,
      27.493479132040255, 30.634606468431975};

  /** Factors 2 / (root J0(root))^2 of the exponential terms for the closed circle. */
  private static final double[] CLOSED_WEIGHTS = {0.83975825780580312, 0.45115359723025431, 0.30991163971175307,
      0.23628547045779087, 0.19100183653487199, 0.16031146442929955, 0.13813054223285921, 0.12134750388565426,
      0.10820415117582229, 0.097631557840844981};

  /** Factors 2 / (root J1(root))^2 of the exponential terms for the circle with constant boundary pressure. */
  private static final double[] CONSTANT_PRESSURE_WEIGHTS = {1.2831614647988534, 0.56689873036845933,
      0.36244029235624435, 0.26619108799427524, 0.21029143914642962, 0.17378037379243725, 0.14806604277061001,
      0.12897797010193379, 0.11424797394923804, 0.10253681447165921};

  /** Not to be created, the class only has static functions. */
  private RadialFlowPressure() {
  }

  /**
   * Pressure drop in a reservoir without outer boundary, {@code pD = E1(1 / (4 tD)) / 2}.
   *
   * @param timeD dimensionless time based on the well radius, zero or larger
   * @return dimensionless pressure drop, never negative
   */
  static double infinite(double timeD) {
    return 0.5 * exponentialIntegralE1(1.0 / (4.0 * timeD));
  }

  /**
   * Pressure drop in a closed circle, where no fluid flows in through the outer boundary.
   *
   * <p>
   * At late time {@code pD = 2 tDe + ln(reD) - 3/4}: the first term is the fall of the average pressure as the
   * reservoir is emptied, and the rest is the constant difference between the average pressure and the well pressure.
   * </p>
   *
   * @param timeD dimensionless time based on the well radius, zero or larger
   * @param radiusRatio outer radius divided by well radius
   * @return dimensionless pressure drop
   */
  static double closedCircle(double timeD, double radiusRatio) {
    double boundaryTime = timeD / (radiusRatio * radiusRatio);
    if (boundaryTime < BOUNDARY_ARRIVAL_TIME) {
      return infinite(timeD);
    }
    return 2.0 * boundaryTime + Math.log(radiusRatio) - 0.75
        - decayingTerms(boundaryTime, CLOSED_ROOTS, CLOSED_WEIGHTS);
  }

  /**
   * Pressure drop in a circle where the pressure at the outer boundary does not change.
   *
   * <p>
   * At late time {@code pD = ln(reD)}, which is steady flow from the boundary to the well.
   * </p>
   *
   * @param timeD dimensionless time based on the well radius, zero or larger
   * @param radiusRatio outer radius divided by well radius
   * @return dimensionless pressure drop
   */
  static double constantPressureCircle(double timeD, double radiusRatio) {
    double boundaryTime = timeD / (radiusRatio * radiusRatio);
    if (boundaryTime < BOUNDARY_ARRIVAL_TIME) {
      return infinite(timeD);
    }
    return Math.log(radiusRatio) - decayingTerms(boundaryTime, CONSTANT_PRESSURE_ROOTS, CONSTANT_PRESSURE_WEIGHTS);
  }

  /**
   * Exponential integral E1(x), the integral of exp(-u)/u from x to infinity.
   *
   * <p>
   * The power series converges fast for x below 1. Above 1 its terms cancel each other, so a continued fraction is used
   * there (Abramowitz and Stegun 5.1.11 and 5.1.22, evaluated with the method of Lentz).
   * </p>
   *
   * @param x argument, larger than zero
   * @return E1(x), which is always positive and goes to zero for large x
   */
  static double exponentialIntegralE1(double x) {
    if (x > 700.0) {
      return 0.0; // exp(-x) is zero in double precision
    }
    return x < 1.0 ? seriesE1(x) : continuedFractionE1(x);
  }

  /**
   * Power series E1(x) = -gamma - ln(x) + x - x^2/(2 2!) + x^3/(3 3!) - ...
   *
   * @param x argument between 0 and 1
   * @return E1(x)
   */
  private static double seriesE1(double x) {
    double sum = -EULER_GAMMA - Math.log(x);
    double power = x; // (-1)^(n+1) x^n / n!
    for (int n = 1; n <= 30 && Math.abs(power) > 1e-17; n++) {
      sum += power / n;
      power *= -x / (n + 1);
    }
    return sum;
  }

  /**
   * Continued fraction E1(x) = exp(-x) / (x + 1 - 1/(x + 3 - 4/(x + 5 - ...))).
   *
   * @param x argument of 1 or larger
   * @return E1(x)
   */
  private static double continuedFractionE1(double x) {
    double b = x + 1.0;
    double c = 1.0e300;
    double d = 1.0 / b;
    double result = d;
    for (int n = 1; n <= 200; n++) {
      double a = -(double) n * n;
      b += 2.0;
      d = 1.0 / (a * d + b);
      c = b + a / c;
      double change = c * d;
      result *= change;
      if (Math.abs(change - 1.0) < 1e-15) {
        break;
      }
    }
    return result * Math.exp(-x);
  }

  /**
   * Sum of the terms that die out after the boundary is felt.
   *
   * @param boundaryTime time as eta t / re^2
   * @param roots zeros of the Bessel function that fits the boundary, in rising order
   * @param weights factor of each term
   * @return sum of weight times exp(-root^2 time)
   */
  private static double decayingTerms(double boundaryTime, double[] roots, double[] weights) {
    double sum = 0.0;
    for (int i = 0; i < roots.length; i++) {
      double term = weights[i] * Math.exp(-roots[i] * roots[i] * boundaryTime);
      sum += term;
      if (term < 1e-16) {
        break; // the terms fall fast, so the rest is smaller still
      }
    }
    return sum;
  }
}
