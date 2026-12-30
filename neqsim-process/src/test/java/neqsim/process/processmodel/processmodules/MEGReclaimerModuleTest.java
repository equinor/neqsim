package neqsim.process.processmodel.processmodules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/** Regression for steady vacuum evaporation of a pre-desalted MEG feed. */
class MEGReclaimerModuleTest {
  private Stream feed(boolean salt) {
    SystemInterface fluid = new SystemSrkCPAstatoil(303.15, 10.0);
    fluid.addComponent("CO2", 0.001);
    fluid.addComponent("MEG", 0.30);
    fluid.addComponent("water", 0.70);
    if (salt) {
      fluid.addComponent("Na+", 0.05);
      fluid.addComponent("Cl-", 0.05);
    }
    fluid.setMixingRule(10);
    Stream feed = new Stream("rich MEG", fluid);
    feed.setFlowRate(5000.0, "kg/hr");
    feed.run();
    return feed;
  }

  @Test
  void solvesSaltFreeFeedAndUpdatesAnAlreadyConnectedOutlet() {
    Stream feed = feed(false);
    MEGReclaimerModule module = new MEGReclaimerModule("vacuum reclaimer");
    module.addInputStream("streamToReclaimer", feed);
    StreamInterface connected = module.getOutputStream("streamToWaterRemoval");
    module.run();
    assertSame(connected, module.getOutputStream("streamToWaterRemoval"));
    assertTrue(module.solved());
    assertEquals(0.17, connected.getPressure("bara"), 1e-8);
    assertEquals(118.9, connected.getTemperature("C"), 1.0);
    assertTrue(connected.getFluid().hasPhaseType("gas"));
    assertEquals(1, connected.getFluid().getNumberOfPhases());
    assertEquals(feed.getFlowRate("kg/hr"), connected.getFlowRate("kg/hr"), 1e-6);
    assertEquals(10.0, feed.getPressure("bara"), 1e-8);
    assertEquals(2464.0, module.getDuty() / 1000.0, 30.0);
    assertEquals(connected.getFluid().getEnthalpy() - feed.getFluid().getEnthalpy(), module.getDuty(), 1e-5);
  }

  @Test
  void rejectsSaltBearingFeedAndLeavesRunUnsolved() {
    MEGReclaimerModule module = new MEGReclaimerModule("vacuum reclaimer");
    module.addInputStream("streamToReclaimer", feed(true));
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, module::run);
    assertTrue(error.getMessage().contains("salt-bearing"));
    assertFalse(module.solved());
  }
}
