package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * PH flash stall handling for CPA glycol / water / aromatic mixtures.
 *
 * <p>
 * The feed stage of a DRIZO TEG still column (rich TEG, water, BTEX solvent vapour at 1.35 bara) exposed a PH flash
 * that ran to the 200 iteration cap because the relative enthalpy residual never reached 1e-8, even when the iteration
 * was started at the exact solution. The stall detector must accept the solution in a handful of iterations without
 * changing the converged temperature.
 * </p>
 *
 * @author AHNY
 * @version 1.0
 */
class PHFlashStallTest {
  /**
   * Reproduce the produced-water pressure drop in EvenSol/NeqSim-Colab issue 437. Component amounts are moles,
   * temperatures are kelvin and pressures are absolute bar.
   *
   * @param multiphase whether to test for additional fluid phases
   * @return equilibrated valve feed at 65.9 degrees Celsius
   */
  private SystemInterface producedWater(boolean multiphase) {
    SystemInterface feed = new SystemPrEos(273.15 + 65.9, 51.21);
    String[] components = {"methane", "ethane", "propane", "n-butane", "n-pentane", "water", "n-hexane", "n-heptane",
        "n-nonane", "nC10", "nC20"};
    double[] moles = {0.00265, 0.00110, 0.00108, 0.0012, 0.001, 0.984, 0.001, 0.0024, 0.0025, 0.0023, 0.0019};
    for (int i = 0; i < components.length; i++) {
      feed.addComponent(components[i], moles[i]);
    }
    feed.setMixingRule("classic");
    feed.setMultiPhaseCheck(multiphase);
    new ThermodynamicOperations(feed).TPflash();
    feed.initProperties();
    return feed;
  }

  /** The diagnostic must explain the rejected state without changing the caller's phase policy. */
  @Test
  void producedWaterLetdownReportsMissingPhaseOnFailure() {
    SystemInterface feed = producedWater(false);
    double enthalpy = feed.getEnthalpy();
    feed.setPressure(1.01325);
    boolean warm = ThermodynamicModelSettings.isUseWarmStartKValues();
    PHflash.ConvergenceException failure = assertThrows(PHflash.ConvergenceException.class,
        () -> new ThermodynamicOperations(feed).PHflash(enthalpy));
    assertTrue(failure.getMessage().contains("relative enthalpy residual"));
    assertTrue(failure.getMessage().contains("setMultiPhaseCheck(true)"), failure.getMessage());
    assertFalse(feed.doMultiPhaseCheck());
    assertEquals(2, feed.getNumberOfPhases());
    assertEquals(1.01325, feed.getPressure(), 1e-10);
    assertEquals(warm, ThermodynamicModelSettings.isUseWarmStartKValues());
  }

  /** Rebuild and equilibrate the feed before retrying so the inlet enthalpy uses the same phase policy. */
  @Test
  void producedWaterLetdownClosesWithThreePhases() {
    SystemInterface feed = producedWater(true);
    double enthalpy = feed.getEnthalpy();
    feed.setPressure(1.01325);
    new ThermodynamicOperations(feed).PHflash(enthalpy);
    assertEquals(3, feed.getNumberOfPhases());
    assertTrue(feed.hasPhaseType("gas") && feed.hasPhaseType("oil") && feed.hasPhaseType("aqueous"));
    assertEquals(64.423, feed.getTemperature("C"), 0.01);
    assertEquals(enthalpy, feed.getEnthalpy(), 1e-8 * Math.max(1.0, Math.abs(enthalpy)));
  }

  /** A stalled binary gas flash has no evidence of a missing liquid phase. */
  @Test
  void unrelatedStallHasNoMultiphaseAdvice() {
    ScriptedResidualPHflash flash = new ScriptedResidualPHflash(new double[] {0.01});
    PHflash.ConvergenceException failure = assertThrows(PHflash.ConvergenceException.class, flash::solveQ);
    assertTrue(failure.getMessage().contains("relative enthalpy residual"));
    assertFalse(failure.getMessage().contains("setMultiPhaseCheck"));
  }

  /**
   * Controlled residuals isolate the outer solver's stop condition from TP-flash numerical noise.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class ScriptedResidualPHflash extends PHflash {
    private static final long serialVersionUID = 1000L;
    private final double[] relativeResiduals;
    private int completedTpFlashes;

    /**
     * Create a solver with one prescribed residual per completed inner flash.
     *
     * @param relativeResiduals initial residual followed by residuals after successive inner flashes
     */
    private ScriptedResidualPHflash(double[] relativeResiduals) {
      super(residualTestSystem(), 1.0, 0);
      this.relativeResiduals = relativeResiduals.clone();
      tpFlash = new TPflash(system) {
        private static final long serialVersionUID = 1000L;

        /** {@inheritDoc} */
        @Override
        public void run() {
          completedTpFlashes++;
        }
      };
    }

