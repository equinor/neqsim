package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Flash and hydrate calculations of brine with MEG or methanol that used to return a wrong phase split.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class BrineInhibitorFlashRobustnessTest extends neqsim.NeqSimTest {
  /**
   * Creates one kilogram of aqueous solution without a flash.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param hydrocarbons names of the hydrocarbons
   * @param moles amount of each hydrocarbon
   * @param cation cation of the chloride
   * @param saltMoles amount of the chloride
   * @param solvent MEG or methanol
   * @param solventMoles amount of the solvent
   * @param waterMoles amount of water
   * @return fluid with mixing rule and multiphase check
   */
  private static SystemElectrolyteCPAMM fluid(double temperature, double pressure, String[] hydrocarbons,
      double[] moles, String cation, double saltMoles, String solvent, double solventMoles, double waterMoles) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(temperature, pressure);
    for (int i = 0; i < hydrocarbons.length; i++) {
      fluid.addComponent(hydrocarbons[i], moles[i]);
    }
    fluid.addComponent("water", waterMoles);
    fluid.addComponent(cation, saltMoles);
    fluid.addComponent(solvent, solventMoles);
    fluid.addComponent("Cl-", ("Ca++".equals(cation) ? 2.0 : 1.0) * saltMoles);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Checks that the phases together hold the feed.
   *
   * @param fluid flashed fluid
   */
  private static void assertMaterialBalance(SystemElectrolyteCPAMM fluid) {
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      double recovered = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        recovered += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent(component).getx();
      }
      assertEquals(fluid.getPhase(0).getComponent(component).getz(), recovered, 1.0e-9);
    }
  }

  /** Methane beside a MEG brine is one gas phase. It was reported as a gas and an equal oil with an arbitrary split. */
  @Test
  void equalGasAndOilAreOnePhase() {
    SystemElectrolyteCPAMM fluid = fluid(283.15, 60.0, new String[] {"methane"}, new double[] {50.0}, "Na+",
        150.0 / 58.443, "MEG", 500.0 / 62.068, 350.0 / 18.01528);
    fluid.useFittedIonCosolventEnergies();
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertEquals(0.604781, fluid.getBeta(0), 1.0e-5);
    assertMaterialBalance(fluid);
  }

  /** Without ion-MEG energies this split did not converge, and the phases held 35 % more methane than the feed. */
  @Test
  void brineSplitConservesTheFeed() {
    SystemElectrolyteCPAMM fluid = fluid(288.659, 52.784, new String[] {"methane"}, new double[] {2.25}, "Ca++",
        56.78 / 110.98, "MEG", 307.9 / 62.068, 635.32 / 18.01528);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertMaterialBalance(fluid);
  }

  /**
   * The gas phase was lost at some temperatures, so the hydrate residual jumped and the search ended without a result.
   *
   * @throws Exception if the hydrate calculation fails
   */
  @Test
  void hydrateTemperatureWithOilAndMethanolBrine() throws Exception {
    SystemElectrolyteCPAMM fluid = fluid(280.0, 60.0,
        new String[] {"methane", "ethane", "propane", "n-heptane", "nC10"}, new double[] {35.0, 3.5, 2.5, 5.0, 4.0},
        "Na+", 35.0 / 58.443, "methanol", 200.0 / 32.042, 765.0 / 18.01528);
    fluid.useFittedIonCosolventEnergies();
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    assertEquals(277.786, fluid.getTemperature(), 0.01);
    assertEquals(3, fluid.getNumberOfPhases());
  }
}
