package neqsim.process.measurementdevice.vfm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.vfm.SoftSensor.PropertyType;
import neqsim.process.measurementdevice.vfm.VirtualFlowMeter.WellTestData;
import neqsim.thermo.system.SystemSrkEos;

/** Colab 815. Standard volumes at 15 degrees Celsius and 1.01325 bara. */
class VirtualMeasurementBasisTest {
  private Stream stream(double pressure, double... z) {
    SystemSrkEos fluid = new SystemSrkEos(343.15, pressure);
    String[] names = {"methane", "ethane", "propane", "n-heptane", "nC10", "water"};
    for (int i = 0; i < z.length; i++) {
      fluid.addComponent(names[i], z[i]);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("well", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    return feed;
  }

  private VirtualFlowMeter meter() {
    VirtualFlowMeter meter = new VirtualFlowMeter("meter", stream(80.0, 0.6, 0.06, 0.04, 0.10, 0.10, 0.10));
    meter.setUpstreamPressure(80.0);
    meter.setTemperature(343.15);
    return meter;
  }

  @Test
  void pressureDropAndPhaseVolumes() {
    VirtualFlowMeter meter = meter();
    meter.setDownstreamPressure(80);
    assertEquals(0.0, meter.calculateFlowRates().getOilFlowRate());
    meter.setDownstreamPressure(79);
    VFMResult small = meter.calculateFlowRates();
    assertEquals(968, small.getOilFlowRate(), 2.0);
    assertEquals(535, small.getGasOilRatio(), 2.0);
    assertEquals(4.9, small.getWaterCut(), 0.1);
    meter.setDownstreamPressure(40);
    assertEquals(Math.sqrt(40.0) * small.getOilFlowRate(), meter.calculateFlowRates().getOilFlowRate(), 0.01);
    meter.setDownstreamPressure(81);
    assertEquals(VFMResult.Quality.INVALID, meter.calculateFlowRates().getQuality());
    meter.setDownstreamPressure(40);
    for (double opening : new double[] {-1.0, 101.0, Double.NaN}) {
      meter.setChokeOpening(opening);
      assertEquals(VFMResult.Quality.INVALID, meter.calculateFlowRates().getQuality());
    }
  }

  @Test
  void firstAndRepeatedWellTestUseTheirOwnOpening() {
    VirtualFlowMeter meter = meter();
    meter.setDownstreamPressure(72);
    WellTestData test = new WellTestData(Instant.now(), 1500, 800000, 77, 80, 343.15, 100);
    for (int i = 0; i < 3; i++) {
      meter.setChokeOpening(50);
      meter.calibrate(List.of(test));
      assertNotNull(meter.getLastCalibrationTime());
      assertEquals(750, meter.calculateFlowRates().getOilFlowRate(), 0.01);
      meter.setChokeOpening(100);
      assertEquals(1500, meter.calculateFlowRates().getOilFlowRate(), 0.01);
    }
  }

  @Test
  void measuredDownstreamPressureOverridesLegacyAssumption() {
    VirtualFlowMeter meter = meter();
    meter.setDownstreamPressure(60.0);
    WellTestData measured = new WellTestData(Instant.now(), 1200, 600000, 50, 80, 343.15, 75, 60);
    meter.calibrate(List.of(measured));
    meter.setChokeOpening(75);
    assertEquals(1200, meter.calculateFlowRates().getOilFlowRate(), 0.01);
    assertEquals(1200, meter.calculateFlowRates(80, 20, 343.15).getOilFlowRate(), 0.01);
    assertEquals(VFMResult.Quality.INVALID, meter.calculateFlowRates(80, -1, 343.15).getQuality());
    assertEquals(VFMResult.Quality.INVALID, meter.getLastResult().getQuality());
  }

  @Test
  void waterCutMatchesTheStandardFlashAndMissingOilIsUndefined() {
    Stream well = stream(80, 0.6, 0.06, 0.04, 0.10, 0.10, 0.10);
    assertEquals(4.9, read(well, PropertyType.WATER_CUT, 80), 0.1);
    assertTrue(Double.isNaN(read(stream(50, 0.8, 0.1, 0.1), PropertyType.OIL_FVF, 50)));
  }

  private double read(Stream feed, PropertyType property, double pressure) {
    return new SoftSensor("test", feed, property).estimate(Map.of("pressure", pressure, "temperature", 343.15));
  }

  @Test
  void fixedCompositionAndSolutionQuantitiesHaveDifferentBases() {
    Stream feed = stream(60, 0.35, 0.06, 0.05, 0.20, 0.34);
    double[] rs = {57, 38, 18};
    double[] bo = {1.24, 1.18, 1.12};
    for (int i = 0; i < 3; i++) {
      double pressure = 60.0 - 20.0 * i;
      assertEquals(112.8, read(feed, PropertyType.BUBBLE_POINT, pressure), 0.1);
      assertEquals(0.07, read(feed, PropertyType.DEW_POINT, pressure), 0.01);
      assertEquals(115, read(feed, PropertyType.GOR, pressure), 1.0);
      assertEquals(rs[i], read(feed, PropertyType.SOLUTION_GOR, pressure), 1.0);
      assertEquals(bo[i], read(feed, PropertyType.OIL_FVF, pressure), 0.01);
    }
    assertEquals(60, feed.getPressure("bara"), 1.0e-8);
    assertEquals(343.15, feed.getTemperature("K"), 1.0e-8);
  }

  @Test
  void gasHeatingValueIncludesHeavierComponents() {
    assertEquals(46.3, read(stream(50, 0.8, 0.1, 0.1), PropertyType.HEATING_VALUE, 50), 0.1);
  }
}
