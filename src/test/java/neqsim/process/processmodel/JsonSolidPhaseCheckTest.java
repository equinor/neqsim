package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.util.report.ProcessValidator;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Tests ice and dry ice in a process built from JSON.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class JsonSolidPhaseCheckTest extends neqsim.NeqSimTest {
  /**
   * Build and run a feed and a valve.
   *
   * @param components components as JSON with single quotes
   * @param solid value of solidPhaseCheck as JSON with single quotes, or null to leave the field out
   * @param temperature feed temperature in Celsius
   * @param pressure feed pressure in bara
   * @param outletPressure valve outlet pressure in bara
   * @return result of the run
   */
  private static SimulationResult run(String components, String solid, double temperature, double pressure,
      double outletPressure) {
    String json = "{'fluid':{'model':'SRK','mixingRule':'classic','temperature':[" + temperature + ",'C'],'pressure':"
        + pressure + (solid == null ? "" : ",'solidPhaseCheck':" + solid) + ",'components':{" + components
        + "}},'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[10000.0,'kg/hr']}},"
        + "{'type':'ThrottlingValve','name':'valve','inlet':'feed','properties':{'outletPressure':[" + outletPressure
        + ",'bara']}}]}";
    return ProcessSystem.fromJsonAndRun(json.replace('\'', '"'));
  }

  /**
   * Get the fluid after the valve.
   *
   * @param result result of the run
   * @return outlet fluid
   */
  private static SystemInterface outlet(SimulationResult result) {
    return ((ThrottlingValve) result.getProcessSystem().getUnit("valve")).getOutletStream().getFluid();
  }

  /**
   * CO2 let down to a low pressure becomes gas and dry ice. The references are the sublimation line of Span and Wagner
   * (1996) and a heat balance with enthalpies of the same equation of state.
   *
   * @param temperature feed temperature in Celsius
   * @param pressure feed pressure in bara
   * @param outletPressure outlet pressure in bara
   * @param expectedTemperature reference temperature in Celsius
   * @param expectedSolid reference mass fraction of dry ice
   */
  @ParameterizedTest
  @CsvSource({"15, 100, 1.5, -73.6, 0.339", "-20, 20, 1.5, -73.6, 0.471", "15, 100, 1.01325, -78.5, 0.333"})
  void letDownOfCo2GivesDryIce(double temperature, double pressure, double outletPressure, double expectedTemperature,
      double expectedSolid) {
    SimulationResult result = run("'CO2':1.0", "'CO2'", temperature, pressure, outletPressure);
    SystemInterface fluid = outlet(result);
    assertEquals(expectedTemperature, fluid.getTemperature("C"), 1.0);
    assertEquals(expectedSolid, fluid.getPhase(PhaseType.SOLID).getBeta(), 0.02);
    assertTrue(ProcessValidator.solidFormationIssues(result.getProcessSystem()).isEmpty());

    SimulationResult withoutSolid = run("'CO2':1.0", null, temperature, pressure, outletPressure);
    assertFalse(outlet(withoutSolid).hasPhaseType(PhaseType.SOLID));
    List<ProcessValidator.ValidationIssue> issues = ProcessValidator
        .solidFormationIssues(withoutSolid.getProcessSystem());
    assertEquals(1, issues.size());
    assertEquals(ProcessValidator.SOLID_EXPECTED, issues.get(0).code);
    assertTrue(issues.get(0).message.startsWith("valve: Dry ice"), issues.get(0).message);
  }

  /** Warm CO2 stays gas, and nothing is reported. */
  @Test
  void warmCo2StaysGas() {
    SimulationResult result = run("'CO2':1.0", null, 40.0, 60.0, 1.5);
    assertEquals(-39.7, outlet(result).getTemperature("C"), 0.5);
    assertTrue(ProcessValidator.solidFormationIssues(result.getProcessSystem()).isEmpty());
  }

  /** An alias is accepted, false means no solid, and the exporter keeps the selection. */
  @Test
  void selectionIsReadAndExported() {
    SimulationResult result = run("'methane':0.97,'water':0.03", "'H2O'", 5.0, 100.0, 10.0);
    assertTrue(outlet(result).hasPhaseType(PhaseType.SOLID));
    String exported = new JsonProcessExporter().toJson(result.getProcessSystem());
    assertTrue(exported.replace(" ", "").contains("\"solidPhaseCheck\":\"water\""), exported);
    SystemInterface again = outlet(ProcessSystem.fromJsonAndRun(exported));
    assertEquals(outlet(result).getTemperature(), again.getTemperature(), 1.0e-3);
    assertTrue(again.hasPhaseType(PhaseType.SOLID));

    assertFalse(outlet(run("'methane':0.97,'water':0.03", "false", 5.0, 100.0, 10.0)).doSolidPhaseCheck());
  }

  /**
   * A value that does not name one component is an error and is not ignored.
   *
   * @param value value of the field
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {"true", "\"water\"", "[\"CO2\"]", "12"})
  void otherValuesAreRefused(String value) {
    SimulationResult result = run("'CO2':1.0", value, 15.0, 100.0, 1.5);
    assertFalse(result.getErrors().isEmpty());
    assertNotNull(result.getErrors().get(0));
    assertTrue(result.getErrors().toString().contains("solidPhaseCheck must be the name of one component"),
        result.getErrors().toString());
  }

  /** PC-SAFT has no solid here, so the selection is refused and not ignored. */
  @Test
  void pcSaftIsRefused() {
    SimulationResult result = ProcessSystem.fromJsonAndRun(("{'fluid':{'model':'PCSAFT','temperature':200.0,"
        + "'pressure':10.0,'solidPhaseCheck':'CO2','components':{'CO2':1.0}},'process':[{'type':'Stream','name':'feed',"
        + "'properties':{'flowRate':[1.0,'kg/hr']}}]}").replace('\'', '"'));
    assertTrue(result.getErrors().toString().contains("PC-SAFT"), result.getErrors().toString());
  }
}
