package neqsim.process.chemistry.flocculation;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.simple.SimpleMatrix;
import neqsim.process.chemistry.flocculation.FlocculantResponseModel.CalibrationStatus;
import neqsim.process.chemistry.flocculation.FlocculantResponseParameters.Parameter;

/**
 * Fits a {@link FlocculantResponseModel} to bottle tests and validates it against independent held-out tests.
 *
 * <p>
 * The calibrator is strict about evidence, because a fitted curve without it would look like physics and be a guess:
 * </p>
 * <ul>
 * <li>the product identity has to be complete;</li>
 * <li>every parameter is either fitted or fixed to a value the user states, there are no default values;</li>
 * <li>the training data need at least three different doses and two more points than fitted parameters;</li>
 * <li>a pH or salinity coefficient can only be fitted when the training data vary that quantity;</li>
 * <li>held-out points have to come from campaigns that are not in the training data, and the acceptance criteria have
 * to be stated before the validation runs.</li>
 * </ul>
 *
 * <p>
 * The fit minimises the squared error of the residual fraction (outlet over inlet concentration) with a bounded
 * Levenberg-Marquardt search from several starting points.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class FlocculantResponseCalibrator {
  /** Logger of the class. */
  private static final Logger logger = LogManager.getLogger(FlocculantResponseCalibrator.class);

  /** Smallest number of held-out points for a validation. */
  private static final int MINIMUM_HOLDOUT_POINTS = 3;

  /** Product the bottle tests were run with. */
  private final FlocculantProduct product;

  /** Bottle-test points used for the fit. */
  private final List<BottleTestRecord> training = new ArrayList<BottleTestRecord>();

  /** Bottle-test points used for validation only. */
  private final List<BottleTestRecord> holdout = new ArrayList<BottleTestRecord>();

  /** Parameters that are fitted. */
  private final Set<Parameter> fitted = new LinkedHashSet<Parameter>();

  /** Parameters that are fixed, with their stated values. */
  private final Map<Parameter, Double> fixed = new EnumMap<Parameter, Double>(Parameter.class);

  /** Acceptance limit on the held-out root mean square error of the residual fraction. */
  private double acceptanceMaxRmse = Double.NaN;

  /** Acceptance limit on the magnitude of the held-out bias of the residual fraction. */
  private double acceptanceMaxAbsBias = Double.NaN;

  /** Number of starting points of the search. */
  private int numberOfStarts = 24;

  /** Seed of the random starting points. */
  private long randomSeed = 20260101L;

  /**
   * Creates a calibrator for a product.
   *
   * @param product product the bottle tests were run with
   * @throws IllegalArgumentException if the product is null
   */
  public FlocculantResponseCalibrator(FlocculantProduct product) {
    if (product == null) {
      throw new IllegalArgumentException("A calibration needs a product");
    }
    this.product = product;
  }

  /**
   * Adds a bottle-test point to the training data.
   *
   * @param record bottle-test point
   * @return this calibrator
   */
  public FlocculantResponseCalibrator addTrainingRecord(BottleTestRecord record) {
    training.add(record);
    return this;
  }

  /**
   * Adds a bottle-test point to the held-out validation data.
   *
   * @param record bottle-test point from a campaign that is not part of the training data
   * @return this calibrator
   */
  public FlocculantResponseCalibrator addHoldoutRecord(BottleTestRecord record) {
    holdout.add(record);
    return this;
  }

  /**
   * Marks parameters to be fitted to the training data.
   *
   * @param parameters parameters to fit
   * @return this calibrator
   */
  public FlocculantResponseCalibrator fit(Parameter... parameters) {
    for (Parameter parameter : parameters) {
      fitted.add(parameter);
      fixed.remove(parameter);
    }
    return this;
  }

  /**
   * Fixes a parameter to a stated value.
   *
   * @param parameter parameter to fix
   * @param value value of the parameter; the caller is responsible for its source
   * @return this calibrator
   */
  public FlocculantResponseCalibrator fix(Parameter parameter, double value) {
    new FlocculantResponseParameters().set(parameter, value);
    fixed.put(parameter, Double.valueOf(value));
    fitted.remove(parameter);
    return this;
  }

  /**
   * States the acceptance criteria of the held-out validation.
   *
   * @param maxRmse largest accepted root mean square error of the residual fraction, larger than 0
   * @param maxAbsBias largest accepted magnitude of the mean error of the residual fraction, larger than 0
   * @return this calibrator
   * @throws IllegalArgumentException if a limit is not finite and positive
   */
  public FlocculantResponseCalibrator setAcceptanceCriteria(double maxRmse, double maxAbsBias) {
    if (!Double.isFinite(maxRmse) || !Double.isFinite(maxAbsBias) || !(maxRmse > 0.0) || !(maxAbsBias > 0.0)) {
      throw new IllegalArgumentException("Acceptance limits must be finite and larger than 0");
    }
    this.acceptanceMaxRmse = maxRmse;
    this.acceptanceMaxAbsBias = maxAbsBias;
    return this;
  }

  /**
   * Sets the number of starting points of the search.
   *
   * @param starts number of starting points, at least 1
   * @return this calibrator
   * @throws IllegalArgumentException if the number is smaller than 1
   */
  public FlocculantResponseCalibrator setNumberOfStarts(int starts) {
    if (starts < 1) {
      throw new IllegalArgumentException("Number of starts must be at least 1");
    }
    this.numberOfStarts = starts;
    return this;
  }

  /**
   * Sets the seed of the random starting points.
   *
   * @param seed random seed
   * @return this calibrator
   */
  public FlocculantResponseCalibrator setRandomSeed(long seed) {
    this.randomSeed = seed;
    return this;
  }

  /**
   * Fits the model to the training data and validates it against the held-out data.
   *
   * @return calibrated model; its status says whether it was validated
   * @throws IllegalStateException if the product identity, the parameter selection or the data do not support a
   * calibration
   */
  public FlocculantResponseModel calibrate() {
    checkEvidence();
    Parameter[] fit = fitted.toArray(new Parameter[0]);
    FlocculantCalibrationReport report = new FlocculantCalibrationReport();
    report.productIdentity = product.getIdentityKey();
    report.trainingPoints = training.size();
    report.holdoutPoints = holdout.size();
    report.trainingCampaigns.addAll(campaigns(training));
    report.holdoutCampaigns.addAll(campaigns(holdout));
    report.acceptanceMaxRmse = acceptanceMaxRmse;
    report.acceptanceMaxAbsBias = acceptanceMaxAbsBias;

    FlocculantResponseParameters base = new FlocculantResponseParameters();
    for (Map.Entry<Parameter, Double> entry : fixed.entrySet()) {
      base.set(entry.getKey(), entry.getValue().doubleValue());
      report.fixedValues.put(entry.getKey().name(), entry.getValue());
    }
    double phSum = 0.0;
    double logSalinitySum = 0.0;
    for (BottleTestRecord record : training) {
      phSum += record.getConditions().getPH();
      logSalinitySum += Math.log(record.getConditions().getSalinityMgL());
    }
    base.setReferenceWaterChemistry(phSum / training.size(), Math.exp(logSalinitySum / training.size()));

    Random random = new Random(randomSeed);
    double bestSse = Double.POSITIVE_INFINITY;
    double[] bestUnknowns = null;
    for (int start = 0; start < numberOfStarts; start++) {
      double[] initial = new double[fit.length];
      for (int i = 0; i < fit.length; i++) {
        double position = start == 0 ? 0.5 : 0.05 + 0.9 * random.nextDouble();
        initial[i] = Math.log(position / (1.0 - position));
      }
      double[] unknowns = levenbergMarquardt(initial, fit, base);
      double sse = sumOfSquares(residuals(toParameters(unknowns, fit, base), training));
      if (sse < bestSse) {
        bestSse = sse;
        bestUnknowns = unknowns;
      }
    }
    if (bestUnknowns == null || Double.isInfinite(bestSse)) {
      throw new IllegalStateException("The flocculant response fit did not produce a finite result");
    }
    FlocculantResponseParameters parameters = toParameters(bestUnknowns, fit, base);

    int degreesOfFreedom = training.size() - fit.length;
    report.trainingRmse = Math.sqrt(bestSse / training.size());
    report.trainingResidualStd = Math.sqrt(bestSse / degreesOfFreedom);
    double[][] covariance = covariance(parameters, fit, bestSse / degreesOfFreedom, report);
    for (int i = 0; i < fit.length; i++) {
      double value = parameters.get(fit[i]);
      double standardError = covariance == null ? Double.NaN : Math.sqrt(covariance[i][i]);
      report.fittedValues.put(fit[i].name(), Double.valueOf(value));
      report.standardErrors.put(fit[i].name(), Double.valueOf(standardError));
      double range = fit[i].getUpperBound() - fit[i].getLowerBound();
      boolean poor = Double.isNaN(standardError)
          || (fit[i].isLogScale() ? standardError > value : standardError > 0.25 * range);
      if (poor && !report.poorlyIdentified.contains(fit[i].name())) {
        report.poorlyIdentified.add(fit[i].name());
      }
      double position = 1.0 / (1.0 + Math.exp(-bestUnknowns[i]));
      if (position < 0.01 || position > 0.99) {
        report.warnings.add(fit[i].name() + " ended at the edge of its physical search range.");
      }
    }
    if (!report.poorlyIdentified.isEmpty()) {
      report.warnings.add("The training data do not determine " + report.poorlyIdentified
          + " well. Fix them to a stated value or add tests that vary the governing input.");
    }

    Map<String, double[]> envelope = envelope(training);
    CalibrationStatus status = CalibrationStatus.CALIBRATED_UNVALIDATED;
    double bandStd = report.trainingResidualStd;
    if (!holdout.isEmpty()) {
      status = validate(parameters, envelope, report);
      bandStd = Math.max(bandStd, report.holdoutRmse);
    } else {
      report.warnings.add("No held-out bottle tests were given; the model is fitted but not validated.");
    }
    report.status = status;

    FlocculantResponseModel model = new FlocculantResponseModel(product);
    model.applyCalibration(parameters, fit, covariance, bandStd, envelope, status, report);
    logger.info("Flocculant response calibration of {} finished with status {}, training RMSE {}",
        product.getIdentityKey(), status, report.trainingRmse);
    return model;
  }

  /**
   * Checks that the product identity, the parameter selection and the data support a calibration.
   *
   * @throws IllegalStateException if a requirement is not met
   */
  private void checkEvidence() {
    if (!product.isIdentityComplete()) {
      throw new IllegalStateException("Product identity is incomplete, missing " + product.getMissingIdentityFields()
          + ". A calibration without a confirmed product identity cannot be assigned to a product.");
    }
    List<String> undecided = new ArrayList<String>();
    for (Parameter parameter : Parameter.values()) {
      if (!fitted.contains(parameter) && !fixed.containsKey(parameter)) {
        undecided.add(parameter.name());
      }
    }
    if (!undecided.isEmpty()) {
      throw new IllegalStateException("Parameters " + undecided
          + " are neither fitted nor fixed. Use fit(...) or fix(parameter, value); there are no default values.");
    }
    if (fitted.isEmpty()) {
      throw new IllegalStateException("At least one parameter has to be fitted");
    }
    if (training.size() < fitted.size() + 2) {
      throw new IllegalStateException("Fitting " + fitted.size() + " parameters needs at least " + (fitted.size() + 2)
          + " training points, got " + training.size());
    }
    Set<Double> doses = new TreeSet<Double>();
    TreeSet<Double> phValues = new TreeSet<Double>();
    TreeSet<Double> salinities = new TreeSet<Double>();
    for (BottleTestRecord record : training) {
      doses.add(Double.valueOf(roundSignificant(product.toActiveDoseMgL(record.getProductDose(), record.getDoseBasis(),
          record.getConditions().getWaterDensityKgM3()))));
      phValues.add(Double.valueOf(roundSignificant(record.getConditions().getPH())));
      salinities.add(Double.valueOf(roundSignificant(record.getConditions().getSalinityMgL())));
    }
    if (doses.size() < 3) {
      throw new IllegalStateException(
          "A dose response needs at least 3 different doses in the training data, got " + doses.size());
    }
    if (fitted.contains(Parameter.PH_SENSITIVITY)) {
      double range = phValues.last().doubleValue() - phValues.first().doubleValue();
      if (phValues.size() < 3 || range < 0.5) {
        throw new IllegalStateException("PH_SENSITIVITY cannot be fitted: the training data need at least 3 different "
            + "pH values spanning 0.5 pH units. Fix it to 0 to keep the model to the tested pH.");
      }
    }
    if (fitted.contains(Parameter.SALINITY_SENSITIVITY)) {
      double ratio = salinities.last().doubleValue() / salinities.first().doubleValue();
      if (salinities.size() < 3 || ratio < 1.5) {
        throw new IllegalStateException("SALINITY_SENSITIVITY cannot be fitted: the training data need at least 3 "
            + "different salinities spanning a factor 1.5. Fix it to 0 to keep the model to the tested salinity.");
      }
    }
    if (!holdout.isEmpty()) {
      if (Double.isNaN(acceptanceMaxRmse) || Double.isNaN(acceptanceMaxAbsBias)) {
        throw new IllegalStateException(
            "State the acceptance criteria with setAcceptanceCriteria(...) before a held-out validation");
      }
      if (holdout.size() < MINIMUM_HOLDOUT_POINTS) {
        throw new IllegalStateException(
            "A held-out validation needs at least " + MINIMUM_HOLDOUT_POINTS + " points, got " + holdout.size());
      }
      Set<String> shared = new LinkedHashSet<String>(campaigns(holdout));
      shared.retainAll(campaigns(training));
      if (!shared.isEmpty()) {
        throw new IllegalStateException("Held-out data are not independent: campaigns " + shared
            + " are also in the training data. Hold out complete campaigns.");
      }
    }
  }

  /**
   * Validates fitted parameters against the held-out data and fills the report.
   *
   * @param parameters fitted parameters
   * @param envelope range of each input in the training data
   * @param report report that receives the validation metrics
   * @return calibration status after validation
   */
  private CalibrationStatus validate(FlocculantResponseParameters parameters, Map<String, double[]> envelope,
      FlocculantCalibrationReport report) {
    double[] errors = residuals(parameters, holdout);
    double sum = 0.0;
    double sumSquares = 0.0;
    double sumSquaresMgL = 0.0;
    double maxAbs = 0.0;
    int outside = 0;
    for (int i = 0; i < errors.length; i++) {
      BottleTestRecord record = holdout.get(i);
      sum += errors[i];
      sumSquares += errors[i] * errors[i];
      double errorMgL = errors[i] * record.getConditions().getInletConcentrationMgL();
      sumSquaresMgL += errorMgL * errorMgL;
      maxAbs = Math.max(maxAbs, Math.abs(errors[i]));
      if (!FlocculantResponseModel.outsideEnvelope(envelope, FlocculantResponseModel.envelopeVariables(product,
          record.getConditions(), record.getProductDose(), record.getDoseBasis())).isEmpty()) {
        outside++;
      }
    }
    report.holdoutRmse = Math.sqrt(sumSquares / errors.length);
    report.holdoutBias = sum / errors.length;
    report.holdoutMaxAbsError = maxAbs;
    report.holdoutRmseMgL = Math.sqrt(sumSquaresMgL / errors.length);
    report.holdoutPointsOutsideEnvelope = outside;
    if (outside > 0) {
      report.warnings.add(outside + " held-out points lie outside the range of the training data.");
    }
    boolean accepted = report.holdoutRmse <= acceptanceMaxRmse && Math.abs(report.holdoutBias) <= acceptanceMaxAbsBias;
    if (!accepted) {
      report.warnings.add("Held-out validation failed: RMSE " + report.holdoutRmse + " (limit " + acceptanceMaxRmse
          + "), bias " + report.holdoutBias + " (limit " + acceptanceMaxAbsBias + ").");
    }
    return accepted ? CalibrationStatus.VALIDATED : CalibrationStatus.VALIDATION_FAILED;
  }

  /**
   * Runs a Levenberg-Marquardt search in the unbounded search variables.
   *
   * @param initial starting point in the search variables
   * @param fit parameters that are fitted
   * @param base parameter set with the fixed values and the reference water chemistry
   * @return search variables at the minimum found
   */
  private double[] levenbergMarquardt(double[] initial, Parameter[] fit, FlocculantResponseParameters base) {
    int count = fit.length;
    double[] unknowns = initial.clone();
    double[] residual = residuals(toParameters(unknowns, fit, base), training);
    double sse = sumOfSquares(residual);
    double damping = 1.0e-2;
    for (int iteration = 0; iteration < 200; iteration++) {
      double[][] jacobian = jacobian(unknowns, fit, base);
      double[][] normal = new double[count][count];
      double[] gradient = new double[count];
      for (int row = 0; row < residual.length; row++) {
        for (int i = 0; i < count; i++) {
          gradient[i] += jacobian[row][i] * residual[row];
          for (int j = 0; j < count; j++) {
            normal[i][j] += jacobian[row][i] * jacobian[row][j];
          }
        }
      }
      boolean improved = false;
      double previousSse = sse;
      for (int attempt = 0; attempt < 14 && !improved; attempt++) {
        double[] step = solveDamped(normal, gradient, damping);
        if (step != null) {
          double[] candidate = new double[count];
          for (int i = 0; i < count; i++) {
            candidate[i] = Math.max(-12.0, Math.min(12.0, unknowns[i] + step[i]));
          }
          double[] candidateResidual = residuals(toParameters(candidate, fit, base), training);
          double candidateSse = sumOfSquares(candidateResidual);
          if (candidateSse < sse) {
            unknowns = candidate;
            residual = candidateResidual;
            sse = candidateSse;
            damping = Math.max(damping / 5.0, 1.0e-12);
            improved = true;
          }
        }
        if (!improved) {
          damping *= 5.0;
        }
      }
      if (!improved || previousSse - sse <= 1.0e-14 * (1.0 + previousSse)) {
        break;
      }
    }
    return unknowns;
  }

  /**
   * Solves the damped normal equations of one Levenberg-Marquardt step.
   *
   * @param normal Jacobian transposed times Jacobian
   * @param gradient Jacobian transposed times residual
   * @param damping damping factor
   * @return step in the search variables, or null when the system could not be solved
   */
  private static double[] solveDamped(double[][] normal, double[] gradient, double damping) {
    int count = gradient.length;
    SimpleMatrix matrix = new SimpleMatrix(count, count);
    SimpleMatrix rhs = new SimpleMatrix(count, 1);
    for (int i = 0; i < count; i++) {
      for (int j = 0; j < count; j++) {
        matrix.set(i, j, normal[i][j]);
      }
      matrix.set(i, i, normal[i][i] * (1.0 + damping) + 1.0e-12);
      rhs.set(i, 0, -gradient[i]);
    }
    double[] step = new double[count];
    try {
      SimpleMatrix solution = matrix.solve(rhs);
      for (int i = 0; i < count; i++) {
        step[i] = solution.get(i, 0);
        if (Double.isNaN(step[i]) || Double.isInfinite(step[i])) {
          return null;
        }
      }
    } catch (RuntimeException ex) {
      return null;
    }
    return step;
  }

  /**
   * Calculates the Jacobian of the training residuals with respect to the search variables.
   *
   * @param unknowns search variables
   * @param fit parameters that are fitted
   * @param base parameter set with the fixed values and the reference water chemistry
   * @return Jacobian with one row per training point and one column per fitted parameter
   */
  private double[][] jacobian(double[] unknowns, Parameter[] fit, FlocculantResponseParameters base) {
    double[][] jacobian = new double[training.size()][fit.length];
    double step = 1.0e-5;
    for (int i = 0; i < fit.length; i++) {
      double[] upper = unknowns.clone();
      double[] lower = unknowns.clone();
      upper[i] += step;
      lower[i] -= step;
      double[] residualUpper = residuals(toParameters(upper, fit, base), training);
      double[] residualLower = residuals(toParameters(lower, fit, base), training);
      for (int row = 0; row < training.size(); row++) {
        jacobian[row][i] = (residualUpper[row] - residualLower[row]) / (2.0 * step);
      }
    }
    return jacobian;
  }

  /**
   * Estimates the covariance of the fitted parameters from the linearised model.
   *
   * @param parameters fitted parameters
   * @param fit parameters that are fitted
   * @param residualVariance variance of the training residuals
   * @param report report that receives warnings and parameters without influence
   * @return covariance matrix, or null when the parameters are not jointly determined by the data
   */
  private double[][] covariance(FlocculantResponseParameters parameters, Parameter[] fit, double residualVariance,
      FlocculantCalibrationReport report) {
    int count = fit.length;
    double[][] sensitivity = new double[training.size()][count];
    double[] scale = new double[count];
    for (int i = 0; i < count; i++) {
      double sumSquares = 0.0;
      for (int row = 0; row < training.size(); row++) {
        BottleTestRecord record = training.get(row);
        sensitivity[row][i] = FlocculantResponseModel.residualDerivative(product, parameters, fit[i],
            record.getConditions(), record.getProductDose(), record.getDoseBasis());
        sumSquares += sensitivity[row][i] * sensitivity[row][i];
      }
      scale[i] = Math.sqrt(sumSquares);
      if (!(scale[i] > 0.0)) {
        report.poorlyIdentified.add(fit[i].name());
        report.warnings.add(fit[i].name() + " has no influence on the training points and cannot be fitted to them.");
        return null;
      }
    }
    SimpleMatrix normal = new SimpleMatrix(count, count);
    for (int i = 0; i < count; i++) {
      for (int j = 0; j < count; j++) {
        double sum = 0.0;
        for (int row = 0; row < training.size(); row++) {
          sum += sensitivity[row][i] * sensitivity[row][j];
        }
        normal.set(i, j, sum / (scale[i] * scale[j]));
      }
    }
    double[][] covariance = new double[count][count];
    try {
      if (normal.conditionP2() > 1.0e10) {
        report.warnings.add("Fitted parameters are strongly correlated; their covariance could not be estimated.");
        return null;
      }
      SimpleMatrix inverse = normal.invert();
      for (int i = 0; i < count; i++) {
        for (int j = 0; j < count; j++) {
          covariance[i][j] = residualVariance * inverse.get(i, j) / (scale[i] * scale[j]);
          if (Double.isNaN(covariance[i][j]) || Double.isInfinite(covariance[i][j])) {
            report.warnings.add("Parameter covariance is not finite.");
            return null;
          }
        }
      }
    } catch (RuntimeException ex) {
      report.warnings.add("Parameter covariance could not be estimated: " + ex.getMessage());
      return null;
    }
    return covariance;
  }

  /**
   * Calculates prediction minus measurement of the residual fraction for a list of records.
   *
   * @param parameters parameter set to evaluate
   * @param records bottle-test points
   * @return error of the residual fraction for each record
   */
  private double[] residuals(FlocculantResponseParameters parameters, List<BottleTestRecord> records) {
    double[] residual = new double[records.size()];
    for (int i = 0; i < records.size(); i++) {
      BottleTestRecord record = records.get(i);
      residual[i] = FlocculantResponseModel
          .evaluate(product, parameters, record.getConditions(), record.getProductDose(), record.getDoseBasis())
          .getResidualFraction() - record.getMeasuredResidualFraction();
    }
    return residual;
  }

  /**
   * Maps unbounded search variables to physical parameter values inside their search ranges.
   *
   * @param unknowns search variables
   * @param fit parameters that are fitted
   * @param base parameter set with the fixed values and the reference water chemistry
   * @return complete parameter set
   */
  private static FlocculantResponseParameters toParameters(double[] unknowns, Parameter[] fit,
      FlocculantResponseParameters base) {
    FlocculantResponseParameters parameters = new FlocculantResponseParameters(base);
    for (int i = 0; i < fit.length; i++) {
      double position = 1.0 / (1.0 + Math.exp(-unknowns[i]));
      double low = fit[i].getLowerBound();
      double high = fit[i].getUpperBound();
      double value;
      if (fit[i].isLogScale()) {
        value = Math.exp(Math.log(low) + position * (Math.log(high) - Math.log(low)));
      } else {
        value = low + position * (high - low);
      }
      parameters.set(fit[i], value);
    }
    return parameters;
  }

  /**
   * Determines the range of each input in a list of records.
   *
   * @param records bottle-test points
   * @return map from input name to a two element array with minimum and maximum
   */
  private Map<String, double[]> envelope(List<BottleTestRecord> records) {
    Map<String, double[]> envelope = new LinkedHashMap<String, double[]>();
    for (BottleTestRecord record : records) {
      Map<String, Double> variables = FlocculantResponseModel.envelopeVariables(product, record.getConditions(),
          record.getProductDose(), record.getDoseBasis());
      for (Map.Entry<String, Double> entry : variables.entrySet()) {
        double value = entry.getValue().doubleValue();
        double[] range = envelope.get(entry.getKey());
        if (range == null) {
          envelope.put(entry.getKey(), new double[] {value, value});
        } else {
          range[0] = Math.min(range[0], value);
          range[1] = Math.max(range[1], value);
        }
      }
    }
    return envelope;
  }

  /**
   * Collects the campaign identifiers of a list of records.
   *
   * @param records bottle-test points
   * @return campaign identifiers in order of first appearance
   */
  private static Set<String> campaigns(List<BottleTestRecord> records) {
    Set<String> campaigns = new LinkedHashSet<String>();
    for (BottleTestRecord record : records) {
      campaigns.add(record.getCampaignId());
    }
    return campaigns;
  }

  /**
   * Sums the squares of a vector.
   *
   * @param values vector
   * @return sum of squares, infinite when a value is not finite
   */
  private static double sumOfSquares(double[] values) {
    double sum = 0.0;
    for (double value : values) {
      if (Double.isNaN(value) || Double.isInfinite(value)) {
        return Double.POSITIVE_INFINITY;
      }
      sum += value * value;
    }
    return sum;
  }

  /**
   * Rounds a value to nine significant digits so that repeated settings count as one distinct value.
   *
   * @param value value to round
   * @return rounded value
   */
  private static double roundSignificant(double value) {
    if (value == 0.0) {
      return 0.0;
    }
    double magnitude = Math.pow(10.0, 8 - Math.floor(Math.log10(Math.abs(value))));
    return Math.round(value * magnitude) / magnitude;
  }
}
