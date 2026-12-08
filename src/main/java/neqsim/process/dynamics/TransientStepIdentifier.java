package neqsim.process.dynamics;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Creates calculation identifiers with explicit transient physical-step semantics.
 *
 * <p>
 * A non-null identifier passed to {@code ProcessSystem.runTransient(dt, id)} identifies one physical timestep. The same
 * physical-step identifier may be reused for repeated algebraic/nonlinear evaluations inside that timestep so mutable
 * clocks and controllers remain idempotent. The next physical timestep must use a different identifier.
 * </p>
 *
 * <p>
 * Evaluation identifiers are separate diagnostic identities for nonlinear/refinement/substep work. They must not
 * replace the physical-step identifier when invoking equipment or controllers whose idempotency is keyed to the
 * physical step.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class TransientStepIdentifier {
  /** Namespace for deterministic step identifiers. */
  private static final String NAMESPACE = "neqsim-transient-step-v1";

  /** Prevents instantiation of this identifier utility. */
  private TransientStepIdentifier() {
  }

  /**
   * Creates a random identifier for one physical timestep.
   *
   * @return new physical-step identifier
   */
  public static UUID randomPhysicalStep() {
    return UUID.randomUUID();
  }

  /**
   * Creates a reproducible identifier for one physical timestep in a named run or scenario.
   *
   * <p>
   * This is useful for deterministic safety scenarios, regression tests and OTS replay. The same scope and step index
   * always produce the same UUID, while adjacent physical steps produce different UUIDs.
   * </p>
   *
   * @param scope stable run, scenario or replay identity
   * @param physicalStepIndex zero-based physical-step index
   * @return deterministic physical-step identifier
   */
  public static UUID deterministicPhysicalStep(String scope, long physicalStepIndex) {
    validateScope(scope);
    validateIndex("physicalStepIndex", physicalStepIndex);
    return nameUuid("physical", scope, physicalStepIndex);
  }

  /**
   * Creates a reproducible diagnostic identity for one refinement/nonlinear evaluation within a physical timestep.
   *
   * <p>
   * This identity is for diagnostics, residual histories and solver bookkeeping. Continue passing the parent
   * {@code physicalStepIdentifier} to equipment/controller {@code runTransient} calls so one physical step advances
   * mutable state exactly once.
   * </p>
   *
   * @param physicalStepIdentifier parent physical-step identifier
   * @param evaluationIndex zero-based evaluation/refinement index
   * @return deterministic evaluation identifier
   */
  public static UUID deterministicEvaluation(UUID physicalStepIdentifier, long evaluationIndex) {
    if (physicalStepIdentifier == null) {
      throw new IllegalArgumentException("physicalStepIdentifier must not be null");
    }
    validateIndex("evaluationIndex", evaluationIndex);
    return nameUuid("evaluation", physicalStepIdentifier.toString(), evaluationIndex);
  }

  /**
   * Creates a physical child identifier for one adaptive integration trial.
   *
   * <p>
   * Unlike diagnostic evaluation identifiers, these identifiers authorize distinct physical advances. Trial state is
   * restored before switching from the full step to the half-step path. The caller's parent identifier remains the
   * accepted interval's provenance.
   * </p>
   *
   * @param parentIdentifier caller-owned accepted-interval identity
   * @param attemptIndex zero-based bounded retry index
   * @param substepIndex zero for the full trial, one and two for consecutive accepted half steps
   * @return deterministic physical child identifier
   */
  public static UUID deterministicAdaptivePhysicalStep(UUID parentIdentifier, int attemptIndex, int substepIndex) {
    if (parentIdentifier == null || attemptIndex < 0 || substepIndex < 0 || substepIndex > 2) {
      throw new IllegalArgumentException("Adaptive child requires a parent, nonnegative attempt and substep 0..2");
    }
    return nameUuid("adaptive-physical", parentIdentifier.toString() + ":" + attemptIndex, substepIndex);
  }

  /**
   * Builds a deterministic identifier from its namespace and components.
   *
   * @param kind identifier category
   * @param scope run or parent identity
   * @param index step or evaluation index
   * @return name-based UUID
   */
  private static UUID nameUuid(String kind, String scope, long index) {
    String value = NAMESPACE + ":" + kind.length() + ":" + kind + ":" + scope.length() + ":" + scope + ":" + index;
    return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Requires a nonblank scope.
   *
   * @param scope run or scenario identity
   */
  private static void validateScope(String scope) {
    if (scope == null || scope.trim().isEmpty()) {
      throw new IllegalArgumentException("scope must not be null or empty");
    }
  }

  /**
   * Requires a nonnegative index.
   *
   * @param name index name for diagnostics
   * @param index index to check
   */
  private static void validateIndex(String name, long index) {
    if (index < 0L) {
      throw new IllegalArgumentException(name + " must be >= 0: " + index);
    }
  }
}
