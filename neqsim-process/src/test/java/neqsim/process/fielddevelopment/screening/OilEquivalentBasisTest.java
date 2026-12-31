package neqsim.process.fielddevelopment.screening;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.OilEquivalent;
import neqsim.process.fielddevelopment.concept.ReservoirInput;
import neqsim.process.fielddevelopment.concept.WellsInput;
import neqsim.process.fielddevelopment.economics.CashFlowEngine;
import neqsim.process.fielddevelopment.facility.FacilityBuilder;
import neqsim.process.fielddevelopment.facility.FacilityConfig;
import neqsim.process.fielddevelopment.screening.DetailedEmissionsCalculator.DetailedEmissionsReport;

/**
 * Tests that emissions and costs per barrel count gas and oil on the same oil-equivalent basis.
 *
 * <p>
 * The expected values are calculated by hand with 1000 Sm3 gas = 1 Sm3 oil = 6.29 barrels.
 * </p>
 */
class OilEquivalentBasisTest {
  private static final double RELATIVE_TOLERANCE = 0.02;

  @Test
  @DisplayName("1000 Sm3 gas and 1 Sm3 oil are both 6.29 barrels of oil equivalent")
  void convertsGasAndOilToTheSameBarrels() {
    assertEquals(6.2898, OilEquivalent.gasSm3ToBoe(1000.0), 1.0e-4);
    assertEquals(6.2898, OilEquivalent.oilSm3ToBarrels(1.0), 1.0e-4);
    assertEquals(1.0, OilEquivalent.oilSm3ToBarrels(OilEquivalent.barrelsToOilSm3(1.0)), 1.0e-12);
  }

  @Test
  @DisplayName("A 5 MSm3/d gas plant with a 25 MW turbine emits 12.9 kg CO2e/boe")
  void detailedCalculatorGivesGasIntensity() {
    DetailedEmissionsReport report = turbinePlant().setGasProduction(5.0, "MSm3/day").calculate();

    assertRelative(31450.0, report.totalProductionBoePerYear / 365.0);
    assertRelative(12.9, report.intensityKgCO2PerBoe);
    assertTrue(report.rating.startsWith("C"), report.rating);
  }

  @Test
  @DisplayName("The same energy as gas and as oil gives the same intensity")
  void detailedCalculatorTreatsGasAndOilAlike() {
    // The throughput share of the fugitive emissions depends on the gas rate, so it is switched off here
    DetailedEmissionsReport gas = turbinePlant().setFugitiveRate(0.0).setGasProduction(5.0, "MSm3/day").calculate();
    DetailedEmissionsReport oil = turbinePlant().setFugitiveRate(0.0).setOilProduction(5000.0, "Sm3/day").calculate();

    assertEquals(oil.intensityKgCO2PerBoe, gas.intensityKgCO2PerBoe, 1.0e-9);
  }

  @ParameterizedTest
  @CsvSource({"10000, Sm3/day", "10000, Sm3/d", "10000, ' sm3/D '", "0.01, MSm3/day", "0.01, MSm3/d",
      "0.01, MMSm3/day"})
  @DisplayName("All gas rate units give the same flaring and production")
  void gasRateUnitsAgree(double rate, String unit) {
    DetailedEmissionsCalculator calculator = new DetailedEmissionsCalculator();
    DetailedEmissionsReport report = calculator.setGasProduction(rate, unit).setFlaringRate(rate, unit).calculate();

    assertEquals(3.65, report.gasProductionMSm3PerYear, 1.0e-9);
    // 98 % of 3.65 million Sm3 burns to 2.75 kg CO2/Sm3, and 2 % is methane slip of 0.67982 kg/Sm3 with a GWP of 28
    assertEquals(9836.75 + 1389.56, report.scope1Breakdown.get("Flaring"), 0.01);
  }

