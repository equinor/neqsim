package neqsim.process.equipment.reactor.digestion;

import java.io.Serializable;

/**
 * Strategy interface for anaerobic-digestion yield and kinetic models.
 *
 * @author NeqSim team
 * @version 1.0
 */
public interface AnaerobicDigestionModel extends Serializable {

  /**
   * Calculates dry-gas production, residual solids, and conservation diagnostics.
   *
   * @param input digestion input
   * @return digestion result
   */
  AnaerobicDigestionResult calculate(AnaerobicDigestionInput input);

  /**
   * Returns the fidelity represented by the model.
   *
   * @return fidelity level
   */
  ModelFidelity getFidelity();

  /**
   * Returns a stable model identifier for reports and serialized results.
   *
   * @return model identifier
   */
  String getModelIdentifier();

  /**
   * Tells whether the calculated yield depends on digester temperature and retention time.
   *
   * <p>
   * A model with prescribed yields returns false, so that the digester can warn when it is used at conditions where
   * such yields do not apply.
   * </p>
   *
   * @return true if temperature and retention time change the result
   */
  default boolean usesOperatingConditions() {
    return true;
  }

  /**
   * Returns a traceable calibration or model-evidence reference when available.
   *
   * @return evidence reference, or an empty string for uncalibrated models
   */
  default String getEvidenceReference() {
    return "";
  }
}
