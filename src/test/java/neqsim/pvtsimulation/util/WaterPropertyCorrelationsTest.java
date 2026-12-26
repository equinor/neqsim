package neqsim.pvtsimulation.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests for WaterPropertyCorrelations.
 *
 * <p>
 * All methods use Kelvin and bara as default units.
 * </p>
 */
class WaterPropertyCorrelationsTest {

  // Standard test conditions: 366.48 K (200 F), 206.84 bara (3000 psia), 30000 ppm salinity
  private static final double TEMP_K = 366.48; // 200 F
  private static final double PRESS_BARA = 206.84; // 3000 psia
  private static final double SALINITY_PPM = 30000.0;

  // ========== WATER FVF ==========

  @Test
  void testWaterFVFMcCainReasonableRange() {
    double bw = WaterPropertyCorrelations.waterFVFMcCain(TEMP_K, PRESS_BARA);
    // Bw is typically 1.0 - 1.07 res bbl/STB
    assertTrue(bw > 0.98 && bw < 1.10, "McCain Bw should be 0.98-1.10, got " + bw);
  }

  @Test
  void testWaterFVFMcCainIncreasesWithTemperature() {
    double bw1 = WaterPropertyCorrelations.waterFVFMcCain(330.0, 100.0); // ~134 F
    double bw2 = WaterPropertyCorrelations.waterFVFMcCain(400.0, 100.0); // ~260 F
    assertTrue(bw2 > bw1, "Bw should increase with temperature");
  }

  @Test
  void testWaterFVFOsifReasonableRange() {
    double bw = WaterPropertyCorrelations.waterFVFOsif(TEMP_K, PRESS_BARA, SALINITY_PPM);
    assertTrue(bw > 0.95 && bw < 1.15, "Osif Bw should be 0.95-1.15, got " + bw);
  }

  // ========== WATER VISCOSITY ==========

  @Test
  void testDeadWaterViscosityReasonableRange() {
    double mu = WaterPropertyCorrelations.deadWaterViscosityMcCain(TEMP_K, SALINITY_PPM);
    // Water viscosity at 200 F is around 0.3 - 0.5 cP
    assertTrue(mu > 0.1 && mu < 2.0, "Dead water viscosity should be 0.1-2.0 cP, got " + mu);
  }

  @Test
  void testWaterViscosityDecreasesWithTemperature() {
    double mu1 = WaterPropertyCorrelations.deadWaterViscosityMcCain(330.0, 0.0);
    double mu2 = WaterPropertyCorrelations.deadWaterViscosityMcCain(400.0, 0.0);
    assertTrue(mu2 < mu1, "Viscosity should decrease with temperature");
  }

  @Test
  void testWaterViscosityWithPressure() {
    double mu = WaterPropertyCorrelations.waterViscosityMcCain(TEMP_K, PRESS_BARA, SALINITY_PPM);
    double muDead = WaterPropertyCorrelations.deadWaterViscosityMcCain(TEMP_K, SALINITY_PPM);
    // Pressure correction makes viscosity slightly higher
    assertTrue(mu >= muDead * 0.95, "Live water viscosity should be near dead viscosity");
  }

  // ========== WATER COMPRESSIBILITY ==========

  @Test
  void testWaterCompressibilityReasonableRange() {
    double cw = WaterPropertyCorrelations.waterCompressibilityMcCain(TEMP_K, PRESS_BARA, SALINITY_PPM);
    // Water compressibility is small, ~3-5e-5 1/psia => ~4-7e-4 1/bara
    assertTrue(cw > 0.0 && cw < 0.01, "Water compressibility should be small positive, got " + cw);
  }

  // ========== BRINE DENSITY ==========

  @Test
  void testBrineDensityReasonableRange() {
    double rho = WaterPropertyCorrelations.brineDensityBatzleWang(TEMP_K, PRESS_BARA, 0.03);
    // Brine density at 200 F, 3000 psia, 3 wt% salt: ~1000 - 1100 kg/m3
    assertTrue(rho > 900 && rho < 1200, "Brine density should be 900-1200 kg/m3, got " + rho);
  }

  @Test
  void testWaterDensityLessThanBrine() {
    double rhoW = WaterPropertyCorrelations.waterDensity(TEMP_K, PRESS_BARA);
    double rhoB = WaterPropertyCorrelations.brineDensityBatzleWang(TEMP_K, PRESS_BARA, 0.05);
    assertTrue(rhoB > rhoW, "Brine should be denser than pure water");
  }

