package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.physicalproperties.system.PhysicalPropertyModel;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * @author ESOL
 */
class PHFlashCPATest {
  static neqsim.thermo.system.SystemInterface testSystem = null;
  static ThermodynamicOperations testOps = null;

  /**
   * A salt-free gas still has association sites from neutral NaCl in the overall feed.
   *
   * @param salt neutral sodium chloride amount in moles
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.0, 1.9, 4.275})
  void methaneBrineLetdownConservesEnthalpyAndComponents(double salt) {
    SystemInterface fluid = new SystemSrkCPAstatoil(293.15, 50.0);
    fluid.addComponent("methane", 0.07);
    fluid.addComponent("water", 55.5);
    fluid.addComponent("NaCl", salt);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.init(3);
    double enthalpy = fluid.getEnthalpy();
    fluid.setPressure(1.5);
    ops.PHflash(enthalpy);
    fluid.init(3);
    assertEquals(1.5, fluid.getPressure(), 1e-10);
    assertEquals(enthalpy, fluid.getEnthalpy(), 1e-4);
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.getTemperature() > 290.0 && fluid.getTemperature() < 300.0);
    PhaseInterface gas = fluid.getPhase(PhaseType.GAS);
    PhaseInterface water = fluid.getPhase(PhaseType.AQUEOUS);
    assertTrue(gas.getComponent("methane").getx() > 0.95);
    assertEquals(0.0, gas.getComponent("NaCl").getNumberOfMolesInPhase(), 1e-45);
    assertTrue(Double.isFinite(gas.getEnthalpy()));
    assertTrue(Double.isFinite(gas.getCp()) && gas.getCp() > 0.0);
    double[] feed = {0.07, 55.5, salt};
    for (int i = 0; i < feed.length; i++) {
      assertEquals(feed[i],
          gas.getComponent(i).getNumberOfMolesInPhase() + water.getComponent(i).getNumberOfMolesInPhase(), 1e-10);
    }
    PhaseInterface probe = gas.clone();
    probe.setTemperature(gas.getTemperature() + 0.01);
    probe.init();
    double upper = probe.getEnthalpy();
    probe.setTemperature(gas.getTemperature() - 0.01);
    probe.init();
    assertEquals((upper - probe.getEnthalpy()) / 0.02, gas.getCp(), 1e-4);
  }

  /**
   * Check the separator water outlet with trace n-heptane through the actual valve PH route.
   *
   * @param saltFraction salt fraction on the NaCl and water mass basis
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.10, 0.20})
  void separatorWaterReleasesGasAcrossValve(double saltFraction) {
    SystemInterface feed = new SystemSrkCPAstatoil(293.15, 50.0);
    feed.addComponent("methane", 5.0);
    feed.addComponent("n-heptane", 1.0);
    feed.addComponent("water", 1000.0 / 18.01528);
    feed.addComponent("NaCl", saltFraction / (1.0 - saltFraction) * 1000.0 / 58.44277);
    feed.setMixingRule(10);
    feed.setMultiPhaseCheck(true);
    feed.setPhysicalPropertyModel(PhysicalPropertyModel.SALT_WATER);
    Stream inlet = new Stream("feed", feed);
    inlet.run();
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", inlet);
    separator.run();
    StreamInterface brine = separator.getWaterOutStream();
    double enthalpy = brine.getThermoSystem().getEnthalpy();
    ThrottlingValve valve = new ThrottlingValve("letdown", brine);
    valve.setOutletPressure(1.5);
    valve.run();
    SystemInterface outlet = valve.getOutletStream().getThermoSystem();
    assertEquals(1.5, outlet.getPressure(), 1e-10);
    assertEquals(enthalpy, outlet.getEnthalpy(), 1e-4);
    assertTrue(outlet.getTemperature() > 290.0 && outlet.getTemperature() < 300.0);
    PhaseInterface gas = outlet.getPhase(PhaseType.GAS);
    assertTrue(gas.getBeta() > 0.001 && gas.getBeta() < 0.002);
    assertTrue(gas.getComponent("methane").getx() > 0.98);
    assertEquals(0.0, gas.getComponent("NaCl").getNumberOfMolesInPhase(), 1e-45);
  }

  @Test
  void testRun() {
    testSystem = new neqsim.thermo.system.SystemSrkCPAstatoil(323.15, 100.0);
    testSystem.addComponent("CO2", 9.0);
    testSystem.addComponent("methane", 90.0);
    testSystem.addComponent("ethane", 12.0);
    testSystem.addComponent("propane", 1.0);
    testSystem.addComponent("i-butane", 1.0);
    testSystem.addComponent("n-butane", 1.0);
    testSystem.addComponent("i-pentane", 1.0);
    testSystem.addComponent("n-pentane", 1.0);
    testSystem.addComponent("n-hexane", 0.001);
    testSystem.addComponent("water", 10.0);
    testSystem.addComponent("MEG", 10.0);
    testSystem.setMixingRule(10);
    testSystem.setMultiPhaseCheck(true);

    testOps = new ThermodynamicOperations(testSystem);
    testOps.TPflash();
    testSystem.initProperties();
    double enthalpy = testSystem.getEnthalpy();
    double entropy = testSystem.getEntropy();
    testSystem.setPressure(50.0);
    testOps.PHflash(enthalpy);
    assertEquals(enthalpy, testSystem.getEnthalpy(), 1e-2);
    assertEquals(307.5036701214, testSystem.getTemperature(), 1e-2);
    testOps.PSflash(entropy);
    assertEquals(287.0197047, testSystem.getTemperature(), 1e-2);
  }
}
