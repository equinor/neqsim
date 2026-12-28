package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.failure.EquipmentFailureMode;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.risk.OperationalRiskSimulator;
import neqsim.thermo.system.SystemSrkEos;

/** Split the oil and gas before the failed equipment so the feed and export rates differ (Colab 872). */
class DegradedFeedBasisTest {
  private static ProcessSystem plant(int trains) {
    SystemSrkEos fluid = new SystemSrkEos(323.15, 40.0);
    fluid.addComponent("methane", 0.55);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.07);
    fluid.addComponent("n-heptane", 0.15);
    fluid.addComponent("nC10", 0.15);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    Separator separator = new Separator("separator", feed);
    Splitter splitter = new Splitter("splitter", separator.getGasOutStream(), trains);
    double[] fractions = new double[trains];
    Arrays.fill(fractions, 1.0 / trains);
    splitter.setSplitFactors(fractions);
    Mixer mixer = new Mixer("mixer");
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(separator);
    process.add(splitter);
    for (int i = 0; i < trains; i++) {
      Compressor compressor = new Compressor("K" + (i + 1), splitter.getSplitStream(i));
      compressor.setOutletPressure(100.0);
      mixer.addStream(compressor.getOutletStream());
      process.add(compressor);
    }
    Cooler cooler = new Cooler("cooler", mixer.getOutletStream());
    cooler.setOutTemperature(303.15);
    process.add(mixer);
    process.add(cooler);
    process.add(new Stream("export", cooler.getOutletStream()));
    process.run();
    return process;
  }

  private static DegradedOperationOptimizer optimizer(ProcessSystem process) {
    return new DegradedOperationOptimizer(process, "feed", "export").setMinimumProductPressure(90, "bara");
  }

  private static ProductionImpactAnalyzer analyzer(ProcessSystem process) {
    return new ProductionImpactAnalyzer(process, "feed", "export").setMinimumProductPressure(90, "bara");
  }

  @Test
  void coolerTripRetainsFullFeedAndSaleableGas() {
    ProcessSystem process = plant(1);
    DegradedOperationOptimizer optimizer = optimizer(process);
    DegradedOperationResult result = optimizer.optimizeWithEquipmentDown("cooler");
    assertTrue(result.isConverged(), result.getNotes());
    assertEquals(21770, result.getBaselineProduction(), 2.0);
    assertEquals(100000, result.getOptimalFlowRate(), 0.01);
    assertEquals(result.getBaselineProduction(), result.getOptimalProduction(), 0.01);
    assertEquals(result.getOptimalProduction(),
        optimizer.optimizeWithMultipleFailures(Arrays.asList("cooler")).getOptimalProduction(), 0.01);
    assertTrue(optimizer.createRecoveryPlan("cooler").getActions().get(0).getDescription().contains("100000"));
    assertEquals(0.0, optimizer.optimizeWithEquipmentDown("K1").getOptimalProduction(), 0.0);
    assertEquals(0.0, analyzer(process).analyzeMultipleFailures(Arrays.asList("K1")).getProductionWithFailure(), 0.0);
  }

  @Test
  void rejectUnknownUnitsEvenInCombinedCases() {
    ProcessSystem process = plant(1);
    DegradedOperationOptimizer optimizer = optimizer(process);
    ProductionImpactAnalyzer analyzer = analyzer(process);
    DegradedOperationResult result = optimizer.optimizeWithEquipmentDown("koolr");
    assertFalse(result.isConverged());
    assertTrue(result.getNotes().contains("Equipment not found: koolr"));
    assertFalse(analyzer.analyzeFailureImpact("koolr").isConverged());
    assertFalse(optimizer.optimizeWithMultipleFailures(Arrays.asList("cooler", "koolr")).isConverged());
    assertFalse(analyzer.analyzeMultipleFailures(Arrays.asList("cooler", "koolr")).isConverged());
  }

  @Test
  void reducedCompressorCapacityLimitsUnitFlowAndLeavesOriginalFeedUntouched() {
    ProcessSystem process = plant(1);
    DegradedOperationOptimizer optimizer = optimizer(process);
    ProductionImpactAnalyzer analyzer = analyzer(process);
    for (double percent : new double[] {50, 10, 37}) {
      EquipmentFailureMode reduced = EquipmentFailureMode.degraded(percent);
      DegradedOperationResult result = optimizer.optimizeWithEquipmentDown("K1", reduced);
      ProductionImpactResult impact = analyzer.analyzeFailureImpact("K1", reduced);
      assertTrue(result.isConverged(), result.getNotes());
      assertTrue(impact.isConverged(), impact.getAnalysisNotes());
      assertEquals(100000 * percent / 100, result.getOptimalFlowRate(), 0.01);
      double expected = result.getBaselineProduction() * percent / 100;
      assertEquals(expected, result.getOptimalProduction(), 0.01);
      assertEquals(expected, impact.getProductionWithFailure(), 0.01);
      assertEquals(expected, impact.getOptimizedProductionWithFailure(), 0.01);
    }
    assertEquals(100000, ((Stream) process.getUnit("feed")).getFlowRate("kg/hr"), 0.01);
  }

  @Test
  void reducingAnUnrelatedFeedCannotSatisfyTheInletLimit() {
    ProcessSystem process = plant(1);
    SystemSrkEos methane = new SystemSrkEos(323.15, 40.0);
    methane.addComponent("methane", 1.0);
    Stream other = new Stream("other", methane);
    other.setFlowRate(1000.0, "kg/hr");
    process.add(other);
    process.run();
    EquipmentFailureMode reduced = EquipmentFailureMode.degraded(50.0);
    DegradedOperationOptimizer optimizer = new DegradedOperationOptimizer(process, "other", "export");
    ProductionImpactAnalyzer analyzer = new ProductionImpactAnalyzer(process, "other", "export");
    assertFalse(optimizer.optimizeWithEquipmentDown("K1", reduced).isConverged());
    ProductionImpactResult impact = analyzer.analyzeFailureImpact("K1", reduced);
    assertFalse(impact.isConverged());
    assertTrue(impact.getAnalysisNotes().contains("capacity exceeded"), impact.getAnalysisNotes());
  }

  @Test
  void unresolvedIsolationIsFlaggedInRiskSimulation() {
    ProcessSystem process = plant(2);
    DegradedOperationResult result = optimizer(process).optimizeWithEquipmentDown("K1");
    assertFalse(result.isConverged());
    assertTrue(result.getNotes().contains("isolation"));
    ProductionImpactResult impact = analyzer(process).analyzeFailureImpact("K1");
    assertFalse(impact.isConverged());
    assertTrue(impact.getAnalysisNotes().contains("unresolved"));
    OperationalRiskSimulator simulator = new OperationalRiskSimulator(process);
    simulator.setFeedStreamName("feed");
    simulator.setProductStreamName("export");
    simulator.setMinimumProductPressure(90.0, "bara");
    simulator.setRandomSeed(1);
    simulator.addEquipmentReliability("K1", 12.0, 72.0);
    simulator.addEquipmentReliability("K2", 12.0, 72.0);
    assertTrue(simulator.runSimulation(100, 365.0).getUnresolvedEquipment().containsAll(Arrays.asList("K1", "K2")));
  }
}
