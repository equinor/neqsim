package neqsim.process.equipment.pipeline.twophasepipe;

import neqsim.process.equipment.pipeline.twophasepipe.closure.GeometryCalculator;
import neqsim.process.equipment.pipeline.twophasepipe.closure.GeometryCalculator.StratifiedGeometry;
import neqsim.process.equipment.pipeline.twophasepipe.closure.OilWaterFlowRegimeDetector;
import neqsim.process.equipment.pipeline.twophasepipe.closure.OilWaterFlowRegimeDetector.OilWaterFlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.closure.OilWaterFlowRegimeDetector.OilWaterResult;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.ConservativeStateLimiter;

/**
 * Extended pipe section state for the two-fluid model.
 *
 * <p>
 * Extends the base {@link PipeSection} with additional state variables and methods required for the two-fluid
 * conservation equations. Key additions include:
 * </p>
 * <ul>
 * <li>Separate conservative variables for each phase</li>
 * <li>Wetted perimeter and interfacial geometry</li>
 * <li>Wall and interfacial shear stresses</li>
 * <li>Source term storage</li>
 * </ul>
 *
 * <h2>Conservative Variables</h2>
 * <p>
 * For each phase k (gas or liquid), the conservative variables are:
 * </p>
 * <ul>
 * <li>U1 = α_k * ρ_k * A (mass per unit length)</li>
 * <li>U2 = α_k * ρ_k * v_k * A (momentum per unit length)</li>
 * <li>U3 = α_k * ρ_k * E_k * A (energy per unit length)</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 * @see PipeSection
 */
public class TwoFluidSection extends PipeSection {

  private static final long serialVersionUID = 1L;

  /**
   * Phase mass per length in kg/m at or below which legacy primitive recovery keeps the previous phase velocity.
   */
  public static final double LEGACY_TRACE_MASS_PER_LENGTH = 1.0e-12;

  /** Magnitude limit in m/s that legacy primitive recovery applies to the gas velocity. */
  public static final double LEGACY_MAXIMUM_GAS_VELOCITY = 100.0;

  /** Magnitude limit in m/s that legacy primitive recovery applies to bulk-liquid, oil and water velocities. */
  public static final double LEGACY_MAXIMUM_LIQUID_VELOCITY = 50.0;

  // ============ Geometry for two-fluid model ============

  /** Gas wetted perimeter (m). */
  private double gasWettedPerimeter;

  /** Liquid wetted perimeter (m). */
  private double liquidWettedPerimeter;

  /** Interfacial width/perimeter (m). */
  private double interfacialWidth;

  /** Liquid level for stratified flow (m). */
  private double stratifiedLiquidLevel;

  /** Gas hydraulic diameter (m). */
  private double gasHydraulicDiameter;

  /** Liquid hydraulic diameter (m). */
  private double liquidHydraulicDiameter;

  // ============ Shear stresses ============

  /** Gas wall shear stress (Pa). */
  private double gasWallShear;

  /** Liquid wall shear stress (Pa). */
  private double liquidWallShear;

  /** Interfacial shear stress (Pa). Positive = gas pushes liquid. */
  private double interfacialShear;

  // ============ Source terms (per unit length) ============

  /** Gas mass source (kg/(m·s)). From liquid evaporation. */
  private double gasMassSource;

  /** Liquid mass source (kg/(m·s)). From gas condensation. */
  private double liquidMassSource;

  /** Gas momentum source (N/m). Wall + interfacial + gravity. */
  private double gasMomentumSource;

  /** Liquid momentum source (N/m). Wall + interfacial + gravity. */
  private double liquidMomentumSource;

  /** Energy source (W/m). Heat transfer + friction work. */
  private double energySource;

  // ============ Conservative variables ============

  /** Gas mass per unit length: α_g * ρ_g * A (kg/m). */
  private double gasMassPerLength;

  /** Liquid mass per unit length: α_L * ρ_L * A (kg/m). */
  private double liquidMassPerLength;

  /** Gas momentum per unit length: α_g * ρ_g * v_g * A (kg/s). */
  private double gasMomentumPerLength;

  /** Liquid momentum per unit length: α_L * ρ_L * v_L * A (kg/s). */
  private double liquidMomentumPerLength;

  /** Mixture energy per unit length: (α_g*ρ_g*E_g + α_L*ρ_L*E_L) * A (J/m). */
  private double energyPerLength;

  /** Whether separate transported liquid phase caloric properties are available. */
  private boolean phaseResolvedEnthalpies;

  /** Specific enthalpy of transported oil, J/kg. */
  private double oilEnthalpy;

  /** Specific enthalpy of transported aqueous phase, J/kg. */
  private double waterEnthalpy;

  /**
   * Install independently evaluated liquid phase enthalpies.
   *
   * @param oil oil specific enthalpy in J/kg
   * @param water aqueous specific enthalpy in J/kg
   */
  public void setPhaseEnthalpies(double oil, double water) {
    oilEnthalpy = oil;
    waterEnthalpy = water;
    phaseResolvedEnthalpies = true;
  }

  /** @return oil specific enthalpy in J/kg, or the legacy bulk liquid value */
  public double getOilEnthalpy() {
    return phaseResolvedEnthalpies ? oilEnthalpy : getLiquidEnthalpy();
  }

  /** @return aqueous specific enthalpy in J/kg, or the legacy bulk liquid value */
  public double getWaterEnthalpy() {
    return phaseResolvedEnthalpies ? waterEnthalpy : getLiquidEnthalpy();
  }

  // ============ Three-phase support ============

  private double oilSoundSpeed;
  private double waterSoundSpeed;
  private boolean hasLiquidPhaseSoundSpeeds;

  /**
   * Retain distinct EOS speeds for phase momentum and pressure corrections. The bulk liquid uses the in-situ water cut,
   * which can change between property updates.
   *
   * @param oil frozen oil sound speed (m/s)
   * @param water frozen aqueous sound speed (m/s)
   */
  public void setLiquidPhaseSoundSpeeds(double oil, double water) {
    oilSoundSpeed = oil;
    waterSoundSpeed = water;
    hasLiquidPhaseSoundSpeeds = true;
  }

  /** @return frozen oil speed in m/s, or the supplied bulk value for a lumped section */
  public double getOilSoundSpeed() {
    return hasLiquidPhaseSoundSpeeds ? oilSoundSpeed : super.getLiquidSoundSpeed();
  }

  /** @return frozen aqueous speed in m/s, or the supplied bulk value for a lumped section */
  public double getWaterSoundSpeed() {
    return hasLiquidPhaseSoundSpeeds ? waterSoundSpeed : super.getLiquidSoundSpeed();
  }

  /** {@inheritDoc} */
  @Override
  public double getLiquidSoundSpeed() {
    return hasLiquidPhaseSoundSpeeds
        ? ThermodynamicCoupling.homogeneousSoundSpeed(waterCut, oilDensity, oilSoundSpeed, waterDensity,
            waterSoundSpeed)
        : super.getLiquidSoundSpeed();
  }

  /** {@inheritDoc} */
  @Override
  public void setLiquidSoundSpeed(double speed) {
    super.setLiquidSoundSpeed(speed);
    hasLiquidPhaseSoundSpeeds = false;
  }

  /** Oil holdup within liquid phase (oil/(oil+water)). */
  private double oilFractionInLiquid = 1.0;

  /** Water cut (water fraction of total liquid). */
  private double waterCut = 0.0;

  /**
   * No-slip water volume fraction of the liquid, q_w / (q_w + q_o).
   *
   * <p>
   * This is the transported (input) fraction set from the local flash, as distinct from {@link #waterCut}, which is the
   * in-situ holdup fraction after slip. The two are equal only when oil and water travel at the same speed.
   * </p>
   */
  private double inputWaterVolumeFraction = 0.0;

