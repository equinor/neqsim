package neqsim.process.util.fielddevelopment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import neqsim.process.costestimation.CostEstimateResult;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.subsea.SubseaCostEstimator;
import neqsim.process.mechanicaldesign.subsea.WellCostEstimator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.fielddevelopment.FieldDevelopmentCostEstimator.ConceptType;
import neqsim.process.util.fielddevelopment.FieldDevelopmentCostEstimator.FidelityLevel;
import neqsim.process.util.fielddevelopment.FieldDevelopmentCostEstimator.FieldDevelopmentCostReport;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for field-development CAPEX integration.
 *
 * @author esol
 * @version 1.0
 */
class FieldDevelopmentCostEstimatorTest {

  /**
   * Builds a simple field-development topsides process.
   *
   * @return process system
   */
  private ProcessSystem buildFacility() {
    SystemInterface gas = new SystemSrkEos(288.15, 55.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.10);
    gas.addComponent("propane", 0.05);
    gas.setMixingRule("classic");

    ProcessSystem process = new ProcessSystem();
    process.setName("Field Development Topsides");

    Stream feed = new Stream("Feed", gas);
    feed.setFlowRate(25000.0, "kg/hr");
    feed.setTemperature(25.0, "C");
    feed.setPressure(55.0, "bara");
    process.add(feed);

    Separator inletSeparator = new Separator("Inlet Separator", feed);
    process.add(inletSeparator);

    Compressor compressor = new Compressor("Export Compressor", inletSeparator.getGasOutStream());
    compressor.setOutletPressure(120.0);
    process.add(compressor);

    Cooler cooler = new Cooler("Aftercooler", compressor.getOutletStream());
    cooler.setOutTemperature(35.0, "C");
    process.add(cooler);

    ThrottlingValve valve = new ThrottlingValve("Export Valve", cooler.getOutletStream());
    valve.setOutletPressure(100.0);
    process.add(valve);

    process.run();
    return process;
  }

  /**
   * Estimates the costs of a field with wells, without a subsea line.
   *
   * @param concept development concept
   * @param producers number of production wells
   * @param injectors number of injection wells
   * @param locationFactor location factor
   * @return cost report
   */
  private FieldDevelopmentCostReport estimateWells(ConceptType concept, int producers, int injectors,
      double locationFactor) {
    FieldDevelopmentCostEstimator estimator = new FieldDevelopmentCostEstimator(buildFacility());
    estimator.setConceptType(concept);
    estimator.setLocationFactor(locationFactor);
    estimator.setWellParameters(producers, injectors, 3000.0);
    return estimator.estimateDevelopmentCosts();
  }

  /** Injectors are counted once, also when there are no producers. */
  @Test
  void testInjectorsWithoutProducersAreCountedOnce() {
    double producers = estimateWells(ConceptType.SUBSEA_TIEBACK, 4, 0, 1.0).getDrilexCapex();
    double injectors = estimateWells(ConceptType.SUBSEA_TIEBACK, 0, 4, 1.0).getDrilexCapex();
    double both = estimateWells(ConceptType.SUBSEA_TIEBACK, 4, 4, 1.0).getDrilexCapex();
    assertTrue(injectors > 0.0 && injectors < producers, "A water injector costs less than a producer");
    assertEquals(both, producers + injectors, both * 1.0e-12);
    assertEquals(0.0, estimateWells(ConceptType.SUBSEA_TIEBACK, 0, 0, 1.0).getDrilexCapex(), 0.0);
  }

  /** A location factor of 1.35 gives the same well cost as the Norwegian region, and not 1.35 times more. */
  @Test
  void testRegionalPriceLevelIsCountedOnce() {
    WellCostEstimator norway = new WellCostEstimator(SubseaCostEstimator.Region.NORWAY);
    norway.calculateWellCost("OIL_PRODUCER", "SEMI_SUBMERSIBLE", "CASED_PERFORATED", 3000.0, 100.0, 45.0, 25.0, 0.0,
        true, 4);
    double expected = 2.0 * norway.getTotalCost();
    double actual = estimateWells(ConceptType.SUBSEA_TIEBACK, 2, 0, 1.35).getDrilexCapex();
    assertEquals(expected, actual, expected * 1.0e-12);
  }

