package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.entrainment.DropletSizeDistribution;
import neqsim.process.equipment.separator.entrainment.SeparatorGeometryCalculator;
import neqsim.process.equipment.separator.entrainment.SeparatorPerformanceCalculator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that the detailed entrainment model uses the actual gas, oil and water flows of the state that was just
 * flashed. Expected values are calculated by hand from the flashed feed.
 *
 * @author NeqSim
 * @version 1.0
 */
class SeparatorEntrainmentFlowTest {
  /** Vessel internal diameter [m]. */
  private static final double DIAMETER = 2.0;

  /** Vessel length [m]. */
  private static final double LENGTH = 8.0;

  /** Inlet pipe diameter [m]. */
  private static final double PIPE_DIAMETER = 0.3;

  /** Cross-section of the vessel [m2]. */
  private static final double VESSEL_AREA = Math.PI * DIAMETER * DIAMETER / 4.0;

  /**
   * Creates a flashed methane, n-decane and water stream at 40 bara and 40 °C.
   *
   * @param gas methane flow [kg/hr]
   * @param oil n-decane flow [kg/hr]
   * @param water water flow [kg/hr], 0 for no water
   * @return stream that has been run
   */
  private static Stream feed(double gas, double oil, double water) {
    SystemInterface fluid = new SystemSrkEos(313.15, 40.0);
    fluid.addComponent("methane", gas / 3.6 / 16.043);
    fluid.addComponent("nC10", oil / 3.6 / 142.28);
    if (water > 0.0) {
      fluid.addComponent("water", water / 3.6 / 18.015);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(water > 0.0);
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(gas + oil + water, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Sets size, half-full level and droplet sizes.
   *
   * @param separator separator to set up
   * @param enhanced true for the enhanced chain, false for the standard path
   */
  private static void configure(Separator separator, boolean enhanced) {
    separator.setInternalDiameter(DIAMETER);
    separator.setSeparatorLength(LENGTH);
    if (enhanced) {
      separator.setEnhancedEntrainmentCalculation(true);
    } else {
      separator.setDetailedEntrainmentCalculation(true);
    }
    separator.setInletPipeDiameter(PIPE_DIAMETER);
    separator.setLiquidLevel(0.5);
    SeparatorPerformanceCalculator calculator = separator.getPerformanceCalculator();
    calculator.setGasLiquidDSD(DropletSizeDistribution.rosinRammler(100e-6, 2.6));
    calculator.setWaterInOilDSD(DropletSizeDistribution.rosinRammler(250e-6, 2.6));
    calculator.setOilInWaterDSD(DropletSizeDistribution.rosinRammler(200e-6, 2.6));
  }

  /**
   * Creates a horizontal three-phase separator.
   *
   * @param feed feed stream
   * @param enhanced true for the enhanced chain
   * @return separator that has not been run
   */
  private static ThreePhaseSeparator threePhaseSeparator(StreamInterface feed, boolean enhanced) {
    ThreePhaseSeparator separator = new ThreePhaseSeparator("V-100", feed);
    configure(separator, enhanced);
    return separator;
  }

  /**
   * Reads the actual volume flow of a phase in the flashed feed.
   *
   * @param feed feed stream
   * @param phase phase name
   * @return volume flow [m3/s]
   */
  private static double flow(StreamInterface feed, String phase) {
    return feed.getFluid().hasPhaseType(phase) ? feed.getFluid().getPhase(phase).getFlowRate("m3/sec") : 0.0;
  }

  /**
   * Calculates the Souders-Brown K-factor by hand.
   *
   * @param feed feed stream
   * @param gasArea area for the gas [m2]
   * @return K-factor [m/s]
   */
  private static double handKFactor(StreamInterface feed, double gasArea) {
    feed.getFluid().initPhysicalProperties();
    double gasDensity = feed.getFluid().getPhase("gas").getDensity("kg/m3");
    double oilDensity = feed.getFluid().getPhase("oil").getDensity("kg/m3");
    return flow(feed, "gas") / gasArea * Math.sqrt(gasDensity / (oilDensity - gasDensity));
  }

  /**
   * Checks K-factor and inlet nozzle velocity against hand values.
   *
   * @param separator separator that has been run
   * @param feed feed stream
   */
  private static void assertVelocities(Separator separator, StreamInterface feed) {
    double pipeArea = Math.PI * PIPE_DIAMETER * PIPE_DIAMETER / 4.0;
    double nozzleVelocity = (flow(feed, "gas") + flow(feed, "oil") + flow(feed, "aqueous")) / pipeArea;
    SeparatorPerformanceCalculator calculator = separator.getPerformanceCalculator();
    double kFactor = handKFactor(feed, VESSEL_AREA / 2.0);
    assertEquals(kFactor, calculator.getKFactor(), 0.01 * kFactor);
    assertEquals(nozzleVelocity, calculator.getInletDeviceModel().getNozzleVelocity(), 0.01 * nozzleVelocity);
    assertFalse(calculator.isLiquidFlowEstimated());
  }

  /** The first run already uses the flows of the feed, and four times the liquid gives a fourth of the time. */
  @Test
  void firstRunUsesActualFlows() {
    Stream lowLiquid = feed(40e3, 50e3, 20e3);
    ThreePhaseSeparator low = threePhaseSeparator(lowLiquid, true);
    low.run();
    assertVelocities(low, lowLiquid);

    Stream highLiquid = feed(40e3, 200e3, 80e3);
    ThreePhaseSeparator high = threePhaseSeparator(highLiquid, true);
    high.run();
    assertVelocities(high, highLiquid);

    double lowTime = low.getPerformanceCalculator().getLiquidResidenceTime();
    double highTime = high.getPerformanceCalculator().getLiquidResidenceTime();
    assertEquals(4.0, lowTime / highTime, 0.05);
    assertTrue(low.getPerformanceCalculator().getApiComplianceResult().liquidSectionCompliant);
    assertFalse(high.getPerformanceCalculator().getApiComplianceResult().liquidSectionCompliant);
    assertTrue(high.getPerformanceCalculator().getOilInGasFraction() > 0.01);
  }

  /** The oil residence time is the oil volume above the water, over 55 % of the length, divided by the oil flow. */
  @Test
  void residenceTimeOfOilFollowsHandCalculation() {
    Stream feed = feed(40e3, 50e3, 20e3);
    ThreePhaseSeparator separator = threePhaseSeparator(feed, true);
    separator.run();
    double oilFlow = flow(feed, "oil");
    double waterShare = flow(feed, "aqueous") / (oilFlow + flow(feed, "aqueous"));
    double halfAngle = Math.acos(1.0 - waterShare); // water layer of height waterShare * 1 m in a radius of 1 m
    double waterArea = halfAngle - Math.sin(halfAngle) * Math.cos(halfAngle);
    double expected = (VESSEL_AREA / 2.0 - waterArea) * 0.55 * LENGTH / oilFlow;
    assertEquals(expected, separator.getPerformanceCalculator().getLiquidResidenceTime(), 0.02 * expected);
  }

  /** A changed feed gives the same result as a new separator with that feed. */
  @Test
  void changedFeedGivesSameResultAsNewSeparator() {
    for (boolean enhanced : new boolean[] {true, false}) {
      Stream feed = feed(40e3, 50e3, 20e3);
      ThreePhaseSeparator reused = threePhaseSeparator(feed, enhanced);
      reused.run();
      feed.setThermoSystem(feed(80e3, 50e3, 20e3).getThermoSystem());
      feed.run();
      reused.run();
      ThreePhaseSeparator fresh = threePhaseSeparator(feed(80e3, 50e3, 20e3), enhanced);
      fresh.run();

      SeparatorPerformanceCalculator actual = reused.getPerformanceCalculator();
      SeparatorPerformanceCalculator expected = fresh.getPerformanceCalculator();
      assertEquals(expected.getKFactor(), actual.getKFactor(), 1e-6);
      assertEquals(expected.getOilInGasFraction(), actual.getOilInGasFraction(), 1e-6);
      assertEquals(expected.getOilInWaterFraction(), actual.getOilInWaterFraction(), 1e-6);
      assertEquals(fresh.getGasOutStream().getFlowRate("kg/hr"), reused.getGasOutStream().getFlowRate("kg/hr"), 0.1);
    }
  }

  /** A separate evaluation after the run repeats the run, although the carry-over has been moved by then. */
  @Test
  void evaluationAfterRunRepeatsTheRun() {
    ThreePhaseSeparator separator = threePhaseSeparator(feed(80e3, 50e3, 20e3), true);
    separator.run();
    SeparatorPerformanceCalculator calculator = separator.getPerformanceCalculator();
    double kFactor = calculator.getKFactor();
    double oilInGas = calculator.getOilInGasFraction();
    double residenceTime = calculator.getLiquidResidenceTime();
    separator.computeSeparationPerformance();
    assertEquals(kFactor, calculator.getKFactor(), 1e-12);
    assertEquals(oilInGas, calculator.getOilInGasFraction(), 1e-12);
    assertEquals(residenceTime, calculator.getLiquidResidenceTime(), 1e-9);
  }

  /** The standard path also has a K-factor, and the time of all liquid in the vessel. */
  @Test
  void standardPathReportsKFactorAndResidenceTime() {
    Stream feed = feed(40e3, 50e3, 0.0);
    Separator separator = new Separator("V-101", feed);
    configure(separator, false);
    separator.run();
    SeparatorPerformanceCalculator calculator = separator.getPerformanceCalculator();
    double kFactor = handKFactor(feed, VESSEL_AREA / 2.0);
    double residenceTime = VESSEL_AREA / 2.0 * LENGTH / flow(feed, "oil");
    assertEquals(kFactor, calculator.getKFactor(), 0.01 * kFactor);
    assertEquals(residenceTime, calculator.getLiquidResidenceTime(), 0.01 * residenceTime);
  }

  /** In a vertical vessel the level is a fraction of the length, and the gas uses the full cross-section. */
  @Test
  void verticalVesselUsesLevelAsFractionOfLength() {
    for (boolean enhanced : new boolean[] {true, false}) {
      Stream feed = feed(40e3, 50e3, 0.0);
      Separator separator = new Separator("V-102", feed);
      separator.setOrientation("vertical");
      configure(separator, enhanced);
      separator.setLiquidLevel(0.25);
      separator.run();
      SeparatorPerformanceCalculator calculator = separator.getPerformanceCalculator();
      double kFactor = handKFactor(feed, VESSEL_AREA);
      double residenceTime = VESSEL_AREA * 0.25 * LENGTH / flow(feed, "oil");
      assertEquals(kFactor, calculator.getKFactor(), 0.01 * kFactor);
      assertEquals(residenceTime, calculator.getLiquidResidenceTime(), 0.01 * residenceTime);
    }
  }

  /** Oil and water without gas: no gas velocity, but the liquid residence time is still right. */
  @Test
  void feedWithoutGasGivesFiniteResults() {
    SystemInterface fluid = new SystemSrkEos(313.15, 40.0);
    fluid.addComponent("nC10", 100.0);
    fluid.addComponent("water", 300.0);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("liquid feed", fluid);
    feed.run();
    ThreePhaseSeparator separator = threePhaseSeparator(feed, true);
    separator.run();
    SeparatorPerformanceCalculator calculator = separator.getPerformanceCalculator();
    assertEquals(0.0, calculator.getKFactor(), 0.0);
    assertTrue(calculator.getOilInWaterFraction() >= 0.0 && calculator.getOilInWaterFraction() <= 1.0);
    assertEquals(
        feed.getFlowRate("kg/hr"), separator.getGasOutStream().getFlowRate("kg/hr")
            + separator.getOilOutStream().getFlowRate("kg/hr") + separator.getWaterOutStream().getFlowRate("kg/hr"),
        1.0);
  }

  /** In a dynamic run the liquid flow is the feed flow, not the amount of liquid in the vessel. */
  @Test
  void dynamicRunUsesFeedLiquidFlow() {
    Stream feed = feed(40e3, 50e3, 0.0);
    Separator separator = new Separator("V-103", feed);
    configure(separator, true);
    separator.run();
    separator.setCalculateSteadyState(false);
    separator.runTransient(1.0, UUID.randomUUID());

    SeparatorPerformanceCalculator calculator = separator.getPerformanceCalculator();
    double level = separator.getLiquidLevel();
    double liquidVolume = SeparatorGeometryCalculator.calcSegmentArea(DIAMETER, level * DIAMETER) * LENGTH;
    double expected = liquidVolume / flow(feed, "oil");
    assertFalse(calculator.isLiquidFlowEstimated());
    assertEquals(expected, calculator.getLiquidResidenceTime(), 0.02 * expected);
  }

  /**
   * Runs the calculator alone, with the same densities, viscosities and gas velocity every time.
   *
   * @param calculator calculator to run
   */
  private static void calculateAlone(SeparatorPerformanceCalculator calculator) {
    calculator.calculate(30.0, 700.0, 0.0, 1.2e-5, 5e-4, 0.0, 0.3, DIAMETER, LENGTH, "horizontal", 0.5);
  }

  /** Used alone without flows, the calculator still works but says that the liquid flow is estimated. */
  @Test
  void missingFlowsAreReportedAsEstimate() {
    SeparatorPerformanceCalculator calculator = new SeparatorPerformanceCalculator();
    calculator.setUseEnhancedCalculation(true);
    calculateAlone(calculator);
    assertTrue(calculator.isLiquidFlowEstimated());
    assertTrue(calculator.toJson().contains("ESTIMATED_FROM_GAS_VELOCITY"));
    assertTrue(calculator.getApiComplianceResult().liquidComment.contains("estimated"));

    calculator.setActualVolumeFlows(0.3 * VESSEL_AREA / 2.0, 0.02, 0.0);
    calculateAlone(calculator);
    assertFalse(calculator.isLiquidFlowEstimated());
    assertTrue(calculator.toJson().contains("ACTUAL"));
    assertFalse(calculator.getApiComplianceResult().liquidComment.contains("estimated"));
    assertEquals(VESSEL_AREA / 2.0 * LENGTH / 0.02, calculator.getLiquidResidenceTime(), 1.0);

    calculator.clearActualVolumeFlows();
    calculateAlone(calculator);
    assertTrue(calculator.isLiquidFlowEstimated());
  }

  /** Liquid that stands still stays very long; it must not fall back to an estimated flow. */
  @Test
  void zeroLiquidFlowGivesVeryLongResidenceTime() {
    for (boolean enhanced : new boolean[] {true, false}) {
      SeparatorPerformanceCalculator calculator = new SeparatorPerformanceCalculator();
      calculator.setUseEnhancedCalculation(enhanced);
      calculator.setGasLiquidDSD(DropletSizeDistribution.rosinRammler(100e-6, 2.6));
      calculator.setActualVolumeFlows(0.4, 0.0, 0.0);
      calculateAlone(calculator);
      assertTrue(Double.isFinite(calculator.getLiquidResidenceTime()));
      assertTrue(calculator.getLiquidResidenceTime() > 1e6);
    }
  }

  /** Impossible flows are refused with a message that names the phase. */
  @Test
  void invalidFlowsAreRefused() {
    SeparatorPerformanceCalculator calculator = new SeparatorPerformanceCalculator();
    for (double wrong : new double[] {-1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertTrue(assertThrows(IllegalArgumentException.class, () -> calculator.setActualVolumeFlows(wrong, 0.1, 0.1))
          .getMessage().contains("gas"));
      assertTrue(assertThrows(IllegalArgumentException.class, () -> calculator.setActualVolumeFlows(0.1, wrong, 0.1))
          .getMessage().contains("oil"));
      assertTrue(assertThrows(IllegalArgumentException.class, () -> calculator.setActualVolumeFlows(0.1, 0.1, wrong))
          .getMessage().contains("water"));
    }
    assertTrue(calculator.isLiquidFlowEstimated());
  }
}