  /** Water holdup (fraction of pipe area). α_w */
  private double waterHoldup = 0.0;

  /** Oil holdup (fraction of pipe area). α_o = α_L - α_w */
  private double oilHoldup = 0.0;

  /** Water mass per unit length: α_w * ρ_w * A (kg/m). */
  private double waterMassPerLength = 0.0;

  /** Oil mass per unit length: α_o * ρ_o * A (kg/m). */
  private double oilMassPerLength = 0.0;

  /** Water momentum per unit length: α_w * ρ_w * v_w * A (kg/s). */
  private double waterMomentumPerLength = 0.0;

  /** Oil momentum per unit length: α_o * ρ_o * v_o * A (kg/s). */
  private double oilMomentumPerLength = 0.0;

  /** Water velocity (m/s). */
  private double waterVelocity = 0.0;

  /** Oil velocity (m/s). */
  private double oilVelocity = 0.0;

  /** Whether the caller explicitly supplied water velocity independently of the bulk liquid velocity. */
  private boolean waterVelocityInitialized = false;

  /** Whether the caller explicitly supplied oil velocity independently of the bulk liquid velocity. */
  private boolean oilVelocityInitialized = false;

  /** Oil density (kg/m³). */
  private double oilDensity;

  /** Gas state of the last frozen-composition property update, or null before the first update. */
  private double[] gasDensityReference;

  /** Oil state of the last frozen-composition property update, or null before the first update. */
  private double[] oilDensityReference;

  /** Water density (kg/m³). */
  private double waterDensity;

  /** Oil viscosity (Pa·s). */
  private double oilViscosity;

  /** Water viscosity (Pa·s). */
  private double waterViscosity;

  // ============ Terrain tracking fields ============

  /** Flag indicating terrain-induced slug is pending at this section. */
  private boolean terrainSlugPending = false;

  /** Flag indicating severe slugging potential at this section (riser base). */
  private boolean severeSlugPotential = false;

  /** Accumulated liquid volume in low point (m³). */
  private double accumulatedLiquidVolume = 0.0;

  /** Time since last terrain slug event (s). */
  private double timeSinceTerrainSlug = 0.0;

  // ============ Geometry calculator ============
  private transient GeometryCalculator geometryCalc;

  // ============ Oil-water flow regime detection ============

  /** Oil-water interfacial tension (N/m). Defaults to typical crude-water value. */
  private double oilWaterInterfacialTension = 0.025;

  /** Oil-water flow regime detector (shared, transient). */
  private transient OilWaterFlowRegimeDetector oilWaterDetector;

  /** Current oil-water flow regime result (null until first detection). */
  private transient OilWaterResult oilWaterResult;

  /** Liquid entrainment fraction in annular/mist flow. */
  private double entrainmentFraction = 0.0;

  /** Characteristic entrained droplet diameter (m). */
  private double entrainedDropletDiameter = 0.0;

  /**
   * Legacy storage for the local inclined-section gas-carryover number.
   *
   * <p>
   * The field name is retained for serialization compatibility.
   * </p>
   */
  private double severeSluggingNumber = Double.POSITIVE_INFINITY;

  /** Local indication that gas velocity may be insufficient to carry liquid uphill. */
  private boolean inclinedSectionLiquidFallbackPotential = false;

  /**
   * Default constructor.
   */
  public TwoFluidSection() {
  }

  /**
   * Constructor with geometry.
   *
   * @param position Position from inlet (m)
   * @param length Segment length (m)
   * @param diameter Pipe diameter (m)
   * @param inclination Pipe inclination (radians)
   */
  public TwoFluidSection(double position, double length, double diameter, double inclination) {
    super(position, length, diameter, inclination);
  }

  /**
   * Create from existing PipeSection.
   *
   * @param base Base pipe section to copy from
   * @return New TwoFluidSection with copied state
   */
  public static TwoFluidSection fromPipeSection(PipeSection base) {
    TwoFluidSection section = new TwoFluidSection(base.getPosition(), base.getLength(), base.getDiameter(),
        base.getInclination());

    // Copy state
    section.setPressure(base.getPressure());
    section.setTemperature(base.getTemperature());
    section.setGasHoldup(base.getGasHoldup());
    section.setLiquidHoldup(base.getLiquidHoldup());
    section.setGasVelocity(base.getGasVelocity());
    section.setLiquidVelocity(base.getLiquidVelocity());
    section.setGasDensity(base.getGasDensity());
    section.setLiquidDensity(base.getLiquidDensity());
    section.setGasViscosity(base.getGasViscosity());
    section.setLiquidViscosity(base.getLiquidViscosity());
    section.setGasSoundSpeed(base.getGasSoundSpeed());
    section.setLiquidSoundSpeed(base.getLiquidSoundSpeed());
    section.setSurfaceTension(base.getSurfaceTension());
    section.setFlowRegime(base.getFlowRegime());
    section.setElevation(base.getElevation());
    section.setRoughness(base.getRoughness());

    return section;
  }

  /**
   * Get an opt-in static horizontal-surface reconstruction of this cell's total liquid volume.
   *
   * <p>
   * This read-only diagnostic changes no inventory, closure geometry or solver state. It assumes one straight cell and
   * a hydrostatic horizontal surface. It is not an inference of the actual interface in a moving, annular, dispersed or
   * separate oil/water flow.
   * </p>
   *
   * @return immutable local depth and area diagnostic in SI units
   * @throws IllegalArgumentException if the cell geometry or volume cannot be reconstructed
   */
  public GeometryCalculator.HydrostaticCellGeometry getHydrostaticCellGeometry() {
    return new GeometryCalculator().calculateHydrostaticCell(getLiquidHoldup(), getDiameter(), getLength(),
        getInclination());
  }

  /**
   * Update stratified flow geometry based on current liquid holdup.
   */
  public void updateStratifiedGeometry() {
    if (geometryCalc == null) {
      geometryCalc = new GeometryCalculator();
    }

    StratifiedGeometry geom = geometryCalc.calculateFromHoldup(getLiquidHoldup(), getDiameter());

    this.stratifiedLiquidLevel = geom.liquidLevel;
    this.gasWettedPerimeter = geom.gasWettedPerimeter;
    this.liquidWettedPerimeter = geom.liquidWettedPerimeter;
    this.interfacialWidth = geom.interfacialWidth;
    this.gasHydraulicDiameter = geom.gasHydraulicDiameter;
    this.liquidHydraulicDiameter = geom.liquidHydraulicDiameter;
  }

