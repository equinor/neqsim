package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Bubble pressure of CO2 with argon, oxygen, CO or hydrogen against measurements (NeqSim-Colab issue 749).
 *
 * <p>
 * Argon: Lovseth et al. (2018), 10.1016/j.fluid.2018.02.009. Oxygen: 10.1016/j.fluid.2016.05.015. CO:
 * 10.1016/j.fluid.2018.05.006. Hydrogen: Fandino, Trusler and Vega-Maza (2015), table 5.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
class CO2GasInteractionParameterTest {

  /**
   * Compares the three equations of state that read the fitted values with one measured point.
   *
   * @param gas component with the CO2
   * @param fraction mole fraction of the gas in the liquid
   * @param temperature temperature in K
   * @param measured measured bubble pressure in bara
   * @param tolerance allowed difference in bar
   * @throws Exception if the bubble point is not found
   */
  @ParameterizedTest
  @CsvSource({"argon, 0.0491, 253.04, 42.93, 2", "argon, 0.0519, 273.12, 57.38, 2", "oxygen, 0.0510, 253.12, 45.13, 2",
      "oxygen, 0.0463, 273.09, 56.75, 2.5", "CO, 0.06464, 273.16, 61.75, 2", "CO, 0.09488, 253.15, 60.34, 2",
      "hydrogen, 0.0146, 243.155, 50.36, 5", "hydrogen, 0.0189, 273.192, 62.54, 5",
      "hydrogen, 0.0275, 280.657, 76.87, 7"})
  void bubblePressureFollowsTheMeasurement(String gas, double fraction, double temperature, double measured,
      double tolerance) throws Exception {
    SystemInterface[] fluids = {new SystemPrEos(temperature, measured), new SystemSrkEos(temperature, measured),
        new SystemSrkCPAstatoil(temperature, measured)};
    for (int i = 0; i < fluids.length; i++) {
      fluids[i].addComponent("CO2", 1.0 - fraction);
      fluids[i].addComponent(gas, fraction);
      if (i == 2) {
        fluids[i].setMixingRule(10);
      } else {
        fluids[i].setMixingRule("classic");
      }
      new ThermodynamicOperations(fluids[i]).bubblePointPressureFlash(false);
      assertEquals(measured, fluids[i].getPressure("bara"), tolerance, fluids[i].getClass().getSimpleName());
    }
  }
}