    /** {@inheritDoc} */
    @Override
    public double calcdQdT() {
      return relativeResiduals[Math.min(completedTpFlashes, relativeResiduals.length - 1)];
    }

    /** {@inheritDoc} */
    @Override
    public double calcdQdTT() {
      return -1.0e6;
    }
  }

  /**
   * Create a material system for controlled outer-solver tests.
   *
   * @return two-component cubic-EOS system
   */
  private static SystemInterface residualTestSystem() {
    SystemInterface system = new SystemSrkEos(300.0, 1.0);
    system.addComponent("methane", 0.8);
    system.addComponent("ethane", 0.2);
    system.setMixingRule(2);
    return system;
  }

  /** An acceptable residual plateau must activate the relaxed stop for either residual sign. */
  @Test
  void acceptableResidualPlateauStopsWithoutReachingIterationCap() {
    for (double residual : new double[] {5.0e-7, -5.0e-7}) {
      ScriptedResidualPHflash flash = new ScriptedResidualPHflash(new double[] {residual});

      flash.solveQ();

      assertEquals(residual, flash.calcdQdT(), 0.0);
      assertEquals(PHflash.STALL_ITERATIONS_WITHOUT_IMPROVEMENT + 1, flash.completedTpFlashes);
      assertTrue(flash.getLastIterationCount() < 200);
    }
  }

  /** A historical good residual must not accept a current residual outside the stall tolerance. */
  @Test
  void historicalGoodResidualDoesNotAcceptDeterioratedIterate() {
    double[] residuals = new double[22];
    Arrays.fill(residuals, 0.1);
    residuals[1] = 5.0e-7;
    residuals[20] = 0.0;
    residuals[21] = 0.0;
    ScriptedResidualPHflash flash = new ScriptedResidualPHflash(residuals);

    flash.solveQ();

    assertEquals(0.0, flash.calcdQdT(), 0.0, "The returned iterate must satisfy the enthalpy target");
    assertEquals(21, flash.completedTpFlashes, "The solver must continue until the sequence converges");
    assertTrue(flash.getLastIterationCount() < 200);
  }

  /**
   * Build the DRIZO still feed stage mixture.
   *
   * @return two phase CPA system at 1.35 bara
   */
  private static SystemInterface drizoFeedStageMixture() {
    SystemInterface system = new SystemSrkCPAstatoil(273.15 + 137.0, 1.35);
    system.addComponent("methane", 0.002);
    system.addComponent("CO2", 0.001);
    system.addComponent("water", 0.55);
    system.addComponent("TEG", 0.95);
    system.addComponent("benzene", 0.11);
    system.addComponent("toluene", 0.05);
    system.addComponent("m-Xylene", 0.01);
    system.addComponent("n-hexane", 0.02);
    system.addComponent("n-heptane", 0.01);
    system.setMixingRule(10);
    system.setMultiPhaseCheck(false);
    return system;
  }

  @Test
  void phFlashStartedAtSolutionStopsQuickly() {
    SystemInterface system = drizoFeedStageMixture();
    TPflash tpFlash = new TPflash(system);
    tpFlash.run();
    system.init(2);
    double enthalpy = system.getEnthalpy();
    double temperature = system.getTemperature();
    assertEquals(2, system.getNumberOfPhases());

    PHflash phFlash = new PHflash(system, enthalpy, 0);
    phFlash.run();

    assertEquals(temperature, system.getTemperature(), 1.0e-2);
    assertEquals(enthalpy, system.getEnthalpy(), Math.abs(enthalpy) * PHflash.STALL_RELATIVE_ENTHALPY_TOLERANCE);
    assertTrue(phFlash.getLastIterationCount() < 60,
        "PH flash stalled: " + phFlash.getLastIterationCount() + " iterations");
  }

  @Test
  void phFlashFromRemoteStartConvergesToSameTemperature() {
    SystemInterface reference = drizoFeedStageMixture();
    new TPflash(reference).run();
    reference.init(2);
    double enthalpy = reference.getEnthalpy();
    double temperature = reference.getTemperature();

    SystemInterface system = drizoFeedStageMixture();
    system.setTemperature(273.15 + 100.0);
    PHflash phFlash = new PHflash(system, enthalpy, 0);
    phFlash.run();

    assertEquals(temperature, system.getTemperature(), 5.0e-2);
    assertEquals(enthalpy, system.getEnthalpy(), Math.abs(enthalpy) * PHflash.STALL_RELATIVE_ENTHALPY_TOLERANCE);
    assertTrue(phFlash.getLastIterationCount() < 100,
        "PH flash stalled: " + phFlash.getLastIterationCount() + " iterations");
  }
}
