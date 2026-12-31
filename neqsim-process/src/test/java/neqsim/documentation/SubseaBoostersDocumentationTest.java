package neqsim.documentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.subsea.SubseaBooster;
import neqsim.process.mechanicaldesign.subsea.SubseaBoosterMechanicalDesign;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Runs the examples in docs/process/equipment/subsea_boosters.md and the booster example in
 * docs/process/SURF_SUBSEA_EQUIPMENT.md.
 *
 * @author ESOL
 * @version 1.0
 */
class SubseaBoostersDocumentationTest {
  /**
   * Creates the well fluid of example 1.
   *
   * @return well fluid
   */
  private static SystemSrkEos wellFluid() {
    SystemSrkEos fluid = new SystemSrkEos(333.15, 80.0);
    fluid.addComponent("methane", 60.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("n-heptane", 25.0);
    fluid.addComponent("water", 2.0);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Creates the manifold outlet stream of example 1.
   *
   * @return stream at 60 C and 80 bara
   */
  private static Stream manifoldStream() {
    Stream manifoldStream = new Stream("Manifold Outlet", wellFluid());
    manifoldStream.setFlowRate(80000.0, "kg/hr");
    manifoldStream.setTemperature(60.0, "C");
    manifoldStream.setPressure(80.0, "bara");
    manifoldStream.run();
    return manifoldStream;
  }

  /** Example 1 and the section about operating point and power. */
  @Test
  void multiphasePumpAndOperatingPoint() {
    Stream manifoldStream = manifoldStream();
    SubseaBooster booster = new SubseaBooster("Subsea Booster", manifoldStream);
    booster.setBoosterType(SubseaBooster.BoosterType.MULTIPHASE_PUMP);
    booster.setPumpType(SubseaBooster.PumpType.HELICO_AXIAL);
    booster.setWaterDepth(500.0);
    booster.setOutletPressure(150.0);
    booster.setEfficiency(0.72);
    booster.run();
    assertEquals(150.0, booster.getOutletStream().getPressure("bara"), 1.0e-6);
    assertEquals(70.0, booster.getDifferentialPressure(), 1.0e-6);
    assertTrue(booster.getOutletStream().getTemperature("C") > 60.0);
    assertTrue(booster.getPower("MW") > 0.1);

    booster.setOutletPressure(179.0, "barg");
    assertEquals(180.0, booster.getOutletPressure(), 0.02);
    booster.setPressureRatio(2.0);
    assertEquals(160.0, booster.getOutletPressure(), 1.0e-6);
    booster.setDifferentialPressure(80.0);
    assertEquals(160.0, booster.getOutletPressure(), 1.0e-6);
  }

  /** Example 2: a booster between two pipelines. */
  @Test
  void tiebackWithBoosting() {
    Stream wellStream = new Stream("Remote Well", wellFluid());
    wellStream.setFlowRate(30000.0, "kg/hr");
    wellStream.setPressure(120.0, "bara");
    wellStream.run();
    AdiabaticPipe pipe1 = new AdiabaticPipe("Flowline 1", wellStream);
    pipe1.setLength(25000.0);
    pipe1.setDiameter(0.254);
    pipe1.run();
    SubseaBooster midLineBooster = new SubseaBooster("Mid-Line Booster", pipe1.getOutletStream());
    midLineBooster.setBoosterType(SubseaBooster.BoosterType.MULTIPHASE_PUMP);
    midLineBooster.setOutletPressure(150.0);
    midLineBooster.run();
    AdiabaticPipe pipe2 = new AdiabaticPipe("Flowline 2", midLineBooster.getOutletStream());
    pipe2.setLength(35000.0);
    pipe2.setDiameter(0.254);
    pipe2.run();
    double arrivalPressure = pipe2.getOutletStream().getPressure("bara");
    assertTrue(arrivalPressure > 0.0 && arrivalPressure < 150.0, "arrival pressure " + arrivalPressure);
  }

  /** Example 3: a wet gas compressor with a pressure ratio. */
  @Test
  void wetGasCompressor() {
    SystemSrkEos gasFluid = new SystemSrkEos(323.15, 60.0);
    gasFluid.addComponent("methane", 88.0);
    gasFluid.addComponent("ethane", 5.0);
    gasFluid.addComponent("propane", 2.0);
    gasFluid.addComponent("n-pentane", 1.0);
    gasFluid.addComponent("water", 4.0);
    gasFluid.setMixingRule("classic");
    Stream gasStream = new Stream("Gas Well", gasFluid);
    gasStream.setFlowRate(100000.0, "kg/hr");
    gasStream.run();
    SubseaBooster compressor = SubseaBooster.createWetGasCompressor("Subsea Compressor", gasStream, 2.0);
    compressor.setWaterDepth(800.0);
    compressor.setEfficiency(0.80);
    compressor.run();
    assertEquals(120.0, compressor.getOutletStream().getPressure("bara"), 1.0e-6);
    assertTrue(compressor.getOutletStream().getTemperature("C") > 80.0);
    assertTrue(compressor.getPower("MW") > 1.0);
  }

  /** Example 4: motor size, wall thickness, weight and cost. */
  @Test
  void mechanicalDesign() {
    SubseaBooster exportBooster = SubseaBooster.createMultiphasePump("Export Booster", manifoldStream(), 150.0);
    exportBooster.setWaterDepth(600.0);
    exportBooster.setNumberOfStages(8);
    exportBooster.run();
    SubseaBoosterMechanicalDesign design = exportBooster.getMechanicalDesign();
    design.calcDesign();
    design.calculateCostEstimate();
    assertTrue(design.getRequiredMotorPower() >= 1.2 * exportBooster.getPower("MW"));
    assertTrue(design.getHousingWallThickness() > 0.0);
    assertTrue(exportBooster.getModuleDryWeight() > 0.0);
    assertTrue(design.getTotalCostUSD() > 1.0e6);
    assertTrue(design.toJson().contains("requiredMotorPowerMW"));
  }

  /** The booster example in SURF_SUBSEA_EQUIPMENT.md. */
  @Test
  void surfGuideBooster() {
    SubseaBooster mpPump = new SubseaBooster("MP Pump", manifoldStream());
    mpPump.setBoosterType(SubseaBooster.BoosterType.MULTIPHASE_PUMP);
    mpPump.setPumpType(SubseaBooster.PumpType.HELICO_AXIAL);
    mpPump.setDriveType(SubseaBooster.DriveType.PERMANENT_MAGNET);
    mpPump.setNumberOfStages(6);
    mpPump.setDesignInletPressure(50.0);
    mpPump.setDifferentialPressure(30.0);
    mpPump.setDesignFlowRate(500.0);
    mpPump.setEfficiency(0.65);
    mpPump.setWaterDepth(400.0);
    mpPump.setDesignLifeYears(25);
    mpPump.setMtbfHours(40000);
    mpPump.setRetrievable(true);
    mpPump.run();
    assertEquals(110.0, mpPump.getOutletStream().getPressure("bara"), 1.0e-6);
  }
}
