package neqsim.util.constants;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the reference densities of {@link PureGasDensity} against the equations of state in NeqSim.
 *
 * @author ESOL
 * @version 1.0
 */
class PureGasDensityTest {
  private static final double RELATIVE_TOLERANCE = 1.0e-3;

  @Test
  @DisplayName("The densities in Sm3 agree with SRK and GERG-2008 at 15 C and 1 atm")
  void standardDensitiesAgreeWithEquationsOfState() {
    double standardTemperature = PhysicalConstants.standardStateTemperature;

    assertDensity("CO2", standardTemperature, PureGasDensity.CO2_KG_PER_SM3);
    assertDensity("methane", standardTemperature, PureGasDensity.METHANE_KG_PER_SM3);
  }

  @Test
  @DisplayName("The methane density in Nm3 agrees with SRK and GERG-2008 at 0 C and 1 atm")
  void normalDensityAgreesWithEquationsOfState() {
    assertDensity("methane", PhysicalConstants.normalStateTemperature, PureGasDensity.METHANE_KG_PER_NM3);
  }

  @Test
  @DisplayName("The densities are the values printed in the documentation")
  void densitiesAreTheDocumentedValues() {
    assertEquals(1.8719, PureGasDensity.CO2_KG_PER_SM3, 5.0e-5);
    assertEquals(0.67982, PureGasDensity.METHANE_KG_PER_SM3, 5.0e-6);
    assertEquals(0.71744, PureGasDensity.METHANE_KG_PER_NM3, 5.0e-6);
  }

  /**
   * Checks a reference density against two equations of state to 0.1 %.
   *
   * @param component component name
   * @param temperature temperature in K
   * @param expected reference density in kg/m3
   */
  private static void assertDensity(String component, double temperature, double expected) {
    SystemInterface srk = new SystemSrkEos(temperature, PhysicalConstants.referencePressure);
    SystemInterface gerg = new SystemGERG2008Eos(temperature, PhysicalConstants.referencePressure);

    assertEquals(expected, gasDensity(srk, component), expected * RELATIVE_TOLERANCE);
    assertEquals(expected, gasDensity(gerg, component), expected * RELATIVE_TOLERANCE);
  }

  /**
   * Calculates the density of a pure gas from its compression factor.
   *
   * @param fluid empty fluid at the reference temperature and pressure
   * @param component component name
   * @return density in kg/m3
   */
  private static double gasDensity(SystemInterface fluid, String component) {
    fluid.addComponent(component, 1.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid.getPhase(0).getDensity("kg/m3");
  }
}
