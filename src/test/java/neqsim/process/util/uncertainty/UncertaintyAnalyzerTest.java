package neqsim.process.util.uncertainty;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.measurementdevice.TemperatureTransmitter;
import neqsim.process.measurementdevice.vfm.UncertaintyBounds;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.uncertainty.UncertaintyAnalyzer.InputUncertainty;
import neqsim.process.util.uncertainty.UncertaintyAnalyzer.InputUncertainty.DistributionType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link UncertaintyAnalyzer} with a compressor from 30 to 90 bara. The reference values come from separate
 * runs of the same process with changed inputs.
 *
 * @author ESOL
 * @version 1.0
 */
class UncertaintyAnalyzerTest {
  /** Change of the outlet temperature in K for a standard deviation of 1 bar in the inlet pressure. */
  private static final double KELVIN_FOR_ONE_BAR = 3.333;
  /** Process with the feed, the compressor and two transmitters. */
  private ProcessSystem process;
  /** Feed to the compressor. */
  private Stream feed;
  /** Compressor with outlet pressure 90 bara. */
  private Compressor compressor;

  /** Builds and runs the process. */
  @BeforeEach
  void buildProcess() {
    SystemInterface gas = new SystemSrkEos(303.15, 30.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    feed = new Stream("feed", gas);
    feed.setFlowRate(10000.0, "kg/hr");
    feed.setTemperature(30.0, "C");
    feed.setPressure(30.0, "bara");
    compressor = new Compressor("comp", feed);
    compressor.setOutletPressure(90.0);
    compressor.setIsentropicEfficiency(0.75);
    process = new ProcessSystem();
    process.add(feed);
    process.add(compressor);
    process.add(new PressureTransmitter("PT-in", feed));
    process.add(new TemperatureTransmitter("TT-out", compressor.getOutletStream()));
    process.run();
  }

  /**
   * Runs the process with another feed and reads the outlet temperature. This does not use the analyzer.
   *
   * @param pressureBara feed pressure in bara
   * @param temperatureC feed temperature in degC
   * @return outlet temperature in K
   */
  private double outletTemperatureFor(double pressureBara, double temperatureC) {
    ProcessSystem copy = process.copy();
    Stream copiedFeed = (Stream) copy.getUnit("feed");
    copiedFeed.setPressure(pressureBara, "bara");
    copiedFeed.setTemperature(temperatureC, "C");
    copy.run();
    return copy.getMeasurementDevice("TT-out").getMeasuredValue();
  }

  /**
   * Creates an analyzer that watches the outlet temperature.
   *
   * @return analyzer with a fixed random seed
   */
  private UncertaintyAnalyzer analyzerForOutletTemperature() {
    UncertaintyAnalyzer analyzer = new UncertaintyAnalyzer(process);
    analyzer.addOutputVariable("TT-out");
    analyzer.setRandomSeed(1L);
    return analyzer;
  }

  /** One input: the linear result follows the slope from separate runs, and Monte Carlo agrees with it. */
  @Test
  void pressureUncertaintyReachesTheOutletTemperature() {
    double slope = (outletTemperatureFor(30.05, 30.0) - outletTemperatureFor(29.95, 30.0)) / 0.1;
    assertEquals(-KELVIN_FOR_ONE_BAR, slope, 0.005);

    UncertaintyAnalyzer analyzer = analyzerForOutletTemperature();
    analyzer.addInputUncertainty("feed.pressure", 1.0);
    UncertaintyResult linear = analyzer.analyzeAnalytical();
    UncertaintyResult monteCarlo = analyzer.analyzeMonteCarlo(500);

    assertEquals(409.09, linear.getUncertainty("TT-out").getMean(), 0.05);
    assertEquals("K", linear.getUncertainty("TT-out").getUnit());
    assertEquals(Math.abs(slope), linear.getUncertainty("TT-out").getStandardDeviation(), 0.005);
    assertEquals(slope, linear.getSensitivityMatrix().getSensitivity("TT-out", "feed.pressure"), 0.005);
    assertFalse(linear.meetsUncertaintyThreshold(0.001));

    assertEquals(KELVIN_FOR_ONE_BAR, monteCarlo.getUncertainty("TT-out").getStandardDeviation(),
        0.1 * KELVIN_FOR_ONE_BAR);
    assertEquals(500, monteCarlo.getMonteCarloSamples());
    assertEquals(0, monteCarlo.getFailedSamples());
  }

  /** The example in docs/integration/ai_platform_integration.md. */
  @Test
  void documentedExampleGivesTheDocumentedValues() {
    UncertaintyAnalyzer analyzer = new UncertaintyAnalyzer(process);
    analyzer.addInputUncertainty("feed.pressure", 1.0, "bara");
    analyzer.addInputUncertainty("feed.temperature", 2.0, "C");
    analyzer.addOutputVariable("TT-out");
    analyzer.addOutputVariable("comp.power");

    UncertaintyResult result = analyzer.analyzeAnalytical();
    double outletTemperature = result.getUncertainty("TT-out").getMean();
    double standardDeviation = result.getUncertainty("TT-out").getStandardDeviation();
    SensitivityMatrix sensitivities = result.getSensitivityMatrix();
    double kelvinPerBar = sensitivities.getSensitivity("TT-out", "feed.pressure");

    assertEquals(409.1, outletTemperature, 0.05);
    assertEquals(4.07, standardDeviation, 0.01);
    assertEquals(-3.33, kelvinPerBar, 0.005);
    assertEquals(compressor.getPower(), result.getUncertainty("comp.power").getMean(), 1.0);
    assertTrue(result.getUncertainty("comp.power").getStandardDeviation() > 0.0);

    InputUncertainty efficiency = new InputUncertainty("comp.isentropicEfficiency", 0.02, DistributionType.TRIANGULAR);
    analyzer.addInputUncertainty(efficiency);
    analyzer.setRandomSeed(1L);
    UncertaintyResult monteCarlo = analyzer.analyzeMonteCarlo(300);
    assertTrue(monteCarlo.getUncertainty("TT-out").getLower95() < monteCarlo.getUncertainty("TT-out").getUpper95());
    assertEquals(0, monteCarlo.getFailedSamples());
  }

  /** The result must not depend on the unit that the uncertainty is given in. */
  @Test
  void unitOfTheUncertaintyIsUsed() {
    double barInPsi = 14.503773773;
    UncertaintyAnalyzer analyzer = analyzerForOutletTemperature();
    analyzer.addInputUncertainty("feed.pressure", barInPsi, "psi");
    assertEquals(KELVIN_FOR_ONE_BAR, analyzer.analyzeAnalytical().getUncertainty("TT-out").getStandardDeviation(),
        0.005);
  }

  /**
   * Units that a variable ignores must be refused. The number would otherwise be used in the wrong unit.
   *
   * @param input address and unit, separated by a space
   */
  @ParameterizedTest
  @ValueSource(strings = {"comp.outletPressure psi", "comp.isentropicEfficiency %"})
  void ignoredUnitIsRefused(String input) {
    String[] addressAndUnit = input.split(" ");
    UncertaintyAnalyzer analyzer = analyzerForOutletTemperature();
    analyzer.addInputUncertainty(addressAndUnit[0], 1.0, addressAndUnit[1]);
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, analyzer::analyzeAnalytical);
    assertTrue(error.getMessage().contains("does not support the unit"), error.getMessage());
  }

