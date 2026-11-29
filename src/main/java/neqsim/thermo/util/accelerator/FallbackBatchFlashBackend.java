package neqsim.thermo.util.accelerator;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Backend that tries an accelerator first and repeats the calculation in ordinary Java when the accelerator fails.
 *
 * <p>
 * A failure can be a missing or unsuitable device, a kernel the device cannot compile (for example no double precision
 * support) or a device running out of memory. After the first failure the accelerator is not tried again by this
 * instance, so a broken device costs one failed attempt only.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class FallbackBatchFlashBackend implements BatchFlashBackend {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(FallbackBatchFlashBackend.class);

  /** The accelerator backend that is tried first. */
  private final BatchFlashBackend primary;

  /** The backend that always works. */
  private final BatchFlashBackend fallback;

  /** Smallest batch that is sent to the accelerator; smaller batches are faster in ordinary Java. */
  private final int minimumAcceleratedPoints;

  /** Set after the first failure of the accelerator backend. */
  private volatile boolean primaryFailed;

  /** The backend that executed the latest call; null before the first call. */
  private volatile BatchFlashBackend lastUsed;

  /**
   * Combine an accelerator backend with a safe fallback; every batch is tried on the accelerator.
   *
   * @param primary the backend to try first
   * @param fallback the backend to use when the first one fails
   */
  public FallbackBatchFlashBackend(BatchFlashBackend primary, BatchFlashBackend fallback) {
    this(primary, fallback, 1);
  }

  /**
   * Combine an accelerator backend with a safe fallback that also takes the small batches.
   *
   * <p>
   * Starting a device kernel has a fixed cost of the order of a millisecond, so a small batch finishes sooner in
   * ordinary Java.
   * </p>
   *
   * @param primary the backend to try first
   * @param fallback the backend to use for small batches and when the first one fails
   * @param minimumAcceleratedPoints the smallest number of points that is sent to the accelerator
   */
  public FallbackBatchFlashBackend(BatchFlashBackend primary, BatchFlashBackend fallback,
      int minimumAcceleratedPoints) {
    this.primary = primary;
    this.fallback = fallback;
    this.minimumAcceleratedPoints = Math.max(1, minimumAcceleratedPoints);
  }

  /**
   * Get the name of the backend that executed the latest call, or of the accelerator before the first call.
   *
   * @return the backend name
   */
  @Override
  public String getName() {
    BatchFlashBackend used = lastUsed;
    if (used != null) {
      return used.getName();
    }
    return primaryFailed ? fallback.getName() : primary.getName();
  }

  /**
   * Decide whether a batch goes to the accelerator.
   *
   * @param points the number of points in the batch
   * @return true when the accelerator is healthy and the batch is large enough
   */
  private boolean usePrimary(int points) {
    return !primaryFailed && points >= minimumAcceleratedPoints;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAccelerated() {
    return !primaryFailed && primary.isAccelerated();
  }

  /**
   * Tell whether the accelerator backend has failed and been replaced by the fallback.
   *
   * @return true after the first accelerator failure
   */
  public boolean hasFallenBack() {
    return primaryFailed;
  }

  /**
   * Record an accelerator failure.
   *
   * @param ex the failure reported by the accelerator backend
   */
  private void disablePrimary(Throwable ex) {
    primaryFailed = true;
    logger.warn("Accelerator backend '{}' failed, continuing with '{}': {}", primary.getName(), fallback.getName(),
        ex.toString());
  }

  /** {@inheritDoc} */
  @Override
  public void tpFlash(int components, int zStride, int maxIterations, double[] par, double[] kij, double[] temperature,
      double[] pressure, double[] z, double[] beta, double[] x, double[] y, double[] zfac, int[] status) {
    if (usePrimary(status.length)) {
      try {
        primary.tpFlash(components, zStride, maxIterations, par, kij, temperature, pressure, z, beta, x, y, zfac,
            status);
        lastUsed = primary;
        return;
      } catch (RuntimeException | LinkageError ex) {
        disablePrimary(ex);
      }
    }
    lastUsed = fallback;
    fallback.tpFlash(components, zStride, maxIterations, par, kij, temperature, pressure, z, beta, x, y, zfac, status);
  }

  /** {@inheritDoc} */
  @Override
  public void tpFlashProperties(int components, int zStride, int maxIterations, double[] par, double[] kij,
      double[] cal, double[] temperature, double[] pressure, double[] z, double[] beta, double[] x, double[] y,
      double[] zfac, double[] prop, int[] status) {
    if (usePrimary(status.length)) {
      try {
        primary.tpFlashProperties(components, zStride, maxIterations, par, kij, cal, temperature, pressure, z, beta, x,
            y, zfac, prop, status);
        lastUsed = primary;
        return;
      } catch (RuntimeException | LinkageError ex) {
        disablePrimary(ex);
      }
    }
    lastUsed = fallback;
    fallback.tpFlashProperties(components, zStride, maxIterations, par, kij, cal, temperature, pressure, z, beta, x, y,
        zfac, prop, status);
  }

  /** {@inheritDoc} */
  @Override
  public void fugacity(int components, int zStride, int root, double[] par, double[] kij, double[] temperature,
      double[] pressure, double[] z, double[] lnPhi, double[] zfac) {
    if (usePrimary(zfac.length)) {
      try {
        primary.fugacity(components, zStride, root, par, kij, temperature, pressure, z, lnPhi, zfac);
        lastUsed = primary;
        return;
      } catch (RuntimeException | LinkageError ex) {
        disablePrimary(ex);
      }
    }
    lastUsed = fallback;
    fallback.fugacity(components, zStride, root, par, kij, temperature, pressure, z, lnPhi, zfac);
  }
}
