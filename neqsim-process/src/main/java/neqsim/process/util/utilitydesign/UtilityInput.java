package neqsim.process.util.utilitydesign;

import java.util.Map;

/**
 * Shared input checks and result fields of the utility models.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class UtilityInput {
  /** Not used, all methods are static. */
  private UtilityInput() {
  }

  /**
   * Checks an efficiency.
   *
   * @param name input name for the message
   * @param value efficiency
   * @return the same value
   * @throws IllegalArgumentException when the value is not above 0 and up to 1
   */
  static double fraction(String name, double value) {
    if (!(value > 0.0) || value > 1.0) {
      throw new IllegalArgumentException(name + " must be a fraction above 0 and up to 1, got " + value
          + (value > 1.0 && value <= 100.0 ? ". Did you mean " + value / 100.0 + "?" : ""));
    }
    return value;
  }

  /**
   * Checks a number that must be above zero.
   *
   * @param name input name for the message
   * @param value input value
   * @return the same value
   * @throws IllegalArgumentException when the value is not a number above zero
   */
  static double positive(String name, double value) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be a number above zero, got " + value);
    }
    return value;
  }

  /**
   * Adds the CO2 from electricity, or says why it is missing.
   *
   * @param results result map
   * @param tonnePerYear CO2 in tonne per year
   * @param gridFactor emission factor in kg/kWh, or NaN when it is not given
   */
  static void putCo2(Map<String, Object> results, double tonnePerYear, double gridFactor) {
    if (Double.isNaN(gridFactor)) {
      results.put("co2Basis", "Not calculated. Give co2GridFactorKgPerKWh for the electricity");
    } else {
      results.put("co2_tonne_per_year", tonnePerYear);
      results.put("co2Basis", "Electricity with " + gridFactor + " kg/kWh");
    }
  }
}
