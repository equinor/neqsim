package neqsim.process.equipment.separator;

import neqsim.process.equipment.stream.StreamInterface;

/**
 * Screw press for bio-processing dewatering.
 *
 * <p>
 * A mechanical press that uses a rotating screw to compress biomass or slurry, squeezing out liquid. Commonly used for
 * fiber dewatering, press-mud removal in sugar mills, and biosolids dewatering in wastewater treatment.
 * </p>
 *
 * <p>
 * Typical parameters:
 * </p>
 * <ul>
 * <li>Solids recovery: 85-95%</li>
 * <li>Cake moisture: 55-75%</li>
 * <li>Specific energy: 0.5-2 kWh/m3 (very low energy)</li>
 * </ul>
 *
 * @author NeqSim team
 * @version 1.0
 */
public class ScrewPress extends SolidsSeparator {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Screw speed in RPM. */
  private double screwSpeed = 5.0;

  /** Compression ratio. */
  private double compressionRatio = 3.0;

  /**
   * Constructor for ScrewPress.
   *
   * @param name name of the screw press
   */
  public ScrewPress(String name) {
    super(name);
    this.equipmentType = "ScrewPress";
    setSpecificEnergy(1.0);
    setMoistureContent(0.65);
  }

  /**
   * Constructor for ScrewPress with inlet stream.
   *
   * @param name name of the screw press
   * @param inletStream the feed stream
   */
  public ScrewPress(String name, StreamInterface inletStream) {
    super(name, inletStream);
    this.equipmentType = "ScrewPress";
    setSpecificEnergy(1.0);
    setMoistureContent(0.65);
  }

  /**
   * Set the screw speed.
   *
   * @param rpm screw speed in RPM
   */
  public void setScrewSpeed(double rpm) {
    this.screwSpeed = rpm;
  }

  /**
   * Get the screw speed.
   *
   * @return speed in RPM
   */
  public double getScrewSpeed() {
    return screwSpeed;
  }

  /**
   * Set the compression ratio.
   *
   * @param ratio compression ratio
   */
  public void setCompressionRatio(double ratio) {
    this.compressionRatio = ratio;
  }

  /**
   * Get the compression ratio.
   *
   * @return compression ratio
   */
  public double getCompressionRatio() {
    return compressionRatio;
  }

  /**
   * Sizes the feed-end screw flight outside diameter by net volumetric displacement per revolution. Input factors
   * should be based on wet feed tests; this screen excludes pressing torque, cake drainage and the downstream
   * compression zone.
   *
   * @param shaftToFlight diameter of the shaft divided by flight outside diameter
   * @param pitchToFlight inlet pitch divided by flight outside diameter
   * @param effectiveFill net conveying fraction accounting for fill and slip at the design speed
   * @return required feed-end flight outside diameter in m
   */
  public double sizeInletFlightDiameter(double shaftToFlight, double pitchToFlight, double effectiveFill) {
    if (!(shaftToFlight > 0.0 && shaftToFlight < 1.0 && pitchToFlight > 0.0 && effectiveFill > 0.0
        && effectiveFill <= 1.0 && screwSpeed > 0.0) || !Double.isFinite(pitchToFlight)
        || !Double.isFinite(screwSpeed)) {
      throw new IllegalArgumentException(
          "Positive speed and pitch ratio, shaft ratio in (0,1) and effective fill in (0,1] required");
    }
    if (getInletStream() == null || getInletStream().getFluid().hasPhaseType("gas")) {
      throw new IllegalStateException("The screw inlet screen requires a gas-free feed");
    }
    double feedRate = getInletStream().getFlowRate("m3/sec");
    double volumeFactor = Math.PI / 4.0 * (1.0 - shaftToFlight * shaftToFlight) * pitchToFlight * effectiveFill;
    double diameter = Math.cbrt(feedRate / (screwSpeed / 60.0 * volumeFactor));
    if (!Double.isFinite(diameter) || diameter <= 0.0) {
      throw new IllegalStateException("Positive wet feed throughput required");
    }
    return diameter;
  }

}
