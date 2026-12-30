package neqsim.process.chemistry.flocculation;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.GsonBuilder;
import neqsim.process.chemistry.flocculation.FlocculantResponseModel.CalibrationStatus;

/**
 * Record of one flocculant response calibration and its held-out validation.
 *
 * <p>
 * Errors are stated as residual fraction, the outlet concentration divided by the inlet concentration, so that tests
 * with different inlet concentrations are comparable. A residual-fraction error of 0.02 on an inlet of 200 mg/L is 4
 * mg/L.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlocculantCalibrationReport implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Calibration status after fit and validation. */
  CalibrationStatus status = CalibrationStatus.UNCALIBRATED;

  /** Identity key of the calibrated product. */
  String productIdentity;

  /** Number of training points. */
  int trainingPoints;

  /** Number of held-out validation points. */
  int holdoutPoints;

  /** Campaign identifiers of the training points. */
  List<String> trainingCampaigns = new ArrayList<String>();

  /** Campaign identifiers of the held-out points. */
  List<String> holdoutCampaigns = new ArrayList<String>();

  /** Fitted parameter values by name. */
  Map<String, Double> fittedValues = new LinkedHashMap<String, Double>();

  /** Standard error of each fitted parameter by name, NaN when not available. */
  Map<String, Double> standardErrors = new LinkedHashMap<String, Double>();

  /** Fixed parameter values by name. */
  Map<String, Double> fixedValues = new LinkedHashMap<String, Double>();

  /** Fitted parameters whose value the training data do not determine well. */
  List<String> poorlyIdentified = new ArrayList<String>();

  /** Root mean square error of the residual fraction on the training points. */
  double trainingRmse = Double.NaN;

  /** Residual standard deviation of the fit, corrected for the number of fitted parameters. */
  double trainingResidualStd = Double.NaN;

  /** Root mean square error of the residual fraction on the held-out points. */
  double holdoutRmse = Double.NaN;

  /** Mean error (prediction minus measurement) of the residual fraction on the held-out points. */
  double holdoutBias = Double.NaN;

  /** Largest absolute error of the residual fraction on the held-out points. */
  double holdoutMaxAbsError = Double.NaN;

  /** Root mean square error of the outlet concentration on the held-out points in mg/L. */
  double holdoutRmseMgL = Double.NaN;

  /** Number of held-out points with an input outside the training range. */
  int holdoutPointsOutsideEnvelope;

  /** Acceptance limit on the held-out root mean square error of the residual fraction. */
  double acceptanceMaxRmse = Double.NaN;

  /** Acceptance limit on the magnitude of the held-out bias of the residual fraction. */
  double acceptanceMaxAbsBias = Double.NaN;

  /** Warnings raised during fit and validation. */
  List<String> warnings = new ArrayList<String>();

  /**
   * Creates an empty report. Reports are filled by {@link FlocculantResponseCalibrator}.
   */
  FlocculantCalibrationReport() {
  }

  /**
   * Returns the calibration status after fit and validation.
   *
   * @return calibration status
   */
  public CalibrationStatus getStatus() {
    return status;
  }

  /**
   * Returns the number of training points.
   *
   * @return number of bottle-test points used for the fit
   */
  public int getTrainingPoints() {
    return trainingPoints;
  }

  /**
   * Returns the number of held-out validation points.
   *
   * @return number of bottle-test points used for validation only
   */
  public int getHoldoutPoints() {
    return holdoutPoints;
  }

  /**
   * Returns the fitted parameter values.
   *
   * @return map from parameter name to fitted value
   */
  public Map<String, Double> getFittedValues() {
    return Collections.unmodifiableMap(fittedValues);
  }

  /**
   * Returns the standard error of each fitted parameter.
   *
   * @return map from parameter name to standard error, NaN when the covariance could not be estimated
   */
  public Map<String, Double> getStandardErrors() {
    return Collections.unmodifiableMap(standardErrors);
  }

  /**
   * Returns the fitted parameters whose value the training data do not determine well.
   *
   * @return parameter names
   */
  public List<String> getPoorlyIdentified() {
    return Collections.unmodifiableList(poorlyIdentified);
  }

  /**
   * Returns the root mean square error of the residual fraction on the training points.
   *
   * @return training root mean square error
   */
  public double getTrainingRmse() {
    return trainingRmse;
  }

  /**
   * Returns the root mean square error of the residual fraction on the held-out points.
   *
   * @return held-out root mean square error, NaN without held-out data
   */
  public double getHoldoutRmse() {
    return holdoutRmse;
  }

  /**
   * Returns the mean error of the residual fraction on the held-out points.
   *
   * @return mean of prediction minus measurement, NaN without held-out data
   */
  public double getHoldoutBias() {
    return holdoutBias;
  }

  /**
   * Returns the largest absolute error of the residual fraction on the held-out points.
   *
   * @return largest absolute error, NaN without held-out data
   */
  public double getHoldoutMaxAbsError() {
    return holdoutMaxAbsError;
  }

  /**
   * Returns the root mean square error of the outlet concentration on the held-out points.
   *
   * @return held-out root mean square error in mg/L, NaN without held-out data
   */
  public double getHoldoutRmseMgL() {
    return holdoutRmseMgL;
  }

  /**
   * Returns the number of held-out points with an input outside the training range.
   *
   * @return number of extrapolated held-out points
   */
  public int getHoldoutPointsOutsideEnvelope() {
    return holdoutPointsOutsideEnvelope;
  }

  /**
   * Returns the warnings raised during fit and validation.
   *
   * @return warnings
   */
  public List<String> getWarnings() {
    return Collections.unmodifiableList(warnings);
  }

  /**
   * Exports the report.
   *
   * @return ordered map of the report
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("status", status.name());
    map.put("productIdentity", productIdentity);
    map.put("trainingPoints", Integer.valueOf(trainingPoints));
    map.put("trainingCampaigns", new ArrayList<String>(trainingCampaigns));
    map.put("holdoutPoints", Integer.valueOf(holdoutPoints));
    map.put("holdoutCampaigns", new ArrayList<String>(holdoutCampaigns));
    map.put("fittedValues", new LinkedHashMap<String, Double>(fittedValues));
    map.put("standardErrors", finiteOrNull(standardErrors));
    map.put("fixedValues", new LinkedHashMap<String, Double>(fixedValues));
    map.put("poorlyIdentified", new ArrayList<String>(poorlyIdentified));
    map.put("trainingRmse", finiteOrNull(trainingRmse));
    map.put("trainingResidualStd", finiteOrNull(trainingResidualStd));
    map.put("holdoutRmse", finiteOrNull(holdoutRmse));
    map.put("holdoutBias", finiteOrNull(holdoutBias));
    map.put("holdoutMaxAbsError", finiteOrNull(holdoutMaxAbsError));
    map.put("holdoutRmseMgL", finiteOrNull(holdoutRmseMgL));
    map.put("holdoutPointsOutsideEnvelope", Integer.valueOf(holdoutPointsOutsideEnvelope));
    map.put("acceptanceMaxRmse", finiteOrNull(acceptanceMaxRmse));
    map.put("acceptanceMaxAbsBias", finiteOrNull(acceptanceMaxAbsBias));
    map.put("errorBasis", "residual fraction = outlet concentration / inlet concentration");
    map.put("warnings", new ArrayList<String>(warnings));
    return map;
  }

  /**
   * Exports the report as JSON.
   *
   * @return JSON text
   */
  public String toJson() {
    return new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(toMap());
  }

  /**
   * Converts a value that may be NaN to an object that serialises cleanly.
   *
   * @param value value to convert
   * @return the value, or null when it is not finite
   */
  private static Double finiteOrNull(double value) {
    return Double.isNaN(value) || Double.isInfinite(value) ? null : Double.valueOf(value);
  }

  /**
   * Replaces values that are not finite by null.
   *
   * @param values map to convert
   * @return copy of the map with null in place of values that are not finite
   */
  private static Map<String, Double> finiteOrNull(Map<String, Double> values) {
    Map<String, Double> copy = new LinkedHashMap<String, Double>();
    for (Map.Entry<String, Double> entry : values.entrySet()) {
      copy.put(entry.getKey(), finiteOrNull(entry.getValue().doubleValue()));
    }
    return copy;
  }
}
