package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for emissions calculation utilities.
 */
public class EmissionsCalculatorTest {
  private static final Logger logger = LogManager.getLogger(EmissionsCalculatorTest.class);

  /**
   * The two-argument comparison uses an annual basis, independent of the water rate.
   */
  @Test
  void annualComparisonDoesNotInferOperatingHoursFromWaterVolume() {
    EmissionsCalculator calc = flashGasEmissions();
    double methane = calc.getMethaneEmissionRate("tonnes/year");
    double nmvoc = calc.getNMVOCEmissionRate("tonnes/year");
    double co2 = calc.getCO2EmissionRate("tonnes/year");
    assertEquals(538.100, methane, 0.002);
    for (double rate : new double[] {50.0, 100.0, 250.0, 500.0, 1000.0}) {
      double volume = rate * 8760.0;
      Map<String, Object> result = calc.compareWithConventionalMethod(volume, 10.0);
      assertComparison(result, volume, 10.0, methane, nmvoc, co2);
    }
  }

  /**
   * An explicit month uses 720 hours, and the annual overload is identical to the default.
   */
  @Test
  void explicitPeriodComparisonUsesStreamRatesAndMatchingWaterVolume() {
    EmissionsCalculator calc = flashGasEmissions();
    double volume = 500.0 * 720.0;
    Map<String, Object> month = calc.compareWithConventionalMethod(volume, 10.0, 720.0);
    assertComparison(month, volume, 10.0, calc.getMethaneEmissionRate("kg/hr") * 720.0 / 1000.0,
        calc.getNMVOCEmissionRate("kg/hr") * 720.0 / 1000.0, calc.getCO2EmissionRate("kg/hr") * 720.0 / 1000.0);
    assertEquals(44.227, metric(month, "thermodynamicMethod", "CH4_tonnes"), 0.001);
    assertEquals(50.400, metric(month, "conventionalMethod", "CH4_tonnes"), 1.0e-9);
    assertEquals(calc.compareWithConventionalMethod(500.0 * 8760.0, 10.0),
        calc.compareWithConventionalMethod(500.0 * 8760.0, 10.0, 8760.0));
  }

  /**
   * A zero-length, zero-volume period gives zero totals; invalid hours are rejected.
   */
  @Test
  void comparisonRejectsInvalidOperatingPeriods() {
    EmissionsCalculator calc = flashGasEmissions();
    assertComparison(calc.compareWithConventionalMethod(0.0, 10.0, 0.0), 0.0, 10.0, 0.0, 0.0, 0.0);
    for (double invalid : new double[] {-1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> calc.compareWithConventionalMethod(100.0, 10.0, invalid));
    }
  }

