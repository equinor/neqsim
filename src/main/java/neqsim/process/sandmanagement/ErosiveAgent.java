package neqsim.process.sandmanagement;

/**
 * Erosive agents with their erosion relative to quartz sand.
 *
 * <p>
 * Relative erosion factors follow Table 5-2 of DNV-RP-O501 for steel as target material: calcite and barite K =
 * 4.0E-11, uncrushed proppant K = 2.0E-09, crushed proppant K = 6.0E-09 and metal chips conservatively as quartz sand
 * (K = 2.0E-09). The factor is the ratio to the quartz-sand K of steel and is applied as a multiplier on the material
 * coefficient.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public enum ErosiveAgent {
  /** Quartz sand, semi round to angular (reference). */
  QUARTZ_SAND("Quartz sand", 2650.0, 1.0),
  /** Calcite (weight material). */
  CALCITE("Calcite", 2710.0, 0.02),
  /** Barite (weight material). */
  BARITE("Barite", 4400.0, 0.02),
  /** Uncrushed proppant. */
  PROPPANT_UNCRUSHED("Proppant (uncrushed)", 2710.0, 1.0),
  /** Crushed proppant. */
  PROPPANT_CRUSHED("Proppant (crushed)", 2710.0, 3.0),
  /** Metal chips from perforation, conservatively as quartz sand. */
  METAL_CHIPS("Metal chips", 7800.0, 1.0);

  private final String label;
  private final double density;
  private final double relativeErosion;

  /**
   * Creates an erosive agent.
   *
   * @param label human readable name
   * @param density typical particle mass density in kg/m3
   * @param relativeErosion erosion relative to quartz sand on steel
   */
  ErosiveAgent(String label, double density, double relativeErosion) {
    this.label = label;
    this.density = density;
    this.relativeErosion = relativeErosion;
  }

  /**
   * Gets the human readable name.
   *
   * @return the agent name
   */
  public String getLabel() {
    return label;
  }

  /**
   * Gets the typical particle mass density.
   *
   * @return density in kg/m3
   */
  public double getDensity() {
    return density;
  }

  /**
   * Gets the erosion relative to quartz sand.
   *
   * @return the multiplier applied to K
   */
  public double getRelativeErosion() {
    return relativeErosion;
  }
}