  /**
   * Calculate conservative variables from primitive variables.
   */
  public void updateConservativeVariables() {
    double A = getArea();
    double alphaG = getGasHoldup();
    double alphaL = getLiquidHoldup();
    double rhoG = getGasDensity();
    double rhoL = getLiquidDensity();
    double vG = getGasVelocity();

    gasMassPerLength = alphaG * rhoG * A;
    gasMomentumPerLength = alphaG * rhoG * vG * A;

    // Water cut is a volume fraction, including the exact oil-only and water-only limits.
    oilHoldup = alphaL * (1.0 - waterCut);
    waterHoldup = alphaL * waterCut;
    double rhoO = Double.isFinite(oilDensity) && oilDensity > 0.0 ? oilDensity : rhoL;
    double rhoW = Double.isFinite(waterDensity) && waterDensity > 0.0 ? waterDensity : 1000.0;
    initializeNewLiquidPhaseVelocities(oilHoldup * rhoO * A, waterHoldup * rhoW * A);
    oilMassPerLength = oilHoldup * rhoO * A;
    waterMassPerLength = waterHoldup * rhoW * A;
    liquidMassPerLength = oilMassPerLength + waterMassPerLength;

    // Phase fields hold either caller-specified, bulk-propagated, or recovered velocities.
    // Rebuilding the conservative state must preserve recovered slip as well.
    oilVelocity = oilMassPerLength > 0.0 ? oilVelocity : 0.0;
    waterVelocity = waterMassPerLength > 0.0 ? waterVelocity : 0.0;
    oilMomentumPerLength = oilMassPerLength * oilVelocity;
    waterMomentumPerLength = waterMassPerLength * waterVelocity;
    liquidMomentumPerLength = oilMomentumPerLength + waterMomentumPerLength;

    // Total internal plus kinetic energy, using the independently moving liquid phases.
    // Subtract pressure times occupied area directly to avoid 0/0 for an absent phase.
    double liquidEnthalpyPerLength = phaseResolvedEnthalpies
        ? oilMassPerLength * getOilEnthalpy() + waterMassPerLength * getWaterEnthalpy()
        : liquidMassPerLength * getLiquidEnthalpy();
    energyPerLength = gasMassPerLength * (getGasEnthalpy() + 0.5 * vG * vG) + liquidEnthalpyPerLength
        + 0.5 * oilMassPerLength * oilVelocity * oilVelocity + 0.5 * waterMassPerLength * waterVelocity * waterVelocity
        - getPressure() * A * (alphaG + alphaL);
  }

  /**
   * Extract primitive variables from conservative variables.
   *
   * <p>
   * This is the inverse operation of updateConservativeVariables. Requires equation of state evaluation for complete
   * solution. Conservative positivity limiting is applied before converting to primitive variables.
   * </p>
   *
   * <p>
   * Legacy velocity guards are retained while the transient pressure and momentum solver is qualified for phase
   * disappearance. They limit recovered gas velocity to 100 m/s and liquid velocities to 50 m/s without modifying
   * conservative momentum. Consequently primitive/conservative velocity consistency is only guaranteed within these
   * bounds. Removing these guards requires a stable, conservative treatment of trace-phase momentum.
   * </p>
   */
  public void extractPrimitiveVariables() {
    double A = getArea();

    double[] conservativeState = getStateVector();
    ConservativeStateLimiter.enforceThreePhaseMassPositivity(conservativeState, null);
    setStateVector(conservativeState);
    liquidMassPerLength = oilMassPerLength + waterMassPerLength;
    liquidMomentumPerLength = oilMomentumPerLength + waterMomentumPerLength;

    if (!Double.isFinite(energyPerLength)) {
      energyPerLength = 0;
    }

    // Extract holdups from mass per length
    double rhoG = getGasDensity();
    if (!Double.isFinite(rhoG) || rhoG <= 0.0) {
      rhoG = 1.0;
    }

    // Valid phase densities must not change between initialization and recovery.
    double rhoL = getLiquidDensity();
    double rhoO = Double.isFinite(oilDensity) && oilDensity > 0.0 ? oilDensity
        : (Double.isFinite(rhoL) && rhoL > 0.0 ? rhoL : 700.0);
    double rhoW = Double.isFinite(waterDensity) && waterDensity > 0.0 ? waterDensity : 1000.0;

    double alphaG = 0;
    double alphaO = 0;
    double alphaW = 0;

    // Calculate holdups from conservative variables using consistent densities
    if (A > 0 && rhoG > 0) {
      alphaG = gasMassPerLength / (rhoG * A);
    }
    if (A > 0) {
      alphaO = oilMassPerLength / (rhoO * A);
      alphaW = waterMassPerLength / (rhoW * A);
    }

    // Clamp holdups to valid range
    alphaG = Math.max(0, Math.min(1, alphaG));
    alphaO = Math.max(0, Math.min(1, alphaO));
    alphaW = Math.max(0, Math.min(1, alphaW));

    // Total liquid holdup is sum of oil and water holdups
    double alphaL = alphaO + alphaW;

    // Calculate water cut from mass values BEFORE normalization to preserve ratio
    double calculatedWaterCut = waterCut; // Keep existing as default
    if (alphaL > 0.0) {
      calculatedWaterCut = alphaW / alphaL;
    }
    // Preserve exact oil-only and water-only conservative states.
    calculatedWaterCut = Math.max(0.0, Math.min(1.0, calculatedWaterCut));

    // Normalize holdups to sum to 1
    double total = alphaG + alphaL;
    if (total > 0.0) {
      double scale = 1.0 / total;
      alphaG *= scale;
      alphaL *= scale;
      // Redistribute liquid holdup between oil and water using preserved water cut
      alphaW = alphaL * calculatedWaterCut;
      alphaO = alphaL * (1.0 - calculatedWaterCut);
    } else {
      // Default to previous values
      alphaG = getGasHoldup();
      alphaL = getLiquidHoldup();
      if (Double.isNaN(alphaG) || Double.isNaN(alphaL) || alphaG < 0 || alphaL < 0) {
        alphaG = 0.5;
        alphaL = 0.5;
      }
      // Split liquid according to preserved water cut
      alphaW = alphaL * calculatedWaterCut;
      alphaO = alphaL * (1.0 - calculatedWaterCut);
    }

    // Final validation - ensure no NaN
    if (Double.isNaN(alphaG))
      alphaG = 0.5;
    if (Double.isNaN(alphaL))
      alphaL = 0.5;
    if (Double.isNaN(alphaO))
      alphaO = alphaL * (1.0 - calculatedWaterCut);
    if (Double.isNaN(alphaW))
      alphaW = alphaL * calculatedWaterCut;

    setGasHoldup(alphaG);
    setLiquidHoldup(alphaL);
    oilHoldup = alphaO;
    waterHoldup = alphaW;

    // Update water cut for consistency - use the preserved value
    waterCut = calculatedWaterCut;
    oilFractionInLiquid = 1.0 - waterCut;

    // Preserve established guards: unbounded recovery exposes unstable trace-phase
    // momentum and collapses the current explicit/implicit solver's CFL timestep.
    if (gasMassPerLength > LEGACY_TRACE_MASS_PER_LENGTH) {
      setGasVelocity(boundedVelocity(gasMomentumPerLength, gasMassPerLength, LEGACY_MAXIMUM_GAS_VELOCITY));
    } else if (gasMassPerLength == 0.0) {
      setGasVelocity(0.0);
    }
    if (liquidMassPerLength > LEGACY_TRACE_MASS_PER_LENGTH) {
      super.setLiquidVelocity(
          boundedVelocity(liquidMomentumPerLength, liquidMassPerLength, LEGACY_MAXIMUM_LIQUID_VELOCITY));
    } else if (liquidMassPerLength == 0.0) {
      super.setLiquidVelocity(0.0);
    }
    updateWaterOilHoldups();

    // Update derived quantities
    updateDerivedQuantities();
  }

  /**
   * Get state vector for numerical integration (7-equation model with water-oil slip).
   *
   * @return Conservative state [gasMass, oilMass, waterMass, gasMom, oilMom, waterMom, energy]
   */
  public double[] getStateVector() {
    return new double[] {gasMassPerLength, oilMassPerLength, waterMassPerLength, gasMomentumPerLength,
        oilMomentumPerLength, waterMomentumPerLength, energyPerLength};
  }

