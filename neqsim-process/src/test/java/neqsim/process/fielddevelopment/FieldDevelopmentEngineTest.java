package neqsim.process.fielddevelopment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.process.fielddevelopment.concept.DevelopmentCaseTemplate;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.GreenfieldConceptFactory;
import neqsim.process.fielddevelopment.concept.InfrastructureInput;
import neqsim.process.fielddevelopment.concept.ReservoirInput;
import neqsim.process.fielddevelopment.concept.WellsInput;
import neqsim.process.fielddevelopment.evaluation.BatchConceptRunner;
import neqsim.process.fielddevelopment.evaluation.ConceptEvaluator;
import neqsim.process.fielddevelopment.evaluation.ConceptKPIs;
import neqsim.process.fielddevelopment.facility.BlockConfig;
import neqsim.process.fielddevelopment.facility.BlockType;
import neqsim.process.fielddevelopment.facility.FacilityBuilder;
import neqsim.process.fielddevelopment.facility.FacilityConfig;
import neqsim.process.fielddevelopment.reporting.FieldDevelopmentReportExporter;
import neqsim.process.fielddevelopment.screening.FlowAssuranceReport;
import neqsim.process.fielddevelopment.screening.FlowAssuranceResult;
import neqsim.process.fielddevelopment.screening.FlowAssuranceScreener;
import neqsim.process.fielddevelopment.screening.SafetyReport;
import neqsim.process.fielddevelopment.screening.SafetyScreener;

/**
 * Tests for the Field Development Engine.
 */
class FieldDevelopmentEngineTest extends neqsim.NeqSimTest {
  private static final Logger logger = LogManager.getLogger(FieldDevelopmentEngineTest.class);

  private FieldConcept gasTiebackConcept;
  private FieldConcept oilDevelopmentConcept;
  private FieldConcept highCO2Concept;

  @BeforeEach
  void setUp() {
    // Simple gas tieback concept
    gasTiebackConcept = FieldConcept.builder("Lean Gas Tieback")
        .reservoir(ReservoirInput.leanGas().gor(10000).co2Percent(1.5).h2sPercent(0.0).build())
        .wells(WellsInput.builder().producerCount(3).tubeheadPressure(100).ratePerWell(1.0e6, "Sm3/d").build())
        .infrastructure(
            InfrastructureInput.subseaTieback().tiebackLength(25).waterDepth(300).exportPressure(180).build())
        .build();

    // Oil development concept
    oilDevelopmentConcept = FieldConcept.builder("Black Oil Development")
        .reservoir(ReservoirInput.blackOil().gor(150).waterCut(0.15).build())
        .wells(WellsInput.builder().producerCount(8).injectorCount(4).tubeheadPressure(50).ratePerWell(5000, "Sm3/d")
            .build())
        .infrastructure(InfrastructureInput.builder().processingLocation(InfrastructureInput.ProcessingLocation.FPSO)
            .waterDepth(800).exportType(InfrastructureInput.ExportType.STABILIZED_OIL).build())
        .build();

    // High CO2 concept
    highCO2Concept = FieldConcept.builder("High CO2 Gas Field")
        .reservoir(ReservoirInput.richGas().gor(3000).co2Percent(15).h2sPercent(0.05).build())
        .wells(WellsInput.builder().producerCount(6).tubeheadPressure(120).ratePerWell(2.0e6, "Sm3/d").build())
        .infrastructure(
            InfrastructureInput.builder().processingLocation(InfrastructureInput.ProcessingLocation.PLATFORM)
                .powerSupply(InfrastructureInput.PowerSupply.POWER_FROM_SHORE).waterDepth(150).build())
        .build();
  }

  // ============ Concept Tests ============

  @Test
  @DisplayName("ReservoirInput factory methods create correct fluid types")
  void testReservoirInputFactories() {
    ReservoirInput leanGas = ReservoirInput.leanGas().build();
    assertEquals(ReservoirInput.FluidType.LEAN_GAS, leanGas.getFluidType());

    ReservoirInput richGas = ReservoirInput.richGas().build();
    assertEquals(ReservoirInput.FluidType.RICH_GAS, richGas.getFluidType());

    ReservoirInput blackOil = ReservoirInput.blackOil().build();
    assertEquals(ReservoirInput.FluidType.BLACK_OIL, blackOil.getFluidType());
  }

