package neqsim.fluidmechanics.rheology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Analytical limits and independent radial integration for laminar flow.
 *
 * @author NeqSim
 * @version 1.0
 */
class HerschelBulkleyTest {
  /** Checks the Hagen-Poiseuille and power-law solutions. */
  @Test
  void zeroYieldLimits() {
    double expected = Math.PI * Math.pow(0.1, 4) * 800.0 / (128.0 * 0.2);
    assertEquals(expected, new HerschelBulkley(0, 0.2, 1).laminarPipeFlow(0.1, 800), 1e-14);
    assertEquals(Math.PI * Math.pow(0.05, 3) * 100.0 / 5.0, new HerschelBulkley(0, 2, 0.5).laminarPipeFlow(0.1, 800),
        1e-14);
  }

  /** Checks Buckingham-Reiner flow for a plug radius equal to half the pipe radius. */
  @Test
  void binghamFlow() {
    HerschelBulkley fluid = new HerschelBulkley(10, 0.2, 1);
    assertEquals(0.0, fluid.laminarPipeFlow(0.1, 400));
    assertEquals(0.0, fluid.laminarPipeFlow(0.1, -399));
    double expected = Math.PI * Math.pow(0.1, 4) * 800 / (128 * 0.2) * (1 - 2.0 / 3 + 1.0 / 48);
    assertEquals(-expected, fluid.laminarPipeFlow(0.1, -800), 1e-14);
  }

  /** Integrates the velocity profile by midpoint shells from the wall to the centre. */
  @Test
  void yieldedPowerLaw() {
    HerschelBulkley fluid = new HerschelBulkley(5, 2, 0.5);
    assertEquals(-25.0, fluid.shearRate(-15));
    double step = 0.05 / 10000;
    double speed = 0.0;
    double flow = 0.0;
    for (int i = 10000; i > 0; i--) {
      double r = (i - 0.5) * step;
      double change = Math.pow(Math.max(400 * r - 5, 0) / 2, 2) * step;
      flow += 2 * Math.PI * r * step * (speed + change / 2);
      speed += change;
    }
    assertEquals(flow, fluid.laminarPipeFlow(0.1, 800), flow * 1e-7);
  }

  /** Rejects invalid material properties and pipe inputs. */
  @Test
  void invalidInputs() {
    assertThrows(IllegalArgumentException.class, () -> new HerschelBulkley(-1, 1, 1));
    assertThrows(IllegalArgumentException.class, () -> new HerschelBulkley(0, 0, 1));
    assertThrows(IllegalArgumentException.class, () -> new HerschelBulkley(0, 1, Double.NaN));
    HerschelBulkley fluid = new HerschelBulkley(0, 1, 1);
    assertThrows(IllegalArgumentException.class, () -> fluid.laminarPipeFlow(0, 1));
    assertThrows(IllegalArgumentException.class, () -> fluid.laminarPipeFlow(1, Double.POSITIVE_INFINITY));
  }
}
