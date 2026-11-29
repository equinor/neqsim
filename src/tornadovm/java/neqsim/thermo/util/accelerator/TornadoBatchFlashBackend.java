package neqsim.thermo.util.accelerator;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import uk.ac.manchester.tornado.api.ImmutableTaskGraph;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoBackend;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.annotations.Parallel;
import uk.ac.manchester.tornado.api.common.TornadoDevice;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.enums.TornadoDeviceType;

/**
 * TornadoVM execution of the batch kernels in {@link CubicEosKernels} on a GPU or other OpenCL device.
 *
 * <p>
 * This class is the only NeqSim source that needs the TornadoVM libraries and Java 21. It is compiled by the
 * {@code tornadovm} Maven profile and is loaded by reflection from {@link BatchFlashBackends}, so NeqSim builds and
 * runs without it. TornadoVM translates the bytecode of the kernel methods, which are ordinary Java 8 code shared with
 * {@link JavaBatchFlashBackend}, to the device.
 * </p>
 *
 * <p>
 * A batch is processed in chunks of a power-of-two size. The compiled execution plan and its device buffers are kept
 * per chunk size and number of components, so only the first call for a new size pays for kernel compilation. Every
 * failure of the TornadoVM runtime or the device is reported as an {@link IllegalStateException}, which makes
 * {@link FallbackBatchFlashBackend} repeat the calculation in ordinary Java.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class TornadoBatchFlashBackend implements BatchFlashBackend, AutoCloseable {
  /** System property with the maximum number of points sent to the device in one execution. */
  public static final String CHUNK_PROPERTY = "neqsim.accelerator.chunkSize";

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(TornadoBatchFlashBackend.class);

  /** Smallest chunk size; smaller batches are padded to this size. */
  private static final int MIN_CHUNK = 128;

  /** Default maximum chunk size. */
  private static final int DEFAULT_MAX_CHUNK = 1 << 17;

  /** Maximum number of compiled execution plans kept alive. */
  private static final int MAX_SESSIONS = 6;

  /** The device that executes the kernels. */
  private final TornadoDevice device;

  /** Description of the device for log and result output. */
  private final String deviceDescription;

  /** Maximum number of points per execution. */
  private final int maxChunk;

  /** Compiled plans and their buffers, least recently used first. */
  private final LinkedHashMap<String, Session> sessions = new LinkedHashMap<String, Session>(8, 0.75f, true);

  /** Counter that keeps task-graph names unique. */
  private int graphCounter;

  /**
   * Buffers and compiled plan of one kernel for one chunk size.
   */
  private static final class Session {
    /** Number of points per execution. */
    private int capacity;
    /** Mixture parameter buffer. */
    private double[] par;
    /** Binary interaction parameter buffer. */
    private double[] kij;
    /** Temperature buffer. */
    private double[] temperature;
    /** Pressure buffer. */
    private double[] pressure;
    /** Composition buffer. */
    private double[] z;
    /** Vapour fraction buffer. */
    private double[] beta;
    /** Liquid composition or fugacity coefficient buffer. */
    private double[] x;
    /** Vapour composition buffer. */
    private double[] y;
    /** Compressibility factor buffer. */
    private double[] zfac;
    /** Caloric parameter buffer. */
    private double[] cal;
    /** Phase property buffer. */
    private double[] prop;
    /** Status buffer. */
    private int[] status;
    /** Work buffer. */
    private double[] work;
    /** The compiled execution plan. */
    private TornadoExecutionPlan plan;

    /**
     * Create an empty session.
     */
    private Session() {
    }
  }

  /**
   * Create a backend on a device.
   *
   * @param device the TornadoVM device
   */
  private TornadoBatchFlashBackend(TornadoDevice device) {
    this.device = device;
    this.deviceDescription = "TornadoVM " + device.getDeviceType() + " " + device.getDescription();
    this.maxChunk = Math.max(MIN_CHUNK, Integer.highestOneBit(Integer.getInteger(CHUNK_PROPERTY, DEFAULT_MAX_CHUNK)));
  }

  /**
   * Create the backend when TornadoVM reports a suitable device. Called by reflection from
   * {@link BatchFlashBackends#createTornado(boolean)}.
   *
   * @param allowCpuDevice true to accept an OpenCL CPU device when no GPU or accelerator is found
   * @return the backend, or null when no suitable device exists
   */
  public static BatchFlashBackend create(boolean allowCpuDevice) {
    TornadoDevice device = findDevice(allowCpuDevice);
    if (device == null) {
      return null;
    }
    TornadoBatchFlashBackend backend = new TornadoBatchFlashBackend(device);
    logger.info("TornadoVM batch flash device: {}", backend.deviceDescription);
    return backend;
  }

  /**
   * Find the device to run on: the first GPU or accelerator, otherwise optionally the first CPU device.
   *
   * @param allowCpuDevice true to accept an OpenCL CPU device when no GPU or accelerator is found
   * @return the device, or null when no suitable device exists
   */
  static TornadoDevice findDevice(boolean allowCpuDevice) {
    TornadoDevice cpu = null;
    for (TornadoBackend backend : TornadoExecutionPlan.getTornadoDeviceMap().getAllBackends()) {
      for (int index = 0; index < backend.getNumDevices(); index++) {
        TornadoDevice candidate = backend.getDevice(index);
        TornadoDeviceType type = candidate.getDeviceType();
        if (type == TornadoDeviceType.GPU || type == TornadoDeviceType.ACCELERATOR) {
          return candidate;
        }
        if (cpu == null && type == TornadoDeviceType.CPU) {
          cpu = candidate;
        }
      }
    }
    return allowCpuDevice ? cpu : null;
  }

  /**
   * Flash kernel compiled by TornadoVM; the loop over the points runs in parallel on the device.
   *
   * @param n the number of components
   * @param zStride the number of components when every point has its own feed, 0 for one shared feed
   * @param maxIter the maximum number of phase-split iterations per point
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara]
   * @param z the feed mole fractions
   * @param beta the vapour mole fractions
   * @param x the liquid mole fractions
   * @param y the vapour mole fractions of the components
   * @param zfac the compressibility factors
   * @param status the status codes
   * @param work the work array
   */
  public static void flashTask(int n, int zStride, int maxIter, double[] par, double[] kij, double[] temperature,
      double[] pressure, double[] z, double[] beta, double[] x, double[] y, double[] zfac, int[] status,
      double[] work) {
    for (@Parallel
    int i = 0; i < status.length; i++) {
      status[i] = CubicEosKernels.flashPoint(i, n, zStride, maxIter, par, kij, temperature, pressure, z, beta, x, y,
          zfac, work);
    }
  }

  /**
   * Flash-with-properties kernel compiled by TornadoVM; the loop over the points runs in parallel on the device.
   *
   * @param n the number of components
   * @param zStride the number of components when every point has its own feed, 0 for one shared feed
   * @param maxIter the maximum number of phase-split iterations per point
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters
   * @param cal the caloric parameter array
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara]
   * @param z the feed mole fractions
   * @param beta the vapour mole fractions
   * @param x the liquid mole fractions
   * @param y the vapour mole fractions of the components
   * @param zfac the compressibility factors
   * @param prop the liquid and vapour phase properties
   * @param status the status codes
   * @param work the work array
   */
  public static void flashPropertiesTask(int n, int zStride, int maxIter, double[] par, double[] kij, double[] cal,
      double[] temperature, double[] pressure, double[] z, double[] beta, double[] x, double[] y, double[] zfac,
      double[] prop, int[] status, double[] work) {
    for (@Parallel
    int i = 0; i < status.length; i++) {
      status[i] = CubicEosKernels.flashPropertiesPoint(i, n, zStride, maxIter, par, kij, cal, temperature, pressure, z,
          beta, x, y, zfac, prop, work);
    }
  }

  /**
   * Fugacity kernel compiled by TornadoVM; the loop over the points runs in parallel on the device.
   *
   * @param n the number of components
   * @param zStride the number of components when every point has its own composition, 0 for one shared composition
   * @param root the volume root selector
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara]
   * @param z the mole fractions
   * @param lnPhi the logarithmic fugacity coefficients
   * @param zfac the compressibility factors
   * @param work the work array
   */
  public static void fugacityTask(int n, int zStride, int root, double[] par, double[] kij, double[] temperature,
      double[] pressure, double[] z, double[] lnPhi, double[] zfac, double[] work) {
    for (@Parallel
    int i = 0; i < zfac.length; i++) {
      zfac[i] = CubicEosKernels.fugacityPoint(i, n, zStride, root, par, kij, temperature, pressure, z, lnPhi, work);
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getName() {
    return deviceDescription;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAccelerated() {
    return true;
  }

  /**
   * Choose the chunk size for a batch: the next power of two, within the minimum and maximum chunk size.
   *
   * @param points the number of points in the batch
   * @return the number of points per execution
   */
  private int capacityFor(int points) {
    int capacity = MIN_CHUNK;
    while (capacity < points && capacity < maxChunk) {
      capacity <<= 1;
    }
    return capacity;
  }

  /**
   * Register a session and close the least recently used one when too many plans are alive.
   *
   * @param key the session key
   * @param session the new session
   */
  private void remember(String key, Session session) {
    sessions.put(key, session);
    if (sessions.size() > MAX_SESSIONS) {
      Iterator<Map.Entry<String, Session>> iterator = sessions.entrySet().iterator();
      Session eldest = iterator.next().getValue();
      iterator.remove();
      closeQuietly(eldest);
    }
  }

  /**
   * Close the plan of a session, ignoring failures.
   *
   * @param session the session to close
   */
  private static void closeQuietly(Session session) {
    try {
      session.plan.close();
    } catch (Exception ex) {
      logger.debug("Closing a TornadoVM execution plan failed: {}", ex.toString());
    }
  }

  /**
   * Get or build the flash session for a chunk size.
   *
   * @param capacity the number of points per execution
   * @param n the number of components
   * @param perPointFeed true when every point has its own feed
   * @param maxIterations the maximum number of phase-split iterations
   * @return the session
   */
  private Session flashSession(int capacity, int n, boolean perPointFeed, int maxIterations) {
    String key = "flash:" + capacity + ":" + n + ":" + perPointFeed + ":" + maxIterations;
    Session session = sessions.get(key);
    if (session == null) {
      session = new Session();
      session.capacity = capacity;
      session.par = new double[CubicEosKernels.PAR_BLOCKS * n + 2];
      session.kij = new double[n * n];
      session.temperature = new double[capacity];
      session.pressure = new double[capacity];
      session.z = new double[perPointFeed ? capacity * n : n];
      session.beta = new double[capacity];
      session.x = new double[capacity * n];
      session.y = new double[capacity * n];
      session.zfac = new double[2 * capacity];
      session.status = new int[capacity];
      session.work = new double[capacity * CubicEosKernels.WORK_BLOCKS * n];
      TaskGraph graph = new TaskGraph("neqsimFlash" + graphCounter++)
          .transferToDevice(DataTransferMode.EVERY_EXECUTION, session.par, session.kij, session.temperature,
              session.pressure, session.z)
          .task("flash", TornadoBatchFlashBackend::flashTask, n, perPointFeed ? n : 0, maxIterations, session.par,
              session.kij, session.temperature, session.pressure, session.z, session.beta, session.x, session.y,
              session.zfac, session.status, session.work)
          .transferToHost(DataTransferMode.EVERY_EXECUTION, session.beta, session.x, session.y, session.zfac,
              session.status)
          .transferToHost(DataTransferMode.UNDER_DEMAND, session.work);
      ImmutableTaskGraph snapshot = graph.snapshot();
      session.plan = new TornadoExecutionPlan(snapshot);
      session.plan.withDevice(device);
      remember(key, session);
    }
    return session;
  }

  /**
   * Get or build the flash-with-properties session for a chunk size.
   *
   * @param capacity the number of points per execution
   * @param n the number of components
   * @param perPointFeed true when every point has its own feed
   * @param maxIterations the maximum number of phase-split iterations
   * @return the session
   */
  private Session propertiesSession(int capacity, int n, boolean perPointFeed, int maxIterations) {
    String key = "properties:" + capacity + ":" + n + ":" + perPointFeed + ":" + maxIterations;
    Session session = sessions.get(key);
    if (session == null) {
      session = new Session();
      session.capacity = capacity;
      session.par = new double[CubicEosKernels.PAR_BLOCKS * n + 2];
      session.kij = new double[n * n];
      session.cal = new double[CubicEosKernels.CAL_BLOCKS * n];
      session.temperature = new double[capacity];
      session.pressure = new double[capacity];
      session.z = new double[perPointFeed ? capacity * n : n];
      session.beta = new double[capacity];
      session.x = new double[capacity * n];
      session.y = new double[capacity * n];
      session.zfac = new double[2 * capacity];
      session.prop = new double[capacity * 2 * CubicEosKernels.PROP_PER_PHASE];
      session.status = new int[capacity];
      session.work = new double[capacity * CubicEosKernels.WORK_BLOCKS * n];
      TaskGraph graph = new TaskGraph("neqsimProperties" + graphCounter++)
          .transferToDevice(DataTransferMode.EVERY_EXECUTION, session.par, session.kij, session.cal,
              session.temperature, session.pressure, session.z)
          .task("properties", TornadoBatchFlashBackend::flashPropertiesTask, n, perPointFeed ? n : 0, maxIterations,
              session.par, session.kij, session.cal, session.temperature, session.pressure, session.z, session.beta,
              session.x, session.y, session.zfac, session.prop, session.status, session.work)
          .transferToHost(DataTransferMode.EVERY_EXECUTION, session.beta, session.x, session.y, session.zfac,
              session.prop, session.status)
          .transferToHost(DataTransferMode.UNDER_DEMAND, session.work);
      ImmutableTaskGraph snapshot = graph.snapshot();
      session.plan = new TornadoExecutionPlan(snapshot);
      session.plan.withDevice(device);
      remember(key, session);
    }
    return session;
  }

  /**
   * Get or build the fugacity session for a chunk size.
   *
   * @param capacity the number of points per execution
   * @param n the number of components
   * @param perPointFeed true when every point has its own composition
   * @param root the volume root selector
   * @return the session
   */
  private Session fugacitySession(int capacity, int n, boolean perPointFeed, int root) {
    String key = "fugacity:" + capacity + ":" + n + ":" + perPointFeed + ":" + root;
    Session session = sessions.get(key);
    if (session == null) {
      session = new Session();
      session.capacity = capacity;
      session.par = new double[CubicEosKernels.PAR_BLOCKS * n + 2];
      session.kij = new double[n * n];
      session.temperature = new double[capacity];
      session.pressure = new double[capacity];
      session.z = new double[perPointFeed ? capacity * n : n];
      session.x = new double[capacity * n];
      session.zfac = new double[capacity];
      session.work = new double[capacity * n];
      TaskGraph graph = new TaskGraph("neqsimFugacity" + graphCounter++)
          .transferToDevice(DataTransferMode.EVERY_EXECUTION, session.par, session.kij, session.temperature,
              session.pressure, session.z)
          .task("fugacity", TornadoBatchFlashBackend::fugacityTask, n, perPointFeed ? n : 0, root, session.par,
              session.kij, session.temperature, session.pressure, session.z, session.x, session.zfac, session.work)
          .transferToHost(DataTransferMode.EVERY_EXECUTION, session.x, session.zfac)
          .transferToHost(DataTransferMode.UNDER_DEMAND, session.work);
      ImmutableTaskGraph snapshot = graph.snapshot();
      session.plan = new TornadoExecutionPlan(snapshot);
      session.plan.withDevice(device);
      remember(key, session);
    }
    return session;
  }

  /**
   * Copy one chunk of the inputs to the session buffers, padding unused points with the last point of the chunk.
   *
   * @param session the session
   * @param n the number of components
   * @param zStride the number of components when every point has its own composition, 0 for one shared composition
   * @param offset the index of the first point of the chunk
   * @param count the number of points in the chunk
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters
   * @param temperature the temperatures of the batch
   * @param pressure the pressures of the batch
   * @param z the mole fractions of the batch
   */
  private static void load(Session session, int n, int zStride, int offset, int count, double[] par, double[] kij,
      double[] temperature, double[] pressure, double[] z) {
    System.arraycopy(par, 0, session.par, 0, session.par.length);
    System.arraycopy(kij, 0, session.kij, 0, session.kij.length);
    System.arraycopy(temperature, offset, session.temperature, 0, count);
    System.arraycopy(pressure, offset, session.pressure, 0, count);
    int last = offset + count - 1;
    for (int i = count; i < session.capacity; i++) {
      session.temperature[i] = temperature[last];
      session.pressure[i] = pressure[last];
    }
    if (zStride == 0) {
      System.arraycopy(z, 0, session.z, 0, n);
    } else {
      System.arraycopy(z, offset * n, session.z, 0, count * n);
      for (int i = count; i < session.capacity; i++) {
        System.arraycopy(z, last * n, session.z, i * n, n);
      }
    }
  }

  /**
   * Convert a TornadoVM failure to the exception type that triggers the Java fallback.
   *
   * @param key the kernel that failed
   * @param ex the failure
   * @return the exception to throw
   */
  private IllegalStateException failure(String key, Throwable ex) {
    for (Session session : sessions.values()) {
      closeQuietly(session);
    }
    sessions.clear();
    return new IllegalStateException("TornadoVM " + key + " kernel failed on " + deviceDescription + ": " + ex, ex);
  }

  /** {@inheritDoc} */
  @Override
  public synchronized void tpFlash(int components, int zStride, int maxIterations, double[] par, double[] kij,
      double[] temperature, double[] pressure, double[] z, double[] beta, double[] x, double[] y, double[] zfac,
      int[] status) {
    int points = status.length;
    try {
      Session session = flashSession(capacityFor(points), components, zStride != 0, maxIterations);
      for (int offset = 0; offset < points; offset += session.capacity) {
        int count = Math.min(session.capacity, points - offset);
        load(session, components, zStride, offset, count, par, kij, temperature, pressure, z);
        session.plan.execute();
        System.arraycopy(session.beta, 0, beta, offset, count);
        System.arraycopy(session.x, 0, x, offset * components, count * components);
        System.arraycopy(session.y, 0, y, offset * components, count * components);
        System.arraycopy(session.zfac, 0, zfac, 2 * offset, 2 * count);
        System.arraycopy(session.status, 0, status, offset, count);
      }
    } catch (RuntimeException | LinkageError | AssertionError ex) {
      throw failure("flash", ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  public synchronized void tpFlashProperties(int components, int zStride, int maxIterations, double[] par, double[] kij,
      double[] cal, double[] temperature, double[] pressure, double[] z, double[] beta, double[] x, double[] y,
      double[] zfac, double[] prop, int[] status) {
    int points = status.length;
    int block = 2 * CubicEosKernels.PROP_PER_PHASE;
    try {
      Session session = propertiesSession(capacityFor(points), components, zStride != 0, maxIterations);
      for (int offset = 0; offset < points; offset += session.capacity) {
        int count = Math.min(session.capacity, points - offset);
        load(session, components, zStride, offset, count, par, kij, temperature, pressure, z);
        System.arraycopy(cal, 0, session.cal, 0, session.cal.length);
        session.plan.execute();
        System.arraycopy(session.beta, 0, beta, offset, count);
        System.arraycopy(session.x, 0, x, offset * components, count * components);
        System.arraycopy(session.y, 0, y, offset * components, count * components);
        System.arraycopy(session.zfac, 0, zfac, 2 * offset, 2 * count);
        System.arraycopy(session.prop, 0, prop, block * offset, block * count);
        System.arraycopy(session.status, 0, status, offset, count);
      }
    } catch (RuntimeException | LinkageError | AssertionError ex) {
      throw failure("flash with properties", ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  public synchronized void fugacity(int components, int zStride, int root, double[] par, double[] kij,
      double[] temperature, double[] pressure, double[] z, double[] lnPhi, double[] zfac) {
    int points = zfac.length;
    try {
      Session session = fugacitySession(capacityFor(points), components, zStride != 0, root);
      for (int offset = 0; offset < points; offset += session.capacity) {
        int count = Math.min(session.capacity, points - offset);
        load(session, components, zStride, offset, count, par, kij, temperature, pressure, z);
        session.plan.execute();
        System.arraycopy(session.x, 0, lnPhi, offset * components, count * components);
        System.arraycopy(session.zfac, 0, zfac, offset, count);
      }
    } catch (RuntimeException | LinkageError | AssertionError ex) {
      throw failure("fugacity", ex);
    }
  }

  /**
   * Release the compiled plans and their device buffers.
   */
  @Override
  public synchronized void close() {
    for (Session session : sessions.values()) {
      closeQuietly(session);
    }
    sessions.clear();
  }
}
