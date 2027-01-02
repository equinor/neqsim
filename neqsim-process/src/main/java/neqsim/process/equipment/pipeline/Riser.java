package neqsim.process.equipment.pipeline;

import java.util.Locale;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.pipeline.PipelineMechanicalDesign;
import neqsim.process.mechanicaldesign.pipeline.RiserMechanicalDesign;
import neqsim.util.exception.InvalidInputException;

/**
 * Riser equipment class for subsea and offshore applications.
 *
 * <p>
 * This class extends PipeBeggsAndBrills to provide riser-specific functionality including:
 * </p>
 * <ul>
 * <li>Riser configuration types (SCR, TTR, Lazy-Wave, Flexible, Hybrid)</li>
 * <li>Water depth and platform offset handling</li>
 * <li>Riser-specific mechanical design (top tension, VIV, fatigue)</li>
 * <li>Dynamic response parameters</li>
 * </ul>
 *
 * <h2>Riser Types</h2>
 * <p>
 * The class supports multiple riser configurations:
 * </p>
 * <ul>
 * <li><b>SCR (Steel Catenary Riser)</b>: Simple catenary from seabed to platform</li>
 * <li><b>TTR (Top Tensioned Riser)</b>: Vertical riser with top tension</li>
 * <li><b>Lazy-Wave</b>: Catenary with buoyancy modules creating wave shape</li>
 * <li><b>Flexible</b>: Flexible pipe with higher curvature tolerance</li>
 * <li><b>Hybrid</b>: Combination of rigid and flexible sections</li>
 * </ul>
 *
 * <h2>Geometry</h2>
 * <p>
 * The height of the riser is the water depth (default 500 m), and the riser type gives the length of pipe for that
 * depth. The geometry methods of the other pipe classes have the same meaning here:
 * </p>
 * <ul>
 * <li>{@link #setElevation(double)} sets the water depth. A negative value is a riser with flow down to the
 * seabed.</li>
 * <li>{@link #setLength(double)} replaces the length from the riser type.</li>
 * <li>{@link #setAngle(double)} gives the average inclination, and with it the length, or the water depth if only the
 * length is known.</li>
 * </ul>
 * <p>
 * The order of the calls does not matter. A run stops with an error if the values contradict each other, for example a
 * length that is shorter than the water depth.
 * </p>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * // Create an SCR riser
 * Riser scr = new Riser("Production Riser", inletStream);
 * scr.setRiserType(Riser.RiserType.STEEL_CATENARY_RISER);
 * scr.setWaterDepth(800.0); // meters
 * scr.setTopAngle(12.0); // degrees from vertical
 * scr.setDiameter(0.254); // 10 inch ID
 * scr.run();
 *
 * // Get mechanical design
 * RiserMechanicalDesign design = (RiserMechanicalDesign) scr.getMechanicalDesign();
 * design.setMaxOperationPressure(100.0);
 * design.setMaterialGrade("X65");
 * design.setDesignStandardCode("DNV-OS-F101");
 * design.readDesignSpecifications();
 * design.calcDesign();
 *
 * // Get riser-specific results
 * double topTension = design.getCalculator().getTopTension();
 * double viv = design.getCalculator().getVIVResponse();
 * }</pre>
 *
 * @author ASMF
 * @version 1.0
 * @see neqsim.process.mechanicaldesign.pipeline.RiserMechanicalDesign
 * @see neqsim.process.mechanicaldesign.pipeline.RiserMechanicalDesignCalculator
 */
public class Riser extends PipeBeggsAndBrills {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(Riser.class);

  /** Largest accepted difference between the water depth and the height from length and angle, as a fraction. */
  private static final double HEIGHT_TOLERANCE = 0.01;

  /** Riser mechanical design. */
  private RiserMechanicalDesign riserMechanicalDesign;

