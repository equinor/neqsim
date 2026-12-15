package neqsim.standards.gasquality;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class Standard_ISO6578Test extends neqsim.NeqSimTest {
  SystemInterface testSystem;

  @BeforeEach
  void setUp() {
    testSystem = new SystemSrkEos(273.15 - 160.0, 1.0);
    testSystem.addComponent("nitrogen", 0.006538);
    testSystem.addComponent("methane", 0.91863);
    testSystem.addComponent("ethane", 0.058382);
    testSystem.addComponent("propane", 0.011993);
    // testSystem.addComponent("i-butane", 0.00);
    testSystem.addComponent("n-butane", 0.003255);
    testSystem.addComponent("i-pentane", 0.000657);
    testSystem.addComponent("n-pentane", 0.000545);
  }

  @Test
  void testCalculate() {
    SystemInterface testSystem = new SystemSrkEos(273.15 - 160.0, 1.0);
    testSystem.addComponent("nitrogen", 0.006538);
    testSystem.addComponent("methane", 0.91863);
    testSystem.addComponent("ethane", 0.058382);
    testSystem.addComponent("propane", 0.011993);
    // testSystem.addComponent("i-butane", 0.00);
    testSystem.addComponent("n-butane", 0.003255);
    testSystem.addComponent("i-pentane", 0.000657);
    testSystem.addComponent("n-pentane", 0.000545);

    testSystem.createDatabase(true);
    // testSystem.setMultiphaseWaxCheck(true);
    testSystem.setMixingRule(2);

    testSystem.init(0);
    Standard_ISO6578 standard = new Standard_ISO6578(testSystem); // testSystem);
    standard.calculate();
    // testSystem.display();

    Assertions.assertEquals(0.30930700620842033, standard.getCorrFactor1());
    // ((Standard_ISO6578) standard).useISO6578VolumeCorrectionFacotrs(false);

    standard.calculate();
    Assertions.assertEquals(0.30930700620842033, standard.getCorrFactor1());
    // testSystem.display();
  }

  @Test
  @Disabled
  void testDisplay() {
    Standard_ISO6578 s = new Standard_ISO6578(null);
    s.display("test");

    s = new Standard_ISO6578(testSystem);
    s.display("test");
  }

  /**
   * Verify that ethane increases saturated liquid density at the same pressure.
   *
   * @throws Exception if the bubble flash fails
   */
  @Test
  void ethaneRaisesDensity() throws Exception {
    double previous = 0.0;
    for (double ethane : new double[] {0.0, 0.05, 0.10}) {
      SystemInterface fluid = new SystemSrkEos(111.0, 1.013);
      fluid.addComponent("methane", 1.0 - ethane);
      if (ethane > 0.0) {
        fluid.addComponent("ethane", ethane);
      }
      fluid.setMixingRule(2);
      new ThermodynamicOperations(fluid).bubblePointTemperatureFlash();
      Standard_ISO6578 standard = new Standard_ISO6578(fluid);
      standard.calculate();
      double density = standard.getValue("density");
      Assertions.assertTrue(density > previous + 10.0);
      previous = density;
    }
  }

  /**
   * A bubble flash should leave the LNG assay in the liquid and enrich nitrogen in the gas.
   *
   * @throws Exception if the bubble flash fails
   */
  @Test
  void densityUsesLiquidAfterFlash() throws Exception {
    testSystem.setMixingRule(2);
    new ThermodynamicOperations(testSystem).bubblePointTemperatureFlash();
    Standard_ISO6578 standard = new Standard_ISO6578(testSystem);
    standard.calculate();
    double density = standard.getValue("density");
    Assertions.assertTrue(density > 440 && density < 470, "Liquid density was " + density);
    testSystem.init(0);
    standard.calculate();
    Assertions.assertEquals(standard.getValue("density"), density, 0.01);
  }
}
