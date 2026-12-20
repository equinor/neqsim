package neqsim.thermo.component;

/**
 * High-temperature ideal-gas properties of common combustion species. Coefficients A through E are from the NIST
 * Chemistry WebBook, SRD 69, gas-phase Shomate fits to Chase, NIST-JANAF Thermochemical Tables (1998). The first and
 * second arrays are the two relevant Shomate intervals. The third identifies the unmodified NeqSim database polynomial.
 * This guard preserves user coefficients, including custom database entries.
 *
 * <p>
 * The joins use a linear correction that decays to zero over 200 K at the first join and 100 K at the tabulated switch.
 * This is a numerical continuity convention, not part of the NIST fit. Integrate the same correction in H and S. Only
 * differences of primitives are used so that the NeqSim reference states survive.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
enum CombustionGasCaloric {
  NITROGEN(2000.0, new double[] {19.50583, 19.88705, -8.598535, 1.369784, 0.527601},
      new double[] {35.51872, 1.128728, -0.196103, 0.014662, -4.55376},
      new double[] {29.3824747474747, -0.0030260473322971, 5.771148989898619e-06, 4.686124061124461e-09,
          -4.086538461538615e-12}),
  OXYGEN(2000.0, new double[] {30.03235, 8.772972, -3.988133, 0.788313, -0.741599},
      new double[] {20.91111, 10.72071, -2.020498, 0.146449, 9.245722},
      new double[] {30.17982, -0.014915316, 5.4706e-05, -4.89e-08, 1.488206e-11}),
  CO2(1200.0, new double[] {24.99735, 55.18696, -33.69137, 7.948387, -0.136638},
      new double[] {58.16639, 2.720074, -0.492289, 0.038844, -6.447293},
      new double[] {18.58302105174049, 0.0823796345114741, -7.930390038368174e-05, 4.222181385638e-08,
          -9.577100164048893e-12}),
  WATER(1700.0, new double[] {30.092, 6.832514, 6.793435, -2.53448, 0.082139},
      new double[] {41.96426, 8.622053, -1.49978, 0.098119, -11.15764},
      new double[] {36.54003, -0.034802404, 0.000116811, -1.3e-07, 5.254448e-11});

  static final double START = 800.0;
  private static final double LIMIT = 6000.0;
  private final double split;
  private final double[] first;
  private final double[] second;
  private final double[] original;
  private final double firstOffset;
  private final double secondOffset;

  /**
   * Sets up the two reference intervals and their heat capacity joins.
   *
   * @param split switch temperature in K
   * @param first lower Shomate coefficients
   * @param second upper Shomate coefficients
   * @param original legacy database coefficients
   */
  CombustionGasCaloric(double split, double[] first, double[] second, double[] original) {
    this.split = split;
    this.first = first;
    this.second = second;
    this.original = original;
    double legacy = original[0]
        + START * (original[1] + START * (original[2] + START * (original[3] + START * original[4])));
    firstOffset = legacy - capacity(first, START);
    secondOffset = capacity(first, split) - capacity(second, split);
  }

  /**
   * Matches only the standard component with its original heat capacity coefficients.
   *
   * @param component component to check
   * @return matching fit, or null to retain the legacy polynomial
   */
  static CombustionGasCaloric match(ComponentInterface component) {
    CombustionGasCaloric fit;
    switch (component.getComponentName()) {
    case "nitrogen":
      fit = NITROGEN;
      break;
    case "oxygen":
      fit = OXYGEN;
      break;
    case "CO2":
      fit = CO2;
      break;
    case "water":
      fit = WATER;
      break;
    default:
      return null;
    }
    double[] a = fit.original;
    return Double.compare(component.getCpA(), a[0]) == 0 && Double.compare(component.getCpB(), a[1]) == 0
        && Double.compare(component.getCpC(), a[2]) == 0 && Double.compare(component.getCpD(), a[3]) == 0
        && Double.compare(component.getCpE(), a[4]) == 0 ? fit : null;
  }

  /**
   * Computes the ideal heat capacity with continuous joins and constant extension beyond the last fit.
   *
   * @param temperature temperature in K above 800 K
   * @return heat capacity in J/(mol K)
   */
  double cp(double temperature) {
    if (temperature <= split) {
      return capacity(first, temperature) + firstOffset * Math.max(0.0, 1.0 - (temperature - START) / 200.0);
    }
    return capacity(second, Math.min(temperature, LIMIT))
        + secondOffset * Math.max(0.0, 1.0 - (temperature - split) / 100.0);
  }

  /**
   * Evaluates the Shomate heat capacity with reduced temperature t = T/1000.
   *
   * @param a coefficients A through E
   * @param temperature temperature in K
   * @return heat capacity in J/(mol K)
   */
  private static double capacity(double[] a, double temperature) {
    double t = temperature / 1000.0;
    return a[0] + t * (a[1] + t * (a[2] + t * a[3])) + a[4] / (t * t);
  }

  /**
   * Integrates Cp or Cp/T across all intervening ranges from 800 K.
   *
   * @param temperature target temperature in K
   * @param entropy true to integrate Cp/T
   * @return sensible change in J/mol or J/(mol K)
   */
  double change(double temperature, boolean entropy) {
    double sum = interval(first, START, Math.min(temperature, split), firstOffset, 200.0, entropy);
    if (temperature > split) {
      sum += interval(second, split, Math.min(temperature, LIMIT), secondOffset, 100.0, entropy);
    }
    if (temperature > LIMIT) {
      sum += capacity(second, LIMIT) * (entropy ? Math.log(temperature / LIMIT) : temperature - LIMIT);
    }
    return sum;
  }

  /**
   * Adds the exact integral of offset times (1 - (T - start)/width) over the initial join only.
   *
   * @param a Shomate coefficients
   * @param start lower temperature in K
   * @param end upper temperature in K
   * @param offset heat capacity mismatch at the join in J/(mol K)
   * @param width length of the join in K
   * @param entropy true to integrate Cp/T
   * @return integral in J/mol or J/(mol K)
   */
  private static double interval(double[] a, double start, double end, double offset, double width, boolean entropy) {
    double span = Math.min(width, end - start);
    double correction = entropy ? ((start + width) * Math.log1p(span / start) - span) / width
        : span * (1.0 - 0.5 * span / width);
    return primitive(a, end / 1000.0, entropy) - primitive(a, start / 1000.0, entropy) + offset * correction;
  }

  /**
   * Shomate primitives without the additive reference constants. Enthalpy requires the factor dT/dt = 1000.
   *
   * @param a Shomate coefficients
   * @param t temperature divided by 1000 K
   * @param entropy true for entropy
   * @return primitive in J/mol or J/(mol K)
   */
  private static double primitive(double[] a, double t, boolean entropy) {
    if (entropy) {
      return a[0] * Math.log(t) + t * (a[1] + t * (a[2] / 2.0 + t * a[3] / 3.0)) - a[4] / (2.0 * t * t);
    }
    return 1000.0 * (t * (a[0] + t * (a[1] / 2.0 + t * (a[2] / 3.0 + t * a[3] / 4.0))) - a[4] / t);
  }
}
