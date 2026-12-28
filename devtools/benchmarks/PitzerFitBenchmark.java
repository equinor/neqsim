import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import neqsim.thermo.phase.PitzerBinaryVolumetricModel;
import neqsim.thermo.phase.PitzerBinaryVolumetricRegression;
import neqsim.thermo.phase.PitzerBinaryVolumetricRegression.Observation;

/**
 * Times complete weighted CaCl2 fits on the regression test grid in a fresh JVM.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PitzerFitBenchmark {
  private static volatile Object sink;

  /**
   * Run warmed batches and emit median nanoseconds and allocated bytes per fit.
   *
   * @param args unused
   */
  public static void main(String[] args) {
    var model = new PitzerBinaryVolumetricModel(1, 2, 2, -1);
    var regression = new PitzerBinaryVolumetricRegression(model);
    var state = new PitzerBinaryVolumetricModel.StateParameters(323.15, 2e7, 1.2e-6, 2e-10, -7e-11, 1.1e-11);
    List<Observation> data = new ArrayList<>();
    for (double m : new double[] {0.02, 0.08, 0.2, 0.5, 1, 2, 3.5, 5, 6}) {
      double volume = model.calculateApparentMolarVolume(m, 17.6e-6, state);
      data.add(new Observation(m, volume, 2e-8, data.size() % 2 == 0 ? "a" : "b"));
    }
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    bean.setThreadAllocatedMemoryEnabled(true);
    int count = 5000;
    double[] times = new double[9];
    double[] bytes = new double[9];
    for (int batch = -6; batch < times.length; batch++) {
      long before = bean.getCurrentThreadAllocatedBytes();
      long start = System.nanoTime();
      for (int i = 0; i < count; i++) {
        sink = regression.fit(data, 323.15, 2e7, 1.2e-6);
      }
      long elapsed = System.nanoTime() - start;
      if (batch >= 0) {
        times[batch] = (double) elapsed / count;
        bytes[batch] = (double) (bean.getCurrentThreadAllocatedBytes() - before) / count;
      }
    }
    Arrays.sort(times);
    Arrays.sort(bytes);
    var result = (PitzerBinaryVolumetricRegression.FitResult) sink;
    if (!(Math.abs(result.getLimitingApparentMolarVolume() - 17.6e-6) < 1e-17)) {
      throw new AssertionError("Unexpected fitted limiting volume");
    }
    System.out.printf(java.util.Locale.ROOT, "%.1f %.1f%n", times[4], bytes[4]);
  }
}
