package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.FieldNetworkTopology.EdgeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.FlowDirection;
import neqsim.process.equipment.network.FieldNetworkTopology.NodeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.Service;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;
import neqsim.process.equipment.network.LoopedPipeNetwork.PipeModelType;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.EdgeComparison;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.HydraulicMeshBoundAssessment;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.HydraulicMeshEnvelopeAssessment;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.HydraulicMeshTolerance;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.HydraulicMeshToleranceBasis;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.HydraulicObservedMeshBound;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.HydraulicSpatialConvergenceReport;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.MeshSensitivityResult;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.ModelProfiles;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.Result;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.TransientTimeStepResult;
import neqsim.process.equipment.network.NetworkHydraulicModelComparison.TransientTimeStepSensitivityResult;
import neqsim.process.equipment.network.TwoFluidPipeNetworkRefinementStudy.ProfileQuantity;
import neqsim.process.equipment.network.TwoFluidPipeNetworkRefinementStudy.SpatialConvergenceStatus;
import neqsim.process.equipment.pipeline.TwoFluidConservativeEnergyReport;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidSection;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TimeIntegrator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Field-scale acceptance checks for same-topology hydraulic model comparison. */
class NetworkHydraulicModelComparisonTest {
  /**
   * Create a rich production fluid.
   *
   * @param methane methane mole fraction
   * @return SRK fluid with normalized methane/n-heptane composition
   */
  private SystemInterface richFluid(double methane) {
    SystemInterface fluid = new SystemSrkEos(303.15, 120.0);
    fluid.addComponent("methane", methane);
    fluid.addComponent("n-heptane", 1.0 - methane);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Create a methane/CO2 injection fluid.
   *
   * @param carbonDioxide CO2 mole fraction
   * @return SRK fluid with normalized methane/CO2 composition
   */
  private SystemInterface carbonDioxideFluid(double carbonDioxide) {
    return carbonDioxideFluid(carbonDioxide, 303.15, 160.0);
  }

  /**
   * Create a methane/CO2 injection fluid at specified conditions.
   *
   * @param carbonDioxide CO2 mole fraction
   * @param temperatureK temperature in K
   * @param pressureBara pressure in bara
   * @return SRK fluid with normalized methane/CO2 composition
   */
  private SystemInterface carbonDioxideFluid(double carbonDioxide, double temperatureK, double pressureBara) {
    SystemInterface fluid = new SystemSrkEos(temperatureK, pressureBara);
    fluid.addComponent("methane", 1.0 - carbonDioxide);
    fluid.addComponent("CO2", carbonDioxide);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Create a two-well, conservative-template, flowline and riser topology.
   *
   * @param totalRateKgS total field production rate in kg/s
   * @return typed field topology
   */
  private FieldNetworkTopology topology(double totalRateKgS) {
    FieldNetworkTopology topology = new FieldNetworkTopology("qualification tieback");
    topology.addPressureSource("well-a", "WI-A", NodeRole.PRODUCTION_WELL, Service.PRODUCTION, 120.0,
        totalRateKgS * 1800.0, -100.0);
    topology.addPressureSource("well-b", "WI-B", NodeRole.PRODUCTION_WELL, Service.PRODUCTION, 120.0,
        totalRateKgS * 1800.0, -100.0);
    topology.addJunction("template", "TM-01", NodeRole.TEMPLATE, Service.PRODUCTION, -100.0);
    topology.addJunction("plet", "PLET-01", NodeRole.PLET, Service.PRODUCTION, -100.0);
    topology.addDemandSink("host", "HOST-01", NodeRole.HOST, Service.PRODUCTION, totalRateKgS * 3600.0, 0.0);

    NetworkPipe branchA = topology.addPipe("branch-a", "FL-A", EdgeRole.FLOWLINE, Service.PRODUCTION,
        FlowDirection.FROM_TO, "well-a", "out", "template", "in-a", 500.0, 0.20, PipeModelType.BEGGS_BRILL);
    NetworkPipe branchB = topology.addPipe("branch-b", "FL-B", EdgeRole.FLOWLINE, Service.PRODUCTION,
        FlowDirection.FROM_TO, "well-b", "out", "template", "in-b", 500.0, 0.20, PipeModelType.BEGGS_BRILL);
    NetworkPipe flowline = topology.addPipe("flowline", "PL-01", EdgeRole.PIPELINE, Service.PRODUCTION,
        FlowDirection.FROM_TO, "template", "out", "plet", "in", 20000.0, 0.30, PipeModelType.DARCY_WEISBACH);
    NetworkPipe riser = topology.addPipe("riser", "RI-01", EdgeRole.RISER, Service.PRODUCTION, FlowDirection.FROM_TO,
        "plet", "out", "host", "in", 500.0, 0.25, PipeModelType.DARCY_WEISBACH);
    branchA.setMultiphaseSegments(4);
    branchB.setMultiphaseSegments(4);
    flowline.setMultiphaseSegments(8);
    flowline.setAmbientTemperature(277.15);
    flowline.setOverallHeatTransferCoeff(2.0);
    flowline.setElevationProfile(new double[] {0.0, 4000.0, 9000.0, 14000.0, 20000.0},
        new double[] {-100.0, -140.0, -80.0, -160.0, -100.0});
    flowline.setAmbientTemperatureProfile(new double[] {0.0, 9000.0, 20000.0}, new double[] {277.15, 279.15, 277.15});
    flowline.setHeatTransferProfile(new double[] {0.0, 14000.0, 20000.0}, new double[] {2.0, 3.0, 2.0});
    riser.setMultiphaseSegments(6);
    riser.setAmbientTemperature(285.15);
    riser.setOverallHeatTransferCoeff(3.0);

    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(richFluid(0.90));
    network.setNodeFluid("well-a", richFluid(0.92));
    network.setNodeFluid("well-b", richFluid(0.86));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(1.0);
    network.setMaxIterations(80);
    network.setCompositionalHydraulicsEnabled(true);
    network.setThermalHydraulicsEnabled(true);
    return topology;
  }

  /**
   * Create a direct gas-injection tieback on the same typed topology and hydraulic model API.
   *
   * @param rateKgS injection rate in kg/s
   * @return typed injection topology
   */
  private FieldNetworkTopology injectionTopology(double rateKgS) {
    return injectionTopology(rateKgS, 160.0, 303.15);
  }

  /**
   * Create a direct injection tieback at specified source conditions.
   *
   * @param rateKgS injection rate in kg/s
   * @param sourcePressureBara source pressure in bara
   * @param sourceTemperatureK source temperature in K
   * @return typed injection topology
   */
  private FieldNetworkTopology injectionTopology(double rateKgS, double sourcePressureBara, double sourceTemperatureK) {
    FieldNetworkTopology topology = new FieldNetworkTopology("qualification injection tieback");
    topology.addPressureSource("host-injection", "HOST-I", NodeRole.INJECTION_SOURCE, Service.INJECTION,
        sourcePressureBara, rateKgS * 3600.0, 0.0);
    topology.addJunction("injection-plet", "PLET-I", NodeRole.PLET, Service.INJECTION, -100.0);
    topology.addDemandSink("injection-well", "WI-I", NodeRole.INJECTION_WELL, Service.INJECTION, rateKgS * 3600.0,
        -300.0);
    NetworkPipe flowline = topology.addPipe("injection-flowline", "FL-I", EdgeRole.FLOWLINE, Service.INJECTION,
        FlowDirection.FROM_TO, "host-injection", "out", "injection-plet", "in", 4000.0, 0.20,
        PipeModelType.DARCY_WEISBACH);
    NetworkPipe jumper = topology.addPipe("injection-jumper", "JP-I", EdgeRole.JUMPER, Service.INJECTION,
        FlowDirection.FROM_TO, "injection-plet", "out", "injection-well", "in", 500.0, 0.15,
        PipeModelType.DARCY_WEISBACH);
    flowline.setMultiphaseSegments(6);
    flowline.setAmbientTemperature(277.15);
    flowline.setOverallHeatTransferCoeff(2.0);
    flowline.setElevationProfile(new double[] {0.0, 2000.0, 4000.0}, new double[] {0.0, -80.0, -100.0});
    jumper.setMultiphaseSegments(4);
    jumper.setAmbientTemperature(279.15);
    jumper.setOverallHeatTransferCoeff(2.5);
    jumper.setElevationProfile(new double[] {0.0, 500.0}, new double[] {-100.0, -300.0});
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.getNode("host-injection").setTemperature(sourceTemperatureK);
    network.setFluidTemplate(richFluid(0.96));
    network.setNodeFluid("host-injection", richFluid(0.96));
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(1.0);
    network.setMaxIterations(80);
    network.setCompositionalHydraulicsEnabled(true);
    network.setThermalHydraulicsEnabled(true);
    return topology;
  }

  /** Compare pressure, temperature, holdup and phase velocities without mutating topology. */
  @Tag("slow")
  @Test
  void comparesProfilesAndInitializesTransientState() {
    FieldNetworkTopology topology = topology(2.0);
    LoopedPipeNetwork original = topology.getHydraulicNetwork();
    NetworkHydraulicModelComparison comparison = new NetworkHydraulicModelComparison(topology);
    Result result = comparison.compare(Arrays.asList("flowline", "riser"), UUID.randomUUID());

    assertEquals(new HashSet<String>(Arrays.asList("well-a", "well-b")), original.getAssignedNodeFluidNames());
    assertEquals(PipeModelType.DARCY_WEISBACH, original.getEffectiveHydraulicModelType("flowline"));
    assertEquals(PipeModelType.DARCY_WEISBACH, original.getEffectiveHydraulicModelType("riser"));
    assertEquals("NOT_RUN", original.getPipe("flowline").getHydraulicModelStatus());
    assertFalse(original.isConverged());
    assertEquals(0.0, result.getBeggsBrillMassBalanceErrorKgS(), 1.0e-6);
    assertEquals(0.0, result.getTwoFluidMassBalanceErrorKgS(), 1.0e-6);

    for (String edgeId : result.getEdgeIds()) {
      EdgeComparison edge = result.getEdgeComparison(edgeId);
      assertEquals(2.0, edge.getBeggsBrillFlowRateKgS(), 1.0e-6);
      assertEquals(2.0, edge.getTwoFluidFlowRateKgS(), 1.0e-6);
      assertTrue(edge.getBeggsBrillPressureDropPa() > 0.0);
      assertTrue(edge.getTwoFluidPressureDropPa() > 0.0);
      assertTrue(Double.isFinite(edge.getRelativePressureDropDifference()));
      assertTrue(Math.abs(edge.getRelativePressureDropDifference()) < 10.0);
      assertTrue(Math.abs(edge.getOutletTemperatureDifferenceK()) < 50.0);
      assertTrue(Math.abs(edge.getAverageLiquidHoldupDifference()) < 0.8);
      assertTrue(Double.isFinite(edge.getRelativeAverageGasSuperficialVelocityDifference()));
      assertTrue(Math.abs(edge.getRelativeAverageGasSuperficialVelocityDifference()) < 10.0);
      assertTrue(Double.isFinite(edge.getRelativeAverageLiquidSuperficialVelocityDifference()));
      assertTrue(Math.abs(edge.getRelativeAverageLiquidSuperficialVelocityDifference()) < 10.0);
      assertProfilesPhysical(edge.getBeggsBrillProfiles());
      assertProfilesPhysical(edge.getTwoFluidProfiles());
    }

    EdgeComparison flowline = result.getEdgeComparison("flowline");
    TwoFluidPipe initialized = result.createInitializedTwoFluidPipe("flowline");
    TwoFluidPipe independent = result.createInitializedTwoFluidPipe("flowline");
    assertTrue(initialized.isSteadyStateConverged());
    assertArrayEquals(flowline.getTwoFluidProfiles().getPressurePa(), initialized.getPressureProfile(), 1.0e-8);
    assertArrayEquals(flowline.getTwoFluidProfiles().getTemperatureK(), initialized.getTemperatureProfile(), 1.0e-8);
    initialized.setDiameter(0.35);
    assertEquals(0.30, independent.getDiameter(), 1.0e-12);
    independent.setTransactionalTransientEnabled(true);
    independent.runTransient(0.001, UUID.randomUUID());
    assertNotNull(independent.getLastMassBalanceReport());
    assertTrue(Double
        .isFinite(independent.getLastMassBalanceReport().getRelativeResidual(TwoFluidMassBalanceReport.Phase.TOTAL)));

    TwoFluidPipe conservative = result.createConservativeEnergyInitializedTwoFluidPipe("flowline");
    assertTrue(conservative.isUseConservativeEnergyRecovery());
    assertTrue(conservative.isComponentTransportEnabled());
    assertTrue(conservative.isCoupledPressureMomentumEnabled());
    assertEquals(TimeIntegrator.Method.EULER, conservative.getTimeIntegrationMethod());
    assertArrayEquals(flowline.getTwoFluidProfiles().getPressurePa(), conservative.getPressureProfile(), 0.0);
    assertArrayEquals(flowline.getTwoFluidProfiles().getTemperatureK(), conservative.getTemperatureProfile(), 0.0);
    assertArrayEquals(initialized.getLiquidHoldupProfile(), conservative.getLiquidHoldupProfile(), 0.0);
    assertArrayEquals(initialized.getGasVelocityProfile(), conservative.getGasVelocityProfile(), 0.0);
    assertArrayEquals(initialized.getLiquidVelocityProfile(), conservative.getLiquidVelocityProfile(), 0.0);
    assertArrayEquals(sectionEnergy(initialized), sectionEnergy(conservative), 0.0);
    conservative.prepareConservativeEnergyTransientFromSteadyState();
    conservative.runTransient(1.0e-6, UUID.randomUUID());
    TwoFluidConservativeEnergyReport energy = conservative.getLastConservativeEnergyReport();
    assertNotNull(energy);
    assertTrue(energy.isWithinTolerance(1.0e-4, 1.0e-7));
    assertTrue(energy.getMaxRelativeVolumeResidual() < 1.0e-7);
    assertTrue(energy.getMaxRelativeThermodynamicEnergyResidual() < 1.0e-7);
    assertNotNull(conservative.getLastComponentConservationReport());
    assertTrue(conservative.getLastComponentConservationReport().isConverged());
    assertThrows(IllegalStateException.class, conservative::prepareConservativeEnergyTransientFromSteadyState);
  }

  /** Verify conservation and comparison evidence at a nearby field rate. */
  @Test
  void nearbyRateRemainsConservative() {
    FieldNetworkTopology topology = topology(1.5);
    Result result = new NetworkHydraulicModelComparison(topology).compare(Arrays.asList("flowline"), UUID.randomUUID());
    EdgeComparison flowline = result.getEdgeComparison("flowline");
    assertEquals(1.5, flowline.getBeggsBrillFlowRateKgS(), 1.0e-6);
    assertEquals(1.5, flowline.getTwoFluidFlowRateKgS(), 1.0e-6);
    assertEquals(0.0, result.getBeggsBrillMassBalanceErrorKgS(), 1.0e-6);
    assertEquals(0.0, result.getTwoFluidMassBalanceErrorKgS(), 1.0e-6);
    assertTrue(Double.isFinite(flowline.getRelativePressureDropDifference()));
  }

  /** Compare the same undulating route at three detached meshes without changing its definition. */
  @Tag("slow")
  @Test
  void aggregatesTerrainProfilesAndReportsMeshSensitivity() {
    FieldNetworkTopology topology = topology(2.0);
    NetworkPipe originalFlowline = topology.getHydraulicNetwork().getPipe("flowline");
    MeshSensitivityResult sensitivity = new NetworkHydraulicModelComparison(topology)
        .compareMeshSensitivity(Arrays.asList("flowline"), Arrays.asList(4, 6, 9), UUID.randomUUID());

    assertEquals(new HashSet<Integer>(Arrays.asList(4, 6, 9)), sensitivity.getSegmentCounts());
    assertEquals(8, originalFlowline.getMultiphaseSegments());
    assertEquals("NOT_RUN", originalFlowline.getHydraulicModelStatus());
    for (int segments : sensitivity.getSegmentCounts()) {
      EdgeComparison edge = sensitivity.getResult(segments).getEdgeComparison("flowline");
      assertEquals(0.0, sensitivity.getResult(segments).getBeggsBrillMassBalanceErrorKgS(), 1.0e-6);
      assertEquals(0.0, sensitivity.getResult(segments).getTwoFluidMassBalanceErrorKgS(), 1.0e-6);
      assertProfilesPhysical(edge.getBeggsBrillProfiles());
      assertProfilesPhysical(edge.getTwoFluidProfiles());
      assertEquals(segments, edge.getBeggsBrillProfiles().getPositionM().length);
      assertEquals(segments, edge.getTwoFluidProfiles().getPositionM().length);
      assertTrue(edge.getBeggsBrillProfiles().getPositionM()[0] > 0.0);
      assertTrue(last(edge.getBeggsBrillProfiles().getPositionM()) < 20000.0);
      assertTrue(edge.getTwoFluidProfiles().getPositionM()[0] > 0.0);
      assertTrue(last(edge.getTwoFluidProfiles().getPositionM()) < 20000.0);
      assertEquals(20000.0, sum(edge.getBeggsBrillProfiles().getCellLengthM()), 1.0e-8);
      assertEquals(20000.0, sum(edge.getTwoFluidProfiles().getCellLengthM()), 1.0e-8);
    }

    EdgeComparison coarse = sensitivity.getResult(4).getEdgeComparison("flowline");
    EdgeComparison fine = sensitivity.getResult(9).getEdgeComparison("flowline");
    assertTrue(relativeChange(fine.getBeggsBrillPressureDropPa(), coarse.getBeggsBrillPressureDropPa()) < 0.5);
    assertTrue(relativeChange(fine.getTwoFluidPressureDropPa(), coarse.getTwoFluidPressureDropPa()) < 0.5);
    assertTrue(Math.abs(fine.getBeggsBrillProfiles().getAverageLiquidHoldup()
        - coarse.getBeggsBrillProfiles().getAverageLiquidHoldup()) < 0.2);
    assertTrue(Math.abs(fine.getTwoFluidProfiles().getAverageLiquidHoldup()
        - coarse.getTwoFluidProfiles().getAverageLiquidHoldup()) < 0.2);

    for (PipeModelType modelType : Arrays.asList(PipeModelType.BEGGS_BRILL, PipeModelType.TWO_FLUID)) {
      for (ProfileQuantity quantity : ProfileQuantity.values()) {
        HydraulicSpatialConvergenceReport report = sensitivity.getSpatialConvergenceReport(4, 6, 9, "flowline",
            modelType, quantity);
        SpatialConvergenceStatus expectedStatus = quantity == ProfileQuantity.PRESSURE
            || modelType == PipeModelType.BEGGS_BRILL && quantity == ProfileQuantity.LIQUID_HOLDUP
                ? SpatialConvergenceStatus.NON_MONOTONIC
                : SpatialConvergenceStatus.MONOTONIC;
        assertEquals(expectedStatus, report.getStatus());
        assertThreeGridReceipt(sensitivity, "flowline", modelType, quantity);
      }
    }

    assertThrows(IllegalArgumentException.class, () -> sensitivity.getSpatialConvergenceReport(6, 4, 9, "flowline",
        PipeModelType.BEGGS_BRILL, ProfileQuantity.PRESSURE));
    assertThrows(IllegalArgumentException.class, () -> sensitivity.getSpatialConvergenceReport(4, 6, 8, "flowline",
        PipeModelType.BEGGS_BRILL, ProfileQuantity.PRESSURE));
    assertThrows(IllegalArgumentException.class, () -> sensitivity.getSpatialConvergenceReport(4, 6, 9, "flowline",
        PipeModelType.DARCY_WEISBACH, ProfileQuantity.PRESSURE));
    assertThrows(IllegalArgumentException.class, () -> sensitivity.getSpatialConvergenceReport(4, 6, 9, "missing",
        PipeModelType.BEGGS_BRILL, ProfileQuantity.PRESSURE));
  }

  /** Bound observed production and injection discrepancies without promoting unresolved sequences to convergence. */
  @Tag("slow")
  @Test
  void boundsObservedProductionAndInjectionMeshDiscrepancies() {
    FieldNetworkTopology[] topologies = new FieldNetworkTopology[] {topology(2.0), injectionTopology(1.0)};
    String[] edgeIds = new String[] {"flowline", "injection-flowline"};
    for (int caseIndex = 0; caseIndex < topologies.length; caseIndex++) {
      String edgeId = edgeIds[caseIndex];
      MeshSensitivityResult sensitivity = new NetworkHydraulicModelComparison(topologies[caseIndex])
          .compareMeshSensitivity(Arrays.asList(edgeId), Arrays.asList(4, 6, 9), UUID.randomUUID());
      for (PipeModelType modelType : Arrays.asList(PipeModelType.BEGGS_BRILL, PipeModelType.TWO_FLUID)) {
        Map<ProfileQuantity, HydraulicMeshTolerance> observedTolerances = tolerancesAboveObservedDiscrepancies(
            sensitivity, edgeId, modelType);
        HydraulicMeshBoundAssessment bounded = sensitivity.assessObservedFineGridBounds(4, 6, 9, edgeId, modelType,
            observedTolerances);
        assertEquals(edgeId, bounded.getEdgeId());
        assertEquals(modelType, bounded.getModelType());
        assertEquals(ProfileQuantity.values().length, bounded.getBounds().size());
        assertTrue(bounded.isAllWithinObservedBounds());
        assertTrue(bounded.getQuantitiesOutsideObservedBounds().isEmpty());

        HydraulicObservedMeshBound pressure = bounded.getBound(ProfileQuantity.PRESSURE);
        assertTrue(pressure.isWithinObservedBound());
        if (caseIndex == 0) {
          assertEquals(SpatialConvergenceStatus.NON_MONOTONIC, pressure.getConvergenceReport().getStatus());
          assertFalse(pressure.isMonotonicallyConvergent());
          assertTrue(bounded.getNonMonotonicQuantities().contains(ProfileQuantity.PRESSURE));
        }

        Map<ProfileQuantity, HydraulicMeshTolerance> exactTolerances = exactMatchTolerances();
        HydraulicMeshBoundAssessment exact = sensitivity.assessObservedFineGridBounds(4, 6, 9, edgeId, modelType,
            exactTolerances);
        assertFalse(exact.isAllWithinObservedBounds());
        assertFalse(exact.getQuantitiesOutsideObservedBounds().isEmpty());
      }
    }

    MeshSensitivityResult sensitivity = new NetworkHydraulicModelComparison(topology(2.0))
        .compareMeshSensitivity(Arrays.asList("flowline"), Arrays.asList(4, 6, 9), UUID.randomUUID());
    Map<ProfileQuantity, HydraulicMeshTolerance> incomplete = exactMatchTolerances();
    incomplete.remove(ProfileQuantity.TEMPERATURE);
    assertThrows(IllegalArgumentException.class,
        () -> sensitivity.assessObservedFineGridBounds(4, 6, 9, "flowline", PipeModelType.BEGGS_BRILL, incomplete));
    assertThrows(IllegalArgumentException.class, () -> new HydraulicMeshTolerance(Double.NaN, 0.0));
    assertThrows(IllegalArgumentException.class, () -> new HydraulicMeshTolerance(0.0, -1.0));
    HydraulicSpatialConvergenceReport pressure = sensitivity.getSpatialConvergenceReport(4, 6, 9, "flowline",
        PipeModelType.BEGGS_BRILL, ProfileQuantity.PRESSURE);
    assertThrows(IllegalArgumentException.class,
        () -> pressure.assessObservedFineGridBound(new HydraulicMeshTolerance(Double.MAX_VALUE, Double.MAX_VALUE)));
  }

  /** Localize every mesh discrepancy at two nearby rate/diameter operating points. */
  @Tag("slow")
  @Test
  void localizesSpatialDiscrepanciesAcrossOperatingEnvelope() {
    double[] ratesKgS = new double[] {1.5, 2.5};
    double[] diametersM = new double[] {0.25, 0.35};
    for (int caseIndex = 0; caseIndex < ratesKgS.length; caseIndex++) {
      FieldNetworkTopology topology = topology(ratesKgS[caseIndex]);
      topology.getHydraulicNetwork().getPipe("flowline").setDiameter(diametersM[caseIndex]);
      MeshSensitivityResult sensitivity = new NetworkHydraulicModelComparison(topology)
          .compareMeshSensitivity(Arrays.asList("flowline"), Arrays.asList(4, 6, 9), UUID.randomUUID());
      for (PipeModelType modelType : Arrays.asList(PipeModelType.BEGGS_BRILL, PipeModelType.TWO_FLUID)) {
        for (ProfileQuantity quantity : ProfileQuantity.values()) {
          HydraulicSpatialConvergenceReport report = sensitivity.getSpatialConvergenceReport(4, 6, 9, "flowline",
              modelType, quantity);
          assertLocalizedReceipt(report, 20000.0);
        }
      }
    }
  }

  /** Continue the localized production and injection receipts on a finer three-grid sequence. */
  @Tag("slow")
  @Test
  void continuesLocalizedSpatialRefinementOnFinerMeshes() {
    FieldNetworkTopology[] topologies = new FieldNetworkTopology[] {topology(2.0), injectionTopology(1.0)};
    String[] edgeIds = new String[] {"flowline", "injection-flowline"};
    for (int caseIndex = 0; caseIndex < topologies.length; caseIndex++) {
      String edgeId = edgeIds[caseIndex];
      NetworkPipe originalEdge = topologies[caseIndex].getHydraulicNetwork().getPipe(edgeId);
      int originalSegments = originalEdge.getMultiphaseSegments();
      MeshSensitivityResult sensitivity = new NetworkHydraulicModelComparison(topologies[caseIndex])
          .compareMeshSensitivity(Arrays.asList(edgeId), Arrays.asList(8, 12, 18), UUID.randomUUID());
      assertEquals(originalSegments, originalEdge.getMultiphaseSegments());
      assertEquals("NOT_RUN", originalEdge.getHydraulicModelStatus());
      for (int segments : sensitivity.getSegmentCounts()) {
        assertEquals(0.0, sensitivity.getResult(segments).getBeggsBrillMassBalanceErrorKgS(), 1.0e-6);
        assertEquals(0.0, sensitivity.getResult(segments).getTwoFluidMassBalanceErrorKgS(), 1.0e-6);
      }
      for (PipeModelType modelType : Arrays.asList(PipeModelType.BEGGS_BRILL, PipeModelType.TWO_FLUID)) {
        for (ProfileQuantity quantity : ProfileQuantity.values()) {
          HydraulicSpatialConvergenceReport report = sensitivity.getSpatialConvergenceReport(8, 12, 18, edgeId,
              modelType, quantity);
          assertLocalizedReceipt(report, topologies[caseIndex].getHydraulicNetwork().getPipe(edgeId).getLength());
          SpatialConvergenceStatus expected = caseIndex == 0 && modelType == PipeModelType.BEGGS_BRILL
              && quantity == ProfileQuantity.LIQUID_HOLDUP ? SpatialConvergenceStatus.NON_MONOTONIC
                  : SpatialConvergenceStatus.MONOTONIC;
          assertEquals(expected, report.getStatus());
          if (expected == SpatialConvergenceStatus.MONOTONIC) {
            assertTrue(report.getMediumFineDifference() < report.getCoarseMediumDifference());
          }
        }
      }
      HydraulicSpatialConvergenceReport twoFluidHoldup = sensitivity.getSpatialConvergenceReport(8, 12, 18, edgeId,
          PipeModelType.TWO_FLUID, ProfileQuantity.LIQUID_HOLDUP);
      assertTrue(twoFluidHoldup.getMediumFineDifference() > (caseIndex == 0 ? 0.70 : 0.05));
    }
  }

  /**
   * Create the high-pressure CO2 route. With 288.15 K ambient, the local fluid stays above the diagnostic mixture label
   * change near 290 K. The colder case tests that transition separately.
   *
   * @param ambientTemperatureK flowline ambient temperature in K
   * @return injection topology at 160 bara and 303.15 K with 85 mol% CO2
   */
  private FieldNetworkTopology carbonDioxideInjectionTopology(double ambientTemperatureK) {
    FieldNetworkTopology topology = injectionTopology(1.0);
    topology.getHydraulicNetwork().setFluidTemplate(carbonDioxideFluid(0.85));
    topology.getHydraulicNetwork().setNodeFluid("host-injection", carbonDioxideFluid(0.85));
    topology.getHydraulicNetwork().getPipe("injection-flowline").setAmbientTemperature(ambientTemperatureK);
    return topology;
  }

  /** Continue the finer receipt across lean gas, liquid-rich and CO2-rich fluids. */
  @Tag("slow")
  @Test
  void continuesFinerSpatialRefinementAcrossFluidCompositions() {
    FieldNetworkTopology leanProduction = topology(2.0);
    leanProduction.getHydraulicNetwork().setFluidTemplate(richFluid(0.97));
    leanProduction.getHydraulicNetwork().setNodeFluid("well-a", richFluid(0.98));
    leanProduction.getHydraulicNetwork().setNodeFluid("well-b", richFluid(0.95));

    FieldNetworkTopology liquidRichProduction = topology(2.0);
    liquidRichProduction.getHydraulicNetwork().setFluidTemplate(richFluid(0.70));
    liquidRichProduction.getHydraulicNetwork().setNodeFluid("well-a", richFluid(0.75));
    liquidRichProduction.getHydraulicNetwork().setNodeFluid("well-b", richFluid(0.65));

    FieldNetworkTopology carbonDioxideInjection = carbonDioxideInjectionTopology(288.15);

    FieldNetworkTopology[] topologies = new FieldNetworkTopology[] {leanProduction, liquidRichProduction,
        carbonDioxideInjection};
    String[] names = new String[] {"lean-production", "liquid-rich-production", "co2-injection"};
    String[] edgeIds = new String[] {"flowline", "flowline", "injection-flowline"};
    for (int caseIndex = 0; caseIndex < topologies.length; caseIndex++) {
      String edgeId = edgeIds[caseIndex];
      NetworkPipe originalEdge = topologies[caseIndex].getHydraulicNetwork().getPipe(edgeId);
      int originalSegments = originalEdge.getMultiphaseSegments();
      MeshSensitivityResult sensitivity = new NetworkHydraulicModelComparison(topologies[caseIndex])
          .compareMeshSensitivity(Arrays.asList(edgeId), Arrays.asList(8, 12, 18), UUID.randomUUID());
      assertEquals(originalSegments, originalEdge.getMultiphaseSegments());
      assertEquals("NOT_RUN", originalEdge.getHydraulicModelStatus());
      for (int segments : sensitivity.getSegmentCounts()) {
        assertEquals(0.0, sensitivity.getResult(segments).getBeggsBrillMassBalanceErrorKgS(), 1.0e-6);
        assertEquals(0.0, sensitivity.getResult(segments).getTwoFluidMassBalanceErrorKgS(), 1.0e-6);
        if (caseIndex == 2) {
          EdgeComparison edge = sensitivity.getResult(segments).getEdgeComparison(edgeId);
          for (ModelProfiles profiles : Arrays.asList(edge.getBeggsBrillProfiles(), edge.getTwoFluidProfiles())) {
            assertEquals(0.0, max(profiles.getLiquidHoldup()), 0.0);
            assertEquals(0.0, max(profiles.getLiquidSuperficialVelocityMs()), 0.0);
          }
        }
      }
      for (PipeModelType modelType : Arrays.asList(PipeModelType.BEGGS_BRILL, PipeModelType.TWO_FLUID)) {
        for (ProfileQuantity quantity : ProfileQuantity.values()) {
          HydraulicSpatialConvergenceReport report = sensitivity.getSpatialConvergenceReport(8, 12, 18, edgeId,
              modelType, quantity);
          assertLocalizedReceipt(report, topologies[caseIndex].getHydraulicNetwork().getPipe(edgeId).getLength());
          SpatialConvergenceStatus expected = SpatialConvergenceStatus.MONOTONIC;
          if (quantity == ProfileQuantity.LIQUID_HOLDUP && modelType == PipeModelType.BEGGS_BRILL) {
            expected = caseIndex == 2 ? SpatialConvergenceStatus.ROUND_OFF_LIMITED
                : SpatialConvergenceStatus.NON_MONOTONIC;
          } else if (modelType == PipeModelType.BEGGS_BRILL
              && (caseIndex == 0 && quantity == ProfileQuantity.LIQUID_VELOCITY
                  || caseIndex == 1 && quantity == ProfileQuantity.TEMPERATURE)) {
            // With the mixed manifold temperature as the Beggs-Brill inlet state these two sequences are unresolved.
            expected = SpatialConvergenceStatus.NON_MONOTONIC;
          } else if (caseIndex == 2
              && (quantity == ProfileQuantity.LIQUID_HOLDUP || quantity == ProfileQuantity.LIQUID_VELOCITY)) {
            expected = SpatialConvergenceStatus.ROUND_OFF_LIMITED;
          }
          assertEquals(expected, report.getStatus(), names[caseIndex] + " " + modelType + " " + quantity);
          if (expected == SpatialConvergenceStatus.MONOTONIC) {
            assertTrue(report.getMediumFineDifference() < report.getCoarseMediumDifference());
          }
        }
      }
      HydraulicSpatialConvergenceReport twoFluidHoldup = sensitivity.getSpatialConvergenceReport(8, 12, 18, edgeId,
          PipeModelType.TWO_FLUID, ProfileQuantity.LIQUID_HOLDUP);
      if (caseIndex < 2) {
        assertTrue(twoFluidHoldup.getMediumFineDifference() > 0.70);
      } else {
        assertEquals(0.0, twoFluidHoldup.getMediumFineDifference(), 0.0);
      }
    }
  }

  /** Retain named case-specific mesh screens across both models without hiding unresolved sequences. */
  @Tag("slow")
  @Test
  void screensNamedFluidEnvelopeWithoutPromotingNonMonotonicCases() {
    FieldNetworkTopology leanProduction = topology(2.0);
    leanProduction.getHydraulicNetwork().setFluidTemplate(richFluid(0.97));
    leanProduction.getHydraulicNetwork().setNodeFluid("well-a", richFluid(0.98));
    leanProduction.getHydraulicNetwork().setNodeFluid("well-b", richFluid(0.95));

    FieldNetworkTopology liquidRichProduction = topology(2.0);
    liquidRichProduction.getHydraulicNetwork().setFluidTemplate(richFluid(0.70));
    liquidRichProduction.getHydraulicNetwork().setNodeFluid("well-a", richFluid(0.75));
    liquidRichProduction.getHydraulicNetwork().setNodeFluid("well-b", richFluid(0.65));

    FieldNetworkTopology carbonDioxideInjection = carbonDioxideInjectionTopology(288.15);

    FieldNetworkTopology[] topologies = new FieldNetworkTopology[] {leanProduction, liquidRichProduction,
        carbonDioxideInjection};
    String[] caseIds = new String[] {"lean-production", "liquid-rich-production", "co2-injection"};
    String[] edgeIds = new String[] {"flowline", "flowline", "injection-flowline"};
    List<HydraulicMeshBoundAssessment> assessments = new ArrayList<HydraulicMeshBoundAssessment>();
    for (int caseIndex = 0; caseIndex < topologies.length; caseIndex++) {
      MeshSensitivityResult sensitivity = new NetworkHydraulicModelComparison(topologies[caseIndex])
          .compareMeshSensitivity(Arrays.asList(edgeIds[caseIndex]), Arrays.asList(8, 12, 18), UUID.randomUUID());
      for (PipeModelType modelType : Arrays.asList(PipeModelType.BEGGS_BRILL, PipeModelType.TWO_FLUID)) {
        HydraulicMeshToleranceBasis basis = new HydraulicMeshToleranceBasis(caseIds[caseIndex],
            "Synthetic 8/12/18 same-topology composition screen for " + modelType,
            fixedFluidEnvelopeTolerances(caseIndex, modelType));
        HydraulicMeshBoundAssessment assessment = sensitivity.assessObservedFineGridBounds(8, 12, 18,
            edgeIds[caseIndex], modelType, basis);
        assertEquals(caseIds[caseIndex], assessment.getToleranceBasis().getCaseId());
        assertTrue(assessment.isAllWithinObservedBounds());
        assessments.add(assessment);
      }
    }

    HydraulicMeshEnvelopeAssessment envelope = new HydraulicMeshEnvelopeAssessment(assessments);
    assertEquals(new HashSet<String>(Arrays.asList(caseIds)), envelope.getCaseIds());
    assertTrue(envelope.isAllWithinObservedBounds());
    assertTrue(envelope.getCasesOutsideObservedBounds().isEmpty());
    assertEquals(new HashSet<String>(Arrays.asList("lean-production", "liquid-rich-production")),
        envelope.getCasesWithNonMonotonicQuantities());
    assertFalse(envelope.isReadyForQualificationReview());
    assertTrue(envelope.getAssessment("lean-production", PipeModelType.BEGGS_BRILL).getNonMonotonicQuantities()
        .contains(ProfileQuantity.LIQUID_HOLDUP));
    assertTrue(envelope.getAssessment("liquid-rich-production", PipeModelType.BEGGS_BRILL).getNonMonotonicQuantities()
        .contains(ProfileQuantity.TEMPERATURE));
    assertTrue(envelope.getAssessment("co2-injection", PipeModelType.TWO_FLUID).getNonMonotonicQuantities().isEmpty());
    assertThrows(IllegalArgumentException.class,
        () -> new HydraulicMeshEnvelopeAssessment(Arrays.asList(assessments.get(0))));

    HydraulicMeshBoundAssessment leanTwoFluid = envelope.getAssessment("lean-production", PipeModelType.TWO_FLUID);
    HydraulicObservedMeshBound leanHoldup = leanTwoFluid.getBound(ProfileQuantity.LIQUID_HOLDUP);
    assertTrue(leanHoldup.getConvergenceReport().getMediumFineDifference() > 0.79);
    assertEquals(0.80, leanHoldup.getTolerance().getRelativeTolerance(), 0.0);
  }

  /** Cooling at high pressure crosses a diagnostic root label while the SRK fluid stays homogeneous. */
  @Tag("slow")
  @Test
  void coldCarbonDioxideInjectionChangesLabelWithoutPhaseSplit() {
    FieldNetworkTopology topology = carbonDioxideInjectionTopology(277.15);
    topology.getHydraulicNetwork().getPipe("injection-flowline").setMultiphaseSegments(18);
    Result result = new NetworkHydraulicModelComparison(topology).compare(Arrays.asList("injection-flowline"),
        UUID.randomUUID());
    assertEquals(0.0, result.getBeggsBrillMassBalanceErrorKgS(), 1.0e-6);
    assertEquals(0.0, result.getTwoFluidMassBalanceErrorKgS(), 1.0e-6);
    EdgeComparison edge = result.getEdgeComparison("injection-flowline");
    for (ModelProfiles profiles : Arrays.asList(edge.getBeggsBrillProfiles(), edge.getTwoFluidProfiles())) {
      double[] temperatures = profiles.getTemperatureK();
      double[] pressures = profiles.getPressurePa();
      for (int cell = 0; cell < temperatures.length; cell++) {
        SystemInterface local = carbonDioxideFluid(0.85, temperatures[cell], pressures[cell] / 1.0e5);
        new ThermodynamicOperations(local).TPflash();
        assertEquals(1, local.getNumberOfPhases(), "cell " + cell);
        if (cell == 0) {
          assertTrue(local.hasPhaseType("gas"));
        } else if (cell == temperatures.length - 1) {
          assertTrue(local.hasPhaseType("oil"));
        }
      }
    }
  }

  /** Compare both hydraulic models while a CO2-rich injection stream condenses along the route. */
  @Tag("slow")
  @Test
  void comparesCarbonDioxideInjectionAcrossPhaseBoundary() {
    SystemInterface sourceFluid = carbonDioxideFluid(0.85, 293.15, 70.0);
    new ThermodynamicOperations(sourceFluid).TPflash();
    assertEquals(1, sourceFluid.getNumberOfPhases());
    assertTrue(sourceFluid.hasPhaseType("gas"));
    SystemInterface coldFluid = sourceFluid.clone();
    coldFluid.setTemperature(283.15);
    coldFluid.setPressure(70.0);
    new ThermodynamicOperations(coldFluid).TPflash();
    assertEquals(2, coldFluid.getNumberOfPhases());

    FieldNetworkTopology topology = injectionTopology(1.0, 70.0, 293.15);
    topology.getHydraulicNetwork().getPipe("injection-flowline").setAmbientTemperature(273.15);
    topology.getHydraulicNetwork().getPipe("injection-flowline").setOverallHeatTransferCoeff(15.0);
    topology.getHydraulicNetwork().getPipe("injection-flowline").setMultiphaseSegments(18);
    topology.getHydraulicNetwork().getPipe("injection-flowline").setTwoFluidEquilibriumMassTransferEnabled(true);
    topology.getHydraulicNetwork().setFluidTemplate(sourceFluid);
    topology.getHydraulicNetwork().setNodeFluid("host-injection", sourceFluid);
    LoopedPipeNetwork original = topology.getHydraulicNetwork();
    assertTrue(topology.copyDefinition().getHydraulicNetwork().getPipe("injection-flowline")
        .isTwoFluidEquilibriumMassTransferEnabled());
    Result result = new NetworkHydraulicModelComparison(topology).compare(Arrays.asList("injection-flowline"),
        UUID.randomUUID());
    EdgeComparison edge = result.getEdgeComparison("injection-flowline");

    assertEquals(1.0, edge.getBeggsBrillFlowRateKgS(), 1.0e-6);
    assertEquals(1.0, edge.getTwoFluidFlowRateKgS(), 1.0e-6);
    assertEquals(0.0, result.getBeggsBrillMassBalanceErrorKgS(), 1.0e-6);
    assertEquals(0.0, result.getTwoFluidMassBalanceErrorKgS(), 1.0e-6);
    assertEquals(PipeModelType.DARCY_WEISBACH, original.getEffectiveHydraulicModelType("injection-flowline"));
    assertEquals("NOT_RUN", original.getPipe("injection-flowline").getHydraulicModelStatus());
    assertFalse(original.isConverged());
    assertProfilesPhysical(edge.getBeggsBrillProfiles());
    assertProfilesPhysical(edge.getTwoFluidProfiles());
    // Beggs-Brill averages both ends of each cell. Cooling can cause condensation in the first cell.
    ModelProfiles beggsBrill = edge.getBeggsBrillProfiles();
    assertEquals(0.5 * beggsBrill.getCellLengthM()[0], beggsBrill.getPositionM()[0], 1.0e-9);
    assertTrue(beggsBrill.getTemperatureK()[0] < sourceFluid.getTemperature());
    assertEquals(0.0, edge.getTwoFluidProfiles().getLiquidHoldup()[0], 0.0);
    assertTrue(max(beggsBrill.getLiquidHoldup()) > beggsBrill.getLiquidHoldup()[0],
        "holdup=" + Arrays.toString(edge.getBeggsBrillProfiles().getLiquidHoldup()) + " temperature="
            + Arrays.toString(edge.getBeggsBrillProfiles().getTemperatureK()) + " pressure="
            + Arrays.toString(edge.getBeggsBrillProfiles().getPressurePa()));
    assertTrue(max(edge.getTwoFluidProfiles().getLiquidHoldup()) > 0.0,
        "holdup=" + Arrays.toString(edge.getTwoFluidProfiles().getLiquidHoldup()) + " temperature="
            + Arrays.toString(edge.getTwoFluidProfiles().getTemperatureK()) + " pressure="
            + Arrays.toString(edge.getTwoFluidProfiles().getPressurePa()));
    assertTrue(edge.getBeggsBrillPressureDropPa() > 0.0);
    assertTrue(edge.getTwoFluidPressureDropPa() > 0.0);
    assertTrue(Math.abs(edge.getRelativePressureDropDifference()) < 0.75);
    assertTrue(Math.abs(edge.getOutletTemperatureDifferenceK()) < 25.0);
    assertTrue(Math.abs(edge.getAverageLiquidHoldupDifference()) < 0.40);
    assertTrue(Math.abs(edge.getRelativeAverageGasSuperficialVelocityDifference()) < 0.75);
    assertTrue(Math.abs(edge.getRelativeAverageLiquidSuperficialVelocityDifference()) < 0.75);

    TwoFluidPipe initialized = result.createInitializedTwoFluidPipe("injection-flowline");
    assertTrue(initialized.isSteadyStateConverged());
    assertTrue(initialized.isMassTransferEnabled());
    assertArrayEquals(edge.getTwoFluidProfiles().getPressurePa(), initialized.getPressureProfile(), 0.0);
    assertArrayEquals(edge.getTwoFluidProfiles().getTemperatureK(), initialized.getTemperatureProfile(), 0.0);
    assertArrayEquals(edge.getTwoFluidProfiles().getLiquidHoldup(), initialized.getLiquidHoldupProfile(), 0.0);
  }

  /** Controlled rate steps retain conservation evidence and a common horizon at each outer time step. */
  @Test
  void comparesControlledTransientRateStepTimeSteps() {
    FieldNetworkTopology topology = topology(2.0);
    Result steady = new NetworkHydraulicModelComparison(topology).compare(Arrays.asList("flowline"), UUID.randomUUID());
    TransientTimeStepSensitivityResult sensitivity = steady.compareTransientRateStep("flowline", 1.01, 4.0e-6,
        Arrays.asList(1.0e-6, 2.0e-6), UUID.randomUUID());

    assertEquals("flowline", sensitivity.getEdgeId());
    assertEquals(2.0, sensitivity.getInitialMassFlowKgS(), 1.0e-6);
    assertEquals(2.02, sensitivity.getSteppedMassFlowKgS(), 1.0e-6);
    assertEquals(new HashSet<Double>(Arrays.asList(1.0e-6, 2.0e-6)), sensitivity.getOuterTimeStepsSeconds());
    for (double timeStep : sensitivity.getOuterTimeStepsSeconds()) {
      TransientTimeStepResult result = sensitivity.getResult(timeStep);
      assertEquals(timeStep, result.getOuterTimeStepSeconds(), 0.0);
      assertEquals(4.0e-6, result.getElapsedTimeSeconds(), 1.0e-15);
      assertEquals((int) Math.ceil(4.0e-6 / timeStep), result.getOuterIntervalCount());
      assertTrue(Double.isFinite(result.getMassResidualKg()));
      assertTrue(Double.isFinite(result.getEnergyResidualJ()));
      assertEquals(new HashSet<String>(Arrays.asList("methane", "n-heptane")), result.getComponentNames());
      assertTrue(Math.abs(result.getComponentResidualKg("methane")) < 1.0e-6);
      assertTrue(Math.abs(result.getComponentResidualKg("n-heptane")) < 1.0e-6);
      assertTrue(result.getMaximumRelativeMassResidual() < 1.0e-6);
      assertTrue(result.getMaximumRelativeComponentResidual() < 1.0e-6);
      assertTrue(Math.abs(result.getEnergyResidualJ()) < 1.0e-3, "energy residual J=" + result.getEnergyResidualJ());
      assertTrue(result.getMaximumRelativeEnergyResidual() < 1.0e-2,
          "relative energy residual=" + result.getMaximumRelativeEnergyResidual());
      assertTrue(result.getMaximumRelativeVolumeResidual() < 1.0e-6);
      assertTrue(result.getMaximumRelativeThermodynamicEnergyResidual() < 1.0e-6);
      assertProfilesPhysical(result.getFinalProfiles());
    }
    ModelProfiles fine = sensitivity.getResult(1.0e-6).getFinalProfiles();
    ModelProfiles coarse = sensitivity.getResult(2.0e-6).getFinalProfiles();
    assertArrayEquals(fine.getPressurePa(), coarse.getPressurePa(), 1.0);
    assertArrayEquals(fine.getTemperatureK(), coarse.getTemperatureK(), 1.0e-5);
    assertArrayEquals(fine.getLiquidHoldup(), coarse.getLiquidHoldup(), 1.0e-6);
  }

  /** The same comparison and steady-to-transient handoff accepts a typed injection route. */
  @Tag("slow")
  @Test
  void comparesInjectionTopologyAndInitializesRateStep() {
    FieldNetworkTopology topology = injectionTopology(1.0);
    LoopedPipeNetwork original = topology.getHydraulicNetwork();
    MeshSensitivityResult mesh = new NetworkHydraulicModelComparison(topology)
        .compareMeshSensitivity(Arrays.asList("injection-flowline"), Arrays.asList(4, 6, 9), UUID.randomUUID());
    Result steady = mesh.getResult(6);
    EdgeComparison edge = steady.getEdgeComparison("injection-flowline");
    assertEquals(1.0, edge.getBeggsBrillFlowRateKgS(), 1.0e-6);
    assertEquals(1.0, edge.getTwoFluidFlowRateKgS(), 1.0e-6);
    assertProfilesPhysical(edge.getBeggsBrillProfiles());
    assertProfilesPhysical(edge.getTwoFluidProfiles());
    assertEquals(PipeModelType.DARCY_WEISBACH, original.getEffectiveHydraulicModelType("injection-flowline"));
    assertEquals("NOT_RUN", original.getPipe("injection-flowline").getHydraulicModelStatus());
    for (PipeModelType modelType : Arrays.asList(PipeModelType.BEGGS_BRILL, PipeModelType.TWO_FLUID)) {
      for (ProfileQuantity quantity : ProfileQuantity.values()) {
        assertThreeGridReceipt(mesh, "injection-flowline", modelType, quantity);
      }
    }

    TransientTimeStepSensitivityResult sensitivity = steady.compareTransientRateStep("injection-flowline", 0.99, 2.0e-6,
        Arrays.asList(1.0e-6, 2.0e-6), UUID.randomUUID());
    assertEquals(0.99, sensitivity.getSteppedMassFlowKgS(), 1.0e-6);
    for (double timeStep : sensitivity.getOuterTimeStepsSeconds()) {
      TransientTimeStepResult result = sensitivity.getResult(timeStep);
      assertEquals(2.0e-6, result.getElapsedTimeSeconds(), 1.0e-15);
      assertEquals(new HashSet<String>(Arrays.asList("methane", "n-heptane")), result.getComponentNames());
      assertTrue(Math.abs(result.getComponentResidualKg("methane")) < 1.0e-6);
      assertTrue(Math.abs(result.getComponentResidualKg("n-heptane")) < 1.0e-6);
      assertTrue(result.getMaximumRelativeMassResidual() < 1.0e-6);
      assertTrue(result.getMaximumRelativeComponentResidual() < 1.0e-6);
      assertTrue(Math.abs(result.getEnergyResidualJ()) < 1.0e-3, "energy residual J=" + result.getEnergyResidualJ());
      assertTrue(result.getMaximumRelativeEnergyResidual() < 1.0e-2,
          "relative energy residual=" + result.getMaximumRelativeEnergyResidual());
      assertProfilesPhysical(result.getFinalProfiles());
    }
  }

  /** Reject missing evidence and unknown comparison edges explicitly. */
  @Test
  void rejectsUninitializedAndUnknownEdges() {
    FieldNetworkTopology topology = topology(2.0);
    assertThrows(IllegalStateException.class,
        () -> topology.getHydraulicNetwork().getPipe("flowline").createInitializedTwoFluidPipe());
    NetworkHydraulicModelComparison comparison = new NetworkHydraulicModelComparison(topology);
    assertThrows(IllegalArgumentException.class, () -> comparison.compare(Arrays.asList("missing"), UUID.randomUUID()));
    assertThrows(IllegalArgumentException.class, () -> comparison.compare(Arrays.<String>asList(), UUID.randomUUID()));
    assertThrows(IllegalArgumentException.class,
        () -> comparison.compareMeshSensitivity(Arrays.asList("flowline"), Arrays.asList(8, 8), UUID.randomUUID()));
    assertThrows(IllegalArgumentException.class,
        () -> comparison.compareMeshSensitivity(Arrays.asList("flowline"), Arrays.asList(1, 8), UUID.randomUUID()));
    Result result = comparison.compare(Arrays.asList("flowline"), UUID.randomUUID());
    assertThrows(IllegalArgumentException.class,
        () -> result.compareTransientRateStep("flowline", 0.0, 1.0, Arrays.asList(0.1, 0.2), UUID.randomUUID()));
    assertThrows(IllegalArgumentException.class,
        () -> result.compareTransientRateStep("flowline", 1.0, 0.0, Arrays.asList(0.1, 0.2), UUID.randomUUID()));
    assertThrows(IllegalArgumentException.class,
        () -> result.compareTransientRateStep("flowline", 1.0, 1.0, Arrays.asList(0.1, 0.1), UUID.randomUUID()));
    assertThrows(IllegalArgumentException.class,
        () -> result.compareTransientRateStep("flowline", 1.0, 1.0, Arrays.asList(0.0, 0.1), UUID.randomUUID()));
  }

  /**
   * Verify finite and physically bounded model profiles.
   *
   * @param profiles normalized profile evidence
   */
  private void assertProfilesPhysical(ModelProfiles profiles) {
    int count = profiles.getPositionM().length;
    assertTrue(count > 1);
    assertEquals(count, profiles.getPressurePa().length);
    assertEquals(count, profiles.getCellLengthM().length);
    assertEquals(count, profiles.getTemperatureK().length);
    assertEquals(count, profiles.getLiquidHoldup().length);
    assertEquals(count, profiles.getGasSuperficialVelocityMs().length);
    assertEquals(count, profiles.getLiquidSuperficialVelocityMs().length);
    double previousPosition = -1.0;
    for (double position : profiles.getPositionM()) {
      assertTrue(Double.isFinite(position));
      assertTrue(position > previousPosition);
      previousPosition = position;
    }
    for (double cellLength : profiles.getCellLengthM()) {
      assertTrue(Double.isFinite(cellLength));
      assertTrue(cellLength > 0.0);
    }
    for (double pressure : profiles.getPressurePa()) {
      assertTrue(Double.isFinite(pressure));
      assertTrue(pressure > 0.0);
    }
    for (double temperature : profiles.getTemperatureK()) {
      assertTrue(Double.isFinite(temperature));
      assertTrue(temperature > 200.0 && temperature < 400.0);
    }
    for (double holdup : profiles.getLiquidHoldup()) {
      assertTrue(Double.isFinite(holdup));
      assertTrue(holdup >= 0.0 && holdup <= 1.0);
    }
    for (double velocity : profiles.getGasSuperficialVelocityMs()) {
      assertTrue(Double.isFinite(velocity));
      assertTrue(velocity >= 0.0);
    }
    for (double velocity : profiles.getLiquidSuperficialVelocityMs()) {
      assertTrue(Double.isFinite(velocity));
      assertTrue(velocity >= 0.0);
    }
  }

  /**
   * Verify a fail-closed three-grid receipt for one hydraulic model quantity.
   *
   * @param sensitivity evaluated mesh family
   * @param edgeId canonical edge identifier
   * @param modelType hydraulic model
   * @param quantity profile quantity
   */
  private void assertThreeGridReceipt(MeshSensitivityResult sensitivity, String edgeId, PipeModelType modelType,
      ProfileQuantity quantity) {
    HydraulicSpatialConvergenceReport report = sensitivity.getSpatialConvergenceReport(4, 6, 9, edgeId, modelType,
        quantity);
    assertEquals(edgeId, report.getEdgeId());
    assertEquals(modelType, report.getModelType());
    assertEquals(quantity, report.getQuantity());
    assertEquals(4, report.getCoarseSegments());
    assertEquals(6, report.getMediumSegments());
    assertEquals(9, report.getFineSegments());
    assertEquals(1.5, report.getRefinementRatio(), 0.0);
    assertTrue(Double.isFinite(report.getCoarseMediumDifference()));
    assertTrue(Double.isFinite(report.getMediumFineDifference()));
    assertTrue(report.getCoarseMediumDifference() >= 0.0);
    assertTrue(report.getMediumFineDifference() >= 0.0);
    assertLocalizedReceipt(report, Double.POSITIVE_INFINITY);
    if (report.getStatus() == SpatialConvergenceStatus.MONOTONIC) {
      assertTrue(report.isMonotonicallyConvergent());
      assertTrue(report.getObservedOrder() > 0.0);
      assertTrue(Double.isFinite(report.getFineGridConvergenceIndex()));
      assertTrue(report.getFineGridConvergenceIndex() >= 0.0);
    } else {
      assertFalse(report.isMonotonicallyConvergent());
      assertTrue(Double.isNaN(report.getFineGridConvergenceIndex()));
      if (report.getStatus() == SpatialConvergenceStatus.ROUND_OFF_LIMITED) {
        assertTrue(Double.isNaN(report.getObservedOrder()));
      } else {
        assertEquals(SpatialConvergenceStatus.NON_MONOTONIC, report.getStatus());
        assertTrue(Double.isFinite(report.getObservedOrder()));
        assertTrue(report.getObservedOrder() <= 0.0);
      }
    }
  }

  /**
   * Verify signed discrepancy reconstruction and physical localization.
   *
   * @param report convergence receipt
   * @param maximumPositionM maximum accepted physical position in m
   */
  private void assertLocalizedReceipt(HydraulicSpatialConvergenceReport report, double maximumPositionM) {
    assertTrue(Double.isFinite(report.getNormalizationScale()));
    assertTrue(report.getNormalizationScale() > 0.0);
    assertTrue(Double.isFinite(report.getCoarseMediumSignedDifference()));
    assertTrue(Double.isFinite(report.getMediumFineSignedDifference()));
    assertEquals(report.getCoarseMediumDifference(),
        Math.abs(report.getCoarseMediumSignedDifference()) / report.getNormalizationScale(), 1.0e-15);
    assertEquals(report.getMediumFineDifference(),
        Math.abs(report.getMediumFineSignedDifference()) / report.getNormalizationScale(), 1.0e-15);
    assertTrue(Double.isFinite(report.getCoarseMediumMaximumDifferencePositionM()));
    assertTrue(Double.isFinite(report.getMediumFineMaximumDifferencePositionM()));
    assertTrue(report.getCoarseMediumMaximumDifferencePositionM() >= 0.0);
    assertTrue(report.getMediumFineMaximumDifferencePositionM() >= 0.0);
    assertTrue(report.getCoarseMediumMaximumDifferencePositionM() <= maximumPositionM);
    assertTrue(report.getMediumFineMaximumDifferencePositionM() <= maximumPositionM);
  }

  /**
   * Create quantity-specific absolute bounds just above the observed medium-to-fine discrepancies.
   *
   * @param sensitivity evaluated mesh family
   * @param edgeId canonical edge identifier
   * @param modelType hydraulic model
   * @return complete tolerance map for every mandatory profile quantity
   */
  private Map<ProfileQuantity, HydraulicMeshTolerance> tolerancesAboveObservedDiscrepancies(
      MeshSensitivityResult sensitivity, String edgeId, PipeModelType modelType) {
    Map<ProfileQuantity, HydraulicMeshTolerance> tolerances = new EnumMap<ProfileQuantity, HydraulicMeshTolerance>(
        ProfileQuantity.class);
    for (ProfileQuantity quantity : ProfileQuantity.values()) {
      HydraulicSpatialConvergenceReport report = sensitivity.getSpatialConvergenceReport(4, 6, 9, edgeId, modelType,
          quantity);
      double margin = Math.max(1.0e-12, report.getNormalizationScale() * 1.0e-12);
      tolerances.put(quantity,
          new HydraulicMeshTolerance(0.0, Math.abs(report.getMediumFineSignedDifference()) + margin));
    }
    return tolerances;
  }

  /**
   * Create exact-match tolerances for all mandatory hydraulic profiles.
   *
   * @return complete zero-tolerance map
   */
  private Map<ProfileQuantity, HydraulicMeshTolerance> exactMatchTolerances() {
    Map<ProfileQuantity, HydraulicMeshTolerance> tolerances = new EnumMap<ProfileQuantity, HydraulicMeshTolerance>(
        ProfileQuantity.class);
    for (ProfileQuantity quantity : ProfileQuantity.values()) {
      tolerances.put(quantity, new HydraulicMeshTolerance(0.0, 0.0));
    }
    return tolerances;
  }

  /**
   * Create fixed synthetic screening tolerances for the maintained composition cases.
   *
   * <p>
   * These values bound the previously recorded 8/12/18 discrepancies. They are deliberately case-specific and keep the
   * large production two-fluid holdup bands visible; they are not physical-accuracy tolerances.
   * </p>
   *
   * @param caseIndex maintained case index: lean, liquid-rich or CO2 injection
   * @param modelType compared multiphase hydraulic model
   * @return complete fixed screening tolerance map
   */
  private Map<ProfileQuantity, HydraulicMeshTolerance> fixedFluidEnvelopeTolerances(int caseIndex,
      PipeModelType modelType) {
    Map<ProfileQuantity, HydraulicMeshTolerance> tolerances = new EnumMap<ProfileQuantity, HydraulicMeshTolerance>(
        ProfileQuantity.class);
    for (ProfileQuantity quantity : ProfileQuantity.values()) {
      tolerances.put(quantity, new HydraulicMeshTolerance(0.10, 0.0));
    }
    if (caseIndex == 0) {
      tolerances.put(ProfileQuantity.LIQUID_HOLDUP,
          new HydraulicMeshTolerance(modelType == PipeModelType.TWO_FLUID ? 0.80 : 0.05, 0.0));
    } else if (caseIndex == 1) {
      tolerances.put(ProfileQuantity.LIQUID_HOLDUP,
          new HydraulicMeshTolerance(modelType == PipeModelType.TWO_FLUID ? 0.73 : 0.005, 0.0));
    } else {
      tolerances.put(ProfileQuantity.LIQUID_HOLDUP, new HydraulicMeshTolerance(0.0, 1.0e-12));
      tolerances.put(ProfileQuantity.LIQUID_VELOCITY, new HydraulicMeshTolerance(0.0, 1.0e-12));
    }
    return tolerances;
  }

  /**
   * Return the final value in an asserted non-empty array.
   *
   * @param values profile values
   * @return final value
   */
  private double last(double[] values) {
    return values[values.length - 1];
  }

  /**
   * Calculate an absolute change relative to the first value.
   *
   * @param value refined value
   * @param reference coarse value
   * @return absolute relative change
   */
  private double relativeChange(double value, double reference) {
    return Math.abs(value - reference) / Math.abs(reference);
  }

  /**
   * Sum finite route-cell lengths.
   *
   * @param values cell lengths in m
   * @return total length in m
   */
  private double sum(double[] values) {
    double total = 0.0;
    for (double value : values) {
      total += value;
    }
    return total;
  }

  /**
   * Return the maximum profile value.
   *
   * @param values non-empty profile values
   * @return maximum value
   */
  private double max(double[] values) {
    double maximum = values[0];
    for (double value : values) {
      maximum = Math.max(maximum, value);
    }
    return maximum;
  }

  /**
   * Read the accepted conservative section-energy field.
   *
   * @param pipe initialized two-fluid pipe
   * @return energy per unit length for each cell in J/m
   */
  private double[] sectionEnergy(TwoFluidPipe pipe) {
    TwoFluidSection[] sections = pipe.getSectionSnapshots();
    double[] energy = new double[sections.length];
    for (int i = 0; i < sections.length; i++) {
      energy[i] = sections[i].getEnergyPerLength();
    }
    return energy;
  }
}
