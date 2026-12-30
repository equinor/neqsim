package neqsim.process.equipment.pipeline;

/**
 * Liquid holdup of the modified Hagedorn and Brown method for vertical wells.
 *
 * <p>
 * The three charts of Hagedorn and Brown (1965) are read with the polynomials in Guo, Lyons and Ghalambor, Petroleum
 * Production Engineering (2007). In bubble flow the holdup of Griffith is used, as in the modified method.
 * </p>
 *
 * @author NeqSim development team
 * @version 1.0
 */
final class HagedornBrownHoldup {

  /** Acceleration of gravity in m/s2. */
  private static final double GRAVITY = 9.80665;

  /** Rise velocity of bubbles in the Griffith correlation, 0.8 ft/s, in m/s. */
  private static final double BUBBLE_VELOCITY = 0.244;

  /** Private constructor for utility class. */
  private HagedornBrownHoldup() {
  }

  /**
   * Calculates the liquid holdup for flow with both gas and liquid.
   *
   * @param liquidVelocity superficial liquid velocity in m/s, above zero
   * @param gasVelocity superficial gas velocity in m/s, above zero
   * @param liquidDensity liquid density in kg/m3
   * @param liquidViscosity liquid viscosity in Pa s
   * @param surfaceTension surface tension in N/m
   * @param diameter inner diameter in m
   * @param pressure pressure in bara
   * @return liquid holdup, from the input liquid fraction to one
   */
  static double calculate(double liquidVelocity, double gasVelocity, double liquidDensity, double liquidViscosity,
      double surfaceTension, double diameter, double pressure) {
    double mixtureVelocity = liquidVelocity + gasVelocity;
    double inputFraction = liquidVelocity / mixtureVelocity;
    double bubbleLimit = Math.max(0.13, 1.071 - 0.7277 * mixtureVelocity * mixtureVelocity / diameter);
    double holdup;
    if (1.0 - inputFraction < bubbleLimit) {
      double ratio = 1.0 + mixtureVelocity / BUBBLE_VELOCITY;
      holdup = 1.0 - 0.5 * (ratio - Math.sqrt(ratio * ratio - 4.0 * gasVelocity / BUBBLE_VELOCITY));
    } else {
      double velocityFactor = Math.pow(liquidDensity / (GRAVITY * surfaceTension), 0.25);
      double liquidNumber = liquidVelocity * velocityFactor;
      double gasNumber = gasVelocity * velocityFactor;
      double diameterNumber = diameter * Math.sqrt(liquidDensity * GRAVITY / surfaceTension);
      double viscosityNumber = liquidViscosity
          * Math.pow(GRAVITY / (liquidDensity * surfaceTension * surfaceTension * surfaceTension), 0.25);
      double holdupNumber = liquidNumber * Math.pow(pressure / 1.01325, 0.1) * viscosityCoefficient(viscosityNumber)
          / (Math.pow(gasNumber, 0.575) * diameterNumber);
      double correctionNumber = gasNumber * Math.pow(viscosityNumber, 0.38) / Math.pow(diameterNumber, 2.14);
      holdup = holdupOverCorrection(holdupNumber) * correction(correctionNumber);
    }
    return Math.max(inputFraction, Math.min(1.0, holdup));
  }

  /**
   * Reads the chart for the viscosity number coefficient CNL.
   *
   * @param viscosityNumber liquid viscosity number
   * @return coefficient, constant outside the range of the chart (0.002 to 0.4)
   */
  private static double viscosityCoefficient(double viscosityNumber) {
    double x = Math.log10(Math.max(0.002, Math.min(0.4, viscosityNumber))) + 3.0;
    return Math.pow(10.0, -2.69851 + x * (0.15841 + x * (-0.55100 + x * (0.54785 - 0.12195 * x))));
  }

  /**
   * Reads the chart for holdup divided by the correction factor.
   *
   * @param holdupNumber holdup correlating number
   * @return holdup divided by the correction factor, from 0 to 1
   */
  private static double holdupOverCorrection(double holdupNumber) {
    // The polynomial has its highest value, 0.99, at 3.65. The chart ends at one.
    double x = Math.min(3.65, Math.log10(holdupNumber) + 6.0);
    double value = -0.10307 + x * (0.61777 + x * (-0.63295 + x * (0.29598 - 0.0401 * x)));
    return x <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, value));
  }

  /**
   * Reads the chart for the correction factor.
   *
   * @param number correction number
   * @return factor, one below 0.01 and constant above the end of the chart at 0.089
   */
  private static double correction(double number) {
    if (number <= 0.01) {
      return 1.0;
    }
    double x = Math.min(0.089, number);
    return Math.max(1.0, 0.91163 + x * (-4.82176 + x * (1232.25 + x * (-22253.6 + 116174.3 * x))));
  }
}
