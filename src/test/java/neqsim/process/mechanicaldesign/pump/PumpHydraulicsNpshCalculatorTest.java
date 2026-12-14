package neqsim.process.mechanicaldesign.pump;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonParser;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/**
 * Unit tests for {@link PumpHydraulicsNpshCalculator}.
 */
public class PumpHydraulicsNpshCalculatorTest {
  /**
   * A flooded suction with low vapour pressure should have ample NPSH margin and no cavitation.
   */
  @Test
  void testHealthySuction() {
    PumpHydraulicsNpshCalculator calc = new PumpHydraulicsNpshCalculator();
    calc.setDutyPoint(100.0, 80.0, 850.0, 0.72);
    calc.setSuctionConditions(5.0, 1.0, 3.0, 0.5, 3.0, 1.0);
    calc.calcHydraulics();

    assertTrue(calc.getNpshAvailable() > 0.0, "NPSHa should be positive");
    assertTrue(calc.getNpshMargin() > 1.0, "Margin should exceed the threshold");
    assertTrue(!calc.isCavitationRisk(), "No cavitation risk expected");
    assertNotNull(calc.toJson());
  }

  /**
   * A suction near the vapour pressure should flag cavitation risk.
   */
  @Test
  void testCavitationRisk() {
    PumpHydraulicsNpshCalculator calc = new PumpHydraulicsNpshCalculator();
    calc.setDutyPoint(100.0, 80.0, 850.0, 0.72);
    calc.setSuctionConditions(1.05, 1.0, 0.5, 1.0, 3.0, 1.0);
    calc.calcHydraulics();

    assertTrue(calc.getNpshMargin() < 1.0, "Margin should be below the threshold");
    assertTrue(calc.isCavitationRisk(), "Cavitation risk should be flagged");
  }

  /**
   * Brake power should exceed hydraulic power and scale with head.
   */
  @Test
  void testPowerCalculation() {
    PumpHydraulicsNpshCalculator calc = new PumpHydraulicsNpshCalculator();
    calc.setDutyPoint(120.0, 100.0, 900.0, 0.70);
    calc.setSuctionConditions(4.0, 1.0, 2.0, 0.5, 3.0, 1.0);
    calc.calcHydraulics();

    assertTrue(calc.getHydraulicPower() > 0.0, "Hydraulic power should be positive");
    assertTrue(calc.getBrakePower() > calc.getHydraulicPower(), "Brake power should exceed hydraulic power");
  }

  /**
   * The {@code fromPump} bridge should populate density, flow, head and suction pressure from a run pump.
   */
  @Test
  void testFromProcessPump() {
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(298.15, 3.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    neqsim.process.equipment.stream.Stream feed = new neqsim.process.equipment.stream.Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.setTemperature(25.0, "C");
    feed.setPressure(3.0, "bara");
    neqsim.process.equipment.pump.Pump pump = new neqsim.process.equipment.pump.Pump("pump", feed);
    pump.setOutletPressure(15.0, "bara");
    neqsim.process.processmodel.ProcessSystem process = new neqsim.process.processmodel.ProcessSystem();
    process.add(feed);
    process.add(pump);
    process.run();
    feed.getFluid().initProperties();

    PumpHydraulicsNpshCalculator calc = new PumpHydraulicsNpshCalculator();
    calc.fromPump(pump);
    calc.calcHydraulics();

    assertTrue(calc.getHydraulicPower() > 0.0, "Hydraulic power should be positive for a pressure-raising pump");
    assertTrue(calc.getBrakePower() > 0.0, "Brake power should be positive for a pressure-raising pump");
    assertNotNull(calc.toJson());
  }

  private static Pump condensatePump() {
    SystemInterface fluid = new SystemPrEos(313.15, 3.0);
    fluid.addComponent("propane", 0.01);
    fluid.addComponent("n-butane", 0.03);
    fluid.addComponent("n-pentane", 0.06);
    fluid.addComponent("n-hexane", 0.15);
    fluid.addComponent("n-heptane", 0.30);
    fluid.addComponent("n-octane", 0.25);
    fluid.addComponent("n-nonane", 0.20);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("Condensate", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    Pump pump = new Pump("Export", feed);
    pump.setOutletPressure(30.2, "bara");
    pump.setIsentropicEfficiency(0.75);
    pump.run();
    return pump;
  }

  @Test
  void fixedEfficiencyDutyEstimatesSpeedUnlessSpecified() {
    Pump pump = condensatePump();
    PumpMechanicalDesign design = pump.getMechanicalDesign();
    design.calcDesign();
    assertEquals(2950.0, design.getRatedSpeed(), 1e-9);
    assertEquals(1000.0, pump.getSpeed(), 1e-9);
    double estimatedDiameter = design.getImpellerDiameter();
    pump.setSpeed(1000.0);
    design.calcDesign();
    assertEquals(1000.0, design.getRatedSpeed(), 1e-9);
    assertTrue(design.getImpellerDiameter() > 2.5 * estimatedDiameter);
    pump.setSpeed(3000.0);
    design.calcDesign();
    assertEquals(3000.0, design.getRatedSpeed(), 1e-9);
  }

  @Test
  void driverInKilowattsMatchesCapacityInWatts() {
    Pump pump = condensatePump();
    PumpMechanicalDesign design = pump.getMechanicalDesign();
    design.calcDesign();
    double driver = design.getDriverPower();
    assertEquals(200.0, driver, 0.01);
    assertEquals(driver * 1000.0, pump.getCapacityMax(), 1e-6);
    assertTrue(pump.getSizingReport().contains(String.format("Max Design Power: %.2f kW", driver)));
    assertEquals(driver, JsonParser.parseString(pump.getSizingReportJson()).getAsJsonObject()
        .getAsJsonObject("designLimits").get("maxDesignPower_kW").getAsDouble(), 1e-6);
    pump.autoSize(1.2);
    assertEquals(pump.getPower() * 1.2 * 1.2, pump.getCapacityMax(), 1e-6);
  }

  @Test
  void flangePressureAndExplicitSuctionData() {
    Pump pump = condensatePump();
    PumpHydraulicsNpshCalculator calc = new PumpHydraulicsNpshCalculator();
    calc.fromPump(pump);
    calc.calcHydraulics();
    assertEquals(0.3941, JsonParser.parseString(calc.toJson()).getAsJsonObject().get("vaporPressure").getAsDouble(),
        0.001);
    assertEquals(39.84, calc.getNpshAvailable(), 0.1);
    assertEquals(pump.getNPSHAvailable(), calc.getNpshAvailable(), 1e-6);
    assertEquals(3.0, pump.getInletStream().getPressure("bara"), 1e-9);
    calc.setSuctionConditions(3.0, 0.8, 4.0, 1.0, 3.0, 1.0);
    calc.fromPump(pump);
    calc.calcHydraulics();
    double density = pump.getInletStream().getFluid().getDensity("kg/m3");
    assertEquals(2.2e5 / (density * 9.80665) + 3.0, calc.getNpshAvailable(), 1e-6);
  }
}
