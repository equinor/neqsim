package neqsim.util.unit;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.util.exception.InvalidInputException;

/**
 * PressureUnit class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class PressureUnit extends neqsim.util.unit.BaseUnit implements BiasAdjustedUnit {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  private static final String[] ALLOWED_UNITS = {"bara", "bar", "barg", "psi", "psia", "psig", "Pa", "kPa", "MPa",
      "atm"};

  private static final double PSI_TO_BAR = 0.0689475729317831;

  /**
   * Constructor for PressureUnit.
   *
   * @param value Pressure value
   * @param unit Engineering unit of value
   */
  public PressureUnit(double value, String unit) {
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
    normalizeUnit(unit);
  }

  /**
   * Convert a pressure value to SI unit (Pascals).
   *
   * @param value pressure value
   * @param unit source unit (bara, barg, psi, psia, psig, Pa, kPa, MPa, atm)
   * @return value in Pascals
   * @throws IllegalArgumentException if unit is not supported
   */
  @Override
  public double toSIvalue(double value, String unit) {
    return convertCanonical(value, normalizeUnit(unit), "Pa");
  }

  /**
   * Convert a pressure value from SI unit (Pascals) to specified unit.
   *
   * @param siValue pressure value in Pascals
   * @param unit target unit (bara, barg, psi, psia, psig, Pa, kPa, MPa, atm)
   * @return value in specified unit
   * @throws IllegalArgumentException if unit is not supported
   */
  @Override
  public double fromSIvalue(double siValue, String unit) {
    return convertCanonical(siValue, "Pa", normalizeUnit(unit));
  }

  /** {@inheritDoc} */
  @Override
  public String getSIUnit() {
    return "Pa";
  }

  /** {@inheritDoc} */
  @Override
  public double getSIvalue() {
    return convertCanonical(invalue, inunit, "Pa");
  }

  /** {@inheritDoc} */
  @Override
  public double getValue(String toUnit) {
    return convertCanonical(invalue, inunit, normalizeUnit(toUnit));
  }

  /**
   * Convert a pressure value between supported units.
   *
   * @param value value to convert
   * @param unit source unit
   * @param toUnit target unit
   * @return converted value
   */
  public static double convert(double value, String unit, String toUnit) {
    return new PressureUnit(value, unit).getValue(toUnit);
  }

  /**
   * Resolve a pressure unit name to its canonical spelling.
   *
   * <p>
   * Names match without regard to case, except {@code MPa}: {@code mPa} is millipascal, so case variants are rejected.
   * </p>
   *
   * @param unit pressure unit
   * @return canonical unit name
   * @throws IllegalArgumentException if the unit is null, blank or unsupported
   */
  private static String normalizeUnit(String unit) {
    Unit.validateUnitInput(unit, "unit");
    for (String allowed : ALLOWED_UNITS) {
      if ("MPa".equals(allowed) ? allowed.equals(unit) : allowed.equalsIgnoreCase(unit)) {
        return allowed;
      }
    }
    throw new IllegalArgumentException(
        new InvalidInputException("PressureUnit", "normalizeUnit", unit, "unit not supported"));
  }

  /**
   * Convert a pressure between canonical units.
   *
   * <p>
   * The same unit returns the value unchanged and gauge offsets are applied in the unit's own scale, so a conversion
   * such as bara to barg or kPa is rounded once instead of twice through pascals.
   * </p>
   *
   * @param value pressure value
   * @param unit canonical source unit
   * @param toUnit canonical target unit
   * @return pressure in the target unit
   */
  private static double convertCanonical(double value, String unit, String toUnit) {
    if (unit.equals(toUnit)) {
      return value;
    }
    double atmosphere = ThermodynamicConstantsInterface.referencePressure;
    double absolute = isGauge(unit) ? value + rescale(atmosphere, "bar", unit) : value;
    double scaled = rescale(absolute, unit, toUnit);
    return isGauge(toUnit) ? scaled - rescale(atmosphere, "bar", toUnit) : scaled;
  }

  /**
   * Rescale a pressure or pressure difference between canonical units, ignoring gauge offsets.
   *
   * @param value pressure or pressure difference
   * @param unit canonical source unit
   * @param toUnit canonical target unit
   * @return value on the target scale
   */
  private static double rescale(double value, String unit, String toUnit) {
    double from = pascalsPerUnit(unit);
    double to = pascalsPerUnit(toUnit);
    // Decimal ratios such as 100 are exact as the larger over the smaller scale, but not as their inverse.
    return from >= to ? value * (from / to) : value / (to / from);
  }

  /**
   * Return the size of a canonical pressure unit in pascals; gauge and absolute units share one scale.
   *
   * @param unit canonical pressure unit
   * @return pascals per unit
   */
  private static double pascalsPerUnit(String unit) {
    switch (unit) {
    case "bara":
    case "bar":
    case "barg":
      return 1.0e5;
    case "psi":
    case "psia":
    case "psig":
      return PSI_TO_BAR * 1.0e5;
    case "Pa":
      return 1.0;
    case "kPa":
      return 1.0e3;
    case "MPa":
      return 1.0e6;
    case "atm":
      return ThermodynamicConstantsInterface.referencePressure * 1.0e5;
    default:
      throw new IllegalStateException("No scale defined for pressure unit " + unit);
    }
  }

  /**
   * Check whether a canonical unit is measured relative to atmospheric pressure.
   *
   * @param unit canonical pressure unit
   * @return true for gauge units
   */
  private static boolean isGauge(String unit) {
    return "barg".equals(unit) || "psig".equals(unit);
  }

  /**
   * Convert a signed pressure difference without applying atmospheric offsets.
   *
   * Gauge aliases use the corresponding absolute scale. Zero remains exactly zero; negative differences are retained.
   * This method does not clamp pressure drops or validate absolute-pressure feasibility.
   *
   * @param value pressure difference
   * @param unit source pressure unit
   * @param toUnit target pressure unit
   * @return difference in the target unit
   * @throws IllegalArgumentException if either unit is null, blank or unsupported
   */
  public static double convertDifference(double value, String unit, String toUnit) {
    return rescale(value, normalizeUnit(unit), normalizeUnit(toUnit));
  }

  /**
   * Return the legacy pressure scale to bar, ignoring gauge offsets.
   *
   * @param unit source pressure unit
   * @return multiplier to bar, not to SI Pascals
   * @throws IllegalArgumentException if the unit is null, blank or unsupported
   * @deprecated Use {@link #convert(double, String, String)} for pressures or
   * {@link #convertDifference(double, String, String)} for differences.
   */
  @Deprecated
  public double getConversionFactor(String unit) {
    return convertDifference(1.0, unit, "bar");
  }
}