  @Test
  @DisplayName("ReservoirInput stores recoverable resource assumptions")
  void testReservoirInputResourceEstimate() {
    ReservoirInput reservoir = ReservoirInput.richGas().resourceEstimate(10.0, "GSm3").recoveryFactor(0.65).build();

    assertEquals(10.0, reservoir.getResourceEstimate(), 0.001);
    assertEquals("GSm3", reservoir.getResourceUnit());
    assertEquals(0.65, reservoir.getRecoveryFactor(), 0.001);
    assertEquals(6.5, reservoir.getRecoverableResourceEstimate(), 0.001);
  }

  @Test
  @DisplayName("ReservoirInput stores resource uncertainty assumptions")
  void testReservoirInputResourceUncertainty() {
    ReservoirInput reservoir = ReservoirInput.richGas().resourceUncertainty(8.0, 10.0, 14.0, "GSm3")
        .recoveryFactor(0.70).build();

    assertTrue(reservoir.hasResourceUncertainty());
    assertEquals(10.0, reservoir.getResourceEstimate(), 0.001);
    assertEquals(8.0, reservoir.getResourceP10(), 0.001);
    assertEquals(14.0, reservoir.getResourceP90(), 0.001);
    assertEquals(7.0, reservoir.getRecoverableResourceP50(), 0.001);
  }

  @Test
  @DisplayName("FieldConcept correctly identifies CO2 removal needs")
  void testConceptCO2RemovalNeeds() {
    assertFalse(gasTiebackConcept.needsCO2Removal());
    assertTrue(highCO2Concept.needsCO2Removal());
  }

  @Test
  @DisplayName("FieldConcept correctly identifies H2S removal needs")
  void testConceptH2SRemovalNeeds() {
    assertFalse(gasTiebackConcept.needsH2SRemoval());
    assertTrue(highCO2Concept.needsH2SRemoval());
  }

  @Test
  @DisplayName("FieldConcept correctly identifies dehydration needs")
  void testConceptDehydrationNeeds() {
    assertTrue(gasTiebackConcept.needsDehydration());
    assertFalse(oilDevelopmentConcept.needsDehydration()); // Oil concept
  }

  @Test
  @DisplayName("FieldConcept correctly identifies subsea tieback")
  void testConceptSubseaIdentification() {
    assertTrue(gasTiebackConcept.isSubseaTieback());
    assertFalse(oilDevelopmentConcept.isSubseaTieback());
  }

  // ============ Facility Builder Tests ============

  @Test
  @DisplayName("FacilityBuilder creates correct block sequence")
  void testFacilityBuilderBlockSequence() {
    FacilityConfig config = FacilityBuilder.forConcept(gasTiebackConcept).addBlock(BlockConfig.inletSeparation(80, 25))
        .addCompression(2, 180).addTegDehydration(50).build();

    assertEquals(4, config.getBlockCount()); // 3 added + flare (default)
    assertTrue(config.hasCompression());
    assertTrue(config.hasDehydration());
    assertEquals(2, config.getTotalCompressionStages());
  }

  @Test
  @DisplayName("FacilityBuilder auto-generate creates appropriate blocks")
  void testFacilityBuilderAutoGenerate() {
    FacilityConfig config = FacilityBuilder.autoGenerate(highCO2Concept).build();

    assertTrue(config.hasCo2Removal());
    assertTrue(config.hasBlock(BlockType.INLET_SEPARATION));
    assertTrue(config.hasBlock(BlockType.FLARE_SYSTEM));
    assertTrue(config.isComplex());
  }

  @Test
  @DisplayName("BlockConfig compression creates correct parameters")
  void testBlockConfigCompression() {
    BlockConfig compression = BlockConfig.compression(3, 200);

    assertEquals(BlockType.COMPRESSION, compression.getType());
    assertEquals(3, compression.getIntParameter("stages", 0));
    assertEquals(200.0, compression.getDoubleParameter("outletPressure", 0));
  }

