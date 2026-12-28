package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Random;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.data.DMatrixRMaj;
import org.ejml.dense.row.factory.LinearSolverFactory_DDRM;
import org.ejml.interfaces.linsol.LinearSolverDense;
import org.ejml.simple.SimpleMatrix;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Analysis tests for Newton solver improvements.
 *
 * <p>
 * Benchmarks SimpleMatrix vs EJML linear solve, init level costs, and measures the overhead of T/P derivatives vs
 * composition-only derivatives.
 * </p>
 *
 * @author benchmarking
 * @version 1.0
 */
@Tag("benchmark")
class NewtonSolverAnalysisTest {
  private static final Logger logger = LogManager.getLogger(NewtonSolverAnalysisTest.class);

  /**
   * Benchmark SimpleMatrix vs EJML dense linear solve (Ax = b) for typical flash sizes.
   *
   * <p>
   * Both APIs use EJML dense storage; the lower-level API allows reuse of solver and result buffers.
   * </p>
   */
  @Test
  void benchmarkSimpleMatrixvsEJML() {
    int[] sizes = {3, 5, 10, 15, 20, 30};
    int warmup = 2000;
    int N = 20000;
    Random rng = new Random(42);

    logger.info("=== SimpleMatrix vs EJML Dense Linear Solve Benchmark ===");
    logger.info(String.format("%-6s %-12s %-12s %-10s", "Size", "SimpleMatrix(ns)", "EJML(ns)", "Speedup"));

    for (int n : sizes) {
      // Create random SPD matrix (typical Jacobian is SPD)
      double[][] aData = new double[n][n];
      double[] bData = new double[n];
      for (int i = 0; i < n; i++) {
        bData[i] = rng.nextDouble();
        for (int j = 0; j < n; j++) {
          aData[i][j] = rng.nextDouble();
        }
        aData[i][i] += n; // Make diagonally dominant
      }

      // SimpleMatrix warmup
      SimpleMatrix simpleMat = new SimpleMatrix(aData);
      SimpleMatrix simpleb = new SimpleMatrix(n, 1);
      for (int i = 0; i < n; i++) {
        simpleb.set(i, 0, bData[i]);
      }
      for (int w = 0; w < warmup; w++) {
        simpleMat.solve(simpleb);
      }

      // EJML warmup
      DMatrixRMaj ejmlMat = new DMatrixRMaj(aData);
      DMatrixRMaj ejmlb = new DMatrixRMaj(n, 1);
      for (int i = 0; i < n; i++) {
        ejmlb.set(i, 0, bData[i]);
      }
      DMatrixRMaj ejmlx = new DMatrixRMaj(n, 1);
      LinearSolverDense<DMatrixRMaj> solver = LinearSolverFactory_DDRM.lu(n);
      for (int w = 0; w < warmup; w++) {
        solver.setA(ejmlMat.copy());
        solver.solve(ejmlb, ejmlx);
      }

      // SimpleMatrix benchmark
      long start = System.nanoTime();
      for (int iter = 0; iter < N; iter++) {
        simpleMat.solve(simpleb);
      }
      long simpleTime = System.nanoTime() - start;

      // EJML benchmark
      start = System.nanoTime();
      for (int iter = 0; iter < N; iter++) {
        solver.setA(ejmlMat.copy());
        solver.solve(ejmlb, ejmlx);
      }
      long ejmlTime = System.nanoTime() - start;

      double simplePerCall = (double) simpleTime / N;
      double ejmlPerCall = (double) ejmlTime / N;
      double speedup = simplePerCall / ejmlPerCall;

      logger.info(String.format("%-6d %-12.0f %-12.0f %-10.2fx", n, simplePerCall, ejmlPerCall, speedup));

      // Just verify both return reasonable values
      assertTrue(simplePerCall > 0);
      assertTrue(ejmlPerCall > 0);
    }

    // Also benchmark EJML with in-place solve (no copy)
    logger.info("=== EJML In-Place vs Copy Solve ===");
    for (int n : new int[] {10, 20}) {
      double[][] aData = new double[n][n];
      double[] bData = new double[n];
      for (int i = 0; i < n; i++) {
        bData[i] = rng.nextDouble();
        for (int j = 0; j < n; j++) {
          aData[i][j] = rng.nextDouble();
        }
        aData[i][i] += n;
      }

      DMatrixRMaj ejmlMat = new DMatrixRMaj(aData);
      DMatrixRMaj ejmlb = new DMatrixRMaj(n, 1);
      for (int i = 0; i < n; i++) {
        ejmlb.set(i, 0, bData[i]);
      }
      DMatrixRMaj ejmlx = new DMatrixRMaj(n, 1);
      DMatrixRMaj ejmlMatCopy = new DMatrixRMaj(n, n);
      LinearSolverDense<DMatrixRMaj> solver2 = LinearSolverFactory_DDRM.lu(n);

      // Warmup
      for (int w = 0; w < warmup; w++) {
        ejmlMatCopy.setTo(ejmlMat);
        solver2.setA(ejmlMatCopy);
        solver2.solve(ejmlb, ejmlx);
      }

      // With pre-allocated copy
      long start = System.nanoTime();
      for (int iter = 0; iter < N; iter++) {
        ejmlMatCopy.setTo(ejmlMat);
        solver2.setA(ejmlMatCopy);
        solver2.solve(ejmlb, ejmlx);
      }
      long time = System.nanoTime() - start;
      System.out.println(String.format("n=%d EJML pre-alloc copy: %.0f ns/call", n, (double) time / N));
    }

  }

  /**
   * Compares the direct EJML step with raw Simple on the existing two-phase medium-gas fixture.
   */
  @SuppressWarnings("deprecation")
  @Test
  void deprecatedTpFlashNewtonStepMatchesSimpleOnMediumGas() {
    SystemInterface system = createMediumGas();
    new ThermodynamicOperations(system).TPflash();
    SysNewtonRhapsonTPflashNew flash = new SysNewtonRhapsonTPflashNew(system, system.getNumberOfPhases(),
        system.getPhase(0).getNumberOfComponents());
    flash.init();
    flash.setfvec();
    flash.setJac();

    SimpleMatrix expected = copyToSimple(flash.Jac).solve(copyToSimple(flash.fvec));
    DMatrixRMaj actual = flash.solveJacobianStep();

    for (int row = 0; row < actual.getNumRows(); row++) {
      double expectedValue = expected.get(row, 0);
      assertTrue(Double.isFinite(expectedValue), "Reference step must be finite at row " + row);
      assertEquals(expectedValue, actual.get(row, 0), Math.max(1.0e-10, Math.abs(expectedValue) * 1.0e-8));
    }
  }

  /**
   * Copies an EJML matrix to Simple for a numerical reference check.
   *
   * @param matrix EJML matrix
   * @return copied Simple matrix
   */
  private static SimpleMatrix copyToSimple(DMatrixRMaj matrix) {
    double[][] values = new double[matrix.getNumRows()][matrix.getNumCols()];
    for (int row = 0; row < matrix.getNumRows(); row++) {
      for (int column = 0; column < matrix.getNumCols(); column++) {
        values[row][column] = matrix.get(row, column);
      }
    }
    return new SimpleMatrix(values);
  }

  /**
   * Creates a 10-component natural gas at two-phase conditions.
   *
   * @return configured system
   */
  private SystemInterface createMediumGas() {
    SystemInterface sys = new SystemSrkEos(273.15 + 25.0, 50.0);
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
}
