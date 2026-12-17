package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests phase-amount reconstruction in the two-phase Newton solver.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SysNewtonRhapsonTPflashTest {
  /**
   * Construct a feasible Newton iterate by subtracting the known incipient inventory from the feed. Its composition
   * must sum to one before the first fugacity evaluation, independently of progress toward equilibrium.
   */
  @Test
  void normalizesIncipientSecondPhaseWithoutLosingFeed() {
    SystemSrkEos fluid = new SystemSrkEos(200.56, 30.0);
    fluid.addComponent("methane", 0.695);
    fluid.addComponent("CO2", 0.305);
    fluid.setMixingRule("classic");
    fluid.init(0);
    double secondFraction = 1.0e-8;
    double[] secondComposition = {0.4, 0.6};
    fluid.setBeta(1.0 - secondFraction);
    for (int i = 0; i < secondComposition.length; i++) {
      double feed = fluid.getPhase(0).getComponent(i).getz();
      fluid.getPhase(0).getComponent(i).setx((feed - secondFraction * secondComposition[i]) / fluid.getBeta());
    }

    new SysNewtonRhapsonTPflash(fluid, 2, fluid.getNumberOfComponents()).init();

    double sum = 0.0;
    for (int i = 0; i < secondComposition.length; i++) {
      double first = fluid.getPhase(0).getComponent(i).getx();
      double second = fluid.getPhase(1).getComponent(i).getx();
      sum += second;
      assertEquals(secondComposition[i], second, Math.ulp(1.0) / secondFraction);
      assertEquals(fluid.getPhase(0).getComponent(i).getz(), fluid.getBeta(0) * first + fluid.getBeta(1) * second,
          2.0 * Math.ulp(1.0));
    }
    assertEquals(1.0, sum, 2.0 * Math.ulp(1.0));
  }

  /** A reused Newton solver must follow a component entering and leaving the active set. */
  @Test
  void zeroInventoryConstrainsOnlyTheAbsentComponent() {
    SysNewtonRhapsonTPflash solver = null;
    for (double nitrogen : new double[] {0.0, 0.01, 0.0}) {
      SystemSrkEos fluid = new SystemSrkEos(200.56, 30.0);
      fluid.addComponent("methane", 0.695 - nitrogen);
      fluid.addComponent("nitrogen", nitrogen);
      fluid.addComponent("CO2", 0.305);
      fluid.setMixingRule("classic");
      new ThermodynamicOperations(fluid).TPflash();
      assertEquals(2, fluid.getNumberOfPhases());
      double reference = fluid.getBeta();
      // Perturb a closed split so the solver must take a nonzero step in the active subspace.
      fluid.setBeta(reference * 0.9999);
      if (solver == null) {
        solver = new SysNewtonRhapsonTPflash(fluid, 2, fluid.getNumberOfComponents());
      } else {
        solver.setSystem(fluid);
      }
      for (int step = 0; step < 3; step++) {
        assertTrue(Double.isFinite(solver.solve()));
      }
      solver.init();
      assertEquals(reference, fluid.getBeta(), 1.0e-8);
      double recovered = 0.0;
      for (int phase = 0; phase < 2; phase++) {
        double fraction = fluid.getPhase(phase).getComponent("nitrogen").getx();
        assertTrue(fraction >= 0.0);
        assertTrue(Double.isFinite(fluid.getPhase(phase).getComponent("nitrogen").getK()));
        recovered += fluid.getBeta(phase) * fraction;
      }
      assertEquals(nitrogen, recovered, 1.0e-14);
    }
  }

  /** With no positive component there are no feasible Newton variables. */
  @Test
  void rejectsEmptyFeed() {
    SystemSrkEos empty = new SystemSrkEos(200.56, 30.0);
    empty.addComponent("methane", 0.0);
    empty.addComponent("CO2", 0.0);
    SysNewtonRhapsonTPflash solver = new SysNewtonRhapsonTPflash(empty, 2, 2);
    assertThrows(IllegalStateException.class, solver::init);
  }
}
