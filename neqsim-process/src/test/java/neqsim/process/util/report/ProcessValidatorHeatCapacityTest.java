package neqsim.process.util.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.IdealGasHeatCapacityCheck;

/**
 * Checks the duty of an amine heater and the warning for components without heat capacity (NeqSim-Colab issue 843).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ProcessValidatorHeatCapacityTest {
  /**
   * Heats 100 t/h of a fluid to 110 °C.
   *
   * @param fluid fluid with mixing rule
   * @return solved process
   */
  private static ProcessSystem heat(SystemInterface fluid) {
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    Heater heater = new Heater("heater", feed);
    heater.setOutTemperature(383.15);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(heater);
    process.add(new Stream("hot", heater.getOutletStream()));
    process.run();
    return process;
  }

  /** Water with 50 weight % MDEA from 50 to 110 °C. The duty was 4,461 kW without data for MDEA. */
  @Test
  void amineHeaterGetsTheHeatOfTheAmine() {
    SystemInterface amine = new SystemSrkCPAstatoil(323.15, 5.0);
    amine.addComponent("water", 0.8687);
    amine.addComponent("MDEA", 0.1313);
    amine.setMixingRule(10);
    ProcessSystem process = heat(amine);
    assertEquals(5769.0, ((Heater) process.getUnit("heater")).getDuty() / 1000.0, 30.0);
    assertTrue(ProcessValidator.heatCapacityIssues(process).isEmpty());
  }

  /** One warning is given for each component, although three streams contain it. */
  @Test
  void componentWithoutDataGivesOneWarning() {
    SystemInterface fluid = new SystemSrkEos(323.15, 5.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("NH2SO3H", 0.1);
    fluid.setMixingRule("classic");
    ProcessSystem process = heat(fluid);
    List<ProcessValidator.ValidationIssue> issues = ProcessValidator.heatCapacityIssues(process);
    assertEquals(1, issues.size());
    assertEquals(ProcessValidator.MISSING_HEAT_CAPACITY, issues.get(0).code);
    assertEquals(ProcessValidator.Severity.WARNING, issues.get(0).severity);
    assertEquals("feed", issues.get(0).location);
    assertTrue(issues.get(0).message.contains("NH2SO3H"), issues.get(0).message);
    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();
    assertTrue(validator.getIssues().stream().anyMatch(i -> ProcessValidator.MISSING_HEAT_CAPACITY.equals(i.code)));
  }

  /** Ions, components without moles and petroleum fractions give no warning. */
  @Test
  void ionsAndPetroleumFractionsAreNotReported() {
    SystemInterface brine = new SystemElectrolyteCPAstatoil(298.15, 5.0);
    brine.addComponent("water", 1.0);
    brine.addComponent("Na+", 0.01);
    brine.addComponent("Cl-", 0.01);
    assertTrue(IdealGasHeatCapacityCheck.findMissing(brine).isEmpty());

    SystemInterface oil = new SystemSrkEos(298.15, 5.0);
    oil.addComponent("methane", 1.0);
    oil.addComponent("NH2SO3H", 0.0);
    oil.addTBPfraction("C7", 0.1, 0.095, 0.73);
    oil.setMixingRule("classic");
    oil.init(0);
    assertEquals(java.util.Collections.emptyList(), IdealGasHeatCapacityCheck.findMissing(oil));
  }
}
