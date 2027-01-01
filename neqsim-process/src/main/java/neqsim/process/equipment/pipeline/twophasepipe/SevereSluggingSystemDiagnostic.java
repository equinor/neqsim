package neqsim.process.equipment.pipeline.twophasepipe;

import java.io.Serializable;

/**
 * Stability diagnostic for a stratified flowline feeding a liquid-filled riser.
 *
 * <p>
 * The diagnostic implements the quasi-steady stability condition derived by Taitel for severe slugging at a
 * flowline-riser junction:
 * </p>
 *
 * <pre>
 * P_top,critical = phi rho_L g (V_G / (A_r alpha_prime) - H)
 * </pre>
 *
 * <p>
 * Here {@code P_top} is absolute pressure at the riser outlet, {@code phi} is average liquid holdup in the riser,
 * {@code rho_L} is average liquid density, {@code V_G} is the compressible upstream gas volume, {@code A_r} and
 * {@code H} are riser area and vertical height, and {@code alpha_prime} is the void fraction in the gas cap penetrating
 * the riser. The system is stable when the effective top pressure is at least the critical pressure. A non-positive
 * critical pressure is geometrically stable in this reduced model.
 * </p>
 *
 * <p>
 * Validity is limited to a two-phase, low-rate, stratified flowline connected to a liquid-filled, constant-area rising
 * section. The derivation assumes isothermal ideal-gas compression and neglects wall and interfacial shear during the
 * incipient displacement. It is a stability screen, not a dynamic slug-frequency or slug-size model.
 * </p>
 *
 * <p>
 * Gas-oil-water systems are rejected by default because the published comparison is for one liquid. The condition
 * depends on the liquid only through the hydrostatic head of the riser column, {@code phi rho_L g}, so a caller can
 * choose to treat oil and water as one liquid with their in-situ mixture density
 * ({@link Input.Builder#treatLiquidsAsMixture(boolean)}). That result is flagged by
 * {@link Result#isLiquidMixtureBasis()}: it has no three-phase validation, and it does not describe water that
 * separates and collects at the riser base, where the column is heavier than the mixture.
 * </p>
 *
 * <p>
 * Oil-water-gas systems are not validated and keep the {@link Status#NOT_VALIDATED_THREE_PHASE} status. When the oil
 * and water densities are supplied, the result additionally reports the critical pressure for an all-oil and an
 * all-water riser liquid. The critical pressure is linear in liquid density, so any oil-water mixture lies between
 * these two values and {@link Result#getThreePhaseBound()} tells whether both bounds agree. The bounds assume the same
 * holdup and gas volume for both liquids and do not model oil-water slip, emulsions, or water accumulation.
 * </p>
 *
 * <p>
 * A riser with more than one rising limb (S-riser, lazy-S, lazy-wave) is outside the published comparison and gets
 * {@link Status#NOT_VALIDATED_MULTI_LIMB_RISER}. The metrics are still reported. When all limbs are full of liquid the
 * downward limbs give back part of the head, so the pressure at the riser base follows the net height from the base to
 * the outlet. That net height is used as {@code H}. Gas trapped in a downward limb raises the head towards the sum of
 * all rises ({@link Result#getTotalRiseM()}), which lowers the critical pressure, so the net height gives the highest
 * critical pressure of the two.
 * </p>
 *
 * <p>
 * Level or slightly descending pipe after the last rising limb is topside piping, for example the run from the riser
 * top to the choke. It holds no liquid column over the riser base, so it is left out of the height, volume, holdup and
 * density of the riser. {@link Result#getTopsideSectionCount()} and {@link Result#getTopsideLengthM()} tell what was
 * left out. The pressure at the riser top is taken as the outlet pressure, because the friction in the topside piping
 * falls away while the riser is blocked.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see <a href="https://doi.org/10.1016/0301-9322(86)90026-1">Taitel (1986)</a>
 */
public final class SevereSluggingSystemDiagnostic {
  /** Standard gravitational acceleration in m/s2. */
  public static final double STANDARD_GRAVITY = 9.80665;
  /** Inclinations through one degree are treated as level for the flowline-riser screen. */
  private static final double LEVEL_LIMIT = Math.toRadians(1.0);
  /**
   * Steepest descent of topside piping after the riser top. Drainage slopes are below this limit; a steeper outlet leg
   * is a downward limb that can pull liquid over the crest, which the screen does not describe.
   */
  private static final double TOPSIDE_DESCENT_LIMIT = Math.toRadians(5.0);
  /** Relative area tolerance within the riser, excluding the flowline-to-riser transition. */
  private static final double RISER_AREA_TOLERANCE = 1.0e-6;

  private SevereSluggingSystemDiagnostic() {
  }

  /** Diagnostic classification. */
  public enum Status {
    /** The Taitel condition is applicable and predicts stable operation. */
    STABLE,
    /** The Taitel condition is applicable and predicts possible severe slugging. */
    UNSTABLE,
    /** The supplied geometry is not a downflow/level flowline followed by a rising section. */
    NOT_APPLICABLE_INVALID_TOPOLOGY,
    /** The feeding flowline is not stratified. */
    NOT_APPLICABLE_NON_STRATIFIED_FLOWLINE,
    /** Both gas and liquid inventories required by the derivation are not present. */
    NOT_APPLICABLE_SINGLE_PHASE,
    /** Oil-water-gas application is rejected unless the caller selects the liquid-mixture basis. */
    NOT_VALIDATED_THREE_PHASE,
    /**
     * The riser has more than one rising limb. The metrics are reported with the net riser height, but the Taitel
     * condition has not been compared with measurements for this shape, so no stable or unstable verdict is given.
     */
    NOT_VALIDATED_MULTI_LIMB_RISER
  }

