package neqsim.process.util.heatintegration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.heatexchanger.heatintegration.PinchAnalysis;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for PinchAnalyzer.
 */
public class PinchAnalyzerTest {

  /** Colab #955: the four-stream problem and its independently calculated feasible heat cascade. */
  @Test
  public void testFourStreamProblemTable() {
    PinchAnalyzer analyzer = new PinchAnalyzer(new ProcessSystem());
    analyzer.setMinApproachTemperature(10);
    analyzer.addColdStream("cold 1", 293.15, 408.15, 230000);
    analyzer.addHotStream("hot 2", 443.15, 333.15, 330000);
    analyzer.addColdStream("cold 3", 353.15, 413.15, 240000);
    analyzer.addHotStream("hot 4", 423.15, 303.15, 180000);
    analyzer.analyze();
    assertEquals(20000, analyzer.getMinHotUtilityDuty(), 1e-6);
    assertEquals(60000, analyzer.getMinColdUtilityDuty(), 1e-6);
    assertEquals(40000, analyzer.getMinColdUtilityDuty() - analyzer.getMinHotUtilityDuty(), 1e-6);
    assertEquals(358.15, analyzer.getPinchTemperature(), 1e-9);
    assertEquals(85, analyzer.getPinchTemperatureC(), 1e-9);
    List<double[]> grand = analyzer.getGrandCompositeCurve();
    double[] expected = {20000, 80000, 82500, 0, 75000, 60000};
    assertEquals(expected.length, grand.size());
    for (int i = 0; i < expected.length; i++) {
      assertEquals(expected[i], grand.get(i)[0], 1e-6);
    }
    assertEquals(510000, analyzer.getHotCompositeCurve().get(analyzer.getHotCompositeCurve().size() - 1)[0], 1e-6);
    assertEquals(470000, analyzer.getColdCompositeCurve().get(analyzer.getColdCompositeCurve().size() - 1)[0], 1e-6);
  }

  /** Random sensible-heat sets verify the independent stream balance and the public unit conversion. */
  @Test
  public void testRandomBalancesAndCanonicalTargets() {
    Random random = new Random(955);
    for (int sample = 0; sample < 50; sample++) {
      double approach = 5 + 20 * random.nextDouble();
      PinchAnalyzer analyzer = new PinchAnalyzer(new ProcessSystem());
      analyzer.setMinApproachTemperature(approach);
      PinchAnalysis canonical = new PinchAnalysis(approach);
      double hotDuty = 0;
      double coldDuty = 0;
      for (int i = 0; i < 5; i++) {
        double low = 10 + 80 * random.nextDouble();
        double delta = 10 + 180 * random.nextDouble();
        double cp = 0.1 + 6 * random.nextDouble();
        double duty = delta * cp * 1000;
        if (i % 2 == 0) {
          analyzer.addHotStream("hot" + i, low + delta + 273.15, low + 273.15, duty);
          canonical.addHotStream("hot" + i, low + delta, low, cp);
          hotDuty += duty;
        } else {
          analyzer.addColdStream("cold" + i, low + 273.15, low + delta + 273.15, duty);
          canonical.addColdStream("cold" + i, low, low + delta, cp);
          coldDuty += duty;
        }
      }
      analyzer.analyze();
      canonical.run();
      assertEquals(hotDuty - coldDuty, analyzer.getMinColdUtilityDuty() - analyzer.getMinHotUtilityDuty(), 1e-6);
      assertEquals(1000 * canonical.getMinimumHeatingUtility(), analyzer.getMinHotUtilityDuty(), 1e-6);
      assertEquals(1000 * canonical.getMinimumCoolingUtility(), analyzer.getMinColdUtilityDuty(), 1e-6);
      assertEquals(canonical.getPinchTemperatureHot() - approach / 2, analyzer.getPinchTemperature(), 1e-9);
      List<double[]> grand = analyzer.getGrandCompositeCurve();
      assertEquals(analyzer.getMinHotUtilityDuty(), grand.get(0)[0], 1e-6);
      assertEquals(analyzer.getMinColdUtilityDuty(), grand.get(grand.size() - 1)[0], 1e-6);
      for (double[] point : grand) {
        assertTrue(point[0] >= 0);
      }
    }
  }

  /** A one-sided process still requires the entire stream duty from a utility, but has no process pinch. */
  @Test
  public void testSingleSidedTargets() {
    PinchAnalyzer hotOnly = new PinchAnalyzer(new ProcessSystem());
    hotOnly.addHotStream("hot", 400, 300, 50000);
    assertEquals(0, hotOnly.getMinHotUtilityDuty(), 1e-8);
    assertEquals(50000, hotOnly.getMinColdUtilityDuty(), 1e-8);
    assertTrue(Double.isNaN(hotOnly.getPinchTemperature()));
    PinchAnalyzer coldOnly = new PinchAnalyzer(new ProcessSystem());
    coldOnly.addColdStream("cold", 300, 400, 50000);
    assertEquals(50000, coldOnly.getMinHotUtilityDuty(), 1e-8);
    assertEquals(0, coldOnly.getMinColdUtilityDuty(), 1e-8);
    assertTrue(Double.isNaN(coldOnly.getPinchTemperature()));
  }