  // ============ Flow Assurance Tests ============

  @Test
  @DisplayName("FlowAssuranceScreener evaluates hydrate risk")
  void testFlowAssuranceHydrateRisk() {
    FlowAssuranceScreener screener = new FlowAssuranceScreener();
    FlowAssuranceReport report = screener.quickScreen(gasTiebackConcept);

    assertNotNull(report.getHydrateResult());
    assertFalse(Double.isNaN(report.getHydrateFormationTempC()));
  }

  @Test
  @DisplayName("FlowAssuranceResult combine returns worst case")
  void testFlowAssuranceResultCombine() {
    assertEquals(FlowAssuranceResult.FAIL, FlowAssuranceResult.PASS.combine(FlowAssuranceResult.FAIL));
    assertEquals(FlowAssuranceResult.MARGINAL, FlowAssuranceResult.PASS.combine(FlowAssuranceResult.MARGINAL));
    assertEquals(FlowAssuranceResult.PASS, FlowAssuranceResult.PASS.combine(FlowAssuranceResult.PASS));
  }

  @Test
  @DisplayName("High CO2 concept flags corrosion risk")
  void testHighCO2CorrosionRisk() {
    FlowAssuranceScreener screener = new FlowAssuranceScreener();
    FlowAssuranceReport report = screener.quickScreen(highCO2Concept);

    assertTrue(report.getCorrosionResult().needsAttention());
  }

  // ============ Safety Tests ============

  @Test
  @DisplayName("SafetyScreener estimates blowdown time")
  void testSafetyBlowdownEstimate() {
    SafetyScreener screener = new SafetyScreener();
    FacilityConfig config = FacilityBuilder.autoGenerate(gasTiebackConcept).build();
    SafetyReport report = screener.screen(gasTiebackConcept, config);

    assertTrue(report.getEstimatedBlowdownTimeMinutes() > 0);
  }

  @Test
  @DisplayName("H2S present triggers safety warnings")
  void testH2SSafetyWarnings() {
    SafetyScreener screener = new SafetyScreener();
    FacilityConfig config = FacilityBuilder.autoGenerate(highCO2Concept).build();
    SafetyReport report = screener.screen(highCO2Concept, config);

    assertTrue(report.isH2sPresent());
    assertTrue(
        report.getRequirements().containsKey("h2s_detection") || report.getRequirements().containsKey("h2s_ppe"));
  }

  // ============ Concept Evaluator Tests ============

  @Test
  @DisplayName("ConceptEvaluator produces complete KPIs")
  void testConceptEvaluatorProducesKPIs() {
    ConceptEvaluator evaluator = new ConceptEvaluator();
    ConceptKPIs kpis = evaluator.evaluate(gasTiebackConcept);

    assertNotNull(kpis);
    assertEquals("Lean Gas Tieback", kpis.getConceptName());
    assertTrue(kpis.getTotalCapexMUSD() > 0);
    assertTrue(kpis.getOverallScore() > 0);
    assertTrue(kpis.getOverallScore() <= 1.0);
    assertNotNull(kpis.getFlowAssuranceReport());
    assertNotNull(kpis.getEmissionsReport());
    assertNotNull(kpis.getEconomicsReport());
    assertTrue(kpis.getFieldLifeYears() > 0.0);
    assertTrue(kpis.getEstimatedRecoveryPercent() > 0.0);
    assertTrue(kpis.getNotes().containsKey("production_forecast"));
  }

