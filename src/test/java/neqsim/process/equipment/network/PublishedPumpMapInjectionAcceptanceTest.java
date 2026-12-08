package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.FieldNetworkTopology.EdgeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.FlowDirection;
import neqsim.process.equipment.network.FieldNetworkTopology.NodeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.Service;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.reservoir.WellFlow;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemWaterIF97;

/**
 * Published-curve acceptance for a shared-pump water-injection network.
 *
 * <p>
 * The tabulated points are graph-digitized from the public Grundfos CR 120-2 product curve (product 95922152, 50 Hz,
 * 2950 rpm, ISO 9906:2012 grade 3B). The public Grundfos CR/CRI/CRN data booklet independently identifies the CR/CRN
 * 120 family curves, their head, efficiency, power and NPSH quantities, and ISO 9906 basis. These values are
 * deliberately retained as acceptance data rather than production defaults. Graph-reading tolerances are wider than
 * numerical interpolation tolerances and this test is not a certified pump test or vendor selection.
 * </p>
 *
 * <p>
 * Sources (accessed 2 December 2026):
 * {@code https://www.lenntech.com/uploads/grundfos/95922152/cr-120-2-a-f-a-e-hqqe_curve.png} and
 * {@code https://api.grundfos.com/literature/Grundfosliterature-776429.pdf#page=68}.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PublishedPumpMapInjectionAcceptanceTest {
  /** Published nominal pump speed in rpm. */
  private static final double SPEED_RPM = 2950.0;
  /** Graph-digitized volume-flow points in m3/h. */
  private static final double[] FLOW_M3_HR = {20.0, 40.0, 60.0, 80.0, 100.0, 120.0};
  /** Graph-digitized full-diameter head points in metres. */
  private static final double[] HEAD_M = {43.0, 41.8, 39.6, 36.5, 32.4, 27.5};
  /** Graph-digitized pump efficiency in percent. */
  private static final double[] EFFICIENCY_PERCENT = {36.0, 54.0, 68.0, 76.0, 78.0, 74.0};
  /** Graph-digitized NPSH required in metres. */
  private static final double[] NPSH_REQUIRED_M = {2.3, 2.1, 2.0, 2.1, 3.0, 5.3};

  /**
   * Create ordinary water at the requested state.
   *
   * @param name stream name
   * @param pressureBara pressure in bara
   * @return initialized water stream
   */
  private Stream water(String name, double pressureBara) {
    SystemInterface fluid = new SystemWaterIF97(293.15, pressureBara);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(1.0, "kg/sec");
    stream.run();
    return stream;
  }

  /**
   * Configure the existing NeqSim pump chart with the published acceptance data.
   *
   * @return configured canonical pump
   */
  private Pump publishedPump() {
    Pump pump = new Pump("CR 120-2 acceptance pump", water("pump reference water", 2.0));
    pump.setSpeed(SPEED_RPM);
    pump.getPumpChart().setCurves(new double[] {0.018015, 293.15, 1.01325, 1.0, 998.2}, new double[] {SPEED_RPM},
        new double[][] {FLOW_M3_HR}, new double[][] {HEAD_M}, new double[][] {EFFICIENCY_PERCENT});
    pump.getPumpChart().setNPSHCurve(new double[][] {NPSH_REQUIRED_M});
    pump.getPumpChart().setHeadUnit("meter");
    return pump;
  }

  /**
   * Build two unequal live injectors behind the same typed pump and header.
   *
   * @return canonical coupled network
   */
  private FieldWellNetworkProcessUnit fixture() {
    FieldNetworkTopology topology = new FieldNetworkTopology("published pump injection acceptance");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(water("network water", 2.0).getThermoSystem());
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(100.0);
    topology.addPressureSource("supply", "SUP-120", NodeRole.INJECTION_SOURCE, Service.INJECTION, 2.0, 0.0, 0.0);
    topology.addJunction("header", "MA-120", NodeRole.MANIFOLD, Service.INJECTION, 0.0);
    topology.addPumpWithCurve("pump", "P-120", Service.INJECTION, FlowDirection.FROM_TO, "supply", "suction", "header",
        "discharge", publishedPump());

    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setRelaxationFactor(0.6);
    coupler.setTolerances(1.0e-7, 1.0e-5);
    coupler.setMaximumIterations(100);
    for (int i = 0; i < 2; i++) {
      String node = "injector-" + i;
      topology.addLiveWellNode(node, "XT-120-" + i, NodeRole.INJECTION_WELL, Service.INJECTION, 5.0, 0.0);
      topology.addPipe("branch-" + i, "WI-120-" + i, EdgeRole.FLOWLINE, Service.INJECTION, FlowDirection.FROM_TO,
          "header", "slot-" + i, node, "in", 500.0 + i * 250.0, 0.15, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
      WellFlow well = new WellFlow(node);
      well.setInletStream(water("well feed-" + i, 7.0));
      well.addLiquidInjectionZone("target", water("reservoir-" + i, 4.0 + 0.2 * i), 4.0 + 0.2 * i, 6.0 - i, 15.0);
      well.setTargetZone("target");
      coupler.bindInjectionWell(node, well);
    }
    return new FieldWellNetworkProcessUnit("published pump injection network", coupler);
  }

  /** The fitted chart retains the published head, efficiency and NPSH trends within digitization tolerance. */
  @Test
  void reproducesDigitizedPublishedCurve() {
    Pump pump = publishedPump();
    for (int i = 0; i < FLOW_M3_HR.length; i++) {
      assertEquals(HEAD_M[i], pump.getPumpChart().getHead(FLOW_M3_HR[i], SPEED_RPM), 1.3);
      assertEquals(EFFICIENCY_PERCENT[i], pump.getPumpChart().getEfficiency(FLOW_M3_HR[i], SPEED_RPM), 4.5);
      assertEquals(NPSH_REQUIRED_M[i], pump.getPumpChart().getNPSHRequired(FLOW_M3_HR[i], SPEED_RPM), 0.75);
    }
    assertTrue(pump.getPumpChart().getHead(40.0, SPEED_RPM) > pump.getPumpChart().getHead(100.0, SPEED_RPM));
    assertTrue(
        pump.getPumpChart().getEfficiency(100.0, SPEED_RPM) > pump.getPumpChart().getEfficiency(20.0, SPEED_RPM));
    assertTrue(
        pump.getPumpChart().getNPSHRequired(120.0, SPEED_RPM) > pump.getPumpChart().getNPSHRequired(60.0, SPEED_RPM));
  }

  /** The published map drives one conservative shared-header operating point without rebuilding the topology. */
  @Test
  void closesCanonicalInjectionOperatingPointAndNpshMargin() {
    FieldWellNetworkProcessUnit unit = fixture();
    unit.run();
    assertTrue(unit.solved(), unit.getCoupler().getLastResult().getMessage());

    LoopedPipeNetwork network = unit.getHydraulicNetwork();
    LoopedPipeNetwork.NetworkPipe pumpEdge = network.getPipe("pump");
    Pump pump = pumpEdge.getPumpModel();
    SystemInterface inlet = pumpEdge.getInletFluid();
    inlet.initPhysicalProperties("density");
    double densityKgM3 = inlet.getDensity("kg/m3");
    double flowM3Hr = pumpEdge.getFlowRate() / densityKgM3 * 3600.0;
    assertTrue(flowM3Hr >= FLOW_M3_HR[0] && flowM3Hr <= FLOW_M3_HR[FLOW_M3_HR.length - 1],
        "Solved point must remain inside the digitized pump map: " + flowM3Hr + " m3/h");

    double expectedHeadM = pump.getPumpChart().getCorrectedHead(flowM3Hr, SPEED_RPM, densityKgM3);
    double efficiency = pump.getPumpChart().getEfficiency(flowM3Hr, SPEED_RPM) / 100.0;
    double expectedPowerKw = densityKgM3 * 9.80665 * (flowM3Hr / 3600.0) * expectedHeadM / efficiency / 1000.0;
    double expectedNpshrM = pump.getPumpChart().getNPSHRequired(flowM3Hr, SPEED_RPM);
    assertEquals(expectedHeadM, pumpEdge.getPumpHeadM(), 0.02 * expectedHeadM);
    assertEquals(expectedPowerKw, pumpEdge.getPumpPowerKW(), 0.03 * expectedPowerKw);
    assertEquals(expectedNpshrM, pumpEdge.getPumpNpshrM(), 1.0e-8);
    assertTrue(pumpEdge.getPumpNpshaM() > pump.getNPSHMargin() * pumpEdge.getPumpNpshrM());
    assertEquals(0.0, pumpEdge.getPumpNpshResidualM(), 1.0e-12);
    assertTrue(
        "NORMAL".equals(pumpEdge.getPumpOperatingStatus()) || "OPTIMAL".equals(pumpEdge.getPumpOperatingStatus()));

    double branchTotal = network.getPipe("branch-0").getFlowRate() + network.getPipe("branch-1").getFlowRate();
    assertEquals(branchTotal, pumpEdge.getFlowRate(), 1.0e-8);
    assertEquals(0.0, unit.getCoupler().getLastResult().getMassBalanceResidualKgS(), 1.0e-8);
  }
}
