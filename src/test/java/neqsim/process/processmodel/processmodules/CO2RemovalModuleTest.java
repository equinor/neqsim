package neqsim.process.processmodel.processmodules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Tests that the fixed-factor CO2 removal screen reaches the outlet stream for every call order.
 *
 * @author ESOL
 * @version $Id: $Id
 */
class CO2RemovalModuleTest {
  /** Fraction of the CO2 and MEG in the separator gas that is left in the treated gas. */
  private static final double SLIP = 0.01;

  /**
   * Creates an invented 100,000 kg/hr gas at 40 C and 60 bara.
   *
   * @param co2 CO2 amount in moles per mole of feed
   * @param meg MEG amount in moles per mole of feed, or zero to leave MEG out of the fluid
   * @return a solved feed stream
   */
  private static Stream feed(double co2, double meg) {
    SystemInterface fluid = new SystemSrkCPAstatoil(313.15, 60.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.03);
    if (co2 > 0.0) {
      fluid.addComponent("CO2", co2);
    }
    fluid.addComponent("water", 0.01);
    if (meg > 0.0) {
      fluid.addComponent("MEG", meg);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed gas", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Creates a module connected to a feed.
   *
   * @param feed gas to treat
   * @return the connected module, not yet run
   */
  private static CO2RemovalModule moduleFor(StreamInterface feed) {
    CO2RemovalModule module = new CO2RemovalModule("CO2 removal");
    module.addInputStream("streamToAbsorber", feed);
    return module;
  }

  /**
   * Reads the total flow of one component, over all phases.
   *
   * @param stream stream to read
   * @param component component name
   * @return molar flow in mol/s
   */
  private static double moles(StreamInterface stream, String component) {
    return stream.getFluid().getComponent(component).getNumberOfmoles();
  }

  /**
   * Checks the outlet against an independently solved inlet separator.
   *
   * @param feed module feed
   * @param treated module outlet
   */
  private static void assertTreated(StreamInterface feed, StreamInterface treated) {
    Separator reference = new Separator("reference separator", feed);
    reference.run();
    StreamInterface gas = reference.getGasOutStream();
    double expectedTotal = 0.0;
    for (String name : gas.getFluid().getComponentNames()) {
      double factor = name.equals("CO2") || name.equals("MEG") ? SLIP : 1.0;
      double expected = factor * moles(gas, name);
      assertEquals(expected, moles(treated, name), 1e-8 * moles(gas, name) + 1e-12, name);
      expectedTotal += expected;
    }
    assertEquals(expectedTotal, treated.getFluid().getTotalNumberOfMoles(), 1e-8 * expectedTotal);
    assertEquals(feed.getTemperature("C"), treated.getTemperature("C"), 1e-8);
    assertEquals(feed.getPressure("bara"), treated.getPressure("bara"), 1e-8);
  }

  @Test
  void updatesTheOutletFetchedBeforeRun() {
    Stream feed = feed(0.05, 0.01);
    CO2RemovalModule module = moduleFor(feed);
    StreamInterface connected = module.getOutputStream("streamFromAbsorber");
    module.run();
    assertSame(connected, module.getOutputStream("streamFromAbsorber"));
    assertTreated(feed, connected);
    double feedFraction = feed.getFluid().getPhase(0).getComponent("CO2").getx();
    double treatedFraction = connected.getFluid().getPhase(0).getComponent("CO2").getx();
    assertEquals(0.050941, feedFraction, 1e-5);
    assertEquals(SLIP * feedFraction / (1.0 - 0.99 * feedFraction), treatedFraction, 1e-5);
    assertEquals(0.05, moles(feed, "CO2") / feed.getFluid().getTotalNumberOfMoles(), 1e-3);
  }

  @Test
  void returnsTheTreatedGasFetchedAfterRun() {
    Stream feed = feed(0.05, 0.01);
    CO2RemovalModule module = moduleFor(feed);
    module.run();
    assertTreated(feed, module.getOutputStream("streamFromAbsorber"));
    assertTrue(module.solved());
  }

  @Test
  void treatsGasWithoutMeg() {
    Stream feed = feed(0.05, 0.0);
    CO2RemovalModule module = moduleFor(feed);
    module.run();
    assertTreated(feed, module.getOutputStream("streamFromAbsorber"));
  }

  @Test
  void repeatedRunsDoNotAccumulateAndFollowTheFeed() {
    Stream feed = feed(0.05, 0.01);
    CO2RemovalModule module = moduleFor(feed);
    StreamInterface connected = module.getOutputStream("streamFromAbsorber");
    module.run();
    double firstCo2 = moles(connected, "CO2");
    module.run();
    assertEquals(firstCo2, moles(connected, "CO2"), 1e-9 * firstCo2);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    module.run();
    assertEquals(0.5 * firstCo2, moles(connected, "CO2"), 1e-6 * firstCo2);
    assertTreated(feed, connected);
  }

  @Test
  void feedsDownstreamEquipmentInsideAProcessSystem() {
    Stream feed = feed(0.05, 0.01);
    CO2RemovalModule module = moduleFor(feed);
    Heater heater = new Heater("gas heater", module.getOutputStream("streamFromAbsorber"));
    heater.setOutletTemperature(333.15);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(module);
    process.add(heater);
    process.run();
    assertEquals(moles(module.getOutputStream("streamFromAbsorber"), "CO2"), moles(heater.getOutletStream(), "CO2"),
        1e-9);
    assertTrue(moles(heater.getOutletStream(), "CO2") < 0.011 * moles(feed, "CO2"));
    // A changed feed must pass through the module on the next run as well.
    double firstCo2 = moles(heater.getOutletStream(), "CO2");
    feed.setFlowRate(50000.0, "kg/hr");
    process.run();
    assertEquals(0.5 * firstCo2, moles(heater.getOutletStream(), "CO2"), 1e-6 * firstCo2);
    assertEquals(333.15, heater.getOutletStream().getTemperature("K"), 1e-6);
  }

  @Test
  void transientStepUpdatesTheOutlet() {
    Stream feed = feed(0.05, 0.01);
    CO2RemovalModule module = moduleFor(feed);
    StreamInterface connected = module.getOutputStream("streamFromAbsorber");
    module.run();
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    module.runTransient(1.0, UUID.randomUUID());
    assertTreated(feed, connected);
  }

  @Test
  void switchingTheInletKeepsTheConnectedOutlet() {
    CO2RemovalModule module = moduleFor(feed(0.05, 0.01));
    StreamInterface connected = module.getOutputStream("streamFromAbsorber");
    module.run();
    Stream richer = feed(0.10, 0.01);
    module.addInputStream("streamToAbsorber", richer);
    assertFalse(module.solved());
    module.run();
    assertSame(connected, module.getOutputStream("streamFromAbsorber"));
    assertTreated(richer, connected);
  }

  @Test
  void rejectsFluidWithoutCo2() {
    CO2RemovalModule module = moduleFor(feed(0.0, 0.01));
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, module::run);
    assertTrue(error.getMessage().contains("CO2"));
    assertFalse(module.solved());
  }

  @Test
  void rejectsFeedWithoutGas() {
    SystemInterface water = new SystemSrkCPAstatoil(313.15, 60.0);
    water.addComponent("CO2", 1e-6);
    water.addComponent("water", 1.0);
    water.setMixingRule(10);
    Stream feed = new Stream("liquid feed", water);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    CO2RemovalModule module = moduleFor(feed);
    IllegalStateException error = assertThrows(IllegalStateException.class, module::run);
    assertTrue(error.getMessage().contains("no gas"));
    assertFalse(module.solved());
  }

  @Test
  void rejectsAMissingInletAndUnknownOutlet() {
    CO2RemovalModule module = new CO2RemovalModule("CO2 removal");
    assertTrue(module.getInletStreams().isEmpty());
    assertTrue(module.getOutletStreams().isEmpty());
    assertThrows(IllegalStateException.class, module::run);
    assertThrows(IllegalStateException.class, () -> module.getOutputStream("streamFromAbsorber"));
    module.addInputStream("streamToAbsorber", feed(0.05, 0.01));
    assertNull(module.getOutputStream("unknown"));
  }
}
