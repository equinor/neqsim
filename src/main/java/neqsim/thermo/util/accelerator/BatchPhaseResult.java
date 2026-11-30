package neqsim.thermo.util.accelerator;

/**
 * Compressibility factors and fugacity coefficients of a batch of single-phase states.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class BatchPhaseResult {
  /** The number of components. */
  private final int components;

  /** The compressibility factor of every point. */
  private final double[] zfac;

  /** The logarithmic fugacity coefficients, {@code components} values per point. */
  private final double[] lnPhi;

  /**
   * Wrap the arrays filled by a backend.
   *
   * @param components the number of components
   * @param zfac the compressibility factor of every point
   * @param lnPhi the logarithmic fugacity coefficients
   */
  BatchPhaseResult(int components, double[] zfac, double[] lnPhi) {
    this.components = components;
    this.zfac = zfac;
    this.lnPhi = lnPhi;
  }

  /**
   * Get the number of points in the batch.
   *
   * @return the number of points
   */
  public int getNumberOfPoints() {
    return zfac.length;
  }

  /**
   * Get the compressibility factor of a point, without volume translation.
   *
   * @param point the point index
   * @return the compressibility factor, NaN for unusable input
   */
  public double getCompressibility(int point) {
    return zfac[point];
  }

  /**
   * Get the natural logarithm of the fugacity coefficient of a component.
   *
   * @param point the point index
   * @param component the component index
   * @return the logarithmic fugacity coefficient
   */
  public double getLnFugacityCoefficient(int point, int component) {
    return lnPhi[point * components + component];
  }

  /**
   * Get the fugacity coefficient of a component.
   *
   * @param point the point index
   * @param component the component index
   * @return the fugacity coefficient
   */
  public double getFugacityCoefficient(int point, int component) {
    return Math.exp(lnPhi[point * components + component]);
  }
}
