package neqsim.thermo.util.accelerator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Measures the batch flash kernels against the ordinary NeqSim flash loop.
 *
 * <p>
 * The benchmark flashes a 14-component SRK gas condensate at random temperature-pressure points in the range of a
 * typical oil and gas process (250-400 K, 5-150 bara) and reports wall time for: the ordinary object-oriented flash
 * called point by point, the batch kernel on one Java thread and the batch kernel on all Java threads. This class has a
 * {@code main} method and no assertions; it is not part of the test suite.
 * </p>
 *
 * <p>
 * Arguments: a comma separated list of batch sizes (default {@code 1000,10000,100000}) and an optional path of a JSON
 * file for the results.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class BatchFlashBenchmark {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(BatchFlashBenchmark.class);

  /** Number of timed repetitions; the median is reported. */
  private static final int REPETITIONS = 5;

  /** Largest number of points timed with the ordinary flash loop. */
  private static final int MAX_REFERENCE_POINTS = 20000;

  /**
   * Hidden constructor of the benchmark program.
   */
  private BatchFlashBenchmark() {
  }

  /**
   * A calculation to time.
   */
  private interface Job {
    /**
     * Run the calculation once.
     */
    void run();
  }

  /**
   * Time a calculation: one untimed warm-up run, then the median of the timed repetitions.
   *
   * @param job the calculation
   * @return the median wall time [ms]
   */
  private static double medianMillis(Job job) {
    job.run();
    double[] times = new double[REPETITIONS];
    for (int i = 0; i < REPETITIONS; i++) {
      long start = System.nanoTime();
      job.run();
      times[i] = (System.nanoTime() - start) / 1.0e6;
    }
    Arrays.sort(times);
    return times[REPETITIONS / 2];
  }

  /**
   * Flash every point with the ordinary NeqSim flash on one reused fluid object.
   *
   * @param fluid the fluid, modified by the calculation
   * @param temperature the temperatures [K]
   * @param pressure the pressures [bara]
   * @param points the number of points to flash
   * @return the sum of the vapour fractions, to keep the work observable
   */
  private static double ordinaryFlashLoop(SystemInterface fluid, double[] temperature, double[] pressure, int points) {
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    double sum = 0.0;
    for (int i = 0; i < points; i++) {
      fluid.setTemperature(temperature[i]);
      fluid.setPressure(pressure[i]);
      operations.TPflash();
      sum += fluid.getBeta();
    }
    return sum;
  }

  /**
   * Run the benchmark.
   *
   * @param args batch sizes and an optional JSON output path
   * @throws IOException if the JSON file cannot be written
   */
  public static void main(String[] args) throws IOException {
    String[] sizes = (args.length > 0 ? args[0] : "1000,10000,100000").split(",");
    final SystemInterface fluid = CubicEosBatchFlashTest.createFluid(false);
    Map<String, BatchFlashBackend> backends = new LinkedHashMap<String, BatchFlashBackend>();
    backends.put("javaSingleThread", new JavaBatchFlashBackend(Integer.MAX_VALUE));
    backends.put("javaParallel", new JavaBatchFlashBackend(1));
    logger.info("processors: {}", Integer.valueOf(Runtime.getRuntime().availableProcessors()));

    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    for (String size : sizes) {
      final int points = Integer.parseInt(size.trim());
      final double[] temperature = new double[points];
      final double[] pressure = new double[points];
      Random random = new Random(42L);
      for (int i = 0; i < points; i++) {
        temperature[i] = 250.0 + 150.0 * random.nextDouble();
        pressure[i] = 5.0 + 145.0 * random.nextDouble();
      }
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("points", Integer.valueOf(points));

      final int referencePoints = Math.min(points, MAX_REFERENCE_POINTS);
      final SystemInterface reference = fluid.clone();
      double ordinary = medianMillis(new Job() {
        @Override
        public void run() {
          ordinaryFlashLoop(reference, temperature, pressure, referencePoints);
        }
      }) * points / referencePoints;
      row.put("ordinaryFlashLoopMs", Double.valueOf(ordinary));
      row.put("ordinaryFlashLoopMeasuredPoints", Integer.valueOf(referencePoints));

      double singleThread = Double.NaN;
      for (Map.Entry<String, BatchFlashBackend> entry : backends.entrySet()) {
        final CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid, entry.getValue());
        batch.setRigorousFallback(false);
        double flashMs = medianMillis(new Job() {
          @Override
          public void run() {
            batch.flash(temperature, pressure);
          }
        });
        double fugacityMs = medianMillis(new Job() {
          @Override
          public void run() {
            batch.fugacity(temperature, pressure, CubicEosKernels.ROOT_STABLE);
          }
        });
        if ("javaSingleThread".equals(entry.getKey())) {
          singleThread = flashMs;
          BatchFlashResult result = batch.flash(temperature, pressure);
          row.put("twoPhasePoints", Integer.valueOf(result.count(CubicEosKernels.STATUS_TWO_PHASE)));
          row.put("notConvergedPoints", Integer.valueOf(result.count(CubicEosKernels.STATUS_NOT_CONVERGED)));
        }
        batch.setRigorousFallback(true);
        double completeMs = medianMillis(() -> batch.flash(temperature, pressure));
        BatchFlashResult complete = batch.flash(temperature, pressure);
        row.put(entry.getKey() + "CompleteFlashMs", Double.valueOf(completeMs));
        row.put(entry.getKey() + "CompleteSpeedupVsOrdinaryFlash", Double.valueOf(ordinary / completeMs));
        row.put(entry.getKey() + "RigorousPoints", Integer.valueOf(complete.getNumberOfRigorousPoints()));
        row.put(entry.getKey() + "RemainingUnconverged",
            Integer.valueOf(complete.count(CubicEosKernels.STATUS_NOT_CONVERGED)));
        row.put(entry.getKey() + "FlashMs", Double.valueOf(flashMs));
        row.put(entry.getKey() + "FugacityMs", Double.valueOf(fugacityMs));
        row.put(entry.getKey() + "SpeedupVsOrdinaryFlash", Double.valueOf(ordinary / flashMs));
        row.put(entry.getKey() + "SpeedupVsJavaSingleThread", Double.valueOf(singleThread / flashMs));
        logger.info("points={} {}: flash {} ms ({}x ordinary flash loop, {}x single-thread kernel), fugacity {} ms",
            Integer.valueOf(points), entry.getKey(), String.format("%.1f", Double.valueOf(flashMs)),
            String.format("%.1f", Double.valueOf(ordinary / flashMs)),
            String.format("%.2f", Double.valueOf(singleThread / flashMs)),
            String.format("%.1f", Double.valueOf(fugacityMs)));
      }
      logger.info("points={} ordinary flash loop: {} ms", Integer.valueOf(points),
          String.format("%.1f", Double.valueOf(ordinary)));
      rows.add(row);
    }

    if (args.length > 1) {
      Map<String, Object> report = new LinkedHashMap<String, Object>();
      report.put("processors", Integer.valueOf(Runtime.getRuntime().availableProcessors()));
      report.put("javaVersion", System.getProperty("java.version"));
      report.put("results", rows);
      Files.write(Paths.get(args[1]), new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues()
          .create().toJson(report).getBytes(StandardCharsets.UTF_8));
    }
  }
}
