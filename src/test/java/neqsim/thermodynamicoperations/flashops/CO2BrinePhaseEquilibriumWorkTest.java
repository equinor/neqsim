package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;

/**
 * Deterministic work-count regression for the constrained CO2/brine flash.
 *
 * @author Even Solbraa and contributors
 * @version 1.0
 */
class CO2BrinePhaseEquilibriumWorkTest {
  /**
   * Counts level-one phase evaluations in a feed and its clones without sharing counters between independent feeds.
   *
   * @author Even Solbraa and contributors
   * @version 1.0
   */
  private static final class CountingFluid extends SystemElectrolyteCPAstatoil {
    private static final long serialVersionUID = 1L;
    private final AtomicInteger evaluations = new AtomicInteger();

    /**
     * Creates an instrumented electrolyte fluid.
     *
     * @param temperature temperature in K
     * @param pressure pressure in bara
     */
    CountingFluid(double temperature, double pressure) {
      super(temperature, pressure);
    }

    /** {@inheritDoc} */
    @Override
    public void init(int level) {
      if (level == 1 && evaluations != null) {
        evaluations.addAndGet(getNumberOfPhases());
      }
      super.init(level);
    }

    /** {@inheritDoc} */
    @Override
    public void init(int level, int phase) {
      if (level == 1 && evaluations != null) {
        evaluations.incrementAndGet();
      }
      super.init(level, phase);
    }
  }

  /**
   * Retains the measured work reduction on the twelve benchmark feeds without a machine-dependent wall-time gate. The
   * measured baseline and optimized counts were 1026 and 954, respectively. The ceiling leaves room for platform-level
   * iteration differences while still detecting a return to the baseline work.
   */
  @Test
  void constrainedFlashRetainsPhaseEvaluationSavings() {
    double[] temperatures = {323.15, 373.15, 423.15};
    double[] pressures = {50.0, 100.0, 150.0, 200.0};
    double[] saltMoles = {1.0, 3.0, 6.0};
    int index = 0;
    int totalEvaluations = 0;
    for (double temperature : temperatures) {
      for (double pressure : pressures) {
        CountingFluid fluid = new CountingFluid(temperature, pressure);
        fluid.addComponent("CO2", 10.0);
        fluid.addComponent("water", 55.51);
        fluid.addComponent("Na+", saltMoles[index % saltMoles.length]);
        fluid.addComponent("Cl-", saltMoles[index % saltMoles.length]);
        fluid.setMixingRule(10);
        fluid.setMultiPhaseCheck(true);
        fluid.evaluations.set(0);
        new CO2BrinePhaseEquilibrium(fluid).run();
        assertEquals(2, fluid.getNumberOfPhases());
        int work = fluid.evaluations.get();
        assertTrue(work > 0, "The counter must observe evaluations in cloned trial systems");
        totalEvaluations += work;
        index++;
      }
    }
    assertEquals(12, index);
    assertTrue(totalEvaluations <= 1000, "Unexpected level-one phase evaluation count: " + totalEvaluations);
  }
}
