package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemSrkEos;

/** Checks the component reference property units in the fluid properties guide. */
class ComponentReferencePropertyTest extends neqsim.NeqSimTest {
  @Test
  void componentReferenceUnitsMatchExplicitSiConversions() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 1.01325);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("n-heptane", 0.5);
    fluid.setMixingRule("classic");
    ComponentInterface heptane = fluid.getComponent("n-heptane");
    assertEquals(0.690, heptane.getNormalLiquidDensity(), 0.0005);
    assertEquals(1000.0 * heptane.getNormalLiquidDensity(), heptane.getNormalLiquidDensity("kg/m3"), 1e-9);
    ComponentInterface methane = fluid.getComponent("methane");
    assertEquals(46.0, methane.getPC(), 0.2);
    assertEquals(1e5 * methane.getPC(), methane.getPC("Pa"), 1e-6);
  }
}
