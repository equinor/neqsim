package neqsim.thermo.util.gerg;

import org.netlib.util.doubleW;

/**
 * Analytical derivatives of the residual Helmholtz energy of a multi-fluid mixture model with respect to the mole
 * numbers, at constant temperature and volume.
 *
 * <p>
 * The function differentiated is {@code F = n * alphaR(tau, delta, x)}, the residual Helmholtz energy divided by
 * {@code RT}, with {@code tau = Tr(x) / T} and {@code delta = n * vr(x) / V}. At fixed {@code tau} and {@code delta}
 * the model is linear in each mole fraction:
 * </p>
 *
 * <pre>
 * alphaR = sum_i x_i * A_i(tau, delta) + sum_{i&lt;j} x_i * x_j * B_ij(tau, delta)
 * </pre>
 *
 * <p>
 * so {@code A_i} is the model at pure fluid {@code i} and {@code B_ij} follows from the model at the equimolar binary,
 * both at the reduced state of the mixture. The kernels return these with their analytical derivatives in {@code tau}
 * and {@code delta}. The reducing functions are sums of rational pair terms, differentiated here in closed form. The
 * chain rule then gives every derivative without a finite difference.
 * </p>
 *
 * <p>
 * A component without a fluid in the model adds to the mole number and to the density, and to nothing else.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class MultiFluidResidualDerivatives {
  /** Index of the function value in a set of reduced derivatives. */
  private static final int VALUE = 0;
  /** Index of the derivative in inverse reduced temperature, multiplied by that variable. */
  private static final int TAU = 1;
  /** Index of the derivative in reduced density, multiplied by that variable. */
  private static final int DELTA = 2;
  /** Index of the second derivative in inverse reduced temperature, multiplied by its square. */
  private static final int TAU_TAU = 3;
  /** Index of the mixed second derivative, multiplied by both variables. */
  private static final int TAU_DELTA = 4;
  /** Index of the second derivative in reduced density, multiplied by its square. */
  private static final int DELTA_DELTA = 5;
  /** Number of reduced derivatives kept for each function. */
  private static final int ORDERS = 6;

  private final double temperature;
  private final double molarDensity;
  private final double compressibility;
  private final double pressureVolumeSlope;
  private final double pressureTemperatureSlope;
  private final double[] dFdN;
  private final double[] dFdNdT;
  private final double[] dFdNdlnV;
  private final double[][] dFdNdN;

  /**
   * Store the derivatives of one state.
   *
   * @param temperature temperature in kelvin
   * @param molarDensity molar density in mole per litre
   * @param compressibility compressibility factor of the model at the density
   * @param pressureVolumeSlope one plus twice the first and once the second reduced-density derivative
   * @param pressureTemperatureSlope temperature derivative of the pressure over the ideal-gas value
   * @param dFdN first derivatives with respect to the mole numbers
   * @param dFdNdT their temperature derivatives
   * @param dFdNdlnV their derivatives with respect to the logarithm of the volume
   * @param dFdNdN second derivatives with respect to the mole numbers
   */
  private MultiFluidResidualDerivatives(double temperature, double molarDensity, double compressibility,
      double pressureVolumeSlope, double pressureTemperatureSlope, double[] dFdN, double[] dFdNdT, double[] dFdNdlnV,
      double[][] dFdNdN) {
    this.temperature = temperature;
    this.molarDensity = molarDensity;
    this.compressibility = compressibility;
    this.pressureVolumeSlope = pressureVolumeSlope;
    this.pressureTemperatureSlope = pressureTemperatureSlope;
    this.dFdN = dFdN;
    this.dFdNdT = dFdNdT;
    this.dFdNdlnV = dFdNdlnV;
    this.dFdNdN = dFdNdN;
  }

  /**
   * Molar density of the state the derivatives belong to.
   *
   * @return molar density in mole per litre
   */
  public double getMolarDensity() {
    return molarDensity;
  }

  /**
   * Compressibility factor of the model at the density of the state.
   *
   * @return pressure times molar volume over {@code RT}
   */
  public double getCompressibility() {
    return compressibility;
  }

  /**
   * Derivative of the residual Helmholtz energy over {@code RT} with respect to a mole number.
   *
   * @param component component index
   * @return residual chemical potential over {@code RT}, at constant temperature and volume
   */
  public double getdFdN(int component) {
    return dFdN[component];
  }

  /**
   * Temperature derivative of {@link #getdFdN(int)}.
   *
   * @param component component index
   * @return derivative in reciprocal kelvin, at constant volume and mole numbers
   */
  public double getdFdNdT(int component) {
    return dFdNdT[component];
  }

  /**
   * Volume derivative of {@link #getdFdN(int)}, multiplied by the volume.
   *
   * @param component component index
   * @return dimensionless derivative with respect to the logarithm of the volume
   */
  public double getdFdNdlnV(int component) {
    return dFdNdlnV[component];
  }

  /**
   * Second derivative of the residual Helmholtz energy over {@code RT} with respect to two mole numbers.
   *
   * @param first component index
   * @param second component index
   * @return derivative in reciprocal mole, at constant temperature and volume
   */
  public double getdFdNdN(int first, int second) {
    return dFdNdN[first][second];
  }

  /**
   * Logarithm of the fugacity coefficient of a component.
   *
   * @param component component index
   * @return residual chemical potential over {@code RT} less the logarithm of the compressibility factor
   */
  public double getLogFugacityCoefficient(int component) {
    return dFdN[component] - Math.log(compressibility);
  }

  /**
   * Temperature derivative of {@link #getLogFugacityCoefficient(int)} at constant pressure and composition.
   *
   * <p>
   * The gas constant cancels in this form, so the value belongs to the model whichever constant the caller uses
   * elsewhere.
   * </p>
   *
   * @param component component index
   * @return derivative in reciprocal kelvin
   */
  public double getLogFugacityCoefficientdT(int component) {
    return dFdNdT[component]
        + (1.0 - getRelativePartialMolarVolume(component) * pressureTemperatureSlope) / temperature;
  }

  /**
   * Partial molar volume of a component relative to the molar volume of the mixture.
   *
   * @param component component index
   * @return pressure derivative with respect to the mole number over minus the pressure derivative with respect to
   * volume, in units of the molar volume
   */
  public double getRelativePartialMolarVolume(int component) {
    return (1.0 - dFdNdlnV[component]) / pressureVolumeSlope;
  }

  /**
   * Evaluate the derivatives at one state.
   *
   * @param kernel mixture model
   * @param temperature temperature in kelvin
   * @param molarDensity molar density in mole per litre
   * @param fluid fluid number of each component in the model, or zero for a component the model has no fluid for
   * @param moles mole number of each component
   * @return derivatives with respect to the mole numbers of the components
   * @throws IllegalArgumentException if the state is not positive and finite or no component has a fluid
   */
  static MultiFluidResidualDerivatives evaluate(MultiFluidKernel kernel, double temperature, double molarDensity,
      int[] fluid, double[] moles) {
    int components = fluid.length;
    int fluids = kernel.numberOfFluids();
    double[][] temperatureWeights = kernel.reducingTemperatureWeights();
    double[][] temperatureAsymmetry = kernel.reducingTemperatureAsymmetry();
    double[][] volumeWeights = kernel.reducingVolumeWeights();
    double[][] volumeAsymmetry = kernel.reducingVolumeAsymmetry();

    // Collect the fluids in use, in rising number, and the moles of each.
    double[] fluidMoles = new double[fluids + 1];
    boolean[] used = new boolean[fluids + 1];
    double totalMoles = 0.0;
    double mappedMoles = 0.0;
    int count = 0;
    for (int i = 0; i < components; i++) {
      totalMoles += moles[i];
      if (fluid[i] >= 1 && fluid[i] <= fluids) {
        fluidMoles[fluid[i]] += moles[i];
        mappedMoles += moles[i];
        if (!used[fluid[i]]) {
          used[fluid[i]] = true;
          count++;
        }
      }
    }
    if (!(temperature > 0.0 && molarDensity > 0.0 && mappedMoles > 0.0) || Double.isInfinite(temperature)
        || Double.isInfinite(molarDensity) || Double.isInfinite(totalMoles)) {
      throw new IllegalArgumentException("Multi-fluid derivatives need a positive temperature, density and amount: T="
          + temperature + " K, density=" + molarDensity + " mol/L, moles=" + mappedMoles);
    }
    int[] number = new int[count];
    int[] position = new int[fluids + 1];
    double[] x = new double[count];
    for (int g = 1, a = 0; g <= fluids; g++) {
      position[g] = -1;
      if (used[g]) {
        position[g] = a;
        number[a] = g;
        x[a++] = fluidMoles[g] / mappedMoles;
      }
    }

    // Reducing temperature and molar volume with their first and second derivatives in the mole fractions.
    double[] tGradient = new double[count];
    double[] vGradient = new double[count];
    double[][] tHessian = new double[count][count];
    double[][] vHessian = new double[count][count];
    double reducingTemperature = reducingFunction(temperatureWeights, temperatureAsymmetry, number, x, tGradient,
        tHessian);
    double reducingVolume = reducingFunction(volumeWeights, volumeAsymmetry, number, x, vGradient, vHessian);
    double tau = reducingTemperature / temperature;
    double delta = molarDensity * reducingVolume;

    // Pure-fluid and departure functions at the reduced state of the mixture.
    double[] composition = new double[temperatureWeights.length];
    doubleW[][] work = new doubleW[4][4];
    for (int i = 0; i < 4; i++) {
      for (int j = 0; j < 4; j++) {
        work[i][j] = new doubleW(0.0);
      }
    }
    double[][] pure = new double[count][];
    for (int a = 0; a < count; a++) {
      int g = number[a];
      composition[g] = 1.0;
      double pureTemperature = 2.0 * temperatureWeights[g][g] / (temperatureAsymmetry[g][g] + 1.0);
      double pureVolume = 2.0 * volumeWeights[g][g] / (volumeAsymmetry[g][g] + 1.0);
      kernel.residual(pureTemperature / tau, delta / pureVolume, composition, work);
      pure[a] = reducedDerivatives(work);
      composition[g] = 0.0;
    }
    double[][][] departure = new double[count][count][];
    for (int a = 0; a < count; a++) {
      int g = number[a];
      for (int b = a + 1; b < count; b++) {
        int h = number[b];
        if (!kernel.hasDepartureFunction(g, h)) {
          continue;
        }
        composition[g] = 0.5;
        composition[h] = 0.5;
        double pairTemperature = 0.5 * temperatureWeights[g][g] / (temperatureAsymmetry[g][g] + 1.0)
            + 0.5 * temperatureWeights[h][h] / (temperatureAsymmetry[h][h] + 1.0)
            + temperatureWeights[g][h] / (temperatureAsymmetry[g][h] + 1.0);
        double pairVolume = 0.5 * volumeWeights[g][g] / (volumeAsymmetry[g][g] + 1.0)
            + 0.5 * volumeWeights[h][h] / (volumeAsymmetry[h][h] + 1.0)
            + volumeWeights[g][h] / (volumeAsymmetry[g][h] + 1.0);
        kernel.residual(pairTemperature / tau, delta / pairVolume, composition, work);
        double[] pair = reducedDerivatives(work);
        for (int k = 0; k < ORDERS; k++) {
          pair[k] = 4.0 * pair[k] - 2.0 * (pure[a][k] + pure[b][k]);
        }
        departure[a][b] = pair;
        departure[b][a] = pair;
        composition[g] = 0.0;
        composition[h] = 0.0;
      }
    }

    // Mixture function, its gradient in the mole fractions at fixed reduced state, and the weighted gradient sum.
    double[][] gradient = new double[count][ORDERS];
    double[] mixture = new double[ORDERS];
    double[] gradientSum = new double[ORDERS];
    double linear = 0.0;
    for (int a = 0; a < count; a++) {
      for (int k = 0; k < ORDERS; k++) {
        double value = pure[a][k];
        for (int b = 0; b < count; b++) {
          if (departure[a][b] != null) {
            value += x[b] * departure[a][b][k];
          }
        }
        gradient[a][k] = value;
        gradientSum[k] += x[a] * value;
        mixture[k] += 0.5 * x[a] * (value + pure[a][k]);
      }
      linear += x[a] * pure[a][VALUE];
    }

    // Derivatives in the mole numbers of the fluids: logarithms of the reduced variables and the explicit part.
    double[] lnTau = new double[count];
    double[] lnDelta = new double[count];
    double[][] explicit = new double[count][3];
    for (int a = 0; a < count; a++) {
      lnTau[a] = (tGradient[a] / reducingTemperature - 2.0) / mappedMoles;
      lnDelta[a] = 1.0 / totalMoles + (vGradient[a] / reducingVolume - 2.0) / mappedMoles;
      for (int k = 0; k < 3; k++) {
        explicit[a][k] = (gradient[a][k] - gradientSum[k]) / mappedMoles;
      }
    }

    double[] dFdN = new double[components];
    double[] dFdNdT = new double[components];
    double[] dFdNdlnV = new double[components];
    double[][] dFdNdN = new double[components][components];
    double[] slope = new double[components];
    for (int i = 0; i < components; i++) {
      int a = fluid[i] >= 1 && fluid[i] <= fluids ? position[fluid[i]] : -1;
      double tauI = a < 0 ? 0.0 : lnTau[a];
      double deltaI = a < 0 ? 1.0 / totalMoles : lnDelta[a];
      double value = a < 0 ? 0.0 : explicit[a][VALUE];
      double valueTau = a < 0 ? 0.0 : explicit[a][TAU];
      double valueDelta = a < 0 ? 0.0 : explicit[a][DELTA];
      slope[i] = value + mixture[TAU] * tauI + mixture[DELTA] * deltaI;
      dFdN[i] = mixture[VALUE] + totalMoles * slope[i];
      dFdNdT[i] = -(mixture[TAU]
          + totalMoles * (valueTau + (mixture[TAU_TAU] + mixture[TAU]) * tauI + mixture[TAU_DELTA] * deltaI))
          / temperature;
      dFdNdlnV[i] = -(mixture[DELTA]
          + totalMoles * (valueDelta + mixture[TAU_DELTA] * tauI + (mixture[DELTA_DELTA] + mixture[DELTA]) * deltaI));
      for (int j = 0; j <= i; j++) {
        int b = fluid[j] >= 1 && fluid[j] <= fluids ? position[fluid[j]] : -1;
        double tauJ = b < 0 ? 0.0 : lnTau[b];
        double deltaJ = b < 0 ? 1.0 / totalMoles : lnDelta[b];
        double tauIJ = 0.0;
        double deltaIJ = -1.0 / (totalMoles * totalMoles);
        double curvature = 0.0;
        if (a >= 0 && b >= 0) {
          double scale = mappedMoles * mappedMoles;
          tauIJ = (tHessian[a][b] / reducingTemperature
              - tGradient[a] * tGradient[b] / (reducingTemperature * reducingTemperature) + 2.0) / scale;
          deltaIJ += (vHessian[a][b] / reducingVolume - vGradient[a] * vGradient[b] / (reducingVolume * reducingVolume)
              + 2.0) / scale;
          curvature = ((departure[a][b] == null ? 0.0 : departure[a][b][VALUE]) + pure[a][VALUE] + pure[b][VALUE]
              - 2.0 * (gradient[a][VALUE] + gradient[b][VALUE]) + 3.0 * gradientSum[VALUE] - linear) / scale;
          curvature += explicit[a][TAU] * tauJ + explicit[b][TAU] * tauI + explicit[a][DELTA] * deltaJ
              + explicit[b][DELTA] * deltaI;
        } else if (a >= 0) {
          curvature = explicit[a][DELTA] * deltaJ;
        } else if (b >= 0) {
          curvature = explicit[b][DELTA] * deltaI;
        }
        curvature += mixture[TAU_TAU] * tauI * tauJ + mixture[TAU_DELTA] * (tauI * deltaJ + tauJ * deltaI)
            + mixture[DELTA_DELTA] * deltaI * deltaJ + mixture[TAU] * (tauI * tauJ + tauIJ)
            + mixture[DELTA] * (deltaI * deltaJ + deltaIJ);
        dFdNdN[i][j] = slope[i] + slope[j] + totalMoles * curvature;
        dFdNdN[j][i] = dFdNdN[i][j];
      }
    }
    return new MultiFluidResidualDerivatives(temperature, molarDensity, 1.0 + mixture[DELTA],
        1.0 + 2.0 * mixture[DELTA] + mixture[DELTA_DELTA], 1.0 + mixture[DELTA] - mixture[TAU_DELTA], dFdN, dFdNdT,
        dFdNdlnV, dFdNdN);
  }

  /**
   * Copy the reduced derivatives that the composition derivatives need out of a kernel result.
   *
   * @param derivatives kernel result, indexed by the order in inverse reduced temperature and in reduced density
   * @return the value and the first and second derivatives, in the order of the index constants of this class
   */
  private static double[] reducedDerivatives(doubleW[][] derivatives) {
    return new double[] {derivatives[0][0].val, derivatives[1][0].val, derivatives[0][1].val, derivatives[2][0].val,
        derivatives[1][1].val, derivatives[0][2].val};
  }

  /**
   * A reducing function with its gradient and Hessian in the mole fractions, taken as independent variables.
   *
   * <p>
   * The function is {@code sum_i x_i^2 * 2 * w_ii / (b_ii + 1) + sum_{i<j} 2 * w_ij * x_i * x_j * (x_i + x_j) / (b_ij *
   * x_i + x_j)}, homogeneous of the second degree.
   * </p>
   *
   * @param weights pair weights by fluid number
   * @param asymmetry pair asymmetry by fluid number
   * @param number fluid numbers in use, rising
   * @param x mole fraction of each fluid in use
   * @param gradient receives the first derivatives
   * @param hessian receives the second derivatives
   * @return value of the reducing function
   */
  private static double reducingFunction(double[][] weights, double[][] asymmetry, int[] number, double[] x,
      double[] gradient, double[][] hessian) {
    double value = 0.0;
    for (int a = 0; a < number.length; a++) {
      int g = number[a];
      double own = 2.0 * weights[g][g] / (asymmetry[g][g] + 1.0);
      value += own * x[a] * x[a];
      gradient[a] += 2.0 * own * x[a];
      hessian[a][a] += 2.0 * own;
      for (int b = a + 1; b < number.length; b++) {
        int h = number[b];
        double skew = asymmetry[g][h];
        double denominator = skew * x[a] + x[b];
        if (!(denominator > 0.0)) {
          // Both fluids are absent. The term and its gradient vanish; its curvature has no limit there.
          continue;
        }
        double weight = 2.0 * weights[g][h];
        double numerator = x[a] * x[b] * (x[a] + x[b]);
        double numeratorA = x[b] * (2.0 * x[a] + x[b]);
        double numeratorB = x[a] * (x[a] + 2.0 * x[b]);
        double square = denominator * denominator;
        value += weight * numerator / denominator;
        gradient[a] += weight * (numeratorA / denominator - skew * numerator / square);
        gradient[b] += weight * (numeratorB / denominator - numerator / square);
        hessian[a][a] += weight * (2.0 * x[b] / denominator - 2.0 * skew * numeratorA / square
            + 2.0 * skew * skew * numerator / (square * denominator));
        hessian[b][b] += weight
            * (2.0 * x[a] / denominator - 2.0 * numeratorB / square + 2.0 * numerator / (square * denominator));
        double mixed = weight * (2.0 * (x[a] + x[b]) / denominator - (numeratorA + skew * numeratorB) / square
            + 2.0 * skew * numerator / (square * denominator));
        hessian[a][b] += mixed;
        hessian[b][a] += mixed;
      }
    }
    return value;
  }
}
