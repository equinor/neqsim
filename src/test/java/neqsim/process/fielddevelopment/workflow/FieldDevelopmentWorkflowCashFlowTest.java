package neqsim.process.fielddevelopment.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.process.equipment.reservoir.WellSystem;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.InfrastructureInput;
import neqsim.process.fielddevelopment.concept.ReservoirInput;
import neqsim.process.fielddevelopment.concept.WellsInput;
import neqsim.process.fielddevelopment.workflow.FieldDevelopmentWorkflow.FidelityLevel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that {@link FieldDevelopmentWorkflow} sells the volume that the field can produce. All fields are invented.
 *
 * @author ESOL
 * @version 1.0
 */
class FieldDevelopmentWorkflowCashFlowTest {
  private static final double GAS_PRICE = 0.25;
  private static final double OIL_PRICE = 75.0;

  private static FieldDevelopmentWorkflow gasField(double inPlaceGSm3) {
    return withTimingAndPrices(FieldDevelopmentWorkflow.quickGasTieback("gas", inPlaceGSm3, 30.0, 4, 1.0, "NO"));
  }

  private static FieldDevelopmentWorkflow oilField(double inPlaceMMbbl) {
    return withTimingAndPrices(FieldDevelopmentWorkflow.quickOilDevelopment("oil", inPlaceMMbbl, 6, 5000.0, "NO"));
  }

  private static FieldDevelopmentWorkflow withTimingAndPrices(FieldDevelopmentWorkflow workflow) {
    return workflow.setPrices(OIL_PRICE, GAS_PRICE, 0.02).setProductionTiming(2030, 15, 5.0, 0.12);
  }

  private static double total(Map<Integer, Double> profile) {
    return profile.values().stream().mapToDouble(Double::doubleValue).sum();
  }

  private static boolean hasNote(WorkflowResult result, String text) {
    return result.notes.stream().anyMatch(note -> note.contains(text));
  }

  @Test
  void gasRevenueIsVolumeTimesPrice() {
    WorkflowResult result = gasField(50.0).run();

    // 1 year of ramp-up and 5 of plateau at 4 MSm3/d, and then 9 years of decline
    assertEquals(4.0e6 * 365.25, result.gasProfile.get(2030), 1.0);
    assertEquals(16.8e9, total(result.gasProfile), 0.01e9);
    assertEquals(total(result.gasProfile) * GAS_PRICE / 1.0e6, result.cashFlowResult.getTotalRevenue(), 1.0e-6);
    assertTrue(result.oilProfile.isEmpty());
    assertTrue(result.gasSold);
  }

  @Test
  void oilRevenueIsVolumeTimesPriceAndFollowsTheOilPrice() {
    double revenueAtOneDollar = oilField(1000.0).setPrices(1.0, GAS_PRICE, 0.02).run().cashFlowResult.getTotalRevenue();
    WorkflowResult result = oilField(1000.0).run();

    assertEquals(6 * 5000.0 * 365.25, result.oilProfile.get(2030), 1.0e-3 * 6 * 5000.0 * 365.25);
    assertEquals(total(result.oilProfile) * OIL_PRICE / 1.0e6, result.cashFlowResult.getTotalRevenue(), 1.0e-6);
    assertEquals(OIL_PRICE * revenueAtOneDollar, result.cashFlowResult.getTotalRevenue(), 1.0e-6);
    assertTrue(result.breakevenOilPrice > 0.0 && result.breakevenOilPrice < OIL_PRICE);
    assertEquals(0.0, result.breakevenGasPrice, 0.0);
  }

  @Test
  void associatedGasFollowsTheGasOilRatioAndIsSoldOnlyWhenGasIsExported() {
    WorkflowResult onlyOil = oilField(1000.0).run();
    // 100 Sm3 gas per Sm3 oil
    assertEquals(total(onlyOil.oilProfile) * 0.158987 * 100.0, total(onlyOil.gasProfile),
        1.0e-5 * total(onlyOil.gasProfile));
    assertFalse(onlyOil.gasSold);
    assertTrue(hasNote(onlyOil, "associated gas is not sold"));

    FieldConcept concept = FieldConcept.builder("oil and gas")
        .reservoir(ReservoirInput.blackOil().resourceEstimate(1000.0, "MMbbl").build())
        .wells(WellsInput.builder().producerCount(6).ratePerWell(5000.0, "bbl/d").build())
        .infrastructure(InfrastructureInput.builder().exportType(InfrastructureInput.ExportType.WET_GAS).build())
        .build();
    WorkflowResult both = withTimingAndPrices(new FieldDevelopmentWorkflow("oil and gas", concept)).run();
    assertTrue(both.gasSold);
    assertEquals((total(both.oilProfile) * OIL_PRICE + total(both.gasProfile) * GAS_PRICE) / 1.0e6,
        both.cashFlowResult.getTotalRevenue(), 1.0e-6);
  }

