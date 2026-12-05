package neqsim.process.fielddevelopment.subsea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.FieldNetworkTopology;
import neqsim.process.equipment.network.FieldNetworkTopology.EdgeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.FlowDirection;
import neqsim.process.equipment.network.FieldNetworkTopology.NodeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.Service;
import neqsim.process.equipment.network.LoopedPipeNetwork;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;
import neqsim.process.equipment.network.LoopedPipeNetwork.PipeModelType;
import neqsim.process.mechanicaldesign.subsea.SURFCostEstimator.LineDesign;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Public cross-model acceptance for steady buried-pipeline arrival-temperature scaling. */
class PublishedBuriedPipelineArrivalTemperatureAcceptanceTest {
  private static final double AMBIENT_K = 273.15;
  private static final double INLET_K = 313.15;
  private static final double DIAMETER_M = 0.6;

  /**
   * Freeze the 50/100/150 km outlet-temperature trend published by Yuan et al. (2023).
   *
   * <p>The middle case identifies one effective uniform U-value. The other two lengths are
   * predictions and must remain within 0.7 K of the paper's independent cross-dimensional
   * results. This qualifies length scaling with an externally supplied effective U-value, not
   * NeqSim soil-temperature or buried-pipe heat-transfer prediction.</p>
   */
  @Test
  void matchesPublishedLengthScalingWithOneEffectiveUValue() {
    FieldNetworkTopology calibration = createTopology(100.0);
    LoopedPipeNetwork calibrationNetwork = calibration.getHydraulicNetwork();
    SubseaProductionSystem calibrationSystem = new SubseaProductionSystem("published calibration");
    calibrationSystem.setLineDesign("buried-pipeline", LineDesign.builder((DIAMETER_M + 0.020) / 0.0254)
        .wallThicknessMm(10.0).overallHeatTransferCoefficientWm2K(1.0)
        .thermalBoundary(0.0, 300.0, 20.0).build());
    calibrationSystem.applyLineThermalDesigns(calibration);
    calibrationNetwork.run();
    NetworkPipe calibrationPipe = calibrationNetwork.getPipe("buried-pipeline");
    SystemInterface pressureAdjusted = calibrationPipe.getInletFluid();
    double inletEnthalpy = pressureAdjusted.getEnthalpy();
    pressureAdjusted.setPressure(calibrationPipe.getOutletFluid().getPressure("bara"), "bara");
    new ThermodynamicOperations(pressureAdjusted).PHflash(inletEnthalpy);
    pressureAdjusted.initProperties();

    double publishedMiddleK = 28.31 + 273.15;
    double effectiveU = -Math.log((publishedMiddleK - AMBIENT_K)
        / (pressureAdjusted.getTemperature("K") - AMBIENT_K))
        * Math.abs(calibrationPipe.getFlowRate()) * pressureAdjusted.getCp("J/kgK")
        / (Math.PI * DIAMETER_M * calibrationPipe.getLength());
    assertTrue(Double.isFinite(effectiveU) && effectiveU > 0.0);

    double[] lengthsKm = {50.0, 100.0, 150.0};
    double[] publishedOutletC = {33.45, 28.31, 24.34};
    for (int i = 0; i < lengthsKm.length; i++) {
      double solvedC = solveOutletTemperatureC(lengthsKm[i], effectiveU);
      assertEquals(publishedOutletC[i], solvedC, 0.7,
          "Published cross-dimensional outlet temperature at " + lengthsKm[i] + " km");
    }
  }

  private double solveOutletTemperatureC(double lengthKm, double uValue) {
    FieldNetworkTopology topology = createTopology(lengthKm);
    SubseaProductionSystem subsea = new SubseaProductionSystem("published buried-pipeline thermal acceptance");
    subsea.setLineDesign("buried-pipeline", LineDesign.builder((DIAMETER_M + 0.020) / 0.0254)
        .wallThicknessMm(10.0).overallHeatTransferCoefficientWm2K(uValue)
        .thermalBoundary(0.0, 300.0, 20.0).build());
    assertEquals(1, subsea.applyLineThermalDesigns(topology));
    topology.getHydraulicNetwork().run();
    assertTrue(topology.getHydraulicNetwork().isConverged());
    return topology.getHydraulicNetwork().getPipe("buried-pipeline").getOutletTemperature() - 273.15;
  }

  private FieldNetworkTopology createTopology(double lengthKm) {
    FieldNetworkTopology topology = new FieldNetworkTopology("published buried-pipeline case");
    topology.addPressureSource("inlet", "INLET", NodeRole.PRODUCTION_WELL, Service.PRODUCTION, 50.0,
        3600.0, -100.0);
    topology.addDemandSink("outlet", "OUTLET", NodeRole.HOST, Service.PRODUCTION, 3600.0, -100.0);
    topology.addPipe("buried-pipeline", "BP-01", EdgeRole.PIPELINE, Service.PRODUCTION,
        FlowDirection.FROM_TO, "inlet", "out", "outlet", "in", lengthKm * 1000.0,
        DIAMETER_M, PipeModelType.DARCY_WEISBACH);

    SystemInterface oil = new SystemSrkEos(INLET_K, 50.0);
    oil.addComponent("n-heptane", 1.0);
    oil.setMixingRule("classic");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(oil);
    network.setNodeFluid("inlet", oil);
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(10.0);
    network.setMaxIterations(80);
    return topology;
  }
}
