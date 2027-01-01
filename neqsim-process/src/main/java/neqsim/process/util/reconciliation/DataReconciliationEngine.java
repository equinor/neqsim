package neqsim.process.util.reconciliation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.simple.SimpleMatrix;

/**
 * Data reconciliation engine using weighted least squares (WLS) with linear constraints.
 *
 * <p>
 * Adjusts measured process variables so that mass (and optionally energy) balance constraints are exactly satisfied,
 * while minimizing the weighted sum of squared adjustments. The weights are inversely proportional to the measurement
 * variance (1/sigma^2).
 * </p>
 *
 * <p>
 * The engine uses the classic linear WLS data reconciliation formula:
 * </p>
 *
 * <p>
 * Given measurements y, covariance V = diag(sigma_i^2), and constraints A*x = 0:
 * </p>
 *
 * $$x_{adj} = y - V \cdot A^T \cdot (A \cdot V \cdot A^T)^{-1} \cdot A \cdot y$$
 *
 * <p>
 * After reconciliation, a global chi-square test and per-variable normalized residual test are applied to detect gross
 * measurement errors at a configurable confidence level.
 * </p>
 *
 * <p>
 * <b>Typical usage from Python (via jneqsim):</b>
 * </p>
 *
 * <pre>
 * engine = DataReconciliationEngine()
 *
 * # Add measured variables with name, measured value, uncertainty (sigma)
 * engine.addVariable(ReconciliationVariable("feed", 1000.0, 20.0))
 * engine.addVariable(ReconciliationVariable("product", 600.0, 15.0))
 * engine.addVariable(ReconciliationVariable("waste", 380.0, 10.0))
 *
 * # Add constraint: feed - product - waste = 0 (mass balance)
 * engine.addConstraint([1.0, -1.0, -1.0])
 *
 * # Reconcile and check results
 * result = engine.reconcile()
 * print(result.toReport())
 * </pre>
 *
 * @author Process Optimization Team
 * @version 1.0
 */
