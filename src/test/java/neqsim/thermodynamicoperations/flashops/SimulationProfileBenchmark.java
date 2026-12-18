package neqsim.thermodynamicoperations.flashops;

import java.io.PrintWriter;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.util.UUID;
import neqsim.mathlib.nonlinearsolver.NewtonRhapson;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Standalone, warmed benchmarks of numerical kernels, changed flash states and process execution. Allocation and CPU
 * counters cover the calling thread only. Iterations report the final TP loop, the PH solver or the sum over both
 * recycles. Negative values mean the corresponding metric is unavailable. Aggregate thread CPU time over multiple
 * batches before dividing by wall time because some platforms have coarse CPU timers.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class SimulationProfileBenchmark {
  private final PrintWriter out;
  private int iterations;
  private final java.lang.management.ThreadMXBean threads = ManagementFactory.getThreadMXBean();

  /**
   * A deterministic calculation with an observable result.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  @FunctionalInterface
  private interface Operation {
    /**
     * Run one state change.
     *
     * @param step index in the batch
     * @return value consumed by the checksum
     * @throws Exception on failure
     */
    double run(int step) throws Exception;
  }

  /**
   * Bind a CSV writer.
   *
   * @param out output writer
   */
  private SimulationProfileBenchmark(PrintWriter out) {
    this.out = out;
  }

  /**
   * Run in a fresh JVM with identical heap and processor settings for each revision.
   *
   * @param args output CSV path followed optionally by the word kernels for a short numerical run
   * @throws Exception if any workload fails
   */
  public static void main(String[] args) throws Exception {
    if (args.length < 1 || args.length > 2 || (args.length == 2 && !"kernels".equals(args[1]))) {
      throw new IllegalArgumentException("output.csv [kernels]");
    }
    try (PrintWriter writer = new PrintWriter(args[0], "UTF-8")) {
      writer.println("case,batch,calls,ns_per_call,thread_cpu_ns,thread_bytes_per_call,gc_count,iterations,checksum");
      SimulationProfileBenchmark suite = new SimulationProfileBenchmark(writer);
      suite.kernels();
      if (args.length == 1) {
        suite.flashes();
        suite.processes();
      }
      if (writer.checkError()) {
        throw new IllegalStateException("Benchmark output failed");
      }
    }
  }

  /**
   * Read the cumulative thread allocation counter when supported.
   *
   * @return allocated bytes, or -1 if unavailable
   */
  private long bytes() {
    if (threads instanceof com.sun.management.ThreadMXBean) {
      com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) threads;
      if (bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled()) {
        return bean.getThreadAllocatedBytes(Thread.currentThread().getId());
      }
    }
    return -1;
  }

  /**
   * Read process-wide collection counts.
   *
   * @return total collections, or -1 if unsupported
   */
  private long collections() {
    long total = 0;
    for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
      long count = bean.getCollectionCount();
      if (count < 0) {
        return -1;
      }
      total += count;
    }
    return total;
  }

  /**
   * Time batches after three complete warmup batches.
   *
   * @param name workload
   * @param count calls per batch
   * @param operation calculation
   * @throws Exception if a call fails
   */
  private void measure(String name, int count, Operation operation) throws Exception {
    boolean cpu = threads.isCurrentThreadCpuTimeSupported() && threads.isThreadCpuTimeEnabled();
    for (int batch = -3; batch < 5; batch++) {
      double sum = 0.0;
      long steps = 0;
      long gc = collections();
      long allocated = bytes();
      long cpuStart = cpu ? threads.getCurrentThreadCpuTime() : -1;
      long start = System.nanoTime();
      for (int i = 0; i < count; i++) {
        iterations = -1;
        sum += operation.run(i);
        steps += iterations;
      }
      long elapsed = System.nanoTime() - start;
      long cpuTime = cpu ? threads.getCurrentThreadCpuTime() - cpuStart : -1;
      long used = allocated >= 0 ? bytes() - allocated : -1;
      if (!Double.isFinite(sum)) {
        throw new IllegalStateException("Nonfinite checksum in " + name);
      }
      if (batch >= 0) {
        out.printf(Locale.ROOT, "%s,%d,%d,%.3f,%d,%.3f,%d,%.3f,%.12g%n", name, batch, count, (double) elapsed / count,
            cpuTime, used < 0 ? -1 : (double) used / count, gc < 0 ? -1 : collections() - gc, (double) steps / count,
            sum);
        out.flush();
      }
    }
  }

  /**
   * Create a standard SRK mixture.
   *
   * @param t temperature in K
   * @param p pressure in bara
   * @param names components
   * @param amounts molar rates
   * @return configured system
   */
  private SystemInterface mixture(double t, double p, String[] names, double... amounts) {
    SystemInterface fluid = new SystemSrkEos(t, p);
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], amounts[i]);
    }
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Measure arithmetic kernels on valid inputs, including both orientations of the iterative split.
   *
   * @throws Exception if a calculation fails
   */
  private void kernels() throws Exception {
    RachfordRice rr = new RachfordRice();
    double[] k = {4, 0.2, 1.4};
    double[][] feeds = {{0.35, 0.45, 0.2}, {0.49, 0.31, 0.2}};
    measure("ternary", 250000, i -> rr.calcBeta(k, feeds[i & 1]));
    double[] ratios = {4, 0.25};
    double[][] binary = {{0.35, 0.65}, {0.65, 0.35}};
    measure("binary", 500000, i -> rr.calcBeta(ratios, binary[i & 1]));
    NewtonRhapson solver = new NewtonRhapson();
    solver.setOrder(3);
    solver.setConstants(new double[] {1, 0, 1, -0.625});
    measure("cubic", 50000, i -> solver.solve(0.35 + 0.01 * (i & 7)));
    SystemInterface gas = mixture(300, 1, new String[] {"methane", "ethane"}, 3, 2);
    new ThermodynamicOperations(gas).TPflash();
    gas.init(3);
    measure("molespersec", 250000, i -> gas.getPhase(0).getComposition("molespersec")[i & 1]);
  }

  /**
   * Alternate pressures on the same initialized feed.
   *
   * @param name workload name
   * @param fluid input fluid
   * @param calls calls per batch
   * @throws Exception if a flash fails
   */
  private void tp(String name, SystemInterface fluid, int calls) throws Exception {
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    double pressure = fluid.getPressure();
    measure(name, calls, i -> {
      fluid.setPressure(pressure * (i % 2 == 0 ? 1.0 : 1.01));
      ops.TPflash();
      if (ops.getOperation() instanceof TPflash) {
        iterations = ((TPflash) ops.getOperation()).iterations;
      }
      return fluid.getNumberOfPhases() + fluid.getBeta();
    });
  }

  /**
   * Exercise single, multi, near-critical, CO2-rich, electrolyte and energy-specified states.
   *
   * @throws Exception if a flash fails
   */
  private void flashes() throws Exception {
    tp("pure", mixture(300, 20, new String[] {"methane"}, 1), 1000);
    tp("nearCritical", mixture(190.56, 45.8, new String[] {"methane"}, 1), 400);
    tp("richBoundary",
        mixture(273.15, 100, new String[] {"nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane",
            "i-pentane", "n-pentane", "n-hexane"}, 3.43, 0.34, 62.51, 15.65, 13.22, 1.61, 2.48, 0.35, 0.29, 0.12),
        40);
    tp("mixed", mixture(260, 20, new String[] {"methane", "ethane", "propane", "n-butane"}, 0.5, 0.2, 0.1, 0.2), 400);
    tp("co2Rich", mixture(290, 75, new String[] {"CO2", "nitrogen", "methane"}, 0.97, 0.02, 0.01), 200);
    SystemInterface brine = new SystemElectrolyteCPAstatoil(298.15, 10.01325);
    brine.addComponent("methane", 0.1);
    brine.addComponent("water", 1.0);
    brine.addComponent("Na+", 0.001);
    brine.addComponent("Cl-", 0.001);
    brine.setMixingRule(10);
    tp("electrolyte", brine, 4);
    SystemInterface fluid = mixture(260, 20, new String[] {"methane", "n-butane"}, 0.6, 0.4);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.init(2);
    double h = fluid.getEnthalpy();
    measure("PH", 40, i -> {
      fluid.setTemperature(i % 2 == 0 ? 255.0 : 265.0);
      ops.PHflash(h);
      if (ops.getOperation() instanceof PHflash) {
        iterations = ((PHflash) ops.getOperation()).getLastIterationCount();
      }
      if (Math.abs(fluid.getTemperature() - 260.0) > 1e-4) {
        throw new IllegalStateException("PH round trip failed");
      }
      return fluid.getTemperature();
    });
  }

  /**
   * Exercise a disabled adjuster and a two-train flowsheet with two independent recycle loops.
   *
   * @throws Exception if a process fails
   */
  private void processes() throws Exception {
    SystemInterface gas = mixture(303.15, 60, new String[] {"methane", "ethane", "propane"}, 0.9, 0.06, 0.04);
    Stream input = new Stream("input", gas.clone());
    input.setFlowRate(1000.0, "kg/hr");
    Heater heater = new Heater("heater", input);
    heater.setOutletTemperature(320.0);
    Adjuster adjuster = new Adjuster("locked");
    adjuster.setAdjustedVariable(input, "mass flow", "kg/hr");
    adjuster.setTargetVariable(heater, "pressure", 60, "bara");
    adjuster.setLockedInactive(true);
    ProcessSystem process = new ProcessSystem("locked");
    process.add(input);
    process.add(heater);
    process.add(adjuster);
    measure("lockedHybrid", 100, i -> {
      process.runHybrid(new UUID(1, i));
      return heater.getOutletStream().getTemperature("K");
    });
    ProcessSystem loops = new ProcessSystem("two recycles");
    Stream[] feed = new Stream[2];
    Recycle[] recycle = new Recycle[2];
    Splitter[] split = new Splitter[2];
    Separator[] sep = new Separator[2];
    for (int t = 0; t < 2; t++) {
      feed[t] = new Stream("feed" + t, gas.clone());
      feed[t].setFlowRate(50000.0, "kg/hr");
      Stream back = new Stream("back" + t, gas.clone());
      back.setFlowRate(0.0, "kg/hr");
      Mixer mixer = new Mixer("mix" + t);
      mixer.addStream(feed[t]);
      mixer.addStream(back);
      sep[t] = new Separator("sep" + t, mixer.getOutletStream());
      split[t] = new Splitter("split" + t, sep[t].getGasOutStream(), 2);
      split[t].setSplitFactors(new double[] {0.8, 0.2});
      recycle[t] = new Recycle("recycle" + t);
      // At these rates the recycle criterion is a percentage. Require tighter closure than the mass check below.
      recycle[t].setFlowTolerance(1e-5);
      recycle[t].addStream(split[t].getSplitStream(1));
      recycle[t].setOutletStream(back);
      loops.add(feed[t]);
      loops.add(back);
      loops.add(mixer);
      loops.add(sep[t]);
      loops.add(split[t]);
      loops.add(recycle[t]);
    }
    measure("twoRecycles", 4, i -> {
      feed[0].setFlowRate(i % 2 == 0 ? 50000.0 : 50500.0, "kg/hr");
      loops.run();
      if (!loops.solved()) {
        throw new IllegalStateException("Unsolved process");
      }
      iterations = 0;
      double flow = 0.0;
      for (int t = 0; t < 2; t++) {
        iterations += recycle[t].getIterations();
        double product = split[t].getSplitStream(0).getFlowRate("kg/hr")
            + sep[t].getLiquidOutStream().getFlowRate("kg/hr");
        if (Math.abs(product - feed[t].getFlowRate("kg/hr")) > 0.5) {
          throw new IllegalStateException("Recycle mass imbalance in train " + t + ", product kg/hr " + product);
        }
        flow += product;
      }
      return flow;
    });
  }
}