  @Test
  @DisplayName("GreenfieldConceptFactory creates comparable standard templates")
  void testGreenfieldConceptFactoryTemplates() {
    DevelopmentCaseTemplate tieback = GreenfieldConceptFactory.subseaTieback("Book Tieback");
    DevelopmentCaseTemplate fpso = GreenfieldConceptFactory.standaloneFpso("Book FPSO");
    DevelopmentCaseTemplate fixedPlatform = GreenfieldConceptFactory.fixedPlatform("Book Platform");
    DevelopmentCaseTemplate subseaToShore = GreenfieldConceptFactory.subseaToShore("Book Shore");
    DevelopmentCaseTemplate onshoreTerminal = GreenfieldConceptFactory.onshoreTerminal("Book Terminal");
    DevelopmentCaseTemplate brownfield = GreenfieldConceptFactory.phasedBrownfieldExpansion("Book Brownfield");

    assertTemplateIsComplete(tieback);
    assertTemplateIsComplete(fpso);
    assertTemplateIsComplete(fixedPlatform);
    assertTemplateIsComplete(subseaToShore);
    assertTemplateIsComplete(onshoreTerminal);
    assertTemplateIsComplete(brownfield);

    assertEquals("Subsea tieback", tieback.getCaseType());
    assertEquals("Standalone FPSO", fpso.getCaseType());
    assertTrue(fpso.getTotalCapexMusd() > tieback.getTotalCapexMusd());

    FieldDevelopmentReportExporter exporter = new FieldDevelopmentReportExporter();
    String table = exporter.exportTemplateComparisonMarkdown(Arrays.asList(tieback, fpso));
    assertTrue(table.contains("Lifecycle CO2"));
    assertTrue(table.contains("P50 resource"));
  }

  /**
   * Asserts that a template includes all comparable screening outputs.
   *
   * @param template development case template
   */
  private void assertTemplateIsComplete(DevelopmentCaseTemplate template) {
    assertNotNull(template.getConcept());
    assertNotNull(template.getFacilityConfig());
    assertNotNull(template.getEconomics());
    assertTrue(template.getTotalCapexMusd() > 0.0);
    assertTrue(template.getAnnualOpexMusd() > 0.0);
    assertTrue(template.getPowerMw() > 0.0);
    assertTrue(template.getAnnualEmissionsTonnes() >= 0.0);
    assertTrue(template.getUncertainty().getCapex().getP90() >= template.getUncertainty().getCapex().getP50());
    assertTrue(template.getLifecycleEmissionsProfile().hasData());
    assertFalse(template.getProductionProfile().isEmpty());
    assertFalse(template.getCapexBreakdownMusd().isEmpty());
    assertTrue(template.getAssumptionsSummary().contains(template.getCaseType()));
  }

  @Test
  @DisplayName("ConceptEvaluator quick screen is faster with reduced fidelity")
  void testConceptEvaluatorQuickScreen() {
    ConceptEvaluator evaluator = new ConceptEvaluator();

    ConceptKPIs kpis = evaluator.quickScreen(gasTiebackConcept);

    assertNotNull(kpis);
    assertTrue(kpis.getNotes().containsKey("fidelity"));
  }

  @Test
  @DisplayName("Blocking issues are correctly identified")
  void testBlockingIssuesIdentification() {
    ConceptEvaluator evaluator = new ConceptEvaluator();
    ConceptKPIs kpis = evaluator.evaluate(gasTiebackConcept);

    // Simple lean gas tieback should not have blocking issues
    // (unless hydrate conditions are unfavorable)
    assertNotNull(kpis.getFlowAssuranceOverall());
  }

  // ============ Batch Runner Tests ============

  @Test
  @DisplayName("BatchConceptRunner evaluates multiple concepts")
  void testBatchRunnerMultipleConcepts() {
    BatchConceptRunner runner = new BatchConceptRunner();
    runner.addConcept(gasTiebackConcept);
    runner.addConcept(oilDevelopmentConcept);
    runner.addConcept(highCO2Concept);
    runner.parallelism(1); // Single-threaded for test stability

    BatchConceptRunner.BatchResults results = runner.runAll();

    assertEquals(3, results.getSuccessCount());
    assertEquals(0, results.getFailureCount());
    assertNotNull(results.getBestConcept());
  }

  @Test
  @DisplayName("BatchResults provides ranking and comparison")
  void testBatchResultsRanking() {
    BatchConceptRunner runner = new BatchConceptRunner();
    runner.addConcept(gasTiebackConcept);
    runner.addConcept(oilDevelopmentConcept);
    runner.parallelism(1); // Single-threaded for test stability

    BatchConceptRunner.BatchResults results = runner.runAll();

    // Check for errors - if any, print them for debugging
    if (!results.getErrors().isEmpty()) {
      logger.info("Batch errors: " + results.getErrors());
    }

    assertNotNull(results.getRankedResults());
    assertTrue(results.getErrors().isEmpty(), "Batch should have no errors: " + results.getErrors());
    assertEquals(2, results.getRankedResults().size());
    assertNotNull(results.getComparisonSummary());
    assertTrue(results.getComparisonSummary().contains("CONCEPT COMPARISON"));
  }

