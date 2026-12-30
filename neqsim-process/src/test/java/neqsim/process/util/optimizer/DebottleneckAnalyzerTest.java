package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for DebottleneckAnalyzer.
 */
public class DebottleneckAnalyzerTest {

  @Test
  public void testAnalyzeProcess() {
    SystemInterface gas = new SystemSrkEos(273.15 + 30.0, 60.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.10);
    gas.addComponent("propane", 0.05);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(50000.0, "kg/hr");

    Separator sep = new Separator("HP Separator", feed);

    Cooler cooler = new Cooler("Gas Cooler", sep.getGasOutStream());
    cooler.setOutletTemperature(273.15 + 25.0);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.add(cooler);
    process.run();

    DebottleneckAnalyzer analyzer = new DebottleneckAnalyzer(process);
    analyzer.setWarningThreshold(0.85);
    analyzer.setCriticalThreshold(0.95);
    analyzer.analyze();

    // Should complete without error
    double util = analyzer.getOverallUtilization();
    assertTrue(util >= 0.0);

    // Should have analyzed some equipment
    List<DebottleneckAnalyzer.EquipmentStatus> ranked = analyzer.getRankedEquipment();
    assertNotNull(ranked);
  }

  @Test
  public void testJsonOutput() {
    SystemInterface gas = new SystemSrkEos(273.15 + 30.0, 60.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(10000.0, "kg/hr");

    Separator sep = new Separator("Sep", feed);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.run();

    DebottleneckAnalyzer analyzer = new DebottleneckAnalyzer(process);
    analyzer.analyze();

    String json = analyzer.toJson();
    assertNotNull(json);
    assertTrue(json.contains("Debottleneck Analysis"));
    assertTrue(json.contains("equipment"));
    assertTrue(json.contains("overallUtilization"));
  }

  @Test
  public void testConstrainedEquipmentFiltering() {
    ProcessSystem process = new ProcessSystem();
    DebottleneckAnalyzer analyzer = new DebottleneckAnalyzer(process);
    analyzer.setWarningThreshold(0.90);
    analyzer.analyze();

    List<DebottleneckAnalyzer.EquipmentStatus> constrained = analyzer.getConstrainedEquipment();
    assertNotNull(constrained);
    assertEquals(0, analyzer.getOverloadedCount());
  }

  /** The design report must keep the minimum distinct from a tighter temporary operating requirement. */
  @Test
  void designReportSeparatesRetentionMinimumAndOperatingLimit() {
    CapacityConstraint retention = new CapacityConstraint("oilRetentionTime", "min",
        CapacityConstraint.ConstraintType.HARD).setMinValue(3.0).setCurrentValue(8.3)
        .setOperatingLimit(4.0, null, "test operating rule");
    JsonObject row = designRow(retention);
    assertEquals(3.0, row.get("designValue").getAsDouble());
    assertTrue(row.get("minimumConstraint").getAsBoolean());
    assertEquals(4.0, row.get("applicableLimit").getAsDouble());
    assertEquals(100.0 * 4.0 / 8.3, row.get("utilization").getAsDouble(), 1e-10);
    assertEquals(Double.MAX_VALUE, retention.getDesignValue());
  }

  /** An ordinary upper design value must retain its original units and utilization direction. */
  @Test
  void designReportPreservesUpperLimit() {
    CapacityConstraint flow = new CapacityConstraint("flow", "kg/hr", CapacityConstraint.ConstraintType.HARD)
        .setDesignValue(1000.0).setCurrentValue(750.0);
    JsonObject row = designRow(flow);
    assertEquals(1000.0, row.get("designValue").getAsDouble());
    assertFalse(row.get("minimumConstraint").getAsBoolean());
    assertEquals(1000.0, row.get("applicableLimit").getAsDouble());
    assertEquals(75.0, row.get("utilization").getAsDouble(), 1e-10);
  }

  /**
   * Report a single measured constraint without a fluid calculation.
   *
   * @param constraint measured capacity constraint
   * @return JSON row from the equipment design report
   */
  private static JsonObject designRow(CapacityConstraint constraint) {
    Separator separator = new Separator("HP separator");
    separator.clearCapacityConstraints();
    separator.addCapacityConstraint(constraint);
    ProcessSystem process = new ProcessSystem();
    process.add(separator);
    return JsonParser.parseString(process.getDesignReportJson()).getAsJsonObject().getAsJsonArray("equipment").get(0)
        .getAsJsonObject().getAsJsonObject("capacityConstraints").getAsJsonArray("constraints").get(0)
        .getAsJsonObject();
  }

  /** For a real retention constraint the ranked equipment and JSON must both report minutes. */
  @Test
  void rankedRetentionTimeUsesMinimum() {
    Separator separator = new Separator("HP separator");
    separator.enableConstraints("oilRetentionTime");
    separator.useConstraints("oilRetentionTime");
    CapacityConstraint retention = separator.getCapacityConstraints().get("oilRetentionTime");
    retention.setValueSupplier(() -> 8.3);
    ProcessSystem process = new ProcessSystem();
    process.add(separator);
    DebottleneckAnalyzer analyzer = new DebottleneckAnalyzer(process);
    analyzer.analyze();
    DebottleneckAnalyzer.EquipmentStatus row = analyzer.getRankedEquipment().get(0);
    assertEquals("oilRetentionTime", row.limitingConstraint);
    assertEquals(3.0, row.designLimit);
    assertEquals(3.0 / 8.3, row.maxUtilization, 1e-12);
    assertEquals(3.0, JsonParser.parseString(analyzer.toJson()).getAsJsonObject().getAsJsonArray("equipment").get(0)
        .getAsJsonObject().get("designLimit").getAsDouble());
  }
}
