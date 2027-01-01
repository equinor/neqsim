/*
 * ComponentGEInterface.java
 *
 * Created on 11. juli 2000, 19:58
 */

package neqsim.thermo.component;

import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;

/**
 * ComponentGEInterface interface.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public interface ComponentGEInterface extends ComponentInterface {
  /**
   * getGamma.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @param pt the PhaseType of the phase
   * @param HValpha an array of type double
   * @param HVgij an array of type double
   * @param intparam an array of type double
   * @param mixRule an array of {@link java.lang.String} objects
   * @return a double
   */
  public double getGamma(PhaseInterface phase, int numberOfComponents, double temperature, double pressure,
      PhaseType pt, double[][] HValpha, double[][] HVgij, double[][] intparam, String[][] mixRule);

  /**
   * getGamma.
   *
   * @return a double
   */
  public double getGamma();

  /**
   * getLnGamma.
   *
   * @return a double
   */
  public double getLnGamma();

  /**
   * Gives the logarithm of an activity coefficient, also where the coefficient itself is outside the range of a double.
   *
   * <p>
   * The models calculate ln(gamma) and store gamma = exp(ln(gamma)). An ion in a Huron-Vidal rule can have a ln(gamma)
   * above 709 or below -745, and gamma is then infinite or zero. Only in that case is the stored logarithm used.
   * Everywhere else the logarithm of gamma is used, because some models correct gamma after the calculation.
   * </p>
   *
   * @param gamma activity coefficient, which may have overflowed to infinity or underflowed to zero
   * @param lnGamma logarithm of the same activity coefficient before the exponential
   * @return natural logarithm of the activity coefficient
   */
  static double logActivityCoefficient(double gamma, double lnGamma) {
    boolean representable = gamma >= Double.MIN_NORMAL && gamma <= Double.MAX_VALUE;
    return representable ? Math.log(gamma) : lnGamma;
  }

  /**
   * getGammaRefCor.
   *
   * @return a double
   */
  public double getGammaRefCor();

  /**
   * getLnGammadt.
   *
   * @return a double
   */
  public double getLnGammadt();

  /**
   * getLnGammadtdt.
   *
   * @return a double
   */
  public double getLnGammadtdt();

  /**
   * getLnGammadn.
   *
   * @param k a int
   * @return a double
   */
  public double getLnGammadn(int k);

  /**
   * setLnGammadn.
   *
   * @param k a int
   * @param val a double
   */
  public void setLnGammadn(int k, double val);
}
