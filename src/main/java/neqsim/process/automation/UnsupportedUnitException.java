package neqsim.process.automation;

/**
 * Thrown when a value is asked for, or given, in a unit that does not belong to its quantity, for example a power in
 * bar.
 *
 * <p>
 * It is an {@link IllegalArgumentException}, so code that handles a wrong address handles a wrong unit in the same way.
 * The own type lets a caller tell "this unit can never work" from "this value is not available in this case".
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class UnsupportedUnitException extends IllegalArgumentException {
  private static final long serialVersionUID = 1000L;

  /**
   * Creates the exception.
   *
   * @param message text that names the unit, the quantity and the units that can be used
   */
  public UnsupportedUnitException(String message) {
    super(message);
  }

  /**
   * Creates the exception from an error of the calculation that refused the unit.
   *
   * @param message text that names the unit, the quantity and the units that can be used
   * @param cause original error
   */
  public UnsupportedUnitException(String message, Throwable cause) {
    super(message, cause);
  }
}
