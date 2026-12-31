package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Regression for duplicate feed slots in direct multiphase flashes (#5849). */
class TPmultiflashTrivialSplitTest {
  private static final String[] NAMES = {"nitrogen", "CO2", "methane", "ethane", "propane", "n-butane", "n-pentane",
      "n-heptane", "nC10", "water", "mercury"};
  private static final double[] Z = {0.0010813130808344801, 0.010761368252726326, 0.19149429244272534,
      0.06491871675801977, 0.07198754395354022, 0.06808751493805126, 0.05321539395912294, 0.24697888154101316,
      0.2844890467518643, 0.006985682806064915, 2.4551603749640023e-7};

  @Test
  void freshAndWarmUmrReturnTheSameOil() {
    SystemInterface fluid = feed(new SystemUMRPRUMCEos(333.15, 60.0));
    fluid.setMixingRule("HV", "UNIFAC_UMRPRU");
    fluid.init(0);
    SystemInterface warm = fluid.clone();
    warm.setMultiPhaseCheck(false);
    new ThermodynamicOperations(warm).TPflash();
    warm.setMultiPhaseCheck(true);
    assertSingleOil(warm);
    fluid.init(1);
    assertSingleOil(fluid);
  }

  @Test
  void freshSrkReturnsSingleOil() {
    checkSrk(false);
  }

  @Test
  void enhancedSrkReturnsSingleOil() {
    checkSrk(true);
  }

  private void checkSrk(boolean enhanced) {
    SystemInterface fluid = feed(new SystemSrkEos(333.15, 60.0));
    fluid.setMixingRule("classic");
    fluid.setEnhancedMultiPhaseCheck(enhanced);
    fluid.init(0);
    fluid.init(1);
    assertSingleOil(fluid);
  }

  private SystemInterface feed(SystemInterface fluid) {
    for (int i = 0; i < NAMES.length; i++) {
      fluid.addComponent(NAMES[i], Z[i]);
    }
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  private void assertSingleOil(SystemInterface fluid) {
    new TPmultiflash(fluid, false).run();
    assertOilInventory(fluid);
  }

  @Test
  void waxCleanupRestoresTheFullOilInventory() {
    SystemInterface fluid = feed(new SystemSrkEos(333.15, 60.0));
    fluid.setMixingRule("classic");
    fluid.addSolidComplexPhase("wax");
    fluid.setMultiphaseWaxCheck(true);
    fluid.init(0);
    fluid.init(1);
    new TPmultiflashWAX(fluid, true).run();
    assertOilInventory(fluid);
  }

  private void assertOilInventory(SystemInterface fluid) {
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(PhaseType.OIL, fluid.getPhase(0).getType());
    assertEquals(1.0, fluid.getBeta(0));
    assertEquals(1.0, fluid.getPhase(0).getBeta());
    for (int i = 0; i < Z.length; i++) {
      assertEquals(Z[i], fluid.getPhase(0).getComponent(i).getx(), 1.0e-14, NAMES[i]);
      assertEquals(Z[i], fluid.getPhase(0).getComponent(i).getNumberOfMolesInPhase(), 1.0e-14, NAMES[i]);
    }
  }

  @Test
  void screenedWaxTrialsPreservePrecipitationAndDissolution() {
    for (double temperature : new double[] {280.0, 350.0}) {
      SystemInterface fluid = new SystemSrkEos(temperature, 10.0);
      fluid.addComponent("methane", 0.08);
      fluid.addComponent("n-heptane", 0.62);
      fluid.addTBPfraction("C20", 0.2, 0.28, 0.82);
      fluid.addTBPfraction("C30", 0.1, 0.42, 0.88);
      fluid.getWaxModel().addTBPWax();
      fluid.setMixingRule("classic");
      fluid.addSolidComplexPhase("wax");
      fluid.init(0);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.setMultiphaseWaxCheck(true);
      fluid.init(1);
      new TPmultiflashWAX(fluid, true).run();

      // Numerical regression against the original exhaustive clone setup at the same T and P.
      assertEquals(temperature == 280.0, fluid.hasPhaseType(PhaseType.WAX));
      if (temperature == 280.0) {
        assertEquals(0.0587653783, fluid.getPhase("wax").getBeta(), 1.0e-7);
      }
      double total = 0.0;
      for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
        total += fluid.getBeta(i);
      }
      assertEquals(1.0, total, 1.0e-10);
    }
  }

  @Test
  void retainsRealGasOilSplit() {
    SystemInterface fluid = new SystemSrkEos(300.0, 20.0);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("n-heptane", 0.5);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.setMultiPhaseCheck(true);
    new TPmultiflash(fluid, false).run();
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL));
  }
}
