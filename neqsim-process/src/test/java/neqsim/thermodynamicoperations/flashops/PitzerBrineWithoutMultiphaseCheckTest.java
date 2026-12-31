package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks that water and brines in {@link SystemPitzer} use the activity model, with and without the multiphase check.
 *
 * @author esol
 * @version 1.0
 */
class PitzerBrineWithoutMultiphaseCheckTest {
  /** Moles in one kilogram of water. */
  private static final double WATER_MOLES = 55.508;

  /**
   * Flashes one kilogram of water with salt and gas.
   *
   * @param cation cation name, or null for no salt
   * @param chlorides chloride ions per cation
   * @param molality salt molality in mol/kg water
   * @param gas gas name, or null for no gas
   * @param gasMoles amount of gas in mol
   * @param celsius temperature in degrees Celsius
   * @param pressure pressure in bara
   * @param multiPhaseCheck whether to use the multiphase check
   * @return flashed fluid
   */
  private static SystemInterface flash(String cation, int chlorides, double molality, String gas, double gasMoles,
      double celsius, double pressure, boolean multiPhaseCheck) {
    SystemInterface fluid = new SystemPitzer(celsius + 273.15, pressure);
    if (gas != null) {
      fluid.addComponent(gas, gasMoles);
    }
    fluid.addComponent("water", WATER_MOLES);
    if (cation != null) {
      fluid.addComponent(cation, molality);
      fluid.addComponent("Cl-", chlorides * molality);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(multiPhaseCheck);
    new ThermodynamicOperations(fluid).TPflash();
    return fluid;
  }

  /**
   * Finds the phase with the activity model.
   *
   * @param fluid flashed fluid
   * @return Pitzer phase
   */
  private static PhaseInterface pitzerPhase(SystemInterface fluid) {
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      if (fluid.getPhase(phase) instanceof PhasePitzer) {
        return fluid.getPhase(phase);
      }
    }
    throw new AssertionError("No Pitzer phase in the result");
  }

  /**
   * Compares two results phase by phase.
   *
   * @param expected result with the multiphase check
   * @param actual result without it
   */
  private static void assertSamePhases(SystemInterface expected, SystemInterface actual) {
    assertEquals(expected.getNumberOfPhases(), actual.getNumberOfPhases());
    for (int phase = 0; phase < expected.getNumberOfPhases(); phase++) {
      assertEquals(expected.getPhase(phase).getClass(), actual.getPhase(phase).getClass());
      assertEquals(expected.getPhase(phase).getType(), actual.getPhase(phase).getType());
      assertEquals(expected.getBeta(phase), actual.getBeta(phase), 1.0e-8);
      for (int component = 0; component < expected.getNumberOfComponents(); component++) {
        assertEquals(expected.getPhase(phase).getComponent(component).getx(),
            actual.getPhase(phase).getComponent(component).getx(), 1.0e-8);
      }
    }
  }

