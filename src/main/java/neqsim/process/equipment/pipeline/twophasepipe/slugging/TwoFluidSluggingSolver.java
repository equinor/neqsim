package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Locale;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;

/**
 * Semi-implicit transient two-fluid solver for slugging and severe slugging in pipelines and risers.
 *
 * <p>
 * The solver advances an isothermal two-fluid model on a staggered mesh: gas, oil and water mass per pipe volume and
 * the pressure live in cells, the gas velocity and the liquid velocity on faces. Oil and water move with one liquid
 * velocity. There is no mass transfer between the phases.
 * </p>
 *
 * <p>
 * Each step solves the two momentum equations of every face for the velocities as linear functions of the new pressure
 * difference across the face, with wall friction, interfacial friction and the outlet choke linearised by Newton's
 * method. Substituting them into the volume balance of every cell (the mass equations divided by the phase densities
 * and summed) gives one tridiagonal equation for the pressure change. Masses are then moved with upwind face fluxes,
 * reconstructed with a slope limiter, so each phase is conserved to round-off. Because pressure is implicit the time
 * step follows the fluid velocity, not the speed of sound. Any volume error left by the linearisation is fed back into
 * the next pressure equation instead of being discarded.
 * </p>
 *
 * <p>
 * Closures:
 * </p>
 * <ul>
 * <li>Stratified flow in pipes within about 10 degrees of horizontal: Taitel and Dukler (1976) geometry and wall shear,
 * and the liquid-level gradient that lets liquid drain to low points and back up behind a blockage.</li>
 * <li>Slug and bubble flow elsewhere and where the stratified layer is Kelvin-Helmholtz unstable or the pipe is
 * liquid-filled: an interfacial drag built so that steady flow reproduces the Bendiksen (1984) slug-bubble velocity
 * {@code C0 j + U0}.</li>
 * <li>Annular flow at high void fraction in steep pipes: Wallis (1969) interfacial friction on a wall film.</li>
 * </ul>
 *
 * <p>
 * Boundaries are prescribed gas, oil and water mass rates at the inlet, an optional gas volume upstream of the inlet,
 * an optional gas-lift source, and a prescribed pressure after an optional choke at the outlet. Gas may flow back in
 * through the outlet; liquid may not.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class TwoFluidSluggingSolver implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Index of the gas phase in three-element phase arrays. */
  public static final int GAS = 0;
  /** Index of the oil phase in three-element phase arrays. */
  public static final int OIL = 1;
  /** Index of the water phase in three-element phase arrays. */
  public static final int WATER = 2;

  private static final double G = SlugFlowClosures.GRAVITY;
  /** Volume fraction below which a phase is treated as absent from a cell. */
  private static final double ABSENT_FRACTION = 1.0e-6;
  /** Volume fraction floor that keeps the momentum equation of a vanishing phase regular. */
  private static final double FRACTION_FLOOR = 1.0e-7;
  /** Liquid fraction range used for the stratified geometry, which is singular for an empty or full pipe. */
  private static final double GEOMETRY_FRACTION_FLOOR = 1.0e-4;
  /** Smallest speed used when a quadratic friction law is linearised, in m/s. */
  private static final double VELOCITY_FLOOR = 1.0e-3;
  /** Lowest pressure accepted in a cell, in Pa. */
  private static final double MINIMUM_PRESSURE_PA = 1000.0;
  /** Largest outflow Courant number accepted for a step. */
  private static final double MAXIMUM_COURANT = 0.9;
  /** Largest number of donor-direction iterations of the pressure equation in one step. */
  private static final int MAXIMUM_DONOR_ITERATIONS = 4;
  /** Largest growth of the time step from one step to the next. */
  private static final double STEP_GROWTH = 1.2;
  /** Reference speed that sets the default largest time step from the shortest cell, in m/s. */
  private static final double DEFAULT_STEP_REFERENCE_SPEED = 10.0;
  /** Smallest time step before a run is abandoned, in s. */
  private static final double MINIMUM_TIME_STEP = 1.0e-8;
  /** Inclination from horizontal below which stratified flow is fully allowed, in rad. */
  private static final double STRATIFIED_ANGLE_LOW = Math.toRadians(10.0);
  /** Inclination from horizontal above which stratified flow is excluded, in rad. */
  private static final double STRATIFIED_ANGLE_HIGH = Math.toRadians(30.0);
  /** Liquid holdup at which a stratified layer starts to be treated as a liquid-filled pipe. */
  private static final double FULL_PIPE_HOLDUP_LOW = 0.985;
  /** Liquid holdup at which a stratified layer is fully treated as a liquid-filled pipe. */
  private static final double FULL_PIPE_HOLDUP_HIGH = 0.999;
  /** Void fraction at which slug flow starts to give way to annular flow in a steep pipe. */
  private static final double ANNULAR_VOID_LOW = 0.75;
  /** Void fraction at which a steep pipe is fully annular. */
  private static final double ANNULAR_VOID_HIGH = 0.92;
  /** Smallest sine of inclination used in the drift-flux drag, which keeps it finite in a horizontal pipe. */
  private static final double MINIMUM_DRIFT_SINE = 0.05;
  /** Sine of the inclination above which the horizontal bubble drift points fully up-slope (one degree). */
  private static final double DRIFT_DIRECTION_SINE = 0.0175;
  /** Mixture velocity that sets the direction of the horizontal bubble drift in a level pipe, in m/s. */
  private static final double DRIFT_DIRECTION_SPEED = 0.1;
  /** Vertical Taylor-bubble drift coefficient of Bendiksen (1984). */
  private static final double VERTICAL_DRIFT_COEFFICIENT = 0.35;
  /** Horizontal Taylor-bubble drift coefficient of Bendiksen (1984). */
  private static final double HORIZONTAL_DRIFT_COEFFICIENT = 0.54;
  /** Interfacial Fanning friction factor of a wavy stratified interface (Shoham and Taitel, 1984). */
  private static final double WAVY_INTERFACIAL_FRICTION = 0.0142;
  /** Largest dispersed-liquid fraction used in the oil-water dispersion viscosity. */
  private static final double MAXIMUM_DISPERSED_FRACTION = 0.7;
  /** Volume fraction by which a phase may undershoot zero through round-off before a step is rejected. */
  private static final double NEGATIVE_MASS_TOLERANCE = 1.0e-12;
  /** Gas fraction of the inlet cell above which gas can return freely to the upstream gas volume. */
  private static final double BUFFER_RETURN_GAS_FRACTION = 0.01;

  private final SluggingPipeGeometry geometry;
  private final SluggingFluidProperties fluid;
  private final int n;
  private final double diameter;
  private final double area;
  private final double roughness;
  private final double[] dx;
  private final double[] faceElevation;
  private final double[] cellElevation;
  private final double[] sine;
  private final double[] cosine;

  // conserved state
  private final double[] gasMass;
  private final double[] oilMass;
  private final double[] waterMass;
  private final double[] pressure;
  private final double[] gasVelocity;
  private final double[] liquidVelocity;

  // cell properties of the current state
  private final double[] gasDensity;
  private final double[] oilDensity;
  private final double[] waterDensity;
  private final double[] liquidDensity;
  private final double[] liquidViscosity;
  private final double[] gasViscosity;
  private final double[] liquidHoldup;
  private final double[] oilHoldup;
  private final double[] waterHoldup;
  private final double[] voidFraction;
  private final double[] compressibility;
  private final double[] liquidHeight;
  private final double[] halfAngle;
  private final double[] stratifiedWeight;
  private final double[] annularWeight;

  // face coefficients: velocity = offset - slope * (pressure right - pressure left)
  private final double[] gasOffset;
  private final double[] gasSlope;
  private final double[] liquidOffset;
  private final double[] liquidSlope;

  // scratch arrays of one step
  private final double[] newGasVelocity;
  private final double[] newLiquidVelocity;
  private final double[] pressureChange;
  private final double[] lower;
  private final double[] diagonal;
  private final double[] upper;
  private final double[] rightHandSide;
  private final double[] gasFlux;
  private final double[] oilFlux;
  private final double[] waterFlux;
  // mass per volume carried through each face by a forward (toward the outlet) and a backward flow
  private final double[] gasForward;
  private final double[] gasBackward;
  private final double[] oilForward;
  private final double[] oilBackward;
  private final double[] waterForward;
  private final double[] waterBackward;
  private final double[] newGasMass;
  private final double[] newOilMass;
  private final double[] newWaterMass;

  // boundaries
  private double inletGasRate;
  private double inletOilRate;
  private double inletWaterRate;
  private double outletPressure = 101325.0;
  private double chokeLossCoefficient;
  private int gasLiftCell = -1;
  private double gasLiftRate;
  private double upstreamGasVolume;
  private double upstreamGasMass;
  private double upstreamGasPressure;
  private double upstreamGasTimeConstant = 0.1;

  // numerical and closure settings
  private double maximumTimeStep;
  private double courantNumber = 0.4;
  private double regimeRelaxationTime = 0.5;
  private double maximumDistributionParameter = 1.2;
  private double inversionWaterFraction = 0.5;
  private boolean emulsionViscosity = true;
  private boolean levelGradient = true;
  private boolean secondOrderTransport = true;

  // run state
  private boolean initialized;
  private boolean regimesInitialized;
  private boolean retrying;
  private double time;
  private double nextTimeStep;
  private double lastTimeStep;
  private double lastInletGasRate;
  private double bufferOffset;
  private double bufferSlope;
  private boolean bufferReturnLimited;
  private long acceptedSteps;
  private long rejectedSteps;
  private String lastRejection = "";
  private double maximumVolumeError;
  private double clippedMassKg;
  private final double[] lastOutletRate = new double[3];
  private final double[] cumulativeInletKg = new double[3];
  private final double[] cumulativeOutletKg = new double[3];
  private double cumulativeGasLiftKg;
  private final double[] initialInventoryKg = new double[3];

  /**
   * Create a solver for one pipe and one fluid.
   *
   * @param geometry pipe mesh
   * @param fluid isothermal phase properties
   * @throws IllegalArgumentException if an argument is null
   */
  public TwoFluidSluggingSolver(SluggingPipeGeometry geometry, SluggingFluidProperties fluid) {
    if (geometry == null || fluid == null) {
      throw new IllegalArgumentException("geometry and fluid are required");
    }
    this.geometry = geometry;
    this.fluid = fluid;
    this.n = geometry.getNumberOfCells();
    this.diameter = geometry.getDiameter();
    this.area = geometry.getArea();
    this.roughness = geometry.getRoughness();
    this.dx = geometry.getCellLengths();
    this.faceElevation = geometry.getFaceElevations();
    this.cellElevation = new double[n];
    this.sine = new double[n];
    this.cosine = new double[n];
    double shortest = Double.POSITIVE_INFINITY;
    for (int i = 0; i < n; i++) {
      cellElevation[i] = geometry.getCellCentreElevation(i);
      sine[i] = geometry.getSineOfInclination(i);
      cosine[i] = Math.sqrt(Math.max(0.0, 1.0 - sine[i] * sine[i]));
      shortest = Math.min(shortest, dx[i]);
    }
    this.maximumTimeStep = shortest / DEFAULT_STEP_REFERENCE_SPEED;
    gasMass = new double[n];
    oilMass = new double[n];
    waterMass = new double[n];
    pressure = new double[n];
    gasVelocity = new double[n + 1];
    liquidVelocity = new double[n + 1];
    gasDensity = new double[n];
    oilDensity = new double[n];
    waterDensity = new double[n];
    liquidDensity = new double[n];
    liquidViscosity = new double[n];
    gasViscosity = new double[n];
    liquidHoldup = new double[n];
    oilHoldup = new double[n];
    waterHoldup = new double[n];
    voidFraction = new double[n];
    compressibility = new double[n];
    liquidHeight = new double[n];
    halfAngle = new double[n];
    stratifiedWeight = new double[n];
    annularWeight = new double[n];
    gasOffset = new double[n + 1];
    gasSlope = new double[n + 1];
    liquidOffset = new double[n + 1];
    liquidSlope = new double[n + 1];
    newGasVelocity = new double[n + 1];
    newLiquidVelocity = new double[n + 1];
    pressureChange = new double[n];
    lower = new double[n];
    diagonal = new double[n];
    upper = new double[n];
    rightHandSide = new double[n];
    gasFlux = new double[n + 1];
    oilFlux = new double[n + 1];
    waterFlux = new double[n + 1];
    gasForward = new double[n + 1];
    gasBackward = new double[n + 1];
    oilForward = new double[n + 1];
    oilBackward = new double[n + 1];
    waterForward = new double[n + 1];
    waterBackward = new double[n + 1];
    newGasMass = new double[n];
    newOilMass = new double[n];
    newWaterMass = new double[n];
  }

  // ------------------------------------------------------------------ configuration

  /**
   * Set the mass rates fed at the inlet.
   *
   * @param gasKgPerS gas mass rate in kg/s
   * @param oilKgPerS oil mass rate in kg/s
   * @param waterKgPerS water mass rate in kg/s
   * @throws IllegalArgumentException if a rate is negative or not finite
   */
  public void setInletMassFlowRates(double gasKgPerS, double oilKgPerS, double waterKgPerS) {
    requireNonNegative(gasKgPerS, "gas rate");
    requireNonNegative(oilKgPerS, "oil rate");
    requireNonNegative(waterKgPerS, "water rate");
    this.inletGasRate = gasKgPerS;
    this.inletOilRate = oilKgPerS;
    this.inletWaterRate = waterKgPerS;
  }

  /**
   * Set the pressure downstream of the outlet, normally the separator pressure.
   *
   * @param pressurePa absolute pressure in Pa
   * @throws IllegalArgumentException if the pressure is not positive and finite
   */
  public void setOutletPressure(double pressurePa) {
    requirePositive(pressurePa, "outlet pressure");
    this.outletPressure = pressurePa;
  }

  /**
   * Set the loss coefficient of a choke at the outlet.
   *
   * <p>
   * The choke pressure drop is {@code zeta * rho_m * j * |j| / 2} with {@code rho_m} the mixture density and {@code j}
   * the mixture velocity in the pipe upstream of the choke. Zero removes the choke.
   * </p>
   *
   * @param lossCoefficient dimensionless loss coefficient based on the pipe area
   * @throws IllegalArgumentException if the coefficient is negative or not finite
   */
  public void setOutletChokeLossCoefficient(double lossCoefficient) {
    requireNonNegative(lossCoefficient, "choke loss coefficient");
    this.chokeLossCoefficient = lossCoefficient;
  }

  /**
   * Inject lift gas into one cell.
   *
   * @param cell cell that receives the gas, or a negative value for no gas lift
   * @param gasKgPerS lift-gas mass rate in kg/s
   * @throws IllegalArgumentException if the cell is beyond the mesh or the rate is negative or not finite
   */
  public void setGasLift(int cell, double gasKgPerS) {
    if (cell >= n) {
      throw new IllegalArgumentException("gas-lift cell " + cell + " is outside the mesh");
    }
    requireNonNegative(gasKgPerS, "gas-lift rate");
    this.gasLiftCell = cell < 0 ? -1 : cell;
    this.gasLiftRate = cell < 0 ? 0.0 : gasKgPerS;
  }

  /**
   * Set a gas volume upstream of the inlet.
   *
   * <p>
   * The volume holds gas only and exchanges it with the inlet cell through a connection with a short time constant. The
   * inlet gas rate is fed into this volume. It represents the compressible gas of an upstream flowline or well, or the
   * buffer tank of a laboratory rig. Call it before the solver is initialized.
   * </p>
   *
   * @param volumeM3 gas volume in m3; zero removes it
   * @throws IllegalArgumentException if the volume is negative or not finite
   * @throws IllegalStateException if the solver is already initialized
   */
  public void setUpstreamGasVolume(double volumeM3) {
    requireNonNegative(volumeM3, "upstream gas volume");
    if (initialized) {
      throw new IllegalStateException("set the upstream gas volume before initializing the solver");
    }
    this.upstreamGasVolume = volumeM3;
  }

  /**
   * Set the time constant of the connection between the upstream gas volume and the inlet cell.
   *
   * @param seconds time in s for the two pressures to equalise
   * @throws IllegalArgumentException if the time is not positive and finite
   */
  public void setUpstreamGasTimeConstant(double seconds) {
    requirePositive(seconds, "upstream gas time constant");
    this.upstreamGasTimeConstant = seconds;
  }

  /**
   * Set the largest time step.
   *
   * <p>
   * The default is the shortest cell length divided by 10 m/s.
   * </p>
   *
   * @param seconds largest time step in s
   * @throws IllegalArgumentException if the step is not positive and finite
   */
  public void setMaximumTimeStep(double seconds) {
    requirePositive(seconds, "maximum time step");
    this.maximumTimeStep = seconds;
  }

  /**
   * Set the Courant number that limits the time step from the phase velocities.
   *
   * @param number Courant number, above zero and at most 0.8
   * @throws IllegalArgumentException if the number is outside that range
   */
  public void setCourantNumber(double number) {
    if (!(number > 0.0 && number <= 0.8)) {
      throw new IllegalArgumentException("Courant number must be above zero and at most 0.8");
    }
    this.courantNumber = number;
  }

  /**
   * Set the time over which a cell changes between stratified and slug flow.
   *
   * @param seconds relaxation time in s
   * @throws IllegalArgumentException if the time is not positive and finite
   */
  public void setRegimeRelaxationTime(double seconds) {
    requirePositive(seconds, "regime relaxation time");
    this.regimeRelaxationTime = seconds;
  }

  /**
   * Cap the distribution parameter of the slug closure.
   *
   * @param limit largest distribution parameter, from 1.0 to 1.5
   * @throws IllegalArgumentException if the limit is outside that range
   */
  public void setMaximumDistributionParameter(double limit) {
    if (!(limit >= 1.0 && limit <= 1.5)) {
      throw new IllegalArgumentException("distribution parameter limit must be between 1.0 and 1.5");
    }
    this.maximumDistributionParameter = limit;
  }

  /**
   * Choose how the viscosity of an oil-water liquid is calculated.
   *
   * <p>
   * When enabled the liquid is treated as a dispersion: the continuous liquid is water above the inversion water
   * fraction and oil below it, and its viscosity is multiplied by the Brinkman (1952) factor. When disabled the
   * viscosity is the volume-weighted mean of oil and water.
   * </p>
   *
   * @param enabled whether to use the dispersion viscosity
   * @param inversionWaterVolumeFraction water volume fraction of the liquid at which the continuous phase changes
   * @throws IllegalArgumentException if the inversion fraction is not between zero and one
   */
  public void setEmulsionViscosity(boolean enabled, double inversionWaterVolumeFraction) {
    if (!(inversionWaterVolumeFraction > 0.0 && inversionWaterVolumeFraction < 1.0)) {
      throw new IllegalArgumentException("inversion water fraction must be between zero and one");
    }
    this.emulsionViscosity = enabled;
    this.inversionWaterFraction = inversionWaterVolumeFraction;
  }

  /**
   * Switch the hydrostatic liquid-level gradient of stratified flow on or off.
   *
   * @param enabled false removes the term; use only for numerical studies
   */
  public void setLevelGradientEnabled(boolean enabled) {
    this.levelGradient = enabled;
  }

  /**
   * Choose the accuracy of the mass transport.
   *
   * <p>
   * When enabled (the default) the mass carried through a face is reconstructed linearly in the upwind cell with the
   * van Leer (1974) harmonic limiter, which keeps holdup fronts sharp without creating new extrema. When disabled the
   * face carries the upwind cell average, which is first-order accurate and smears fronts over more cells.
   * </p>
   *
   * @param enabled whether to use the limited linear reconstruction
   */
  public void setSecondOrderTransport(boolean enabled) {
    this.secondOrderTransport = enabled;
  }

  // ------------------------------------------------------------------ initialization

  /**
   * Start from one liquid holdup in every cell, with hydrostatic pressure below the outlet pressure.
   *
   * <p>
   * Set the inlet rates and the outlet pressure before calling this; see
   * {@link #initializeFromProfiles(double[], double[], double[])} for the starting velocities.
   * </p>
   *
   * @param liquidHoldupFraction liquid volume fraction in every cell, from zero to one
   * @param waterFractionOfLiquid water volume fraction of the liquid, from zero to one
   * @throws IllegalArgumentException if a fraction is outside zero to one
   */
  public void initializeUniform(double liquidHoldupFraction, double waterFractionOfLiquid) {
    requireFraction(liquidHoldupFraction, "liquid holdup");
    requireFraction(waterFractionOfLiquid, "water fraction");
    double[] oil = new double[n];
    double[] water = new double[n];
    double[] startPressure = new double[n];
    double below = outletPressure;
    double elevationAbove = faceElevation[n];
    for (int i = n - 1; i >= 0; i--) {
      oil[i] = liquidHoldupFraction * (1.0 - waterFractionOfLiquid);
      water[i] = liquidHoldupFraction * waterFractionOfLiquid;
      double density = oil[i] * fluid.oilDensity(below) + water[i] * fluid.waterDensity(below)
          + (1.0 - liquidHoldupFraction) * fluid.gasDensity(below);
      startPressure[i] = Math.max(MINIMUM_PRESSURE_PA * 10.0,
          below + density * G * (elevationAbove - cellElevation[i]));
      below = startPressure[i];
      elevationAbove = cellElevation[i];
    }
    initializeFromProfiles(startPressure, oil, water);
  }

  /**
   * Start from given cell pressures and liquid holdups.
   *
   * <p>
   * The phases start with the velocities of the inlet rates set so far flowing steadily through these holdups, and at
   * rest when no rates are set. Set the inlet rates before calling this.
   * </p>
   *
   * @param pressurePa absolute pressure of every cell in Pa
   * @param oilHoldupFraction oil volume fraction of every cell
   * @param waterHoldupFraction water volume fraction of every cell
   * @throws IllegalArgumentException if an array has the wrong length, a pressure is not positive, or the holdups of a
   * cell are negative or sum to more than one
   */
  public void initializeFromProfiles(double[] pressurePa, double[] oilHoldupFraction, double[] waterHoldupFraction) {
    if (pressurePa == null || oilHoldupFraction == null || waterHoldupFraction == null || pressurePa.length != n
        || oilHoldupFraction.length != n || waterHoldupFraction.length != n) {
      throw new IllegalArgumentException("profiles must have one entry per cell (" + n + ")");
    }
    for (int i = 0; i < n; i++) {
      requirePositive(pressurePa[i], "cell pressure");
      double oil = oilHoldupFraction[i];
      double water = waterHoldupFraction[i];
      if (!(oil >= 0.0) || !(water >= 0.0) || oil + water > 1.0 + 1.0e-9) {
        throw new IllegalArgumentException("invalid holdups in cell " + i);
      }
      double liquid = Math.min(1.0, oil + water);
      pressure[i] = pressurePa[i];
      oilMass[i] = oil * fluid.oilDensity(pressurePa[i]);
      waterMass[i] = water * fluid.waterDensity(pressurePa[i]);
      gasMass[i] = (1.0 - liquid) * fluid.gasDensity(pressurePa[i]);
    }
    initializeVelocities();
    upstreamGasPressure = pressure[0];
    upstreamGasMass = upstreamGasVolume > 0.0 ? fluid.gasDensity(pressure[0]) * upstreamGasVolume : 0.0;
    time = 0.0;
    nextTimeStep = Math.min(1.0e-3, maximumTimeStep);
    lastTimeStep = 0.0;
    lastInletGasRate = upstreamGasVolume > 0.0 ? 0.0 : inletGasRate;
    acceptedSteps = 0;
    rejectedSteps = 0;
    lastRejection = "";
    maximumVolumeError = 0.0;
    clippedMassKg = 0.0;
    cumulativeGasLiftKg = 0.0;
    Arrays.fill(lastOutletRate, 0.0);
    Arrays.fill(gasFlux, 0.0);
    Arrays.fill(oilFlux, 0.0);
    Arrays.fill(waterFlux, 0.0);
    Arrays.fill(cumulativeInletKg, 0.0);
    Arrays.fill(cumulativeOutletKg, 0.0);
    regimesInitialized = false;
    retrying = false;
    initialized = true;
    updateCellProperties();
    updateRegimeWeights(nextTimeStep);
    double[] inventory = getPhaseInventoriesKg();
    System.arraycopy(inventory, 0, initialInventoryKg, 0, 3);
  }

  /**
   * Start every face with the velocities of the inlet rates flowing steadily through the initial holdups.
   *
   * <p>
   * Each phase gets its volume rate divided by the area it occupies at the face, but never less area than its no-slip
   * share, so the starting velocities do not exceed the mixture velocity. With no inlet rates the fluids start at rest.
   * Starting in motion avoids the pressure surge of accelerating a liquid-filled pipe from rest in the first step.
   * </p>
   */
  private void initializeVelocities() {
    gasVelocity[0] = 0.0;
    liquidVelocity[0] = 0.0;
    for (int j = 1; j <= n; j++) {
      int left = j - 1;
      int right = Math.min(j, n - 1);
      double facePressure = 0.5 * (pressure[left] + pressure[right]);
      double gasDensityAtFace = fluid.gasDensity(facePressure);
      double gasVolumeRate = inletGasRate / gasDensityAtFace;
      double liquidVolumeRate = inletOilRate / fluid.oilDensity(facePressure)
          + inletWaterRate / fluid.waterDensity(facePressure);
      double total = gasVolumeRate + liquidVolumeRate;
      if (!(total > 0.0)) {
        gasVelocity[j] = 0.0;
        liquidVelocity[j] = 0.0;
        continue;
      }
      double noSlipLiquid = liquidVolumeRate / total;
      double gasFraction = 0.5
          * (gasMass[left] / fluid.gasDensity(pressure[left]) + gasMass[right] / fluid.gasDensity(pressure[right]));
      double liquidFraction = 1.0 - gasFraction;
      liquidVelocity[j] = liquidVolumeRate / (area * Math.max(liquidFraction, Math.max(noSlipLiquid, 1.0e-6)));
      gasVelocity[j] = gasVolumeRate / (area * Math.max(gasFraction, Math.max(1.0 - noSlipLiquid, 1.0e-6)));
    }
  }

  // ------------------------------------------------------------------ time stepping

  /**
   * Advance the solution by a given time with adaptive internal steps.
   *
   * @param durationSeconds time to advance in s
   * @throws IllegalArgumentException if the duration is negative or not finite
   * @throws IllegalStateException if the solver is not initialized or the time step collapses
   */
  public void advance(double durationSeconds) {
    requireNonNegative(durationSeconds, "duration");
    if (!initialized) {
      throw new IllegalStateException("initialize the solver before advancing it");
    }
    double target = time + durationSeconds;
    while (target - time > 1.0e-12 * Math.max(1.0, target)) {
      double step = Math.min(nextTimeStep, target - time);
      if (step(step)) {
        // a step cut short to land on the target must not shrink the steps that follow
        double grown = step < nextTimeStep ? nextTimeStep : step * STEP_GROWTH;
        nextTimeStep = Math.min(Math.min(grown, maximumTimeStep), velocityLimitedTimeStep());
        nextTimeStep = Math.max(nextTimeStep, 10.0 * MINIMUM_TIME_STEP);
      } else {
        rejectedSteps++;
        nextTimeStep = 0.5 * step;
        if (nextTimeStep < MINIMUM_TIME_STEP) {
          throw new IllegalStateException(String.format(Locale.ROOT,
              "time step collapsed at t = %.6f s after %d accepted steps: %s", time, acceptedSteps, lastRejection));
        }
      }
    }
  }

  /**
   * Largest time step allowed by the present phase velocities.
   *
   * @return time step in s
   */
  private double velocityLimitedTimeStep() {
    double limit = Double.POSITIVE_INFINITY;
    for (int j = 1; j <= n; j++) {
      int left = j - 1;
      int right = Math.min(j, n - 1);
      double length = Math.min(dx[left], dx[right]);
      double speed = 0.0;
      if (Math.max(voidFraction[left], voidFraction[right]) > 1.0e-4) {
        speed = Math.abs(gasVelocity[j]);
      }
      if (Math.max(liquidHoldup[left], liquidHoldup[right]) > 1.0e-4) {
        speed = Math.max(speed, Math.abs(liquidVelocity[j]));
      }
      if (speed > 0.0) {
        limit = Math.min(limit, courantNumber * length / speed);
      }
    }
    return limit;
  }

  /**
   * Attempt one step.
   *
   * @param dt time step in s
   * @return true if the step was accepted; false if it must be repeated with a shorter step
   */
  private boolean step(double dt) {
    updateCellProperties();
    if (!retrying) {
      updateRegimeWeights(dt);
    }
    setInletFaceVelocities();
    assembleFaceCoefficients(dt);
    predictVelocities();
    reconstructFaceMasses(fluid.gasDensity(outletPressure));
    bufferReturnLimited = false;
    for (int iteration = 0; iteration < MAXIMUM_DONOR_ITERATIONS; iteration++) {
      solvePressureChange(dt);
      boolean changed = updateVelocitiesAndDetectReversal();
      if (upstreamGasVolume > 0.0 && !bufferReturnLimited
          && bufferOffset - bufferSlope * pressureChange[0] < -availableInletGas(dt)) {
        bufferReturnLimited = true;
        changed = true;
      }
      if (!changed) {
        break;
      }
    }
    if (bufferReturnLimited) {
      solvePressureChange(dt);
      updateVelocitiesAndDetectReversal();
    }
    for (int i = 0; i < n; i++) {
      double newPressure = pressure[i] + pressureChange[i];
      if (Double.isNaN(newPressure) || newPressure < MINIMUM_PRESSURE_PA) {
        return reject("pressure of cell " + i + " would become " + newPressure + " Pa");
      }
    }
    double courant = 0.0;
    for (int i = 0; i < n; i++) {
      double gasOut = voidFraction[i] < 1.0e-4 ? 0.0
          : Math.max(newGasVelocity[i + 1], 0.0) + Math.max(-newGasVelocity[i], 0.0);
      double liquidOut = liquidHoldup[i] < 1.0e-4 ? 0.0
          : Math.max(newLiquidVelocity[i + 1], 0.0) + Math.max(-newLiquidVelocity[i], 0.0);
      courant = Math.max(courant, Math.max(gasOut, liquidOut) * dt / dx[i]);
    }
    if (courant > MAXIMUM_COURANT) {
      return reject("Courant number " + courant);
    }
    if (!transportMasses(dt)) {
      return false;
    }
    System.arraycopy(newGasVelocity, 1, gasVelocity, 1, n);
    System.arraycopy(newLiquidVelocity, 1, liquidVelocity, 1, n);
    time += dt;
    lastTimeStep = dt;
    acceptedSteps++;
    retrying = false;
    updateCellProperties();
    return true;
  }

  /**
   * Record why a step was rejected.
   *
   * @param reason reason for the rejection
   * @return false, so the caller can return it
   */
  private boolean reject(String reason) {
    lastRejection = reason;
    retrying = true;
    return false;
  }

  /**
   * Evaluate densities, holdups, viscosities and stratified geometry of every cell from the conserved state.
   */
  private void updateCellProperties() {
    for (int i = 0; i < n; i++) {
      double p = pressure[i];
      gasDensity[i] = fluid.gasDensity(p);
      oilDensity[i] = fluid.oilDensity(p);
      waterDensity[i] = fluid.waterDensity(p);
      gasViscosity[i] = fluid.gasViscosity(p);
      double oil = oilMass[i] / oilDensity[i];
      double water = waterMass[i] / waterDensity[i];
      double gas = gasMass[i] / gasDensity[i];
      double total = oil + water + gas;
      compressibility[i] = gas * fluid.gasDensityPressureDerivative(p) / gasDensity[i]
          + oil * fluid.oilDensityPressureDerivative(p) / oilDensity[i]
          + water * fluid.waterDensityPressureDerivative(p) / waterDensity[i];
      double liquid = oil + water;
      liquidHoldup[i] = total > 0.0 ? Math.max(0.0, Math.min(1.0, liquid / total)) : 0.0;
      voidFraction[i] = 1.0 - liquidHoldup[i];
      double waterFraction = liquid > 1.0e-12 ? water / liquid : 0.0;
      oilHoldup[i] = liquidHoldup[i] * (1.0 - waterFraction);
      waterHoldup[i] = liquidHoldup[i] * waterFraction;
      liquidDensity[i] = liquid > 1.0e-12 ? (oilMass[i] + waterMass[i]) / liquid : oilDensity[i];
      liquidViscosity[i] = mixtureLiquidViscosity(waterFraction, fluid.oilViscosity(p), fluid.waterViscosity(p));
      halfAngle[i] = SlugFlowClosures.stratifiedHalfAngle(liquidHoldup[i]);
      liquidHeight[i] = 0.5 * diameter * (1.0 - Math.cos(halfAngle[i]));
    }
  }

  /**
   * Viscosity of the oil-water liquid.
   *
   * @param waterFraction water volume fraction of the liquid
   * @param oilViscosityPaS oil viscosity in Pa s
   * @param waterViscosityPaS water viscosity in Pa s
   * @return liquid viscosity in Pa s
   */
  private double mixtureLiquidViscosity(double waterFraction, double oilViscosityPaS, double waterViscosityPaS) {
    if (waterFraction <= 0.0) {
      return oilViscosityPaS;
    }
    if (waterFraction >= 1.0) {
      return waterViscosityPaS;
    }
    if (!emulsionViscosity) {
      return (1.0 - waterFraction) * oilViscosityPaS + waterFraction * waterViscosityPaS;
    }
    if (waterFraction > inversionWaterFraction) {
      return waterViscosityPaS
          * SlugFlowClosures.brinkmanRelativeViscosity(1.0 - waterFraction, MAXIMUM_DISPERSED_FRACTION);
    }
    return oilViscosityPaS * SlugFlowClosures.brinkmanRelativeViscosity(waterFraction, MAXIMUM_DISPERSED_FRACTION);
  }

  /**
   * Move the stratified and annular weights of every cell toward their targets.
   *
   * <p>
   * A cell is stratified when it is near horizontal, not liquid-filled, and stable by the Taitel and Dukler (1976)
   * Kelvin-Helmholtz criterion. The weight relaxes over the regime relaxation time, so neighbouring cells cannot flip
   * between closures from one step to the next.
   * </p>
   *
   * @param dt time step in s
   */
  private void updateRegimeWeights(double dt) {
    for (int i = 0; i < n; i++) {
      double angle = Math.abs(Math.asin(sine[i]));
      double angleWeight = 1.0 - SlugFlowClosures
          .smoothStep((angle - STRATIFIED_ANGLE_LOW) / (STRATIFIED_ANGLE_HIGH - STRATIFIED_ANGLE_LOW));
      double fullWeight = 1.0 - SlugFlowClosures
          .smoothStep((liquidHoldup[i] - FULL_PIPE_HOLDUP_LOW) / (FULL_PIPE_HOLDUP_HIGH - FULL_PIPE_HOLDUP_LOW));
      double stableWeight = 1.0;
      if (liquidHoldup[i] > 1.0e-4 && voidFraction[i] > 1.0e-4) {
        double gas = 0.5 * (gasVelocity[i] + gasVelocity[i + 1]);
        double liquid = 0.5 * (liquidVelocity[i] + liquidVelocity[i + 1]);
        double interfaceWidth = Math.max(diameter * Math.sin(halfAngle[i]), 1.0e-9);
        double critical = (1.0 - liquidHeight[i] / diameter) * Math.sqrt(Math.max(liquidDensity[i] - gasDensity[i], 0.0)
            * G * Math.max(cosine[i], 0.05) * voidFraction[i] * area / (gasDensity[i] * interfaceWidth));
        double ratio = Math.abs(gas - liquid) / Math.max(critical, 1.0e-6);
        stableWeight = 1.0 - SlugFlowClosures.smoothStep((ratio - 0.9) / 0.3);
      }
      double target = angleWeight * fullWeight * stableWeight;
      if (regimesInitialized) {
        stratifiedWeight[i] += Math.min(1.0, dt / regimeRelaxationTime) * (target - stratifiedWeight[i]);
      } else {
        stratifiedWeight[i] = target;
      }
      double annular = SlugFlowClosures
          .smoothStep((voidFraction[i] - ANNULAR_VOID_LOW) / (ANNULAR_VOID_HIGH - ANNULAR_VOID_LOW));
      annularWeight[i] = (1.0 - stratifiedWeight[i]) * annular;
    }
    regimesInitialized = true;
  }

  /**
   * Set the phase velocities of the inlet face, which carry the momentum of the feed into the first cell.
   */
  private void setInletFaceVelocities() {
    double gasVolumeRate = (upstreamGasVolume > 0.0 ? Math.max(lastInletGasRate, 0.0) : inletGasRate) / gasDensity[0];
    double liquidVolumeRate = inletOilRate / oilDensity[0] + inletWaterRate / waterDensity[0];
    double total = gasVolumeRate + liquidVolumeRate;
    double noSlipLiquid = total > 0.0 ? liquidVolumeRate / total : 0.0;
    double liquidFraction = Math.max(liquidHoldup[0], Math.max(0.5 * noSlipLiquid, 1.0e-3));
    double gasFraction = Math.max(voidFraction[0], Math.max(0.5 * (1.0 - noSlipLiquid), 1.0e-3));
    liquidVelocity[0] = liquidVolumeRate / (area * liquidFraction);
    gasVelocity[0] = gasVolumeRate / (area * gasFraction);
  }

  /**
   * Solve the two momentum equations of every face for the new velocities as linear functions of the new pressure
   * difference across the face.
   *
   * @param dt time step in s
   */
  private void assembleFaceCoefficients(double dt) {
    double taylorDrift = VERTICAL_DRIFT_COEFFICIENT * Math.sqrt(G * diameter);
    for (int j = 1; j <= n; j++) {
      int left = j - 1;
      boolean outlet = j == n;
      int right = outlet ? left : j;
      double faceDistance = outlet ? 0.5 * dx[left] : 0.5 * (dx[left] + dx[right]);
      double rise = outlet ? faceElevation[n] - cellElevation[left] : cellElevation[right] - cellElevation[left];
      double gasFraction = 0.5 * (voidFraction[left] + voidFraction[right]);
      double liquidFraction = 0.5 * (liquidHoldup[left] + liquidHoldup[right]);
      double rhoGas = 0.5 * (gasDensity[left] + gasDensity[right]);
      double rhoLiquid = 0.5 * (liquidDensity[left] + liquidDensity[right]);
      double muLiquid = 0.5 * (liquidViscosity[left] + liquidViscosity[right]);
      double muGas = 0.5 * (gasViscosity[left] + gasViscosity[right]);
      double weightStratified = Math.min(stratifiedWeight[left], stratifiedWeight[right]);
      double weightAnnular = Math.min(0.5 * (annularWeight[left] + annularWeight[right]), 1.0 - weightStratified);
      double weightSlug = Math.max(0.0, 1.0 - weightStratified - weightAnnular);
      double faceSine = Math.max(-1.0, Math.min(1.0, rise / faceDistance));
      double faceCosine = Math.sqrt(1.0 - faceSine * faceSine);
      double gasInertia = Math.max(gasFraction, FRACTION_FLOOR);
      double liquidInertia = Math.max(liquidFraction, FRACTION_FLOOR);
      double gasOld = gasVelocity[j];
      double liquidOld = liquidVelocity[j];

      // stratified closure: Taitel-Dukler geometry, wall shear of each layer and interfacial shear
      double geometryHoldup = Math.max(GEOMETRY_FRACTION_FLOOR,
          Math.min(1.0 - GEOMETRY_FRACTION_FLOOR, liquidFraction));
      double delta = SlugFlowClosures.stratifiedHalfAngle(geometryHoldup);
      double liquidPerimeter = diameter * delta;
      double gasPerimeter = diameter * (Math.PI - delta);
      double interfaceWidth = diameter * Math.sin(delta);
      double liquidHydraulic = Math.max(4.0 * geometryHoldup * area / liquidPerimeter, 1.0e-6);
      double gasHydraulic = Math.max(4.0 * (1.0 - geometryHoldup) * area / (gasPerimeter + interfaceWidth), 1.0e-6);
      double gasFrictionStratified = SlugFlowClosures
          .fanningFrictionFactor(rhoGas * Math.abs(gasOld) * gasHydraulic / muGas, roughness / gasHydraulic);
      double liquidFrictionStratified = SlugFlowClosures.fanningFrictionFactor(
          rhoLiquid * Math.abs(liquidOld) * liquidHydraulic / muLiquid, roughness / liquidHydraulic);
      double interfaceFriction = Math.max(gasFrictionStratified, WAVY_INTERFACIAL_FRICTION);
      double gasWallStratified = 0.5 * gasFrictionStratified * rhoGas * gasPerimeter / area;
      double liquidWallStratified = 0.5 * liquidFrictionStratified * rhoLiquid * liquidPerimeter / area;
      double interfaceStratified = 0.5 * interfaceFriction * rhoGas * interfaceWidth / area;

      // slug and bubble closure: mixture wall friction and drift-flux-consistent interfacial drag
      double mixtureVelocity = gasFraction * gasOld + liquidFraction * liquidOld;
      double mixtureDensity = gasFraction * rhoGas + liquidFraction * rhoLiquid;
      double mixtureFriction = SlugFlowClosures.fanningFrictionFactor(
          mixtureDensity * Math.abs(mixtureVelocity) * diameter / muLiquid, roughness / diameter);
      double gasWallSlug = 2.0 * mixtureFriction / diameter * gasInertia * rhoGas;
      double liquidWallSlug = 2.0 * mixtureFriction / diameter * liquidInertia * rhoLiquid;
      double froude = Math.abs(mixtureVelocity) / Math.sqrt(G * diameter);
      double distribution = Math.min(SlugFlowClosures.bendiksenDistributionParameter(froude, faceSine),
          maximumDistributionParameter);
      distribution = 1.0 + (distribution - 1.0) * Math.min(1.0, liquidFraction / 0.3);
      double gasWeightDrift = 1.0 - distribution * gasFraction;
      double liquidWeightDrift = distribution * liquidFraction;
      double driftDrag = gasInertia * liquidInertia * Math.max(rhoLiquid - rhoGas, 1.0) * G
          / (taylorDrift * taylorDrift * Math.max(Math.abs(faceSine), MINIMUM_DRIFT_SINE));
      double direction = Math.max(-1.0, Math.min(1.0, faceSine / DRIFT_DIRECTION_SINE));
      direction += (1.0 - Math.abs(direction)) * Math.tanh(mixtureVelocity / DRIFT_DIRECTION_SPEED);
      double horizontalDrift = SlugFlowClosures.hasHorizontalDrift(froude)
          ? HORIZONTAL_DRIFT_COEFFICIENT * Math.sqrt(G * diameter) * faceCosine * direction
          : 0.0;
      double driftSlip = gasWeightDrift * gasOld - liquidWeightDrift * liquidOld - horizontalDrift;

      // annular closure: wall film and Wallis interfacial friction
      double filmFriction = SlugFlowClosures.fanningFrictionFactor(
          rhoLiquid * Math.abs(liquidOld) * Math.max(diameter * liquidFraction, 1.0e-6) / muLiquid,
          roughness / diameter);
      double liquidWallAnnular = 2.0 * filmFriction / diameter * rhoLiquid
          * Math.min(1.0, liquidInertia / GEOMETRY_FRACTION_FLOOR);
      double wallis = 0.005 * (1.0 + 75.0 * liquidFraction);
      double filmCover = Math.min(1.0, liquidInertia / GEOMETRY_FRACTION_FLOOR);
      double interfaceAnnular = 2.0 * wallis / diameter * rhoGas
          * Math.sqrt(Math.max(gasFraction, GEOMETRY_FRACTION_FLOOR)) * filmCover;
      // where the film vanishes the gas rubs on the dry wall
      double gasFrictionDry = SlugFlowClosures.fanningFrictionFactor(rhoGas * Math.abs(gasOld) * diameter / muGas,
          roughness / diameter);
      double gasWallAnnular = 2.0 * gasFrictionDry / diameter * rhoGas * (1.0 - filmCover);

      // blend the closures
      double gasWall = weightStratified * gasWallStratified + weightSlug * gasWallSlug + weightAnnular * gasWallAnnular;
      double liquidWall = weightStratified * liquidWallStratified + weightSlug * liquidWallSlug
          + weightAnnular * liquidWallAnnular;
      double slipDrag = weightStratified * interfaceStratified + weightAnnular * interfaceAnnular;
      double slugDrag = weightSlug * driftDrag;
      double choke = outlet && chokeLossCoefficient > 0.0 ? chokeLossCoefficient * mixtureDensity / (2.0 * faceDistance)
          : 0.0;

      // Newton linearisation of the quadratic terms about the old velocities
      double gasSpeed = Math.max(Math.abs(gasOld), VELOCITY_FLOOR);
      double liquidSpeed = Math.max(Math.abs(liquidOld), VELOCITY_FLOOR);
      double slip = gasOld - liquidOld;
      double slipSpeed = Math.max(Math.abs(slip), VELOCITY_FLOOR);
      double driftSpeed = Math.max(Math.abs(driftSlip), VELOCITY_FLOOR);
      double mixtureSpeed = Math.max(Math.abs(mixtureVelocity), VELOCITY_FLOOR);
      double gasWallImplicit = 2.0 * gasWall * gasSpeed + 2.0 * choke * gasFraction * mixtureSpeed;
      double liquidWallImplicit = 2.0 * liquidWall * liquidSpeed + 2.0 * choke * liquidFraction * mixtureSpeed;
      double slipImplicit = 2.0 * slipDrag * slipSpeed;
      double driftImplicit = 2.0 * slugDrag * driftSpeed;
      double interfacialSource = slipDrag * slipSpeed * slip + slugDrag * driftSpeed * driftSlip
          + driftImplicit * horizontalDrift;
      double gasSource = gasWall * gasSpeed * gasOld + choke * gasFraction * mixtureSpeed * gasOld + interfacialSource;
      double liquidSource = liquidWall * liquidSpeed * liquidOld + choke * liquidFraction * mixtureSpeed * liquidOld
          - interfacialSource;

      // explicit upwind convection of each phase velocity
      double gasConvection = 0.0;
      if (gasFraction >= ABSENT_FRACTION) {
        if (gasOld >= 0.0) {
          gasConvection = gasOld * (gasOld - gasVelocity[j - 1]) / dx[left];
        } else if (!outlet) {
          gasConvection = gasOld * (gasVelocity[j + 1] - gasOld) / dx[right];
        }
      }
      double liquidConvection = 0.0;
      if (liquidFraction >= ABSENT_FRACTION) {
        if (liquidOld >= 0.0) {
          liquidConvection = liquidOld * (liquidOld - liquidVelocity[j - 1]) / dx[left];
        } else if (!outlet) {
          liquidConvection = liquidOld * (liquidVelocity[j + 1] - liquidOld) / dx[right];
        }
      }
      double levelForce = 0.0;
      if (levelGradient && !outlet && weightStratified > 0.0) {
        levelForce = weightStratified * (rhoLiquid - rhoGas) * G * faceCosine
            * (liquidHeight[right] - liquidHeight[left]) / faceDistance;
      }

      double gasRight = gasInertia * rhoGas * (gasOld / dt - gasConvection - G * faceSine) + gasSource;
      double liquidRight = liquidInertia * rhoLiquid * (liquidOld / dt - liquidConvection - G * faceSine)
          - liquidInertia * levelForce + liquidSource;
      double a11 = gasInertia * rhoGas / dt + gasWallImplicit + slipImplicit + driftImplicit * gasWeightDrift;
      double a12 = -(slipImplicit + driftImplicit * liquidWeightDrift);
      double a21 = -(slipImplicit + driftImplicit * gasWeightDrift);
      double a22 = liquidInertia * rhoLiquid / dt + liquidWallImplicit + slipImplicit
          + driftImplicit * liquidWeightDrift;
      double determinant = a11 * a22 - a12 * a21;
      double gasPressureWeight = gasInertia / faceDistance;
      double liquidPressureWeight = liquidInertia / faceDistance;
      gasOffset[j] = (a22 * gasRight - a12 * liquidRight) / determinant;
      liquidOffset[j] = (a11 * liquidRight - a21 * gasRight) / determinant;
      gasSlope[j] = (a22 * gasPressureWeight - a12 * liquidPressureWeight) / determinant;
      liquidSlope[j] = (a11 * liquidPressureWeight - a21 * gasPressureWeight) / determinant;
    }
    gasOffset[0] = 0.0;
    gasSlope[0] = 0.0;
    liquidOffset[0] = 0.0;
    liquidSlope[0] = 0.0;
  }

  /**
   * Evaluate the face velocities with the old pressures, to choose the first donor cells.
   */
  private void predictVelocities() {
    newGasVelocity[0] = 0.0;
    newLiquidVelocity[0] = 0.0;
    for (int j = 1; j <= n; j++) {
      double difference = (j == n ? outletPressure : pressure[j]) - pressure[j - 1];
      newGasVelocity[j] = gasOffset[j] - gasSlope[j] * difference;
      newLiquidVelocity[j] = liquidOffset[j] - liquidSlope[j] * difference;
    }
  }

  /**
   * Reconstruct the mass per pipe volume that each phase carries through every face, for both flow directions.
   *
   * <p>
   * A backward flow through the outlet face carries gas at the separator density and no liquid.
   * </p>
   *
   * @param separatorGasDensity gas density at the outlet pressure in kg/m3
   */
  private void reconstructFaceMasses(double separatorGasDensity) {
    reconstruct(gasMass, gasForward, gasBackward);
    reconstruct(oilMass, oilForward, oilBackward);
    reconstruct(waterMass, waterForward, waterBackward);
    gasBackward[n] = separatorGasDensity;
    oilBackward[n] = 0.0;
    waterBackward[n] = 0.0;
  }

  /**
   * Reconstruct one cell quantity at the faces.
   *
   * <p>
   * The value at a face is the upwind cell average plus half a cell of the limited slope of that cell. The slope is the
   * harmonic mean of the two one-sided slopes when they have the same sign and zero otherwise (van Leer, 1974), so the
   * face value lies between the two cell averages it separates. The first and last cell have no slope.
   * </p>
   *
   * @param cell cell averages
   * @param forward value carried through each face by a flow toward the outlet; index zero is unused
   * @param backward value carried through each face by a flow toward the inlet; index zero is unused
   */
  private void reconstruct(double[] cell, double[] forward, double[] backward) {
    for (int j = 1; j <= n; j++) {
      forward[j] = cell[j - 1];
      backward[j] = j < n ? cell[j] : 0.0;
    }
    if (!secondOrderTransport) {
      return;
    }
    for (int i = 1; i < n - 1; i++) {
      double before = (cell[i] - cell[i - 1]) / (0.5 * (dx[i] + dx[i - 1]));
      double after = (cell[i + 1] - cell[i]) / (0.5 * (dx[i + 1] + dx[i]));
      if (before * after <= 0.0) {
        continue;
      }
      double halfStep = before * after / (before + after) * dx[i];
      double bound = Math.min(Math.abs(cell[i + 1] - cell[i]), Math.abs(cell[i] - cell[i - 1]));
      halfStep = Math.max(-bound, Math.min(bound, halfStep));
      forward[i + 1] = cell[i] + halfStep;
      backward[i] = cell[i] - halfStep;
    }
  }

  /**
   * Gas mass per pipe volume carried through a face.
   *
   * @param face face index, from one to the number of cells
   * @param velocity gas velocity at the face in m/s
   * @return donor gas mass per volume in kg/m3
   */
  private double gasDonor(int face, double velocity) {
    return velocity >= 0.0 ? gasForward[face] : gasBackward[face];
  }

  /**
   * Oil mass per pipe volume carried through a face.
   *
   * @param face face index, from one to the number of cells
   * @param velocity liquid velocity at the face in m/s
   * @return donor oil mass per volume in kg/m3
   */
  private double oilDonor(int face, double velocity) {
    return velocity >= 0.0 ? oilForward[face] : oilBackward[face];
  }

  /**
   * Water mass per pipe volume carried through a face.
   *
   * @param face face index, from one to the number of cells
   * @param velocity liquid velocity at the face in m/s
   * @return donor water mass per volume in kg/m3
   */
  private double waterDonor(int face, double velocity) {
    return velocity >= 0.0 ? waterForward[face] : waterBackward[face];
  }

  /**
   * Assemble and solve the tridiagonal volume balance for the pressure change of every cell.
   *
   * @param dt time step in s
   */
  private void solvePressureChange(double dt) {
    double volumeErrorFeedback = dt / (dt + maximumTimeStep);
    for (int i = 0; i < n; i++) {
      double cellVolume = area * dx[i];
      double storage = compressibility[i];
      double occupied = gasMass[i] / gasDensity[i] + oilMass[i] / oilDensity[i] + waterMass[i] / waterDensity[i];
      double source = 0.0;
      if (i == 0) {
        source += dt * (inletOilRate / oilDensity[i] + inletWaterRate / waterDensity[i]) / cellVolume;
        if (upstreamGasVolume > 0.0) {
          double densitySlope = fluid.gasDensityPressureDerivative(upstreamGasPressure);
          double conductance = densitySlope * upstreamGasVolume / upstreamGasTimeConstant;
          double difference = upstreamGasPressure - pressure[i];
          if (difference < 0.0) {
            conductance *= Math.min(1.0, voidFraction[i] / BUFFER_RETURN_GAS_FRACTION);
          }
          double denominator = densitySlope * upstreamGasVolume + dt * conductance;
          bufferOffset = dt * conductance * (difference * densitySlope * upstreamGasVolume + dt * inletGasRate)
              / denominator;
          bufferSlope = dt * conductance * densitySlope * upstreamGasVolume / denominator;
          if (bufferReturnLimited) {
            // the inlet cell cannot return more gas than it holds: fix the return and drop its pressure response
            bufferSlope = 0.0;
            bufferOffset = -availableInletGas(dt);
          }
          storage += bufferSlope / (gasDensity[i] * cellVolume);
          source += bufferOffset / (gasDensity[i] * cellVolume);
        } else {
          source += dt * inletGasRate / gasDensity[i] / cellVolume;
        }
      }
      if (i == gasLiftCell) {
        source += dt * gasLiftRate / gasDensity[i] / cellVolume;
      }
      double factor = dt / dx[i];
      double leftCoefficient = 0.0;
      double leftFlow = 0.0;
      if (i > 0) {
        double gasVolume = gasDonor(i, newGasVelocity[i]) / gasDensity[i];
        double liquidVolume = oilDonor(i, newLiquidVelocity[i]) / oilDensity[i]
            + waterDonor(i, newLiquidVelocity[i]) / waterDensity[i];
        double difference = pressure[i] - pressure[i - 1];
        leftCoefficient = factor * (gasVolume * gasSlope[i] + liquidVolume * liquidSlope[i]);
        leftFlow = factor * (gasVolume * (gasOffset[i] - gasSlope[i] * difference)
            + liquidVolume * (liquidOffset[i] - liquidSlope[i] * difference));
      }
      int face = i + 1;
      double gasVolume = gasDonor(face, newGasVelocity[face]) / gasDensity[i];
      double liquidVolume = oilDonor(face, newLiquidVelocity[face]) / oilDensity[i]
          + waterDonor(face, newLiquidVelocity[face]) / waterDensity[i];
      double difference = (face == n ? outletPressure : pressure[face]) - pressure[i];
      double rightCoefficient = factor * (gasVolume * gasSlope[face] + liquidVolume * liquidSlope[face]);
      double rightFlow = factor * (gasVolume * (gasOffset[face] - gasSlope[face] * difference)
          + liquidVolume * (liquidOffset[face] - liquidSlope[face] * difference));
      diagonal[i] = storage + leftCoefficient + rightCoefficient;
      lower[i] = -leftCoefficient;
      upper[i] = i < n - 1 ? -rightCoefficient : 0.0;
      rightHandSide[i] = (occupied - 1.0) * volumeErrorFeedback + source - rightFlow + leftFlow;
    }
    for (int i = 1; i < n; i++) {
      double multiplier = lower[i] / diagonal[i - 1];
      diagonal[i] -= multiplier * upper[i - 1];
      rightHandSide[i] -= multiplier * rightHandSide[i - 1];
    }
    pressureChange[n - 1] = rightHandSide[n - 1] / diagonal[n - 1];
    for (int i = n - 2; i >= 0; i--) {
      pressureChange[i] = (rightHandSide[i] - upper[i] * pressureChange[i + 1]) / diagonal[i];
    }
  }

  /**
   * Gas mass that the inlet cell can return to the upstream gas volume in one step.
   *
   * @param dt time step in s
   * @return gas mass in kg held by the inlet cell after the gas that leaves it downstream
   */
  private double availableInletGas(double dt) {
    double leaving = dt / dx[0] * Math.max(gasDonor(1, newGasVelocity[1]) * newGasVelocity[1], 0.0);
    return Math.max(gasMass[0] - leaving, 0.0) * area * dx[0];
  }

  /**
   * Evaluate the face velocities with the new pressures.
   *
   * <p>
   * A phase that is absent on both sides of a face takes the velocity of the other phase, so a ghost velocity can
   * neither grow without bound nor limit the time step.
   * </p>
   *
   * @return true if any velocity changed sign, which changes its donor cell
   */
  private boolean updateVelocitiesAndDetectReversal() {
    boolean reversed = false;
    for (int j = 1; j <= n; j++) {
      int left = j - 1;
      int right = Math.min(j, n - 1);
      double difference = (j == n ? outletPressure : pressure[j] + pressureChange[j])
          - (pressure[left] + pressureChange[left]);
      double gas = gasOffset[j] - gasSlope[j] * difference;
      double liquid = liquidOffset[j] - liquidSlope[j] * difference;
      if (Math.max(voidFraction[left], voidFraction[right]) < ABSENT_FRACTION) {
        gas = liquid;
      }
      if (Math.max(liquidHoldup[left], liquidHoldup[right]) < ABSENT_FRACTION) {
        liquid = gas;
      }
      if ((gas >= 0.0) != (newGasVelocity[j] >= 0.0) || (liquid >= 0.0) != (newLiquidVelocity[j] >= 0.0)) {
        reversed = true;
      }
      newGasVelocity[j] = gas;
      newLiquidVelocity[j] = liquid;
    }
    return reversed;
  }

  /**
   * Scale down the fluxes that leave a cell when together they would remove more of a phase than the cell holds.
   *
   * <p>
   * Every face flux leaves exactly one cell, so the scaling keeps the phase conserved. It acts on trace amounts of a
   * phase whose velocity exceeds the Courant limit of the step and on steep fronts of the reconstructed face values.
   * </p>
   *
   * @param cell phase mass per pipe volume of every cell in kg/m3
   * @param flux phase mass flux at every face in kg/(m2 s); scaled in place
   * @param dt time step in s
   */
  private void limitOutflow(double[] cell, double[] flux, double dt) {
    for (int i = 0; i < n; i++) {
      double leaving = dt / dx[i] * (Math.max(flux[i + 1], 0.0) + Math.max(-flux[i], 0.0));
      if (leaving > cell[i]) {
        double scale = leaving > 0.0 ? Math.max(cell[i], 0.0) / leaving : 0.0;
        if (flux[i + 1] > 0.0) {
          flux[i + 1] *= scale;
        }
        if (flux[i] < 0.0) {
          flux[i] *= scale;
        }
      }
    }
  }

  /**
   * Move the phase masses with the face fluxes, add the sources and update the pressures.
   *
   * <p>
   * The new masses are computed first. If a phase mass of a cell would still become negative by more than round-off,
   * nothing is changed and the step is rejected.
   * </p>
   *
   * @param dt time step in s
   * @return true if the masses were moved; false if the step must be repeated with a shorter step
   */
  private boolean transportMasses(double dt) {
    gasFlux[0] = 0.0;
    oilFlux[0] = 0.0;
    waterFlux[0] = 0.0;
    for (int j = 1; j <= n; j++) {
      gasFlux[j] = gasDonor(j, newGasVelocity[j]) * newGasVelocity[j];
      oilFlux[j] = oilDonor(j, newLiquidVelocity[j]) * newLiquidVelocity[j];
      waterFlux[j] = waterDonor(j, newLiquidVelocity[j]) * newLiquidVelocity[j];
    }
    limitOutflow(gasMass, gasFlux, dt);
    limitOutflow(oilMass, oilFlux, dt);
    limitOutflow(waterMass, waterFlux, dt);
    double gasIn = dt * inletGasRate;
    if (upstreamGasVolume > 0.0) {
      gasIn = Math.max(bufferOffset - bufferSlope * pressureChange[0],
          -(gasMass[0] - dt / dx[0] * Math.max(gasFlux[1], 0.0)) * area * dx[0]);
    }
    for (int i = 0; i < n; i++) {
      double cellVolume = area * dx[i];
      double factor = dt / dx[i];
      double gas = gasMass[i] - factor * (gasFlux[i + 1] - gasFlux[i]);
      double oil = oilMass[i] - factor * (oilFlux[i + 1] - oilFlux[i]);
      double water = waterMass[i] - factor * (waterFlux[i + 1] - waterFlux[i]);
      if (i == 0) {
        gas += gasIn / cellVolume;
        oil += dt * inletOilRate / cellVolume;
        water += dt * inletWaterRate / cellVolume;
      }
      if (i == gasLiftCell) {
        gas += dt * gasLiftRate / cellVolume;
      }
      if (gas < -NEGATIVE_MASS_TOLERANCE * gasDensity[i] || oil < -NEGATIVE_MASS_TOLERANCE * oilDensity[i]
          || water < -NEGATIVE_MASS_TOLERANCE * waterDensity[i]) {
        return reject("a phase mass of cell " + i + " would become negative");
      }
      newGasMass[i] = gas;
      newOilMass[i] = oil;
      newWaterMass[i] = water;
    }
    if (upstreamGasVolume > 0.0) {
      upstreamGasMass += dt * inletGasRate - gasIn;
      upstreamGasPressure = fluid.pressureAtGasDensity(upstreamGasMass / upstreamGasVolume);
    }
    lastInletGasRate = gasIn / dt;
    double stepVolumeError = 0.0;
    for (int i = 0; i < n; i++) {
      double cellVolume = area * dx[i];
      gasMass[i] = newGasMass[i];
      oilMass[i] = newOilMass[i];
      waterMass[i] = newWaterMass[i];
      pressure[i] += pressureChange[i];
      if (gasMass[i] < 0.0) {
        clippedMassKg -= gasMass[i] * cellVolume;
        gasMass[i] = 0.0;
      }
      if (oilMass[i] < 0.0) {
        clippedMassKg -= oilMass[i] * cellVolume;
        oilMass[i] = 0.0;
      }
      if (waterMass[i] < 0.0) {
        clippedMassKg -= waterMass[i] * cellVolume;
        waterMass[i] = 0.0;
      }
      double occupied = gasMass[i] / fluid.gasDensity(pressure[i]) + oilMass[i] / fluid.oilDensity(pressure[i])
          + waterMass[i] / fluid.waterDensity(pressure[i]);
      stepVolumeError = Math.max(stepVolumeError, Math.abs(occupied - 1.0));
    }
    maximumVolumeError = Math.max(maximumVolumeError, stepVolumeError);
    lastOutletRate[GAS] = gasFlux[n] * area;
    lastOutletRate[OIL] = oilFlux[n] * area;
    lastOutletRate[WATER] = waterFlux[n] * area;
    cumulativeInletKg[GAS] += dt * inletGasRate;
    cumulativeInletKg[OIL] += dt * inletOilRate;
    cumulativeInletKg[WATER] += dt * inletWaterRate;
    cumulativeGasLiftKg += gasLiftCell >= 0 ? dt * gasLiftRate : 0.0;
    for (int phase = 0; phase < 3; phase++) {
      cumulativeOutletKg[phase] += dt * lastOutletRate[phase];
    }
    return true;
  }

  // ------------------------------------------------------------------ results

  /** @return pipe mesh */
  public SluggingPipeGeometry getGeometry() {
    return geometry;
  }

  /** @return phase properties */
  public SluggingFluidProperties getFluid() {
    return fluid;
  }

  /** @return simulated time in s */
  public double getTime() {
    return time;
  }

  /** @return number of accepted steps */
  public long getAcceptedSteps() {
    return acceptedSteps;
  }

  /** @return number of rejected and repeated steps */
  public long getRejectedSteps() {
    return rejectedSteps;
  }

  /** @return last accepted time step in s */
  public double getLastTimeStep() {
    return lastTimeStep;
  }

  /** @return largest deviation of the phase volume fractions of a cell from one, over all accepted steps */
  public double getMaximumVolumeError() {
    return maximumVolumeError;
  }

  /** @return mass added by clipping round-off undershoots of the phase masses to zero, in kg */
  public double getClippedMassKg() {
    return clippedMassKg;
  }

  /** @return absolute pressure of every cell in Pa */
  public double[] getPressureProfile() {
    return pressure.clone();
  }

  /** @return liquid volume fraction of every cell */
  public double[] getLiquidHoldupProfile() {
    return liquidHoldup.clone();
  }

  /** @return oil volume fraction of every cell */
  public double[] getOilHoldupProfile() {
    return oilHoldup.clone();
  }

  /** @return water volume fraction of every cell */
  public double[] getWaterHoldupProfile() {
    return waterHoldup.clone();
  }

  /** @return gas density of every cell in kg/m3 */
  public double[] getGasDensityProfile() {
    return gasDensity.clone();
  }

  /** @return oil density of every cell in kg/m3 */
  public double[] getOilDensityProfile() {
    return oilDensity.clone();
  }

  /** @return water density of every cell in kg/m3 */
  public double[] getWaterDensityProfile() {
    return waterDensity.clone();
  }

  /** @return gas velocity at every face in m/s, from the inlet face to the outlet face */
  public double[] getGasFaceVelocities() {
    return gasVelocity.clone();
  }

  /** @return liquid velocity at every face in m/s, from the inlet face to the outlet face */
  public double[] getLiquidFaceVelocities() {
    return liquidVelocity.clone();
  }

  /**
   * Gas, oil and water mass per pipe volume of every cell.
   *
   * @return array indexed by phase ({@link #GAS}, {@link #OIL}, {@link #WATER}) and cell, in kg/m3
   */
  public double[][] getPhaseMassConcentrations() {
    return new double[][] {gasMass.clone(), oilMass.clone(), waterMass.clone()};
  }

  /**
   * Pressure of one cell.
   *
   * @param cell cell index
   * @return absolute pressure in Pa
   */
  public double getPressure(int cell) {
    return pressure[cell];
  }

  /**
   * Liquid holdup of one cell.
   *
   * @param cell cell index
   * @return liquid volume fraction
   */
  public double getLiquidHoldup(int cell) {
    return liquidHoldup[cell];
  }

  /**
   * Gas mass rate through one face during the last step.
   *
   * @param face face index, from one to the number of cells
   * @return gas mass rate in kg/s; positive toward the outlet
   */
  public double getGasMassRateAtFace(int face) {
    return gasFlux[face] * area;
  }

  /**
   * Liquid mass rate through one face during the last step.
   *
   * @param face face index, from one to the number of cells
   * @return oil plus water mass rate in kg/s; positive toward the outlet
   */
  public double getLiquidMassRateAtFace(int face) {
    return (oilFlux[face] + waterFlux[face]) * area;
  }

  /**
   * Mass rates leaving through the outlet during the last step.
   *
   * @return gas, oil and water mass rate in kg/s; a negative gas rate is gas returning from the separator
   */
  public double[] getOutletMassRates() {
    return lastOutletRate.clone();
  }

  /** @return gas, oil and water mass fed at the inlet since initialization, in kg */
  public double[] getCumulativeInletMassKg() {
    return cumulativeInletKg.clone();
  }

  /** @return gas, oil and water mass that left through the outlet since initialization, in kg */
  public double[] getCumulativeOutletMassKg() {
    return cumulativeOutletKg.clone();
  }

  /** @return lift gas injected since initialization, in kg */
  public double getCumulativeGasLiftMassKg() {
    return cumulativeGasLiftKg;
  }

  /** @return pressure of the upstream gas volume in Pa, or the inlet-cell pressure when there is none */
  public double getUpstreamGasPressure() {
    return upstreamGasVolume > 0.0 ? upstreamGasPressure : pressure[0];
  }

  /** @return gas mass in the upstream gas volume in kg */
  public double getUpstreamGasMassKg() {
    return upstreamGasMass;
  }

  /**
   * Mass of each phase in the pipe and the upstream gas volume.
   *
   * @return gas, oil and water mass in kg
   */
  public double[] getPhaseInventoriesKg() {
    double[] inventory = new double[3];
    for (int i = 0; i < n; i++) {
      double cellVolume = area * dx[i];
      inventory[GAS] += gasMass[i] * cellVolume;
      inventory[OIL] += oilMass[i] * cellVolume;
      inventory[WATER] += waterMass[i] * cellVolume;
    }
    inventory[GAS] += upstreamGasMass;
    return inventory;
  }

  /**
   * Mass-balance residual of each phase since initialization.
   *
   * <p>
   * The residual is the inventory now, minus the inventory at initialization, minus what was fed, plus what left. It is
   * zero to round-off unless negative masses had to be clipped.
   * </p>
   *
   * @return gas, oil and water residual in kg
   */
  public double[] getMassBalanceResidualsKg() {
    double[] inventory = getPhaseInventoriesKg();
    double[] residual = new double[3];
    for (int phase = 0; phase < 3; phase++) {
      residual[phase] = inventory[phase] - initialInventoryKg[phase] - cumulativeInletKg[phase]
          + cumulativeOutletKg[phase];
    }
    residual[GAS] -= cumulativeGasLiftKg;
    return residual;
  }

  /**
   * Length of liquid-filled pipe directly upstream of a cell.
   *
   * @param cell first cell that is not counted, normally the riser base
   * @return length in m of the unbroken run of cells upstream of it with a liquid holdup above 0.95
   */
  public double getLiquidPenetrationLength(int cell) {
    double length = 0.0;
    for (int i = Math.min(cell, n) - 1; i >= 0; i--) {
      if (liquidHoldup[i] <= 0.95) {
        break;
      }
      length += dx[i];
    }
    return length;
  }

  /**
   * Flow regime of every cell, for reporting.
   *
   * <p>
   * The solver blends its closures continuously; this names the dominant one.
   * </p>
   *
   * @return flow regime of every cell
   */
  public FlowRegime[] getFlowRegimeProfile() {
    FlowRegime[] regimes = new FlowRegime[n];
    for (int i = 0; i < n; i++) {
      if (voidFraction[i] < 1.0e-4) {
        regimes[i] = FlowRegime.SINGLE_PHASE_LIQUID;
      } else if (liquidHoldup[i] < 1.0e-4) {
        regimes[i] = FlowRegime.SINGLE_PHASE_GAS;
      } else if (stratifiedWeight[i] >= 0.5) {
        double slip = Math.abs(0.5 * (gasVelocity[i] + gasVelocity[i + 1] - liquidVelocity[i] - liquidVelocity[i + 1]));
        regimes[i] = slip > 3.0 ? FlowRegime.STRATIFIED_WAVY : FlowRegime.STRATIFIED_SMOOTH;
      } else if (annularWeight[i] >= 0.5) {
        regimes[i] = FlowRegime.ANNULAR;
      } else if (annularWeight[i] > 0.1) {
        regimes[i] = FlowRegime.CHURN;
      } else if (voidFraction[i] < 0.25) {
        regimes[i] = FlowRegime.BUBBLE;
      } else {
        regimes[i] = FlowRegime.SLUG;
      }
    }
    return regimes;
  }

  // ------------------------------------------------------------------ argument checks

  /**
   * Reject a value that is negative or not finite.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is negative or not finite
   */
  private static void requireNonNegative(double value, String name) {
    if (!(value >= 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be non-negative and finite");
    }
  }

  /**
   * Reject a value that is not positive and finite.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is not positive and finite
   */
  private static void requirePositive(double value, String name) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be positive and finite");
    }
  }

  /**
   * Reject a value outside zero to one.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is outside zero to one
   */
  private static void requireFraction(double value, String name) {
    if (!(value >= 0.0 && value <= 1.0)) {
      throw new IllegalArgumentException(name + " must be between zero and one");
    }
  }
}
