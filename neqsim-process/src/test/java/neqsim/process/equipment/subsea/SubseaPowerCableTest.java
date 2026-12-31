package neqsim.process.equipment.subsea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import neqsim.process.mechanicaldesign.subsea.UmbilicalElectricalCalculator;
import org.junit.jupiter.api.Test;

/**
 * Tests for SubseaPowerCable class.
 */
public class SubseaPowerCableTest extends neqsim.NeqSimTest {

  @Test
  public void testACCableBasicCalculation() {
    SubseaPowerCable cable = new SubseaPowerCable("Export Cable");
    cable.setCableType(SubseaPowerCable.CableType.XLPE_AC);
    cable.setVoltage(66.0);
    cable.setLength(50.0);
    cable.setPowerRating(200.0);
    cable.setConductorArea(1000.0);
    cable.setSeawaterTemperature(10.0);
    cable.run();

    assertTrue(cable.getTotalPowerLoss() > 0, "Should have power losses");
    assertTrue(cable.getVoltageDrop() > 0, "Should have voltage drop");
    assertTrue(cable.getOperatingCurrent() > 0, "Should have operating current");
    assertTrue(cable.getEfficiency() > 0.9, "Efficiency should be > 90%");
    assertTrue(cable.getReactivePower() > 0, "AC cable should generate reactive power");
  }

  @Test
  public void testHVDCCable() {
    SubseaPowerCable cable = new SubseaPowerCable("HVDC Export");
    cable.setCableType(SubseaPowerCable.CableType.XLPE_HVDC);
    cable.setVoltage(320.0);
    cable.setLength(200.0);
    cable.setPowerRating(1000.0);
    cable.setConductorArea(2000.0);
    cable.run();

    assertTrue(cable.getTotalPowerLoss() > 0, "Should have power losses");
    assertEquals(0.0, cable.getDielectricLoss(), 1e-6, "No dielectric loss for DC");
    assertEquals(0.0, cable.getReactivePower(), 1e-6, "No reactive power for DC");
  }

  @Test
  public void testLossesIncreaseWithLength() {
    SubseaPowerCable cable1 = new SubseaPowerCable("Short Cable");
    cable1.setCableType(SubseaPowerCable.CableType.XLPE_AC);
    cable1.setVoltage(66.0);
    cable1.setLength(10.0);
    cable1.setPowerRating(200.0);
    cable1.setConductorArea(1000.0);
    cable1.run();

    SubseaPowerCable cable2 = new SubseaPowerCable("Long Cable");
    cable2.setCableType(SubseaPowerCable.CableType.XLPE_AC);
    cable2.setVoltage(66.0);
    cable2.setLength(100.0);
    cable2.setPowerRating(200.0);
    cable2.setConductorArea(1000.0);
    cable2.run();

    assertTrue(cable2.getTotalPowerLoss() > cable1.getTotalPowerLoss(), "Longer cable should have higher losses");
  }

  @Test
  public void testCostEstimate() {
    SubseaPowerCable cable = new SubseaPowerCable("Cost Cable");
    cable.setCableType(SubseaPowerCable.CableType.XLPE_AC);
    cable.setVoltage(66.0);
    cable.setLength(50.0);
    cable.setConductorArea(800.0);
    cable.setNumberOfCables(2);
    cable.run();

    assertTrue(cable.getCableCost() > 0, "Cost should be positive");
  }

  @Test
  public void testDesignResults() {
    SubseaPowerCable cable = new SubseaPowerCable("Results Cable");
    cable.setCableType(SubseaPowerCable.CableType.XLPE_AC);
    cable.setVoltage(132.0);
    cable.setLength(80.0);
    cable.setPowerRating(500.0);
    cable.setConductorArea(1200.0);
    cable.run();

    java.util.Map<String, Object> results = cable.getDesignResults();
    assertTrue(results.containsKey("totalPowerLoss_MW"));
    assertTrue(results.containsKey("voltageDrop_pct"));
    assertTrue(results.containsKey("efficiency_pct"));
  }

  @Test
  public void testEquipmentFactory() {
    SubseaPowerCable cable = (SubseaPowerCable) neqsim.process.equipment.EquipmentFactory.createEquipment("cable",
        "subseapowercable");
    assertTrue(cable instanceof SubseaPowerCable);
  }

