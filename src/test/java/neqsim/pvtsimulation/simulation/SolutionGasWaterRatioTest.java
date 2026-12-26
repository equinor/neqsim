package neqsim.pvtsimulation.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Test class for SolutionGasWaterRatio (Rsw) calculations.
 */
public class SolutionGasWaterRatioTest {
  private SystemInterface gasSystem;

  @BeforeEach
  void setUp() {
    // Create a typical reservoir gas system
    gasSystem = new SystemSrkCPAstatoil(373.15, 200.0);
    gasSystem.addComponent("methane", 0.85);
    gasSystem.addComponent("ethane", 0.08);
    gasSystem.addComponent("propane", 0.04);
    gasSystem.addComponent("CO2", 0.03);
    gasSystem.setMixingRule(10);
  }

  @Test
  void testConstructor() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);
    assertNotNull(rswCalc);
    assertNotNull(rswCalc.getThermoSystem());
  }

  @Test
  void testSetCalculationMethod() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);

    rswCalc.setCalculationMethod(SolutionGasWaterRatio.CalculationMethod.MCCAIN);
    assertEquals(SolutionGasWaterRatio.CalculationMethod.MCCAIN, rswCalc.getCalculationMethod());

    rswCalc.setCalculationMethod(SolutionGasWaterRatio.CalculationMethod.SOREIDE_WHITSON);
    assertEquals(SolutionGasWaterRatio.CalculationMethod.SOREIDE_WHITSON, rswCalc.getCalculationMethod());

    rswCalc.setCalculationMethod(SolutionGasWaterRatio.CalculationMethod.ELECTROLYTE_CPA);
    assertEquals(SolutionGasWaterRatio.CalculationMethod.ELECTROLYTE_CPA, rswCalc.getCalculationMethod());
  }

  @Test
  void testSetCalculationMethodByString() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);

    rswCalc.setCalculationMethod("McCain");
    assertEquals(SolutionGasWaterRatio.CalculationMethod.MCCAIN, rswCalc.getCalculationMethod());

    rswCalc.setCalculationMethod("Culberson-McKetta");
    assertEquals(SolutionGasWaterRatio.CalculationMethod.MCCAIN, rswCalc.getCalculationMethod());

    rswCalc.setCalculationMethod("Soreide-Whitson");
    assertEquals(SolutionGasWaterRatio.CalculationMethod.SOREIDE_WHITSON, rswCalc.getCalculationMethod());

    rswCalc.setCalculationMethod("Electrolyte-CPA");
    assertEquals(SolutionGasWaterRatio.CalculationMethod.ELECTROLYTE_CPA, rswCalc.getCalculationMethod());
  }

  @Test
  void testSetSalinityUnits() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);

    // Test molality
    rswCalc.setSalinity(0.6, "molal");
    assertEquals(0.6, rswCalc.getSalinity(), 1e-10);

    // Test wt%
    rswCalc.setSalinity(3.5, "wt%");
    // 3.5 wt% NaCl ≈ 0.62 molal
    assertTrue(rswCalc.getSalinity() > 0.5 && rswCalc.getSalinity() < 0.7);

    // Test ppm
    rswCalc.setSalinity(35000, "ppm");
    // 35000 ppm ≈ 0.6 molal
    assertTrue(rswCalc.getSalinity() > 0.5 && rswCalc.getSalinity() < 0.7);
  }

  @Test
  void testInvalidMethodName() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);
    assertThrows(IllegalArgumentException.class, () -> rswCalc.setCalculationMethod("InvalidMethod"));
  }

  /** Invalid brine and pressure inputs must not produce plausible solubility values. */
  @Test
  void rejectsInvalidBrineAndFlashInputs() {
    SolutionGasWaterRatio calculator = new SolutionGasWaterRatio(gasSystem);
    calculator.setSalinity(1.0);
    assertThrows(IllegalArgumentException.class, () -> calculator.setSalinity(100.0, "wt%"));
    assertThrows(IllegalArgumentException.class, () -> calculator.setSalinity(-1.0, "ppm"));
    assertThrows(IllegalArgumentException.class, () -> calculator.setSalinity(Double.NaN));
    assertEquals(1.0, calculator.getSalinity(), 0.0);
    assertThrows(IllegalArgumentException.class, () -> calculator.calculateRsw(298.15, 0.0));
    assertThrows(IllegalArgumentException.class, () -> calculator.calculateRsw(Double.POSITIVE_INFINITY, 50.0));
  }

  @Test
  void testInvalidSalinityUnit() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);
    assertThrows(IllegalArgumentException.class, () -> rswCalc.setSalinity(1.0, "invalid"));
  }

  @Test
  void testMcCainCorrelationPureWater() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);
    rswCalc.setCalculationMethod(SolutionGasWaterRatio.CalculationMethod.MCCAIN);
    rswCalc.setSalinity(0.0); // Pure water

    double[] temps = {373.15}; // 100°C
    double[] pres = {100.0}; // 100 bara
    rswCalc.setTemperaturesAndPressures(temps, pres);
    rswCalc.runCalc();

    double[] rsw = rswCalc.getRsw();
    assertNotNull(rsw);
    assertEquals(1, rsw.length);

    // Rsw should be positive for methane-water system at these conditions
    assertTrue(rsw[0] > 0, "Rsw should be positive");
    // McCain correlation typically gives Rsw in range 0.5-5 Sm3/Sm3 at these conditions
    assertTrue(rsw[0] < 10, "Rsw should be reasonable (< 10 Sm3/Sm3)");
  }

  @Test
  void testMcCainCorrelationWithSalinity() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);
    rswCalc.setCalculationMethod(SolutionGasWaterRatio.CalculationMethod.MCCAIN);

    double[] temps = {373.15}; // 100°C
    double[] pres = {100.0}; // 100 bara

    // Calculate for pure water
    rswCalc.setSalinity(0.0);
    rswCalc.setTemperaturesAndPressures(temps, pres);
    rswCalc.runCalc();
    double rswPure = rswCalc.getRsw(0);

    // Calculate for saline water (3.5 wt% NaCl)
    rswCalc.setSalinity(3.5, "wt%");
    rswCalc.runCalc();
    double rswSaline = rswCalc.getRsw(0);

    // Salinity should reduce gas solubility (salting-out effect)
    assertTrue(rswSaline < rswPure, "Salinity should reduce Rsw (salting-out effect)");
  }

  @Test
  void testRswIncreaseWithPressure() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);
    rswCalc.setCalculationMethod(SolutionGasWaterRatio.CalculationMethod.MCCAIN);
    rswCalc.setSalinity(0.0);

    double[] temps = {373.15, 373.15, 373.15};
    double[] pres = {50.0, 100.0, 200.0};
    rswCalc.setTemperaturesAndPressures(temps, pres);
    rswCalc.runCalc();

    double[] rsw = rswCalc.getRsw();
    // Rsw should increase with pressure
    assertTrue(rsw[1] > rsw[0], "Rsw should increase with pressure");
    assertTrue(rsw[2] > rsw[1], "Rsw should increase with pressure");
  }

  @Test
  void testSoreideWhitsonMethod() {
    // Create a gas system matching the Søreide-Whitson system requirements
    SystemInterface simpleGas = new SystemSrkCPAstatoil(323.15, 100.0);
    simpleGas.addComponent("methane", 0.90);
    simpleGas.addComponent("CO2", 0.05);
    simpleGas.addComponent("ethane", 0.05);
    simpleGas.setMixingRule(10);

    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(simpleGas);
    rswCalc.setCalculationMethod(SolutionGasWaterRatio.CalculationMethod.SOREIDE_WHITSON);
    rswCalc.setSalinity(0.0);

    double[] temps = {323.15}; // 50°C
    double[] pres = {50.0}; // 50 bara
    rswCalc.setTemperaturesAndPressures(temps, pres);
    rswCalc.runCalc();

    double[] rsw = rswCalc.getRsw();
    assertNotNull(rsw);
    assertEquals(1, rsw.length);
    // Rsw should be non-negative
    assertTrue(rsw[0] >= 0, "Rsw should be non-negative");
  }

  @Test
  void testElectrolyteCPAMethodPureWater() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);
    rswCalc.setCalculationMethod(SolutionGasWaterRatio.CalculationMethod.ELECTROLYTE_CPA);
    rswCalc.setSalinity(0.0); // Pure water uses regular CPA

    double[] temps = {323.15}; // 50°C
    double[] pres = {50.0}; // 50 bara
    rswCalc.setTemperaturesAndPressures(temps, pres);
    rswCalc.runCalc();

    double[] rsw = rswCalc.getRsw();
    assertNotNull(rsw);
    assertEquals(1, rsw.length);
    // Rsw should be non-negative
    assertTrue(rsw[0] >= 0, "Rsw should be non-negative");
  }

  @Test
  void testMismatchedArrayLengths() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);

    double[] temps = {373.15, 373.15};
    double[] pres = {100.0};

    assertThrows(IllegalArgumentException.class, () -> rswCalc.setTemperaturesAndPressures(temps, pres));
  }

  @Test
  void testNullMethodName() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);
    assertThrows(IllegalArgumentException.class, () -> rswCalc.setCalculationMethod((String) null));
  }

  @Test
  void testNullSalinityUnit() {
    SolutionGasWaterRatio rswCalc = new SolutionGasWaterRatio(gasSystem);
    assertThrows(IllegalArgumentException.class, () -> rswCalc.setSalinity(1.0, null));
  }

  /**
   * Compares dissolved methane with PHREEQC and phreeqc.dat, from the table in NeqSim-Colab issue 764.
   *
   * @param temperature temperature in C
   * @param pressure pressure in bara
   * @param fresh reference in fresh water in Sm3/Sm3
   * @param one reference with 1 mol/kg NaCl
   * @param four reference with 4 mol/kg NaCl
   */
  @ParameterizedTest
  @CsvSource({"25, 50, 1.54, 1.22, 0.61", "71.1, 100, 1.78, 1.41, 0.71", "100, 200, 3.11, 2.47, 1.24"})
  void dissolvedMethaneAndSaltEffect(double temperature, double pressure, double fresh, double one, double four) {
    SolutionGasWaterRatio calculator = new SolutionGasWaterRatio(gas(new double[] {1.0, 0.0, 0.0}));
    for (SolutionGasWaterRatio.CalculationMethod method : SolutionGasWaterRatio.CalculationMethod.values()) {
      calculator.setCalculationMethod(method);
      calculator.setSalinity(0.0);
      double pure = calculator.calculateRsw(temperature + 273.15, pressure);
      assertEquals(fresh, pure, 0.17 * fresh, method.name());
      calculator.setSalinity(1.0);
      double brine = calculator.calculateRsw(temperature + 273.15, pressure);
      assertTrue(brine < pure, method.name());
      if (method != SolutionGasWaterRatio.CalculationMethod.ELECTROLYTE_CPA) {
        assertEquals(one / fresh, brine / pure, 0.07, method.name());
        calculator.setSalinity(4.0);
        assertEquals(four / fresh, calculator.calculateRsw(temperature + 273.15, pressure) / pure, 0.11, method.name());
      }
    }
  }

  /**
   * Makes a gas, with or without water.
   *
   * @param moles moles of methane, CO2 and water
   * @return the fluid
   */
  private static SystemInterface gas(double[] moles) {
    SystemInterface fluid = new SystemSrkCPAstatoil(323.15, 100.0);
    String[] names = {"methane", "CO2", "water"};
    for (int i = 0; i < names.length; i++) {
      if (moles[i] > 0.0) {
        fluid.addComponent(names[i], moles[i]);
      }
    }
    fluid.setMixingRule(10);
    return fluid;
  }

  @Test
  void mcCainIsOnlyForMethane() {
    SolutionGasWaterRatio calculator = new SolutionGasWaterRatio(gas(new double[] {0.0, 1.0, 0.0}));
    calculator.setCalculationMethod(SolutionGasWaterRatio.CalculationMethod.MCCAIN);
    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
        () -> calculator.calculateRsw(323.15, 100.0));
    assertTrue(refused.getMessage().contains("is for methane"), refused.getMessage());
  }

  @Test
  void waterInTheSourceFluidDoesNotChangeTheAnswer() {
    for (SolutionGasWaterRatio.CalculationMethod method : new SolutionGasWaterRatio.CalculationMethod[] {
        SolutionGasWaterRatio.CalculationMethod.SOREIDE_WHITSON,
        SolutionGasWaterRatio.CalculationMethod.ELECTROLYTE_CPA}) {
      SolutionGasWaterRatio dry = new SolutionGasWaterRatio(gas(new double[] {0.0, 1.0, 0.0}));
      SolutionGasWaterRatio wet = new SolutionGasWaterRatio(gas(new double[] {0.0, 1.0, 10.0}));
      dry.setCalculationMethod(method);
      wet.setCalculationMethod(method);
      double expected = dry.calculateRsw(323.15, 100.0);
      // PHREEQC in the issue: 27 Sm3/Sm3 for CO2 at 50 C and 100 bara. The wet fluid gave 11.9.
      assertEquals(27.0, expected, 0.15 * 27.0, method.name());
      assertEquals(expected, wet.calculateRsw(323.15, 100.0), 1.0e-6 * expected, method.name());
    }
  }
}