  /**
   * Types of risers with different geometry profiles and mechanical characteristics.
   */
  public enum RiserType {
    /** Steel Catenary Riser - simple catenary from seabed to platform. */
    STEEL_CATENARY_RISER("SCR"),
    /** Flexible riser - higher curvature tolerance. */
    FLEXIBLE_RISER("Flexible"),
    /** Top Tensioned Riser - vertical with top tension. */
    TOP_TENSIONED_RISER("TTR"),
    /** Hybrid riser - jumper to buoy then rigid riser. */
    HYBRID_RISER("Hybrid"),
    /** Lazy-wave configuration with buoyancy modules. */
    LAZY_WAVE("Lazy-Wave"),
    /** Steep-wave configuration. */
    STEEP_WAVE("Steep-Wave"),
    /** Free-standing hybrid riser. */
    FREE_STANDING("FSHR"),
    /** Simple vertical riser. */
    VERTICAL("Vertical");

    private final String displayName;

    RiserType(String displayName) {
      this.displayName = displayName;
    }

    /**
     * Get display name for riser type.
     *
     * @return display name
     */
    public String getDisplayName() {
      return displayName;
    }
  }

  // ============ Riser Configuration ============
  /** Riser type. */
  private RiserType riserType = RiserType.STEEL_CATENARY_RISER;

  /** Water depth in meters. */
  private double waterDepth = 500.0;

  /** True when the water depth was given, and is not the default value. */
  private boolean waterDepthSpecified = false;

  /** Length of pipe given by the user in meters, or 0 when the riser type decides the length. */
  private double specifiedLength = 0.0;

  /** Average inclination given by the user in degrees from horizontal, or 0 when it follows from the geometry. */
  private double specifiedAngle = 0.0;

  /** Direction given with the elevation: 1 for upward flow, -1 for downward flow and 0 when not given. */
  private int elevationDirection = 0;

  /** Ensures that the warning about the default water depth is logged once per riser. */
  private transient boolean defaultDepthWarningLogged = false;

  /** Top hangoff angle from vertical in degrees. */
  private double topAngle = 10.0;

  /** Departure angle from seabed in degrees. */
  private double departureAngle = 15.0;

  /** Platform horizontal offset in meters. */
  private double platformOffset = 0.0;

  // ============ Lazy-Wave/Steep-Wave Configuration ============
  /** Depth of buoyancy modules for lazy-wave (meters from surface). */
  private double buoyancyModuleDepth = 0.0;

  /** Length of buoyancy section in meters. */
  private double buoyancyModuleLength = 100.0;

  /** Buoyancy per unit length in N/m (for lazy-wave). */
  private double buoyancyPerMeter = 0.0;

  // ============ TTR Configuration ============
  /** Applied top tension in kN. */
  private double appliedTopTension = 0.0;

  /** Tension variation range (heave) as fraction. */
  private double tensionVariationFactor = 0.1;

  // ============ Dynamic Response Parameters ============
  /** Significant wave height in meters. */
  private double significantWaveHeight = 2.0;

  /** Peak wave period in seconds. */
  private double peakWavePeriod = 8.0;

  /** Current velocity at surface in m/s. */
  private double currentVelocity = 0.5;

  /** Current velocity at seabed in m/s. */
  private double seabedCurrentVelocity = 0.2;

  /** Platform heave motion amplitude in meters. */
  private double platformHeaveAmplitude = 2.0;

  /** Platform heave period in seconds. */
  private double platformHeavePeriod = 10.0;

  // ============ Seabed and Environmental ============
  /** Seabed soil type. */
  private String soilType = "clay";

  /** Seabed friction coefficient. */
  private double seabedFriction = 0.3;

  /** Seawater temperature in Celsius. */
  private double seawaterTemperature = 4.0;

  /**
   * Default constructor.
   */
  public Riser() {
    super("riser");
    initializeDefaults();
  }

  /**
   * Constructor with name.
   *
   * @param name equipment name
   */
  public Riser(String name) {
    super(name);
    initializeDefaults();
  }

  /**
   * Constructor with name and inlet stream.
   *
   * @param name equipment name
   * @param inStream inlet stream
   */
  public Riser(String name, StreamInterface inStream) {
    super(name, inStream);
    initializeDefaults();
  }

