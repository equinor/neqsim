package neqsim.process.equipment.expander;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the efficiency and the pressure direction of expanders and compressors (NeqSim-Colab issue 956). The gas and
 * the rate are invented.
 */
class ExpanderInputCheckTest {
  /**
   * Creates a solved stream of lean gas.
   *
   * @param pressure pressure in bara
   * @return solved stream at 25 C and 150,000 kg/hr
   */
  private static Stream gas(double pressure) {
    SystemInterface fluid = new SystemSrkEos(298.15, pressure);
    fluid.addComponent("nitrogen", 0.010);
    fluid.addComponent("CO2", 0.012);
    fluid.addComponent("methane", 0.900);
    fluid.addComponent("ethane", 0.050);
    fluid.addComponent("propane", 0.028);
    fluid.setMixingRule(2);
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(150000.0, "kg/hr");
    stream.setTemperature(25.0, "C");
    stream.setPressure(pressure, "bara");
    stream.run();
    return stream;
  }

  /**
   * Creates an expander fed with 80 bara gas.
   *
   * @param outletPressure outlet pressure in bara
   * @return expander with an efficiency of 0.85, not solved
   */
  private static Expander expander(double outletPressure) {
    Expander expander = new Expander("expander", gas(80.0));
    expander.setOutletPressure(outletPressure, "bara");
    expander.setIsentropicEfficiency(0.85);
    return expander;
  }

  /**
   * A percentage or another value that is no fraction must not become the ideal machine.
   *
   * @param value efficiency that can not be used
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.2, 85.0, 0.0, -0.5, Double.NaN})
  void invalidEfficiencyIsRefused(double value) {
    Expander expander = expander(25.0);
    assertThrows(IllegalArgumentException.class, () -> expander.setIsentropicEfficiency(value));
    assertThrows(IllegalArgumentException.class, () -> expander.setPolytropicEfficiency(value));
    assertEquals(0.85, expander.getIsentropicEfficiency(), 0.0);
  }

  /** A valid efficiency scales the recovered power of the ideal machine. */
  @Test
  void validEfficiencyScalesTheIdealPower() {
    Expander real = expander(25.0);
    real.run();
    Expander ideal = expander(25.0);
    ideal.setIsentropicEfficiency(1.0);
    ideal.run();
    assertEquals(-4115.66, real.getPower("kW"), 1.0);
    assertEquals(0.85, real.getPower("kW") / ideal.getPower("kW"), 1.0e-8);
  }

  /** A run without a pressure change gives no power, and the next run still has its efficiency. */
  @Test
  void efficiencySurvivesARunWithoutPressureChange() {
    Expander expander = expander(80.0);
    expander.run();
    assertEquals(0.0, expander.getPower("kW"), 1.0e-9);
    assertEquals(0.85, expander.getIsentropicEfficiency(), 0.0);

    expander.setOutletPressure(25.0, "bara");
    expander.run();
    assertEquals(-4115.66, expander.getPower("kW"), 1.0);
  }

  /**
   * The validator reports a machine that changes the pressure the wrong way, and no other.
   *
   * @param type E for an expander and C for a compressor
   * @param outletPressure outlet pressure in bara, with 80 bara at the inlet
   * @param code expected code, or none
   */
  @ParameterizedTest
  @CsvSource({"E, 25, none", "E, 80, none", "E, 120, EXPANDER_PRESSURE_RISE", "C, 160, none", "C, 80, none",
      "C, 40, COMPRESSOR_PRESSURE_DROP"})
  void wrongPressureDirectionIsAnError(String type, double outletPressure, String code) {
    Stream feed = gas(80.0);
    Compressor machine = "E".equals(type) ? new Expander("machine", feed) : new Compressor("machine", feed);
    machine.setOutletPressure(outletPressure, "bara");
    machine.setIsentropicEfficiency(0.85);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(machine);
    process.run();

    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();
    List<ProcessValidator.ValidationIssue> found = ProcessValidator.equipmentDutyIssues(machine);
    if ("none".equals(code)) {
      assertTrue(found.isEmpty(), () -> found.get(0).message);
      assertTrue(validator.isValid());
    } else {
      assertEquals(1, found.size());
      assertEquals(code, found.get(0).code);
      assertEquals(ProcessValidator.Severity.ERROR, found.get(0).severity);
      assertEquals(-40.0, found.get(0).value, 1.0e-6);
      assertFalse(validator.isValid());
    }
  }

  /** The discharge of the compressor side is above the expander feed here, which is no fault. */
  @Test
  void turboExpanderIsJudgedOnItsExpanderSide() {
    TurboExpanderCompressor machine = new TurboExpanderCompressor("turboexpander", gas(60.0));
    machine.setCompressorFeedStream(gas(70.0));
    machine.setExpanderOutPressure(45.0);
    machine.run();
    assertTrue(machine.getOutletStream().getPressure("bara") > 60.0);
    assertEquals(45.0, machine.getExpanderOutletStream().getPressure("bara"), 1.0e-6);
    assertTrue(ProcessValidator.equipmentDutyIssues(machine).isEmpty());
  }
}
