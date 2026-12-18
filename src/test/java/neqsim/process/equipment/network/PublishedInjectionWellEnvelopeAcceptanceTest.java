package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.CapacityConstraint.ConstraintSource;
import neqsim.process.equipment.network.FieldNetworkTopology.EdgeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.FlowDirection;
import neqsim.process.equipment.network.FieldNetworkTopology.NodeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.Service;
import neqsim.process.equipment.reservoir.WellFlow;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.optimizer.InstalledEquipmentCapacityEvidence;
import neqsim.process.util.optimizer.ProcessModelSimulationEvaluator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemWaterIF97;

/**
 * Public-data acceptance for liquid injectivity and a separate fracture-pressure boundary.
 *
 * <p>
 * The injectivity evidence is the 2020 University of Iceland Hverahlid HE-36 two-step test. A 40 L/s rate change
 * produced 10 bar on the increasing step and 8 bar on the decreasing step, corresponding to 4 and 5 L/(s bar). The
 * fracture evidence is the 2018 Kentucky Geological Survey No. 1 Hanson Aggregates Maryville-Basal test: fresh-water
 * injection fractured at 2.0 bbl/min and 2689 psi from a 2020 psi static bottom-hole pressure. These independent wells
 * are never combined into one field model. The tests qualify data mapping and fail-closed network integration, not
 * geothermal transients, reservoir calibration or fracture growth.
 * </p>
 *
 * <p>
 * Sources (accessed 2 December 2026):
 * {@code https://www.grocentre.is/static/files/GTP/Publications/01mesay.pdf#page=40} and
 * {@code https://kgs.uky.edu/kgsweb/olops/pub/kgs/IC01_13.pdf#page=31}.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PublishedInjectionWellEnvelopeAcceptanceTest {
  /** Fresh-water reference density used to map published liquid volume to mass. */
  private static final double REFERENCE_DENSITY_KG_M3 = 1000.0;
  /** Hverahlid HE-36 measured rate-step magnitude in L/s. */
  private static final double HE36_RATE_STEP_L_S = 40.0;
  /** HE-36 increasing-step pressure response in bar. */
  private static final double HE36_PRESSURE_STEP_UP_BAR = 10.0;
  /** HE-36 decreasing-step pressure response magnitude in bar. */
  private static final double HE36_PRESSURE_STEP_DOWN_BAR = 8.0;
  /** KGS Maryville-Basal static bottom-hole pressure in psi. */
  private static final double KGS_STATIC_PRESSURE_PSI = 2020.0;
  /** KGS Maryville-Basal observed fracture-initiation pressure in psi. */
  private static final double KGS_FRACTURE_PRESSURE_PSI = 2689.0;
  /** KGS Maryville-Basal rate at fracture initiation in bbl/min. */
  private static final double KGS_FRACTURE_RATE_BBL_MIN = 2.0;
  /** Exact psi-to-bar conversion. */
  private static final double BAR_PER_PSI = 0.0689475729317831;
  /** Exact petroleum-barrel volume in m3. */
  private static final double M3_PER_BBL = 0.158987294928;

  /**
   * Create ordinary water at the requested pressure.
   *
   * @param name stream identity
   * @param pressureBara absolute pressure in bara
   * @return initialized pure-water stream
   */
  private Stream water(String name, double pressureBara) {
    SystemInterface fluid = new SystemWaterIF97(293.15, pressureBara);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(1.0, "kg/sec");
    stream.run();
    return stream;
  }

  /**
   * Convert a reported liquid injectivity to the explicit WellFlow mass basis.
   *
   * @param volumeIndexLsBar volume injectivity in L/(s bar)
   * @return mass injectivity in kg/(s bar)
   */
  private double massInjectivity(double volumeIndexLsBar) {
    return volumeIndexLsBar / 1000.0 * REFERENCE_DENSITY_KG_M3;
  }

  /**
   * Build one live injection well on the canonical typed network.
   *
   * @param name fixture identity
   * @param sourcePressureBara fixed upstream pressure in bara
   * @param reservoirPressureBara declared linear-injectivity intercept in bara
   * @param massInjectivityKgSBar mass injectivity in kg/(s bar)
   * @param fracturePressureBara fracture-pressure acceptance limit in bara
   * @return coupled canonical field-network process unit
   */
  private FieldWellNetworkProcessUnit fixture(String name, double sourcePressureBara, double reservoirPressureBara,
      double massInjectivityKgSBar, double fracturePressureBara) {
    FieldNetworkTopology topology = new FieldNetworkTopology(name);
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    network.setFluidTemplate(water(name + " template", sourcePressureBara).getThermoSystem());
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(0.01);
    topology.addPressureSource("source", "SUP-PUB", NodeRole.INJECTION_SOURCE, Service.INJECTION, sourcePressureBara,
        0.0, 0.0);
    topology.addLiveWellNode("injector", "XT-PUB", NodeRole.INJECTION_WELL, Service.INJECTION, sourcePressureBara, 0.0);
    topology.addPipe("branch", "WI-PUB", EdgeRole.FLOWLINE, Service.INJECTION, FlowDirection.FROM_TO, "source", "out",
        "injector", "in", 1.0, 1.0, LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    WellFlow well = new WellFlow("injector");
    well.setInletStream(water(name + " feed", sourcePressureBara));
    well.addLiquidInjectionZone("test interval", water(name + " reservoir", reservoirPressureBara),
        reservoirPressureBara, massInjectivityKgSBar, fracturePressureBara);
    FieldWellNetworkCoupler coupler = new FieldWellNetworkCoupler(topology);
    coupler.setRelaxationFactor(0.6);
    coupler.setTolerances(1.0e-8, 1.0e-6);
    coupler.setMaximumIterations(100);
    coupler.bindInjectionWell("injector", well);
    return new FieldWellNetworkProcessUnit(name, coupler);
  }

  /** The explicit mass basis spans both reported HE-36 step-response injectivity indices. */
  @Test
  void reproducesHverahlidMeasuredInjectivityEnvelope() {
    double lowerIndexLsBar = HE36_RATE_STEP_L_S / HE36_PRESSURE_STEP_UP_BAR;
    double upperIndexLsBar = HE36_RATE_STEP_L_S / HE36_PRESSURE_STEP_DOWN_BAR;
    assertEquals(4.0, lowerIndexLsBar, 0.0);
    assertEquals(5.0, upperIndexLsBar, 0.0);

    double midpointIndexLsBar = 0.5 * (lowerIndexLsBar + upperIndexLsBar);
    double predictedPressureStepBar = HE36_RATE_STEP_L_S / midpointIndexLsBar;
    assertTrue(predictedPressureStepBar >= HE36_PRESSURE_STEP_DOWN_BAR);
    assertTrue(predictedPressureStepBar <= HE36_PRESSURE_STEP_UP_BAR);

    FieldWellNetworkProcessUnit unit = fixture("HE-36 injectivity envelope", 118.0, 108.6,
        massInjectivity(midpointIndexLsBar), -1.0);
    unit.run();
    assertTrue(unit.solved(), unit.getCoupler().getLastResult().getMessage());
    LoopedPipeNetwork network = unit.getHydraulicNetwork();
    WellFlow well = (WellFlow) unit.getTopology().getBoundEquipment("injector");
    double nodePressureBara = network.getNodePressure("injector");
    double expectedMassRateKgS = massInjectivity(midpointIndexLsBar) * (nodePressureBara - 108.6);
    assertEquals(expectedMassRateKgS, network.getPipe("branch").getFlowRate(), 1.0e-7);
    assertEquals(expectedMassRateKgS, well.getOutletStream().getFlowRate("kg/sec"), 1.0e-7);
    assertEquals(midpointIndexLsBar,
        well.getOutletStream().getFlowRate("kg/sec") / REFERENCE_DENSITY_KG_M3 * 1000.0 / (nodePressureBara - 108.6),
        1.0e-8);
    assertEquals(0.0, unit.getCoupler().getLastResult().getMassBalanceResidualKgS(), 1.0e-8);
    assertEquals(FieldWellNetworkCoupler.WellStatus.FLOWING,
        unit.getCoupler().getLastResult().getWellResults().get(0).getStatus());
  }

  /** The measured KGS fracture pressure remains a fail-closed acceptance limit without rate clipping. */
  @Test
  void rejectsKgsFracturePressureExcursion() {
    double reservoirPressureBara = KGS_STATIC_PRESSURE_PSI * BAR_PER_PSI;
    double fracturePressureBara = KGS_FRACTURE_PRESSURE_PSI * BAR_PER_PSI;
    double fractureRateKgS = KGS_FRACTURE_RATE_BBL_MIN * M3_PER_BBL / 60.0 * REFERENCE_DENSITY_KG_M3;
    double endpointMassInjectivity = fractureRateKgS / (fracturePressureBara - reservoirPressureBara);
    FieldWellNetworkProcessUnit unit = fixture("KGS fracture boundary", fracturePressureBara - 0.2,
        reservoirPressureBara, endpointMassInjectivity, fracturePressureBara);
    unit.run();
    assertTrue(unit.solved(), unit.getCoupler().getLastResult().getMessage());
    assertEquals(FieldWellNetworkCoupler.WellStatus.FLOWING,
        unit.getCoupler().getLastResult().getWellResults().get(0).getStatus());
    double acceptedRateKgS = unit.getHydraulicNetwork().getPipe("branch").getFlowRate();
    assertTrue(acceptedRateKgS < fractureRateKgS);
    assertFalse(((WellFlow) unit.getTopology().getBoundEquipment("injector")).getZoneFractureRisk()[0]);

    unit.getHydraulicNetwork().setNodePressure("source", fracturePressureBara + 0.2);
    unit.run();
    assertFalse(unit.solved());
    assertEquals(FieldWellNetworkCoupler.WellStatus.FRACTURE_LIMIT_EXCEEDED,
        unit.getCoupler().getLastResult().getWellResults().get(0).getStatus());
    assertTrue(((WellFlow) unit.getTopology().getBoundEquipment("injector")).getZoneFractureRisk()[0]);
    assertTrue(unit.getHydraulicNetwork().getPipe("branch").getFlowRate() > acceptedRateKgS,
        "Fracture rejection must report rather than silently clip the calculated rate");
  }

  /** The measured fracture threshold becomes signed, provenance-bearing installed-capacity evidence. */
  @Test
  void exposesKgsFractureHeadroomToProcessOptimization() {
    double reservoirPressureBara = KGS_STATIC_PRESSURE_PSI * BAR_PER_PSI;
    double fracturePressureBara = KGS_FRACTURE_PRESSURE_PSI * BAR_PER_PSI;
    double fractureRateKgS = KGS_FRACTURE_RATE_BBL_MIN * M3_PER_BBL / 60.0 * REFERENCE_DENSITY_KG_M3;
    double endpointMassInjectivity = fractureRateKgS / (fracturePressureBara - reservoirPressureBara);
    FieldWellNetworkProcessUnit unit = fixture("KGS optimizer boundary", fracturePressureBara - 0.2,
        reservoirPressureBara, endpointMassInjectivity, fracturePressureBara);
    unit.useBoundWellCapacityConstraints();
    WellFlow well = (WellFlow) unit.getTopology().getBoundEquipment("injector");
    CapacityConstraint fracture = well.getCapacityConstraints().get("fracture BHP/test interval");
    fracture.setSource(ConstraintSource.PROCESS_EMPIRICAL, "KGS Information Circular 1, No. 1 Hanson Aggregates")
        .setConfidence(0.8).setValidityRange(reservoirPressureBara, fracturePressureBara);

    ProcessSystem injection = new ProcessSystem("published injection boundary");
    injection.add(unit);
    ProcessModel model = new ProcessModel();
    model.add("Injection", injection);
    model.run();
    assertTrue(model.isModelConverged());

    ProcessModelSimulationEvaluator evaluator = new ProcessModelSimulationEvaluator(model);
    List<InstalledEquipmentCapacityEvidence> accepted = evaluator.snapshotInstalledEquipmentCapacityEvidence(model);
    assertEquals(1, accepted.size());
    InstalledEquipmentCapacityEvidence evidence = accepted.get(0);
    assertEquals("Injection::KGS optimizer boundary/injector/fracture BHP/test interval",
        evidence.getQualifiedConstraintName());
    assertEquals(fracturePressureBara, evidence.getApplicableLimit(), 1.0e-10);
    assertEquals(unit.getHydraulicNetwork().getNodePressure("injector"), evidence.getCurrentValue(), 1.0e-10);
    assertEquals(fracturePressureBara - evidence.getCurrentValue(), evidence.getPhysicalMargin(), 1.0e-10);
    assertTrue(evidence.getPhysicalMargin() > 0.0);
    assertEquals(ConstraintSource.PROCESS_EMPIRICAL, evidence.getApplicableLimitSource());
    assertTrue(evidence.hasConfidence());
    assertEquals(0.8, evidence.getConfidence(), 0.0);

    FieldWellNetworkProcessUnit copied = (FieldWellNetworkProcessUnit) unit.copy();
    assertTrue(copied.isBoundWellCapacityConstraintsEnabled());
    CapacityConstraint copiedProjection = copied.getCapacityConstraints().get("injector/fracture BHP/test interval");
    assertEquals(ConstraintSource.PROCESS_EMPIRICAL, copiedProjection.getSource());
    assertTrue(copiedProjection.hasConfidence());
    assertEquals(0.8, copiedProjection.getConfidence(), 0.0);
    copied.run();
    assertTrue(copied.solved());

    unit.getHydraulicNetwork().setNodePressure("source", fracturePressureBara + 0.2);
    unit.run();
    assertFalse(unit.solved());
    List<InstalledEquipmentCapacityEvidence> rejected = evaluator.snapshotInstalledEquipmentCapacityEvidence(model);
    assertEquals(1, rejected.size());
    assertTrue(rejected.get(0).getPhysicalMargin() < 0.0);
    assertTrue(rejected.get(0).getRequiredRelief() > 0.0);
    assertEquals(FieldWellNetworkCoupler.WellStatus.FRACTURE_LIMIT_EXCEEDED,
        unit.getLastCouplingResult().getWellResults().get(0).getStatus());
  }
}
