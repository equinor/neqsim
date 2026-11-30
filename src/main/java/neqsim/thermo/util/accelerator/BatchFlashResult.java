package neqsim.thermo.util.accelerator;

/**
 * Results of a batch of temperature-pressure flashes.
 *
 * <p>
 * Every point has a status from {@link CubicEosKernels}: single phase, two phases or not converged. For a single-phase
 * point the vapour fraction is 1 for a vapour and 0 for a liquid, and both phase compositions equal the feed.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class BatchFlashResult {
  /** The number of components. */
  private final int components;

  /** The vapour mole fraction of every point. */
  private final double[] beta;

  /** The liquid mole fractions, {@code components} values per point. */
  private final double[] x;

  /** The vapour mole fractions, {@code components} values per point. */
  private final double[] y;

  /** The liquid and vapour compressibility factors of every point. */
  private final double[] zfac;

  /** The status code of every point. */
  private final int[] status;

  /** The liquid and vapour phase properties of every point, or null when they were not calculated. */
  private final double[] prop;

  /** The name of the backend that produced the batch. */
  private final String backendName;

  /** The number of points recalculated with the rigorous NeqSim flash. */
  private int rigorousPoints;

  /**
   * Wrap the arrays filled by a backend.
   *
   * @param components the number of components
   * @param beta the vapour mole fraction of every point
   * @param x the liquid mole fractions
   * @param y the vapour mole fractions
   * @param zfac the liquid and vapour compressibility factors
   * @param prop the liquid and vapour phase properties, or null when they were not calculated
   * @param status the status codes
   * @param backendName the name of the backend that produced the batch
   */
  BatchFlashResult(int components, double[] beta, double[] x, double[] y, double[] zfac, double[] prop, int[] status,
      String backendName) {
    this.components = components;
    this.beta = beta;
    this.x = x;
    this.y = y;
    this.zfac = zfac;
    this.prop = prop;
    this.status = status;
    this.backendName = backendName;
  }

  /**
   * Get the number of points in the batch.
   *
   * @return the number of points
   */
  public int getNumberOfPoints() {
    return status.length;
  }

  /**
   * Get the number of components.
   *
   * @return the number of components
   */
  public int getNumberOfComponents() {
    return components;
  }

  /**
   * Get the name of the backend that calculated the batch.
   *
   * @return the backend name
   */
  public String getBackendName() {
    return backendName;
  }

  /**
   * Get the status code of a point.
   *
   * @param point the point index
   * @return one of the {@code STATUS_} constants of {@link CubicEosKernels}
   */
  public int getStatus(int point) {
    return status[point];
  }

  /**
   * Tell whether a point has a vapour and a liquid phase.
   *
   * @param point the point index
   * @return true for a converged two-phase point
   */
  public boolean isTwoPhase(int point) {
    return status[point] == CubicEosKernels.STATUS_TWO_PHASE;
  }

  /**
   * Get the vapour mole fraction of a point.
   *
   * @param point the point index
   * @return the vapour mole fraction, between 0 and 1
   */
  public double getVapourFraction(int point) {
    return beta[point];
  }

  /**
   * Get the mole fraction of a component in the liquid phase of a point.
   *
   * @param point the point index
   * @param component the component index
   * @return the liquid mole fraction
   */
  public double getLiquidMoleFraction(int point, int component) {
    return x[point * components + component];
  }

  /**
   * Get the mole fraction of a component in the vapour phase of a point.
   *
   * @param point the point index
   * @param component the component index
   * @return the vapour mole fraction
   */
  public double getVapourMoleFraction(int point, int component) {
    return y[point * components + component];
  }

  /**
   * Get the compressibility factor of the liquid phase of a point, without volume translation.
   *
   * @param point the point index
   * @return the liquid compressibility factor
   */
  public double getLiquidCompressibility(int point) {
    return zfac[2 * point];
  }

  /**
   * Get the compressibility factor of the vapour phase of a point, without volume translation.
   *
   * @param point the point index
   * @return the vapour compressibility factor
   */
  public double getVapourCompressibility(int point) {
    return zfac[2 * point + 1];
  }

  /**
   * Tell whether phase properties were calculated for this batch.
   *
   * @return true for results of {@code flashWithProperties}
   */
  public boolean hasProperties() {
    return prop != null;
  }

  /**
   * Get a property of the liquid phase of a point. For a single-phase point it is the property of that phase.
   *
   * @param point the point index
   * @param property one of the {@code PROP_} constants of {@link CubicEosKernels}
   * @return the property value in the unit documented for the constant
   * @throws IllegalStateException if the batch was calculated without properties
   */
  public double getLiquidProperty(int point, int property) {
    return property(point, property);
  }

  /**
   * Get a property of the vapour phase of a point. For a single-phase point it is the property of that phase.
   *
   * @param point the point index
   * @param property one of the {@code PROP_} constants of {@link CubicEosKernels}
   * @return the property value in the unit documented for the constant
   * @throws IllegalStateException if the batch was calculated without properties
   */
  public double getVapourProperty(int point, int property) {
    return property(point, CubicEosKernels.PROP_PER_PHASE + property);
  }

  /**
   * Read one stored property value.
   *
   * @param point the point index
   * @param slot the index of the value within the property block of the point
   * @return the property value
   * @throws IllegalStateException if the batch was calculated without properties
   */
  private double property(int point, int slot) {
    if (prop == null) {
      throw new IllegalStateException("phase properties were not calculated; use flashWithProperties");
    }
    return prop[point * 2 * CubicEosKernels.PROP_PER_PHASE + slot];
  }

  /**
   * Get a copy of the vapour mole fractions of all points.
   *
   * @return the vapour mole fraction of every point
   */
  public double[] getVapourFractions() {
    return beta.clone();
  }

  /**
   * Count the points with a given status.
   *
   * @param statusCode one of the {@code STATUS_} constants of {@link CubicEosKernels}
   * @return the number of points with that status
   */
  public int count(int statusCode) {
    int count = 0;
    for (int value : status) {
      if (value == statusCode) {
        count++;
      }
    }
    return count;
  }

  /**
   * Get the number of points that were recalculated with the rigorous NeqSim flash.
   *
   * @return the number of recalculated points
   */
  public int getNumberOfRigorousPoints() {
    return rigorousPoints;
  }

  /**
   * Replace the result of one point by a rigorous flash result.
   *
   * @param point the point index
   * @param newStatus the status of the rigorous result
   * @param vapourFraction the vapour mole fraction
   * @param liquid the liquid mole fractions
   * @param vapour the vapour mole fractions
   * @param zLiquid the liquid compressibility factor
   * @param zVapour the vapour compressibility factor
   * @param properties the liquid and vapour phase properties, or null when the batch has none
   */
  void replace(int point, int newStatus, double vapourFraction, double[] liquid, double[] vapour, double zLiquid,
      double zVapour, double[] properties) {
    status[point] = newStatus;
    beta[point] = vapourFraction;
    System.arraycopy(liquid, 0, x, point * components, components);
    System.arraycopy(vapour, 0, y, point * components, components);
    zfac[2 * point] = zLiquid;
    zfac[2 * point + 1] = zVapour;
    if (prop != null && properties != null) {
      System.arraycopy(properties, 0, prop, point * 2 * CubicEosKernels.PROP_PER_PHASE,
          2 * CubicEosKernels.PROP_PER_PHASE);
    }
    rigorousPoints++;
  }
}
