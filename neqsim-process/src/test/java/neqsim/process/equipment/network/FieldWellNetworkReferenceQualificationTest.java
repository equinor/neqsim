package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.FieldNetworkTopology.EdgeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.FlowDirection;
import neqsim.process.equipment.network.FieldNetworkTopology.NodeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.Service;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.CouplingResult;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.WellResult;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.WellStatus;
import neqsim.process.equipment.reservoir.InflowPerformance;
import neqsim.process.equipment.reservoir.WellFlow;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Correlation-level qualification of live liquid wells on the canonical field network.
 *
 * <p>
 * The frozen normalized points come from the Vogel relation published in J. Pet. Technol. 20 (1), 83-92, SPE-1476-PA,
 * DOI 10.2118/1476-PA. This qualifies the implemented pressure-rate contract and its conservative network handoff
 * against the published correlation. It is not field-well, reservoir-history or PVT qualification.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class FieldWellNetworkReferenceQualificationTest {
  /** Published dimensionless flowing-pressure ratios used as frozen reference coordinates. */
  private static final double[] PRESSURE_RATIOS = {1.0, 0.8, 0.6, 0.4, 0.2, 0.0};
  /** Vogel dimensionless rates at the frozen reference coordinates. */
  private static final double[] RATE_RATIOS = {0.0, 0.328, 0.592, 0.792, 0.928, 1.0};

  /** The liquid IPR must reproduce the published normalized Vogel curve independently of its absolute scale. */
  @Test
  void matchesPublishedVogelDimensionlessReference() {
    double reservoirPressureBara = 200.0;
    double absoluteOpenFlowSm3PerDay = 1500.0;
    double productivityIndex = absoluteOpenFlowSm3PerDay * 1.8 / reservoirPressureBara;
    InflowPerformance inflow = InflowPerformance.vogel(productivityIndex, reservoirPressureBara);

    for (int index = 0; index < PRESSURE_RATIOS.length; index++) {
      double actualRateRatio = inflow.rate(PRESSURE_RATIOS[index] * reservoirPressureBara) / absoluteOpenFlowSm3PerDay;
      assertEquals(RATE_RATIOS[index], actualRateRatio, 1.0e-12);
    }
  }

  /**
   * Two unequal liquid wells must carry their published Vogel rates onto one conservative mass-flow network.
   */
  @Test
  void couplesVogelLiquidWellsWithExplicitMassBasis() {
    FieldNetworkTopology topology = productionTopology();
    double[] reservoirPressuresBara = {200.0, 180.0};
    double[] absoluteOpenFlowsSm3PerDay = {1500.0, 950.0};
    double[] producedMassFactorsKgPerSm3 = {835.0, 910.0};
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setMaximumIterations(150);
    coupler.setRelaxationFactor(0.6);
    coupler.setTolerances(1.0e-6, 1.0e-5);

    for (int index = 0; index < reservoirPressuresBara.length; index++) {
      String nodeId = "producer-" + (index + 1);
      WellFlow well = liquidWell(nodeId, reservoirPressuresBara[index], absoluteOpenFlowsSm3PerDay[index],
          producedMassFactorsKgPerSm3[index]);
      coupler.bindProductionWell(nodeId, well);
    }

    CouplingResult result = coupler.run();

    assertTrue(result.isConverged(), result.getMessage());
    assertEquals(0.0, result.getMassBalanceResidualKgS(), 1.0e-8);
    double totalExpectedKgS = 0.0;
    for (int index = 0; index < reservoirPressuresBara.length; index++) {
      String nodeId = "producer-" + (index + 1);
      WellFlow well = (WellFlow) topology.getBoundEquipment(nodeId);
      double pressureRatio = result.getWellResults().get(index).getNodePressureBara() / reservoirPressuresBara[index];
      double expectedRateSm3PerDay = absoluteOpenFlowsSm3PerDay[index]
          * (1.0 - 0.2 * pressureRatio - 0.8 * pressureRatio * pressureRatio);
      double expectedRateKgS = expectedRateSm3PerDay * producedMassFactorsKgPerSm3[index] / 86400.0;
      assertEquals(expectedRateSm3PerDay, well.getLiquidRate(), 1.0e-8);
      assertEquals(expectedRateKgS, well.getOutletStream().getFlowRate("kg/sec"), 1.0e-9);
      assertEquals(expectedRateKgS, result.getWellResults().get(index).getTargetRateKgS(), 1.0e-9);
      assertEquals(expectedRateKgS, topology.getHydraulicNetwork().getPipe("branch-" + (index + 1)).getFlowRate(),
          1.0e-6);
      totalExpectedKgS += expectedRateKgS;
    }
    assertEquals(totalExpectedKgS, topology.getHydraulicNetwork().getPipe("riser").getFlowRate(), 2.0e-6);
  }

  /** A liquid well without a PVT/separator mass basis must fail closed instead of reusing a stale stream rate. */
  @Test
  void rejectsLiquidNetworkCouplingWithoutMassBasis() {
    FieldNetworkTopology topology = productionTopology();
    WellFlow well = liquidWellWithoutMassBasis("unqualified", 200.0, 1500.0);
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setMaximumIterations(2);
    coupler.bindProductionWell("producer-1", well);

    CouplingResult result = coupler.run();

    assertFalse(result.isConverged());
    WellResult evidence = result.getWellResults().get(0);
    assertEquals(WellStatus.EVALUATION_FAILED, evidence.getStatus());
    assertTrue(evidence.getMessage().contains("mass per stock-tank volume"));
    assertEquals(0.0, evidence.getTargetRateKgS(), 0.0);
  }

  /** Invalid or absent stock-tank-to-mass evidence must remain distinguishable from a configured basis. */
  @Test
  void validatesExplicitMassBasis() {
    WellFlow well = liquidWellWithoutMassBasis("basis validation", 200.0, 1500.0);
    assertFalse(well.hasProducedMassPerStockTankVolume());
    assertTrue(Double.isNaN(well.getProducedMassPerStockTankVolume()));
    assertThrows(IllegalArgumentException.class, () -> well.setProducedMassPerStockTankVolume(0.0));
    assertThrows(IllegalArgumentException.class, () -> well.setProducedMassPerStockTankVolume(Double.NaN));
    well.setProducedMassPerStockTankVolume(835.0);
    assertTrue(well.hasProducedMassPerStockTankVolume());
    assertEquals(835.0, well.getProducedMassPerStockTankVolume(), 0.0);
  }

  /**
   * Build a two-well liquid-production topology with a common manifold and host.
   *
   * @return canonical production topology
   */
  private FieldNetworkTopology productionTopology() {
    FieldNetworkTopology topology = new FieldNetworkTopology("Vogel liquid qualification");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(oil(150.0));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(0.1);
    topology.addJunction("manifold", "MA-Q1", NodeRole.MANIFOLD, Service.PRODUCTION, -200.0);
    topology.addFixedPressureSink("host", "HOST-Q1", NodeRole.HOST, Service.PRODUCTION, 55.0, 0.0);
    topology.addPipe("riser", "RI-Q1", EdgeRole.RISER, Service.PRODUCTION, FlowDirection.FROM_TO, "manifold", "riser",
        "host", "arrival", 600.0, 0.25, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    for (int index = 0; index < 2; index++) {
      String nodeId = "producer-" + (index + 1);
      topology.addLiveWellNode(nodeId, "XT-Q" + (index + 1), NodeRole.PRODUCTION_WELL, Service.PRODUCTION,
          90.0 + index * 5.0, -200.0);
      topology.addPipe("branch-" + (index + 1), "FL-Q" + (index + 1), EdgeRole.FLOWLINE, Service.PRODUCTION,
          FlowDirection.FROM_TO, nodeId, "production", "manifold", "slot-" + (index + 1), 1000.0 + index * 400.0, 0.18,
          LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    }
    return topology;
  }

  /**
   * Build a live liquid well with an explicit produced-stream mass basis.
   *
   * @param name well name
   * @param reservoirPressureBara reservoir pressure in bara
   * @param absoluteOpenFlowSm3PerDay Vogel absolute open flow in stock-tank Sm3/day
   * @param producedMassFactorKgPerSm3 produced-stream mass per stock-tank volume
   * @return configured well
   */
  private WellFlow liquidWell(String name, double reservoirPressureBara, double absoluteOpenFlowSm3PerDay,
      double producedMassFactorKgPerSm3) {
    WellFlow well = liquidWellWithoutMassBasis(name, reservoirPressureBara, absoluteOpenFlowSm3PerDay);
    well.setProducedMassPerStockTankVolume(producedMassFactorKgPerSm3);
    return well;
  }

  /**
   * Build a live liquid well without its required stock-tank-to-mass conversion.
   *
   * @param name well name
   * @param reservoirPressureBara reservoir pressure in bara
   * @param absoluteOpenFlowSm3PerDay Vogel absolute open flow in stock-tank Sm3/day
   * @return configured well without mass conversion
   */
  private WellFlow liquidWellWithoutMassBasis(String name, double reservoirPressureBara,
      double absoluteOpenFlowSm3PerDay) {
    Stream reservoir = new Stream(name + " reservoir", oil(reservoirPressureBara));
    reservoir.setFlowRate(1.0, "kg/sec");
    reservoir.run();
    WellFlow well = new WellFlow(name);
    well.setInletStream(reservoir);
    double productivityIndex = absoluteOpenFlowSm3PerDay * 1.8 / reservoirPressureBara;
    well.setInflowPerformance(InflowPerformance.vogel(productivityIndex, reservoirPressureBara));
    return well;
  }

  /**
   * Build a single-liquid hydrocarbon fluid for the network calculation.
   *
   * @param pressureBara pressure in bara
   * @return initialized liquid fluid
   */
  private SystemInterface oil(double pressureBara) {
    SystemInterface fluid = new SystemSrkEos(303.15, pressureBara);
    fluid.addComponent("n-heptane", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);
    return fluid;
  }
}
