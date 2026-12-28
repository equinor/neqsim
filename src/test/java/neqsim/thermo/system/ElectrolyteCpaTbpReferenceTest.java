package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Neutral petroleum cuts and the salt-free density reproducer from EvenSol/NeqSim-Colab issue 580. */
class ElectrolyteCpaTbpReferenceTest {
  /** Check both light and heavy cuts, including inactive phases that may enter a later flash. */
  @Test
  void neutralCutsUseTheMolecularLiquidReference() {
    SystemInterface electrolyte = new SystemElectrolyteCPAstatoil();
    SystemInterface molecular = new SystemSrkCPAstatoil();
    for (SystemInterface fluid : new SystemInterface[] {electrolyte, molecular}) {
      fluid.addTBPfraction("C10", 30.0, 0.140, 0.80);
      fluid.addTBPfraction("C20", 20.0, 0.280, 0.86);
      fluid.addTBPfraction("C30", 3.0, 0.520, 0.93);
    }
    for (String cut : new String[] {"C10_PC", "C20_PC", "C30_PC"}) {
      ComponentInterface reference = molecular.getPhase(0).getComponent(cut);
      for (int i = 0; i < electrolyte.getMaxNumberOfPhases(); i++) {
        ComponentInterface actual = electrolyte.getPhase(i).getComponent(cut);
        assertTrue(actual.getRacketZCPA() > 0.0, cut);
        assertEquals(reference.getRacketZCPA(), actual.getRacketZCPA(), 1e-10, cut);
        assertEquals(reference.getVolumeCorrection(), actual.getVolumeCorrection(), 1e-9, cut);
      }
    }
  }

  /** Verify that an explicit critical point and acentric factor still define the reference liquid. */
  @Test
  void suppliedPropertiesSurviveInBrine() {
    SystemInterface brine = new SystemElectrolyteCPAstatoil();
    brine.addComponent("water", 30.0);
    brine.addComponent("Na+", 3.0);
    brine.addComponent("Cl-", 3.0);
    SystemInterface molecular = new SystemSrkCPAstatoil();
    for (SystemInterface fluid : new SystemInterface[] {brine, molecular}) {
      fluid.addTBPfraction("cut", 1.0, 0.14, 0.80, 610.0, 24.0, 0.45);
    }
    ComponentInterface cut = brine.getPhase(0).getComponent("cut_PC");
    assertEquals(610.0, cut.getTC(), 1e-10);
    assertEquals(24.0, cut.getPC(), 1e-10);
    assertEquals(0.45, cut.getAcentricFactor(), 1e-10);
    assertEquals(molecular.getPhase(0).getComponent("cut_PC").getRacketZCPA(), cut.getRacketZCPA(), 1e-10);
  }

  /** Compare translated oil density without fitting the distinct models to identical phase compositions. */
  @Test
  void saltFreeOilDensityRecoversTheMolecularScale() {
    PhaseInterface reference = flashedOil(new SystemSrkCPAstatoil(333.15, 30.0));
    PhaseInterface oil = flashedOil(new SystemElectrolyteCPAstatoil(333.15, 30.0));
    // The original molecular result is 775.9 kg/m3. The models differ slightly in oil molar mass.
    assertEquals(775.9, reference.getDensity("kg/m3"), 0.5);
    assertEquals(reference.getDensity("kg/m3"), oil.getDensity("kg/m3"), 1.0);
  }

  /**
   * Flash the methane, hexane, two-cut and water feed from the report.
   *
   * @param fluid empty system at 60 degrees Celsius and 30 bara
   * @return oil with physical properties initialized
   */
  private PhaseInterface flashedOil(SystemInterface fluid) {
    fluid.addComponent("methane", 40.0);
    fluid.addComponent("n-hexane", 10.0);
    fluid.addTBPfraction("C10", 30.0, 0.140, 0.80);
    fluid.addTBPfraction("C20", 20.0, 0.280, 0.86);
    fluid.addComponent("water", 30.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid.getPhase("oil");
  }
}
