package neqsim.pvtsimulation.util;

/**
 * Compatibility facade for the black-oil table validator.
 *
 * @author NeqSim contributors
 * @version 1.0
 * @deprecated use {@link neqsim.blackoil.BlackOilTableValidator}
 */
@Deprecated
public final class BlackOilTableValidator {
  /** Prevents instantiation. */
  private BlackOilTableValidator() {
  }

  /**
   * Validates black-oil table arrays.
   *
   * @param pressures pressure values in bar
   * @param Bo oil formation volume factors
   * @param Rs solution gas-oil ratios
   * @param Bg gas formation volume factors, or null
   * @param oilViscosity oil viscosities, or null
   * @param gasViscosity gas viscosities, or null
   * @return validation result
   */
  public static ValidationResult validate(double[] pressures, double[] Bo, double[] Rs, double[] Bg,
      double[] oilViscosity, double[] gasViscosity) {
    return new ValidationResult(
        neqsim.blackoil.BlackOilTableValidator.validate(pressures, Bo, Rs, Bg, oilViscosity, gasViscosity));
  }

  /**
   * Interpolates a property on a pressure grid.
   *
   * @param pressures pressure values in bar
   * @param values property values
   * @param targetPressure target pressure in bar
   * @return interpolated value, or NaN if out of range
   */
  public static double interpolate(double[] pressures, double[] values, double targetPressure) {
    return neqsim.blackoil.BlackOilTableValidator.interpolate(pressures, values, targetPressure);
  }

  /**
   * Compatibility view of a validation result.
   *
   * @author NeqSim contributors
   * @version 1.0
   * @deprecated use {@link neqsim.blackoil.BlackOilTableValidator.ValidationResult}
   */
  @Deprecated
  public static class ValidationResult {
    /** Result object from the current black-oil table validator. */
    private final neqsim.blackoil.BlackOilTableValidator.ValidationResult delegate;

    /** Creates an empty validation result. */
    public ValidationResult() {
      this(new neqsim.blackoil.BlackOilTableValidator.ValidationResult());
    }

    /**
     * Wraps a validation result.
     *
     * @param delegate validation result
     */
    private ValidationResult(neqsim.blackoil.BlackOilTableValidator.ValidationResult delegate) {
      this.delegate = delegate;
    }

    /**
     * Adds an error.
     *
     * @param message error description
     */
    public void addError(String message) {
      delegate.addError(message);
    }

    /**
     * Adds a warning.
     *
     * @param message warning description
     */
    public void addWarning(String message) {
      delegate.addWarning(message);
    }

    /**
     * Adds an informational message.
     *
     * @param message information
     */
    public void addInfo(String message) {
      delegate.addInfo(message);
    }

    /**
     * Checks whether the result has errors.
     *
     * @return true if no errors were reported
     */
    public boolean isValid() {
      return delegate.isValid();
    }

    /**
     * Checks whether the result has warnings.
     *
     * @return true if warnings were reported
     */
    public boolean hasWarnings() {
      return delegate.hasWarnings();
    }

    /**
     * Returns the validation report.
     *
     * @return formatted report
     */
    public String getReport() {
      return delegate.getReport();
    }
  }
}
