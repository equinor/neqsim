package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.FieldNetworkTopology.EdgeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.FlowDirection;
import neqsim.process.equipment.network.FieldNetworkTopology.NodeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.Service;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.CouplingIteration;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.CouplingResult;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.WellResult;
import neqsim.process.equipment.network.FieldWellNetworkCoupler.WellStatus;
import neqsim.process.equipment.reservoir.InflowPerformance;
import neqsim.process.equipment.reservoir.WellFlow;
import neqsim.process.equipment.reservoir.WellSystem;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Acceptance tests for live production and injection wells coupled to the canonical field graph.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class FieldWellNetworkCouplerTest {
  /**
   * Build a lean-gas fluid for production tests.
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
   * Build a water fluid for injection tests.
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

  /**
   * Build a live production topology with one well, manifold and host boundary.
   *
   * @return production topology
   */
  private FieldNetworkTopology productionTopology() {
    return productionTopology(70.0);
  }

  /**
   * Build a live production topology with a selected initial well-node pressure.
   *
   * @param initialPressureBara initial free-node pressure in bara
   * @return production topology
   */
  private FieldNetworkTopology productionTopology(double initialPressureBara) {
    FieldNetworkTopology topology = new FieldNetworkTopology("live production network");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(gas(150.0));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(1.0);
    topology.addLiveWellNode("producer", "XT-701", NodeRole.PRODUCTION_WELL, Service.PRODUCTION, initialPressureBara,
        -250.0);
    topology.addJunction("manifold", "MA-701", NodeRole.MANIFOLD, Service.PRODUCTION, -250.0);
    topology.addFixedPressureSink("host", "HOST-01", NodeRole.HOST, Service.PRODUCTION, 45.0, 0.0);
    topology.addPipe("branch", "FL-701", EdgeRole.FLOWLINE, Service.PRODUCTION, FlowDirection.FROM_TO, "producer",
        "production", "manifold", "slot-1", 1500.0, 0.20, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    topology.addPipe("riser", "RI-701", EdgeRole.RISER, Service.PRODUCTION, FlowDirection.FROM_TO, "manifold", "riser",
        "host", "arrival", 500.0, 0.25, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    return topology;
  }

  /** Couple a live WellSystem and preserve inner IPR/VLP and network residual evidence. */
  @Test
  void couplesWellSystemToProductionNetwork() {
    FieldNetworkTopology topology = productionTopology();
    Stream reservoir = new Stream("production reservoir", gas(220.0));
    reservoir.setFlowRate(0.05, "MSm3/day");
    reservoir.run();
    WellSystem well = new WellSystem("live WellSystem", reservoir);
    well.setProductionIndex(0.08, "Sm3/day/bar2");
    well.setTubingLength(1800.0, "m");
    well.setTubingDiameter(0.12, "m");

    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setRelaxationFactor(0.6);
    coupler.setTolerances(1.0e-5, 1.0e-4);
    coupler.bindProductionWell("producer", well);
    CouplingResult result = coupler.run();

    assertTrue(result.isConverged(), result.getMessage());
    assertTrue(topology.getHydraulicNetwork().isConverged());
    assertTrue(result.getIterations() > 1);
    assertTrue(result.getMaximumRateResidualKgS() <= 1.0e-5);
    assertTrue(result.getMaximumPressureResidualBar() <= 1.0e-4);
    assertEquals(0.0, result.getMassBalanceResidualKgS(), 1.0e-8);
    assertEquals(result.getIterations(), result.getIterationHistory().size());
    CouplingIteration finalIteration = result.getIterationHistory().get(result.getIterationHistory().size() - 1);
    assertEquals(result.getMaximumRateResidualKgS(), finalIteration.getMaximumRateResidualKgS(), 0.0);
    assertEquals(result.getMaximumPressureResidualBar(), finalIteration.getMaximumPressureResidualBar(), 0.0);
    assertEquals(result.getNetworkResidualPa(), finalIteration.getNetworkResidualPa(), 0.0);
    assertEquals(result.getMassBalanceResidualKgS(), finalIteration.getMassBalanceResidualKgS(), 0.0);
    assertTrue(finalIteration.isNetworkConverged());
    assertThrows(UnsupportedOperationException.class, () -> result.getIterationHistory().clear());
    assertThrows(UnsupportedOperationException.class, () -> finalIteration.getWellResults().clear());
    WellResult evidence = result.getWellResults().get(0);
    assertEquals(WellStatus.FLOWING, evidence.getStatus());
    assertTrue(evidence.isInnerConverged());
    assertTrue(Math.abs(evidence.getInnerPressureResidualBar()) < 0.1);
    assertTrue(evidence.getInnerIterations() > 0);
    assertEquals(evidence.getAppliedRateKgS(), topology.getHydraulicNetwork().getPipe("branch").getFlowRate(), 1.0e-8);
    assertSame(well, topology.getBoundEquipment("producer"));
  }

  /** Equivalent linear PI units must retain tubing and outer-network pressure closure. */
  @Test
  void preservesLinearProductivityUnitsAndTubingClosureInCoupledNetwork() {
    double standardProductivity = 500.0;
    SystemInterface conversionFluid = gas(220.0);
    double massProductivity = standardProductivity * conversionFluid.getMolarMass()
        * ThermodynamicConstantsInterface.atm
        / (ThermodynamicConstantsInterface.R * ThermodynamicConstantsInterface.standardStateTemperature * 24.0);
    double[] productivities = {standardProductivity, massProductivity};
    String[] productivityUnits = {"Sm3/day/bar", "kg/hr/bar"};

    for (WellSystem.VLPSolverMode mode : new WellSystem.VLPSolverMode[] {WellSystem.VLPSolverMode.HAGEDORN_BROWN,
        WellSystem.VLPSolverMode.BEGGS_BRILL}) {
      WellResult[] evidence = new WellResult[productivities.length];
      for (int unitIndex = 0; unitIndex < productivities.length; unitIndex++) {
        FieldNetworkTopology topology = productionTopology();
        Stream reservoir = new Stream("linear PI reservoir", gas(220.0));
        reservoir.setFlowRate(0.05, "MSm3/day");
        reservoir.run();
        WellSystem well = new WellSystem("linear PI " + mode + " " + productivityUnits[unitIndex], reservoir);
        well.setProductionIndex(productivities[unitIndex], productivityUnits[unitIndex]);
        well.setTubingLength(1800.0, "m");
        well.setTubingDiameter(0.12, "m");
        well.setInclination(90.0);
        well.setVLPSolverMode(mode);

        FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
        coupler.setRelaxationFactor(0.6);
        coupler.setTolerances(1.0e-5, 1.0e-4);
        coupler.bindProductionWell("producer", well);
        CouplingResult result = coupler.run();

        assertTrue(result.isConverged(), mode + " " + productivityUnits[unitIndex] + ": " + result.getMessage());
        assertTrue(topology.getHydraulicNetwork().isConverged());
        assertEquals(0.0, result.getMassBalanceResidualKgS(), 1.0e-8);
        assertTrue(result.getMaximumRateResidualKgS() <= 1.0e-5);
        assertTrue(result.getMaximumPressureResidualBar() <= 1.0e-4);
        evidence[unitIndex] = result.getWellResults().get(0);
        assertEquals(WellStatus.FLOWING, evidence[unitIndex].getStatus());
        assertTrue(evidence[unitIndex].isInnerConverged());
        assertTrue(Math.abs(evidence[unitIndex].getInnerPressureResidualBar()) < 0.1);
        assertTrue(evidence[unitIndex].getInnerIterations() > 0);
        assertEquals(evidence[unitIndex].getNodePressureBara(), well.getWellheadPressure("bara"), 1.0e-8);
        assertTrue(well.getBottomHolePressure("bara") > well.getWellheadPressure("bara") + 5.0);
        assertEquals(well.getOperatingFlowRate("kg/hr"), well.getOutletStream().getFlowRate("kg/hr"), 1.0e-5);

        double drawdownBar = 220.0 - well.getBottomHolePressure("bara");
        if (unitIndex == 0) {
          assertEquals(standardProductivity * drawdownBar, well.getOperatingFlowRate("Sm3/day"), 1.0e-3);
        } else {
          assertEquals(massProductivity * drawdownBar, well.getOperatingFlowRate("kg/hr"), 1.0e-3);
        }
      }

      assertEquals(evidence[0].getNodePressureBara(), evidence[1].getNodePressureBara(), 1.0e-6);
      assertEquals(evidence[0].getTargetRateKgS(), evidence[1].getTargetRateKgS(), 1.0e-8);
      assertEquals(evidence[0].getAppliedRateKgS(), evidence[1].getAppliedRateKgS(), 1.0e-8);
    }
  }

  /** Cold starts from different well-node pressures must converge to the same live operating point. */
  @Test
  void retainsColdStartConvergenceEvidence() {
    CouplingResult lowStart = runWellSystemCase(55.0);
    CouplingResult highStart = runWellSystemCase(150.0);

    assertTrue(lowStart.isConverged(), lowStart.getMessage());
    assertTrue(highStart.isConverged(), highStart.getMessage());
    assertEquals(lowStart.getWellResults().get(0).getNodePressureBara(),
        highStart.getWellResults().get(0).getNodePressureBara(), 2.0e-4);
    assertEquals(lowStart.getWellResults().get(0).getTargetRateKgS(),
        highStart.getWellResults().get(0).getTargetRateKgS(), 2.0e-5);
    assertEquals(0.0, lowStart.getMassBalanceResidualKgS(), 1.0e-8);
    assertEquals(0.0, highStart.getMassBalanceResidualKgS(), 1.0e-8);
    assertEquals(lowStart.getIterations(), lowStart.getIterationHistory().size());
    assertEquals(highStart.getIterations(), highStart.getIterationHistory().size());
    assertTrue(Math.abs(lowStart.getIterationHistory().get(0).getMaximumPressureResidualBar()
        - highStart.getIterationHistory().get(0).getMaximumPressureResidualBar()) > 1.0);
    for (CouplingIteration iteration : lowStart.getIterationHistory()) {
      assertEquals(1, iteration.getWellResults().size());
      assertTrue(Double.isFinite(iteration.getMaximumRateResidualKgS()));
      assertTrue(Double.isFinite(iteration.getMaximumPressureResidualBar()));
      assertTrue(Double.isFinite(iteration.getNetworkResidualPa()));
      assertEquals(0.0, iteration.getMassBalanceResidualKgS(), 1.0e-8);
      assertTrue(iteration.getWellResults().get(0).isInnerConverged());
    }
  }

  /** Iteration limits must retain rejected evidence without claiming convergence. */
  @Test
  void retainsIterationLimitEvidence() {
    FieldNetworkTopology topology = productionTopology(150.0);
    Stream reservoir = new Stream("limited reservoir", gas(220.0));
    reservoir.setFlowRate(0.05, "MSm3/day");
    reservoir.run();
    WellSystem well = new WellSystem("limited well", reservoir);
    well.setProductionIndex(0.08, "Sm3/day/bar2");
    well.setTubingLength(1800.0, "m");
    well.setTubingDiameter(0.12, "m");
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setMaximumIterations(1);
    coupler.bindProductionWell("producer", well);

    CouplingResult result = coupler.run();

    assertFalse(result.isConverged());
    assertEquals(1, result.getIterations());
    assertEquals(1, result.getIterationHistory().size());
    CouplingIteration iteration = result.getIterationHistory().get(0);
    assertEquals(1, iteration.getIteration());
    assertEquals(result.getMaximumRateResidualKgS(), iteration.getMaximumRateResidualKgS(), 0.0);
    assertEquals(result.getMaximumPressureResidualBar(), iteration.getMaximumPressureResidualBar(), 0.0);
    assertEquals(result.getWellResults().get(0).getAppliedRateKgS(),
        iteration.getWellResults().get(0).getAppliedRateKgS(), 0.0);
  }

  /**
   * Run one live WellSystem case from a selected free-node pressure.
   *
   * @param initialPressureBara initial well-node pressure in bara
   * @return coupled result
   */
  private CouplingResult runWellSystemCase(double initialPressureBara) {
    FieldNetworkTopology topology = productionTopology(initialPressureBara);
    Stream reservoir = new Stream("cold-start reservoir", gas(220.0));
    reservoir.setFlowRate(0.05, "MSm3/day");
    reservoir.run();
    WellSystem well = new WellSystem("cold-start well", reservoir);
    well.setProductionIndex(0.08, "Sm3/day/bar2");
    well.setTubingLength(1800.0, "m");
    well.setTubingDiameter(0.12, "m");
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setRelaxationFactor(0.6);
    coupler.setTolerances(1.0e-5, 1.0e-4);
    coupler.bindProductionWell("producer", well);
    return coupler.run();
  }

  /** Couple live production WellFlow equipment and retain its real source-fluid state. */
  @Test
  void couplesProductionWellFlowToNetwork() {
    FieldNetworkTopology topology = productionTopology();
    Stream reservoir = new Stream("WellFlow reservoir", gas(200.0));
    reservoir.setFlowRate(0.01, "MSm3/day");
    reservoir.run();
    WellFlow well = new WellFlow("production WellFlow");
    well.setInletStream(reservoir);
    well.setWellProductionIndex(1.0e-7);

    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setRelaxationFactor(0.7);
    coupler.bindProductionWell("producer", well);
    CouplingResult result = coupler.run();

    assertTrue(result.isConverged(), result.getMessage());
    assertEquals(WellStatus.FLOWING, result.getWellResults().get(0).getStatus());
    assertTrue(result.getWellResults().get(0).getTargetRateKgS() > 0.0);
    assertEquals(0.0, result.getMassBalanceResidualKgS(), 1.0e-8);
    assertTrue(topology.getHydraulicNetwork().getNodeFluid("producer").hasComponent("methane"));
  }

  /** A previously configured liquid IPR must not impose its mass basis on a selected gas IPR. */
  @Test
  void couplesGasWellAfterSelectingDifferentInflowModel() {
    FieldNetworkTopology topology = productionTopology();
    Stream reservoir = new Stream("switched WellFlow reservoir", gas(200.0));
    reservoir.setFlowRate(0.01, "MSm3/day");
    reservoir.run();
    WellFlow well = new WellFlow("switched WellFlow");
    well.setInletStream(reservoir);
    well.setInflowPerformance(InflowPerformance.vogel(10.0, 200.0));
    assertTrue(well.usesLiquidInflowPerformance());
    assertFalse(well.hasProducedMassPerStockTankVolume());
    well.setFetkovichParameters(1.0e-7, 1.0, 200.0);
    assertFalse(well.usesLiquidInflowPerformance());

    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setRelaxationFactor(0.7);
    coupler.bindProductionWell("producer", well);
    CouplingResult result = coupler.run();

    assertTrue(result.isConverged(), result.getMessage());
    assertEquals(WellStatus.FLOWING, result.getWellResults().get(0).getStatus());
    assertTrue(result.getWellResults().get(0).getTargetRateKgS() > 0.0);
    assertEquals(0.0, result.getMassBalanceResidualKgS(), 1.0e-8);
  }

  /** Verify the live production operating point responds monotonically to host backpressure. */
  @Test
  void higherHostBackpressureReducesProduction() {
    FieldNetworkTopology topology = productionTopology();
    Stream reservoir = new Stream("backpressure reservoir", gas(220.0));
    reservoir.setFlowRate(0.05, "MSm3/day");
    reservoir.run();
    WellSystem well = new WellSystem("backpressure well", reservoir);
    well.setProductionIndex(0.08, "Sm3/day/bar2");
    well.setTubingLength(1800.0, "m");
    well.setTubingDiameter(0.12, "m");
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setRelaxationFactor(0.7);
    coupler.bindProductionWell("producer", well);

    CouplingResult lowBackpressure = coupler.run();
    double lowBackpressureRate = lowBackpressure.getWellResults().get(0).getTargetRateKgS();
    topology.getHydraulicNetwork().setNodePressure("host", 70.0);
    CouplingResult highBackpressure = coupler.run();
    double highBackpressureRate = highBackpressure.getWellResults().get(0).getTargetRateKgS();

    assertTrue(lowBackpressure.isConverged());
    assertTrue(highBackpressure.isConverged());
    assertTrue(highBackpressureRate < lowBackpressureRate,
        "Production rate must fall when the fixed host backpressure increases");
    assertEquals(0.0, highBackpressure.getMassBalanceResidualKgS(), 1.0e-8);
  }

  /** Fail acceptance when a production WellFlow exceeds its configured BHP envelope. */
  @Test
  void reportsProductionBottomHolePressureLimit() {
    FieldNetworkTopology topology = productionTopology();
    Stream reservoir = new Stream("BHP-limited reservoir", gas(200.0));
    reservoir.setFlowRate(0.01, "MSm3/day");
    reservoir.run();
    WellFlow well = new WellFlow("BHP-limited WellFlow");
    well.setInletStream(reservoir);
    well.setWellProductionIndex(1.0e-7);
    well.setMaxDrawdown(20.0, "bar");
    well.setMinBottomHolePressure(180.0, "bara");
    well.useWellConstraints();

    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setMaximumIterations(8);
    coupler.bindProductionWell("producer", well);
    CouplingResult result = coupler.run();

    assertFalse(result.isConverged());
    assertEquals(WellStatus.BHP_LIMIT_EXCEEDED, result.getWellResults().get(0).getStatus());
    assertTrue(well.getDrawdown() > well.getMaxDrawdown());
    assertTrue(well.getBottomHolePressure() < well.getMinBottomHolePressure());
  }

  /** Couple multi-zone injection WellFlow and conserve the accepted network flow. */
  @Test
  void couplesInjectionWellFlowAndReportsAllocation() {
    FieldNetworkTopology topology = new FieldNetworkTopology("live water injection network");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(water(180.0));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(1.0);
    topology.addPressureSource("pump", "P-801", NodeRole.INJECTION_SOURCE, Service.INJECTION, 180.0, 0.0, 0.0);
    topology.addLiveWellNode("injector", "XT-801", NodeRole.INJECTION_WELL, Service.INJECTION, 145.0, -200.0);
    topology.addPipe("injection-line", "WI-801", EdgeRole.PIPELINE, Service.INJECTION, FlowDirection.FROM_TO, "pump",
        "discharge", "injector", "injection", 2500.0, 0.20, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);

    Stream targetZone = new Stream("target zone", water(100.0));
    Stream thiefZone = new Stream("thief zone", water(110.0));
    WellFlow well = new WellFlow("multi-zone injector");
    well.setInletStream(new Stream("injection fluid", water(180.0)));
    well.addInjectionZone("target", targetZone, 100.0, 7.0e-10, 210.0);
    well.addInjectionZone("thief", thiefZone, 110.0, 3.0e-10, 205.0);
    well.setTargetZone("target");

    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setRelaxationFactor(0.6);
    coupler.bindInjectionWell("injector", well);
    // Resolve this small synthetic water rate before comparing cold/restarted operating points.
    coupler.setTolerances(1.0e-10, 1.0e-6);
    coupler.setMaximumIterations(100);
    CouplingResult result = coupler.run();

    assertTrue(result.isConverged(), result.getMessage());
    assertEquals(WellStatus.FLOWING, result.getWellResults().get(0).getStatus());
    assertFalse(well.getZoneFractureRisk()[0]);
    assertFalse(well.getZoneFractureRisk()[1]);
    assertEquals(1.0, well.getZoneAllocationFractions()[0] + well.getZoneAllocationFractions()[1], 1.0e-12);
    assertTrue(well.getInjectionEfficiency() > 0.5);
    assertEquals(result.getWellResults().get(0).getAppliedRateKgS(), network.getPipe("injection-line").getFlowRate(),
        1.0e-8);
    assertEquals(0.0, result.getMassBalanceResidualKgS(), 1.0e-8);
    assertEquals(result.getIterations(), result.getIterationHistory().size());
    for (CouplingIteration iteration : result.getIterationHistory()) {
      assertTrue(iteration.isNetworkConverged());
      assertEquals(0.0, iteration.getMassBalanceResidualKgS(), 1.0e-8);
      assertTrue(iteration.getWellResults().get(0).isInnerConverged());
      assertEquals(WellStatus.FLOWING, iteration.getWellResults().get(0).getStatus());
    }

    // The process adapter delegates to coupler.copy(), which must retain the injection definition.
    FieldWellNetworkProcessUnit original = new FieldWellNetworkProcessUnit("live injector", coupler);
    FieldWellNetworkProcessUnit copy = (FieldWellNetworkProcessUnit) original.copy();
    WellFlow copiedWell = (WellFlow) copy.getTopology().getBoundEquipment("injector");
    assertEquals(2, copiedWell.getNumberOfLayers());
    assertNotSame(well, copiedWell);
    assertNotSame(well.getLayer(0).stream, copiedWell.getLayer(0).stream);
    assertEquals(topology.getEdge("injection-line").getEquipmentTag(),
        copy.getTopology().getEdge("injection-line").getEquipmentTag());
    copy.run();
    assertTrue(copy.solved(), copy.getLastCouplingResult().getMessage());
    double copiedBaseline = copy.getHydraulicNetwork().getPipe("injection-line").getFlowRate();
    assertEquals(network.getPipe("injection-line").getFlowRate(), copiedBaseline, 1.0e-6);
    assertEquals(0.0, copy.getLastCouplingResult().getMassBalanceResidualKgS(), 1.0e-8);
    copiedWell.getLayer(0).setReservoirPressure(120.0, "bara");
    copy.run();
    assertTrue(copy.solved(), copy.getLastCouplingResult().getMessage());
    assertTrue(copy.getHydraulicNetwork().getPipe("injection-line").getFlowRate() < copiedBaseline);
    assertEquals(100.0, well.getLayer(0).getReservoirPressure("bara"), 0.0);
    copiedWell.getLayer(0).setReservoirPressure(100.0, "bara");
    copy.run();
    assertTrue(copy.solved(), copy.getLastCouplingResult().getMessage());
    assertEquals(copiedBaseline, copy.getHydraulicNetwork().getPipe("injection-line").getFlowRate(), 1.0e-6);
    copiedWell.getLayer(0).setFracturePressure(140.0, "bara");
    copy.run();
    assertFalse(copy.solved(), "A copied injector must retain its fracture-limit acceptance path");
    assertFalse(well.getZoneFractureRisk()[0]);
  }

  /** Fail the coupled acceptance result when injection pressure exceeds a zone fracture limit. */
  @Test
  void reportsInjectionFractureLimit() {
    FieldNetworkTopology topology = new FieldNetworkTopology("fracture-limited injection");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(water(180.0));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    topology.addPressureSource("pump", "P-802", NodeRole.INJECTION_SOURCE, Service.INJECTION, 180.0, 0.0, 0.0);
    topology.addLiveWellNode("injector", "XT-802", NodeRole.INJECTION_WELL, Service.INJECTION, 150.0, -100.0);
    topology.addPipe("line", "WI-802", EdgeRole.PIPELINE, Service.INJECTION, FlowDirection.FROM_TO, "pump", "discharge",
        "injector", "injection", 100.0, 0.30, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    WellFlow well = new WellFlow("fracture-limited injector");
    well.setInletStream(new Stream("fracture case injection fluid", water(180.0)));
    well.addInjectionZone("zone", new Stream("zone", water(100.0)), 100.0, 1.0e-10, 140.0);

    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setMaximumIterations(8);
    coupler.bindInjectionWell("injector", well);
    CouplingResult result = coupler.run();

    assertFalse(result.isConverged());
    assertEquals(WellStatus.FRACTURE_LIMIT_EXCEEDED, result.getWellResults().get(0).getStatus());
    assertTrue(well.getZoneFractureRisk()[0]);
  }

  /** Reject injection coupling when the well and network thermodynamic fluid definitions differ. */
  @Test
  void rejectsIncompatibleInjectionFluid() {
    FieldNetworkTopology topology = new FieldNetworkTopology("incompatible injection fluid");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(water(180.0));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    topology.addPressureSource("pump", "P-803", NodeRole.INJECTION_SOURCE, Service.INJECTION, 180.0, 0.0, 0.0);
    topology.addLiveWellNode("injector", "XT-803", NodeRole.INJECTION_WELL, Service.INJECTION, 150.0, -100.0);
    topology.addPipe("line", "WI-803", EdgeRole.PIPELINE, Service.INJECTION, FlowDirection.FROM_TO, "pump", "discharge",
        "injector", "injection", 100.0, 0.30, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    WellFlow well = new WellFlow("gas well on water network");
    well.setInletStream(new Stream("incompatible methane injection", gas(180.0)));
    well.addInjectionZone("zone", new Stream("zone", water(100.0)), 100.0, 1.0e-10, 210.0);

    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setMaximumIterations(3);
    coupler.bindInjectionWell("injector", well);
    CouplingResult result = coupler.run();

    assertFalse(result.isConverged());
    assertEquals(WellStatus.FLUID_INCOMPATIBLE, result.getWellResults().get(0).getStatus());
    assertTrue(result.getWellResults().get(0).getMessage().contains("component identity"));
    assertEquals(0.0, result.getWellResults().get(0).getTargetRateKgS(), 0.0);
  }

  /**
   * Qualify mixed full-correlation production wells through unequal branches and one shared riser.
   *
   * <p>
   * The two cold starts deliberately use different pressure guesses. Agreement of both final well rates and wellhead
   * pressures demonstrates that inner IPR/VLP closure is nested inside the common outer network fixed point rather than
   * inherited from an initial node pressure.
   * </p>
   */
  @Test
  void couplesMixedVlpProducersThroughTypedManifoldAndSharedRiser() {
    double[] hostPressuresBara = {45.0, 65.0};
    double[] precedingRatesKgS = null;
    for (double hostPressureBara : hostPressuresBara) {
      CoupledProductionCase lowStart = runMixedVlpProductionCase(hostPressureBara, 60.0, 58.0);
      CoupledProductionCase highStart = runMixedVlpProductionCase(hostPressureBara, 140.0, 130.0);

      assertTrue(lowStart.result.isConverged(), lowStart.result.getMessage());
      assertTrue(highStart.result.isConverged(), highStart.result.getMessage());
      assertEquals(NodeRole.MANIFOLD, lowStart.topology.getNode("manifold").getRole());
      assertEquals(EdgeRole.RISER, lowStart.topology.getEdge("shared-riser").getRole());

      double[] ratesKgS = new double[2];
      for (int wellIndex = 0; wellIndex < 2; wellIndex++) {
        WellResult lowWell = lowStart.result.getWellResults().get(wellIndex);
        WellResult highWell = highStart.result.getWellResults().get(wellIndex);
        assertEquals(WellStatus.FLOWING, lowWell.getStatus());
        assertTrue(lowWell.isInnerConverged());
        assertTrue(Math.abs(lowWell.getInnerPressureResidualBar()) < 0.1);
        assertEquals(lowWell.getTargetRateKgS(), highWell.getTargetRateKgS(), 2.0e-5);
        assertEquals(lowWell.getNodePressureBara(), highWell.getNodePressureBara(), 2.0e-4);
        assertEquals(lowWell.getAppliedRateKgS(),
            lowStart.topology.getHydraulicNetwork().getPipe("branch-" + (wellIndex + 1)).getFlowRate(), 1.0e-8);
        // The hydraulic balance uses applied rates. VLP targets can differ by the outer solver tolerance.
        ratesKgS[wellIndex] = lowWell.getAppliedRateKgS();
      }

      double sharedRiserRate = lowStart.topology.getHydraulicNetwork().getPipe("shared-riser").getFlowRate();
      assertEquals(ratesKgS[0] + ratesKgS[1], sharedRiserRate, 1.0e-8);
      assertEquals(0.0, lowStart.result.getMassBalanceResidualKgS(), 1.0e-8);
      assertEquals(0.0, highStart.result.getMassBalanceResidualKgS(), 1.0e-8);
      assertTrue(lowStart.result.getMaximumRateResidualKgS() <= 1.0e-5);
      assertTrue(lowStart.result.getMaximumPressureResidualBar() <= 1.0e-4);
      if (precedingRatesKgS != null) {
        assertTrue(ratesKgS[0] < precedingRatesKgS[0]);
        assertTrue(ratesKgS[1] < precedingRatesKgS[1]);
      }
      precedingRatesKgS = ratesKgS;
    }
  }

  /** Run one mixed-VLP field from selected host and well-node pressure guesses. */
  private CoupledProductionCase runMixedVlpProductionCase(double hostPressureBara, double firstGuessBara,
      double secondGuessBara) {
    FieldNetworkTopology topology = new FieldNetworkTopology("mixed-VLP production network");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(gas(150.0));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(1.0);
    topology.addLiveWellNode("producer-1", "XT-711", NodeRole.PRODUCTION_WELL, Service.PRODUCTION, firstGuessBara,
        -250.0);
    topology.addLiveWellNode("producer-2", "XT-712", NodeRole.PRODUCTION_WELL, Service.PRODUCTION, secondGuessBara,
        -250.0);
    topology.addJunction("manifold", "MA-711", NodeRole.MANIFOLD, Service.PRODUCTION, -250.0);
    topology.addFixedPressureSink("host", "HOST-11", NodeRole.HOST, Service.PRODUCTION, hostPressureBara, 0.0);
    topology.addPipe("branch-1", "FL-711", EdgeRole.FLOWLINE, Service.PRODUCTION, FlowDirection.FROM_TO, "producer-1",
        "production", "manifold", "slot-1", 1200.0, 0.20, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    topology.addPipe("branch-2", "FL-712", EdgeRole.FLOWLINE, Service.PRODUCTION, FlowDirection.FROM_TO, "producer-2",
        "production", "manifold", "slot-2", 2200.0, 0.18, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    topology.addPipe("shared-riser", "RI-711", EdgeRole.RISER, Service.PRODUCTION, FlowDirection.FROM_TO, "manifold",
        "riser", "host", "arrival", 500.0, 0.25, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);

    WellSystem firstWell = productionWell("Hagedorn-Brown producer", 500.0, WellSystem.VLPSolverMode.HAGEDORN_BROWN);
    WellSystem secondWell = productionWell("Beggs-Brill producer", 320.0, WellSystem.VLPSolverMode.BEGGS_BRILL);
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setRelaxationFactor(0.6);
    coupler.setTolerances(1.0e-5, 1.0e-4);
    coupler.bindProductionWell("producer-1", firstWell);
    coupler.bindProductionWell("producer-2", secondWell);
    return new CoupledProductionCase(topology, coupler.run());
  }

  /** Build one full-correlation production well with a linear standard-volume productivity. */
  private WellSystem productionWell(String name, double productivitySm3DayBar, WellSystem.VLPSolverMode mode) {
    Stream reservoir = new Stream(name + " reservoir", gas(220.0));
    reservoir.setFlowRate(0.05, "MSm3/day");
    reservoir.run();
    WellSystem well = new WellSystem(name, reservoir);
    well.setProductionIndex(productivitySm3DayBar, "Sm3/day/bar");
    well.setTubingLength(1800.0, "m");
    well.setTubingDiameter(0.12, "m");
    well.setInclination(90.0);
    well.setVLPSolverMode(mode);
    return well;
  }

  /** Coupled topology and immutable result for one cold-start realization. */
  private static final class CoupledProductionCase {
    private final FieldNetworkTopology topology;
    private final CouplingResult result;

    private CoupledProductionCase(FieldNetworkTopology topology, CouplingResult result) {
      this.topology = topology;
      this.result = result;
    }
  }

  /**
   * Report a physically shut-in WellSystem without injecting a negative production rate.
   *
   * <p>
   * A shut-in well leaves a zero-flow branch whose pressures follow from the static head to the fixed host boundary.
   * That state is a valid converged operating point. The shut-in condition is carried by the well status.
   * </p>
   */
  @Test
  void reportsShutInProductionWell() {
    FieldNetworkTopology topology = productionTopology();
    Stream depletedReservoir = new Stream("depleted reservoir", gas(35.0));
    depletedReservoir.run();
    WellSystem well = new WellSystem("shut-in well", depletedReservoir);
    well.setProductionIndex(0.1, "Sm3/day/bar2");

    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.bindProductionWell("producer", well);
    CouplingResult result = coupler.run();

    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    assertTrue(result.isConverged(), result.getMessage());
    assertEquals(WellStatus.SHUT_IN, result.getWellResults().get(0).getStatus());
    assertEquals(0.0, result.getWellResults().get(0).getTargetRateKgS(), 0.0);
    assertEquals(0.0, network.getPipe("branch").getFlowRate(), 1.0e-10);
    assertEquals(0.0, network.getPipe("riser").getFlowRate(), 1.0e-10);
    assertEquals(0.0, result.getMassBalanceResidualKgS(), 1.0e-10);
    assertEquals(45.0, network.getNodePressure("host"), 1.0e-12);
    double staticHeadBar = network.getNodePressure("producer") - network.getNodePressure("host");
    assertTrue(staticHeadBar > 0.5 && staticHeadBar < 5.0,
        "The shut-in wellhead 250 m below the host carries the static gas head, got " + staticHeadBar + " bar");
    assertEquals(network.getNodePressure("manifold"), network.getNodePressure("producer"), 1.0e-6);
  }

  /** Preserve live-well node semantics on replay while requiring runtime equipment rebinding. */
  @Test
  void replayPreservesPressureUnknownButNotRuntimeBinding() {
    FieldNetworkTopology topology = productionTopology();
    Stream reservoir = new Stream("replay reservoir", gas(200.0));
    reservoir.run();
    WellSystem well = new WellSystem("runtime-only well", reservoir);
    topology.bindEquipment("producer", well);

    FieldNetworkTopology replay = topology.copyDefinition();

    assertEquals(NodeRole.PRODUCTION_WELL, replay.getNode("producer").getRole());
    assertEquals(LoopedPipeNetwork.NodeType.SOURCE, replay.getHydraulicNetwork().getNode("producer").getType());
    assertFalse(replay.getHydraulicNetwork().getNode("producer").isPressureFixed());
    assertEquals(70.0, replay.getHydraulicNetwork().getNodePressure("producer"), 1.0e-12);
    assertNull(replay.getBoundEquipment("producer"));
  }

  /** Reject semantic service mismatches and fixed-pressure pseudo-wells before execution. */
  @Test
  void validatesLiveWellBindingsAndPressureUnknowns() {
    FieldNetworkTopology topology = productionTopology();
    WellFlow injection = new WellFlow("wrong service");
    injection.setInletStream(new Stream("wrong service injection fluid", water(180.0)));
    injection.addInjectionZone("zone", new Stream("zone", water(100.0)), 100.0, 1.0e-10, 200.0);
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);

    assertThrows(IllegalArgumentException.class, () -> coupler.bindInjectionWell("producer", injection));
    assertThrows(IllegalArgumentException.class,
        () -> topology.addLiveWellNode("wrong-role", "MA-1", NodeRole.MANIFOLD, Service.PRODUCTION, 50.0, 0.0));
    assertThrows(IllegalArgumentException.class, () -> topology.addLiveWellNode("wrong-service", "XT-1",
        NodeRole.PRODUCTION_WELL, Service.INJECTION, 50.0, 0.0));
  }
}
