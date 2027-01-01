package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Regression tests for pressure corrections across consecutive network Newton iterations.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class NetworkLinearWorkspaceTest {
  /**
   * Change values, nonzero locations, density and right-hand side while retaining the first result.
   *
   * @param n number of free nodes
   */
  @ParameterizedTest
  @ValueSource(ints = {0, 1, 30, 31, 47, 48, 54, 60, 61, 100, 101, 128})
  void matchesIndependentSolvesAcrossTopologyChanges(int n) {
    NetworkLinearSolver.Workspace workspace = new NetworkLinearSolver.Workspace(n);
    double[] first = null;
    double[] saved = null;
    for (int width : new int[] {1, 4, 2, 6, n, 3, 1}) {
      double[][] matrix = new double[n][n];
      double[] rhs = new double[n];
      for (int row = 0; row < n; row++) {
        matrix[row][row] = 2.0 + width;
        for (int offset = 1; offset < Math.min(width, n); offset++) {
          matrix[row][(row + offset) % n] = -0.5;
        }
        rhs[row] = (row + 1.0) * width;
      }
      double[] expected = NetworkLinearSolver.solve(matrix, rhs, n);
      double[] correction = workspace.solve(matrix, rhs);
      assertArrayEquals(expected, correction, 1e-12);
      if (first == null) {
        first = correction;
        saved = first.clone();
      }
      assertArrayEquals(saved, first, 0.0);
      for (int row = 0; row < n; row++) {
        double sum = 0.0;
        for (int column = 0; column < n; column++) {
          sum += matrix[row][column] * correction[column];
        }
        assertEquals(rhs[row], sum, 1e-9);
      }
    }
  }

  /**
   * Preserve the existing singular-system behavior and refactor a repaired system without stale pivots.
   *
   * @param n number of free nodes
   */
  @ParameterizedTest
  @ValueSource(ints = {48, 54, 60, 128})
  void recoversAfterSingularCorrection(int n) {
    NetworkLinearSolver.Workspace workspace = new NetworkLinearSolver.Workspace(n);
    double[][] matrix = new double[n][n];
    double[] rhs = new double[n];
    Arrays.fill(rhs, 1.0);
    for (int row = 0; row < n; row++) {
      matrix[row][row] = 2.0;
    }
    workspace.solve(matrix, rhs);
    matrix[0][0] = 0.0;
    assertArrayEquals(NetworkLinearSolver.solve(matrix, rhs, n), workspace.solve(matrix, rhs), 0.0);
    matrix[0][0] = 2.0;
    double[] expected = new double[n];
    Arrays.fill(expected, 0.5);
    assertArrayEquals(expected, workspace.solve(matrix, rhs), 1e-14);
  }

  /**
   * Exercise row pivoting on both sides of the raw LU range. Changing the permutation must invalidate previous pivots.
   *
   * @param n number of free nodes
   */
  @ParameterizedTest
  @ValueSource(ints = {47, 48, 54, 60, 61})
  void refactorsPivotedSystemsWithoutChangingInputs(int n) {
    NetworkLinearSolver.Workspace workspace = new NetworkLinearSolver.Workspace(n);
    double[][] matrix = new double[n][n];
    double[] rhs = new double[n];
    double[] expected = new double[n];
    for (int i = 0; i < n; i++) {
      expected[i] = i - 2.5;
    }
    for (int shift : new int[] {1, 0, 3}) {
      double[][] saved = new double[n][];
      for (int i = 0; i < n; i++) {
        int pivot = (i + shift) % n;
        int next = (pivot + 1) % n;
        Arrays.fill(matrix[i], 0.0);
        matrix[i][pivot] = 3.0;
        matrix[i][next] = -0.5;
        saved[i] = matrix[i].clone();
        rhs[i] = 3.0 * expected[pivot] - 0.5 * expected[next];
      }
      double[] original = rhs.clone();
      assertArrayEquals(expected, workspace.solve(matrix, rhs), 1e-12);
      assertArrayEquals(original, rhs, 0.0);
      for (int i = 0; i < n; i++) {
        assertArrayEquals(saved[i], matrix[i], 0.0);
      }
    }
  }
}
