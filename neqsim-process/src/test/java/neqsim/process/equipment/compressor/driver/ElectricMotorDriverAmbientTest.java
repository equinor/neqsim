package neqsim.process.equipment.compressor.driver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

/**
 * Verifies the electric motor driver's environmental correction.
 *
 * @author NeqSim
 * @version 1.0
 */
class ElectricMotorDriverAmbientTest {
  /** Altitude reduces available site capacity on both sides of the temperature threshold. */
  @Test
  void altitudeDeratingAppliesWithoutExcessTemperature() {
    ElectricMotorDriver driver = new ElectricMotorDriver(5000.0, 3600.0, 0.96);
    driver.setAltitude(2000.0);
    for (double temperature : new double[] {25.0, 39.0, 40.0}) {
      driver.setAmbientTemperature(temperature);
      assertEquals(0.9, driver.getAmbientDeratingFactor(), 1.0e-12);
    }
  }

  /** Independent temperature and altitude factors compound and preserve the floor. */
  @Test
  void correctionsCombineAndPreserveTheFloor() {
    ElectricMotorDriver driver = new ElectricMotorDriver(5000.0, 3600.0, 0.96);
    driver.setAmbientTemperature(40.0);
    driver.setAltitude(1000.0);
    assertEquals(1.0, driver.getAmbientDeratingFactor(), 1.0e-12);
    driver.setAmbientTemperature(45.0);
    assertEquals(0.9, driver.getAmbientDeratingFactor(), 1.0e-12);
    driver.setAltitude(2000.0);
    assertEquals(0.81, driver.getAmbientDeratingFactor(), 1.0e-12);
    driver.setAmbientTemperature(70.0);
    assertEquals(0.5, driver.getAmbientDeratingFactor(), 1.0e-12);
  }
}
