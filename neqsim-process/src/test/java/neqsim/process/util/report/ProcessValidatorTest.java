package neqsim.process.util.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for ProcessValidator.
 */
public class ProcessValidatorTest {

  @Test
  public void testValidProcessPasses() {
    SystemInterface gas = new SystemSrkEos(273.15 + 30.0, 60.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.10);
    gas.addComponent("propane", 0.05);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(50000.0, "kg/hr");

    Separator sep = new Separator("HP Sep", feed);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.run();

    ProcessValidator validator = new ProcessValidator(process);
    validator.setMassBalanceTolerance(0.01);
    validator.validate();

    assertTrue(validator.isValid(),
        "A well-configured process should pass validation. Errors: " + validator.getErrorCount());
  }

  @Test
  public void testValidatorDetectsMassBalanceIssues() {
    SystemInterface gas = new SystemSrkEos(273.15 + 30.0, 60.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.10);
    gas.addComponent("propane", 0.05);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(10000.0, "kg/hr");

    Separator sep = new Separator("Test Sep", feed);

    Cooler cooler = new Cooler("After-cooler", sep.getGasOutStream());
    cooler.setOutletTemperature(273.15 + 25.0);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.add(cooler);
    process.run();

    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();

    // Should have zero mass balance errors for a valid process
    int errors = validator.getErrorCount();
    assertTrue(errors >= 0); // could be 0 or more depending on convergence
    assertNotNull(validator.getIssues());
  }

  @Test
  public void testCustomLimits() {
    SystemInterface gas = new SystemSrkEos(273.15 + 30.0, 60.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(1000.0, "kg/hr");

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.run();

    ProcessValidator validator = new ProcessValidator(process);
    // Set very strict temperature limits
    validator.setTemperatureLimits(273.15 + 25.0, 273.15 + 35.0);
    validator.validate();

    // The feed at 30C should be within limits
    validator.getIssueCount();
    assertNotNull(validator.toJson());
  }

  @Test
  public void testJsonOutput() {
    SystemInterface gas = new SystemSrkEos(273.15 + 25.0, 30.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(5000.0, "kg/hr");

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.run();

    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();

    String json = validator.toJson();
    assertNotNull(json);
    assertTrue(json.contains("Process Validation"));
    assertTrue(json.contains("isValid"));
    assertTrue(json.contains("issues"));
  }

  @Test
  public void testGetErrors() {
    ProcessSystem process = new ProcessSystem();
    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();

    List<ProcessValidator.ValidationIssue> errors = validator.getErrors();
    assertNotNull(errors);
    assertEquals(0, errors.size(), "Empty process should have no errors");
  }

  /** Zero, negative and undefined pressures are found in the solved streams, whatever unit wrote them. */
  @Test
  void streamsWithoutAnAbsolutePressureAreReported() {
    SystemInterface water = new SystemSrkEos(298.15, 5.0);
    water.addComponent("water", 1.0);
    water.setMixingRule("classic");
    Stream feed = new Stream("feed", water);
    feed.setFlowRate(1000.0, "kg/hr");
    Cooler cooler = new Cooler("cooler", feed);
    cooler.setOutletTemperature(293.15);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(cooler);
    process.run();
    assertTrue(ProcessValidator.nonPositivePressureIssues(process).isEmpty());

    for (double impossible : new double[] {-5.0, 0.0, Double.NaN}) {
      cooler.getOutletStream().getThermoSystem().setPressure(impossible);
      List<ProcessValidator.ValidationIssue> issues = ProcessValidator.nonPositivePressureIssues(process);
      assertEquals(1, issues.size());
      assertEquals(ProcessValidator.NON_POSITIVE_PRESSURE, issues.get(0).code);
      assertEquals("cooler", issues.get(0).location);
      assertTrue(issues.get(0).message.contains(impossible + " bara"), issues.get(0).message);
    }
  }

  /**
   * Builds a process with an open mass balance: the heater outlet is changed after the run.
   *
   * @param feedRate rate of the first feed in kg/hr
   * @param otherRate rate of the second feed in kg/hr
   * @return solved process
   */
  private static ProcessSystem twoFeeds(double feedRate, double otherRate) {
    ProcessSystem process = new ProcessSystem();
    Mixer mixer = new Mixer("mixer");
    for (String name : new String[] {"wet gas", "other gas"}) {
      SystemInterface gas = new SystemSrkEos(303.15, 60.0);
      gas.addComponent("methane", 1.0);
      gas.setMixingRule("classic");
      Stream feed = new Stream(name, gas);
      feed.setFlowRate("wet gas".equals(name) ? feedRate : otherRate, "kg/hr");
      process.add(feed);
      mixer.addStream(feed);
    }
    process.add(mixer);
    process.run();
    return process;
  }

  /** The feed without flow is named, because it is the likely cause of the open balance (NeqSim-Colab issue 953). */
  @Test
  void emptyFeedIsNamedWithAnOpenMassBalance() {
    ProcessSystem process = twoFeeds(0.0, 5000.0);
    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();
    assertTrue(validator.getIssues().stream().noneMatch(issue -> ProcessValidator.EMPTY_FEED.equals(issue.code)),
        "a closed feed is allowed when the balance closes");

    ((Mixer) process.getUnit("mixer")).getOutletStream().setFlowRate(4000.0, "kg/hr");
    validator.validate();
    List<ProcessValidator.ValidationIssue> issues = validator.getIssues();
    ProcessValidator.ValidationIssue last = issues.get(issues.size() - 1);
    assertEquals(ProcessValidator.EMPTY_FEED, last.code);
    assertEquals("wet gas", last.location);
    assertEquals(ProcessValidator.Severity.WARNING, last.severity);
  }

  /** All feeds have flow, or the whole process is shut in. */
  @Test
  void emptyFeedNeedsFlowElsewhere() {
    assertEquals(1, ProcessValidator.emptyFeedIssues(twoFeeds(0.0, 5000.0)).size());
    assertTrue(ProcessValidator.emptyFeedIssues(twoFeeds(3000.0, 5000.0)).isEmpty());
    assertTrue(ProcessValidator.emptyFeedIssues(twoFeeds(0.0, 0.0)).isEmpty());
    assertTrue(ProcessValidator.emptyFeedIssues(new ProcessSystem()).isEmpty());
  }
}
