/*
 * TimeUnit.java
 *
 * Created on 25. januar 2002, 20:23
 */

package neqsim.util.unit;

import java.util.Locale;
import neqsim.util.exception.InvalidInputException;

/**
 * TimeUnit class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class TimeUnit extends neqsim.util.unit.BaseUnit implements LinearScaleUnit {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  private static final String[] ALLOWED_UNITS = {"s", "sec", "second", "min", "minute", "h", "hr", "hour", "d", "day"};

  /**
   * Constructor for TimeUnit.
   *
   * @param value Numeric value
   * @param unit Name of unit
   */
  public TimeUnit(double value, String unit) {
    super(value, normalizeUnit(unit));
  }

  /** {@inheritDoc} */
  @Override
  public String[] getAllowedUnits() {
    return ALLOWED_UNITS.clone();
  }

  /** {@inheritDoc} */
  @Override
  public void validateAllowedUnit(String unit) {
    super.validateAllowedUnit(normalizeUnit(unit));
  }

  /** {@inheritDoc} */
  @Override
  public String getSIUnit() {
    return "s";
  }

  /** {@inheritDoc} */
  @Override
  public double getConversionFactor(String unit) {
    unit = normalizeUnit(unit);
    if ("s".equals(unit) || "sec".equals(unit) || "second".equals(unit)) {
      return 1.0;
    } else if ("min".equals(unit) || "minute".equals(unit)) {
      return 60.0;
    } else if ("h".equals(unit) || "hr".equals(unit) || "hour".equals(unit)) {
      return 3600.0;
    } else if ("d".equals(unit) || "day".equals(unit)) {
      return 86400.0;
    }

    throw new IllegalArgumentException(
        new InvalidInputException(this, "getConversionFactor", unit, "unit not supported"));
  }

  /**
   * Get the SI value (seconds) of the current time.
   *
   * <p>
   * Converts the stored value and unit to SI (seconds). Supported input units: s, sec, second, min, minute, h, hr,
   * hour, d, day.
   * </p>
   */
  @Override
  public double getSIvalue() {
    return invalue * getConversionFactor(inunit);
  }

  /**
   * Convert a time value between supported units.
   *
   * <p>
   * Static convenience method for converting between any two supported units. Supported units: s, sec, second, min,
   * minute, h, hr, hour, d, day. Examples:
   * </p>
   * <ul>
   * <li>TimeUnit.convert(60, "min", "h") = 1.0</li>
   * <li>TimeUnit.convert(2, "h", "min") = 120</li>
   * <li>TimeUnit.convert(1, "d", "s") = 86400</li>
   * </ul>
   *
   * @param value value to convert
   * @param unit source unit name
   * @param toUnit target unit name
   * @return converted value
   * @throws RuntimeException if either unit is not supported
   */
  public static double convert(double value, String unit, String toUnit) {
    return new TimeUnit(value, unit).getValue(toUnit);
  }

  /**
   * Normalize the case of time-unit names.
   *
   * @param unit time unit
   * @return canonical time unit
   */
  private static String normalizeUnit(String unit) {
    Unit.validateUnitInput(unit, "unit");
    return unit.toLowerCase(Locale.ROOT);
  }
}
