package neqsim.fluidmechanics.rheology;

/**
 * Fully developed laminar flow between stationary concentric cylinders with no slip. Excludes eccentricity, rotation,
 * turbulence and entrance effects.
 *
 * @param innerRadius outer radius of the inner pipe in metres
 * @param outerRadius bore radius in metres
 * @author NeqSim
 * @version 1.0
 */
public record ConcentricAnnulus(double innerRadius, double outerRadius) {
  private static final int ORDER = 32;
  private static final double[] NODES = new double[ORDER];
  private static final double[] WEIGHTS = new double[ORDER];

  static {
    // Gauss-Legendre nodes on [0, 1]. The cubic mapping resolves the yield surface.
    for (int i = 0; i < ORDER / 2; i++) {
      double z = Math.cos(Math.PI * (i + 0.75) / (ORDER + 0.5));
      double derivative = 0;
      for (int iteration = 0; iteration < 30; iteration++) {
        double p = 1;
        double previous = 0;
        for (int j = 1; j <= ORDER; j++) {
          double older = previous;
          previous = p;
          p = ((2.0 * j - 1) * z * previous - (j - 1) * older) / j;
        }
        derivative = ORDER * (z * p - previous) / (z * z - 1);
        double next = z - p / derivative;
        if (Math.abs(next - z) <= 1e-15) {
          z = next;
          break;
        }
        z = next;
      }
      double weight = 1 / ((1 - z * z) * derivative * derivative);
      NODES[i] = 0.5 * (1 - z);
      NODES[ORDER - 1 - i] = 0.5 * (1 + z);
      WEIGHTS[i] = weight;
      WEIGHTS[ORDER - 1 - i] = weight;
    }
  }

  /** Validates the radial clearance. */
  public ConcentricAnnulus {
    if (!(innerRadius > 0 && outerRadius > innerRadius && Double.isFinite(outerRadius))) {
      throw new IllegalArgumentException("Require finite radii with 0 < inner < outer");
    }
  }

  /**
   * Solves the no-slip momentum balance in the yielded-width coordinate rather than subtracting nearby radii.
   *
   * @param fluid shear law
   * @param gradient signed frictional pressure drop per length in Pa/m
   * @return signed volume flow in cubic metres per second
   * @throws IllegalArgumentException for nonfinite gradient
   * @throws ArithmeticException if the flow cannot be resolved
   */
  public double laminarFlow(HerschelBulkley fluid, double gradient) {
    if (!Double.isFinite(gradient)) {
      throw new IllegalArgumentException("Gradient must be finite");
    }
    double g = Math.abs(gradient);
    double gap = outerRadius - innerRadius;
    double limit = 2 * fluid.yieldStressPa() / gap;
    if (g <= limit) {
      return 0;
    }
    double q;
    if (fluid.yieldStressPa() == 0 && fluid.flowIndex() == 1) {
      q = g * conductance(fluid.consistency());
    } else {
      // Recover the low bits of b-a, and evaluate G*(b-a)-2*tau_y with one rounding.
      double error = (outerRadius - gap) - innerRadius;
      double width = (Math.fma(g, gap, -2 * fluid.yieldStressPa()) + g * error) / g;
      double y = 2 * fluid.yieldStressPa() / g;
      q = solve(fluid, g, y, width * (outerRadius + innerRadius));
    }
    if (!(q > 0) || !Double.isFinite(q)) {
      throw new ArithmeticException("Unrepresentable annular flow");
    }
    return Math.copySign(q, gradient);
  }

  /**
   * Exact Newtonian conductance using a cancellation-free series for narrow gaps.
   *
   * @param viscosity dynamic viscosity in Pa s
   * @return volumetric conductance per pressure gradient
   */
  private double conductance(double viscosity) {
    double gap = outerRadius - innerRadius;
    double mean = innerRadius + 0.5 * gap;
    double t = 0.5 * gap / mean;
    double t2 = t * t;
    double bracket;
    if (t <= 0.25) {
      double term = t2;
      double series = term / 3;
      for (int k = 2; k <= 32; k++) {
        term *= t2;
        double next = series + term / (2 * k + 1);
        if (next == series) {
          break;
        }
        series = next;
      }
      bracket = t2 + series / (1 + series);
    } else {
      double ratio = gap / innerRadius;
      double logRatio = Double.isFinite(ratio) ? Math.log1p(ratio) : Math.log(outerRadius) - Math.log(innerRadius);
      bracket = 1 + t2 - 2 * t / logRatio;
    }
    return Math.PI * Math.pow(mean, 4) * t * bracket / viscosity;
  }

