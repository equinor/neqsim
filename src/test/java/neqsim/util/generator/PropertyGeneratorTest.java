package neqsim.util.generator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.HashMap;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemProperties;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for PT property sweeps using PropertyGenerator.
 *
 * @author NeqSim contributors
 * @version $Id: $Id
 */
public class PropertyGeneratorTest {
  /**
   * Verifies the legacy property names and series lengths remain available.
   */
  @Test
  @SuppressWarnings("deprecation")
  void testCalculate() {
    SystemInterface fluid = createFluid();
    double[] temps = new double[] {280.0, 290.0};
    double[] pres = new double[] {10.0, 20.0};
    PropertyGenerator generator = new PropertyGenerator(fluid, temps, pres);
    HashMap<String, double[]> properties = generator.calculate();

    assertTrue(properties.containsKey("Cp[J/molK]"));
    assertTrue(properties.containsKey("viscosity[kg/msec]"));
    assertEquals(temps.length, properties.get("Cp[J/molK]").length);
  }

  /**
   * Verifies each canonical series matches the corresponding SystemProperties value.
   */
  @Test
  void calculateSystemPropertiesMatchesPerPointSystemPropertiesValues() {
    double[] temps = new double[] {280.0, 290.0};
    double[] pres = new double[] {10.0, 20.0};
    PropertyGenerator generator = new PropertyGenerator(createFluid(), temps, pres);
    HashMap<String, double[]> actual = generator.calculateSystemProperties();

    assertNotNull(actual);
    String[] names = SystemProperties.getPropertyNames();
    for (int i = 0; i < temps.length; i++) {
      SystemInterface reference = createFluid();
      reference.setTemperature(temps[i]);
      reference.setPressure(pres[i]);
      new ThermodynamicOperations(reference).TPflash();
      reference.init(2);
      reference.initPhysicalProperties();
      Double[] expected = reference.getProperties().getValues();

      assertEquals(expected.length, actual.size());
      for (int j = 0; j < names.length; j++) {
        assertTrue(actual.containsKey(names[j]));
        double value = actual.get(names[j])[i];
        if (expected[j].isNaN()) {
          assertTrue(Double.isNaN(value), names[j]);
        } else {
          assertEquals(expected[j].doubleValue(), value, 1e-8 * Math.max(1.0, Math.abs(expected[j])), names[j]);
        }
      }
    }
    assertEquals(SystemProperties.getPropertyNames().length, actual.size());
  }

  /**
   * Verifies a gas-to-liquid sweep keeps the same property series when the gas phase disappears.
   */
  @Test
  void calculateSystemPropertiesHandlesPhaseDisappearance() {
    SystemInterface fluid = new SystemSrkEos(150.0, 1.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    PropertyGenerator generator = new PropertyGenerator(fluid, new double[] {150.0, 150.0}, new double[] {1.0, 50.0});

    HashMap<String, double[]> actual = generator.calculateSystemProperties();

    assertEquals(SystemProperties.getPropertyNames().length, actual.size());
    assertTrue(Double.isFinite(actual.get("gas Density [kg/m3]")[0]));
    assertTrue(Double.isNaN(actual.get("gas Density [kg/m3]")[1]));
    assertEquals(1.0e5, actual.get("Mix Pressure [Pa]")[0], 1e-6);
    assertEquals(50.0e5, actual.get("Mix Pressure [Pa]")[1], 1e-6);
  }

  /**
   * Verifies mismatched input arrays are rejected.
   */
  @Test
  void calculateSystemPropertiesRejectsDifferentArrayLengths() {
    PropertyGenerator generator = new PropertyGenerator(createFluid(), new double[] {280.0}, new double[0]);

    assertThrows(IllegalArgumentException.class, generator::calculateSystemProperties);
  }

  /**
   * Creates the fluid used by the property-generator tests.
   *
   * @return initialized fluid composition
   */
  private SystemInterface createFluid() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 45.0, 22.0);
    fluid.addComponent("water", 0.1);
    fluid.addComponent("nitrogen", 0.02);
    fluid.addComponent("CO2", 0.03);
    fluid.addComponent("H2S", 0.01);
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("ethane", 0.04);
    fluid.addComponent("propane", 0.03);
    fluid.addComponent("i-butane", 0.02);
    fluid.addComponent("n-butane", 0.01);
    fluid.addComponent("i-pentane", 0.01);
    fluid.addComponent("n-pentane", 0.01);
    fluid.addComponent("n-hexane", 0.01);
    fluid.addComponent("nC10", 0.1);
    fluid.setMixingRule(2);
    fluid.useVolumeCorrection(true);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }
}
