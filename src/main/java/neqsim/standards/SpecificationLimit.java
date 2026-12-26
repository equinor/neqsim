package neqsim.standards;

import java.io.Serializable;

/**
 * One limit of a specification, with the calculated value.
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class SpecificationLimit implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Property that has the limit. */
  private final String property;

  /** Calculated value. */
  private final double value;

  /** Unit of value and limits. */
  private final String unit;

  /** Lowest accepted value, NaN for no limit. */
  private final double minimum;

  /** Highest accepted value, NaN for no limit. */
  private final double maximum;

  /**
   * Creates a limit.
   *
   * @param property property that has the limit
   * @param value calculated value
   * @param unit unit of value and limits
   * @param minimum lowest accepted value, NaN for no limit
   * @param maximum highest accepted value, NaN for no limit
   */
  public SpecificationLimit(String property, double value, String unit, double minimum, double maximum) {
    this.property = property;
    this.value = value;
    this.unit = unit;
    this.minimum = minimum;
    this.maximum = maximum;
  }

  /**
   * Gets the name of the property.
   *
   * @return property that has the limit
   */
  public String getProperty() {
    return property;
  }

  /**
   * Gets the calculated value.
   *
   * @return value
   */
  public double getValue() {
    return value;
  }

  /**
   * Gets the unit.
   *
   * @return unit of value and limits
   */
  public String getUnit() {
    return unit;
  }

  /**
   * Gets the lowest accepted value.
   *
   * @return minimum, NaN for no limit
   */
  public double getMinimum() {
    return minimum;
  }

  /**
   * Gets the highest accepted value.
   *
   * @return maximum, NaN for no limit
   */
  public double getMaximum() {
    return maximum;
  }

  /**
   * Tells whether the value is within the limits.
   *
   * @return false when the value is outside or not a number
   */
  public boolean isMet() {
    return !Double.isNaN(value) && !(value < minimum) && !(value > maximum);
  }
}
