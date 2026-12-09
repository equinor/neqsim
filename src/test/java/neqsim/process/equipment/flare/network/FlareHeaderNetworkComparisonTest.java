package neqsim.process.equipment.flare.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.safety.vibration.Tr1951AivNetwork;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Compares {@link FlareHeaderNetwork} with the results of a commercial steady-state flare network solver for a relief
 * network with four pressure safety valves and two control valves, 61 pipes, 39 tees, a looped header, a horizontal
 * knock-out drum and a flare tip with a vendor curve.
 *
 * <p>
 * The four cases have the safety valves at 100, 75.8, 50 and 35 percent of their rated flow while the control valves
 * keep their flow. In the last two cases the short pipe behind one control valve is at or near sonic velocity.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
class FlareHeaderNetworkComparisonTest {
  private static final Logger logger = LogManager.getLogger(FlareHeaderNetworkComparisonTest.class);
  private static JsonObject document;

  /**
   * Reads the comparison case.
   *
   * @throws Exception if the resource cannot be read
   */
  @BeforeAll
  static void readCase() throws Exception {
    try (Reader reader = new InputStreamReader(
        FlareHeaderNetworkComparisonTest.class.getResourceAsStream("flare_network_comparison_case.json"),
        StandardCharsets.UTF_8)) {
      document = JsonParser.parseReader(reader).getAsJsonObject();
    }
  }

  /**
   * Builds the network of the comparison case with the source flows of one case.
   *
   * @param flows mass flow of each source, kg/h
   * @return network
   */
  private static FlareHeaderNetwork build(JsonObject flows) {
    return build(flows, 0);
  }

  /**
   * Builds the network of the comparison case with some pipes given against their flow direction.
   *
   * @param flows mass flow of each source, kg/h
   * @param turnEvery every pipe whose position in the list is a multiple of this number is given from its downstream
   * node to its upstream node; 0 to give all pipes in their flow direction
   * @return network
   */
  private static FlareHeaderNetwork build(JsonObject flows, int turnEvery) {
    FlareHeaderNetwork network = new FlareHeaderNetwork("relief network");
    network.setAtmosphericPressure(document.get("atmosphericPressureBara").getAsDouble());
    int position = 0;
    for (JsonElement element : document.getAsJsonArray("pipes")) {
      JsonObject p = element.getAsJsonObject();
      boolean turn = turnEvery > 0 && position++ % turnEvery == 0;
      network.addPipe(new FlareNetworkPipe(p.get("name").getAsString(), p.get(turn ? "to" : "from").getAsString(),
          p.get(turn ? "from" : "to").getAsString(), p.get("insideDiameterMm").getAsDouble() / 1000.0,
          p.get("lengthM").getAsDouble())
          .setElevationChange((turn ? -1.0 : 1.0) * p.get("elevationChangeM").getAsDouble())
          .setRoughness(p.get("roughnessMm").getAsDouble() / 1000.0)
          .setFittingLoss(p.get("fittingA").getAsDouble(), p.get("fittingB").getAsDouble())
          .setWallThickness(p.get("wallThicknessMm").getAsDouble() / 1000.0));
    }
    for (JsonElement element : document.getAsJsonArray("sources")) {
      JsonObject s = element.getAsJsonObject();
      double temperature = 273.15 + s.get("upstreamTemperatureC").getAsDouble();
      double pressure = s.get("upstreamPressureBara").getAsDouble();
      SystemInterface fluid = new SystemSrkEos(temperature, pressure);
      for (Map.Entry<String, JsonElement> fraction : s.getAsJsonObject("moleFractions").entrySet()) {
        fluid.addComponent(fraction.getKey(), fraction.getValue().getAsDouble());
      }
      fluid.setMixingRule("classic");
      String name = s.get("name").getAsString();
      FlareNetworkSource source = new FlareNetworkSource(name, s.get("node").getAsString(), fluid, pressure,
          temperature, flows.get(name).getAsDouble() / 3600.0);
      if (s.has("outletFlangeDiameterMm")) {
        source.setOutletFlangeDiameter(s.get("outletFlangeDiameterMm").getAsDouble() / 1000.0);
      }
      network.addSource(source);
    }
    for (JsonElement element : document.getAsJsonArray("tees")) {
      JsonObject t = element.getAsJsonObject();
      FlareNetworkNode tee = FlareNetworkNode.tee(t.get("node").getAsString(),
          t.has("branchPipe") ? t.get("branchPipe").getAsString() : null, t.get("angleDeg").getAsDouble());
      if (t.has("acuteRunPipe")) {
        tee.setAngleRunPipe(t.get("acuteRunPipe").getAsString());
      }
      String method = t.get("method").getAsString();
      if ("USER".equals(method)) {
        tee.setUserCoefficients(t.get("runCoefficient").getAsDouble(), t.get("branchCoefficient").getAsDouble());
      } else {
        tee.setTeeMethod(FlareNetworkNode.TeeMethod.valueOf(method));
      }
      network.addNode(tee);
    }
    JsonObject drum = document.getAsJsonObject("knockOutDrum");
    network.addNode(FlareNetworkNode.horizontalKnockOutDrum(drum.get("node").getAsString(),
        drum.get("diameterMm").getAsDouble() / 1000.0, drum.get("liquidLevelMm").getAsDouble() / 1000.0));
    JsonObject tip = document.getAsJsonObject("tip");
    JsonArray curve = tip.getAsJsonArray("pressureDropCurve");
    double[] flow = new double[curve.size()];
    double[] drop = new double[curve.size()];
    for (int i = 0; i < curve.size(); i++) {
      flow[i] = curve.get(i).getAsJsonArray().get(0).getAsDouble();
      drop[i] = curve.get(i).getAsJsonArray().get(1).getAsDouble();
    }
    network.addNode(FlareNetworkNode.tip(tip.get("node").getAsString(), flow, drop,
        273.15 + tip.get("referenceTemperatureC").getAsDouble()));
    return network;
  }

