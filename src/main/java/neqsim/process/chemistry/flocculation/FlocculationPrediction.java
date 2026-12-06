package neqsim.process.chemistry.flocculation;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.chemistry.flocculation.FlocculantResponseModel.CalibrationStatus;

/**
 * Prediction of a calibrated flocculant response model with its uncertainty band and qualification flags.
 *
 * <p>
 * A prediction always states the calibration status of the model that made it, whether the operating point lies inside
 * the range of the bottle tests used for the fit, and the 10th, 50th and 90th percentile of the outlet concentration.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlocculationPrediction implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Mechanistic breakdown at the fitted parameters. */
  private final FlocculationResult result;

  /** Calibration status of the model that made the prediction. */
  private final CalibrationStatus calibrationStatus;

  /** 10th percentile of the outlet concentration in mg/L. */
  private final double outletP10MgL;

  /** 90th percentile of the outlet concentration in mg/L. */
  private final double outletP90MgL;

  /** Standard deviation of the predicted residual fraction. */
  private final double residualFractionStd;

  /** Inputs that lie outside the range of the training data. */
  private final List<String> outsideEnvelope;

  /** Warnings that qualify the prediction. */
  private final List<String> warnings;

  /**
   * Creates a prediction.
   *
   * @param result mechanistic breakdown at the fitted parameters
   * @param calibrationStatus calibration status of the model
   * @param outletP10MgL 10th percentile of the outlet concentration in mg/L
   * @param outletP90MgL 90th percentile of the outlet concentration in mg/L
   * @param residualFractionStd standard deviation of the predicted residual fraction
   * @param outsideEnvelope inputs outside the range of the training data
   * @param warnings warnings that qualify the prediction
   */
  FlocculationPrediction(FlocculationResult result, CalibrationStatus calibrationStatus, double outletP10MgL,
      double outletP90MgL, double residualFractionStd, List<String> outsideEnvelope, List<String> warnings) {
    this.result = result;
    this.calibrationStatus = calibrationStatus;
    this.outletP10MgL = outletP10MgL;
    this.outletP90MgL = outletP90MgL;
    this.residualFractionStd = residualFractionStd;
    this.outsideEnvelope = new ArrayList<String>(outsideEnvelope);
    this.warnings = new ArrayList<String>(warnings);
  }

  /**
   * Returns the mechanistic breakdown at the fitted parameters.
   *
   * @return evaluation result
   */
  public FlocculationResult getResult() {
    return result;
  }

  /**
   * Returns the calibration status of the model that made the prediction.
   *
   * @return calibration status
   */
  public CalibrationStatus getCalibrationStatus() {
    return calibrationStatus;
  }

  /**
   * Returns the 10th percentile of the outlet concentration.
   *
   * @return outlet concentration in mg/L that is undercut with 10 % probability
   */
  public double getOutletP10MgL() {
    return outletP10MgL;
  }

  /**
   * Returns the median outlet concentration.
   *
   * @return outlet concentration at the fitted parameters in mg/L
   */
  public double getOutletP50MgL() {
    return result.getOutletConcentrationMgL();
  }

  /**
   * Returns the 90th percentile of the outlet concentration.
   *
   * @return outlet concentration in mg/L that is undercut with 90 % probability
   */
  public double getOutletP90MgL() {
    return outletP90MgL;
  }

  /**
   * Returns the standard deviation of the predicted residual fraction.
   *
   * @return standard deviation of the outlet to inlet concentration ratio
   */
  public double getResidualFractionStd() {
    return residualFractionStd;
  }

  /**
   * Tells whether every input lies inside the range of the training data.
   *
   * @return true when the prediction is an interpolation
   */
  public boolean isWithinCalibrationEnvelope() {
    return outsideEnvelope.isEmpty();
  }

  /**
   * Returns the inputs that lie outside the range of the training data.
   *
   * @return descriptions of the extrapolated inputs
   */
  public List<String> getOutsideEnvelope() {
    return Collections.unmodifiableList(outsideEnvelope);
  }

  /**
   * Returns the warnings that qualify the prediction.
   *
   * @return warnings
   */
  public List<String> getWarnings() {
    return Collections.unmodifiableList(warnings);
  }

  /**
   * Tells whether the prediction comes from a validated model and is an interpolation.
   *
   * @return true when the model passed its held-out validation and the inputs are inside the calibration envelope
   */
  public boolean isQualified() {
    return calibrationStatus == CalibrationStatus.VALIDATED && outsideEnvelope.isEmpty();
  }

  /**
   * Exports the prediction.
   *
   * @return ordered map of the prediction
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("calibrationStatus", calibrationStatus.name());
    map.put("qualified", Boolean.valueOf(isQualified()));
    map.put("outletP10MgL", Double.valueOf(outletP10MgL));
    map.put("outletP50MgL", Double.valueOf(getOutletP50MgL()));
    map.put("outletP90MgL", Double.valueOf(outletP90MgL));
    map.put("residualFractionStd", Double.valueOf(residualFractionStd));
    map.put("withinCalibrationEnvelope", Boolean.valueOf(isWithinCalibrationEnvelope()));
    map.put("outsideEnvelope", new ArrayList<String>(outsideEnvelope));
    map.put("warnings", new ArrayList<String>(warnings));
    map.put("mechanism", result.toMap());
    return map;
  }
}
