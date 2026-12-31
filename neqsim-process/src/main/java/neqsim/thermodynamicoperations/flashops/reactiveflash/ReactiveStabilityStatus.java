package neqsim.thermodynamicoperations.flashops.reactiveflash;

/**
 * Extent of the stability check behind a converged reactive flash.
 *
 * <p>
 * The check minimizes the tangent-plane distance from a finite set of trial compositions. No value proves that the
 * state is the global Gibbs energy minimum.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public enum ReactiveStabilityStatus {
  /** No stability test was made, for example because the phase limit was reached. */
  NOT_TESTED,
  /** None of the tested trial compositions gave a further phase. */
  NO_INSTABILITY_FOUND,
  /** A trial composition gave a further phase, but the phase limit prevented it from being added. */
  UNSTABLE_AT_PHASE_LIMIT
}
