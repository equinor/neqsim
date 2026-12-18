package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Qualifies the homogeneous-reaction inventory supplied to a subsequent phase flash.
 *
 * @author NeqSim Team
 * @version 1.0
 */
class GibbsReactorInventorySynchronizationTest {
  /** Verifies active and inactive slots receive the same absolute Newton inventory before the outlet flash. */
  @Test
  void acidGasWorkingInventoryIsConsistentBeforeOutletFlash() {
    SystemInterface fluid = new SystemSrkEos(275.15, 100.0);
    fluid.addComponent("CO2", 1.0e6);
    fluid.addComponent("helium", 0.25);
    fluid.addComponent("water", 50.0);
    fluid.addComponent("NO2", 10.0);
    fluid.addComponent("oxygen", 30.0);
    fluid.addComponent("nitric acid", 0.0);
    fluid.addComponent("HNO2", 0.0);
    fluid.setMixingRule(2);
    Stream inlet = new Stream("feed", fluid);
    inlet.run();

    GibbsReactor reactor = new GibbsReactor("inventory qualification", inlet);
    reactor.setUseAllDatabaseSpecies(false);
    reactor.setReconcileCompositionBeforeFugacity(true);
    reactor.setComponentAsInert("CO2");
    reactor.setEnergyMode(GibbsReactor.EnergyMode.ISOTHERMAL);
    reactor.setMaxIterations(20);
    reactor.setDampingComposition(0.01);
    InventoryCheckingStream outlet = new InventoryCheckingStream(fluid.clone());
    reactor.setOutletStream(outlet);
    reactor.run();
    assertEquals(1, outlet.flashCalls);
    assertEquals(0.25, outlet.getThermoSystem().getComponent("helium").getNumberOfmoles(), 1.0e-12,
        "Species outside the Gibbs database must retain their exact feed inventory");
  }

  /** Captures the feed to the outlet flash without conflating inventory validity with reaction convergence. */
  private static class InventoryCheckingStream extends Stream {
    private static final long serialVersionUID = 1L;
    private int flashCalls;

    /**
     * Creates the outlet consumer.
     *
     * @param fluid initial outlet fluid
     */
    InventoryCheckingStream(SystemInterface fluid) {
      super("outlet inventory check", fluid);
    }

    /**
     * Checks the normalized overall inventory in every storage slot before a phase flash can reactivate it.
     *
     * @param id calculation identifier
     */
    @Override
    public void run(UUID id) {
      flashCalls++;
      SystemInterface fluid = getThermoSystem();
      double totalInventory = 0.0;
      for (int componentIndex = 0; componentIndex < fluid.getNumberOfComponents(); componentIndex++) {
        totalInventory += fluid.getComponent(componentIndex).getNumberOfmoles();
      }
      assertEquals(totalInventory, fluid.getTotalNumberOfMoles(), 1.0e-8);
      for (PhaseInterface phase : fluid.getPhases()) {
        if (phase == null) {
          continue;
        }
        double fractionSum = 0.0;
        for (int componentIndex = 0; componentIndex < fluid.getNumberOfComponents(); componentIndex++) {
          double inventory = fluid.getComponent(componentIndex).getNumberOfmoles();
          assertEquals(inventory, phase.getComponent(componentIndex).getNumberOfmoles(), 1.0e-12);
          assertEquals(inventory / totalInventory, phase.getComponent(componentIndex).getz(), 1.0e-14,
              "Inactive slots must carry the reacted composition before they can be reused by a flash");
          fractionSum += phase.getComponent(componentIndex).getz();
        }
        assertEquals(1.0, fractionSum, 1.0e-12);
      }
    }
  }