  /** Platforms without a subsea line get dry trees, and wells on a subsea line get wet trees. */
  @Test
  void testConceptAndSubseaLineDecideWellType() {
    double subsea = estimateWells(ConceptType.FPSO, 2, 0, 1.0).getDrilexCapex();
    assertEquals(subsea, estimateWells(ConceptType.SEMI_SUBMERSIBLE, 2, 0, 1.0).getDrilexCapex(), subsea * 1.0e-12);

    WellCostEstimator platformWell = new WellCostEstimator(SubseaCostEstimator.Region.GOM);
    platformWell.calculateWellCost("OIL_PRODUCER", "PLATFORM_RIG", "CASED_PERFORATED", 3000.0, 100.0, 45.0, 25.0, 0.0,
        true, 4, WellCostEstimator.WellLocationType.PLATFORM_DRY_TREE);
    double platform = 2.0 * platformWell.getTotalCost();
    assertTrue(platform < subsea);
    assertEquals(platform, estimateWells(ConceptType.FIXED_PLATFORM, 2, 0, 1.0).getDrilexCapex(), platform * 1.0e-12);
    assertEquals(platform, estimateWells(ConceptType.TLP, 2, 0, 1.0).getDrilexCapex(), platform * 1.0e-12);

    FieldDevelopmentCostEstimator tieIn = new FieldDevelopmentCostEstimator(buildFacility());
    tieIn.setConceptType(ConceptType.FIXED_PLATFORM);
    tieIn.setSubseaParameters(15.0, 100.0);
    tieIn.setWellParameters(2, 0, 3000.0);
    assertEquals(subsea, tieIn.estimateDevelopmentCosts().getDrilexCapex(), subsea * 1.0e-12);
  }

  /** Wells alone add no riser, and an onshore field tells that its well cost is not for onshore wells. */
  @Test
  void testWellsAloneAddNoRiserAndOnshoreGivesWarning() {
    FieldDevelopmentCostReport onshore = estimateWells(ConceptType.ONSHORE, 3, 1, 1.0);
    assertEquals(0.0, onshore.getSurfCapex(), 0.0);
    assertEquals(onshore.getDrilexCapex(), onshore.getSubseaCapex(), 0.0);
    assertEquals(1, onshore.getWarnings().size());
    assertTrue(onshore.toJson().contains("no cost model for onshore wells"));
    assertTrue(onshore.toMarkdownTable().contains("**Warning:** There is no cost model for onshore wells"));
    assertTrue(estimateWells(ConceptType.ONSHORE, 0, 0, 1.0).getWarnings().isEmpty());
    assertTrue(estimateWells(ConceptType.FIXED_PLATFORM, 3, 1, 1.0).getWarnings().isEmpty());
  }

  /** Concept comparison keeps wells that are given without a subsea line. */
  @Test
  void testCompareConceptCostsKeepsWellsWithoutSubseaLine() {
    FieldDevelopmentCostEstimator estimator = new FieldDevelopmentCostEstimator(buildFacility());
    estimator.setWellParameters(2, 1, 3000.0);
    double expected = estimator.estimateDevelopmentCosts().getDrilexCapex();
    double actual = estimator.compareConceptCosts(Collections.singletonList(buildFacility())).get(0).getDrilexCapex();
    assertTrue(expected > 0.0);
    assertEquals(expected, actual, 0.0);
  }

  /** A negative number of wells is refused. */
  @Test
  void testNegativeNumberOfWellsIsRefused() {
    FieldDevelopmentCostEstimator estimator = new FieldDevelopmentCostEstimator(buildFacility());
    assertThrows(IllegalArgumentException.class, () -> estimator.setWellParameters(-1, 4, 3000.0));
    assertThrows(IllegalArgumentException.class, () -> estimator.setWellParameters(4, -1, 3000.0));
  }

  /**
   * Verifies that field-development reports expose detailed topsides CAPEX.
   */
  @Test
  void testDevelopmentReportIncludesTopsidesDetailedEstimate() {
    FieldDevelopmentCostEstimator estimator = new FieldDevelopmentCostEstimator(buildFacility());
    estimator.setFidelityLevel(FidelityLevel.PRE_FEED);
    estimator.setConceptType(ConceptType.FPSO);
    estimator.setLocationFactor(1.25);

    FieldDevelopmentCostReport report = estimator.estimateDevelopmentCosts();
    CostEstimateResult topsides = report.getTopsidesDetailedEstimateResult();

    assertNotNull(topsides, "Detailed topsides estimate should be available");
    assertTrue(topsides.getProjectCostSummary().get("totalTopsidesCapex") > 0.0,
        "Detailed topsides CAPEX should be positive");
    assertTrue(report.getFacilitiesCapex() == topsides.getProjectCostSummary().get("totalTopsidesCapex"),
        "Facilities CAPEX should be driven by detailed topsides total");
    assertTrue(report.toJson().contains("topsidesDetailedEstimateResult"),
        "JSON should expose detailed topsides estimate");
    assertTrue(report.toJson().contains("totalTopsidesCapex"), "JSON should expose total topsides CAPEX");
  }

