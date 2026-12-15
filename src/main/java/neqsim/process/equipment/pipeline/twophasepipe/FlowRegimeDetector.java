package neqsim.process.equipment.pipeline.twophasepipe;

import java.io.Serializable;
import java.util.EnumMap;
import java.util.Map;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.closure.ExactArgumentMemo;

/**
 * Mechanistic flow regime detector based on Taitel-Dukler and Barnea models.
 *
 * <p>
 * Determines the flow pattern in two-phase pipe flow based on local conditions including fluid properties, velocities,
 * pipe geometry and inclination.
 *
 * <p>
 * Supports two detection methods:
 * <ul>
 * <li>MECHANISTIC: Uses Taitel-Dukler (1976) and Barnea (1987) transition criteria</li>
 * <li>MINIMUM_SLIP: Selects flow regime with minimum slip ratio (closest to homogeneous)</li>
 * </ul>
 *
 * <p>
 * References:
 * <ul>
 * <li>Taitel, Y. and Dukler, A.E. (1976) - A Model for Predicting Flow Regime Transitions in Horizontal and Near
 * Horizontal Gas-Liquid Flow</li>
 * <li>Barnea, D. (1987) - A Unified Model for Predicting Flow-Pattern Transitions for the Whole Range of Pipe
 * Inclinations</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlowRegimeDetector implements Serializable {

  private static final long serialVersionUID = 1L;
  private static final double GRAVITY = 9.81;
  private static final double PI = Math.PI;

  /**
   * Flow regime detection method.
   */
  public enum DetectionMethod {
    /** Mechanistic criteria based on Taitel-Dukler and Barnea models. */
    MECHANISTIC,
    /** Select flow regime that gives minimum slip ratio (closest to 1). */
    MINIMUM_SLIP
  }

  /** Current detection method. */
  private DetectionMethod detectionMethod = DetectionMethod.MECHANISTIC;

  /** Select Taitel-Dukler transition B instead of the vertical droplet criterion in horizontal flow. */
  private boolean useEquilibriumLevelAnnularTransition = true;

  /** Blend closures across horizontal regime transitions instead of switching at a point. */
  private boolean blendRegimeTransitions = true;

  /** Require the local liquid inventory to admit a thin film before selecting inclined annular flow. */
  private boolean useInclinedFilmBridgingCriterion;

  /** Blend inclined annular and slug closures across their gas-lift and optional film boundaries. */
  private boolean blendInclinedAnnularSlugTransitions;

  /**
   * Blend the Taitel-Barnea-Dukler turbulent-breakup and packing boundaries with the adjoining non-dispersed regime.
   */
  private boolean blendDispersedBubbleTransitions;

  /** Half-width of the Kelvin-Helmholtz blending band, as a fraction of the critical gas velocity. */
  private static final double KH_TRANSITION_BAND = 0.15;

  /** Half-width of the blending band around the bridging limit, as a liquid-fraction difference. */
  private static final double LEVEL_TRANSITION_BAND = 0.08;

  /** Half-width of the inclined annular gas-lift blend, as a fraction of its critical velocity. */
  private static final double ANNULAR_GAS_LIFT_TRANSITION_BAND = 0.15;

  /** Half-width of the dispersed-bubble turbulent-breakup blend in critical-mixture-velocity ratio. */
  private static final double DISPERSED_BUBBLE_VELOCITY_RATIO_BAND = 0.15;

  /** Half-width of the dispersed-bubble packing blend in no-slip gas volume fraction. */
  private static final double DISPERSED_BUBBLE_VOID_FRACTION_BAND = 0.08;

  /** Gas viscosity as a fraction of the liquid viscosity, used only when the section carries none. */
  private static final double DEGENERATE_GAS_VISCOSITY_FRACTION = 0.01;

  /** Jeffreys sheltering coefficient used by Taitel-Dukler transition D. */
  private static final double SHELTERING_COEFFICIENT = 0.01;

  /**
   * Liquid fraction above which the liquid can bridge the bore, so annular flow cannot be sustained.
   *
   * <p>
   * Barnea (1987) blockage criterion. A stable liquid slug needs a liquid fraction of about 0.48 in its body; bridging
   * becomes possible once the film holds half of that, so annular flow requires an in-situ liquid fraction below 0.24.
   * </p>
   */
  private static final double ANNULAR_BRIDGING_HOLDUP = 0.24;

  /**
   * Void fraction above which bubbles touch and a liquid-continuous bubble flow cannot exist (Taitel et al., 1980).
   */
  private static final double BUBBLE_PACKING_VOID_FRACTION = 0.52;

  /**
   * Whether the horizontal annular transition uses the equilibrium liquid level.
   *
   * @return true when Taitel-Dukler transition B is used
   */
  public boolean isUseEquilibriumLevelAnnularTransition() {
    return useEquilibriumLevelAnnularTransition;
  }

  /**
   * Select how the horizontal branch decides annular flow.
   *
   * <p>
   * The default path uses {@code isAnnularFlow}, which is the vertical droplet-entrainment criterion
   * {@code U_SG > 3.1 * (sigma * g * drho / rhoG^2)^0.25}, and checks it ahead of the stratified/slug transition. In
   * horizontal flow that threshold is small - about 1.6 m/s for a 200 mm gas line and 0.75 m/s for a 14-inch
   * high-pressure export line - so it short-circuits the flow map and classifies effectively every gas pipeline as
   * annular regardless of its liquid level, which then solves it with a thin-film closure.
   * </p>
   *
   * <p>
   * Enabling this selects the horizontal criterion of Taitel and Dukler (1976): after the Kelvin-Helmholtz instability
   * has lifted the stratified layer, the branch is set by the equilibrium liquid level, annular below
   * {@code h_L/D = 0.5} and intermittent above it. Measured against a reference two-fluid simulator on a 73.8 km
   * gas-condensate export line at 4 MSm3/d, this moves the holdup ratio from 0.84 to 1.02 on the median and from 0.83
   * to 0.96 on the mean, with pressure drop unchanged, and it correctly keeps the export line annular at 8.5 m/s while
   * reclassifying a 200 mm line at 1.6 m/s as stratified-wavy and slug.
   * </p>
   *
   * <p>
   * This is the default. It was held back while the hold-up closures it routes to had no usable inclination response:
   * on a 5 km 200 mm undulating fixture the equilibrium level itself swings from {@code h_L/D = 0.058} on a 4 degree
   * downhill section to {@code 0.793} on a 4 degree uphill one, a factor of 47 in liquid area, while the hold-up
   * returned for those same sections was 0.04303 and 0.04305, identical to five figures. Selecting the transition then
   * replaced the annular film balance, the only closure carrying a gravity term, by closures that carried none, and the
   * fixture's maximum-to-minimum hold-up ratio fell from 11.3 to 1.45 with the valley and peak ordering becoming
   * arbitrary. Once the Taylor bubble film in the slug closure was given the same film balance the annular closure
   * uses, that ratio returned to 11.6 with the valley above the peak, against 11.3 on the droplet path, so the two
   * criteria now agree on the terrain response and differ only where they are meant to.
   * </p>
   *
   * <p>
   * The two paths differ only in the shallow-layer, sub-critical Kelvin-Helmholtz corner. On the export line above they
   * return identical profiles at 10 MSm3/d, where the margin exceeds one in every section and both branch to annular;
   * they differ at 4 MSm3/d, where the margin is below one in 85 per cent of sections. Disable this to recover the
   * droplet-criterion behaviour.
   * </p>
   *
   * @param enable true to use the equilibrium-level transition
   */
  public void setUseEquilibriumLevelAnnularTransition(boolean enable) {
    this.useEquilibriumLevelAnnularTransition = enable;
  }

  /**
   * Whether closures are blended across horizontal regime transitions.
   *
   * @return true when transition blending is active
   */
  public boolean isBlendRegimeTransitions() {
    return blendRegimeTransitions;
  }

  /**
   * Selects blending of the closures across horizontal regime transitions.
   *
   * <p>
   * Switching closure at a point steps hold-up and friction as an operating point drifts across a boundary, which shows
   * up as a jump in pressure drop for a smooth change in terrain or rate. Blending ramps the weights over a band
   * instead. Disable only to reproduce the hard-switching behaviour.
   * </p>
   *
   * @param enable true to blend across transitions
   */
  public void setBlendRegimeTransitions(boolean enable) {
    this.blendRegimeTransitions = enable;
  }

  /**
   * Returns whether inclined annular flow must also satisfy the local film-bridging limit.
   *
   * @return true when local liquid holdup constrains inclined annular flow
   */
  public boolean isUseInclinedFilmBridgingCriterion() {
    return useInclinedFilmBridgingCriterion;
  }

  /**
   * Requires a liquid fraction below 0.24 before the inclined branch can select annular flow.
   *
   * <p>
   * The droplet-lift velocity alone does not establish that an annular film is possible. Barnea (1987), transition J,
   * also requires enough unoccupied core area to avoid liquid bridging. This opt-in inventory constraint uses the
   * section's current liquid holdup; all liquid is assigned to the film because this detector has no independently
   * transported droplet inventory. It excludes thick liquid states even when their gas velocity exceeds the unchanged
   * droplet-lift threshold. The remaining bubble/slug or downward stratified decisions retain their existing criteria.
   * </p>
   *
   * <p>
   * This local transient constraint is not the full steady annular-film stability calculation in Barnea's model. It
   * does not add film reversal, entrainment, a transition band, or countercurrent-flow qualification. It affects only
   * the mechanistic branch more than ten degrees from horizontal. Disabled by default for compatibility.
   * </p>
   *
   * @param enable true to require the local film-bridging constraint
   */
  public void setUseInclinedFilmBridgingCriterion(boolean enable) {
    useInclinedFilmBridgingCriterion = enable;
  }

  /**
   * Returns whether the inclined annular-to-slug closures are blended across their transition bands.
   *
   * @return true when the opt-in inclined transition blend is active
   */
  public boolean isBlendInclinedAnnularSlugTransitions() {
    return blendInclinedAnnularSlugTransitions;
  }

  /**
   * Selects continuous closure weights across the inclined annular-to-slug transition.
   *
   * <p>
   * The existing gas-lift and optional film-bridging criteria remain the transition centres. Enabling this replaces
   * their point switch by a bounded force blend. It does not change the transition correlations, add hysteresis or
   * qualify countercurrent flow. Disabled by default for compatibility.
   * </p>
   *
   * @param enable true to blend inclined annular and slug closures
   */
  public void setBlendInclinedAnnularSlugTransitions(boolean enable) {
    blendInclinedAnnularSlugTransitions = enable;
  }

  /**
   * Returns whether the dispersed-bubble transition owns a continuous, dimensionless closure blend.
   *
   * @return true when the opt-in turbulent-breakup and packing blend is active
   */
  public boolean isBlendDispersedBubbleTransitions() {
    return blendDispersedBubbleTransitions;
  }

  /**
   * Select continuous source ownership across the dispersed-bubble boundary.
   *
   * <p>
   * The transition centre is the dimensionally homogeneous turbulent-breakup boundary of Taitel, Barnea and Dukler
   * (1980), together with their no-slip gas packing limit of 0.52. The linear bands are a NeqSim numerical adaptation:
   * they allocate closure forces continuously over dimensionless margins and do not alter phase inventory or transport.
   * This option is disabled by default because it changes regime-source allocation and requires transient qualification.
   * </p>
   *
   * @param enable true to blend the adjoining non-dispersed and dispersed-bubble closures
   * @see <a href="https://doi.org/10.1002/aic.690260304">Taitel, Barnea and Dukler (1980)</a>
   */
  public void setBlendDispersedBubbleTransitions(boolean enable) {
    blendDispersedBubbleTransitions = enable;
  }

  /** Drift flux model for slip calculations. */
  private transient DriftFluxModel driftFluxModel;

  /**
   * Last solved equilibrium stratified level. Classification and its transition weights ask for the same level, so the
   * second request reuses the first solution when every argument is bitwise unchanged.
   */
  private transient ExactArgumentMemo<Double> stratifiedLevelMemo;

  /**
   * Get the current detection method.
   *
   * @return detection method
   */
  public DetectionMethod getDetectionMethod() {
    return detectionMethod;
  }

  /**
   * Set the detection method for flow regime identification.
   *
   * @param method detection method to use
   */
  public void setDetectionMethod(DetectionMethod method) {
    this.detectionMethod = method;
  }

  /**
   * Check if minimum slip criterion is used for flow regime detection.
   *
   * @return true if minimum slip criterion is used
   */
  public boolean isUseMinimumSlipCriterion() {
    return detectionMethod == DetectionMethod.MINIMUM_SLIP;
  }

  /**
   * Enable or disable minimum slip criterion for flow regime detection.
   *
   * <p>
   * When enabled, the detector calculates the slip ratio for each feasible flow regime and selects the one with minimum
   * slip (closest to 1). This approach assumes the physical system naturally tends toward the flow pattern with minimum
   * phase velocity difference.
   * </p>
   *
   * @param useMinimumSlip true to use minimum slip criterion, false for mechanistic approach
   */
  public void setUseMinimumSlipCriterion(boolean useMinimumSlip) {
    this.detectionMethod = useMinimumSlip ? DetectionMethod.MINIMUM_SLIP : DetectionMethod.MECHANISTIC;
  }

  /**
   * Get or create drift flux model for slip calculations.
   *
   * @return the drift flux model instance
   */
  private DriftFluxModel getDriftFluxModel() {
    if (driftFluxModel == null) {
      driftFluxModel = new DriftFluxModel();
    }
    return driftFluxModel;
  }

  /**
   * Detect flow regime for a pipe section.
   *
   * <p>
   * Uses conservative phase holdups for single-phase detection. This keeps any positive phase inventory in the
   * two-phase regime path even when its superficial velocity is arbitrarily small. Co-current backward flow is
   * evaluated in the direction of flow, reversing both velocities and inclination for the correlations. This does not
   * change the section's physical state or extend the correlations to countercurrent flow. The upward bubble criterion
   * also requires a nonnegative inferred void fraction and positive bubble transport velocity.
   * </p>
   *
   * @param section The pipe section with current state
   * @return Detected flow regime
   */
  public FlowRegime detectFlowRegime(PipeSection section) {
    section = flowOrientedSection(section);
    double U_SL = section.getSuperficialLiquidVelocity();
    double U_SG = section.getSuperficialGasVelocity();
    double alphaL = section.getLiquidHoldup();
    double alphaG = section.getGasHoldup();

    // Conservative phase holdup owns phase presence. A small positive superficial
    // velocity is not equivalent to an absent phase and must not trigger a regime jump.
    if (alphaL <= 0.0 && alphaG > 0.0) {
      return FlowRegime.SINGLE_PHASE_GAS;
    }
    if (alphaG <= 0.0 && alphaL > 0.0) {
      return FlowRegime.SINGLE_PHASE_LIQUID;
    }
    if (alphaL <= 0.0 && alphaG <= 0.0) {
      // Uninitialized state: use exact nonzero flow only as a fallback.
      return U_SG != 0.0 ? FlowRegime.SINGLE_PHASE_GAS : FlowRegime.SINGLE_PHASE_LIQUID;
    }

    // Use minimum slip criterion if selected
    if (detectionMethod == DetectionMethod.MINIMUM_SLIP) {
      return detectFlowRegimeByMinimumSlip(section);
    }

    double D = section.getDiameter();
    double theta = section.getInclination();

    double rho_L = section.getLiquidDensity();
    double rho_G = section.getGasDensity();
    double mu_L = section.getLiquidViscosity();
    double mu_G = section.getGasViscosity();
    double sigma = section.getSurfaceTension();

    boolean physicalDispersedBubbleTransition =
        blendDispersedBubbleTransitions && detectionMethod == DetectionMethod.MECHANISTIC;
    FlowRegime adjoiningRegime;
    // The opt-in continuous transition owns dispersed-bubble selection. The legacy hard criterion remains unchanged
    // when it is disabled.
    if (Math.abs(theta) > Math.toRadians(10)) {
      adjoiningRegime = detectInclinedFlowRegime(U_SL, U_SG, D, theta, rho_L, rho_G, mu_L, mu_G, sigma, alphaL,
          !physicalDispersedBubbleTransition);
    } else {
      adjoiningRegime = detectHorizontalFlowRegime(U_SL, U_SG, D, theta, rho_L, rho_G, mu_L, mu_G, sigma,
          !physicalDispersedBubbleTransition);
    }
    if (physicalDispersedBubbleTransition && dispersedBubbleTransitionShare(section) >= 0.5) {
      return FlowRegime.DISPERSED_BUBBLE;
    }
    return adjoiningRegime;
  }

  /**
   * Classifies a section, recording both the dominant regime and the transition blend.
   *
   * <p>
   * A section sitting on a regime boundary is not wholly one regime or the other. Hard switching there steps hold-up
   * and friction discontinuously as an operating point drifts across the boundary. This sets the regime and, where the
   * section is on a supported transition, the fractional weights the closures should be blended with.
   * </p>
   *
   * @param section section to classify; its regime and blend weights are updated
   * @return the dominant flow regime
   */
  public FlowRegime classify(PipeSection section) {
    PipeSection oriented = flowOrientedSection(section);
    FlowRegime regime = detectFlowRegime(oriented);
    section.setFlowRegime(regime);

    Map<FlowRegime, Double> weights = dispersedBubbleRegimeWeights(oriented);
    if (weights == null) {
      weights = horizontalRegimeWeights(oriented, regime);
    }
    if (weights == null) {
      weights = inclinedAnnularSlugWeights(oriented, regime);
    }
    if (weights != null) {
      section.setRegimeWeights(weights);
    }
    return section.getFlowRegime();
  }

  /**
   * Express a co-current state in the positive-flow coordinate assumed by the regime correlations.
   *
   * <p>
   * A stagnant phase follows the moving phase's direction. Complete stagnation and countercurrent flow retain their
   * existing convention. Only a private classification view is reversed; the signed transport state remains intact.
   * </p>
   *
   * @param section physical section
   * @return the original section or an independently oriented classification view
   */
  private PipeSection flowOrientedSection(PipeSection section) {
    double gasFlow = section.getSuperficialGasVelocity();
    double liquidFlow = section.getSuperficialLiquidVelocity();
    if (!(gasFlow <= 0.0 && liquidFlow <= 0.0 && (gasFlow < 0.0 || liquidFlow < 0.0))) {
      return section;
    }
    PipeSection oriented = section.clone();
    oriented.setInclination(-section.getInclination());
    oriented.setGasVelocity(-section.getGasVelocity());
    oriented.setLiquidVelocity(-section.getLiquidVelocity());
    if (oriented instanceof TwoFluidSection) {
      TwoFluidSection phaseView = (TwoFluidSection) oriented;
      TwoFluidSection physical = (TwoFluidSection) section;
      phaseView.setOilVelocity(-physical.getOilVelocity());
      phaseView.setWaterVelocity(-physical.getWaterVelocity());
    }
    oriented.updateDerivedQuantitiesWithoutNormalization(-gasFlow, -liquidFlow);
    return oriented;
  }

  /**
   * Fractional regime weights across the horizontal stratified, annular and slug transitions.
   *
   * <p>
   * The stratified share follows the Kelvin-Helmholtz margin and the split of the remainder between annular and slug
   * follows the equilibrium liquid level, both ramped over a band rather than switched at a point. Returns null when
   * blending does not apply, in which case the single detected regime stands.
   * </p>
   *
   * @param section section being classified
   * @param regime the regime already detected for the section
   * @return weights per regime, or null when a single regime applies
   */
  private Map<FlowRegime, Double> horizontalRegimeWeights(PipeSection section, FlowRegime regime) {
    if (!blendRegimeTransitions || !useEquilibriumLevelAnnularTransition) {
      return null;
    }
    if (detectionMethod != DetectionMethod.MECHANISTIC) {
      return null;
    }
    if (regime == FlowRegime.SINGLE_PHASE_GAS || regime == FlowRegime.SINGLE_PHASE_LIQUID
        || regime == FlowRegime.DISPERSED_BUBBLE || regime == FlowRegime.BUBBLE) {
      return null;
    }

    double theta = section.getInclination();
    if (Math.abs(theta) > Math.toRadians(10)) {
      return null;
    }

    double U_SL = section.getSuperficialLiquidVelocity();
    double U_SG = section.getSuperficialGasVelocity();
    double D = section.getDiameter();
    double rho_L = section.getLiquidDensity();
    double rho_G = section.getGasDensity();
    double mu_L = section.getLiquidViscosity();
    double mu_G = section.getGasViscosity();

    double h_L = estimateStratifiedLiquidLevel(U_SL, U_SG, D, rho_L, rho_G, mu_L, mu_G, theta);
    double margin = kelvinHelmholtzMargin(U_SG, h_L, D, rho_L, rho_G);
    if (margin <= 0.0) {
      return null;
    }

    double unstableShare = rampWeight(margin, 1.0, KH_TRANSITION_BAND);
    double slugShare = rampWeight(liquidAreaFraction(h_L, D), ANNULAR_BRIDGING_HOLDUP, LEVEL_TRANSITION_BAND);
    FlowRegime stratified = isWavyTransition(U_SL, U_SG, h_L, D, theta, rho_L, rho_G, mu_L) ? FlowRegime.STRATIFIED_WAVY
        : FlowRegime.STRATIFIED_SMOOTH;

    Map<FlowRegime, Double> weights = new EnumMap<FlowRegime, Double>(FlowRegime.class);
    weights.put(stratified, 1.0 - unstableShare);
    weights.put(FlowRegime.ANNULAR, unstableShare * (1.0 - slugShare));
    weights.put(FlowRegime.SLUG, unstableShare * slugShare);
    return weights;
  }

  /**
   * Fractional closure weights across the opt-in dispersed-bubble transition.
   *
   * <p>
   * Taitel, Barnea and Dukler (1980), transition line B, gives the dimensionally homogeneous turbulent-breakup
   * threshold
   * {@code jCrit = 4 D^0.429 (sigma/rhoL)^0.089 nuL^-0.072 (g (rhoL-rhoG)/rhoL)^0.446}. Their upper no-slip gas
   * packing fraction is 0.52. NeqSim ramps the two dimensionless margins independently and uses their minimum as the
   * dispersed share, so either physical condition can remove the dispersed closure continuously. The 15% velocity-ratio
   * and 0.08 void-fraction half-bands match the existing generic closure-transition scales; they are fixed model
   * constants, not fitted to a replay.
   * </p>
   *
   * @param section flow-oriented two-phase state
   * @return adjoining/dispersed weights, or null below the turbulent-breakup band
   * @see <a href="https://doi.org/10.1002/aic.690260304">Taitel, Barnea and Dukler (1980)</a>
   */
  private Map<FlowRegime, Double> dispersedBubbleRegimeWeights(PipeSection section) {
    if (!blendDispersedBubbleTransitions || detectionMethod != DetectionMethod.MECHANISTIC) {
      return null;
    }
    double dispersedShare = dispersedBubbleTransitionShare(section);
    if (!(dispersedShare > 0.0) || dispersedShare >= 1.0) {
      return null;
    }
    Map<FlowRegime, Double> weights = new EnumMap<FlowRegime, Double>(FlowRegime.class);
    weights.put(detectAdjoiningRegime(section), 1.0 - dispersedShare);
    weights.put(FlowRegime.DISPERSED_BUBBLE, dispersedShare);
    return weights;
  }

  /** Detect the mechanistic neighbor while the dispersed-bubble branch is excluded. */
  private FlowRegime detectAdjoiningRegime(PipeSection section) {
    double liquidSuperficialVelocity = section.getSuperficialLiquidVelocity();
    double gasSuperficialVelocity = section.getSuperficialGasVelocity();
    double inclination = section.getInclination();
    if (Math.abs(inclination) > Math.toRadians(10.0)) {
      return detectInclinedFlowRegime(liquidSuperficialVelocity, gasSuperficialVelocity, section.getDiameter(),
          inclination, section.getLiquidDensity(), section.getGasDensity(), section.getLiquidViscosity(),
          section.getGasViscosity(), section.getSurfaceTension(), section.getLiquidHoldup(), false);
    }
    return detectHorizontalFlowRegime(liquidSuperficialVelocity, gasSuperficialVelocity, section.getDiameter(),
        inclination, section.getLiquidDensity(), section.getGasDensity(), section.getLiquidViscosity(),
        section.getGasViscosity(), section.getSurfaceTension(), false);
  }

  /**
   * Return the continuous dispersed-bubble ownership fraction for deterministic qualification.
   *
   * @param section flow-oriented two-phase state
   * @return dispersed closure share from zero to one
   */
  double dispersedBubbleTransitionShare(PipeSection section) {
    double mixtureVelocity = section.getSuperficialLiquidVelocity() + section.getSuperficialGasVelocity();
    if (!(mixtureVelocity > 0.0) || !Double.isFinite(mixtureVelocity)) {
      return 0.0;
    }
    double criticalVelocity =
        dispersedBubbleCriticalMixtureVelocity(section.getDiameter(), section.getLiquidDensity(),
            section.getGasDensity(), section.getLiquidViscosity(), section.getSurfaceTension());
    if (!(criticalVelocity > 0.0) || !Double.isFinite(criticalVelocity)) {
      return 0.0;
    }
    double breakupShare =
        rampWeight(mixtureVelocity / criticalVelocity, 1.0, DISPERSED_BUBBLE_VELOCITY_RATIO_BAND);
    double noSlipGasFraction = section.getSuperficialGasVelocity() / mixtureVelocity;
    double packingShare = 1.0
        - rampWeight(noSlipGasFraction, BUBBLE_PACKING_VOID_FRACTION, DISPERSED_BUBBLE_VOID_FRACTION_BAND);
    return Math.min(breakupShare, packingShare);
  }

  /**
   * Evaluate the Taitel-Barnea-Dukler turbulent-breakup velocity in SI units.
   *
   * <p>
   * {@code D} is in m, {@code sigma} in N/m, densities in kg/m3, and liquid kinematic viscosity {@code nuL = muL/rhoL}
   * in m2/s. The resulting threshold is in m/s. The exponents sum to one in length and minus one in time.
   * </p>
   *
   * @param diameter pipe internal diameter in m
   * @param liquidDensity liquid density in kg/m3
   * @param gasDensity gas density in kg/m3
   * @param liquidViscosity dynamic liquid viscosity in Pa s
   * @param surfaceTension gas-liquid surface tension in N/m
   * @return critical mixture superficial velocity in m/s, or NaN for an invalid state
   * @see <a href="https://doi.org/10.1002/aic.690260304">Taitel, Barnea and Dukler (1980), transition line B</a>
   */
  static double dispersedBubbleCriticalMixtureVelocity(double diameter, double liquidDensity, double gasDensity,
      double liquidViscosity, double surfaceTension) {
    double sigmaEffective = surfaceTension < 1.0e-6 ? DEFAULT_GAS_OIL_IFT : surfaceTension;
    double densityDifference = liquidDensity - gasDensity;
    if (!(diameter > 0.0) || !(liquidDensity > 0.0) || !(densityDifference > 0.0) || !(liquidViscosity > 0.0)
        || !(sigmaEffective > 0.0)) {
      return Double.NaN;
    }
    double kinematicViscosity = liquidViscosity / liquidDensity;
    double buoyancyAcceleration = GRAVITY * densityDifference / liquidDensity;
    return 4.0 * Math.pow(diameter, 0.429) * Math.pow(sigmaEffective / liquidDensity, 0.089)
        * Math.pow(kinematicViscosity, -0.072) * Math.pow(buoyancyAcceleration, 0.446);
  }

  /**
   * Fractional closure weights across the inclined annular-to-slug transition.
   *
   * <p>
   * The inclined annular branch requires both enough gas lift and, when the opt-in film criterion is selected, a liquid
   * inventory that cannot bridge the gas core. Those two inequalities define one annular eligibility fraction. Ramping
   * each dimensionless margin removes the force jump when a Newton step crosses either boundary while retaining the
   * original single-regime closures outside the transition bands.
   * </p>
   *
   * <p>
   * This applies only to upward mechanistic flow with the explicit inclined-transition option. The default inclined
   * map, downward stratified transitions, horizontal transitions and minimum-slip classification are unchanged.
   * </p>
   *
   * @param section section being classified
   * @param regime the regime already detected for the section
   * @return annular/slug weights, or null outside the supported transition
   */
  private Map<FlowRegime, Double> inclinedAnnularSlugWeights(PipeSection section, FlowRegime regime) {
    if (!blendRegimeTransitions || !blendInclinedAnnularSlugTransitions
        || detectionMethod != DetectionMethod.MECHANISTIC || section.getInclination() <= Math.toRadians(10.0)) {
      return null;
    }
    if (regime != FlowRegime.ANNULAR && regime != FlowRegime.SLUG) {
      return null;
    }

    double gasLiftShare = rampWeight(annularGasLiftRatio(section.getSuperficialGasVelocity(),
        section.getLiquidDensity(), section.getGasDensity(), section.getSurfaceTension()), 1.0,
        ANNULAR_GAS_LIFT_TRANSITION_BAND);
    double unbridgedShare = useInclinedFilmBridgingCriterion
        ? 1.0 - rampWeight(section.getLiquidHoldup(), ANNULAR_BRIDGING_HOLDUP, LEVEL_TRANSITION_BAND)
        : 1.0;
    double annularShare = gasLiftShare * unbridgedShare;
    if (annularShare <= 0.0 || annularShare >= 1.0) {
      return null;
    }

    Map<FlowRegime, Double> weights = new EnumMap<FlowRegime, Double>(FlowRegime.class);
    weights.put(FlowRegime.SLUG, 1.0 - annularShare);
    weights.put(FlowRegime.ANNULAR, annularShare);
    return weights;
  }

  /**
   * Linear ramp from zero to one across a band centred on a transition.
   *
   * @param value the criterion value
   * @param centre the transition value
   * @param halfWidth half the band width, in the same units as the value
   * @return zero below the band, one above it, linear in between
   */
  private static double rampWeight(double value, double centre, double halfWidth) {
    if (halfWidth <= 0.0) {
      return value > centre ? 1.0 : 0.0;
    }
    double weight = (value - (centre - halfWidth)) / (2.0 * halfWidth);
    return Math.max(0.0, Math.min(1.0, weight));
  }

  /**
   * Detect flow regime using minimum slip criterion.
   *
   * <p>
   * Calculates the slip ratio for each feasible flow regime and selects the one with the minimum slip (closest to 1).
   * This approach is based on the principle that the physical system tends toward the flow pattern with minimum phase
   * velocity difference.
   * </p>
   *
   * @param section Pipe section with current state
   * @return Flow regime with minimum slip
   */
  private FlowRegime detectFlowRegimeByMinimumSlip(PipeSection section) {
    double theta = section.getInclination();
    boolean isUpward = theta > 0;
    boolean isNearHorizontal = Math.abs(theta) <= Math.toRadians(10);

    // Candidate flow regimes based on pipe orientation
    FlowRegime[] candidates;
    if (isNearHorizontal) {
      candidates = new FlowRegime[] {FlowRegime.STRATIFIED_SMOOTH, FlowRegime.STRATIFIED_WAVY, FlowRegime.SLUG,
          FlowRegime.ANNULAR, FlowRegime.DISPERSED_BUBBLE};
    } else if (isUpward) {
      candidates = new FlowRegime[] {FlowRegime.BUBBLE, FlowRegime.SLUG, FlowRegime.CHURN, FlowRegime.ANNULAR,
          FlowRegime.DISPERSED_BUBBLE};
    } else {
      // Downward flow
      candidates = new FlowRegime[] {FlowRegime.STRATIFIED_SMOOTH, FlowRegime.STRATIFIED_WAVY, FlowRegime.SLUG,
          FlowRegime.ANNULAR};
    }

    FlowRegime bestRegime = candidates[0];
    double minSlipDeviation = Double.MAX_VALUE;

    PipeSection testSection = section.clone();
    DriftFluxModel model = getDriftFluxModel();

    for (FlowRegime regime : candidates) {
      testSection.setFlowRegime(regime);
      DriftFluxModel.DriftFluxParameters params = model.calculateDriftFlux(testSection);

      // Slip deviation from unity (homogeneous flow)
      double slipDeviation = Math.abs(params.slipRatio - 1.0);

      if (slipDeviation < minSlipDeviation) {
        minSlipDeviation = slipDeviation;
        bestRegime = regime;
      }
    }

    return bestRegime;
  }

  /**
   * Detect flow regime for horizontal or near-horizontal pipes.
   *
   * <p>
   * Uses Taitel-Dukler (1976) flow regime map.
   * </p>
   *
   * @param U_SL Superficial liquid velocity (m/s)
   * @param U_SG Superficial gas velocity (m/s)
   * @param D Diameter (m)
   * @param theta Inclination (radians)
   * @param rho_L Liquid density (kg/m³)
   * @param rho_G Gas density (kg/m³)
   * @param mu_L Liquid viscosity (Pa·s)
   * @param mu_G Gas viscosity (Pa·s)
   * @param sigma Surface tension (N/m)
   * @return Flow regime
   */
  private FlowRegime detectHorizontalFlowRegime(double U_SL, double U_SG, double D, double theta, double rho_L,
      double rho_G, double mu_L, double mu_G, double sigma, boolean allowDispersedBubble) {
    double U_M = U_SL + U_SG;

    // Dimensionless parameters
    double X = calcMartinelliParameter(U_SL, U_SG, D, rho_L, rho_G, mu_L, sigma);
    double F = calcFroudeNumber(U_SG, D, rho_L, rho_G);
    double K = calcKelvinHelmholtzParameter(U_SG, D, rho_L, rho_G, sigma);
    double T = calcTurbulenceParameter(U_SL, D, rho_L, rho_G, mu_L);

    // Transition boundaries
    // A: Stratified to non-stratified (Kelvin-Helmholtz instability)
    // B: Intermittent to annular
    // C: Intermittent to dispersed bubble
    // D: Stratified smooth to wavy

    // Check for dispersed bubble flow first (high liquid rate)
    if (allowDispersedBubble && isDispersedBubble(U_SL, U_SG, D, rho_L, rho_G, sigma)) {
      return FlowRegime.DISPERSED_BUBBLE;
    }

    double h_L = estimateStratifiedLiquidLevel(U_SL, U_SG, D, rho_L, rho_G, mu_L, mu_G, theta);

    if (useEquilibriumLevelAnnularTransition) {
      // Taitel-Dukler transition B, with the Barnea (1987) blockage criterion. Once the
      // Kelvin-Helmholtz instability has lifted the stratified layer the branch is annular only if
      // the liquid is too thin to bridge the bore; otherwise it forms a slug. The level criterion
      // alone allows anything below half a diameter, which admits annular flow at liquid fractions
      // no gas stream could hold as a film.
      if (isKelvinHelmholtzUnstable(U_SG, h_L, D, rho_L, rho_G)) {
        return bridgesTheBore(h_L, D) ? FlowRegime.SLUG : FlowRegime.ANNULAR;
      }
    } else {
      // Legacy path: the vertical droplet-entrainment criterion, checked ahead of the
      // stratified/slug transition. See setUseEquilibriumLevelAnnularTransition for why this
      // over-calls annular in horizontal flow.
      if (isAnnularFlow(U_SL, U_SG, D, rho_L, rho_G, sigma)) {
        return FlowRegime.ANNULAR;
      }
      if (isKelvinHelmholtzUnstable(U_SG, h_L, D, rho_L, rho_G)) {
        return FlowRegime.SLUG;
      }
    }

    // Stratified flow - check smooth vs wavy transition
    if (isWavyTransition(U_SL, U_SG, h_L, D, theta, rho_L, rho_G, mu_L)) {
      return FlowRegime.STRATIFIED_WAVY;
    }

    return FlowRegime.STRATIFIED_SMOOTH;
  }

  /**
   * Detect flow regime for inclined pipes (upward or downward).
   *
   * <p>
   * Uses Barnea (1987) unified model.
   * </p>
   *
   * @param U_SL Superficial liquid velocity (m/s)
   * @param U_SG Superficial gas velocity (m/s)
   * @param D Diameter (m)
   * @param theta Inclination (radians, positive = upward)
   * @param rho_L Liquid density (kg/m³)
   * @param rho_G Gas density (kg/m³)
   * @param mu_L Liquid viscosity (Pa·s)
   * @param mu_G Gas viscosity (Pa·s)
   * @param sigma Surface tension (N/m)
   * @param liquidHoldup current conservative liquid volume fraction
   * @return Flow regime
   */
  private FlowRegime detectInclinedFlowRegime(double U_SL, double U_SG, double D, double theta, double rho_L,
      double rho_G, double mu_L, double mu_G, double sigma, double liquidHoldup,
      boolean allowDispersedBubble) {
    boolean isUpward = theta > 0;

    // Check for dispersed bubble
    if (allowDispersedBubble && isDispersedBubble(U_SL, U_SG, D, rho_L, rho_G, sigma)) {
      return FlowRegime.DISPERSED_BUBBLE;
    }

    // Honor the gas-lift criterion once it selects annular flow. A dimensional liquid
    // superficial velocity alone cannot distinguish churn from annular flow: the former
    // 0.1 m/s override selected churn at arbitrarily large gas velocities and introduced
    // a holdup discontinuity when an annular pipe was tilted upward. A separate film
    // stability criterion would be needed to subdivide this region into churn and annular.
    if (isAnnularFlow(U_SL, U_SG, D, rho_L, rho_G, sigma)
        && (!useInclinedFilmBridgingCriterion || liquidHoldup < ANNULAR_BRIDGING_HOLDUP)) {
      return FlowRegime.ANNULAR;
    }

    if (isUpward) {
      // Upward flow: bubble, slug, churn, annular
      double U_bubble = calcBubbleRiseVelocity(D, rho_L, rho_G, sigma);

      // Bubble to slug transition
      double alpha_G_crit = 0.25; // Critical void fraction for bubble coalescence

      double bubbleTransportVelocity = U_SG + U_SL + U_bubble;
      // Countercurrent flow can make the inferred bubble transport zero or negative. A negative void fraction
      // does not satisfy the bubble criterion: accepting it would switch closure across the transport pole.
      // The void fraction inferred from the superficial velocities says nothing about a cell whose gas is nearly
      // stagnant. Bubbles need a continuous liquid, so the cell's own void fraction must also allow them.
      if (U_SG >= 0.0 && bubbleTransportVelocity > 0.0 && 1.0 - liquidHoldup < BUBBLE_PACKING_VOID_FRACTION) {
        double alpha_G = U_SG / bubbleTransportVelocity;
        if (alpha_G < alpha_G_crit) {
          return FlowRegime.BUBBLE;
        }
      }

      return FlowRegime.SLUG;

    } else {
      // Downward flow: stratified, slug, annular
      double h_L = estimateStratifiedLiquidLevel(U_SL, U_SG, D, rho_L, rho_G, mu_L, mu_G, theta);

      if (isKelvinHelmholtzUnstable(U_SG, h_L, D, rho_L, rho_G)) {
        return FlowRegime.SLUG;
      }

      if (isWavyTransition(U_SL, U_SG, h_L, D, theta, rho_L, rho_G, mu_L)) {
        return FlowRegime.STRATIFIED_WAVY;
      }

      return FlowRegime.STRATIFIED_SMOOTH;
    }
  }

  /**
   * Calculate Martinelli parameter X.
   *
   * @param U_SL superficial liquid velocity [m/s]
   * @param U_SG superficial gas velocity [m/s]
   * @param D pipe diameter [m]
   * @param rho_L liquid density [kg/m³]
   * @param rho_G gas density [kg/m³]
   * @param mu_L liquid viscosity [Pa·s]
   * @param sigma surface tension [N/m]
   * @return Martinelli parameter X
   */
  private double calcMartinelliParameter(double U_SL, double U_SG, double D, double rho_L, double rho_G, double mu_L,
      double sigma) {
    if (U_SG < 1e-6) {
      return 1e6;
    }
    if (U_SL < 1e-6) {
      return 0;
    }

    // Simplified Lockhart-Martinelli
    double Re_SL = rho_L * U_SL * D / mu_L;
    double Re_SG = rho_G * U_SG * D / (mu_L * 0.01); // Approximate gas viscosity

    double f_L = Re_SL > 2000 ? 0.316 * Math.pow(Re_SL, -0.25) : 16.0 / Re_SL;
    double f_G = Re_SG > 2000 ? 0.316 * Math.pow(Re_SG, -0.25) : 16.0 / Re_SG;

    double dpdx_L = 2 * f_L * rho_L * U_SL * U_SL / D;
    double dpdx_G = 2 * f_G * rho_G * U_SG * U_SG / D;

    return Math.sqrt(dpdx_L / Math.max(dpdx_G, 1e-10));
  }

  /**
   * Calculate modified Froude number.
   *
   * @param U_SG superficial gas velocity [m/s]
   * @param D pipe diameter [m]
   * @param rho_L liquid density [kg/m3]
   * @param rho_G gas density [kg/m3]
   * @return modified Froude number [-]
   */
  private double calcFroudeNumber(double U_SG, double D, double rho_L, double rho_G) {
    double deltaRho = rho_L - rho_G;
    if (deltaRho < 1e-6) {
      return 0;
    }
    return U_SG * Math.sqrt(rho_G / (deltaRho * GRAVITY * D));
  }

  /**
   * Calculate Kelvin-Helmholtz stability parameter.
   *
   * @param U_SG superficial gas velocity [m/s]
   * @param D pipe diameter [m]
   * @param rho_L liquid density [kg/m3]
   * @param rho_G gas density [kg/m3]
   * @param sigma interfacial tension [N/m]
   * @return Kelvin-Helmholtz parameter [-]
   */
  private double calcKelvinHelmholtzParameter(double U_SG, double D, double rho_L, double rho_G, double sigma) {
    double deltaRho = rho_L - rho_G;
    if (deltaRho < 1e-6) {
      return 0;
    }
    return U_SG * Math.sqrt(rho_G * rho_L / (deltaRho * sigma));
  }

  /**
   * Calculate turbulence parameter T.
   *
   * @param U_SL superficial liquid velocity [m/s]
   * @param D pipe diameter [m]
   * @param rho_L liquid density [kg/m3]
   * @param rho_G gas density [kg/m3]
   * @param mu_L liquid viscosity [Pa.s]
   * @return turbulence parameter T [-]
   */
  private double calcTurbulenceParameter(double U_SL, double D, double rho_L, double rho_G, double mu_L) {
    double deltaRho = rho_L - rho_G;
    if (deltaRho < 1e-6) {
      return 0;
    }
    double Re_SL = rho_L * U_SL * D / mu_L;
    double f_SL = Re_SL > 2000 ? 0.316 * Math.pow(Re_SL, -0.25) : 16.0 / Math.max(Re_SL, 1);

    return Math.sqrt(2 * f_SL * rho_L * U_SL * U_SL / (deltaRho * GRAVITY * D));
  }

  /**
   * Default interfacial tension for gas-oil systems [N/m]. Typical values: 0.015-0.030 N/m for hydrocarbon systems.
   */
  private static final double DEFAULT_GAS_OIL_IFT = 0.020;

  /**
   * Default interfacial tension for gas-water systems [N/m]. Typical value: ~0.072 N/m at 25°C.
   */
  private static final double DEFAULT_GAS_WATER_IFT = 0.072;

  /**
   * Default interfacial tension for oil-water systems [N/m]. Typical values: 0.020-0.050 N/m depending on oil type.
   */
  private static final double DEFAULT_OIL_WATER_IFT = 0.030;

  /**
   * Check if flow is in dispersed bubble regime.
   *
   * @param U_SL superficial liquid velocity [m/s]
   * @param U_SG superficial gas velocity [m/s]
   * @param D pipe diameter [m]
   * @param rho_L liquid density [kg/m³]
   * @param rho_G gas density [kg/m³]
   * @param sigma surface tension [N/m]
   * @return true if flow is in dispersed bubble regime
   */
  private boolean isDispersedBubble(double U_SL, double U_SG, double D, double rho_L, double rho_G, double sigma) {
    double U_M = U_SL + U_SG;

    // Use default surface tension if not available (assume gas-oil for typical multiphase)
    double sigmaEffective = sigma < 1e-6 ? DEFAULT_GAS_OIL_IFT : sigma;

    // Weber number criterion - turbulence breaks up bubbles
    double We = rho_L * U_M * U_M * D / sigmaEffective;

    // Critical velocity for bubble dispersion (Taitel et al.)
    double d_crit = 2.0 * Math.sqrt(sigmaEffective / (GRAVITY * (rho_L - rho_G)));
    double U_crit = 0.725 + 4.15 * Math.sqrt(U_SG);

    return U_M > U_crit && We > 20 && U_SG / U_M < 0.52;
  }

  /**
   * Check if flow is in annular regime.
   *
   * <p>
   * Uses Taitel-Dukler (1976) criterion for annular flow transition. The critical gas velocity is based on the balance
   * between aerodynamic lift and gravity forces on the liquid film.
   * </p>
   *
   * @param U_SL superficial liquid velocity [m/s]
   * @param U_SG superficial gas velocity [m/s]
   * @param D pipe diameter [m]
   * @param rho_L liquid density [kg/m³]
   * @param rho_G gas density [kg/m³]
   * @param sigma surface tension [N/m]
   * @return true if flow is in annular regime
   */
  private boolean isAnnularFlow(double U_SL, double U_SG, double D, double rho_L, double rho_G, double sigma) {
    return annularGasLiftRatio(U_SG, rho_L, rho_G, sigma) > 1.0;
  }

  /** Dimensionless gas-lift margin used by the inclined annular transition. */
  private double annularGasLiftRatio(double U_SG, double rho_L, double rho_G, double sigma) {
    // Minimum gas velocity for annular flow (Taitel-Dukler)
    double deltaRho = rho_L - rho_G;
    if (deltaRho < 1e-6) {
      return 0.0;
    }

    // If surface tension is not available or very small, use a default value
    // Typical gas-oil IFT is 0.015-0.030 N/m, gas-water is ~0.072 N/m
    double sigmaEffective = sigma;
    if (sigmaEffective < 1e-6) {
      // Use typical gas-oil surface tension as default
      sigmaEffective = DEFAULT_GAS_OIL_IFT;
    }

    double U_SG_crit = 3.1 * Math.pow(sigmaEffective * GRAVITY * deltaRho / (rho_G * rho_G), 0.25);

    return U_SG / U_SG_crit;
  }

  /**
   * Estimate liquid level in stratified flow.
   *
   * @param U_SL superficial liquid velocity [m/s]
   * @param U_SG superficial gas velocity [m/s]
   * @param D pipe diameter [m]
   * @param rho_L liquid density [kg/m3]
   * @param rho_G gas density [kg/m3]
   * @param mu_L liquid viscosity [Pa.s]
   * @param mu_G gas viscosity [Pa.s]
   * @param theta pipe inclination angle [rad]
   * @return estimated liquid level [m]
   */
  private double estimateStratifiedLiquidLevel(double U_SL, double U_SG, double D, double rho_L, double rho_G,
      double mu_L, double mu_G, double theta) {
    ExactArgumentMemo<Double> memo = stratifiedLevelMemo;
    if (memo != null && memo.matches(U_SL, U_SG, D, rho_L, rho_G, mu_L, mu_G, theta)) {
      return memo.getValue().doubleValue();
    }
    double level = solveStratifiedLiquidLevel(U_SL, U_SG, D, rho_L, rho_G, mu_L, mu_G, theta);
    stratifiedLevelMemo = new ExactArgumentMemo<Double>(Double.valueOf(level), U_SL, U_SG, D, rho_L, rho_G, mu_L, mu_G,
        theta);
    return level;
  }

  /**
   * Solve the stratified momentum balance for the liquid level by bisection.
   *
   * <p>
   * The result depends on the arguments alone, which is what allows {@link #estimateStratifiedLiquidLevel} to reuse it.
   * </p>
   *
   * @param U_SL superficial liquid velocity [m/s]
   * @param U_SG superficial gas velocity [m/s]
   * @param D pipe diameter [m]
   * @param rho_L liquid density [kg/m3]
   * @param rho_G gas density [kg/m3]
   * @param mu_L liquid viscosity [Pa.s]
   * @param mu_G gas viscosity [Pa.s]
   * @param theta pipe inclination angle [rad]
   * @return liquid level [m]
   */
  private double solveStratifiedLiquidLevel(double U_SL, double U_SG, double D, double rho_L, double rho_G, double mu_L,
      double mu_G, double theta) {
    double low = 0.01 * D;
    double high = 0.99 * D;

    double residLow = stratifiedMomentumResidual(low, U_SL, U_SG, D, rho_L, rho_G, mu_L, mu_G, theta);
    double residHigh = stratifiedMomentumResidual(high, U_SL, U_SG, D, rho_L, rho_G, mu_L, mu_G, theta);

    if (!isUsableResidual(residLow) || !isUsableResidual(residHigh)) {
      return 0.5 * D;
    }

    // No sign change means the balance has no interior root; the closer wall is the best estimate.
    if (residLow * residHigh > 0.0) {
      return Math.abs(residLow) <= Math.abs(residHigh) ? low : high;
    }

    for (int iter = 0; iter < 60; iter++) {
      double mid = 0.5 * (low + high);
      double residMid = stratifiedMomentumResidual(mid, U_SL, U_SG, D, rho_L, rho_G, mu_L, mu_G, theta);
      if (!isUsableResidual(residMid)) {
        return mid;
      }

      if (residLow * residMid <= 0.0) {
        high = mid;
        residHigh = residMid;
      } else {
        low = mid;
        residLow = residMid;
      }

      if (high - low < 1e-9 * D) {
        break;
      }
    }

    return 0.5 * (low + high);
  }

  /**
   * Whether a residual can be used to bracket a root.
   *
   * @param residual the momentum residual
   * @return true when the value is finite
   */
  private static boolean isUsableResidual(double residual) {
    return !Double.isNaN(residual) && !Double.isInfinite(residual);
  }

  /**
   * Combined gas and liquid momentum residual for a stratified layer of a given depth.
   *
   * <p>
   * The equilibrium level is the depth at which this vanishes.
   * </p>
   *
   * @param h_L liquid height, in m
   * @param U_SL superficial liquid velocity, in m/s
   * @param U_SG superficial gas velocity, in m/s
   * @param D pipe diameter, in m
   * @param rho_L liquid density, in kg/m3
   * @param rho_G gas density, in kg/m3
   * @param mu_L liquid viscosity, in Pa.s
   * @param mu_G gas viscosity, in Pa.s
   * @param theta inclination, in radians
   * @return the momentum residual, or NaN when the geometry is degenerate
   */
  private double stratifiedMomentumResidual(double h_L, double U_SL, double U_SG, double D, double rho_L, double rho_G,
      double mu_L, double mu_G, double theta) {
    double beta = 2.0 * Math.acos(1.0 - 2.0 * h_L / D);
    double A_L = D * D / 8.0 * (beta - Math.sin(beta));
    double A_G = PI * D * D / 4.0 - A_L;
    double S_L = D * beta / 2.0; // Wetted perimeter liquid
    double S_G = D * (PI - beta / 2.0); // Wetted perimeter gas
    double S_i = D * Math.sin(beta / 2.0); // Interface width

    if (A_L < 1e-10 || A_G < 1e-10) {
      return Double.NaN;
    }

    double U_L = U_SL * PI * D * D / 4.0 / A_L;
    double U_G = U_SG * PI * D * D / 4.0 / A_G;

    double D_hL = 4.0 * A_L / S_L;
    double D_hG = 4.0 * A_G / (S_G + S_i);

    double Re_L = rho_L * Math.abs(U_L) * D_hL / mu_L;
    // Only reached when the section carries no gas-viscosity value, as in a hand-built fixture.
    double gasViscosity = mu_G > 0.0 ? mu_G : mu_L * DEGENERATE_GAS_VISCOSITY_FRACTION;
    double Re_G = rho_G * Math.abs(U_G) * D_hG / gasViscosity;

    double f_L = Re_L > 2000 ? 0.046 * Math.pow(Re_L, -0.2) : 16.0 / Math.max(Re_L, 1);
    double f_G = Re_G > 2000 ? 0.046 * Math.pow(Re_G, -0.2) : 16.0 / Math.max(Re_G, 1);
    double f_i = f_G; // Interface friction

    double tau_wL = f_L * rho_L * U_L * Math.abs(U_L) / 2.0;
    double tau_wG = f_G * rho_G * U_G * Math.abs(U_G) / 2.0;
    double tau_i = f_i * rho_G * (U_G - U_L) * Math.abs(U_G - U_L) / 2.0;

    double deltaRho = rho_L - rho_G;
    double gravity_term = deltaRho * GRAVITY * Math.sin(theta);

    return (-tau_wL * S_L + tau_i * S_i) / A_L - (-tau_wG * S_G - tau_i * S_i) / A_G - gravity_term;
  }

  /**
   * Check Kelvin-Helmholtz instability for slug transition.
   *
   * @param U_SG superficial gas velocity
   * @param h_L liquid height
   * @param D pipe diameter
   * @param rho_L liquid density
   * @param rho_G gas density
   * @return true if Kelvin-Helmholtz unstable condition exists
   */
  private boolean isKelvinHelmholtzUnstable(double U_SG, double h_L, double D, double rho_L, double rho_G) {
    return kelvinHelmholtzMargin(U_SG, h_L, D, rho_L, rho_G) > 1.0;
  }

  /**
   * Ratio of the actual gas velocity to the Kelvin-Helmholtz critical velocity.
   *
   * <p>
   * The boolean instability test is the sign of this ratio about unity. Returning the ratio itself lets the caller
   * blend closures across the transition instead of switching at a point.
   * </p>
   *
   * @param U_SG superficial gas velocity, in m/s
   * @param h_L liquid height, in m
   * @param D pipe diameter, in m
   * @param rho_L liquid density, in kg/m3
   * @param rho_G gas density, in kg/m3
   * @return the velocity ratio, or 0 when the geometry is degenerate
   */
  private double kelvinHelmholtzMargin(double U_SG, double h_L, double D, double rho_L, double rho_G) {
    if (h_L < 0.01 * D || h_L > 0.99 * D) {
      return 0.0;
    }

    double beta = 2.0 * Math.acos(1.0 - 2.0 * h_L / D);
    double A_G = PI * D * D / 4.0 - D * D / 8.0 * (beta - Math.sin(beta));
    double S_i = D * Math.sin(beta / 2.0);

    if (A_G < 1e-10) {
      return 0.0;
    }

    double U_G = U_SG * PI * D * D / 4.0 / A_G;

    // Taitel and Dukler (1976) transition A. dA_L/dh_L is the interface width S_i, and C2 accounts
    // for the gas being accelerated over the wave crest. Note there is no extra length inside the
    // root: the group under it is a velocity squared.
    double deltaRho = rho_L - rho_G;
    double C2 = 1.0 - h_L / D;
    double U_G_crit = C2 * Math.sqrt(deltaRho * GRAVITY * A_G / (rho_G * S_i));
    if (U_G_crit <= 0.0) {
      return 0.0;
    }

    return U_G / U_G_crit;
  }

  /**
   * Check transition from smooth to wavy stratified.
   *
   * <p>
   * Taitel and Dukler (1976) transition D, from Jeffreys' sheltering theory: waves grow when the gas can feed energy to
   * the interface faster than viscous dissipation in the liquid removes it,
   * {@code U_G > sqrt(4 nu_L (rho_L - rho_G) g cos(theta) / (s rho_G U_L))}. The group is a velocity squared only when
   * the viscosity is kinematic and the divisor carries the liquid velocity; both were wrong here, which put the
   * threshold near 52 m/s for air and water and left an ordinary wavy line reported as smooth.
   * </p>
   *
   * @param U_SL superficial liquid velocity, in m/s
   * @param U_SG superficial gas velocity, in m/s
   * @param h_L liquid height, in m
   * @param D pipe diameter, in m
   * @param theta inclination, in radians
   * @param rho_L liquid density, in kg/m3
   * @param rho_G gas density, in kg/m3
   * @param mu_L liquid dynamic viscosity, in Pa.s
   * @return true if transition from smooth to wavy stratified occurs
   */
  private boolean isWavyTransition(double U_SL, double U_SG, double h_L, double D, double theta, double rho_L,
      double rho_G, double mu_L) {
    if (h_L < 0.01 * D || h_L > 0.99 * D) {
      return false;
    }

    double beta = 2.0 * Math.acos(1.0 - 2.0 * h_L / D);
    double A = PI * D * D / 4.0;
    double A_L = D * D / 8.0 * (beta - Math.sin(beta));
    double A_G = A - A_L;
    if (A_L < 1e-12 || A_G < 1e-12) {
      return false;
    }

    double U_G = U_SG * A / A_G;
    double U_L = U_SL * A / A_L;
    if (U_L <= 0.0) {
      return false;
    }

    double deltaRho = rho_L - rho_G;
    double cosTheta = Math.cos(theta);
    if (deltaRho <= 0.0 || cosTheta <= 0.0) {
      return false;
    }

    double nu_L = mu_L / rho_L;
    double U_G_crit = Math.sqrt(4.0 * nu_L * deltaRho * GRAVITY * cosTheta / (SHELTERING_COEFFICIENT * rho_G * U_L));

    return U_G > U_G_crit;
  }

  /**
   * Whether the liquid at this level can bridge the bore, so annular flow cannot be sustained.
   *
   * <p>
   * Barnea (1987) blockage criterion, evaluated on the same stratified equilibrium level that transition B uses — the
   * approximation already made there. Annular flow is impossible once the in-situ liquid fraction reaches
   * {@value #ANNULAR_BRIDGING_HOLDUP}. This is strictly stronger than the {@code h_L/D < 0.5} level test, which
   * corresponds to a liquid fraction of 0.5.
   * </p>
   *
   * @param h_L liquid height, in m
   * @param D pipe diameter, in m
   * @return true when the liquid fraction is at or above the bridging limit
   */
  private boolean bridgesTheBore(double h_L, double D) {
    return liquidAreaFraction(h_L, D) >= ANNULAR_BRIDGING_HOLDUP;
  }

  /**
   * In-situ liquid area fraction of a circular segment filled to {@code h_L}.
   *
   * @param h_L liquid height, in m
   * @param D pipe diameter, in m
   * @return the liquid area fraction, between 0 and 1
   */
  private double liquidAreaFraction(double h_L, double D) {
    if (h_L <= 0.0 || D <= 0.0) {
      return 0.0;
    }
    if (h_L >= D) {
      return 1.0;
    }
    double beta = 2.0 * Math.acos(1.0 - 2.0 * h_L / D);
    return (beta - Math.sin(beta)) / (2.0 * PI);
  }

  /**
   * Calculate bubble rise velocity using Harmathy correlation.
   *
   * @param D pipe diameter (m)
   * @param rho_L liquid density (kg/m³)
   * @param rho_G gas density (kg/m³)
   * @param sigma surface tension (N/m)
   * @return bubble rise velocity (m/s)
   */
  private double calcBubbleRiseVelocity(double D, double rho_L, double rho_G, double sigma) {
    double deltaRho = rho_L - rho_G;
    if (deltaRho < 1e-6) {
      return 0;
    }
    return 1.53 * Math.pow(GRAVITY * sigma * deltaRho / (rho_L * rho_L), 0.25);
  }

  /**
   * Get flow regime transition map for visualization/debugging.
   *
   * @param section Pipe section with fluid properties
   * @param U_SL_max Maximum superficial liquid velocity (m/s)
   * @param U_SG_max Maximum superficial gas velocity (m/s)
   * @param resolution Grid resolution
   * @return 2D array of flow regimes
   */
  public FlowRegime[][] getFlowRegimeMap(PipeSection section, double U_SL_max, double U_SG_max, int resolution) {
    FlowRegime[][] map = new FlowRegime[resolution][resolution];
    PipeSection testSection = section.clone();

    for (int i = 0; i < resolution; i++) {
      for (int j = 0; j < resolution; j++) {
        double U_SL = (i + 0.5) * U_SL_max / resolution;
        double U_SG = (j + 0.5) * U_SG_max / resolution;

        double U_M = U_SL + U_SG;
        if (U_M > 1e-6) {
          testSection.setLiquidHoldup(U_SL / U_M);
          testSection.setGasHoldup(U_SG / U_M);
          testSection.setLiquidVelocity(U_SL / Math.max(U_SL / U_M, 0.01));
          testSection.setGasVelocity(U_SG / Math.max(U_SG / U_M, 0.01));
          testSection.updateDerivedQuantities();

          map[i][j] = detectFlowRegime(testSection);
        } else {
          map[i][j] = FlowRegime.SINGLE_PHASE_LIQUID;
        }
      }
    }

    return map;
  }
}
