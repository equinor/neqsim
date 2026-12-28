package neqsim.mathlib.nonlinearsolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentPR;

/**
 * Analytical polynomial roots for zero curvature and stationary starting points.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class NewtonRhapsonTest {
  /** Verify the Peng-Robinson attraction parameter inversion on its conventional branch. */
  @Test
  void recoversPengRobinsonAcentricFactor() {
    ComponentPR component = new ComponentPR("methane", 1.0, 1.0, 0);
    for (double omega : new double[] {-0.1, 0.0, 0.2, 0.45}) {
      double m = 0.37464 + 1.54226 * omega - 0.26992 * omega * omega;
      component.getAttractiveTerm().setm(m);
      assertEquals(omega, component.getAcentricFactor(), 1e-12);
    }
  }

  /** Zero curvature requires a first-order step. */
  @Test
  void solvesLinearPolynomial() {
    NewtonRhapson solver = new NewtonRhapson();
    solver.setOrder(1);
    solver.setConstants(new double[] {1.0, -0.25});
    assertEquals(0.25, solver.solve(0.0), 1e-14);
  }

  /** An exact repeated root needs no derivative division in either solver. */
  @Test
  void acceptsStationaryRoot() {
    NewtonRhapson solver = new NewtonRhapson();
    solver.setOrder(2);
    solver.setConstants(new double[] {1.0, -1.0, 0.25});
    assertEquals(0.5, solver.solve(0.5), 0.0);
  }

  /** The first-order entry point must also accept an exact repeated root. */
  @Test
  void acceptsStationaryRootFirstOrder() {
    NewtonRhapson solver = new NewtonRhapson();
    solver.setOrder(2);
    solver.setConstants(new double[] {1.0, -1.0, 0.25});
    assertEquals(0.5, solver.solve1order(0.5), 0.0);
  }

  /** Check the residual of an ordinary cubic from a non-root initial value. */
  @Test
  void convergesOnMonotoneCubic() {
    NewtonRhapson solver = new NewtonRhapson();
    solver.setOrder(3);
    solver.setConstants(new double[] {1.0, 0.0, 1.0, -0.625});
    assertEquals(0.5, solver.solve(0.4), 1e-10);
    assertEquals(0.5, solver.solve1order(0.4), 1e-10);
  }
}
