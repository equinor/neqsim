package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/**
 * Covers the submitted decimal inputs, double-precision timestamps, and the integration step cap.
 *
 * @author NeqSim
 * @version 1.0
 */
class DecimalGridTest {
  /**
   * Builds a time grid from the decimal durations as submitted by a caller.
   *
   * @param duration duration in seconds
   * @param step nominal time step in seconds
   * @return sample times in seconds
   */
  private static double[] grid(String duration, String step) {
    return DynamicRunner.buildTimeGrid(new BigDecimal(duration), new BigDecimal(step));
  }

  /** An exact decimal multiple must not gain a zero-length last step. */
  @Test
  void exactDecimalEndpoints() {
    assertArrayEquals(new double[] {0.0, 0.3, 0.6, 0.9, 1.2, 1.5, 1.8, 2.1}, grid("2.1", "0.3"));
    assertArrayEquals(new double[] {0.0, 0.09, 0.18, 0.27}, grid("0.27", "0.09"));
  }

  /** A genuine partial interval is not rounded away. */
  @Test
  void retainsTrueRemainderAndShortDuration() {
    assertArrayEquals(new double[] {0.0, 0.3, 0.6, 0.9, 1.2, 1.5, 1.8, 2.1, 2.15}, grid("2.15", "0.3"));
    assertArrayEquals(new double[] {0.0, 0.12}, grid("0.12", "0.3"));
  }

  /** The exact limit is allowed without integrating 10000 process steps. */
  @Test
  void acceptsExactStepLimitWithStrictlyIncreasingSamples() {
    double[] times = grid("1410", "0.141");
    assertEquals(10001, times.length);
    assertEquals(1410, times[10000]);
    for (int i = 1; i < times.length; i++) {
      assertTrue(times[i] > times[i - 1]);
    }
  }

  /** A genuinely excessive step count is rejected. */
  @Test
  void rejectsTrueStepLimitOverflow() {
    assertThrows(IllegalArgumentException.class, () -> grid("1410.001", "0.141"));
  }

  /** Two timestamps that round to the same double are rejected before integration. */
  @Test
  void rejectsNonRepresentableLastInterval() {
    assertThrows(IllegalArgumentException.class, () -> grid("1.00000000000000001", "1"));
  }

  /** Time-grid settings must be finite and strictly positive. */
  @Test
  void rejectsNonpositiveOrNonfiniteSettings() {
    assertThrows(IllegalArgumentException.class, () -> grid("0", "1"));
    assertThrows(IllegalArgumentException.class, () -> grid("2", "-1"));
    assertThrows(IllegalArgumentException.class, () -> grid("1e309", "1e308"));
    assertThrows(IllegalArgumentException.class, () -> grid("1e-330", "1e-330"));
  }
}
