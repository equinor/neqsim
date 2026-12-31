package neqsim.thermo.util.humidair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link HumidAir}.
 *
 * <p>
 * All quantities are in SI units unless otherwise noted.
 * </p>
 */
class HumidAirTest {
  /**
   * Validate humidity ratio calculation.
   *
   * <p>
   * Inputs: temperature in Kelvin, pressure in Pascal and relative humidity as a fraction. The expected humidity ratio
   * is expressed in kg water per kg dry air.
   * </p>
   */
  @Test
  void testHumidityRatioFromRH() {
    double T = 303.15; // 30 °C
    double p = 101325.0; // Pa
    double rh = 0.5; // 50 % RH

    double W = HumidAir.humidityRatioFromRH(T, p, rh);

    assertEquals(0.0133, W, 1e-4); // kg/kg dry air
  }

  /** Saturation pressure over ice and over water against steam table values in Pa. */
  @Test
  void testSaturationPressureOverIceAndWater() {
    double[][] references = {{-40.0, 12.84}, {-20.0, 103.26}, {-10.0, 259.9}, {0.0, 611.2}, {30.0, 4247.0}};
    for (double[] reference : references) {
      assertEquals(reference[1], HumidAir.saturationPressureWater(reference[0] + 273.15), 0.001 * reference[1]);
    }
    // The ice and the water formula meet at the triple point
    assertEquals(HumidAir.saturationPressureWater(273.16), HumidAir.saturationPressureWater(273.1599), 0.1);
  }

  /**
   * Validate dew point temperature calculation.
   *
   * <p>
   * Inputs: humidity ratio in kg/kg dry air and pressure in Pascal. The expected output is the dew point temperature in
   * Kelvin.
   * </p>
   */
  @Test
  void testDewPoint() {
    double p = 101325.0; // Pa
    double W = 0.010; // kg/kg dry air

    double td = HumidAir.dewPointTemperature(W, p);

    assertEquals(287.2, td, 0.5); // K
  }

  /**
   * Validate saturated humid-air specific heat correlation.
   *
   * <p>
   * Input temperature is given in Kelvin and the specific heat is returned in kJ∕(kg·K).
   * </p>
   */
  @Test
  void testCairSat() {
    double cp = HumidAir.cairSat(298.15); // K

    assertEquals(4.17, cp, 0.05); // kJ/(kg*K)
  }
}
