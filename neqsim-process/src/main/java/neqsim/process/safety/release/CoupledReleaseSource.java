package neqsim.process.safety.release;

import java.util.Map;

/**
 * Process equipment that owns both a physical release boundary and the inventory feeding it.
 *
 * <p>
 * Implementations advance their inventory during native process transient execution. A {@link SourceTermSession}
 * therefore samples the already committed release result instead of performing a second hypothetical withdrawal.
 *
 * @author NeqSim
 * @version 1.0
 */
public interface CoupledReleaseSource {

  /**
   * Returns the current release-boundary state and geometry.
   *
   * @return immutable release request
   */
  ReleaseFlowRequest getReleaseRequest();

  /**
   * Returns the model identity associated with the committed source result.
   *
   * @return release-flow model identity
   */
  ReleaseFlowModel getReleaseModel();

  /**
   * Returns the current committed result at the equipment clock.
   *
   * @return committed release-flow result
   */
  ReleaseFlowResult getReleaseResult();

  /**
   * Returns whether the physical release boundary is open.
   *
   * @return true when release is enabled
   */
  boolean isReleaseEnabled();

  /**
   * Returns the stable release-basis code used for frame provenance.
   *
   * @return release-basis code
   */
  String getReleaseBasis();

  /**
   * Returns implementation-specific SI accounting and numerical provenance.
   *
   * @return immutable map of provenance values
   */
  Map<String, String> getReleaseProvenance();
}
