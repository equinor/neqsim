import java.util.Arrays;
import java.util.Locale;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Measures warmed legacy hydrate calls. Each line reports the boundary, median and 90th percentile in ms. */
public final class HydrateOnsetBenchmark {
  private HydrateOnsetBenchmark() {
  }

  private static SystemInterface feed(int structure) {
    SystemInterface fluid = new SystemPrEos(278.0, 30.0);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", 8.0);
    if (structure == 2) {
      fluid.addComponent("ethane", 0.39);
      fluid.addComponent("propane", 0.17);
    } else if (structure == 3) {
      fluid.addComponent("M-cy-C6", 1.0);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  public static void main(String[] args) throws Exception {
    int structure = Integer.parseInt(args[0]);
    boolean pressure = "pressure".equals(args[1]);
    SystemInterface fluid = feed(structure);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    double[] samples = new double[31];
    double boundary = Double.NaN;
    for (int i = -20; i < samples.length; i++) {
      fluid.setTemperature(structure == 3 ? 277.65 : 278.0);
      fluid.setPressure(structure == 1 ? 40.0 : structure == 2 ? 30.0 : 20.0);
      long start = System.nanoTime();
      if (pressure) {
        ops.hydrateFormationPressure();
      } else {
        ops.hydrateFormationTemperature();
      }
      long elapsed = System.nanoTime() - start;
      if (i >= 0) {
        samples[i] = elapsed / 1e6;
      }
      if (!ops.getHydrateEquilibriumDiagnostics().isConverged()
          || ops.getHydrateEquilibriumDiagnostics().getHydrateStructure() != structure) {
        throw new IllegalStateException("Unexpected hydrate lattice or convergence for " + structure);
      }
      double value = pressure ? fluid.getPressure() : fluid.getTemperature();
      if (i > -20 && Math.abs(value - boundary) > 1e-4) {
        throw new IllegalStateException("Boundary changed across identical trials");
      }
      boundary = value;
    }
    Arrays.sort(samples);
    System.out.printf(Locale.ROOT, "HYDRATE_BENCH,%s,%d,%s,%.8f,%.5f,%.5f%n", args[2], structure, args[1],
        boundary, samples[15], samples[27]);
  }
}
