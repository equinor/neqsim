package neqsim.thermo.util.readwrite;

import java.util.ArrayList;
import java.util.List;

/**
 * Unit systems accepted in an Eclipse E300 fluid deck, with the conversion of each deck quantity to the metric units
 * used by the E300 reader (K, bara and m3/kmol).
 *
 * <p>
 * An E300 deck states its unit system with a keyword on a line of its own. The numbers in the deck carry no units, so a
 * deck in FIELD units that is read as metric gives critical temperatures 1.8 times and critical pressures 14.5 times
 * too high, but still a flash result that can look possible. The reader therefore converts with this class directly
 * after parsing and then compares the values with the component database.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
enum E300UnitSystem {
  /** Temperatures in K, pressures in bara and molar volumes in m3/kmol. */
  METRIC(1.0, 1.0, 1.0),

  /** Temperatures in degrees Rankine, pressures in psia and molar volumes in ft3/lb-mole. */
  FIELD(1.0 / 1.8, 0.0689475729, 0.028316846592 / 0.45359237);

  /**
   * Largest accepted ratio between a deck critical temperature and the database value. It is the geometric middle
   * between a correct value (ratio 1) and one in degrees Rankine read as K (ratio 1.8), so tuned values pass.
   */
  private static final double MAX_TEMPERATURE_RATIO = Math.sqrt(1.8);

  /**
   * Largest accepted ratio between a deck critical pressure and the database value: the geometric middle between a
   * correct value (ratio 1) and one in psia read as bara (ratio 14.5).
   */
  private static final double MAX_PRESSURE_RATIO = Math.sqrt(14.5);

  /** Factor from the absolute temperature unit of the deck to K. */
  private final double kelvinPerUnit;

  /** Factor from the absolute pressure unit of the deck to bara. */
  private final double baraPerUnit;

  /** Factor from the molar volume unit of the deck to m3/kmol. */
  private final double cubicMetrePerKmolPerUnit;

  /**
   * Creates a unit system from its conversion factors.
   *
   * @param kelvinPerUnit factor from the deck temperature unit to K
   * @param baraPerUnit factor from the deck pressure unit to bara
   * @param cubicMetrePerKmolPerUnit factor from the deck molar volume unit to m3/kmol
   */
  E300UnitSystem(double kelvinPerUnit, double baraPerUnit, double cubicMetrePerKmolPerUnit) {
    this.kelvinPerUnit = kelvinPerUnit;
    this.baraPerUnit = baraPerUnit;
    this.cubicMetrePerKmolPerUnit = cubicMetrePerKmolPerUnit;
  }

  /**
   * Updates the declared unit system from one line of the deck.
   *
   * <p>
   * The line counts as a unit declaration only when the keyword stands alone, apart from a comment or a slash. A title
   * that merely starts with the word FIELD is therefore not a declaration.
   * </p>
   *
   * @param line line of the deck
   * @param declared unit system declared earlier in the deck, or null when there is none
   * @return the unit system of this line, or {@code declared} when the line is not a unit declaration
   * @throws IllegalArgumentException if the unit system is not supported or contradicts an earlier declaration
   */
  static E300UnitSystem update(String line, E300UnitSystem declared) {
    int comment = line.indexOf("--");
    String keyword = (comment >= 0 ? line.substring(0, comment) : line).replace('/', ' ').trim();
    E300UnitSystem found;
    switch (keyword) {
    case "METRIC":
      found = METRIC;
      break;
    case "FIELD":
      found = FIELD;
      break;
    case "LAB":
    case "PVT-M":
      throw new IllegalArgumentException(
          "E300 unit system " + keyword + " is not supported. Export the deck in METRIC or FIELD units");
    default:
      return declared;
    }
    if (declared != null && declared != found) {
      throw new IllegalArgumentException("The deck declares both " + declared + " and " + found + " units");
    }
    return found;
  }

  /**
   * Gives the unit system to use for a deck. A deck without a unit keyword is read as metric, as NeqSim always did.
   *
   * @param declared declared unit system, or null when the deck has no unit keyword
   * @return the declared unit system, or {@link #METRIC}
   */
  static E300UnitSystem orMetric(E300UnitSystem declared) {
    return declared == null ? METRIC : declared;
  }

  /**
   * Converts absolute temperatures (TCRIT and TBOIL).
   *
   * @param values temperatures in the unit of the deck
   * @return temperatures in K, in the same order
   */
  ArrayList<Double> toKelvin(List<Double> values) {
    return scale(values, kelvinPerUnit);
  }

  /**
   * Converts absolute pressures (PCRIT).
   *
   * @param values pressures in the unit of the deck
   * @return pressures in bara, in the same order
   */
  ArrayList<Double> toBara(List<Double> values) {
    return scale(values, baraPerUnit);
  }

  /**
   * Converts molar volumes (VCRIT and VCRITVIS).
   *
   * @param values molar volumes in the unit of the deck
   * @return molar volumes in m3/kmol, in the same order
   */
  ArrayList<Double> toCubicMetrePerKmol(List<Double> values) {
    return scale(values, cubicMetrePerKmolPerUnit);
  }

  /**
   * Stops the import when the critical point of a known component cannot be in the declared units.
   *
   * <p>
   * Only components found in the database are checked, because the critical point of a pseudo-component is not known.
   * The limits lie halfway, on a logarithmic scale, between a correct value and a value in the wrong unit. A tuned
   * value passes, while a deck with a wrong or missing unit keyword is found.
   * </p>
   *
   * @param component component name
   * @param temperature critical temperature from the deck, converted to K
   * @param pressure critical pressure from the deck, converted to bara
   * @param databaseTemperature critical temperature in the component database [K]
   * @param databasePressure critical pressure in the component database [bara]
   * @throws IllegalArgumentException if a value is too far from the database value
   */
  void checkCriticalProperties(String component, double temperature, double pressure, double databaseTemperature,
      double databasePressure) {
    checkRatio("TCRIT", "K", component, temperature, databaseTemperature, MAX_TEMPERATURE_RATIO);
    checkRatio("PCRIT", "bara", component, pressure, databasePressure, MAX_PRESSURE_RATIO);
  }

  /**
   * Compares one converted value with its database value.
   *
   * @param keyword deck keyword of the value
   * @param unit unit after conversion
   * @param component component name
   * @param value value from the deck after conversion
   * @param reference database value; the check is skipped when it is not positive
   * @param maxRatio largest accepted ratio, in either direction
   * @throws IllegalArgumentException if the ratio is outside the limits or not a number
   */
  private void checkRatio(String keyword, String unit, String component, double value, double reference,
      double maxRatio) {
    if (!(reference > 0.0)) {
      return;
    }
    double ratio = value / reference;
    // Written so that NaN also fails.
    if (!(ratio <= maxRatio && ratio >= 1.0 / maxRatio)) {
      throw new IllegalArgumentException(keyword + " of " + component + " is " + value + " " + unit
          + " when the deck is read in " + this + " units, but the component database has " + reference + " " + unit
          + ". Check that the unit keyword (METRIC or FIELD) matches the numbers in the deck");
    }
  }

  /**
   * Multiplies all values by a factor.
   *
   * @param values values to convert
   * @param factor conversion factor
   * @return converted values in a new list
   */
  private static ArrayList<Double> scale(List<Double> values, double factor) {
    ArrayList<Double> converted = new ArrayList<Double>(values.size());
    for (Double value : values) {
      converted.add(value * factor);
    }
    return converted;
  }
}
