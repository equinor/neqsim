package neqsim.thermo.util.readwrite;

/**
 * Value with unit pair used by the JSON response objects (fluid, stream and equipment responses).
 *
 * @author Even Solbraa
 */
public class Value {
  public String value;
  public String unit;

  /**
   * Constructor for Value.
   *
   * @param value a {@link java.lang.String} object
   * @param unit a {@link java.lang.String} object
   */
  public Value(String value, String unit) {
    this.value = value;
    this.unit = unit;
  }
}