  @Test
  void productionStopsAtTheRecoverableVolume() {
    WorkflowResult gas = gasField(5.0).run();
    assertEquals(0.70 * 5.0e9, total(gas.gasProfile), 1.0);
    assertTrue(gas.gasProfile.size() < 15);
    assertTrue(hasNote(gas, "recoverable gas volume of 3.50 GSm3"));

    WorkflowResult oil = oilField(100.0).run();
    assertEquals(0.45 * 100.0e6, total(oil.oilProfile), 1.0);
  }

  @Test
  void investmentInTheCashFlowEqualsTheEstimate() {
    for (FidelityLevel level : new FidelityLevel[] {FidelityLevel.SCREENING, FidelityLevel.CONCEPTUAL,
        FidelityLevel.DETAILED}) {
      WorkflowResult result = gasField(50.0).setFidelityLevel(level).setMonteCarloIterations(20).run();
      assertEquals(result.economicsReport.getTotalCapexMUSD(), result.cashFlowResult.getTotalCapex(), 1.0e-6);
      assertEquals(16.8e9, total(result.gasProfile), 0.01e9, level.toString());
    }
  }

  @Test
  void investmentSharesAreASetting() {
    WorkflowResult result = gasField(50.0).setInvestmentShares(0.2, 0.5, 0.3).run();
    double estimate = result.economicsReport.getTotalCapexMUSD();
    assertEquals(2027, result.cashFlowResult.getAnnualCashFlows().get(0).getYear());
    assertEquals(0.2 * estimate, result.cashFlowResult.getAnnualCashFlows().get(0).getCapex(), 1.0e-9);
    assertEquals(0.3 * estimate, result.cashFlowResult.getAnnualCashFlows().get(2).getCapex(), 1.0e-9);

    FieldDevelopmentWorkflow workflow = gasField(50.0);
    assertThrows(IllegalArgumentException.class, () -> workflow.setInvestmentShares(1.0, 0.3));
    assertThrows(IllegalArgumentException.class, () -> workflow.setInvestmentShares(1.5, -0.5));
    assertThrows(IllegalArgumentException.class, () -> workflow.setInvestmentShares());
  }

  @Test
  void aFieldWithoutVolumeHasOnlyCostsAndNoBreakevenPrice() {
    WorkflowResult result = gasField(0.0).run();
    assertTrue(result.gasProfile.isEmpty());
    assertEquals(0.0, result.cashFlowResult.getTotalRevenue(), 0.0);
    assertTrue(result.npv < 0.0);
    assertTrue(Double.isNaN(result.breakevenGasPrice));
    assertTrue(hasNote(result, "no production"));
  }

  @Test
  void highBreakevenPriceIsFound() {
    WorkflowResult result = gasField(1.0).run();
    assertTrue(result.breakevenGasPrice > 1.0, "price " + result.breakevenGasPrice);
    assertEquals(0.0, gasField(1.0).setPrices(OIL_PRICE, result.breakevenGasPrice, 0.02).run().npv, 0.1);
  }

  @Test
  void unknownReservoirVolumeIsTold() {
    FieldConcept concept = FieldConcept.builder("gas in barrels")
        .reservoir(ReservoirInput.richGas().resourceEstimate(5.0, "MMbbl").build())
        .wells(WellsInput.builder().producerCount(1).ratePerWell(1.0, "MSm3/d").build()).build();
    WorkflowResult result = withTimingAndPrices(new FieldDevelopmentWorkflow("gas in barrels", concept)).run();
    assertTrue(hasNote(result, "not checked against the reservoir"));
  }

  @Test
  void summaryAndTableShowDailyRatesAndTotals() {
    WorkflowResult gas = gasField(50.0).run();
    assertTrue(gas.getSummary().contains("Peak gas rate: " + String.format("%.2f", 4.0)), gas.getSummary());
    assertTrue(gas.getSummary().contains("Total gas: " + String.format("%.2f", 16.81)), gas.getSummary());
    assertTrue(gas.getProductionTable().contains("| 2030 | " + String.format("%.2f", 4.0) + " | "));

    WorkflowResult oil = oilField(1000.0).run();
    assertTrue(oil.getSummary().contains("bbl/day"), oil.getSummary());
    assertTrue(oil.getSummary().contains("(not sold)"), oil.getSummary());
  }

