package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.distillation.Condenser;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.distillation.Reboiler;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that light liquids near their critical temperature stay liquid in separators and columns with Peng-Robinson.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PengRobinsonLightLiquidTest {

  /**
   * Send 10 t/h of a single-phase feed to a separator, and check the outlet and the energy balance.
   *
   * @param component component name
   * @param celsius feed temperature in degrees Celsius
   * @param pressure feed pressure in bara
   * @param liquidFlow expected liquid flow in kg/hr
   */
  @ParameterizedTest
  @CsvSource({"CO2, 5.0, 45.0, 10000.0", "propane, 60.0, 26.0, 10000.0", "ethane, 5.0, 32.0, 10000.0",
      "methane, 20.0, 100.0, 0.0"})
  void separatorSendsLiquidToTheLiquidOutlet(String component, double celsius, double pressure, double liquidFlow) {
    SystemInterface fluid = new SystemPrEos(celsius + 273.15, pressure);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(10000.0, "kg/hr");
    feed.setTemperature(celsius, "C");
    feed.setPressure(pressure, "bara");
    feed.run();
    Separator separator = new Separator("separator", feed);
    separator.run();

    assertEquals(liquidFlow, separator.getLiquidOutStream().getFlowRate("kg/hr"), 1.0e-3);
    assertEquals(10000.0 - liquidFlow, separator.getGasOutStream().getFlowRate("kg/hr"), 1.0e-3);
    double enthalpyIn = feed.getThermoSystem().getEnthalpy();
    double enthalpyOut = separator.getGasOutStream().getThermoSystem().getEnthalpy()
        + separator.getLiquidOutStream().getThermoSystem().getEnthalpy();
    assertEquals(enthalpyIn, enthalpyOut, 1.0e-3 * Math.abs(enthalpyIn));
  }

  /** The reflux of a deethanizer must keep the liquid enthalpy, so that the duties close the energy balance. */
  @Tag("slow")
  @Test
  void deethanizerClosesItsEnergyBalance() {
    double[] pengRobinson = solveDeethanizer(new SystemPrEos(318.15, 28.0));
    double[] soave = solveDeethanizer(new SystemSrkEos(318.15, 28.0));

    assertTrue(Math.abs(pengRobinson[2]) < 0.01 * pengRobinson[1], "energy balance error " + pengRobinson[2] + " W");
    assertEquals(soave[0], pengRobinson[0], 0.05 * Math.abs(soave[0]));
    assertEquals(soave[1], pengRobinson[1], 0.05 * Math.abs(soave[1]));
  }

  /**
   * Solve an 18-stage column with reflux ratio 1 and a reboiler at 105 degrees Celsius.
   *
   * @param fluid empty fluid with the model to use
   * @return condenser duty, reboiler duty and energy balance error in W
   */
  private static double[] solveDeethanizer(SystemInterface fluid) {
    String[] names = {"methane", "ethane", "propane", "i-butane", "n-butane", "n-pentane"};
    double[] fractions = {0.02, 0.30, 0.38, 0.08, 0.14, 0.08};
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    DistillationColumn column = new DistillationColumn("deethanizer", 18, true, true);
    column.addFeedStream(feed, 9);
    column.setTopPressure(28.0);
    column.setBottomPressure(28.0);
    column.getCondenser().setRefluxRatio(1.0);
    column.getReboiler().setOutTemperature(378.15);
    column.run();
    assertTrue(column.solved(), fluid.getModelName());

    double condenserDuty = ((Condenser) column.getCondenser()).getDuty();
    double reboilerDuty = ((Reboiler) column.getReboiler()).getDuty();
    SystemInterface top = column.getGasOutStream().getThermoSystem();
    SystemInterface bottom = column.getLiquidOutStream().getThermoSystem();
    top.init(3);
    bottom.init(3);
    double error = feed.getThermoSystem().getEnthalpy() + condenserDuty + reboilerDuty - top.getEnthalpy()
        - bottom.getEnthalpy();
    return new double[] {condenserDuty, reboilerDuty, error};
  }
}
