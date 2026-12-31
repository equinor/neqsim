package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests {@link AdiabaticPipe} when the fluid has more than one phase, and that one-phase results are unchanged.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class AdiabaticPipeTwoPhaseTest {
  private static final String[] GAS_AND_OIL = {"methane=0.70", "ethane=0.08", "propane=0.05", "n-heptane=0.17"};
  private static final String[] GAS = {"methane=0.9", "ethane=0.1"};
  private static final String[] OIL = {"n-heptane=0.5", "nC10=0.5"};

  /**
   * Creates a solved feed stream.
   *
   * @param components component names with mole fractions, such as {@code methane=0.9}
   * @param flowRate flow in kg/hr
   * @param pressure pressure in bara
   * @param temperature temperature in Celsius
   * @return solved stream
   */
  private static Stream feed(String[] components, double flowRate, double pressure, double temperature) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperature, pressure);
    for (String component : components) {
      String[] nameAndFraction = component.split("=");
      fluid.addComponent(nameAndFraction[0], Double.parseDouble(nameAndFraction[1]));
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(flowRate, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Creates a one-phase pipe model that is not run.
   *
   * @param feed inlet stream
   * @param length length in m
   * @param rise outlet elevation minus inlet elevation in m
   * @return pipe with 0.3 m diameter
   */
  private static AdiabaticPipe pipe(Stream feed, double length, double rise) {
    AdiabaticPipe pipe = new AdiabaticPipe("line", feed);
    pipe.setLength(length);
    pipe.setDiameter(0.3);
    pipe.setPipeWallRoughness(5.0e-5);
    pipe.setOutletElevation(rise);
    return pipe;
  }

  /**
   * Solves the same pipe with Beggs and Brill.
   *
   * @param feed inlet stream
   * @param length length in m
   * @param rise outlet elevation minus inlet elevation in m
   * @return outlet pressure in bara
   */
  private static double beggsAndBrillOutlet(Stream feed, double length, double rise) {
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("reference", feed);
    pipe.setLength(length);
    pipe.setDiameter(0.3);
    pipe.setPipeWallRoughness(5.0e-5);
    pipe.setElevation(rise);
    pipe.setNumberOfIncrements(50);
    pipe.run();
    return pipe.getOutletStream().getPressure();
  }

  /**
   * Gets the issues of a process with one pipe.
   *
   * @param feed inlet stream
   * @param pipe pipe to solve
   * @return issues from the check of one-phase pipe models
   */
  private static List<ProcessValidator.ValidationIssue> issues(Stream feed, AdiabaticPipe pipe) {
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(pipe);
    process.run();
    return ProcessValidator.singlePhasePipeIssues(process);
  }

  @Test
  void liquidCountsInThePressureDropOfGasAndOil() {
    for (double flowRate : new double[] {1.0e5, 2.0e5, 3.0e5}) {
      Stream feed = feed(GAS_AND_OIL, flowRate, 60.0, 50.0);
      AdiabaticPipe pipe = pipe(feed, 5000.0, 0.0);
      pipe.run();
      double drop = 60.0 - pipe.getOutletStream().getPressure();
      double referenceDrop = 60.0 - beggsAndBrillOutlet(feed, 5000.0, 0.0);
      // Gas alone gave 20 to 26 % of the reference. Equal velocity of gas and oil still gives a too low drop.
      assertTrue(drop > 0.5 * referenceDrop && drop < referenceDrop,
          "drop " + drop + " reference " + referenceDrop + " at " + flowRate);
    }
  }

  @Test
  void gasAndOilIsReportedAsAnError() {
    Stream feed = feed(GAS_AND_OIL, 2.0e5, 60.0, 50.0);
    AdiabaticPipe pipe = pipe(feed, 5000.0, 0.0);
    List<ProcessValidator.ValidationIssue> found = issues(feed, pipe);
    assertEquals(1, found.size());
    assertEquals(ProcessValidator.Severity.ERROR, found.get(0).severity);
    assertEquals("line", found.get(0).location);
    assertTrue(found.get(0).message.contains("10.7 vol% liquid at the inlet"), found.get(0).message);
    assertTrue(found.get(0).message.contains("PipeBeggsAndBrills"));
    assertEquals(0.107, found.get(0).value, 0.001);
  }

  @Test
  void onePhaseResultsAreUnchangedAndGiveNoIssue() {
    Stream gasFeed = feed(GAS, 2.0e5, 60.0, 50.0);
    AdiabaticPipe gasPipe = pipe(gasFeed, 5000.0, 0.0);
    assertTrue(issues(gasFeed, gasPipe).isEmpty());
    assertEquals(40.1317, gasPipe.getOutletStream().getPressure(), 1.0e-3);

    Stream oilFeed = feed(OIL, 2.0e5, 60.0, 50.0);
    AdiabaticPipe oilPipe = pipe(oilFeed, 5000.0, 0.0);
    assertTrue(issues(oilFeed, oilPipe).isEmpty());
    assertEquals(58.9035, oilPipe.getOutletStream().getPressure(), 1.0e-3);
    assertEquals("", oilPipe.getSinglePhaseModelWarning());
  }

  @Test
  void oilAndWaterWithoutGasIsOneLiquidMixture() {
    Stream feed = feed(new String[] {"nC10=0.3", "water=0.7"}, 2.0e5, 60.0, 40.0);
    assertEquals(2, feed.getFluid().getNumberOfPhases());
    AdiabaticPipe pipe = pipe(feed, 5000.0, 0.0);
    assertTrue(issues(feed, pipe).isEmpty());
    assertEquals(beggsAndBrillOutlet(feed, 5000.0, 0.0), pipe.getOutletStream().getPressure(), 0.01);
  }

  @Test
  void gasThatFormsLiquidAlongThePipeIsReported() {
    Stream feed = feed(new String[] {"methane=0.85", "ethane=0.08", "propane=0.05", "n-butane=0.02"}, 1.0e5, 60.0,
        50.0);
    assertEquals(1, feed.getFluid().getNumberOfPhases());
    AdiabaticPipe pipe = pipe(feed, 2000.0, 0.0);
    pipe.setOutletTemperature(273.15 - 30.0);
    List<ProcessValidator.ValidationIssue> found = issues(feed, pipe);
    assertEquals(1, found.size());
    assertTrue(found.get(0).message.contains("0 vol% liquid at the inlet"), found.get(0).message);
  }

  @Test
  void adiabaticPropaneFlashesPartiallyAndIsReported() {
    Stream feed = feed(new String[] {"propane=1.0"}, 2.0e5, 14.0, 35.0);
    AdiabaticPipe pipe = pipe(feed, 14000.0, 0.0);
    List<ProcessValidator.ValidationIssue> found = issues(feed, pipe);
    assertEquals(1, found.size());
    assertEquals(2, pipe.getOutletStream().getFluid().getNumberOfPhases());
    assertTrue(pipe.getOutletStream().getTemperature() < feed.getTemperature());
    assertEquals(0.331826, found.get(0).value, 1.0e-5);
  }

  @Test
  void liquidThatBoilsCompletelyIsReported() {
    Stream feed = feed(new String[] {"propane=1.0"}, 2.0e5, 14.0, 35.0);
    AdiabaticPipe pipe = pipe(feed, 14000.0, 0.0);
    // Holding the inlet temperature supplies the heat needed for complete vaporization.
    pipe.setEnergyBalanceEnabled(false);
    List<ProcessValidator.ValidationIssue> found = issues(feed, pipe);
    assertEquals(1, found.size());
    assertEquals(1.0, found.get(0).value, 0.0);
  }

  @Test
  void denseCarbonDioxideIsOnePhase() {
    Stream feed = feed(new String[] {"CO2=1.0"}, 3.0e5, 120.0, 35.0);
    AdiabaticPipe pipe = pipe(feed, 20000.0, 0.0);
    assertTrue(issues(feed, pipe).isEmpty());
  }

  @Test
  void traceOfLiquidIsOnlyAWarning() {
    Stream feed = feed(new String[] {"methane=0.9990", "nC10=0.0010"}, 5.0e4, 60.0, 30.0);
    assertEquals(2, feed.getFluid().getNumberOfPhases());
    List<ProcessValidator.ValidationIssue> found = issues(feed, pipe(feed, 1000.0, 0.0));
    assertEquals(1, found.size());
    assertTrue(found.get(0).value < AdiabaticPipe.TRACE_PHASE_VOLUME_FRACTION, "liquid " + found.get(0).value);
    assertEquals(ProcessValidator.Severity.WARNING, found.get(0).severity);
  }

  @Test
  void flowFromTwoPressuresAgreesWithTheForwardResult() {
    AdiabaticPipe forward = pipe(feed(GAS_AND_OIL, 2.0e5, 60.0, 50.0), 5000.0, 0.0);
    forward.run();

    Stream feed = feed(GAS_AND_OIL, 1.0e5, 60.0, 50.0);
    AdiabaticPipe reverse = pipe(feed, 5000.0, 0.0);
    reverse.setOutletPressure(forward.getOutletStream().getPressure());
    List<ProcessValidator.ValidationIssue> found = issues(feed, reverse);
    assertEquals(2.0e5, reverse.getOutletStream().getFlowRate("kg/hr"), 2.0e3);
    assertEquals(2.0e5, feed.getFlowRate("kg/hr"), 2.0e3);
    assertEquals(1, found.size());
    assertEquals(0.107, found.get(0).value, 0.001);
  }

  @Test
  void flowFromTwoPressuresKeepsOnePhaseWithoutIssue() {
    Stream feed = feed(GAS, 1.0e5, 60.0, 50.0);
    AdiabaticPipe pipe = pipe(feed, 5000.0, 0.0);
    pipe.setOutletPressure(40.1317);
    assertTrue(issues(feed, pipe).isEmpty());
    assertEquals(1, feed.getFluid().getNumberOfPhases());
    assertEquals(202639.0, pipe.getOutletStream().getFlowRate("kg/hr"), 100.0);
  }

  @Test
  void pipeWithNoPressureLeftStopsWithAdvice() {
    AdiabaticPipe mixture = pipe(feed(GAS_AND_OIL, 8.0e5, 60.0, 50.0), 5000.0, 0.0);
    IllegalStateException failure = assertThrows(IllegalStateException.class, mixture::run);
    assertTrue(failure.getMessage().contains("larger diameter"), failure.getMessage());

    // The liquid equation gave -31 bara here without an error.
    AdiabaticPipe liquid = pipe(feed(OIL, 2.0e6, 60.0, 50.0), 5000.0, 0.0);
    assertThrows(IllegalStateException.class, liquid::run);

    AdiabaticPipe gas = pipe(feed(GAS, 8.0e5, 60.0, 50.0), 5000.0, 0.0);
    assertThrows(IllegalStateException.class, gas::run);
  }

  @Test
  void closedInGasAndOilKeepsTheInletPressure() {
    AdiabaticPipe closed = pipe(feed(GAS_AND_OIL, 0.0, 60.0, 50.0), 5000.0, 0.0);
    closed.run();
    assertEquals(60.0, closed.getOutletStream().getPressure(), 1.0e-9);
    assertEquals(0.0, closed.getVelocity(), 0.0);

    AdiabaticPipe nearlyClosed = pipe(feed(GAS_AND_OIL, 1.0e-6, 60.0, 50.0), 5000.0, 0.0);
    nearlyClosed.run();
    assertEquals(60.0, nearlyClosed.getOutletStream().getPressure(), 1.0e-6);
  }

  @Test
  void mixtureModelGivesTheOnePhaseEquations() {
    double area = Math.PI / 4.0 * 0.3 * 0.3;
    SystemInterface gas = feed(GAS, 2.0e5, 60.0, 50.0).getFluid().clone();
    gas.initProperties();
    double gasFlux = 2.0e5 / 3600.0 / area;
    double gasDensity = gas.getPhase(0).getPhysicalProperties().getDensity();
    // P1^2 - P2^2 = f L/D G^2 P1/rho1, for a loss of about 40 %
    double exact = Math.sqrt(60.0e5 * 60.0e5 - 0.0117 * 5000.0 / 0.3 * gasFlux * gasFlux * 60.0e5 / gasDensity);
    double integrated = new HomogeneousPipeFlow(gas).getOutletPressure(60.0e5, 0.0117, 5000.0, 0.3, area, 0.0);
    assertTrue(exact < 45.0e5, "loss is large enough: " + exact);
    assertEquals(exact, integrated, 1.0e-4 * exact);

    SystemInterface oil = feed(OIL, 2.0e5, 60.0, 50.0).getFluid().clone();
    oil.initProperties();
    double oilDensity = oil.getPhase(0).getPhysicalProperties().getDensity();
    double oilFlux = 2.0e5 / 3600.0 / area;
    double darcy = 60.0e5 - 0.015 * 5000.0 / 0.3 * oilFlux * oilFlux / oilDensity / 2.0 - oilDensity * 9.80665 * 100.0;
    assertEquals(darcy, new HomogeneousPipeFlow(oil).getOutletPressure(60.0e5, 0.015, 5000.0, 0.3, area, 100.0), 10.0);
  }

  @Test
  void elevationChangesTheMixturePressureInTheRightDirection() {
    Stream feed = feed(GAS_AND_OIL, 1.0e5, 60.0, 50.0);
    AdiabaticPipe up = pipe(feed, 1000.0, 300.0);
    AdiabaticPipe flat = pipe(feed, 1000.0, 0.0);
    AdiabaticPipe down = pipe(feed, 1000.0, -300.0);
    up.run();
    flat.run();
    down.run();
    assertTrue(up.getOutletStream().getPressure() < flat.getOutletStream().getPressure() - 2.0);
    assertTrue(down.getOutletStream().getPressure() > flat.getOutletStream().getPressure() + 2.0);
    assertFalse(up.getSinglePhaseModelWarning().isEmpty());
  }
}
