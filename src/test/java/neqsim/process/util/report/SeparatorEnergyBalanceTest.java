package neqsim.process.util.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator.Severity;
import neqsim.process.util.report.ProcessValidator.ValidationIssue;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the energy balance check of separators.
 *
 * @author NeqSim
 * @version 1.0
 */
class SeparatorEnergyBalanceTest {
  /**
   * Creates 10 t/h of a gas condensate, with or without water.
   *
   * @param water mole fraction of water, zero for a dry feed
   * @param multiPhaseCheck whether the feed flash looks for a third phase
   * @return feed that has been run
   */
  private static Stream createFeed(double water, boolean multiPhaseCheck) {
    SystemInterface fluid = new SystemSrkEos(313.15, 45.0);
    fluid.addComponent("methane", 0.7);
    fluid.addComponent("ethane", 0.1);
    fluid.addComponent("propane", 0.1);
    fluid.addComponent("n-heptane", 0.1);
    if (water > 0.0) {
      fluid.addComponent("water", water);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(multiPhaseCheck);
    return run(fluid);
  }

  /**
   * Sends 10 t/h of a fluid through a stream.
   *
   * @param fluid fluid with temperature, pressure and mixing rule
   * @return solved stream
   */
  private static Stream run(SystemInterface fluid) {
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(10000.0, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Gets the energy findings of a separator.
   *
   * @param separator solved separator
   * @return findings with the energy balance code
   */
  private static List<ValidationIssue> energyIssues(Separator separator) {
    return ProcessValidator.equipmentDutyIssues(separator).stream()
        .filter(issue -> ProcessValidator.SEPARATOR_ENERGY_BALANCE.equals(issue.code)).toList();
  }

  /**
   * Light liquids near their critical temperature leave as liquid with the energy of the feed. With NeqSim 3.32.0 they
   * left as gas, with 560 to 680 kW more than the feed.
   *
   * @param component liquid
   * @param temperature temperature in C
   * @param pressure pressure in bara
   */
  @ParameterizedTest
  @CsvSource({"CO2,5,45", "propane,60,26", "ethane,5,32"})
  void lightLiquidClosesTheBalance(String component, double temperature, double pressure) {
    SystemInterface fluid = new SystemPrEos(temperature + 273.15, pressure);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Separator separator = new Separator("separator", run(fluid));
    separator.run();
    assertTrue(energyIssues(separator).isEmpty());
    assertEquals(10000.0, separator.getLiquidOutStream().getFlowRate("kg/hr"), 1.0);
  }

  /** Gas and oil, and gas, oil and water, close with and without heat input. */
  @Test
  void normalSeparatorsPass() {
    for (double heat : new double[] {0.0, 5.0e4, -5.0e4}) {
      Separator dry = new Separator("dry", createFeed(0.0, false));
      Separator wet = new ThreePhaseSeparator("wet", createFeed(0.1, true));
      for (Separator separator : new Separator[] {dry, wet}) {
        if (heat != 0.0) {
          separator.setHeatInput(heat);
        }
        separator.run();
        assertTrue(energyIssues(separator).isEmpty(), separator.getName() + " with " + heat + " W");
      }
    }
  }

  /** A product with another state than the flash gave is an error, and a small difference is a warning. */
  @Test
  void changedProductIsReported() {
    Separator separator = new Separator("separator", createFeed(0.0, false));
    separator.run();
    double temperature = separator.getGasOutStream().getTemperature();

    separator.getGasOutStream().setTemperature(temperature + 4.0, "K");
    separator.getGasOutStream().run();
    List<ValidationIssue> small = energyIssues(separator);
    assertEquals(1, small.size());
    assertEquals(Severity.WARNING, small.get(0).severity);

    separator.getGasOutStream().setTemperature(temperature + 60.0, "K");
    separator.getGasOutStream().run();
    List<ValidationIssue> large = energyIssues(separator);
    assertEquals(Severity.ERROR, large.get(0).severity);
    assertTrue(large.get(0).value > 0.0 && large.get(0).message.contains("more energy"), large.get(0).message);

    ProcessSystem process = new ProcessSystem();
    process.add(separator);
    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();
    assertFalse(validator.isValid());
  }

  /** Without multiphase check the feed hides its water, so the finding is a warning and not an error. */
  @Test
  void wetFeedWithoutMultiPhaseCheckGivesWarning() {
    Separator separator = new ThreePhaseSeparator("separator", createFeed(0.1, false));
    separator.run();
    List<ValidationIssue> issues = energyIssues(separator);
    assertEquals(1, issues.size());
    assertEquals(Severity.WARNING, issues.get(0).severity);
  }

  /** A pressure drop, a dynamic run and an empty separator are outside the check. */
  @Test
  void casesOutsideTheCheckAreSkipped() {
    Separator pressureDrop = new Separator("pressure drop", createFeed(0.0, false));
    pressureDrop.setPressureDrop(10.0);
    pressureDrop.run();
    assertTrue(energyIssues(pressureDrop).isEmpty());

    Separator dynamic = new Separator("dynamic", createFeed(0.0, false));
    dynamic.run();
    dynamic.getGasOutStream().setTemperature(400.0, "K");
    dynamic.getGasOutStream().run();
    dynamic.setCalculateSteadyState(false);
    assertTrue(energyIssues(dynamic).isEmpty());

    Stream none = createFeed(0.0, false);
    none.setFlowRate(0.0, "kg/hr");
    none.run();
    Separator empty = new Separator("empty", none);
    empty.run();
    assertTrue(energyIssues(empty).isEmpty());
  }
}