  /** The given process must keep its inputs and results, also after an analysis with an error. */
  @Test
  void givenProcessIsNotChanged() {
    double outletTemperature = compressor.getOutletStream().getTemperature();
    UncertaintyAnalyzer analyzer = analyzerForOutletTemperature();
    analyzer.addInputUncertainty("feed.pressure", 1.0);
    analyzer.analyzeAnalytical();
    analyzer.analyzeMonteCarlo(5);
    analyzer.addInputUncertainty("comp.power", 1.0);
    assertThrows(IllegalStateException.class, analyzer::analyzeAnalytical);

    assertEquals(30.0, feed.getPressure("bara"), 0.0);
    assertEquals(303.15, feed.getTemperature(), 0.0);
    assertEquals(90.0, compressor.getOutletPressure(), 0.0);
    assertEquals(outletTemperature, compressor.getOutletStream().getTemperature(), 0.0);
  }

  /**
   * Names that do not exist, and measuring devices as input, must give an error with the name.
   *
   * @param input name of the input
   */
  @ParameterizedTest
  @ValueSource(strings = {"no such tag", "feed.colour", "PT-in"})
  void unknownInputIsRefused(String input) {
    UncertaintyAnalyzer analyzer = analyzerForOutletTemperature();
    analyzer.addInputUncertainty(input, 1.0);
    String name = input.substring(input.indexOf('.') + 1);
    assertTrue(assertThrows(IllegalArgumentException.class, analyzer::analyzeAnalytical).getMessage().contains(name));
    assertTrue(
        assertThrows(IllegalArgumentException.class, () -> analyzer.analyzeMonteCarlo(10)).getMessage().contains(name));
  }

