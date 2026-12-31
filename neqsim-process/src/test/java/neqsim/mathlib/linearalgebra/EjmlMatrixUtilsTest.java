package neqsim.mathlib.linearalgebra;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ejml.simple.SimpleMatrix;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link EjmlMatrixUtils}.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class EjmlMatrixUtilsTest {

  /**
   * Checks that conversion preserves row-major values and returns independent arrays.
   */
  @Test
  public void toArrayCopiesRectangularMatrix() {
    SimpleMatrix matrix = new SimpleMatrix(new double[][] {{1.0, 2.0, 3.0}, {4.0, 5.0, 6.0}});

    double[][] values = EjmlMatrixUtils.toArray(matrix);

    assertEquals(2, values.length);
    assertArrayEquals(new double[] {1.0, 2.0, 3.0}, values[0], 0.0);
    assertArrayEquals(new double[] {4.0, 5.0, 6.0}, values[1], 0.0);

    matrix.set(0, 0, -1.0);
    assertArrayEquals(new double[] {1.0, 2.0, 3.0}, values[0], 0.0);
  }
}
