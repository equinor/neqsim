package neqsim.process.util.optimizer;

/**
 * Reason why an optimization search stopped.
 *
 * @author NeqSim
 * @version 1.0
 */
public enum SearchTermination {
  /** The search method does not report a reason. */
  NOT_REPORTED("The search method does not report why it stopped."),
  /** The best point did not move more than the tolerance. */
  CONVERGED("Converged: the best point did not move more than the tolerance."),
  /** A hard limit stopped the search with more than one variable. */
  HARD_LIMIT("Stopped at a hard limit. With more than one variable, a point further along the limit can be better. "
      + "Check with NELDER_MEAD_SCORE."),
  /** The search ended at a point that breaks a hard limit. */
  NO_FEASIBLE_POINT("The search did not find a point that keeps all hard limits. Start from a feasible point."),
  /** The score did not improve for the configured number of iterations. */
  STAGNATED("Stopped because the score no longer improved."),
  /** No step from the start value gave a better score. */
  NO_IMPROVING_STEP("No step from the start value gave a better score."),
  /** All iterations were used. */
  ITERATION_LIMIT("Stopped at the largest number of iterations, before the search converged.");

  private final String description;

  /**
   * Creates a reason.
   *
   * @param description explanation for the user
   */
  SearchTermination(String description) {
    this.description = description;
  }

  /**
   * Gets an explanation of the reason.
   *
   * @return one or two plain sentences
   */
  public String getDescription() {
    return description;
  }
}
