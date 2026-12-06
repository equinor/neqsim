package neqsim.thermodynamicoperations.flashops;

import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.Arrays;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Standalone benchmark for saturation and VH flashes. Each timed public call receives an independent copy of the feed
 * and any envelope seed. Feed preparation, initial tracing and result verification are outside timing. Compare the
 * median of multiple fresh JVM runs on the same machine.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class FlashEquilibriumPerformanceBenchmark {
  /** Prevent construction. */
  private FlashEquilibriumPerformanceBenchmark() {
  }

  /** One checked measurement with preparation and validation outside the recorded interval. */
  @FunctionalInterface
  private interface Sample {
    /**
     * Time one invocation.
     *
     * @return elapsed time in nanoseconds
     * @throws Exception if the public operation fails
     */
    long measure() throws Exception;
  }

  /**
   * Run all cases or select one named case.
   *
   * @param args output CSV, warmup count, measured count, and optional case name
   * @throws Exception if an operation, validation or file write fails
   */
  public static void main(String[] args) throws Exception {
    if (args.length < 3 || args.length > 4) {
      throw new IllegalArgumentException("output.csv warmups repetitions [case]");
    }
    int warmups = Integer.parseInt(args[1]);
    int repeats = Integer.parseInt(args[2]);
    if (warmups < 1 || repeats < 1) {
      throw new IllegalArgumentException("Positive warmup and repetition counts required");
    }
    String selected = args.length == 4 ? args[3] : "all";
    SystemInterface feed = binary(300, 1, 0.5);
    ThermodynamicOperations trace = new ThermodynamicOperations(feed.clone());
    trace.calcPTphaseEnvelope();
    SystemInterface condensate = new SystemSrkEos(280, 90);
    condensate.addComponent("methane", 0.80);
    condensate.addComponent("ethane", 0.10);
    condensate.addComponent("propane", 0.05);
    condensate.addComponent("n-butane", 0.03);
    condensate.addComponent("n-pentane", 0.02);
    condensate.setMixingRule("classic");
    Map<String, Sample> cases = new LinkedHashMap<>();
    cases.put("bubble-low", saturation(feed, true, 100.85077));
    cases.put("bubble-near", saturation(binary(300, 100, 0.5), true, 100.85077));
    cases.put("bubble-cold", saturation(binary(200, 1, 0.8), true, 49.90617));
    cases.put("dew-low", saturation(feed, false, 5.434306));
    cases.put("dew-high", saturation(binary(300, 200, 0.5), false, 5.434306));
    cases.put("dew-condensate", saturation(condensate, false, 13.200912));
    cases.put("cricondenbar", extremum(feed, trace, true, 340.736627, 109.961309));
    cases.put("cricondentherm", extremum(feed, trace, false, 384.137613, 73.944899));
    cases.put("VH-two-phase", vh(binary(300, 12.5, 0.6), binary(330, 25, 0.6)));
    cases.put("VH-rich", richVh(false));
    cases.put("VH-rich-zero", richVh(true));
    cases.put("VH-gas", vh(binary(350, 7, 0.9), binary(380, 12, 0.9)));
    cases.put("TP-control", () -> {
      SystemInterface state = feed.clone();
      ThermodynamicOperations ops = new ThermodynamicOperations(state);
      long start = System.nanoTime();
      ops.TPflash();
      long elapsed = System.nanoTime() - start;
      check(state.getNumberOfPhases(), 1, 0);
      return elapsed;
    });
    if (!selected.equals("all") && !cases.containsKey(selected)) {
      throw new IllegalArgumentException("Unknown case " + selected);
    }
    try (PrintWriter output = new PrintWriter(new FileWriter(args[0]))) {
      output.println("case,median_us");
      for (Map.Entry<String, Sample> entry : cases.entrySet()) {
        if (selected.equals("all") || selected.equals(entry.getKey())) {
          long[] samples = new long[repeats];
          for (int i = -warmups; i < repeats; i++) {
            long elapsed = entry.getValue().measure();
            if (i >= 0) {
              samples[i] = elapsed;
            }
          }
          Arrays.sort(samples);
          output.printf(Locale.ROOT, "%s,%.2f%n", entry.getKey(), samples[repeats / 2] / 1000.0);
        }
      }
      if (output.checkError()) {
        throw new IllegalStateException("Failed to write benchmark results");
      }
    }
  }

  /**
   * Prepare a saturation measurement and check the resulting pressure.
   *
   * @param initial fresh feed
   * @param bubble select bubble pressure, otherwise HC dew pressure
   * @param pressure expected saturation pressure in bara
   * @return checked measurement
   */
  private static Sample saturation(SystemInterface initial, boolean bubble, double pressure) {
    return () -> {
      SystemInterface state = initial.clone();
      ThermodynamicOperations ops = new ThermodynamicOperations(state);
      long start = System.nanoTime();
      if (bubble) {
        ops.bubblePointPressureFlash(true);
      } else {
        ops.dewPointPressureFlashHC();
      }
      long elapsed = System.nanoTime() - start;
      check(state.getPressure(), pressure, 2e-6);
      return elapsed;
    };
  }

  /**
   * Prepare an extremum measurement from the supplied trace and check both refined coordinates.
   *
   * @param feed original fluid
   * @param trace traced envelope
   * @param bar select pressure maximum, otherwise temperature maximum
   * @param temperature expected temperature in K
   * @param pressure expected pressure in bara
   * @return checked measurement
   */
  private static Sample extremum(SystemInterface feed, ThermodynamicOperations trace, boolean bar, double temperature,
      double pressure) {
    String kind = bar ? "cricondenbar" : "cricondentherm";
    return () -> {
      ThermodynamicOperations ops = new ThermodynamicOperations(feed.clone());
      double[] point = trace.get(kind).clone();
      double[] x = trace.get(kind + "X").clone();
      double[] y = trace.get(kind + "Y").clone();
      long start = System.nanoTime();
      if (bar) {
        ops.calcCricoP(point, x, y);
      } else {
        ops.calcCricoT(point, x, y);
      }
      long elapsed = System.nanoTime() - start;
      check(point[0], temperature, 1e-7);
      check(point[1], pressure, 1e-7);
      return elapsed;
    };
  }

  /**
   * Prepare a displaced fourteen-component SRK VH case.
   *
   * @param zeroSlot whether to retain an additional inactive component
   * @return checked measurement
   */
  private static Sample richVh(boolean zeroSlot) {
    SystemInterface rich = new SystemSrkEos(300, 45);
    rich.addComponent("methane", 0.70);
    rich.addComponent("n-butane", 0.20);
    for (String component : new String[] {"nitrogen", "CO2", "ethane", "propane", "i-butane", "i-pentane", "n-pentane",
        "n-hexane", "n-heptane", "nC10", "nC16", "nC20"}) {
      rich.addComponent(component, 0.10 / 12.0);
    }
    if (zeroSlot) {
      rich.addComponent("nC9", 0.0);
    }
    rich.setMixingRule("classic");
    SystemInterface displaced = rich.clone();
    displaced.setTemperature(345.0);
    displaced.setPressure(22.5);
    return vh(displaced, rich);
  }

  /**
   * Generate both extensive specifications from an independent TP flash.
   *
   * @param initial displaced feed
   * @param target reference equilibrium
   * @return checked measurement
   */
  private static Sample vh(SystemInterface initial, SystemInterface target) {
    new ThermodynamicOperations(target).TPflash();
    double volume = target.getVolume();
    double enthalpy = target.getEnthalpy();
    return () -> {
      SystemInterface state = initial.clone();
      ThermodynamicOperations ops = new ThermodynamicOperations(state);
      long start = System.nanoTime();
      ops.VHflash(volume, enthalpy);
      long elapsed = System.nanoTime() - start;
      check(state.getVolume(), volume, 1e-8);
      check(state.getEnthalpy(), enthalpy, 1e-8);
      check(state.getTemperature(), target.getTemperature(), 1e-7);
      check(state.getPressure(), target.getPressure(), 1e-7);
      return elapsed;
    };
  }

  /**
   * Construct a methane/n-butane binary.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param methane mole fraction of methane
   * @return initialized feed specification
   */
  private static SystemInterface binary(double temperature, double pressure, double methane) {
    SystemInterface fluid = new SystemPrEos(temperature, pressure);
    fluid.addComponent("methane", methane);
    fluid.addComponent("n-butane", 1.0 - methane);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Check a finite result with a combined relative and absolute tolerance.
   *
   * @param actual measured value
   * @param expected reference value
   * @param tolerance scaled acceptance tolerance
   */
  private static void check(double actual, double expected, double tolerance) {
    if (!(Math.abs(actual - expected) <= tolerance * Math.max(1.0, Math.abs(expected)))) {
      throw new AssertionError("Expected " + expected + ", got " + actual);
    }
  }
}
