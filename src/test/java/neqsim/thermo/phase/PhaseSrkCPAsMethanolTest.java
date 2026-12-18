package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Compressed methanol and vapor controls for simplified SRK-CPA.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PhaseSrkCPAsMethanolTest {

  /**
   * Flash pure methanol with the standard CPA mixing rule.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return phase after initializing transport properties
   */
  private PhaseInterface flash(double temperature, double pressure) {
    SystemInterface fluid = new SystemSrkCPAstatoil(temperature, pressure);
    fluid.addComponent("methanol", 1.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(1, fluid.getNumberOfPhases());
    return fluid.getPhase(0);
  }

  /** The 50 bara isobar must stay on the liquid transport branch through 200 degrees Celsius. */
  @Test
  void compressedLiquidDoesNotSwitchTransportModel() {
    PhaseInterface previous = flash(458.15, 50);
    for (double temperature : new double[] {463.15, 468.15, 473.15}) {
      PhaseInterface phase = flash(temperature, 50);
      assertEquals(PhaseType.AQUEOUS, phase.getType());
      assertTrue(phase.getDensity("kg/m3") > 550.0);
      assertEquals(1.0, phase.getViscosity() / previous.getViscosity(), 0.08);
      assertEquals(1.0, phase.getThermalConductivity() / previous.getThermalConductivity(), 0.02);
      previous = phase;
    }
  }

  /** Straddle independently calculated CPA bubble temperatures by one kelvin on each isobar. */
  @Test
  void retainsVaporAboveSaturation() {
    double[] pressures = {10, 30, 50, 70, 75};
    double[] boiling = {409.5083833852176, 458.44643, 486.19495, 506.67856, 511.12190};
    for (int i = 0; i < pressures.length; i++) {
      assertEquals(PhaseType.AQUEOUS, flash(boiling[i] - 1, pressures[i]).getType());
      assertEquals(PhaseType.GAS, flash(boiling[i] + 1, pressures[i]).getType());
    }
  }
}
