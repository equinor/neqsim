package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.monitor.CompressorResponse;
import neqsim.process.util.report.ProcessValidator;
import neqsim.process.util.report.ProcessValidator.ValidationIssue;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that an outlet pressure that a map overrides is reported (NeqSim-Colab issue 958).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CompressorRequestedPressureTest {
  private ProcessSystem process;
  private Compressor compressor;

  /** Builds a gas compressor with a three-speed map at 60 bara suction and 9000 rpm. */
  @BeforeEach
  void buildMappedCompressor() {
    SystemInterface gas = new SystemSrkEos(298.15, 60.0);
    gas.addComponent("nitrogen", 0.010);
    gas.addComponent("CO2", 0.012);
    gas.addComponent("methane", 0.900);
    gas.addComponent("ethane", 0.050);
    gas.addComponent("propane", 0.028);
    gas.setMixingRule("classic");
    Stream suction = new Stream("suction", gas);
    suction.setFlowRate(200000.0, "kg/hr");

    compressor = new Compressor("export compressor", suction);
    compressor.setCompressorChartType("interpolate and extrapolate");
    compressor.getCompressorChart().setCurves(new double[0], new double[] {8000, 9000, 10000},
        new double[][] {{3000, 3600, 4200, 4800}, {3400, 4050, 4700, 5400}, {3800, 4500, 5200, 6000}},
        new double[][] {{62, 58, 52, 43}, {78, 73, 66, 55}, {96, 90, 82, 68}},
        new double[][] {{74, 78, 77, 71}, {75, 79, 78, 72}, {74, 78, 77, 71}});
    compressor.getCompressorChart().setHeadUnit("kJ/kg");
    compressor.setSpeed(9000);

    process = new ProcessSystem();
    process.add(suction);
    process.add(compressor);
  }

  /**
   * Finds the reports of a requested pressure that was not met.
   *
   * @return matching issues of the solved process
   */
  private List<ValidationIssue> missedPressure() {
    return ProcessValidator.equipmentDutyIssues(process).stream()
        .filter(issue -> ProcessValidator.COMPRESSOR_PRESSURE_NOT_MET.equals(issue.code)).toList();
  }

  /**
   * The map gives the same pressure for each request, and the report names both pressures, also after a second run.
   *
   * @param requested outlet pressure in bara that the map does not give at 9000 rpm
   */
  @ParameterizedTest
  @ValueSource(doubles = {50.0, 85.0, 120.0})
  void fixedSpeedReportsTheIgnoredPressure(double requested) {
    compressor.setOutletPressure(requested, "bara");
    for (int run = 0; run < 2; run++) {
      process.run();
      double delivered = compressor.getOutletStream().getPressure("bara");
      assertEquals(105.4, delivered, 0.5);
      assertEquals(delivered, compressor.getOutletPressure(), 1.0e-6);
      assertEquals(requested, compressor.getRequestedOutletPressure("bara"), 1.0e-9);

      List<ValidationIssue> issues = missedPressure();
      assertEquals(1, issues.size());
      assertEquals(ProcessValidator.Severity.WARNING, issues.get(0).severity);
      assertTrue(issues.get(0).message.contains(String.format(java.util.Locale.ROOT, "%.3f bara", requested)));
      assertTrue(issues.get(0).message.contains(String.format(java.util.Locale.ROOT, "%.3f bara", delivered)));
      assertTrue(issues.get(0).message.contains("9000 rpm"));
      assertEquals(requested, new CompressorResponse(compressor).requestedDischargePressure, 1.0e-9);
      compressor.getInletStream().setFlowRate(200000.0 + run + 1.0, "kg/hr");
    }
  }

  @Test
  void solvedSpeedMeetsThePressureWithoutReport() {
    compressor.setOutletPressure(85.0, "bara");
    compressor.setSolveSpeed(true);
    process.run();
    assertEquals(85.0, compressor.getOutletStream().getPressure("bara"), 2.0e-3);
    assertNotEquals(9000.0, compressor.getSpeed(), 100.0);
    assertFalse(compressor.isOutletPressureSetByMap());
    assertTrue(missedPressure().isEmpty());
    assertNull(new CompressorResponse(compressor).requestedDischargePressure);
  }

  @Test
  void noReportWithoutARequestOrWhenTheMapGivesThePressure() {
    process.run();
    assertTrue(Double.isNaN(compressor.getRequestedOutletPressure("bara")));
    assertTrue(missedPressure().isEmpty());
    assertNull(new CompressorResponse(compressor).requestedDischargePressure);

    double delivered = compressor.getOutletStream().getPressure("bara");
    compressor.setOutletPressure(delivered * 1.004, "bara");
    process.run();
    assertTrue(missedPressure().isEmpty());
    compressor.setOutletPressure(delivered * 1.006, "bara");
    process.run();
    assertEquals(1, missedPressure().size());
  }

  @Test
  void requestInGaugePressureIsComparedInAbsolutePressure() {
    process.run();
    double delivered = compressor.getOutletStream().getPressure("bara");
    compressor.setOutletPressure(delivered - 1.01325, "barg");
    process.run();
    assertEquals(delivered, compressor.getRequestedOutletPressure("bara"), 1.0e-6);
    assertTrue(missedPressure().isEmpty());
  }

  @Test
  void otherSpecificationsAreNotReported() {
    compressor.setOutletPressure(85.0, "bara");
    compressor.getCompressorChart().setUseCompressorChart(false);
    process.run();
    assertEquals(85.0, compressor.getOutletStream().getPressure("bara"), 1.0e-6);
    assertTrue(missedPressure().isEmpty());

    compressor.setCompressionRatio(1.5);
    process.run();
    assertEquals(90.0, compressor.getOutletStream().getPressure("bara"), 1.0e-6);
    assertFalse(compressor.isOutletPressureSetByMap());
    assertTrue(missedPressure().isEmpty());
  }

  @Test
  void copyKeepsTheRequestedPressure() {
    compressor.setOutletPressure(85.0, "bara");
    process.run();
    Compressor copy = (Compressor) process.copy().getUnit("export compressor");
    assertEquals(85.0, copy.getRequestedOutletPressure("bara"), 1.0e-9);
  }
}
