package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Equilibrium regressions for poorly seeded mixture pressure flashes.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class MixtureSaturationPressureTest {
  /**
   * Compare derivative and successive-substitution bubble pressures on the same feed.
   *
   * @param temperature temperature in K
   * @param methane methane mole fraction
   * @param srk whether to use SRK instead of PR
   * @throws IsNaNException if a subcritical flash fails
   */
  @ParameterizedTest
  @CsvSource({"200,0.8,false", "220,0.9,false", "300,0.5,false", "200,0.8,true", "300,0.5,true"})
  void bubbleFromLowPressure(double temperature, double methane, boolean srk) throws IsNaNException {
    SystemInterface fluid = binary(temperature, 1.0, methane, srk);
    SystemInterface reference = fluid.clone();
    new ThermodynamicOperations(reference).bubblePointPressureFlash(false);
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(true);
    assertEquals(reference.getPressure(), fluid.getPressure(), 2e-4);
    assertEquilibrium(fluid);
  }

  /**
   * Check direct and public HC dew flashes against the low-pressure dew root.
   *
   * @param pressure initial pressure in bara
   * @throws IsNaNException if the dispatcher rejects a physical dew point
   */
  @ParameterizedTest
  @ValueSource(doubles = {1, 50, 100, 200})
  void dewPressureIndependentOfSeed(double pressure) throws IsNaNException {
    SystemInterface fluid = binary(300, pressure, 0.5, false);
    HCdewPointPressureFlash dew = new HCdewPointPressureFlash(fluid);
    dew.run();
    assertFalse(dew.isSuperCritical());
    assertEquals(5.43431, fluid.getPressure(), 1e-4);
    assertEquilibrium(fluid);
    assertTrue(fluid.getBeta(0) > 0.999999);
    SystemInterface cold = binary(250, pressure, 0.2, false);
    new ThermodynamicOperations(cold).dewPointPressureFlashHC();
    assertTrue(cold.getPressure() > 0 && cold.getPressure() < 1.0);
    assertEquilibrium(cold);
  }

  /** A single-phase mixture cannot pass the hydrocarbon dew-pressure solver as a trivial root. */
  @Test
  void supercriticalMixtureFailsExplicitly() {
    SystemInterface fluid = binary(600, 50, 0.5, false);
    assertThrows(IsNaNException.class, () -> new ThermodynamicOperations(fluid).dewPointPressureFlashHC());
    assertEquals(50.0, fluid.getPressure(), 0.0);
  }

  /**
   * Verify distinct phase compositions and equality of component fugacities.
   *
   * @param fluid saturation result
   */
  private static void assertEquilibrium(SystemInterface fluid) {
    fluid.init(1);
    assertTrue(Math.abs(fluid.getPhase(0).getComponent(0).getx() - fluid.getPhase(1).getComponent(0).getx()) > 1e-3);
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      double vapor = fluid.getPhase(0).getComponent(i).getx()
          * fluid.getPhase(0).getComponent(i).getFugacityCoefficient();
      double liquid = fluid.getPhase(1).getComponent(i).getx()
          * fluid.getPhase(1).getComponent(i).getFugacityCoefficient();
      assertEquals(0.0, Math.log(vapor / liquid), 2e-6);
    }
  }

  /**
   * Create the methane/n-butane reproducer.
   *
   * @param t temperature in K
   * @param p pressure in bara
   * @param methane methane mole fraction
   * @param srk whether to use SRK
   * @return binary feed
   */
  private static SystemInterface binary(double t, double p, double methane, boolean srk) {
    SystemInterface fluid = srk ? new SystemSrkEos(t, p) : new SystemPrEos(t, p);
    fluid.addComponent("methane", methane);
    fluid.addComponent("n-butane", 1.0 - methane);
    fluid.setMixingRule("classic");
    return fluid;
  }

  @ParameterizedTest
  @CsvSource({"true,true,29.832946", "true,false,29.755304", "false,true,29.651406", "false,false,29.574048"})
  void propaneRichPressure(boolean srk, boolean bubble, double expected) throws IsNaNException {
    for (double initial : new double[] {1.0, 10.0, 25.0, 29.0, 30.0, 35.0}) {
      SystemInterface fluid = srk ? new SystemSrkEos(350.0, initial) : new SystemPrEos(350.0, initial);
      fluid.addComponent("propane", 0.999);
      fluid.addComponent("n-pentane", 0.001);
      fluid.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      if (bubble) {
        ops.bubblePointPressureFlash(false);
      } else {
        ops.dewPointPressureFlash();
      }
      assertEquals(expected, fluid.getPressure(), 1e-5);
      assertTrue(fluid.getBeta(bubble ? 1 : 0) > 0.999999);
      assertTrue(fluid.getPhase(0).getMolarVolume() > 1.1 * fluid.getPhase(1).getMolarVolume());
      for (int i = 0; i < 2; i++) {
        double vapor = fluid.getPhase(0).getComponent(i).getx()
            * fluid.getPhase(0).getComponent(i).getFugacityCoefficient();
        double liquid = fluid.getPhase(1).getComponent(i).getx()
            * fluid.getPhase(1).getComponent(i).getFugacityCoefficient();
        assertEquals(0.0, Math.log(vapor / liquid), 2e-6);
      }
    }
  }

  @Test
  void pressureRestartDoesNotAcceptSupercriticalTrivialRoot() {
    SystemInterface fluid = new SystemSrkEos(600.0, 10.0);
    fluid.addComponent("propane", 0.999);
    fluid.addComponent("n-pentane", 0.001);
    fluid.setMixingRule("classic");
    assertThrows(IsNaNException.class,
        () -> new ThermodynamicOperations(fluid.clone()).bubblePointPressureFlash(false));
    assertThrows(IsNaNException.class, () -> new ThermodynamicOperations(fluid.clone()).dewPointPressureFlash());
  }
}
