package neqsim.process.equipment.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.StreamInterface;

/**
 * Configuration factory for creating risers with standard geometry profiles.
 *
 * <p>
 * This class provides factory methods to create pipeline objects configured as risers with appropriate elevation
 * profiles for different riser types (SCR, flexible, lazy-wave, lazy-S, etc.).
 * </p>
 *
 * <p>
 * {@link #create(String, StreamInterface)} gives a {@link PipeBeggsAndBrills} with the right length and height, but one
 * average inclination. It has no low point. Use
 * {@link #createTwoFluidPipe(String, StreamInterface, double, double, double, double)} when the shape matters, for
 * example for severe slugging. {@link #getCentreline()} gives the same shape to other models.
 * </p>
 *
 * <p>
 * Example usage:
 * </p>
 *
 * <pre>
 * {@code
 * // Create a Steel Catenary Riser
 * PipeBeggsAndBrills riser = RiserConfiguration.createRiser(RiserType.STEEL_CATENARY_RISER, "Production Riser",
 *     inletStream, 500.0);
 * riser.run();
 *
 * // Create a lazy-wave riser with custom parameters
 * RiserConfiguration config = new RiserConfiguration(RiserType.LAZY_WAVE);
 * config.setWaterDepth(800.0);
 * config.setBuoyancyModuleDepth(400.0);
 * config.setTopAngle(12.0);
 * PipeBeggsAndBrills lazyWave = config.create("Lazy Wave Riser", inletStream);
 * }
 * </pre>
 *
 * @author ASMF
 * @version 1.0
 */
public class RiserConfiguration {

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(RiserConfiguration.class);

  /**
   * Types of risers with different geometry profiles.
   */
  public enum RiserType {
    /** Steel Catenary Riser - simple catenary from seabed to platform. */
    STEEL_CATENARY_RISER,
    /** Flexible riser - higher curvature tolerance. */
    FLEXIBLE_RISER,
    /** Top Tensioned Riser - vertical with top tension. */
    TOP_TENSIONED_RISER,
    /** Hybrid riser - jumper to buoy then rigid riser. */
    HYBRID_RISER,
    /** Lazy-wave configuration with buoyancy modules. */
    LAZY_WAVE,
    /** Steep-wave configuration. */
    STEEP_WAVE,
    /** Lazy-S: over a mid-water arch, with the lower end lying down on the seabed. */
    LAZY_S,
    /** Steep-S: over a mid-water arch, with the lower end rising steeply from a riser base. */
    STEEP_S,
    /** Free-standing hybrid riser. */
    FREE_STANDING,
    /** Simple vertical riser. */
    VERTICAL
  }

  /** Departure angle of the steep types when none has been set (degrees from horizontal). */
  private static final double DEFAULT_STEEP_DEPARTURE_ANGLE = 80.0;

  /** Default depth of the arch crest as a fraction of water depth. */
  private static final double DEFAULT_ARCH_DEPTH_FRACTION = 0.5;

  /** Default distance from the arch crest down to the sag low point as a fraction of water depth. */
  private static final double DEFAULT_SAG_BELOW_ARCH_FRACTION = 0.1;

  /** Default arch radius as a fraction of water depth. */
  private static final double DEFAULT_ARCH_RADIUS_FRACTION = 0.02;

  /** Upper end of the search for an inclination (rad). Just below vertical, where a catenary has no finite length. */
  private static final double STEEPEST_ANGLE = Math.toRadians(89.9999);

  /** Riser type configuration. */
  private RiserType riserType;

  /** Water depth in meters. */
  private double waterDepth = 500.0;

  /** Top hangoff angle from vertical in degrees. */
  private double topAngle = 10.0;

  /** Departure angle from seabed in degrees. */
  private double departureAngle = 15.0;

  /** True after the user has set the departure angle. */
  private boolean departureAngleSet = false;

  /** Depth of the arch crest below the hang-off in meters, or NaN for the default. */
  private double archDepth = Double.NaN;

  /** Radius of the mid-water arch in meters, or NaN for the default. */
  private double archRadius = Double.NaN;

  /** Depth of the sag low point below the hang-off in meters, or NaN for the default. */
  private double sagDepth = Double.NaN;

  /** Depth of buoyancy modules for lazy-wave (meters from surface). */
  private double buoyancyModuleDepth = 0.0;

  /** Length of buoyancy section for lazy-wave (meters). */
  private double buoyancyModuleLength = 100.0;

  /** Inner diameter in meters. */
  private double innerDiameter = 0.2;

  /** Number of sections for elevation profile. */
  private int numberOfSections = 50;

  /** Overall heat transfer coefficient W/(m²·K). */
  private double heatTransferCoefficient = 10.0;

