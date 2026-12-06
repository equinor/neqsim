package neqsim.thermodynamicoperations.flashops;

import java.io.BufferedWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Complete-flash timing, allocation and numerical evidence for dilute-water recovery.
 *
 * <p>
 * Run identical JVMs against the comparison heads in alternating process order. Construction, state changes and
 * snapshots are outside the measured interval. Timings are observations, never CI assertions. A complete numerical
 * snapshot accompanies every batch so a faster incorrect phase split cannot pass as an improvement.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class DiluteWaterRecoveryBenchmark {
  private static final Logger logger = LogManager.getLogger(DiluteWaterRecoveryBenchmark.class);
  private static final String[] FAMILIES = {"dry-gas", "seed-floor", "undersaturated", "dilute", "three-phase"};

  /** Prevents construction of this standalone benchmark. */
  private DiluteWaterRecoveryBenchmark() {
  }

  /**
   * Returns the workload family names in execution order.
   *
   * @return independent copy of the workload names
   */
  static String[] families() {
    return FAMILIES.clone();
  }

  /**
   * Builds the frozen eight-component SRK workload with the specified water content.
   *
   * @param family workload identifier
   * @return unflashed fluid
   */
  static SystemInterface create(String family) {
    SystemInterface fluid = new SystemSrkEos(
        "dry-gas".equals(family) ? 323.15 : "three-phase".equals(family) ? 284.15 : 308.2,
        "dry-gas".equals(family) ? 20.0 : "three-phase".equals(family) ? 1.8 : 4.7);
    populate(family, fluid);
    return fluid;
  }

  /**
   * Populates a supplied SRK system with one frozen workload family.
   *
   * <p>
   * Supplying the system lets focused tests instrument the original issue workload without changing its composition,
   * model or state.
   * </p>
   *
   * @param family workload identifier
   * @param fluid empty system to populate
   */
  static void populate(String family, SystemInterface fluid) {
    if ("dry-gas".equals(family)) {
      fluid.setTemperature(323.15);
      fluid.setPressure(20.0);
      fluid.addComponent("methane", 0.95);
      fluid.addComponent("ethane", 0.05);
      fluid.setMixingRule("classic");
      fluid.setMultiPhaseCheck(true);
      return;
    }
    boolean threePhase = "three-phase".equals(family);
    fluid.setTemperature(threePhase ? 284.15 : 308.2);
    fluid.setPressure(threePhase ? 1.8 : 4.7);
    double water = "undersaturated".equals(family) ? 1.0e-8
        : "seed-floor".equals(family) ? 1.0e-12 : "dilute".equals(family) ? 0.007 : 0.07767062724736153;
    String[] names = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-heptane", "n-octane"};
    double[] amounts = {0.03333751952167422, 0.054160101428384885, 0.16166835683018532, 0.2519356897139214,
        0.19282738794737694, 0.17687766832017773, 0.05152264899091814};
    for (int component = 0; component < names.length; component++) {
      fluid.addComponent(names[component], amounts[component] * (1.0 - water) / (1.0 - 0.07767062724736153));
    }
    fluid.addComponent("water", water);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
  }

  /**
   * Sets unchanged or alternating nearby boundary conditions outside the measured interval.
   *
   * @param fluid workload fluid
   * @param temperature reference temperature in K
   * @param pressure reference absolute pressure in bar
   * @param changed whether to alternate nearby conditions
   * @param iteration iteration index
   */
  private static void setState(SystemInterface fluid, double temperature, double pressure, boolean changed,
      int iteration) {
    boolean offset = changed && iteration % 2 != 0;
    fluid.setTemperature(temperature + (offset ? 0.25 : 0.0));
    fluid.setPressure(pressure * (offset ? 0.995 : 1.0));
  }

  /**
   * Writes complete cold, unchanged warm and changed-state timings with numerical snapshots.
   *
   * @param args output path, optional flashes per batch, optional batch count, optional warmup count and optional
   * family name prefix
   * @throws Exception if arguments are invalid, a flash fails or the output cannot be written
   */
  public static void main(String[] args) throws Exception {
    Path output = Paths.get(args.length > 0 ? args[0] : "dilute-water-recovery-benchmark.json");
    int iterations = args.length > 1 ? Integer.parseInt(args[1]) : 64;
    int batches = args.length > 2 ? Integer.parseInt(args[2]) : 7;
    int warmup = args.length > 3 ? Integer.parseInt(args[3]) : 128;
    if (iterations < 1 || batches < 1 || warmup < 1) {
      throw new IllegalArgumentException("Iteration, batch and warmup counts must be positive");
    }

    ThreadMXBean threadTiming = ManagementFactory.getThreadMXBean();
    boolean cpuTiming = threadTiming.isCurrentThreadCpuTimeSupported();
    if (cpuTiming && !threadTiming.isThreadCpuTimeEnabled()) {
      threadTiming.setThreadCpuTimeEnabled(true);
    }
    com.sun.management.ThreadMXBean allocationTiming = threadTiming instanceof com.sun.management.ThreadMXBean
        ? (com.sun.management.ThreadMXBean) threadTiming
        : null;
    boolean allocationSupported = allocationTiming != null && allocationTiming.isThreadAllocatedMemorySupported();
    if (allocationSupported && !allocationTiming.isThreadAllocatedMemoryEnabled()) {
      allocationTiming.setThreadAllocatedMemoryEnabled(true);
    }

    long threadId = Thread.currentThread().getId();
    JsonArray records = new JsonArray();
    int validationFailures = 0;
    for (String family : FAMILIES) {
      if (args.length > 4 && !family.startsWith(args[4])) {
        continue;
      }
      for (String sequence : new String[] {"cold", "warm", "changed"}) {
        SystemInterface template = create(family);
        SystemInterface fluid = template.clone();
        double temperature = template.getTemperature();
        double pressure = template.getPressure();
        double originalMoles = template.getTotalNumberOfMoles();
        double originalMass = StabilityOptimizationBenchmark.inventoryMass(template);
        int caseWarmup = "dry-gas".equals(family) || "seed-floor".equals(family) ? Math.max(4096, warmup) : warmup;
        boolean cold = "cold".equals(sequence);
        boolean changed = "changed".equals(sequence);
        for (int iteration = 0; iteration < caseWarmup; iteration++) {
          if (cold) {
            fluid = template.clone();
          }
          setState(fluid, temperature, pressure, changed, iteration);
          new TPflash(fluid).run();
        }

        for (int batch = 0; batch < batches; batch++) {
          long elapsedNanos = 0;
          long cpuNanos = 0;
          long allocatedBytes = 0;
          long[] elapsedSamples = new long[iterations];
          for (int iteration = 0; iteration < iterations; iteration++) {
            if (cold) {
              fluid = template.clone();
            }
            setState(fluid, temperature, pressure, changed, iteration);
            long allocationStart = allocationSupported ? allocationTiming.getThreadAllocatedBytes(threadId) : 0;
            long cpuStart = cpuTiming ? threadTiming.getCurrentThreadCpuTime() : 0;
            long start = System.nanoTime();
            new TPflash(fluid).run();
            elapsedSamples[iteration] = System.nanoTime() - start;
            elapsedNanos += elapsedSamples[iteration];
            if (cpuTiming) {
              cpuNanos += threadTiming.getCurrentThreadCpuTime() - cpuStart;
            }
            if (allocationSupported) {
              allocatedBytes += allocationTiming.getThreadAllocatedBytes(threadId) - allocationStart;
            }
          }

          JsonObject state = StabilityOptimizationBenchmark.snapshot(fluid, originalMoles, originalMass);
          if (!state.get("validationPassed").getAsBoolean()) {
            validationFailures++;
          }
          JsonObject record = new JsonObject();
          record.addProperty("case", family);
          record.addProperty("sequence", sequence);
          record.addProperty("batch", batch);
          record.addProperty("warmupFlashes", caseWarmup);
          record.addProperty("flashes", iterations);
          record.addProperty("elapsedNanos", elapsedNanos);
          record.addProperty("nanosPerFlash", (double) elapsedNanos / iterations);
          record.addProperty("cpuNanosPerFlash", cpuTiming ? (double) cpuNanos / iterations : -1.0);
          record.addProperty("allocatedBytesPerFlash",
              allocationSupported ? (double) allocatedBytes / iterations : -1.0);
          java.util.Arrays.sort(elapsedSamples);
          record.addProperty("p95NanosPerFlash", elapsedSamples[(int) Math.ceil(0.95 * iterations) - 1]);
          record.add("state", state);
          records.add(record);
        }
      }
    }
    if (records.size() == 0) {
      throw new IllegalArgumentException("No workload family matches the requested prefix");
    }

    JsonObject report = new JsonObject();
    report.addProperty("javaVersion", System.getProperty("java.version"));
    report.addProperty("threadCpuTimingEnabled", cpuTiming);
    report.addProperty("allocationTimingEnabled", allocationSupported);
    report.addProperty("minimumWarmupFlashesPerCase", warmup);
    report.addProperty("validationFailures", validationFailures);
    report.addProperty("scope", "complete flash timings; numerical consistency, not experimental validation");
    report.add("records", records);
    Files.createDirectories(output.toAbsolutePath().getParent());
    try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
      new GsonBuilder().setPrettyPrinting().create().toJson(report, writer);
    }
    logger.info("Dilute-water benchmark wrote {} records with {} validation failures to {}", records.size(),
        validationFailures, output);
  }
}
