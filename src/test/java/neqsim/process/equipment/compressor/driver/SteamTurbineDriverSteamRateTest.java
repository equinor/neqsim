package neqsim.process.equipment.compressor.driver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.driver.SteamTurbineDriver.TurbineType;

/**
 * Checks the steam rate of {@link SteamTurbineDriver} against IAPWS-IF97 values from the Python package iapws.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class SteamTurbineDriverSteamRateTest {
  /** Speed used in all cases in RPM. */
  private static final double SPEED = 6000.0;

  /**
   * Creates a 5 MW turbine with 75% design efficiency.
   *
   * @param inletPressure inlet pressure in bara
   * @param inletTemperature inlet temperature in Celsius
   * @param exhaustPressure exhaust pressure in bara
   * @return the turbine
   */
  private static SteamTurbineDriver turbine(double inletPressure, double inletTemperature, double exhaustPressure) {
    SteamTurbineDriver turbine = new SteamTurbineDriver(5000.0, SPEED, 0.75);
    turbine.setInletPressure(inletPressure);
    turbine.setInletTemperature(inletTemperature);
    turbine.setExhaustPressure(exhaustPressure);
    return turbine;
  }

  /** Condensing and back-pressure cases, with wet and superheated exhaust. */
  @Test
  void theoreticalRateAndConsumptionFollowSteamTables() {
    // inlet bara, inlet C, exhaust bara, theoretical kg/kWh, kg/h at 5 MW
    double[][] cases = {{42.0, 400.0, 0.1, 3.3493, 22328.7}, {42.0, 400.0, 5.0, 7.2728, 48485.2},
        {100.0, 500.0, 0.08, 2.7458, 18305.1}, {15.0, 250.0, 3.0, 11.4972, 76647.7},
        {40.0, 400.0, 4.0, 6.8170, 45446.8}, {250.0, 600.0, 0.05, 2.3163, 15442.2},
        {42.0, 400.0, 38.0, 124.2063, 828042.0}};
    for (double[] c : cases) {
      SteamTurbineDriver turbine = turbine(c[0], c[1], c[2]);
      assertEquals(c[3], turbine.getTheoreticalSteamRate(), 1.0e-4 * c[3]);
      assertEquals(c[4], turbine.getSteamConsumption(5000.0, SPEED), 1.0e-4 * c[4]);
      assertEquals(c[4], turbine.getFuelConsumption(5000.0, SPEED), 1.0e-4 * c[4]);
    }
  }

  /** More steam with higher exhaust pressure, less with better efficiency, and 10% steam at no load. */
  @Test
  void consumptionFollowsConditionsAndLoad() {
    double previous = 0.0;
    for (double exhaust = 0.05; exhaust < 40.0; exhaust *= 1.3) {
      double steam = turbine(42.0, 400.0, exhaust).getSteamConsumption(5000.0, SPEED);
      assertTrue(steam > previous, "exhaust " + exhaust);
      previous = steam;
    }
    SteamTurbineDriver turbine = turbine(42.0, 400.0, 5.0);
    double full = turbine.getSteamConsumption(5000.0, SPEED);
    assertEquals(0.55 * full, turbine.getSteamConsumption(2500.0, SPEED), 1.0e-6 * full);
    assertEquals(0.0, turbine.getSteamConsumption(0.0, SPEED), 0.0);
    turbine.setDesignEfficiency(0.80);
    assertEquals(0.75 / 0.80 * full, turbine.getSteamConsumption(5000.0, SPEED), 1.0e-6 * full);
  }

  /** Supplier data replaces the calculated line, and bad data is refused. */
  @Test
  void supplierLineIsUsed() {
    SteamTurbineDriver turbine = turbine(42.0, 400.0, 0.1);
    turbine.setWillansLineParameters(0.5, 4.0);
    assertEquals(22500.0, turbine.getSteamConsumption(5000.0, SPEED), 1.0e-9);
    assertThrows(IllegalArgumentException.class, () -> turbine.setWillansLineParameters(-0.1, 4.0));
    assertThrows(IllegalArgumentException.class, () -> turbine.setWillansLineParameters(0.5, Double.NaN));
  }

  /** The energy balance of the two expansion paths closes with extraction. */
  @Test
  void extractionNeedsMoreInletSteam() {
    SteamTurbineDriver turbine = turbine(42.0, 400.0, 0.1);
    double without = turbine.getSteamConsumption(5000.0, SPEED);
    turbine.setExtractionFlow(2.0);
    assertEquals(without, turbine.getSteamConsumption(5000.0, SPEED), 0.0);
    turbine.setTurbineType(TurbineType.EXTRACTION);
    double inlet = turbine.getSteamConsumption(5000.0, SPEED);
    double dropToExhaust = 3600.0 / turbine.getTheoreticalSteamRate();
    double dropToExtraction = 3600.0 / turbine(42.0, 400.0, 5.0).getTheoreticalSteamRate();
    double power = 0.75 * (7200.0 * dropToExtraction + (inlet - 7200.0) * dropToExhaust) / 3600.0;
    assertEquals(5000.0, power, 1.0e-6);

    turbine.setExtractionFlow(100.0);
    assertThrows(IllegalArgumentException.class, () -> turbine.getSteamConsumption(5000.0, SPEED));
    turbine.setExtractionFlow(2.0);
    turbine.setExtractionPressure(0.1);
    assertThrows(IllegalArgumentException.class, () -> turbine.getSteamConsumption(5000.0, SPEED));
  }

  /** Conditions without an expansion of steam give a message instead of a number. */
  @Test
  void impossibleConditionsAreRefused() {
    double[][] cases = {{5.0, 400.0, 42.0}, {42.0, 400.0, 42.0}, {42.0, 250.0, 0.1}, {40.0, 673.15 + 200.0, 4.0},
        {42.0, 400.0, 0.0}, {42.0, 400.0, -1.0}, {Double.NaN, 400.0, 0.1}, {42.0, Double.NaN, 0.1},
        {42.0, 400.0, Double.NaN}, {2000.0, 600.0, 0.1}};
    for (double[] c : cases) {
      SteamTurbineDriver turbine = turbine(c[0], c[1], c[2]);
      assertThrows(IllegalArgumentException.class, turbine::getTheoreticalSteamRate);
      assertThrows(IllegalArgumentException.class, () -> turbine.getSteamConsumption(5000.0, SPEED));
    }
    SteamTurbineDriver noEfficiency = turbine(42.0, 400.0, 0.1);
    noEfficiency.setDesignEfficiency(0.0);
    assertThrows(IllegalArgumentException.class, () -> noEfficiency.getSteamConsumption(5000.0, SPEED));
  }

  /** The example in OPTIMIZER_PLUGIN_ARCHITECTURE.md gives the numbers in its text. */
  @Test
  void guideExample() {
    SteamTurbineDriver turbine = new SteamTurbineDriver(8000.0, 10000.0, 0.78);
    turbine.setInletPressure(40.0);
    turbine.setInletTemperature(400.0);
    turbine.setExhaustPressure(4.0);
    assertEquals(6.817, turbine.getTheoreticalSteamRate(), 0.001);
    assertEquals(54187.0, turbine.getSteamConsumption(6000.0, turbine.getRatedSpeed()), 1.0);
  }

  /** Saturated steam rounded to one decimal is accepted (253.26 C at 42 bara). */
  @Test
  void saturatedInletIsSteam() {
    double rounded = turbine(42.0, 253.3, 5.0).getTheoreticalSteamRate();
    assertEquals(rounded, turbine(42.0, 253.22, 5.0).getTheoreticalSteamRate(), 1.0e-3 * rounded);
  }
}