  /** Ambient/seawater temperature in Celsius. */
  private double ambientTemperature = 4.0;

  /**
   * Default constructor with SCR type.
   */
  public RiserConfiguration() {
    this.riserType = RiserType.STEEL_CATENARY_RISER;
  }

  /**
   * Constructor with specified riser type.
   *
   * @param riserType the type of riser configuration
   */
  public RiserConfiguration(RiserType riserType) {
    this.riserType = riserType;
  }

  /**
   * Factory method to create a riser with default parameters.
   *
   * @param type the riser type
   * @param name equipment name
   * @param inlet inlet stream
   * @param waterDepth water depth in meters
   * @return configured PipeBeggsAndBrills as a riser
   */
  public static PipeBeggsAndBrills createRiser(RiserType type, String name, StreamInterface inlet, double waterDepth) {
    RiserConfiguration config = new RiserConfiguration(type);
    config.setWaterDepth(waterDepth);
    return config.create(name, inlet);
  }

  /**
   * Factory method to create a Steel Catenary Riser.
   *
   * @param name equipment name
   * @param inlet inlet stream
   * @param waterDepth water depth in meters
   * @return configured SCR
   */
  public static PipeBeggsAndBrills createSCR(String name, StreamInterface inlet, double waterDepth) {
    return createRiser(RiserType.STEEL_CATENARY_RISER, name, inlet, waterDepth);
  }

  /**
   * Factory method to create a Top Tensioned Riser (vertical).
   *
   * @param name equipment name
   * @param inlet inlet stream
   * @param waterDepth water depth in meters
   * @return configured TTR
   */
  public static PipeBeggsAndBrills createTTR(String name, StreamInterface inlet, double waterDepth) {
    return createRiser(RiserType.TOP_TENSIONED_RISER, name, inlet, waterDepth);
  }

  /**
   * Factory method to create a Lazy-Wave riser.
   *
   * @param name equipment name
   * @param inlet inlet stream
   * @param waterDepth water depth in meters
   * @param buoyancyDepth depth of buoyancy modules from surface
   * @return configured lazy-wave riser
   */
  public static PipeBeggsAndBrills createLazyWave(String name, StreamInterface inlet, double waterDepth,
      double buoyancyDepth) {
    RiserConfiguration config = new RiserConfiguration(RiserType.LAZY_WAVE);
    config.setWaterDepth(waterDepth);
    config.setBuoyancyModuleDepth(buoyancyDepth);
    return config.create(name, inlet);
  }

  /**
   * Factory method to create a Lazy-S riser.
   *
   * @param name equipment name
   * @param inlet inlet stream
   * @param waterDepth height from the lower end to the hang-off in meters
   * @param archDepth depth of the arch crest below the hang-off in meters
   * @param archRadius arch radius in meters
   * @param sagDepth depth of the low point between arch and hang-off, below the hang-off, in meters
   * @return configured lazy-S riser with one average inclination
   */
  public static PipeBeggsAndBrills createLazyS(String name, StreamInterface inlet, double waterDepth, double archDepth,
      double archRadius, double sagDepth) {
    return new RiserConfiguration(RiserType.LAZY_S).setWaterDepth(waterDepth).setArchDepth(archDepth)
        .setArchRadius(archRadius).setSagDepth(sagDepth).create(name, inlet);
  }

  /**
   * Take the type, depth, angles, bore and buoyancy section from a {@link Riser}, so that its centreline can be used.
   *
   * <p>
   * The centreline follows from the type, depth and angles, and goes up from the seabed. A length, an average angle or
   * a downward flow that was given to the riser is not taken over, and gives a warning.
   * </p>
   *
   * @param riser riser to copy from
   * @return new configuration
   */
  public static RiserConfiguration fromRiser(Riser riser) {
    if (!riser.isLengthFromType() || riser.isFlowingDownwards()) {
      logger.warn("Riser {}: the centreline does not use the given length of {} m or downward flow.", riser.getName(),
          riser.getLength());
    }
    RiserConfiguration config = new RiserConfiguration(RiserType.valueOf(riser.getRiserType().name()));
    config.setWaterDepth(riser.getWaterDepth());
    config.setTopAngle(riser.getTopAngle());
    config.setInnerDiameter(riser.getDiameter());
    config.setBuoyancyModuleDepth(riser.getBuoyancyModuleDepth());
    config.setBuoyancyModuleLength(riser.getBuoyancyModuleLength());
    config.setAmbientTemperature(riser.getSeawaterTemperature());
    // Riser does not tell its default angle from a given one. Leave the default, so that a steep wave stays steep.
    if (riser.getDepartureAngle() != config.departureAngle) {
      config.setDepartureAngle(riser.getDepartureAngle());
    }
    return config;
  }