  /**
   * The reported 120 kg/h flash-gas stream, independent of produced-water volume.
   *
   * @return calculated gas emissions
   */
  private static EmissionsCalculator flashGasEmissions() {
    SystemSrkEos gas = new SystemSrkEos(298.15, 1.01325);
    gas.addComponent("methane", 0.72);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.05);
    gas.addComponent("n-butane", 0.02);
    gas.addComponent("CO2", 0.10);
    gas.addComponent("nitrogen", 0.03);
    gas.setMixingRule(2);
    Stream stream = new Stream("flash gas", gas);
    stream.setFlowRate(120.0, "kg/hr");
    stream.run();
    EmissionsCalculator calculator = new EmissionsCalculator(stream);
    calculator.calculate();
    return calculator;
  }

  /**
   * Check both methods and the reported differences on identical period bases.
   *
   * @param result comparison result
   * @param volume water volume in m3
   * @param pressureDrop pressure drop in bar
   * @param methane expected thermodynamic methane tonnes
   * @param nmvoc expected thermodynamic nmVOC tonnes
   * @param co2 expected thermodynamic CO2 tonnes
   */
  private static void assertComparison(Map<String, Object> result, double volume, double pressureDrop, double methane,
      double nmvoc, double co2) {
    double thermoEquivalent = co2 + 28.0 * methane + 2.2 * nmvoc;
    double conventionalMethane = 14.0 * volume * pressureDrop * 1.0e-6;
    double conventionalNmvoc = 3.5 * volume * pressureDrop * 1.0e-6;
    double conventionalEquivalent = 28.0 * conventionalMethane + 2.2 * conventionalNmvoc;
    assertEquals(methane, metric(result, "thermodynamicMethod", "CH4_tonnes"), 1.0e-9);
    assertEquals(nmvoc, metric(result, "thermodynamicMethod", "nmVOC_tonnes"), 1.0e-9);
    assertEquals(co2, metric(result, "thermodynamicMethod", "CO2_tonnes"), 1.0e-9);
    assertEquals(thermoEquivalent, metric(result, "thermodynamicMethod", "CO2eq_tonnes"), 1.0e-8);
    assertEquals(conventionalMethane, metric(result, "conventionalMethod", "CH4_tonnes"), 1.0e-9);
    assertEquals(conventionalNmvoc, metric(result, "conventionalMethod", "nmVOC_tonnes"), 1.0e-9);
    assertEquals(0.0, metric(result, "conventionalMethod", "CO2_tonnes"), 0.0);
    assertEquals(conventionalEquivalent, metric(result, "conventionalMethod", "CO2eq_tonnes"), 1.0e-8);
    assertEquals(co2, metric(result, "differences", "CO2_missed_tonnes"), 1.0e-9);
    if (conventionalMethane > 0.0) {
      assertEquals(100.0 * (conventionalMethane - methane) / conventionalMethane,
          metric(result, "differences", "CH4_difference_percent"), 1.0e-9);
      assertEquals(100.0 * (conventionalEquivalent - thermoEquivalent) / conventionalEquivalent,
          metric(result, "differences", "CO2eq_difference_percent"), 1.0e-9);
    }
  }

  /**
   * Read a numeric metric without an unchecked map cast.
   *
   * @param result comparison map
   * @param section comparison section
   * @param key metric name
   * @return numeric metric
   */
  private static double metric(Map<String, Object> result, String section, String key) {
    return ((Number) ((Map<?, ?>) result.get(section)).get(key)).doubleValue();
  }

  @Test
  void testBasicEmissionsCalculation() {
    // Create a simple gas stream with known composition
    SystemSrkCPAstatoil gasFluid = new SystemSrkCPAstatoil(273.15 + 25.0, 1.01325);
    gasFluid.addComponent("CO2", 0.50);
    gasFluid.addComponent("methane", 0.40);
    gasFluid.addComponent("ethane", 0.08);
    gasFluid.addComponent("propane", 0.02);
    gasFluid.setMixingRule(10);

    Stream gasStream = new Stream("Test Gas", gasFluid);
    gasStream.setFlowRate(100.0, "kg/hr");
    gasStream.run();

    // Calculate emissions
    EmissionsCalculator calc = new EmissionsCalculator(gasStream);
    calc.calculate();

    // Verify total gas rate
    assertEquals(100.0, calc.getTotalGasRate("kg/hr"), 1.0);

    // Verify CO2 equivalent calculation includes all components
    double co2eq = calc.getCO2Equivalents("kg/hr");
    assertTrue(co2eq > 0, "CO2 equivalents should be positive");

    // Verify report generation
    String report = calc.generateReport();
    assertTrue(report.contains("CO2"), "Report should contain CO2");
    assertTrue(report.contains("Methane"), "Report should contain Methane");
  }

  @Test
  void testProducedWaterDegassingSystem() {
    // Create system with Gudrun-like conditions
    ProducedWaterDegassingSystem system = new ProducedWaterDegassingSystem("Test PW System");

    // Configure
    system.setWaterFlowRate(100.0, "m3/hr");
    system.setWaterTemperature(80.0, "C");
    system.setInletPressure(30.0, "bara");
    system.setDegasserPressure(4.0, "bara");
    system.setCFUPressure(1.0, "bara");
    system.setSalinity(10.0, "wt%");

    // Set gas composition (typical Gudrun)
    system.setDissolvedGasComposition(new String[] {"CO2", "methane", "ethane", "propane"},
        new double[] {0.51, 0.44, 0.04, 0.01});

    // Run simulation
    system.run();

    // Get emissions report
    String report = system.getEmissionsReport();
    logger.info(report);

    // Verify emissions are calculated
    double totalCO2 = system.getTotalCO2EmissionRate("kg/hr");
    double totalCH4 = system.getTotalMethaneEmissionRate("kg/hr");
    double totalCO2eq = system.getTotalCO2Equivalents("tonnes/year");

    assertTrue(totalCO2 >= 0, "CO2 emission should be non-negative");
    assertTrue(totalCH4 >= 0, "Methane emission should be non-negative");
    assertTrue(totalCO2eq >= 0, "CO2 equivalents should be non-negative");

    // Verify JSON export works
    Map<String, Object> data = system.toMap();
    assertTrue(data.containsKey("processConditions"));
    assertTrue(data.containsKey("totalEmissions"));
  }

  @Test
  void testEmissionsFromSeparator() {
    // Create fluid representing produced water at separator outlet
    SystemSrkCPAstatoil fluid = new SystemSrkCPAstatoil(273.15 + 80.0, 30.0);
    fluid.addComponent("water", 0.90);
    fluid.addComponent("CO2", 0.03);
    fluid.addComponent("methane", 0.05);
    fluid.addComponent("ethane", 0.02);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    Stream inlet = new Stream("PW Inlet", fluid);
    inlet.setFlowRate(100000.0, "kg/hr");
    inlet.run();

    // Create degasser (flash to lower pressure)
    ThreePhaseSeparator degasser = new ThreePhaseSeparator("Degasser", inlet);
    degasser.run();

    // Calculate emissions from gas outlet
    EmissionsCalculator calc = new EmissionsCalculator(degasser);
    calc.calculate();

    logger.info("\n=== Separator Emissions Test ===");
    logger.info(calc.generateReport());

    // Gas composition should show emissions
    Map<String, Double> composition = calc.getGasCompositionMass();
    assertTrue(composition.size() > 0 || calc.getTotalGasRate("kg/hr") == 0, "Should have composition or no gas");
  }

  @Test
  void testCumulativeTracking() {
    // Create gas stream
    SystemSrkCPAstatoil gasFluid = new SystemSrkCPAstatoil(273.15 + 25.0, 1.01325);
    gasFluid.addComponent("CO2", 0.50);
    gasFluid.addComponent("methane", 0.50);
    gasFluid.setMixingRule(10);

    Stream gasStream = new Stream("Test Gas", gasFluid);
    gasStream.setFlowRate(100.0, "kg/hr");
    gasStream.run();

    EmissionsCalculator calc = new EmissionsCalculator(gasStream);
    calc.calculate();

    // Simulate 24 hours of operation
    for (int hour = 0; hour < 24; hour++) {
      calc.updateCumulative(1.0); // 1 hour time step
    }

    // Verify cumulative tracking
    assertEquals(24.0, calc.getTotalRunTime(), 0.1);
    assertTrue(calc.getCumulativeCO2("kg") > 0, "Cumulative CO2 should be positive");
    assertTrue(calc.getCumulativeMethane("kg") > 0, "Cumulative methane should be positive");

    // Test reset
    calc.resetCumulative();
    assertEquals(0.0, calc.getTotalRunTime(), 0.001);
  }

  @Test
  void testGWMFCalculation() {
    // Create gas stream with known flow rate
    SystemSrkCPAstatoil gasFluid = new SystemSrkCPAstatoil(273.15 + 25.0, 1.01325);
    gasFluid.addComponent("methane", 1.0);
    gasFluid.setMixingRule(10);

    Stream gasStream = new Stream("Test Gas", gasFluid);
    gasStream.setFlowRate(100.0, "kg/hr"); // 100 kg/hr gas
    gasStream.run();

    EmissionsCalculator calc = new EmissionsCalculator(gasStream);
    calc.calculate();

    // Calculate GWMF: 100 kg/hr = 100,000 g/hr
    // For 100 m³/hr water and 10 bar pressure drop
    double gwmf = calc.calculateGWMF(100.0, 10.0);

    // Expected: 100,000 g/hr / 100 m³/hr / 10 bar = 100 g/m³/bar
    assertEquals(100.0, gwmf, 1.0);
  }

  @Test
  void testUnitConversions() {
    SystemSrkCPAstatoil gasFluid = new SystemSrkCPAstatoil(273.15 + 25.0, 1.01325);
    gasFluid.addComponent("CO2", 1.0);
    gasFluid.setMixingRule(10);

    Stream gasStream = new Stream("Test Gas", gasFluid);
    gasStream.setFlowRate(1000.0, "kg/hr"); // 1000 kg/hr = 1 tonne/hr
    gasStream.run();

    EmissionsCalculator calc = new EmissionsCalculator(gasStream);
    calc.calculate();

    // Test unit conversions
    double kghr = calc.getCO2EmissionRate("kg/hr");
    double tonneshr = calc.getCO2EmissionRate("tonnes/hr");
    double tonnesday = calc.getCO2EmissionRate("tonnes/day");
    double tonnesyear = calc.getCO2EmissionRate("tonnes/year");

    assertEquals(kghr / 1000.0, tonneshr, 0.01);
    assertEquals(tonneshr * 24.0, tonnesday, 0.1);
    assertEquals(tonneshr * 8760.0, tonnesyear, 1.0);
  }

  /**
   * Test Norwegian handbook conventional calculation methods.
   */
  @Test
  void testConventionalHandbookMethods() {
    // Norwegian offshore emission handbook values:
    // f_CH4 = 14 g/(m³·bar), f_nmVOC = 3.5 g/(m³·bar)

    // Test case: 100,000 m³/year water, 50 bar pressure drop
    double annualWaterVolume = 100000.0; // m³/year
    double pressureDrop = 50.0; // bar

    // Expected CH4: 14 * 100,000 * 50 = 70,000,000 g = 70 tonnes/year
    double expectedCH4 = 70.0;
    double calculatedCH4 = EmissionsCalculator.calculateConventionalCH4(annualWaterVolume, pressureDrop);
    assertEquals(expectedCH4, calculatedCH4, 0.1, "Conventional CH4 calculation");

    // Expected nmVOC: 3.5 * 100,000 * 50 = 17,500,000 g = 17.5 tonnes/year
    double expectedNMVOC = 17.5;
    double calculatedNMVOC = EmissionsCalculator.calculateConventionalNMVOC(annualWaterVolume, pressureDrop);
    assertEquals(expectedNMVOC, calculatedNMVOC, 0.1, "Conventional nmVOC calculation");

    // Test combined emissions calculation
    Map<String, Double> convEmissions = EmissionsCalculator.calculateConventionalEmissions(annualWaterVolume,
        pressureDrop);
    assertEquals(expectedCH4, convEmissions.get("CH4_tonnes"), 0.1);
    assertEquals(expectedNMVOC, convEmissions.get("nmVOC_tonnes"), 0.1);

    // CO2 equivalents: CH4 * 28 + nmVOC * 2.2
    // = 70 * 28 + 17.5 * 2.2 = 1960 + 38.5 = 1998.5 tonnes/year
    double expectedCO2eq = 1998.5;
    assertEquals(expectedCO2eq, convEmissions.get("CO2eq_tonnes"), 1.0, "Conventional CO2eq calculation");
  }

  /**
   * Test GWR (Gas-to-Water Ratio) calculation methods.
   */
  @Test
  void testGWRCalculation() {
    // Test static GWR calculation from kmol to Sm³
    // 1 kmol = 22.414 Sm³ at standard conditions
    double gasMoles_kmol = 10.0; // kmol
    double waterVolume_m3 = 224.14; // m³
    double gwr = EmissionsCalculator.calculateGWR(gasMoles_kmol, waterVolume_m3);
    // Expected: 10 * 22.414 / 224.14 = 1.0 Sm³/m³
    assertEquals(1.0, gwr, 0.01, "GWR should be calculated correctly from kmol");

    // Test with zero water volume (should return 0.0 not infinity)
    double gwrZero = EmissionsCalculator.calculateGWR(100.0, 0.0);
    assertEquals(0.0, gwrZero, 0.001, "GWR with zero water should return 0");
  }

  /**
   * Test lab comparison reporting with the supported database model.
   */
  @Test
  void testLabComparisonWithDefaultParameters() {
    // Create system
    ProducedWaterDegassingSystem system = new ProducedWaterDegassingSystem("Lab comparison Test");

    // Configure
    system.setWaterFlowRate(100.0, "m3/hr");
    system.setWaterTemperature(80.0, "C");
    system.setInletPressure(65.0, "bara");
    system.setDegasserPressure(4.0, "bara");
    system.setCFUPressure(1.2, "bara");
    system.setSalinity(3.5, "wt%");
    system.setDissolvedGasComposition(new String[] {"CO2", "methane", "ethane", "propane"},
        new double[] {0.50, 0.45, 0.04, 0.01});

    // Use the supported default model; lab input reports deviations without calibration.
    system.setTunedInteractionParameters(false);

    // Set lab validation data
    system.setLabGWR(0.85);

    // Run and check validation
    system.run();

    Map<String, Object> validation = system.getValidationResults();
    assertTrue(validation != null, "Validation results should be available");
    assertTrue(validation.containsKey("GWR"), "Should have GWR results");
    assertTrue(validation.containsKey("passesRegulatoryCriteria"), "Should have pass/fail assessment");
    assertTrue(validation.containsKey("regulatoryTolerancePercent"), "Should have tolerance info");

    // Check GWR details
    @SuppressWarnings("unchecked")
    Map<String, Double> gwrResults = (java.util.Map<String, Double>) validation.get("GWR");
    assertTrue(gwrResults.containsKey("model_Sm3_Sm3"), "Should have model GWR");
    assertTrue(gwrResults.containsKey("lab_Sm3_Sm3"), "Should have lab GWR");
    assertTrue(gwrResults.containsKey("deviation_percent"), "Should have deviation");

    logger.info("Validation results: " + validation);
  }

  /**
   * Test method comparison report generation.
   */
  @Test
  void testMethodComparisonReport() {
    // Create system
    ProducedWaterDegassingSystem system = new ProducedWaterDegassingSystem("Comparison Test");

    // Configure
    system.setWaterFlowRate(100.0, "m3/hr");
    system.setWaterTemperature(80.0, "C");
    system.setInletPressure(65.0, "bara");
    system.setDegasserPressure(4.0, "bara");
    system.setCFUPressure(1.2, "bara");
    system.setCaissonPressure(1.013, "bara");
    system.setSalinity(3.5, "wt%");
    system.setDissolvedGasComposition(new String[] {"CO2", "methane", "ethane", "propane"},
        new double[] {0.50, 0.45, 0.04, 0.01});

    // Run
    system.run();

    // Get comparison report
    String report = system.getMethodComparisonReport();
    logger.info(report);

    // Verify report contains expected sections
    assertTrue(report.contains("METHOD COMPARISON"), "Should have comparison header");
    assertTrue(report.contains("Thermodynamic"), "Should mention thermodynamic method");
    assertTrue(report.contains("Conventional"), "Should mention conventional method");
    assertTrue(report.contains("CO2"), "Should include CO2 data");
    assertTrue(report.contains("Aktivitetsforskriften"), "Should reference Norwegian regulation");
  }
}
