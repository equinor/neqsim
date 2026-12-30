package neqsim.process.fielddevelopment.screening;

import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.process.fielddevelopment.screening.GasLiftCalculator.GasLiftResult;
import neqsim.process.fielddevelopment.screening.GasLiftCalculator.ValvePosition;

/**
 * Unit tests for GasLiftCalculator.
 *
 * @author ESOL
 */
class GasLiftCalculatorTest {
  private GasLiftCalculator calculator;

  @BeforeEach
  void setUp() {
    calculator = new GasLiftCalculator();
  }

  @Test
  @DisplayName("Test basic gas lift calculation with default parameters")
  void testBasicCalculation() {
    // Configure calculator
    calculator.setReservoirPressure(250.0, "bara");
    calculator.setReservoirTemperature(85.0, "C");
    calculator.setWellheadPressure(20.0, "bara");
    calculator.setWellDepth(3000.0, "m");
    calculator.setProductivityIndex(5.0);
    calculator.setOilGravity(35.0, "API");
    calculator.setWaterCut(0.3);
    calculator.setFormationGOR(100.0);
    calculator.setInjectionPressure(100.0, "bara");

    // Calculate
    GasLiftResult result = calculator.calculate();

    // Verify result is reasonable
    assertNotNull(result);
    assertTrue(result.optimalGLR > 100.0, "Optimal GLR should be higher than formation GOR");
    assertTrue(result.oilRateAtOptimal > 0, "Production rate should be positive");
    assertTrue(result.injectionRateAtOptimal >= 0, "Injection rate should be non-negative");
    assertTrue(result.compressionPower >= 0, "Compression power should be non-negative");
  }

  @Test
  @DisplayName("Test gas lift increases production above natural flow")
  void testProductionIncrease() {
    calculator.setReservoirPressure(200.0, "bara");
    calculator.setWellheadPressure(15.0, "bara");
    calculator.setWellDepth(2500.0, "m");
    calculator.setProductivityIndex(8.0);
    calculator.setFormationGOR(80.0);

    GasLiftResult result = calculator.calculate();

    // Gas lift should increase production
    assertTrue(result.liftIncrease > 0, "Gas lift should increase production above natural flow");
    assertTrue(result.feasible, "Gas lift should be feasible for this well");
  }

  @Test
  @DisplayName("Test valve position calculation")
  void testValvePositions() {
    calculator.setReservoirPressure(280.0, "bara");
    calculator.setWellheadPressure(20.0, "bara");
    calculator.setWellDepth(3500.0, "m");
    calculator.setInjectionPressure(120.0, "bara");

    GasLiftResult result = calculator.calculate();

    // Should have at least one valve
    assertTrue(result.getValveCount() >= 1, "Should have at least one gas lift valve");

    // Valves should be in ascending depth order
    double prevDepth = 0;
    for (ValvePosition valve : result.valvePositions) {
      assertTrue(valve.depth >= prevDepth, "Valves should be ordered by depth");
      prevDepth = valve.depth;
      // Valve depths should be valid
      assertTrue(valve.depth > 0, "Valve depth should be positive");
      assertTrue(valve.depth <= 3500.0, "Valve depth should not exceed well depth");
    }
  }

  @Test
  @DisplayName("Test performance curve generation")
  void testPerformanceCurve() {
    calculator.setReservoirPressure(220.0, "bara");
    calculator.setWellDepth(2800.0, "m");
    calculator.setFormationGOR(120.0);

    GasLiftResult result = calculator.calculate();

    // Performance curve should have multiple points
    assertTrue(result.performanceCurve.size() > 10, "Performance curve should have many points");

    // First point should be at formation GOR
    double firstGLR = result.performanceCurve.get(0).totalGLR;
    assertEquals(120.0, firstGLR, 1.0, "First point should be at formation GOR");
  }

  @Test
  @DisplayName("Test compression power calculation")
  void testCompressionPower() {
    calculator.setReservoirPressure(250.0, "bara");
    calculator.setWellheadPressure(15.0, "bara");
    calculator.setWellDepth(3000.0, "m");
    calculator.setProductivityIndex(10.0); // Higher PI = more production = more gas needed
    calculator.setCompressorEfficiency(0.75);

    GasLiftResult result = calculator.calculate();

    assertTrue(result.getInjectionRate() > 0.0);
    // Independently convert standard flow to suction volume at equal temperature.
    double standardRate = result.getInjectionRate() * 1e6 / 86400.0;
    double inletRate = standardRate * 1.01325 / 5.0;
    double expectedKw = 1.3 / 0.3 * 500000.0 * inletRate * (Math.pow(100.0 / 5.0, 0.3 / 1.3) - 1.0) / 750.0;
    assertEquals(expectedKw, result.getCompressionPower(), 1e-8);
    calculator.setCompressorSuctionPressure(500.0, "kPa");
    assertEquals(expectedKw, calculator.calculate().getCompressionPower(), 1e-8);
    calculator.setCompressorSuctionPressure(100.0, "bara");
    assertEquals(0.0, calculator.calculate().getCompressionPower());
    calculator.setCompressorSuctionPressure(101.0, "bara");
    assertEquals(0.0, calculator.calculate().getCompressionPower());
    assertThrows(IllegalArgumentException.class, () -> calculator.setCompressorSuctionPressure(0, "bara"));
    assertThrows(IllegalArgumentException.class, () -> calculator.setCompressorSuctionPressure(Double.NaN, "bara"));
  }

