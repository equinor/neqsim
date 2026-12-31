package neqsim.process.corrosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Tests the phase, the water limit and the use of a fluid in {@link DensePhaseCO2Corrosion}.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class DensePhaseCO2CorrosionTest extends neqsim.NeqSimTest {

  /**
   * Checks CO2 with water.
   *
   * @param temperature temperature in C
   * @param pressure pressure in bara
   * @param phase phase of pure CO2, from the reference vapour pressure
   * @param limit water limit in ppmv from a flash with excess water
   * @param water water content in ppmv
   * @param freeWater true when liquid water is expected
   */
  @ParameterizedTest
  @CsvSource({"4, 35, Gas, 396, 450, true", "10, 20, Gas, 796, 900, true", "-20, 30, Liquid, 1245, 100, false",
      "25, 52, Gas, 1111, 1500, true", "30, 60, Gas, 1386, 450, false", "25, 100, Dense liquid, 3127, 200, false"})
  void waterLimitFollowsPressureAndTemperature(double temperature, double pressure, String phase, double limit,
      double water, boolean freeWater) {
    DensePhaseCO2Corrosion check = new DensePhaseCO2Corrosion();
    check.setTemperatureC(temperature);
    check.setPressureBara(pressure);
    check.setWaterContentPpmv(water);
    check.evaluate();
    assertEquals(phase, check.getCo2PhaseState());
    assertEquals(limit, check.getWaterSolubilityLimitPpmv(), 0.05 * limit);
    assertEquals(freeWater, check.isFreeWaterRisk());
    assertEquals(!freeWater, "Low".equals(check.getRiskLevel()));
    assertTrue(check.getWaterLimitSource().contains("CPA"));
  }

  @Test
  void targetIsNeverAboveTheSpecification() {
    DensePhaseCO2Corrosion check = new DensePhaseCO2Corrosion();
    check.evaluate();
    assertTrue(check.getRecommendation().contains("below 500 ppmv (specification)"), check.getRecommendation());
  }

  @Test
  void fluidGivesConditionsAndComposition() {
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 10.0, 30.0);
    fluid.addComponent("CO2", 0.985);
    fluid.addComponent("water", 0.01);
    fluid.addComponent("H2S", 0.005);
    fluid.setMixingRule(10);
    DensePhaseCO2Corrosion check = new DensePhaseCO2Corrosion();
    check.setO2ContentPpmv(80.0);
    check.setFluid(fluid);
    check.evaluate();
    assertTrue(check.isFreeWaterRisk());
    assertNotEquals("Low", check.getRiskLevel());
    assertEquals("Gas", check.getCo2PhaseState());
    assertEquals(10000.0, check.getWaterSolubilityLimitPpmv() - check.getWaterMarginPpmv(), 1e-6);
    assertTrue(check.getImpurityIssues().toString().contains("H2S: 5000"), check.getImpurityIssues().toString());
    assertTrue(!check.getImpurityIssues().toString().contains("O2: 80"), "oxygen is not in the fluid");

    // A later setter wins over the fluid.
    check.setWaterContentPpmv(100.0);
    check.evaluate();
    assertEquals(100.0, check.getWaterSolubilityLimitPpmv() - check.getWaterMarginPpmv(), 1e-6);
    assertTrue(!check.isFreeWaterRisk());
  }
}
