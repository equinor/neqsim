package neqsim.process.mechanicaldesign;

import java.io.Serializable;
import java.util.Objects;

/**
 * Result object describing operating margins relative to design limits.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class MechanicalDesignMarginResult implements Serializable {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1L;

  /** Empty result with undefined margins. */
  public static final MechanicalDesignMarginResult EMPTY = new MechanicalDesignMarginResult(Double.NaN, Double.NaN,
      Double.NaN, Double.NaN, Double.NaN, Double.NaN);

  /** Margin to the upper pressure limit. */
  private final double maxPressureMargin;
  /** Margin above the lower pressure limit. */
  private final double minPressureMargin;
  /** Margin to the upper temperature limit. */
  private final double maxTemperatureMargin;
  /** Margin above the lower temperature limit. */
  private final double minTemperatureMargin;
  /** Margin above the minimum corrosion allowance. */
  private final double corrosionAllowanceMargin;
  /** Margin above the minimum joint efficiency. */
  private final double jointEfficiencyMargin;

  /**
   * Creates a result from the evaluated margins.
   *
   * @param maxPressureMargin margin to the upper pressure limit
   * @param minPressureMargin margin above the lower pressure limit
   * @param maxTemperatureMargin margin to the upper temperature limit
   * @param minTemperatureMargin margin above the lower temperature limit
   * @param corrosionAllowanceMargin margin above the minimum corrosion allowance
   * @param jointEfficiencyMargin margin above the minimum joint efficiency
   */
  public MechanicalDesignMarginResult(double maxPressureMargin, double minPressureMargin, double maxTemperatureMargin,
      double minTemperatureMargin, double corrosionAllowanceMargin, double jointEfficiencyMargin) {
    this.maxPressureMargin = maxPressureMargin;
    this.minPressureMargin = minPressureMargin;
    this.maxTemperatureMargin = maxTemperatureMargin;
    this.minTemperatureMargin = minTemperatureMargin;
    this.corrosionAllowanceMargin = corrosionAllowanceMargin;
    this.jointEfficiencyMargin = jointEfficiencyMargin;
  }

  /**
   * Returns the upper pressure margin.
   *
   * @return margin to the upper pressure limit
   */
  public double getMaxPressureMargin() {
    return maxPressureMargin;
  }

  /**
   * Returns the lower pressure margin.
   *
   * @return margin above the lower pressure limit
   */
  public double getMinPressureMargin() {
    return minPressureMargin;
  }

  /**
   * Returns the upper temperature margin.
   *
   * @return margin to the upper temperature limit
   */
  public double getMaxTemperatureMargin() {
    return maxTemperatureMargin;
  }

  /**
   * Returns the lower temperature margin.
   *
   * @return margin above the lower temperature limit
   */
  public double getMinTemperatureMargin() {
    return minTemperatureMargin;
  }

  /**
   * Returns the corrosion allowance margin.
   *
   * @return margin above the minimum corrosion allowance
   */
  public double getCorrosionAllowanceMargin() {
    return corrosionAllowanceMargin;
  }

  /**
   * Returns the joint efficiency margin.
   *
   * @return margin above the minimum joint efficiency
   */
  public double getJointEfficiencyMargin() {
    return jointEfficiencyMargin;
  }

  /**
   * Checks whether all evaluated margins are within their limits.
   *
   * @return true if all evaluated margins are non-negative or undefined.
   */
  public boolean isWithinDesignEnvelope() {
    return isNonNegativeOrNaN(maxPressureMargin) && isNonNegativeOrNaN(minPressureMargin)
        && isNonNegativeOrNaN(maxTemperatureMargin) && isNonNegativeOrNaN(minTemperatureMargin)
        && isNonNegativeOrNaN(corrosionAllowanceMargin) && isNonNegativeOrNaN(jointEfficiencyMargin);
  }

  /**
   * Checks a margin for a non-negative or undefined value.
   *
   * @param value margin to check
   * @return true if the margin is non-negative or NaN
   */
  private boolean isNonNegativeOrNaN(double value) {
    return Double.isNaN(value) || value >= 0.0;
  }

  @Override
  public int hashCode() {
    return Objects.hash(maxPressureMargin, minPressureMargin, maxTemperatureMargin, minTemperatureMargin,
        corrosionAllowanceMargin, jointEfficiencyMargin);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof MechanicalDesignMarginResult)) {
      return false;
    }
    MechanicalDesignMarginResult other = (MechanicalDesignMarginResult) obj;
    return Double.doubleToLongBits(maxPressureMargin) == Double.doubleToLongBits(other.maxPressureMargin)
        && Double.doubleToLongBits(minPressureMargin) == Double.doubleToLongBits(other.minPressureMargin)
        && Double.doubleToLongBits(maxTemperatureMargin) == Double.doubleToLongBits(other.maxTemperatureMargin)
        && Double.doubleToLongBits(minTemperatureMargin) == Double.doubleToLongBits(other.minTemperatureMargin)
        && Double.doubleToLongBits(corrosionAllowanceMargin) == Double.doubleToLongBits(other.corrosionAllowanceMargin)
        && Double.doubleToLongBits(jointEfficiencyMargin) == Double.doubleToLongBits(other.jointEfficiencyMargin);
  }

  @Override
  public String toString() {
    return "MechanicalDesignMarginResult{" + "maxPressureMargin=" + maxPressureMargin + ", minPressureMargin="
        + minPressureMargin + ", maxTemperatureMargin=" + maxTemperatureMargin + ", minTemperatureMargin="
        + minTemperatureMargin + ", corrosionAllowanceMargin=" + corrosionAllowanceMargin + ", jointEfficiencyMargin="
        + jointEfficiencyMargin + '}';
  }
}
