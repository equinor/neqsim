package neqsim.thermo.phase;

/**
 * Small dense linear algebra kernels shared by accelerated CPA phase solvers.
 *
 * <p>
 * Operates directly on primitive arrays to avoid wrapper allocations inside molar-volume iterations, and rejects
 * singular or non-finite intermediate states.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class CpaSmallLinearAlgebra {
  /** Minimum accepted pivot magnitude before declaring a system singular. */
  private static final double SINGULAR_PIVOT_TOL = 1.0e-30;

  /** Relative Tikhonov diagonal regularization for Anderson normal equations. */
  private static final double ANDERSON_REL_REGULARIZATION = 1.0e-12;

  /**
   * Utility class; do not instantiate.
   */
  private CpaSmallLinearAlgebra() {
  }

  /**
   * Solve a dense linear system {@code A * x = b} in-place using Gaussian elimination with partial pivoting.
   *
   * <p>
   * Both {@code a} and {@code b} are overwritten; on return {@code b} holds the solution vector {@code x}.
   * </p>
   *
   * @param a coefficient matrix of size at least {@code n x n} (modified in-place)
   * @param b right-hand side vector of length at least {@code n} (overwritten with solution)
   * @param n system dimension
   * @return {@code true} if solved with finite values, {@code false} if singular or non-finite
   */
  static boolean solveLinearSystem(double[][] a, double[] b, int n) {
    for (int col = 0; col < n; col++) {
      int maxRow = col;
      double maxVal = Math.abs(a[col][col]);
      for (int row = col + 1; row < n; row++) {
        double val = Math.abs(a[row][col]);
        if (val > maxVal) {
          maxVal = val;
          maxRow = row;
        }
      }
      if (!Double.isFinite(maxVal) || maxVal < SINGULAR_PIVOT_TOL) {
        return false;
      }
      if (maxRow != col) {
        double[] tempRow = a[col];
        a[col] = a[maxRow];
        a[maxRow] = tempRow;
        double tempB = b[col];
        b[col] = b[maxRow];
        b[maxRow] = tempB;
      }
      double pivot = a[col][col];
      for (int row = col + 1; row < n; row++) {
        double factor = a[row][col] / pivot;
        for (int k = col + 1; k < n; k++) {
          a[row][k] -= factor * a[col][k];
        }
        b[row] -= factor * b[col];
      }
    }
    for (int row = n - 1; row >= 0; row--) {
      double sum = b[row];
      for (int k = row + 1; k < n; k++) {
        sum -= a[row][k] * b[k];
      }
      double value = sum / a[row][row];
      if (!Double.isFinite(value)) {
        return false;
      }
      b[row] = value;
    }
    return true;
  }

  /**
   * Invert a dense square matrix {@code a} into {@code ainv} using Gauss-Jordan elimination with partial pivoting.
   *
   * @param a input matrix of size at least {@code n x n} (left unmodified)
   * @param ainv output inverse matrix of size at least {@code n x n}
   * @param work scratch matrix of size at least {@code n x n} (modified in-place)
   * @param n matrix dimension
   * @return {@code true} if inversion succeeded with finite entries, {@code false} if singular or non-finite
   */
  static boolean invertMatrix(double[][] a, double[][] ainv, double[][] work, int n) {
    for (int i = 0; i < n; i++) {
      System.arraycopy(a[i], 0, work[i], 0, n);
      for (int j = 0; j < n; j++) {
        ainv[i][j] = (i == j) ? 1.0 : 0.0;
      }
    }

    for (int col = 0; col < n; col++) {
      int maxRow = col;
      double maxVal = Math.abs(work[col][col]);
      for (int row = col + 1; row < n; row++) {
        double val = Math.abs(work[row][col]);
        if (val > maxVal) {
          maxVal = val;
          maxRow = row;
        }
      }
      if (!Double.isFinite(maxVal) || maxVal < SINGULAR_PIVOT_TOL) {
        return false;
      }
      if (maxRow != col) {
        double[] tempRow = work[col];
        work[col] = work[maxRow];
        work[maxRow] = tempRow;
        tempRow = ainv[col];
        ainv[col] = ainv[maxRow];
        ainv[maxRow] = tempRow;
      }
      double pivot = work[col][col];
      for (int k = 0; k < n; k++) {
        work[col][k] /= pivot;
        ainv[col][k] /= pivot;
      }
      for (int row = 0; row < n; row++) {
        if (row == col) {
          continue;
        }
        double factor = work[row][col];
        for (int k = 0; k < n; k++) {
          work[row][k] -= factor * work[col][k];
          ainv[row][k] -= factor * ainv[col][k];
        }
      }
    }
    return true;
  }

  /**
   * Apply Broyden's "good" rank-1 update to an inverse Jacobian approximation in-place.
   *
   * <p>
   * Updates {@code H = H + (dx - H * df) * (dx^T * H) / (dx^T * H * df)} at {@code O(n^2)} cost. Skips the update when
   * the denominator is negligible or non-finite.
   * </p>
   *
   * @param invJ inverse Jacobian matrix {@code H} (updated in-place)
   * @param dxVec step vector {@code x_{k+1} - x_k}
   * @param dfVec residual change vector {@code R(x_{k+1}) - R(x_k)}
   * @param hdf scratch vector of length at least {@code n}
   * @param dxH scratch vector of length at least {@code n}
   * @param n system dimension
   */
  static void broydenUpdate(double[][] invJ, double[] dxVec, double[] dfVec, double[] hdf, double[] dxH, int n) {
    for (int i = 0; i < n; i++) {
      double s = 0.0;
      double[] row = invJ[i];
      for (int j = 0; j < n; j++) {
        s += row[j] * dfVec[j];
      }
      hdf[i] = s;
    }

    for (int j = 0; j < n; j++) {
      double s = 0.0;
      for (int i = 0; i < n; i++) {
        s += dxVec[i] * invJ[i][j];
      }
      dxH[j] = s;
    }

    double denom = 0.0;
    for (int j = 0; j < n; j++) {
      denom += dxH[j] * dfVec[j];
    }
    if (!Double.isFinite(denom) || Math.abs(denom) < SINGULAR_PIVOT_TOL) {
      return;
    }

    double invDenom = 1.0 / denom;
    for (int i = 0; i < n; i++) {
      double numI = (dxVec[i] - hdf[i]) * invDenom;
      double[] row = invJ[i];
      for (int j = 0; j < n; j++) {
        row[j] += numI * dxH[j];
      }
    }
  }

  /**
   * Solve the Tikhonov-regularized Anderson mixing least-squares problem {@code min ||g - G * gamma||^2}.
   *
   * <p>
   * Forms the {@code histLen x histLen} normal equations {@code (G^T G + lambda I) gamma = G^T g} and solves them with
   * {@link #solveLinearSystem(double[][], double[], int)}. If the normal equations are degenerate, {@code gamma} is
   * zeroed so the caller falls back to an unmixed fixed-point step.
   * </p>
   *
   * @param gMatrix history of residual differences (rows {@code 0..histLen-1}, each of length {@code dim})
   * @param gVec current residual vector of length {@code dim}
   * @param dim vector dimension
   * @param histLen number of active history vectors
   * @param gtg scratch normal matrix of size at least {@code histLen x histLen}
   * @param gamma output mixing coefficients of length at least {@code histLen}
   * @return {@code true} if solved cleanly, {@code false} if degenerate (with {@code gamma} zeroed)
   */
  static boolean solveAndersonLeastSquares(double[][] gMatrix, double[] gVec, int dim, int histLen, double[][] gtg,
      double[] gamma) {
    double maxDiag = 0.0;
    for (int i = 0; i < histLen; i++) {
      double[] gi = gMatrix[i];
      for (int j = i; j < histLen; j++) {
        double[] gj = gMatrix[j];
        double dot = 0.0;
        for (int k = 0; k < dim; k++) {
          dot += gi[k] * gj[k];
        }
        gtg[i][j] = dot;
        gtg[j][i] = dot;
      }
      if (gtg[i][i] > maxDiag) {
        maxDiag = gtg[i][i];
      }

      double rhs = 0.0;
      for (int k = 0; k < dim; k++) {
        rhs += gi[k] * gVec[k];
      }
      gamma[i] = rhs;
    }

    double reg = Math.max(SINGULAR_PIVOT_TOL, ANDERSON_REL_REGULARIZATION * maxDiag);
    for (int i = 0; i < histLen; i++) {
      gtg[i][i] += reg;
    }

    if (!solveLinearSystem(gtg, gamma, histLen)) {
      for (int i = 0; i < histLen; i++) {
        gamma[i] = 0.0;
      }
      return false;
    }
    return true;
  }
}