  /**
   * Create a two-fluid pipe with the shape of this riser, without a flowline.
   *
   * @param name equipment name
   * @param inlet inlet stream
   * @return pipe with cells not longer than the riser length divided by {@link #getNumberOfSections()}
   */
  public TwoFluidPipe createTwoFluidPipe(String name, StreamInterface inlet) {
    if (numberOfSections < 2) {
      throw new IllegalArgumentException("A two-fluid pipe needs at least 2 sections, got " + numberOfSections);
    }
    RiserCentreline centreline = getCentreline();
    return createTwoFluidPipe(name, inlet, centreline.mesh(centreline.getLength() / numberOfSections));
  }

  /**
   * Create a two-fluid pipe with a straight flowline and this riser in one mesh.
   *
   * <p>
   * The mesh has a face at the riser base, at both ends and the crest of the arch, and at the sag low point. Length,
   * sections, face elevations and inner diameter are set. Heat transfer is not, because the severe-slugging mode is
   * isothermal: give the heat transfer coefficient and ambient temperature to the pipe when they are needed.
   * </p>
   *
   * @param name equipment name
   * @param inlet inlet stream
   * @param flowlineLength flowline length in meters
   * @param flowlineInclination flowline inclination in degrees from horizontal, negative when it descends to the riser
   * @param maximumFlowlineCellLength largest cell length in the flowline in meters
   * @param maximumRiserCellLength largest cell length in the riser in meters
   * @return configured pipe that has not been run
   */
  public TwoFluidPipe createTwoFluidPipe(String name, StreamInterface inlet, double flowlineLength,
      double flowlineInclination, double maximumFlowlineCellLength, double maximumRiserCellLength) {
    return createTwoFluidPipe(name, inlet, getCentreline().withFlowline(flowlineLength, flowlineInclination)
        .mesh(maximumFlowlineCellLength, maximumRiserCellLength));
  }

  /**
   * Create a two-fluid pipe on a mesh.
   *
   * @param name equipment name
   * @param inlet inlet stream
   * @param mesh cells of the line
   * @return configured pipe
   */
  private TwoFluidPipe createTwoFluidPipe(String name, StreamInterface inlet, RiserCentreline.Mesh mesh) {
    TwoFluidPipe pipe = new TwoFluidPipe(name, inlet);
    pipe.setDiameter(innerDiameter);
    mesh.applyTo(pipe);
    return pipe;
  }

  /**
   * Calculate the centreline from the lower end of the riser to the hang-off.
   *
   * <p>
   * The shape is that of a pipe hanging in still water, without bending stiffness and current:
   * </p>
   * <ul>
   * <li>Vertical and top-tensioned risers are straight.</li>
   * <li>Catenary and flexible risers are one catenary from the departure angle to the top angle.</li>
   * <li>S and wave risers are a catenary up to an arch, a circular arch, and a catenary from the arch through the sag
   * low point to the hang-off. Both catenaries have the same horizontal tension, as with an arch that is held by a
   * vertical tether. The line has no kink.</li>
   * </ul>
   *
   * <p>
   * The length follows from the shape, and can differ from {@link #calculateRiserLength()}, which is a rough factor on
   * water depth for the types other than S. For a shape from a structural analysis, use
   * {@link RiserCentreline#fromPoints(double[], double[])}.
   * </p>
   *
   * @return centreline of the riser
   * @throws IllegalArgumentException if the dimensions do not give a riser of this type
   * @throws UnsupportedOperationException for hybrid and free-standing risers, which have no dimensions for the buoy
   * and the jumpers
   */
  public RiserCentreline getCentreline() {
    requirePositive("Water depth", waterDepth);
    List<RiserCentreline.Leg> legs = new ArrayList<>();
    switch (riserType) {
    case TOP_TENSIONED_RISER:
    case VERTICAL:
      legs.add(new RiserCentreline.StraightLeg("vertical riser", waterDepth, Math.PI / 2.0));
      break;
    case STEEL_CATENARY_RISER:
    case FLEXIBLE_RISER:
      legs.add(hangingCatenary());
      break;
    case LAZY_S:
    case STEEP_S:
    case LAZY_WAVE:
    case STEEP_WAVE:
      legs.addAll(archedLegs());
      break;
    default:
      throw new UnsupportedOperationException("No centreline is available for " + riserType
          + ": give the points of the buoy and jumpers to RiserCentreline.fromPoints");
    }
    return new RiserCentreline(legs, 0);
  }

