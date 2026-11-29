package neqsim.thermo.util.accelerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests of the pressure-enthalpy flash on the flat-array kernels.
 *
 * @author NeqSim
 * @version 1.0
 */
public class CubicEosEnthalpyFlashTest {
  /**
   * Fill a fluid with a gas condensate.
   *
   * @param fluid the fluid to fill
   * @return the same fluid with the mixing rule set
   */
  private static SystemInterface gasCondensate(SystemInterface fluid) {
    fluid.addComponent("nitrogen", 0.5);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("methane", 70.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("n-butane", 3.0);
    fluid.addComponent("n-pentane", 2.5);
    fluid.addComponent("n-heptane", 5.0);
    fluid.addComponent("nC10", 4.0);
    fluid.setMixingRule(2);
    return fluid;
  }

  /**
   * Get the overall mole fractions of a fluid.
   *
   * @param fluid the fluid
   * @return the mole fraction of every component
   */
  private static double[] composition(SystemInterface fluid) {
    double[] composition = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < composition.length; i++) {
      composition[i] = fluid.getPhase(0).getComponent(i).getNumberOfmoles() / fluid.getTotalNumberOfMoles();
    }
    return composition;
  }

  /**
   * Compare the kernel temperature with the temperature of the state the enthalpy was taken from, on a grid that
   * covers gas, liquid, two-phase and near-critical states.
   *
   * @param fluid the fluid model
   * @return the number of grid points the kernel declined, which the caller hands to the ordinary flash
   */
  private static int compareOnGrid(SystemInterface fluid) {
    CubicEosEnthalpyFlash flash = new CubicEosEnthalpyFlash(fluid);
    double[] composition = composition(fluid);
    int declined = 0;
    int twoPhase = 0;
    int solved = 0;
    for (int it = 0; it < 14; it++) {
      for (int ip = 0; ip < 12; ip++) {
        double temperature = 200.0 + 20.0 * it;
        double pressure = 2.0 + 18.0 * ip;
        SystemInterface state = fluid.clone();
        state.setTemperature(temperature);
        state.setPressure(pressure);
        new ThermodynamicOperations(state).TPflash();
        state.init(2);
        double specificEnthalpy = state.getEnthalpy() / (state.getTotalNumberOfMoles() * state.getMolarMass());
        double guess = temperature + ((it + ip) % 2 == 0 ? 25.0 : -25.0);
        if (!flash.solve(pressure, specificEnthalpy, guess, composition)) {
          assertNotNull(flash.getFailureReason());
          assertTrue(Double.isNaN(flash.getTemperature()));
          declined++;
          continue;
        }
        solved++;
        if (state.getNumberOfPhases() > 1) {
          twoPhase++;
        }
        assertNull(flash.getFailureReason());
        assertEquals(temperature, flash.getTemperature(), 1.0e-6,
            "T=" + temperature + " K, P=" + pressure + " bara, phases=" + state.getNumberOfPhases());
        assertTrue(flash.getEnthalpySlope() > 0.0);
        assertTrue(flash.getNumberOfFlashes() <= 60);
      }
    }
    assertTrue(solved > 150, "solved points: " + solved);
    assertTrue(twoPhase > 40, "two-phase points: " + twoPhase);
    return declined;
  }

  /**
   * The SRK kernel temperature equals the temperature of the ordinary flash state with the same enthalpy.
   */
  @Test
  public void testSrkGrid() {
    int declined = compareOnGrid(gasCondensate(new SystemSrkEos(300.0, 50.0)));
    assertTrue(declined <= 8, "declined points: " + declined);
  }

  /**
   * The PR kernel temperature equals the temperature of the ordinary flash state with the same enthalpy.
   */
  @Test
  public void testPrGrid() {
    int declined = compareOnGrid(gasCondensate(new SystemPrEos(300.0, 50.0)));
    assertTrue(declined <= 8, "declined points: " + declined);
  }

  /**
   * A start temperature at the answer and a repeated call converge in a few flashes.
   */
  @Test
  public void testWarmStart() {
    SystemInterface fluid = gasCondensate(new SystemSrkEos(300.0, 50.0));
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(2);
    double specificEnthalpy = fluid.getEnthalpy() / (fluid.getTotalNumberOfMoles() * fluid.getMolarMass());
    double[] composition = composition(fluid);
    CubicEosEnthalpyFlash flash = new CubicEosEnthalpyFlash(fluid);
    assertTrue(flash.solve(20.0, specificEnthalpy, 300.0, composition));
    double outlet = flash.getTemperature();
    assertTrue(outlet < 300.0, "isenthalpic expansion of this fluid cools: " + outlet);
    assertTrue(flash.solve(20.0, specificEnthalpy * (1.0 + 1.0e-6), outlet, composition));
    assertTrue(flash.getNumberOfFlashes() <= 4, "flashes: " + flash.getNumberOfFlashes());
    assertEquals(outlet, flash.getTemperature(), 1.0e-3);
  }

  /**
   * Fluids outside the kernel model and invalid input are declined, not calculated.
   */
  @Test
  public void testUnsupportedAndInvalidInput() {
    SystemInterface wet = new SystemSrkEos(300.0, 50.0);
    wet.addComponent("methane", 90.0);
    wet.addComponent("water", 10.0);
    wet.setMixingRule(2);
    assertNotNull(CubicEosEnthalpyFlash.unsupportedReason(wet));
    assertThrows(UnsupportedOperationException.class, () -> new CubicEosEnthalpyFlash(wet));

    SystemInterface fluid = gasCondensate(new SystemSrkEos(300.0, 50.0));
    assertNull(CubicEosEnthalpyFlash.unsupportedReason(fluid));
    CubicEosEnthalpyFlash flash = new CubicEosEnthalpyFlash(fluid);
    assertFalse(flash.solve(20.0, 1.0e5, 300.0, new double[2]));
    assertFalse(flash.solve(-1.0, 1.0e5, 300.0, new double[fluid.getNumberOfComponents()]));
    double[] composition = composition(fluid);
    assertFalse(flash.solve(20.0, 1.0e12, 300.0, composition));
    assertNotNull(flash.getFailureReason());
  }
}
