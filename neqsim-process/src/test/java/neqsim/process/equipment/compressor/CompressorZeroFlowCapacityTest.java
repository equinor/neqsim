package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.monitor.CompressorResponse;
import neqsim.process.util.optimizer.ProcessConstraintEvaluator;
import neqsim.thermo.system.SystemSrkEos;

/** Regression for an unsized compressor and a completed zero-flow bypass. */
class CompressorZeroFlowCapacityTest {
  @Test
  void unsizedStandbyDoesNotBecomeBottleneckAndHasNoFlowingState() {
    ProcessSystem process = new ProcessSystem();
    Compressor compressor = build(process, 0.0);
    process.run();
    process.getAutomation().enableCapacityConstraints(true);
    assertFalse(compressor.isActive());
    assertEquals(0.0, compressor.getPower("kW"), 0.0);
    assertEquals(0.0, compressor.getMaxUtilization(), 0.0);
    assertFalse(compressor.isHardLimitExceeded());
    JsonObject unit = compressorSnapshot(process);
    assertFalse(unit.get("capacityAssessmentAvailable").getAsBoolean());
    assertEquals(0.0, unit.get("maxUtilizationPercent").getAsDouble(), 0.0);
    assertFalse(process.getAutomation().getBottleneckRankingJson(10).contains("K-101"));
    CompressorResponse report = new CompressorResponse(compressor);
    assertFalse(JsonParser.parseString(new com.google.gson.Gson().toJson(report)).getAsJsonObject()
        .get("compressionStateAvailable").getAsBoolean());
    assertEquals(0.0, report.suctionVolumeFlow, 0.0);
    assertEquals(0.0, report.dischargeVolumeFlow, 0.0);
    assertEquals(32.8358817, report.suctionMassDensity, 1.0e-5);
    assertEquals(0.0, compressor.getInletStream().getFlowRate("kg/hr"), 0.0);
    assertNull(report.dischargeMassDensity);
    assertNull(report.dischargeTemperature);
  }

  @Test
  void disabledChartConstraintsAreNotEvaluatedAndRatedPowerStillRanks() {
    ProcessSystem process = new ProcessSystem();
    Compressor compressor = build(process, 50000.0);
    process.run();
    process.getAutomation().enableCapacityConstraints(true);
    assertEquals(2006.625, compressor.getPower("kW"), 0.1);
    ProcessConstraintEvaluator evaluator = new ProcessConstraintEvaluator(process);
    assertFalse(evaluator.evaluate().getNormalizedUtilizations().containsKey("K-101/surgeMargin"));
    assertFalse(compressorSnapshot(process).get("capacityAssessmentAvailable").getAsBoolean());
    assertFalse(process.getAutomation().getBottleneckRankingJson(10).contains("K-101"));
    compressor.getMechanicalDesign().setMaxDesignPower(1000.0);
    evaluator.clearCache();
    assertTrue(compressorSnapshot(process).get("capacityAssessmentAvailable").getAsBoolean());
    assertTrue(compressor.getMaxUtilization() > 1.0);
    assertTrue(process.getAutomation().getBottleneckRankingJson(10).contains("K-101"));
    assertTrue(evaluator.evaluate().getNormalizedUtilizations().containsKey("K-101/power"));
  }

  private static Compressor build(ProcessSystem process, double flow) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 40.0);
    fluid.addComponent("methane", 0.88);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.05);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(flow, "kg/hr");
    Compressor compressor = new Compressor("K-101", feed);
    compressor.setOutletPressure(90.0, "bara");
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    process.add(feed);
    process.add(compressor);
    return compressor;
  }

  private static JsonObject compressorSnapshot(ProcessSystem process) {
    return JsonParser.parseString(process.getUtilizationSnapshotJson()).getAsJsonObject().getAsJsonArray("units").get(1)
        .getAsJsonObject();
  }
}