  /** An output that does not exist must give an error with the name, and not NaN. */
  @Test
  void unknownOutputIsRefused() {
    UncertaintyAnalyzer analyzer = new UncertaintyAnalyzer(process);
    analyzer.addInputUncertainty("feed.pressure", 1.0);
    analyzer.addOutputVariable("TT-missing");
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, analyzer::analyzeAnalytical);
    assertTrue(error.getMessage().contains("TT-missing"), error.getMessage());
  }

  /**
   * A value that the process calculates is not an input. It must not be reported as an input without effect.
   *
   * @param input address of a calculated value
   */
  @ParameterizedTest
  @ValueSource(strings = {"comp.power", "comp.polytropicEfficiency"})
  void calculatedVariableIsRefusedAsInput(String input) {
    UncertaintyAnalyzer analyzer = analyzerForOutletTemperature();
    analyzer.addInputUncertainty(input, 0.01);
    assertTrue(assertThrows(IllegalStateException.class, analyzer::analyzeAnalytical).getMessage().contains(input));
    assertTrue(
        assertThrows(IllegalStateException.class, () -> analyzer.analyzeMonteCarlo(1000)).getMessage().contains(input));
  }

  /**
   * All distributions must have the input value as mean and the given standard deviation. The feed pressure is both
   * input and output here, so the result is the drawn distribution itself. A random walk would give a much wider one.
   *
   * @param distribution shape of the distribution
   */
  @ParameterizedTest
  @EnumSource(DistributionType.class)
  void drawnValuesHaveTheGivenMeanAndStandardDeviation(DistributionType distribution) {
    UncertaintyAnalyzer analyzer = new UncertaintyAnalyzer(process);
    analyzer.addInputUncertainty(new InputUncertainty("feed.pressure", 2.0, distribution));
    analyzer.addOutputVariable("feed.pressure");
    analyzer.setRandomSeed(7L);
    UncertaintyBounds drawn = analyzer.analyzeMonteCarlo(2000).getUncertainty("feed.pressure");
    assertEquals(30.0, drawn.getMean(), 0.2);
    assertEquals(2.0, drawn.getStandardDeviation(), 0.1);
  }

  /** An efficiency of 1 can only go down. The slope then comes from one side, and half the samples fail. */
  @Test
  void inputAtTheEndOfItsRange() {
    compressor.setIsentropicEfficiency(1.0);
    process.run();
    UncertaintyAnalyzer analyzer = analyzerForOutletTemperature();
    analyzer.addInputUncertainty("comp.isentropicEfficiency", 0.02);

    double slope = analyzer.analyzeAnalytical().getSensitivityMatrix().getSensitivity("TT-out",
        "comp.isentropicEfficiency");
    assertTrue(slope < -50.0 && slope > -80.0, "K per unit efficiency, was " + slope);

    UncertaintyResult monteCarlo = analyzer.analyzeMonteCarlo(100);
    assertEquals(100, monteCarlo.getMonteCarloSamples() + monteCarlo.getFailedSamples());
    assertTrue(monteCarlo.getFailedSamples() > 30, "failed samples, was " + monteCarlo.getFailedSamples());
    assertTrue(monteCarlo.getSummary().contains("Failed samples left out"));
  }

  /** Missing setup and invalid numbers must be refused. */
  @Test
  void invalidSetupIsRefused() {
    UncertaintyAnalyzer analyzer = analyzerForOutletTemperature();
    assertThrows(IllegalStateException.class, analyzer::analyzeAnalytical);
    assertThrows(IllegalArgumentException.class, () -> analyzer.addInputUncertainty("feed.pressure", -1.0));
    assertThrows(IllegalArgumentException.class, () -> analyzer.addInputUncertainty("feed.pressure", Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> analyzer.addInputUncertainty(" ", 1.0));

    analyzer.addInputUncertainty(new InputUncertainty("feed.temperature", 1.0, DistributionType.LOGNORMAL, "C"));
    assertThrows(IllegalArgumentException.class, () -> analyzer.analyzeMonteCarlo(1));
    feed.setTemperature(-10.0, "C");
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> analyzer.analyzeMonteCarlo(10));
    assertTrue(error.getMessage().contains("feed.temperature"), error.getMessage());
  }

  /** The relative uncertainty of an output with mean zero is not defined, so it does not meet a threshold. */
  @Test
  void outputWithMeanZeroDoesNotMeetTheThreshold() {
    UncertaintyResult uncertain = new UncertaintyResult(
        Collections.singletonMap("level error", new UncertaintyBounds(0.0, 1.0, "m")), 10, 0.0);
    assertFalse(uncertain.meetsUncertaintyThreshold(0.05));
    assertEquals(1, uncertain.getOutputsExceedingThreshold(0.05).size());

    UncertaintyResult certain = new UncertaintyResult(
        Collections.singletonMap("level error", new UncertaintyBounds(0.0, 0.0, "m")), 10, 0.0);
    assertTrue(certain.meetsUncertaintyThreshold(0.05));
  }
}
