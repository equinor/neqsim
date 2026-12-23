package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Gas injection into a reservoir with and without a gas phase (NeqSim-Colab #607).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SimpleReservoirGasInjectorTest {
  /**
   * Creates an oil tank at 85 °C and 235 bara.
   *
   * @param gasVolume initial gas volume in m3. A positive value uses an oil with enough methane for a gas phase.
   * @return the reservoir
   */
  private static SimpleReservoir tank(double gasVolume) {
    SystemInterface fluid = new SystemSrkEos(358.15, 235.0);
    fluid.addComponent("nitrogen", 0.5);
    fluid.addComponent("methane", gasVolume > 0.0 ? 90.0 : 30.0);
    fluid.addComponent("ethane", 5.0);
    fluid.addComponent("propane", 5.0);
    fluid.addTBPfraction("C7", 10.0, 0.092, 0.73);
    fluid.addTBPfraction("C15", 50.0, 0.206, 0.83);
    fluid.addComponent("water", 20.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    SimpleReservoir reservoir = new SimpleReservoir("tank");
    reservoir.setReservoirFluid(fluid, gasVolume, 1.0e7, 1.0e6);
    return reservoir;
  }

  /**
   * Creates a lean gas, listed in another order than the reservoir fluid.
   *
   * @return the injection gas
   */
  private static SystemInterface leanGas() {
    SystemInterface gas = new SystemSrkEos(288.15, 10.0);
    gas.addComponent("ethane", 5.0);
    gas.addComponent("methane", 94.0);
    gas.addComponent("nitrogen", 1.0);
    gas.setMixingRule(2);
    return gas;
  }

  /** The injector carries the given gas although the tank has no gas phase, and the tank receives exactly that gas. */
  @Test
  void injectsGivenGasIntoUndersaturatedOil() {
    SimpleReservoir reservoir = tank(0.0);
    assertFalse(reservoir.getReservoirFluid().hasPhaseType("gas"));
    StreamInterface injection = reservoir.addGasInjector("GI-1", leanGas());
    injection.setFlowRate(1.0, "MSm3/day");
    injection.run();

    assertTrue(injection.getFluid().hasPhaseType("gas"));
    assertEquals(1, injection.getFluid().getNumberOfPhases());
    assertEquals(0.94, injection.getFluid().getComponent("methane").getz(), 1.0e-10);
    assertEquals(0.05, injection.getFluid().getComponent("ethane").getz(), 1.0e-10);
    assertEquals(0.01, injection.getFluid().getComponent("nitrogen").getz(), 1.0e-10);
    assertEquals(0.0, injection.getFluid().getComponent("C15_PC").getz(), 1.0e-10);
    assertEquals(1.0, injection.getFlowRate("MSm3/day"), 1.0e-6);

    SystemInterface fluid = reservoir.getReservoirFluid();
    int components = fluid.getNumberOfComponents();
    double[] before = new double[components];
    for (int i = 0; i < components; i++) {
      before[i] = fluid.getComponent(i).getNumberOfmoles();
    }
    double pressure = fluid.getPressure("bara");
    double seconds = 10.0 * 24.0 * 3600.0;
    double[] rate = new double[components];
    for (int i = 0; i < components; i++) {
      rate[i] = injection.getFluid().getComponent(i).getNumberOfmoles();
    }
    reservoir.runTransient(seconds, UUID.randomUUID());
    for (int i = 0; i < components; i++) {
      assertEquals(before[i] + rate[i] * seconds, reservoir.getReservoirFluid().getComponent(i).getNumberOfmoles(),
          1.0e-6 * before[i]);
    }
    assertTrue(reservoir.getReservoirFluid().getPressure("bara") > pressure);
    assertEquals(0.94, injection.getFluid().getComponent("methane").getz(), 1.0e-10);
  }

  /** The caller keeps an unchanged injection gas. */
  @Test
  void doesNotChangeTheInjectionGas() {
    SystemInterface gas = leanGas();
    tank(0.0).addGasInjector("GI-1", gas);
    assertEquals(3, gas.getNumberOfComponents());
    assertEquals(100.0, gas.getTotalNumberOfMoles(), 1.0e-10);
    assertEquals(10.0, gas.getPressure("bara"), 1.0e-12);
  }

  /** A component that is not in the reservoir fluid is refused, and no well is added. */
  @Test
  void refusesComponentThatTheReservoirLacks() {
    SimpleReservoir reservoir = tank(0.0);
    SystemInterface gas = new SystemSrkEos(288.15, 10.0);
    gas.addComponent("methane", 90.0);
    gas.addComponent("CO2", 10.0);
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> reservoir.addGasInjector("GI-1", gas));
    assertTrue(error.getMessage().contains("CO2"));
    assertTrue(reservoir.getInletStreams().isEmpty());
  }

  /** With a gas phase the one-argument method still uses the reservoir gas. */
  @Test
  void defaultInjectorUsesReservoirGas() {
    SimpleReservoir reservoir = tank(1.0e6);
    SystemInterface fluid = reservoir.getReservoirFluid();
    assertTrue(fluid.hasPhaseType("gas"));
    StreamInterface injection = reservoir.addGasInjector("GI-1");
    assertEquals(fluid.getPhase("gas").getComponent("methane").getx(),
        injection.getFluid().getComponent("methane").getz(), 1.0e-8);
  }

  /** The example in docs/process/equipment/reservoirs.md. */
  @Test
  void documentationExample() {
    SimpleReservoir reservoir = tank(0.0);
    SystemInterface leanGas = new SystemSrkEos(288.15, 10.0);
    leanGas.addComponent("methane", 95.0);
    leanGas.addComponent("ethane", 5.0);
    StreamInterface injection = reservoir.addGasInjector("GI-1", leanGas);
    injection.setFlowRate(1.0, "MSm3/day");
    injection.run();
    assertTrue(injection.getFluid().hasPhaseType("gas"));
  }
}
