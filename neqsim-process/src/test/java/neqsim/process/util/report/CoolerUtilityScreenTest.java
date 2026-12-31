package neqsim.process.util.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/** Advisory utility and critical-region checks for single-stream coolers. */
class CoolerUtilityScreenTest {
  private ProcessSystem ethane(double pressureBar, double outletC) {
    SystemSrkEos fluid = new SystemSrkEos(353.15, pressureBar);
    fluid.addComponent("ethane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(10000.0, "kg/hr");
    Cooler cooler = new Cooler("Condenser", feed);
    cooler.setOutletTemperature(outletC, "C");
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(cooler);
    process.run();
    return process;
  }

  @Test
  void assumedSupplyIsConfigurableAndDoesNotOverrideAColdUtility() {
    ProcessSystem process = ethane(30.0, 8.0);
    ProcessValidator validator = new ProcessValidator(process);
    Cooler cooler = (Cooler) process.getUnit("Condenser");
    double duty = cooler.getDuty();
    assertTrue(duty < 0.0);
    assertTrue(validator.isValid());
    assertEquals(1, validator.getWarningCount());
    assertEquals(ProcessValidator.COOLER_NEEDS_COLD_UTILITY, validator.getIssues().get(0).code);
    validator.setCoolingSupplyReferenceK(278.15);
    assertEquals(0, validator.getWarningCount());
    validator.setCoolingSupplyReferenceK(298.15);
    assertEquals(1, validator.getWarningCount());
    assertThrows(IllegalArgumentException.class, () -> validator.setCoolingSupplyReferenceK(Double.NaN));
    cooler.setUtilitySupplyTemperature(0.0, "C");
    cooler.setUtilityReturnTemperature(4.0, "C");
    validator.validate();
    assertEquals(0, validator.getWarningCount());
    assertEquals(duty, cooler.getDuty(), 0.0);
    assertEquals(281.15, cooler.getOutletStream().getTemperature(), 1e-9);
  }

  @Test
  void subcoolingDoesNotHideNearCriticalSaturationOrMutateTheOutlet() {
    ProcessSystem process = ethane(46.0, 22.0);
    Cooler cooler = (Cooler) process.getUnit("Condenser");
    double duty = cooler.getDuty();
    double enthalpy = cooler.getOutletStream().getFluid().getEnthalpy();
    ProcessValidator validator = new ProcessValidator(process);
    assertEquals(1, validator.getWarningCount());
    ProcessValidator.ValidationIssue issue = validator.getIssues().get(0);
    assertEquals(ProcessValidator.COOLER_CRITICAL_REGION, issue.code);
    assertTrue(issue.value > 0.0 && issue.value < 5.0);
    assertTrue(issue.message.contains("saturation"));
    assertEquals(duty, cooler.getDuty(), 0.0);
    assertEquals(enthalpy, cooler.getOutletStream().getFluid().getEnthalpy(), 0.0);
    assertEquals(295.15, cooler.getOutletStream().getTemperature(), 1e-9);
  }

  @Test
  void aboveCriticalPressureDoesNotClaimSaturationAndGasOnlyCoolingIsNotCondensation() {
    ProcessValidator validator = new ProcessValidator(ethane(50.0, 27.0));
    assertEquals(1, validator.getWarningCount());
    assertEquals(ProcessValidator.COOLER_CRITICAL_REGION, validator.getIssues().get(0).code);
    assertTrue(validator.getIssues().get(0).message.contains("no saturation boundary"));
    assertFalse(new ProcessValidator(ethane(30, 32.0)).getIssues().stream()
        .anyMatch(issue -> issue.code.equals(ProcessValidator.COOLER_CRITICAL_REGION)));
  }
}
