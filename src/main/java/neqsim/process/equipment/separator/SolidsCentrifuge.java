package neqsim.process.equipment.separator;

import neqsim.process.equipment.stream.StreamInterface;

/**
 * Solids centrifuge for bio-processing solid-liquid separation.
 *
 * <p>
 * Centrifugal separation of solids from liquids. Typically used for cell mass recovery, protein precipitation, and
 * other bio-slurry separations. Higher energy consumption but better separation efficiency than gravity-based methods.
 * </p>
 *
 * <p>
 * Typical parameters:
 * </p>
 * <ul>
 * <li>Solids recovery: 95-99.5%</li>
 * <li>Cake moisture: 30-60%</li>
 * <li>Specific energy: 3-10 kWh/m3</li>
 * <li>G-force: 1000-10000 g</li>
 * </ul>
 *
 * @author NeqSim team
 * @version 1.0
 */
public class SolidsCentrifuge extends SolidsSeparator {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** G-force (relative centrifugal force). */
  private double gForce = 3000.0;

  /**
   * Constructor for SolidsCentrifuge.
   *
   * @param name name of the centrifuge
   */
  public SolidsCentrifuge(String name) {
    super(name);
    this.equipmentType = "SolidsCentrifuge";
    setSpecificEnergy(5.0);
    setMoistureContent(0.40);
  }

  /**
   * Constructor for SolidsCentrifuge with inlet stream.
   *
   * @param name name of the centrifuge
   * @param inletStream the feed stream
   */
  public SolidsCentrifuge(String name, StreamInterface inletStream) {
    super(name, inletStream);
    this.equipmentType = "SolidsCentrifuge";
    setSpecificEnergy(5.0);
    setMoistureContent(0.40);
  }

  /**
   * Set the relative centrifugal force (G-force).
   *
   * @param gForce G-force value
   */
  public void setGForce(double gForce) {
    this.gForce = gForce;
  }

  /**
   * Get the G-force.
   *
   * @return G-force value
   */
  public double getGForce() {
    return gForce;
  }

  /**
   * Sizes the manufacturer's equivalent gravity-settling area from actual slurry throughput and the limiting particle's
   * gravity settling velocity. The efficiency corrects ideal sigma-theory capacity. Verify the resulting sigma value
   * against a vendor geometry, rotor stress and solids handling limit.
   *
   * @param settlingVelocityMS test-derived gravity settling velocity at design conditions, m/s
   * @param separationEfficiency effective fraction of ideal equivalent settling area
   * @return required manufacturer's nominal equivalent settling area, m2
   */
  public double sizeEquivalentSettlingArea(double settlingVelocityMS, double separationEfficiency) {
    if (!(settlingVelocityMS > 0.0 && separationEfficiency > 0.0 && separationEfficiency <= 1.0)
        || !Double.isFinite(settlingVelocityMS)) {
      throw new IllegalArgumentException("Settling velocity must be positive and efficiency in (0,1]");
    }
    if (getInletStream() == null || getInletStream().getFluid().hasPhaseType("gas")) {
      throw new IllegalStateException("Centrifuge sigma sizing requires a gas-free feed");
    }
    double area = getInletStream().getFlowRate("m3/sec") / settlingVelocityMS / separationEfficiency;
    if (!Double.isFinite(area) || area <= 0.0) {
      throw new IllegalStateException("Positive slurry throughput is required for sizing");
    }
    return area;
  }

}
