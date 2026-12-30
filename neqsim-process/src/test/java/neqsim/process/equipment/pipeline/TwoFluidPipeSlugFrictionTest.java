package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Pressure drop of gas and oil in a flat pipe, compared with published friction correlations. */
class TwoFluidPipeSlugFrictionTest {
  /**
   * Runs a flat pipe of 2 km with gas and light oil at 50 C and 80 bara.
   *
   * @param diameter inner diameter in m
   * @param tonnesPerHour mass flow in t/h
   * @return mean pressure gradient in Pa/m
   */
  private static double gradient(double diameter, double tonnesPerHour) {
    SystemInterface fluid = new SystemSrkEos(323.15, 80.0);
    fluid.addComponent("methane", 0.60);
    fluid.addComponent("ethane", 0.06);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-butane", 0.03);
    fluid.addComponent("n-heptane", 0.12);
    fluid.addComponent("nC10", 0.14);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(tonnesPerHour * 1000.0, "kg/hr");
    feed.run();
    TwoFluidPipe pipe = new TwoFluidPipe("flat line", feed);
    pipe.setLength(2000.0);
    pipe.setDiameter(diameter);
    pipe.setRoughness(4.5e-5);
    pipe.setNumberOfSections(20);
    pipe.run();
    double[] pressure = pipe.getPressureProfile();
    // The profile has cell centres, so it covers one section less than the length.
    double distance = 2000.0 * (pressure.length - 1) / pressure.length;
    return (pressure[0] - pressure[pressure.length - 1]) / distance;
  }

  /**
   * The references are the equations of Beggs and Brill and of the homogeneous model with McAdams viscosity.
   *
   * @param diameter inner diameter in m
   * @param tonnesPerHour mass flow in t/h
   * @param beggsBrill gradient of Beggs and Brill in Pa/m
   * @param homogeneous gradient of the homogeneous model in Pa/m
   */
  @ParameterizedTest
  @CsvSource({"0.100, 8, 46, 31", "0.254, 75, 31, 21", "0.254, 100, 55, 37", "0.254, 140, 109, 72",
      "0.254, 200, 231, 146", "0.400, 300, 47, 31", "0.400, 450, 106, 70"})
  void flatGasOilLineIsCloseToPublishedCorrelations(double diameter, double tonnesPerHour, double beggsBrill,
      double homogeneous) {
    double gradient = gradient(diameter, tonnesPerHour);
    assertEquals(beggsBrill, gradient, 0.30 * beggsBrill);
    assertTrue(gradient > homogeneous, "below the homogeneous model: " + gradient);
  }

  @Test
  void pressureDropRisesEvenlyWithRate() {
    // Froude numbers from 1.9 to 3.3, across the change to the slug unit. The gradient of a turbulent
    // mixture rises with about the square of the rate.
    double previous = gradient(0.254, 120.0);
    for (double rate = 130.0; rate <= 210.0; rate += 10.0) {
      double next = gradient(0.254, rate);
      double exponent = Math.log(next / previous) / Math.log(rate / (rate - 10.0));
      assertTrue(exponent > 0.8 && exponent < 3.5, "exponent " + exponent + " at " + rate + " t/h");
      previous = next;
    }
  }
}
