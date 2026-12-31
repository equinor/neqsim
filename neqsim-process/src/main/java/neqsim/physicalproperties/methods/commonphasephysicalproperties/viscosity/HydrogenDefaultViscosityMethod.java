package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import neqsim.physicalproperties.system.PhysicalProperties;

/**
 * Default viscosity method for a phase that was set up as pure hydrogen.
 *
 * <p>
 * Pure hydrogen uses the reference correlation in {@link MuznyViscosityMethod}. The base class describes when
 * corresponding states is used instead.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.1
 */
public class HydrogenDefaultViscosityMethod extends PureFluidDefaultViscosityMethod {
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
  protected boolean isReferenceFluid() {
    return MuznyViscosityMethod.isPureHydrogen(phase.getPhase());
  }

  /** {@inheritDoc} */
  @Override
  protected double calcReferenceViscosity() {
    return new MuznyViscosityMethod(phase).calcViscosity();
  }
}
