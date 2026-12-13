package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Distinguish unreachable and already crossed thresholds.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HydrateThresholdTest {
  /** Check inlet and section estimates, including the asymptotic limit. */
  @Test
  void ambientLimit() {
    SystemSrkEos fluid = new SystemSrkEos(320.0, 90.0);
    fluid.addComponent("methane", 1.0);
    TwoFluidPipe pipe = new TwoFluidPipe("tieback", new Stream("feed", fluid));
    pipe.setSurfaceTemperature(4.0, "C");
    assertFalse(pipe.hasHydrateFormationTemperature());
    for (double target : new double[] {3.7, 4.0, 50.0}) {
      pipe.setHydrateFormationTemperature(target, "C");
      double hours = target > 4.0 ? 0.0 : Double.POSITIVE_INFINITY;
      assertEquals(hours, pipe.calculateHydrateCooldownTime());
      assertEquals(hours, pipe.calculateColdestSectionHydrateCooldownTime());
    }
  }
}