  /** The example in the skill neqsim-field-development. */
  @Test
  void skillExampleRuns() {
    FieldConcept tieback = FieldConcept.builder("Subsea tie-back")
        .reservoir(ReservoirInput.gasCondensate().resourceEstimate(30.0, "GSm3").recoveryFactor(0.65)
            .reservoirPressure(350.0).reservoirTemperature(95.0).build())
        .wells(WellsInput.builder().producerCount(4).ratePerWell(1.5, "MSm3/d").build())
        .infrastructure(
            InfrastructureInput.builder().processingLocation(InfrastructureInput.ProcessingLocation.HOST_PLATFORM)
                .tiebackLength(25.0).waterDepth(350.0).build())
        .build();
    WorkflowResult result = new FieldDevelopmentWorkflow("Field Name", tieback)
        .setFidelityLevel(FidelityLevel.SCREENING).setCountryCode("NO").setPrices(75.0, 0.30, 0.02)
        .setProductionTiming(2030, 20, 5.0, 0.12).run();
    assertEquals(0.65 * 30.0e9, total(result.gasProfile), 1.0);
    assertTrue(hasNote(result, "Condensate is not included"));

    FieldConcept platform = FieldConcept.builder("New platform").reservoir(tieback.getReservoir())
        .wells(WellsInput.builder().producerCount(6).ratePerWell(1.5, "MSm3/d").build())
        .infrastructure(InfrastructureInput.builder()
            .processingLocation(InfrastructureInput.ProcessingLocation.PLATFORM).waterDepth(350.0).build())
        .build();
    List<FieldDevelopmentWorkflow> cases = new ArrayList<>();
    for (FieldConcept concept : Arrays.asList(tieback, platform)) {
      cases.add(new FieldDevelopmentWorkflow(concept.getName(), concept).setPrices(75.0, 0.30, 0.02)
          .setProductionTiming(2030, 20, 5.0, 0.12));
    }
    String report = FieldDevelopmentWorkflow.generateComparisonReport(cases);
    assertTrue(report.contains("Subsea tie-back") && report.contains("New platform"), report);
  }

  // Reservoir model

