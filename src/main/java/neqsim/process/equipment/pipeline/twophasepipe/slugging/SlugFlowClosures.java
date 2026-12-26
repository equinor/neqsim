package neqsim.process.equipment.pipeline.twophasepipe.slugging;

/**
 * Stateless closure relations shared by the semi-implicit two-fluid slugging solver.
 *
 * <p>
 * All functions take and return primitive values in SI units, so they can be called for every face on every step
 * without allocation.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SlugFlowClosures {
  /** Standard acceleration of gravity in m/s2. */
  public static final double GRAVITY = 9.80665;
  /** Reynolds number below which pipe flow is laminar. */
  private static final double LAMINAR_REYNOLDS = 2000.0;
  /** Reynolds number above which pipe flow is turbulent. */
  private static final double TURBULENT_REYNOLDS = 3000.0;
  /** Mixture Froude number at which the Bendiksen distribution parameter changes branch. */
  private static final double BENDIKSEN_FROUDE_LIMIT = 3.5;

  /** Utility class. */
  private SlugFlowClosures() {
  }

  /**
   * Fanning friction factor for a round duct.
   *
   * <p>
   * Laminar flow uses 16/Re and turbulent flow the explicit Haaland (1983) relation. The two are joined linearly
   * between Reynolds numbers 2000 and 3000 so the factor is continuous.
   * </p>
   *
   * @param reynolds Reynolds number based on the hydraulic diameter
   * @param relativeRoughness wall roughness divided by the hydraulic diameter
   * @return Fanning friction factor
   */
  public static double fanningFrictionFactor(double reynolds, double relativeRoughness) {
    double re = Math.max(reynolds, 1.0);
    if (re < LAMINAR_REYNOLDS) {
      return 16.0 / re;
    }
    double turbulent = haaland(re, relativeRoughness);
    if (re < TURBULENT_REYNOLDS) {
      double weight = (re - LAMINAR_REYNOLDS) / (TURBULENT_REYNOLDS - LAMINAR_REYNOLDS);
      return (1.0 - weight) * 16.0 / LAMINAR_REYNOLDS + weight * turbulent;
    }
    return turbulent;
  }

  /**
   * Haaland explicit turbulent Fanning friction factor.
   *
   * @param reynolds Reynolds number
   * @param relativeRoughness wall roughness divided by the hydraulic diameter
   * @return Fanning friction factor
   */
  private static double haaland(double reynolds, double relativeRoughness) {
    double term = -3.6 * Math.log10(6.9 / reynolds + Math.pow(Math.max(relativeRoughness, 0.0) / 3.7, 1.11));
    return 1.0 / (term * term);
  }

  /**
   * Wetted half angle of a stratified liquid layer in a round pipe.
   *
   * <p>
   * The liquid area fraction is {@code (delta - sin(delta) cos(delta)) / pi}. The inverse starts from the Biberg (1999)
   * approximation and is polished by Newton iteration.
   * </p>
   *
   * @param liquidHoldup liquid area fraction, clipped to zero to one
   * @return half angle in rad, from zero (dry) to pi (full)
   */
  public static double stratifiedHalfAngle(double liquidHoldup) {
    double holdup = Math.max(0.0, Math.min(1.0, liquidHoldup));
    if (holdup <= 0.0) {
      return 0.0;
    }
    if (holdup >= 1.0) {
      return Math.PI;
    }
    double delta = Math.PI * holdup
        + Math.cbrt(1.5 * Math.PI) * (1.0 - 2.0 * holdup + Math.cbrt(holdup) - Math.cbrt(1.0 - holdup));
    for (int iteration = 0; iteration < 8; iteration++) {
      double residual = delta - Math.sin(delta) * Math.cos(delta) - Math.PI * holdup;
      double slope = 1.0 - Math.cos(2.0 * delta);
      if (Math.abs(slope) < 1.0e-12) {
        break;
      }
      double next = Math.max(1.0e-6, Math.min(Math.PI - 1.0e-6, delta - residual / slope));
      if (Math.abs(next - delta) < 1.0e-12) {
        return next;
      }
      delta = next;
    }
    return delta;
  }

  /**
   * Cubic smooth step.
   *
   * @param x argument
   * @return zero below zero, one above one, and {@code x^2 (3 - 2 x)} between
   */
  public static double smoothStep(double x) {
    double clipped = Math.max(0.0, Math.min(1.0, x));
    return clipped * clipped * (3.0 - 2.0 * clipped);
  }

  /**
   * Bendiksen (1984) distribution parameter of a slug bubble.
   *
   * @param mixtureFroude mixture velocity divided by {@code sqrt(g D)}
   * @param sineOfInclination sine of the pipe inclination
   * @return distribution parameter C0
   */
  public static double bendiksenDistributionParameter(double mixtureFroude, double sineOfInclination) {
    if (Math.abs(mixtureFroude) < BENDIKSEN_FROUDE_LIMIT) {
      return 1.05 + 0.15 * sineOfInclination * sineOfInclination;
    }
    return 1.2;
  }

  /**
   * Whether the horizontal part of the Bendiksen (1984) drift velocity applies.
   *
   * @param mixtureFroude mixture velocity divided by {@code sqrt(g D)}
   * @return true below the critical Froude number of 3.5
   */
  public static boolean hasHorizontalDrift(double mixtureFroude) {
    return Math.abs(mixtureFroude) < BENDIKSEN_FROUDE_LIMIT;
  }

  /**
   * Relative viscosity of an oil-water dispersion.
   *
   * <p>
   * Brinkman (1952): {@code (1 - phi)^-2.5} with {@code phi} the dispersed-phase volume fraction, which is capped so
   * the result stays finite near the inversion point.
   * </p>
   *
   * @param dispersedFraction volume fraction of the dispersed liquid in the liquid mixture
   * @param maximumDispersedFraction cap on the dispersed fraction
   * @return viscosity of the dispersion divided by the viscosity of the continuous liquid
   */
  public static double brinkmanRelativeViscosity(double dispersedFraction, double maximumDispersedFraction) {
    double phi = Math.max(0.0, Math.min(dispersedFraction, maximumDispersedFraction));
    return Math.pow(1.0 - phi, -2.5);
  }
}