  /**
   * Largest deviation found for one quantity, with the element it was found at.
   */
  private static final class Worst {
    private double value;
    private String where = "-";

    /**
     * Keeps a deviation if it is larger than the one stored.
     *
     * @param deviation absolute deviation
     * @param element name of the pipe or source
     */
    private void add(double deviation, String element) {
      if (Math.abs(deviation) > value) {
        value = Math.abs(deviation);
        where = element;
      }
    }

    /**
     * Returns the deviation with its element.
     *
     * @return text for messages
     */
    @Override
    public String toString() {
      return String.format(java.util.Locale.ROOT, "%.4g at %s", value, where);
    }
  }

  /**
   * Solves one case and compares the flow, pressure, temperature, Mach number and momentum flux of every pipe and the
   * back pressure of every source with the reference solver.
   *
   * <p>
   * The inlet of a pipe that the reference solver reports as choked is not compared: both solvers put Mach 1 at the
   * outlet of the 0.075 m pipe that chokes in the last case, but they differ in its inlet pressure. The largest
   * deviations of each case are written to the log.
   * </p>
   *
   * @param caseIndex index of the case in the resource
   */
  @ParameterizedTest
  @ValueSource(ints = {0, 1, 2, 3})
  void matchesReferenceSolver(int caseIndex) {
    JsonObject reference = document.getAsJsonArray("cases").get(caseIndex).getAsJsonObject();
    FlareHeaderNetwork network = build(reference.getAsJsonObject("sourceMassFlowKgPerH"));
    assertTrue(network.validate().isEmpty(), network.validate().toString());
    network.run();
    assertTrue(network.isConverged(), "flow split converged");

    Worst flow = new Worst();
    Worst pressure = new Worst();
    Worst mach = new Worst();
    Worst temperature = new Worst();
    Worst rhoV2 = new Worst();
    for (Map.Entry<String, JsonElement> entry : reference.getAsJsonObject("referencePipes").entrySet()) {
      JsonObject ref = entry.getValue().getAsJsonObject();
      String name = entry.getKey();
      FlareNetworkPipe pipe = network.getPipe(name);
      flow.add(pipe.getMassFlow() * 3600.0 / ref.get("massFlowKgPerH").getAsDouble() - 1.0, name);
      mach.add(pipe.getOutletMach() - ref.get("machOut").getAsDouble(), name);
      pressure.add(pipe.getOutletPressure() / ref.get("staticPressureOutBara").getAsDouble() - 1.0, name);
      boolean chokedInReference = ref.get("machOut").getAsDouble() > 0.999;
      assertEquals(chokedInReference, pipe.isChoked(), name + " choked");
      if (chokedInReference) {
        continue;
      }
      pressure.add(pipe.getInletPressure() / ref.get("staticPressureInBara").getAsDouble() - 1.0, name);
      mach.add(pipe.getInletMach() - ref.get("machIn").getAsDouble(), name);
      temperature.add(pipe.getInletTemperature() - 273.15 - ref.get("temperatureInC").getAsDouble(), name);
      rhoV2.add(pipe.getOutletRhoV2() / ref.get("rhoV2Out").getAsDouble() - 1.0, name);
    }
    Worst backPressure = new Worst();
    for (Map.Entry<String, JsonElement> entry : reference.getAsJsonObject("referenceSources").entrySet()) {
      JsonObject ref = entry.getValue().getAsJsonObject();
      String name = entry.getKey();
      FlareNetworkSource source = network.getSource(name);
      backPressure.add(source.getBackPressure() / ref.get("backPressureBara").getAsDouble() - 1.0, name);
      temperature.add(source.getOutletTemperature() - 273.15 - ref.get("outletTemperatureC").getAsDouble(), name);
      assertEquals(ref.get("molarMass").getAsDouble(), source.getMolarMass(), 0.01, name + " molar mass");
    }
    logger.info(
        "case {}: flow {}, pressure {}, Mach {}, temperature K {}, rho v2 {}, back pressure {}, split {}, {} iterations",
        caseIndex, flow, pressure, mach, temperature, rhoV2, backPressure, network.getSplitFractions(),
        network.getIterations());
    assertTrue(flow.value < 0.005, "mass flow deviation " + flow);
    assertTrue(pressure.value < 0.01, "pressure deviation " + pressure);
    assertTrue(mach.value < 0.01, "Mach number deviation " + mach);
    assertTrue(temperature.value < 0.5, "temperature deviation " + temperature);
    assertTrue(rhoV2.value < 0.03, "rho v2 deviation " + rhoV2);
    assertTrue(backPressure.value < 0.005, "back pressure deviation " + backPressure);
    // Every pipe carries flow and has a wall thickness, so the AIV network has one segment per pipe.
    assertEquals(61, Tr1951AivNetwork.fromFlareNetwork(network, true).evaluate().size());
    assertTrue(network.getResidenceTime() > 1.0 && network.getResidenceTime() < 5.0,
        "residence time " + network.getResidenceTime());
    // The contraction behind control valve 2 is sonic once the header pressure has dropped (cases 1 to 3).
    assertEquals(caseIndex > 0, network.getSource("CV-2").isChoked());
    assertEquals(caseIndex == 0, network.getWarnings().isEmpty(), network.getWarnings().toString());
  }