  /**
   * Calculate the catenary from the seabed to the hang-off. Its height is the catenary parameter times the difference
   * in secant between the two end angles, which gives the parameter.
   *
   * @return single leg of a catenary riser
   */
  private RiserCentreline.Leg hangingCatenary() {
    double start = departureAngleRadians();
    double end = topInclinationRadians();
    if (!(start < end)) {
      throw new IllegalArgumentException("A catenary riser must be steeper at the top than at the seabed: departure "
          + "angle " + Math.toDegrees(start) + " and top inclination " + Math.toDegrees(end) + " degrees");
    }
    return new RiserCentreline.CatenaryLeg("catenary", waterDepth / (secant(end) - secant(start)), start, end);
  }

  /**
   * Calculate the legs of an S or wave riser.
   *
   * <p>
   * The sag depth and the top angle give the catenary parameter of the upper part. That parameter also holds for the
   * lower part. What is left are the two inclinations where the pipe meets the arch. Each of them follows from one
   * height, which grows steadily with the angle, so bisection always finds it.
   * </p>
   *
   * @return legs from the seabed to the hang-off, split at the crest and at the low point
   */
  private List<RiserCentreline.Leg> archedLegs() {
    double crestDepth = getArchDepth();
    double lowPointDepth = getSagDepth();
    requirePositive("Arch depth", crestDepth);
    if (!(crestDepth < lowPointDepth && lowPointDepth < waterDepth)) {
      throw new IllegalArgumentException("The sag must be below the arch and above the lower end: arch depth "
          + crestDepth + " m, sag depth " + lowPointDepth + " m, water depth " + waterDepth + " m");
    }
    double start = departureAngleRadians();
    double top = topInclinationRadians();
    double parameter = lowPointDepth / (secant(top) - 1.0);
    double radius = isWaveType() ? radiusOfBuoyancySection(parameter, start) : getArchRadius();
    requirePositive("Arch radius", radius);

    double rising = angleAtArch(waterDepth - crestDepth, parameter, radius, start);
    double falling = angleAtArch(lowPointDepth - crestDepth, parameter, radius, 0.0);
    List<RiserCentreline.Leg> legs = new ArrayList<>();
    legs.add(new RiserCentreline.CatenaryLeg("lower catenary", parameter, start, rising));
    legs.add(new RiserCentreline.ArchLeg("arch to crest", radius, rising, 0.0));
    legs.add(new RiserCentreline.ArchLeg("arch from crest", radius, 0.0, -falling));
    legs.add(new RiserCentreline.CatenaryLeg("arch to sag", parameter, -falling, 0.0));
    legs.add(new RiserCentreline.CatenaryLeg("sag to hang-off", parameter, 0.0, top));
    return legs;
  }

  /**
   * Find the inclination where a catenary meets the arch without a kink. The catenary rises from {@code start} to that
   * inclination, and the arch continues to its crest.
   *
   * @param height height from the start of the catenary to the crest in meters
   * @param parameter catenary parameter in meters
   * @param radius arch radius in meters
   * @param start inclination at the start of the catenary in radians
   * @return inclination at the arch in radians
   */
  private static double angleAtArch(double height, double parameter, double radius, double start) {
    DoubleUnaryOperator crestHeight = angle -> parameter * (secant(angle) - secant(start))
        + radius * (1.0 - Math.cos(angle));
    if (crestHeight.applyAsDouble(start) >= height) {
      throw new IllegalArgumentException("An arch radius of " + radius + " m is too large for a crest " + height
          + " m above the lower end and a departure angle of " + Math.toDegrees(start) + " degrees");
    }
    return solveIncreasing(crestHeight, height, start, STEEPEST_ANGLE);
  }

  /**
   * Find the radius that gives the arch of a wave riser the length of the buoyancy section.
   *
   * @param parameter catenary parameter in meters
   * @param start departure angle in radians
   * @return arch radius in meters
   */
  private double radiusOfBuoyancySection(double parameter, double start) {
    requirePositive("Buoyancy module length", buoyancyModuleLength);
    double lowerHeight = waterDepth - getArchDepth();
    double upperHeight = getSagDepth() - getArchDepth();
    DoubleUnaryOperator archLength = radius -> radius
        * (angleAtArch(lowerHeight, parameter, radius, start) + angleAtArch(upperHeight, parameter, radius, 0.0));
    // Above this radius the arch alone is higher than the crest. Stay just below it.
    double largest = (1.0 - 1.0e-9) * lowerHeight / Math.max(1.0 - Math.cos(start), 1.0e-6);
    if (archLength.applyAsDouble(largest) < buoyancyModuleLength) {
      throw new IllegalArgumentException("A buoyancy section of " + buoyancyModuleLength + " m is too long for an arch "
          + lowerHeight + " m above the lower end");
    }
    return solveIncreasing(archLength, buoyancyModuleLength, 1.0e-9 * largest, largest);
  }

