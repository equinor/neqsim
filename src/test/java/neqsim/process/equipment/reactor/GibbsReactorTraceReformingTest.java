package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * High-conversion steam reforming with trace propane and oxygen (NeqSim-Colab 485).
 *
 * @author NeqSim
 * @version 1.0
 */
class GibbsReactorTraceReformingTest {
  /**
   * Check the full Newton tolerance and close each atomic balance from the actual stream inventories.
   *
   * @param temperature inlet temperature in degrees Celsius
   * @param steamCarbon steam to carbon atomic molar ratio
   * @param methane expected methane mole fraction from the coarser 1e-4 control calculation
   */
  @ParameterizedTest
  @CsvSource({"850,3,0.036300", "900,3,0.019737", "850,4,0.019352"})
  void convergesWithDepletedSpecies(double temperature, double steamCarbon, double methane) {
    SystemInterface fluid = new SystemSrkEos(temperature + 273.15, 25.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("nitrogen", 0.02);
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("propane", 0.01);
    fluid.addComponent("water", steamCarbon * 1.13);
    for (String species : new String[] {"oxygen", "hydrogen", "CO", "CO2"}) {
      fluid.addComponent(species, 1.0e-8);
    }
    fluid.createDatabase(true);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    double[] initial = atomFlows(feed.getFluid());
    GibbsReactor reactor = new GibbsReactor("reformer", feed);
    reactor.setEnergyMode(GibbsReactor.EnergyMode.ISOTHERMAL);
    reactor.setUseAllDatabaseSpecies(false);
    reactor.setComponentAsInert("nitrogen");
    reactor.setDampingComposition(0.01);
    reactor.setMaxIterations(3000);
    reactor.setMinIterations(100);
    reactor.setConvergenceTolerance(3.0e-5);
    reactor.run();
    assertTrue(reactor.hasConverged());
    assertTrue(reactor.getFinalConvergenceError() < 3.0e-5);
    SystemInterface product = reactor.getOutletStream().getFluid();
    assertEquals(methane, product.getComponent("methane").getz(), 1.0e-5);
    double[] actual = atomFlows(product);
    for (int i = 0; i < initial.length; i++) {
      assertEquals(initial[i], actual[i], 2.0e-5 * initial[i]);
    }
  }

  /**
   * Count atoms directly from the nine molecular formulae, independently of the reactor's balance matrix.
   *
   * @param fluid inlet or product inventory
   * @return carbon, hydrogen, oxygen and nitrogen rates in mol/s
   */
  private static double[] atomFlows(SystemInterface fluid) {
    double ch4 = fluid.getComponent("methane").getNumberOfmoles();
    double c2 = fluid.getComponent("ethane").getNumberOfmoles();
    double c3 = fluid.getComponent("propane").getNumberOfmoles();
    double water = fluid.getComponent("water").getNumberOfmoles();
    double co = fluid.getComponent("CO").getNumberOfmoles();
    double co2 = fluid.getComponent("CO2").getNumberOfmoles();
    return new double[] {ch4 + 2 * c2 + 3 * c3 + co + co2,
        4 * ch4 + 6 * c2 + 8 * c3 + 2 * water + 2 * fluid.getComponent("hydrogen").getNumberOfmoles(),
        water + co + 2 * co2 + 2 * fluid.getComponent("oxygen").getNumberOfmoles(),
        2 * fluid.getComponent("nitrogen").getNumberOfmoles()};
  }
}