  /**
   * Pipes can be given against the flow. With every third pipe turned, the network finds the flow direction and gives
   * the same flows and pressures as with all pipes given in their flow direction.
   */
  @Test
  void findsFlowDirectionOfPipesGivenAgainstTheFlow() {
    JsonObject flows = document.getAsJsonArray("cases").get(0).getAsJsonObject()
        .getAsJsonObject("sourceMassFlowKgPerH");
    FlareHeaderNetwork given = build(flows);
    given.run();
    assertTrue(given.getReversedPipes().isEmpty());

    FlareHeaderNetwork turned = build(flows, 3);
    assertTrue(turned.validate().isEmpty(), turned.validate().toString());
    turned.run();
    assertTrue(turned.isConverged(), "flow split converged");
    List<String> expected = new ArrayList<String>();
    int position = 0;
    for (FlareNetworkPipe pipe : given.getPipes()) {
      FlareNetworkPipe other = turned.getPipe(pipe.getName());
      if (position++ % 3 == 0) {
        expected.add(pipe.getName());
        assertEquals(pipe.getFromNode(), other.getToNode());
      }
      assertEquals(pipe.getFromNode(), other.getInletNode(), pipe.getName());
      assertEquals(pipe.getMassFlow(), other.getMassFlow(), 0.01, pipe.getName() + " flow");
      assertEquals(pipe.getInletPressure(), other.getInletPressure(), 1.0e-4, pipe.getName() + " inlet pressure");
      assertEquals(pipe.getOutletMach(), other.getOutletMach(), 1.0e-4, pipe.getName() + " outlet Mach");
    }
    assertEquals(expected, turned.getReversedPipes());
    for (FlareNetworkSource source : given.getSources()) {
      assertEquals(source.getBackPressure(), turned.getSource(source.getName()).getBackPressure(), 1.0e-4);
    }
    assertEquals(61, Tr1951AivNetwork.fromFlareNetwork(turned, true).evaluate().size());

    turned.setAutomaticFlowDirection(false);
    assertFalse(turned.validate().isEmpty(), "without the search the turned pipes are reported");
  }

  /**
   * With the safety valves closed, the gas of the two control valves takes another way through the loops than in the
   * cases with all valves open. The network turns the loop pipes concerned and converges; the pressure at the outlet of
   * the closed safety valves (the superimposed back pressure) agrees with the reference solver, which gave 1.1881 bara
   * with 247 kg/h through each safety valve.
   */
  @Test
  void controlValvesAloneTurnLoopPipes() {
    JsonObject flows = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : document.getAsJsonArray("cases").get(0).getAsJsonObject()
        .getAsJsonObject("sourceMassFlowKgPerH").entrySet()) {
      flows.addProperty(entry.getKey(), entry.getKey().startsWith("PSV") ? 247.078 : entry.getValue().getAsDouble());
    }
    FlareHeaderNetwork network = build(flows);
    network.run();
    assertTrue(network.isConverged(), network.getWarnings().toString());
    assertFalse(network.getReversedPipes().isEmpty(), "loop pipes flow against the direction of the full relief case");
    for (String name : new String[] {"PSV-A", "PSV-B", "PSV-C", "PSV-D"}) {
      assertEquals(1.1881, network.getSource(name).getBackPressure(), 0.005, name);
    }
    List<String> low = new ArrayList<String>(network.getReversedPipes());

    for (String name : new String[] {"PSV-A", "PSV-B", "PSV-C", "PSV-D"}) {
      network.getSource(name).setMassFlow(0.0);
    }
    network.run();
    assertTrue(network.isConverged(), network.getWarnings().toString());
    assertEquals(1.186, network.getSource("PSV-A").getBackPressure(), 0.005);

    for (String name : new String[] {"PSV-A", "PSV-B", "PSV-C", "PSV-D"}) {
      network.getSource(name).setMassFlow(123539.0 / 3600.0);
    }
    network.run();
    assertTrue(network.isConverged(), network.getWarnings().toString());
    assertTrue(network.getReversedPipes().isEmpty(), "back to the directions given, was " + low);
  }
}