  /**
   * Creates the 15 MW, 33 kV, 40 km copper cable that the electrical checks share.
   *
   * @param conductorArea conductor cross section of each core in mm2
   * @return three-phase cable that is not yet calculated
   */
  private static SubseaPowerCable createStepOutCable(double conductorArea) {
    SubseaPowerCable cable = new SubseaPowerCable("Step-out cable");
    cable.setVoltage(33.0);
    cable.setLength(40.0);
    cable.setPowerRating(15.0);
    cable.setPowerFactor(0.9);
    cable.setConductorArea(conductorArea);
    return cable;
  }

  /** The voltage drop follows from the complex voltages of one core, worked out by hand with 0.4 mH/km. */
  @Test
  public void testThreePhaseVoltageDropAgainstHandCalculation() {
    double[] areas = {95.0, 150.0, 240.0, 400.0};
    double[] expectedDropPercent = {16.4, 11.6, 8.6, 6.6};
    for (int i = 0; i < areas.length; i++) {
      SubseaPowerCable cable = createStepOutCable(areas[i]);
      cable.run();
      assertEquals(291.6, cable.getOperatingCurrent(), 0.1);
      assertEquals(expectedDropPercent[i], cable.getVoltageDrop(), 0.06, areas[i] + " mm2");
    }
  }

  /** A cable is thick enough only when the real voltage drop is within the limit. */
  @Test
  public void testSelectedConductorKeepsVoltageDropLimit() {
    SubseaPowerCable cable = createStepOutCable(95.0);
    double[] offeredAreas = {95.0, 120.0, 150.0, 185.0, 240.0, 300.0, 400.0};
    assertEquals(240.0, cable.selectConductorArea(offeredAreas, 1.1, 10.0), 0.0);
    assertThrows(IllegalStateException.class, () -> cable.selectConductorArea(offeredAreas, 1.1, 6.0));
  }

  /** The charging power of three cores is omega C V^2 with the voltage between two cores. */
  @Test
  public void testChargingPowerAndInsulationLoss() {
    SubseaPowerCable cable = createStepOutCable(240.0);
    cable.run();
    double expectedChargingPower = 2.0 * Math.PI * 50.0 * 0.2e-6 * 40.0 * 33000.0 * 33000.0 / 1.0e6;
    assertEquals(2.737, expectedChargingPower, 0.001);
    assertEquals(expectedChargingPower, cable.getReactivePower(), 1.0e-9);
    assertEquals(0.001 * expectedChargingPower, cable.getDielectricLoss(), 1.0e-12);
    assertEquals(cable.getResistiveLoss() + cable.getDielectricLoss(), cable.getTotalPowerLoss(), 1.0e-12);

    // Two parallel cables have twice the capacitance
    cable.setNumberOfCables(2);
    cable.run();
    assertEquals(2.0 * expectedChargingPower, cable.getReactivePower(), 1.0e-9);
  }

  /**
   * The long-line model of the umbilical calculator is an independent check. Its reactance and capacitance depend on
   * the cable geometry. The insulation is chosen so that the reactance equals 0.4 mH/km, and the permittivity is almost
   * zero because the free-standing cable model leaves out the charging current.
   */
  @Test
  public void testVoltageDropAgainstUmbilicalLineModel() {
    double conductorArea = 240.0;
    double conductorDiameter = UmbilicalElectricalCalculator.conductorDiameterMm(conductorArea);
    // reactance = omega * mu0 / (2 pi) * ln(spacing / (0.3894 d)), and mu0 / (2 pi) is 2e-7 H/m
    double coreSpacing = 0.3894 * conductorDiameter * Math.exp(0.4e-6 / 2.0e-7);
    double insulationThickness = 0.5 * (coreSpacing - conductorDiameter);
    UmbilicalElectricalCalculator.PowerResult lineModel = UmbilicalElectricalCalculator.threePhase(conductorArea,
        insulationThickness, 1.0e-6, 33000.0, 40000.0, 50.0, 90.0, 15.0, 0.9);

    SubseaPowerCable cable = createStepOutCable(conductorArea);
    cable.run();
    assertEquals(2.0 * Math.PI * 50.0 * 0.4e-3, lineModel.getReactanceOhmPerKm(), 1.0e-6);
    assertEquals(lineModel.getLoadCurrentA(), cable.getOperatingCurrent(), 1.0e-6);
    // This class adds a fixed 2 % to the resistance for the skin effect, the line model uses the IEC 60287 formula
    double coreResistance = coreResistanceAt90C(240.0, 40.0);
    assertEquals(1.0, coreResistance / (40.0 * lineModel.getAcResistanceOhmPerKm()), 0.015);
    assertEquals(1.0, cable.getVoltageDrop() / lineModel.getVoltageDropPercent(), 0.01);
  }

