package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.saturationops.SaltPrecipitationResult;

/**
 * Repeated multiphase flashes of one brine must keep its ions, whatever phase slots the previous flash used.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class TPmultiflashRepeatedBrineTest {
  /**
   * Flashes a gas-free brine several times and then precipitates barite.
   *
   * @param model electrolyte model
   * @param ionOrder ions in the order they are added
   * @param pressure pressure in bara
   * @param saturationRatio barite saturation ratio of the first, correct flash; 41.1 with Pitzer activities at 1.5 bara
   */
  @Tag("slow")
  @ParameterizedTest
  @CsvSource({"MM, Na+ Cl- Ba++ SO4--, 1.5, 45.48", "MM, Na+ Ba++ Cl- SO4--, 1.5, 45.48",
      "STATOIL, Na+ Cl- Ba++ SO4--, 1.5, 46.13", "STATOIL, Na+ Ba++ Cl- SO4--, 1.5, 46.13",
      "STATOIL, Na+ Cl- Ba++ SO4--, 50.0, 42.52"})
  void repeatedFlashKeepsTheBrine(String model, String ionOrder, double pressure, double saturationRatio) {
    SystemInterface brine = createBrine(model, 343.15, pressure, ionOrder.split(" "));
    ThermodynamicOperations operations = new ThermodynamicOperations(brine);
    operations.TPflash();
    double density = brine.getPhase(0).getDensity();

    for (int repeat = 0; repeat < 3; repeat++) {
      operations.TPflash();
      assertEquals(1, brine.getNumberOfPhases());
      assertEquals(PhaseType.AQUEOUS, brine.getPhase(0).getType());
      assertEquals(density, brine.getPhase(0).getDensity(), 1.0e-6 * density);
      assertDissolved(brine, "Na+", 1.0);
      assertDissolved(brine, "Cl-", 1.0);
      assertDissolved(brine, "Ba++", 0.001);
      assertDissolved(brine, "SO4--", 0.001);
    }

    SaltPrecipitationResult barite = operations.precipitateScale("BaSO4");
    assertEquals(saturationRatio, barite.getInitialSaturationRatio(), 0.01 * saturationRatio);
    assertEquals(1.0, barite.getFinalSaturationRatio(), 1.0e-6);
    assertTrue(barite.getPrecipitatedMoles() > 7.0e-4);
  }

  /** A state without liquid water must not erase the salt: the brine comes back when it is cooled again. */
  @Test
  void ionsSurviveACompletelyVaporizedState() {
    SystemInterface brine = createBrine("MM", 453.15, 1.5, "Na+", "Cl-", "Ba++", "SO4--");
    ThermodynamicOperations operations = new ThermodynamicOperations(brine);
    operations.TPflash();
    assertFalse(brine.hasPhaseType(PhaseType.AQUEOUS));
    assertEquals(1.0, brine.getComponent("Na+").getNumberOfmoles(), 1.0e-9);
    assertThrows(IllegalStateException.class, () -> operations.precipitateScale("BaSO4"));

    brine.setTemperature(343.15);
    operations.TPflash();
    assertDissolved(brine, "Na+", 1.0);
    assertDissolved(brine, "Ba++", 0.001);
  }

  private static SystemInterface createBrine(String model, double temperature, double pressure, String... ions) {
    SystemInterface brine = "MM".equals(model) ? new SystemElectrolyteCPAMM(temperature, pressure)
        : new SystemElectrolyteCPAstatoil(temperature, pressure);
    brine.addComponent("water", 55.508);
    for (String ion : ions) {
      brine.addComponent(ion, "Na+".equals(ion) || "Cl-".equals(ion) ? 1.0 : 0.001);
    }
    brine.createDatabase(true);
    brine.setMixingRule(10);
    brine.setMultiPhaseCheck(true);
    return brine;
  }

  private static void assertDissolved(SystemInterface fluid, String ion, double moles) {
    PhaseInterface aqueous = fluid.getPhase("aqueous");
    assertEquals(moles, aqueous.getComponent(ion).getNumberOfMolesInPhase(), 1.0e-9 * moles, ion);
    assertEquals(moles, fluid.getComponent(ion).getNumberOfmoles(), 1.0e-9 * moles, ion);
  }
}
