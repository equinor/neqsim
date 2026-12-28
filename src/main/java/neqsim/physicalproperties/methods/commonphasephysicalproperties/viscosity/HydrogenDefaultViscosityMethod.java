package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import neqsim.physicalproperties.system.PhysicalProperties;

/**
 * Default viscosity method for a phase that was set up as pure hydrogen.
 *
 * <p>
 * Pure hydrogen uses the reference correlation in {@link MuznyViscosityMethod}. The corresponding-states method of the
 * base class is used in two other cases. The first is a phase that received more components after the method was
 * selected. The second is a user who tuned the correction factors of the corresponding-states method.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class HydrogenDefaultViscosityMethod extends PFCTViscosityMethodHeavyOil {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for HydrogenDefaultViscosityMethod.
   *
   * @param phase physical properties that own the method
   */
  public HydrogenDefaultViscosityMethod(PhysicalProperties phase) {
    super(phase);
  }

  /** {@inheritDoc} */
  @Override
  public double calcViscosity() {
    if (!MuznyViscosityMethod.isPureHydrogen(phase.getPhase()) || isTuned()) {
      return super.calcViscosity();
    }
    double viscosity = new MuznyViscosityMethod(phase).calcViscosity();
    pureComponentViscosity = new double[] {viscosity * 1.0e3}; // stored in mPa s, as in the base class
    return viscosity;
  }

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
