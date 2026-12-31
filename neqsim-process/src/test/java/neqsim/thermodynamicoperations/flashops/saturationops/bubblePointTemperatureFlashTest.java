package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class bubblePointTemperatureFlashTest {
  private static final Logger logger = LogManager.getLogger(bubblePointTemperatureFlashTest.class);

  /** Logger object for class. */

  @Test
  void testRun() {
    SystemSrkEos fluid0_HC = new SystemSrkEos();
    fluid0_HC.addComponent("methane", 0.7);
    fluid0_HC.addComponent("ethane", 0.1);
    fluid0_HC.addComponent("propane", 0.1);
    fluid0_HC.addComponent("n-butane", 0.1);
    fluid0_HC.setMixingRule("classic");

    fluid0_HC.setPressure(10.0, "bara");
    fluid0_HC.setTemperature(-150.0, "C");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid0_HC);
    try {
      ops.bubblePointTemperatureFlash();
    } catch (Exception e) {
      logger.error(e.getMessage());
    }
    assertEquals(-117.7205968083, fluid0_HC.getTemperature("C"), 1e-2);
  }

  @Test
  void testPureHydrogenBubblePoint() throws Exception {
    SystemSrkEos hydrogen = new SystemSrkEos(20.0, 1.01325);
    hydrogen.addComponent("hydrogen", 1.0);
    hydrogen.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(hydrogen);
    operations.bubblePointTemperatureFlash();

    assertEquals(20.5414083, hydrogen.getTemperature(), 1e-6);
    assertEquals(20.369, hydrogen.getTemperature(), 0.5);
    assertEquals(13.8033, hydrogen.getPhase(0).getComponent("hydrogen").getTriplePointTemperature(), 1e-4);
    assertEquals(0.07041, hydrogen.getPhase(0).getComponent("hydrogen").getTriplePointPressure(), 1e-5);
  }

  @Test
  void testPureComponentBubblePointRegressions() throws Exception {
    assertPureComponentBubblePoint("methane", 110.0, 112.0058529);
    assertPureComponentBubblePoint("nitrogen", 77.0, 77.4963520);
    assertPureComponentBubblePoint("propane", 230.0, 231.2682138);
  }

  /**
   * Check the reported hot and cold starts against an independent pressure flash.
   *
   * @param name component name
   * @param pressure requested pressure in bara
   * @param start initial temperature in kelvin
   * @param dew whether to use the dew point entry point
   * @param expected approximate saturation temperature in kelvin
   * @throws Exception if either saturation flash fails
   */
  @ParameterizedTest
  @CsvSource({"propane,30.63,200,false,351.3", "propane,30.63,340,false,351.3", "n-heptane,12.42,400,false,486.0",
      "n-heptane,12.42,480,false,486.0", "propane,21.34,200,false,332.84", "propane,25,200,true,340.71",
      "propane,41,200,false,367.74"})
  void pureTemperatureRequiresDistinctRoots(String name, double pressure, double start, boolean dew, double expected)
      throws Exception {
    SystemSrkEos fluid = new SystemSrkEos(start, pressure);
    fluid.addComponent(name, 1.0);
    fluid.setMixingRule("classic");
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    if (dew) {
      operations.dewPointTemperatureFlash();
    } else {
      operations.bubblePointTemperatureFlash();
    }

    assertEquals(expected, fluid.getTemperature(), 0.5);
    assertEquals(pressure, fluid.getPressure(), 1.0e-9);
    fluid.initProperties();
    assertTrue(fluid.getPhase(0).getDensity("kg/m3") < 0.99 * fluid.getPhase(1).getDensity("kg/m3"));
    assertEquals(fluid.getPhase(0).getComponent(0).getFugacityCoefficient(),
        fluid.getPhase(1).getComponent(0).getFugacityCoefficient(), 1.0e-6);
    SystemSrkEos inverse = new SystemSrkEos(fluid.getTemperature(), 1.0);
    inverse.addComponent(name, 1.0);
    inverse.setMixingRule("classic");
    new ThermodynamicOperations(inverse).bubblePointPressureFlash(false);
    assertEquals(pressure, inverse.getPressure(), 1.0e-4);
  }

  private void assertPureComponentBubblePoint(String componentName, double initialTemperature,
      double expectedTemperature) throws Exception {
    SystemSrkEos fluid = new SystemSrkEos(initialTemperature, 1.01325);
    fluid.addComponent(componentName, 1.0);
    fluid.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.bubblePointTemperatureFlash();

    assertEquals(expectedTemperature, fluid.getTemperature(), 1e-6);
  }

}
