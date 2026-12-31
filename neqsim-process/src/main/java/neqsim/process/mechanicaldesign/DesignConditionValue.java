package neqsim.process.mechanicaldesign;

import java.io.Serializable;
import java.util.Objects;
import neqsim.util.unit.LengthUnit;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

/**
 * Immutable, typed engineering value for one declared equipment design condition.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class DesignConditionValue implements Serializable {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /** Dimensions supported by the unit conversion. */
  private enum Dimension {
    /** Pressure. */
    PRESSURE,
    /** Temperature. */
    TEMPERATURE,
    /** Length. */
    LENGTH
  }

  /** Supported declared design-condition quantities and their canonical storage units. */
  public enum Type {
    /** Maximum allowable working pressure, stored in bara. */
    DESIGN_PRESSURE(Dimension.PRESSURE, "bara"),
    /** Maximum design temperature, stored in degrees Celsius. */
    MAX_DESIGN_TEMPERATURE(Dimension.TEMPERATURE, "C"),
    /** Minimum design metal temperature, stored in degrees Celsius. */
    MIN_DESIGN_TEMPERATURE(Dimension.TEMPERATURE, "C"),
    /** Protecting relief-device set pressure, stored in bara. */
    RELIEF_SET_PRESSURE(Dimension.PRESSURE, "bara"),
    /** Corrosion allowance, stored in millimetres. */
    CORROSION_ALLOWANCE(Dimension.LENGTH, "mm");

    /** Physical dimension used for conversion. */
    private final Dimension dimension;
    /** Canonical unit used for storage. */
    private final String canonicalUnit;

    /**
     * Defines the dimension and canonical unit of a condition.
     *
     * @param dimension physical dimension
     * @param canonicalUnit canonical storage unit
     */
    Type(Dimension dimension, String canonicalUnit) {
      this.dimension = dimension;
      this.canonicalUnit = canonicalUnit;
    }

    /**
     * Returns the canonical storage unit.
     *
     * @return canonical storage unit
     */
    public String getCanonicalUnit() {
      return canonicalUnit;
    }
  }

  /** Declared condition type. */
  private final Type type;
  /** Value converted to the condition's canonical unit. */
  private final double canonicalValue;

  /**
   * Creates a condition from a validated canonical value.
   *
   * @param type declared condition type
   * @param canonicalValue value in the canonical unit
   */
  private DesignConditionValue(Type type, double canonicalValue) {
    this.type = type;
    this.canonicalValue = canonicalValue;
  }

  /**
   * Create a typed condition and convert it to the quantity's canonical unit.
   *
   * @param type declared condition type
   * @param value numeric value
   * @param unit engineering unit
   * @return immutable typed value
   */
  public static DesignConditionValue of(Type type, double value, String unit) {
    if (type == null) {
      throw new IllegalArgumentException("type cannot be null");
    }
    if (unit == null || unit.trim().isEmpty()) {
      throw new IllegalArgumentException("unit cannot be blank");
    }
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      throw new IllegalArgumentException("value must be finite");
    }

    double converted = convert(value, unit.trim(), type.getCanonicalUnit(), type.dimension);
    validatePhysicalRange(type, converted);
    return new DesignConditionValue(type, converted);
  }

  /**
   * Returns the declared condition type.
   *
   * @return declared condition type
   */
  public Type getType() {
    return type;
  }

  /**
   * Returns the stored value.
   *
   * @return value in the canonical unit returned by {@link Type#getCanonicalUnit()}
   */
  public double getCanonicalValue() {
    return canonicalValue;
  }

  /**
   * Returns the canonical storage unit.
   *
   * @return canonical storage unit
   */
  public String getCanonicalUnit() {
    return type.getCanonicalUnit();
  }

  /**
   * Convert this condition to another compatible engineering unit.
   *
   * @param unit requested unit
   * @return converted value
   */
  public double getValue(String unit) {
    if (unit == null || unit.trim().isEmpty()) {
      throw new IllegalArgumentException("unit cannot be blank");
    }
    return convert(canonicalValue, type.getCanonicalUnit(), unit.trim(), type.dimension);
  }

  /**
   * Converts a value between units of the given dimension.
   *
   * @param value value to convert
   * @param fromUnit source unit
   * @param toUnit destination unit
   * @param dimension physical dimension
   * @return converted value
   */
  private static double convert(double value, String fromUnit, String toUnit, Dimension dimension) {
    switch (dimension) {
    case PRESSURE:
      return new PressureUnit(value, fromUnit).getValue(toUnit);
    case TEMPERATURE:
      return new TemperatureUnit(value, fromUnit).getValue(toUnit);
    case LENGTH:
      return new LengthUnit(value, fromUnit).getValue(toUnit);
    default:
      throw new IllegalStateException("Unsupported condition dimension " + dimension);
    }
  }

  /**
   * Checks the physical bounds of a canonical condition value.
   *
   * @param type declared condition type
   * @param canonicalValue value in the canonical unit
   * @throws IllegalArgumentException if the value is outside its physical range
   */
  private static void validatePhysicalRange(Type type, double canonicalValue) {
    if ((type == Type.DESIGN_PRESSURE || type == Type.RELIEF_SET_PRESSURE) && canonicalValue < 0.0) {
      throw new IllegalArgumentException(type + " cannot be below absolute vacuum");
    }
    if (type == Type.CORROSION_ALLOWANCE && canonicalValue < 0.0) {
      throw new IllegalArgumentException("CORROSION_ALLOWANCE cannot be negative");
    }
    if ((type == Type.MAX_DESIGN_TEMPERATURE || type == Type.MIN_DESIGN_TEMPERATURE)
        && new TemperatureUnit(canonicalValue, "C").getValue("K") < 0.0) {
      throw new IllegalArgumentException(type + " cannot be below absolute zero");
    }
  }

  /** {@inheritDoc} */
  @Override
  public int hashCode() {
    return Objects.hash(type, Double.valueOf(canonicalValue));
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof DesignConditionValue)) {
      return false;
    }
    DesignConditionValue other = (DesignConditionValue) obj;
    return type == other.type
        && Double.doubleToLongBits(canonicalValue) == Double.doubleToLongBits(other.canonicalValue);
  }

  /** {@inheritDoc} */
  @Override
  public String toString() {
    return type + "=" + canonicalValue + " " + type.getCanonicalUnit();
  }
}
