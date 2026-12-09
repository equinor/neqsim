package neqsim.process.chemistry.flocculation;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.GsonBuilder;
import neqsim.process.chemistry.flocculation.FlocculantProduct.DoseBasis;
import neqsim.process.chemistry.flocculation.FlocculantResponseParameters.Parameter;
import neqsim.process.chemistry.flocculation.FlocculationConditions.SettlingRegime;

/**
 * Product-calibrated response model for a polymeric flocculant in produced or process water.
 *
 * <p>
 * The model chains five steps, each with a physical meaning:
 * </p>
 * <ol>
 * <li><strong>Active dose.</strong> The product dose is converted to active ingredient per litre and divided by the
 * particle surface area to give a surface dose in mg/m2.</li>
 * <li><strong>Coverage.</strong> The covered surface fraction is theta = D / (D + D_opt), with D the surface dose and
 * D_opt the dose at half coverage. D_opt can shift with pH and salinity through two empirical coefficients.</li>
 * <li><strong>Collision efficiency.</strong> Bridging needs covered and bare surface, so the efficiency follows the La
 * Mer and Healy form 4 theta (1 - theta), which is highest at half coverage and falls again on overdosing.</li>
 * <li><strong>Flocculation with break-up.</strong> Primary particles disappear by shear collisions at the Smoluchowski
 * rate (4/pi) alpha phi G and are released again by floc break-up at a rate K_B G^2 (Argaman and Kaufman).</li>
 * <li><strong>Separation.</strong> Flocs have a shear-limited size and a fractal density. Flocs and remaining primary
 * particles settle or rise at their Stokes velocity during the available time over the available depth.</li>
 * </ol>
 *
 * <p>
 * A model cannot predict until it has been calibrated to bottle tests of the actual product by
 * {@link FlocculantResponseCalibrator}. There are no built-in parameters for any product. Every prediction states the
 * calibration status and whether the inputs lie inside the range of the calibration data. The model is decision
 * support: a qualified engineer has to review the source data and the validation before a result is used for an
 * operational, allocation or environmental decision.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class FlocculantResponseModel implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Standard acceleration of gravity in m/s2. */
  private static final double GRAVITY = 9.80665;

  /** Standard normal quantile of the 90th percentile. */
  private static final double Z90 = 1.2815515655446004;

  /** Number of size classes used to integrate over the particle size distribution. */
  private static final int SIZE_CLASSES = 41;

  /**
   * Calibration status of a model.
   */
  public enum CalibrationStatus {
    /** No calibration has been applied; the model refuses to predict. */
    UNCALIBRATED,
    /** Fitted to bottle tests, but not checked against independent held-out tests. */
    CALIBRATED_UNVALIDATED,
    /** Fitted and within the stated acceptance criteria on independent held-out tests. */
    VALIDATED,
    /** Fitted, but outside the stated acceptance criteria on independent held-out tests. */
    VALIDATION_FAILED;
  }

  /** Product the model belongs to. */
  private final FlocculantProduct product;

  /** Calibrated parameters, null until a calibration has been applied. */
  private FlocculantResponseParameters parameters;

  /** Calibration status. */
  private CalibrationStatus status = CalibrationStatus.UNCALIBRATED;

  /** Parameters that were fitted, in the order of the covariance matrix. */
  private Parameter[] fittedParameters = new Parameter[0];

  /** Covariance of the fitted parameters, null when it could not be estimated. */
  private double[][] parameterCovariance;

  /** Standard deviation of the residual fraction used for the prediction band. */
  private double residualStd = Double.NaN;

  /** Range of each input in the training data: name to minimum and maximum. */
  private Map<String, double[]> envelope = new LinkedHashMap<String, double[]>();

  /** Report of the calibration that configured the model. */
  private FlocculantCalibrationReport calibrationReport;

  /**
   * Creates an uncalibrated model for a product.
   *
   * @param product product the model belongs to
   * @throws IllegalArgumentException if the product is null
   */
  public FlocculantResponseModel(FlocculantProduct product) {
    if (product == null) {
      throw new IllegalArgumentException("A flocculant response model needs a product");
    }
    this.product = product;
  }

  /**
   * Evaluates the response equations for a stated parameter set.
   *
   * <p>
   * This is the bare set of equations, for parameter studies and for the calibrator. The result carries no calibration
   * status. Use {@link #predict(FlocculationConditions, double, DoseBasis)} for a qualified prediction.
   * </p>
   *
   * @param product product that is dosed
   * @param parameters complete parameter set
   * @param conditions complete test or operating conditions
   * @param productDose dosed amount of product as delivered, in the unit of {@code basis}
   * @param basis basis of the product dose
   * @return mechanistic breakdown of the response
   * @throws IllegalStateException if the parameters or the conditions are incomplete
   */
  public static FlocculationResult evaluate(FlocculantProduct product, FlocculantResponseParameters parameters,
      FlocculationConditions conditions, double productDose, DoseBasis basis) {
    conditions.validate();
    if (!parameters.isComplete()) {
      throw new IllegalStateException("Flocculant response parameters are not set: " + parameters.getMissing());
    }
    double activeDose = product.toActiveDoseMgL(productDose, basis, conditions.getWaterDensityKgM3());
    double surfaceDose = activeDose / conditions.getSurfaceAreaM2PerL();

    double optimumDose = parameters.get(Parameter.OPTIMUM_SURFACE_DOSE_MG_PER_M2)
        * Math.exp(parameters.get(Parameter.PH_SENSITIVITY) * (conditions.getPH() - parameters.getReferencePH())
            + parameters.get(Parameter.SALINITY_SENSITIVITY)
                * Math.log(conditions.getSalinityMgL() / parameters.getReferenceSalinityMgL()));
    double coverage = surfaceDose / (surfaceDose + optimumDose);
    double baseFraction = parameters.get(Parameter.BASE_COLLISION_FRACTION);
    double efficiency = baseFraction + (1.0 - baseFraction) * 4.0 * coverage * (1.0 - coverage);

    double gradient = conditions.getVelocityGradientPerS();
    double aggregationRate = 4.0 / Math.PI * parameters.get(Parameter.AGGREGATION_RATE_FACTOR) * efficiency
        * conditions.getVolumeFraction() * gradient;
    double breakupRate = parameters.get(Parameter.BREAKUP_CONSTANT_S) * gradient * gradient;
    double unflocculated = 1.0;
    if (aggregationRate > 0.0) {
      double steadyFraction = Math.min(1.0, breakupRate / aggregationRate);
      unflocculated = steadyFraction
          + (1.0 - steadyFraction) * Math.exp(-aggregationRate * conditions.getMixingTimeS());
    }

    double viscosity = conditions.getWaterViscosityPas();
    double densityDifference = Math.abs(conditions.getParticleDensityKgM3() - conditions.getWaterDensityKgM3());
    double travelPerVelocity = conditions.getSettlingTimeS() / conditions.getSettlingDepthM();
    SettlingRegime regime = conditions.getSettlingRegime();

    double primaryDiameter = conditions.getParticleDiameterUm() * 1.0e-6;
    double flocDiameter = parameters.get(Parameter.REFERENCE_FLOC_DIAMETER_UM) * 1.0e-6
        * Math.pow(FlocculantResponseParameters.REFERENCE_VELOCITY_GRADIENT_PER_S / gradient,
            parameters.get(Parameter.FLOC_SHEAR_EXPONENT));
    flocDiameter = Math.max(flocDiameter, primaryDiameter);
    double flocDensityDifference = densityDifference
        * Math.pow(flocDiameter / primaryDiameter, parameters.get(Parameter.FLOC_FRACTAL_DIMENSION) - 3.0);
    double flocVelocity = stokesVelocity(flocDensityDifference, flocDiameter, viscosity);
    double flocRemoval = removal(flocVelocity * travelPerVelocity, regime);
    double flocReynolds = conditions.getWaterDensityKgM3() * flocVelocity * flocDiameter / viscosity;

    double primaryRemoval = primaryRemoval(primaryDiameter, conditions.getParticleGeometricStdDev(), densityDifference,
        viscosity, travelPerVelocity, regime);

    double residual = unflocculated * (1.0 - primaryRemoval) + (1.0 - unflocculated) * (1.0 - flocRemoval);
    residual = Math.max(0.0, Math.min(1.0, residual));
    return new FlocculationResult(activeDose, surfaceDose, coverage, efficiency, unflocculated, flocDiameter * 1.0e6,
        flocVelocity, primaryRemoval, flocRemoval, residual, residual * conditions.getInletConcentrationMgL(),
        flocReynolds);
  }

  /**
   * Predicts the outlet concentration for a product dose.
   *
   * @param conditions complete operating conditions
   * @param productDose dosed amount of product as delivered, in the unit of {@code basis}
   * @param basis basis of the product dose
   * @return prediction with calibration status, uncertainty band and calibration envelope check
   * @throws IllegalStateException if the model is not calibrated or the conditions are incomplete
   */
  public FlocculationPrediction predict(FlocculationConditions conditions, double productDose, DoseBasis basis) {
    if (status == CalibrationStatus.UNCALIBRATED || parameters == null) {
      throw new IllegalStateException("Flocculant response model for product '" + product.getProductName()
          + "' is not calibrated. Calibrate it to bottle tests of this product with FlocculantResponseCalibrator; "
          + "there are no built-in product parameters.");
    }
    FlocculationResult result = evaluate(product, parameters, conditions, productDose, basis);
    List<String> warnings = new ArrayList<String>();
    if (status == CalibrationStatus.CALIBRATED_UNVALIDATED) {
      warnings.add("Model is fitted but not validated against independent held-out bottle tests.");
    } else if (status == CalibrationStatus.VALIDATION_FAILED) {
      warnings.add("Model failed its held-out validation; the prediction is outside the stated accuracy.");
    }
    if (!result.isStokesRegime()) {
      warnings.add("Floc Reynolds number " + result.getFlocReynoldsNumber()
          + " is above 1; the Stokes velocity overestimates the separation.");
    }

    double variance = residualStd * residualStd;
    if (parameterCovariance == null) {
      warnings.add("Parameter covariance is not available; the band contains the residual scatter only.");
    } else {
      double[] gradient = parameterGradient(conditions, productDose, basis);
      for (int i = 0; i < gradient.length; i++) {
        for (int j = 0; j < gradient.length; j++) {
          variance += gradient[i] * parameterCovariance[i][j] * gradient[j];
        }
      }
    }
    double std = Math.sqrt(Math.max(0.0, variance));
    double inlet = conditions.getInletConcentrationMgL();
    double p10 = inlet * Math.max(0.0, Math.min(1.0, result.getResidualFraction() - Z90 * std));
    double p90 = inlet * Math.max(0.0, Math.min(1.0, result.getResidualFraction() + Z90 * std));

    List<String> outside = outsideEnvelope(envelope, envelopeVariables(product, conditions, productDose, basis));
    if (!outside.isEmpty()) {
      warnings.add("Inputs are outside the range of the calibration bottle tests; the prediction is an extrapolation.");
    }
    return new FlocculationPrediction(result, status, p10, p90, std, outside, warnings);
  }

  /**
   * Finds the product dose with the lowest predicted outlet concentration.
   *
   * @param conditions complete operating conditions
   * @param basis basis of the product dose
   * @param minimumDose lower end of the searched dose range, not negative
   * @param maximumDose upper end of the searched dose range, larger than the lower end
   * @return product dose with the lowest predicted outlet concentration, in the unit of {@code basis}
   * @throws IllegalArgumentException if the dose range is not valid
   * @throws IllegalStateException if the model is not calibrated
   */
  public double findOptimumDose(FlocculationConditions conditions, DoseBasis basis, double minimumDose,
      double maximumDose) {
    if (!(minimumDose >= 0.0) || !(maximumDose > minimumDose)) {
      throw new IllegalArgumentException("Dose range must satisfy 0 <= minimum < maximum");
    }
    if (status == CalibrationStatus.UNCALIBRATED || parameters == null) {
      throw new IllegalStateException("Flocculant response model is not calibrated");
    }
    int steps = 200;
    double step = (maximumDose - minimumDose) / steps;
    int best = 0;
    double bestResidual = Double.POSITIVE_INFINITY;
    for (int i = 0; i <= steps; i++) {
      double residual = evaluate(product, parameters, conditions, minimumDose + i * step, basis).getResidualFraction();
      if (residual < bestResidual) {
        bestResidual = residual;
        best = i;
      }
    }
    double low = minimumDose + Math.max(0, best - 1) * step;
    double high = minimumDose + Math.min(steps, best + 1) * step;
    double ratio = (Math.sqrt(5.0) - 1.0) / 2.0;
    for (int i = 0; i < 60; i++) {
      double left = high - ratio * (high - low);
      double right = low + ratio * (high - low);
      double residualLeft = evaluate(product, parameters, conditions, left, basis).getResidualFraction();
      double residualRight = evaluate(product, parameters, conditions, right, basis).getResidualFraction();
      if (residualLeft <= residualRight) {
        high = right;
      } else {
        low = left;
      }
    }
    return 0.5 * (low + high);
  }

  /**
   * Returns the product the model belongs to.
   *
   * @return product
   */
  public FlocculantProduct getProduct() {
    return product;
  }

  /**
   * Returns the calibration status.
   *
   * @return calibration status
   */
  public CalibrationStatus getCalibrationStatus() {
    return status;
  }

  /**
   * Tells whether a calibration has been applied.
   *
   * @return true when the model can predict
   */
  public boolean isCalibrated() {
    return status != CalibrationStatus.UNCALIBRATED;
  }

  /**
   * Returns a copy of the calibrated parameters.
   *
   * @return parameter set, or null when the model is not calibrated
   */
  public FlocculantResponseParameters getParameters() {
    return parameters == null ? null : new FlocculantResponseParameters(parameters);
  }

  /**
   * Returns the report of the calibration that configured the model.
   *
   * @return calibration report, or null when the model is not calibrated
   */
  public FlocculantCalibrationReport getCalibrationReport() {
    return calibrationReport;
  }

  /**
   * Returns the range of each input in the training data.
   *
   * @return map from input name to a two element array with minimum and maximum
   */
  public Map<String, double[]> getCalibrationEnvelope() {
    Map<String, double[]> copy = new LinkedHashMap<String, double[]>();
    for (Map.Entry<String, double[]> entry : envelope.entrySet()) {
      copy.put(entry.getKey(), entry.getValue().clone());
    }
    return copy;
  }

  /**
   * Exports the model state.
   *
   * @return ordered map with product, status, parameters, envelope and calibration report
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("product", product.toMap());
    map.put("calibrationStatus", status.name());
    map.put("parameters", parameters == null ? null : parameters.toMap());
    Map<String, Object> envelopeMap = new LinkedHashMap<String, Object>();
    for (Map.Entry<String, double[]> entry : envelope.entrySet()) {
      Map<String, Object> range = new LinkedHashMap<String, Object>();
      range.put("min", Double.valueOf(entry.getValue()[0]));
      range.put("max", Double.valueOf(entry.getValue()[1]));
      envelopeMap.put(entry.getKey(), range);
    }
    map.put("calibrationEnvelope", envelopeMap);
    map.put("residualFractionStd", Double.isNaN(residualStd) ? null : Double.valueOf(residualStd));
    map.put("calibrationReport", calibrationReport == null ? null : calibrationReport.toMap());
    map.put("limitation", "Product-calibrated decision support. A qualified engineer must review the source data "
        + "and the held-out validation before operational, allocation or environmental use.");
    return map;
  }

  /**
   * Exports the model state as JSON.
   *
   * @return JSON text
   */
  public String toJson() {
    return new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(toMap());
  }

  /**
   * Applies a calibration. Called by {@link FlocculantResponseCalibrator}.
   *
   * @param calibrated calibrated parameter set
   * @param fitted parameters that were fitted, in the order of the covariance matrix
   * @param covariance covariance of the fitted parameters, or null when it could not be estimated
   * @param residualStandardDeviation standard deviation of the residual fraction for the prediction band
   * @param trainingEnvelope range of each input in the training data
   * @param newStatus calibration status after fit and validation
   * @param report report of the calibration
   */
  void applyCalibration(FlocculantResponseParameters calibrated, Parameter[] fitted, double[][] covariance,
      double residualStandardDeviation, Map<String, double[]> trainingEnvelope, CalibrationStatus newStatus,
      FlocculantCalibrationReport report) {
    this.parameters = new FlocculantResponseParameters(calibrated);
    this.fittedParameters = fitted.clone();
    this.parameterCovariance = covariance;
    this.residualStd = residualStandardDeviation;
    this.envelope = new LinkedHashMap<String, double[]>(trainingEnvelope);
    this.status = newStatus;
    this.calibrationReport = report;
  }

  /**
   * Returns the inputs that are compared with the calibration envelope.
   *
   * @param product product that is dosed
   * @param conditions test or operating conditions
   * @param productDose dosed amount of product as delivered
   * @param basis basis of the product dose
   * @return ordered map from input name to value
   */
  static Map<String, Double> envelopeVariables(FlocculantProduct product, FlocculationConditions conditions,
      double productDose, DoseBasis basis) {
    Map<String, Double> variables = new LinkedHashMap<String, Double>();
    double activeDose = product.toActiveDoseMgL(productDose, basis, conditions.getWaterDensityKgM3());
    variables.put("activeDoseMgL", Double.valueOf(activeDose));
    variables.put("surfaceDoseMgPerM2", Double.valueOf(activeDose / conditions.getSurfaceAreaM2PerL()));
    variables.put("inletConcentrationMgL", Double.valueOf(conditions.getInletConcentrationMgL()));
    variables.put("particleDiameterUm", Double.valueOf(conditions.getParticleDiameterUm()));
    variables.put("velocityGradientPerS", Double.valueOf(conditions.getVelocityGradientPerS()));
    variables.put("mixingTimeS", Double.valueOf(conditions.getMixingTimeS()));
    variables.put("overflowVelocityMPerS", Double.valueOf(conditions.getOverflowVelocityMPerS()));
    variables.put("temperatureC", Double.valueOf(conditions.getTemperatureC()));
    variables.put("pH", Double.valueOf(conditions.getPH()));
    variables.put("salinityMgL", Double.valueOf(conditions.getSalinityMgL()));
    return variables;
  }

  /**
   * Compares inputs with a calibration envelope.
   *
   * @param envelope range of each input in the training data
   * @param variables inputs of the prediction
   * @return descriptions of the inputs outside the envelope
   */
  static List<String> outsideEnvelope(Map<String, double[]> envelope, Map<String, Double> variables) {
    List<String> outside = new ArrayList<String>();
    for (Map.Entry<String, Double> entry : variables.entrySet()) {
      double[] range = envelope.get(entry.getKey());
      if (range == null) {
        continue;
      }
      double value = entry.getValue().doubleValue();
      double tolerance = 1.0e-9 * Math.max(Math.abs(range[0]), Math.abs(range[1]));
      if (value < range[0] - tolerance || value > range[1] + tolerance) {
        outside.add(entry.getKey() + "=" + value + " outside [" + range[0] + ", " + range[1] + "]");
      }
    }
    return outside;
  }

  /**
   * Calculates the sensitivity of the residual fraction to each fitted parameter.
   *
   * @param conditions operating conditions
   * @param productDose dosed amount of product as delivered
   * @param basis basis of the product dose
   * @return derivative of the residual fraction with respect to each fitted parameter
   */
  private double[] parameterGradient(FlocculationConditions conditions, double productDose, DoseBasis basis) {
    double[] gradient = new double[fittedParameters.length];
    for (int i = 0; i < fittedParameters.length; i++) {
      gradient[i] = residualDerivative(product, parameters, fittedParameters[i], conditions, productDose, basis);
    }
    return gradient;
  }

  /**
   * Calculates the derivative of the residual fraction with respect to one parameter by central differences.
   *
   * @param product product that is dosed
   * @param parameters parameter set at which the derivative is taken
   * @param parameter parameter that is varied
   * @param conditions test or operating conditions
   * @param productDose dosed amount of product as delivered
   * @param basis basis of the product dose
   * @return derivative of the residual fraction with respect to the parameter
   */
  static double residualDerivative(FlocculantProduct product, FlocculantResponseParameters parameters,
      Parameter parameter, FlocculationConditions conditions, double productDose, DoseBasis basis) {
    double value = parameters.get(parameter);
    double step = 1.0e-4 * Math.max(Math.abs(value), 1.0e-3 * (parameter.getUpperBound() - parameter.getLowerBound()));
    boolean signed = parameter == Parameter.PH_SENSITIVITY || parameter == Parameter.SALINITY_SENSITIVITY;
    double low = signed ? value - step : Math.max(0.0, value - step);
    double high = value + step;
    FlocculantResponseParameters lower = new FlocculantResponseParameters(parameters).set(parameter, low);
    FlocculantResponseParameters upper = new FlocculantResponseParameters(parameters).set(parameter, high);
    double residualLow = evaluate(product, lower, conditions, productDose, basis).getResidualFraction();
    double residualHigh = evaluate(product, upper, conditions, productDose, basis).getResidualFraction();
    return (residualHigh - residualLow) / (high - low);
  }

  /**
   * Calculates the Stokes velocity of a sphere.
   *
   * @param densityDifference magnitude of the density difference to the water in kg/m3
   * @param diameter sphere diameter in metres
   * @param viscosity water dynamic viscosity in Pa s
   * @return settling or rise velocity in m/s
   */
  private static double stokesVelocity(double densityDifference, double diameter, double viscosity) {
    return GRAVITY * densityDifference * diameter * diameter / (18.0 * viscosity);
  }

  /**
   * Calculates the removed fraction of one size class.
   *
   * @param travelToDepth distance travelled during the available time divided by the available depth
   * @param regime hydraulic regime of the separation zone
   * @return removed fraction, 0 to 1
   */
  private static double removal(double travelToDepth, SettlingRegime regime) {
    if (regime == SettlingRegime.VERTICALLY_MIXED) {
      return 1.0 - Math.exp(-travelToDepth);
    }
    return Math.min(1.0, travelToDepth);
  }

  /**
   * Calculates the removed fraction of the unflocculated primary particles, integrated over their size distribution.
   *
   * @param medianDiameter volume median diameter in metres
   * @param geometricStdDev geometric standard deviation of the volume distribution
   * @param densityDifference magnitude of the density difference to the water in kg/m3
   * @param viscosity water dynamic viscosity in Pa s
   * @param travelPerVelocity available time divided by available depth in s/m
   * @param regime hydraulic regime of the separation zone
   * @return removed volume fraction of the primary particles, 0 to 1
   */
  private static double primaryRemoval(double medianDiameter, double geometricStdDev, double densityDifference,
      double viscosity, double travelPerVelocity, SettlingRegime regime) {
    double lnS = Math.log(geometricStdDev);
    if (lnS < 1.0e-9) {
      return removal(stokesVelocity(densityDifference, medianDiameter, viscosity) * travelPerVelocity, regime);
    }
    double weightSum = 0.0;
    double removed = 0.0;
    for (int i = 0; i < SIZE_CLASSES; i++) {
      double z = -4.0 + 8.0 * i / (SIZE_CLASSES - 1);
      double weight = Math.exp(-0.5 * z * z);
      double diameter = medianDiameter * Math.exp(z * lnS);
      weightSum += weight;
      removed += weight * removal(stokesVelocity(densityDifference, diameter, viscosity) * travelPerVelocity, regime);
    }
    return removed / weightSum;
  }
}