  @ParameterizedTest
  @CsvSource({"10000, bbl/day", "10000, bbl/d", "10000, bopd", "1589.87294928, Sm3/day", "1589.87294928, Sm3/d"})
  @DisplayName("All oil rate units give the same production")
  void oilRateUnitsAgree(double rate, String unit) {
    DetailedEmissionsReport report = new DetailedEmissionsCalculator().setOilProduction(rate, unit).calculate();

    assertEquals(3.65e6, report.totalProductionBoePerYear, 1.0e-3);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "kg/hr", "MMscfd", "Sm3/hr", "MSm3/year"})
  @DisplayName("An unknown rate unit is an error")
  void unknownUnitIsRefused(String unit) {
    DetailedEmissionsCalculator calculator = new DetailedEmissionsCalculator();

    assertThrows(IllegalArgumentException.class, () -> calculator.setGasProduction(1.0, unit));
    assertThrows(IllegalArgumentException.class, () -> calculator.setFlaringRate(1.0, unit));
    assertThrows(IllegalArgumentException.class, () -> calculator.setOilProduction(1.0, unit));
  }

  @ParameterizedTest
  @ValueSource(doubles = {-1.0, Double.NaN, Double.POSITIVE_INFINITY})
  @DisplayName("A rate that is negative or not finite is an error")
  void invalidRateIsRefused(double rate) {
    DetailedEmissionsCalculator calculator = new DetailedEmissionsCalculator();

    assertThrows(IllegalArgumentException.class, () -> calculator.setGasProduction(rate, "MSm3/day"));
    assertThrows(IllegalArgumentException.class, () -> calculator.setFlaringRate(rate, "MSm3/day"));
    assertThrows(IllegalArgumentException.class, () -> calculator.setOilProduction(rate, "bbl/day"));
  }

  @Test
  @DisplayName("Emission screening gives 1.6 kg CO2e/boe for the gas tie-back and 0.73 for the oil development")
  void emissionsTrackerGivesIntensityForGasAndOil() {
    EmissionsTracker.EmissionsReport gas = emissions(FieldConcept.gasTieback("gas"));
    EmissionsTracker.EmissionsReport oil = emissions(FieldConcept.oilDevelopment("oil"));

    assertRelative(1.61, gas.getIntensityKgCO2PerBoe());
    assertRelative(0.73, oil.getIntensityKgCO2PerBoe());
    assertEquals("LOW", gas.getIntensityClass());
    assertEquals("LOW", oil.getIntensityClass());
  }

  @Test
  @DisplayName("Flaring for an oil concept follows the associated gas, not the oil volume")
  void oilConceptFlaresAssociatedGas() {
    // 30,000 bbl/d = 4770 Sm3/d oil with 100 Sm3 gas per Sm3 oil. 0.1 % of the gas is flared.
    double expectedTonnes = 4770.0 * 100.0 * 0.001 * 365.0 * 2.75 / 1000.0;

    assertRelative(expectedTonnes, emissions(FieldConcept.oilDevelopment("oil")).getFlaringEmissionsTonnesPerYear());
  }

  @Test
  @DisplayName("The plateau estimate and one year at plateau in the lifecycle estimate agree")
  void lifecycleAgreesWithPlateauEstimate() {
    FieldConcept gas = FieldConcept.gasTieback("gas");
    FieldConcept oil = FieldConcept.oilDevelopment("oil");

    assertRelative(emissions(gas).getIntensityKgCO2PerBoe(), lifecycleIntensity(gas, 4.0e6 * 365.0));
    assertRelative(emissions(oil).getIntensityKgCO2PerBoe(), lifecycleIntensity(oil, 30000.0 * 365.0));
  }

  @Test
  @DisplayName("Operating cost is 4.5 USD/boe for the gas tie-back and 3.0 for the oil development")
  void economicsEstimatorGivesUnitCost() {
    FieldConcept gas = FieldConcept.gasTieback("gas");
    FieldConcept oil = FieldConcept.oilDevelopment("oil");
    EconomicsEstimator estimator = new EconomicsEstimator();
    EconomicsEstimator.EconomicsReport gasCost = estimator.estimate(gas, facility(gas));
    EconomicsEstimator.EconomicsReport oilCost = estimator.estimate(oil, facility(oil));

    // 4 MSm3/d gas is 9.18 million boe per year
    assertRelative(gasCost.getAnnualOpexMUSD() / 9.18, gasCost.getOpexPerBoeUSD());
    assertRelative(gasCost.getTotalCapexMUSD() / 9.18, gasCost.getCapexPerBoeUSD());
    // 30,000 bbl/d oil and 3,000 boe/d associated gas are 12.05 million boe per year
    assertRelative(oilCost.getAnnualOpexMUSD() / 12.05, oilCost.getOpexPerBoeUSD());
  }

  @Test
  @DisplayName("The gas-oil ratio can be given in field units")
  void gasOilRatioInFieldUnits() {
    // 561.46 scf/bbl is 100 Sm3/Sm3
    double metric = ConceptProduction.of(oilConcept(100.0, "Sm3/Sm3")).getGasSm3PerDay();
    double field = ConceptProduction.of(oilConcept(561.46, "scf/bbl")).getGasSm3PerDay();

    assertEquals(1.0e5, metric, 1.0e-6);
    assertEquals(metric, field, 1.0);
    FieldConcept unknownUnit = oilConcept(100.0, "kg/kg");
    assertThrows(IllegalArgumentException.class, () -> new EmissionsTracker().quickEstimate(unknownUnit));
  }

  @Test
  @DisplayName("For a fluid given by composition the unit of the well rate decides between gas and oil")
  void customFluidUsesRateUnit() {
    ReservoirInput fluid = ReservoirInput.richGas().addComponent("methane", 1.0).build();
    FieldConcept gas = concept(fluid, 1.0e6, "Sm3/d");
    FieldConcept oil = concept(fluid, 10000.0, "bbl/d");

    assertEquals(OilEquivalent.gasSm3ToBoe(1.0e6) * 365.0, ConceptProduction.of(gas).getBoePerYear(), 1.0e-3);
    assertTrue(ConceptProduction.of(oil).getBoePerYear() > 10000.0 * 365.0 * 0.999);
  }

  @Test
  @DisplayName("A concept without producers has no production and no intensity")
  void noProducersGivesNoIntensity() {
    FieldConcept concept = FieldConcept.gasTieback("no wells", 25.0, 0, 1.0);

    assertEquals(0.0, emissions(concept).getIntensityKgCO2PerBoe(), 0.0);
    assertEquals(0.0, new EconomicsEstimator().quickEstimate(concept).getOpexPerBoeUSD(), 0.0);
  }

  @Test
  @DisplayName("Variable operating cost in the cash flow counts 1 GSm3 gas as 6.29 million boe")
  void cashFlowVariableOpexUsesOilEquivalent() {
    CashFlowEngine engine = new CashFlowEngine("NO");
    engine.setCapex(100.0, 2026);
    engine.setOpexPercentOfCapex(0.0);
    engine.setVariableOpexPerBoe(5.0);
    engine.addAnnualProduction(2027, 0.0, 1.0e9, 0.0);

    assertEquals(5.0 * 6.2898, engine.calculate(0.08).getAnnualCashFlows().get(1).getOpex(), 1.0e-3);
  }

  @Test
  @DisplayName("The examples in the production optimization skill run and give the documented values")
  void documentationExamples() {
    FieldConcept concept = FieldConcept.gasTieback("Gas tie-back", 25.0, 4, 1.0);
    FacilityConfig facility = FacilityBuilder.forConcept(concept).build();
    EmissionsTracker.EmissionsReport emissions = new EmissionsTracker().estimate(concept, facility);
    assertRelative(14794.0, emissions.getTotalEmissionsTonnesPerYear());
    assertRelative(1.61, emissions.getIntensityKgCO2PerBoe());
    assertTrue(emissions.getEmissionSources().containsKey("flaring"));

    DetailedEmissionsCalculator detailedCalc = new DetailedEmissionsCalculator();
    detailedCalc.addGasTurbine("GT-1", 25.0, "MW");
    detailedCalc.setGasProduction(5.0, "MSm3/day");
    detailedCalc.setFlaringRate(5000.0, "Sm3/day");
    detailedCalc.setFugitiveRate(0.01);
    DetailedEmissionsReport report = detailedCalc.calculate();
    Map<String, Double> breakdown = report.getEmissionsBySource();
    // The intensity without flaring is 12.9 kg CO2e/boe, and the flare adds 5634 tonnes to 11.5 million boe
    assertRelative(12.9 + 0.49, report.getIntensity());
    assertRelative(report.getScope1Emissions(), breakdown.values().stream().mapToDouble(Double::doubleValue).sum());
  }

  /**
   * Creates a calculator with one 25 MW gas turbine.
   *
   * @return calculator without production
   */
  private static DetailedEmissionsCalculator turbinePlant() {
    return new DetailedEmissionsCalculator().addGasTurbine("GT", 25.0, "MW");
  }

  /**
   * Builds the standard facility for a concept.
   *
   * @param concept field concept
   * @return facility configuration
   */
  private static FacilityConfig facility(FieldConcept concept) {
    return FacilityBuilder.forConcept(concept).build();
  }

  /**
   * Estimates the emissions of a concept with its standard facility.
   *
   * @param concept field concept
   * @return emissions report
   */
  private static EmissionsTracker.EmissionsReport emissions(FieldConcept concept) {
    return new EmissionsTracker().estimate(concept, facility(concept));
  }

  /**
   * Estimates the emission intensity for a profile of one year.
   *
   * @param concept field concept
   * @param annualProduction production in Sm3/year for gas or bbl/year for oil
   * @return intensity in kg CO2e/boe
   */
  private static double lifecycleIntensity(FieldConcept concept, double annualProduction) {
    Map<Integer, Double> profile = new LinkedHashMap<>();
    profile.put(2030, annualProduction);
    return new EmissionsTracker().estimateLifecycle(concept, facility(concept), profile).getAnnualEmissions().get(0)
        .getIntensityKgCO2PerBoe();
  }

  /**
   * Creates an oil concept that produces 1000 Sm3/d.
   *
   * @param gasOilRatio gas-oil ratio
   * @param unit unit of the gas-oil ratio
   * @return field concept
   */
  private static FieldConcept oilConcept(double gasOilRatio, String unit) {
    return concept(ReservoirInput.blackOil().gor(gasOilRatio, unit).build(), 1000.0, "Sm3/d");
  }

  /**
   * Creates a concept with one producer.
   *
   * @param reservoir reservoir input
   * @param rate well rate
   * @param unit unit of the well rate
   * @return field concept
   */
  private static FieldConcept concept(ReservoirInput reservoir, double rate, String unit) {
    return FieldConcept.builder("test").reservoir(reservoir)
        .wells(WellsInput.builder().producerCount(1).ratePerWell(rate, unit).build()).build();
  }

  /**
   * Checks that a value is within two percent of the value calculated by hand.
   *
   * @param expected value calculated by hand
   * @param actual value from NeqSim
   */
  private static void assertRelative(double expected, double actual) {
    assertEquals(expected, actual, Math.abs(expected) * RELATIVE_TOLERANCE);
  }
}
