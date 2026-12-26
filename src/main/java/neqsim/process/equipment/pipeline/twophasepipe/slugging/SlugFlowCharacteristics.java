package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import java.io.Serializable;

/**
 * Unit-cell estimate of hydrodynamic slug flow from the local superficial velocities.
 *
 * <p>
 * The transient solver resolves terrain and riser-induced slugs on its mesh but treats hydrodynamic slug flow as an
 * averaged regime. This class gives the statistics of the individual slugs in such a cell from published correlations:
 * </p>
 * <ul>
 * <li>slug translational velocity from Bendiksen (1984), {@code C0 j + U0};</li>
 * <li>liquid holdup of the slug body from Gregory, Nicholson and Aziz (1978);</li>
 * <li>slug frequency from Gregory and Scott (1969) for a horizontal pipe; for an upward pipe it is multiplied by the
 * inclination factor of Zabaras (2000) divided by its horizontal value, for inclinations up to 11 degrees;</li>
 * <li>mean liquid holdup from the slug-unit gas balance of Taitel and Barnea (1990), with the gas in the slug body
 * moving at the mixture velocity.</li>
 * </ul>
 *
 * <p>
 * Against the horizontal air-water measurements of Mohmmed et al. (2018) in a 74 mm pipe, the translational velocity is
 * within 20 % for 14 of 15 points (mean absolute error 11 %) and the frequency within 30 % for 27 of 30 points (mean
 * absolute error 20 %). The slug lengths of that 8 m test section are 3 to 14 diameters and are not reproduced by any
 * developed-slug length; this class therefore reports the slug-unit length, which follows from velocity and frequency,
 * and not a slug-body length.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SlugFlowCharacteristics implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Mixture velocity scale of the Gregory, Nicholson and Aziz (1978) slug-body holdup, in m/s. */
  private static final double GREGORY_VELOCITY = 8.66;
  /** Exponent of the Gregory, Nicholson and Aziz (1978) slug-body holdup. */
  private static final double GREGORY_EXPONENT = 1.39;
  /** Coefficient of the Gregory and Scott (1969) slug frequency. */
  private static final double GREGORY_SCOTT_COEFFICIENT = 0.0226;
  /** Velocity-squared constant of the Gregory and Scott (1969) slug frequency, in m2/s2. */
  private static final double GREGORY_SCOTT_VELOCITY_SQUARED = 19.75;
  /** Exponent of the Gregory and Scott (1969) slug frequency. */
  private static final double GREGORY_SCOTT_EXPONENT = 1.2;
  /** Largest upward inclination covered by the Zabaras (2000) frequency factor, in rad. */
  private static final double ZABARAS_MAXIMUM_INCLINATION = Math.toRadians(11.0);

  private final double mixtureVelocity;
  private final double translationalVelocity;
  private final double distributionParameter;
  private final double driftVelocity;
  private final double slugBodyHoldup;
  private final double meanLiquidHoldup;
  private final double slugFrequency;

  /**
   * Store one estimate.
   *
   * @param mixtureVelocity mixture velocity in m/s
   * @param translationalVelocity slug translational velocity in m/s
   * @param distributionParameter distribution parameter C0
   * @param driftVelocity drift velocity U0 in m/s
   * @param slugBodyHoldup liquid holdup of the slug body
   * @param meanLiquidHoldup mean liquid holdup of the slug unit
   * @param slugFrequency slug frequency in 1/s
   */
  private SlugFlowCharacteristics(double mixtureVelocity, double translationalVelocity, double distributionParameter,
      double driftVelocity, double slugBodyHoldup, double meanLiquidHoldup, double slugFrequency) {
    this.mixtureVelocity = mixtureVelocity;
    this.translationalVelocity = translationalVelocity;
    this.distributionParameter = distributionParameter;
    this.driftVelocity = driftVelocity;
    this.slugBodyHoldup = slugBodyHoldup;
    this.meanLiquidHoldup = meanLiquidHoldup;
    this.slugFrequency = slugFrequency;
  }

  /**
   * Estimate slug-flow characteristics for co-current flow.
   *
   * @param gasSuperficialVelocity gas superficial velocity at local conditions in m/s, positive
   * @param liquidSuperficialVelocity liquid superficial velocity in m/s, positive
   * @param diameterM internal diameter in m
   * @param inclinationRad pipe inclination from horizontal in rad, positive upward in the flow direction, from -pi/2 to
   * pi/2
   * @return the estimate
   * @throws IllegalArgumentException if a velocity or the diameter is not positive and finite, or the inclination is
   * outside -pi/2 to pi/2
   */
  public static SlugFlowCharacteristics estimate(double gasSuperficialVelocity, double liquidSuperficialVelocity,
      double diameterM, double inclinationRad) {
    requirePositive(gasSuperficialVelocity, "gas superficial velocity");
    requirePositive(liquidSuperficialVelocity, "liquid superficial velocity");
    requirePositive(diameterM, "diameter");
    if (!(Math.abs(inclinationRad) <= 0.5 * Math.PI + 1.0e-12)) {
      throw new IllegalArgumentException("inclination must be between -pi/2 and pi/2");
    }
    double gravity = SlugFlowClosures.GRAVITY;
    double mixture = gasSuperficialVelocity + liquidSuperficialVelocity;
    double scale = Math.sqrt(gravity * diameterM);
    double froude = mixture / scale;
    double sine = Math.sin(inclinationRad);
    double distribution = SlugFlowClosures.bendiksenDistributionParameter(froude, sine);
    double drift = 0.35 * scale * sine;
    if (SlugFlowClosures.hasHorizontalDrift(froude)) {
      double horizontal = 0.54 * scale * Math.cos(inclinationRad);
      // On a down slope the bubble drifts up the slope only while it then travels against the flow; a faster flow
      // turns the bubble, which then drifts with the flow (Bendiksen, 1984).
      boolean againstFlow = sine < 0.0 && distribution * mixture + drift - horizontal < 0.0;
      drift += againstFlow ? -horizontal : horizontal;
    }
    double translational = distribution * mixture + drift;
    double bodyHoldup = 1.0 / (1.0 + Math.pow(mixture / GREGORY_VELOCITY, GREGORY_EXPONENT));
    double meanHoldup = Double.NaN;
    if (translational > 0.0) {
      meanHoldup = (translational * bodyHoldup + mixture * (1.0 - bodyHoldup) - gasSuperficialVelocity) / translational;
      meanHoldup = Math.max(0.0, Math.min(1.0, meanHoldup));
    }
    double frequency = GREGORY_SCOTT_COEFFICIENT * Math.pow(
        liquidSuperficialVelocity / (gravity * diameterM) * (GREGORY_SCOTT_VELOCITY_SQUARED / mixture + mixture),
        GREGORY_SCOTT_EXPONENT);
    if (inclinationRad > 0.0) {
      double angle = Math.min(inclinationRad, ZABARAS_MAXIMUM_INCLINATION);
      frequency *= (0.836 + 2.75 * Math.pow(Math.sin(angle), 0.25)) / 0.836;
    }
    return new SlugFlowCharacteristics(mixture, translational, distribution, drift, bodyHoldup, meanHoldup, frequency);
  }

  /**
   * Reject a value that is not positive and finite.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is not positive and finite
   */
  private static void requirePositive(double value, String name) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be positive and finite");
    }
  }

  /** @return mixture velocity in m/s */
  public double getMixtureVelocity() {
    return mixtureVelocity;
  }

  /** @return translational velocity of the slug front and tail in m/s */
  public double getTranslationalVelocity() {
    return translationalVelocity;
  }

  /** @return Bendiksen distribution parameter C0 */
  public double getDistributionParameter() {
    return distributionParameter;
  }

  /** @return Bendiksen drift velocity U0 in m/s; negative when the bubble drifts against the flow */
  public double getDriftVelocity() {
    return driftVelocity;
  }

  /** @return liquid holdup of the slug body */
  public double getSlugBodyHoldup() {
    return slugBodyHoldup;
  }

  /** @return mean liquid holdup of the slug unit, or NaN when the bubble does not move with the flow */
  public double getMeanLiquidHoldup() {
    return meanLiquidHoldup;
  }

  /** @return slug frequency in 1/s */
  public double getSlugFrequency() {
    return slugFrequency;
  }

  /** @return mean time between slugs in s */
  public double getSlugPeriod() {
    return 1.0 / slugFrequency;
  }

  /** @return length of one slug unit (slug body plus bubble) in m, or NaN when the bubble does not move downstream */
  public double getSlugUnitLength() {
    return translationalVelocity > 0.0 ? translationalVelocity / slugFrequency : Double.NaN;
  }
}
