package neqsim.mathlib.linearalgebra;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Additional ojAlgo numerical regressions.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
class OjAlgoLinearAlgebraTest {
  /**
   * Exercise pivoting, an input with a tiny nonzero pivot and a singular system separately.
   */
  @Test
  void usesPivotedLuWithoutNumericalRankCutoff() {
    OjAlgoLinearAlgebra algebra = new OjAlgoLinearAlgebra();
    assertArrayEquals(new double[] {1.0, 2.0},
        algebra.solve(new double[][] {{0.0, 2.0}, {1.0, 1.0}}, new double[] {4.0, 3.0}), 1.0e-12);
    assertArrayEquals(new double[] {2.0, 3.0},
        algebra.solve(new double[][] {{1.0e-18, 0.0}, {0.0, 1.0}}, new double[] {2.0e-18, 3.0}), 1.0e-12);
    assertThrows(LinearAlgebraException.class,
        () -> algebra.solve(new double[][] {{0.0, 1.0}, {0.0, 2.0}}, new double[] {1.0, 2.0}));
  }

  /**
   * The Euclidean norm must not overflow merely while squaring finite inputs.
   */
  @Test
  void normIsStableForLargeEntries() {
    assertEquals(Math.sqrt(2.0), new OjAlgoLinearAlgebra().euclideanNorm(new double[] {1.0e200, 1.0e200}) / 1.0e200,
        1.0e-15);
  }

  /**
   * Verify the real block basis for real and conjugate eigenvalues without depending on backend ordering.
   */
  @Test
  void realBlockEigenDecompositionPreservesComplexPairs() {
    OjAlgoLinearAlgebra algebra = new OjAlgoLinearAlgebra();
    double[][] matrix = {{2.0, -2.0, 0.3, 0.5, 0.0}, {0.5, 2.0, 0.4, 0.2, 0.0}, {0.0, 0.0, 4.0, -3.0, 0.1},
        {0.0, 0.0, 3.0, 4.0, 0.2}, {0.0, 0.0, 0.0, 0.0, 6.0}};
    RealBlockEigenDecomposition result = algebra.realBlockEigenDecomposition(matrix);
    assertTrue(result.hasComplexEigenvalues());
    double[] real = result.getRealParts();
    double[] imaginary = result.getImaginaryParts();
    double[][] block = new double[real.length][real.length];
    for (int index = 0; index < real.length; index++) {
      block[index][index] = real[index];
      if (imaginary[index] > 0.0) {
        block[index][index + 1] = imaginary[index];
        block[index + 1][index] = imaginary[index + 1];
      }
    }
    double[][] left = algebra.multiply(matrix, result.getVectors());
    double[][] right = algebra.multiply(result.getVectors(), block);
    for (int row = 0; row < matrix.length; row++) {
      assertArrayEquals(left[row], right[row], 1.0e-12);
    }
    assertThrows(LinearAlgebraException.class, () -> algebra.eigenDecomposition(matrix));
  }

  /**
   * Real block decomposition must retain finite eigenvectors for the symmetric zero matrix and validate inputs.
   */
  @Test
  void realBlockEigenDecompositionHandlesSymmetricAndInvalidInputs() {
    OjAlgoLinearAlgebra algebra = new OjAlgoLinearAlgebra();
    RealBlockEigenDecomposition zero = algebra.realBlockEigenDecomposition(new double[][] {{0.0, 0.0}, {0.0, 0.0}});
    assertArrayEquals(new double[] {0.0, 0.0}, zero.getRealParts(), 0.0);
    assertArrayEquals(new double[] {0.0, 0.0}, zero.getImaginaryParts(), 0.0);
    assertThrows(LinearAlgebraException.class, () -> algebra.realBlockEigenDecomposition(null));
    assertThrows(LinearAlgebraException.class, () -> algebra.realBlockEigenDecomposition(new double[][] {{1.0, 2.0}}));
    assertThrows(LinearAlgebraException.class,
        () -> algebra.realBlockEigenDecomposition(new double[][] {{Double.NaN}}));
  }
}
