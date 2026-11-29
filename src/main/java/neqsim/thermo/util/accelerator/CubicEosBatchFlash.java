package neqsim.thermo.util.accelerator;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Batch temperature-pressure flash and fugacity calculations for an SRK or PR fluid.
 *
 * <p>
 * Many independent states of one fluid model are evaluated in a single call. This is the form in which the cubic
 * equation-of-state work of a process simulation can run on a GPU: one flash is far too small to offload, a batch of
 * thousands is not. The calculation uses TornadoVM when it is available with a GPU and ordinary Java otherwise, see
 * {@link BatchFlashBackends}.
 * </p>
 *
 * <p>
 * The batch kernels solve vapour-liquid equilibrium only (no aqueous or second liquid phase, no solids) and report the
 * few points they cannot converge. Those points are recalculated with the ordinary NeqSim flash when the rigorous
 * fallback is enabled, which is the default.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class CubicEosBatchFlash {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(CubicEosBatchFlash.class);

  /** The flat-array model of the fluid. */
  private final CubicEosBatchModel model;

  /** The engine that executes the kernels. */
  private final BatchFlashBackend backend;

  /** A private copy of the fluid used for rigorous recalculation of unconverged points. */
  private final SystemInterface template;

  /** The maximum number of phase-split iterations per point. */
  private int maxIterations = 400;

  /** Whether unconverged points are recalculated with the ordinary NeqSim flash. */
  private boolean rigorousFallback = true;

  /**
   * Create a batch calculator with the automatically selected backend.
   *
   * @param system an SRK or PR fluid with the classic mixing rule set; it is copied, not modified
   * @throws UnsupportedOperationException if the fluid uses a model the batch kernels do not implement
   */
  public CubicEosBatchFlash(SystemInterface system) {
    this(system, BatchFlashBackends.getDefault());
  }

  /**
   * Create a batch calculator with a chosen backend.
   *
   * @param system an SRK or PR fluid with the classic mixing rule set; it is copied, not modified
   * @param backend the engine that executes the kernels
   * @throws UnsupportedOperationException if the fluid uses a model the batch kernels do not implement
   */
  public CubicEosBatchFlash(SystemInterface system, BatchFlashBackend backend) {
    this.model = CubicEosBatchModel.fromSystem(system);
    this.backend = backend;
    this.template = system.clone();
  }

  /**
   * Tell whether a fluid can be calculated with the batch kernels.
   *
   * @param system the fluid to check
   * @return true when the fluid uses SRK or PR with the classic mixing rule and standard alpha function
   */
  public static boolean isSupported(SystemInterface system) {
    return CubicEosBatchModel.isSupported(system);
  }

  /**
   * Get the flat-array model of the fluid.
   *
   * @return the batch model
   */
  public CubicEosBatchModel getModel() {
    return model;
  }

  /**
   * Get the engine that executes the kernels.
   *
   * @return the backend
   */
  public BatchFlashBackend getBackend() {
    return backend;
  }

  /**
   * Set the maximum number of phase-split iterations per point.
   *
   * @param maxIterations the iteration limit, at least 1
   */
  public void setMaxIterations(int maxIterations) {
    this.maxIterations = Math.max(1, maxIterations);
  }

  /**
   * Choose whether points the batch kernel cannot converge are recalculated with the ordinary NeqSim flash.
   *
   * @param rigorousFallback true to recalculate unconverged points (default)
   */
  public void setRigorousFallback(boolean rigorousFallback) {
    this.rigorousFallback = rigorousFallback;
  }

  /**
   * Flash the fluid composition at many temperature-pressure points.
   *
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara], same length as {@code temperature}
   * @return the phase split of every point
   */
  public BatchFlashResult flash(double[] temperature, double[] pressure) {
    return run(temperature, pressure, model.feed(), 0);
  }

  /**
   * Flash many points that each have their own overall composition.
   *
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara], same length as {@code temperature}
   * @param moleFractions the overall mole fractions, one block of all components per point; each block is normalised
   * @return the phase split of every point
   */
  public BatchFlashResult flash(double[] temperature, double[] pressure, double[] moleFractions) {
    int n = model.getNumberOfComponents();
    return run(temperature, pressure, normalise(moleFractions, temperature.length, n), n);
  }

  /**
   * Calculate compressibility factors and fugacity coefficients of the fluid composition at many points.
   *
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara], same length as {@code temperature}
   * @param root the volume root: {@link CubicEosKernels#ROOT_LIQUID}, {@link CubicEosKernels#ROOT_VAPOUR} or
   * {@link CubicEosKernels#ROOT_STABLE}
   * @return the single-phase properties of every point
   */
  public BatchPhaseResult fugacity(double[] temperature, double[] pressure, int root) {
    checkLengths(temperature, pressure);
    int n = model.getNumberOfComponents();
    double[] zfac = new double[temperature.length];
    double[] lnPhi = new double[temperature.length * n];
    if (temperature.length > 0) {
      backend.fugacity(n, 0, root, model.par(), model.kij(), temperature, pressure, model.feed(), lnPhi, zfac);
    }
    return new BatchPhaseResult(n, zfac, lnPhi);
  }

  /**
   * Check that the temperature and pressure arrays describe the same points.
   *
   * @param temperature the temperatures
   * @param pressure the pressures
   */
  private static void checkLengths(double[] temperature, double[] pressure) {
    if (temperature == null || pressure == null || temperature.length != pressure.length) {
      throw new IllegalArgumentException("temperature and pressure must be arrays of the same length");
    }
  }

  /**
   * Copy and normalise per-point compositions.
   *
   * @param moleFractions the compositions, one block of all components per point
   * @param points the number of points
   * @param n the number of components
   * @return the normalised compositions
   */
  private static double[] normalise(double[] moleFractions, int points, int n) {
    if (moleFractions == null || moleFractions.length != points * n) {
      throw new IllegalArgumentException(
          "moleFractions must hold " + n + " values for each of the " + points + " points");
    }
    double[] z = new double[moleFractions.length];
    for (int i = 0; i < points; i++) {
      double sum = 0.0;
      for (int k = 0; k < n; k++) {
        sum += Math.max(0.0, moleFractions[i * n + k]);
      }
      for (int k = 0; k < n; k++) {
        z[i * n + k] = sum > 0.0 ? Math.max(0.0, moleFractions[i * n + k]) / sum : Double.NaN;
      }
    }
    return z;
  }

  /**
   * Run the batch flash and the optional rigorous recalculation.
   *
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara]
   * @param z the normalised feed, shared or one block per point
   * @param zStride 0 for a shared feed, the number of components for one feed per point
   * @return the phase split of every point
   */
  private BatchFlashResult run(double[] temperature, double[] pressure, double[] z, int zStride) {
    checkLengths(temperature, pressure);
    int n = model.getNumberOfComponents();
    int points = temperature.length;
    double[] beta = new double[points];
    double[] x = new double[points * n];
    double[] y = new double[points * n];
    double[] zfac = new double[2 * points];
    int[] status = new int[points];
    if (points > 0) {
      backend.tpFlash(n, zStride, maxIterations, model.par(), model.kij(), temperature, pressure, z, beta, x, y, zfac,
          status);
    }
    BatchFlashResult result = new BatchFlashResult(n, beta, x, y, zfac, status, backend.getName());
    if (rigorousFallback) {
      for (int i = 0; i < points; i++) {
        if (status[i] == CubicEosKernels.STATUS_NOT_CONVERGED) {
          recalculate(result, i, temperature[i], pressure[i], z, i * zStride);
        }
      }
    }
    return result;
  }

  /**
   * Recalculate one point with the ordinary NeqSim flash.
   *
   * @param result the batch result to update
   * @param point the point index
   * @param temperature the temperature [K]
   * @param pressure the pressure [bara]
   * @param z the array holding the feed of the point
   * @param zo the offset of the feed in {@code z}
   */
  private void recalculate(BatchFlashResult result, int point, double temperature, double pressure, double[] z,
      int zo) {
    int n = model.getNumberOfComponents();
    try {
      SystemInterface fluid = template.clone();
      double[] feed = new double[n];
      System.arraycopy(z, zo, feed, 0, n);
      fluid.setMolarComposition(feed);
      fluid.setTemperature(temperature);
      fluid.setPressure(pressure);
      new ThermodynamicOperations(fluid).TPflash();
      double[] liquid = new double[n];
      double[] vapour = new double[n];
      PhaseInterface first = fluid.getPhase(0);
      if (fluid.getNumberOfPhases() > 1) {
        PhaseInterface second = fluid.getPhase(1);
        for (int k = 0; k < n; k++) {
          vapour[k] = first.getComponent(k).getx();
          liquid[k] = second.getComponent(k).getx();
        }
        result.replace(point, CubicEosKernels.STATUS_TWO_PHASE, first.getBeta(), liquid, vapour, second.getZ(),
            first.getZ());
      } else {
        result.replace(point, CubicEosKernels.STATUS_SINGLE_PHASE, first.getType() == PhaseType.GAS ? 1.0 : 0.0, feed,
            feed, first.getZ(), first.getZ());
      }
    } catch (RuntimeException ex) {
      logger.warn("Rigorous recalculation of batch point {} failed: {}", Integer.valueOf(point), ex.toString());
    }
  }
}
