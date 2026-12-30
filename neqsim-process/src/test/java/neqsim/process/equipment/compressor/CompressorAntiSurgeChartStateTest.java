package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Check the implicit cold recycle against a separate once-through machine at the gross flow.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CompressorAntiSurgeChartStateTest {
  /**
   * Three speed lines around the stage-two duty in EvenSol/NeqSim-Colab issue 520.
   *
   * @param massFlow external flow in kg/h
   * @param meter whether head and surge data are both supplied in metres
   * @return fixed-speed compressor at 84 bara suction
   */
  private Compressor machine(double massFlow, boolean meter) {
    SystemSrkEos gas = new SystemSrkEos(303.15, 84.0);
    gas.addComponent("nitrogen", 0.3);
    gas.addComponent("CO2", 0.3);
    gas.addComponent("methane", 88.0);
    gas.addComponent("ethane", 4.0);
    gas.addComponent("propane", 3.0);
    gas.addComponent("i-butane", 2.0);
    gas.setMixingRule(2);
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(massFlow, "kg/hr");
    feed.run();
    Compressor compressor = new Compressor("export", feed);
    double[] conditions = {28.01, 100, 26.2, 0.89};
    double[][] flows = {{1952.4, 2221.8, 2582.5, 2925.6, 3199.2, 3468.3, 3672.2, 3962.7},
        {1799.8, 2060.6, 2408.2, 2686.2, 2977.2, 3268.1, 3498, 3771.2},
        {1690.8, 1934.1, 2199.2, 2516.3, 2833.4, 3145.9, 3397.6, 3597.2}};
    double[][] heads = {{80.0375, 78.8934, 76.2142, 71.8678, 67.0062, 60.6061, 53.0499, 39.728},
        {72.2122, 71.8369, 68.9009, 65.8341, 60.7167, 54.702, 47.2749, 35.7471},
        {65.1576, 64.5253, 62.6118, 59.1619, 54.0455, 47.0059, 39.195, 31.6387}};
    double[][] efficiencies = {{77.25, 79.42, 80.74, 80.52, 79.22, 75.47, 69.6, 58.73},
        {77.01, 79.31, 80.89, 80.72, 79.53, 75.59, 69.68, 60}, {77, 79.17, 80.8, 80.65, 78.85, 73.67, 66.27, 57.67}};
    double[] surgeHeads = {80.0375, 72.2122, 65.1576};
    if (meter) {
      for (int i = 0; i < heads.length; i++) {
        for (int k = 0; k < heads[i].length; k++) {
          heads[i][k] *= 1000.0 / 9.81;
        }
        surgeHeads[i] *= 1000.0 / 9.81;
      }
    }
    compressor.getCompressorChart().setCurves(conditions, new double[] {12913, 12298, 11683}, flows, heads,
        efficiencies);
    compressor.getCompressorChart().setHeadUnit(meter ? "meter" : "kJ/kg");
    compressor.getCompressorChart().getSurgeCurve().setCurve(conditions, new double[] {1952.4, 1799.8, 1690.8},
        surgeHeads);
    compressor.setUsePolytropicCalc(true);
    compressor.setSpeed(12000.0);
    compressor.getAntiSurge().setSurgeControlFactor(1.05);
    return compressor;
  }

  /**
   * A recycle changes throughput and shaft power while the external stream stays at net flow.
   *
   * @param meter use metres instead of kJ/kg
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void matchesGrossFlowWithoutChangingExternalInventory(boolean meter) {
    Compressor compressor = machine(115000.0, meter);
    compressor.getAntiSurge().setActive(true);
    compressor.run();
    double ratio = 1.0 + compressor.getAntiSurge().getCurrentSurgeFraction();
    assertTrue(ratio > 1.0);
    double feedFlow = compressor.getInletStream().getFlowRate("m3/hr");
    double initialHead = compressor.getCompressorChart().getPolytropicHead(feedFlow, compressor.getSpeed());
    double surge = compressor.getCompressorChart().getSurgeCurve().getSurgeFlow(initialHead);
    assertEquals(1.05 * surge, ratio * feedFlow, 1e-5);
    Compressor reference = machine(115000.0 * ratio, meter);
    reference.run();
    double pressure = compressor.getOutletStream().getPressure("bara");
    assertTrue(pressure > 135.0 && pressure < 155.0);
    assertEquals(reference.getOutletStream().getPressure("bara"), pressure, 1e-4);
    assertEquals(reference.getOutletStream().getTemperature("K"), compressor.getOutletStream().getTemperature("K"),
        1e-4);
    assertEquals(reference.getPower(), compressor.getPower(), 1.0);
    assertEquals(compressor.getPower(), compressor.dH, 1.0);
    assertEquals(reference.getPolytropicHead("kJ/kg"), compressor.getPolytropicHead("kJ/kg"), 1e-5);
    assertEquals(115000.0, compressor.getInletStream().getFlowRate("kg/hr"), 1e-6);
    assertEquals(115000.0, compressor.getOutletStream().getFlowRate("kg/hr"), 1e-6);
    double netWork = compressor.getOutletStream().getFluid().getEnthalpy()
        - compressor.getInletStream().getFluid().getEnthalpy();
    assertEquals(ratio * netWork, compressor.getPower(), 1.0);
  }

  /** An earlier recycle must not inflate the power of a later point to the right of surge. */
  @Test
  void clearsPreviousRecycleAtNormalFlow() {
    Compressor compressor = machine(115000.0, false);
    compressor.getAntiSurge().setActive(true);
    compressor.run();
    assertTrue(compressor.getAntiSurge().getCurrentSurgeFraction() > 0.0);
    compressor.getInletStream().setFlowRate(160000.0, "kg/hr");
    compressor.getInletStream().run();
    compressor.run();
    Compressor reference = machine(160000.0, false);
    reference.run();
    assertEquals(0.0, compressor.getAntiSurge().getCurrentSurgeFraction(), 0.0);
    assertEquals(reference.getPower(), compressor.getPower(), 1.0);
    assertEquals(reference.getOutletPressure(), compressor.getOutletPressure(), 1e-4);
  }

  /** A control target below the current throughput cannot clear surge. */
  @Test
  void rejectsNonIncreasingRecycleFlow() {
    Compressor compressor = machine(115000.0, false);
    compressor.getAntiSurge().setActive(true);
    compressor.getAntiSurge().setSurgeControlFactor(0.5);
    assertThrows(Compressor.ChartOperatingPointException.class, () -> compressor.run());
  }
}
