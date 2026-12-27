package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import neqsim.physicalproperties.system.PhysicalProperties;

/**
 * KTAViscosityMethod class.
 *
 * @author akselrs
 */
public class KTAViscosityMethod extends Viscosity {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for KTAViscosityMethod.
   *
   * @param phase a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   */
  public KTAViscosityMethod(PhysicalProperties phase) {
    super(phase);
  }

  /** {@inheritDoc} */
  @Override
  public double calcViscosity() {
    // Check if there are other components than helium
    if (phase.getPhase().getNumberOfComponents() > 1
        || !phase.getPhase().getComponent(0).getName().equalsIgnoreCase("helium")) {
      throw new Error("This method only supports PURE HELIUM.");
    }

    return heliumViscosity(phase.getPhase().getTemperature());
  }

  /**
   * Calculates the viscosity of helium gas with the KTA correlation, which has no effect of pressure.
   *
   * <p>
   * Source: https://www.sciencedirect.com/science/article/pii/S0149197024004670#bib28
   * </p>
   *
   * @param temperature temperature in K
   * @return viscosity in Pa s
   */
  public static double heliumViscosity(double temperature) {
    return 3.674e-7 * Math.pow(temperature, 0.7);
  }
}
