package neqsim.thermo.phase;

/**
 * A function of the packing fraction together with its derivatives, for use in SAFT equations of state.
 *
 * <p>
 * The function is stored as the coefficients of its truncated Taylor series around the current packing fraction
 * &eta;<sub>0</sub>:
 * </p>
 *
 * <pre>
 * f(eta0 + h) = c[0] + c[1] h + c[2] h^2 + ... + c[order] h^order
 * </pre>
 *
 * <p>
 * Each arithmetic operation works on the whole series. A formula that is written once with these operations therefore
 * gives the value and all derivatives, k! c[k], without hand-derived expressions and without step sizes. The
 * derivatives have the same relative accuracy as the value. Numerical differences lose about half of the digits for
 * every level, which makes a difference of a difference useless.
 * </p>
 *
 * <p>
 * The objects are immutable. Operations on two series of different order return the lower order, because the higher
 * coefficients are not known.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
final class PackingFractionSeries {
  /** Taylor coefficients, where index k belongs to the power k. */
  private final double[] coefficients;

  /**
   * Creates a series that takes ownership of its coefficients.
   *
   * @param coefficients Taylor coefficients
   */
  private PackingFractionSeries(double[] coefficients) {
    this.coefficients = coefficients;
  }

  /**
   * Creates the series of the packing fraction itself.
   *
   * @param packingFraction the packing fraction to expand around
   * @param order the highest derivative to keep, zero or larger
   * @return the series eta0 + h
   */
  static PackingFractionSeries variable(double packingFraction, int order) {
    double[] result = new double[order + 1];
    result[0] = packingFraction;
    if (order > 0) {
      result[1] = 1.0;
    }
    return new PackingFractionSeries(result);
  }

  /**
   * Creates a series that does not depend on the packing fraction.
   *
   * @param value the constant value
   * @param order the highest derivative to keep, zero or larger
   * @return the constant series
   */
  static PackingFractionSeries constant(double value, int order) {
    double[] result = new double[order + 1];
    result[0] = value;
    return new PackingFractionSeries(result);
  }

  /**
   * Returns the highest derivative that is known.
   *
   * @return the order of the series
   */
  int order() {
    return coefficients.length - 1;
  }

  /**
   * Returns the value at the expansion point.
   *
   * @return the function value
   */
  double value() {
    return coefficients[0];
  }

  /**
   * Returns a derivative with respect to the packing fraction at the expansion point.
   *
   * @param degree the number of differentiations, from zero to the order of the series
   * @return the derivative, degree! c[degree]
   */
  double derivative(int degree) {
    double result = coefficients[degree];
    for (int factor = 2; factor <= degree; factor++) {
      result *= factor;
    }
    return result;
  }

  /**
   * Differentiates the whole series once. The order of the result is one lower.
   *
   * @return the series of the derivative
   */
  PackingFractionSeries differentiate() {
    double[] result = new double[coefficients.length - 1];
    for (int k = 0; k < result.length; k++) {
      result[k] = (k + 1) * coefficients[k + 1];
    }
    return new PackingFractionSeries(result);
  }

  /**
   * Adds a constant.
   *
   * @param value the constant
   * @return this + value
   */
  PackingFractionSeries plus(double value) {
    double[] result = coefficients.clone();
    result[0] += value;
    return new PackingFractionSeries(result);
  }

  /**
   * Adds a scaled series. The combined operation avoids a temporary object in sums.
   *
   * @param factor the factor
   * @param other the series to scale and add
   * @return this + factor * other
   */
  PackingFractionSeries plus(double factor, PackingFractionSeries other) {
    double[] result = new double[commonLength(other)];
    for (int k = 0; k < result.length; k++) {
      result[k] = coefficients[k] + factor * other.coefficients[k];
    }
    return new PackingFractionSeries(result);
  }

  /**
   * Multiplies with a constant.
   *
   * @param factor the constant
   * @return factor * this
   */
  PackingFractionSeries times(double factor) {
    double[] result = new double[coefficients.length];
    for (int k = 0; k < result.length; k++) {
      result[k] = factor * coefficients[k];
    }
    return new PackingFractionSeries(result);
  }

  /**
   * Multiplies with another series (Cauchy product).
   *
   * @param other the other factor
   * @return this * other
   */
  PackingFractionSeries times(PackingFractionSeries other) {
    double[] result = new double[commonLength(other)];
    for (int k = 0; k < result.length; k++) {
      double sum = 0.0;
      for (int i = 0; i <= k; i++) {
        sum += coefficients[i] * other.coefficients[k - i];
      }
      result[k] = sum;
    }
    return new PackingFractionSeries(result);
  }

  /**
   * Divides by another series. The quotient q follows from q * other = this, solved for one coefficient at a time.
   *
   * @param other the denominator, which must not be zero at the expansion point
   * @return this / other
   */
  PackingFractionSeries dividedBy(PackingFractionSeries other) {
    double[] result = new double[commonLength(other)];
    for (int k = 0; k < result.length; k++) {
      double sum = coefficients[k];
      for (int i = 0; i < k; i++) {
        sum -= result[i] * other.coefficients[k - i];
      }
      result[k] = sum / other.coefficients[0];
    }
    return new PackingFractionSeries(result);
  }

  /**
   * Calculates the exponential. The coefficients of e = exp(f) follow from e' = f' e.
   *
   * @return exp(this)
   */
  PackingFractionSeries exp() {
    double[] result = new double[coefficients.length];
    result[0] = Math.exp(coefficients[0]);
    for (int k = 1; k < result.length; k++) {
      double sum = 0.0;
      for (int i = 1; i <= k; i++) {
        sum += i * coefficients[i] * result[k - i];
      }
      result[k] = sum / k;
    }
    return new PackingFractionSeries(result);
  }

  /**
   * Calculates the natural logarithm. The coefficients of l = ln(f) follow from f l' = f'.
   *
   * @return ln(this)
   */
  PackingFractionSeries log() {
    double[] result = new double[coefficients.length];
    result[0] = Math.log(coefficients[0]);
    for (int k = 1; k < result.length; k++) {
      double sum = k * coefficients[k];
      for (int i = 1; i < k; i++) {
        sum -= i * result[i] * coefficients[k - i];
      }
      result[k] = sum / (k * coefficients[0]);
    }
    return new PackingFractionSeries(result);
  }

  /**
   * Checks that all coefficients are finite numbers.
   *
   * @return true if no coefficient is infinite or NaN
   */
  boolean isFinite() {
    for (double coefficient : coefficients) {
      if (!Double.isFinite(coefficient)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Returns the number of coefficients that are known for both series.
   *
   * @param other the other series
   * @return the smaller number of coefficients
   */
  private int commonLength(PackingFractionSeries other) {
    return Math.min(coefficients.length, other.coefficients.length);
  }
}
