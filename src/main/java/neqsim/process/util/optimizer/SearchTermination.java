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
  /** The search satisfied its configured convergence criterion. */
  CONVERGED("Converged: the search satisfied its configured convergence criterion."),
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
  ITERATION_LIMIT(
      "Stopped after using the configured iteration budget; convergence was not established by a stopping criterion.");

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
