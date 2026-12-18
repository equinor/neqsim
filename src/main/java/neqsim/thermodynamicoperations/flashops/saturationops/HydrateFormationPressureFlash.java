package neqsim.thermodynamicoperations.flashops.saturationops;

import neqsim.thermo.system.SystemInterface;

/**
 * Searches pressure at fixed temperature using the shared hydrate equilibrium and verification.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class HydrateFormationPressureFlash extends HydrateFormationTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for HydrateFormationPressureFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public HydrateFormationPressureFlash(SystemInterface system) {
    super(system);
  }

  /** {@inheritDoc} */
  @Override
  protected boolean solvesPressure() {
    return true;
  }
}