  /** At power factor 1 the drop is close to the resistive part, and the reactance adds only a little. */
  @Test
  public void testVoltageDropAtUnityPowerFactor() {
    SubseaPowerCable cable = createStepOutCable(240.0);
    cable.setPowerFactor(1.0);
    cable.run();
    double coreResistance = coreResistanceAt90C(240.0, 40.0);
    double resistiveDrop = 100.0 * Math.sqrt(3.0) * cable.getOperatingCurrent() * coreResistance / 33000.0;
    assertTrue(cable.getVoltageDrop() > resistiveDrop);
    assertEquals(resistiveDrop, cable.getVoltageDrop(), 0.3);
  }

  /** Direct current keeps its own formula: the drop of one pole in percent of the pole voltage. */
  @Test
  public void testDirectCurrentVoltageDrop() {
    SubseaPowerCable cable = createStepOutCable(240.0);
    cable.setCableType(SubseaPowerCable.CableType.XLPE_HVDC);
    cable.run();
    double poleCurrent = 15.0e6 / (2.0 * 33000.0);
    double poleResistance = 0.01724 * 40000.0 / 240.0 * (1.0 + 0.00393 * 70.0);
    assertEquals(poleCurrent, cable.getOperatingCurrent(), 1.0e-9);
    assertEquals(100.0 * poleCurrent * poleResistance / 33000.0, cable.getVoltageDrop(), 1.0e-9);
    assertEquals(0.0, cable.getReactivePower(), 0.0);
  }

  /**
   * AC resistance of one copper core at 90 C, with the 2 % skin effect that the class uses.
   *
   * @param areaMm2 conductor cross section in mm2
   * @param lengthKm cable length in km
   * @return resistance over the whole length in ohm
   */
  private static double coreResistanceAt90C(double areaMm2, double lengthKm) {
    return 0.01724 * lengthKm * 1000.0 / areaMm2 * (1.0 + 0.00393 * 70.0) * 1.02;
  }

  /**
   * Creates a 50 MW, 132 kV cable with power factor 1.
   *
   * @param lengthKm cable length in km
   * @return AC cable that is not yet calculated
   */
  private static SubseaPowerCable createLongCable(double lengthKm) {
    SubseaPowerCable cable = new SubseaPowerCable("Long cable");
    cable.setVoltage(132.0);
    cable.setPowerRating(50.0);
    cable.setPowerFactor(1.0);
    cable.setLength(lengthKm);
    cable.setConductorArea(400.0);
    return cable;
  }

  /** The conductor grows with the length, because each kilometre adds charging current. */
  @Test
  public void testLongCableNeedsThickerConductorForChargingCurrent() {
    double[] sizes = {95.0, 150.0, 240.0, 300.0, 400.0, 500.0, 630.0, 800.0};
    double[] lengths = {50.0, 120.0, 200.0, 300.0};
    double[] expectedCurrent = {249.0, 361.0, 526.0, 751.0};
    double[] expectedArea = {95.0, 240.0, 400.0, 800.0};
    for (int i = 0; i < lengths.length; i++) {
      SubseaPowerCable cable = createLongCable(lengths[i]);
      cable.run();
      double chargingCurrent = 2.0 * Math.PI * 50.0 * 0.2e-6 * lengths[i] * 132000.0 / Math.sqrt(3.0);
      assertEquals(218.7, cable.getOperatingCurrent(), 0.1);
      assertEquals(chargingCurrent, cable.getChargingCurrent(), 1.0e-6);
      assertEquals(expectedCurrent[i], cable.getMaximumCurrent(), 1.0);
      assertEquals(expectedArea[i], cable.selectConductorArea(sizes, 1.0, 100.0), 0.0, lengths[i] + " km");
    }
  }

