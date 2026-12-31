/*
 * PHsolidFlash.java
 *
 * Created on 8. mars 2001, 10:56
 */

package neqsim.thermodynamicoperations.flashops;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Find the temperature and the phases, including one pure solid, at a given pressure and total enthalpy.
 *
 * <p>
 * The search is described in {@link SolidSpecificationFlash}.
 * </p>
 *
 * @author even solbraa
 * @version $Id: $Id
 */
public class PHsolidFlash extends SolidSpecificationFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Accepted enthalpy error, relative to n R T of the start state. About 0.0002 J/mol. */
  private static final double ENTHALPY_TOLERANCE = 1.0e-7;

  /**
   * Constructor for PHsolidFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param ent specified total enthalpy in J
   */
  public PHsolidFlash(SystemInterface system, double ent) {
    super(system, ent, ENTHALPY_TOLERANCE);
  }

  /** {@inheritDoc} */
  @Override
  String propertyName() {
    return "enthalpy";
  }

  /** {@inheritDoc} */
  @Override
  String unit() {
    return "J";
  }

  /** {@inheritDoc} */
  @Override
  double propertyValue() {
    return system.getEnthalpy();
  }

  /** {@inheritDoc} */
  @Override
  double temperatureSlope() {
    return system.getCp();
  }

  /** {@inheritDoc} */
  @Override
  double scale(double temperature) {
    return system.getTotalNumberOfMoles() * ThermodynamicConstantsInterface.R * temperature;
  }

  /** {@inheritDoc} */
  @Override
  void runFluidFlash(ThermodynamicOperations operations) {
    operations.PHflash(specification);
  }
}