  /**
   * Matches the two velocity rises with a safeguarded secant solve on a dimensionless fraction of stress-zero radius
   * squared. The stress is G*(r0^2/r-r)/2; yield surfaces differ in radius by 2*tau_y/G.
   *
   * @param fluid shear law
   * @param gradient positive friction gradient
   * @param plugWidth difference between the yield radii
   * @param span admissible interval in squared stress-zero radius
   * @return positive volume flow
   */
  private double solve(HerschelBulkley fluid, double gradient, double plugWidth, double span) {
    double low = 0;
    double high = 1;
    double fraction = 0.5;
    double previousFraction = Double.NaN;
    double previousResidual = Double.NaN;
    for (int i = 0; i < 88; i++) {
      double left = integrate(fluid, gradient, innerRadius, plugWidth, fraction * span, 1, false);
      double right = integrate(fluid, gradient, outerRadius, plugWidth, (1 - fraction) * span, -1, false);
      double residual = (left - right) / Math.max(left, right);
      if (Math.abs(residual) <= 1e-12) {
        return Math.PI * (integrate(fluid, gradient, innerRadius, plugWidth, fraction * span, 1, true)
            + integrate(fluid, gradient, outerRadius, plugWidth, (1 - fraction) * span, -1, true));
      }
      if (left > right) {
        high = fraction;
      } else {
        low = fraction;
      }
      double next = low + 0.5 * (high - low);
      if (i < 24 && i % 3 != 2 && Double.isFinite(previousResidual) && residual != previousResidual) {
        double secant = fraction - residual * (fraction - previousFraction) / (residual - previousResidual);
        if (secant > low && secant < high) {
          next = secant;
        }
      }
      previousFraction = fraction;
      previousResidual = residual;
      fraction = next;
    }
    throw new ArithmeticException("Annular no-slip balance did not converge");
  }

  /**
   * Integrates the yielded wall layer with a factored stress excess and cubic mapping from the yield surface.
   *
   * @param fluid shear law
   * @param gradient positive friction gradient
   * @param wall wall radius
   * @param plugWidth difference between the yield radii
   * @param extent squared-radius extent allocated to this wall
   * @param sign +1 for inner wall, -1 for outer wall
   * @param moment include the volume-flow radial moment
   * @return velocity rise or volume flow divided by pi
   */
  private static double integrate(HerschelBulkley fluid, double gradient, double wall, double plugWidth, double extent,
      int sign, boolean moment) {
    double c = 2 * wall + sign * plugWidth;
    double width = 2 * extent / (c + Math.sqrt(c * c + sign * 4 * extent));
    if (width == 0) {
      return 0;
    }
    // Resolve the 1/r stress variation adjacent to a very small inner cylinder.
    // The logarithmic radius map preserves the cubic yield-surface spacing.
    boolean logarithmic = sign > 0 && width > 8 * wall;
    double logSpan = logarithmic ? Math.log1p(width / wall) : 0;
    double edge = wall + width;
    double sum = 0;
    for (int i = 0; i < ORDER; i++) {
      double t = NODES[i];
      double cube = t * t * t;
      double remaining = logarithmic ? -edge * Math.expm1(-logSpan * cube) : width * cube;
      double radius = logarithmic ? edge * Math.exp(-logSpan * cube) : wall + sign * (width - remaining);
      double numerator = remaining * (c + sign * (2 * width - remaining));
      double rate = Math.pow(0.5 * gradient * numerator / (radius * fluid.consistency()), 1 / fluid.flowIndex());
      double jacobian = logarithmic ? radius : 1;
      sum += WEIGHTS[i] * t * t * rate * (moment ? radius * plugWidth + numerator : 1) * jacobian;
    }
    return 3 * (logarithmic ? logSpan : width) * sum;
  }