  @Test
  @DisplayName("BatchResults identifies viable vs blocked concepts")
  void testBatchResultsViableConcepts() {
    BatchConceptRunner runner = new BatchConceptRunner();
    runner.addConcept(gasTiebackConcept);
    runner.addConcept(highCO2Concept);
    runner.parallelism(1); // Single-threaded for test stability

    BatchConceptRunner.BatchResults results = runner.runAll();

    assertNotNull(results.getViableConcepts());
  }

  /**
   * Makes a rich gas concept with 70 % recovery in 350 m water depth, as in NeqSim-Colab issue 698.
   *
   * @param name concept name
   * @param wells number of producers
   * @param rate rate for each well in MSm3/d
   * @param volume volume in place
   * @param unit unit of the volume
   * @param place processing location
   * @return concept
   */
  private static FieldConcept richGas(String name, int wells, double rate, double volume, String unit,
      InfrastructureInput.ProcessingLocation place) {
    return FieldConcept.builder(name)
        .reservoir(ReservoirInput.richGas().resourceEstimate(volume, unit).recoveryFactor(0.7).build())
        .wells(WellsInput.builder().producerCount(wells).ratePerWell(rate, "MSm3/d").build())
        .infrastructure(
            InfrastructureInput.builder().tiebackLength(30.0).waterDepth(350.0).processingLocation(place).build())
        .build();
  }

  @Test
  @DisplayName("Ranking follows production and value")
  void rankingFollowsProductionAndValue() {
    InfrastructureInput.ProcessingLocation host = InfrastructureInput.ProcessingLocation.HOST_PLATFORM;
    for (ConceptEvaluator evaluator : new ConceptEvaluator[] {new ConceptEvaluator(),
        new ConceptEvaluator().setPrices(0.30, 75.0)}) {
      BatchConceptRunner runner = new BatchConceptRunner(evaluator).parallelism(1);
      runner.addConcept(richGas("No wells", 0, 1.5, 30.0, "GSm3", host));
      runner.addConcept(richGas("Low rate", 4, 0.15, 30.0, "GSm3", host));
      runner.addConcept(richGas("Small", 4, 1.5, 5.0, "GSm3", host));
      runner.addConcept(richGas("Full", 4, 1.5, 30.0, "GSm3", host));
      BatchConceptRunner.BatchResults results = runner.runAll();
      assertEquals("Full", results.getBestConcept().getConceptName());
      assertEquals(3, results.getRankedResults().size());
      assertEquals("No wells", results.getNotRankedResults().get(0).getConceptName());
      assertTrue(results.getComparisonSummary().contains("NOT RANKED: No wells"));
      assertFalse(results.getLowestCapexConcept().getConceptName().equals("No wells"));
      double[] scores = new double[3];
      for (ConceptKPIs kpis : results.getRankedResults()) {
        scores[Arrays.asList("Low rate", "Small", "Full").indexOf(kpis.getConceptName())] = kpis.getEconomicScore();
      }
      assertTrue(scores[2] > scores[1] && scores[2] > scores[0], Arrays.toString(scores));
    }
  }