  /**
   * Constructor with riser type, name and inlet stream.
   *
   * @param riserType the type of riser
   * @param name equipment name
   * @param inStream inlet stream
   */
  public Riser(RiserType riserType, String name, StreamInterface inStream) {
    super(name, inStream);
    this.riserType = riserType;
    initializeDefaults();
  }

  /**
   * Give a new riser the geometry of its type and the default seawater temperature.
   */
  private void initializeDefaults() {
    updateGeometryFromType();
    super.setConstantSurfaceTemperature(seawaterTemperature, "C");
  }

  // ============ Factory Methods ============

  /**
   * Create a Steel Catenary Riser.
   *
   * @param name equipment name
   * @param inStream inlet stream
   * @param waterDepth water depth in meters
   * @return configured SCR
   */
  public static Riser createSCR(String name, StreamInterface inStream, double waterDepth) {
    Riser riser = new Riser(RiserType.STEEL_CATENARY_RISER, name, inStream);
    riser.setWaterDepth(waterDepth);
    return riser;
  }

  /**
   * Create a Top Tensioned Riser.
   *
   * @param name equipment name
   * @param inStream inlet stream
   * @param waterDepth water depth in meters
   * @return configured TTR
   */
  public static Riser createTTR(String name, StreamInterface inStream, double waterDepth) {
    Riser riser = new Riser(RiserType.TOP_TENSIONED_RISER, name, inStream);
    riser.setWaterDepth(waterDepth);
    return riser;
  }

  /**
   * Create a Lazy-Wave riser.
   *
   * @param name equipment name
   * @param inStream inlet stream
   * @param waterDepth water depth in meters
   * @param buoyancyDepth depth of buoyancy modules from surface
   * @return configured lazy-wave riser
   */
  public static Riser createLazyWave(String name, StreamInterface inStream, double waterDepth, double buoyancyDepth) {
    Riser riser = new Riser(RiserType.LAZY_WAVE, name, inStream);
    riser.setWaterDepth(waterDepth);
    riser.setBuoyancyModuleDepth(buoyancyDepth);
    return riser;
  }

  /**
   * Create a Flexible riser.
   *
   * @param name equipment name
   * @param inStream inlet stream
   * @param waterDepth water depth in meters
   * @return configured flexible riser
   */
  public static Riser createFlexible(String name, StreamInterface inStream, double waterDepth) {
    Riser riser = new Riser(RiserType.FLEXIBLE_RISER, name, inStream);
    riser.setWaterDepth(waterDepth);
    return riser;
  }

  /**
   * Create a Hybrid riser.
   *
   * @param name equipment name
   * @param inStream inlet stream
   * @param waterDepth water depth in meters
   * @return configured hybrid riser
   */
  public static Riser createHybrid(String name, StreamInterface inStream, double waterDepth) {
    Riser riser = new Riser(RiserType.HYBRID_RISER, name, inStream);
    riser.setWaterDepth(waterDepth);
    return riser;
  }

  // ============ Geometry Update ============

  /**
   * Update length, elevation and average angle of the pipe from the riser type, the water depth and the values that
   * were given with {@link #setLength(double)}, {@link #setElevation(double)} and {@link #setAngle(double)}.
   *
   * <p>
   * The height is always the water depth. The length is, in this order: the given length, the length that follows from
   * the given angle, or the water depth multiplied with the length factor of the riser type. The setters call this
   * method, so the getters always show the geometry of the next run. Contradicting values are not refused here, because
   * the next setter can complete them. They are refused when the riser runs.
   * </p>
   */
  public void updateGeometryFromType() {
    if (!waterDepthSpecified && specifiedLength > 0.0 && specifiedAngle != 0.0) {
      waterDepth = heightFromLengthAndAngle();
    }
    double length = resolveLength();
    double elevation = isFlowingDownwards() ? -waterDepth : waterDepth;
    super.setLength(length);
    super.setElevation(elevation);
    super.setAngle(Math.toDegrees(Math.asin(elevation / length)));
  }

