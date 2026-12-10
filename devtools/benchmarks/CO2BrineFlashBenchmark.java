import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Locale;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.flashops.CO2BrinePhaseEquilibrium;

/**
 * Measures the constrained CO2/brine flash on twelve fixed feeds. Run against each shaded JAR in fresh JVMs.
 *
 * @author Even Solbraa and contributors
 * @version 1.0
 */
public final class CO2BrineFlashBenchmark {
  private CO2BrineFlashBenchmark() {
  }

  /** Counts phase evaluations across clones of a feed in the single-threaded work-count run. */
  private static final class CountingFluid extends SystemElectrolyteCPAstatoil {
    private static final long serialVersionUID = 1L;
    private static int evaluations;

    CountingFluid(double temperature, double pressure) {
      super(temperature, pressure);
    }

    @Override
    public void init(int level) {
      if (level == 1) {
        evaluations += getNumberOfPhases();
      }
      super.init(level);
    }

    @Override
    public void init(int level, int phase) {
      if (level == 1) {
        evaluations++;
      }
      super.init(level, phase);
    }
  }

  /**
   * Produces independent feed states spanning temperature, pressure and salt inventory.
   *
   * @param countEvaluations use instrumented fluids for the separate count run
   * @return configured systems before equilibrium calculations
   */
  private static SystemInterface[] feeds(boolean countEvaluations) {
    double[] temperatures = {323.15, 373.15, 423.15};
    double[] pressures = {50.0, 100.0, 150.0, 200.0};
    double[] saltMoles = {1.0, 3.0, 6.0};
    SystemInterface[] systems = new SystemInterface[temperatures.length * pressures.length];
    int index = 0;
    for (double temperature : temperatures) {
      for (double pressure : pressures) {
        SystemInterface fluid = countEvaluations ? new CountingFluid(temperature, pressure)
            : new SystemElectrolyteCPAstatoil(temperature, pressure);
        fluid.addComponent("CO2", 10.0);
        fluid.addComponent("water", 55.51);
        fluid.addComponent("Na+", saltMoles[index % saltMoles.length]);
        fluid.addComponent("Cl-", saltMoles[index % saltMoles.length]);
        fluid.setMixingRule(10);
        fluid.setMultiPhaseCheck(true);
        systems[index++] = fluid;
      }
    }
    return systems;
  }

  /**
   * Prints wall and current-thread CPU time per flash, plus an equilibrium checksum. Excludes initialization and cloning.
   *
   * @param args pass --count to report phase evaluations per feed instead of elapsed time
   */
  public static void main(String[] args) {
    if (args.length == 1 && "--count".equals(args[0])) {
      System.out.println("feed,phase_evaluations");
      SystemInterface[] systems = feeds(true);
      for (int index = 0; index < systems.length; index++) {
        CountingFluid.evaluations = 0;
        new CO2BrinePhaseEquilibrium(systems[index]).run();
        System.out.printf(Locale.ROOT, "%d,%d%n", index, CountingFluid.evaluations);
      }
      return;
    }
    if (args.length != 0) {
      throw new IllegalArgumentException("Usage: CO2BrineFlashBenchmark [--count]");
    }
    ThreadMXBean threads = ManagementFactory.getThreadMXBean();
    if (!threads.isCurrentThreadCpuTimeSupported()) {
      throw new IllegalStateException("Benchmark requires current-thread CPU time");
    }
    threads.setThreadCpuTimeEnabled(true);
    SystemInterface[] templates = feeds(false);
    System.out.println("wall_ms,cpu_ms,checksum");
    for (int round = 0; round < 28; round++) {
      SystemInterface[] batch = new SystemInterface[templates.length];
      for (int i = 0; i < batch.length; i++) {
        batch[i] = templates[i].clone();
      }
      long wallStart = System.nanoTime();
      long cpuStart = threads.getCurrentThreadCpuTime();
      for (SystemInterface fluid : batch) {
        new CO2BrinePhaseEquilibrium(fluid).run();
      }
      long cpuNanos = threads.getCurrentThreadCpuTime() - cpuStart;
      long wallNanos = System.nanoTime() - wallStart;
      double checksum = 0.0;
      for (SystemInterface fluid : batch) {
        if (fluid.getNumberOfPhases() != 2) {
          throw new IllegalStateException("Expected two phases");
        }
        checksum += fluid.getBeta(0) + fluid.getPhase(1).getComponent("CO2").getx();
      }
      if (round >= 12) {
        double nanosPerMillisPerBatch = 1.0e6 * batch.length;
        System.out.printf(Locale.ROOT, "%.6f,%.6f,%.15f%n", wallNanos / nanosPerMillisPerBatch,
            cpuNanos / nanosPerMillisPerBatch, checksum);
      }
    }
  }
}
