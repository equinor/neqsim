package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

/**
 * Tests for CoolingWaterSystem.
 */
public class CoolingWaterSystemTest {

  /** Rejects positive duty at and below supply temperature before publishing any circulation result. */
  @Test
  void rejectsImpossibleCoolingDuty() {
    for (double outlet : new double[] {-50.0, 5.0, 20.0, 25.0}) {
      CoolingWaterSystem system = new CoolingWaterSystem();
      system.addCoolingRequirement("After-Cooler 1", 5000.0, outlet, 10.0);
      IllegalArgumentException error = assertThrows(IllegalArgumentException.class, system::calculate);
      assertTrue(error.getMessage().contains("After-Cooler 1"));
      assertTrue(error.getMessage().contains("outlet " + outlet + " C"));
      assertTrue(error.getMessage().contains("supply of 25.0 C"));
      assertThrows(IllegalArgumentException.class, system::getPumpPower);
      assertThrows(IllegalArgumentException.class, system::toJson);
    }
  }

  /** Reports a shortfall, preserves hydraulics, and recomputes feasibility after a water temperature change. */
  @Test
  void warnsOnApproachShortfallAndPreservesHydraulics() {
    CoolingWaterSystem system = new CoolingWaterSystem();
    system.addCoolingRequirement("After-Cooler 1", 5000.0, 30.0, 10.0);
    assertEquals(119.6283, system.getTotalCWMassFlowRate(), 0.0001);
    assertEquals(47.9887, system.getPumpPower(), 0.0001);
    JsonArray warnings = warnings(system);
    assertEquals(1, warnings.size());
    String warning = warnings.get(0).getAsString();
    assertTrue(warning.contains("After-Cooler 1"));
    assertTrue(warning.contains("30.0 C"));
    assertTrue(warning.contains("35.0 C"));
    system.setCoolingWaterSupplyTemperature(20.0);
    assertEquals(0, warnings(system).size(), "Exactly meeting a positive approach is acceptable");
    system.setCoolingWaterSupplyTemperature(30.0);
    assertThrows(IllegalArgumentException.class, system::getTotalCWMassFlowRate);
  }

  /** A zero duty requires no driving force, and an ordinary compliant requirement sizes silently. */
  @Test
  void sizesCompliantDutyWithoutWarnings() {
    CoolingWaterSystem system = new CoolingWaterSystem();
    system.addCoolingRequirement("After-Cooler 1", 5000.0, 40.0, 10.0);
    system.addCoolingRequirement("Disabled", 0.0, -50.0, 10.0);
    assertEquals(5000.0, system.getTotalDuty(), 0.0);
    assertEquals(119.6283, system.getTotalCWMassFlowRate(), 0.0001);
    assertEquals(0, warnings(system).size());
  }

  /**
   * Reads the public report's warnings array.
   *
   * @param system system under test
   * @return report warnings
   */
  private static JsonArray warnings(CoolingWaterSystem system) {
    JsonArray warnings = JsonParser.parseString(system.toJson()).getAsJsonObject().getAsJsonArray("warnings");
    assertNotNull(warnings, "The report must explicitly expose approach warnings");
    return warnings;
  }

  /** Invalid temperatures and approach values cannot bypass the feasibility check. */
  @Test
  void rejectsInvalidColdEndSpecifications() {
    double[][] invalid = {{Double.NaN, 10.0}, {Double.POSITIVE_INFINITY, 10.0}, {40.0, Double.NaN}, {40.0, -1.0}};
    for (double[] pair : invalid) {
      CoolingWaterSystem system = new CoolingWaterSystem();
      system.addCoolingRequirement("Invalid", 5000.0, pair[0], pair[1]);
      assertThrows(IllegalArgumentException.class, system::calculate);
    }
  }

  /** Checks seawater heat demand, actual supply volume, pump power and absence of a tower. */
  @Test
  void referenceSeawaterSizingAndInputInvalidation() {
    CoolingWaterSystem system = new CoolingWaterSystem();
    system.addCoolingRequirement("E-100", 8000.0, 40.0, 10.0);
    system.setCoolingWaterSupplyTemperature(15.0);
    system.setCoolingWaterReturnTemperature(25.0);
    system.setCoolingWaterPressure(3.0);
    system.setCoolingWaterSalinity(35.0);
    system.setTowerFanPowerFraction(0.0);
    system.calculate();
    // 8 MW / (approximately 4.0 kJ/(kg K) * 10 K) is about 200 kg/s.
    assertEquals(200.0, system.getTotalCWMassFlowRate(), 2.0);
    assertEquals(1025.0, system.getTotalCWMassFlowRate() / (system.getTotalCWFlowRate() / 3600.0), 2.0);
    assertEquals(system.getTotalCWFlowRate() / 3600.0 * 3e5 / 0.75 / 1000.0, system.getPumpPower(), 1e-10);
    assertEquals(0.0, system.getTowerFanPower(), 0.0);
    assertEquals(system.getPumpPower(), system.getTotalElectricalPower(), 1e-10);
    double seawaterMassFlow = system.getTotalCWMassFlowRate();
    system.setCoolingWaterSalinity(0.0);
    assertTrue(system.getTotalCWMassFlowRate() < seawaterMassFlow / 1.04);
    system.setCoolingWaterReturnTemperature(15.0);
    assertThrows(IllegalArgumentException.class, system::calculate);
  }