  /**
   * Find the length of pipe for the current water depth.
   *
   * @return length in meters
   */
  private double resolveLength() {
    if (specifiedLength > 0.0) {
      return specifiedLength;
    }
    if (specifiedAngle != 0.0) {
      return waterDepth / Math.sin(Math.toRadians(Math.abs(specifiedAngle)));
    }
    return waterDepth * getLengthFactor();
  }

  /**
   * Height of a pipe with the given length and the given angle.
   *
   * @return height in meters, always positive
   */
  private double heightFromLengthAndAngle() {
    return specifiedLength * Math.sin(Math.toRadians(Math.abs(specifiedAngle)));
  }

  /**
   * Length of pipe per meter water depth for the riser type.
   *
   * @return length factor, 1 for a vertical riser
   */
  private double getLengthFactor() {
    switch (riserType) {
    case FLEXIBLE_RISER:
      return 1.3;
    case TOP_TENSIONED_RISER:
    case VERTICAL:
      return 1.0;
    case LAZY_WAVE:
      return 1.8;
    case STEEP_WAVE:
      return 1.5;
    case HYBRID_RISER:
      return 1.4;
    case FREE_STANDING:
      return 1.2;
    case STEEL_CATENARY_RISER:
    default:
      // A catenary is longer than the vertical distance. The angles at the top and the seabed decide how much.
      return 1.0 + 0.5 * (Math.sin(Math.toRadians(topAngle)) + Math.sin(Math.toRadians(departureAngle)));
    }
  }

  /**
   * Find contradictions between water depth, length, elevation and angle.
   *
   * @throws RuntimeException if the values do not describe one riser, with an InvalidInputException cause
   */
  private void checkGeometry() {
    double length = getLength();
    if (length < waterDepth) {
      throw invalidInput("run", "length",
          String.format(Locale.ROOT,
              "%.6g m is shorter than the water depth %.6g m%s. Set the height with setWaterDepth or setElevation",
              length, waterDepth, waterDepthSpecified ? "" : ", which is the default value"));
    }
    if (specifiedAngle == 0.0) {
      return;
    }
    if (elevationDirection != 0 && elevationDirection != Math.signum(specifiedAngle)) {
      throw invalidInput("run", "angle", String.format(Locale.ROOT,
          "%.6g degrees and elevation %.6g m have different flow directions", specifiedAngle, getElevation()));
    }
    if (specifiedLength > 0.0 && Math.abs(heightFromLengthAndAngle() - waterDepth) > HEIGHT_TOLERANCE * waterDepth) {
      throw invalidInput("run", "angle", String.format(Locale.ROOT,
          "%.6g degrees and length %.6g m give a height of %.6g m, but the water depth is %.6g m. Give only two of them",
          specifiedAngle, specifiedLength, heightFromLengthAndAngle(), waterDepth));
    }
  }

  /**
   * Create the exception for an invalid geometry value.
   *
   * @param method method that refuses the value
   * @param input name of the value
   * @param message what is wrong with it
   * @return exception of the type that the other pipe classes use
   */
  private static RuntimeException invalidInput(String method, String input, String message) {
    return new RuntimeException(new InvalidInputException("Riser", method, input, message));
  }

