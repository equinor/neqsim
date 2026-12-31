package neqsim.process.equipment.reactor.digestion;

import java.io.Serializable;
import neqsim.thermo.characterization.BioFeedstock;

/**
 * Immutable calculation basis passed to an {@link AnaerobicDigestionModel}.
 *
 * @author NeqSim team
 * @version 1.0
 */
public class AnaerobicDigestionInput implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Feedstock characterization. */
  private final BioFeedstock feedstock;
  /** Wet feed rate in kg/hr. */
  private final double wetFeedRateKgPerHr;
  /** Hydraulic retention time in days. */
  private final double hydraulicRetentionTimeDays;
  /** Operating temperature in Kelvin. */
  private final double temperatureK;
  /** Optional VS-destruction override. */
  private final double vsDestructionOverride;
  /** Optional methane-yield override. */
  private final double methaneYieldOverride;
  /** Optional dry-gas methane-fraction override. */
  private final double methaneFractionOverride;
  /** Fraction of feed sulfur released to gas as H2S. */
  private final double sulfurToGasFraction;

  /**
   * Creates an input basis.
   *
   * @param feedstock feedstock characterization
   * @param wetFeedRateKgPerHr wet feed rate in kg/hr
   * @param hydraulicRetentionTimeDays hydraulic retention time in days
   * @param temperatureK operating temperature in Kelvin
   * @param vsDestructionOverride VS-destruction override or NaN
   * @param methaneYieldOverride methane-yield override or NaN
   * @param methaneFractionOverride methane-fraction override or NaN
   * @param sulfurToGasFraction fraction of feed sulfur released as H2S
   */
  public AnaerobicDigestionInput(BioFeedstock feedstock, double wetFeedRateKgPerHr, double hydraulicRetentionTimeDays,
      double temperatureK, double vsDestructionOverride, double methaneYieldOverride, double methaneFractionOverride,
      double sulfurToGasFraction) {
    if (feedstock == null) {
      throw new IllegalArgumentException("Feedstock must be provided");
    }
    if (wetFeedRateKgPerHr <= 0.0) {
      throw new IllegalArgumentException("Wet feed rate must be positive");
    }
    if (hydraulicRetentionTimeDays < 0.0) {
      throw new IllegalArgumentException("Hydraulic retention time cannot be negative");
    }
    if (sulfurToGasFraction < 0.0 || sulfurToGasFraction > 1.0) {
      throw new IllegalArgumentException("Sulfur-to-gas fraction must be between zero and one");
    }
    this.feedstock = feedstock;
    this.wetFeedRateKgPerHr = wetFeedRateKgPerHr;
    this.hydraulicRetentionTimeDays = hydraulicRetentionTimeDays;
    this.temperatureK = temperatureK;
    this.vsDestructionOverride = vsDestructionOverride;
    this.methaneYieldOverride = methaneYieldOverride;
    this.methaneFractionOverride = methaneFractionOverride;
    this.sulfurToGasFraction = sulfurToGasFraction;
  }

  /**
   * Returns the feedstock characterization.
   *
   * @return feedstock characterization
   */
  public BioFeedstock getFeedstock() {
    return feedstock;
  }

  /**
   * Returns the wet feed rate.
   *
   * @return wet feed rate in kg/hr
   */
  public double getWetFeedRateKgPerHr() {
    return wetFeedRateKgPerHr;
  }

  /**
   * Returns the hydraulic retention time.
   *
   * @return hydraulic retention time in days
   */
  public double getHydraulicRetentionTimeDays() {
    return hydraulicRetentionTimeDays;
  }

  /**
   * Returns the operating temperature.
   *
   * @return operating temperature in kelvin
   */
  public double getTemperatureK() {
    return temperatureK;
  }

  /**
   * Returns the volatile-solids destruction override.
   *
   * @return override fraction, or {@link Double#NaN} when not specified
   */
  public double getVsDestructionOverride() {
    return vsDestructionOverride;
  }

  /**
   * Returns the methane-yield override.
   *
   * @return methane yield override, or {@link Double#NaN} when not specified
   */
  public double getMethaneYieldOverride() {
    return methaneYieldOverride;
  }

  /**
   * Returns the dry-gas methane-fraction override.
   *
   * @return methane-fraction override, or {@link Double#NaN} when not specified
   */
  public double getMethaneFractionOverride() {
    return methaneFractionOverride;
  }

  /**
   * Returns the fraction of feed sulfur released as hydrogen sulfide.
   *
   * @return sulfur-to-gas fraction
   */
  public double getSulfurToGasFraction() {
    return sulfurToGasFraction;
  }
}
