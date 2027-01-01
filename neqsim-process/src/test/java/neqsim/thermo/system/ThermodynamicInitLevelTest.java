package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseInterface;

/**
 * Checks that named initialization preserves the integer API's fluid and phase behavior.
 *
 * @author NeqSim Developers
 * @version 1.0
 */
class ThermodynamicInitLevelTest {
  /**
   * Compares each named mode against its integer equivalent on the same SRK mixture.
   *
   * @param level named initialization level
   * @param legacyCode equivalent integer mode
   */
  @ParameterizedTest
  @CsvSource({"COMPOSITION,0", "EOS,1", "CALORIC,2", "COMPOSITION_DERIVATIVES,3", "NUMERICAL_TP_DERIVATIVES,4"})
  void wholeFluidMatchesLegacyInitialization(ThermodynamicInitLevel level, int legacyCode) {
    SystemInterface expected = fluid();
    SystemInterface actual = expected.clone();
    expected.init(legacyCode);
    actual.init(level);
    assertEquals(expected.getNumberOfPhases(), actual.getNumberOfPhases());
    for (int phase = 0; phase < expected.getNumberOfPhases(); phase++) {
      assertPhaseState(expected.getPhase(phase), actual.getPhase(phase), legacyCode);
    }
  }

  /**
   * Compares the named and integer phase overloads and checks that the other phase is not initialized.
   */
  @Test
  void caloricInitializationCanTargetOnePhase() {
    SystemInterface expected = fluid();
    expected.init(0);
    SystemInterface actual = expected.clone();
    int untouchedLevel = actual.getPhase(0).getInitType();
    expected.init(2, 1);
    actual.init(ThermodynamicInitLevel.CALORIC, 1);
    assertPhaseState(expected.getPhase(1), actual.getPhase(1), 2);
    assertEquals(untouchedLevel, actual.getPhase(0).getInitType());
  }

  /**
   * Rejects a whole-fluid numerical derivative request on the selected-phase overload.
   */
  @Test
  void numericalDerivativeModeCannotTargetOnePhase() {
    SystemInterface fluid = fluid();
    assertThrows(IllegalArgumentException.class, () -> fluid.init(ThermodynamicInitLevel.NUMERICAL_TP_DERIVATIVES, 0));
  }

  /**
   * Creates an SRK test mixture.
   *
   * @return fluid before thermodynamic initialization
   */
  private static SystemInterface fluid() {
    SystemInterface fluid = new SystemSrkEos(310.0, 40.0);
    fluid.addComponent("methane", 0.7);
    fluid.addComponent("n-heptane", 0.3);
    fluid.setMixingRule(2);
    return fluid;
  }

  /**
   * Compares state at the requested level without triggering higher initialization through property getters.
   *
   * @param expected phase initialized through the legacy API
   * @param actual phase initialized through the named API
   * @param legacyCode equivalent integer mode
   */
  private static void assertPhaseState(PhaseInterface expected, PhaseInterface actual, int legacyCode) {
    assertEquals(expected.getInitType(), actual.getInitType());
    assertEquals(expected.getType(), actual.getType());
    assertEquals(expected.getComponent(0).getx(), actual.getComponent(0).getx());
    if (legacyCode > 0) {
      assertEquals(expected.getZ(), actual.getZ());
      assertEquals(expected.getComponent(0).getLogFugacityCoefficient(),
          actual.getComponent(0).getLogFugacityCoefficient());
    }
    if (legacyCode >= 2) {
      assertEquals(expected.getEnthalpy(), actual.getEnthalpy());
      assertEquals(expected.getComponent(0).getdfugdt(), actual.getComponent(0).getdfugdt());
      assertEquals(expected.getComponent(0).getdfugdp(), actual.getComponent(0).getdfugdp());
    }
    if (legacyCode == 3) {
      assertEquals(expected.getComponent(0).getdfugdn(1), actual.getComponent(0).getdfugdn(1));
    }
  }
}