  /** Outcome of the all-oil / all-water bracketing of an oil-water-gas system. */
  public enum ThreePhaseBound {
    /** The system is not three-phase, the densities were not supplied, or another validity gate failed. */
    NOT_AVAILABLE,
    /** The Taitel condition predicts stable operation for both the all-oil and the all-water liquid. */
    STABLE_FOR_BOTH_BOUNDS,
    /** The Taitel condition predicts possible severe slugging for both the all-oil and the all-water liquid. */
    UNSTABLE_FOR_BOTH_BOUNDS,
    /** The two bounds disagree; the outcome depends on the liquid composition in the riser. */
    INCONCLUSIVE
  }

  /**
   * Optional steady rate evidence from the solved inlet and the riser geometry.
   *
   * @param ratio gas pressure rise divided by hydrostatic pressure rise over the whole riser
   * @param firstLimbRatio the same ratio while only the first rising limb fills
   * @param fillingTimeSeconds time in seconds to deliver one riser volume of liquid
   */
  private record BuildUp(double ratio, double firstLimbRatio, double fillingTimeSeconds) implements Serializable {
    private static final long serialVersionUID = 1L;
  }

  /**
   * Shape of a constant-area riser that starts at its lowest point and ends with a rising limb, and the topside piping
   * after it.
   *
   * @param risingLimbs number of rising limbs separated by level or descending sections
   * @param netHeightM elevation of the riser top above the riser base in m
   * @param firstLimbHeightM elevation of the first crest above the riser base in m
   * @param firstLimbLengthM pipe length of the first rising limb in m
   * @param totalRiseM sum of the heights of all rising limbs in m
   * @param topsideSections number of sections after the riser top
   * @param topsideLengthM pipe length after the riser top in m
   */
  private record RiserGeometry(int risingLimbs, double netHeightM, double firstLimbHeightM, double firstLimbLengthM,
      double totalRiseM, int topsideSections, double topsideLengthM) implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * Describe a continuously rising riser.
     *
     * @param heightM vertical height in m
     * @return geometry with one limb; its pipe length is not known and is NaN
     */
    private static RiserGeometry singleLimb(double heightM) {
      return new RiserGeometry(1, heightM, heightM, Double.NaN, heightM, 0, 0.0);
    }
  }

  /** Immutable input descriptor for one flowline-riser system. */
  public static final class Input implements Serializable {
    private static final long serialVersionUID = 1L;

    private final double upstreamGasVolumeM3;
    private final double riserAreaM2;
    private final double riserHeightM;
    private final double separatorPressurePa;
    private final double staticChokePressureDropPa;
    private final double liquidDensityKgPerM3;
    private final double riserLiquidHoldup;
    private final double gasCapVoidFraction;
    private final boolean validFlowlineRiserTopology;
    private final boolean flowlineStratified;
    private final boolean flowlineContainsGasAndLiquid;
    private final boolean threePhase;
    private final boolean liquidMixtureBasis;
    private final double oilDensityKgPerM3;
    private final double waterDensityKgPerM3;
    private final BuildUp buildUp;
    private final RiserGeometry riserGeometry;

    private Input(Builder builder) {
      upstreamGasVolumeM3 = nonNegative(builder.upstreamGasVolumeM3, "upstreamGasVolumeM3");
      riserAreaM2 = positive(builder.riserAreaM2, "riserAreaM2");
      riserHeightM = positive(builder.riserHeightM, "riserHeightM");
      separatorPressurePa = positive(builder.separatorPressurePa, "separatorPressurePa");
      staticChokePressureDropPa = nonNegative(builder.staticChokePressureDropPa, "staticChokePressureDropPa");
      liquidDensityKgPerM3 = positive(builder.liquidDensityKgPerM3, "liquidDensityKgPerM3");
      riserLiquidHoldup = fraction(builder.riserLiquidHoldup, "riserLiquidHoldup", true);
      gasCapVoidFraction = fraction(builder.gasCapVoidFraction, "gasCapVoidFraction", false);
      validFlowlineRiserTopology = builder.validFlowlineRiserTopology;
      flowlineStratified = builder.flowlineStratified;
      flowlineContainsGasAndLiquid = builder.flowlineContainsGasAndLiquid;
      threePhase = builder.threePhase;
      liquidMixtureBasis = builder.liquidMixtureBasis;
      oilDensityKgPerM3 = optionalPositive(builder.oilDensityKgPerM3, "oilDensityKgPerM3");
      waterDensityKgPerM3 = optionalPositive(builder.waterDensityKgPerM3, "waterDensityKgPerM3");
      buildUp = builder.buildUp;
      riserGeometry = builder.riserGeometry == null ? RiserGeometry.singleLimb(riserHeightM) : builder.riserGeometry;
    }

    /**
     * Creates a builder. Numeric quantities without documented defaults must be supplied; applicability flags default
     * to false and must be confirmed explicitly.
     */
    public static Builder builder() {
      return new Builder();
    }

    public double getUpstreamGasVolumeM3() {
      return upstreamGasVolumeM3;
    }

    public double getRiserAreaM2() {
      return riserAreaM2;
    }

    /** Returns the net height in m from the riser base to the riser top; this is the height used in the criterion. */
    public double getRiserHeightM() {
      return riserHeightM;
    }

    /** Returns the number of rising limbs; one for a continuously rising riser. */
    public int getRisingLimbCount() {
      return riserGeometry.risingLimbs();
    }

    /** Returns absolute separator pressure in Pa. */
    public double getSeparatorPressurePa() {
      return separatorPressurePa;
    }

    /** Returns the optional static choke pressure drop in Pa. */
    public double getStaticChokePressureDropPa() {
      return staticChokePressureDropPa;
    }

    public double getLiquidDensityKgPerM3() {
      return liquidDensityKgPerM3;
    }

    public double getRiserLiquidHoldup() {
      return riserLiquidHoldup;
    }

    /** Returns gas-cap void fraction alpha-prime. */
    public double getGasCapVoidFraction() {
      return gasCapVoidFraction;
    }

    public boolean hasValidFlowlineRiserTopology() {
      return validFlowlineRiserTopology;
    }

    public boolean isFlowlineStratified() {
      return flowlineStratified;
    }

    /** Return whether gas and liquid are both present in the feeding flowline. */
    public boolean flowlineContainsGasAndLiquid() {
      return flowlineContainsGasAndLiquid;
    }

    public boolean isThreePhase() {
      return threePhase;
    }

    /** Returns whether oil and water are evaluated as one liquid with their mixture density. */
    public boolean isLiquidMixtureBasis() {
      return liquidMixtureBasis;
    }

    /** Returns oil density in kg/m3 used for three-phase bounds, or NaN when not supplied. */
    public double getOilDensityKgPerM3() {
      return oilDensityKgPerM3;
    }

    /** Returns water density in kg/m3 used for three-phase bounds, or NaN when not supplied. */
    public double getWaterDensityKgPerM3() {
      return waterDensityKgPerM3;
    }

    /** Returns whether both densities needed for three-phase bounds were supplied. */
    public boolean hasThreePhaseDensities() {
      return !Double.isNaN(oilDensityKgPerM3) && !Double.isNaN(waterDensityKgPerM3);
    }

    /** Builder for {@link Input}. */
    public static final class Builder {
      private double upstreamGasVolumeM3 = Double.NaN;
      private double riserAreaM2 = Double.NaN;
      private double riserHeightM = Double.NaN;
      private double separatorPressurePa = Double.NaN;
      private double staticChokePressureDropPa;
      private double liquidDensityKgPerM3 = Double.NaN;
      private double riserLiquidHoldup = Double.NaN;
      private double gasCapVoidFraction = 0.89;
      private boolean validFlowlineRiserTopology;
      private boolean flowlineStratified;
      private boolean flowlineContainsGasAndLiquid;
      private boolean threePhase;
      private boolean liquidMixtureBasis;
      private double oilDensityKgPerM3 = Double.NaN;
      private double waterDensityKgPerM3 = Double.NaN;
      private BuildUp buildUp;
      private RiserGeometry riserGeometry;

      private Builder() {
      }

      public Builder upstreamGasVolumeM3(double value) {
        upstreamGasVolumeM3 = value;
        return this;
      }

      public Builder riserAreaM2(double value) {
        riserAreaM2 = value;
        return this;
      }

      public Builder riserHeightM(double value) {
        riserHeightM = value;
        return this;
      }

      /** Sets absolute pressure at the riser outlet in Pa. */
      public Builder separatorPressurePa(double value) {
        separatorPressurePa = value;
        return this;
      }

      /** Sets a fixed choke pressure drop in Pa; dynamic choke response is outside the model. */
      public Builder staticChokePressureDropPa(double value) {
        staticChokePressureDropPa = value;
        return this;
      }

      public Builder liquidDensityKgPerM3(double value) {
        liquidDensityKgPerM3 = value;
        return this;
      }

      public Builder riserLiquidHoldup(double value) {
        riserLiquidHoldup = value;
        return this;
      }

      /**
       * Sets alpha-prime. The default 0.89 is the air-water value used in Taitel's comparison; applications outside
       * that basis should provide a justified value.
       */
      public Builder gasCapVoidFraction(double value) {
        gasCapVoidFraction = value;
        return this;
      }

      public Builder validFlowlineRiserTopology(boolean value) {
        validFlowlineRiserTopology = value;
        return this;
      }

      public Builder flowlineStratified(boolean value) {
        flowlineStratified = value;
        return this;
      }

      /** Set whether both phases are present in the feeding flowline. */
      public Builder flowlineContainsGasAndLiquid(boolean value) {
        flowlineContainsGasAndLiquid = value;
        return this;
      }

      public Builder threePhase(boolean value) {
        threePhase = value;
        return this;
      }

      /**
       * Selects evaluation of a gas-oil-water system with oil and water as one liquid.
       *
       * <p>
       * The supplied liquid density must then be the oil-water mixture density in the riser. The default is false,
       * which returns {@link Status#NOT_VALIDATED_THREE_PHASE} for a three-phase system.
       * </p>
       *
       * @param value true to evaluate a three-phase system on the liquid-mixture basis
       * @return this builder
       */
      public Builder treatLiquidsAsMixture(boolean value) {
        liquidMixtureBasis = value;
        return this;
      }

      /** Sets the oil density in kg/m3 for three-phase bounds; optional, leave unset (NaN) when unknown. */
      public Builder oilDensityKgPerM3(double value) {
        oilDensityKgPerM3 = value;
        return this;
      }

      /** Sets the water density in kg/m3 for three-phase bounds; optional, leave unset (NaN) when unknown. */
      public Builder waterDensityKgPerM3(double value) {
        waterDensityKgPerM3 = value;
        return this;
      }

      public Input build() {
        return new Input(this);
      }
    }
  }

  /** Immutable diagnostic result. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;

    private final Status status;
    private final double criticalTopPressurePa;
    private final double effectiveTopPressurePa;
    private final double pressureMarginPa;
    private final double stabilityRatio;
    private final double gasExpansionHeadM;
    private final boolean liquidMixtureBasis;
    private final ThreePhaseBound threePhaseBound;
    private final double criticalTopPressureLowerBoundPa;
    private final double criticalTopPressureUpperBoundPa;
    private final BuildUp buildUp;
    private final RiserGeometry riserGeometry;

    private Result(Status status, double criticalTopPressurePa, double effectiveTopPressurePa, double pressureMarginPa,
        double stabilityRatio, double gasExpansionHeadM, boolean liquidMixtureBasis, BuildUp buildUp,
        RiserGeometry riserGeometry) {
      this(status, criticalTopPressurePa, effectiveTopPressurePa, pressureMarginPa, stabilityRatio, gasExpansionHeadM,
          liquidMixtureBasis, buildUp, riserGeometry, ThreePhaseBound.NOT_AVAILABLE, Double.NaN, Double.NaN);
    }

    private Result(Status status, double criticalTopPressurePa, double effectiveTopPressurePa, double pressureMarginPa,
        double stabilityRatio, double gasExpansionHeadM, boolean liquidMixtureBasis, BuildUp buildUp,
        RiserGeometry riserGeometry, ThreePhaseBound threePhaseBound, double criticalTopPressureLowerBoundPa,
        double criticalTopPressureUpperBoundPa) {
      this.threePhaseBound = threePhaseBound;
      this.criticalTopPressureLowerBoundPa = criticalTopPressureLowerBoundPa;
      this.criticalTopPressureUpperBoundPa = criticalTopPressureUpperBoundPa;
      this.status = status;
      this.criticalTopPressurePa = criticalTopPressurePa;
      this.effectiveTopPressurePa = effectiveTopPressurePa;
      this.pressureMarginPa = pressureMarginPa;
      this.stabilityRatio = stabilityRatio;
      this.gasExpansionHeadM = gasExpansionHeadM;
      this.liquidMixtureBasis = liquidMixtureBasis;
      this.buildUp = buildUp;
      this.riserGeometry = riserGeometry;
    }

    public Status getStatus() {
      return status;
    }

    public boolean isApplicable() {
      return status == Status.STABLE || status == Status.UNSTABLE;
    }

    public boolean isStable() {
      return status == Status.STABLE;
    }

    /**
     * Check for an applicable screen that predicts severe slugging. False is not a stable verdict: it also covers every
     * status for which {@link #isApplicable()} is false.
     *
     * @return true only for {@link Status#UNSTABLE}
     */
    public boolean isSevereSluggingPossible() {
      return status == Status.UNSTABLE;
    }

    public double getCriticalTopPressurePa() {
      return criticalTopPressurePa;
    }

    public double getEffectiveTopPressurePa() {
      return effectiveTopPressurePa;
    }

    public double getPressureMarginPa() {
      return pressureMarginPa;
    }

    public double getStabilityRatio() {
      return stabilityRatio;
    }

    public double getGasExpansionHeadM() {
      return gasExpansionHeadM;
    }

    /**
     * Compare pressure rise in blocked upstream gas with hydrostatic head growth as liquid fills the riser. Below one,
     * the liquid head can grow faster. This independent Bøe/Pots screen does not change the Taitel classification. It
     * assumes steady forward inlet rates and ideal isothermal gas compression.
     *
     * @return dimensionless pressure-rate ratio, or NaN for an inapplicable screen or missing forward rates
     */
    public double getPressureBuildUpRatio() {
      return buildUp == null ? Double.NaN : buildUp.ratio();
    }

    /**
     * Compare the same two pressure rates while only the first rising limb fills, from the riser base to the first
     * crest. Blockage starts there. The head grows faster than the average over a riser with downward limbs, unless the
     * first limb is much less steep than the later ones. The value equals {@link #getPressureBuildUpRatio()} for a
     * riser with one limb.
     *
     * @return dimensionless pressure-rate ratio, or NaN for an inapplicable screen or missing forward rates
     */
    public double getFirstLimbPressureBuildUpRatio() {
      return buildUp == null ? Double.NaN : buildUp.firstLimbRatio();
    }

    /**
     * Get the number of rising limbs of the screened riser.
     *
     * @return one for a continuously rising riser, more for an S-riser or wave shape, 0 when the screen was not
     * evaluated
     */
    public int getRisingLimbCount() {
      return riserGeometry == null ? 0 : riserGeometry.risingLimbs();
    }

    /**
     * Get the riser height used in the criterion and in the pressure build-up ratio.
     *
     * @return elevation of the riser top above the riser base in m, or NaN when the screen was not evaluated
     */
    public double getNetRiserHeightM() {
      return riserGeometry == null ? Double.NaN : riserGeometry.netHeightM();
    }

    /**
     * Get the height of the first rising limb.
     *
     * @return elevation of the first crest above the riser base in m, or NaN when the screen was not evaluated
     */
    public double getFirstLimbHeightM() {
      return riserGeometry == null ? Double.NaN : riserGeometry.firstLimbHeightM();
    }

    /**
     * Get the liquid column height with liquid in all rising limbs and gas in all downward limbs.
     *
     * @return sum of the heights of all rising limbs in m, or NaN when the screen was not evaluated
     */
    public double getTotalRiseM() {
      return riserGeometry == null ? Double.NaN : riserGeometry.totalRiseM();
    }

    /**
     * Get the number of sections after the riser top that were left out as topside piping. They are the last sections
     * of the line.
     *
     * @return number of level or slightly descending sections after the last rising limb, 0 when there are none or the
     * screen was not evaluated
     */
    public int getTopsideSectionCount() {
      return riserGeometry == null ? 0 : riserGeometry.topsideSections();
    }

    /**
     * Get the pipe length after the riser top that was left out as topside piping.
     *
     * @return length in m, 0 when the riser ends at the outlet, or NaN when the screen was not evaluated
     */
    public double getTopsideLengthM() {
      return riserGeometry == null ? Double.NaN : riserGeometry.topsideLengthM();
    }

    /**
     * Estimate the time to fill an initially empty riser at the steady inlet liquid rate with no liquid outflow. This
     * volume balance excludes fallback, compression and blowout and cannot predict the cycle period.
     *
     * @return filling time in seconds, or NaN for an inapplicable screen or missing forward rates
     */
    public double getRiserFillingTimeSeconds() {
      return buildUp == null ? Double.NaN : buildUp.fillingTimeSeconds();
    }

    /**
     * Returns whether the result is for a gas-oil-water system with oil and water taken as one liquid.
     *
     * @return true when the classification rests on the unvalidated liquid-mixture basis
     */
    public boolean isLiquidMixtureBasis() {
      return liquidMixtureBasis;
    }

    /**
     * Returns the all-oil / all-water bracketing outcome for an oil-water-gas system. This is a screening bracket of
     * the two-phase criterion, not a validated three-phase prediction; {@link #isApplicable()} stays false.
     */
    public ThreePhaseBound getThreePhaseBound() {
      return threePhaseBound;
    }

    /** Returns the critical top pressure in Pa for the lighter liquid, or NaN when bounds are not available. */
    public double getCriticalTopPressureLowerBoundPa() {
      return criticalTopPressureLowerBoundPa;
    }

    /** Returns the critical top pressure in Pa for the heavier liquid, or NaN when bounds are not available. */
    public double getCriticalTopPressureUpperBoundPa() {
      return criticalTopPressureUpperBoundPa;
    }
  }

  /**
   * Locate a continuously rising, constant-area riser after a level or descending feeder. The same one-degree
   * inclination threshold and relative area tolerance apply as in the explicit section screen. A diameter change at the
   * bend is allowed, and so is level or slightly descending topside piping after the riser top. An intermediate crest
   * makes the single-riser interpretation ambiguous.
   *
   * @param sections pipe sections in flow direction
   * @return first rising section, or -1 when the geometry does not describe one flowline and riser
   */
  public static int findRiserBase(TwoFluidSection[] sections) {
    int base = findScreeningRiserBase(sections);
    return base > 0 && describeRiser(sections, base).risingLimbs() == 1 ? base : -1;
  }

  /**
   * Locate the base of a constant-area riser that may have more than one rising limb. The base is the first rising
   * section after a level or descending feeder. It must also be the lowest point of the riser, and the riser must end
   * with a rising limb, apart from level or slightly descending topside piping; otherwise the liquid that blocks the
   * gas can collect at another place than the base.
   *
   * @param sections pipe sections in flow direction
   * @return first rising section, or -1 when the geometry does not describe one flowline and riser
   */
  public static int findScreeningRiserBase(TwoFluidSection[] sections) {
    if (sections == null || sections.length < 2) {
      return -1;
    }
    int base = 0;
    while (base < sections.length && hasUsableGeometry(sections[base])
        && sections[base].getInclination() <= LEVEL_LIMIT) {
      base++;
    }
    return base > 0 && describeRiser(sections, base) != null ? base : -1;
  }

  /**
   * Check that a section has the finite dimensions needed to classify the line.
   *
   * @param section candidate section, possibly null
   * @return true when inclination, length and area can be used
   */
  private static boolean hasUsableGeometry(TwoFluidSection section) {
    return section != null && Double.isFinite(section.getInclination()) && section.getLength() > 0.0
        && Double.isFinite(section.getLength()) && section.getArea() > 0.0 && Double.isFinite(section.getArea());
  }

  /**
   * Find where the riser ends and the topside piping starts. The walk goes from the outlet towards the riser base and
   * stops at the first section that rises or descends too steeply, so a level step between two limbs stays in the
   * riser. The bore is not checked, because the topside piping is not part of the riser column.
   *
   * @param sections pipe sections in flow direction
   * @param base index of the first riser section
   * @return index of the first topside section, or the number of sections when there is no topside piping
   */
  private static int findRiserEnd(TwoFluidSection[] sections, int base) {
    int end = sections.length;
    while (end > base && hasUsableGeometry(sections[end - 1]) && sections[end - 1].getInclination() <= LEVEL_LIMIT
        && sections[end - 1].getInclination() >= -TOPSIDE_DESCENT_LIMIT) {
      end--;
    }
    return end;
  }

  /**
   * Walk once along the riser and collect the heights of its limbs. A new limb starts where a rising section follows a
   * level or descending one, with the same one-degree limit as for the feeder. Topside piping after the last limb is
   * measured separately.
   *
   * @param sections pipe sections in flow direction
   * @param base index of the first riser section
   * @return riser geometry, or null when the sections from the base onward are not one constant-area riser that starts
   * at its lowest point and ends with a rising limb or with topside piping after it
   */
  private static RiserGeometry describeRiser(TwoFluidSection[] sections, int base) {
    int limbs = 0;
    double elevation = 0.0;
    double firstLimbHeight = 0.0;
    double firstLimbLength = 0.0;
    double totalRise = 0.0;
    boolean rising = false;
    int riserEnd = findRiserEnd(sections, base);
    for (int i = base; i < riserEnd; i++) {
      TwoFluidSection section = sections[i];
      if (!hasUsableGeometry(section) || !matchesRiserArea(section, sections[base].getArea())) {
        return null;
      }
      boolean wasRising = rising;
      rising = section.getInclination() > LEVEL_LIMIT;
      double rise = Math.sin(section.getInclination()) * section.getLength();
      elevation += rise;
      if (rising) {
        limbs += wasRising ? 0 : 1;
        totalRise += rise;
      }
      if (rising && limbs == 1) {
        firstLimbHeight += rise;
        firstLimbLength += section.getLength();
      }
      // A first section that does not rise, or a sag at or below the base, means that the base is not the low point.
      if (limbs == 0 || !(elevation > 0.0)) {
        return null;
      }
    }
    double topsideLength = 0.0;
    double topsideRise = 0.0;
    for (int i = riserEnd; i < sections.length; i++) {
      topsideLength += sections[i].getLength();
      topsideRise += Math.sin(sections[i].getInclination()) * sections[i].getLength();
    }
    // An outlet at or below the riser base would make the outlet the low point of the line.
    if (!rising || !(elevation + topsideRise > 0.0)) {
      return null;
    }
    return new RiserGeometry(limbs, elevation, firstLimbHeight, firstLimbLength, totalRise, sections.length - riserEnd,
        topsideLength);
  }

  /**
   * Check the constant-area assumption of the Taitel screen.
   *
   * @param section candidate riser section
   * @param area cross-sectional area at the riser base in m2
   * @return true when the area agrees within the relative tolerance
   */
  private static boolean matchesRiserArea(TwoFluidSection section, double area) {
    return Math.abs(section.getArea() - area) <= RISER_AREA_TOLERANCE * area;
  }

  /**
   * Return the same inapplicable result as explicit evaluation when a single riser cannot be identified.
   *
   * @return result with invalid topology status and unavailable metrics
   */
  public static Result invalidTopology() {
    return notApplicable(Status.NOT_APPLICABLE_INVALID_TOPOLOGY);
  }

  /**
   * Build a system descriptor from solved pipe sections.
   *
   * <p>
   * Sections before {@code riserBaseSection} form the level or downward-inclined feeder. Their gas-filled cell volumes
   * are summed using each section's own area, so a flowline-to-riser diameter change is permitted. Sections from
   * {@code riserBaseSection} onward must form a constant-area riser that starts at its lowest point and ends rising.
   * Level or slightly descending sections after the riser top are topside piping and do not count in the riser height,
   * volume, holdup or density. A riser with more than one rising limb is accepted, and {@link #evaluate(Input)} then
   * reports {@link Status#NOT_VALIDATED_MULTI_LIMB_RISER}. The last section pressure is interpreted as the absolute
   * pressure at the riser top.
   * </p>
   *
   * @param sections solved sections in flow direction
   * @param riserBaseSection index of the first continuously rising section
   * @param gasCapVoidFraction void fraction alpha-prime in the penetrating gas cap
   * @param staticChokePressureDropPa fixed pressure drop between the riser outlet and separator, in Pa
   * @return immutable system input with geometry, inventory, phase, and flow-regime evidence
   */
  public static Input fromSections(TwoFluidSection[] sections, int riserBaseSection, double gasCapVoidFraction,
      double staticChokePressureDropPa) {
    return fromSections(sections, riserBaseSection, gasCapVoidFraction, staticChokePressureDropPa, false);
  }

  /**
   * Build a system descriptor from solved pipe sections, optionally on the liquid-mixture basis.
   *
   * <p>
   * The riser liquid density is the liquid mass in the riser divided by its liquid volume. Where a section holds both
   * oil and water the mass is taken from the two holdups and densities, so the value is the in-situ mixture density of
   * the column and not the density of the flowing stream.
   * </p>
   *
   * @param sections solved sections in flow direction
   * @param riserBaseSection index of the first continuously rising section
   * @param gasCapVoidFraction void fraction alpha-prime in the penetrating gas cap
   * @param staticChokePressureDropPa fixed pressure drop between the riser outlet and separator, in Pa
   * @param treatLiquidsAsMixture true to evaluate a gas-oil-water system with oil and water as one liquid
   * @return immutable system input with geometry, inventory, phase, and flow-regime evidence
   */
  public static Input fromSections(TwoFluidSection[] sections, int riserBaseSection, double gasCapVoidFraction,
      double staticChokePressureDropPa, boolean treatLiquidsAsMixture) {
    if (sections == null || sections.length < 2 || sections[sections.length - 1] == null) {
      throw new IllegalArgumentException("sections must contain a flowline and riser");
    }
    return fromSections(sections, riserBaseSection, gasCapVoidFraction, staticChokePressureDropPa,
        treatLiquidsAsMixture, 0.0, sections[sections.length - 1].getPressure());
  }

  /**
   * Extract the system state with an explicit outlet pressure and additional upstream gas storage. The latter
   * represents connected gas space at flowline conditions. Only volume outside the pipe should be supplied.
   *
   * @param sections solved sections in flow direction
   * @param riserBaseSection index of the first continuously rising section
   * @param gasCapVoidFraction void fraction in the penetrating gas cap
   * @param staticChokePressureDropPa additional pressure drop from riser outlet to separator, in Pa
   * @param treatLiquidsAsMixture true to screen oil and water as one liquid
   * @param additionalGasVolumeM3 external gas space in m3, zero if absent
   * @param outletPressurePa absolute pressure downstream of the specified choke drop, in Pa
   * @return immutable system input including steady rate evidence when available
   * @throws IllegalArgumentException if section data, index or physical inputs are invalid
   */
  public static Input fromSections(TwoFluidSection[] sections, int riserBaseSection, double gasCapVoidFraction,
      double staticChokePressureDropPa, boolean treatLiquidsAsMixture, double additionalGasVolumeM3,
      double outletPressurePa) {
    if (sections == null || sections.length < 2) {
      throw new IllegalArgumentException("sections must contain a flowline and riser");
    }
    if (riserBaseSection <= 0 || riserBaseSection >= sections.length) {
      throw new IllegalArgumentException("riserBaseSection must be between 1 and sections.length - 1");
    }

    if (sections[riserBaseSection] == null) {
      throw new IllegalArgumentException("sections must not contain null entries");
    }
    double referenceArea = sections[riserBaseSection].getArea();
    double upstreamGasVolume = nonNegative(additionalGasVolumeM3, "additionalGasVolumeM3");
    double riserVolume = 0.0;
    double riserLiquidVolume = 0.0;
    double riserLiquidMass = 0.0;
    double riserOilVolume = 0.0;
    double riserOilMass = 0.0;
    double riserWaterVolume = 0.0;
    double riserWaterMass = 0.0;
    double riserHeight = 0.0;
    RiserGeometry riserGeometry = describeRiser(sections, riserBaseSection);
    boolean topologyValid = riserGeometry != null;
    int riserEnd = topologyValid ? sections.length - riserGeometry.topsideSections() : sections.length;
    boolean flowlineStratified = true;
    boolean flowlineContainsGasAndLiquid = false;
    boolean threePhase = false;

    for (int i = 0; i < sections.length; i++) {
      TwoFluidSection section = sections[i];
      if (section == null) {
        throw new IllegalArgumentException("sections must not contain null entries");
      }
      double cellVolume = section.getArea() * section.getLength();
      if (section.getOilHoldup() > 1.0e-10 && section.getWaterHoldup() > 1.0e-10) {
        threePhase = true;
      }

      if (i < riserBaseSection) {
        upstreamGasVolume += section.getGasHoldup() * cellVolume;
        topologyValid &= section.getInclination() <= LEVEL_LIMIT;
        if (section.getGasHoldup() > 1.0e-10 && section.getLiquidHoldup() > 1.0e-10) {
          flowlineContainsGasAndLiquid = true;
          PipeSection.FlowRegime regime = section.getFlowRegime();
          flowlineStratified &= regime == PipeSection.FlowRegime.STRATIFIED_SMOOTH
              || regime == PipeSection.FlowRegime.STRATIFIED_WAVY;
        }
      } else if (i < riserEnd) {
        riserHeight += Math.sin(section.getInclination()) * section.getLength();
        riserVolume += cellVolume;
        double liquidVolume = section.getLiquidHoldup() * cellVolume;
        riserLiquidVolume += liquidVolume;
        riserLiquidMass += liquidVolume * columnLiquidDensity(section);
        double oilVolume = section.getOilHoldup() * cellVolume;
        double waterVolume = section.getWaterHoldup() * cellVolume;
        riserOilVolume += oilVolume;
        riserOilMass += oilVolume * section.getOilDensity();
        riserWaterVolume += waterVolume;
        riserWaterMass += waterVolume * section.getWaterDensity();
      }
    }

    flowlineStratified &= flowlineContainsGasAndLiquid;
    double riserLiquidHoldup = riserVolume > 0.0 ? riserLiquidVolume / riserVolume : 0.0;
    double liquidDensity = riserLiquidVolume > 0.0 ? riserLiquidMass / riserLiquidVolume : 1.0;
    // Densities for the three-phase bracket; left unset unless both liquids are present in the riser
    double oilDensity = riserOilVolume > 0.0 ? riserOilMass / riserOilVolume : Double.NaN;
    double waterDensity = riserWaterVolume > 0.0 ? riserWaterMass / riserWaterVolume : Double.NaN;
    if (!threePhase || !(oilDensity > 0.0) || !(waterDensity > 0.0)) {
      oilDensity = Double.NaN;
      waterDensity = Double.NaN;
    }

    Input.Builder builder = Input.builder().upstreamGasVolumeM3(upstreamGasVolume).riserAreaM2(referenceArea)
        .riserHeightM(Math.max(riserHeight, 1.0e-12)).separatorPressurePa(outletPressurePa)
        .staticChokePressureDropPa(staticChokePressureDropPa).liquidDensityKgPerM3(liquidDensity)
        .riserLiquidHoldup(riserLiquidHoldup).gasCapVoidFraction(gasCapVoidFraction)
        .validFlowlineRiserTopology(topologyValid).flowlineStratified(flowlineStratified)
        .flowlineContainsGasAndLiquid(flowlineContainsGasAndLiquid).threePhase(threePhase)
        .treatLiquidsAsMixture(treatLiquidsAsMixture).oilDensityKgPerM3(oilDensity).waterDensityKgPerM3(waterDensity);
    if (riserGeometry != null) {
      builder.riserGeometry = riserGeometry;
      builder.buildUp = estimateBuildUp(sections[0], upstreamGasVolume, referenceArea, riserVolume, riserGeometry,
          liquidDensity);
    }
    return builder.build();
  }

  /**
   * Estimate the pressure-rate ratio of Malekzadeh (2012),
   * <a href= "https://repository.tudelft.nl/record/uuid:b034c1e8-4226-4355-8fce-6f5ae642a5c0">Severe slugging in
   * gas-liquid two-phase pipe flow</a>, Eq. (10.2). At constant temperature, inlet p Qg equals reference p0 Qg0 for
   * ideal gas. With the gas blocked in a fixed volume Vg its pressure rises at p Qg / Vg. NeqSim includes connected gas
   * space in Vg (see section 10.5) and divides the full liquid head by the empty-riser filling time Vr / Ql. This
   * averages the slope of inclined risers and reduces to the published ratio for a vertical riser of flowline diameter.
   * The ratio is evaluated twice: with the net height and full volume, and with the height and volume of the first
   * limb.
   *
   * @param inlet first flowline cell, providing local absolute pressure and actual volume rates
   * @param gasVolume gas space upstream of the bend in m3
   * @param riserArea riser cross-section in m2
   * @param riserVolume geometric riser volume in m3
   * @param riser riser shape
   * @param density mean in-situ liquid density in kg/m3
   * @return steady scales, or null if forward flow and a positive pressure rise cannot be established
   */
  private static BuildUp estimateBuildUp(TwoFluidSection inlet, double gasVolume, double riserArea, double riserVolume,
      RiserGeometry riser, double density) {
    double gasRate = inlet.getArea() * inlet.getGasHoldup() * inlet.getGasVelocity();
    double liquidRate = inlet.getArea() * inlet.getLiquidHoldup() * inlet.getLiquidVelocity();
    if (inlet.getOilHoldup() > 0.0 && inlet.getWaterHoldup() > 0.0) {
      // Bulk liquid velocity can be mass weighted when the liquids slip.
      liquidRate = inlet.getArea()
          * (inlet.getOilHoldup() * inlet.getOilVelocity() + inlet.getWaterHoldup() * inlet.getWaterVelocity());
    }
    if (!(gasRate > 0.0 && liquidRate > 0.0 && inlet.getPressure() > 0.0 && gasVolume > 0.0)) {
      return null;
    }
    double fillingTime = riserVolume / liquidRate;
    double gasPressureRate = inlet.getPressure() * gasRate / gasVolume;
    double ratio = gasPressureRate * fillingTime / (density * STANDARD_GRAVITY * riser.netHeightM());
    // With one limb both ratios are the same quantity; reuse it so that rounding cannot make them differ.
    double firstLimbRatio = riser.risingLimbs() == 1 ? ratio
        : gasPressureRate * (riserArea * riser.firstLimbLengthM() / liquidRate)
            / (density * STANDARD_GRAVITY * riser.firstLimbHeightM());
    return Double.isFinite(ratio) && ratio > 0.0 ? new BuildUp(ratio, firstLimbRatio, fillingTime) : null;
  }

  /**
   * Returns the density of the liquid a section holds.
   *
   * @param section solved section
   * @return holdup-weighted oil-water density in kg/m3 when both liquids are present with usable densities, otherwise
   * the section liquid density
   */
  private static double columnLiquidDensity(TwoFluidSection section) {
    double oilHoldup = section.getOilHoldup();
    double waterHoldup = section.getWaterHoldup();
    double oilDensity = section.getOilDensity();
    double waterDensity = section.getWaterDensity();
    if (oilHoldup > 1.0e-10 && waterHoldup > 1.0e-10 && oilDensity > 0.0 && waterDensity > 0.0
        && Double.isFinite(oilDensity) && Double.isFinite(waterDensity)) {
      return (oilHoldup * oilDensity + waterHoldup * waterDensity) / (oilHoldup + waterHoldup);
    }
    return section.getLiquidDensity();
  }

  /**
   * Evaluates the input using the Taitel quasi-steady stability condition.
   *
   * <p>
   * For a riser with more than one rising limb the metrics are calculated with the net riser height, and the status is
   * {@link Status#NOT_VALIDATED_MULTI_LIMB_RISER} instead of stable or unstable. A negative pressure margin or a
   * build-up ratio below one is then a reason to run the transient, not a verdict. A gas-oil-water system that is not
   * on the liquid-mixture basis keeps {@link Status#NOT_VALIDATED_THREE_PHASE} for every riser shape.
   * </p>
   *
   * @param input system descriptor
   * @return status and metrics
   * @throws IllegalArgumentException if the input is null
   */
  public static Result evaluate(Input input) {
    if (input == null) {
      throw new IllegalArgumentException("input must not be null");
    }
    if (!input.hasValidFlowlineRiserTopology()) {
      return invalidTopology();
    }
    if (input.isThreePhase() && !input.isLiquidMixtureBasis()) {
      return threePhaseBounds(input);
    }
    if (input.getUpstreamGasVolumeM3() == 0.0 || input.getRiserLiquidHoldup() == 0.0
        || !input.flowlineContainsGasAndLiquid()) {
      return notApplicable(Status.NOT_APPLICABLE_SINGLE_PHASE);
    }
    if (!input.isFlowlineStratified()) {
      return notApplicable(Status.NOT_APPLICABLE_NON_STRATIFIED_FLOWLINE);
    }

    double effectiveTopPressurePa = input.getSeparatorPressurePa() + input.getStaticChokePressureDropPa();
    double gasExpansionHeadM = input.getUpstreamGasVolumeM3()
        / (input.getRiserAreaM2() * input.getGasCapVoidFraction());
    double destabilizingHeadM = gasExpansionHeadM - input.getRiserHeightM();
    double criticalTopPressurePa = Math.max(0.0,
        input.getRiserLiquidHoldup() * input.getLiquidDensityKgPerM3() * STANDARD_GRAVITY * destabilizingHeadM);
    double pressureMarginPa = effectiveTopPressurePa - criticalTopPressurePa;
    double stabilityRatio = criticalTopPressurePa == 0.0 ? Double.POSITIVE_INFINITY
        : effectiveTopPressurePa / criticalTopPressurePa;
    Status status = pressureMarginPa >= 0.0 ? Status.STABLE : Status.UNSTABLE;
    if (input.getRisingLimbCount() > 1) {
      status = Status.NOT_VALIDATED_MULTI_LIMB_RISER;
    }
    return new Result(status, criticalTopPressurePa, effectiveTopPressurePa, pressureMarginPa, stabilityRatio,
        gasExpansionHeadM, input.isThreePhase(), input.buildUp, input.riserGeometry);
  }

  /**
   * Brackets an oil-water-gas system with the two-phase criterion for an all-oil and an all-water riser liquid. The
   * status stays not validated; bounds are reported only when both densities are supplied and the remaining validity
   * gates of the two-phase criterion pass.
   */
  private static Result threePhaseBounds(Input input) {
    boolean otherGatesPass = input.getUpstreamGasVolumeM3() > 0.0 && input.getRiserLiquidHoldup() > 0.0
        && input.flowlineContainsGasAndLiquid() && input.isFlowlineStratified();
    if (!input.hasThreePhaseDensities() || !otherGatesPass) {
      return notApplicable(Status.NOT_VALIDATED_THREE_PHASE);
    }
    double effectiveTopPressurePa = input.getSeparatorPressurePa() + input.getStaticChokePressureDropPa();
    double gasExpansionHeadM = input.getUpstreamGasVolumeM3()
        / (input.getRiserAreaM2() * input.getGasCapVoidFraction());
    double destabilizingHeadM = gasExpansionHeadM - input.getRiserHeightM();
    double lightDensity = Math.min(input.getOilDensityKgPerM3(), input.getWaterDensityKgPerM3());
    double heavyDensity = Math.max(input.getOilDensityKgPerM3(), input.getWaterDensityKgPerM3());
    double lowerPa = Math.max(0.0, input.getRiserLiquidHoldup() * lightDensity * STANDARD_GRAVITY * destabilizingHeadM);
    double upperPa = Math.max(0.0, input.getRiserLiquidHoldup() * heavyDensity * STANDARD_GRAVITY * destabilizingHeadM);
    ThreePhaseBound bound;
    if (effectiveTopPressurePa >= upperPa) {
      bound = ThreePhaseBound.STABLE_FOR_BOTH_BOUNDS;
    } else if (effectiveTopPressurePa < lowerPa) {
      bound = ThreePhaseBound.UNSTABLE_FOR_BOTH_BOUNDS;
    } else {
      bound = ThreePhaseBound.INCONCLUSIVE;
    }
    return new Result(Status.NOT_VALIDATED_THREE_PHASE, Double.NaN, effectiveTopPressurePa, Double.NaN, Double.NaN,
        gasExpansionHeadM, false, null, input.riserGeometry, bound, lowerPa, upperPa);
  }

  private static double optionalPositive(double value, String name) {
    if (Double.isNaN(value)) {
      return Double.NaN;
    }
    return positive(value, name);
  }

  private static Result notApplicable(Status status) {
    return new Result(status, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, false, null, null);
  }

  private static double positive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and > 0");
    }
    return value;
  }

  private static double nonNegative(double value, String name) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException(name + " must be finite and >= 0");
    }
    return value;
  }

  private static double fraction(double value, String name, boolean allowZero) {
    if (!Double.isFinite(value) || value > 1.0 || (allowZero ? value < 0.0 : value <= 0.0)) {
      throw new IllegalArgumentException(name + (allowZero ? " must be in [0, 1]" : " must be in (0, 1]"));
    }
    return value;
  }
}