  /**
   * Solve an equation with a continuous function that grows from below to above the target, by bisection.
   *
   * @param function function to solve
   * @param target wanted function value
   * @param lower argument with a value not above the target
   * @param upper argument with a value not below the target
   * @return argument that gives the target, to the last digits
   */
  private static double solveIncreasing(DoubleUnaryOperator function, double target, double lower, double upper) {
    double low = lower;
    double high = upper;
    double middle = 0.5 * (low + high);
    while (middle > low && middle < high) {
      if (function.applyAsDouble(middle) < target) {
        low = middle;
      } else {
        high = middle;
      }
      middle = 0.5 * (low + high);
    }
    return middle;
  }

  /**
   * Calculate the secant of an angle.
   *
   * @param angle angle in radians
   * @return one divided by the cosine
   */
  private static double secant(double angle) {
    return 1.0 / Math.cos(angle);
  }

  /**
   * Check the departure angle and convert it. The steep types use 80 degrees when no angle has been set.
   *
   * @return departure angle from horizontal in radians
   */
  private double departureAngleRadians() {
    boolean steep = riserType == RiserType.STEEP_S || riserType == RiserType.STEEP_WAVE;
    double angle = steep && !departureAngleSet ? DEFAULT_STEEP_DEPARTURE_ANGLE : departureAngle;
    if (!(angle >= 0.0 && angle < 90.0)) {
      throw new IllegalArgumentException("Departure angle must be from 0 to below 90 degrees, got " + angle);
    }
    return Math.toRadians(angle);
  }

  /**
   * Check the top angle and convert it to an inclination from horizontal.
   *
   * @return inclination at the hang-off in radians
   */
  private double topInclinationRadians() {
    if (!(topAngle > 0.0 && topAngle < 90.0)) {
      throw new IllegalArgumentException(
          "Top angle must be between 0 and 90 degrees from vertical for a hanging riser, got " + topAngle);
    }
    return Math.toRadians(90.0 - topAngle);
  }

  /**
   * Check whether distributed buoyancy carries the arch.
   *
   * @return true for the lazy-wave and steep-wave types
   */
  private boolean isWaveType() {
    return riserType == RiserType.LAZY_WAVE || riserType == RiserType.STEEP_WAVE;
  }

  /**
   * Check whether the riser lies over a mid-water arch.
   *
   * @return true for the lazy-S and steep-S types
   */
  private boolean isSType() {
    return riserType == RiserType.LAZY_S || riserType == RiserType.STEEP_S;
  }

  /**
   * Refuse a dimension that is not finite and positive.
   *
   * @param description name of the dimension
   * @param value value in meters
   */
  private static void requirePositive(String description, double value) {
    if (!(value > 0.0) || !Double.isFinite(value)) {
      throw new IllegalArgumentException(description + " must be finite and positive, got " + value + " m");
    }
  }

  /**
   * Create a riser using the current configuration.
   *
   * @param name equipment name
   * @param inlet inlet stream
   * @return configured pipe as riser
   */
  public PipeBeggsAndBrills create(String name, StreamInterface inlet) {
    PipeBeggsAndBrills riser = new PipeBeggsAndBrills(name, inlet);

    // Configure geometry based on riser type
    switch (riserType) {
    case STEEL_CATENARY_RISER:
      configureSCR(riser);
      break;
    case FLEXIBLE_RISER:
      configureFlexible(riser);
      break;
    case TOP_TENSIONED_RISER:
      configureTTR(riser);
      break;
    case LAZY_WAVE:
      configureLazyWave(riser);
      break;
    case STEEP_WAVE:
      configureSteepWave(riser);
      break;
    case LAZY_S:
    case STEEP_S:
      configureS(riser);
      break;
    case HYBRID_RISER:
      configureHybrid(riser);
      break;
    case FREE_STANDING:
      configureFreeStanding(riser);
      break;
    case VERTICAL:
      configureVertical(riser);
      break;
    default:
      configureSCR(riser);
    }

    // Set common parameters
    riser.setDiameter(innerDiameter);
    riser.setConstantSurfaceTemperature(ambientTemperature, "C");

    return riser;
  }

