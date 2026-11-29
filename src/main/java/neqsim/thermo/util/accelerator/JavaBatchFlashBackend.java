package neqsim.thermo.util.accelerator;

import java.util.stream.IntStream;

/**
 * Ordinary Java execution of the batch kernels, used whenever no accelerator is available.
 *
 * <p>
 * Small batches run on the calling thread. Batches of at least the parallel threshold are spread over the common
 * fork-join pool; the points are independent, so the results do not depend on the number of threads.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class JavaBatchFlashBackend implements BatchFlashBackend {
  /** Default batch size from which the points are evaluated on several threads. */
  public static final int DEFAULT_PARALLEL_THRESHOLD = 64;

  /** Batch size from which the points are evaluated on several threads. */
  private final int parallelThreshold;

  /**
   * Create a backend that uses several threads for batches of {@value #DEFAULT_PARALLEL_THRESHOLD} points or more.
   */
  public JavaBatchFlashBackend() {
    this(DEFAULT_PARALLEL_THRESHOLD);
  }

  /**
   * Create a backend with a chosen threading limit.
   *
   * @param parallelThreshold the batch size from which several threads are used; {@link Integer#MAX_VALUE} keeps all
   * work on the calling thread
   */
  public JavaBatchFlashBackend(int parallelThreshold) {
    this.parallelThreshold = Math.max(1, parallelThreshold);
  }

  /** {@inheritDoc} */
  @Override
  public String getName() {
    return parallelThreshold == Integer.MAX_VALUE ? "Java (single thread)" : "Java (parallel streams)";
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAccelerated() {
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public void tpFlash(final int components, final int zStride, final int maxIterations, final double[] par,
      final double[] kij, final double[] temperature, final double[] pressure, final double[] z, final double[] beta,
      final double[] x, final double[] y, final double[] zfac, final int[] status) {
    final int points = status.length;
    final double[] work = new double[points * CubicEosKernels.WORK_BLOCKS * components];
    if (points >= parallelThreshold) {
      IntStream.range(0, points).parallel().forEach(i -> status[i] = CubicEosKernels.flashPoint(i, components, zStride,
          maxIterations, par, kij, temperature, pressure, z, beta, x, y, zfac, work));
    } else {
      for (int i = 0; i < points; i++) {
        status[i] = CubicEosKernels.flashPoint(i, components, zStride, maxIterations, par, kij, temperature, pressure,
            z, beta, x, y, zfac, work);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void tpFlashProperties(final int components, final int zStride, final int maxIterations, final double[] par,
      final double[] kij, final double[] cal, final double[] temperature, final double[] pressure, final double[] z,
      final double[] beta, final double[] x, final double[] y, final double[] zfac, final double[] prop,
      final int[] status) {
    final int points = status.length;
    final double[] work = new double[points * CubicEosKernels.WORK_BLOCKS * components];
    if (points >= parallelThreshold) {
      IntStream.range(0, points).parallel().forEach(i -> status[i] = CubicEosKernels.flashPropertiesPoint(i, components,
          zStride, maxIterations, par, kij, cal, temperature, pressure, z, beta, x, y, zfac, prop, work));
    } else {
      for (int i = 0; i < points; i++) {
        status[i] = CubicEosKernels.flashPropertiesPoint(i, components, zStride, maxIterations, par, kij, cal,
            temperature, pressure, z, beta, x, y, zfac, prop, work);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void fugacity(final int components, final int zStride, final int root, final double[] par, final double[] kij,
      final double[] temperature, final double[] pressure, final double[] z, final double[] lnPhi,
      final double[] zfac) {
    final int points = zfac.length;
    final double[] work = new double[points * components];
    if (points >= parallelThreshold) {
      IntStream.range(0, points).parallel().forEach(i -> zfac[i] = CubicEosKernels.fugacityPoint(i, components, zStride,
          root, par, kij, temperature, pressure, z, lnPhi, work));
    } else {
      for (int i = 0; i < points; i++) {
        zfac[i] = CubicEosKernels.fugacityPoint(i, components, zStride, root, par, kij, temperature, pressure, z, lnPhi,
            work);
      }
    }
  }
}
