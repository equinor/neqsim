/*
 * LengthUnit.java
 *
 * Created on 25. januar 2002, 20:23
 */

package neqsim.util.unit;

import java.util.Locale;
import neqsim.util.exception.InvalidInputException;

/**
 * LengthUnit class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class LengthUnit extends neqsim.util.unit.BaseUnit implements LinearScaleUnit {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  private static final String[] ALLOWED_UNITS = {"m", "meter", "metre", "cm", "mm", "km", "in", "inch", "ft", "feet",
      "mi", "mile"};

  /**
   * Constructor for LengthUnit.
   *
   * @param value Numeric value
   * @param unit Name of unit
   */
  public LengthUnit(double value, String unit) {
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
    return "m";
  }

  /** {@inheritDoc} */
  @Override
  public double getConversionFactor(String unit) {
    unit = normalizeUnit(unit);
    if ("m".equals(unit) || "meter".equals(unit) || "metre".equals(unit)) {
      return 1.0;
    } else if ("cm".equals(unit)) {
      return 1.0e-2;
    } else if ("mm".equals(unit)) {
      return 1.0e-3;
    } else if ("km".equals(unit)) {
      return 1.0e3;
    } else if ("in".equals(unit) || "inch".equals(unit)) {
      return 0.0254;
    } else if ("ft".equals(unit) || "feet".equals(unit)) {
      return 0.3048;
    } else if ("mi".equals(unit) || "mile".equals(unit)) {
      return 1609.344;
    }

    throw new IllegalArgumentException(
        new InvalidInputException(this, "getConversionFactor", unit, "unit not supported"));
  }

  /**
   * Get the SI value (meters) of the current length.
   *
   * <p>
   * Converts the stored value and unit to SI (meters). Supported input units: m, meter, metre, cm, mm, km, in, inch,
   * ft, feet, mi, mile.
   * </p>
   */
  @Override
  public double getSIvalue() {
    return invalue * getConversionFactor(inunit);
  }

  /**
   * Convert a length value between supported units.
   *
   * <p>
   * Static convenience method for converting between any two supported units. Supported units: m, meter, metre, cm, mm,
   * km, in, inch, ft, feet, mi, mile. Examples:
   * <ul>
   * <li>LengthUnit.convert(100, "cm", "m") = 1.0</li>
   * <li>LengthUnit.convert(5280, "ft", "km") = 1.60934</li>
   * </ul>
   *
   * @param value value to convert
   * @param unit source unit name
   * @param toUnit target unit name
   * @return converted value
   * @throws RuntimeException if either unit is not supported
   */
  public static double convert(double value, String unit, String toUnit) {
    return new LengthUnit(value, unit).getValue(toUnit);
  }

  /**
   * Normalize the case of supported length-unit names.
   *
   * @param unit length unit
   * @return canonical length unit
   */
  private static String normalizeUnit(String unit) {
    Unit.validateUnitInput(unit, "unit");
    if ("mm".equalsIgnoreCase(unit)) {
      return unit;
    }
    return unit.toLowerCase(Locale.ROOT);
  }
}
