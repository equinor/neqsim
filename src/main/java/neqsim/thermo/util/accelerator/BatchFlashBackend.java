package neqsim.thermo.util.accelerator;

/**
 * Execution engine for the batch kernels in {@link CubicEosKernels}.
 *
 * <p>
 * An implementation evaluates every point of a batch and writes all result arrays completely. The array layouts are
 * those documented in {@link CubicEosKernels}. Implementations signal a failure of the underlying device or runtime
 * with an unchecked exception, so that {@link FallbackBatchFlashBackend} can repeat the call in ordinary Java.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public interface BatchFlashBackend {
  /**
   * Get a short description of the engine and, when relevant, the device it runs on.
   *
   * @return the backend name
   */
  String getName();

  /**
   * Tell whether the calculations currently run on an accelerator device instead of ordinary Java code.
   *
   * @return true when an accelerator executes the kernels
   */
  boolean isAccelerated();

  /**
   * Calculate the vapour-liquid equilibrium of every point of a batch.
   *
   * @param components the number of components
   * @param zStride the number of components when every point has its own feed, 0 for one shared feed
   * @param maxIterations the maximum number of phase-split iterations per point
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara]
   * @param z the normalised feed mole fractions
   * @param beta the array receiving the vapour mole fractions
   * @param x the array receiving the liquid mole fractions
   * @param y the array receiving the vapour mole fractions of the components
   * @param zfac the array receiving the liquid and vapour compressibility factors
   * @param status the array receiving the status code of every point
   */
  void tpFlash(int components, int zStride, int maxIterations, double[] par, double[] kij, double[] temperature,
      double[] pressure, double[] z, double[] beta, double[] x, double[] y, double[] zfac, int[] status);

  /**
   * Calculate the vapour-liquid equilibrium and the phase properties of every point of a batch.
   *
   * @param components the number of components
   * @param zStride the number of components when every point has its own feed, 0 for one shared feed
   * @param maxIterations the maximum number of phase-split iterations per point
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param cal the caloric parameter array
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara]
   * @param z the normalised feed mole fractions
   * @param beta the array receiving the vapour mole fractions
   * @param x the array receiving the liquid mole fractions
   * @param y the array receiving the vapour mole fractions of the components
   * @param zfac the array receiving the liquid and vapour compressibility factors
   * @param prop the array receiving the liquid and vapour phase properties
   * @param status the array receiving the status code of every point
   */
  void tpFlashProperties(int components, int zStride, int maxIterations, double[] par, double[] kij, double[] cal,
      double[] temperature, double[] pressure, double[] z, double[] beta, double[] x, double[] y, double[] zfac,
      double[] prop, int[] status);

  /**
   * Calculate the compressibility factor and logarithmic fugacity coefficients of every point of a batch.
   *
   * @param components the number of components
   * @param zStride the number of components when every point has its own composition, 0 for one shared composition
   * @param root the volume root selector, see {@link CubicEosKernels#ROOT_STABLE}
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara]
   * @param z the normalised mole fractions
   * @param lnPhi the array receiving the logarithmic fugacity coefficients
   * @param zfac the array receiving the compressibility factors
   */
  void fugacity(int components, int zStride, int root, double[] par, double[] kij, double[] temperature,
      double[] pressure, double[] z, double[] lnPhi, double[] zfac);
}
