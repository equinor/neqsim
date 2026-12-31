package neqsim.process.logic.condition;

import java.util.Locale;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.logic.LogicCondition;

/**
 * Condition that checks the measured liquid-level fraction of a native separator.
 *
 * <p>
 * The measured value is {@link Separator#getLiquidLevel()}, expressed as a dimensionless fraction from zero to one.
 * Supported comparison operators are {@code >}, {@code >=}, {@code <}, {@code <=}, {@code ==}, and {@code !=}.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class SeparatorLevelCondition implements LogicCondition {
  private final Separator separator;
  private final double setpoint;
  private final String operator;
  private final double tolerance;

  /**
   * Creates a separator-level condition with a default equality tolerance of 0.005 fraction.
   *
   * @param separator separator whose measured liquid level is checked
   * @param setpoint dimensionless liquid-level fraction in the closed interval zero to one
   * @param operator comparison operator
   */
  public SeparatorLevelCondition(Separator separator, double setpoint, String operator) {
    this(separator, setpoint, operator, 0.005);
  }

  /**
   * Creates a separator-level condition.
   *
   * @param separator separator whose measured liquid level is checked
   * @param setpoint dimensionless liquid-level fraction in the closed interval zero to one
   * @param operator comparison operator
   * @param tolerance absolute equality tolerance in liquid-level fraction
   */
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "Each evaluation reads the connected separator's current liquid level.")
  public SeparatorLevelCondition(Separator separator, double setpoint, String operator, double tolerance) {
    if (separator == null) {
      throw new IllegalArgumentException("Separator-level condition requires a separator");
    }
    if (!Double.isFinite(setpoint) || setpoint < 0.0 || setpoint > 1.0) {
      throw new IllegalArgumentException("Separator-level setpoint must be finite and within zero to one");
    }
    if (!Double.isFinite(tolerance) || tolerance < 0.0) {
      throw new IllegalArgumentException("Separator-level tolerance must be finite and nonnegative");
    }
    if (!isSupportedOperator(operator)) {
      throw new IllegalArgumentException("Unknown operator: " + operator);
    }
    this.separator = separator;
    this.setpoint = setpoint;
    this.operator = operator;
    this.tolerance = tolerance;
  }

  /** {@inheritDoc} */
  @Override
  public boolean evaluate() {
    double level = separator.getLiquidLevel();
    switch (operator) {
    case ">":
      return level > setpoint;
    case ">=":
      return level >= setpoint;
    case "<":
      return level < setpoint;
    case "<=":
      return level <= setpoint;
    case "==":
      return Math.abs(level - setpoint) <= tolerance;
    case "!=":
      return Math.abs(level - setpoint) > tolerance;
    default:
      throw new IllegalStateException("Unsupported operator: " + operator);
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getDescription() {
    return String.format(Locale.ROOT, "Separator liquid level %s %.3f fraction", operator, setpoint);
  }

  /**
   * Returns the same separator whose measured liquid level is read by {@link #evaluate()}.
   *
   * @return the connected separator
   */
  @Override
  @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Procedure diagnostics identify the connected separator by reference.")
  public ProcessEquipmentInterface getTargetEquipment() {
    return separator;
  }

  /** {@inheritDoc} */
  @Override
  public String getCurrentValue() {
    return String.format(Locale.ROOT, "%.3f fraction", separator.getLiquidLevel());
  }

  /** {@inheritDoc} */
  @Override
  public String getExpectedValue() {
    return String.format(Locale.ROOT, "%s %.3f fraction", operator, setpoint);
  }

  private static boolean isSupportedOperator(String value) {
    return ">".equals(value) || ">=".equals(value) || "<".equals(value) || "<=".equals(value) || "==".equals(value)
        || "!=".equals(value);
  }
}
