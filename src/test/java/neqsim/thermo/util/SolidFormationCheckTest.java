package neqsim.thermo.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the check for ice and dry ice that a result leaves out.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SolidFormationCheckTest extends neqsim.NeqSimTest {
  /**
   * Create and flash a fluid without looking for solids.
   *
   * @param model SRK, PR, CPA or GERG2008
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @param composition component names and amounts, for example {@code CO2=0.9;methane=0.1}
   * @return flashed fluid
   */
  private static SystemInterface flash(String model, double temperatureC, double pressure, String composition) {
    double temperature = 273.15 + temperatureC;
    SystemInterface fluid;
    if ("CPA".equals(model)) {
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
    } else if ("PR".equals(model)) {
      fluid = new SystemPrEos(temperature, pressure);
    } else if ("GERG2008".equals(model)) {
      fluid = new SystemGERG2008Eos(temperature, pressure);
    } else {
      fluid = new SystemSrkEos(temperature, pressure);
    }
    for (String part : composition.split(";")) {
      String[] pair = part.split("=");
      fluid.addComponent(pair[0], Double.parseDouble(pair[1]));
    }
    if ("CPA".equals(model)) {
      fluid.setMixingRule(10);
    } else {
      fluid.setMixingRule("classic");
    }
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    return fluid;
  }

  /**
   * The check agrees with the flash that looks for the solid, on both sides of the freezing point.
   *
   * @param model equation of state
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @param composition component names and amounts
   * @param expected component that freezes, or none
   */
  @ParameterizedTest
  @CsvSource({"SRK, -70, 4, CO2=1, CO2", "SRK, -90, 1.013, CO2=1, CO2", "PR, -70, 4, CO2=1, CO2",
      "GERG2008, -70, 4, CO2=1, CO2", "SRK, -72, 1.5, CO2=1, none", "SRK, -50, 100, CO2=1, none",
      "SRK, -100, 50, methane=0.9;CO2=0.1, CO2", "SRK, -50, 20, nitrogen=0.05;CO2=0.95, none",
      "SRK, -162, 1.1, methane=0.9995;CO2=0.0005, CO2", "SRK, -162, 1.1, methane=0.99995;CO2=0.00005, none",
      "CPA, -20, 1.013, water=1, water", "CPA, 5, 1.013, water=1, none", "CPA, -15, 50, methane=0.98;water=0.02, water",
      "CPA, -30, 60, methane=0.99992;water=0.00008, water", "CPA, -30, 60, methane=0.999995;water=0.000005, none",
      "CPA, -20, 50, methane=0.5;water=0.3;MEG=0.2, none", "CPA, -45, 50, methane=0.5;water=0.4;MEG=0.1, water"})
  void agreesWithTheSolidFlash(String model, double temperatureC, double pressure, String composition,
      String expected) {
    SystemInterface fluid = flash(model, temperatureC, pressure, composition);
    List<SolidFormationCheck.Finding> found = SolidFormationCheck.findExpected(fluid);
    assertEquals("none".equals(expected) ? 0 : 1, found.size());
    String component = found.isEmpty() ? composition.contains("water") ? "water" : "CO2" : found.get(0).getComponent();
    if (!found.isEmpty()) {
      assertEquals(expected, component);
      assertTrue(found.get(0).getSaturationRatio() > 1.0);
      assertTrue(found.get(0).describe().contains("water".equals(expected) ? "Ice would form" : "Dry ice would form"));
    }
    SystemInterface solid = fluid.clone();
    solid.setSolidPhaseCheck(component);
    new ThermodynamicOperations(solid).TPflash();
    assertEquals(!found.isEmpty(), solid.hasPhaseType("solid"));
    solid.init(1);
    assertTrue(SolidFormationCheck.findExpected(solid).isEmpty(), "nothing is missing when the solid is in the result");
  }

  /** Ice and dry ice are reported separately when both would form. */
  @Test
  void waterAndCo2AreBothReported() {
    SystemInterface fluid = flash("SRK", -110.0, 20.0, "methane=0.8;CO2=0.19;water=0.01");
    assertEquals(2, SolidFormationCheck.findExpected(fluid).size());
  }

  /** The check does not change the fluid. */
  @Test
  void fluidIsNotChanged() {
    SystemInterface fluid = flash("SRK", -70.0, 4.0, "CO2=0.98;nitrogen=0.02");
    double enthalpy = fluid.getGibbsEnergy();
    int phases = fluid.getNumberOfPhases();
    assertFalse(SolidFormationCheck.findExpected(fluid).isEmpty());
    assertEquals(phases, fluid.getNumberOfPhases());
    assertFalse(fluid.doSolidPhaseCheck());
    fluid.init(1);
    assertEquals(enthalpy, fluid.getGibbsEnergy(), 1.0e-8 * Math.abs(enthalpy));
  }

  /** One prepared solid serves many states of a fluid. Pure CO2 sublimes at -78.5 C and 1 atm. */
  @Test
  void saturationRatioPassesOneAtTheSublimationPoint() {
    for (String model : new String[] {"SRK", "PR", "GERG2008"}) {
      SolidFormationCheck.SaturationRatio ratio = new SolidFormationCheck.SaturationRatio(
          flash(model, 0.0, 1.01325, "CO2=1.0"), "CO2");
      assertTrue(ratio.of(flash(model, -79.0, 1.01325, "CO2=1.0")) > 1.0, model);
      assertTrue(ratio.of(flash(model, -77.5, 1.01325, "CO2=1.0")) < 1.0, model);
      // At low pressure the ratio is the partial pressure divided by the sublimation pressure.
      double low = ratio.of(flash(model, -110.0, 1.0, "CO2=0.001;nitrogen=0.999"));
      double high = ratio.of(flash(model, -110.0, 1.0, "CO2=0.01;nitrogen=0.99"));
      assertEquals(10.0, high / low, 0.05, model);
    }
  }

  /** A component that is absent gives no value, and a state that already has the solid is not below 1. */
  @Test
  void saturationRatioTellsWhatItCannotCalculate() {
    SystemInterface methane = flash("SRK", -120.0, 10.0, "methane=1.0");
    assertTrue(Double.isNaN(new SolidFormationCheck.SaturationRatio(methane, "CO2").of(methane)));

    SystemInterface frozen = new SystemSrkEos(273.15 - 120.0, 20.0);
    frozen.addComponent("methane", 0.9);
    frozen.addComponent("CO2", 0.1);
    frozen.setMixingRule("classic");
    frozen.setSolidPhaseCheck("CO2");
    new ThermodynamicOperations(frozen).TPSolidflash();
    frozen.init(1);
    assertTrue(frozen.hasPhaseType("solid"));
    double ratio = new SolidFormationCheck.SaturationRatio(frozen, "CO2").of(frozen);
    assertTrue(ratio >= 1.0 && ratio < 1.01, "ratio " + ratio);
  }
}