  @Test
  @DisplayName("Test unit conversions")
  void testUnitConversions() {
    // Set in different units
    calculator.setReservoirPressure(3625.0, "psia"); // ~250 bara
    calculator.setReservoirTemperature(185.0, "F"); // ~85°C
    calculator.setWellDepth(9843.0, "ft"); // ~3000 m
    calculator.setTubingID(4.0, "in"); // ~0.1 m
    calculator.setOilGravity(35.0, "API");

    GasLiftResult result = calculator.calculate();

    // Should still produce valid result
    assertNotNull(result);
    assertTrue(result.oilRateAtOptimal > 0, "Should calculate positive production");

    GasLiftCalculator equivalentMetricInputs = new GasLiftCalculator();
    equivalentMetricInputs.setReservoirPressure(3625.0 * 0.0689475729317831, "bara");
    equivalentMetricInputs.setReservoirTemperature(85.0, "C");
    equivalentMetricInputs.setWellDepth(9843.0 * 0.3048, "m");
    equivalentMetricInputs.setTubingID(4.0 * 0.0254, "m");
    equivalentMetricInputs.setOilGravity(35.0, "API");

    assertEquals(equivalentMetricInputs.calculate().oilRateAtOptimal, result.oilRateAtOptimal, 1.0e-8);
  }

  @Test
  void supportsAdditionalUnitsAndRejectsUnsupportedUnits() {
    GasLiftCalculator metric = new GasLiftCalculator();
    metric.setReservoirPressure(250.0, "bara").setWellDepth(3000.0, "m");
    calculator.setReservoirPressure(249.0, "barg").setWellDepth(3.0, "km");
    metric.setReservoirPressure(250.01325, "bara");
    assertEquals(metric.calculate().oilRateAtOptimal, calculator.calculate().oilRateAtOptimal, 1.0e-8);
    assertThrows(IllegalArgumentException.class, () -> calculator.setWellDepth(1.0, "invalid"));
    assertThrows(IllegalArgumentException.class, () -> calculator.setReservoirPressure(1.0, "invalid"));
  }

  @Test
  @DisplayName("Test high water cut scenario")
  void testHighWaterCut() {
    calculator.setReservoirPressure(200.0, "bara");
    calculator.setWellDepth(2500.0, "m");
    calculator.setWaterCut(0.80); // 80% water cut

    GasLiftResult result = calculator.calculate();

    // Gas lift should still work but may require more gas
    assertTrue(result.optimalGLR > 0, "Should still calculate optimal GLR");
  }

  @Test
  @DisplayName("Test result toString method")
  void testResultToString() {
    calculator.setReservoirPressure(220.0, "bara");
    calculator.setWellDepth(2800.0, "m");

    GasLiftResult result = calculator.calculate();

    String resultString = result.toString();
    assertNotNull(resultString);
    assertTrue(resultString.contains("Gas Lift Design Result"));
    assertTrue(resultString.contains("Optimal GLR"));
  }

  @Test
  void tooMuchLiftGasLowersTheRate() {
    for (double tubing : new double[] {0.05, 0.1}) {
      GasLiftResult result = new GasLiftCalculator().setTubingID(tubing, "m").calculate();
      double atMaximumGas = result.performanceCurve.get(result.performanceCurve.size() - 1).productionRate;
      assertTrue(atMaximumGas < 0.7 * result.oilRateAtOptimal, "gas friction must reduce the rate");
      assertTrue(result.optimalGLR < 1000.0);
    }
  }

  @Test
  void naturalRateIsTheFirstPointOfTheCurve() {
    GasLiftResult result = calculator.calculate();
    assertEquals(result.performanceCurve.get(0).productionRate, result.naturalFlowRate, 1e-9);
    assertTrue(result.oilRateAtOptimal > result.naturalFlowRate);
  }

  @Test
  void neighbouringPointsAreResolved() {
    GasLiftResult result = calculator.calculate();
    for (int i = 1; i < result.performanceCurve.size(); i++) {
      double change = result.performanceCurve.get(i).productionRate - result.performanceCurve.get(i - 1).productionRate;
      assertTrue(Math.abs(change) > 1e-3, "GLR " + result.performanceCurve.get(i).totalGLR);
    }
  }

  /** A small positive pressure surplus must still give flow below the first scan point. */
  @Test
  void findsNaturalFlowBelowOneScanStep() {
    GasLiftResult result = calculator.setReservoirPressure(282.0, "bara").setFormationGOR(0.0).calculate();
    // At zero GOR the column has the temperature-averaged liquid density and negligible friction.
    double liquidDensity = 0.7 * 850.0 * (1.0 - 0.0005 * 47.5) + 0.3 * 1020.0;
    double staticPressure = 20.0 + liquidDensity * 9.81 * 3000.0 / 1e5;
    assertEquals((282.0 - staticPressure) * 5.0, result.naturalFlowRate, 0.02);
  }

  @Test
  void deadWellHasNoNaturalFlow() {
    GasLiftResult result = calculator.setReservoirPressure(150.0, "bara").setFormationGOR(5.0).calculate();
    assertEquals(0.0, result.naturalFlowRate);
    assertTrue(result.oilRateAtOptimal > 0.0);
  }

  @ParameterizedTest
  @CsvSource({"60.0, 320.0, 0.928", "100.0, 330.0, 0.906", "200.0, 350.0, 0.923"})
  void compressibilityAgreesWithMethane(double pressure, double temperature, double methane) throws Exception {
    // Reference: CoolProp, methane.
    java.lang.reflect.Method method = GasLiftCalculator.class.getDeclaredMethod("calculateZfactor", double.class,
        double.class);
    method.setAccessible(true);
    assertEquals(methane, (double) method.invoke(calculator, pressure, temperature), 0.03 * methane);
  }
}