  // ============ Overrides ============

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    riserMechanicalDesign = new RiserMechanicalDesign(this);
    // Also set parent's field
    super.initMechanicalDesign();
  }

  /** {@inheritDoc} */
  @Override
  public PipelineMechanicalDesign getMechanicalDesign() {
    if (riserMechanicalDesign == null) {
      initMechanicalDesign();
    }
    return riserMechanicalDesign;
  }

  /**
   * Get mechanical design as RiserMechanicalDesign.
   *
   * @return riser mechanical design
   */
  public RiserMechanicalDesign getRiserMechanicalDesign() {
    if (riserMechanicalDesign == null) {
      initMechanicalDesign();
    }
    return riserMechanicalDesign;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The geometry is checked here, and not in {@code run()}, because a flowsheet calls this method directly.
   * </p>
   */
  @Override
  public void run(UUID id) {
    checkGeometry();
    boolean heightKnown = waterDepthSpecified || (specifiedLength > 0.0 && specifiedAngle != 0.0);
    if (!heightKnown && !defaultDepthWarningLogged) {
      logger.warn(
          "Riser {}: no water depth was given. A height of {} m is used. Set it with setWaterDepth or setElevation.",
          getName(), waterDepth);
      defaultDepthWarningLogged = true;
    }
    super.run(id);
  }

  /**
   * Set the height of the riser, which is the water depth.
   *
   * @param elevation height from inlet to outlet in meters. Positive for flow up from the seabed, negative for flow
   * down to the seabed
   * @throws RuntimeException if the height is zero or not finite, with an InvalidInputException cause
   */
  @Override
  public void setElevation(double elevation) {
    if (!Double.isFinite(elevation) || elevation == 0.0) {
      throw invalidInput("setElevation", "elevation", "must be finite and not zero in metres, got: " + elevation);
    }
    elevationDirection = elevation > 0.0 ? 1 : -1;
    setWaterDepth(Math.abs(elevation));
  }

  /**
   * Set the length of pipe in the riser. It replaces the length that follows from the riser type, also when the water
   * depth or the type is changed later. {@link #useLengthFromType()} goes back to the length from the type.
   *
   * @param length length of pipe in meters, not shorter than the water depth
   * @throws RuntimeException if the length is not finite and positive, with an InvalidInputException cause
   */
  @Override
  public void setLength(double length) {
    super.setLength(length); // refuses an invalid length before it is stored
    specifiedLength = length;
    updateGeometryFromType();
  }

  /**
   * Set the average inclination of the riser. With a water depth it gives the length. With a length and no water depth
   * it gives the height.
   *
   * @param angle angle from horizontal in degrees, from -90 to 90 and not 0. Negative for flow down to the seabed
   * @throws RuntimeException if the angle is outside the range, with an InvalidInputException cause
   */
  @Override
  public void setAngle(double angle) {
    if (!(Math.abs(angle) <= 90.0) || angle == 0.0) {
      throw invalidInput("setAngle", "angle", "must be from -90 to 90 degrees and not zero, got: " + angle);
    }
    specifiedAngle = angle;
    updateGeometryFromType();
  }

  /**
   * Forget a length and an angle that were given, so that the riser type decides the length again.
   */
  public void useLengthFromType() {
    if (elevationDirection == 0) {
      elevationDirection = (int) Math.signum(specifiedAngle); // keep the flow direction
    }
    specifiedLength = 0.0;
    specifiedAngle = 0.0;
    updateGeometryFromType();
  }

  /**
   * Check if the length comes from the riser type.
   *
   * @return false if {@link #setLength(double)} or {@link #setAngle(double)} decides the length
   */
  public boolean isLengthFromType() {
    return !(specifiedLength > 0.0) && specifiedAngle == 0.0;
  }

  /**
   * Check if the fluid flows from the platform down to the seabed.
   *
   * @return true if a negative elevation or a negative angle was given
   */
  public boolean isFlowingDownwards() {
    return elevationDirection != 0 ? elevationDirection < 0 : specifiedAngle < 0.0;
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
   */
  public void setRiserType(RiserType riserType) {
    this.riserType = riserType;
    updateGeometryFromType();
  }

  /**
   * Get water depth.
   *
   * @return water depth in meters
   */
  public double getWaterDepth() {
    return waterDepth;
  }

  /**
   * Set water depth.
   *
   * @param waterDepth depth in meters
   * @throws RuntimeException if the depth is not finite and positive, with an InvalidInputException cause
   */
  public void setWaterDepth(double waterDepth) {
    if (!Double.isFinite(waterDepth) || waterDepth <= 0.0) {
      throw invalidInput("setWaterDepth", "waterDepth", "must be finite and positive in metres, got: " + waterDepth);
    }
    this.waterDepth = waterDepth;
    waterDepthSpecified = true;
    updateGeometryFromType();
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
   */
  public void setTopAngle(double topAngle) {
    this.topAngle = topAngle;
    updateGeometryFromType();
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
   */
  public void setDepartureAngle(double departureAngle) {
    this.departureAngle = departureAngle;
    updateGeometryFromType();
  }

  /**
   * Get platform horizontal offset.
   *
   * @return offset in meters
   */
  public double getPlatformOffset() {
    return platformOffset;
  }

  /**
   * Set platform horizontal offset.
   *
   * @param platformOffset offset in meters
   */
  public void setPlatformOffset(double platformOffset) {
    this.platformOffset = platformOffset;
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
   */
  public void setBuoyancyModuleDepth(double buoyancyModuleDepth) {
    this.buoyancyModuleDepth = buoyancyModuleDepth;
    updateGeometryFromType();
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
   */
  public void setBuoyancyModuleLength(double buoyancyModuleLength) {
    this.buoyancyModuleLength = buoyancyModuleLength;
  }

  /**
   * Get buoyancy per meter.
   *
   * @return buoyancy in N/m
   */
  public double getBuoyancyPerMeter() {
    return buoyancyPerMeter;
  }

  /**
   * Set buoyancy per meter for buoyancy section.
   *
   * @param buoyancyPerMeter buoyancy in N/m
   */
  public void setBuoyancyPerMeter(double buoyancyPerMeter) {
    this.buoyancyPerMeter = buoyancyPerMeter;
  }

  /**
   * Get applied top tension.
   *
   * @return tension in kN
   */
  public double getAppliedTopTension() {
    return appliedTopTension;
  }

  /**
   * Set applied top tension for TTR.
   *
   * @param appliedTopTension tension in kN
   */
  public void setAppliedTopTension(double appliedTopTension) {
    this.appliedTopTension = appliedTopTension;
  }

  /**
   * Get tension variation factor.
   *
   * @return factor (0.1 = 10% variation)
   */
  public double getTensionVariationFactor() {
    return tensionVariationFactor;
  }

  /**
   * Set tension variation factor for heave motion.
   *
   * @param tensionVariationFactor factor as fraction
   */
  public void setTensionVariationFactor(double tensionVariationFactor) {
    this.tensionVariationFactor = tensionVariationFactor;
  }

  /**
   * Get significant wave height.
   *
   * @return wave height in meters
   */
  public double getSignificantWaveHeight() {
    return significantWaveHeight;
  }

  /**
   * Set significant wave height.
   *
   * @param significantWaveHeight height in meters
   */
  public void setSignificantWaveHeight(double significantWaveHeight) {
    this.significantWaveHeight = significantWaveHeight;
  }

  /**
   * Get peak wave period.
   *
   * @return period in seconds
   */
  public double getPeakWavePeriod() {
    return peakWavePeriod;
  }

  /**
   * Set peak wave period.
   *
   * @param peakWavePeriod period in seconds
   */
  public void setPeakWavePeriod(double peakWavePeriod) {
    this.peakWavePeriod = peakWavePeriod;
  }

  /**
   * Get surface current velocity.
   *
   * @return velocity in m/s
   */
  public double getCurrentVelocity() {
    return currentVelocity;
  }

  /**
   * Set surface current velocity.
   *
   * @param currentVelocity velocity in m/s
   */
  public void setCurrentVelocity(double currentVelocity) {
    this.currentVelocity = currentVelocity;
  }

  /**
   * Get seabed current velocity.
   *
   * @return velocity in m/s
   */
  public double getSeabedCurrentVelocity() {
    return seabedCurrentVelocity;
  }

  /**
   * Set seabed current velocity.
   *
   * @param seabedCurrentVelocity velocity in m/s
   */
  public void setSeabedCurrentVelocity(double seabedCurrentVelocity) {
    this.seabedCurrentVelocity = seabedCurrentVelocity;
  }

  /**
   * Get platform heave amplitude.
   *
   * @return amplitude in meters
   */
  public double getPlatformHeaveAmplitude() {
    return platformHeaveAmplitude;
  }

  /**
   * Set platform heave motion amplitude.
   *
   * @param platformHeaveAmplitude amplitude in meters
   */
  public void setPlatformHeaveAmplitude(double platformHeaveAmplitude) {
    this.platformHeaveAmplitude = platformHeaveAmplitude;
  }

  /**
   * Get platform heave period.
   *
   * @return period in seconds
   */
  public double getPlatformHeavePeriod() {
    return platformHeavePeriod;
  }

  /**
   * Set platform heave motion period.
   *
   * @param platformHeavePeriod period in seconds
   */
  public void setPlatformHeavePeriod(double platformHeavePeriod) {
    this.platformHeavePeriod = platformHeavePeriod;
  }

  /**
   * Get soil type at seabed.
   *
   * @return soil type (clay, sand, rock)
   */
  public String getSoilType() {
    return soilType;
  }

  /**
   * Set soil type at seabed.
   *
   * @param soilType type (clay, sand, rock)
   */
  public void setSoilType(String soilType) {
    this.soilType = soilType;
    // Update friction based on soil type
    if ("sand".equalsIgnoreCase(soilType)) {
      this.seabedFriction = 0.6;
    } else if ("rock".equalsIgnoreCase(soilType)) {
      this.seabedFriction = 0.8;
    } else {
      this.seabedFriction = 0.3; // clay default
    }
  }

  /**
   * Get seabed friction coefficient.
   *
   * @return friction coefficient
   */
  public double getSeabedFriction() {
    return seabedFriction;
  }

  /**
   * Set seabed friction coefficient.
   *
   * @param seabedFriction friction coefficient (0-1)
   */
  public void setSeabedFriction(double seabedFriction) {
    this.seabedFriction = seabedFriction;
  }

  /**
   * Get seawater temperature. It is the surface temperature of the heat transfer calculation, also when that was set
   * with {@code setConstantSurfaceTemperature} or {@code setAmbientTemperature}.
   *
   * @return temperature in Celsius
   */
  public double getSeawaterTemperature() {
    double surfaceTemperature = getConstantSurfaceTemperature();
    // Return the value exactly as it was given, without the rounding error of the conversion to Kelvin and back.
    return surfaceTemperature == seawaterTemperature + 273.15 ? seawaterTemperature : surfaceTemperature - 273.15;
  }

  /**
   * Set seawater temperature.
   *
   * @param seawaterTemperature temperature in Celsius
   */
  public void setSeawaterTemperature(double seawaterTemperature) {
    this.seawaterTemperature = seawaterTemperature;
    setConstantSurfaceTemperature(seawaterTemperature, "C");
  }

  /**
   * Check if riser is a catenary type (SCR, Flexible, Lazy-wave, Steep-wave).
   *
   * @return true if catenary type
   */
  public boolean isCatenaryType() {
    return riserType == RiserType.STEEL_CATENARY_RISER || riserType == RiserType.FLEXIBLE_RISER
        || riserType == RiserType.LAZY_WAVE || riserType == RiserType.STEEP_WAVE;
  }

  /**
   * Check if riser is a tensioned type (TTR, Hybrid).
   *
   * @return true if tensioned type
   */
  public boolean isTensionedType() {
    return riserType == RiserType.TOP_TENSIONED_RISER || riserType == RiserType.HYBRID_RISER
        || riserType == RiserType.FREE_STANDING;
  }

  /**
   * Check if riser is a flexible type.
   *
   * @return true if flexible type
   */
  public boolean isFlexibleType() {
    return riserType == RiserType.FLEXIBLE_RISER;
  }

  /**
   * Check if riser has buoyancy modules.
   *
   * @return true if has buoyancy modules
   */
  public boolean hasBuoyancyModules() {
    return riserType == RiserType.LAZY_WAVE || riserType == RiserType.STEEP_WAVE || riserType == RiserType.HYBRID_RISER;
  }
}
