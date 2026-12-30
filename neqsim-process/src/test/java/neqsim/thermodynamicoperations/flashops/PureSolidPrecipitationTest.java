package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the flashes of mixtures with one pure solid.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PureSolidPrecipitationTest extends neqsim.NeqSimTest {
  /**
   * Create a CO2-rich mixture without flash.
   *
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @param fractions amounts of CO2, methane, propane and nC10
   * @return fluid that looks for dry ice
   */
  private static SystemInterface co2Mixture(double temperatureC, double pressure, double... fractions) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressure);
    String[] names = {"CO2", "methane", "propane", "nC10"};
    for (int i = 0; i < fractions.length; i++) {
      fluid.addComponent(names[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    fluid.setSolidPhaseCheck("CO2");
    return fluid;
  }

  /**
   * Check that the phases hold the feed and that each component has the same fugacity everywhere.
   *
   * @param fluid flashed fluid
   * @param solid name of the component that can freeze
   */
  private static void assertEquilibrium(SystemInterface fluid, String solid) {
    fluid.init(1);
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      String name = fluid.getPhase(0).getComponent(i).getComponentName();
      double reference = fluid.getPhase(0).getComponent(i).getx()
          * fluid.getPhase(0).getComponent(i).getFugacityCoefficient();
      double amount = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        boolean isSolid = fluid.getPhase(phase).getType() == PhaseType.SOLID;
        double fraction = isSolid && !name.equals(solid) ? 0.0 : fluid.getPhase(phase).getComponent(i).getx();
        amount += fluid.getBeta(phase) * fraction;
        if (fraction > 1.0e-10) {
          assertEquals(1.0, fraction * fluid.getPhase(phase).getComponent(i).getFugacityCoefficient() / reference,
              1.0e-5, name + " in phase " + phase);
        }
      }
      assertEquals(fluid.getPhase(0).getComponent(i).getz(), amount, 2.0e-6, name);
    }
  }

  /** The phases hold the feed for three and four components, where the older solver failed or lost up to 10 %. */
  @Test
  void mixturesHoldTheFeedAndAreInEquilibrium() {
    double[][] feeds = {{0.9, 0.05, 0.05}, {0.2, 0.7, 0.1}, {0.95, 0.04, 0.01}, {0.6, 0.2, 0.1, 0.1}};
    int solids = 0;
    for (double[] feed : feeds) {
      for (double pressure : new double[] {1.5, 5.0, 20.0, 60.0}) {
        for (double temperature = -130.0; temperature <= -70.0; temperature += 15.0) {
          SystemInterface fluid = co2Mixture(temperature, pressure, feed);
          new ThermodynamicOperations(fluid).TPflash();
          if (fluid.hasPhaseType(PhaseType.SOLID)) {
            solids++;
            assertEquilibrium(fluid, "CO2");
          }
          SystemInterface direct = co2Mixture(temperature, pressure, feed);
          new ThermodynamicOperations(direct).TPSolidflash();
          assertEquals(direct.getNumberOfPhases(), fluid.getNumberOfPhases());
          assertEquals(direct.getGibbsEnergy(), fluid.getGibbsEnergy(), 1.0e-3);
        }
      }
    }
    assertTrue(solids > 50, "solids in " + solids + " states");
  }

  /** Gas and dry ice alone are not the stable state of this feed. The oil phase must stay. */
  @Test
  void oilPhaseIsNotLostNextToTheSolid() {
    SystemInterface fluid = co2Mixture(-110.0, 1.5, 0.6, 0.2, 0.1, 0.1);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(3, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.OIL) && fluid.hasPhaseType(PhaseType.GAS));
    assertEquilibrium(fluid, "CO2");
  }

  /**
   * Ice forms only below 0 °C, also where gas and oil are found first and the water phase is missing.
   *
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @param ice true when ice is expected
   */
  @ParameterizedTest
  @CsvSource({"9.6, 7.0, false", "1.4, 16.5, false", "3.1, 27.5, false", "-10.0, 16.5, true", "-30.0, 60.0, true"})
  void iceIsFoundOnlyBelowZero(double temperatureC, double pressure, boolean ice) {
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + temperatureC, pressure);
    fluid.addComponent("methane", 0.65);
    fluid.addComponent("nC10", 0.15);
    fluid.addComponent("water", 0.2);
    fluid.setMixingRule(10);
    fluid.setSolidPhaseCheck("water");
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(ice, fluid.hasPhaseType(PhaseType.SOLID));
    if (ice) {
      assertEquilibrium(fluid, "water");
    }
  }

  /** The ordinary enthalpy flash finds dry ice in a mixture when the solid check is on, and only then. */
  @ParameterizedTest
  @CsvSource({"0.95, 0.05, 0.0, -74.2, 0.289", "0.90, 0.05, 0.05, -75.2, 0.291"})
  void enthalpyFlashFindsDryIceInMixtures(double co2, double methane, double propane, double temperatureC,
      double solid) {
    for (boolean check : new boolean[] {true, false}) {
      SystemInterface fluid = propane > 0.0 ? co2Mixture(15.0, 100.0, co2, methane, propane)
          : co2Mixture(15.0, 100.0, co2, methane);
      fluid.setSolidPhaseCheck(false);
      if (check) {
        fluid.setSolidPhaseCheck("CO2");
      }
      ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
      operations.TPflash();
      fluid.init(3);
      double enthalpy = fluid.getEnthalpy();
      fluid.setPressure(1.5);
      operations.PHflash(enthalpy, 0);
      fluid.init(3);
      assertEquals(enthalpy, fluid.getEnthalpy(), 1.0e-2);
      assertEquals(check, fluid.hasPhaseType(PhaseType.SOLID));
      if (check) {
        assertEquals(temperatureC, fluid.getTemperature("C"), 0.5);
        assertEquals(solid, fluid.getPhase(PhaseType.SOLID).getBeta(), 0.01);
      } else {
        assertTrue(fluid.getTemperature("C") < temperatureC - 5.0);
      }
    }
  }

  /** An impossible enthalpy is refused, also through the ordinary enthalpy flash with a tolerance. */
  @Test
  void impossibleEnthalpyIsRefused() {
    SystemInterface fluid = co2Mixture(-20.0, 10.0, 0.9, 0.1);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    assertThrows(IllegalArgumentException.class, () -> operations.PHflash(Double.NaN, 0));
    assertThrows(IllegalStateException.class, () -> operations.PHflash(-1.0e9, 0, 1.0e-6));
  }

  /** The search is not for one component alone. */
  @Test
  void pureFluidIsNotSupported() {
    assertFalse(PureSolidPrecipitation.supports(co2Mixture(-20.0, 10.0, 1.0)));
    assertTrue(PureSolidPrecipitation.supports(co2Mixture(-20.0, 10.0, 0.9, 0.1)));
  }
}