  @Test
  void testWaterDensityReasonableRange() {
    double rho = WaterPropertyCorrelations.waterDensity(TEMP_K, PRESS_BARA);
    assertTrue(rho > 800 && rho < 1200, "Water density should be 800-1200 kg/m3, got " + rho);
  }

  // ========== SOLUTION GAS-WATER RATIO ==========

  @Test
  void testSolutionGasWaterRatioPositive() {
    double rsw = WaterPropertyCorrelations.solutionGasWaterRatioCulberson(TEMP_K, PRESS_BARA, SALINITY_PPM);
    assertTrue(rsw > 0, "Rsw should be positive at reservoir conditions, got " + rsw);
  }

  @Test
  void testSolutionGasWaterRatioIncreasesWithPressure() {
    double rsw1 = WaterPropertyCorrelations.solutionGasWaterRatioCulberson(TEMP_K, 34.47, 0.0); // ~500
    // psia
    double rsw2 = WaterPropertyCorrelations.solutionGasWaterRatioCulberson(TEMP_K, PRESS_BARA, 0.0); // ~3000
    // psia
    assertTrue(rsw2 > rsw1, "Rsw should increase with pressure");
  }

  // ========== SURFACE TENSION ==========

  @Test
  void testSurfaceTensionReasonableRange() {
    double sigma = WaterPropertyCorrelations.waterGasSurfaceTension(TEMP_K, PRESS_BARA);
    // Water-gas IFT typically 20-75 dyne/cm
    assertTrue(sigma > 5 && sigma < 80, "Surface tension should be 5-80 dyne/cm, got " + sigma);
  }

  @Test
  void testSurfaceTensionDecreasesWithTemperature() {
    double s1 = WaterPropertyCorrelations.waterGasSurfaceTension(310.0, 20.0);
    double s2 = WaterPropertyCorrelations.waterGasSurfaceTension(420.0, 20.0);
    assertTrue(s2 < s1, "Surface tension should decrease with temperature");
  }

  // ========== SUMMARY ==========

  @Test
  void testWaterPropertiesSummaryContainsAllKeys() {
    Map<String, Double> summary = WaterPropertyCorrelations.waterPropertiesSummary(TEMP_K, PRESS_BARA, SALINITY_PPM);

    assertTrue(summary.containsKey("temperature_K"));
    assertTrue(summary.containsKey("pressure_bara"));
    assertTrue(summary.containsKey("salinity_ppm"));
    assertTrue(summary.containsKey("Bw_McCain_resBblPerSTB"));
    assertTrue(summary.containsKey("muW_cP"));
    assertTrue(summary.containsKey("cw_invBara"));
    assertTrue(summary.containsKey("rhoW_kgPerM3"));
    assertTrue(summary.containsKey("Rsw_Sm3PerSm3"));
    assertTrue(summary.containsKey("sigma_wg_dynePerCm"));

    assertEquals(TEMP_K, summary.get("temperature_K"), 1e-6);
    assertEquals(PRESS_BARA, summary.get("pressure_bara"), 1e-6);
  }

  // ========== COMPARISON WITH REFERENCE DATA ==========

  @Test
  void testPureWaterAgreesWithIapws() {
    // Temperature (K), pressure (bara), then IAPWS-95 from CoolProp 8.1.0: volume relative to water at 60 F and 1 atm, and
    // compressibility (1/bara)
    double[][] states = {{333.15, 100.0, 1.0117, 4.33e-5}, {366.15, 345.0, 1.0210, 4.31e-5},
        {423.15, 500.0, 1.0597, 5.05e-5}};
    for (double[] state : states) {
      assertEquals(state[2], WaterPropertyCorrelations.waterFVFOsif(state[0], state[1], 0.0), 0.01 * state[2]);
      assertEquals(state[3], WaterPropertyCorrelations.waterCompressibilityMcCain(state[0], state[1], 0.0),
          0.09 * state[3]);
    }
  }

  @Test
  void testDeadWaterViscosityAgreesWithIapwsFromColdToHot() {
    // Temperature (C) and IAPWS viscosity (cP) close to the lowest pressure where the water is liquid
    double[][] states = {{5.0, 1.518}, {20.0, 1.002}, {37.0, 0.691}, {60.0, 0.466}, {93.0, 0.304}, {150.0, 0.183},
        {200.0, 0.135}};
    for (double[] state : states) {
      assertEquals(state[1], WaterPropertyCorrelations.deadWaterViscosityMcCain(state[0] + 273.15, 0.0),
          0.10 * state[1]);
    }
  }

