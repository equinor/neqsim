package neqsim.process.equipment.network;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.data.DMatrixRMaj;
import org.ejml.data.DMatrixSparseCSC;
import org.ejml.dense.row.factory.LinearSolverFactory_DDRM;
import org.ejml.interfaces.linsol.LinearSolverDense;
import org.ejml.interfaces.linsol.LinearSolverSparse;
import org.ejml.sparse.csc.factory.LinearSolverFactory_DSCC;
import org.ojalgo.matrix.decomposition.LU;
import org.ojalgo.matrix.store.RawStore;

/**
 * Sparse and dense linear system solvers for pipeline network equations.
 *
 * <p>
 * The hydraulic Newton loop owns a workspace for one solve. Independent callers can use the one-shot methods below.
 * Small systems use Gaussian elimination, medium systems use dense LU and large sparse systems use CSC LU.
 *
 * @author Even Solbraa
 * @version 1.0
 * @see LoopedPipeNetwork
 */
public class NetworkLinearSolver {

  private static final Logger logger = LogManager.getLogger(NetworkLinearSolver.class);

  /**
   * Threshold for switching from Gaussian to EJML solvers. Networks with more free nodes than this threshold use EJML
   * (dense LU for n &le; 100, sparse CSC LU for n &gt; 100). Below this threshold, Gaussian elimination is used for
   * backward compatibility with existing solver convergence behavior.
   */
  private static final int EJML_THRESHOLD = 30;

  /**
   * Threshold for switching from dense to sparse EJML solver within the EJML path.
   */
  private static final int SPARSE_THRESHOLD = 100;

  /**
   * Scratch storage for consecutive Newton corrections with a fixed number of free nodes. No factors or sparsity
   * patterns are assumed to survive a change of coefficients. Instances belong to one hydraulic solve only.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  static final class Workspace {
    // Measured range for the direct double[][] path. With ojAlgo 57.7.0 the LU factory
    // switches from RawLU to DenseLU above 60. See devtools/benchmarks/network_raw_lu.md.
    private static final int RAW_LU_MIN = 48;
    private static final int RAW_LU_MAX = 60;
    private final int size;
    private LU<Double> rawSolver;
    private DMatrixRMaj rhs;
    private DMatrixRMaj solution;
    private DMatrixRMaj dense;
    private DMatrixSparseCSC sparse;
    private LinearSolverDense<DMatrixRMaj> denseSolver;
    private LinearSolverSparse<DMatrixSparseCSC, DMatrixRMaj> sparseSolver;

    /**
     * Create a workspace. Defer allocation until the first correction.
     *
     * @param size number of unknown pressures
     */
    Workspace(int size) {
      this.size = size;
    }

    /**
     * Solve the current system without modifying either input. Retry the original dispatch on factorization failure.
     *
     * @param matrix current Schur complement
     * @param vector current right-hand side
     * @return independent pressure correction
     */
    double[] solve(double[][] matrix, double[] vector) {
      if (size <= EJML_THRESHOLD) {
        return NetworkLinearSolver.solve(matrix, vector, size);
      }
      try {
        if (size >= RAW_LU_MIN && size <= RAW_LU_MAX) {
          return solveRaw(matrix, vector);
        }
        if (rhs == null) {
          rhs = new DMatrixRMaj(size, 1);
          solution = new DMatrixRMaj(size, 1);
        }
        System.arraycopy(vector, 0, rhs.data, 0, size);
        if (size > SPARSE_THRESHOLD) {
          if (!packSparse(matrix)) {
            return NetworkLinearSolver.solve(matrix, vector, size);
          }
          if (sparseSolver == null) {
            sparseSolver = LinearSolverFactory_DSCC.lu(org.ejml.sparse.FillReducing.NONE);
          }
          if (sparseSolver.setA(sparse)) {
            sparseSolver.solve(rhs, solution);
            return solution.data.clone();
          }
          sparseSolver = null;
        } else {
          if (denseSolver == null) {
            dense = new DMatrixRMaj(size, size);
            denseSolver = LinearSolverFactory_DDRM.lu(size);
          }
          for (int row = 0; row < size; row++) {
            System.arraycopy(matrix[row], 0, dense.data, row * size, size);
          }
          if (denseSolver.setA(dense)) {
            denseSolver.solve(rhs, solution);
            return solution.data.clone();
          }
          denseSolver = null;
        }
      } catch (RuntimeException failure) {
        logger.debug("Discarding network LU workspace after failed correction", failure);
        denseSolver = null;
        sparseSolver = null;
        sparse = null;
        rawSolver = null;
      }
      return NetworkLinearSolver.solve(matrix, vector, size);
    }

    /**
     * Let the LU decomposition copy the current coefficients directly from the caller's rows. The in-place forward
     * transform works on a private copy so that retries and previously returned corrections remain independent.
     *
     * @param matrix current Schur complement
     * @param vector current right-hand side
     * @return pressure correction, using the original dispatch if the solve is rejected
     */
    private double[] solveRaw(double[][] matrix, double[] vector) {
      if (rawSolver == null) {
        rawSolver = LU.R064.make(size, size);
      }
      if (rawSolver.decompose(RawStore.wrap(matrix)) && rawSolver.countSignificant(0.0) == size) {
        double[] correction = vector.clone();
        rawSolver.ftran(correction);
        for (double value : correction) {
          if (!Double.isFinite(value)) {
            rawSolver = null;
            return NetworkLinearSolver.solve(matrix, vector, size);
          }
        }
        return correction;
      }
      rawSolver = null;
      return NetworkLinearSolver.solve(matrix, vector, size);
    }

