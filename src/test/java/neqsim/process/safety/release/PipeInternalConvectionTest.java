package neqsim.process.safety.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Independent hand calculations and fail-closed limits for smooth-tube internal convection. */
class PipeInternalConvectionTest extends neqsim.NeqSimTest {

  @Test
  void laminarLimitUsesConstantWallTemperatureNusseltNumber() {
    PipeInternalConvection.Result result =
        PipeInternalConvection.smoothCircularTube(1.0, 1.0, 1.0, 0.001, 1.0, 1000.0);
    assertEquals(1000.0, result.getReynoldsNumber(), 1.0e-12);
    assertEquals(1.0, result.getPrandtlNumber(), 1.0e-12);
    assertEquals(3.66, result.getNusseltNumber(), 0.0);
    assertEquals(3.66, result.getHeatTransferCoefficientWPerM2K(), 0.0);
    assertEquals(PipeInternalConvection.Regime.LAMINAR, result.getRegime());
  }

  @Test
  void turbulentPointMatchesIndependentGnielinskiCalculation() {
    double reynolds = 100000.0;
    double prandtl = 1.0;
    double friction = Math.pow(0.79 * Math.log(reynolds) - 1.64, -2.0);
    double expectedNusselt = friction / 8.0 * (reynolds - 1000.0);
    PipeInternalConvection.Result result =
        PipeInternalConvection.smoothCircularTube(10.0, 3.0, 0.1, 3.0e-5, 0.03, 1000.0);
    assertEquals(reynolds, result.getReynoldsNumber(), 1.0e-9);
    assertEquals(prandtl, result.getPrandtlNumber(), 1.0e-12);
    assertEquals(expectedNusselt, result.getNusseltNumber(), 1.0e-12);
    assertEquals(expectedNusselt * 0.03 / 0.1, result.getHeatTransferCoefficientWPerM2K(), 1.0e-12);
    assertEquals(PipeInternalConvection.Regime.TURBULENT, result.getRegime());
  }

  @Test
  void transitionIsContinuousAndMonotone() {
    PipeInternalConvection.Result low =
        PipeInternalConvection.smoothCircularTube(1.0, 2.3, 1.0, 0.001, 1.0, 1000.0);
    PipeInternalConvection.Result middle =
        PipeInternalConvection.smoothCircularTube(1.0, 2.65, 1.0, 0.001, 1.0, 1000.0);
    PipeInternalConvection.Result high =
        PipeInternalConvection.smoothCircularTube(1.0, 3.0, 1.0, 0.001, 1.0, 1000.0);
    assertEquals(3.66, low.getNusseltNumber(), 0.0);
    assertTrue(middle.getNusseltNumber() > low.getNusseltNumber());
    assertTrue(high.getNusseltNumber() > middle.getNusseltNumber());
    assertEquals(PipeInternalConvection.Regime.TRANSITIONAL, middle.getRegime());
    assertEquals(PipeInternalConvection.Regime.TURBULENT, high.getRegime());
  }

  @Test
  void invalidPropertiesAndUnqualifiedRangesFailClosed() {
    assertThrows(IllegalArgumentException.class,
        () -> PipeInternalConvection.smoothCircularTube(0.0, 1.0, 0.1, 1.0e-5, 0.03, 1000.0));
    assertThrows(UnsupportedOperationException.class,
        () -> PipeInternalConvection.smoothCircularTube(100.0, 100.0, 1.0, 1.0e-5, 0.03, 1000.0));
    assertThrows(UnsupportedOperationException.class,
        () -> PipeInternalConvection.smoothCircularTube(1.0, 1.0, 0.1, 1.0e-3, 1.0, 100.0));
  }
}
