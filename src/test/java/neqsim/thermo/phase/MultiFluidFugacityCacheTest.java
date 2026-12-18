package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks that each multi-fluid phase reports fugacities for its own thermodynamic state (issue 5569).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class MultiFluidFugacityCacheTest {
  private static final double TEMPERATURE = 169.09;
  private static final double PRESSURE = 204.51;
  private static final double TOLERANCE = 1e-11;

  /**
   * Build the hydrogen/methane fluid without running a flash.
   *
   * @param eosCg use EOS-CG when true, GERG-2008 otherwise
   * @param hydrogen hydrogen mole fraction
   * @return an uninitialized fluid
   */
  private static SystemInterface fluid(boolean eosCg, double hydrogen) {
    SystemInterface fluid = eosCg ? new SystemEOSCGEos(TEMPERATURE, PRESSURE)
        : new SystemGERG2008Eos(TEMPERATURE, PRESSURE);
    fluid.addComponent("hydrogen", hydrogen);
    fluid.addComponent("methane", 1.0 - hydrogen);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Initialize a separate phase at the requested composition and density branch.
   *
   * @param eosCg use EOS-CG when true
   * @param hydrogen hydrogen mole fraction
   * @param type requested phase type
   * @return initialized phase
   */
  private static PhaseGERG2008Eos reference(boolean eosCg, double hydrogen, PhaseType type) {
    SystemInterface system = fluid(eosCg, hydrogen);
    system.init(0);
    PhaseGERG2008Eos phase = (PhaseGERG2008Eos) system.getPhase(0);
    phase.init(1.0, 2, 3, type, 1.0);
    return phase;
  }

  /**
   * Compare stored coefficients first so a lazy read cannot repair the state before the check.
   *
   * @param expected independently initialized reference phase
   * @param actual phase under test
   */
  private static void assertFugacities(PhaseGERG2008Eos expected, PhaseGERG2008Eos actual) {
    for (int i = 0; i < 2; i++) {
      double value = expected.getLogFugacityCoefficient(i);
      assertEquals(value, actual.getComponent(i).getLogFugacityCoefficient(), TOLERANCE);
      assertEquals(value, actual.getLogFugacityCoefficient(i), TOLERANCE);
    }
  }

  /**
   * Compare the flash, reinitialization and explicit invalidation with the same local phase states.
   *
   * @param eosCg use EOS-CG when true
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void flashFugacitiesMatchFreshLocalStates(boolean eosCg) {
    SystemInterface fluid = fluid(eosCg, 0.5);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(eosCg ? 2 : 1, fluid.getNumberOfPhases());
    if (!eosCg) {
      // CoolProp 8.1 strict GERG-2008, quoted to five decimal places in issue 5569.
      assertEquals(0.54204, fluid.getPhase(0).getComponent(0).getLogFugacityCoefficient(), 5e-6);
      assertEquals(-1.41874, fluid.getPhase(0).getComponent(1).getLogFugacityCoefficient(), 5e-6);
    }
    for (int stage = 0; stage < 3; stage++) {
      if (stage > 0) {
        fluid.init(3);
      }
      for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
        PhaseGERG2008Eos phase = (PhaseGERG2008Eos) fluid.getPhase(j);
        assertFugacities(reference(eosCg, phase.getComponent(0).getx(), phase.getType()), phase);
        if (stage == 1) {
          phase.invalidateCache();
        }
      }
    }
  }

  /**
   * A direct derivative read at a trial temperature must not corrupt the restored state.
   *
   * @param eosCg use EOS-CG when true
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void restoredStateDiscardsTrialDerivatives(boolean eosCg) {
    PhaseGERG2008Eos initial = reference(eosCg, 0.5, PhaseType.GAS);
    PhaseGERG2008Eos phase = reference(eosCg, 0.5, PhaseType.GAS);
    phase.setTemperature(180.0);
    assertTrue(Math.abs(phase.getLogFugacityCoefficient(0) - initial.getLogFugacityCoefficient(0)) > 0.01);
    phase.setTemperature(TEMPERATURE);
    phase.init(1.0, 2, 3, PhaseType.GAS, 1.0);
    assertFugacities(initial, phase);
  }

  /**
   * A trial composition on a clone must leave the original cache usable in both directions.
   *
   * @param eosCg use EOS-CG when true
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void cloneTrialAndOriginalAreIndependent(boolean eosCg) {
    PhaseGERG2008Eos initial = reference(eosCg, 0.5, PhaseType.GAS);
    PhaseGERG2008Eos clone = initial.clone();
    PhaseGERG2008Eos trial = reference(eosCg, 0.6, PhaseType.GAS);
    clone.getComponent(0).setx(0.6);
    clone.getComponent(1).setx(0.4);
    assertEquals(trial.getLogFugacityCoefficient(0), clone.getLogFugacityCoefficient(0), TOLERANCE);
    assertFugacities(reference(eosCg, 0.5, PhaseType.GAS), initial);
    clone.getComponent(0).setx(0.5);
    clone.getComponent(1).setx(0.5);
    assertEquals(initial.getLogFugacityCoefficient(0), clone.getLogFugacityCoefficient(0), TOLERANCE);
  }

  /**
   * Initializing the trial state after a derivative read must refresh bulk properties as well.
   *
   * @param eosCg use EOS-CG when true
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void acceptedTrialRefreshesBulkProperties(boolean eosCg) {
    PhaseGERG2008Eos phase = reference(eosCg, 0.5, PhaseType.GAS);
    PhaseGERG2008Eos expected = reference(eosCg, 0.5, PhaseType.GAS);
    expected.setTemperature(180.0);
    expected.init(1.0, 2, 3, PhaseType.GAS, 1.0);
    phase.setTemperature(180.0);
    assertEquals(expected.getLogFugacityCoefficient(0), phase.getLogFugacityCoefficient(0), TOLERANCE);
    phase.init(1.0, 2, 3, PhaseType.GAS, 1.0);
    assertFugacities(expected, phase);
    assertEquals(expected.getEnthalpy(), phase.getEnthalpy(), TOLERANCE);
  }

  /**
   * Changing an exported Helmholtz derivative must leave the cached phase and its clone unchanged.
   *
   * @param eosCg use EOS-CG when true
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void exportedHelmholtzArraysDoNotExposeMutableCache(boolean eosCg) {
    PhaseGERG2008Eos phase = reference(eosCg, 0.5, PhaseType.GAS);
    PhaseGERG2008Eos copy = phase.clone();
    double ideal = phase.getAlpha0()[0].val;
    double residual = phase.getAlphaRes()[0][0].val;
    copy.getAlpha0()[0].val = Double.NaN;
    copy.getAlphaRes()[0][0].val = Double.NaN;
    for (PhaseGERG2008Eos p : new PhaseGERG2008Eos[] {phase, copy}) {
      assertEquals(ideal, p.getAlpha0()[0].val, 0.0);
      assertEquals(residual, p.getAlphaRes()[0][0].val, 0.0);
    }
  }

  /**
   * Small composition steps used for differentiation must refresh the key.
   *
   * @param eosCg use EOS-CG when true
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void smallCompositionChangeRefreshesFugacities(boolean eosCg) {
    PhaseGERG2008Eos phase = reference(eosCg, 0.5, PhaseType.GAS);
    double hydrogen = 0.5 + 5e-11;
    phase.getComponent(0).setx(hydrogen);
    phase.getComponent(1).setx(1.0 - hydrogen);
    phase.init(1.0, 2, 3, PhaseType.GAS, 1.0);
    assertFugacities(reference(eosCg, hydrogen, PhaseType.GAS), phase);
  }
}
