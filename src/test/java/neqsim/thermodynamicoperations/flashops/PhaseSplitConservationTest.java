package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Random;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Independent equilibrium and conservation checks using constructed tie lines and a TP to PH round trip.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PhaseSplitConservationTest {
  /**
   * Mix known liquid and vapor compositions and recover the prescribed fraction on a neutral basis.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void randomizedPhaseBalances() throws Exception {
    Random random = new Random(572342L);
    RachfordRice solver = new RachfordRice();
    for (int trial = 0; trial < 256; trial++) {
      double a = 0.08 + 0.17 * random.nextDouble();
      double b = 0.65 + 0.20 * random.nextDouble();
      double[] x = trial % 2 == 0 ? new double[] {a, 1 - a} : new double[] {a, 0.5, 0.5 - a};
      double[] y = trial % 2 == 0 ? new double[] {b, 1 - b} : new double[] {b, 0.10, 0.90 - b};
      double vapor = 0.1 + 0.8 * random.nextDouble();
      double ion = (trial & 2) == 0 ? 0.0 : 1e-5;
      double[] k = new double[x.length + (ion > 0 ? 1 : 0)];
      double[] z = new double[k.length];
      for (int j = 0; j < x.length; j++) {
        k[j] = y[j] / x[j];
        z[j] = (1 - ion) * (x[j] + vapor * (y[j] - x[j]));
      }
      if (ion > 0) {
        k[x.length] = 1e-40;
        z[x.length] = ion;
      }
      double[] initialK = k.clone();
      double[] initialZ = z.clone();
      double beta = solver.calcBetaNielsen2023(k, z);
      assertEquals(vapor, beta, k.length == 2 ? 2e-13 : 1e-9, "trial " + trial);
      assertEquals(1.0, solver.getBeta()[0] + solver.getBeta()[1], 2e-15);
      assertArrayEquals(initialK, k);
      assertArrayEquals(initialZ, z);
      double liquidSum = 0.0;
      double vaporSum = 0.0;
      for (int j = 0; j < x.length; j++) {
        double xi = z[j] / ((1 - ion) * (1 + beta * (k[j] - 1)));
        double yi = k[j] * xi;
        assertEquals(x[j], xi, 1e-9);
        assertEquals(y[j], yi, 1e-9);
        assertEquals(z[j], (1 - ion) * ((1 - beta) * xi + beta * yi), 1e-12);
        liquidSum += xi;
        vaporSum += yi;
      }
      assertEquals(1.0, liquidSum, 1e-9);
      assertEquals(1.0, vaporSum, 1e-9);
    }
  }

  /**
   * Construct exactly representable inputs with an analytical root m/n.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void nearlyIdenticalEquilibriumRatios() throws Exception {
    RachfordRice solver = new RachfordRice();
    double u = Math.ulp(1.0);
    for (int n = 3; n <= 127; n += 2) {
      for (int m = 1; m < n; m++) {
        double[] k = {1.0 + n * u, 1.0 - n * u};
        double[] z = {0.5 + m * u / 2, 0.5 - m * u / 2};
        assertEquals((double) m / n, solver.calcBetaNielsen2023(k, z), 2e-12);
        assertEquals((double) m / n, solver.calcBetaNielsen2023(new double[] {k[1], k[0]}, new double[] {z[1], z[0]}),
            2e-12);
      }
    }
  }

  /**
   * The component with a unit equilibrium ratio contributes exactly zero to the residual.
   *
   * @throws Exception if the phase split fails
   */
  @Test
  void unityRatioDoesNotChangeBinaryRoot() throws Exception {
    double d = Math.scalb(1.0, -35);
    double[] k = {1.0 + d, 1.0 - d, 1.0};
    double[] z = {0.25 + d / 16.0, 0.25 - d / 16.0, 0.5};
    assertEquals(0.25, new RachfordRice().calcBetaNielsen2023(k, z), 2e-12);
  }

  /** Recover a known TP state by enthalpy at two pressures, then return to the original pressure. */
  @Test
  void binaryTpPhConservesFeedAndEnthalpy() {
    SystemInterface fluid = new SystemSrkEos(260.0, 20.0);
    fluid.addComponent("methane", 0.6);
    fluid.addComponent("n-butane", 0.4);
    fluid.setMixingRule("classic");
    double mass = 0.6 * fluid.getPhase(0).getComponent(0).getMolarMass()
        + 0.4 * fluid.getPhase(0).getComponent(1).getMolarMass();
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    for (double pressure : new double[] {20, 25, 20}) {
      fluid.setPressure(pressure);
      fluid.setTemperature(260.0);
      ops.TPflash();
      fluid.init(2);
      double enthalpy = fluid.getEnthalpy();
      double beta = fluid.getBeta();
      fluid.setTemperature(275.0);
      ops.PHflash(enthalpy);
      fluid.init(2);
      assertEquals(enthalpy, fluid.getEnthalpy(), Math.max(1e-5, 1e-7 * Math.abs(enthalpy)));
      assertEquals(260.0, fluid.getTemperature(), 1e-4);
      assertEquals(beta, fluid.getBeta(), 1e-6);
      assertEquals(2, fluid.getNumberOfPhases());
      assertTrue(fluid.hasPhaseType(PhaseType.GAS));
      assertTrue(fluid.hasPhaseType(PhaseType.OIL));
      assertEquals(mass, fluid.getPhase(0).getMass() + fluid.getPhase(1).getMass(), 1e-10 * mass);
      for (int i = 0; i < 2; i++) {
        ComponentInterface a = fluid.getPhase(0).getComponent(i);
        ComponentInterface b = fluid.getPhase(1).getComponent(i);
        assertEquals(i == 0 ? 0.6 : 0.4, a.getNumberOfMolesInPhase() + b.getNumberOfMolesInPhase(), 1e-10);
        assertEquals(0.0, Math.log((a.getx() * a.getFugacityCoefficient()) / (b.getx() * b.getFugacityCoefficient())),
            1e-7);
      }
    }
  }
}
