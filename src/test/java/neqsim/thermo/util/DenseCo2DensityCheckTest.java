package neqsim.thermo.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the density of dense CO2 against GERG-2008 (NeqSim-Colab issue 970).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class DenseCo2DensityCheckTest {
  /**
   * Flashes a fluid.
   *
   * @param model SRK, PR, CPA, GERG or EOSCG
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @param composition component names and amounts in turn
   * @return fluid with calculated properties
   */
  private static SystemInterface flash(String model, double temperatureC, double pressure, Object... composition) {
    double temperature = 273.15 + temperatureC;
    SystemInterface fluid;
    switch (model) {
    case "SRK":
      fluid = new SystemSrkEos(temperature, pressure);
      break;
    case "PR":
      fluid = new SystemPrEos(temperature, pressure);
      break;
    case "CPA":
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
      break;
    case "GERG":
      fluid = new SystemGERG2008Eos(temperature, pressure);
      break;
    case "EOSCG":
      fluid = new SystemEOSCGEos(temperature, pressure);
      break;
    default:
      throw new IllegalArgumentException(model);
    }
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], ((Number) composition[i + 1]).doubleValue());
    }
    fluid.setMixingRule("CPA".equals(model) ? 10 : 2);
    fluid.setMultiPhaseCheck(composition.length > 2);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * The densities in the third column are from CoolProp 8 (Span and Wagner), an independent program. The last column is
   * the difference of the model from them in percent.
   */
  @ParameterizedTest
  @CsvSource({"SRK,10,100,920.456,-5.64", "SRK,25,100,817.627,-9.55", "SRK,40,200,839.812,-5.45",
      "PR,25,100,817.627,-7.56", "PR,10,150,954.181,-2.60", "CPA,25,100,817.627,-14.34", "CPA,4,120,965.766,-9.93"})
  void reportsTheDifferenceFromTheReferenceDensity(String model, double temperatureC, double pressure,
      double spanWagner, double percent) {
    DenseCo2DensityCheck.Comparison found = DenseCo2DensityCheck
        .findSignificant(flash(model, temperatureC, pressure, "CO2", 1.0)).get();
    assertEquals(spanWagner, found.getReferenceDensity(), 1.0e-3 * spanWagner);
    assertEquals(percent, 100.0 * found.getDeviation(), 0.1);
    assertTrue(found.describe().contains("lower than GERG-2008"), found.describe());
  }

  /** Runs the example in docs/thermo/thermodynamic_models.md. */
  @Test
  void documentedExample() {
    SystemInterface co2 = new SystemSrkEos(298.15, 100.0);
    co2.addComponent("CO2", 1.0);
    co2.setMixingRule("classic");
    new ThermodynamicOperations(co2).TPflash();
    co2.initProperties();
    DenseCo2DensityCheck.Comparison found = DenseCo2DensityCheck.findSignificant(co2).get();
    assertEquals(-0.095, found.getDeviation(), 0.001);
    assertEquals(817.6, found.getReferenceDensity(), 0.1);
  }

  /** The text has the numbers a user needs to judge the error. */
  @Test
  void textGivesBothDensities() {
    String text = DenseCo2DensityCheck.findSignificant(flash("SRK", 25.0, 100.0, "CO2", 1.0)).get().describe();
    assertTrue(text.contains("739.5 kg/m3 for dense CO2 at 25.0 °C and 100.0 bara, 9.5 % lower"), text);
    assertTrue(text.contains("817.6 kg/m3"), text);
  }

  /** Reference equations, gas, natural gas and a cubic equation where it is good give no finding. */
  @ParameterizedTest
  @CsvSource({"GERG,25,100", "EOSCG,25,100", "SRK,25,20", "PR,60,60", "SRK,10,300"})
  void accurateDensityIsNotReported(String model, double temperatureC, double pressure) {
    assertFalse(DenseCo2DensityCheck.findSignificant(flash(model, temperatureC, pressure, "CO2", 1.0)).isPresent());
  }

  /** Fluids without CO2, with little CO2, and with a component that GERG-2008 does not have are not compared. */
  @Test
  void otherFluidsAreNotCompared() {
    assertFalse(DenseCo2DensityCheck.findSignificant(flash("SRK", 25.0, 100.0, "propane", 1.0)).isPresent());
    assertFalse(DenseCo2DensityCheck.findSignificant(flash("SRK", 0.0, 150.0, "CO2", 0.3, "methane", 0.7)).isPresent());
    assertFalse(DenseCo2DensityCheck.findSignificant(flash("SRK", 25.0, 100.0, "CO2", 0.95, "SO2", 0.05)).isPresent());
    assertTrue(DenseCo2DensityCheck.findSignificant(flash("SRK", 25.0, 100.0, "CO2", 0.995, "SO2", 0.005)).isPresent());
  }

  /** The CO2-rich phase is compared with its own composition, also when a water phase is present. */
  @Test
  void wetCo2IsComparedWithoutTheWaterPhase() {
    SystemInterface fluid = flash("CPA", 25.0, 100.0, "CO2", 0.9, "water", 0.1);
    assertEquals(2, fluid.getNumberOfPhases());
    DenseCo2DensityCheck.Comparison found = DenseCo2DensityCheck.findSignificant(fluid).get();
    assertEquals(-0.14, found.getDeviation(), 0.02);
  }

  /**
   * CPA boils pure CO2 below 40 bara at 4 °C, and GERG-2008 near 38.7 bara. The phase is labelled gas although it is
   * liquid, so the label selects the gas root of GERG-2008 (118 kg/m3). The liquid is 904 kg/m3 with Span-Wagner.
   */
  @Test
  void liquidWithGasLabelIsComparedWithTheLiquidRoot() {
    SystemInterface fluid = flash("CPA", 4.0, 40.0, "CO2", 1.0);
    assertTrue(fluid.getDensity("kg/m3") > 700.0);
    DenseCo2DensityCheck.Comparison found = DenseCo2DensityCheck.findSignificant(fluid).get();
    assertEquals(904.0, found.getReferenceDensity(), 2.0);
    assertTrue(found.getDeviation() < 0.0);
  }

  /**
   * Static column of CO2, 2000 m, 80 bara and 10 °C at the top and 30 °C per km. CoolProp 8 gives 237.598 bara at the
   * bottom with the same steps.
   */
  @ParameterizedTest
  @CsvSource({"GERG,237.60,0.1", "SRK,223.67,0.1", "PR,226.30,0.1", "CPA,214.55,0.1"})
  void staticColumnShowsWhatTheDensityCosts(String model, double bottomPressure, double tolerance) {
    double pressure = 80.0;
    double step = 10.0;
    for (int i = 0; i < 200; i++) {
      SystemInterface fluid = flash(model, 10.0 + 0.03 * (i + 0.5) * step, pressure, "CO2", 1.0);
      pressure += fluid.getDensity("kg/m3") * 9.81 * step / 1.0e5;
    }
    assertEquals(bottomPressure, pressure, tolerance);
  }

  /** The check reads the fluid and leaves its results as they were. */
  @Test
  void fluidIsNotChanged() {
    SystemInterface fluid = flash("SRK", 25.0, 100.0, "CO2", 0.97, "nitrogen", 0.03);
    double density = fluid.getDensity("kg/m3");
    double enthalpy = fluid.getEnthalpy();
    double viscosity = fluid.getViscosity("cP");
    DenseCo2DensityCheck.findSignificant(fluid);
    assertEquals(density, fluid.getDensity("kg/m3"), 0.0);
    assertEquals(enthalpy, fluid.getEnthalpy(), 0.0);
    assertEquals(viscosity, fluid.getViscosity("cP"), 0.0);
  }
}
