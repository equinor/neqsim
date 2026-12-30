package neqsim.thermodynamicoperations.flashops;

import java.io.BufferedWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Complete-flash timing and allocation benchmark for direct incipient-VLE stability seeding.
 *
 * <p>
 * Run the same compiled source in independent baseline and candidate JVMs. Construction, cloning and validation are
 * outside the measured interval. The matrix includes affected SRK, GERG-2008, EOS-CG and PR boundary states plus
 * eligible and noneligible single-phase controls. Timings are observations, never CI assertions.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class TPflashIncipientVlePerformanceBenchmark {
  private static final Logger logger = LogManager.getLogger(TPflashIncipientVlePerformanceBenchmark.class);
  private static final String[] CASES = {"srk-control", "pr-control", "srk-bubble", "srk-co2-bubble", "srk-co2-liquid",
      "srk-dew", "gerg-bubble", "gerg-dew", "eoscg-bubble"};

  /** Prevents construction of the benchmark utility. */
  private TPflashIncipientVlePerformanceBenchmark() {
  }

  /**
   * Runs warmed independent flashes and writes timing, allocation and numerical snapshots.
   *
   * @param args output path, optional flashes per batch, batch count, warmup count and case prefix
   * @throws Exception if arguments are invalid, a flash fails or output cannot be written
   */
  public static void main(String[] args) throws Exception {
    Path output = Paths.get(args.length > 0 ? args[0] : "tpflash-incipient-vle-performance.json");
    int iterations = args.length > 1 ? Integer.parseInt(args[1]) : 32;
    int batches = args.length > 2 ? Integer.parseInt(args[2]) : 7;
    int warmup = args.length > 3 ? Integer.parseInt(args[3]) : 64;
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
    for (String caseName : CASES) {
      if (args.length > 4 && !caseName.startsWith(args[4])) {
        continue;
      }
      SystemInterface template = create(caseName);
      for (int iteration = 0; iteration < warmup; iteration++) {
        new TPflash(template.clone()).run();
      }
      for (int batch = 0; batch < batches; batch++) {
        long elapsedNanos = 0L;
        long cpuNanos = 0L;
        long allocatedBytes = 0L;
        long[] elapsedSamples = new long[iterations];
        SystemInterface result = template.clone();
        for (int iteration = 0; iteration < iterations; iteration++) {
          result = template.clone();
          long allocationStart = allocationSupported ? allocationTiming.getThreadAllocatedBytes(threadId) : 0L;
          long cpuStart = cpuTiming ? threadTiming.getCurrentThreadCpuTime() : 0L;
          long start = System.nanoTime();
          new TPflash(result).run();
          elapsedSamples[iteration] = System.nanoTime() - start;
          elapsedNanos += elapsedSamples[iteration];
          if (cpuTiming) {
            cpuNanos += threadTiming.getCurrentThreadCpuTime() - cpuStart;
          }
          if (allocationSupported) {
            allocatedBytes += allocationTiming.getThreadAllocatedBytes(threadId) - allocationStart;
          }
        }
        Arrays.sort(elapsedSamples);
        JsonObject record = new JsonObject();
        record.addProperty("case", caseName);
        record.addProperty("batch", batch);
        record.addProperty("warmupFlashes", warmup);
        record.addProperty("flashes", iterations);
        record.addProperty("nanosPerFlash", (double) elapsedNanos / iterations);
        record.addProperty("cpuNanosPerFlash", cpuTiming ? (double) cpuNanos / iterations : -1.0);
        record.addProperty("allocatedBytesPerFlash", allocationSupported ? (double) allocatedBytes / iterations : -1.0);
        record.addProperty("p95NanosPerFlash", elapsedSamples[(int) Math.ceil(0.95 * iterations) - 1]);
        record.add("state", StabilityOptimizationBenchmark.snapshot(result, template.getTotalNumberOfMoles(),
            StabilityOptimizationBenchmark.inventoryMass(template)));
        records.add(record);
      }
    }
    if (records.size() == 0) {
      throw new IllegalArgumentException("No workload matches the requested case prefix");
    }

    JsonObject report = new JsonObject();
    report.addProperty("javaVersion", System.getProperty("java.version"));
    report.addProperty("threadCpuTimingEnabled", cpuTiming);
    report.addProperty("allocationTimingEnabled", allocationSupported);
    report.addProperty("scope", "complete TP flashes; numerical consistency, not experimental validation");
    report.add("records", records);
    Files.createDirectories(output.toAbsolutePath().getParent());
    try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
      new GsonBuilder().setPrettyPrinting().create().toJson(report, writer);
    }
    logger.info("Incipient-VLE benchmark wrote {} records to {}", records.size(), output);
  }

  /**
   * Builds one frozen workload.
   *
   * @param caseName workload name
   * @return unflashed thermodynamic system
   */
  static SystemInterface create(String caseName) {
    if ("srk-control".equals(caseName)) {
      SystemInterface fluid = new SystemSrkEos(323.15, 20.0);
      fluid.addComponent("methane", 0.95);
      fluid.addComponent("ethane", 0.05);
      return finish(fluid);
    }
    // Issue 6015. Compare the two suspect splits, the nearby compressed liquid and the opposite boundary.
    if ("srk-bubble".equals(caseName) || "srk-dew".equals(caseName)) {
      boolean dew = "srk-dew".equals(caseName);
      SystemInterface fluid = dew ? new SystemSrkEos(250.0, 32.077) : new SystemSrkEos(188.98, 29.533);
      fluid.addComponent("methane", dew ? 0.9 : 0.67321748);
      fluid.addComponent("propane", dew ? 0.1 : 0.32678252);
      return finish(fluid);
    }
    if ("srk-co2-bubble".equals(caseName) || "srk-co2-liquid".equals(caseName)) {
      SystemInterface fluid = new SystemSrkEos(200.56, "srk-co2-bubble".equals(caseName) ? 44.06940591 : 44.45);
      fluid.addComponent("methane", 0.695);
      fluid.addComponent("CO2", 0.305);
      return finish(fluid);
    }
    if ("pr-control".equals(caseName)) {
      SystemInterface fluid = new SystemPrEos(323.15, 20.0);
      fluid.addComponent("methane", 0.95);
      fluid.addComponent("ethane", 0.05);
      return finish(fluid);
    }
    if ("gerg-bubble".equals(caseName)) {
      SystemInterface fluid = new SystemGERG2008Eos(300.0, 32.35);
      fluid.addComponent("CO2", 0.504);
      fluid.addComponent("i-pentane", 0.496);
      return finish(fluid);
    }
    if ("gerg-dew".equals(caseName)) {
      SystemInterface fluid = new SystemGERG2008Eos(298.55, 73.71);
      fluid.addComponent("CO2", 0.95);
      fluid.addComponent("hydrogen", 0.02);
      fluid.addComponent("nitrogen", 0.02);
      fluid.addComponent("methane", 0.01);
      return finish(fluid);
    }
    if ("eoscg-bubble".equals(caseName)) {
      SystemInterface fluid = new SystemEOSCGEos(288.15, 75.03);
      fluid.addComponent("CO2", 0.945);
      fluid.addComponent("nitrogen", 0.055);
      return finish(fluid);
    }
    throw new IllegalArgumentException("Unknown workload: " + caseName);
  }

  /**
   * Applies the common default-flash settings.
   *
   * @param fluid populated thermodynamic system
   * @return the same system after configuration
   */
  private static SystemInterface finish(SystemInterface fluid) {
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(false);
    return fluid;
  }
}
