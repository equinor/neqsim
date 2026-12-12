package neqsim.process.equipment.pipeline.twophasepipe.closure;

import java.io.Serializable;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.closure.GeometryCalculator.StratifiedGeometry;

/**
 * Interfacial friction correlations for two-fluid multiphase pipe flow.
 *
 * <p>
 * Calculates the shear stress at the gas-liquid interface. This is a critical closure relation for the two-fluid model
 * momentum equations. The interfacial friction affects the slip between phases and pressure drop distribution.
 * </p>
 *
 * <h2>Correlations by Flow Regime</h2>
 * <ul>
 * <li><b>Stratified Smooth:</b> Taitel-Dukler (1976) - smooth interface assumption</li>
 * <li><b>Stratified Wavy:</b> Andritsos-Hanratty (1987) - accounts for wave roughness</li>
 * <li><b>Annular:</b> Wallis (1969) - film-core interaction</li>
 * <li><b>Slug:</b> Oliemans (1986) - bubble zone friction</li>
 * </ul>
 *
 * <h2>Sign Convention</h2>
 * <p>
 * Positive interfacial shear acts to accelerate the liquid and decelerate the gas (gas faster than liquid). The shear
 * stress is defined as: τ_i = 0.5 * f_i * ρ_c * (v_G - v_L) * |v_G - v_L|, where ρ_c is the continuous-phase density
 * selected by the regime closure.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class InterfacialFriction implements Serializable {

  private static final long serialVersionUID = 1L;
  private static final double GRAVITY = 9.81;

  /** Drag law for the dimensionally corrected dispersed-bubble source. */
  public enum BubbleDragModel {
    /** Historical rigid-sphere correlation. */
    SCHILLER_NAUMANN,
    /** Tomiyama et al. (1998), pure system. */
    TOMIYAMA_PURE,
    /** Tomiyama et al. (1998), slightly contaminated system. */
    TOMIYAMA_SLIGHTLY_CONTAMINATED,
    /** Tomiyama et al. (1998), fully contaminated system. */
    TOMIYAMA_CONTAMINATED
  }

  private BubbleDragModel bubbleDragModel = BubbleDragModel.SCHILLER_NAUMANN;

  /**
   * Select the drag correlation for the corrected source only.
   *
   * @param model dispersed-bubble drag model
   */
  public void setBubbleDragModel(BubbleDragModel model) {
    if (model == null) {
      throw new IllegalArgumentException("Bubble drag model is required");
    }
    bubbleDragModel = model;
  }

  /** @return configured model or the historical law for previously serialized objects */
  public BubbleDragModel getBubbleDragModel() {
    return bubbleDragModel == null ? BubbleDragModel.SCHILLER_NAUMANN : bubbleDragModel;
  }

  /** Retain validated compatibility scaling unless corrected stiff drag is explicitly selected. */
  private boolean useCorrectedBubbleDrag = false;

  /** Configurable bubble-size closure; lazily restored for legacy serialized objects. */
  private BubbleSizeClosure bubbleSizeClosure = new BubbleSizeClosure();

  /** Geometry calculator for stratified flow. */
  private GeometryCalculator geometryCalc;

  /**
   * Result container for interfacial friction calculations.
   */
  public static class InterfacialFrictionResult implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Interfacial shear stress (Pa). Positive = gas pushes liquid. */
    public double interfacialShear;

    /** Interfacial friction factor. */
    public double frictionFactor;

    /** Slip velocity (v_G - v_L) (m/s). */
    public double slipVelocity;

    /** Interfacial area per unit length (m²/m = m). */
    public double interfacialAreaPerLength;
  }

  /**
   * Constructor.
   */
  public InterfacialFriction() {
    this.geometryCalc = new GeometryCalculator();
  }

  /** Reference gas density of the Andritsos-Hanratty transition velocity (air at 1 atm), kg/m3. */
  public static final double ANDRITSOS_HANRATTY_REFERENCE_GAS_DENSITY = 1.3;

  /** Andritsos-Hanratty wave-transition superficial gas velocity at the reference density, m/s. */
  public static final double ANDRITSOS_HANRATTY_TRANSITION_VELOCITY = 5.0;

  /**
   * Andritsos-Hanratty (1987) wave enhancement of the stratified interfacial friction factor.
   *
   * <p>
   * {@code f_i/f_G = 1 + 15 sqrt(h_L/D) (U_SG/U_SG,t - 1)} above the wave transition {@code U_SG,t = 5 sqrt(1.3/rho_G)}
   * m/s, and one below it. The transition scales with the gas density, not with the liquid-to-gas density ratio. The
   * transient two-fluid momentum closure retains this published, bounded form because its interfacial shear is
   * validated against the severe-slugging cycle benchmark. The steady stratified hold-up root uses
   * {@link #stratifiedWaveEnhancement(double, double, double)} instead.
   * </p>
   *
   * @param superficialGasVelocity superficial gas velocity in m/s
   * @param gasDensity gas density in kg/m3
   * @param liquidLevelFraction equilibrium liquid level divided by the pipe diameter, 0-1
   * @return enhancement factor, at least one
   */
  public static double andritsosHanrattyEnhancement(double superficialGasVelocity, double gasDensity,
      double liquidLevelFraction) {
    if (!(gasDensity > 0.0) || !(liquidLevelFraction > 0.0) || !Double.isFinite(superficialGasVelocity)) {
      return 1.0;
    }
    double transition = ANDRITSOS_HANRATTY_TRANSITION_VELOCITY
        * Math.sqrt(ANDRITSOS_HANRATTY_REFERENCE_GAS_DENSITY / gasDensity);
    double ratio = Math.abs(superficialGasVelocity) / transition;
    if (ratio <= 1.0) {
      return 1.0;
    }
    return Math.min(ANDRITSOS_HANRATTY_MAXIMUM_ENHANCEMENT,
        1.0 + 15.0 * Math.sqrt(Math.min(1.0, liquidLevelFraction)) * (ratio - 1.0));
  }

  /**
   * Upper bound on the wave enhancement.
   *
   * <p>
   * The correlation was fitted to near-atmospheric air-water data. At the gas densities of a production or export line
   * (20-100 kg/m3) the transition velocity falls below 1 m/s and the unbounded form reaches twenty-fold or more. On a
   * 0.5 m, 100 bara wet-gas line that cut the stratified hold-up from 0.024 to 0.018 and removed the uphill liquid
   * accumulation of undulating terrain, so the pressure drop fell as the terrain grew. A bound of five kept that
   * response but left the interface too smooth for gas to carry a thin film up a gentle upslope: the stratified
   * momentum balance then only had the thick, near-bridging root and flagged slug flow where a thin stratified film is
   * observed. The bound of twelve admits the thin-film root on those slopes while still limiting the high-pressure
   * extrapolation. It is an engineering limit, not part of the published correlation.
   * </p>
   */
  public static final double ANDRITSOS_HANRATTY_MAXIMUM_ENHANCEMENT = 12.0;

  /** Coefficient of the squared liquid level fraction in {@link #stratifiedWaveEnhancement}. */
  public static final double WAVE_ENHANCEMENT_DEPTH_COEFFICIENT = 80.0;

  /** Largest value of {@code U_SG/U_SG,t - 1} credited by {@link #stratifiedWaveEnhancement}. */
  public static final double WAVE_ENHANCEMENT_RATIO_LIMIT = 4.0;

  /**
   * Wavy-stratified interfacial friction enhancement used by the steady two-fluid stratified hold-up closure.
   *
   * <p>
   * {@code f_i/f_G = 1 + 80 (h_L/D)^2 min(U_SG/U_SG,t - 1, 4)} above the Andritsos-Hanratty wave transition
   * {@code U_SG,t = 5 sqrt(1.3/rho_G)} m/s, and one below it. It differs from the published form in two ways. The
   * velocity-ratio term is not credited beyond four, about the end of the near-atmospheric data it was fitted to; at
   * production-line gas densities the transition falls below 1 m/s and the ratio reaches 5 to 15, where the unbounded
   * form (or a flat cap on it) makes the interface equally rough at every liquid level. The level enters squared
   * instead of as a square root, so a thin layer is credited with little wave roughness and a thick one with much. At
   * atmospheric air-water conditions (h_L/D 0.25, 10 m/s) the two forms give 6 and 8.5.
   * </p>
   *
   * <p>
   * The form was selected against a reference transient multiphase simulator on thirteen stratified sections of lean
   * wet gas, gas condensate and gas-oil lines at 30 to 100 bara (flat, 0.6 to 4.7 degrees up and down). With the capped
   * square-root form the flat holdups were 20 to 30 per cent low and the uphill Taitel-Dukler balance lost its thin
   * root between 1.6 and 2.5 degrees, jumping from 0.025 to 0.32 where the reference rises smoothly 0.028, 0.072, 0.14.
   * With this form the same sections give 0.030, 0.089, 0.137, eleven of the thirteen sections are within 10 per cent,
   * and the mean log holdup error falls from 0.24 to 0.06 on flat and from 0.49 to 0.10 on inclined sections. A linear
   * level dependence (slope 20, ratio limit 3) scores 0.13 and 0.15; the square-root forms do not get below 0.2 on
   * either group whatever their slope, limit or cap.
   * </p>
   *
   * @param superficialGasVelocity superficial gas velocity in m/s
   * @param gasDensity gas density in kg/m3
   * @param liquidLevelFraction equilibrium liquid level divided by the pipe diameter, 0-1
   * @return enhancement factor, at least one
   */
  public static double stratifiedWaveEnhancement(double superficialGasVelocity, double gasDensity,
      double liquidLevelFraction) {
    if (!(gasDensity > 0.0) || !(liquidLevelFraction > 0.0) || !Double.isFinite(superficialGasVelocity)) {
      return 1.0;
    }
    double transition = ANDRITSOS_HANRATTY_TRANSITION_VELOCITY
        * Math.sqrt(ANDRITSOS_HANRATTY_REFERENCE_GAS_DENSITY / gasDensity);
    double ratio = Math.abs(superficialGasVelocity) / transition;
    if (ratio <= 1.0) {
      return 1.0;
    }
    double level = Math.min(1.0, liquidLevelFraction);
    return 1.0
        + WAVE_ENHANCEMENT_DEPTH_COEFFICIENT * level * level * Math.min(WAVE_ENHANCEMENT_RATIO_LIMIT, ratio - 1.0);
  }

  /**
   * Calculate interfacial friction for the current flow conditions.
   *
   * @param flowRegime Current flow regime
   * @param gasVelocity Gas velocity (m/s)
   * @param liquidVelocity Liquid velocity (m/s)
   * @param gasDensity Gas density (kg/m³)
   * @param liquidDensity Liquid density (kg/m³)
   * @param gasViscosity Gas dynamic viscosity (Pa·s)
   * @param liquidViscosity Liquid dynamic viscosity (Pa·s)
   * @param liquidHoldup Liquid holdup (0-1)
   * @param diameter Pipe diameter (m)
   * @param surfaceTension Surface tension (N/m)
   * @return Interfacial friction result
   */
  public InterfacialFrictionResult calculate(FlowRegime flowRegime, double gasVelocity, double liquidVelocity,
      double gasDensity, double liquidDensity, double gasViscosity, double liquidViscosity, double liquidHoldup,
      double diameter, double surfaceTension) {
    switch (flowRegime) {
    case STRATIFIED_SMOOTH:
      return calcStratifiedSmooth(gasVelocity, liquidVelocity, gasDensity, liquidDensity, gasViscosity, liquidViscosity,
          liquidHoldup, diameter);

    case STRATIFIED_WAVY:
      return calcStratifiedWavy(gasVelocity, liquidVelocity, gasDensity, liquidDensity, gasViscosity, liquidViscosity,
          liquidHoldup, diameter, surfaceTension);

    case ANNULAR:
    case MIST:
      return calcAnnular(gasVelocity, liquidVelocity, gasDensity, liquidDensity, gasViscosity, liquidViscosity,
          liquidHoldup, diameter, surfaceTension);

    case SLUG:
      return calcSlug(gasVelocity, liquidVelocity, gasDensity, liquidDensity, gasViscosity, liquidViscosity,
          liquidHoldup, diameter);

    case CHURN:
      return calcChurn(gasVelocity, liquidVelocity, gasDensity, liquidDensity, gasViscosity, liquidViscosity,
          liquidHoldup, diameter, surfaceTension);

    case BUBBLE:
    case DISPERSED_BUBBLE:
      return calcBubble(gasVelocity, liquidVelocity, gasDensity, liquidDensity, gasViscosity, liquidViscosity,
          liquidHoldup, diameter, surfaceTension);

    case SINGLE_PHASE_GAS:
    case SINGLE_PHASE_LIQUID:
      // No interface in single-phase flow
      return new InterfacialFrictionResult();

    default:
      return calcStratifiedSmooth(gasVelocity, liquidVelocity, gasDensity, liquidDensity, gasViscosity, liquidViscosity,
          liquidHoldup, diameter);
    }
  }

  /**
   * Calculate interfacial friction for stratified smooth flow.
   *
   * <p>
   * Uses Taitel-Dukler (1976) approach: treats interface as smooth wall with gas-side friction.
   * </p>
   *
   * @param vG gas velocity in m/s
   * @param vL liquid velocity in m/s
   * @param rhoG gas density in kg/m3
   * @param rhoL liquid density in kg/m3
   * @param muG gas viscosity in Pa.s
   * @param muL liquid viscosity in Pa.s
   * @param alphaL liquid holdup fraction
   * @param D pipe diameter in m
   * @return interfacial friction result
   */
  private InterfacialFrictionResult calcStratifiedSmooth(double vG, double vL, double rhoG, double rhoL, double muG,
      double muL, double alphaL, double D) {
    InterfacialFrictionResult result = new InterfacialFrictionResult();

    // Get geometry
    StratifiedGeometry geom = geometryCalc.calculateFromHoldup(alphaL, D);

    // Slip velocity
    result.slipVelocity = vG - vL;

    // Interfacial width per unit length
    result.interfacialAreaPerLength = geom.interfacialWidth;

    if (Math.abs(result.slipVelocity) < 1e-10 || geom.interfacialWidth < 1e-10) {
      return result;
    }

    // Gas-side Reynolds number based on slip velocity
    // Use gas hydraulic diameter for characteristic length
    double D_G = geom.gasHydraulicDiameter;
    if (D_G < 1e-10) {
      D_G = D * (1 - alphaL);
    }

    double Re_G = rhoG * Math.abs(result.slipVelocity) * D_G / muG;

    // Smooth interface friction factor (same as smooth pipe)
    if (Re_G < 2300) {
      result.frictionFactor = 16.0 / Math.max(Re_G, 1.0);
    } else {
      // Blasius correlation for turbulent smooth pipe
      result.frictionFactor = 0.079 / Math.pow(Re_G, 0.25);
    }

    // Interfacial shear stress
    // τ_i = 0.5 * f_i * ρ_G * (v_G - v_L) * |v_G - v_L|
    result.interfacialShear = 0.5 * result.frictionFactor * rhoG * result.slipVelocity * Math.abs(result.slipVelocity);

    return result;
  }

  /**
   * Calculate interfacial friction for stratified wavy flow.
   *
   * <p>
   * Uses Andritsos-Hanratty (1987) correlation which accounts for wave-induced roughness.
   * </p>
   *
   * @param vG gas velocity in m/s
   * @param vL liquid velocity in m/s
   * @param rhoG gas density in kg/m³
   * @param rhoL liquid density in kg/m³
   * @param muG gas viscosity in Pa·s
   * @param muL liquid viscosity in Pa·s
   * @param alphaL liquid holdup (volume fraction)
   * @param D pipe diameter in m
   * @param sigma surface tension in N/m
   * @return interfacial friction calculation result
   */
  private InterfacialFrictionResult calcStratifiedWavy(double vG, double vL, double rhoG, double rhoL, double muG,
      double muL, double alphaL, double D, double sigma) {
    InterfacialFrictionResult result = new InterfacialFrictionResult();

    // Get geometry
    StratifiedGeometry geom = geometryCalc.calculateFromHoldup(alphaL, D);

    result.slipVelocity = vG - vL;
    result.interfacialAreaPerLength = geom.interfacialWidth;

    if (Math.abs(result.slipVelocity) < 1e-10 || geom.interfacialWidth < 1e-10) {
      return result;
    }

    // First get smooth interface friction factor
    double D_G = geom.gasHydraulicDiameter;
    if (D_G < 1e-10) {
      D_G = D * (1 - alphaL);
    }

    double Re_G = rhoG * Math.abs(result.slipVelocity) * D_G / muG;
    double f_smooth;
    if (Re_G < 2300) {
      f_smooth = 16.0 / Math.max(Re_G, 1.0);
    } else {
      f_smooth = 0.079 / Math.pow(Re_G, 0.25);
    }

    // Retain the published bounded wave law for transient interfacial shear. The calibrated depth-squared law is a
    // steady hold-up closure: using it here weakens thin-film gas-to-liquid momentum transfer enough to suppress the
    // validated severe-slugging blowout/fallback cycle.
    double enhancementFactor = andritsosHanrattyEnhancement(Math.abs(vG) * (1.0 - alphaL), rhoG, geom.liquidLevel / D);

    result.frictionFactor = f_smooth * enhancementFactor;

    // Interfacial shear stress
    result.interfacialShear = 0.5 * result.frictionFactor * rhoG * result.slipVelocity * Math.abs(result.slipVelocity);

    return result;
  }

  /**
   * Calculate interfacial friction for annular flow.
   *
   * <p>
   * Uses Wallis (1969) correlation for gas-core / liquid-film interaction.
   * </p>
   *
   * @param vG gas velocity in m/s
   * @param vL liquid velocity in m/s
   * @param rhoG gas density in kg/m³
   * @param rhoL liquid density in kg/m³
   * @param muG gas viscosity in Pa·s
   * @param muL liquid viscosity in Pa·s
   * @param alphaL liquid holdup (volume fraction)
   * @param D pipe diameter in m
   * @param sigma surface tension in N/m
   * @return interfacial friction calculation result
   */
  private InterfacialFrictionResult calcAnnular(double vG, double vL, double rhoG, double rhoL, double muG, double muL,
      double alphaL, double D, double sigma) {
    InterfacialFrictionResult result = new InterfacialFrictionResult();

    // Film thickness
    double delta = geometryCalc.calcAnnularFilmThickness(alphaL, D);

    // Core diameter
    double D_core = D - 2.0 * delta;
    if (D_core < 1e-10) {
      return result;
    }

    result.slipVelocity = vG - vL;
    result.interfacialAreaPerLength = Math.PI * D_core; // Perimeter of core

    if (Math.abs(result.slipVelocity) < 1e-10) {
      return result;
    }

    // Gas Reynolds number
    double Re_G = rhoG * Math.abs(vG) * D_core / muG;

    // Wallis correlation: f_i = f_G * (1 + 300 * δ/D)
    // Base friction factor
    double f_G;
    if (Re_G < 2300) {
      f_G = 16.0 / Math.max(Re_G, 1.0);
    } else {
      f_G = 0.079 / Math.pow(Re_G, 0.25);
    }

    // Enhancement due to wavy film
    double wallisEnhancement = 1.0 + 300.0 * delta / D;
    wallisEnhancement = Math.min(wallisEnhancement, 50.0); // Cap

    result.frictionFactor = f_G * wallisEnhancement;

    // Interfacial shear
    result.interfacialShear = 0.5 * result.frictionFactor * rhoG * result.slipVelocity * Math.abs(result.slipVelocity);

    return result;
  }

  /**
   * Calculate interfacial friction for slug flow.
   *
   * <p>
   * Uses Oliemans (1986) approach for Taylor bubble zone.
   * </p>
   *
   * @param vG gas velocity (m/s)
   * @param vL liquid velocity (m/s)
   * @param rhoG gas density (kg/m3)
   * @param rhoL liquid density (kg/m3)
   * @param muG gas viscosity (Pa.s)
   * @param muL liquid viscosity (Pa.s)
   * @param alphaL liquid holdup fraction
   * @param D pipe diameter (m)
   * @return interfacial friction result
   */
  private InterfacialFrictionResult calcSlug(double vG, double vL, double rhoG, double rhoL, double muG, double muL,
      double alphaL, double D) {
    InterfacialFrictionResult result = new InterfacialFrictionResult();

    result.slipVelocity = vG - vL;

    // In slug body, phases are mixed - use bubble swarm approach
    // The capillary size uses the magnitude of the buoyancy contrast. At equal
    // densities the buoyancy length is unbounded and pipe confinement sets the size.
    double densityContrast = Math.abs(rhoL - rhoG);
    double diameterLimit = D / 10.0;
    double d_b = densityContrast == 0.0 ? diameterLimit
        : Math.min(2.0 * Math.sqrt(0.725 * 0.02 / (densityContrast * GRAVITY)), diameterLimit);

    // Interfacial area concentration for dispersed bubbles: a = 6 * (1-alphaL) / d_b
    double alphaG = 1.0 - alphaL;
    double a_i = 6.0 * alphaG / d_b;
    result.interfacialAreaPerLength = a_i * Math.PI * D * D / 4.0;

    if (Math.abs(result.slipVelocity) < 1e-10) {
      return result;
    }

    // Bubble drag coefficient (Ishii-Zuber)
    double Re_b = rhoL * Math.abs(result.slipVelocity) * d_b / muL;
    double C_D;
    if (Re_b < 1000) {
      C_D = 24.0 / Math.max(Re_b, 0.1) * (1.0 + 0.15 * Math.pow(Re_b, 0.687));
    } else {
      C_D = 0.44;
    }

    // Convert to friction factor: f_i = C_D * d_b / (4 * D)
    result.frictionFactor = C_D * d_b / (4.0 * D);

    // Interfacial shear
    result.interfacialShear = 0.5 * result.frictionFactor * rhoG * result.slipVelocity * Math.abs(result.slipVelocity);

    return result;
  }

  /**
   * Calculate interfacial friction for churn flow.
   *
   * <p>
   * Uses enhanced annular-type correlation.
   * </p>
   *
   * @param vG gas velocity (m/s)
   * @param vL liquid velocity (m/s)
   * @param rhoG gas density (kg/m3)
   * @param rhoL liquid density (kg/m3)
   * @param muG gas viscosity (Pa.s)
   * @param muL liquid viscosity (Pa.s)
   * @param alphaL liquid holdup fraction
   * @param D pipe diameter (m)
   * @param sigma surface tension (N/m)
   * @return interfacial friction result
   */
  private InterfacialFrictionResult calcChurn(double vG, double vL, double rhoG, double rhoL, double muG, double muL,
      double alphaL, double D, double sigma) {
    // Use annular correlation with higher enhancement
    InterfacialFrictionResult result = calcAnnular(vG, vL, rhoG, rhoL, muG, muL, alphaL, D, sigma);

    // Enhance for chaotic flow
    result.frictionFactor *= 1.5;
    result.interfacialShear *= 1.5;

    return result;
  }

  /**
   * Evaluate bubble drag from the independently transported gas volume fraction.
   *
   * <p>
   * Using the gas fraction directly retains positive trace inertia when the liquid fraction rounds to one. The force
   * remains proportional to gas holdup and vanishes only at the exactly absent endpoint.
   * </p>
   *
   * @param vG gas velocity in m/s
   * @param vL liquid velocity in m/s
   * @param rhoG gas density in kg/m3
   * @param rhoL liquid density in kg/m3
   * @param muG gas viscosity in Pa s
   * @param muL liquid viscosity in Pa s
   * @param alphaG independently represented gas volume fraction
   * @param diameter pipe diameter in m
   * @param sigma surface tension in N/m
   * @return configured bubble drag and interface area per length
   */
  public InterfacialFrictionResult calculateBubbleWithGasHoldup(double vG, double vL, double rhoG, double rhoL,
      double muG, double muL, double alphaG, double diameter, double sigma) {
    return calcBubble(vG, vL, rhoG, rhoL, muG, muL, alphaG, diameter, sigma, useCorrectedBubbleDrag);
  }

  /**
   * Calculate interfacial friction for bubble flow.
   *
   * <p>
   * Uses drag on individual bubbles in liquid continuum.
   * </p>
   *
   * @param vG gas velocity in m/s
   * @param vL liquid velocity in m/s
   * @param rhoG gas density in kg/m³
   * @param rhoL liquid density in kg/m³
   * @param muG gas viscosity in Pa·s
   * @param muL liquid viscosity in Pa·s
   * @param alphaL liquid holdup (volume fraction)
   * @param D pipe diameter in m
   * @param surfaceTension surface tension in N/m
   * @return interfacial friction calculation result
   */
  private InterfacialFrictionResult calcBubble(double vG, double vL, double rhoG, double rhoL, double muG, double muL,
      double alphaL, double D, double surfaceTension) {
    return calcBubble(vG, vL, rhoG, rhoL, muG, muL, 1.0 - alphaL, D, surfaceTension, useCorrectedBubbleDrag);
  }

  /**
   * Evaluate the configured force law without subtracting the liquid fraction from unity.
   *
   * @param vG gas velocity in m/s
   * @param vL liquid velocity in m/s
   * @param rhoG gas density in kg/m3
   * @param rhoL liquid density in kg/m3
   * @param muG gas viscosity in Pa s
   * @param muL liquid viscosity in Pa s
   * @param alphaG gas volume fraction
   * @param D pipe diameter in m
   * @param surfaceTension surface tension in N/m
   * @param useCorrectedDrag true for the dimensionally corrected force scaling
   * @return interfacial force representation
   */
  private InterfacialFrictionResult calcBubble(double vG, double vL, double rhoG, double rhoL, double muG, double muL,
      double alphaG, double D, double surfaceTension, boolean useCorrectedDrag) {
    InterfacialFrictionResult result = new InterfacialFrictionResult();

    result.slipVelocity = vG - vL;

    // Historical algebraic buoyancy/capillary scale with explicit closure configuration.
    double d_b = getBubbleSizeClosure().estimateDiameter(D, rhoL, rhoG, GRAVITY, surfaceTension);

    // Interfacial area concentration
    if (alphaG <= 0.0) {
      return result;
    }

    double a_i = 6.0 * alphaG / d_b;
    result.interfacialAreaPerLength = a_i * Math.PI * D * D / 4.0;

    if (useCorrectedDrag && getBubbleDragModel() != BubbleDragModel.SCHILLER_NAUMANN) {
      BubbleSizeClosure size = getBubbleSizeClosure();
      double sigma = size.isUseLocalSurfaceTension() ? surfaceTension : size.getSurfaceTension();
      setTomiyamaDrag(result, d_b, rhoL, rhoG, muL, sigma);
      return result;
    }

    if (Math.abs(result.slipVelocity) < 1e-10) {
      return result;
    }

    // Bubble Reynolds number
    double Re_b = rhoL * Math.abs(result.slipVelocity) * d_b / muL;

    // Drag coefficient (Schiller-Naumann)
    double C_D;
    if (Re_b < 0.1) {
      C_D = 240.0; // Stokes limit with factor
    } else if (Re_b < 1000) {
      C_D = 24.0 / Re_b * (1.0 + 0.15 * Math.pow(Re_b, 0.687));
    } else {
      C_D = 0.44;
    }

    if (useCorrectedDrag) {
      // Express the standard dispersed-phase drag force
      // F_D/V = 3/4 C_D rho_L alpha_G |u_r| u_r / d_b
      // as tau_i * a_i, with a_i = 6 alpha_G/d_b and
      // tau_i = 1/8 C_D rho_L |u_r| u_r = 1/2 f_i rho_L |u_r| u_r.
      result.frictionFactor = C_D / 4.0;
    } else {
      // Preserve the existing quantitatively benchmarked response until the corrected
      // closure is validated for the public severe-slugging case.
      result.frictionFactor = C_D * d_b / (4.0 * D);
    }

    // Interfacial shear (drag force per unit volume * characteristic length)
    result.interfacialShear = 0.5 * result.frictionFactor * rhoL * result.slipVelocity * Math.abs(result.slipVelocity);

    return result;
  }

  /**
   * Evaluate Tomiyama et al. (1998), doi:10.1299/jsmeb.41.472, using the product of drag coefficient and Reynolds
   * number. This gives a continuous viscous force at vanishing slip without dividing the shear by slip.
   *
   * @param result bubble closure carrying the signed slip in m/s
   * @param diameter equivalent bubble diameter in m
   * @param rhoL continuous liquid density in kg/m3
   * @param rhoG gas density in kg/m3
   * @param viscosity liquid viscosity in Pa s
   * @param sigma selected surface tension in N/m
   */
  private void setTomiyamaDrag(InterfacialFrictionResult result, double diameter, double rhoL, double rhoG,
      double viscosity, double sigma) {
    if (!Double.isFinite(viscosity) || viscosity <= 0.0 || rhoL <= rhoG || !Double.isFinite(result.slipVelocity)) {
      throw new IllegalArgumentException("Tomiyama drag requires positive viscosity, buoyant gas and finite slip");
    }
    if (result.slipVelocity == 0.0) {
      return;
    }
    double re = rhoL * Math.abs(result.slipVelocity) * diameter / viscosity;
    double eo = GRAVITY * (rhoL - rhoG) * diameter * diameter / sigma;
    BubbleDragModel model = getBubbleDragModel();
    double limit = model == BubbleDragModel.TOMIYAMA_PURE ? 16.0 : 24.0;
    double spherical = limit * (1.0 + 0.15 * Math.pow(re, 0.687));
    if (model != BubbleDragModel.TOMIYAMA_CONTAMINATED) {
      spherical = Math.min(spherical, 3.0 * limit);
    }
    double cdRe = Math.max(spherical, (8.0 / 3.0) * eo / (eo + 4.0) * re);
    result.frictionFactor = 0.25 * cdRe / re;
    result.interfacialShear = 0.125 * cdRe * viscosity / diameter * result.slipVelocity;
  }

  /**
   * Calculate the interfacial friction force per unit pipe length.
   *
   * <p>
   * This is the force that appears in the momentum equations: F_i = τ_i * S_i where S_i is the interfacial
   * width/perimeter per unit length.
   * </p>
   *
   * @param flowRegime Current flow regime
   * @param gasVelocity Gas velocity (m/s)
   * @param liquidVelocity Liquid velocity (m/s)
   * @param gasDensity Gas density (kg/m³)
   * @param liquidDensity Liquid density (kg/m³)
   * @param gasViscosity Gas viscosity (Pa·s)
   * @param liquidViscosity Liquid viscosity (Pa·s)
   * @param liquidHoldup Liquid holdup (0-1)
   * @param diameter Pipe diameter (m)
   * @param surfaceTension Surface tension (N/m)
   * @return Interfacial friction force per unit length (N/m)
   */
  public double calcInterfacialForce(FlowRegime flowRegime, double gasVelocity, double liquidVelocity,
      double gasDensity, double liquidDensity, double gasViscosity, double liquidViscosity, double liquidHoldup,
      double diameter, double surfaceTension) {
    InterfacialFrictionResult result = calculate(flowRegime, gasVelocity, liquidVelocity, gasDensity, liquidDensity,
        gasViscosity, liquidViscosity, liquidHoldup, diameter, surfaceTension);

    return result.interfacialShear * result.interfacialAreaPerLength;
  }

  /**
   * Calculate the dimensionally correct configured bubble force independently of compatibility mode.
   *
   * @param flowRegime bubble or dispersed-bubble flow regime
   * @param gasVelocity gas velocity in m/s
   * @param liquidVelocity liquid velocity in m/s
   * @param gasDensity gas density in kg/m3
   * @param liquidDensity liquid density in kg/m3
   * @param gasViscosity gas viscosity in Pa s
   * @param liquidViscosity liquid viscosity in Pa s
   * @param liquidHoldup liquid volume fraction
   * @param diameter pipe internal diameter in m
   * @param surfaceTension gas-liquid surface tension in N/m
   * @return corrected drag force per pipe length in N/m
   */
  public double calcCorrectedBubbleDragForce(FlowRegime flowRegime, double gasVelocity, double liquidVelocity,
      double gasDensity, double liquidDensity, double gasViscosity, double liquidViscosity, double liquidHoldup,
      double diameter, double surfaceTension) {
    if (flowRegime != FlowRegime.BUBBLE && flowRegime != FlowRegime.DISPERSED_BUBBLE) {
      return calcInterfacialForce(flowRegime, gasVelocity, liquidVelocity, gasDensity, liquidDensity, gasViscosity,
          liquidViscosity, liquidHoldup, diameter, surfaceTension);
    }
    InterfacialFrictionResult result = calcBubble(gasVelocity, liquidVelocity, gasDensity, liquidDensity, gasViscosity,
        liquidViscosity, 1.0 - liquidHoldup, diameter, surfaceTension, true);
    return result.interfacialShear * result.interfacialAreaPerLength;
  }

  /**
   * Get the configurable bubble-size closure used by bubble and dispersed-bubble regimes.
   *
   * <p>
   * Lazy initialization preserves compatibility when reading serialized objects created before the closure was attached
   * to this model.
   * </p>
   *
   * @return mutable bubble-size closure configuration
   */
  public BubbleSizeClosure getBubbleSizeClosure() {
    if (bubbleSizeClosure == null) {
      bubbleSizeClosure = new BubbleSizeClosure();
    }
    return bubbleSizeClosure;
  }

  /**
   * Select the corrected dispersed-bubble force representation.
   *
   * <p>
   * This is configured automatically by {@code TwoFluidPipe.setEnableStiffBubbleDrag(true)}. Direct use without a stiff
   * source integrator can violate the explicit time-step limit.
   * </p>
   *
   * @param useCorrected true for {@code f_i = C_D/4}; false for compatibility scaling
   */
  public void setUseCorrectedBubbleDrag(boolean useCorrected) {
    this.useCorrectedBubbleDrag = useCorrected;
  }

  /**
   * Check whether the corrected dispersed-bubble force representation is selected.
   *
   * @return true for the dimensionally correct bubble force representation
   */
  public boolean isUseCorrectedBubbleDrag() {
    return useCorrectedBubbleDrag;
  }

  // ============ Hart Correlation (1989) for Stratified Wavy Flow ============

  /**
   * Calculate interfacial friction using the Hart et al. (1989) correlation.
   *
   * <p>
   * The Hart correlation provides an alternative to Andritsos-Hanratty for stratified wavy flow, particularly suited
   * for oil-gas systems. Reference: Hart, J., Hamersma, P.J., and Fortuin, J.M.H. (1989), "Correlations predicting
   * frictional pressure drop and liquid holdup during horizontal gas-liquid pipe flow with a small liquid holdup", Int.
   * J. Multiphase Flow.
   * </p>
   *
   * <p>
   * The correlation is:
   * </p>
   *
   * <p>
   * $$f_i = 0.0142 + 22.0 \cdot \left(\frac{h_L}{D}\right)^{1.5} \cdot \left(\frac{v_G - v_L}{v_G}\right)^{0.9}$$
   *
   * @param vG Gas velocity (m/s)
   * @param vL Liquid velocity (m/s)
   * @param rhoG Gas density (kg/m³)
   * @param rhoL Liquid density (kg/m³)
   * @param muG Gas viscosity (Pa·s)
   * @param muL Liquid viscosity (Pa·s)
   * @param alphaL Liquid holdup (0-1)
   * @param D Pipe diameter (m)
   * @return Interfacial friction result with Hart correlation
   */
  public InterfacialFrictionResult calcHartCorrelation(double vG, double vL, double rhoG, double rhoL, double muG,
      double muL, double alphaL, double D) {
    InterfacialFrictionResult result = new InterfacialFrictionResult();

    // Get geometry
    StratifiedGeometry geom = geometryCalc.calculateFromHoldup(alphaL, D);

    result.slipVelocity = vG - vL;
    result.interfacialAreaPerLength = geom.interfacialWidth;

    if (Math.abs(result.slipVelocity) < 1e-10 || geom.interfacialWidth < 1e-10) {
      return result;
    }

    // Dimensionless liquid level
    double hL_D = geom.liquidLevel / D;
    hL_D = Math.max(0.01, Math.min(0.99, hL_D)); // Bound for numerical stability

    // Slip velocity ratio
    double slipRatio = 0.0;
    if (Math.abs(vG) > 1e-6) {
      slipRatio = Math.abs(result.slipVelocity / vG);
      slipRatio = Math.min(slipRatio, 2.0); // Cap for stability
    }

    // Hart correlation: f_i = 0.0142 + 22.0 * (h_L/D)^1.5 * ((v_G - v_L)/v_G)^0.9
    result.frictionFactor = 0.0142 + 22.0 * Math.pow(hL_D, 1.5) * Math.pow(slipRatio, 0.9);

    // Cap friction factor to reasonable range
    result.frictionFactor = Math.min(result.frictionFactor, 0.5);

    // Interfacial shear stress
    result.interfacialShear = 0.5 * result.frictionFactor * rhoG * result.slipVelocity * Math.abs(result.slipVelocity);

    return result;
  }

  /**
   * Calculate interfacial friction using enhanced Andreussi-Persen (1987) correlation.
   *
   * <p>
   * The Andreussi-Persen correlation is commonly used in commercial codes like OLGA. Reference: Andreussi, P. and
   * Persen, L.N. (1987), "Stratified gas-liquid flow in downwardly inclined pipes", Int. J. Multiphase Flow.
   * </p>
   *
   * @param vG Gas velocity (m/s)
   * @param vL Liquid velocity (m/s)
   * @param rhoG Gas density (kg/m³)
   * @param rhoL Liquid density (kg/m³)
   * @param muG Gas viscosity (Pa·s)
   * @param liquidHoldup Liquid holdup (0-1)
   * @param D Pipe diameter (m)
   * @param inclination Pipe inclination angle (radians, positive = uphill)
   * @return Interfacial friction result
   */
  public InterfacialFrictionResult calcAndreussiPersenCorrelation(double vG, double vL, double rhoG, double rhoL,
      double muG, double liquidHoldup, double D, double inclination) {
    InterfacialFrictionResult result = new InterfacialFrictionResult();

    // Get geometry
    StratifiedGeometry geom = geometryCalc.calculateFromHoldup(liquidHoldup, D);

    result.slipVelocity = vG - vL;
    result.interfacialAreaPerLength = geom.interfacialWidth;

    if (Math.abs(result.slipVelocity) < 1e-10 || geom.interfacialWidth < 1e-10) {
      return result;
    }

    // Gas hydraulic diameter
    double D_G = geom.gasHydraulicDiameter;
    if (D_G < 1e-10) {
      D_G = D * (1 - liquidHoldup);
    }

    // Gas Reynolds number
    double Re_G = rhoG * Math.abs(result.slipVelocity) * D_G / muG;

    // Base friction factor (smooth)
    double f_base;
    if (Re_G < 2300) {
      f_base = 16.0 / Math.max(Re_G, 1.0);
    } else {
      f_base = 0.079 / Math.pow(Re_G, 0.25);
    }

    // Andreussi-Persen enhancement
    // Accounts for wave formation and inclination effects
    double hL_D = geom.liquidLevel / D;
    double Fr_L = Math.abs(vL) / Math.sqrt(GRAVITY * geom.liquidLevel + 1e-10);

    // Enhancement factor depends on Froude number and inclination
    double enhancement = 1.0;
    if (inclination > 0.01) {
      // Uphill: waves grow faster
      enhancement = 1.0 + 10.0 * Math.sqrt(hL_D) * (1.0 + Fr_L);
    } else if (inclination < -0.01) {
      // Downhill: waves damped
      enhancement = 1.0 + 5.0 * Math.sqrt(hL_D) * Math.max(0.5, 1.0 - Fr_L);
    } else {
      // Horizontal
      enhancement = 1.0 + 8.0 * Math.sqrt(hL_D) * (1.0 + 0.5 * Fr_L);
    }

    enhancement = Math.min(enhancement, 25.0);
    result.frictionFactor = f_base * enhancement;

    // Interfacial shear stress
    result.interfacialShear = 0.5 * result.frictionFactor * rhoG * result.slipVelocity * Math.abs(result.slipVelocity);

    return result;
  }
}
