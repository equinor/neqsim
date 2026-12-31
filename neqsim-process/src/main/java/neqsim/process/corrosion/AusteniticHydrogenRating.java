package neqsim.process.corrosion;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Screening of embrittlement of austenitic stainless steel in hydrogen gas near ambient temperature.
 *
 * <p>
 * The rules for carbon steel use the yield strength and the ASME B31.12 performance factor. They do not fit austenitic
 * stainless steel, which loses ductility for another reason: plastic strain can change the austenite to martensite,
 * which is less resistant to hydrogen. More nickel makes the austenite more stable. The rating therefore depends on the
 * grade and the temperature:
 * </p>
 * <ul>
 * <li>Type 316 is "Low". Annealed 316 shows little or no loss of ductility in hydrogen at room temperature.</li>
 * <li>Other grades, such as 304, 321 and 347, are "Medium" and from 50 bar "High". Some heats lose more than half of
 * the reduction of area at 690 bar, and notched specimens of 304 lose up to half of their ductility.</li>
 * <li>Below 0 °C the rating is one level higher, because the loss of ductility is largest near 200 K (-73 °C).</li>
 * </ul>
 *
 * <p>
 * The observations are from Sandia, Technical Reference for Hydrogen Compatibility of Materials (SAND2012-7321,
 * sections 2101 and 2103) and its section 2104 of 2008. The levels and their limits of 1 bar, 50 bar and 0 °C are
 * choices in NeqSim, not values from a standard. Alloys with more nickel, such as 904L and 6Mo, get the rating of the
 * other grades, because no data for them was used.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class AusteniticHydrogenRating {
  /** Material type of 300 series steel in {@link NelsonCurveAssessment}. */
  private static final String AUSTENITIC_TYPE = "austenitic_ss";
  /** Type 316 by AISI, UNS or EN number: 1.4401, 1.4404, 1.4435 and 1.4571. */
  private static final Pattern TYPE_316 = Pattern.compile("(?<!\\d)316|1\\.(?:4401|4404|4435|4571)(?!\\d)");
  /** Grades with less nickel. A name such as 304/316 gets the rating of the weaker steel. */
  private static final Pattern LOWER_NICKEL = Pattern
      .compile("(?<!\\d)(?:304|321|347)|1\\.(?:4301|4306|4307|4541|4550)(?!\\d)");
  /** Hydrogen partial pressure in bar where the grades with less nickel become "Medium". */
  private static final double MEDIUM_PRESSURE_BAR = 1.0;
  /** Hydrogen partial pressure in bar where the grades with less nickel become "High". */
  private static final double HIGH_PRESSURE_BAR = 50.0;
  /** Temperature in °C below which the rating is one level higher. */
  static final double COLD_LIMIT_C = 0.0;

  /**
   * Prevents construction of a utility class.
   */
  private AusteniticHydrogenRating() {
  }

  /**
   * Tells whether austenitic stainless steel carries the load. A clad carbon steel is not austenitic here, because
   * hydrogen goes through the cladding and reaches the steel behind it.
   *
   * @param grade material name, or null
   * @return true for 300 series steel, 904L and 6Mo without another steel in the name
   */
  static boolean isAustenitic(String grade) {
    String steelType = NelsonCurveAssessment.findMaterialType(grade);
    if (steelType != null) {
      return AUSTENITIC_TYPE.equals(steelType);
    }
    SourServiceLimits.AlloyFamily family = SourServiceLimits.familyOf(grade);
    return family == SourServiceLimits.AlloyFamily.SUPER_AUSTENITIC_6MO
        || family == SourServiceLimits.AlloyFamily.ALLOY_904L;
  }

  /**
   * Tells whether the steel is type 316, which is the most resistant of the common grades.
   *
   * @param grade material name
   * @return true for type 316 when no grade with less nickel is in the name
   */
  static boolean isType316(String grade) {
    String name = grade.toUpperCase(Locale.ROOT);
    return TYPE_316.matcher(name).find() && !LOWER_NICKEL.matcher(name).find();
  }

  /**
   * Rates the embrittlement risk without the effect of cyclic load.
   *
   * @param grade material name of an austenitic steel
   * @param hydrogenPressureBar hydrogen partial pressure in bar, at least the negligible pressure
   * @param temperatureC lowest known temperature in °C
   * @return "Low", "Medium" or "High"
   */
  static String rate(String grade, double hydrogenPressureBar, double temperatureC) {
    int level = 0;
    if (!isType316(grade) && hydrogenPressureBar >= MEDIUM_PRESSURE_BAR) {
      level = hydrogenPressureBar >= HIGH_PRESSURE_BAR ? 2 : 1;
    }
    if (temperatureC < COLD_LIMIT_C) {
      level++;
    }
    if (level == 0) {
      return "Low";
    }
    return level == 1 ? "Medium" : "High";
  }
}
