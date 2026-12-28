package neqsim.process.fielddevelopment.concept;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Reservoir fluid and conditions input for field concept definition.
 *
 * <p>
 * Captures the key reservoir characteristics needed for concept screening:
 * <ul>
 * <li>Fluid type (lean gas, rich gas, volatile oil, black oil, etc.)</li>
 * <li>GOR - Gas/Oil ratio</li>
 * <li>CO2 and H2S content</li>
 * <li>Water cut and salinity</li>
 * <li>Reservoir pressure and temperature</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.0
 */
public final class ReservoirInput implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Common fluid type classifications. */
  public enum FluidType {
    /** Lean gas - primarily methane, low liquids. */
    LEAN_GAS,
    /** Rich gas - significant NGL content. */
    RICH_GAS,
    /** Gas condensate - high shrinkage, retrograde behavior. */
    GAS_CONDENSATE,
    /** Volatile oil - high GOR, near-critical. */
    VOLATILE_OIL,
    /** Black oil - moderate GOR, undersaturated. */
    BLACK_OIL,
    /** Heavy oil - low API, high viscosity. */
    HEAVY_OIL,
    /** Custom - user-defined composition. */
    CUSTOM
  }

  /** Barrels in one standard cubic metre. */
  private static final double BARRELS_PER_SM3 = 6.28981;

  /** Gas volume that counts as one Sm3 of oil equivalent. */
  private static final double SM3_GAS_PER_SM3_OIL_EQUIVALENT = 1000.0;

  private final FluidType fluidType;
  private final double gor; // Sm3/Sm3 for gas, Sm3/m3 for oil
  private final String gorUnit;
  private final double co2Percent;
  private final double h2sPercent;
  private final double n2Percent;
  private final double waterCut; // fraction 0-1
  private final double waterSalinity; // ppm TDS
  private final double reservoirPressure; // bara
  private final double reservoirTemperature; // degC
  private final double apiGravity; // API for oil
  private final double gasGravity; // specific gravity for gas
  private final double resourceEstimate;
  private final String resourceUnit;
  private final double recoveryFactor;
  private final double resourceP10;
  private final double resourceP50;
  private final double resourceP90;
  private final Map<String, Double> customComposition;

  private ReservoirInput(Builder builder) {
    this.fluidType = builder.fluidType;
    this.gor = builder.gor;
    this.gorUnit = builder.gorUnit;
    this.co2Percent = builder.co2Percent;
    this.h2sPercent = builder.h2sPercent;
    this.n2Percent = builder.n2Percent;
    this.waterCut = builder.waterCut;
    this.waterSalinity = builder.waterSalinity;
    this.reservoirPressure = builder.reservoirPressure;
    this.reservoirTemperature = builder.reservoirTemperature;
    this.apiGravity = builder.apiGravity;
    this.gasGravity = builder.gasGravity;
    this.resourceEstimate = builder.resourceEstimate;
    this.resourceUnit = builder.resourceUnit;
    this.recoveryFactor = builder.recoveryFactor;
    this.resourceP10 = builder.resourceP10;
    this.resourceP50 = builder.resourceP50;
    this.resourceP90 = builder.resourceP90;
    this.customComposition = new LinkedHashMap<>(builder.customComposition);
  }

  /**
   * Creates a new builder for ReservoirInput.
   *
   * @return new builder instance
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Creates a builder initialized with typical lean gas properties.
   *
   * @return builder with lean gas defaults
   */
  public static Builder leanGas() {
    return new Builder().fluidType(FluidType.LEAN_GAS).gasGravity(0.60).co2Percent(0.5).h2sPercent(0.0)
        .resourceEstimate(15.0, "GSm3").recoveryFactor(0.75);
  }

  /**
   * Creates a builder initialized with typical rich gas properties.
   *
   * @return builder with rich gas defaults
   */
  public static Builder richGas() {
    return new Builder().fluidType(FluidType.RICH_GAS).gasGravity(0.75).co2Percent(1.0).h2sPercent(0.0)
        .resourceEstimate(25.0, "GSm3").recoveryFactor(0.70);
  }

  /**
   * Creates a builder initialized with typical gas condensate properties.
   *
   * @return builder with gas condensate defaults
   */
  public static Builder gasCondensate() {
    return new Builder().fluidType(FluidType.GAS_CONDENSATE).gor(5000, "Sm3/Sm3").gasGravity(0.80).apiGravity(50.0)
        .co2Percent(2.0).resourceEstimate(20.0, "GSm3").recoveryFactor(0.65);
  }

  /**
   * Creates a builder initialized with typical black oil properties.
   *
   * @return builder with black oil defaults
   */
  public static Builder blackOil() {
    return new Builder().fluidType(FluidType.BLACK_OIL).gor(100, "Sm3/m3").apiGravity(30.0).co2Percent(0.5)
        .resourceEstimate(80.0, "MMbbl").recoveryFactor(0.45);
  }

  // Getters

  public FluidType getFluidType() {
    return fluidType;
  }

  public double getGor() {
    return gor;
  }

  public String getGorUnit() {
    return gorUnit;
  }

  public double getCo2Percent() {
    return co2Percent;
  }

  public double getH2sPercent() {
    return h2sPercent;
  }

  public double getN2Percent() {
    return n2Percent;
  }

  public double getWaterCut() {
    return waterCut;
  }

  public double getWaterSalinity() {
    return waterSalinity;
  }

  public double getReservoirPressure() {
    return reservoirPressure;
  }

  public double getReservoirTemperature() {
    return reservoirTemperature;
  }

  public double getApiGravity() {
    return apiGravity;
  }

  public double getGasGravity() {
    return gasGravity;
  }

  /**
   * Gets the in-place resource estimate.
   *
   * @return resource estimate in {@link #getResourceUnit()}
   */
  public double getResourceEstimate() {
    return resourceEstimate;
  }

  /**
   * Gets the resource estimate unit.
   *
   * @return resource estimate unit such as GSm3, MMbbl, or MMboe
   */
  public String getResourceUnit() {
    return resourceUnit;
  }

  /**
   * Gets the target recovery factor.
   *
   * @return recovery factor as a fraction from 0 to 1
   */
  public double getRecoveryFactor() {
    return recoveryFactor;
  }

  /**
   * Gets the recoverable resource estimate.
   *
   * @return recoverable resource estimate in {@link #getResourceUnit()}
   */
  public double getRecoverableResourceEstimate() {
    return resourceEstimate * recoveryFactor;
  }

  /**
   * Gets the recoverable gas volume in Sm3, for limiting a gas production profile.
   *
   * <p>
   * The resource estimate is multiplied by the recovery factor and converted from {@code GSm3}, {@code MSm3},
   * {@code Sm3} or {@code MMboe} (not case-sensitive). One barrel of oil equivalent is 1000 / 6.28981 = 159 Sm3 gas,
   * the Norwegian convention where 1000 Sm3 gas equals 1 Sm3 oil.
   * </p>
   *
   * @return recoverable gas in Sm3, or NaN when the resource unit is not a gas volume that can be converted
   */
  public double getRecoverableGasSm3() {
    double recoverable = getRecoverableResourceEstimate();
    switch (normalizedResourceUnit()) {
    case "gsm3":
      return recoverable * 1.0e9;
    case "msm3":
      return recoverable * 1.0e6;
    case "sm3":
      return recoverable;
    case "mmboe":
      return recoverable * 1.0e6 * SM3_GAS_PER_SM3_OIL_EQUIVALENT / BARRELS_PER_SM3;
    default:
      return Double.NaN;
    }
  }

  /**
   * Gets the recoverable oil volume in barrels, for limiting an oil production profile.
   *
   * <p>
   * The resource estimate is multiplied by the recovery factor and converted from {@code MMbbl}, {@code bbl},
   * {@code MSm3}, {@code Sm3} or {@code MMboe} (not case-sensitive). {@code GSm3} is a gas volume and gives NaN,
   * because it does not tell how much oil there is.
   * </p>
   *
   * @return recoverable oil in barrels, or NaN when the resource unit is not an oil volume that can be converted
   */
  public double getRecoverableOilBarrels() {
    double recoverable = getRecoverableResourceEstimate();
    switch (normalizedResourceUnit()) {
    case "mmbbl":
    case "mmboe":
      return recoverable * 1.0e6;
    case "bbl":
      return recoverable;
    case "msm3":
      return recoverable * 1.0e6 * BARRELS_PER_SM3;
    case "sm3":
      return recoverable * BARRELS_PER_SM3;
    default:
      return Double.NaN;
    }
  }

  /**
   * Gets the resource unit in lower case without surrounding spaces.
   *
   * @return normalized resource unit, empty when no unit is given
   */
  private String normalizedResourceUnit() {
    return resourceUnit == null ? "" : resourceUnit.trim().toLowerCase(Locale.ROOT);
  }

  /**
   * Checks whether P10/P50/P90 resource uncertainty is available.
   *
   * @return true if resource uncertainty has been specified
   */
  public boolean hasResourceUncertainty() {
    return !Double.isNaN(resourceP10) && !Double.isNaN(resourceP50) && !Double.isNaN(resourceP90);
  }

  /**
   * Gets the P10 resource estimate.
   *
   * @return P10 resource estimate in {@link #getResourceUnit()}
   */
  public double getResourceP10() {
    return hasResourceUncertainty() ? resourceP10 : resourceEstimate;
  }

  /**
   * Gets the P50 resource estimate.
   *
   * @return P50 resource estimate in {@link #getResourceUnit()}
   */
  public double getResourceP50() {
    return hasResourceUncertainty() ? resourceP50 : resourceEstimate;
  }

  /**
   * Gets the P90 resource estimate.
   *
   * @return P90 resource estimate in {@link #getResourceUnit()}
   */
  public double getResourceP90() {
    return hasResourceUncertainty() ? resourceP90 : resourceEstimate;
  }

  /**
   * Gets the P10 recoverable resource estimate.
   *
   * @return P10 recoverable resource in {@link #getResourceUnit()}
   */
  public double getRecoverableResourceP10() {
    return getResourceP10() * recoveryFactor;
  }

  /**
   * Gets the P50 recoverable resource estimate.
   *
   * @return P50 recoverable resource in {@link #getResourceUnit()}
   */
  public double getRecoverableResourceP50() {
    return getResourceP50() * recoveryFactor;
  }

  /**
   * Gets the P90 recoverable resource estimate.
   *
   * @return P90 recoverable resource in {@link #getResourceUnit()}
   */
  public double getRecoverableResourceP90() {
    return getResourceP90() * recoveryFactor;
  }

  public Map<String, Double> getCustomComposition() {
    return new LinkedHashMap<>(customComposition);
  }

  /**
   * Checks if this is a sour fluid (H2S &gt; 0.5%).
   *
   * @return true if sour
   */
  public boolean isSour() {
    return h2sPercent > 0.5;
  }

  /**
   * Checks if this is a high-CO2 fluid (CO2 &gt; 5%).
   *
   * @return true if high CO2
   */
  public boolean isHighCO2() {
    return co2Percent > 5.0;
  }

  /**
   * Checks if water handling is significant (water cut &gt; 10%).
   *
   * @return true if significant water
   */
  public boolean hasSignificantWater() {
    return waterCut > 0.10;
  }

  /**
   * Gets the water cut as a percentage (0-100).
   *
   * @return water cut percent
   */
  public double getWaterCutPercent() {
    return waterCut * 100.0;
  }

  /**
   * Gets the H2S content as a percentage.
   *
   * @return H2S percent
   */
  public double getH2SPercent() {
    return h2sPercent;
  }

  /**
   * Checks if this fluid has liquid production (oil or condensate).
   *
   * @return true if liquid production expected
   */
  public boolean hasLiquidProduction() {
    return fluidType == FluidType.BLACK_OIL || fluidType == FluidType.HEAVY_OIL || fluidType == FluidType.VOLATILE_OIL
        || fluidType == FluidType.GAS_CONDENSATE;
  }

  @Override
  public String toString() {
    return String.format("ReservoirInput[type=%s, GOR=%.0f %s, CO2=%.1f%%, H2S=%.2f%%, WC=%.0f%%]", fluidType, gor,
        gorUnit, co2Percent, h2sPercent, waterCut * 100);
  }

  /**
   * Builder for ReservoirInput.
   */
  public static final class Builder {
    private FluidType fluidType = FluidType.RICH_GAS;
    private double gor = 1000.0;
    private String gorUnit = "Sm3/Sm3";
    private double co2Percent = 1.0;
    private double h2sPercent = 0.0;
    private double n2Percent = 0.5;
    private double waterCut = 0.0;
    private double waterSalinity = 35000.0;
    private double reservoirPressure = 250.0;
    private double reservoirTemperature = 80.0;
    private double apiGravity = 45.0;
    private double gasGravity = 0.65;
    private double resourceEstimate = 25.0;
    private String resourceUnit = "GSm3";
    private double recoveryFactor = 0.65;
    private double resourceP10 = Double.NaN;
    private double resourceP50 = Double.NaN;
    private double resourceP90 = Double.NaN;
    private final Map<String, Double> customComposition = new LinkedHashMap<>();

    private Builder() {
    }

    public Builder fluidType(FluidType type) {
      this.fluidType = Objects.requireNonNull(type);
      return this;
    }

    public Builder gor(double gor, String unit) {
      this.gor = gor;
      this.gorUnit = unit;
      return this;
    }

    public Builder gor(double gor) {
      this.gor = gor;
      return this;
    }

    public Builder co2Percent(double percent) {
      this.co2Percent = percent;
      return this;
    }

    public Builder h2sPercent(double percent) {
      this.h2sPercent = percent;
      return this;
    }

    public Builder n2Percent(double percent) {
      this.n2Percent = percent;
      return this;
    }

    public Builder waterCut(double fraction) {
      if (fraction < 0 || fraction > 1) {
        throw new IllegalArgumentException("Water cut must be between 0 and 1");
      }
      this.waterCut = fraction;
      return this;
    }

    public Builder waterSalinity(double ppm) {
      this.waterSalinity = ppm;
      return this;
    }

    public Builder reservoirPressure(double bara) {
      this.reservoirPressure = bara;
      return this;
    }

    public Builder reservoirTemperature(double degC) {
      this.reservoirTemperature = degC;
      return this;
    }

    public Builder apiGravity(double api) {
      this.apiGravity = api;
      return this;
    }

    public Builder gasGravity(double sg) {
      this.gasGravity = sg;
      return this;
    }

    /**
     * Sets the in-place resource estimate.
     *
     * @param estimate resource estimate value
     * @param unit resource unit such as GSm3, MMbbl, or MMboe
     * @return this builder
     */
    public Builder resourceEstimate(double estimate, String unit) {
      if (estimate < 0.0) {
        throw new IllegalArgumentException("Resource estimate cannot be negative");
      }
      this.resourceEstimate = estimate;
      this.resourceUnit = unit;
      return this;
    }

    /**
     * Sets the probabilistic in-place resource estimate.
     *
     * @param p10 P10 resource estimate
     * @param p50 P50 resource estimate
     * @param p90 P90 resource estimate
     * @param unit resource unit such as GSm3, MMbbl, or MMboe
     * @return this builder
     */
    public Builder resourceUncertainty(double p10, double p50, double p90, String unit) {
      if (p10 < 0.0 || p50 < 0.0 || p90 < 0.0) {
        throw new IllegalArgumentException("Resource uncertainty values cannot be negative");
      }
      this.resourceP10 = p10;
      this.resourceP50 = p50;
      this.resourceP90 = p90;
      this.resourceEstimate = p50;
      this.resourceUnit = unit;
      return this;
    }

    /**
     * Sets the probabilistic in-place resource estimate using the current resource unit.
     *
     * @param p10 P10 resource estimate
     * @param p50 P50 resource estimate
     * @param p90 P90 resource estimate
     * @return this builder
     */
    public Builder resourceUncertainty(double p10, double p50, double p90) {
      return resourceUncertainty(p10, p50, p90, resourceUnit);
    }

    /**
     * Sets the target recovery factor.
     *
     * @param factor recovery factor as a fraction from 0 to 1
     * @return this builder
     */
    public Builder recoveryFactor(double factor) {
      if (factor < 0.0 || factor > 1.0) {
        throw new IllegalArgumentException("Recovery factor must be between 0 and 1");
      }
      this.recoveryFactor = factor;
      return this;
    }

    public Builder addComponent(String name, double moleFraction) {
      this.customComposition.put(name, moleFraction);
      this.fluidType = FluidType.CUSTOM;
      return this;
    }

    public ReservoirInput build() {
      return new ReservoirInput(this);
    }
  }
}