  @Test
  @DisplayName("The volume unit does not change the result")
  void barrelsOfOilEquivalentGiveTheSameField() {
    ConceptEvaluator evaluator = new ConceptEvaluator().setPrices(0.30, 75.0);
    InfrastructureInput.ProcessingLocation host = InfrastructureInput.ProcessingLocation.HOST_PLATFORM;
    ConceptKPIs gas = evaluator.evaluate(richGas("a", 4, 1.5, 30.0, "GSm3", host));
    ConceptKPIs boe = evaluator.evaluate(richGas("b", 4, 1.5, 30.0 * 6.28981, "MMboe", host));
    assertEquals(70.0, gas.getEstimatedRecoveryPercent(), 0.01);
    assertEquals(gas.getEstimatedRecoveryPercent(), boe.getEstimatedRecoveryPercent(), 0.01);
    assertEquals(gas.getFieldLifeYears(), boe.getFieldLifeYears(), 0.0);
    // 21 GSm3 is 132.1 million barrels of oil equivalent.
    assertEquals(132.1, gas.getProducedMMboe(), 0.1);
    assertEquals((gas.getTotalCapexMUSD() + gas.getFieldLifeYears() * gas.getAnnualOpexMUSD()) / 132.1,
        gas.getUnitCostUSDPerBoe(), 0.02);
    assertEquals(gas.getNpv10MUSD(), boe.getNpv10MUSD(), 1.0);
  }

  @Test
  @DisplayName("A tie-back is not charged for a new platform")
  void tiebackHasNoNewPlatform() {
    ConceptEvaluator evaluator = new ConceptEvaluator();
    double[] facility = new double[3];
    InfrastructureInput.ProcessingLocation[] places = {InfrastructureInput.ProcessingLocation.HOST_PLATFORM,
        InfrastructureInput.ProcessingLocation.NEW_PLATFORM, InfrastructureInput.ProcessingLocation.PLATFORM};
    for (int i = 0; i < places.length; i++) {
      facility[i] = evaluator.evaluate(richGas("c", 4, 1.5, 30.0, "GSm3", places[i])).getEconomicsReport()
          .getFacilityCapexMUSD();
    }
    assertTrue(facility[0] < 0.2 * facility[1], Arrays.toString(facility));
    assertEquals(facility[2], facility[1], 1.0e-9);
  }

  // ============ Integration Tests ============

  @Test
  @DisplayName("End-to-end concept evaluation workflow")
  void testEndToEndWorkflow() {
    // 1. Define concept - low CO2 to minimize vented emissions
    FieldConcept concept = FieldConcept.builder("Integration Test Concept")
        .reservoir(ReservoirInput.leanGas().gor(10000).co2Percent(0.5).build())
        .wells(WellsInput.builder().producerCount(4).tubeheadPressure(90).ratePerWell(1.5e6, "Sm3/d").build())
        .infrastructure(InfrastructureInput.subseaTieback().tiebackLength(40).waterDepth(400)
            .powerSupply(InfrastructureInput.PowerSupply.POWER_FROM_SHORE).build())
        .build();

    // 2. Build facility
    FacilityConfig facility = FacilityBuilder.autoGenerate(concept).withRedundancy("compression", 1).build();

    // 3. Evaluate
    ConceptEvaluator evaluator = new ConceptEvaluator();
    ConceptKPIs kpis = evaluator.evaluate(concept, facility);

    // 4. Verify comprehensive results
    assertNotNull(kpis.getSummary());
    assertTrue(kpis.getPlateauRateMsm3d() > 0);
    assertTrue(kpis.getTotalCapexMUSD() > 0);
    assertNotNull(kpis.getFlowAssuranceOverall());
    assertNotNull(kpis.getSafetyLevel());
    assertTrue(kpis.getCo2IntensityKgPerBoe() >= 0);

    // Power from shore with low CO2 should have lower emissions than gas turbines
    // Typical offshore with gas turbines is 60-100 kg/boe, power from shore should be <50
    assertTrue(kpis.getCo2IntensityKgPerBoe() < 50,
        "CO2 intensity should be <50 for power from shore: " + kpis.getCo2IntensityKgPerBoe());
  }

  @Test
  @DisplayName("Factory method concepts are correctly configured")
  void testFactoryMethodConcepts() {
    FieldConcept gasTieback = FieldConcept.gasTieback("Test Gas Tieback");
    assertNotNull(gasTieback);
    assertTrue(gasTieback.isSubseaTieback());
    assertTrue(gasTieback.needsDehydration());

    FieldConcept oilDev = FieldConcept.oilDevelopment("Test Oil Dev");
    assertNotNull(oilDev);
    assertFalse(oilDev.needsDehydration());
  }
}