  /**
   * Install an admissible conservative endpoint without repairing mass, momentum, energy, holdup or velocity.
   *
   * <p>
   * Phase densities and pressure must already represent the candidate endpoint. The occupied area is checked against
   * the pipe area, but is never normalized. Every positive inventory, however small, recovers its own velocity as
   * momentum divided by mass; exactly absent phases require exactly zero momentum. Unlike
   * {@link #extractPrimitiveVariables()}, this path has no legacy velocity caps or phase-density fallbacks. For an
   * exactly absent liquid, the unused bulk-liquid density is the supplied oil density. Bulk liquid velocity remains
   * mass-weighted; superficial liquid velocity instead sums the independent oil and water volume fluxes. It is not a
   * phase-appearance model. Validation completes before any section field is changed. Only conserved and algebraic
   * primitive fields are recovered: regime, friction, oil-water correlations and thermodynamic/thermal properties must
   * be refreshed separately before reporting endpoint closure diagnostics.
   * </p>
   *
   * @param state exactly seven conservative variables in the order returned by {@link #getStateVector()}
   * @param relativeVolumeTolerance finite positive tolerance for occupied area divided by cell area minus one
   * @throws IllegalArgumentException if state, properties or occupied volume are inadmissible
   */
  public void setConservativeEndpoint(double[] state, double relativeVolumeTolerance) {
    if (state == null || state.length != 7 || !(relativeVolumeTolerance > 0.0)
        || !Double.isFinite(relativeVolumeTolerance)) {
      throw new IllegalArgumentException("An endpoint requires seven variables and a positive finite volume tolerance");
    }
    double area = getArea();
    if (!(area > 0.0) || !Double.isFinite(area) || !(getPressure() > 0.0) || !Double.isFinite(getPressure())) {
      throw new IllegalArgumentException("Endpoint area and pressure must be positive and finite");
    }
    double[] densities = {getGasDensity(), getOilDensity(), getWaterDensity()};
    double[] holdups = new double[3];
    double[] velocities = new double[3];
    double occupiedFraction = 0.0;
    for (double value : state) {
      if (!Double.isFinite(value)) {
        throw new IllegalArgumentException("Endpoint conservative values must be finite");
      }
    }
    for (int phase = 0; phase < 3; phase++) {
      if (state[phase] < 0.0 || !(densities[phase] > 0.0) || !Double.isFinite(densities[phase])) {
        throw new IllegalArgumentException("Endpoint mass must be nonnegative and phase density positive and finite");
      }
      if (state[phase] == 0.0 && state[phase + 3] != 0.0) {
        throw new IllegalArgumentException("An absent endpoint phase cannot carry momentum");
      }
      velocities[phase] = state[phase] == 0.0 ? 0.0 : state[phase + 3] / state[phase];
      holdups[phase] = (state[phase] / densities[phase]) / area;
      if (!Double.isFinite(velocities[phase]) || !Double.isFinite(holdups[phase])
          || state[phase] > 0.0 && !(holdups[phase] > 0.0)) {
        throw new IllegalArgumentException("Endpoint primitive values must be finite: phase " + phase + " mass="
            + state[phase] + " kg/m, momentum=" + state[phase + 3] + " kg/s, density=" + densities[phase]
            + " kg/m3, velocity=" + velocities[phase] + " m/s, holdup=" + holdups[phase]);
      }
      occupiedFraction += holdups[phase];
    }
    double liquidMass = state[1] + state[2];
    double liquidMomentum = state[4] + state[5];
    double liquidVelocity = liquidMass == 0.0 ? 0.0 : liquidMomentum / liquidMass;
    double liquidHoldup = holdups[1] + holdups[2];
    double liquidDensity = liquidHoldup > 0.0 ? liquidMass / (liquidHoldup * area) : densities[1];
    if (!Double.isFinite(occupiedFraction) || Math.abs(occupiedFraction - 1.0) > relativeVolumeTolerance
        || !Double.isFinite(liquidMass) || !Double.isFinite(liquidMomentum) || !Double.isFinite(liquidVelocity)
        || !(liquidDensity > 0.0) || !Double.isFinite(liquidDensity)) {
      throw new IllegalArgumentException("Endpoint occupied volume or bulk liquid state is inadmissible");
    }

    setStateVector(state);
    setGasHoldup(holdups[0]);
    super.setLiquidHoldup(liquidHoldup);
    oilHoldup = holdups[1];
    waterHoldup = holdups[2];
    waterCut = oilHoldup + waterHoldup > 0.0 ? waterHoldup / (oilHoldup + waterHoldup) : 0.0;
    oilFractionInLiquid = 1.0 - waterCut;
    setGasVelocity(velocities[0]);
    setRecoveredLiquidVelocities(liquidVelocity, velocities[1], velocities[2]);
    setLiquidDensity(liquidDensity);
    updateDerivedQuantitiesWithoutNormalization(holdups[0] * velocities[0],
        holdups[1] * velocities[1] + holdups[2] * velocities[2]);
  }

  /**
   * Set state from vector (7-equation model with water-oil slip).
   *
   * <p>
   * The five-variable legacy state supplies combined liquid mass and momentum. It is expanded using the configured
   * liquid water volume fraction and phase densities, with a common liquid velocity. The six-variable legacy state
   * supplies both liquid masses and is expanded using their mass fractions. Every conversion replaces all phase masses
   * and momenta, including exact-zero and positive trace inventories.
   * </p>
   *
   * @param state Conservative state [gasMass, oilMass, waterMass, gasMom, oilMom, waterMom, energy]
   */
  public void setStateVector(double[] state) {
    if (state.length >= 7) {
      // Full 7-equation model with water-oil slip
      gasMassPerLength = state[0];
      oilMassPerLength = state[1];
      waterMassPerLength = state[2];
      liquidMassPerLength = oilMassPerLength + waterMassPerLength;
      gasMomentumPerLength = state[3];
      oilMomentumPerLength = state[4];
      waterMomentumPerLength = state[5];
      // Combined liquid momentum for compatibility
      liquidMomentumPerLength = oilMomentumPerLength + waterMomentumPerLength;
      energyPerLength = state[6];
    } else if (state.length >= 6) {
      // Legacy 6-equation model (combined liquid momentum)
      gasMassPerLength = state[0];
      oilMassPerLength = state[1];
      waterMassPerLength = state[2];
      liquidMassPerLength = oilMassPerLength + waterMassPerLength;
      gasMomentumPerLength = state[3];
      liquidMomentumPerLength = state[4];
      // Split momentum proportionally to mass
      splitLegacyLiquidMomentum();
      energyPerLength = state[5];
    } else if (state.length >= 5) {
      // Legacy 5-variable state (no water separation)
      gasMassPerLength = state[0];
      liquidMassPerLength = state[1];
      gasMomentumPerLength = state[2];
      liquidMomentumPerLength = state[3];
      energyPerLength = state[4];
      double fractionWater = Math.max(0.0, Math.min(1.0, waterCut));
      double rhoL = getLiquidDensity();
      double rhoO = Double.isFinite(oilDensity) && oilDensity > 0.0 ? oilDensity
          : (Double.isFinite(rhoL) && rhoL > 0.0 ? rhoL : 700.0);
      double rhoW = Double.isFinite(waterDensity) && waterDensity > 0.0 ? waterDensity : 1000.0;
      double mixtureDensity = (1.0 - fractionWater) * rhoO + fractionWater * rhoW;
      double oilMassFraction = (1.0 - fractionWater) * rhoO / mixtureDensity;
      oilMassPerLength = liquidMassPerLength * oilMassFraction;
      waterMassPerLength = liquidMassPerLength - oilMassPerLength;
      splitLegacyLiquidMomentum();
    }
  }

  /** Expand combined legacy liquid momentum without retaining stale or dropping trace-phase values. */
  private void splitLegacyLiquidMomentum() {
    double totalLiquidMass = oilMassPerLength + waterMassPerLength;
    if (totalLiquidMass > 0.0) {
      oilMomentumPerLength = liquidMomentumPerLength * (oilMassPerLength / totalLiquidMass);
      waterMomentumPerLength = liquidMomentumPerLength - oilMomentumPerLength;
    } else {
      oilMomentumPerLength = 0.0;
      waterMomentumPerLength = 0.0;
    }
  }

