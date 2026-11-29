package neqsim.thermo.util.accelerator;

import java.lang.reflect.Method;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Selects the engine that executes the batch kernels.
 *
 * <p>
 * The default is automatic: TornadoVM is used when the optional TornadoVM backend class and the TornadoVM runtime are
 * on the class path and TornadoVM reports a GPU (or other accelerator) device. In every other case the kernels run as
 * ordinary Java code. A failing accelerator is replaced by the Java engine at run time, see
 * {@link FallbackBatchFlashBackend}.
 * </p>
 *
 * <table>
 * <caption>System properties read by the automatic selection</caption>
 * <tr>
 * <th>Property</th>
 * <th>Values</th>
 * <th>Meaning</th>
 * </tr>
 * <tr>
 * <td>{@value #MODE_PROPERTY}</td>
 * <td>{@code auto} (default), {@code java}, {@code tornadovm}</td>
 * <td>{@code java} never uses TornadoVM; {@code tornadovm} also accepts OpenCL CPU devices</td>
 * </tr>
 * <tr>
 * <td>{@value #ALLOW_CPU_PROPERTY}</td>
 * <td>{@code false} (default), {@code true}</td>
 * <td>let the automatic mode use an OpenCL CPU device when TornadoVM reports no GPU</td>
 * </tr>
 * <tr>
 * <td>{@value #MIN_POINTS_PROPERTY}</td>
 * <td>points, default {@value #DEFAULT_MIN_POINTS} ({@code 1} in {@code tornadovm} mode)</td>
 * <td>batches with fewer points run in ordinary Java, because starting a device kernel costs about a millisecond</td>
 * </tr>
 * </table>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class BatchFlashBackends {
  /** System property that selects the backend. */
  public static final String MODE_PROPERTY = "neqsim.accelerator";

  /** System property that lets the automatic mode use an OpenCL CPU device. */
  public static final String ALLOW_CPU_PROPERTY = "neqsim.accelerator.allowCpuDevice";

  /** System property with the smallest batch the automatic mode sends to the accelerator. */
  public static final String MIN_POINTS_PROPERTY = "neqsim.accelerator.minPoints";

  /** Default smallest batch the automatic mode sends to the accelerator. */
  public static final int DEFAULT_MIN_POINTS = 1024;

  /** Name of the optional TornadoVM backend class, compiled only with the {@code tornadovm} Maven profile. */
  static final String TORNADO_BACKEND_CLASS = "neqsim.thermo.util.accelerator.TornadoBatchFlashBackend";

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(BatchFlashBackends.class);

  /** Private lock guarding selection and reset of the shared backend. */
  private static final Object DEFAULT_BACKEND_LOCK = new Object();

  /** The automatically selected backend, created on first use. */
  private static BatchFlashBackend defaultBackend;

  /**
   * Hidden constructor of the static factory.
   */
  private BatchFlashBackends() {
  }

  /**
   * Get the backend chosen from the system properties and the available hardware.
   *
   * @return the shared default backend, never null
   */
  public static BatchFlashBackend getDefault() {
    synchronized (DEFAULT_BACKEND_LOCK) {
      if (defaultBackend == null) {
        defaultBackend = select(System.getProperty(MODE_PROPERTY, "auto"), Boolean.getBoolean(ALLOW_CPU_PROPERTY));
        logger.info("NeqSim batch flash backend: {}", defaultBackend.getName());
      }
      return defaultBackend;
    }
  }

  /**
   * Forget the cached default backend so that the next {@link #getDefault()} call selects again.
   */
  public static void reset() {
    synchronized (DEFAULT_BACKEND_LOCK) {
      defaultBackend = null;
    }
  }

  /**
   * Create the ordinary Java backend.
   *
   * @return a new Java backend
   */
  public static BatchFlashBackend java() {
    return new JavaBatchFlashBackend();
  }

  /**
   * Select a backend for a mode.
   *
   * @param mode {@code auto}, {@code java} or {@code tornadovm}; unknown values are treated as {@code auto}
   * @param allowCpuDevice true to accept an OpenCL CPU device in automatic mode
   * @return the selected backend, never null
   */
  static BatchFlashBackend select(String mode, boolean allowCpuDevice) {
    String selected = mode == null ? "auto" : mode.trim().toLowerCase(java.util.Locale.ROOT);
    BatchFlashBackend javaBackend = java();
    if ("java".equals(selected) || "off".equals(selected)) {
      return javaBackend;
    }
    BatchFlashBackend accelerated = createTornado("tornadovm".equals(selected) || allowCpuDevice);
    if (accelerated == null) {
      return javaBackend;
    }
    int minimumPoints = Integer.getInteger(MIN_POINTS_PROPERTY, "tornadovm".equals(selected) ? 1 : DEFAULT_MIN_POINTS);
    return new FallbackBatchFlashBackend(accelerated, javaBackend, minimumPoints);
  }

  /**
   * Try to create the TornadoVM backend.
   *
   * <p>
   * The backend class is loaded by reflection because it needs Java 21 and the TornadoVM libraries, which are not
   * required by NeqSim itself.
   * </p>
   *
   * @param allowCpuDevice true to accept an OpenCL CPU device when no GPU is found
   * @return the TornadoVM backend, or null when TornadoVM or a suitable device is not available
   */
  public static BatchFlashBackend createTornado(boolean allowCpuDevice) {
    try {
      Class<?> type = Class.forName(TORNADO_BACKEND_CLASS);
      Method factory = type.getMethod("create", boolean.class);
      Object backend = factory.invoke(null, Boolean.valueOf(allowCpuDevice));
      if (backend instanceof BatchFlashBackend) {
        return (BatchFlashBackend) backend;
      }
      logger.debug("TornadoVM is present but reports no suitable device");
    } catch (ClassNotFoundException ex) {
      logger.debug("TornadoVM backend is not on the class path");
    } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
      logger.debug("TornadoVM backend is not usable: {}", ex.toString());
    }
    return null;
  }
}
