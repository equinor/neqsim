package neqsim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToDoubleFunction;

import org.junit.jupiter.api.Test;

import neqsim.integration.EOSComparison;
import neqsim.fluidmechanics.flowsolver.AxialDispersionBoundaryCondition;
import neqsim.fluidmechanics.flowsolver.ConstantAxialDispersion;
import neqsim.fluidmechanics.flowsolver.SpeciesAdvectionScheme;
import neqsim.fluidmechanics.flowsolver.onephaseflowsolver.onephasepipeflowsolver.SpeciesTransportDiagnostics;
import neqsim.fluidmechanics.flowsystem.onephaseflowsystem.pipeflowsystem.PipeFlowSystem;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.seal.LabyrinthFlowMethod;
import neqsim.process.equipment.compressor.seal.LabyrinthSealFlowCalculator;
import neqsim.process.equipment.compressor.seal.LabyrinthSealGeometry;
import neqsim.process.equipment.distillation.ColumnSpecification;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.distillation.RateBasedPackedColumn;
import neqsim.process.equipment.distillation.internals.ColumnInternalsDesigner;
import neqsim.process.equipment.energy.EnergyNetworkSolver;
import neqsim.process.equipment.heatexchanger.CoolingWaterSystem;
import neqsim.process.equipment.heatexchanger.FiredHeater;
import neqsim.process.equipment.network.TransientCompositionalPipeNetwork;
import neqsim.process.equipment.network.TransientCompositionalPipeNetworkHistory;
import neqsim.process.equipment.pipeline.TwoFluidComponentConservationReport;
import neqsim.process.equipment.pipeline.twophasepipe.closure.InterfacialFriction;
import neqsim.process.equipment.pipeline.twophasepipe.closure.InterfacialFriction.InterfacialFrictionResult;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.EnergyBus;
import neqsim.process.equipment.stream.EnergyNetworkReport;
import neqsim.process.equipment.stream.EnergyPort;
import neqsim.process.equipment.stream.EnergyPortDirection;
import neqsim.process.equipment.stream.EnergyPortMode;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.stream.MechanicalShaft;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.fielddevelopment.concept.DevelopmentCaseTemplate;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.GreenfieldConceptFactory;
import neqsim.process.fielddevelopment.evaluation.ConceptEvaluator;
import neqsim.process.fielddevelopment.evaluation.ConceptKPIs;
import neqsim.process.fielddevelopment.screening.ArtificialLiftScreener;
import neqsim.process.fielddevelopment.screening.ArtificialLiftScreener.LiftMethod;
import neqsim.process.fielddevelopment.screening.ArtificialLiftScreener.MethodResult;
import neqsim.process.fielddevelopment.screening.ArtificialLiftScreener.ScreeningResult;
import neqsim.process.fielddevelopment.tieback.HostFacility;
import neqsim.process.fielddevelopment.tieback.capacity.CapacityAllocationPolicy;
import neqsim.process.fielddevelopment.tieback.capacity.HostTieInPoint;
import neqsim.process.fielddevelopment.tieback.capacity.ProductionProfileSeries;
import neqsim.process.fielddevelopment.tieback.capacity.TieInCapacityPlanner;
import neqsim.process.fielddevelopment.tieback.capacity.TieInCapacityResult;
import neqsim.process.mechanicaldesign.heatexchanger.BellDelawareMethod;
import neqsim.process.mechanicaldesign.heatexchanger.LMTDcorrectionFactor;
import neqsim.process.mechanicaldesign.heatexchanger.ThermalDesignCalculator;
import neqsim.process.mechanicaldesign.heatexchanger.VibrationAnalysis;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.process.processmodel.dexpi.DexpiXmlWriter;
import neqsim.process.util.fielddevelopment.DCFCalculator;
import neqsim.process.util.heatintegration.PinchAnalyzer;
import neqsim.process.util.optimizer.DebottleneckAnalyzer;
import neqsim.process.util.optimizer.MonteCarloSimulator;
import neqsim.process.util.optimizer.ProcessModelSimulationEvaluator;
import neqsim.process.util.optimizer.SensitivityAnalysis;
import neqsim.process.util.reconciliation.DataReconciliationEngine;
import neqsim.process.util.reconciliation.ReconciliationResult;
import neqsim.process.util.reconciliation.ReconciliationVariable;
import neqsim.process.util.report.HeatMaterialBalance;
import neqsim.process.util.report.ProcessValidator;
import neqsim.pvtsimulation.flowassurance.BariteCelestiteSolidSolution;
import neqsim.pvtsimulation.flowassurance.FlowlineScaleProfile;
import neqsim.pvtsimulation.flowassurance.HydrateRiskMapper;
import neqsim.pvtsimulation.flowassurance.ScaleMassCalculator;
import neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator;
import neqsim.pvtsimulation.flowassurance.WaterCompatibilityScreener;
import neqsim.pvtsimulation.simulation.ConstantVolumeDepletion;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PitzerParameterDatasets;
import neqsim.thermo.phase.PitzerParameterQualification;
import neqsim.thermo.system.FluidBuilder;
import neqsim.thermo.system.SystemDesmukhMather;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemNRTL;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermo.util.mercury.MercuryPhaseEquilibrium;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Verifies that every code example shown in the engineering utilities documentation actually compiles and runs without
 * error.
 *
 * @author copilot
 * @version 1.0
 */
public class DocExamplesCompilationTest {