  /**
   * Recover independent water and oil velocities with the legacy magnitude limits described in
   * {@link #extractPrimitiveVariables()}. Positive trace inventories below 1e-12 kg/m retain their previous velocity;
   * exact-zero phases have zero velocity. This does not modify transported mass or momentum.
   */
  public void updateWaterOilHoldups() {
    if (oilMassPerLength > LEGACY_TRACE_MASS_PER_LENGTH) {
      oilVelocity = boundedVelocity(oilMomentumPerLength, oilMassPerLength, LEGACY_MAXIMUM_LIQUID_VELOCITY);
    } else if (oilMassPerLength == 0.0) {
      oilVelocity = 0.0;
    }
    if (waterMassPerLength > LEGACY_TRACE_MASS_PER_LENGTH) {
      waterVelocity = boundedVelocity(waterMomentumPerLength, waterMassPerLength, LEGACY_MAXIMUM_LIQUID_VELOCITY);
    } else if (waterMassPerLength == 0.0) {
      waterVelocity = 0.0;
    }
  }

  /**
   * Recover a phase velocity from its transported momentum with a legacy magnitude limit.
   *
   * @param momentumPerLength phase momentum per length in kg/s
   * @param massPerLength positive phase mass per length in kg/m
   * @param maximumMagnitude velocity magnitude limit in m/s
   * @return momentum divided by mass, limited to the given magnitude, in m/s
   */
  public static double boundedVelocity(double momentumPerLength, double massPerLength, double maximumMagnitude) {
    return Math.max(-maximumMagnitude, Math.min(maximumMagnitude, momentumPerLength / massPerLength));
  }

  /**
   * Update conservative variables for water and oil separately.
   */
  public void updateWaterOilConservativeVariables() {
    double A = getArea();

    // Calculate water and oil mass per length from holdups
    waterMassPerLength = waterHoldup * waterDensity * A;
    oilMassPerLength = oilHoldup * oilDensity * A;

    // Calculate water and oil momentum per length from velocities
    waterMomentumPerLength = waterMassPerLength * waterVelocity;
    oilMomentumPerLength = oilMassPerLength * oilVelocity;

    // Combined liquid values
    liquidMassPerLength = waterMassPerLength + oilMassPerLength;
    liquidMomentumPerLength = waterMomentumPerLength + oilMomentumPerLength;
  }

  /**
   * Velocity that sets oil-water turbulent mixing for the oil-water regime detector and the steady oil-water slip
   * split.
   *
   * <p>
   * In stratified and intermittent gas-liquid flow the oil-water layers are sheared mainly by the liquid's own motion:
   * the film between slugs can stay segregated, so the bulk liquid velocity is the mixing scale (Trallero, Brauner). In
   * annular, churn, bubbly and mist flow the gas drives the liquid turbulence: an annular film is thin and sheared by
   * the gas core, churn liquid is chaotic, and bubbly or mist liquid is a turbulent continuum or droplets. None of
   * these forms a line-scale oil-water interface, so these regimes use the larger of the bulk liquid velocity and the
   * magnitude of the total volumetric flux {@code j = alpha_g u_g + alpha_l u_l}. Using the liquid velocity alone there
   * lets a small rate reduction reclassify a gas-agitated riser as stratified oil-water, collapse the oil-water
   * interfacial area and drive a self-sustaining water counterflow (equinor/neqsim#5046).
   * </p>
   *
   * @return nonnegative mixing velocity in m/s
   */
  public double calcOilWaterMixingVelocity() {
    double liquidVelocity = Math.abs(getLiquidVelocity());
    if (!isGasAgitatedLiquid(getFlowRegime())) {
      return liquidVelocity;
    }
    double volumetricFlux = getGasHoldup() * getGasVelocity() + getLiquidHoldup() * getLiquidVelocity();
    if (!Double.isFinite(volumetricFlux)) {
      return liquidVelocity;
    }
    return Math.max(liquidVelocity, Math.abs(volumetricFlux));
  }

  /**
   * Whether a gas-liquid regime mixes oil and water at the gas-liquid mixture scale.
   *
   * @param regime gas-liquid flow regime, may be null
   * @return true for annular, churn, bubble, dispersed-bubble and mist flow
   */
  static boolean isGasAgitatedLiquid(FlowRegime regime) {
    return regime == FlowRegime.ANNULAR || regime == FlowRegime.CHURN || regime == FlowRegime.BUBBLE
        || regime == FlowRegime.DISPERSED_BUBBLE || regime == FlowRegime.MIST;
  }

  /**
   * Calculate effective liquid properties for three-phase flow.
   *
   * <p>
   * Uses the OilWaterFlowRegimeDetector to determine the oil-water configuration (stratified, dispersed O/W, dispersed
   * W/O, dual dispersion) and calculates effective viscosity accordingly. Falls back to volume-weighted averages if
   * detector cannot be used.
   * </p>
   */
  public void updateThreePhaseProperties() {
    if (waterCut > 0 && waterCut < 1 && waterDensity > 0 && oilDensity > 0) {
      // Volume-weighted density (always valid regardless of regime)
      double rhoL = oilFractionInLiquid * oilDensity + waterCut * waterDensity;
      setLiquidDensity(rhoL);

      // Use flow regime detector for physics-based viscosity and continuous phase
      if (oilViscosity > 0 && waterViscosity > 0) {
        double muL;
        double vMix = calcOilWaterMixingVelocity();

        if (oilWaterDetector == null) {
          oilWaterDetector = new OilWaterFlowRegimeDetector();
        }

        oilWaterResult = oilWaterDetector.detect(waterCut, vMix, oilDensity, waterDensity, oilViscosity, waterViscosity,
            oilWaterInterfacialTension, getDiameter(), getInclination());

        muL = oilWaterResult.effectiveViscosity;
        setLiquidViscosity(muL);
      }
    } else if (waterCut >= 1.0 && waterDensity > 0 && waterViscosity > 0) {
      // Pure water
      setLiquidDensity(waterDensity);
      setLiquidViscosity(waterViscosity);
      oilWaterResult = null;
    } else if (waterCut <= 0 && oilDensity > 0 && oilViscosity > 0) {
      // Pure oil
      setLiquidDensity(oilDensity);
      setLiquidViscosity(oilViscosity);
      oilWaterResult = null;
    }
  }

  /**
   * Calculate gravity force per unit length for each phase.
   *
   * @return [gasGravityForce, liquidGravityForce] in N/m
   */
  public double[] calcGravityForces() {
    double g = 9.81;
    double sinTheta = Math.sin(getInclination());
    double A = getArea();

    double Fg = -getGasHoldup() * getGasDensity() * g * A * sinTheta;
    double Fl = -getLiquidHoldup() * getLiquidDensity() * g * A * sinTheta;

    return new double[] {Fg, Fl};
  }

  // ============ Getters and Setters ============

  public double getGasWettedPerimeter() {
    return gasWettedPerimeter;
  }

  public void setGasWettedPerimeter(double gasWettedPerimeter) {
    this.gasWettedPerimeter = gasWettedPerimeter;
  }

  public double getLiquidWettedPerimeter() {
    return liquidWettedPerimeter;
  }

  public void setLiquidWettedPerimeter(double liquidWettedPerimeter) {
    this.liquidWettedPerimeter = liquidWettedPerimeter;
  }

  public double getInterfacialWidth() {
    return interfacialWidth;
  }

  public void setInterfacialWidth(double interfacialWidth) {
    this.interfacialWidth = interfacialWidth;
  }

