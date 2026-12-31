package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.util.leachman.NeqSimLeachman;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Pure hydrogen TP flash checks against CoolProp 8.1.0 HEOS, PropsSI("D","T",T,"P",P*1e5,fluid).
 *
 * @author NeqSim
 * @version 1.0
 */
class LeachmanVaporRootTest {
  /**
   * Verify a physical vapor root when the dense trial has no pressure crossing (Colab 486).
   *
   * @param component hydrogen spin isomer
   * @param temperature temperature in K
   * @param pressure absolute pressure in bar
   * @param density HEOS mass density in kg/m3
   */
  @ParameterizedTest
  @CsvSource({"hydrogen,29.5,1.2,1.0294268562", "hydrogen,30,1.2,1.0103301894", "hydrogen,32,1.2,0.9409443667",
      "hydrogen,33.14499,1.2,0.9055816294", "hydrogen,30,0.5,0.4108263419", "hydrogen,31,2,1.6684807790",
      "hydrogen,31,3,2.5965610151", "para-hydrogen,30,1.2,1.0105270942", "ortho-hydrogen,30,1.2,1.0098587897"})
  void vaporOnly(String component, double temperature, double pressure, double density) {
    SystemInterface fluid = new SystemLeachmanEos(temperature, pressure, component, false);
    fluid.addComponent(component, 1.0);
    double feed = fluid.getTotalNumberOfMoles();
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
    assertEquals(feed, fluid.getPhase(0).getNumberOfMolesInPhase(), 1.0e-10);
    assertEquals(density, fluid.getPhase(0).getDensity(), density * 1.0e-4);
    assertEquals(pressure * 100.0, new NeqSimLeachman(fluid.getPhase(0), "").getPressure(), 1.0e-6);
    assertTrue(Double.isFinite(fluid.getEnthalpy()));
  }

  /** The vapor-only decision must leave the dense trial available for the next pressure. */
  @Test
  void pressureCycleRecoversLiquid() {
    SystemInterface fluid = new SystemLeachmanEos(30.0, 1.2);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    for (double pressure : new double[] {1.2, 12.0, 1.2}) {
      fluid.setPressure(pressure);
      ops.TPflash();
      fluid.initProperties();
      assertEquals(1, fluid.getNumberOfPhases());
      assertEquals(pressure == 1.2 ? 1.01033 : 56.9862, fluid.getDensity("kg/m3"), 0.005);
    }
  }

  /** An explicitly requested liquid must still fail if no mechanically stable dense root exists. */
  @Test
  void forcedLiquidCannotReturnVapor() {
    SystemInterface fluid = new SystemLeachmanEos(30.0, 1.2);
    fluid.init(0);
    fluid.setForceSinglePhase(PhaseType.LIQUID);
    RuntimeException error = assertThrows(RuntimeException.class, () -> fluid.init(1));
    assertTrue(error.toString().contains("No mechanically stable liquid Leachman density root"));
  }
}