  /**
   * Configure as Steel Catenary Riser.
   *
   * <p>
   * Catenary profile from seabed touchdown to platform hangoff. The catenary adds approximately 10-20% to the vertical
   * depth for arc length.
   * </p>
   *
   * @param riser the pipe to configure
   */
  private void configureSCR(PipeBeggsAndBrills riser) {
    double theta = Math.toRadians(topAngle);
    double phi = Math.toRadians(departureAngle);

    // Catenary length is longer than vertical depth
    double lengthFactor = 1.0 + 0.5 * (Math.sin(theta) + Math.sin(phi));
    double length = waterDepth * lengthFactor;
    riser.setLength(length);

    // Set total elevation change (positive = upward)
    riser.setElevation(waterDepth);

    // Calculate average angle based on catenary geometry
    double avgAngle = Math.toDegrees(Math.asin(waterDepth / length));
    riser.setAngle(avgAngle);
  }

  /**
   * Configure as Flexible Riser.
   *
   * <p>
   * Similar to SCR but with tighter bend radius capability.
   * </p>
   *
   * @param riser the pipe to configure
   */
  private void configureFlexible(PipeBeggsAndBrills riser) {
    // Flexible risers can have tighter bends
    double length = waterDepth * 1.3;
    riser.setLength(length);
    riser.setElevation(waterDepth);

    double avgAngle = Math.toDegrees(Math.asin(waterDepth / length));
    riser.setAngle(avgAngle);
  }

  /**
   * Configure as Top Tensioned Riser (vertical).
   *
   * @param riser the pipe to configure
   */
  private void configureTTR(PipeBeggsAndBrills riser) {
    riser.setLength(waterDepth);
    riser.setElevation(waterDepth);
    riser.setAngle(90.0); // Vertical
  }

  /**
   * Configure as Lazy-Wave riser.
   *
   * <p>
   * Profile: Seabed → Sag bend → Buoyancy section (rise) → Hog bend → Platform. Lazy-wave configuration reduces dynamic
   * loads on the touchdown point.
   * </p>
   *
   * @param riser the pipe to configure
   */
  private void configureLazyWave(PipeBeggsAndBrills riser) {
    // Lazy-wave is longer due to the wave shape
    double length = waterDepth * 1.8;
    riser.setLength(length);
    riser.setElevation(waterDepth);

    // Average angle for lazy-wave
    double avgAngle = Math.toDegrees(Math.asin(waterDepth / length));
    riser.setAngle(avgAngle);
  }

  /**
   * Configure as Steep-Wave riser.
   *
   * <p>
   * Similar to lazy-wave but with steeper angles. Used in deeper water.
   * </p>
   *
   * @param riser the pipe to configure
   */
  private void configureSteepWave(PipeBeggsAndBrills riser) {
    double length = waterDepth * 1.5;
    riser.setLength(length);
    riser.setElevation(waterDepth);

    double avgAngle = Math.toDegrees(Math.asin(waterDepth / length));
    riser.setAngle(avgAngle);
  }

  /**
   * Configure as Lazy-S or Steep-S riser with the length of its centreline and one average inclination.
   *
   * @param riser the pipe to configure
   */
  private void configureS(PipeBeggsAndBrills riser) {
    double length = getCentreline().getLength();
    riser.setLength(length);
    riser.setElevation(waterDepth);
    riser.setAngle(Math.toDegrees(Math.asin(waterDepth / length)));
  }

  /**
   * Configure as Hybrid Riser.
   *
   * <p>
   * Hybrid: Subsea jumper → Riser base → Vertical riser to buoy → Flexible jumper to platform.
   * </p>
   *
   * @param riser the pipe to configure
   */
  private void configureHybrid(PipeBeggsAndBrills riser) {
    double length = waterDepth * 1.4;
    riser.setLength(length);
    riser.setElevation(waterDepth);

    double avgAngle = Math.toDegrees(Math.asin(waterDepth / length));
    riser.setAngle(avgAngle);
  }

  /**
   * Configure as Free-Standing Hybrid Riser.
   *
   * @param riser the pipe to configure
   */
  private void configureFreeStanding(PipeBeggsAndBrills riser) {
    double length = waterDepth * 1.2;
    riser.setLength(length);
    riser.setElevation(waterDepth);

    double avgAngle = Math.toDegrees(Math.asin(waterDepth / length));
    riser.setAngle(avgAngle);
  }

  /**
   * Configure as simple vertical riser.
   *
   * @param riser the pipe to configure
   */
  private void configureVertical(PipeBeggsAndBrills riser) {
    riser.setLength(waterDepth);
    riser.setElevation(waterDepth);
    riser.setAngle(90.0); // Vertical
  }

  // ============ Getters and Setters ============

  /**
   * Get the riser type.
   *
   * @return riser type enum
   */
  public RiserType getRiserType() {
    return riserType;
  }

  /**
   * Set the riser type.
   *
   * @param riserType type of riser
   * @return this configuration for chaining
   */
  public RiserConfiguration setRiserType(RiserType riserType) {
    this.riserType = riserType;
    return this;
  }

