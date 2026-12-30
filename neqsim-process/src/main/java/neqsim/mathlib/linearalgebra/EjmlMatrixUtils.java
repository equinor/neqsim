package neqsim.mathlib.linearalgebra;

import org.ejml.data.DMatrixRMaj;
import org.ejml.simple.SimpleMatrix;

/**
 * Defensive conversions at EJML matrix and primitive-array API boundaries.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class EjmlMatrixUtils {
  /** Prevents construction of this utility class. */
  private EjmlMatrixUtils() {
  }

  /**
   * Copies an EJML matrix into independent row-major arrays.
   *
   * @param matrix source matrix
   * @return independent values indexed by row and column
   */
  public static double[][] toArray(SimpleMatrix matrix) {
    DMatrixRMaj dense = matrix.getDDRM();
    int columns = dense.getNumCols();
    double[][] values = new double[dense.getNumRows()][columns];
    double[] data = dense.getData();
    for (int row = 0; row < values.length; row++) {
      System.arraycopy(data, row * columns, values[row], 0, columns);
    }
    return values;
  }
}
