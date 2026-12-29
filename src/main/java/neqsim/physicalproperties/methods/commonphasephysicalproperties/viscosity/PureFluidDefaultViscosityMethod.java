package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import neqsim.physicalproperties.system.PhysicalProperties;

/**
 * Default viscosity method for a phase that was set up with one component that has a reference correlation.
 *
 * <p>
 * The method extends the ordinary default, corresponding states with methane, and replaces its result with the
 * reference correlation of the component. Corresponding states is still used in three cases: the phase received more
 * components after the method was selected, the user tuned the correction factors of the corresponding-states method,
 * or the correlation does not cover the state of the phase.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public abstract class PureFluidDefaultViscosityMethod extends PFCTViscosityMethodHeavyOil {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for PureFluidDefaultViscosityMethod.
   *
   * @param phase physical properties that own the method
   */
  protected PureFluidDefaultViscosityMethod(PhysicalProperties phase) {
    super(phase);
  }

  /** {@inheritDoc} */
  @Override
  public final double calcViscosity() {
    if (!isReferenceFluid() || isTuned()) {
      return super.calcViscosity();
    }
    double viscosity = calcReferenceViscosity();
    if (Double.isNaN(viscosity)) {
      return super.calcViscosity();
    }
    pureComponentViscosity = new double[] {viscosity * 1.0e3}; // stored in mPa s, as in the base class
    return viscosity;
  }

  /**
   * Tells whether the component of the reference correlation is still the only component of the phase.
   *
   * @return true if the reference correlation applies to the composition
   */
  protected abstract boolean isReferenceFluid();

  /**
   * Calculates the viscosity of the phase with the reference correlation.
   *
   * @return viscosity in Pa s, or NaN when the correlation does not cover the state of the phase
   */
  protected abstract double calcReferenceViscosity();

  /**
   * Tells whether a correction factor of the corresponding-states method was changed.
   *
   * @return true if a factor differs from one
   */
  private boolean isTuned() {
    for (double factor : getCspViscosityCorrectionFactors()) {
      if (factor != 1.0) {
        return true;
      }
    }
    return false;
  }
}
