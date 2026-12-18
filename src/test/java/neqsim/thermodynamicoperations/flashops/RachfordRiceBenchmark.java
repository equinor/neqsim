package neqsim.thermodynamicoperations.flashops;

import java.io.PrintWriter;
import java.util.Locale;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Opt-in timing of phase splits and changing-pressure flashes. Run in fresh JVMs on both revisions with the same
 * arguments and compare median times per operation. Correctness checks and CSV writes are outside timed regions.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class RachfordRiceBenchmark {
  /** Prevent instantiation. */
  private RachfordRiceBenchmark() {
  }

  /**
   * Write measured batches after warmup. No wall-clock thresholds are imposed on CI.
   *
   * @param args output CSV path and optional ternary-first flag
   * @throws Exception if validation, a calculation or writing fails
   */
  public static void main(String[] args) throws Exception {
    if (args.length < 1 || args.length > 2 || (args.length == 2 && !"ternary-first".equals(args[1]))) {
      throw new IllegalArgumentException("output.csv [ternary-first]");
    }
    try (PrintWriter out = new PrintWriter(args[0], "UTF-8")) {
      out.println("case,round,calls,ns_per_call,beta_sum");
      measureSplits(out, args.length == 2);
      measureSplits(out, args.length != 2);
      measureFlashes(out);
      if (out.checkError()) {
        throw new IllegalStateException("Failed to write benchmark results");
      }
    }
  }

  /**
   * Time different vapor and liquid fractions, retaining a three-component control.
   *
   * @param out destination for samples
   * @param ternary include a third component
   * @throws Exception if the phase split fails
   */
  private static void measureSplits(PrintWriter out, boolean ternary) throws Exception {
    RachfordRice solver = new RachfordRice();
    double[][] k = new double[16][];
    double[][] z = new double[16][];
    for (int i = 0; i < k.length; i++) {
      double light = 0.35 + 0.02 * i;
      double high = 4.0 + 0.125 * i;
      double low = 0.15 + 0.005 * i;
      k[i] = ternary ? new double[] {high, low, 1.4} : new double[] {high, low};
      z[i] = ternary ? new double[] {0.8 * light, 0.8 * (1.0 - light), 0.2} : new double[] {light, 1.0 - light};
      double beta = solver.calcBeta(k[i], z[i]);
      double residual = 0.0;
      for (int j = 0; j < k[i].length; j++) {
        double delta = k[i][j] - 1.0;
        residual += z[i][j] * delta / (1.0 + beta * delta);
      }
      if (!(beta > 0.0 && beta < 1.0 && Math.abs(residual) < 1e-9)) {
        throw new IllegalStateException("Invalid split for case " + i);
      }
    }
    int calls = 200000;
    for (int round = -5; round < 7; round++) {
      double sum = 0.0;
      long start = System.nanoTime();
      for (int i = 0; i < calls; i++) {
        sum += solver.calcBeta(k[i & 15], z[i & 15]);
      }
      long elapsed = System.nanoTime() - start;
      if (round >= 0) {
        out.printf(Locale.ROOT, "%s,%d,%d,%.3f,%.9f%n", ternary ? "ternary" : "binary", round, calls,
            (double) elapsed / calls, sum);
      }
    }
  }

  /**
   * Time a complete binary SRK flash while alternating the pressure between 20 and 25 bara.
   *
   * @param out destination for samples
   */
  private static void measureFlashes(PrintWriter out) {
    SystemInterface fluid = new SystemSrkEos(260.0, 20.0);
    fluid.addComponent("methane", 0.6);
    fluid.addComponent("n-butane", 0.4);
    fluid.setMixingRule("classic");
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    for (double pressure : new double[] {20.0, 25.0}) {
      fluid.setPressure(pressure);
      operations.TPflash();
      if (fluid.getNumberOfPhases() != 2 || !(fluid.getBeta() > 0 && fluid.getBeta() < 1)) {
        throw new IllegalStateException("Invalid phase split at " + pressure + " bara");
      }
    }
    int calls = 1000;
    for (int round = -5; round < 7; round++) {
      double sum = 0.0;
      long start = System.nanoTime();
      for (int i = 0; i < calls; i++) {
        fluid.setPressure((i & 1) == 0 ? 20.0 : 25.0);
        operations.TPflash();
        sum += fluid.getBeta();
      }
      long elapsed = System.nanoTime() - start;
      if (fluid.getNumberOfPhases() != 2 || !(sum > 0.0 && sum < calls)) {
        throw new IllegalStateException("Expected a two-phase methane/butane flash");
      }
      if (round >= 0) {
        out.printf(Locale.ROOT, "TPflash,%d,%d,%.3f,%.9f%n", round, calls, (double) elapsed / calls, sum);
      }
    }
  }
}
