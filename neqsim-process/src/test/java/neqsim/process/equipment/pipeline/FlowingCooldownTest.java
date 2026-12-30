package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Test the start temperature and units of the cooldown screen.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class FlowingCooldownTest {
  /** Heat loss during flow shortens the time left at shutdown. */
  @Test
  void coldestSection() {
    SystemSrkEos fluid = new SystemSrkEos(323.15, 90);
    fluid.addComponent("methane", 0.95);
    fluid.addComponent("n-heptane", 0.05);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(5, "kg/sec");
    feed.run();
    TwoFluidPipe pipe = new TwoFluidPipe("cooldown", feed);
    pipe.setLength(500);
    pipe.setDiameter(0.2);
    pipe.setNumberOfSections(5);
    pipe.setSurfaceTemperature(4, "C");
    pipe.setHeatTransferCoefficient(5);
    pipe.run();
    assertThrows(IllegalStateException.class, () -> pipe.getHydrateCooldownTime("h"));
    pipe.setHydrateFormationTemperature(15, "C");
    double hours = pipe.getHydrateCooldownTime("h");
    assertTrue(hours > 0 && hours < pipe.calculateHydrateCooldownTime());
    assertEquals(hours * 3600, pipe.getHydrateCooldownTime("s"), 1e-8);
  }
}
