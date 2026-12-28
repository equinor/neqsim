package neqsim.process.mechanicaldesign.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import neqsim.process.costestimation.ProcessCostEstimate;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.SystemMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Keep failed impeller screens visible wherever the resulting skid weight is reported.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CompressorSizingWarningTest {
  /** A fixed 3000 rpm fails both diameter and inlet flow limits for this low-volume gas duty. */
  @Test
  void carriesFailedScreenThroughReportsAndClearsItAfterResizing() {
    SystemSrkEos gas = new SystemSrkEos(298.15, 50.0);
    gas.addComponent("nitrogen", 0.01);
    gas.addComponent("CO2", 0.02);
    gas.addComponent("methane", 0.84);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.04);
    gas.addComponent("n-butane", 0.01);
    gas.setMixingRule("classic");
    Stream feed = new Stream("Feed", gas);
    feed.setFlowRate(10000.0, "kg/hr");
    Compressor compressor = new Compressor("Export compressor", feed);
    compressor.setSpeed(3000.0);
    compressor.setOutletPressure(100.0);
    compressor.setIsentropicEfficiency(0.75);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(compressor);
    process.run();
    process.runMechanicalDesignAndCostEstimation();
    SystemMechanicalDesign system = process.getSystemMechanicalDesign();
    ProcessCostEstimate costs = process.getCostEstimate();
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    assertEquals(3000.0, compressor.getSpeed(), 0.0);
    assertFalse(design.isImpellerSizingFeasible());
    assertEquals(design.getWeightTotal(), system.getTotalWeight(), 1e-6);
    double purchased = costs.getTotalPurchasedEquipmentCost();
    assertTrue(purchased > 0.0);
    assertEquals(1, system.getSizingWarnings().size());
    ProcessCostEstimate independent = new ProcessCostEstimate(process);
    independent.calculateAllCosts();
    assertTrue(independent.generateSummaryReport().contains("flow coefficient"));
    String combined = JsonParser.parseString(process.getMechanicalDesignAndCostEstimateJson()).getAsJsonObject()
        .getAsJsonObject("detailedEstimateResult").getAsJsonArray("qualityFlags").toString();
    for (String report : new String[] {system.generateSummaryReport(), system.toJson(), costs.generateSummaryReport(),
        costs.generateEquipmentListReport(), costs.toJson(), combined}) {
      assertTrue(report.contains("Export compressor"));
      assertTrue(report.contains("3000.0 rpm"));
      assertTrue(report.contains("Impeller diameter"));
      assertTrue(report.contains("flow coefficient"));
    }

    // A feasible comparison point for this duty only. The power-based purchase cost should be unchanged.
    compressor.setSpeed(20000.0);
    process.run();
    process.runMechanicalDesignAndCostEstimation();
    assertTrue(compressor.getMechanicalDesign().isImpellerSizingFeasible());
    assertEquals(20000.0, compressor.getSpeed(), 0.0);
    assertEquals(purchased, costs.getTotalPurchasedEquipmentCost(), 1e-5);
    assertTrue(system.getSizingWarnings().isEmpty());
    assertTrue(independent.generateSummaryReport().contains("flow coefficient"));
    independent.calculateAllCosts();
    assertFalse(independent.generateSummaryReport().contains("flow coefficient"));
    assertFalse(system.generateSummaryReport().contains("flow coefficient"));
    assertFalse(system.toJson().contains("flow coefficient"));
    assertFalse(costs.generateSummaryReport().contains("flow coefficient"));
    assertFalse(costs.toJson().contains("flow coefficient"));
  }
}
