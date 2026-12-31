package neqsim.process.alarm;

import java.io.Serializable;
import java.util.Objects;

/**
 * Configuration describing the alarm limits, deadband and delay for a measurement signal.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AlarmConfig implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Optional low-low threshold in the configured measurement unit. */
  private final Double lowLowLimit;
  /** Optional low threshold in the configured measurement unit. */
  private final Double lowLimit;
  /** Optional high threshold in the configured measurement unit. */
  private final Double highLimit;
  /** Optional high-high threshold in the configured measurement unit. */
  private final Double highHighLimit;
  /** Difference from a threshold required to clear an alarm. */
  private final double deadband;
  /** Time for which a threshold must be exceeded before activation. */
  private final double delay;
  /** Unit associated with the configured thresholds. */
  private final String unit;

  /**
   * Creates an alarm configuration from its builder.
   *
   * @param builder builder containing the alarm settings
   */
  private AlarmConfig(Builder builder) {
    this.lowLowLimit = builder.lowLowLimit;
    this.lowLimit = builder.lowLimit;
    this.highLimit = builder.highLimit;
    this.highHighLimit = builder.highHighLimit;
    this.deadband = builder.deadband;
    this.delay = builder.delay;
    this.unit = builder.unit;
  }

  /**
   * Creates a builder for an alarm configuration.
   *
   * @return a new alarm configuration builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Returns the configured low-low threshold.
   *
   * @return low-low threshold, or {@code null} if unset
   */
  public Double getLowLowLimit() {
    return lowLowLimit;
  }

  /**
   * Returns the configured low threshold.
   *
   * @return low threshold, or {@code null} if unset
   */
  public Double getLowLimit() {
    return lowLimit;
  }

  /**
   * Returns the configured high threshold.
   *
   * @return high threshold, or {@code null} if unset
   */
  public Double getHighLimit() {
    return highLimit;
  }

  /**
   * Returns the configured high-high threshold.
   *
   * @return high-high threshold, or {@code null} if unset
   */
  public Double getHighHighLimit() {
    return highHighLimit;
  }

  /**
   * Returns the deadband used when clearing an alarm.
   *
   * @return deadband in the measurement unit
   */
  public double getDeadband() {
    return deadband;
  }

  /**
   * Returns the delay required before alarm activation.
   *
   * @return delay in the simulation time unit
   */
  public double getDelay() {
    return delay;
  }

  /**
   * Returns the measurement unit associated with the limits.
   *
   * @return unit name, or an empty string when unspecified
   */
  public String getUnit() {
    return unit;
  }

  /**
   * Checks whether a threshold is configured for the specified alarm level.
   *
   * @param level alarm level to check
   * @return {@code true} if the level has a threshold
   * @throws NullPointerException if {@code level} is {@code null}
   */
  public boolean hasLimit(AlarmLevel level) {
    return getLimit(level) != null;
  }

  /**
   * Returns the threshold configured for the specified alarm level.
   *
   * @param level alarm level to look up
   * @return threshold, or {@code null} if no threshold is configured
   * @throws NullPointerException if {@code level} is {@code null}
   */
  public Double getLimit(AlarmLevel level) {
    switch (Objects.requireNonNull(level, "level")) {
    case LOLO:
      return lowLowLimit;
    case LO:
      return lowLimit;
    case HI:
      return highLimit;
    case HIHI:
      return highHighLimit;
    default:
      return null;
    }
  }

  /**
   * Builder for creating immutable {@link AlarmConfig} instances.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Builder {
    /** Optional low-low threshold. */
    private Double lowLowLimit;
    /** Optional low threshold. */
    private Double lowLimit;
    /** Optional high threshold. */
    private Double highLimit;
    /** Optional high-high threshold. */
    private Double highHighLimit;
    /** Alarm clearing deadband. */
    private double deadband;
    /** Alarm activation delay. */
    private double delay;
    /** Unit associated with the thresholds. */
    private String unit = "";

    /**
     * Creates an empty alarm configuration builder.
     */
    private Builder() {
    }

    /**
     * Sets the low-low threshold.
     *
     * @param value threshold value
     * @return this builder
     */
    public Builder lowLowLimit(Double value) {
      this.lowLowLimit = value;
      return this;
    }

    /**
     * Sets the low threshold.
     *
     * @param value threshold value
     * @return this builder
     */
    public Builder lowLimit(Double value) {
      this.lowLimit = value;
      return this;
    }

    /**
     * Sets the high threshold.
     *
     * @param value threshold value
     * @return this builder
     */
    public Builder highLimit(Double value) {
      this.highLimit = value;
      return this;
    }

    /**
     * Sets the high-high threshold.
     *
     * @param value threshold value
     * @return this builder
     */
    public Builder highHighLimit(Double value) {
      this.highHighLimit = value;
      return this;
    }

    /**
     * Sets the non-negative clearing deadband.
     *
     * @param value deadband in the measurement unit
     * @return this builder
     */
    public Builder deadband(double value) {
      this.deadband = sanitizeNonNegative(value);
      return this;
    }

    /**
     * Sets the non-negative alarm activation delay.
     *
     * @param value delay in the simulation time unit
     * @return this builder
     */
    public Builder delay(double value) {
      this.delay = sanitizeNonNegative(value);
      return this;
    }

    /**
     * Sets the unit associated with the thresholds.
     *
     * @param unit measurement unit
     * @return this builder
     */
    public Builder unit(String unit) {
      this.unit = unit == null ? "" : unit;
      return this;
    }

    /**
     * Builds the immutable alarm configuration.
     *
     * @return configured alarm settings
     */
    public AlarmConfig build() {
      return new AlarmConfig(this);
    }

    /**
     * Replaces non-finite or negative values with zero.
     *
     * @param value candidate value
     * @return finite non-negative value
     */
    private static double sanitizeNonNegative(double value) {
      return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }
  }
}