  /** Do not create a plausible sensible-heat utility target for unresolved latent duty. */
  @Test
  public void testNonzeroIsothermalDutyRejected() {
    PinchAnalyzer analyzer = new PinchAnalyzer(new ProcessSystem());
    analyzer.addHotStream("isothermal", 350, 350, 50000);
    analyzer.addColdStream("cold", 300, 400, 30000);
    assertThrows(IllegalArgumentException.class, analyzer::analyze);
  }

  @Test
  public void testManualStreamsAnalysis() {
    ProcessSystem process = new ProcessSystem();
    PinchAnalyzer analyzer = new PinchAnalyzer(process);

    // Add hot streams (need cooling)
    analyzer.addHotStream("Hot1", 473.15, 323.15, 150000.0); // 200C -> 50C, 150 kW
    analyzer.addHotStream("Hot2", 423.15, 303.15, 120000.0); // 150C -> 30C, 120 kW

    // Add cold streams (need heating)
    analyzer.addColdStream("Cold1", 293.15, 393.15, 100000.0); // 20C -> 120C, 100 kW
    analyzer.addColdStream("Cold2", 313.15, 443.15, 130000.0); // 40C -> 170C, 130 kW

    analyzer.setMinApproachTemperature(10.0);
    analyzer.analyze();

    // Should have calculated pinch point
    assertFalse(Double.isNaN(analyzer.getPinchTemperature()));

    // Min utility duties should be non-negative
    assertTrue(analyzer.getMinHotUtilityDuty() >= 0.0);
    assertTrue(analyzer.getMinColdUtilityDuty() >= 0.0);

    // Should suggest matches
    assertFalse(analyzer.getMatches().isEmpty());

    // Energy recovery should be between 0 and 1
    double recovery = analyzer.getEnergyRecoveryFraction();
    assertTrue(recovery >= 0.0 && recovery <= 1.0);
  }

  @Test
  public void testCompositeCurves() {
    ProcessSystem process = new ProcessSystem();
    PinchAnalyzer analyzer = new PinchAnalyzer(process);

    analyzer.addHotStream("Hot1", 400.0, 300.0, 50000.0);
    analyzer.addColdStream("Cold1", 280.0, 380.0, 50000.0);

    analyzer.analyze();

    assertFalse(analyzer.getHotCompositeCurve().isEmpty());
    assertFalse(analyzer.getColdCompositeCurve().isEmpty());
    assertFalse(analyzer.getGrandCompositeCurve().isEmpty());
  }

  @Test
  public void testAutoExtractFromProcess() {
    SystemInterface gas = new SystemSrkEos(273.15 + 80.0, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(10000.0, "kg/hr");

    Cooler cooler = new Cooler("cooler", feed);
    cooler.setOutletTemperature(273.15 + 30.0);

    SystemInterface cold = new SystemSrkEos(273.15 + 20.0, 50.0);
    cold.addComponent("methane", 0.9);
    cold.addComponent("ethane", 0.1);
    cold.setMixingRule("classic");

    Stream coldFeed = new Stream("cold feed", cold);
    coldFeed.setFlowRate(8000.0, "kg/hr");

    Heater heater = new Heater("heater", coldFeed);
    heater.setOutletTemperature(273.15 + 60.0);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(cooler);
    process.add(coldFeed);
    process.add(heater);
    process.run();

    PinchAnalyzer analyzer = new PinchAnalyzer(process);
    analyzer.setMinApproachTemperature(5.0);
    analyzer.analyze();

    // Should have found both hot and cold streams
    assertEquals(1, analyzer.getHotStreams().size());
    assertEquals(1, analyzer.getColdStreams().size());

    assertTrue(analyzer.getTotalRecoverableEnergy() >= 0.0);
  }

  @Test
  public void testJsonOutput() {
    ProcessSystem process = new ProcessSystem();
    PinchAnalyzer analyzer = new PinchAnalyzer(process);

    analyzer.addHotStream("Hot1", 400.0, 300.0, 50000.0);
    analyzer.addColdStream("Cold1", 280.0, 380.0, 40000.0);
    analyzer.analyze();

    String json = analyzer.toJson();
    assertNotNull(json);
    assertTrue(json.contains("Pinch Analysis"));
    assertTrue(json.contains("hotStreams"));
    assertTrue(json.contains("coldStreams"));
    assertTrue(json.contains("heatExchangerMatches"));
  }

  @Test
  public void testEmptyProcess() {
    ProcessSystem process = new ProcessSystem();
    PinchAnalyzer analyzer = new PinchAnalyzer(process);
    analyzer.analyze();

    assertTrue(Double.isNaN(analyzer.getPinchTemperature()));
    assertEquals(0.0, analyzer.getMinHotUtilityDuty(), 1e-6);
    assertTrue(analyzer.getMatches().isEmpty());
  }
}
