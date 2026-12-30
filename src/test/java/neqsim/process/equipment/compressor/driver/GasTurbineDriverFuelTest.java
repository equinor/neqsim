package neqsim.process.equipment.compressor.driver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbinePerformanceMap;

/**
 * Tests for the fuel of gas turbines at part load, in the driver curve and in the performance map.
 *
 * @author ESOL
 * @version 1.0
 */
class GasTurbineDriverFuelTest {
  /** Rated speed of the default driver, RPM. */
  private static final double SPEED = 7500.0;
  /** Fuel of 30 MW with 38 % efficiency and 50 MJ/kg, kg/hr. */
  private static final double FULL_LOAD_FUEL = 30000.0 * 3600.0 / 50000.0 / 0.38;
  /** Loads with a known heat rate. */
  private static final double[] LOADS = {1.0, 0.75, 0.5, 0.3};
  /** Typical heat rate of an aeroderivative turbine at these loads, relative to full load. */
  private static final double[] HEAT_RATE_FACTORS = {1.0, 1.05, 1.18, 1.45};

  /**
   * Creates a driver of 30 MW with 38 % efficiency.
   *
   * @return the driver
   */
  private static GasTurbineDriver driver() {
    return new GasTurbineDriver(30000.0, 0.38);
  }

  /** Fuel follows the typical heat rates. */
  @Test
  void partLoadFuelFollowsTypicalHeatRates() {
    for (int i = 0; i < LOADS.length; i++) {
      double expected = FULL_LOAD_FUEL * LOADS[i] * HEAT_RATE_FACTORS[i];
      assertEquals(expected, driver().getFuelConsumption(30000.0 * LOADS[i], SPEED), 0.02 * expected,
          "Load " + LOADS[i]);
      assertEquals(3600.0 / 0.38 * HEAT_RATE_FACTORS[i], driver().getHeatRate(SPEED, LOADS[i]), 200.0);
    }
  }

  /** The table in the documentation. */
  @Test
  void documentationTable() {
    double[] fuel = {5684.0, 4547.0, 3411.0, 2501.0};
    double[] efficiency = {0.380, 0.356, 0.317, 0.259};
    for (int i = 0; i < LOADS.length; i++) {
      assertEquals(fuel[i], driver().getFuelConsumption(30000.0 * LOADS[i], SPEED), 0.6);
      assertEquals(efficiency[i], driver().getEfficiency(SPEED, LOADS[i]), 6.0e-4);
    }
  }

  /** More power always needs more fuel, for the driver and for both default maps. */
  @Test
  void fuelRisesWithLoad() {
    GasTurbinePerformanceMap[] maps = {new GasTurbinePerformanceMap(), GasTurbinePerformanceMap.forIndustrial()};
    double lastDriver = 0.0;
    double[] lastMap = new double[maps.length];
    for (double load = 0.01; load <= 1.2; load += 0.01) {
      double fuel = driver().getFuelConsumption(30000.0 * load, SPEED);
      assertTrue(fuel > lastDriver, "Load " + load);
      lastDriver = fuel;
      for (int i = 0; i < maps.length; i++) {
        double mapFuel = load * maps[i].getHeatRate(10000.0, load, 288.15);
        assertTrue(mapFuel > lastMap[i], "Map " + i + " load " + load);
        lastMap[i] = mapFuel;
      }
    }
  }

  /** The curve is relative to the power that is available on a hot day. */
  @Test
  void loadIsRelativeToAvailablePower() {
    GasTurbineDriver hot = driver();
    hot.setAmbientTemperature(35.0);
    double available = hot.getAvailablePower(SPEED);
    assertEquals(25800.0, available, 1.0e-6);
    assertEquals(available * 3600.0 / 50000.0 / 0.38, hot.getFuelConsumption(available, SPEED), 1.0e-6);
    // 32 MW is 107 % of the ISO power, but 124 % of what is available.
    assertTrue(driver().getFuelConsumption(32000.0, SPEED) > 0.0);
    assertThrows(IllegalArgumentException.class, () -> hot.getFuelConsumption(32000.0, SPEED));
  }

  /** A point the turbine can not reach is an error, and a stopped turbine uses no fuel. */
  @Test
  void impossiblePointsAreRefused() {
    GasTurbineDriver driver = driver();
    assertTrue(driver.getFuelConsumption(35999.0, SPEED) > 0.0);
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> driver.getFuelConsumption(36900.0, SPEED));
    assertTrue(error.getMessage().contains("36900") && error.getMessage().contains("30000"), error.getMessage());
    assertThrows(IllegalArgumentException.class, () -> driver.getFuelConsumption(10000.0, 1000.0));
    assertThrows(IllegalArgumentException.class, () -> driver.getFuelConsumption(10000.0, 20000.0));
    assertThrows(IllegalArgumentException.class, () -> driver.getFuelConsumption(Double.NaN, SPEED));
    assertEquals(0.0, driver.getFuelConsumption(0.0, SPEED), 0.0);
    assertEquals(0.0, driver.getFuelConsumption(10000.0, 0.0), 0.0);
    assertEquals(0.0, driver.getEfficiency(SPEED, 1.23), 0.0);
  }

  /** A curve from the user replaces the default, and a curve without efficiency is an error. */
  @Test
  void userCurveIsKept() {
    GasTurbineDriver driver = driver();
    driver.setEfficiencyCurve(0.46, 0.92, -0.38);
    assertEquals(0.38 * (0.46 + 0.46 - 0.095), driver.getEfficiency(SPEED, 0.5), 1.0e-12);
    driver.setEfficiencyCurve(-1.0, 1.0, 0.0);
    assertThrows(IllegalStateException.class, () -> driver.getFuelConsumption(15000.0, SPEED));
  }

  /** The default maps give the typical heat rates, and a polynomial from the user replaces them. */
  @Test
  void performanceMapFollowsTypicalHeatRates() {
    GasTurbinePerformanceMap map = new GasTurbinePerformanceMap();
    GasTurbinePerformanceMap industrial = GasTurbinePerformanceMap.forIndustrial();
    for (int i = 0; i < LOADS.length; i++) {
      double factor = map.getHeatRate(10000.0, LOADS[i], GasTurbinePerformanceMap.T_ISO_K) / 10000.0;
      assertEquals(HEAT_RATE_FACTORS[i], factor, 0.03, "Load " + LOADS[i]);
      double flatter = industrial.getHeatRate(10000.0, LOADS[i], GasTurbinePerformanceMap.T_ISO_K) / 10000.0;
      assertTrue(flatter <= factor && flatter >= 1.0, "Load " + LOADS[i]);
    }
    assertEquals(1.047, industrial.getHeatRate(1.0, 0.75, GasTurbinePerformanceMap.T_ISO_K), 0.001);

    map.setHeatRatePolynomial(2.0, -1.5, 0.5);
    assertEquals(1.375, map.getHeatRate(1.0, 0.5, GasTurbinePerformanceMap.T_ISO_K), 1.0e-12);
  }
}