  /**
   * Get water depth in meters.
   *
   * @return water depth
   */
  public double getWaterDepth() {
    return waterDepth;
  }

  /**
   * Set water depth.
   *
   * @param waterDepth depth in meters
   * @return this configuration for chaining
   */
  public RiserConfiguration setWaterDepth(double waterDepth) {
    this.waterDepth = waterDepth;
    return this;
  }

  /**
   * Get top hangoff angle.
   *
   * @return angle in degrees from vertical
   */
  public double getTopAngle() {
    return topAngle;
  }

  /**
   * Set top hangoff angle.
   *
   * @param topAngle angle in degrees from vertical
   * @return this configuration for chaining
   */
  public RiserConfiguration setTopAngle(double topAngle) {
    this.topAngle = topAngle;
    return this;
  }

  /**
   * Get departure angle from seabed.
   *
   * @return angle in degrees
   */
  public double getDepartureAngle() {
    return departureAngle;
  }

  /**
   * Set departure angle from seabed.
   *
   * @param departureAngle angle in degrees
   * @return this configuration for chaining
   */
  public RiserConfiguration setDepartureAngle(double departureAngle) {
    this.departureAngle = departureAngle;
    this.departureAngleSet = true;
    return this;
  }

  /**
   * Get the depth of the arch crest. For the wave types this is the buoyancy module depth.
   *
   * @return depth below the hang-off in meters, half the water depth when none has been set
   */
  public double getArchDepth() {
    double depth = isWaveType() && buoyancyModuleDepth != 0.0 ? buoyancyModuleDepth : archDepth;
    return Double.isNaN(depth) ? DEFAULT_ARCH_DEPTH_FRACTION * waterDepth : depth;
  }

  /**
   * Set the depth of the arch crest of an S or wave riser. For the wave types, a buoyancy module depth goes first.
   *
   * @param archDepth depth below the hang-off in meters
   * @return this configuration for chaining
   */
  public RiserConfiguration setArchDepth(double archDepth) {
    requirePositive("Arch depth", archDepth);
    this.archDepth = archDepth;
    return this;
  }

  /**
   * Get the radius of the mid-water arch of an S riser.
   *
   * @return radius of the pipe centreline in meters, 2 % of water depth when none has been set
   */
  public double getArchRadius() {
    return Double.isNaN(archRadius) ? DEFAULT_ARCH_RADIUS_FRACTION * waterDepth : archRadius;
  }

  /**
   * Set the radius of the mid-water arch of an S riser. The wave types get their radius from the length of the buoyancy
   * section instead.
   *
   * @param archRadius radius of the pipe centreline in meters
   * @return this configuration for chaining
   */
  public RiserConfiguration setArchRadius(double archRadius) {
    requirePositive("Arch radius", archRadius);
    this.archRadius = archRadius;
    return this;
  }

  /**
   * Get the depth of the low point between the arch and the hang-off.
   *
   * @return depth below the hang-off in meters, 10 % of water depth below the arch when none has been set
   */
  public double getSagDepth() {
    return Double.isNaN(sagDepth) ? getArchDepth() + DEFAULT_SAG_BELOW_ARCH_FRACTION * waterDepth : sagDepth;
  }

  /**
   * Set the depth of the low point between the arch and the hang-off of an S or wave riser.
   *
   * @param sagDepth depth below the hang-off in meters, larger than the arch depth
   * @return this configuration for chaining
   */
  public RiserConfiguration setSagDepth(double sagDepth) {
    requirePositive("Sag depth", sagDepth);
    this.sagDepth = sagDepth;
    return this;
  }

  /**
   * Get buoyancy module depth.
   *
   * @return depth from surface in meters
   */
  public double getBuoyancyModuleDepth() {
    return buoyancyModuleDepth;
  }

  /**
   * Set buoyancy module depth for lazy-wave configuration.
   *
   * @param buoyancyModuleDepth depth from surface in meters
   * @return this configuration for chaining
   */
  public RiserConfiguration setBuoyancyModuleDepth(double buoyancyModuleDepth) {
    this.buoyancyModuleDepth = buoyancyModuleDepth;
    return this;
  }

  /**
   * Get buoyancy module length.
   *
   * @return length in meters
   */
  public double getBuoyancyModuleLength() {
    return buoyancyModuleLength;
  }

  /**
   * Set buoyancy module length.
   *
   * @param buoyancyModuleLength length in meters
   * @return this configuration for chaining
   */
  public RiserConfiguration setBuoyancyModuleLength(double buoyancyModuleLength) {
    this.buoyancyModuleLength = buoyancyModuleLength;
    return this;
  }

  /**
   * Get inner diameter.
   *
   * @return diameter in meters
   */
  public double getInnerDiameter() {
    return innerDiameter;
  }