  /**
   * Verifies that field-development summaries use the detailed topsides physical and cost basis.
   */
  @Test
  void testDevelopmentReportReconcilesTopsidesPhysicalAndCostBasis() {
    FieldDevelopmentCostEstimator estimator = new FieldDevelopmentCostEstimator(buildFacility());
    estimator.setFidelityLevel(FidelityLevel.PRE_FEED);
    estimator.setConceptType(ConceptType.FPSO);
    estimator.setLocationFactor(1.25);

    FieldDevelopmentCostReport report = estimator.estimateDevelopmentCosts();
    CostEstimateResult topsides = report.getTopsidesDetailedEstimateResult();

    assertEquals(topsides.getWeightBasis().get("totalEstimatedDryWeight"), report.getTotalWeight(),
        topsides.getWeightBasis().get("totalEstimatedDryWeight") * 1.0e-10,
        "Report total weight should use the detailed topsides dry-weight basis");
    assertTrue(report.getCostByCategory().containsKey("topsides.processEquipmentModules"),
        "Top-level category breakdown should expose detailed topsides cost categories");
    for (String category : report.getCostByCategory().keySet()) {
      assertTrue(!category.startsWith("topsides.module."),
          "Top-level category breakdown should not expose additive topsides module detail lines");
    }
    assertTrue(!report.getCostByCategory().containsKey("topsides.directFieldCost"),
        "Top-level category breakdown should not expose topsides subtotal rows");
    assertTrue(report.getEquipmentCostByCategory().containsKey("Separator"),
        "Equipment-only category breakdown should remain available separately");
    assertTrue(report.toJson().contains("equipmentCostByCategory"),
        "JSON should keep equipment-only category breakdown explicit");
  }

  /**
   * Verifies that concept comparison keeps subsea well-count and depth assumptions.
   */
  @Test
  void testCompareConceptCostsPropagatesWellParameters() {
    FieldDevelopmentCostEstimator directEstimator = new FieldDevelopmentCostEstimator(buildFacility());
    directEstimator.setConceptType(ConceptType.SUBSEA_TIEBACK);
    directEstimator.setSubseaParameters(25.0, 350.0);
    directEstimator.setWellParameters(4, 1, 4200.0);
    FieldDevelopmentCostReport directReport = directEstimator.estimateDevelopmentCosts();

    FieldDevelopmentCostEstimator comparisonEstimator = new FieldDevelopmentCostEstimator(buildFacility());
    comparisonEstimator.setConceptType(ConceptType.SUBSEA_TIEBACK);
    comparisonEstimator.setSubseaParameters(25.0, 350.0);
    comparisonEstimator.setWellParameters(4, 1, 4200.0);
    FieldDevelopmentCostReport comparisonReport = comparisonEstimator
        .compareConceptCosts(Collections.singletonList(buildFacility())).get(0);

    assertEquals(directReport.getSubseaCapex(), comparisonReport.getSubseaCapex(),
        directReport.getSubseaCapex() * 1.0e-10, "Concept comparison should preserve well parameters in subsea CAPEX");
  }

  /**
   * Verifies that field-development reports expose the normal DRILEX, SURF and Facilities CAPEX split.
   */
  @Test
  void testDevelopmentReportSplitsDrilexSurfAndFacilities() {
    FieldDevelopmentCostEstimator estimator = new FieldDevelopmentCostEstimator(buildFacility());
    estimator.setConceptType(ConceptType.SUBSEA_TIEBACK);
    estimator.setSubseaParameters(25.0, 350.0);
    estimator.setWellParameters(4, 1, 4200.0);

    FieldDevelopmentCostReport report = estimator.estimateDevelopmentCosts();

    assertTrue(report.getDrilexCapex() > 0.0, "DRILEX CAPEX should be positive for wells");
    assertTrue(report.getSurfCapex() > 0.0, "SURF CAPEX should be positive for subsea tieback scope");
    assertTrue(report.getFacilitiesCapex() > 0.0, "Facilities CAPEX should be positive for process scope");
    assertEquals(report.getDrilexCapex() + report.getSurfCapex(), report.getSubseaCapex(),
        report.getSubseaCapex() * 1.0e-10, "Legacy subsea CAPEX should remain DRILEX plus SURF");
    assertEquals(report.getDrilexCapex() + report.getSurfCapex() + report.getFacilitiesCapex(), report.getTotalCapex(),
        report.getTotalCapex() * 1.0e-10, "Total CAPEX should be DRILEX plus SURF plus Facilities");
    assertTrue(report.toJson().contains("drilex_USD"), "JSON should expose DRILEX CAPEX");
    assertTrue(report.toJson().contains("surf_USD"), "JSON should expose SURF CAPEX");
    assertTrue(report.toJson().contains("facilities_USD"), "JSON should expose Facilities CAPEX");
    assertTrue(report.toMarkdownTable().contains("| DRILEX |"), "Markdown should expose DRILEX CAPEX");
    assertTrue(report.toMarkdownTable().contains("| SURF |"), "Markdown should expose SURF CAPEX");
    assertTrue(report.toMarkdownTable().contains("| Facilities |"), "Markdown should expose Facilities CAPEX");
  }
}
