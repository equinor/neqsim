package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentVolumeTranslatedInterface;

/**
 * Contract and shared Helmholtz-derivative defaults for volume-translated cubic equations of state (PR, SRK, UMR-CPA).
 *
 * <p>
 * The extensive volume translation parameter {@code C} enters the cubic {@code g} and {@code f} primitives via
 * {@code V + C}. Because the partial derivatives with respect to {@code C} depend only on the cubic primitives and
 * mixture parameters already exposed by {@link PhaseEosInterface}, they are shared here across all volume-translated
 * phases regardless of their concrete superclass.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public interface PhaseVolumeTranslatedInterface extends PhaseEosInterface {
  /**
   * Returns the extensive mixture volume translation parameter {@code C}.
   *
   * @return extensive volume translation parameter in NeqSim internal volume units
   */
  double getC();

  /**
   * Returns the temperature derivative {@code dC/dT} of the extensive mixture volume translation parameter.
   *
   * @return temperature derivative of {@code C}
   */
  double getCT();

  /**
   * Returns the second temperature derivative {@code d^2C/dT^2} of the extensive mixture volume translation parameter.
   *
   * @return second temperature derivative of {@code C} (zero for the linear mixing rule)
   */
  default double getCTT() {
    return 0.0;
  }

  /**
   * Returns the intensive (molar) mixture volume translation parameter {@code c = C / n}.
   *
   * @return molar volume translation parameter
   */
  default double getc() {
    return getC() / getNumberOfMolesInPhase();
  }

  /**
   * Evaluates the pair translation mixing rule {@code c_ij = (c_i + c_j) / 2}.
   *
   * @param compArray first component
   * @param compArray2 second component
   * @return pair translation parameter {@code c_ij}
   */
  default double getcij(ComponentEosInterface compArray, ComponentEosInterface compArray2) {
    return (((ComponentVolumeTranslatedInterface) compArray).getc()
        + ((ComponentVolumeTranslatedInterface) compArray2).getc()) * 0.5;
  }

  /**
   * Evaluates the temperature derivative of the pair translation mixing rule
   * {@code dc_ij/dT = (dc_i/dT + dc_j/dT) / 2}.
   *
   * @param compArray first component
   * @param compArray2 second component
   * @return temperature derivative of {@code c_ij}
   */
  default double getcijT(ComponentEosInterface compArray, ComponentEosInterface compArray2) {
    return (((ComponentVolumeTranslatedInterface) compArray).getcT()
        + ((ComponentVolumeTranslatedInterface) compArray2).getcT()) * 0.5;
  }

  /**
   * Calculates and stores the extensive mixture volume translation parameter {@code C}.
   *
   * @param phase phase whose component inventory is aggregated
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param numbcomp number of components
   * @return extensive mixture volume translation parameter {@code C}
   */
  double calcC(PhaseInterface phase, double temperature, double pressure, int numbcomp);

  /**
   * Calculates the temperature derivative {@code dC/dT} of the extensive mixture volume translation parameter.
   *
   * @param phase phase whose component inventory is aggregated
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param numbcomp number of components
   * @return temperature derivative {@code dC/dT}
   */
  double calcCT(PhaseInterface phase, double temperature, double pressure, int numbcomp);

  /**
   * Calculates the first mole-number derivative {@code dC/dn_i} for the requested component.
   *
   * @param compNumb component index
   * @param phase phase reference
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param numbcomp number of components
   * @return first mole-number derivative {@code C_i}
   */
  double calcCi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp);

  /**
   * Calculates the cross temperature and mole-number derivative {@code d^2C/(dn_i dT)} for the requested component.
   *
   * @param compNumb component index
   * @param phase phase reference
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param numbcomp number of components
   * @return cross derivative {@code C_iT}
   */
  double calcCiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp);

  /**
   * Calculates the second mole-number derivative {@code d^2C/(dn_i dn_j)} for the requested component pair.
   *
   * @param compNumb first component index
   * @param compNumbj second component index
   * @param phase phase reference
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param numbcomp number of components
   * @return second mole-number derivative {@code C_ij}
   */
  double calcCij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure, int numbcomp);

  /**
   * Returns the derivative of the repulsive primitive {@code g} with respect to {@code C}.
   *
   * @return {@code dg/dC}
   */
  default double gc() {
    return 1.0 / (getNumberOfMolesInPhase() * getMolarVolume() - getB() + getC());
  }

  /**
   * Returns the derivative of the attractive primitive {@code f} with respect to {@code C}, which equals {@code df/dV}.
   *
   * @return {@code df/dC}
   */
  default double fc() {
    return fv();
  }

  /**
   * Returns the second derivative of {@code f} with respect to {@code C}.
   *
   * @return {@code d^2f/dC^2}
   */
  default double fcc() {
    return fVV();
  }

  /**
   * Returns the mixed second derivative of {@code f} with respect to {@code B} and {@code C}.
   *
   * @return {@code d^2f/(dB dC)}
   */
  default double fbc() {
    return fBV();
  }

  /**
   * Returns the mixed second derivative of {@code f} with respect to {@code C} and {@code V}.
   *
   * @return {@code d^2f/(dC dV)}
   */
  default double fcv() {
    return fVV();
  }

  /**
   * Returns the mixed second derivative of {@code g} with respect to {@code B} and {@code C}.
   *
   * @return {@code d^2g/(dB dC)}
   */
  default double gBC() {
    double val = getNumberOfMolesInPhase() * getMolarVolume() - getB() + getC();
    return 1.0 / (val * val);
  }

  /**
   * Returns the mixed second derivative of {@code g} with respect to {@code C} and {@code V}.
   *
   * @return {@code d^2g/(dC dV)}
   */
  default double gCV() {
    double val = getNumberOfMolesInPhase() * getMolarVolume() - getB() + getC();
    return -1.0 / (val * val);
  }

  /**
   * Returns the second derivative of {@code g} with respect to {@code C}.
   *
   * @return {@code d^2g/dC^2}
   */
  default double gCC() {
    double val = getNumberOfMolesInPhase() * getMolarVolume() - getB() + getC();
    return -1.0 / (val * val);
  }

  /**
   * Returns the partial derivative of the reduced residual Helmholtz energy {@code F} with respect to {@code C}.
   *
   * @return {@code dF/dC}
   */
  default double FC() {
    return -getNumberOfMolesInPhase() * gc() - getA() / getTemperature() * fc();
  }

  /**
   * Returns the mixed partial derivative of {@code F} with respect to total moles {@code n} and {@code C}.
   *
   * @return {@code d^2F/(dn dC)}
   */
  default double FnC() {
    return -gc();
  }

  /**
   * Returns the mixed partial derivative of {@code F} with respect to temperature {@code T} and {@code C}.
   *
   * @return {@code d^2F/(dT dC)}
   */
  default double FTC() {
    return getA() * fc() / getTemperature() / getTemperature();
  }

  /**
   * Returns the mixed partial derivative of {@code F} with respect to {@code B} and {@code C}.
   *
   * @return {@code d^2F/(dB dC)}
   */
  default double FBC() {
    return -getNumberOfMolesInPhase() * gBC() - getA() * fbc() / getTemperature();
  }

  /**
   * Returns the mixed partial derivative of {@code F} with respect to {@code C} and {@code V}.
   *
   * @return {@code d^2F/(dC dV)}
   */
  default double FCV() {
    return -getNumberOfMolesInPhase() * gCV() - getA() * fcv() / getTemperature();
  }

  /**
   * Returns the second partial derivative of {@code F} with respect to {@code C}.
   *
   * @return {@code d^2F/dC^2}
   */
  default double FCC() {
    return -getNumberOfMolesInPhase() * gCC() - getA() * fcc() / getTemperature();
  }

  /**
   * Returns the mixed partial derivative of {@code F} with respect to {@code C} and {@code D = A}.
   *
   * @return {@code d^2F/(dC dD)}
   */
  default double FCD() {
    return -fc() / getTemperature();
  }
}
