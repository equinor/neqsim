package neqsim.process.equipment.absorber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.processmodules.GlycolDehydrationlModule;
import neqsim.process.util.report.ProcessValidator;
import neqsim.process.util.report.ProcessValidator.ValidationIssue;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.SolventDegradationCheck;

/**
 * Checks that a reboiler above the normal temperature of its solvent is reported, and that one below its feed
 * temperature is refused. All streams are invented.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ReboilerTemperatureLimitTest {
  /**
   * Builds the rich amine of EvenSol/NeqSim-Colab#1018: 50 t/h at 40 degC and 50 bara.
   *
   * @return solved stream
   */
  private static Stream richAmine() {
    SystemInterface fluid = new SystemSrkEos(313.15, 50.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("CO2", 0.04);
    fluid.addComponent("water", 0.02);
    fluid.addComponent("MDEA", 0.04);
    fluid.setMixingRule("classic");
    return solve("rich amine", fluid, 50000.0);
  }

  /**
   * Runs a stream.
   *
   * @param name stream name
   * @param fluid stream fluid
   * @param flowKgPerHour flow in kg/hr
   * @return solved stream
   */
  private static Stream solve(String name, SystemInterface fluid, double flowKgPerHour) {
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flowKgPerHour, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Builds TEG with some water at 1.2 bara.
   *
   * @param temperatureC temperature in degC
   * @param tegFraction mole fraction of TEG
   * @return solved stream of 1000 kg/hr
   */
  private static Stream glycol(double temperatureC, double tegFraction) {
    SystemInterface fluid = new SystemSrkCPAstatoil(temperatureC + 273.15, 1.2);
    fluid.addComponent("methane", 0.9 * (1.0 - tegFraction));
    fluid.addComponent("water", 0.1 * (1.0 - tegFraction));
    fluid.addComponent("TEG", tegFraction);
    fluid.setMixingRule(10);
    return solve("rich TEG", fluid, 1000.0);
  }

  /**
   * Creates a regenerator for the rich amine.
   *
   * @param reboilerC reboiler temperature in degC
   * @return regenerator that has not run
   */
  private static SimpleAmineRegenerator regenerator(double reboilerC) {
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("Regen", richAmine());
    regenerator.setReboilerTemperatureC(reboilerC);
    return regenerator;
  }

  @ParameterizedTest
  @CsvSource({"40.0,false", "120.0,false", "125.0,false", "125.2,true", "200.0,true", "300.0,true"})
  void regeneratorReportsAmineAboveItsLimit(double reboilerC, boolean expected) {
    SimpleAmineRegenerator regenerator = regenerator(reboilerC);
    ProcessSystem process = new ProcessSystem();
    process.add(regenerator.getRichAmineInStream());
    process.add(regenerator);
    process.run();

    assertEquals(expected, regenerator.getDegradationFinding().isPresent());
    assertEquals(expected, regenerator.getDesignSummary().contains("WARNING"));
    List<ValidationIssue> issues = ProcessValidator.solventDegradationIssues(process);
    assertEquals(expected ? 1 : 0, issues.size());
    if (expected) {
      ValidationIssue issue = issues.get(0);
      assertEquals(ProcessValidator.SOLVENT_DEGRADATION, issue.code);
      assertEquals(ProcessValidator.Severity.WARNING, issue.severity);
      assertEquals(reboilerC, issue.value, 1.0e-9);
      assertTrue(issue.message.contains("Regen: MDEA at") && issue.message.contains("125.0 degC"), issue.message);
    }
    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();
    assertEquals(expected, validator.toJson().contains("above 125.0 degC"));
  }

  @Test
  void warningDoesNotChangeTheResult() {
    SimpleAmineRegenerator regenerator = regenerator(300.0);
    regenerator.run();
    // Values of the issue, calculated before the check existed.
    assertEquals(588.017, regenerator.getDesorptionDutyKW(), 0.01);
    assertEquals(0.0595, regenerator.getLeanLoading(), 1.0e-6);
  }

  @ParameterizedTest
  @ValueSource(strings = {"MEA", "DEA", "MDEA", "AMDEA"})
  void limitFollowsTheAmineType(String amine) {
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("Regen");
    regenerator.setAmineType(amine);
    assertFalse(regenerator.getDegradationFinding().isPresent());
    regenerator.setReboilerTemperatureC(140.0);
    // The blend is limited by its main amine.
    assertEquals("AMDEA".equals(amine) ? "MDEA" : amine, regenerator.getDegradationFinding().get().getSolvent());
  }

  @ParameterizedTest
  @ValueSource(doubles = {-69.0, 39.9})
  void reboilerColderThanTheFeedIsRefused(double reboilerC) {
    SimpleAmineRegenerator regenerator = regenerator(reboilerC);
    String message = assertThrows(IllegalStateException.class, regenerator::run).getMessage();
    assertTrue(message.contains("Regen") && message.contains("colder than the rich amine at 40.0 degC"), message);
  }

  @ParameterizedTest
  @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, -273.15, -500.0})
  void impossibleTemperatureIsRefusedAndNotStored(double reboilerC) {
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("Regen");
    assertThrows(IllegalArgumentException.class, () -> regenerator.setReboilerTemperatureC(reboilerC));
    assertEquals(120.0, regenerator.getReboilerTemperatureC());
  }

  @ParameterizedTest
  @CsvSource({"200.0,0", "204.44,0", "205.0,1", "230.0,1"})
  void hotGlycolIsReportedOnceAtTheReboiler(double reboilerC, int expected) {
    Stream feed = glycol(150.0, 0.7);
    Heater reboiler = new Heater("reboiler", feed);
    reboiler.setOutletTemperature(273.15 + reboilerC);
    Heater pipe = new Heater("pipe", reboiler.getOutletStream());
    pipe.setOutletTemperature(273.15 + reboilerC);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(reboiler);
    process.add(pipe);
    process.run();

    List<ValidationIssue> issues = ProcessValidator.solventDegradationIssues(process);
    assertEquals(expected, issues.size());
    if (expected == 1) {
      assertEquals("reboiler", issues.get(0).location);
      assertTrue(issues.get(0).message.contains("TEG at"), issues.get(0).message);
    }
  }

  @Test
  void columnReboilerIsChecked() {
    Stream feed = glycol(145.0, 0.8);
    DistillationColumn column = new DistillationColumn("TEG still", 1, true, true);
    column.addFeedStream(feed, 1);
    column.getReboiler().setOutletTemperature(273.15 + 209.0);
    column.getCondenser().setOutletTemperature(273.15 + 104.0);
    column.setTopPressure(1.1);
    column.setBottomPressure(1.2);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(column);
    process.run();

    List<ValidationIssue> issues = ProcessValidator.solventDegradationIssues(process);
    assertEquals(1, issues.size());
    assertEquals("TEG still", issues.get(0).location);
    assertEquals(209.0, issues.get(0).value, 0.1);
  }

  @ParameterizedTest
  @CsvSource({"204.0,0", "210.0,1"})
  void reboilerInsideTheGlycolModuleIsChecked(double reboilerC, int expected) {
    GlycolDehydrationlModule module = new GlycolDehydrationlModule("TEG unit");
    module.addInputStream("gasStreamToAbsorber", gas(0.001, 1.0e5));
    module.addInputStream("strippingGas", gas(0.0, 100.0));
    module.setSpecification("designStandardGasFlowRate", 5.0e6);
    module.setSpecification("reboilerTemperature", 273.15 + reboilerC);
    ProcessSystem process = new ProcessSystem();
    process.add(module);
    process.run();

    List<ValidationIssue> issues = ProcessValidator.solventDegradationIssues(process);
    assertEquals(expected, issues.size());
    if (expected == 1) {
      assertEquals("reboiler", issues.get(0).location);
    }
  }

  /**
   * Builds a gas stream for the glycol module.
   *
   * @param water mole fraction of water
   * @param flowKgPerHour flow in kg/hr
   * @return solved stream at 30 degC and 70 bara
   */
  private static Stream gas(double water, double flowKgPerHour) {
    SystemInterface fluid = new SystemSrkCPAstatoil(303.15, 70.0);
    fluid.addComponent("methane", 1.0 - water);
    fluid.addComponent("water", water);
    fluid.addComponent("TEG", 0.0);
    fluid.setMixingRule(10);
    return solve("gas", fluid, flowKgPerHour);
  }

  @Test
  void solventVapourInHotGasIsNotASolvent() {
    // 0.1 mol% TEG is 0.9 mass%, and all of it is vapour at 250 degC.
    assertFalse(SolventDegradationCheck.find(glycol(250.0, 0.001).getFluid()).isPresent());
    assertTrue(SolventDegradationCheck.find(glycol(250.0, 0.5).getFluid()).isPresent());
  }

  @Test
  void unknownSolventAndUnknownTemperatureGiveNoFinding() {
    assertFalse(SolventDegradationCheck.find("water", 500.0).isPresent());
    assertFalse(SolventDegradationCheck.find("MDEA", Double.NaN).isPresent());
  }

  @Test
  void regeneratorWithoutFeedHasNoFinding() {
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("Regen");
    regenerator.setReboilerTemperatureC(300.0);
    ProcessSystem process = new ProcessSystem();
    process.add(regenerator);
    assertTrue(ProcessValidator.solventDegradationIssues(process).isEmpty());
  }
}
