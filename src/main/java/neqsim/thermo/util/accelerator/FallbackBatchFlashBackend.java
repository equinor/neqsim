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

  /** Set after the first failure of the accelerator backend. */
  private volatile boolean primaryFailed;

  /**
   * Combine an accelerator backend with a safe fallback.
   *
   * @param primary the backend to try first
   * @param fallback the backend to use when the first one fails
   */
  public FallbackBatchFlashBackend(BatchFlashBackend primary, BatchFlashBackend fallback) {
    this.primary = primary;
    this.fallback = fallback;
  }

  /** {@inheritDoc} */
  @Override
  public String getName() {
    return primaryFailed ? fallback.getName() : primary.getName();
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
    if (!primaryFailed) {
      try {
        primary.tpFlash(components, zStride, maxIterations, par, kij, temperature, pressure, z, beta, x, y, zfac,
            status);
        return;
      } catch (RuntimeException | LinkageError ex) {
        disablePrimary(ex);
      }
    }
    fallback.tpFlash(components, zStride, maxIterations, par, kij, temperature, pressure, z, beta, x, y, zfac, status);
  }

  /** {@inheritDoc} */
  @Override
  public void fugacity(int components, int zStride, int root, double[] par, double[] kij, double[] temperature,
      double[] pressure, double[] z, double[] lnPhi, double[] zfac) {
    if (!primaryFailed) {
      try {
        primary.fugacity(components, zStride, root, par, kij, temperature, pressure, z, lnPhi, zfac);
        return;
      } catch (RuntimeException | LinkageError ex) {
        disablePrimary(ex);
      }
    }
    fallback.fugacity(components, zStride, root, par, kij, temperature, pressure, z, lnPhi, zfac);
  }
}