  /**
   * Set inner diameter.
   *
   * @param innerDiameter diameter in meters
   * @return this configuration for chaining
   */
  public RiserConfiguration setInnerDiameter(double innerDiameter) {
    this.innerDiameter = innerDiameter;
    return this;
  }

  /**
   * Set inner diameter with unit.
   *
   * @param innerDiameter diameter value
   * @param unit unit (m, mm, inch, in)
   * @return this configuration for chaining
   */
  public RiserConfiguration setInnerDiameter(double innerDiameter, String unit) {
    if (unit.equalsIgnoreCase("mm")) {
      this.innerDiameter = innerDiameter / 1000.0;
    } else if (unit.equalsIgnoreCase("inch") || unit.equalsIgnoreCase("in")) {
      this.innerDiameter = innerDiameter * 0.0254;
    } else {
      this.innerDiameter = innerDiameter;
    }
    return this;
  }

  /**
   * Get number of sections for profile.
   *
   * @return number of sections
   */
  public int getNumberOfSections() {
    return numberOfSections;
  }

  /**
   * Set number of sections for elevation profile.
   *
   * @param numberOfSections number of sections (more = smoother profile)
   * @return this configuration for chaining
   */
  public RiserConfiguration setNumberOfSections(int numberOfSections) {
    this.numberOfSections = numberOfSections;
    return this;
  }

  /**
   * Get heat transfer coefficient.
   *
   * @return U-value in W/(m²·K)
   */
  public double getHeatTransferCoefficient() {
    return heatTransferCoefficient;
  }

  /**
   * Set overall heat transfer coefficient.
   *
   * @param heatTransferCoefficient U-value in W/(m²·K)
   * @return this configuration for chaining
   */
  public RiserConfiguration setHeatTransferCoefficient(double heatTransferCoefficient) {
    this.heatTransferCoefficient = heatTransferCoefficient;
    return this;
  }

  /**
   * Get ambient temperature.
   *
   * @return temperature in Celsius
   */
  public double getAmbientTemperature() {
    return ambientTemperature;
  }

  /**
   * Set ambient/seawater temperature.
   *
   * @param ambientTemperature temperature in Celsius
   * @return this configuration for chaining
   */
  public RiserConfiguration setAmbientTemperature(double ambientTemperature) {
    this.ambientTemperature = ambientTemperature;
    return this;
  }

  /**
   * Calculate the total riser length based on configuration: the length of the centreline for the S types, and a rough
   * factor on water depth for the other types.
   *
   * @return estimated riser length in meters
   */
  public double calculateRiserLength() {
    switch (riserType) {
    case STEEL_CATENARY_RISER:
      return waterDepth * 1.15;
    case FLEXIBLE_RISER:
      return waterDepth * 1.3;
    case TOP_TENSIONED_RISER:
    case VERTICAL:
      return waterDepth;
    case LAZY_WAVE:
      return waterDepth * 1.8;
    case STEEP_WAVE:
      return waterDepth * 1.5;
    case LAZY_S:
    case STEEP_S:
      return getCentreline().getLength();
    case HYBRID_RISER:
      return waterDepth * 1.4;
    case FREE_STANDING:
      return waterDepth * 1.2;
    default:
      return waterDepth * 1.15;
    }
  }

  /**
   * Get a description of the riser configuration.
   *
   * @return description string
   */
  public String getDescription() {
    StringBuilder sb = new StringBuilder();
    sb.append("Riser Configuration: ").append(riserType.name()).append("\n");
    sb.append("  Water depth: ").append(waterDepth).append(" m\n");
    sb.append("  Estimated length: ").append(String.format("%.1f", calculateRiserLength())).append(" m\n");
    sb.append("  Inner diameter: ").append(innerDiameter * 1000).append(" mm\n");
    sb.append("  Sections: ").append(numberOfSections).append("\n");

    if (riserType == RiserType.STEEL_CATENARY_RISER) {
      sb.append("  Top angle: ").append(topAngle).append("°\n");
      sb.append("  Departure angle: ").append(departureAngle).append("°\n");
    } else if (riserType == RiserType.LAZY_WAVE) {
      sb.append("  Buoyancy depth: ").append(buoyancyModuleDepth).append(" m\n");
      sb.append("  Buoyancy length: ").append(buoyancyModuleLength).append(" m\n");
    } else if (isSType()) {
      sb.append("  Arch depth: ").append(getArchDepth()).append(" m\n");
      sb.append("  Arch radius: ").append(getArchRadius()).append(" m\n");
      sb.append("  Sag depth: ").append(getSagDepth()).append(" m\n");
    }

    return sb.toString();
  }
}
