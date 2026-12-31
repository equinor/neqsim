package neqsim.process.equipment.electrolyzer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that a water electrolyzer cannot run below the reversible voltage, and that it tells when it needs heat.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ElectrolyzerCellVoltageLimitTest {

  /**
   * Creates the 5 MW PEM stack of 138.9 m2 from the reported case.
   *
   * @param temperatureC water temperature in degC
   * @return stack in power mode, without a voltage of its own
   */
  private Electrolyzer pemStack(double temperatureC) {
    SystemInterface water = new SystemSrkEos(298.15, 1.0);
    water.addComponent("water", 1.0);
    water.setMixingRule("classic");
    Stream inlet = new Stream("water", water);
    inlet.setFlowRate(2000.0, "kg/hr");
    inlet.setTemperature(temperatureC, "C");
    inlet.setPressure(1.0, "bara");
    inlet.run();
    Electrolyzer stack = new Electrolyzer("PEM unit", inlet);
    stack.setTechnology(ElectrolyzerTechnology.PEM);
    stack.setStackActiveArea(1388888.89);
    stack.setRatedPower(5.0e6);
    stack.setAvailablePower(5.0e6);
    return stack;
  }

  /**
   * Possible voltages keep their results.
   *
   * @param voltage cell voltage in V
   * @param specificEnergy expected stack energy in kWh/kg
   * @param needsHeat true below the thermoneutral voltage of 1.481 V
   */
  @ParameterizedTest
  @CsvSource({"1.80,73.6304,false", "1.60,65.4493,false", "1.481,60.5815,false", "1.48,60.5406,true",
      "1.23,50.3141,true"})
  void possibleVoltagesKeepTheirResults(double voltage, double specificEnergy, boolean needsHeat) {
    Electrolyzer stack = pemStack(25.0);
    stack.setCellVoltage(voltage);
    stack.run();
    double hydrogen = stack.getHydrogenOutStream().getFlowRate("kg/hr");
    assertEquals(67.9067, hydrogen, 1e-3);
    assertEquals(7.9363, stack.getOxygenOutStream().getFlowRate("kg/hr") / hydrogen, 1e-3);
    assertEquals(specificEnergy, stack.getStackPower() / 1000.0 / hydrogen, 1e-3);
    assertEquals(0.65 * 1.481 / voltage, stack.getStackEfficiencyHHV(), 1e-9);
    assertEquals(needsHeat, stack.getVoltageFinding().isPresent());
  }

  /**
   * A voltage below the limit at the water temperature is refused in both modes, with the limit in the message.
   *
   * @param temperatureC water temperature in degC
   * @param voltage cell voltage in V
   * @param limit reversible voltage in the message
   */
  @ParameterizedTest
  @CsvSource({"25.0,0.90,1.229", "25.0,0.10,1.229", "25.0,1.22,1.229", "80.0,1.17,1.182", "800.0,0.90,0.978"})
  void voltageBelowTheReversibleVoltageIsRefused(double temperatureC, double voltage, String limit) {
    for (Electrolyzer.OperationMode mode : Electrolyzer.OperationMode.values()) {
      Electrolyzer stack = pemStack(temperatureC);
      stack.setOperationMode(mode);
      stack.setCellVoltage(voltage);
      String message = assertThrows(IllegalArgumentException.class, stack::run).getMessage();
      assertTrue(message.contains("PEM unit") && message.contains("reversible voltage of " + limit + " V"), message);
    }
  }

  /** The limit is lower for warm water, and the default of 1.23 V is also accepted for cold water. */
  @Test
  void limitFollowsTheTemperature() {
    Electrolyzer warm = pemStack(80.0);
    warm.setCellVoltage(1.19);
    assertDoesNotThrow(() -> warm.run());
    Electrolyzer cold = pemStack(5.0);
    cold.setCellVoltage(1.23);
    assertDoesNotThrow(() -> cold.run());
  }

  /**
   * A value that is not a voltage is refused where it is set, and the old value is kept.
   *
   * @param voltage invalid voltage
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.0, -1.8, Double.NaN, Double.POSITIVE_INFINITY})
  void invalidVoltageIsRefusedByTheSetter(double voltage) {
    Electrolyzer stack = pemStack(25.0);
    assertThrows(IllegalArgumentException.class, () -> stack.setCellVoltage(voltage));
    assertEquals(1.8, stack.getCellVoltage(), 0.0);
  }

  /** Steam has its own voltages: a solid-oxide cell at 1.30 V needs no heat at 800 degC, and one at 1.10 V does. */
  @Test
  void steamHasItsOwnThermoneutralVoltage() {
    Electrolyzer stack = pemStack(800.0);
    stack.setTechnology(ElectrolyzerTechnology.SOEC);
    stack.run();
    assertFalse(stack.getVoltageFinding().isPresent());
    stack.setCellVoltage(1.10);
    stack.run();
    String finding = stack.getVoltageFinding().get();
    assertTrue(finding.contains("1.288 V for steam at 800.0 degC"), finding);
  }

  /**
   * The reversible voltage follows the JANAF Gibbs energy of formation, E = -dG/2F.
   *
   * @param temperatureK temperature in K
   * @param gibbsEnergy Gibbs energy of formation of water in kJ/mol
   */
  @ParameterizedTest
  @CsvSource({"298.15,-237.14", "400.0,-223.901", "600.0,-214.007", "800.0,-203.496", "1000.0,-192.590",
      "1100.0,-187.033"})
  void reversibleVoltageFollowsTheGibbsEnergy(double temperatureK, double gibbsEnergy) {
    double expected = -gibbsEnergy * 1000.0 / (2.0 * 96485.3329);
    assertEquals(expected, ElectrolyzerIVCharacteristic.reversibleVoltage(temperatureK), 0.003);
  }

  /** The curve of a solid-oxide cell now starts at a possible voltage, near the fixed default of 1.30 V. */
  @Test
  void solidOxideCurveStartsAtThePossibleVoltage() {
    ElectrolyzerIVCharacteristic curve = new ElectrolyzerIVCharacteristic(ElectrolyzerTechnology.SOEC);
    assertEquals(0.978, curve.getReversibleVoltage(1073.15), 1e-3);
    assertEquals(1.258, curve.getCellVoltage(1.0, 1073.15), 1e-3);
    // An attached curve replaces the fixed voltage, so the fixed voltage is not checked.
    Electrolyzer stack = pemStack(25.0);
    stack.setCellVoltage(0.9);
    stack.setIVCharacteristic(new ElectrolyzerIVCharacteristic(ElectrolyzerTechnology.PEM));
    assertDoesNotThrow(() -> stack.run());
    assertTrue(stack.getCellVoltage() > 1.229);
  }

  /** The process check gives one warning, and none for a stack that is off or has not run. */
  @Test
  void processValidatorReportsTheHeatNeed() {
    Electrolyzer stack = pemStack(25.0);
    ProcessSystem process = new ProcessSystem();
    process.add(stack);
    assertTrue(ProcessValidator.electrolyzerVoltageIssues(process).isEmpty());
    stack.setCellVoltage(1.30);
    stack.run();
    assertEquals(1, ProcessValidator.electrolyzerVoltageIssues(process).size());
    assertEquals(ProcessValidator.ELECTROLYZER_NEEDS_HEAT,
        ProcessValidator.electrolyzerVoltageIssues(process).get(0).code);
    stack.setAvailablePower(0.0);
    stack.run();
    assertTrue(ProcessValidator.electrolyzerVoltageIssues(process).isEmpty());
    assertEquals(0.0, stack.getStackEfficiencyHHV(), 0.0);
  }
}