  public double getStratifiedLiquidLevel() {
    return stratifiedLiquidLevel;
  }

  public void setStratifiedLiquidLevel(double stratifiedLiquidLevel) {
    this.stratifiedLiquidLevel = stratifiedLiquidLevel;
  }

  public double getGasHydraulicDiameter() {
    return gasHydraulicDiameter;
  }

  public void setGasHydraulicDiameter(double gasHydraulicDiameter) {
    this.gasHydraulicDiameter = gasHydraulicDiameter;
  }

  public double getLiquidHydraulicDiameter() {
    return liquidHydraulicDiameter;
  }

  public void setLiquidHydraulicDiameter(double liquidHydraulicDiameter) {
    this.liquidHydraulicDiameter = liquidHydraulicDiameter;
  }

  public double getGasWallShear() {
    return gasWallShear;
  }

  public void setGasWallShear(double gasWallShear) {
    this.gasWallShear = gasWallShear;
  }

  public double getLiquidWallShear() {
    return liquidWallShear;
  }

  public void setLiquidWallShear(double liquidWallShear) {
    this.liquidWallShear = liquidWallShear;
  }

  public double getInterfacialShear() {
    return interfacialShear;
  }

  public void setInterfacialShear(double interfacialShear) {
    this.interfacialShear = interfacialShear;
  }

  /**
   * Calculate the oil-water interfacial shear stress.
   *
   * <p>
   * Models the shear between oil and water phases when they flow at different velocities. The friction factor depends
   * on the oil-water flow regime detected by the {@link OilWaterFlowRegimeDetector}:
   * </p>
   * <ul>
   * <li>Stratified: higher friction due to wavy interface (f_ow = 0.02)</li>
   * <li>Dispersed: lower friction, dominated by emulsion viscosity (f_ow = 0.005)</li>
   * <li>Dual dispersion / transition: intermediate friction (f_ow = 0.015)</li>
   * </ul>
   *
   * @return Oil-water interfacial shear stress (Pa), positive when oil flows faster than water
   */
  public double calcOilWaterInterfacialShear() {
    // Conservative phase presence owns the endpoint; do not use a finite holdup cutoff.
    if (waterHoldup <= 0.0 || oilHoldup <= 0.0) {
      return 0.0;
    }

    // Relative velocity between oil and water
    double deltaV = oilVelocity - waterVelocity;

    // Regime-dependent friction factor
    double f_ow;
    if (oilWaterResult != null) {
      switch (oilWaterResult.regime) {
      case STRATIFIED:
      case STRATIFIED_WITH_MIXING:
        f_ow = 0.02;
        break;
      case DISPERSED_OIL_IN_WATER:
      case DISPERSED_WATER_IN_OIL:
        f_ow = 0.005;
        break;
      case DUAL_DISPERSION:
        f_ow = 0.015;
        break;
      default:
        f_ow = 0.01;
        break;
      }
    } else {
      // Fallback when no regime detection available
      f_ow = 0.01;
      if (waterHoldup > 0.1 && oilHoldup > 0.1) {
        f_ow = 0.02;
      }
    }

    // Average density at interface
    double rhoAvg = 0.5 * (oilDensity + waterDensity);

    // Withdraw the two-liquid closure continuously as either liquid phase disappears.
    double liquidHoldup = oilHoldup + waterHoldup;
    double phaseAvailability = 4.0 * oilHoldup * waterHoldup / (liquidHoldup * liquidHoldup);

    // Interfacial shear stress (Pa)
    double tau_ow = phaseAvailability * f_ow * rhoAvg * Math.abs(deltaV) * deltaV / 2.0;

    return tau_ow;
  }

  /**
   * Calculate oil-water interfacial area per unit pipe length.
   *
   * <p>
   * Stratified phases share a line-scale interface. A dispersed phase instead exposes the surface of its droplets. For
   * spherical droplets, interfacial area per mixture volume is {@code 6 alpha_d / d}; multiplying by pipe area gives
   * area per pipe length. The existing Hinze maximum-stable-droplet result supplies {@code d} and the detected
   * continuous phase selects the dispersed holdup.
   * </p>
   *
   * @return oil-water interfacial area per pipe length in m2/m
   */
  public double calcOilWaterInterfacialAreaPerLength() {
    double liquidHoldup = oilHoldup + waterHoldup;
    if (oilHoldup <= 0.0 || waterHoldup <= 0.0 || liquidHoldup <= 0.0) {
      return 0.0;
    }
    if (oilWaterResult != null) {
      switch (oilWaterResult.regime) {
      case DISPERSED_OIL_IN_WATER:
      case DISPERSED_WATER_IN_OIL:
      case DUAL_DISPERSION:
        double dropletDiameter = oilWaterResult.maxDropletDiameter;
        if (Double.isFinite(dropletDiameter) && dropletDiameter > 0.0) {
          double dispersedHoldup = oilWaterResult.regime == OilWaterFlowRegime.DUAL_DISPERSION
              ? Math.min(oilHoldup, waterHoldup)
              : oilWaterResult.oilContinuous ? waterHoldup : oilHoldup;
          return 6.0 * getArea() * dispersedHoldup / Math.min(dropletDiameter, getDiameter());
        }
        break;
      default:
        break;
      }
    }
    return getDiameter() * 0.5 * liquidHoldup;
  }

  public double getGasMassSource() {
    return gasMassSource;
  }

  public void setGasMassSource(double gasMassSource) {
    this.gasMassSource = gasMassSource;
  }

  public double getLiquidMassSource() {
    return liquidMassSource;
  }

  public void setLiquidMassSource(double liquidMassSource) {
    this.liquidMassSource = liquidMassSource;
  }

  public double getGasMomentumSource() {
    return gasMomentumSource;
  }

  public void setGasMomentumSource(double gasMomentumSource) {
    this.gasMomentumSource = gasMomentumSource;
  }

  public double getLiquidMomentumSource() {
    return liquidMomentumSource;
  }

  public void setLiquidMomentumSource(double liquidMomentumSource) {
    this.liquidMomentumSource = liquidMomentumSource;
  }

  public double getEnergySource() {
    return energySource;
  }

  public void setEnergySource(double energySource) {
    this.energySource = energySource;
  }

  public double getGasMassPerLength() {
    return gasMassPerLength;
  }

  public void setGasMassPerLength(double gasMassPerLength) {
    this.gasMassPerLength = gasMassPerLength;
  }

  public double getLiquidMassPerLength() {
    return liquidMassPerLength;
  }

  public void setLiquidMassPerLength(double liquidMassPerLength) {
    this.liquidMassPerLength = liquidMassPerLength;
  }

  public double getGasMomentumPerLength() {
    return gasMomentumPerLength;
  }

  public void setGasMomentumPerLength(double gasMomentumPerLength) {
    this.gasMomentumPerLength = gasMomentumPerLength;
  }

  public double getLiquidMomentumPerLength() {
    return liquidMomentumPerLength;
  }

  public void setLiquidMomentumPerLength(double liquidMomentumPerLength) {
    this.liquidMomentumPerLength = liquidMomentumPerLength;
  }

  public double getEnergyPerLength() {
    return energyPerLength;
  }

  public void setEnergyPerLength(double energyPerLength) {
    this.energyPerLength = energyPerLength;
  }

  public double getOilFractionInLiquid() {
    return oilFractionInLiquid;
  }

  public void setOilFractionInLiquid(double oilFractionInLiquid) {
    this.oilFractionInLiquid = oilFractionInLiquid;
  }

  public double getWaterCut() {
    return waterCut;
  }

  public void setWaterCut(double waterCut) {
    this.waterCut = waterCut;
    this.oilFractionInLiquid = 1.0 - waterCut;
  }

