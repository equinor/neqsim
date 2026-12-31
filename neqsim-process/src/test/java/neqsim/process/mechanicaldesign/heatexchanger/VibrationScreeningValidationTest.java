package neqsim.process.mechanicaldesign.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import neqsim.process.mechanicaldesign.heatexchanger.VibrationAnalysis.VibrationResult;

/**
 * Rejects vacuous PASS outcomes while preserving the reported tube bundle correlations.
 *
 * @author NeqSim
 * @version 1.0
 */
class VibrationScreeningValidationTest {
  private static final double[] VALID = {0.01905, 0.01575, 0.610, 0.0238, 2.0e11, 7850.0, 2.5, 25.0, 750.0, 0.889,
      400.0, 0.03};
  private static final String[] NAMES = {"tubeOD", "tubeID", "unsupportedSpan", "tubePitch", "tubeMaterialE",
      "tubeDensity", "crossflowVelocity", "shellFluidDensity", "tubeFluidDensity", "shellID", "sonicVelocity",
      "dampingRatio"};

  /**
   * Executes screening with one altered input.
   *
   * @param index changed argument
   * @param value replacement value
   * @return result
   */
  private static VibrationResult screen(int index, double value) {
    double[] data = VALID.clone();
    if (index >= 0) {
      data[index] = value;
    }
    return VibrationAnalysis.performScreening(data[0], data[1], data[2], data[3], data[4], data[5], data[6], data[7],
        data[8], data[9], data[10], data[11], true);
  }

  /**
   * Invalid geometry, negative values and every nonfinite argument.
   *
   * @return invalid cases
   */
  static Stream<Arguments> invalidInputs() {
    Stream.Builder<Arguments> cases = Stream.builder();
    for (int i = 0; i < VALID.length; i++) {
      cases.add(Arguments.of(i, Double.NaN, NAMES[i]));
      cases.add(Arguments.of(i, Double.POSITIVE_INFINITY, NAMES[i]));
      cases.add(Arguments.of(i, -1.0, NAMES[i]));
    }
    for (int i : new int[] {0, 1, 2, 3, 4, 5, 9}) {
      cases.add(Arguments.of(i, 0.0, NAMES[i]));
    }
    cases.add(Arguments.of(1, 15.75, NAMES[1]));
    cases.add(Arguments.of(1, VALID[0], NAMES[1]));
    cases.add(Arguments.of(3, VALID[0], NAMES[3]));
    cases.add(Arguments.of(9, VALID[0], NAMES[9]));
    return cases.build();
  }

  /** Invalid values cannot produce a result, and the exception identifies the argument. */
  @ParameterizedTest
  @MethodSource("invalidInputs")
  void rejectsInvalidInput(int index, double value, String name) {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> screen(index, value));
    assertTrue(error.getMessage().contains(name), error::getMessage);
  }

  /** The reported sound geometry retains its three valid correlations and status. */
  @Test
  void reportedBundleRemainsUnchanged() {
    VibrationResult result = screen(-1, 0.0);
    assertEquals(119.3880, result.naturalFrequencyHz, 0.0001);
    assertEquals(0.3495, result.vortexSheddingRatio, 0.0001);
    assertEquals(0.1575, result.velocityRatio, 0.0001);
    assertTrue(result.passed);
    assertEquals("PASS", result.getStatus());
  }

  /** An actual zero crossflow is a calculated no-excitation case. */
  @Test
  void zeroCrossflowIsNotMissingData() {
    VibrationResult result = screen(6, 0.0);
    assertTrue(result.passed);
    assertEquals(0.0, result.vortexSheddingRatio);
    assertEquals(0.0, result.velocityRatio);
    assertEquals(0.0, result.acousticRatio);
    assertTrue(result.criticalVelocityMs > 0.0);
    assertTrue(result.zeroCrossflow);
    assertTrue(result.getSummary().contains("Zero crossflow"));
    assertFalse(result.vortexSheddingNotAssessed || result.fluidElasticNotAssessed || result.acousticNotAssessed);
  }

  /** A missing shell fluid cannot qualify any excitation criterion. */
  @Test
  void zeroShellDensityCannotPass() {
    VibrationResult result = screen(7, 0.0);
    assertFalse(result.passed);
    assertEquals("NOT ASSESSED", result.getStatus());
    assertTrue(result.vortexSheddingNotAssessed && result.fluidElasticNotAssessed && result.acousticNotAssessed);
    assertTrue(Double.isNaN(result.velocityRatio));
    assertTrue(Double.isNaN(result.criticalVelocityMs));
    assertTrue(result.getSummary().contains("NOT ASSESSED"));
  }

  /** Missing sound speed and damping are independently visible, rather than zero-ratio PASS. */
  @Test
  void unavailableCriteriaDoNotPass() {
    VibrationResult sound = screen(10, 0.0);
    assertFalse(sound.passed);
    assertTrue(sound.acousticNotAssessed);
    assertFalse(sound.fluidElasticNotAssessed);
    assertTrue(Double.isNaN(sound.acousticRatio));
    VibrationResult damping = screen(11, 0.0);
    assertFalse(damping.passed);
    assertTrue(damping.fluidElasticNotAssessed);
    assertFalse(damping.acousticNotAssessed);
    assertTrue(Double.isNaN(damping.velocityRatio));
  }

  /** Finite extreme values can cause nonfinite intermediate calculations, which must not pass. */
  @Test
  void invalidDerivedFrequencyDoesNotPass() {
    VibrationResult result = screen(2, Double.MAX_VALUE);
    assertFalse(result.passed);
    assertTrue(result.vortexSheddingNotAssessed && result.fluidElasticNotAssessed);
    assertTrue(Double.isNaN(result.vortexSheddingRatio));
    assertTrue(Double.isNaN(result.velocityRatio));
  }

  /** A known critical fluid-elastic condition remains a fail, even if acoustic data is unavailable. */
  @Test
  void criticalCriterionTakesPrecedenceOverMissingData() {
    VibrationResult result = VibrationAnalysis.performScreening(VALID[0], VALID[1], VALID[2], VALID[3], VALID[4],
        VALID[5], 100.0, VALID[7], VALID[8], VALID[9], 0.0, VALID[11], true);
    assertTrue(result.fluidElasticCritical);
    assertTrue(result.acousticNotAssessed);
    assertFalse(result.passed);
    assertEquals("FAIL", result.getStatus());
  }

  /** The real design calculator reports the screening status and clears it on a no-data recalculation. */
  @Test
  void shellAndTubeResultPropagatesStatus() {
    ShellAndTubeDesignCalculator calculator = new ShellAndTubeDesignCalculator();
    calculator.setTubeSideFluidProperties(750.0, 0.001, 2000.0, 0.15, 3.0, true);
    calculator.setShellSideFluidProperties(25.0, 1e-5, 2000.0, 0.05, 1.0);
    calculator.calculate();
    VibrationResult result = calculator.getVibrationResult();
    assertNotNull(result);
    Map<?, ?> report = (Map<?, ?>) calculator.toMap().get("vibrationScreening");
    assertEquals(result.getStatus(), report.get("status"));
    assertEquals(result.passed, report.get("passed"));
    assertEquals(false, report.get("fluidElasticNotAssessed"));
    calculator.setShellSideFluidProperties(0.0, 1e-5, 2000.0, 0.05, 0.0);
    calculator.calculate();
    assertFalse(calculator.toMap().containsKey("vibrationScreening"));
  }
}
