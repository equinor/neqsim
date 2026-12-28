package neqsim.process.equipment.flare.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the pressure a flare tip needs when its exit is narrower than the stack, and how it reaches the relief valves
 * of a {@link FlareHeaderNetwork}. The network is an invented case: 50 kg/s from one relief valve through a 250 m
 * header and a 70 m stack.
 *
 * @author ESOL
 * @version 1.0
 */
class FlareTipExitPressureTest {
  private static final double ATMOSPHERE = 1.01325;
  private static final double STACK_DIAMETER = 0.59;
  private static final double FLOW = 50.0;
  private static final double ALLOWABLE_BACK_PRESSURE = 2.5;

  /**
   * Creates the relief gas.
   *
   * @return fluid with a mixing rule
   */
  private static SystemInterface gas() {
    SystemInterface fluid = new SystemSrkEos(303.15, 10.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Solves the network with a given tip.
   *
   * @param tip tip node named "tip"
   * @param flowKgPerS relief flow, kg/s
   * @return solved network
   */
  private static FlareHeaderNetwork solve(FlareNetworkNode tip, double flowKgPerS) {
    FlareHeaderNetwork network = new FlareHeaderNetwork("invented flare");
    network.addSource(new FlareNetworkSource("PSV", "outlet", gas(), 25.0, 313.15, flowKgPerS)
        .setAllowableBackPressure(ALLOWABLE_BACK_PRESSURE));
    network.addPipe(new FlareNetworkPipe("header", "outlet", "base", STACK_DIAMETER, 250.0));
    network.addPipe(new FlareNetworkPipe("stack", "base", "tip", STACK_DIAMETER, 70.0).setElevationChange(65.0));
    network.addNode(tip);
    network.run();
    return network;
  }

  /**
   * Solves the network with an open tip of a given exit diameter.
   *
   * @param exitDiameter inside diameter of the tip exit, m
   * @return solved network
   */
  private static FlareHeaderNetwork solve(double exitDiameter) {
    return solve(FlareNetworkNode.tip("tip").setExitDiameter(exitDiameter), FLOW);
  }

  /**
   * Returns the back pressure of the relief valve.
   *
   * @param network solved network
   * @return static back pressure, bara
   */
  private static double backPressure(FlareHeaderNetwork network) {
    return network.getSource("PSV").getBackPressure();
  }

  /**
   * An exit as wide as the stack, or wider, gives the result of an open pipe end: no pressure recovery is credited.
   */
  @Test
  void exitThatDoesNotNarrowTheFlowChangesNothing() {
    double open = backPressure(solve(FlareNetworkNode.tip("tip"), FLOW));
    assertEquals(open, backPressure(solve(STACK_DIAMETER)), 1.0e-9);
    assertEquals(open, backPressure(solve(0.80)), 1.0e-9);
    assertEquals(open, backPressure(solve(STACK_DIAMETER - 1.0e-6)), 1.0e-4, "no jump at the stack diameter");
  }

  /**
   * The back pressure follows a hand calculation of a loss-free nozzle (k = 1.27) from the stack to the exit, and a
   * limit that is exceeded names the source.
   */
  @Test
  void narrowExitRaisesTheBackPressure() {
    double[] diameters = {0.45, 0.35, 0.30, 0.25};
    double[] expected = {2.5, 3.5, 4.6, 6.3};
    double previous = backPressure(solve(STACK_DIAMETER));
    for (int i = 0; i < diameters.length; i++) {
      FlareHeaderNetwork network = solve(diameters[i]);
      double back = backPressure(network);
      assertEquals(expected[i], back, 0.05 * expected[i], "exit " + diameters[i] + " m");
      assertTrue(back > previous, "back pressure rises when the exit gets narrower");
      previous = back;
      assertEquals(1.0, network.getTipExitMach(), 1.0e-6);
      double exitArea = 0.25 * Math.PI * diameters[i] * diameters[i];
      double exitDensity = sourceStream().density(network.getTipExitPressure() * 1.0e5);
      double exitTotal = network.getTipExitPressure()
          + 1.0e-5 * FlareCompressibleFlow.dynamicPressure(FLOW, exitArea, exitDensity);
      assertTrue(network.getPipe("stack").getOutletTotalPressure() > exitTotal,
          "total pressure falls from the stack to the exit");
    }
    String violations = solve(0.35).getLimitViolations().toString();
    assertTrue(violations.contains("Source PSV: back pressure"), violations);
  }

  /**
   * Creates the tabulated gas stream of the relief valve.
   *
   * @return gas stream
   */
  private static FlareGasStream sourceStream() {
    FlareGasStream stream = FlareGasStream.atConditions(gas(), 25.0, 313.15);
    stream.tabulate(0.5 * ATMOSPHERE, 25.0, 24);
    return stream;
  }

  /**
   * The nozzle agrees with the perfect-gas relation between flow and stagnation pressure of a sonic nozzle. It is on
   * the high side by up to 7 %, because the exit has the temperature of the gas at rest in this model and not the lower
   * temperature of the moving gas.
   */
  @Test
  void sonicNozzleAgainstPerfectGas() {
    FlareGasStream stream = sourceStream();
    double exitFlux = 520.0;
    double sonic = stream.chokePressure(exitFlux);
    double stagnation = FlareCompressibleFlow.nozzleInletPressure(stream, 1.0e-3 * exitFlux, exitFlux, sonic);
    double density = stream.density(sonic);
    double k = density * Math.pow(stream.soundSpeed(sonic), 2.0) / sonic;
    double gasConstantTimesTemperature = stagnation / stream.density(stagnation);
    double perfectGas = exitFlux * Math.sqrt(gasConstantTimesTemperature / k)
        * Math.pow(0.5 * (k + 1.0), (k + 1.0) / (2.0 * (k - 1.0)));
    assertTrue(stagnation > perfectGas && stagnation < 1.07 * perfectGas, stagnation + " against " + perfectGas);
  }

  /**
   * In a slow flow the density is constant and the nozzle follows Bernoulli's equation.
   */
  @Test
  void slowNozzleFollowsBernoulli() {
    FlareGasStream stream = sourceStream();
    double exitPa = ATMOSPHERE * 1.0e5;
    double pipeFlux = 5.0;
    double exitFlux = 20.0;
    double bernoulli = (exitFlux * exitFlux - pipeFlux * pipeFlux) / (2.0 * stream.density(exitPa));
    double rise = FlareCompressibleFlow.nozzleInletPressure(stream, pipeFlux, exitFlux, exitPa) - exitPa;
    assertEquals(bernoulli, rise, 0.01 * bernoulli);
    assertEquals(exitPa, FlareCompressibleFlow.nozzleInletPressure(stream, exitFlux, exitFlux, exitPa), 0.0);
    assertEquals(exitPa, FlareCompressibleFlow.nozzleInletPressure(stream, 2.0 * exitFlux, exitFlux, exitPa), 0.0);
  }

  /**
   * The nozzle has a solution right up to a sonic pipe of the same area, where the subsonic and the supersonic root
   * meet, and its pressure falls steadily towards the exit pressure.
   */
  @Test
  void nozzleIsContinuousUpToASonicPipe() {
    FlareGasStream stream = sourceStream();
    double exitFlux = 520.0;
    double sonic = stream.chokePressure(exitFlux);
    double previous = Double.MAX_VALUE;
    for (double ratio : new double[] {0.1, 0.5, 0.9, 0.99, 0.999, 0.99999, 0.9999999, 1.0}) {
      double p = FlareCompressibleFlow.nozzleInletPressure(stream, ratio * exitFlux, exitFlux, sonic);
      assertTrue(p >= sonic && p < previous, "ratio " + ratio + ": " + p);
      previous = p;
    }
    assertEquals(sonic, previous, 0.0);
  }

  /**
   * A loss coefficient of the tip comes on top of the acceleration to the exit.
   */
  @Test
  void lossCoefficientIsAddedToTheNozzle() {
    FlareNetworkPipe lossFree = solve(0.35).getPipe("stack");
    FlareNetworkPipe withLoss = solve(FlareNetworkNode.tip("tip", 2.0).setExitDiameter(0.35), FLOW).getPipe("stack");
    double dynamic = 0.5e-5 * withLoss.getOutletRhoV2();
    assertEquals(lossFree.getOutletPressure() + 2.0 * dynamic, withLoss.getOutletPressure(), 1.0e-6);
  }

  /**
   * A vendor curve is used as given, with a warning if it gives less than a sonic exit of the given diameter needs.
   */
  @Test
  void vendorCurveIsCheckedAgainstTheSonicExit() {
    double[] flows = {0.0, 360000.0};
    FlareHeaderNetwork low = solve(
        FlareNetworkNode.tip("tip", flows, new double[] {0.0, 1.0}, 288.15).setExitDiameter(0.35), FLOW);
    assertTrue(low.getPipe("stack").getOutletPressure() < 1.6, "the curve is used");
    assertTrue(low.getWarnings().toString().contains("the vendor curve gives"), low.getWarnings().toString());

    FlareHeaderNetwork enough = solve(
        FlareNetworkNode.tip("tip", flows, new double[] {0.0, 6.0}, 288.15).setExitDiameter(0.35), FLOW);
    assertTrue(enough.getPipe("stack").getOutletPressure() > 3.1);
    assertFalse(enough.getWarnings().toString().contains("the vendor curve gives"), enough.getWarnings().toString());
  }

  /**
   * The highest flow that meets the back-pressure limit falls with the exit diameter.
   */
  @Test
  void maximumFlowFallsWithTheExitDiameter() {
    double wide = solve(STACK_DIAMETER).findMaximumSourceFlow(Arrays.asList("PSV"), 1.0, 200.0, 0.01);
    FlareHeaderNetwork network = solve(0.35);
    double narrow = network.findMaximumSourceFlow(Arrays.asList("PSV"), 1.0, 200.0, 0.01);
    assertTrue(narrow < 0.7 * wide, narrow + " against " + wide);
    assertEquals(ALLOWABLE_BACK_PRESSURE, backPressure(network), 0.01);
  }

  /**
   * A stack that is choked at its end is reported as choked, also when a tip exit of the same diameter is given.
   */
  @Test
  void chokedStackIsReportedWithAndWithoutExitDiameter() {
    FlareHeaderNetwork open = solve(FlareNetworkNode.tip("tip"), 120.0);
    FlareHeaderNetwork withExit = solve(FlareNetworkNode.tip("tip").setExitDiameter(STACK_DIAMETER), 120.0);
    assertTrue(open.getPipe("stack").isChoked());
    assertTrue(withExit.getPipe("stack").isChoked());
    assertEquals(backPressure(open), backPressure(withExit), 1.0e-9);
  }

  /**
   * An exit far too small for the flow gives finite pressures that keep rising, and a warning that the valve cannot
   * relieve, instead of values extrapolated beyond the property table.
   */
  @Test
  void exitThatCannotPassTheFlowIsReported() {
    double previous = 0.0;
    for (double diameter : new double[] {0.10, 0.05, 0.005}) {
      FlareHeaderNetwork network = solve(diameter);
      double back = backPressure(network);
      assertTrue(back > previous && !Double.isInfinite(back), "exit " + diameter + " m: " + back);
      previous = back;
      assertEquals(1.0, network.getTipExitMach(), 1.0e-6);
      assertTrue(network.getWarnings().toString().contains("cannot relieve"), network.getWarnings().toString());
    }
  }

  /**
   * Pipes that end in the same tip share its exit: two equal lines give the exit pressure of the whole flow.
   */
  @Test
  void twoStacksShareTheExit() {
    FlareHeaderNetwork network = new FlareHeaderNetwork("two lines");
    for (String line : new String[] {"A", "B"}) {
      network.addSource(new FlareNetworkSource("PSV " + line, "outlet " + line, gas(), 25.0, 313.15, 0.5 * FLOW));
      network.addPipe(new FlareNetworkPipe("line " + line, "outlet " + line, "tip", STACK_DIAMETER, 70.0));
    }
    network.addNode(FlareNetworkNode.tip("tip").setExitDiameter(0.35));
    network.run();
    assertEquals(solve(0.35).getTipExitPressure(), network.getTipExitPressure(), 1.0e-6);
    double endOfLine = network.getPipe("line A").getOutletPressure();
    assertEquals(endOfLine, network.getPipe("line B").getOutletPressure(), 1.0e-9);
    assertTrue(endOfLine > 1.7 * network.getTipExitPressure(), "end of line " + endOfLine);
  }

  /**
   * The exit pressure is reported: not a number without an exit diameter, atmospheric for a subsonic exit or no flow,
   * and sonic above that. It is part of the JSON report and of a transient checkpoint.
   */
  @Test
  void exitPressureIsReported() {
    FlareHeaderNetwork open = solve(FlareNetworkNode.tip("tip"), FLOW);
    assertTrue(Double.isNaN(open.getTipExitPressure()));
    assertFalse(JsonParser.parseString(open.toJson()).getAsJsonObject().has("tipExitPressure_bara"));
    assertEquals(ATMOSPHERE, solve(0.55).getTipExitPressure(), 1.0e-12);

    FlareHeaderNetwork network = solve(0.35);
    double sonic = network.getTipExitPressure();
    assertEquals(1.72, sonic, 0.01);
    JsonObject report = JsonParser.parseString(network.toJson()).getAsJsonObject();
    assertEquals(sonic, report.get("tipExitPressure_bara").getAsDouble(), 1.0e-12);

    FlareHeaderNetwork.TransientState checkpoint = network.captureTransientState();
    network.getSource("PSV").setMassFlow(0.0);
    network.run();
    assertEquals(ATMOSPHERE, network.getTipExitPressure(), 1.0e-12);
    assertEquals(ATMOSPHERE, backPressure(network), 1.0e-9);
    network.restoreTransientState(checkpoint);
    assertEquals(sonic, network.getTipExitPressure(), 0.0);
  }
}