  @Test
  void testDeadWaterViscosityIsContinuousAtLowerCorrelationLimit() {
    double limitK = (100.0 + 459.67) * 5.0 / 9.0;
    for (double salinity : new double[] {0.0, 100000.0}) {
      double below = WaterPropertyCorrelations.deadWaterViscosityMcCain(limitK - 1.0e-6, salinity);
      double above = WaterPropertyCorrelations.deadWaterViscosityMcCain(limitK + 1.0e-6, salinity);
      assertEquals(above, below, 1.0e-6);
    }
  }

  @Test
  void testSurfaceTensionAgreesWithIapwsAtLowPressure() {
    assertEquals(70.2, WaterPropertyCorrelations.waterGasSurfaceTension(310.15, 1.01325), 0.7);
    assertEquals(60.3, WaterPropertyCorrelations.waterGasSurfaceTension(366.15, 1.01325), 0.7);
    double lowPressure = WaterPropertyCorrelations.waterGasSurfaceTension(366.15, 20.0);
    double highPressure = WaterPropertyCorrelations.waterGasSurfaceTension(366.15, 300.0);
    assertTrue(highPressure < lowPressure, "Surface tension should decrease with pressure");
    assertEquals(1.0, WaterPropertyCorrelations.waterGasSurfaceTension(420.0, 5000.0), 1.0e-12);
  }

  @Test
  void testSolutionGasWaterRatioWithPressureTermAndSalt() {
    assertEquals(7.9, WaterPropertyCorrelations.solutionGasWaterRatioCulberson(423.15, 600.0, 0.0), 0.05);
    assertEquals(0.51, WaterPropertyCorrelations.solutionGasWaterRatioCulberson(333.15, 100.0, 250000.0), 0.01);
  }

  @Test
  void testSaltLowersGasContentAndCompressibility() {
    for (double temperature = 280.0; temperature <= 440.0; temperature += 20.0) {
      for (double pressure = 1.0; pressure <= 701.0; pressure += 50.0) {
        double previousGas = Double.POSITIVE_INFINITY;
        double previousCompressibility = Double.POSITIVE_INFINITY;
        for (double salinity = 0.0; salinity <= 250000.0; salinity += 50000.0) {
          double gas = WaterPropertyCorrelations.solutionGasWaterRatioCulberson(temperature, pressure, salinity);
          double compressibility = WaterPropertyCorrelations.waterCompressibilityMcCain(temperature, pressure,
              salinity);
          String state = temperature + " K, " + pressure + " bara, " + salinity + " ppm";
          assertTrue(gas >= 0.0 && gas < previousGas, "Gas content at " + state + ": " + gas);
          assertTrue(compressibility > 0.0 && compressibility < previousCompressibility,
              "Compressibility at " + state + ": " + compressibility);
          previousGas = gas;
          previousCompressibility = compressibility;
        }
      }
    }
  }

  @Test
  void testSummaryUsesSalinityForDensity() {
    Map<String, Double> summary = WaterPropertyCorrelations.waterPropertiesSummary(TEMP_K, PRESS_BARA, 100000.0);
    assertEquals(WaterPropertyCorrelations.brineDensityBatzleWang(TEMP_K, PRESS_BARA, 0.10),
        summary.get("rhoW_kgPerM3"), 1.0e-9);
  }

  @Test
  void testInvalidInputIsRejected() {
    assertThrows(IllegalArgumentException.class,
        () -> WaterPropertyCorrelations.waterFVFOsif(Double.NaN, PRESS_BARA, 0.0));
    assertThrows(IllegalArgumentException.class,
        () -> WaterPropertyCorrelations.waterCompressibilityMcCain(TEMP_K, -1.0, 0.0));
    assertThrows(IllegalArgumentException.class,
        () -> WaterPropertyCorrelations.solutionGasWaterRatioCulberson(TEMP_K, PRESS_BARA, -1.0));
    assertThrows(IllegalArgumentException.class,
        () -> WaterPropertyCorrelations.waterGasSurfaceTension(0.0, PRESS_BARA));
    assertThrows(IllegalArgumentException.class,
        () -> WaterPropertyCorrelations.deadWaterViscosityMcCain(250.0, 0.0));
  }
}
