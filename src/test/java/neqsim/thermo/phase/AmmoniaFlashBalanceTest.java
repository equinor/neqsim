package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemAmmoniaEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Pure ammonia saturation and refrigeration balances from NeqSim-Colab issue 447.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class AmmoniaFlashBalanceTest {
  /** The saturation solver reads the stored coefficients after each level-one initialization. */
  @Test
  void refreshesBothTrialFugacities() {
    SystemInterface fluid = new SystemAmmoniaEos(268.15, 2.9);
    fluid.init(0);
    for (double temperature : new double[] {268.15, 258.15}) {
      fluid.setTemperature(temperature);
      fluid.init(1);
      PhaseInterface gas = fluid.getPhase(0);
      PhaseInterface liquid = fluid.getPhase(1);
      assertTrue(gas.getZ() > liquid.getZ());
      double phiG = gas.getComponent(0).getFugacityCoefficient();
      double phiL = liquid.getComponent(0).getFugacityCoefficient();
      assertTrue(phiG > 0.0 && phiL > 0.0);
      // At the same T and P, the ideal chemical potentials cancel in the difference.
      double deltaG = liquid.getGibbsEnergy() / liquid.getNumberOfMolesInPhase()
          - gas.getGibbsEnergy() / gas.getNumberOfMolesInPhase();
      assertEquals(deltaG, 8.314462618 * temperature * Math.log(phiL / phiG), 0.01);
    }
  }

  /**
   * Confirm coexistence from independent molar Gibbs energies and a positive latent heat.
   *
   * @param pressure saturation pressure in bara
   * @throws Exception on flash failure
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.5, 2.9064, 13.5, 40.0, 60.0})
  void findsDistinctEquilibriumRoots(double pressure) throws Exception {
    SystemInterface fluid = new SystemAmmoniaEos(300.0, pressure);
    new ThermodynamicOperations(fluid).bubblePointTemperatureFlash();
    fluid.init(3);
    PhaseInterface vapor = fluid.getPhase(0);
    PhaseInterface liquid = fluid.getPhase(1);
    assertEquals(pressure, fluid.getPressure(), 1e-6);
    assertTrue(vapor.getZ() > liquid.getZ());
    assertTrue(vapor.getEnthalpy("J/mol") > liquid.getEnthalpy("J/mol"));
    assertEquals(vapor.getGibbsEnergy() / vapor.getNumberOfMolesInPhase(),
        liquid.getGibbsEnergy() / liquid.getNumberOfMolesInPhase(), 0.001);
  }

  /**
   * Explicit molar specifications must give the same states at different feed amounts.
   *
   * @param moles total ammonia inventory in mol
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.0, 2.0, 5.0})
  void molarRefrigerationTargets(double moles) {
    SystemInterface fluid = new SystemAmmoniaEos(268.15, 2.9064);
    fluid.addComponent("ammonia", moles - 1.0);
    assertEquals(moles, fluid.getTotalNumberOfMoles(), 1e-12);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();
    double entropy = fluid.getEntropy("J/molK");
    fluid.setPressure(13.5);
    ops.PSflash(entropy, "J/molK");
    fluid.initProperties();
    assertEquals(107.378, fluid.getTemperature("C"), 0.01);
    assertEquals(entropy, fluid.getEntropy("J/molK"), 1e-5);
    fluid.setTemperature(303.15);
    ops.TPflash();
    fluid.initProperties();
    double enthalpy = fluid.getEnthalpy("J/mol");
    fluid.setPressure(2.9064);
    ops.PHflash(enthalpy, "J/mol");
    fluid.initProperties();
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(-10.0, fluid.getTemperature("C"), 0.01);
    assertEquals(0.14471, fluid.getBeta(), 1e-4);
    assertEquals(enthalpy, fluid.getEnthalpy("J/mol"), 1e-5);
  }

  /** A process valve supplies a total energy rate and must conserve it on expansion. */
  @Test
  void closesValveEnergyRate() {
    Stream feed = new Stream("liquid", new SystemAmmoniaEos(303.15, 13.5));
    feed.setFlowRate(1.0, "kg/sec");
    feed.run();
    ThrottlingValve valve = new ThrottlingValve("expansion", feed);
    valve.setOutletPressure(2.9064);
    valve.run();
    SystemInterface outlet = valve.getOutletStream().getFluid();
    outlet.initProperties();
    assertEquals(2, outlet.getNumberOfPhases());
    assertEquals(2.9064, outlet.getPressure(), 1e-6);
    assertEquals(-10.0, outlet.getTemperature("C"), 0.01);
    assertEquals(feed.getFluid().getEnthalpy(), outlet.getEnthalpy(), 0.01);
  }
}
