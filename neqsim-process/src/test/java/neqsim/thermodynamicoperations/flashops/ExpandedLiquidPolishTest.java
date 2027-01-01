package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/**
 * Numerical regression for the expanded liquid split from the PR case in StabilityOptimizationBenchmark.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ExpandedLiquidPolishTest {
  /**
   * Synthetic CO2-rich mixture near the dew point.
   *
   * @return unflashed feed of one mole
   */
  private static SystemInterface feed() {
    SystemInterface fluid = new SystemPrEos(298.15, 70.0);
    fluid.addComponent("CO2", 0.96);
    fluid.addComponent("methane", 0.03);
    fluid.addComponent("nitrogen", 0.01);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * The phase-fraction refinement on master 34fb85b gives beta 0.961767241690726 at 70 bara. Require the same answer
   * when crossing the phase boundary in either flash mode.
   *
   * @param multiphase whether to enable the additional stability check
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void returnsToOrderedEquilibrium(boolean multiphase) {
    SystemInterface fluid = feed();
    double mass = StabilityOptimizationBenchmark.inventoryMass(fluid);
    fluid.setMultiPhaseCheck(multiphase);
    for (double pressure : new double[] {70.0, 69.75, 70.25, 70.0}) {
      fluid.setPressure(pressure);
      new TPflash(fluid).run();
      assertEquals(pressure < 70.0 ? 1 : 2, fluid.getNumberOfPhases());
      var state = StabilityOptimizationBenchmark.snapshot(fluid, 1.0, mass);
      if (pressure == 70.0) {
        assertEquals(0.961767241690726, fluid.getBeta(), 1.0e-10);
        assertTrue(fluid.getPhase(0).getDensity("kg/m3") < fluid.getPhase(1).getDensity("kg/m3"));
        double minor = Math.min(fluid.getBeta(0), fluid.getBeta(1));
        assertTrue(state.get("maximumLogFugacityResidual").getAsDouble() < minor * 1.0e-12);
      }
      assertTrue(state.get("validationPassed").getAsBoolean());
    }
  }

  /** A deliberately unattainable strict tolerance exercises restoration before the beta fallback. */
  @Test
  void rejectedTrialRestoresBothSlotsAndTheirOwnKValues() {
    SystemInterface fluid = feed();
    TPflash flash = new TPflash(fluid);
    flash.run();
    fluid.getPhase(1).getComponent(0).setK(1.2345);
    SystemInterface saved = fluid.clone();
    assertFalse(flash.tryExpandedSplitNewtonStep(0.0));
    for (int p = 0; p < 2; p++) {
      assertEquals(saved.getPhaseIndex(p), fluid.getPhaseIndex(p));
      assertEquals(saved.getPhase(p).getType(), fluid.getPhase(p).getType());
      assertEquals(saved.getBeta(p), fluid.getBeta(p), 1.0e-15);
      for (int i = 0; i < 3; i++) {
        assertEquals(saved.getPhase(p).getComponent(i).getx(), fluid.getPhase(p).getComponent(i).getx(), 1.0e-15);
        assertEquals(saved.getPhase(p).getComponent(i).getK(), fluid.getPhase(p).getComponent(i).getK());
      }
    }
    assertEquals(saved.getGibbsEnergy(), fluid.getGibbsEnergy(), 1.0e-9);
  }
}
