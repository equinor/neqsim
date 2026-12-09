package neqsim.process.mechanicaldesign.powergeneration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.costestimation.electrolyzer.ElectrolyzerCostEstimate;
import neqsim.process.equipment.battery.BatteryStorage;
import neqsim.process.equipment.electrolyzer.CO2Electrolyzer;
import neqsim.process.equipment.electrolyzer.Electrolyzer;
import neqsim.process.equipment.electrolyzer.ElectrolyzerTechnology;
import neqsim.process.equipment.energy.ElectricMotor;
import neqsim.process.equipment.powergeneration.FuelCell;
import neqsim.process.equipment.powergeneration.GasTurbine;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineCatalog;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineUnit;
import neqsim.process.equipment.powergeneration.SolarPanel;
import neqsim.process.equipment.powergeneration.WindFarm;
import neqsim.process.equipment.powergeneration.WindTurbine;
import neqsim.process.equipment.subsea.SubseaPowerCable;
import neqsim.process.mechanicaldesign.electrolyzer.ElectrolyzerMechanicalDesign;
import neqsim.process.mechanicaldesign.motor.DriveMotorMechanicalDesign;

/**
 * Checks inverse electrical sizing against the operating models, capacity constraints and SI identities.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ElectricalSupplySizingTest {
  /** Repeated access and serialized equipment copies retain the design basis on the correct owner. */
  @Test
  void liveDesignKeepsIdentityAndCopiedPanelOwnsItsDesign() {
    SolarPanel panel = new SolarPanel("PV", 800.0, 1.0, 0.2);
    ElectricalSupplyMechanicalDesign design = panel.getMechanicalDesign();
    int hash = design.hashCode();
    design.setMaxDesignPower(80.0);
    panel.initMechanicalDesign();
    assertSame(design, panel.getMechanicalDesign());
    assertEquals(hash, design.hashCode());
    assertNotEquals(design, new ElectricalSupplyMechanicalDesign(panel));

    SolarPanel copy = (SolarPanel) panel.copy();
    ElectricalSupplyMechanicalDesign copiedDesign = copy.getMechanicalDesign();
    assertNotSame(design, copiedDesign);
    assertSame(copy, copiedDesign.getProcessEquipment());
    assertEquals(80.0, copiedDesign.getPower(), 0.0);
    copiedDesign.setMaxDesignPower(120.0);
    assertEquals(80.0, design.getPower(), 0.0);

    design.setProcessEquipment(copy);
    assertNotSame(design, panel.getMechanicalDesign());
    assertSame(panel, panel.getMechanicalDesign().getProcessEquipment());
  }

  /** Applied panel geometry reproduces the specified DC power at the design irradiance. */
  @Test
  void solarAreaReproducesOperatingPower() {
    SolarPanel panel = new SolarPanel("PV", 800.0, 1.0, 0.20);
    ElectricalSupplyMechanicalDesign design = panel.getMechanicalDesign();
    design.setMaxDesignPower(80.0);
    design.calcDesign();
    assertEquals(500.0, design.getActiveAreaM2(), 1e-12);
    assertEquals(1.0, panel.getPanelArea(), 0.0);
    design.setDesign();
    panel.run();
    assertEquals(80000.0, panel.getPower(), 1e-8);
    assertSame(design, panel.getMechanicalDesign());
    assertTrue(design.toJson().contains("activeArea_m2"));
    panel.setIrradiance(0.0);
    assertThrows(IllegalArgumentException.class, design::calcDesign);
    assertTrue(Double.isNaN(design.getActiveAreaM2()));
  }

  /** Rotor swept area obeys the inverse cube law; farms round up to whole units at nameplate. */
  @Test
  void windRotorAndFarmCapacity() {
    WindTurbine unit = new WindTurbine("Turbine");
    unit.setAirDensity(1.20);
    unit.setWindSpeed(10.0);
    unit.setPowerCoefficient(0.40);
    ElectricalSupplyMechanicalDesign design = unit.getMechanicalDesign();
    design.setMaxDesignPower(240.0);
    design.setDesign();
    unit.run();
    assertEquals(1000.0, unit.getRotorArea(), 1e-9);
    assertEquals(Math.sqrt(4000.0 / Math.PI), design.getRotorDiameterM(), 1e-9);
    assertEquals(240000.0, unit.getPower(), 1e-8);
    unit.setPowerCoefficient(0.8);
    assertThrows(IllegalArgumentException.class, design::calcDesign);
    WindFarm farm = new WindFarm("Farm");
    farm.setRatedPowerPerTurbine(2e6);
    farm.getMechanicalDesign().setMaxDesignPower(4000.1);
    farm.getMechanicalDesign().setDesign();
    assertEquals(3, farm.getNumberOfTurbines());
    assertEquals(6000.0, farm.getMechanicalDesign().getPower(), 0.0);
  }

  /** A finite SOC window and discharge losses determine the installed battery capacity. */
  @Test
  void batteryHonorsDischargeWindowAndPower() {
    BatteryStorage battery = new BatteryStorage("Battery", 0.0);
    battery.setEfficiencies(0.90, 0.80);
    battery.setPowerLimits(600.0, 500.0);
    ElectricalSupplyMechanicalDesign design = battery.getMechanicalDesign();
    assertThrows(IllegalArgumentException.class, design::calcDesign);
    design.setDischargeService(2.0, 0.5);
    design.setDesign();
    assertEquals(2500.0, battery.getCapacity(), 1e-8);
    battery.setStateOfCharge(battery.getCapacity() * 0.75);
    assertEquals(500.0, battery.discharge(500.0, 2.0), 1e-8);
    assertEquals(0.25, battery.getStateOfChargeFraction(), 1e-8);
    design.setMaxDesignPower(0.60);
    assertThrows(IllegalArgumentException.class, design::setDesign);
    assertEquals(2500.0, battery.getCapacity(), 1e-8);
  }

  /** The electrode area is summed across cells and uses manufacturer's loaded voltage. */
  @Test
  void electrochemicalAreaNeedsAVoltageAndCurrentDensity() {
    FuelCell fuel = new FuelCell("Fuel cell");
    ElectricalSupplyMechanicalDesign design = fuel.getMechanicalDesign();
    design.setMaxDesignPower(320.0);
    assertThrows(IllegalArgumentException.class, design::calcDesign);
    design.setFuelCellVoltage(0.8);
    design.setElectrodeCurrentDensity(4000.0);
    design.calcDesign();
    assertEquals(100.0, design.getActiveAreaM2(), 1e-9);
    CO2Electrolyzer co2 = new CO2Electrolyzer("CO2 electrolyzer");
    co2.setCellVoltage(3.0);
    co2.getMechanicalDesign().setMaxDesignPower(90.0);
    co2.getMechanicalDesign().setElectrodeCurrentDensity(2000.0);
    co2.getMechanicalDesign().calcDesign();
    assertEquals(15.0, co2.getMechanicalDesign().getActiveAreaM2(), 1e-9);
  }

  /** The DC nameplate and mechanical/installed-cost technology share the same stack basis. */
  @Test
  void waterElectrolyzerUsesItsConfiguredNameplate() {
    Electrolyzer water = new Electrolyzer("Electrolyzer");
    water.setTechnology(ElectrolyzerTechnology.ALKALINE);
    water.sizeStack(1.0e6, 0.4, 353.15);
    ElectrolyzerMechanicalDesign design = water.getMechanicalDesign();
    design.calcDesign();
    assertEquals(1000.0, design.getTotalPowerKW(), 1e-8);
    assertEquals(water.getStackActiveArea() / 1e4, design.getTotalMembraneArea(), 1e-9);
    assertEquals("ALKALINE", ((ElectrolyzerCostEstimate) design.getCostEstimate()).getTechnology());
    assertTrue(design.getWeightTotal() > 0.0);
    assertTrue(design.getModuleFootprintM2() > 0.0);
    assertTrue(design.getCostEstimate().getPurchasedEquipmentCost() > 0.0);
  }

  /** A resized stack cannot retain an old cost; SOEC package mass needs a project basis. */
  @Test
  void waterElectrolyzerSeparatesPackageDataAndRefreshesCost() {
    Electrolyzer water = new Electrolyzer("SOEC");
    water.setTechnology(ElectrolyzerTechnology.SOEC);
    water.sizeStack(500000.0, 1.0, 1073.15);
    ElectrolyzerMechanicalDesign design = water.getMechanicalDesign();
    design.calcDesign();
    assertTrue(design.getTotalMembraneArea() > 0);
    assertEquals(0.0, design.getWeightTotal(), 0.0);
    assertTrue(design.toJson().contains("supply project basis"));
    double smallCost = design.getCostEstimate().getPurchasedEquipmentCost();
    design.setPackageBasis(4.0, 1.5, 0.01, 2.4);
    water.sizeStack(1000000.0, 1.0, 1073.15);
    design.calcDesign();
    assertEquals(6000.0, design.getWeightTotal(), 1e-8);
    assertEquals(10.0, design.getModuleFootprintM2(), 1e-8);
    assertTrue(design.getCostEstimate().getPurchasedEquipmentCost() > smallCost);
  }

  /** The drive motor accesses and preserves the established standalone motor sizing and its dimensions. */
  @Test
  void driveMotorCallsExistingDetailedDesign() {
    ElectricMotor motor = new ElectricMotor("Drive motor", 0.95);
    DriveMotorMechanicalDesign design = motor.getMechanicalDesign();
    design.setMaxDesignPower(75.0);
    motor.setOperatingSpeed(1500.0);
    design.calcDesign();
    assertEquals(75.0, design.getMotorDesign().getShaftPowerKW(), 1e-12);
    assertEquals(1500.0, design.getMotorDesign().getRatedSpeedRPM(), 1e-12);
    assertEquals(design.getMotorDesign().getMotorWeightKg(), design.getWeightTotal(), 1e-10);
    assertTrue(design.getModuleLength() > 0.0);
  }

  /** Input nameplate differs from delivered power; transformer sizing uses secondary apparent power. */
  @Test
  void converterAndTransformerSelectNameplateUsingTheirDomains() {
    neqsim.process.equipment.energy.Generator generator = new neqsim.process.equipment.energy.Generator("Generator",
        0.90);
    generator.setIdleLoss(1000.0);
    assertEquals(125000.0, generator.selectInputPowerRatingW(90000, 1.1, 250000, 125000, 100000), 0.0);
    assertThrows(IllegalStateException.class, () -> generator.selectInputPowerRatingW(90000, 1.1, 100000));
    neqsim.process.equipment.energy.Transformer transformer = new neqsim.process.equipment.energy.Transformer("T1");
    transformer.setVoltageRatio(0.1);
    neqsim.process.electricaldesign.components.Transformer design = transformer.sizeForLoad(400000, 0.80, 11000);
    assertEquals(630.0, design.getRatedPowerKVA(), 0.0);
    assertTrue(design.getWeightKg() > 0.0);
    assertTrue(design.getEstimatedCostUSD() > 0.0);
    design.sizeTransformer(15000.0, 11000, 1100);
    assertEquals("OFAF", design.getCoolingType());
    design.sizeTransformer(500.0, 11000, 1100);
    assertEquals("ONAN", design.getCoolingType());
  }

  /** The legacy mechanical method delegates directly to the power-generation package for a rated turbine. */
  @Test
  void turbineNormalMechanicalDesignReturnsTurbineSizing() {
    GasTurbine turbine = new GasTurbine("GT");
    turbine.setRatedPower(12.0, "MW");
    turbine.getMechanicalDesign().calcDesign();
    assertEquals(12000.0, turbine.getMechanicalDesign().getPower(), 1e-8);
    assertEquals(turbine.getTurbineMechanicalDesign().getWeightTotal(), turbine.getMechanicalDesign().getWeightTotal(),
        0.0);
    assertTrue(turbine.getMechanicalDesign().getModuleLength() > 0.0);
    assertTrue(turbine.getMechanicalDesign().toJson().contains("ratedShaftPower_kW"));
    assertTrue(turbine.getMechanicalDesign().validateDesign().isValid());
    turbine.getMechanicalDesign().setDesign();
    assertEquals(12.0e6, turbine.getRatedPower(), 1e-6);
    turbine.getMechanicalDesign().setMaxDesignPower(14500.0);
    turbine.getMechanicalDesign().calcDesign();
    assertEquals(14.5, turbine.getTurbineMechanicalDesign().getRatedPowerMW(), 1e-8);
  }

  /** The site-rated package count follows ambient and pressure-loss derating and excludes standby from duty. */
  @Test
  void vendorTurbineCountsAtSiteConditions() {
    GasTurbineUnit turbine = new GasTurbineUnit("GT");
    assertThrows(IllegalStateException.class, () -> turbine.selectInstalledUnitCount(10.0e6, 288.15, 1));
    turbine.setSpec(GasTurbineCatalog.get("LM2500"));
    double reference = turbine.getAvailablePowerAtAmbient(288.15);
    assertEquals(3, turbine.selectInstalledUnitCount(reference * 1.99, 288.15, 1));
    turbine.setInstallationPressureLosses(12.0, 12.0);
    assertTrue(turbine.getAvailablePowerAtAmbient(308.15) < reference * 0.99);
    assertTrue(turbine.selectInstalledUnitCount(reference * 1.99, 308.15, 1) >= 4);
  }

  /** Checks rejection, smallest qualifying catalogue entry and preservation of live cable state. */
  @Test
  void cableSelectsTheSmallestPassingSectionWithoutChangingItsModel() {
    SubseaPowerCable cable = new SubseaPowerCable("Cable");
    cable.setVoltage(66);
    cable.setLength(5);
    cable.setPowerRating(10);
    cable.setConductorArea(200.0);
    cable.run();
    double originalVoltageDrop = cable.getVoltageDrop();
    assertEquals(95.0, cable.selectConductorArea(new double[] {500.0, 1.0, 95.0}, 1.1, 5.0), 0.0);
    assertEquals(200.0, cable.getConductorArea(), 0.0);
    assertEquals(originalVoltageDrop, cable.getVoltageDrop(), 0.0);
    assertThrows(IllegalStateException.class, () -> cable.selectConductorArea(new double[] {1.0}, 2.0, 0.05));
  }
}