public class DataReconciliationEngine implements java.io.Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1L;

  /** Logger for this class. */
  private static final Logger logger = LogManager.getLogger(DataReconciliationEngine.class);

  /** Registered reconciliation variables. */
  private final List<ReconciliationVariable> variables;

  /** Constraint rows (each double[] has length = number of variables). */
  private final List<double[]> constraintRows;

  /** Optional constraint names for reporting. */
  private final List<String> constraintNames;

  /**
   * Gross error detection threshold (z-value). Default 1.96 for 95% confidence. Set to 2.576 for 99%.
   */
  private double grossErrorThreshold = 1.96;

  /**
   * Creates an empty data reconciliation engine.
   */
  public DataReconciliationEngine() {
    this.variables = new ArrayList<ReconciliationVariable>();
    this.constraintRows = new ArrayList<double[]>();
    this.constraintNames = new ArrayList<String>();
  }

  /**
   * Adds a variable to the reconciliation problem.
   *
   * @param variable the reconciliation variable with measured value and uncertainty
   * @return this engine for chaining
   */
  public DataReconciliationEngine addVariable(ReconciliationVariable variable) {
    variables.add(variable);
    return this;
  }

  /**
   * Adds a linear constraint row: sum(coefficients[i] * variable[i]) = 0.
   *
   * <p>
   * For a mass balance around a mixer with feed1, feed2 going in and product going out: {@code addConstraint(new
   * double[]{1.0, 1.0, -1.0})} means feed1 + feed2 - product = 0.
   * </p>
   *
   * @param coefficients array of coefficients, one per variable in order added. Use +1 for inlets, -1 for outlets.
   * @return this engine for chaining
   * @throws IllegalArgumentException if coefficients length does not match variable count
   */
  public DataReconciliationEngine addConstraint(double[] coefficients) {
    return addConstraint(coefficients, "Constraint_" + (constraintRows.size() + 1));
  }

  /**
   * Adds a named linear constraint row: sum(coefficients[i] * variable[i]) = 0.
   *
   * @param coefficients array of coefficients, one per variable
   * @param name descriptive name for this constraint (e.g., "Separator mass balance")
   * @return this engine for chaining
   * @throws IllegalArgumentException if coefficients length does not match variable count
   */
  public DataReconciliationEngine addConstraint(double[] coefficients, String name) {
    if (coefficients.length != variables.size()) {
      throw new IllegalArgumentException(
          "Constraint length " + coefficients.length + " does not match variable count " + variables.size());
    }
    constraintRows.add(coefficients.clone());
    constraintNames.add(name);
    return this;
  }

  /**
   * Returns the current list of variables.
   *
   * @return unmodifiable list of registered variables
   */
  public List<ReconciliationVariable> getVariables() {
    return Collections.unmodifiableList(variables);
  }

  /**
   * Returns the number of variables.
   *
   * @return variable count
   */
  public int getVariableCount() {
    return variables.size();
  }

  /**
   * Returns the number of constraints.
   *
   * @return constraint count
   */
  public int getConstraintCount() {
    return constraintRows.size();
  }

  /**
   * Returns the gross error detection threshold (z-value).
   *
   * @return threshold value (default 1.96 for 95% confidence)
   */
  public double getGrossErrorThreshold() {
    return grossErrorThreshold;
  }

  /**
   * Sets the gross error detection threshold (z-value).
   *
   * @param threshold z-value, e.g., 1.96 (95%), 2.576 (99%), 3.291 (99.9%)
   * @return this engine for chaining
   */
  public DataReconciliationEngine setGrossErrorThreshold(double threshold) {
    this.grossErrorThreshold = threshold;
    return this;
  }

  /**
   * Clears all variables and constraints.
   */
  public void clear() {
    variables.clear();
    constraintRows.clear();
    constraintNames.clear();
  }

  /**
   * Clears only the constraints, keeping variables.
   */
  public void clearConstraints() {
    constraintRows.clear();
    constraintNames.clear();
  }

  /**
   * Performs the data reconciliation using weighted least squares with linear constraints.
   *
   * <p>
   * The closed-form solution is:
   * </p>
   *
   * <pre>
   * x_adj = y - V * A ^ T * (A * V * A ^ T) ^ (-1) * A * y
   * </pre>
   *
   * <p>
   * where y = measurement vector, V = diag(sigma^2), A = constraint matrix.
   * </p>
   *
   * <p>
   * After solving, computes normalized residuals and flags gross errors.
   * </p>
   *
   * @return reconciliation result with adjusted values and statistical tests
   */
  public ReconciliationResult reconcile() {
    return reconcile(Collections.<Integer>emptyList());
  }

  /**
   * Performs the reconciliation without some of the measurements.
   *
   * @param eliminated indices of variables whose measured value is not used
   * @return the reconciliation result
   */
  private ReconciliationResult reconcile(List<Integer> eliminated) {
    long startTime = System.currentTimeMillis();
    int n = variables.size();
    int m = constraintRows.size();

    // Validation
    if (n == 0) {
      ReconciliationResult result = new ReconciliationResult(variables);
      result.setConverged(false);
      result.setErrorMessage("No variables added");
      return result;
    }
    if (m == 0) {
      ReconciliationResult result = new ReconciliationResult(variables);
      result.setConverged(false);
      result.setErrorMessage("No constraints added");
      return result;
    }
    if (m >= n) {
      ReconciliationResult result = new ReconciliationResult(variables);
      result.setConverged(false);
      result.setErrorMessage("Need more variables (" + n + ") than constraints (" + m + ") for reconciliation");
      return result;
    }

    try {
      return solveWLS(n, m, eliminated, startTime);
    } catch (Exception ex) {
      logger.error("Data reconciliation failed", ex);
      ReconciliationResult result = new ReconciliationResult(variables);
      result.setConverged(false);
      result.setErrorMessage("Solver exception: " + ex.getMessage());
      result.setComputeTimeMs(System.currentTimeMillis() - startTime);
      return result;
    }
  }

  /**
   * Solves the weighted least squares reconciliation problem.
   *
   * <p>
   * Builds the measurement vector y, covariance matrix V, and constraint matrix A, then applies the closed-form WLS
   * formula. Computes constraint residuals before and after reconciliation, objective value, global chi-square test,
   * and per-variable gross error detection.
   * </p>
   *
   * <p>
   * An eliminated variable is unknown. It is removed from the constraints by Gaussian elimination, which uses up one
   * constraint, and its value follows from that constraint afterwards.
   * </p>
   *
   * @param n number of variables
   * @param m number of constraints
   * @param eliminated indices of variables whose measured value is not used
   * @param startTime system time when reconciliation started, for timing measurement
   * @return the reconciliation result
   */
  private ReconciliationResult solveWLS(int n, int m, List<Integer> eliminated, long startTime) {
    // Build measurement vector y (n x 1)
    SimpleMatrix y = new SimpleMatrix(n, 1);
    for (int i = 0; i < n; i++) {
      y.set(i, 0, variables.get(i).getMeasuredValue());
    }

    // V is diagonal. Scale the columns of A directly to form A*V.
    double[] variances = new double[n];
    for (int j = 0; j < n; j++) {
      double sigma = variables.get(j).getUncertainty();
      variances[j] = sigma * sigma;
    }
    SimpleMatrix fullA = new SimpleMatrix(m, n);
    for (int i = 0; i < m; i++) {
      double[] row = constraintRows.get(i);
      for (int j = 0; j < n; j++) {
        fullA.set(i, j, row[j]);
      }
    }

    int rank = fullA.svd().rank();
    if (rank < m) {
      ReconciliationResult result = new ReconciliationResult(variables);
      result.setConverged(false);
      result.setErrorMessage("The " + m + " constraints are not independent (rank " + rank
          + "). Remove balances that follow from the others");
      return result;
    }

    List<double[]> rows = new ArrayList<double[]>();
    for (double[] row : constraintRows) {
      rows.add(row.clone());
    }
    List<double[]> pivotRows = new ArrayList<double[]>();
    for (int index : eliminated) {
      pivotRows.add(eliminateVariable(rows, index));
    }
    int reduced = rows.size();
    SimpleMatrix bigA = new SimpleMatrix(reduced, n);
    SimpleMatrix aTimesV = new SimpleMatrix(reduced, n);
    for (int i = 0; i < reduced; i++) {
      for (int j = 0; j < n; j++) {
        bigA.set(i, j, rows.get(i)[j]);
        aTimesV.set(i, j, rows.get(i)[j] * variances[j]);
      }
    }

    // Constraint residuals before: r_before = A * y
    double[] residualsBefore = fullA.mult(y).getDDRM().getData().clone();
    SimpleMatrix rBefore = bigA.mult(y);

    // Solve: x_adj = y - V * A^T * solve(A * V * A^T, A * y)
    // Step 1: A * V * A^T (m x m)
    SimpleMatrix avat = aTimesV.mult(bigA.transpose());

    // Step 2: solve(AVAT, A*y) without forming AVAT^-1
    SimpleMatrix lagrangeMultipliers = avat.solve(rBefore);

    // Step 3: correction = V * A^T * solve(AVAT, A*y)
    SimpleMatrix vAt = aTimesV.transpose();
    SimpleMatrix correction = vAt.mult(lagrangeMultipliers);

    // Step 4: reconciled = y - correction
    SimpleMatrix xAdj = y.minus(correction);

    // Values of the eliminated variables, last one first because an earlier pivot row can hold a later variable
    for (int k = eliminated.size() - 1; k >= 0; k--) {
      int index = eliminated.get(k);
      double[] row = pivotRows.get(k);
      double sum = 0.0;
      for (int j = 0; j < n; j++) {
        if (j != index) {
          sum += row[j] * xAdj.get(j, 0);
        }
      }
      xAdj.set(index, 0, -sum / row[index]);
    }

    // Constraint residuals after: r_after = A * x_adj (should be ~0)
    double[] residualsAfter = fullA.mult(xAdj).getDDRM().getData().clone();

    // Compute objective value: sum((x_adj - y)^2 / sigma^2)
    double objectiveValue = 0.0;
    for (int i = 0; i < n; i++) {
      if (eliminated.contains(i)) {
        continue;
      }
      double adj = xAdj.get(i, 0) - y.get(i, 0);
      double sigma = variables.get(i).getUncertainty();
      objectiveValue += (adj * adj) / (sigma * sigma);
    }

    // Update variables with reconciled values
    for (int i = 0; i < n; i++) {
      variables.get(i).setReconciledValue(xAdj.get(i, 0));
    }

    // Gross error detection via normalized residuals
    // Covariance of adjustments: V_adj = V - V * A^T * solve(AVAT, A * V)
    SimpleMatrix solvedAv = avat.solve(aTimesV);
    detectGrossErrors(n, reduced, aTimesV, solvedAv);

    // Build result
    ReconciliationResult result = new ReconciliationResult(variables);
    result.setObjectiveValue(objectiveValue);
    result.setChiSquareStatistic(objectiveValue);
    result.setDegreesOfFreedom(reduced);
    result.setConstraintResidualsBefore(residualsBefore);
    result.setConstraintResidualsAfter(residualsAfter);

    // Global test: chi-square at given confidence level
    // Use approximate critical values (chi-square table)
    double chiCritical = getChiSquareCritical(reduced);
    result.setGlobalTestPassed(objectiveValue <= chiCritical);

    // Collect gross errors
    for (ReconciliationVariable v : variables) {
      if (v.isGrossError()) {
        result.addGrossError(v);
      }
    }

    result.setComputeTimeMs(System.currentTimeMillis() - startTime);
    logger.info("Data reconciliation completed in {} ms. Objective: {}, Gross errors: {}", result.getComputeTimeMs(),
        objectiveValue, result.getGrossErrors().size());

    return result;
  }

  /**
   * Removes one variable from a set of constraints.
   *
   * @param rows constraint rows, changed in place: one row fewer, and zero coefficients for the variable
   * @param index index of the variable
   * @return the removed row, with the largest coefficient for the variable
   * @throws IllegalStateException if no constraint holds the variable
   */
  private static double[] eliminateVariable(List<double[]> rows, int index) {
    int pivotIndex = 0;
    for (int i = 1; i < rows.size(); i++) {
      if (Math.abs(rows.get(i)[index]) > Math.abs(rows.get(pivotIndex)[index])) {
        pivotIndex = i;
      }
    }
    double[] pivot = rows.remove(pivotIndex);
    if (pivot[index] == 0.0) {
      throw new IllegalStateException("No constraint is left for variable number " + (index + 1));
    }
    for (double[] row : rows) {
      double factor = row[index] / pivot[index];
      for (int j = 0; j < row.length; j++) {
        row[j] -= factor * pivot[j];
      }
      row[index] = 0.0;
    }
    return pivot;
  }

  /**
   * Detects gross errors using normalized residual tests.
   *
   * <p>
   * For each variable i, the normalized residual is:
   * </p>
   *
   * <pre>
   * r_i = (x_adj_i - y_i) / sqrt(V_ii - V_adj_ii)
   * </pre>
   *
   * <p>
   * If |r_i| exceeds the gross error threshold (z-value), the variable is flagged.
   * </p>
   *
   * @param n number of variables
   * @param constraintCount number of rows in the constraint matrix
   * @param aTimesV covariance-weighted constraint matrix
   * @param solvedAv solution of (A*V*A^T)*X = A*V
   */
  private void detectGrossErrors(int n, int constraintCount, SimpleMatrix aTimesV, SimpleMatrix solvedAv) {
    for (int i = 0; i < n; i++) {
      ReconciliationVariable v = variables.get(i);
      double sigma = v.getUncertainty();
      double vii = sigma * sigma;
      // Only diagonal elements of the projected covariance enter the normalized residual.
      double projection = 0.0;
      for (int k = 0; k < constraintCount; k++) {
        projection += aTimesV.get(k, i) * solvedAv.get(k, i);
      }
      double vadjii = vii - projection;
      double denominator = vii - vadjii;

      double normalizedResidual = 0.0;
      // The relative limit removes round-off for a variable that has no redundancy left.
      if (denominator > 1e-20 && denominator > 1e-10 * vii) {
        normalizedResidual = (v.getReconciledValue() - v.getMeasuredValue()) / Math.sqrt(denominator);
      }
      v.setNormalizedResidual(normalizedResidual);
      v.setGrossError(Math.abs(normalizedResidual) > grossErrorThreshold);

      if (v.isGrossError()) {
        logger.warn("Gross error detected: {} (|r|={} > {})", v.getName(), Math.abs(normalizedResidual),
            grossErrorThreshold);
      }
    }
  }

  /**
   * Returns an approximate chi-square critical value at 95% confidence.
   *
   * <p>
   * Uses the Wilson-Hilferty approximation for the chi-square distribution inverse CDF at the 95th percentile.
   * </p>
   *
   * @param dof degrees of freedom (must be positive)
   * @return approximate chi-square critical value at 95% confidence
   */
  private double getChiSquareCritical(int dof) {
    if (dof <= 0) {
      return 0.0;
    }
    // Wilson-Hilferty approximation for chi-square inverse CDF at 95% (z = 1.645)
    double z = 1.645;
    double term = 1.0 - 2.0 / (9.0 * dof) + z * Math.sqrt(2.0 / (9.0 * dof));
    return dof * term * term * term;
  }

  /**
   * Performs reconciliation with iterative gross error elimination.
   *
   * <p>
   * After each reconciliation, the variable with the largest normalized residual exceeding the threshold is left out:
   * its measured value is not used, and its reconciled value follows from the balances. The reconciliation is repeated
   * until no gross errors remain or the maximum elimination count is reached. The returned result is the last of these
   * calculations, so the eliminated measurements do not affect the reconciled values. An eliminated variable keeps the
   * normalized residual that it was eliminated for.
   * </p>
   *
   * <p>
   * {@link ReconciliationResult#getGrossErrors()} holds the eliminated variables in the order they were found, followed
   * by any variable that still fails the test. Each elimination removes one degree of freedom from the global test, so
   * at most one less than the number of constraints can be eliminated. When several variables have the same largest
   * residual, as with a single balance, the balances cannot tell which one is wrong. No variable is then eliminated,
   * and the reason is in {@link ReconciliationResult#getErrorMessage()} although the result has converged.
   * </p>
   *
   * @param maxEliminations maximum number of variables to eliminate
   * @return reconciliation result with the final set of gross errors identified
   */
  public ReconciliationResult reconcileWithGrossErrorElimination(int maxEliminations) {
    List<Integer> eliminated = new ArrayList<Integer>();
    List<Double> residuals = new ArrayList<Double>();
    ReconciliationResult result = reconcile();
    String message = "";
    while (result.isConverged() && result.hasGrossErrors() && eliminated.size() < maxEliminations) {
      int worst = findLargestResidual();
      ReconciliationVariable variable = variables.get(worst);
      message = findEliminationObstacle(variable, eliminated.size());
      if (!message.isEmpty()) {
        break;
      }
      logger.info("Eliminating gross error: {} (|r|={})", variable.getName(),
          Math.abs(variable.getNormalizedResidual()));
      eliminated.add(worst);
      residuals.add(variable.getNormalizedResidual());
      result = reconcile(eliminated);
    }
    if (!result.isConverged() || (eliminated.isEmpty() && message.isEmpty())) {
      return result;
    }
    for (int i = 0; i < eliminated.size(); i++) {
      variables.get(eliminated.get(i)).setNormalizedResidual(residuals.get(i));
      variables.get(eliminated.get(i)).setGrossError(true);
    }
    return withEliminations(result, eliminated, message);
  }

  /**
   * Finds the variable with the largest normalized residual.
   *
   * @return index of the variable with the largest absolute normalized residual
   */
  private int findLargestResidual() {
    int worst = 0;
    for (int i = 1; i < variables.size(); i++) {
      if (Math.abs(variables.get(i).getNormalizedResidual()) > Math.abs(variables.get(worst).getNormalizedResidual())) {
        worst = i;
      }
    }
    return worst;
  }

  /**
   * Checks whether the balances can identify the variable to eliminate.
   *
   * @param worst variable with the largest normalized residual
   * @param eliminatedCount number of variables already eliminated
   * @return the reason why no variable can be eliminated, or an empty string
   */
  private String findEliminationObstacle(ReconciliationVariable worst, int eliminatedCount) {
    List<String> tied = new ArrayList<String>();
    double largest = Math.abs(worst.getNormalizedResidual());
    for (ReconciliationVariable v : variables) {
      if (Math.abs(v.getNormalizedResidual()) > largest * (1.0 - 1e-6)) {
        tied.add(v.getName());
      }
    }
    if (tied.size() > 1) {
      return "The faulty measurement cannot be identified: " + String.join(", ", tied)
          + " have the same normalized residual";
    }
    if (eliminatedCount >= constraintRows.size() - 1) {
      return "No more measurements can be eliminated: only one degree of freedom is left";
    }
    return "";
  }

  /**
   * Lists the eliminated variables first among the gross errors of a result.
   *
   * @param last last reconciliation, calculated without the eliminated variables
   * @param eliminated indices of the eliminated variables in the order they were found
   * @param message reason why the elimination stopped early, or an empty string
   * @return copy of the result with the eliminated variables added
   */
  private ReconciliationResult withEliminations(ReconciliationResult last, List<Integer> eliminated, String message) {
    ReconciliationResult result = new ReconciliationResult(variables);
    result.setObjectiveValue(last.getObjectiveValue());
    result.setChiSquareStatistic(last.getChiSquareStatistic());
    result.setDegreesOfFreedom(last.getDegreesOfFreedom());
    result.setGlobalTestPassed(last.isGlobalTestPassed());
    result.setConstraintResidualsBefore(last.getConstraintResidualsBefore());
    result.setConstraintResidualsAfter(last.getConstraintResidualsAfter());
    result.setComputeTimeMs(last.getComputeTimeMs());
    result.setErrorMessage(message);
    for (int index : eliminated) {
      result.addGrossError(variables.get(index));
    }
    for (ReconciliationVariable v : last.getGrossErrors()) {
      result.addGrossError(v);
    }
    return result;
  }

  /**
   * Convenience method to add a mass balance constraint around a node.
   *
   * <p>
   * Specifies which variables are inlets (+1) and which are outlets (-1) by their names. All other variables get
   * coefficient 0.
   * </p>
   *
   * @param name constraint name (e.g., "Separator mass balance")
   * @param inletNames names of inlet variables
   * @param outletNames names of outlet variables
   * @return this engine for chaining
   * @throws IllegalArgumentException if a variable name is not found
   */
  public DataReconciliationEngine addMassBalanceConstraint(String name, List<String> inletNames,
      List<String> outletNames) {
    double[] coefficients = new double[variables.size()];
    Arrays.fill(coefficients, 0.0);

    for (String inlet : inletNames) {
      int idx = findVariableIndex(inlet);
      if (idx < 0) {
        throw new IllegalArgumentException("Variable not found: " + inlet);
      }
      coefficients[idx] = 1.0;
    }

    for (String outlet : outletNames) {
      int idx = findVariableIndex(outlet);
      if (idx < 0) {
        throw new IllegalArgumentException("Variable not found: " + outlet);
      }
      coefficients[idx] = -1.0;
    }

    return addConstraint(coefficients, name);
  }

  /**
   * Convenience method to add a mass balance constraint using arrays of names.
   *
   * @param name constraint name
   * @param inletNames inlet variable names
   * @param outletNames outlet variable names
   * @return this engine for chaining
   * @throws IllegalArgumentException if a variable name is not found
   */
  public DataReconciliationEngine addMassBalanceConstraint(String name, String[] inletNames, String[] outletNames) {
    return addMassBalanceConstraint(name, Arrays.asList(inletNames), Arrays.asList(outletNames));
  }

  /**
   * Finds the index of a variable by name.
   *
   * @param name variable name to search for
   * @return index in the variables list, or -1 if not found
   */
  private int findVariableIndex(String name) {
    for (int i = 0; i < variables.size(); i++) {
      if (variables.get(i).getName().equals(name)) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Returns a variable by name.
   *
   * @param name the variable name
   * @return the variable, or null if not found
   */
  public ReconciliationVariable getVariable(String name) {
    int idx = findVariableIndex(name);
    return idx >= 0 ? variables.get(idx) : null;
  }
}
