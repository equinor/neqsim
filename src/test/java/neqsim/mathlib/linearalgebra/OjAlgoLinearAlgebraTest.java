package neqsim.mathlib.linearalgebra;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
}
