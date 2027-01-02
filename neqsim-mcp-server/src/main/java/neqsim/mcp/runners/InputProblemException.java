package neqsim.mcp.runners;

/**
 * Tells that the input of an analysis is incomplete or not valid, with advice for the caller.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class InputProblemException extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;

  /** Advice for the caller. */
  private final String remediation;

  /**
   * Creates the exception.
   *
   * @param message all problems of the input
   * @param remediation advice for the caller
   */
  InputProblemException(String message, String remediation) {
    super(message);
    this.remediation = remediation;
  }

  /**
   * Gets the advice for the caller.
   *
   * @return what to do about the problems
   */
  String getRemediation() {
    return remediation;
  }
}
