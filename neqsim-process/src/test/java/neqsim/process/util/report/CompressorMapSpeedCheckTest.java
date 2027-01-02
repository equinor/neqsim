package neqsim.process.util.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.NeqSimTest;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorChartInterface;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator.ValidationIssue;
import neqsim.thermo.system.SystemSrkEos;

/**
 * A speed outside the compressor map must be reported for a map with one speed line as for a map with several
 * (EvenSol/NeqSim-Colab issue 1149). The map is invented, and follows the fan laws from one curve at 9000 rpm.
 */
class CompressorMapSpeedCheckTest extends NeqSimTest {
  private static final double REFERENCE_SPEED = 9000.0;
  private static final double[] FLOWS = {3000.0, 4000.0, 5000.0};
  private static final double[] HEADS = {100.0, 90.0, 75.0};
  private static final double[] EFFICIENCIES = {75.0, 78.0, 74.0};

  /**
   * Builds a compressor for 4000 m3/h from 30 bara, without surge and stone wall curves.
   *
   * @param speeds speed lines of the map in rpm
   * @return flowsheet with the compressor "K", not yet run
   */
  private static ProcessSystem process(double... speeds) {
    SystemSrkEos gas = new SystemSrkEos(298.15, 30.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(4000.0, "Am3/hr");
    Compressor compressor = new Compressor("K", feed);
    compressor.setUsePolytropicCalc(true);

    double[][] flows = new double[speeds.length][];
    double[][] heads = new double[speeds.length][];
    double[][] efficiencies = new double[speeds.length][];
    for (int i = 0; i < speeds.length; i++) {
      double ratio = speeds[i] / REFERENCE_SPEED;
      flows[i] = java.util.Arrays.stream(FLOWS).map(flow -> flow * ratio).toArray();
      heads[i] = java.util.Arrays.stream(HEADS).map(head -> head * ratio * ratio).toArray();
      efficiencies[i] = EFFICIENCIES.clone();
    }
    CompressorChartInterface chart = compressor.getCompressorChart();
    chart.setCurves(new double[] {18.0, 298.15, 30.0, 0.9}, speeds, flows, heads, flows, efficiencies);
    chart.setHeadUnit("kJ/kg");

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(compressor);
    return process;
  }

  /**
   * Runs at a fixed speed and collects the findings about the speed.
   *
   * @param process flowsheet from {@link #process(double...)}
   * @param speed speed in rpm
   * @return findings that mention the speed of the map
   */
  private static List<ValidationIssue> speedFindingsAt(ProcessSystem process, double speed) {
    ((Compressor) process.getUnit("K")).setSpeed(speed);
    process.run();
    return speedFindings(process);
  }

  /**
   * Collects the findings about the speed.
   *
   * @param process solved flowsheet
   * @return findings that mention the speed of the map
   */
  private static List<ValidationIssue> speedFindings(ProcessSystem process) {
    return ProcessValidator.compressorMapIssues(process).stream()
        .filter(issue -> issue.message.contains("of its map, ")).toList();
  }

  /** The case of the issue: the solver finds a speed for the pressure that the only curve does not support. */
  @Test
  void solvedSpeedFarAboveASingleSpeedMapIsReported() {
    ProcessSystem process = process(REFERENCE_SPEED);
    Compressor compressor = (Compressor) process.getUnit("K");
    compressor.setOutletPressure(150.0, "bara");
    compressor.setSolveSpeed(true);
    process.run();

    assertTrue(compressor.getSpeed() > 1.2 * REFERENCE_SPEED, "speed " + compressor.getSpeed());
    List<ValidationIssue> findings = speedFindings(process);
    assertEquals(1, findings.size());
    assertEquals(ProcessValidator.COMPRESSOR_OUTSIDE_MAP, findings.get(0).code);
    assertEquals(ProcessValidator.Severity.WARNING, findings.get(0).severity);
    assertEquals(compressor.getSpeed(), findings.get(0).value, 1.0e-9);
    assertTrue(findings.get(0).message.contains("the only speed of its map, 9000 rpm"), findings.get(0).message);

    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();
    assertTrue(validator.getWarningCount() > 0);
  }

  /** Both directions are fan-law values, also close to the curve. */
  @ParameterizedTest
  @ValueSource(doubles = {8000.0, 8980.0, 9020.0, 10000.0})
  void otherSpeedThanTheOnlyCurveIsReported(double speed) {
    assertEquals(1, speedFindingsAt(process(REFERENCE_SPEED), speed).size());
  }

  /** The speed of the curve itself is inside the map, with room for the rounding of a speed solver. */
  @ParameterizedTest
  @ValueSource(doubles = {8995.0, 9000.0, 9005.0})
  void speedOfTheOnlyCurveIsInsideTheMap(double speed) {
    assertTrue(speedFindingsAt(process(REFERENCE_SPEED), speed).isEmpty());
  }

  /** A solver that lands on the curve must not give a warning because of its tolerance. */
  @Test
  void speedSolvedForThePressureOfTheCurveIsInsideTheMap() {
    ProcessSystem reference = process(REFERENCE_SPEED);
    speedFindingsAt(reference, REFERENCE_SPEED);
    double pressure = ((Compressor) reference.getUnit("K")).getOutletStream().getPressure("bara");

    ProcessSystem process = process(REFERENCE_SPEED);
    Compressor compressor = (Compressor) process.getUnit("K");
    compressor.setOutletPressure(pressure, "bara");
    compressor.setSolveSpeed(true);
    process.run();
    assertTrue(speedFindings(process).isEmpty(), "speed " + compressor.getSpeed());
  }

  /** The check of a map with several curves keeps its message and its range. */
  @ParameterizedTest
  @CsvSource({"7900,true", "8000,false", "9500,false", "10000,false", "10100,true"})
  void mapWithSeveralSpeedsIsCheckedAgainstItsRange(double speed, boolean outside) {
    List<ValidationIssue> findings = speedFindingsAt(process(8000.0, 9000.0, 10000.0), speed);
    assertEquals(outside ? 1 : 0, findings.size());
    if (outside) {
      assertTrue(findings.get(0).message.contains("outside the speeds of its map, 8000 to 10000 rpm"),
          findings.get(0).message);
    }
  }

  /** The finding and the flag on the compressor use the same limits, so that they can not contradict each other. */
  @ParameterizedTest
  @ValueSource(doubles = {8985.0, 8992.0, 9000.0, 9008.0, 9015.0})
  void findingAgreesWithTheFlagOfTheCompressor(double speed) {
    ProcessSystem process = process(REFERENCE_SPEED);
    boolean reported = !speedFindingsAt(process, speed).isEmpty();
    assertEquals(((Compressor) process.getUnit("K")).isSpeedExtrapolated(), reported);
  }

  /** Without an active map there is nothing to compare with. */
  @Test
  void switchedOffMapIsNotChecked() {
    ProcessSystem process = process(REFERENCE_SPEED);
    Compressor compressor = (Compressor) process.getUnit("K");
    compressor.getCompressorChart().setUseCompressorChart(false);
    compressor.setOutletPressure(60.0, "bara");
    assertTrue(speedFindingsAt(process, 20000.0).isEmpty());
    assertFalse(compressor.isSpeedExtrapolated());
  }
}
