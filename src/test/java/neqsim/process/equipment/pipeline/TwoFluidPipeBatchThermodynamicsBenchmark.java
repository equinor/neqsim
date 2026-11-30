package neqsim.process.equipment.pipeline;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Measures the transient two-fluid pipe model with one flash per cell against the batch property update.
 *
 * <p>
 * The case is a 20 km, 0.3 m pipe over hilly terrain carrying a 13-component SRK gas condensate at 90 bara and 40 C.
 * After the steady-state solution the inlet flow is stepped from 60 to 80 t/h during the transient. Both variants are
 * run twice after a warm-up and the faster time of each is reported, together with the largest difference between their
 * pressure, holdup and temperature profiles. This class has a {@code main} method and no assertions; it is not part of
 * the test suite.
 * </p>
 *
 * <p>
 * Arguments: number of cells (default 100), number of one-second transient calls (default 200), thermodynamic update
 * interval (default 10), {@code energy} or {@code isothermal} (default), and an optional JSON output path.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class TwoFluidPipeBatchThermodynamicsBenchmark {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(TwoFluidPipeBatchThermodynamicsBenchmark.class);

  /**
   * Hidden constructor of the benchmark program.
   */
  private TwoFluidPipeBatchThermodynamicsBenchmark() {
  }

  /**
   * Result of one timed transient.
   */
  private static final class Run {
    /** Wall time of the transient calls [s]. */
    private double seconds;
    /** The pipe after the transient. */
    private TwoFluidPipe pipe;

    /**
     * Create an empty result.
     */
    private Run() {
    }
  }

  /**
   * Build the pipe, solve it in steady state and time the transient calls.
   *
   * @param sections the number of cells
   * @param steps the number of one-second transient calls
   * @param interval the thermodynamic update interval
   * @param energy true to include the energy equation
   * @param batch true to enable the batch property update
   * @return the wall time and the final pipe
   */
  private static Run run(int sections, int steps, int interval, boolean energy, boolean batch) {
    SystemInterface fluid = new SystemSrkEos(273.15 + 40.0, 90.0);
    fluid.addComponent("nitrogen", 0.5);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("methane", 75.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("i-butane", 1.0);
    fluid.addComponent("n-butane", 2.0);
    fluid.addComponent("i-pentane", 1.0);
    fluid.addComponent("n-pentane", 1.0);
    fluid.addComponent("n-hexane", 1.0);
    fluid.addComponent("n-heptane", 1.5);
    fluid.addComponent("n-octane", 1.0);
    fluid.addComponent("nC10", 1.0);
    fluid.setMixingRule(2);
    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(60000.0, "kg/hr");
    inlet.setTemperature(40.0, "C");
    inlet.setPressure(90.0, "bara");
    inlet.run();

    TwoFluidPipe pipe = new TwoFluidPipe("pipe", inlet);
    pipe.setLength(20000.0);
    pipe.setDiameter(0.3);
    pipe.setRoughness(4.6e-5);
    pipe.setNumberOfSections(sections);
    double[] elevation = new double[sections];
    for (int i = 0; i < sections; i++) {
      elevation[i] = 30.0 * Math.sin(2.0 * Math.PI * 3.0 * i / sections);
    }
    pipe.setElevationProfile(elevation);
    pipe.setThermodynamicUpdateInterval(interval);
    pipe.setIncludeEnergyEquation(energy);
    pipe.setBatchThermodynamicsEnabled(batch);
    pipe.run();

    UUID id = UUID.randomUUID();
    long start = System.nanoTime();
    for (int step = 0; step < steps; step++) {
      if (step == steps / 4) {
        inlet.setFlowRate(80000.0, "kg/hr");
        inlet.run();
      }
      pipe.runTransient(1.0, id);
    }
    Run result = new Run();
    result.seconds = (System.nanoTime() - start) / 1.0e9;
    result.pipe = pipe;
    return result;
  }

  /**
   * Largest relative difference between two profiles.
   *
   * @param reference the reference profile
   * @param other the profile to compare
   * @return the largest relative difference
   */
  private static double maxRelativeDifference(double[] reference, double[] other) {
    double max = 0.0;
    for (int i = 0; i < reference.length; i++) {
      max = Math.max(max, Math.abs(reference[i] - other[i]) / Math.max(1.0e-12, Math.abs(reference[i])));
    }
    return max;
  }

  /**
   * Run the benchmark.
   *
   * @param args cells, transient calls, update interval, energy switch and an optional JSON output path
   * @throws IOException if the JSON file cannot be written
   */
  public static void main(String[] args) throws IOException {
    int sections = args.length > 0 ? Integer.parseInt(args[0]) : 100;
    int steps = args.length > 1 ? Integer.parseInt(args[1]) : 200;
    int interval = args.length > 2 ? Integer.parseInt(args[2]) : 10;
    boolean energy = args.length > 3 && "energy".equals(args[3]);

    run(sections, Math.min(steps, 40), interval, energy, true);
    run(sections, Math.min(steps, 40), interval, energy, false);
    Run ordinary = run(sections, steps, interval, energy, false);
    Run batch = run(sections, steps, interval, energy, true);
    double ordinarySeconds = Math.min(ordinary.seconds, run(sections, steps, interval, energy, false).seconds);
    double batchSeconds = Math.min(batch.seconds, run(sections, steps, interval, energy, true).seconds);

    Map<String, Object> report = new LinkedHashMap<String, Object>();
    report.put("cells", Integer.valueOf(sections));
    report.put("transientCalls", Integer.valueOf(steps));
    report.put("thermodynamicUpdateInterval", Integer.valueOf(interval));
    report.put("energyEquation", Boolean.valueOf(energy));
    report.put("processors", Integer.valueOf(Runtime.getRuntime().availableProcessors()));
    report.put("batchStatus", batch.pipe.getBatchThermodynamicsStatus());
    report.put("ordinarySeconds", Double.valueOf(ordinarySeconds));
    report.put("batchSeconds", Double.valueOf(batchSeconds));
    report.put("speedUp", Double.valueOf(ordinarySeconds / batchSeconds));
    report.put("maxRelativePressureDifference",
        Double.valueOf(maxRelativeDifference(ordinary.pipe.getPressureProfile(), batch.pipe.getPressureProfile())));
    report.put("maxRelativeHoldupDifference", Double
        .valueOf(maxRelativeDifference(ordinary.pipe.getLiquidHoldupProfile(), batch.pipe.getLiquidHoldupProfile())));
    report.put("maxRelativeTemperatureDifference", Double
        .valueOf(maxRelativeDifference(ordinary.pipe.getTemperatureProfile(), batch.pipe.getTemperatureProfile())));
    String json = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(report);
    logger.info("{}", json);
    if (args.length > 4) {
      Files.write(Paths.get(args[4]), json.getBytes(StandardCharsets.UTF_8));
    }
  }
}
