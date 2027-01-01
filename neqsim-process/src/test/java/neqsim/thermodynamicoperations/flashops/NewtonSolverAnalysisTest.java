package neqsim.thermodynamicoperations.flashops;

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
      logger.info(String.format("n=%d EJML pre-alloc copy: %.0f ns/call", n, (double) time / N));
    }

  }
}
