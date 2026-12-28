package neqsim.process.mechanicaldesign.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/** Regression cases for the shared process geometry and separate gas area bases in Colab #892. */
class SeparatorSizingBasisTest {
  private ThreePhaseSeparator solvedSeparator() {
    SystemSrkEos fluid = new SystemSrkEos(288.15, 1.01325);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.04);
    fluid.addComponent("n-heptane", 0.02);
    fluid.addComponent("water", 0.02);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(3.0, "MSm3/day");
    feed.setTemperature(40, "C");
    feed.setPressure(50, "bara");
    ThreePhaseSeparator vessel = new ThreePhaseSeparator("sep", feed);
    vessel.setInternalDiameter(3.0);
    vessel.setSeparatorLength(5.5);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(vessel);
    process.run();
    vessel.initMechanicalDesign();
    return vessel;
  }

  @Test
  void distinguishInstalledGeometryFromResizingAndReportInactiveHll() {
    ThreePhaseSeparator vessel = solvedSeparator();
    SeparatorMechanicalDesign design = vessel.getMechanicalDesign();
    design.calcDesignForSpecifiedGeometry();
    assertEquals(3.0, vessel.getInternalDiameter(), 0.0);
    assertEquals(5.5, vessel.getSeparatorLength(), 0.0);
    assertTrue(vessel.getSizingReport().contains("retained supplied dimensions"));
    design.calcDesign();
    assertTrue(vessel.getInternalDiameter() < 3.0);
    assertEquals(design.getGasLoadFactor(), vessel.getDesignGasLoadFactor(), 1e-12);
    assertEquals(1.0 - design.getFg(), vessel.getDesignLiquidLevelFraction(), 1e-12);
    JsonObject report = JsonParser.parseString(vessel.getSizingReportJson()).getAsJsonObject();
    assertTrue(report.get("lastGeometryCalculation").getAsString().contains("sized and applied"));
    assertFalse(report.get("capacityConstraintsEnabled").getAsBoolean());
    assertEquals(0.0, vessel.getMaxUtilization(), 0.0);
    double normal = vessel.getCapacityConstraints().get("gasLoadFactor").getUtilization();
    assertTrue(normal > 0.9 && normal <= 1.0);
    assertEquals(normal, report.get("kFactorUtilization").getAsDouble(), 1e-10);
    assertFalse(report.get("hllKEnabled").getAsBoolean());
    assertTrue(report.get("hllKExceeded").getAsBoolean());
    assertEquals(vessel.calcKValueAtHLL() / 0.15, report.get("hllKUtilization").getAsDouble(), 1e-10);
  }

  @Test
  void respectExplicitNormalLimitAndReportSeparateOperatingHeight() {
    ThreePhaseSeparator vessel = solvedSeparator();
    vessel.setDesignGasLoadFactor(0.09);
    vessel.getMechanicalDesign().calcDesign();
    assertEquals(0.09, vessel.getDesignGasLoadFactor(), 1e-12);
    assertEquals(0.09, vessel.getMechanicalDesign().getGasLoadFactor(), 1e-12);
    assertTrue(vessel.getCapacityConstraints().get("gasLoadFactor").getUtilization() <= 1.0);
    vessel.setLiquidLevel(0.5);
    JsonObject report = JsonParser.parseString(vessel.getSizingReportJson()).getAsJsonObject();
    assertEquals("operating liquid height", report.get("gasLoadFactorBasis").getAsString());
    assertEquals(Math.PI * Math.pow(vessel.getInternalDiameter(), 2) / 8, report.get("gasArea_m2").getAsDouble(),
        1e-10);
    assertEquals(vessel.getGasLoadFactor() / 0.09, report.get("kFactorUtilization").getAsDouble(), 1e-10);
  }

  @Test
  void sizeAgainstExplicitHighLevelCriterionUsingCircularSegment() {
    ThreePhaseSeparator vessel = solvedSeparator();
    vessel.enableConstraints("gasLoadFactor", "kValue");
    vessel.setKValueLimit(0.12);
    vessel.getMechanicalDesign().calcDesign();
    JsonObject report = JsonParser.parseString(vessel.getSizingReportJson()).getAsJsonObject();
    double radius = vessel.getInternalDiameter() / 2.0;
    double area = radius * radius * (Math.acos(0.4) - 0.4 * Math.sqrt(1.0 - 0.4 * 0.4));
    assertEquals(area, report.get("hllGasArea_m2").getAsDouble(), 1e-10);
    assertTrue(report.get("hllKEnabled").getAsBoolean());
    assertEquals(0.12, vessel.calcKValueAtHLL(), 1e-9);
    assertFalse(report.get("hllKExceeded").getAsBoolean());
    assertTrue(vessel.getMaxUtilization() <= 1.0);
    assertTrue(vessel.getMaxUtilization() > 0.99);
  }
}