  @Test
  public void testBasicSizing() {
    CoolingWaterSystem cws = new CoolingWaterSystem();
    cws.addCoolingRequirement("After-Cooler", 5000.0, 40.0, 10.0);
    cws.addCoolingRequirement("Condenser", 3000.0, 55.0, 15.0);
    cws.setCoolingWaterSupplyTemperature(25.0);
    cws.setCoolingWaterReturnTemperature(35.0);
    cws.setPumpEfficiency(0.75);
    cws.setSystemPressureDrop(3.0);

    cws.calculate();

    // Total duty should be 8000 kW
    assertEquals(8000.0, cws.getTotalDuty(), 0.1);

    // CW flow rate: Q = 8000 kW / (4.186 kJ/(kg*K) * 10 K) = 191.1 kg/s = 688 m3/hr
    double expectedFlow = (8000.0 / (4.186 * 10.0)) / 1000.0 * 3600.0;
    assertEquals(expectedFlow, cws.getTotalCWFlowRate(), expectedFlow * 0.01);

    // Pump power > 0
    double pumpPower = cws.getPumpPower();
    assertTrue(pumpPower > 0);

    // Total power > pump power (includes tower fan)
    assertTrue(cws.getTotalElectricalPower() > pumpPower);
  }

  @Test
  public void testOperatingCost() {
    CoolingWaterSystem cws = new CoolingWaterSystem();
    cws.addCoolingRequirement("Cooler 1", 1000.0, 45.0, 10.0);
    cws.setCoolingWaterSupplyTemperature(20.0);
    cws.setCoolingWaterReturnTemperature(30.0);
    cws.setElectricityCost(0.10);
    cws.setAnnualOperatingHours(8000.0);

    cws.calculate();

    double annualCost = cws.getAnnualOperatingCost();
    assertTrue(annualCost > 0, "Annual operating cost should be positive");

    // Cost = totalPower * hours * electricityCost
    double expectedCost = cws.getTotalElectricalPower() * 8000.0 * 0.10;
    assertEquals(expectedCost, annualCost, expectedCost * 0.01);
  }

  @Test
  public void testSingleCooler() {
    CoolingWaterSystem cws = new CoolingWaterSystem();
    cws.addCoolingRequirement("Single", 500.0, 35.0, 5.0);
    cws.setCoolingWaterSupplyTemperature(25.0);
    cws.setCoolingWaterReturnTemperature(35.0);

    cws.calculate();

    assertEquals(500.0, cws.getTotalDuty(), 0.1);
    assertTrue(cws.getTotalCWFlowRate() > 0);
    assertTrue(cws.getPumpPower() > 0);
    assertTrue(cws.getTowerFanPower() > 0);
  }

  @Test
  public void testJsonOutput() {
    CoolingWaterSystem cws = new CoolingWaterSystem();
    cws.addCoolingRequirement("AC-1", 2000.0, 40.0, 10.0);
    cws.addCoolingRequirement("AC-2", 1500.0, 50.0, 15.0);
    cws.calculate();

    String json = cws.toJson();
    assertNotNull(json);
    assertTrue(json.contains("Cooling Water System"));
    assertTrue(json.contains("coolingRequirements"));
    assertTrue(json.contains("totalCWFlowRate"));
    assertTrue(json.contains("pumpPower_kW"));
    assertTrue(json.contains("annualOperatingCost"));
  }

  @Test
  public void testEmptySystem() {
    CoolingWaterSystem cws = new CoolingWaterSystem();
    cws.calculate();

    assertEquals(0.0, cws.getTotalDuty(), 1e-6);
    assertEquals(0.0, cws.getTotalCWFlowRate(), 1e-6);
    assertEquals(0.0, cws.getAnnualOperatingCost(), 1e-6);
  }
}