  /**
   * Get the transported (no-slip) water volume fraction of the liquid.
   *
   * @return q_w / (q_w + q_o), in [0, 1]
   */
  public double getInputWaterVolumeFraction() {
    return inputWaterVolumeFraction;
  }

  /**
   * Get the gas state stored by the last frozen-composition property update.
   *
   * @return density in kg/m3, pressure in Pa, temperature in K, isothermal compressibility in 1/Pa and thermal
   * expansivity in 1/K, or null when no update has stored a state
   */
  public double[] getGasDensityReference() {
    return gasDensityReference == null ? null : gasDensityReference.clone();
  }

  /**
   * Store the gas state of a frozen-composition property update.
   *
   * @param reference density in kg/m3, pressure in Pa, temperature in K, isothermal compressibility in 1/Pa and thermal
   * expansivity in 1/K; null clears the stored state
   */
  public void setGasDensityReference(double[] reference) {
    this.gasDensityReference = reference == null ? null : reference.clone();
  }

  /**
   * Get the oil state stored by the last frozen-composition property update.
   *
   * @return density in kg/m3, pressure in Pa, temperature in K, isothermal compressibility in 1/Pa and thermal
   * expansivity in 1/K, or null when no update has stored a state
   */
  public double[] getOilDensityReference() {
    return oilDensityReference == null ? null : oilDensityReference.clone();
  }

  /**
   * Store the oil state of a frozen-composition property update.
   *
   * @param reference density in kg/m3, pressure in Pa, temperature in K, isothermal compressibility in 1/Pa and thermal
   * expansivity in 1/K; null clears the stored state
   */
  public void setOilDensityReference(double[] reference) {
    this.oilDensityReference = reference == null ? null : reference.clone();
  }

  /**
   * Set the transported (no-slip) water volume fraction of the liquid.
   *
   * @param inputWaterVolumeFraction q_w / (q_w + q_o), clamped to [0, 1]
   */
  public void setInputWaterVolumeFraction(double inputWaterVolumeFraction) {
    this.inputWaterVolumeFraction = Math.max(0.0, Math.min(1.0, inputWaterVolumeFraction));
  }

  public double getOilDensity() {
    return oilDensity;
  }

  public void setOilDensity(double oilDensity) {
    this.oilDensity = oilDensity;
  }

  public double getWaterDensity() {
    return waterDensity;
  }

  public void setWaterDensity(double waterDensity) {
    this.waterDensity = waterDensity;
  }

  public double getOilViscosity() {
    return oilViscosity;
  }

  public void setOilViscosity(double oilViscosity) {
    this.oilViscosity = oilViscosity;
  }

  public double getWaterViscosity() {
    return waterViscosity;
  }

  public void setWaterViscosity(double waterViscosity) {
    this.waterViscosity = waterViscosity;
  }

  public double getWaterHoldup() {
    return waterHoldup;
  }

  public void setWaterHoldup(double waterHoldup) {
    this.waterHoldup = waterHoldup;
  }

  public double getOilHoldup() {
    return oilHoldup;
  }

  public void setOilHoldup(double oilHoldup) {
    this.oilHoldup = oilHoldup;
  }

  /**
   * Override getLiquidHoldup to return the total liquid holdup (oil + water).
   *
   * <p>
   * In TwoFluidSection, the oil and water holdups are tracked separately. This override ensures that getLiquidHoldup()
   * returns their sum for consistent behavior with LiquidAccumulationTracker and other components that depend on total
   * liquid holdup.
   * </p>
   *
   * @return Total liquid holdup (oil + water)
   */
  @Override
  public double getLiquidHoldup() {
    // Return sum of oil and water if they're being used
    double totalLiq = oilHoldup + waterHoldup;
    if (totalLiq > 0.0) {
      return totalLiq;
    }
    // Fall back to parent's value
    return super.getLiquidHoldup();
  }

  /**
   * Override setLiquidHoldup to also update oil and water holdups proportionally.
   *
   * <p>
   * When the liquid holdup is changed (e.g., by LiquidAccumulationTracker), the oil and water holdups must be updated
   * to maintain their relative proportions within the liquid phase.
   * </p>
   *
   * @param liquidHoldup the new total liquid holdup
   */
  @Override
  public void setLiquidHoldup(double liquidHoldup) {
    double oldLiquidHoldup = getLiquidHoldup();
    super.setLiquidHoldup(liquidHoldup);

    // Update oil and water holdups proportionally
    if (oldLiquidHoldup > 0.0 && liquidHoldup > 0.0) {
      double scaleFactor = liquidHoldup / oldLiquidHoldup;
      oilHoldup = oilHoldup * scaleFactor;
      waterHoldup = waterHoldup * scaleFactor;

      // Ensure they don't exceed the new liquid holdup
      double totalLiqHoldup = oilHoldup + waterHoldup;
      if (totalLiqHoldup > liquidHoldup) {
        double norm = liquidHoldup / totalLiqHoldup;
        oilHoldup *= norm;
        waterHoldup *= norm;
      }
    } else if (liquidHoldup > 0.0) {
      // Old holdup was exactly zero - use water cut to distribute
      oilHoldup = liquidHoldup * (1.0 - waterCut);
      waterHoldup = liquidHoldup * waterCut;
    } else {
      // New holdup is exactly zero
      oilHoldup = 0;
      waterHoldup = 0;
    }
  }

  public double getWaterMassPerLength() {
    return waterMassPerLength;
  }

  public void setWaterMassPerLength(double waterMassPerLength) {
    this.waterMassPerLength = waterMassPerLength;
  }

  public double getOilMassPerLength() {
    return oilMassPerLength;
  }

  public void setOilMassPerLength(double oilMassPerLength) {
    this.oilMassPerLength = oilMassPerLength;
  }

  public double getWaterMomentumPerLength() {
    return waterMomentumPerLength;
  }

  public void setWaterMomentumPerLength(double waterMomentumPerLength) {
    this.waterMomentumPerLength = waterMomentumPerLength;
  }

  public double getOilMomentumPerLength() {
    return oilMomentumPerLength;
  }

  public void setOilMomentumPerLength(double oilMomentumPerLength) {
    this.oilMomentumPerLength = oilMomentumPerLength;
  }

  public double getWaterVelocity() {
    return waterVelocity;
  }

  /**
   * Set bulk liquid velocity and propagate it to phases whose velocities the caller has not explicitly specified.
   * Internal momentum recovery does not claim explicit ownership of a phase velocity.
   *
   * @param liquidVelocity bulk liquid velocity in m/s
   */
  @Override
  public void setLiquidVelocity(double liquidVelocity) {
    super.setLiquidVelocity(liquidVelocity);
    if (!oilVelocityInitialized) {
      oilVelocity = liquidVelocity;
    }
    if (!waterVelocityInitialized) {
      waterVelocity = liquidVelocity;
    }
  }

  /**
   * Store recovered liquid velocities without treating them as explicit caller settings or collapsing phase slip.
   *
   * @param liquidVelocity recovered bulk liquid velocity in m/s
   * @param oilVelocity recovered oil velocity in m/s
   * @param waterVelocity recovered water velocity in m/s
   */
  protected void setRecoveredLiquidVelocities(double liquidVelocity, double oilVelocity, double waterVelocity) {
    super.setLiquidVelocity(liquidVelocity);
    this.oilVelocity = oilVelocity;
    this.waterVelocity = waterVelocity;
  }