  /** Pitzer hybrid VLLE example from docs/thermo/fluid_creation_guide.md. */
  @Test
  public void testPitzerHybridVlleFluidCreationGuide() {
    SystemPitzer fluid = new SystemPitzer(313.15, 50.0);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("n-heptane", 2.0);
    fluid.addComponent("water", 55.5);
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Cl-", 1.0);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    new ThermodynamicOperations(fluid).TPflash();

    boolean hasAqueousPhase = fluid.hasPhaseType(PhaseType.AQUEOUS);
    assertTrue(hasAqueousPhase);
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL));
  }

  /** Pitzer property-specific qualification example from docs/thermo/fluid_creation_guide.md. */
  @Test
  public void testPitzerObservableQualificationFluidCreationGuide() {
    SystemPitzer qualifiedBrine = new SystemPitzer(298.15, 1.01325);
    qualifiedBrine.addComponent("water", 55.508);
    qualifiedBrine.addComponent("Na+", 0.5);
    qualifiedBrine.addComponent("K+", 0.5);
    qualifiedBrine.addComponent("Cl-", 1.0);
    qualifiedBrine.init(0);
    qualifiedBrine.applyPhreeqcSodiumPotassiumChlorideParameters();

    PitzerParameterQualification evidence = qualifiedBrine.getPitzerParameterQualification();
    qualifiedBrine
        .requirePitzerDatasetValidationFor(PitzerParameterQualification.ValidationTarget.AQUEOUS_ACTIVITY_COEFFICIENTS);
    boolean insideRange = PitzerParameterDatasets
        .isWithinSodiumPotassiumChlorideValidationRange(qualifiedBrine.getTemperature(), 0.5, 0.5, 1.0);

    assertTrue(evidence.isValidatedFor(PitzerParameterQualification.ValidationTarget.AQUEOUS_ACTIVITY_COEFFICIENTS));
    assertTrue(insideRange);
  }

  /** Generic SystemEosGE opt-in example from docs/thermo/fluid_creation_guide.md. */
  @Test
  public void testGenericEosGeHybridVlleFluidCreationGuide() {
    SystemNRTL fluid = new SystemNRTL(313.15, 50.0);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("n-heptane", 2.0);
    fluid.addComponent("water", 55.5);
    fluid.createDatabase(true);
    fluid.setMixingRule("classic");
    fluid.enableHybridEosGeFlash();

    new ThermodynamicOperations(fluid).TPflash();

    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL));
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
  }

  /** Desmukh-Mather reactive hybrid example from docs/pvtsimulation/scale_prediction_api.md. */
  @Test
  public void testDesmukhMatherReactiveHybridScalePrediction() throws Exception {
    SystemDesmukhMather fluid = new SystemDesmukhMather(313.15, 5.0);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("CO2", 0.2);
    fluid.addComponent("n-heptane", 2.0);
    fluid.addComponent("MDEA", 1.0);
    fluid.addComponent("water", 9.0);
    fluid.addComponent("Ca++", 1.0e-4);
    fluid.addComponent("Na+", 1.0e-3);
    fluid.addComponent("Cl-", 2.0e-4);
    fluid.addComponent("HCO3-", 1.0e-3);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    double calciteSaturationRatio = operations.getRelativeScalePotential("CaCO3");

    assertTrue(Double.isFinite(calciteSaturationRatio) && calciteSaturationRatio > 0.0);
  }

  /**
   * Transient gas-network example from docs/process/gas_network_operations.md.
   */
  @Test
  public void testTransientCompositionalPipeNetworkDocumentationExample() {
    SystemInterface asgardGas = new SystemSrkEos(300.0, 70.0);
    asgardGas.addComponent("methane", 0.98);
    asgardGas.addComponent("CO2", 0.02);
    asgardGas.setMixingRule("classic");

    SystemInterface kristinGas = new SystemSrkEos(300.0, 70.0);
    kristinGas.addComponent("methane", 0.95);
    kristinGas.addComponent("CO2", 0.05);
    kristinGas.setMixingRule("classic");

    SystemInterface kristinHighCo2 = new SystemSrkEos(300.0, 70.0);
    kristinHighCo2.addComponent("methane", 0.75);
    kristinHighCo2.addComponent("CO2", 0.25);
    kristinHighCo2.setMixingRule("classic");

    SystemInterface mixedGas = new SystemSrkEos(300.0, 70.0);
    mixedGas.addComponent("methane", 0.965);
    mixedGas.addComponent("CO2", 0.035);
    mixedGas.setMixingRule("classic");

    TransientCompositionalPipeNetwork transientNetwork = new TransientCompositionalPipeNetwork(
        "Norwegian export teaching case");
    transientNetwork.addNode("asgard");
    transientNetwork.addNode("kristin");
    transientNetwork.addNode("junction");
    transientNetwork.addNode("karsto");
    transientNetwork.addPipe("asgardBranch", "asgard", "junction", 2000.0, 0.4, 12, asgardGas);
    transientNetwork.addPipe("kristinBranch", "kristin", "junction", 2000.0, 0.4, 12, kristinGas);
    transientNetwork.addPipe("export", "junction", "karsto", 4000.0, 0.4, 12, mixedGas);
    transientNetwork.setSourceSchedule("asgard", new double[] {0.0}, new SystemInterface[] {asgardGas},
        new double[] {20.0});
    transientNetwork.setSourceSchedule("kristin", new double[] {0.0, 600.0, 1800.0},
        new SystemInterface[] {kristinGas, kristinHighCo2, kristinGas}, new double[] {20.0, 18.0, 20.0});

    transientNetwork.run(5400.0, 60.0);
    TransientCompositionalPipeNetworkHistory species = transientNetwork.getSpeciesHistory();
    assertEquals(90, species.getElapsedTimeSeconds().length);
    assertEquals(90, species.getNodeMassFractionHistory("karsto", "CO2").length);
    assertTrue(species.getFinalNetworkReport().getMaximumRelativeInventoryResidual() <= 1.0e-8,
        species.getFinalNetworkReport().getMessage());
  }

  /**
   * Early-phase equipment design example from docs/process/early_phase_equipment_design.md.
   */
  @Test
  public void testEarlyPhaseEquipmentDesignDocumentationExample() {
    SystemInterface gas = new SystemSrkEos(273.15 + 30.0, 60.0);
    gas.addComponent("methane", 85.0);
    gas.addComponent("ethane", 7.0);
    gas.addComponent("propane", 4.0);
    gas.addComponent("n-butane", 2.0);
    gas.addComponent("n-heptane", 2.0);
    gas.setMixingRule("classic");
    Stream feed = new Stream("design case feed", gas);
    feed.setFlowRate(200000.0, "kg/hr");
    Separator scrubber = new Separator("27-VG001 export suction scrubber", feed);
    scrubber.setOrientation("vertical");
    neqsim.process.equipment.compressor.Compressor compressor = new neqsim.process.equipment.compressor.Compressor(
        "27-KA001 export compressor", scrubber.getGasOutStream());
    compressor.setOutletPressure(150.0);
    ProcessSystem process = new ProcessSystem("concept");
    process.add(feed);
    process.add(scrubber);
    process.add(compressor);
    process.run();

    neqsim.process.costestimation.equipmentlist.EquipmentList list = new neqsim.process.costestimation.equipmentlist.EquipmentList(
        process).setVesselSizeBasis(neqsim.process.costestimation.equipmentlist.EquipmentList.VesselSizeBasis.SIZED)
        .setDesignPressureRule(neqsim.process.costestimation.equipmentlist.EquipmentList.DesignPressureRule.NORSOK_P002)
        .setDesignFlowFactor(1.10);
    for (neqsim.process.costestimation.equipmentlist.EquipmentListItem item : list.getItems()) {
      if (item.getName().contains("scrubber")) {
        assertTrue(item.getLengthMm() > 3000.0 && item.getLengthMm() < 6000.0);
      } else {
        assertTrue(item.getDriverRatingKw() > 1.2 * item.getPowerKw() - 1.0);
      }
    }
  }

  /**
   * Quick-start example shared by docs/index.md and docs/README.md.
   */
  @Test
  public void testDocumentationLandingPageQuickStart() {
    SystemInterface gas = new SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.05);
    gas.addComponent("propane", 0.03);
    gas.addComponent("CO2", 0.02);
    gas.setMixingRule("classic");

    ThermodynamicOperations ops = new ThermodynamicOperations(gas);
    ops.TPflash();
    gas.initProperties();

    assertTrue(gas.getDensity("kg/m3") > 35.0);
    assertTrue(gas.getDensity("kg/m3") < 50.0);
    assertTrue(gas.getZ() > 0.8);
    assertTrue(gas.getZ() < 1.0);
  }

  /**
   * Process-model evaluator example from docs/process/optimization/OPTIMIZATION_OVERVIEW.md.
   */
  @Test
  public void testProcessModelOptimizationDocumentationExample() {
    SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.10);
    fluid.setMixingRule("classic");
    fluid.setTotalFlowRate(10000.0, "kg/hr");

    Stream feed = new Stream("feed", fluid);
    Separator separator = new Separator("separator", feed);
    ProcessSystem wells = new ProcessSystem("wells");
    wells.add(feed);
    ProcessSystem separation = new ProcessSystem("separation");
    separation.add(separator);
    ProcessModel model = new ProcessModel();
    model.add("wells", wells);
    model.add("separation", separation);

    separator.addCapacityConstraint(new CapacityConstraint("installedGasCapacity", "kg/hr", ConstraintType.HARD)
        .setDesignValue(15000.0).setValueSupplier(() -> feed.getFlowRate("kg/hr")));

    ProcessModelSimulationEvaluator evaluator = new ProcessModelSimulationEvaluator(model);
    evaluator.setIncludeStrategyCapacityConstraints(false);
    evaluator.addParameter("wells::feed.flowRate", 5000.0, 20000.0, "kg/hr");
    evaluator.addObjective("exportGas", new ToDoubleFunction<ProcessModel>() {
      /** {@inheritDoc} */
      @Override
      public double applyAsDouble(ProcessModel processModel) {
        return processModel.getVariableValue("separation::separator.gasOutStream.flowRate", "kg/hr");
      }
    }, ProcessModelSimulationEvaluator.ObjectiveDefinition.Direction.MAXIMIZE);
    evaluator.addConstraintUpperBound("feedLimit", new ToDoubleFunction<ProcessModel>() {
      /** {@inheritDoc} */
      @Override
      public double applyAsDouble(ProcessModel processModel) {
        return processModel.getVariableValue("wells::feed.flowRate", "kg/hr");
      }
    }, 15000.0);
    evaluator.addEquipmentCapacityConstraints();

    ProcessModelSimulationEvaluator.EvaluationResult result = evaluator.evaluate(new double[] {12000.0});
    ProcessModelSimulationEvaluator.BottleneckStatus bottleneck = result.getActiveBottleneck();
    List<ProcessModelSimulationEvaluator.BottleneckStatus> ranked = result.getRankedCapacityConstraints();

    assertTrue(result.isSimulationConverged());
    assertNotNull(bottleneck);
    assertEquals("installedGasCapacity", ranked.get(0).getConstraintName());
  }

  /**
   * State-flash example from docs/thermodynamicoperations/README.md.
   */
  @Test
  public void testThermodynamicOperationsStateFlashDocs() {
    SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    fluid.initProperties();

    double initialEnthalpy = fluid.getEnthalpy();
    fluid.setPressure(30.0, "bara");
    operations.PHflash(initialEnthalpy);
    assertEquals(initialEnthalpy, fluid.getEnthalpy(), 1.0e-3);

    double initialEntropy = fluid.getEntropy();
    fluid.setPressure(70.0, "bara");
    operations.PSflash(initialEntropy);
    assertEquals(initialEntropy, fluid.getEntropy(), 1.0e-6);
  }

  /**
   * PT-envelope example from docs/thermodynamicoperations/README.md.
   */
  @Test
  public void testThermodynamicOperationsPhaseEnvelopeDocs() {
    SystemInterface fluid = new SystemSrkEos(280.0, 10.0);
    fluid.addComponent("methane", 0.75);
    fluid.addComponent("ethane", 0.12);
    fluid.addComponent("propane", 0.08);
    fluid.addComponent("n-butane", 0.05);
    fluid.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.calcPTphaseEnvelope();
    double[] cricondenbar = operations.get("cricondenbar");
    double[] cricondentherm = operations.get("cricondentherm");

    assertTrue(cricondenbar.length >= 2);
    assertTrue(cricondentherm.length >= 2);
    assertTrue(cricondenbar[1] > 0.0);
    assertTrue(cricondentherm[0] > 0.0);
  }

  /**
   * Reactive-flash example from docs/thermodynamicoperations/README.md.
   */
  @Test
  public void testThermodynamicOperationsReactiveFlashDocs() {
    SystemInterface reactive = new SystemSrkEos(600.0, 1.0);
    reactive.addComponent("CO", 0.25);
    reactive.addComponent("water", 0.25);
    reactive.addComponent("CO2", 0.25);
    reactive.addComponent("hydrogen", 0.25);
    reactive.setMixingRule("classic");
    reactive.setMaxNumberOfPhases(1);
    reactive.setNumberOfPhases(1);
    reactive.init(0);
    reactive.init(1);

    ThermodynamicOperations operations = new ThermodynamicOperations(reactive);
    operations.reactiveTPflash();

    double compositionSum = 0.0;
    for (int i = 0; i < reactive.getPhase(0).getNumberOfComponents(); i++) {
      compositionSum += reactive.getPhase(0).getComponent(i).getx();
    }
    assertEquals(1.0, compositionSum, 1.0e-10);
  }

  /**
   * FluidBuilder fluent API example from docs/util/engineering_utilities.md.
   */
  @Test
  public void testFluidBuilderFluentAPI() {
    SystemInterface fluid = FluidBuilder.create(273.15 + 25.0, 60.0).addComponent("methane", 0.85)
        .addComponent("ethane", 0.10).addComponent("propane", 0.05).withMixingRule("classic").build();
    assertNotNull(fluid);
    assertEquals(3, fluid.getNumberOfComponents());
  }

  /**
   * FluidBuilder with EOS selection from docs.
   */
  @Test
  public void testFluidBuilderWithEOS() {
    SystemInterface fluid = FluidBuilder.create(273.15 + 80.0, 200.0).withEOS(FluidBuilder.EOSType.PR)
        .addComponent("methane", 0.50).addComponent("n-hexane", 0.50).withMixingRule("classic").withMultiPhaseCheck()
        .build();
    assertNotNull(fluid);
  }

  /**
   * FluidBuilder oil characterization from docs.
   */
  @Test
  public void testFluidBuilderOilCharacterization() {
    SystemInterface oil = FluidBuilder.create(273.15 + 80.0, 250.0).withEOS(FluidBuilder.EOSType.PR)
        .addComponent("methane", 0.30).addComponent("ethane", 0.08).addTBPFraction("C7", 0.06, 0.092, 0.727)
        .addTBPFraction("C8", 0.05, 0.104, 0.749).addPlusFraction("C20", 0.23, 0.350, 0.88).withLumpedComponents(6)
        .withMixingRule("classic").build();
    assertNotNull(oil);
    // 2 real components (methane, ethane) + 6 lumped pseudo-components from the TBP/plus
    // fractions = 8. Confirms withLumpedComponents(n) actually produces n pseudo-components
    // rather than silently falling back to the StandardLumpingModel's own default of 7 (the real
    // FluidBuilder bug found and fixed alongside the neqsim-api-patterns/neqsim-eos-regression
    // skill doc fix, PR review on #4303).
    assertEquals(8, oil.getPhase(0).getNumberOfComponents());
    new ThermodynamicOperations(oil).TPflash();
    oil.initProperties();
    assertTrue(oil.getNumberOfPhases() >= 1);
  }

  /**
   * FluidBuilder's black-oil preset exercises withLumpedComponents(6) plus a full characterization + mixing-rule +
   * flash sequence in production code (not just documentation) -- confirms the fix to FluidBuilder.build()'s internal
   * ordering (characterize before setting the mixing rule) and its lumping call
   * (configureLumping()...totalPseudoComponents() instead of the overwritten
   * getLumpingModel().setNumberOfLumpedComponents()).
   */
  @Test
  public void testFluidBuilderTypicalBlackOilCharacterizesAndFlashes() {
    SystemInterface oil = FluidBuilder.typicalBlackOil(353.15, 250.0);
    assertNotNull(oil);
    // 8 real components (methane..n-hexane) + 6 lumped pseudo-components from the C7-C10 TBP
    // fractions and the C20 plus fraction = 14.
    assertEquals(14, oil.getPhase(0).getNumberOfComponents());
    new ThermodynamicOperations(oil).TPflash();
    oil.initProperties();
    assertTrue(oil.getNumberOfPhases() >= 1);
  }

  /**
   * neqsim-api-patterns SKILL.md "Oil Characterization (C7+ Fractions)" recipe, verifying the corrected lumping call
   * (configureLumping()...totalPseudoComponents()) actually produces the requested pseudo-component count, and that
   * characterizing before setting the mixing rule lets a flash run without the ArrayIndexOutOfBoundsException the
   * reversed order throws.
   */
  @Test
  public void testApiPatternsOilCharacterizationLumpingDoc() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 25.0, 60.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.05);
    fluid.setMixingRule("classic");
    fluid.addTBPfraction("C7", 0.05, 92.0 / 1000, 0.727);
    fluid.addTBPfraction("C8", 0.04, 104.0 / 1000, 0.749);
    fluid.addPlusFraction("C20", 0.02, 350.0 / 1000, 0.88);
    fluid.getCharacterization().configureLumping().model("standard").totalPseudoComponents(6).build();
    fluid.getCharacterization().characterisePlusFraction();
    fluid.setMixingRule("classic");
    // 3 real components (methane, ethane, propane) + 6 lumped pseudo-components = 9.
    assertEquals(9, fluid.getPhase(0).getNumberOfComponents());
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertTrue(fluid.getNumberOfPhases() >= 1);
  }

  /**
   * neqsim-eos-regression SKILL.md "TBP Fraction Setup" recipe, reproducing the exact counts the PR review on #4303
   * reported from a failing JUnit assertion against the pre-fix recipe (7 pseudo-components / 12 total instead of 6 /
   * 11), now passing against the corrected recipe.
   */
  @Test
  public void testEosRegressionLumpingAndMixingRuleOrderingDoc() {
    SystemInterface fluid = new SystemPrEos(273.15 + 100.0, 200.0);
    fluid.addComponent("methane", 0.60);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-butane", 0.03);
    fluid.addComponent("n-pentane", 0.02);
    fluid.addTBPfraction("C7", 0.05, 92.0 / 1000, 0.727);
    fluid.addTBPfraction("C8", 0.04, 104.0 / 1000, 0.749);
    fluid.addTBPfraction("C9", 0.03, 119.0 / 1000, 0.768);
    fluid.addPlusFraction("C10", 0.10, 200.0 / 1000, 0.830);
    fluid.getCharacterization().configureLumping().model("standard").totalPseudoComponents(6).build();
    fluid.getCharacterization().characterisePlusFraction();
    fluid.setMixingRule("classic");
    // 5 real components + 6 lumped pseudo-components = 11, matching the PR review's own
    // reproduction (not 12, which is what the broken setNumberOfLumpedComponents(6) call left in
    // place: 5 real + the StandardLumpingModel's unconfigured default of 7).
    assertEquals(11, fluid.getPhase(0).getNumberOfComponents());
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertTrue(fluid.getNumberOfPhases() >= 1);
  }

  /**
   * FluidBuilder preset fluids from docs.
   */
  @Test
  public void testFluidBuilderPresets() {
    assertNotNull(FluidBuilder.leanNaturalGas(298.15, 60.0));
    assertNotNull(FluidBuilder.richNaturalGas(298.15, 60.0));
    assertNotNull(FluidBuilder.typicalBlackOil(353.15, 250.0));
    assertNotNull(FluidBuilder.gasCondensate(353.15, 150.0));
    assertNotNull(FluidBuilder.dryExportGas(298.15, 70.0));
    assertNotNull(FluidBuilder.co2Rich(298.15, 80.0));
    assertNotNull(FluidBuilder.acidGas(298.15, 50.0));
  }

  /**
   * Field-development quick start example from docs/fielddevelopment/README.md.
   */
  @Test
  public void testFieldDevelopmentReadmeQuickStart() {
    FieldConcept concept = FieldConcept.oilDevelopment("My Field", 8, 5000.0, 0.20);
    ConceptEvaluator evaluator = new ConceptEvaluator();
    ConceptKPIs kpis = evaluator.evaluate(concept);

    assertTrue(kpis.getTotalCapexMUSD() > 0.0);
    assertTrue(kpis.getFieldLifeYears() > 0.0);
    assertTrue(kpis.getEstimatedRecoveryPercent() > 0.0);
    assertTrue(Double.isFinite(kpis.getCo2IntensityKgPerBoe()));
  }

  /**
   * Field-development template comparison example from docs/fielddevelopment/README.md.
   */
  @Test
  public void testFieldDevelopmentReadmeTemplateComparison() {
    DevelopmentCaseTemplate tieback = GreenfieldConceptFactory.subseaTieback("Book Tieback");
    DevelopmentCaseTemplate fpso = GreenfieldConceptFactory.standaloneFpso("Book FPSO");

    assertNotNull(tieback.getSummary());
    assertNotNull(fpso.getSummary());
    assertTrue(tieback.getFacilityConfig().getBlocks().size() > 0);
    assertTrue(fpso.getTotalCapexMusd() > tieback.getTotalCapexMusd());
  }

  /**
   * Artificial-lift screening example from docs/fielddevelopment/API_GUIDE.md.
   */
  @Test
  public void testArtificialLiftScreenerApiGuideExample() {
    ArtificialLiftScreener lift = new ArtificialLiftScreener();
    lift.setReservoirPressure(180.0, "bara");
    lift.setWaterCut(0.70);
    lift.setFormationGOR(100.0);
    lift.setProductivityIndex(15.0);
    lift.setWellDepth(2800.0, "m");
    lift.setReservoirTemperature(95.0, "C");
    lift.setGasLiftAvailable(true);
    lift.setElectricityAvailable(true);

    ScreeningResult screening = lift.screen();
    List<MethodResult> results = screening.getAllMethods();
    for (MethodResult method : results) {
      if (method.feasible) {
        assertTrue(Double.isFinite(method.productionRate) && method.productionRate > 0.0);
        assertTrue(Double.isFinite(method.powerConsumption) && method.powerConsumption >= 0.0);
      } else {
        assertNotNull(method.infeasibilityReason);
      }
    }

    LiftMethod recommended = screening.getRecommendedMethod();
    assertNotNull(recommended);
  }

  /**
   * Host tie-in capacity example from docs/fielddevelopment/HOST_TIE_IN_CAPACITY.md.
   */
  @Test
  public void testHostTieInCapacityDocExample() {
    final Stream hostFeed = createDocHostFeed();
    hostFeed.addCapacityConstraint(new CapacityConstraint("hostFeedFlow", "kg/hr", ConstraintType.HARD)
        .setDesignValue(2500.0).setValueSupplier(() -> hostFeed.getFlowRate("kg/hr")));
    ProcessSystem hostProcess = new ProcessSystem("host process");
    hostProcess.add(hostFeed);

    HostFacility host = HostFacility.builder("Example Host").gasCapacity(10.0).processSystem(hostProcess).build();
    ProductionProfileSeries base = new ProductionProfileSeries("base host").addPeriod(2028, 1.0, 0.0, 0.0, 0.0);
    ProductionProfileSeries satellite = new ProductionProfileSeries("satellite").addPeriod(2028, 4.0, 0.0, 0.0, 0.0);
    HostTieInPoint tieInPoint = new HostTieInPoint("Host Feed", "kg/hr").setGasToProcessRateFactor(1000.0);

    TieInCapacityResult result = new TieInCapacityPlanner(host).setHostProductionProfile(base)
        .setSatelliteProductionProfile(satellite).setAllocationPolicy(CapacityAllocationPolicy.BASE_FIRST)
        .setTieInPoint(tieInPoint).run();

    assertTrue(result.hasHoldback());
    assertNotNull(result.toMarkdownTable());
    assertTrue(result.getPeriodResults().get(0).isProcessModelUsed());
  }

  /**
   * Creates a simple host feed stream for the host tie-in capacity documentation example.
   *
   * @return configured host feed stream
   */
  private Stream createDocHostFeed() {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(288.15, 60.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    Stream hostFeed = new Stream("Host Feed", gas);
    hostFeed.setFlowRate(1000.0, "kg/hr");
    return hostFeed;
  }

  /**
   * JSON visualization example from docs/integration/web_api_json_process_builder.md.
   *
   * @throws IOException if DEXPI export fails
   */
  @Test
  public void testWebApiJsonVisualizationDocExample() throws IOException {
    String jsonString = "{" + "\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":50.0,"
        + "\"mixingRule\":\"classic\",\"components\":{\"methane\":0.9,\"ethane\":0.1}}," + "\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\"," + "\"properties\":{\"flowRate\":[1000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"HP Sep\",\"inlet\":\"feed\"},"
        + "{\"type\":\"Compressor\",\"name\":\"Export Compressor\"," + "\"inlet\":\"HP Sep.gasOut\","
        + "\"properties\":{\"outletPressure\":[80.0,\"bara\"]}}]," + "\"autoRun\":true}";

    SimulationResult result = ProcessSystem.fromJsonAndRun(jsonString);
    assertTrue(result.isSuccess(), result.toJson());
    ProcessSystem process = result.getProcessSystem();

    String dot = process.toDOT();
    assertTrue(dot.contains("digraph"));
    assertTrue(dot.contains("Export Compressor"));

    ByteArrayOutputStream dexpiXml = new ByteArrayOutputStream();
    DexpiXmlWriter.write(process, dexpiXml);
    String dexpi = new String(dexpiXml.toByteArray(), StandardCharsets.UTF_8);
    assertTrue(dexpi.contains("PlantModel"));
    assertTrue(dexpi.contains("CentrifugalCompressor"));
  }

  /**
   * HeatMaterialBalance usage from docs.
   */
  @Test
  public void testHeatMaterialBalanceDoc() {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(1000.0, "kg/hr");
    Separator sep = new Separator("Sep", feed);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.run();

    HeatMaterialBalance hmb = new HeatMaterialBalance(process);
    String json = hmb.toJson();
    String csv = hmb.streamTableToCSV();

    hmb.setTemperatureUnit("K").setPressureUnit("barg").setFlowUnit("kg/sec");

    assertNotNull(json);
    assertNotNull(csv);
    assertFalse(json.isEmpty());
  }

  /**
   * SensitivityAnalysis usage from docs.
   */
  @Test
  public void testSensitivityAnalysisDoc() {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(1000.0, "kg/hr");
    Compressor comp = new Compressor("Comp", feed);
    comp.setOutletPressure(100.0);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(comp);
    process.run();

    SensitivityAnalysis sa = new SensitivityAnalysis(process);

    sa.setParameter("Outlet Pressure", 70.0, 150.0, 8, (proc, val) -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      c.setOutletPressure(val);
    });

    sa.addOutput("Power (kW)", proc -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      return c.getPower("kW");
    });

    SensitivityAnalysis.SensitivityResult result = sa.run();
    assertNotNull(result.toJson());
    assertTrue(result.getSize() > 0);
    assertNotNull(result.getOutput("Power (kW)"));
    assertNotNull(result.getParameterValues());
  }

  /**
   * MonteCarloSimulator usage from docs.
   */
  @Test
  public void testMonteCarloSimulatorDoc() {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(1000.0, "kg/hr");
    Compressor comp = new Compressor("Comp", feed);
    comp.setOutletPressure(100.0);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(comp);
    process.run();

    MonteCarloSimulator mc = new MonteCarloSimulator(process, 10);
    mc.setSeed(42);

    mc.addTriangularParameter("Outlet P", 80.0, 100.0, 150.0, (proc, val) -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      c.setOutletPressure(val);
    });

    mc.setOutputExtractor("Power (kW)", proc -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      return c.getPower("kW");
    });

    MonteCarloSimulator.MonteCarloResult result = mc.run();
    assertTrue(result.getP10() > 0);
    assertTrue(result.getP50() > 0);
    assertTrue(result.getP90() > 0);
    assertTrue(result.getMean() > 0);
    assertTrue(result.getStdDev() >= 0);
    // getProbabilityBelow used in doc
    double prob = result.getProbabilityBelow(0);
    assertTrue(prob >= 0 && prob <= 100);
    assertNotNull(result.toJson());
    assertNotNull(result.getTornado());
  }

  /**
   * ConvergenceDiagnostics usage from docs.
   */
  @Test
  public void testConvergenceDiagnosticsDoc() {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(1000.0, "kg/hr");

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.run();

    neqsim.process.equipment.util.ConvergenceDiagnostics diag = new neqsim.process.equipment.util.ConvergenceDiagnostics(
        process);
    neqsim.process.equipment.util.ConvergenceDiagnostics.DiagnosticReport report = diag.analyze();

    // Doc API calls
    boolean converged = report.isConverged();
    List<String> suggestions = report.getSuggestions();
    String json = report.toJson();
    assertNotNull(json);
    assertNotNull(suggestions);
    assertNotNull(report.getRecycleStatuses());
    assertNotNull(report.getAdjusterStatuses());
  }

  /**
   * HydrateRiskMapper usage from docs.
   */
  @Test
  public void testHydrateRiskMapperDoc() {
    SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(298.15, 100.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("propane", 0.03);
    fluid.addComponent("water", 0.07);
    fluid.setMixingRule("classic");

    HydrateRiskMapper mapper = new HydrateRiskMapper(fluid);

    // Add pipeline profile (km, bara, C) as shown in docs
    mapper.addProfilePoint(0.0, 100.0, 60.0);
    mapper.addProfilePoint(10.0, 95.0, 40.0);
    mapper.addProfilePoint(50.0, 75.0, 4.0);

    mapper.setRiskThresholds(3.0, 6.0);

    HydrateRiskMapper.RiskProfile profile = mapper.calculate();

    for (HydrateRiskMapper.RiskPoint rp : profile.getPoints()) {
      // doc references these exact fields
      double dist = rp.distanceKm;
      HydrateRiskMapper.RiskLevel level = rp.riskLevel;
      double subcooling = rp.subcoolingC;
      assertNotNull(level);
    }

    assertNotNull(profile.toJson());
    assertNotNull(profile.getOverallRisk());
    assertTrue(profile.getCriticalPointCount() >= 0);
  }

  /**
   * Scale prediction API examples from docs/pvtsimulation/scale_prediction_api.md.
   *
   * @throws Exception if the EOS scale-potential calculation fails
   */
  @Test
  public void testScalePredictionApiDocExamples() throws Exception {
    ScalePredictionCalculator calc = new ScalePredictionCalculator();
    calc.setCalciumConcentration(400.0);
    calc.setBariumConcentration(10.0);
    calc.setStrontiumConcentration(5.0);
    calc.setIronConcentration(2.0);
    calc.setMagnesiumConcentration(1300.0);
    calc.setSodiumConcentration(11000.0);
    calc.setBicarbonateConcentration(150.0);
    calc.setSulphateConcentration(10.0);
    calc.setTotalDissolvedSolids(35000.0);
    calc.setTemperatureCelsius(80.0);
    calc.setPressureBara(100.0);
    calc.setCO2PartialPressure(2.0);
    calc.enableAutoPH();
    calc.calculate();

    double siCaCO3 = calc.getCaCO3SaturationIndex();
    double siBaSO4 = calc.getBaSO4SaturationIndex();
    boolean risk = calc.hasScalingRisk();
    String calculatorJson = calc.toJson();
    assertTrue(Double.isFinite(siCaCO3));
    assertTrue(Double.isFinite(siBaSO4));
    assertNotNull(calculatorJson);

    SystemInterface brine = new SystemElectrolyteCPAstatoil(273.15 + 80.0, 100.0);
    brine.addComponent("CO2", 0.01);
    brine.addComponent("water", 0.90);
    brine.addComponent("Na+", 0.03);
    brine.addComponent("Cl-", 0.035);
    brine.addComponent("Ca++", 0.005);
    brine.addComponent("Ba++", 0.001);
    brine.addComponent("SO4--", 0.002);
    brine.addComponent("HCO3-", 0.005);
    brine.chemicalReactionInit();
    brine.createDatabase(true);
    brine.setMixingRule(10);
    brine.setMultiPhaseCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(brine);
    ops.TPflash();
    brine.initProperties();
    int aqPhase = brine.getPhaseNumberOfPhase("aqueous");
    ops.checkScalePotential(aqPhase);
    String[][] table = ops.getResultTable();
    assertTrue(table.length > 1);

    SystemInterface pitzer = new SystemPitzer(313.15, 50.0);
    pitzer.addComponent("methane", 5.0);
    pitzer.addComponent("CO2", 0.05);
    pitzer.addComponent("n-heptane", 2.0);
    pitzer.addComponent("water", 55.5);
    pitzer.addComponent("Ca++", 6.0e-4);
    pitzer.addComponent("Cl-", 2.0e-4);
    pitzer.addComponent("HCO3-", 1.0e-3);
    pitzer.chemicalReactionInit();
    pitzer.createDatabase(true);
    pitzer.setMixingRule("classic");
    pitzer.setMultiPhaseCheck(true);
    ThermodynamicOperations pitzerOps = new ThermodynamicOperations(pitzer);
    pitzerOps.TPflash();
    pitzer.initProperties();
    double calciteScalePotential = pitzerOps.getRelativeScalePotential("CaCO3");
    assertTrue(pitzer.hasPhaseType("gas"));
    assertTrue(pitzer.hasPhaseType("oil"));
    assertTrue(pitzer.hasPhaseType("aqueous"));
    assertTrue(Double.isFinite(calciteScalePotential) && calciteScalePotential > 0.0);

    WaterCompatibilityScreener screener = new WaterCompatibilityScreener();
    screener.setFormationWater(400, 200, 50, 2, 150, 10, 50000, 90, 200, 3.0, 6.2);
    screener.setInjectionWater(400, 0, 5, 0, 140, 2700, 35000, 15, 200, 0.3, 8.1);
    screener.setMixingRatios(new double[] {0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100});
    screener.calculate();
    assertNotNull(screener.getWorstCaseScale());
    assertTrue(Double.isFinite(screener.getWorstCaseRatio()));
    assertTrue(Double.isFinite(screener.getWorstCaseSI()));

    FlowlineScaleProfile profile = new FlowlineScaleProfile();
    profile.setWaterChemistry(400, 10, 5, 0, 150, 10, 40000, 2.0, 6.5);
    profile.setInletConditions(90.0, 250.0);
    profile.setOutletConditions(15.0, 50.0);
    profile.setNumberOfSegments(50);
    profile.calculate();
    assertTrue(Double.isFinite(profile.getMaxSI("CaCO3")));
    assertTrue(Double.isFinite(profile.getMaxSI("BaSO4")));
    assertNotNull(profile.toJson());

    ScaleMassCalculator massCal = new ScaleMassCalculator(calc);
    massCal.setWaterVolume(1000.0);
    double caMolL = 400.0 / 40078.0;
    double co3MolL = 150.0 / 61017.0;
    double mass = massCal.calcCaCO3Mass(caMolL, co3MolL, calc.getCaCO3SaturationIndex());
    assertTrue(mass >= 0.0);

    BariteCelestiteSolidSolution solidSolution = new BariteCelestiteSolidSolution();
    solidSolution.setAqueousActivities(0.001, 0.005, 0.01);
    solidSolution.setEndMemberKsp(1.08e-10, 3.44e-7);
    solidSolution.setMargules(2.3);
    solidSolution.calculate();
    assertTrue(solidSolution.getBaSO4MoleFraction() >= 0.0);
    assertTrue(solidSolution.getBaSO4MoleFraction() <= 1.0);
    assertTrue(Double.isFinite(solidSolution.getTotalSaturationIndex()));
    assertNotNull(solidSolution.toJson());
  }

  /**
   * EOSComparison usage from docs.
   */
  @Test
  public void testEOSComparisonDoc() {
    EOSComparison comp = new EOSComparison();
    comp.addComponent("methane", 0.85);
    comp.addComponent("ethane", 0.10);
    comp.addComponent("propane", 0.05);
    comp.setConditions(273.15 + 25.0, 60.0);
    comp.setEOSTypes(EOSComparison.EOSType.SRK, EOSComparison.EOSType.PR, EOSComparison.EOSType.GERG2008);

    EOSComparison.ComparisonResult result = comp.compare();
    assertNotNull(result.toJson());

    // Check property deviations as in doc
    double densityDev = result.getMaxDeviation("density");
    assertTrue(densityDev >= 0);
  }

  /**
   * DistillationColumn usage from docs/process/equipment/distillation.md.
   */
  @Test
  public void testDistillationColumnDoc() {
    SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(216.0, 30.0);
    fluid.addComponent("nitrogen", 1.67366E-3);
    fluid.addComponent("CO2", 1.06819E-4);
    fluid.addComponent("methane", 5.14168E-1);
    fluid.addComponent("ethane", 1.92528E-1);
    fluid.addComponent("propane", 1.70001E-1);
    fluid.addComponent("i-butane", 3.14561E-2);
    fluid.addComponent("n-butane", 5.58678E-2);
    fluid.addComponent("i-pentane", 1.29573E-2);
    fluid.addComponent("n-pentane", 1.23719E-2);
    fluid.addComponent("n-hexane", 5.12878E-3);
    fluid.addComponent("n-heptane", 1.0E-2);
    fluid.setMixingRule("classic");

    Stream apiFeed = new Stream("doc distillation api feed", fluid.clone());
    apiFeed.setFlowRate(100.0, "kg/hr");
    apiFeed.run();

    DistillationColumn apiColumn = new DistillationColumn("Doc API Column", 10, true, true);
    apiColumn.addFeedStream(apiFeed, 5);
    apiColumn.setCondenserTemperature(273.15 + 40.0);
    apiColumn.setReboilerTemperature(273.15 + 120.0);
    apiColumn.setTopPressure(15.0);
    apiColumn.setBottomPressure(16.0);
    apiColumn.setCondenserRefluxRatio(3.0);
    apiColumn.getCondenser().setHeatInput(-5000000.0);
    apiColumn.getReboiler().setHeatInput(6000000.0);
    apiColumn.setReboilerBoilupRatio(2.5);
    apiColumn.setMaxNumberOfIterations(50);
    apiColumn.setTemperatureTolerance(0.01);
    apiColumn.setMassBalanceTolerance(0.05);
    apiColumn.setEnthalpyBalanceTolerance(0.05);
    apiColumn.setRelaxationFactor(0.5);
    apiColumn.setMeshResidualTolerance(10.0);
    apiColumn.setEnforceMeshResidualTolerance(true);
    apiColumn.setSolverType(DistillationColumn.SolverType.DIRECT_SUBSTITUTION);

    assertNotNull(apiColumn.getCondenser());
    assertNotNull(apiColumn.getReboiler());
    assertEquals(10.0, apiColumn.getMeshResidualTolerance(), 0.0);
    assertTrue(apiColumn.isEnforceMeshResidualTolerance());

    Stream runFeed = new Stream("doc distillation run feed", fluid.clone());
    runFeed.setFlowRate(100.0, "kg/hr");
    runFeed.run();

    DistillationColumn column = new DistillationColumn("Doc MESH Deethanizer", 5, true, false);
    column.addFeedStream(runFeed, 5);
    column.getReboiler().setOutletTemperature(105.0 + 273.15);
    column.setTopPressure(30.0);
    column.setBottomPressure(32.0);
    column.setMaxNumberOfIterations(150);
    column.setSolverType(DistillationColumn.SolverType.MESH_RESIDUAL);
    column.run();

    assertTrue(column.solved());
    assertNotNull(column.getGasOutStream());
    assertNotNull(column.getLiquidOutStream());
    assertTrue(column.getTrays().size() > 0);
    assertTrue(Double.isFinite(column.getTray(0).getTemperature()));
    assertTrue(Double.isFinite(column.getTray(0).getVaporFlowRate("kg/hr")));
    assertTrue(Double.isFinite(column.getTray(0).getLiquidFlowRate("kg/hr")));
    assertTrue(Double.isFinite(column.getLastMeshResidualNorm()));
    assertTrue(Double.isFinite(column.getLastMeshMaterialResidualNorm()));
    assertTrue(Double.isFinite(column.getLastMeshEquilibriumResidualNorm()));
    assertTrue(Double.isFinite(column.getLastMeshSummationResidualNorm()));
    assertTrue(Double.isFinite(column.getLastMeshEnergyResidualNorm()));
    assertTrue(Double.isFinite(column.getLastMeshSpecificationResidualNorm()));
    assertTrue(column.getLastMeshResidualVector().length > 0);

    ColumnSpecification bottomPurity = new ColumnSpecification(ColumnSpecification.SpecificationType.PRODUCT_PURITY,
        ColumnSpecification.ProductLocation.BOTTOM, 0.50, "propane");
    Stream builderFeed = new Stream("doc builder distillation feed", fluid.clone());
    builderFeed.setFlowRate(100.0, "kg/hr");
    builderFeed.run();
    DistillationColumn builderColumn = DistillationColumn.builder("Doc Builder Column").numberOfTrays(3)
        .withCondenserAndReboiler().topPressure(25.0, "bara").bottomPressure(26.0, "bara").temperatureTolerance(1.0e-3)
        .massBalanceTolerance(1.0e-2).maxIterations(20).insideOut().internalDiameter(1.2).addFeedStream(builderFeed, 2)
        .topProductPurity("ethane", 0.50).bottomSpecification(bottomPurity).build();
    assertEquals(DistillationColumn.SolverType.INSIDE_OUT, builderColumn.getSolverType());
    assertEquals(1.2, builderColumn.getInternalDiameter(), 1.0e-12);
    assertNotNull(builderColumn.getTopSpecification());
    assertNotNull(builderColumn.getBottomSpecification());

    DistillationColumn modeColumn = new DistillationColumn("Doc Mode Column", 10, true, true);
    modeColumn.setCondenserMode(DistillationColumn.CondenserMode.PARTIAL);
    modeColumn.setCondenserMode(DistillationColumn.CondenserMode.TOTAL);
    assertEquals(DistillationColumn.CondenserMode.TOTAL, modeColumn.getCondenserMode());
    modeColumn.setCondenserLiquidReflux(500.0, "kg/hr");
    assertEquals(DistillationColumn.CondenserMode.LIQUID_REFLUX_SPLIT, modeColumn.getCondenserMode());
    modeColumn.setReboilerMode(DistillationColumn.ReboilerMode.EQUILIBRIUM);
    modeColumn.setReboilerVaporBoilupRatio(1.8);
    assertEquals(DistillationColumn.ReboilerMode.VAPOR_BOILUP_RATIO, modeColumn.getReboilerMode());

    apiColumn.setMurphreeEfficiency(0.70);
    apiColumn.setMurphreeEfficiency(3, 0.65);
    assertEquals(0.65, apiColumn.getMurphreeEfficiency(3), 1.0e-12);
    apiColumn.clearPerStageMurphreeEfficiency();
    assertEquals(0.70, apiColumn.getMurphreeEfficiency(3), 1.0e-12);

    apiColumn.setDynamicColumnEnabled(true);
    apiColumn.setDynamicEnergyEnabled(true);
    apiColumn.setTrayWeirHeight(0.05);
    apiColumn.setTrayWeirLength(1.0);
    apiColumn.setTrayDryPressureDrop(200.0);
    assertTrue(apiColumn.isDynamicColumnEnabled());
    assertTrue(apiColumn.isDynamicEnergyEnabled());
    assertEquals(DistillationColumn.DynamicColumnModel.EXPERIMENTAL_EULER, apiColumn.getDynamicColumnModel());
    assertTrue(apiColumn.isDynamicColumnModelExperimental());

    Stream sideDrawFeed = createDocMethaneFeed("doc side draw feed");
    DistillationColumn sideDrawColumn = new DistillationColumn("Doc Side Draw Column", 1, false, false);
    sideDrawColumn.addFeedStream(sideDrawFeed, 0);
    sideDrawColumn.setGasSideDrawFraction(0, 0.10);
    sideDrawColumn.setLiquidSideDrawFraction(0, 0.0);
    DistillationColumn.ColumnSideDrawSpecification sideDrawSpec = sideDrawColumn.addSideDrawFlowSpecification(0,
        DistillationColumn.SideDrawPhase.GAS, 25.0, "kg/hr");
    sideDrawSpec.setTolerance(1.0e-5);
    sideDrawSpec.setMaxIterations(15);
    sideDrawColumn.setMaxColumnTearIterations(20);
    sideDrawColumn.setColumnTearTolerance(1.0e-5);
    sideDrawColumn.run();
    StreamInterface gasSideDraw = sideDrawColumn.getSideDrawStream(0, DistillationColumn.SideDrawPhase.GAS);
    List<StreamInterface> allSideDraws = sideDrawColumn.getSideDrawStreams();
    assertTrue(gasSideDraw.getFlowRate("kg/hr") > 0.0);
    assertTrue(allSideDraws.contains(gasSideDraw));
    assertTrue(Double.isFinite(sideDrawSpec.getLastActualFlowRate()));
    assertTrue(Double.isFinite(sideDrawSpec.getLastRelativeResidual()));
    assertTrue(sideDrawColumn.isLastColumnTearConverged());

    Stream pumparoundFeed = createDocPentaneFeed("doc pumparound feed");
    DistillationColumn pumparoundColumn = new DistillationColumn("Doc Pumparound Column", 1, false, false);
    pumparoundColumn.addFeedStream(pumparoundFeed, 0);
    DistillationColumn.ColumnPumparound pumparound = pumparoundColumn.addLiquidPumparound("PA-1", 0, 0, 0.15, 10.0);
    pumparoundColumn.setMaxPumparoundIterations(12);
    pumparoundColumn.setPumparoundTolerance(1.0e-4);
    pumparoundColumn.run();
    assertNotNull(pumparound.getReturnStream());
    assertTrue(Double.isFinite(pumparoundColumn.getLastColumnTearResidual()));
    assertTrue(pumparoundColumn.getLastPumparoundRelativeChange() >= 0.0);

    column.setInternalDiameter(1.5);
    ColumnInternalsDesigner designer = column.calcColumnInternals("sieve");
    assertTrue(designer.getTotalPressureDrop() >= 0.0);
    column.enableHydraulicPressureDropCoupling("sieve");
    assertTrue(column.isHydraulicPressureDropCouplingEnabled());

    DistillationColumn shortcutColumn = new DistillationColumn("Doc Shortcut Init Column", 3, true, true);
    DistillationColumn.ShortcutInitializationResult init = shortcutColumn.initializeFromShortcut(runFeed, "ethane",
        "propane", 0.90, 0.90, 1.3);
    assertNotNull(init);
    assertNotNull(shortcutColumn.getLastShortcutInitializationResult());
    shortcutColumn.setMaxTrayOptimizationCandidates(5);
    shortcutColumn.setMaxTrayOptimizationTimeSeconds(1.0);
    assertTrue(shortcutColumn.getMaxTrayOptimizationCandidates() > 0);
    assertTrue(shortcutColumn.getMaxTrayOptimizationTimeSeconds() > 0.0);

    Stream rateGas = createDocRateBasedGas("doc rate gas", 0.10);
    Stream rateLiquid = createDocRateBasedLiquid("doc rate liquid", 0.0);
    RateBasedPackedColumn absorber = new RateBasedPackedColumn("Doc CO2 absorber", rateGas, rateLiquid);
    absorber.setColumnDiameter(1.2);
    absorber.setPackedHeight(6.0);
    absorber.setNumberOfSegments(3);
    absorber.setPackingType("Pall-Ring-50");
    absorber.setTransferComponents("CO2");
    absorber.run();
    StreamInterface treatedGas = absorber.getGasOutStream();
    String report = absorber.toJson();
    assertNotNull(treatedGas);
    assertNotNull(report);
  }

  /**
   * Create a methane feed for distillation side-draw documentation examples.
   *
   * @param name stream name
   * @return initialized methane stream
   */
  private Stream createDocMethaneFeed(String name) {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(300.0, 10.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    Stream feed = new Stream(name, gas);
    feed.setFlowRate(100.0, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Create a liquid pentane feed for pumparound documentation examples.
   *
   * @param name stream name
   * @return initialized pentane stream
   */
  private Stream createDocPentaneFeed(String name) {
    SystemInterface liquid = new neqsim.thermo.system.SystemSrkEos(300.0, 10.0);
    liquid.addComponent("n-pentane", 1.0);
    liquid.setMixingRule("classic");
    Stream feed = new Stream(name, liquid);
    feed.setFlowRate(100.0, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Create a gas stream for rate-based packed-column documentation examples.
   *
   * @param name stream name
   * @param co2Fraction carbon dioxide mole fraction
   * @return initialized gas stream
   */
  private Stream createDocRateBasedGas(String name, double co2Fraction) {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(313.15, 50.0);
    gas.addComponent("methane", 1.0 - co2Fraction);
    gas.addComponent("CO2", co2Fraction);
    gas.setMixingRule("classic");
    Stream stream = new Stream(name, gas);
    stream.setFlowRate(1000.0, "kg/hr");
    stream.run();
    stream.getThermoSystem().initProperties();
    return stream;
  }

  /**
   * Create a liquid stream for rate-based packed-column documentation examples.
   *
   * @param name stream name
   * @param co2Fraction carbon dioxide mole fraction
   * @return initialized liquid stream
   */
  private Stream createDocRateBasedLiquid(String name, double co2Fraction) {
    SystemInterface liquid = new neqsim.thermo.system.SystemSrkEos(303.15, 50.0);
    liquid.addComponent("water", 1.0 - co2Fraction);
    liquid.addComponent("CO2", co2Fraction);
    liquid.setMixingRule("classic");
    Stream stream = new Stream(name, liquid);
    stream.setFlowRate(2000.0, "kg/hr");
    stream.run();
    stream.getThermoSystem().initProperties();
    return stream;
  }

  /**
   * PinchAnalyzer usage from docs/process/engineering_utilities_v2.md.
   */
  @Test
  public void testPinchAnalyzerDoc() {
    ProcessSystem process = new ProcessSystem();
    PinchAnalyzer analyzer = new PinchAnalyzer(process);
    analyzer.setMinApproachTemperature(10.0);

    // Manual stream specification as in doc
    analyzer.addHotStream("Hot1", 473.15, 323.15, 150000.0);
    analyzer.addColdStream("Cold1", 293.15, 393.15, 100000.0);
    analyzer.analyze();

    // All doc API calls
    double pinchT = analyzer.getPinchTemperature();
    double minHot = analyzer.getMinHotUtilityDuty();
    double minCold = analyzer.getMinColdUtilityDuty();
    double recovery = analyzer.getEnergyRecoveryFraction();
    List<PinchAnalyzer.HeatExchangerMatch> matches = analyzer.getMatches();

    List<double[]> hotCurve = analyzer.getHotCompositeCurve();
    List<double[]> coldCurve = analyzer.getColdCompositeCurve();
    List<double[]> grandCurve = analyzer.getGrandCompositeCurve();

    String json = analyzer.toJson();

    assertNotNull(json);
    assertNotNull(matches);
    assertNotNull(hotCurve);
    assertNotNull(coldCurve);
    assertNotNull(grandCurve);
    assertTrue(recovery >= 0.0 && recovery <= 1.0);
  }

  /**
   * DCFCalculator usage from docs.
   */
  @Test
  public void testDCFCalculatorDoc() {
    DCFCalculator dcf = new DCFCalculator();
    dcf.setDiscountRate(0.08);
    dcf.setProjectLifeYears(20);
    dcf.setTaxRate(0.22);
    dcf.setRoyaltyRate(0.0);
    dcf.setDepreciationYears(6.0);
    dcf.setInflationRate(0.02);

    dcf.addCapex(0, 500e6);
    dcf.addCapex(1, 300e6);

    double[] production = new double[20];
    for (int i = 2; i < 20; i++) {
      production[i] = 10e6;
    }
    dcf.setAnnualProduction(production);
    dcf.setProductPrice(1.5);
    dcf.setAnnualOpex(50e6);

    dcf.calculate();

    double npv = dcf.getNPV();
    double irr = dcf.getIRR();
    int payback = dcf.getPaybackYear();
    double pi = dcf.getProfitabilityIndex();
    double[] cashFlow = dcf.getAnnualCashFlow();
    double[] discounted = dcf.getDiscountedCashFlow();
    String json = dcf.toJson();

    assertNotNull(json);
    assertNotNull(cashFlow);
    assertNotNull(discounted);
    assertEquals(20, cashFlow.length);
  }

  /**
   * DebottleneckAnalyzer usage from docs.
   */
  @Test
  public void testDebottleneckAnalyzerDoc() {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(1000.0, "kg/hr");
    Separator sep = new Separator("Sep", feed);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.run();

    DebottleneckAnalyzer analyzer = new DebottleneckAnalyzer(process);
    analyzer.setWarningThreshold(0.85);
    analyzer.setCriticalThreshold(0.95);
    analyzer.analyze();

    String primary = analyzer.getPrimaryBottleneck();
    double util = analyzer.getOverallUtilization();
    int overloaded = analyzer.getOverloadedCount();

    List<DebottleneckAnalyzer.EquipmentStatus> ranked = analyzer.getRankedEquipment();
    for (DebottleneckAnalyzer.EquipmentStatus es : ranked) {
      // doc references these exact fields
      String name = es.name;
      String type = es.type;
      double maxU = es.maxUtilization;
      String status = es.status;
      String suggestion = es.suggestion;
    }

    List<DebottleneckAnalyzer.EquipmentStatus> constrained = analyzer.getConstrainedEquipment();
    String json = analyzer.toJson();
    assertNotNull(json);
  }

  /**
   * FiredHeater usage from docs.
   */
  @Test
  public void testFiredHeaterDoc() {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    Stream feedStream = new Stream("feed", gas);
    feedStream.setFlowRate(1000.0, "kg/hr");

    FiredHeater heater = new FiredHeater("Crude Heater", feedStream);
    heater.setOutletTemperature(273.15 + 350.0);
    heater.setThermalEfficiency(0.85);
    heater.setFuelLHV(48.0e6);
    heater.setFuelCO2Factor(2.75);
    heater.setNoxFactor(0.08);
    heater.setStackTemperature(273.15 + 150.0);

    ProcessSystem process = new ProcessSystem();
    process.add(feedStream);
    process.add(heater);
    process.run();

    double absorbedDuty = heater.getAbsorbedDuty("kW");
    double firedDuty = heater.getFiredDuty("kW");
    double stackLoss = heater.getStackLoss("kW");
    double fuel = heater.getFuelConsumption("kg/hr");
    double co2 = heater.getCO2Emissions("kg/hr");
    double co2Annual = heater.getCO2Emissions("tonnes/hr") * 8760;
    double nox = heater.getNOxEmissions("kg/hr");
    String json = heater.toJson();
    assertNotNull(json);
  }

  /**
   * ProcessValidator usage from docs.
   */
  @Test
  public void testProcessValidatorDoc() {
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(1000.0, "kg/hr");
    Separator sep = new Separator("Sep", feed);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.run();

    ProcessValidator validator = new ProcessValidator(process);
    validator.setMassBalanceTolerance(0.001);
    validator.setTemperatureLimits(150.0, 1000.0);
    validator.setPressureLimits(1.0, 500.0);
    validator.validate();

    boolean passed = validator.isValid();
    int errors = validator.getErrorCount();
    int warnings = validator.getWarningCount();

    List<ProcessValidator.ValidationIssue> issues = validator.getIssues();
    for (ProcessValidator.ValidationIssue issue : issues) {
      // doc references these exact fields
      ProcessValidator.Severity sev = issue.severity;
      String loc = issue.location;
      String msg = issue.message;
      double val = issue.value;
    }

    List<ProcessValidator.ValidationIssue> errorsOnly = validator.getErrors();
    String json = validator.toJson();
    assertNotNull(json);
  }

  /**
   * CoolingWaterSystem usage from docs.
   */
  @Test
  public void testCoolingWaterSystemDoc() {
    CoolingWaterSystem cws = new CoolingWaterSystem();
    cws.addCoolingRequirement("After-Cooler", 5000.0, 40.0, 10.0);
    cws.addCoolingRequirement("Condenser", 3000.0, 55.0, 15.0);
    cws.setCoolingWaterSupplyTemperature(25.0);
    cws.setCoolingWaterReturnTemperature(35.0);
    cws.setSystemPressureDrop(3.0);
    cws.setPumpEfficiency(0.75);
    cws.setElectricityCost(0.10);
    cws.setAnnualOperatingHours(8000.0);
    cws.calculate();

    double cwFlow = cws.getTotalCWFlowRate();
    double pumpPower = cws.getPumpPower();
    double fanPower = cws.getTowerFanPower();
    double totalPower = cws.getTotalElectricalPower();
    double annualCost = cws.getAnnualOperatingCost();
    String json = cws.toJson();

    assertNotNull(json);
    assertTrue(cwFlow > 0);
    assertTrue(pumpPower > 0);
  }

  // ===========================================================================
  // Thermal-Hydraulic Design Documentation Examples
  // (from docs/process/mechanical_design/thermal_hydraulic_design.md)
  // ===========================================================================

  /**
   * Standalone ThermalDesignCalculator example from Quick Start section.
   */
  @Test
  public void testThermalDesignCalculatorStandaloneDoc() {
    ThermalDesignCalculator calc = new ThermalDesignCalculator();

    // Geometry: 3/4" tubes, 500mm shell
    calc.setTubeODm(0.01905);
    calc.setTubeIDm(0.01483);
    calc.setTubeLengthm(6.096);
    calc.setTubeCount(100);
    calc.setTubePasses(2);
    calc.setTubePitchm(0.02381);
    calc.setTriangularPitch(true);
    calc.setShellIDm(0.5);
    calc.setBaffleSpacingm(0.2);
    calc.setBaffleCount(10);
    calc.setBaffleCut(0.25);

    // Tube side: cooling water
    calc.setTubeSideFluid(998.0, 0.001, 4180.0, 0.60, 5.0, true);

    // Shell side: process gas
    calc.setShellSideFluid(50.0, 1.5e-5, 2200.0, 0.03, 3.0);

    // Fouling resistances (m2*K/W)
    calc.setFoulingTube(0.00018);
    calc.setFoulingShell(0.00035);

    calc.calculate();

    assertTrue(calc.getTubeSideHTC() > 0, "Tube-side HTC should be positive");
    assertTrue(calc.getShellSideHTC() > 0, "Shell-side HTC should be positive");
    assertTrue(calc.getOverallU() > 0, "Overall U should be positive");
    assertTrue(calc.getTubeSidePressureDropBar() > 0, "Tube-side dP should be positive");
    assertTrue(calc.getShellSidePressureDropBar() > 0, "Shell-side dP should be positive");
  }

  /**
   * Bell-Delaware method direct usage from documentation.
   */
  @Test
  public void testBellDelawareDirectUsageDoc() {
    double de = BellDelawareMethod.calcShellEquivDiameter(0.01905, 0.02381, true);
    assertTrue(de > 0, "Shell equivalent diameter should be positive");

    double aCross = BellDelawareMethod.calcCrossflowArea(0.5, 0.2, 0.01905, 0.02381);
    assertTrue(aCross > 0, "Crossflow area should be positive");

    double hKern = BellDelawareMethod.calcKernShellSideHTC(50.0, de, 1.5e-5, 2200.0, 0.03, 1.5e-5);
    assertTrue(hKern > 0, "Kern shell-side HTC should be positive");

    double Jc = BellDelawareMethod.calcJc(0.25);
    assertTrue(Jc > 0 && Jc < 2.0, "Jc should be in reasonable range");

    double Jl = BellDelawareMethod.calcJl(0.0004, 0.003, aCross, 100, 0.01905, 0.2);
    assertTrue(Jl > 0 && Jl <= 1.0, "Jl should be between 0 and 1");

    double Jb = BellDelawareMethod.calcJb(0.005, aCross, true, 2, 15);
    assertTrue(Jb > 0 && Jb <= 1.0, "Jb should be between 0 and 1");

    double Js = BellDelawareMethod.calcJs(0.2, 0.25, 0.25, 10);
    assertTrue(Js > 0, "Js should be positive");

    double Jr = BellDelawareMethod.calcJr(20000.0, 15);
    assertTrue(Jr > 0, "Jr should be positive");
  }

  /**
   * LMTD correction factor usage from documentation.
   */
  @Test
  public void testLMTDCorrectionFactorDoc() {
    double Ft = LMTDcorrectionFactor.calcFt1ShellPass(150.0, 90.0, 30.0, 80.0);
    assertTrue(Ft > 0.0 && Ft <= 1.0, "Ft for 1 shell pass should be between 0 and 1");

    double R = LMTDcorrectionFactor.calcR(150.0, 90.0, 30.0, 80.0);
    assertTrue(R > 0, "R should be positive");

    double P = LMTDcorrectionFactor.calcP(150.0, 90.0, 30.0, 80.0);
    assertTrue(P > 0 && P < 1.0, "P should be between 0 and 1");

    double Ft2 = LMTDcorrectionFactor.calcFt(150.0, 90.0, 30.0, 80.0, 2);
    assertTrue(Ft2 >= Ft, "2 shell passes should give Ft >= 1 shell pass");

    int passes = LMTDcorrectionFactor.requiredShellPasses(200.0, 50.0, 30.0, 170.0);
    assertTrue(passes >= 1, "Should need at least 1 shell pass");
  }

  /**
   * Vibration screening complete example from documentation.
   */
  @Test
  public void testVibrationScreeningDoc() {
    VibrationAnalysis.VibrationResult result = VibrationAnalysis.performScreening(0.01905, // tube
        // OD (m)
        0.01483, // tube ID (m)
        0.4, // unsupported span (m)
        0.02381, // tube pitch (m)
        200e9, // Young's modulus (Pa) - carbon steel
        7800.0, // tube material density (kg/m3)
        2.0, // shell-side crossflow velocity (m/s)
        50.0, // shell fluid density (kg/m3)
        800.0, // tube fluid density (kg/m3)
        0.5, // shell ID (m)
        340.0, // sonic velocity in shell fluid (m/s)
        0.03, // damping ratio
        true); // triangular pitch

    assertNotNull(result, "Vibration result should not be null");
    assertNotNull(result.getSummary(), "Summary should not be null");
    assertTrue(result.naturalFrequencyHz > 0, "Natural frequency should be positive");
    assertTrue(result.vortexSheddingFrequencyHz > 0, "Vortex shedding freq should be positive");
  }

  /**
   * Individual vibration calculations from documentation.
   */
  @Test
  public void testVibrationIndividualCalcsDoc() {
    double fn = VibrationAnalysis.calcNaturalFrequency(0.01905, 0.01483, 0.4, 200e9, 7800.0, 800.0, 50.0, "pinned");
    assertTrue(fn > 0, "Natural frequency should be positive");

    double fvs = VibrationAnalysis.calcVortexSheddingFrequency(2.0, 0.01905, 0.02381);
    assertTrue(fvs > 0, "Vortex shedding frequency should be positive");

    double vCrit = VibrationAnalysis.calcCriticalVelocityConnors(fn, 0.01905, 0.03, 1.5, 50.0, true);
    assertTrue(vCrit > 0, "Critical velocity should be positive");

    double fac = VibrationAnalysis.calcAcousticFrequency(0.5, 340.0, 1);
    assertTrue(fac > 0, "Acoustic frequency should be positive");
  }

  /**
   * Zone-by-zone analysis from documentation.
   */
  @Test
  public void testZoneByZoneAnalysisDoc() {
    ThermalDesignCalculator calc = new ThermalDesignCalculator();
    // Configure geometry
    calc.setTubeODm(0.01905);
    calc.setTubeIDm(0.01483);
    calc.setTubeLengthm(6.096);
    calc.setTubeCount(100);
    calc.setTubePasses(2);
    calc.setTubePitchm(0.02381);
    calc.setTriangularPitch(true);
    calc.setShellIDm(0.5);
    calc.setBaffleSpacingm(0.2);
    calc.setBaffleCount(10);
    calc.setBaffleCut(0.25);

    ThermalDesignCalculator.ZoneDefinition zone1 = new ThermalDesignCalculator.ZoneDefinition();
    zone1.zoneName = "desuperheating";
    zone1.dutyFraction = 0.15;
    zone1.totalDuty = 150000.0;
    zone1.lmtd = 40.0;
    zone1.tubeDensity = 5.0;
    zone1.tubeViscosity = 1.2e-5;
    zone1.tubeCp = 2100.0;
    zone1.tubeConductivity = 0.025;
    zone1.shellDensity = 998.0;
    zone1.shellViscosity = 0.001;
    zone1.shellCp = 4180.0;
    zone1.shellConductivity = 0.60;

    ThermalDesignCalculator.ZoneDefinition[] zones = new ThermalDesignCalculator.ZoneDefinition[] {zone1};

    ThermalDesignCalculator.ZoneResult[] results = calc.calculateZones(zones);
    assertNotNull(results, "Zone results should not be null");
    assertEquals(1, results.length, "Should have 1 zone result");
    ThermalDesignCalculator.ZoneResult zr = results[0];
    assertEquals("desuperheating", zr.zoneName);
    assertTrue(zr.overallU > 0, "Zone overall U should be positive");
    assertTrue(zr.requiredArea > 0, "Zone required area should be positive");
  }

  /**
   * Bell-Delaware shell-side method selection from documentation.
   */
  @Test
  public void testShellSideMethodSelectionDoc() {
    ThermalDesignCalculator calc = new ThermalDesignCalculator();

    calc.setTubeODm(0.01905);
    calc.setTubeIDm(0.01483);
    calc.setTubeLengthm(6.096);
    calc.setTubeCount(100);
    calc.setTubePasses(2);
    calc.setTubePitchm(0.02381);
    calc.setTriangularPitch(true);
    calc.setShellIDm(0.5);
    calc.setBaffleSpacingm(0.2);
    calc.setBaffleCount(10);
    calc.setBaffleCut(0.25);
    calc.setTubeSideFluid(998.0, 0.001, 4180.0, 0.60, 5.0, true);
    calc.setShellSideFluid(50.0, 1.5e-5, 2200.0, 0.03, 3.0);

    // Test Kern method (default)
    calc.setShellSideMethod(ThermalDesignCalculator.ShellSideMethod.KERN);
    calc.calculate();
    double uKern = calc.getOverallU();
    assertTrue(uKern > 0, "Kern overall U should be positive");

    // Test Bell-Delaware method
    calc.setShellSideMethod(ThermalDesignCalculator.ShellSideMethod.BELL_DELAWARE);
    calc.calculate();
    double uBD = calc.getOverallU();
    assertTrue(uBD > 0, "Bell-Delaware overall U should be positive");
  }

  /**
   * TwoFluidPipe steady-state and dynamic boundary examples from docs/process/TWOFLUIDPIPE_MODEL.md.
   */
  @Test
  public void testTwoFluidPipeSteadyAndDynamicBoundaryDocExamples() {
    SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(293.15, 70.0);
    fluid.addComponent("methane", 0.89);
    fluid.addComponent("ethane", 0.06);
    fluid.addComponent("propane", 0.04);
    fluid.addComponent("CO2", 0.01);
    fluid.setMixingRule("classic");

    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(4.0, "kg/sec");
    inlet.setTemperature(20.0, "C");
    inlet.setPressure(70.0, "bara");
    inlet.run();

    neqsim.process.equipment.pipeline.TwoFluidPipe pipe = new neqsim.process.equipment.pipeline.TwoFluidPipe(
        "export line", inlet);
    pipe.setLength(300.0);
    pipe.setDiameter(0.20);
    pipe.setRoughness(1.0e-5);
    pipe.setNumberOfSections(4);
    pipe.setComponentTransportEnabled(true);
    pipe.setComponentConservationTolerance(1.0e-8);
    pipe.setStoreComponentConservationHistory(true);
    pipe.run();
    assertTrue(pipe.getPressureProfile().length > 0);

    pipe.runTransient(0.1, UUID.randomUUID());
    TwoFluidComponentConservationReport components = pipe.getLastComponentConservationReport();
    double[] co2Gas = pipe.getComponentMassFractionProfile(TwoFluidComponentConservationReport.Phase.GAS, "CO2");
    double outletCo2 = pipe.getOutletComponentMassFraction(TwoFluidComponentConservationReport.Phase.GAS, "CO2");
    String json = components.toJson();
    assertNotNull(components);
    assertEquals(4, co2Gas.length);
    assertTrue(Double.isFinite(outletCo2));
    assertNotNull(json);

    pipe.setOutletPressure(55.0, "bara");
    pipe.run();
    double outletPressure = pipe.getPressureProfile()[pipe.getPressureProfile().length - 1] / 1.0e5;
    assertEquals(55.0, outletPressure, 0.05);

    pipe.setInletBoundaryCondition(neqsim.process.equipment.pipeline.TwoFluidPipe.BoundaryCondition.CONSTANT_FLOW);
    pipe.setInletMassFlow(4.0, "kg/sec");
    pipe.setOutletBoundaryCondition(neqsim.process.equipment.pipeline.TwoFluidPipe.BoundaryCondition.CONSTANT_PRESSURE);
    pipe.setOutletPressure(55.0, "bara");
    pipe.run();

    pipe.openOutlet(52.0, "bara");
    pipe.runTransient(2.0, java.util.UUID.randomUUID());
    assertEquals(52.0, pipe.getPressureProfile()[pipe.getPressureProfile().length - 1] / 1.0e5, 0.05);
  }

  /**
   * Bounded species-advection and physical-dispersion API from docs/fluidmechanics/single_phase_pipe_flow.md.
   */
  @Test
  public void testSinglePhaseSpeciesAdvectionDocExampleCompiles() {
    PipeFlowSystem pipe = new PipeFlowSystem();
    pipe.setSpeciesAdvectionScheme(SpeciesAdvectionScheme.TVD_VAN_LEER_SSP_RK2);
    ConstantAxialDispersion physicalDispersion = new ConstantAxialDispersion(250.0);
    pipe.setAxialDispersionModel(physicalDispersion);

    SpeciesTransportDiagnostics diagnostics = SpeciesTransportDiagnostics.notRun();

    assertEquals(SpeciesAdvectionScheme.TVD_VAN_LEER_SSP_RK2, pipe.getSpeciesAdvectionScheme());
    assertEquals("constant", pipe.getAxialDispersionModel().getName());
    assertEquals(250.0, physicalDispersion.getConstantCoefficientM2PerSecond(), 0.0);
    assertEquals(SpeciesAdvectionScheme.FIRST_ORDER_IMPLICIT, diagnostics.getScheme());
    assertEquals(0, diagnostics.getCellCourantNumbers().length);
    assertFalse(diagnostics.isPhysicalDispersionIncluded());
    assertEquals(AxialDispersionBoundaryCondition.DIRICHLET_INLET, diagnostics.getInletDispersionBoundaryCondition());
    assertEquals(AxialDispersionBoundaryCondition.ZERO_GRADIENT_OUTLET,
        diagnostics.getOutletDispersionBoundaryCondition());
  }

  /**
   * Full mechanical design integration from documentation.
   */
  @Test
  public void testFullMechanicalDesignIntegrationDoc() {
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(273.15 + 60.0, 20.0);
    fluid.addComponent("methane", 120.0);
    fluid.addComponent("ethane", 120.0);
    fluid.addComponent("n-heptane", 3.0);
    fluid.createDatabase(true);
    fluid.setMixingRule(2);

    Stream hot = new Stream("hot", fluid);
    hot.setTemperature(100.0, "C");
    hot.setFlowRate(1000.0, "kg/hr");

    Stream cold = new Stream("cold", (neqsim.thermo.system.SystemInterface) fluid.clone());
    cold.setTemperature(20.0, "C");
    cold.setFlowRate(310.0, "kg/hr");

    neqsim.process.equipment.heatexchanger.HeatExchanger hx = new neqsim.process.equipment.heatexchanger.HeatExchanger(
        "E-100", hot, cold);
    hx.setUAvalue(1000.0);

    ProcessSystem ps = new ProcessSystem();
    ps.add(hot);
    ps.add(cold);
    ps.add(hx);
    ps.run();

    hx.initMechanicalDesign();
    neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerMechanicalDesign design = hx.getMechanicalDesign();
    design.calcDesign();

    assertNotNull(design.getSelectedType(), "Selected type should not be null");
    assertNotNull(design.getSelectedSizingResult(), "Sizing result should not be null");
    assertTrue(design.getSelectedSizingResult().getRequiredArea() > 0, "Required area should be positive");
    assertTrue(design.getWeightTotal() > 0, "Weight should be positive");
  }

  /**
   * Rating mode in process simulation from documentation.
   */
  @Test
  public void testRatingModeDocExample() {
    neqsim.thermo.system.SystemSrkEos hotFluid = new neqsim.thermo.system.SystemSrkEos(273.15 + 100.0, 20.0);
    hotFluid.addComponent("methane", 0.85);
    hotFluid.addComponent("ethane", 0.10);
    hotFluid.addComponent("propane", 0.05);
    hotFluid.setMixingRule("classic");

    Stream hotStream = new Stream("hot", hotFluid);
    hotStream.setTemperature(100.0, "C");
    hotStream.setFlowRate(1000.0, "kg/hr");

    Stream coldStream = new Stream("cold", (neqsim.thermo.system.SystemInterface) hotFluid.clone());
    coldStream.setTemperature(20.0, "C");
    coldStream.setFlowRate(500.0, "kg/hr");

    neqsim.process.equipment.heatexchanger.HeatExchanger hx = new neqsim.process.equipment.heatexchanger.HeatExchanger(
        "E-100", hotStream, coldStream);

    ThermalDesignCalculator ratingCalc = new ThermalDesignCalculator();
    ratingCalc.setTubeODm(0.01905);
    ratingCalc.setTubeIDm(0.01483);
    ratingCalc.setTubeLengthm(6.096);
    ratingCalc.setTubeCount(100);
    ratingCalc.setTubePasses(2);
    ratingCalc.setTubePitchm(0.02381);
    ratingCalc.setTriangularPitch(true);
    ratingCalc.setShellIDm(0.5);
    ratingCalc.setBaffleSpacingm(0.2);
    ratingCalc.setBaffleCount(10);

    hx.setRatingCalculator(ratingCalc);
    hx.setRatingArea(50.0);

    ProcessSystem ps = new ProcessSystem();
    ps.add(hotStream);
    ps.add(coldStream);
    ps.add(hx);
    ps.run();

    double computedU = hx.getRatingU();
    assertTrue(computedU >= 0, "Computed U from rating mode should be non-negative");
  }

  /**
   * ThermalDesignCalculator.toJson() as referenced in CHANGELOG, PR_DESCRIPTION, and neqsim-api-patterns SKILL.md
   * documentation.
   */
  @Test
  public void testThermalDesignCalculatorToJsonDoc() {
    ThermalDesignCalculator calc = new ThermalDesignCalculator();
    calc.setTubeODm(0.01905);
    calc.setTubeIDm(0.01483);
    calc.setTubeLengthm(6.096);
    calc.setTubeCount(100);
    calc.setTubePasses(2);
    calc.setTubePitchm(0.02381);
    calc.setTriangularPitch(true);
    calc.setShellIDm(0.489);
    calc.setBaffleSpacingm(0.15);
    calc.setBaffleCount(30);
    calc.setBaffleCut(0.25);
    calc.setTubeSideFluid(995.0, 0.0008, 4180.0, 0.62, 5.0, true);
    calc.setShellSideFluid(820.0, 0.003, 2200.0, 0.13, 8.0);
    calc.setShellSideMethod(ThermalDesignCalculator.ShellSideMethod.BELL_DELAWARE);
    calc.calculate();

    String json = calc.toJson();
    assertNotNull(json, "toJson() should not return null");
    assertFalse(json.isEmpty(), "toJson() should not return empty string");
    assertTrue(json.contains("overallU_Wpm2K"), "JSON should contain overallU_Wpm2K");
    assertTrue(json.contains("bellDelawareCorrections"), "JSON should contain Bell-Delaware corrections");

    Map<String, Object> map = calc.toMap();
    assertNotNull(map, "toMap() should not return null");
    assertTrue(map.containsKey("tubeSide"), "Map should contain tubeSide");
    assertTrue(map.containsKey("shellSide"), "Map should contain shellSide");
    assertTrue(map.containsKey("overallHeatTransfer"), "Map should contain overallHeatTransfer");
  }

  /**
   * InterfacialFriction Hart correlation as corrected in two_fluid_model.md — instance method with 8 parameters
   * returning InterfacialFrictionResult.
   */
  @Test
  public void testInterfacialFrictionHartCorrelationDoc() {
    InterfacialFriction ifCalc = new InterfacialFriction();
    InterfacialFrictionResult result = ifCalc.calcHartCorrelation(10.0, // gasVelocity m/s
        0.5, // liquidVelocity m/s
        50.0, // gasDensity kg/m3
        800.0, // liquidDensity kg/m3
        1.5e-5, // gasViscosity Pa.s
        0.001, // liquidViscosity Pa.s
        0.3, // liquidHoldup
        0.3); // diameter m
    assertNotNull(result, "Hart correlation result should not be null");
    assertTrue(result.frictionFactor >= 0, "Friction factor should be non-negative");
  }

  /**
   * InterfacialFriction Andreussi-Persen correlation as corrected in two_fluid_model.md — instance method with 8
   * parameters returning InterfacialFrictionResult.
   */
  @Test
  public void testInterfacialFrictionAndreussiPersenDoc() {
    InterfacialFriction ifCalc = new InterfacialFriction();
    InterfacialFrictionResult result = ifCalc.calcAndreussiPersenCorrelation(10.0, // gasVelocity
        // m/s
        0.5, // liquidVelocity m/s
        50.0, // gasDensity kg/m3
        800.0, // liquidDensity kg/m3
        1.5e-5, // gasViscosity Pa.s
        0.3, // liquidHoldup
        0.3, // diameter m
        0.0); // inclination radians (horizontal)
    assertNotNull(result, "Andreussi-Persen result should not be null");
    assertTrue(result.frictionFactor >= 0, "Friction factor should be non-negative");
  }

  /**
   * Gas scrubber mechanical design + TR3500 conformity check example from docs/process/equipment/separators.md.
   * Verifies the full API path used by the Kollsnes scrubber performance task (GasScrubber → initMechanicalDesign →
   * GasScrubberMechanicalDesign setters → setConformityRules("TR3500") → checkConformity()).
   */
  @Test
  public void testGasScrubberConformityCheckDoc() {
    // Build a simple natural-gas feed
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(273.15 + 40.0, 80.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("propane", 0.03);
    fluid.addComponent("n-butane", 0.02);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.setTemperature(40.0, "C");
    feed.setPressure(80.0, "bara");

    neqsim.process.equipment.separator.GasScrubber scrubber = new neqsim.process.equipment.separator.GasScrubber(
        "25-VA301", feed);
    scrubber.setInternalDiameter(2.900);
    scrubber.setSeparatorLength(4.230);
    scrubber.setOrientation("vertical");
    scrubber.initMechanicalDesign();

    neqsim.process.mechanicaldesign.separator.GasScrubberMechanicalDesign d = (neqsim.process.mechanicaldesign.separator.GasScrubberMechanicalDesign) scrubber
        .getMechanicalDesign();
    d.setMaxOperationPressure(100.0);
    d.setInletNozzleID((762.0 - 2 * 62.75) / 1000.0);
    d.setInletDevice("schoepentoeter");
    d.setMeshPad(Math.PI / 4.0 * 2.9 * 2.9, 250.0);
    d.setDemistingCyclones(256, 0.110, 3.287, 0.943);
    d.setDrainPipeDiameterM(8 * 25.4 / 1000.0);
    d.setLaHHElevationM(0.930);
    d.setLaHElevationM(0.830);
    d.setConformityRules("TR3500");

    ProcessSystem proc = new ProcessSystem();
    proc.add(feed);
    proc.add(scrubber);
    proc.run();

    neqsim.process.mechanicaldesign.separator.conformity.ConformityReport rep = d.checkConformity();
    assertNotNull(rep, "Conformity report must not be null");
    assertFalse(rep.getResults().isEmpty(), "Report must contain at least one check");
    for (neqsim.process.mechanicaldesign.separator.conformity.ConformityResult r : rep.getResults()) {
      assertNotNull(r.getCheckName());
      assertNotNull(r.getStatus());
    }
  }

  /**
   * Energy-driven pump example from docs/process/energy_streams.md.
   */
  @Test
  public void testEnergyDrivenPumpDocumentationExample() {
    SystemInterface water = new SystemSrkEos(298.15, 2.0);
    water.addComponent("water", 1.0);
    water.setMixingRule("classic");

    Stream feed = new Stream("pump feed", water);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();

    EnergyStream shaft = new EnergyStream("pump shaft", EnergyType.SHAFT_WORK);
    shaft.setPower(100.0, "kW");

    Pump pump = new Pump("energy-driven pump", feed);
    pump.setIsentropicEfficiency(0.75);
    pump.setEnergyStream(shaft);
    pump.run();

    double outletPressure = pump.getOutletStream().getPressure("bara");
    EnergyPortMode mode = pump.getEnergyPort("shaftPower").getMode();

    assertTrue(outletPressure > feed.getPressure("bara"));
    assertEquals(EnergyPortMode.SPECIFICATION, mode);
  }

  /**
   * Energy bus and mechanical shaft examples from docs/process/energy_streams.md.
   */
  @Test
  public void testEnergyBusDocumentationExamples() {
    EnergyBus grid = new EnergyBus("main electrical bus", EnergyType.ELECTRICAL);
    grid.setContribution("solar", 2.0, "MW");
    grid.setContribution("electrolyzer", -1.5, "MW");
    double reserve = grid.getNetPower("kW");

    MechanicalShaft shaftTrain = new MechanicalShaft("expander-compressor shaft");
    shaftTrain.setMechanicalEfficiency(0.98);
    shaftTrain.setGeneratedPower("expander", 10.0e6);
    shaftTrain.setConsumedPower("compressor", 8.0e6);
    double sparePower = shaftTrain.getNetPower("MW");

    assertEquals(500.0, reserve, 1.0e-12);
    assertEquals(1.8, sparePower, 1.0e-12);
  }

  /**
   * Deterministic allocation example from docs/process/energy_streams.md.
   */
  @Test
  public void testEnergyNetworkAllocationDocumentationExample() {
    EnergyBus allocatedGrid = new EnergyBus("allocated grid", EnergyType.ELECTRICAL);

    EnergyPort generator = new EnergyPort("power", EnergyType.ELECTRICAL, EnergyPortDirection.OUTPUT,
        EnergyPortMode.CALCULATED);
    generator.setOwnerName("generator");
    generator.connect(allocatedGrid);
    generator.setDuty(100.0, "kW");

    EnergyPort essentialLoad = new EnergyPort("power", EnergyType.ELECTRICAL, EnergyPortDirection.INPUT,
        EnergyPortMode.SPECIFICATION);
    essentialLoad.setOwnerName("essential load");
    essentialLoad.setPriority(10);
    essentialLoad.setRequestedPower(80.0, "kW");
    essentialLoad.connect(allocatedGrid);

    EnergyPort flexibleLoad = new EnergyPort("power", EnergyType.ELECTRICAL, EnergyPortDirection.INPUT,
        EnergyPortMode.SPECIFICATION);
    flexibleLoad.setOwnerName("flexible load");
    flexibleLoad.setPriority(20);
    flexibleLoad.setRequestedPower(80.0, "kW");
    flexibleLoad.connect(allocatedGrid);

    EnergyNetworkReport allocation = allocatedGrid.solveBalance();
    double essentialAllocation = essentialLoad.getPowerMagnitude("kW");
    double flexibleAllocation = flexibleLoad.getPowerMagnitude("kW");
    double unmetDemand = allocation.getUnmetDemand();

    EnergyNetworkSolver network = new EnergyNetworkSolver("electrical allocation", allocatedGrid);
    ProcessSystem process = new ProcessSystem();
    process.add(network);

    assertEquals(1, network.getEnergyBuses().size());
    assertEquals(80.0, essentialAllocation, 1.0e-12);
    assertEquals(20.0, flexibleAllocation, 1.0e-12);
    assertEquals(60.0, unmetDemand / 1000.0, 1.0e-12);
  }

  /**
   * Complete Java quick start and operation table from docs/thermo/thermodynamic_operations.md.
   */
  @Test
  public void testThermodynamicOperationsOverviewQuickStart() {
    SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    fluid.initProperties();

    assertTrue(fluid.hasPhaseType("gas"));
    double vaporFraction = fluid.getPhaseFraction("gas", "mole");
    double inletDensity = fluid.getDensity("kg/m3");
    double inletEnthalpy = fluid.getEnthalpy();
    double inletEntropy = fluid.getEntropy();
    double inletVolume = fluid.getVolume("m3");
    double inletInternalEnergy = fluid.getInternalEnergy();
    double inletSpecificInternalEnergy = fluid.getInternalEnergy("J/kg");
    SystemInterface initialState = fluid.clone();

    double gasDensity = fluid.getPhase("gas").getDensity("kg/m3");
    assertTrue(gasDensity > 35.0);
    assertTrue(gasDensity < 50.0);

    fluid.setPressure(30.0, "bara");
    operations.PHflash(inletEnthalpy);
    fluid.initProperties();

    SystemInterface psFluid = initialState.clone();
    psFluid.setPressure(70.0, "bara");
    ThermodynamicOperations psOperations = new ThermodynamicOperations(psFluid);
    psOperations.PSflash(inletEntropy);
    psFluid.initProperties();

    SystemInterface tvFluid = initialState.clone();
    tvFluid.setPressure(25.0, "bara");
    ThermodynamicOperations tvOperations = new ThermodynamicOperations(tvFluid);
    tvOperations.TVflash(inletVolume, "m3");
    tvFluid.initProperties();

    SystemInterface vuFluid = initialState.clone();
    vuFluid.setTemperature(310.0, "K");
    vuFluid.setPressure(35.0, "bara");
    ThermodynamicOperations vuOperations = new ThermodynamicOperations(vuFluid);
    vuOperations.VUflash(inletVolume, inletSpecificInternalEnergy, "m3", "J/kg");
    vuFluid.initProperties();

    assertTrue(vaporFraction > 0.999);
    assertTrue(inletDensity > 35.0);
    assertTrue(inletDensity < 50.0);
    assertTrue(Double.isFinite(fluid.getTemperature("C")));
    assertEquals(inletEnthalpy, fluid.getEnthalpy(), 1.0e-3);
    assertEquals(inletEntropy, psFluid.getEntropy(), 1.0e-6);
    assertEquals(inletVolume, tvFluid.getVolume("m3"), 1.0e-9);
    assertTrue(tvFluid.getPressure("bara") > 0.0);
    assertEquals(inletVolume, vuFluid.getVolume("m3"), 1.0e-9);
    assertEquals(inletInternalEnergy, vuFluid.getInternalEnergy(), 1.0e-2);
    assertTrue(Double.isFinite(vuFluid.getTemperature("K")));
    assertTrue(vuFluid.getPressure("bara") > 0.0);
  }

  /**
   * Builds a wet-gas stream (methane-rich gas with a small heptane liquid load) for the differential-pressure
   * flow-meter documentation examples in docs/process/equipment/measurement_devices.md.
   *
   * @return a run Stream with both a gas and a liquid phase
   */
  private StreamInterface buildDocExampleWetGasStream() {
    SystemInterface fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("n-heptane", 0.05);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("wet gas feed", fluid);
    stream.setFlowRate(50000.0, "kg/hr");
    stream.run();
    // Guarantees the two-phase condition the wet-gas doc examples rely on, instead of assuming it silently.
    assertTrue(stream.getThermoSystem().hasPhaseType("gas"));
    assertTrue(stream.getThermoSystem().hasPhaseType("oil"));
    return stream;
  }

  /**
   * VenturiFlowMeter example from docs/process/equipment/measurement_devices.md, with the default
   * {@code WetGasCorrelation.NONE} (the wet-gas-capable stream's liquid load is simply ignored in this mode).
   */
  @Test
  public void testVenturiFlowMeterDoc() {
    StreamInterface stream = buildDocExampleWetGasStream();

    neqsim.process.measurementdevice.VenturiFlowMeter meter = new neqsim.process.measurementdevice.VenturiFlowMeter(
        "FT-001", stream);
    meter.setGeometry(205.1, 138.1, "mm");
    meter.setDischargeCoefficient(0.985);
    meter.setDifferentialPressure(300.0, "mbar");

    double massFlow = meter.getMassFlowRate("kg/hr");
    double actualFlow = meter.getVolumeFlowRate("m3/hr");
    double standardFlow = meter.getStandardVolumeFlowRate("Sm3/hr");
    boolean withinIso = meter.isWithinIso5167ValidityRange();

    assertTrue(massFlow > 0.0);
    assertTrue(actualFlow > 0.0);
    assertTrue(standardFlow > 0.0);
    assertTrue(withinIso);
  }

  /**
   * VenturiFlowMeter ISO/TR 11583 wet-gas example from docs/process/equipment/measurement_devices.md.
   */
  @Test
  public void testVenturiFlowMeterWetGasIsoTr11583Doc() {
    StreamInterface stream = buildDocExampleWetGasStream();

    neqsim.process.measurementdevice.VenturiFlowMeter meter = new neqsim.process.measurementdevice.VenturiFlowMeter(
        "FT-001", stream);
    meter.setGeometry(205.1, 138.1, "mm");
    meter.setDischargeCoefficient(0.985);
    meter.setDifferentialPressure(300.0, "mbar");
    meter.setWetGasCorrelation(neqsim.process.measurementdevice.VenturiFlowMeter.WetGasCorrelation.ISO_TR_11583);
    meter.setSurfaceTensionFactor(neqsim.process.measurementdevice.VenturiFlowMeter.H_HYDROCARBON);
    meter.setLiquidFromStream(true);

    double gasFlow = meter.getMassFlowRate("kg/sec");
    double x = meter.getLockhartMartinelliParameter();
    double phi = meter.getOverReadingFactor();
    double uncertainty = meter.getRelativeUncertaintyOfCOverPhi();
    List<String> issues = meter.getValidityViolations();

    assertTrue(gasFlow > 0.0);
    assertTrue(x > 0.0);
    assertTrue(phi >= 1.0);
    assertTrue(Double.isFinite(uncertainty));
    assertNotNull(issues);
  }

  /**
   * VenturiFlowMeter de Leeuw (1997) wet-gas example from docs/process/equipment/measurement_devices.md.
   */
  @Test
  public void testVenturiFlowMeterWetGasDeLeeuwDoc() {
    StreamInterface stream = buildDocExampleWetGasStream();

    neqsim.process.measurementdevice.VenturiFlowMeter meter = new neqsim.process.measurementdevice.VenturiFlowMeter(
        "FT-001", stream);
    meter.setGeometry(205.1, 138.1, "mm");
    meter.setDischargeCoefficient(0.985);
    meter.setDifferentialPressure(300.0, "mbar");
    meter.setWetGasCorrelation(neqsim.process.measurementdevice.VenturiFlowMeter.WetGasCorrelation.DE_LEEUW);
    meter.setLiquidFromStream(true);

    double gasFlow = meter.getMassFlowRate("kg/sec");
    double phi = meter.getOverReadingFactor();
    boolean inRange = meter.isWithinDeLeeuwValidityRange();

    assertTrue(gasFlow > 0.0);
    assertTrue(phi >= 1.0);
    assertEquals(meter.getValidityViolations().isEmpty(), inRange);
  }

  /**
   * OrificeFlowMeter example from docs/process/equipment/measurement_devices.md, with the default
   * {@code WetGasCorrelation.NONE} (the wet-gas-capable stream's liquid load is simply ignored in this mode).
   */
  @Test
  public void testOrificeFlowMeterDoc() {
    StreamInterface stream = buildDocExampleWetGasStream();

    neqsim.process.measurementdevice.OrificeFlowMeter meter = new neqsim.process.measurementdevice.OrificeFlowMeter(
        "FT-200", stream);
    meter.setGeometry(200.0, 100.0, "mm");
    meter.setTappingArrangement(neqsim.process.measurementdevice.OrificeFlowMeter.TappingArrangement.FLANGE);
    meter.setDifferentialPressure(300.0, "mbar");

    double massFlow = meter.getMassFlowRate("kg/hr");
    List<String> issues = meter.getValidityViolations();

    assertTrue(massFlow > 0.0);
    assertNotNull(issues);
  }

  /**
   * OrificeFlowMeter ISO/TR 11583 Clause 7 wet-gas example from docs/process/equipment/measurement_devices.md.
   */
  @Test
  public void testOrificeFlowMeterWetGasIsoTr11583Doc() {
    StreamInterface stream = buildDocExampleWetGasStream();

    neqsim.process.measurementdevice.OrificeFlowMeter meter = new neqsim.process.measurementdevice.OrificeFlowMeter(
        "FT-200", stream);
    meter.setGeometry(200.0, 100.0, "mm");
    meter.setDifferentialPressure(300.0, "mbar");
    meter.setWetGasCorrelation(neqsim.process.measurementdevice.OrificeFlowMeter.WetGasCorrelation.ISO_TR_11583);
    meter.setLiquidFromStream(true);

    double gasFlow = meter.getMassFlowRate("kg/sec");
    double x = meter.getLockhartMartinelliParameter();
    double froude = meter.getGasDensiometricFroudeNumber();
    double phi = meter.getOverReadingFactor();
    List<String> issues = meter.getValidityViolations();

    assertTrue(gasFlow > 0.0);
    assertTrue(x > 0.0);
    assertTrue(Double.isFinite(froude));
    assertTrue(phi >= 1.0);
    assertNotNull(issues);
  }

  /**
   * NozzleFlowMeter example from docs/process/equipment/measurement_devices.md.
   */
  @Test
  public void testNozzleFlowMeterDoc() {
    StreamInterface stream = buildDocExampleWetGasStream();

    neqsim.process.measurementdevice.NozzleFlowMeter meter = new neqsim.process.measurementdevice.NozzleFlowMeter(
        "FT-300", stream);
    meter.setNozzleType(neqsim.process.measurementdevice.NozzleFlowMeter.NozzleType.ISA_1932);
    meter.setGeometry(200.0, 100.0, "mm");
    meter.setDifferentialPressure(300.0, "mbar");

    double massFlow = meter.getMassFlowRate("kg/hr");

    assertTrue(massFlow > 0.0);
  }

  /**
   * ConeFlowMeter example from docs/process/equipment/measurement_devices.md.
   */
  @Test
  public void testConeFlowMeterDoc() {
    StreamInterface stream = buildDocExampleWetGasStream();

    neqsim.process.measurementdevice.ConeFlowMeter meter = new neqsim.process.measurementdevice.ConeFlowMeter("FT-400",
        stream);
    meter.setGeometry(200.0, 160.0, "mm");
    meter.setDifferentialPressure(300.0, "mbar");

    double massFlow = meter.getMassFlowRate("kg/hr");
    double coneDiameter = meter.getConeDiameter("mm");

    assertTrue(massFlow > 0.0);
    assertEquals(160.0, coneDiameter, 1.0e-9);
  }

  /**
   * WedgeFlowMeter example from docs/process/equipment/measurement_devices.md.
   */
  @Test
  public void testWedgeFlowMeterDoc() {
    StreamInterface stream = buildDocExampleWetGasStream();

    neqsim.process.measurementdevice.WedgeFlowMeter meter = new neqsim.process.measurementdevice.WedgeFlowMeter(
        "FT-500", stream);
    meter.setGeometry(200.0, 80.0, "mm");
    meter.setDifferentialPressure(300.0, "mbar");

    double massFlow = meter.getMassFlowRate("kg/hr");
    double wedgeRatio = meter.getWedgeRatio();

    assertTrue(massFlow > 0.0);
    assertEquals(0.4, wedgeRatio, 1.0e-9);
  }

  /**
   * Data reconciliation example from docs/calibration/data_reconciliation_parameter_estimation.md.
   */
  @Test
  public void testDataReconciliationDocumentationExample() {
    DataReconciliationEngine recon = new DataReconciliationEngine();
    recon.addVariable(new ReconciliationVariable("flow_in1", 5000.0, 100.0).setUnit("kg/hr"));
    recon.addVariable(new ReconciliationVariable("flow_in2", 5100.0, 100.0).setUnit("kg/hr"));
    recon.addVariable(new ReconciliationVariable("flow_out", 10200.0, 150.0).setUnit("kg/hr"));
    recon.addConstraint(new double[] {1.0, 1.0, -1.0});

    ReconciliationResult result = recon.reconcile();

    assertTrue(result.isConverged());
    assertTrue(result.getChiSquareStatistic() >= 0.0);
    assertEquals(0.0, result.getConstraintResidualsAfter()[0], 1.0e-8);
    assertEquals("flow_in1", recon.getVariable("flow_in1").getName());
    assertEquals(3, recon.getVariables().size());
    for (ReconciliationVariable variable : recon.getVariables()) {
      assertTrue(Double.isFinite(variable.getReconciledValue()));
    }

    ReconciliationResult grossErrorResult = recon.reconcileWithGrossErrorElimination(1);
    assertTrue(grossErrorResult.isConverged());
  }

  /**
   * Labyrinth seal leakage example from docs/process/equipment/labyrinth_seal_leakage.md.
   */
  @Test
  void testLabyrinthSealLeakageExample() {
    SystemInterface gas = new SystemSrkEos(288.15, 1.01325);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.03);
    gas.setMixingRule("classic");

    LabyrinthSealGeometry geometry = new LabyrinthSealGeometry();
    geometry.setShaftDiameter(108.566, "mm");
    geometry.setToothHeight(2.0, "mm");
    geometry.setToothPitch(2.0, "mm");
    geometry.setTipWidth(0.3, "mm");
    geometry.setRadialClearance(0.2286, "mm");
    geometry.setNumberOfTeeth(5);

    LabyrinthSealFlowCalculator calc = new LabyrinthSealFlowCalculator(gas, geometry);
    calc.setInletPressure(2.765, "barg");
    calc.setInletTemperature(86.12, "C");
    calc.setOutletPressure(1.5417, "barg");
    calc.setMethod(LabyrinthFlowMethod.KEARTON);
    calc.calculate();

    double leakageKgPerHour = calc.getMassFlowRate("kg/hr");
    double standardFlow = calc.getStandardVolumeFlowRate("Sm3/hr");
    boolean choked = calc.isChoked();
    boolean inRange = calc.isWithinValidityRange();
    Map<LabyrinthFlowMethod, Double> allMethodsKgPerSec = calc.calculateAllMethods();

    assertTrue(inRange, calc.getValidityViolations().toString());
    assertTrue(leakageKgPerHour > 50.0 && leakageKgPerHour < 150.0, "leakage " + leakageKgPerHour);
    assertTrue(standardFlow > 0.0);
    assertFalse(choked);
    assertEquals(LabyrinthFlowMethod.values().length, allMethodsKgPerSec.size());
    assertEquals(leakageKgPerHour / 3600.0, allMethodsKgPerSec.get(LabyrinthFlowMethod.KEARTON), 1.0e-12);

    calc.setMethod(LabyrinthFlowMethod.NEUMANN);
    calc.calculate();
    double neumannKgPerHour = calc.getMassFlowRate("kg/hr");
    double[] toothPressuresBarg = calc.getToothPressures("barg");
    double[] toothTemperaturesC = calc.getToothTemperatures("C");
    assertEquals(allMethodsKgPerSec.get(LabyrinthFlowMethod.NEUMANN) * 3600.0, neumannKgPerHour,
        1.0e-9 * neumannKgPerHour);
    assertTrue(neumannKgPerHour < leakageKgPerHour, "Neumann below Kearton for this seal");
    assertEquals(6, toothPressuresBarg.length);
    assertEquals(2.765, toothPressuresBarg[0], 1.0e-9);
    assertEquals(1.5417, toothPressuresBarg[5], 1.0e-5);
    assertEquals(86.12, toothTemperaturesC[0], 1.0e-9);
    calc.setMethod(LabyrinthFlowMethod.KEARTON);
    calc.calculate();

    LabyrinthSealFlowCalculator byDrop = new LabyrinthSealFlowCalculator(gas, geometry);
    byDrop.setInletPressure(2.765, "barg");
    byDrop.setInletTemperature(86.12, "C");
    byDrop.setPressureDrop(1223.3, "mbar");
    byDrop.calculate();
    assertEquals(leakageKgPerHour, byDrop.getMassFlowRate("kg/hr"), 1.0e-9);

    assertTrue(Double.isFinite(calc.getActualVolumeFlowRate("m3/hr")));
    assertTrue(calc.getClearanceVelocity("m/s") > 0.0);
    assertTrue(calc.getCriticalMassFlowRate("kg/hr") > leakageKgPerHour);
    assertFalse(calc.hasLiquidAtInlet());
    assertTrue(calc.toJson().contains("KEARTON"));
    calc.setStandardConditions(0.0, "C", 1.01325, "bara");
    assertTrue(calc.getStandardVolumeFlowRate("Sm3/hr") < standardFlow);
  }

  /**
   * Verifies the separate mercury phase example in docs/thermo/mercury_thermodynamics.md.
   */
  @Test
  void testMercuryPhaseEquilibriumExample() {
    SystemInterface fluid = new SystemUMRPRUMCEos(273.15 + 20.0, 21.0);
    fluid.addComponent("methane", 0.70);
    fluid.addComponent("n-heptane", 0.10);
    fluid.addComponent("water", 0.19);
    fluid.addComponent("mercury", 0.01);
    fluid.setMixingRule("HV", "UNIFAC_UMRPRU");

    MercuryPhaseEquilibrium mercury = new MercuryPhaseEquilibrium(fluid);
    mercury.run();

    String state = mercury.getFreeMercuryState(); // "none", "liquid" or "solid"
    double freeFraction = mercury.getFreeMercuryFraction(); // mole fraction of the feed
    SystemInterface phases = mercury.getFluid(); // gas, oil and aqueous phases with dissolved mercury
    double fractionSum = freeFraction;
    for (int i = 0; i < phases.getNumberOfPhases(); i++) {
      double phaseFraction = mercury.getPhaseFraction(i);
      double moleFraction = mercury.getMercuryMoleFraction(i);
      double ugPerSm3 = mercury.getMercuryConcentration(i, "ug/Sm3");
      double ugPerKg = mercury.getMercuryConcentration(i, "ug/kg");
      fractionSum += phaseFraction;
      assertTrue(moleFraction > 0.0 && moleFraction < 1.0e-4);
      assertTrue(ugPerSm3 > 0.0 && ugPerKg > 0.0);
    }

    assertEquals("liquid", state);
    assertEquals(3, phases.getNumberOfPhases());
    assertTrue(freeFraction > 0.0099 && freeFraction < 0.01);
    assertEquals(1.0, fractionSum, 1.0e-12);
  }

  /**
   * Verifies the mercury distribution study example in docs/process/mercury-distribution-study.md.
   */
  @Test
  void testMercuryDistributionStudyExample() {
    SystemInterface e300Fluid = neqsim.thermo.util.readwrite.EclipseFluidReadWrite
        .read("src/test/java/neqsim/thermo/util/readwrite/fluid1.e300");
    SystemInterface fluid = neqsim.thermo.util.mercury.MercuryFluidConverter.toUmrPruMc(e300Fluid, 100.0, "ug/Sm3");

    ProcessSystem process = new ProcessSystem();
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(200000.0, "kg/hr");
    feed.setTemperature(70.0, "C");
    feed.setPressure(60.0, "bara");
    process.add(feed);
    Separator inletSeparator = new Separator("inlet separator", feed);
    process.add(inletSeparator);
    neqsim.process.equipment.heatexchanger.Cooler chiller = new neqsim.process.equipment.heatexchanger.Cooler("chiller",
        inletSeparator.getGasOutStream());
    chiller.setOutTemperature(273.15 - 40.0);
    process.add(chiller);
    Separator coldSeparator = new Separator("cold separator", chiller.getOutletStream());
    process.add(coldSeparator);

    neqsim.process.util.mercury.MercuryProcessAnalyzer.setFreeMercuryAccumulation(process, true);
    process.run();

    neqsim.process.util.mercury.MercuryProcessReport report = neqsim.process.util.mercury.MercuryProcessAnalyzer
        .analyze(process);
    int streamsWithFreeMercury = 0;
    for (neqsim.process.util.mercury.MercuryStreamResult stream : report.getStreams()) {
      String name = stream.getLabel();
      double gramPerDay = stream.getMercuryFlowRate("g/day");
      double saturation = stream.getSaturationRatio(); // above 1: the stream carries free mercury
      String state = stream.getFreeMercuryState(); // "none", "liquid" or "solid"
      double gasContent = stream.getMercuryConcentration("gas", "ug/Sm3"); // NaN without a gas phase
      assertEquals(neqsim.process.util.mercury.MercuryStreamResult.STATUS_OK, stream.getStatus(), name);
      assertTrue(gramPerDay > 0.0, name);
      assertEquals(saturation > 1.001, !"none".equals(state), name);
      assertTrue(Double.isNaN(gasContent) || gasContent > 0.0, name);
      streamsWithFreeMercury += stream.hasFreeMercury() ? 1 : 0;
    }
    double heldBack = coldSeparator.getFreeMercuryAccumulationRate("g/day");
    String heldBackState = coldSeparator.getFreeMercuryState();
    double notAccountedFor = report.getMercuryBalanceError("g/day");
    String json = report.toJson();

    // Only the chilled gas carries free mercury, and the cold separator holds it back as solid.
    assertEquals(1, streamsWithFreeMercury);
    assertEquals("solid", report.getStream("chiller.outStream").getFreeMercuryState());
    assertEquals("solid", heldBackState);
    assertTrue(heldBack > 0.0);
    assertEquals(report.getStream("chiller.outStream").getFreeMercuryFlowRate("g/day"), heldBack, 1.0e-4 * heldBack);
    assertEquals(0.0, notAccountedFor, 1.0e-9);
    assertEquals(report.getFeedMercuryFlowRate("g/day"), report.getProductMercuryFlowRate("g/day") + heldBack,
        1.0e-5 * report.getFeedMercuryFlowRate("g/day"));
    assertTrue(json.contains("\"freeMercuryState\": \"solid\""));
  }

  /**
   * Covers the gas-chilling example in docs/process/equipment/refrigeration.md.
   */
  @Test
  void testRefrigerationSystemGasChillingExampleRuns() {
    neqsim.thermo.system.SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(298.15, 60.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.05);
    gas.addComponent("n-butane", 0.02);
    gas.setMixingRule("classic");

    Stream feed = new Stream("feed gas", gas);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.setTemperature(30.0, "C");
    feed.setPressure(60.0, "bara");
    neqsim.process.equipment.heatexchanger.Cooler warmChiller = new neqsim.process.equipment.heatexchanger.Cooler(
        "warm chiller", feed);
    warmChiller.setOutTemperature(273.15 + 5.0);
    neqsim.process.equipment.heatexchanger.Cooler coldChiller = new neqsim.process.equipment.heatexchanger.Cooler(
        "cold chiller", warmChiller.getOutletStream());
    coldChiller.setOutTemperature(273.15 - 25.0);

    neqsim.process.equipment.refrigeration.RefrigerationSystem refrigeration = new neqsim.process.equipment.refrigeration.RefrigerationSystem(
        "propane refrigeration");
    refrigeration.setRefrigerant("propane");
    refrigeration.setCondenserCoolingMedium(20.0, 30.0, 8.0, "C"); // supply, return, approach
    refrigeration.setSubcooling(3.0);
    refrigeration.setIsentropicEfficiency(0.78);
    refrigeration.addLevel("MP", 0.0, "C").setTemperatureFromLoads(5.0).addCooler(warmChiller);
    refrigeration.addLevel("LP", -30.0, "C").setTemperatureFromLoads(5.0).addCooler(coldChiller);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(warmChiller);
    process.add(coldChiller);
    process.add(refrigeration);
    process.run();

    double dutyKW = refrigeration.getRefrigerationDuty("kW");
    double powerKW = refrigeration.getCompressorPower("kW");
    double condenserKW = refrigeration.getCondenserDuty("kW");
    double cop = refrigeration.getCOP();
    double circulation = refrigeration.getRefrigerantCirculation("kg/hr");
    double coolingWater = refrigeration.getCoolingMediumFlow("tonnes/hr");
    List<String> warnings = refrigeration.getWarnings();
    String json = refrigeration.toJson();

    assertEquals(5191.5, dutyKW, 50.0);
    assertEquals(1827.0, powerKW, 35.0);
    assertEquals(2.84, cop, 0.05);
    assertEquals(dutyKW + powerKW, condenserKW, 1.0e-3);
    assertTrue(circulation > 0.0 && coolingWater > 0.0);
    assertTrue(warnings.isEmpty());
    assertTrue(json.contains("\"compressorStages\""));
  }

  /**
   * Covers the two-stage ammonia and cascade examples in docs/process/equipment/refrigeration.md.
   */
  @Test
  void testRefrigerationSystemTwoStageAndCascadeExamplesRun() {
    neqsim.process.equipment.refrigeration.RefrigerationSystem ammonia = new neqsim.process.equipment.refrigeration.RefrigerationSystem(
        "ammonia plant");
    ammonia.setRefrigerant("R717");
    ammonia.setCondensingTemperature(35.0, "C");
    ammonia.setIsentropicEfficiency(0.75);
    ammonia.addLevel("freezer", -30.0, "C").addFixedDuty("blast freezers", 1000.0, "kW");
    ammonia.addGeometricMeanEconomizer("intermediate vessel");
    ammonia.setInterstageCooling(
        neqsim.process.equipment.refrigeration.RefrigerationSystem.InterstageCooling.FLASH_INTERCOOLER);
    ammonia.run();
    double twoStageCop = ammonia.getCOP();
    double highStageDischargeC = ammonia.getStages().get(0).getDischarge().getTemperature() - 273.15;
    double lowStageSweptVolume = ammonia.getStages().get(1).getSuctionVolumeFlow(); // m3/hr
    assertEquals(2.37, twoStageCop, 0.05);
    assertEquals(107.0, highStageDischargeC, 3.0);
    assertTrue(lowStageSweptVolume > 0.0);

    neqsim.process.equipment.refrigeration.RefrigerationSystem co2 = new neqsim.process.equipment.refrigeration.RefrigerationSystem(
        "CO2 low stage");
    co2.setRefrigerant("CO2");
    co2.setCondensingTemperature(-10.0, "C");
    co2.addLevel("freezer", -45.0, "C").addFixedDuty("freezers", 1000.0, "kW");

    neqsim.process.equipment.refrigeration.RefrigerationSystem highStage = new neqsim.process.equipment.refrigeration.RefrigerationSystem(
        "ammonia high stage");
    highStage.setRefrigerant("ammonia");
    highStage.setCondensingTemperature(35.0, "C");
    highStage.addLevel("cascade condenser", -15.0, "C")
        .addLoad(neqsim.process.equipment.refrigeration.RefrigerationLoad.cascadeCondenser(co2));

    ProcessSystem cascade = new ProcessSystem();
    cascade.add(co2);
    cascade.add(highStage);
    cascade.run();
    double cascadeCop = co2.getRefrigerationDuty() / (co2.getCompressorPower() + highStage.getCompressorPower());
    assertEquals(co2.getCondenserDuty(), highStage.getRefrigerationDuty(), 1.0e-6);
    assertEquals(1.51, cascadeCop, 0.05);
  }

  /**
   * Covers the upper-pressure and direct hydrocarbon dew-point examples in docs/thermo/flash_calculations_guide.md.
   *
   * @throws IsNaNException if the direct dew-point flash fails
   */
  @Test
  void testFlashCalculationsGuideDewPointExamples() throws IsNaNException {
    SystemInterface condensate = new SystemSrkEos(353.15, 140.0);
    condensate.addComponent("nitrogen", 0.010);
    condensate.addComponent("CO2", 0.020);
    condensate.addComponent("methane", 0.760);
    condensate.addComponent("ethane", 0.080);
    condensate.addComponent("propane", 0.050);
    condensate.addComponent("i-butane", 0.015);
    condensate.addComponent("n-butane", 0.020);
    condensate.addComponent("i-pentane", 0.010);
    condensate.addComponent("n-pentane", 0.010);
    condensate.addComponent("n-hexane", 0.010);
    condensate.addComponent("n-heptane", 0.008);
    condensate.addComponent("n-octane", 0.007);
    condensate.setMixingRule("classic");
    condensate.init(0);

    ConstantVolumeDepletion cell = new ConstantVolumeDepletion(condensate.clone());
    cell.setRefineSaturationConditions(true);
    cell.calcSaturationConditions();
    assertEquals(120.292, cell.getSaturationPressure(), 0.01);

    SystemInterface insideEnvelope = condensate.clone();
    insideEnvelope.setPressure(120.29, "bara");
    new ThermodynamicOperations(insideEnvelope).TPflash();
    assertTrue(insideEnvelope.hasPhaseType("gas"));
    assertTrue(insideEnvelope.hasPhaseType("oil"));

    SystemInterface outsideEnvelope = condensate.clone();
    outsideEnvelope.setPressure(120.30, "bara");
    new ThermodynamicOperations(outsideEnvelope).TPflash();
    assertTrue(outsideEnvelope.hasPhaseType("gas"));
    assertFalse(outsideEnvelope.hasPhaseType("oil"));

    SystemInterface gas = new SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.04);
    gas.addComponent("n-butane", 0.02);
    gas.addComponent("n-pentane", 0.01);
    gas.setMixingRule("classic");

    new ThermodynamicOperations(gas).dewPointTemperatureFlash();
    assertTrue(Double.isFinite(gas.getTemperature("C")));
  }

}
