package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.NeqSimTest;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression coverage for the surge line of generated maps and for speed solving with embedded anti-surge control
 * (EvenSol/NeqSim-Colab issues 629 and 630).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CompressorGeneratedMapSurgeTest extends NeqSimTest {
  /** Speed lines used in the reported cases, in rpm. */
  private static final double[] SPEEDS = {5400.0, 6300.0, 7200.0, 8100.0, 9000.0, 9450.0};

  /**
   * Builds the export compressor of the issue reports.
   *
   * @return a compressor that was run at 80 t/h, 35 bara suction and 75 bara discharge
   */
  private Compressor createCompressor() {
    SystemInterface fluid = new SystemSrkEos(303.15, 35.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.05);
    fluid.setMixingRule("classic");
    Stream suction = new Stream("suction", fluid);
    suction.setFlowRate(80000.0, "kg/hr");
    suction.run();
    Compressor compressor = new Compressor("K-100", suction);
    compressor.setOutletPressure(75.0);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.77);
    compressor.setSpeed(9000.0);
    compressor.run();
    return compressor;
  }

  /**
   * Generates a map for a compressor that has been run.
   *
   * @param compressor compressor at its design point
   * @param chartType chart type accepted by the generator
   * @param option generation option
   * @return the generated chart
   */
  private CompressorChart generate(Compressor compressor, String chartType, String option) {
    CompressorChartGenerator generator = new CompressorChartGenerator(compressor);
    generator.setChartType(chartType);
    return (CompressorChart) generator.generateCompressorChart(option, SPEEDS);
  }

  /**
   * The surge curve must reproduce the first point of every generated speed line.
   *
   * @param chartType chart type accepted by the generator
   * @param option generation option
   */
  @ParameterizedTest
  @CsvSource({"fan law, normal curves", "interpolate and extrapolate, normal curves", "fan law, mid range",
      "interpolate and extrapolate, mid range"})
  void surgeCurvePassesThroughSpeedLineSurgePoints(String chartType, String option) {
    CompressorChart chart = generate(createCompressor(), chartType, option);
    double[][] flows = chart.getFlows();
    double[][] heads = chart.getHeads();
    assertEquals(SPEEDS.length, flows.length);
    for (int i = 0; i < flows.length; i++) {
      assertEquals(flows[i][0], chart.getSurgeCurve().getSurgeFlow(heads[i][0]), 1.0e-6 * flows[i][0],
          chartType + ", " + option + ", " + SPEEDS[i] + " rpm");
    }
  }

  /** A generated map with one speed line must have a constant surge flow at that line's first point. */
  @Test
  void singleSpeedMapUsesItsOwnSurgePoint() {
    CompressorChartGenerator generator = new CompressorChartGenerator(createCompressor());
    CompressorChart chart = (CompressorChart) generator.generateCompressorChart("normal curves",
        new double[] {9000.0});
    assertEquals(chart.getFlows()[0][0], chart.getSurgeCurve().getSurgeFlow(chart.getHeads()[0][0]), 1.0e-9);
  }

  /**
   * The speed solve must meet the discharge target on both sides of the surge line.
   *
   * @param massFlow net suction rate in kg/h
   */
  @ParameterizedTest
  @ValueSource(doubles = {80000.0, 70000.0, 60000.0, 58000.0, 56000.0, 54000.0, 52000.0, 50000.0, 40000.0, 25000.0,
      10000.0})
  void speedSolveMeetsTargetWithEmbeddedAntiSurge(double massFlow) {
    Compressor compressor = createCompressor();
    CompressorChart chart = generate(compressor, "fan law", "normal curves");
    compressor.setCompressorChart(chart);
    compressor.setSolveSpeed(true);
    compressor.getAntiSurge().setActive(true);
    compressor.getAntiSurge().setSurgeControlFactor(1.1);
    ((Stream) compressor.getInletStream()).setFlowRate(massFlow, "kg/hr");
    compressor.getInletStream().run();
    compressor.setOutletPressure(75.0);
    compressor.run();

    assertTrue(compressor.isSpeedSolveConverged(), "speed solve at " + massFlow + " kg/h");
    assertEquals(75.0, compressor.getOutletStream().getPressure("bara"), 2.0e-3);
    double netFlow = compressor.getInletStream().getFlowRate("m3/hr");
    double grossFlow = netFlow * (1.0 + compressor.getAntiSurge().getCurrentSurgeFraction());
    double surgeFlow = chart.getSurgeCurve().getSurgeFlow(chart.getPolytropicHead(grossFlow, compressor.getSpeed()));
    assertTrue(grossFlow >= surgeFlow * (1.0 - 1.0e-9), "map flow must be outside surge");
    if (massFlow <= 50000.0) {
      assertTrue(grossFlow > netFlow, "recycle is needed at " + massFlow + " kg/h");
    }
  }
}
