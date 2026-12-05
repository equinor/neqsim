package neqsim.process.ml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.StateVector;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Verifies that equipment observations initialize the properties they read.
 *
 * @author ESOL
 * @version 1.0
 */
class EquipmentStateAdapterTest {
  /**
   * Compare a stream observation with independently initialized reference properties.
   */
  @Test
  void basicObservationAfterPhysicalPropertyReset() {
    SystemInterface fluid = new SystemSrkEos(300.0, 30.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    SystemInterface reference = fluid.clone();
    reference.initProperties();
    fluid.resetPhysicalProperties();

    StateVector state = new EquipmentStateAdapter(new Stream("feed", fluid)).getStateVector();

    assertTrue(state.getValue("density") > 0.0);
    assertEquals(reference.getDensity("kg/m3"), state.getValue("density"), 1e-8);
    assertEquals(reference.getEnthalpy("kJ/kg"), state.getValue("enthalpy"), 1e-8);
    assertEquals(300.0, fluid.getTemperature("K"), 1e-8);
    assertEquals(30.0, fluid.getPressure("bara"), 1e-8);
  }

  /**
   * Compare gas and oil separator observations after clearing physical-property caches.
   */
  @Test
  void separatorObservationAfterPhysicalPropertyReset() {
    SystemInterface fluid = new SystemSrkEos(300.0, 30.0);
    fluid.addComponent("methane", 0.7);
    fluid.addComponent("n-heptane", 0.3);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    Separator separator = new Separator("separator", feed);
    separator.run();
    SystemInterface separated = separator.getThermoSystem();
    SystemInterface reference = separated.clone();
    reference.initProperties();
    assertTrue(reference.hasPhaseType("gas"));
    assertTrue(reference.hasPhaseType("oil"));
    separated.resetPhysicalProperties();

    StateVector state = EquipmentStateAdapter.forSeparator(separator).getStateVector();

    assertEquals(reference.getPhase("gas").getDensity("kg/m3"), state.getValue("gas_density"), 1e-8);
    assertEquals(reference.getPhase("oil").getDensity("kg/m3"), state.getValue("oil_density"), 1e-8);
    assertEquals(reference.getPhase("gas").getViscosity("kg/msec") * 1e6, state.getValue("gas_viscosity"), 1e-8);
    assertEquals(reference.getPhase("oil").getViscosity("kg/msec") * 1e3, state.getValue("oil_viscosity"), 1e-8);
  }
}
