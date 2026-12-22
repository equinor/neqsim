/*
 * StatisticsBaseClass.java
 *
 * Created on 22. januar 2001, 23:00
 */

package neqsim.statistics.parameterfitting;

import java.awt.Container;
import java.awt.FlowLayout;
import java.text.DecimalFormat;
import java.text.FieldPosition;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.simple.SimpleMatrix;
import neqsim.mathlib.linearalgebra.EjmlMatrixUtils;
import neqsim.mathlib.linearalgebra.EjmlLinearAlgebra;
import neqsim.mathlib.linearalgebra.LinearAlgebraOperations;
import neqsim.statistics.montecarlosimulation.MonteCarloSimulation;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.util.ArrayUtils;

/**
 * Abstract StatisticsBaseClass class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public abstract class StatisticsBaseClass implements Cloneable, StatisticsInterface {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(StatisticsBaseClass.class);

  /** Dense linear algebra used for the covariance inversion. */
  protected static final LinearAlgebraOperations ALGEBRA = new EjmlLinearAlgebra();

  protected SampleSet sampleSet = new SampleSet();
  protected double chiSquare = 0;
  protected double[][] dyda;
  protected double[] beta;
  protected double[][] alpha;
  protected double[] parameterStandardDeviation;
  protected double[] parameterUncertainty;
  protected double multiFactor = 10.0;
  private int numberOfTuningParameters = 1;
  protected double[][] coVarianceMatrix;

  protected double[][] parameterCorrelationMatrix;

  protected double[][] xVal;
  protected double[] expVal;
  protected double[] absDev;

  protected double[] reldeviation;

  protected double[] calcVal;
  protected String[][] valTable;
  protected double absStdDev = 0.0;

  protected double biasdev = 0.0;

  protected double incompleteGammaComplemented = 0.0;

  /**
   * Constructor for StatisticsBaseClass.
   */
  public StatisticsBaseClass() {
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public StatisticsBaseClass clone() {
    StatisticsBaseClass clonedClass = null;
    try {
      clonedClass = (StatisticsBaseClass) super.clone();
    } catch (Exception ex) {
      logger.error(ex.getMessage());
      throw new IllegalStateException("Unable to complete clone of StatisticsBaseClass", ex);
    }

    clonedClass.sampleSet = sampleSet.clone();

    return clonedClass;
  }

  /**
   * Setter for the field <code>sampleSet</code>.
   *
   * @param sampleSet a {@link neqsim.statistics.parameterfitting.SampleSet} object
   */
  public void setSampleSet(SampleSet sampleSet) {
    this.sampleSet = sampleSet;
  }

  /**
   * addSampleSet.
   *
   * @param sampleSet a {@link neqsim.statistics.parameterfitting.SampleSet} object
   */
  public void addSampleSet(SampleSet sampleSet) {
    this.sampleSet.addSampleSet(sampleSet);
  }

  /** {@inheritDoc} */
  @Override
  public StatisticsBaseClass createNewRandomClass() {
    StatisticsBaseClass newClass = this.clone();
    newClass.setSampleSet(this.sampleSet.createNewNormalDistributedSet());
    return newClass;
  }

  /**
   * calcValue.
   *
   * @param sample a {@link neqsim.statistics.parameterfitting.SampleValue} object
   * @return a double
   */
  public double calcValue(SampleValue sample) {
    return sample.getFunction().calcValue(sample.getDependentValues());
  }

  /**
   * checkBounds.
   *
   * @param newParameters parameter values, clamped in place onto the declared bounds
   */
  public void checkBounds(double[] newParameters) {
    SimpleMatrix compatibilityView = new SimpleMatrix(new double[][] {newParameters});
    // Preserve dispatch to existing subclasses that override the legacy SimpleMatrix hook.
    checkBounds(compatibilityView);
    System.arraycopy(EjmlMatrixUtils.toArray(compatibilityView)[0], 0, newParameters, 0, newParameters.length);
  }

  /**
   * Checks the first row of a legacy parameter matrix and updates it in place.
   *
   * @param newParameters parameter row, clamped in place onto the declared bounds
   * @deprecated Use {@link #checkBounds(double[])} for array-based calls. Existing overrides remain supported.
   */
  @Deprecated
  public void checkBounds(SimpleMatrix newParameters) {
    double[] values = EjmlMatrixUtils.toArray(newParameters)[0];
    checkBoundsValues(values);
    for (int column = 0; column < values.length; column++) {
      newParameters.set(0, column, values[column]);
    }
  }

  /**
   * Applies declared parameter bounds using primitive values.
   *
   * @param newParameters parameter values to clamp in place
   */
  private void checkBoundsValues(double[] newParameters) {
    String okstring = "";
    int errors = 0;
    if (sampleSet.getSample(0).getFunction().getBounds() != null) {
      for (int i = 0; i < newParameters.length; i++) {
        if (newParameters[i] < sampleSet.getSample(0).getFunction().getLowerBound(i)) {
          okstring += "parameter " + i + " lower than bound: " + newParameters[i] + "\n";
          errors++;
          newParameters[i] = sampleSet.getSample(0).getFunction().getLowerBound(i);
        }
        if (newParameters[i] > sampleSet.getSample(0).getFunction().getUpperBound(i)) {
          okstring += "parameter " + i + " higher than bound: " + newParameters[i] + "\n";
          errors++;
          newParameters[i] = sampleSet.getSample(0).getFunction().getUpperBound(i);
        }
      }
      logger.debug("bounds checked - errors: {}{}", errors, okstring.trim().isEmpty() ? "" : "\n" + okstring);
    }
  }

  /**
   * calcTrueValue.
   *
   * @param sample a {@link neqsim.statistics.parameterfitting.SampleValue} object
   * @return a double
   */
  public double calcTrueValue(SampleValue sample) {
    return sample.getFunction().calcTrueValue(calcValue(sample));
  }

  /**
   * calcTrueValue.
   *
   * @param val a double
   * @param sample a {@link neqsim.statistics.parameterfitting.SampleValue} object
   * @return a double
   */
  public double calcTrueValue(double val, SampleValue sample) {
    return sample.getFunction().calcTrueValue(val);
  }

  /**
   * setFittingParameters.
   *
   * @param parameterVals an array of type double
   */
  public void setFittingParameters(double[] parameterVals) {
    for (int i = 0; i < sampleSet.getLength(); i++) {
      for (int k = 0; k < sampleSet.getSample(i).getFunction().getFittingParams().length; k++) {
        sampleSet.getSample(i).getFunction().setFittingParams(k, parameterVals[k]);
      }
    }
  }

  /**
   * setFittingParameter.
   *
   * @param parameterNumber a int
   * @param parameterVal a double
   */
  public void setFittingParameter(int parameterNumber, double parameterVal) {
    for (int i = 0; i < sampleSet.getLength(); i++) {
      sampleSet.getSample(i).getFunction().setFittingParams(parameterNumber, parameterVal);
    }
  }

  /**
   * getSample.
   *
   * @param i a int
   * @return a {@link neqsim.statistics.parameterfitting.SampleValue} object
   */
  public SampleValue getSample(int i) {
    return sampleSet.getSample(i);
  }

  /** {@inheritDoc} */
  @Override
  public SampleSet getSampleSet() {
    return sampleSet;
  }

  /**
   * calcChiSquare.
   *
   * @return a double
   */
  public double calcChiSquare() {
    calcVal = new double[sampleSet.getLength()];
    double chiSquare = 0;
    for (int i = 0; i < sampleSet.getLength(); i++) {
      calcVal[i] = this.calcValue(sampleSet.getSample(i));
      chiSquare += Math.pow(
          (sampleSet.getSample(i).getSampleValue() - calcVal[i]) / sampleSet.getSample(i).getStandardDeviation(), 2.0);
    }
    return chiSquare;
  }

  /**
   * calcAlphaMatrix.
   *
   * @return an array of type double
   */
  public double[][] calcAlphaMatrix() {
    double[][] alpha = new double[sampleSet.getSample(0).getFunction().getFittingParams().length][sampleSet.getSample(0)
        .getFunction().getFittingParams().length];
    for (int i = 0; i < alpha.length; i++) {
      for (int j = 0; j < alpha[0].length; j++) {
        alpha[i][j] = 0.0;
        for (int k = 0; k < sampleSet.getLength(); k++) {
          alpha[i][j] += (dyda[k][i] * dyda[k][j]) / Math.pow(sampleSet.getSample(k).getStandardDeviation(), 2.0);
        }
        if (i == j) {
          alpha[i][j] *= (1.0 + multiFactor);
        }
      }
    }
    return alpha;
  }

  /**
   * calcBetaMatrix.
   *
   * @return an array of type double
   */
  public double[] calcBetaMatrix() {
    double[] beta = new double[sampleSet.getSample(0).getFunction().getFittingParams().length];
    for (int i = 0; i < beta.length; i++) {
      beta[i] = 0.0;
      for (int j = 0; j < sampleSet.getLength(); j++) {
        beta[i] += (sampleSet.getSample(j).getSampleValue() - calcVal[j])
            / Math.pow(sampleSet.getSample(j).getStandardDeviation(), 2.0) * dyda[j][i];
      }
    }
    return beta;
  }

  /**
   * calcDerivatives.
   *
   * @return an array of type double
   */
  public double[][] calcDerivatives() {
    dyda = new double[sampleSet.getLength()][sampleSet.getSample(0).getFunction().getNumberOfFittingParams()];

    for (int i = 0; i < sampleSet.getLength(); i++) {
      for (int j = 0; j < sampleSet.getSample(0).getFunction().getNumberOfFittingParams(); j++) {
        dyda[i][j] = NumericalDerivative.calcDerivative(this, i, j);
      }
    }
    return dyda;
  }

  // public void calcParameterStandardDeviation(){
  // parameterStandardDeviation = new
  // double[sampleSet.getSample(0).getFunction().getNumberOfFittingParams()];
  // for(int
  // j=0;j<sampleSet.getSample(0).getFunction().getNumberOfFittingParams();j++){
  // parameterStandardDeviation[j] = 0.0;
  // for(int i=0;i<sampleSet.getLength();i++){
  // parameterStandardDeviation[j] += Math.pow(1.0/dyda[i][j],2.0)*Math.pow(
  // sampleSet.getSample(i).getStandardDeviation(),2.0);
  // }
  // parameterStandardDeviation[j] = Math.sqrt(parameterStandardDeviation[j]);
  // }
  // }
  /**
   * calcParameterStandardDeviation.
   */
  public void calcParameterStandardDeviation() {
    parameterStandardDeviation = new double[sampleSet.getSample(0).getFunction().getNumberOfFittingParams()];
    for (int j = 0; j < sampleSet.getSample(0).getFunction().getNumberOfFittingParams(); j++) {
      parameterStandardDeviation[j] = Math.sqrt(coVarianceMatrix[j][j]);
    }
  }

  /**
   * Calculates the confidence interval given by 95.4%. See Numerical Recepies in C. p. 697
   */
  public void calcParameterUncertainty() {
    parameterUncertainty = new double[sampleSet.getSample(0).getFunction().getNumberOfFittingParams()];
    for (int j = 0; j < sampleSet.getSample(0).getFunction().getNumberOfFittingParams(); j++) {
      parameterUncertainty[j] = Math.sqrt(4.0) * Math.sqrt(coVarianceMatrix[j][j]);
    }
  }

  /**
   * calcCoVarianceMatrix.
   */
  public void calcCoVarianceMatrix() {
    final double old = multiFactor;
    multiFactor = 0.0;
    alpha = calcAlphaMatrix();
    coVarianceMatrix = ALGEBRA.invert(alpha);
    multiFactor = old;
  }

  /**
   * calcCorrelationMatrix.
   */
  public void calcCorrelationMatrix() {
    int params = sampleSet.getSample(0).getFunction().getNumberOfFittingParams();
    parameterCorrelationMatrix = new double[params][params];
    for (int i = 0; i < params; i++) {
      for (int j = 0; j < params; j++) {
        parameterCorrelationMatrix[i][j] = coVarianceMatrix[i][j]
            / Math.sqrt(coVarianceMatrix[j][j] * coVarianceMatrix[i][i]);
      }
    }
  }

  /**
   * Returns a copy of the fitted-parameter covariance matrix.
   *
   * @return covariance matrix values, or null if it has not been calculated
   */
  public double[][] getCoVarianceMatrix() {
    return ArrayUtils.copyMatrixArray(coVarianceMatrix);
  }

  /**
   * Returns a copy of the fitted-parameter correlation matrix.
   *
   * @return correlation matrix values, or null if it has not been calculated
   */
  public double[][] getParameterCorrelationMatrix() {
    return ArrayUtils.copyMatrixArray(parameterCorrelationMatrix);
  }

  /** {@inheritDoc} */
  @Override
  public abstract void init();

  /** {@inheritDoc} */
  @Override
  public abstract void solve();

  /**
   * runMonteCarloSimulation.
   */
  public void runMonteCarloSimulation() {
    MonteCarloSimulation montCarlSim = new neqsim.statistics.montecarlosimulation.MonteCarloSimulation(this, 10);
    montCarlSim.runSimulation();
  }

  /** {@inheritDoc} */
  @Override
  public void runMonteCarloSimulation(int numRuns) {
    MonteCarloSimulation montCarlSim = new neqsim.statistics.montecarlosimulation.MonteCarloSimulation(this, numRuns);
    montCarlSim.runSimulation();
  }

  /**
   * Calculates fitting statistics and logs sample residuals at DEBUG level. Bias and mean absolute relative deviation
   * are percentages. The root mean square of the unscaled residuals is in the original observation units when all
   * samples measure the same quantity.
   */
  public void calcAbsDev() {
    setFittingParameters(sampleSet.getSample(0).getFunction().getFittingParams());
    xVal = new double[sampleSet.getSample(0).getDependentValues().length][sampleSet.getLength()];
    expVal = new double[sampleSet.getLength()];
    absDev = new double[sampleSet.getLength()];
    calcVal = new double[sampleSet.getLength()];

    double rmsDev = 0.0;
    double weightedSumSquares = 0.0;
    boolean debug = logger.isDebugEnabled();

    biasdev = 0.0;
    absStdDev = 0.0;

    for (int i = 0; i < sampleSet.getLength(); i++) {
      expVal[i] = this.calcTrueValue(sampleSet.getSample(i).getSampleValue(), sampleSet.getSample(i));
      calcVal[i] = this.calcTrueValue(sampleSet.getSample(i));
      double residual = calcVal[i] - expVal[i];
      double relativePercent = residual / expVal[i] * 100.0;
      weightedSumSquares += Math.pow(residual / sampleSet.getSample(i).getStandardDeviation(), 2.0);
      absDev[i] = Math.abs(relativePercent);
      absStdDev += absDev[i];
      biasdev += relativePercent;
      rmsDev += residual * residual;
      if (debug) {
        logger.debug("Sample {}: x={}, calculated={}, observed={}, absolute relative deviation={}%", i,
            xVal.length == 0 ? null : sampleSet.getSample(i).getDependentValue(0), calcVal[i], expVal[i], absDev[i]);
      }
      for (int j = 0; j < sampleSet.getSample(0).getDependentValues().length; j++) {
        xVal[j][i] = sampleSet.getSample(i).getDependentValue(j);
      }
    }
    absStdDev /= sampleSet.getLength();
    rmsDev = Math.sqrt(rmsDev / sampleSet.getLength());
    biasdev /= sampleSet.getLength();
    chiSquare = weightedSumSquares;

    if (debug) {
      logger.debug("Chi-square={}, relative bias={}%, mean absolute relative deviation={}%, RMS residual={}", chiSquare,
          biasdev, absStdDev, rmsDev);
    }
  }

  /**
   * displayValues.
   */
  @ExcludeFromJacocoGeneratedReport
  public void displayValues() {
    DecimalFormat nf = new DecimalFormat();
    nf.setMaximumFractionDigits(5);
    nf.applyPattern("#.#####E0");
    JDialog dialog = new JDialog(new JFrame(), "Results from Parameter Fitting");
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new FlowLayout());

    valTable = new String[sampleSet.getLength() + 10][sampleSet.getSample(0).getDependentValues().length + 7];
    valTable[0][0] = "";
    valTable[0][1] = "";
    valTable[0][2] = "";
    valTable[0][3] = "";
    StringBuffer buf = new StringBuffer();
    FieldPosition test = new FieldPosition(0);

    for (int j = 0; j < sampleSet.getLength(); j++) {
      valTable[j + 1][0] = "" + j;
      buf = new StringBuffer();
      valTable[j + 1][1] = nf.format(xVal[0][j], buf, test).toString();
      buf = new StringBuffer();
      valTable[j + 1][2] = nf.format(expVal[j], buf, test).toString();
      buf = new StringBuffer();
      valTable[j + 1][3] = nf.format(calcVal[j], buf, test).toString();
      buf = new StringBuffer();
      valTable[j + 1][4] = nf.format(absDev[j], buf, test).toString();
      buf = new StringBuffer();
      valTable[j + 1][5] = sampleSet.getSample(j).getReference();
      valTable[j + 1][6] = sampleSet.getSample(j).getDescription();
    }

    for (int j = 0; j < sampleSet.getLength(); j++) {
      for (int i = 0; i < sampleSet.getSample(j).getDependentValues().length; i++) {
        buf = new StringBuffer();
        valTable[j + 1][7 + i] = nf.format(sampleSet.getSample(j).getDependentValue(i), buf, test).toString();
      }
    }

    String[] names = {"point", "x", "expY", "calcY", "abs dev [%]", "reference", "description"};
    JTable Jtab = new JTable(valTable, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.pack();
    dialog.setVisible(true);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    DecimalFormat nf = new DecimalFormat();
    nf.setMaximumFractionDigits(5);
    nf.applyPattern("#.###E0");
    JDialog dialog = new JDialog(new JFrame(), "Results from Parameter Fitting");
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new FlowLayout());

    String[][] table = new String[15][5];
    table[0][0] = "";
    table[0][1] = "";
    table[0][2] = "";
    table[0][3] = "";
    StringBuffer buf = new StringBuffer();
    FieldPosition test = new FieldPosition(0);

    for (int j = 0; j < sampleSet.getSample(0).getFunction().getFittingParams().length; j++) {
      table[j + 1][0] = "parameter " + j;
      buf = new StringBuffer();
      table[j + 1][1] = nf.format(sampleSet.getSample(0).getFunction().getFittingParams()[j], buf, test).toString();
    }

    int numb = sampleSet.getSample(0).getFunction().getFittingParams().length;

    table[numb + 2][0] = "Number Of Data Points ";
    buf = new StringBuffer();
    nf.applyPattern("#");
    table[numb + 2][1] = nf.format(sampleSet.getLength(), buf, test).toString();

    table[numb + 3][0] = "Shi-Square ";
    buf = new StringBuffer();
    nf.applyPattern("#.###E0");
    table[numb + 3][1] = nf.format(chiSquare, buf, test).toString();
    table[numb + 4][0] = "Abs.rel.dev (%) ";
    buf = new StringBuffer();
    table[numb + 4][1] = nf.format(absStdDev, buf, test).toString();
    table[numb + 5][0] = "Bias.dev (%) ";
    buf = new StringBuffer();
    table[numb + 5][1] = nf.format(biasdev, buf, test).toString();

    String[] names = {"Parameter", "Value", "Standard deviation", "Uncertainty", "--"};
    JTable Jtab = new JTable(table, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.pack();
    dialog.setVisible(true);
  }

  /**
   * displayResultWithDeviation.
   */
  @ExcludeFromJacocoGeneratedReport
  public void displayResultWithDeviation() {
    DecimalFormat nf = new DecimalFormat();
    nf.setMaximumFractionDigits(5);
    nf.applyPattern("#.###E0");

    calcDeviation();
    JDialog dialog = new JDialog(new JFrame(), "Results from Parameter Fitting");
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new FlowLayout());

    String[][] table = new String[15][5];
    table[0][0] = "";
    table[0][1] = "";
    table[0][2] = "";
    table[0][3] = "";
    StringBuffer buf = new StringBuffer();
    FieldPosition test = new FieldPosition(0);

    for (int j = 0; j < sampleSet.getSample(0).getFunction().getFittingParams().length; j++) {
      table[j + 1][0] = "parameter " + j;
      buf = new StringBuffer();
      table[j + 1][1] = nf.format(sampleSet.getSample(0).getFunction().getFittingParams()[j], buf, test).toString();
      buf = new StringBuffer();
      table[j + 1][2] = nf.format(parameterStandardDeviation[j], buf, test).toString();
      buf = new StringBuffer();
      table[j + 1][3] = nf.format(parameterUncertainty[j], buf, test).toString();
      table[j + 1][4] = "[-]";
    }

    int numb = sampleSet.getSample(0).getFunction().getFittingParams().length;

    table[numb + 2][0] = "Number Of Data Points ";
    buf = new StringBuffer();
    nf.applyPattern("#");
    table[numb + 2][1] = nf.format(sampleSet.getLength(), buf, test).toString();

    table[numb + 3][0] = "Shi-Square ";
    buf = new StringBuffer();
    nf.applyPattern("#.###E0");
    table[numb + 3][1] = nf.format(chiSquare, buf, test).toString();
    table[numb + 4][0] = "Abs.rel.dev (%) ";
    buf = new StringBuffer();
    table[numb + 4][1] = nf.format(absStdDev, buf, test).toString();
    table[numb + 5][0] = "Bias.dev (%) ";
    buf = new StringBuffer();
    table[numb + 5][1] = nf.format(biasdev, buf, test).toString();
    table[numb + 6][0] = "Goodnes Of Fit (0-1)";
    buf = new StringBuffer();
    nf.applyPattern("#.###E0");
    table[numb + 6][1] = nf.format(incompleteGammaComplemented, buf, test).toString();

    String[] names = {"Parameter", "Value", "Standard deviation", "Uncertainty", "--"};
    JTable Jtab = new JTable(table, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.pack();
    dialog.setVisible(true);
    // SimpleMatrix te = parameterStdDevMatrix.copy();
    // te.display("Std. Deviation" ,5);
    // coVarianceMatrix.display("CoVariance",5);
    // parameterCorrelationMatrix.display("Correlation",5);
    displayMatrix(coVarianceMatrix, "CoVariance", 5);
    displayMatrix(parameterCorrelationMatrix, "Correlation", 5);
    // parameterUncertaintyMatrix.display("Param. uncertatnty",5);
  }

  /**
   * displayMatrix.
   *
   * @param matrix matrix values to display
   * @param name a {@link java.lang.String} object
   * @param d a int
   */
  @ExcludeFromJacocoGeneratedReport
  public void displayMatrix(double[][] matrix, String name, int d) {
    displayMatrix(new SimpleMatrix(matrix), name, d);
  }

  /**
   * Displays primitive matrix values in a table.
   *
   * @param matrix matrix values to display
   * @param name table title
   * @param d maximum number of fractional digits
   */
  @ExcludeFromJacocoGeneratedReport
  private void displayMatrixValues(double[][] matrix, String name, int d) {
    int m = matrix.length;
    int n = matrix[0].length;
    DecimalFormat form = new DecimalFormat();
    form.setMinimumIntegerDigits(1);
    form.setMaximumFractionDigits(d);
    form.setMinimumFractionDigits(d);
    form.setGroupingUsed(false);
    form.applyPattern("#.##E0");
    FieldPosition test = new FieldPosition(0);

    String[] names = new String[m];
    String[][] X = new String[m][n];
    for (int i = 0; i < m; i++) {
      names[i] = name + " " + i;
      for (int j = 0; j < n; j++) {
        StringBuffer buf = new StringBuffer();
        X[i][j] = form.format(matrix[i][j], buf, test).toString();
      }
    }

    JDialog dialog = new JDialog(new JFrame(), name);
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new FlowLayout());
    JTable Jtab = new JTable(X, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.pack();
    dialog.setVisible(true);
  }

  /**
   * Displays a legacy matrix through the array-based implementation.
   *
   * @param matrix matrix values to display
   * @param name table title
   * @param d maximum number of fractional digits
   * @deprecated Use {@link #displayMatrix(double[][], String, int)}.
   */
  @Deprecated
  @ExcludeFromJacocoGeneratedReport
  public void displayMatrix(SimpleMatrix matrix, String name, int d) {
    displayMatrixValues(EjmlMatrixUtils.toArray(matrix), name, d);
  }

  /**
   * calcDeviation.
   */
  public void calcDeviation() {
    setFittingParameters(sampleSet.getSample(0).getFunction().getFittingParams());
    init();

    logger.debug("Calculating covariance matrix");

    calcCoVarianceMatrix();
    // coVarianceMatrix.print(2,10);

    logger.debug("Calculating parameter uncertainty");
    calcParameterUncertainty();
    // parameterUncertaintyMatrix = new SimpleMatrix(parameterUncertainty,1);
    // parameterUncertaintyMatrix.print(2,10);

    logger.debug("Calculating parameter standard deviation");
    calcParameterStandardDeviation();
    // parameterStdDevMatrix = new SimpleMatrix(parameterStandardDeviation,1);
    // parameterStdDevMatrix.print(2,10);
    calcCorrelationMatrix();

    incompleteGammaComplemented = org.apache.commons.math3.special.Gamma.regularizedGammaQ(
        (sampleSet.getLength() - sampleSet.getSample(0).getFunction().getFittingParams().length) / 2.0,
        0.5 * chiSquare);
  }

  /** {@inheritDoc} */
  @Override
  public void writeToTextFile(String name) {
    neqsim.datapresentation.filehandling.TextFile tempfile = new neqsim.datapresentation.filehandling.TextFile();
    tempfile.setOutputFileName(name);
    tempfile.setValues(valTable);
    tempfile.createFile();
  }

  /**
   * displaySimple.
   */
  @ExcludeFromJacocoGeneratedReport
  public void displaySimple() {
    calcAbsDev();
    try {
      // displayGraph();
    } catch (Exception ex) {
      System.out.println("could not display graph");
      logger.error(ex.getMessage(), ex);
    }
    try {
      displayResult();
    } catch (Exception ex) {
      System.out.println("could not display graph");
      logger.error(ex.getMessage(), ex);
    }
    try {
      displayValues();
    } catch (Exception ex) {
      System.out.println("could not display graph");
      logger.error(ex.getMessage(), ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayCurveFit() {
    calcAbsDev();
    try {
      // displayGraph();
    } catch (Exception ex) {
      System.out.println("could not display graph");
      logger.error(ex.getMessage(), ex);
    }
    try {
      displayResult();
    } catch (Exception ex) {
      System.out.println("could not display graph");
      logger.error(ex.getMessage(), ex);
    }
    try {
      displayValues();
    } catch (Exception ex) {
      System.out.println("could not display graph");
      logger.error(ex.getMessage(), ex);
    }
    try {
      displayResultWithDeviation();
    } catch (Exception ex) {
      System.out.println("could not calc deviation");
      logger.error(ex.getMessage(), ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  public int getNumberOfTuningParameters() {
    return numberOfTuningParameters;
  }

  /** {@inheritDoc} */
  @Override
  public void setNumberOfTuningParameters(int numberOfTuningParameters) {
    this.numberOfTuningParameters = numberOfTuningParameters;
  }
}
