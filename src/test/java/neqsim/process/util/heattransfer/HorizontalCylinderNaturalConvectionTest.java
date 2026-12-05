package neqsim.process.util.heattransfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/** Tests the explicit-property horizontal-cylinder natural-convection receipt. */
class HorizontalCylinderNaturalConvectionTest {
  @Test
  void matchesIndependentChurchillChuCalculation() {
    HorizontalCylinderNaturalConvection.Inputs inputs = HorizontalCylinderNaturalConvection.fixedProperties(1.184,
        1.849e-5, 0.0263, 1007.0, 1.0 / 300.0, 0.1143, 300.0);
    HorizontalCylinderNaturalConvection.Result result = inputs.evaluate(350.0, 300.0);
    double viscosity = 1.849e-5 / 1.184;
    double diffusivity = 0.0263 / (1.184 * 1007.0);
    double expectedRayleigh = 9.80665 * (1.0 / 300.0) * 50.0 * Math.pow(0.1143, 3) / (viscosity * diffusivity);
    double expectedNusselt = Math.pow(0.60 + 0.387 * Math.pow(expectedRayleigh, 1.0 / 6.0)
        / Math.pow(1.0 + Math.pow(0.559 / inputs.getPrandtlNumber(), 9.0 / 16.0), 8.0 / 27.0), 2.0);
    assertEquals(expectedRayleigh, result.getRayleighNumber(), expectedRayleigh * 1e-12);
    assertEquals(expectedNusselt, result.getNusseltNumber(), 1e-12);
    assertEquals(expectedNusselt * 0.0263 / 0.1143, result.getHeatTransferCoefficientWPerM2K(), 1e-12);
  }

  @Test
  void respondsToLiveWallTemperatureAndPreservesZeroFluxLimit() {
    HorizontalCylinderNaturalConvection.Inputs inputs = HorizontalCylinderNaturalConvection.fixedProperties(1.184,
        1.849e-5, 0.0263, 1007.0, 1.0 / 300.0, 0.1143, 300.0);
    HorizontalCylinderNaturalConvection.Result equal = inputs.evaluate(300.0, 300.0);
    HorizontalCylinderNaturalConvection.Result warm = inputs.evaluate(350.0, 300.0);
    assertEquals(0.0, equal.getRayleighNumber(), 0.0);
    assertTrue(warm.getHeatTransferCoefficientWPerM2K() > equal.getHeatTransferCoefficientWPerM2K());
    assertEquals(0.0,
        equal.getHeatTransferCoefficientWPerM2K() * (equal.getAmbientTemperatureK() - equal.getSurfaceTemperatureK()),
        0.0);
  }

  @Test
  void failsClosedOutsidePropertyAndRayleighEnvelope() {
    assertThrows(UnsupportedOperationException.class,
        () -> HorizontalCylinderNaturalConvection.fixedProperties(1.0, 1e-5, 10.0, 10.0, 0.003, 0.1, 300.0));
    HorizontalCylinderNaturalConvection.Inputs inputs = HorizontalCylinderNaturalConvection.fixedProperties(1000.0,
        1e-3, 0.6, 4200.0, 0.01, 10.0, 300.0);
    assertThrows(UnsupportedOperationException.class, () -> inputs.evaluate(1000.0, 300.0));
    assertThrows(IllegalArgumentException.class,
        () -> HorizontalCylinderNaturalConvection.fixedProperties(Double.NaN, 1e-5, 0.03, 1000.0, 0.003, 0.1,
            300.0));
  }
}
