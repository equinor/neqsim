package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.AccelerationMethod;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that compressors in recycle loops can be estimated during the iteration without changing the solution,
 * EvenSol/NeqSim-Colab#582.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class LoopCompressorDeferralTest extends neqsim.NeqSimTest {
  /** Recycle tolerance, tight enough to compare two solutions. */
  private static final double TOLERANCE = 1.0e-6;

  /** Two-stage separation with recompression, where the liquid of both scrubbers returns to the separators. */
  private static final class Plant {
    /** The process. */
    private final ProcessSystem process = new ProcessSystem("recompression");
    /** Feed to the high-pressure separator. */
    private final Stream feed = createStream("feed", 1.0e5, 60.0, 20.0);
    /** Low-pressure separator, which gives the export oil. */
    private final Separator lpSeparator;
    /** Compressor whose gas is mixed with other gas before the cooler. */
    private final Compressor lpCompressor;
    /** Compressor with its own cooler. */
    private final Compressor hpCompressor;
    /** Scrubber after the last cooler, which gives the export gas. */
    private final Separator hpScrubber;

    /** Builds the plant. */
    private Plant() {
      Stream mpReturn = createStream("medium-pressure return", 100.0, 30.0, 20.0);
      Stream lpReturn = createStream("low-pressure return", 100.0, 30.0, 3.0);
      Separator mpSeparator = new Separator("MP separator", feed);
      mpSeparator.addStream(mpReturn);
      Heater letDown = new Heater("let-down heater", mpSeparator.getLiquidOutStream());
      letDown.setOutTemperature(333.15);
      letDown.setOutPressure(3.0);
      lpSeparator = new Separator("LP separator", letDown.getOutletStream());
      lpSeparator.addStream(lpReturn);
      Cooler lpCooler = cooler("LP cooler", lpSeparator.getGasOutStream());
      Separator lpScrubber = new Separator("LP scrubber", lpCooler.getOutletStream());
      lpCompressor = compressor("LP compressor", lpScrubber.getGasOutStream(), 20.0);
      Mixer gasMixer = new Mixer("gas mixer");
      gasMixer.addStream(mpSeparator.getGasOutStream());
      gasMixer.addStream(lpCompressor.getOutletStream());
      Cooler mpCooler = cooler("MP cooler", gasMixer.getOutletStream());
      Separator mpScrubber = new Separator("MP scrubber", mpCooler.getOutletStream());
      hpCompressor = compressor("HP compressor", mpScrubber.getGasOutStream(), 60.0);
      Cooler hpCooler = cooler("HP cooler", hpCompressor.getOutletStream());
      hpScrubber = new Separator("HP scrubber", hpCooler.getOutletStream());
      ThrottlingValve hpLiquidValve = new ThrottlingValve("HP liquid valve", hpScrubber.getLiquidOutStream());
      hpLiquidValve.setOutletPressure(20.0);
      Mixer returnMixer = new Mixer("return mixer");
      returnMixer.addStream(mpScrubber.getLiquidOutStream());
      returnMixer.addStream(hpLiquidValve.getOutletStream());

      process.add(feed);
      process.add(mpReturn);
      process.add(lpReturn);
      process.add(mpSeparator);
      process.add(letDown);
      process.add(lpSeparator);
      process.add(lpCooler);
      process.add(lpScrubber);
      process.add(lpCompressor);
      process.add(gasMixer);
      process.add(mpCooler);
      process.add(mpScrubber);
      process.add(hpCompressor);
      process.add(hpCooler);
      process.add(hpScrubber);
      process.add(hpLiquidValve);
      process.add(returnMixer);
      process.add(recycle("LP recycle", lpScrubber.getLiquidOutStream(), lpReturn));
      process.add(recycle("MP recycle", returnMixer.getOutletStream(), mpReturn));
      process.setProfilingEnabled(true);
    }

    /**
     * Creates a stream of the reservoir fluid.
     *
     * @param name stream name
     * @param flow mass flow in kg/hr
     * @param temperature temperature in C
     * @param pressure pressure in bara
     * @return the stream
     */
    private static Stream createStream(String name, double flow, double temperature, double pressure) {
      SystemInterface fluid = new SystemSrkEos(273.15 + temperature, pressure);
      String[] components = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-hexane", "n-octane", "nC10"};
      double[] fractions = {0.30, 0.08, 0.10, 0.09, 0.08, 0.08, 0.12, 0.15};
      for (int i = 0; i < components.length; i++) {
        fluid.addComponent(components[i], fractions[i]);
      }
      fluid.setMixingRule("classic");
      Stream stream = new Stream(name, fluid);
      stream.setFlowRate(flow, "kg/hr");
      return stream;
    }

    /**
     * Creates a cooler to 30 C.
     *
     * @param name unit name
     * @param inlet inlet stream
     * @return the cooler
     */
    private static Cooler cooler(String name, neqsim.process.equipment.stream.StreamInterface inlet) {
      Cooler cooler = new Cooler(name, inlet);
      cooler.setOutTemperature(303.15);
      return cooler;
    }

    /**
     * Creates a polytropic compressor.
     *
     * @param name unit name
     * @param inlet inlet stream
     * @param pressure outlet pressure in bara
     * @return the compressor
     */
    private static Compressor compressor(String name, neqsim.process.equipment.stream.StreamInterface inlet,
        double pressure) {
      Compressor compressor = new Compressor(name, inlet);
      compressor.setOutletPressure(pressure, "bara");
      compressor.setUsePolytropicCalc(true);
      compressor.setPolytropicEfficiency(0.76);
      return compressor;
    }

    /**
     * Creates a recycle.
     *
     * @param name unit name
     * @param source calculated return
     * @param tear stream that carries the return to the separator
     * @return the recycle
     */
    private static Recycle recycle(String name, neqsim.process.equipment.stream.StreamInterface source, Stream tear) {
      Recycle recycle = new Recycle(name);
      recycle.addStream(source);
      recycle.setOutletStream(tear);
      recycle.setTolerance(TOLERANCE);
      recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN);
      recycle.setFlowAcceleration(true);
      return recycle;
    }

    /**
     * Counts the calculations of a unit in the last run.
     *
     * @param unit the unit
     * @return number of times that the unit was run
     */
    private int runs(neqsim.process.equipment.ProcessEquipmentInterface unit) {
      return (int) process.getExecutionProfile().get(unit.getName())[1];
    }
  }

  /**
   * Verifies that two plants have the same solution.
   *
   * @param expected plant solved with all compressor calculations
   * @param actual plant solved with estimates
   */
  private static void assertSameSolution(Plant expected, Plant actual) {
    assertTrue(actual.process.getRunStatus().isConverged(), actual.process.getRunStatusJson());
    assertTrue(actual.process.getRunStatus().isMassBalanceClosed());
    assertRelative(expected.lpSeparator.getLiquidOutStream().getFlowRate("kg/hr"),
        actual.lpSeparator.getLiquidOutStream().getFlowRate("kg/hr"));
    assertRelative(expected.hpScrubber.getGasOutStream().getFlowRate("kg/hr"),
        actual.hpScrubber.getGasOutStream().getFlowRate("kg/hr"));
    assertRelative(expected.lpCompressor.getPower("kW"), actual.lpCompressor.getPower("kW"));
    assertRelative(expected.hpCompressor.getPower("kW"), actual.hpCompressor.getPower("kW"));
    assertRelative(expected.hpCompressor.getOutletStream().getTemperature("K"),
        actual.hpCompressor.getOutletStream().getTemperature("K"));
    assertRelative(((Cooler) expected.process.getUnit("MP cooler")).getDuty(),
        ((Cooler) actual.process.getUnit("MP cooler")).getDuty());
  }

  /**
   * Compares two values with a tolerance that fits the recycle tolerance.
   *
   * @param expected expected value
   * @param actual actual value
   */
  private static void assertRelative(double expected, double actual) {
    assertEquals(expected, actual, 1.0e-5 * Math.abs(expected));
  }

  /** Both execution paths give the same solution with few compressor calculations, also after a feed change. */
  @Test
  void sameSolutionWithFewerCompressorRuns() {
    for (boolean optimized : new boolean[] {true, false}) {
      Plant reference = new Plant();
      Plant deferred = new Plant();
      reference.process.setUseOptimizedExecution(optimized);
      deferred.process.setUseOptimizedExecution(optimized);
      deferred.process.setDeferLoopCompressors(true);
      for (double feedRate : new double[] {1.0e5, 0.7e5}) {
        reference.feed.setFlowRate(feedRate, "kg/hr");
        deferred.feed.setFlowRate(feedRate, "kg/hr");
        reference.process.run();
        deferred.process.run();
        assertSameSolution(reference, deferred);
        assertTrue(2 * deferred.runs(deferred.hpCompressor) < reference.runs(reference.hpCompressor));
        assertTrue(2 * deferred.runs(deferred.lpCompressor) < reference.runs(reference.lpCompressor));
      }
    }
  }

  /** A compressor that calculates its outlet pressure is not estimated. */
  @Test
  void calculatedPressureIsNotEstimated() {
    Plant reference = new Plant();
    Plant deferred = new Plant();
    for (Plant plant : new Plant[] {reference, deferred}) {
      plant.hpCompressor.setCompressionRatio(3.0);
      assertFalse(plant.hpCompressor.isOutletPressureSpecified());
      assertTrue(plant.lpCompressor.isOutletPressureSpecified());
    }
    deferred.process.setDeferLoopCompressors(true);
    reference.process.run();
    deferred.process.run();
    assertSameSolution(reference, deferred);
    assertTrue(deferred.runs(deferred.hpCompressor) >= reference.runs(reference.hpCompressor));
    assertTrue(2 * deferred.runs(deferred.lpCompressor) < reference.runs(reference.lpCompressor));
  }

  /** A cooler with a specified duty needs the real discharge temperature in every pass. */
  @Test
  void coolerWithDutyPreventsEstimate() {
    Plant reference = new Plant();
    Plant deferred = new Plant();
    for (Plant plant : new Plant[] {reference, deferred}) {
      ((Cooler) plant.process.getUnit("HP cooler")).setDuty(-1.0e6);
    }
    deferred.process.setDeferLoopCompressors(true);
    reference.process.run();
    deferred.process.run();
    assertTrue(deferred.runs(deferred.hpCompressor) >= reference.runs(reference.hpCompressor));
    assertTrue(2 * deferred.runs(deferred.lpCompressor) < reference.runs(reference.lpCompressor));
  }

  /** A calculator may read the compressor outside the stream connections, so nothing is estimated. */
  @Test
  void calculatorPreventsEstimate() {
    Plant reference = new Plant();
    Plant deferred = new Plant();
    for (Plant plant : new Plant[] {reference, deferred}) {
      Calculator calculator = new Calculator("power reader");
      calculator.addInputVariable(plant.lpCompressor);
      calculator.setOutputVariable(plant.feed);
      calculator.setCalculationMethod((inputs, output) -> {
      });
      plant.process.add(calculator);
    }
    deferred.process.setDeferLoopCompressors(true);
    reference.process.run();
    deferred.process.run();
    assertEquals(reference.runs(reference.hpCompressor), deferred.runs(deferred.hpCompressor));
  }

  /** When the run is stopped before convergence, the compressors still hold calculated and not estimated results. */
  @Test
  void noEstimateRemainsAfterAnEarlyStop() {
    Plant plant = new Plant();
    plant.process.setDeferLoopCompressors(true);
    plant.process.setStallDetection(1, 0.999);
    plant.process.run();
    assertFalse(plant.process.getRunStatus().isConverged());
    for (Compressor compressor : new Compressor[] {plant.lpCompressor, plant.hpCompressor}) {
      double enthalpyRise = compressor.getOutletStream().getFluid().getEnthalpy("J")
          - compressor.getInletStream().getFluid().getEnthalpy("J");
      assertEquals(compressor.getPower("W"), enthalpyRise, 1.0e-3 * compressor.getPower("W"));
    }
  }
}
