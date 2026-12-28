package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import neqsim.physicalproperties.system.PhysicalProperties;

/**
 * Hydrogen viscosity for the model name {@code Muzny_mod}, which gives the same result as {@link MuznyViscosityMethod}.
 *
 * <p>
 * Earlier versions added empirical terms to the Muzny correlation. They compensated near room temperature for a missing
 * unit conversion in that correlation, but gave negative viscosities for cold compressed hydrogen. The conversion is
 * now corrected, so the terms are no longer needed. The class is kept because saved models and scripts use the name.
 * </p>
 *
 * @author esol
 * @version 1.1
 */
public class MuznyModViscosityMethod extends MuznyViscosityMethod {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for MuznyModViscosityMethod.
   *
   * @param phase a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   */
  public MuznyModViscosityMethod(PhysicalProperties phase) {
    super(phase);
  }
}