  @Test
  void adiabaticReformerClosesFormationEnergyAndKeepsFeedReference() {
    SystemInterface fluid = new SystemSrkEos(1000.0, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("water", 3.0);
    fluid.addComponent("hydrogen", 0.0);
    fluid.addComponent("CO", 0.0);
    fluid.addComponent("CO2", 0.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.run();
    GibbsReactor reactor = new GibbsReactor("adiabatic reformer", feed);
    reactor.setUseAllDatabaseSpecies(false);
    reactor.setDampingComposition(0.05);
    reactor.setMaxIterations(3000);
    reactor.setConvergenceTolerance(1e-7);
    reactor.setEnergyMode("adiabatic");
    reactor.setUseFormationEnthalpyBalance(true);
    reactor.run();
    org.junit.jupiter.api.Assertions.assertTrue(reactor.hasConverged());
    org.junit.jupiter.api.Assertions.assertTrue(reactor.getElementMassBalanceConverged());
    SystemInterface inlet = feed.getThermoSystem().clone();
    SystemInterface outlet = reactor.getOutletStream().getThermoSystem().clone();
    org.junit.jupiter.api.Assertions.assertFalse(inlet.isUsingIdealGasEnthalpyOfFormation());
    org.junit.jupiter.api.Assertions.assertFalse(outlet.isUsingIdealGasEnthalpyOfFormation());
    inlet.setUseIdealGasEnthalpyOfFormation(true);
    outlet.setUseIdealGasEnthalpyOfFormation(true);
    inlet.init(3);
    outlet.init(3);
    assertEquals(inlet.getEnthalpy(), outlet.getEnthalpy(), 0.1);
    assertEquals(outlet.getEnthalpy() - inlet.getEnthalpy(), reactor.getAdiabaticEnergyResidual(), 1e-6);
    assertEquals(0.0, reactor.getPower(), 1e-10);
    // The 1000 K steam feed crosses the 800 K heat-capacity transition. Independently bracket
    // the energy root with two fixed-temperature equilibrium solves at the same pressure.
    double reference = 790.15;
    org.junit.jupiter.api.Assertions.assertTrue(isothermalEnthalpy(feed, reference - 0.05) < inlet.getEnthalpy());
    org.junit.jupiter.api.Assertions.assertTrue(isothermalEnthalpy(feed, reference + 0.05) > inlet.getEnthalpy());
    assertEquals(reference, outlet.getTemperature(), 0.05);

    // Reuse the reactor at twice the throughput with the feed reference already enabled.
    feed.setFlowRate(8.0, "mole/sec");
    feed.getThermoSystem().setUseIdealGasEnthalpyOfFormation(true);
    feed.run();
    reactor.run();
    org.junit.jupiter.api.Assertions.assertTrue(reactor.hasConverged());
    assertEquals(reference, reactor.getOutletStream().getTemperature(), 0.05);
    assertEquals(0.0, reactor.getAdiabaticEnergyResidual(), 0.1);
    org.junit.jupiter.api.Assertions.assertTrue(feed.getThermoSystem().isUsingIdealGasEnthalpyOfFormation());

    reactor.setMaxIterations(1);
    reactor.run();
    org.junit.jupiter.api.Assertions.assertFalse(reactor.hasConverged());
    org.junit.jupiter.api.Assertions.assertTrue(Double.isNaN(reactor.getAdiabaticEnergyResidual()));
    org.junit.jupiter.api.Assertions.assertTrue(Double.isNaN(reactor.getPower()));
  }

  @Test
  void formationBalanceRejectsUnreviewedNitricOxideInsteadOfChangingBasis() {
    SystemInterface fluid = new SystemSrkEos(900.0, 10.0);
    fluid.addComponent("nitrogen", 0.8);
    fluid.addComponent("oxygen", 0.2);
    fluid.addComponent("NO", 0.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.run();
    GibbsReactor reactor = new GibbsReactor("missing reference", feed);
    reactor.setEnergyMode("adiabatic");
    reactor.setUseFormationEnthalpyBalance(true);
    IllegalStateException error = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
        () -> reactor.run());
    org.junit.jupiter.api.Assertions.assertTrue(error.getMessage().contains("formation"));
    org.junit.jupiter.api.Assertions.assertFalse(reactor.hasConverged());
    org.junit.jupiter.api.Assertions.assertTrue(Double.isNaN(reactor.getPower()));
  }

  /** Steam reforming requires heat input. NeqSim's reactor power is positive for heat released. */
  @Test
  void isothermalReformerDutyScalesWithThroughput() {
    SystemInterface fluid = new SystemSrkEos(1123.15, 25.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("water", 3.0);
    fluid.addComponent("CO", 0);
    fluid.addComponent("CO2", 0);
    fluid.addComponent("hydrogen", 0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    GibbsReactor reactor = new GibbsReactor("reformer", feed);
    reactor.setUseAllDatabaseSpecies(false);
    reactor.setEnergyMode("isothermal");
    double first = 0;
    for (int factor : new int[] {1, 2, 1}) {
      feed.setFlowRate(factor * 1000.0, "mole/hr");
      feed.run();
      reactor.run();
      org.junit.jupiter.api.Assertions.assertTrue(reactor.hasConverged());
      org.junit.jupiter.api.Assertions.assertTrue(reactor.getElementMassBalanceConverged());
      double heat = reactor.getEnthalpyOfReactions();
      org.junit.jupiter.api.Assertions.assertTrue(heat > 0, "endothermic heat input");
      // Compare to the enthalpy difference of the actual streams on the same reference. Do not
      // use the solver's minimum species seeds as the inlet inventory.
      SystemInterface inlet = feed.getThermoSystem().clone();
      SystemInterface outlet = reactor.getOutletStream().getThermoSystem().clone();
      inlet.setUseIdealGasEnthalpyOfFormation(true);
      outlet.setUseIdealGasEnthalpyOfFormation(true);
      inlet.init(3);
      outlet.init(3);
      assertEquals(outlet.getEnthalpy() - inlet.getEnthalpy(), 1000 * heat, 1e-6);
      org.junit.jupiter.api.Assertions.assertFalse(feed.getThermoSystem().isUsingIdealGasEnthalpyOfFormation());
      assertEquals(-heat, reactor.getPower("kW"), 1e-10);
      assertEquals(-1000.0 * heat, reactor.getPower(), 1e-8);
      if (first == 0) {
        first = heat;
      }
      assertEquals(first * factor, heat, 0.01 * first);
    }
  }

  /**
   * Evaluate the equilibrium product enthalpy at fixed temperature without the adiabatic iteration.
   *
   * @param feed original reformer feed
   * @param temperature isothermal reactor temperature in K
   * @return formation-inclusive enthalpy rate in W
   */
  private static double isothermalEnthalpy(Stream feed, double temperature) {
    SystemInterface trial = feed.getFluid().clone();
    trial.setTemperature(temperature);
    Stream stream = new Stream("isothermal feed", trial);
    stream.run();
    GibbsReactor reactor = new GibbsReactor("isothermal reformer", stream);
    reactor.setUseAllDatabaseSpecies(false);
    reactor.setDampingComposition(0.05);
    reactor.setMaxIterations(3000);
    reactor.setConvergenceTolerance(1e-7);
    reactor.setEnergyMode("isothermal");
    reactor.run();
    org.junit.jupiter.api.Assertions.assertTrue(reactor.hasConverged());
    SystemInterface product = reactor.getOutletStream().getFluid().clone();
    product.setUseIdealGasEnthalpyOfFormation(true);
    product.init(3);
    return product.getEnthalpy();
  }
}