  private static SystemInterface gasFluid() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 90.0, 250.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");
    return fluid;
  }

  private static WellSystem gasWell(StreamInterface inlet) {
    WellSystem well = new WellSystem("well", inlet);
    well.setIPRModel(WellSystem.IPRModel.PRODUCTION_INDEX);
    well.setProductionIndex(20.0, "Sm3/day/bar2");
    well.setWellheadPressure(60.0, "bara");
    well.setTubingLength(2500.0, "m");
    well.setTubingDiameter(0.15, "m");
    well.setBottomHoleTemperature(90.0, "C");
    well.setWellheadTemperature(50.0, "C");
    return well;
  }

  private static SimpleReservoir gasReservoir(double poreVolumeM3) {
    SimpleReservoir reservoir = new SimpleReservoir("reservoir");
    reservoir.setReservoirFluid(gasFluid(), poreVolumeM3, 0.0, 0.0);
    return reservoir;
  }

  private static Stream wellStream() {
    Stream stream = new Stream("inflow", gasFluid());
    stream.setFlowRate(1.0, "MSm3/day");
    stream.run();
    return stream;
  }

  private static WorkflowResult runDetailed(SimpleReservoir reservoir, WellSystem well) {
    FieldDevelopmentWorkflow workflow = gasField(50.0).setFidelityLevel(FidelityLevel.DETAILED)
        .setMonteCarloIterations(20).setReservoir(reservoir);
    if (well != null) {
      workflow.addWell(well);
    }
    return workflow.run();
  }

  @Test
  void rateFallsWithTheReservoirPressureAndTheReservoirIsNotChanged() {
    SimpleReservoir reservoir = gasReservoir(2.0e7);
    double inPlace = reservoir.getGasInPlace("Sm3");
    WellSystem well = gasWell(wellStream());
    WorkflowResult result = runDetailed(reservoir, well);

    List<Double> volumes = new ArrayList<Double>(result.gasProfile.values());
    assertEquals(15, volumes.size());
    for (int i = 1; i < volumes.size(); i++) {
      assertTrue(volumes.get(i) < volumes.get(i - 1), "Year " + i);
    }
    assertTrue(total(result.gasProfile) < inPlace);
    assertEquals(total(result.gasProfile) * GAS_PRICE / 1.0e6, result.cashFlowResult.getTotalRevenue(), 1.0e-6);
    assertEquals(250.0, reservoir.getReservoirFluid().getPressure("bara"), 1.0e-6);
    assertEquals(250.0, well.getReservoirPressure("bara"), 1.0e-6);
  }

  @Test
  void aSmallReservoirIsEmptiedAndNotProducedSeveralTimes() {
    SimpleReservoir reservoir = gasReservoir(1.0e6);
    double inPlace = reservoir.getGasInPlace("Sm3");
    WorkflowResult result = runDetailed(reservoir, gasWell(wellStream()));

    // The well needs about 70 bara of the 250 bara in the reservoir, so a little less than 3/4 can be produced
    assertEquals(0.71, total(result.gasProfile) / inPlace, 0.02);
    assertTrue(result.gasProfile.size() < 15);
    assertTrue(hasNote(result, "Production stops"));
  }

  @Test
  void aWellFedByAProducerOfTheReservoirIsCountedOnce() {
    SimpleReservoir connected = gasReservoir(2.0e7);
    StreamInterface producer = connected.addGasProducer("producer");
    producer.setFlowRate(1.0, "MSm3/day");
    producer.run();
    WorkflowResult withProducer = runDetailed(connected, gasWell(producer));
    WorkflowResult withOwnStream = runDetailed(gasReservoir(2.0e7), gasWell(wellStream()));

    assertEquals(total(withOwnStream.gasProfile), total(withProducer.gasProfile),
        1.0e-3 * total(withOwnStream.gasProfile));
    assertFalse(hasNote(withProducer, "have no WellSystem"));
  }

  @Test
  void aProducerWithoutWellKeepsItsRateUntilTheLowPressureLimit() {
    SimpleReservoir reservoir = gasReservoir(2.0e7);
    reservoir.setLowPressureLimit(100.0, "bara");
    reservoir.addGasProducer("producer").setFlowRate(2.0, "MSm3/day");
    WorkflowResult result = runDetailed(reservoir, null);

    assertEquals(2.0e6 * 365.25, result.gasProfile.get(2030), 0.01 * 2.0e6 * 365.25);
    assertTrue(total(result.gasProfile) < reservoir.getGasInPlace("Sm3"));
    assertTrue(hasNote(result, "have no WellSystem"));
    assertTrue(hasNote(result, "low pressure limit of 100 bara"));
  }

  @Test
  void aReservoirWithoutWellsLimitsTheConceptRates() {
    SimpleReservoir reservoir = gasReservoir(2.0e7);
    WorkflowResult result = runDetailed(reservoir, null);
    assertEquals(0.70 * reservoir.getGasInPlace("Sm3"), total(result.gasProfile), 1.0);
  }

  @Test
  void aWellWithSeveralLayersIsRefused() {
    WellSystem well = gasWell(wellStream());
    well.addLayer("upper", wellStream(), 0.5, 250.0, 10.0);
    FieldDevelopmentWorkflow workflow = gasField(50.0).setFidelityLevel(FidelityLevel.DETAILED)
        .setReservoir(gasReservoir(2.0e7)).addWell(well);
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, workflow::run);
    assertTrue(error.getMessage().contains("several layers"));
  }

  @Test
  void oilReservoirGivesOilAndGas() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 90.0, 300.0);
    fluid.addComponent("methane", 0.35);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-heptane", 0.20);
    fluid.addComponent("nC10", 0.40);
    fluid.setMixingRule("classic");
    SimpleReservoir reservoir = new SimpleReservoir("oil reservoir");
    reservoir.setReservoirFluid(fluid, 0.0, 1.0e8, 0.0);
    reservoir.addOilProducer("producer").setFlowRate(1000.0, "Sm3/day");

    WorkflowResult result = oilField(1000.0).setFidelityLevel(FidelityLevel.DETAILED).setMonteCarloIterations(20)
        .setReservoir(reservoir).run();
    assertEquals(1000.0 * 365.25 / 0.158987, result.oilProfile.get(2030), 0.02 * 1000.0 * 365.25 / 0.158987);
    assertTrue(total(result.gasProfile) > 0.0);
    assertEquals(total(result.oilProfile) * OIL_PRICE / 1.0e6, result.cashFlowResult.getTotalRevenue(), 1.0e-6);
  }

  @Test
  void conceptualWellsGiveGasAtStandardConditions() {
    WellSystem well = gasWell(wellStream());
    WorkflowResult result = gasField(50.0).setFidelityLevel(FidelityLevel.CONCEPTUAL).addWell(well).run();
    assertEquals(well.getOperatingFlowRate("Sm3/day") * 365.25, result.gasProfile.get(2030),
        0.01 * result.gasProfile.get(2030));
  }

  @Test
  void monteCarloAndTornadoUseTheSameCashFlow() {
    WorkflowResult result = oilField(1000.0).setFidelityLevel(FidelityLevel.DETAILED).setMonteCarloIterations(500)
        .run();
    assertTrue(result.npvP10 < result.npv && result.npv < result.npvP90);
    assertEquals("Oil Price (USD/bbl)", result.tornadoResult.getItems().get(0).getParameterName());
  }
}