  /**
   * Converts integrated hydrostatic and return-path friction pressures to equivalent circulating density. Excludes
   * applied surface backpressure and drillstring losses.
   *
   * @param hydrostaticPa accumulated hydrostatic pressure in Pa
   * @param returnLossPa accumulated annular friction loss in Pa
   * @param verticalDepthM positive true vertical depth in metres
   * @return equivalent circulating density in kg per cubic metre
   * @throws IllegalArgumentException for invalid pressures or depth
   */
  public static double equivalentCirculatingDensity(double hydrostaticPa, double returnLossPa, double verticalDepthM) {
    double total = hydrostaticPa + returnLossPa;
    if (!Double.isFinite(total) || hydrostaticPa < 0 || returnLossPa < 0 || !Double.isFinite(verticalDepthM)
        || verticalDepthM <= 0) {
      throw new IllegalArgumentException("Require nonnegative pressures and positive TVD");
    }
    return total / verticalDepthM / 9.80665;
  }

  /**
   * Inverts the monotone no-slip solution. Zero flow returns the minimum magnitude in the static yield interval. Near
   * yield a scalar gradient may not represent the target rate; in that case this method rejects the inversion.
   *
   * @param fluid shear law
   * @param flow signed volume rate in cubic metres per second
   * @return signed frictional pressure drop per metre in Pa/m
   * @throws IllegalArgumentException for nonfinite flow
   * @throws ArithmeticException if a finite gradient cannot reproduce the rate within 1e-9 relative error
   */
  public double pressureGradient(HerschelBulkley fluid, double flow) {
    if (!Double.isFinite(flow)) {
      throw new IllegalArgumentException("Flow must be finite");
    }
    if (flow == 0) {
      return 0;
    }
    double target = Math.abs(flow);
    double gap = outerRadius - innerRadius;
    double limit = 2 * fluid.yieldStressPa() / gap;
    if (limit == 0) {
      double reference = 2 * fluid.consistency() / gap;
      double gradient = fluid.flowIndex() == 1 ? target / conductance(fluid.consistency())
          : reference * Math.pow(target / laminarFlow(fluid, reference), fluid.flowIndex());
      if (gradient > 0 && Double.isFinite(gradient) && Math.abs(laminarFlow(fluid, gradient) / target - 1) <= 1e-9) {
        return Math.copySign(gradient, flow);
      }
    }
    double low = limit;
    double high = limit + Math.max(1, limit);
    double qLow = 0;
    double qHigh = laminarFlow(fluid, high);
    while (qHigh < target && Double.isFinite(high)) {
      low = high;
      qLow = qHigh;
      high = limit + 2 * (high - limit);
      if (!Double.isFinite(high)) {
        throw new ArithmeticException("Cannot bracket annular pressure gradient");
      }
      qHigh = laminarFlow(fluid, high);
    }
    // Geometric bracketing prevents tiny yielded layers from losing relative resolution.
    while (low == limit) {
      double half = limit + 0.5 * (high - limit);
      if (half == limit || half == high) {
        break;
      }
      double qHalf = laminarFlow(fluid, half);
      if (qHalf < target) {
        low = half;
        qLow = qHalf;
      } else {
        high = half;
        qHigh = qHalf;
      }
    }
    for (int i = 0; i < 80; i++) {
      if (Math.abs(qHigh / target - 1) <= 1e-9) {
        return Math.copySign(high, flow);
      }
      if (Math.abs(qLow / target - 1) <= 1e-9) {
        return Math.copySign(low, flow);
      }
      double mid = low + 0.5 * (high - low);
      if (i % 4 != 3 && qLow > 0 && qHigh > qLow && low > limit) {
        double fraction = (Math.log(target) - Math.log(qLow)) / (Math.log(qHigh) - Math.log(qLow));
        double proposal = limit
            + Math.exp(Math.log(low - limit) + fraction * (Math.log(high - limit) - Math.log(low - limit)));
        if (proposal > low && proposal < high) {
          mid = proposal;
        }
      }
      if (mid == low || mid == high) {
        break;
      }
      double calculated = laminarFlow(fluid, mid);
      if (Math.abs(calculated / target - 1) <= 1e-9) {
        return Math.copySign(mid, flow);
      }
      if (calculated < target) {
        low = mid;
        qLow = calculated;
      } else {
        high = mid;
        qHigh = calculated;
      }
    }
    throw new ArithmeticException("Scalar annular gradient cannot reproduce requested flow");
  }
}
