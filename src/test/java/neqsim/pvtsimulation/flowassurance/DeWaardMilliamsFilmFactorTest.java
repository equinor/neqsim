package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.corrosion.NorsokM506Rev2;

/**
 * Tests the protective film factor of {@link DeWaardMilliamsCorrosion} in hot water.
 *
 * @author NeqSim contributors
 */
class DeWaardMilliamsFilmFactorTest {
  /** Wall shear stress for about 3 m/s of water in a 0.25 m pipe. */
  private static final double WALL_SHEAR_STRESS_PA = 22.0;

  /**
   * Creates the case with a flow velocity of 3 m/s in a 0.25 m pipe.
   *
   * @param temperatureC temperature in Celsius
   * @param co2Bar CO2 partial pressure in bar
   * @param waterPH pH of the water
   * @return the model
   */
  private static DeWaardMilliamsCorrosion model(double temperatureC, double co2Bar, double waterPH) {
    DeWaardMilliamsCorrosion model = new DeWaardMilliamsCorrosion(temperatureC, co2Bar);
    model.setPH(waterPH);
    model.setFlowVelocity(3.0);
    model.setPipeDiameter(0.25);
    return model;
  }

  /**
   * Compares the factor with hand calculations of log10(F) = 2400/T - 0.6 log10(pCO2) - 6.7.
   *
   * @param temperatureC temperature in Celsius
   * @param co2Bar CO2 partial pressure in bar
   * @param expected film factor
   */
  @ParameterizedTest
  @CsvSource({"20, 2, 1.0", "60, 2, 1.0", "80, 2, 0.826", "100, 2, 0.356", "120, 2, 0.168", "120, 1, 0.255",
      "120, 10, 0.0640"})
  void filmFactorFollowsThePublishedEquation(double temperatureC, double co2Bar, double expected) {
    assertEquals(expected, model(temperatureC, co2Bar, 4.0).getScaleCorrectionFactor(), 0.005 * expected);
  }

  /** The factor must not jump at the scaling temperature, 2400 / (6.7 + 0.6 log10(2)) - 273.15 = 75.6 Celsius. */
  @Test
  void rateIsContinuousAtTheScalingTemperature() {
    double scalingTemperatureC = 2400.0 / (6.7 + 0.6 * Math.log10(2.0)) - 273.15;
    assertEquals(1.0, model(scalingTemperatureC, 2.0, 4.0).getScaleCorrectionFactor(), 1.0e-12);
    double below = model(scalingTemperatureC - 0.01, 2.0, 4.0).calculateCorrosionRate();
    double above = model(scalingTemperatureC + 0.01, 2.0, 4.0).calculateCorrosionRate();
    assertEquals(below, above, 0.001 * below);
  }

  /**
   * The rate rose from 27 mm/yr at 80 Celsius to 146 mm/yr at 140 Celsius before the correction.
   *
   * @param waterPH pH of the water
   */
  @ParameterizedTest
  @CsvSource({"4.0", "5.0", "6.0"})
  void rateHasItsMaximumBetween60And100Celsius(double waterPH) {
    double highestRate = 0.0;
    double temperatureAtMaximum = 0.0;
    for (double temperatureC = 20.0; temperatureC <= 150.0; temperatureC += 1.0) {
      double rate = model(temperatureC, 2.0, waterPH).calculateCorrosionRate();
      if (rate > highestRate) {
        highestRate = rate;
        temperatureAtMaximum = temperatureC;
      }
    }
    assertTrue(temperatureAtMaximum >= 60.0 && temperatureAtMaximum <= 100.0, "maximum at " + temperatureAtMaximum);
    double at120 = model(120.0, 2.0, waterPH).calculateCorrosionRate();
    assertTrue(at120 < highestRate);
    assertTrue(model(140.0, 2.0, waterPH).calculateCorrosionRate() < at120);
  }

  /**
   * An independent correlation gives about the same rate at pH 4.
   *
   * @param temperatureC temperature in Celsius
   */
  @ParameterizedTest
  @CsvSource({"60", "70", "80", "90", "100", "120", "140"})
  void rateIsWithinAFactorOfTwoOfNorsokM506(double temperatureC) {
    double ratio = model(temperatureC, 2.0, 4.0).calculateCorrosionRate()
        / NorsokM506Rev2.rateMmPerYear(temperatureC, 2.0, 4.0, WALL_SHEAR_STRESS_PA);
    assertTrue(ratio > 0.5 && ratio < 2.0, "ratio " + ratio);
  }

  /** Gas without CO2 must not give NaN from log10(0). */
  @Test
  void noCO2GivesNoCorrosion() {
    DeWaardMilliamsCorrosion model = model(120.0, 0.0, 6.0);
    assertEquals(1.0, model.getScaleCorrectionFactor(), 0.0);
    assertEquals(0.0, model.calculateCorrosionRate(), 0.0);
  }

  /** The iron carbonate index needs the dissolved iron, so the reports must not contain one. */
  @Test
  @SuppressWarnings("deprecation")
  void ironCarbonateIndexIsNotReported() {
    DeWaardMilliamsCorrosion model = model(60.0, 2.0, 5.0);
    assertTrue(Double.isNaN(model.getFeCO3SaturationIndex()));
    assertFalse(model.toJson().contains("feCO3"));
    assertFalse(model.getComprehensiveAssessment().toString().contains("feCO3"));
  }
}
