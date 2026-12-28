package neqsim.process.equipment.flare.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.flare.Flare;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests {@link FlareHeaderNetwork}: hydraulics of small networks with known answers, checks of the network definition,
 * use as a unit operation in a {@link ProcessSystem} and transient calculations.
 *
 * @author ESOL
 * @version 1.0
 */
class FlareHeaderNetworkTest {
  private static final double ATMOSPHERE = 1.01325;

  /**
   * Creates a dry natural gas at relieving conditions.
   *
   * @return fluid with a mixing rule
   */
  private static SystemInterface gas() {
    SystemInterface fluid = new SystemSrkEos(320.0, 30.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.05);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Deterministic pressure-dependent valve used to benchmark the network fixed point independently of its solver.
   */
  private static final class PressureCoupledValve extends ThrottlingValve {
    private static final long serialVersionUID = 1L;
    private final double nominalFlowKgPerS;

    /**
     * Creates a valve with an explicit monotonic flow/back-pressure law.
     *
     * @param name valve name
     * @param inlet upstream stream
     * @param nominalFlowKgPerS flow at atmospheric outlet pressure, kg/s
     */
    private PressureCoupledValve(String name, Stream inlet, double nominalFlowKgPerS) {
      super(name, inlet);
      this.nominalFlowKgPerS = nominalFlowKgPerS;
      setOutletPressure(ATMOSPHERE, "bara");
    }

    /** {@inheritDoc} */
    @Override
    public void runTransient(double dt, UUID id) {
      double pressureRiseBara = Math.max(0.0, getOutletPressure() - ATMOSPHERE);
      double flowKgPerS = nominalFlowKgPerS / (1.0 + 0.15 * pressureRiseBara);
      getOutletStream().setPressure(getOutletPressure(), "bara");
      getOutletStream().setFlowRate(flowKgPerS, "kg/sec");
      getOutletStream().run(id);
    }
  }

  /**
   * Creates a one-source network for the pressure-dependent valve benchmark.
   *
   * @param valve connected valve
   * @return network with one tail pipe and open tip
   */
  private static FlareHeaderNetwork pressureCoupledNetwork(PressureCoupledValve valve) {
    FlareHeaderNetwork network = new FlareHeaderNetwork("coupled flare header");
    network.addSource(FlareNetworkSource.fromValve("BDV", "outlet", valve));
    network.addPipe(new FlareNetworkPipe("tail", "outlet", "tip", 0.22, 100.0));
    network.addNode(FlareNetworkNode.tip("tip"));
    network.setUpdateValveOutletPressure(true);
    return network;
  }

  /**
   * Creates a network of two safety valves with tail pipes joining in a tee, a header and an open tip.
   *
   * @param flowA flow of the first valve, kg/s
   * @param flowB flow of the second valve, kg/s
   * @return network
   */
  private static FlareHeaderNetwork twoValveNetwork(double flowA, double flowB) {
    FlareHeaderNetwork network = new FlareHeaderNetwork("flare header");
    network.addSource(new FlareNetworkSource("PSV-A", "outlet A", gas(), 30.0, 320.0, flowA));
    network.addSource(new FlareNetworkSource("PSV-B", "outlet B", gas(), 30.0, 320.0, flowB));
    network.addPipe(new FlareNetworkPipe("tail A", "outlet A", "tee", 0.3, 20.0));
    network.addPipe(new FlareNetworkPipe("tail B", "outlet B", "tee", 0.3, 20.0));
    network.addPipe(new FlareNetworkPipe("header", "tee", "tip", 0.3, 80.0));
    network.addNode(FlareNetworkNode.tee("tee", "tail B", 90.0));
    network.addNode(FlareNetworkNode.tip("tip"));
    return network;
  }

  /**
   * One source, one pipe and an open tip: the pipe ends at atmospheric pressure, the back pressure is the pipe inlet
   * pressure and the outlet temperature is on the isenthalp of the relieving conditions.
   */
  @Test
  void singlePipeToOpenTip() {
    FlareHeaderNetwork network = new FlareHeaderNetwork("vent");
    network.addSource(new FlareNetworkSource("PSV", "outlet", gas(), 30.0, 320.0, 6.0));
    network.addPipe(new FlareNetworkPipe("tail", "outlet", "tip", 0.3, 100.0));
    network.addNode(FlareNetworkNode.tip("tip"));
    assertTrue(network.validate().isEmpty());
    network.run();

    FlareNetworkPipe tail = network.getPipe("tail");
    FlareNetworkSource psv = network.getSource("PSV");
    assertTrue(network.isConverged());
    assertEquals(ATMOSPHERE, tail.getOutletPressure(), 1.0e-9);
    assertEquals(tail.getInletPressure(), psv.getBackPressure(), 1.0e-12);
    assertTrue(psv.getBackPressure() > ATMOSPHERE);
    assertEquals(6.0, tail.getMassFlow(), 1.0e-12);
    assertTrue(tail.getOutletMach() > tail.getInletMach(), "the gas accelerates as it expands");
    assertEquals(tail.getOutletDensity() * Math.pow(tail.getOutletVelocity(), 2), tail.getOutletRhoV2(), 1.0e-6);
    assertTrue(psv.getOutletTemperature() < 320.0 && psv.getOutletTemperature() > 290.0);
    assertEquals(psv.getOutletTemperature(), tail.getInletTemperature(), 1.0e-9);
    assertTrue(network.getWarnings().isEmpty(), network.getWarnings().toString());
    assertEquals(6.0, network.getOutletStream().getFlowRate("kg/sec"), 1.0e-6);
    assertEquals(ATMOSPHERE, network.getOutletStream().getPressure("bara"), 1.0e-9);
  }

  /**
   * In a combining tee the Gardel method relates the total pressure of each inlet leg to the total pressure of the
   * common leg; with equal static pressure the two tail pipes end at the same pressure.
   */
  @Test
  void combiningTeeLosses() {
    FlareHeaderNetwork network = twoValveNetwork(4.0, 4.0);
    network.run();
    FlareNetworkPipe header = network.getPipe("header");
    FlareNetworkPipe run = network.getPipe("tail A");
    FlareNetworkPipe branch = network.getPipe("tail B");
    double dynamic = 0.5 * header.getInletRhoV2() / 1.0e5;
    double flowRatio = branch.getOutletVelocity() / header.getInletVelocity();
    double kBranch = FlareFittingLosses.gardelCombiningBranch(flowRatio, 1.0, 0.5 * Math.PI, 0.0);
    double kRun = FlareFittingLosses.gardelCombiningRun(flowRatio, 1.0, 0.5 * Math.PI, 0.0);
    assertEquals(kBranch * dynamic, branch.getOutletTotalPressure() - header.getInletTotalPressure(), 1.0e-6);
    assertEquals(kRun * dynamic, run.getOutletTotalPressure() - header.getInletTotalPressure(), 1.0e-6);
    assertEquals(8.0, header.getMassFlow(), 1.0e-12);

    FlareHeaderNetwork equal = twoValveNetwork(4.0, 4.0);
    equal.addNode(FlareNetworkNode.tip("unused"));
    assertFalse(equal.validate().isEmpty(), "a declared node without pipes is reported");

    FlareHeaderNetwork simple = new FlareHeaderNetwork("equal static pressure");
    simple.addSource(new FlareNetworkSource("PSV-A", "outlet A", gas(), 30.0, 320.0, 4.0));
    simple.addSource(new FlareNetworkSource("PSV-B", "outlet B", gas(), 30.0, 320.0, 4.0));
    simple.addPipe(new FlareNetworkPipe("tail A", "outlet A", "tee", 0.3, 20.0));
    simple.addPipe(new FlareNetworkPipe("tail B", "outlet B", "tee", 0.3, 20.0));
    simple.addPipe(new FlareNetworkPipe("header", "tee", "tip", 0.3, 80.0));
    simple.addNode(
        FlareNetworkNode.tee("tee", "tail B", 90.0).setTeeMethod(FlareNetworkNode.TeeMethod.EQUAL_STATIC_PRESSURE));
    simple.addNode(FlareNetworkNode.tip("tip"));
    simple.run();
    assertEquals(simple.getPipe("header").getInletPressure(), simple.getPipe("tail A").getOutletPressure(), 1.0e-12);
    assertEquals(simple.getPipe("tail A").getOutletPressure(), simple.getPipe("tail B").getOutletPressure(), 1.0e-12);
  }

  /**
   * A header that divides into two parallel pipes: equal pipes share the flow equally; with one pipe longer it carries
   * less flow, and both routes give the same pressure at the dividing tee.
   */
  @Test
  void parallelHeadersShareTheFlow() {
    for (double length : new double[] {60.0, 240.0}) {
      FlareHeaderNetwork network = new FlareHeaderNetwork("loop");
      network.addSource(new FlareNetworkSource("PSV", "outlet", gas(), 30.0, 320.0, 10.0));
      network.addPipe(new FlareNetworkPipe("tail", "outlet", "split", 0.4, 10.0));
      network.addPipe(new FlareNetworkPipe("north", "split", "join", 0.3, 60.0));
      network.addPipe(new FlareNetworkPipe("south", "split", "join", 0.3, length));
      network.addPipe(new FlareNetworkPipe("stack", "join", "tip", 0.5, 30.0).setElevationChange(30.0));
      network.addNode(
          FlareNetworkNode.tee("split", "south", 90.0).setTeeMethod(FlareNetworkNode.TeeMethod.EQUAL_STATIC_PRESSURE));
      network.addNode(
          FlareNetworkNode.tee("join", "south", 90.0).setTeeMethod(FlareNetworkNode.TeeMethod.EQUAL_STATIC_PRESSURE));
      network.addNode(FlareNetworkNode.tip("tip"));
      network.run();
      assertTrue(network.isConverged());
      double south = network.getSplitFractions().get("split");
      assertEquals(10.0, network.getPipe("north").getMassFlow() + network.getPipe("south").getMassFlow(), 1.0e-9);
      assertEquals(network.getPipe("north").getInletPressure(), network.getPipe("south").getInletPressure(), 1.0e-6);
      if (length == 60.0) {
        assertEquals(0.5, south, 1.0e-6);
      } else {
        // Turbulent flow: the flow scales about with the inverse square root of the length, 1 to 2 here.
        assertEquals(1.0 / 3.0, south, 0.02);
      }
    }
  }

  /**
   * A pipe that is too small chokes: its outlet is at Mach 1 and above the pressure of the downstream node, and the
   * network says so.
   */
  @Test
  void undersizedPipeChokes() {
    FlareHeaderNetwork network = new FlareHeaderNetwork("choked");
    network.addSource(new FlareNetworkSource("PSV", "outlet", gas(), 30.0, 320.0, 20.0));
    network.addPipe(new FlareNetworkPipe("tail", "outlet", "swage", 0.15, 5.0));
    network.addPipe(new FlareNetworkPipe("header", "swage", "tip", 0.6, 50.0));
    network.addNode(FlareNetworkNode.tip("tip"));
    network.run();
    FlareNetworkPipe tail = network.getPipe("tail");
    assertTrue(tail.isChoked());
    assertEquals(1.0, tail.getOutletMach(), 1.0e-6);
    assertTrue(tail.getOutletPressure() > network.getPipe("header").getInletPressure());
    assertTrue(network.getWarnings().toString().contains("tail"), network.getWarnings().toString());
    assertFalse(network.getPipe("header").isChoked());
  }

  /**
   * A knock-out drum and a tip with a vendor curve: the last pipe ends at atmospheric pressure plus the curve value
   * scaled with temperature, and the drum pressure is above the inlet pressure of its outlet pipe.
   */
  @Test
  void knockOutDrumAndTipCurve() {
    FlareHeaderNetwork network = new FlareHeaderNetwork("drum and tip");
    network.addSource(new FlareNetworkSource("BDV", "outlet", gas(), 30.0, 320.0, 15.0));
    network.addPipe(new FlareNetworkPipe("header", "outlet", "drum", 0.4, 60.0).setFittingLoss(1.5, 30.0));
    network.addPipe(new FlareNetworkPipe("stack", "drum", "tip", 0.4, 40.0).setElevationChange(40.0));
    network.addNode(FlareNetworkNode.horizontalKnockOutDrum("drum", 3.0, 0.6));
    double referenceTemperature = 300.0;
    network.addNode(
        FlareNetworkNode.tip("tip", new double[] {0.0, 36000.0, 72000.0}, new double[] {0.0, 0.1, 0.4}, 300.0));
    network.run();
    FlareNetworkPipe stack = network.getPipe("stack");
    double curve = 0.1 + (54000.0 - 36000.0) / 36000.0 * 0.3;
    double temperature = stack.getStream().temperature(101325.0);
    assertEquals(ATMOSPHERE + curve * temperature / referenceTemperature, stack.getOutletPressure(), 1.0e-9);
    assertTrue(network.getPipe("header").getOutletPressure() > stack.getInletPressure(),
        "contraction loss from the drum into the stack");
    double vapourArea = FlareNetworkNode.horizontalKnockOutDrum("d", 3.0, 0.6).getVapourArea();
    assertTrue(vapourArea > 0.5 * Math.PI * 1.5 * 1.5 && vapourArea < Math.PI * 1.5 * 1.5);
    assertEquals(Math.PI * 1.5 * 1.5, FlareNetworkNode.verticalKnockOutDrum("d", 3.0).getVapourArea(), 1.0e-12);
    assertEquals(0.5 * Math.PI * 1.5 * 1.5, FlareNetworkNode.horizontalKnockOutDrum("d", 3.0, 1.5).getVapourArea(),
        1.0e-9);
  }

  /**
   * Problems in the network definition are reported with the action that removes them, and a network with problems is
   * not solved.
   */
  @Test
  void definitionProblemsAreReported() {
    FlareHeaderNetwork empty = new FlareHeaderNetwork("empty");
    assertFalse(empty.validateSetup().isValid());

    FlareHeaderNetwork noTip = new FlareHeaderNetwork("no tip");
    noTip.addSource(new FlareNetworkSource("PSV", "outlet", gas(), 30.0, 320.0, 6.0));
    noTip.addPipe(new FlareNetworkPipe("tail", "outlet", "end", 0.3, 100.0));
    assertTrue(noTip.validate().toString().contains("FlareNetworkNode.tip"), noTip.validate().toString());
    assertFalse(noTip.validateSetup().isValid());
    assertThrows(IllegalStateException.class, () -> noTip.run());

    FlareHeaderNetwork noTee = twoValveNetwork(4.0, 4.0);
    FlareHeaderNetwork undeclared = new FlareHeaderNetwork("undeclared tee");
    for (FlareNetworkSource source : noTee.getSources()) {
      undeclared.addSource(source);
    }
    for (FlareNetworkPipe pipe : noTee.getPipes()) {
      undeclared.addPipe(pipe);
    }
    undeclared.addNode(FlareNetworkNode.tip("tip"));
    assertTrue(undeclared.validate().toString().contains("FlareNetworkNode.tee"), undeclared.validate().toString());

    FlareHeaderNetwork circuit = new FlareHeaderNetwork("circuit");
    circuit.addSource(new FlareNetworkSource("PSV", "outlet", gas(), 30.0, 320.0, 6.0));
    circuit.addPipe(new FlareNetworkPipe("tail", "outlet", "a", 0.3, 10.0));
    circuit.addPipe(new FlareNetworkPipe("ab", "a", "b", 0.3, 10.0));
    circuit.addPipe(new FlareNetworkPipe("ba", "b", "a", 0.3, 10.0));
    circuit.addPipe(new FlareNetworkPipe("stack", "b", "tip", 0.3, 10.0));
    circuit.addNode(FlareNetworkNode.tee("a", "tail", 90.0));
    circuit.addNode(FlareNetworkNode.tee("b", "stack", 90.0));
    circuit.addNode(FlareNetworkNode.tip("tip"));
    circuit.setAutomaticFlowDirection(false);
    assertTrue(circuit.validate().toString().contains("closed circuit"), circuit.validate().toString());
    circuit.setAutomaticFlowDirection(true);
    assertTrue(circuit.validate().isEmpty(), "the pipe drawn against the flow is turned");
    circuit.run();
    assertTrue(circuit.isConverged());
    assertEquals(Arrays.asList("ba"), circuit.getReversedPipes());
    assertEquals("a", circuit.getPipe("ba").getInletNode());
    assertEquals("b", circuit.getPipe("ba").getOutletNode());
    assertEquals(3.0, circuit.getPipe("ba").getMassFlow(), 1.0e-6, "two equal parallel pipes share the flow");

    assertThrows(IllegalArgumentException.class, () -> new FlareNetworkPipe("p", "a", "b", 0.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> FlareNetworkNode.tee("t", "p", 180.0));
    assertThrows(IllegalStateException.class, () -> twoValveNetwork(1.0, 1.0).getWarnings());
  }

  /**
   * Limits on Mach number, momentum flux and back pressure are checked, and the highest common flow of a group of
   * sources that meets them is found.
   */
  @Test
  void limitsAndMaximumFlow() {
    FlareHeaderNetwork network = twoValveNetwork(6.0, 6.0);
    network.getPipe("header").setMachLimit(0.5).setRhoV2Limit(200000.0);
    network.getSource("PSV-A").setAllowableBackPressure(4.0);
    network.run();
    assertTrue(network.getMaxLimitUtilisation() > 1.0);
    assertFalse(network.getLimitViolations().isEmpty());
    assertEquals(network.getPipe("header").getOutletMach(), network.getMaxMach(), 1.0e-12);

    double flow = network.findMaximumSourceFlow(Arrays.asList("PSV-A", "PSV-B"), 0.5, 6.0, 0.001);
    assertTrue(flow > 0.5 && flow < 6.0);
    assertTrue(network.getLimitViolations().isEmpty(), network.getLimitViolations().toString());
    assertTrue(network.getMaxLimitUtilisation() > 0.995 && network.getMaxLimitUtilisation() <= 1.0);
    assertEquals(flow, network.getSource("PSV-B").getMassFlow(), 0.0);
    assertEquals(network.getMaxLimitUtilisation(),
        network.getCapacityConstraints().get(FlareHeaderNetwork.MACH_CONSTRAINT).getUtilization(), 1.0e-9);
    assertThrows(IllegalStateException.class,
        () -> network.findMaximumSourceFlow(Arrays.asList("PSV-A", "PSV-B"), 5.9, 6.0, 0.001));
  }

  /**
   * The Mach number of the gas leaving the tip follows from the exit diameter: equal to the Mach number at the end of
   * the stack when the exit has the stack diameter, sonic when the exit is too small, and checked against its limit.
   * The total back pressure of a source is its static back pressure plus the dynamic pressure in the tail pipe.
   */
  @Test
  void tipExitMachAndTotalBackPressure() {
    FlareHeaderNetwork network = new FlareHeaderNetwork("vent");
    network.addSource(new FlareNetworkSource("PSV", "outlet", gas(), 30.0, 320.0, 6.0));
    network.addPipe(new FlareNetworkPipe("tail", "outlet", "tip", 0.3, 100.0));
    FlareNetworkNode tip = network.addNode(FlareNetworkNode.tip("tip"));
    network.run();
    assertTrue(Double.isNaN(network.getTipExitMach()), "no exit diameter given");

    tip.setExitDiameter(0.3);
    network.run();
    FlareNetworkPipe tail = network.getPipe("tail");
    assertEquals(tail.getOutletMach(), network.getTipExitMach(), 1.0e-9);
    assertTrue(network.getLimitViolations().isEmpty());
    FlareNetworkSource psv = network.getSource("PSV");
    assertEquals(psv.getBackPressure() + 0.5e-5 * tail.getInletRhoV2(), psv.getTotalBackPressure(), 1.0e-9);

    tip.setExitDiameter(0.4).setExitMachLimit(0.5);
    network.run();
    double wide = network.getTipExitMach();
    assertEquals(tail.getOutletMach() * 0.09 / 0.16, wide, 1.0e-9, "Mach number follows the flow area");
    assertEquals(wide < 0.5, network.getLimitViolations().isEmpty());
    assertEquals(wide / 0.5, network.getMaxLimitUtilisation(), 1.0e-12);

    tip.setExitDiameter(0.1);
    network.run();
    assertEquals(1.0, network.getTipExitMach(), 1.0e-6, "the exit is choked");
    assertTrue(network.getWarnings().toString().contains("sonic at the tip exit"), network.getWarnings().toString());
    assertTrue(network.getLimitViolations().toString().contains("exit Mach"));
    assertTrue(JsonParser.parseString(network.toJson()).getAsJsonObject().has("tipExitMach"));
    assertThrows(IllegalStateException.class, () -> FlareNetworkNode.tee("t", "p", 90.0).setExitDiameter(0.3));
  }

  /**
   * The result report is valid JSON with one entry per source and pipe.
   */
  @Test
  void jsonReport() {
    FlareHeaderNetwork network = twoValveNetwork(4.0, 2.0);
    network.run();
    JsonObject json = JsonParser.parseString(network.toJson()).getAsJsonObject();
    assertEquals(2, json.getAsJsonArray("sources").size());
    assertEquals(3, json.getAsJsonArray("pipes").size());
    assertTrue(json.get("converged").getAsBoolean());
    JsonObject coupling = json.getAsJsonObject("valveCoupling");
    assertFalse(coupling.get("enabled").getAsBoolean());
    assertTrue(coupling.get("converged").getAsBoolean());
    assertEquals(1, coupling.get("iterations").getAsInt());
  }

  /**
   * The network runs in a process model: it reads the relief flow from a valve, feeds a flare, gives the valve its back
   * pressure and reports its limits as capacity constraints. With no flow it reports atmospheric pressure.
   */
  @Test
  void runsInProcessSystem() {
    SystemInterface fluid = gas();
    Stream relief = new Stream("relief gas", fluid);
    relief.setFlowRate(8.0, "kg/sec");
    relief.setPressure(30.0, "bara");
    relief.setTemperature(320.0, "K");
    ThrottlingValve valve = new ThrottlingValve("blowdown valve", relief);
    valve.setOutletPressure(2.0);

    FlareHeaderNetwork network = new FlareHeaderNetwork("flare header");
    network.addSource(FlareNetworkSource.fromValve("BDV", "outlet", valve));
    network.addPipe(new FlareNetworkPipe("tail", "outlet", "tip", 0.3, 100.0).setMachLimit(0.7));
    network.addNode(FlareNetworkNode.tip("tip"));
    network.setUpdateValveOutletPressure(true);
    Flare flare = new Flare("flare", network.getOutletStream());

    ProcessSystem process = new ProcessSystem();
    process.add(relief);
    process.add(valve);
    process.add(network);
    process.add(flare);
    process.run();

    FlareNetworkSource source = network.getSource("BDV");
    assertEquals(8.0, source.getMassFlow(), 1.0e-6);
    assertEquals(30.0, source.getUpstreamPressure(), 1.0e-9);
    assertTrue(source.getBackPressure() > ATMOSPHERE);
    assertEquals(source.getBackPressure(), valve.getOutletPressure(), 1.0e-9);
    assertEquals(1, network.getInletStreams().size());
    assertTrue(network.getInletStreams().get(0) == valve.getOutletStream());
    assertEquals(8.0, network.getOutletStream().getFlowRate("kg/sec"), 1.0e-6);
    assertTrue(flare.getHeatDuty("MW") > 100.0, "heat release " + flare.getHeatDuty("MW") + " MW");
    assertTrue(network.validateSetup().isValid());
    java.util.List<neqsim.process.equipment.ProcessEquipmentInterface> order = process.getTopologicalOrder();
    assertTrue(order.indexOf(valve) < order.indexOf(network) && order.indexOf(network) < order.indexOf(flare),
        "the process graph places the network between the valve and the flare");
    assertEquals(network.getPipe("tail").getMaxMach() / 0.7,
        network.getCapacityConstraints().get(FlareHeaderNetwork.MACH_CONSTRAINT).getUtilization(), 1.0e-9);

    assertTrue(process.getCapacityUtilizationSummary().containsKey("flare header"),
        process.getCapacityUtilizationSummary().toString());
    assertEquals(100.0 * network.getPipe("tail").getMaxMach() / 0.7,
        process.getCapacityUtilizationSummary().get("flare header"), 1.0e-6);
    assertEquals(FlareHeaderNetwork.MACH_CONSTRAINT, network.getBottleneckConstraint().getName());
    assertFalse(network.isCapacityExceeded());

    // A second pass: the valve now discharges at the back pressure and the network result does not change.
    double back = source.getBackPressure();
    process.run();
    assertEquals(back, source.getBackPressure(), 1.0e-6);
    assertEquals(back, valve.getOutletStream().getPressure("bara"), 1.0e-6);

    // A time step of the process model advances the clock of the network and keeps the peak values.
    process.setTimeStep(2.0);
    process.runTransient();
    assertEquals(2.0, network.getTime(), 1.0e-9);
    assertEquals(back, network.getPeakBackPressure("BDV"), 1.0e-6);

    relief.setFlowRate(0.0, "kg/sec");
    relief.run();
    valve.run();
    network.run();
    assertEquals(0.0, source.getMassFlow(), 0.0);
    assertEquals(ATMOSPHERE, network.getPipe("tail").getInletPressure(), 1.0e-9);
    assertEquals(ATMOSPHERE, valve.getOutletPressure(), 1.0e-9);
    assertEquals(0.0, network.getMaxMach(), 0.0);
  }

  /**
   * Same-step coupling reaches the same fixed point as independent repeated legacy process passes. The benchmark valve
   * uses the declared monotonic law m = 8 / (1 + 0.15 (p - p_atm)) kg/s.
   */
  @Test
  void valveCouplingMatchesRepeatedLegacyPasses() {
    Stream legacyInlet = new Stream("legacy inlet", gas());
    legacyInlet.setPressure(30.0, "bara");
    legacyInlet.setTemperature(320.0, "K");
    legacyInlet.setFlowRate(8.0, "kg/sec");
    legacyInlet.run();
    PressureCoupledValve legacyValve = new PressureCoupledValve("legacy valve", legacyInlet, 8.0);
    legacyValve.runTransient(0.0, UUID.randomUUID());
    FlareHeaderNetwork legacy = pressureCoupledNetwork(legacyValve);
    for (int pass = 0; pass < 30; pass++) {
      legacyValve.runTransient(0.0, UUID.randomUUID());
      legacy.run(UUID.randomUUID());
    }

    Stream coupledInlet = new Stream("coupled inlet", gas());
    coupledInlet.setPressure(30.0, "bara");
    coupledInlet.setTemperature(320.0, "K");
    coupledInlet.setFlowRate(8.0, "kg/sec");
    coupledInlet.run();
    PressureCoupledValve coupledValve = new PressureCoupledValve("coupled valve", coupledInlet, 8.0);
    coupledValve.runTransient(0.0, UUID.randomUUID());
    FlareHeaderNetwork coupled = pressureCoupledNetwork(coupledValve);
    coupled.setValveCouplingIterationPolicy(25, 1.0e-8, 1.0e-8, 1.0e-8);
    UUID physicalStep = UUID.randomUUID();
    coupled.run(physicalStep);

    assertTrue(coupled.isValveCouplingIterationEnabled());
    assertTrue(coupled.isValveCouplingConverged());
    assertTrue(coupled.getValveCouplingIterations() > 1);
    assertTrue(coupled.getValveCouplingIterations() < 25);
    assertEquals(legacy.getSource("BDV").getMassFlow(), coupled.getSource("BDV").getMassFlow(), 1.0e-6);
    assertEquals(legacy.getSource("BDV").getBackPressure(), coupled.getSource("BDV").getBackPressure(), 1.0e-6);
    assertTrue(coupled.getValveCouplingFlowResidual() < 1.0e-6);
    assertTrue(coupled.getValveCouplingPressureResidual() < 1.0e-6);

    double flow = coupled.getSource("BDV").getMassFlow();
    double pressure = coupled.getSource("BDV").getBackPressure();
    coupled.run(physicalStep);
    assertEquals(flow, coupled.getSource("BDV").getMassFlow(), 1.0e-7);
    assertEquals(pressure, coupled.getSource("BDV").getBackPressure(), 1.0e-7);

    assertThrows(IllegalArgumentException.class,
        () -> coupled.setValveCouplingIterationPolicy(0, 1.0e-5, 1.0e-6, 1.0e-6));
    assertThrows(IllegalArgumentException.class,
        () -> coupled.setValveCouplingIterationPolicy(2, Double.NaN, 1.0e-6, 1.0e-6));

    Stream limitedInlet = new Stream("limited inlet", gas());
    limitedInlet.setPressure(30.0, "bara");
    limitedInlet.setTemperature(320.0, "K");
    limitedInlet.setFlowRate(8.0, "kg/sec");
    limitedInlet.run();
    PressureCoupledValve limitedValve = new PressureCoupledValve("limited valve", limitedInlet, 8.0);
    limitedValve.runTransient(0.0, UUID.randomUUID());
    FlareHeaderNetwork limited = pressureCoupledNetwork(limitedValve);
    limited.setValveCouplingIterationPolicy(2, 1.0e-14, 1.0e-14, 1.0e-14);
    limited.run(UUID.randomUUID());
    assertFalse(limited.isValveCouplingConverged());
    assertEquals(2, limited.getValveCouplingIterations());
    assertTrue(limited.getWarnings().get(limited.getWarnings().size() - 1)
        .startsWith("valve/header coupling did not converge"));
  }

  /**
   * A transient calculation follows a decaying blowdown flow: the clock advances, the highest back pressure and Mach
   * number are those of the first step, and the residence time of the gas is short compared with the decay.
   */
  @Test
  void transientFollowsTheSourceFlow() {
    Stream relief = new Stream("blowdown gas", gas());
    relief.setFlowRate(10.0, "kg/sec");
    relief.setPressure(30.0, "bara");
    relief.setTemperature(320.0, "K");
    relief.run();

    FlareHeaderNetwork network = new FlareHeaderNetwork("flare header");
    network.addSource(FlareNetworkSource.fromStream("BDV", "outlet", relief));
    network.addPipe(new FlareNetworkPipe("tail", "outlet", "tip", 0.3, 100.0));
    network.addNode(FlareNetworkNode.tip("tip"));

    double firstBack = Double.NaN;
    double firstMach = Double.NaN;
    double lastBack = Double.NaN;
    for (int step = 0; step < 6; step++) {
      relief.setFlowRate(10.0 * Math.exp(-step / 3.0), "kg/sec");
      relief.run();
      network.runTransient(10.0, UUID.randomUUID());
      lastBack = network.getSource("BDV").getBackPressure();
      if (step == 0) {
        firstBack = lastBack;
        firstMach = network.getPipe("tail").getMaxMach();
      }
    }
    assertEquals(60.0, network.getTime(), 1.0e-9);
    assertTrue(lastBack < firstBack);
    assertEquals(firstBack, network.getPeakBackPressure("BDV"), 1.0e-12);
    assertEquals(firstMach, network.getPeakMach("tail"), 1.0e-12);
    assertEquals(10.0, network.getPeakTotalFlow(), 1.0e-9);
    assertEquals(10.0, network.getTimeOfPeakTotalFlow(), 1.0e-9);
    assertTrue(network.getPeakRhoV2("tail") > network.getPipe("tail").getMaxRhoV2());
    assertEquals(0.25 * Math.PI * 0.09 * 100.0, network.getPipeVolume(), 1.0e-9);
    assertTrue(network.getGasInventory() > 0.0);
    assertTrue(network.getResidenceTime() > 0.0 && network.getResidenceTime() < 10.0,
        "residence time " + network.getResidenceTime() + " s");

    // The same identifier within a time step does not advance the clock again.
    UUID id = UUID.randomUUID();
    network.runTransient(10.0, id);
    network.runTransient(10.0, id);
    assertEquals(70.0, network.getTime(), 1.0e-9);
    network.resetPeaks();
    assertTrue(Double.isNaN(network.getPeakBackPressure("BDV")));
  }

  /**
   * A rejected time step is rolled back: the checkpoint restores the clock, the source flow, the solved pressures and
   * the peak values on the same network object.
   */
  @Test
  void transientStepIsRolledBack() {
    Stream relief = new Stream("blowdown gas", gas());
    relief.setFlowRate(5.0, "kg/sec");
    relief.setPressure(30.0, "bara");
    relief.setTemperature(320.0, "K");
    relief.run();
    FlareHeaderNetwork network = new FlareHeaderNetwork("flare header");
    network.addSource(FlareNetworkSource.fromStream("BDV", "outlet", relief));
    network.addPipe(new FlareNetworkPipe("tail", "outlet", "tip", 0.3, 100.0));
    network.addNode(FlareNetworkNode.tip("tip"));
    network.setValveCouplingIterationPolicy(8, 2.0e-5, 3.0e-6, 4.0e-6);
    network.runTransient(5.0, UUID.randomUUID());
    assertEquals(null, network.getTransientStateCoverageIssue());
    assertTrue(network.getTransientStateIdentity().startsWith("equipment:flare-header-network:"));

    FlareHeaderNetwork.TransientState checkpoint = network.captureTransientState();
    double back = network.getSource("BDV").getBackPressure();
    double mach = network.getPipe("tail").getMaxMach();
    double outletFlow = network.getOutletStream().getFlowRate("kg/sec");

    relief.setFlowRate(12.0, "kg/sec");
    relief.run();
    network.setValveCouplingIterationPolicy(2, 1.0e-3, 1.0e-3, 1.0e-3);
    network.runTransient(5.0, UUID.randomUUID());
    assertTrue(network.getSource("BDV").getBackPressure() > back);
    assertEquals(10.0, network.getTime(), 1.0e-9);

    network.restoreTransientState(checkpoint);
    assertEquals(5.0, network.getTime(), 1.0e-9);
    assertEquals(5.0, network.getSource("BDV").getMassFlow(), 1.0e-9);
    assertEquals(back, network.getSource("BDV").getBackPressure(), 0.0);
    assertEquals(mach, network.getPipe("tail").getMaxMach(), 0.0);
    assertEquals(back, network.getPeakBackPressure("BDV"), 0.0);
    assertEquals(5.0, network.getPeakTotalFlow(), 1.0e-9);
    assertEquals(outletFlow, network.getOutletStream().getFlowRate("kg/sec"), 1.0e-9);
    assertEquals(8, network.getValveCouplingMaxIterations());
    assertEquals(2.0e-5, network.getValveCouplingAbsolutePressureTolerance(), 0.0);
    assertEquals(3.0e-6, network.getValveCouplingAbsoluteFlowTolerance(), 0.0);
    assertEquals(4.0e-6, network.getValveCouplingRelativeTolerance(), 0.0);

    network.addPipe(new FlareNetworkPipe("spare", "tip", "nowhere", 0.3, 1.0));
    assertThrows(IllegalStateException.class, () -> network.restoreTransientState(checkpoint));
    assertThrows(IllegalArgumentException.class,
        () -> new FlareHeaderNetwork("other").restoreTransientState(checkpoint));
  }

  /**
   * A solved network survives serialisation, as used when a process model is copied or stored, and can be run again.
   *
   * @throws Exception if serialisation fails
   */
  @Test
  void serialisedNetworkRunsAgain() throws Exception {
    FlareHeaderNetwork network = twoValveNetwork(4.0, 2.0);
    network.getPipe("header").setMachLimit(0.7);
    network.setValveCouplingIterationPolicy(7, 2.0e-5, 3.0e-6, 4.0e-6);
    network.run();
    double back = network.getSource("PSV-A").getBackPressure();
    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
      out.writeObject(network);
    }
    FlareHeaderNetwork copy;
    try (java.io.ObjectInputStream in = new java.io.ObjectInputStream(
        new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
      copy = (FlareHeaderNetwork) in.readObject();
    }
    assertEquals(back, copy.getSource("PSV-A").getBackPressure(), 0.0);
    assertEquals(7, copy.getValveCouplingMaxIterations());
    assertEquals(2.0e-5, copy.getValveCouplingAbsolutePressureTolerance(), 0.0);
    assertEquals(3.0e-6, copy.getValveCouplingAbsoluteFlowTolerance(), 0.0);
    assertEquals(4.0e-6, copy.getValveCouplingRelativeTolerance(), 0.0);
    copy.run();
    assertEquals(back, copy.getSource("PSV-A").getBackPressure(), 1.0e-9);
    assertEquals(copy.getPipe("header").getMaxMach() / 0.7,
        copy.getCapacityConstraints().get(FlareHeaderNetwork.MACH_CONSTRAINT).getUtilization(), 1.0e-9);
  }

  /**
   * The examples of the documentation page of the flare header network run and give sensible numbers.
   */
  @Test
  void documentationExamples() {
    SystemInterface gas = new SystemSrkEos(320.0, 30.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.10);
    gas.addComponent("propane", 0.05);
    gas.setMixingRule("classic");

    FlareHeaderNetwork network = new FlareHeaderNetwork("HP flare");
    network.addSource(new FlareNetworkSource("PSV-A", "outlet A", gas, 30.0, 320.0, 4.0).setAllowableBackPressure(6.0));
    network.addSource(new FlareNetworkSource("PSV-B", "outlet B", gas, 30.0, 320.0, 4.0).setAllowableBackPressure(6.0));
    network.addPipe(new FlareNetworkPipe("tail A", "outlet A", "tee", 0.20, 15.0).setFittingLoss(0.0, 60.0)
        .setWallThickness(0.0082).setMachLimit(0.7));
    network.addPipe(new FlareNetworkPipe("tail B", "outlet B", "tee", 0.20, 15.0).setFittingLoss(0.0, 60.0)
        .setWallThickness(0.0082).setMachLimit(0.7));
    network.addPipe(new FlareNetworkPipe("header", "tee", "drum", 0.30, 80.0).setWallThickness(0.0095).setMachLimit(0.6)
        .setRhoV2Limit(200000.0));
    network.addPipe(new FlareNetworkPipe("stack", "drum", "tip", 0.30, 40.0).setElevationChange(40.0)
        .setWallThickness(0.0095).setMachLimit(0.6));
    network.addNode(FlareNetworkNode.tee("tee", "tail B", 90.0));
    network.addNode(FlareNetworkNode.horizontalKnockOutDrum("drum", 2.5, 0.5));
    network.addNode(FlareNetworkNode.tip("tip").setExitDiameter(0.25).setExitMachLimit(1.0));

    network.run();
    double backPressure = network.getSource("PSV-A").getBackPressure();
    double totalBackPressure = network.getSource("PSV-A").getTotalBackPressure();
    double mach = network.getPipe("stack").getOutletMach();
    double tipExitMach = network.getTipExitMach();
    java.util.List<String> reversed = network.getReversedPipes();
    assertTrue(totalBackPressure > backPressure && totalBackPressure < backPressure + 0.5);
    double tipExitPressure = network.getTipExitPressure();
    double stackPressure = network.getPipe("stack").getOutletPressure();
    assertEquals(ATMOSPHERE, tipExitPressure, 1.0e-9, "the exit is not sonic");
    assertTrue(stackPressure > tipExitPressure, "the narrower exit needs a pressure drop");
    assertEquals(mach * 0.09 / 0.0625 * stackPressure / tipExitPressure, tipExitMach, 2.0e-3,
        "Mach number follows area and pressure of the same gas");
    assertTrue(reversed.isEmpty(), reversed.toString());
    double rhoV2 = network.getPipe("header").getMaxRhoV2();
    java.util.List<String> violations = network.getLimitViolations();
    java.util.List<String> warnings = network.getWarnings();
    assertTrue(backPressure > ATMOSPHERE && backPressure < 6.0, "back pressure " + backPressure);
    assertTrue(mach > 0.2 && mach < 0.6, "Mach " + mach);
    assertTrue(rhoV2 > 0.0 && rhoV2 < 200000.0, "rho v2 " + rhoV2);
    assertTrue(violations.isEmpty(), violations.toString());
    assertTrue(warnings.isEmpty(), warnings.toString());
    assertTrue(JsonParser.parseString(network.toJson()).getAsJsonObject().has("pipes"));

    double maximum = network.findMaximumSourceFlow(Arrays.asList("PSV-A", "PSV-B"), 1.0, 12.0, 0.01);
    assertTrue(maximum > 4.0 && maximum < 12.0, "maximum flow " + maximum);

    double worstMarginDb = neqsim.process.safety.vibration.Tr1951AivNetwork.fromFlareNetwork(network, true)
        .worstMarginDb();
    assertFalse(Double.isNaN(worstMarginDb));

    Stream relief = new Stream("relief gas", gas);
    relief.setFlowRate(8.0, "kg/sec");
    relief.setPressure(30.0, "bara");
    relief.setTemperature(320.0, "K");
    ThrottlingValve valve = new ThrottlingValve("blowdown valve", relief);
    valve.setOutletPressure(2.0);

    FlareHeaderNetwork header = new FlareHeaderNetwork("flare header");
    header.addSource(FlareNetworkSource.fromValve("BDV", "outlet", valve));
    header.addPipe(new FlareNetworkPipe("tail", "outlet", "tip", 0.3, 100.0).setMachLimit(0.7));
    header.addNode(FlareNetworkNode.tip("tip"));
    header.setUpdateValveOutletPressure(true);
    Flare flare = new Flare("flare", header.getOutletStream());

    ProcessSystem process = new ProcessSystem();
    process.add(relief);
    process.add(valve);
    process.add(header);
    process.add(flare);
    process.run();

    double back = header.getSource("BDV").getBackPressure();
    double heatRelease = flare.getHeatDuty("MW");
    double utilisation = process.getCapacityUtilizationSummary().get("flare header");
    assertTrue(back > ATMOSPHERE);
    assertTrue(heatRelease > 100.0);
    assertTrue(utilisation > 0.0 && utilisation < 100.0, "utilisation " + utilisation);
  }

  /**
   * Very small source flows do not break the solution: a source that has almost stopped relieving into a looped header
   * while another still relieves, and sources below the smallest flow that is modelled.
   */
  @Test
  void verySmallFlowsAreHandled() {
    for (double small : new double[] {1.0e-5, 1.0e-4, 1.0e-3, 1.0e-2}) {
      FlareHeaderNetwork loop = new FlareHeaderNetwork("loop");
      loop.addSource(new FlareNetworkSource("PSV-1", "s1", gas(), 30.0, 320.0, small));
      loop.addSource(new FlareNetworkSource("PSV-2", "s2", gas(), 30.0, 320.0, 20.0));
      loop.addPipe(new FlareNetworkPipe("tail 1", "s1", "divide", 0.3, 5.0));
      loop.addPipe(new FlareNetworkPipe("a1", "divide", "k", 0.3, 20.0));
      loop.addPipe(new FlareNetworkPipe("a2", "k", "m", 0.3, 20.0));
      loop.addPipe(new FlareNetworkPipe("tail 2", "s2", "m", 0.3, 5.0));
      loop.addPipe(new FlareNetworkPipe("a3", "m", "join", 0.4, 20.0));
      loop.addPipe(new FlareNetworkPipe("b", "divide", "join", 0.3, 40.0));
      loop.addPipe(new FlareNetworkPipe("stack", "join", "tip", 0.5, 30.0));
      loop.addNode(FlareNetworkNode.tee("divide", "b", 90.0));
      loop.addNode(FlareNetworkNode.tee("m", "tail 2", 90.0));
      loop.addNode(FlareNetworkNode.tee("join", "b", 90.0));
      loop.addNode(FlareNetworkNode.tip("tip"));
      loop.run();
      assertEquals(20.0 + small, loop.getPipe("stack").getMassFlow(), 1.0e-6, "flow " + small);
      assertTrue(loop.getSource("PSV-2").getBackPressure() > ATMOSPHERE);
      assertFalse(Double.isNaN(loop.getMaxLimitUtilisation()));
    }

    FlareHeaderNetwork tiny = twoValveNetwork(8.0e-10, 8.0e-10);
    tiny.getPipe("tail A").setRhoV2Limit(200000.0).setWallThickness(0.008);
    tiny.run();
    assertEquals(0.0, tiny.getPipe("header").getMassFlow(), 0.0);
    assertEquals(ATMOSPHERE, tiny.getPipe("tail A").getInletPressure(), 1.0e-9);
    assertEquals(0.0, tiny.getMaxLimitUtilisation(), 0.0);
    assertEquals(0.0, tiny.getMaxUtilization(), 0.0);
  }
}
