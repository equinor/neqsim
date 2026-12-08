package neqsim.process.equipment.mixer;

import java.util.Arrays;
import java.util.Locale;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/** Standalone timing probe for repeated, unchanged eight-feed process solves (not first solves). */
public final class MixerRerunBenchmark {
  private MixerRerunBenchmark() {
  }

  /**
   * Warms up 100 reruns, then reports the median of 100 samples and the observed mixer executions.
   *
   * @param args pass reuse to enable the optimization
   */
  public static void main(String[] args) {
    ProcessSystem process = new ProcessSystem();
    Mixer header = new Mixer("header");
    header.setReuseAdiabaticResult(args.length > 0 && "reuse".equals(args[0]));
    Stream[] feeds = new Stream[8];
    for (int i = 0; i < feeds.length; i++) {
      SystemSrkEos fluid = new SystemSrkEos(290 + i, 35);
      fluid.addComponent("methane", 0.98);
      fluid.addComponent("n-butane", 0.02);
      fluid.setMixingRule(2);
      fluid.setTotalFlowRate(100 + i, "kg/hr");
      Stream feed = new Stream("feed" + i, fluid);
      feeds[i] = feed;
      process.add(feed);
      header.addStream(feed);
    }
    process.add(header);
    process.run();
    long[] samples = new long[100];
    int recomputations = 0;
    for (int i = -100; i < samples.length; i++) {
      Object before = header.getOutletStream().getFluid();
      long start = System.nanoTime();
      process.run();
      long duration = System.nanoTime() - start;
      if (i >= 0) {
        samples[i] = duration;
        if (header.getOutletStream().getFluid() != before) {
          recomputations++;
        }
      }
    }
    Arrays.sort(samples);
    System.out.printf(Locale.ROOT, "median_ms=%.5f recalcs=%d rate_kg_hr=%.7f T_K=%.8f solved=%s%n",
        (samples[49] + samples[50]) / 2e6, recomputations, header.getOutletStream().getFlowRate("kg/hr"),
        header.getOutletStream().getTemperature("K"), process.solved());

    double expected = 0.0;
    for (int i = 0; i < feeds.length; i++) {
      SystemPrEos fluid = new SystemPrEos(290 + i, 35);
      fluid.addComponent("methane", 0.98);
      fluid.addComponent("n-butane", 0.02);
      fluid.setMixingRule(2);
      fluid.setTotalFlowRate(100 + i, "kg/hr");
      feeds[i].setThermoSystem(fluid);
      feeds[i].run();
      expected += feeds[i].getFluid().getEnthalpy();
    }
    process.run();
    if (!process.solved() || !(header.getOutletStream().getFluid() instanceof SystemPrEos)
        || !(Math.abs(header.getOutletStream().getFluid().getEnthalpy() - expected) < 1e-3)) {
      throw new IllegalStateException("Header failed to track replacement PR feeds");
    }
  }
}
