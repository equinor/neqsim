package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * @author ESOL
 */
class PHFlashTest {
  static neqsim.thermo.system.SystemInterface testSystem = null;
  static ThermodynamicOperations testOps = null;

  /**
   * @throws java.lang.Exception
   */
  @BeforeEach
  void setUp() {
    testSystem = new neqsim.thermo.system.SystemPrEos(243.15, 300.0);
    testSystem.addComponent("methane", 90.0);
    testSystem.addComponent("ethane", 0.0);
    testSystem.addComponent("propane", 0.0);
    testSystem.addComponent("i-butane", 0.0);
    testSystem.addComponent("n-butane", 0.0);
    testSystem.addComponent("i-pentane", 0.0);
    testSystem.addComponent("n-pentane", 0.0);
    testSystem.addComponent("n-hexane", 0.0);
    testSystem.addComponent("nitrogen", 10.0);
    testSystem.setMixingRule("classic");
  }

  /** A hot initial guess must not exclude a two-phase pure ethane target below critical pressure. */
  @Test
  void ethaneCoolingAcrossCriticalTemperature() throws Exception {
    double pressure = 40.66162574297517;
    neqsim.thermo.system.SystemSrkEos reference = new neqsim.thermo.system.SystemSrkEos(295.0, pressure);
    reference.addComponent("ethane", 1.0);
    reference.setMixingRule("classic");
    new ThermodynamicOperations(reference).bubblePointTemperatureFlash();
    reference.init(3);
    double target = -131813.1295 * reference.getMolarMass();
    double vapor = reference.getPhase(0).getEnthalpy("J/mol");
    double liquid = reference.getPhase(1).getEnthalpy("J/mol");
    double quality = (target - liquid) / (vapor - liquid);
    for (double initial : new double[] {295.0, 312.415}) {
      for (double tolerance : new double[] {0.0, 1.0e-9}) {
        neqsim.thermo.system.SystemSrkEos sample = new neqsim.thermo.system.SystemSrkEos(initial, pressure);
        sample.addComponent("ethane", 1.0);
        sample.setMixingRule("classic");
        ThermodynamicOperations operations = new ThermodynamicOperations(sample);
        if (tolerance == 0.0) {
          operations.PHflash(target);
        } else {
          operations.PHflash(target, 0, tolerance);
        }
        assertEquals(2, sample.getNumberOfPhases());
        assertEquals(reference.getTemperature(), sample.getTemperature(), 1.0e-4);
        assertEquals(quality, sample.getBeta(), 1.0e-6);
        assertEquals(target, sample.getEnthalpy(), 1.0e-5);
      }
    }
  }

  @Test
  void testRun() {
    testOps = new ThermodynamicOperations(testSystem);
    testOps.TPflash();
    testSystem.initProperties();
    double enthalpy = testSystem.getEnthalpy();
    testSystem.setPressure(4.0);
    testOps.PHflash(enthalpy);
    assertEquals(enthalpy, testSystem.getEnthalpy(), 1e-2);
  }
}