  /**
   * The ion activity coefficients at 25 °C must be those of the measured mean activity coefficient (0.604 for KCl and
   * 0.657 for NaCl at 1 mol/kg, Robinson and Stokes), not a value near one from the gas model.
   */
  @ParameterizedTest
  @CsvSource({"K+, 1.01325, 0.604", "K+, 10.0, 0.604", "K+, 100.0, 0.604", "Na+, 1.01325, 0.657", "Na+, 10.0, 0.657"})
  void brineWithoutGasUsesTheActivityModel(String cation, double pressure, double measured) {
    SystemInterface fluid = flash(cation, 1, 1.0, null, 0.0, 25.0, pressure, false);

    assertEquals(1, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
    PhaseInterface brine = pitzerPhase(fluid);
    int water = brine.getComponent("water").getComponentNumber();
    double cationCoefficient = brine.getActivityCoefficient(brine.getComponent(cation).getComponentNumber(), water);
    double anionCoefficient = brine.getActivityCoefficient(brine.getComponent("Cl-").getComponentNumber(), water);
    assertEquals(measured, Math.sqrt(cationCoefficient * anionCoefficient), 0.005);
    assertFalse(fluid.doMultiPhaseCheck(), "The option of the caller must be kept");
  }

  /** The result must not depend on the multiphase check, also for a boiling brine. */
  @ParameterizedTest
  @CsvSource({"K+, 1, 60.0, 10.0", "Na+, 1, 95.0, 1.01325", "Na+, 1, 110.0, 1.01325", "Ca++, 2, 25.0, 1.01325",
      "Ca++, 2, 110.0, 1.01325"})
  void resultIsTheSameWithTheMultiphaseCheck(String cation, int chlorides, double celsius, double pressure) {
    assertSamePhases(flash(cation, chlorides, 1.0, null, 0.0, celsius, pressure, true),
        flash(cation, chlorides, 1.0, null, 0.0, celsius, pressure, false));
  }

  /** Pure water is a liquid below its boiling point and steam above it. */
  @Test
  void pureWaterFollowsTheVapourPressureOfTheActivityModel() {
    for (boolean multiPhaseCheck : new boolean[] {false, true}) {
      SystemInterface liquid = flash(null, 0, 0.0, null, 0.0, 95.0, 1.01325, multiPhaseCheck);
      assertEquals(PhaseType.AQUEOUS, pitzerPhase(liquid).getType());

      SystemInterface steam = flash(null, 0, 0.0, null, 0.0, 110.0, 1.01325, multiPhaseCheck);
      assertEquals(1, steam.getNumberOfPhases());
      assertEquals(PhaseType.GAS, steam.getPhase(0).getType());
    }
  }

  /** A little dissolved CO2 stays in the brine. Before, 79 % of the feed was returned as a gas of pure water. */
  @ParameterizedTest
  @CsvSource({"1.0e-4, false", "1.0e-4, true", "0.01, false", "0.01, true", "0.3, true"})
  void dissolvedGasDoesNotGiveAGasOfLiquidWater(double co2, boolean multiPhaseCheck) {
    SystemInterface fluid = flash("Na+", 1, 1.0, "CO2", co2, 25.0, 50.0, multiPhaseCheck);

    assertEquals(1, fluid.getNumberOfPhases());
    PhaseInterface brine = pitzerPhase(fluid);
    assertEquals(co2 / (WATER_MOLES + 2.0 + co2), brine.getComponent("CO2").getx(), 1.0e-12);
  }

  /** Oversaturation must give a second phase with equal fugacity: gas CO2 at 10 bara and liquid H2S at 100 bara. */
  @ParameterizedTest
  @CsvSource({"CO2, 10.0, false", "CO2, 10.0, true", "H2S, 100.0, false", "H2S, 100.0, true"})
  void oversaturatedBrineGetsASecondPhase(String gas, double pressure, boolean multiPhaseCheck) {
    SystemInterface fluid = flash("Na+", 1, 1.0, gas, 3.0, 25.0, pressure, multiPhaseCheck);

    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(1.0, fluid.getPhase(0).getFugacity(gas) / fluid.getPhase(1).getFugacity(gas), 1.0e-5);
    assertEquals(1.0, fluid.getPhase(0).getFugacity("water") / fluid.getPhase(1).getFugacity("water"), 1.0e-5);
    assertTrue(fluid.getPhase(0).getComponent(gas).getx() > 0.9);
  }

  /** A mixed solvent stays one phase, also when the solvent has no fitted parameters in the activity model. */
  @ParameterizedTest
  @CsvSource({"MDEA, false", "MDEA, true", "TEG, false", "TEG, true"})
  void mixedSolventIsNotSplit(String solvent, boolean multiPhaseCheck) {
    SystemInterface fluid = flash(null, 0, 0.0, solvent, 6.0, 40.0, 50.0, multiPhaseCheck);

    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(6.0 / (WATER_MOLES + 6.0), pitzerPhase(fluid).getComponent(solvent).getx(), 1.0e-12);
  }

  /**
   * A brine that boils dry has no solution without solid salt. The hybrid flash refuses it.
   */
  @Test
  void brineThatBoilsDryIsRefusedOrKeepsTheFeed() {
    assertThrows(IllegalStateException.class, () -> flash("Na+", 1, 1.0, "methane", 1.0, 150.0, 1.01325, true));

    SystemInterface fluid = flash("Na+", 1, 1.0, "methane", 1.0, 150.0, 1.01325, false);
    assertFalse(fluid.doMultiPhaseCheck());
    assertEquals(1.0, fluid.getTotalNumberOfMoles() / (WATER_MOLES + 3.0), 1.0e-12);
  }

  /** The same fluid object must give the same answer when it is flashed again at other conditions. */
  @Test
  void repeatedFlashAndChangedConditionsWork() {
    SystemInterface fluid = flash("K+", 1, 1.0, "methane", 1.0e-6, 25.0, 100.0, false);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    assertSamePhases(flash("K+", 1, 1.0, "methane", 1.0e-6, 25.0, 100.0, true), fluid);

    fluid.setTemperature(110.0 + 273.15);
    fluid.setPressure(1.01325);
    operations.TPflash();
    assertSamePhases(flash("K+", 1, 1.0, "methane", 1.0e-6, 110.0, 1.01325, true), fluid);
  }

  /** A gas with traces of water keeps its result. */
  @Test
  void gasWithTraceWaterIsUnchanged() {
    SystemInterface fluid = flash(null, 0, 0.0, "methane", 1.0e7, 25.0, 100.0, false);

    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
  }

  /** Salt solubility in mol/kg water. Measured: NaCl 6.15 and KCl 4.77 at 25 °C, NaCl 6.34 at 60 °C. */
  @ParameterizedTest
  @CsvSource({"NaCl, Na+, 25.0, 1.01325, 6.15, 0.03", "NaCl, Na+, 25.0, 10.0, 6.15, 0.03",
      "NaCl, Na+, 60.0, 1.01325, 6.34, 0.03", "KCl, K+, 25.0, 1.01325, 4.77, 0.06"})
  void saltSolubilityUsesTheActivityModel(String salt, String cation, double celsius, double pressure, double measured,
      double relativeTolerance) throws Exception {
    for (boolean multiPhaseCheck : new boolean[] {false, true}) {
      SystemInterface fluid = flash(cation, 1, 1.0e-9, null, 0.0, celsius, pressure, multiPhaseCheck);
      new ThermodynamicOperations(fluid).calcSaltSaturation(salt);
      assertEquals(measured, fluid.getComponent("Cl-").getNumberOfmoles(), measured * relativeTolerance);
      assertEquals(PhaseType.AQUEOUS, pitzerPhase(fluid).getType());
    }
  }
}
