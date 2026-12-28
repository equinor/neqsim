package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the user-set design pressure drop of pipelines.
 *
 * @author neqsim
 * @version 1.0
 */
class PipelinePressureDropLimitTest {

  /**
   * Builds a run gas feed stream.
   *
   * @return the feed stream
   */
  private static Stream feed() {
    SystemSrkEos gas = new SystemSrkEos(298.15, 70.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    Stream stream = new Stream("feed", gas);
    stream.setFlowRate(100000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Checks that the pressure drop constraint is absent or disabled until a limit is set, then tracks the pipe.
   *
   * @param pipe a run pipe
   */
  private static void checkLimit(Pipeline pipe) {
    CapacityConstraint before = pipe.getCapacityConstraints().get("pressureDrop");
    assertTrue(before == null || !before.isEnabled());

    pipe.setMaxDesignPressureDrop(pipe.getPressureDrop() * 2.0);
    CapacityConstraint limit = pipe.getCapacityConstraints().get("pressureDrop");
    assertTrue(limit.isEnabled());
    assertEquals(0.5, limit.getUtilization(), 1e-6);

    pipe.setMaxDesignPressureDrop(pipe.getPressureDrop() / 1.25);
    assertEquals(1.25, pipe.getCapacityConstraints().get("pressureDrop").getUtilization(), 1e-6);
    assertTrue(pipe.getCapacityConstraints().containsKey("velocity"));

    pipe.setMaxDesignPressureDrop(0.0);
    assertFalse(pipe.getCapacityConstraints().containsKey("pressureDrop"));
  }

  /** A limit set before the constraints are first read is active too, also on the base pipeline constraints. */
  @Test
  void limitSetBeforeFirstAccessIsActive() {
    for (Pipeline pipe : new Pipeline[] {new PipeBeggsAndBrills("beggs", feed()), new AdiabaticPipe("gas", feed()),
        new Pipeline("base", feed())}) {
      pipe.setMaxDesignPressureDrop(3.0);
      CapacityConstraint limit = pipe.getCapacityConstraints().get("pressureDrop");
      assertTrue(limit.isEnabled(), pipe.getName());
      assertEquals(3.0, limit.getDesignValue(), 1e-12);
      assertTrue(pipe.getCapacityConstraints().containsKey("velocity"));
    }
  }

  /** Beggs and Brill pipe. */
  @Test
  void beggsAndBrillsPressureDropLimit() {
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", feed());
    pipe.setDiameter(0.3);
    pipe.setLength(5000.0);
    pipe.setElevation(0.0);
    pipe.run();
    checkLimit(pipe);
  }

  /** Adiabatic pipe. */
  @Test
  void adiabaticPipePressureDropLimit() {
    AdiabaticPipe pipe = new AdiabaticPipe("pipe", feed());
    pipe.setDiameter(0.3);
    pipe.setLength(5000.0);
    pipe.run();
    checkLimit(pipe);
  }
}
