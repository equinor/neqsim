package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Regression tests for pure CPA liquid property updates after a TP flash (issue #5893). */
class CpaLiquidRootRetentionTest {
  private SystemInterface flashedOil(double pressure) {
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 139.62, pressure);
    fluid.addComponent("nC20", 1.0);
    fluid.setMixingRule(10);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(PhaseType.OIL, fluid.getPhase(0).getType());
    return fluid;
  }

  @Test
  void measuredTemperatureUpdatesMatchFlashedLiquidEnthalpy() {
    for (double pressure : new double[] {1.0, 1.01325}) {
      SystemInterface inlet = flashedOil(pressure);
      SystemInterface measured = inlet.clone();
      for (double celsius : new double[] {142.0, 150.0, 141.0}) {
        measured.setTemperature(273.15 + celsius);
        measured.initProperties();

        SystemInterface reference = inlet.clone();
        reference.setTemperature(273.15 + celsius);
        new ThermodynamicOperations(reference).TPflash();
        reference.initProperties();
        assertEquals(PhaseType.OIL, reference.getPhase(0).getType());
        assertEquals(PhaseType.OIL, measured.getPhase(0).getType());
        assertEquals(reference.getPhase(0).getZ(), measured.getPhase(0).getZ(), 1e-9);
        assertEquals(reference.getEnthalpy("J/mol"), measured.getEnthalpy("J/mol"), 1e-4);
        if (celsius == 142.0) {
          double rise = measured.getEnthalpy("J/mol") - inlet.getEnthalpy("J/mol");
          assertTrue(rise > 1500.0 && rise < 1900.0, "Expected sensible heating in J/mol");
        }
      }
    }
  }

  @Test
  void subsequentFlashCanSelectVapour() {
    SystemInterface fluid = flashedOil(1.0);
    fluid.setTemperature(273.15 + 400.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
  }
}
