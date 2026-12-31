package neqsim.process.fielddevelopment.screening;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.ReservoirInput;
import neqsim.process.fielddevelopment.concept.WellsInput;
import neqsim.process.fielddevelopment.screening.DetailedEmissionsCalculator.DetailedEmissionsReport;

/**
 * Tests that emission screening converts gas volumes to mass with densities at 15 &deg;C, the temperature of Sm3.
 *
 * <p>
 * The expected values are calculated by hand from p M / (Z R T) at 101325 Pa and 288.15 K with the compression factors
 * of ISO 6976:2016: 1.8719 kg/Sm3 for CO2 and 0.67982 kg/Sm3 for methane. The former densities, 1.98 and 0.7 kg/Sm3,
 * are 5.8 % and 3.0 % higher and are outside the tolerance.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
class EmissionsStandardVolumeTest {
  private static final double CO2_KG_PER_SM3 = 1.8719;
  private static final double METHANE_KG_PER_SM3 = 0.67982;
  private static final double METHANE_GWP = 28.0;
  private static final double DAYS_PER_YEAR = 365.0;
  private static final double RELATIVE_TOLERANCE = 1.0e-4;

  @Test
  @DisplayName("Venting the 2 % CO2 of 5 MSm3/d gas gives 68,323 t/year")
  void producedCO2VentingUsesDensityAt15C() {
    DetailedEmissionsReport report = new DetailedEmissionsCalculator().setGasProduction(5.0, "MSm3/day")
        .setProducedCO2(2.0, true).calculate();

    assertRelative(68323.0, report.emissionsBySource.get("Produced CO2 venting"));
    assertRelative(68323.0, report.scope1Breakdown.get("Venting"));
  }

  @Test
  @DisplayName("CO2 that is injected again, or a gas without CO2, gives no CO2 venting")
  void reinjectedOrAbsentCO2IsNotCounted() {
    DetailedEmissionsReport reinjected = new DetailedEmissionsCalculator().setGasProduction(5.0, "MSm3/day")
        .setProducedCO2(2.0, false).calculate();
    DetailedEmissionsReport noCO2 = new DetailedEmissionsCalculator().setGasProduction(5.0, "MSm3/day")
        .setProducedCO2(0.0, true).calculate();

    assertFalse(reinjected.emissionsBySource.containsKey("Produced CO2 venting"));
    assertFalse(noCO2.emissionsBySource.containsKey("Produced CO2 venting"));
    assertEquals(0.0, reinjected.scope1Breakdown.get("Venting"), 0.0);
    assertEquals(0.0, noCO2.scope1Breakdown.get("Venting"), 0.0);
  }

  @Test
  @DisplayName("Cold vents and tank breathing use the methane density at 15 C")
  void methaneVentsUseDensityAt15C() {
    DetailedEmissionsReport report = new DetailedEmissionsCalculator().setColdVentingRate(0.1)
        .setTankBreathingRate(500.0).calculate();

    assertRelative(methaneCO2eTonnesPerYear(1.0e5), report.emissionsBySource.get("Cold venting"));
    // 80 % of the tank vapour is counted as methane
    assertRelative(methaneCO2eTonnesPerYear(0.8 * 500.0), report.emissionsBySource.get("Tank breathing"));
  }

  @Test
  @DisplayName("Fugitive emissions use the methane density at 15 C")
  void fugitiveMethaneUsesDensityAt15C() {
    DetailedEmissionsReport report = new DetailedEmissionsCalculator().setGasProduction(5.0, "MSm3/day")
        .setFugitiveRate(0.5).calculate();

    assertRelative(methaneCO2eTonnesPerYear(5.0e6 * 0.005), report.emissionsBySource.get("Fugitive emissions"));
  }

  @Test
  @DisplayName("Methane slip through the flare uses the methane density at 15 C, and all sources add up to scope 1")
  void flareSlipUsesDensityAt15C() {
    double flaredSm3PerDay = 20000.0;
    DetailedEmissionsReport report = new DetailedEmissionsCalculator().setFlaringRate(flaredSm3PerDay, "Sm3/day")
        .setFlareEfficiency(0.98).calculate();

    assertRelative(methaneCO2eTonnesPerYear(0.02 * flaredSm3PerDay),
        report.emissionsBySource.get("Flare (methane slip)"));
    // The combustion factor, 2.75 kg CO2 per Sm3 flare gas, is a separate input that the densities do not change
    assertRelative(0.98 * flaredSm3PerDay * DAYS_PER_YEAR * 2.75 / 1000.0,
        report.emissionsBySource.get("Flare (combustion)"));
    assertEquals(report.getScope1Emissions(), sum(report.getEmissionsBySource()), 1.0e-9);
  }

  @Test
  @DisplayName("EmissionsTracker uses the same densities for vented CO2 and fugitive methane, also over the lifecycle")
  void emissionsTrackerUsesDensitiesAt15C() {
    double gasSm3PerDay = 1.0e6;
    double co2Percent = 5.0;
    ReservoirInput reservoir = ReservoirInput.leanGas().co2Percent(co2Percent).build();
    FieldConcept concept = FieldConcept.builder("CO2 removal").reservoir(reservoir)
        .wells(WellsInput.builder().producerCount(1).ratePerWell(gasSm3PerDay, "Sm3/d").build()).build();
    EmissionsTracker tracker = new EmissionsTracker();
    EmissionsTracker.EmissionsReport report = tracker.quickEstimate(concept);
    Map<Integer, Double> profile = new LinkedHashMap<>();
    profile.put(2030, gasSm3PerDay * DAYS_PER_YEAR);

    double ventedCO2 = gasSm3PerDay * co2Percent / 100.0 * DAYS_PER_YEAR * CO2_KG_PER_SM3 / 1000.0;
    assertRelative(ventedCO2, report.getVentedCO2TonnesPerYear());
    assertRelative(methaneCO2eTonnesPerYear(gasSm3PerDay * 1.0e-4), report.getFugitiveEmissionsTonnesPerYear());
    assertRelative(ventedCO2,
        tracker.estimateLifecycle(concept, null, profile).getAnnualEmissions().get(0).getVentedCo2Tonnes());
  }

  /**
   * Calculates the CO2 equivalents of a methane release by hand.
   *
   * @param sm3PerDay methane release in Sm3/day
   * @return tonnes of CO2 equivalents per year
   */
  private static double methaneCO2eTonnesPerYear(double sm3PerDay) {
    return sm3PerDay * DAYS_PER_YEAR * METHANE_KG_PER_SM3 / 1000.0 * METHANE_GWP;
  }

  /**
   * Adds the values of a breakdown.
   *
   * @param breakdown emissions by source
   * @return sum of all sources
   */
  private static double sum(Map<String, Double> breakdown) {
    return breakdown.values().stream().mapToDouble(Double::doubleValue).sum();
  }

  /**
   * Checks that a value agrees with the hand calculation to 0.01 %.
   *
   * @param expected value calculated by hand
   * @param actual value from NeqSim
   */
  private static void assertRelative(double expected, double actual) {
    assertEquals(expected, actual, Math.abs(expected) * RELATIVE_TOLERANCE);
  }
}
