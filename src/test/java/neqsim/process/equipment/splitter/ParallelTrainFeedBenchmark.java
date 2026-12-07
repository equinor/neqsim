package neqsim.process.equipment.splitter;

import java.util.Locale;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Times a fresh gas-condensate feed conditioner and four-way train distributor, excluding construction and checks. */
public final class ParallelTrainFeedBenchmark {
  private ParallelTrainFeedBenchmark() {
  }

  /**
   * Runs warmup and measurement batches in the same JVM.
   *
   * @param args optional warmup count, measurement count and unit profiling flag
   */
  public static void main(String[] args) {
    int warmup = args.length > 0 ? Integer.parseInt(args[0]) : 40;
    int count = args.length > 1 ? Integer.parseInt(args[1]) : 40;
    boolean profile = args.length > 2 && Boolean.parseBoolean(args[2]);
    System.out.println("sample,run_ms,split_ms,solved,phases,beta0,duty_W,mass_error_kg_h,energy_error_W,"
        + "max_component_error_mol_s");
    for (int i = -warmup; i < count; i++) {
      SystemInterface fluid = new SystemSrkEos(290.0, 55.0);
      String[] names = {"nitrogen", "CO2", "methane", "ethane", "propane", "n-butane", "n-hexane", "n-decane"};
      double[] amounts = {1, 2, 76, 8, 5, 3, 3, 2};
      for (int j = 0; j < names.length; j++) {
        fluid.addComponent(names[j], amounts[j]);
      }
      fluid.setMixingRule("classic");
      Stream feed = new Stream("feed", fluid);
      feed.setFlowRate(100000.0, "kg/hr");
      Heater heater = new Heater("conditioner", feed);
      heater.setOutTemperature(305.0);
      Splitter splitter = new Splitter("parallel trains", heater.getOutletStream(), 4);
      splitter.setSplitFactors(new double[] {0.25, 0.25, 0.25, 0.25});
      ProcessSystem process = new ProcessSystem();
      process.add(feed);
      process.add(heater);
      process.add(splitter);
      process.setProfilingEnabled(profile);
      long start = System.nanoTime();
      process.run();
      double elapsed = (System.nanoTime() - start) * 1e-6;
      feed.getFluid().init(2);
      double massError = -feed.getFlowRate("kg/hr");
      double energyError = -feed.getFluid().getEnthalpy() - heater.getDuty();
      double[] components = new double[names.length];
      for (int k = 0; k < 4; k++) {
        SystemInterface outlet = splitter.getSplitStream(k).getFluid();
        massError += outlet.getFlowRate("kg/hr");
        energyError += outlet.getEnthalpy();
        for (int j = 0; j < names.length; j++) {
          components[j] += outlet.getComponent(j).getNumberOfmoles();
        }
      }
      double maxError = 0.0;
      for (int j = 0; j < names.length; j++) {
        maxError = Math.max(maxError, Math.abs(components[j] - feed.getFluid().getComponent(j).getNumberOfmoles()));
      }
      boolean solved = process.solved();
      if (!solved || !(Math.abs(energyError) < 0.01 && Math.abs(massError) < 1e-6 && maxError < 1e-9)) {
        throw new AssertionError("Unbalanced run: " + solved + ", " + massError + ", " + energyError + ", " + maxError);
      }
      if (i >= 0) {
        SystemInterface first = splitter.getSplitStream(0).getFluid();
        System.out.printf(Locale.ROOT, "%d,%.6f,%.6f,%b,%d,%.12g,%.12g,%.12g,%.12g,%.12g%n", i, elapsed,
            profile ? process.getExecutionProfile().get("parallel trains")[0] : Double.NaN, solved,
            first.getNumberOfPhases(), first.getBeta(0), heater.getDuty(), massError, energyError, maxError);
      }
    }
  }
}
