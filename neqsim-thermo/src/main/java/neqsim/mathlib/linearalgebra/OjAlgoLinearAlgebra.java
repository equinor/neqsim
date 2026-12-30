package neqsim.mathlib.linearalgebra;

import org.ojalgo.matrix.decomposition.Eigenvalue;
import org.ojalgo.matrix.decomposition.LU;
import org.ojalgo.matrix.decomposition.QR;
import org.ojalgo.matrix.decomposition.SingularValue;
import org.ojalgo.matrix.store.MatrixStore;
import org.ojalgo.matrix.store.R064Store;

/**
 * Experimental ojAlgo implementation of the dense array-based linear algebra contract.
 *
 * <p>
 * Direct systems use pivoted LU, least squares uses QR after an SVD rank check, and rank and conditioning use the same
 * singular-value tolerance as the other backends. This implementation does not change the default backend; benchmark
 * representative workloads before substitution.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public final class OjAlgoLinearAlgebra implements LinearAlgebraOperations {
  /** Name used in comparison reports. */
  public static final String NAME = "ojAlgo";

  /** Constructor for OjAlgoLinearAlgebra. */
  public OjAlgoLinearAlgebra() {
  }

  /** {@inheritDoc} */
  @Override
  public String getName() {
    return NAME;
  }

  /** {@inheritDoc} */
  @Override
  public double[] solve(double[][] matrixA, double[] vectorB) {
    LinearAlgebraValidation.requireSquareMatrix(matrixA, "Coefficient matrix");
    validateRhs(matrixA, vectorB);
    LU<Double> lu = factor(matrixA);
    double[] result = column(lu.getSolution(toColumn(vectorB)));
    LinearAlgebraValidation.requireFiniteResult(result, "LU solve");
    return result;
  }

  /** {@inheritDoc} */
  @Override
  public double[] solveLeastSquares(double[][] matrixA, double[] vectorB) {
    LinearAlgebraValidation.requireMatrix(matrixA, "Coefficient matrix");
    validateRhs(matrixA, vectorB);
    int rows = matrixA.length;
    int columns = matrixA[0].length;
    if (rows < columns || rank(matrixA) < columns) {
      throw new LinearAlgebraException(
          "Least-squares solve requires at least as many rows as columns and full column rank.");
    }
    R064Store input = toStore(matrixA);
    QR<Double> qr = QR.R064.make(input);
    if (!qr.decompose(input)) {
      throw new LinearAlgebraException("Least-squares QR decomposition failed.");
    }
    double[] result = column(qr.getSolution(toColumn(vectorB)));
    LinearAlgebraValidation.requireFiniteResult(result, "Least-squares solve");
    return result;
  }

  /** {@inheritDoc} */
  @Override
  public double[][] invert(double[][] matrix) {
    LinearAlgebraValidation.requireSquareMatrix(matrix, "Matrix to invert");
    double[][] result = array(factor(matrix).getInverse());
    for (double[] row : result) {
      LinearAlgebraValidation.requireFiniteResult(row, "Inversion");
    }
    return result;
  }

  /** {@inheritDoc} */
  @Override
  public double[][] multiply(double[][] matrixA, double[][] matrixB) {
    LinearAlgebraValidation.requireMatrix(matrixA, "Left operand");
    LinearAlgebraValidation.requireMatrix(matrixB, "Right operand");
    LinearAlgebraValidation.requireDimension(matrixB.length, matrixA[0].length,
        "Right-operand row count must match the left-operand column count");
    return array(toStore(matrixA).multiply(toStore(matrixB)));
  }

  /** {@inheritDoc} */
  @Override
  public double[] multiply(double[][] matrixA, double[] vector) {
    LinearAlgebraValidation.requireMatrix(matrixA, "Matrix operand");
    LinearAlgebraValidation.requireVector(vector, "Vector operand");
    LinearAlgebraValidation.requireDimension(vector.length, matrixA[0].length,
        "Vector length must match the matrix column count");
    return column(toStore(matrixA).multiply(toColumn(vector)));
  }

  /** {@inheritDoc} */
  @Override
  public double[][] add(double[][] matrixA, double[][] matrixB) {
    validatePair(matrixA, matrixB, "Addition");
    return array(toStore(matrixA).add(toStore(matrixB)));
  }

  /** {@inheritDoc} */
  @Override
  public double[] add(double[] vectorA, double[] vectorB) {
    validatePair(vectorA, vectorB, "Addition");
    return column(toColumn(vectorA).add(toColumn(vectorB)));
  }

  /** {@inheritDoc} */
  @Override
  public double[][] subtract(double[][] matrixA, double[][] matrixB) {
    validatePair(matrixA, matrixB, "Subtraction");
    return array(toStore(matrixA).subtract(toStore(matrixB)));
  }

  /** {@inheritDoc} */
  @Override
  public double[] subtract(double[] vectorA, double[] vectorB) {
    validatePair(vectorA, vectorB, "Subtraction");
    return column(toColumn(vectorA).subtract(toColumn(vectorB)));
  }

  /** {@inheritDoc} */
  @Override
  public double[][] scale(double[][] matrix, double factor) {
    LinearAlgebraValidation.requireMatrix(matrix, "Matrix");
    LinearAlgebraValidation.requireFiniteScalar(factor, "Scale factor");
    return array(toStore(matrix).multiply(factor));
  }

  /** {@inheritDoc} */
  @Override
  public double[] scale(double[] vector, double factor) {
    LinearAlgebraValidation.requireVector(vector, "Vector");
    LinearAlgebraValidation.requireFiniteScalar(factor, "Scale factor");
    return column(toColumn(vector).multiply(factor));
  }

  /** {@inheritDoc} */
  @Override
  public double[][] identity(int size) {
    LinearAlgebraValidation.requirePositiveSize(size, "Identity matrix size");
    return array(R064Store.FACTORY.makeEye(size, size));
  }

  /** {@inheritDoc} */
  @Override
  public double[][] transpose(double[][] matrix) {
    LinearAlgebraValidation.requireMatrix(matrix, "Matrix");
    return array(toStore(matrix).transpose());
  }

  /** {@inheritDoc} */
  @Override
  public int rank(double[][] matrix) {
    double[] values = singularValues(matrix);
    double tolerance = Math.max(matrix.length, matrix[0].length) * Math.ulp(1.0) * values[0];
    int rank = 0;
    for (double value : values) {
      if (value > tolerance) {
        rank++;
      }
    }
    return rank;
  }

  /** {@inheritDoc} */
  @Override
  public double conditionNumber(double[][] matrix) {
    double[] values = singularValues(matrix);
    double smallest = values[values.length - 1];
    double tolerance = Math.max(matrix.length, matrix[0].length) * Math.ulp(1.0) * values[0];
    return smallest <= tolerance ? Double.POSITIVE_INFINITY : values[0] / smallest;
  }

  /** {@inheritDoc} */
  @Override
  public double determinant(double[][] matrix) {
    LinearAlgebraValidation.requireSquareMatrix(matrix, "Matrix");
    R064Store input = toStore(matrix);
    LU<Double> lu = LU.R064.make(input);
    if (!lu.decompose(input)) {
      throw new LinearAlgebraException("Determinant LU decomposition failed.");
    }
    return lu.getDeterminant();
  }

  /** {@inheritDoc} */
  @Override
  public double euclideanNorm(double[] vector) {
    LinearAlgebraValidation.requireVector(vector, "Vector");
    double norm = 0.0;
    for (double value : vector) {
      norm = Math.hypot(norm, value);
    }
    return norm;
  }

  /** {@inheritDoc} */
  @Override
  public double oneNorm(double[][] matrix) {
    LinearAlgebraValidation.requireMatrix(matrix, "Matrix");
    double maximum = 0.0;
    for (int column = 0; column < matrix[0].length; column++) {
      double sum = 0.0;
      for (double[] row : matrix) {
        sum += Math.abs(row[column]);
      }
      maximum = Math.max(maximum, sum);
    }
    return maximum;
  }

  /** {@inheritDoc} */
  @Override
  public double spectralNorm(double[][] matrix) {
    return singularValues(matrix)[0];
  }

  /** {@inheritDoc} */
  @Override
  public RealEigenDecomposition eigenDecomposition(double[][] matrix) {
    RealBlockEigenDecomposition decomposition = realBlockEigenDecomposition(matrix);
    if (decomposition.hasComplexEigenvalues()) {
      throw new LinearAlgebraException("Real eigendecomposition requires a real spectrum.");
    }
    return new RealEigenDecomposition(decomposition.getRealParts(), decomposition.getVectors());
  }

  /**
   * Compute the real block representation of a real matrix with a real or complex spectrum.
   *
   * <p>
   * Columns associated with a complex conjugate pair form a real block basis rather than individual real eigenvectors.
   *
   * @param matrix finite square matrix
   * @return immutable eigenvalue parts and real block basis satisfying {@code A V = V D}
   * @throws LinearAlgebraException if input is invalid or decomposition fails
   */
  public RealBlockEigenDecomposition realBlockEigenDecomposition(double[][] matrix) {
    LinearAlgebraValidation.requireSquareMatrix(matrix, "Matrix");
    R064Store input = toStore(matrix);
    Eigenvalue<Double> eigen = Eigenvalue.R064.make(input, isSymmetric(matrix));
    if (!eigen.decompose(input)) {
      throw new LinearAlgebraException("Eigenvalue decomposition did not converge.");
    }
    double[] real = new double[matrix.length];
    double[] imaginary = new double[matrix.length];
    // ojAlgo 57.7 sorts getEigenvalues() by magnitude. Only D retains the column order of V.
    MatrixStore<Double> block = eigen.getD();
    for (int index = 0; index < real.length; index++) {
      real[index] = block.doubleValue(index, index);
      if (index + 1 < real.length) {
        double upper = block.doubleValue(index, index + 1);
        if (upper != 0.0) {
          imaginary[index] = upper;
          imaginary[index + 1] = block.doubleValue(index + 1, index);
        }
      }
    }
    return new RealBlockEigenDecomposition(real, imaginary, array(eigen.getV()));
  }

  /** {@inheritDoc} */
  @Override
  public SingularValueDecompositionResult singularValueDecomposition(double[][] matrix) {
    LinearAlgebraValidation.requireMatrix(matrix, "Matrix");
    R064Store input = toStore(matrix);
    SingularValue<Double> svd = SingularValue.R064.make(input);
    if (!svd.decompose(input)) {
      throw new LinearAlgebraException("Singular value decomposition did not converge.");
    }
    int count = Math.min(matrix.length, matrix[0].length);
    double[] values = new double[count];
    for (int index = 0; index < count; index++) {
      values[index] = svd.getSingularValues().doubleValue(index);
    }
    return new SingularValueDecompositionResult(values, firstColumns(svd.getU(), count),
        firstColumns(svd.getV(), count));
  }

  /** {@inheritDoc} */
  @Override
  public double[][] submatrix(double[][] matrix, int firstRow, int lastRow, int firstColumn, int lastColumn) {
    LinearAlgebraValidation.requireMatrix(matrix, "Matrix");
    LinearAlgebraValidation.requireIndexRange(firstRow, lastRow, matrix.length, "row");
    LinearAlgebraValidation.requireIndexRange(firstColumn, lastColumn, matrix[0].length, "column");
    double[][] result = new double[lastRow - firstRow + 1][lastColumn - firstColumn + 1];
    for (int row = 0; row < result.length; row++) {
      System.arraycopy(matrix[firstRow + row], firstColumn, result[row], 0, result[row].length);
    }
    return result;
  }

  /** {@inheritDoc} */
  @Override
  public double[][] withSubmatrix(double[][] matrix, int firstRow, int firstColumn, double[][] block) {
    LinearAlgebraValidation.requireMatrix(matrix, "Matrix");
    LinearAlgebraValidation.requireMatrix(block, "Block");
    LinearAlgebraValidation.requireBlockFits(matrix, firstRow, firstColumn, block);
    double[][] result = array(toStore(matrix));
    for (int row = 0; row < block.length; row++) {
      System.arraycopy(block[row], 0, result[firstRow + row], firstColumn, block[row].length);
    }
    return result;
  }

  /**
   * Factor a square matrix and reject exact zero pivots without a rank threshold.
   *
   * @param matrix validated square matrix
   * @return pivoted LU factorisation
   */
  private LU<Double> factor(double[][] matrix) {
    R064Store input = toStore(matrix);
    LU<Double> lu = LU.R064.make(input);
    if (!lu.decompose(input)) {
      throw new LinearAlgebraException("LU decomposition failed.");
    }
    MatrixStore<Double> upper = lu.getU();
    for (int index = 0; index < matrix.length; index++) {
      if (upper.doubleValue(index, index) == 0.0) {
        throw new LinearAlgebraException("LU decomposition found a singular matrix.");
      }
    }
    return lu;
  }

  /**
   * Check exact symmetry before selecting ojAlgo's symmetric eigensolver.
   *
   * @param matrix validated square matrix
   * @return whether the matrix is symmetric
   */
  private boolean isSymmetric(double[][] matrix) {
    for (int row = 0; row < matrix.length; row++) {
      for (int col = 0; col < row; col++) {
        if (matrix[row][col] != matrix[col][row]) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Compute only singular values when singular vectors are not needed.
   *
   * @param matrix matrix to decompose
   * @return descending singular values
   */
  private double[] singularValues(double[][] matrix) {
    LinearAlgebraValidation.requireMatrix(matrix, "Matrix");
    R064Store input = toStore(matrix);
    SingularValue<Double> svd = SingularValue.R064.make(input);
    if (!svd.computeValuesOnly(input)) {
      throw new LinearAlgebraException("Singular value decomposition did not converge.");
    }
    double[] values = new double[Math.min(matrix.length, matrix[0].length)];
    for (int index = 0; index < values.length; index++) {
      values[index] = svd.getSingularValues().doubleValue(index);
    }
    LinearAlgebraValidation.requireFiniteResult(values, "Singular value decomposition");
    return values;
  }

  /**
   * Validate a right-hand side.
   *
   * @param matrix validated coefficient matrix
   * @param vector right-hand side
   */
  private void validateRhs(double[][] matrix, double[] vector) {
    LinearAlgebraValidation.requireVector(vector, "Right-hand side");
    LinearAlgebraValidation.requireDimension(vector.length, matrix.length,
        "Right-hand-side length must match the coefficient matrix row count");
  }

  /**
   * Validate a pair of matrices.
   *
   * @param first first operand
   * @param second second operand
   * @param operation operation name
   */
  private void validatePair(double[][] first, double[][] second, String operation) {
    LinearAlgebraValidation.requireMatrix(first, "Left operand");
    LinearAlgebraValidation.requireMatrix(second, "Right operand");
    LinearAlgebraValidation.requireSameShape(first, second, operation);
  }

  /**
   * Validate a pair of vectors.
   *
   * @param first first operand
   * @param second second operand
   * @param operation operation name
   */
  private void validatePair(double[] first, double[] second, String operation) {
    LinearAlgebraValidation.requireVector(first, "Left operand");
    LinearAlgebraValidation.requireVector(second, "Right operand");
    LinearAlgebraValidation.requireDimension(second.length, first.length, operation + " needs equal vector lengths");
  }

  /**
   * Copy an array into an ojAlgo store.
   *
   * @param matrix validated matrix
   * @return independent store
   */
  private R064Store toStore(double[][] matrix) {
    R064Store store = R064Store.FACTORY.make(matrix.length, matrix[0].length);
    for (int row = 0; row < matrix.length; row++) {
      for (int col = 0; col < matrix[0].length; col++) {
        store.set(row, col, matrix[row][col]);
      }
    }
    return store;
  }

  /**
   * Copy a vector into a column store.
   *
   * @param vector validated vector
   * @return independent column store
   */
  private R064Store toColumn(double[] vector) {
    R064Store store = R064Store.FACTORY.make(vector.length, 1);
    for (int row = 0; row < vector.length; row++) {
      store.set(row, 0, vector[row]);
    }
    return store;
  }

  /**
   * Copy a store into a row-major array.
   *
   * @param store matrix store
   * @return independent array
   */
  private double[][] array(MatrixStore<Double> store) {
    return firstColumns(store, (int) store.countColumns());
  }

  /**
   * Copy the first columns of a store.
   *
   * @param store matrix store
   * @param columns number of columns to copy
   * @return independent array
   */
  private double[][] firstColumns(MatrixStore<Double> store, int columns) {
    double[][] result = new double[(int) store.countRows()][columns];
    for (int row = 0; row < result.length; row++) {
      for (int col = 0; col < columns; col++) {
        result[row][col] = store.doubleValue(row, col);
      }
    }
    return result;
  }

  /**
   * Copy a single-column store into a vector.
   *
   * @param store column store
   * @return independent vector
   */
  private double[] column(MatrixStore<Double> store) {
    double[] result = new double[(int) store.countRows()];
    for (int row = 0; row < result.length; row++) {
      result[row] = store.doubleValue(row, 0);
    }
    return result;
  }
}
