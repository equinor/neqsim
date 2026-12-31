package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Tests that {@link SystemInterface#setForceSinglePhase(PhaseType)} holds a fluid as one phase until it is released.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ForcedSinglePhaseTest extends neqsim.NeqSimTest {
  /**
   * Hot lean MDEA solution at low pressure. Without reactions the model flashes the CO2 out of it.
   *
   * @return fluid that has not been flashed
   */
  private static SystemInterface leanAmine() {
    SystemInterface fluid = new SystemSrkCPAstatoil(393.15, 1.8);
    fluid.addComponent("CO2", 0.0039);
    fluid.addComponent("water", 0.8653);
    fluid.addComponent("MDEA", 0.1307);
    fluid.setMixingRule(10);
    return fluid;
  }

  /**
   * Flash at the temperature and pressure of the fluid.
   *
   * @param fluid fluid to flash
   */
  private static void flash(SystemInterface fluid) {
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(2);
  }

  /**
   * Check that a fluid is held as one aqueous phase with a liquid density.
   *
   * @param fluid fluid after an initialization or a flash
   */
  private static void assertHeldAsLiquid(SystemInterface fluid) {
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(1, fluid.getMaxNumberOfPhases());
    assertTrue(fluid.isForcePhaseTypes());
    assertEquals(PhaseType.AQUEOUS, fluid.getForcedSinglePhaseType());
    assertEquals(1.0, fluid.getBeta(0), 1e-12);
    fluid.init(1);
    assertTrue(fluid.getPhase(0).getDensity() > 800.0, "density " + fluid.getPhase(0).getDensity());
  }

  /** The forced phase stays through the steps that process units use. */
  @Test
  void staysThroughInitCloneAndFlash() {
    SystemInterface free = leanAmine();
    flash(free);
    assertEquals(2, free.getNumberOfPhases());
    assertNull(free.getForcedSinglePhaseType());

    SystemInterface fluid = leanAmine();
    fluid.setForceSinglePhase("AQUEOUS");
    assertEquals(PhaseType.AQUEOUS, fluid.getPhase(0).getType());
    assertHeldAsLiquid(fluid);
    fluid.init(0);
    assertHeldAsLiquid(fluid);
    flash(fluid);
    assertHeldAsLiquid(fluid);
    SystemInterface copy = fluid.clone();
    copy.init(0);
    flash(copy);
    assertHeldAsLiquid(copy);
    copy.setPressure(70.0);
    new ThermodynamicOperations(copy).PHflash(fluid.getEnthalpy());
    assertHeldAsLiquid(copy);
  }

  /** The type can be changed from liquid to gas. */
  @Test
  void typeCanBeChanged() {
    SystemInterface fluid = leanAmine();
    fluid.setForceSinglePhase(PhaseType.AQUEOUS);
    fluid.setForceSinglePhase(PhaseType.GAS);
    fluid.init(0);
    flash(fluid);
    assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
    assertTrue(fluid.getPhase(0).getDensity() < 5.0, "density " + fluid.getPhase(0).getDensity());
  }

  /** A change of a copy must not reach the original, also in the phase slots that the forced fluid does not use. */
  @Test
  void copySharesNoPhaseWithTheOriginal() {
    SystemInterface fluid = leanAmine();
    fluid.setForceSinglePhase("AQUEOUS");
    SystemInterface copy = fluid.clone();
    for (int slot = 0; slot < 2; slot++) {
      assertNotSame(fluid.getPhases()[slot], copy.getPhases()[slot]);
    }
    copy.addComponent("CO2", 1.0);
    assertEquals(0.0039, fluid.getPhases()[1].getComponent("CO2").getNumberOfmoles(), 1e-12);
  }

  /**
   * After a change of temperature, pressure and composition a released fluid gives the same flash as a new fluid.
   *
   * @param multiPhaseCheck whether a third phase is looked for, set while the fluid is held
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void releasedFluidFlashesLikeANewOne(boolean multiPhaseCheck) {
    SystemInterface held = leanAmine();
    held.setForceSinglePhase("AQUEOUS");
    SystemInterface expected = leanAmine();
    for (SystemInterface fluid : new SystemInterface[] {held, expected}) {
      fluid.setMultiPhaseCheck(multiPhaseCheck);
      fluid.addComponent("CO2", 0.02);
      fluid.setTemperature(350.0);
      fluid.setPressure(1.2);
    }
    flash(held);
    assertHeldAsLiquid(held);

    held.setForcePhaseTypes(false);
    assertNull(held.getForcedSinglePhaseType());
    assertFalse(held.isForcePhaseTypes());
    assertEquals(expected.getMaxNumberOfPhases(), held.getMaxNumberOfPhases());
    flash(held);
    flash(expected);
    assertEquals(2, held.getNumberOfPhases());
    assertEquals(expected.getBeta(0), held.getBeta(0), 1e-8);
    assertEquals(expected.getEnthalpy(), held.getEnthalpy(), Math.abs(expected.getEnthalpy()) * 1e-8);
    assertEquals(expected.getPhase(1).getComponent("CO2").getx(), held.getPhase(1).getComponent("CO2").getx(), 1e-10);
  }

  /** A component that is added while the fluid is held is there after the release. */
  @Test
  void componentAddedWhileHeldSurvivesTheRelease() {
    SystemInterface fluid = leanAmine();
    fluid.setForceSinglePhase("AQUEOUS");
    fluid.addComponent("methane", 0.01);
    fluid.setMixingRule(10);
    fluid.setForcePhaseTypes(false);
    flash(fluid);
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(4, fluid.getPhase(1).getNumberOfComponents());
    assertTrue(fluid.getPhase(0).getComponent("methane").getx() > fluid.getPhase(1).getComponent("methane").getx());
  }

  /** The older use of setForcePhaseTypes without setForceSinglePhase keeps its meaning. */
  @Test
  void phaseTypeFlagAloneDoesNotHoldOnePhase() {
    SystemInterface fluid = leanAmine();
    fluid.setForcePhaseTypes(true);
    fluid.init(0);
    assertNull(fluid.getForcedSinglePhaseType());
    assertEquals(2, fluid.getNumberOfPhases());
  }

  /** A held liquid has no bubble point, and the calculation says so instead of returning a pressure. */
  @Test
  void bubblePointOfAHeldFluidFails() {
    SystemInterface fluid = leanAmine();
    fluid.setForceSinglePhase("AQUEOUS");
    assertThrows(IsNaNException.class, () -> new ThermodynamicOperations(fluid).bubblePointPressureFlash(false));
  }
}
