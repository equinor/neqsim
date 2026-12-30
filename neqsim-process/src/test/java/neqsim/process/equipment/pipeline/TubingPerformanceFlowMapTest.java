package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.NeqSimTest;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Compares the flow-map Beggs-Brill option of {@link TubingPerformance} with {@link PipeBeggsAndBrills}
 * (EvenSol/NeqSim-Colab issue 626).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TubingPerformanceFlowMapTest extends NeqSimTest {
  /** Tubing length in m. */
  private static final double LENGTH = 2000.0;
  /** Tubing inner diameter in m. */
  private static final double DIAMETER = 0.112;
  /** Wall roughness in m. */
  private static final double ROUGHNESS = 2.0e-5;

  /**
   * Creates a live-oil stream.
   *
   * @param massFlow mass flow rate in kg/s
   * @param pressure inlet pressure in bara
   * @return stream that has been run
   */
  private Stream createFeed(double massFlow, double pressure) {
    SystemInterface fluid = new SystemSrkEos(363.15, pressure);
    fluid.addComponent("methane", 0.50);
    fluid.addComponent("propane", 0.08);
    fluid.addComponent("n-heptane", 0.17);
    fluid.addComponent("nC10", 0.25);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(massFlow, "kg/sec");
    feed.run();
    return feed;
  }

  /**
   * Calculates the tubing pressure drop with one correlation.
   *
   * @param feed inlet stream
   * @param inclination angle from horizontal in degrees
   * @param correlation tubing correlation
   * @return pressure drop in bar
   */
  private double tubingDrop(Stream feed, double inclination, TubingPerformance.CorrelationType correlation) {
    TubingPerformance tubing = new TubingPerformance("tubing", feed);
    tubing.setLength(LENGTH);
    tubing.setDiameter(DIAMETER);
    tubing.setInclination(inclination);
    tubing.setRoughness(ROUGHNESS);
    tubing.setNumberOfSegments(40);
    tubing.setTemperatureModel(TubingPerformance.TemperatureModel.ISOTHERMAL);
    tubing.setCorrelationType(correlation);
    tubing.run();
    return tubing.getPressureDrop();
  }

  /**
   * The independent pipe class and the flow-map option must give the same isothermal pressure drop.
   *
   * @param massFlow mass flow rate in kg/s
   * @param pressure inlet pressure in bara
   * @param inclination angle from horizontal in degrees
   */
  @ParameterizedTest
  @CsvSource({"2.0, 150.0, 90.0", "6.0, 150.0, 90.0", "15.0, 150.0, 90.0", "6.0, 120.0, 45.0", "15.0, 110.0, 5.0",
      "6.0, 60.0, -30.0"})
  void flowMapOptionAgreesWithPipeBeggsAndBrills(double massFlow, double pressure, double inclination) {
    Stream feed = createFeed(massFlow, pressure);
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", feed);
    pipe.setLength(LENGTH);
    pipe.setElevation(LENGTH * Math.sin(Math.toRadians(inclination)));
    pipe.setDiameter(DIAMETER);
    pipe.setPipeWallRoughness(ROUGHNESS);
    pipe.setNumberOfIncrements(40);
    pipe.setRunIsothermal(true);
    pipe.run();
    double reference = pressure - pipe.getOutletStream().getPressure("bara");
    double flowMap = tubingDrop(feed, inclination, TubingPerformance.CorrelationType.BEGGS_BRILL_FLOW_MAP);
    double simplified = tubingDrop(feed, inclination, TubingPerformance.CorrelationType.BEGGS_BRILL);
    assertEquals(reference, flowMap, Math.max(0.5, 0.03 * Math.abs(reference)),
        "reference " + reference + ", flow map " + flowMap + ", simplified " + simplified);
    if (inclination == 90.0 && massFlow > 5.0) {
      assertTrue(simplified - reference > 2.0 * Math.abs(flowMap - reference),
          "reference " + reference + ", flow map " + flowMap + ", simplified " + simplified);
    }
  }
}
