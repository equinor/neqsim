package neqsim.thermo.component;

/**
 * Contract for equation-of-state components that supply a per-component volume translation parameter and retain its
 * mixture-level mole-number derivatives.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public interface ComponentVolumeTranslatedInterface extends ComponentEosInterface {
  /**
   * Returns the per-component volume translation parameter {@code c}.
   *
   * @return volume translation parameter in NeqSim internal volume units
   */
  double getc();

  /**
   * Returns the temperature derivative of the per-component volume translation parameter {@code dc/dT}.
   *
   * @return temperature derivative of the volume translation parameter
   */
  double getcT();

  /**
   * Returns the first mole-number derivative {@code dC/dn_i} of the extensive mixture translation parameter.
   *
   * @return first mole-number derivative of {@code C}
   */
  double getCi();

  /**
   * Returns the cross temperature and mole-number derivative {@code d^2C/(dn_i dT)} of the extensive mixture
   * translation parameter.
   *
   * @return cross temperature and mole-number derivative of {@code C}
   */
  double getCiT();

  /**
   * Returns the second mole-number derivative {@code d^2C/(dn_i dn_j)} of the extensive mixture translation parameter.
   *
   * @param j index of the second component
   * @return second mole-number derivative of {@code C} with respect to component {@code j}
   */
  double getCij(int j);
}
