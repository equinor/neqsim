package neqsim.thermo.util.gerg;

import org.netlib.util.doubleW;

/**
 * The parts of a multi-fluid Helmholtz mixture model that the composition derivatives are built from.
 *
 * <p>
 * GERG-2008, its hydrogen and ammonia variants and EOS-CG share one structure. The residual Helmholtz energy is a sum
 * of pure-fluid functions weighted by mole fraction and of binary departure functions weighted by the product of two
 * mole fractions, all evaluated at a reduced density and an inverse reduced temperature. The reducing density and
 * temperature are sums over pairs of fluids. Fluids are numbered from one, as in the kernels.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
interface MultiFluidKernel {
  /**
   * Number of fluids of the model.
   *
   * @return highest fluid number
   */
  int numberOfFluids();

  /**
   * Weights of the pair terms of the reducing temperature, in kelvin.
   *
   * @return matrix indexed by the lower and the higher fluid number of a pair; the diagonal holds the critical
   * temperatures
   */
  double[][] reducingTemperatureWeights();

  /**
   * Asymmetry of the pair terms of the reducing temperature.
   *
   * @return matrix that multiplies the mole fraction of the lower-numbered fluid in the denominator of a pair term
   */
  double[][] reducingTemperatureAsymmetry();

  /**
   * Weights of the pair terms of the reducing molar volume, in litre per mole.
   *
   * @return matrix indexed by the lower and the higher fluid number of a pair; the diagonal holds the critical molar
   * volumes
   */
  double[][] reducingVolumeWeights();

  /**
   * Asymmetry of the pair terms of the reducing molar volume.
   *
   * @return matrix that multiplies the mole fraction of the lower-numbered fluid in the denominator of a pair term
   */
  double[][] reducingVolumeAsymmetry();

  /**
   * Whether a pair of fluids has a departure function.
   *
   * @param lower lower fluid number of the pair
   * @param higher higher fluid number of the pair
   * @return false only if the residual Helmholtz energy has no term in the product of the two mole fractions
   */
  boolean hasDepartureFunction(int lower, int higher);

  /**
   * Residual Helmholtz energy and its derivatives with respect to the reduced variables.
   *
   * @param temperature temperature in kelvin
   * @param density molar density in mole per litre
   * @param composition mole fractions by fluid number
   * @param derivatives receives, at index {@code [i][j]}, the derivative of order {@code i} in inverse reduced
   * temperature and order {@code j} in reduced density, multiplied by those variables to the same powers
   */
  void residual(double temperature, double density, double[] composition, doubleW[][] derivatives);
}
