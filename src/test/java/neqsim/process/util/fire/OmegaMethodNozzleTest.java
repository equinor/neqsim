package neqsim.process.util.fire;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks the omega method for two-phase relief against independent calculations and physical limits.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class OmegaMethodNozzleTest {
  private static final double ATMOSPHERE = 1.01325e5;

  /**
   * Boiling mixtures with saturation properties from CoolProp. The omega areas were calculated outside NeqSim. The last
   * column is the area from isentropic equilibrium flow in CoolProp, which does not use the omega method.
   *
   * @param fluid fluid name, for the test report
   * @param pressureBara relieving pressure [bara]
   * @param gasFraction gas mass fraction
   * @param temperature boiling temperature [K]
   * @param gasDensity gas density [kg/m3]
   * @param liquidDensity liquid density [kg/m3]
   * @param latentHeat latent heat [J/kg]
   * @param liquidCp liquid heat capacity [J/(kg*K)]
   * @param omegaArea area from the omega method [mm2]
   * @param isentropicArea area from isentropic equilibrium flow [mm2]
   */
  @ParameterizedTest(name = "{0}, {1} bara, gas fraction {2}")
  @CsvSource({"propane,18,0.001,325.4348,40.86977,444.3275,279344.8,3138.002,5972.2,5826",
      "propane,18,0.05,325.4348,40.86977,444.3275,279344.8,3138.002,6486.8,6292",
      "propane,18,0.5,325.4348,40.86977,444.3275,279344.8,3138.002,9819.8,9229",
      "n-butane,8,0.1,342.6601,19.72312,515.9215,308396.5,2751.661,13435.0,13190",
      "water,10,0.01,453.028,5.145041,887.1293,2014594.0,4404.484,10274.0,10341",
      "water,10,0.7,453.028,5.145041,887.1293,2014594.0,4404.484,37077.7,34610",
      "CO2,50,0.05,287.4339,156.6734,827.3162,179791.5,3357.248,2335.8,2097"})
  void areaAgreesWithIndependentCalculations(String fluid, double pressureBara, double gasFraction, double temperature,
      double gasDensity, double liquidDensity, double latentHeat, double liquidCp, double omegaArea,
      double isentropicArea) {
    OmegaMethodNozzle nozzle = OmegaMethodNozzle.calculate(pressureBara * 1.0e5, ATMOSPHERE, temperature, gasFraction,
        gasDensity, liquidDensity, latentHeat, liquidCp);
    double area = 50.0 / (ReliefValveSizing.TWO_PHASE_DISCHARGE_COEFFICIENT * nozzle.getMassFlux()) * 1.0e6;

    assertEquals(omegaArea, area, 1.0e-3 * omegaArea);
    assertEquals(isentropicArea, area, 0.12 * isentropicArea);
    assertTrue(nozzle.isChoked());
  }

  /** Uses the set pressure path of the public sizing method with the input from the original problem report. */
  @Test
  void sizingUsesRelievingPressure() {
    double area = ReliefValveSizing.calculateTwoPhaseReliefArea(50.0, 16.5e5, 0.10, 1.5e5, 325.0, 0.05, 40.0, 445.0,
        290000.0, 3000.0);
    assertEquals(6338.67e-6, area, 1.0e-8);
  }

  /**
   * The solution is a real maximum: the flow is lower when the throat pressure is a little higher, and a lower back
   * pressure changes nothing.
   *
   * @param backPressureShare back pressure divided by critical pressure
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.0, 0.5, 0.999, 1.001, 1.1, 1.25})
  void backPressureReducesFlowOnlyAboveTheCriticalPressure(double backPressureShare) {
    OmegaMethodNozzle free = propane(0.0, 0.05);
    double criticalPressure = free.getCriticalPressureRatio() * 18.0e5;
    OmegaMethodNozzle throttled = propane(backPressureShare * criticalPressure, 0.05);
    if (backPressureShare < 1.0) {
      assertTrue(throttled.isChoked());
      assertEquals(free.getMassFlux(), throttled.getMassFlux(), 0.0);
    } else {
      assertFalse(throttled.isChoked());
      assertTrue(throttled.getMassFlux() < free.getMassFlux());
      assertEquals(backPressureShare * criticalPressure / 18.0e5, throttled.getThroatPressureRatio(), 1.0e-12);
    }
  }

  /** The critical ratio rises steadily with omega, also through omega = 1, and stays between 0 and 1. */
  @Test
  void criticalRatioRisesSmoothlyWithOmega() {
    assertEquals(Math.exp(-0.5), OmegaMethodNozzle.criticalPressureRatio(1.0), 1.0e-9);
    assertEquals(0.69, OmegaMethodNozzle.criticalPressureRatio(2.0), 0.005);
    assertEquals(0.85, OmegaMethodNozzle.criticalPressureRatio(10.0), 0.005);
    assertEquals(OmegaMethodNozzle.criticalPressureRatio(1.0 - 1.0e-7),
        OmegaMethodNozzle.criticalPressureRatio(1.0 + 1.0e-7), 1.0e-6);

    double previous = 0.0;
    for (double omega = 1.0e-6; omega < 1.0e6; omega *= 1.2) {
      double ratio = OmegaMethodNozzle.criticalPressureRatio(omega);
      assertTrue(ratio > previous && ratio < 1.0, "omega " + omega + " gave " + ratio);
      previous = ratio;
    }
  }

  /** Gas alone, without boiling, is an isothermal nozzle: flux = exp(-0.5) * sqrt(P0 * density). */
  @Test
  void gasAloneIsAnIsothermalNozzle() {
    OmegaMethodNozzle nozzle = OmegaMethodNozzle.calculate(20.0e5, ATMOSPHERE, 300.0, 1.0, 16.0, 1.0e7, 1.0e12, 2000.0);
    assertEquals(1.0, nozzle.getOmega(), 1.0e-5);
    assertEquals(Math.exp(-0.5) * Math.sqrt(20.0e5 * 16.0), nozzle.getMassFlux(), 0.1);
  }

  /** More gas at the same pressure always needs a larger area, from boiling liquid to gas alone. */
  @Test
  void fluxFallsWithGasFraction() {
    double previous = Double.POSITIVE_INFINITY;
    for (int percent = 0; percent <= 100; percent += 5) {
      double flux = propane(ATMOSPHERE, percent / 100.0).getMassFlux();
      assertTrue(flux < previous, "gas fraction " + percent + " %");
      previous = flux;
    }
  }

  /** Inputs that can not be a boiling mixture are refused and give no area. */
  @Test
  void impossibleInputIsRefused() {
    double[] valid = {50.0, 16.5e5, 0.10, 1.5e5, 325.0, 0.05, 40.0, 445.0, 290000.0, 3000.0};
    assertTrue(size(valid) > 0.0);
    int[] mustBePositive = {0, 1, 4, 6, 7, 8, 9};
    for (int index : mustBePositive) {
      for (double bad : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
        assertRefused(valid, index, bad);
      }
    }
    assertRefused(valid, 3, -1.0);
    assertRefused(valid, 3, 20.0e5);
    assertRefused(valid, 5, -0.01);
    assertRefused(valid, 5, 1.01);
    assertRefused(valid, 5, Double.NaN);
    assertRefused(valid, 6, 445.0);
    assertRefused(valid, 6, 900.0);
    assertThrows(IllegalArgumentException.class, () -> OmegaMethodNozzle.criticalPressureRatio(0.0));
  }

  /**
   * Checks that one bad value is refused.
   *
   * @param valid valid arguments of the sizing method
   * @param index argument to replace
   * @param bad replacement value
   */
  private static void assertRefused(double[] valid, int index, double bad) {
    double[] input = valid.clone();
    input[index] = bad;
    assertThrows(IllegalArgumentException.class, () -> size(input), "argument " + index + " = " + bad);
  }

  /**
   * Calls the public sizing method with arguments from an array.
   *
   * @param in arguments in the order of the method
   * @return required area [m2]
   */
  private static double size(double[] in) {
    return ReliefValveSizing.calculateTwoPhaseReliefArea(in[0], in[1], in[2], in[3], in[4], in[5], in[6], in[7], in[8],
        in[9]);
  }

  /**
   * Calculates boiling propane at 18 bara.
   *
   * @param backPressure back pressure [Pa absolute]
   * @param gasFraction gas mass fraction
   * @return nozzle state
   */
  private static OmegaMethodNozzle propane(double backPressure, double gasFraction) {
    return OmegaMethodNozzle.calculate(18.0e5, backPressure, 325.4348, gasFraction, 40.86977, 444.3275, 279344.8,
        3138.002);
  }
}