  /** The conductor loss is the integral of the squared current, checked by adding up short pieces. */
  @Test
  public void testLossAndHighestCurrentFollowTheCurrentProfile() {
    for (double share : new double[] {0.0, 0.3, 0.5, 1.0}) {
      for (double powerFactor : new double[] {0.8, 1.0}) {
        SubseaPowerCable cable = createLongCable(120.0);
        cable.setPowerFactor(powerFactor);
        cable.setChargingCurrentShareFromSupplyEnd(share);
        cable.run();
        double lagging = cable.getOperatingCurrent() * Math.sqrt(1.0 - powerFactor * powerFactor);
        double inPhase = cable.getOperatingCurrent() * powerFactor;
        int pieces = 2000;
        double sumOfSquares = 0.0;
        double highest = 0.0;
        for (int i = 0; i < pieces; i++) {
          double position = (i + 0.5) / pieces;
          double current = Math.hypot(inPhase, cable.getChargingCurrent() * (share - position) - lagging);
          sumOfSquares += current * current;
          highest = Math.max(highest, current);
        }
        double expectedLoss = 3.0 * coreResistanceAt90C(400.0, 120.0) * sumOfSquares / pieces / 1.0e6;
        assertEquals(expectedLoss, cable.getResistiveLoss(), 1.0e-5 * expectedLoss);
        assertEquals(highest, cable.getMaximumCurrent(), 1.0e-3 * highest);
      }
    }
  }

  /** The exact long-line equations give the same supply current and loss when the supply end delivers all charging. */
  @Test
  public void testCurrentAndLossAgainstLongLineModel() {
    double conductorArea = 400.0;
    double conductorDiameter = UmbilicalElectricalCalculator.conductorDiameterMm(conductorArea);
    double coreSpacing = 0.3894 * conductorDiameter * Math.exp(0.4e-6 / 2.0e-7);
    double insulationThickness = 0.5 * (coreSpacing - conductorDiameter);
    // Capacitance is proportional to permittivity, so one call gives the value that corresponds to 0.2 uF/km
    double permittivity = 0.2 / UmbilicalElectricalCalculator
        .threePhase(conductorArea, insulationThickness, 1.0, 132000.0, 60000.0, 50.0, 90.0, 50.0, 1.0)
        .getCapacitanceUfPerKm();
    UmbilicalElectricalCalculator.PowerResult lineModel = UmbilicalElectricalCalculator.threePhase(conductorArea,
        insulationThickness, permittivity, 132000.0, 60000.0, 50.0, 90.0, 50.0, 1.0);

    SubseaPowerCable cable = createLongCable(60.0);
    cable.setChargingCurrentShareFromSupplyEnd(1.0);
    cable.run();
    assertEquals(1.0, cable.getChargingCurrent() / lineModel.getChargingCurrentA(), 1.0e-3);
    assertEquals(1.0, cable.getMaximumCurrent() / lineModel.getSendingCurrentA(), 0.02);
    assertEquals(1.0, cable.getResistiveLoss() / lineModel.getLossMW(), 0.03);
  }

  /** The message must tell if the current or the voltage drop rules out all conductors. */
  @Test
  public void testMessageNamesTheLimitThatFails() {
    SubseaPowerCable cable = createLongCable(300.0);
    String current = assertThrows(IllegalStateException.class,
        () -> cable.selectConductorArea(new double[] {95.0, 630.0}, 1.0, 100.0)).getMessage();
    assertTrue(current.contains("can carry the current") && current.contains("751 A"), current);
    String voltage = assertThrows(IllegalStateException.class,
        () -> createStepOutCable(95.0).selectConductorArea(new double[] {400.0}, 1.1, 6.0)).getMessage();
    assertTrue(voltage.contains("voltage drop is 6.6 %"), voltage);
  }

  /** The share setting refuses values without a meaning, and direct current has no charging current. */
  @Test
  public void testChargingShareLimitsAndDirectCurrent() {
    SubseaPowerCable cable = createLongCable(120.0);
    for (double share : new double[] {-0.01, 1.01, Double.NaN}) {
      assertThrows(IllegalArgumentException.class, () -> cable.setChargingCurrentShareFromSupplyEnd(share));
    }
    assertEquals(0.5, cable.getChargingCurrentShareFromSupplyEnd(), 0.0);
    cable.run();
    assertTrue(cable.getChargingCurrent() > 0.0);
    cable.setCableType(SubseaPowerCable.CableType.XLPE_HVDC);
    cable.run();
    assertEquals(0.0, cable.getChargingCurrent(), 0.0);
    assertEquals(cable.getOperatingCurrent(), cable.getMaximumCurrent(), 0.0);
    assertEquals(cable.getMaximumCurrent(), cable.getDesignResults().get("maximumCurrent_A"));
  }
}
