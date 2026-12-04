package neqsim.process.safety.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** Independent hand calculation and fail-closed limits for cylinder crossflow convection. */
class PipeExternalConvectionTest extends neqsim.NeqSimTest {

  /** Verifies the published algebra at one dimensionless hand-calculation point. */
  @Test
  void crossflowPointMatchesIndependentChurchillBernsteinCalculation() {
    double reynolds = 1000.0;
    double prandtl = 1.0;
    double expectedNusselt = 0.3
        + 0.62 * Math.sqrt(reynolds) * Math.cbrt(prandtl)
            / Math.pow(1.0 + Math.pow(0.4 / prandtl, 2.0 / 3.0), 0.25)
            * Math.pow(1.0 + Math.pow(reynolds / 282000.0, 5.0 / 8.0), 4.0 / 5.0);
    PipeExternalConvection.Result result = PipeExternalConvection.churchillBernsteinCrossflow(1.0, 1.0, 1.0,
        0.001, 1.0, 1000.0, 300.0);
    assertEquals(reynolds, result.getReynoldsNumber(), 1.0e-12);
    assertEquals(prandtl, result.getPrandtlNumber(), 1.0e-12);
    assertEquals(expectedNusselt, result.getNusseltNumber(), 1.0e-12);
    assertEquals(expectedNusselt, result.getHeatTransferCoefficientWPerM2K(), 1.0e-12);
    assertEquals(300.0, result.getPropertyEvaluationTemperatureK(), 0.0);
  }

  /** Verifies explicit input and correlation-envelope rejection. */
  @Test
  void invalidInputsAndUnqualifiedRangesFailClosed() {
    assertThrows(IllegalArgumentException.class, () -> PipeExternalConvection.churchillBernsteinCrossflow(1.0, 0.0,
        1.0, 0.001, 1.0, 1000.0, 300.0));
    assertThrows(UnsupportedOperationException.class, () -> PipeExternalConvection.churchillBernsteinCrossflow(1.0,
        1.0e-5, 0.01, 1.0, 1.0, 1000.0, 300.0));
    assertThrows(UnsupportedOperationException.class, () -> PipeExternalConvection.churchillBernsteinCrossflow(100.0,
        100.0, 10.0, 1.0e-5, 0.03, 1000.0, 300.0));
    assertThrows(UnsupportedOperationException.class, () -> PipeExternalConvection.churchillBernsteinCrossflow(1.0,
        1.0, 1.0, 1.0e-6, 1.0, 1000.0, 300.0));
  }
}
