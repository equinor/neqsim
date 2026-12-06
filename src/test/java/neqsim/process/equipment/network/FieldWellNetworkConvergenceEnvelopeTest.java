package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.FieldNetworkTopology.EdgeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.FlowDirection;
import neqsim.process.equipment.network.FieldNetworkTopology.NodeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.Service;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.CouplingIteration;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.CouplingResult;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.WellResult;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.WellStatus;
import neqsim.process.equipment.reservoir.WellFlow;
import neqsim.process.equipment.reservoir.WellSystem;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Multiwell initial-pressure and relaxation-envelope acceptance for the canonical field coupler.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class FieldWellNetworkConvergenceEnvelopeTest {
  private static final Logger logger = LogManager.getLogger(FieldWellNetworkConvergenceEnvelopeTest.class);
  private static final double[] RELAXATION_FACTORS = {0.4, 0.6, 0.8};

  /** Production wells must converge to one operating point across cold starts and relaxation choices. */
  @Test
  void productionMultiwellEnvelopeConvergesToOneOperatingPoint() {
    CouplingResult envelopeReference = null;
    for (double relaxationFactor : RELAXATION_FACTORS) {
      CouplingResult lowStart = runProductionCase(relaxationFactor, new double[] {55.0, 60.0, 65.0});
      CouplingResult highStart = runProductionCase(relaxationFactor, new double[] {150.0, 145.0, 140.0});

      assertAcceptedHistory(lowStart, 3);
      assertAcceptedHistory(highStart, 3);
      assertSameOperatingPoint(lowStart, highStart, 5.0e-4, 2.0e-5);
      if (envelopeReference != null) {
        assertSameOperatingPoint(envelopeReference, lowStart, 5.0e-4, 2.0e-5);
      }
      envelopeReference = lowStart;
      logger.info(
          "Production convergence envelope: relaxation={}, lowIterations={}, highIterations={}, totalRate={} kg/s",
          relaxationFactor, lowStart.getIterations(), highStart.getIterations(), totalAppliedRate(lowStart));
    }
  }

  /** Injection wells must converge to one allocation across cold starts and relaxation choices. */
  @Test
  void injectionMultiwellEnvelopeConvergesToOneAllocation() {
    CouplingResult envelopeReference = null;
    for (double relaxationFactor : RELAXATION_FACTORS) {
      CouplingResult lowStart = runInjectionCase(relaxationFactor, new double[] {125.0, 135.0});
      CouplingResult highStart = runInjectionCase(relaxationFactor, new double[] {170.0, 165.0});

      assertAcceptedHistory(lowStart, 2);
      assertAcceptedHistory(highStart, 2);
      assertSameOperatingPoint(lowStart, highStart, 2.0e-4, 1.0e-8);
      if (envelopeReference != null) {
        assertSameOperatingPoint(envelopeReference, lowStart, 2.0e-4, 1.0e-8);
      }
      envelopeReference = lowStart;
      logger.info(
          "Injection convergence envelope: relaxation={}, lowIterations={}, highIterations={}, totalRate={} kg/s",
          relaxationFactor, lowStart.getIterations(), highStart.getIterations(), totalAppliedRate(lowStart));
    }
  }

  /**
   * Run three unequal live production wells into one manifold and host.
   *
   * @param relaxationFactor outer rate-relaxation factor
   * @param initialPressuresBara initial free-node pressures in bara
   * @return immutable coupled result
   */
  private CouplingResult runProductionCase(double relaxationFactor, double[] initialPressuresBara) {
    FieldNetworkTopology topology = new FieldNetworkTopology("three-well production envelope");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(gas(150.0));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(1.0);
    topology.addJunction("production manifold", "MA-910", NodeRole.MANIFOLD, Service.PRODUCTION, -250.0);
    topology.addFixedPressureSink("host", "HOST-910", NodeRole.HOST, Service.PRODUCTION, 45.0, 0.0);
    topology.addPipe("production riser", "RI-910", EdgeRole.RISER, Service.PRODUCTION, FlowDirection.FROM_TO,
        "production manifold", "riser", "host", "arrival", 800.0, 0.25, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);

    double[] reservoirPressures = {220.0, 205.0, 190.0};
    double[] productionIndices = {0.080, 0.060, 0.045};
    double[] tubingLengths = {1800.0, 2100.0, 1600.0};
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setMaximumIterations(150);
    coupler.setTolerances(1.0e-5, 1.0e-4);
    coupler.setRelaxationFactor(relaxationFactor);
    for (int index = 0; index < initialPressuresBara.length; index++) {
      String nodeId = "producer-" + (index + 1);
      topology.addLiveWellNode(nodeId, "XT-91" + (index + 1), NodeRole.PRODUCTION_WELL, Service.PRODUCTION,
          initialPressuresBara[index], -250.0);
      topology.addPipe("production branch-" + (index + 1), "FL-91" + (index + 1), EdgeRole.FLOWLINE, Service.PRODUCTION,
          FlowDirection.FROM_TO, nodeId, "production", "production manifold", "slot-" + (index + 1),
          1200.0 + 400.0 * index, 0.18 + 0.01 * index, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
      Stream reservoir = new Stream("production reservoir-" + (index + 1), gas(reservoirPressures[index]));
      reservoir.setFlowRate(0.05, "MSm3/day");
      reservoir.run();
      WellSystem well = new WellSystem("production well-" + (index + 1), reservoir);
      well.setProductionIndex(productionIndices[index], "Sm3/day/bar2");
      well.setTubingLength(tubingLengths[index], "m");
      well.setTubingDiameter(0.12, "m");
      coupler.bindProductionWell(nodeId, well);
    }
    return coupler.run();
  }

  /**
   * Run two unequal live water injectors from one fixed-pressure source and header.
   *
   * @param relaxationFactor outer rate-relaxation factor
   * @param initialPressuresBara initial free-node pressures in bara
   * @return immutable coupled result
   */
  private CouplingResult runInjectionCase(double relaxationFactor, double[] initialPressuresBara) {
    FieldNetworkTopology topology = new FieldNetworkTopology("two-well injection envelope");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(water(185.0));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(1.0);
    topology.addPressureSource("injection source", "P-920", NodeRole.INJECTION_SOURCE, Service.INJECTION, 185.0, 0.0,
        0.0);
    topology.addJunction("injection header", "MA-I920", NodeRole.MANIFOLD, Service.INJECTION, 0.0);
    topology.addPipe("injection trunk", "WI-920", EdgeRole.PIPELINE, Service.INJECTION, FlowDirection.FROM_TO,
        "injection source", "discharge", "injection header", "inlet", 1800.0, 0.24,
        LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);

    double[] reservoirPressures = {100.0, 115.0};
    double[] injectivities = {7.0e-10, 4.5e-10};
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setMaximumIterations(150);
    coupler.setTolerances(1.0e-10, 1.0e-6);
    coupler.setRelaxationFactor(relaxationFactor);
    for (int index = 0; index < initialPressuresBara.length; index++) {
      String nodeId = "injector-" + (index + 1);
      topology.addLiveWellNode(nodeId, "XT-I92" + (index + 1), NodeRole.INJECTION_WELL, Service.INJECTION,
          initialPressuresBara[index], -200.0);
      topology.addPipe("injection branch-" + (index + 1), "WI-92" + (index + 1), EdgeRole.FLOWLINE, Service.INJECTION,
          FlowDirection.FROM_TO, "injection header", "slot-" + (index + 1), nodeId, "injection", 1000.0 + 500.0 * index,
          0.18, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
      WellFlow well = new WellFlow("injection well-" + (index + 1));
      well.setInletStream(new Stream("injection water-" + (index + 1), water(185.0)));
      well.addInjectionZone("zone-" + (index + 1),
          new Stream("reservoir zone-" + (index + 1), water(reservoirPressures[index])), reservoirPressures[index],
          injectivities[index], 215.0);
      coupler.bindInjectionWell(nodeId, well);
    }
    return coupler.run();
  }

  /**
   * Require a converged, conservative history with accepted inner well evidence.
   *
   * @param result coupled result
   * @param expectedWells expected well count
   */
  private void assertAcceptedHistory(CouplingResult result, int expectedWells) {
    assertTrue(result.isConverged(), result.getMessage());
    assertEquals(result.getIterations(), result.getIterationHistory().size());
    assertEquals(0.0, result.getMassBalanceResidualKgS(), 1.0e-8);
    for (CouplingIteration iteration : result.getIterationHistory()) {
      assertTrue(iteration.isNetworkConverged());
      assertEquals(expectedWells, iteration.getWellResults().size());
      assertEquals(0.0, iteration.getMassBalanceResidualKgS(), 1.0e-8);
      assertTrue(Double.isFinite(iteration.getMaximumRateResidualKgS()));
      assertTrue(Double.isFinite(iteration.getMaximumPressureResidualBar()));
      assertTrue(Double.isFinite(iteration.getNetworkResidualPa()));
      for (WellResult well : iteration.getWellResults()) {
        assertEquals(WellStatus.FLOWING, well.getStatus());
        assertTrue(well.isInnerConverged(), well.getMessage());
      }
    }
  }

  /**
   * Compare well-node pressure and rate by stable canonical node identity.
   *
   * @param first first converged result
   * @param second second converged result
   * @param pressureToleranceBar pressure comparison tolerance in bar
   * @param rateToleranceKgS rate comparison tolerance in kg/s
   */
  private void assertSameOperatingPoint(CouplingResult first, CouplingResult second, double pressureToleranceBar,
      double rateToleranceKgS) {
    Map<String, WellResult> firstByNode = byNode(first);
    Map<String, WellResult> secondByNode = byNode(second);
    assertEquals(firstByNode.keySet(), secondByNode.keySet());
    for (String nodeId : firstByNode.keySet()) {
      assertEquals(firstByNode.get(nodeId).getNodePressureBara(), secondByNode.get(nodeId).getNodePressureBara(),
          pressureToleranceBar);
      assertEquals(firstByNode.get(nodeId).getAppliedRateKgS(), secondByNode.get(nodeId).getAppliedRateKgS(),
          rateToleranceKgS);
    }
  }

  /**
   * Index final per-well evidence by canonical node identity.
   *
   * @param result coupled result
   * @return deterministic node-to-result map
   */
  private Map<String, WellResult> byNode(CouplingResult result) {
    Map<String, WellResult> indexed = new LinkedHashMap<String, WellResult>();
    for (WellResult well : result.getWellResults()) {
      indexed.put(well.getNodeId(), well);
    }
    return indexed;
  }

  /**
   * Sum applied well rates in a coupled result.
   *
   * @param result coupled result
   * @return total applied rate in kg/s
   */
  private double totalAppliedRate(CouplingResult result) {
    double total = 0.0;
    for (WellResult well : result.getWellResults()) {
      total += well.getAppliedRateKgS();
    }
    return total;
  }

  /**
   * Build a lean-gas fluid.
   *
   * @param pressureBara pressure in bara
   * @return initialized SRK gas
   */
  private SystemInterface gas(double pressureBara) {
    SystemInterface fluid = new SystemSrkEos(358.15, pressureBara);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");
    fluid.init(0);
    return fluid;
  }

  /**
   * Build a water fluid.
   *
   * @param pressureBara pressure in bara
   * @return initialized SRK water
   */
  private SystemInterface water(double pressureBara) {
    SystemInterface fluid = new SystemSrkEos(298.15, pressureBara);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);
    return fluid;
  }
}
