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
  /** Validates the radial clearance. */
  public ConcentricAnnulus {
    if (!(innerRadius > 0 && outerRadius > innerRadius && Double.isFinite(outerRadius))) {
      throw new IllegalArgumentException("Require finite radii with 0 < inner < outer");
    }
  }

  /**
   * Balances the velocity rise from each wall to the plug by bisecting the zero-stress radius.
   *
   * @param fluid shear law
   * @param gradient signed frictional pressure drop per length in Pa/m
   * @return signed volume flow in cubic metres per second
   * @throws IllegalArgumentException for nonfinite gradient
   * @throws ArithmeticException if the wall velocities cannot be matched
   */
  public double laminarFlow(HerschelBulkley fluid, double gradient) {
    if (!Double.isFinite(gradient)) {
      throw new IllegalArgumentException("Gradient must be finite");
    }
    double magnitude = Math.abs(gradient);
    if (magnitude * (outerRadius - innerRadius) <= 2 * fluid.yieldStressPa()) {
      return 0.0;
    }
    double offset = fluid.yieldStressPa() / magnitude;
    // Plug limits are centre +/- offset; their product is the squared zero-stress radius.
    double low = innerRadius + offset;
    double high = outerRadius - offset;
    for (int i = 0; i < 64; i++) {
      double centre = low + (high - low) * 0.5;
      double left = integrate(fluid, magnitude, centre - offset, innerRadius, centre, false);
      double right = integrate(fluid, magnitude, centre + offset, outerRadius, centre, false);
      if (Math.abs(left - right) <= 1e-10 * Math.max(left, right)) {
        double flow = integrate(fluid, magnitude, centre - offset, innerRadius, centre, true)
            + integrate(fluid, magnitude, centre + offset, outerRadius, centre, true);
        return Math.copySign(Math.PI * flow, gradient);
      }
      if (left > right) {
        high = centre;
      } else {
        low = centre;
      }
    }
    throw new ArithmeticException("Annular no-slip balance did not converge");
  }

  /**
   * Integrates from a yield surface to a wall using Simpson quadrature with cubic spacing.
   *
   * @param fluid shear law
   * @param gradient absolute pressure gradient in Pa/m
   * @param edge yield radius in metres
   * @param wall wall radius in metres
   * @param centre midpoint of the plug in metres
   * @param moment weight by radial area relative to the plug centre
   * @return velocity rise or volume flow divided by pi
   */
  private static double integrate(HerschelBulkley fluid, double gradient, double edge, double wall, double centre,
      boolean moment) {
    int intervals = 128;
    double sum = 0;
    double width = wall - edge;
    for (int i = 1; i <= intervals; i++) {
      double u = (double) i / intervals;
      double delta = width * u * u * u;
      double radius = edge + delta;
      // Factor out distance from yield to avoid subtracting nearly equal stresses.
      double excess = 0.5 * gradient * Math.abs(delta) * (2 * centre + delta) / radius;
      double rate = Math.pow(excess / fluid.consistency(), 1.0 / fluid.flowIndex());
      double weight = i == intervals ? 1 : (i % 2 == 0 ? 2 : 4);
      double area = moment ? Math.abs((radius - centre) * (radius + centre)) : 1;
      sum += weight * u * u * rate * area;
    }
    return sum * Math.abs(width) / intervals;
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
   * Inverts the monotone no-slip solution for a specified pump rate. At rest returns zero, the minimum magnitude within
   * the static yield interval.
   *
   * @param fluid shear law
   * @param flow signed volume rate in cubic metres per second
   * @return signed frictional pressure drop per metre in Pa/m
   * @throws IllegalArgumentException for nonfinite flow
   * @throws ArithmeticException if a finite gradient cannot be resolved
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
    double speed = target / (Math.PI * gap * (outerRadius + innerRadius));
    double low = 2 * fluid.yieldStressPa() / gap;
    double high = low + 2 * fluid.consistency() * Math.pow(6 * speed / gap, fluid.flowIndex()) / gap;
    while (Double.isFinite(high) && high > low && laminarFlow(fluid, high) < target) {
      high = low + 2 * (high - low);
    }
    for (int i = 0; i < 64 && Double.isFinite(high) && high > low; i++) {
      double mid = low + (high - low) * 0.5;
      double calculated = laminarFlow(fluid, mid);
      if (Math.abs(calculated - target) <= 1e-9 * target) {
        return Math.copySign(mid, flow);
      }
      if (calculated < target) {
        low = mid;
      } else {
        high = mid;
      }
    }
    throw new ArithmeticException("Cannot resolve the annular pressure gradient");
  }
}