  /**
   * Initialize newly present phases during a caller's primitive-state rebuild. Conservative transport and momentum
   * recovery bypass this fallback and retain their donor momentum.
   *
   * @param newOilMass new oil mass per length in kg/m
   * @param newWaterMass new water mass per length in kg/m
   */
  protected void initializeNewLiquidPhaseVelocities(double newOilMass, double newWaterMass) {
    if (!oilVelocityInitialized && oilMassPerLength == 0.0 && newOilMass > 0.0) {
      oilVelocity = getLiquidVelocity();
    }
    if (!waterVelocityInitialized && waterMassPerLength == 0.0 && newWaterMass > 0.0) {
      waterVelocity = getLiquidVelocity();
    }
  }

  public void setWaterVelocity(double waterVelocity) {
    this.waterVelocity = waterVelocity;
    this.waterVelocityInitialized = true;
  }

  public double getOilVelocity() {
    return oilVelocity;
  }

  public void setOilVelocity(double oilVelocity) {
    this.oilVelocity = oilVelocity;
    this.oilVelocityInitialized = true;
  }

  // ============ Terrain tracking getters/setters ============

  /**
   * Check if a terrain-induced slug is pending at this section.
   *
   * @return true if terrain slug is pending
   */
  public boolean isTerrainSlugPending() {
    return terrainSlugPending;
  }

  /**
   * Set terrain-induced slug pending flag.
   *
   * @param pending true if terrain slug is pending
   */
  public void setTerrainSlugPending(boolean pending) {
    this.terrainSlugPending = pending;
  }

  /**
   * Check whether the explicit flowline-riser system diagnostic predicts severe slugging at this section. The flag is
   * not set by local closure relations.
   *
   * @return true if the system-level diagnostic predicts severe slugging
   */
  public boolean isSevereSlugPotential() {
    return severeSlugPotential;
  }

  /**
   * Set severe slugging potential flag.
   *
   * @param potential true if severe slugging potential exists
   */
  public void setSevereSlugPotential(boolean potential) {
    this.severeSlugPotential = potential;
  }

  /**
   * Get accumulated liquid volume at this section (for low points).
   *
   * @return Accumulated liquid volume (m³)
   */
  @Override
  public double getAccumulatedLiquidVolume() {
    return accumulatedLiquidVolume;
  }

  /**
   * Set accumulated liquid volume.
   *
   * @param volume Accumulated liquid volume (m³)
   */
  @Override
  public void setAccumulatedLiquidVolume(double volume) {
    this.accumulatedLiquidVolume = Math.max(0, volume);
  }

  /**
   * Get time since last terrain slug event at this section.
   *
   * @return Time since last terrain slug (s)
   */
  public double getTimeSinceTerrainSlug() {
    return timeSinceTerrainSlug;
  }

  /**
   * Set time since last terrain slug event.
   *
   * @param time Time since last terrain slug (s)
   */
  public void setTimeSinceTerrainSlug(double time) {
    this.timeSinceTerrainSlug = Math.max(0, time);
  }

  @Override
  public TwoFluidSection clone() {
    TwoFluidSection copy = (TwoFluidSection) super.clone();
    // Geometry can be recalculated, but a rejected-step snapshot must retain the
    // configured oil-water closure and its last accepted immutable result.
    copy.geometryCalc = null; // Will be recreated on demand
    copy.oilWaterDetector = oilWaterDetector == null ? null : oilWaterDetector.clone();
    return copy;
  }

  // ============ Oil-water flow regime getters/setters ============

  /**
   * Get the oil-water interfacial tension.
   *
   * @return oil-water interfacial tension (N/m)
   */
  public double getOilWaterInterfacialTension() {
    return oilWaterInterfacialTension;
  }

  /**
   * Set the oil-water interfacial tension.
   *
   * @param sigma oil-water interfacial tension (N/m)
   */
  public void setOilWaterInterfacialTension(double sigma) {
    this.oilWaterInterfacialTension = sigma;
  }

  /**
   * Get the current oil-water flow regime.
   *
   * @return the detected oil-water flow regime, or null if not yet computed
   */
  public OilWaterFlowRegime getOilWaterFlowRegime() {
    return oilWaterResult != null ? oilWaterResult.regime : null;
  }

  /**
   * Get the full oil-water detection result including effective viscosity, inversion point, etc.
   *
   * @return the oil-water detection result, or null if not yet computed
   */
  public OilWaterResult getOilWaterResult() {
    return oilWaterResult;
  }

  /**
   * Check if water wets the pipe wall at this section (corrosion concern).
   *
   * @return true if water is expected to wet the pipe wall
   */
  public boolean isWaterWetting() {
    return oilWaterResult != null ? oilWaterResult.waterWetting : (waterCut > 0.5);
  }

  /**
   * Check if there is risk of water dropout at this section.
   *
   * @return true if water dropout risk is detected
   */
  public boolean isWaterDropoutRisk() {
    return oilWaterResult != null ? oilWaterResult.waterDropoutRisk : false;
  }

  public double getEntrainmentFraction() {
    return entrainmentFraction;
  }

  public void setEntrainmentFraction(double entrainmentFraction) {
    this.entrainmentFraction = Math.max(0.0, Math.min(1.0, entrainmentFraction));
  }

  public double getEntrainedDropletDiameter() {
    return entrainedDropletDiameter;
  }

  public void setEntrainedDropletDiameter(double entrainedDropletDiameter) {
    this.entrainedDropletDiameter = Math.max(0.0, entrainedDropletDiameter);
  }

  /**
   * Get the local inclined-section gas-carryover number.
   *
   * <p>
   * This is a local Froude/holdup screen and is not a severe-slugging system stability criterion.
   * </p>
   *
   * @return local gas-carryover number, or positive infinity when not applicable
   */
  public double getInclinedSectionGasCarryoverNumber() {
    return severeSluggingNumber;
  }

  /** Set the local inclined-section gas-carryover number. */
  public void setInclinedSectionGasCarryoverNumber(double number) {
    severeSluggingNumber = Double.isFinite(number) ? number : Double.POSITIVE_INFINITY;
  }

  /** Return whether the local carryover screen indicates possible liquid fallback. */
  public boolean isInclinedSectionLiquidFallbackPotential() {
    return inclinedSectionLiquidFallbackPotential;
  }

  /** Set the local inclined-section liquid-fallback flag. */
  public void setInclinedSectionLiquidFallbackPotential(boolean potential) {
    inclinedSectionLiquidFallbackPotential = potential;
  }

  /**
   * Legacy alias for {@link #getInclinedSectionGasCarryoverNumber()}.
   *
   * @return local inclined-section gas-carryover number
   * @deprecated This value is not a severe-slugging system stability number.
   */
  @Deprecated
  public double getSevereSluggingNumber() {
    return getInclinedSectionGasCarryoverNumber();
  }

  /**
   * Legacy alias for {@link #setInclinedSectionGasCarryoverNumber(double)}.
   *
   * @param severeSluggingNumber local inclined-section gas-carryover number
   * @deprecated This value is not a severe-slugging system stability number.
   */
  @Deprecated
  public void setSevereSluggingNumber(double severeSluggingNumber) {
    setInclinedSectionGasCarryoverNumber(severeSluggingNumber);
  }

  /**
   * Get the OilWaterFlowRegimeDetector used by this section. Creates one lazily if needed.
   *
   * @return the oil-water flow regime detector
   */
  public OilWaterFlowRegimeDetector getOilWaterDetector() {
    if (oilWaterDetector == null) {
      oilWaterDetector = new OilWaterFlowRegimeDetector();
    }
    return oilWaterDetector;
  }

  /**
   * Set a custom OilWaterFlowRegimeDetector (e.g., with tuned Hinze/inversion parameters).
   *
   * @param detector the oil-water flow regime detector to use
   */
  public void setOilWaterDetector(OilWaterFlowRegimeDetector detector) {
    this.oilWaterDetector = detector;
  }
}
