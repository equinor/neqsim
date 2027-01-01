package neqsim.thermodynamicoperations.flashops;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import neqsim.thermo.system.SystemInterface;

/**
 * Complete TP flash measurements for the regression runner. Uses fresh copies of the existing stability and incipient
 * phase fixtures outside the timed section. No wall-clock thresholds are asserted in unit tests.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class FlashRegressionBenchmark {
  /** Utility class. */
  private FlashRegressionBenchmark() {
  }

  /**
   * Run one independent fork. Keep the phase and residual evidence with each median.
   *
   * @param args output JSON file followed by case names
   * @throws IOException if the report cannot be written
   */
  public static void main(String[] args) throws IOException {
    JsonObject result = new JsonObject();
    for (int i = 1; i < args.length; i++) {
      String name = args[i];
      SystemInterface feed = StabilityOptimizationBenchmark.cases().stream().filter(c -> c.name.equals(name))
          .findFirst()
          .map(c -> c.create(name.contains("water") || name.contains("cpa") || name.contains("brine"), false))
          .orElseGet(() -> TPflashIncipientVlePerformanceBenchmark.create(name));
      result.add(name, measure(feed, switch (name) {
      case "gerg-bubble", "gerg-dew", "eoscg-bubble" -> 50;
      case "electrolyte-gas-brine", "cpa-three-phase" -> 8;
      default -> 160;
      }));
    }
    Files.writeString(Path.of(args[0]), new Gson().toJson(result));
  }

  /**
   * Measure repeated batches with the same input. Validate an endpoint after each batch, outside the timer.
   *
   * @param feed unflashed template
   * @param size flashes per batch
   * @return median time, allocation, iteration count and numerical evidence
   */
  private static JsonObject measure(SystemInterface feed, int size) {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    long[] times = new long[15];
    long[] allocations = new long[times.length];
    double mass = StabilityOptimizationBenchmark.inventoryMass(feed);
    SystemInterface[] inputs = new SystemInterface[size];
    JsonObject state = new JsonObject();
    for (int batch = -32; batch < times.length; batch++) {
      for (int i = 0; i < size; i++) {
        inputs[i] = feed.clone();
      }
      long bytes = bean.getCurrentThreadAllocatedBytes();
      long start = System.nanoTime();
      long iterations = 0;
      for (SystemInterface input : inputs) {
        TPflash flash = new TPflash(input);
        flash.run();
        iterations += flash.iterations;
      }
      long elapsed = System.nanoTime() - start;
      long allocated = bean.getCurrentThreadAllocatedBytes() - bytes;
      if (batch >= 0) {
        times[batch] = elapsed;
        allocations[batch] = allocated;
        state = StabilityOptimizationBenchmark.snapshot(inputs[size - 1], feed.getTotalNumberOfMoles(), mass);
        if (!state.get("validationPassed").getAsBoolean()) {
          throw new IllegalStateException("Invalid flash endpoint: " + state);
        }
        state.addProperty("mainLoopIterations", (double) iterations / size);
      }
    }
    Arrays.sort(times);
    Arrays.sort(allocations);
    state.addProperty("medianMicros", times[times.length / 2] / (1000.0 * size));
    state.addProperty("bytesPerFlash", (double) allocations[allocations.length / 2] / size);
    return state;
  }
}
