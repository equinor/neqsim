package neqsim.util.generator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.HashMap;
import java.util.Map;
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
   * Verifies each canonical series matches the corresponding SystemProperties map.
   */
  @Test
  void calculateSystemPropertiesMatchesPerPointSystemPropertiesMap() {
    double[] temps = new double[] {280.0, 290.0};
    double[] pres = new double[] {10.0, 20.0};
    PropertyGenerator generator = new PropertyGenerator(createFluid(), temps, pres);
    HashMap<String, double[]> actual = generator.calculateSystemProperties();

    assertNotNull(actual);
    for (int i = 0; i < temps.length; i++) {
      SystemInterface reference = createFluid();
      reference.setTemperature(temps[i]);
      reference.setPressure(pres[i]);
      new ThermodynamicOperations(reference).TPflash();
      reference.init(2);
      reference.initPhysicalProperties();
      HashMap<String, Double> expected = reference.getProperties().getProperties();

      assertEquals(expected.size(), actual.size());
      for (Map.Entry<String, Double> property : expected.entrySet()) {
        assertTrue(actual.containsKey(property.getKey()));
        double value = actual.get(property.getKey())[i];
        if (property.getValue().isNaN()) {
          assertTrue(Double.isNaN(value), property.getKey());
        } else {
          assertEquals(property.getValue().doubleValue(), value, 0.0, property.getKey());
        }
      }
    }
    assertEquals(SystemProperties.getPropertyNames().length, actual.size());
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
