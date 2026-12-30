package neqsim.physicalproperties.methods.gasphysicalproperties.viscosity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks viscosity and thermal conductivity of light gases, which corresponding states scale to very hot methane.
 *
 * <p>
 * The reference values for helium, hydrogen and para-hydrogen are from CoolProp 7 at 20 bara.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class LightGasTransportTest {
  /**
   * Calculates the properties of a gas with the default methods.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param names component names
   * @param fractions mole fractions
   * @return fluid with one gas phase
   */
  private static SystemInterface gas(double temperature, double pressure, String[] names, double... fractions) {
    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * Calculates the properties of a pure gas with the default methods.
   *
   * @param name component name
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return fluid with one gas phase
   */
  private static SystemInterface pure(String name, double temperature, double pressure) {
    return gas(temperature, pressure, new String[] {name}, 1.0);
  }

  @ParameterizedTest
  @CsvSource({"helium, 200, 0.1195, 0.03", "helium, 293.15, 0.15489, 0.03", "helium, 423.15, 0.19924, 0.03",
      "para-hydrogen, 200, 0.15784, 0.25", "para-hydrogen, 293.15, 0.19144, 0.25",
      "para-hydrogen, 423.15, 0.24115, 0.25", "ortho-hydrogen, 200, 0.13606, 0.25",
      "ortho-hydrogen, 293.15, 0.18575, 0.25", "ortho-hydrogen, 423.15, 0.24251, 0.25",
      // Handbook value at low pressure
      "neon, 293.15, 0.049, 0.05"})
  void conductivityOfPureGasAgreesWithReference(String name, double temperature, double reference, double tolerance) {
    double conductivity = pure(name, temperature, 20.0).getPhase(0).getThermalConductivity("W/mK");
    assertEquals(reference, conductivity, tolerance * reference);
  }

  @ParameterizedTest
  @CsvSource({"helium, 80, 8.7743, 0.10", "helium, 200, 15.282, 0.03", "helium, 293.15, 19.688, 0.02",
      "helium, 423.15, 25.304, 0.02", "helium, 700, 35.922, 0.02", "hydrogen, 293.15, 8.8106, 0.10",
      "hydrogen, 423.15, 11.345, 0.06", "hydrogen, 700, 16.113, 0.08", "para-hydrogen, 423.15, 11.345, 0.10"})
  void viscosityOfPureGasAgreesWithReference(String name, double temperature, double reference, double tolerance) {
    double viscosity = pure(name, temperature, 20.0).getPhase(0).getViscosity("cP") * 1000.0;
    assertEquals(reference, viscosity, tolerance * reference);
  }

  @ParameterizedTest
  @ValueSource(strings = {"nitrogen", "methane"})
  void mixtureWithHeliumStaysBetweenThePureGases(String other) {
    double previous = pure(other, 293.15, 20.0).getPhase(0).getThermalConductivity("W/mK");
    double helium = pure("helium", 293.15, 20.0).getPhase(0).getThermalConductivity("W/mK");
    for (int percent = 5; percent < 100; percent += 5) {
      double x = percent / 100.0;
      SystemInterface fluid = gas(293.15, 20.0, new String[] {"helium", other}, x, 1.0 - x);
      double conductivity = fluid.getPhase(0).getThermalConductivity("W/mK");
      assertTrue(conductivity > previous, percent + " % helium: " + conductivity);
      assertTrue(conductivity < helium, percent + " % helium: " + conductivity);
      previous = conductivity;
      // Viscosity in micro Pa s: methane 11, nitrogen 18, helium 20
      double viscosity = fluid.getPhase(0).getViscosity("cP") * 1000.0;
      assertTrue(viscosity > 11.0 && viscosity < 20.5, percent + " % helium: " + viscosity);
    }
  }

  @Test
  void viscosityChangesGraduallyWhereTheMethaneEquationIsLeft() {
    // Hydrogen from 0 to 100 °C covers the change from 1,500 to 2,000 K for methane
    double previous = pure("hydrogen", 253.15, 20.0).getPhase(0).getViscosity("cP");
    for (double temperature = 258.15; temperature < 380.0; temperature += 5.0) {
      double viscosity = pure("hydrogen", temperature, 20.0).getPhase(0).getViscosity("cP");
      assertTrue(viscosity > previous && viscosity < 1.025 * previous, temperature + " K: " + viscosity);
      previous = viscosity;
    }
  }

  @Test
  void naturalGasIsNotChanged() {
    // The limit is not reached, so the wrapper must return the corresponding-states value itself
    SystemInterface fluid = pure("methane", 293.15, 20.0);
    assertEquals(1.2345e-5, DiluteGasViscosity.replaceHotReference(fluid.getPhase(0), 1500.0, 1.2345e-5, 1.0e-6), 0.0);
    assertEquals(1.2345e-5, DiluteGasViscosity.replaceHotReference(fluid.getPhase(0), Double.NaN, 1.2345e-5, 1.0e-6),
        0.0);
  }

  @Test
  void missingCriticalVolumeKeepsTheCorrespondingStatesValue() {
    SystemInterface fluid = pure("hydrogen", 293.15, 20.0);
    fluid.getPhase(0).getComponent(0).setCriticalVolume(0.0);
    assertEquals(9.0e-6, DiluteGasViscosity.replaceHotReference(fluid.getPhase(0), 3000.0, 9.0e-6, 0.0), 0.0);
  }

  @Test
  void componentWithZeroMolesDoesNotChangeTheMixture() {
    double expected = DiluteGasViscosity.ofMixture(gas(300.0, 1.0, new String[] {"argon"}, 1.0).getPhase(0));
    SystemInterface fluid = gas(300.0, 1.0, new String[] {"argon", "helium"}, 1.0, 0.0);
    assertEquals(expected, DiluteGasViscosity.ofMixture(fluid.getPhase(0)), 1e-12 * expected);
  }

  @Test
  void neonBoilsAtItsBoilingPoint() throws Exception {
    SystemInterface fluid = new SystemSrkEos(27.1, 1.0);
    fluid.addComponent("neon", 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    assertEquals(1.013, fluid.getPressure(), 0.05);
  }
}
