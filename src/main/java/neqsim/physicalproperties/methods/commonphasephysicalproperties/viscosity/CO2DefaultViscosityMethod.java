package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import neqsim.physicalproperties.methods.commonphasephysicalproperties.CO2ReferenceDensity;
import neqsim.physicalproperties.system.PhysicalProperties;

/**
 * Default viscosity method for a phase that was set up as pure CO2.
 *
 * <p>
 * Pure CO2 uses the reference correlation in {@link CO2ViscosityMethod} with the density from
 * {@link CO2ReferenceDensity}, so the result does not depend on the density error of a cubic equation of state. The
 * base class describes when corresponding states is used instead.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class CO2DefaultViscosityMethod extends PureFluidDefaultViscosityMethod {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for CO2DefaultViscosityMethod.
   *
   * @param phase physical properties that own the method
   */
  public CO2DefaultViscosityMethod(PhysicalProperties phase) {
    super(phase);
  }

  /** {@inheritDoc} */
  @Override
  protected boolean isReferenceFluid() {
    return CO2ViscosityMethod.isPureCarbonDioxide(phase.getPhase());
  }

  /** {@inheritDoc} */
  @Override
  protected double calcReferenceViscosity() {
    double temperature = phase.getPhase().getTemperature();
    if (!CO2ViscosityMethod.coversTemperature(temperature)) {
      return Double.NaN;
    }
    double density = CO2ReferenceDensity.getMassDensity(phase.getPhase());
    return Double.isNaN(density) ? Double.NaN : CO2ViscosityMethod.calculateViscosity(temperature, density);
  }
}