    /**
     * Write sorted CSC columns directly. Reserve five entries per row for low-degree networks. Denser systems delegate
     * to the original dispatch, including its density check, without growing scratch storage.
     *
     * @param matrix current Schur complement
     * @return true if the matrix was packed for sparse LU
     */
    private boolean packSparse(double[][] matrix) {
      if (sparse == null) {
        sparse = new DMatrixSparseCSC(size, size, 5 * size);
      }
      int count = 0;
      for (int column = 0; column < size; column++) {
        sparse.col_idx[column] = count;
        for (int row = 0; row < size; row++) {
          double value = matrix[row][column];
          if (Math.abs(value) > 1e-30) {
            if (count == sparse.nz_values.length) {
              return false;
            }
            sparse.nz_rows[count] = row;
            sparse.nz_values[count++] = value;
          }
        }
      }
      sparse.col_idx[size] = count;
      sparse.nz_length = count;
      sparse.indicesSorted = true;
      return true;
    }
  }

  /**
   * Solve the linear system Ax = b using the most appropriate method.
   *
   * <p>
   * For small systems (n &le; {@value #EJML_THRESHOLD}), uses Gaussian elimination with partial pivoting for backward
   * compatibility. For medium systems, uses EJML dense LU. For large systems (n &gt; {@value #SPARSE_THRESHOLD}), uses
   * EJML sparse CSC LU. Falls back to Gaussian elimination if EJML solvers fail.
   * </p>
   *
   * @param matA coefficient matrix (n x n)
   * @param vecB right-hand side vector (n)
   * @param n system size
   * @return solution vector x
   */
  public static double[] solve(double[][] matA, double[] vecB, int n) {
    if (n <= 0) {
      return new double[0];
    }
    if (n == 1) {
      double[] x = new double[1];
      x[0] = (Math.abs(matA[0][0]) > 1e-20) ? vecB[0] / matA[0][0] : 0.0;
      return x;
    }

    // Small systems: use Gaussian for numerical backward compatibility
    if (n <= EJML_THRESHOLD) {
      return solveGaussian(matA, vecB, n);
    }

    try {
      if (n > SPARSE_THRESHOLD) {
        return solveSparse(matA, vecB, n);
      } else {
        return solveDense(matA, vecB, n);
      }
    } catch (Exception e) {
      logger.warn("EJML solver failed (n=" + n + "), falling back to Gaussian: " + e.getMessage());
      return solveGaussian(matA, vecB, n);
    }
  }

  /**
   * Solve using EJML dense LU decomposition with partial pivoting.
   *
   * <p>
   * Uses EJML LinearSolverFactory_DDRM.lu() which provides O(n³/3) factorization with BLAS-optimized operations. For
   * n=50, approximately 5x faster than hand-coded Gaussian elimination.
   * </p>
   *
   * @param matA coefficient matrix (n x n)
   * @param vecB right-hand side vector (n)
   * @param n system size
   * @return solution vector x
   */
  public static double[] solveDense(double[][] matA, double[] vecB, int n) {
    DMatrixRMaj denseA = new DMatrixRMaj(n, n);
    DMatrixRMaj denseB = new DMatrixRMaj(n, 1);
    DMatrixRMaj denseX = new DMatrixRMaj(n, 1);

    // Copy data to EJML matrices
    for (int i = 0; i < n; i++) {
      for (int j = 0; j < n; j++) {
        denseA.set(i, j, matA[i][j]);
      }
      denseB.set(i, 0, vecB[i]);
    }

    LinearSolverDense<DMatrixRMaj> solver = LinearSolverFactory_DDRM.lu(n);
    if (!solver.setA(denseA)) {
      logger.warn("Dense LU setA failed (singular?), falling back to Gaussian");
      return solveGaussian(matA, vecB, n);
    }
    solver.solve(denseB, denseX);

    double[] result = new double[n];
    for (int i = 0; i < n; i++) {
      result[i] = denseX.get(i, 0);
    }
    return result;
  }

  /**
   * Solve using EJML sparse CSC LU decomposition.
   *
   * <p>
   * Converts the dense Schur complement to compressed sparse column (CSC) format, discarding structural zeros. Uses
   * EJML sparse LU with natural ordering; EJML 0.41/0.45 do not expose a deterministic AMD/COLAMD fill-reducing option
   * through this factory. For a 100x100 matrix with 6% density, sparse storage can be significantly faster than dense
   * Gaussian.
   * </p>
   *
   * @param matA coefficient matrix (n x n) — may have many zeros
   * @param vecB right-hand side vector (n)
   * @param n system size
   * @return solution vector x
   */
  public static double[] solveSparse(double[][] matA, double[] vecB, int n) {
    // Count non-zeros
    int nnz = 0;
    for (int i = 0; i < n; i++) {
      for (int j = 0; j < n; j++) {
        if (Math.abs(matA[i][j]) > 1e-30) {
          nnz++;
        }
      }
    }

    double density = (double) nnz / (n * n);
    if (density > 0.5) {
      // Matrix is too dense for sparse solver benefit; use dense
      logger.debug("Sparse matrix density " + String.format("%.1f%%", density * 100) + " too high, using dense solver");
      return solveDense(matA, vecB, n);
    }

    // Build sparse CSC matrix
    DMatrixSparseCSC sparseA = new DMatrixSparseCSC(n, n, nnz);
    for (int j = 0; j < n; j++) {
      for (int i = 0; i < n; i++) {
        if (Math.abs(matA[i][j]) > 1e-30) {
          sparseA.set(i, j, matA[i][j]);
        }
      }
    }

    DMatrixRMaj denseB = new DMatrixRMaj(n, 1);
    DMatrixRMaj denseX = new DMatrixRMaj(n, 1);
    for (int i = 0; i < n; i++) {
      denseB.set(i, 0, vecB[i]);
    }

    LinearSolverSparse<DMatrixSparseCSC, DMatrixRMaj> solver = LinearSolverFactory_DSCC
        .lu(org.ejml.sparse.FillReducing.NONE);
    if (!solver.setA(sparseA)) {
      logger.warn("Sparse LU setA failed (singular?), falling back to dense");
      return solveDense(matA, vecB, n);
    }
    solver.solve(denseB, denseX);

    double[] result = new double[n];
    for (int i = 0; i < n; i++) {
      result[i] = denseX.get(i, 0);
    }

    logger.debug(String.format("Sparse solve: n=%d, nnz=%d, density=%.1f%%", n, nnz, density * 100));

    return result;
  }

  /**
   * Fallback: Gaussian elimination with partial pivoting.
   *
   * <p>
   * This is the original O(n³) solver, kept as a robust fallback when EJML solvers encounter issues (singular matrices,
   * numerical edge cases). Makes a defensive copy of the input arrays.
   * </p>
   *
   * @param matAOrig coefficient matrix (n x n) — not modified
   * @param vecBOrig right-hand side vector (n) — not modified
   * @param n system size
   * @return solution vector x
   */
  public static double[] solveGaussian(double[][] matAOrig, double[] vecBOrig, int n) {
    // Defensive copy — do not modify caller's arrays
    double[][] matA = new double[n][n];
    double[] vecB = new double[n];
    for (int i = 0; i < n; i++) {
      System.arraycopy(matAOrig[i], 0, matA[i], 0, n);
      vecB[i] = vecBOrig[i];
    }

    double[] x = new double[n];

    // Forward elimination with partial pivoting
    for (int k = 0; k < n; k++) {
      int maxRow = k;
      for (int i = k + 1; i < n; i++) {
        if (Math.abs(matA[i][k]) > Math.abs(matA[maxRow][k])) {
          maxRow = i;
        }
      }
      double[] tempRow = matA[k];
      matA[k] = matA[maxRow];
      matA[maxRow] = tempRow;
      double tempB = vecB[k];
      vecB[k] = vecB[maxRow];
      vecB[maxRow] = tempB;

      if (Math.abs(matA[k][k]) < 1e-20) {
        continue;
      }

      for (int i = k + 1; i < n; i++) {
        double factor = matA[i][k] / matA[k][k];
        for (int j = k + 1; j < n; j++) {
          matA[i][j] -= factor * matA[k][j];
        }
        vecB[i] -= factor * vecB[k];
      }
    }

    // Back substitution
    for (int i = n - 1; i >= 0; i--) {
      x[i] = vecB[i];
      for (int j = i + 1; j < n; j++) {
        x[i] -= matA[i][j] * x[j];
      }
      if (Math.abs(matA[i][i]) > 1e-20) {
        x[i] /= matA[i][i];
      }
    }
    return x;
  }

  /**
   * Estimate the sparsity pattern of the network Schur complement.
   *
   * <p>
   * For diagnostics: Returns the estimated density and recommended solver type.
   * </p>
   *
   * @param nodeCount number of free nodes
   * @param pipeCount number of pipe elements
   * @return array [density, nonzeros, recommended_threshold] where recommended_threshold is 0 for dense and 1 for
   * sparse
   */
  public static double[] estimateSparsity(int nodeCount, int pipeCount) {
    // In a pipe network, each pipe connects exactly 2 nodes.
    // The Schur complement has non-zeros at (i,i) for each node
    // and (i,j), (j,i) for each pipe connecting nodes i and j.
    // Plus diagonal terms.
    int estimatedNnz = nodeCount + 2 * pipeCount;
    int totalEntries = nodeCount * nodeCount;
    double density = (totalEntries > 0) ? (double) estimatedNnz / totalEntries : 1.0;
    double usesSparse = (nodeCount > SPARSE_THRESHOLD && density < 0.5) ? 1.0 : 0.0;
    return new double[] {density, estimatedNnz, usesSparse};
  }
}
