package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks initialization cost and equilibrium consistency for natural gas TP flashes.
 *
 * @author benchmarking
 * @version 1.0
 */
class TPFlashBenchmarkTest {
  private static final Logger logger = LogManager.getLogger(TPFlashBenchmarkTest.class);

  /**
   * Creates a 10-component natural gas system for benchmarking.
   *
   * @param T temperature in Kelvin
   * @param P pressure in bara
   * @return configured system
   */
  private SystemInterface createMediumGas(double T, double P) {
    SystemInterface sys = new SystemSrkEos(T, P);
    sys.addComponent("nitrogen", 1.0);
    sys.addComponent("CO2", 2.0);
    sys.addComponent("methane", 80.0);
    sys.addComponent("ethane", 6.0);
    sys.addComponent("propane", 3.0);
    sys.addComponent("i-butane", 1.5);
    sys.addComponent("n-butane", 2.0);
    sys.addComponent("i-pentane", 1.0);
    sys.addComponent("n-pentane", 0.8);
    sys.addComponent("n-hexane", 0.5);
    sys.setMixingRule("classic");
    return sys;
  }

  /**
   * Benchmark: Measure cost of init(0), init(1), init(2), init(3) individually.
   */
  @Test
  @Tag("benchmark")
  void benchmarkInitLevels() {
    SystemInterface sys = createMediumGas(273.15 + 25.0, 50.0);
    sys.init(0);
    sys.init(1); // warm up

    int N = 5000;

    // Benchmark init(0)
    long start = System.nanoTime();
    for (int i = 0; i < N; i++) {
      sys.init(0);
    }
    long init0Time = System.nanoTime() - start;

    // Benchmark init(1) - fugacity coefficients
    start = System.nanoTime();
    for (int i = 0; i < N; i++) {
      sys.init(1);
    }
    long init1Time = System.nanoTime() - start;

    // Benchmark init(2) - adds T and P derivatives
    start = System.nanoTime();
    for (int i = 0; i < N; i++) {
      sys.init(2);
    }
    long init2Time = System.nanoTime() - start;

    // Benchmark init(3) - adds composition derivatives
    start = System.nanoTime();
    for (int i = 0; i < N; i++) {
      sys.init(3);
    }
    long init3Time = System.nanoTime() - start;

    logger.info("=== Init Level Benchmark (10-comp SRK, " + N + " iterations) ===");
    logger.info("init(0): " + (init0Time / 1_000_000) + " ms total, " + String.format("%.1f", init0Time / 1000.0 / N)
        + " us/call");
    logger.info("init(1): " + (init1Time / 1_000_000) + " ms total, " + String.format("%.1f", init1Time / 1000.0 / N)
        + " us/call");
    logger.info("init(2): " + (init2Time / 1_000_000) + " ms total, " + String.format("%.1f", init2Time / 1000.0 / N)
        + " us/call");
    logger.info("init(3): " + (init3Time / 1_000_000) + " ms total, " + String.format("%.1f", init3Time / 1000.0 / N)
        + " us/call");
    System.out.println("Ratio init(1)/init(0): " + String.format("%.1f", (double) init1Time / init0Time));
    System.out.println("Ratio init(2)/init(1): " + String.format("%.1f", (double) init2Time / init1Time));
    System.out.println("Ratio init(3)/init(1): " + String.format("%.1f", (double) init3Time / init1Time));

    // init(1) should be more expensive than init(0) since it computes fugacity coefficients
    assertTrue(init1Time > init0Time, "init(1) should be more expensive than init(0)");
  }

  /**
   * * Counts init calls during a TPflash by comparing system state. This test verifies correctness is maintained.
   */
  @Test
  @Tag("slow")
  void verifyTPflashResultsConsistency() {
    SystemInterface sys = createMediumGas(273.15 + 25.0, 50.0);
    ThermodynamicOperations ops = new ThermodynamicOperations(sys);
    ops.TPflash();

    // Verify mass balance
    double totalZ = 0.0;
    for (int i = 0; i < sys.getPhase(0).getNumberOfComponents(); i++) {
      totalZ += sys.getPhase(0).getComponent(i).getz();
    }
    assertEquals(1.0, totalZ, 1e-8, "Feed mole fractions should sum to 1.0");

    // Verify component material balance
    for (int i = 0; i < sys.getPhase(0).getNumberOfComponents(); i++) {
      double zi = sys.getPhase(0).getComponent(i).getz();
      double reconstructed = 0.0;
      for (int p = 0; p < sys.getNumberOfPhases(); p++) {
        reconstructed += sys.getBeta(p) * sys.getPhase(p).getComponent(i).getx();
      }
      assertEquals(zi, reconstructed, 1e-6, "Material balance for " + sys.getPhase(0).getComponent(i).getName());
    }

    // Verify fugacity equality between phases
    if (sys.getNumberOfPhases() == 2) {
      for (int i = 0; i < sys.getPhase(0).getNumberOfComponents(); i++) {
        double fug0 = sys.getPhase(0).getComponent(i).getFugacityCoefficient() * sys.getPhase(0).getComponent(i).getx();
        double fug1 = sys.getPhase(1).getComponent(i).getFugacityCoefficient() * sys.getPhase(1).getComponent(i).getx();
        if (fug0 > 1e-15 && fug1 > 1e-15) {
          double relErr = Math.abs(fug0 - fug1) / Math.max(fug0, fug1);
          assertTrue(relErr < 1e-6,
              "Fugacity equality for " + sys.getPhase(0).getComponent(i).getName() + " relErr=" + relErr);
        }
      }
    }
  }
}
